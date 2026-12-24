package app.conduit.android.voice

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.VoiceBackend
import app.conduit.android.data.tr
import app.conduit.android.ui.InlineAudio

/**
 * Manual per-message Read Aloud, ported from iOS `MessageReadAloudController`
 * (`Conduit/Voice/MessageReadAloudController.swift`): a single-message
 * playback that never touches the microphone, so it works on a profile that
 * has speech output without transcription. Tapping the speaker under the
 * reply being read stops it; tapping another reply takes over.
 *
 * With Read replies aloud on (iOS notifier issue 674) replies in the open
 * chat are read as they stream ([readReplyUpdate]), and a finished reply can
 * be read from its button or [readFinishedReply]; a group room's queue of new
 * messages is not ported.
 *
 * Playback is a plain [ReplySpeaker]: it carries on with the screen off for
 * as long as the process lives, but there is no media-session or lock-screen
 * control yet (iOS' Now Playing). **Not built or run:** see the PR.
 */
class ReadAloudController(
    context: Context,
    private val prefs: VoicePrefs,
    private val backend: () -> VoiceBackend?,
) {
    sealed class State {
        data object Idle : State()
        data class Preparing(val messageId: String) : State()
        data class Playing(val messageId: String) : State()
        data class Failed(val messageId: String, val message: String) : State()
    }

    /** The reply being read, for the player (iOS `NowReading`). */
    data class NowReading(val messageId: String, val title: String)

    var state: State by mutableStateOf(State.Idle)
        private set
    var isPaused by mutableStateOf(false)
        private set
    var nowReading: NowReading? by mutableStateOf(null)
        private set
    var speed: ReadAloudSpeed by mutableStateOf(prefs.readAloudSpeed)
        private set

    private var speaker = ReplySpeaker(context, backend)
    private var activeStream: ReplySpeaker.Stream? = null
    private var activeSerial = 0L

    // The reply followed automatically as it streams (Read replies aloud).
    private var autoId: String? = null
    private var autoForwarded = ""
    private var autoDone = false
    private var autoStoppedId: String? = null

    /** Another voice holds the audio (a voice call, dictation): reading yields. */
    var microphoneIsHeld: () -> Boolean = { false }

    /** Pauses wake listening before requesting speech; invokes its callback once any stop-chime tail ends. */
    var pauseWake: (onReady: () -> Unit) -> Unit = { it() }

    /** Releases the wake-listening pause once reading stops, finishes, or fails. */
    var resumeWake: () -> Unit = {}

    fun isActive(messageId: String): Boolean = when (val s = state) {
        is State.Preparing -> s.messageId == messageId
        is State.Playing -> s.messageId == messageId
        else -> false
    }

    /**
     * The speaker button: stops this message when it owns the playback, else
     * takes over from whatever plays. A reply with nothing to say (blank, or
     * only `MEDIA:` tags) does nothing, so tapping it never kills a reading
     * in progress.
     */
    fun toggle(messageId: String, content: String) = toggle(messageId, content, retryHermes = true)

    private fun toggle(messageId: String, content: String, retryHermes: Boolean) {
        if (isActive(messageId)) {
            stop()
            return
        }
        val readable = SpokenText.dropMediaTags(content)
        if (readable.isBlank()) return
        if (microphoneIsHeld()) {
            state = State.Failed(messageId, tr("Dictation or a call is using the microphone. Read Aloud will work once it ends."))
            return
        }
        if (autoId != null && autoId != messageId) {
            autoStoppedId = autoId
            clearAuto()
        }
        if (retryHermes) backend()?.resetSpeechFallback()
        start(messageId, readable)
    }

    /** A reply that finished in the open chat, read when Read replies aloud is on. */
    fun readFinishedReply(messageId: String, content: String) {
        if (!prefs.readRepliesAloud || isActive(messageId) || state is State.Preparing || state is State.Playing) return
        toggle(messageId, content, retryHermes = false)
    }

    /**
     * One update of a reply as it streams (Read replies aloud): first words
     * open the stream, later words are appended, and [complete] finishes it.
     */
    fun readReplyUpdate(messageId: String, content: String, complete: Boolean) {
        if (!prefs.readRepliesAloud) return
        if (autoStoppedId != null && autoStoppedId != messageId) autoStoppedId = null
        if (autoStoppedId == messageId) return
        if (autoId != null && autoId != messageId) {
            if (state is State.Preparing || state is State.Playing) return
            clearAuto()
        }
        val readable = SpokenText.dropMediaTags(content)
        if (autoId == null) {
            if (state is State.Preparing || state is State.Playing) return
            if (readable.isBlank()) return
            if (microphoneIsHeld()) return
            if (complete) {
                readFinishedReply(messageId, content)
                return
            }
            autoId = messageId
            autoForwarded = content
            autoDone = false
            start(messageId, content, finish = false)
            return
        }
        if (content.startsWith(autoForwarded)) {
            val delta = content.substring(autoForwarded.length)
            if (delta.isNotEmpty()) {
                autoForwarded = content
                activeStream?.append(delta)
            }
        } else if (autoForwarded.isEmpty() && content.isNotEmpty()) {
            autoForwarded = content
            activeStream?.append(content)
        }
        if (complete && !autoDone) {
            autoDone = true
            activeStream?.finish()
        }
    }

    /**
     * Reassigns the tracked message ID when a live placeholder ID is replaced
     * by the server's final ID on completion, without restarting playback.
     */
    fun rebindMessageId(from: String, to: String) {
        if (from == to || to.isBlank()) return
        if (autoId == from) autoId = to
        if (autoStoppedId == from) autoStoppedId = to
        nowReading?.let { if (it.messageId == from) nowReading = it.copy(messageId = to) }
        state = when (val s = state) {
            is State.Preparing -> if (s.messageId == from) s.copy(messageId = to) else s
            is State.Playing -> if (s.messageId == from) s.copy(messageId = to) else s
            is State.Failed -> if (s.messageId == from) s.copy(messageId = to) else s
            State.Idle -> State.Idle
        }
    }

    /** Stops an unfinished automatic reading only if [messageId] still owns it. */
    fun cancelAutoRead(messageId: String) {
        if (autoId != messageId) return
        clearAuto()
        activeSerial++
        speaker.stop()
        finishReading(if (nowReading?.messageId == messageId) State.Idle else null)
    }

    private fun clearAuto() {
        autoId = null; autoForwarded = ""; autoDone = false
    }

    private fun finishReading(nextState: State? = null) {
        activeStream = null
        if (nextState != null) {
            nowReading = null
            isPaused = false
            state = nextState
        }
        resumeWake()
    }

    private fun start(messageId: String, content: String, finish: Boolean = true) {
        // Before [pauseWake]: the clip releases the same hold on wake listening.
        InlineAudio.pause()
        speaker.stop()
        activeStream = null
        isPaused = false
        speed = ReadAloudSpeed.closest(prefs.readAloudSpeed.rate)
        state = State.Preparing(messageId)
        nowReading = NowReading(messageId, SpokenText.title(content))
        val serial = ++activeSerial
        pauseWake { beginPlayback(serial, messageId, content, finish) }
    }

    /** Adopts an already-playing [incoming] speaker without interrupting audio; returns false if idle. */
    fun adopt(messageId: String, content: String, incoming: ReplySpeaker): Boolean {
        val serial = activeSerial + 1
        val started = incoming.transferCallbacks(
            onStart = { if (activeSerial == serial && state is State.Preparing) state = State.Playing(nowReading?.messageId ?: messageId) },
            onEnd = { outcome ->
                if (activeSerial != serial) return@transferCallbacks
                val endId = nowReading?.messageId ?: messageId
                finishReading(if (outcome is ReplySpeaker.Outcome.Failed) State.Failed(endId, outcome.message) else State.Idle)
            },
        ) ?: return false
        InlineAudio.pause()
        if (autoId != null) { autoStoppedId = autoId; clearAuto() }
        activeSerial = serial; activeStream = null
        if (speaker !== incoming) { val prev = speaker; speaker = incoming; prev.shutdown() }
        isPaused = incoming.isPaused
        speed = ReadAloudSpeed.closest(incoming.rate)
        nowReading = NowReading(messageId, SpokenText.title(content))
        state = if (started) State.Playing(messageId) else State.Preparing(messageId)
        pauseWake {}
        return true
    }

    private fun beginPlayback(serial: Long, messageId: String, content: String, finish: Boolean) {
        if (activeSerial != serial) return
        val id = nowReading?.messageId ?: messageId
        val isAuto = autoId == id
        if (microphoneIsHeld()) {
            if (isAuto) clearAuto()
            finishReading(
                if (isAuto) State.Idle
                else State.Failed(id, tr("Dictation or a call is using the microphone. Read Aloud will work once it ends.")),
            )
            return
        }
        val initialText = if (isAuto) autoForwarded else content
        val shouldFinish = if (isAuto) autoDone else finish
        DiagTraces.readAloud.begin("Read Aloud")
        DiagTraces.readAloud.note("Voice: ${prefs.speechOutput.key}, speed ${speed.rate}")
        val stream = speaker.beginStream(
            output = prefs.speechOutput,
            rate = speed.rate,
            onStart = {
                if (activeSerial == serial && state is State.Preparing) {
                    DiagTraces.readAloud.note("Playing")
                    state = State.Playing(nowReading?.messageId ?: messageId)
                }
            },
            onEnd = { outcome ->
                // A reading taken over by another has already moved on.
                if (activeSerial != serial) return@beginStream
                DiagTraces.readAloud.end(outcome.javaClass.simpleName)
                val endId = nowReading?.messageId ?: messageId
                if (autoId == endId) {
                    if (outcome is ReplySpeaker.Outcome.Failed) autoStoppedId = endId
                    clearAuto()
                }
                finishReading(if (outcome is ReplySpeaker.Outcome.Failed) State.Failed(endId, outcome.message) else State.Idle)
            },
        )
        if (activeSerial == serial && nowReading != null) {
            activeStream = stream
            stream.append(initialText)
            if (shouldFinish) stream.finish()
        }
    }

    /** Also what a voice conversation or the assistant calls before it sounds, so an audio clip pauses too. */
    fun stop() {
        InlineAudio.pause()
        if (autoId != null) autoStoppedId = autoId
        clearAuto()
        DiagTraces.readAloud.end("Stopped")
        activeSerial++
        speaker.stop()
        finishReading(if (nowReading != null) State.Idle else null)
    }

    fun togglePause() {
        if (state !is State.Playing) return
        if (isPaused) { speaker.resume(); isPaused = false } else { speaker.pause(); isPaused = true }
        DiagTraces.readAloud.note(if (isPaused) "Paused" else "Resumed")
    }

    /** The player's speed: retimes the reply playing and becomes the setting for later ones (iOS `setSpeed`). */
    fun changeSpeed(value: ReadAloudSpeed) {
        speed = value
        prefs.readAloudSpeed = value
        speaker.setRate(value.rate)
    }

    fun release() {
        clearAuto()
        activeSerial++
        finishReading()
        speaker.shutdown()
    }
}

/** What a reply's speaker button shows for this controller's state. */
fun ReadAloudController.faceOf(messageId: String): app.conduit.android.ui.ReadAloudFace = when (val s = state) {
    is ReadAloudController.State.Preparing -> if (s.messageId == messageId) app.conduit.android.ui.ReadAloudFace.Preparing else app.conduit.android.ui.ReadAloudFace.Idle
    is ReadAloudController.State.Playing ->
        if (s.messageId != messageId) app.conduit.android.ui.ReadAloudFace.Idle
        else if (isPaused) app.conduit.android.ui.ReadAloudFace.Paused else app.conduit.android.ui.ReadAloudFace.Playing
    else -> app.conduit.android.ui.ReadAloudFace.Idle
}
