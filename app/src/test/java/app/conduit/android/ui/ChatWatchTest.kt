package app.conduit.android.ui

import app.conduit.android.data.ChatTrace
import app.conduit.android.data.ChatTraceReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWatchTest {
    private var clock = 1_000_000L
    private val saved = mutableListOf<ChatTraceReason>()
    private val trace = ChatTrace { clock }
    private val watch = ChatWatch(trace, { clock }) { saved += it }

    /** Rows of 500 px each from [first], the first one's top at [top], in a chat 1000 px high. */
    private fun layout(first: Int = 10, top: Int = 0, total: Int = 40, height: Int = 1_000, scrolling: Boolean = false, last: Int = 500) =
        TranscriptLayout(
            (0..2).map { TranscriptLayout.Row("secret-id-${first + it}", first + it, top + it * 500, if (it == 2) last else 500) },
            total, height, scrolling,
        )

    @Test
    fun `a chat that moves more than a screen by itself is a jump`() {
        watch.laidOut(layout(first = 30))
        clock += 5_000
        watch.laidOut(layout(first = 2))
        assertEquals(listOf(ChatTraceReason.Jump), saved)
        assertTrue(trace.lines().last(), trace.lines().last().endsWith("moved to other rows, first row 2 at 0"))
        assertFalse("ids are never written down", trace.lines().any { "secret" in it })
    }

    @Test
    fun `a finger, a command, a new row or a resize explains a move`() {
        watch.laidOut(layout(first = 30))
        clock += 5_000
        watch.laidOut(layout(first = 30, scrolling = true))
        watch.laidOut(layout(first = 2, scrolling = true))
        watch.laidOut(layout(first = 2))
        clock += 5_000
        watch.command("jump to the bottom")
        watch.laidOut(layout(first = 30))
        clock += 5_000
        watch.laidOut(layout(first = 5, total = 41))
        clock += 5_000
        watch.laidOut(layout(first = 20, total = 41, height = 600))
        clock += 5_000
        watch.laidOut(layout(first = 20, top = -400, total = 41, height = 600))   // less than a screen
        assertEquals(emptyList<ChatTraceReason>(), saved)
    }

    @Test
    fun `a chat that keeps moving with nothing changing is a storm`() {
        watch.laidOut(layout())
        repeat(120) {
            clock += 16
            watch.laidOut(layout(top = if (it % 2 == 0) -3 else 0))
        }
        assertEquals(listOf(ChatTraceReason.Storm), saved)
    }

    @Test
    fun `a reply streaming in is not a storm and doesn't fill the recorder`() {
        watch.laidOut(layout(first = 37))
        // As on screen: the row grows, then the chat is moved to its end.
        repeat(400) {
            clock += 16
            watch.laidOut(layout(first = 37, top = -it, last = 500 + it + 1))
            watch.command("keep the newest row in view")
            watch.laidOut(layout(first = 37, top = -it - 1, last = 500 + it + 1))
        }
        assertEquals(emptyList<ChatTraceReason>(), saved)
        assertTrue("${trace.lines()}", trace.lines().size <= 3)
    }

    @Test
    fun `rows that only got other ids haven't moved`() {
        watch.laidOut(layout(first = 30))
        clock += 5_000
        val again = layout(first = 30)
        watch.laidOut(again.copy(rows = again.rows.map { it.copy(key = "hermes-${it.index}") }))
        assertEquals(emptyList<ChatTraceReason>(), saved)
        assertEquals("${trace.lines()}", 1, trace.lines().size)
    }

    @Test
    fun `messages and none on screen, twice in a row, is a blank chat, once`() {
        val blank = TranscriptLayout(emptyList(), total = 12, height = 1_000, scrolling = false)
        watch.look()
        watch.laidOut(blank)
        watch.look()
        watch.hidden()   // off screen the count starts over
        watch.look()
        assertEquals(emptyList<ChatTraceReason>(), saved)
        repeat(3) { watch.look() }
        assertEquals(listOf(ChatTraceReason.Blank), saved)
        watch.laidOut(TranscriptLayout(emptyList(), total = 0, height = 1_000, scrolling = false))
        repeat(3) { watch.look() }
        assertEquals("an empty chat is not blank", 1, saved.size)
    }
}
