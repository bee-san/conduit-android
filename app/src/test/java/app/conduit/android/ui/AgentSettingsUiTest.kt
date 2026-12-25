package app.conduit.android.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.conduit.android.data.AgentSettingsMode
import app.conduit.android.data.AgentSettingsSync
import app.conduit.android.data.AgentSettingsTarget
import app.conduit.android.launch.VoiceSettingsLinkBus
import app.conduit.android.push.DashboardRequest
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.voiceAgentSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h780dp")
class AgentSettingsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val prefs = VoicePrefs(RuntimeEnvironment.getApplication())

    /** What waits on the host, by id, until an answer arrives. */
    private val pending = LinkedHashMap<String, String>()
    private val sync = AgentSettingsSync(
        RuntimeEnvironment.getApplication(), CoroutineScope(Dispatchers.Main.immediate), voiceAgentSettings(prefs), "Pixel", "1.0",
        active = { AgentSettingsTarget("home", "default") },
        host = {
            DashboardRequest { _, _, _, _, body ->
                body!!.getValue("results").jsonArray.forEach { pending -= it.jsonObject.getValue("id").jsonPrimitive.content }
                Json.parseToJsonElement("""{"ok":true,"pending":[${pending.values.joinToString(",")}]}""").jsonObject
            }
        },
    )

    private fun ask(id: String, key: String, value: String = "true", from: String = "false") = composeRule.runOnIdle {
        pending[id] = """{"id":"$id","key":"$key","value":$value,"from":$from,"reason":"You asked for it."}"""
        sync.sync()
    }

    private fun askForPushToTalk() = ask("req-1", "voice.push_to_talk")
    private fun askForReadAloud() = ask("req-2", "voice.read_replies_aloud")
    private fun askForConcise(id: String) = ask(id, "voice.live.answer_length", "\"concise\"", "\"standard\"")

    @Test
    fun `a request shows a banner, and nothing changes until it is applied`() {
        composeRule.setContent { ConduitTheme { AgentSettingsOverlay(sync) } }
        askForPushToTalk()
        composeRule.onNodeWithText("Hermes wants to change Push to talk").assertExists()
        assertFalse(prefs.pushToTalk)

        composeRule.onNodeWithText("Review").performClick()
        composeRule.onNodeWithContentDescription("From Off to On").assertExists()
        composeRule.onNodeWithText("“You asked for it.”").assertExists()
        composeRule.onNodeWithText("Apply All").assertDoesNotExist()
        composeRule.onNodeWithText("Apply").performClick()

        composeRule.waitForIdle()
        assertTrue(prefs.pushToTalk)
        composeRule.onNodeWithText("Changes from Hermes").assertDoesNotExist()
        composeRule.onNodeWithText("Hermes wants to change Push to talk").assertDoesNotExist()
    }

    @Test
    fun `several requests are answered together or one by one`() {
        composeRule.setContent { ConduitTheme { AgentSettingsOverlay(sync) } }
        askForPushToTalk()
        askForReadAloud()
        composeRule.onNodeWithText("Hermes wants to change 2 settings").assertExists()
        composeRule.onNodeWithText("Review").performClick()
        composeRule.onAllNodesWithText("Dismiss").onFirst().performClick()
        composeRule.onNodeWithText("Apply").performClick()

        composeRule.waitForIdle()
        assertEquals(false to true, prefs.pushToTalk to prefs.readRepliesAloud)
    }

    @Test
    fun `a closed banner comes back for a new request and stays reachable in Voice settings`() {
        composeRule.setContent { ConduitTheme { AgentSettingsOverlay(sync); AgentSettingsModeSection(sync) } }
        askForPushToTalk()
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.onNodeWithText("Hermes wants to change Push to talk").assertDoesNotExist()
        composeRule.onNodeWithText("Review changes from Hermes").assertExists()

        askForReadAloud()
        composeRule.onNodeWithText("Hermes wants to change Read replies aloud").assertExists()
    }

    @Test
    fun `a closed banner stays closed when the phone is turned`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { ConduitTheme { AgentSettingsOverlay(sync) } }
        askForPushToTalk()
        composeRule.onNodeWithContentDescription("Close").performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Hermes wants to change Push to talk").assertDoesNotExist()
    }

    @Test
    fun `a small change offers its undo for ten seconds`() {
        sync.mode = AgentSettingsMode.Small
        composeRule.setContent { ConduitTheme { AgentSettingsOverlay(sync) } }
        askForConcise("req-3")
        composeRule.onNodeWithText("Hermes changed Answer length").assertExists()
        assertEquals("concise", prefs.liveAnswerLength)
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { assertEquals("standard", prefs.liveAnswerLength) }

        askForConcise("req-4")
        composeRule.onNodeWithText("Undo").assertExists()
        composeRule.mainClock.advanceTimeBy(11_000)
        composeRule.onNodeWithText("Undo").assertDoesNotExist()
        assertEquals("concise", prefs.liveAnswerLength)
    }

    @Test
    fun `Hermes' link to Voice settings opens them, however it is written`() {
        val forms = listOf(
            "[conduit://settings/voice](conduit://settings/voice)", "<conduit://settings/voice>",
            "<a href=\"conduit://settings/voice\">conduit://settings/voice</a>",
        )
        composeRule.setContent { ConduitTheme { Column { forms.forEach { MarkdownContent(content = it) } } } }
        forms.forEachIndexed { index, form ->
            composeRule.onAllNodesWithText("conduit://settings/voice")[index].performTouchInput { click(centerLeft.copy(x = 5f)) }
            // A tap waits a moment for a second one.
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertTrue(form, VoiceSettingsLinkBus.pending.value)
                VoiceSettingsLinkBus.consume()
            }
        }
    }

    @Test
    fun `the choice is kept and explains itself`() {
        composeRule.setContent { ConduitTheme { AgentSettingsModeSection(sync) } }
        composeRule.onNodeWithText("Ask me every time").assertIsSelected()
        composeRule.onNodeWithText("Off").performClick()
        composeRule.onNodeWithText("Off").assertIsSelected()
        composeRule.onNodeWithText("Hermes can explain Conduit's settings but can't change them.").assertExists()
        assertEquals(AgentSettingsMode.Off, sync.mode)
    }
}
