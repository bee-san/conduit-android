package app.conduit.android.voice.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Who pays for a GPT-Live call. The keys are the host's `billing` request field and its answer's `auth`. */
enum class GptLiveBilling(val key: String) {
    /** The ChatGPT subscription the Hermes host is signed in to. */
    Subscription("subscription"),

    /** The Hermes host's OpenAI API key, billed per minute. */
    Api("api");

    companion object {
        fun of(key: String?): GptLiveBilling = entries.firstOrNull { it.key == key } ?: Subscription
    }
}

/**
 * GPT-Live's events on the WebRTC `oai-events` data channel (iOS `GPTLiveProtocol`,
 * `Conduit/Voice/GPTLive/GPTLiveProtocol.swift`). The audio travels as WebRTC tracks, not as events.
 *
 * A call speaks one of two event sets ([Dialect]). No event shares a name between them, so one decoder
 * reads both.
 */
object GptLiveProtocol {
    const val DATA_CHANNEL = "oai-events"

    /** The most UTF-8 bytes one append may carry. */
    const val APPEND_MAX_BYTES = 500

    /** Leads each piece of a briefing sent as frameless commentary, which the model may otherwise answer out loud. */
    const val BRIEFING_CHUNK_PREFIX = "[Background instructions only. Don't respond.] "

    enum class Dialect {
        /** Codex's earlier events: a delegation carries text, and the server sends `turn.done`. */
        Frameless,

        /**
         * The GA Live events: an API-key call, or a ChatGPT-plan call the host started on Codex's GA endpoint.
         * A delegation carries no text, and there is no `turn.done` ([TurnAssembler] makes it).
         */
        Ga,
    }

    sealed class ServerEvent {
        data class SessionStarted(val id: String?) : ServerEvent()
        data object SpeechStarted : ServerEvent()

        /** A piece of what the user said. Pieces carry their own spaces and may split a word. */
        data class InputTranscript(val text: String) : ServerEvent()

        /** A piece of what the model is saying. */
        data class OutputTranscript(val text: String) : ServerEvent()

        /** A finished turn with its whole transcript. */
        data class TurnDone(val isUser: Boolean, val transcript: String) : ServerEvent()

        /** The model handed work to the client. [text] is often empty: the request is then in the transcript. */
        data class Delegation(val id: String, val text: String) : ServerEvent()
        data class Error(val code: String?, val message: String) : ServerEvent()
        data class SessionClosed(val reason: String?) : ServerEvent()
    }

    /** One data-channel message, or null for anything Conduit doesn't use or can't parse. */
    fun decode(text: String): ServerEvent? {
        val message = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        return when (message.str("type")) {
            "session.started", "session.updated" -> ServerEvent.SessionStarted(message.obj("session")?.str("id"))
            "input_audio_buffer.speech_started" -> ServerEvent.SpeechStarted
            "input_transcript.added" -> message.obj("item")?.str("text")?.let(ServerEvent::InputTranscript)
            "output_transcript.added" -> message.obj("item")?.str("text")?.let(ServerEvent::OutputTranscript)
            "session.input_transcript.delta" -> message.str("delta")?.let(ServerEvent::InputTranscript)
            "session.output_transcript.delta" -> message.str("delta")?.let(ServerEvent::OutputTranscript)
            "session.delegation.created" -> message.obj("delegation")
                ?.takeIf { (it.str("target") ?: "client") == "client" }
                ?.str("id")?.takeIf { it.isNotEmpty() }
                ?.let { ServerEvent.Delegation(it, "") }
            "turn.done" -> {
                val turn = message.obj("turn")
                val transcript = turn?.str("transcript") ?: return null
                when (turn.str("role")) {
                    "user" -> ServerEvent.TurnDone(isUser = true, transcript)
                    "assistant" -> ServerEvent.TurnDone(isUser = false, transcript)
                    else -> null
                }
            }
            "delegation.created" -> {
                val item = message.obj("item")?.takeIf { it.str("type") == "delegation" && it.str("target") == "client" }
                val id = item?.str("id")?.takeIf { it.isNotEmpty() } ?: return null
                val words = (item["content"] as? JsonArray).orEmpty()
                    .mapNotNull { it as? JsonObject }
                    .filter { it.str("type") == "input_text" }
                    .mapNotNull { it.str("text") }
                    .joinToString("")
                ServerEvent.Delegation(id, words)
            }
            "error" -> {
                val error = message.obj("error")
                ServerEvent.Error(error?.str("code"), error?.str("message") ?: message.str("message") ?: "")
            }
            "session.closed" -> ServerEvent.SessionClosed(message.str("reason"))
            else -> null
        }
    }

    enum class Channel {
        /** Said aloud, in the model's own words. */
        Speakable,

        /** Quiet context the model may use. */
        Commentary,

        /** Added to the model's instructions (the briefing). The frameless events only have commentary for it. */
        Instructions,
    }

    /**
     * [text] as the appends that carry it, one per [APPEND_MAX_BYTES] piece. With a [delegationId] they answer that
     * delegation, without one they add to the session. Instructions always add to the session.
     */
    fun appendMessages(text: String, channel: Channel, delegationId: String?, dialect: Dialect): List<JsonObject> {
        if (dialect == Dialect.Ga) {
            return chunks(text).map { chunk ->
                buildJsonObject {
                    if (channel == Channel.Instructions) {
                        put("type", "session.instructions.append")
                        put("content", chunk)
                    } else {
                        put("type", if (channel == Channel.Speakable) "session.commentary.append" else "session.thinking.append")
                        put("content", chunk)
                        put("delegation_id", delegationId?.let(::JsonPrimitive) ?: JsonNull)
                    }
                }
            }
        }
        val delegation = delegationId.takeIf { channel != Channel.Instructions }
        val prefix = if (channel == Channel.Instructions) BRIEFING_CHUNK_PREFIX else ""
        return chunks(text, APPEND_MAX_BYTES - prefix.length).map { chunk ->
            buildJsonObject {
                put("type", if (delegation == null) "session.context.append" else "delegation.context.append")
                put("channel", if (channel == Channel.Speakable) "speakable" else "commentary")
                putJsonArray("content") {
                    addJsonObject { put("type", "input_text"); put("text", prefix + chunk) }
                }
                if (delegation != null) put("delegation_item_id", delegation)
            }
        }
    }

    fun closeMessage(): JsonObject = buildJsonObject { put("type", "session.close") }

    /** [text], trimmed, in pieces of at most [limit] UTF-8 bytes, never inside a code point. */
    fun chunks(text: String, limit: Int = APPEND_MAX_BYTES): List<String> {
        val trimmed = text.trim()
        val pieces = mutableListOf<String>()
        var start = 0
        var bytes = 0
        var i = 0
        while (i < trimmed.length) {
            val codePoint = trimmed.codePointAt(i)
            val size = when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            if (bytes + size > limit) {
                pieces += trimmed.substring(start, i)
                start = i
                bytes = 0
            }
            bytes += size
            i += Character.charCount(codePoint)
        }
        if (start < trimmed.length) pieces += trimmed.substring(start)
        return pieces
    }

    /** One earlier turn for a new session's `history` (the host passes it on as `initial_items`). */
    fun historyItem(isUser: Boolean, text: String): JsonObject = buildJsonObject {
        put("type", "message")
        put("role", if (isUser) "user" else "assistant")
        putJsonArray("content") {
            addJsonObject { put("type", if (isUser) "input_text" else "output_text"); put("text", text) }
        }
    }

    /**
     * Makes the `turn.done` the GA events don't send. The user's words stay one turn when the model talks over them; a
     * delegation or a quiet stretch ends it. The session runs the quiet timers and calls the flushes.
     */
    class TurnAssembler {
        private var userText: StringBuilder? = null
        private var assistantText: StringBuilder? = null
        private var tailUntil: Long? = null
        private var isDelegatedTail = false
        private val delegationIds = mutableSetOf<String>()

        val hasOpenUserTurn: Boolean get() = userText != null
        val hasOpenAssistantTurn: Boolean get() = assistantText != null

        /** The events to hand on for [event] at [now] (ms): first the [ServerEvent.TurnDone] it causes, if any. */
        fun receive(event: ServerEvent, now: Long): List<ServerEvent> = when (event) {
            ServerEvent.SpeechStarted -> {
                tailUntil = null
                listOfNotNull(if (isDelegatedTail) flushUserTurn() else null, event)
            }
            is ServerEvent.InputTranscript -> {
                val done = flushAssistantTurn()
                val open = userText ?: StringBuilder().also {
                    userText = it
                    isDelegatedTail = tailUntil?.let { until -> now <= until } == true
                    tailUntil = null
                }
                open.append(event.text)
                listOfNotNull(done, event)
            }
            is ServerEvent.OutputTranscript -> {
                val spoke = event.text.isNotEmpty()
                if (spoke) tailUntil = null
                // The end of a request already handed over must not join the user's next one.
                val done = if (isDelegatedTail && spoke) flushUserTurn() else null
                (assistantText ?: StringBuilder().also { assistantText = it }).append(event.text)
                listOfNotNull(done, event)
            }
            is ServerEvent.Delegation -> if (!delegationIds.add(event.id)) {
                emptyList()
            } else {
                val done = flushUserTurn()
                if (done != null) tailUntil = now + TAIL_WINDOW_MS
                listOfNotNull(done, event)
            }
            is ServerEvent.SessionClosed -> listOfNotNull(flushUserTurn(), flushAssistantTurn(), event)
            is ServerEvent.TurnDone -> {
                if (event.isUser) userText = null else assistantText = null
                listOf(event)
            }
            else -> listOf(event)
        }

        fun flushUserTurn(): ServerEvent? {
            val text = userText ?: return null
            userText = null
            isDelegatedTail = false
            return ServerEvent.TurnDone(isUser = true, text.toString())
        }

        fun flushAssistantTurn(): ServerEvent? {
            val text = assistantText ?: return null
            assistantText = null
            return ServerEvent.TurnDone(isUser = false, text.toString())
        }
    }

    /** The model's turn ends after this long without new words. */
    const val MODEL_QUIET_MS = 1_500L

    /** The user's lasts longer: people pause in the middle of a sentence. */
    const val USER_QUIET_MS = 3_000L

    /** Words that arrive this soon after a GA delegation are the end of the request it was made on. */
    const val TAIL_WINDOW_MS = 2_000L

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
}
