package app.conduit.android.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.conduit.android.data.AppStrings
import app.conduit.android.data.OutboxStorage
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.voice.history.FakeVoiceHost
import app.conduit.android.voice.history.VoiceCallLink
import app.conduit.android.voice.history.VoiceCallStore
import app.conduit.android.voice.history.VoiceHistoryApi
import app.conduit.android.voice.history.VoiceSavesState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a saved call's card opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class VoiceCallTranscriptUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val host = FakeVoiceHost {
        """{"ok":true,"calls":[{"call_id":"c1","engine":"grok-live","turns":[
            {"role":"user","text":"Soup?"},{"role":"assistant","text":"Tomato."}]}]}"""
    }
    private val store = VoiceCallStore(
        storage = object : OutboxStorage {
            override fun get(key: String): String? = null
            override fun putSync(key: String, value: String) = true
            override fun removeSync(key: String) = true
        },
        api = { VoiceHistoryApi(host) }, dashboard = { "home" }, profile = { "default" },
    )
    private var done = 0

    @Before
    @After
    fun resetStrings() {
        AppStrings.resolver = null
    }

    private fun open() = composeRule.setContent {
        MaterialTheme(typography = ConduitTypography) {
            VoiceCallTranscript(VoiceCallLink("c1", "home", "default", listOf("chat"), 1_000, 2_000), store, onDone = { done++ })
        }
    }

    @Test fun `each line names its speaker to TalkBack`() {
        open()
        composeRule.onNodeWithText("Soup?").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("You: Soup?").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Grok: Tomato.").assertIsDisplayed()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.runOnIdle { assertEquals(1, done) }
    }

    @Test fun `a transcript that couldn't be read can be tried again`() {
        val answer = host.answer
        host.answer = { throw DashboardHttpException(500, "down") }
        open()
        composeRule.onNodeWithText("Try Again").assertIsDisplayed()
        host.answer = answer
        composeRule.onNodeWithText("Try Again").performClick()
        composeRule.onNodeWithText("Tomato.").assertIsDisplayed()
        composeRule.onNodeWithText("Try Again").assertDoesNotExist()
    }

    @Test fun `with saving off the waiting calls aren't said to be retried, and can still be saved`() {
        var asked = 0
        composeRule.setContent {
            MaterialTheme(typography = ConduitTypography) {
                androidx.compose.foundation.layout.Column { UnsavedCallsSection(VoiceSavesState(pending = 2), saveCalls = false) { asked++ } }
            }
        }
        composeRule.onNodeWithText("Saving calls is off", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("retries them automatically", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Save Now").performClick()
        composeRule.runOnIdle { assertEquals(1, asked) }
    }

    @Test fun `one the host no longer has offers nothing to try`() {
        host.answer = { """{"ok":true,"calls":[]}""" }
        open()
        composeRule.onNodeWithText("That call's transcript is no longer available.").assertIsDisplayed()
        composeRule.onNodeWithText("Try Again").assertDoesNotExist()
    }
}
