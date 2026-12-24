package app.conduit.android.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.conduit.android.data.ComposerAction
import app.conduit.android.data.AppStrings
import app.conduit.android.proto.*
import app.conduit.android.proto.SessionControlSnapshot.*
import app.conduit.android.ui.theme.*
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class ZzDockShotsTest {
    @get:Rule val rule = createComposeRule()
    private val conn = FakeConnection()
    private val controls = SessionControls(conn, CoroutineScope(Dispatchers.Main), { "s1" }, {})
    private val all = SessionControlSnapshot(
        Goal("Get the release notes, the changelog and the upgrade guide ready for version two", turnsUsed = 3, maxTurns = 20, subgoals = listOf("links checked", "screenshots are current")),
        Loop("Check the build and tell me when it is green", intervalSeconds = 300.0, runs = 2, maxTicks = 10, until = "the build is green"),
        Heartbeat("Anything new in the inbox?", "paused", 1800.0),
    )

    private fun mount() = rule.setContent {
        ConduitTheme {
            Box(Modifier.fillMaxSize()) {
                ConduitBackdrop(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                        SessionControlDock(controls, true, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        Composer(text = "", placeholder = "Message Hermes…", replyReference = null, action = ComposerAction.Unavailable,
                            onTextChange = {}, onSend = {}, onStop = {}, onSubmitMode = {}, onRemoveReply = {}, onOpenContext = {}, onVoice = {})
                    }
                }
            }
        }
    }

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.runOnUiThread {
            val views = WindowInspector.getGlobalWindowViews()
            val root = views.maxByOrNull { it.width * it.height }!!
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            views.forEach { v -> val p = IntArray(2); v.getLocationOnScreen(p); c.save(); c.translate(p[0].toFloat(), p[1].toFloat()); v.draw(c); c.restore() }
            File("build/shots").mkdirs()
            File("build/shots/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun dark() {
        controls.apply(SessionControlSnapshot(goal = all.goal)); mount(); shot("goal-dark")
        rule.onNodeWithContentDescription("options", substring = true).performClick(); shot("menu-dark")
        rule.onNodeWithText("Remove a Criterion").performClick(); shot("criteria-dark")
        rule.onNodeWithText("Remove All").performClick(); shot("confirm-dark")
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnUiThread { controls.apply(all) }; shot("all-dark")
        conn.sessionControlRun = { throw app.conduit.android.net.RpcError(4004, "No active goal.", null) }
        rule.runOnUiThread { controls.apply(SessionControlSnapshot(goal = Goal("Ship it", "done"))); controls.run(SessionControlAction.GoalClear) }; shot("refused-dark")
        conn.sessionControlRun = { SessionControlAnswer(SessionControlSnapshot(goal = Goal("Ship it", "paused")), "⏸ Goal paused: Ship it") }
        rule.runOnUiThread { controls.run(SessionControlAction.GoalPause) }; shot("paused-dark")
    }

    @Test @Config(fontScale = 1.8f) fun large() { controls.apply(all); mount(); shot("all-large") }

    @Test fun light() {
        AppearanceSettings.setPreference(org.robolectric.RuntimeEnvironment.getApplication(), ThemePreference.LIGHT); controls.apply(all); mount(); shot("all-light")
    }
}
