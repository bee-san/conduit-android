package app.conduit.android.voice.live

import android.app.Application
import android.os.Looper
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.proto.ChatMessage
import app.conduit.android.push.DashboardRequest
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.util.concurrent.CopyOnWriteArrayList

/** A live call against a local WebSocket standing in for the provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GeminiLiveCallTest {
    private val server = MockWebServer()
    private val frames = CopyOnWriteArrayList<JsonObject>()
    private val hostPaths = mutableListOf<String>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private var consent = true
    private var hostHeld: CompletableDeferred<Unit>? = null

    private val host = DashboardRequest { _, path, _, _, _ ->
        hostPaths += path
        hostHeld?.await()
        val answer = when (path) {
            GeminiLiveTokenClient.STATUS_PATH -> """{"ok":true,"available":true}"""
            GeminiLiveTokenClient.TOKEN_PATH -> """{"ok":true,"token":"t","websocket_url":"wss://live.example/ws"}"""
            else -> "{}"
        }
        Json.parseToJsonElement(answer).jsonObject
    }

    private val controller by lazy {
        GeminiLiveConversationController(
            prefs = VoicePrefs(RuntimeEnvironment.getApplication()),
            tokens = GeminiLiveTokenClient(host) { "default" },
            chat = object : VoiceChatPort {
                override val updates: Flow<Pair<List<ChatMessage>, Boolean>> = emptyFlow()
                override fun send(text: String) = Unit
                override fun stop() = Unit
            },
            hasConsent = { consent },
            http = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/ws")).build())
            }.build(),
        )
    }

    @Before fun setUp() {
        // No microphone audio: only the frames under test reach the socket.
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(audioData: ByteArray, offsetInBytes: Int, sizeInBytes: Int, isBlocking: Boolean) = 0
            }
        }
        val provider = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = Json.parseToJsonElement(text).jsonObject
                if ("setup" in frame) {
                    webSocket.send("""{"setupComplete":{}}""")
                    sockets += webSocket
                }
                frames += frame
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }
        repeat(2) { server.enqueue(MockResponse().withWebSocketUpgrade(provider)) }
    }

    @After fun tearDown() {
        controller.release()
        server.shutdown()
        ShadowAudioRecord.clearSource()
    }

    private fun waitFor(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!met()) {
            assertTrue("timed out waiting for $what; frames=${frames.map { it.keys }}, state=${controller.state}", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun startCall() {
        controller.start()
        waitFor("the call") { controller.isActive && !controller.isConnecting }
        assertEquals(VoiceState.Listening, controller.state)
    }

    private fun JsonObject.note() = this["clientContent"]?.jsonObject?.get("turns")?.jsonArray?.single()?.jsonObject
        ?.get("parts")?.jsonArray?.single()?.jsonObject?.get("text")?.jsonPrimitive?.content

    @Test fun `nothing reaches the provider or asks for its credential without consent`() {
        consent = false
        controller.start()
        controller.listen()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(controller.isActive)
        assertEquals(VoiceState.Idle, controller.state)
        assertEquals(emptyList<String>(), hostPaths)
        assertEquals(0, server.requestCount)

        consent = true
        startCall()
        assertEquals(1, server.requestCount)
    }

    @Test fun `a call closed while it connects never reaches the provider`() {
        val held = CompletableDeferred<Unit>().also { hostHeld = it }
        controller.start()
        controller.close()
        held.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(GeminiLiveTokenClient.STATUS_PATH), hostPaths)
        assertEquals(0, server.requestCount)
    }

    @Test fun `a connection that never got the photo isn't told it saw it`() {
        startCall()
        // The user is talking, so the note waits, and the provider moves the call to a new connection.
        sockets[0].send("""{"serverContent":{"inputTranscription":{"text":"look"}}}""")
        waitFor("the user's words") { controller.lastHeard == "look" }
        controller.sharePhoto(byteArrayOf(1))
        sockets[0].send("""{"goAway":{"timeLeft":"1s"}}""")
        waitFor("the new connection") { sockets.size == 2 }
        sockets[1].send("""{"serverContent":{"turnComplete":true}}""")
        waitFor("the note") { frames.any { it.note() != null } }
        assertEquals(GeminiLiveInstructions.pendingPictureNotice(SharedPictureKind.PHOTO), frames.firstNotNullOf { it.note() })
    }

    @Test fun `a photo is shown to the model with a quiet note that it can see it`() {
        startCall()
        controller.sharePhoto(byteArrayOf(1, 2, 3))
        waitFor("the photo and its note") { frames.size >= 3 }
        assertEquals("AQID", frames[1]["realtimeInput"]!!.jsonObject["video"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals(GeminiLiveInstructions.PHOTO_SEEN_NOTICE, frames[2].note())
        assertEquals("false", frames[2]["clientContent"]!!.jsonObject["turnComplete"]!!.jsonPrimitive.content)
    }

    @Test fun `a photo with no copy for the model is announced as one only Hermes sees`() {
        startCall()
        controller.sharePhoto(null)
        waitFor("the note") { frames.size >= 2 }
        assertEquals(GeminiLiveInstructions.pendingPictureNotice(SharedPictureKind.PHOTO), frames[1].note())
    }
}
