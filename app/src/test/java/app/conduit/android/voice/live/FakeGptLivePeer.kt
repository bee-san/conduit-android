package app.conduit.android.voice.live

import app.conduit.android.push.DashboardRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A [GptLivePeer] without WebRTC: the test plays GPT-Live's side of the data channel. */
internal class FakeGptLivePeer(val listener: GptLivePeer.Listener) : GptLivePeer {
    val sent = mutableListOf<JsonObject>()
    var answer: String? = null
    var microphone = true
    var speaker = true
    var closed = false
    var accepts = true

    override val inputLevel = 0f
    override val outputLevel = 0f
    override suspend fun makeOffer() = "v=0 offer"
    override suspend fun acceptAnswer(sdp: String) { answer = sdp }
    override fun send(text: String): Boolean {
        if (accepts) sent += Json.parseToJsonElement(text).jsonObject
        return accepts
    }
    override fun setMicrophoneEnabled(enabled: Boolean) { microphone = enabled }
    override fun setSpeakerEnabled(enabled: Boolean) { speaker = enabled }
    override fun close() { closed = true }

    fun started() {
        listener.onConnected()
        listener.onMessage("""{"type":"session.started","session":{"id":"s"}}""")
    }

    fun user(text: String) = listener.onMessage("""{"type":"session.input_transcript.delta","delta":"$text"}""")
    fun model(text: String) = listener.onMessage("""{"type":"session.output_transcript.delta","delta":"$text"}""")
    fun delegation(id: String) = listener.onMessage("""{"type":"session.delegation.created","delegation":{"id":"$id"}}""")

    /** What was appended as [type], one string per message. */
    fun appended(type: String): List<String> =
        sent.filter { it["type"]?.jsonPrimitive?.content == type }.map { it["content"]!!.jsonPrimitive.content }
}

/** The Hermes host: ready on both payers, and answering every offer for the payer it names. */
internal class FakeGptLiveHost : DashboardRequest {
    val sessions = mutableListOf<JsonObject>()

    /** Every question to the host, the one whether GPT-Live is there included. */
    var requests = 0

    /** As the plugin answers: a plan call on Codex's GA endpoint never has the briefing in it. */
    var onSession: (JsonObject) -> JsonObject = { body ->
        val auth = body["billing"]!!.jsonPrimitive.content
        obj("""{"ok":true,"auth":"$auth","events":"ga","briefing_applied":${auth == "api"},"transport":{"type":"webrtc","sdp":"v=0 answer"}}""")
    }

    /** The plugin's answer for a plan call on Codex's earlier endpoint. */
    fun answerFrameless() {
        onSession = { obj("""{"ok":true,"auth":"subscription","briefing_applied":true,"transport":{"type":"webrtc","sdp":"v=0 answer"}}""") }
    }

    override suspend fun request(method: String, path: String, profile: String, query: List<Pair<String, String>>, body: JsonObject?): JsonObject {
        requests++
        if (body == null) return obj("""{"ok":true,"available":true,"auth":"subscription","model":"m","api":{"available":true,"auth":"api","model":"m"}}""")
        sessions += body
        return onSession(body)
    }

    fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}
