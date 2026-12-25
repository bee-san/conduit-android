package app.conduit.android.voice

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.calls.IncomingCalls
import app.conduit.android.data.ChatIds
import app.conduit.android.data.OutboxStorage
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.HermesCallRequest
import app.conduit.android.proto.Role
import app.conduit.android.push.DashboardRequest
import app.conduit.android.ui.ChatViewModel
import app.conduit.android.ui.FakeConnection
import app.conduit.android.voice.history.VoiceCallStore
import app.conduit.android.voice.history.VoiceHistoryApi
import app.conduit.android.voice.live.DirectLiveProvider
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LiveCallsTest {
    private val saves = CopyOnWriteArrayList<JsonObject>()
    private val storage = object : OutboxStorage {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun putSync(key: String, value: String): Boolean { map[key] = value; return true }
        override fun removeSync(key: String): Boolean { map.remove(key); return true }
    }
    private val plugin = DashboardRequest { _, path, _, _, body ->
        val answer = when (path) {
            VoiceHistoryApi.SESSIONS_PATH -> { saves += body!!; """{"ok":true,"session_id":"row","written":1}""" }
            VoiceHistoryApi.TAGS_PATH -> """{"ok":true,"tags":{"saved":{"kind":"call"}}}"""
            else -> """{"ok":true,"available":false}"""
        }
        Json.parseToJsonElement(answer).jsonObject
    }

    private inner class Host : LiveCallHost {
        override val prefs = VoicePrefs(RuntimeEnvironment.getApplication()).apply {
            voiceMode = VoiceMode.GeminiLive
            for (mode in VoiceMode.entries) mode.voiceGoesTo?.let { setLiveConsent(it, granted = true) }
        }
        override val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        override val store = VoiceCallStore(storage, { VoiceHistoryApi(plugin) }, { "home" }, { "default" })
        val made = mutableListOf<FakeVoiceCall>()
        var audioHeld = false
        var inBackground = false
        override fun dashboard() = "home"
        override fun createCall(viewModel: ChatViewModel, answered: AnsweredCall?, earlier: suspend () -> String) =
            FakeVoiceCall(earlier).also { made += it }
        override fun holdAudio(held: Boolean) { audioHeld = held }
        override fun runInBackground(running: Boolean) { inBackground = running }
    }

    private val host = Host()
    private val calls = LiveCalls(host)

    @After fun tearDown() {
        calls.end()
        host.saveScope.cancel()
    }

    private fun chat(stored: String = "chat", messages: List<ChatMessage> = listOf(ChatMessage("m", Role.User, "Hi"))) =
        ChatViewModel(FakeConnection(), ChatIds(live = "live-$stored", stored = stored), messages)

    private fun idle(ms: Long = 0) {
        // Compose sends these while the app runs; there is no composition here.
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun waitFor(what: String, met: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!met()) {
            assertTrue("timed out: $what", System.nanoTime() < deadline)
            idle()
            Thread.sleep(10)
        }
    }

    private fun begin(viewModel: ChatViewModel = chat()): Pair<LiveCall, FakeVoiceCall> {
        val call = calls.open(viewModel, ChatViewModelOwner())
        calls.start(call)
        idle()
        return call to host.made.last()
    }

    private fun texts(save: JsonObject) = save["turns"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }

    @Test fun `a live call goes on without its sheet and Classic doesn't`() {
        val (call, voice) = begin()
        assertTrue(host.audioHeld)
        assertTrue(host.inBackground)
        calls.minimise()
        assertTrue(call.isMinimised)
        assertTrue(voice.isActive)
        calls.restore()
        assertFalse(call.isMinimised)
        calls.end()

        host.prefs.voiceMode = VoiceMode.Classic
        val (classic, _) = begin()
        calls.minimise()
        assertFalse(classic.isMinimised)
        assertFalse("Classic only runs off screen when asked to", host.inBackground)
        calls.end()
        host.prefs.keepListeningWhenLocked = true
        begin()
        assertTrue(host.inBackground)
    }

    @Test fun `ending a call lets go of everything and saves it with its chat`() {
        val (_, voice) = begin()
        voice.transcript.heard("What's for dinner?")
        voice.transcript.replied("Soup.")
        calls.end()

        assertNull(calls.current)
        assertTrue(voice.released)
        assertFalse(host.audioHeld)
        assertFalse(host.inBackground)
        waitFor("the save") { saves.size == 1 }
        val save = saves.single()
        assertEquals("chat", save["chat_id"]!!.jsonPrimitive.content)
        assertEquals("gemini-live", save["engine"]!!.jsonPrimitive.content)
        assertEquals(listOf("What's for dinner?", "Soup."), texts(save))
    }

    @Test fun `a call from Hermes hands its chat what was said, unless a scheduled run placed it`() {
        for (scheduled in listOf(false, true)) {
            val ring = IncomingCalls.Ring(
                call = HermesCallRequest("ring_12345678", null, null, listOf("chat"), scheduled = scheduled),
                botName = "Hermes", sessionId = "chat", profile = null, dashboardId = "home", line = null, sentAtMillis = null,
            )
            val call = calls.open(chat(), ChatViewModelOwner(), AnsweredCall(ring, null, null))
            calls.start(call)
            host.made.last().transcript.heard("Thanks")
            calls.end()
            waitFor("the save") { saves.size == if (scheduled) 2 else 1 }
            assertEquals(if (scheduled) null else "ring_12345678", saves.last()["ring_id"]?.jsonPrimitive?.content)
            assertEquals("chat", saves.last()["chat_id"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `a call in a chat with nothing in it becomes a chat of its own`() {
        val (_, voice) = begin(chat(messages = emptyList()))
        voice.transcript.heard("Hello")
        calls.end()
        waitFor("the save") { saves.size == 1 }
        assertNull(saves.single()["chat_id"])
    }

    @Test fun `a call where nobody spoke, or with saving off, isn't saved`() {
        val (_, silent) = begin()
        silent.transcript.replied("Hello, how can I help?")
        calls.end()
        host.prefs.saveVoiceCalls = false
        val (_, off) = begin()
        off.transcript.heard("Keep this to yourself")
        calls.end()

        host.prefs.saveVoiceCalls = true
        val (_, last) = begin()
        last.transcript.heard("Save this")
        calls.end()
        waitFor("the last save") { saves.isNotEmpty() }
        assertEquals(listOf("Save this"), texts(saves.single()))
    }

    @Test fun `a running call's finished lines are kept on the phone`() {
        val (_, voice) = begin()
        voice.transcript.heard("First")
        voice.transcript.replied("still talk")
        idle(10_100)
        waitFor("the checkpoint") { storage.map["outbox"] != null }
        assertTrue("First" in storage.map["outbox"]!!)
        assertFalse("still talk" in storage.map["outbox"]!!)
        assertTrue("sent only once the call ends", saves.isEmpty())
    }

    @Test fun `voice in a saved call resumes it`() {
        val chat = chat("saved", listOf(ChatMessage("1", Role.User, "We talked about soup")))
        assertNull(calls.savedCall(chat))
        runBlocking { host.store.refresh("default") }
        assertEquals("saved", calls.savedCall(chat))

        val (_, voice) = begin(chat)
        val told = runBlocking { voice.earlier() }
        assertTrue(told, "User: We talked about soup" in told)
        voice.transcript.heard("And bread?")
        calls.end()
        waitFor("the save") { saves.size == 1 }
        assertEquals("saved", saves.single()["session_id"]!!.jsonPrimitive.content)
        assertNull(saves.single()["chat_id"])
        assertEquals(listOf("Voice call resumed", "And bread?"), texts(saves.single()))

        host.prefs.voiceMode = VoiceMode.GptLive
        assertEquals("saved", calls.savedCall(chat))
        host.prefs.voiceMode = VoiceMode.Classic
        assertNull("Classic has no call to resume", calls.savedCall(chat))
        host.prefs.voiceMode = VoiceMode.LocalLive
        assertNull("Local Live talks in the chat itself", calls.savedCall(chat))
    }

    @Test fun `a GPT-Live call is saved as one`() {
        host.prefs.voiceMode = VoiceMode.GptLive
        val (call, voice) = begin()
        assertTrue(call.canMinimise)
        voice.transcript.heard("Hello")
        calls.end()
        waitFor("the save") { saves.size == 1 }
        assertEquals("gpt-live", saves.single()["engine"]!!.jsonPrimitive.content)
    }

    @Test fun `taking back the provider's permission ends a call in its bar`() {
        val (_, voice) = begin()
        calls.minimise()
        host.prefs.setLiveConsent(DirectLiveProvider.Qwen, granted = false)
        idle()
        assertTrue("another provider's", voice.isActive)
        host.prefs.setLiveConsent(DirectLiveProvider.Gemini, granted = false)
        idle()
        assertNull(calls.current)
        assertTrue(voice.released)
    }

    @Test fun `a call still asking for permission has nothing to go on with`() {
        val viewModel = chat()
        calls.chatShown("screen", viewModel)
        val call = calls.open(viewModel, ChatViewModelOwner())
        assertFalse(call.canMinimise)
        idle(60_000)
        assertEquals("its clock starts with the call", 0, call.elapsedSeconds)
        calls.chatLeft("screen", viewModel, recreating = false)
        assertNull(calls.current)
    }

    @Test fun `without its service a call doesn't listen off screen`() {
        val (_, voice) = begin()
        host.inBackground = false
        calls.onServiceRefused()
        assertFalse("Conduit is on screen", voice.isMicrophonePaused)
        calls.onForegroundChanged(false)
        assertTrue(voice.isMicrophonePaused)
        calls.onForegroundChanged(true)
        assertTrue("asked for again", host.inBackground)

        voice.listen()
        calls.onForegroundChanged(false)
        assertFalse("the service runs this time", voice.isMicrophonePaused)
        calls.onServiceRefused()
        assertTrue("refused after Conduit left the screen", voice.isMicrophonePaused)
    }

    @Test fun `Classic doesn't listen off screen without the service either`() {
        host.prefs.voiceMode = VoiceMode.Classic
        host.prefs.keepListeningWhenLocked = true
        val (_, voice) = begin()
        calls.onServiceRefused()
        calls.onForegroundChanged(false)
        assertTrue(voice.isMicrophonePaused)
    }

    @Test fun `an answered call Android's call system doesn't show can't be forgotten either`() {
        val ring = IncomingCalls.Ring(
            call = HermesCallRequest("ring_12345678", null, null, listOf("chat")),
            botName = "Hermes", sessionId = "chat", profile = null, dashboardId = "home", line = null, sentAtMillis = null,
        )
        calls.start(calls.open(chat(), ChatViewModelOwner(), AnsweredCall(ring, null, null)))
        calls.onForegroundChanged(false)
        idle(Duration.ofMinutes(6).toMillis())
        assertNull(calls.current)
    }

    @Test fun `work begun on the sheet goes on when it is put away and stops with the call`() {
        val (call, _) = begin()
        var added = 0
        calls.launchDuring(call) { kotlinx.coroutines.delay(1_000); added++ }
        calls.minimise()
        idle(1_100)
        assertEquals(1, added)
        calls.launchDuring(call) { kotlinx.coroutines.delay(1_000); added++ }
        calls.end()
        idle(1_100)
        assertEquals(1, added)
    }

    @Test fun `the model hanging up ends the call`() {
        val (_, voice) = begin()
        voice.isActive = false
        waitFor("the end") { calls.current == null }
        assertFalse(host.audioHeld)
    }

    @Test fun `a failed call stays until it is dismissed`() {
        val (call, voice) = begin()
        calls.minimise()
        voice.state = VoiceState.Failed("No key")
        idle(1_000)
        assertSame(call, calls.current)
        // Its sheet, opened from the bar, isn't put away again: leaving it ends the call.
        calls.restore()
        calls.minimise()
        assertFalse(call.isMinimised)
    }

    @Test fun `only one call runs, and asking again in its chat keeps it`() {
        val viewModel = chat()
        val (call, voice) = begin(viewModel)
        assertSame(call, calls.open(viewModel, ChatViewModelOwner()))
        val other = calls.open(chat("other"), ChatViewModelOwner())
        assertSame(other, calls.current)
        assertTrue(voice.released)
        assertTrue("the new call has the microphone", host.audioHeld)
        calls.end(call)
        assertSame("a late end of the first one", other, calls.current)
    }

    @Test fun `an unattended call in the background ends after five silent minutes`() {
        val (_, voice) = begin()
        calls.onForegroundChanged(false)
        idle(Duration.ofMinutes(4).toMillis())
        voice.lastHeard = "still here"
        idle(Duration.ofMinutes(4).toMillis())
        assertNotNull(calls.current)
        idle(Duration.ofMinutes(2).toMillis())
        assertNull(calls.current)
    }

    @Test fun `a call on screen may stay silent`() {
        begin()
        calls.onForegroundChanged(false)
        calls.onForegroundChanged(true)
        idle(Duration.ofMinutes(20).toMillis())
        assertNotNull(calls.current)
    }

    @Test fun `Classic stops listening off screen unless it may go on`() {
        host.prefs.voiceMode = VoiceMode.Classic
        val (_, voice) = begin()
        calls.onForegroundChanged(false)
        assertTrue(voice.isMicrophonePaused)
        voice.listen()
        host.prefs.keepListeningWhenLocked = true
        calls.onForegroundChanged(false)
        assertFalse(voice.isMicrophonePaused)
    }

    @Test fun `a call's chat opened on top of itself keeps the sheet up`() {
        val viewModel = chat()
        calls.chatShown("first", viewModel)
        val (call, _) = begin(viewModel)
        calls.chatShown("second", viewModel)
        calls.chatLeft("first", viewModel, recreating = false)
        assertFalse(call.isMinimised)
        assertSame(viewModel, calls.chatOnScreen)

        calls.chatLeft("second", viewModel, recreating = true)
        assertFalse("only rotated", call.isMinimised)
        calls.chatShown("third", viewModel)
        calls.chatShown("other", chat("other"))
        calls.chatLeft("third", viewModel, recreating = false)
        assertTrue("another chat took its place", call.isMinimised)
    }

    @Test fun `leaving the chat ends a Classic conversation`() {
        host.prefs.voiceMode = VoiceMode.Classic
        val viewModel = chat()
        calls.chatShown("screen", viewModel)
        begin(viewModel)
        calls.chatLeft("screen", viewModel, recreating = false)
        assertNull(calls.current)
    }

    @Test fun `a forgotten dashboard's call ends and leaves nothing on the phone`() {
        val (call, voice) = begin()
        voice.transcript.heard("Private")
        voice.transcript.settle()
        idle(10_100)
        waitFor("the checkpoint") { storage.map["outbox"] != null }
        calls.discard("elsewhere")
        assertSame(call, calls.current)
        calls.discard("home")
        assertNull(calls.current)
        waitFor("the checkpoint to go") { storage.map["outbox"] == null }
        assertTrue(saves.isEmpty())
    }

    @Test fun `the call's chat is found by any of its ids`() {
        val (call, _) = begin()
        assertSame(call, calls.callFor(listOf("chat")))
        assertSame(call, calls.callFor(listOf("live-chat")))
        assertNull(calls.callFor(listOf("other")))
    }

    @Test fun `a chat's view models live until the last holder lets go`() {
        val owner = ChatViewModelOwner()
        var cleared = false
        owner.viewModelStore.put("vm", object : androidx.lifecycle.ViewModel() {
            override fun onCleared() { cleared = true }
        })
        owner.hold()
        val call = calls.open(chat(), owner)
        owner.release()
        assertFalse(cleared)
        calls.end(call)
        assertTrue(cleared)
    }
}
