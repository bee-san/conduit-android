package app.conduit.android.ui

import android.app.Application
import android.content.ClipboardManager
import android.widget.Magnifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.center
import androidx.compose.ui.test.centerRight
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.ui.cards.replyContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Robolectric has no surface for the loupe that follows a selecting finger. */
@Implements(Magnifier::class)
class NoMagnifier {
    @Implementation
    fun show(sourceX: Float, sourceY: Float) = Unit

    @Implementation
    fun show(sourceX: Float, sourceY: Float, magnifierX: Float, magnifierY: Float) = Unit

    @Implementation
    fun update() = Unit

    @Implementation
    fun dismiss() = Unit
}

/** Selecting and copying a reply's words across its blocks, and a whole quote at once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp", shadows = [NoMagnifier::class])
class MarkdownSelectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var menu: List<TextContextMenuItem> = emptyList()

    @Before
    fun setUp() {
        AppStrings.resolver = null
    }

    @After
    fun tearDown() {
        AppStrings.resolver = null
    }

    private val menuProbe = object : TextContextMenuProvider {
        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            menu = dataProvider.data().components.filterIsInstance<TextContextMenuItem>()
        }
    }

    private fun show(mode: InputMode = InputMode.Touch, content: @Composable () -> Unit) = composeRule.setContent {
        val inputMode = object : InputModeManager {
            override val inputMode = mode
            override fun requestInputMode(inputMode: InputMode) = false
        }
        CompositionLocalProvider(
            LocalTextContextMenuToolbarProvider provides menuProbe,
            LocalInputModeManager provides inputMode,
            content = content,
        )
    }

    private fun clipboard() =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** Long-presses a word and drags to the end of [last], as a finger does. */
    private fun dragSelect(first: String, last: String) {
        val target = composeRule.onNodeWithText(last).fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithText(first).performTouchInput {
            val origin = composeRule.onNodeWithText(first).fetchSemanticsNode().boundsInRoot.topLeft
            down(center.copy(x = 2f))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(target.center - origin)
            moveTo(target.centerRight.copy(x = target.right - 1f) - origin)
            up()
        }
        composeRule.waitForIdle()
    }

    private fun tapInMenu(key: Any) {
        composeRule.waitUntil { menu.any { it.key == key } }
        val item = menu.first { it.key == key }
        menu = emptyList()
        composeRule.runOnUiThread {
            item.onClick(object : TextContextMenuSession { override fun close() = Unit })
        }
        composeRule.waitForIdle()
    }

    @Test
    fun aDragSelectsAcrossAQuotesParagraphs() {
        show { MarkdownContent("> First\n>\n> 1. Second\n>\n> - Third") }
        dragSelect("First", "Third")
        tapInMenu(TextContextMenuKeys.CopyKey)
        assertEquals("First\nSecond\nThird", clipboard())
    }

    @Test
    fun aSelectionCrossesBlocksAndLeavesOutTheirButtons() {
        show {
            MarkdownContent("Before\n\n> Quoted\n\n```kotlin\nval x = 1\n```\n\n![bill.pdf](https://example.com/bill.pdf)\n\nAfter")
        }
        dragSelect("Before", "After")
        tapInMenu(TextContextMenuKeys.CopyKey)
        assertEquals("Before\nQuoted\nval x = 1\nAfter", clipboard())
    }

    @Test
    fun theQuotesButtonCopiesAllOfItAsPlainText() {
        show { MarkdownContent("Before\n\n> **First** line\n> second line\n>\n> Last\n\nAfter") }
        composeRule.onNodeWithContentDescription("Copy quote").performClick()
        assertEquals("First line\nsecond line\n\nLast", clipboard())
        composeRule.onNodeWithContentDescription("Copied").assertExists()
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.onNodeWithContentDescription("Copy quote").assertExists()
    }

    @Test
    fun theQuotesButtonKeepsCodeInAQuoteInsideIt() {
        show { MarkdownContent("> > ```text\n> > **literal**\n> > ```") }
        // The outer quote's button comes after its content, the inner quote included.
        composeRule.onAllNodesWithContentDescription("Copy quote").onLast().performClick()
        assertEquals("**literal**", clipboard())
    }

    /** Copies the last quote of a reply that shows its first 15 lines. */
    private fun copyFromCollapsedReply(text: String) {
        val saved = ChatDeviceSettings.values.value
        try {
            ChatDeviceSettings.update(app) { it.copy(collapseLongReplies = true, longReplyLines = 15) }
            show {
                val host = LocalContext.current
                CompositionLocalProvider(LocalContext provides remember(host) { replyContext(host) }) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { MessageItem(ChatMessage("a", Role.Assistant, text)) }
                }
            }
            composeRule.onNodeWithText("Show more").assertExists()
            composeRule.onNodeWithText("line 16", substring = true).assertDoesNotExist()
            composeRule.onNodeWithContentDescription("Copy quote").performScrollTo().performClick()
        } finally {
            ChatDeviceSettings.update(app) { saved }
        }
    }

    @Test
    fun aQuoteCutByACollapsedReplyIsCopiedWhole() {
        val lines = (1..40).map { "line $it" }
        copyFromCollapsedReply(lines.joinToString("\n") { "> $it" } + "\n\nAfter")
        assertEquals(lines.joinToString("\n"), clipboard())
    }

    @Test
    fun aCollapsedReplysCompleteQuoteStaysAsItIs() {
        copyFromCollapsedReply("> Quoted\n\n" + (3..40).joinToString("\n") { "line $it" } + "\n> Other")
        assertEquals("Quoted", clipboard())
    }

    @Test
    fun aFoldsWordsAreSelectedWithoutItsHeader() {
        show { MarkdownContent("Top\n\n<details><summary>Header</summary>\n\nInside\n\n</details>\n\nEnd") }
        composeRule.onNodeWithText("Header").performClick()
        dragSelect("Top", "End")
        tapInMenu(TextContextMenuKeys.CopyKey)
        assertEquals("Top\nInside\nEnd", clipboard())
    }

    private fun SemanticsNodeInteraction.top() = fetchSemanticsNode().boundsInRoot.top

    /** Focuses a long message's container and says how far its first words moved. */
    private fun scrollOnFocus(mode: InputMode): Float {
        val container = FocusRequester()
        show(mode) {
            Column(Modifier.height(400.dp).verticalScroll(rememberScrollState())) {
                Box(Modifier.size(350.dp))
                MarkdownContent("One\n\nTwo\n\nThree\n\nFour", modifier = Modifier.focusRequester(container))
            }
        }
        val before = composeRule.onNodeWithText("One").top()
        composeRule.runOnUiThread { container.requestFocus() }
        composeRule.waitForIdle()
        return before - composeRule.onNodeWithText("One").top()
    }

    @Test
    fun aKeyboardStillScrollsToAMessage() = assertTrue(scrollOnFocus(InputMode.Keyboard) > 0f)

    @Test
    fun aTouchDoesNot() = assertEquals(0f, scrollOnFocus(InputMode.Touch))

    @Test
    fun startingASelectionDoesNotScrollTheMessage() {
        val long = (1..40).joinToString("\n\n") { "Paragraph $it" }
        show {
            Column(Modifier.height(400.dp).verticalScroll(rememberScrollState())) {
                Box(Modifier.size(150.dp))
                MarkdownContent(long)
            }
        }
        val word = composeRule.onNodeWithText("Paragraph 2")
        val before = word.top()
        word.performTouchInput { longClick() }
        composeRule.waitUntil { menu.isNotEmpty() }
        assertEquals(before, word.top())
    }

    @Test
    fun aButtonInsideStillScrollsIntoViewWhenFocused() {
        val long = (1..40).joinToString("\n\n") { "Paragraph $it" }
        show(InputMode.Keyboard) {
            Column(Modifier.height(400.dp).verticalScroll(rememberScrollState())) { MarkdownContent("$long\n\n> Quoted") }
        }
        val button = composeRule.onNodeWithContentDescription("Copy quote")
        button.assertIsNotDisplayed()
        button.performSemanticsAction(SemanticsActions.RequestFocus)
        button.assertIsDisplayed()
    }
}
