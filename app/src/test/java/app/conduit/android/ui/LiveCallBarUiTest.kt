package app.conduit.android.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ChatIds
import app.conduit.android.data.OutboxStorage
import app.conduit.android.voice.FakeVoiceCall
import app.conduit.android.voice.LiveCallHost
import app.conduit.android.voice.LiveCalls
import app.conduit.android.voice.VoiceMode
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.VoiceState
import app.conduit.android.voice.history.VoiceCallStore
import app.conduit.android.voice.live.DirectLiveProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class LiveCallBarUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val voice = FakeVoiceCall()
    private val calls = LiveCalls(object : LiveCallHost {
        override val prefs = VoicePrefs(RuntimeEnvironment.getApplication()).apply {
            voiceMode = VoiceMode.GeminiLive
            setLiveConsent(DirectLiveProvider.Gemini, granted = true)
        }
        override val store = VoiceCallStore(
            storage = object : OutboxStorage {
                override fun get(key: String): String? = null
                override fun putSync(key: String, value: String) = true
                override fun removeSync(key: String) = true
            },
            api = { null }, dashboard = { null }, profile = { "default" },
        )
        override val saveScope = CoroutineScope(Dispatchers.Unconfined)
        override fun dashboard(): String? = null
        override fun createCall(viewModel: ChatViewModel, answered: AnsweredCall?, earlier: suspend () -> String) = voice
        override fun holdAudio(held: Boolean) = Unit
        override fun runInBackground(running: Boolean) = Unit
    })
    private var returned = 0

    @Before
    @After
    fun resetStrings() {
        AppStrings.resolver = null
    }

    private fun showCall() {
        calls.start(calls.open(ChatViewModel(FakeConnection(), ChatIds("live", "stored")), owner = null))
        composeRule.setContent {
            MaterialTheme(typography = ConduitTypography) { LiveCallBar(calls, onReturn = { returned++ }) }
        }
    }

    @Test fun `the bar shows only while the sheet is put away`() {
        showCall()
        composeRule.onNodeWithContentDescription("End call").assertDoesNotExist()
        composeRule.runOnIdle { calls.minimise() }
        composeRule.onNodeWithText("Gemini Live", substring = true).assertIsDisplayed()
        composeRule.runOnIdle { calls.restore() }
        composeRule.onNodeWithContentDescription("End call").assertDoesNotExist()
    }

    @Test fun `tapping it returns, and mute and end work from it`() {
        showCall()
        composeRule.runOnIdle { calls.minimise() }
        composeRule.onNodeWithText("Gemini Live", substring = true).performClick()
        composeRule.runOnIdle { assertEquals(1, returned) }
        composeRule.onNodeWithContentDescription("Mute microphone").performClick()
        composeRule.runOnIdle { assertTrue(voice.isMicrophonePaused) }
        composeRule.onNodeWithContentDescription("Unmute microphone").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("End call").performClick()
        composeRule.runOnIdle { assertNull(calls.current) }
        composeRule.onNodeWithContentDescription("End call").assertDoesNotExist()
    }

    @Test fun `every control in it is a button to TalkBack, and says its name on press-and-hold`() {
        showCall()
        composeRule.runOnIdle { calls.minimise() }
        val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        composeRule.onNodeWithText("Gemini Live", substring = true).assert(isButton)
        for (name in listOf("Mute microphone", "End call")) {
            composeRule.onNodeWithContentDescription(name).assert(isButton).performTouchInput { longClick() }
            composeRule.onNodeWithText(name).assertIsDisplayed()
        }
        composeRule.runOnIdle { assertNotNull("holding End call only names it", calls.current) }
    }

    @Test fun `a call that stopped says so and can still be opened or ended`() {
        showCall()
        composeRule.runOnIdle {
            calls.minimise()
            voice.state = VoiceState.Failed("No key")
        }
        composeRule.onNodeWithContentDescription("Call stopped. Tap to see why.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Mute microphone").assertIsNotEnabled()
        composeRule.runOnIdle { assertNotNull(calls.current) }
    }

    @Test fun `a switch that ends the call asks first`() {
        var switched = 0
        var pending: CallEndingSwitch? = CallEndingSwitch("Work") { switched++ }
        calls.start(calls.open(ChatViewModel(FakeConnection(), ChatIds("live", "stored")), owner = null))
        composeRule.setContent {
            MaterialTheme(typography = ConduitTypography) {
                CallEndingSwitchDialog(calls, pending, onDismiss = { pending = null })
            }
        }
        composeRule.onNodeWithText("Switching to Work ends the call that's running.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, switched) }
        composeRule.onNodeWithText("End Call and Switch").performClick()
        composeRule.runOnIdle {
            assertEquals(1, switched)
            assertNull(calls.current)
            assertNull(pending)
        }
    }
}
