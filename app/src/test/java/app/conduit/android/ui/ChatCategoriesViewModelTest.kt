package app.conduit.android.ui

import app.conduit.android.data.BotManager
import app.conduit.android.data.BotProfilesApi
import app.conduit.android.data.ChatCategoriesScope
import app.conduit.android.data.ChatCategoriesStorage
import app.conduit.android.data.ChatCategoriesStore
import app.conduit.android.data.Credentials
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.net.AuthMode
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.SessionSummary
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Filing chats from the Chats list and from an open chat. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatCategoriesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val credentials = InMemoryCredentialStore().apply {
        save(Credentials("http://127.0.0.1:9120", AuthMode.Token("t"), "default"))
    }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun row(id: String, pinned: Boolean = false, source: String? = null, root: String? = null) = SessionSummary(
        id = id, title = "Chat $id", preview = null, updatedAt = 100.0, profile = "default", archived = false,
        pinned = pinned, source = source, lineageRootId = root,
    )

    private fun connection(vararg rows: SessionSummary) = FakeConnection().apply {
        sessionsResult = rows.toList()
        saved = credentials.load()
    }

    private fun TestScope.categories(
        request: suspend () -> JsonObject = { throw IOException("offline") },
    ) = ChatCategoriesStore(
        storage = object : ChatCategoriesStorage {
            val values = HashMap<String, String?>()
            override fun read(key: String) = values[key]
            override fun write(key: String, value: String?) { values[key] = value }
        },
        scope = backgroundScope,
        activeScope = { ChatCategoriesScope("d1", "default") },
        request = { _, _, _ -> request() },
        installationId = { "install-1" },
        deviceName = "Pixel",
    )

    @Test fun `filing a chat shows its category, and taking it out leaves its pin alone`() = runTest(dispatcher) {
        val conn = connection(row("a", root = "root"), row("b"), row("p", pinned = true))
        val store = categories()
        val vm = SessionsViewModel(conn, credentials, categoryStore = store)
        advanceUntilIdle()

        assertFalse(vm.fileChat(row("a", root = "root"), "Work"))
        advanceUntilIdle()
        assertEquals(mapOf("default" to mapOf("root" to "Work")), store.categories.value.chats)
        assertEquals("Work", vm.state.value.categoryOf(vm.state.value.recent.first { it.id == "a" }))
        assertNull(vm.state.value.categoryOf(row("b")))

        assertFalse(vm.fileChat(row("p", pinned = true), null))
        advanceUntilIdle()
        assertTrue(conn.pinCalls.isEmpty())
    }

    @Test fun `a pinned chat leaves Pinned for its category`() = runTest(dispatcher) {
        val conn = connection(row("p", pinned = true), row("q", pinned = true))
        val vm = SessionsViewModel(conn, credentials, categoryStore = categories())
        advanceUntilIdle()

        assertTrue(vm.fileChat(row("p", pinned = true), "Work"))
        assertEquals(listOf("q"), vm.state.value.pinnedIds)
        advanceUntilIdle()
        assertEquals(FakeConnection.PinCall("p", false, "default"), conn.pinCalls.single())
    }

    @Test fun `a scheduled run isn't filed`() = runTest(dispatcher) {
        val store = categories()
        val vm = SessionsViewModel(connection(row("c", source = "cron")), credentials, categoryStore = store)
        advanceUntilIdle()
        vm.fileChat(row("c", source = "cron"), "Work")
        assertTrue(store.categories.value.isEmpty)
    }

    @Test fun `a deleted chat leaves its heading, one that couldn't be deleted stays`() = runTest(dispatcher) {
        val conn = connection(row("a"), row("b"))
        val store = categories()
        val vm = SessionsViewModel(conn, credentials, categoryStore = store)
        advanceUntilIdle()
        vm.fileChat(row("a"), "Work")
        vm.fileChat(row("b"), "Home")
        conn.deleteError = IOException("no")
        vm.delete(row("b"))
        advanceUntilIdle()
        conn.deleteError = null
        vm.delete(row("a"))
        advanceUntilIdle()
        assertEquals(listOf("Home"), store.categories.value.names)
    }

    @Test fun `an open chat is filed as its list row, compacted since or not`() = runTest(dispatcher) {
        val conn = connection(row("tip", pinned = true).copy(lineageRootId = "root", lineageIds = listOf("root", "old", "tip")))
        val store = categories()
        val vm = ChatViewModel.forStored(conn, "old", ioDispatcher = dispatcher, categoryStore = store)
        assertFalse(vm.canFile(vm.listRow.value))
        advanceUntilIdle()

        val row = vm.listRow.value!!
        assertTrue(vm.canFile(row))
        assertTrue(vm.fileChat(row, "Work"))
        advanceUntilIdle()
        assertEquals("Work", vm.categoryOf(row))
        assertEquals(mapOf("root" to "Work"), store.categories.value.chats["default"])
        assertFalse(vm.pinned.value)
        assertFalse(conn.pinCalls.single().pinned)

        vm.delete()
        advanceUntilIdle()
        assertTrue(store.categories.value.chats.isEmpty())
    }

    @Test fun `a pull to refresh takes what another device filed`() = runTest(dispatcher) {
        var filed = """{"values":{}}"""
        val store = categories { Json.parseToJsonElement(filed).jsonObject }
        val vm = SessionsViewModel(connection(row("a")), credentials, categoryStore = store)
        advanceUntilIdle()
        assertTrue(store.categories.value.isEmpty)

        filed = """{"values":{"chats.categories":{"value":{"order":["Work"],"chats":{"default":{"a":"Work"}}}}}}"""
        vm.refresh()
        advanceUntilIdle()
        assertEquals("Work", vm.state.value.categoryOf(row("a")))
    }

    @Test fun `a chat deleted on a project's page leaves its heading, one that couldn't be stays`() = runTest(dispatcher) {
        val conn = connection()
        val store = categories()
        store.file(setOf("root"), "root", "default", "Work")
        store.file(setOf("b"), "b", "default", "Home")
        val vm = ProjectsViewModel(conn, credentials, categoryStore = store)
        conn.deleteError = IOException("no")
        assertFalse(vm.deleteSession(row("b")))
        conn.deleteError = null
        assertTrue(vm.deleteSession(row("a", root = "root")))
        assertEquals(listOf("Home"), store.categories.value.names)
    }

    @Test fun `a deleted bot takes its chats out of their headings, one that couldn't be deleted keeps them`() = runTest(dispatcher) {
        var refuse = true
        val manager = BotManager(
            BotProfilesApi(
                rpc = { _, _, _ -> JsonObject(emptyMap()) },
                deleteProfile = { if (refuse) throw IOException("no") },
            ),
        )
        val conn = object : ConduitConnection by connection() {
            override fun botManager() = manager
        }
        val store = categories()
        store.file(setOf("a"), "a", "atlas", "Work")
        store.file(setOf("b"), "b", "default", "Home")
        val vm = BotsViewModel(conn, onBotDeleted = store::forgetProfile)
        vm.delete(BotProfile("atlas"))
        advanceUntilIdle()
        assertEquals(setOf("Work", "Home"), store.categories.value.names.toSet())

        refuse = false
        vm.delete(BotProfile("atlas"))
        advanceUntilIdle()
        assertEquals(listOf("Home"), store.categories.value.names)
    }
}
