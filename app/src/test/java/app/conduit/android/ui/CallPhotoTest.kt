package app.conduit.android.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.ChatIds
import app.conduit.android.launch.ScreenQuestionStore
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.proto.ChatMessage
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.live.FakeGptLiveHost
import app.conduit.android.voice.live.FakeGptLivePeer
import app.conduit.android.voice.live.GptLiveClient
import app.conduit.android.voice.live.GptLiveConversationController
import app.conduit.android.voice.live.LiveVoicePhotoFrame
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallPhotoTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val store = ScreenQuestionStore()

    /** Noise, the hardest picture to compress. */
    private fun photo(width: Int, height: Int): Bitmap {
        val random = Random(1)
        return Bitmap.createBitmap(IntArray(width * height) { random.nextInt() or (0xFF shl 24) }, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun chat(ids: ChatIds) = ChatViewModel(
        connection = FakeConnection(),
        ids = ids,
        screenQuestions = store,
        dashboardIdProvider = { "dash" },
    )

    private fun stagedFiles() = listOf("camera", "attachments")
        .flatMap { File(context.cacheDir, it).listFiles().orEmpty().toList() }.toSet()

    @Test fun `the photo waits on the call's chat for its next turn`() {
        val failure = runBlocking { addCallPhoto(context, photo(64, 48), chat(ChatIds(live = "live", stored = "stored")), live = null) }
        assertNull(failure)
        val waiting = store.pendingFor("stored", "dash")!!
        assertEquals(SharedPictureKind.PHOTO, waiting.kind)
        val saved = BitmapFactory.decodeFile(File(URI(waiting.attachment.uri)).path)
        assertEquals(64 to 48, saved.width to saved.height)
        AttachmentStaging.delete(waiting.attachment)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `a GPT-Live call is told once that Hermes has the photo`() = runTest {
        val port = object : VoiceChatPort {
            override val updates = flowOf(emptyList<ChatMessage>() to false)
            override fun send(text: String) = Unit
            override fun stop() = Unit
        }
        lateinit var peer: FakeGptLivePeer
        val call = GptLiveConversationController(
            VoicePrefs(context), GptLiveClient(FakeGptLiveHost()) { "default" }, port,
            hasConsent = { true },
            makePeer = { listener -> FakeGptLivePeer(listener).also { peer = it } },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
            now = { currentTime },
        )
        try {
            call.start()
            peer.started()
            val failure = runBlocking { addCallPhoto(context, photo(64, 48), chat(ChatIds(live = "live", stored = "stored")), call) }
            assertNull(failure)
            advanceTimeBy(5_000)
            val notes = peer.appended("session.thinking.append").filter { "took a photo" in it }
            assertEquals(1, notes.size)
            assertTrue("You can't see it, but Hermes can" in notes.single())
        } finally {
            // A call left running would keep the test's clock going for good.
            call.release()
        }
        AttachmentStaging.delete(store.pendingFor("stored", "dash")!!.attachment)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `a photo leaves with the user's question and not with one GPT-Live opens with`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val connection = FakeConnection()
        val chat = ChatViewModel(
            connection, ChatIds(live = "live", stored = "stored"), ioDispatcher = dispatcher,
            screenQuestions = store, dashboardIdProvider = { "dash" },
        )
        assertNull(runBlocking { addCallPhoto(context, photo(64, 48), chat, live = null) })
        val photo = store.pendingFor("stored", "dash")!!.attachment
        lateinit var peer: FakeGptLivePeer
        val call = GptLiveConversationController(
            VoicePrefs(context), GptLiveClient(FakeGptLiveHost().apply { answerFrameless() }) { "default" }, ChatVoicePort(chat),
            hasConsent = { true },
            makePeer = { listener -> FakeGptLivePeer(listener).also { peer = it } },
            scope = CoroutineScope(dispatcher),
            now = { currentTime },
        )
        fun delegate(id: String) = peer.listener.onMessage(
            """{"type":"delegation.created","item":{"type":"delegation","target":"client","id":"$id","content":[{"type":"input_text","text":"describe the photo"}]}}""",
        )
        try {
            call.start()
            peer.started()
            delegate("d1")
            advanceTimeBy(10_000)
            assertTrue(connection.sendCalls.isEmpty())
            assertEquals(photo, store.pendingFor("stored", "dash")?.attachment)

            peer.listener.onMessage("""{"type":"turn.done","turn":{"role":"user","transcript":"What is this?"}}""")
            delegate("d2")
            advanceTimeBy(1_000)
            assertEquals("What is this?", connection.sendCalls.single().second)
            assertEquals(1, connection.sendImages.single().size)
            assertNull(store.pendingFor("stored", "dash"))
        } finally {
            call.release()
            Dispatchers.resetMain()
        }
        AttachmentStaging.delete(photo)
    }

    @Test fun `a chat with no session yet keeps nothing and says why`() {
        val before = stagedFiles()
        val failure = runBlocking { addCallPhoto(context, photo(64, 48), chat(ChatIds(live = null, stored = "")), live = null) }
        assertEquals("The photo goes to the call's chat. Ask for something first, so the call has a chat, then add it.", failure)
        assertTrue(store.pendingScreenshots.value.isEmpty())
        assertEquals(before, stagedFiles())
    }

    @Test fun `a call closed while the photo saves leaves no file`() {
        val before = stagedFiles()
        runBlocking {
            launch(start = CoroutineStart.UNDISPATCHED) {
                addCallPhoto(context, photo(800, 600), chat(ChatIds(live = "live", stored = "stored")), live = null)
            }.cancelAndJoin()
        }
        assertTrue(store.pendingScreenshots.value.isEmpty())
        assertEquals(before, stagedFiles())
    }

    @Test fun `a photo cut short by a full disk counts as failed`() {
        val disk = object : OutputStream() {
            var room = 20_000
            override fun write(byte: Int) {
                if (--room < 0) throw IOException("No space left on device")
            }
        }
        assertThrows(IllegalStateException::class.java) { writePhoto(photo(800, 600), disk) }
        assertTrue("the write stopped halfway", disk.room < 0)
    }

    @Test fun `an unexpected error keeps the call and says the photo wasn't saved`() {
        val before = stagedFiles()
        // compress() throws IllegalStateException for it.
        val gone = photo(64, 48).apply { recycle() }
        val failure = runBlocking { addCallPhoto(context, gone, chat(ChatIds(live = "live", stored = "stored")), live = null) }
        assertEquals("Conduit couldn't save the photo. Try again.", failure)
        assertTrue(store.pendingScreenshots.value.isEmpty())
        assertEquals(before, stagedFiles())
    }

    @Test fun `a camera that couldn't start isn't ready`() {
        val answers = mutableListOf<Boolean>()
        val start = SettableFuture.create<Void?>()
        onCameraStarted(start, Runnable::run) { answers += it }
        assertTrue(answers.isEmpty())
        start.setException(IllegalStateException("no camera"))
        assertEquals(listOf(false), answers)
        onCameraStarted(Futures.immediateFuture(null), Runnable::run) { answers += it }
        assertEquals(listOf(false, true), answers)
    }

    @Test fun `the model's copy fits the providers' limits and is never enlarged`() {
        val large = LiveVoicePhotoFrame.jpeg(photo(1600, 1200))!!
        assertTrue(large.size <= LiveVoicePhotoFrame.MAXIMUM_BYTES)
        val shown = BitmapFactory.decodeByteArray(large, 0, large.size)
        assertTrue(shown.width <= 1280)
        assertEquals(4f / 3f, shown.width.toFloat() / shown.height, 0.01f)

        val small = LiveVoicePhotoFrame.jpeg(photo(40, 80))!!
        val same = BitmapFactory.decodeByteArray(small, 0, small.size)
        assertEquals(40 to 80, same.width to same.height)
    }
}
