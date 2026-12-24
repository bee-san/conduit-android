package app.conduit.android.data

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Notices the main thread not coming back for two seconds and saves what the chat did before it,
 * with where the thread is stuck (iOS `MainThreadHangWatchdog`). Runs only while Conduit is on
 * screen. Uptime, not the wall clock: a sleeping phone is no stall.
 */
class StallWatchdog(
    private val trace: ChatTrace = ChatTrace.shared,
    private val clock: () -> Long = SystemClock::uptimeMillis,
    private val main: Looper = Looper.getMainLooper(),
) {
    private val handler = Handler(main)
    private var watcher: Thread? = null

    @Synchronized
    fun start() {
        if (watcher != null) return
        watcher = thread(name = "stall-watchdog", isDaemon = true) { runCatching { watch() } }
    }

    @Synchronized
    fun stop() {
        watcher?.interrupt()
        watcher = null
    }

    /** Ends with the InterruptedException [stop] raises. */
    private fun watch() {
        while (true) {
            val asked = clock()
            val answered = CountDownLatch(1)
            handler.post { answered.countDown() }
            if (!answered.await(STALL_MS, TimeUnit.MILLISECONDS)) {
                trace.log("main thread away for 2 s, at:")
                main.thread.stackTrace.take(MAX_FRAMES).forEach { trace.log("    $it") }
                val saved = trace.save(ChatTraceReason.Stall)
                answered.await()
                val back = "main thread back after ${clock() - asked} ms"
                trace.log(back)
                runCatching { saved?.appendText("$back\n") }
            }
            Thread.sleep(CHECK_MS)
        }
    }

    private companion object {
        const val STALL_MS = 2_000L
        const val CHECK_MS = 500L
        const val MAX_FRAMES = 60
    }
}
