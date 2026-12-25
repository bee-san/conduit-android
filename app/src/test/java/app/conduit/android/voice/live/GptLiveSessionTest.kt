package app.conduit.android.voice.live

import app.conduit.android.net.DashboardHttpException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GptLiveSessionTest : GptLiveSession.Listener {
    private val host = FakeGptLiveHost()
    private val states = mutableListOf<GptLiveSession.State>()
    private val events = mutableListOf<GptLiveProtocol.ServerEvent>()
    private lateinit var peer: FakeGptLivePeer
    private lateinit var session: GptLiveSession

    override fun onStateChange(session: GptLiveSession, state: GptLiveSession.State) { states += state }
    override fun onEvent(event: GptLiveProtocol.ServerEvent) { events += event }

    private fun session(voice: String? = null, test: suspend TestScope.() -> Unit) = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        session = GptLiveSession(
            scope, GptLiveClient(host) { "default" }, GptLiveBilling.Subscription, emptyList(), voice, "rules",
            this@GptLiveSessionTest, now = { currentTime },
        ) { listener -> FakeGptLivePeer(listener).also { peer = it } }
        try {
            session.start()
            test()
        } finally {
            session.stop()
            scope.cancel()
        }
    }

    @Test fun isReadyOnceGptLiveStarts() = session {
        assertEquals("v=0 answer", peer.answer)
        assertFalse(session.append("early", GptLiveProtocol.Channel.Speakable))
        peer.started()
        assertEquals(listOf(GptLiveSession.State.Ready), states)
        assertTrue(session.append("Done", GptLiveProtocol.Channel.Speakable, "d1"))
        assertEquals(listOf("Done"), peer.appended("session.commentary.append"))
        advanceTimeBy(60_000)
        assertEquals(1, states.size)
    }

    @Test fun aCallThatNeverStartsFailsAndClosesThePeer() = session {
        // Never connected: two windows. The microphone must not stay open.
        advanceTimeBy(2 * GptLiveSession.START_TIMEOUT_MS - 1)
        assertEquals(emptyList<GptLiveSession.State>(), states)
        advanceTimeBy(2)
        assertTrue(states.single() is GptLiveSession.State.Failed)
        assertTrue(peer.closed)
    }

    @Test fun aLateConnectionStillGetsTimeToStart() = session {
        advanceTimeBy(GptLiveSession.START_TIMEOUT_MS - 1_000)
        peer.listener.onConnected()
        advanceTimeBy(GptLiveSession.START_AFTER_CONNECT_MS - 1)
        assertEquals(emptyList<GptLiveSession.State>(), states)
        advanceTimeBy(2)
        assertTrue(states.single() is GptLiveSession.State.Failed)
    }

    @Test fun aChosenVoiceIsNamedWhenNothingStarts() = session(voice = "sol") {
        advanceTimeBy(2 * GptLiveSession.START_TIMEOUT_MS + 1)
        assertTrue((states.single() as GptLiveSession.State.Failed).message.contains("Sol"))
    }

    @Test fun theHostsRefusalEndsTheAttempt() {
        host.onSession = { throw DashboardHttpException(403, "Sign in to Codex again") }
        session {
            assertEquals(listOf(GptLiveSession.State.Failed("Sign in to Codex again", isTerminal = true)), states)
            assertTrue(peer.closed)
        }
    }

    @Test fun aShortInterruptionIsSurvivedAndALongOneDropsTheCall() = session {
        peer.started()
        peer.listener.onInterrupted(true)
        advanceTimeBy(GptLiveSession.RECONNECT_GRACE_MS - 1)
        peer.listener.onInterrupted(false)
        advanceTimeBy(60_000)
        assertEquals(listOf<GptLiveSession.State>(GptLiveSession.State.Ready), states)
        peer.listener.onInterrupted(true)
        advanceTimeBy(GptLiveSession.RECONNECT_GRACE_MS + 1)
        assertEquals(GptLiveSession.State.Dropped, states.last())
        assertTrue(peer.closed)
    }

    @Test fun quietEndsTheTurnsGaDoesNotEnd() = session {
        peer.started()
        peer.user("what is")
        peer.model("Hm")
        advanceTimeBy(GptLiveProtocol.MODEL_QUIET_MS + 1)
        assertEquals(GptLiveProtocol.ServerEvent.TurnDone(false, "Hm"), events.last())
        advanceTimeBy(GptLiveProtocol.USER_QUIET_MS)
        assertEquals(GptLiveProtocol.ServerEvent.TurnDone(true, "what is"), events.last())
    }

    @Test fun stoppingSaysGoodbyeToGptLiveOnceAndTellsNobody() = session {
        peer.started()
        session.stop()
        session.stop()
        assertEquals(listOf(GptLiveProtocol.closeMessage()), peer.sent)
        assertTrue(peer.closed)
        peer.listener.onDisconnected()
        assertEquals(listOf<GptLiveSession.State>(GptLiveSession.State.Ready), states)
    }
}
