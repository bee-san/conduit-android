package app.conduit.android.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class SettingsPickerRowTest {
    @get:Rule val rule = createComposeRule()

    /** The rows' own width on a 360dp phone, between the page's and the card's margins. */
    private fun show(vararg rows: Pair<String, String>) = rule.setContent {
        ConduitTheme { Column(Modifier.width(300.dp)) { rows.forEach { (name, value) -> SettingsPickerRow(name, value, listOf(value)) {} } } }
    }

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun top(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot().top

    private fun staysWhole(name: String, value: String) {
        assertEquals(name, 1, layout(name).lineCount)
        val shown = layout(value)
        assertFalse(value, shown.didOverflowHeight || shown.isLineEllipsized(shown.lineCount - 1))
        assertTrue(value, top(value) > top(name))
    }

    @Test fun aLongValueGoesBelowTheName() {
        show("Ücretlendirme" to TURKISH, "Abrechnung" to GERMAN)
        staysWhole("Ücretlendirme", TURKISH)
        staysWhole("Abrechnung", GERMAN)
    }

    @Test @Config(fontScale = 2f) fun nothingIsCutOffInLargeText() {
        show("Billing" to "API key · billed per minute")
        staysWhole("Billing", "API key · billed per minute")
    }

    @Test fun aShortValueStaysBesideTheName() {
        show("Voice" to "Cove")
        assertTrue(rule.onNodeWithText("Cove", useUnmergedTree = true).getUnclippedBoundsInRoot().left > 200.dp)
        assertTrue(top("Cove") < layout("Voice").size.height.dp)
    }

    private companion object {
        const val TURKISH = "API anahtarı · dakika başına ücretlendirilir"
        const val GERMAN = "API-Schlüssel · Abrechnung pro Minute"
    }
}
