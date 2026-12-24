package app.conduit.android.voice.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.voice.VoiceCall
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.VoiceState
import app.conduit.android.voice.VoiceTurnWatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * The Gemini Live voice conversation (iOS `GeminiLiveConversationController`,
 * `Conduit/Voice/GeminiLive/GeminiLiveConversationController.swift`): the
 * microphone streams to Gemini Live (credentials minted by the Hermes host),
 * the model's voice streams back, and what needs Hermes goes to the chat
 * this call is attached to through `ask_thread`; Hermes' reply is handed to
 * the model, which tells the user. Echo cancelling is the phone's
 * (`VOICE_COMMUNICATION`), so the user can talk over the model.
 *
 * Not ported: jobs, approvals by voice, Show on Screen, chat finding, memory
 * recall, spoken end phrases, background calls, thinking levels.
 * **Not built or run:** see the PR.
 */
class GeminiLiveConversationController(
    private val prefs: VoicePrefs,
    private val tokens: GeminiLiveTokenClient,
    private val chat: VoiceChatPort,
    /** Whether the user lets this provider hear them: asked before every call (iOS `missingConsent`). */
    private val hasConsent: () -> Boolean,
    private val languageTag: () -> String? = { null },
    private val http: OkHttpClient = OkHttpClient(),
    /** Gemini Live or Qwen Live: the same call, a different socket and voice. [tokens] must be the same provider's client. */
    val provider: DirectLiveProvider = tokens.provider,
    /** Grok only: opens the host's relay socket for one connection. */
    private val openRelay: (suspend (okhttp3.WebSocketListener) -> okhttp3.WebSocket?)? = null,
    /** Waiting screenshot or photo on the attached chat at setup time (Ask Hermes About Screen). */
    private val pendingPictureKind: () -> SharedPictureKind? = { null },
) : VoiceCall, GeminiLiveSession.Listener {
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

    /** What the status card says while the call connects (the sheet shows [state] otherwise). */
    override var isConnecting by mutableStateOf(false)
        private set

    override val interruptAvailable: Boolean get() = state == VoiceState.Speaking && !isOutputMuted

    /** The model's voice level from the speaker's own PCM (the call waveform's Speaking meter). */
    override val outputLevel: Float get() = speaker.outputLevel

    private var session: GeminiLiveSession? = null
    private var microphone: LiveMicrophone? = null
    private val speaker = LiveSpeaker { scope.launch { speakerDrained() } }
    private var personality: String? = null
    private var modelDone = true
    private var heardOpen = false
    private var repliedOpen = false
    private var startJob: Job? = null
    private var askJob: Job? = null
    private var ending = false
    private var endJob: Job? = null
    /** Hermes' replies and quiet background context notes waiting for the call to be quiet. */
    private data class QueuedNotice(val text: String, val turnComplete: Boolean)
    private val notices = ArrayDeque<QueuedNotice>()
    private var userSpeaking = false

    override fun start() {
        // Nothing reaches the provider, a credential for it included, until the user has allowed it.
        if (isActive || !hasConsent()) return
        isActive = true
        isConnecting = true
        ending = false
        state = VoiceState.Thinking
        DiagTraces.liveCall.begin(provider.displayName)
        startJob = scope.launch {
            try {
                val availability = tokens.availability()
                if (!availability.isAvailable) {
                    fail(availability.userFacingReason(provider) ?: GeminiLiveAvailability.notAvailable(provider))
                    return@launch
                }
                // Best effort: the persona only shapes the voice.
                personality = tokens.personality()
                val live = GeminiLiveSession(
                    client = http,
                    scope = scope,
                    freshToken = { tokens.freshToken().also { DiagTraces.liveCall.note("Credential received") } },
                    setup = { token, handle ->
                        GeminiLiveProtocol.setupMessage(
                            model = token.model,
                            systemInstruction = GeminiLiveInstructions.instructions(
                                personality = personality,
                                answerLength = LiveAnswerLength.of(prefs.liveAnswerLength),
                                languageName = GeminiLiveInstructions.languageName(languageTag()),
                                search = when (provider) {
                                    DirectLiveProvider.Gemini -> LiveSearch.Google
                                    DirectLiveProvider.Grok -> LiveSearch.Grok
                                    DirectLiveProvider.Qwen -> LiveSearch.None
                                },
                                pendingPictureKind = pendingPictureKind(),
                            ) + if (provider == DirectLiveProvider.Grok) GrokLiveAdapter.extraInstructions(java.time.ZonedDateTime.now()) else "",
                            functions = GeminiLiveInstructions.functions,
                            googleSearch = provider == DirectLiveProvider.Gemini,
                            voice = token.voice,
                            resumptionHandle = handle,
                        )
                    },
                    listener = this@GeminiLiveConversationController,
                    provider = provider,
                    openRelay = openRelay,
                )
                session = live
                live.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeminiLiveTokenException) {
                fail(e.message ?: GeminiLiveAvailability.notAvailable(provider))
            } catch (e: Exception) {
                fail(e.message ?: trf("%s isn't reachable right now.", provider.displayName))
            }
        }
    }

    // --- session callbacks (main thread) ---

    override fun onReady() {
        if (!isActive) return
        isConnecting = false
        // A new connection was never sent the photo a waiting note says it saw.
        notices.replaceAll {
            if (it.text == GeminiLiveInstructions.PHOTO_SEEN_NOTICE) it.copy(text = GeminiLiveInstructions.pendingPictureNotice(SharedPictureKind.PHOTO)) else it
        }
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
        if (state == VoiceState.Thinking && !isBusyWithHermes()) state = VoiceState.Listening
        flushNotices()
    }

    override fun onReconnecting() {
        if (!isActive) return
        isConnecting = true
        DiagTraces.liveCall.note("Dropped, reconnecting")
    }

    override fun onFailed(message: String) = fail(message)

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
                // A new user line starts after the model has answered. Qwen sends each utterance whole, so a second one joins with a space.
                if (!heardOpen) { lastHeard = ""; heardOpen = true; DiagTraces.liveCall.note("Heard the user") }
                else if (provider == DirectLiveProvider.Qwen && lastHeard.isNotEmpty()) lastHeard += " "
                lastHeard += event.text
                userSpeaking = true
                repliedOpen = false
            }
            is GeminiLiveProtocol.ServerEvent.OutputTranscription -> {
                if (!repliedOpen) { lastReply = ""; repliedOpen = true }
                lastReply += event.text
                heardOpen = false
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
                heardOpen = false
                userSpeaking = false
                if (!speaker.isPlaying) speakerDrained()
            }
            is GeminiLiveProtocol.ServerEvent.ToolCall -> event.calls.forEach { handle(it) }
            is GeminiLiveProtocol.ServerEvent.ToolCallCancellation -> Unit
            else -> Unit
        }
    }

    private fun speakerDrained() {
        if (!isActive) return
        if (modelDone && state == VoiceState.Speaking) state = if (isBusyWithHermes()) VoiceState.Thinking else VoiceState.Listening
        flushNotices()
    }

    // --- tools ---

    private fun handle(call: GeminiLiveProtocol.FunctionCall) {
        // The model writes the name: only one of ours is noted as it is.
        val known = call.name == GeminiLiveInstructions.ASK_THREAD || call.name == GeminiLiveInstructions.END_CONVERSATION
        DiagTraces.liveCall.note("Function ${if (known) call.name else "not known"}")
        when (call.name) {
            GeminiLiveInstructions.ASK_THREAD -> {
                val request = call.arguments["request"]?.trim().orEmpty()
                if (request.isEmpty()) {
                    respond(call, mapOf("error" to "The request was empty. Ask the user what they want Hermes to do."), GeminiLiveProtocol.Scheduling.WhenIdle)
                    return
                }
                if (askJob?.isActive == true) {
                    respond(call, mapOf("status" to "busy", "message" to "Hermes is still working on the last request. Tell the user to wait for it."), GeminiLiveProtocol.Scheduling.WhenIdle)
                    return
                }
                respond(call, mapOf("status" to "started", "message" to "Sent. Hermes' reply will arrive on this call."), GeminiLiveProtocol.Scheduling.Silent)
                askHermes(request)
            }
            GeminiLiveInstructions.END_CONVERSATION -> {
                respond(call, mapOf("status" to "ending"), null)
                beginEnding()
            }
            else -> respond(call, mapOf("error" to "Unknown function ${call.name}."), GeminiLiveProtocol.Scheduling.WhenIdle)
        }
    }

    private fun respond(call: GeminiLiveProtocol.FunctionCall, result: Map<String, String>, scheduling: GeminiLiveProtocol.Scheduling?) {
        session?.send(GeminiLiveProtocol.toolResponseMessage(call.id, call.name, result, scheduling))
    }

    /** Sends [request] to the attached chat and hands the model the reply once Hermes has finished. */
    private fun askHermes(request: String) {
        askJob?.cancel()
        askJob = scope.launch {
            var watcher: VoiceTurnWatcher? = null
            chat.updates.collect { (messages, busy) ->
                if (watcher == null) {
                    watcher = VoiceTurnWatcher(messages.size)
                    chat.send(request)
                    return@collect
                }
                val reply = watcher!!.observe(messages, busy) as? VoiceTurnWatcher.Result.Reply ?: return@collect
                val text = if (reply.text.isBlank()) GeminiLiveInstructions.EMPTY_REPLY_NOTICE else GeminiLiveInstructions.replyNotice(reply.text)
                notices += QueuedNotice(text, turnComplete = true)
                DiagTraces.liveCall.note("Hermes answered")
                askJob?.cancel()
                flushNotices()
            }
        }
    }

    private fun isBusyWithHermes() = askJob?.isActive == true

    /** Notifies an active live call quietly (`turnComplete = false`) when a screenshot arrives or is removed mid-call. */
    fun notePendingPicture(notice: String) {
        if (!isActive || ending) return
        notices += QueuedNotice(notice, turnComplete = false)
        flushNotices()
    }

    /**
     * A photo from the call screen's Camera, already waiting on the chat. A model that sees pictures is
     * sent [jpeg] at once; any other hears that Hermes has it.
     */
    fun sharePhoto(jpeg: ByteArray?) {
        val seen = jpeg != null && !ending && session?.sendPhoto(jpeg) == true
        notePendingPicture(if (seen) GeminiLiveInstructions.PHOTO_SEEN_NOTICE else GeminiLiveInstructions.pendingPictureNotice(SharedPictureKind.PHOTO))
    }

    /** Hermes' news goes out only while the call is quiet: the model is done and the user isn't talking. */
    private fun flushNotices() {
        if (notices.isEmpty() || ending || !modelDone || speaker.isPlaying || userSpeaking) return
        val live = session ?: return
        if (!live.isOpen) return
        // Drain silent context notes without triggering a model turn, then emit at most one prompt turn.
        while (notices.isNotEmpty()) {
            val next = notices.removeFirst()
            if (next.turnComplete) {
                live.send(GeminiLiveProtocol.textTurnMessage(next.text))
                modelDone = false
                break
            } else {
                live.send(GeminiLiveProtocol.contextNoteMessage(next.text))
            }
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

    /** Talks over the model: its speech stops and the call listens. */
    override fun interrupt() {
        speaker.flush()
        modelDone = true
        if (state == VoiceState.Speaking) state = VoiceState.Listening
    }

    override fun pauseMicrophone() {
        isMicrophonePaused = true
        microphone?.muted = true
        level = 0f
        // End the user's turn now rather than leave the server waiting for more audio.
        session?.send(GeminiLiveProtocol.audioStreamEndMessage())
    }

    override fun muteOutput(muted: Boolean) {
        isOutputMuted = muted
        speaker.muted = muted
        if (muted && state == VoiceState.Speaking) state = VoiceState.Listening
    }

    /** Ends the call: the model said goodbye and has gone quiet, or the user closed it. */
    private fun beginEnding() {
        if (ending) return
        ending = true
        microphone?.muted = true
        endJob?.cancel()
        endJob = scope.launch {
            // Let the goodbye finish: close once the model has been quiet for the grace, or at the timeout.
            var waited = 0L
            delay(END_GRACE_MS)
            while (waited < END_TIMEOUT_MS && (speaker.isPlaying || !modelDone)) {
                delay(250); waited += 250
            }
            close()
        }
    }

    override fun close() {
        if (!isActive && session == null) return
        DiagTraces.liveCall.end("Ended")
        isActive = false
        isConnecting = false
        startJob?.cancel()
        endJob?.cancel()
        askJob?.cancel()
        session?.stop(); session = null
        microphone?.stop(); microphone = null
        speaker.flush()
        notices.clear()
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
        askJob?.cancel()
        isConnecting = false
        level = 0f
        state = VoiceState.Failed(message)
    }

    private companion object {
        /** iOS `endGrace` / `endTimeout`. */
        const val END_GRACE_MS = 1_000L
        const val END_TIMEOUT_MS = 8_000L
    }
}
