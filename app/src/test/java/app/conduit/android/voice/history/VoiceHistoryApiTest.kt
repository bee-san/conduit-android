package app.conduit.android.voice.history

import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import app.conduit.android.voice.VoiceMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** One request the plugin was asked. */
internal data class VoiceRequest(
    val method: String,
    val path: String,
    val profile: String,
    val query: List<Pair<String, String>>,
    val body: JsonObject?,
)

/** The plugin's voice routes, answering with [answer]. */
internal class FakeVoiceHost(var answer: (VoiceRequest) -> String) : DashboardRequest {
    val requests = mutableListOf<VoiceRequest>()
    val saves get() = requests.filter { it.path == VoiceHistoryApi.SESSIONS_PATH }.map { it.body!! }

    override suspend fun request(
        method: String,
        path: String,
        profile: String,
        query: List<Pair<String, String>>,
        body: JsonObject?,
    ): JsonObject {
        val asked = VoiceRequest(method, path, profile, query, body)
        requests += asked
        return Json.parseToJsonElement(answer(asked)).jsonObject
    }
}

internal fun turn(index: Int, text: String = "line $index", isUser: Boolean = index % 2 == 0) =
    VoiceTranscriptTurn(index, isUser, text, at = 100.0 + index)

class VoiceHistoryApiTest {
    private fun save(turns: List<VoiceTranscriptTurn> = listOf(turn(0), turn(1))) =
        VoiceTranscriptSave(callId = "call-1", engine = VoiceCallEngine.GeminiLive, turns = turns)

    @Test fun `a call is sent to its profile's route with its turns`() = runBlocking {
        val host = FakeVoiceHost { """{"ok":true,"session_id":"row","written":2}""" }
        val result = VoiceHistoryApi(host).save(save().copy(title = "Dinner"), "work")

        assertEquals(VoiceSaveResult("row", null), result)
        val asked = host.requests.single()
        assertEquals("POST", asked.method)
        assertEquals("/api/plugins/conduit_push/voice/sessions", asked.path)
        assertEquals("work", asked.profile)
        assertEquals(
            Json.parseToJsonElement(
                """{"call_id":"call-1","engine":"gemini-live","title":"Dinner","turns":[
                    {"index":0,"role":"user","text":"line 0","at":100.0},
                    {"index":1,"role":"assistant","text":"line 1","at":101.0}]}""",
            ),
            asked.body,
        )
    }

    @Test fun `a call names its chat and its ring only when it continues no row`() = runBlocking {
        val host = FakeVoiceHost { """{"ok":true,"chat_id":"tip","written":2}""" }
        val api = VoiceHistoryApi(host)
        val attached = save().copy(chatId = "chat", ringId = "ring")

        assertEquals(VoiceSaveResult(null, "tip"), api.save(attached, "default"))
        assertEquals("chat", host.saves[0]["chat_id"]?.jsonPrimitive?.content)
        assertEquals("ring", host.saves[0]["ring_id"]?.jsonPrimitive?.content)

        api.save(attached.copy(sessionId = "row"), "default")
        assertEquals("row", host.saves[1]["session_id"]?.jsonPrimitive?.content)
        assertFalse("chat_id" in host.saves[1])
        assertFalse("ring_id" in host.saves[1])
    }

    @Test fun `a long call goes in parts and the rest append to the first one's row`() = runBlocking {
        val host = FakeVoiceHost { """{"ok":true,"session_id":"row","written":1}""" }
        VoiceHistoryApi(host).save(save((0 until 1_001).map { turn(it) }).copy(title = "Long"), "default")

        assertEquals(listOf(500, 500, 1), host.saves.map { it["turns"]!!.jsonArray.size })
        assertEquals(listOf(null, "row", "row"), host.saves.map { it["session_id"]?.jsonPrimitive?.content })
        assertEquals(listOf("Long", null, null), host.saves.map { it["title"]?.jsonPrimitive?.content })
    }

    @Test fun `every part of a long call in a chat names the chat, which is what the host files it by`() = runBlocking {
        val host = FakeVoiceHost { """{"ok":true,"session_id":null,"chat_id":"chat","written":1}""" }
        val long = save((0 until 501).map { turn(it) }).copy(chatId = "chat", ringId = "ring")
        assertEquals(VoiceSaveResult(null, "chat"), VoiceHistoryApi(host).save(long, "default"))

        assertEquals(listOf("chat", "chat"), host.saves.map { it["chat_id"]?.jsonPrimitive?.content })
        assertEquals(listOf("call-1", "call-1"), host.saves.map { it["call_id"]?.jsonPrimitive?.content })
        // The host skips a turn it has by its index.
        assertEquals("500", host.saves[1]["turns"]!!.jsonArray.single().jsonObject["index"]!!.jsonPrimitive.content)
    }

    @Test fun `parts stay under the host's size too`() {
        val turns = (0 until 4).map { turn(it, "é".repeat(100)) }
        val size = turns[0].payload().toString().toByteArray().size + 1
        assertEquals(listOf(2, 2), VoiceHistoryApi.parts(turns, maxBytes = size * 2 + 10).map { it.size })
        // One turn over the limit still goes, alone.
        assertEquals(listOf(1, 1, 1, 1), VoiceHistoryApi.parts(turns, maxBytes = 10).map { it.size })
    }

    @Test fun `the host's refusals say what to do with the call`() = runBlocking {
        suspend fun failure(status: Int): Throwable? = runCatching {
            VoiceHistoryApi { _, _, _, _, _ -> throw DashboardHttpException(status, "no") }.save(save(), "default")
        }.exceptionOrNull()

        for (status in listOf(404, 405, 501)) assertTrue(failure(status) is VoiceHistoryException.CannotSave)
        assertTrue(failure(409) is VoiceHistoryException.Busy)
        assertTrue(failure(422) is VoiceHistoryException.RowUnavailable)
        assertEquals(500, (failure(500) as DashboardHttpException).status)
    }

    @Test fun `an answer without a count is not a save`() = runBlocking {
        try {
            VoiceHistoryApi(FakeVoiceHost { """{"ok":true,"session_id":"row"}""" }).save(save(), "default")
            fail("expected a malformed answer")
        } catch (_: VoiceHistoryException.Malformed) {
        }
    }

    @Test fun `tags name the saved call rows and the calls kept with chats`() = runBlocking {
        val host = FakeVoiceHost {
            """{"ok":true,"tags":{"row":{"kind":"call","engine":"gemini-live"},"mine":{"kind":"classic"},"job":{"kind":"job"},"odd":3},
                "chat_calls":[{"call_id":"c1","chat_id":"tip","started_at":100.5,"ended_at":160.0},
                              {"call_id":"c2","chat_id":"tip","started_at":200.0,"ended_at":150.0},
                              {"chat_id":"tip","started_at":1.0}],
                "chat_chains":{"tip":["root","tip"]}}"""
        }
        val tags = VoiceHistoryApi(host).tags("work")

        assertEquals(setOf("row"), tags.callRows)
        assertEquals(
            listOf(VoiceHostChatCall("c1", "tip", 100.5, 160.0), VoiceHostChatCall("c2", "tip", 200.0, 200.0)),
            tags.chatCalls,
        )
        assertEquals(mapOf("tip" to listOf("root", "tip")), tags.chatChains)
    }

    @Test fun `a chat's call is read by both ids and only that call is returned`() = runBlocking {
        val host = FakeVoiceHost {
            """{"ok":true,"calls":[
                {"call_id":"other","turns":[{"role":"user","text":"not this one"}]},
                {"call_id":"c1","engine":"grok-live","turns":[{"role":"user","text":" Hi "},{"role":"assistant","text":"Hello"},{"role":"tool","text":"x"},{"role":"user","text":" "}]}]}"""
        }
        val api = VoiceHistoryApi(host)
        assertEquals(
            VoiceChatCall("c1", VoiceCallEngine.GrokLive, listOf(VoiceResumeTurn(true, "Hi"), VoiceResumeTurn(false, "Hello"))),
            api.chatCall("tip", "c1", "default"),
        )
        assertEquals(listOf("chat_id" to "tip", "call_id" to "c1"), host.requests.single().query)
        assertNull(api.chatCall("tip", "gone", "default"))
    }

    @Test fun `a stored summary needs its text and what it covers`() = runBlocking {
        val host = FakeVoiceHost { """{"ok":true,"available":true,"text":"They cooked.","covers":14}""" }
        val api = VoiceHistoryApi(host)
        assertEquals(VoiceResumeSummary("They cooked.", 14), api.summary("row", "default"))
        host.answer = { """{"ok":true,"available":false}""" }
        assertNull(api.summary("row", "default"))
        host.answer = { """{"ok":true,"available":true,"text":"x","covers":0}""" }
        assertNull(api.summary("row", "default"))
    }

    @Test fun `every live mode has the engine name the plugin takes`() {
        assertNull(VoiceCallEngine.of(VoiceMode.Classic))
        val known = setOf("gemini-live", "qwen-live", "gpt-live", "grok-live", "local-live")
        VoiceMode.entries.filter { it != VoiceMode.Classic }.forEach { mode ->
            assertTrue("$mode", VoiceCallEngine.of(mode)?.wire in known)
        }
    }
}
