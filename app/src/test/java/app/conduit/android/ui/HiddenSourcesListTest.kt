package app.conduit.android.ui

import android.app.Application
import app.conduit.android.data.BotOrderSync
import app.conduit.android.data.Credentials
import app.conduit.android.data.HiddenChatSources
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.data.NotifierPluginCapabilities
import app.conduit.android.data.SessionSource
import app.conduit.android.data.SessionSource.Discord
import app.conduit.android.data.SessionSource.Telegram
import app.conduit.android.net.AuthMode
import app.conduit.android.proto.SessionSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Chats list without the sources Show in Chats leaves out, for each profile and in step with the host. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HiddenSourcesListTest {

    private val store = InMemoryCredentialStore().apply {
        save(Credentials("https://dash.example", AuthMode.Token("t"), "default"))
    }
    private val connection = FakeConnection().apply {
        saved = store.load()
        pluginCapabilities.value = NotifierPluginCapabilities.reported(setOf("conduit-prefs"))
    }

    /** What the host's copy of each profile hides, the profiles asked for and the ones a change was sent to. */
    private val host = mutableMapOf<String, List<String>>()
    private val asked = mutableListOf<String>()
    private val changed = mutableListOf<String>()

    private val hiddenSources = HiddenChatSources(HiddenChatSources.prefs(RuntimeEnvironment.getApplication())) { profile ->
        BotOrderSync(
            request = { _, _, body ->
                asked += profile
                body?.get("changes")?.jsonObject?.get(HiddenChatSources.SYNC_KEY)?.let { sent ->
                    changed += profile
                    if (sent == JsonNull) host -= profile else host[profile] = Json.decodeFromString(sent.toString())
                }
                val value = host[profile]?.let { ids -> """{"${HiddenChatSources.SYNC_KEY}":{"value":${Json.encodeToString(ids)}}}""" }
                Json.parseToJsonElement("""{"values":${value ?: "{}"}}""") as JsonObject
            },
            installationId = { "install-12345678" },
            deviceName = "Pixel",
            key = HiddenChatSources.SYNC_KEY,
        )
    }

    private fun chat(id: String, source: String, pinned: Boolean = false, unread: Boolean = false, profile: String = "default") =
        SessionSummary(
            id = id, title = id, preview = null, updatedAt = 1_000.0,
            profile = profile, archived = false, pinned = pinned, source = source, unread = unread,
        )

    private val own = chat("own", "gui")
    private val tele = chat("tele", "telegram", unread = true)
    private val pinnedTele = chat("pinned", "telegram", pinned = true)
    private val disc = chat("disc", "discord")

    /** The chats handed on for launcher shortcuts. */
    private var indexed = emptySet<String>()

    private lateinit var viewModel: SessionsViewModel
    private val state get() = viewModel.state.value
    private fun listed() = state.sessions.map { it.id }.toSet()

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.load(vararg rows: SessionSummary) {
        connection.sessionsResult = rows.toList()
        viewModel = SessionsViewModel(
            connection, store,
            onChatListChanged = { chats, _ -> indexed = chats.map { it.id }.toSet() },
            hiddenSources = hiddenSources,
        )
        advanceUntilIdle()
    }

    private fun TestScope.hide(vararg sources: SessionSource) {
        viewModel.setHiddenSources(sources.toSet())
        advanceUntilIdle()
    }

    @Test
    fun `a hidden source leaves the list, its unread dots, Bots Home and shortcuts, but not its pinned chat`() = runTest {
        load(own, tele, pinnedTele, disc)
        assertEquals(listOf(Discord, Telegram), state.hideableSources)

        hide(Telegram)

        assertEquals(setOf("own", "pinned", "disc"), listed())
        assertTrue(state.sessions.none { it.unread == true })
        assertEquals(setOf("own", "pinned", "disc"), state.homeChats.map { it.id }.toSet())
        assertEquals(setOf("own", "pinned", "disc"), indexed)
        // A search still finds it, and so does its own filter.
        assertTrue("tele" in state.searched.map { it.id })
        viewModel.setSources(setOf(Telegram))
        assertEquals(setOf("tele", "pinned"), listed())
    }

    @Test
    fun `a hidden source without chats is still offered, so that it can be shown again`() = runTest {
        load(own, tele)
        hide(Telegram)
        connection.sessionsResult = listOf(own)
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(listOf(Telegram), state.hideableSources)
    }

    @Test
    fun `each profile hides its own sources, on the host too`() = runTest {
        load(own, tele)
        hide(Telegram)

        connection.sessionsResult = listOf(chat("work", "telegram", profile = "work"))
        viewModel.switchProfile("work")
        assertEquals(emptySet<SessionSource>(), state.hiddenSources)
        advanceUntilIdle()
        assertEquals(emptySet<SessionSource>(), state.hiddenSources)
        assertEquals(setOf("work"), listed())

        connection.sessionsResult = listOf(own, tele)
        viewModel.switchProfile("default")
        advanceUntilIdle()
        assertEquals(setOf(Telegram), state.hiddenSources)
        assertEquals(setOf("own"), listed())
        assertEquals(mapOf("default" to listOf("telegram")), host)
        assertTrue("work" in asked)
        assertEquals(listOf("default"), changed)
    }

    @Test
    fun `a profile that a widget opened takes its own from the host`() = runTest {
        load(own, tele)
        host["work"] = listOf("telegram")
        connection.saved = store.load()!!.copy(profile = "work")
        connection.sessionsResult = listOf(chat("mine", "desktop", profile = "work"), chat("theirs", "telegram", profile = "work"))
        viewModel.reload()
        advanceUntilIdle()

        assertEquals(setOf(Telegram), state.hiddenSources)
        assertEquals(setOf("mine"), listed())
        assertTrue(changed.isEmpty())
    }

    @Test
    fun `connecting takes what another device hid, and changes here go up together`() = runTest {
        host["default"] = listOf("telegram")
        load(own, tele, disc)
        assertEquals(setOf(Telegram), state.hiddenSources)
        assertEquals(setOf("own", "disc"), listed())

        viewModel.setHiddenSources(setOf(Telegram, Discord))
        viewModel.setHiddenSources(setOf(Discord))
        // The list doesn't wait for the host.
        assertEquals(setOf("own", "tele"), listed())
        advanceUntilIdle()
        assertEquals(listOf("discord"), host["default"])
        assertEquals(listOf("default"), changed)
    }

    @Test
    fun `a host that keeps no preferences is not asked`() = runTest {
        connection.pluginCapabilities.value = NotifierPluginCapabilities.reported(setOf("feeds"))
        load(own, tele)
        hide(Telegram)
        assertEquals(setOf("own"), listed())
        assertTrue(asked.isEmpty())
    }
}
