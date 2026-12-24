package app.conduit.android.data

import app.conduit.android.net.AuthError
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.RpcError
import java.io.File
import java.net.UnknownHostException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagTracesTest {
    private var clock = 1_000_000L
    private val now = { clock }

    @Test
    fun `a step says when it came, how long it took and how it failed`() {
        val trace = TimelineTrace(now)
        trace.note("Before any run")
        assertNull(trace.report())
        trace.begin("return to the app")
        clock += 250
        trace.note("Signed in", since = clock - 200)
        clock += 1_000
        trace.note("Socket open", since = clock - 1_000, error = UnknownHostException("home.example.ts.net"))
        assertEquals(
            "Conduit timeline: return to the app\n+0.25 s   Signed in (0.20 s)\n+1.25 s   Socket open failed after 1.00 s: name lookup failed",
            trace.report(),
        )
    }

    @Test
    fun `a failure never quotes a host or the server`() {
        val secret = "chat Holiday plans on home.example.ts.net"
        val errors = listOf(
            RpcError(4007, secret, null), DashboardHttpException(500, secret), AuthError.Network(UnknownHostException(secret)),
            AuthError.Server(502), IllegalStateException(secret), CancellationException(secret),
        )
        assertEquals(
            listOf("gateway error 4007", "HTTP 500", "name lookup failed", "HTTP 502", "IllegalStateException", "cancelled"),
            errors.map(::traceReason),
        )
    }

    @Test
    fun `steps past the window or the cap are counted, not kept`() {
        val trace = ConnectionTrace(now)
        trace.begin("sign-in")
        repeat(StepTimeline.MAX_STEPS + 3) { trace.note("step $it") }
        clock += StepTimeline.WINDOW_MS + 1
        repeat(2) { trace.note("ordinary use") }
        val report = trace.report()!!
        assertTrue(report, report.endsWith("(3 more steps not recorded)\n(recording stopped 120 s after the start)"))
        assertFalse(report, "ordinary use" in report)
    }

    @Test
    fun `a send held for long and a long call still say how they ended`() {
        val send = SendTrace(now)
        send.hold(send.tapped(hasText = true, files = 0, screenshot = false), "pending-1")
        clock += 10 * 60_000
        send.note(send.tapOf("pending-1"), "Hermes took it")
        assertEquals(StepTimeline.Step(600_000, "Hermes took it"), send.timeline!!.steps.last())
    }

    @Test
    fun `a return that kept its socket doesn't say the chat isn't ready`() {
        val trace = ConnectionTrace(now)
        trace.begin("return to the app")
        trace.note(StepTimeline.SOCKET_KEPT)
        assertTrue(trace.timeline!!.summary(), trace.timeline!!.summary().endsWith("return to the app: socket kept"))
    }

    @Test
    fun `a drop starts the timeline its reconnect goes on with`() {
        val trace = ConnectionTrace(now)
        trace.begin("sign-in")
        trace.note("Socket open", clock - 100)
        clock += 125_000
        trace.dropped("keepalive unanswered", 125_000)
        clock += 1_000
        trace.note(StepTimeline.SOCKET_OPEN, clock - 300)
        trace.note(StepTimeline.CHAT_READY, clock - 100)

        val report = trace.report()!!
        assertTrue(report, report.startsWith("Conduit timeline: connection drop\n+0.00 s   Dropped after 2 min 5 s: keepalive unanswered\n+1.00 s   Socket open (0.30 s)"))
        assertTrue(report, "Earlier connections, newest first:" in report && "sign-in: chat not ready, new socket" in report)
        assertTrue(report, "Connection drops since launch: 1\n" in report && ", open 2 min 5 s: keepalive unanswered" in report)
    }

    @Test
    fun `only the last ten drops are listed and all are counted`() {
        val trace = ConnectionTrace(now)
        repeat(12) { trace.dropped("cause $it", 1_000) }
        val report = trace.report()!!.substringAfter("Connection drops")
        assertTrue(report, report.startsWith(" since launch: 12\n"))
        assertFalse(report, "cause 1\n" in report)
        assertTrue(report, "cause 2\n" in report && "cause 11" in report)
    }

    @Test
    fun `a request has a step only when it was slow or failed, by its method alone`() {
        val trace = ConnectionTrace(now)
        trace.begin("sign-in")
        trace.requested("session.list", clock - 40, null)
        trace.requested("session.resume", clock - 1_200, null)
        trace.requested("model.options", clock - 10, RpcError(-32000, "secret", null))
        trace.requested("session.usage", clock - 5_000, CancellationException("left the screen"))
        assertEquals(
            listOf("Request session.resume (1.20 s)", "Request model.options failed after 0.01 s: gateway error -32000"),
            trace.timeline!!.steps.map { it.label },
        )
    }

    @Test
    fun `earlier connections survive a launch, the newest twenty`() {
        val file = File(Files.createTempDirectory("diag").toFile(), "diagnostics/connections.json")
        val before = ConnectionTrace(now).apply { restore(file) }
        repeat(23) {
            clock += 1_000
            before.begin("return $it")
            before.note("Socket kept")
        }
        before.save()
        before.note("Chat ready")
        before.save()   // the same timeline again, with what landed since

        clock += 1_000
        val after = ConnectionTrace(now)
        after.begin("app start")   // begun before the file was read
        after.note("Signed in")
        after.restore(file)
        val lines = after.report()!!.substringAfter("newest first:\n").lines()
        assertEquals(20, lines.size)
        assertTrue(lines.first(), "return 22: chat ready" in lines.first())
        assertTrue(lines.last(), "return 3:" in lines.last())
        assertTrue(after.earlierSteps()!!.startsWith("Conduit timeline: return 22\n"))

        after.clear()
        assertNull(after.report())
        assertFalse(file.exists())
    }

    @Test
    fun `a cold launch counts from the process start, a later sign-in from itself`() {
        val trace = ConnectionTrace(now)
        trace.processStartedAt = clock - 1_500
        trace.beginSaved()
        assertEquals("app start", trace.timeline!!.trigger)
        assertEquals(StepTimeline.Step(1_500, "Sign-in starts"), trace.timeline!!.steps.single())
        clock += 5_000
        trace.beginSaved()
        assertEquals("saved sign-in", trace.timeline!!.trigger)

        // A process Android started long before anyone opened the app.
        val idle = ConnectionTrace(now).apply { processStartedAt = clock - 60_000 }
        idle.beginSaved()
        assertEquals("saved sign-in", idle.timeline!!.trigger)
    }

    @Test
    fun `an earlier tap's send never writes into a later tap's trace`() {
        val trace = SendTrace(now)
        val first = trace.tapped(hasText = true, files = 0, screenshot = false)
        val second = trace.tapped(hasText = false, files = 2, screenshot = true)
        trace.note(first, "Hermes took it")
        trace.note(null, "A call's request")
        trace.hold(second, "pending-1")
        trace.note(trace.tapOf("pending-1"), "Hermes took it")
        trace.note(trace.tapOf("pending-9"), "Another chat's message")
        assertEquals(
            listOf("Send tapped: no text, 2 files, a screenshot", "Held until connected", "Hermes took it"),
            trace.timeline!!.steps.map { it.label },
        )
    }

    @Test
    fun `a long call keeps its setup and its newest steps`() {
        val trace = RunTrace("call", now)
        trace.note("Nothing runs yet")
        assertNull(trace.report())
        trace.begin("Gemini Live")
        repeat(RunTrace.MAX_STEPS + 4) { trace.note("step $it") }
        trace.end("Ended")
        trace.note("after the end")
        val lines = trace.report()!!.lines()
        assertEquals("Last Gemini Live call:", lines.first())
        assertEquals("+0.00 s Starting call", lines[1])
        assertEquals("… 6 steps not kept", lines[RunTrace.KEPT_FIRST + 1])
        assertEquals("+0.00 s Ended", lines.last())
        assertEquals(RunTrace.MAX_STEPS + 2, lines.size)
    }
}
