package app.conduit.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", fontScale = 1.6f)
class ScreenshotWaitingBannerTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The longest translation, on a narrow phone with large text. */
    @Test
    fun wholeMessageIsShownAndCloses() {
        val message = "Conduit non è riuscito a raggiungere Hermes. La tua istantanea è conservata e verrà allegata a una chat " +
            "quando Hermes sarà di nuovo disponibile."
        var closed = 0
        composeRule.setContent { ConduitTheme { ScreenshotWaitingBanner(message, onDismiss = { closed++ }) } }

        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText(message).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(layouts)
        assertFalse(layouts.single().didOverflowHeight)
        assertFalse(layouts.single().run { isLineEllipsized(lineCount - 1) })

        composeRule.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, closed)
    }
}
