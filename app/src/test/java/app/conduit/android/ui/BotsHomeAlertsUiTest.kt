package app.conduit.android.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.AppStrings
import app.conduit.android.data.BotLastReply
import app.conduit.android.data.BotPortraitStatus
import app.conduit.android.data.BotWorkItem
import app.conduit.android.data.BotWorkSnapshot
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.FakeFeedsHost
import app.conduit.android.data.FeedSeverity
import app.conduit.android.data.FeedSource
import app.conduit.android.data.FeedsStore
import app.conduit.android.data.NeedsYouApi
import app.conduit.android.data.NeedsYouItem
import app.conduit.android.data.NeedsYouKind
import app.conduit.android.data.NeedsYouStore
import app.conduit.android.data.NotifierPluginCapabilities
import app.conduit.android.proto.BotCanonicalSession
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterSnapshot
import app.conduit.android.proto.SessionSummary
import app.conduit.android.proto.StreamEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A lone bot's page says what needs the user first, then its chats, then its work (issue #481). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h1200dp")
class BotsHomeAlertsUiTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val waiting = NeedsYouStore()
    private val work = BotWorkStore()
    private val connection = FakeConnection()
    private lateinit var viewModel: BotsViewModel
    private val host = FakeFeedsHost()
    private val feeds = FeedsStore(
        scope = CoroutineScope(Dispatchers.Unconfined),
        dashboardId = { "home" },
        bind = { host },
        isSupported = { true },
        sources = { listOf(FeedSource("atlas")) },
        isForeground = { true },
    )

    @Before fun setUp() {
        AppStrings.resolver = null
        // The working orb never stops moving, so the page only comes to rest with animations off.
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f,
        )
    }

    private fun wait(id: String, summary: String, title: String = "Kitchen quotes", room: String? = null, profile: String = "atlas") =
        NeedsYouItem(id, profile, NeedsYouKind.QUESTION, listOf("chat-$id"), title, summary, since = id.last().code.toDouble(), roomId = room)

    private fun roster(vararg names: String) {
        connection.botRosterResult = BotRosterSnapshot(names.map { BotProfile(it, canonicalSession = BotCanonicalSession("s-$it", null, null, null)) })
    }

    private fun show(vararg waits: NeedsYouItem, chats: Boolean = true, bots: List<String> = listOf("atlas")) {
        waiting.apply(waits.filter { it.profile == "atlas" }, "atlas")
        waiting.apply(waits.filter { it.profile != "atlas" }, "mira")
        roster(*bots.toTypedArray())
        viewModel = BotsViewModel(connection, botWorkStore = work, needsYouStore = waiting, servesBotWorkstreamsProvider = { true },
            lastReply = { _, _ -> BotLastReply("Booked for 7:30.", null) })
        val list = SessionsUiState(
            currentProfile = "atlas",
            homeChats = if (chats) listOf(SessionSummary("c1", "Garden plans", null, null, "atlas", false)) else emptyList(),
        )
        compose.setContent {
            MaterialTheme {
                BotsScreen(
                    viewModel,
                    onOpenChat = { id, _ -> calls += "open $id" },
                    connection = connection,
                    chats = list,
                    botWorkStore = work,
                    needsYouStore = waiting,
                    onOpenWait = { calls += "wait ${it.waitId}" },
                    onOpenNeedsYouChat = { id, _ -> calls += "asking $id" },
                    onOpenWaiting = { calls += "all for $it" },
                    feeds = feeds,
                    onOpenReport = { dashboard, row -> calls += "report ${row.report.title} on $dashboard" },
                )
            }
        }
    }

    private fun working(vararg titles: String) = work.setSnapshot(
        BotWorkSnapshot(
            profile = "atlas",
            policy = "lookups",
            items = titles.mapIndexed { i, title -> BotWorkItem(ref = "W$i", status = "running", title = title) },
        ),
    )

    private fun node(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)
    private fun top(text: String) = node(text).getUnclippedBoundsInRoot().top

    @Test fun `a question says what it is and opens its chat`() {
        show(wait("w1", "Which day suits the **electrician**?"), wait("w2", "Someone else's", profile = "mira"))
        node("Needs you · Kitchen quotes").assertExists()
        node("Someone else's").assertDoesNotExist()
        node("Booked for 7:30.").assertDoesNotExist()
        node("Which day suits the electrician?").performClick()
        assertEquals(listOf("wait w1"), calls)
    }

    @Test fun `with others only counted, a tap still opens the question shown`() {
        work.setSnapshot(BotWorkSnapshot(profile = "atlas", policy = "lookups", needsYouCount = 1))
        show(wait("w1", "Paint colour?", room = "r1"))
        node("Needs you · Kitchen quotes · 1 more waiting").assertExists()
        node("Paint colour?").performClick()
        assertEquals(listOf("wait w1"), calls)
    }

    @Test fun `a question asked while the page is open shows without leaving it`() {
        var listed = """{"waiting": []}"""
        connection.pluginCapabilities.value = NotifierPluginCapabilities(
            state = NotifierPluginCapabilities.State.Reported("1", setOf(NotifierPluginCapabilities.CAPABILITY_WAITING_LIST)),
        )
        connection.needsYouApiResult = NeedsYouApi({ _, _, _, _, _ -> Json.parseToJsonElement(listed).jsonObject })
        show()
        node("Garden plans").assertExists()
        listed = """{"waiting": [{"id": "w1", "kind": "question", "session_ids": ["c3"], "title": "Kitchen quotes", "summary": "Which day?"}]}"""
        compose.runOnIdle { connection.tryEmitEvent(StreamEvent.MessageComplete("live", null, null)) }
        compose.waitForIdle()
        node("Which day?").assertExists()
    }

    @Test fun `several waits take one row and open the list`() {
        show(wait("w1", "Which day?"), wait("w2", "Approve the quote?"))
        node("Which day?").assertDoesNotExist()
        node("Needs you · Kitchen quotes · 1 more waiting").assertExists()
        node("Approve the quote?").performClick()
        assertEquals(listOf("all for atlas"), calls)
    }

    @Test fun `only an unread critical report gets a row, under what needs the user`() {
        val feed = host.feed(1, "Home monitoring", "atlas")
        host.report(feed, 1, "Server offline", "atlas", severity = FeedSeverity.CRITICAL)
        host.report(feed, 2, "Backup slow", "atlas", severity = FeedSeverity.WARNING)
        runBlocking { feeds.refresh() }
        show(wait("w1", "Which day?"))
        node("Critical · Home monitoring").assertExists()
        node("Backup slow").assertDoesNotExist()
        assertTrue(top("Which day?") < top("Server offline"))
        assertTrue(top("Server offline") < top("Garden plans"))
        node("Server offline").performClick()
        assertEquals(listOf("report Server offline on home"), calls)
    }

    @Test fun `work folds under the chats and opens on a tap`() {
        working("Comparing flights", "Checking backups", "Finding hotels", "Sorting photos")
        show()
        assertTrue(top("Booked for 7:30.") < top("Ask Atlas…"))
        assertTrue(top("Garden plans") < top("Work · 4 active"))
        node("Checking backups").assertDoesNotExist()
        node("Comparing flights and 3 more").performClick()
        node("Checking backups").assertExists()
        node("Sorting photos").assertDoesNotExist()
        node("Work · 4 active").performClick()
        node("Checking backups").assertDoesNotExist()
    }

    @Test fun `work is open when there are no chats to show`() {
        working("Comparing flights")
        show(chats = false)
        node("Comparing flights").assertExists()
        node("Work · 1 active").assertDoesNotExist()
    }

    @Config(qualifiers = "w673dp-h841dp")
    @Test fun `unfolded, the bot is on one side and the rest on the other`() {
        working("Comparing flights", "Checking backups")
        show(wait("w1", "Which day?"))
        val ask = node("Ask Atlas…").getUnclippedBoundsInRoot()
        node("Booked for 7:30.").assertExists()
        for (text in listOf("Which day?", "Garden plans", "Checking backups")) {
            assertTrue(text, node(text).getUnclippedBoundsInRoot().left > ask.right)
        }
        assertTrue(top("Garden plans") < top("Comparing flights"))
    }

    @Test fun `several bots keep their page, with each bot's own pill`() {
        host.report(host.feed(1, "Home monitoring", "atlas"), 1, "Server offline", "atlas", severity = FeedSeverity.CRITICAL)
        runBlocking { feeds.refresh() }
        working("Comparing flights")
        show(wait("w1", "Which day?"), wait("w2", "Hers", profile = "mira"), bots = listOf("atlas", "mira"))
        compose.onAllNodesWithText("Needs you", useUnmergedTree = true).assertCountEquals(2)
        for (text in listOf("Which day?", "Server offline", "Comparing flights", "Work · 1 active", "Garden plans", "Ask Atlas…")) {
            node(text).assertDoesNotExist()
        }
        assertEquals(0, host.reads("/reports"))
    }

    @Test fun `a second bot coming and going keeps the words and leaves no row behind`() {
        show(wait("w1", "Which day?"))
        node("Needs you").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("Move dinner to 8")

        roster("atlas", "mira")
        compose.runOnIdle { viewModel.reload() }
        compose.waitForIdle()
        node("Which day?").assertDoesNotExist()
        node("Needs you").assertExists()

        roster("atlas")
        compose.runOnIdle { viewModel.reload() }
        compose.waitForIdle()
        node("Move dinner to 8").assertExists()
        node("Which day?").assertExists()
        compose.runOnIdle { waiting.apply(emptyList(), "atlas") }
        compose.waitForIdle()
        node("Which day?").assertDoesNotExist()
    }

    /** `session.active_list` with one waiting row per title, oldest first, under ids c1, c2... */
    private fun waitingRows(vararg titles: String) {
        val rows = titles.mapIndexed { i, title ->
            """{"id": "live$i", "session_key": "c${i + 1}", "status": "waiting", "title": "$title", "source": "tui"}"""
        }
        connection.activeSessionsResult = Json.parseToJsonElement("""{"sessions": [${rows.joinToString()}]}""")
    }

    @Test fun `a wait known by its count alone names its chat`() {
        waitingRows("Kitchen quotes")
        show()
        node("Needs you · Kitchen quotes").assertExists()
        node("Waiting for your input or approval").performClick()
        assertEquals(listOf("asking c1"), calls)
    }

    @Test fun `a counted wait in an untitled chat keeps the plain words`() {
        waitingRows("")
        show()
        node("Waiting for your input or approval").assertExists()
        node("Needs you").assertExists()
    }

    @Test fun `two counted waits name the chat that a tap opens`() {
        waitingRows("Paint colour", "Kitchen quotes")
        show()
        node("Needs you · Kitchen quotes · 1 more waiting").assertExists()
        node("Waiting for your input or approval").performClick()
        assertEquals(listOf("asking c2"), calls)
    }

    @Test fun `a row naming a workstream takes no chat's title`() {
        work.setSnapshot(
            BotWorkSnapshot(
                profile = "atlas",
                policy = "lookups",
                needsYouCount = 1,
                items = listOf(BotWorkItem(ref = "W1", status = "needs_you", title = "Comparing flights")),
            ),
        )
        waitingRows("Kitchen quotes")
        show()
        node("Needs you · 1 more waiting").assertExists()
    }

    @Test fun `work that was turned off names nothing`() {
        work.setSnapshot(
            BotWorkSnapshot(
                profile = "atlas",
                policy = "off",
                items = listOf(BotWorkItem(ref = "W1", status = "needs_you", title = "Comparing flights")),
            ),
        )
        waitingRows("Kitchen quotes")
        show()
        node("Needs you · Kitchen quotes").assertExists()
        node("Waiting for your input or approval").assertExists()
        node("Comparing flights").assertDoesNotExist()
    }

    @Test fun `with a question from the work waiting, no chat is named`() {
        work.setSnapshot(BotWorkSnapshot(profile = "atlas", policy = "lookups", needsYouCount = 1))
        waitingRows("Kitchen quotes")
        show()
        node("Needs you · 1 more waiting").assertExists()
    }

    @Test fun `waits the host doesn't list are still counted`() {
        val listed = listOf(wait("w1", "Which day?"), wait("w2", "Paint?", room = "r1"), wait("w3", "Hers", profile = "mira"))
        assertNull(BotsWorkstreamsLogic.waits("nova", listed, BotPortraitStatus.Working(1)))
        assertEquals(BotWaits(listed[0], 2, allListed = true), BotsWorkstreamsLogic.waits("atlas", listed, BotPortraitStatus.NeedsYou(1)))
        assertEquals(BotWaits(listed[0], 3, allListed = false), BotsWorkstreamsLogic.waits("atlas", listed, BotPortraitStatus.NeedsYou(2)))
        assertEquals(BotWaits(null, 1, allListed = false), BotsWorkstreamsLogic.waits("nova", listed, BotPortraitStatus.NeedsYou(1)))
    }
}
