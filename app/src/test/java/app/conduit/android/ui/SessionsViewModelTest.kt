package app.conduit.android.ui

import app.conduit.android.data.BotWorkDiskCache
import app.conduit.android.data.BotWorkSnapshot
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.ChatCache
import app.conduit.android.data.ChatMutes
import app.conduit.android.data.ChatMutesApi
import app.conduit.android.data.Credentials
import app.conduit.android.data.DashboardRegistry
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.data.InMemoryRegistryStorage
import app.conduit.android.data.PulseApi
import app.conduit.android.data.RegistryCredentialStore
import app.conduit.android.data.SessionManagement
import app.conduit.android.data.SessionsFilter
import app.conduit.android.net.AuthError
import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterParse
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Parse
import app.conduit.android.proto.Role
import app.conduit.android.proto.SessionSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Plan 2, task 2.2: the Chats list's chat management, over the recorded fixture list. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val store = InMemoryCredentialStore().apply {
        save(Credentials(baseUrl = "https://dash.example", mode = AuthMode.Token("t"), profile = "default"))
    }

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    /** The recorded `session.list` rows (`fixtures/plan2/session_list.json`). */
    private fun fixtureSessions(): List<SessionSummary> {
        val text = javaClass.classLoader!!.getResource("fixtures/plan2/session_list.json")!!.readText()
        return Parse.sessions(Json.parseToJsonElement(text))
    }

    /** The list's rows once the cron runs are split off (iOS `V2ChatsView.swift:242-289`). */
    private fun chatCount(rows: List<SessionSummary>) = rows.count { !SessionManagement.isCron(it) }

    private fun connection(rows: List<SessionSummary> = fixtureSessions()): FakeConnection =
        FakeConnection().apply {
            sessionsResult = rows
            saved = store.load()
        }

    // --- listing ---
    @Test
    fun `a late hidden activity check cannot hide a newer reply`() = runTest {
        val chat = fixtureSessions().first { !SessionManagement.isCron(it) }
        val pending = CompletableDeferred<Unit>()
        val conn = object : ConduitConnection by connection() {
            var calls = 0
            override suspend fun sessions(): List<SessionSummary> {
                val request = ++calls
                if (request == 2) pending.await()
                return listOf(chat.copy(unread = request == 3))
            }
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        vm.togglePin(chat) // Starts a separate reload after the write.
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(true, vm.state.value.sessions.single().unread)
        pending.complete(Unit)
        advanceUntilIdle()
        assertEquals(true, vm.state.value.sessions.single().unread)
    }


    @Test
    fun `loads the recorded list with no pins and reads the done marks`() = runTest {
        val rows = fixtureSessions()
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        assertEquals(chatCount(rows), vm.state.value.sessions.size)
        assertEquals(emptyList<SessionSummary>(), vm.state.value.pinned)
        assertEquals(rows.filterNot { SessionManagement.isCron(it) }, vm.state.value.recent)
        assertEquals(SessionsFilter.All, vm.state.value.filter)
        assertEquals(listOf("default"), conn.doneIdsCalls)
    }

    // --- newest-message previews from the saved copies (issue #150) ---

    @Test
    fun `an opened chat's newest saved message previews its row and follows new saves`() = runTest {
        val root = java.nio.file.Files.createTempDirectory("sessions-preview-test").toFile()
        try {
            val cache = ChatCache(root)
            val rows = fixtureSessions()
            val opened = rows[0]
            val unopened = rows[1]
            val first = listOf(
                ChatMessage(id = "u1", role = Role.User, text = "the opening prompt", timestamp = 1.0),
                ChatMessage(id = "a1", role = Role.Assistant, text = "the latest reply", timestamp = 2.0),
            )
            assertTrue(cache.saveTranscript("https://dash.example", "default", opened.id, first))

            val vm = SessionsViewModel(connection(rows), store, cache)
            advanceUntilIdle()

            assertEquals("the latest reply", vm.state.value.chatPreviews[opened.id])
            assertFalse(vm.state.value.chatPreviews.containsKey(unopened.id))

            // A turn settles in the chat screen and saves: the row follows
            // without a listing read.
            cache.saveTranscript(
                "https://dash.example", "default", opened.id,
                first + ChatMessage(id = "u2", role = Role.User, text = "my follow-up", timestamp = 3.0),
            )
            advanceUntilIdle()
            assertEquals("my follow-up", vm.state.value.chatPreviews[opened.id])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `a failed profile switch keeps the saved profile`() = runTest {
        // The store flips only once the new sign-in works: a refusal must
        // not strand the app signed in (on reconnect) under a profile whose
        // sign-in just failed, with the header and the list disagreeing.
        val conn = FakeConnection(signInError = RuntimeException("refused")).apply {
            sessionsResult = fixtureSessions()
            saved = store.load()
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.switchProfile("conduit-chan")
        advanceUntilIdle()

        assertEquals("default", store.load()?.profile)
        assertEquals("default", vm.state.value.currentProfile)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun `a successful profile switch saves the new profile`() = runTest {
        val conn = connection()
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.switchProfile("conduit-chan")
        advanceUntilIdle()

        assertEquals("conduit-chan", store.load()?.profile)
        assertEquals("conduit-chan", vm.state.value.currentProfile)
    }

    @Test
    fun `a failed listing after a profile switch does not keep the last profile's chats`() = runTest {
        val conn = connection()
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        assertTrue(vm.state.value.sessions.isNotEmpty())

        conn.sessionsError = DashboardHttpException(503, "")
        vm.switchProfile("conduit-chan")
        advanceUntilIdle()

        assertEquals("conduit-chan", vm.state.value.currentProfile)
        assertEquals(emptyList<SessionSummary>(), vm.state.value.sessions)
        assertNotNull(vm.state.value.error)
    }

    // --- pin / unpin ---

    @Test
    fun `pinning moves a chat into the pinned section, newest pin on top`() = runTest {
        val rows = fixtureSessions()
        val first = rows[1]
        val second = rows[4]
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.togglePin(first)
        advanceUntilIdle()
        assertEquals(listOf(first.id), vm.state.value.pinnedIds)
        assertEquals(listOf(first), vm.state.value.pinned)
        assertFalse(vm.state.value.recent.contains(first))
        assertEquals(FakeConnection.PinCall(first.id, true, "default"), conn.pinCalls.last())

        vm.togglePin(second)
        advanceUntilIdle()
        assertEquals(listOf(second.id, first.id), vm.state.value.pinnedIds)
        assertEquals(listOf(second, first), vm.state.value.pinned)
    }

    @Test
    fun `unpinning puts a chat back into recent and leaves the pinned order`() = runTest {
        val rows = fixtureSessions()
        val a = rows[0]
        val b = rows[2]
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.togglePin(a)
        vm.togglePin(b)
        advanceUntilIdle()
        assertEquals(listOf(b.id, a.id), vm.state.value.pinnedIds)

        vm.togglePin(a)
        advanceUntilIdle()
        assertEquals(listOf(b.id), vm.state.value.pinnedIds)
        assertTrue(vm.state.value.recent.contains(a))
        assertEquals(FakeConnection.PinCall(a.id, false, "default"), conn.pinCalls.last())
    }

    @Test
    fun `a row the host reports pinned joins the pinned section on reload`() = runTest {
        val rows = fixtureSessions()
        val hostPinned = rows[3].copy(pinned = true)
        val conn = connection(rows = listOf(hostPinned) + rows.filterNot { it.id == hostPinned.id })
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        assertEquals(listOf(hostPinned.id), vm.state.value.pinnedIds)
        assertEquals(hostPinned.id, vm.state.value.pinned.single().id)
    }

    @Test
    fun `reorder pinned chats keeps the users order`() = runTest {
        val rows = fixtureSessions()
        val a = rows[0]
        val b = rows[1]
        val c = rows[2]
        val vm = SessionsViewModel(connection(rows), store)
        advanceUntilIdle()
        vm.togglePin(a)
        vm.togglePin(b)
        vm.togglePin(c)
        advanceUntilIdle()
        // Each new pin goes on top.
        assertEquals(listOf(c.id, b.id, a.id), vm.state.value.pinnedIds)

        vm.movePinned(2, 0)
        assertEquals(listOf(a.id, c.id, b.id), vm.state.value.pinnedIds)
        assertEquals(listOf(a, c, b), vm.state.value.pinned)
    }

    @Test
    fun `reorder pinned chats lists every pin even under a filter`() = runTest {
        val rows = fixtureSessions()
        val a = rows[0]
        val b = rows[1]
        val conn = connection(rows).apply { doneIdsResult = setOf(b.id) }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        vm.togglePin(a)
        vm.togglePin(b)
        advanceUntilIdle()

        vm.setFilter(SessionsFilter.Done)
        // The filter shows the done pin only; the reorder sheet still holds both.
        assertEquals(listOf(b.id, a.id), vm.state.value.pinnedIds)
        assertEquals(listOf(b), vm.state.value.pinned)
        assertEquals(listOf(b, a), vm.state.value.pinnedAll)

        vm.movePinned(1, 0)
        assertEquals(listOf(a.id, b.id), vm.state.value.pinnedIds)
        assertEquals(listOf(a, b), vm.state.value.pinnedAll)
    }

    @Test
    fun `Bots Home gets the pins, then the newest chats not done, under any filter`() = runTest {
        val (runs, chats) = fixtureSessions().partition { SessionManagement.isCron(it) }
        val conn = connection(chats + runs).apply { doneIdsResult = setOf(chats[0].id, chats[4].id) }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        assertEquals(listOf(chats[1], chats[2], chats[3]), vm.state.value.homeChats)

        // Pins stay in the person's order, a done chat and a scheduled run included.
        vm.togglePin(chats[4])
        vm.togglePin(runs[0])
        vm.setFilter(SessionsFilter.Done)
        assertEquals(listOf(runs[0], chats[4], chats[1]), vm.state.value.homeChats)
    }

    // --- filters ---

    @Test
    fun `All lists the chats and leaves the cron runs to Scheduled`() = runTest {
        val rows = fixtureSessions()
        val vm = SessionsViewModel(connection(rows), store)
        advanceUntilIdle()

        assertEquals(chatCount(rows), vm.state.value.sessions.size)
        assertTrue(vm.state.value.sessions.none { SessionManagement.isCron(it) })

        vm.setFilter(SessionsFilter.Scheduled)
        val runs = vm.state.value.sessions
        assertEquals(rows.count { SessionManagement.isCron(it) }, runs.size)
        assertTrue(runs.all { SessionManagement.isCron(it) })
    }

    @Test
    fun `a pinned cron run joins All and the pinned section`() = runTest {
        val chat = fixtureSessions().first { !SessionManagement.isCron(it) }
        val run = fixtureSessions().first { SessionManagement.isCron(it) }.copy(id = "pinned-run", pinned = true)
        val vm = SessionsViewModel(connection(listOf(chat, run)), store)
        advanceUntilIdle()

        assertEquals(listOf("pinned-run", chat.id), vm.state.value.sessions.map { it.id })
        assertEquals(listOf("pinned-run"), vm.state.value.pinned.map { it.id })

        vm.setFilter(SessionsFilter.Scheduled)
        assertEquals(listOf("pinned-run"), vm.state.value.sessions.map { it.id })
    }

    @Test
    fun `in progress and done filters list the chats by their done mark`() = runTest {
        val rows = fixtureSessions()
        val done = setOf(rows[0].id, rows[5].id)
        val conn = connection(rows).apply { doneIdsResult = done }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        assertEquals(done, vm.state.value.doneIds)

        vm.setFilter(SessionsFilter.Done)
        assertEquals(setOf(rows[0].id, rows[5].id), vm.state.value.sessions.map { it.id }.toSet())
        assertEquals(2, vm.state.value.sessions.size)

        vm.setFilter(SessionsFilter.InProgress)
        assertEquals(rows.size - 2, vm.state.value.sessions.size)
        assertTrue(vm.state.value.sessions.none { it.id in done })

        vm.setFilter(SessionsFilter.All)
        assertEquals(chatCount(rows), vm.state.value.sessions.size)
    }

    // --- mark done ---

    @Test
    fun `mark done writes the plugin route and dims the chat`() = runTest {
        val rows = fixtureSessions()
        val conn = connection(rows).apply { doneWriteResult = setOf(rows[0].id) }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.setDone(rows[0], done = true)
        advanceUntilIdle()

        assertEquals(
            FakeConnection.DoneCall(listOf(rows[0].id), true, "default"),
            conn.doneWriteCalls.single(),
        )
        assertTrue(vm.state.value.doneIds.contains(rows[0].id))
    }

    @Test
    fun `a refused done mark is put back`() = runTest {
        val rows = fixtureSessions()
        val conn = connection(rows).apply { doneWriteError = java.io.IOException("refused") }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.setDone(rows[0], done = true)
        advanceUntilIdle()

        assertFalse(vm.state.value.doneIds.contains(rows[0].id))
    }

    // --- rename ---

    @Test
    fun `rename calls session title and shows the title kept`() = runTest {
        val rows = fixtureSessions()
        val row = rows[2]
        val conn = connection(rows).apply { renameResult = "Renamed chat" }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.rename(row, "  Renamed chat  ")
        advanceUntilIdle()

        assertEquals(row.id to "Renamed chat", conn.renameCalls.single())
        assertEquals("Renamed chat", vm.state.value.sessions.first { it.id == row.id }.title)
    }

    @Test
    fun `rename with an empty or unchanged title does nothing`() = runTest {
        val rows = fixtureSessions()
        val row = rows[1]
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.rename(row, "   ")
        vm.rename(row, row.title)
        advanceUntilIdle()

        assertTrue(conn.renameCalls.isEmpty())
    }

    // --- archive / delete ---

    @Test
    fun `archive calls the patch and takes the chat out of the list`() = runTest {
        val rows = fixtureSessions()
        val row = rows[0]
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        vm.togglePin(row)
        advanceUntilIdle()

        vm.archive(row)
        advanceUntilIdle()

        assertEquals(FakeConnection.ArchiveCall(row.id, true, "default"), conn.archiveCalls.single())
        assertFalse(vm.state.value.sessions.any { it.id == row.id })
        assertFalse(vm.state.value.pinnedIds.contains(row.id))
    }

    @Test
    fun `delete calls the delete route and takes the chat out of the list`() = runTest {
        val rows = fixtureSessions()
        val row = rows[3]
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.delete(row)
        advanceUntilIdle()

        assertEquals(row.id to "default", conn.deleteCalls.single())
        assertFalse(vm.state.value.sessions.any { it.id == row.id })
    }

    // --- reconnecting before the first listing ---

    @Test
    fun `a saved sign-in waits for its socket, then lists sessions profiles and Done marks`() = runTest {
        val rows = fixtureSessions()
        val done = setOf(rows[0].id)
        val conn = connection(rows).apply {
            // Reopening the app: resumeSaved has not opened the socket yet.
            state.value = SocketState.Closed
            sessionsError = RpcSocketClosedException("socket is not open")
            doneIdsResult = done
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        // Still connecting: no listing attempted, no error, no "No Sessions".
        assertEquals(0, conn.sessionsCalls)
        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.loading)
        assertEquals(emptyList<SessionSummary>(), vm.state.value.sessions)

        // The reconnect opens the socket and announces itself.
        conn.sessionsError = null
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(chatCount(rows), vm.state.value.sessions.size)
        assertEquals(listOf("default"), vm.state.value.profiles)
        assertEquals(done, vm.state.value.doneIds)
        assertEquals(listOf("default"), conn.doneIdsCalls)
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `a reconnect refreshes the list with the Done marks`() = runTest {
        val rows = fixtureSessions()
        val conn = connection(rows)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        assertEquals(chatCount(rows), vm.state.value.sessions.size)

        val after = rows.take(2)
        conn.sessionsResult = after
        conn.doneIdsResult = setOf(after[0].id)
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(after, vm.state.value.sessions)
        assertEquals(setOf(after[0].id), vm.state.value.doneIds)
        assertEquals(2, conn.doneIdsCalls.size)
    }

    @Test
    fun `a refresh while the socket is still closed is not shown as an error`() = runTest {
        val rows = fixtureSessions()
        val conn = connection(rows).apply {
            state.value = SocketState.Closed
            sessionsError = RpcSocketClosedException("socket is not open")
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.refresh()
        advanceUntilIdle()

        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.loading)
        assertFalse(vm.state.value.refreshing)

        conn.sessionsError = null
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(chatCount(rows), vm.state.value.sessions.size)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `a failed listing keeps the chats and pins and says so`() = runTest {
        val rows = fixtureSessions()
        val pinned = rows[1].copy(pinned = true)
        val conn = connection(listOf(rows[0], pinned))
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        val before = vm.state.value

        conn.sessionsError = DashboardHttpException(503, "")
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf(pinned.id), vm.state.value.pinned.map { it.id })
        assertEquals(before.sessions, vm.state.value.sessions)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.loading)

        // While the socket is still opening, it keeps loading instead: the reconnect lists it.
        conn.state.value = SocketState.Closed
        vm.refresh()
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.loading)
    }

    // --- a slow or timed-out read around the chats does not hold them back (issue #401) ---

    @Test
    fun `chats and pins show while the profiles, Done marks and mutes are unanswered`() = runTest {
        val rows = fixtureSessions()
        val pinned = rows[1].copy(pinned = true)
        val answer = CompletableDeferred<Unit>()
        val conn = object : ConduitConnection by connection(listOf(rows[0], pinned)) {
            override suspend fun profiles(): List<String> { answer.await(); return listOf("default", "atlas") }
            override suspend fun doneIds(profile: String): Set<String> { answer.await(); return setOf(rows[0].id) }
        }
        val mutesApi = ChatMutesApi(
            request = { _, _, _ ->
                answer.await()
                Json.parseToJsonElement("""{"chats":[{"session_ids":["${rows[0].id}"]}]}""") as JsonObject
            },
            profile = { "default" },
        )
        val vm = SessionsViewModel(conn, store, mutesApi = mutesApi)
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf(pinned), vm.state.value.pinned)
        assertEquals(listOf(rows[0]), vm.state.value.recent)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.reading)
        assertFalse(vm.state.value.refreshing)

        answer.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("default", "atlas"), vm.state.value.profiles)
        assertEquals(setOf(rows[0].id), vm.state.value.doneIds)
        assertNotNull(vm.state.value.mutes.muteFor(listOf(rows[0].id), "default", nowMs = 0))
        assertEquals(listOf(pinned), vm.state.value.pinned)
    }

    @Test
    fun `chats show while Pulse is unanswered, then its home chat leaves the list`() = runTest {
        val rows = fixtureSessions().filterNot { SessionManagement.isCron(it) }.take(2)
        val server = MockWebServer()
        server.start()
        try {
            val pulse = PulseApi(DashboardHttp(server.url("/").toString().trimEnd('/'), AuthMode.Token("t"), OkHttpClient()))
            val conn = object : ConduitConnection by connection(rows) {
                override fun pulseApi(): PulseApi = pulse
            }
            val vm = SessionsViewModel(conn, store)
            advanceUntilIdle()
            assertEquals(rows, vm.state.value.sessions)
            assertFalse(vm.state.value.loading)

            server.enqueue(MockResponse().setBody("""{"profile":"${rows[0].profile ?: "default"}","home_chat_id":"${rows[0].id}","cards":[]}"""))
            // The feed runs on Dispatchers.IO; drain Main until it lands.
            val deadline = System.currentTimeMillis() + 3_000L
            while (vm.state.value.sessions.size > 1 && System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                Thread.sleep(5)
            }
            assertEquals(listOf(rows[1]), vm.state.value.sessions)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a timed-out profiles read keeps the chats and says so`() = runTest {
        val rows = fixtureSessions()
        val conn = object : ConduitConnection by connection(rows) {
            override suspend fun profiles(): List<String> = withTimeout(30_000) { awaitCancellation() }
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        assertEquals(chatCount(rows), vm.state.value.sessions.size)
        assertFalse(vm.state.value.loading)
        assertEquals("Hermes didn't answer.", vm.state.value.error)
    }

    @Test
    fun `a timed-out listing stops loading and says so`() = runTest {
        val conn = object : ConduitConnection by connection() {
            override suspend fun sessions(): List<SessionSummary> = withTimeout(30_000) { awaitCancellation() }
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertEquals("Hermes didn't answer.", vm.state.value.error)
    }

    @Test
    fun `a chat marked Done and muted while those are being read stays so`() = runTest {
        val rows = fixtureSessions()
        val id = rows[0].id
        val reads = CompletableDeferred<Unit>()
        val conn = object : ConduitConnection by connection(rows).apply({ doneWriteResult = setOf(id) }) {
            override suspend fun doneIds(profile: String): Set<String> { reads.await(); return emptySet() }
        }
        val mutesApi = ChatMutesApi(
            request = { method, _, _ ->
                if (method == "GET") reads.await()
                val chats = if (method == "GET") "" else """{"session_ids":["$id"]}"""
                Json.parseToJsonElement("""{"chats":[$chats]}""") as JsonObject
            },
            profile = { "default" },
        )
        val vm = SessionsViewModel(conn, store, mutesApi = mutesApi)
        advanceUntilIdle()

        vm.setDone(rows[0], done = true)
        vm.setChatMute(listOf(rows[0]), ChatMutes.Duration.UNTIL_UNMUTED)
        advanceUntilIdle()
        reads.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf(id), vm.state.value.doneIds)
        assertNotNull(vm.state.value.mutes.muteFor(listOf(id), "default", nowMs = 0))
    }

    @Test
    fun `a chat marked Done and reopened while the marks are being read stays open`() = runTest {
        val rows = fixtureSessions()
        val read = CompletableDeferred<Set<String>>()
        val base = connection(rows)
        val conn = object : ConduitConnection by base {
            override suspend fun doneIds(profile: String): Set<String> = read.await()
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        base.doneWriteResult = setOf(rows[0].id)
        vm.setDone(rows[0], done = true)
        advanceUntilIdle()
        base.doneWriteResult = emptySet()
        vm.setDone(rows[0], done = false)
        advanceUntilIdle()
        read.complete(setOf(rows[0].id))
        advanceUntilIdle()

        assertEquals(emptySet<String>(), vm.state.value.doneIds)
    }

    @Test
    fun `a refused mute while the mutes are being read reads them again`() = runTest {
        val rows = fixtureSessions()
        var reads = 0
        val mutesApi = ChatMutesApi(
            request = { method, _, _ ->
                if (method == "PUT") throw DashboardHttpException(503, "")
                if (++reads == 1) awaitCancellation()
                Json.parseToJsonElement("""{"chats":[{"session_ids":["${rows[1].id}"]}]}""") as JsonObject
            },
            profile = { "default" },
        )
        val vm = SessionsViewModel(connection(rows), store, mutesApi = mutesApi)
        advanceUntilIdle()

        vm.setChatMute(listOf(rows[0]), ChatMutes.Duration.UNTIL_UNMUTED)
        advanceUntilIdle()

        val mutes = vm.state.value.mutes
        assertNull(mutes.muteFor(listOf(rows[0].id), "default", nowMs = 0))
        assertNotNull(mutes.muteFor(listOf(rows[1].id), "default", nowMs = 0))
    }

    @Test
    fun `switching back before the Done marks landed reads the profile again`() = runTest {
        val rows = fixtureSessions()
        val base = connection(rows)
        var reads = 0
        val conn = object : ConduitConnection by base {
            override suspend fun doneIds(profile: String): Set<String> {
                if (++reads == 1) awaitCancellation()
                return if (profile == "default") setOf(rows[0].id) else emptySet()
            }

            override suspend fun switchProfile(c: Credentials) = base.signIn(c)
        }
        val vm = SessionsViewModel(conn, store, nowMs = { 1_000L })
        advanceUntilIdle()

        vm.switchProfile("alpha")
        advanceUntilIdle()
        vm.switchProfile("default")
        advanceUntilIdle()

        assertEquals(setOf(rows[0].id), vm.state.value.doneIds)
    }

    // --- Review Focus 2 ---

    @Test
    fun `mutateMissingSessionShowsError`() = runTest {
        val rows = fixtureSessions()
        val gone = rows[1]
        val conn = connection(rows).apply { deleteError = DashboardHttpException(404, "not_found") }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        val readsBefore = conn.sessionsCalls

        vm.delete(gone)
        advanceUntilIdle()

        val error = vm.state.value.error
        assertNotNull(error)
        assertTrue(error!!.startsWith("Could not delete this conversation:"))
        // The list refreshed (and the error survived it), so a chat deleted
        // elsewhere leaves the screen instead of crashing.
        assertTrue(conn.sessionsCalls > readsBefore)
        assertEquals(chatCount(rows), vm.state.value.sessions.size)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `archive of a chat archived elsewhere shows the reason and keeps the row`() = runTest {
        val rows = fixtureSessions()
        val gone = rows[2]
        val conn = connection(rows).apply {
            archiveError = DashboardHttpException(403, "permission_denied")
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.archive(gone)
        advanceUntilIdle()

        assertEquals(
            "Could not archive this conversation: Hermes only lets the computer it runs on change this older chat. Change it there instead.",
            vm.state.value.error,
        )
        assertTrue(vm.state.value.sessions.any { it.id == gone.id })
        assertFalse(vm.state.value.loading)
    }

    // --- Add Dashboard (#149): opening the attempt must not sign anything out ---

    @Test
    fun `add dashboard leaves the open dashboard signed in, active and saved`() = runTest {
        val saved = Credentials("https://dash.example", AuthMode.Password("owner", "secret"))
        val registry = DashboardRegistry(InMemoryRegistryStorage())
        val registryStore = RegistryCredentialStore(InMemoryCredentialStore(), registry)
        registryStore.save(saved)
        val activeBefore = registry.activeId()
        val conn = FakeConnection().apply { this.saved = saved }
        val vm = SessionsViewModel(conn, registryStore)
        advanceUntilIdle()

        vm.addDashboard()
        advanceUntilIdle()

        // No sign-out, no cleared store, no deactivated entry: cancelling the
        // attempt (or force-stopping and relaunching onto store.load())
        // returns to this dashboard exactly as it was.
        assertEquals(saved, conn.savedCredentials())
        assertEquals(saved, registryStore.load())
        assertEquals(activeBefore, registry.activeId())
        assertEquals(saved, registry.active()?.credentials())
        assertEquals(1, registry.dashboards().size)
    }

    // --- Issue #1, #2, #7: stable profile order, rapid-switch throttling & 429 recovery, default bot name ---

    private class SwitchTrackingConnection(
        private val delegate: FakeConnection,
    ) : ConduitConnection by delegate {
        val switchedProfiles = mutableListOf<String>()
        var switchError: Throwable? = null
        var profilesCalls = 0

        override suspend fun switchProfile(c: Credentials) {
            switchedProfiles += c.profile
            switchError?.let { throw it }
            delegate.signIn(c)
        }

        override suspend fun profiles(): List<String> {
            profilesCalls++
            return delegate.profiles()
        }
    }

    @Test
    fun `profile order stays stable even when server returns active profile first`() = runTest {
        val base = connection().apply {
            profilesResult = listOf("zeta", "default", "alpha")
        }
        val conn = SwitchTrackingConnection(base)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        assertEquals(listOf("default", "alpha", "zeta"), vm.state.value.profiles)

        // Simulate gateway returning active profile ("zeta") first on refresh.
        base.profilesResult = listOf("zeta", "alpha", "default")
        vm.switchProfile("zeta")
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        assertEquals("zeta", vm.state.value.currentProfile)
        assertEquals(listOf("default", "alpha", "zeta"), vm.state.value.profiles)
    }

    @Test
    fun `orderProfilesForStrip preserves custom order and keeps default first`() {
        assertEquals(
            listOf("default", "alpha", "photon", "zeta"),
            orderProfilesForStrip(listOf("zeta", "photon", "default", "alpha")),
        )
        assertEquals(
            listOf("zeta", "default", "alpha"),
            orderProfilesForStrip(
                profiles = listOf("alpha", "default", "zeta"),
                customOrder = listOf("zeta", "default"),
            ),
        )
    }

    @Test
    fun `rapid profile switches coalesce to the last target without flooding requests`() = runTest {
        val base = connection().apply {
            profilesResult = listOf("default", "alpha", "beta", "gamma")
        }
        val conn = SwitchTrackingConnection(base)
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()
        val sessionsBefore = base.sessionsCalls
        val profilesBefore = conn.profilesCalls

        // Tap three profiles rapidly within the debounce window.
        vm.switchProfile("alpha")
        advanceTimeBy(40)
        vm.switchProfile("beta")
        advanceTimeBy(40)
        vm.switchProfile("gamma")
        advanceUntilIdle()

        // Only the final target ("gamma") should have triggered a switch and reload.
        assertEquals(listOf("gamma"), conn.switchedProfiles)
        assertEquals(sessionsBefore + 1, base.sessionsCalls)
        assertEquals(profilesBefore, conn.profilesCalls)
        assertEquals("gamma", vm.state.value.currentProfile)
        assertEquals("gamma", store.load()?.profile)
    }

    @Test
    fun `switching back to a recently loaded profile reuses the fresh snapshot without re-fetching`() = runTest {
        var clock = 1_000L
        val base = connection().apply {
            profilesResult = listOf("default", "alpha")
        }
        val conn = SwitchTrackingConnection(base)
        val vm = SessionsViewModel(conn, store, nowMs = { clock })
        advanceUntilIdle()
        assertEquals(1, base.sessionsCalls)

        clock += 500L
        vm.switchProfile("alpha")
        advanceUntilIdle()
        assertEquals(2, base.sessionsCalls)

        // Switching back to "default" within PROFILE_CACHE_FRESH_MS skips redundant session reads.
        clock += 500L
        vm.switchProfile("default")
        vm.reload() // A change event during debounce still belongs to the outgoing profile.
        advanceUntilIdle()
        assertEquals(2, base.sessionsCalls)
        assertEquals("default", vm.state.value.currentProfile)

        // Once the cache expires, switching triggers a fresh read again.
        clock += SessionsViewModel.PROFILE_CACHE_FRESH_MS + 100L
        vm.switchProfile("alpha")
        advanceUntilIdle()
        assertEquals(3, base.sessionsCalls)
    }

    @Test
    fun `rate limited profile switch rolls back cleanly and recovers on next switch`() = runTest {
        val base = connection().apply {
            profilesResult = listOf("default", "alpha")
        }
        val conn = SwitchTrackingConnection(base).apply {
            switchError = AuthError.RateLimited
        }
        val vm = SessionsViewModel(conn, store)
        advanceUntilIdle()

        vm.switchProfile("alpha")
        advanceUntilIdle()

        assertEquals("default", vm.state.value.currentProfile)
        assertEquals("default", store.load()?.profile)
        assertNotNull(vm.state.value.error)

        // Once rate limit clears, switching works again without permanent lockout.
        conn.switchError = null
        vm.switchProfile("alpha")
        advanceUntilIdle()

        assertEquals("alpha", vm.state.value.currentProfile)
        assertEquals("alpha", store.load()?.profile)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `profileDisplayName resolves custom default bot name and falls back to Hermes`() {
        val photonByDisplayName = mapOf(
            "default" to BotProfile(name = "default", displayName = "photon", isDefault = true),
        )
        assertEquals("photon", profileDisplayName("default", photonByDisplayName))
        assertEquals("photon", profileDisplayName("", photonByDisplayName))

        val photonByBotTitle = mapOf(
            "default" to BotProfile(name = "default", botTitle = "photon", displayName = "default", isDefault = true),
        )
        assertEquals("photon", profileDisplayName("default", photonByBotTitle))

        val unnamedDefault = mapOf(
            "default" to BotProfile(name = "default", displayName = "default", isDefault = true),
        )
        assertEquals("Hermes", profileDisplayName("default", unnamedDefault))
        assertEquals("Hermes", profileDisplayName("default"))
        assertEquals("Alice", profileDisplayName("alice", unnamedDefault))
    }

    @Test
    fun `deleteSavedChats wipes BotWorkDiskCache and clears BotWorkStore`() = runTest {
        val root = java.nio.file.Files.createTempDirectory("sessions-work-wipe-test").toFile()
        try {
            val workCache = BotWorkDiskCache(root = root, dashboardId = { "dash-a" })
            val workStore = BotWorkStore(cache = workCache)
            val raw = """{"ok":true,"policy":"lookups","bot":"Furina","work":[]}"""
            workCache.write("furina", raw)
            workStore.setSnapshot(BotWorkSnapshot(profile = "furina", policy = "lookups", knownSessionIds = setOf("ws-1")))
            assertNotNull(workCache.read("furina"))
            assertNotNull(workStore.snapshot("furina"))

            val vm = SessionsViewModel(
                connection = connection(),
                credentialStore = store,
                botWorkStore = workStore,
                botWorkCache = workCache,
            )
            advanceUntilIdle()

            vm.deleteSavedChats()

            assertNull(workCache.read("furina"))
            assertNull(workStore.snapshot("furina"))
            assertTrue(workStore.allWorkstreamSessionIds().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `removeSavedDashboard wipes BotWorkDiskCache for removed dashboard id and url only`() = runTest {
        val root = java.nio.file.Files.createTempDirectory("sessions-dash-wipe-test").toFile()
        try {
            val registry = DashboardRegistry(InMemoryRegistryStorage())
            val regStore = RegistryCredentialStore(InMemoryCredentialStore(), registry)
            val credsA = Credentials(baseUrl = "https://dash-a.example", mode = AuthMode.Token("a"), profile = "default")
            val credsB = Credentials(baseUrl = "https://dash-b.example", mode = AuthMode.Token("b"), profile = "default")
            regStore.save(credsB)
            val idB = registry.activeId()!!
            regStore.save(credsA)
            val idA = registry.activeId()!!

            var activeScope = idA
            val workCache = BotWorkDiskCache(root = root, dashboardId = { activeScope })
            val workStore = BotWorkStore(cache = workCache)
            val raw = """{"ok":true,"policy":"lookups","bot":"Furina","work":[]}"""

            // Write cached snapshots under active dashboard A (by id) and inactive dashboard B (by id AND baseUrl).
            activeScope = idA
            workCache.write("furina", raw)
            activeScope = idB
            workCache.write("furina", raw)
            activeScope = credsB.baseUrl
            workCache.write("furina", raw)
            activeScope = idA
            workStore.setSnapshot(BotWorkSnapshot(profile = "furina", policy = "lookups"))

            val conn = connection().apply { saved = credsA }
            val vm = SessionsViewModel(
                connection = conn,
                credentialStore = regStore,
                botWorkStore = workStore,
                botWorkCache = workCache,
            )
            advanceUntilIdle()

            // Removing inactive dashboard B wipes both B's id and baseUrl scopes while preserving active A.
            assertFalse(vm.removeSavedDashboard(idB))
            activeScope = idB
            assertNull(workCache.read("furina"))
            activeScope = credsB.baseUrl
            assertNull(workCache.read("furina"))
            activeScope = idA
            assertNotNull(workCache.read("furina"))
            assertNotNull(workStore.snapshot("furina"))

            // Removing active dashboard A wipes A's cache and clears BotWorkStore.
            assertTrue(vm.removeSavedDashboard(idA))
            activeScope = idA
            assertNull(workCache.read("furina"))
            assertNull(workStore.snapshot("furina"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `cold launch seeds profiles from cached bot roster merged with committed profile`() = runTest {
        val root = java.nio.file.Files.createTempDirectory("sessions-bot-seed-test").toFile()
        try {
            val cache = ChatCache(root)
            val roster = BotRosterParse.roster(Json.parseToJsonElement("""{"profiles":[{"name":"zeta"},{"name":"alpha"}]}"""))!!
            cache.saveBots("https://dash.example", roster)
            val vm = SessionsViewModel(connection().apply { state.value = SocketState.Connecting }, store, cache = cache)
            assertEquals(listOf("default", "alpha", "zeta"), vm.state.value.profiles)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `reloadInternal fetches sessions profiles doneIds mutes and pulse in parallel`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"profile":"default","home_chat_id":"pulse-1"}"""))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val started = mutableSetOf<String>()
            val release = CompletableDeferred<Unit>()
            val mutesApi = ChatMutesApi(
                request = { _, _, _ -> started += "mutes"; release.await(); JsonObject(emptyMap()) },
                profile = { "default" },
            )
            val pulseApi = PulseApi(DashboardHttp(baseUrl, AuthMode.Token("t"), OkHttpClient()))
            val base = connection(fixtureSessions()).apply {
                saved = Credentials(baseUrl, AuthMode.Token("t"), "default")
            }
            val conn = object : ConduitConnection by base {
                override suspend fun sessions(): List<SessionSummary> { started += "sessions"; release.await(); return base.sessions() }
                override suspend fun profiles(): List<String> { started += "profiles"; release.await(); return listOf("default", "atlas") }
                override suspend fun doneIds(profile: String): Set<String> { started += "done"; release.await(); return setOf("s1") }
                override fun pulseApi(): PulseApi = pulseApi
            }
            val vm = SessionsViewModel(conn, store, mutesApi = mutesApi)
            advanceTimeBy(1)
            assertEquals(setOf("sessions", "profiles", "done", "mutes"), started)
            assertNotNull("pulseApi.feed should have started in parallel", server.takeRequest(3, TimeUnit.SECONDS))

            release.complete(Unit)
            // pulseApi.feed runs on Dispatchers.IO; drain Main until reload finishes.
            val deadline = System.currentTimeMillis() + 3_000L
            while (vm.state.value.reading && System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                Thread.sleep(5)
            }
            advanceUntilIdle()
            assertEquals(listOf("default", "atlas"), vm.state.value.profiles)
            assertEquals(setOf("s1"), vm.state.value.doneIds)
        } finally {
            server.shutdown()
        }
    }
}
