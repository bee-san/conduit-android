package app.conduit.android.data

import android.app.Application
import android.os.HandlerThread
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatTraceTest {
    private var clock = 1_900_000_000_000L
    private val folder = File(Files.createTempDirectory("traces").toFile(), "chat")
    private val trace = ChatTrace { clock }.also { it.folder = folder; it.build = "0.3.1 (44)" }

    @Test
    fun `the recorder keeps the newest lines`() {
        assertTrue(trace.isEmpty)
        repeat(ChatTrace.MAX_LINES + 5) { trace.log("line $it") }
        val lines = trace.lines()
        assertEquals(ChatTrace.MAX_LINES, lines.size)
        assertTrue(lines.first(), lines.first().endsWith(" line 5"))
    }

    @Test
    fun `a reason saves once a minute and the five newest stay`() {
        assertNull("nothing to save", trace.save(ChatTraceReason.Jump))
        trace.log("moved 900 px")
        assertNotNull(trace.save(ChatTraceReason.Jump))
        clock += 30_000
        assertNull(trace.save(ChatTraceReason.Jump))
        assertNotNull("another reason has its own minute", trace.save(ChatTraceReason.Blank))
        repeat(6) {
            clock += 61_000
            assertNotNull(trace.save(ChatTraceReason.Storm))
        }
        assertEquals(List(5) { "storm" }, trace.saved().map { it.nameWithoutExtension.substringAfter('-') })

        val export = trace.export()!!
        assertTrue(export, export.startsWith("Chat trace: now, not saved\n"))
        assertEquals(5, Regex("Chat trace: storm, saved .*, Conduit 0.3.1 \\(44\\)").findAll(export).count())
        trace.clear()
        assertNull(trace.export())
        assertTrue(trace.isEmpty)
    }

    @Test
    fun `a freeze's report takes the stall just before it`() {
        trace.log("main thread away")
        trace.save(ChatTraceReason.Stall)
        assertTrue(trace.stallBefore(clock + 8_000)!!.contains("main thread away"))
        assertNull(trace.stallBefore(clock + 600_000))
        assertNull(trace.stallBefore(clock - 1))
    }

    @Test
    fun `a main thread that stops answering is saved with where it is stuck`() {
        val main = HandlerThread("stuck-main").apply { start() }
        val release = CountDownLatch(1)
        val watchdog = StallWatchdog(trace, System::currentTimeMillis, main.looper)
        try {
            watchdog.start()
            Thread.sleep(700)
            assertTrue("an answering thread is no stall", trace.saved().isEmpty())
            android.os.Handler(main.looper).post { release.await() }
            waitFor { trace.saved().isNotEmpty() }
            release.countDown()
            waitFor { "main thread back after" in trace.saved().single().readText() }
            val text = trace.saved().single().readText()
            assertTrue(text, text.startsWith("Chat trace: stall") && "CountDownLatch.await" in text)
            assertFalse(text, "\n\n" in text)
        } finally {
            release.countDown()
            watchdog.stop()
            main.quit()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.nanoTime() + 15_000_000_000
        while (!condition()) {
            check(System.nanoTime() < until) { "timed out" }
            Thread.sleep(20)
        }
    }
}
