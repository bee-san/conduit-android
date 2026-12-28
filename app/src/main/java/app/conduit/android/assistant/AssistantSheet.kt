package app.conduit.android.assistant

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.*
import app.conduit.android.ConduitApp
import app.conduit.android.data.*
import app.conduit.android.phone.PhoneAutoAdded
import app.conduit.android.phone.PhoneChangeFailure
import app.conduit.android.phone.PhoneChangePrompt
import app.conduit.android.proto.*
import app.conduit.android.proto.Role as MessageRole
import app.conduit.android.ui.*
import app.conduit.android.ui.orbs.*
import app.conduit.android.ui.theme.*
import app.conduit.android.voice.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private const val REDUCED_EXIT_MS = 120L
private const val PAUSED_ORB_ALPHA = 0.5f
private val SWIPE_UP_TRIGGER_DP = 56.dp
private val SWIPE_UP_MAX_LIFT_DP = 36.dp

internal data class ParsedUserPrompt(val screenContextApp: String?, val body: String)

internal fun parseScreenContextBubble(text: String): ParsedUserPrompt {
    val prefix = "[Screen context — App: "
    val end = if (text.startsWith(prefix)) text.indexOf(']') else -1
    if (end <= prefix.length) return ParsedUserPrompt(null, text)
    val appLabel = text.substring(prefix.length, end).substringBefore(" | URL:").trim().ifEmpty { null }
    val rest = text.substring(end + 1).trimStart('\n')
    val split = rest.indexOf("\n\n")
    return ParsedUserPrompt(appLabel, if (split >= 0) rest.substring(split + 2).trim() else "")
}

internal data class AssistantStageState(
    val mode: AssistantMode = AssistantMode.Voice, val headerTitle: String = "", val lockScreenMode: Boolean = false,
    val chatState: ChatState = ChatState(), val errorMessage: String? = null, val permissionDenied: Boolean = false,
    val dictationPhase: AssistantDictationPhase = AssistantDictationPhase.Idle, val isListeningReady: Boolean = false,
    val isManuallyMuted: Boolean = false, val micLevel: Float = 0f, val liveTranscript: String = "",
    val pendingUserText: String = "", val animateOrb: Boolean = false, val reduceMotion: Boolean = false,
    val canAttachScreenshot: Boolean = false, val canAttachText: Boolean = false, val attachScreenshot: Boolean = false,
    val attachText: Boolean = false, val systemContextBlocked: Boolean = false, val waitingForContext: Boolean = false,
    val draft: String = "", val sendingPrompt: Boolean = false, val speakTypedReplies: Boolean = false,
    val phoneChangeBatch: List<PhoneChangePrompt> = emptyList(), val phoneChangeWaiting: Int = 0,
    val phoneAutoAdded: PhoneAutoAdded? = null, val canOpenClock: Boolean = false,
    val phoneChangeError: PhoneChangeFailure? = null, val speech: AssistantSpeech.State = AssistantSpeech.State.None,
    val leavesBubble: Boolean = false,
) {
    val botName: String get() = headerTitle.trim().ifEmpty { "Hermes" }
    val holdsReply: Boolean get() = speech != AssistantSpeech.State.None
    val isMicMuted: Boolean get() = isManuallyMuted || dictationPhase != AssistantDictationPhase.Listening
    private val pendingApproval: Approval? get() = chatState.approval?.takeIf { !lockScreenMode && it.status == ApprovalStatus.Pending }
    val hasMultipleConfirmations: Boolean get() = !lockScreenMode && phoneChangeBatch.isNotEmpty() && pendingApproval != null
    val hasPendingConfirmation: Boolean get() = !lockScreenMode && !hasMultipleConfirmations && (phoneChangeBatch.isNotEmpty() || pendingApproval != null)
}

internal data class AssistantStageActions(
    val onToggleScreenshot: () -> Unit = {}, val onToggleText: () -> Unit = {},
    val onToggleMic: () -> Unit = {}, val onToggleSpeech: () -> Unit = {},
    val onOpenLiveCall: () -> Unit = {}, val onOpenInConduit: () -> Unit = {},
    val onModeChange: (AssistantMode) -> Unit = {}, val onClose: () -> Unit = {},
    val onMinimise: (() -> Unit)? = null,
    val onDraftChange: (String) -> Unit = {}, val onToggleSpeakTyped: () -> Unit = {},
    val onSubmitTyped: () -> Unit = {}, val onStopChat: () -> Unit = {},
    val onAnswerPhoneChange: (List<PhoneChangePrompt>, Boolean) -> Unit = { _, _ -> }, val onUndoAutoAdded: () -> Unit = {},
    val onDismissAutoAdded: () -> Unit = {}, val onOpenClock: () -> Unit = {},
    val onDismissChangeError: () -> Unit = {}, val onAnswerApproval: (Approval, String) -> Unit = { _, _ -> },
)

@Composable
internal fun AssistantOverlay(activity: AssistantActivity) {
    val reduceMotion = rememberReduceMotion()
    val gen = activity.launchGeneration; val gate = activity.gate
    var visible by remember(gen) { mutableStateOf(false) }
    var dismissing by remember(gen) { mutableStateOf(false) }
    var minimising by remember(gen) { mutableStateOf(false) }
    // Not local functions: references to those count as equal across launches, so the buttons would keep the last launch's state.
    val requestDismiss: () -> Unit = { if (!dismissing) { dismissing = true; visible = false; activity.stopVoiceForDismiss() } }
    val requestMinimise: () -> Unit = { if (!dismissing) { minimising = true; dismissing = true; visible = false; activity.beginMinimise() } }
    fun finishDismiss() { if (minimising) activity.minimise() else activity.closeOverlay() }

    LaunchedEffect(gen, gate != AssistantGate.Checking) { if (gate != AssistantGate.Checking && !dismissing) visible = true }
    LaunchedEffect(dismissing, gen) {
        if (!dismissing) return@LaunchedEffect
        delay(if (reduceMotion) REDUCED_EXIT_MS else ConduitMotion.PROFILE_FADE_OUT_MS.toLong())
        finishDismiss()
    }
    BackHandler { if (dismissing) finishDismiss() else requestDismiss() }
    if (gate == AssistantGate.Checking) { Box(Modifier.fillMaxSize()); return }
    val chat = activity.session?.chat
    val hasMessages by remember(chat) { chat?.state?.map { it.messages.isNotEmpty() }?.distinctUntilChanged() ?: flowOf(false) }.collectAsStateWithLifecycle(false)
    val leavesBubble = activity.bubbleAllowed && hasMessages && !activity.lockScreenMode && gate == AssistantGate.Ready

    AssistantScaffold(
        visible, reduceMotion, if (leavesBubble) requestMinimise else requestDismiss,
        closeLabel = if (leavesBubble) tr("Minimize assistant") else tr("Close assistant"),
        onSwipeUp = if (gate == AssistantGate.Ready) activity::openInConduit else null,
        triggerGeneration = gen, emphasizeTrigger = gate == AssistantGate.Ready,
        shrinksTo = if (minimising && leavesBubble && !reduceMotion) activity.assistantPrefs.run { TransformOrigin(if (bubbleOnLeft) 0f else 1f, bubbleHeight * 0.9f) } else null,
    ) {
        Crossfade(targetState = gate, animationSpec = ConduitMotion.settleSpec(reduceMotion), label = "assistantStage") { g ->
            when (g) {
                AssistantGate.SignedOut -> AssistantGateBody(tr("Conduit isn't signed in"), tr("Sign in to Conduit to use the assistant."), tr("Open Conduit"), activity::openInConduit, requestDismiss)
                AssistantGate.Locked -> AssistantGateBody(tr("Unlock Conduit"), tr("Unlock with biometrics to use the assistant."), tr("Unlock Conduit"), activity::unlock, requestDismiss, enabled = !activity.unlocking)
                AssistantGate.Ready -> AssistantReadyContent(activity, reduceMotion, leavesBubble, requestDismiss, requestMinimise)
                AssistantGate.Checking -> Unit
            }
        }
    }
}

@Composable
internal fun rememberAssistantContextSnapshot(store: AssistantContextStore?, token: String?): AssistantContextSnapshot? {
    var snapshot by remember { mutableStateOf<AssistantContextSnapshot?>(null) }
    LaunchedEffect(store, token) {
        snapshot = store?.forToken(token)
        store?.state?.collect { snapshot = store.forToken(token) }
    }
    // Extend once per token. A separate effect waits for expiry; keying extension on expiresAt
    // would loop because extendSession publishes a fresh expiry.
    LaunchedEffect(store, snapshot?.token) {
        snapshot?.let { store?.extendSession(it.token) }
    }
    LaunchedEffect(snapshot?.token, snapshot?.expiresAtMs) {
        val snap = snapshot ?: return@LaunchedEffect
        val wait = snap.expiresAtMs - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        snapshot = null
    }
    return snapshot
}

@Composable
internal fun AssistantGateBody(title: String, message: String, actionLabel: String, onAction: () -> Unit, onClose: () -> Unit, enabled: Boolean = true) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD)) {
        AssistantTitleRow(title, onClose)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = ConduitColors.TextSecondary)
        ConduitAccentButton(actionLabel, onAction, Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled = enabled)
    }
}

@Composable
private fun AssistantReadyContent(activity: AssistantActivity, reduceMotion: Boolean, leavesBubble: Boolean, onClose: () -> Unit, onMinimise: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as? ConduitApp ?: return
    val session = activity.session ?: run {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD)) {
            AssistantTitleRow(tr("Digital assistant"), onClose)
            activity.errorMessage?.let { SettingsNoticeBanner(message = it, isError = true) }
            if (activity.loadingConversation || activity.errorMessage == null) WorkingRow(tr("Preparing the assistant…"))
        }
        return
    }
    val chat = session.chat
    val view = LocalView.current
    val state by chat.state.collectAsStateWithLifecycle()
    val roster by chat.botRoster.collectAsStateWithLifecycle()
    val rosterByName = remember(roster) { roster.associateBy { it.name } }
    val prefs = app.assistantPrefs
    val lock = activity.lockScreenMode
    val phoneController = app.phoneSyncController
    val phoneUi by phoneController.uiState.collectAsStateWithLifecycle()
    val phonePrompts by phoneController.prompts.collectAsStateWithLifecycle()
    val phoneAutoAdded by phoneController.autoAdded.collectAsStateWithLifecycle()
    val phoneChangeError by phoneController.changeError.collectAsStateWithLifecycle()
    val onBoundDashboard = phoneUi.preferences.destination?.dashboardId?.let { it == phoneUi.destination?.dashboardId } == true
    val phoneBatch = if (onBoundDashboard) PhoneChangeWording.batchablePrompts(phonePrompts) else emptyList()
    val visiblePhoneBatch = if (lock) emptyList() else phoneBatch
    val visibleAutoAdded = if (onBoundDashboard && !lock) phoneAutoAdded else null
    val visibleChangeError = if (onBoundDashboard && !lock) phoneChangeError else null
    val canOpenClock = remember(visibleAutoAdded?.id) { visibleAutoAdded?.isTimer == true && phoneController.alarmSource.canShowSystemTimers }
    val canCheckPhoneChanges = !lock && onBoundDashboard && phoneUi.preferences.takesChanges
    LaunchedEffect(visibleAutoAdded?.id) { visibleAutoAdded?.let { delay(8_000L); phoneController.dismissAutoAdded(it) } }
    LaunchedEffect(visibleChangeError?.id) { visibleChangeError?.let { delay(8_000L); phoneController.dismissChangeError(it) } }
    LaunchedEffect(chat, state.busy, canCheckPhoneChanges) {
        if (!canCheckPhoneChanges) return@LaunchedEffect
        if (!state.busy) {
            if (phoneController.prompts.value.isEmpty()) phoneController.checkPendingChanges()
            return@LaunchedEffect
        }
        delay(2_000L)
        while (true) {
            if (phoneController.prompts.value.isEmpty()) phoneController.checkPendingChanges()
            else phoneController.prompts.first { it.isEmpty() }
            delay(4_000L)
        }
    }
    var staleApprovalNotice by remember(chat) { mutableStateOf<String?>(null) }
    LaunchedEffect(staleApprovalNotice) { if (staleApprovalNotice != null) { delay(4_000L); staleApprovalNotice = null } }
    val pendingApproval = state.approval?.takeIf { !lock && it.status == ApprovalStatus.Pending }
    val hasMultipleConfirmations = visiblePhoneBatch.isNotEmpty() && pendingApproval != null
    val confirmationKey: Any? = when {
        hasMultipleConfirmations -> null
        visiblePhoneBatch.isNotEmpty() -> "p:${visiblePhoneBatch.joinToString(",") { it.id }}"
        else -> pendingApproval
    }
    val latestConfirm = rememberUpdatedState<(Any?, String) -> AssistantConfirmationOutcome>({ expectedKey, raw ->
        matchAssistantConfirmation(
            expectedKey = expectedKey,
            currentKey = confirmationKey,
            hasMultipleConfirmations = hasMultipleConfirmations,
            raw = raw,
            phoneBatch = visiblePhoneBatch,
            pendingApproval = pendingApproval,
            onPhoneAnswer = { batch, ok ->
                staleApprovalNotice = null
                phoneController.answerChanges(batch, ok)
                if (ok) Haptics.success(view) else Haptics.selection(view)
            },
            onApprovalAnswer = { approval, choice ->
                if (chat.answerApproval(approval, choice)) {
                    staleApprovalNotice = null
                    if (choice != "deny") Haptics.success(view) else Haptics.selection(view)
                    true
                } else {
                    Haptics.error(view)
                    staleApprovalNotice = tr("That approval changed — try again.")
                    false
                }
            },
        )
    })
    // One owner for both modes, so opening or closing the keyboard never cuts a reply off.
    val speech = remember(chat) { session.speech ?: AssistantSpeech(ReplySpeaker(context) { app.voiceBackend }.forAssistant()) }
    DisposableEffect(speech) {
        activity.activeSpeech = speech
        speech.onChange = activity::syncReply
        onDispose {
            if (activity.activeSpeech === speech) activity.activeSpeech = null
            speech.shutdown()
        }
    }
    val latestBusyChat = rememberUpdatedState<(String) -> Unit>({ text -> speech.stop(); chat.queue(text, spoken = true) })
    var mode by remember(chat, lock) { mutableStateOf(if (!lock && !activity.startsWithVoice) AssistantMode.Keyboard else AssistantMode.Voice) }
    val store = activity.contextStore
    val snapshot = rememberAssistantContextSnapshot(store, activity.token)
    var systemAccess by remember { mutableStateOf(AssistantRole.systemScreenAccess(context)) }
    var hasMicPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var permissionDenied by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        systemAccess = AssistantRole.systemScreenAccess(context)
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        hasMicPermission = granted
        if (granted) permissionDenied = false
        onPauseOrDispose {}
    }

    var attachShot by remember(chat) { mutableStateOf(false) }
    var attachText by remember(chat) { mutableStateOf(false) }
    val offer = prefs.offerScreenContext && !lock
    val canShot = offer && snapshot?.screenshot != null
    val canText = offer && snapshot?.screen?.hasContent == true
    LaunchedEffect(canShot, canText) {
        if (!canShot) attachShot = false
        if (!canText) attachText = false
    }
    val useShot = attachShot && canShot
    val useText = attachText && canText
    val clearContext = {
        attachShot = false
        attachText = false
    }
    val latestUseText = rememberUpdatedState(useText)
    val latestUseShot = rememberUpdatedState(useShot)

    var dictationRef by remember(chat) { mutableStateOf<AssistantDictationController?>(null) }
    val voicePort = remember(activity, chat) {
        object : VoiceChatPort {
            override val updates = chat.state.map { it.messages to it.busy }
            override val waitsForUser = combine(chat.state, phoneController.prompts) { now, cards -> now.needsUser || cards.isNotEmpty() }
            override suspend fun awaitOpen() { chat.awaitOpen() }
            override fun send(text: String) = activity.sendPrompt(text, latestUseText.value, latestUseShot.value, { speech.stop(); clearContext() }, spoken = true) { dictationRef?.onSendFailed() }
            override fun stop() = chat.stop()
        }
    }
    val turn = remember(chat) {
        AssistantTurn(voicePort) { text ->
            app.readAloud.stop()
            speech.speak(text, app.voicePrefs.speaksWithHermes, app.voicePrefs.readAloudSpeed.rate, isWhole = false)
        }
    }
    DisposableEffect(turn) {
        activity.activeTurn = turn
        turn.onChange = activity::syncReply
        onDispose { turn.end(); if (activity.activeTurn === turn) activity.activeTurn = null }
    }
    DisposableEffect(turn, mode) { onDispose { if (!turn.isReading) turn.end() } }
    val dictation = remember(chat, mode) {
        AssistantDictationController.create(
            context, app.voicePrefs, { app.voiceBackend }, voicePort, speech, turn,
            { DictationCustomWords.load(context) },
            onConfirmationWords = { key, raw -> latestConfirm.value(key, raw) },
            onBusyChatWords = { text -> latestBusyChat.value(text) },
        )
    }
    // Left in the keyboard view, only the bubble uses it.
    val controller = dictation.takeIf { mode == AssistantMode.Voice }
    dictationRef = dictation
    LaunchedEffect(controller, confirmationKey) { controller?.setConfirmationKey(confirmationKey) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPermission = granted
        permissionDenied = !granted
        if (!granted && !lock) mode = AssistantMode.Keyboard
    }
    val requestMicPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(controller) { if (controller != null && !hasMicPermission) requestMicPermission() }
    // Wake listening stays off for the voice loop, and for a reply that carries on under the keyboard.
    val holdsAudio = (controller != null && hasMicPermission) || speech.isHeld
    LifecycleStartEffect(holdsAudio) {
        activity.setVoiceActive(holdsAudio)
        onStopOrDispose { activity.setVoiceActive(false) }
    }
    LifecycleStartEffect(controller, hasMicPermission) {
        if (controller?.isAway == true) controller.comeBack(listens = activity.startsWithVoice)
        else if (hasMicPermission) controller?.start()
        // The activity ends the loop if there is no reply to keep.
        onStopOrDispose { controller?.leave() }
    }
    DisposableEffect(dictation) {
        activity.activeDictation = controller
        activity.follow(dictation)
        onDispose {
            if (activity.activeDictation === controller) activity.activeDictation = null
            if (activity.bubbleDictation === dictation) activity.bubbleDictation = null
            dictation.release()
        }
    }

    var draft by rememberSaveable(chat) { mutableStateOf("") }
    var draftConfirmationKey by remember(chat) { mutableStateOf<Any?>(null) }
    var speakTyped by remember { mutableStateOf(prefs.speakTypedReplies) }
    // Opened again with nothing being said, it starts the way it is set to.
    LaunchedEffect(activity.returns) {
        if (!lock && !speech.isHeld && !turn.isWaiting && !state.busy && (draft.isBlank() || activity.byWakePhrase) && (hasMicPermission || !activity.startsWithVoice)) {
            mode = if (!activity.startsWithVoice) AssistantMode.Keyboard else AssistantMode.Voice
        }
    }

    val headerTitle = profileDisplayName(session.profile, rosterByName)
    val pictures = rememberBotPictures(read = { chat.botPicture(it) }, store = app.botPictureStore)
    val canSwitchProfile = !lock && state.messages.isEmpty() && !state.busy && activity.profiles.size > 1
    val blocked = offer && !canShot && !canText && (
        systemAccess.allDisabled ||
            snapshot?.let { it.complete && !it.expectAssist && !it.expectScreenshot } == true
        )
    val waitingForContext = offer && !canShot && !canText && snapshot != null && !snapshot.complete

    AssistantReadyStage(
        AssistantStageState(
            if (mode == AssistantMode.Voice && controller != null) AssistantMode.Voice else AssistantMode.Keyboard,
            headerTitle, lock, state, staleApprovalNotice ?: activity.errorMessage, permissionDenied,
            controller?.phase ?: AssistantDictationPhase.Idle, controller?.isListeningReady == true, controller?.isManuallyMuted == true,
            0f, controller?.liveTranscript.orEmpty(), controller?.pendingUserText.orEmpty(),
            app.voicePrefs.animateCallOrb, reduceMotion, canShot, canText, attachShot, attachText, blocked,
            waitingForContext, draft, activity.sendingPrompt, speakTyped,
            phoneBatch, if (phoneBatch.isNotEmpty()) phonePrompts.size else 0, visibleAutoAdded, canOpenClock, visibleChangeError, speech.state, leavesBubble,
        ),
        AssistantStageActions(
            onToggleScreenshot = {
                attachShot = !attachShot
                if (attachShot) activity.token?.let { store?.extendSession(it) }
            },
            onToggleText = {
                attachText = !attachText
                if (attachText) activity.token?.let { store?.extendSession(it) }
            },
            onToggleMic = { if (!hasMicPermission) requestMicPermission() else controller?.toggleMic() },
            onToggleSpeech = { controller?.toggleSpeech() ?: speech.togglePause() },
            onOpenLiveCall = activity::openLiveCallInConduit,
            onOpenInConduit = activity::openInConduit,
            onModeChange = { mode = it },
            onClose = onClose,
            onMinimise = onMinimise.takeIf { !lock && (speech.isHeld || turn.isWaiting || leavesBubble) },
            onDraftChange = {
                draftConfirmationKey = nextDraftConfirmationKey(draft, it, draftConfirmationKey, confirmationKey)
                draft = it
            },
            onToggleSpeakTyped = {
                speakTyped = !speakTyped
                prefs.speakTypedReplies = speakTyped
                if (!speakTyped) { turn.end(); speech.stop() }
            },
            onSubmitTyped = {
                val q = draft.trim()
                val confirmOutcome = if (q.isNotEmpty() && !useText && !useShot) latestConfirm.value(draftConfirmationKey, q) else AssistantConfirmationOutcome.NotMatched
                when {
                    confirmOutcome == AssistantConfirmationOutcome.Handled -> {
                        draft = ""
                        draftConfirmationKey = null
                    }
                    confirmOutcome == AssistantConfirmationOutcome.Stale -> {
                        if (draftConfirmationKey != confirmationKey || hasMultipleConfirmations) {
                            Haptics.error(view)
                            staleApprovalNotice = tr("That request changed — try again.")
                        }
                        if (confirmationKey == null) draftConfirmationKey = null
                    }
                    state.busy -> if (!useText && !useShot && q.isNotEmpty()) {
                        staleApprovalNotice = null
                        speech.stop()
                        chat.queue(q)
                        draft = ""
                        draftConfirmationKey = null
                    }
                    q.isNotEmpty() || useText || useShot -> {
                        staleApprovalNotice = null
                        // Quiet at Send, but still held until the words go: a screenshot can fail to upload.
                        speech.pause()
                        val send = { activity.sendPrompt(q, useText, useShot, onSent = { speech.stop(); draft = ""; draftConfirmationKey = null; clearContext() }) { turn.end() } }
                        if (!speakTyped) send()
                        else turn.start(send)
                    }
                }
            },
            // The turn first: Hermes can still send words before it stops, and they would be read out.
            onStopChat = { turn.end(); speech.stop(); chat.stop() },
            onAnswerPhoneChange = { batch, ok -> if (!lock && batch.isNotEmpty()) { staleApprovalNotice = null; phoneController.answerChanges(batch, ok) } },
            onUndoAutoAdded = { visibleAutoAdded?.let { phoneController.undoAutoAdded(it) } },
            onDismissAutoAdded = { visibleAutoAdded?.let { phoneController.dismissAutoAdded(it) } },
            onOpenClock = { phoneController.alarmSource.openSystemTimers() },
            onDismissChangeError = { visibleChangeError?.let { phoneController.dismissChangeError(it) } },
            onAnswerApproval = { approval, choice ->
                if (chat.answerApproval(approval, choice)) staleApprovalNotice = null
                else {
                    Haptics.error(view)
                    staleApprovalNotice = tr("That approval changed — try again.")
                }
            },
        ),
        headerLeading = { BotPictureFace(rosterByName[session.profile] ?: BotProfile(name = session.profile), 28.dp, pictures) },
        profileSwitcher = if (canSwitchProfile) {
            { ProfileSwitcher(session.profile, headerTitle, activity.profiles, rosterByName, activity::selectProfile, Modifier.weight(1f)) }
        } else null,
        micLevelProvider = { controller?.level ?: 0f },
    )
}

/** Unbounded dictation-first assistant surface: context chips, fading chat stream, and orb/composer dock. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantReadyStage(
    state: AssistantStageState, actions: AssistantStageActions = AssistantStageActions(),
    headerLeading: (@Composable () -> Unit)? = null, profileSwitcher: (@Composable RowScope.() -> Unit)? = null,
    micLevelProvider: () -> Float = { state.micLevel },
) {
    val context = LocalContext.current; val view = LocalView.current
    val motion = LocalAssistantTriggerMotion.current; val reduce = state.reduceMotion
    val needsAttention = (state.lockScreenMode && (state.chatState.approval?.status == ApprovalStatus.Pending || state.phoneChangeBatch.isNotEmpty())) ||
        state.chatState.needsAnswer

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
        ClampedFontScale(maxFontScale = 1.35f) {
            Row(Modifier.fillMaxWidth().triggerChrome(motion, reduce, 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
                headerLeading?.invoke()
                if (profileSwitcher != null) profileSwitcher()
                else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(state.headerTitle, style = MaterialTheme.typography.titleSmall, color = ConduitColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (state.lockScreenMode) Text(tr("Lock screen · voice only"), style = MaterialTheme.typography.labelSmall, color = ConduitColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // Close stays last, at the edge, whichever others show, and clear of Minimize, which keeps the reply.
                val slot = Modifier.minimumInteractiveComponentSize()
                if (!state.lockScreenMode && state.mode == AssistantMode.Voice) {
                    ConduitCircleButton(Icons.Rounded.Keyboard, tr("Keyboard"), { Haptics.tap(view); actions.onModeChange(AssistantMode.Keyboard) }, Modifier.padding(end = ConduitSpacing.SM).then(slot), iconSize = 18.dp, tint = ConduitColors.TextSecondary)
                }
                actions.onMinimise?.let {
                    val icon = if (state.leavesBubble) Icons.Rounded.BubbleChart else Icons.Rounded.KeyboardArrowDown
                    ConduitCircleButton(icon, if (state.leavesBubble) tr("Minimize to bubble") else tr("Minimize"), { Haptics.tap(view); it() }, slot, iconSize = 18.dp, tint = ConduitColors.TextSecondary)
                }
                ConduitCircleButton(ConduitIcons.Xmark, tr("Close"), actions.onClose, slot, iconSize = 18.dp, tint = ConduitColors.TextSecondary)
            }
        }
        val middleScroll = rememberScrollState()
        val triggerPx = with(LocalDensity.current) { SWIPE_UP_TRIGGER_DP.toPx() }
        val latestSwipeUp by rememberUpdatedState(actions.onOpenInConduit)
        val swipeNested = remember(triggerPx) {
            object : NestedScrollConnection {
                var up = 0f
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput) up = if (available.y < 0f) up - available.y else if (available.y > 0f || consumed.y != 0f) 0f else up
                    return Offset.Zero
                }
                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (up >= triggerPx) { Haptics.tap(view); latestSwipeUp() }; up = 0f; return Velocity.Zero
                }
            }
        }
        val cardKey = if (!state.lockScreenMode) {
            listOfNotNull(
                state.phoneAutoAdded?.id,
                state.phoneChangeError?.id,
                state.phoneChangeBatch.takeIf { it.isNotEmpty() }?.joinToString(",") { it.id },
                state.chatState.approval?.let { "${it.requestId}:${it.status}" },
            ).joinToString("|").takeIf { it.isNotEmpty() }
        } else null
        LaunchedEffect(cardKey) {
            if (cardKey != null) {
                withFrameNanos {}
                val target = if (middleScroll.maxValue > 0) middleScroll.maxValue
                else snapshotFlow { middleScroll.maxValue }.first { it > 0 }
                middleScroll.scrollTo(target)
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).nestedScroll(swipeNested).verticalScroll(middleScroll),
            verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
        ) {
            when {
                state.systemContextBlocked -> SettingsNoticeBanner(
                    tr("Android's screen context is off for Conduit. Turn on screen text or screenshot access in Digital assistant settings."),
                    trailing = { ConduitAccentButton(tr("Settings"), { AssistantRole.openSettings(context) }, Modifier.heightIn(min = 44.dp), style = AccentButtonStyle.TONAL) },
                )
                state.waitingForContext -> WorkingRow(tr("Checking screen…"))
            }
            if (state.canAttachScreenshot || state.canAttachText || state.mode == AssistantMode.Keyboard) {
                FlowRow(Modifier.fillMaxWidth().triggerChrome(motion, reduce, 8.dp), horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.XS)) {
                    if (state.canAttachScreenshot) AssistantChip(tr("Screenshot"), Icons.Rounded.PhotoCamera, state.attachScreenshot, reduce, actions.onToggleScreenshot)
                    if (state.canAttachText) AssistantChip(tr("Screen text"), ConduitIcons.DocText, state.attachText, reduce, actions.onToggleText)
                    if (state.mode == AssistantMode.Keyboard) AssistantChip(tr("Speak replies"), if (state.speakTypedReplies) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff, state.speakTypedReplies, reduce, actions.onToggleSpeakTyped)
                }
            }
            if (needsAttention) SettingsNoticeBanner(VoiceStatusCopy.named("Hermes is waiting for your approval or input.", state.botName), trailing = { ConduitAccentButton(tr("Open in Conduit"), actions.onOpenInConduit, Modifier.heightIn(min = 44.dp), style = AccentButtonStyle.TONAL) })
            state.errorMessage?.let { SettingsNoticeBanner(message = it, isError = true) }
            state.chatState.error?.let { SettingsNoticeBanner(message = it, isError = true) }
            if (state.permissionDenied) SettingsNoticeBanner(message = tr("Allow Microphone for Conduit to use voice."))

            AssistantConversationStream(state)
            if (!state.lockScreenMode) {
                state.phoneAutoAdded?.let {
                    PhoneAutoAddedBanner(it, actions.onUndoAutoAdded, actions.onDismissAutoAdded, canOpenClock = state.canOpenClock, onOpenClock = actions.onOpenClock)
                }
                state.phoneChangeError?.let { PhoneChangeErrorBanner(it, actions.onDismissChangeError) }
                if (state.phoneChangeBatch.isNotEmpty()) {
                    PhoneChangeCard(
                        batch = state.phoneChangeBatch,
                        waiting = maxOf(state.phoneChangeBatch.size, state.phoneChangeWaiting),
                        onAnswer = { ok -> actions.onAnswerPhoneChange(state.phoneChangeBatch, ok) },
                        bodyMaxHeight = 120.dp,
                    )
                }
                state.chatState.approval?.let { approval ->
                    ApprovalCard(
                        approval = approval,
                        onChoice = { choice -> actions.onAnswerApproval(approval, choice) },
                        bodyMaxHeight = 72.dp,
                    )
                }
            }
        }
        if (state.mode == AssistantMode.Voice) DictationOrbDock(state, actions, motion, micLevelProvider) else AssistantKeyboardComposer(state, actions, motion)
    }
}

@Composable
internal fun AssistantScaffold(
    visible: Boolean, reduceMotion: Boolean, onClose: () -> Unit,
    onSwipeUp: (() -> Unit)? = null, triggerGeneration: Int = 0, emphasizeTrigger: Boolean = true,
    closeLabel: String = tr("Close assistant"),
    /** About where the bubble will be, for the overlay to shrink towards as it fades. */
    shrinksTo: TransformOrigin? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = AppearanceSettings.isDark; val view = LocalView.current; val density = LocalDensity.current
    val triggerPx = with(density) { SWIPE_UP_TRIGGER_DP.toPx() }; val maxLiftPx = with(density) { SWIPE_UP_MAX_LIFT_DP.toPx() }
    val latestSwipeUp by rememberUpdatedState(onSwipeUp)
    var dragLiftPx by remember { mutableFloatStateOf(0f) }
    val motion = rememberAssistantTriggerMotion(visible, triggerGeneration, reduceMotion, emphasizeTrigger)
    val base = if (isDark) Color.Black else ConduitColors.Background
    val aura = ConduitColors.Aura; val accent = ConduitColors.Accent; val accentSoft = ConduitColors.AccentSoft
    val gradientStops = remember(isDark, base) {
        arrayOf(0f to Color.Transparent, 0.10f to base.copy(if (isDark) 0.42f else 0.50f), 0.24f to base.copy(if (isDark) 0.84f else 0.88f), 0.44f to base.copy(if (isDark) 0.96f else 0.97f), 0.62f to base, 1f to base)
    }
    val swipeMod = if (onSwipeUp != null) {
        Modifier.pointerInput(triggerPx, maxLiftPx) {
            var up = 0f; var fired = false
            fun fire() { up = 0f; dragLiftPx = 0f; Haptics.tap(view); latestSwipeUp?.invoke() }
            detectVerticalDragGestures(
                onDragStart = { up = 0f; fired = false }, onDragCancel = { up = 0f; dragLiftPx = 0f },
                onDragEnd = { if (!fired && up >= triggerPx) fire() else { up = 0f; dragLiftPx = 0f } },
                onVerticalDrag = { _, dy ->
                    up = if (dy < 0f) up - dy else (up - dy).coerceAtLeast(0f)
                    dragLiftPx = if (reduceMotion) 0f else -(up * 0.35f).coerceAtMost(maxLiftPx)
                    if (!fired && up >= triggerPx * 1.8f) { fired = true; fire() }
                },
            )
        }
    } else Modifier

    CompositionLocalProvider(LocalAssistantTriggerMotion provides motion) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            if (shrinksTo != null) { transformOrigin = shrinksTo; scaleX = 0.1f + 0.9f * motion.fadeAlpha; scaleY = scaleX }
        }) {
            Box(Modifier.matchParentSize().then(swipeMod).clickable(remember { MutableInteractionSource() }, null, enabled = visible, role = Role.Button, onClickLabel = closeLabel, onClick = onClose))
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .graphicsLayer { alpha = motion.fadeAlpha.coerceIn(0f, 1f); if (!reduceMotion) translationY = (1f - motion.riseProgress) * 28.dp.toPx() + dragLiftPx }
                    .drawBehind { drawAssistantTriggerBackdrop(gradientStops, aura, accent, isDark, AssistantTriggerFrame.evaluate(motion.triggerProgress, reduceMotion)) }
                    .then(swipeMod).blockTouches(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    Modifier.widthIn(max = ConduitReadableWidth.SOLO_BOT_MAX).fillMaxWidth().statusBarsPadding()
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                        .padding(top = 64.dp, bottom = ConduitSpacing.SM).padding(horizontal = ConduitSpacing.ScreenHorizontal),
                    verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM), content = content,
                )
            }
            AssistantFullScreenWaveOverlay(motion, reduceMotion, aura, accent, accentSoft, isDark, Modifier.matchParentSize())
        }
    }
}

@Composable
private fun AssistantConversationStream(state: AssistantStageState) {
    val voice = state.mode == AssistantMode.Voice
    val phase = if (voice) state.dictationPhase else AssistantDictationPhase.Idle
    val liveWords = if (voice) state.liveTranscript else ""; val pendingUser = if (voice) state.pendingUserText else ""
    val messages = remember(state.chatState.messages) {
        state.chatState.messages.filter {
            (it.role == MessageRole.User && (it.text.isNotBlank() || it.attachments.isNotEmpty())) ||
                (it.role == MessageRole.Assistant && it.clarify == null && it.text.isNotBlank())
        }
    }
    val showPending = pendingUser.isNotBlank() && messages.lastOrNull()?.let { it.role == MessageRole.User && it.text.contains(pendingUser) } != true
    val last = messages.lastOrNull()
    val showThinking = (state.chatState.busy || phase == AssistantDictationPhase.Thinking) && !(state.chatState.streaming && last?.role == MessageRole.Assistant)
    val showTranscribing = phase == AssistantDictationPhase.Transcribing
    val scroll = rememberScrollState()

    LaunchedEffect(messages.size, last?.text?.length, liveWords, pendingUser, state.chatState.busy, state.chatState.streaming, scroll.maxValue) {
        if (scroll.value < scroll.maxValue) {
            if (state.reduceMotion) scroll.scrollTo(scroll.maxValue) else scroll.animateScrollTo(scroll.maxValue)
        }
    }
    val hasContent = messages.isNotEmpty() || showPending || liveWords.isNotBlank() || showThinking || showTranscribing
    val hasCard = !state.lockScreenMode && (state.phoneChangeBatch.isNotEmpty() || state.chatState.approval != null || state.phoneAutoAdded != null || state.phoneChangeError != null)
    val minHeight = if (hasContent) 72.dp else if (hasCard) 0.dp else 28.dp
    val maxHeight = if (hasCard) (if (voice) 180.dp else 120.dp) else if (voice) 300.dp else 240.dp
    Box(Modifier.fillMaxWidth().heightIn(min = minHeight, max = maxHeight).conduitSoftEdgeFade(top = 44.dp, bottom = 10.dp), contentAlignment = Alignment.BottomStart) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(top = 28.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD, Alignment.Bottom)) {
            messages.forEachIndexed { i, msg ->
                when (msg.role) {
                    MessageRole.User -> remember(msg.text) { parseScreenContextBubble(msg.text) }.let { UserBubble(it.body, msg.attachments.isNotEmpty(), it.screenContextApp) }
                    MessageRole.Assistant -> MarkdownContent(content = msg.text, isComplete = !(state.chatState.streaming && i == messages.lastIndex) && !state.chatState.busy, modifier = Modifier.fillMaxWidth())
                    else -> Unit
                }
            }
            if (showPending) UserBubble(pendingUser, elevated = false)
            if (liveWords.isNotBlank()) UserBubble(liveWords, live = true, elevated = false, reduceMotion = state.reduceMotion)
            if (showTranscribing) WorkingRow(tr("Transcribing")) else if (showThinking) WorkingRow(tr("Thinking"))
        }
    }
}

@Composable
private fun UserBubble(body: String, hasScreenshot: Boolean = false, screenApp: String? = null, live: Boolean = false, elevated: Boolean = true, reduceMotion: Boolean = false) {
    val shape = RoundedCornerShape(ConduitRadius.UserBubble)
    val bg = when {
        live -> Modifier.background(ConduitColors.UserBubble.copy(0.28f), shape)
        elevated -> Modifier.background(Brush.linearGradient(listOf(ConduitColors.UserBubble, ConduitColors.UserBubbleShade)), shape)
        else -> Modifier.background(ConduitColors.UserBubble, shape)
    }
    val bubbleAlpha = if (live && !reduceMotion) remember { Animatable(0f) }.also { LaunchedEffect(Unit) { it.animateTo(1f, ConduitMotion.settleSpec(false)) } } else null
    Box(Modifier.fillMaxWidth().then(if (bubbleAlpha != null) Modifier.graphicsLayer { alpha = bubbleAlpha.value } else Modifier), contentAlignment = Alignment.CenterEnd) {
        Box(
            Modifier.padding(start = 44.dp)
                .then(if (elevated) Modifier.shadow(10.dp, shape, ambientColor = ConduitColors.Accent.copy(0.16f), spotColor = ConduitColors.Accent.copy(0.18f)) else Modifier)
                .clip(shape).then(bg).border(1.dp, if (live) ConduitColors.Accent.copy(0.50f) else Color.White.copy(0.20f), shape)
                .padding(horizontal = 17.dp, vertical = 11.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hasScreenshot || screenApp != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasScreenshot) ContextTag(Icons.Rounded.PhotoCamera, tr("Screenshot"))
                        screenApp?.let { ContextTag(ConduitIcons.DocText, trf("Screen text · %s", it)) }
                    }
                }
                if (body.isNotBlank()) {
                    if (live) LiveTranscriptText(body, ConduitColors.TextPrimary, MaterialTheme.typography.bodyLarge, reduceMotion)
                    else Text(body, style = MaterialTheme.typography.bodyLarge, color = ConduitColors.OnUserBubble)
                }
            }
        }
    }
}

@Composable
private fun ContextTag(icon: ImageVector, label: String) =
    Row(Modifier.clip(CircleShape).background(Color.White.copy(0.18f)).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, null, tint = ConduitColors.OnUserBubble, modifier = Modifier.size(12.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = ConduitColors.OnUserBubble, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

@Composable
private fun DictationOrbDock(state: AssistantStageState, actions: AssistantStageActions, motion: AssistantTriggerMotion, micLevelProvider: () -> Float) {
    val view = LocalView.current; val isDark = AppearanceSettings.isDark
    val aura = ConduitColors.Aura; val accent = ConduitColors.Accent; val accentSoft = ConduitColors.AccentSoft
    val rtlSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val phase = state.dictationPhase
    val listeningLive = phase == AssistantDictationPhase.Listening && !state.isManuallyMuted
    val warmingUp = listeningLive && !state.isListeningReady
    val capturing = phase == AssistantDictationPhase.Listening || phase == AssistantDictationPhase.Transcribing
    val paused = state.speech == AssistantSpeech.State.Paused
    // A held reply either has the floor, playing or paused with the mic off, or waits while the person talks.
    val atReply = state.holdsReply && !capturing && phase != AssistantDictationPhase.Thinking
    val talking = state.holdsReply && capturing
    LaunchedEffect(listeningLive && state.isListeningReady) { if (listeningLive && state.isListeningReady) Haptics.selection(view) }

    val (orbState, orbOpacity, statusText) = when {
        state.permissionDenied -> Triple(LiquidOrbState.IDLE, 0.72f, tr("Allow Microphone for Conduit to use voice."))
        phase is AssistantDictationPhase.Failed -> Triple(LiquidOrbState.IDLE, 0.90f, tr(phase.detail))
        atReply -> Triple(speechOrb(state.speech), speechOrbAlpha(state.speech), speechStatus(state.speech))
        phase == AssistantDictationPhase.Thinking && state.isManuallyMuted -> Triple(LiquidOrbState.IDLE, 0.72f, tr("Thinking · Mic muted"))
        phase == AssistantDictationPhase.Thinking -> Triple(LiquidOrbState.LISTENING, 0.86f, VoiceStatusCopy.named("Hermes is thinking", state.botName))
        phase == AssistantDictationPhase.Transcribing -> Triple(LiquidOrbState.LISTENING, 0.86f, tr("Transcribing"))
        warmingUp -> Triple(LiquidOrbState.LISTENING, 0.65f, tr("Starting microphone…"))
        listeningLive -> Triple(
            LiquidOrbState.LISTENING,
            1.0f,
            when {
                state.holdsReply -> tr("Listening · Tap to resume reply")
                state.hasMultipleConfirmations -> tr("Listening · Tap a card to confirm")
                state.hasPendingConfirmation -> tr("Listening · Say yes or no")
                else -> tr("Listening")
            },
        )
        state.isManuallyMuted -> Triple(LiquidOrbState.IDLE, 0.72f, tr("Mic muted"))
        else -> Triple(LiquidOrbState.IDLE, 0.78f, tr("Tap mic to speak"))
    }
    val (micIcon, micLabel, micDesc) = when {
        state.permissionDenied -> Triple(ConduitIcons.Refresh, tr("Try again"), tr("Try again"))
        phase is AssistantDictationPhase.Failed -> Triple(ConduitIcons.Refresh, tr("Try again"), tr("Try again"))
        atReply -> Triple(Icons.Outlined.Mic, tr("Talk"), tr("Talk"))
        talking -> Triple(Icons.Outlined.Mic, tr("Listening"), tr("Stop listening"))
        phase == AssistantDictationPhase.Transcribing -> Triple(ConduitIcons.Waveform, tr("Unmute"), tr("Unmute microphone"))
        state.isMicMuted -> Triple(Icons.Outlined.MicOff, tr("Unmute"), tr("Unmute microphone"))
        else -> Triple(Icons.Outlined.Mic, tr("Mute"), tr("Mute microphone"))
    }
    val (micFill, micBorder, micTint) = when {
        atReply -> Triple(ConduitColors.CardFill, ConduitColors.CardStroke, ConduitColors.TextPrimary)
        state.isManuallyMuted -> Triple(ConduitColors.Destructive.copy(0.18f), ConduitColors.Destructive.copy(0.45f), ConduitColors.Destructive)
        listeningLive || talking -> Triple(ConduitColors.Aura.copy(0.20f), ConduitColors.Aura.copy(0.48f), ConduitColors.TextPrimary)
        else -> Triple(ConduitColors.CardFill, ConduitColors.CardStroke, ConduitColors.TextPrimary)
    }

    Column(Modifier.fillMaxWidth().padding(top = ConduitSpacing.XS), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
        ClampedFontScale(maxFontScale = 1.35f) {
            Row(Modifier.fillMaxWidth().padding(horizontal = ConduitSpacing.SM), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                OrbSideButton(micIcon, micLabel, micDesc, micFill, micBorder, micTint, state.reduceMotion, Modifier.triggerSide(motion, state.reduceMotion, rtlSign)) { Haptics.selection(view); actions.onToggleMic() }
                Box(Modifier.size(96.dp).drawBehind { drawAssistantOrbWake(aura, accent, accentSoft, isDark, AssistantTriggerFrame.evaluate(motion.triggerProgress, state.reduceMotion)) }, contentAlignment = Alignment.Center) {
                    val speechMod = if (atReply || talking) Modifier.speechToggle(paused, state.reduceMotion, actions.onToggleSpeech) else Modifier
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val f = AssistantTriggerFrame.evaluate(motion.triggerProgress, state.reduceMotion)
                            val s = if (state.reduceMotion) 1f else motion.orbScale
                            scaleX = s; scaleY = s; alpha = f.reveal; translationY = f.liftFraction * 14.dp.toPx()
                        }.then(speechMod),
                        contentAlignment = Alignment.Center,
                    ) {
                        AssistantLiquidOrb(orbState, state.animateOrb && !(atReply && paused), phase is AssistantDictationPhase.Failed, orbOpacity) {
                            if (atReply) speechLevel(state.speech) else if (listeningLive && state.isListeningReady) micLevelProvider() else 0f
                        }
                        if (atReply && paused) PausedMark(40.dp)
                    }
                }
                OrbSideButton(Icons.Rounded.GraphicEq, tr("Live"), tr("Open live call in Conduit"), ConduitColors.Accent.copy(0.16f), ConduitColors.Accent.copy(0.44f), ConduitColors.Accent, state.reduceMotion, Modifier.triggerSide(motion, state.reduceMotion, -rtlSign)) { Haptics.tap(view); actions.onOpenLiveCall() }
            }
        }
        AssistantStatusText(statusText, if (phase is AssistantDictationPhase.Failed) ConduitColors.Destructive else ConduitColors.TextSecondary, announce = atReply && paused, state.reduceMotion)
        SwipeUpConduitHint(state.reduceMotion, actions.onOpenInConduit)
    }
}

/** Reads the mic level in its own scope, so each tick redraws only the orb. */
@Composable
private fun AssistantLiquidOrb(orbState: LiquidOrbState, animates: Boolean, failed: Boolean, opacity: Float, level: () -> Float) =
    LiquidOrb(orbState, Modifier.fillMaxSize(), level(), animates, failed, opacity)

/** The status line. [announce] has TalkBack read it out: only for Paused, as anything else would talk over Hermes or into the mic. */
@Composable
private fun AssistantStatusText(text: String, color: Color, announce: Boolean, reduceMotion: Boolean, modifier: Modifier = Modifier) =
    Box(modifier.clearAndSetSemantics { this.text = AnnotatedString(text); if (announce) liveRegion = LiveRegionMode.Polite }) {
        AnimatedContent(text, transitionSpec = { (fadeIn(ConduitMotion.settleSpec(reduceMotion)) togetherWith fadeOut(ConduitMotion.profileFadeOutSpec(reduceMotion))).using(null) }, label = "assistantStatus") { label ->
            Text(label, style = MaterialTheme.typography.labelLarge, color = color, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }

/** Before a reply's first sound. Not just "Preparing…", which could be the bot still thinking. */
internal const val PREPARING_TO_SPEAK = "Preparing to speak…"

private fun speechStatus(speech: AssistantSpeech.State) = when (speech) {
    AssistantSpeech.State.Preparing -> tr(PREPARING_TO_SPEAK)
    AssistantSpeech.State.Paused -> tr("Paused · Tap to resume")
    else -> tr("Speaking · Tap to pause")
}
private fun speechLevel(speech: AssistantSpeech.State) = if (speech == AssistantSpeech.State.Playing) 0.58f else 0f
/** Until sound starts the orb stays as it was while thinking: the speaking one moves as if there were a voice. */
private fun speechOrb(speech: AssistantSpeech.State) = if (speech == AssistantSpeech.State.Preparing) LiquidOrbState.LISTENING else LiquidOrbState.SPEAKING
private fun speechOrbAlpha(speech: AssistantSpeech.State) = when (speech) {
    AssistantSpeech.State.Preparing -> 0.86f
    AssistantSpeech.State.Paused -> PAUSED_ORB_ALPHA
    else -> 1f
}

@Composable
private fun Modifier.speechToggle(paused: Boolean, reduceMotion: Boolean, onToggle: () -> Unit): Modifier {
    val view = LocalView.current
    return clip(CircleShape).pressableButton(reduceMotion) { Haptics.tap(view); onToggle() }
        .semantics { contentDescription = if (paused) tr("Resume reading response") else tr("Pause reading response") }
}

@Composable
private fun PausedMark(size: Dp) = Icon(Icons.Rounded.PlayArrow, null, tint = ConduitColors.TextPrimary, modifier = Modifier.size(size))

/** Pause and resume above the keyboard composer while a reply is held. */
@Composable
private fun AssistantSpeechRow(state: AssistantStageState, onToggle: () -> Unit) {
    val paused = state.speech == AssistantSpeech.State.Paused
    val view = LocalView.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
        Box(Modifier.size(48.dp).speechToggle(paused, state.reduceMotion, onToggle), contentAlignment = Alignment.Center) {
            LiquidOrb(speechOrb(state.speech), Modifier.size(40.dp), speechLevel(state.speech), state.animateOrb && !paused, targetAlpha = speechOrbAlpha(state.speech))
            if (paused) PausedMark(22.dp)
        }
        // The words say "tap", so they take one too; the orb is the button TalkBack finds.
        val latestToggle by rememberUpdatedState(onToggle)
        AssistantStatusText(
            speechStatus(state.speech), ConduitColors.TextSecondary, announce = paused, state.reduceMotion,
            Modifier.pointerInput(Unit) { detectTapGestures { Haptics.tap(view); latestToggle() } }.padding(vertical = ConduitSpacing.MD),
        )
    }
}

@Composable
private fun OrbSideButton(icon: ImageVector, label: String, desc: String, fill: Color, border: Color, tint: Color, reduce: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val fillColor by animateColorAsState(fill, ConduitMotion.settleSpec(reduce), label = "orbSideFill")
    val borderColor by animateColorAsState(border, ConduitMotion.settleSpec(reduce), label = "orbSideBorder")
    val tintColor by animateColorAsState(tint, ConduitMotion.settleSpec(reduce), label = "orbSideTint")
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ConduitSpacing.XS),
        modifier = modifier.widthIn(min = 64.dp).clip(RoundedCornerShape(ConduitRadius.GlassSurface)).pressableButton(reduce, onClick = onClick).semantics { contentDescription = desc }.padding(ConduitSpacing.XS),
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(fillColor, CircleShape).border(1.dp, borderColor, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tintColor, modifier = Modifier.size(22.dp)) }
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = ConduitColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SwipeUpConduitHint(reduceMotion: Boolean, onClick: () -> Unit) {
    val view = LocalView.current
    ClampedFontScale(maxFontScale = 1.35f) {
        Column(
            Modifier.heightIn(min = 44.dp).clip(CircleShape).pressableButton(reduceMotion) { Haptics.tap(view); onClick() }.padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.width(32.dp).height(3.dp).clip(CircleShape).background(ConduitColors.TextTertiary.copy(0.7f)))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(ConduitIcons.ArrowUp, null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(13.dp))
                Text(tr("Swipe up to open in Conduit"), style = MaterialTheme.typography.labelSmall, color = ConduitColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun AssistantKeyboardComposer(state: AssistantStageState, actions: AssistantStageActions, motion: AssistantTriggerMotion) {
    val view = LocalView.current; val focusRequester = remember { FocusRequester() }; val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focusRequester.requestFocus(); keyboard?.show() }
    val busy = state.chatState.busy
    val hasDraft = state.draft.isNotBlank()
    val hasAttachments = (state.attachText && state.canAttachText) || (state.attachScreenshot && state.canAttachScreenshot)
    val sendWhileBusy = busy && hasDraft && !hasAttachments && state.hasPendingConfirmation
    val showStop = busy && !sendWhileBusy
    val sendEnabled = showStop || (!state.sendingPrompt && (sendWhileBusy || (!busy && (hasDraft || hasAttachments))))
    val sendAlpha by animateFloatAsState(if (sendEnabled) 1f else 0.45f, ConduitMotion.settleSpec(state.reduceMotion), label = "assistantSendAlpha")
    val sendFill by animateColorAsState(if (showStop) ConduitColors.Error else ConduitColors.Accent, ConduitMotion.settleSpec(state.reduceMotion), label = "assistantSendFill")
    val shape = RoundedCornerShape(ConduitRadius.Composer)

    Column(Modifier.fillMaxWidth().triggerChrome(motion, state.reduceMotion, 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ConduitSpacing.XS)) {
        if (state.holdsReply) AssistantSpeechRow(state, actions.onToggleSpeech)
        Row(Modifier.fillMaxWidth().clip(shape).background(ConduitColors.ComposerSurface, shape).border(1.dp, ConduitColors.ComposerStroke, shape).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ComposerButton(Icons.Outlined.Mic, 19.dp, ConduitColors.CardFill, ConduitColors.TextSecondary, tr("Voice"), state.reduceMotion) { Haptics.tap(view); actions.onModeChange(AssistantMode.Voice) }
            Box(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                if (state.draft.isEmpty()) Text(if (state.hasPendingConfirmation) tr("Type yes or no…") else tr("Ask anything…"), style = MaterialTheme.typography.bodyLarge, color = ConduitColors.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    value = state.draft, onValueChange = actions.onDraftChange, modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = ConduitColors.TextPrimary), cursorBrush = SolidColor(ConduitColors.Accent), maxLines = 4,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (sendEnabled && !showStop) { Haptics.tap(view); actions.onSubmitTyped() } }),
                )
            }
            if (busy && sendWhileBusy) {
                ComposerButton(ConduitIcons.Stop, 17.dp, ConduitColors.Error, Color.White, tr("Stop"), state.reduceMotion) {
                    Haptics.tap(view); actions.onStopChat()
                }
            }
            ComposerButton(if (showStop) ConduitIcons.Stop else ConduitIcons.Send, 17.dp, sendFill, if (showStop) Color.White else ConduitColors.OnAccent, if (showStop) tr("Stop") else tr("Send"), state.reduceMotion, sendEnabled, sendAlpha) {
                Haptics.tap(view); if (showStop) actions.onStopChat() else actions.onSubmitTyped()
            }
        }
        SwipeUpConduitHint(state.reduceMotion, actions.onOpenInConduit)
    }
}

@Composable
private fun ComposerButton(icon: ImageVector, iconSize: Dp, fill: Color, tint: Color, desc: String, reduce: Boolean, enabled: Boolean = true, alpha: Float = 1f, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).pressableButton(reduce, enabled, onClick).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(fill, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize)) }
    }

@Composable
private fun Modifier.pressableButton(reduceMotion: Boolean, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return conduitPressable(interaction, enabled = enabled, reduceMotion = reduceMotion).clickable(interaction, null, enabled = enabled, role = Role.Button, onClick = onClick)
}

private fun Modifier.triggerChrome(motion: AssistantTriggerMotion, reduceMotion: Boolean, liftDp: Dp): Modifier = graphicsLayer {
    val f = AssistantTriggerFrame.evaluate(motion.triggerProgress, reduceMotion)
    alpha = f.reveal; translationY = f.liftFraction * liftDp.toPx()
}

private fun Modifier.triggerSide(motion: AssistantTriggerMotion, reduceMotion: Boolean, dirSign: Float): Modifier = graphicsLayer {
    val f = AssistantTriggerFrame.evaluate(motion.triggerProgress, reduceMotion)
    alpha = f.reveal; scaleX = f.sideScale; scaleY = f.sideScale
    translationX = f.liftFraction * 8.dp.toPx() * dirSign; translationY = f.liftFraction * 10.dp.toPx()
}

@Composable
private fun AssistantTitleRow(title: String, onClose: () -> Unit) = ClampedFontScale(maxFontScale = 1.35f) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = ConduitColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        ConduitCircleButton(ConduitIcons.Xmark, tr("Close"), onClose, iconSize = 18.dp, tint = ConduitColors.TextSecondary)
    }
}

@Composable
private fun WorkingRow(label: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
    ConduitOrb(state = OrbState.Working, size = OrbSize.Px20, displaySize = 18.dp, modifier = Modifier.size(18.dp))
    Text(label, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
}

@Composable
private fun ProfileSwitcher(current: String, title: String, profiles: List<String>, rosterByName: Map<String, BotProfile>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(ConduitRadius.RowHighlight)).pressableButton(rememberReduceMotion()) { open = true }.padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = ConduitColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Rounded.KeyboardArrowDown, tr("Switch profile"), tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
        }
        ProfileDropdownMenu(open, current, profiles, rosterByName, { open = false }) { open = false; onPick(it) }
    }
}

@Composable
private fun AssistantChip(label: String, icon: ImageVector, selected: Boolean, reduceMotion: Boolean, onClick: () -> Unit) {
    val view = LocalView.current
    val fill by animateColorAsState(if (selected) ConduitColors.Accent.copy(0.16f) else ConduitColors.CardFill, ConduitMotion.settleSpec(reduceMotion), label = "chipFill")
    val border by animateColorAsState(if (selected) ConduitColors.Accent.copy(0.42f) else ConduitColors.CardStroke, ConduitMotion.settleSpec(reduceMotion), label = "chipBorder")
    val iconTint by animateColorAsState(if (selected) ConduitColors.Accent else ConduitColors.TextSecondary, ConduitMotion.settleSpec(reduceMotion), label = "chipIcon")
    val labelColor by animateColorAsState(if (selected) ConduitColors.Accent else ConduitColors.TextPrimary, ConduitMotion.settleSpec(reduceMotion), label = "chipLabel")
    Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).pressableButton(reduceMotion) { Haptics.selection(view); onClick() }.semantics { this.selected = selected }, contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = 34.dp).clip(CircleShape).background(fill, CircleShape).border(0.5.dp, border, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(15.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
