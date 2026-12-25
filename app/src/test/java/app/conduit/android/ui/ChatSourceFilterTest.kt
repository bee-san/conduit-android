package app.conduit.android.ui

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.conduit.android.data.AppStrings
import app.conduit.android.data.Credentials
import app.conduit.android.data.HiddenChatSources
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.data.SessionSource
import app.conduit.android.data.SessionSource.Discord
import app.conduit.android.data.SessionSource.Telegram
import app.conduit.android.data.SessionsFilter
import app.conduit.android.net.AuthMode
import app.conduit.android.proto.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Filter > Sources and Show in Chats, as the Chats tab shows them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp")
class ChatSourceFilterTest {
    @get:Rule val compose = createComposeRule()

    private val credentials = InMemoryCredentialStore().apply {
        save(Credentials("https://dash.example", AuthMode.Token("t"), "default"))
    }
    private val connection = FakeConnection().apply { saved = credentials.load() }

    /** No host: the plugin's capabilities stay unknown here. */
    private val hiddenSources = HiddenChatSources(HiddenChatSources.prefs(RuntimeEnvironment.getApplication())) {
        error("nothing is sent")
    }

    private fun chat(id: String, source: String) = SessionSummary(
        id = id, title = "Chat $id", preview = null, updatedAt = System.currentTimeMillis() / 1000.0,
        profile = "default", archived = false, source = source,
    )

    private val own = chat("own", "gui")
    private val tele = chat("tele", "telegram")
    private val disc = chat("disc", "discord")

    private lateinit var viewModel: SessionsViewModel
    private var search by mutableStateOf("")
    private val state get() = viewModel.state.value
    private fun listed() = state.sessions.map { it.id }.toSet()

    @Before fun setUp() {
        AppStrings.resolver = null
    }

    private fun show(vararg rows: SessionSummary) {
        connection.sessionsResult = rows.toList()
        viewModel = SessionsViewModel(connection, credentials, hiddenSources = hiddenSources)
        compose.waitUntil { state.sessions.isNotEmpty() }
        compose.setContent {
            ConduitTheme {
                val shown by viewModel.state.collectAsState()
                V2ChatsTab(
                    state = shown,
                    stripProfiles = listOf("default"),
                    botsByName = emptyMap(),
                    botStatuses = emptyMap(),
                    needsYouItems = emptyList(),
                    botPictures = emptyMap(),
                    profilePictures = rememberBotPictures({ null }),
                    projects = emptyList(),
                    searchQuery = search,
                    searchExpanded = false,
                    localFilter = LocalChatFilter.None,
                    needsYouCount = 0,
                    inboxAvailable = true,
                    inboxUnreadCount = 0,
                    collapsedSections = emptySet(),
                    onPickProfile = {},
                    onOpenProfiles = {},
                    onOpenDashboards = {},
                    onSelectFilter = { filter, _ -> viewModel.setFilter(filter) },
                    onSelectSources = viewModel::setSources,
                    onHideSources = viewModel::setHiddenSources,
                    onToggleSearch = {},
                    onSearchChange = {},
                    onOpenNeedsYou = {},
                    onOpenInbox = {},
                    onOpenGroups = {},
                    onNewChat = {},
                    onPulse = {},
                    onProjects = {},
                    onOpenCapabilities = {},
                    onOpenWorkspace = {},
                    onOpenArtifacts = {},
                    onOpenScheduledJobs = {},
                    onOpenReorderPinned = {},
                    onToggleSection = {},
                    categoryActions = ChatCategoryActions(),
                    onOpenChat = { _, _ -> },
                    onAction = { _, _ -> },
                    onRefresh = {},
                    onClearError = {},
                    offersDesktop = false,
                    onRetireDesktopOffer = {},
                )
            }
        }
    }

    private fun openMenu() = compose.onNodeWithContentDescription("Filter chats").performClick()
    private fun item(text: String) =
        compose.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isPopup())).performScrollTo()

    @Test
    fun `several sources are picked in one go and named on the pill`() {
        show(own, tele, disc)
        openMenu()
        item("All").assertIsSelected()
        item("Telegram").assertIsNotSelected().performClick()
        item("Discord").performClick()

        item("Telegram").assertIsSelected()
        item("All").assertIsNotSelected()
        assertEquals(setOf("tele", "disc"), listed())
        compose.onNodeWithText("Discord, Telegram").assertExists()
        compose.onNodeWithText("Chat own").assertDoesNotExist()
    }

    @Test
    fun `Show in Chats unticks sources, and an empty list offers them back`() {
        show(tele, disc)
        openMenu()
        item("Show in Chats").performClick()
        item("Telegram").assertIsSelected().performClick()
        item("Telegram").assertIsNotSelected()
        compose.onNodeWithContentDescription("Telegram chats hidden").assertExists()
        compose.onNodeWithText("Chat tele").assertDoesNotExist()

        item("Discord").performClick()
        compose.onNodeWithContentDescription("2 sources hidden").assertExists()
        compose.onNodeWithText("No chats to show").assertExists()
        assertEquals(setOf(Telegram, Discord), state.hiddenSources)

        compose.onNode(hasText("Show all sources") and hasClickAction() and !hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText("Chat tele").assertExists()
        compose.onNodeWithText("Chat disc").assertExists()
        assertEquals(emptySet<SessionSource>(), state.hiddenSources)
    }

    @Test
    fun `a search finds a hidden source's chat`() {
        show(own, tele)
        compose.runOnIdle { viewModel.setHiddenSources(setOf(Telegram)) }
        compose.onNodeWithText("Chat tele").assertDoesNotExist()
        search = "tele"
        compose.onNodeWithText("Chat tele").assertExists()
    }

    @Test
    fun `a profile with only its own chats is offered no sources`() {
        show(own)
        openMenu()
        item("All").assertIsSelected()
        compose.onNodeWithText("Sources").assertDoesNotExist()
        compose.onNodeWithText("Show in Chats").assertDoesNotExist()
        assertEquals(SessionsFilter.All, state.filter)
    }
}
