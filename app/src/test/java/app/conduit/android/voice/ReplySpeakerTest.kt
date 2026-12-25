package app.conduit.android.voice

import android.app.Application
import app.conduit.android.data.VoiceBackend
import app.conduit.android.voice.ReplySpeaker.Outcome
import app.conduit.android.voice.VoiceSpeechOutput
import app.conduit.android.voice.VoiceSpeechStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReplySpeakerTest {
    @Test fun `beginStream keeps the live stream open across appended chunks`() {
        val app = RuntimeEnvironment.getApplication()
        var outcome: Outcome? = null
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, 100) }
        ShadowMediaPlayer.setCreateListener { _, s -> shadow = s }
        val appended = mutableListOf<String>()
        var finished = false
        var cancelled = false
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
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
                    override suspend fun append(text: String) { appended += text }
                    override suspend fun finish(): Boolean {
                        finished = true
                        onEncodedAudio(byteArrayOf(1, 2, 3, 4))
                        return false
                    }
                    override fun cancel() { cancelled = true }
                }
            }
        }
        try {
            val stream = speaker.beginStream(
                VoiceSpeechOutput.Hermes,
                rate = 1f,
                onEnd = { outcome = it },
            )
            stream.append("Hello ")
            stream.append("world.")
            stream.finish()
            assertEquals(listOf("Hello ", "world."), appended)
            assertTrue(finished)
            shadow.invokeCompletionListener()
            assertEquals(Outcome.Finished, outcome)
            assertTrue(cancelled.not())
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
        }
    }

    @Test fun `pausing before one-shot audio is ready keeps it quiet until resumed`() {
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, 100) }
        ShadowMediaPlayer.setCreateListener { _, s -> shadow = s }
        val speaker = ReplySpeaker(RuntimeEnvironment.getApplication()) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
            }
        }
        try {
            speaker.speak("Hello.", VoiceSpeechOutput.Hermes, rate = 1.5f) {}
            speaker.pause(); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
            assertFalse(shadow.isReallyPlaying)
            speaker.resume(); assertTrue(shadow.isReallyPlaying)
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
        }
    }

    @Test fun `streaming filters media tags and actions instead of speaking them`() {
        val app = RuntimeEnvironment.getApplication()
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, 100) }
        ShadowMediaPlayer.setCreateListener { _, s -> shadow = s }
        val appended = mutableListOf<String>()
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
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
                    override suspend fun append(text: String) { appended += text }
                    override suspend fun finish(): Boolean {
                        onEncodedAudio(byteArrayOf(1, 2, 3, 4))
                        return false
                    }
                    override fun cancel() {}
                }
            }
        }
        try {
            val stream = speaker.beginStream(VoiceSpeechOutput.Hermes, rate = 1f, onEnd = {})
            stream.append("MEDIA:/tmp/")
            stream.append("photo.png\n")
            stream.append("*sets down the gavel* ")
            stream.append("Hello ")
            stream.finish()
            assertTrue(appended.any { it.contains("Hello") })
            assertTrue(appended.none { it.contains("MEDIA") || it.contains("photo") || it.contains("gavel") || it.contains("sets") })
            shadow.invokeCompletionListener()
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
        }
    }

    @Test fun `deletes speech temp files on stop, takeover, completion, error, and setup failure`() {
        val app = RuntimeEnvironment.getApplication()
        fun files() = app.cacheDir.listFiles { _, n -> n.startsWith("conduit-speech") && n.endsWith(".audio") }.orEmpty()
        var outcome: Outcome? = null
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, 100) }
        ShadowMediaPlayer.setCreateListener { _, s -> shadow = s }
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
            }
        }
        fun speak(text: String = "Hi.") {
            outcome = null
            speaker.speak(text, useHermes = true, rate = 1f) { outcome = it }
        }
        try {
            speak("First.")
            val first = files().single()
            speaker.pause()
            speak("Second.")
            assertEquals(Outcome.Stopped, outcome)
            assertTrue(!first.exists() && files().size == 1)

            speaker.stop()
            assertEquals(Outcome.Stopped, outcome)
            assertTrue(files().isEmpty())

            speak()
            assertEquals(1, files().size)
            shadow.invokeCompletionListener()
            assertEquals(Outcome.Finished, outcome)
            assertTrue(files().isEmpty())

            speak()
            assertEquals(1, files().size)
            shadow.invokeErrorListener(1, 0)
            assertTrue(outcome is Outcome.Failed && files().isEmpty())

            ShadowMediaPlayer.setMediaInfoProvider { assertEquals(1, files().size); throw RuntimeException("bad audio") }
            speak()
            assertTrue(outcome is Outcome.Failed && files().isEmpty())
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
            files().forEach { it.delete() }
        }
    }

    @Test fun `a stream that ends while appending still reports a non-success outcome`() {
        val app = RuntimeEnvironment.getApplication()
        var outcome: Outcome? = null
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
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
                    override suspend fun append(text: String) { throw CancellationException("ended") }
                    override suspend fun finish(): Boolean = true
                    override fun cancel() {}
                }
            }
        }
        try {
            val stream = speaker.beginStream(
                VoiceSpeechOutput.Hermes,
                rate = 1f,
                onEnd = { outcome = it },
            )
            stream.append("Hello.")
            ShadowLooper.idleMainLooper()
            assertTrue(outcome is Outcome.Failed)
            assertFalse(speaker.isSpeaking)
        } finally {
            speaker.shutdown()
        }
    }

    @Test fun `streaming holds split action markers across chunks`() {
        val app = RuntimeEnvironment.getApplication()
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, 100) }
        ShadowMediaPlayer.setCreateListener { _, s -> shadow = s }
        val appended = mutableListOf<String>()
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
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
                    override suspend fun append(text: String) { appended += text }
                    override suspend fun finish(): Boolean {
                        onEncodedAudio(byteArrayOf(1, 2, 3, 4))
                        return false
                    }
                    override fun cancel() {}
                }
            }
        }
        try {
            val stream = speaker.beginStream(VoiceSpeechOutput.Hermes, rate = 1f, onEnd = {})
            stream.append("Hello. *sets down")
            stream.append(" the gavel* Goodbye.")
            stream.finish()
            val combined = appended.joinToString("")
            assertEquals("Hello. Goodbye.", combined)
            shadow.invokeCompletionListener()
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
        }
    }

    @Test fun `start frame does not mark playback started before audio plays`() {
        val app = RuntimeEnvironment.getApplication()
        var startedCount = 0
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput,
                    fallsBackToOnDevice: Boolean,
                    onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit,
                    onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream,
                    hasStartedPlayback: (() -> Boolean)?,
                    onDiscardPendingAudio: () -> Boolean,
                ): VoiceSpeechStream = object : VoiceSpeechStream {
                    override suspend fun append(text: String) {
                        onStart(24_000)
                    }
                    override suspend fun finish(): Boolean = true
                    override fun cancel() {}
                }
            }
        }
        try {
            val stream = speaker.beginStream(
                VoiceSpeechOutput.Hermes,
                rate = 1f,
                onStart = { startedCount++ },
                onEnd = {},
            )
            stream.append("Hello.")
            ShadowLooper.idleMainLooper()
            assertEquals(0, startedCount)
        } finally {
            speaker.shutdown()
        }
    }

    @Test fun `stale discard callback does not detach a newer reply and discarded reply rejects late pcm`() {
        val app = RuntimeEnvironment.getApplication()
        val discards = mutableListOf<() -> Boolean>()
        val pcmCallbacks = mutableListOf<(ByteArray, Int) -> Unit>()
        val startCallbacks = mutableListOf<(Int) -> Unit>()
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput,
                    fallsBackToOnDevice: Boolean,
                    onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit,
                    onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream,
                    hasStartedPlayback: (() -> Boolean)?,
                    onDiscardPendingAudio: () -> Boolean,
                ): VoiceSpeechStream {
                    discards += onDiscardPendingAudio
                    pcmCallbacks += onPcm16
                    startCallbacks += onStart
                    return object : VoiceSpeechStream {
                        override suspend fun append(text: String) {}
                        override suspend fun finish(): Boolean = true
                        override fun cancel() {}
                    }
                }
            }
        }
        try {
            val s1 = speaker.beginStream(VoiceSpeechOutput.Hermes, rate = 1f, onEnd = {})
            s1.append("First.")
            ShadowLooper.idleMainLooper()
            assertEquals(1, discards.size)

            // Discard pending audio for reply 1 (not started yet -> returns false).
            assertFalse(discards[0]())
            // Late PCM arriving for abandoned reply 1 must not recreate a player.
            startCallbacks[0](24_000)
            pcmCallbacks[0](byteArrayOf(0, 127), 24_000)
            assertEquals(0f, speaker.outputLevel)

            // Start reply 2 and create its PCM player.
            val s2 = speaker.beginStream(VoiceSpeechOutput.Hermes, rate = 1f, onEnd = {})
            s2.append("Second.")
            ShadowLooper.idleMainLooper()
            assertEquals(2, discards.size)
            startCallbacks[1](24_000)
            pcmCallbacks[1](byteArrayOf(0, 127), 24_000)
            assertTrue(speaker.outputLevel > 0f)

            // Stale discard callback from reply 1 must not stop or detach reply 2's player.
            assertTrue(discards[0]())
            assertTrue(speaker.outputLevel > 0f)

            // Reply 2 can still discard its own unheard PCM.
            assertFalse(discards[1]())
            assertEquals(0f, speaker.outputLevel)
        } finally {
            speaker.shutdown()
        }
    }

    @Test fun `transferCallbacks hands active playback to a new owner without stopping it`() {
        val app = RuntimeEnvironment.getApplication()
        var oldStarted = 0; var newStarted = 0; var oldOutcome: Outcome? = null; var newOutcome: Outcome? = null; var cancelled = false
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, 100) }
        ShadowMediaPlayer.setCreateListener { _, s -> shadow = s }
        val speaker = ReplySpeaker(app) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput, fallsBackToOnDevice: Boolean, onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit, onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream, hasStartedPlayback: (() -> Boolean)?, onDiscardPendingAudio: () -> Boolean,
                ) = object : VoiceSpeechStream {
                    override suspend fun append(text: String) {}
                    override suspend fun finish(): Boolean { onEncodedAudio(byteArrayOf(1, 2, 3, 4)); return false }
                    override fun cancel() { cancelled = true }
                }
            }
        }
        try {
            assertEquals(null, speaker.transferCallbacks(onStart = { newStarted++ }, onEnd = { newOutcome = it }))
            speaker.speak("Keep talking.", VoiceSpeechOutput.Hermes, rate = 1f, onStart = { oldStarted++ }, onEnd = { oldOutcome = it })
            shadow.invokePreparedListener()
            assertEquals(true, speaker.transferCallbacks(onStart = { newStarted++ }, onEnd = { newOutcome = it }))
            assertTrue(speaker.isSpeaking); assertFalse(cancelled)
            shadow.invokeCompletionListener()
            assertEquals(1, oldStarted); assertEquals(null, oldOutcome); assertEquals(0, newStarted)
            assertEquals(Outcome.Finished, newOutcome); assertFalse(speaker.isSpeaking)
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
        }
    }

    @Test fun `pausing or resuming while encoded audio loads waits for the player to be ready`() {
        lateinit var player: android.media.MediaPlayer
        lateinit var shadow: ShadowMediaPlayer
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(10_000, -1) } // Ready only when told.
        ShadowMediaPlayer.setCreateListener { mp, s -> player = mp; shadow = s; s.setInvalidStateBehavior(ShadowMediaPlayer.InvalidStateBehavior.EMULATE) }
        val speaker = ReplySpeaker(RuntimeEnvironment.getApplication()) {
            object : VoiceBackend {
                override suspend fun transcribe(dataUrl: String) = ""
                override suspend fun speak(text: String) = byteArrayOf(1, 2, 3, 4)
                override suspend fun openSpeechStream(
                    output: VoiceSpeechOutput, fallsBackToOnDevice: Boolean, onStart: (Int) -> Unit,
                    onPcm16: (ByteArray, Int) -> Unit, onEncodedAudio: suspend (ByteArray) -> Unit,
                    openOnDevice: () -> VoiceSpeechStream, hasStartedPlayback: (() -> Boolean)?, onDiscardPendingAudio: () -> Boolean,
                ) = object : VoiceSpeechStream {
                    override suspend fun append(text: String) {}
                    override suspend fun finish(): Boolean { onEncodedAudio(byteArrayOf(1, 2, 3, 4)); return false }
                    override fun cancel() {}
                }
            }
        }
        fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        try {
            var started = 0; var outcome: Outcome? = null
            speaker.speak("Hold on.", VoiceSpeechOutput.Hermes, rate = 1f, onStart = { started++ }, onEnd = { outcome = it }); idle()
            speaker.pause(); speaker.resume(); speaker.pause(); idle()
            assertEquals(null, outcome); assertTrue(speaker.isSpeaking); assertEquals(0, started)

            shadow.setState(ShadowMediaPlayer.State.PREPARED); shadow.invokePreparedListener(); idle()
            assertFalse(player.isPlaying); assertEquals(0, started)
            speaker.resume(); idle()
            assertTrue(player.isPlaying); assertEquals(1, started); assertEquals(null, outcome)
        } finally {
            speaker.shutdown()
            ShadowMediaPlayer.resetStaticState()
        }
    }
}
