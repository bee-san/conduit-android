package app.conduit.android.ui

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.conduit.android.data.AppStrings
import app.conduit.android.voice.VoiceCall
import app.conduit.android.voice.VoiceMode
import app.conduit.android.voice.VoiceState
import app.conduit.android.voice.live.DirectLiveProvider
import app.conduit.android.voice.live.GptLiveProvider
import app.conduit.android.voice.live.LiveVoiceProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
class VoiceCallScreenUiTest {
    @get:Rule val composeRule = createComposeRule()

    private object Call : VoiceCall {
        override val state = VoiceState.Listening
        override val isMicrophonePaused = false
        override val isOutputMuted = false
        override val isActive = true
        override val level = 0f
        override val lastHeard = ""
        override val lastReply = ""
        override val interruptAvailable = false
        override fun start() = Unit
        override fun listen() = Unit
        override fun interrupt() = Unit
        override fun pauseMicrophone() = Unit
        override fun muteOutput(muted: Boolean) = Unit
        override fun close() = Unit
        override fun release() = Unit
    }

    private var consentNeeded by mutableStateOf<LiveVoiceProvider?>(null)
    private var cameraEnabled by mutableStateOf(true)
    private var closed = 0
    private var cameraTaps = 0

    @Before @After fun resetStrings() { AppStrings.resolver = null }

    private fun show(hasCamera: Boolean = true) = composeRule.setContent {
        ConduitTheme {
            VoiceCallScreen(
                controller = Call,
                profileName = "Luna",
                voiceMode = VoiceMode.GeminiLive,
                live = true,
                animateOrb = false,
                connecting = false,
                elapsedSeconds = 3,
                transcript = emptyList(),
                showTranscript = false,
                onToggleTranscript = {},
                onClose = { closed++ },
                consentNeeded = consentNeeded,
                onAllowConsent = { consentNeeded = null },
                onCamera = if (hasCamera) { { cameraTaps++ } } else null,
                cameraEnabled = cameraEnabled,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test fun `the screen names the company and asks in place of the call`() {
        consentNeeded = DirectLiveProvider.Qwen
        show()
        composeRule.onNodeWithText("Send your voice to Alibaba Cloud?").assertExists()
        composeRule.onNodeWithContentDescription("End").assertDoesNotExist()
        composeRule.onNodeWithText("Not Now").performClick()
        composeRule.runOnIdle { assertEquals(1, closed) }

        composeRule.onNodeWithText("Allow").performClick()
        composeRule.onNodeWithText("Send your voice to Alibaba Cloud?").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("End").assertExists()
    }

    @Test fun `the question names the photos where the provider is sent them`() {
        show()
        for (provider in DirectLiveProvider.entries + GptLiveProvider) {
            composeRule.runOnIdle { consentNeeded = provider }
            composeRule.onNodeWithText("Send your voice to ${provider.company}?").assertExists()
            val photos = composeRule.onNodeWithText("Photos you take during a call go to ${provider.company} too.")
            if (provider == DirectLiveProvider.Grok || provider == GptLiveProvider) photos.assertDoesNotExist() else photos.performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun `settings name the photos where the provider is sent them`() {
        var provider by mutableStateOf<LiveVoiceProvider>(DirectLiveProvider.Gemini)
        composeRule.setContent { ConduitTheme { LiveVoiceConsentRow(provider, granted = true, onTakeBack = {}) } }
        for (each in DirectLiveProvider.entries + GptLiveProvider) {
            composeRule.runOnIdle { provider = each }
            composeRule.onNodeWithText("Your voice goes to ${each.company}", substring = true).assertExists()
            val photos = composeRule.onNodeWithText("Photos you take during a call go to ${each.company} too.", substring = true)
            if (each == DirectLiveProvider.Grok || each == GptLiveProvider) photos.assertDoesNotExist() else photos.assertExists()
        }
    }

    @Test fun `the screen keeps its orientation until the call closes`() {
        var activity: Activity? = null
        var calling by mutableStateOf(true)
        composeRule.setContent {
            activity = LocalContext.current.findActivity()
            if (calling) KeepScreenOrientation()
        }
        composeRule.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, activity!!.requestedOrientation) }
        calling = false
        composeRule.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity!!.requestedOrientation) }
    }

    @Test fun `without camera access the call offers this app's settings`() {
        var dismissed = 0
        composeRule.setContent { ConduitTheme { CameraDeniedDialog(onDismiss = { dismissed++ }) } }
        composeRule.onNodeWithText("Open Settings").performClick()
        composeRule.runOnIdle {
            val app = RuntimeEnvironment.getApplication()
            val opened = shadowOf(app).nextStartedActivity
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
            assertEquals("package:${app.packageName}", opened.dataString)
            assertEquals(1, dismissed)
        }
    }

    @Test fun `the camera and the other controls fit a narrow phone`() {
        show()
        val controls = listOf("Mute", "Silence", "Interrupt", "Camera", "Transcript", "End")
            .map { composeRule.onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }
        assertTrue(controls.first().left >= 0.dp && controls.last().right <= 320.dp)
        controls.zipWithNext { a, b -> assertTrue("$a overlaps $b", a.right <= b.left) }
        controls.forEach { assertEquals("a circle", (it.right - it.left).value, (it.bottom - it.top).value, 0.5f) }

        composeRule.onNodeWithContentDescription("Camera").performClick()
        composeRule.runOnIdle { assertEquals(1, cameraTaps) }
        cameraEnabled = false
        composeRule.onNodeWithContentDescription("Camera").assertIsNotEnabled()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a long caption shrinks rather than breaks`() {
        AppStrings.resolver = { if (it == "Interrupt") "Unterbrechen" else null }
        show()
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("Unterbrechen").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val caption = layouts.single()
        assertEquals(1, caption.lineCount)
        assertFalse(caption.hasVisualOverflow)
    }

    @Test fun `a phone without a camera shows none`() {
        show(hasCamera = false)
        composeRule.onNodeWithContentDescription("Camera").assertDoesNotExist()
    }

    @Test fun `settings say who hears the call and take the consent back`() {
        var granted by mutableStateOf(true)
        composeRule.setContent { ConduitTheme { LiveVoiceConsentRow(DirectLiveProvider.Grok, granted) { granted = false } } }
        composeRule.onNodeWithText("Your voice goes to xAI", substring = true).assertExists()
        composeRule.onNodeWithText("Take back").performClick()
        composeRule.onNodeWithText("Asks before the first call", substring = true).assertExists()
        composeRule.onNodeWithText("Take back").assertDoesNotExist()
    }
}
