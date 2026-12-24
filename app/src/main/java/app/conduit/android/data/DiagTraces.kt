package app.conduit.android.data

import app.conduit.android.net.AuthError
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.RpcError
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.RpcSocketTrace
import app.conduit.android.net.SocketSignInRefusedException
import java.io.File
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the last connection, call from Hermes, live voice call, reading and Send did, step by step
 * (iOS `ConnectionTimeline.swift`, `HermesCallTrace.swift`, `LiveCallTrace.swift`). Settings >
 * Diagnostics & logs shows them, and people paste them into public issues. So every line is fixed
 * English words, counts and times: never a host, id, title, what was said, or a server's error text.
 */
object DiagTraces {
    val connection = ConnectionTrace()
    val call = TimelineTrace()
    val liveCall = RunTrace("call")
    val readAloud = RunTrace("reading")
    val send = SendTrace()

    /** Null before anything was traced. */
    fun report(): String? = listOfNotNull(
        connection.report(), call.report(), liveCall.report(), readAloud.report(), send.report(),
    ).joinToString("\n\n").ifEmpty { null }

    /** [report] and every earlier connection's steps, which are too long to show. */
    fun fullReport(): String? = listOfNotNull(
        report(), connection.earlierSteps()?.let { "Earlier connections' steps:\n\n$it" },
    ).joinToString("\n\n").ifEmpty { null }

    fun clear() {
        connection.clear()
        call.clear()
        liveCall.clear()
        readAloud.clear()
        send.clear()
    }
}

/** One run of steps, each with its offset from the start (iOS `ConnectionTimeline`). */
@Serializable
data class StepTimeline(
    val trigger: String,
    val startedAt: Long,
    val steps: List<Step> = emptyList(),
    val dropped: Int = 0,
    /** Something came after [WINDOW_MS]. */
    val stopped: Boolean = false,
) {
    @Serializable
    data class Step(val offsetMs: Long, val label: String)

    /** Adds a step; with [since] it says how long the step took, with [error] that it failed. */
    fun with(label: String, at: Long, since: Long? = null, error: Throwable? = null): StepTimeline {
        if (steps.size >= MAX_STEPS) return copy(dropped = dropped + 1)
        val took = since?.let { traceSeconds(at - it) }
        val text = when {
            error != null -> "$label failed${took?.let { " after $it" }.orEmpty()}: ${traceReason(error)}"
            took != null -> "$label ($took)"
            else -> label
        }
        return copy(steps = steps + Step((at - startedAt).coerceAtLeast(0), text))
    }

    fun report(): String = buildList {
        add("Conduit timeline: $trigger")
        steps.forEach { add("+${traceSeconds(it.offsetMs).padEnd(9)}${it.label}") }
        if (dropped > 0) add("($dropped more steps not recorded)")
        if (stopped) add("(recording stopped ${WINDOW_MS / 1000} s after the start)")
    }.joinToString("\n")

    /** When it was, what started it, how long until the chat was usable, and what failed on the way. */
    fun summary(zone: ZoneId = ZoneId.systemDefault()): String {
        val ready = steps.firstOrNull { it.label.startsWith(CHAT_READY) }
        val failed = steps.count { " failed" in it.label }
        val kept = steps.any { it.label == SOCKET_KEPT }
        return listOfNotNull(
            // A kept socket keeps the open chat too: nothing opens it again.
            if (ready != null) "chat ready +${traceSeconds(ready.offsetMs)}" else "chat not ready".takeUnless { kept },
            "new socket".takeIf { steps.any { it.label.startsWith("$SOCKET_OPEN (") } },
            "socket kept".takeIf { kept },
            "$failed failed".takeIf { failed > 0 },
        ).joinToString(prefix = "${traceClock(startedAt, zone)}  $trigger: ")
    }

    companion object {
        const val WINDOW_MS = 120_000L
        const val MAX_STEPS = 60
        const val CHAT_READY = "Chat ready"
        const val SOCKET_OPEN = "Socket open"
        const val SOCKET_KEPT = "Socket kept"
    }
}

/** The last run of one kind, as a [StepTimeline]. */
open class TimelineTrace(protected val now: () -> Long = System::currentTimeMillis) {
    @Volatile
    var timeline: StepTimeline? = null
        protected set

    @Synchronized
    open fun begin(trigger: String, at: Long = now()) {
        timeline = StepTimeline(trigger, at)
    }

    @Synchronized
    open fun note(label: String, since: Long? = null, error: Throwable? = null) {
        timeline = timeline?.with(label, now(), since, error)
    }

    open fun report(): String? = timeline?.report()

    @Synchronized
    open fun clear() {
        timeline = null
    }
}

/**
 * The last launch, return to the app or reconnect, the ones before it (kept across launches), and
 * the chat socket's drops since launch: a drop every few minutes is a pattern one timeline can't show.
 */
class ConnectionTrace(now: () -> Long = System::currentTimeMillis) : TimelineTrace(now), RpcSocketTrace {
    private data class Drop(val at: Long, val openForMs: Long, val cause: String)

    private val drops = ArrayDeque<Drop>()
    private var dropCount = 0
    private var history: List<StepTimeline> = emptyList()
    private var file: File? = null
    private val writing = Any()

    /** When this process began: a cold launch counts from it, so its time is the wait a person feels. */
    @Volatile var processStartedAt: Long? = null

    /** Reads what earlier launches kept: not for the main thread, so a timeline may have begun meanwhile. */
    fun restore(from: File) {
        val kept = runCatching { Json.decodeFromString<List<StepTimeline>>(from.readText()) }.getOrDefault(emptyList())
        synchronized(this) {
            file = from
            history = kept + history
        }
    }

    /**
     * Writes the timelines, this one included; for when Conduit leaves the screen. The socket and the
     * main thread note steps under this object's lock, so the file is written outside it, and Android
     * may end the process meanwhile, so it replaces the old one only when it is whole.
     */
    fun save() {
        synchronized(writing) {
            val (to, kept) = synchronized(this) {
                keep()
                (file ?: return) to history
            }
            runCatching {
                to.parentFile?.mkdirs()
                val whole = File("$to.new").apply { writeText(Json.encodeToString(kept)) }
                check(whole.renameTo(to))
            }
        }
    }

    @Synchronized
    override fun begin(trigger: String, at: Long) {
        keep()
        super.begin(trigger, at)
    }

    /** Ordinary use after the first two minutes isn't the connection's: that is said once and not counted. */
    @Synchronized
    override fun note(label: String, since: Long?, error: Throwable?) {
        val current = timeline ?: return
        if (now() - current.startedAt <= StepTimeline.WINDOW_MS) super.note(label, since, error) else timeline = current.copy(stopped = true)
    }

    /** A saved sign-in connects: the app's start when it has only just started. */
    @Synchronized
    fun beginSaved() {
        val launchedAt = processStartedAt?.takeIf { timeline == null && now() - it in 0..LONGEST_LAUNCH_MS }
        if (launchedAt == null) return begin("saved sign-in")
        begin("app start", launchedAt)
        note("Sign-in starts")
    }

    @Synchronized
    override fun dropped(cause: String, openForMs: Long) {
        dropCount++
        drops.addLast(Drop(now(), openForMs, cause))
        if (drops.size > MAX_DROPS) drops.removeFirst()
        begin("connection drop")
        note("Dropped after ${traceDuration(openForMs)}: $cause")
    }

    /** Only a slow or failed request has a step: each return sends dozens. */
    override fun requested(method: String, since: Long, error: Throwable?) {
        if (error is CancellationException && error !is TimeoutCancellationException) return
        if (error != null || now() - since >= SLOW_REQUEST_MS) note("Request $method", since, error)
    }

    @Synchronized
    override fun report(): String? {
        val clock = { at: Long -> traceClock(at, ZoneId.systemDefault()) }
        val earlier = earlier()
        return listOfNotNull(
            timeline?.report(),
            earlier.takeIf { it.isNotEmpty() }?.joinToString("\n", "Earlier connections, newest first:\n") { it.summary() },
            drops.takeIf { it.isNotEmpty() }?.joinToString("\n", "Connection drops since launch: $dropCount\n") {
                "${clock(it.at)}, open ${traceDuration(it.openForMs)}: ${it.cause}"
            },
        ).joinToString("\n\n").ifEmpty { null }
    }

    @Synchronized
    fun earlierSteps(): String? = earlier().joinToString("\n\n") { it.report() }.ifEmpty { null }

    @Synchronized
    override fun clear() {
        super.clear()
        drops.clear()
        dropCount = 0
        history = emptyList()
        file?.delete()
    }

    private fun isCurrent(kept: StepTimeline) = timeline.let { it != null && it.startedAt == kept.startedAt && it.trigger == kept.trigger }

    private fun earlier() = history.filterNot(::isCurrent).asReversed()

    private fun keep() {
        val current = timeline?.takeIf { it.steps.isNotEmpty() } ?: return
        history = (history.filterNot(::isCurrent) + current).takeLast(MAX_KEPT)
    }

    private companion object {
        const val SLOW_REQUEST_MS = 300L
        const val LONGEST_LAUNCH_MS = 20_000L
        const val MAX_DROPS = 10
        const val MAX_KEPT = 20
    }
}

/** The composer's last Send tap: one that went nowhere leaves no request in the connection's timeline. */
class SendTrace(now: () -> Long = System::currentTimeMillis) : TimelineTrace(now) {
    private var tap = 0
    private var held: Pair<String, Int>? = null

    /** A tap on Send; steps noted with the number it returns stop once a later tap began. */
    @Synchronized
    fun tapped(hasText: Boolean, files: Int, screenshot: Boolean): Int {
        begin("last Send tap, ${traceClock(now(), ZoneId.systemDefault())}")
        note(
            listOfNotNull(
                if (hasText) "text" else "no text",
                "$files file${if (files == 1) "" else "s"}".takeIf { files > 0 },
                "a screenshot".takeIf { screenshot },
            ).joinToString(prefix = "Send tapped: "),
        )
        return ++tap
    }

    /** Null [tap]: a send the composer didn't make. */
    @Synchronized
    fun note(tap: Int?, label: String, since: Long? = null, error: Throwable? = null) {
        if (tap == this.tap) note(label, since, error)
    }

    /** The message [id] waits for the connection. */
    @Synchronized
    fun hold(tap: Int?, id: String) {
        if (tap == null) return
        held = id to tap
        note(tap, "Held until connected")
    }

    /** The tap the waiting message [id] came from. */
    @Synchronized
    fun tapOf(id: String): Int? = held?.takeIf { it.first == id }?.second
}

/** A live call's or a reading's steps, taken from [begin] until [end] (iOS `LiveCallTrace`). */
class RunTrace(private val noun: String, private val now: () -> Long = System::currentTimeMillis) {
    private var name: String? = null
    private var isOpen = false
    private var startedAt = 0L
    private val steps = ArrayList<String>()
    private var dropped = 0

    @Synchronized
    fun begin(name: String) {
        clear()
        this.name = name
        startedAt = now()
        isOpen = true
        note("Starting $noun")
    }

    @Synchronized
    fun end(label: String) {
        note(label)
        isOpen = false
    }

    @Synchronized
    fun note(label: String) {
        if (!isOpen) return
        // The first steps (setup, microphone) always stay; past the cap the oldest after them go.
        if (steps.size >= MAX_STEPS) {
            steps.removeAt(KEPT_FIRST)
            dropped++
        }
        steps += "+${traceSeconds(now() - startedAt)} $label"
    }

    @Synchronized
    fun report(): String? = name?.let {
        val gap = if (dropped > 0) listOf("… $dropped steps not kept") else emptyList()
        (listOf("Last $it $noun:") + steps.take(KEPT_FIRST) + gap + steps.drop(KEPT_FIRST)).joinToString("\n")
    }

    @Synchronized
    fun clear() {
        name = null
        isOpen = false
        steps.clear()
        dropped = 0
    }

    companion object {
        const val MAX_STEPS = 200
        const val KEPT_FIRST = 20
    }
}

/** What went wrong, in words that name no host and quote no server. */
internal fun traceReason(error: Throwable): String = when (error) {
    is TimeoutCancellationException, is SocketTimeoutException -> "timed out"
    is CancellationException -> "cancelled"
    is RpcError -> "gateway error ${error.code}"
    is DashboardHttpException -> "HTTP ${error.status}"
    is SocketSignInRefusedException -> "sign-in refused"
    is RpcSocketClosedException -> "connection closed"
    is AuthError.Server -> "HTTP ${error.status}"
    is AuthError.Network -> error.cause?.let(::traceReason) ?: "network error"
    is UnknownHostException -> "name lookup failed"
    is ConnectException -> "can't connect"
    is SSLException -> "TLS failed"
    is SocketException -> "connection lost"
    else -> error.javaClass.simpleName
}

private val CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT)

internal fun traceClock(at: Long, zone: ZoneId = ZoneId.systemDefault()): String = CLOCK.format(Instant.ofEpochMilli(at).atZone(zone))

private fun traceSeconds(ms: Long): String = String.format(Locale.ROOT, "%.2f s", ms.coerceAtLeast(0) / 1000.0)

/** Minutes and seconds, the scale drops come at. */
private fun traceDuration(ms: Long): String = (ms.coerceAtLeast(0) / 1000).let { if (it < 60) "$it s" else "${it / 60} min ${it % 60} s" }
