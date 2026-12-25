package app.conduit.android.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.AppStrings
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.proto.ConnectionAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class ConnectionCardUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val answers = mutableListOf<ConnectionAnswer>()
    private var card by mutableStateOf(ConnectionActivity("", 0, emptyList()))

    @Before
    @After
    fun resetStrings() {
        AppStrings.resolver = null
    }

    private fun show(target: String) {
        card = ConnectionActivity.from(Json.parseToJsonElement("""{"op_id":"op1","seq":1,"targets":[$target]}""").jsonObject)!!
        composeRule.setContent { MaterialTheme(typography = ConduitTypography) { ConnectionCard(card, answers::add) } }
    }

    @Test
    fun `an install shows what it runs and waits for its required key`() {
        show(
            """{"name":"github","kind":"mcp","action":"install","state":"pending","launch":{"kind":"stdio","target":"npx -y github-mcp"},
               "required_env":[{"name":"TOKEN","required":true,"secret":true,"default":"never-shown"}]}""",
        )
        composeRule.onNodeWithText("Runs: npx -y github-mcp").assertExists()
        composeRule.onNodeWithText("never-shown", substring = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Install Github").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction() and hasText("TOKEN (required)")).performTextInput("ghp_x")
        composeRule.onNodeWithContentDescription("Install Github").assertIsEnabled().performClick()
        assertEquals(mapOf("TOKEN" to "ghp_x"), (answers.single() as ConnectionAnswer.Approve).env)
    }

    @Test
    fun `connect opens the sign-in page`() {
        show("""{"name":"gmail","kind":"connector","action":"connect","state":"initiated","connect_url":"https://portal.example.com/c/1"}""")
        composeRule.onNodeWithContentDescription("Connect Gmail").performClick()
        val opened = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals("https://portal.example.com/c/1", opened.dataString)
        composeRule.onNodeWithText("Waiting for the sign-in…").assertExists()
    }

    @Test
    fun `one app can be skipped while the other still signs in`() {
        fun app(name: String) = """{"name":"$name","kind":"connector","action":"connect","state":"initiated","connect_url":"https://portal.example.com/$name"}"""
        show("${app("gmail")},${app("google_calendar")}")
        composeRule.onNodeWithContentDescription("Skip Gmail").performClick()
        assertEquals(listOf(ConnectionAnswer.Skip("gmail")), answers)
        composeRule.onNodeWithContentDescription("Connect Google Calendar").assertIsEnabled()
    }

    @Test
    fun `removing a server never reads as connecting it`() {
        show("""{"name":"github","kind":"mcp","action":"remove","state":"pending"}""")
        composeRule.onNodeWithText("Remove from Hermes").assertExists()
        composeRule.onNodeWithContentDescription("Connect Github").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Remove Github").performClick()
        assertEquals("github", (answers.single() as ConnectionAnswer.Approve).name)
    }

    @Test
    fun `the apps card opens Browse Apps with Hermes' suggestions`() {
        val browsed = mutableListOf<List<String>>()
        card = ConnectionActivity("op1", 1, emptyList(), suggested = listOf("gmail", "google_calendar"))
        composeRule.setContent { MaterialTheme(typography = ConduitTypography) { ConnectionCard(card, answers::add, onBrowseApps = browsed::add) } }
        composeRule.onNodeWithText("Google Calendar").assertExists()
        composeRule.onNodeWithText("Browse Apps").performClick()
        assertEquals(listOf(listOf("gmail", "google_calendar")), browsed)
        card = card.copy(settled = true)
        composeRule.onNodeWithText("Browse Apps").assertDoesNotExist()
    }

    @Test
    fun `a settled card has nothing to press`() {
        show("""{"name":"gmail","kind":"connector","action":"connect","state":"expired"}""")
        composeRule.onNodeWithContentDescription("Try Again Gmail").assertIsEnabled()
        card = card.copy(settled = true)
        composeRule.onNodeWithContentDescription("Try Again Gmail").assertDoesNotExist()
        composeRule.onNodeWithText("Continue").assertDoesNotExist()
        composeRule.onNodeWithText("DONE").assertExists()
    }
}
