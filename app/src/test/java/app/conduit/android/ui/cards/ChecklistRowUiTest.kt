package app.conduit.android.ui.cards

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.conduit.android.proto.CardChecklistItem
import app.conduit.android.proto.ChecklistCard
import app.conduit.android.ui.ConduitTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A folded phone, where an item takes several lines. */
@RunWith(RobolectricTestRunner::class)
// Real text layout, so a long item wraps as it does on a phone.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w386dp-h1600dp-xhdpi")
class ChecklistRowUiTest {
    @get:Rule val compose = createComposeRule()

    private fun show(vararg items: String, fontScale: Float = 1f) {
        val card = ChecklistCard(
            id = 0,
            title = "Saturday",
            live = null,
            source = null,
            checklist = items.map { CardChecklistItem(it, group = null) },
        )
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                ConduitTheme { ChecklistCardView(card) }
            }
        }
    }

    @Test
    fun aTapOnTheCircleOfATallItemTicksIt() {
        val item = "Ask the building manager whether the spare parking bay can be used " +
            "while the lift is being repaired next week"
        show(item, fontScale = 2f)

        compose.onNodeWithText(item).assertHeightIsAtLeast(100.dp)
        // The upper left of the circle, which a fully round row left outside itself.
        compose.onNodeWithText(item).performTouchInput { click(Offset(4.dp.toPx(), 12.dp.toPx())) }

        compose.onNodeWithText(item).assert(hasContentDescription("Done"))
    }

    @Test
    fun aOneLineItemIsAComfortableTarget() {
        show("Buy oat milk")

        compose.onNodeWithText("Buy oat milk").assertHeightIsAtLeast(48.dp)
    }
}
