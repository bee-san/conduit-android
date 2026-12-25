package app.conduit.android.voice.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Wire format of the Gemini Live API (v1beta BidiGenerateContent), ported
 * from iOS `Shared/GeminiLive/GeminiLiveProtocol.swift`. Pure encode and
 * decode: no sockets, no audio.
 *
 * Not ported: the thinking level (Gemini 4 Live's background reasoning);
 * calls run in the model's fast mode.
 */
object GeminiLiveProtocol {
    /** Used only when the host's token names no model. */
    const val MODEL = "models/gemini-4-live"
    const val INPUT_SAMPLE_RATE = 16_000
    const val OUTPUT_SAMPLE_RATE = 24_000
    const val INPUT_MIME_TYPE = "audio/pcm;rate=16000"

    enum class Behavior(val wire: String) { Blocking("BLOCKING"), NonBlocking("NON_BLOCKING") }
    enum class Scheduling(val wire: String) { WhenIdle("WHEN_IDLE"), Silent("SILENT") }

    class FunctionDeclaration(
        val name: String,
        val description: String,
        /** OpenAPI-subset schema object for the arguments. */
        val parameters: JsonObject,
        val behavior: Behavior,
    ) {
        val json: JsonObject
            get() = buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", parameters)
                put("behavior", behavior.wire)
            }
    }

    /** `gemini-4-live` → `models/gemini-4-live`. */
    fun qualifiedModel(model: String): String = if (model.startsWith("models/")) model else "models/$model"

    fun setupMessage(
        model: String = MODEL,
        systemInstruction: String,
        functions: List<FunctionDeclaration>,
        googleSearch: Boolean = true,
        voice: String? = null,
        resumptionHandle: String? = null,
    ): JsonObject = buildJsonObject {
        putJsonObject("setup") {
            put("model", qualifiedModel(model))
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
                if (!voice.isNullOrEmpty()) {
                    putJsonObject("speechConfig") {
                        putJsonObject("voiceConfig") {
                            putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                        }
                    }
                }
            }
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", systemInstruction) }) }
            }
            putJsonArray("tools") {
                add(buildJsonObject { put("functionDeclarations", JsonArray(functions.map { it.json })) })
                // Gemini's own Google Search answers quick lookups directly.
                if (googleSearch) add(buildJsonObject { putJsonObject("googleSearch") {} })
            }
            putJsonObject("realtimeInputConfig") {
                putJsonObject("automaticActivityDetection") { put("disabled", false) }
                // The user's speech always interrupts the model.
                put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
            }
            // An empty object still opts in: the server then sends resumption
            // handles to reconnect with after a GoAway.
            putJsonObject("sessionResumption") {
                if (!resumptionHandle.isNullOrEmpty()) put("handle", resumptionHandle)
            }
            putJsonObject("contextWindowCompression") { putJsonObject("slidingWindow") {} }
            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}
        }
    }

    fun audioMessage(pcm16: ByteArray): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("mimeType", INPUT_MIME_TYPE)
                put("data", base64(pcm16))
            }
        }
    }

    /** A still picture as one video frame: it interrupts no reply, and the model sees it with the user's next words. */
    fun imageMessage(jpeg: ByteArray): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("video") {
                put("mimeType", "image/jpeg")
                put("data", base64(jpeg))
            }
        }
    }

    /** Sent when the microphone closes mid-utterance so the server ends the user's turn. */
    fun audioStreamEndMessage(): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") { put("audioStreamEnd", true) }
    }

    /** A text turn from the client. */
    fun textTurnMessage(text: String): JsonObject = clientContent(text, turnComplete = true)

    /** Context the model keeps without answering (`turnComplete: false`). */
    fun contextNoteMessage(text: String): JsonObject = clientContent(text, turnComplete = false)

    private fun clientContent(text: String, turnComplete: Boolean): JsonObject = buildJsonObject {
        putJsonObject("clientContent") {
            putJsonArray("turns") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { add(buildJsonObject { put("text", text) }) }
                })
            }
            put("turnComplete", turnComplete)
        }
    }

    fun toolResponseMessage(
        id: String,
        name: String,
        result: Map<String, String>,
        scheduling: Scheduling?,
    ): JsonObject = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                add(buildJsonObject {
                    put("id", id)
                    put("name", name)
                    // Google's examples put scheduling inside `response`; the
                    // API also defines it as a sibling. Send both.
                    if (scheduling != null) put("scheduling", scheduling.wire)
                    putJsonObject("response") {
                        result.forEach { (key, value) -> put(key, value) }
                        if (scheduling != null) put("scheduling", scheduling.wire)
                    }
                })
            }
        }
    }

    // --- server to client ---

    data class FunctionCall(val id: String, val name: String, val arguments: Map<String, String>)

    sealed class ServerEvent {
        data object SetupComplete : ServerEvent()
        /** Model speech: 16-bit PCM at [sampleRate]. */
        class Audio(val pcm: ByteArray, val sampleRate: Int) : ServerEvent()
        data class InputTranscription(val text: String) : ServerEvent()
        data class OutputTranscription(val text: String) : ServerEvent()
        /** The user started speaking: stop playback now. */
        data object Interrupted : ServerEvent()
        data object TurnComplete : ServerEvent()
        data class ToolCall(val calls: List<FunctionCall>) : ServerEvent()
        data class ToolCallCancellation(val ids: List<String>) : ServerEvent()
        data class GoAway(val timeLeftSeconds: Double?) : ServerEvent()
        data class ResumptionUpdate(val handle: String?, val resumable: Boolean) : ServerEvent()
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** One server frame can carry several events. Unknown fields are ignored. */
    fun decode(text: String): List<ServerEvent> {
        val obj = try { json.parseToJsonElement(text) as? JsonObject } catch (_: Exception) { null } ?: return emptyList()
        val events = mutableListOf<ServerEvent>()
        if (obj["setupComplete"] != null) events += ServerEvent.SetupComplete
        (obj["serverContent"] as? JsonObject)?.let { content ->
            val parts = ((content["modelTurn"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            for (part in parts) {
                val inline = (part as? JsonObject)?.get("inlineData") as? JsonObject ?: continue
                val mime = inline.str("mimeType") ?: continue
                if (!mime.startsWith("audio/pcm")) continue
                val data = inline.str("data") ?: continue
                val pcm = try { decodeBase64(data) } catch (_: IllegalArgumentException) { continue }
                events += ServerEvent.Audio(pcm, sampleRate(mime) ?: OUTPUT_SAMPLE_RATE)
            }
            ((content["inputTranscription"] as? JsonObject)?.str("text"))?.takeIf { it.isNotEmpty() }
                ?.let { events += ServerEvent.InputTranscription(it) }
            ((content["outputTranscription"] as? JsonObject)?.str("text"))?.takeIf { it.isNotEmpty() }
                ?.let { events += ServerEvent.OutputTranscription(it) }
            if (content.bool("interrupted") == true) events += ServerEvent.Interrupted
            if (content.bool("turnComplete") == true) events += ServerEvent.TurnComplete
        }
        val calls = ((obj["toolCall"] as? JsonObject)?.get("functionCalls") as? JsonArray).orEmpty().mapNotNull { element ->
            val call = element as? JsonObject ?: return@mapNotNull null
            val id = call.str("id") ?: return@mapNotNull null
            val name = call.str("name") ?: return@mapNotNull null
            FunctionCall(id, name, stringArguments(call["args"] as? JsonObject ?: JsonObject(emptyMap())))
        }
        if (calls.isNotEmpty()) events += ServerEvent.ToolCall(calls)
        val ids = ((obj["toolCallCancellation"] as? JsonObject)?.get("ids") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (ids.isNotEmpty()) events += ServerEvent.ToolCallCancellation(ids)
        (obj["goAway"] as? JsonObject)?.let { events += ServerEvent.GoAway(duration(it["timeLeft"])) }
        (obj["sessionResumptionUpdate"] as? JsonObject)?.let { update ->
            events += ServerEvent.ResumptionUpdate(update.str("newHandle")?.takeIf { it.isNotEmpty() }, update.bool("resumable") ?: false)
        }
        return events
    }

    /** String-valued arguments: numbers as their text, lists and objects as their JSON. */
    fun stringArguments(raw: JsonObject): Map<String, String> {
        val out = linkedMapOf<String, String>()
        for ((key, value) in raw) {
            when (value) {
                is JsonPrimitive -> if (value !is JsonNull) out[key] = value.content
                is JsonArray, is JsonObject -> out[key] = value.toString()
            }
        }
        return out
    }

    /** `audio/pcm;rate=24000` → 24000. */
    fun sampleRate(mime: String): Int? {
        for (parameter in mime.split(';').drop(1)) {
            val pair = parameter.split('=', limit = 2)
            if (pair.size != 2 || pair[0].trim().lowercase() != "rate") continue
            val rate = pair[1].trim().toDoubleOrNull() ?: continue
            if (rate > 0) return rate.toInt()
        }
        return null
    }

    /** Protobuf Duration in JSON: `"10s"`/`"1.5s"`, or `{seconds, nanos}`. */
    fun duration(value: JsonElement?): Double? {
        if (value is JsonPrimitive && value.isString) {
            val text = value.content
            return if (text.endsWith("s")) text.dropLast(1).toDoubleOrNull() else null
        }
        if (value is JsonObject) {
            val seconds = (value["seconds"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
            val nanos = (value["nanos"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
            return seconds + nanos / 1_000_000_000
        }
        return null
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    // java.util.Base64 is API 26+, the app's minimum; it also runs in plain JVM tests.
    private fun base64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)
    private fun decodeBase64(text: String): ByteArray = java.util.Base64.getDecoder().decode(text)
}
