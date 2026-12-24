package app.conduit.android.ui

import androidx.lifecycle.viewModelScope
import app.conduit.android.data.BusyInputMode
import app.conduit.android.data.ChatCache
import app.conduit.android.data.ChatIds
import app.conduit.android.data.ChatState
import app.conduit.android.data.Credentials
import app.conduit.android.data.DiagLog
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.HermesInboxItem
import app.conduit.android.data.HermesInboxListResponse
import app.conduit.android.data.HermesInboxStore
import app.conduit.android.data.ModelInfo
import app.conduit.android.data.ModelQuickPick
import app.conduit.android.data.ModelSwitchOutcome
import app.conduit.android.data.ProfileModelDefaults
import app.conduit.android.data.ProviderInfo
import app.conduit.android.net.AuthMode
import app.conduit.android.net.RpcError
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.SocketState
import app.conduit.android.push.ApprovalAnswerOutcome
import app.conduit.android.push.WaitingApprovalHandoff
import app.conduit.android.push.WaitingChatOpen
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ApprovalRespondOutcome
import app.conduit.android.proto.ApprovalStatus
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterParse
import app.conduit.android.proto.BotRosterSnapshot
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.HermesNotice
import app.conduit.android.proto.MessageReaction
import app.conduit.android.proto.NoticeLevel
import app.conduit.android.proto.Parse
import app.conduit.android.proto.ReactionTarget
import app.conduit.android.proto.RedirectOutcome
import app.conduit.android.proto.Role
import app.conduit.android.proto.SlashExecResult
import app.conduit.android.proto.StreamEvent
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val live = "e7d5f071"
    private val stored = "20261201_102828_12a6b6"
    private val ids = ChatIds(live = live, stored = stored)

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        HeldSends.clear()
        WaitingApprovalHandoff.clear()
        DiagLog.clear()
        DiagTraces.clear()
    }
    @After fun tearDown() {
        DiagTraces.clear()
        DiagLog.clear()
        WaitingApprovalHandoff.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `only the visible completed reply advances the stored chat read mark once`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel.forStored(conn, stored, profile = "mira")
        advanceUntilIdle()
        val mark = FakeConnection.UnreadCall(stored, unread = false, profile = "mira")
        assertEquals(listOf(mark), conn.unreadCalls)

        conn.events.emit(StreamEvent.MessageComplete("live-$stored", "one", "First"))
        advanceUntilIdle()
        val first = vm.state.value.messages.last()
        vm.replyVisible(first)
        vm.replyVisible(first)
        advanceUntilIdle()
        assertEquals(listOf(mark, mark), conn.unreadCalls)

        conn.events.emit(StreamEvent.MessageComplete("live-$stored", "two", "Second"))
        advanceUntilIdle()
        vm.replyVisible(first)
        vm.setOnScreen(false)
        vm.replyVisible(vm.state.value.messages.last())
        advanceUntilIdle()
        assertEquals(listOf(mark, mark), conn.unreadCalls)
    }

    @Test
    fun `a repeated completion keeps the streamed reply eligible only in its original profile`() = runTest {
        val conn = FakeConnection().apply {
            saved = Credentials(baseUrl = "https://dash.example", mode = AuthMode.Token("t"), profile = "default")
        }
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        conn.events.emit(StreamEvent.MessageStart("live-$stored"))
        conn.events.emit(StreamEvent.MessageDelta("live-$stored", "Hello"))
        advanceUntilIdle()
        val reply = vm.state.value.messages.last()
        vm.replyVisible(reply)
        repeat(2) { conn.events.emit(StreamEvent.MessageComplete("live-$stored", null, "Hello")) }
        advanceUntilIdle()
        conn.saved = conn.saved!!.copy(profile = "other")
        vm.replyVisible(vm.state.value.messages.last())
        advanceUntilIdle()
        assertEquals(1, conn.unreadCalls.size)
        conn.saved = conn.saved!!.copy(profile = "default")
        vm.replyVisible(vm.state.value.messages.last())
        advanceUntilIdle()
        assertEquals(2, conn.unreadCalls.size)
    }

    @Test
    fun `reaction metadata keeps the same completed reply eligible exactly once`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel.forStored(conn, stored, profile = "mira")
        advanceUntilIdle()
        conn.events.emit(StreamEvent.MessageComplete("live-$stored", "one", "First"))
        advanceUntilIdle()
        val reply = vm.state.value.messages.last()
        conn.events.emit(StreamEvent.MessageReaction("live-$stored", 42, listOf(MessageReaction("👍", "agent")), "assistant"))
        advanceUntilIdle()
        val updated = vm.state.value.messages.last()
        assertEquals(42L, updated.rowId)
        vm.replyVisible(updated.copy(text = "Different"))
        advanceUntilIdle()
        assertEquals(1, conn.unreadCalls.size)
        vm.replyVisible(updated)
        vm.replyVisible(reply)
        advanceUntilIdle()
        assertEquals(2, conn.unreadCalls.size)
    }

    @Test
    fun `failed turns and a different dashboard never advance the read mark`() = runTest {
        val conn = FakeConnection().apply {
            saved = Credentials(baseUrl = "https://dash.example", mode = AuthMode.Token("t"))
        }
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        for (status in listOf("interrupted", "error", "complete")) {
            conn.events.emit(StreamEvent.MessageComplete("live-$stored", status, status, status))
            advanceUntilIdle()
            if (status == "complete") conn.saved = conn.saved!!.copy(baseUrl = "https://other.example")
            vm.replyVisible(vm.state.value.messages.last())
            advanceUntilIdle()
            assertEquals(1, conn.unreadCalls.size)
        }
    }

    // --- seeding ---

    @Test
    fun `seeds ChatState from Resumed messages busy running streaming false`() = runTest {
        val conn = FakeConnection()
        val seed = listOf(ChatMessage(id = "1", role = Role.User, text = "hi"), ChatMessage(id = "2", role = Role.Assistant, text = "yo"))
        val vm = ChatViewModel(conn, ids, seed, initialBusy = true)
        assertEquals(seed, vm.state.value.messages)
        assertTrue(vm.state.value.busy)
        assertFalse(vm.state.value.streaming)
        assertEquals(ids, vm.ids)
    }

    @Test
    fun `open calls resume on stored and seeds from Resumed`() = runTest {
        val conn = FakeConnection()
        conn.resumeMessages = listOf(ChatMessage(id = "a", role = Role.Assistant, text = "pong"))
        conn.resumeRunning = true
        val vm = ChatViewModel.open(conn, stored)
        advanceUntilIdle()
        assertEquals(listOf(stored), conn.resumeCalls)
        assertEquals(stored, vm.ids.stored)
        assertEquals("pong", vm.state.value.messages.single().text)
        assertTrue(vm.state.value.busy)        // busy = running
        assertFalse(vm.state.value.streaming)  // streaming = false
    }

    @Test
    fun `a chat in a bot's profile resumes and marks read in that profile`() = runTest {
        val conn = FakeConnection().apply {
            saved = Credentials(baseUrl = "https://dash.example", mode = AuthMode.Token("t"), profile = "default")
        }
        val vm = ChatViewModel.forStored(conn, stored, profile = "mira")
        advanceUntilIdle()
        // The route's profile, not the dashboard's: the bot's chat lives there.
        assertEquals("mira", vm.activeProfile)
        assertEquals(listOf(stored), conn.resumeCalls)
        assertEquals(listOf("mira"), conn.resumeProfiles)
        assertEquals(
            FakeConnection.UnreadCall(stored, unread = false, profile = "mira"),
            conn.unreadCalls.single(),
        )
    }

    @Test
    fun `a reply's file is downloaded as the chat's profile`() = runTest {
        val conn = FakeConnection().apply {
            saved = Credentials(baseUrl = "https://dash.example", mode = AuthMode.Token("t"), profile = "default")
        }
        val vm = ChatViewModel.forStored(conn, stored, profile = "mira")
        assertTrue(vm.downloadGatewayFile("/tmp/a.pdf", java.io.File("unused")))
        assertEquals(listOf<String?>("mira"), conn.downloadProfiles)
    }

    @Test
    fun `a chat with no profile of its own opens on the dashboard's`() = runTest {
        val conn = FakeConnection().apply {
            saved = Credentials(baseUrl = "https://dash.example", mode = AuthMode.Token("t"), profile = "default")
        }
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        // As before: the resume names no profile, and the dashboard's own is used.
        assertEquals("default", vm.activeProfile)
        assertEquals(listOf<String?>(null), conn.resumeProfiles)
        assertEquals(
            FakeConnection.UnreadCall(stored, unread = false, profile = "default"),
            conn.unreadCalls.single(),
        )
    }

    // --- apply reducer to connection.events ---

    @Test
    fun `applies ChatReducer reduce for matching session`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        conn.tryEmitEvent(StreamEvent.MessageStart(live))
        conn.tryEmitEvent(StreamEvent.MessageDelta(live, "po"))
        conn.tryEmitEvent(StreamEvent.MessageDelta(live, "ng"))
        advanceUntilIdle()
        advanceTimeBy(60); advanceUntilIdle()   // coalescing window

        assertEquals("pong", vm.state.value.messages.lastOrNull { it.role == Role.Assistant }?.text)
        assertTrue(vm.state.value.busy)
    }

    @Test
    fun `ignores events for other sessions`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        val before = vm.state.value
        conn.tryEmitEvent(StreamEvent.MessageDelta("other-session", "nope"))
        advanceTimeBy(100); advanceUntilIdle()
        assertEquals(before, vm.state.value)
    }

    // --- coalescing ---

    @Test
    fun `coalescesDeltas`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        val emissions = mutableListOf<ChatState>()
        val job = launch { vm.state.collect { emissions.add(it) } }
        advanceUntilIdle()
        val before = emissions.size

        // 100 deltas emitted within 50 ms
        conn.tryEmitEvent(StreamEvent.MessageStart(live))
        val pieces = (0 until 100).map { "p$it" }
        pieces.forEach { conn.tryEmitEvent(StreamEvent.MessageDelta(live, it)) }
        advanceUntilIdle()
        advanceTimeBy(60); advanceUntilIdle()

        val published = emissions.drop(before)
        assertTrue("expected <= 3 emissions, got ${published.size}", published.size <= 3)

        val finalText = vm.state.value.messages.lastOrNull { it.role == Role.Assistant }?.text.orEmpty()
        assertEquals(pieces.joinToString(""), finalText)
        job.cancel()
    }

    // --- reconnected ---

    @Test
    fun `a reconnect whose resume says the turn is over drops a stale Stop`() = runTest {
        // Reloaded mid-turn: the chat was busy then. The turn finished while
        // the socket was down, so the resume is the truth now (iOS: "The
        // resume snapshot is authoritative about the turn state",
        // AppState+Reconciliation.swift:3390-3411).
        val conn = FakeConnection()
        val transcript = listOf(
            ChatMessage(id = "u", role = Role.User, text = "look at this"),
            ChatMessage(id = "a", role = Role.Assistant, text = "A cat on a sofa."),
        )
        val vm = ChatViewModel(conn, ids, transcript, initialBusy = true)
        advanceUntilIdle()
        assertTrue(vm.state.value.busy)

        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = transcript, running = false)
        conn.emitReconnected(); advanceUntilIdle()

        assertFalse("the reply is done, so the composer sends again", vm.state.value.busy)
        assertFalse(vm.state.value.streaming)
        assertEquals("A cat on a sofa.", vm.state.value.messages.last().text)
    }

    @Test
    fun `a reconnect whose resume says a turn runs keeps the Stop and one reply`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids, emptyList(), initialBusy = false)
        advanceUntilIdle()

        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = listOf(
                ChatMessage(id = "u", role = Role.User, text = "look"),
                ChatMessage(id = "a", role = Role.Assistant, text = "So far…"),
            ),
            running = true,
        )
        conn.emitReconnected(); advanceUntilIdle()

        assertTrue(vm.state.value.busy)
        assertTrue(vm.state.value.streaming)
    }

    @Test
    fun `a turn that ends while its resume is on the way does not leave the Stop lit`() = runTest {
        val conn = FakeConnection()
        conn.resumeMessages = listOf(
            ChatMessage(id = "u", role = Role.User, text = "look"),
            ChatMessage(id = "a", role = Role.Assistant, text = "A cat."),
        )
        conn.resumeRunning = true
        // The completion is written after the gateway built its resume answer
        // and before this phone applied it.
        conn.resumeEmits = listOf(StreamEvent.MessageComplete("live-$stored", messageId = null, content = "A cat."))

        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()

        assertFalse("the turn's end is the newest word", vm.state.value.busy)
        assertFalse(vm.state.value.streaming)
        // The reply the resume showed is the one the completion settles: no
        // second bubble.
        assertEquals(2, vm.state.value.messages.size)
        assertEquals("A cat.", vm.state.value.messages.last().text)
    }

    @Test
    fun `the gateway's running false after a resume clears the Stop`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(
            conn,
            ids,
            listOf(
                ChatMessage(id = "u", role = Role.User, text = "look"),
                ChatMessage(id = "a", role = Role.Assistant, text = "A cat."),
            ),
            initialBusy = true,
        )
        advanceUntilIdle()
        assertTrue(vm.state.value.busy)

        conn.emitEvent(StreamEvent.Running(live, running = false)); advanceUntilIdle()

        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `on reconnected calls resume again for its session and REPLACES messages no duplicates`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids, listOf(ChatMessage(id = "old", role = Role.Assistant, text = "po")))  // partial "po"
        advanceUntilIdle()
        // server truth after drop:
        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = listOf(
                ChatMessage(id = "u", role = Role.User, text = "hi"),
                ChatMessage(id = "a", role = Role.Assistant, text = "pong"),
            ),
            running = false,
        )
        conn.emitReconnected(); advanceUntilIdle()

        assertEquals(listOf(stored), conn.resumeCalls)          // resume(ids.stored)
        assertEquals(2, vm.state.value.messages.size)           // no duplicates
        assertEquals("pong", vm.state.value.messages.last().text)
        assertFalse(vm.state.value.streaming)
    }

    @Test
    fun `isSocketDown classifies the three closed-socket failures and no others`() {
        assertTrue(isSocketDown(RpcSocketClosedException("socket is not open")))
        assertTrue(isSocketDown(RpcSocketClosedException("socket closed before frame could be sent")))
        assertTrue(isSocketDown(RpcSocketClosedException("socket closed")))
        assertTrue(isSocketDown(RpcSocketClosedException("socket closed: reply lost")))
        assertFalse(isSocketDown(RuntimeException("socket is not open")))
        assertFalse(isSocketDown(RuntimeException("boom")))
        assertFalse(isSocketDown(IllegalStateException("no chat")))
    }

    @Test
    fun `a reconnect whose resume fails on a closed socket leaves no error and the next one clears it`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids, listOf(ChatMessage(id = "old", role = Role.Assistant, text = "hi")))
        advanceUntilIdle()

        conn.resumeError = RpcSocketClosedException("socket is not open")
        conn.emitReconnected(); advanceUntilIdle()
        assertNull(vm.state.value.error)

        // The stale line the person saw above the composer.
        vm.attachmentFailed("socket is not open")

        conn.resumeError = null
        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = listOf(ChatMessage(id = "a", role = Role.Assistant, text = "pong")),
            running = false,
        )
        conn.emitReconnected(); advanceUntilIdle()

        assertEquals(listOf(stored, stored), conn.resumeCalls)
        assertEquals("pong", vm.state.value.messages.single().text)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `a chat that failed to open on a closed socket opens on the reconnect from its Stored source`() = runTest {
        val conn = FakeConnection()
        conn.resumeError = RpcSocketClosedException("socket is not open")
        val vm = ChatViewModel(
            connection = conn,
            ids = ChatIds(live = null, stored = ""),
            source = ChatSource.Stored(stored),
        )
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.messages.isEmpty())

        conn.resumeError = null
        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = listOf(ChatMessage(id = "a", role = Role.Assistant, text = "pong")),
            running = false,
        )
        conn.emitReconnected(); advanceUntilIdle()

        // The open resumed the source; the reconnect falls back to it too,
        // because the failed open never took ids.
        assertEquals(listOf(stored, stored), conn.resumeCalls)
        assertEquals("pong", vm.state.value.messages.single().text)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `stored chat with alternate ids falls back on not_found without resuming twice`() = runTest {
        val conn = FakeConnection()
        val hookKey = "agent:main:local:dm:local-abc"
        val realStored = "local-abc"
        conn.resumeHandler = { id, _ ->
            if (id == hookKey) {
                throw RpcError(code = -32000, message = "not_found", data = null, method = "session.resume")
            }
            app.conduit.android.data.Resumed(
                ids = ChatIds(live = "live-$id", stored = id),
                messages = listOf(ChatMessage(id = "m1", role = Role.Assistant, text = "workstream")),
                running = false,
            )
        }
        val vm = ChatViewModel.forStored(
            conn,
            stored = hookKey,
            profile = "mira",
            alternateSessionIds = listOf(realStored),
        )
        advanceUntilIdle()

        assertEquals(listOf(hookKey, realStored), conn.resumeCalls)
        assertEquals(listOf("mira", "mira"), conn.resumeProfiles)
        assertEquals(realStored, vm.ids.stored)
        assertEquals("live-$realStored", vm.ids.live)
        assertEquals(vm.ids, vm.resolvedIds.value)
        assertEquals("workstream", vm.state.value.messages.single().text)
        assertNull(vm.state.value.error)
        assertEquals(
            FakeConnection.UnreadCall(realStored, unread = false, profile = "mira"),
            conn.unreadCalls.single(),
        )
    }

    @Test
    fun `cold launch with closed socket falls back across alternates on reconnect and remembers winning id`() = runTest {
        val conn = FakeConnection()
        val hookKey = "agent:main:local:dm:local-abc"
        val realStored = "local-abc"
        var socketOpen = false
        conn.resumeHandler = { id, _ ->
            if (!socketOpen) throw RpcSocketClosedException("socket is not open")
            if (id == hookKey) {
                throw RpcError(code = -32000, message = "not_found", data = null, method = "session.resume")
            }
            app.conduit.android.data.Resumed(
                ids = ChatIds(live = "live-$id", stored = id),
                messages = listOf(ChatMessage(id = "m1", role = Role.Assistant, text = "reconnected")),
                running = false,
            )
        }
        val vm = ChatViewModel.forStored(
            conn,
            stored = hookKey,
            profile = "mira",
            alternateSessionIds = listOf(realStored),
        )
        advanceUntilIdle()

        // Socket was closed on cold launch: tried primary once, did not probe alternates, no error shown.
        assertEquals(listOf(hookKey), conn.resumeCalls)
        assertNull(vm.state.value.error)

        // Socket connects: reconnect resolves via alternate id.
        socketOpen = true
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(listOf(hookKey, hookKey, realStored), conn.resumeCalls)
        assertEquals(realStored, vm.ids.stored)
        assertEquals(vm.ids, vm.resolvedIds.value)
        assertEquals("reconnected", vm.state.value.messages.single().text)
        assertNull(vm.state.value.error)

        // Subsequent reconnect resumes the winning stored id directly without re-probing hookKey.
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(listOf(hookKey, hookKey, realStored, realStored), conn.resumeCalls)
    }

    @Test
    fun `the last Send tap's trace says what became of it, never the words`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        assertTrue(DiagTraces.connection.report() == null)   // no connection is being timed here

        vm.onComposerChange("buy oat milk")
        vm.sendComposer()
        advanceUntilIdle()
        fun steps() = DiagTraces.send.timeline!!.steps.map { it.label.substringBefore(" (") }
        assertEquals(listOf("Send tapped: text", "Hermes took it"), steps())

        vm.send("a voice turn", voiceTurn = true)
        advanceUntilIdle()
        assertEquals("only the composer's own sends", 2, steps().size)

        conn.sendError = RpcError(code = 4001, message = "session Holiday plans not found", data = null)
        vm.onComposerChange("again")
        vm.sendComposer()
        advanceUntilIdle()
        assertEquals("Send tapped: text", steps().first())
        assertTrue("${steps()}", steps().last().startsWith("Send failed after") && steps().last().endsWith(": gateway error 4001"))
        assertFalse(DiagTraces.send.report()!!.let { "oat" in it || "Holiday" in it || "again" in it })
    }

    @Test
    fun `a tap while Hermes is busy is traced too`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        for (mode in BusyInputMode.entries) {
            vm.submitInMode("faster", mode)
            advanceUntilIdle()
            assertEquals(
                listOf("Send tapped: text", "Hermes is busy: ${mode.name}", "Hermes took it"),
                DiagTraces.send.timeline!!.steps.map { it.label.substringBefore(" (") },
            )
        }
    }

    @Test
    fun `a message held while offline is followed into the reconnect`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        conn.state.value = SocketState.Closed
        advanceUntilIdle()
        vm.onComposerChange("later")
        vm.sendComposer()
        advanceUntilIdle()
        assertEquals(listOf("Send tapped: text", "Held until connected"), DiagTraces.send.timeline!!.steps.map { it.label })
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals("Hermes took it", DiagTraces.send.timeline!!.steps.last().label)
    }

    @Test
    fun `cold launch held message survives fallback resolution and is delivered on reconnect`() = runTest {
        val conn = FakeConnection()
        conn.state.value = SocketState.Closed
        val hookKey = "agent:main:local:dm:local-abc"
        val realStored = "local-abc"
        var socketOpen = false
        conn.resumeHandler = { id, _ ->
            if (!socketOpen) throw RpcSocketClosedException("socket is not open")
            if (id == hookKey) {
                throw RpcError(code = -32000, message = "not_found", data = null, method = "session.resume")
            }
            app.conduit.android.data.Resumed(
                ids = ChatIds(live = "live-$id", stored = id),
                messages = listOf(ChatMessage(id = "m1", role = Role.Assistant, text = "approval")),
                running = false,
            )
        }
        val vm = ChatViewModel.forStored(
            conn,
            stored = hookKey,
            profile = "mira",
            alternateSessionIds = listOf(realStored),
        )
        advanceUntilIdle()

        // User sends a message while socket is still down: held under unresolved hookKey.
        vm.send("yes, go ahead")
        advanceUntilIdle()
        assertEquals(1, HeldSends.all(hookKey).size)
        assertTrue(conn.sendCalls.isEmpty())

        // Socket opens and reconnect resolves hookKey -> realStored: held send is rekeyed and delivered.
        socketOpen = true
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(realStored, vm.ids.stored)
        assertTrue(HeldSends.all(hookKey).isEmpty())
        assertTrue(HeldSends.all(realStored).isEmpty())
        assertEquals(listOf("live-$realStored" to "yes, go ahead"), conn.sendCalls)
    }

    @Test
    fun `refresh on an unopened chat with alternates falls back on not_found`() = runTest {
        val conn = FakeConnection()
        val hookKey = "agent:main:local:dm:local-abc"
        val realStored = "local-abc"
        var socketOpen = false
        conn.resumeHandler = { id, _ ->
            if (!socketOpen) throw RpcSocketClosedException("socket is not open")
            if (id == hookKey) {
                throw RpcError(code = -32000, message = "not_found", data = null, method = "session.resume")
            }
            app.conduit.android.data.Resumed(
                ids = ChatIds(live = "live-$id", stored = id),
                messages = listOf(ChatMessage(id = "m1", role = Role.Assistant, text = "refreshed")),
                running = false,
            )
        }
        val vm = ChatViewModel.forStored(
            conn,
            stored = hookKey,
            profile = "mira",
            alternateSessionIds = listOf(realStored),
        )
        advanceUntilIdle()

        socketOpen = true
        conn.state.value = SocketState.Open
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf(hookKey, hookKey, realStored), conn.resumeCalls)
        assertEquals(realStored, vm.ids.stored)
        assertEquals("refreshed", vm.state.value.messages.single().text)
    }

    // --- sending ---

    @Test
    fun `sending clears the composer and appends the user message immediately`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.onComposerChange("hello world")
        vm.send("hello world")

        // immediate, before any coroutine advance:
        assertEquals("", vm.composer.value)                                  // composer cleared
        assertEquals("hello world", vm.state.value.messages.last().text)     // user message appended
        assertEquals(Role.User, vm.state.value.messages.last().role)
        assertTrue(vm.state.value.busy)

        advanceUntilIdle()
        assertEquals(listOf(live to "hello world"), conn.sendCalls)          // connection.send(live ?: stored, text)
    }

    @Test
    fun `voice turn send marks the prompt and typed sends stay unmarked`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        vm.send("spoken", voiceTurn = true)
        vm.send("typed")
        advanceUntilIdle()
        assertEquals(listOf(true, false), conn.sendVoiceTurns)
    }

    @Test
    fun `classic voice port marks turns and other voice ports stay unmarked`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        ChatVoicePort(vm, classic = true).send("classic voice")
        ChatVoicePort(vm).send("live voice")
        vm.send("typed")
        advanceUntilIdle()
        assertEquals(listOf(true, false, false), conn.sendVoiceTurns)
        assertEquals(listOf(true, true, false), conn.sendSpoken)
    }

    @Test
    fun `send uses stored id when live is null`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ChatIds(live = null, stored = stored))
        advanceUntilIdle()
        vm.send("hi"); advanceUntilIdle()
        assertEquals(listOf(stored to "hi"), conn.sendCalls)
    }

    @Test
    fun `send failure sets state error and keeps text in composer`() = runTest {
        val conn = FakeConnection()
        conn.sendError = RuntimeException("boom")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.send("keep me"); advanceUntilIdle()

        assertEquals("keep me", vm.composer.value)   // text kept in composer
        assertTrue(vm.state.value.error != null)     // state.error set
        // iOS words a failed send "Failed to send: <the failure>".
        assertEquals("Failed to send: boom", vm.state.value.error)
    }

    @Test
    fun `ChatReducer userSent then connection send order`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        vm.send("x"); advanceUntilIdle()
        assertEquals("x", vm.state.value.messages.last().text)
        assertEquals(listOf(live to "x"), conn.sendCalls)
    }

    // --- stop ---

    @Test
    fun `stop calls connection interrupt on live or stored`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        vm.stop(); advanceUntilIdle()
        assertEquals(listOf(live), conn.interruptCalls)
    }

    // --- approvals ---

    @Test
    fun `approval buttons answer once session always deny`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        val approval = Approval(sessionId = live, requestId = "r1", command = "ls", description = null)
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, approval))
        advanceTimeBy(60); advanceUntilIdle()
        assertEquals(approval, vm.state.value.approval)

        vm.answerApproval("once"); advanceUntilIdle()
        assertEquals(listOf(approval to "once"), conn.approvalCalls)

        // exactly once/session/always/deny
        assertEquals(listOf("once", "session", "always", "deny"), vm.approvalChoices)
        assertEquals(listOf("once", "session", "always", "deny"), ChatViewModel.APPROVAL_CHOICES)
    }

    @Test
    fun `no error initially`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        assertNull(vm.state.value.error)
    }

    // --- approvals as server requests (approval fix) ---

    @Test
    fun `a resume shows the approval Hermes still waits on`() = runTest {
        val conn = FakeConnection()
        val approval = Approval(
            sessionId = live,
            requestId = "req-9",
            command = "rm -rf /tmp/x",
            description = "dangerous command",
            serverRequestId = "srq-0a1b2c",
        )
        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = emptyList(),
            running = true,
            approval = approval,
        )
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()

        assertEquals(approval, vm.state.value.approval)
    }

    @Test
    fun `a reconnect drops a card the resume no longer lists`() = runTest {
        val conn = FakeConnection()
        val approval = Approval(
            sessionId = live,
            requestId = "req-9",
            command = "ls",
            description = null,
            serverRequestId = "srq-0a1b2c",
        )
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, approval))
        advanceTimeBy(60); advanceUntilIdle()
        assertEquals(approval, vm.state.value.approval)

        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        conn.emitReconnected(); advanceUntilIdle()

        assertNull(vm.state.value.approval)
    }

    @Test
    fun `a tap answers once and a second tap while sending sends nothing`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        val approval = Approval(
            sessionId = live,
            requestId = "req-9",
            command = "ls",
            description = null,
            serverRequestId = "srq-0a1b2c",
        )
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, approval))
        advanceTimeBy(60); advanceUntilIdle()

        vm.answerApproval("once")
        vm.answerApproval("deny")
        advanceUntilIdle()

        assertEquals(listOf(approval to "once"), conn.approvalCalls)
        assertNull(vm.state.value.approval)
    }

    @Test
    fun `an answer that was not sent leaves the card answerable and can be retried`() = runTest {
        val conn = FakeConnection()
        conn.approvalError = RpcSocketClosedException("socket is not open")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        val approval = Approval(
            sessionId = live,
            requestId = "req-9",
            command = "ls",
            description = null,
            serverRequestId = "srq-0a1b2c",
        )
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, approval))
        advanceTimeBy(60); advanceUntilIdle()

        vm.answerApproval("once")
        advanceUntilIdle()

        assertEquals(app.conduit.android.proto.ApprovalStatus.Pending, vm.state.value.approval?.status)
        assertEquals("Gateway connection is unavailable.", vm.state.value.error)

        // The socket is back: the tap goes again, once.
        conn.approvalError = null
        vm.answerApproval("once")
        advanceUntilIdle()

        assertEquals(2, conn.approvalCalls.size)
        assertNull(vm.state.value.approval)
    }

    // --- session authority approvals (#173) ---

    private fun canonicalApproval() = Approval(
        sessionId = live,
        requestId = "appr-1",
        command = "rm scratch.txt",
        description = null,
        executionGeneration = 7,
        choices = listOf("once", "deny"),
    )

    @Test
    fun `an ended or elsewhere answered canonical approval leaves without an error`() = runTest {
        for (outcome in listOf(ApprovalRespondOutcome.Ended, ApprovalRespondOutcome.AnsweredElsewhere)) {
            val conn = FakeConnection()
            conn.approvalOutcome = outcome
            val vm = ChatViewModel(conn, ids)
            advanceUntilIdle()
            conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, canonicalApproval()))
            advanceTimeBy(60); advanceUntilIdle()

            vm.answerApproval("once"); advanceUntilIdle()

            assertNull("$outcome", vm.state.value.approval)
            assertNull("$outcome", vm.state.value.error)
        }
    }

    @Test
    fun `a refused canonical approval still says Hermes did not accept it`() = runTest {
        val conn = FakeConnection()
        conn.approvalError = RpcError(code = 4001, message = "invalid_params", data = null, method = "approval.respond")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, canonicalApproval()))
        advanceTimeBy(60); advanceUntilIdle()

        vm.answerApproval("once"); advanceUntilIdle()

        assertEquals(ApprovalStatus.Pending, vm.state.value.approval?.status)
        assertEquals("Hermes did not accept that decision.", vm.state.value.error)
    }

    @Test
    fun `approval settled while our answer is in flight clears the card for good`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, canonicalApproval()))
        advanceTimeBy(60); advanceUntilIdle()
        // The gateway publishes `approval.settled` before the respond reply lands.
        conn.approvalDuringCall = {
            conn.emitEvent(StreamEvent.ApprovalWithdrawn(live, "appr-1", reason = Parse.APPROVAL_SETTLED))
            // Suspends on the test clock, so the chat's collector applies the event meanwhile.
            kotlinx.coroutines.delay(500)
            assertNull("settled clears the sending card", vm.state.value.approval)
        }

        vm.answerApproval("once"); advanceUntilIdle()

        assertEquals(1, conn.approvalCalls.size)
        assertNull(vm.state.value.approval)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `approval settled from another surface clears a pending canonical card`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        conn.tryEmitEvent(StreamEvent.ApprovalRequest(live, canonicalApproval()))
        advanceTimeBy(60); advanceUntilIdle()

        conn.tryEmitEvent(StreamEvent.ApprovalWithdrawn(live, "appr-1", reason = Parse.APPROVAL_SETTLED))
        advanceTimeBy(60); advanceUntilIdle()

        assertNull(vm.state.value.approval)
        assertTrue("nothing answered from here", conn.approvalCalls.isEmpty())
    }

    @Test
    fun `an approval tap with no card sends nothing`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.answerApproval("once")
        advanceUntilIdle()

        assertTrue("nothing to answer, nothing sent", conn.approvalCalls.isEmpty())
        assertTrue(conn.waitingApprovalCalls.isEmpty())
    }

    // --- a notification tap for a bot workstream (#145) ---

    private fun notFound() = RpcError(4000, "not_found", null, method = "session.resume")

    private fun waitingApproval() = Approval(
        sessionId = "hook-1",
        requestId = "req-1",
        command = "deploy --prod",
        description = "Run it?",
        commandSha = "0".repeat(64),
        answerViaWaitingPost = true,
    )

    @Test
    fun `a tap resume that misses not_found tries the next id the row listed`() = runTest {
        val conn = FakeConnection()
        conn.resumeErrorsById["hook-1"] = notFound()
        val approval = Approval(sessionId = "live-turn", requestId = "req-9", command = "ls", description = null)
        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ChatIds(live = "live-turn", stored = "local-turn-1"),
            messages = emptyList(),
            running = true,
            approval = approval,
        )
        WaitingApprovalHandoff.put("hook-1", WaitingChatOpen(approvalTap = true))

        val vm = ChatViewModel.forStored(
            conn, "hook-1",
            alternateSessionIds = listOf("local-turn-1", "stored-1"),
        )
        advanceUntilIdle()

        assertEquals(listOf("hook-1", "local-turn-1"), conn.resumeCalls)
        assertEquals("local-turn-1", vm.ids.stored)
        assertEquals(approval, vm.state.value.approval)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `when no id resumes a tap drawn approval shows inline and answers through the waiting route`() = runTest {
        val conn = FakeConnection()
        conn.resumeErrorsById["hook-1"] = notFound()
        conn.resumeErrorsById["local-turn-1"] = notFound()
        conn.resumeErrorsById["stored-1"] = notFound()
        val approval = waitingApproval()
        WaitingApprovalHandoff.put(
            "hook-1",
            WaitingChatOpen(approval = approval, approvalTap = true),
        )

        val vm = ChatViewModel.forStored(
            conn, "hook-1",
            alternateSessionIds = listOf("local-turn-1", "stored-1"),
        )
        advanceUntilIdle()

        assertEquals(listOf("hook-1", "local-turn-1", "stored-1"), conn.resumeCalls)
        assertEquals(approval, vm.state.value.approval)
        assertNull(vm.state.value.error)

        // The shared card's Always reaches the waiting route as Once: that
        // route knows only once/deny, and never more than once (#145).
        vm.answerApproval("always")
        advanceUntilIdle()

        assertEquals(
            listOf(FakeConnection.WaitingApprovalCall(approval, "once", "default")),
            conn.waitingApprovalCalls,
        )
        assertTrue("approval.respond is not used for a drawn card", conn.approvalCalls.isEmpty())
        assertNull(vm.state.value.approval)
    }

    @Test
    fun `an inline approval the host no longer waits on stays answerable with why`() = runTest {
        val conn = FakeConnection()
        conn.resumeErrorsById["hook-1"] = notFound()
        conn.waitingApprovalOutcome = ApprovalAnswerOutcome.NotWaiting
        val approval = waitingApproval()
        WaitingApprovalHandoff.put(
            "hook-1",
            WaitingChatOpen(approval = approval, approvalTap = true),
        )

        val vm = ChatViewModel.forStored(conn, "hook-1")
        advanceUntilIdle()
        assertEquals(approval, vm.state.value.approval)

        vm.answerApproval("deny")
        advanceUntilIdle()

        assertEquals(
            listOf(FakeConnection.WaitingApprovalCall(approval, "deny", "default")),
            conn.waitingApprovalCalls,
        )
        assertEquals(ApprovalStatus.Pending, vm.state.value.approval?.status)
        assertEquals("Hermes wasn't waiting on it any more. Tap to open the chat.", vm.state.value.error)
    }

    @Test
    fun `an exhausted approval tap with no decision says what waits instead of a bare refusal`() = runTest {
        val conn = FakeConnection()
        conn.resumeErrorsById["hook-1"] = notFound()
        conn.resumeErrorsById["local-turn-1"] = notFound()
        WaitingApprovalHandoff.put("hook-1", WaitingChatOpen(approvalTap = true))

        val vm = ChatViewModel.forStored(conn, "hook-1", alternateSessionIds = listOf("local-turn-1"))
        advanceUntilIdle()

        assertEquals(listOf("hook-1", "local-turn-1"), conn.resumeCalls)
        assertNull(vm.state.value.approval)
        assertEquals(
            "Hermes is waiting on an approval, but Conduit couldn't open that chat. Go back and try again.",
            vm.state.value.error,
        )
    }

    @Test
    fun `a resume failure that is not not_found does not try the next id`() = runTest {
        val conn = FakeConnection()
        conn.resumeErrorsById["hook-1"] = RpcError(4000, "invalid_params", null, method = "session.resume")
        WaitingApprovalHandoff.put(
            "hook-1",
            WaitingChatOpen(approval = waitingApproval(), approvalTap = true),
        )

        val vm = ChatViewModel.forStored(conn, "hook-1", alternateSessionIds = listOf("local-turn-1"))
        advanceUntilIdle()

        assertEquals(listOf("hook-1"), conn.resumeCalls)
        assertNull(vm.state.value.approval)
        assertEquals("Hermes refused session.resume (invalid_params)", vm.state.value.error)
    }

    @Test
    fun `a tap handoff for another chat is not taken by this chat`() = runTest {
        val conn = FakeConnection()
        WaitingApprovalHandoff.put(
            "someone-elses-chat",
            WaitingChatOpen(approval = waitingApproval(), approvalTap = true),
        )

        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()

        assertEquals(listOf(stored), conn.resumeCalls)
        assertNull(vm.state.value.approval)
    }

    // --- Plan 2 Task 2.1: quote, reactions, steer, queue, slash commands, held sends ---

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("fixtures/plan2/$name")!!.readText()

    @Test
    fun `quote puts the message's words in the composer as a blockquote`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        vm.quote("first line\n\nsecond line")
        assertEquals("> first line\n>\n> second line\n\n", vm.composer.value)

        // Quoting again lands after the first quote, with the draft's own words above.
        vm.onComposerChange("draft")
        vm.quote("pong")
        assertEquals("draft\n\n> pong\n\n", vm.composer.value)
    }

    @Test
    fun `react paints at once then adopts the server's list`() = runTest {
        val conn = FakeConnection()
        conn.reactResult = app.conduit.android.proto.Parse.reactionResult(
            kotlinx.serialization.json.Json.parseToJsonElement(fixture("message_react.json")),
        )!!
        val seed = listOf(ChatMessage(id = "a1", role = Role.Assistant, text = "pong", rowId = 7781))
        val vm = ChatViewModel(conn, ids, seed)
        advanceUntilIdle()

        vm.react("a1", "👍")
        // immediate optimistic paint, before any coroutine runs
        assertEquals("👍", vm.state.value.messages.single().reactions.single().emoji)
        assertEquals(MessageReaction.USER_AUTHOR, vm.state.value.messages.single().reactions.single().author)

        advanceUntilIdle()
        assertEquals(1, conn.reactCalls.size)
        assertEquals(live, conn.reactCalls.single().id)
        assertEquals(ReactionTarget.Row(7781), conn.reactCalls.single().target)
        assertEquals("👍", conn.reactCalls.single().emoji)
        assertEquals(conn.reactResult.reactions, vm.state.value.messages.single().reactions)
    }

    @Test
    fun `picking the same reaction again retracts it`() = runTest {
        val conn = FakeConnection()
        val seed = listOf(
            ChatMessage(
                id = "a1",
                role = Role.Assistant,
                text = "pong",
                rowId = 7781,
                reactions = listOf(MessageReaction("👍", MessageReaction.USER_AUTHOR)),
            ),
        )
        val vm = ChatViewModel(conn, ids, seed)
        advanceUntilIdle()

        vm.react("a1", "👍")
        assertTrue(vm.state.value.messages.single().reactions.isEmpty())
        advanceUntilIdle()
        assertNull(conn.reactCalls.single().emoji)
    }

    @Test
    fun `react on the newest reply names newest_role, and waits while busy`() = runTest {
        val conn = FakeConnection()
        val seed = listOf(ChatMessage(id = "a1", role = Role.Assistant, text = "pong"))
        val vm = ChatViewModel(conn, ids, seed, initialBusy = false)
        advanceUntilIdle()

        vm.react("a1", "😂")
        advanceUntilIdle()
        assertEquals(ReactionTarget.Newest("assistant"), conn.reactCalls.single().target)

        val busyConn = FakeConnection()
        val busyVm = ChatViewModel(busyConn, ids, seed, initialBusy = true)
        advanceUntilIdle()
        busyVm.react("a1", "😂")
        advanceUntilIdle()
        assertTrue(busyConn.reactCalls.isEmpty())
    }

    @Test
    fun `steer redirects the running turn and shows the message`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.onComposerChange("steer now")
        vm.steer("steer now")
        assertEquals("", vm.composer.value)
        advanceUntilIdle()

        assertEquals(listOf(live to "steer now"), conn.redirectCalls)
        assertEquals("steer now", vm.state.value.messages.last().text)
        assertEquals(Role.User, vm.state.value.messages.last().role)
    }

    @Test
    fun `a rejected steer sends the words as the next message`() = runTest {
        val conn = FakeConnection()
        conn.redirectOutcome = RedirectOutcome.Rejected
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.steer("go on")
        advanceUntilIdle()

        assertEquals(listOf(live to "go on"), conn.redirectCalls)
        assertEquals(listOf(live to "go on"), conn.sendCalls)
        assertEquals("go on", vm.state.value.messages.last().text)
    }

    @Test
    fun `queue submits with queued true and shows the message`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.queue("next turn")
        assertEquals("", vm.composer.value)
        advanceUntilIdle()

        assertEquals(listOf(live to "next turn"), conn.queuedSendCalls)
        assertTrue(conn.sendCalls.isEmpty())
        assertEquals("next turn", vm.state.value.messages.last().text)
    }

    @Test
    fun `a typed slash command runs slash exec and prints its output`() = runTest {
        val conn = FakeConnection()
        conn.slashExecResult = Parse.slashExecResult(
            kotlinx.serialization.json.Json.parseToJsonElement(fixture("slash_exec.json")),
        )
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.onComposerChange("/status")
        vm.sendComposer()
        assertEquals("", vm.composer.value)
        advanceUntilIdle()

        assertEquals(listOf(live to "status"), conn.slashExecCalls)
        assertTrue(conn.sendCalls.isEmpty())
        val note = vm.state.value.messages.last()
        assertEquals(Role.System, note.role)
        assertEquals("  runtime_coordination_required", note.text)
    }

    @Test
    fun `slash exec send and skill results submit the returned prompt directly`() = runTest {
        val conn = FakeConnection()
        conn.slashExecResult = SlashExecResult.Send("/already-slash-prefixed goal prompt")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.onComposerChange("/goal do abcxyz")
        vm.sendComposer()
        assertEquals("", vm.composer.value)
        advanceUntilIdle()

        assertEquals(listOf(live to "goal do abcxyz"), conn.slashExecCalls)
        assertEquals(listOf(live to "/already-slash-prefixed goal prompt"), conn.sendCalls)
        val last = vm.state.value.messages.last()
        assertEquals(Role.User, last.role)
        assertEquals("/already-slash-prefixed goal prompt", last.text)
        assertTrue(vm.state.value.busy)
    }

    @Test
    fun `slash exec prefill prints notice and fills composer`() = runTest {
        val conn = FakeConnection()
        conn.slashExecResult = SlashExecResult.Prefill(message = "Draft goal text", notice = "Review before sending.")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.onComposerChange("/goal draft something")
        vm.sendComposer()
        advanceUntilIdle()

        assertEquals("Draft goal text", vm.composer.value)
        val note = vm.state.value.messages.last()
        assertEquals(Role.System, note.role)
        assertEquals("Review before sending.", note.text)
        assertTrue(conn.sendCalls.isEmpty())
    }

    @Test
    fun `slash exec alias follows target with typed argument and caps recursion depth`() = runTest {
        val conn = FakeConnection()
        conn.slashExecHandler = { _, command ->
            when (command) {
                "first topic" -> SlashExecResult.Alias("/second")
                "second topic" -> SlashExecResult.Alias("third")
                "third topic" -> SlashExecResult.Send("Expanded prompt for topic")
                else -> SlashExecResult.Empty
            }
        }
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.send("/first topic")
        advanceUntilIdle()

        assertEquals(
            listOf(live to "first topic", live to "second topic", live to "third topic"),
            conn.slashExecCalls,
        )
        assertEquals(listOf(live to "Expanded prompt for topic"), conn.sendCalls)

        // Infinite alias loop stops at max depth with a system note.
        conn.slashExecCalls.clear()
        conn.slashExecHandler = { _, _ -> SlashExecResult.Alias("loop") }
        vm.send("/loop")
        advanceUntilIdle()
        assertEquals(5, conn.slashExecCalls.size)
        assertEquals("⚠️ Too many command aliases.", vm.state.value.messages.last().text)

        // Alias target failure appends an alias error system note.
        conn.slashExecHandler = { _, command ->
            if (command == "bad") SlashExecResult.Alias("broken")
            else throw RpcError(4009, "session busy", null)
        }
        vm.send("/bad")
        advanceUntilIdle()
        assertTrue(vm.state.value.messages.last().text.startsWith("⚠️ Alias target failed:"))
    }

    @Test
    fun `slash send error removes optimistic bubble and preserves prior busy state`() = runTest {
        val conn = FakeConnection()
        conn.slashExecResult = SlashExecResult.Send("Goal prompt")
        conn.sendError = RpcError(4009, "session busy", null)
        val vm = ChatViewModel(conn, ids, initialBusy = true)
        advanceUntilIdle()

        vm.submitInMode("/goal do abc", app.conduit.android.data.BusyInputMode.Steer)
        advanceUntilIdle()

        assertEquals(listOf(live to "goal do abc"), conn.slashExecCalls)
        assertTrue(vm.state.value.messages.isEmpty())
        assertTrue(vm.state.value.busy)
        assertTrue(vm.state.value.error?.contains("Failed to send") == true)
    }

    @Test
    fun `slash failure formats unsupported command detail as a system note`() = runTest {
        val conn = FakeConnection()
        val detailData = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"reason":"unsupported_command","detail":"Use the app menu."}""",
        )
        conn.slashExecError = RpcError(4001, "unsupported_command", detailData)
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.send("/snapshot")
        advanceUntilIdle()

        val note = vm.state.value.messages.last()
        assertEquals(Role.System, note.role)
        assertEquals("Hermes doesn't run /snapshot for Conduit chats.\nUse the app menu.", note.text)
    }

    @Test
    fun `slash command does nothing before a new chat resolves a session id`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ChatIds(live = null, stored = ""))
        advanceUntilIdle()

        vm.onComposerChange("/status")
        vm.sendComposer()
        advanceUntilIdle()

        assertTrue(conn.slashExecCalls.isEmpty())
        assertEquals("/status", vm.composer.value)
    }

    @Test
    fun `onReconnected keeps streaming assistant bubble last when a slash note exists`() = runTest {
        val conn = FakeConnection()
        conn.slashExecResult = SlashExecResult.Print("Status ok")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.send("/status")
        advanceUntilIdle()

        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = listOf(
                ChatMessage("u1", Role.User, "hi", timestamp = 10.0),
                ChatMessage("a1", Role.Assistant, "Working", timestamp = 20.0),
            ),
            running = true,
        )
        conn.reconnected.emit(Unit)
        advanceUntilIdle()

        assertEquals(listOf(Role.User, Role.System, Role.Assistant), vm.state.value.messages.map { it.role })
        assertTrue(vm.state.value.streaming)
        conn.events.emit(StreamEvent.MessageDelta(live, " on it"))
        advanceTimeBy(ChatViewModel.COALESCE_MS + 10)
        assertEquals(3, vm.state.value.messages.size)
        assertEquals("Working on it", vm.state.value.messages.last().text)
    }

    @Test
    fun `mergeLocalSlashNotes interleaves by timestamp and deduplicates matching system text`() {
        val existing = listOf(
            ChatMessage("slash-1", Role.System, "Between", timestamp = 15.0),
            ChatMessage("slash-2", Role.System, "Already there", timestamp = 25.0),
            ChatMessage("slash-3", Role.System, "Latest", timestamp = 35.0),
        )
        val resumed = listOf(
            ChatMessage("u1", Role.User, "first", timestamp = 10.0),
            ChatMessage("a1", Role.Assistant, "second", timestamp = 20.0),
            ChatMessage("s1", Role.System, "Already there", timestamp = 25.0),
        )
        val merged = ChatViewModel.mergeLocalSlashNotes(existing, resumed)
        assertEquals(listOf("first", "Between", "second", "Already there", "Latest"), merged.map { it.text })
    }

    @Test
    fun `slash system notes survive refresh, reconnect, and leaving and reopening the chat`() = runTest {
        val dir = java.io.File.createTempFile("chat-cache-slash", "").apply { delete(); mkdirs() }
        try {
            val cache = app.conduit.android.data.ChatCache(dir)
            val conn = FakeConnection()
            conn.saved = Credentials(
                baseUrl = "https://hermes.example",
                mode = AuthMode.Token("tok"),
                profile = "default",
            )
            val serverUser = ChatMessage("u1", Role.User, "hi", timestamp = 100.0)
            conn.resumeResult = app.conduit.android.data.Resumed(
                ids = ids,
                messages = listOf(serverUser),
                running = false,
            )
            conn.slashExecResult = SlashExecResult.Print("Goal set: ship it")

            val vm = ChatViewModel.forStored(conn, stored, cache = cache, ioDispatcher = StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            vm.send("/goal status")
            advanceUntilIdle()
            assertEquals("Goal set: ship it", vm.state.value.messages.last().text)

            // Refresh preserves the slash note alongside Hermes's transcript.
            vm.refresh()
            advanceUntilIdle()
            assertEquals(listOf("hi", "Goal set: ship it"), vm.state.value.messages.map { it.text })

            // Reconnect also preserves the slash note.
            conn.reconnected.emit(Unit)
            advanceUntilIdle()
            assertEquals(listOf("hi", "Goal set: ship it"), vm.state.value.messages.map { it.text })

            // Wait for cache write, then reopen the chat in a fresh ViewModel.
            advanceTimeBy(ChatViewModel.CACHE_WRITE_DELAY_MS + 100)
            advanceUntilIdle()

            val reopened = ChatViewModel.forStored(conn, stored, cache = cache, ioDispatcher = StandardTestDispatcher(testScheduler))
            advanceUntilIdle()
            assertEquals(listOf("hi", "Goal set: ship it"), reopened.state.value.messages.map { it.text })
            assertEquals(Role.System, reopened.state.value.messages.last().role)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `slash suggestions follow the composer and the loaded catalog`() = runTest {
        val conn = FakeConnection()
        conn.slashCatalogResult = app.conduit.android.proto.Parse.slashCatalog(
            kotlinx.serialization.json.Json.parseToJsonElement(fixture("commands_catalog.json")),
        )
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        assertEquals(listOf(live), conn.slashCatalogCalls)

        vm.onComposerChange("/st")
        val names = vm.slashSuggestions.value.map { it.name }
        assertTrue("status" in names)
        assertTrue("steer" in names)
        assertTrue("stop" in names)

        vm.onComposerChange("/fast ul")
        assertEquals(listOf("fast ultrafast", "fast ultra"), vm.slashSuggestions.value.map { it.name })

        vm.pickSuggestion(vm.slashSuggestions.value.first())
        assertEquals("/fast ultrafast ", vm.composer.value)

        vm.onComposerChange("hello")
        assertTrue(vm.slashSuggestions.value.isEmpty())
    }

    @Test
    fun `queuedSendSurvivesReconnectOnce`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        conn.state.value = SocketState.Closed
        vm.queue("send me later")
        assertEquals("", vm.composer.value)
        assertTrue(conn.queuedSendCalls.isEmpty())
        val held = vm.state.value.messages.last()
        assertEquals("send me later", held.text)
        assertTrue(held.pending)

        conn.state.value = SocketState.Open
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(listOf(live to "send me later"), conn.queuedSendCalls)
        val delivered = vm.state.value.messages.last()
        assertEquals("send me later", delivered.text)
        assertFalse(delivered.pending)

        // A second reconnect must not send it again.
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(1, conn.queuedSendCalls.size)
    }

    @Test
    fun `a message waiting for the connection ends the quiet return`() = runTest {
        // iOS ends the quiet window when a send waits, so the status says
        // "Reconnecting…" and explains the wait (AppState+PendingSend.swift:193).
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        conn.state.value = SocketState.Closed
        vm.queue("wait for me")

        assertEquals(1, conn.endQuietReturnCalls)
        assertTrue(vm.state.value.messages.last().pending)
    }

    @Test
    fun `the chat shows the connection status the connection reports`() = runTest {
        val conn = FakeConnection()
        conn.status.value = app.conduit.android.data.ConnectionStatus(
            recovering = true,
            hidesBriefReconnect = true,
        )
        val vm = ChatViewModel(conn, ids)

        assertTrue(vm.connectionStatus.value.hidesBriefReconnect)
    }

    @Test
    fun `a send dropped mid-flush stays held in order and goes out next reconnect`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        conn.state.value = SocketState.Closed
        vm.queue("one")
        vm.queue("two")
        assertEquals(2, vm.state.value.messages.count { it.pending })

        conn.state.value = SocketState.Open
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        // The first held send answers; the socket drops under the second one.
        conn.queuedSendErrors += null
        conn.queuedSendErrors += RpcSocketClosedException("socket closed: mid-flush")
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(listOf(live to "one", live to "two"), conn.queuedSendCalls)
        val first = vm.state.value.messages.first { it.text == "one" }
        val second = vm.state.value.messages.first { it.text == "two" }
        assertFalse(first.pending)
        assertTrue("the dropped send must stay held", second.pending)

        // The next reconnect checks the transcript (still without it) and sends it once.
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(listOf(live to "one", live to "two", live to "two"), conn.queuedSendCalls)
        assertFalse(vm.state.value.messages.first { it.text == "two" }.pending)
    }

    @Test
    fun `an ambiguous socket failure does not resend words the resumed chat holds`() = runTest {
        val conn = FakeConnection()
        // Written but unanswered (RpcSocket.socketDown): Hermes may have it.
        conn.sendError = RpcSocketClosedException("socket closed: reply lost")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.send("hello")
        advanceUntilIdle()
        assertEquals(listOf(live to "hello"), conn.sendCalls)
        assertTrue(vm.state.value.messages.last().pending)

        conn.sendError = null
        conn.state.value = SocketState.Closed
        conn.resumeResult = app.conduit.android.data.Resumed(
            ids = ids,
            messages = listOf(ChatMessage(id = "srv-1", role = Role.User, text = "hello")),
            running = false,
        )
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals("the transcript has it: no second send", 1, conn.sendCalls.size)
        assertFalse(vm.state.value.messages.single { it.text == "hello" }.pending)
        assertEquals(1, vm.state.value.messages.count { it.text == "hello" })
    }

    @Test
    fun `a send certainly not written goes out once when the resumed chat lacks it`() = runTest {
        val conn = FakeConnection()
        // Refused before the frame was written (RpcSocket.call): safe to resend.
        conn.sendError = RpcSocketClosedException("socket closed before frame could be sent")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.send("hello")
        advanceUntilIdle()
        assertTrue(vm.state.value.messages.last().pending)

        conn.sendError = null
        conn.state.value = SocketState.Closed
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(listOf(live to "hello", live to "hello"), conn.sendCalls)
        assertFalse(vm.state.value.messages.last().pending)

        // And never again.
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(2, conn.sendCalls.size)
    }

    @Test
    fun `held sends survive a new view model for the same chat`() = runTest {
        val offline = FakeConnection()
        offline.state.value = SocketState.Closed
        val first = ChatViewModel(offline, ids)
        advanceUntilIdle()
        first.queue("later")

        // Leaving the chat clears the screen's VM; the held message stays app-wide.
        val conn = FakeConnection()
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        val reopened = ChatViewModel(conn, ids)
        advanceUntilIdle()

        val held = reopened.state.value.messages.single { it.text == "later" }
        assertTrue(held.pending)

        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(listOf(live to "later"), conn.queuedSendCalls)
        assertFalse(reopened.state.value.messages.single { it.text == "later" }.pending)
    }

    @Test
    fun `steer dropped by the socket is held and redelivered once`() = runTest {
        val conn = FakeConnection()
        conn.redirectError = RpcSocketClosedException("socket closed: reply lost")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.steer("guide")
        advanceUntilIdle()
        assertEquals(1, conn.redirectCalls.size)
        assertTrue(vm.state.value.messages.last().pending)

        conn.redirectError = null
        conn.state.value = SocketState.Closed
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(2, conn.redirectCalls.size)
        assertFalse(vm.state.value.messages.last().pending)
    }

    @Test
    fun `a rejected steer whose fallback send fails is held as a send`() = runTest {
        val conn = FakeConnection()
        conn.redirectOutcome = RedirectOutcome.Rejected
        conn.sendError = RpcSocketClosedException("socket is not open")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.steer("fallback", spoken = true)
        advanceUntilIdle()
        assertEquals(1, conn.redirectCalls.size)
        assertEquals(1, conn.sendCalls.size)
        assertTrue(vm.state.value.messages.last().pending)

        conn.sendError = null
        conn.state.value = SocketState.Closed
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        conn.state.value = SocketState.Open
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(2, conn.sendCalls.size)
        assertEquals(listOf(true, true), conn.sendSpoken)
        assertFalse(vm.state.value.messages.last().pending)
    }

    // --- Plan 3: the composer's reply chip and one action button ---

    @Test
    fun `the reply chip travels with the next message as an envelope`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.replyTo("the earlier reply\nline by line")
        assertEquals("Hermes", vm.replyReference.value?.authorName)
        assertEquals("the earlier reply line by line", vm.replyReference.value?.excerpt)

        vm.onComposerChange("thanks")
        vm.sendComposer()
        assertNull("the chip is spent by the send", vm.replyReference.value)
        assertEquals("", vm.composer.value)

        val outbound = ReplyQuoteEnvelope.outboundText(
            reply = "the earlier reply\nline by line",
            message = "thanks",
        )
        assertEquals(outbound, vm.state.value.messages.last().text)
        advanceUntilIdle()
        assertEquals(listOf(live to outbound), conn.sendCalls)

        // After a resume Hermes returns the stored envelope: the bubble parses
        // it back into the compact "Replying to" card (ChatQuote.swift:119).
        assertEquals("the earlier reply\nline by line", ReplyQuoteEnvelope.parse(outbound)?.quote)
        assertEquals("thanks", ReplyQuoteEnvelope.parse(outbound)?.message)
    }

    @Test
    fun `a queue carries the reply envelope too`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.replyTo("earlier")
        vm.queue("later")
        advanceUntilIdle()

        val outbound = ReplyQuoteEnvelope.outboundText(reply = "earlier", message = "later")
        assertEquals(listOf(live to outbound), conn.queuedSendCalls)
        assertNull(vm.replyReference.value)
    }

    @Test
    fun `a failed send puts the reply chip back with the words`() = runTest {
        val conn = FakeConnection()
        conn.sendError = RuntimeException("boom")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.replyTo("earlier")
        vm.send("hello")
        advanceUntilIdle()

        assertEquals("hello", vm.composer.value)
        assertEquals("earlier", vm.replyReference.value?.text)
    }

    @Test
    fun `a held send keeps the envelope and shows the chip back after resume`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        conn.state.value = SocketState.Closed
        vm.replyTo("earlier")
        vm.send("send me later")
        assertEquals("", vm.composer.value)

        val held = vm.state.value.messages.last()
        val outbound = ReplyQuoteEnvelope.outboundText(reply = "earlier", message = "send me later")
        assertEquals(outbound, held.text)
        assertTrue(held.pending)
        assertEquals("earlier", ReplyQuoteEnvelope.parse(held.text)?.quote)

        conn.state.value = SocketState.Open
        conn.resumeResult = app.conduit.android.data.Resumed(ids = ids, messages = emptyList(), running = false)
        conn.emitReconnected()
        advanceUntilIdle()

        assertEquals(listOf(live to outbound), conn.sendCalls)
        assertFalse(vm.state.value.messages.last().pending)
        assertEquals("send me later", ReplyQuoteEnvelope.parse(vm.state.value.messages.last().text)?.message)
    }

    @Test
    fun `the busy input mode comes from the gateway and drives the action`() = runTest {
        val conn = FakeConnection()
        conn.busyInputModeResult = app.conduit.android.data.BusyInputMode.Queue
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        assertEquals(app.conduit.android.data.BusyInputMode.Queue, vm.busyInputMode.value)
        assertEquals(
            app.conduit.android.data.ComposerAction.Queue,
            app.conduit.android.data.composerAction(hasText = true, busy = true, busyInputMode = vm.busyInputMode.value),
        )
        assertEquals(
            app.conduit.android.data.ComposerAction.Stop,
            app.conduit.android.data.composerAction(hasText = false, busy = true, busyInputMode = vm.busyInputMode.value),
        )
    }

    @Test
    fun `an unavailable busy mode read keeps interrupt`() = runTest {
        val conn = FakeConnection()
        conn.busyInputModeError = RuntimeException("unknown method: config.set")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        assertEquals(app.conduit.android.data.BusyInputMode.Interrupt, vm.busyInputMode.value)
    }

    @Test
    fun `the interrupt choice stops the running turn then sends`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids, initialBusy = true)
        advanceUntilIdle()

        vm.submitInMode("new turn", app.conduit.android.data.BusyInputMode.Interrupt)
        advanceUntilIdle()

        assertEquals(listOf(live), conn.interruptCalls)
        assertEquals(listOf(live to "new turn"), conn.sendCalls)
        assertEquals("new turn", vm.state.value.messages.last().text)
    }

    @Test
    fun `a side-question choice sends the message as its slash command`() = runTest {
        val conn = FakeConnection()
        conn.slashExecResult = SlashExecResult.Print("answer")
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.replyTo("earlier")
        vm.submitChoice("what about it?", app.conduit.android.data.ComposerSendChoice.Btw)
        advanceUntilIdle()

        val outbound = ReplyQuoteEnvelope.outboundText(reply = "earlier", message = "what about it?")
        assertEquals(listOf(live to "btw $outbound"), conn.slashExecCalls)
        assertNull(vm.replyReference.value)
        assertEquals(Role.System, vm.state.value.messages.last().role)
    }

    @Test
    fun `the action button offers the other modes and both side agents`() {
        assertEquals(
            listOf(
                app.conduit.android.data.ComposerSendChoice.Background,
                app.conduit.android.data.ComposerSendChoice.Btw,
            ),
            app.conduit.android.data.composerSendChoices(app.conduit.android.data.ComposerAction.Send),
        )
        assertEquals(
            listOf("Queue", "Interrupt", "Background", "Side question"),
            app.conduit.android.data
                .composerSendChoices(app.conduit.android.data.ComposerAction.Steer)
                .map { it.title },
        )
        assertTrue(
            app.conduit.android.data.composerSendChoices(
                app.conduit.android.data.ComposerAction.Steer,
                isSlashCommand = true,
            ).isEmpty(),
        )
    }

    @Test
    fun `a notification reply sends as typed and leaves the composer alone`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        vm.onComposerChange("typing")

        vm.sendNotificationReply("  hello there \n")
        advanceUntilIdle()

        assertEquals(listOf(live to "hello there"), conn.sendCalls)
        assertEquals("typing", vm.composer.value)
        assertEquals("hello there", vm.state.value.messages.last().text)
    }

    @Test
    fun `a notification reply during a turn queues as the next one`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids, initialBusy = true)
        advanceUntilIdle()

        vm.sendNotificationReply("next")
        advanceUntilIdle()

        assertEquals(listOf(live to "next"), conn.queuedSendCalls)
        assertTrue(conn.sendCalls.isEmpty())
    }

    @Test
    fun `a notification reply starting with a slash is sent, never run`() = runTest {
        val conn = FakeConnection()
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.sendNotificationReply("/stop")
        advanceUntilIdle()

        assertEquals(listOf(live to "/stop"), conn.sendCalls)
        assertTrue(conn.slashExecCalls.isEmpty())
    }

    @Test
    fun `a notification reply whose chat didn't open stays in the composer`() = runTest {
        val conn = FakeConnection()
        conn.resumeError = IllegalStateException("no chat")
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        vm.onComposerChange("typed")

        vm.sendNotificationReply("reply words")
        advanceUntilIdle()

        assertTrue(conn.sendCalls.isEmpty())
        assertEquals("reply words\n\ntyped", vm.composer.value)
    }

    @Test
    fun `words sent to a chat left before it opened wait in the outbox`() = runTest {
        val conn = FakeConnection().apply { resumeHandler = { _, _ -> awaitCancellation() } }
        val vm = ChatViewModel.forStored(conn, stored)
        vm.sendNotificationReply("hello there")
        advanceUntilIdle()
        assertTrue(HeldSends.all(stored).isEmpty())

        vm.viewModelScope.cancel()
        advanceUntilIdle()

        assertEquals(listOf("hello there"), HeldSends.all(stored).map { it.text })
        assertTrue(conn.sendCalls.isEmpty())
    }

    @Test
    fun `a notification reply with the socket down is held and keeps the composer`() = runTest {
        val conn = FakeConnection()
        conn.state.value = SocketState.Closed
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        vm.onComposerChange("typing")

        vm.sendNotificationReply("send when connected")
        advanceUntilIdle()

        assertEquals(listOf("send when connected"), HeldSends.all(stored).map { it.text })
        assertEquals("typing", vm.composer.value)
        assertTrue(conn.sendCalls.isEmpty())
    }

    // --- model picker (#5) and default bot display name (#7) ---

    private fun anthropicDefaults(reasoning: String = "medium") = ProfileModelDefaults(
        providers = listOf(
            ProviderInfo(
                name = "anthropic",
                displayName = "Anthropic",
                models = listOf(ModelInfo("claude-sonnet-4", "Claude Sonnet 4", true), ModelInfo("claude-opus-4", "Claude Opus 4", true)),
                isCurrent = true,
            ),
        ),
        model = "claude-sonnet-4",
        provider = "anthropic",
        reasoning = reasoning,
    )

    @Test
    fun `loads model catalog and switches active session model and reasoning without mutating profile or roster`() = runTest(dispatcher) {
        val conn = FakeConnection().apply {
            modelDefaultsResult = anthropicDefaults()
            botRosterResult = BotRosterSnapshot(listOf(BotProfile(name = "default", isDefault = true, displayName = "photon", model = "claude-sonnet-4")))
        }
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        assertEquals(Triple("claude-sonnet-4", "anthropic", "medium"), Triple(vm.modelState.value.model, vm.modelState.value.provider, vm.modelState.value.reasoning))

        var dismissed = false
        vm.selectModel("anthropic", "claude-opus-4", "high") { dismissed = true }
        advanceUntilIdle()

        assertTrue(dismissed)
        assertTrue(conn.setMainModelCalls.isEmpty())
        assertEquals(listOf(FakeConnection.SessionModelCall(live, "anthropic", "claude-opus-4", false)), conn.setSessionModelCalls)
        assertEquals(listOf(live to "high"), conn.setSessionReasoningCalls)
        assertEquals("claude-opus-4", vm.modelState.value.model)
        assertEquals("high", vm.modelState.value.reasoning)
        assertEquals("claude-sonnet-4", vm.botRoster.value.single().model)
    }

    @Test
    fun `model switch confirmation prompts, retries with confirmed true, and stops looping on repeated refusal`() = runTest(dispatcher) {
        val conn = FakeConnection().apply { modelDefaultsResult = anthropicDefaults() }
        conn.setSessionModelHandler = { _, _, model, confirmed ->
            if (!confirmed) ModelSwitchOutcome(model, confirmRequired = true, confirmMessage = "Opus costs more. Continue?")
            else ModelSwitchOutcome(model)
        }
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        var dismissed = false
        vm.selectModel("anthropic", "claude-opus-4") { dismissed = true }
        advanceUntilIdle()
        assertFalse(dismissed)
        assertEquals("claude-sonnet-4", vm.modelState.value.model)
        assertEquals("Opus costs more. Continue?", vm.modelState.value.confirmPrompt?.message)

        vm.confirmPendingModel { dismissed = true }
        advanceUntilIdle()
        assertTrue(dismissed)
        assertNull(vm.modelState.value.confirmPrompt)
        assertEquals("claude-opus-4", vm.modelState.value.model)
        assertEquals(listOf(false, true), conn.setSessionModelCalls.map { it.confirmed })

        // A gateway that still asks on a confirmed retry surfaces an error instead of looping.
        conn.setSessionModelHandler = { _, _, model, _ -> ModelSwitchOutcome(model, confirmRequired = true, confirmMessage = "Token expired.") }
        vm.selectModel("anthropic", "claude-sonnet-4")
        advanceUntilIdle()
        vm.confirmPendingModel()
        advanceUntilIdle()
        assertNull(vm.modelState.value.confirmPrompt)
        assertEquals("Token expired.", vm.modelState.value.error)
    }

    @Test
    fun `deferred switch stays open, ignores mid-turn usage ticks, and clears when turn ends`() = runTest(dispatcher) {
        val conn = FakeConnection().apply {
            modelDefaultsResult = anthropicDefaults()
            setSessionModelResult = ModelSwitchOutcome("claude-opus-4", deferred = true)
        }
        val vm = ChatViewModel(conn, ids, initialBusy = true)
        advanceUntilIdle()

        var dismissed = false
        vm.selectModel("anthropic", "claude-opus-4") { dismissed = true }
        advanceUntilIdle()
        assertFalse(dismissed)
        assertEquals("Switches to claude-opus-4 when this reply finishes.", vm.modelState.value.deferredNote)

        conn.emitEvent(StreamEvent.SessionRuntime(live, model = "claude-sonnet-4", fromUsage = true))
        advanceUntilIdle()
        assertEquals("claude-opus-4", vm.modelState.value.model)

        conn.emitEvent(StreamEvent.Running(live, running = false))
        advanceUntilIdle()
        assertNull(vm.modelState.value.deferredNote)

        // Error also clears deferredNote, and usage ticks for the same unlisted model keep its provider.
        conn.setSessionModelResult = ModelSwitchOutcome("custom/unlisted", deferred = true)
        vm.selectModel("anthropic", "custom/unlisted")
        advanceUntilIdle()
        assertNotNull(vm.modelState.value.deferredNote)
        conn.emitEvent(StreamEvent.Error(live, "failed"))
        advanceUntilIdle()
        assertNull(vm.modelState.value.deferredNote)
        conn.emitEvent(StreamEvent.SessionRuntime(live, model = "custom/unlisted", fromUsage = true))
        advanceUntilIdle()
        assertEquals("anthropic", vm.modelState.value.provider)
    }

    @Test
    fun `selectReasoning updates session reasoning only, and preserves switched model if reasoning fails`() = runTest(dispatcher) {
        val conn = FakeConnection().apply { modelDefaultsResult = anthropicDefaults(reasoning = "low") }
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        vm.selectReasoning("xhigh")
        advanceUntilIdle()
        assertTrue(conn.setMainModelCalls.isEmpty())
        assertTrue(conn.setSessionModelCalls.isEmpty())
        assertEquals(listOf(live to "xhigh"), conn.setSessionReasoningCalls)
        assertEquals("xhigh", vm.modelState.value.reasoning)

        // If model switch succeeds and reasoning subsequently fails, keep the switched model in state.
        conn.setSessionReasoningError = IllegalStateException("reasoning unsupported")
        vm.selectModel("anthropic", "claude-opus-4", "high")
        advanceUntilIdle()
        assertEquals("claude-opus-4", vm.modelState.value.model)
        assertEquals("xhigh", vm.modelState.value.reasoning)
        assertNotNull(vm.modelState.value.error)
    }

    private val sonnet = ModelQuickPick("anthropic", "claude-sonnet-4")
    private val opus = ModelQuickPick("anthropic", "claude-opus-4")

    @Test
    fun `accepted model switches emit ModelSwitched, refusals and reasoning changes do not`() = runTest(dispatcher) {
        val conn = FakeConnection().apply { modelDefaultsResult = anthropicDefaults() }
        val events = mutableListOf<ChatNotificationEvent>()
        val vm = ChatViewModel(conn, ids, onNotificationEvent = { events += it }, dashboardIdProvider = { "dash" })
        advanceUntilIdle()

        vm.selectReasoning("high")
        advanceUntilIdle()
        conn.setSessionModelError = IllegalStateException("no such model")
        vm.selectModel("anthropic", "claude-opus-4")
        advanceUntilIdle()
        conn.setSessionModelError = null
        conn.setSessionModelHandler = { _, _, model, confirmed -> ModelSwitchOutcome(model, confirmRequired = !confirmed) }
        vm.selectModel("anthropic", "claude-opus-4")
        advanceUntilIdle()
        assertTrue(events.isEmpty())

        // Confirmed.
        vm.confirmPendingModel()
        advanceUntilIdle()
        assertEquals(listOf(ChatNotificationEvent.ModelSwitched("dash", to = opus, from = sonnet)), events.toList())

        // Applied, with the session reporting the new model before the answer arrives.
        events.clear()
        conn.setSessionModelHandler = { _, _, model, _ ->
            conn.emitEvent(StreamEvent.SessionRuntime(live, model = model))
            kotlinx.coroutines.delay(1)
            ModelSwitchOutcome(model)
        }
        vm.selectModel("anthropic", "claude-sonnet-4")
        advanceUntilIdle()
        assertEquals(listOf(ChatNotificationEvent.ModelSwitched("dash", to = sonnet, from = opus)), events.toList())

        // A typed alias is saved under the id Hermes resolved it to.
        events.clear()
        conn.setSessionModelHandler = { _, _, _, _ -> ModelSwitchOutcome("claude-opus-4") }
        vm.selectModel("anthropic", "opus")
        advanceUntilIdle()
        assertEquals(listOf(ChatNotificationEvent.ModelSwitched("dash", to = opus, from = sonnet)), events.toList())
        conn.setSessionModelHandler = null
        vm.selectModel("anthropic", "claude-sonnet-4")
        advanceUntilIdle()

        // Deferred until the reply finishes.
        events.clear()
        conn.setSessionModelHandler = { _, _, model, _ -> ModelSwitchOutcome(model, deferred = true) }
        vm.selectModel("anthropic", "claude-opus-4")
        advanceUntilIdle()
        assertEquals(listOf(ChatNotificationEvent.ModelSwitched("dash", to = opus, from = sonnet)), events.toList())
    }

    @Test
    fun `a pick queued before the session exists emits ModelSwitched once applied, for the dashboard it was made on`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val conn = FakeConnection().apply {
            createSessionGate = gate
            createSessionResult = ChatIds(live = "live-fresh", stored = "stored-fresh")
            modelDefaultsResult = anthropicDefaults()
        }
        val events = mutableListOf<ChatNotificationEvent>()
        var dashboard = "dash-1"
        val vm = ChatViewModel.forNew(conn, onNotificationEvent = { events += it }, dashboardIdProvider = { dashboard })
        runCurrent()
        vm.selectModel("anthropic", "claude-opus-4")
        runCurrent()
        assertTrue(events.isEmpty())

        dashboard = "dash-2"
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(ChatNotificationEvent.ModelSwitched("dash-1", to = opus, from = sonnet)), events.toList())
    }

    @Test
    fun `opening a chat with its own session model shows it over the profile default`() = runTest(dispatcher) {
        val conn = FakeConnection().apply {
            modelDefaultsResult = ProfileModelDefaults(
                providers = listOf(ProviderInfo("openai", listOf(ModelInfo("gpt-5", null, true)), isCurrent = true), ProviderInfo("anthropic", listOf(ModelInfo("claude-opus-4", null, true)))),
                model = "gpt-5", provider = "openai", reasoning = "low",
            )
            resumeResult = app.conduit.android.data.Resumed(ids, emptyList(), running = false, model = "claude-opus-4", provider = "anthropic", reasoningEffort = "high")
        }
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()
        assertEquals(Triple("claude-opus-4", "anthropic", "high"), Triple(vm.modelState.value.model, vm.modelState.value.provider, vm.modelState.value.reasoning))

        vm.loadModelCatalog(force = true)
        advanceUntilIdle()
        assertEquals(Triple("claude-opus-4", "anthropic", "high"), Triple(vm.modelState.value.model, vm.modelState.value.provider, vm.modelState.value.reasoning))
    }

    @Test
    fun `brand-new chat queues model and reasoning pick, retries on reconnect, and reverts on confirmRequired`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val conn = FakeConnection().apply {
            createSessionGate = gate
            createSessionResult = ChatIds(live = "live-fresh", stored = "stored-fresh")
            modelDefaultsResult = anthropicDefaults()
            setSessionReasoningError = RpcSocketClosedException("socket down")
        }
        val vm = ChatViewModel.forNew(conn)
        runCurrent()

        vm.selectModel("anthropic", "claude-opus-4", "high")
        runCurrent()
        assertTrue(conn.setMainModelCalls.isEmpty() && conn.setSessionModelCalls.isEmpty() && conn.setSessionReasoningCalls.isEmpty())

        // Model succeeds; reasoning hits socket-down -> saving clears and reconnect retries reasoning only.
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.modelState.value.saving)
        assertEquals(1, conn.setSessionModelCalls.size)

        conn.setSessionReasoningError = null
        conn.emitReconnected()
        advanceUntilIdle()
        assertEquals(1, conn.setSessionModelCalls.size)
        assertEquals(2, conn.setSessionReasoningCalls.size)
        assertEquals("high", vm.modelState.value.reasoning)

        // Queued pick returning confirm_required reverts model and reasoning until confirmed.
        val gate2 = CompletableDeferred<Unit>()
        val conn2 = FakeConnection().apply {
            createSessionGate = gate2
            createSessionResult = ChatIds(live = "live-2", stored = "stored-2")
            modelDefaultsResult = anthropicDefaults()
            setSessionModelResult = ModelSwitchOutcome("claude-opus-4", confirmRequired = true, confirmMessage = "Confirm?")
        }
        val vm2 = ChatViewModel.forNew(conn2)
        runCurrent()
        vm2.selectModel("anthropic", "claude-opus-4", "high")
        runCurrent()
        gate2.complete(Unit)
        advanceUntilIdle()
        assertEquals(Triple("claude-sonnet-4", "anthropic", "medium"), Triple(vm2.modelState.value.model, vm2.modelState.value.provider, vm2.modelState.value.reasoning))
        assertEquals("Confirm?", vm2.modelState.value.confirmPrompt?.message)
        vm2.dismissModelConfirm()
        conn2.emitEvent(StreamEvent.SessionRuntime("live-2", reasoningEffort = "low"))
        advanceUntilIdle()
        assertEquals("low", vm2.modelState.value.reasoning)
    }

    @Test
    fun `resolvedAgentName and replyTo use custom default bot name photon`() = runTest {
        val conn = FakeConnection()
        conn.botRosterResult = BotRosterSnapshot(
            bots = listOf(BotProfile(name = "default", isDefault = true, displayName = "photon")),
        )

        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        assertEquals("photon", vm.resolvedAgentName())
        vm.replyTo("Here is your summary.")
        assertEquals("photon", vm.replyReference.value?.authorName)
    }

    @Test
    fun `modelProvidersIncludingCurrent adds missing provider or seeds empty provider models`() {
        val added = modelProvidersIncludingCurrent(emptyList(), model = "gpt-5", provider = "openai")
        assertEquals(1, added.size)
        assertEquals("openai", added.single().name)
        assertEquals(listOf("gpt-5"), added.single().models.map { it.id })

        val seeded = modelProvidersIncludingCurrent(
            listOf(ProviderInfo(name = "anthropic", models = emptyList())),
            model = "claude-sonnet-4",
            provider = "anthropic",
        )
        assertEquals(listOf("claude-sonnet-4"), seeded.single().models.map { it.id })
    }

    @Test
    fun `broadcast notice with empty sessionId applies only to on-screen chat`() = runTest {
        val dir = Files.createTempDirectory("chat-vm-notice-test").toFile()
        try {
            val cache = ChatCache(dir)
            val dashboard = "https://dash.example"
            val conn = FakeConnection()
            val backStack = ChatViewModel(
                conn,
                ChatIds(live = "live-back", stored = "stored-back"),
                ioDispatcher = dispatcher,
                cache = cache,
                cacheDashboard = dashboard,
                cacheProfile = "default",
            )
            val foreground = ChatViewModel(
                conn,
                ChatIds(live = "live-front", stored = "stored-front"),
                ioDispatcher = dispatcher,
                cache = cache,
                cacheDashboard = dashboard,
                cacheProfile = "default",
            )
            advanceUntilIdle()

            backStack.setOnScreen(false)
            foreground.setOnScreen(true)

            val broadcast = HermesNotice(key = "k.broadcast", id = null, text = "Server notice", level = NoticeLevel.Info, detail = null)
            conn.events.emit(StreamEvent.Notice(sessionId = "", notice = broadcast))
            advanceUntilIdle()

            assertTrue(backStack.state.value.messages.isEmpty())
            assertEquals(listOf("Server notice"), foreground.state.value.messages.map { it.text })
            assertEquals(listOf("stored-front"), cache.localNotes.load(dashboard).map { it.sessionId })

            // Session-targeted notices still reach an off-screen chat in the back stack.
            val targeted = HermesNotice(key = "k.back", id = null, text = "Back chat notice", level = NoticeLevel.Warn, detail = null)
            conn.events.emit(StreamEvent.Notice(sessionId = "stored-back", notice = targeted))
            advanceUntilIdle()

            assertEquals(listOf("Back chat notice"), backStack.state.value.messages.map { it.text })
            assertEquals(setOf("stored-front", "stored-back"), cache.localNotes.load(dashboard).map { it.sessionId }.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `answering approval, finishing clarify, and archiving chat emit notification events`() = runTest {
        val conn = FakeConnection()
        val events = mutableListOf<ChatNotificationEvent>()

        val vm = ChatViewModel(
            connection = conn,
            ids = ids,
            ioDispatcher = dispatcher,
            onNotificationEvent = { events += it },
        )
        advanceUntilIdle()

        // 1. Approval arrives: failed answer does NOT emit, successful answer DOES emit with requestId.
        val approval = Approval(sessionId = live, requestId = "req-42", command = "echo hi", description = "Greet")
        conn.events.emit(StreamEvent.ApprovalRequest(sessionId = live, approval = approval))
        advanceUntilIdle()

        conn.approvalError = RpcSocketClosedException("offline")
        vm.answerApproval("once")
        advanceUntilIdle()
        assertTrue(events.isEmpty())

        conn.approvalError = null
        vm.answerApproval("once")
        advanceUntilIdle()
        val settledApproval = events.single() as ChatNotificationEvent.ApprovalSettled
        assertEquals("req-42", settledApproval.requestId)
        assertFalse(settledApproval.passiveResume)
        assertTrue(stored in settledApproval.sessionIds)

        // 2. Multi-question clarify only settles once remaining is empty.
        val clarify = app.conduit.android.proto.ClarifyActivity(
            requestId = "cl-9",
            questions = listOf(
                app.conduit.android.proto.ClarifyQuestion(id = "q1", text = "First?"),
                app.conduit.android.proto.ClarifyQuestion(id = "q2", text = "Second?"),
            ),
        )
        conn.events.emit(StreamEvent.ClarifyRequest(sessionId = live, activity = clarify))
        advanceUntilIdle()

        conn.clarifyOutcome = app.conduit.android.proto.ClarifyOutcome.Accepted(remaining = listOf("q2"))
        vm.answerClarify("cl-9", "q1", "A")
        advanceUntilIdle()
        assertEquals(1, events.size)

        conn.clarifyOutcome = app.conduit.android.proto.ClarifyOutcome.Accepted(remaining = emptyList())
        vm.answerClarify("cl-9", "q2", "B")
        advanceUntilIdle()
        val settledClarify = events.last() as ChatNotificationEvent.ClarifySettled
        assertEquals("cl-9", settledClarify.requestId)

        // 3. Multi-question form submit must NOT settle after Q1 when Q2 is still Submitting (and fails).
        val formClarify = app.conduit.android.proto.ClarifyActivity(
            requestId = "cl-form",
            questions = listOf(
                app.conduit.android.proto.ClarifyQuestion(id = "f1", text = "One?"),
                app.conduit.android.proto.ClarifyQuestion(id = "f2", text = "Two?"),
            ),
        )
        conn.events.emit(StreamEvent.ClarifyRequest(sessionId = live, activity = formClarify))
        advanceUntilIdle()
        conn.clarifyOutcome = app.conduit.android.proto.ClarifyOutcome.Accepted(remaining = listOf("f2"))
        conn.clarifyErrors += listOf(null, RpcSocketClosedException("dropped"))
        val eventsBeforeForm = events.size
        vm.submitClarifyForm("cl-form", mapOf("f1" to "yes", "f2" to "no"))
        advanceUntilIdle()
        assertEquals(eventsBeforeForm, events.size)

        // 4. Archiving chat emits ChatRemoved.
        vm.archive()
        advanceUntilIdle()
        val removed = events.last() as ChatNotificationEvent.ChatRemoved
        assertTrue(stored in removed.sessionIds)
    }

    @Test
    fun `diagnostics tracks live host running and host event age for the active chat`() = runTest {
        val conn = FakeConnection()
        conn.resumeRunning = false
        val vm = ChatViewModel.forStored(conn, stored)
        advanceUntilIdle()

        assertEquals(false, DiagLog.chatStatus.value.hostRunning)
        assertNull(DiagLog.chatStatus.value.lastHostEventAt)

        // An event for another chat does not touch this chat's diagnostics read-outs.
        conn.events.emit(StreamEvent.Running(sessionId = "other-chat", running = true))
        advanceUntilIdle()
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)
        assertNull(DiagLog.chatStatus.value.lastHostEventAt)

        // Live turn events update hostRunning and lastHostEventAt without flooding the ring.
        val liveId = vm.ids.live!!
        conn.events.emit(StreamEvent.MessageStart(sessionId = liveId, turnId = "t1"))
        conn.events.emit(StreamEvent.MessageDelta(sessionId = liveId, text = "hello", turnId = "t1"))
        conn.events.emit(StreamEvent.MessageDelta(sessionId = liveId, text = " world", turnId = "t1"))
        advanceUntilIdle()
        assertEquals(true, DiagLog.chatStatus.value.hostRunning)
        assertNotNull(DiagLog.chatStatus.value.lastHostEventAt)
        assertEquals(2, DiagLog.entries.value.count { it.tag == "turn" })

        conn.events.emit(StreamEvent.MessageComplete(sessionId = liveId, messageId = "m1", content = "hello world"))
        advanceUntilIdle()
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)

        conn.events.emit(StreamEvent.Busy(sessionId = liveId, busy = true))
        advanceUntilIdle()
        assertEquals(true, DiagLog.chatStatus.value.hostRunning)

        conn.events.emit(StreamEvent.Busy(sessionId = liveId, busy = false))
        advanceUntilIdle()
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)

        conn.events.emit(StreamEvent.Running(sessionId = liveId, running = true))
        advanceUntilIdle()
        assertEquals(true, DiagLog.chatStatus.value.hostRunning)

        conn.events.emit(StreamEvent.Interrupted(sessionId = liveId))
        advanceUntilIdle()
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)

        // Mid-reply ToolStart/MessageDelta without MessageStart also marks hostRunning = true.
        conn.events.emit(StreamEvent.ToolStart(sessionId = liveId, name = "bash", input = null, toolId = "tool-1"))
        advanceUntilIdle()
        assertEquals(true, DiagLog.chatStatus.value.hostRunning)

        // Opening a second chat claims ownership; background events on the first must not clobber it.
        vm.setOnScreen(false)
        val second = ChatViewModel.forNew(conn)
        advanceUntilIdle()
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)
        assertNull(DiagLog.chatStatus.value.lastHostEventAt)

        conn.events.emit(StreamEvent.MessageComplete(sessionId = liveId, messageId = "m2", content = "done"))
        advanceUntilIdle()
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)
        assertNull(DiagLog.chatStatus.value.lastHostEventAt)

        // Returning to the first chat restores its own up-to-date read-outs.
        second.setOnScreen(false)
        vm.setOnScreen(true)
        assertEquals(false, DiagLog.chatStatus.value.hostRunning)
        assertNotNull(DiagLog.chatStatus.value.lastHostEventAt)
    }

    @Test
    fun `still-running Inbox session guard rechecks inbox before blocking or sending`() = runTest(dispatcher) {
        val conn = FakeConnection()
        val runningItem = HermesInboxItem(
            sessionId = stored,
            jobId = "job-1",
            jobName = "Nightly",
            deliveredAtSeconds = 1_765_000_000.0,
            preview = "Working...",
            unread = true,
            running = true,
        )
        conn.inboxListResult = HermesInboxListResponse(listOf(runningItem), unreadCount = 1)
        val storeScope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob())
        try {
            val inboxStore = HermesInboxStore(
                connection = conn,
                scope = storeScope,
                dashboardScope = { "dash-1" },
                activeProfile = { "default" },
                isForeground = { false },
            )
            inboxStore.refresh()
            val callsBeforeSend = conn.inboxListCalls.size

            val vm = ChatViewModel(conn, ids, hermesInboxStore = inboxStore)
            vm.onComposerChange("Follow up")
            vm.send("Follow up")
            advanceUntilIdle()

            // Re-checked inbox.list, saw still running: blocked send and kept composer draft.
            assertEquals(callsBeforeSend + 1, conn.inboxListCalls.size)
            assertTrue(conn.sendCalls.isEmpty())
            assertEquals("Follow up", vm.composer.value)
            assertEquals(
                "This scheduled run is still in progress. You can reply once it finishes.",
                vm.state.value.error,
            )

            // Once the server reports running = false on the re-check, send proceeds normally.
            conn.inboxListResult = HermesInboxListResponse(listOf(runningItem.copy(running = false)), unreadCount = 1)
            vm.send("Follow up")
            advanceUntilIdle()

            assertEquals(callsBeforeSend + 2, conn.inboxListCalls.size)
            assertEquals(listOf(live to "Follow up"), conn.sendCalls)
            assertEquals("", vm.composer.value)

            // The Send tap's trace names the check, and what it came to.
            conn.inboxListResult = HermesInboxListResponse(listOf(runningItem), unreadCount = 1)
            inboxStore.refresh()
            vm.onComposerChange("One more")
            vm.sendComposer()
            advanceUntilIdle()
            assertEquals("Not sent: the scheduled run isn't over", DiagTraces.send.timeline!!.steps.last().label)
            conn.inboxListResult = HermesInboxListResponse(listOf(runningItem.copy(running = false)), unreadCount = 1)
            vm.sendComposer()
            advanceUntilIdle()
            assertEquals(
                listOf("Send tapped: text", "Asks whether the scheduled run is over", "Hermes took it"),
                DiagTraces.send.timeline!!.steps.map { it.label.substringBefore(" (") },
            )
        } finally {
            storeScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test
    fun `still-running Inbox guard covers queue, suppresses duplicate taps, and cancels on draft edit`() = runTest(dispatcher) {
        val conn = FakeConnection()
        val runningItem = HermesInboxItem(
            sessionId = stored,
            jobId = "job-1",
            jobName = "Nightly",
            deliveredAtSeconds = 1_765_000_000.0,
            preview = "Working...",
            unread = true,
            running = true,
        )
        conn.inboxListResult = HermesInboxListResponse(listOf(runningItem), unreadCount = 1)
        val storeScope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob())
        try {
            val inboxStore = HermesInboxStore(
                connection = conn,
                scope = storeScope,
                dashboardScope = { "dash-1" },
                activeProfile = { "default" },
                isForeground = { false },
            )
            inboxStore.refresh()
            val vm = ChatViewModel(conn, ids, hermesInboxStore = inboxStore)

            // Queue also checks inbox.list and blocks while still running.
            vm.onComposerChange("Queued follow up")
            vm.queue("Queued follow up")
            advanceUntilIdle()
            assertTrue(conn.queuedSendCalls.isEmpty())
            assertEquals("Queued follow up", vm.composer.value)

            // Editing the composer while inbox.list is suspended cancels the stale send.
            val gate = kotlinx.coroutines.CompletableDeferred<HermesInboxListResponse>()
            conn.inboxListHandler = { gate.await() }
            vm.send("Old draft")
            // Duplicate tap while check is active is suppressed.
            vm.send("Old draft")
            vm.onComposerChange("Edited draft")
            gate.complete(HermesInboxListResponse(listOf(runningItem.copy(running = false)), unreadCount = 1))
            advanceUntilIdle()
            assertTrue(conn.sendCalls.isEmpty())
            assertEquals("Edited draft", vm.composer.value)
        } finally {
            storeScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test
    fun `forStored and forNew seed bot roster mentions and model from ChatCache before socket opens`() = runTest(dispatcher) {
        val root = Files.createTempDirectory("chat-bot-seed-test").toFile()
        try {
            val cache = ChatCache(root)
            cache.saveBots(
                "https://dash.example",
                BotRosterParse.roster(Json.parseToJsonElement("""{"profiles":[{"name":"mira","display_name":"Mira","ui_meta":{"hermes-bots":{"title":"Mira AI"}},"model":"claude-sonnet-4","provider":"anthropic"},{"name":"atlas","display_name":"Atlas"}]}"""))!!,
            )
            val conn = FakeConnection().apply {
                saved = Credentials("https://dash.example", AuthMode.Token("t"), "default")
                state.value = SocketState.Connecting
                botRosterError = RpcSocketClosedException("closed")
            }

            val storedVm = ChatViewModel.forStored(conn, stored, cache = cache, profile = "mira")
            val newVm = ChatViewModel.forNew(conn, profile = "mira", cache = cache)
            for (vm in listOf(storedVm, newVm)) {
                assertEquals(listOf("mira", "atlas"), vm.botRoster.value.map { it.name })
                assertEquals("claude-sonnet-4", vm.modelState.value.model)
                assertEquals("anthropic", vm.modelState.value.provider)
            }
            assertEquals("Mira AI", storedVm.resolvedAgentName())
            storedVm.onComposerChange("@at")
            assertEquals(listOf("atlas"), storedVm.mentionSuggestions.value.map { it.tag })

            // Reconnecting refreshes both live roster and live model catalog despite cached seeds.
            conn.botRosterError = null
            conn.botRosterResult = BotRosterParse.roster(Json.parseToJsonElement("""{"profiles":[{"name":"mira","display_name":"Mira Live"}]}"""))!!
            conn.modelDefaultsResult = ProfileModelDefaults(
                providers = listOf(ProviderInfo(name = "openai", displayName = "OpenAI", models = listOf(ModelInfo("gpt-5", "GPT-5", reasoningCapable = true)), isCurrent = true)),
                model = "gpt-5",
                provider = "openai",
                reasoning = "medium",
            )
            conn.state.value = SocketState.Open
            conn.emitReconnected()
            advanceUntilIdle()
            assertEquals("Mira Live", storedVm.botRoster.value.single().displayName)
            assertTrue(storedVm.modelState.value.providers.any { it.name == "openai" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `onReconnected launches loadBusyInputMode concurrently without blocking roster refresh`() = runTest(dispatcher) {
        val busyGate = CompletableDeferred<BusyInputMode>()
        val rosterCalled = CompletableDeferred<Unit>()
        val base = FakeConnection().apply { saved = Credentials("https://dash.example", AuthMode.Token("t"), "default"); state.value = SocketState.Open }
        val conn = object : ConduitConnection by base {
            override suspend fun busyInputMode(): BusyInputMode = busyGate.await()
            override suspend fun botRoster(): BotRosterSnapshot? { rosterCalled.complete(Unit); return null }
        }
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()
        base.emitReconnected()
        advanceUntilIdle()
        assertTrue(rosterCalled.isCompleted)
        busyGate.complete(BusyInputMode.Steer)
        advanceUntilIdle()
        assertEquals(BusyInputMode.Steer, vm.busyInputMode.value)
    }

    @Test
    fun `stream event for replacement live id with same durable id is adopted and applied`() = runTest(dispatcher) {
        val base = FakeConnection().apply {
            saved = Credentials("https://dash.example", AuthMode.Token("t"), "default")
            state.value = SocketState.Open
        }
        val conn = object : ConduitConnection by base {
            override fun durableIdFor(id: String): String? =
                if (id == "live-replacement") ids.stored else null
        }
        val vm = ChatViewModel(conn, ids)
        advanceUntilIdle()

        base.events.emit(
            StreamEvent.MessageComplete(sessionId = "live-replacement", messageId = "m-recovered", content = "recovered reply"),
        )
        advanceUntilIdle()

        assertTrue(vm.trackedSessionIds().contains("live-replacement"))
        assertTrue(vm.state.value.messages.any { it.text == "recovered reply" })
    }
}
