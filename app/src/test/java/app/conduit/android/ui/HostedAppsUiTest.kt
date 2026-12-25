package app.conduit.android.ui

import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.ConnectorServer
import app.conduit.android.data.FakeApps
import app.conduit.android.data.HostedApp
import app.conduit.android.data.HostedAppState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h900dp")
class HostedAppsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val hermes = FakeApps().apply {
        answers["connectors.connect"] = { FakeApps.operation("initiated", "https://portal.example.com/c/1") }
        answers["connectors.operation.status"] = { FakeApps.operation("initiated", account = "new") }
        answers["connectors.tools"] = {
            """{"tools":[{"slug":"GMAIL_SEND","name":"Send email","facet":"write"},{"slug":"GMAIL_READ","name":"Read email","facet":"read"}]}"""
        }
    }

    private lateinit var model: HostedAppsViewModel

    private fun show(app: String? = null, suggested: List<String> = emptyList()) {
        val connection = FakeConnection().apply { hostedApps = hermes.api }
        composeRule.setContent {
            model = rememberHostedApps(connection)!!
            ConduitTheme { HostedAppsScreen(model, connected = true, onBack = {}, app = app, suggested = suggested) }
        }
        composeRule.waitForIdle()
    }

    private fun app(slug: String, state: HostedAppState) =
        HostedApp(slug, slug, "", "", null, state, connected = state != HostedAppState.Available, emptyList(), emptyList(), null)

    @Test
    fun `the tab lists the apps to fix first, and others only for a search`() {
        val apps = listOf(app("gmail", HostedAppState.Connected), app("notion", HostedAppState.Expired), app("google_drive", HostedAppState.Available))
        assertEquals(listOf("notion", "gmail"), connectorsTabApps(apps, "").map { it.slug })
        assertEquals(listOf("gmail"), connectorsTabApps(apps, "gmail").map { it.slug })
        assertEquals(listOf("google_drive"), connectorsTabApps(apps, "goo").map { it.slug })
    }

    @Test
    fun `an app picked in the directory signs in on its own page`() {
        show(suggested = listOf("slack"))
        composeRule.onNodeWithText("Suggested").assertExists()
        composeRule.onAllNodesWithText("Slack").onFirst().performClick()
        composeRule.onNodeWithText("Connect Slack").performClick()
        composeRule.waitForIdle()
        val opened = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals("https://portal.example.com/c/1", opened.dataString)
        composeRule.onNodeWithText("Waiting for the sign-in…").assertIsNotEnabled()
        composeRule.onNodeWithText("Stop Waiting").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Connect Slack").assertIsEnabled()
        assertEquals(1, hermes.asked("connection.respond").size)
    }

    @Test
    fun `a tool is switched off for Hermes`() {
        show(app = "gmail")
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("Toggle Send email"))
        composeRule.onNodeWithContentDescription("Toggle Send email").performClick()
        composeRule.waitForIdle()
        assertTrue(hermes.asked("connectors.policy.set").single().toString().contains(""""disabled_tools":["GMAIL_SEND"]"""))
    }

    @Test
    fun `rules Hermes couldn't read lock the switches and a new sign-in`() {
        hermes.answers["connectors.policy.get"] = { throw FakeApps.refusal("TIMEOUT") }
        show(app = "slack")
        composeRule.onNodeWithText("Connect Slack").assertIsNotEnabled()
        composeRule.onNode(hasText("it can't tell yet whether Slack is allowed", substring = true)).assertExists()
    }

    @Test
    fun `another account needs a name of its own`() {
        show(app = "gmail")
        composeRule.onNodeWithText("Add Another Account").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("work")
        composeRule.onNodeWithText("Another account of this app already has that name.").assertExists()
        composeRule.onNodeWithText("Sign In").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("-2")
        composeRule.onNodeWithText("Sign In").performClick()
        composeRule.waitForIdle()
        assertTrue(hermes.asked("connectors.connect").single().toString().contains(""""alias":"work-2""""))
    }

    @Test
    fun `a new account isn't signed in once the rules can't be read`() {
        show(app = "gmail")
        composeRule.onNodeWithText("Add Another Account").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("home")
        hermes.answers["connectors.policy.get"] = { throw FakeApps.refusal("TIMEOUT") }
        composeRule.runOnUiThread { model.reload() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign In").performClick()
        composeRule.onNode(hasText("it can't tell yet whether Gmail is allowed", substring = true)).assertExists()
        assertTrue(hermes.asked("connectors.connect").isEmpty())
    }

    @Test
    fun `an app's page doesn't have the tab test its servers again`() {
        val connection = FakeConnection().apply {
            hostedApps = hermes.api
            connectors = listOf(ConnectorServer("files", "stdio", null, "files-mcp", emptyList(), null, enabled = true, plugin = null))
        }
        composeRule.setContent { ConduitTheme { CapabilitiesScreen(connection, onBack = {}) } }
        composeRule.onNodeWithText("Connectors").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("files"), connection.connectorTests)
        composeRule.onNodeWithText("Gmail").performClick()
        composeRule.onNodeWithText("Accounts").assertExists()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Browse Apps").assertExists()
        composeRule.waitForIdle()
        assertEquals(listOf("files"), connection.connectorTests)
    }

    @Test
    fun `apps that couldn't be read can be asked for again on the tab`() {
        val list = hermes.answers.getValue("connectors.list")
        hermes.answers["connectors.list"] = { throw IOException("Hermes didn't answer.") }
        val connection = FakeConnection().apply { hostedApps = hermes.api }
        composeRule.setContent { ConduitTheme { CapabilitiesScreen(connection, onBack = {}) } }
        composeRule.onNodeWithText("Connectors").performClick()
        composeRule.onNodeWithText("Apps").assertExists()
        hermes.answers["connectors.list"] = list
        composeRule.onNodeWithText("Try Again").performClick()
        composeRule.onNodeWithText("Gmail").assertExists()
    }

    @Test
    fun `a rotation keeps the app's page and the account being named`() {
        val connection = FakeConnection().apply { hostedApps = hermes.api }
        val tester = StateRestorationTester(composeRule)
        tester.setContent { ConduitTheme { HostedAppsScreen(rememberHostedApps(connection)!!, connected = true, onBack = {}) } }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Gmail").onFirst().performClick()
        composeRule.onNodeWithContentDescription("Actions for work").performClick()
        composeRule.onNodeWithText("Rename Account").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("x")
        tester.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Rename Account").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Add Another Account").assertExists()
    }

    @Test
    fun `disconnecting asks first`() {
        show(app = "gmail")
        composeRule.onNodeWithContentDescription("Actions for work").performClick()
        composeRule.onNodeWithText("Disconnect").performClick()
        assertTrue(hermes.asked("connectors.accounts.remove").isEmpty())
        composeRule.onNodeWithText("Disconnect").performClick()
        composeRule.waitForIdle()
        assertEquals("""[{"connection_id":"a1"}]""", hermes.asked("connectors.accounts.remove").toString())
    }
}
