package app.conduit.android.assistant

import androidx.compose.runtime.*
import app.conduit.android.voice.ReplySpeaker

internal interface AssistantReplySpeaker {
    fun speak(text: String, useHermes: Boolean, rate: Float, onEnd: (ReplySpeaker.Outcome) -> Unit)
    fun pause()
    fun resume()
    fun stop()
    fun shutdown()
    fun handoff(adopt: (ReplySpeaker) -> Boolean): Boolean = false
}

internal fun ReplySpeaker.forAssistant() = object : AssistantReplySpeaker {
    private val speaker = this@forAssistant
    override fun speak(text: String, useHermes: Boolean, rate: Float, onEnd: (ReplySpeaker.Outcome) -> Unit) =
        speaker.speak(text = text, useHermes = useHermes, rate = rate, onEnd = onEnd)
    override fun pause() = speaker.pause()
    override fun resume() = speaker.resume()
    override fun stop() = speaker.stop()
    override fun shutdown() = speaker.shutdown()
    override fun handoff(adopt: (ReplySpeaker) -> Boolean) = adopt(speaker)
}

/**
 * The reply being read aloud in the overlay. Voice and keyboard modes share it, so switching
 * between them never cuts a reply off. It is held, playing or paused, until it finishes, new
 * words are sent, or the overlay closes.
 */
internal class AssistantSpeech(private val speaker: AssistantReplySpeaker) {
    enum class State { None, Playing, Paused }

    private class Reply(val text: String, val messageId: String?)

    private var reply: Reply? = null
    /** Set once Read Aloud has taken the speaker over: it is no longer the overlay's to stop. */
    private var detached = false

    var state by mutableStateOf(State.None); private set
    val isHeld: Boolean get() = state != State.None

    /** The voice loop's cue that the held reply is over. */
    var onEnd: ((ReplySpeaker.Outcome) -> Unit)? = null

    fun speak(text: String, useHermes: Boolean, rate: Float, messageId: String? = null) {
        if (detached) return
        val current = Reply(text, messageId)
        reply = current; state = State.Playing
        speaker.speak(text, useHermes, rate) { outcome ->
            if (reply !== current) return@speak
            clear()
            onEnd?.invoke(outcome)
        }
    }

    fun pause() { if (state == State.Playing) { state = State.Paused; speaker.pause() } }
    fun resume() { if (state == State.Paused) { state = State.Playing; speaker.resume() } }
    fun togglePause() = if (state == State.Paused) resume() else pause()
    fun stop() { if (isHeld) speaker.stop() }
    fun shutdown() { if (!detached) speaker.shutdown() }

    /** Hands the held reply to [adopt], playing or paused, without interrupting it. */
    fun handoff(adopt: (messageId: String?, text: String, speaker: ReplySpeaker) -> Boolean): Boolean {
        val current = reply ?: return false
        if (!speaker.handoff { adopt(current.messageId, current.text, it) }) return false
        detached = true
        clear()
        return true
    }

    private fun clear() { reply = null; state = State.None }
}
