package app.conduit.android.voice.live

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.dashboardErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * One GPT-Live session (iOS `GPTLiveSession`): the WebRTC offer goes to the Hermes host, which starts the call and
 * returns GPT-Live's answer, and the session is ready once GPT-Live reports `session.started` on the data channel.
 *
 * GPT-Live takes no new offer on a call it already answered, so a lost connection ends the session as
 * [State.Dropped], and the controller opens another one for the same call. Used on the main thread, and only once.
 */
class GptLiveSession(
    private val scope: CoroutineScope,
    private val client: GptLiveClient,
    private val billing: GptLiveBilling,
    private val history: List<JsonObject>,
    /** The voice for this call; null keeps the host's. */
    private val voice: String?,
    private val briefing: String,
    private val listener: Listener,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    makePeer: (GptLivePeer.Listener) -> GptLivePeer,
) : GptLivePeer.Listener {
    sealed class State {
        data object Connecting : State()
        data object Ready : State()

        /** A ready session's connection was lost. */
        data object Dropped : State()

        /** GPT-Live ended the session itself. */
        data object Ended : State()

        /** [isTerminal]: the host would refuse another try as well. */
        data class Failed(val message: String, val isTerminal: Boolean) : State()
    }

    interface Listener {
        fun onStateChange(session: GptLiveSession, state: State)
        fun onEvent(event: GptLiveProtocol.ServerEvent)
    }

    var state: State = State.Connecting
        private set

    /** The host's answer, once it came. */
    var answer: GptLiveSessionAnswer? = null
        private set
    val dialect: GptLiveProtocol.Dialect get() = answer?.dialect ?: GptLiveProtocol.Dialect.Frameless

    private val peer = makePeer(this)
    private val turns = GptLiveProtocol.TurnAssembler()
    private var isOver = false
    private var isConnected = false
    private var startDeadline = 0L
    private var startWaitExtended = false
    private var connectJob: Job? = null
    private var startWatchdog: Job? = null
    private var reconnectWatchdog: Job? = null
    private var userQuiet: Job? = null
    private var modelQuiet: Job? = null

    val inputLevel: Float get() = peer.inputLevel
    val outputLevel: Float get() = peer.outputLevel

    fun start() {
        connectJob = scope.launch { connect() }
    }

    private suspend fun connect() {
        try {
            val offer = peer.makeOffer()
            val answer = client.createSession(offer, billing, history, voice, briefing)
            this.answer = answer
            peer.acceptAnswer(answer.sdp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GptLiveException) {
            return fail(e.message.orEmpty(), e.isTerminal)
        } catch (e: Exception) {
            return fail(dashboardErrorMessage(e))
        }
        // GPT-Live can start before this resumes.
        if (state == State.Connecting) armStartWatchdog(START_TIMEOUT_MS)
    }

    private fun armStartWatchdog(wait: Long) {
        startDeadline = now() + wait
        startWatchdog?.cancel()
        startWatchdog = scope.launch {
            delay(wait)
            if (!isConnected && !startWaitExtended) {
                // Still negotiating, as on cellular through a VPN: one more window.
                startWaitExtended = true
                armStartWatchdog(START_TIMEOUT_MS)
            } else {
                fail(notStartedMessage())
            }
        }
    }

    // --- the peer ---

    override fun onConnected() {
        if (isOver || isConnected) return
        isConnected = true
        // A connection that came up late still gets its time to start.
        if (state == State.Connecting && startWatchdog != null && now() + START_AFTER_CONNECT_MS > startDeadline) {
            armStartWatchdog(START_AFTER_CONNECT_MS)
        }
    }

    override fun onInterrupted(interrupted: Boolean) {
        reconnectWatchdog?.cancel()
        reconnectWatchdog = null
        if (isOver || !interrupted) return
        reconnectWatchdog = scope.launch {
            delay(RECONNECT_GRACE_MS)
            onDisconnected()
        }
    }

    override fun onDisconnected() {
        when {
            isOver -> Unit
            state == State.Ready -> finish(State.Dropped)
            answer != null -> fail(notStartedMessage())
            else -> fail(tr("The GPT-Live connection was lost."))
        }
    }

    override fun onMicrophoneFailed() = fail(tr("The microphone is not available right now."), isTerminal = true)

    override fun onMessage(text: String) {
        if (isOver) return
        val event = GptLiveProtocol.decode(text) ?: return
        if (dialect == GptLiveProtocol.Dialect.Frameless) {
            process(event)
            return
        }
        for (assembled in turns.receive(event, now())) {
            process(assembled)
            if (isOver) return
        }
        modelQuiet?.cancel()
        if (turns.hasOpenAssistantTurn) {
            modelQuiet = scope.launch {
                delay(GptLiveProtocol.MODEL_QUIET_MS)
                turns.flushAssistantTurn()?.let(::process)
            }
        }
        // Only the user's own words put off the end of their turn: the model may talk over them.
        if (event is GptLiveProtocol.ServerEvent.InputTranscript || !turns.hasOpenUserTurn) userQuiet?.cancel()
        if (event is GptLiveProtocol.ServerEvent.InputTranscript) {
            userQuiet = scope.launch {
                delay(GptLiveProtocol.USER_QUIET_MS)
                turns.flushUserTurn()?.let(::process)
            }
        }
    }

    private fun process(event: GptLiveProtocol.ServerEvent) {
        when (event) {
            is GptLiveProtocol.ServerEvent.SessionStarted -> if (state == State.Connecting) {
                startWatchdog?.cancel()
                change(State.Ready)
            }
            is GptLiveProtocol.ServerEvent.Error -> if (state == State.Connecting) {
                fail(
                    if (event.message.isEmpty()) tr("GPT-Live didn't start the conversation. Try again.")
                    else trf("GPT-Live refused the conversation: %s", event.message),
                )
            }
            is GptLiveProtocol.ServerEvent.SessionClosed -> finish(State.Ended)
            else -> listener.onEvent(event)
        }
    }

    // --- the call ---

    /** Adds [text] to the session, or to the delegation it answers. False when none of it went out. */
    fun append(text: String, channel: GptLiveProtocol.Channel, delegationId: String? = null): Boolean {
        if (state != State.Ready) return false
        val messages = GptLiveProtocol.appendMessages(text, channel, delegationId, dialect)
        // Sent in part counts as sent, so that nothing is said twice.
        return messages.isEmpty() || messages.takeWhile { peer.send(it.toString()) }.isNotEmpty()
    }

    fun setMicrophoneEnabled(enabled: Boolean) = peer.setMicrophoneEnabled(enabled)
    fun setSpeakerEnabled(enabled: Boolean) = peer.setSpeakerEnabled(enabled)

    /** Ends the session without telling the listener. */
    fun stop() {
        if (isOver) return
        if (state == State.Ready) peer.send(GptLiveProtocol.closeMessage().toString())
        tearDown()
    }

    private fun fail(message: String, isTerminal: Boolean = false) = finish(State.Failed(message, isTerminal))

    private fun finish(end: State) {
        if (isOver) return
        tearDown()
        change(end)
    }

    private fun change(to: State) {
        state = to
        listener.onStateChange(this, to)
    }

    private fun tearDown() {
        isOver = true
        peer.close()
        listOf(startWatchdog, reconnectWatchdog, userQuiet, modelQuiet, connectJob).forEach { it?.cancel() }
    }

    /** With a ChatGPT voice the plan doesn't offer, the offer is answered and then nothing connects. */
    private fun notStartedMessage(): String =
        if (billing == GptLiveBilling.Subscription && voice != null) {
            trf(
                "GPT-Live didn't start the conversation. If your ChatGPT plan doesn't offer the voice %s, pick another in GPT-Live's settings.",
                GptLiveClient.voiceName(voice),
            )
        } else {
            tr("GPT-Live didn't start the conversation. Try again.")
        }

    companion object {
        /** iOS `startTimeout`: how long GPT-Live has to start the session after the answer. */
        const val START_TIMEOUT_MS = 15_000L

        /** iOS `startAfterConnect`: the least time it has once WebRTC connects. */
        const val START_AFTER_CONNECT_MS = 10_000L

        /** iOS `reconnectGrace`: how long an interrupted connection may take to come back on its own. */
        const val RECONNECT_GRACE_MS = 6_000L
    }
}
