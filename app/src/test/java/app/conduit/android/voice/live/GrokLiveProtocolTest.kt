package app.conduit.android.voice.live

import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class GrokLiveProtocolTest {
    private fun JsonObject.type() = this["type"]!!.jsonPrimitive.content
    private fun pcm(vararg samples: Int): ByteArray = ByteArray(samples.size * 2).also { b ->
        samples.forEachIndexed { i, s -> b[2 * i] = (s and 0xFF).toByte(); b[2 * i + 1] = (s shr 8).toByte() }
    }
    private fun samples(b: ByteArray): List<Int> = (0 until b.size / 2).map { ((b[2 * it].toInt() and 0xFF) or (b[2 * it + 1].toInt() shl 8)).toShort().toInt() }

    private val setup = GeminiLiveProtocol.setupMessage(
        model = "grok-voice-latest", systemInstruction = "Be brief.", functions = GeminiLiveInstructions.functions + GeminiLiveProtocol.FunctionDeclaration(
            "web_search", "clash", buildJsonObject { put("type", "OBJECT") }, GeminiLiveProtocol.Behavior.Blocking,
        ), googleSearch = false,
    )

    @Test fun setupBecomesSessionUpdate() {
        val frames = GrokLiveAdapter("eve").outbound(setup)
        val s = frames.single()["session"]!!.jsonObject
        assertEquals("Be brief.", s["instructions"]!!.jsonPrimitive.content)
        assertEquals("eve", s["voice"]!!.jsonPrimitive.content)
        assertEquals("none", s["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        assertEquals("server_vad", s["turn_detection"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(24_000, s["audio"]!!.jsonObject["input"]!!.jsonObject["format"]!!.jsonObject["rate"]!!.jsonPrimitive.int)
        val tools = s["tools"]!!.jsonArray
        // xAI's search tools first, then the functions without the clashing name.
        assertEquals(listOf("web_search", "x_search", "function", "function"), tools.map { it.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals(listOf("ask_thread", "end_conversation"), tools.drop(2).map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertEquals("object", tools[2].jsonObject["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("auto", s["tool_choice"]!!.jsonPrimitive.content)
    }

    @Test fun noVoiceMeansNoVoiceKey() {
        val s = GrokLiveAdapter(null).outbound(setup).single()["session"]!!.jsonObject
        assertNull(s["voice"])
    }

    @Test fun upsamplerMakesThreeForTwoAcrossChunks() {
        val whole = GrokInputUpsampler().upsample(pcm(0, 300, 600, 900, 1200, 1500))
        // Chunked at odd boundaries it is the same stream, and keeps the 3:2 ratio.
        val u = GrokInputUpsampler()
        val parts = u.upsample(pcm(0, 300, 600)) + u.upsample(pcm(900)) + u.upsample(pcm(1200, 1500))
        assertEquals(samples(whole), samples(parts))
        // 6 samples at 16 kHz → 8 at 24 kHz; the ninth waits for the next chunk's first sample.
        assertEquals(listOf(0, 200, 400, 600, 800, 1000, 1200, 1400), samples(whole))
    }

    @Test fun silenceFrameAndStreamReset() {
        val a = GrokLiveAdapter()
        val end = a.outbound(GeminiLiveProtocol.audioStreamEndMessage()).single()
        assertEquals("input_audio_buffer.append", end.type())
        assertEquals(38_400, Base64.getDecoder().decode(end["audio"]!!.jsonPrimitive.content).size)
    }

    @Test fun audioIsUpsampledOnTheWayOut() {
        val frame = GrokLiveAdapter().audio(pcm(0, 300, 600, 900))
        assertEquals(5, samples(Base64.getDecoder().decode(frame["audio"]!!.jsonPrimitive.content)).size)
    }

    @Test fun textTurnThenResponseWaitsForARunningOne() {
        val a = GrokLiveAdapter()
        assertEquals(listOf("conversation.item.create", "response.create"), a.outbound(GeminiLiveProtocol.textTurnMessage("hi")).map { it.type() })
        // One is now running (response.create sent): the next waits for its response.done.
        assertEquals(listOf("conversation.item.create"), a.outbound(GeminiLiveProtocol.textTurnMessage("again")).map { it.type() })
        a.inbound("""{"type":"response.created"}""")
        val done = a.inbound("""{"type":"response.done"}""")
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.TurnComplete), done.events)
        assertEquals(listOf("response.create"), done.replies.map { it.type() })
    }

    @Test fun contextNoteIsNotAnswered() {
        assertEquals(listOf("conversation.item.create"), GrokLiveAdapter().outbound(GeminiLiveProtocol.contextNoteMessage("fyi")).map { it.type() })
    }

    @Test fun silentToolAnswerDoesNotRespond() {
        val a = GrokLiveAdapter()
        val silent = a.outbound(GeminiLiveProtocol.toolResponseMessage("c1", "ask_thread", mapOf("status" to "started"), GeminiLiveProtocol.Scheduling.Silent))
        assertEquals(listOf("conversation.item.create"), silent.map { it.type() })
        val loud = a.outbound(GeminiLiveProtocol.toolResponseMessage("c2", "end_conversation", mapOf("status" to "ending"), null))
        assertEquals(listOf("conversation.item.create", "response.create"), loud.map { it.type() })
        val output = Json.parseToJsonElement(silent[0]["item"]!!.jsonObject["output"]!!.jsonPrimitive.content).jsonObject
        assertNull(output["scheduling"])
    }

    @Test fun serverEvents() {
        val a = GrokLiveAdapter()
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.SetupComplete), a.inbound("""{"type":"session.updated"}""").events)
        val audio = a.inbound("""{"type":"response.output_audio.delta","delta":"${Base64.getEncoder().encodeToString(pcm(5, 6))}"}""").events.single() as GeminiLiveProtocol.ServerEvent.Audio
        assertEquals(24_000, audio.sampleRate)
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.Interrupted), a.inbound("""{"type":"input_audio_buffer.speech_started"}""").events)
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.OutputTranscription("Hi")), a.inbound("""{"type":"response.output_audio_transcript.delta","delta":"Hi"}""").events)
        // The whole transcript only counts when no deltas carried it: here they did.
        assertTrue(a.inbound("""{"type":"response.output_audio_transcript.done","transcript":"Hi there"}""").events.isEmpty())
        a.inbound("""{"type":"response.created"}""")
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.OutputTranscription("Whole")), a.inbound("""{"type":"response.output_audio_transcript.done","transcript":"Whole"}""").events)
    }

    @Test fun inputTranscriptsKeepOnlyTheCompletedOne() {
        val a = GrokLiveAdapter()
        assertTrue(a.inbound("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i1","status":"in_progress","transcript":"hel..."}""").events.isEmpty())
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.InputTranscription("hello")),
            a.inbound("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i1","status":"completed","transcript":"hello"}""").events)
        assertTrue(a.inbound("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i1","status":"completed","transcript":"hello"}""").events.isEmpty())
    }

    @Test fun toolCallsRunOnceAndSkipXaisOwn() {
        val a = GrokLiveAdapter()
        val args = """{"type":"response.function_call_arguments.done","call_id":"c1","name":"ask_thread","arguments":"{\"request\":\"mail\"}"}"""
        val call = a.inbound(args).events.single() as GeminiLiveProtocol.ServerEvent.ToolCall
        assertEquals(mapOf("request" to "mail"), call.calls.single().arguments)
        // The finished item carries the same call: not delivered twice.
        assertTrue(a.inbound("""{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c1","name":"ask_thread","arguments":"{}"}}""").events.isEmpty())
        // A fallback delivers a call whose arguments event never came.
        assertEquals(1, a.inbound("""{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c3","name":"end_conversation","arguments":""}}""").events.size)
        assertTrue(a.inbound("""{"type":"response.function_call_arguments.done","call_id":"c2","name":"web_search","arguments":"{}"}""").events.isEmpty())
    }

    @Test fun unreadableArgumentsAreMarked() {
        val call = GrokLiveAdapter.functionCall(Json.parseToJsonElement("""{"call_id":"c","name":"ask_thread","arguments":"{nope"}""").jsonObject)!!
        assertEquals(mapOf(GrokLiveAdapter.INVALID_ARGUMENTS_KEY to "true"), call.arguments)
    }

    @Test fun errorBeforeSetupRefusesAndAfterIsSurvivable() {
        try {
            GrokLiveAdapter().inbound("""{"type":"error","error":{"message":"bad voice"}}"""); fail()
        } catch (e: LiveWireException) { assertEquals("bad voice", e.detail) }
        val a = GrokLiveAdapter()
        a.inbound("""{"type":"session.updated"}""")
        a.outbound(GeminiLiveProtocol.textTurnMessage("x")) // response.create sent, counted as running
        a.outbound(GeminiLiveProtocol.textTurnMessage("y")) // held
        val after = a.inbound("""{"type":"error","error":{"message":"refused"}}""")
        // The refused request was not running: the held one goes now.
        assertEquals(listOf("response.create"), after.replies.map { it.type() })
    }

    // --- host routes ---

    private class Fake(val answer: (String) -> JsonObject) : DashboardRequest {
        val calls = mutableListOf<String>()
        override suspend fun request(method: String, path: String, profile: String, query: List<Pair<String, String>>, body: JsonObject?): JsonObject {
            calls += "$method $path"; return answer(path)
        }
    }

    @Test fun grokClientAsksTheHostsStatusAndCarriesTheModelAndVoice() = runBlocking {
        val fake = Fake { Json.parseToJsonElement("""{"ok":true,"available":true,"model":"grok-x","voice":"eve","auth":"subscription"}""").jsonObject }
        val client = GeminiLiveTokenClient(fake, DirectLiveProvider.Grok) { "p" }
        assertEquals(GeminiLiveAvailability.Available("grok-x", auth = "subscription", voice = "eve"), client.availability())
        val t = client.freshToken()
        assertEquals(DirectLiveProvider.Grok, t.provider); assertEquals("grok-x", t.model); assertEquals("eve", t.voice)
        assertEquals(listOf("GET /api/plugins/conduit_push/grok-live/status", "GET /api/plugins/conduit_push/grok-live/status"), fake.calls)
    }

    @Test fun grokUnavailableSaysWhy() = runBlocking {
        val fake = Fake { Json.parseToJsonElement("""{"ok":true,"available":false,"detail":"not signed in to xAI"}""").jsonObject }
        val client = GeminiLiveTokenClient(fake, DirectLiveProvider.Grok) { "p" }
        try { client.freshToken(); fail() } catch (e: GeminiLiveTokenException) {
            assertEquals("Grok Live is not available on this Hermes server: not signed in to xAI", e.message)
        }
    }

    @Test fun grokInstructionsCarryTheClock() {
        val text = GrokLiveAdapter.extraInstructions(java.time.ZonedDateTime.of(2026, 12, 9, 15, 30, 0, 0, java.time.ZoneId.of("Asia/Taipei")))
        assertTrue("Wednesday, December 9, 2026, 3:30 PM" in text)
        assertTrue("Asia/Taipei" in text)
        assertTrue("ask_thread" in text)
        assertTrue("x_search (posts on X)" in GeminiLiveInstructions.instructions(search = LiveSearch.Grok))
    }

    @Test fun aPhotoSendsNothing() {
        assertTrue(GrokLiveAdapter().outbound(GeminiLiveProtocol.imageMessage(byteArrayOf(1))).isEmpty())
    }
}
