package app.conduit.android.net

import app.conduit.android.data.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Authentication failures for dashboard sign-in. Each case maps to its own
 * user-facing message upstream; nothing here crashes.
 */
sealed class AuthError : Exception {
    constructor() : super()
    constructor(message: String) : super(message)
    constructor(message: String, cause: Throwable) : super(message, cause)

    /** Wrong username/password (HTTP 401/403 on login). */
    object BadCredentials : AuthError("Bad credentials")

    /** 401/403 on a request that carries no sign-in: a proxy, firewall or access list refused it. */
    object AccessDenied : AuthError("Access denied")

    /** Too many attempts (HTTP 429). */
    object RateLimited : AuthError(tr("Rate limited"))

    /** Server answered but isn't a Hermes dashboard (e.g. HTML 200, non-JSON). */
    object NotHermes : AuthError("Not a Hermes dashboard")

    /** No response / connection failure. */
    data class Network(override val cause: Throwable) : AuthError("Network error", cause)

    /** Server answered with an unexpected status. */
    data class Server(val status: Int) : AuthError("Server error (HTTP $status)")

    /** A native sign-in's refresh token was refused: sign in again. */
    object SessionExpired : AuthError("Session expired")

    /** Hermes answered recognizably but names no sign-in Conduit can use. */
    object NoSignInMethod : AuthError("No sign-in method")

    /** A 2xx answer whose shape is not the one the route promises. */
    object UnexpectedResponse : AuthError("Unexpected response")
}

/** How the app authenticates to a dashboard. */
sealed interface AuthMode {
    /** Pre-issued session token (header `X-Hermes-Session-Token`, ws `?token=`). */
    data class Token(val token: String) : AuthMode

    /** Username + password → login cookies → ws-ticket. */
    data class Password(val user: String, val pass: String) : AuthMode

    /**
     * Hermes' native browser sign-in tokens (`native_pkce`): sent as
     * `Authorization: Bearer` on REST and to mint a ws-ticket, refreshed at
     * `/auth/native/refresh`. For a self-hosted OIDC provider the access
     * token is the verified ID token Hermes brokered from the IdP.
     * [expiresAt] is epoch seconds, as Hermes sends `expires_at`.
     */
    data class Bearer(
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Long,
        val provider: String = "",
        val userId: String = "",
    ) : AuthMode {
        fun needsRefresh(nowEpochSeconds: Long = System.currentTimeMillis() / 1000): Boolean =
            expiresAt <= 0 || nowEpochSeconds >= expiresAt - REFRESH_SKEW_SECONDS

        companion object {
            const val REFRESH_SKEW_SECONDS = 60L
        }
    }

    /**
     * Session cookies harvested from an embedded legacy browser sign-in
     * (sent as `Cookie`, ws-ticket minted from them). Never logged: [toString]
     * redacts the header.
     */
    data class CookieSession(val cookieHeader: String) : AuthMode {
        override fun toString(): String = "CookieSession(cookieHeader=<redacted>)"
    }
}

/**
 * Dashboard authentication over OkHttp. Pure Kotlin/JVM; no Android framework.
 *
 * The supplied [client] is wrapped in a derived client that disables OkHttp's
 * own redirect handling and re-follows redirects only for same-origin targets
 * (never leaking cookies / authorization cross-origin).
 */
class DashboardAuth(
    baseUrl: String,
    client: OkHttpClient,
) {
    private val baseUrl: String = DashboardUrl.normalize(baseUrl)

    private val client: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .apply {
            if (client.readTimeoutMillis == 0) readTimeout(AUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (client.callTimeoutMillis == 0) callTimeout(AUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
        .addInterceptor(SameOriginRedirectInterceptor)
        .build()

    /**
     * Called with each rotated native token set BEFORE it is used anywhere
     * else: a refresh retires the old refresh token server-side, so the
     * replacement must be persisted (by the caller's store) before any
     * other request can spend it again. Never logs the tokens.
     */
    var onTokensRotated: (suspend (AuthMode.Bearer) -> Unit)? = null

    /**
     * Called with rotated session cookies after `mintTicket` when a
     * `CookieSession` sign-in received new `Set-Cookie` headers, so the
     * caller's store can persist the replacement. Never logs the header.
     */
    var onCookiesRotated: (suspend (AuthMode.CookieSession) -> Unit)? = null

    private val refreshMutex = Mutex()

    /** The newest grant this instance rotated or exchanged, when ahead of [AuthMode.Bearer] inputs. */
    @Volatile private var currentBearer: AuthMode.Bearer? = null

    /** `GET /api/status`. Public on Hermes. @throws AuthError */
    suspend fun status(): JsonObject = withContext(Dispatchers.IO) {
        val body = executeJson(
            Request.Builder().url(DashboardUrl.endpoint(baseUrl, "/api/status")).get().build(),
        )
        parseJsonObject(body)
    }

    /**
     * `GET /` and scrape `window.__HERMES_SESSION_TOKEN__="…"` (loopback token
     * mode). Returns `null` if the page can't be fetched or no token is present.
     */
    suspend fun loopbackToken(): String? = withContext(Dispatchers.IO) {
        try {
            val okCall = client.newCall(Request.Builder().url(DashboardUrl.endpoint(baseUrl, "/")).get().build())
            withCancellableCall(okCall) {
                okCall.execute().use {
                    if (!it.isSuccessful) return@withCancellableCall null
                    SESSION_TOKEN_REGEX.find(it.body?.string().orEmpty())?.groupValues?.get(1)
                }
            }
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Build the `/api/ws` WebSocket URL.
     *
     * - [AuthMode.Token]: `?token=` with **no** HTTP call.
     * - [AuthMode.Password]: `login(...)` then `mintTicket(...)` → `?ticket=`.
     */
    suspend fun socketUrl(mode: AuthMode): String = when (mode) {
        is AuthMode.Token -> {
            val http = DashboardUrl.endpoint(baseUrl, "/api/ws")
                .newBuilder()
                .addQueryParameter("token", mode.token)
                .build()
                .toString()
            WS_SCHEME_PREFIX.replace(http, "${webSocketScheme(baseUrl)}://")
        }

        is AuthMode.Password -> {
            val provider = passwordProvider() ?: "basic"
            val cookies = login(mode.user, mode.pass, provider)
            val (ticket, _) = mintTicket(cookies)
            DashboardUrl.webSocket(baseUrl, ticket)
        }

        is AuthMode.Bearer -> {
            val fresh = freshBearer(mode)
            DashboardUrl.webSocket(baseUrl, mintTicketWithBearer(fresh.accessToken))
        }

        is AuthMode.CookieSession -> {
            DashboardUrl.webSocket(baseUrl, mintCookieSessionTicket(mode))
        }
    }

    /**
     * A WebSocket URL for another dashboard route (`/api/audio/transcribe-stream`,
     * `speak-stream`, `/api/display/ws`, or live relays), authenticated like
     * [socketUrl]: `?token=` or a fresh `?ticket=`, plus [query] (the `profile`).
     * When [requireSecure] is true (used by the streaming speech routes), cleartext
     * `ws://` upgrades to non-loopback hosts are refused before attaching credentials.
     */
    suspend fun socketUrlFor(
        mode: AuthMode,
        path: String,
        query: List<Pair<String, String>>,
        requireSecure: Boolean = false,
    ): String {
        val endpoint = DashboardUrl.endpoint(baseUrl, path)
        val wsScheme = webSocketScheme(baseUrl)
        if (requireSecure && wsScheme != "wss" && !DashboardUrl.isLoopbackHost(endpoint.host)) {
            throw IOException("Refusing to send socket credentials over cleartext ws:// to ${endpoint.host}. Use https://.")
        }
        val builder = endpoint.newBuilder()
        when (mode) {
            is AuthMode.Token -> builder.addQueryParameter("token", mode.token)
            is AuthMode.Password -> {
                val provider = passwordProvider() ?: "basic"
                val (ticket, _) = mintTicket(login(mode.user, mode.pass, provider))
                builder.addQueryParameter("ticket", ticket)
            }
            is AuthMode.Bearer -> {
                val fresh = freshBearer(mode)
                builder.addQueryParameter("ticket", mintTicketWithBearer(fresh.accessToken))
            }
            is AuthMode.CookieSession -> builder.addQueryParameter("ticket", mintCookieSessionTicket(mode))
        }
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return WS_SCHEME_PREFIX.replace(builder.build().toString(), "$wsScheme://")
    }

    /**
     * `GET /api/auth/providers`; returns the `name` of the first provider with
     * `"supports_password": true`, or `null` when the route answers 503 ("no auth
     * providers registered", token-only mode) or no provider supports passwords.
     *
     * Other non-2xx → [AuthError]; 2xx non-JSON / missing `providers` →
     * [AuthError.NotHermes].
     */
    suspend fun passwordProvider(): String? = withContext(Dispatchers.IO) {
        val url = DashboardUrl.endpoint(baseUrl, "/api/auth/providers")
        val response = call(Request.Builder().url(url).get().build())
        response.use {
            if (it.code == HTTP_SERVICE_UNAVAILABLE) return@withContext null
            if (!it.isSuccessful) throw discoveryErrorFor(it.code)
            val providers = parseProviders(it.body?.string().orEmpty())
                ?: throw AuthError.NotHermes
            providers.firstOrNull { p ->
                (p as? JsonObject)?.get("supports_password")?.jsonPrimitive?.booleanOrNull == true
            }?.let { p ->
                (p as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
            }
        }
    }

    /**
     * `GET /api/auth/providers`; true iff **any** provider has
     * `"supports_password": true`. `name`/`id` are ignored.
     *
     * HTTP 503 on this route ("no auth providers registered", token-only mode)
     * → `false`. Other non-2xx → [AuthError]; 2xx non-JSON / missing
     * `providers` → [AuthError.NotHermes].
     */
    suspend fun needsPassword(): Boolean = passwordProvider() != null

    /**
     * `GET /api/status`'s `auth_flows`: true iff the dashboard advertises
     * `native_pkce` sign-in. Used to resolve a lazy "Sign in with browser"
     * choice between Custom Tabs and the legacy embedded browser.
     */
    suspend fun supportsNativeOAuth(): Boolean = withContext(Dispatchers.IO) {
        try {
            DashboardProviderCheck.advertisesNativeSignIn(statusAuthFlows())
        } catch (e: AuthError.Server) {
            // An edge redirect hides /api/status: treat it as no native flow
            // (the legacy embedded browser can pass the edge), matching
            // discovery's InteractiveRequired classification.
            if (e.isRedirectStatus()) false else throw e
        }
    }

    /**
     * How this dashboard signs in, from `GET /api/auth/providers` plus
     * `/api/status`'s `auth_flows` when the provider answer did not itself
     * advertise `native_pkce` (stock Hermes advertises flows only on
     * status; an edge may put them on the provider answer). Mirrors iOS'
     * `DashboardSignInResolver`: a failed or malformed capability answer
     * is an error, never a silent downgrade to another sign-in.
     *
     * @throws AuthError on transport failure, a non-Hermes answer, or no
     *   usable sign-in method ([AuthError.NoSignInMethod]).
     */
    @Volatile var discoveredPasswordProvider: String? = null
        private set

    suspend fun discovery(): DashboardSignInDecision = withContext(Dispatchers.IO) {
        discoveredPasswordProvider = null
        when (val answer = fetchProvidersAnswer()) {
            is ProvidersAnswer.InteractiveRequired -> DashboardSignInDecision.InteractiveRequired
            is ProvidersAnswer.Unavailable -> sessionTokenDecision()
            is ProvidersAnswer.Found -> {
                val providers = answer.providers
                if (providers.isEmpty()) return@withContext sessionTokenDecision()
                val supportsPassword = DashboardProviderCheck.supportsPassword(providers)
                discoveredPasswordProvider = if (supportsPassword) {
                    providers.firstOrNull { p ->
                        (p["supports_password"] as? JsonPrimitive)?.booleanOrNull == true
                    }?.let { p -> (p["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
                } else {
                    null
                }
                val nativeNames = DashboardProviderCheck.nativeProviderNames(providers)
                val pinned = DashboardProviderCheck.pinnedNativeProvider(providers)
                when {
                    supportsPassword && nativeNames.isNotEmpty() ->
                        DashboardSignInDecision.PasswordOrBrowser(pinned)
                    supportsPassword -> DashboardSignInDecision.Password
                    nativeNames.isNotEmpty() -> {
                        val advertised = answer.advertisedFlows
                        val native = try {
                            (advertised != null &&
                                DashboardProviderCheck.advertisesNativeSignIn(advertised)) ||
                                DashboardProviderCheck.advertisesNativeSignIn(statusAuthFlows())
                        } catch (e: AuthError.Server) {
                            // The status probe behind this check was answered
                            // by an edge redirect (#151): nothing past it is
                            // visible, so discovery is interactive-required
                            // (as a redirected providers answer would be).
                            if (e.isRedirectStatus()) {
                                return@withContext DashboardSignInDecision.InteractiveRequired
                            }
                            throw e
                        }
                        if (native) {
                            DashboardSignInDecision.Browser(pinned)
                        } else {
                            DashboardSignInDecision.LegacyBrowser
                        }
                    }
                    DashboardProviderCheck.hasLegacySessionProvider(providers) ->
                        DashboardSignInDecision.LegacyBrowser
                    else -> throw AuthError.NoSignInMethod
                }
            }
        }
    }

    /**
     * The codes OkHttp's `Response.isRedirect` surfaces: a surviving
     * cross-origin redirect from a probe (the interceptor follows
     * same-origin ones), i.e. an auth edge answered instead (#151).
     */
    private fun AuthError.Server.isRedirectStatus(): Boolean =
        status == 301 || status == 302 || status == 303 || status == 307 || status == 308

    /** The session-token decision for an empty/unavailable provider list. */
    private suspend fun sessionTokenDecision(): DashboardSignInDecision {
        val offered = try {
            DashboardProviderCheck.advertisesSessionToken(statusAuthProviders())
        } catch (e: AuthError.Server) {
            // The status probe was answered by an edge redirect (#151):
            // nothing past it is visible, not "no sign-in method". This is
            // also what Connection's expired-cookie re-check lands on.
            if (e.isRedirectStatus()) return DashboardSignInDecision.InteractiveRequired
            false
        } catch (e: AuthError) {
            if (e is AuthError.AccessDenied) throw e
            false
        }
        if (!offered) throw AuthError.NoSignInMethod
        return DashboardSignInDecision.SessionTokenOnly
    }

    /** `/api/status`'s `auth_providers`, strictly: anything else is unexpected. */
    private suspend fun statusAuthProviders(): List<String> {
        val json = status()
        val raw = json["auth_providers"] ?: return emptyList()
        return DashboardProviderCheck.stringList(raw) ?: throw AuthError.UnexpectedResponse
    }

    /**
     * `/api/status`'s `auth_flows`. Absent on an older server reads as no
     * flows; present but malformed is an unexpected response, as on iOS.
     */
    private suspend fun statusAuthFlows(): List<String> {
        val json = status()
        val raw = json["auth_flows"] ?: return emptyList()
        return DashboardProviderCheck.stringList(raw) ?: throw AuthError.UnexpectedResponse
    }

    private sealed interface ProvidersAnswer {
        data class Found(
            val providers: List<JsonObject>,
            val advertisedFlows: List<String>?,
        ) : ProvidersAnswer

        /** 503 "no auth providers registered" (token-only deployments). */
        object Unavailable : ProvidersAnswer

        /** Answered by a redirect to a sign-in service; nothing past it is visible. */
        object InteractiveRequired : ProvidersAnswer
    }

    private suspend fun fetchProvidersAnswer(): ProvidersAnswer {
        val endpoint = DashboardUrl.endpoint(baseUrl, "/api/auth/providers")
        val response = call(Request.Builder().url(endpoint).get().build())
        response.use {
            if (it.isRedirect) {
                if (it.header("Location") == null) throw AuthError.Server(it.code)
                return ProvidersAnswer.InteractiveRequired
            }
            if (it.code == HTTP_SERVICE_UNAVAILABLE) return ProvidersAnswer.Unavailable
            if (!it.isSuccessful) throw discoveryErrorFor(it.code)
            val wasRedirected = it.request.url != endpoint
            val element = try {
                Json.parseToJsonElement(it.body?.string().orEmpty())
            } catch (e: SerializationException) {
                null
            }
            val obj = element as? JsonObject
            val array = when (element) {
                is JsonArray -> element
                is JsonObject -> element["providers"] as? JsonArray
                else -> null
            }
            if (array == null) {
                // Answered directly without Hermes provider structure: not
                // Hermes. Reached through a (same-origin) redirect, it is a
                // sign-in portal on this origin: interactive sign-in.
                return if (wasRedirected) {
                    ProvidersAnswer.InteractiveRequired
                } else {
                    throw AuthError.NotHermes
                }
            }
            return ProvidersAnswer.Found(
                providers = array.mapNotNull { it as? JsonObject },
                advertisedFlows = obj?.let { DashboardProviderCheck.stringList(it["auth_flows"]) },
            )
        }
    }

    /**
     * Exchange a native loopback code for Hermes' bearer tokens:
     * `POST {base}/auth/native/token` `{"code","code_verifier"}`. The code
     * is single-use; tokens arrive in the body and no cookie is set.
     */
    suspend fun exchangeCode(code: String, verifier: String): AuthMode.Bearer =
        tokenRequest(
            path = "/auth/native/token",
            body = mapOf("code" to code, "code_verifier" to verifier),
            isRefresh = false,
            previousRefreshToken = "",
        )

    /** Rotate a native grant: `POST {base}/auth/native/refresh`. */
    suspend fun refreshBearer(tokens: AuthMode.Bearer): AuthMode.Bearer =
        tokenRequest(
            path = "/auth/native/refresh",
            body = mapOf("refresh_token" to tokens.refreshToken, "provider" to tokens.provider),
            isRefresh = true,
            previousRefreshToken = tokens.refreshToken,
        )

    private suspend fun tokenRequest(
        path: String,
        body: Map<String, String>,
        isRefresh: Boolean,
        previousRefreshToken: String,
    ): AuthMode.Bearer = withContext(Dispatchers.IO) {
        val url = DashboardUrl.endpoint(baseUrl, path)
        val payload = JsonObject(body.mapValues { JsonPrimitive(it.value) }).toString()
        val request = Request.Builder().url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE)).build()
        val response = call(request)
        response.use {
            if (isRefresh && it.code == HTTP_UNAUTHORIZED) throw AuthError.SessionExpired
            if (!it.isSuccessful) throw AuthError.Server(it.code)
            val obj = tryParseJsonObject(it.body?.string().orEmpty())
                ?: throw AuthError.Server(it.code)
            val tokens = parseTokenSet(obj, it.code, previousRefreshToken)
            currentBearer = tokens
            tokens
        }
    }

    private fun parseTokenSet(
        obj: JsonObject,
        status: Int,
        previousRefreshToken: String,
    ): AuthMode.Bearer {
        val access = obj["access_token"]?.jsonPrimitive?.contentOrNull
        if (access.isNullOrBlank()) throw AuthError.Server(status)
        return AuthMode.Bearer(
            accessToken = access,
            refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: previousRefreshToken,
            expiresAt = obj["expires_at"]?.jsonPrimitive?.longOrNull ?: 0L,
            provider = obj["provider"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            userId = obj["user_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    /**
     * The grant to send now: the newest rotated copy this instance holds,
     * refreshed first when it is about to expire, or when [rejectedAccessToken]
     * is the access token a request just sent and Hermes refused (a second
     * caller whose grant another coroutine already rotated reuses it
     * instead of spending the retired refresh token again).
     */
    suspend fun freshBearer(
        mode: AuthMode.Bearer,
        rejectedAccessToken: String? = null,
    ): AuthMode.Bearer = refreshMutex.withLock {
        val current = currentBearer ?: mode
        if (rejectedAccessToken != null) {
            if (current.accessToken != rejectedAccessToken && !current.needsRefresh()) {
                currentBearer = current
                return@withLock current
            }
        } else if (!current.needsRefresh()) {
            currentBearer = current
            return@withLock current
        }
        if (current.refreshToken.isBlank()) throw AuthError.SessionExpired
        val refreshed = refreshBearer(current)
        currentBearer = refreshed
        onTokensRotated?.invoke(refreshed)
        refreshed
    }

    /**
     * `POST {base}/api/auth/ws-ticket` with a bearer [accessToken] (no
     * cookies on the native path). Returns the single-use ticket.
     */
    suspend fun mintTicketWithBearer(accessToken: String): String = withContext(Dispatchers.IO) {
        val url = DashboardUrl.endpoint(baseUrl, "/api/auth/ws-ticket")
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $accessToken")
            .post(EMPTY_BODY)
            .build()
        val response = call(request)
        response.use {
            if (!it.isSuccessful) throw errorFor(it.code)
            val ticket = tryParseJsonObject(it.body?.string().orEmpty())
                ?.get("ticket")?.jsonPrimitive?.contentOrNull
            if (ticket.isNullOrBlank()) throw AuthError.Server(it.code)
            ticket
        }
    }

    /**
     * `POST {base}/auth/password-login` JSON `{"provider","username","password"}`.
     * @return cookies set by the server.
     * @throws AuthError.BadCredentials on 401/403, RateLimited on 429,
     *   Server on other non-2xx, Network on I/O failure.
     */
    suspend fun login(user: String, pass: String, provider: String = "basic"): List<Cookie> = withContext(Dispatchers.IO) {
        val url = DashboardUrl.endpoint(baseUrl, "/auth/password-login")
        val payload = JsonObject(
            mapOf(
                "provider" to JsonPrimitive(provider),
                "username" to JsonPrimitive(user),
                "password" to JsonPrimitive(pass),
            ),
        ).toString()
        val request = Request.Builder().url(url).post(payload.toRequestBody(JSON_MEDIA_TYPE)).build()
        val response = call(request)
        response.use {
            if (!it.isSuccessful) throw errorFor(it.code)
            collectCookies(it)
        }
    }

    /**
     * `POST {base}/api/auth/ws-ticket` with [cookies]. Returns the `ticket`
     * plus the cookie list with any rotated `Set-Cookie`s merged in.
     *
     * A 2xx body lacking a `ticket` → [AuthError.Server] with that status.
     */
    suspend fun mintTicket(cookies: List<Cookie>): Pair<String, List<Cookie>> {
        val existingHeader = cookieHeaderOf(cookies)
        val (ticket, mergedHeader) = mintTicketHeader(existingHeader)
        return ticket to cookieList(mergedHeader)
    }

    private suspend fun mintTicketHeader(existingHeader: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val url = DashboardUrl.endpoint(baseUrl, "/api/auth/ws-ticket")
        val builder = Request.Builder().url(url).post(EMPTY_BODY)
        if (existingHeader.isNotEmpty()) {
            // Same-origin dashboard; send the supplied cookies (OkHttp would
            // restrict by inferred Path, but login + ticket share an origin).
            builder.header("Cookie", existingHeader)
        }
        val response = call(builder.build())
        response.use {
            if (!it.isSuccessful) throw errorFor(it.code)
            val body = (it.body?.string().orEmpty())
            val ticket = tryParseJsonObject(body)?.get("ticket")?.jsonPrimitive?.contentOrNull
            if (ticket.isNullOrBlank()) throw AuthError.Server(it.code)
            val mergedHeader = mergeRotatedSessionCookies(
                existingHeader,
                it.headers(SET_COOKIE),
                response.request.url,
                baseUrl,
            )
            ticket to mergedHeader
        }
    }

    /**
     * Mint a ws-ticket from persisted session cookies and notify
     * [onCookiesRotated] when a `Set-Cookie` changed the header. A 401 means
     * the browser session expired (never a password retry):
     * [AuthError.SessionExpired].
     */
    private suspend fun mintCookieSessionTicket(mode: AuthMode.CookieSession): String {
        val existingHeader = CloudflareAccessCookies.sanitizeSession(mode.cookieHeader)
        val (ticket, mergedHeader) = try {
            mintTicketHeader(existingHeader)
        } catch (e: AuthError.BadCredentials) {
            throw AuthError.SessionExpired
        }
        if (mergedHeader != existingHeader) {
            onCookiesRotated?.invoke(AuthMode.CookieSession(mergedHeader))
        }
        return ticket
    }

    private fun cookieList(header: String?): List<Cookie> {
        val root = DashboardUrl.endpoint(baseUrl, "/")
        return CloudflareAccessCookies.parse(header)
            .filterNot { CloudflareAccessCookies.isAuthorizationName(it.first) }
            .map { (name, value) ->
                Cookie.Builder()
                    .name(name)
                    .value(value)
                    .hostOnlyDomain(root.host)
                    .path("/")
                    .build()
            }
    }

    private fun cookieHeaderOf(cookies: List<Cookie>): String =
        CloudflareAccessCookies.sanitizeSession(
            cookies.joinToString("; ") { "${it.name}=${it.value}" },
        )

    // --- internals ---

    private suspend fun call(request: Request): Response = try {
        val okCall = client.newCall(request)
        withCancellableCall(okCall) { okCall.execute() }
    } catch (e: IOException) {
        throw AuthError.Network(e)
    }

    private suspend fun executeJson(request: Request): String {
        val response = call(request)
        response.use {
            if (!it.isSuccessful) throw discoveryErrorFor(it.code)
            return (it.body?.string().orEmpty())
        }
    }

    private fun errorFor(code: Int): AuthError = when (code) {
        HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> AuthError.BadCredentials
        HTTP_TOO_MANY_REQUESTS -> AuthError.RateLimited
        else -> AuthError.Server(code)
    }

    /** Looking the dashboard up sends no sign-in, so a refusal there isn't about one (iOS `providerDiscovery`). */
    private fun discoveryErrorFor(code: Int): AuthError =
        if (code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN) AuthError.AccessDenied else errorFor(code)

    private fun collectCookies(response: Response): List<Cookie> {
        val url = response.request.url
        // Parse against a root-path URL so a Set-Cookie without an explicit
        // Path defaults to "/" (RFC 6265 directory inference would otherwise
        // scope it to e.g. /auth and it wouldn't match /api/auth/ws-ticket).
        val rootUrl = url.newBuilder().encodedPath("/").query(null).fragment(null).build()
        return response.headers(SET_COOKIE).mapNotNull { Cookie.parse(rootUrl, it) }
    }

    private fun parseJsonObject(body: String): JsonObject =
        tryParseJsonObject(body) ?: throw AuthError.NotHermes

    private fun tryParseJsonObject(body: String): JsonObject? {
        if (body.isBlank()) return null
        return try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun parseProviders(body: String): JsonArray? {
        if (body.isBlank()) return null
        val element = try {
            Json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        return when (element) {
            is JsonArray -> element
            is JsonObject -> element["providers"] as? JsonArray
            else -> null
        }
    }

    private fun webSocketScheme(base: String): String =
        if (DashboardUrl.endpoint(base, "/api/ws").scheme == "https") "wss" else "ws"

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_BODY = "".toRequestBody(null)
        private val WS_SCHEME_PREFIX = Regex("^https?://")
        private val SESSION_TOKEN_REGEX = Regex("""__HERMES_SESSION_TOKEN__\s*=\s*["']([^"']*)["']""")

        private const val SET_COOKIE = "Set-Cookie"
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_SERVICE_UNAVAILABLE = 503
        private const val AUTH_TIMEOUT_MS = 30_000L
    }
}

/**
 * Follows redirects, but **only same-origin**. OkHttp's own redirect handling
 * must be disabled on the wrapped client. Cross-origin redirects are returned
 * as-is (not followed); nothing is sent to the other origin.
 */
internal object SameOriginRedirectInterceptor : Interceptor {
    private const val MAX_REDIRECTS = 5

    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        var response = chain.proceed(request)
        var redirects = 0
        // Session cookies set on intermediate (redirect) hops must not be lost:
        // accumulate every hop's Set-Cookie and re-attach them to the final
        // response so callers see cookies from the whole chain.
        val accumulatedCookies = mutableListOf<String>()

        while (response.isRedirect && redirects < MAX_REDIRECTS) {
            val location = response.header("Location") ?: break
            val target = response.request.url.resolve(location) ?: break
            if (!isSameOrigin(response.request.url, target)) break

            val code = response.code
            val originalMethod = request.method
            accumulatedCookies += response.headers("Set-Cookie")
            response.close()

            val builder = request.newBuilder().url(target)
            // 301/302/303 rewrite POST to GET; 307/308 keep method + body.
            if (originalMethod == "POST" && code != 307 && code != 308) {
                builder.get()
            }
            request = builder.build()
            response = chain.proceed(request)
            redirects++
        }

        if (accumulatedCookies.isEmpty()) return response
        val withCookies = response.newBuilder()
        for (cookie in accumulatedCookies) withCookies.addHeader("Set-Cookie", cookie)
        return withCookies.build()
    }

    private fun isSameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port
}
