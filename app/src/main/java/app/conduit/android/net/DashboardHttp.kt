package app.conduit.android.net

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A dashboard answer larger than the caller can take. iOS' bridge throws
 * `DashboardTicketBridgeError.oversizedResponse` at the same bound
 * (`AppState+ChatSupport.swift:159-160`).
 */
class DashboardResponseTooLargeException : IOException("response too large")

/** Raised when a pinned sync pass detects that the signed-in dashboard or profile changed. */
class BoundDestinationChangedException : IOException("bound destination changed")

/** Runs [block] while forwarding coroutine cancellation immediately to [call]. */
internal suspend inline fun <T> withCancellableCall(call: Call, crossinline block: suspend () -> T): T = coroutineScope {
    val finished = AtomicBoolean(false)
    val guard = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { if (!finished.get()) call.cancel() }
    }
    try {
        block()
    } catch (e: IOException) {
        if (!currentCoroutineContext().isActive) throw CancellationException("HTTP call cancelled", e)
        throw e
    } finally {
        finished.set(true)
        guard.cancel()
    }
}

/**
 * A dashboard REST call that answered with a non-2xx status. [userMessage]
 * maps it to the words iOS shows under a failed dashboard request
 * (`DashboardTicketBridge.describe`, `Conduit/Services/DashboardTicketBridge.swift:561`).
 */
class DashboardHttpException(
    val status: Int,
    val detail: String,
    val retryAfterSeconds: Long? = null,
) : IOException(detail) {

    val userMessage: String
        get() {
            val trimmed = detail.trim()
            val meaningful = trimmed.isNotEmpty() && trimmed.lowercase() !in GENERIC_DETAILS
            return when {
                status == 0 -> NETWORK_MESSAGE
                status == 403 && trimmed.contains("profile_mismatch", ignoreCase = true) ->
                    tr("Hermes says this chat belongs to another profile. Switch to that profile, then try again.")
                status == 403 && (trimmed.contains("permission_denied", ignoreCase = true)) ->
                    tr("Hermes only lets the computer it runs on change this older chat. Change it there instead.")
                status == 401 || status == 403 ->
                    tr("Hermes turned this down because the dashboard sign-in expired or doesn't allow it. Sign in again, then try once more.")
                status == 404 || status == 405 || status == 501 ->
                    if (meaningful) trimmed else tr("Your Hermes server doesn't support this yet. Update Hermes, then try again.")
                status == 409 ->
                    tr("Hermes is busy right now. Wait a moment, then try again.")
                status == 429 ->
                    when {
                        meaningful -> trimmed
                        retryAfterSeconds != null && retryAfterSeconds > 0 ->
                            trf("Hermes is busy right now. Try again in %s seconds.", retryAfterSeconds)
                        else -> tr("Hermes is busy right now. Wait a moment, then try again.")
                    }
                status == 502 ->
                    tr("The Hermes dashboard isn't reachable (HTTP 502). Check that it is running.")
                status in 500..599 ->
                    if (meaningful) trf("Hermes ran into a problem: %s. Check the Hermes logs, then try again.", trimmed)
                    else tr("Hermes ran into a problem on the server. Check the Hermes logs, then try again.")
                else ->
                    if (meaningful) trimmed else tr("Hermes didn't accept this request. Updating Hermes and Conduit usually fixes this.")
            }
        }

    companion object {
        /** iOS `HermesError`'s reach failure (`DashboardTicketBridge.describe`, status 0). */
        const val NETWORK_MESSAGE =
            "Conduit couldn't reach your Hermes dashboard. Check this device's network connection and that the dashboard is running."

        /** Bare HTTP reason phrases, which say nothing a person can act on (iOS `genericDetails`). */
        private val GENERIC_DETAILS = setOf(
            "not found", "method not allowed", "bad request", "internal server error",
            "internal error", "service unavailable", "bad gateway", "gateway timeout",
            "request timeout", "too many requests", "forbidden", "unauthorized",
            "failed to fetch", "load failed",
        )
    }
}

/** [body] for one sending: OkHttp would repeat it after a 408, a 503 or a lost connection. */
private class SentOnceBody(private val body: RequestBody) : RequestBody() {
    private val sent = AtomicBoolean(false)
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: okio.BufferedSink) {
        if (sent.getAndSet(true)) throw IOException("already sent")
        body.writeTo(sink)
    }
}

/**
 * REST calls to the dashboard with the sign-in the socket uses: the session
 * token for token/loopback mode, login cookies for a username and password.
 * Used by the session mutations Plan 2 keeps on HTTP (`PATCH`/`DELETE
 * /api/sessions/{id}`) and the plugin's Done marks; no Android classes.
 */
class DashboardHttp(
    baseUrl: String,
    private val mode: AuthMode?,
    client: OkHttpClient,
    private val delayMs: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /** Persist each rotated native grant before it is spent again (see [DashboardAuth.onTokensRotated]). */
    onTokensRotated: (suspend (AuthMode.Bearer) -> Unit)? = null,
    /** Persist each rotated dashboard session cookie (see [DashboardAuth.onCookiesRotated]). */
    private val onCookiesRotated: (suspend (AuthMode.CookieSession) -> Unit)? = null,
) {
    private val base: String = DashboardUrl.normalize(baseUrl)

    private val client: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(SameOriginRedirectInterceptor)
        .build()

    /** Newest session cookie header for [AuthMode.CookieSession] (merged rotations). */
    @Volatile private var cookieSessionHeader: String =
        CloudflareAccessCookies.sanitizeSession((mode as? AuthMode.CookieSession)?.cookieHeader)

    private val authMutex = Mutex()

    private val auth = DashboardAuth(base, client).also {
        it.onTokensRotated = onTokensRotated
        it.onCookiesRotated = { rotated ->
            authMutex.withLock {
                cookieSessionHeader = rotated.cookieHeader
                onCookiesRotated?.invoke(rotated)
            }
        }
    }

    @Volatile private var passwordProviderName: String? = null

    @Volatile private var cookies: List<Cookie> = emptyList()

    @Volatile private var scrapedToken: String? = null

    /**
     * One JSON request. [query] is added to the path; [body] is sent as JSON
     * for PUT, POST and DELETE when one is given (GET never sends one). A 401
     * on a password sign-in is retried once with fresh cookies (the dashboard
     * session expired). [maxResponseBytes] bounds what is read, as iOS'
     * `requestJSON(maxResponseBytes:)` does. [readTimeoutMs] bounds each wait to read or send data.
     * [sendOnce] is for a change that mustn't be done twice: OkHttp doesn't repeat it by itself.
     *
     * @throws DashboardHttpException on a non-2xx answer.
     * @throws DashboardResponseTooLargeException when the answer exceeds [maxResponseBytes].
     * @throws IOException on a transport failure.
     */
    suspend fun json(
        method: String,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: JsonObject? = null,
        maxResponseBytes: Int = MAX_RESPONSE_BYTES,
        callTimeoutMs: Long? = null,
        readTimeoutMs: Long? = null,
        sendOnce: Boolean = false,
    ): JsonObject = send(
        method, path, query, body?.toString()?.toRequestBody(JSON_MEDIA_TYPE), maxResponseBytes,
        retryOn401 = true, retryOn429 = true, callTimeoutMs = callTimeoutMs, readTimeoutMs = readTimeoutMs,
        sendOnce = sendOnce,
    )

    /**
     * Posts [file] to a multipart upload route (`/api/files/upload-stream`), to be stored as
     * [hostPath]. It is read from disk as it goes out, so its size never reaches memory.
     */
    suspend fun uploadFile(path: String, hostPath: String, file: java.io.File): JsonObject {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("path", hostPath)
            .addFormDataPart("file", "upload", file.asRequestBody(BINARY_MEDIA_TYPE))
            .build()
        return send(
            "POST", path, emptyList(), form, MAX_RESPONSE_BYTES,
            retryOn401 = true, retryOn429 = false, readTimeoutMs = UPLOAD_STALL_TIMEOUT_MS,
        )
    }

    private suspend fun send(
        method: String,
        path: String,
        query: List<Pair<String, String>>,
        body: RequestBody?,
        maxResponseBytes: Int,
        retryOn401: Boolean,
        retryOn429: Boolean,
        callTimeoutMs: Long? = null,
        readTimeoutMs: Long? = null,
        sendOnce: Boolean = false,
    ): JsonObject = withContext(Dispatchers.IO) {
        var url = DashboardUrl.endpoint(base, path)
        if (query.isNotEmpty()) {
            url = url.newBuilder().apply {
                query.forEach { (name, value) -> addQueryParameter(name, value) }
            }.build()
        }
        val builder = Request.Builder().url(url)
        // A refused sign-in (the dashboard down, its login answering 502)
        // reads as a refused route here, so callers catching IOException
        // show it instead of dying on the raw AuthError.
        val header = try {
            authHeader()
        } catch (e: AuthError) {
            throw e.toDashboardHttpException()
        }
        val sentCookies = if (mode is AuthMode.Password) cookies else emptyList()
        val sentBearerAccess = if (mode is AuthMode.Bearer) {
            header?.second?.removePrefix("Bearer ")
        } else {
            null
        }
        header?.let { (name, value) -> builder.header(name, value) }
        val normalizedMethod = method.uppercase()
        when (normalizedMethod) {
            "GET" -> builder.get()
            "DELETE" -> if (body != null) {
                builder.delete(body)
            } else {
                builder.delete()
            }
            else -> (body ?: "".toRequestBody(JSON_MEDIA_TYPE)).let {
                builder.method(normalizedMethod, if (sendOnce) SentOnceBody(it) else it)
            }
        }
        val requestClient = callTimeoutMs?.let {
            client.newBuilder().callTimeout(it, TimeUnit.MILLISECONDS).readTimeout(it, TimeUnit.MILLISECONDS).build()
        } ?: readTimeoutMs?.let {
            client.newBuilder().readTimeout(it, TimeUnit.MILLISECONDS).writeTimeout(it, TimeUnit.MILLISECONDS).build()
        } ?: client
        val call = requestClient.newCall(builder.build())
        val (response, text) = withCancellableCall(call) {
            val r = try {
                call.execute()
            } catch (e: IOException) {
                if (!currentCoroutineContext().isActive) throw CancellationException("HTTP call cancelled", e)
                throw DashboardHttpException(0, e.message ?: "")
            }
            r.use { it to readBody(it, maxResponseBytes) }
        }
        var retryAuth = false
        var retryAuthBearer = false
        var retryRateLimitDelayMs: Long? = null
        response.let {
            if (mode is AuthMode.CookieSession) applyRotatedCookies(it)
            val retryAfterSeconds = if (it.code == 429) parseRetryAfterSeconds(it.header("Retry-After")) else null
            if (it.code == 401 && retryOn401 && mode is AuthMode.Password) {
                retryAuth = true
            } else if (
                it.code == 401 && retryOn401 && mode is AuthMode.Bearer &&
                (normalizedMethod == "GET" || normalizedMethod == "HEAD")
            ) {
                // A native grant Hermes refused: rotate once and replay the
                // safe request with the fresh grant (mutations are not
                // replayed, as on iOS).
                retryAuthBearer = true
            } else if (
                it.code == 429 &&
                retryOn429 &&
                normalizedMethod == "GET" &&
                (retryAfterSeconds == null || retryAfterSeconds <= MAX_AUTO_RETRY_AFTER_SECONDS)
            ) {
                retryRateLimitDelayMs = (retryAfterSeconds ?: DEFAULT_RATE_LIMIT_RETRY_SECONDS)
                    .coerceIn(0L, MAX_AUTO_RETRY_AFTER_SECONDS) * 1000L
            } else if (!it.isSuccessful) {
                throw DashboardHttpException(it.code, detailOf(text, it), retryAfterSeconds = retryAfterSeconds)
            } else {
                return@withContext parseObject(text)
            }
        }
        if (retryAuthBearer) {
            val bearer = mode as? AuthMode.Bearer
            if (bearer != null) {
                try {
                    auth.freshBearer(bearer, rejectedAccessToken = sentBearerAccess)
                } catch (e: AuthError) {
                    throw e.toDashboardHttpException()
                }
            }
            return@withContext send(
                method,
                path,
                query,
                body,
                maxResponseBytes,
                retryOn401 = false,
                retryOn429 = retryOn429,
                callTimeoutMs = callTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                sendOnce = sendOnce,
            )
        }
        if (retryAuth) {
            authMutex.withLock {
                if (cookies == sentCookies) cookies = emptyList()
            }
            return@withContext send(
                method,
                path,
                query,
                body,
                maxResponseBytes,
                retryOn401 = false,
                retryOn429 = retryOn429,
                callTimeoutMs = callTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                sendOnce = sendOnce,
            )
        }
        retryRateLimitDelayMs?.let { waitMs ->
            if (waitMs > 0L) delayMs(waitMs)
            return@withContext send(
                method,
                path,
                query,
                body,
                maxResponseBytes,
                retryOn401 = retryOn401,
                retryOn429 = false,
                callTimeoutMs = callTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                sendOnce = sendOnce,
            )
        }
        JsonObject(emptyMap())
    }

    /** The answer's text, refusing one longer than [limit] without buffering all of it. */
    private fun readBody(response: Response, limit: Int): String {
        val source = response.body?.source() ?: return ""
        val buffer = Buffer()
        while (buffer.size <= limit) {
            val read = source.read(buffer, limit.toLong() + 1 - buffer.size)
            if (read == -1L) break
        }
        if (buffer.size > limit) throw DashboardResponseTooLargeException()
        return buffer.readUtf8()
    }

    private suspend fun authHeader(): Pair<String, String>? = when (val m = mode) {
        is AuthMode.Token -> HEADER_SESSION_TOKEN to m.token
        is AuthMode.Bearer -> "Authorization" to "Bearer ${auth.freshBearer(m).accessToken}"
        is AuthMode.Password -> {
            val active = cookies.ifEmpty {
                authMutex.withLock {
                    cookies.ifEmpty {
                        val provider = passwordProviderName
                            ?: (auth.passwordProvider() ?: "basic").also { passwordProviderName = it }
                        auth.login(m.user, m.pass, provider).also { cookies = it }
                    }
                }
            }
            "Cookie" to active.joinToString("; ") { "${it.name}=${it.value}" }
        }
        is AuthMode.CookieSession -> {
            val header = cookieSessionHeader
            if (header.isBlank()) throw DashboardHttpException(401, "")
            "Cookie" to header
        }
        null -> {
            val token = scrapedToken ?: authMutex.withLock {
                scrapedToken ?: auth.loopbackToken()
                    ?.takeIf { it.isNotBlank() }
                    ?.also { scrapedToken = it }
            }
            if (token.isNullOrBlank()) throw DashboardHttpException(401, "")
            HEADER_SESSION_TOKEN to token
        }
    }

    /**
     * Merges any `Set-Cookie` on a [AuthMode.CookieSession] response into the
     * current cookie header and notifies [onCookiesRotated] when it changed.
     * Expired deletions drop the cookie.
     */
    private suspend fun applyRotatedCookies(response: Response) {
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isEmpty()) return
        authMutex.withLock {
            val before = cookieSessionHeader
            val header = mergeRotatedSessionCookies(
                before,
                setCookies,
                response.request.url,
                base,
            )
            if (header == before) return@withLock
            cookieSessionHeader = header
            onCookiesRotated?.invoke(AuthMode.CookieSession(header))
        }
    }

    /**
     * An OkHttp client that signs each request to the dashboard's own origin
     * and leaves other hosts alone, for a chat's pictures (coil). The
     * sign-in is read once, as a picture request cannot wait on a login
     * inside OkHttp's interceptor. A cookie session is read per request so a
     * rotated header is picked up.
     */
    suspend fun pictureClient(): OkHttpClient {
        val header = authHeader() ?: throw DashboardHttpException(401, "")
        val origin = base.toHttpUrl()
        return client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                if (request.url.host == origin.host && request.url.port == origin.port) {
                    val activeHeader = if (mode is AuthMode.CookieSession) {
                        cookieSessionHeader.takeIf { it.isNotBlank() }?.let { "Cookie" to it }
                    } else {
                        header
                    }
                    val signed = if (activeHeader != null) {
                        request.newBuilder().header(activeHeader.first, activeHeader.second).build()
                    } else {
                        request
                    }
                    chain.proceed(signed)
                } else {
                    chain.proceed(request)
                }
            }
            .build()
    }

    /**
     * Opens a dashboard WebSocket on [path] (the audio streams), signed in
     * like a REST call. OkHttp pings every [pingIntervalMs] (or
     * [SOCKET_PING_SECONDS] when 0) so a path that died without a close is
     * found (iOS `VoiceSocketKeepalive`).
     */
    suspend fun openSocket(
        path: String,
        query: List<Pair<String, String>>,
        listener: WebSocketListener,
        pingIntervalMs: Long = 0L,
        requireSecure: Boolean = false,
    ): WebSocket {
        val active = mode?.let {
            if (it is AuthMode.CookieSession) {
                if (cookieSessionHeader.isBlank()) throw DashboardHttpException(401, "")
                it.copy(cookieHeader = cookieSessionHeader)
            } else {
                it
            }
        }
        val m = active ?: AuthMode.Token(
            scrapedToken ?: auth.loopbackToken()?.takeIf { it.isNotBlank() }?.also { scrapedToken = it }
                ?: throw DashboardHttpException(401, ""),
        )
        val url = auth.socketUrlFor(m, path, query, requireSecure = requireSecure)
        val request = Request.Builder().url(url).header("X-Conduit-Client", "conduit").build()
        val pingMs = if (pingIntervalMs > 0L) pingIntervalMs else SOCKET_PING_SECONDS * 1_000L
        return client.newBuilder().pingInterval(pingMs, java.util.concurrent.TimeUnit.MILLISECONDS).build()
            .newWebSocket(request, listener)
    }

    /** A dashboard route's body as it came, for an answer that isn't JSON; null as the absolute-URL [bytes]. */
    suspend fun bytes(path: String, query: List<Pair<String, String>>, maxBytes: Long): ByteArray? {
        val url = DashboardUrl.endpoint(base, path).newBuilder()
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        return bytes(url.build().toString(), maxBytes)
    }

    /**
     * A picture's bytes from an absolute dashboard URL, bounded like iOS'
     * `BoundedRemoteImage` so a reply can't hand the viewer a 300 MB file.
     * [maxBytes] defaults to `DataURLLimits.maxDecodedBytes` (16 MB).
     */
    suspend fun bytes(url: String, maxBytes: Long): ByteArray? = withContext(Dispatchers.IO) {
        val builder = try {
            Request.Builder().url(url)
        } catch (_: IllegalArgumentException) {
            return@withContext null
        }
        authHeader()?.let { (name, value) -> builder.header(name, value) }
        val call = client.newCall(builder.get().build())
        // The app's client has no read timeout: only cancelling the call ends a stalled read.
        withCancellableCall(call) {
            val response = try {
                call.execute()
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                return@withCancellableCall null
            }
            response.use {
                if (!it.isSuccessful) return@use null
                val body = it.body ?: return@use null
                if (body.contentLength() > maxBytes) return@use null
                val input = body.byteStream()
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return@use null
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            }
        }
    }

    /**
     * Streams a dashboard file (`/api/fs/download`) to [destination] on disk,
     * signed in like every other request. This is the route past the data-URL
     * bound: `/api/fs/read-data-url` stops at 16 MB on both ends, so a large
     * generated video reaches the phone this way (iOS
     * `DashboardFileDownload.downloadFile`, which bounds storage at 512 MB).
     * The body is never held in memory; a file past [maxBytes] (announced or
     * actual) aborts the transfer and leaves no partial file behind.
     *
     * @return true when [destination] holds the whole file.
     */
    suspend fun downloadFile(
        path: String,
        query: List<Pair<String, String>>,
        destination: java.io.File,
        maxBytes: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        var url = DashboardUrl.endpoint(base, path)
        if (query.isNotEmpty()) {
            url = url.newBuilder().apply {
                query.forEach { (name, value) -> addQueryParameter(name, value) }
            }.build()
        }
        val builder = Request.Builder().url(url).header("Accept", "*/*")
        try {
            authHeader()?.let { (name, value) -> builder.header(name, value) }
        } catch (_: Throwable) {
            return@withContext false
        }
        val call = client.newCall(builder.get().build())
        try {
            // The app's client has no read timeout: only cancelling the call ends a stalled read.
            withCancellableCall(call) {
                call.execute().use {
                    if (!it.isSuccessful) return@use false
                    val body = it.body ?: return@use false
                    if (body.contentLength() > maxBytes) return@use false
                    destination.parentFile?.mkdirs()
                    var total = 0L
                    var complete = false
                    try {
                        body.byteStream().use { input ->
                            destination.outputStream().use { output ->
                                val chunk = ByteArray(256 * 1024)
                                while (total <= maxBytes) {
                                    ensureActive()
                                    val read = input.read(chunk)
                                    if (read < 0) break
                                    total += read
                                    output.write(chunk, 0, read)
                                }
                            }
                        }
                        complete = total <= maxBytes
                    } finally {
                        if (!complete) destination.delete()
                    }
                    complete
                }
            }
        } catch (_: IOException) {
            false
        }
    }

    /** Hermes' `detail` (or `error`) from a failed answer, else its words. */
    private fun detailOf(text: String, response: Response): String {
        val obj = parseObjectOrNull(text)
        val detail = obj?.get("detail") ?: obj?.get("error")
        val words = when (detail) {
            is JsonPrimitive -> detail.contentOrNull
            null -> null
            else -> detail.toString()
        }
        return words?.takeIf { it.isNotBlank() }
            ?: text.trim().take(MAX_DETAIL).ifBlank { response.message }
    }

    private fun parseObject(text: String): JsonObject = parseObjectOrNull(text) ?: JsonObject(emptyMap())

    private fun parseObjectOrNull(text: String): JsonObject? {
        if (text.isBlank()) return null
        return try {
            when (val element = Json.parseToJsonElement(text)) {
                is JsonObject -> element
                // A bare array (Hermes' `GET /api/cron/jobs`) is read under
                // "_array", as iOS' dashboard bridge wraps one.
                is JsonArray -> JsonObject(mapOf("_array" to element))
                else -> null
            }
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    companion object {
        /** Hermes' REST session token header (the page's `window.__HERMES_SESSION_TOKEN__`). */
        const val HEADER_SESSION_TOKEN = "X-Hermes-Session-Token"

        /** Keepalive ping spacing for the audio sockets. */
        const val SOCKET_PING_SECONDS = 25L

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val BINARY_MEDIA_TYPE = "application/octet-stream".toMediaType()

        /** How long an upload may stand still, or its answer take: a proxy may pass the file on only once it has all of it. */
        private const val UPLOAD_STALL_TIMEOUT_MS = 120_000L

        private const val MAX_DETAIL = 300

        /** The largest JSON answer a route is read up to: iOS `DataURLLimits.maxJSONResponseBytes` (24 MB). */
        const val MAX_RESPONSE_BYTES = 24 * 1024 * 1024

        /** Maximum Retry-After (seconds) automatically waited for a single idempotent GET retry on HTTP 429. */
        const val MAX_AUTO_RETRY_AFTER_SECONDS = 3L
        private const val DEFAULT_RATE_LIMIT_RETRY_SECONDS = 1L

        /** Parses an HTTP `Retry-After` delta-seconds header, returning null when absent or non-numeric. */
        internal fun parseRetryAfterSeconds(header: String?): Long? {
            val trimmed = header?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            return trimmed.toLongOrNull()?.coerceAtLeast(0L)
        }
    }
}
