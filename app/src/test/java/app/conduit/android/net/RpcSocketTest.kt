package app.conduit.android.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class RpcSocketTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var scope: CoroutineScope
    private val sockets = mutableListOf<RpcSocket>()
    private val fakeServers = mutableListOf<FakeServer>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient()
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    }

    @After
    fun tearDown() {
        // 1. close client sockets first
        sockets.forEach { runCatching { it.close() } }
        // 2. have the server-side listener close its WebSocket
        fakeServers.forEach { it.closeServerSocket() }
        // 3. cancel the test scope
        scope.cancel()
        // 4. then shut the MockWebServer down
        runCatching { server.shutdown() }
        runCatching {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    // --- helpers ---

    /** Fake server-side WebSocket listener recording inbound client frames. */
    inner class FakeServer(
        private val onOpenSend: String? = GATEWAY_READY,
        private val respond: (JsonObject) -> String? = { null },
    ) : WebSocketListener() {
        val rawFrames = CopyOnWriteArrayList<String>()
        val jsonFrames = CopyOnWriteArrayList<JsonObject>()
        val frameSignal = Channel<String>(Channel.UNLIMITED)

        @Volatile var socket: WebSocket? = null
        private val opened = CompletableDeferred<WebSocket>()

        init { fakeServers += this }

        suspend fun awaitSocket(timeoutMs: Long = 5_000): WebSocket =
            withTimeout(timeoutMs) { opened.await() }

        fun closeServerSocket() {
            runCatching { socket?.close(1000, null) }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            opened.complete(webSocket)
            onOpenSend?.let { webSocket.send(it) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            rawFrames += text
            val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (obj != null) jsonFrames += obj
            frameSignal.trySend(text)
            if (obj != null) respond(obj)?.let { webSocket.send(it) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // client sends text frames only; ignore binary
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
    }

    private fun wsUrl(path: String = "/api/ws"): String =
        server.url(path).toString().replace("http://", "ws://")

    private fun socket(
        keepaliveIntervalMs: Long = 25_000,
        pingTimeoutMs: Long = RpcSocket.PING_CALL_TIMEOUT_MS,
    ): RpcSocket =
        RpcSocket(client, scope, keepaliveIntervalMs, pingTimeoutMs).also { sockets += it }

    private suspend fun openSocket(
        listener: WebSocketListener,
        keepaliveIntervalMs: Long = 25_000,
        pingTimeoutMs: Long = RpcSocket.PING_CALL_TIMEOUT_MS,
    ): RpcSocket {
        server.enqueue(MockResponse().withWebSocketUpgrade(listener))
        val s = socket(keepaliveIntervalMs, pingTimeoutMs)
        withTimeout(5_000) { s.open(wsUrl()) }
        // The server's onOpen can run after the client's: tests send through its socket.
        if (listener is FakeServer) listener.awaitSocket()
        return s
    }

    /** Server auto-responds `{"id":<same>,"result":<result>}` to any request. */
    private fun autoRespond(result: String = "{}"): (JsonObject) -> String? = { frame ->
        val id = frame["id"]
        if (id == null || frame["method"] == null) null
        else """{"jsonrpc":"2.0","id":$id,"result":$result}"""
    }

    private suspend inline fun <reified T : Throwable> assertFailsWith(
        crossinline block: suspend () -> Unit,
    ): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("expected ${T::class.java.simpleName}")
        throw AssertionError()
    }

    // --- upgrade header ---

    @Test
    fun `upgrade request carries X-Conduit-Client conduit header`() = runBlocking {
        openSocket(FakeServer())

        val request = server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("conduit", request?.getHeader("X-Conduit-Client"))
    }

    @Test
    fun `a redirect is followed within the dashboard's origin and never off it`() = runBlocking {
        val elsewhere = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", elsewhere.url("/api/ws")))
            assertFailsWith<IOException> { withTimeout(5_000) { socket().open(wsUrl()) } }
            assertEquals(0, elsewhere.requestCount)

            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/hermes/api/ws"))
            openSocket(FakeServer())
            assertEquals(3, server.requestCount)
        } finally {
            elsewhere.shutdown()
        }
    }

    @Test
    fun `an upgrade answered 401 or 403 is a refused sign-in and any other answer is not`() = runBlocking {
        for ((status, refused) in listOf(401 to true, 403 to true, 404 to false, 502 to false)) {
            server.enqueue(MockResponse().setResponseCode(status))
            val failure = assertFailsWith<IOException> { withTimeout(5_000) { socket().open(wsUrl()) } }
            assertEquals("$status", refused, failure is SocketSignInRefusedException)
        }
    }

    // --- call / response ---

    @Test
    fun `call writes a text frame with jsonrpc integer id method and omits empty params`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"sessions":[]}"""))
        val s = openSocket(listener)

        withTimeout(5_000) { s.call("session.list") }

        val frames = listener.jsonFrames.filter { it["method"] != null }
        assertEquals(1, frames.size)
        val frame = frames.single()
        assertEquals("2.0", frame["jsonrpc"]?.jsonPrimitive?.content)
        assertEquals(1, frame["id"]?.jsonPrimitive?.int)
        assertEquals("session.list", frame["method"]?.jsonPrimitive?.content)
        assertFalse(frame.containsKey("params"))
    }

    @Test
    fun `result resolves the matching call`() = runBlocking {
        val listener = FakeServer(respond = autoRespond("""{"sessions":[]}"""))
        val s = openSocket(listener)

        val result = withTimeout(5_000) { s.call("session.list") }

        assertEquals("[]", result.jsonObject["sessions"].toString())
    }

    @Test
    fun `explicit params are passed through and empty params are omitted`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val s = openSocket(listener)

        withTimeout(5_000) { s.call("session.resume", JsonObject(mapOf("session_id" to JsonPrimitive("x")))) }
        withTimeout(5_000) { s.call("session.list", JsonObject(emptyMap())) }

        val frames = listener.jsonFrames.filter { it["method"] != null }
        val withParams = frames.first { it["method"]?.jsonPrimitive?.content == "session.resume" }
        assertEquals("x", withParams["params"]?.jsonObject?.get("session_id")?.jsonPrimitive?.content)
        val emptyParams = frames.first { it["method"]?.jsonPrimitive?.content == "session.list" }
        assertFalse(emptyParams.containsKey("params"))
    }

    @Test
    fun `error response throws RpcError with code message and data`() = runBlocking {
        val listener = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"x","data":{"detail":1}}}"""
        }
        val s = openSocket(listener)

        val error = assertFailsWith<RpcError> { withTimeout(5_000) { s.call("session.list") } }
        assertEquals(-32000, error.code)
        assertEquals("x", error.message)
        assertEquals("""{"detail":1}""", error.data.toString())
    }

    @Test
    fun `integer ids are sequential starting at 1`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val s = openSocket(listener)

        withTimeout(5_000) { s.call("a") }
        withTimeout(5_000) { s.call("b") }

        val ids = listener.jsonFrames.filter { it["method"] != null }.map { it["id"]!!.jsonPrimitive.int }
        assertEquals(listOf(1, 2), ids)
    }

    // --- profile scoping ---

    @Test
    fun `profile adds profile param when not default and not explicitly set`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val s = openSocket(listener)
        s.profile = "work"

        withTimeout(5_000) { s.call("session.list") }
        withTimeout(5_000) { s.call("session.list", JsonObject(mapOf("x" to JsonPrimitive(1)))) }
        withTimeout(5_000) { s.call("session.list", JsonObject(mapOf("profile" to JsonPrimitive("explicit")))) }

        val frames = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.content == "session.list" }
        assertEquals(3, frames.size)
        assertEquals("work", frames[0]["params"]?.jsonObject?.get("profile")?.jsonPrimitive?.content)
        assertEquals("work", frames[1]["params"]?.jsonObject?.get("profile")?.jsonPrimitive?.content)
        assertEquals(1, frames[1]["params"]?.jsonObject?.get("x")?.jsonPrimitive?.int)
        assertEquals("explicit", frames[2]["params"]?.jsonObject?.get("profile")?.jsonPrimitive?.content)
    }

    @Test
    fun `profile null or default adds no profile param`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val s = openSocket(listener)

        s.profile = null
        withTimeout(5_000) { s.call("session.list", JsonObject(mapOf("x" to JsonPrimitive(1)))) }
        s.profile = "default"
        withTimeout(5_000) { s.call("session.list", JsonObject(mapOf("x" to JsonPrimitive(1)))) }

        val frames = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.content == "session.list" }
        assertEquals(2, frames.size)
        assertFalse(frames[0]["params"]?.jsonObject?.containsKey("profile") == true)
        assertFalse(frames[1]["params"]?.jsonObject?.containsKey("profile") == true)
    }

    // --- events ---

    @Test
    fun `event notifications emit params on events`() = runBlocking {
        val listener = FakeServer()
        val s = openSocket(listener)

        val deferred = scope.async { s.events.first { it["type"]?.jsonPrimitive?.contentOrNull == "message.delta" } }
        delay(150) // let the subscription become active before sending (replay = 0)
        listener.socket!!.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","text":"hi"}}""")

        val params = withTimeout(5_000) { deferred.await() }
        assertEquals("message.delta", params["type"]?.jsonPrimitive?.content)
        assertEquals("hi", params["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun `first frame after open is gateway ready event`() = runBlocking {
        val listener = FakeServer(onOpenSend = GATEWAY_READY)
        server.enqueue(MockResponse().withWebSocketUpgrade(listener))
        val s = socket()
        val ready = scope.async { s.events.first { it["type"]?.jsonPrimitive?.contentOrNull == "gateway.ready" } }

        withTimeout(5_000) { s.open(wsUrl()) }

        val params = withTimeout(5_000) { ready.await() }
        assertEquals("gateway.ready", params["type"]?.jsonPrimitive?.content)
    }

    // --- server requests ---

    @Test
    fun `server request with string id is answered with -32601`() = runBlocking {
        val listener = FakeServer()
        openSocket(listener)

        listener.socket!!.send("""{"jsonrpc":"2.0","id":"s1","method":"clarify","params":{}}""")

        val reply = withTimeout(5_000) { listener.frameSignal.receive() }
        val obj = Json.parseToJsonElement(reply).jsonObject
        assertEquals("2.0", obj["jsonrpc"]?.jsonPrimitive?.content)
        assertEquals("s1", obj["id"]?.jsonPrimitive?.content)
        assertEquals(-32601, obj["error"]?.jsonObject?.get("code")?.jsonPrimitive?.int)
        assertEquals(
            "no handler for server request: clarify",
            obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `a server request handler that consumes a clarify writes no -32601`() = runBlocking {
        val listener = FakeServer()
        val s = openSocket(listener)
        val seen = CopyOnWriteArrayList<String>()
        s.serverRequestHandler = { id, method, params ->
            seen += "$id/$method/${params["session_id"]?.jsonPrimitive?.contentOrNull}"
            true
        }

        listener.socket!!.send(
            """{"jsonrpc":"2.0","id":"srq-1","method":"clarify","params":{"session_id":"s1"}}""",
        )
        withTimeout(5_000) { while (seen.isEmpty()) delay(10) }
        delay(100)

        assertEquals(listOf("srq-1/clarify/s1"), seen)
        assertTrue("no decline written", listener.jsonFrames.none { it["error"] != null })
    }

    @Test
    fun `an unhandled server request still gets -32601`() = runBlocking {
        val listener = FakeServer()
        val s = openSocket(listener)
        s.serverRequestHandler = { _, _, _ -> false }

        listener.socket!!.send(
            """{"jsonrpc":"2.0","id":"srq-2","method":"clarify","params":{}}""",
        )

        val reply = withTimeout(5_000) { listener.frameSignal.receive() }
        val obj = Json.parseToJsonElement(reply).jsonObject
        assertEquals(-32601, obj["error"]?.jsonObject?.get("code")?.jsonPrimitive?.int)
    }

    @Test
    fun `respondToServerRequest writes a result frame under the string id`() = runBlocking {
        val listener = FakeServer()
        val s = openSocket(listener)

        assertTrue(
            s.respondToServerRequest(
                "srq-1",
                buildJsonObject { put("answer", "staging") },
            ),
        )

        val reply = withTimeout(5_000) { listener.frameSignal.receive() }
        val obj = Json.parseToJsonElement(reply).jsonObject
        assertEquals("2.0", obj["jsonrpc"]?.jsonPrimitive?.content)
        assertEquals("srq-1", obj["id"]?.jsonPrimitive?.content)
        assertEquals("staging", obj["result"]?.jsonObject?.get("answer")?.jsonPrimitive?.content)
        assertNull(obj["method"])
    }

    // --- robustness ---

    @Test
    fun `unparseable frames are ignored and never crash the reader`() = runBlocking<Unit> {
        val listener = FakeServer()
        val s = openSocket(listener)
        val serverSocket = listener.socket!!

        val deferred = scope.async { s.events.first { it["type"]?.jsonPrimitive?.contentOrNull == "after-garbage" } }
        delay(150) // let the subscription become active before sending (replay = 0)

        serverSocket.send("not json at all")
        serverSocket.send("{")
        serverSocket.send("\"a bare string\"")
        serverSocket.send("123")
        serverSocket.send("null")
        serverSocket.send("""{"id":999,"result":{}}""")
        serverSocket.send("""{"method":"some.unknown","params":{}}""")

        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"after-garbage"}}""")
        withTimeout(5_000) { deferred.await() }

        // socket still works for calls
        val callDeferred = scope.async { s.call("session.list", timeoutMs = 5_000) }
        val reqFrame = withTimeout(5_000) { listener.frameSignal.receive() }
        val reqId = Json.parseToJsonElement(reqFrame).jsonObject["id"]!!.jsonPrimitive.int
        serverSocket.send("""{"jsonrpc":"2.0","id":$reqId,"result":{}}""")
        withTimeout(5_000) { callDeferred.await() }
    }

    // --- timeout ---

    @Test
    fun `no reply within timeoutMs fails with TimeoutCancellationException`() = runBlocking<Unit> {
        val listener = FakeServer() // never responds to requests
        val s = openSocket(listener)

        assertFailsWith<TimeoutCancellationException> { withTimeout(5_000) { s.call("session.list", timeoutMs = 200) } }
    }

    @Test
    fun `no reply within timeoutMs fails with TimeoutCancellationException under runTest`() = runTest {
        val listener = FakeServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(listener))
        val s = RpcSocket(client, scope, 25_000).also { sockets += it }
        withContext(Dispatchers.Default) { withTimeout(5_000) { s.open(wsUrl()) } }

        try {
            withContext(Dispatchers.Default) { s.call("session.list", timeoutMs = 200) }
            fail("expected TimeoutCancellationException")
        } catch (e: TimeoutCancellationException) {
            // expected
        }
    }

    // --- open / close lifecycle ---

    @Test
    fun `open suspends until open and throws on failure`() = runBlocking {
        // success
        val ok = openSocket(FakeServer())
        assertEquals(SocketState.Open, ok.state.value)

        // failure: server answers upgrade with 500
        server.enqueue(MockResponse().setResponseCode(500))
        val bad = socket()
        assertFailsWith<Throwable> { withTimeout(5_000) { bad.open(wsUrl()) } }
        assertEquals(SocketState.Closed, bad.state.value)

        // failure: nothing listening
        val deadServer = MockWebServer()
        deadServer.start()
        val deadUrl = deadServer.url("/api/ws").toString().replace("http://", "ws://")
        deadServer.shutdown()
        val dead = socket()
        assertFailsWith<Throwable> { withTimeout(5_000) { dead.open(deadUrl) } }
        assertEquals(SocketState.Closed, dead.state.value)
    }

    @Test
    fun `close is idempotent`() = runBlocking {
        val s = openSocket(FakeServer())
        s.close()
        s.close()
        assertEquals(SocketState.Closed, s.state.value)
    }

    @Test
    fun `closed then open then closed states`() = runBlocking {
        val listener = FakeServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(listener))
        val s = socket()
        assertEquals(SocketState.Closed, s.state.value)
        withTimeout(5_000) { s.open(wsUrl()) }
        assertEquals(SocketState.Open, s.state.value)
        s.close()
        assertEquals(SocketState.Closed, s.state.value)
    }

    // --- drop handling ---

    @Test
    fun dropFailsPendingAndReconnects() = runBlocking {
        val listener = FakeServer() // records request, never answers it
        server.enqueue(MockResponse().withWebSocketUpgrade(listener))
        val s = socket()
        withTimeout(5_000) { s.open(wsUrl()) }

        val pendingCall = scope.async { s.call("session.list", timeoutMs = 30_000) }
        // wait until the server has received our request frame
        withTimeout(5_000) { listener.frameSignal.receive() }

        // server drops the socket
        listener.awaitSocket().close(1000, "bye")

        // pending call fails with IOException-derived exception
        val thrown = try {
            withTimeout(5_000) { pendingCall.await() }
            null
        } catch (e: IOException) {
            e
        }
        assertTrue("pending call must fail with IOException-derived exception", thrown != null)

        // state -> Closed
        withTimeout(5_000) { s.state.first { it == SocketState.Closed } }
        assertEquals(SocketState.Closed, s.state.value)

        // reconnect works (reconnect policy itself lives in Task 4; here: open again)
        val reconnectListener = FakeServer(respond = autoRespond())
        server.enqueue(MockResponse().withWebSocketUpgrade(reconnectListener))
        withTimeout(5_000) { s.open(wsUrl()) }
        assertEquals(SocketState.Open, s.state.value)
        val result = withTimeout(5_000) { s.call("session.list") }
        assertEquals("{}", result.toString())
    }

    // --- keepalive ---

    private fun FakeServer.count(method: String): Int =
        jsonFrames.count { it["method"]?.jsonPrimitive?.contentOrNull == method }

    @Test
    fun `keepalive sends gateway ping every interval while open`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val s = openSocket(listener, keepaliveIntervalMs = 50)

        withTimeout(5_000) {
            while (listener.count("gateway.ping") < 2) delay(10)
        }
        val pings = listener.jsonFrames.filter { it["method"]?.jsonPrimitive?.contentOrNull == "gateway.ping" }
        assertTrue(pings.size >= 2)
        assertTrue(pings.all { it["id"]?.jsonPrimitive?.int != null })
        // The socket reader answers it: no profile scoping rides along.
        assertTrue(pings.all { it["params"] == null })
        assertEquals(0, listener.count("ping"))
    }

    @Test
    fun `a host that does not know gateway ping is probed with ping and stays open`() = runBlocking {
        val listener = FakeServer(respond = { frame ->
            val id = frame["id"]
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                null -> null
                "gateway.ping" ->
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"unknown method: gateway.ping"}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        })
        val s = openSocket(listener, keepaliveIntervalMs = 50, pingTimeoutMs = 200)

        withTimeout(5_000) { while (listener.count("ping") < 3) delay(10) }
        // One refused gateway.ping, then the plain ping for the rest of this socket.
        assertEquals(1, listener.count("gateway.ping"))
        assertEquals(SocketState.Open, s.state.value)
    }

    // --- what Diagnostics & logs hears ---

    private class RecordingTrace : RpcSocketTrace {
        val drops = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<String>()
        override fun dropped(cause: String, openForMs: Long) { drops += cause }
        override fun requested(method: String, since: Long, error: Throwable?) { requests += "$method ${error?.javaClass?.simpleName}" }
    }

    @Test
    fun `a drop is traced with its cause, a close of our own is not`() = runBlocking {
        val listener = FakeServer()
        val dropped = openSocket(listener)
        val trace = RecordingTrace().also { dropped.trace = it }
        listener.awaitSocket().close(1012, "chat Holiday plans")
        withTimeout(5_000) { dropped.state.first { it == SocketState.Closed } }
        assertEquals(listOf("closed by the gateway (1012)"), trace.drops)

        val closed = openSocket(FakeServer())
        closed.trace = trace
        closed.close()
        assertEquals(1, trace.drops.size)
    }

    @Test
    fun `requests are traced by method, pings are not`() = runBlocking {
        val s = openSocket(FakeServer(respond = { frame ->
            val id = frame["id"]
            if (frame["method"]?.jsonPrimitive?.contentOrNull == "bad") """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"no"}}"""
            else """{"jsonrpc":"2.0","id":$id,"result":{}}"""
        }), keepaliveIntervalMs = 30)
        val trace = RecordingTrace().also { s.trace = it }
        s.call("session.list")
        runCatching { s.call("bad") }
        delay(150)
        assertEquals(listOf("session.list null", "bad RpcError"), trace.requests)
    }

    @Test
    fun `socket stays open through two unanswered pings and closes on the third`() = runBlocking {
        val listener = FakeServer() // ignores ping: no frame answers it
        val s = openSocket(listener, keepaliveIntervalMs = 100, pingTimeoutMs = 200)
        val pings = { listener.count("gateway.ping") }

        // Two misses in a row are tolerated: a loaded host may be stalled, not gone.
        withTimeout(5_000) { while (pings() < 2) delay(10) }
        assertEquals(SocketState.Open, s.state.value)

        // ...the third consecutive miss drops it, with the ping as the cause.
        withTimeout(5_000) { s.state.first { it == SocketState.Closed } }
        assertEquals(SocketState.Closed, s.state.value)
        assertEquals(RpcSocket.PING_FAILURES_BEFORE_CLOSE, pings())
    }

    @Test
    fun `inbound frames between pings keep the socket open`() = runBlocking<Unit> {
        val listener = FakeServer() // the ping goes unanswered; only the events answer
        val s = openSocket(listener, keepaliveIntervalMs = 60, pingTimeoutMs = 120)
        val serverSocket = listener.socket!!

        // An event every 40 ms proves the host alive, so no run of three pings
        // ever goes unanswered even though the pings themselves are ignored.
        val feeding = scope.launch {
            while (true) {
                serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"tick"}}""")
                delay(40)
            }
        }
        // Well past three unanswered pings (3 x (60 + 120) ms) if frames were ignored.
        delay(900)
        assertEquals(SocketState.Open, s.state.value)

        // Stop the frames: it drops once three pings in a row go unanswered.
        feeding.cancel()
        withTimeout(5_000) { s.state.first { it == SocketState.Closed } }
    }

    @Test
    fun `keepalive stops after close`() = runBlocking {
        val listener = FakeServer(respond = autoRespond())
        val s = openSocket(listener, keepaliveIntervalMs = 50)
        s.close()
        val countAtClose = listener.count("gateway.ping")
        delay(200)
        val countAfter = listener.count("gateway.ping")
        assertEquals(countAtClose, countAfter)
    }

    // --- Revision A: stale socket callbacks must not kill the new connection ---

    @Test
    fun staleSocketCallbacksDoNotKillNewConnection() = runBlocking {
        // socket A
        val listenerA = FakeServer(respond = autoRespond())
        server.enqueue(MockResponse().withWebSocketUpgrade(listenerA))
        val s = socket()
        withTimeout(5_000) { s.open(wsUrl()) }
        val serverSocketA = listenerA.awaitSocket()

        s.close()
        assertEquals(SocketState.Closed, s.state.value)

        // socket B on the same RpcSocket
        val listenerB = FakeServer(respond = autoRespond())
        server.enqueue(MockResponse().withWebSocketUpgrade(listenerB))
        withTimeout(5_000) { s.open(wsUrl()) }
        assertEquals(SocketState.Open, s.state.value)

        // server side of A sends close / failure AFTER B is open
        runCatching { serverSocketA.close(1000, "stale") }
        runCatching { serverSocketA.cancel() }

        // give any late callbacks a chance to fire
        delay(150)

        assertEquals(SocketState.Open, s.state.value)
        // a call on B still resolves
        val result = withTimeout(5_000) { s.call("session.list") }
        assertEquals("{}", result.toString())
        assertEquals(SocketState.Open, s.state.value)
    }

    // --- Revision B: events replay = 0, no silent drops ---

    @Test
    fun eventsReplayZeroForLateSubscribers() = runBlocking {
        val listener = FakeServer()
        val s = openSocket(listener)
        val serverSocket = listener.socket!!

        val primary = CopyOnWriteArrayList<JsonObject>()
        val primaryJob = scope.launch { s.events.collect { primary += it } }
        delay(150) // let the subscription become active before sending (replay = 0)

        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"custom","n":1}}""")
        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"custom","n":2}}""")

        // wait until both events have been emitted
        withTimeout(5_000) { while (primary.count { it["type"]?.jsonPrimitive?.contentOrNull == "custom" } < 2) delay(10) }

        // a NEW subscriber receives nothing replayed...
        val fresh = CopyOnWriteArrayList<JsonObject>()
        val freshJob = scope.launch { s.events.collect { fresh += it } }
        delay(150)
        assertTrue("no replay for late subscriber", fresh.isEmpty())

        // ...until a 3rd event, which it receives
        serverSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"custom","n":3}}""")
        withTimeout(5_000) { while (fresh.none { it["n"]?.jsonPrimitive?.int == 3 }) delay(10) }
        assertEquals(1, fresh.size)
        assertEquals(3, fresh.single()["n"]?.jsonPrimitive?.int)

        freshJob.cancel()
        primaryJob.cancel()
    }

    @Test
    fun `call rejects mismatched expectedGeneration without writing to newer socket`() = runBlocking {
        val listenerA = FakeServer(respond = autoRespond())
        val s = openSocket(listenerA)
        val genA = s.openedGeneration
        assertTrue(genA > 0)

        s.close()
        val listenerB = FakeServer(respond = autoRespond())
        server.enqueue(MockResponse().withWebSocketUpgrade(listenerB))
        withTimeout(5_000) { s.open(wsUrl()) }
        val genB = s.openedGeneration
        assertTrue(genB > genA)

        val err = assertFailsWith<RpcSocketClosedException> {
            withTimeout(5_000) { s.call("prompt.submit", expectedGeneration = genA) }
        }
        assertEquals("connection changed", err.message)
        assertTrue("stale generation call must not write to socket B", listenerB.jsonFrames.isEmpty())

        val ok = withTimeout(5_000) { s.call("session.list", expectedGeneration = genB) }
        assertEquals("{}", ok.toString())
    }

    @Test
    fun `closeIfGeneration closes only the matching generation and spares newer sockets`() = runBlocking {
        val listenerA = FakeServer(respond = autoRespond())
        val s = openSocket(listenerA)
        val genA = s.openedGeneration

        s.close()
        val listenerB = FakeServer(respond = autoRespond())
        server.enqueue(MockResponse().withWebSocketUpgrade(listenerB))
        val genB = withTimeout(5_000) { s.openReturningGeneration(wsUrl()) }
        listenerB.awaitSocket()

        // Stale close targeting genA must leave genB open and functional.
        s.closeIfGeneration(genA)
        assertEquals(SocketState.Open, s.state.value)
        assertEquals("{}", withTimeout(5_000) { s.call("session.list", expectedGeneration = genB) }.toString())

        // Matching close targeting genB closes the socket.
        s.closeIfGeneration(genB)
        assertEquals(SocketState.Closed, s.state.value)
    }

    @Test
    fun `stale closeIfGeneration and old socket drop never cancel newer socket keepalive or fail its pending calls`() = runBlocking {
        val listenerA = FakeServer() // never answers calls
        val s = openSocket(listenerA, keepaliveIntervalMs = 50, pingTimeoutMs = 200)
        val genA = s.openedGeneration
        val serverSocketA = listenerA.awaitSocket()
        val callA = scope.async { s.call("session.list", timeoutMs = 5_000, expectedGeneration = genA) }
        withTimeout(5_000) { listenerA.frameSignal.receive() }

        // Close generation A -> fails callA.
        s.closeIfGeneration(genA)
        assertFailsWith<RpcSocketClosedException> { withTimeout(5_000) { callA.await() } }

        // Immediately open generation B with a delayed RPC response and active keepalive.
        val releaseB = CompletableDeferred<Unit>()
        lateinit var listenerB: FakeServer
        listenerB = FakeServer { frame ->
            val id = frame["id"] ?: return@FakeServer null
            when (frame["method"]?.jsonPrimitive?.contentOrNull) {
                "gateway.ping" -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                "session.list" -> {
                    scope.launch {
                        releaseB.await()
                        listenerB.socket?.send("""{"jsonrpc":"2.0","id":$id,"result":{"ok":true}}""")
                    }
                    null
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        server.enqueue(MockResponse().withWebSocketUpgrade(listenerB))
        val genB = withTimeout(5_000) { s.openReturningGeneration(wsUrl()) }
        listenerB.awaitSocket()

        val callB = scope.async { s.call("session.list", timeoutMs = 5_000, expectedGeneration = genB) }
        withTimeout(5_000) {
            while (listenerB.jsonFrames.none { it["method"]?.jsonPrimitive?.contentOrNull == "session.list" }) delay(10)
        }

        // Stale closeIfGeneration(genA) and late server close on A must spare B's pending call AND keepalive.
        s.closeIfGeneration(genA)
        runCatching { serverSocketA.close(1000, "late") }
        delay(120)
        assertEquals(SocketState.Open, s.state.value)
        assertFalse("B's pending call must still be active", callB.isCompleted)

        releaseB.complete(Unit)
        assertEquals("""{"ok":true}""", withTimeout(5_000) { callB.await() }.toString())
        withTimeout(5_000) { while (listenerB.count("gateway.ping") < 2) delay(10) }
        assertEquals(SocketState.Open, s.state.value)
    }

    companion object {
        const val GATEWAY_READY = """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready"}}"""
    }
}
