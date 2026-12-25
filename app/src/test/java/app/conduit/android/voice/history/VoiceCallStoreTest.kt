package app.conduit.android.voice.history

import app.conduit.android.data.OutboxStorage
import app.conduit.android.net.DashboardHttpException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallStoreTest {
    private class MapStorage : OutboxStorage {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun putSync(key: String, value: String): Boolean { map[key] = value; return true }
        override fun removeSync(key: String): Boolean { map.remove(key); return true }
    }

    private val storage = MapStorage()
    private var dashboard: String? = "home"
    private var clock = 10_000L
    private val asked = mutableListOf<String>()
    private var oneshot: String? = "Dinner plans"
    private var savesByItself = true
    private var onTitle: () -> Unit = {}
    private val host = FakeVoiceHost { SAVED }
    private val store = newStore()

    private fun newStore() = VoiceCallStore(
        storage = storage,
        api = { VoiceHistoryApi(host) },
        dashboard = { dashboard },
        profile = { "default" },
        oneshot = { task, _, _, _, _ -> asked += task; onTitle(); oneshot },
        savesByItself = { savesByItself },
        now = { clock },
    )

    private fun call(
        id: String,
        chatId: String? = null,
        sessionId: String? = null,
        dashboard: String = "home",
        queuedAt: Long = clock,
    ) = QueuedVoiceCall(
        dashboard = dashboard,
        profile = "default",
        save = VoiceTranscriptSave(id, VoiceCallEngine.GeminiLive, listOf(turn(0), turn(1)), sessionId, chatId, ringId = chatId?.let { "ring" }),
        queuedAt = queuedAt,
        link = chatId?.let { VoiceCallLink(id, dashboard, "default", listOf(it), startedAt = 5_000, endedAt = 9_000) },
    )

    private suspend fun finish(call: QueuedVoiceCall) = store.finish(call.save.callId, call)

    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content

    @Test fun `a call that ends is saved and leaves the device`() = runBlocking {
        store.begin("a")
        store.checkpoint(call("a"))
        assertTrue("queued while it runs", storage.map.isNotEmpty())
        assertTrue("nothing is sent during a call", host.requests.isEmpty())

        finish(call("a"))

        assertEquals("Dinner plans", host.saves.single().text("title"))
        assertEquals(0, store.saves.value.pending)
        assertNull(storage.map["outbox"])
        assertEquals("row", store.savedCall(setOf("row"), "default"))
        assertNull("another profile's row", store.savedCall(setOf("row"), "work"))
    }

    @Test fun `a call without a title from Hermes gets its date`() = runBlocking {
        oneshot = null
        finish(call("a"))
        assertTrue(host.saves.single().text("title")!!.startsWith("Voice call"))
    }

    @Test fun `a chat's call is linked to it, with no title asked`() = runBlocking {
        host.answer = { """{"ok":true,"chat_id":"tip","written":2}""" }
        finish(call("a", chatId = "chat"))

        assertTrue(asked.isEmpty())
        val link = store.linksFor(setOf("chat"), "default").single()
        assertEquals(listOf("chat", "tip"), link.chatIds)
        assertNull(link.rowId)
        assertTrue(store.linksFor(setOf("tip"), "default").isNotEmpty())
        assertTrue(store.linksFor(setOf("chat"), "work").isEmpty())
        dashboard = "other"
        assertTrue(store.linksFor(setOf("chat"), "default").isEmpty())
    }

    @Test fun `a call waits on the device while the host can't take it`() = runBlocking {
        host.answer = { throw DashboardHttpException(404, "no route") }
        finish(call("a"))
        assertEquals(1, store.saves.value.pending)
        assertTrue(store.saves.value.blocked)

        // Conduit is started again and the plugin was updated.
        host.answer = { SAVED }
        val restarted = newStore()
        restarted.drain()
        assertEquals("its title is asked for once", 1, asked.size)
        assertEquals("a", host.saves.last().text("call_id"))
        assertEquals(VoiceSavesState(), restarted.saves.value)
    }

    @Test fun `one refused call doesn't hold up the ones behind it`() = runBlocking {
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("bad"))
        finish(call("good"))
        host.requests.clear()

        host.answer = { if (it.body!!.text("call_id") == "bad") throw DashboardHttpException(413, "too large") else SAVED }
        store.drain()
        assertEquals(listOf("bad", "good"), host.saves.map { it.text("call_id") })
        assertEquals(1, store.saves.value.pending)
    }

    @Test fun `an unreachable host is asked once, not once per call`() = runBlocking {
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("a"))
        finish(call("b"))
        host.requests.clear()
        store.drain()
        assertEquals(1, host.requests.size)
        assertEquals(2, store.saves.value.pending)
    }

    @Test fun `a call whose chat is gone becomes a row of its own`() = runBlocking {
        host.answer = { if (it.body!!.text("chat_id") != null) throw DashboardHttpException(422, "gone") else SAVED }
        finish(call("a", chatId = "chat"))

        val (first, second) = host.saves
        assertEquals("chat", first.text("chat_id"))
        assertNull(second.text("chat_id"))
        assertNull(second.text("ring_id"))
        assertNotEquals("a", second.text("call_id"))
        assertEquals("Dinner plans", second.text("title"))
        assertEquals(0, store.saves.value.pending)
        assertTrue(store.linksFor(setOf("chat"), "default").isEmpty())
    }

    @Test fun `a resumed call appends to its row without a title`() = runBlocking {
        finish(call("a", sessionId = "row"))
        assertEquals("row", host.saves.single().text("session_id"))
        assertNull(host.saves.single().text("title"))
    }

    @Test fun `a call is only sent to its own dashboard`() = runBlocking {
        dashboard = "other"
        finish(call("a"))
        assertTrue(host.requests.isEmpty())
        assertEquals("counted where it can be saved", 0, store.saves.value.pending)
        dashboard = "home"
        store.publish()
        assertEquals(1, store.saves.value.pending)
        store.drain()
        assertEquals(1, host.saves.size)
    }

    @Test fun `nothing is sent while another call runs`() = runBlocking {
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("a"))
        host.requests.clear()
        host.answer = { SAVED }

        store.begin("b")
        store.drain()
        assertTrue(host.requests.isEmpty())
        store.finish("b", null)
        store.drain()
        assertEquals(1, host.saves.size)
    }

    @Test fun `an earlier call's end doesn't stop a newer one`() = runBlocking {
        store.begin("b")
        finish(call("a"))
        assertTrue("b still runs", host.requests.isEmpty())
    }

    @Test fun `a call that isn't to be saved leaves nothing behind`() = runBlocking {
        store.begin("a")
        store.checkpoint(call("a"))
        store.finish("a", null)
        assertTrue(host.requests.isEmpty())
        assertNull(storage.map["outbox"])
    }

    @Test fun `with saving off a waiting call leaves the device only by Save Now`() = runBlocking {
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("a"))
        // One more was running when Conduit was closed.
        store.begin("b")
        store.checkpoint(call("b"))
        host.answer = { if (it.path == VoiceHistoryApi.TAGS_PATH) """{"ok":true,"tags":{}}""" else SAVED }
        host.requests.clear()
        asked.clear()

        savesByItself = false
        val restarted = newStore()
        restarted.refresh("default")
        restarted.drain()
        restarted.finish("c", null)
        assertTrue("no transcript", host.saves.isEmpty())
        assertTrue("and none to the model for a title", asked.isEmpty())
        assertEquals("both are still offered", 2, restarted.saves.value.pending)

        restarted.saveNow()
        assertEquals(listOf("a", "b"), host.saves.map { it.text("call_id") })
        assertEquals(0, restarted.saves.value.pending)
    }

    @Test fun `turning saving off stops the retry that is under way`() = runBlocking {
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("a", sessionId = "row"))
        finish(call("b"))
        finish(call("c", sessionId = "row"))
        host.requests.clear()
        host.answer = { SAVED }

        onTitle = { savesByItself = false }
        val restarted = newStore()
        restarted.drain()
        assertEquals("b's title was being made", listOf("a"), host.saves.map { it.text("call_id") })
        assertEquals(2, restarted.saves.value.pending)

        savesByItself = true
        restarted.drain()
        assertEquals(listOf("a", "b", "c"), host.saves.map { it.text("call_id") })
    }

    @Test fun `turning saving off while the chat is found gone sends no words for a title`() = runBlocking {
        host.answer = {
            savesByItself = false
            throw DashboardHttpException(422, "gone")
        }
        finish(call("a", chatId = "chat"))
        assertEquals(1, host.saves.size)
        assertTrue(asked.isEmpty())
        assertEquals(1, store.saves.value.pending)
    }

    @Test fun `turning saving off stops a long call between two of its parts`() = runBlocking {
        host.answer = { savesByItself = false; SAVED }
        val long = call("a").let { it.copy(save = it.save.copy(turns = (0 until 501).map { i -> turn(i) }, title = "Long")) }
        finish(long)
        assertEquals(1, host.saves.size)
        assertEquals("the rest still waits", 1, store.saves.value.pending)
        host.answer = { SAVED }
        store.saveNow()
        assertEquals("the host skips the turns it has", 3, host.saves.size)
        assertEquals(0, store.saves.value.pending)
    }

    @Test fun `Save Now sends the calls Settings counts, not another profile's`() = runBlocking {
        savesByItself = false
        store.checkpoint(call("mine"))
        store.checkpoint(call("work").copy(profile = "work"))
        assertEquals(1, store.saves.value.pending)
        store.saveNow()
        assertEquals(listOf("mine"), host.saves.map { it.text("call_id") })
        assertNull(store.saves.value.result)
        savesByItself = true
        store.drain()
        assertEquals("work", host.requests.last().profile)
    }

    @Test fun `a removed dashboard's calls leave the device`() = runBlocking {
        host.answer = { """{"ok":true,"chat_id":"chat","written":2}""" }
        finish(call("a", chatId = "chat"))
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("b"))
        store.forgetDashboard("home")
        assertNull(storage.map["outbox"])
        assertTrue(store.links.value.isEmpty())
    }

    @Test fun `calls are dropped after a week and the newest twenty are kept`() = runBlocking {
        dashboard = "other"
        finish(call("old"))
        clock += VoiceCallStore.MAXIMUM_AGE_MS + 1
        repeat(21) { finish(call("c$it")) }
        dashboard = "home"
        store.publish()
        assertEquals(VoiceCallStore.MAXIMUM_QUEUED, store.saves.value.pending)
        store.drain()
        assertFalse(host.saves.any { it.text("call_id") in setOf("old", "c0") })
    }

    @Test fun `an old call goes without a host to ask, and is never sent late`() = runBlocking {
        host.answer = { throw DashboardHttpException(500, "down") }
        finish(call("old"))
        host.requests.clear()
        clock += VoiceCallStore.MAXIMUM_AGE_MS + 1
        val offline = VoiceCallStore(storage, api = { null }, dashboard = { null }, profile = { "default" }, now = { clock })
        assertTrue(offline.links.value.isEmpty())
        assertNull("read when Conduit starts", storage.map["outbox"])

        // One that was running all week drops it as well.
        store.drain()
        assertTrue(host.requests.isEmpty())
        assertEquals(0, store.saves.value.pending)
    }

    @Test fun `calls other devices made get their cards here`() = runBlocking {
        host.answer = {
            """{"ok":true,"tags":{"row":{"kind":"call"}},
                "chat_calls":[{"call_id":"c1","chat_id":"tip","started_at":100.0,"ended_at":160.0}],
                "chat_chains":{"tip":["root","tip"]}}"""
        }
        store.refresh("default")
        val link = store.linksFor(setOf("root"), "default").single()
        assertEquals(100_000L to 160_000L, link.startedAt to link.endedAt)
        assertEquals("tip", link.chatIds.last())
        assertEquals("row", store.savedCall(setOf("x", "row"), "default"))

        host.requests.clear()
        store.refreshOnce("default")
        assertTrue("already read", host.requests.isEmpty())
        store.refreshOnce("work")
        assertEquals("work", host.requests.single().profile)
    }

    @Test fun `a chat that was compressed keeps its call's card and the transcript is read by its newest id`() = runBlocking {
        host.answer = { """{"ok":true,"chat_id":"chat","written":2}""" }
        finish(call("c1", chatId = "chat"))
        host.answer = {
            """{"ok":true,"tags":{},"chat_calls":[{"call_id":"c1","chat_id":"tip","started_at":5.0,"ended_at":9.0}],"chat_chains":{"tip":["chat","tip"]}}"""
        }
        store.refresh("default")
        val link = store.linksFor(setOf("chat"), "default").single()

        host.answer = { """{"ok":true,"calls":[{"call_id":"c1","turns":[{"role":"user","text":"Hi"}]}]}""" }
        assertEquals("Hi", store.transcript(link)!!.turns.single().text)
        assertEquals("tip", host.requests.last().query.first().second)
    }

    @Test fun `a long saved call is summarized once and the summary is kept`() = runBlocking {
        val turns = (0 until 40).map { VoiceResumeTurn(it % 2 == 0, "line $it") }
        host.answer = { if (it.method == "GET") """{"ok":true,"available":false}""" else """{"ok":true}""" }
        oneshot = "They planned dinner."

        val context = store.resumeContext("row", "default", turns)
        assertEquals("They planned dinner.", context.summary)
        assertEquals(turns.drop(30), context.recent)
        val stored = host.requests.last()
        assertEquals("POST" to VoiceHistoryApi.SUMMARY_PATH, stored.method to stored.path)
        assertEquals("30", stored.body!!.text("covers"))
    }

    @Test fun `a summary the host couldn't read isn't replaced`() = runBlocking {
        val turns = (0 until 40).map { VoiceResumeTurn(it % 2 == 0, "line $it") }
        host.answer = { throw DashboardHttpException(500, "down") }
        store.resumeContext("row", "default", turns)
        assertEquals(listOf("GET"), host.requests.map { it.method })
    }

    @Test fun `Save Now says why a call is still waiting`() = runBlocking {
        host.answer = { throw DashboardHttpException(409, "compacting") }
        finish(call("a"))
        store.saveNow()
        assertEquals("Nothing saved. Hermes is busy with that conversation. Try again in a moment.", store.saves.value.result)
        // The host was reached, so its answer isn't called a lost connection; the call is kept.
        for (odd in listOf<(VoiceRequest) -> String>({ "{}" }, { throw DashboardHttpException(422, "gone") })) {
            host.answer = odd
            store.saveNow()
            assertEquals("Nothing saved. The dashboard answered unexpectedly. Try again.", store.saves.value.result)
        }
        host.answer = { SAVED }
        store.saveNow()
        assertEquals(VoiceSavesState(), store.saves.value)
    }

    private companion object {
        const val SAVED = """{"ok":true,"session_id":"row","written":2}"""
    }
}
