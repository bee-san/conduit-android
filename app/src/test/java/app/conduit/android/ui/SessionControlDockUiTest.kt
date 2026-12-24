package app.conduit.android.ui

import android.app.Application
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.conduit.android.data.AppLanguages
import app.conduit.android.data.AppStrings
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.SessionControlAnswer
import app.conduit.android.proto.SessionControlSnapshot
import app.conduit.android.proto.SessionControlSnapshot.Goal
import app.conduit.android.proto.SessionControlSnapshot.Heartbeat
import app.conduit.android.proto.SessionControlSnapshot.Loop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class SessionControlDockUiTest {

    @get:Rule val composeRule = createComposeRule()

    private val conn = FakeConnection()
    private val controls = SessionControls(conn, CoroutineScope(Dispatchers.Main), { "s1" }, {})
    private var connected by mutableStateOf(true)
    private val actions get() = conn.sessionControlCalls.map { it.second to it.third }

    @Before @After fun resetStrings() { AppStrings.resolver = null }

    private fun show(snapshot: SessionControlSnapshot) {
        conn.sessionControlRun = { SessionControlAnswer(snapshot, null) }
        controls.apply(snapshot)
        composeRule.setContent { ConduitTheme { SessionControlDock(controls, connected) } }
    }

    private fun tap(text: String) = composeRule.onNodeWithText(text).performClick()
    private fun openMenu(caption: String) = composeRule.onNodeWithContentDescription("$caption options").performClick()

    @Test
    fun `captions say how far, how often and why it waits`() {
        assertEquals("Goal · turn 3 of 20", goalCaption(Goal("g", turnsUsed = 3, maxTurns = 20)))
        assertEquals("Goal", goalCaption(Goal("g")))
        assertEquals("Goal · paused", goalCaption(Goal("g", "paused", 3, 20)))
        assertEquals("Goal met", goalCaption(Goal("g", "done", 3, 20)))

        assertEquals("Loop · every 5 min", loopCaption(Loop("l", intervalSeconds = 300.0)))
        assertEquals("Loop · every 1 hr, 30 min", loopCaption(Loop("l", intervalSeconds = 5400.0)))
        assertEquals("Loop · every 1 min, 30 sec · run 2 of 10", loopCaption(Loop("l", intervalSeconds = 90.0, runs = 2, maxTicks = 10)))
        assertEquals("--times ends it before Hermes' cap", "Loop · every 2 hr · run 1 of 3", loopCaption(Loop("l", intervalSeconds = 7200.0, runs = 1, times = 3, maxTicks = 50)))
        assertEquals("a loop that sets its own pace", "Loop · every 1 min", loopCaption(Loop("l", currentDelay = 60.0)))
        assertEquals("Loop · waiting for the goal", loopCaption(Loop("l", deferredByGoal = true)))
        assertEquals("Loop · paused", loopCaption(Loop("l", "paused", deferredByGoal = true)))

        assertEquals("Heartbeat · every 30 min", heartbeatCaption(Heartbeat("h", intervalSeconds = 1800.0)))
        assertEquals("Heartbeat · paused", heartbeatCaption(Heartbeat("h", "paused", 1800.0)))
    }

    @Test
    fun `the interval is written in the app's language`() {
        val before = AppLanguages.selection
        AppLanguages.selection = "de"
        try {
            assertEquals("Loop · every 5 Min.", loopCaption(Loop("l", intervalSeconds = 300.0)))
        } finally {
            AppLanguages.selection = before
        }
    }

    @Test
    fun `nothing is drawn without a goal, loop or heartbeat`() {
        show(SessionControlSnapshot())
        composeRule.onNodeWithContentDescription("options", substring = true).assertDoesNotExist()
    }

    @Test
    fun `pause runs at once, clear asks first`() {
        show(SessionControlSnapshot(goal = Goal("Ship it")))
        openMenu("Goal")
        tap("Pause Goal")
        composeRule.runOnIdle { assertEquals(listOf(SessionControlAction.GoalPause to null), actions) }

        openMenu("Goal")
        tap("Clear Goal")
        composeRule.onNodeWithText("Clear this goal?").assertExists()
        tap("Cancel")
        composeRule.runOnIdle { assertEquals(1, actions.size) }

        openMenu("Goal")
        tap("Clear Goal")
        tap("Clear Goal")
        composeRule.runOnIdle { assertEquals(SessionControlAction.GoalClear to null, actions.last()) }
    }

    @Test
    fun `a paused row offers resume, a met goal only clear`() {
        show(SessionControlSnapshot(goal = Goal("Ship it", "done"), loop = Loop("check CI", "paused"), heartbeat = Heartbeat("news?", "paused")))
        openMenu("Goal met")
        composeRule.onNodeWithText("Pause Goal").assertDoesNotExist()
        composeRule.onNodeWithText("Resume Goal").assertDoesNotExist()
        tap("Clear Goal")
        tap("Cancel")
        openMenu("Loop · paused")
        tap("Resume Loop")
        openMenu("Heartbeat · paused")
        tap("Resume Heartbeat")
        composeRule.runOnIdle {
            assertEquals(listOf(SessionControlAction.LoopResume to null, SessionControlAction.HeartbeatResume to null), actions)
        }
    }

    @Test
    fun `criteria come off one by one or all together`() {
        show(SessionControlSnapshot(goal = Goal("Ship it", subgoals = listOf("tests pass", "docs updated"))))
        composeRule.onNodeWithText("Also: tests pass; docs updated").assertExists()
        openMenu("Goal")
        tap("Remove a Criterion")
        tap("docs updated")
        composeRule.runOnIdle { assertEquals(listOf(SessionControlAction.SubgoalRemove to 2), actions) }

        openMenu("Goal")
        tap("Remove a Criterion")
        tap("Remove All")
        composeRule.onNodeWithText("Remove every criterion?").assertExists()
        tap("Remove All")
        composeRule.runOnIdle { assertEquals(SessionControlAction.SubgoalClear to null, actions.last()) }
    }

    @Test
    fun `the menu waits for the connection`() {
        connected = false
        show(SessionControlSnapshot(goal = Goal("Ship it")))
        composeRule.onNodeWithContentDescription("Goal options").assertIsNotEnabled()
        connected = true
        composeRule.onNodeWithContentDescription("Goal options").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `typing on a phone held sideways leaves the room to the composer`() {
        lateinit var view: View
        controls.apply(SessionControlSnapshot(goal = Goal("Ship it")))
        composeRule.setContent {
            view = LocalView.current
            ConduitTheme { SessionControlDock(controls, connected) }
        }
        fun keyboard(up: Boolean) = composeRule.runOnIdle {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (up) 200 else 0))
                .setVisible(WindowInsetsCompat.Type.ime(), up).build()
            ViewCompat.dispatchApplyWindowInsets(view.rootView, insets)
        }
        composeRule.onNodeWithText("Ship it").assertExists()
        keyboard(up = true)
        composeRule.onNodeWithText("Ship it").assertDoesNotExist()
        keyboard(up = false)
        composeRule.onNodeWithText("Ship it").assertExists()
    }

    @Test
    fun `Hermes' answer leaves by itself, a refusal stays`() {
        composeRule.mainClock.autoAdvance = false
        show(SessionControlSnapshot(goal = Goal("Ship it")))
        conn.sessionControlRun = { SessionControlAnswer(SessionControlSnapshot(), "✓ Goal cleared.") }
        controls.run(SessionControlAction.GoalClear)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithText("✓ Goal cleared.").assertExists()
        composeRule.mainClock.advanceTimeBy(6_000)
        composeRule.onNodeWithText("✓ Goal cleared.").assertDoesNotExist()

        conn.sessionControlRun = { throw app.conduit.android.net.RpcError(4004, "No active goal.", null) }
        controls.run(SessionControlAction.GoalClear)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(20_000)
        composeRule.onNodeWithText("No active goal.").assertExists()
        assertTrue(controls.state.value.notice!!.failed)
    }
}
