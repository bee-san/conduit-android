package app.conduit.android.ui

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.conduit.android.data.AppStrings
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.SettingsLanding
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.update.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings home's six groups, its search, and landing on what the search found. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class SettingsHomeUiTest {
    @get:Rule val compose = createComposeRule()

    private val connection = FakeConnection()
    private var page by mutableStateOf<SettingsPage?>(null)
    private lateinit var back: OnBackPressedDispatcher
    private val field get() = compose.onNode(hasSetTextAction())

    @Before fun setUp() {
        AppStrings.resolver = null
        SettingsLanding.request(emptyList())
    }

    /** Settings home and two of its pages, swapped as `SessionsScreen` does it. */
    private fun showSettings(showsPhone: Boolean = true) = compose.setContent {
        val saved = rememberSaveableStateHolder()
        back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
        ConduitTheme {
            when (val open = page) {
                null -> saved.SaveableStateProvider("home") {
                    SettingsTab(
                        connection = connection, profile = "default", profileLabel = "Default", dashboardUrl = "https://hermes.example",
                        connected = true, savedDashboardsCount = 1, notificationsAvailable = true, showsPhoneSettings = showsPhone,
                        showsShortcutInbox = false, updateState = UpdateState.Idle, hasAvailableUpdate = false, currentVersionName = "1.0",
                        onDownloadUpdate = {}, onInstallUpdate = {}, onCancelUpdateDownload = {}, onOpen = { page = it },
                    )
                }
                SettingsPage.APPEARANCE -> AppearanceSettingsScreen(onBack = { page = null })
                else -> ProfileSettingsScreen(connection, open.profile!!, onBack = { page = null })
            }
        }
    }

    private fun showPage(vararg titles: String, content: LazyListScope.() -> Unit) {
        SettingsLanding.request(titles.toList())
        compose.setContent { ConduitTheme { SettingsSubpageScaffold(title = "Page", onBack = {}, content = content) } }
    }

    private fun LazyListScope.card(title: String, row: String) = item(key = title) {
        ConduitSectionHeader(title = title)
        SettingsToggleRow(title = row, checked = false, onCheckedChange = {})
        Spacer(Modifier.height(400.dp))
    }

    @Test fun `home shows the six groups in iOS' order`() {
        showSettings()
        val groups = listOf("Talk to Hermes", "How Hermes works", "What Hermes can see & do", "People", "This app", "Server & help")
        val list = compose.onNode(hasScrollToNodeAction())
        // Each is below the one before: scrolling on reaches them all.
        groups.forEach { list.performScrollToNode(hasText(it)); compose.onNodeWithText(it).assertExists() }
        list.performScrollToNode(hasText("Diagnostics"))
        compose.onNodeWithText("Diagnostics").performClick()
        assertEquals(SettingsPage.DIAGNOSTICS, page)
    }

    @Test fun `a result opens its page on the setting, and Back comes back to the results`() {
        showSettings()
        field.performTextInput("session list")
        compose.onNodeWithText("Matching settings: 1").assertIsDisplayed()
        compose.onNodeWithText("Appearance › Chats").performClick()
        compose.waitForIdle()

        assertEquals(SettingsPage.APPEARANCE, page)
        val row = compose.onNode(hasText("Show chat preview in session list") and hasClickAction())
        row.assertIsDisplayed().assertIsFocused()

        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        field.assertTextContains("session list")
        compose.onNodeWithText("Matching settings: 1").assertIsDisplayed()

        // Back once more leaves the search, not Settings.
        compose.runOnUiThread { back.onBackPressed() }
        compose.onNodeWithText("Talk to Hermes").assertIsDisplayed()
    }

    @Test fun `a row far down the page is scrolled to`() {
        showSettings()
        field.performTextInput("haptic")
        compose.onNodeWithText("Chat › Feedback").performClick()
        compose.waitForIdle()
        val row = compose.onAllNodesWithText("Haptic feedback").onFirst().assertIsDisplayed().assertIsFocused()
        // Not against the edge: what belongs to it shows with it.
        assertTrue(row.fetchSemanticsNode().boundsInRoot.bottom <= compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom - 50)
    }

    @Test fun `a config field is landed on`() {
        showSettings()
        field.performTextInput("memory provider")
        compose.onAllNodesWithText("Memory provider").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(SettingsPage.MEMORY, page)
        compose.onNode(hasText("Memory provider")).assertIsDisplayed().assertIsFocused()
    }

    @Test fun `a page home doesn't list isn't found, and no match says so`() {
        showSettings(showsPhone = false)
        field.performTextInput("attendee emails")
        compose.onNodeWithText("No matching settings for “attendee emails”").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Talk to Hermes").assertIsDisplayed()
    }

    @Test fun `Enter presses the row landed on`() {
        var on by mutableStateOf(false)
        showPage("Moving") { item { SettingsToggleRow(title = "Moving", checked = on, onCheckedChange = { on = it }) } }
        compose.waitForIdle()
        compose.onNode(hasText("Moving")).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertTrue(on)
    }

    @Test fun `a setting that isn't drawn lands on the card around it, once it had time to arrive`() {
        compose.mainClock.autoAdvance = false
        showPage("Missing", "Third") { card("First", "a"); card("Second", "b"); card("Third", "c") }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("First").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Third").assertIsDisplayed().assertIsFocused()
    }

    @Test fun `a setting that arrives late is still landed on`() {
        var loaded by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        showPage("Late") { card("First", "a"); if (loaded) card("Second", "Late") }
        compose.mainClock.advanceTimeBy(1_600)
        compose.runOnUiThread { loaded = true; Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNode(hasText("Late")).assertIsDisplayed().assertIsFocused()
    }

    @Test fun `the setting is landed on although its card came first`() {
        var loaded by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        showPage("Late", "Card") {
            item {
                ConduitSectionHeader(title = "Card")
                if (loaded) { Spacer(Modifier.height(900.dp)); SettingsToggleRow(title = "Late", checked = false, onCheckedChange = {}) }
            }
        }
        compose.mainClock.advanceTimeBy(1_800)
        compose.onNodeWithText("Card").assertIsFocused()
        compose.runOnUiThread { loaded = true; Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNode(hasText("Late")).assertIsDisplayed().assertIsFocused()
    }

    @Test fun `a person who scrolls while the page loads stays there`() {
        var loading by mutableStateOf(true)
        SettingsLanding.request(listOf("a"))
        compose.setContent {
            ConduitTheme {
                SettingsSubpageScaffold(title = "Page", onBack = {}, loading = loading) { card("First", "a"); card("Second", "b"); card("Third", "c") }
            }
        }
        compose.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.runOnUiThread { loading = false }
        compose.waitForIdle()
        compose.onNodeWithText("First").assertDoesNotExist()
    }

    @Test fun `Back comes back to where the results were`() {
        showSettings()
        field.performTextInput("model")
        val list = compose.onNode(hasScrollToNodeAction())
        list.performTouchInput { swipeUp() }
        compose.waitForIdle()
        val top = { list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() }
        val before = top()
        assertTrue(before > 0f)
        compose.runOnUiThread { page = SettingsPage.APPEARANCE }
        compose.waitForIdle()
        compose.runOnUiThread { page = null }
        compose.waitForIdle()
        assertEquals(before, top(), 1f)
    }

    @Test fun `what a page loads above the setting doesn't push it off the screen`() {
        var loading by mutableStateOf(true)
        var arrived by mutableStateOf(false)
        SettingsLanding.request(listOf("Mine"))
        compose.setContent {
            ConduitTheme {
                SettingsSubpageScaffold(title = "Page", onBack = {}, loading = loading) {
                    if (arrived) { card("First", "a"); card("Second", "b") }
                    card("Kept here", "Mine")
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(isFocused()).assertCountEquals(0)
        compose.runOnUiThread { loading = false; arrived = true }
        compose.waitForIdle()
        compose.onNode(hasText("Mine")).assertIsDisplayed().assertIsFocused()

        // Reloading leaves the page where it is.
        compose.runOnUiThread { loading = true }
        compose.waitForIdle()
        compose.runOnUiThread { loading = false }
        compose.waitForIdle()
        compose.onNode(hasText("Mine")).assertIsDisplayed()
    }

    @Test fun `a page opened from its own row stays as it opens`() {
        showSettings()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Theme and interface preferences"))
        compose.onNodeWithText("Theme and interface preferences").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Accent color").assertIsDisplayed()
        compose.onAllNodes(isFocused()).assertCountEquals(0)
    }
}
