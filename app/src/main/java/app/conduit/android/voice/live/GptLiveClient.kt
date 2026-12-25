package app.conduit.android.voice.live

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.push.DashboardRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Whether the Hermes host can start a GPT-Live call on the path asked about (iOS `GPTLiveAvailability`). */
sealed class GptLiveAvailability {
    data class Available(val model: String, val voice: String?) : GptLiveAvailability()

    /** Reachable, but the host can't serve GPT-Live; [reason] is its own explanation. */
    data class Unavailable(val reason: String?) : GptLiveAvailability()

    /** The conduit_push plugin (or its GPT-Live routes) isn't installed. */
    data object PluginMissing : GptLiveAvailability()

    val userFacingReason: String?
        get() = when (this) {
            is Available -> null
            is Unavailable ->
                if (reason.isNullOrEmpty()) tr("GPT-Live is not available on this Hermes server.")
                else trf("GPT-Live is not available on this Hermes server: %s", reason)
            PluginMissing -> tr("Install or update the Hermes notifier plugin on your Hermes server.")
        }
}

/** The host's answer to the phone's WebRTC offer (iOS `GPTLiveSessionAnswer`). */
class GptLiveSessionAnswer(
    val sdp: String,
    /** The path the host confirmed it billed. */
    val billing: GptLiveBilling,
    val dialect: GptLiveProtocol.Dialect,
    /** The voice the host started the call with; null from a host that doesn't say. */
    val voice: String?,
    /** The host put the briefing in the session. Otherwise it goes as an append once the call starts. */
    val briefingApplied: Boolean,
    /** What of the briefing didn't fit in the session, to append once the call starts. */
    val briefingRest: String?,
    /** The profile's own voice instructions, to append with a briefing the session didn't take. */
    val voiceInstructions: String?,
)

/** A GPT-Live call couldn't start. [isTerminal]: trying again at once would only be refused again. */
class GptLiveException(message: String, val isTerminal: Boolean = false) : Exception(message)

/**
 * GPT-Live starts on the Hermes host, never the phone (iOS `GPTLiveClient`): the `conduit_push` dashboard plugin
 * holds the ChatGPT sign-in or the API key and exchanges the phone's WebRTC offer for GPT-Live's answer. Every
 * request names who pays, and an answer that names anyone else is refused before any audio flows.
 */
class GptLiveClient(
    /** Must allow [SESSION_TIMEOUT_MS] for [SESSION_PATH]. */
    private val request: DashboardRequest,
    private val profile: () -> String,
) {
    suspend fun availability(billing: GptLiveBilling): GptLiveAvailability {
        val response = try {
            request.request("GET", STATUS_PATH, profile(), emptyList(), null)
        } catch (e: DashboardHttpException) {
            return unavailable(e) ?: throw e
        }
        return availability(response, billing)
    }

    /** [history] seeds the conversation, and [voice] overrides the host's configured one. */
    suspend fun createSession(
        offer: String,
        billing: GptLiveBilling,
        history: List<JsonObject>,
        voice: String?,
        briefing: String,
    ): GptLiveSessionAnswer {
        val body = buildJsonObject {
            put("sdp", offer)
            put("billing", billing.key)
            put("briefing", briefing)
            if (history.isNotEmpty()) put("history", JsonArray(history))
            if (!voice.isNullOrEmpty()) put("voice", voice)
        }
        val response = try {
            request.request("POST", SESSION_PATH, profile(), emptyList(), body)
        } catch (e: DashboardHttpException) {
            unavailable(e)?.let { throw GptLiveException(it.userFacingReason.orEmpty(), isTerminal = true) }
            // The host's own words already name the problem and say that nothing else was billed.
            val isTerminal = e.status == 401 || e.status == 403 || isTerminal(e.detail)
            if (e.status == 0 || (e.detail.isBlank() && !isTerminal)) throw e
            throw GptLiveException(e.detail.ifBlank { dashboardErrorMessage(e) }, isTerminal)
        }
        return answer(response, billing)
    }

    private fun unavailable(e: DashboardHttpException): GptLiveAvailability? =
        GeminiLiveTokenClient.pluginOffReason(e)?.let(GptLiveAvailability::Unavailable)
            ?: GptLiveAvailability.PluginMissing.takeIf { GeminiLiveTokenClient.isMissingRoute(e) }

    companion object {
        const val STATUS_PATH = "/api/plugins/conduit_push/gpt-live/status"
        const val SESSION_PATH = "/api/plugins/conduit_push/gpt-live/session"
        const val STATUS_TIMEOUT_MS = 12_000L

        /** The host gives OpenAI 30 s and itself 32 s; a little more lets its own timeout message through. */
        const val SESSION_TIMEOUT_MS = 40_000L

        /** ChatGPT's voices and how each sounds. One the account doesn't have keeps the call from starting. */
        val voices: List<Pair<String, String>>
            get() = listOf(
                "arbor" to tr("Easy-going"),
                "breeze" to tr("Animated"),
                "cove" to tr("Composed"),
                "ember" to tr("Confident"),
                "juniper" to tr("Upbeat"),
                "maple" to tr("Cheerful"),
                "sol" to tr("Savvy"),
                "spruce" to tr("Calm"),
                "vale" to tr("Bright"),
                "haetsal" to tr("Korean"),
                "hanul" to tr("Korean"),
            )

        /** The public API's voices, for an API-key call. */
        val apiVoices = listOf(
            "marin", "cedar", "quartz", "ripple", "vesper", "willow", "stone", "gleam", "meridian", "bossa", "tempo",
            "beacon", "delta", "cinder", "nuri", "juni", "flitz", "brise", "sillage", "nira", "harema", "shida", "noeul",
        )

        fun voiceName(voice: String): String = voice.replaceFirstChar { it.uppercase() }

        fun availability(response: JsonObject, billing: GptLiveBilling): GptLiveAvailability {
            val reason = response.str("reason") ?: response.str("detail") ?: response.str("error")
            if (response.bool("ok") != true) return GptLiveAvailability.Unavailable(reason)
            val path = if (billing == GptLiveBilling.Api) {
                response["api"] as? JsonObject ?: return GptLiveAvailability.Unavailable(
                    tr("GPT-Live on an API key needs the Hermes notifier plugin 0.22 or newer."),
                )
            } else {
                response
            }
            if (path.bool("available") != true || path.str("auth") != billing.key) {
                return GptLiveAvailability.Unavailable(if (billing == GptLiveBilling.Api) path.str("reason") else reason)
            }
            return GptLiveAvailability.Available(path.text("model") ?: "gpt-live", path.text("voice"))
        }

        fun answer(response: JsonObject, billing: GptLiveBilling): GptLiveSessionAnswer {
            if (response.bool("ok") != true) {
                val detail = response.text("detail") ?: response.text("reason") ?: response.text("error")
                throw GptLiveException(detail ?: invalidAnswer(), isTerminal = detail != null && isTerminal(detail))
            }
            if (response.str("auth") != billing.key) {
                throw GptLiveException(
                    when (billing) {
                        GptLiveBilling.Subscription ->
                            tr("Hermes did not start GPT-Live on the ChatGPT subscription, so Conduit did not connect.")
                        GptLiveBilling.Api ->
                            tr("Hermes did not start GPT-Live on the API key, so Conduit did not connect. Update the Hermes notifier plugin.")
                    },
                    isTerminal = true,
                )
            }
            val transport = response["transport"] as? JsonObject
            val sdp = transport?.str("sdp")
            if (transport?.str("type") != "webrtc" || sdp == null || !sdp.startsWith("v=0")) throw GptLiveException(invalidAnswer())
            val ga = response.str("events") == "ga"
            // Codex's GA endpoint replaces the instructions a request carried with its own, whatever the host says.
            val applied = response.bool("briefing_applied") == true && !(ga && billing == GptLiveBilling.Subscription)
            return GptLiveSessionAnswer(
                sdp = sdp,
                billing = billing,
                dialect = if (ga || billing == GptLiveBilling.Api) GptLiveProtocol.Dialect.Ga else GptLiveProtocol.Dialect.Frameless,
                voice = response.text("voice"),
                briefingApplied = applied,
                briefingRest = if (applied) response.text("briefing_rest") else null,
                voiceInstructions = if (applied) null else response.text("voice_instructions"),
            )
        }

        private fun invalidAnswer() = tr("Hermes returned an invalid GPT-Live answer.")

        /** The host's words for a refusal that a retry won't change: the sign-in, or the day's calls used up. */
        private fun isTerminal(detail: String): Boolean {
            val lower = detail.lowercase()
            return listOf("http 401", "http 403", "daily limit", "daily cap", "quota exceeded").any { it in lower }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        private fun JsonObject.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }
        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    }
}
