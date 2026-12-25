package app.conduit.android.voice.live

import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class QwenLiveProtocolTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun JsonObject.type() = this["type"]!!.jsonPrimitive.content
    private val setup = GeminiLiveProtocol.setupMessage(
        model = "qwen3.8-omni-flash-realtime", systemInstruction = "Be brief.", functions = GeminiLiveInstructions.functions,
        googleSearch = false, voice = "Serena",
    )

    @Test fun setupBecomesSessionUpdate() {
        val frames = QwenLiveAdapter("Serena").outbound(setup)
        assertEquals(1, frames.size)
        val f = frames.single()
        assertEquals("session.update", f.type())
        assertNotNull(f["event_id"])
        val s = f["session"]!!.jsonObject
        assertEquals("Be brief.", s["instructions"]!!.jsonPrimitive.content)
        assertEquals("Serena", s["audio"]!!.jsonObject["output"]!!.jsonObject["voice"]!!.jsonPrimitive.content)
        assertEquals("qwen3-asr-flash-realtime", s["input_audio_transcription"]!!.jsonObject["model"]!!.jsonPrimitive.content)
        assertEquals("server_vad", s["turn_detection"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val tools = s["tools"]!!.jsonArray
        assertEquals(listOf("ask_thread", "end_conversation"), tools.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content })
        assertEquals("function", tools[0].jsonObject["type"]!!.jsonPrimitive.content)
        // Gemini's upper-case schema types become JSON Schema's.
        val params = tools[0].jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject
        assertEquals("object", params["type"]!!.jsonPrimitive.content)
        assertEquals("string", params["properties"]!!.jsonObject["request"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun emptyVoiceUsesTina() {
        val s = QwenLiveAdapter("  ").outbound(setup).single()["session"]!!.jsonObject
        assertEquals("Tina", s["audio"]!!.jsonObject["output"]!!.jsonObject["voice"]!!.jsonPrimitive.content)
    }

    @Test fun audioAndStreamEnd() {
        val a = QwenLiveAdapter()
        val audio = a.audio(byteArrayOf(1, 2, 3, 4))
        assertEquals("input_audio_buffer.append", audio.type())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), Base64.getDecoder().decode(audio["audio"]!!.jsonPrimitive.content))
        val end = a.outbound(GeminiLiveProtocol.audioStreamEndMessage()).single()
        assertEquals("input_audio_buffer.append", end.type())
        assertEquals(32_000, Base64.getDecoder().decode(end["audio"]!!.jsonPrimitive.content).size)
        val chunk = a.outbound(GeminiLiveProtocol.audioMessage(byteArrayOf(9, 9))).single()
        assertArrayEquals(byteArrayOf(9, 9), Base64.getDecoder().decode(chunk["audio"]!!.jsonPrimitive.content))
    }

    @Test fun textTurnCreatesItemThenResponse() {
        val a = QwenLiveAdapter()
        val frames = a.outbound(GeminiLiveProtocol.textTurnMessage("hello"))
        assertEquals(listOf("conversation.item.create", "response.create"), frames.map { it.type() })
        val content = frames[0]["item"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("input_text", content["type"]!!.jsonPrimitive.content)
        assertEquals("hello", content["text"]!!.jsonPrimitive.content)
    }

    @Test fun contextNoteDoesNotRespond() {
        val frames = QwenLiveAdapter().outbound(GeminiLiveProtocol.contextNoteMessage("fyi"))
        assertEquals(listOf("conversation.item.create"), frames.map { it.type() })
    }

    @Test fun responseWaitsForRunningResponse() {
        val a = QwenLiveAdapter()
        a.inbound("""{"type":"response.created"}""")
        assertEquals(listOf("conversation.item.create"), a.outbound(GeminiLiveProtocol.textTurnMessage("x")).map { it.type() })
        val done = a.inbound("""{"type":"response.done","response":{"status":"completed"}}""")
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.TurnComplete), done.events)
        assertEquals(listOf("response.create"), done.replies.map { it.type() })
        // Only once.
        assertTrue(a.inbound("""{"type":"response.done"}""").replies.isEmpty())
    }

    @Test fun toolCallRoundTrip() {
        val a = QwenLiveAdapter()
        a.inbound("""{"type":"response.created"}""")
        a.inbound("""{"type":"response.output_item.added","item":{"type":"function_call","call_id":"c1","name":"ask_thread"}}""")
        val call = a.inbound("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"ask_thread","arguments":"{\"request\":\"look it up\"}"}""")
        val e = call.events.single() as GeminiLiveProtocol.ServerEvent.ToolCall
        assertEquals("c1", e.calls[0].id)
        assertEquals("ask_thread", e.calls[0].name)
        assertEquals(mapOf("request" to "look it up"), e.calls[0].arguments)
        // A repeat of the same call is not delivered twice.
        assertTrue(a.inbound("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"ask_thread","arguments":"{}"}""").events.isEmpty())
        // The response ends while the call's answer is owed: nothing to create yet.
        assertTrue(a.inbound("""{"type":"response.done"}""").replies.isEmpty())
        // A silent answer stores the output without asking for a new response.
        val silent = a.outbound(GeminiLiveProtocol.toolResponseMessage("c1", "ask_thread", mapOf("status" to "started"), GeminiLiveProtocol.Scheduling.Silent))
        assertEquals(listOf("conversation.item.create"), silent.map { it.type() })
        val item = silent[0]["item"]!!.jsonObject
        assertEquals("function_call_output", item["type"]!!.jsonPrimitive.content)
        assertEquals("c1", item["call_id"]!!.jsonPrimitive.content)
        val output = Json.parseToJsonElement(item["output"]!!.jsonPrimitive.content).jsonObject
        assertEquals("started", output["status"]!!.jsonPrimitive.content)
        assertNull(output["scheduling"])
    }

    @Test fun answeredToolCallAsksForAResponse() {
        val a = QwenLiveAdapter()
        a.inbound("""{"type":"response.output_item.added","item":{"type":"function_call","call_id":"c2","name":"end_conversation"}}""")
        a.inbound("""{"type":"response.function_call_arguments.done","call_id":"c2","arguments":"{}"}""")
        val frames = a.outbound(GeminiLiveProtocol.toolResponseMessage("c2", "end_conversation", mapOf("status" to "ending"), null))
        assertEquals(listOf("conversation.item.create", "response.create"), frames.map { it.type() })
    }

    @Test fun speechAndTranscripts() {
        val a = QwenLiveAdapter()
        val pcm = byteArrayOf(5, 0, 6, 0)
        val audio = a.inbound("""{"type":"response.audio.delta","delta":"${Base64.getEncoder().encodeToString(pcm)}"}""").events.single() as GeminiLiveProtocol.ServerEvent.Audio
        assertArrayEquals(pcm, audio.pcm); assertEquals(24_000, audio.sampleRate)
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.OutputTranscription("Hi")), a.inbound("""{"type":"response.audio_transcript.delta","delta":"Hi"}""").events)
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.InputTranscription("Hello there")), a.inbound("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"Hello there"}""").events)
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.SetupComplete), a.inbound("""{"type":"session.updated","session":{}}""").events)
    }

    @Test fun userSpeechInterruptsAndDropsAPendingResponse() {
        val a = QwenLiveAdapter()
        a.inbound("""{"type":"response.created"}""")
        a.outbound(GeminiLiveProtocol.textTurnMessage("x")) // wants a response, held
        val speech = a.inbound("""{"type":"input_audio_buffer.speech_started"}""")
        assertEquals(listOf(GeminiLiveProtocol.ServerEvent.Interrupted), speech.events)
        assertTrue(a.inbound("""{"type":"response.done"}""").replies.isEmpty())
    }

    @Test fun failuresThrow() {
        for (text in listOf("""{"type":"error"}""", """{"type":"response.done","response":{"status":"failed"}}""")) {
            try { QwenLiveAdapter().inbound(text); fail() } catch (e: LiveWireException) { assertEquals(LiveWireException.Kind.ProviderFailure, e.kind) }
        }
    }

    @Test fun unknownAndMalformedAreIgnored() {
        val a = QwenLiveAdapter()
        assertTrue(a.inbound("not json").events.isEmpty())
        assertTrue(a.inbound("""{"type":"rate_limits.updated"}""").events.isEmpty())
        assertTrue(a.inbound("""{"foo":1}""").events.isEmpty())
    }

    @Test fun credentialMustBeModelStudio() {
        val ok = "wss://workspace.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen3.8-omni-flash-realtime"
        assertTrue(QwenLiveAdapter.isValidCredential(ok, "st-abc"))
        assertTrue(QwenLiveAdapter.isValidCredential("wss://w.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime", "st-abc"))
        assertFalse(QwenLiveAdapter.isValidCredential(ok, "sk-abc"))
        assertFalse(QwenLiveAdapter.isValidCredential(ok.replace("wss", "ws"), "st-abc"))
        assertFalse(QwenLiveAdapter.isValidCredential("wss://evil.example.com/api-ws/v1/realtime", "st-abc"))
        assertFalse(QwenLiveAdapter.isValidCredential("wss://x.cn-beijing.maas.aliyuncs.com.evil.com/api-ws/v1/realtime", "st-abc"))
        assertFalse(QwenLiveAdapter.isValidCredential("wss://x.cn-beijing.maas.aliyuncs.com/other", "st-abc"))
    }

    // --- token client ---

    private class Fake(val answer: (String, String) -> JsonObject) : DashboardRequest {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun request(method: String, path: String, profile: String, query: List<Pair<String, String>>, body: JsonObject?): JsonObject {
            calls += method to path; return answer(method, path)
        }
    }

    @Test fun qwenClientUsesItsOwnRoutes() = runBlocking {
        val fake = Fake { _, path ->
            if (path.endsWith("/status")) obj("""{"ok":true,"available":true,"model":"qwen-test"}""")
            else obj("""{"ok":true,"model":"qwen3.8-omni-flash-realtime","token":"st-x","provider":"qwen","voice":"Cherry","websocket_url":"wss://w.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime"}""")
        }
        val client = GeminiLiveTokenClient(fake, DirectLiveProvider.Qwen) { "p" }
        assertEquals(GeminiLiveAvailability.Available("qwen-test"), client.availability())
        val t = client.freshToken()
        assertTrue(t.isQwen); assertEquals("Cherry", t.voice)
        assertEquals("wss://w.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime", t.connectUrl) // no access_token in the URL
        assertEquals(listOf("GET" to "/api/plugins/conduit_push/qwen-live/status", "POST" to "/api/plugins/conduit_push/qwen-live/token"), fake.calls)
    }

    @Test fun otherProvidersCredentialIsRefused() {
        val gemini = obj("""{"ok":true,"model":"gemini-4-live","token":"t","websocket_url":"wss://g.example/ws"}""")
        try { GeminiLiveTokenClient.token(gemini, DirectLiveProvider.Qwen); fail() } catch (e: GeminiLiveTokenException) { assertEquals("Hermes returned an invalid Qwen Live token.", e.message) }
        val qwen = obj("""{"ok":true,"model":"qwen3.8-omni-flash-realtime","token":"st-1","websocket_url":"wss://w.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime"}""")
        try { GeminiLiveTokenClient.token(qwen); fail() } catch (e: GeminiLiveTokenException) { assertEquals("Hermes returned an invalid Gemini Live token.", e.message) }
        val wrongHost = obj("""{"ok":true,"model":"qwen3.8-omni-flash-realtime","token":"st-1","websocket_url":"wss://evil.example/api-ws/v1/realtime"}""")
        try { GeminiLiveTokenClient.token(wrongHost, DirectLiveProvider.Qwen); fail() } catch (e: GeminiLiveTokenException) { }
        val mislabeled = obj("""{"ok":true,"provider":"gemini","model":"qwen-x","token":"st-1","websocket_url":"wss://w.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime"}""")
        try { GeminiLiveTokenClient.token(mislabeled, DirectLiveProvider.Qwen); fail() } catch (e: GeminiLiveTokenException) { }
    }

    @Test fun qwenReasons() {
        assertEquals("Add a DashScope API key on your Hermes server.", GeminiLiveAvailability.Unavailable("no_api_key").userFacingReason(DirectLiveProvider.Qwen))
        assertEquals("Add a Gemini API key on your Hermes server.", GeminiLiveAvailability.Unavailable("no_api_key").userFacingReason)
        assertEquals("Qwen Live is not available on this Hermes server.", GeminiLiveAvailability.Unavailable(null).userFacingReason(DirectLiveProvider.Qwen))
        assertEquals("Qwen Live is not available on this Hermes server: quota", GeminiLiveAvailability.Unavailable("quota").userFacingReason(DirectLiveProvider.Qwen))
    }

    @Test fun noSearchInstructionsForQwen() {
        assertTrue("Google Search" in GeminiLiveInstructions.instructions())
        val q = GeminiLiveInstructions.instructions(search = LiveSearch.None)
        assertFalse("Google Search" in q); assertTrue("no web search" in q)
    }

    @Test fun aPhotoGoesToTheImageBufferAfterSomeAudioAndAsksForNoReply() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1)
        val photo = GeminiLiveProtocol.imageMessage(jpeg)
        val video = photo["realtimeInput"]!!.jsonObject["video"]!!.jsonObject
        assertEquals("image/jpeg", video["mimeType"]!!.jsonPrimitive.content)
        assertArrayEquals(jpeg, Base64.getDecoder().decode(video["data"]!!.jsonPrimitive.content))

        val a = QwenLiveAdapter()
        val first = a.outbound(photo)
        // Qwen takes a picture only after some audio: a moment of silence first.
        assertEquals(listOf("input_audio_buffer.append", "input_image_buffer.append"), first.map { it.type() })
        assertArrayEquals(jpeg, Base64.getDecoder().decode(first[1]["image"]!!.jsonPrimitive.content))
        assertEquals(listOf("input_image_buffer.append"), a.outbound(photo).map { it.type() })

        val spoken = QwenLiveAdapter().also { it.audio(byteArrayOf(1, 2)) }
        assertEquals(listOf("input_image_buffer.append"), spoken.outbound(photo).map { it.type() })
    }
}
