package app.conduit.android.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ComposerAction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Semantic Compose UI tests for the resting composer's one-tap Voice button and dictation mic. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class ComposerVoiceButtonUiTest {

    @get:Rule val composeRule = createComposeRule()

    private var text by mutableStateOf("")
    private var action by mutableStateOf(ComposerAction.Unavailable)
    private var attachMenu = AttachMenuState()
    private var voiceClicks = 0
    private var callRunning by mutableStateOf(false)

    @Before @After fun resetStrings() { AppStrings.resolver = null }

    private fun field() = composeRule.onNode(hasSetTextAction())
    private fun voiceButton() = composeRule.onNodeWithContentDescription("Voice")
    private fun micButton() = composeRule.onNodeWithContentDescription("Dictate")

    private fun mount() {
        text = ""
        action = ComposerAction.Unavailable
        attachMenu = AttachMenuState()
        voiceClicks = 0
        composeRule.setContent {
            MaterialTheme(typography = ConduitTypography) {
                Composer(
                    text = text,
                    placeholder = "Message Hermes…",
                    replyReference = null,
                    action = action,
                    onTextChange = { text = it },
                    onSend = {},
                    onStop = {},
                    onSubmitMode = {},
                    onRemoveReply = {},
                    onOpenContext = {},
                    onVoice = { voiceClicks++ },
                    callRunning = callRunning,
                    attachMenu = attachMenu,
                )
            }
        }
    }

    @Test fun `during a call dictation is off and the Voice button goes back to it`() {
        mount()
        micButton().assertIsEnabled()
        composeRule.runOnIdle { callRunning = true }
        micButton().assertIsNotEnabled()
        voiceButton().assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Return to call").performClick()
        composeRule.runOnIdle { assertEquals(1, voiceClicks) }
        composeRule.runOnIdle { callRunning = false }
        micButton().assertIsEnabled()
        voiceButton().assertIsDisplayed()
    }

    @Test fun `resting composer shows one-tap Voice button beside mic without overlap`() {
        mount()

        val voice = voiceButton().assertIsDisplayed()
        val mic = micButton().assertIsDisplayed()
        val voiceBounds = voice.fetchSemanticsNode().boundsInRoot
        val micBounds = mic.fetchSemanticsNode().boundsInRoot
        val ringBounds = composeRule.onNodeWithContentDescription("Context usage, 0 percent")
            .fetchSemanticsNode().boundsInRoot
        val fieldBounds = field().fetchSemanticsNode().boundsInRoot
        val minTouchPx = with(composeRule.density) { 44.dp.toPx() }
        val expectedVoicePx = with(composeRule.density) { 56.dp.toPx() }
        val expectedTrailingPx = with(composeRule.density) { 16.dp.toPx() }
        val expectedGapPx = with(composeRule.density) { 12.dp.toPx() }
        val expectedBottomPx = with(composeRule.density) { 10.dp.toPx() }
        val rootWidthPx = with(composeRule.density) { 360.dp.toPx() }
        val rowPadPx = with(composeRule.density) { 6.dp.toPx() }
        val fieldVertPadPx = with(composeRule.density) { 8.dp.toPx() }
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val composerRightPx = ringBounds.right + rowPadPx
        val composerTopPx = minOf(micBounds.top, fieldBounds.top - fieldVertPadPx) - rowPadPx
        val composerBottomPx = maxOf(micBounds.bottom, fieldBounds.bottom + fieldVertPadPx) + rowPadPx
        val composerHeightPx = composerBottomPx - composerTopPx
        // Match iOS V2ConversationScreen.voiceButtonBottomPadding: 10 + max(0, (height - 56) / 2).
        val expectedIosBottomPx = expectedBottomPx + maxOf(0f, (composerHeightPx - expectedVoicePx) / 2f)

        assertTrue("Voice button sits to the right of the resting mic", voiceBounds.left > micBounds.right)
        assertTrue("Voice button sits to the right of the context ring", voiceBounds.left > ringBounds.right)
        assertTrue("Voice button stays clear of the text field", voiceBounds.left > fieldBounds.right)
        assertTrue("Text field keeps usable width", fieldBounds.width >= minTouchPx)
        assertEquals(expectedVoicePx, voiceBounds.width, 1f)
        assertEquals(expectedVoicePx, voiceBounds.height, 1f)
        assertEquals(expectedTrailingPx, rootWidthPx - voiceBounds.right, 1f)
        assertEquals(expectedGapPx, voiceBounds.left - composerRightPx, 1f)
        assertEquals(expectedIosBottomPx, rootBounds.bottom - voiceBounds.bottom, 1f)
        assertEquals(micBounds.center.y, voiceBounds.center.y, 1f)

        voice.performClick()
        assertEquals(1, voiceClicks)
    }

    @Test fun `tapping Voice closes an open attach menu`() {
        mount()

        composeRule.onNodeWithContentDescription("Add attachment").performClick()
        composeRule.onNodeWithText("Photo library").assertIsDisplayed()

        voiceButton().performClick()
        assertEquals(1, voiceClicks)
        composeRule.onNodeWithText("Photo library").assertDoesNotExist()
    }

    @Test fun `Voice button stays visible while replying and hides when composer expands`() {
        mount()
        action = ComposerAction.Stop
        composeRule.waitForIdle()
        val voiceBounds = voiceButton().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val stopBounds = composeRule.onNodeWithContentDescription("Stop")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Voice button sits to the right of Stop", voiceBounds.left > stopBounds.right)

        field().performClick()
        field().performTextInput("Hello")
        voiceButton().assertDoesNotExist()
        micButton().assertIsDisplayed()
    }

    @Test fun `long-pressing the dictation mic does not start a voice call`() {
        mount()

        micButton().performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(0, voiceClicks)
    }
}
