package app.conduit.android.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.conduit.android.data.ChatTrace
import app.conduit.android.data.DeviceReports
import app.conduit.android.data.DiagLog
import app.conduit.android.data.DiagTraces
import app.conduit.android.net.SocketState
import app.conduit.android.push.DashboardRequest
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp")
class DiagnosticsScreenUiTest {
    @get:Rule val rule = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val fake = FakeConnection()
    private val connection = object : ConduitConnection by fake {
        override fun currentDashboardRequest() = DashboardRequest { _, path, _, _, _ ->
            Json.parseToJsonElement(
                when (path) {
                    "/api/status" -> """{"gateway_running":true,"gateway_state":"running","version":"1.4.0"}"""
                    "/api/logs" -> """{"lines":["gateway line one"]}"""
                    else -> """{"platforms":[{"name":"Telegram","state":"connected"}]}"""
                },
            ).jsonObject
        }
    }

    @Before fun setUp() {
        clear()
        ChatTrace.shared.folder = Files.createTempDirectory("traces").toFile()
    }

    @After fun clear() {
        DiagLog.clear()
        DiagTraces.clear()
        ChatTrace.shared.clear()
        ChatTrace.shared.folder = null
    }

    private fun crash(at: Long = System.currentTimeMillis()) =
        DeviceReports.saveCrash(DeviceReports.crashFolder(app), at, "0.3.1 (44)", IllegalStateException("words"))

    private fun waitForText(text: String) = rule.waitUntil(10_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun scrollTo(text: String) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))

    @Test
    fun `the page shows the gateway, what the phone kept and the gateway's log`() {
        DiagTraces.connection.begin("sign-in")
        DiagTraces.connection.note("Socket open")
        crash()
        ChatTrace.shared.log("moved 10 px")
        rule.setContent { ConduitTheme { DiagnosticsScreen(onBack = {}, connection = connection) } }
        waitForText("1.4.0")
        rule.onNodeWithText("Connected").assertIsDisplayed()
        scrollTo("Conduit timeline: sign-in")
        scrollTo("Crash, 0.3.1 (44)")
        scrollTo("Share chat traces")
        rule.onNodeWithText("Share chat traces").assertIsEnabled()
        scrollTo("Telegram")
        scrollTo("gateway line one")
        scrollTo("No events yet.")
    }

    @Test
    fun `without a connection it says so, offers a retry and still shows what the phone kept`() {
        fake.state.value = SocketState.Closed
        rule.setContent { ConduitTheme { DiagnosticsScreen(onBack = {}, connection = connection) } }
        waitForText("Retry connection")
        rule.onNodeWithText("Disconnected").assertIsDisplayed()
        scrollTo("No connection has been timed since Conduit opened.")
        scrollTo("No crashes or freezes are recorded.")
        scrollTo("Share chat traces")
        rule.onNodeWithText("Share chat traces").assertIsNotEnabled()
        rule.onNodeWithText("Connectors").assertDoesNotExist()
    }

    @Test
    fun `the sign-in screen's page has no gateway part`() {
        rule.setContent { ConduitTheme { DiagnosticsScreen(onBack = {}) } }
        waitForText("Diagnostics & logs")
        rule.onNodeWithText("Gateway").assertDoesNotExist()
        rule.onNodeWithText("Retry connection").assertDoesNotExist()
        scrollTo("Device reports")
    }

    @Test
    fun `the last connection's Copy takes the earlier ones' steps too`() {
        DiagTraces.connection.begin("sign-in")
        DiagTraces.connection.note("First step")
        DiagTraces.connection.begin("return to the app")
        DiagTraces.connection.note("Socket kept")
        rule.setContent { ConduitTheme { DiagnosticsScreen(onBack = {}) } }
        scrollTo("Conduit timeline: return to the app")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Copy"))
        rule.onNodeWithText("Copy").performClick()
        rule.onNodeWithText("Copied").assertExists()
        val copied = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(copied, "Earlier connections' steps:" in copied && "First step" in copied)
    }

    @Test
    fun `Clear asks first, then takes everything away`() {
        crash(at = 1_000)
        DiagTraces.connection.begin("sign-in")
        DiagTraces.connection.note("Socket open")
        ChatTrace.shared.log("moved 10 px")
        DiagLog.record("conn", "state=Open")
        rule.setContent { ConduitTheme { DiagnosticsScreen(onBack = {}) } }
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Clear").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, DiagLog.entries.value.size)

        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Clear").performClick()
        rule.onNode(hasText("Clear") and hasAnyAncestor(isDialog())).performClick()
        waitForText("Diagnostics cleared.")
        assertTrue(DiagLog.entries.value.isEmpty() && ChatTrace.shared.isEmpty)
        assertNull(DiagTraces.report())
        assertTrue(DeviceReports(app).load().isEmpty())
    }

    // --- the card after a crash ---

    @Test
    fun `the card after a crash asks once and Not now keeps the report`() {
        crash()
        val reports = DeviceReports(app)
        rule.setContent { ConduitTheme { CrashReportOverlay(reports) } }
        waitForText("Conduit closed unexpectedly last time")
        rule.onNodeWithText("Not now").performClick()
        rule.onNodeWithText("Conduit closed unexpectedly last time").assertDoesNotExist()
        assertTrue(reports.unasked().isEmpty())
        assertEquals(1, reports.load().size)
        assertNull("nothing was shared", shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `Share hands the report to Android's share sheet and the card is done`() {
        crash()
        val reports = DeviceReports(app)
        rule.setContent { ConduitTheme { CrashReportOverlay(reports) } }
        waitForText("Conduit closed unexpectedly last time")
        rule.onNodeWithText("Share").performClick()
        rule.waitUntil(10_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); reports.unasked().isEmpty() }
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(app).nextStartedActivity.action)
        val shared = File(app.cacheDir, "diagnostics/$DEVICE_REPORTS_FILE").readText()
        assertTrue(shared, "Crash, 0.3.1 (44)" in shared && "java.lang.IllegalStateException" in shared && "words" !in shared)
        rule.onNodeWithText("Not now").assertDoesNotExist()
        assertEquals("the report stays in the list", 1, reports.load().size)
    }

    @Test
    fun `no crash, no card`() {
        rule.setContent { ConduitTheme { CrashReportOverlay(DeviceReports(app)) } }
        rule.waitForIdle()
        rule.onNodeWithText("Not now").assertDoesNotExist()
    }

    @Test
    fun `a report that can't be written keeps the card and offers another try`() {
        crash()
        val reports = DeviceReports(app)
        // A file where the folder should be: nothing can be written into it.
        val folder = File(app.cacheDir, "diagnostics").apply { deleteRecursively(); writeText("") }
        rule.setContent { ConduitTheme { CrashReportOverlay(reports) } }
        waitForText("Conduit closed unexpectedly last time")
        rule.onNodeWithText("Share").performClick()
        waitForText("Couldn't share the report.")
        rule.onNodeWithText("Try Again").assertIsDisplayed()
        assertEquals(1, reports.unasked().size)
        folder.delete()
    }
}
