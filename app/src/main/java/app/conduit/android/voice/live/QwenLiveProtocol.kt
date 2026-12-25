package app.conduit.android.voice.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A live voice whose [company] hears the call: the user allows each once (iOS `LiveVoiceModeName`). */
interface LiveVoiceProvider {
    val key: String
    val displayName: String
    val company: String

    /** Whether the model sees a photo itself. */
    val takesPhotos: Boolean
}

/** GPT-Live runs a session of its own, so it is not a [DirectLiveProvider]. Photos go to Hermes only, as on iOS. */
object GptLiveProvider : LiveVoiceProvider {
    override val key = "gpt"
    override val displayName = "GPT-Live"
    override val company = "OpenAI"
    override val takesPhotos = false
}

/** The live providers that share one conversation controller and session (iOS `DirectLiveProvider`). */
enum class DirectLiveProvider(
    override val key: String,
    override val displayName: String,
    override val company: String,
    /** xAI documents no picture input. */
    override val takesPhotos: Boolean,
) : LiveVoiceProvider {
    Gemini("gemini", "Gemini Live", "Google", takesPhotos = true),
    Qwen("qwen", "Qwen Live", "Alibaba Cloud", takesPhotos = true),
    /** Runs through the Hermes host's relay to xAI: the phone never holds xAI's credential. */
    Grok("grok", "Grok Live", "xAI", takesPhotos = false);

    /** The conduit_push plugin's route prefix for this provider. */
    val routePrefix: String get() = "/api/plugins/conduit_push/$key-live"
}

/** A live provider's wire went wrong in a way that ends the call; [detail] is the provider's own words when it gave any. */
class LiveWireException(val kind: Kind, val detail: String? = null) : Exception(kind.name) {
    enum class Kind { InvalidCredential, InvalidFrame, ProviderFailure }
}

/** What one server frame means to the session: the events to deliver and the frames to send back. */
class LiveWireInbound(val events: List<GeminiLiveProtocol.ServerEvent>, val replies: List<JsonObject>)

/**
 * A provider's wire, spoken in the Gemini-shaped frames and events the shared [GeminiLiveSession] and
 * controller use. One instance per connection: it holds that socket's response state.
 */
interface LiveWire {
    /** One microphone chunk (16 kHz PCM16) as the frame that carries it. */
    fun audio(pcm16: ByteArray): JsonObject
    /** A Gemini-shaped client frame as the frames that carry it, in order. */
    fun outbound(frame: JsonObject): List<JsonObject>
    /** One server frame as events, plus any frame the server is owed. Throws [LiveWireException] when the call can't go on. */
    fun inbound(text: String): LiveWireInbound
}

/**
 * Qwen Live's wire (Alibaba DashScope Omni Realtime, OpenAI-realtime style
 * events) translated to and from the Gemini-shaped frames and events the
 * shared [GeminiLiveSession] and controller speak. Ported from iOS
 * `Shared/GeminiLive/QwenLiveSocket.swift`, which wraps a socket the same way.
 * One adapter per connection: it holds the response state of that socket.
 * Pure: no sockets, no audio.
 *
 * Not ported: the call trace of turn detection (iOS `LiveTurnTrace`).
 */
class QwenLiveAdapter(voice: String? = null) : LiveWire {
    private val voice: String = voice?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_VOICE
    /** Qwen takes a picture only after some audio: its image buffer is committed with the audio buffer. */
    private var hasSentAudio = false
    private var activeResponse = false
    private var wantsResponse = false
    private val pendingTools = mutableSetOf<String>()
    private val toolNames = mutableMapOf<String, String>()
    private val deliveredTools = mutableSetOf<String>()

    /** One microphone chunk as Qwen's append frame. */
    override fun audio(pcm16: ByteArray): JsonObject {
        hasSentAudio = true
        return event("input_audio_buffer.append") {
            put("audio", java.util.Base64.getEncoder().encodeToString(pcm16))
        }
    }

    /** A Gemini-shaped client frame as the Qwen frames that carry it, in order. */
    @Synchronized override fun outbound(frame: JsonObject): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        val setup = frame["setup"] as? JsonObject
        val input = frame["realtimeInput"] as? JsonObject
        val content = frame["clientContent"] as? JsonObject
        val responses = ((frame["toolResponse"] as? JsonObject)?.get("functionResponses") as? JsonArray)
        when {
            setup != null -> out += sessionUpdate(setup, voice)
            input != null -> {
                ((input["audio"] as? JsonObject)?.get("data") as? JsonPrimitive)?.contentOrNull?.let { data ->
                    hasSentAudio = true
                    out += event("input_audio_buffer.append") { put("audio", data) }
                }
                ((input["video"] as? JsonObject)?.get("data") as? JsonPrimitive)?.contentOrNull?.let { image ->
                    if (!hasSentAudio) out += audio(ByteArray(3_200))
                    out += event("input_image_buffer.append") { put("image", image) }
                }
                if ((input["audioStreamEnd"] as? JsonPrimitive)?.contentOrNull == "true") {
                    // End a muted utterance through VAD, without a second commit.
                    out += event("input_audio_buffer.append") { put("audio", SILENCE) }
                }
            }
            content != null -> {
                for (turn in (content["turns"] as? JsonArray).orEmpty()) {
                    val parts = ((turn as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
                    val words = parts.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }.joinToString("\n")
                    if (words.isEmpty()) continue
                    out += event("conversation.item.create") {
                        putJsonObject("item") {
                            put("type", "message")
                            put("role", "user")
                            putJsonArray("content") {
                                add(buildJsonObject { put("type", "input_text"); put("text", words) })
                            }
                        }
                    }
                }
                if ((content["turnComplete"] as? JsonPrimitive)?.contentOrNull == "true") respond(out)
            }
            responses != null -> {
                var shouldRespond = false
                for (element in responses) {
                    val response = element as? JsonObject ?: continue
                    val id = (response["id"] as? JsonPrimitive)?.contentOrNull ?: continue
                    val body = response["response"] as? JsonObject ?: JsonObject(emptyMap())
                    val scheduling = (response["scheduling"] as? JsonPrimitive)?.contentOrNull
                        ?: (body["scheduling"] as? JsonPrimitive)?.contentOrNull
                    if (scheduling != GeminiLiveProtocol.Scheduling.Silent.wire) shouldRespond = true
                    val output = JsonObject(body.filterKeys { it != "scheduling" })
                    out += event("conversation.item.create") {
                        putJsonObject("item") {
                            put("type", "function_call_output")
                            put("call_id", id)
                            put("output", output.toString())
                        }
                    }
                    pendingTools -= id
                    toolNames.remove(id)
                    deliveredTools -= id
                }
                if (shouldRespond) respond(out) else flushResponse(out)
            }
            else -> throw LiveWireException(LiveWireException.Kind.InvalidFrame)
        }
        return out
    }

    /** One Qwen server frame as the events the session reads, plus any frame it owes the server. */
    @Synchronized override fun inbound(text: String): LiveWireInbound {
        val obj = try { json.parseToJsonElement(text) as? JsonObject } catch (_: Exception) { null }
            ?: return LiveWireInbound(emptyList(), emptyList())
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: return LiveWireInbound(emptyList(), emptyList())
        val events = mutableListOf<GeminiLiveProtocol.ServerEvent>()
        val replies = mutableListOf<JsonObject>()
        when (type) {
            "session.updated" -> events += GeminiLiveProtocol.ServerEvent.SetupComplete
            "response.created" -> activeResponse = true
            "response.audio.delta" -> (obj.str("delta"))?.let { delta ->
                val pcm = try { java.util.Base64.getDecoder().decode(delta) } catch (_: IllegalArgumentException) { null }
                if (pcm != null) events += GeminiLiveProtocol.ServerEvent.Audio(pcm, GeminiLiveProtocol.OUTPUT_SAMPLE_RATE)
            }
            "response.audio_transcript.delta", "response.text.delta" -> obj.str("delta")?.takeIf { it.isNotEmpty() }?.let {
                events += GeminiLiveProtocol.ServerEvent.OutputTranscription(it)
            }
            "conversation.item.input_audio_transcription.completed" -> obj.str("transcript")?.takeIf { it.isNotEmpty() }?.let {
                events += GeminiLiveProtocol.ServerEvent.InputTranscription(it)
            }
            "input_audio_buffer.speech_started" -> {
                wantsResponse = false
                events += GeminiLiveProtocol.ServerEvent.Interrupted
            }
            "response.output_item.added" -> {
                val item = obj["item"] as? JsonObject
                if (item?.str("type") == "function_call") {
                    val id = item.str("call_id")
                    val name = item.str("name")
                    if (id != null && name != null) {
                        toolNames[id] = name
                        pendingTools += id
                    }
                }
            }
            "response.function_call_arguments.done" -> {
                val id = obj.str("call_id")
                val name = obj.str("name") ?: id?.let { toolNames[it] }
                if (id != null && name != null && id !in deliveredTools) {
                    val args = try {
                        json.parseToJsonElement(obj.str("arguments") ?: "{}") as? JsonObject ?: JsonObject(emptyMap())
                    } catch (_: Exception) {
                        throw LiveWireException(LiveWireException.Kind.InvalidFrame)
                    }
                    pendingTools += id
                    deliveredTools += id
                    events += GeminiLiveProtocol.ServerEvent.ToolCall(
                        listOf(GeminiLiveProtocol.FunctionCall(id, name, GeminiLiveProtocol.stringArguments(args))),
                    )
                }
            }
            "response.done" -> {
                activeResponse = false
                // Cancelled responses can end before a call's arguments arrive;
                // no one can answer a call that was never delivered.
                pendingTools.retainAll(deliveredTools)
                toolNames.keys.retainAll(deliveredTools)
                val status = ((obj["response"] as? JsonObject)?.str("status"))
                if (status == "failed") throw LiveWireException(LiveWireException.Kind.ProviderFailure)
                events += GeminiLiveProtocol.ServerEvent.TurnComplete
                flushResponse(replies)
            }
            "error" -> throw LiveWireException(LiveWireException.Kind.ProviderFailure)
        }
        return LiveWireInbound(events, replies)
    }

    private fun respond(out: MutableList<JsonObject>) {
        wantsResponse = true
        flushResponse(out)
    }

    /** A response waits while one is running or a tool answer is still owed. */
    private fun flushResponse(out: MutableList<JsonObject>) {
        if (!wantsResponse || activeResponse || pendingTools.isNotEmpty()) return
        wantsResponse = false
        activeResponse = true
        out += event("response.create") {}
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    companion object {
        const val DEFAULT_VOICE = "Tina"
        const val MODEL_PREFIX = "qwen"
        /** A second of 16 kHz 16-bit silence: it ends a muted utterance through the server's VAD. */
        private val SILENCE: String = java.util.Base64.getEncoder().encodeToString(ByteArray(32_000))
        private val json = Json { ignoreUnknownKeys = true }

        internal fun event(type: String, fill: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
            put("type", type)
            put("event_id", java.util.UUID.randomUUID().toString())
            fill()
        }

        /** The Gemini setup frame as Qwen's `session.update`: persona, tools, audio formats and server VAD. */
        fun sessionUpdate(setup: JsonObject, voice: String): JsonObject {
            val setupBody = setup["setup"]?.let { it as? JsonObject } ?: setup
            val parts = (((setupBody["systemInstruction"] as? JsonObject)?.get("parts")) as? JsonArray).orEmpty()
            val instructions = parts.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }.joinToString("\n")
            val declarations = (setupBody["tools"] as? JsonArray).orEmpty().flatMap {
                ((it as? JsonObject)?.get("functionDeclarations") as? JsonArray).orEmpty()
            }
            return event("session.update") {
                putJsonObject("session") {
                    putJsonArray("modalities") { add(JsonPrimitive("text")); add(JsonPrimitive("audio")) }
                    put("instructions", instructions)
                    putJsonObject("audio") {
                        putJsonObject("input") { putJsonObject("format") { put("type", "pcm"); put("sample_rate", 16_000) } }
                        putJsonObject("output") {
                            putJsonObject("format") { put("type", "pcm"); put("sample_rate", 24_000) }
                            put("voice", voice)
                        }
                    }
                    // The Omni Realtime client-events contract fixes this model value.
                    putJsonObject("input_audio_transcription") { put("model", "qwen3-asr-flash-realtime") }
                    putJsonObject("turn_detection") {
                        put("type", "server_vad")
                        put("threshold", 0.5)
                        put("silence_duration_ms", 800)
                    }
                    // Qwen's own search can't run beside function tools; Hermes search stays an ordinary function.
                    put("tools", JsonArray(declarations.mapNotNull { declaration ->
                        val d = declaration as? JsonObject ?: return@mapNotNull null
                        buildJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", d["name"] ?: JsonPrimitive(""))
                                put("description", d["description"] ?: JsonPrimitive(""))
                                put("parameters", jsonSchema(d["parameters"] ?: JsonObject(emptyMap())))
                            }
                        }
                    }))
                }
            }
        }

        /** Gemini's schema uses upper-case type names (`OBJECT`); OpenAI-style tools want JSON Schema's lower case. */
        fun jsonSchema(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.mapValues { (key, inner) ->
                if (key == "type" && inner is JsonPrimitive && inner.isString) JsonPrimitive(inner.content.lowercase()) else jsonSchema(inner)
            })
            is JsonArray -> JsonArray(value.map { jsonSchema(it) })
            else -> value
        }

        /**
         * Whether [url] and [token] are one the host's plugin may hand out: a Model Studio realtime
         * socket over TLS, and a short-lived `st-` token. Anything else is refused before it is dialled.
         */
        fun isValidCredential(url: String, token: String): Boolean {
            val uri = try { java.net.URI(url) } catch (_: Exception) { return false }
            val host = uri.host?.lowercase() ?: return false
            return uri.scheme == "wss" &&
                (host.endsWith(".cn-beijing.maas.aliyuncs.com") || host.endsWith(".ap-southeast-1.maas.aliyuncs.com")) &&
                uri.path == "/api-ws/v1/realtime" &&
                token.startsWith("st-")
        }
    }
}
