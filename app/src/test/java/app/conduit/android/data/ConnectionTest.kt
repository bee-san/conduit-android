package app.conduit.android.data

import app.conduit.android.launch.AgentWidgetPrompt
import app.conduit.android.launch.AgentWidgetRefresh
import app.conduit.android.net.AuthError
import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.RpcError
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.SocketState
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ApprovalRespondOutcome
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.ClarifyOutcome
import app.conduit.android.proto.ConnectionAnswer
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.Parse
import app.conduit.android.proto.ReactionTarget
import app.conduit.android.proto.RedirectOutcome
import app.conduit.android.proto.StreamEvent
import app.conduit.android.push.DashboardRequest
import app.conduit.android.push.DirectHostPushWatcher
import app.conduit.android.push.DirectPollMemory
import app.conduit.android.push.InMemoryPushStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ConnectionTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var scope: CoroutineScope
    private lateinit var store: InMemoryCredentialStore
    private val connections = mutableListOf<Connection>()
    private val fakeServers = mutableListOf<FakeServer>()

    private val recordedRequests = CopyOnWriteArrayList<String>() // method names

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient()
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        store = InMemoryCredentialStore()
    }

    @After
    fun tearDown() {
        connections.forEach { runCatching { it.signOut() } }
        fakeServers.forEach { it.closeServerSocketIfOpen() }
        scope.cancel()
        runCatching { server.shutdown() }
        runCatching {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    // --- fake server ---

    inner class FakeServer(
        private val respond: (JsonObject) -> String? = { null },
    ) : WebSocketListener() {
        val rawFrames = CopyOnWriteArrayList<String>()
        val jsonFrames = CopyOnWriteArrayList<JsonObject>()
        val frameSignal = Channel<String>(Channel.UNLIMITED)

        @Volatile var socket: WebSocket? = null
        private val opened = CompletableDeferred<WebSocket>()

        init { fakeServers += this }

        /** Waits until MockWebServer's server-side `onOpen` has run on its own thread. */
        suspend fun awaitSocket(timeoutMs: Long = 5_000): WebSocket =
            withTimeout(timeoutMs) { opened.await() }

        /** Waits for the server-side socket to open, then closes it deterministically. */
        suspend fun closeServerSocket() {
            val ws = awaitSocket()
            runCatching { ws.close(1000, null) }
        }

        /** Non-blocking cleanup for `@After` when a test may never have connected. */
        fun closeServerSocketIfOpen() {
            runCatching { socket?.close(1000, null) }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            opened.complete(webSocket)
            webSocket.send(GATEWAY_READY)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            rawFrames += text
            val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (obj != null) {
                jsonFrames += obj
                obj["method"]?.jsonPrimitive?.contentOrNull?.let { recordedRequests += it }
            }
            frameSignal.trySend(text)
            if (obj != null) respond(obj)?.let { webSocket.send(it) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {}
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}

        // Answer a client close (a compression's own socket ends that way) so
        // the server's shutdown doesn't wait out the close handshake.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            runCatching { webSocket.close(1000, null) }
        }
    }

    private fun autoRespond(result: String = "{}"): (JsonObject) -> String? = { frame ->
        val id = frame["id"]
        if (id == null || frame["method"] == null) null
        else """{"jsonrpc":"2.0","id":$id,"result":$result}"""
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun tokenCreds(mode: AuthMode? = AuthMode.Token("abc")) =
        Credentials(baseUrl = baseUrl(), mode = mode, profile = "default")

    private fun connection(
        delays: (Int) -> Long = { 10 },
        quietReturnWindowMs: Long = 10_000,
        installationId: String = "",
        sessionListTimeoutMs: Long = 30_000,
    ): Connection =
        Connection(
            store, client, scope, delays,
            quietReturnWindowMs = quietReturnWindowMs,
            sessionListTimeoutMs = sessionListTimeoutMs,
            installationId = installationId,
            deviceName = "Pixel 8",
            appVersion = "0.1.0",
        ).also { connections += it }

    private fun enqueueWs(listener: WebSocketListener) {
        server.enqueue(MockResponse().withWebSocketUpgrade(listener))
    }

    /**
     * Answers each request by its path — a websocket upgrade for `/api/ws`,
     * JSON for REST — so the capability report that goes out beside a connect
     * doesn't race the upgrade for a queued response.
     */
    private fun answerByPath(listener: WebSocketListener) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.startsWith("/api/ws") == true) MockResponse().withWebSocketUpgrade(listener)
                else MockResponse().setBody("""{"ok":true,"features":[]}""")
        }
    }

    private fun methods(): List<String> = recordedRequests.toList()

    // --- sign in ---

    @Test
    fun `sign in token mode ends open and saves credentials`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()

        val creds = tokenCreds()
        conn.signIn(creds)

        assertEquals(SocketState.Open, conn.state.value)
        assertEquals(creds, store.load())
        assertNull(conn.lastError.value)
    }

    @Test
    fun `loopback null mode scrapes token fresh and connects`() = runBlocking {
        // GET / returns HTML embedding token; then ws upgrade
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""<html><script>window.__HERMES_SESSION_TOKEN__="scraped";</script></html>"""),
        )
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()

        val creds = Credentials(baseUrl = baseUrl(), mode = null, profile = "default")
        conn.signIn(creds)

        assertEquals(SocketState.Open, conn.state.value)
        // null mode persisted; rescraped each connect
        assertEquals(creds, store.load())
    }

    @Test
    fun `cookie session sign-in persists rotated cookies from the initial ticket mint`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/ws-ticket") ->
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Set-Cookie", "session=rotated; Path=/")
                            .setBody("""{"ticket":"T"}""")
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val conn = connection()
        val creds = Credentials(
            baseUrl = baseUrl(),
            mode = AuthMode.CookieSession("session=old; theme=dark"),
            profile = "default",
        )

        conn.signIn(creds)

        assertEquals(SocketState.Open, conn.state.value)
        assertEquals(AuthMode.CookieSession("session=rotated; theme=dark"), store.load()?.mode)
        assertEquals(store.load(), conn.savedCredentials())
        val ticketReq = server.takeRequest()
        assertEquals("/api/auth/ws-ticket", ticketReq.path)
        assertEquals("session=old; theme=dark", ticketReq.getHeader("Cookie"))
    }

    @Test
    fun `cookie session rotation on reconnect is persisted`() = runBlocking {
        val first = FakeServer(respond = autoRespond())
        val second = FakeServer(respond = autoRespond())
        var ticketCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/ws-ticket") -> {
                        ticketCalls++
                        val response = MockResponse().setBody("""{"ticket":"T$ticketCalls"}""")
                        if (ticketCalls > 1) {
                            response.addHeader("Set-Cookie", "session=reconnect-rotated; Path=/")
                        }
                        response
                    }
                    path.startsWith("/api/ws") ->
                        MockResponse().withWebSocketUpgrade(if (ticketCalls > 1) second else first)
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl(), AuthMode.CookieSession("session=old")))
        assertEquals(AuthMode.CookieSession("session=old"), store.load()?.mode)

        first.closeServerSocket()

        withTimeout(5_000) {
            while (store.load()?.mode != AuthMode.CookieSession("session=reconnect-rotated")) {
                delay(10)
            }
        }
        assertEquals(AuthMode.CookieSession("session=reconnect-rotated"), store.load()?.mode)
    }

    @Test
    fun `rest cookie session rotation is persisted`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val cookies = CopyOnWriteArrayList<Pair<String, String>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/ws-ticket") ->
                        MockResponse().setBody("""{"ticket":"T"}""")
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    path.startsWith("/api/sessions/") -> {
                        cookies += path to request.getHeader("Cookie").orEmpty()
                        val response = MockResponse().setBody("""{"messages":[]}""")
                        if (path.startsWith("/api/sessions/s1/messages")) {
                            response.addHeader("Set-Cookie", "session=rest-rotated; Path=/")
                        }
                        if (path.startsWith("/api/sessions/s2/messages") &&
                            request.getHeader("Cookie") != "session=rest-rotated"
                        ) {
                            MockResponse().setResponseCode(401)
                        } else {
                            response
                        }
                    }
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val conn = connection()
        conn.signIn(Credentials(baseUrl(), AuthMode.CookieSession("session=old")))

        conn.sessionMessages("s1")
        assertEquals(AuthMode.CookieSession("session=rest-rotated"), store.load()?.mode)
        conn.sessionMessages("s2")

        assertEquals("session=old", cookies.first { it.first.contains("s1") }.second)
        assertEquals("session=rest-rotated", cookies.first { it.first.contains("s2") }.second)
    }

    @Test
    fun `rest cookie session rotation is persisted after switchProfile`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val cookies = CopyOnWriteArrayList<Pair<String, String>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/ws-ticket") ->
                        MockResponse().setBody("""{"ticket":"T"}""")
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    path.startsWith("/api/sessions/") -> {
                        cookies += path to request.getHeader("Cookie").orEmpty()
                        val response = MockResponse().setBody("""{"messages":[]}""")
                        if (path.startsWith("/api/sessions/s1/messages")) {
                            response.addHeader("Set-Cookie", "session=after-switch; Path=/")
                        }
                        if (path.startsWith("/api/sessions/s2/messages") &&
                            request.getHeader("Cookie") != "session=after-switch"
                        ) {
                            MockResponse().setResponseCode(401)
                        } else {
                            response
                        }
                    }
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val conn = connection()
        val cookieMode = AuthMode.CookieSession("session=old")
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = cookieMode, profile = "default"))
        // Warm `rest` before switching: without an existing DashboardHttp,
        // the rotation callback would only be exercised by a fresh client
        // rather than the kept one.
        conn.sessionMessages("s0")
        conn.switchProfile(Credentials(baseUrl = baseUrl(), mode = cookieMode, profile = "work"))

        conn.sessionMessages("s1")
        val saved = store.load()
        assertEquals("work", saved?.profile)
        assertEquals(AuthMode.CookieSession("session=after-switch"), saved?.mode)
        conn.sessionMessages("s2")
        assertEquals("session=after-switch", cookies.first { it.first.contains("s2") }.second)
    }

    // --- events mapping (CHANGE D) ---

    @Test
    fun `events map Parse event and drop nulls`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val collected = CopyOnWriteArrayList<StreamEvent>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { conn.events.collect { collected += it } }

        val serverSocket = listener.awaitSocket()
        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"e7d5f071","payload":{"text":"hi"}}}""")
        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"totally.unknown","session_id":"e7d5f071","payload":{}}}""")
        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"e7d5f071","payload":{}}}""")

        withTimeout(5_000) { while (collected.size < 2) delay(10) }
        job.cancel()

        assertTrue(collected.any { it is StreamEvent.MessageDelta })
        assertTrue(collected.any { it is StreamEvent.MessageStart })
        // unknown event dropped
        assertEquals(2, collected.size)
    }

    // --- session / profile calls ---

    @Test
    fun `a late visibility request cannot restore a signed out grant`() = runBlocking {
        store.save(tokenCreds(AuthMode.Bearer("old", "refresh", 1L, "self-hosted", "user")))
        val conn = connection()
        val started = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/auth/native/refresh") {
                    started.complete(Unit)
                    release.await(3, TimeUnit.SECONDS)
                    return MockResponse().setBody(
                        """{"access_token":"new","refresh_token":"next","expires_at":4100000000,"provider":"self-hosted"}""",
                    )
                }
                return MockResponse().setBody("""{"ok":true,"sessions":{}}""")
            }
        }
        val request = async { conn.dashboardPluginRequest("POST", "/api/plugins/conduit_push/sessions/last-visible", "default") }
        withTimeout(3_000) { started.await() }
        conn.signOut()
        release.countDown()
        request.await()
        assertEquals(null, store.load())
    }

    @Test
    fun `hidden activity after a read leaves the chat read until a visible reply arrives`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        var activity = 10
        var visible = 10
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                return when {
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    path == "/api/plugins/conduit_push/sessions/last-visible" ->
                        MockResponse().setBody("""{"ok":true,"sessions":{"chat":$visible}}""")
                    path != "/api/profiles/sessions" -> MockResponse().setResponseCode(404)
                    request.requestUrl?.queryParameter("source") == "cron" -> MockResponse().setBody("""{"sessions":[]}""")
                    else -> MockResponse().setBody(
                        """{"sessions":[{"id":"chat","profile":"default","message_count":3,"last_active":$activity,"last_read_at":20,"unread":${activity > 20}}]}""",
                    )
                }
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds())
        val observed = listOf(10 to 10, 30 to 10, 40 to 10, 50 to 50, 60 to 50).map { (last, shown) ->
            activity = last
            visible = shown
            val rows = SessionManagement.filter(SessionManagement.visible(conn.sessions()), emptyList(), emptySet(), SessionsFilter.All)
            val unread = rows.filter { it.unread == true }
            app.conduit.android.ui.BotsWorkstreamsLogic.totalNeedsYouCount(emptyList(), emptyMap(), unread.size)
        }
        assertEquals(listOf(0, 0, 0, 1, 1), observed)
    }

    @Test
    fun `any profile's chats list with their visible unread, and an older host's own profile still does`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"]
            if (frame["method"].toString() == "\"session.list\"") {
                """{"jsonrpc":"2.0","id":$id,"result":{"sessions":[{"id":"old","title":"Old","last_active":5},{"id":"run","source":"cron","last_active":9}]}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        var older = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                return when {
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    older -> MockResponse().setResponseCode(404)
                    path == "/api/plugins/conduit_push/sessions/last-visible" -> MockResponse().setBody("""{"ok":true,"sessions":{"chat":10}}""")
                    path != "/api/profiles/sessions" -> MockResponse().setResponseCode(404)
                    else -> MockResponse().setBody(
                        """{"sessions":[{"id":"chat","profile":"research","message_count":3,"last_active":30,"last_read_at":20,"unread":true}]}""",
                    )
                }
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals("only hidden work came after the read", false, conn.profileChats("research", 50).single().unread)

        older = true
        assertEquals(listOf("old"), conn.profileChats("default", 50).map { it.id })
        assertEquals(404, (runCatching { conn.profileChats("research", 50) }.exceptionOrNull() as DashboardHttpException).status)
    }

    @Test
    fun `hidden row answers apply only to their own profile and listing`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val started = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                return when {
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    path.endsWith("/capabilities") ->
                        MockResponse().setBody("""{"ok":true,"capabilities":["dashboard-profiles"]}""")
                    path.endsWith("/last-visible") -> {
                        requests += request
                        when (calls.incrementAndGet()) {
                            1 -> {
                                started.complete(Unit)
                                release.await(2, TimeUnit.SECONDS)
                                MockResponse().setBody("""{"ok":true,"sessions":{"chat":10,"marked":10}}""")
                            }
                            2 -> MockResponse().setBody("""{"ok":true,"sessions":{"chat":40}}""")
                            3 -> MockResponse().setBody("""{"ok":true,"sessions":{}}""")
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                    path != "/api/profiles/sessions" -> MockResponse().setResponseCode(404)
                    request.requestUrl?.queryParameter("source") == "cron" -> MockResponse().setBody("""{"sessions":[]}""")
                    else -> MockResponse().setBody(
                        """{"sessions":[
                            {"id":"chat","profile":"work","message_count":3,"last_active":${if (started.isCompleted) 40 else 30},"last_read_at":20,"unread":true},
                            {"id":"marked","profile":"work","message_count":2,"last_active":30,"last_read_at":0,"unread":true},
                            {"id":"other","profile":"home","message_count":2,"last_active":30,"last_read_at":20,"unread":true}
                        ]}""",
                    )
                }
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds().copy(profile = "work"))
        val first = async { conn.sessions() }
        withTimeout(3_000) { started.await() }
        val newer = try { conn.sessions() } finally { release.countDown() }
        val older = first.await()
        assertEquals(listOf(false, true), older.map { it.unread })
        assertTrue(older.first().hasUnreadActivity)
        assertEquals(listOf(true, true), newer.map { it.unread })
        conn.refreshPluginCapabilities()
        repeat(2) { assertEquals(listOf(true, true), conn.sessions().map { it.unread }) }
        assertEquals(4, requests.size)
        requests.forEachIndexed { index, it ->
            val key = if (index < 2) "profile" else "conduit_profile"
            assertEquals("work", it.requestUrl?.queryParameter(key))
            assertEquals("""{"ids":["chat"]}""", it.body.readUtf8())
        }
    }

    @Test
    fun `sessions reads the profile listing for the chats and the cron runs`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                    path.startsWith("/api/profiles/sessions") ->
                        if (request.requestUrl?.queryParameter("source") == "cron") {
                            MockResponse().setBody(
                                """{"sessions":[{"id":"cron-1","title":"Nightly","source":"cron","started_at":1765270000.0,"message_count":4,"profile":"default"}],"total":1,"errors":[]}""",
                            )
                        } else {
                            MockResponse().setBody(
                                """{"sessions":[{"id":"chat-1","title":"Fix the Chats tab","source":"local","last_active":1765279900.5,"message_count":12,"profile":"default"}],"total":1,"errors":[]}""",
                            )
                        }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds())

        val rows = conn.sessions()

        assertEquals(listOf("chat-1", "cron-1"), rows.map { it.id })
        assertEquals("cron", rows.first { it.id == "cron-1" }.source)
        // The gateway's own list would read the main DB, empty on a host
        // serving several profiles: it is not asked when the route answers.
        assertFalse(methods().contains("session.list"))

        val listing = generateSequence { server.takeRequest(1, TimeUnit.SECONDS) }
            .filter { it.path?.startsWith("/api/profiles/sessions") == true }
            .toList()
        assertEquals(2, listing.size)
        val chat = listing.first { it.requestUrl?.queryParameter("source") == null }.requestUrl!!
        // iOS `profileSessionsPath` (AppState+SessionCatalog.swift:759-764).
        assertEquals("200", chat.queryParameter("limit"))
        assertEquals("0", chat.queryParameter("offset"))
        assertEquals("1", chat.queryParameter("min_messages"))
        assertEquals("exclude", chat.queryParameter("archived"))
        assertEquals("recent", chat.queryParameter("order"))
        assertEquals("cron,kanban,oneshot,tool", chat.queryParameter("exclude_sources"))
        // The route defaults profile to "all": the default profile names itself.
        assertEquals("default", chat.queryParameter("profile"))
        val cron = listing.first { it.requestUrl?.queryParameter("source") == "cron" }.requestUrl!!
        // iOS `cronSessionsPath` (:818-823).
        assertEquals("1", cron.queryParameter("min_messages"))
        assertEquals("exclude", cron.queryParameter("archived"))
        assertEquals("recent", cron.queryParameter("order"))
        assertNull(cron.queryParameter("exclude_sources"))
    }

    /** Serves [chats] (newest first) as Hermes pages them: each page also carries the pinned ones past it. */
    private inner class ChatHost(var chats: List<String>, var pinned: Set<String> = emptySet(), val saysTotal: Boolean = true) {
        val offsets = CopyOnWriteArrayList<Int>()
        /** Runs before a page is answered. */
        var onPage: (Int) -> Unit = {}
        var failsFrom = Int.MAX_VALUE
        /** Hermes couldn't read the store: 200, with no chats and the reason. */
        var unreadableFrom = Int.MAX_VALUE
        /** An older host cuts the page first and then drops these rows from it. */
        var dropped = emptySet<String>()
        /** How long a page takes to answer. */
        var delayFor: (Int) -> Long = { 0 }
        /** Refuses a delete, as a host that lost the race would. */
        var refuseDelete = false

        init {
            val listener = FakeServer(respond = autoRespond())
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    return when {
                        url.encodedPath == "/api/ws" -> MockResponse().withWebSocketUpgrade(listener)
                        url.encodedPath.startsWith("/api/sessions/") ->
                            if (refuseDelete && request.method == "DELETE") MockResponse().setResponseCode(500)
                            else MockResponse().setBody("{}")
                        url.encodedPath != "/api/profiles/sessions" -> MockResponse().setResponseCode(404)
                        url.queryParameter("source") == "cron" -> MockResponse().setBody("""{"sessions":[]}""")
                        else -> page(url.queryParameter("offset")!!.toInt(), url.queryParameter("limit")!!.toInt())
                    }
                }
            }
        }

        private fun page(offset: Int, limit: Int): MockResponse =
            answer(offset, limit).setHeadersDelay(delayFor(offset), TimeUnit.MILLISECONDS)

        private fun answer(offset: Int, limit: Int): MockResponse {
            offsets += offset
            onPage(offset)
            if (offset >= failsFrom) return MockResponse().setResponseCode(500)
            if (offset >= unreadableFrom) {
                return MockResponse().setBody("""{"sessions":[],"total":0,"errors":[{"profile":"default","error":"Could not read the session store."}]}""")
            }
            val rows = (chats.drop(offset).take(limit) - dropped) + chats.drop(offset + limit).filter { it in pinned }
            val total = if (saysTotal) ",\"total\":${chats.size}" else ""
            return MockResponse().setBody(
                rows.joinToString(",", "{\"sessions\":[", "]$total}") {
                    """{"id":"$it","profile":"default","message_count":1,"last_active":5,"pinned":${it in pinned}}"""
                },
            )
        }

        /** The offsets one more read asks for. */
        suspend fun read(conn: Connection): Pair<List<String>, List<Int>> {
            offsets.clear()
            return conn.sessions().map { it.id } to offsets.toList()
        }
    }

    private fun chatIds(count: Int) = List(count) { "c$it" }

    @Test
    fun `every chat is listed, up to the short page that ends the list`() = runBlocking {
        val host = ChatHost(chatIds(1_050), saysTotal = false)
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(chatIds(1_050) to listOf(0, 200, 400, 600, 800, 1_000), host.read(conn))

        host.chats = chatIds(150)
        assertEquals(chatIds(150) to listOf(0), host.read(conn))
    }

    @Test
    fun `a page short of rows the host dropped doesn't end the list while it counts more`() = runBlocking {
        val host = ChatHost(chatIds(500)).apply { dropped = setOf("c7", "c450") }
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals((chatIds(500) - host.dropped) to listOf(0, 200, 400), host.read(conn))
    }

    @Test
    fun `the walk of the chats gives up after 25 pages`() = runBlocking {
        val host = ChatHost(chatIds(5_300))
        val conn = connection()
        conn.signIn(tokenCreds())
        val (listed, offsets) = host.read(conn)
        assertEquals(chatIds(5_000), listed)
        assertEquals(25, offsets.size)

        host.chats = listOf("new") + host.chats
        assertEquals((listOf("new") + chatIds(4_999)) to listOf(0), host.read(conn))
        conn.forgetWholeChatList()
        host.failsFrom = 200
        assertEquals((listOf("new") + chatIds(4_999)) to listOf(0, 200), host.read(conn))
    }

    @Test
    fun `a list that shrinks below a page and grows again is read whole`() = runBlocking {
        val host = ChatHost(chatIds(500))
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(chatIds(500), host.read(conn).first)
        // The list shrinks below one page.
        host.chats = chatIds(100)
        assertEquals(chatIds(100) to listOf(0), host.read(conn))
        // Then grows past a page again, with new chats on the first page.
        host.chats = (1..200).map { "n$it" } + chatIds(100) + (1..400).map { "m$it" }
        assertEquals(host.chats to listOf(0, 200, 400, 600), host.read(conn))
    }

    @Test
    fun `after a whole walk only the newest page is read, until a chat past it changes`() = runBlocking {
        val everyPage = listOf(0, 200, 400)
        val host = ChatHost(chatIds(500), pinned = setOf("c480"))
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(everyPage, host.read(conn).second)

        // A new chat, and an old one used again.
        host.chats = listOf("new", "c450") + (chatIds(500) - "c450")
        val (listed, offsets) = host.read(conn)
        assertEquals(listOf(0), offsets)
        assertEquals(host.chats.toSet(), listed.toSet())
        assertEquals(501, listed.size)

        // Deleted elsewhere, also when a new chat keeps the count the same.
        host.chats = host.chats - "c400"
        assertEquals(everyPage, host.read(conn).second)
        host.chats = listOf("newer") + (host.chats - "c401")
        assertEquals(host.chats.toSet() to everyPage, host.read(conn).let { it.first.toSet() to it.second })

        // Unpinned elsewhere.
        host.pinned = emptySet()
        assertEquals(everyPage, host.read(conn).second)

        // Changed here: one on the newest page comes with it, one past it doesn't.
        conn.renameSession("c3", "Renamed")
        assertEquals(listOf(0), host.read(conn).second)
        conn.renameSession("c300", "Renamed")
        assertEquals(everyPage, host.read(conn).second)
        conn.setUnread("c301", unread = true, profile = "default")
        assertEquals(everyPage, host.read(conn).second)
        conn.setUnread("bot-chat", unread = false, profile = "research")
        assertEquals(listOf(0), host.read(conn).second)

        conn.forgetWholeChatList()
        // Pull to refresh again while that walk is still going: it doesn't serve the refresh.
        host.onPage = { if (it == 200) conn.forgetWholeChatList() }
        assertEquals(everyPage, host.read(conn).second)
        host.onPage = {}
        assertEquals(everyPage, host.read(conn).second)
        assertEquals(listOf(0), host.read(conn).second)
    }

    @Test
    fun `a page that fails keeps the chats before it, and the next read walks again`() = runBlocking {
        val host = ChatHost(chatIds(500)).apply { failsFrom = 400 }
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(chatIds(400), host.read(conn).first)
        host.failsFrom = Int.MAX_VALUE
        host.unreadableFrom = 200
        assertEquals(chatIds(200) to listOf(0, 200), host.read(conn))
        host.unreadableFrom = 0
        assertEquals("Could not read the session store.", runCatching { host.read(conn) }.exceptionOrNull()?.message)
        host.unreadableFrom = Int.MAX_VALUE
        assertEquals(chatIds(500) to listOf(0, 200, 400), host.read(conn))

        // With a whole list known, a failed walk leaves none of it out, and isn't taken for a whole one.
        conn.forgetWholeChatList()
        host.failsFrom = 200
        repeat(2) { assertEquals(chatIds(500) to listOf(0, 200), host.read(conn)) }
        // One deleted here stays away, however often the walk fails.
        conn.deleteSession("c450", "default")
        host.chats = host.chats - "c450"
        repeat(2) { assertEquals(host.chats to listOf(0, 200), host.read(conn)) }
    }

    @Test
    fun `a chat archived here and restored elsewhere comes back on a whole walk`() = runBlocking {
        val host = ChatHost(chatIds(500))
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(chatIds(500), host.read(conn).first)
        conn.setArchived("c450", archived = true, profile = "default")
        host.chats = host.chats - "c450"
        assertEquals(chatIds(500) - "c450", host.read(conn).first)
        // Restored on another device.
        host.chats = chatIds(500)
        assertEquals(chatIds(500), host.read(conn).first)
        // A walk that fails now keeps it.
        conn.forgetWholeChatList()
        host.failsFrom = 200
        assertEquals(chatIds(500) to listOf(0, 200), host.read(conn))
    }

    @Test
    fun `a chat deleted while a whole walk runs is left out of its result`() = runBlocking {
        val host = ChatHost(chatIds(500))
        val conn = connection()
        conn.signIn(tokenCreds())
        host.onPage = { if (it == 0) runBlocking { conn.deleteSession("c450", "default") } }
        assertEquals(chatIds(500) - "c450", host.read(conn).first)
    }

    @Test
    fun `a refused delete keeps the chat in the list when the walk fails`() = runBlocking {
        val host = ChatHost(chatIds(500))
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(chatIds(500), host.read(conn).first)
        host.refuseDelete = true
        assertTrue(runCatching { conn.deleteSession("c450", "default") }.isFailure)
        host.failsFrom = 200
        assertEquals(chatIds(500) to listOf(0, 200), host.read(conn))
    }

    @Test
    fun `a chat deleted while the walk runs stays out of a failed walk's rows`() = runBlocking {
        val host = ChatHost(chatIds(500))
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(chatIds(500), host.read(conn).first)
        host.failsFrom = 200
        host.onPage = { if (it == 0) runBlocking { conn.deleteSession("c450", "default") } }
        assertEquals((chatIds(500) - "c450") to listOf(0, 200), host.read(conn))
    }

    @Test
    fun `a page that takes past its time is a failed page, not the end of the list`() = runBlocking {
        val host = ChatHost(chatIds(500)).apply { delayFor = { offset -> if (offset == 200) 2_000 else 0 } }
        val conn = connection(sessionListTimeoutMs = 500)
        conn.signIn(tokenCreds())
        // The second page takes too long: the chats before it stay, and the walk isn't taken for a whole one.
        assertEquals(chatIds(200) to listOf(0, 200), host.read(conn))
        // The first page takes too long: the read fails.
        host.delayFor = { 2_000 }
        assertTrue(runCatching { host.read(conn) }.isFailure)
    }

    @Test
    fun `a bot's last reply is found behind hundreds of tool rows`() = runBlocking {
        val rows = listOf("""{"id":1,"role":"assistant","content":"Starting now."}""") +
            (2..900).map { """{"id":$it,"role":"tool","tool_call_id":"t$it","content":"ok"}""" }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.startsWith("/api/ws") == true) return MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                val offset = request.requestUrl!!.queryParameter("offset")!!.toInt()
                val page = rows.dropLast(offset).takeLast(request.requestUrl!!.queryParameter("limit")!!.toInt())
                return MockResponse().setBody("""{"messages":$page,"pagination":{"order":"latest"}}""")
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals("Starting now.", app.conduit.android.launch.ShortcutSendRuntime.lastReply(conn, "s1", "default")?.text)
    }

    @Test
    fun `an older host without the profile listing falls back to session list`() = runBlocking {
        val listener = FakeServer(
            respond = autoRespond("""{"sessions":[{"id":"rpc-1","title":"From the gateway"}]}"""),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.startsWith("/api/ws") == true) {
                    MockResponse().withWebSocketUpgrade(listener)
                } else {
                    MockResponse().setResponseCode(404).setBody("""{"detail":"Not Found"}""")
                }
        }
        val conn = connection()
        conn.signIn(tokenCreds())

        val rows = conn.sessions()

        assertEquals(listOf("rpc-1"), rows.map { it.id })
        assertTrue(methods().contains("session.list"))
    }

    @Test
    fun `a failed profile listing does not fall back to session list`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"sessions":[{"id":"rpc-1"}]}"""))
        var listing = MockResponse().setResponseCode(503)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.startsWith("/api/ws") == true) {
                    MockResponse().withWebSocketUpgrade(listener)
                } else {
                    listing
                }
        }
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(503, (runCatching { conn.sessions() }.exceptionOrNull() as DashboardHttpException).status)
        listing = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        assertEquals(0, (runCatching { conn.sessions() }.exceptionOrNull() as DashboardHttpException).status)
        assertFalse(methods().contains("session.list"))
    }

    @Test
    fun `profiles calls profiles list`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"profiles":["default"]}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val profiles = conn.profiles()

        assertTrue(methods().contains("profiles.list"))
        assertEquals(listOf("default"), profiles)
    }

    @Test
    fun `profilesForBackground reads the dashboard roster when the socket list is empty`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"profiles":[]}"""))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when {
                    request.path?.startsWith("/api/ws") == true -> MockResponse().withWebSocketUpgrade(listener)
                    request.path == "/api/profiles" ->
                        MockResponse().setBody("""{"profiles":[{"name":"work"},"home","work"]}""")
                    else -> MockResponse().setResponseCode(404)
                }
        }
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(listOf("work", "home"), conn.profilesForBackground())
    }

    // --- CHANGE A: chat identity ---

    @Test
    fun `create session calls session create with source gui and returns ChatIds`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"session_id":"e7d5f071","stored_session_id":"20261201_102828_12a6b6"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val ids = conn.createSession()

        assertEquals(ChatIds(live = "e7d5f071", stored = "20261201_102828_12a6b6"), ids)
        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.create" }
        val params = frame["params"]!!.jsonObject
        assertEquals("gui", params["source"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `create session in a folder sends source gui on explicit and fallback calls`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["params"]?.jsonObject?.get("cwd_explicit") != null) {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"cwd_explicit: Extra inputs are not permitted"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live1","stored_session_id":"stored1"}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection().also { it.signIn(tokenCreds()) }

        assertEquals(ChatIds(live = "live1", stored = "stored1"), conn.createSessionIn("/srv/app", "work"))
        val creates = listener.jsonFrames
            .filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.create" }
            .map { it["params"]!!.jsonObject }
        assertEquals(2, creates.size)
        assertEquals("true", creates[0]["cwd_explicit"]?.jsonPrimitive?.contentOrNull)
        assertNull(creates[1]["cwd_explicit"])
        creates.forEach {
            assertEquals("gui", it["source"]?.jsonPrimitive?.contentOrNull)
            assertEquals("/srv/app", it["cwd"]?.jsonPrimitive?.contentOrNull)
            assertEquals("work", it["profile"]?.jsonPrimitive?.contentOrNull)
        }
    }

    @Test
    fun `create bot chat sends source gui with bot chat metadata`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"session_id":"bot-live","stored_session_id":"bot-stored"}"""))
        enqueueWs(listener)
        val conn = connection().also { it.signIn(tokenCreds()) }

        assertEquals("bot-stored", conn.createBotChat("mira"))
        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.create" }["params"]!!.jsonObject
        assertEquals("gui", params["source"]?.jsonPrimitive?.contentOrNull)
        assertEquals("mira", params["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals(BotMode.CANONICAL_CHAT_TITLE, params["title"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, params["hidden"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(true, params["follow_profile_config"]?.jsonPrimitive?.booleanOrNull)
    }

    @Test
    fun `resume calls session resume with stored id cols 96 source desktop and returns ChatIds plus messages`() = runBlocking {
        val resumeResult = """
            {"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":false,
             "messages":[{"role":"user","text":"hi","timestamp":1.0,"row_id":1},
                         {"role":"assistant","text":"pong","timestamp":2.0,"row_id":2}]}
        """.trimIndent()
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val resumed = conn.resume("20261201_102828_12a6b6")

        assertEquals(ChatIds(live = "e7d5f071", stored = "20261201_102828_12a6b6"), resumed.ids)
        assertEquals(2, resumed.messages.size)
        assertEquals("pong", resumed.messages.last().text)
        // running from result "running" boolean, default false
        assertEquals(false, resumed.running)

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" }
        val params = frame["params"]!!.jsonObject
        assertEquals("20261201_102828_12a6b6", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(96, params["cols"]?.jsonPrimitive?.int)
        assertEquals("desktop", params["source"]?.jsonPrimitive?.contentOrNull)
        // The dashboard's own profile sends none, as before.
        assertNull(params["profile"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `resume sends the chat's own profile when it is not the dashboard's`() = runBlocking {
        val resumeResult = """{"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":false,"messages":[]}"""
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        // A bot's chat lives in the bot profile's state.db: the resume names it
        // so the gateway opens that store instead of the dashboard's.
        conn.resume("20261201_102828_12a6b6", "mira")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" }
        val params = frame["params"]!!.jsonObject
        assertEquals("20261201_102828_12a6b6", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("mira", params["profile"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `resume reports running when a turn is in progress`() = runBlocking {
        val resumeResult = """{"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":true,"messages":[]}"""
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val resumed = conn.resume("20261201_102828_12a6b6")

        assertEquals(true, resumed.running)
    }

    // --- send / interrupt / approval use LIVE id (CHANGE A) ---

    @Test
    fun `send calls prompt submit with session id and text`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "hello")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("hello", params["text"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `send carries voice_turn only for a voice turn`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "spoken", voiceTurn = true)
        conn.send("e7d5f071", "typed")

        val params = listener.jsonFrames
            .filter { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
            .map { it["params"]!!.jsonObject }
        assertEquals(true, params[0]["voice_turn"]?.jsonPrimitive?.booleanOrNull)
        assertNull(params[1]["voice_turn"])
    }

    /** A signed-in connection to a plugin with [capabilities]; [plugin] answers its `turn-surface` routes. */
    private suspend fun turnSurfaceConnection(
        listener: FakeServer,
        capabilities: String = "turn-surface-android",
        readsReplyAloud: Boolean = false,
        plugin: (RecordedRequest) -> MockResponse,
    ): Connection {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(listener)
                request.path!!.endsWith("/capabilities") ->
                    MockResponse().setBody("""{"ok":true,"capabilities":["$capabilities"]}""")
                request.path!!.contains("/turn-surface") -> plugin(request)
                else -> MockResponse().setBody("{}")
            }
        }
        val conn = Connection(store, client, scope, readsReplyAloud = { readsReplyAloud }).also { connections += it }
        conn.signIn(tokenCreds())
        conn.refreshPluginCapabilities()
        return conn
    }

    @Test
    fun `a send first tells the plugin it comes from Android, typed or spoken`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val reports = CopyOnWriteArrayList<Pair<String, Int>>()
        val conn = turnSurfaceConnection(listener, readsReplyAloud = true) {
            reports += it.body.readUtf8() to listener.jsonFrames.count { f -> f["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
            MockResponse().setBody("""{"ok":true}""")
        }
        conn.send("live", "héllo")
        conn.sendQueued("live", "héllo", spoken = true)
        conn.sendPromptResult("live", "a shortcut's")

        val hash = "3c48591d8d098a4538f5e013dfcf406e948eac4d3277b10bf614e295d6068179"
        val turn = """{"session_id":"live","text_sha256":"$hash","surface":"android","input""""
        assertEquals(listOf("""$turn:"typed","heard":true}""" to 0, """$turn:"spoken"}""" to 1), reports)
    }

    @Test
    fun `a plugin that doesn't take Android gets no report`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val reports = CopyOnWriteArrayList<String>()
        val conn = turnSurfaceConnection(listener, capabilities = "turn-surface") {
            reports += it.path.orEmpty()
            MockResponse()
        }
        conn.send("live", "hello")
        assertTrue(reports.isEmpty())
    }

    @Test
    fun `a slow or failing report doesn't stop the send`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val answers = ConcurrentLinkedQueue(
            listOf(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE), MockResponse().setResponseCode(500)),
        )
        val conn = turnSurfaceConnection(listener) { answers.poll()!! }
        withTimeout(5_000) {
            conn.send("live", "slow")
            conn.send("live", "failing")
        }
        assertTrue(answers.isEmpty())
        assertEquals(2, methodsSent(listener).count { it == "prompt.submit" })
    }

    @Test
    fun `leaving the chat while the report is slow still sends the message`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val reported = CompletableDeferred<Unit>()
        val conn = turnSurfaceConnection(listener) {
            reported.complete(Unit)
            MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        }
        val chat = scope.launch { conn.send("live", "hello") }
        reported.await()
        chat.cancel()
        withTimeout(5_000) { while ("prompt.submit" !in methodsSent(listener)) delay(10) }
    }

    @Test
    fun `a refused send takes its report back, trying again when that fails`() = runBlocking {
        val listener = FakeServer { frame ->
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit") {
                """{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":4009,"message":"refused"}}"""
            } else {
                autoRespond()(frame)
            }
        }
        val discards = Channel<String>(Channel.UNLIMITED)
        val conn = turnSurfaceConnection(listener) {
            val discard = it.path!!.endsWith("/discard")
            if (discard) discards.trySend(it.body.readUtf8())
            MockResponse().setResponseCode(if (discard) 503 else 200).setBody("""{"ok":true}""")
        }
        assertTrue(runCatching { conn.send("live", "hello") }.exceptionOrNull() is RpcError)

        val hash = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
        repeat(2) {
            assertEquals("""{"session_id":"live","text_sha256":"$hash"}""", withTimeout(5_000) { discards.receive() })
        }
        assertEquals(
            listOf(false, true, true),
            listOf(400, 429, 503).map { TurnSurface.discardMayGoLater(DashboardHttpException(it, "")) },
        )
    }

    @Test
    fun `signing in again during the wait stops the send and takes its report back where it went`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val reported = CompletableDeferred<Unit>()
        val discarded = CompletableDeferred<String?>()
        val conn = turnSurfaceConnection(listener) {
            if (it.path!!.endsWith("/discard")) {
                discarded.complete(it.getHeader("X-Hermes-Session-Token"))
                MockResponse().setBody("""{"ok":true}""")
            } else {
                reported.complete(Unit)
                MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
        }
        val send = scope.async { runCatching { conn.send("live", "hello") } }
        reported.await()
        conn.signIn(tokenCreds().copy(mode = AuthMode.Token("next")))

        assertTrue(send.await().exceptionOrNull() is RpcSocketClosedException)
        assertTrue("prompt.submit" !in methodsSent(listener))
        assertEquals("abc", withTimeout(5_000) { discarded.await() })
    }

    @Test
    fun `a send whose answer was lost keeps its report`() = runBlocking {
        lateinit var listener: FakeServer
        listener = FakeServer { frame ->
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit") {
                listener.closeServerSocketIfOpen()
                null
            } else {
                autoRespond()(frame)
            }
        }
        val paths = CopyOnWriteArrayList<String>()
        val conn = turnSurfaceConnection(listener) {
            paths += it.path.orEmpty()
            MockResponse().setBody("""{"ok":true}""")
        }
        assertTrue(runCatching { conn.send("live", "hello") }.isFailure)
        delay(300)
        assertEquals(listOf("/api/plugins/conduit_push/turn-surface"), paths)
    }

    @Test
    fun `send uses live id not stored id`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"session_id":"e7d5f071","stored_session_id":"20261201_102828_12a6b6"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        // create registers live<->stored mapping
        conn.createSession()
        // send by stored id -> prompt.submit must carry LIVE id
        conn.send("20261201_102828_12a6b6", "hi")

        val frame = listener.jsonFrames.last { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        assertEquals("e7d5f071", frame["params"]?.jsonObject?.get("session_id")?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `send carries a submission id for Hermes 0_23`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "hello")

        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }["params"]!!.jsonObject
        val submissionId = params["submission_id"]?.jsonPrimitive?.contentOrNull
        assertNotNull(submissionId)
        assertTrue(submissionId!!.isNotBlank())
        assertEquals(submissionId, UUID.fromString(submissionId).toString())
    }

    @Test
    fun `send falls back once without the submission id an old gateway refuses`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val refused = frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" &&
                frame["params"]?.jsonObject?.get("submission_id") != null
            if (refused) {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"invalid params for prompt.submit: submission_id: Extra inputs are not permitted"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "hello")

        val submits = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit"
        }
        assertEquals(2, submits.size)
        assertNotNull(submits[0]["params"]!!.jsonObject["submission_id"])
        val retried = submits[1]["params"]!!.jsonObject
        assertNull(retried["submission_id"])
        assertEquals("e7d5f071", retried["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("hello", retried["text"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a voice turn drops voice_turn on the legacy retry an old gateway needs`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val refused = frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" &&
                frame["params"]?.jsonObject?.get("submission_id") != null
            if (refused) {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"invalid params for prompt.submit: submission_id: Extra inputs are not permitted"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "spoken", voiceTurn = true)

        val submits = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit"
        }
        assertEquals(2, submits.size)
        assertEquals(true, submits[0]["params"]!!.jsonObject["voice_turn"]?.jsonPrimitive?.booleanOrNull)
        val retried = submits[1]["params"]!!.jsonObject
        assertNull(retried["submission_id"])
        assertNull(retried["voice_turn"])
        assertEquals("spoken", retried["text"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `send names its staged pictures in attachments`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "look", listOf("/cache/images/upload_a.jpg", "/cache/images/upload_b.PNG", "/x/other.bin"))

        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }["params"]!!.jsonObject
        val attachments = params["attachments"]!!.jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("/cache/images/upload_a.jpg" to "image/jpeg", "/cache/images/upload_b.PNG" to "image/png"),
            attachments.map {
                it["path"]!!.jsonPrimitive.content to it["mime"]!!.jsonPrimitive.content
            },
        )
    }

    @Test
    fun `a send with no pictures carries no attachments field`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "hello")

        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }["params"]!!.jsonObject
        assertNull(params["attachments"])
    }

    @Test
    fun `an old gateway's refusal retries without attachments as well`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val refused = frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" &&
                frame["params"]?.jsonObject?.get("attachments") != null
            if (refused) {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"invalid params for prompt.submit: attachments: Extra inputs are not permitted"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "look", listOf("/cache/images/upload_a.png"))

        val submits = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit"
        }
        assertEquals(2, submits.size)
        val retried = submits[1]["params"]!!.jsonObject
        assertNull(retried["attachments"])
        assertNull(retried["submission_id"])
        assertEquals("look", retried["text"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a 4000 refusal that does not name the field is still retried once`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val refused = frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" &&
                frame["params"]?.jsonObject?.get("submission_id") != null
            if (refused) {
                // A gateway whose contract lacks submission_id refuses the
                // extra input without naming the field (twbluenaxela#136).
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"invalid params"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "hello")

        val submits = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit"
        }
        assertEquals(2, submits.size)
        assertNotNull(submits[0]["params"]!!.jsonObject["submission_id"])
        assertNull(submits[1]["params"]!!.jsonObject["submission_id"])
    }

    @Test
    fun `a bare invalid params refusal is not retried`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit") {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"invalid_params"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.send("e7d5f071", "hello")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals(4001, refused?.code)
        assertEquals(
            1,
            listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" },
        )
    }

    @Test
    fun `a submission id refusal is told apart from other invalid params`() {
        assertTrue(
            isSubmissionIdRefusal(
                RpcError(4000, "invalid params for prompt.submit: submission_id: Extra inputs are not permitted", null),
            ),
        )
        assertTrue(
            isSubmissionIdRefusal(RpcError(4000, "Submission_ID: EXTRA INPUTS ARE NOT PERMITTED", null)),
        )
        assertFalse(isSubmissionIdRefusal(RpcError(4001, "invalid_params", null)))
        assertFalse(
            isSubmissionIdRefusal(
                RpcError(4000, "invalid params for prompt.submit: profile: Extra inputs are not permitted", null),
            ),
        )
    }

    @Test
    fun `interrupt calls session interrupt with session id`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.interrupt("e7d5f071")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.interrupt" }
        assertEquals("e7d5f071", frame["params"]?.jsonObject?.get("session_id")?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a legacy approval without a generation calls approval respond with session id request id choice`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val approval = Approval(sessionId = "e7d5f071", requestId = "req-9", command = "ls", description = null)
        conn.answerApproval(approval, "once")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "approval.respond" }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("req-9", params["request_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("once", params["choice"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `approval choices reference ChatReducer list exactly once`() = runBlocking {
        val conn = connection()
        assertEquals(listOf("once", "session", "always", "deny"), ChatReducer.APPROVAL_CHOICES)
        assertEquals(ChatReducer.APPROVAL_CHOICES, conn.approvalChoices)
    }

    // --- reconnect loop (CHANGE C) ---

    @Test
    fun `server closes socket then reconnects with fresh ticket and emits reconnected`() = runBlocking {
        // password mode so a ticket is minted; reconnect must mint a FRESH ticket
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")) // providers
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Set-Cookie", "hermes_session=abc; Path=/")) // login
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ticket":"T1"}""")) // first ticket
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("u", "p"), profile = "default"))
        assertEquals(SocketState.Open, conn.state.value)

        val reconnected = async(start = CoroutineStart.UNDISPATCHED) { conn.reconnected.first() }

        // Enqueue reconnect response: cached password cookie mints a fresh ticket in 1 RTT.
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ticket":"T2"}""")) // fresh ticket
        val secondWs = FakeServer(respond = autoRespond())
        enqueueWs(secondWs)

        val requestsBefore = server.requestCount
        // server drops the socket
        firstWs.closeServerSocket()

        withTimeout(5_000) { reconnected.await() }
        assertEquals(SocketState.Open, conn.state.value)
        // Only the ws-ticket POST and the WebSocket upgrade hit the server.
        assertEquals(requestsBefore + 2, server.requestCount)
    }

    @Test
    fun `reconnect uses fresh loopback token each time for null mode`() = runBlocking {
        // initial sign-in scrape
        server.enqueue(MockResponse().setResponseCode(200).setBody("""window.__HERMES_SESSION_TOKEN__="tok1";"""))
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = null, profile = "default"))

        val reconnected = async(start = CoroutineStart.UNDISPATCHED) { conn.reconnected.first() }

        // Enqueue reconnect responses before closing so the fast retry never races the queue.
        server.enqueue(MockResponse().setResponseCode(200).setBody("""window.__HERMES_SESSION_TOKEN__="tok2";"""))
        val secondWs = FakeServer(respond = autoRespond())
        enqueueWs(secondWs)

        firstWs.closeServerSocket()

        withTimeout(5_000) { reconnected.await() }
        assertEquals(SocketState.Open, conn.state.value)
    }

    @Test
    fun `signOut stops reconnect loop`() = runBlocking {
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(tokenCreds())

        conn.signOut()
        firstWs.closeServerSocket()

        delay(300) // no reconnect should occur
        assertEquals(SocketState.Closed, conn.state.value)
        // no stored creds after sign out
        assertNull(store.load())
        // but the dashboard's address stays for the next sign-in (iOS Sign Out)
        assertEquals(tokenCreds().baseUrl, store.rememberedDashboard()?.baseUrl)
    }

    // --- lastError (CHANGE C) ---

    @Test
    fun `bad credentials on sign in sets lastError`() = runBlocking<Unit> {
        // providers then password login 401
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}"""))
        server.enqueue(MockResponse().setResponseCode(401))
        val conn = connection()

        try {
            conn.signIn(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("u", "wrong"), profile = "default"))
        } catch (e: AuthError.BadCredentials) {
            // expected
        }

        assertTrue(conn.lastError.value is AuthError.BadCredentials)
    }

    @Test
    fun `bad credentials during reconnect stops loop and sets lastError`() = runBlocking {
        // sign in with password
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")) // providers
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Set-Cookie", "hermes_session=abc; Path=/")) // login
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ticket":"T1"}""")) // ticket
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("u", "p"), profile = "default"))

        // drop; cached cookie is rejected (401), login with cached provider fails 401,
        // re-probe sees the same provider -> BadCredentials stops loop.
        server.enqueue(MockResponse().setResponseCode(401)) // ws-ticket rejects stale cookie
        server.enqueue(MockResponse().setResponseCode(401)) // login fails
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")) // re-probe same provider
        firstWs.closeServerSocket()

        withTimeout(5_000) { while (conn.lastError.value !is AuthError.BadCredentials) delay(10) }

        val ticketsBefore = server.requestCount
        delay(200)
        // no further retry attempts after BadCredentials
        assertEquals(SocketState.Closed, conn.state.value)
        assertTrue(server.requestCount <= ticketsBefore + 1)
    }

    @Test
    fun `a proxy that refuses the lookup keeps the saved sign-in and is tried again`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(403)) // the proxy, before any password is sent
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")) // providers
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Set-Cookie", "hermes_session=abc; Path=/")) // login
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ticket":"T1"}""")) // ticket
        enqueueWs(FakeServer(respond = autoRespond()))
        val conn = connection(delays = { 10 })

        conn.resumeSaved(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("u", "p"), profile = "default"))

        withTimeout(5_000) {
            conn.state.first { it == SocketState.Open }
            conn.lastError.first { it == null }
        }
    }

    @Test
    fun `a proxy that starts to refuse everything doesn't end a signed-in session`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")) // providers
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Set-Cookie", "hermes_session=abc; Path=/")) // login
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ticket":"T1"}""")) // ticket
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("u", "p"), profile = "default"))

        // ws-ticket, login and the re-probe of the providers, which no password was sent to
        repeat(3) { server.enqueue(MockResponse().setResponseCode(403)) }
        firstWs.closeServerSocket()

        assertEquals(AuthError.AccessDenied, withTimeout(5_000) { conn.lastError.first { it != null } })
        conn.signOut()
    }

    @Test
    fun `no loopback token during reconnect stops loop and sets lastError`() = runBlocking {
        // sign in with null mode (loopback token scrape)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""window.__HERMES_SESSION_TOKEN__="tok1";""")) // initial scrape
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = null, profile = "default"))

        // drop; on reconnect, page has no loopback token -> NotHermes stops loop
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body>no token here</body></html>")) // no loopback token
        firstWs.closeServerSocket()

        withTimeout(5_000) { while (conn.lastError.value !is AuthError.BadCredentials) delay(10) }

        val requestsBefore = server.requestCount
        delay(200)
        // no further retry attempts after NotHermes -> BadCredentials
        assertEquals(SocketState.Closed, conn.state.value)
        assertTrue(server.requestCount <= requestsBefore + 1)
    }


    // --- resumeSaved (REVISION C) ---

    @Test
    fun `resumeSaved server down at first then comes up reaches Open and reconnected emits`() = runBlocking {
        val conn = connection(delays = { 10 })
        val creds = tokenCreds()   // AuthMode.Token("abc")

        // first upgrade fails with 503 -> connect genuinely fails
        server.enqueue(MockResponse().setResponseCode(503))

        // subscribe BEFORE resumeSaved so the reconnect emission is not missed
        val reconnected = async(start = CoroutineStart.UNDISPATCHED) { conn.reconnected.first() }

        conn.resumeSaved(creds)
        assertEquals(creds, store.load())

        // let the first connect attempt fail into the backoff loop
        kotlinx.coroutines.delay(80)

        // server comes up: working ws upgrade
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)

        withTimeout(5_000) { reconnected.await() }

        assertEquals(SocketState.Open, conn.state.value)
        assertNull(conn.lastError.value)
    }

    // --- expired interactive edge cookie (#124) ---

    @Test
    fun `a stale edge cookie fails sign-in as expired and is cleared from the store`() = runBlocking {
        // Discovery answered by a redirect to the sign-in service, despite
        // the stored cookie: the Access session is over.
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader("Location", "https://login.example.com/cdn-cgi/access/login/test"),
        )
        val conn = connection()
        val creds = tokenCreds().copy(cfCookieHeader = "CF_Authorization=stale-jwt")

        var expired = false
        try {
            conn.signIn(creds)
        } catch (e: AuthError.SessionExpired) {
            expired = true
        }

        assertTrue(expired)
        assertEquals("", store.load()?.cfCookieHeader)
        assertEquals(AuthMode.Token("abc"), store.load()?.mode)
    }

    @Test
    fun `reconnect with a stale edge cookie stops instead of retrying forever`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(302)
                    .setHeader("Location", "https://login.example.com/cdn-cgi/access/login/test")
        }
        val conn = connection(delays = { 10 })
        val creds = tokenCreds().copy(cfCookieHeader = "CF_Authorization=stale-jwt")

        conn.resumeSaved(creds)

        withTimeout(5_000) {
            while (conn.lastError.value != AuthError.SessionExpired) {
                kotlinx.coroutines.delay(10)
            }
        }

        assertEquals("", store.load()?.cfCookieHeader)
        val requests = server.requestCount
        kotlinx.coroutines.delay(200)
        // The cookie is gone and the loop stopped: no further attempts.
        assertEquals(requests, server.requestCount)
    }

    // --- Plan 2 Task 2.1: react, queued send, redirect, slash commands ---

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("fixtures/plan2/$name")!!.readText()

    @Test
    fun `react calls message react with the live id row author and emoji`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("message_react.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val result = conn.react("e7d5f071", ReactionTarget.Row(7781), "👍")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "message.react" }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("user", params["author"]?.jsonPrimitive?.contentOrNull)
        assertEquals("👍", params["emoji"]?.jsonPrimitive?.contentOrNull)
        assertEquals(7781, params["row_id"]?.jsonPrimitive?.int)
        assertNull(params["newest_role"])

        val expected = Parse.reactionResult(Json.parseToJsonElement(fixture("message_react.json")))!!
        assertEquals(expected, result)
    }

    @Test
    fun `react newest names newest_role and a null emoji retracts`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("message_react.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.react("e7d5f071", ReactionTarget.Newest("assistant"), null)

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "message.react" }
        val params = frame["params"]!!.jsonObject
        assertEquals("assistant", params["newest_role"]?.jsonPrimitive?.contentOrNull)
        assertNull(params["row_id"])
        assertEquals(JsonNull, params["emoji"])
    }

    @Test
    fun `queued send sets queued true on prompt submit`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("prompt_submit_queued_busy.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.sendQueued("e7d5f071", "next turn")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("next turn", params["text"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, params["queued"]?.jsonPrimitive?.booleanOrNull)
    }

    @Test
    fun `queued send carries a submission id too`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("prompt_submit_queued_busy.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.sendQueued("e7d5f071", "next turn")

        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }["params"]!!.jsonObject
        assertEquals(true, params["queued"]?.jsonPrimitive?.booleanOrNull)
        val submissionId = params["submission_id"]?.jsonPrimitive?.contentOrNull
        assertNotNull(submissionId)
        assertTrue(submissionId!!.isNotBlank())
        assertEquals(submissionId, UUID.fromString(submissionId).toString())
    }

    @Test
    fun `a plain send carries no queued key`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("prompt_submit_queued_idle.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.send("e7d5f071", "hello")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        val params = frame["params"]!!.jsonObject
        assertEquals("hello", params["text"]?.jsonPrimitive?.contentOrNull)
        assertNull(params["queued"])
    }

    @Test
    fun `redirect calls session redirect with the text and reads its status`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("session_redirect.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.redirect("e7d5f071", "steer now")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("steer now", params["text"]?.jsonPrimitive?.contentOrNull)
        assertEquals(RedirectOutcome.Rejected, outcome)
    }

    // --- execution generation on the busy paths (#136) ---

    @Test
    fun `redirect echoes the generation the resume snapshot carried`() = runBlocking {
        val resumeResult =
            """{"session_id":"e7d5f071","resumed":"stored-1","running":true,"messages":[],"execution_generation":7}"""
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val result = when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.resume" -> resumeResult
                "session.redirect" -> """{"status":"redirected","text":"steer now","execution_generation":7}"""
                else -> "{}"
            }
            """{"jsonrpc":"2.0","id":$id,"result":$result}"""
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val resumed = conn.resume("stored-1")
        assertEquals(7L, resumed.executionGeneration)

        // Called by the stored id: the live id and its generation resolve alike.
        val outcome = conn.redirect("stored-1", "steer now")

        assertEquals(RedirectOutcome.Redirected, outcome)
        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" }["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(7, params["execution_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `interrupt echoes the generation the resume snapshot carried`() = runBlocking {
        val resumeResult =
            """{"session_id":"e7d5f071","resumed":"stored-1","running":true,"messages":[],"execution_generation":7}"""
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val result = when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.resume" -> resumeResult
                "session.interrupt" -> """{"status":"interrupted","execution_generation":7}"""
                else -> "{}"
            }
            """{"jsonrpc":"2.0","id":$id,"result":$result}"""
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.resume("stored-1")
        conn.interrupt("stored-1")

        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.interrupt" }["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(7, params["execution_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `busy calls omit the generation until this socket has seen one`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("session_redirect.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.redirect("e7d5f071", "steer now")
        conn.interrupt("e7d5f071")

        val redirectParams = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" }["params"]!!.jsonObject
        assertNull(redirectParams["execution_generation"])
        val interruptParams = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.interrupt" }["params"]!!.jsonObject
        assertNull(interruptParams["execution_generation"])
    }

    @Test
    fun `an event carrying a generation arms the next redirect`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("session_redirect.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val collected = CopyOnWriteArrayList<StreamEvent>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { conn.events.collect { collected += it } }

        val serverSocket = listener.awaitSocket()
        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"e7d5f071","payload":{"text":"hi","execution_generation":11}}}""")

        withTimeout(5_000) { while (collected.isEmpty()) delay(10) }
        job.cancel()

        conn.redirect("e7d5f071", "steer now")

        val params = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" }["params"]!!.jsonObject
        assertEquals(11, params["execution_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a stale steer refreshes from the refusal and retries once`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val params = frame["params"]?.jsonObject
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" &&
                params?.get("execution_generation") == null
            ) {
                // A typed refusal: nothing was applied, and it names the
                // current fence to retry with.
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation","execution_generation":9}}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{"status":"redirected","text":"steer now","execution_generation":9}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.redirect("e7d5f071", "steer now")

        assertEquals(RedirectOutcome.Redirected, outcome)
        val redirects = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect"
        }
        assertEquals(2, redirects.size)
        assertNull(redirects[0]["params"]!!.jsonObject["execution_generation"])
        assertEquals(9, redirects[1]["params"]!!.jsonObject["execution_generation"]?.jsonPrimitive?.int)
        // The refusal carried the fence, so no resume was needed to refresh it.
        assertFalse(methods().contains("session.resume"))
    }

    @Test
    fun `a stale steer without a carried fence re-resumes once and retries`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.redirect" ->
                    if (frame["params"]?.jsonObject?.get("execution_generation")?.jsonPrimitive?.int == 13) {
                        """{"jsonrpc":"2.0","id":$id,"result":{"status":"redirected","text":"steer now","execution_generation":13}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation"}}}"""
                    }
                "session.resume" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"e7d5f071","resumed":"stored-1","running":true,"messages":[],"execution_generation":13}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.redirect("e7d5f071", "steer now")

        assertEquals(RedirectOutcome.Redirected, outcome)
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" })
        val redirects = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect"
        }
        assertEquals(2, redirects.size)
        assertEquals(13, redirects[1]["params"]!!.jsonObject["execution_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a second stale refusal propagates instead of looping`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" &&
                frame["params"]?.jsonObject?.get("execution_generation") == null
            ) {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation","execution_generation":9}}}"""
            } else if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.redirect") {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation","execution_generation":10}}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.redirect("e7d5f071", "steer now")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals("stale_generation", SessionAuthority.reason(refused!!))
        assertEquals(10L, SessionAuthority.errorExecutionGeneration(refused!!))
        assertEquals(
            2,
            listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" },
        )
    }

    @Test
    fun `a stale steer whose refresh finds no generation propagates without retrying`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.redirect" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation"}}}"""
                // An old-shape snapshot: no generation to refresh with.
                "session.resume" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"e7d5f071","resumed":"stored-1","running":true,"messages":[]}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.redirect("e7d5f071", "steer now")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals("stale_generation", SessionAuthority.reason(refused!!))
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" })
        assertEquals(
            1,
            listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.redirect" },
        )
    }

    @Test
    fun `a stale interrupt refreshes from the refusal and retries once`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.interrupt" &&
                frame["params"]?.jsonObject?.get("execution_generation") == null
            ) {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation","execution_generation":9}}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{"status":"interrupted","execution_generation":9}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.interrupt("e7d5f071")

        val interrupts = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "session.interrupt"
        }
        assertEquals(2, interrupts.size)
        assertNull(interrupts[0]["params"]!!.jsonObject["execution_generation"])
        assertEquals(9, interrupts[1]["params"]!!.jsonObject["execution_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a stale queued submit retries with the same submission id and refreshes the fence`() = runBlocking {
        val seenSubmissionIds = CopyOnWriteArrayList<String>()
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val params = frame["params"]?.jsonObject
            val submissionId = params?.get("submission_id")?.jsonPrimitive?.contentOrNull
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "prompt.submit" ->
                    if (submissionId != null && seenSubmissionIds.contains(submissionId)) {
                        """{"jsonrpc":"2.0","id":$id,"result":{"status":"queued","execution_generation":9}}"""
                    } else {
                        submissionId?.let { seenSubmissionIds += it }
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation","execution_generation":9}}}"""
                    }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{"status":"interrupted","execution_generation":9}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.sendQueued("e7d5f071", "next turn")

        val submits = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit"
        }
        assertEquals(2, submits.size)
        val firstParams = submits[0]["params"]!!.jsonObject
        val retryParams = submits[1]["params"]!!.jsonObject
        assertEquals(true, retryParams["queued"]?.jsonPrimitive?.booleanOrNull)
        // One admission, retried under the id it was first admitted with.
        assertEquals(
            firstParams["submission_id"]?.jsonPrimitive?.contentOrNull,
            retryParams["submission_id"]?.jsonPrimitive?.contentOrNull,
        )

        // The refreshed fence is the one the next busy call carries.
        conn.interrupt("e7d5f071")
        val interruptParams = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.interrupt" }["params"]!!.jsonObject
        assertEquals(9, interruptParams["execution_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a queued submit refused twice with 4000 propagates the second refusal`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" &&
                frame["params"]?.jsonObject?.get("submission_id") != null
            ) {
                // Unnamed-field refusal (twbluenaxela#136): the fallback
                // still retries once without the id.
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"invalid params"}}"""
            } else if (frame["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit") {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":4000,"message":"invalid params for prompt.submit: text: Field required"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.sendQueued("e7d5f071", "next turn")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals(4000, refused?.code)
        assertEquals("invalid params for prompt.submit: text: Field required", refused?.message)
        val submits = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit"
        }
        assertEquals(2, submits.size)
        val retryParams = submits[1]["params"]!!.jsonObject
        assertNull(retryParams["submission_id"])
        assertEquals(true, retryParams["queued"]?.jsonPrimitive?.booleanOrNull)
    }

    @Test
    fun `slash catalog reads the fixture and slash exec strips the slash`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val result = when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "commands.catalog" -> fixture("commands_catalog.json")
                "slash.exec" -> fixture("slash_exec.json")
                else -> "{}"
            }
            """{"jsonrpc":"2.0","id":$id,"result":$result}"""
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val catalog = conn.slashCatalog("e7d5f071")
        assertTrue(catalog.commands.any { it.name == "status" })
        assertFalse(catalog.commands.any { it.name == "snapshot" })

        val output = conn.slashExec("e7d5f071", "status")
        assertEquals(app.conduit.android.proto.SlashExecResult.Print("  runtime_coordination_required"), output)

        val catalogFrame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "commands.catalog" }
        assertEquals("e7d5f071", catalogFrame["params"]?.jsonObject?.get("session_id")?.jsonPrimitive?.contentOrNull)
        val execFrame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "slash.exec" }
        val execParams = execFrame["params"]!!.jsonObject
        assertEquals("e7d5f071", execParams["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("status", execParams["command"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `slash exec falls back to command dispatch on rpc rejection and keeps error precedence`() = runBlocking {
        fun rpcErr(id: Any, code: Int, msg: String) = """{"jsonrpc":"2.0","id":$id,"error":{"code":$code,"message":"$msg"}}"""
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val params = frame["params"]?.jsonObject
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "slash.exec" -> when (params?.get("command")?.jsonPrimitive?.contentOrNull) {
                    "my-skill arg1 arg2" -> rpcErr(id, 4018, "skill command: use command.dispatch for /my-skill")
                    "busy-cmd" -> rpcErr(id, 4009, "session busy")
                    "update", "snapshot" -> rpcErr(id, 4001, "unsupported_command")
                    "broken-skill" -> rpcErr(id, 4018, "skill command: use command.dispatch for /broken-skill")
                    else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                "command.dispatch" -> when (params?.get("name")?.jsonPrimitive?.contentOrNull) {
                    "my-skill" -> """{"jsonrpc":"2.0","id":$id,"result":{"type":"skill","message":"Run my-skill with arg1 arg2"}}"""
                    "busy-cmd", "snapshot" -> rpcErr(id, 4018, "not a quick/plugin/bundle/skill command")
                    "update" -> rpcErr(id, 4018, "quick command failed")
                    "broken-skill" -> rpcErr(id, 4018, "skill crashed")
                    else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(
            app.conduit.android.proto.SlashExecResult.Send("Run my-skill with arg1 arg2"),
            conn.slashExec("e7d5f071", "/my-skill arg1 arg2"),
        )
        val dispatchFrame = listener.jsonFrames.first {
            it["method"]?.jsonPrimitive?.contentOrNull == "command.dispatch" &&
                it["params"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull == "my-skill"
        }
        assertEquals("arg1 arg2", dispatchFrame["params"]?.jsonObject?.get("arg")?.jsonPrimitive?.contentOrNull)

        suspend fun slashError(cmd: String) = (runCatching { conn.slashExec("e7d5f071", cmd) }.exceptionOrNull() as? RpcError)?.message
        assertEquals("session busy", slashError("busy-cmd"))
        assertEquals("quick command failed", slashError("update"))
        assertEquals("unsupported_command", slashError("snapshot"))
        assertEquals("skill crashed", slashError("broken-skill"))
    }

    @Test
    fun `slash exec does not fall back to command dispatch on socket drop`() = runBlocking {
        val listener = FakeServer { frame ->
            // Drop socket when slash.exec arrives without answering.
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "slash.exec") {
                null
            } else {
                """{"jsonrpc":"2.0","id":${frame["id"]},"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val dropJob = launch {
            delay(50)
            listener.closeServerSocket()
        }
        val err = runCatching { conn.slashExec("e7d5f071", "status") }.exceptionOrNull()
        dropJob.join()

        assertTrue(err is app.conduit.android.net.RpcSocketClosedException)
        assertTrue(listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "command.dispatch" })
    }

    @Test
    fun `rename session calls session title and reads the title kept`() = runBlocking {
        val listener = FakeServer(respond = autoRespond(fixture("session_title.json")))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val kept = conn.renameSession("20261201_144719_e8aa35", "Plan2TestChat")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.title" }
        val params = frame["params"]!!.jsonObject
        assertEquals("20261201_144719_e8aa35", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Plan2TestChat", params["title"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Plan2TestChat", kept)
    }

    @Test
    fun `rename falls back to session mutate when session title is an unknown method`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.title" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"unknown method: session.title - not available on this Hermes backend"}}"""
                "session.mutate" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"title":"Plan2TestChat","revision":11}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val kept = conn.renameSession("20261201_144719_e8aa35", "Plan2TestChat")
        // The mutate answer's revision fences the next rename of this chat.
        conn.renameSession("20261201_144719_e8aa35", "Plan2TestChat")

        assertEquals("Plan2TestChat", kept)
        val mutates = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate"
        }
        assertEquals(2, mutates.size)
        val first = mutates[0]["params"]!!.jsonObject
        assertEquals("20261201_144719_e8aa35", first["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("rename", first["operation"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            "Plan2TestChat",
            first["payload"]!!.jsonObject["title"]?.jsonPrimitive?.contentOrNull,
        )
        assertEquals(0, first["expected_revision"]?.jsonPrimitive?.int)
        val requestId = first["request_id"]?.jsonPrimitive?.contentOrNull
        assertNotNull(requestId)
        assertEquals(requestId!!.lowercase(), requestId)
        val second = mutates[1]["params"]!!.jsonObject
        assertEquals(11, second["expected_revision"]?.jsonPrimitive?.int)
    }

    @Test
    fun `rename on a session authority socket goes straight to session mutate`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"title":"AuthorityTitle","revision":3}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        val kept = conn.renameSession("20261201_144719_e8aa35", "AuthorityTitle")

        assertEquals("AuthorityTitle", kept)
        assertTrue(
            listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "session.title" },
        )
        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" }
        val params = frame["params"]!!.jsonObject
        assertEquals("rename", params["operation"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, params["expected_revision"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a send to a chat resumed under another profile names that profile`() = runBlocking {
        // iOS sessionProfiles (HermesClient.swift:2682): the submit goes to
        // the profile whose connection holds the resume, or Hermes refuses
        // it permission_denied (field subscription).
        val listener = FakeServer(respond = autoRespond("""{"session_id":"live1","resumed":"stored1","running":false}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.resume("stored1", "conduit-chan")
        conn.send("stored1", "hello")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        val params = frame["params"]!!.jsonObject
        assertEquals("live1", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("conduit-chan", params["profile"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a send to a chat resumed under the sign-in profile names none`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"session_id":"live1","resumed":"stored1","running":false}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.resume("stored1", null)
        conn.send("stored1", "hello")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        val params = frame["params"]!!.jsonObject
        assertEquals("live1", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertNull(params["profile"])
    }

    @Test
    fun `a send refused for missing subscription resumes verifies and retries once with same submission id`() = runBlocking {
        val resumes = java.util.concurrent.atomic.AtomicInteger(0)
        val submits = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.resume" -> {
                    val count = resumes.incrementAndGet()
                    if (count == 1) {
                        """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live-old","resumed":"stored1","running":false,"subscription_id":"sub-1"}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live-new","resumed":"stored1","running":false,"subscription_id":"sub-2"}}"""
                    }
                }
                "prompt.submit" -> {
                    if (submits.incrementAndGet() == 1) {
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":4030,"message":"permission_denied","data":{"reason":"permission_denied","field":"subscription","detail":"resume required"}}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"status":"queued","execution_generation":4}}"""
                    }
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.resume("stored1", "conduit-chan")
        conn.send("stored1", "hello", submissionId = "req-fixed-1")

        val resumeFrames = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" }
        assertEquals(2, resumeFrames.size)
        val retryResume = resumeFrames[1]["params"]!!.jsonObject
        assertEquals("stored1", retryResume["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("conduit-chan", retryResume["profile"]?.jsonPrimitive?.contentOrNull)

        val submitFrames = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        assertEquals(2, submitFrames.size)
        val firstParams = submitFrames[0]["params"]!!.jsonObject
        val retryParams = submitFrames[1]["params"]!!.jsonObject
        assertEquals("live-old", firstParams["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("live-new", retryParams["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("req-fixed-1", firstParams["submission_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("req-fixed-1", retryParams["submission_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("conduit-chan", retryParams["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals("stored1", conn.durableIdFor("live-new"))
        assertTrue(conn.sessionAliases("live-old").contains("live-new"))
    }

    @Test
    fun `a subscription recovery preserves the original default profile across a concurrent switchProfile`() = runBlocking {
        val submits = java.util.concurrent.atomic.AtomicInteger(0)
        val submitReceived = CompletableDeferred<String>()
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "prompt.submit" -> {
                    if (submits.incrementAndGet() == 1) {
                        submitReceived.complete(id.toString())
                        null
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"status":"queued","execution_generation":4}}"""
                    }
                }
                "session.resume" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live1","resumed":"stored1","running":false,"subscription_id":"sub-1"}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val sendJob = async { conn.send("stored1", "hello", submissionId = "req-default-switch") }
        val firstId = withTimeout(5_000) { submitReceived.await() }
        // Switch active profile on the same open socket while the default-profile submit is in flight.
        conn.switchProfile(tokenCreds().copy(profile = "work"))
        listener.socket!!.send(
            """{"jsonrpc":"2.0","id":$firstId,"error":{"code":4030,"message":"permission_denied","data":{"reason":"permission_denied","field":"subscription","detail":"resume required"}}}""",
        )
        withTimeout(5_000) { sendJob.await() }

        val resumeParams = listener.jsonFrames
            .first { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" }["params"]!!.jsonObject
        val retryParams = listener.jsonFrames
            .last { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }["params"]!!.jsonObject
        assertEquals("default", resumeParams["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals("default", retryParams["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals("req-default-switch", retryParams["submission_id"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a bare permission_denied send refusal does not resume or retry`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "prompt.submit" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4030,"message":"permission_denied","data":{"reason":"permission_denied"}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.send("stored1", "hello")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals(4030, refused?.code)
        assertEquals(0, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" })
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" })
    }

    @Test
    fun `a subscription refusal whose resume omits subscription_id propagates without retrying`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.resume" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live1","resumed":"stored1","running":false}}"""
                "prompt.submit" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4030,"message":"permission_denied","data":{"reason":"permission_denied","field":"subscription","detail":"resume required"}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.send("stored1", "hello")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals(4030, refused?.code)
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" })
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" })
    }

    @Test
    fun `a subscription refusal that fails again after resume stops after one retry`() = runBlocking {
        val submits = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.resume" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live1","resumed":"stored1","running":false,"subscription_id":"sub-1"}}"""
                "prompt.submit" -> {
                    submits.incrementAndGet()
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4030,"message":"permission_denied","data":{"reason":"permission_denied","field":"subscription","detail":"resume required"}}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var refused: RpcError? = null
        try {
            conn.send("stored1", "hello", submissionId = "req-once")
        } catch (e: RpcError) {
            refused = e
        }

        assertEquals(4030, refused?.code)
        assertEquals(2, submits.get())
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" })
    }

    @Test
    fun `a subscription refusal whose resume hits a closed socket throws RpcSocketClosedException`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "prompt.submit" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4030,"message":"permission_denied","data":{"reason":"permission_denied","field":"subscription","detail":"resume required"}}}"""
                "session.resume" -> null // drop socket right after receiving resume
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection(delays = { 60_000 })
        conn.signIn(tokenCreds())

        val sendJob = async {
            try {
                conn.send("stored1", "hello")
                null
            } catch (t: Throwable) {
                t
            }
        }
        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "session.resume" }) {
                delay(10)
            }
        }
        listener.closeServerSocket()

        val thrown = withTimeout(5_000) { sendJob.await() }
        assertTrue(
            "Expected RpcSocketClosedException, got $thrown",
            thrown is app.conduit.android.net.RpcSocketClosedException,
        )
    }

    @Test
    fun `a revision conflict on the mutate goes again once with the carried revision`() = runBlocking {
        val mutateCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.title" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"unknown method: session.title"}}"""
                "session.mutate" -> {
                    if (mutateCalls.incrementAndGet() == 1) {
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":4090,"message":"revision_conflict","data":{"reason":"revision_conflict","revision":7}}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"title":"RetriedTitle","revision":8}}"""
                    }
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val kept = conn.renameSession("20261201_144719_e8aa35", "RetriedTitle")

        assertEquals("RetriedTitle", kept)
        assertEquals(2, mutateCalls.get())
        val mutates = listener.jsonFrames.filter {
            it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate"
        }
        assertEquals(2, mutates.size)
        assertEquals(0, mutates[0]["params"]!!.jsonObject["expected_revision"]?.jsonPrimitive?.int)
        assertEquals(7, mutates[1]["params"]!!.jsonObject["expected_revision"]?.jsonPrimitive?.int)
        val firstId = mutates[0]["params"]!!.jsonObject["request_id"]!!.jsonPrimitive.content
        val secondId = mutates[1]["params"]!!.jsonObject["request_id"]!!.jsonPrimitive.content
        assertFalse(firstId == secondId)
    }

    @Test
    fun `a rename refused for another reason does not fall back to the mutate`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.title") {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"session not found"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        var failed = false
        try {
            conn.renameSession("missing", "Title")
        } catch (e: app.conduit.android.net.RpcError) {
            failed = true
        }

        assertTrue(failed)
        assertTrue(
            listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" },
        )
    }

    // --- compress: session.compress vs the authority's session.mutate ---

    private fun methodsSent(listener: FakeServer): List<String?> =
        listener.jsonFrames.map { it["method"]?.jsonPrimitive?.contentOrNull }

    @Test
    fun `compress on a session authority socket is a session mutate, never slash exec`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.mutate" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"target_session_id":"s1","revision":5,"execution_generation":3,"summary":{"headline":"Compressed: 40 → 12 messages"}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        enqueueWs(listener) // the compression's own socket
        val result = conn.compressSession("s1")

        assertEquals("Compressed: 40 → 12 messages", result.headline)
        val methods = methodsSent(listener)
        assertFalse(methods.contains("session.compress"))
        assertFalse(methods.contains("slash.exec"))
        val params = listener.jsonFrames.first {
            it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate"
        }["params"]!!.jsonObject
        assertEquals("s1", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("compress", params["operation"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, params["expected_revision"]?.jsonPrimitive?.int)
        assertEquals(0, params["expected_generation"]?.jsonPrimitive?.int)
        assertNotNull(params["request_id"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `compress refused as an unknown method goes to the mutate before slash exec`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.compress" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"unknown method: session.compress","data":{"reason":"unknown_method"}}}"""
                "session.mutate" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"status":"noop","summary":{"noop":true,"headline":"No changes from compression"}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        enqueueWs(listener) // the compression's own socket
        val result = conn.compressSession("s1")

        assertEquals("No changes from compression", result.headline)
        val methods = methodsSent(listener)
        assertTrue(methods.indexOf("session.compress") < methods.indexOf("session.mutate"))
        assertFalse(methods.contains("slash.exec"))
    }

    @Test
    fun `a stale generation on the compress mutate goes again once with the carried generation`() = runBlocking {
        val mutateCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.mutate" -> if (mutateCalls.incrementAndGet() == 1) {
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4090,"message":"stale_generation","data":{"reason":"stale_generation","revision":4,"execution_generation":9}}}"""
                } else {
                    """{"jsonrpc":"2.0","id":$id,"result":{"revision":5,"execution_generation":10,"summary":{"headline":"Compressed"}}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        enqueueWs(listener) // the compression's own socket
        conn.compressSession("s1")

        val mutates = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" }
        assertEquals(2, mutates.size)
        val retry = mutates[1]["params"]!!.jsonObject
        assertEquals(4, retry["expected_revision"]?.jsonPrimitive?.int)
        assertEquals(9, retry["expected_generation"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a compress the chat moved under twice is said plainly`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                // Every commit finds the chat moved on (a read mark meanwhile).
                "session.mutate" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4090,"message":"revision_conflict","data":{"reason":"revision_conflict","revision":417,"execution_generation":252}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        enqueueWs(listener) // the compression's own socket
        val failure = runCatching { conn.compressSession("s1") }.exceptionOrNull()

        assertTrue(failure is CompressConflictException)
        assertEquals("The chat changed while it was compressing. Try again.", failure!!.message)
        // The one retry with the carried fences, and no more summaries than that.
        val mutates = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" }
        assertEquals(2, mutates.size)
        assertEquals(417, mutates[1]["params"]!!.jsonObject["expected_revision"]?.jsonPrimitive?.int)
    }

    @Test
    fun `a gateway with neither compress verb still runs the typed command`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.compress", "session.mutate" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"method not found"}}"""
                "slash.exec" -> """{"jsonrpc":"2.0","id":$id,"result":{"output":"Compressed."}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        enqueueWs(listener) // the compression's own socket
        conn.compressSession("s1")

        val methods = methodsSent(listener)
        assertTrue(methods.contains("session.mutate"))
        assertTrue(methods.indexOf("session.mutate") < methods.indexOf("slash.exec"))
    }

    @Test
    fun `the compress mutate runs on its own socket and leaves the main one free`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val main = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            // The main socket never answers a mutate: one sent here would hang the test.
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.mutate") null
            else """{"jsonrpc":"2.0","id":$id,"result":{}}"""
        }
        lateinit var side: FakeServer
        side = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "session.mutate") {
                // Held like a summarization: answered only once the main socket has been used.
                scope.launch {
                    release.await()
                    side.socket?.send(
                        """{"jsonrpc":"2.0","id":$id,"result":{"revision":5,"execution_generation":3,"summary":{"headline":"Compressed"}}}""",
                    )
                }
                null
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(main)
        val conn = connection()
        conn.signIn(tokenCreds())
        main.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        enqueueWs(side)
        val compress = async { conn.compressSession("s1") }
        withTimeout(5_000) {
            while (side.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" }) delay(10)
        }
        // While the compression is out, the main socket still answers.
        withTimeout(5_000) { conn.profiles() }
        release.complete(Unit)

        assertEquals("Compressed", withTimeout(5_000) { compress.await() }.headline)
        assertTrue(main.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" })
        assertEquals(SocketState.Open, conn.state.value)
    }

    @Test
    fun `a compress whose own socket cannot open goes out on the main socket`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.mutate" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"revision":5,"execution_generation":3,"summary":{"headline":"Compressed"}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        server.enqueue(MockResponse().setResponseCode(503)) // the side upgrade is refused
        val result = withTimeout(10_000) { conn.compressSession("s1") }

        assertEquals("Compressed", result.headline)
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" })
        assertEquals(SocketState.Open, conn.state.value)
    }

    // --- clarify (plan 2, task 2.4) ---

    @Test
    fun `a connected client advertises that it answers server requests`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "client.capabilities" }) delay(10)
        }
        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "client.capabilities" }
        val params = frame["params"]!!.jsonObject
        assertEquals(true, params["server_requests"]?.jsonPrimitive?.booleanOrNull)
        assertNull("capabilities are not profile scoped", params["profile"])
    }

    @Test
    fun `a clarify server request becomes a clarify event`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val collected = CopyOnWriteArrayList<StreamEvent>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { conn.events.collect { collected += it } }

        listener.awaitSocket().send(
            """
            {"jsonrpc":"2.0","id":"srq-0a1b2c","method":"clarify","params":{
              "session_id":"e7d5f071",
              "questions":[{"qid":"q0","question":"Which environment?","choices":["staging","production"],"multi_select":false}]
            }}
            """.trimIndent(),
        )

        withTimeout(5_000) { while (collected.none { it is StreamEvent.ClarifyRequest }) delay(10) }
        job.cancel()

        val event = collected.filterIsInstance<StreamEvent.ClarifyRequest>().single()
        assertEquals("e7d5f071", event.sessionId)
        assertEquals("srq-0a1b2c", event.activity.requestId)
        assertEquals("Which environment?", event.activity.questions.single().text)
        // The app answers it itself: no -32601 decline is written.
        assertTrue(listener.jsonFrames.none { it["error"] != null })
    }

    @Test
    fun `answer clarify sends clarify lock with the request id question id and answer`() = runBlocking {
        val listener = FakeServer(respond = { frame ->
            val id = frame["id"]
            """{"jsonrpc":"2.0","id":$id,"result":{"status":"ok","remaining":[]}}"""
        })
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.answerClarify("srq-0a1b2c", "q0", "staging")

        assertEquals(ClarifyOutcome.Accepted(remaining = emptyList()), outcome)
        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "clarify.lock" }
        val params = frame["params"]!!.jsonObject
        assertEquals("srq-0a1b2c", params["request_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("q0", params["question_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("staging", params["answer"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `an expired clarify lock reads as expired`() = runBlocking {
        val listener = FakeServer(respond = { frame ->
            val id = frame["id"]
            """{"jsonrpc":"2.0","id":$id,"result":{"status":"expired"}}"""
        })
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(ClarifyOutcome.Expired, conn.answerClarify("srq-0a1b2c", "q0", "staging"))
    }

    @Test
    fun `a legacy question with no qid is answered with a response frame`() = runBlocking {
        val listener = FakeServer()
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.answerClarify("clarify-1234", questionId = null, answer = "yes")

        assertEquals(ClarifyOutcome.Accepted(remaining = null), outcome)
        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "clarify-1234" }) delay(10)
        }
        val frame = listener.jsonFrames.first { it["id"]?.jsonPrimitive?.contentOrNull == "clarify-1234" }
        assertNull(frame["method"])
        assertEquals("yes", frame["result"]?.jsonObject?.get("answer")?.jsonPrimitive?.contentOrNull)
    }

    // --- session authority prompts answer in the canonical shape (#173) ---

    private val chatId = "20261212_101500_a1b2c3"

    private fun canonicalApproval() =
        Approval(sessionId = chatId, requestId = "appr-1", command = "rm scratch.txt", description = null, executionGeneration = 7)

    /** Answers [method] with [reply] (a whole `result`/`error` member); everything else `{}`. */
    private fun answering(method: String, reply: String): (JsonObject) -> String? = { frame ->
        val id = frame["id"]
        when {
            id == null || frame["method"] == null -> null
            frame["method"]?.jsonPrimitive?.contentOrNull == method -> """{"jsonrpc":"2.0","id":$id,$reply}"""
            else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
        }
    }

    private fun sentParams(listener: FakeServer, method: String): JsonObject =
        listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == method }["params"]!!.jsonObject

    @Test
    fun `a canonical approval sends exactly session id generation prompt id and choice`() = runBlocking {
        val listener = FakeServer(answering("approval.respond", """"result":{"status":"resolved","prompt_id":"appr-1"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.answerApproval(canonicalApproval(), "once")

        assertEquals(ApprovalRespondOutcome.Accepted, outcome)
        val params = sentParams(listener, "approval.respond")
        // The gateway refuses any other key (`session_controls.py:1142-1146`).
        assertEquals(setOf("session_id", "execution_generation", "prompt_id", "choice"), params.keys)
        assertEquals(chatId, params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(7, params["execution_generation"]?.jsonPrimitive?.int)
        assertEquals("appr-1", params["prompt_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("once", params["choice"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a canonical approval in another bot's chat names that profile on the wire`() = runBlocking {
        val listener = FakeServer(answering("approval.respond", """"result":{"status":"resolved"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        conn.resume(chatId, profile = "other-bot")

        conn.answerApproval(canonicalApproval(), "deny")

        // Added by the socket's scoping (`RpcSocket.scopedParams`), as iOS does.
        val params = sentParams(listener, "approval.respond")
        assertEquals(setOf("session_id", "execution_generation", "prompt_id", "choice", "profile"), params.keys)
        assertEquals("other-bot", params["profile"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a canonical approval in the socket's own profile chat names no profile`() = runBlocking {
        val listener = FakeServer(answering("approval.respond", """"result":{"status":"resolved"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        conn.resume(chatId, profile = "default")

        conn.answerApproval(canonicalApproval(), "once")

        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "choice"),
            sentParams(listener, "approval.respond").keys,
        )
    }

    @Test
    fun `a stale generation refusal reads as ended without throwing`() = runBlocking {
        val listener = FakeServer(
            answering(
                "approval.respond",
                """"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation"}}""",
            ),
        )
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(ApprovalRespondOutcome.Ended, conn.answerApproval(canonicalApproval(), "once"))
        // No retry with a fresher generation: the turn that asked is over.
        assertEquals(1, listener.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "approval.respond" })
    }

    @Test
    fun `already resolved reads as answered elsewhere`() = runBlocking {
        val listener = FakeServer(answering("approval.respond", """"result":{"status":"already_resolved","prompt_id":"appr-1"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(ApprovalRespondOutcome.AnsweredElsewhere, conn.answerApproval(canonicalApproval(), "once"))
    }

    @Test
    fun `an invalid params refusal still throws`() = runBlocking {
        val listener = FakeServer(
            answering(
                "approval.respond",
                """"error":{"code":4001,"message":"invalid_params","data":{"reason":"invalid_params"}}""",
            ),
        )
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val thrown = runCatching { conn.answerApproval(canonicalApproval(), "always") }.exceptionOrNull()
        assertTrue(thrown is RpcError)
    }

    @Test
    fun `a canonical clarify sends exactly session id generation prompt id and answer`() = runBlocking {
        val listener = FakeServer(answering("clarify.respond", """"result":{"status":"resolved","prompt_id":"clar-1"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val outcome = conn.answerClarify("clar-1", questionId = null, answer = "staging", sessionId = chatId, executionGeneration = 7)

        assertEquals(ClarifyOutcome.Accepted(remaining = emptyList()), outcome)
        val params = sentParams(listener, "clarify.respond")
        assertEquals(setOf("session_id", "execution_generation", "prompt_id", "answer"), params.keys)
        assertEquals(chatId, params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(7, params["execution_generation"]?.jsonPrimitive?.int)
        assertEquals("clar-1", params["prompt_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("staging", params["answer"]?.jsonPrimitive?.contentOrNull)
        // Never the legacy response frame or `clarify.lock`.
        assertTrue(listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "clar-1" })
        assertTrue(listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "clarify.lock" })
    }

    @Test
    fun `a canonical clarify answered elsewhere or ended reads so`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"]
            val prompt = frame["params"]?.jsonObject?.get("prompt_id")?.jsonPrimitive?.contentOrNull
            when {
                id == null || frame["method"] == null -> null
                prompt == "clar-1" -> """{"jsonrpc":"2.0","id":$id,"result":{"status":"already_resolved"}}"""
                prompt == "clar-2" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation"}}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals(
            ClarifyOutcome.AnsweredElsewhere,
            conn.answerClarify("clar-1", null, "staging", sessionId = chatId, executionGeneration = 7),
        )
        assertEquals(
            ClarifyOutcome.Ended,
            conn.answerClarify("clar-2", null, "", sessionId = chatId, executionGeneration = 7),
        )
    }

    // --- approvals arrive as an `approval` server request (approval fix) ---

    private val approvalRequestFrame = """
        {"jsonrpc":"2.0","id":"srq-0a1b2c","method":"approval","params":{
          "session_id":"e7d5f071","request_id":"req-9","command":"rm -rf /tmp/x",
          "description":"dangerous command","choices":["once","session","always","deny"]
        }}
    """.trimIndent()

    /** Sends [frame] and returns the first event [match] accepts. */
    private suspend fun waitForEvent(
        listener: FakeServer,
        conn: Connection,
        frame: String,
        match: (StreamEvent) -> Boolean,
    ): StreamEvent = withTimeout(5_000) {
        val found = AtomicReference<StreamEvent?>(null)
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            conn.events.collect { event -> if (match(event) && found.get() == null) found.set(event) }
        }
        listener.awaitSocket().send(frame)
        while (found.get() == null) delay(10)
        job.cancel()
        found.get()!!
    }

    @Test
    fun `an approval server request becomes the approval card and is not declined`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val event = waitForEvent(listener, conn, approvalRequestFrame) { it is StreamEvent.ApprovalRequest }
            as StreamEvent.ApprovalRequest

        assertEquals("e7d5f071", event.sessionId)
        assertEquals("req-9", event.approval.requestId)
        assertEquals("rm -rf /tmp/x", event.approval.command)
        assertEquals("dangerous command", event.approval.description)
        // The server request it arrived as: its answer goes back on that request.
        assertEquals("srq-0a1b2c", event.approval.serverRequestId)
        // -32601 is what made the gateway withdraw the approval; this client answers it.
        assertTrue(listener.jsonFrames.none { it["error"] != null })
    }

    @Test
    fun `answering a live approval writes the contract result frame not approval respond`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val event = waitForEvent(listener, conn, approvalRequestFrame) { it is StreamEvent.ApprovalRequest }
            as StreamEvent.ApprovalRequest
        conn.answerApproval(event.approval, "once")

        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "srq-0a1b2c" && it["method"] == null }) delay(10)
        }
        val reply = listener.jsonFrames.first { it["id"]?.jsonPrimitive?.contentOrNull == "srq-0a1b2c" && it["method"] == null }
        // The contract's ApprovalResult: {choice} (contracts/server_requests.py:234).
        assertEquals("once", reply["result"]?.jsonObject?.get("choice")?.jsonPrimitive?.contentOrNull)
        assertNull(reply["error"])
        // One answer only: the queue RPC would settle it a second time.
        assertTrue(listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "approval.respond" })
    }

    @Test
    fun `an approval request without a session is declined and never allowed`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val collected = CopyOnWriteArrayList<StreamEvent>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { conn.events.collect { collected += it } }

        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","id":"srq-bad","method":"approval","params":{"request_id":"req-1","command":"rm -rf /"}}""",
        )

        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "srq-bad" && it["error"] != null }) delay(10)
        }
        job.cancel()

        // Declined, not answered: a card nobody can place must never be allowed.
        assertTrue(collected.none { it is StreamEvent.ApprovalRequest })
        assertTrue(listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "srq-bad" && it["result"] != null })
    }

    @Test
    fun `a request cancel for an approval becomes an approval withdrawal`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val event = waitForEvent(
            listener,
            conn,
            """{"jsonrpc":"2.0","method":"event","params":{"type":"request.cancel","session_id":"e7d5f071","payload":{"id":"srq-0a1b2c","method":"approval","reason":"resolved"}}}""",
        ) { it is StreamEvent.ApprovalWithdrawn } as StreamEvent.ApprovalWithdrawn

        assertEquals("e7d5f071", event.sessionId)
        assertEquals("srq-0a1b2c", event.requestId)
        assertEquals("resolved", event.reason)
    }

    @Test
    fun `resume restores the approval Hermes still waits on with its open server request`() = runBlocking {
        val resumeResult = """
            {"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":true,"messages":[],
             "pending_approval":{"request_id":"req-9","command":"rm -rf /tmp/x","description":"dangerous command"},
             "open_requests":[{"id":"srq-0a1b2c","method":"approval","params":{
               "session_id":"e7d5f071","request_id":"req-9","command":"rm -rf /tmp/x"}}]}
        """.trimIndent()
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val approval = conn.resume("20261201_102828_12a6b6").approval!!

        assertEquals("e7d5f071", approval.sessionId)
        assertEquals("req-9", approval.requestId)
        assertEquals("rm -rf /tmp/x", approval.command)
        assertEquals("dangerous command", approval.description)
        // The replay lists its request, so a later request.cancel can find the card.
        assertEquals("srq-0a1b2c", approval.serverRequestId)
    }

    @Test
    fun `an approval restored from a resume answers through approval respond`() = runBlocking {
        val resumeResult = """
            {"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":true,"messages":[],
             "pending_approval":{"request_id":"req-9","command":"rm -rf /tmp/x","description":"dangerous command"}}
        """.trimIndent()
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val approval = conn.resume("20261201_102828_12a6b6").approval!!
        assertNull("no open request came back: nothing to answer on the socket", approval.serverRequestId)

        conn.answerApproval(approval, "deny")

        val frame = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "approval.respond" }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("req-9", params["request_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("deny", params["choice"]?.jsonPrimitive?.contentOrNull)
    }

    // --- a foreground return retries at once (Task B) ---

    @Test
    fun `a foreground return retries at once instead of waiting out the backoff`() = runBlocking {
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        // Longer than the test: only an immediate retry can reach Open in time.
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        assertEquals(SocketState.Open, conn.state.value)

        firstWs.closeServerSocket()
        withTimeout(5_000) { while (conn.state.value != SocketState.Closed) delay(10) }

        val secondWs = FakeServer(respond = autoRespond())
        enqueueWs(secondWs)
        conn.foregrounded()

        withTimeout(5_000) { while (conn.state.value != SocketState.Open) delay(10) }
        assertEquals(SocketState.Open, conn.state.value)
    }

    @Test
    fun `repeated drops followed immediately by foregrounded never lose the wakeup`() = runBlocking {
        var currentWs = FakeServer(respond = autoRespond())
        enqueueWs(currentWs)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        assertEquals(SocketState.Open, conn.state.value)

        val cycles = 25
        repeat(cycles) { cycle ->
            currentWs.closeServerSocket()
            val closed = withTimeoutOrNull(5_000) { conn.state.first { it == SocketState.Closed } }
            assertNotNull("cycle $cycle timed out waiting for Closed (state=${conn.state.value})", closed)

            val nextWs = FakeServer(respond = autoRespond())
            enqueueWs(nextWs)
            conn.foregrounded()

            val opened = withTimeoutOrNull(5_000) { conn.state.first { it == SocketState.Open } }
            assertNotNull(
                "cycle $cycle timed out waiting for Open (state=${conn.state.value}, requests=${server.requestCount})",
                opened,
            )
            currentWs = nextWs
        }
        assertEquals(1 + cycles, server.requestCount)
    }

    @Test
    fun `a foreground return starts no second reconnect loop`() = runBlocking {
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())

        firstWs.closeServerSocket()
        withTimeout(5_000) { while (conn.state.value != SocketState.Closed) delay(10) }

        val secondWs = FakeServer(respond = autoRespond())
        enqueueWs(secondWs)
        conn.foregrounded()
        conn.foregrounded()

        withTimeout(5_000) { while (conn.state.value != SocketState.Open) delay(10) }
        delay(300)
        // The sign-in's upgrade and the retry's: a second loop would ask for a third.
        assertEquals(2, server.requestCount)
        assertEquals(SocketState.Open, conn.state.value)
    }

    @Test
    fun `a foreground return with the socket open connects nothing`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        val before = server.requestCount

        conn.foregrounded()
        delay(300)

        assertEquals(before, server.requestCount)
        assertEquals(SocketState.Open, conn.state.value)
    }

    // --- the capability report (present/exchange) ---

    @Test
    fun `a connection tells the host what this app draws`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        answerByPath(listener)
        val conn = connection(installationId = "install-1")

        conn.signIn(tokenCreds())

        val paths = (1..2).mapNotNull { server.takeRequest(5, TimeUnit.SECONDS)?.path }
        assertTrue("sent $paths", paths.contains("/api/plugins/conduit_push/present/exchange"))
    }

    @Test
    fun `a foreground return tells the host again`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        answerByPath(listener)
        val conn = connection(installationId = "install-1")
        conn.signIn(tokenCreds())
        // The upgrade and the connect's report, in whichever order they land.
        repeat(2) { server.takeRequest(5, TimeUnit.SECONDS) }

        conn.foregrounded()

        val report = server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("/api/plugins/conduit_push/present/exchange", report?.path)
        assertEquals("POST", report?.method)
    }

    @Test
    fun `a foreground return while signed out connects nothing`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        conn.signOut()
        val before = server.requestCount

        conn.foregrounded()
        delay(300)

        assertEquals(before, server.requestCount)
        assertEquals(SocketState.Closed, conn.state.value)
    }

    // --- connection status (iOS ConnectionStatusIndicator, RootView.swift:1021-1060) ---

    @Test
    fun `an open socket reads connected and a drop reads reconnecting`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        assertTrue(conn.status.value.connected)
        assertFalse(conn.status.value.recovering)

        listener.closeServerSocket()
        withTimeout(5_000) {
            while (!(conn.status.value.recovering && !conn.status.value.connected)) delay(10)
        }
    }

    @Test
    fun `a reconnect back in the app is kept quiet for its window`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 }, quietReturnWindowMs = 150)
        conn.signIn(tokenCreds())
        listener.closeServerSocket()
        withTimeout(5_000) { while (conn.status.value.connected) delay(10) }

        // Back on screen while the reconnect is under way: grey, and no words.
        conn.returnedFromBackground()
        assertTrue(conn.status.value.hidesBriefReconnect)

        // The window runs out on its own; the reconnect is still under way.
        withTimeout(5_000) { while (conn.status.value.hidesBriefReconnect) delay(10) }
        assertTrue(conn.status.value.recovering)
        assertFalse("the dot is orange again", conn.status.value.hidesBriefReconnect)
    }

    @Test
    fun `a message waiting ends the quiet return at once`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        listener.closeServerSocket()
        withTimeout(5_000) { while (conn.status.value.connected) delay(10) }

        conn.returnedFromBackground()
        assertTrue(conn.status.value.hidesBriefReconnect)

        // iOS `endQuietReturn` when a send waits (AppState+PendingSend.swift:193).
        conn.endQuietReturn()
        assertFalse(conn.status.value.hidesBriefReconnect)
        assertTrue(conn.status.value.recovering)
    }

    @Test
    fun `leaving the app ends the quiet return`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())
        listener.closeServerSocket()
        withTimeout(5_000) { while (conn.status.value.connected) delay(10) }

        conn.returnedFromBackground()
        assertTrue(conn.status.value.hidesBriefReconnect)

        conn.enteredBackground()
        assertFalse(conn.status.value.hidesBriefReconnect)
    }

    @Test
    fun `the status says disconnected once the quiet retries are spent`() = runBlocking {
        repeat(8) { server.enqueue(MockResponse().setResponseCode(500)) }
        val conn = connection(delays = { 200 })
        conn.resumeSaved(tokenCreds())

        withTimeout(5_000) { while (!conn.status.value.recovering) delay(10) }
        // Three failed retries: the word is no longer "Reconnecting…"
        // (AppState+Connection.swift:25-32).
        withTimeout(5_000) { while (conn.status.value.recovering) delay(10) }
        assertFalse(conn.status.value.connected)
    }

    @Test
    fun `without a network the status says disconnected at once`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())

        conn.networkChanged(available = false)
        withTimeout(5_000) { while (conn.status.value.recovering) delay(10) }
        assertFalse(conn.status.value.connected)

        // The path back: the retries read as reconnecting again.
        conn.networkChanged(available = true)
        withTimeout(5_000) { while (!conn.status.value.recovering) delay(10) }
    }

    @Test
    fun `signing out says disconnected`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection(delays = { 30_000 })
        conn.signIn(tokenCreds())

        conn.signOut()

        assertFalse(conn.status.value.connected)
        assertFalse(conn.status.value.recovering)
    }

    // --- attachments (plan 2, task 2.3) ---

    @Test
    fun `attach image stages the bytes for the live session`() = runBlocking {
        val listener = FakeServer(
            respond = autoRespond("""{"attached":true,"path":"/home/USER/.hermes/images/upload.png","mime":"image/png"}"""),
        )
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val path = conn.attachImage("e7d5f071", "aGVsbG8=", "photo.png")

        assertEquals("/home/USER/.hermes/images/upload.png", path)
        val frame = listener.jsonFrames.first {
            it["method"]?.jsonPrimitive?.contentOrNull == "image.attach_bytes"
        }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("aGVsbG8=", params["content_base64"]?.jsonPrimitive?.contentOrNull)
        assertEquals("photo.png", params["filename"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `detach image names the staged path`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"detached":true,"count":0}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        conn.detachImage("e7d5f071", "/staged/photo.png")

        val frame = listener.jsonFrames.first {
            it["method"]?.jsonPrimitive?.contentOrNull == "image.detach"
        }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("/staged/photo.png", params["path"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `attach file sends its data url and returns the at file reference`() = runBlocking {
        val listener = FakeServer(
            respond = autoRespond("""{"attached":true,"path":"/ws/a.pdf","ref_text":"@file:/ws/a.pdf"}"""),
        )
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val reference = conn.attachFile("e7d5f071", "data:application/pdf;base64,aGVsbG8=", "a.pdf")

        assertEquals("@file:/ws/a.pdf", reference)
        val frame = listener.jsonFrames.first {
            it["method"]?.jsonPrimitive?.contentOrNull == "file.attach"
        }
        val params = frame["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("data:application/pdf;base64,aGVsbG8=", params["data_url"]?.jsonPrimitive?.contentOrNull)
        assertEquals("a.pdf", params["name"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `the largest inline file fits in one socket message`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"ref_text":"@file:/ws/a.bin"}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        val bytes = ByteArray(AttachmentSizeLimit.INLINE_MAXIMUM_MEGABYTES * 1024 * 1024)
        val dataUrl = "data:application/octet-stream;base64," + java.util.Base64.getEncoder().encodeToString(bytes)

        assertEquals("@file:/ws/a.bin", conn.attachFile("e7d5f071", dataUrl, "a.bin"))
        assertEquals(SocketState.Open, conn.state.value)
    }

    /** A signed-in host with the file routes: [attached] answers `file.attach`, [calls] keeps what the file routes hear. */
    private inner class UploadHost(
        attached: String,
        uploadCode: Int = 200,
        profiles: String = """{"name":"work","path":"/h/profiles/work"},{"name":"default","path":"/h"}""",
        duringUpload: (UploadHost) -> Unit = {},
    ) {
        val calls = CopyOnWriteArrayList<String>()
        val listener = FakeServer(respond = autoRespond(attached))
        val conn = connection(delays = { 300 })

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path.startsWith("/api/ws")) return MockResponse().withWebSocketUpgrade(listener)
                    if (path.startsWith("/api/files")) calls += request.method + " " + path + "\n" + request.body.readUtf8()
                    if (path == "/api/profiles") return MockResponse().setBody("""{"profiles":[$profiles]}""")
                    if (path != "/api/files/upload-stream") return MockResponse().setBody("""{"ok":true}""")
                    duringUpload(this@UploadHost)
                    return MockResponse().setResponseCode(uploadCode).setBody("""{"ok":true}""")
                }
            }
        }

        suspend fun upload(name: String): String? {
            conn.signIn(tokenCreds())
            val file = java.io.File.createTempFile("clip", ".mp4").apply { writeText("the bytes"); deleteOnExit() }
            return conn.uploadFile("e7d5f071", file, name)
        }

        /** The folder the upload named, under [home]. */
        fun folder(home: String): String = Regex("$home/attachments/conduit-[0-9a-f-]{36}(?=/)").find(calls.first())!!.value
        fun routes(): List<String> = calls.map { it.lineSequence().first() }
    }

    @Test
    fun `a large file is uploaded over http, attached by its path and its spare copy deleted`() = runBlocking {
        val host = UploadHost("""{"ref_text":"@file:`/h/attachments/my clip.mp4`","uploaded":true}""")

        assertEquals("@file:`/h/attachments/my clip.mp4`", host.upload("my clip.mp4"))

        val folder = host.folder("/h")
        assertEquals(listOf("POST /api/files/upload-stream", "DELETE /api/files"), host.routes())
        assertTrue(host.calls[0], host.calls[0].contains("$folder/my clip.mp4") && host.calls[0].contains("the bytes"))
        assertEquals("""{"path":"$folder","recursive":true}""", host.calls[1].substringAfter("\n"))
        val params = host.listener.jsonFrames.single { it["method"]?.jsonPrimitive?.contentOrNull == "file.attach" }["params"]!!.jsonObject
        assertEquals("e7d5f071", params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("$folder/my clip.mp4", params["path"]?.jsonPrimitive?.contentOrNull)
        assertNull(params["data_url"])
    }

    @Test
    fun `an upload the chat refers to in place is kept`() = runBlocking {
        val host = UploadHost("""{"ref_text":"@file:.hermes/attachments/up/a.zip","uploaded":false}""")

        assertEquals("@file:.hermes/attachments/up/a.zip", host.upload("a.zip"))
        assertEquals(listOf("POST /api/files/upload-stream"), host.routes())
    }

    @Test
    fun `a refused upload leaves nothing on the host and is not attached`() = runBlocking {
        val host = UploadHost("{}", uploadCode = 413)

        val refusal = runCatching { host.upload("a.zip") }.exceptionOrNull()

        assertEquals(413, (refusal as DashboardHttpException).status)
        assertEquals(listOf("POST /api/files/upload-stream", "DELETE /api/files"), host.routes())
        assertFalse("file.attach" in methods())
    }

    @Test
    fun `an upload that outlasts its socket is attached on the next one`() = runBlocking {
        val host = UploadHost("""{"ref_text":"@file:/h/attachments/a.zip","uploaded":true}""", duringUpload = {
            it.conn.networkChanged()
        })

        assertEquals("@file:/h/attachments/a.zip", host.upload("a.zip"))
    }

    @Test
    fun `a server that lists only its own profile takes the upload there`() = runBlocking {
        val host = UploadHost("""{"ref_text":"@file:a.zip","uploaded":true}""", profiles = """{"name":"work","path":"/h/profiles/work"}""")

        assertEquals("@file:a.zip", host.upload("a.zip"))
        assertTrue(host.folder("/h/profiles/work").isNotEmpty())
    }

    @Test
    fun `live vault save_login request emits event and answers with value result frame`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val frame = """
            {"jsonrpc":"2.0","id":"srq-vault-1","method":"vault.save_login",
             "params":{"session_id":"e7d5f071","origin":"https://login.getsling.com","site":"getsling.com"}}
        """.trimIndent()
        val event = waitForEvent(listener, conn, frame) { it is StreamEvent.InputPromptRequest }
            as StreamEvent.InputPromptRequest

        assertEquals("e7d5f071", event.sessionId)
        assertEquals("srq-vault-1", event.activity.requestId)
        assertEquals(app.conduit.android.proto.InputPromptKind.VaultSaveLogin, event.activity.kind)
        assertEquals("https://login.getsling.com", event.activity.origin)
        assertEquals("login.getsling.com", event.activity.site)
        assertTrue(listener.jsonFrames.none { it["error"] != null })

        val payload = app.conduit.android.proto.InputPromptActivity.loginAnswer("alice@example.com", "s3cr3t")!!
        conn.respondToInputPrompt("srq-vault-1", payload)

        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "srq-vault-1" && it["method"] == null }) {
                delay(10)
            }
        }
        val reply = listener.jsonFrames.first { it["id"]?.jsonPrimitive?.contentOrNull == "srq-vault-1" && it["method"] == null }
        assertEquals(payload, reply["result"]?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull)
        assertNull(reply["error"])
    }

    @Test
    fun `malformed vault save_login without origin is refused with -32601`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","id":"srq-bad-vault","method":"vault.save_login","params":{"session_id":"e7d5f071","site":"getsling.com"}}""",
        )

        withTimeout(5_000) {
            while (listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "srq-bad-vault" }) delay(10)
        }
        val reply = listener.jsonFrames.first { it["id"]?.jsonPrimitive?.contentOrNull == "srq-bad-vault" }
        assertEquals(-32601, reply["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toInt())
    }

    @Test
    fun `resume restores unanswered vault prompts from open_requests`() = runBlocking {
        val resumeResult = """
            {"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":true,"messages":[],
             "open_requests":[
               {"id":"srq-v1","method":"vault.save_login","params":{"session_id":"e7d5f071","origin":"https://login.getsling.com","site":"ignored.example"}},
               {"id":"srq-v2","method":"vault.code","params":{"session_id":"e7d5f071","site":"login.getsling.com"}}
             ]}
        """.trimIndent()
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val resumed = conn.resume("20261201_102828_12a6b6")

        assertEquals(2, resumed.pendingInputPrompts.size)
        assertEquals("srq-v1", resumed.pendingInputPrompts[0].requestId)
        assertEquals("login.getsling.com", resumed.pendingInputPrompts[0].site)
        assertEquals("srq-v2", resumed.pendingInputPrompts[1].requestId)
        assertEquals(app.conduit.android.proto.InputPromptKind.VaultCode, resumed.pendingInputPrompts[1].kind)
    }

    @Test
    fun `a resume brings back an open connect card and its answers name the chat and its profile`() = runBlocking {
        val resumeResult = """
            {"session_id":"live-9","resumed":"stored-9","running":true,"messages":[],
             "pending_connection":{"op_id":"op1","seq":2,"targets":[{"name":"gmail","kind":"connector","action":"connect","state":"pending"}]}}
        """.trimIndent()
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        assertEquals("op1", conn.resume("stored-9", "work").pendingConnection?.opId)
        listOf(
            ConnectionAnswer.Approve("github", mapOf("TOKEN" to "ghp_x", "HOST" to " ")),
            ConnectionAnswer.Skip("gmail"),
            ConnectionAnswer.Continue,
            ConnectionAnswer.NewPage("gmail"),
            ConnectionAnswer.PageClosed,
        ).forEach { conn.answerConnection("op1", "live-9", it) }

        val sent = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull.orEmpty().startsWith("connect") }
        val chat = """"owner":{"type":"session","session_id":"live-9"},"profile":"work"}"""
        assertEquals(
            listOf(
                """connection.respond {"op_id":"op1","result":{"targets":[{"name":"github","status":"approved","env":{"TOKEN":"ghp_x"}}]},$chat""",
                """connection.respond {"op_id":"op1","result":{"targets":[{"name":"gmail","status":"skipped"}]},$chat""",
                """connection.respond {"op_id":"op1","result":{"settled_by":"continue"},$chat""",
                """connectors.connect {"connectors":["gmail"],"reconnect":true,$chat""",
                """connectors.operation.wake {"op_id":"op1",$chat""",
            ),
            sent.map { "${it["method"]!!.jsonPrimitive.content} ${it["params"]}" },
        )
    }

    @Test
    fun `the dock's read and actions name the live chat`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"session_id":"live-9","resumed":"stored-9","messages":[],"control":{"goal":{"title":"Ship it"}}}"""))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())
        conn.resume("stored-9", "work")

        assertEquals("Ship it", conn.sessionControl("stored-9")?.goal?.title)
        conn.runSessionControl("stored-9", SessionControlAction.LoopStop)
        conn.runSessionControl("stored-9", SessionControlAction.SubgoalRemove, 2)

        assertEquals(
            listOf(
                """session.control.read {"session_id":"live-9","profile":"work"}""",
                """session.control {"session_id":"live-9","action":"loop.stop","profile":"work"}""",
                """session.control {"session_id":"live-9","action":"subgoal.remove","args":{"index":2},"profile":"work"}""",
            ),
            listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull.orEmpty().startsWith("session.control") }
                .map { "${it["method"]!!.jsonPrimitive.content} ${it["params"]}" },
        )
    }

    @Test
    fun `display install sudo server request records pending state, responds, and handles cancel`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val received = Channel<BotScreenEvent>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { conn.botScreenEvents.collect { received.send(it) } }
        try {
            listener.awaitSocket().send(
                """{"jsonrpc":"2.0","id":"sudo-1","method":"display.install.sudo","params":{"profile_key":"pk-ann"}}""",
            )
            val req = withTimeout(5_000) { received.receive() }
            assertEquals(BotScreenEvent.SudoRequested("sudo-1", "pk-ann"), req)
            assertEquals(mapOf("sudo-1" to "pk-ann"), conn.pendingDisplaySudoRequests())

            assertTrue(conn.respondToDisplaySudo("sudo-1", "hunter2"))
            assertTrue(conn.pendingDisplaySudoRequests().isEmpty())
            withTimeout(5_000) {
                while (listener.jsonFrames.none { it["id"]?.jsonPrimitive?.contentOrNull == "sudo-1" && it["method"] == null }) {
                    delay(10)
                }
            }
            val reply = listener.jsonFrames.first { it["id"]?.jsonPrimitive?.contentOrNull == "sudo-1" && it["method"] == null }
            assertEquals("hunter2", reply["result"]?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull)

            // Second sudo request cancelled by server request.cancel frame.
            listener.awaitSocket().send(
                """{"jsonrpc":"2.0","id":"sudo-2","method":"display.install.sudo","params":{"profile_key":"pk-ann"}}""",
            )
            assertEquals(BotScreenEvent.SudoRequested("sudo-2", "pk-ann"), withTimeout(5_000) { received.receive() })
            listener.awaitSocket().send(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"request.cancel","payload":{"id":"sudo-2"}}}""",
            )
            assertEquals(BotScreenEvent.SudoCancelled("sudo-2"), withTimeout(5_000) { received.receive() })
            assertTrue(conn.pendingDisplaySudoRequests().isEmpty())
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `display stream frames emit BotScreenEvent Display and session resume replays open sudo`() = runBlocking {
        val resumeResult = """
            {"session_id":"e7d5f071","resumed":"20261201_102828_12a6b6","running":true,"messages":[],
             "open_requests":[
               {"id":"sudo-replay-1","method":"display.install.sudo","params":{"profile_key":"pk-bob"}}
             ]}
        """.trimIndent()
        val listener = FakeServer(respond = autoRespond(resumeResult))
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds())

        val received = Channel<BotScreenEvent>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { conn.botScreenEvents.collect { received.send(it) } }
        try {
            listener.awaitSocket().send(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"display.lease","payload":{"profile_key":"pk-bob","lease":{"holder":"human","epoch":2}}}}""",
            )
            val displayEvt = withTimeout(5_000) { received.receive() } as BotScreenEvent.Display
            assertEquals("display.lease", displayEvt.type)
            assertEquals("pk-bob", displayEvt.payload["profile_key"]?.jsonPrimitive?.contentOrNull)

            conn.resume("20261201_102828_12a6b6")
            val replayed = withTimeout(5_000) { received.receive() }
            assertEquals(BotScreenEvent.SudoRequested("sudo-replay-1", "pk-bob"), replayed)
            assertEquals("pk-bob", conn.pendingDisplaySudoRequests()["sudo-replay-1"])

            // display.install.done clears any unanswered pendingDisplaySudo entries for that profile_key.
            listener.awaitSocket().send(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"display.install.done","payload":{"profile_key":"pk-bob","code":0}}}""",
            )
            val doneEvt = withTimeout(5_000) { received.receive() } as BotScreenEvent.Display
            assertEquals("display.install.done", doneEvt.type)
            assertTrue(conn.pendingDisplaySudoRequests().isEmpty())
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `inboxList, inboxMarkRead, and gateway ready change_events work over profile-scoped RPC`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            val result = when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "inbox.list" -> """{"items":[{"session_id":"cron-1","job_id":"j1","job_name":"Brief","delivered_at":1765000000.5,"preview":"Done","unread":true,"running":false}],"unread_count":1}"""
                "inbox.read" -> """{"unread":false}"""
                else -> "{}"
            }
            """{"jsonrpc":"2.0","id":$id,"result":$result}"""
        }
        enqueueWs(listener)
        val conn = connection()
        conn.signIn(tokenCreds().copy(profile = "ops"))

        listener.awaitSocket().send(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"change_events":true}}}""",
        )
        withTimeout(5_000) { while (!conn.sendsChangeEvents) delay(10) }

        val listed = conn.inboxList(limit = 500)
        assertEquals(1, listed.unreadCount)
        assertEquals("cron-1", listed.items.single().sessionId)
        val listParams = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "inbox.list" }["params"]!!.jsonObject
        assertEquals(HermesInboxListResponse.DEFAULT_LIMIT, listParams["limit"]?.jsonPrimitive?.int)
        assertEquals("ops", listParams["profile"]?.jsonPrimitive?.contentOrNull)

        val unreadAfter = conn.inboxMarkRead("cron-1", read = true)
        assertFalse(unreadAfter)
        val readParams = listener.jsonFrames.first { it["method"]?.jsonPrimitive?.contentOrNull == "inbox.read" }["params"]!!.jsonObject
        assertEquals("cron-1", readParams["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, readParams["read"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("ops", readParams["profile"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `ensureConnecting resumes on cold start but never resurrects credentials after signOut`() = runBlocking {
        val creds = tokenCreds()
        store.save(creds)
        enqueueWs(FakeServer(respond = autoRespond()))
        val conn = connection(delays = { 10 })

        conn.ensureConnecting()
        withTimeout(5_000) { conn.state.first { it == SocketState.Open } }
        assertEquals(creds, store.load())

        conn.signOut()
        assertEquals(SocketState.Closed, conn.state.value)
        assertNull(store.load())

        // Even a background caller holding a stale Credentials snapshot loaded before signOut cannot resurrect it.
        conn.ensureConnecting { creds }
        delay(150)
        assertEquals(SocketState.Closed, conn.state.value)
        assertNull(store.load())
    }

    @Test
    fun `openSocketGeneration binds outbox resume and send to the active dashboard socket`() = runBlocking {
        val firstWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        val conn = connection(delays = { 10 })
        conn.signIn(tokenCreds())

        val genA = conn.openSocketGeneration(baseUrl())
        assertNotNull(genA)
        assertNull(conn.openSocketGeneration("https://other.example"))

        // Switch/re-sign-in opens a new socket generation; calls pinned to genA fail before writing.
        val secondWs = FakeServer(respond = autoRespond())
        enqueueWs(secondWs)
        conn.signIn(tokenCreds())
        val genB = conn.openSocketGeneration(baseUrl())
        assertNotNull(genB)
        assertTrue(genB!! > genA!!)

        var err: app.conduit.android.net.RpcSocketClosedException? = null
        try {
            conn.send("e7d5f071", "stale prompt", expectedGeneration = genA)
        } catch (e: app.conduit.android.net.RpcSocketClosedException) {
            err = e
        }
        assertEquals("connection changed", err?.message)
        assertTrue(secondWs.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" })

        conn.send("e7d5f071", "fresh prompt", expectedGeneration = genB)
        assertEquals(1, secondWs.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" })
    }

    @Test
    fun `vault calls name their profile and go only to their own dashboard while it is in use`() = runBlocking {
        val ws = FakeServer(respond = autoRespond("""{"id":"n1"}"""))
        enqueueWs(ws)
        val conn = connection()
        conn.signIn(tokenCreds().copy(profile = "work"))
        fun vaultCalls() = ws.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull?.startsWith("vault.") == true }

        conn.credentialVault(baseUrl(), "work", null).unlock("keywarden", "made up")
        assertEquals("""{"name":"keywarden","password":"made up","profile":"work"}""", vaultCalls().single()["params"].toString())

        // Another profile's or dashboard's page: refused before anything typed is sent.
        listOf(baseUrl() to "default", "https://other.example" to "work").forEach { (dashboard, profile) ->
            assertTrue(runCatching { conn.credentialVault(dashboard, profile, null).unlock("keywarden", "made up") }.isFailure)
        }
        conn.switchProfile(tokenCreds())
        assertTrue(runCatching { conn.credentialVault(baseUrl(), "work", null).unlock("keywarden", "made up") }.isFailure)
        assertEquals(1, vaultCalls().size)
        conn.credentialVault(baseUrl(), "default", null).lock("keywarden")
        assertEquals("""{"name":"keywarden","profile":"default"}""", vaultCalls().last()["params"].toString())
    }

    @Test
    fun `widget session calls are fenced to the dashboard socket generation`() = runBlocking {
        val ws = FakeServer(respond = autoRespond("""{"session_id":"s1","stored_session_id":"s1"}"""))
        enqueueWs(ws)
        val conn = connection(delays = { 10 })
        conn.signIn(tokenCreds())
        val gen = conn.openSocketGeneration(baseUrl())!!

        assertEquals("s1", conn.createSession(expectedGeneration = gen).live)
        conn.sendPromptResult("s1", "hello", expectedGeneration = gen)
        conn.renameSession("s1", "Widget", expectedGeneration = gen)
        assertEquals(1, ws.jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" })

        // A stale generation is refused before anything is sent.
        val before = ws.jsonFrames.size
        val failed = runCatching { conn.createSession(expectedGeneration = gen + 1) }
        assertTrue(failed.exceptionOrNull() is app.conduit.android.net.RpcSocketClosedException)
        assertEquals(before, ws.jsonFrames.size)
    }

    @Test
    fun `widget prompt stops when the dashboard switches while it waits for a connection`() = runBlocking {
        val scopeA = baseUrl()
        val serverB = MockWebServer()
        serverB.start()
        try {
            val wsB = FakeServer(respond = autoRespond("""{"session_id":"s1","stored_session_id":"s1"}"""))
            serverB.enqueue(MockResponse().withWebSocketUpgrade(wsB))
            val conn = connection(delays = { 10 })
            // The widget lives on dashboard A; nothing is connected yet, so the prompt waits for a socket.
            val result = async {
                app.conduit.android.launch.AgentWidgetPrompt.runFull(conn, scopeA, "Make a widget", "default", "Widget", timeoutMs = 5_000) { true }
            }
            delay(50)
            // The person signs in to dashboard B while the prompt is still waiting.
            conn.signIn(Credentials(baseUrl = serverB.url("/").toString().trimEnd('/'), mode = AuthMode.Token("b"), profile = "default"))
            assertNull(result.await())
            // Dashboard B never received the widget's session or prompt.
            val methods = wsB.jsonFrames.mapNotNull { it["method"]?.jsonPrimitive?.contentOrNull }
            assertTrue(methods.none { it == "session.create" || it == "session.mutate" || it == "prompt.submit" })
        } finally {
            runCatching { serverB.shutdown() }
        }
    }

    @Test
    fun `widget transcript reads stay on the saved dashboard after a switch`() = runBlocking {
        val pathsA = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                pathsA += request.path.orEmpty()
                return if (request.path?.startsWith("/api/ws") == true) MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                else MockResponse().setBody("""{"messages":[]}""")
            }
        }
        val serverB = MockWebServer()
        serverB.start()
        try {
            val pathsB = CopyOnWriteArrayList<String>()
            serverB.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    pathsB += request.path.orEmpty()
                    return if (request.path?.startsWith("/api/ws") == true) MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                    else MockResponse().setBody("""{"messages":[]}""")
                }
            }
            val conn = connection(delays = { 10 })
            conn.signIn(tokenCreds())
            val scopeA = baseUrl()
            conn.sessionMessages("s1", "ada", dashboardScope = scopeA)
            assertTrue(pathsA.any { it.startsWith("/api/sessions/s1/messages") })

            // After a switch to B, a transcript read pinned to A is refused instead of reaching B.
            conn.signIn(Credentials(baseUrl = serverB.url("/").toString().trimEnd('/'), mode = AuthMode.Token("b"), profile = "default"))
            pathsB.clear()
            val failed = runCatching { conn.sessionMessages("s1", "ada", dashboardScope = scopeA) }
            assertTrue(failed.exceptionOrNull() is app.conduit.android.net.RpcSocketClosedException)
            assertTrue(pathsB.none { it.startsWith("/api/sessions/") })
        } finally {
            runCatching { serverB.shutdown() }
        }
    }

    @Test
    fun `openSocketGeneration stays null while tentative sign-in to another dashboard is in flight`() = runBlocking {
        val wsA = FakeServer(respond = autoRespond())
        enqueueWs(wsA)
        val conn = connection(delays = { 10 })
        conn.signIn(tokenCreds())
        val scopeA = baseUrl()
        assertNotNull(conn.openSocketGeneration(scopeA))

        val serverB = MockWebServer()
        serverB.start()
        try {
            val wsB = FakeServer(respond = autoRespond())
            val ticketGate = CompletableDeferred<Unit>()
            serverB.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path.startsWith("/api/auth/ws-ticket") -> {
                            runBlocking { ticketGate.await() }
                            MockResponse().setResponseCode(401)
                        }
                        path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(wsB)
                        else -> MockResponse().setBody("""{"ok":true}""")
                    }
                }
            }
            val scopeB = serverB.url("/").toString().trimEnd('/')
            val signInB = async {
                runCatching {
                    conn.signIn(Credentials(baseUrl = scopeB, mode = AuthMode.CookieSession("session=b"), profile = "default"))
                }
            }
            // Wait until signIn(B) is in-flight; openSocketGeneration(A) must be null during tentative switch.
            withTimeout(5_000) {
                while (conn.openSocketGeneration(scopeA) != null) delay(5)
            }
            assertNull(conn.openSocketGeneration(scopeA))
            assertNull(conn.openSocketGeneration(scopeB))

            // Failed sign-in B before opening a new socket restores A's still-open socket binding.
            ticketGate.complete(Unit)
            assertTrue(signInB.await().isFailure)
            assertNotNull(conn.openSocketGeneration(scopeA))
            assertNull(conn.openSocketGeneration(scopeB))
            // B's refusal must not send the person out of A.
            assertNull(conn.lastError.value)
        } finally {
            runCatching { serverB.shutdown() }
        }
    }

    @Test
    fun `terminal auth failure blocks ensureConnecting from looping on the same saved credentials`() = runBlocking {
        val firstWs = FakeServer(respond = autoRespond())
        var ticketCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/ws-ticket") -> {
                        ticketCalls++
                        if (ticketCalls == 1) MockResponse().setBody("""{"ticket":"T1"}""")
                        else MockResponse().setResponseCode(401)
                    }
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(firstWs)
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val conn = connection(delays = { 10 })
        val creds = Credentials(baseUrl = baseUrl(), mode = AuthMode.CookieSession("session=stale"), profile = "default")
        conn.signIn(creds)
        assertFalse(conn.hasTerminalAuthError)

        // Drop socket -> reconnect hits 401 -> terminal SessionExpired stops reconnect loop.
        firstWs.closeServerSocket()
        withTimeout(5_000) {
            while (!conn.hasTerminalAuthError) delay(10)
        }
        assertEquals(AuthError.SessionExpired, conn.lastError.value)
        val callsAfterTerminal = ticketCalls

        // ensureConnecting() with the same failed credentials must NOT reconnect or clear lastError.
        conn.ensureConnecting()
        delay(150)
        assertEquals(callsAfterTerminal, ticketCalls)
        assertTrue(conn.hasTerminalAuthError)
        assertEquals(AuthError.SessionExpired, conn.lastError.value)
        assertEquals(creds, store.load())
    }

    @Test
    fun `explicit default profile on send survives switchProfile to another profile on the same socket`() = runBlocking {
        val ws = FakeServer(respond = autoRespond("""{"session_id":"live-1","resumed":"stored-1","running":false,"messages":[]}"""))
        enqueueWs(ws)
        val conn = connection(delays = { 10 })
        conn.signIn(tokenCreds().copy(profile = "default"))
        val gen = conn.openSocketGeneration(baseUrl())!!

        conn.resume("stored-1", profile = "default", expectedGeneration = gen)
        conn.switchProfile(tokenCreds().copy(profile = "work"))

        assertEquals("work", conn.dashboardProfile.value)

        // Pinned outbox send explicitly naming "default" must still send profile="default", not "work".
        conn.send("live-1", "stay in default", submissionId = "sub-default-1", expectedGeneration = gen, profile = "default")
        val submit = ws.jsonFrames.last { it["method"]?.jsonPrimitive?.contentOrNull == "prompt.submit" }
        assertEquals("default", submit["params"]?.jsonObject?.get("profile")?.jsonPrimitive?.contentOrNull)
        assertEquals("sub-default-1", submit["params"]?.jsonObject?.get("submission_id")?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `replacement sign-in at the same URL notifies onDashboardCredentialsReplaced before exposing socket`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/providers") ->
                        MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")
                    path.startsWith("/auth/password-login") || path.startsWith("/api/auth/login") ->
                        MockResponse().setResponseCode(200).addHeader("Set-Cookie", "hermes_session=ok; Path=/").setBody("""{"ok":true}""")
                    path.startsWith("/api/auth/ws-ticket") -> MockResponse().setBody("""{"ticket":"T1"}""")
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val conn = connection(delays = { 10 })
        val replacedEvents = CopyOnWriteArrayList<Pair<String, Int?>>()
        conn.onDashboardCredentialsReplaced = { scopeUrl ->
            // Must run before the new socket generation is exposed to background drains.
            replacedEvents += scopeUrl to conn.openSocketGeneration(scopeUrl)
            true
        }
        val expectedScope = normalizeDashboardScope(baseUrl())

        // Initial sign-in as alice does not fire replacement.
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("alice", "pw-1"), profile = "default"))
        assertTrue(replacedEvents.isEmpty())

        // Re-authenticating the same password username preserves that user's outbox.
        conn.signIn(Credentials(baseUrl = "${baseUrl()}/", mode = AuthMode.Password("alice", "pw-2"), profile = "default"))
        assertTrue(replacedEvents.isEmpty())

        // Replacing with a different password username fires before exposing the new socket.
        conn.signIn(Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("bob", "pw-3"), profile = "default"))
        assertEquals(listOf(expectedScope to null), replacedEvents)
        assertNotNull(conn.openSocketGeneration(expectedScope))

        // Switching auth mode class (Password -> Token) and replacing Token with a different token both fire.
        conn.signIn(tokenCreds(AuthMode.Token("tok-1")))
        conn.signIn(tokenCreds(AuthMode.Token("tok-2")))
        assertEquals(
            listOf(expectedScope to null, expectedScope to null, expectedScope to null),
            replacedEvents,
        )
        // Same token re-auth does not fire.
        conn.signIn(tokenCreds(AuthMode.Token("tok-2")))
        assertEquals(3, replacedEvents.size)
    }

    @Test
    fun `replacement sign-in via RegistryCredentialStore wipes inactive saved dashboard outbox when account changes`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/auth/providers") ->
                        MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")
                    path.startsWith("/auth/password-login") || path.startsWith("/api/auth/login") ->
                        MockResponse().setResponseCode(200).addHeader("Set-Cookie", "hermes_session=ok; Path=/").setBody("""{"ok":true}""")
                    path.startsWith("/api/auth/ws-ticket") -> MockResponse().setBody("""{"ticket":"T1"}""")
                    path.startsWith("/api/ws") -> MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                    else -> MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val serverB = MockWebServer()
        serverB.start()
        try {
            serverB.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path?.startsWith("/api/ws") == true) {
                        MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                    } else {
                        MockResponse().setBody("""{"ok":true}""")
                    }
            }
            val registry = DashboardRegistry(InMemoryRegistryStorage())
            val regStore = RegistryCredentialStore(InMemoryCredentialStore(), registry)
            val conn = Connection(regStore, client, scope, delays = { 10 }).also { connections += it }
            val replaced = CopyOnWriteArrayList<String>()
            conn.onDashboardCredentialsReplaced = { replaced += it; true }

            val urlA = baseUrl()
            val urlB = serverB.url("/").toString().trimEnd('/')
            conn.signIn(Credentials(baseUrl = urlA, mode = AuthMode.Password("alice", "pw-1")))
            conn.signIn(Credentials(baseUrl = urlB, mode = AuthMode.Token("tok-b")))
            assertTrue(replaced.isEmpty())

            // While B is active, replacing A's saved sign-in with bob still detects A's prior account and wipes A.
            conn.signIn(Credentials(baseUrl = urlA, mode = AuthMode.Password("bob", "pw-2")))
            assertEquals(listOf(normalizeDashboardScope(urlA)), replaced)
        } finally {
            runCatching { serverB.shutdown() }
        }
    }

    // --- slow-connection speedups ---

    private inner class PasswordFixture(
        val paths: CopyOnWriteArrayList<String> = CopyOnWriteArrayList(),
        val sockets: CopyOnWriteArrayList<FakeServer> = CopyOnWriteArrayList(),
        val cookies: CopyOnWriteArrayList<String> = CopyOnWriteArrayList(),
        val loginProviders: CopyOnWriteArrayList<String> = CopyOnWriteArrayList(),
        val providers: ConcurrentLinkedQueue<MockResponse> = ConcurrentLinkedQueue(),
        val logins: ConcurrentLinkedQueue<MockResponse> = ConcurrentLinkedQueue(),
        val tickets: ConcurrentLinkedQueue<MockResponse> = ConcurrentLinkedQueue(),
    ) {
        suspend fun reconnect(conn: Connection) {
            paths.clear(); loginProviders.clear()
            val rec = scope.async(start = CoroutineStart.UNDISPATCHED) { conn.reconnected.first() }
            sockets.last().closeServerSocket()
            withTimeout(5_000) { rec.await() }
        }
    }

    private fun installPasswordFixture(defaultProvider: String = "basic"): PasswordFixture = PasswordFixture().also { fx ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/api/ws")) return MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()).also(fx.sockets::add))
                fx.paths += path
                return when {
                    path.startsWith("/api/auth/providers") -> fx.providers.poll()
                        ?: MockResponse().setBody("""{"providers":[{"name":"$defaultProvider","supports_password":true}]}""")
                    path.startsWith("/auth/password-login") -> {
                        fx.loginProviders += Json.parseToJsonElement(request.body.readUtf8()).jsonObject["provider"]!!.jsonPrimitive.content
                        fx.logins.poll() ?: MockResponse().addHeader("Set-Cookie", "hermes_session=s1; Path=/")
                    }
                    path.startsWith("/api/auth/ws-ticket") -> {
                        fx.cookies += request.getHeader("Cookie").orEmpty()
                        fx.tickets.poll() ?: MockResponse().setBody("""{"ticket":"T-ok"}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
    }

    @Test
    fun `resumeSaved connects immediately without waiting for backoff delay`() = runBlocking {
        enqueueWs(FakeServer(respond = autoRespond()))
        val conn = connection(delays = { 60_000L })
        conn.resumeSaved(tokenCreds())
        withTimeout(2_000) { conn.state.first { it == SocketState.Open } }
        assertEquals(SocketState.Open, conn.state.value)
    }

    @Test
    fun `password reconnect reuses and rotates cookies then clears on signOut`() = runBlocking {
        val fx = installPasswordFixture()
        val conn = connection(delays = { 10 })
        val creds = Credentials(baseUrl(), AuthMode.Password("u", "p"), "default")
        conn.signIn(creds)
        assertEquals(listOf("/api/auth/providers", "/auth/password-login", "/api/auth/ws-ticket"), fx.paths)
        assertEquals("hermes_session=s1", fx.cookies.last())

        // First reconnect: 1 RTT and server rotates cookie to s2; second sends rotated s2.
        fx.tickets += MockResponse().setBody("""{"ticket":"T2"}""").addHeader("Set-Cookie", "hermes_session=s2; Path=/")
        fx.reconnect(conn)
        assertEquals(listOf("/api/auth/ws-ticket"), fx.paths)
        assertEquals("hermes_session=s1", fx.cookies.last())

        fx.reconnect(conn)
        assertEquals(listOf("/api/auth/ws-ticket"), fx.paths)
        assertEquals("hermes_session=s2", fx.cookies.last())

        // Sign out clears cached cookies: next sign-in performs full 3 RTTs again.
        conn.signOut(); fx.paths.clear()
        conn.signIn(creds)
        assertEquals(listOf("/api/auth/providers", "/auth/password-login", "/api/auth/ws-ticket"), fx.paths)
    }

    @Test
    fun `password reconnect falls back on 401 and reprobes on provider refusal`() = runBlocking {
        val fx = installPasswordFixture(defaultProvider = "old-auth")
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl(), AuthMode.Password("u", "p"), "default"))

        // 1) Stale cookie 401 -> falls back directly to cached provider login (no providers GET).
        fx.tickets += MockResponse().setResponseCode(401)
        fx.reconnect(conn)
        assertEquals(listOf("/api/auth/ws-ticket", "/auth/password-login", "/api/auth/ws-ticket"), fx.paths)
        assertEquals(listOf("old-auth"), fx.loginProviders)

        // 2) Stale cookie 401 + cached provider refused -> re-probes (surviving transient 502) and uses new provider.
        fx.tickets += MockResponse().setResponseCode(401)
        fx.logins += MockResponse().setResponseCode(401)
        fx.providers += MockResponse().setResponseCode(502)
        fx.providers += MockResponse().setBody("""{"providers":[{"name":"new-auth","supports_password":true}]}""")
        fx.reconnect(conn)
        assertEquals(
            listOf("/api/auth/ws-ticket", "/auth/password-login", "/api/auth/providers", "/api/auth/providers", "/auth/password-login", "/api/auth/ws-ticket"),
            fx.paths,
        )
        assertEquals(listOf("old-auth", "new-auth"), fx.loginProviders)
    }

    @Test
    fun `password reconnect preserves cached cookies on rate limit`() = runBlocking {
        val fx = installPasswordFixture()
        val conn = connection(delays = { 10 })
        conn.signIn(Credentials(baseUrl(), AuthMode.Password("u", "p"), "default"))

        fx.tickets += MockResponse().setResponseCode(429)
        fx.reconnect(conn)
        assertEquals(listOf("/api/auth/ws-ticket", "/api/auth/ws-ticket"), fx.paths)
    }

    @Test
    fun `sessions fetches chat and cron pages in parallel and keeps chats when cron fails`() = runBlocking {
        val chatArrived = CompletableDeferred<Unit>()
        val cronArrived = CompletableDeferred<Unit>()
        val ws = FakeServer(respond = autoRespond())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/api/ws")) return MockResponse().withWebSocketUpgrade(ws)
                if (!path.startsWith("/api/profiles/sessions")) return MockResponse().setResponseCode(404)
                val isCron = path.contains("source=cron")
                (if (isCron) cronArrived else chatArrived).complete(Unit)
                // Both requests must be in flight together or this times out.
                runBlocking { withTimeout(3_000) { (if (isCron) chatArrived else cronArrived).await() } }
                return if (isCron) MockResponse().setResponseCode(500).setBody("""{"detail":"cron down"}""")
                else MockResponse().setBody("""{"sessions":[{"id":"chat-1","profile":"default","message_count":1,"title":"Hello","source":"desktop"}]}""")
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds())

        val result = withTimeout(5_000) { conn.sessions() }
        assertEquals(listOf("chat-1"), result.map { it.id })
    }

    @Test
    fun `replacement sign-in aborts without committing credentials when durable outbox revocation fails`() = runBlocking {
        val fx = installPasswordFixture()
        val conn = connection(delays = { 10 })
        val alice = Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("alice", "pw-1"), profile = "default")
        val bob = Credentials(baseUrl = baseUrl(), mode = AuthMode.Password("bob", "pw-2"), profile = "default")
        conn.signIn(alice)
        assertEquals(alice, store.load())

        conn.onDashboardCredentialsReplaced = { false }
        val err = runCatching { conn.signIn(bob) }.exceptionOrNull()
        assertTrue("failed revocation must reject replacement sign-in with IOException", err is java.io.IOException)
        assertEquals("previous account credentials must remain stored", alice, store.load())
        assertNull("rejected replacement socket must not be exposed", conn.openSocketGeneration(baseUrl()))

        // PasswordAuthCache was cleared: retrying bob after revocation succeeds runs a full fresh login.
        conn.onDashboardCredentialsReplaced = { true }
        fx.paths.clear()
        conn.signIn(bob)
        assertEquals(bob, store.load())
        assertTrue(fx.paths.contains("/auth/password-login"))
        assertNotNull(conn.openSocketGeneration(baseUrl()))
    }

    @Test
    fun `in-flight reconnect auth failure does not reject newly edited Cloudflare Access credentials`() = runBlocking {
        val oldAttemptStarted = CompletableDeferred<Unit>()
        val releaseOldAttempt = CompletableDeferred<Unit>()
        val firstWs = FakeServer(respond = autoRespond())
        val secondWs = FakeServer(respond = autoRespond())
        val wsCount = java.util.concurrent.atomic.AtomicInteger(0)
        val seenClientIds = CopyOnWriteArrayList<String>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val cfId = request.getHeader("CF-Access-Client-Id").orEmpty()
                if (path.startsWith("/api/auth/ws-ticket")) {
                    seenClientIds += cfId
                    if (cfId == "old-id" && wsCount.get() >= 1) {
                        oldAttemptStarted.complete(Unit)
                        runBlocking { withTimeout(5_000) { releaseOldAttempt.await() } }
                        return MockResponse().setResponseCode(401)
                    }
                    return MockResponse().setBody("""{"ticket":"T-ok"}""")
                }
                if (path.startsWith("/api/ws")) {
                    val n = wsCount.incrementAndGet()
                    return MockResponse().withWebSocketUpgrade(if (n == 1) firstWs else secondWs)
                }
                return MockResponse().setBody("""{"ok":true}""")
            }
        }

        val cfClient = client.newBuilder()
            .addInterceptor(app.conduit.android.net.CloudflareAccessInterceptor { app.conduit.android.net.CloudflareAccessHolder.current })
            .build()
        val conn = Connection(store, cfClient, scope, delays = { 10 }).also { connections += it }
        val initial = Credentials(
            baseUrl = baseUrl(),
            mode = AuthMode.CookieSession("session=ok"),
            cfClientId = "old-id",
            cfClientSecret = "old-secret",
        )
        conn.signIn(initial)

        val reconnected = scope.async(start = CoroutineStart.UNDISPATCHED) { conn.reconnected.first() }
        firstWs.closeServerSocket()
        withTimeout(5_000) { oldAttemptStarted.await() }

        // User edits Cloudflare Access while the old reconnect attempt is still in flight.
        conn.updateCloudflareAccess("new-id", "new-secret")
        releaseOldAttempt.complete(Unit)

        // Old 401 must NOT mark new-id as terminally rejected; reconnect succeeds with new-id.
        withTimeout(5_000) { reconnected.await() }
        assertFalse(conn.hasTerminalAuthError)
        assertNull(conn.lastError.value)
        assertEquals("new-id", store.load()?.cfClientId)
        assertTrue(seenClientIds.contains("new-id"))
        assertNotNull("openSocketGeneration must already be committed when reconnected emits", conn.openSocketGeneration(baseUrl()))
    }

    @Test
    fun `openSocketGeneration is committed before onSignedIn and reconnected fire`() = runBlocking {
        val firstWs = FakeServer(respond = autoRespond())
        val secondWs = FakeServer(respond = autoRespond())
        enqueueWs(firstWs)
        enqueueWs(secondWs)

        val conn = connection(delays = { 10 })
        val signInGens = CopyOnWriteArrayList<Int?>()
        conn.onSignedIn = { scopeUrl -> signInGens += conn.openSocketGeneration(scopeUrl) }

        conn.signIn(tokenCreds())
        assertEquals(1, signInGens.size)
        assertNotNull("openSocketGeneration must be committed when onSignedIn fires", signInGens.single())

        val reconnectGen = CompletableDeferred<Int?>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            conn.reconnected.first()
            reconnectGen.complete(conn.openSocketGeneration(baseUrl()))
        }
        firstWs.closeServerSocket()
        val gen = withTimeout(5_000) { reconnectGen.await() }
        job.cancel()
        assertNotNull("openSocketGeneration must be committed when reconnected fires", gen)
        assertTrue(gen!! > signInGens.single()!!)
    }

    // --- session-scoped model and reasoning (#369) ---

    @Test
    fun `setSessionModel on legacy gateway uses config set with --session and confirm_expensive_model`() = runBlocking {
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            if (frame["method"]?.jsonPrimitive?.contentOrNull != "config.set") return@FakeServer """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            when (calls.incrementAndGet()) {
                1 -> """{"jsonrpc":"2.0","id":$id,"result":{"confirm_required":true,"warning":"Expensive!"}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{"value":"claude-opus-4 --provider anthropic --session","deferred":true}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection().apply { signIn(tokenCreds()) }

        val first = conn.setSessionModel("live-1", "anthropic", "claude-opus-4", confirmed = false)
        assertTrue(first.confirmRequired)
        assertEquals("Expensive!", first.confirmMessage)

        val second = conn.setSessionModel("live-1", "anthropic", "claude-opus-4", confirmed = true)
        assertFalse(second.confirmRequired)
        assertTrue(second.deferred)
        assertEquals("claude-opus-4", second.model)

        val frames = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "config.set" }
        assertEquals(2, frames.size)
        val p1 = frames[0]["params"]!!.jsonObject
        assertEquals("model", p1["key"]?.jsonPrimitive?.contentOrNull)
        assertEquals("live-1", p1["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("claude-opus-4 --provider anthropic --session", p1["value"]?.jsonPrimitive?.contentOrNull)
        assertNull(p1["confirm_expensive_model"])
        assertEquals("true", frames[1]["params"]!!.jsonObject["confirm_expensive_model"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `setSessionModel on authority socket uses session mutate with generation fence and confirm token`() = runBlocking {
        val mutateCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "session.resume" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"live-1","resumed":"stored-1","running":false,"revision":4,"execution_generation":2,"messages":[],"info":{"model":"claude-sonnet-4","provider":"anthropic","reasoning_effort":""}}}"""
                "session.mutate" -> if (mutateCalls.incrementAndGet() == 1) {
                    """{"jsonrpc":"2.0","id":$id,"result":{"target_model":"claude-opus-4","confirm_required":true,"confirm_message":"Confirm Opus?","confirm":"tok-abc","revision":4}}"""
                } else {
                    """{"jsonrpc":"2.0","id":$id,"result":{"model":"claude-opus-4","deferred":false,"revision":5,"execution_generation":2}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection().apply { signIn(tokenCreds()) }
        listener.awaitSocket().send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""")
        withTimeout(5_000) { while (!conn.speaksSessionAuthority) delay(10) }

        val resumed = conn.resume("stored-1")
        assertEquals(Triple("claude-sonnet-4", "anthropic", "none"), Triple(resumed.model, resumed.provider, resumed.reasoningEffort))

        val first = conn.setSessionModel("live-1", "anthropic", "claude-opus-4", confirmed = false)
        assertTrue(first.confirmRequired)
        assertEquals("Confirm Opus?", first.confirmMessage)
        val second = conn.setSessionModel("live-1", "anthropic", "claude-opus-4", confirmed = true)
        assertFalse(second.confirmRequired)
        assertEquals("claude-opus-4", second.model)

        assertTrue(listener.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "config.set" })
        val mutates = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" }
        assertEquals(2, mutates.size)
        val p1 = mutates[0]["params"]!!.jsonObject
        assertEquals("model", p1["operation"]?.jsonPrimitive?.contentOrNull)
        assertEquals(4, p1["expected_revision"]?.jsonPrimitive?.int)
        assertEquals(2, p1["expected_generation"]?.jsonPrimitive?.int)
        assertNull(p1["payload"]!!.jsonObject["confirm"])
        assertEquals("tok-abc", mutates[1]["params"]!!.jsonObject["payload"]!!.jsonObject["confirm"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `setSessionModel falls back to session mutate on use_session_mutation_model, setSessionReasoning and SessionRuntime work`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "config.set" -> if (frame["params"]!!.jsonObject["key"]?.jsonPrimitive?.contentOrNull == "model") {
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"use_session_mutation_model","data":{"reason":"use_session_mutation_model"}}}"""
                } else {
                    """{"jsonrpc":"2.0","id":$id,"result":{"value":"xhigh"}}"""
                }
                "session.mutate" -> """{"jsonrpc":"2.0","id":$id,"result":{"model":"gpt-5","revision":2}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        enqueueWs(listener)
        val conn = connection().apply { signIn(tokenCreds()) }

        assertEquals("gpt-5", conn.setSessionModel("live-1", "openai", "gpt-5").model)
        conn.setSessionReasoning("live-1", "xhigh")

        val reasoningParams = listener.jsonFrames.last { it["method"]?.jsonPrimitive?.contentOrNull == "config.set" }["params"]!!.jsonObject
        assertEquals("reasoning", reasoningParams["key"]?.jsonPrimitive?.contentOrNull)
        assertEquals("live-1", reasoningParams["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("xhigh", reasoningParams["value"]?.jsonPrimitive?.contentOrNull)

        // Separate bot profile chats carry their profile via sessionProfiles on both model & reasoning RPCs.
        conn.resume("stored-bot", profile = "research")
        conn.setSessionReasoning("stored-bot", "low")
        val botParams = listener.jsonFrames.last { it["method"]?.jsonPrimitive?.contentOrNull == "config.set" }["params"]!!.jsonObject
        assertEquals("research", botParams["profile"]?.jsonPrimitive?.contentOrNull)

        val collected = CopyOnWriteArrayList<StreamEvent>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { conn.events.collect { collected += it } }
        listener.awaitSocket().send("""{"jsonrpc":"2.0","method":"event","params":{"type":"session.info","session_id":"live-1","payload":{"model":"claude-opus-4","provider":"anthropic","reasoning_effort":"high"}}}""")
        withTimeout(5_000) { while (collected.none { it is StreamEvent.SessionRuntime }) delay(10) }
        job.cancel()
        assertEquals(StreamEvent.SessionRuntime("live-1", "claude-opus-4", "anthropic", "high", fromUsage = false), collected.filterIsInstance<StreamEvent.SessionRuntime>().single())
    }

    @Test
    fun `Direct polls the waiting feed for each bot on a cold wake`() = runBlocking {
        store.save(tokenCreds())
        val conn = connection()
        val feeds = mutableMapOf<String, String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val body = when (url.encodedPath) {
                    "/api/plugins/conduit_push/capabilities" -> """{"ok":true,"capabilities":["dashboard-profiles"]}"""
                    DirectHostPushWatcher.WAITING_PATH -> {
                        // /waiting reads only profile. An unknown parameter leaves it on default.
                        val row = feeds[url.queryParameter("profile") ?: "default"].orEmpty()
                        """{"waiting":[],"replies":[$row],"now":4}"""
                    }
                    else -> "{}"
                }
                return MockResponse().setBody(body)
            }
        }
        val alerts = mutableListOf<Pair<String?, String?>>()
        val watcher = DirectHostPushWatcher(
            dashboard = DashboardRequest { method, path, profile, query, body ->
                conn.dashboardPluginRequest(method, path, profile, query, body)
            },
            activeProfile = { "default" },
            ringProfiles = { listOf("default", "b") },
            isSignedIn = { true },
            ensureCapabilities = { conn.refreshPluginCapabilities() },
            memory = DirectPollMemory(InMemoryPushStore()),
            readReplyCursor = { 1.0 },
            onAlert = { alerts += it.profile to it.sessionId },
        )

        feeds["default"] = """{"id":"a","session_id":"chat-a","at":2}"""
        watcher.pollOnce()
        assertTrue(conn.usesConduitProfileParam)
        assertEquals(listOf("default" to "chat-a"), alerts)

        feeds["b"] = """{"id":"b","session_id":"chat-b","at":3}"""
        watcher.pollOnce()
        watcher.pollOnce()
        assertEquals(listOf("default" to "chat-a", "b" to "chat-b"), alerts)
    }

    @Test
    fun `pages name the default profile too, as a dashboard may have been started with another`() = runBlocking {
        store.save(tokenCreds())
        server.enqueue(MockResponse().setBody("""{"pages":[]}"""))
        connection().pagesApi("default").list()
        assertEquals("/api/plugins/conduit_push/pages?profile=default", server.takeRequest().path)
    }

    @Test
    fun `a page's saves keep their own dashboard's profile parameter after a switch`() = runBlocking {
        store.save(tokenCreds())
        val conn = connection()
        val pages = conn.pagesApi("work")
        server.enqueue(MockResponse().setBody("""{"ok":true,"version":"0.297.0","capabilities":["dashboard-profiles"]}"""))
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody("{}"))
        conn.refreshPluginCapabilities()
        pages.remove("habit-1a2b3c", "n")
        conn.resumeSaved(tokenCreds().copy(baseUrl = "http://127.0.0.1:1"))
        assertFalse(conn.usesConduitProfileParam)
        pages.remove("habit-1a2b3c", "n")

        server.takeRequest()
        repeat(2) {
            assertEquals("/api/plugins/conduit_push/pages/habit-1a2b3c/data/n?conduit_profile=work", server.takeRequest().path)
        }
        conn.signOut()
    }

    @Test
    fun `refreshPluginCapabilities updates on locked cold wake and dashboardPluginRequest honors dashboard-profiles`() = runBlocking {
        // Saved credentials on disk without resumeSaved (e.g. cold background wake while biometric-locked).
        store.save(tokenCreds())
        val conn = connection()
        server.enqueue(MockResponse().setBody("""{"ok":true,"version":"0.297.0","capabilities":["dashboard-profiles"]}"""))
        server.enqueue(MockResponse().setBody("""{"waiting":[]}"""))
        server.enqueue(MockResponse().setBody("""{"waiting":[]}"""))
        server.enqueue(MockResponse().setBody("""{"sessions":[]}"""))
        server.enqueue(MockResponse().setBody("{}"))

        val caps = conn.refreshPluginCapabilities()
        assertTrue(caps.usesConduitProfileParam)
        assertTrue(conn.usesConduitProfileParam)

        conn.dashboardPluginRequest("GET", "/api/plugins/conduit_push/waiting", "chloe-fitness")
        conn.dashboardPluginRequest("GET", "/api/plugins/conduit_push/waiting", "default")
        conn.dashboardPluginRequest("GET", "/api/profiles/sessions", "chloe-fitness")
        conn.dashboardPluginRequest("GET", DirectHostPushWatcher.WORKSTREAMS_PATH, "b")

        assertEquals("/api/plugins/conduit_push/capabilities", server.takeRequest().path)
        assertEquals("/api/plugins/conduit_push/waiting?profile=chloe-fitness", server.takeRequest().path)
        assertEquals("/api/plugins/conduit_push/waiting", server.takeRequest().path)
        assertEquals("/api/profiles/sessions?profile=chloe-fitness", server.takeRequest().path)
        assertEquals("/api/plugins/conduit_push/workstreams?conduit_profile=b", server.takeRequest().path)

        // After signOut, refreshPluginCapabilities is a no-op and clears capabilities.
        conn.signOut()
        assertFalse(conn.usesConduitProfileParam)
        assertEquals(NotifierPluginCapabilities.State.Unknown, conn.refreshPluginCapabilities().state)
    }

    companion object {
        const val GATEWAY_READY = """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready"}}"""
    }

    @Test
    fun `a widget refresh runs in a hidden chat and a button's prompt in a listed one`() = runBlocking {
        val ws = FakeServer(respond = autoRespond("""{"session_id":"live","stored_session_id":"stored"}"""))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/api/ws") == true -> MockResponse().withWebSocketUpgrade(ws)
                request.path?.startsWith("/api/sessions/stored/messages") == true ->
                    MockResponse().setBody("""{"messages":[{"id":1,"role":"user","content":"q"},{"id":2,"role":"assistant","content":"73.2"}]}""")
                else -> MockResponse().setBody("{}")
            }
        }
        val conn = connection()
        conn.signIn(tokenCreds())
        for ((title, hidden) in listOf("Weight" to true, "" to false)) {
            assertEquals("73.2", AgentWidgetPrompt.runFull(conn, baseUrl(), "q", "default", title, 5_000, hidden) { true })
        }
        val created = ws.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.create" }
        assertEquals(listOf(true, null), created.map { it["params"]?.jsonObject?.get("hidden")?.jsonPrimitive?.booleanOrNull })
        // A widget named "Bot Chat" must not become the bot's own chat, which Hermes finds by that title.
        val named = ws.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.title" }
        assertEquals(listOf("Widget: Weight", "Widget"), named.map { it["params"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull })
    }

    @Test
    fun `a widget waits for the final reply, not what the agent says before a tool call`() = runBlocking {
        val asked = """{"id":1,"role":"user","content":"q"}"""
        val calling = """{"id":2,"role":"assistant","content":"Let me check the scale.","tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{}"}}]}"""
        val result = """{"id":3,"role":"tool","tool_call_id":"c1","content":"73.2"}"""
        val replied = """{"id":4,"role":"assistant","content":"73.2 kg"}"""
        val failed = """{"id":4,"role":"assistant","content":"Your request was not processed.","display_kind":"failed_turn"}"""
        val polls = ArrayDeque(
            listOf(listOf(asked), listOf(asked, calling), listOf(asked, calling, result), listOf(asked, calling, result, replied), listOf(asked, failed), listOf(asked, failed)),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.startsWith("/api/ws") == true) MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                else MockResponse().setBody("""{"messages":${polls.removeFirst()}}""")
        }
        val conn = connection()
        conn.signIn(tokenCreds())
        val replies = List(4) { AgentWidgetPrompt.lastReply(conn, "s1", "default", baseUrl()) }
        assertEquals(listOf(null, null, null, "73.2 kg"), replies)
        // A turn that failed is no value for a widget, but the person who tapped a button reads about it.
        assertNull(AgentWidgetPrompt.lastReply(conn, "s1", "default", baseUrl()))
        assertEquals("Your request was not processed.", AgentWidgetPrompt.lastReply(conn, "s1", "default", baseUrl(), failureNotice = true))
    }

    @Test
    fun `a note after the final reply doesn't hide it, but a new turn does`() = runBlocking {
        val replied = """{"id":1,"role":"assistant","content":"73.2 kg"}"""
        val modelSwitch = "[System: The active model for this chat has changed to gpt-x via provider openai.]"
        val rows = ArrayDeque(
            listOf(
                """{"id":2,"role":"user","content":"Backup finished","display_kind":"internal_notification"}""",
                """{"id":2,"role":"user","content":"$modelSwitch","display_kind":"model_switch"}""",
                """{"id":2,"role":"user","content":"$modelSwitch"}""",
                """{"id":2,"role":"user","content":"$modelSwitch","display_kind":"hidden"}""",
                """{"id":2,"role":"user","content":"[System: The user has cleared the personality overlay. From this point forward, respond in your normal default style.]"}""",
                """{"id":2,"role":"user","content":"[System: The user has changed the assistant's personality. From this point forward, adopt the following persona and respond accordingly: Kind]"}""",
                """{"id":2,"role":"user","content":"The build is done","display_kind":"process_complete","display_metadata":{"completion_note":["p1"]}}""",
                """{"id":2,"role":"user","content":"The build is done","display_kind":"process_complete"}""",
                """{"id":2,"role":"user","content":"$modelSwitch\n\nAnd yesterday?","display_kind":"hidden"}""",
                """{"id":2,"role":"user","content":"[System: Your previous response was truncated by the output length limit. Continue exactly where you left off.]"}""",
                """{"id":2,"role":"user","content":"[System: Continue now.]","display_kind":"hidden"}""",
                """{"id":2,"role":"user","content":"And yesterday?"}""",
            ),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.startsWith("/api/ws") == true) MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                else MockResponse().setBody("""{"messages":[$replied,${rows.removeFirst()}]}""")
        }
        val conn = connection()
        conn.signIn(tokenCreds())
        assertEquals(List(7) { "73.2 kg" } + List(5) { null }, List(12) { AgentWidgetPrompt.lastReply(conn, "s1", "default", baseUrl()) })
    }

    /** Answers the cron routes with [runs], each script run's document with [documents], and each run's chat with its reply in [replies]. */
    private fun answerCron(runs: String, documents: Map<String, String> = emptyMap(), replies: Map<String, String> = emptyMap()) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                val body = when {
                    path == "/api/ws" -> return MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                    path == "/api/cron/jobs" -> """[{"id":"j1","name":"Weight widget"}]"""
                    path == "/api/cron/jobs/j1/runs" -> """{"runs":[$runs]}"""
                    path == "/api/profiles" -> """{"profiles":[{"name":"default","path":"/hermes"}]}"""
                    path == "/api/fs/read-text" -> {
                        val file = request.requestUrl?.queryParameter("path").orEmpty().substringAfterLast('/')
                        buildJsonObject { put("text", documents.getValue(file)) }.toString()
                    }
                    path.endsWith("/messages") -> {
                        val reply = replies.getValue(request.requestUrl!!.pathSegments.let { it[it.size - 2] })
                        """{"messages":[{"id":1,"role":"user","content":"[IMPORTANT: …]"},{"id":2,"role":"assistant","content":"$reply"}]}"""
                    }
                    else -> "{}"
                }
                return MockResponse().setBody(body)
            }
        }
    }

    private suspend fun cronOutput(job: String): String {
        val conn = connection()
        conn.signIn(tokenCreds())
        return AgentWidgetRefresh.cronOutput(conn, baseUrl(), job, "default")
    }

    @Test
    fun `a widget reads what the job's script printed, past the silent runs`() = runBlocking {
        val header = "# Cron Job: Weight widget\n\n**Job ID:** j1\n**Mode:** no_agent (script)\n"
        answerCron(
            """{"id":"cron_output:j1:2026-12-23_08-00-00","source":"cron_output","preview":"# Cron Job: Weight widget"},
               {"id":"cron_output:j1:2026-12-23_07-00-00","source":"cron_output","preview":"# Cron Job: Weight widget"}""",
            mapOf(
                "2026-12-23_08-00-00.md" to "$header**Status:** silent (empty output)\n",
                "2026-12-23_07-00-00.md" to "$header\n---\n\n{\"trend\": 73.2}\n",
            ),
        )
        assertEquals("{\"trend\": 73.2}", cronOutput("weight widget"))
    }

    @Test
    fun `a widget reads the agent's reply of a finished run, not the job's prompt`() = runBlocking {
        answerCron(
            """{"id":"running","source":"cron","is_active":true,"preview":"[IMPORTANT: …"},
               {"id":"silent","source":"cron","is_active":false,"preview":"[IMPORTANT: …"},
               {"id":"done","source":"cron","is_active":false,"preview":"[IMPORTANT: …"}""",
            replies = mapOf("silent" to "[SILENT]", "done" to "Agent said this"),
        )
        assertEquals("Agent said this", cronOutput("j1"))
    }

    @Test
    fun `an agent's reply needs no script's file, so an older script run can't stop it`() = runBlocking {
        answerCron(
            """{"id":"done","source":"cron"},{"id":"cron_output:j1:2026-12-23_07-00-00","source":"cron_output"}""",
            replies = mapOf("done" to "Agent said this"),
        )
        val answers = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/profiles") MockResponse().setResponseCode(500) else answers.dispatch(request)
        }
        assertEquals("Agent said this", cronOutput("j1"))
    }

    @Test
    fun `a widget says so when the job's last run failed, and forgets it once a run went well`() = runBlocking {
        fun run(time: String, title: String = "") = """{"id":"cron_output:j1:2026-12-23_$time","source":"cron_output","title":"$title"}"""
        val header = "# Cron Job: Weight widget\n\n**Mode:** no_agent (script)\n"
        val failed = "$header**Status:** script failed\n\nboom\n"
        val documents = mapOf(
            "2026-12-23_09-00-00.md" to "$header**Status:** silent (empty output)\n",
            "2026-12-23_08-00-00.md" to failed,
            "2026-12-23_07-00-00.md" to "$header\n---\n\n73.2\n",
        )
        suspend fun failure() = runCatching { cronOutput("j1") }.exceptionOrNull()?.message
        answerCron("${run("08-00-00")},${run("07-00-00")}", documents)
        assertEquals("The job's last run failed. Check it in Scheduled Jobs.", failure())
        answerCron("${run("09-00-00")},${run("08-00-00")},${run("07-00-00")}", documents)
        assertEquals("73.2", cronOutput("j1"))
        answerCron(run("09-00-00"), documents)
        assertEquals("The job's last runs said nothing. Check it in Scheduled Jobs.", failure())
        // Hermes' own verdict: a script that never got to write a document, and an agent run.
        answerCron("""{"id":"cron_output:j1:exec:0","source":"cron_output","title":"FAILED · no such script"},${run("07-00-00")}""", documents)
        assertEquals("The job's last run failed. Check it in Scheduled Jobs.", failure())
        answerCron("""{"id":"s1","source":"cron","execution_outcome":{"status":"failed"}},${run("07-00-00")}""", documents)
        assertEquals("The job's last run failed. Check it in Scheduled Jobs.", failure())
    }

    @Test
    fun `a widget says why its job has nothing to show`() = runBlocking {
        answerCron(runs = "")
        assertEquals("The job hasn't run yet. Run it in Scheduled Jobs.", runCatching { cronOutput("j1") }.exceptionOrNull()?.message)
        assertEquals("No scheduled job is named “typo”. Open the widget to change it.", runCatching { cronOutput("typo") }.exceptionOrNull()?.message)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path?.startsWith("/api/ws") == true) MockResponse().withWebSocketUpgrade(FakeServer(respond = autoRespond()))
                else MockResponse().setResponseCode(500).setBody("""{"detail":"Internal Server Error"}""")
        }
        assertEquals(
            "Hermes ran into a problem on the server. Check the Hermes logs, then try again.",
            runCatching { cronOutput("j1") }.exceptionOrNull()?.let(::dashboardErrorMessage),
        )
    }
}
