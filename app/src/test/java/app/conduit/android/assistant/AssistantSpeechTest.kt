package app.conduit.android.assistant

import android.app.Application
import app.conduit.android.voice.ReplySpeaker
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

internal class FakeSpeaker(private val handedOver: ReplySpeaker? = null) : AssistantReplySpeaker {
    data class Call(val text: String, val useHermes: Boolean, val rate: Float)
    val calls = mutableListOf<Call>(); var stopCount = 0; var shutdownCount = 0; var pauseCount = 0; var resumeCount = 0
    var onResume: () -> Unit = {}
    private var onEnd: ((ReplySpeaker.Outcome) -> Unit)? = null

    override fun speak(text: String, useHermes: Boolean, rate: Float, onEnd: (ReplySpeaker.Outcome) -> Unit) {
        finish(ReplySpeaker.Outcome.Stopped) // As ReplySpeaker, a new reply ends the last one first.
        calls += Call(text, useHermes, rate); this.onEnd = onEnd
    }
    override fun pause() { pauseCount++ }
    override fun resume() { resumeCount++; onResume() }
    override fun stop() { stopCount++; finish(ReplySpeaker.Outcome.Stopped) }
    override fun shutdown() { shutdownCount++ }
    override fun handoff(adopt: (ReplySpeaker) -> Boolean) = handedOver != null && adopt(handedOver)
    fun finish(outcome: ReplySpeaker.Outcome = ReplySpeaker.Outcome.Finished) { val cb = onEnd; onEnd = null; cb?.invoke(outcome) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AssistantSpeechTest {
    private val real = ReplySpeaker(RuntimeEnvironment.getApplication()) { null }

    @Test fun `a new reply replaces the last without reporting it ended`() {
        val speaker = FakeSpeaker(); val speech = AssistantSpeech(speaker); val ended = mutableListOf<ReplySpeaker.Outcome>()
        speech.onEnd = { ended += it }
        speech.speak("One", useHermes = true, rate = 1f); speech.pause()
        speech.speak("Two", useHermes = true, rate = 1f)
        assertEquals(AssistantSpeech.State.Playing, speech.state); assertTrue(ended.isEmpty())
        speaker.finish()
        assertFalse(speech.isHeld); assertEquals(listOf<ReplySpeaker.Outcome>(ReplySpeaker.Outcome.Finished), ended)
    }

    @Test fun `pause and resume do nothing without a reply`() {
        val speaker = FakeSpeaker(); val speech = AssistantSpeech(speaker)
        speech.togglePause(); speech.pause(); speech.resume(); speech.stop()
        assertEquals(AssistantSpeech.State.None, speech.state)
        assertEquals(listOf(0, 0, 0), listOf(speaker.pauseCount, speaker.resumeCount, speaker.stopCount))
    }

    @Test fun `a handed over reply is no longer the overlay's to stop pause or replace`() {
        val speaker = FakeSpeaker(handedOver = real); val speech = AssistantSpeech(speaker)
        assertFalse(speech.handoff { _, _, _ -> true })

        speech.speak("Here is your note.", useHermes = true, rate = 1f, messageId = "a1"); speech.pause()
        assertFalse(speech.handoff { _, _, _ -> false }); assertEquals(AssistantSpeech.State.Paused, speech.state)

        var adopted: Triple<String?, String, ReplySpeaker>? = null
        assertTrue(speech.handoff { id, text, sp -> adopted = Triple(id, text, sp); true })
        assertEquals(Triple("a1", "Here is your note.", real), adopted); assertFalse(speech.isHeld)

        speech.togglePause(); speech.stop(); speech.speak("Late", useHermes = true, rate = 1f); speech.shutdown()
        assertEquals(listOf(0, 0, 0), listOf(speaker.resumeCount, speaker.stopCount, speaker.shutdownCount)); assertEquals(1, speaker.calls.size)
    }

    @Test fun `shutdown releases a speaker that was not handed over`() {
        val speaker = FakeSpeaker(); AssistantSpeech(speaker).shutdown(); assertEquals(1, speaker.shutdownCount)
    }
}
