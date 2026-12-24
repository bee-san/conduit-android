package app.conduit.android.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.conduit.android.data.ChatTrace
import app.conduit.android.data.ChatTraceReason
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the transcript's rows are. A row's key only tells it from the others: it is never written down. */
internal data class TranscriptLayout(val rows: List<Row>, val total: Int, val height: Int, val scrolling: Boolean) {
    data class Row(val key: Any, val index: Int, val top: Int, val size: Int)

    val position: String get() = rows.firstOrNull()?.let { "first row ${it.index} at ${it.top}" } ?: "no rows"
}

/**
 * Watches the open transcript for what a person would report: a jump, a chat that keeps moving by
 * itself, or one that shows none of its messages (iOS `ChatViewportWatch`, `TranscriptBlankWatch`).
 * Each has [save] keep the recorder's lines.
 */
internal class ChatWatch(
    private val trace: ChatTrace = ChatTrace.shared,
    private val now: () -> Long = System::currentTimeMillis,
    private val save: (ChatTraceReason) -> Unit,
) {
    private var last: TranscriptLayout? = null
    private var explainedAt = 0L
    private var lastCommand: String? = null
    private val moves = ArrayDeque<Long>()
    private var blankChecks = 0

    /** Conduit itself moves the chat: a jump button, or the newest row kept in view. */
    fun command(what: String) {
        if (what != lastCommand || !explained) trace.log("command: $what")
        lastCommand = what
        explainedAt = now()
    }

    private val explained get() = now() - explainedAt <= EXPLAINED_MS

    fun laidOut(next: TranscriptLayout) {
        val before = last
        last = next
        if (before == null) return trace.log("chat shown: ${next.total} rows, ${next.height} px high, ${next.position}")
        val changed = logChanges(before, next)
        if (before.scrolling || next.scrolling) {
            if (before.scrolling != next.scrolling) trace.log("scroll ${if (next.scrolling) "starts" else "ends"}, ${next.position}")
            explainedAt = now()
            return moves.clear()
        }
        if (changed) {
            explainedAt = now()
            moves.clear()
        }
        val moved = movement(before, next)
        if (moved == 0) return
        // Following a reply moves the chat a line at a time, many times a second.
        if (moved > next.height || !explained) trace.log("moved ${if (moved == FAR) "to other rows" else "$moved px"}, ${next.position}")
        if (moved > next.height && !explained) save(ChatTraceReason.Jump)
        if (changed) return
        moves.addLast(now())
        while (now() - moves.first() > STORM_MS) moves.removeFirst()
        if (moves.size > STORM_MOVES) {
            moves.clear()
            save(ChatTraceReason.Storm)
        }
    }

    /** Once a second while the chat is on screen: two empty looks in a row are a blank chat. */
    fun look() {
        val blank = last.let { it != null && it.total > 0 && it.height > 0 && it.rows.none { row -> row.size > 0 } }
        blankChecks = if (blank) blankChecks + 1 else 0
        if (blankChecks != 2) return
        trace.log("blank: ${last?.total} rows and none on screen")
        save(ChatTraceReason.Blank)
    }

    /** Off screen, the count of empty looks starts over. */
    fun hidden() {
        blankChecks = 0
    }

    /** True when rows were added, taken away or resized, or the chat's own height changed. */
    private fun logChanges(before: TranscriptLayout, next: TranscriptLayout): Boolean {
        if (before.total != next.total) trace.log("rows ${before.total} to ${next.total}")
        if (before.height != next.height) trace.log("height ${before.height} to ${next.height} px")
        val sizes = before.rows.associate { it.key to it.size }
        val resized = next.rows.filter { row -> sizes[row.key].let { it != null && it != row.size } }
        // The newest row grows a line at a time while a reply streams; that would push all else out.
        resized.filter { it.index < next.total - 1 }.forEach { trace.log("row ${it.index} is ${it.size} px, was ${sizes[it.key]}") }
        return before.total != next.total || before.height != next.height || resized.isNotEmpty()
    }

    /**
     * How far the rows both layouts show moved; [FAR] when they share none. Rows sent here get
     * Hermes' ids when the chat is read again: other keys in the same place are no move.
     */
    private fun movement(before: TranscriptLayout, next: TranscriptLayout): Int {
        val old = before.rows.firstOrNull() ?: return 0
        val new = next.rows.firstOrNull() ?: return 0
        val tops = before.rows.associate { it.key to it.top }
        next.rows.firstOrNull { it.key in tops }?.let { return abs(it.top - tops.getValue(it.key)) }
        return if (old.index == new.index) abs(old.top - new.top) else FAR
    }

    private companion object {
        const val FAR = Int.MAX_VALUE
        const val EXPLAINED_MS = 1_000L
        const val STORM_MS = 3_000L
        const val STORM_MOVES = 90
    }
}

/** The [ChatWatch] of the transcript [list] draws, for as long as it is shown. */
@Composable
internal fun rememberChatWatch(list: LazyListState): ChatWatch {
    // Traces are files, and a save outlives the chat that asked for it.
    val watch = remember(list) { ChatWatch { reason -> ChatTraceSaver.launch { ChatTrace.shared.save(reason) } } }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(watch) {
        launch {
            snapshotFlow { list.layoutInfo.let { info ->
                TranscriptLayout(
                    info.visibleItemsInfo.map { TranscriptLayout.Row(it.key, it.index, it.offset, it.size) },
                    info.totalItemsCount, info.viewportSize.height, list.isScrollInProgress,
                )
            } }.collect(watch::laidOut)
        }
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            watch.hidden()
            while (true) {
                delay(1_000)
                watch.look()
            }
        }
    }
    return watch
}

private val ChatTraceSaver = kotlinx.coroutines.CoroutineScope(Dispatchers.IO)
