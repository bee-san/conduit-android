package app.conduit.android.ui

import androidx.lifecycle.viewModelScope
import app.conduit.android.data.ChatIds
import app.conduit.android.net.RpcError
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.SessionControlAnswer
import app.conduit.android.proto.SessionControlSnapshot
import app.conduit.android.proto.SlashExecResult
import app.conduit.android.proto.StreamEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A chat's goal, loop and heartbeat through its view model. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionControlsTest {

    private val live = "live-s1"
    private val goal = SessionControlSnapshot.Goal("Ship it", subgoals = listOf("tests pass", "docs updated"))
    private val withGoal = SessionControlSnapshot(goal = goal)
    private val withLoop = SessionControlSnapshot(loop = SessionControlSnapshot.Loop("check CI", intervalSeconds = 300.0))
    private val conn = FakeConnection().apply { sessionControlRead = { withGoal } }

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        HeldSends.clear()
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun openChat() = ChatViewModel.forStored(conn, "s1")
    private val ChatViewModel.dock get() = sessionControls.state.value

    @Test
    fun `opening a chat reads its controls, and only its own updates change them`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        assertEquals(listOf(live), conn.sessionControlReads)
        assertEquals(withGoal, vm.dock.snapshot)

        conn.events.emit(StreamEvent.SessionControl("another", withLoop))
        advanceUntilIdle()
        assertEquals(withGoal, vm.dock.snapshot)

        conn.events.emit(StreamEvent.SessionControl(live, withLoop))
        advanceUntilIdle()
        assertEquals(withLoop, vm.dock.snapshot)
    }

    @Test
    fun `a reconnect reads them again, and a failed read keeps them`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        conn.sessionControlRead = { withLoop }
        conn.reconnected.emit(Unit)
        advanceUntilIdle()
        assertEquals(withLoop, vm.dock.snapshot)

        conn.sessionControlRead = { throw RpcError(-32601, "unknown method: session.control.read", null) }
        conn.reconnected.emit(Unit)
        advanceUntilIdle()
        assertEquals(withLoop, vm.dock.snapshot)
    }

    @Test
    fun `a read that newer word overtook is dropped`() = runTest {
        val answer = CompletableDeferred<SessionControlSnapshot>()
        conn.sessionControlRead = { answer.await() }
        val vm = openChat()
        advanceUntilIdle()
        conn.events.emit(StreamEvent.SessionControl(live, withLoop))
        advanceUntilIdle()
        answer.complete(withGoal)
        advanceUntilIdle()
        assertEquals(withLoop, vm.dock.snapshot)
    }

    @Test
    fun `an action shows Hermes' answer, and a second one waits for it`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        val answer = CompletableDeferred<SessionControlAnswer>()
        conn.sessionControlRun = { answer.await() }
        vm.sessionControls.run(SessionControlAction.GoalPause)
        vm.sessionControls.run(SessionControlAction.GoalClear)
        advanceUntilIdle()
        assertTrue(vm.dock.working)

        val paused = SessionControlSnapshot(goal = goal.copy(status = "paused"))
        answer.complete(SessionControlAnswer(paused, "Goal paused"))
        advanceUntilIdle()
        assertEquals(listOf(Triple(live, SessionControlAction.GoalPause, null)), conn.sessionControlCalls)
        assertEquals(SessionControls.State(paused, notice = SessionControls.Notice("Goal paused", failed = false)), vm.dock)
        assertTrue("a pause sends nothing", conn.sendCalls.isEmpty())
    }

    @Test
    fun `an answer without controls has the dock read them`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        conn.sessionControlRead = { withLoop }
        vm.sessionControls.run(SessionControlAction.GoalClear)
        advanceUntilIdle()
        assertEquals(withLoop, vm.dock.snapshot)
    }

    @Test
    fun `a refusal, a lost connection and a timeout say so and free the dock`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        val failures: List<Pair<suspend () -> Nothing, String>> = listOf(
            suspend { throw RpcError(4004, "No active goal.", null) } to "No active goal.",
            suspend { throw RpcSocketClosedException("socket is not open") } to
                app.conduit.android.net.DashboardHttpException.NETWORK_MESSAGE,
            suspend { withTimeout(10) { awaitCancellation() } } to "Hermes didn't answer.",
        )
        for ((failure, words) in failures) {
            conn.sessionControlRun = { failure() }
            vm.sessionControls.run(SessionControlAction.GoalClear)
            advanceUntilIdle()
            assertEquals(SessionControls.State(withGoal, notice = SessionControls.Notice(words, failed = true)), vm.dock)
        }
    }

    @Test
    fun `a failure goes with the last row, not before`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        conn.sessionControlRun = { throw RpcSocketClosedException("socket is not open") }
        vm.sessionControls.run(SessionControlAction.GoalClear)
        advanceUntilIdle()
        conn.events.emit(StreamEvent.SessionControl(live, withLoop))
        advanceUntilIdle()
        assertTrue(vm.dock.notice!!.failed)

        conn.events.emit(StreamEvent.SessionControl(live, SessionControlSnapshot()))
        advanceUntilIdle()
        assertEquals(SessionControls.State(), vm.dock)
    }

    @Test
    fun `a criterion goes by its place from one, and not once the list has changed`() = runTest {
        val vm = openChat()
        advanceUntilIdle()
        vm.sessionControls.removeCriterion(1, "docs updated")
        advanceUntilIdle()
        val removed = Triple(live, SessionControlAction.SubgoalRemove, 2)
        assertEquals(listOf(removed), conn.sessionControlCalls)

        vm.sessionControls.removeCriterion(1, "tests pass")
        advanceUntilIdle()
        assertEquals(listOf(removed), conn.sessionControlCalls)
        assertEquals("The goal's criteria changed. Pick the one to remove again.", vm.dock.notice?.text)
    }

    @Test
    fun `resuming a goal sends the turn Hermes hands back, after a reply that is running`() = runTest {
        conn.sessionControlRun = { SessionControlAnswer(withGoal, "Goal resumed", prompt = "Keep going.") }
        val vm = openChat()
        advanceUntilIdle()
        vm.sessionControls.run(SessionControlAction.GoalResume)
        advanceUntilIdle()
        assertEquals(listOf(live to "Keep going."), conn.sendCalls)

        conn.events.emit(StreamEvent.Running(live, true))
        advanceUntilIdle()
        vm.sessionControls.run(SessionControlAction.GoalResume)
        advanceUntilIdle()
        assertEquals(1, conn.sendCalls.size)
        assertEquals(listOf(live to "Keep going."), conn.queuedSendCalls)
    }

    @Test
    fun `a resumed goal's turn that times out says so and leaves the chat free`() = runTest {
        conn.sessionControlRun = { SessionControlAnswer(withGoal, "Goal resumed", prompt = "Keep going.") }
        conn.sendHandler = { _, _, _, _ -> withTimeout(10) { awaitCancellation() } }
        val vm = openChat()
        advanceUntilIdle()
        vm.sessionControls.run(SessionControlAction.GoalResume)
        advanceUntilIdle()
        assertEquals("Failed to send: Hermes didn't answer.", vm.state.value.error)
        assertFalse(vm.state.value.busy)
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("Goal resumed", vm.dock.notice?.text)
    }

    @Test
    fun `leaving the chat doesn't strand a goal Hermes just resumed`() = runTest {
        val answer = CompletableDeferred<SessionControlAnswer>()
        conn.sessionControlRun = { answer.await() }
        val vm = openChat()
        advanceUntilIdle()
        vm.sessionControls.run(SessionControlAction.GoalResume)
        advanceUntilIdle()
        vm.viewModelScope.cancel()
        answer.complete(SessionControlAnswer(withGoal, null, prompt = "Keep going."))
        advanceUntilIdle()
        assertEquals(listOf(live to "Keep going."), conn.sendCalls)
    }

    @Test
    fun `a typed goal command has the dock read, another command doesn't`() = runTest {
        conn.slashExecResult = SlashExecResult.Print("ok")
        val vm = ChatViewModel(conn, ChatIds(live = live, stored = "s1"))
        advanceUntilIdle()
        vm.send("/status")
        advanceUntilIdle()
        assertTrue(conn.sessionControlReads.isEmpty())
        assertTrue(vm.dock.snapshot.isEmpty)

        vm.send("/goal Ship it")
        advanceUntilIdle()
        assertEquals(withGoal, vm.dock.snapshot)
        assertFalse(vm.dock.working)
    }
}
