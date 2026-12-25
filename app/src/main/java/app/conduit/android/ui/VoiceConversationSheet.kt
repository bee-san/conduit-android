package app.conduit.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.ConduitApp
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.data.Attachment
import app.conduit.android.data.tr
import app.conduit.android.launch.PendingScreenshot
import app.conduit.android.launch.PendingVoiceLaunch
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.data.trf
import app.conduit.android.proto.ApprovalStatus
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.voice.CallTranscriptEntry
import app.conduit.android.voice.DictationCustomWords
import app.conduit.android.voice.LiveCall
import app.conduit.android.voice.VoiceCall
import app.conduit.android.voice.VoiceChatPort
import app.conduit.android.voice.VoiceConversationController
import app.conduit.android.voice.VoiceMode
import app.conduit.android.voice.VoiceState
import app.conduit.android.voice.VoiceStatusCopy
import app.conduit.android.voice.history.VoiceCallEngine
import app.conduit.android.voice.live.GeminiLiveConversationController
import app.conduit.android.voice.live.GeminiLiveInstructions
import app.conduit.android.voice.live.GptLiveAudioRoute
import app.conduit.android.voice.live.GptLiveConversationController
import app.conduit.android.voice.live.GptLiveInstructions
import app.conduit.android.voice.live.GptLiveProvider
import app.conduit.android.voice.live.LiveVoiceProvider
import app.conduit.android.voice.live.LocalLiveConversationController
import app.conduit.android.voice.live.LocalLiveRedirectResult
import app.conduit.android.voice.live.WebRtcGptLivePeer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.math.hypot

/** A [ChatViewModel] as the chat a voice conversation talks through. */
class ChatVoicePort(private val vm: ChatViewModel, private val classic: Boolean = false) : VoiceChatPort {
    override val updates = vm.state.map { it.messages to it.busy }
    override val waitsForUser = vm.state.map { state ->
        state.approval?.status == ApprovalStatus.Pending || state.clarifies.any { it.needsAnswer } ||
            state.inputPrompts.any { it.isAnswerable } || state.connections.any { it.needsUser }
    }
    override fun send(text: String) = vm.send(text, voiceTurn = classic, spoken = true)
    override fun stop() = vm.stop()
}

/** Status title and detail for the active voice mode; Classic names the bot. */
internal fun voiceStatusCopy(controller: VoiceCall, voiceMode: VoiceMode, botName: String): Pair<String, String> {
    val state = controller.state
    val paused = controller.isMicrophonePaused
    val interrupt = controller.interruptAvailable
    val connecting = controller.isConnecting
    val live = voiceMode.isLive
    val connectingTitle = if (voiceMode == VoiceMode.GeminiLive) {
        tr("Connecting to Gemini Live…")
    } else {
        trf("Connecting to %s…", tr(voiceMode.title))
    }
    val title = when {
        connecting -> connectingTitle
        controller.isPushToTalk && controller.isPushToTalkHeld && state == VoiceState.Listening -> tr("Listening")
        controller.isPushToTalk && state == VoiceState.Idle -> tr("Hold to talk")
        live -> when {
            state == VoiceState.Speaking -> tr("Speaking")
            paused -> tr("Microphone paused")
            state == VoiceState.Listening || state == VoiceState.Idle -> tr("Listening")
            state == VoiceState.Thinking || state == VoiceState.Transcribing -> tr("Thinking")
            else -> tr("Voice needs attention")
        }
        else -> VoiceStatusCopy.title(state, paused, interrupt, botName)
    }
    val detail = when {
        connecting -> ""
        state is VoiceState.Failed -> tr(state.detail)
        controller.isPushToTalk && state == VoiceState.Idle ->
            tr("Hold to talk, let go to send. Close ends the voice session.")
        live -> controller.note
        else -> VoiceStatusCopy.detail(state, paused, interrupt, botName)
    }
    return title to detail
}

/** Builds the voice controller for the current [VoiceMode] over a [ChatViewModel]. */
internal fun createVoiceCall(
    context: android.content.Context,
    app: ConduitApp,
    viewModel: ChatViewModel,
    pendingPictureKind: () -> SharedPictureKind? = { null },
    answeredCall: AnsweredCall? = null,
    earlierConversation: suspend () -> String = { "" },
    keepsListening: () -> Boolean = { false },
): VoiceCall {
    val mode = app.voicePrefs.voiceMode
    val liveProvider = mode.liveProvider
    val chatPort = ChatVoicePort(viewModel)
    return if (mode == VoiceMode.LocalLive) {
        // Before the provider check: Local Live has no live provider (it runs its own session).
        LocalLiveConversationController(
            client = app.localLiveClient,
            chat = chatPort,
            openRelay = { listener -> app.openLocalLiveRelay(listener) },
            runtimeId = { viewModel.ids.live ?: viewModel.ids.stored },
            redirectTurn = { text ->
                if (viewModel.state.value.busy) {
                    viewModel.steer(text, spoken = true)
                    LocalLiveRedirectResult.Redirected
                } else {
                    LocalLiveRedirectResult.NotRunning
                }
            },
        )
    } else if (mode == VoiceMode.GptLive) {
        GptLiveConversationController(
            prefs = app.voicePrefs,
            client = app.gptLiveClient { viewModel.activeProfile },
            chat = chatPort,
            hasConsent = { GptLiveProvider in app.voicePrefs.liveConsent.value },
            makePeer = { listener ->
                WebRtcGptLivePeer(context, listener, route = if (answeredCall?.connection == null) GptLiveAudioRoute(context) else null)
            },
            personality = { app.geminiLiveTokens.personality(viewModel.activeProfile) },
            languageTag = { java.util.Locale.getDefault().toLanguageTag() },
            isCallFromHermes = answeredCall != null,
            pendingPictureKind = pendingPictureKind,
            earlierConversation = earlierConversation,
            isAttended = { app.hasForegroundActivity() || answeredCall?.connection != null },
        )
    } else if (liveProvider != null) {
        GeminiLiveConversationController(
            prefs = app.voicePrefs,
            tokens = app.liveTokens(liveProvider),
            chat = chatPort,
            hasConsent = { liveProvider in app.voicePrefs.liveConsent.value },
            languageTag = { java.util.Locale.getDefault().toLanguageTag() },
            openRelay = { listener -> app.openGrokRelay(listener) },
            pendingPictureKind = pendingPictureKind,
            earlierConversation = earlierConversation,
        )
    } else {
        VoiceConversationController(
            context = context,
            prefs = app.voicePrefs,
            backend = { app.voiceBackend },
            chat = ChatVoicePort(viewModel, classic = true),
            words = { DictationCustomWords.load(context) },
            keepsListening = keepsListening,
        )
    }
}

/**
 * Asks to open the voice conversation as soon as the next chat is on screen
 * (the gold voice button on the tab bar has no chat of its own yet: iOS opens
 * the conversation in the profile's current or a new chat).
 */
object VoiceLaunch {
    private val pending = PendingVoiceLaunch()
    @Volatile var active = false

    /** A request for the chat already on screen (a wake phrase said in it). */
    val requests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A live-call handoff targeting a specific stored session id; consumed on that chat only. */
    val sessionRequests = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)

    fun request(profile: String? = null, dashboardId: String? = null, sessionId: String? = null) {
        pending.request(profile, dashboardId, sessionId)
    }

    fun matchesPending(profile: String? = null, dashboardId: String? = null, sessionId: String? = null): Boolean =
        pending.matchesPending(profile, dashboardId, sessionId)

    fun take(profile: String? = null, dashboardId: String? = null, sessionId: String? = null): Boolean =
        pending.take(profile, dashboardId, sessionId) != null

    fun takeMatching(
        profile: String? = null,
        dashboardId: String? = null,
        sessionIds: Collection<String>,
    ): Boolean = pending.takeMatching(profile, dashboardId, sessionIds) != null

    fun clear() = pending.clear()
}

/** Formats elapsed call duration like iOS `V2CallHeaderTitle.clock`: `0:12`, `4:05`, `1:02:09`. */
internal fun formatCallClock(seconds: Int): String {
    val total = seconds.coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return if (hours > 0) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(java.util.Locale.US, "%d:%02d", minutes, secs)
    }
}

/**
 * Swallows every pointer event under this node so a full-screen overlay does not
 * leak presses to the screen behind it. An empty `pointerInput` block does not
 * do this: the suspending block returns at once, the node stops waiting for
 * events, and the hit test falls through to the content underneath.
 */
internal fun Modifier.blockTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            // Final pass: children have already had Initial and Main, so their
            // buttons and scrolls are unaffected; this only keeps the node live.
            awaitPointerEvent(PointerEventPass.Final)
        }
    }
}

/**
 * Full-screen voice call sheet modeled closely on iOS Conduit's `LiveVoiceCallSheet.swift`:
 * centered title & ticking call clock flanked by a circular glass Close button, the Siri
 * Liquid Glass orb (`LiquidOrb`, wired to `VoicePrefs.animateCallOrb` and live mic/speaker
 * audio levels), centered status title + detail, bottom two-line captions that reserve room
 * so the orb never jumps, a crossfading Transcript view with a 28 dp still mini-orb header
 * and rounded speech bubbles, and a row of iOS-style circular glass controls.
 */
@Composable
fun VoiceConversationSheet(
    call: LiveCall,
    profileName: String,
    onClose: () -> Unit,
    onMinimise: () -> Unit,
    pendingScreenshot: PendingScreenshot? = null,
    onDiscardScreenshot: (() -> Unit)? = null,
    onOpenScreenshot: ((Attachment) -> Unit)? = null,
    onMoveScreenshotToNewChat: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as ConduitApp
    val controller = call.controller
    val viewModel = call.viewModel
    val answeredCall = call.answered
    LaunchedEffect(pendingScreenshot?.attachment?.uri) {
        val current = pendingScreenshot ?: return@LaunchedEffect
        val uri = current.attachment.uri
        // The call remembers it: a picture may have come while this sheet was put away.
        if (uri == call.notedPicture) return@LaunchedEffect
        call.notedPicture = uri
        // A call that hasn't started yet is told of it in its instructions; the Camera tells the call about its own photo.
        if (call.started && current.kind == SharedPictureKind.SCREENSHOT) {
            val notice = if (controller is GptLiveConversationController) {
                GptLiveInstructions.pictureNotice(current.kind)
            } else {
                GeminiLiveInstructions.pendingPictureNotice(current.kind)
            }
            controller.notePendingPicture(notice)
        }
    }
    val discardScreenshot: () -> Unit = {
        val kind = pendingScreenshot?.kind ?: SharedPictureKind.SCREENSHOT
        call.notedPicture = null
        controller.notePendingPicture(GeminiLiveInstructions.pictureRemovedNotice(kind))
        onDiscardScreenshot?.invoke()
    }
    val moveScreenshotToNewChat: (() -> Unit)? = onMoveScreenshotToNewChat
    val latestClose = rememberUpdatedState(onClose)
    fun isAllowed(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Without notifications the call still runs; only its controls on the lock screen are missing.
        if (isAllowed(Manifest.permission.RECORD_AUDIO) && answeredCall?.isLive != false) app.liveCalls.start(call) else latestClose.value()
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val allowedProviders by app.voicePrefs.liveConsent.collectAsStateWithLifecycle()
    val consentNeeded = call.mode.voiceGoesTo?.takeIf { it !in allowedProviders }
    LaunchedEffect(call, consentNeeded) {
        if (call.started || consentNeeded != null) return@LaunchedEffect
        if (answeredCall != null) {
            lifecycle.currentStateFlow.first { it == androidx.lifecycle.Lifecycle.State.RESUMED }
            if (!answeredCall.isLive) return@LaunchedEffect
        }
        val missing = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && app.liveCalls.runsOffScreen(call)) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::isAllowed)
        if (missing.isEmpty()) app.liveCalls.start(call) else permissions.launch(missing.toTypedArray())
    }
    // Keep phone awake during voice conversations (Settings > Voice > Calls).
    val view = LocalView.current
    DisposableEffect(controller) {
        view.keepScreenOn = app.voicePrefs.keepScreenAwake
        onDispose { view.keepScreenOn = false }
    }
    KeepScreenOrientation()
    // Back puts a live call away and ends Classic, as swiping the sheet down does on iOS.
    BackHandler(onBack = if (call.canMinimise) onMinimise else onClose)

    val voiceMode = call.mode
    val live = voiceMode.isLive
    val animateOrb = app.voicePrefs.animateCallOrb
    var showTranscript by remember { mutableStateOf(false) }

    val state = controller.state
    val connecting = controller.isConnecting

    // Call clock ticks once per second while the session is open and not failed (iOS V2CallHeaderTitle).
    val elapsedSeconds = callSeconds(call, ticking = call.started && state !is VoiceState.Failed)

    // A live call keeps its own lines. Classic's are accumulated here, so both bottom captions
    // and the Transcript drawer keep history.
    val transcript = remember(controller) { mutableStateListOf<CallTranscriptEntry>() }
    var nextEntryId by remember(controller) { mutableIntStateOf(1) }
    var previousHeard by remember(controller) { mutableStateOf("") }
    var previousReply by remember(controller) { mutableStateOf("") }

    val heardNow = controller.lastHeard.trim()
    val replyNow = controller.lastReply.trim()
    LaunchedEffect(heardNow) {
        if (heardNow.isNotEmpty() && heardNow != previousHeard) {
            previousHeard = heardNow
            val last = transcript.lastOrNull()
            if (last != null && last.isUser) {
                transcript[transcript.lastIndex] = last.copy(text = heardNow)
            } else {
                transcript.add(CallTranscriptEntry(id = nextEntryId++.toLong(), isUser = true, text = heardNow))
            }
        }
    }
    LaunchedEffect(replyNow) {
        if (replyNow.isNotEmpty() && replyNow != previousReply) {
            previousReply = replyNow
            val last = transcript.lastOrNull()
            if (last != null && !last.isUser) {
                transcript[transcript.lastIndex] = last.copy(text = replyNow)
            } else {
                transcript.add(CallTranscriptEntry(id = nextEntryId++.toLong(), isUser = false, text = replyNow))
            }
        }
    }

    val hasCamera = remember {
        listOf(PackageManager.FEATURE_CAMERA, PackageManager.FEATURE_CAMERA_FRONT).any(context.packageManager::hasSystemFeature)
    }
    var cameraOpen by remember(controller) { mutableStateOf(false) }
    var addingPhoto by remember(controller) { mutableStateOf(false) }
    var photoFailure by remember(controller) { mutableStateOf<String?>(null) }
    var cameraDenied by remember(controller) { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) cameraOpen = true else cameraDenied = true
    }

    // The sheet shares the chat's window: a live handler here keeps the node in the hit test
    // so presses between controls do not fall through to the chat below.
    ConduitBackdrop(modifier = Modifier.blockTouches()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            VoiceCallScreen(
                controller = controller,
                profileName = profileName,
                voiceMode = voiceMode,
                live = live,
                animateOrb = animateOrb,
                connecting = connecting,
                elapsedSeconds = elapsedSeconds,
                transcript = controller.transcript?.entries ?: transcript,
                showTranscript = showTranscript,
                onToggleTranscript = { showTranscript = !showTranscript },
                onClose = onClose,
                onMinimise = onMinimise.takeIf { call.canMinimise },
                consentNeeded = consentNeeded,
                onAllowConsent = { consentNeeded?.let { app.voicePrefs.setLiveConsent(it, granted = true) } },
                onCamera = if (hasCamera) { { cameraPermission.launch(Manifest.permission.CAMERA) } } else null,
                cameraEnabled = !connecting && !addingPhoto,
                banner = {
                    ScreenQuestionVoiceBanner(
                        screenshot = pendingScreenshot?.attachment,
                        kind = pendingScreenshot?.kind ?: SharedPictureKind.SCREENSHOT,
                        onDiscard = discardScreenshot,
                        onOpen = { pendingScreenshot?.attachment?.let { onOpenScreenshot?.invoke(it) } },
                        onNewChat = moveScreenshotToNewChat,
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp),
            )
        }
        if (cameraOpen) {
            CallCamera(
                onUse = { photo ->
                    cameraOpen = false
                    addingPhoto = true
                    app.liveCalls.launchDuring(call) {
                        try {
                            photoFailure = addCallPhoto(context, photo, viewModel, controller)
                            if (photoFailure == null) Haptics.selection(view)
                        } finally {
                            addingPhoto = false
                        }
                    }
                },
                onFailed = {
                    cameraOpen = false
                    photoFailure = photoNotSavedMessage()
                },
                onClose = { cameraOpen = false },
            )
        }
    }
    photoFailure?.let { reason ->
        AlertDialog(
            onDismissRequest = { photoFailure = null },
            title = { Text(tr("The photo wasn't added")) },
            text = { Text(reason) },
            confirmButton = { TextButton(onClick = { photoFailure = null }) { Text(tr("OK")) } },
        )
    }
    if (cameraDenied) CameraDeniedDialog(onDismiss = { cameraDenied = false })
}

/** Turning the phone, for a photo say, would recreate the activity and close the camera. */
@Composable
internal fun KeepScreenOrientation() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { previous?.let { activity.requestedOrientation = it } }
    }
}

/** Android stops asking after the second no, so the way on is this app's page in Android's Settings. */
@Composable
internal fun CameraDeniedDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("The photo wasn't added")) },
        text = { Text(tr("Taking a photo or video needs camera access. You can allow it in Settings.")) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    runCatching { context.startActivity(settings) }
                },
            ) { Text(tr("Open Settings")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Not Now")) } },
    )
}

@Composable
internal fun VoiceCallScreen(
    controller: VoiceCall,
    profileName: String,
    voiceMode: VoiceMode,
    live: Boolean,
    animateOrb: Boolean,
    connecting: Boolean,
    elapsedSeconds: Int,
    transcript: List<CallTranscriptEntry>,
    showTranscript: Boolean,
    onToggleTranscript: () -> Unit,
    onClose: () -> Unit,
    /** Puts the sheet away while the call goes on; null for Classic, which ends with it, and before the call begins. */
    onMinimise: (() -> Unit)? = null,
    /** The provider the user hasn't allowed yet: the screen asks in place of the call. */
    consentNeeded: LiveVoiceProvider? = null,
    onAllowConsent: () -> Unit = {},
    /** Null on a device without a camera. */
    onCamera: (() -> Unit)? = null,
    cameraEnabled: Boolean = true,
    banner: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val state = controller.state
    val paused = controller.isMicrophonePaused
    val interruptAvailable = controller.interruptAvailable
    val outputMuted = controller.isOutputMuted
    val failed = state is VoiceState.Failed

    // Sample the live speaker PCM peak at display rate while Speaking so the Liquid Orb
    // reacts directly to real speaker audio (Classic TTS leaves outputLevel == 0, letting
    // LiquidOrb smoothly synthesize syllable swell).
    var speakingLevel by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state == VoiceState.Speaking) {
        if (state == VoiceState.Speaking) {
            while (true) {
                speakingLevel = controller.outputLevel
                delay(33L)
            }
        } else {
            speakingLevel = 0f
        }
    }

    val classicListening = !live && state == VoiceState.Listening && !paused
    val view = LocalView.current
    LaunchedEffect(classicListening) {
        if (classicListening) {
            snapshotFlow { controller.isListeningReady }.first { it }
            Haptics.selection(view)
        }
    }
    val orbConnecting = connecting || (classicListening && !controller.isListeningReady)
    val orbState = state.toLiquidOrbState(paused = paused, connecting = orbConnecting)
    val orbOpacity = orbTargetOpacity(state = state, paused = paused, connecting = orbConnecting)
    val orbAudioLevel = when {
        state == VoiceState.Speaking -> speakingLevel
        state == VoiceState.Listening && !paused -> controller.level
        else -> 0f
    }

    val displayProfile = profileName.trim().ifEmpty { "Hermes" }
    val (statusTitle, statusDetail) = voiceStatusCopy(controller, voiceMode, displayProfile)

    val headerTitle = if (live) tr("Voice call") else tr("Voice conversation")
    val headerSubtitle = buildList {
        add(displayProfile)
        add(tr(voiceMode.title))
        if (consentNeeded == null) add(formatCallClock(elapsedSeconds))
    }.joinToString(" · ")

    Column(modifier = modifier) {
        // Header: 44dp circular glass Minimize (Close for Classic) on left, centered title + ticking clock,
        // 44dp balance spacer on right. A swipe down on it puts a live call away too.
        var pulled by remember { mutableFloatStateOf(0f) }
        val putAwayDistance = with(LocalDensity.current) { 56.dp.toPx() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .draggable(
                    enabled = onMinimise != null,
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { pulled += it },
                    onDragStopped = {
                        if (pulled >= putAwayDistance) onMinimise?.invoke()
                        pulled = 0f
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val leaveLabel = if (onMinimise != null) tr("Minimize call") else tr("Close")
            IconTooltip(leaveLabel) {
                ConduitGlassControl(
                    onClick = onMinimise ?: onClose,
                    cornerRadius = 22.dp,
                    modifier = Modifier.size(44.dp).semantics { contentDescription = leaveLabel },
                ) {
                    Icon(
                        imageVector = if (onMinimise != null) ConduitIcons.ChevronDown else ConduitIcons.Xmark,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = headerTitle,
                    color = ConduitColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = headerSubtitle,
                    style = TextStyle(
                        color = ConduitColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            // Mirrors the 44dp leading button so the centered title stays optically centered (iOS LiveVoiceCallSheet).
            Spacer(Modifier.size(44.dp))
        }

        if (consentNeeded != null) {
            LiveVoiceConsentPanel(consentNeeded, onAllow = onAllowConsent, onNotNow = onClose, modifier = Modifier.weight(1f))
            return@Column
        }

        banner()

        // Body: crossfades cleanly between the Orb Stage and the Transcript View (matching iOS).
        AnimatedContent(
            targetState = showTranscript,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    fadeIn(tween(250)) togetherWith fadeOut(tween(200))
                }
            },
            label = "voiceCallBody",
        ) { transcriptOpen ->
            if (transcriptOpen) {
                CallTranscriptPane(
                    orbState = orbState,
                    failed = failed,
                    statusTitle = statusTitle,
                    statusDetail = statusDetail,
                    transcript = transcript,
                    engine = VoiceCallEngine.of(voiceMode),
                    visualText = controller.visualText,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                CallOrbStage(
                    orbState = orbState,
                    audioLevel = orbAudioLevel,
                    animateOrb = animateOrb,
                    failed = failed,
                    targetAlpha = orbOpacity,
                    statusTitle = statusTitle,
                    statusDetail = statusDetail,
                    transcript = transcript,
                    visualText = controller.visualText,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Bottom control row: iOS LiveVoiceCallSheet round controls.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top,
        ) {
            if (failed) {
                CallControlButton(
                    label = tr("Try again"),
                    icon = ConduitIcons.Refresh,
                    style = CallControlStyle.Normal,
                    onClick = { controller.listen() },
                )
                CallControlButton(
                    label = tr("Transcript"),
                    icon = ConduitIcons.TextBubble,
                    style = if (showTranscript) CallControlStyle.Selected else CallControlStyle.Normal,
                    onClick = onToggleTranscript,
                )
                CallControlButton(
                    label = tr("End"),
                    icon = ConduitIcons.Phone,
                    style = CallControlStyle.Destructive,
                    onClick = onClose,
                )
            } else {
                if (controller.isPushToTalk) {
                    CallPushToTalkControl(
                        held = controller.isPushToTalkHeld,
                        enabled = state != VoiceState.Transcribing && state != VoiceState.Thinking,
                        onPress = { controller.beginPushToTalk() },
                        onRelease = { send -> controller.endPushToTalk(send) },
                    )
                } else {
                    val micIdleOrPaused = paused || state == VoiceState.Idle
                    val micLabel = when {
                        state == VoiceState.Transcribing -> tr("Transcribing")
                        paused -> tr("Unmute")
                        state == VoiceState.Idle -> tr("Listen")
                        else -> tr("Mute")
                    }
                    val micIcon = when {
                        state == VoiceState.Transcribing -> ConduitIcons.Waveform
                        micIdleOrPaused -> Icons.Outlined.MicOff
                        else -> Icons.Outlined.Mic
                    }
                    CallControlButton(
                        label = micLabel,
                        icon = micIcon,
                        style = if (paused) CallControlStyle.Selected else CallControlStyle.Normal,
                        enabled = state != VoiceState.Transcribing,
                        onClick = {
                            if (micIdleOrPaused) controller.listen() else controller.pauseMicrophone()
                        },
                    )
                }

                CallControlButton(
                    label = if (outputMuted) tr("Unmute") else tr("Silence"),
                    icon = if (outputMuted) {
                        Icons.AutoMirrored.Outlined.VolumeOff
                    } else {
                        Icons.AutoMirrored.Outlined.VolumeUp
                    },
                    style = if (outputMuted) CallControlStyle.Selected else CallControlStyle.Normal,
                    onClick = { controller.muteOutput(!outputMuted) },
                )

                CallControlButton(
                    label = tr("Interrupt"),
                    icon = ConduitIcons.Stop,
                    style = CallControlStyle.Normal,
                    enabled = interruptAvailable,
                    onClick = { controller.interrupt() },
                )

                if (onCamera != null) {
                    CallControlButton(
                        label = tr("Camera"),
                        icon = Icons.Outlined.PhotoCamera,
                        style = CallControlStyle.Normal,
                        enabled = cameraEnabled,
                        onClick = onCamera,
                    )
                }

                CallControlButton(
                    label = tr("Transcript"),
                    icon = ConduitIcons.TextBubble,
                    style = if (showTranscript) CallControlStyle.Selected else CallControlStyle.Normal,
                    onClick = onToggleTranscript,
                )

                CallControlButton(
                    label = tr("End"),
                    icon = ConduitIcons.Phone,
                    style = CallControlStyle.Destructive,
                    onClick = onClose,
                )
            }
        }
    }
}

/**
 * The main orb stage matching iOS `LiveVoiceCallSheet.stage`:
 * centered Siri Liquid Glass orb, status title & detail beneath it, and a reserved
 * bottom captions slot (last 2 lines) so the orb never jumps when speech arrives.
 */
@Composable
private fun CallOrbStage(
    orbState: LiquidOrbState,
    audioLevel: Float,
    animateOrb: Boolean,
    failed: Boolean,
    targetAlpha: Float,
    statusTitle: String,
    statusDetail: String,
    transcript: List<CallTranscriptEntry>,
    visualText: String,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        // Matches iOS: sphere fills ~72% of canvas; 232dp canvas yields an ~167-184dp visible sphere
        // and shrinks smoothly on compact screens so captions and status never clip.
        val orbSize = (maxHeight * 0.44f).coerceIn(132.dp, 232.dp)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            LiquidOrb(
                state = orbState,
                audioLevel = audioLevel,
                animates = animateOrb,
                failed = failed,
                targetAlpha = targetAlpha,
                modifier = Modifier.size(orbSize),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = statusTitle,
                color = ConduitColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 26.sp,
                textAlign = TextAlign.Center,
            )
            if (statusDetail.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = statusDetail,
                    color = if (failed) ConduitColors.Destructive else ConduitColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.weight(1f))

            // Bottom captions block: minHeight reserved from the start so the orb never jumps.
            val recentLines = transcript.takeLast(2)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp)
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                recentLines.forEachIndexed { index, entry ->
                    val isLatest = index == recentLines.lastIndex
                    Text(
                        text = entry.text,
                        color = if (isLatest) ConduitColors.TextPrimary else ConduitColors.TextSecondary,
                        fontSize = if (isLatest) 17.sp else 15.sp,
                        lineHeight = if (isLatest) 22.sp else 20.sp,
                        textAlign = TextAlign.Center,
                        maxLines = if (isLatest) 4 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (visualText.isNotEmpty()) {
                    ConduitGlassSurface(
                        cornerRadius = 16.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = tr("On your screen"),
                                color = ConduitColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = visualText,
                                color = ConduitColors.TextPrimary,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Scrollable transcript drawer matching iOS `LiveVoiceCallSheet.transcriptList`:
 * a 28 dp still mini-orb beside the live status line, over rounded Accent/Aura speech bubbles.
 */
@Composable
private fun CallTranscriptPane(
    orbState: LiquidOrbState,
    failed: Boolean,
    statusTitle: String,
    statusDetail: String,
    transcript: List<CallTranscriptEntry>,
    /** Null for Classic, the one mode whose Close ends the conversation. */
    engine: VoiceCallEngine?,
    visualText: String,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(transcript.size, transcript.lastOrNull()?.text) {
        if (transcript.isNotEmpty()) {
            listState.animateScrollToItem(transcript.lastIndex)
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LiquidOrb(
                state = orbState,
                audioLevel = 0f,
                animates = false,
                failed = failed,
                modifier = Modifier.size(34.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = statusTitle,
                    color = ConduitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (statusDetail.isNotEmpty()) {
                    Text(
                        text = statusDetail,
                        color = if (failed) ConduitColors.Destructive else ConduitColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (transcript.isEmpty() && visualText.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (engine == null) tr("Your conversation also continues in chat. Close ends this voice session.")
                    else tr("What you and the assistant say will appear here."),
                    color = ConduitColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(transcript, key = { it.id }) { CallTranscriptBubble(it, spokenLine(it, engine)) }
                if (visualText.isNotEmpty()) {
                    item(key = "visual_text") {
                        ConduitGlassSurface(
                            cornerRadius = 18.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = tr("On your screen"),
                                    color = ConduitColors.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = visualText,
                                    color = ConduitColors.TextPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What TalkBack reads for a line, whose speaker is otherwise only its side and colour (iOS `VoiceChatCallTranscriptSheet.label`). */
internal fun spokenLine(entry: CallTranscriptEntry, engine: VoiceCallEngine?): String = when {
    entry.isUser -> trf("You: %s", entry.text)
    engine == VoiceCallEngine.GeminiLive -> trf("Gemini: %s", entry.text)
    engine == VoiceCallEngine.QwenLive -> trf("Qwen: %s", entry.text)
    engine == VoiceCallEngine.GptLive -> trf("GPT-Live: %s", entry.text)
    engine == VoiceCallEngine.GrokLive -> trf("Grok: %s", entry.text)
    else -> trf("Hermes: %s", entry.text)
}

/** One spoken line, in the call's transcript and a saved call's. */
@Composable
internal fun CallTranscriptBubble(entry: CallTranscriptEntry, spoken: String) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (entry.isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            text = entry.text,
            color = ConduitColors.TextPrimary,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            modifier = Modifier
                .semantics { contentDescription = spoken }
                .widthIn(max = 320.dp)
                .background((if (entry.isUser) ConduitColors.Accent else ConduitColors.Aura).copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

private enum class CallControlStyle {
    Normal,
    Selected,
    Destructive,
}

/** A control's circle: 60 dp, or what its share of the row leaves when a narrow phone has six (iOS `LiveVoiceCallButtonRowFit`). */
private val CallControlCircle = Modifier.padding(horizontal = 3.dp).widthIn(max = 60.dp).fillMaxWidth().aspectRatio(1f)

/** A control's name: a long word shrinks rather than breaks (iOS `minimumScaleFactor`). */
@Composable
private fun CallControlCaption(label: String) {
    ClampedFontScale {
        Text(
            text = label,
            color = ConduitColors.TextSecondary,
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 11.sp),
            lineHeight = 13.sp,
            maxLines = if (' ' in label) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * One circular control in the call screen's bottom row, matching iOS `LiveVoiceCallButtonIcon`:
 * frosted `ConduitGlassControl` when normal, high-contrast inverted circle when selected,
 * and destructive red for End.
 */
@Composable
private fun RowScope.CallControlButton(
    label: String,
    icon: ImageVector,
    style: CallControlStyle,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.weight(1f).alpha(if (enabled) 1f else 0.4f),
    ) {
        if (style == CallControlStyle.Normal) {
            ConduitGlassControl(
                onClick = onClick,
                enabled = enabled,
                cornerRadius = 30.dp,
                modifier = CallControlCircle.semantics { contentDescription = label },
            ) {
                Icon(icon, contentDescription = null, tint = ConduitColors.TextPrimary, modifier = Modifier.size(24.dp))
            }
        } else {
            val fill = if (style == CallControlStyle.Destructive) ConduitColors.Destructive else ConduitColors.TextPrimary
            val tint = if (style == CallControlStyle.Destructive) Color.White else ConduitColors.Background
            Box(
                modifier = CallControlCircle
                    .clip(CircleShape)
                    .background(fill, CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        CallControlCaption(label)
    }
}

/**
 * Push-to-talk circular control matching iOS `VoicePushToTalkControl`:
 * press and hold to listen, release to send, slide more than 72 dp away to cancel.
 */
@Composable
private fun RowScope.CallPushToTalkControl(
    held: Boolean,
    enabled: Boolean,
    onPress: () -> Unit,
    onRelease: (send: Boolean) -> Unit,
) {
    val press = rememberUpdatedState(onPress)
    val release = rememberUpdatedState(onRelease)
    val cancelDistancePx = with(LocalDensity.current) { 72.dp.toPx() }
    var cancelling by remember { mutableStateOf(false) }

    val style = when {
        held && cancelling -> CallControlStyle.Destructive
        held -> CallControlStyle.Selected
        else -> CallControlStyle.Normal
    }
    val icon = when {
        held && cancelling -> ConduitIcons.Xmark
        held -> ConduitIcons.Waveform
        else -> Icons.Outlined.Mic
    }
    val label = tr("Hold to talk")

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .weight(1f)
            .alpha(if (enabled) 1f else 0.4f),
    ) {
        // The gesture lives on one stable outer Box: pressing changes `style`, and
        // switching the composable that carries `pointerInput` would cancel the
        // active gesture before release or drag-to-cancel could run.
        Box(
            modifier = CallControlCircle
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val origin = down.position
                        var isCancelling = false
                        cancelling = false
                        press.value()
                        val completed = try {
                            drag(down.id) { change ->
                                val offset = change.position - origin
                                isCancelling = hypot(offset.x, offset.y) > cancelDistancePx
                                cancelling = isCancelling
                            }
                        } finally {
                            cancelling = false
                        }
                        release.value(completed && !isCancelling)
                    }
                }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            if (style == CallControlStyle.Normal) {
                ConduitGlassControl(cornerRadius = 30.dp, modifier = Modifier.fillMaxSize()) {
                    Icon(icon, contentDescription = null, tint = ConduitColors.TextPrimary, modifier = Modifier.size(24.dp))
                }
            } else {
                val fill = if (style == CallControlStyle.Destructive) ConduitColors.Destructive else ConduitColors.TextPrimary
                val tint = if (style == CallControlStyle.Destructive) Color.White else ConduitColors.Background
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(fill, CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        CallControlCaption(label)
    }
}
