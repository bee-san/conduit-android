package app.conduit.android.voice

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.conduit.android.data.VoiceBackend
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.ui.MessageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReadAloudControllerTest {
    private class RecordingStream(
        private val appended: MutableList<String>,
        private val finishes: MutableList<Boolean>,
        private val onFinish: suspend () -> Boolean = { true },
    ) : VoiceSpeechStream {
        override suspend fun append(text: String) { appended += text }
        override suspend fun finish(): Boolean { finishes += true; return onFinish() }
        override fun cancel() {}
    }

    internal fun controller(
        app: Application,
        appended: MutableList<String>,
        finishes: MutableList<Boolean>,
        onFinish: suspend () -> Boolean = { true },
        onResetFallback: () -> Unit = {},
    ): ReadAloudController {
        val prefs = VoicePrefs(app)
        prefs.readRepliesAloud = true
        prefs.speechOutput = VoiceSpeechOutput.Hermes
        return ReadAloudController(app, prefs) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf()
                override fun resetSpeechFallback() = onResetFallback()
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput,
                    fallsBackToOnDevice: Boolean,
                    onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit,
                    onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream,
                    hasStartedPlayback: (() -> Boolean)?,
                    onDiscardPendingAudio: () -> Boolean,
                ) = RecordingStream(appended, finishes, onFinish)
            }
        }
    }

    @Test fun `streaming reply appends text deltas and finishes once`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = controller(app, appended, finishes)
        try {
            controller.readReplyUpdate("m1", "Hello", complete = false)
            controller.readReplyUpdate("m1", "Hello world", complete = false)
            controller.readReplyUpdate("m1", "Hello world!", complete = true)
            ShadowLooper.idleMainLooper()
            assertEquals(listOf("Hello", " world", "!"), appended)
            assertEquals(1, finishes.size)
        } finally {
            controller.release()
        }
    }

    @Test fun `auto read ignores media only replies and held microphone`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = controller(app, appended, finishes)
        controller.microphoneIsHeld = { true }
        try {
            controller.readReplyUpdate("media", "MEDIA:/tmp/photo.png", complete = false)
            controller.readReplyUpdate("held", "Hello", complete = false)
            ShadowLooper.idleMainLooper()
            assertEquals(emptyList<String>(), appended)
            assertFalse(finishes.isNotEmpty())
        } finally {
            controller.release()
        }
    }

    @Test fun `rebindMessageId transfers active state without restarting`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = controller(app, appended, finishes)
        try {
            controller.readReplyUpdate("live-1", "Hello", complete = false)
            ShadowLooper.idleMainLooper()
            assertEquals(true, controller.isActive("live-1"))
            controller.rebindMessageId("live-1", "srv-99")
            assertFalse(controller.isActive("live-1"))
            assertEquals(true, controller.isActive("srv-99"))
            assertEquals("srv-99", controller.nowReading?.messageId)
            controller.readReplyUpdate("srv-99", "Hello world", complete = true)
            ShadowLooper.idleMainLooper()
            assertEquals(listOf("Hello", " world"), appended)
            assertEquals(1, finishes.size)
        } finally {
            controller.release()
        }
    }

    @Test fun `cancelAutoRead only stops the owning auto read`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = controller(app, appended, finishes)
        try {
            controller.readReplyUpdate("m1", "Hello", complete = false)
            ShadowLooper.idleMainLooper()
            controller.cancelAutoRead("other")
            assertEquals(true, controller.isActive("m1"))
            controller.cancelAutoRead("m1")
            assertFalse(controller.isActive("m1"))
            assertEquals(ReadAloudController.State.Idle, controller.state)
        } finally {
            controller.release()
        }
    }

    @Test fun `chunked auto read filters split action markers consistently`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = controller(app, appended, finishes)
        try {
            controller.readReplyUpdate("m1", "Hello. *sets down", complete = false)
            controller.readReplyUpdate("m1", "Hello. *sets down the gavel* Goodbye.", complete = true)
            ShadowLooper.idleMainLooper()
            assertEquals("Hello. Goodbye.", appended.joinToString(""))
            assertEquals(1, finishes.size)
        } finally {
            controller.release()
        }
    }

    @Test fun `automatic streaming preserves active manual playback`() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = VoicePrefs(app)
        prefs.readRepliesAloud = true
        prefs.speechOutput = VoiceSpeechOutput.Hermes
        val opened = mutableListOf<String>()
        var cancelledManual = false
        val pendingFinish = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val controller = ReadAloudController(app, prefs) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf()
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput,
                    fallsBackToOnDevice: Boolean,
                    onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit,
                    onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream,
                    hasStartedPlayback: (() -> Boolean)?,
                    onDiscardPendingAudio: () -> Boolean,
                ) = object : VoiceSpeechStream {
                    override suspend fun append(text: String) { opened += text }
                    override suspend fun finish(): Boolean = pendingFinish.await()
                    override fun cancel() { cancelledManual = true }
                }
            }
        }
        try {
            // Manual playback of reply A from its speaker button (autoId is null).
            controller.toggle("reply-a", "Manual reply A.")
            ShadowLooper.idleMainLooper()
            assertEquals(true, controller.isActive("reply-a"))

            // First partial update for reply B must not interrupt manual reply A.
            controller.readReplyUpdate("reply-b", "Streaming reply B", complete = false)
            controller.readReplyUpdate("reply-b", "Streaming reply B done.", complete = true)
            ShadowLooper.idleMainLooper()

            assertEquals(true, controller.isActive("reply-a"))
            assertFalse(controller.isActive("reply-b"))
            assertFalse(cancelledManual)
            assertEquals(listOf("Manual reply A."), opened)
        } finally {
            pendingFinish.complete(false)
            controller.release()
        }
    }

    @Test fun `chunked auto read suppresses split media tag starting in first update`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = controller(app, appended, finishes)
        try {
            controller.readReplyUpdate("m1", "Hello. MEDIA:/tmp/", complete = false)
            controller.readReplyUpdate("m1", "Hello. MEDIA:/tmp/photo.png\nDone.", complete = true)
            ShadowLooper.idleMainLooper()
            val spoken = appended.joinToString("")
            assertFalse(spoken.contains("photo.png"))
            assertFalse(spoken.contains("MEDIA"))
            assertEquals("Hello. \nDone.", spoken)
            assertEquals(1, finishes.size)
        } finally {
            controller.release()
        }
    }

    @Test fun `only deliberate toggles reset the speech fallback latch`() {
        val app = RuntimeEnvironment.getApplication()
        var resets = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val appended = mutableListOf<String>()
        val controller = controller(app, appended, mutableListOf(), onFinish = { gate.await() }) { resets++ }
        try {
            controller.toggle("m1", "First reply.")
            ShadowLooper.idleMainLooper()
            assertEquals(1, resets)
            assertEquals(true, controller.isActive("m1"))

            controller.toggle("m1", "First reply.") // stop active reading
            assertFalse(controller.isActive("m1"))
            controller.toggle("m2", "MEDIA:/tmp/photo.png") // blank after filtering
            controller.microphoneIsHeld = { true }
            controller.toggle("m3", "Blocked reply.") // mic held
            controller.microphoneIsHeld = { false }
            gate.complete(true)
            controller.readFinishedReply("m4", "Auto reply.") // automatic
            ShadowLooper.idleMainLooper()
            assertEquals(1, resets)
            assertEquals(listOf("First reply.", "Auto reply."), appended)

            controller.toggle("m5", "Retry reply.")
            ShadowLooper.idleMainLooper()
            assertEquals(2, resets)
            assertEquals(listOf("First reply.", "Auto reply.", "Retry reply."), appended)
        } finally {
            gate.complete(true)
            controller.release()
        }
    }

    @Test fun `read aloud pauses wake before requesting speech and buffers auto read during wait`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val events = mutableListOf<String>()
        var pendingReady: (() -> Unit)? = null
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val controller = controller(app, appended, finishes, onFinish = { gate.await() })
        controller.pauseWake = { onReady ->
            events += "pause"
            pendingReady = onReady
        }
        controller.resumeWake = { events += "resume" }
        try {
            // Auto-read chunks and completion arriving while waiting for wake stop chime are preserved.
            controller.readReplyUpdate("m1", "Hello", complete = false)
            controller.readReplyUpdate("m1", "Hello world", complete = true)
            assertEquals(emptyList<String>(), appended)
            assertEquals(listOf("pause"), events)

            val ready1 = checkNotNull(pendingReady)
            pendingReady = null
            ready1()
            ShadowLooper.idleMainLooper()
            assertEquals(listOf("Hello world"), appended)
            assertEquals(1, finishes.size)

            gate.complete(true)
            ShadowLooper.idleMainLooper()
            assertEquals(listOf("pause", "resume"), events)

            // Superseded pending start ignores stale callback; mic held during wait yields and resumes wake.
            controller.toggle("m2", "Second")
            val staleReady = checkNotNull(pendingReady)
            controller.toggle("m3", "Third")
            val thirdReady = checkNotNull(pendingReady)
            staleReady()
            ShadowLooper.idleMainLooper()
            assertEquals(listOf("Hello world"), appended)

            controller.microphoneIsHeld = { true }
            thirdReady()
            ShadowLooper.idleMainLooper()
            assertEquals(listOf("Hello world"), appended)
            assertEquals("resume", events.last())
            assertTrue(controller.state is ReadAloudController.State.Failed)
        } finally {
            gate.complete(true)
            controller.release()
        }
    }

    @Test fun `adopt transfers live playback with controls wake hold and stop`() {
        val app = RuntimeEnvironment.getApplication()
        val appended = mutableListOf<String>(); val events = mutableListOf<String>()
        val prevGate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val controller = controller(app, appended, mutableListOf(), onFinish = { prevGate.await() }).apply {
            pauseWake = { onReady -> events += "pause"; onReady() }
            resumeWake = { events += "resume" }
        }
        var cancelled = false
        fun speaker(finish: suspend () -> Boolean) = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf()
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput, fallsBackToOnDevice: Boolean, onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit, onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream, hasStartedPlayback: (() -> Boolean)?, onDiscardPendingAudio: () -> Boolean,
                ) = object : VoiceSpeechStream {
                    override suspend fun append(text: String) {}
                    override suspend fun finish(): Boolean = finish()
                    override fun cancel() { cancelled = true }
                }
            }
        }
        val idle = ReplySpeaker(app) { null }
        val first = speaker { gate.await() }
        val second = speaker { kotlinx.coroutines.CompletableDeferred<Boolean>().await() }
        val third = speaker { kotlinx.coroutines.CompletableDeferred<Boolean>().await() }
        try {
            controller.toggle("m-prev", "Previous."); ShadowLooper.idleMainLooper()
            assertFalse(controller.adopt("m-idle", "Unused", idle)); assertTrue(controller.isActive("m-prev"))

            var oldEnded = false
            first.speak("Assistant reply.", VoiceSpeechOutput.Hermes, rate = 1.25f) { oldEnded = true }
            ShadowLooper.idleMainLooper()
            assertTrue(controller.adopt("m-assist", "Assistant reply.", first))
            assertFalse(oldEnded); assertFalse(cancelled); assertTrue(controller.isActive("m-assist"))
            assertEquals("Assistant reply.", controller.nowReading?.title)
            assertEquals(ReadAloudSpeed.closest(1.25f), controller.speed)
            assertEquals("pause", events.last())

            controller.readReplyUpdate("m-auto", "Ignored", complete = false)
            assertTrue(controller.isActive("m-assist")); assertEquals(listOf("Previous."), appended)
            controller.changeSpeed(ReadAloudSpeed.closest(1.5f)); assertEquals(1.5f, first.rate, 0.001f)

            gate.complete(true); ShadowLooper.idleMainLooper()
            assertEquals(ReadAloudController.State.Idle, controller.state); assertEquals("resume", events.last())

            second.speak("Long reply.", VoiceSpeechOutput.Hermes, rate = 1f) {}; ShadowLooper.idleMainLooper()
            assertTrue(controller.adopt("m-stop", "Long reply.", second)); assertFalse(cancelled)
            controller.stop(); ShadowLooper.idleMainLooper()
            assertTrue(cancelled); assertFalse(second.isSpeaking); assertEquals("resume", events.last())

            // Paused in the overlay before its first sound, it arrives paused and can still be resumed.
            third.speak("Held reply.", VoiceSpeechOutput.Hermes, rate = 1f) {}; third.pause(); ShadowLooper.idleMainLooper()
            assertTrue(controller.adopt("m-held", "Held reply.", third))
            assertEquals(ReadAloudController.State.Playing("m-held"), controller.state); assertTrue(controller.isPaused)
            controller.togglePause(); assertFalse(controller.isPaused); assertFalse(third.isPaused)
        } finally {
            prevGate.complete(true); gate.complete(true)
            idle.shutdown(); first.shutdown(); second.shutdown(); third.shutdown(); controller.release()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScheduledReportSpeechTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `scheduled report waits for a tap and reads only its body`() {
        val spoken = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val controller = ReadAloudControllerTest().controller(RuntimeEnvironment.getApplication(), spoken, finishes)
        try {
            val note = "[Cron job \"Weekly\" report: shown in the chat, no reply asked for]\n\nThree sessions."
            val message = ChatMessage("weekly", Role.System, note, displayKind = "internal_notification")
            compose.setContent { MessageItem(message, reportPlayer = controller) }
            compose.onNodeWithText("Show all").performClick()
            compose.waitForIdle()
            assertEquals(emptyList<String>(), spoken)
            compose.onNodeWithContentDescription("Read response aloud").performClick()
            ShadowLooper.idleMainLooper()
            assertEquals("Three sessions.", spoken.joinToString(""))
            assertEquals(1, finishes.size)
        } finally {
            controller.release()
        }
    }
}
