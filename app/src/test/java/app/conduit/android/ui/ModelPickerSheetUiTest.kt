package app.conduit.android.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ChatIds
import app.conduit.android.data.ModelInfo
import app.conduit.android.data.ModelPickerPrefs
import app.conduit.android.data.ModelQuickPick
import app.conduit.android.data.ModelQuickPicks
import app.conduit.android.data.ProfileModelDefaults
import app.conduit.android.data.ProviderInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The in-chat model sheet's pins, folding and Edit, on a phone-sized screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp")
class ModelPickerSheetUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val connection = FakeConnection()
    private var dismissed = false

    @Before
    fun setUp() {
        AppStrings.resolver = null
        connection.modelDefaultsResult = ProfileModelDefaults(
            providers = listOf(
                ProviderInfo("openrouter", listOf(ModelInfo("opus", "Opus", false), ModelInfo("sonnet", "Sonnet", false)), LONG_NAME),
                ProviderInfo("zai", listOf(ModelInfo("glm", "GLM", false)), "Z.ai"),
            ),
            model = "glm",
            provider = "zai",
            reasoning = "medium",
        )
    }

    @After
    fun tearDown() {
        AppStrings.resolver = null
        context.getSharedPreferences(ModelPickerPrefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun mount() {
        val viewModel = ChatViewModel(connection, ChatIds(live = "live", stored = "stored"))
        composeRule.setContent {
            MaterialTheme(typography = ConduitTypography) {
                ChatModelPickerSheet(viewModel, rememberModelPickerChoices(viewModel, DASHBOARD), onDismiss = { dismissed = true })
            }
        }
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithText("Opus").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertGone(text: String) = composeRule.onAllNodesWithText(text).assertCountEquals(0)

    private fun providerSwitch(title: String) = composeRule.onNode(
        isToggleable() and SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(title)),
    )

    @Test
    fun `a long press pins a model to the top, where one tap picks or unpins it`() {
        mount()
        assertGone("Pinned and recent")

        composeRule.onNodeWithText("Sonnet").performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.onNodeWithText("Pin").performClick()

        composeRule.onNodeWithText("Pinned and recent").assertIsDisplayed()
        composeRule.onAllNodesWithText("Sonnet").assertCountEquals(2)
        val saved = ModelPickerPrefs.loadQuickPicks(context, DASHBOARD)
        assertEquals(listOf(ModelQuickPick("openrouter", "sonnet")), saved.pinned)

        composeRule.onAllNodesWithText("Sonnet")[0].performClick()
        composeRule.waitUntil(10_000) { dismissed }
        assertEquals("sonnet", connection.setSessionModelCalls.single().model)

        composeRule.onNodeWithContentDescription("Unpin Sonnet, $LONG_NAME").performClick()
        composeRule.onAllNodesWithText("Sonnet").assertCountEquals(1)
        assertTrue(ModelPickerPrefs.loadQuickPicks(context, DASHBOARD).pinned.isEmpty())
    }

    @Test
    fun `a switch puts the model left under the pinned ones, not the active one`() {
        val picks = ModelQuickPicks(pinned = listOf(ModelQuickPick("openrouter", "sonnet")))
        ModelPickerPrefs.saveQuickPicks(context, DASHBOARD, picks)
        mount()
        composeRule.onNodeWithText("Opus").performClick()
        composeRule.waitUntil(10_000) { dismissed }

        composeRule.onNodeWithContentDescription("Unpin Sonnet, $LONG_NAME").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Pin GLM, Z.ai").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Pin Opus, $LONG_NAME").assertDoesNotExist()
        assertEquals(
            picks.copy(recent = listOf(ModelQuickPick("openrouter", "opus"), ModelQuickPick("zai", "glm"))),
            ModelPickerPrefs.loadQuickPicks(context, DASHBOARD),
        )
    }

    @Test
    fun `a folded provider stays folded and a search still finds its models`() {
        mount()
        composeRule.onNodeWithText(LONG_NAME).performClick()
        assertGone("Opus")
        composeRule.onNodeWithText("GLM").assertIsDisplayed()
        assertTrue(ModelPickerPrefs.loadVisibility(context, DASHBOARD).isCollapsed("openrouter"))

        composeRule.onNode(hasSetTextAction()).performTextInput("openrouter opus")
        composeRule.onNodeWithText("Opus").assertIsDisplayed()
        assertGone("Sonnet")
        assertGone("GLM")
        assertGone("Use \"openrouter opus\"")
    }

    @Test
    fun `Edit hides models and providers and brings them back`() {
        mount()
        composeRule.onNodeWithText("Edit").performClick()
        // A long provider name leaves room for its switch.
        providerSwitch(LONG_NAME).assertIsDisplayed().assertIsOn()
        composeRule.onNode(isToggleable() and hasText("sonnet")).performClick().assertIsOff()
        providerSwitch("Z.ai").performClick().assertIsOff()
        composeRule.onNodeWithText("Done").performClick()

        composeRule.onNodeWithText("Opus").assertIsDisplayed()
        assertGone("Sonnet")
        assertGone("Z.ai")

        composeRule.onNodeWithText("Edit").performClick()
        providerSwitch(LONG_NAME).performClick()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.onNodeWithText("All providers are hidden. Tap Edit to restore one.").assertIsDisplayed()

        composeRule.onNodeWithText("Edit").performClick()
        providerSwitch("Z.ai").performClick().assertIsOn()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.onNodeWithText("GLM").assertIsDisplayed()
    }

    private companion object {
        const val DASHBOARD = "dash-1"
        const val LONG_NAME = "OpenRouter through the company gateway in Frankfurt"
    }
}
