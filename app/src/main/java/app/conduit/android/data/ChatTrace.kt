package app.conduit.android.data

import android.os.Build
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What saved a chat trace (iOS `ChatTraceReason`). */
enum class ChatTraceReason(val wire: String) {
    /** The chat moved more than a screen with no finger, momentum or command behind it. */
    Jump("jump"),

    /** The main thread was away for two seconds. */
    Stall("stall"),

    /** The chat kept moving by itself for three seconds. */
    Storm("storm"),

    /** The chat has messages and none of them was on screen. */
    Blank("blank"),
}

/**
 * The chat recorder (iOS `ChatViewportTrace` and `ChatTraceStore`): the last things the open chat's
 * list did, in memory, and the five newest traces the watchers saved from it. A line names row
 * numbers, sizes, offsets and times, never message text, titles, ids or file names.
 */
class ChatTrace(private val now: () -> Long = System::currentTimeMillis) {
    private val ring = ArrayDeque<Pair<Long, String>>()
    private val savedAt = HashMap<ChatTraceReason, Long>()

    /** Where traces are kept; none are until the app has set it. */
    @Volatile var folder: File? = null

    @Volatile var build: String = ""

    @Synchronized
    fun log(line: String) {
        if (ring.size >= MAX_LINES) ring.removeFirst()
        ring.addLast(now() to line)
    }

    @Synchronized
    fun lines(): List<String> = ring.map { (at, line) -> "${CLOCK.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))} $line" }

    /**
     * Saves the recorder's lines, each [reason] at most once a minute, and keeps the newest five.
     * Writes a file: not for the main thread. Null when nothing was saved.
     */
    fun save(reason: ChatTraceReason): File? {
        val target = folder ?: return null
        val at = now()
        val lines = synchronized(this) {
            if (at - (savedAt[reason] ?: 0L) < 60_000L || ring.isEmpty()) return null
            savedAt[reason] = at
            lines()
        }
        return runCatching {
            target.mkdirs()
            val file = File(target, "$at-${reason.wire}.txt")
            file.writeText("Chat trace: ${reason.wire}, saved ${traceClock(at)}, Conduit $build, Android SDK ${Build.VERSION.SDK_INT}, ${Build.MODEL}\n${lines.joinToString("\n")}\n")
            saved().drop(MAX_KEPT).forEach { it.delete() }
            file
        }.getOrNull()
    }

    /** Newest first. */
    fun saved(): List<File> = folder?.listFiles().orEmpty().sortedByDescending { it.name }

    val isEmpty: Boolean get() = synchronized(this) { ring.isEmpty() } && saved().isEmpty()

    /** What the recorder holds now, then every saved trace; null when there is neither. */
    fun export(): String? {
        val current = lines().takeIf { it.isNotEmpty() }?.joinToString("\n", "Chat trace: now, not saved\n")
        val kept = saved().mapNotNull { runCatching { it.readText().trimEnd() }.getOrNull() }
        return (listOfNotNull(current) + kept).joinToString("\n\n").ifEmpty { null }
    }

    /** The trace of the stall that led to a freeze at [at]: Android ends a stuck app within a few minutes. */
    fun stallBefore(at: Long): String? = saved()
        .firstOrNull { it.name.endsWith("-${ChatTraceReason.Stall.wire}.txt") && it.name.substringBefore('-').toLongOrNull()?.let { t -> at - t in 0..300_000L } == true }
        ?.let { runCatching { it.readText() }.getOrNull() }

    @Synchronized
    fun clear() {
        ring.clear()
        savedAt.clear()
        folder?.deleteRecursively()
    }

    companion object {
        /** The app's recorder: one chat is on screen at a time. */
        val shared = ChatTrace()
        const val MAX_LINES = 2_000
        const val MAX_KEPT = 5
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT)
    }
}
