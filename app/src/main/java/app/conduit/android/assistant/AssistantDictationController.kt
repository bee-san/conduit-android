package app.conduit.android.assistant

import android.content.Context
import androidx.compose.runtime.*
import app.conduit.android.data.VoiceBackend
import app.conduit.android.voice.*
import kotlinx.coroutines.*

/** Phase of the assistant overlay's dictation loop. */
sealed interface AssistantDictationPhase {
    data object Idle : AssistantDictationPhase
    data object Listening : AssistantDictationPhase
    data object Transcribing : AssistantDictationPhase
    data object Thinking : AssistantDictationPhase
    data object Speaking : AssistantDictationPhase
    data class Failed(val detail: String) : AssistantDictationPhase
}

internal interface AssistantDictationListener {
    var onLevel: ((Float) -> Unit)?
    var onPartial: ((String) -> Unit)?
    var onTranscribing: (() -> Unit)?
    var onReady: (() -> Unit)?
    fun listen(engine: DictationEngine, words: List<String>, onResult: (VoiceListener.Result) -> Unit)
    fun restoreAudioNow()
    fun cancel()
    fun destroy()
}

/**
 * Dictation-first assistant loop: listen for live spoken words, send the turn to Hermes,
 * read the reply aloud while auto-muting the mic, then auto-unmute and listen again.
 * [speech] outlives this loop: a reply it holds is kept while the mic is on, and when the keyboard opens.
 */
internal class AssistantDictationController(
    private val chat: VoiceChatPort, private val listener: AssistantDictationListener,
    private val speech: AssistantSpeech, private val dictationEngine: () -> DictationEngine,
    private val speaksWithHermes: () -> Boolean, private val speechRate: () -> Float,
    private val words: () -> List<String> = { emptyList() }, private val onBeforeSpeak: () -> Unit = {},
    private val onConfirmationWords: (Any?, String) -> AssistantConfirmationOutcome = { _, _ -> AssistantConfirmationOutcome.NotMatched },
    private val onBusyChatWords: (String) -> Unit = {},
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var watcherJob: Job? = null
    private var turnGen = 0L
    private var captureGen = 0L
    private var silences = 0
    private var confirmationKey: Any? = null
    private var captureConfirmationKey: Any? = null
    private val hasActiveTurn: Boolean get() = watcherJob?.isActive == true
    private val isCapturing: Boolean get() = phase == AssistantDictationPhase.Listening || phase == AssistantDictationPhase.Transcribing

    var phase by mutableStateOf<AssistantDictationPhase>(AssistantDictationPhase.Idle); private set
    var isManuallyMuted by mutableStateOf(false); private set
    var isActive by mutableStateOf(false); private set
    var isListeningReady by mutableStateOf(false); private set
    var level by mutableFloatStateOf(0f); private set
    var liveTranscript by mutableStateOf(""); private set
    var pendingUserText by mutableStateOf(""); private set

    val isAutoMuted: Boolean get() = phase == AssistantDictationPhase.Speaking
    val isMicMuted: Boolean get() = isManuallyMuted || phase != AssistantDictationPhase.Listening

    init {
        listener.onLevel = { if (phase == AssistantDictationPhase.Listening) level = it }
        listener.onPartial = { if (phase == AssistantDictationPhase.Listening && it.isNotBlank()) liveTranscript = it }
        listener.onTranscribing = { if (phase == AssistantDictationPhase.Listening) { isListeningReady = false; level = 0f; phase = AssistantDictationPhase.Transcribing } }
        listener.onReady = { if (phase == AssistantDictationPhase.Listening) isListeningReady = true }
    }

    /** Starts listening, unless a reply is still held: then the mic stays off until it ends or the person taps Talk. */
    fun start() {
        if (isActive) return
        isActive = true; isManuallyMuted = false; silences = 0; speech.onEnd = ::speechEnded
        if (speech.isHeld) phase = AssistantDictationPhase.Speaking else listen()
    }

    /** Toggles manual mute. While a reply is held it is the Talk button: it pauses the reply to listen, and stops listening again. */
    fun toggleMic() {
        if (!isActive) return
        when (phase) {
            AssistantDictationPhase.Listening, AssistantDictationPhase.Transcribing -> {
                isManuallyMuted = !speech.isHeld; listener.cancel(); resetCapture(); rest()
            }
            AssistantDictationPhase.Thinking -> {
                isManuallyMuted = !isManuallyMuted
                if (!isManuallyMuted && confirmationKey != null) { silences = 0; listen() }
            }
            AssistantDictationPhase.Speaking, AssistantDictationPhase.Idle, is AssistantDictationPhase.Failed -> { isManuallyMuted = false; silences = 0; listen() }
        }
    }

    /** Wakes the mic when a confirmation card appears (including chained cards), restarts on target change, and pauses if cleared mid-turn. */
    fun setConfirmationKey(key: Any?) {
        if (confirmationKey == key) return
        val previous = confirmationKey
        confirmationKey = key
        if (!isActive) return
        when {
            key != null && !isManuallyMuted && (phase == AssistantDictationPhase.Thinking || phase == AssistantDictationPhase.Idle) -> {
                silences = 0
                listen()
            }
            key != null && isCapturing && !isManuallyMuted && (previous != null || (phase == AssistantDictationPhase.Listening && liveTranscript.isBlank())) -> {
                silences = 0
                listener.cancel()
                listen()
            }
            key == null && isCapturing && hasActiveTurn -> {
                listener.cancel()
                resetCapture()
                phase = AssistantDictationPhase.Thinking
            }
            key == null && phase == AssistantDictationPhase.Idle && hasActiveTurn -> {
                phase = AssistantDictationPhase.Thinking
            }
            key == null && isCapturing && previous != null && !isManuallyMuted -> {
                silences = 0
                listener.cancel()
                listen()
            }
        }
    }

    /** Tapping the orb pauses or resumes the held reply; while listening it drops the capture and resumes. */
    fun toggleSpeech() {
        if (isCapturing) { listener.cancel(); resetCapture(); rest() }
        // Listening mutes media for a moment after it ends, which would swallow the first words.
        listener.restoreAudioNow()
        speech.togglePause()
    }

    /** Called when outbound prompt staging/sending fails before reaching Hermes. */
    fun onSendFailed() {
        cancelWatcher(); pendingUserText = ""
        if (phase == AssistantDictationPhase.Thinking) { resetCapture(); rest() }
    }

    /** Ends the voice loop. A held reply stays with [speech]. */
    fun close() {
        if (!isActive) return
        isActive = false; speech.onEnd = null; cancelWatcher(); listener.cancel()
        if (speech.isHeld) listener.restoreAudioNow()
        resetCapture(); pendingUserText = ""; phase = AssistantDictationPhase.Idle
    }

    fun release() { close(); listener.destroy(); scope.cancel() }

    private fun resetCapture() { captureGen++; isListeningReady = false; level = 0f; liveTranscript = ""; captureConfirmationKey = null }
    private fun cancelWatcher() { turnGen++; watcherJob?.cancel(); watcherJob = null }

    /** Where the loop waits with the mic off. */
    private fun rest() {
        phase = when {
            speech.isHeld -> AssistantDictationPhase.Speaking
            hasActiveTurn -> AssistantDictationPhase.Thinking
            else -> AssistantDictationPhase.Idle
        }
    }

    private fun listen() {
        if (!isActive || isManuallyMuted) return
        speech.pause(); resetCapture(); val gen = captureGen; captureConfirmationKey = confirmationKey; phase = AssistantDictationPhase.Listening
        listener.listen(dictationEngine(), words()) { result -> handleResult(gen, result) }
    }

    private fun handleResult(gen: Long, result: VoiceListener.Result) {
        if (gen != captureGen) return
        level = 0f; isListeningReady = false
        val captureKey = captureConfirmationKey
        captureConfirmationKey = null
        if (!isActive || phase == AssistantDictationPhase.Thinking || phase == AssistantDictationPhase.Speaking) return
        when (result) {
            is VoiceListener.Result.Words -> result.text.trim().let { spoken ->
                if (spoken.isEmpty()) { handleSilence(); return }
                val outcome = if (captureKey != null && captureKey == confirmationKey) {
                    onConfirmationWords(captureKey, spoken)
                } else null
                when {
                    outcome == AssistantConfirmationOutcome.Handled -> {
                        silences = 0; liveTranscript = ""
                        if (speech.isHeld || hasActiveTurn) rest() else afterSpeech()
                    }
                    outcome == AssistantConfirmationOutcome.Stale || (captureKey != null && captureKey != confirmationKey) -> {
                        // The card changed or settled before the answer started; retry without leaking to chat.
                        silences = 0; liveTranscript = ""
                        when {
                            !isManuallyMuted && (confirmationKey != null || !hasActiveTurn) -> listen()
                            else -> rest()
                        }
                    }
                    hasActiveTurn -> {
                        silences = 0; liveTranscript = ""
                        onBusyChatWords(spoken)
                        if (confirmationKey != null && !isManuallyMuted) listen() else phase = AssistantDictationPhase.Thinking
                    }
                    else -> { silences = 0; submit(spoken) }
                }
            }
            VoiceListener.Result.Silence -> handleSilence()
            is VoiceListener.Result.Failed -> { liveTranscript = ""; if (speech.isHeld) rest() else phase = AssistantDictationPhase.Failed(result.message) }
        }
    }

    private fun handleSilence() {
        liveTranscript = ""; silences++
        if (speech.isHeld) rest()
        else if (!isManuallyMuted && silences < MAXIMUM_SILENCES) listen() else phase = AssistantDictationPhase.Idle
    }

    private fun submit(text: String) {
        if (watcherJob?.isActive == true) return
        val gen = ++turnGen
        liveTranscript = ""; pendingUserText = text; phase = AssistantDictationPhase.Thinking
        // Lazy, so a send that fails at once finds this job to cancel.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var before = 0; var watcher: VoiceTurnWatcher? = null
            chat.updates.collect { (messages, busy) ->
                if (gen != turnGen) return@collect
                if (watcher == null) { before = messages.size; watcher = VoiceTurnWatcher(before); chat.send(text); return@collect }
                if (messages.size > before) pendingUserText = ""
                val reply = watcher.observe(messages, busy) as? VoiceTurnWatcher.Result.Reply ?: return@collect
                if (gen != turnGen) return@collect
                watcherJob?.cancel(); watcherJob = null; pendingUserText = ""
                answered(reply.text)
            }
        }
        watcherJob = job; job.start()
    }

    private fun answered(reply: String) {
        if (!isActive) return
        if (reply.isBlank()) {
            if (!isCapturing) afterSpeech()
            return
        }
        if (isCapturing) { listener.cancel(); resetCapture() }
        listener.restoreAudioNow(); onBeforeSpeak(); phase = AssistantDictationPhase.Speaking
        speech.speak(reply, speaksWithHermes(), speechRate())
    }

    private fun speechEnded(outcome: ReplySpeaker.Outcome) {
        if (phase != AssistantDictationPhase.Speaking) return
        when (outcome) {
            ReplySpeaker.Outcome.Finished -> afterSpeech()
            ReplySpeaker.Outcome.Stopped -> rest()
            is ReplySpeaker.Outcome.Failed -> phase = AssistantDictationPhase.Failed(outcome.message)
        }
    }

    private fun afterSpeech() {
        if (!isActive || isManuallyMuted) phase = AssistantDictationPhase.Idle else { silences = 0; listen() }
    }

    companion object {
        const val MAXIMUM_SILENCES = 3

        fun create(
            context: Context, prefs: VoicePrefs, backend: () -> VoiceBackend?,
            chat: VoiceChatPort, speech: AssistantSpeech, words: () -> List<String> = { emptyList() }, onBeforeSpeak: () -> Unit = {},
            onConfirmationWords: (Any?, String) -> AssistantConfirmationOutcome = { _, _ -> AssistantConfirmationOutcome.NotMatched },
            onBusyChatWords: (String) -> Unit = {},
        ): AssistantDictationController {
            val vl = VoiceListener(context, backend)
            return AssistantDictationController(
                chat,
                object : AssistantDictationListener {
                    override var onLevel by vl::onLevel
                    override var onPartial by vl::onPartial
                    override var onTranscribing by vl::onTranscribing
                    override var onReady: (() -> Unit)? = null
                        set(value) {
                            field = value
                            vl.onReadyChanged = { ready -> if (ready) value?.invoke() }
                        }
                    override fun listen(engine: DictationEngine, words: List<String>, onResult: (VoiceListener.Result) -> Unit) = vl.listen(engine, words, manual = false, onResult = onResult)
                    override fun restoreAudioNow() = vl.restoreAudioNow()
                    override fun cancel() = vl.cancel()
                    override fun destroy() = vl.destroy()
                },
                speech,
                { prefs.voiceMessageEngine() }, { prefs.speaksWithHermes }, { prefs.readAloudSpeed.rate }, words, onBeforeSpeak,
                onConfirmationWords, onBusyChatWords,
            )
        }
    }
}
