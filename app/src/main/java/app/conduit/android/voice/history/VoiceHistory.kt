package app.conduit.android.voice.history

import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import app.conduit.android.voice.VoiceMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.IOException

/** A live call's engine as the plugin names it (iOS `VoiceCallEngine`). */
@Serializable
enum class VoiceCallEngine(val wire: String) {
    GeminiLive("gemini-live"),
    QwenLive("qwen-live"),
    GptLive("gpt-live"),
    GrokLive("grok-live"),
    LocalLive("local-live");

    companion object {
        fun of(wire: String?): VoiceCallEngine? = entries.firstOrNull { it.wire == wire }

        /** Null for Classic: its words are already the chat's own turns. */
        fun of(mode: VoiceMode): VoiceCallEngine? = when (mode) {
            VoiceMode.Classic -> null
            VoiceMode.GeminiLive -> GeminiLive
            VoiceMode.QwenLive -> QwenLive
            VoiceMode.GptLive -> GptLive
            VoiceMode.GrokLive -> GrokLive
            VoiceMode.LocalLive -> LocalLive
        }
    }
}

/** One settled turn of a call, numbered from 0 within the call; [at] in epoch seconds. */
@Serializable
data class VoiceTranscriptTurn(val index: Int, val isUser: Boolean, val text: String, val at: Double) {
    fun payload(): JsonObject = buildJsonObject {
        put("index", index)
        put("role", if (isUser) "user" else "assistant")
        put("text", text)
        put("at", at)
    }
}

/** A call to save (iOS `VoiceTranscriptSaveRequest`). */
@Serializable
data class VoiceTranscriptSave(
    val callId: String,
    val engine: VoiceCallEngine,
    val turns: List<VoiceTranscriptTurn>,
    /** The saved call's own row, when this call continues one. */
    val sessionId: String? = null,
    /** The chat the turns are kept with; null makes a row of its own. */
    val chatId: String? = null,
    /** The ring a call from Hermes came in on: the chat is then told what the user said. */
    val ringId: String? = null,
    val title: String? = null,
)

/** Where the host kept a call: in a row of its own, or with a chat. */
data class VoiceSaveResult(val sessionId: String?, val chatId: String?)

/** A call the host keeps with a chat; times in epoch seconds. */
data class VoiceHostChatCall(val callId: String, val chatId: String, val startedAt: Double, val endedAt: Double)

/** The profile's saved call rows and the calls kept with its chats. */
data class VoiceTags(
    /** The rows that are saved calls, not the chats Classic made or voice jobs. */
    val callRows: Set<String>,
    val chatCalls: List<VoiceHostChatCall>,
    /** Every id a compressed chat has had, under its newest. */
    val chatChains: Map<String, List<String>>,
)

/** A kept call's transcript, as its card in the chat opens it. */
data class VoiceChatCall(val callId: String, val engine: VoiceCallEngine?, val turns: List<VoiceResumeTurn>)

sealed class VoiceHistoryException(message: String) : IOException(message) {
    /** The plugin is missing or predates the voice routes, or Hermes has no store it can write. */
    class CannotSave : VoiceHistoryException("voice transcripts unsupported")

    /** The row or chat was deleted or compacted. */
    class RowUnavailable : VoiceHistoryException("voice row unavailable")

    /** The row is being compacted right now. */
    class Busy : VoiceHistoryException("voice row busy")
    class Malformed : VoiceHistoryException("malformed voice answer")
}

/** The conduit_push plugin's voice routes (iOS `VoiceHistoryClient`, `Conduit/Voice/VoiceHistory.swift`). */
class VoiceHistoryApi(private val request: DashboardRequest) {

    /**
     * Saves the turns in order, in parts the plugin takes: the first makes
     * the row (or the chat's call) and the rest append to it. Retried, the
     * plugin skips the turns it has. Null when [goesOn] stopped it before the
     * last part: the call isn't saved yet.
     */
    suspend fun save(save: VoiceTranscriptSave, profile: String, goesOn: () -> Boolean = { true }): VoiceSaveResult? {
        var part = save
        var result = VoiceSaveResult(save.sessionId, null)
        for (turns in parts(save.turns)) {
            if (!goesOn()) return null
            result = saveOnce(part.copy(turns = turns), profile)
            result.sessionId?.let { part = part.copy(sessionId = it, title = null) }
        }
        return result
    }

    private suspend fun saveOnce(save: VoiceTranscriptSave, profile: String): VoiceSaveResult {
        val body = buildJsonObject {
            put("call_id", save.callId)
            put("engine", save.engine.wire)
            put("turns", JsonArray(save.turns.map { it.payload() }))
            if (save.sessionId != null) {
                put("session_id", save.sessionId)
            } else if (save.chatId != null) {
                put("chat_id", save.chatId)
                save.ringId?.let { put("ring_id", it) }
            }
            save.title?.takeIf { it.isNotEmpty() }?.let { put("title", it) }
        }
        val answer = send("POST", SESSIONS_PATH, profile, body = body)
        if (answer["written"].int() == null) throw VoiceHistoryException.Malformed()
        val row = answer["session_id"].text()
        return VoiceSaveResult(sessionId = row, chatId = if (row == null) answer["chat_id"].text() else null)
    }

    suspend fun tags(profile: String): VoiceTags {
        val answer = send("GET", TAGS_PATH, profile)
        val tags = answer["tags"] as? JsonObject ?: throw VoiceHistoryException.Malformed()
        return VoiceTags(
            callRows = tags.filterValues { (it as? JsonObject)?.get("kind").text() == "call" }.keys,
            chatCalls = (answer["chat_calls"] as? JsonArray).orEmpty().mapNotNull(::hostChatCall),
            chatChains = (answer["chat_chains"] as? JsonObject).orEmpty().mapValues { (_, ids) ->
                (ids as? JsonArray).orEmpty().mapNotNull { it.text() }
            },
        )
    }

    /** One call kept with a chat; null when the host no longer has it. */
    suspend fun chatCall(chatId: String, callId: String, profile: String): VoiceChatCall? {
        val answer = send("GET", CHAT_CALLS_PATH, profile, listOf("chat_id" to chatId, "call_id" to callId))
        val calls = answer["calls"] as? JsonArray ?: throw VoiceHistoryException.Malformed()
        val call = calls.firstNotNullOfOrNull { raw ->
            (raw as? JsonObject)?.takeIf { it["call_id"].text() == callId }
        } ?: return null
        val turns = (call["turns"] as? JsonArray).orEmpty().mapNotNull { raw ->
            val turn = raw as? JsonObject ?: return@mapNotNull null
            val text = turn["text"].text()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            when (turn["role"].text()) {
                "user" -> VoiceResumeTurn(isUser = true, text = text)
                "assistant" -> VoiceResumeTurn(isUser = false, text = text)
                else -> null
            }
        }
        return VoiceChatCall(callId, VoiceCallEngine.of(call["engine"].text()), turns).takeIf { turns.isNotEmpty() }
    }

    /** The stored summary of a saved call's older turns; null when there is none yet. */
    suspend fun summary(sessionId: String, profile: String): VoiceResumeSummary? {
        val answer = send("GET", SUMMARY_PATH, profile, listOf("session_id" to sessionId))
        if ((answer["available"] as? JsonPrimitive)?.booleanOrNull != true) return null
        val text = answer["text"].text() ?: return null
        val covers = answer["covers"].int()?.takeIf { it > 0 } ?: return null
        return VoiceResumeSummary(text, covers)
    }

    suspend fun storeSummary(summary: VoiceResumeSummary, sessionId: String, profile: String) {
        val body = buildJsonObject {
            put("session_id", sessionId)
            put("text", summary.text)
            put("covers", summary.covers)
        }
        send("POST", SUMMARY_PATH, profile, body = body)
    }

    private suspend fun send(
        method: String,
        path: String,
        profile: String,
        query: List<Pair<String, String>> = emptyList(),
        body: JsonObject? = null,
    ): JsonObject {
        val answer = try {
            request.request(method, path, profile, query, body)
        } catch (e: DashboardHttpException) {
            throw when (e.status) {
                404, 405, 501 -> VoiceHistoryException.CannotSave()
                409 -> VoiceHistoryException.Busy()
                422 -> VoiceHistoryException.RowUnavailable()
                else -> e
            }
        }
        if ((answer["ok"] as? JsonPrimitive)?.booleanOrNull != true) throw VoiceHistoryException.Malformed()
        return answer
    }

    companion object {
        private const val ROOT = "/api/plugins/conduit_push/voice"
        const val SESSIONS_PATH = "$ROOT/sessions"
        const val TAGS_PATH = "$ROOT/tags"
        const val SUMMARY_PATH = "$ROOT/summary"
        const val CHAT_CALLS_PATH = "$ROOT/chat-calls"

        /** What one save may carry (dashboard/api/voice_calls.py VOICE_MAX_TURNS, VOICE_MAX_BODY_BYTES at 1 MiB). */
        const val MAX_TURNS_PER_SAVE = 500
        const val MAX_BYTES_PER_SAVE = 900_000

        /** [turns] in order, in runs the plugin takes; one empty run when there are none. */
        internal fun parts(
            turns: List<VoiceTranscriptTurn>,
            maxTurns: Int = MAX_TURNS_PER_SAVE,
            maxBytes: Int = MAX_BYTES_PER_SAVE,
        ): List<List<VoiceTranscriptTurn>> {
            val parts = mutableListOf<List<VoiceTranscriptTurn>>()
            var current = mutableListOf<VoiceTranscriptTurn>()
            var bytes = 0
            for (turn in turns) {
                val size = turn.payload().toString().toByteArray().size + 1
                if (current.isNotEmpty() && (current.size >= maxTurns || bytes + size > maxBytes)) {
                    parts += current
                    current = mutableListOf()
                    bytes = 0
                }
                current += turn
                bytes += size
            }
            parts += current
            return parts
        }

        private fun hostChatCall(raw: JsonElement): VoiceHostChatCall? {
            val call = raw as? JsonObject ?: return null
            val started = (call["started_at"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val ended = (call["ended_at"] as? JsonPrimitive)?.doubleOrNull ?: started
            return VoiceHostChatCall(
                callId = call["call_id"].text() ?: return null,
                chatId = call["chat_id"].text() ?: return null,
                startedAt = started,
                endedAt = maxOf(started, ended),
            )
        }

        private fun JsonElement?.text(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }

        private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
    }
}
