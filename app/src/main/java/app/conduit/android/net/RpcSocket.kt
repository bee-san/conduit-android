package app.conduit.android.net

import app.conduit.android.data.traceReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Connection lifecycle of a [RpcSocket]. */
enum class SocketState { Closed, Connecting, Open }

/** What a socket tells Diagnostics & logs: each drop, and each request by its method's name alone. */
interface RpcSocketTrace {
    fun dropped(cause: String, openForMs: Long)
    fun requested(method: String, since: Long, error: Throwable?)
}

/**
 * Pending call failed because the socket closed / failed. IOException-derived,
 * per the Task-2 contract.
 */
class RpcSocketClosedException(message: String) : IOException(message)

/**
 * The upgrade was answered 401 or 403: Hermes, or a proxy in front of it,
 * refused the sign-in. Hermes answers a wrong token or ticket with 403.
 */
class SocketSignInRefusedException(cause: Throwable) : IOException(cause.message, cause)

/**
 * JSON-RPC 2.0 over an OkHttp WebSocket. Pure Kotlin/JVM; no Android classes.
 *
 * Wire facts (verified live on the dashboard):
 * - text frames only; binary frames are ignored;
 * - request `{"jsonrpc":"2.0","id":<int>,"method":M,"params":P}`; `params`
 *   omitted when null/empty;
 * - response `{"id":<int>,"result":...}` or `{"id":<int>,"error":{"code","message","data"?}}`;
 * - notification `{"method":"event","params":{...}}` → [events]; first frame
 *   after open is an event of type `gateway.ready`;
 * - server request (non-`event` method + **string** id) → [serverRequestHandler];
 *   unhandled requests (and any handler failure) are declined with
 *   `{"jsonrpc":"2.0","id":<same>,"error":{"code":-32601,"message":"no handler for server request: <method>"}}`;
 *   [respondToServerRequest] writes a result frame for a request the handler answered;
 * - unparseable frames are ignored; the reader never crashes.
 *
 * `params` get `"profile": <name>` added when [profile] is not `default` and
 * the caller didn't set one.
 *
 * Every upgrade sends header `X-Conduit-Client: conduit`, and follows a
 * redirect only within the dashboard's origin: OkHttp would take the proxy
 * headers along to any other (iOS `DashboardWebSocketSession`).
 * [open] suspends until [SocketState.Open] or throws on failure. On
 * close/failure: state → [SocketState.Closed], every pending call fails with
 * an [IOException]-derived exception, keepalive stops. [close] is idempotent.
 *
 * Keepalive: while [SocketState.Open], call `gateway.ping` (`ping` on a host
 * that doesn't know it) every [keepaliveIntervalMs]
 * (default 15 000 ms), answering within [pingTimeoutMs] (default 10 000 ms).
 * A host that stalls for seconds — a loaded PC or a slow mobile link — must
 * not drop the socket on one unlucky ping, so only
 * [PING_FAILURES_BEFORE_CLOSE] pings in a row close it: any inbound frame (a
 * response or an event) proves the host alive and clears the missed count,
 * and a ping that lands while a frame arrives is not counted as missed (iOS'
 * `HermesClient.probe` tolerates a stalled host the same way). Reconnect
 * policy is the caller's; this class only exposes [state].
 */
class RpcSocket(
    client: OkHttpClient,
    private val scope: CoroutineScope,
    private val keepaliveIntervalMs: Long = DEFAULT_KEEPALIVE_INTERVAL_MS,
    private val pingTimeoutMs: Long = PING_CALL_TIMEOUT_MS,
    private val log: (String) -> Unit = {},
) {

    private val client: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(SameOriginRedirectInterceptor)
        .build()

    private val _events = MutableSharedFlow<JsonObject>(
        replay = EVENT_REPLAY,
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )

    /** `params` of every `method=="event"` notification. */
    val events: SharedFlow<JsonObject> = _events.asSharedFlow()

    private val _state = MutableStateFlow(SocketState.Closed)

    /** Connection lifecycle. */
    val state: StateFlow<SocketState> = _state.asStateFlow()

    @Volatile var trace: RpcSocketTrace? = null
    private var openedAt = 0L

    /** Profile scoping: when not `default`, `"profile": <name>` is added to params. */
    var profile: String? = null

    /**
     * Server→client requests (a non-`event` method with a **string** id) the
     * app answers itself, e.g. `clarify`. Return true when consumed; anything
     * unhandled, and an exception inside the handler, still gets `-32601`
     * so the gateway fails the tool fast instead of waiting out its deadline.
     */
    var serverRequestHandler: ((id: String, method: String, params: JsonObject) -> Boolean)? = null

    /**
     * The profile a session was opened under, when another than this
     * socket's (iOS `sessionProfiles`): a request naming such a session and
     * no profile goes to that profile (iOS `scopeParams`,
     * HermesClient.swift:2682). Without it a send rides the socket's own
     * profile connection, which never resumed the session, and Hermes
     * refuses it (`permission_denied`, field `subscription`).
     */
    var sessionProfileLookup: ((String) -> String?)? = null

    private class PendingCall(
        val generation: Int,
        val method: String,
        val deferred: CompletableDeferred<JsonElement>,
    )

    private class DetachedResources(
        val completion: CompletableDeferred<Unit>?,
        val closedSocket: WebSocket?,
        val keepalive: Job?,
        val pendingCalls: List<CompletableDeferred<JsonElement>>,
    )

    private val pending = ConcurrentHashMap<Int, PendingCall>()
    private val nextId = AtomicInteger(0)

    /** Guards generation, state, webSocket, and openCompletion transitions. */
    private val stateLock = Any()

    @Volatile private var webSocket: WebSocket? = null

    /** Per-open generation; stale sockets' callbacks are no-ops. */
    private val socketGeneration = AtomicInteger(0)

    /** Generation of the most recent [SocketState.Open] transition, or -1 if never opened. */
    @Volatile private var lastOpenedGeneration: Int = -1

    /** Monotonic counter incremented on every open attempt and every close/drop. */
    val generation: Int get() = socketGeneration.get()

    /** Generation of the most recent [SocketState.Open] transition, or -1 if never opened. */
    val openedGeneration: Int get() = lastOpenedGeneration

    @Volatile private var openCompletion: CompletableDeferred<Unit>? = null

    private var keepaliveJob: Pair<Int, Job>? = null

    /** Pings in a row that went unanswered with no inbound frame; any frame clears it. */
    private val failedPings = AtomicInteger(0)

    /** The keepalive's probe method: `gateway.ping` until the host says it doesn't know it. */
    @Volatile private var pingMethod: String = GATEWAY_PING_METHOD

    /** Inbound text frames seen; a change since a ping went out proves the host alive. */
    private val inboundFrames = AtomicInteger(0)

    /**
     * Open the WebSocket at [url] (`ws`/`wss`, e.g. from
     * [DashboardUrl.webSocket]). Suspends until [SocketState.Open]; throws on
     * failure. Sends header `X-Conduit-Client: conduit`.
     */
    suspend fun open(url: String) {
        openReturningGeneration(url)
    }

    /** Opens the WebSocket and returns the generation bound to this open attempt. */
    internal suspend fun openReturningGeneration(url: String): Int {
        log("open ${stripQuery(url)}")
        if (_state.value != SocketState.Closed) close()

        // invalidate any callbacks from a previous socket; this open's generation:
        val completion = CompletableDeferred<Unit>()
        val myGen = synchronized(stateLock) {
            val gen = socketGeneration.incrementAndGet()
            _state.value = SocketState.Connecting
            openCompletion = completion
            gen
        }

        val request = Request.Builder()
            .url(url)
            .header(CLIENT_HEADER_NAME, CLIENT_HEADER_VALUE)
            .build()

        val socket = try {
            // a listener per socket, bound to this open's generation
            client.newWebSocket(request, RpcListener(myGen))
        } catch (t: Throwable) {
            socketDown(t, expectedGen = myGen)
            throw t
        }
        synchronized(stateLock) {
            if (socketGeneration.get() == myGen) {
                webSocket = socket
            }
        }

        try {
            // real dispatcher: never a test/virtual-time scheduler
            withContext(Dispatchers.Default) { completion.await() }
            synchronized(stateLock) {
                if (_state.value != SocketState.Open || socketGeneration.get() != myGen) {
                    throw IOException("socket closed before open completed")
                }
            }
            return myGen
        } catch (t: Throwable) {
            socketDown(t, expectedGen = myGen)
            try {
                socket.close(1000, null)
            } catch (ignored: Throwable) {
                // already closing / closed
            }
            throw t
        } finally {
            synchronized(stateLock) {
                if (openCompletion === completion) openCompletion = null
            }
        }
    }

    /**
     * Send a JSON-RPC request and await its response.
     *
     * @param params extra params; `"profile"` is added per [profile] unless
     *   already present; omitted when null/empty.
     * @param timeoutMs max wait for the matching response; no reply →
     *   [TimeoutCancellationException].
     * @throws RpcError on `"error"` responses.
     * @throws IOException-derived exception if not open / send fails /
     *   socket closes before the response.
     */
    suspend fun call(
        method: String,
        params: JsonObject? = null,
        timeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
        scoped: Boolean = true,
        expectedGeneration: Int? = null,
    ): JsonElement {
        val (socket, callGen) = synchronized(stateLock) {
            val currentGen = socketGeneration.get()
            if (expectedGeneration != null && currentGen != expectedGeneration) {
                throw RpcSocketClosedException("connection changed")
            }
            val current = webSocket
            if (_state.value != SocketState.Open || current == null) {
                throw RpcSocketClosedException("socket is not open")
            }
            current to currentGen
        }

        val id = nextId.incrementAndGet()
        val deferred = CompletableDeferred<JsonElement>()

        val frame = buildJsonObject {
            put("jsonrpc", JSONRPC_VERSION)
            put("id", id)
            put("method", method)
            (if (scoped) scopedParams(params) else params?.takeIf { it.isNotEmpty() })?.let { put("params", it) }
        }.toString()

        // recheck: a concurrent close or dashboard switch may have invalidated the socket while we built the frame
        val sent = synchronized(stateLock) {
            val currentGen = socketGeneration.get()
            if (currentGen != callGen || (expectedGeneration != null && currentGen != expectedGeneration)) {
                throw RpcSocketClosedException("connection changed")
            }
            if (_state.value != SocketState.Open || webSocket !== socket) {
                throw RpcSocketClosedException("socket closed before frame could be sent")
            }
            pending[id] = PendingCall(callGen, method, deferred)
            val ok = socket.send(frame)
            if (!ok) pending.remove(id)
            ok
        }
        if (!sent) {
            throw RpcSocketClosedException("socket closed before frame could be sent")
        }

        val sentAt = System.currentTimeMillis()
        var failure: Throwable? = null
        return try {
            // run on a non-test dispatcher so the timeout is real time, never
            // a virtual-time scheduler
            withContext(Dispatchers.Default) {
                withTimeout(timeoutMs) { deferred.await() }
            }
        } catch (e: Throwable) {
            failure = e
            throw e
        } finally {
            pending.remove(id)
            if (method != GATEWAY_PING_METHOD && method != PING_METHOD) trace?.requested(method, sentAt, failure)
        }
    }

    /** Close the socket; idempotent. */
    fun close() {
        log("close")
        val socket = socketDown(null)   // bumps generation: late callbacks on old sockets become no-ops
        socket?.close(1000, null)
    }

    /** Closes the socket only if its current generation is still [expectedGen]. */
    fun closeIfGeneration(expectedGen: Int) {
        val socket = socketDown(null, expectedGen = expectedGen) ?: return
        log("closeIfGeneration($expectedGen)")
        socket.close(1000, null)
    }

    // --- internals ---

    /**
     * Answers a server→client request with a result frame (a clarify's
     * single legacy question). False when the frame could not be written, so
     * the caller can say the answer wasn't sent; the gateway never
     * acknowledges a response frame.
     */
    fun respondToServerRequest(id: String, result: JsonObject): Boolean {
        val socket = webSocket ?: return false
        if (_state.value != SocketState.Open) return false
        val frame = buildJsonObject {
            put("jsonrpc", JSONRPC_VERSION)
            put("id", id)
            put("result", result)
        }.toString()
        return try {
            socket.send(frame)
        } catch (ignored: Throwable) {
            false
        }
    }

    /** `params` + `profile`, or `null` when the result would be empty. */
    private fun scopedParams(params: JsonObject?): JsonObject? {
        val base = params ?: JsonObject(emptyMap())
        // A caller-supplied profile is explicit intent and always wins; a
        // chat opened under another profile names that one (iOS
        // `scopeParams`); otherwise the socket's own profile scopes, when
        // it isn't the default (which needs no naming).
        val owner = if (!base.containsKey(PROFILE_KEY)) {
            // A connect card's answer names its chat in `owner`.
            ((base["session_id"] ?: (base["owner"] as? JsonObject)?.get("session_id")) as? JsonPrimitive)?.contentOrNull
                ?.let { sessionProfileLookup?.invoke(it) }
        } else {
            null
        }
        val effective = owner ?: profile
        val scoped = if (effective != null && effective != DEFAULT_PROFILE && !base.containsKey(PROFILE_KEY)) {
            JsonObject(base + (PROFILE_KEY to JsonPrimitive(effective)))
        } else {
            base
        }
        return scoped.takeIf { it.isNotEmpty() }
    }

    /** [dropped] says why an open socket went away by itself; null when the app closed it. */
    private fun socketDown(cause: Throwable?, expectedGen: Int? = null, dropped: String? = null): WebSocket? {
        val detached = synchronized(stateLock) {
            val currentGen = socketGeneration.get()
            if (expectedGen != null && currentGen != expectedGen) return null
            socketGeneration.incrementAndGet()   // invalidate stale callbacks
            // Before the state changes, so the reconnect it starts is traced after the drop.
            if (dropped != null && _state.value == SocketState.Open) {
                trace?.dropped(dropped, System.currentTimeMillis() - openedAt)
            }
            _state.value = SocketState.Closed
            val previousSocket = webSocket
            webSocket = null
            val completion = openCompletion.also { openCompletion = null }
            val detachedKeepalive = if (expectedGen == null || keepaliveJob?.first == expectedGen) {
                keepaliveJob?.second.also { keepaliveJob = null }
            } else {
                null
            }
            val drained = mutableListOf<CompletableDeferred<JsonElement>>()
            val iter = pending.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (expectedGen == null || entry.value.generation == expectedGen) {
                    drained += entry.value.deferred
                    iter.remove()
                }
            }
            DetachedResources(completion, previousSocket, detachedKeepalive, drained)
        }
        log("socketDown: ${cause?.let { it::class.simpleName + ": " + it.message } ?: "normal"}")
        detached.keepalive?.cancel()

        if (detached.completion != null && detached.completion.isActive) {
            detached.completion.completeExceptionally(openFailure(cause))
        }

        if (detached.pendingCalls.isNotEmpty()) {
            val failure = socketClosedException(cause)
            for (deferred in detached.pendingCalls) deferred.completeExceptionally(failure)
        }
        return detached.closedSocket
    }

    private fun openFailure(cause: Throwable?): IOException =
        if (cause is IOException) cause
        else IOException(cause?.message ?: "socket closed before open completed", cause)

    private fun socketClosedException(cause: Throwable?): IOException {
        val suffix = cause?.message?.let { ": $it" }.orEmpty()
        return RpcSocketClosedException("socket closed$suffix")
    }

    /**
     * One keepalive probe. `gateway.ping` is answered by the gateway's socket
     * reader itself (tui_gateway/ws.py), so it measures the link even while
     * this connection's serial lane runs a long handler (a compression's LLM
     * call); a plain `ping` queues behind that handler and goes unanswered
     * (Desktop probes the same way, apps/shared gateway-liveness-policy.ts).
     * Any answer proves the host alive. A host older than `gateway.ping`
     * answers METHOD_NOT_FOUND: this socket probes with `ping` from then on.
     */
    private suspend fun ping(gen: Int) {
        val method = pingMethod
        try {
            call(method, timeoutMs = pingTimeoutMs, scoped = method != GATEWAY_PING_METHOD, expectedGeneration = gen)
        } catch (e: RpcError) {
            if (e.code == METHOD_NOT_FOUND && method == GATEWAY_PING_METHOD) pingMethod = PING_METHOD
        }
    }

    private fun startKeepalive(gen: Int) {
        if (keepaliveIntervalMs <= 0L) return
        val previousJob: Job?
        val newJob: Job
        synchronized(stateLock) {
            if (_state.value != SocketState.Open || socketGeneration.get() != gen) return
            previousJob = keepaliveJob?.second
            failedPings.set(0)
            pingMethod = GATEWAY_PING_METHOD   // a new socket may reach a newer host
            newJob = scope.launch(start = CoroutineStart.LAZY) {
                while (isActive) {
                    delay(keepaliveIntervalMs)
                    if (_state.value != SocketState.Open || socketGeneration.get() != gen) break

                    val framesBeforePing = inboundFrames.get()
                    val pingOk = try {
                        ping(gen)
                        true
                    } catch (e: TimeoutCancellationException) {
                        false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        false
                    }

                    when {
                        // an answered ping is proof of life
                        pingOk -> failedPings.set(0)
                        // a frame since the ping went out proves the host alive even
                        // though the ping itself went unanswered
                        inboundFrames.get() != framesBeforePing -> failedPings.set(0)
                        failedPings.incrementAndGet() >= PING_FAILURES_BEFORE_CLOSE -> {
                            socketDown(PingFailedException(), expectedGen = gen, dropped = "keepalive unanswered")
                            break
                        }
                    }
                }
            }
            keepaliveJob = gen to newJob
        }
        previousJob?.cancel()
        newJob.start()
    }

    private fun handleText(webSocket: WebSocket, text: String, gen: Int) {
        // Any frame from the host is proof the link is alive: clear a run of
        // unanswered pings so a stalled host recovers instead of dropping.
        inboundFrames.incrementAndGet()
        failedPings.set(0)
        try {
            val element = try {
                Json.parseToJsonElement(text)
            } catch (t: Throwable) {
                return // unparseable: ignore, never crash the reader
            }
            val obj = element as? JsonObject ?: return

            val method = (obj["method"] as? JsonPrimitive)?.contentOrNull
            val idElement = obj["id"]

            if (method == EVENT_METHOD) {
                val params = obj["params"] as? JsonObject
                if (params != null && !_events.tryEmit(params)) {
                    // never silently drop events: close so the caller reconnects + re-resumes
                    socketDown(IOException(EVENT_OVERFLOW_MESSAGE), expectedGen = gen)
                }
                return
            }

            if (method != null) {
                // server request: non-"event" method + string id
                if (idElement is JsonPrimitive && idElement.isString) {
                    val requestId = idElement.content
                    val requestParams = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
                    val handled = try {
                        serverRequestHandler?.invoke(requestId, method, requestParams) == true
                    } catch (t: Throwable) {
                        false   // never crash the reader on a handler's own failure
                    }
                    if (!handled) {
                        val reply = buildJsonObject {
                            put("jsonrpc", JSONRPC_VERSION)
                            put("id", idElement)
                            put("error", buildJsonObject {
                                put("code", METHOD_NOT_FOUND)
                                put("message", "no handler for server request: $method")
                            })
                        }
                        try {
                            webSocket.send(reply.toString())
                        } catch (ignored: Throwable) {
                            // socket may be closing; never crash the reader
                        }
                    }
                }
                return // unknown notification/method: ignore
            }

            // response
            val id = (idElement as? JsonPrimitive)?.intOrNull ?: return
            val pendingCall = pending[id] ?: return
            if (pendingCall.generation != gen || !pending.remove(id, pendingCall)) return
            val deferred = pendingCall.deferred
            val error = obj["error"] as? JsonObject
            if (error != null) {
                deferred.completeExceptionally(
                    RpcError(
                        code = error["code"]?.jsonPrimitive?.intOrNull ?: -1,
                        message = error["message"]?.jsonPrimitive?.contentOrNull ?: "",
                        data = error["data"]?.takeIf { it !is JsonNull },
                        method = pendingCall.method,
                    ),
                )
            } else {
                deferred.complete(obj["result"] ?: JsonNull)
            }
        } catch (t: Throwable) {
            // never crash the reader
        }
    }

    private inner class PingFailedException : IOException("ping failed")

    /**
     * A listener per socket, bound to its open's [gen]. Every callback is a
     * no-op once [gen] is no longer current (a later open / close invalidated
     * it), so a stale socket can never touch the live connection. A stale
     * [onOpen] just closes that stale socket.
     */
    private inner class RpcListener(private val gen: Int) : WebSocketListener() {

        /** true iff this socket's generation is still the current one. */
        private fun current(): Boolean = gen == socketGeneration.get()

        override fun onOpen(webSocket: WebSocket, response: Response) {
            var accepted = false
            var completion: CompletableDeferred<Unit>? = null
            synchronized(stateLock) {
                if (gen == socketGeneration.get()) {
                    accepted = true
                    this@RpcSocket.webSocket = webSocket
                    lastOpenedGeneration = gen
                    openedAt = System.currentTimeMillis()
                    _state.value = SocketState.Open
                    completion = openCompletion
                }
            }
            if (!accepted) {
                // stale socket finished connecting after a newer open/close: close it, don't touch state
                try {
                    webSocket.close(1000, null)
                } catch (ignored: Throwable) {
                }
                return
            }
            log("opened")
            completion?.complete(Unit)
            startKeepalive(gen)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!current()) return
            handleText(webSocket, text, gen)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // text frames only; ignore binary
            if (!current()) return
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (!current()) return
            // Tear down this generation atomically before replying with close(),
            // so onClosed on OkHttp's writer thread sees the bumped generation
            // and cannot race a newer socket opening right away.
            socketDown(null, expectedGen = gen, dropped = "closed by the gateway ($code)")
            try {
                webSocket.close(1000, null)
            } catch (ignored: Throwable) {
                // ignore
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            socketDown(null, expectedGen = gen, dropped = "closed by the gateway ($code)")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val refused = response?.code == 401 || response?.code == 403
            socketDown(if (refused) SocketSignInRefusedException(t) else t, expectedGen = gen, dropped = traceReason(t))
        }
    }

    companion object {
        /** Strip query string from a URL for logging (never log tickets/tokens). */
        fun stripQuery(url: String): String = url.substringBefore('?')

        /** Keepalive interval: `ping` while open. */
        const val DEFAULT_KEEPALIVE_INTERVAL_MS: Long = 15_000L

        /** Per-call response timeout. */
        const val DEFAULT_CALL_TIMEOUT_MS: Long = 30_000L

        /** Ping call timeout: one keepalive ping's budget (iOS' `keepalivePingTimeout` is 10 s). */
        const val PING_CALL_TIMEOUT_MS: Long = 10_000L

        /** Pings in a row with no answer and no other frame before the socket is dropped. */
        const val PING_FAILURES_BEFORE_CLOSE = 3

        private const val JSONRPC_VERSION = "2.0"
        private const val CLIENT_HEADER_NAME = "X-Conduit-Client"
        private const val CLIENT_HEADER_VALUE = "conduit"
        private const val EVENT_METHOD = "event"
        private const val PING_METHOD = "ping"
        private const val GATEWAY_PING_METHOD = "gateway.ping"
        private const val PROFILE_KEY = "profile"
        private const val DEFAULT_PROFILE = "default"
        private const val METHOD_NOT_FOUND = -32601
        private const val EVENT_REPLAY = 0
        private const val EVENT_BUFFER = 4096
        private const val EVENT_OVERFLOW_MESSAGE = "event buffer overflow"
    }
}
