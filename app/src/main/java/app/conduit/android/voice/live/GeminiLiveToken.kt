package app.conduit.android.voice.live

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** How a direct live WebSocket authenticates on its HTTP upgrade. */
enum class GeminiLiveAuthMode {
    /** Appends `?access_token=<token>` to the WebSocket URL (AI Studio ephemeral token). */
    AccessTokenQuery,
    /** Sends `Authorization: Bearer <token>` on the WebSocket upgrade header (Qwen, OAuth / Vertex / AI Ultra). */
    BearerHeader,
    /** Appends `?key=<token>` to the WebSocket URL when explicitly requested by the host. */
    ApiKeyQuery,
}

/**
 * Gemini Live credentials come from the Hermes host, never the phone: the
 * `conduit_push` dashboard plugin keeps the Gemini key (or future OAuth/provider
 * auth) and mints a single-use token per WebSocket (iOS `GeminiLiveTokenClient`,
 * `Conduit/Voice/GeminiLive/GeminiLiveTokenClient.swift`, and
 * `Shared/GeminiLive/GeminiLiveToken.swift`).
 */
sealed class GeminiLiveAvailability {
    data class Available(
        val model: String,
        val auth: String? = null,
        val voice: String? = null,
    ) : GeminiLiveAvailability()
    /** Reachable, but the host can't serve Gemini Live; [reason] is its own explanation. */
    data class Unavailable(val reason: String?) : GeminiLiveAvailability()
    /** The conduit_push plugin (or its Gemini Live routes) isn't installed. */
    data object PluginMissing : GeminiLiveAvailability()

    val isAvailable: Boolean get() = this is Available

    /** What Voice settings and the call screen show: never a silent fallback. */
    val userFacingReason: String?
        get() = userFacingReason(DirectLiveProvider.Gemini)

    fun userFacingReason(provider: DirectLiveProvider): String? = when (this) {
        is Available -> null
        PluginMissing -> tr("Install or update the Hermes notifier plugin on your Hermes server.")
        is Unavailable -> when {
            provider == DirectLiveProvider.Qwen && reason == "no_api_key" -> tr("Add a DashScope API key on your Hermes server.")
            provider == DirectLiveProvider.Gemini && reason == "no_api_key" -> tr("Add a Gemini API key on your Hermes server.")
            !reason.isNullOrEmpty() -> when (provider) {
                DirectLiveProvider.Qwen -> trf("Qwen Live is not available on this Hermes server: %s", reason)
                DirectLiveProvider.Grok -> trf("Grok Live is not available on this Hermes server: %s", reason)
                DirectLiveProvider.Gemini -> trf("Gemini Live is not available on this Hermes server: %s", reason)
            }
            else -> notAvailable(provider)
        }
    }

    companion object {
        val NOT_AVAILABLE: String get() = notAvailable(DirectLiveProvider.Gemini)

        /** The provider's plain "not available" line, for a start with no more specific reason. */
        fun notAvailable(provider: DirectLiveProvider): String = when (provider) {
            DirectLiveProvider.Qwen -> tr("Qwen Live is not available on this Hermes server.")
            DirectLiveProvider.Grok -> tr("Grok Live is not available on this Hermes server.")
            DirectLiveProvider.Gemini -> tr("Gemini Live is not available on this Hermes server.")
        }
    }
}

class GeminiLiveToken(
    val token: String,
    val model: String,
    val webSocketUrl: String,
    val voice: String?,
    val provider: DirectLiveProvider = DirectLiveProvider.Gemini,
    val authMode: GeminiLiveAuthMode = if (provider == DirectLiveProvider.Qwen) GeminiLiveAuthMode.BearerHeader else GeminiLiveAuthMode.AccessTokenQuery,
    val auth: String? = null,
    val headers: Map<String, String> = emptyMap(),
) {
    val isQwen: Boolean get() = provider == DirectLiveProvider.Qwen

    /** Whether this call's model sees photos: a Bailian Token Plan's qwen-audio takes voice only. */
    val takesPhotos: Boolean get() = provider.takesPhotos && !webSocketUrl.startsWith("wss://token-plan.", ignoreCase = true)

    /**
     * The URL to open: for header-authenticated tokens (Qwen, OAuth / Vertex / AI Ultra bearer),
     * the credential stays out of the URL; for query-authenticated tokens, it is appended unless
     * the plugin already placed `access_token=` or `key=` on the URL.
     */
    val connectUrl: String
        get() = when {
            isQwen || authMode == GeminiLiveAuthMode.BearerHeader -> webSocketUrl
            "access_token=" in webSocketUrl || "key=" in webSocketUrl -> webSocketUrl
            authMode == GeminiLiveAuthMode.ApiKeyQuery ->
                webSocketUrl + (if ('?' in webSocketUrl) "&" else "?") + "key=" + java.net.URLEncoder.encode(token, "UTF-8")
            else ->
                webSocketUrl + (if ('?' in webSocketUrl) "&" else "?") + "access_token=" + java.net.URLEncoder.encode(token, "UTF-8")
        }

    /**
     * Upgrade headers to send on a `wss://` WebSocket handshake: `Authorization: Bearer` for
     * header-authenticated tokens plus any safe host-supplied headers (e.g. `x-goog-user-project`).
     * Never emitted over cleartext `ws://`.
     */
    val upgradeHeaders: Map<String, String>
        get() {
            if (!webSocketUrl.lowercase().startsWith("wss://")) return emptyMap()
            val out = linkedMapOf<String, String>()
            val usesBearer = (isQwen || authMode == GeminiLiveAuthMode.BearerHeader) && token.isNotEmpty()
            headers.forEach { (name, value) ->
                if (!usesBearer || !name.equals("Authorization", ignoreCase = true)) {
                    out[name] = value
                }
            }
            if (usesBearer) out["Authorization"] = "Bearer $token"
            return out
        }

    override fun toString(): String =
        "GeminiLiveToken(provider=$provider, model=$model, authMode=$authMode, auth=$auth, voice=$voice, token=<redacted>)"
}

class GeminiLiveTokenException(message: String) : Exception(message)

class GeminiLiveTokenClient(
    private val request: DashboardRequest,
    /** Which host routes to use: the plugin serves Gemini and Qwen Live from sibling prefixes. */
    val provider: DirectLiveProvider = DirectLiveProvider.Gemini,
    private val profile: () -> String,
) {
    private val statusPath get() = if (provider == DirectLiveProvider.Gemini) STATUS_PATH else provider.routePrefix + "/status"
    private val tokenPath get() = if (provider == DirectLiveProvider.Gemini) TOKEN_PATH else provider.routePrefix + "/token"

    suspend fun availability(): GeminiLiveAvailability {
        val response = try {
            call("GET", statusPath, null, DEFAULT_TIMEOUT_MS)
        } catch (e: DashboardHttpException) {
            pluginOffReason(e)?.let { return GeminiLiveAvailability.Unavailable(it) }
            if (isMissingRoute(e)) return GeminiLiveAvailability.PluginMissing
            throw e
        }
        return availability(response, provider)
    }

    /** A fresh single-use token: once per WebSocket, resumptions included. */
    suspend fun freshToken(): GeminiLiveToken {
        if (provider == DirectLiveProvider.Grok) return grokSession()
        val response = try {
            call("POST", tokenPath, JsonObject(emptyMap()), TOKEN_TIMEOUT_MS)
        } catch (e: DashboardHttpException) {
            pluginOffReason(e)?.let {
                throw GeminiLiveTokenException(GeminiLiveAvailability.Unavailable(it).userFacingReason(provider) ?: GeminiLiveAvailability.notAvailable(provider))
            }
            if (isMissingRoute(e)) throw GeminiLiveTokenException(GeminiLiveAvailability.PluginMissing.userFacingReason(provider)!!)
            throw e
        }
        return token(response, provider)
    }

    /**
     * Grok has no token: the Hermes host holds xAI's sign-in and relays the socket, which the session opens
     * with a dashboard ticket. This asks the host once more whether it can serve a call, and carries the
     * model and voice it names.
     */
    private suspend fun grokSession(): GeminiLiveToken {
        val response = try {
            call("GET", statusPath, null, GROK_STATUS_TIMEOUT_MS)
        } catch (e: DashboardHttpException) {
            pluginOffReason(e)?.let {
                throw GeminiLiveTokenException(GeminiLiveAvailability.Unavailable(it).userFacingReason(provider) ?: GeminiLiveAvailability.notAvailable(provider))
            }
            if (isMissingRoute(e)) throw GeminiLiveTokenException(GeminiLiveAvailability.PluginMissing.userFacingReason(provider)!!)
            throw e
        }
        val availability = availability(response, provider)
        if (availability !is GeminiLiveAvailability.Available) {
            throw GeminiLiveTokenException(availability.userFacingReason(provider) ?: GeminiLiveAvailability.notAvailable(provider))
        }
        return GeminiLiveToken(
            token = "",
            model = availability.model,
            webSocketUrl = "",
            voice = availability.voice,
            provider = provider,
            auth = availability.auth,
        )
    }

    /** The profile's SOUL.md persona for a new call; null when it has none or the plugin predates the route. */
    suspend fun personality(profile: String = this.profile()): String? = try {
        personality(call("GET", PERSONALITY_PATH, null, DEFAULT_TIMEOUT_MS, profile))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun call(method: String, path: String, body: JsonObject?, timeoutMs: Long, profile: String = this.profile()): JsonObject =
        withTimeout(timeoutMs) { request.request(method, path, profile, emptyList(), body) }

    companion object {
        const val STATUS_PATH = "/api/plugins/conduit_push/gemini-live/status"
        const val TOKEN_PATH = "/api/plugins/conduit_push/gemini-live/token"
        const val PERSONALITY_PATH = "/api/plugins/conduit_push/personality"
        const val DEFAULT_TIMEOUT_MS = 12_000L
        /** Past the host's 15 s timeout to Google when it mints a token. */
        const val TOKEN_TIMEOUT_MS = 20_000L
        const val GROK_STATUS_TIMEOUT_MS = 30_000L
        /** The most persona a call's instructions carry. */
        const val PERSONALITY_LIMIT = 8000

        private val BEARER_AUTH_VALUES = setOf(
            "bearer", "oauth", "oauth2", "ai_ultra", "subscription", "vertex", "google_oauth",
        )
        private val API_KEY_QUERY_VALUES = setOf("key", "api_key_query")
        private val HEADER_NAME_PATTERN = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$")
        private val RESERVED_UPGRADE_HEADERS = setOf(
            "host", "upgrade", "connection", "origin", "cookie", "content-length", "transfer-encoding",
        )

        fun isMissingRoute(e: DashboardHttpException): Boolean = e.status == 404 || e.status == 410

        /**
         * A 404 whose detail explains that this profile turned the plugin off is not a missing
         * plugin (iOS `DashboardTicketBridgeError.pluginOffDetail`).
         */
        fun pluginOffReason(e: DashboardHttpException): String? {
            if (e.status != 404) return null
            val detail = e.detail.trim()
            if (detail.isEmpty()) return null
            val lower = detail.lowercase()
            return if ("disabled" in lower || "turned off" in lower) detail else null
        }

        fun availability(response: JsonObject, provider: DirectLiveProvider = DirectLiveProvider.Gemini): GeminiLiveAvailability {
            val reason = response.str("reason") ?: response.str("detail") ?: response.str("error")
            if (response.bool("ok") != true || response.bool("available") != true) return GeminiLiveAvailability.Unavailable(reason)
            val fallback = when (provider) {
                DirectLiveProvider.Qwen -> QWEN_MODEL
                DirectLiveProvider.Grok -> GrokLiveAdapter.DEFAULT_MODEL
                DirectLiveProvider.Gemini -> GeminiLiveProtocol.MODEL
            }
            return GeminiLiveAvailability.Available(
                model = response.str("model")?.takeIf { it.isNotEmpty() } ?: fallback,
                auth = response.str("auth")?.takeIf { it.isNotEmpty() },
                voice = response.str("voice")?.takeIf { it.isNotEmpty() },
            )
        }

        /** Used only when the host's Qwen status names no model. */
        const val QWEN_MODEL = "qwen3.8-omni-flash-realtime"

        fun token(response: JsonObject, provider: DirectLiveProvider = DirectLiveProvider.Gemini): GeminiLiveToken {
            val invalid = if (provider == DirectLiveProvider.Qwen) tr("Hermes returned an invalid Qwen Live token.") else tr("Hermes returned an invalid Gemini Live token.")
            if (response.bool("ok") != true) {
                val reason = response.str("reason") ?: response.str("error")
                throw GeminiLiveTokenException(GeminiLiveAvailability.Unavailable(reason).userFacingReason(provider) ?: GeminiLiveAvailability.notAvailable(provider))
            }
            val token = response.str("token")?.takeIf { it.isNotEmpty() }
            val url = response.str("websocket_url")
            if (token == null || url == null || !url.lowercase().startsWith("wss://")) throw GeminiLiveTokenException(invalid)
            val fallback = if (provider == DirectLiveProvider.Qwen) QWEN_MODEL else GeminiLiveProtocol.MODEL
            val model = response.str("model")?.takeIf { it.isNotEmpty() } ?: fallback
            // A host that answered with the other provider's credential is refused, not dialled.
            val isQwenModel = model.removePrefix("models/").startsWith(QwenLiveAdapter.MODEL_PREFIX)
            if (isQwenModel != (provider == DirectLiveProvider.Qwen)) throw GeminiLiveTokenException(invalid)
            val named = response.str("provider")
            if (named != null && named != provider.key) throw GeminiLiveTokenException(invalid)
            if (provider == DirectLiveProvider.Qwen && !QwenLiveAdapter.isValidCredential(url, token)) throw GeminiLiveTokenException(invalid)
            val auth = response.str("auth")?.takeIf { it.isNotEmpty() }
            val authMode = inferAuthMode(response, provider, token)
            val headers = parseSafeHeaders(response["headers"] as? JsonObject)
            return GeminiLiveToken(
                token = token,
                model = model,
                webSocketUrl = url,
                voice = response.str("voice"),
                provider = provider,
                authMode = authMode,
                auth = auth,
                headers = headers,
            )
        }

        private fun inferAuthMode(
            response: JsonObject,
            provider: DirectLiveProvider,
            token: String,
        ): GeminiLiveAuthMode {
            if (provider == DirectLiveProvider.Qwen) return GeminiLiveAuthMode.BearerHeader
            if (response.bool("use_bearer_header") == true) return GeminiLiveAuthMode.BearerHeader
            val authType = response.str("auth_type")?.trim()?.lowercase()
            val tokenType = response.str("token_type")?.trim()?.lowercase()
            val auth = response.str("auth")?.trim()?.lowercase()
            if (authType in BEARER_AUTH_VALUES || tokenType in BEARER_AUTH_VALUES || auth in BEARER_AUTH_VALUES) {
                return GeminiLiveAuthMode.BearerHeader
            }
            if (authType in API_KEY_QUERY_VALUES) return GeminiLiveAuthMode.ApiKeyQuery
            // Standard Google OAuth 2.0 access tokens (`ya29.*`) authenticate in the upgrade header,
            // never as an AI Studio ephemeral `access_token` query parameter.
            if (token.startsWith("ya29.")) return GeminiLiveAuthMode.BearerHeader
            return GeminiLiveAuthMode.AccessTokenQuery
        }

        private fun parseSafeHeaders(raw: JsonObject?): Map<String, String> {
            if (raw == null || raw.isEmpty()) return emptyMap()
            val out = linkedMapOf<String, String>()
            for ((rawName, element) in raw) {
                val name = rawName.trim()
                val lower = name.lowercase()
                if (name.isEmpty() || !HEADER_NAME_PATTERN.matches(name)) continue
                if (lower in RESERVED_UPGRADE_HEADERS || lower.startsWith("sec-websocket-")) continue
                val value = (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim() ?: continue
                if (value.isEmpty() || '\r' in value || '\n' in value) continue
                out[name] = value
            }
            return out
        }

        fun personality(response: JsonObject): String? {
            if (response.bool("ok") != true || response.bool("available") != true) return null
            val text = (response.str("text") ?: "").trim().take(PERSONALITY_LIMIT)
            return text.ifEmpty { null }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    }
}
