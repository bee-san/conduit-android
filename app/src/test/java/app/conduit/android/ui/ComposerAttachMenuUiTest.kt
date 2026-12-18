package app.conduit.android.ui

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ComposerAction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Semantic Compose UI tests for the composer's non-focusable `+` attachment popup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class ComposerAttachMenuUiTest {

    @get:Rule val composeRule = createComposeRule()

    private var text by mutableStateOf("")
    private var attachMenu = AttachMenuState()
    private var sendCount = 0
    private var siblingBackCount = 0
    private var backDispatcher: OnBackPressedDispatcher? = null

    @Before @After fun resetStrings() { AppStrings.resolver = null }

    private fun field() = composeRule.onNode(hasSetTextAction())
    private fun addButton() = composeRule.onNodeWithContentDescription("Add attachment")
    private fun photoItem() = composeRule.onNodeWithText("Photo library")
    private fun openAttachMenu() { addButton().performClick(); photoItem().assertIsDisplayed() }

    private fun mount(initialText: String = "", withLaterBackHandler: Boolean = false) {
        text = initialText
        attachMenu = AttachMenuState()
        sendCount = 0
        siblingBackCount = 0
        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MaterialTheme(typography = ConduitTypography) {
                Column(Modifier.fillMaxSize().then(attachMenu.dismissOnOutsideTap())) {
                    Text("Transcript", Modifier.weight(1f))
                    Composer(
                        text = text,
                        placeholder = "Message Hermes…",
                        replyReference = null,
                        action = if (text.isNotBlank()) ComposerAction.Send else ComposerAction.Unavailable,
                        onTextChange = { text = it },
                        onSend = { sendCount++ },
                        onStop = {},
                        onSubmitMode = {},
                        onRemoveReply = {},
                        attachMenu = attachMenu,
                    )
                }
                if (withLaterBackHandler) {
                    BackHandler { siblingBackCount++ }
                }
            }
        }
    }

    @Test fun `popup is non-focusable and disables window auto-dismiss`() {
        assertFalse(AttachMenuPopupProperties.focusable)
        assertFalse(AttachMenuPopupProperties.dismissOnClickOutside)
        assertFalse(AttachMenuPopupProperties.dismissOnBackPress)
    }

    @Test fun `opening menu keeps focus, allows typing and margin taps, and toggles closed`() {
        mount()
        field().performClick()
        field().performTextInput("Hello")
        openAttachMenu()
        composeRule.onNodeWithText("Document or file").assertIsDisplayed()
        field().assertIsFocused()

        field().performTextInput(" world")
        assertEquals("Hello world", text)
        field().assertIsFocused()
        photoItem().assertIsDisplayed()

        // Tapping inside the expanded field's padded top-start margin keeps the menu open.
        field().performTouchInput { click(Offset(2f, 2f)) }
        photoItem().assertIsDisplayed()

        addButton().performClick()
        photoItem().assertDoesNotExist()
        field().assertIsFocused()
    }

    @Test fun `menu opened while resting stays open across morph when focusing and typing`() {
        mount()
        openAttachMenu()
        field().performClick()
        field().performTextInput("Draft")
        assertEquals("Draft", text)
        field().assertIsFocused()
        photoItem().assertIsDisplayed()
    }

    @Test fun `outside tap, multi-touch outside tap, back priority, and semantics send dismiss menu`() {
        mount(initialText = "Ready", withLaterBackHandler = true)

        openAttachMenu()
        composeRule.onNodeWithText("Transcript").performClick()
        photoItem().assertDoesNotExist()

        // Multi-touch: holding pointer 0 inside field while pointer 1 taps outside dismisses menu.
        openAttachMenu()
        val outside = composeRule.onNodeWithText("Transcript").fetchSemanticsNode().boundsInRoot.center
        val fieldOrigin = field().fetchSemanticsNode().boundsInRoot.topLeft
        field().performTouchInput {
            down(0, center)
            down(1, outside - fieldOrigin)
            up(1)
            up(0)
        }
        photoItem().assertDoesNotExist()

        // Back dismisses the open menu even when a later-composed sibling BackHandler is active.
        openAttachMenu()
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        photoItem().assertDoesNotExist()
        assertEquals(0, siblingBackCount)

        // Semantics-only click (TalkBack / Switch Access) on Send dismisses without pointer input.
        openAttachMenu()
        composeRule.onNodeWithContentDescription("Send").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, sendCount)
        photoItem().assertDoesNotExist()
    }
}
