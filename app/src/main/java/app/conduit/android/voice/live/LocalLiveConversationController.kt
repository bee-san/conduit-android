package app.conduit.android.voice.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.tr
import app.conduit.android.voice.VoiceCall
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoiceState
import app.conduit.android.voice.VoiceTurnWatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * The Local Live voice conversation (iOS `LocalLiveConversationController`, the Hermes-turns shape):
 * the microphone streams to the user's own speech server through the Hermes host's relay, the server
 * decides when the user finished and asks for a reply, and every ask becomes a Hermes turn in the
 * call's chat. Hermes' reply streams back as it is written, on the same socket, for the server to
 * speak; what the reply wrote to be seen goes on screen ([visualText]).
 *
 * The sheet is the same one Gemini Live uses, so this mirrors
 * [GeminiLiveConversationController]'s state and controls. Not ported: agent mode (Live > Local, its
 * fast model and jobs), approvals and clarify cards answered by voice (the chat's own cards stay
 * tappable), rich markdown for what is on screen, and background jobs.
 *
 * Not built or run: written without an Android SDK.
 */
class LocalLiveConversationController(
    private val client: LocalLiveClient,
    private val chat: VoiceChatPort,
    /** The host's relay socket for one connection: the app's `openLocalLiveRelay`. */
    private val openRelay: (suspend (WebSocketListener) -> WebSocket?)?,
    /** The chat runtime a turn runs on (the sheet passes the chat's live or stored id). */
    private val runtimeId: () -> String = { "" },
    /** Puts words into the reply already running (the sheet steers the chat's turn). */
    private val redirectTurn: suspend (String) -> LocalLiveRedirectResult = { LocalLiveRedirectResult.NotRunning },
) : VoiceCall, LocalLiveSession.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override var state: VoiceState by mutableStateOf(VoiceState.Idle)
        private set
    override var isMicrophonePaused by mutableStateOf(false)
        private set
    override var isOutputMuted by mutableStateOf(false)
        private set
    override var isActive by mutableStateOf(false)
        private set
    override var level by mutableFloatStateOf(0f)
        private set
    override var lastHeard by mutableStateOf("")
        private set
    override var lastReply by mutableStateOf("")
        private set

    /** What Hermes wrote for the screen (a table, code, links), kept out of the spoken words. */
    override var visualText: String by mutableStateOf("")

    override var isConnecting: Boolean by mutableStateOf(false)
        private set

    override val interruptAvailable: Boolean get() = state == VoiceState.Speaking && !isOutputMuted

    /** The model's voice level from the speaker's own PCM (the call waveform's Speaking meter). */
    override val outputLevel: Float get() = speaker.outputLevel

    private var session: LocalLiveSession? = null
    private var microphone: LiveMicrophone? = null
    private val speaker = LiveSpeaker { scope.launch { speakerDrained() } }
    private var modelDone = true
    private var repliedOpen = false

    /**
     * The server's whole-utterance transcripts mark the user talking; kept for the shape of the
     * controller this mirrors (its notices are not ported).
     */
    private var userSpeaking = false

    /** The chat's events while the runner follows Hermes' reply. */
    private var observeJob: Job? = null

    /** The turns, run as Hermes chat turns. Its backend is the app's chat port, below. */
    private val backend: LocalLiveTurnBackend = object : LocalLiveTurnBackend {
        override suspend fun resolveChat(): LocalLiveChat =
            LocalLiveChat(runtimeId().ifEmpty { FALLBACK_CHAT_RUNTIME_ID }, null)

        override suspend fun isBusy(chat: LocalLiveChat): Boolean =
            this@LocalLiveConversationController.chat.updates.first().second

        override suspend fun submit(chat: LocalLiveChat, text: String): LocalLiveSubmission {
            // The controller's chat port, not the [LocalLiveChat] this override receives.
            val port = this@LocalLiveConversationController.chat
            // The rows at the moment of sending: the answer is what comes after them.
            val first = port.updates.first()
            // A typed turn got there between the runner's check and this send.
            if (first.second) throw LocalLiveTurnBusyException()
            val before = first.first.size
            var forwarded = ""
            var writingSent = false
            var watcher: VoiceTurnWatcher? = null
            observeJob?.cancel()
            observeJob = scope.launch {
                port.updates.collect { (messages, busy) ->
                    val watching = watcher
                    if (watching == null) {
                        // Its events are this turn's from the send on.
                        watcher = VoiceTurnWatcher(before)
                        port.send(text)
                        return@collect
                    }
                    val current = VoiceTurnWatcher.replyAfter(messages, before)
                    if (current.startsWith(forwarded) && current.length > forwarded.length) {
                        val delta = current.substring(forwarded.length)
                        forwarded = current
                        runner.observe(LocalLiveReplyEvent.MessageDelta(chat.runtimeId, delta))
                    }
                    if (busy && !writingSent) {
                        writingSent = true
                        runner.observe(LocalLiveReplyEvent.Writing(chat.runtimeId))
                    }
                    val done = watching.observe(messages, busy)
                    if (done is VoiceTurnWatcher.Result.Reply) {
                        runner.observe(LocalLiveReplyEvent.MessageComplete(chat.runtimeId, current.ifEmpty { null }))
                        observeJob?.cancel()
                    }
                }
            }
            return LocalLiveSubmission.Started(chat.runtimeId)
        }

        override suspend fun redirect(sessionId: String, text: String): LocalLiveRedirectResult = redirectTurn(text)

        // answerWaiting / respondToApproval / respondToClarify keep the interface's defaults: the chat's
        // approval and clarify cards stay tappable, so the call never answers them itself.
    }

    /**
     * The turns, run as Hermes chat turns. It is built after [backend] because the backend reports each
     * reply event back through it; that only happens while a turn runs, long after both exist.
     */
    private val runner: LocalLiveTurnRunner = LocalLiveTurnRunner(backend)

    init {
        runner.onDelta = { id, text -> session?.sendTurnDelta(id, text) }
        runner.onDone = { id -> session?.sendTurnDone(id) }
        runner.onVisual = { markdown ->
            visualText = markdown
            true
        }
    }

    override fun start() {
        if (isActive) return
        isActive = true
        isConnecting = true
        state = VoiceState.Thinking
        DiagTraces.liveCall.begin("Local Live")
        scope.launch {
            val status = try {
                client.status()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: tr(LocalLiveProtocol.NOT_AVAILABLE_REASON))
                return@launch
            }
            val reason = LocalLiveStatus.unavailableReason(status)
            if (reason != null) {
                fail(tr(reason))
                return@launch
            }
            val relay = openRelay
            if (relay == null) {
                fail(tr(LocalLiveProtocol.SOCKET_UNAVAILABLE_REASON))
                return@launch
            }
            val live = LocalLiveSession(scope, relay, this@LocalLiveConversationController)
            session = live
            live.start()
        }
    }

    // --- session callbacks (main thread) ---

    override fun onReady() {
        if (!isActive) return
        isConnecting = false
        DiagTraces.liveCall.note("Session ready")
        if (microphone == null) {
            val mic = LiveMicrophone(
                onChunk = { chunk -> session?.sendAudio(chunk) },
                onLevel = { value -> scope.launch { level = if (state == VoiceState.Listening) value else 0f } },
            )
            if (!mic.start()) {
                DiagTraces.liveCall.note("Microphone didn't start")
                fail(tr("The microphone is not available right now."))
                return
            }
            DiagTraces.liveCall.note("Microphone on")
            mic.muted = isMicrophonePaused
            microphone = mic
        }
        if (state == VoiceState.Thinking && !runner.isFollowingReply) state = VoiceState.Listening
    }

    override fun onReconnecting() {
        if (!isActive) return
        isConnecting = true
        DiagTraces.liveCall.note("Dropped, reconnecting")
    }

    override fun onFailed(message: String) = fail(message)

    override fun onTurn(turnId: String, text: String) {
        if (!isActive) return
        // The server sends each utterance once, when it is done.
        lastHeard = text
        state = VoiceState.Thinking
        DiagTraces.liveCall.note("Turn started")
        runner.start(turnId, text)
    }

    override fun onTurnCancel(turnId: String) {
        // Only the speech stops: Hermes' reply still lands in the chat.
        DiagTraces.liveCall.note("Turn cancelled")
        runner.cancel(turnId)
    }

    override fun onTurnsDropped() = runner.dropTurn()

    override fun onEvent(event: GeminiLiveProtocol.ServerEvent) {
        if (!isActive) return
        when (event) {
            is GeminiLiveProtocol.ServerEvent.Audio -> {
                if (!isOutputMuted) speaker.play(event.pcm, event.sampleRate)
                if (modelDone) DiagTraces.liveCall.note("Voice starts")
                modelDone = false
                userSpeaking = false
                if (!isOutputMuted) state = VoiceState.Speaking
            }
            is GeminiLiveProtocol.ServerEvent.InputTranscription -> {
                // Whole utterances, one after another on the same call.
                lastHeard = if (lastHeard.isEmpty()) event.text else lastHeard + " " + event.text
                userSpeaking = true
            }
            is GeminiLiveProtocol.ServerEvent.OutputTranscription -> {
                // The spoken reply arrives as deltas: each one continues the same line.
                if (!repliedOpen) {
                    lastReply = ""
                    repliedOpen = true
                }
                lastReply += event.text
            }
            GeminiLiveProtocol.ServerEvent.Interrupted -> {
                DiagTraces.liveCall.note("Interrupted")
                speaker.flush()
                modelDone = true
                if (state == VoiceState.Speaking) state = VoiceState.Listening
            }
            GeminiLiveProtocol.ServerEvent.TurnComplete -> {
                DiagTraces.liveCall.note("Turn complete")
                modelDone = true
                if (!speaker.isPlaying) speakerDrained()
            }
            // SetupComplete is the session's alone (it starts the readiness check); a speech server
            // declares no tools.
            else -> Unit
        }
    }

    private fun speakerDrained() {
        if (!isActive) return
        if (modelDone && state == VoiceState.Speaking) {
            state = if (runner.isFollowingReply) VoiceState.Thinking else VoiceState.Listening
        }
    }

    /**
     * A pending background-job notice. Jobs aren't ported, so nothing calls this yet: it is the
     * routing point for a future notice feed. A Hermes-turns call drops the notice, because Hermes'
     * reply is already the call's turn (iOS `LocalLiveNoticeRoute`).
     */
    fun onBackgroundNotice(text: String) {
        when (
            LocalLiveNoticeHandling.forCall(
                runsAgentTurns = false,
                sessionIsReady = session?.isOpen == true,
                configuredAgent = false,
            )
        ) {
            // Unreachable until agent mode exists.
            LocalLiveNoticeHandling.DeliverAsUpdate -> Unit
            LocalLiveNoticeHandling.Drop -> Unit
        }
    }

    // --- controls ---

    /** Resumes the microphone after Pause mic (the call itself keeps listening). */
    override fun listen() {
        if (!isActive) return
        isMicrophonePaused = false
        microphone?.muted = false
        if (state == VoiceState.Idle || state is VoiceState.Failed) {
            if (state is VoiceState.Failed) restart() else state = VoiceState.Listening
        }
    }

    /**
     * Stops the reply that is playing: the server's response and this phone's playback. Not the chat's
     * turn: Hermes' reply still lands in the chat.
     */
    override fun interrupt() {
        speaker.flush()
        session?.cancelResponse()
        modelDone = true
        if (state == VoiceState.Speaking) state = VoiceState.Listening
    }

    override fun pauseMicrophone() {
        isMicrophonePaused = true
        microphone?.muted = true
        level = 0f
        // End the user's turn now rather than leave the server waiting for more audio.
        session?.sendSilenceEnd()
    }

    override fun muteOutput(muted: Boolean) {
        isOutputMuted = muted
        speaker.muted = muted
        if (muted && state == VoiceState.Speaking) state = VoiceState.Listening
    }

    override fun close() {
        if (!isActive && session == null) return
        DiagTraces.liveCall.end("Ended")
        isActive = false
        isConnecting = false
        observeJob?.cancel()
        runner.reset()
        session?.stop(); session = null
        microphone?.stop(); microphone = null
        speaker.flush()
        visualText = ""
        repliedOpen = false
        level = 0f
        state = VoiceState.Idle
    }

    override fun release() {
        close()
        speaker.release()
        scope.cancel()
    }

    private fun restart() {
        close()
        start()
    }

    private fun fail(message: String) {
        DiagTraces.liveCall.end("Failed")
        session?.stop(); session = null
        microphone?.stop(); microphone = null
        speaker.flush()
        observeJob?.cancel()
        runner.reset()
        isConnecting = false
        level = 0f
        state = VoiceState.Failed(message)
    }

    private companion object {
        /** The runtime a turn runs on when the chat hasn't been opened yet. */
        const val FALLBACK_CHAT_RUNTIME_ID = "voice-chat"
    }
}
