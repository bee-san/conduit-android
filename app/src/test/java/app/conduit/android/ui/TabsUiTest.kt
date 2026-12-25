package app.conduit.android.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.BottomActionMode
import app.conduit.android.ui.theme.V2CapsuleTabBar
import app.conduit.android.ui.theme.V2Tab
import app.conduit.android.ui.theme.V2TabLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings > Appearance > Edit Tabs, and the bar it sets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1400dp")
class TabsUiTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before @After fun reset() = AppearanceSettings.setTabs(context, V2TabLayout.standard)

    private fun click(description: String) = compose.onNodeWithContentDescription(description).performScrollTo().performClick()

    @Test fun inboxIsTurnedOnMovedThirdAndKeptThroughARestart() {
        compose.setContent { MaterialTheme { TabsSettingsScreen(unavailable = emptySet(), onBack = {}) } }

        compose.onNodeWithContentDescription("Toggle Inbox").performScrollTo().assertIsOff().performClick().assertIsOn()
        repeat(3) { click("Move Earlier: Inbox") }
        // Five are shown: nothing else goes on until one comes off.
        compose.onNodeWithContentDescription("Toggle Pulse").assertIsNotEnabled()

        AppearanceSettings.load(context)
        assertEquals(
            listOf(V2Tab.BOTS, V2Tab.CHATS, V2Tab.INBOX, V2Tab.TASKS, V2Tab.SETTINGS),
            AppearanceSettings.tabs.shown,
        )

        compose.onNodeWithText("Reset Tabs").performScrollTo().performClick()
        assertEquals(V2TabLayout.standard, AppearanceSettings.tabs)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
    fun fiveTabsAndTheVoiceButtonFitANarrowScreenAndTheDotIsSpoken() {
        val tabs = listOf(V2Tab.BOTS, V2Tab.CHATS, V2Tab.INBOX, V2Tab.TASKS, V2Tab.SETTINGS)
        val critical = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                V2CapsuleTabBar(
                    tabs = tabs,
                    selected = V2Tab.BOTS,
                    actionMode = BottomActionMode.VOICE,
                    onSelect = {},
                    onAction = {},
                    inboxHasUnread = true,
                    inboxHasCritical = critical.value,
                )
            }
        }
        compose.onNodeWithContentDescription("Inbox, unread reports").assertIsDisplayed()
        compose.onNodeWithContentDescription("Voice").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertIsDisplayed()

        critical.value = true
        compose.onNodeWithContentDescription("Inbox, critical report unread").assertIsDisplayed()
    }
}
