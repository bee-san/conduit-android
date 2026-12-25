package app.conduit.android.voice

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.calls.ConduitCallManager
import app.conduit.android.data.tr
import app.conduit.android.launch.ActiveChatSnapshot
import app.conduit.android.ui.ChatViewModel
import app.conduit.android.voice.history.QueuedVoiceCall
import app.conduit.android.voice.history.VoiceCallEngine
import app.conduit.android.voice.history.VoiceCallLink
import app.conduit.android.voice.history.VoiceCallStore
import app.conduit.android.voice.history.VoiceResumePlan
import app.conduit.android.voice.history.VoiceTranscriptSave
import app.conduit.android.voice.history.VoiceTranscriptTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The view models of one chat screen, kept until everyone holding them lets
 * go: the screen, and a call that goes on after the screen was left.
 */
class ChatViewModelOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    private var holds = 0

    /**
     * The chat's screens that are composed, and started. Two for a moment when
     * a call's chat is opened on top of itself: what the first one cleans up
     * as it goes would be the second one's.
     */
    var composed = 0
    var visible = 0

    fun hold() { holds++ }

    fun release() {
        if (--holds == 0) viewModelStore.clear()
    }
}

/** A voice conversation and the chat it is attached to; it outlives the sheet that shows it. */
class LiveCall internal constructor(
    val controller: VoiceCall,
    val viewModel: ChatViewModel,
    val mode: VoiceMode,
    internal val answered: AnsweredCall? = null,
    internal val owner: ChatViewModelOwner? = null,
    /** The saved call this one continues. */
    internal val resuming: String? = null,
    internal val dashboard: String?,
) {
    internal val id: String = UUID.randomUUID().toString()

    /** Set once the call begins, after the questions for the microphone and the provider. */
    internal var startedAt = 0L
        private set
    private var startedTick = 0L
    internal var started by mutableStateOf(false)
        private set

    internal fun markStarted() {
        startedAt = System.currentTimeMillis()
        startedTick = SystemClock.elapsedRealtime()
        started = true
    }

    /** The chat's profile when the call began: the call is saved there. */
    val profile: String = viewModel.activeProfile

    /** Any mode but Classic, whose conversation ends with its sheet, as on iOS. */
    internal val isLive: Boolean get() = mode.isLive

    /** A running live call goes on without its sheet; one that failed or never began has nothing to go on with. */
    val canMinimise: Boolean get() = isLive && started && controller.state !is VoiceState.Failed

    var isMinimised by mutableStateOf(false)
        internal set

    /** A photo is on its way into the call's chat, and why the last one didn't get there: the sheet may be put away meanwhile. */
    internal var addingPhoto by mutableStateOf(false)
    internal var photoFailure by mutableStateOf<String?>(null)

    /** The picture waiting in the chat that the model already knows of. */
    internal var notedPicture: String? = null

    val elapsedSeconds: Int get() = if (started) ((SystemClock.elapsedRealtime() - startedTick) / 1000).toInt() else 0

    /** The id that opens the call's chat. */
    val chatId: String get() = viewModel.ids.stored.ifBlank { viewModel.ids.live.orEmpty() }

    /** The call's chat as the open one, for a picture that is asked about in the call. */
    internal fun openChat(): ActiveChatSnapshot {
        val state = viewModel.state.value
        return ActiveChatSnapshot(chatId, viewModel.trackedSessionIds() + chatId, profile, state.messages.isNotEmpty(), state.busy)
    }

    /** What was said, ready to save; null when the user never spoke, and for Classic, whose words are in the chat. */
    internal fun recording(settledOnly: Boolean): QueuedVoiceCall? {
        val engine = VoiceCallEngine.of(mode) ?: return null
        if (dashboard == null) return null
        val transcript = controller.transcript ?: return null
        val spoken = (if (settledOnly) transcript.settled else transcript.entries).toList()
        if (spoken.none { it.isUser }) return null
        val turns = buildList {
            if (resuming != null) add(CallTranscriptEntry(0, isUser = false, tr("Voice call resumed"), startedAt))
            addAll(spoken)
        }.mapIndexed { index, line ->
            VoiceTranscriptTurn(index, line.isUser, line.text.trim().take(MAXIMUM_TURN_CHARACTERS), line.at / 1000.0)
        }
        // A chat with nothing in it is in no list: a call there is kept as a row of its own.
        val chatId = viewModel.ids.stored.takeIf { stored ->
            stored.isNotBlank() && resuming == null && viewModel.state.value.messages.isNotEmpty()
        }
        val endedAt = System.currentTimeMillis()
        return QueuedVoiceCall(
            dashboard = dashboard,
            profile = profile,
            save = VoiceTranscriptSave(
                callId = id,
                engine = engine,
                turns = turns,
                sessionId = resuming,
                chatId = chatId,
                // With it the host tells the chat what was said; a scheduled run's chat takes no messages.
                ringId = answered?.ring?.call?.takeIf { it.id.isNotEmpty() && !it.scheduled && chatId != null }?.id,
            ),
            queuedAt = endedAt,
            link = chatId?.let {
                VoiceCallLink(
                    callId = id,
                    dashboard = dashboard,
                    profile = profile,
                    chatIds = listOfNotNull(viewModel.ids.live?.takeIf(String::isNotBlank), it).distinct(),
                    startedAt = startedAt,
                    endedAt = endedAt,
                )
            },
        )
    }

    private companion object {
        /** The longest turn the plugin keeps whole (voice_calls.py VOICE_MAX_TURN_CHARS). */
        const val MAXIMUM_TURN_CHARACTERS = 16_000
    }
}

/** What [LiveCalls] needs of the app around it. */
interface LiveCallHost {
    val prefs: VoicePrefs
    val store: VoiceCallStore

    /** Outlives every call: a call's save goes on after it. */
    val saveScope: CoroutineScope
    fun dashboard(): String?

    /** The controller of the chosen voice mode; [earlier] is what a resumed call is told. */
    fun createCall(viewModel: ChatViewModel, answered: AnsweredCall?, earlier: suspend () -> String): VoiceCall

    /** The conversation owns the microphone and the speaker: wake listening and Read Aloud step aside. */
    fun holdAudio(held: Boolean)

    /** [LiveCallService], which keeps the microphone open off screen. */
    fun runInBackground(running: Boolean)
}

/**
 * The one voice conversation that can run at a time, kept by the app rather
 * than by the screen that opened it (iOS `AppState+Voice.swift`:
 * `minimisedLiveVoice`, `beginVoiceCallRecording`,
 * `finishVoiceCallRecording`). Its sheet can be put away while a live call
 * runs, [LiveCallService] keeps the microphone open with the phone locked,
 * and the call's words are saved when it ends. Main thread only.
 */
class LiveCalls(private val host: LiveCallHost) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** One at a time, so a call's last checkpoint is never written after its end. */
    private val disk = Dispatchers.IO.limitedParallelism(1)

    var current: LiveCall? by mutableStateOf(null)
        private set

    /** The call's notification was tapped: the navigation opens the call's sheet and clears it. */
    val returnRequested = MutableStateFlow(false)

    /** The chat on screen, which shows its call's sheet by itself. */
    var chatOnScreen: ChatViewModel? = null
        private set
    private var screen: Any? = null

    /** What follows the running call; all of it stops with the call. */
    private var following: Job? = null
    private var onScreen = true

    /** Android turned down the call's service, so off screen nothing would show that the microphone is open. */
    private var serviceRefused = false
    private val watchdog = CallInactivityWatchdog(scope) {
        Log.i(VOICE_LOG_TAG, "ending an unattended call in the background")
        end()
    }

    /** The call a chat known by [ids] is on, for the chat's screen to go on with its view model. */
    fun callFor(ids: Collection<String>): LiveCall? =
        current?.takeIf { call -> call.viewModel.trackedSessionIds().any { it in ids } }

    /** [screen] shows [viewModel]'s chat. */
    fun chatShown(screen: Any, viewModel: ChatViewModel) {
        this.screen = screen
        chatOnScreen = viewModel
    }

    /** [screen] is gone: the chat's live call goes on in its bar, a Classic one ends. */
    fun chatLeft(screen: Any, viewModel: ChatViewModel, recreating: Boolean) {
        if (this.screen === screen) {
            this.screen = null
            chatOnScreen = null
        }
        val call = current?.takeIf { it.viewModel === viewModel } ?: return
        // The chat was opened on top of itself: the sheet is up there.
        if (recreating || chatOnScreen === viewModel) return
        if (call.canMinimise) minimise() else end(call)
    }

    /** Opens a conversation in [viewModel]'s chat. The sheet starts it once the microphone is allowed. */
    fun open(viewModel: ChatViewModel, owner: ChatViewModelOwner?, answered: AnsweredCall? = null): LiveCall {
        current?.let { running ->
            if (running.viewModel === viewModel && running.answered === answered) return running
            end()
        }
        val resuming = if (answered == null) savedCall(viewModel) else null
        val controller = host.createCall(viewModel, answered) {
            resuming?.let { row ->
                val said = VoiceResumePlan.turns(viewModel.state.value.messages)
                host.store.resumeContext(row, viewModel.activeProfile, said).instructionBlock()
            }.orEmpty()
        }
        val call = LiveCall(controller, viewModel, host.prefs.voiceMode, answered, owner, resuming, host.dashboard())
        owner?.hold()
        host.holdAudio(true)
        current = call
        following = Job(scope.coroutineContext[Job]).also { job ->
            if (answered != null) scope.launch(job) {
                answered.closed.first { it }
                end(call)
            }
        }
        return call
    }

    /** The saved call [viewModel]'s chat is, when voice there can go on with it. */
    fun savedCall(viewModel: ChatViewModel): String? =
        // Local Live's words are the chat's own turns: there is nothing to tell it again (iOS `canResumeVoiceCall`).
        if (host.prefs.voiceMode.voiceGoesTo == null || !host.prefs.saveVoiceCalls) null
        else host.store.savedCall(viewModel.trackedSessionIds(), viewModel.activeProfile)

    /** Whether [call] may go on off screen, with its notification. */
    fun runsOffScreen(call: LiveCall): Boolean = call.isLive || call.answered != null || host.prefs.keepListeningWhenLocked

    /** The microphone is allowed: the conversation begins. */
    fun start(call: LiveCall) {
        if (call !== current || call.started) return
        call.markStarted()
        host.store.begin(call.id)
        call.controller.start()
        if (runsOffScreen(call)) host.runInBackground(true)
        val job = following ?: return
        // Taken back in Settings while the call is in its bar: the provider hears nothing more.
        call.mode.voiceGoesTo?.let { provider ->
            scope.launch(job) {
                host.prefs.liveConsent.first { provider !in it }
                end(call)
            }
        }
        // The model can hang up by itself when the user says goodbye.
        scope.launch(job) {
            snapshotFlow { call.controller.isActive }.first { !it }
            end(call)
        }
        scope.launch(job) { checkpoint(call) }
    }

    /** Keeps what a running call said on the phone, in case Conduit is closed under it. */
    private suspend fun checkpoint(call: LiveCall) {
        var kept = 0
        while (true) {
            delay(CHECKPOINT_MS)
            val settled = call.controller.transcript?.settled.orEmpty().size
            if (settled == kept || !host.prefs.saveVoiceCalls) continue
            kept = settled
            call.recording(settledOnly = true)?.let { host.saveScope.launch(disk) { host.store.checkpoint(it) } }
        }
    }

    /** Runs [work] for [call] whether or not its sheet is up; the call's end cancels it. */
    fun launchDuring(call: LiveCall, work: suspend () -> Unit) {
        if (call === current) following?.let { scope.launch(it) { work() } }
    }

    fun minimise() {
        current?.takeIf { it.canMinimise }?.isMinimised = true
    }

    fun restore() {
        current?.isMinimised = false
    }

    fun toggleMute() {
        val controller = current?.controller ?: return
        if (controller.isMicrophonePaused) controller.listen() else controller.pauseMicrophone()
    }

    /** Ends a call on [dashboard], which is being forgotten, without saving it. */
    fun discard(dashboard: String) {
        current?.takeIf { it.dashboard == dashboard }?.let { end(it, save = false) }
    }

    /** Hangs up; [call] leaves a newer call alone. */
    fun end(call: LiveCall? = current, save: Boolean = true) {
        if (call == null || call !== current) return
        current = null
        watchdog.stop()
        call.controller.close()
        val said = if (save && host.prefs.saveVoiceCalls) call.recording(settledOnly = false) else null
        // What the save can't send stays queued.
        host.saveScope.launch(disk) {
            host.store.finish(call.id, said)
            // The chat of a resumed call is that call's row: show what was added to it.
            if (said != null && call.resuming != null) withContext(Dispatchers.Main) { call.viewModel.refresh() }
        }
        call.controller.release()
        call.answered?.let(ConduitCallManager::closeVoice)
        host.runInBackground(false)
        serviceRefused = false
        host.holdAudio(false)
        call.owner?.release()
        // Last: the end may come from one of these jobs.
        following?.cancel()
        following = null
    }

    /** [LiveCallService] couldn't start: the call listens only while Conduit is on screen. */
    fun onServiceRefused() {
        val call = current ?: return
        serviceRefused = true
        if (!onScreen) pauseWithoutService(call)
    }

    private fun pauseWithoutService(call: LiveCall) {
        // Android's call system shows an answered call by itself.
        if (serviceRefused && call.answered?.connection == null) call.controller.pauseMicrophone()
    }

    /** Conduit left the screen, or is back. */
    fun onForegroundChanged(foreground: Boolean) {
        onScreen = foreground
        val call = current?.takeIf { it.started } ?: return
        if (foreground) {
            watchdog.stop()
            if (serviceRefused) {
                serviceRefused = false
                host.runInBackground(true)
            }
            return
        }
        pauseWithoutService(call)
        if (call.isLive) {
            // Telecom shows an answered call; any other could be forgotten in a pocket.
            if (call.answered?.connection == null) watchdog.watch(call.controller, call.viewModel.state)
        } else if (call.answered == null && !host.prefs.keepListeningWhenLocked) {
            call.controller.pauseMicrophone()
        }
    }

    private companion object {
        const val CHECKPOINT_MS = 10_000L
    }
}
