package app.conduit.android.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.conduit.android.data.AppStrings
import app.conduit.android.data.ChatCategoriesScope
import app.conduit.android.data.ChatCategoriesStorage
import app.conduit.android.data.ChatCategoriesStore
import app.conduit.android.data.Credentials
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.data.SessionSource
import app.conduit.android.net.AuthMode
import app.conduit.android.proto.SessionSummary
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * The Chats list with categories: what is listed where, and each menu's way to a change.
 * 320 dp wide: at 360 or more, Material's dialog with a text field never goes idle under Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h900dp")
class ChatCategoriesUiTest {
    @get:Rule val compose = createComposeRule()

    private val scope = CoroutineScope(Job())
    private val connection = FakeConnection()
    private val credentials = InMemoryCredentialStore().apply {
        save(Credentials("http://127.0.0.1:9120", AuthMode.Token("t"), "default"))
    }
    private val store = ChatCategoriesStore(
        storage = object : ChatCategoriesStorage {
            val values = HashMap<String, String?>()
            override fun read(key: String) = values[key]
            override fun write(key: String, value: String?) { values[key] = value }
        },
        scope = scope,
        activeScope = { ChatCategoriesScope("d1", "default") },
        request = { _, _, _ -> throw IOException("offline") },
        installationId = { "install-1" },
        deviceName = "Pixel",
    )

    @Before fun setUp() {
        AppStrings.resolver = null
    }

    @After fun tearDown() = scope.coroutineContext[Job]!!.cancel()

    /** A chat last active [days] ago (0: just now). */
    private fun chat(
        id: String, days: Int, pinned: Boolean = false, unread: Boolean = false, source: String = "gui",
    ) = SessionSummary(
        id = id, title = "Chat $id", preview = null, updatedAt = System.currentTimeMillis() / 1000.0 - days * 86_400,
        profile = "default", archived = false, pinned = pinned, unread = unread, source = source,
    )

    private fun file(name: String, vararg ids: String) = ids.forEach { store.file(setOf(it), it, "default", name) }

    private fun show(vararg rows: SessionSummary, search: String = "", sources: Set<SessionSource> = emptySet()) {
        connection.sessionsResult = rows.toList()
        connection.saved = credentials.load()
        val viewModel = SessionsViewModel(connection, credentials, categoryStore = store).apply { setSources(sources) }
        compose.setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsState()
                var prompt by remember { mutableStateOf<ChatCategoryPrompt?>(null) }
                V2ChatsTab(
                    state = state,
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
                    inboxAvailable = false,
                    inboxUnreadCount = 0,
                    collapsedSections = emptySet(),
                    onPickProfile = {},
                    onOpenProfiles = {},
                    onOpenDashboards = {},
                    onSelectFilter = { _, _ -> },
                    onSelectSources = {},
                    onHideSources = {},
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
                    categoryActions = ChatCategoryActions(
                        onToggleFold = { viewModel.toggleCategoryFold(it) },
                        onMove = { name, step, shown -> viewModel.moveCategory(name, step, shown) },
                        onPrompt = { prompt = it },
                    ),
                    onOpenChat = { _, _ -> },
                    onAction = { session, action ->
                        if (action == SessionAction.Category) prompt = ChatCategoryPrompt.File(session)
                    },
                    onRefresh = {},
                    onClearError = {},
                    offersDesktop = false,
                    onRetireDesktopOffer = {},
                )
                ChatCategoryPrompts(
                    prompt = prompt,
                    names = state.categories.names,
                    categoryOf = state::categoryOf,
                    onPrompt = { prompt = it },
                    onFile = viewModel::fileChat,
                    onRename = { old, new -> viewModel.renameCategory(old, new) },
                    onDelete = { viewModel.deleteCategory(it) },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)
    private fun top(label: String) = text(label).getUnclippedBoundsInRoot().top

    private fun assertOrder(vararg labels: String) {
        val tops = labels.map(::top)
        assertEquals(labels.toList(), labels.toList().sortedBy { tops[labels.indexOf(it)] })
    }

    private fun assertGone(label: String) =
        compose.onAllNodesWithText(label, useUnmergedTree = true).assertCountEquals(0)

    @Test fun `headings sit between today and the older days`() {
        file("Work", "now", "last")
        file("Home", "yesterday")
        show(chat("now", 0), chat("yesterday", 1), chat("loose", 1), chat("last", 40), chat("pin", 40, pinned = true))
        assertOrder("Pinned", "Chat pin", "Today", "Chat now", "Home", "Chat yesterday", "Chat last", "Yesterday", "Chat loose")
        // The one listed today still says where it is filed.
        assertTrue(top("Chat now") < compose.onNodeWithContentDescription("Category", useUnmergedTree = true).getUnclippedBoundsInRoot().top)
    }

    @Test fun `a list with nothing filed has no headings`() {
        show(chat("a", 1), chat("b", 1))
        assertOrder("Yesterday", "Chat a", "Chat b")
        compose.onAllNodesWithContentDescription("Work, Category options").assertCountEquals(0)
    }

    @Test fun `a search finds filed chats by day`() {
        file("Work", "a")
        show(chat("a", 1), chat("b", 1), search = "chat A")
        assertOrder("Yesterday", "Chat a")
        compose.onAllNodesWithContentDescription("Work, Category options").assertCountEquals(0)
    }

    /** iOS keeps the list's sections for a source, unlike for its other filters. */
    @Test fun `a chosen source keeps the headings`() {
        file("Work", "mine", "tele")
        show(
            chat("mine", 1), chat("tele", 1, source = "telegram"), chat("loose", 1, source = "telegram"),
            sources = setOf(SessionSource.Telegram),
        )
        assertOrder("Work", "Chat tele", "Yesterday", "Chat loose")
        assertGone("Chat mine")
    }

    @Test fun `a long category shows its newest five, and marks what it hides`() {
        val ids = (1..7).map { "w$it" }
        file("Work", *ids.toTypedArray())
        show(*ids.mapIndexed { i, id -> chat(id, i + 1, unread = id == "w7") }.toTypedArray())
        text("Chat w5").assertExists()
        assertGone("Chat w6")
        compose.onNodeWithContentDescription("Unread", useUnmergedTree = true).assertExists()
        text("Show 2 more").performClick()
        text("Chat w7").assertExists()
        compose.onAllNodesWithContentDescription("Unread", useUnmergedTree = true).assertCountEquals(0)
        text("Show fewer").performClick()
        assertGone("Chat w6")
        // Folded, it hides every chat.
        text("Work").performClick()
        assertGone("Chat w1")
        compose.onNodeWithContentDescription("Unread", useUnmergedTree = true).assertExists()
        assertEquals(setOf("work"), store.folded.value)
    }

    @Test fun `a chat's menu files it and takes it out, and a pinned chat leaves Pinned for its category`() {
        show(chat("a", 1), chat("pin", 1, pinned = true))
        text("Chat a").performTouchInput { longClick() }
        text("Category").performClick()
        // Nothing to manage or leave yet.
        assertGone("Manage Categories…")
        assertGone("No Category")
        text("New Category…").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(" Work ")
        text("Create").performClick()
        assertOrder("Pinned", "Work", "Chat a")
        assertEquals(0, ShadowToast.shownToastCount())

        text("Chat pin").performTouchInput { longClick() }
        text("Category").performClick()
        // What the host lists once the unpin reached it.
        connection.sessionsResult = connection.sessionsResult.map { it.copy(pinned = false) }
        compose.onAllNodesWithText("Work", useUnmergedTree = true)[1].performClick()
        compose.waitForIdle()
        assertGone("Pinned")
        assertEquals("“Chat pin” moved from Pinned to Work.", ShadowToast.getTextOfLatestToast())
        assertEquals(setOf("a", "pin"), store.categories.value.chats["default"]!!.keys)

        text("Chat a").performTouchInput { longClick() }
        text("Category").performClick()
        text("No Category").performClick()
        assertOrder("Work", "Chat pin", "Yesterday", "Chat a")
    }

    @Test fun `a heading's menu moves and deletes it`() {
        file("Art", "a")
        file("Work", "b")
        show(chat("a", 1), chat("b", 1))
        assertOrder("Art", "Work")
        compose.onNodeWithContentDescription("Work, Category options").performClick()
        text("Move Later").assertDoesNotExist()
        text("Move Earlier").performClick()
        assertOrder("Work", "Art")

        compose.onNodeWithContentDescription("Work, Category options").performClick()
        text("Delete").performClick()
        text("Its chats go back to the list by date.").assertExists()
        text("Delete").performClick()
        assertGone("Work")
        assertOrder("Art", "Chat a", "Yesterday", "Chat b")
    }

    @Test fun `manage renames and deletes a category that has no heading`() {
        file("Archive", "elsewhere")
        show(chat("a", 1))
        assertGone("Archive")
        text("Chat a").performTouchInput { longClick() }
        text("Category").performClick()
        text("Manage Categories…").performClick()
        compose.onNodeWithContentDescription("Rename Archive", useUnmergedTree = true).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Old chats")
        text("Save").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Old chats"), store.categories.value.names)

        compose.onNodeWithContentDescription("Delete Old chats", useUnmergedTree = true).performClick()
        text("Delete").performClick()
        text("No categories yet.").assertExists()
        assertTrue(store.categories.value.isEmpty)
    }
}
