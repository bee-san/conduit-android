package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.data.AttachmentKind
import app.conduit.android.data.BotQuestionAnswer
import app.conduit.android.data.BotWorkAction
import app.conduit.android.data.BotWorkCoordination
import app.conduit.android.data.BotWorkItem
import app.conduit.android.data.BotWorkKind
import app.conduit.android.data.BotWorkPlan
import app.conduit.android.data.BotWorkPlanItem
import app.conduit.android.data.BotWorkRefresh
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.BotWorkStoreState
import app.conduit.android.data.ChatCronReports
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.ChatReducer
import app.conduit.android.data.ComposerAction
import app.conduit.android.data.ConnectionStatus
import app.conduit.android.data.ModelPickerPrefs
import app.conduit.android.data.ModelQuickPicks
import app.conduit.android.data.ModelSearchMatch
import app.conduit.android.data.NeedsYouItem
import app.conduit.android.data.NeedsYouStore
import app.conduit.android.data.PinnedReplies
import app.conduit.android.data.ProviderInfo
import app.conduit.android.data.ReasoningLevel
import app.conduit.android.data.ReplyPictures
import app.conduit.android.data.WorkstreamActOutcome
import app.conduit.android.data.composerAction
import app.conduit.android.data.modelSearchMatches
import app.conduit.android.data.rowsIn
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import android.widget.Toast
import app.conduit.android.launch.ScreenQuestionPolicy
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.net.SocketState
import app.conduit.android.proto.ApprovalStatus
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.Cards
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.GroupRoom
import app.conduit.android.proto.Role
import app.conduit.android.ui.cards.CardActions
import app.conduit.android.ui.cards.CardStateAccess
import app.conduit.android.ui.cards.ProvideCardActions
import app.conduit.android.ui.work.BotOverviewSheet
import app.conduit.android.ui.work.BotWorkBesideLogic
import app.conduit.android.ui.work.BotWorkBesidePane
import app.conduit.android.ui.work.BotWorkPanel
import app.conduit.android.ui.work.BotWorkTitleLine
import app.conduit.android.ui.work.ChatAskedQuestionBar
import app.conduit.android.ui.work.ChatDeckWorkRow
import app.conduit.android.ui.work.WorkstreamBar
import app.conduit.android.ui.work.WorkstreamChecklistCard
import app.conduit.android.ui.work.WorkstreamTitleLine
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.ProfileGlowAssignment
import app.conduit.android.ui.theme.ProfileGlowColors
import app.conduit.android.ui.theme.ProfileGlowRgb
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.conduitMenuItemColors
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.voice.ChatViewModelOwner
import app.conduit.android.voice.history.VoiceCallLink
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private const val LIVE_WORKING_TAIL_KEY = "__conduit_live_working_tail__"
private val DefaultOpenWorkstreamSession: (String, String) -> Unit = { _, _ -> }
private val DefaultOpenBotScreen: (String) -> Unit = {}

/**
 * Pure resolution, title, polling, composer-stop, and menu helpers for Bot Chat & workstream chats
 * in [ChatScreen] (matches iOS `V2ConversationScreen`, `BotWorkHeader`, `ChatAskedQuestionBar`).
 */
internal object ChatWorkstreamsLogic {
    const val UNMATCHED_WORKSTREAM_READS: Int = 4
    const val UNMATCHED_WORKSTREAM_INTERVAL_MS: Long = 3_000L
    const val DEFAULT_NEW_CONVERSATION_TITLE: String = "New conversation"

    fun sessionIdSet(stored: String?, live: String?): Set<String> = buildSet {
        stored?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        live?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    }

    /** Resolves `(profile, item)` for an open workstream session across snapshots and resolved lists. */
    fun resolveActiveWorkstream(
        state: BotWorkStoreState?,
        sessionIds: Set<String>,
        activeProfile: String,
    ): Pair<String, BotWorkItem>? {
        if (state == null || sessionIds.isEmpty()) return null
        state.snapshots[activeProfile]?.item(sessionIds)?.let { return activeProfile to it }
        state.resolvedLists[activeProfile]?.items?.firstOrNull {
            it.kind == BotWorkKind.WORKSTREAM && it.fromCall.isEmpty() && it.sessionId in sessionIds
        }?.let { return activeProfile to it }
        for ((p, snap) in state.snapshots) {
            snap.item(sessionIds)?.let { return p to it }
        }
        for ((p, list) in state.resolvedLists) {
            list.items.firstOrNull {
                it.kind == BotWorkKind.WORKSTREAM && it.fromCall.isEmpty() && it.sessionId in sessionIds
            }?.let { return p to it }
        }
        return null
    }

    /**
     * The roster's bot for the chat's profile; the default profile also
     * matches the bot the roster marks as default.
     */
    fun chatBotFor(roster: List<BotProfile>, profileName: String): BotProfile? =
        roster.firstOrNull { it.name.equals(profileName, ignoreCase = true) }
            ?: if (BotMode.isDefaultProfile(profileName)) {
                roster.firstOrNull { it.isDefault || BotMode.isDefaultProfile(it.name) }
            } else {
                null
            }

    /**
     * Identifies a canonical Bot Chat (`"Bot Chat"` title or the roster's
     * `canonical_session`, by its registry id or its lineage tip: Bots Home
     * opens the tip, which differs from the id once the chat was compressed).
     * A session already matched to a workstream is never treated as the canonical Bot Chat.
     */
    fun isBotChat(
        chatTitle: String?,
        chatBot: BotProfile?,
        sessionIds: Set<String>,
        isWorkstream: Boolean,
    ): Boolean {
        if (isWorkstream) return false
        if (chatTitle?.trim() == BotMode.CANONICAL_CHAT_TITLE) return true
        val canonical = chatBot?.canonicalSession ?: return false
        return listOf(canonical.id, canonical.resolvedId)
            .any { !it.isNullOrBlank() && it.trim() in sessionIds }
    }

    /**
     * Resolves the top bar title, falling back to `activeWorkstream.shownTitle` on default/blank titles.
     * A Bot Chat is born hidden, so the session list never gives it a title; when
     * [isBotChat] knows it from the roster, a blank title reads as the agent's name,
     * the same as the canonical `"Bot Chat"` title does.
     */
    fun resolveShownTitle(
        chatTitle: String?,
        fallbackTitle: String,
        agentName: String,
        activeWorkstream: BotWorkItem?,
        isBotChat: Boolean = false,
    ): String {
        val raw = chatTitle?.trim().orEmpty()
        if (activeWorkstream != null && (raw.isEmpty() || raw.equals(DEFAULT_NEW_CONVERSATION_TITLE, ignoreCase = true))) {
            return activeWorkstream.shownTitle
        }
        return when {
            raw.isEmpty() && isBotChat -> agentName
            raw.isEmpty() -> fallbackTitle
            raw == BotMode.CANONICAL_CHAT_TITLE -> agentName
            else -> raw
        }
    }

    /**
     * Open asked questions (`asked != null`) belonging to this chat, sorted oldest-first so the
     * oldest question pins at the top with a `"%s more waiting"` badge for the rest.
     */
    fun askedQuestionsForChat(
        items: List<NeedsYouItem>,
        sessionIds: Set<String>,
        profile: String,
    ): List<BotWorkCoordination.CoordinationItem> {
        if (items.isEmpty() || sessionIds.isEmpty()) return emptyList()
        return items
            .asSequence()
            .filter { item ->
                item.asked != null &&
                    item.profile.equals(profile, ignoreCase = true) &&
                    item.sessionIds.any { it in sessionIds }
            }
            .sortedBy { it.since }
            .mapNotNull { it.asked }
            .toList()
    }

    /**
     * Whether a workstream's own chat should show Stop in the idle empty composer so the user can
     * stop a plugin-managed workstream turn that isn't streaming over this socket.
     */
    fun shouldShowWorkstreamComposerStop(
        chatBusy: Boolean,
        hasDraftOrAttachments: Boolean,
        activeWorkstream: BotWorkItem?,
    ): Boolean = !chatBusy &&
        !hasDraftOrAttachments &&
        activeWorkstream != null &&
        !activeWorkstream.isClosed &&
        activeWorkstream.canAct(BotWorkAction.STOP)

    /** Whether a session action (Rename / Archive / Delete) is allowed on this chat. */
    fun allowsDestructiveSessionMenuActions(activeWorkstream: BotWorkItem?): Boolean =
        activeWorkstream == null

    /**
     * The open workstream's checklist plan to show in the chat's Tasks dock, or `null` when no
     * workstream is active or it is already resolved/closed (matching iOS `AppState+ChatCards.swift:44`).
     */
    fun visibleWorkstreamPlan(activeWorkstream: BotWorkItem?): BotWorkPlan? =
        activeWorkstream?.takeIf { !it.isClosed }?.checklistPlan

    /**
     * Whether an unmatched bot chat should look up its workstream identity (`loadResolved` once if
     * already in `workstreamSessionIds`, else poll `refresh` up to 4x 3s apart).
     */
    enum class UnmatchedLookupPlan { NONE, LOAD_RESOLVED_ONCE, POLL_REFRESH }

    fun unmatchedLookupPlan(
        servesBotWorkstreams: Boolean,
        isBotChat: Boolean,
        activeWorkstream: BotWorkItem?,
        sessionIds: Set<String>,
        hasChatBot: Boolean,
        isKnownWorkstreamSession: Boolean,
    ): UnmatchedLookupPlan {
        if (!servesBotWorkstreams || isBotChat || activeWorkstream != null || sessionIds.isEmpty() || !hasChatBot) {
            return UnmatchedLookupPlan.NONE
        }
        return if (isKnownWorkstreamSession) {
            UnmatchedLookupPlan.LOAD_RESOLVED_ONCE
        } else {
            UnmatchedLookupPlan.POLL_REFRESH
        }
    }
}

/**
 * Chat screen:
 * non-floating `ConduitTopBar` with `ConduitControlCapsule`, compact cycling `PinnedRepliesBar`,
 * `EmptyConversationView` with bot hero mark + starter prompt chips, `ReadableContentWidth`
 * transcript with `conduitSoftEdgeFade`, floating jump-to-waiting / jump-to-bottom pills, and
 * full-width `Composer`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    connection: ConduitConnection,
    title: String = tr("Chat"),
    onBack: () -> Unit,
    /** Open another chat (a Branch): its STORED session id and the profile it lives in. */
    onOpenChat: (String, String?) -> Unit = { _, _ -> },
    answeredCall: AnsweredCall? = null,
    /** Opens the chat of the running call, which is another one. */
    onReturnToCall: () -> Unit = {},
    /**
     * Opens the Artifacts screen on this chat: its every id (live and stored),
     * and its folder for the Folder screen's way in.
     */
    onOpenArtifacts: (sessionIds: List<String>, folder: String?) -> Unit = { _, _ -> },
    onBrowseApps: (suggested: List<String>) -> Unit = {},
    /** Reactive workstreams store (`ConduitApp.botWorkStore`); null disables workstream panels/bars. */
    botWorkStore: BotWorkStore? = null,
    /** Reactive waiting/asked-questions store (`ConduitApp.needsYouStore`). */
    needsYouStore: NeedsYouStore? = null,
    /** When true on a Bot Chat, opens the Work panel automatically once and calls [onConsumeInitialOpenWorkPanel]. */
    initialOpenWorkPanel: Boolean = false,
    onConsumeInitialOpenWorkPanel: () -> Unit = {},
    /** Navigates to the coordinating bot's canonical Bot Chat, optionally re-opening its Work panel. */
    onOpenBotChat: (profile: String, openWorkPanel: Boolean) -> Unit = { _, _ -> },
    /** Navigates to a workstream's own full chat screen (`sessionId`, `profile`). */
    onOpenWorkstreamSession: (sessionId: String, profile: String) -> Unit = DefaultOpenWorkstreamSession,
    /** Opens the bot's remote screen for [profile]. */
    onOpenBotScreen: (profile: String) -> Unit = DefaultOpenBotScreen,
    /** Opens a hosted group room by [roomId] from a workstream row's group chip. */
    onOpenGroupRoom: (roomId: String) -> Unit = {},
    /** Opens the Bot Editor for [profile] from Bot Chat's `⋯` menu. */
    onEditBot: (profile: String) -> Unit = {},
    /** Whether the connected host's plugin serves the `bot-workstreams` capability. */
    servesBotWorkstreams: Boolean = true,
) {
    val context = LocalContext.current
    val conduitApp = context.applicationContext as? app.conduit.android.ConduitApp
    val liveCalls = conduitApp?.liveCalls
    val viewModelOwner = LocalViewModelStoreOwner.current as? ChatViewModelOwner
    // This chat's call; its sheet is up unless it was put away.
    val chatCall = liveCalls?.current?.takeIf { it.viewModel === viewModel }
    val voiceOpen = chatCall != null && !chatCall.isMinimised
    val returnToCall: () -> Unit = {
        if (liveCalls?.current?.viewModel === viewModel) liveCalls.restore() else onReturnToCall()
    }
    // One call at a time: asking for voice during one brings that call back.
    val openVoice: () -> Unit = {
        if (liveCalls?.current != null) returnToCall() else liveCalls?.open(viewModel, viewModelOwner)
    }
    LaunchedEffect(viewModel) {
        val dashboardId = conduitApp?.dashboardRegistry?.activeId()
        // Subscribed before the waiting request is read, so none falls between the two.
        launch(start = CoroutineStart.UNDISPATCHED) { VoiceLaunch.requests.collect { openVoice() } }
        launch(start = CoroutineStart.UNDISPATCHED) {
            VoiceLaunch.sessionRequests.collect { targetSessionId ->
                if (targetSessionId in viewModel.trackedSessionIds() &&
                    VoiceLaunch.take(profile = viewModel.activeProfile, dashboardId = dashboardId, sessionId = targetSessionId)
                ) openVoice()
            }
        }
        // Match against original route, resolved, live, and alternate ids so a renamed resume keeps voice handoff.
        if (
            VoiceLaunch.takeMatching(
                profile = viewModel.activeProfile,
                dashboardId = dashboardId,
                sessionIds = viewModel.trackedSessionIds(),
            )
        ) openVoice()
    }

    LaunchedEffect(answeredCall) {
        if (answeredCall?.isLive == true) liveCalls?.open(viewModel, viewModelOwner, answeredCall)
    }
    // Leaving the chat puts its live call away; Classic ends with its sheet.
    val screen = remember { Any() }
    DisposableEffect(viewModel, liveCalls) {
        liveCalls?.chatShown(screen, viewModel)
        onDispose {
            liveCalls?.chatLeft(screen, viewModel, recreating = context.findActivity()?.isChangingConfigurations == true)
        }
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val composerText by viewModel.composer.collectAsStateWithLifecycle()
    val shareActionsVisible by ShareActionsBus.visible.collectAsStateWithLifecycle()
    val socketState by viewModel.socketState.collectAsStateWithLifecycle()
    val connectionStatus by viewModel.connectionStatus.collectAsStateWithLifecycle()
    val slashSuggestions by viewModel.slashSuggestions.collectAsStateWithLifecycle()
    val mentionSuggestions by viewModel.mentionSuggestions.collectAsStateWithLifecycle()
    val chatTitle by viewModel.title.collectAsStateWithLifecycle()
    val pinned by viewModel.pinned.collectAsStateWithLifecycle()
    val done by viewModel.done.collectAsStateWithLifecycle()
    val listRow by viewModel.listRow.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    var categoryPrompt by remember { mutableStateOf<ChatCategoryPrompt?>(null) }
    val closed by viewModel.closed.collectAsStateWithLifecycle()
    val replyReference by viewModel.replyReference.collectAsStateWithLifecycle()
    val busyInputMode by viewModel.busyInputMode.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val contextMeter by viewModel.contextMeter.collectAsStateWithLifecycle()
    val chatFolder by viewModel.folder.collectAsStateWithLifecycle()
    val deviceSettings by ChatDeviceSettings.values.collectAsStateWithLifecycle()

    // The rows the transcript draws: the ViewModel's state keeps every row
    // (and the offline copy is saved from it), so hiding scheduled-job
    // reports here is display only and toggling back shows them again.
    // Filtering the list itself, not the row renderer, leaves no empty
    // LazyColumn slot (and its spacedBy gap) behind a hidden report.
    val displayMessages = remember(state.messages, deviceSettings.cronReports) {
        ChatCronReports.visibleMessages(state.messages, deviceSettings.cronReports)
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val pinnedRepliesBySession by PinnedReplies.bySession.collectAsStateWithLifecycle()
    var pinnedCycleIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(viewModel) {
        viewModel.openChat.collect { stored -> onOpenChat(stored, viewModel.activeProfile) }
    }

    val liveRows = remember(state.messages.map { it.id to it.tools }) {
        if (state.messages.none { message -> message.tools.any { it.name.lowercase() == Cards.ToolName } }) {
            emptyMap()
        } else {
            Cards.latestLiveRows(state.messages)
        }
    }

    val followUpRow = remember(displayMessages.map { Triple(it.id, it.role, it.tools) }) {
        Cards.followUpRow(displayMessages)
    }

    val replySpeeds by viewModel.replySpeeds.collectAsStateWithLifecycle()
    val latestAssistantId = remember(state.messages) {
        state.messages.lastOrNull { it.role == Role.Assistant && it.clarify == null }?.id
    }

    val chatKey = viewModel.ids.stored.ifBlank { viewModel.ids.live.orEmpty() }
    val pinnedReplyIds = pinnedRepliesBySession[chatKey].orEmpty()
    val pinnedMessages = remember(state.messages, pinnedReplyIds) {
        state.messages.filter { it.id in pinnedReplyIds }
    }

    var menuOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var contextSheetOpen by remember { mutableStateOf(false) }
    var modelPickerOpen by remember { mutableStateOf(false) }
    var botScreenOpen by rememberSaveable { mutableStateOf(false) }
    var workspaceOpen by rememberSaveable { mutableStateOf(false) }
    val attachMenu = remember(viewModel) { AttachMenuState() }
    LaunchedEffect(voiceOpen) { if (voiceOpen) attachMenu.close() }
    var viewer by remember { mutableStateOf<ViewerRequest?>(null) }
    var dismissedError by remember(state.error) { mutableStateOf(false) }

    LaunchedEffect(closed) { if (closed) onBack() }

    // A share's action row goes once its draft leaves the composer.
    var hadShareDraft by remember { mutableStateOf(false) }
    LaunchedEffect(composerText) {
        if (composerText.isBlank()) {
            if (hadShareDraft) ShareActionsBus.hide()
            hadShareDraft = false
        } else {
            hadShareDraft = true
        }
    }

    val botRoster by viewModel.botRoster.collectAsStateWithLifecycle()
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    val resolvedIds by viewModel.resolvedIds.collectAsStateWithLifecycle()
    // The chat's saved calls have a card each where they started, and a saved call can be resumed.
    val allCalls = conduitApp?.voiceCalls?.links?.collectAsStateWithLifecycle()?.value
    val callRows = conduitApp?.voiceCalls?.callRows?.collectAsStateWithLifecycle()?.value
    val chatCalls = remember(allCalls, resolvedIds) {
        conduitApp?.voiceCalls?.linksFor(viewModel.trackedSessionIds(), viewModel.activeProfile).orEmpty()
    }
    val savedCall = remember(callRows, resolvedIds, voiceOpen) { liveCalls?.savedCall(viewModel) }
    val transcriptRows = remember(displayMessages, chatCalls) { VoiceCallCards.merge(displayMessages, chatCalls) }
    var openedCall by remember { mutableStateOf<VoiceCallLink?>(null) }
    val profileName = viewModel.activeProfile
    val chatBot = remember(botRoster, profileName) {
        ChatWorkstreamsLogic.chatBotFor(botRoster, profileName)
    }
    val botScreenSupported = rememberChatBotScreenSupport(
        connection,
        chatBot,
        connected = socketState == SocketState.Open,
    )
    val agentName = remember(botRoster, profileName) {
        ComposerPlaceholder.agentName(profileName, botRoster)
    }

    val screenQuestions = conduitApp?.screenQuestions
    val allPendingScreenshots = screenQuestions?.pendingScreenshots?.collectAsStateWithLifecycle()?.value.orEmpty()
    val activeDashboardId = remember(conduitApp, connectionStatus.connected, allPendingScreenshots, resolvedIds) {
        runCatching { conduitApp?.dashboardRegistry?.activeId() }.getOrNull()
    }
    val pendingScreenshotEntry = remember(allPendingScreenshots, resolvedIds, activeDashboardId) {
        val ids = viewModel.trackedSessionIds()
        allPendingScreenshots.lastOrNull { it.dashboardId == activeDashboardId && it.sessionId in ids }
    }
    val pendingScreenshot = pendingScreenshotEntry?.attachment
    // The open chat's newest reply follows the turn as it streams, for Read replies aloud.
    val replyAfterLastUser = remember(state.messages) {
        val lastUser = state.messages.indexOfLast { it.role == Role.User }
        if (lastUser < 0) null else {
            val assistant = state.messages.drop(lastUser + 1)
                .filter { it.role == Role.Assistant && it.clarify == null && it.text.isNotBlank() }
            assistant.lastOrNull()?.let { tail ->
                tail.id to assistant.joinToString("\n\n") { it.text.trim() }
            }
        }
    }
    val turnStreaming = state.busy || state.streaming
    var autoReadId by remember(chatKey) { mutableStateOf<String?>(null) }
    var observedTurn by remember(chatKey) { mutableStateOf(false) }
    DisposableEffect(chatKey) {
        onDispose {
            val id = autoReadId
            autoReadId = null
            observedTurn = false
            if (id != null) conduitApp?.readAloud?.cancelAutoRead(id)
        }
    }
    LaunchedEffect(replyAfterLastUser?.first, replyAfterLastUser?.second, turnStreaming, voiceOpen) {
        val controller = conduitApp?.readAloud ?: return@LaunchedEffect
        if (voiceOpen) {
            autoReadId?.let { controller.cancelAutoRead(it) }
            autoReadId = null
            observedTurn = false
            return@LaunchedEffect
        }
        val reply = replyAfterLastUser
        if (turnStreaming) {
            observedTurn = true
            if (reply == null) return@LaunchedEffect
            if (autoReadId == null) autoReadId = reply.first
            controller.readReplyUpdate(autoReadId!!, reply.second, complete = false)
        } else {
            val id = autoReadId
            if (id != null) {
                val resolvedId = reply?.first ?: id
                if (resolvedId != id) controller.rebindMessageId(id, resolvedId)
                controller.readReplyUpdate(resolvedId, reply?.second.orEmpty(), complete = true)
                autoReadId = null
                observedTurn = false
            } else if (observedTurn) {
                observedTurn = false
                if (reply != null) controller.readReplyUpdate(reply.first, reply.second, complete = true)
            }
        }
    }
    var focusComposerNonce by remember { mutableIntStateOf(0) }
    val screenQuestionHandoff = screenQuestions?.handoff?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(screenQuestionHandoff, resolvedIds) {
        val taken = screenQuestions?.takeHandoff(viewModel.trackedSessionIds()) ?: return@LaunchedEffect
        taken.prefillText?.let { viewModel.onComposerChange(ScreenQuestionPolicy.besideDraft(viewModel.composer.value, it)) }
        if (!taken.autoSendQuestion.isNullOrBlank()) {
            viewModel.send(taken.autoSendQuestion)
        } else if (taken.focusComposer) {
            focusComposerNonce++
        }
    }
    val workState = botWorkStore?.state?.collectAsStateWithLifecycle()?.value
    val needsYouItems = needsYouStore?.items?.collectAsStateWithLifecycle()?.value.orEmpty()
    val sessionIds = remember(resolvedIds) {
        ChatWorkstreamsLogic.sessionIdSet(resolvedIds.stored, resolvedIds.live)
    }
    val activeWorkstreamMatch = remember(workState, sessionIds, profileName) {
        ChatWorkstreamsLogic.resolveActiveWorkstream(workState, sessionIds, profileName)
    }
    val activeWorkstreamProfile = activeWorkstreamMatch?.first ?: profileName
    val activeWorkstream = activeWorkstreamMatch?.second
    val isBotChat = remember(chatTitle, chatBot, sessionIds, activeWorkstream) {
        ChatWorkstreamsLogic.isBotChat(
            chatTitle = chatTitle,
            chatBot = chatBot,
            sessionIds = sessionIds,
            isWorkstream = activeWorkstream != null,
        )
    }
    val workstreamsEnabled = servesBotWorkstreams && botWorkStore != null
    val botSnapshot = workState?.snapshot(profileName)
    val shownTitle = remember(chatTitle, title, agentName, activeWorkstream, isBotChat) {
        ChatWorkstreamsLogic.resolveShownTitle(
            chatTitle = chatTitle,
            fallbackTitle = title,
            agentName = agentName,
            isBotChat = isBotChat,
            activeWorkstream = activeWorkstream,
        )
    }

    var workPanelOpen by rememberSaveable(profileName, isBotChat) { mutableStateOf(false) }
    var workBesideItem by remember(profileName, isBotChat) { mutableStateOf<BotWorkItem?>(null) }

    var groupRoomsById by remember(profileName) { mutableStateOf<Map<String, GroupRoom>>(emptyMap()) }
    LaunchedEffect(connection, connectionStatus.connected, isBotChat, workstreamsEnabled, workPanelOpen) {
        if (!isBotChat || !workstreamsEnabled || !connectionStatus.connected) return@LaunchedEffect
        if (!workPanelOpen && groupRoomsById.isNotEmpty()) return@LaunchedEffect
        val api = connection.groupsApi() ?: return@LaunchedEffect
        try {
            groupRoomsById = api.list().associateBy { it.roomId }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Keep previously loaded group rooms on transient failure.
        }
    }
    val roomNameForId: (String) -> String? = remember(groupRoomsById) {
        { roomId -> groupRoomsById[roomId]?.name }
    }
    val hasGroupRoom: (String) -> Boolean = remember(groupRoomsById) {
        { roomId -> roomId in groupRoomsById }
    }

    LaunchedEffect(initialOpenWorkPanel, isBotChat, workstreamsEnabled) {
        if (initialOpenWorkPanel && isBotChat && workstreamsEnabled) {
            workPanelOpen = true
            onConsumeInitialOpenWorkPanel()
        }
    }
    LaunchedEffect(workPanelOpen, isBotChat) {
        if (!workPanelOpen || !isBotChat) {
            workBesideItem = null
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isLifecycleResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isScreenCovered = voiceOpen || workspaceOpen || botScreenOpen || contextSheetOpen ||
        modelPickerOpen || renameOpen || deleteOpen || viewer != null

    // BotWorkHeader unmatched lookup: a bot's non-Bot-Chat session not yet matched to a workstream
    // checks Resolved once if already known, else polls refresh up to 4 times (3s apart).
    val isKnownWorkstreamSession = remember(workState, sessionIds) {
        workState != null && sessionIds.any { it in workState.workstreamSessionIds }
    }
    val unmatchedLookupPlan = remember(
        workstreamsEnabled,
        isBotChat,
        activeWorkstream,
        sessionIds,
        chatBot,
        isKnownWorkstreamSession,
    ) {
        ChatWorkstreamsLogic.unmatchedLookupPlan(
            servesBotWorkstreams = workstreamsEnabled,
            isBotChat = isBotChat,
            activeWorkstream = activeWorkstream,
            sessionIds = sessionIds,
            hasChatBot = chatBot != null,
            isKnownWorkstreamSession = isKnownWorkstreamSession,
        )
    }
    LaunchedEffect(
        unmatchedLookupPlan,
        botWorkStore,
        profileName,
        sessionIds,
        connectionStatus.connected,
        isLifecycleResumed,
    ) {
        val store = botWorkStore ?: return@LaunchedEffect
        if (!connectionStatus.connected || !isLifecycleResumed) return@LaunchedEffect
        when (unmatchedLookupPlan) {
            ChatWorkstreamsLogic.UnmatchedLookupPlan.NONE -> Unit
            ChatWorkstreamsLogic.UnmatchedLookupPlan.LOAD_RESOLVED_ONCE -> {
                store.loadResolved(profileName, more = false)
            }
            ChatWorkstreamsLogic.UnmatchedLookupPlan.POLL_REFRESH -> {
                for (attempt in 0 until ChatWorkstreamsLogic.UNMATCHED_WORKSTREAM_READS) {
                    if (attempt > 0) delay(ChatWorkstreamsLogic.UNMATCHED_WORKSTREAM_INTERVAL_MS)
                    store.refresh(profileName)
                    if (store.snapshot(profileName)?.isOn == false) return@LaunchedEffect
                    if (store.itemForSession(sessionIds, profileName) != null) return@LaunchedEffect
                }
            }
        }
    }

    // BotWorkRefresh polling (5s when busy, 20s when idle; pauses when off, backgrounded, or covered).
    val pollProfile = when {
        isBotChat -> profileName
        activeWorkstreamMatch != null -> activeWorkstreamMatch.first
        else -> null
    }
    val pollPolicy = pollProfile?.let { workState?.snapshot(it)?.policy }
    LaunchedEffect(
        workstreamsEnabled,
        botWorkStore,
        pollProfile,
        connectionStatus.connected,
        isLifecycleResumed,
        isScreenCovered,
        workPanelOpen,
        pollPolicy,
    ) {
        val store = botWorkStore ?: return@LaunchedEffect
        val targetProfile = pollProfile ?: return@LaunchedEffect
        if (!workstreamsEnabled || !connectionStatus.connected || !isLifecycleResumed || isScreenCovered) {
            return@LaunchedEffect
        }
        while (true) {
            store.refresh(targetProfile)
            val snap = store.snapshot(targetProfile)
            if (snap?.isOn == false) return@LaunchedEffect
            delay(BotWorkRefresh.intervalMs(snap))
        }
    }

    val askedQuestions = remember(needsYouItems, sessionIds, profileName) {
        ChatWorkstreamsLogic.askedQuestionsForChat(needsYouItems, sessionIds, profileName)
    }

    val openWorkstreamFullChat: (String, String) -> Unit = { sessionId, targetProfile ->
        if (sessionId.isNotBlank()) {
            if (onOpenWorkstreamSession === DefaultOpenWorkstreamSession) {
                onOpenChat(sessionId, targetProfile)
            } else {
                onOpenWorkstreamSession(sessionId, targetProfile)
            }
        }
    }

    val openBotScreenAction: () -> Unit = {
        if (onOpenBotScreen === DefaultOpenBotScreen) {
            if (botScreenSupported && chatBot != null) {
                botScreenOpen = true
            }
        } else {
            onOpenBotScreen(profileName)
        }
    }

    // Inline approval routing for WorkstreamApprovalBox: if the open chat currently holds that
    // pending approval, route through ChatViewModel so its card clears in sync.
    val handleWorkAct: suspend (BotWorkItem, BotWorkAction, String?, String?) -> Boolean = { item, actAction, text, reqId ->
        val store = botWorkStore
        if (store == null) {
            false
        } else if ((actAction == BotWorkAction.APPROVE || actAction == BotWorkAction.DENY) && !reqId.isNullOrEmpty()) {
            val choice = if (actAction == BotWorkAction.APPROVE) "once" else "deny"
            val inlineResult = viewModel.answerMatchingApproval(reqId, choice)
            if (inlineResult != null) {
                store.setRefusal(null, profileName)
                if (!inlineResult) {
                    store.setRefusal(tr("Couldn't reach this bot's work. Try again in a moment."), profileName, item.ref)
                }
                scope.launch { store.refresh(profileName, afterAction = true) }
                inlineResult
            } else {
                store.act(
                    profile = profileName,
                    ref = item.ref,
                    action = actAction,
                    text = text,
                    requestId = reqId,
                ) == WorkstreamActOutcome.DONE
            }
        } else {
            store.act(
                profile = profileName,
                ref = item.ref,
                action = actAction,
                text = text,
                requestId = reqId,
            ) == WorkstreamActOutcome.DONE
        }
    }

    val handleAnswerQuestion: suspend (BotWorkCoordination.CoordinationItem, BotQuestionAnswer) -> Unit = { question, given ->
        val store = botWorkStore
        if (store != null) {
            val ok = store.answerQuestion(profile = profileName, questionId = question.id, answer = given)
            if (ok) {
                needsYouStore?.dropAnsweredQuestion(
                    questionId = question.id,
                    profile = profileName,
                    dashboardId = conduitApp?.activeWorkDashboardScope(),
                )
            }
        }
    }
    val botPictures = rememberBotPictures(
        { name -> viewModel.botPicture(name) },
        (context.applicationContext as? app.conduit.android.ConduitApp)?.botPictureStore,
    )
    val activePictureKey = chatBot?.name ?: profileName
    val activePicture = botPictures.pictures[activePictureKey]
    val avatarGlow by produceState<ProfileGlowRgb?>(
        initialValue = null,
        key1 = activePictureKey,
        key2 = activePicture,
    ) {
        value = activePicture?.let { picture ->
            withContext(Dispatchers.Default) {
                runCatching {
                    ProfileGlowColors.extractPalette(picture.asAndroidBitmap()).firstOrNull()
                }.getOrNull()
            }
        }
    }
    val isDefaultProfile = chatBot?.isDefault == true || BotMode.isDefaultProfile(profileName)
    val backdropGlowTint = ProfileGlowAssignment.resolveGlowColor(
        pickedHex = chatBot?.appearanceColor,
        assignedFromAvatar = avatarGlow,
        botColorHex = if (isDefaultProfile) chatBot?.appearanceColor else chatBot?.shownColor,
        fallbackAccent = ConduitColors.Accent,
    )
    val activeModel = remember(modelState.model, chatBot?.model) {
        modelState.model.trim().ifEmpty { chatBot?.model?.trim().orEmpty() }.takeIf { it.isNotEmpty() }
    }
    val modelShort = remember(activeModel) {
        activeModel?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
    }
    val topBarSubtitle = remember(shownTitle, agentName, modelShort, connectionStatus) {
        val parts = listOfNotNull(
            agentName.takeIf { !it.equals(shownTitle, ignoreCase = true) },
            modelShort,
        )
        when {
            parts.isNotEmpty() -> parts.joinToString(" · ")
            !connectionStatus.connected -> connectionStatusWord(connectionStatus)
            else -> null
        }
    }

    val hasDraftOrAttachments = composerText.isNotBlank() || attachments.isNotEmpty() || (pendingScreenshot != null && !state.busy)
    val canMoveScreenshot = pendingScreenshot != null && connectionStatus.connected && (state.messages.isNotEmpty() || state.busy)
    val baseAction = composerAction(
        hasText = hasDraftOrAttachments,
        busy = state.busy,
        busyInputMode = busyInputMode,
    )
    val workstreamStopsInComposer = remember(state.busy, hasDraftOrAttachments, activeWorkstream) {
        ChatWorkstreamsLogic.shouldShowWorkstreamComposerStop(
            chatBusy = state.busy,
            hasDraftOrAttachments = hasDraftOrAttachments,
            activeWorkstream = activeWorkstream,
        )
    }
    val action = if (workstreamStopsInComposer) ComposerAction.Stop else baseAction

    val pictures = remember(state.messages) {
        state.messages.flatMap { message ->
            val local = message.attachments
                .filter { it.kind == AttachmentKind.Image }
                .map { Picture(it.uri, it.displayName) }
            val replies = if (message.role == Role.Assistant) {
                ReplyPictures.pictures(message.text).mapNotNull { (raw, alt) ->
                    viewModel.pictureUrl(raw)?.let { Picture(it, alt.ifBlank { tr("Picture") }) }
                }
            } else {
                emptyList()
            }
            local + replies
        }
    }
    val openViewer: (String) -> Unit = { url ->
        val index = pictures.indexOfFirst { it.url == url }
        viewer = if (index >= 0) {
            ViewerRequest(pictures, index)
        } else {
            ViewerRequest(listOf(Picture(url, tr("Picture"))), 0)
        }
    }

    var pictureClient by remember { mutableStateOf<OkHttpClient?>(null) }
    LaunchedEffect(viewModel) { pictureClient = viewModel.pictureClient() }
    val pictureLoader = remember(pictureClient) {
        ImageLoader.Builder(context)
            .components {
                add(GatewayPictureFetcherFactory { path -> viewModel.pictureBytes(path) })
                pictureClient?.let { client ->
                    add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                }
            }
            .build()
    }

    val streamingId = if (state.streaming) state.messages.lastOrNull()?.id else null
    val showWorkingTail = state.busy && (state.messages.lastOrNull()?.role != Role.Assistant || streamingId == null)
    val turnStartedAtMillis = remember(state.messages) { ChatReducer.turnStartMillis(state.messages) }

    val density = LocalDensity.current
    val nearBottomTolerance = remember(density) { with(density) { 40.dp.toPx() } }
    fun nearEnd(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        val last = info.visibleItemsInfo.lastOrNull() ?: return true
        if (last.index < info.totalItemsCount - 1) return false
        return last.offset + last.size - info.viewportEndOffset <= nearBottomTolerance
    }
    var follow by rememberSaveable(
        stateSaver = listSaver<TranscriptFollow, Boolean>(
            save = { listOf(it.followsNewest) },
            restore = { TranscriptFollow(followsNewest = it[0]) },
        ),
    ) { mutableStateOf(TranscriptFollow()) }
    val dragged by listState.interactionSource.collectIsDraggedAsState()

    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) {
                true
            } else {
                val last = info.visibleItemsInfo.lastOrNull()
                last != null &&
                    last.index >= info.totalItemsCount - 1 &&
                    (last.offset + last.size - info.viewportEndOffset) <= nearBottomTolerance
            }
        }
    }

    val pendingWaitingIndex = remember(transcriptRows) {
        transcriptRows.indexOfLast {
            (it.role == Role.Clarify && it.clarify?.needsAnswer == true) ||
                (it.role == Role.InputPrompt && it.inputPrompt?.isAnswerable == true) ||
                it.connection?.needsUser == true
        }
    }
    val waitingPromptVisible by remember(pendingWaitingIndex) {
        derivedStateOf {
            if (pendingWaitingIndex < 0) {
                true
            } else {
                listState.layoutInfo.visibleItemsInfo.any { it.index == pendingWaitingIndex }
            }
        }
    }

    val readPreview: suspend (String) -> String? = remember(viewModel) {
        { path: String -> viewModel.readPreview(path) }
    }
    val pagesApi = remember(connection, viewModel.activeProfile) { connection.pagesApi(viewModel.activeProfile) }
    val pageStores = remember(connection, viewModel.activeProfile) {
        val profile = viewModel.activeProfile
        suspend { connection.pageStores(profile) }
    }
    val plugin by connection.pluginCapabilities.collectAsStateWithLifecycle()
    val keepsCardState = plugin.reports(CardStateAccess.CAPABILITY)
    val cardState = remember(viewModel, viewModel.cardChat, keepsCardState) {
        if (keepsCardState) viewModel.cardState() else null
    }
    val cardActions = remember(
        viewModel,
        cardState,
        composerText,
        attachments,
        pendingScreenshot,
        state.busy,
        connectionStatus.connected,
    ) {
        CardActions(
            composerEmpty = composerText.isBlank() && attachments.isEmpty() && pendingScreenshot == null,
            canSend = connectionStatus.connected && !state.busy,
            tap = { body, message -> viewModel.sendReviewTap(body, message) },
            send = { text -> viewModel.send(text) },
            edit = viewModel::onComposerChange,
            chat = viewModel.cardChat,
            checklists = viewModel.checklists,
            cardState = cardState,
            scope = viewModel.viewModelScope,
        )
    }

    suspend fun scrollToNewest() {
        val last = listState.layoutInfo.totalItemsCount - 1
        if (last >= 0) listState.scrollToItem(last, scrollOffset = Int.MAX_VALUE)
    }

    LaunchedEffect(dragged) {
        follow = if (dragged) follow.dragBegan() else follow.dragEnded(nearEnd())
        if (follow.pinToNewest() && listState.canScrollForward) scrollToNewest()
    }
    LaunchedEffect(listState) {
        var previous: Pair<Int, Int>? = null
        snapshotFlow { listState.layoutInfo to listState.isScrollInProgress }
            .collect { (info, scrolling) ->
                val first = info.visibleItemsInfo.firstOrNull()
                val position = first?.let { it.index to it.offset }
                val last = previous
                if (info.totalItemsCount > 0) {
                    if (scrolling && !dragged && last != null && position != null &&
                        scrolledUp(last, position)
                    ) {
                        follow = follow.flingingUp(nearEnd())
                    } else if (!scrolling) {
                        follow = follow.restedAtEnd(nearEnd())
                        if (follow.pinToNewest() && listState.canScrollForward) scrollToNewest()
                    }
                }
                previous = position ?: last
            }
    }

    ConduitBackdrop(drifts = true, glowTint = backdropGlowTint) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().then(attachMenu.dismissOnOutsideTap())) {
            val besideWidth = ConduitReadableWidth.besideChatWidth(maxWidth)
            val isWide = besideWidth != null
            val showWork = workPanelOpen && isBotChat && workstreamsEnabled
            val showTrailingWorkPanel = isWide && showWork
            val showWorkSheet = !isWide && showWork

            val reply = displayMessages.replyAtEnd()
            if (isLifecycleResumed && !isScreenCovered && answeredCall == null && !showWorkSheet &&
                !turnStreaming && !contextMeter.compressing && reply != null
            ) {
                val dashboardProfile by connection.dashboardProfile.collectAsStateWithLifecycle()
                LaunchedEffect(viewModel, reply, dashboardProfile) {
                    // Wait for the settled text to be laid out, even if it kept the streaming row's key.
                    withFrameNanos { }
                    snapshotFlow {
                        !listState.canScrollForward && listState.layoutInfo.visibleItemsInfo.any { it.key == reply.id }
                    }.first { it }
                    viewModel.replyVisible(reply)
                }
            }

            LaunchedEffect(isWide) {
                if (!isWide) workBesideItem = null
            }

            val handleBack: () -> Unit = {
                if (activeWorkstreamMatch != null) {
                    onOpenBotChat(activeWorkstreamMatch.first, isWide)
                } else {
                    onBack()
                }
            }

            BackHandler(enabled = activeWorkstreamMatch != null && !workPanelOpen) {
                handleBack()
            }

            val openWorkstreamItem: (BotWorkItem, String) -> Unit = { item, targetProfile ->
                if (BotWorkBesideLogic.canOpenBeside(
                        sessionId = item.sessionId,
                        targetProfile = targetProfile,
                        activeProfile = profileName,
                        isWide = isWide && isBotChat && workstreamsEnabled,
                        isConnected = connectionStatus.connected,
                    )
                ) {
                    workBesideItem = item
                    workPanelOpen = true
                } else {
                    workPanelOpen = false
                    workBesideItem = null
                    openWorkstreamFullChat(item.sessionId, targetProfile)
                }
            }

            val openWorkstreamBySession: (String, String) -> Unit = { sessionId, targetProfile ->
                val resolvedItem = workState?.snapshot(targetProfile)?.items?.firstOrNull { it.sessionId == sessionId }
                    ?: workState?.resolvedList(targetProfile)?.items?.firstOrNull { it.sessionId == sessionId }
                if (resolvedItem != null &&
                    BotWorkBesideLogic.canOpenBeside(
                        sessionId = sessionId,
                        targetProfile = targetProfile,
                        activeProfile = profileName,
                        isWide = isWide && isBotChat && workstreamsEnabled,
                        isConnected = connectionStatus.connected,
                    )
                ) {
                    workBesideItem = resolvedItem
                    workPanelOpen = true
                } else {
                    workPanelOpen = false
                    workBesideItem = null
                    openWorkstreamFullChat(sessionId, targetProfile)
                }
            }

            val topBarSubtitleSlot: (@Composable () -> Unit)? = when {
                isBotChat && workstreamsEnabled && botSnapshot?.isOn == true && botSnapshot.stripText != null -> {
                    {
                        BotWorkTitleLine(
                            snapshot = botSnapshot,
                            isPanelOpen = workPanelOpen,
                            onTogglePanel = { workPanelOpen = !workPanelOpen },
                        )
                    }
                }
                activeWorkstreamMatch != null -> {
                    val wsBotName = workState?.snapshot(activeWorkstreamMatch.first)?.botName
                        ?.takeIf { it.isNotBlank() } ?: agentName
                    {
                        WorkstreamTitleLine(
                            botName = wsBotName,
                            item = activeWorkstreamMatch.second,
                            onOpenBotChat = { onOpenBotChat(activeWorkstreamMatch.first, false) },
                        )
                    }
                }
                else -> null
            }

            Row(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight().imePadding()) {
                    // 1. ConduitTopBar with ConduitControlCapsule
                    ConduitTopBar(
                        title = tr(shownTitle),
                        subtitle = if (topBarSubtitleSlot == null) topBarSubtitle else null,
                        subtitleContent = topBarSubtitleSlot,
                        onBack = handleBack,
                        actions = {
                            ConduitControlCapsule {
                                ConduitCapsuleIconButton(
                                    icon = Icons.Rounded.AutoAwesomeMosaic,
                                    contentDescription = tr("Artifacts"),
                                    onClick = {
                                        Haptics.tap(view)
                                        workPanelOpen = false
                                        onOpenArtifacts(
                                            listOfNotNull(viewModel.ids.live, viewModel.ids.stored).filter { it.isNotBlank() },
                                            chatFolder,
                                        )
                                    },
                                )
                                ConduitCapsuleIconButton(
                                    icon = Icons.Rounded.FolderOpen,
                                    contentDescription = tr("Workspace files"),
                                    onClick = {
                                        Haptics.tap(view)
                                        workPanelOpen = false
                                        workspaceOpen = true
                                    },
                                )
                                if (botScreenSupported && chatBot != null) {
                                    ConduitCapsuleIconButton(
                                        icon = Icons.Rounded.DesktopWindows,
                                        contentDescription = tr("Bot's Screen"),
                                        enabled = connectionStatus.connected,
                                        onClick = {
                                            Haptics.tap(view)
                                            botScreenOpen = true
                                        },
                                    )
                                }
                                Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                                    ConduitCapsuleIconButton(
                                        icon = Icons.Rounded.MoreVert,
                                        contentDescription = tr("Conversation options"),
                                        dotColor = chatMenuAttentionDotColor(connectionStatus),
                                        onClick = {
                                            Haptics.tap(view)
                                            menuOpen = true
                                        },
                                    )
                                    ConduitDropdownMenu(
                                        expanded = menuOpen,
                                        onDismissRequest = { menuOpen = false },
                                        offset = DpOffset(0.dp, 8.dp),
                                        modifier = Modifier.widthIn(min = 216.dp),
                                    ) {
                                        val menuColors = conduitMenuItemColors()
                                        val destructiveColors = conduitMenuItemColors(destructive = true)
                                        val statusDot = connectionDotColor(connectionStatus)
                                        val statusLabel = connectionStatusWord(connectionStatus)
                                        val allowsSessionMutate = ChatWorkstreamsLogic.allowsDestructiveSessionMenuActions(activeWorkstream)

                                        if (!connectionStatus.connected) {
                                            val canReconnect = connection.savedCredentials() != null
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Box(
                                                        modifier = Modifier.size(18.dp),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(8.dp)
                                                                .clip(CircleShape)
                                                                .background(statusDot),
                                                        )
                                                    }
                                                },
                                                text = {
                                                    Column {
                                                        Text(
                                                            text = statusLabel,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            color = ConduitColors.TextPrimary,
                                                        )
                                                        if (canReconnect) {
                                                            Text(
                                                                text = tr("Reconnect"),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = ConduitColors.Accent,
                                                            )
                                                        }
                                                    }
                                                },
                                                trailingIcon = if (canReconnect) {
                                                    {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Refresh,
                                                            contentDescription = null,
                                                            tint = ConduitColors.Accent,
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    }
                                                } else {
                                                    null
                                                },
                                                enabled = canReconnect,
                                                colors = menuColors,
                                                onClick = {
                                                    menuOpen = false
                                                    Haptics.tap(view)
                                                    connection.endQuietReturn()
                                                    connection.savedCredentials()?.let { connection.resumeSaved(it) }
                                                    (connection as? ConnectionAdapter)?.inner?.foregrounded()
                                                },
                                            )
                                        } else {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier.size(18.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(statusDot),
                                                    )
                                                }
                                                Text(
                                                    text = statusLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = ConduitColors.TextSecondary,
                                                )
                                            }
                                        }
                                        HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            text = { Text(tr("Refresh")) },
                                            enabled = socketState == SocketState.Open,
                                            colors = menuColors,
                                            onClick = { menuOpen = false; viewModel.refresh() },
                                        )
                                        if (isBotChat) {
                                            DropdownMenuItem(
                                                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                text = { Text(tr("Edit Bot")) },
                                                enabled = connectionStatus.connected,
                                                colors = menuColors,
                                                onClick = {
                                                    menuOpen = false
                                                    onEditBot(profileName)
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            text = { Text(if (pinned) tr("Unpin chat") else tr("Pin chat")) },
                                            colors = menuColors,
                                            onClick = { menuOpen = false; viewModel.togglePin() },
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Rounded.TaskAlt, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            text = { Text(if (done) tr("Reopen chat") else tr("Mark done")) },
                                            colors = menuColors,
                                            onClick = { menuOpen = false; viewModel.toggleDone() },
                                        )
                                        // A workstream's chat isn't in the Chats list, where the headings are.
                                        listRow?.takeIf { viewModel.canFile(it) && activeWorkstream == null }?.let { row ->
                                            DropdownMenuItem(
                                                leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                text = { Text(tr("Category")) },
                                                colors = menuColors,
                                                onClick = { menuOpen = false; categoryPrompt = ChatCategoryPrompt.File(row) },
                                            )
                                        }
                                        if (allowsSessionMutate) {
                                            DropdownMenuItem(
                                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                text = { Text(tr("Rename")) },
                                                colors = menuColors,
                                                onClick = { menuOpen = false; renameOpen = true },
                                            )
                                        }
                                        HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            text = { Text(tr("Model")) },
                                            colors = menuColors,
                                            onClick = { menuOpen = false; modelPickerOpen = true },
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Rounded.DataUsage, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            text = { Text(tr("Context window")) },
                                            colors = menuColors,
                                            onClick = { menuOpen = false; contextSheetOpen = true },
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Rounded.Compress, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            text = { Text(tr("Compress now")) },
                                            enabled = viewModel.canCompress,
                                            colors = menuColors,
                                            onClick = { menuOpen = false; viewModel.compressNow() },
                                        )
                                        if (allowsSessionMutate) {
                                            HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                                            DropdownMenuItem(
                                                leadingIcon = { Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                text = { Text(tr("Archive")) },
                                                colors = menuColors,
                                                onClick = { menuOpen = false; viewModel.archive() },
                                            )
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Rounded.DeleteOutline,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                },
                                                text = { Text(tr("Delete")) },
                                                colors = destructiveColors,
                                                onClick = { menuOpen = false; deleteOpen = true },
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    )

                    // 1b. WorkstreamBar (interrupted controls or refusal ONLY, on a workstream's own chat)
                    if (activeWorkstreamMatch != null && workstreamsEnabled) {
                        ReadableContentWidth(maxWidth = ConduitReadableWidth.CHAT_MAX) {
                            WorkstreamBar(
                                workStore = botWorkStore,
                                profile = activeWorkstreamMatch.first,
                                item = activeWorkstreamMatch.second,
                                isConnected = connectionStatus.connected,
                            )
                        }
                    }

                    // 1c. Pinned ChatAskedQuestionBar for oldest open question belonging to this chat
                    if (askedQuestions.isNotEmpty() && botWorkStore != null) {
                        val firstQuestion = askedQuestions.first()
                        ReadableContentWidth(maxWidth = ConduitReadableWidth.CHAT_MAX) {
                            ChatAskedQuestionBar(
                                questions = askedQuestions,
                                isActing = workState?.isActing(firstQuestion.id, profileName) == true,
                                isConnected = connectionStatus.connected,
                                refusal = workState?.refusal(profileName, ref = firstQuestion.id),
                                onAnswer = { q, given ->
                                    scope.launch { handleAnswerQuestion(q, given) }
                                },
                            )
                        }
                    }

                // 2. Compact cycling Pinned Replies bar
                if (pinnedMessages.isNotEmpty()) {
                    val safeIdx = pinnedCycleIndex.coerceIn(0, pinnedMessages.lastIndex)
                    val activePinned = pinnedMessages[safeIdx]
                    PinnedRepliesBar(
                        message = activePinned,
                        index = safeIdx,
                        total = pinnedMessages.size,
                        onJump = {
                            Haptics.tap(view)
                            val rowIdx = transcriptRows.indexOfFirst { it.id == activePinned.id }
                            if (rowIdx >= 0) {
                                follow = TranscriptFollow(followsNewest = false)
                                scope.launch { listState.animateScrollToItem(rowIdx) }
                            }
                            if (pinnedMessages.size > 1) {
                                pinnedCycleIndex = (safeIdx + 1) % pinnedMessages.size
                            }
                        },
                        onUnpin = {
                            Haptics.tap(view)
                            if (chatKey.isNotBlank()) {
                                PinnedReplies.toggle(context, chatKey, activePinned.id)
                            }
                            if (pinnedCycleIndex >= pinnedMessages.size - 1) pinnedCycleIndex = 0
                        },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                // 3. Transient error banner
                val errorMessage = state.error
                if (!errorMessage.isNullOrBlank() && !dismissedError) {
                    ConduitGlassSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        cornerRadius = 16.dp,
                        tint = ConduitColors.Error.copy(alpha = 0.12f),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = ConduitColors.Error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable(role = SemanticsRole.Button) { dismissedError = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = tr("Dismiss error"),
                                    tint = ConduitColors.TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // 4. Scrollable Transcript inside ReadableContentWidth + Floating Jump Pills
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    ReadableContentWidth(
                        maxWidth = ConduitReadableWidth.CHAT_MAX,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (transcriptRows.isEmpty() && !state.busy) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                EmptyConversationView(
                                    agentName = agentName,
                                    isBotChat = !isDefaultProfile,
                                    agentBot = chatBot,
                                    agentProfileName = profileName,
                                    botPictures = botPictures,
                                    onPickStarter = { prompt ->
                                        Haptics.tap(view)
                                        viewModel.onComposerChange(prompt)
                                    },
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .conduitSoftEdgeFade(top = 14.dp, bottom = 16.dp),
                                contentPadding = PaddingValues(
                                    horizontal = ConduitSpacing.TranscriptHorizontal,
                                    vertical = 16.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(ConduitSpacing.TranscriptRowGap),
                            ) {
                                items(items = transcriptRows, key = { it.id }) { msg ->
                                    if (msg.displayKind == VoiceCallCards.DISPLAY_KIND) {
                                        chatCalls.firstOrNull { VoiceCallCards.rowId(it) == msg.id }?.let { link ->
                                            VoiceCallCard(link, onOpen = { openedCall = link })
                                        }
                                    } else if (msg.role == Role.Clarify) {
                                        msg.clarify?.let { clarify ->
                                            ClarifyCard(
                                                clarify = clarify,
                                                onAnswer = { questionId, answer ->
                                                    viewModel.answerClarify(clarify.requestId, questionId, answer)
                                                },
                                                onSkip = { questionId -> viewModel.skipClarify(clarify.requestId, questionId) },
                                                onSendForm = { answers -> viewModel.submitClarifyForm(clarify.requestId, answers) },
                                                onSkipAll = { viewModel.skipRemainingClarify(clarify.requestId) },
                                            )
                                        }
                                    } else if (msg.role == Role.InputPrompt) {
                                        msg.inputPrompt?.let { prompt ->
                                            InputPromptCard(
                                                prompt = prompt,
                                                onSubmit = { viewModel.respondToInputPrompt(prompt.requestId, it) },
                                                onSkip = { viewModel.respondToInputPrompt(prompt.requestId, value = null) },
                                            )
                                        }
                                    } else if (msg.role == Role.Connection) {
                                        msg.connection?.let { card ->
                                            ConnectionCard(card, onAnswer = { viewModel.answerConnection(card.opId, it) }, onBrowseApps = onBrowseApps)
                                        }
                                    } else {
                                        ProvideCardActions(cardActions, pagesApi, pageStores) {
                                            MessageItem(
                                                message = msg,
                                                canReact = ChatReducer.canReact(state, msg),
                                                onQuote = viewModel::quote,
                                                onReply = viewModel::replyTo,
                                                onReact = { emoji -> viewModel.react(msg.id, emoji) },
                                                onBranch = viewModel::branch,
                                                onRetry = viewModel::retry,
                                                onPinReply = { id ->
                                                    if (chatKey.isNotBlank()) PinnedReplies.toggle(context, chatKey, id)
                                                },
                                                onEditAndResend = viewModel::editAndResend,
                                                onRetryFailedSend = viewModel::retryFailedOutbox,
                                                onDismissFailedSend = viewModel::dismissFailedOutbox,
                                                canRetry = msg.id == latestAssistantId,
                                                canRemove = socketState == SocketState.Open,
                                                onRemoveLocalNote = viewModel::removeLocalNote,
                                                pinned = msg.id in pinnedReplyIds,
                                                readPreview = readPreview,
                                                isComplete = msg.id != streamingId,
                                                imageLoader = pictureLoader,
                                                resolvePicture = viewModel::pictureUrl,
                                                pictureBaseUrl = viewModel.pictureOrigin(),
                                                onOpenPicture = openViewer,
                                                videoClient = pictureClient,
                                                readVideoBytes = { path -> viewModel.pictureBytes(path) },
                                                downloadVideoFile = { path, dest -> viewModel.downloadGatewayFile(path, dest) },
                                                liveRows = liveRows,
                                                showsFollowUps = msg.id == followUpRow,
                                                widgetScope = chatKey,
                                                replySpeed = replySpeeds?.speedFor(
                                                    rowId = msg.rowId,
                                                    isLatestAssistant = msg.id == latestAssistantId,
                                                    busy = state.busy,
                                                ),
                                                agentName = agentName,
                                                agentBot = chatBot,
                                                agentProfileName = profileName,
                                                botPictures = botPictures,
                                                isBotChat = isBotChat,
                                                botWorkStore = if (workstreamsEnabled) botWorkStore else null,
                                                botWorkProfile = profileName,
                                                listDashboardId = activeDashboardId,
                                                turnStartedAtMillis = turnStartedAtMillis,
                                                onOpenWorkstreamLink = { link ->
                                                    val targetProfile = link.profile ?: profileName
                                                    openWorkstreamBySession(link.sessionId, targetProfile)
                                                },
                                                onOpenWorkCallSession = { sessionId, targetProfile ->
                                                    openWorkstreamBySession(sessionId, targetProfile ?: profileName)
                                                },
                                            )
                                        }
                                    }
                                }

                                if (showWorkingTail) {
                                    item(key = LIVE_WORKING_TAIL_KEY) {
                                        ChatWorkingLine(
                                            agentName = agentName,
                                            agentBot = chatBot,
                                            agentProfileName = profileName,
                                            botPictures = botPictures,
                                            turnStartedAtMillis = turnStartedAtMillis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Floating Jump-to-Waiting or Jump-to-Bottom glass pill
                    val showWaitingJump = pendingWaitingIndex >= 0 && !waitingPromptVisible
                    val showBottomJump = !showWaitingJump && !isNearBottom && transcriptRows.isNotEmpty()

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showWaitingJump || showBottomJump,
                        enter = fadeIn(ConduitMotion.settleSpec(reduceMotion)) + slideInVertically { it / 2 },
                        exit = fadeOut(ConduitMotion.settleSpec(reduceMotion)) + slideOutVertically { it / 2 },
                        modifier = Modifier
                            .align(if (showWaitingJump) Alignment.BottomCenter else Alignment.BottomEnd)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        if (showWaitingJump) {
                            ConduitGlassControl(
                                cornerRadius = 20.dp,
                                tint = ConduitColors.Attention.copy(alpha = 0.18f),
                                onClick = {
                                    Haptics.tap(view)
                                    if (pendingWaitingIndex in transcriptRows.indices) {
                                        follow = TranscriptFollow(followsNewest = false)
                                        scope.launch { listState.animateScrollToItem(pendingWaitingIndex) }
                                    }
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowDownward,
                                        contentDescription = null,
                                        tint = ConduitColors.Attention,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = tr("Go to your question"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ConduitColors.TextPrimary,
                                    )
                                }
                            }
                        } else {
                            ConduitGlassControl(
                                modifier = Modifier.size(44.dp),
                                cornerRadius = 22.dp,
                                onClick = {
                                    Haptics.tap(view)
                                    follow = TranscriptFollow(followsNewest = true)
                                    scope.launch {
                                        val target = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                        listState.animateScrollToItem(target)
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = tr("Jump to bottom"),
                                    tint = ConduitColors.TextPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }

                // 5. Work chips, plan bar, approvals, autocomplete overlays, read-aloud bar & Composer
                ReadableContentWidth(maxWidth = ConduitReadableWidth.CHAT_MAX) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (isWide && isBotChat && workstreamsEnabled) {
                            ChatDeckWorkRow(
                                workStore = botWorkStore,
                                profile = profileName,
                                onOpenWorkstream = { item -> openWorkstreamItem(item, profileName) },
                            )
                        }

                        ChatWorkstreamsLogic.visibleWorkstreamPlan(activeWorkstream)?.let { checklistPlan ->
                            WorkstreamPlanDock(
                                plan = checklistPlan,
                                workRef = activeWorkstream!!.ref,
                                initiallyExpanded = activeWorkstream.isWorking,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }

                        // Out of the way while an approval or suggestions need the room above the composer.
                        if (state.approval == null && slashSuggestions.isEmpty() && mentionSuggestions.isEmpty()) {
                            SessionControlDock(
                                controls = viewModel.sessionControls,
                                connected = connectionStatus.connected,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }

                        state.approval?.let { approval ->
                            ApprovalCard(
                                approval = approval,
                                onChoice = viewModel::answerApproval,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }

                        if (slashSuggestions.isNotEmpty()) {
                            SlashSuggestions(
                                commands = slashSuggestions,
                                onPick = viewModel::pickSuggestion,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }

                        if (slashSuggestions.isEmpty() && mentionSuggestions.isNotEmpty()) {
                            MentionSuggestions(
                                candidates = mentionSuggestions,
                                onPick = viewModel::pickMention,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }

                        liveCalls?.let { LiveCallBar(it, onReturn = returnToCall) }

                        if (savedCall != null && liveCalls?.current == null) {
                            ConduitAccentButton(
                                label = tr("Resume call"),
                                icon = Icons.Rounded.Call,
                                style = AccentButtonStyle.TONAL,
                                enabled = connectionStatus.connected && !state.busy,
                                onClick = openVoice,
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .padding(vertical = 4.dp),
                            )
                        }

                        ReadAloudPlayerBar(
                            controller = (LocalContext.current.applicationContext as app.conduit.android.ConduitApp).readAloud,
                        )

                        if (contextMeter.compressing) CompressingNotice()

                        if (shareActionsVisible && composerText.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ShareActions.all().forEach { shareAction ->
                                    ConduitGlassControl(
                                        cornerRadius = 16.dp,
                                        onClick = {
                                            Haptics.tap(view)
                                            viewModel.onComposerChange(ShareActions.apply(composerText, shareAction))
                                            ShareActionsBus.hide()
                                        },
                                    ) {
                                        Text(
                                            text = shareAction.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = ConduitColors.TextPrimary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Composer(
                            text = composerText,
                            placeholder = trf("Message %s…", agentName),
                            replyReference = replyReference,
                            action = action,
                            isSlashCommand = app.conduit.android.proto.Parse.parseSlashCommand(composerText) != null,
                            attachments = attachments,
                            onTextChange = viewModel::onComposerChange,
                            onSend = {
                                ShareActionsBus.hide()
                                viewModel.sendComposer()
                            },
                            onStop = {
                                if (workstreamStopsInComposer && activeWorkstream != null && botWorkStore != null) {
                                    scope.launch {
                                        botWorkStore.act(
                                            profile = activeWorkstreamProfile,
                                            ref = activeWorkstream.ref,
                                            action = BotWorkAction.STOP,
                                        )
                                    }
                                } else {
                                    viewModel.stop()
                                }
                            },
                            onSubmitMode = { mode ->
                                ShareActionsBus.hide()
                                viewModel.submitInMode(composerText, mode)
                            },
                            onPickChoice = { choice ->
                                ShareActionsBus.hide()
                                viewModel.submitChoice(composerText, choice)
                            },
                            onRemoveReply = viewModel::clearReply,
                            onAttachmentAdded = viewModel::addAttachment,
                            onAttachmentRemoved = viewModel::removeAttachment,
                            onAttachmentFailed = viewModel::attachmentFailed,
                            onOpenAttachment = { attachment ->
                                val index = pictures.indexOfFirst { it.url == attachment.uri }
                                viewer = if (index >= 0) {
                                    ViewerRequest(pictures, index)
                                } else {
                                    ViewerRequest(listOf(Picture(attachment.uri, attachment.displayName)), 0)
                                }
                            },
                            contextPercent = contextMeter.percent,
                            onOpenContext = { contextSheetOpen = true },
                            onVoice = openVoice,
                            callRunning = liveCalls?.current != null,
                            modelName = activeModel ?: if (connectionStatus.connected) tr("Model") else null,
                            onOpenModelPicker = { modelPickerOpen = true },
                            pendingScreenshot = pendingScreenshot,
                            onRemovePendingScreenshot = { viewModel.discardPendingScreenshot() },
                            onMoveScreenshotToNewChat = if (canMoveScreenshot && !voiceOpen) {
                                {
                                    scope.launch {
                                        viewModel.moveComposerScreenshotToNewChat(composerText) { newId ->
                                            onOpenChat(newId, viewModel.profile)
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                            focusRequestNonce = focusComposerNonce,
                            attachMenu = attachMenu,
                        )
                    }
                }
            }

                if (showTrailingWorkPanel) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(1.dp)
                            .background(ConduitColors.Divider),
                    )
                    val activeBeside = workBesideItem
                    BotWorkPanel(
                        workStore = botWorkStore,
                        profile = profileName,
                        botName = agentName,
                        isConnected = connectionStatus.connected,
                        onClose = {
                            workBesideItem = null
                            workPanelOpen = false
                        },
                        onOpenWorkstream = { item -> openWorkstreamItem(item, profileName) },
                        roomNameForId = roomNameForId,
                        hasGroupRoom = hasGroupRoom,
                        onOpenGroupRoom = onOpenGroupRoom,
                        onOpenBotScreen = openBotScreenAction,
                        onAct = handleWorkAct,
                        onAnswerQuestion = handleAnswerQuestion,
                        botAvatar = {
                            ConduitAgentMark(
                                name = agentName,
                                agentBot = chatBot,
                                agentProfileName = profileName,
                                botPictures = botPictures,
                                size = 34.dp,
                            )
                        },
                        besideContent = activeBeside?.let { beside ->
                            {
                                BotWorkBesidePane(
                                    workStore = botWorkStore,
                                    connection = connection,
                                    profile = profileName,
                                    item = beside,
                                    onBack = { workBesideItem = null },
                                    onOpenChat = { sid, prof ->
                                        workBesideItem = null
                                        workPanelOpen = false
                                        openWorkstreamFullChat(sid, prof)
                                    },
                                    agentName = agentName,
                                    agentBot = chatBot,
                                    botPictures = botPictures,
                                    imageLoader = pictureLoader,
                                    resolvePicture = viewModel::pictureUrl,
                                    pictureBaseUrl = viewModel.pictureOrigin(),
                                    onOpenPicture = openViewer,
                                    readPreview = readPreview,
                                    videoClient = pictureClient,
                                    readVideoBytes = { path -> viewModel.pictureBytes(path) },
                                    downloadVideoFile = { path, dest -> viewModel.downloadGatewayFile(path, dest) },
                                    onOpenFailure = { msg ->
                                        botWorkStore.setRefusal(msg, profileName, beside.ref)
                                    },
                                )
                            }
                        },
                        modifier = Modifier
                            .width(besideWidth)
                            .fillMaxHeight()
                            .background(ConduitColors.Background),
                    )
                }
            }

            if (showWorkSheet) {
                BotOverviewSheet(
                    workStore = botWorkStore,
                    profile = profileName,
                    botName = agentName,
                    onChat = { workPanelOpen = false },
                    onDismiss = { workPanelOpen = false },
                    onOpenWorkstream = { item ->
                        workPanelOpen = false
                        openWorkstreamFullChat(item.sessionId, profileName)
                    },
                    showsWork = true,
                    isConnected = connectionStatus.connected,
                    roomNameForId = roomNameForId,
                    hasGroupRoom = hasGroupRoom,
                    onOpenGroupRoom = onOpenGroupRoom,
                    onOpenBotScreen = openBotScreenAction,
                    onAct = handleWorkAct,
                    onAnswerQuestion = handleAnswerQuestion,
                    botAvatar = {
                        ConduitAgentMark(
                            name = agentName,
                            agentBot = chatBot,
                            agentProfileName = profileName,
                            botPictures = botPictures,
                            size = 48.dp,
                        )
                    },
                    artifactsContent = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            ConduitAccentButton(
                                label = tr("Show artifacts"),
                                icon = Icons.Rounded.AutoAwesomeMosaic,
                                style = AccentButtonStyle.TONAL,
                                onClick = {
                                    workPanelOpen = false
                                    onOpenArtifacts(
                                        listOfNotNull(viewModel.ids.live, viewModel.ids.stored).filter { it.isNotBlank() },
                                        chatFolder,
                                    )
                                },
                            )
                        }
                    },
                )
            }

            ComingSoonHost()
        }
    }

    if (renameOpen) {
        RenameSessionDialog(
            initialTitle = chatTitle.orEmpty(),
            onDismiss = { renameOpen = false },
            onRename = { newTitle ->
                renameOpen = false
                viewModel.rename(newTitle)
            },
        )
    }

    ChatCategoryPrompts(
        prompt = categoryPrompt,
        names = categories.names,
        categoryOf = viewModel::categoryOf,
        onPrompt = { categoryPrompt = it },
        onFile = viewModel::fileChat,
        onRename = viewModel::renameCategory,
        onDelete = viewModel::deleteCategory,
    )

    if (deleteOpen) {
        DeleteSessionDialog(
            onDismiss = { deleteOpen = false },
            onDelete = {
                deleteOpen = false
                viewModel.delete()
            },
        )
    }

    viewer?.let { request ->
        PictureViewer(
            pictures = request.pictures,
            startIndex = request.index,
            imageLoader = pictureLoader,
            onBytes = { url -> viewModel.pictureBytes(url) },
            onClose = { viewer = null },
        )
    }

    if (contextSheetOpen) {
        ContextSheet(viewModel = viewModel, onDismiss = { contextSheetOpen = false })
    }

    if (modelPickerOpen) {
        ChatModelPickerSheet(viewModel = viewModel, dashboardId = activeDashboardId, onDismiss = { modelPickerOpen = false })
    }

    modelState.confirmPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissModelConfirm() },
            title = { Text(tr("Confirm model switch")) },
            text = { Text(prompt.message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        Haptics.tap(view)
                        viewModel.confirmPendingModel(onSuccess = { modelPickerOpen = false })
                    },
                ) {
                    Text(tr("Switch"), color = ConduitColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissModelConfirm() }) {
                    Text(tr("Cancel"))
                }
            },
        )
    }

    if (botScreenOpen) {
        chatBot?.let { bot ->
            ChatBotScreenDialog(
                connection = connection,
                bot = bot,
                onDismiss = { botScreenOpen = false },
                botWorkStore = botWorkStore,
                chatSessionIds = sessionIds,
            )
        }
    }

    if (workspaceOpen) {
        Dialog(
            onDismissRequest = { workspaceOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            WorkspaceScreen(
                connection = connection,
                profile = profileName,
                initialPath = chatFolder,
                onBack = { workspaceOpen = false },
                onOpenArtifacts = {
                    workspaceOpen = false
                    onOpenArtifacts(
                        listOfNotNull(viewModel.ids.live, viewModel.ids.stored).filter { it.isNotBlank() },
                        chatFolder,
                    )
                },
            )
        }
    }

    openedCall?.let { link ->
        conduitApp?.voiceCalls?.let { VoiceCallTranscriptSheet(link, it, onDismiss = { openedCall = null }) }
    }

    if (voiceOpen) key(chatCall) {
        VoiceConversationSheet(
            call = chatCall,
            profileName = agentName,
            onClose = {
                liveCalls.end(chatCall)
                if (pendingScreenshot != null) focusComposerNonce++
            },
            onMinimise = liveCalls::minimise,
            pendingScreenshot = pendingScreenshotEntry,
            onDiscardScreenshot = { viewModel.discardPendingScreenshot() },
            onOpenScreenshot = { attachment ->
                viewer = ViewerRequest(listOf(Picture(attachment.uri, attachment.displayName)), 0)
            },
            onMoveScreenshotToNewChat = if (canMoveScreenshot && pendingScreenshotEntry?.kind == SharedPictureKind.SCREENSHOT) {
                {
                    liveCalls.end(chatCall)
                    scope.launch {
                        val newId = viewModel.moveVoiceScreenshotToNewChat()
                        if (newId != null) {
                            VoiceLaunch.request(viewModel.profile, activeDashboardId)
                            onOpenChat(newId, viewModel.profile)
                        } else {
                            viewModel.state.value.error?.takeIf { it.isNotBlank() }?.let { msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                            if (!viewModel.state.value.busy) openVoice() else focusComposerNonce++
                        }
                    }
                }
            } else {
                null
            },
        )
    }
}

private data class ViewerRequest(val pictures: List<Picture>, val index: Int)

private fun scrolledUp(previous: Pair<Int, Int>, now: Pair<Int, Int>): Boolean =
    now.first < previous.first || (now.first == previous.first && now.second < previous.second - 1)

/**
 * Compact cycling Pinned Replies bar:
 * frosted glass card with `Icons.Rounded.PushPin`, index indicator, 1-line excerpt,
 * tap to jump & cycle, and trailing `Icons.Rounded.Close` to unpin.
 */
@Composable
private fun PinnedRepliesBar(
    message: ChatMessage,
    index: Int,
    total: Int,
    onJump: () -> Unit,
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ConduitGlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        tint = ConduitColors.Accent.copy(alpha = 0.08f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = SemanticsRole.Button, onClick = onJump)
                .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.PushPin,
                contentDescription = null,
                tint = ConduitColors.Accent,
                modifier = Modifier.size(16.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (total > 1) trf("Pinned (%s/%s)", index + 1, total) else tr("Pinned reply"),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = ConduitColors.Accent,
                )
                Text(
                    text = message.text.replace('\n', ' ').trim().ifEmpty { tr("Reply") },
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(role = SemanticsRole.Button, onClick = onUnpin),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = tr("Unpin message"),
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Empty conversation hero:
 * frosted glass card with bot hero mark (or sparkle emblem) + tappable frosted starter prompt chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyConversationView(
    agentName: String,
    isBotChat: Boolean,
    agentBot: BotProfile?,
    agentProfileName: String?,
    botPictures: BotPictureCache?,
    onPickStarter: (String) -> Unit,
) {
    val starters = if (isBotChat) {
        listOf(
            tr("What are you working on?"),
            tr("Summarize recent updates"),
            tr("Plan our next steps"),
        )
    } else {
        listOf(
            tr("Summarize my workspace"),
            tr("Help me debug an issue"),
            tr("Draft a plan for today"),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ConduitGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = ConduitRadius.TabBar,
            tint = ConduitColors.Accent.copy(alpha = 0.06f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (isBotChat || agentBot != null) {
                    ConduitAgentMark(
                        name = agentName,
                        agentBot = agentBot,
                        agentProfileName = agentProfileName,
                        botPictures = botPictures,
                        size = 56.dp,
                        active = false,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Accent.copy(alpha = 0.14f))
                            .border(1.dp, ConduitColors.Accent.copy(alpha = 0.28f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                val hasCustomAgentName = !agentName.equals(ChatViewModel.AGENT_NAME, ignoreCase = true)
                Text(
                    text = if (isBotChat || hasCustomAgentName) trf("Chat with %s", agentName) else tr("Ready when you are"),
                    style = MaterialTheme.typography.titleLarge,
                    color = ConduitColors.TextPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (isBotChat) {
                        trf("Ask %s to coordinate tasks, inspect files, or run tools.", agentName)
                    } else {
                        trf("Ask %s anything, attach files or photos, or type / to browse commands.", agentName)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
        ) {
            starters.forEach { starter ->
                val shape = RoundedCornerShape(50)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(shape)
                        .background(ConduitColors.CardFill, shape)
                        .border(0.5.dp, ConduitColors.CardStroke, shape)
                        .clickable(role = SemanticsRole.Button) { onPickStarter(starter) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = starter,
                        style = MaterialTheme.typography.labelMedium,
                        color = ConduitColors.TextPrimary,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

/** A 40 pt glass circle kept for shared toolbar callers (`ArtifactsScreen`, `ProjectsScreen`, `WorkspaceScreen`). */
@Composable
fun GlassCircleButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val fillColor = ConduitColors.Surface.copy(
        alpha = if (AppearanceSettings.isDark) 0.62f else 0.78f,
    )
    Box(
        modifier = modifier
            .size(40.dp)
            .conduitPressable(interactionSource = interactionSource)
            .clip(CircleShape)
            .background(fillColor, CircleShape)
            .border(1.dp, ConduitColors.glassBorderBrush(), CircleShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** The dot color representing [status] (`ConnectionStatusUiTest`). */
internal fun connectionDotColor(status: ConnectionStatus): Color = when {
    status.connected -> ConduitColors.Success                    // .green
    status.hidesBriefReconnect -> ConduitColors.TextSecondary    // .secondary
    status.recovering -> ConduitColors.Attention                 // .orange
    else -> ConduitColors.Destructive                            // .red
}

/**
 * The attention dot on the top-right `⋯` button: only shown when the connection actually needs
 * attention (amber while reconnecting, red while disconnected). Hidden when connected or during
 * a quiet brief reconnect return so healthy chats don't display a perpetual badge.
 */
internal fun chatMenuAttentionDotColor(status: ConnectionStatus): Color? =
    if (!status.connected && !status.hidesBriefReconnect) {
        connectionDotColor(status)
    } else {
        null
    }

/** The menu's connection status word (`ConnectionStatusUiTest`). */
internal fun connectionStatusWord(status: ConnectionStatus): String = when {
    status.connected -> tr("Connected")
    status.recovering -> tr("Reconnecting…")
    else -> tr("Disconnected")
}

/** Shared simple empty-state placeholder used by other screens. */
@Composable
fun EmptyState(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text = text, color = ConduitColors.TextSecondary)
    }
}

/**
 * In-chat Model & Reasoning Effort picker bottom sheet: loads available providers & models
 * from the gateway, highlights the active model with [Icons.Rounded.Check], supports searching
 * or entering a custom model ID, and switches the active chat/profile model immediately.
 * Pinned and recent models lead the list, and provider groups fold; both are kept per [dashboardId].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatModelPickerSheet(
    viewModel: ChatViewModel,
    dashboardId: String?,
    onDismiss: () -> Unit,
) {
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    val view = LocalView.current
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.loadModelCatalog(force = true)
    }

    val trimmedQuery = query.trim()
    val filteredProviders = remember(modelState.providers, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            modelState.providers.filter { it.models.isNotEmpty() }
        } else {
            modelState.providers.mapNotNull { provider ->
                val models = modelSearchMatches(trimmedQuery, listOf(provider)).map { it.model }
                if (models.isEmpty()) null else provider.copy(models = models)
            }
        }
    }
    val hasExactListedMatch = remember(modelState.providers, trimmedQuery) {
        trimmedQuery.isNotEmpty() && modelState.providers.any { provider ->
            provider.models.any { it.id.equals(trimmedQuery, ignoreCase = true) }
        }
    }
    val context = LocalContext.current
    // Read again on every model change, so a deferred switch shows up in an open sheet.
    var savedPicks by remember(dashboardId, modelState) {
        mutableStateOf(ModelPickerPrefs.loadQuickPicks(context, dashboardId))
    }
    var foldedProviders by remember(dashboardId) {
        mutableStateOf(ModelPickerPrefs.loadCollapsedProviders(context, dashboardId))
    }
    fun isActive(row: ModelSearchMatch) = row.model.id.equals(modelState.model.trim(), ignoreCase = true) &&
        (modelState.provider.isBlank() || row.provider.matches(modelState.provider))
    val pinnedRows = remember(savedPicks, modelState) { savedPicks.pinned.rowsIn(modelState.providers) }
    fun isPinned(row: ModelSearchMatch) =
        pinnedRows.any { it.provider.name == row.provider.name && it.model.id == row.model.id }
    val recentRows = remember(savedPicks, modelState) {
        if (modelState.providers.sumOf { it.models.size } <= RECENT_MODELS_MIN_CATALOG) {
            emptyList()
        } else {
            savedPicks.recent.rowsIn(modelState.providers)
                .filterNot { isActive(it) || isPinned(it) }
                .take(ModelQuickPicks.RECENT_SHOWN)
        }
    }
    val modelCard = @Composable { rows: List<ModelSearchMatch>, namesProvider: Boolean ->
        ChatModelCard(
            rows = rows,
            namesProvider = namesProvider,
            enabled = !modelState.saving,
            isActive = ::isActive,
            isPinned = ::isPinned,
            onPick = { row ->
                Haptics.tap(view)
                viewModel.selectModel(
                    provider = row.provider.name,
                    model = row.model.id,
                    reasoning = modelState.reasoning,
                    onSuccess = onDismiss,
                )
            },
            onTogglePin = { row ->
                Haptics.tap(view)
                savedPicks = ModelPickerPrefs.loadQuickPicks(context, dashboardId)
                    .togglePin(row.provider, row.model.id, modelState.providers)
                    .also { ModelPickerPrefs.saveQuickPicks(context, dashboardId, it) }
            },
        )
    }
    val activeShort = remember(modelState.model) {
        modelState.model.substringAfterLast('/').trim().takeIf { it.isNotEmpty() }
    }
    val activeReasoningLevel = remember(modelState.reasoning) {
        ReasoningLevel.fromWord(modelState.reasoning)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConduitColors.Background,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .navigationBarsPadding(),
        ) {
            ConduitSheetHeader(
                title = tr("Model"),
                subtitle = activeShort,
                onDismiss = onDismiss,
            )

            // Search or enter a custom model ID
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
            ) {
                ConduitGlassControl(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = ConduitRadius.ControlCapsule,
                ) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = tr("Search models or enter ID"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = ConduitColors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = ConduitColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = { query = "" }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = tr("Clear search"),
                                        tint = ConduitColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = ConduitColors.Accent,
                            focusedTextColor = ConduitColors.TextPrimary,
                            unfocusedTextColor = ConduitColors.TextPrimary,
                        ),
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(
                    start = ConduitSpacing.ScreenHorizontal,
                    end = ConduitSpacing.ScreenHorizontal,
                    top = 4.dp,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Reasoning effort selector
                item(key = "reasoning-effort") {
                    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Psychology,
                                    contentDescription = null,
                                    tint = ConduitColors.Scheduled,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = tr("Reasoning effort"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ConduitColors.TextSecondary,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReasoningLevel.entries.forEach { level ->
                                    val isSelected = activeReasoningLevel == level
                                    val pillShape = RoundedCornerShape(50)
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 32.dp)
                                            .clip(pillShape)
                                            .background(
                                                if (isSelected) {
                                                    ConduitColors.Accent.copy(alpha = 0.16f)
                                                } else {
                                                    ConduitColors.overlay(0.05f)
                                                },
                                                pillShape,
                                            )
                                            .border(
                                                width = if (isSelected) 1.dp else 0.5.dp,
                                                color = if (isSelected) ConduitColors.Accent else ConduitColors.CardStroke,
                                                shape = pillShape,
                                            )
                                            .clickable(
                                                enabled = !modelState.saving,
                                                role = SemanticsRole.RadioButton,
                                            ) {
                                                Haptics.tap(view)
                                                viewModel.selectReasoning(level.word)
                                            }
                                            .semantics { selected = isSelected }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = level.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Deferred switch banner when a reply is still running
                modelState.deferredNote?.takeIf { it.isNotBlank() }?.let { note ->
                    item(key = "model-deferred-note") {
                        SettingsNoticeBanner(message = note)
                    }
                }

                // Error banner (non-blocking when providers are cached, retry CTA when empty)
                modelState.error?.takeIf { it.isNotBlank() }?.let { err ->
                    item(key = "model-error") {
                        ConduitGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 16.dp,
                            tint = ConduitColors.Error.copy(alpha = 0.12f),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = ConduitColors.Error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ConduitColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (modelState.providers.isEmpty()) {
                                    ConduitAccentButton(
                                        label = tr("Try Again"),
                                        style = AccentButtonStyle.TONAL,
                                        onClick = { viewModel.loadModelCatalog(force = true) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Custom model ID row when user types a model ID not already listed
                if (trimmedQuery.isNotEmpty() && !hasExactListedMatch) {
                    item(key = "custom-model-$trimmedQuery") {
                        ConduitSettingsCard(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !modelState.saving,
                            onClick = {
                                Haptics.tap(view)
                                val customProvider = modelState.provider.ifBlank {
                                    modelState.providers.firstOrNull { it.isCurrent }?.name
                                        ?: modelState.providers.firstOrNull()?.name.orEmpty()
                                }
                                viewModel.selectModel(
                                    provider = customProvider,
                                    model = trimmedQuery,
                                    reasoning = modelState.reasoning,
                                    onSuccess = onDismiss,
                                )
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = ConduitColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = trf("Use \"%s\"", trimmedQuery),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ConduitColors.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                SettingsStatusPill(label = tr("Custom"), color = ConduitColors.Accent)
                            }
                        }
                    }
                }

                if (trimmedQuery.isEmpty()) {
                    listOf(tr("Pinned") to pinnedRows, tr("Recent") to recentRows).forEachIndexed { index, (title, rows) ->
                        if (rows.isEmpty()) return@forEachIndexed
                        item(key = "quick-picks-$index") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ConduitSectionHeader(title = title, count = rows.size, horizontalPadding = 4.dp)
                                modelCard(rows, true)
                            }
                        }
                    }
                }

                // Loading indicator while first catalog load is in flight
                if (modelState.loading && modelState.providers.isEmpty()) {
                    item(key = "models-loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = ConduitColors.Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                } else if (filteredProviders.isEmpty() && modelState.error == null) {
                    item(key = "models-empty") {
                        Text(
                            text = if (trimmedQuery.isNotEmpty()) {
                                tr("No matching models found.")
                            } else {
                                tr("No models available.")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                        )
                    }
                } else {
                    val foldable = trimmedQuery.isEmpty() && filteredProviders.size > 1
                    items(items = filteredProviders, key = { it.name }) { provider ->
                        val slug = ProviderInfo.normalized(provider.name)
                        // Unlike iOS, groups start open and remember being folded (#440).
                        val folded = foldable && slug in foldedProviders
                        val rows = provider.models.map { ModelSearchMatch(provider, it) }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ConduitSectionHeader(
                                title = provider.title,
                                modifier = if (foldable) {
                                    Modifier
                                        .heightIn(min = 48.dp)
                                        .semantics { stateDescription = if (folded) tr("Collapsed") else tr("Expanded") }
                                } else {
                                    Modifier
                                },
                                count = provider.models.size,
                                collapsed = folded.takeIf { foldable },
                                onToggleCollapse = if (foldable) {
                                    {
                                        Haptics.tap(view)
                                        val saved = ModelPickerPrefs.loadCollapsedProviders(context, dashboardId)
                                        foldedProviders = if (folded) saved - slug else saved + slug
                                        ModelPickerPrefs.saveCollapsedProviders(context, dashboardId, foldedProviders)
                                    }
                                } else {
                                    null
                                },
                                horizontalPadding = 4.dp,
                                trailing = if (folded && rows.any(::isActive)) {
                                    { ActiveModelCheck() }
                                } else {
                                    null
                                },
                            )
                            if (!folded) modelCard(rows, false)
                        }
                    }
                }
            }
        }
    }
}

/** Recent models only help once the whole catalog is longer than this. */
private const val RECENT_MODELS_MIN_CATALOG = 8

@Composable
private fun ActiveModelCheck() {
    Icon(
        imageVector = Icons.Rounded.Check,
        contentDescription = tr("Active model"),
        tint = ConduitColors.Accent,
        modifier = Modifier.size(20.dp),
    )
}

/** A card of model rows: tapping a row switches to its model, and the pin at its end only pins it. */
@Composable
private fun ChatModelCard(
    rows: List<ModelSearchMatch>,
    namesProvider: Boolean,
    enabled: Boolean,
    isActive: (ModelSearchMatch) -> Boolean,
    isPinned: (ModelSearchMatch) -> Boolean,
    onPick: (ModelSearchMatch) -> Unit,
    onTogglePin: (ModelSearchMatch) -> Unit,
) {
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            rows.forEachIndexed { index, row ->
                if (index > 0) {
                    ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                }
                val active = isActive(row)
                val pinned = isPinned(row)
                val primaryLabel = row.model.label?.trim()?.takeIf { it.isNotEmpty() } ?: row.model.id
                val id = row.model.id.takeIf { it != primaryLabel }
                val secondaryLabel = if (namesProvider) listOfNotNull(row.provider.title, id).joinToString(" · ") else id

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(enabled = enabled, role = SemanticsRole.RadioButton) { onPick(row) }
                            .semantics { selected = active }
                            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = primaryLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) ConduitColors.Accent else ConduitColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (secondaryLabel != null) {
                                Text(
                                    text = secondaryLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ConduitColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (row.model.reasoningCapable) {
                            Icon(
                                imageVector = Icons.Rounded.Psychology,
                                contentDescription = tr("Supports reasoning"),
                                tint = ConduitColors.TextTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        if (active) ActiveModelCheck()
                    }
                    IconButton(onClick = { onTogglePin(row) }, modifier = Modifier.size(48.dp)) {
                        val name = "${row.model.id}, ${row.provider.title}"
                        Icon(
                            imageVector = if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            contentDescription = if (pinned) trf("Unpin %s", name) else trf("Pin %s", name),
                            tint = if (pinned) ConduitColors.Accent else ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Collapsible Tasks/Plan dock pinned above the composer on a workstream's own chat when
 * `activeWorkstream.checklistPlan` has checklist items (matches iOS `planDock`).
 */
@Composable
private fun WorkstreamPlanDock(
    plan: BotWorkPlan,
    workRef: String,
    initiallyExpanded: Boolean,
    modifier: Modifier = Modifier,
) {
    if (plan.items.isEmpty()) return
    val view = LocalView.current
    var expanded by rememberSaveable(workRef) { mutableStateOf(initiallyExpanded) }
    val doneCount = remember(plan.items) {
        plan.items.count { it.status == BotWorkPlanItem.Status.COMPLETED }
    }
    val activeStep = remember(plan.items) {
        plan.items.firstOrNull { it.status == BotWorkPlanItem.Status.IN_PROGRESS }?.content
    }

    ConduitGlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = SemanticsRole.Button) {
                        Haptics.tap(view)
                        expanded = !expanded
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.TaskAlt,
                    contentDescription = null,
                    tint = ConduitColors.Accent,
                    modifier = Modifier.size(16.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${tr("Tasks")} · ${trf("%s of %s", doneCount, plan.items.size)}",
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary,
                        maxLines = 1,
                    )
                    if (!expanded && !activeStep.isNullOrBlank()) {
                        Text(
                            text = activeStep,
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) tr("Show less") else tr("Show more"),
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(visible = expanded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                ) {
                    WorkstreamChecklistCard(plan = plan)
                }
            }
        }
    }
}

/**
 * Compress Now's in-flight line over the composer (iOS `compressingNotice`,
 * ComposerBar.swift:1567-1580): a manual compression is an LLM call that can
 * take a minute, and Hermes sends no progress, so a spinner and a label.
 */
@Composable
private fun CompressingNotice() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = ConduitColors.TextSecondary,
        )
        Spacer(Modifier.width(8.dp))
        Text(text = tr("Compressing…"), color = ConduitColors.TextSecondary, fontSize = 13.sp)
    }
}
