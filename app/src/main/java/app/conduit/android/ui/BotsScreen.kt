package app.conduit.android.ui

import android.content.Context
import android.graphics.Matrix
import android.graphics.SweepGradient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.conduit.android.ConduitApp
import app.conduit.android.data.ArtifactItem
import app.conduit.android.data.ArtifactKind
import app.conduit.android.data.BotCategories
import app.conduit.android.data.BotCategoryOps
import app.conduit.android.data.BotCategorySection
import app.conduit.android.data.BotDrop
import app.conduit.android.data.BotLiveStatus
import app.conduit.android.data.BotPortraitStatus
import app.conduit.android.data.BotSearch
import app.conduit.android.data.BotWorkRefresh
import app.conduit.android.data.BotWorkSnapshot
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.BotWorkStoreState
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.FeedReportRow
import app.conduit.android.data.FeedSeverity
import app.conduit.android.data.FeedsStore
import app.conduit.android.data.NeedsYouItem
import app.conduit.android.data.NeedsYouKind
import app.conduit.android.data.NeedsYouStore
import app.conduit.android.data.SessionSubtitle
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.GroupMember
import app.conduit.android.proto.GroupRoom
import app.conduit.android.proto.StarterFace
import app.conduit.android.proto.StreamEvent
import app.conduit.android.ui.orbs.ConduitOrb
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitAddButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitLiveDot
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.LocalShellBottomChrome
import app.conduit.android.ui.theme.NeedsYouCountBadge
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.botFaceShape
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.ui.work.BotOverviewSheet
import app.conduit.android.ui.work.BotWorkChatChromeLogic
import app.conduit.android.ui.work.BotWorkTextRender
import app.conduit.android.ui.work.BotsHomeSectionHeader
import app.conduit.android.ui.work.BotsHomeWorkSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

private const val BOTS_LAYOUT_PREFS = "conduit_device"
private const val BOTS_LAYOUT_KEY = "conduit.botsHome.layout"
private const val ROOMS_POLL_INTERVAL_MS = 30_000L

/** Hosted Group Chats state shown inline below bots on Bots Home (iOS `BotRosterView.homeGroupSection`). */
private data class BotsHomeRoomsState(
    val rooms: List<GroupRoom> = emptyList(),
    val talkingRoomIds: Set<String> = emptySet(),
    val pendingApprovals: Map<String, Int> = emptyMap(),
    val supported: Boolean? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * Bots Home (iOS `V2BotsView` + `V2BotsHome` + `BotsHomeList` + `BotRosterView` 1:1):
 * - Header with "Bots" title, Grid / List segmented glass toggle, Search button, "+" New Bot button,
 *   and Pulse + Artifacts compact shortcut pills (replaced inline by the search bar while searching).
 * - Adaptive Solo / Pair / 4-column Grid / List roster with Pinned band, collapsible category sections,
 *   animated status rings honoring `AppearanceSettings.faceStyle`, cutout corner badges, overlapping
 *   8-level status pills, hidden bots disclosure, drag-to-reorder/file, and anchored long-press menus.
 * - Inline **Group Chats** section directly **below the bots** (`BotRoomGrid` in Grid mode,
 *   `GroupRoomListRow` in List mode, `BotsHomeRoomHintCard` when empty) with overlapping member avatars,
 *   live "Talking now" indicator, linked/approval badges, "+ New", and "See all".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotsScreen(
    viewModel: BotsViewModel,
    /** A bot's chat opens: its stored id, in the bot's own profile. */
    onOpenChat: (String, String?) -> Unit,
    /** Opens Group Chats (iOS Bots Home's Group Chats section below the bots). */
    onOpenGroups: (() -> Unit)? = null,
    /** Opens New Bot (iOS Bots Home's "+"). */
    onNewBot: (() -> Unit)? = null,
    /** Opens Edit Bot for a bot (its menu's Edit). */
    onEditBot: ((BotProfile) -> Unit)? = null,
    /** Opens Reorder Bots. */
    onReorder: (() -> Unit)? = null,
    /** Opens a bot's entries in the bot directory (its Holds). */
    onDirectory: ((BotProfile) -> Unit)? = null,
    onScreen: ((BotProfile) -> Unit)? = null,
    /** Optional Pulse shortcut callback (wired when shell provides it). */
    onOpenPulse: (() -> Unit)? = null,
    /** Optional Artifacts shortcut callback (wired when shell provides it). */
    onOpenArtifacts: (() -> Unit)? = null,
    /** Optional Inbox shortcut callback (non-null only when the server supports Inbox). */
    onOpenInbox: (() -> Unit)? = null,
    /** Unseen Pulse badge count for the Pulse shortcut pill dot. */
    pulseUnseenCount: Int = 0,
    /** Unread scheduled-job Inbox count for the Inbox shortcut pill dot. */
    inboxUnreadCount: Int = 0,
    /** Optional callback to open a specific group room directly by roomId; falls back to [onOpenGroups]. */
    onOpenRoom: ((String) -> Unit)? = null,
    /** Optional connection for loading hosted group rooms inline; defaults to app connection. */
    connection: ConduitConnection? = null,
    /** App-scoped workstream store shared with Bot Chat and Work panels; defaults to [ConduitApp.botWorkStore]. */
    botWorkStore: BotWorkStore? = null,
    /** App-scoped waiting-list store; defaults to [ConduitApp.needsYouStore]. */
    needsYouStore: NeedsYouStore? = null,
    /** Whether the connected plugin reports `bot-workstreams` capability. */
    servesBotWorkstreams: Boolean = true,
    /** Opens a workstream's session directly from `BotOverviewSheet` / `BotWorkPanel`. */
    onOpenWorkstreamSession: (sessionId: String, profile: String) -> Unit = { _, _ -> },
    /** Opens a waiting regular chat directly when tapping a portrait's Needs You pill. */
    onOpenNeedsYouChat: (sessionId: String, profile: String) -> Unit = { _, _ -> },
    /** Opens a bot's live screen from `BotOverviewSheet`. */
    onOpenBotScreen: (profile: String) -> Unit = {},
    /** Opens a hosted group room from `BotOverviewSheet` / `BotWorkPanel`. */
    onOpenGroupRoom: (roomId: String) -> Unit = {},
    /** Opens the Artifacts screen for a bot from `BotOverviewSheet`. */
    onOpenBotArtifacts: (profile: String) -> Unit = {},
    /** What the Chats tab lists: a lone bot's page offers a few of its chats to pick up again. */
    chats: SessionsUiState? = null,
    /** Opens the Chats tab. */
    onShowAllChats: () -> Unit = {},
    /** Reads [chats] again on a pull to refresh. */
    onRefreshChats: () -> Unit = {},
    /** Opens the chat, room or workstream that waits on the user. */
    onOpenWait: (NeedsYouItem) -> Unit = {},
    /** Opens the list of everything a lone bot waits on the user for. */
    onOpenWaiting: (profile: String) -> Unit = {},
    /** The Inbox feeds: a lone bot's page shows its newest unread critical report. */
    feeds: FeedsStore? = null,
    onOpenReport: (dashboard: String?, FeedReportRow) -> Unit = { _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val largeFontScale = LocalDensity.current.fontScale >= 1.35f

    val app = context.applicationContext as? ConduitApp
    val effectiveConnection = remember(connection, app) {
        connection ?: app?.conduitConnection
    }
    val effectiveWorkStore = remember(botWorkStore, app) {
        botWorkStore ?: app?.botWorkStore
    }
    val effectiveNeedsYouStore = remember(needsYouStore, app) {
        needsYouStore ?: app?.needsYouStore
    }
    val fallbackSocketFlow = remember { MutableStateFlow<SocketState?>(null) }
    val socketState by (effectiveConnection?.state ?: fallbackSocketFlow).collectAsStateWithLifecycle()
    val fallbackWorkFlow = remember { MutableStateFlow(BotWorkStoreState()) }
    val workStoreState by (effectiveWorkStore?.state ?: fallbackWorkFlow).collectAsStateWithLifecycle()
    val dashboardKey = remember(effectiveConnection, socketState) {
        effectiveConnection?.savedCredentials()?.baseUrl?.trim()?.trimEnd('/')?.lowercase()
    }

    // Read workstreams/live statuses once on tab show, connect, roster load, or capability change
    // (iOS `V2BotsHome.swift:1549`, `BotRosterView.swift:2868` — never polled on Bots Home).
    LaunchedEffect(state.roster, socketState, servesBotWorkstreams) {
        if (socketState == SocketState.Open && state.roster.isNotEmpty()) {
            viewModel.refreshStatuses()
        }
    }

    // The screen opens an Ask's chat, not the lookup: a rotation meanwhile replaces the navigation it would have used.
    LaunchedEffect(state.asked) { viewModel.takeAsked()?.let { onOpenChat(it.stored, it.profile) } }
    DisposableEffect(viewModel) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) viewModel.cancelAsk() }
    }

    // Hosted Group Rooms state (loaded via WS JSON-RPC without hammering HTTP endpoints).
    var roomsState by remember { mutableStateOf(BotsHomeRoomsState()) }
    var roomsRefreshNonce by remember { mutableIntStateOf(0) }
    var isRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(effectiveConnection) {
        effectiveConnection?.reconnected?.collect {
            roomsRefreshNonce += 1
        }
    }

    LaunchedEffect(effectiveConnection, socketState, roomsRefreshNonce) {
        val conn = effectiveConnection ?: run {
            isRefreshing = false
            return@LaunchedEffect
        }
        if (socketState != SocketState.Open) {
            isRefreshing = false
            return@LaunchedEffect
        }
        val api = conn.groupsApi() ?: run {
            roomsState = roomsState.copy(supported = false, loading = false, error = null)
            isRefreshing = false
            return@LaunchedEffect
        }

        var talkingTracker = BotLiveStatus.Talking(roomsState.talkingRoomIds, emptyMap())
        var firstPass = true
        while (true) {
            try {
                if (firstPass) {
                    if (roomsState.supported == null || roomsRefreshNonce > 0) {
                        if (roomsState.rooms.isEmpty()) {
                            roomsState = roomsState.copy(loading = true, error = null)
                        }
                        val caps = api.capabilities()
                        if (caps == null || !caps.foundationSupported) {
                            roomsState = BotsHomeRoomsState(supported = false, loading = false)
                            isRefreshing = false
                            return@LaunchedEffect
                        }
                    }
                }

                val listed = api.list()
                    .filterNot { it.isDisbanded }
                    .sortedByDescending { it.updatedAt }

                roomsState = roomsState.copy(
                    rooms = listed,
                    supported = true,
                    loading = false,
                    error = null,
                )
                isRefreshing = false

                // Read live talking + pending approval counts for up to 8 most recently active rooms.
                if (listed.isNotEmpty()) {
                    val talkingIds = HashSet<String>()
                    val misses = HashMap<String, Int>()
                    val approvals = HashMap<String, Int>()
                    for (room in listed.take(BotLiveStatus.ROOMS_READ)) {
                        try {
                            val (_, driver) = api.state(room.roomId)
                            if (driver?.working == true) talkingIds += room.roomId
                            val pendingCount = driver?.pendingApprovals?.size ?: 0
                            if (pendingCount > 0) approvals[room.roomId] = pendingCount
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            val missed = (talkingTracker.misses[room.roomId] ?: 0) + 1
                            misses[room.roomId] = missed
                            if (room.roomId in talkingTracker.ids && missed < BotLiveStatus.ROOM_MISSES_KEPT) {
                                talkingIds += room.roomId
                            }
                        }
                    }
                    talkingTracker = BotLiveStatus.Talking(talkingIds, misses)
                    roomsState = roomsState.copy(
                        talkingRoomIds = talkingIds,
                        pendingApprovals = approvals,
                    )
                } else {
                    talkingTracker = BotLiveStatus.Talking(emptySet(), emptyMap())
                    roomsState = roomsState.copy(
                        talkingRoomIds = emptySet(),
                        pendingApprovals = emptyMap(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RpcSocketClosedException) {
                isRefreshing = false
                // The socket died mid-read: no banner with the raw
                // "socket is not open". Keep loading; this effect is keyed
                // on the socket state, so the reopen lists the rooms again.
                if (roomsState.rooms.isEmpty()) {
                    roomsState = roomsState.copy(loading = true, error = null)
                }
            } catch (e: Exception) {
                isRefreshing = false
                // Only surface a rooms error when we have no cached rooms to display.
                if (roomsState.rooms.isEmpty()) {
                    roomsState = roomsState.copy(
                        loading = false,
                        error = tr("Couldn't load your group chats."),
                    )
                }
            }
            firstPass = false
            delay(ROOMS_POLL_INTERVAL_MS)
        }
    }

    // Persist Grid / List choice on this device (iOS `BotsHomeLayoutChoice.storageKey`).
    val initialLayout = remember(context) {
        val stored = try {
            context.applicationContext
                .getSharedPreferences(BOTS_LAYOUT_PREFS, Context.MODE_PRIVATE)
                .getString(BOTS_LAYOUT_KEY, null)
        } catch (_: Exception) {
            null
        }
        BotsLayout.entries.firstOrNull { it.name == stored } ?: BotsLayout.Grid
    }
    var layout by rememberSaveable { mutableStateOf(initialLayout) }
    // A lone bot's last reply comes from its chat's history: read now, when that chat may have moved on, and as
    // turns end. Conflated, so a slow read never holds up the app's other listeners.
    val replyBot = state.visible.singleOrNull().takeIf { layout != BotsLayout.List }
    LaunchedEffect(replyBot?.name, replyBot?.canonicalSession, state.statuses[replyBot?.name], socketState) {
        if (replyBot == null || socketState != SocketState.Open) return@LaunchedEffect
        (effectiveConnection?.events ?: emptyFlow())
            .filter { it is StreamEvent.MessageComplete }
            .map { }
            .onStart { emit(Unit) }
            .conflate()
            .collect { viewModel.refreshLastReply(replyBot) }
    }
    // Its row names what waits, so that is read again on coming back to the app and as its chats ask or finish.
    val returns = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(replyBot?.name, socketState, returns) {
        if (replyBot == null || socketState != SocketState.Open) return@LaunchedEffect
        var away = false
        returns.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (away) viewModel.refreshStatuses()
            away = true
            effectiveConnection?.events
                ?.filter { it is StreamEvent.ApprovalRequest || it is StreamEvent.ClarifyRequest || it is StreamEvent.MessageComplete }
                ?.collect { viewModel.refreshStatuses() }
        }
    }
    val refreshScope = rememberCoroutineScope()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var showHiddenBots by rememberSaveable { mutableStateOf(false) }
    var deleteFor by remember { mutableStateOf<BotProfile?>(null) }
    var renamingCategory by remember { mutableStateOf<String?>(null) }
    var deletingCategory by remember { mutableStateOf<String?>(null) }
    var categoryFor by remember { mutableStateOf<BotProfile?>(null) }
    var overviewBot by remember { mutableStateOf<BotProfile?>(null) }
    val drag = remember { BotDragState() }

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

    // Poll workstreams only while BotOverviewSheet is open, foregrounded, and work policy is on
    // (iOS `BotWorkPanel` busy/idle cadence).
    LaunchedEffect(
        overviewBot?.name,
        socketState,
        servesBotWorkstreams,
        effectiveWorkStore,
        isLifecycleResumed,
    ) {
        val target = overviewBot ?: return@LaunchedEffect
        val store = effectiveWorkStore ?: return@LaunchedEffect
        if (!servesBotWorkstreams || socketState != SocketState.Open || !isLifecycleResumed) {
            return@LaunchedEffect
        }
        while (true) {
            store.refresh(target.name)
            val snap = store.snapshot(target.name)
            if (snap?.isOn == false) return@LaunchedEffect
            delay(BotWorkRefresh.intervalMs(snap))
        }
    }

    val openBot: (BotProfile) -> Unit = { bot -> viewModel.openChat(bot, onOpenChat) }
    val handleStatusTap: (BotProfile, BotPortraitStatus) -> Unit = { bot, status ->
        Haptics.tap(view)
        val wait = viewModel.chatWaitForPillTap(
            profile = bot.name,
            status = status,
            servesBotWorkstreams = servesBotWorkstreams,
        )
        val waitSessionId = wait?.sessionIds?.firstOrNull { it.isNotBlank() }
        if (wait != null && waitSessionId != null) {
            onOpenNeedsYouChat(waitSessionId, wait.profile)
        } else if (effectiveWorkStore != null) {
            overviewBot = bot
        } else {
            openBot(bot)
        }
    }
    val workUi = BotsHomeWorkUi(
        workStore = effectiveWorkStore,
        snapshots = workStoreState.snapshots,
        servesBotWorkstreams = servesBotWorkstreams,
        dashboardKey = dashboardKey,
        isOverviewOpen = overviewBot != null,
        onOpenOverview = { bot ->
            if (effectiveWorkStore != null) {
                overviewBot = bot
            } else {
                openBot(bot)
            }
        },
        onStatusTap = handleStatusTap,
    )
    val handleOpenRoom: (GroupRoom) -> Unit = { room ->
        Haptics.tap(view)
        if (onOpenRoom != null) {
            onOpenRoom(room.roomId)
        } else {
            onOpenGroups?.invoke()
        }
    }
    val triggerRefresh: () -> Unit = {
        isRefreshing = true
        viewModel.reload()
        viewModel.refreshStatuses()
        if (state.visible.size == 1) {
            onRefreshChats()
            refreshScope.launch { feeds?.refresh() }
        }
        roomsRefreshNonce += 1
    }

    val actions = BotMenuActions(
        onOpenMenu = {},
        onToggleFold = viewModel::toggleFold,
        onRenameCategory = { renamingCategory = it },
        onMoveCategory = viewModel::moveCategory,
        onDeleteCategory = { deletingCategory = it },
        drag = drag,
        onDrop = { moved, key -> dropPortrait(viewModel, state, moved, key) },
    )
    val botMenuCallbacks = BotContextMenuCallbacks(
        canEdit = onEditBot != null,
        canReorder = onReorder != null && state.visible.size > 1,
        canDelete = { bot -> viewModel.canDelete(bot) },
        canShowWork = { bot ->
            if (effectiveWorkStore == null || !servesBotWorkstreams) {
                false
            } else {
                val snap = workStoreState.snapshot(bot.name)
                snap == null || snap.isOn || snap.items.isNotEmpty() || snap.resolvedCount > 0
            }
        },
        onOpenChat = openBot,
        onOpenWork = { bot -> overviewBot = bot },
        onEdit = { bot -> onEditBot?.invoke(bot) },
        onTogglePin = { bot -> viewModel.setPinned(bot, !bot.isPinned) },
        onCategory = { bot -> categoryFor = bot },
        onScreen = onScreen,
        onDirectory = onDirectory,
        onReorder = { onReorder?.invoke() },
        onDuplicate = { bot -> viewModel.duplicate(bot) },
        onToggleHidden = { bot -> viewModel.setHidden(bot, !bot.isHiddenByMeta) },
        onDelete = { bot -> deleteFor = bot },
    )

    val hiddenBots = remember(state.roster) {
        BotProfile.displayOrder(state.roster.filter { it.isHiddenByMeta })
    }
    val isSearching = searchOpen || state.query.isNotBlank()
    val matchingHiddenBots = remember(hiddenBots, state.query) {
        if (state.query.isBlank()) hiddenBots else hiddenBots.filter { BotSearch.matches(it, state.query) }
    }

    // Merge talking status from both direct room polls and bot workstream status pills.
    val talkingRoomNamesFromStatuses = remember(state.statuses) {
        state.statuses.values
            .filterIsInstance<BotPortraitStatus.InRooms>()
            .flatMap { it.rooms }
            .map { it.lowercase() }
            .toSet()
    }
    val effectiveTalkingRoomIds = remember(roomsState.rooms, roomsState.talkingRoomIds, talkingRoomNamesFromStatuses) {
        buildSet {
            addAll(roomsState.talkingRoomIds)
            roomsState.rooms.forEach { room ->
                if (room.name.lowercase() in talkingRoomNamesFromStatuses) add(room.roomId)
            }
        }
    }

    val botsByLowerName = remember(state.roster) {
        state.roster.associateBy { it.name.lowercase() }
    }

    // Group Chats visibility matches iOS `BotRosterView.showsHomeGroupSection`:
    // shown when rooms exist, a rooms error needs explaining, or gateway supports groups with >= 2 visible bots.
    val showsGroupSection = roomsState.rooms.isNotEmpty() ||
        roomsState.error != null ||
        (roomsState.supported == true && state.visible.size >= 2 && onOpenGroups != null)

    val bottomChrome = LocalShellBottomChrome.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomPadding = maxOf(bottomChrome + 24.dp, navBarBottom + 24.dp, 24.dp)

    Column(modifier = Modifier.fillMaxSize()) {
        BotsHomeHeader(
            botCount = state.visible.size + hiddenBots.size,
            layout = layout,
            onSelectLayout = { chosen ->
                if (layout != chosen) {
                    Haptics.tap(view)
                    layout = chosen
                    try {
                        context.applicationContext
                            .getSharedPreferences(BOTS_LAYOUT_PREFS, Context.MODE_PRIVATE)
                            .edit {
                                putString(BOTS_LAYOUT_KEY, chosen.name)
                            }
                    } catch (_: Exception) {
                        // Ignore preference persistence errors in restricted test environments.
                    }
                }
            },
            showSearchToggle = state.offersSearch,
            searchActive = searchOpen || state.query.isNotEmpty(),
            query = state.query,
            onQueryChange = viewModel::setQuery,
            onOpenSearch = {
                Haptics.tap(view)
                searchOpen = true
            },
            onCancelSearch = {
                viewModel.setQuery("")
                searchOpen = false
            },
            pulseUnseenCount = pulseUnseenCount,
            inboxUnreadCount = inboxUnreadCount,
            onNewBot = onNewBot,
            onOpenPulse = onOpenPulse,
            onOpenArtifacts = onOpenArtifacts,
            onOpenInbox = onOpenInbox,
        )

        state.notice?.let { message ->
            SettingsNoticeBanner(
                message = tr(message),
                isPositive = true,
                modifier = Modifier
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp)
                    .clickable { viewModel.clearNotice() },
            )
        }
        state.error?.let { message ->
            SettingsNoticeBanner(
                message = tr(message),
                isError = true,
                modifier = Modifier
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp)
                    .clickable { viewModel.clearError() },
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val hasAnyContent = state.visible.isNotEmpty() ||
                hiddenBots.isNotEmpty() ||
                roomsState.rooms.isNotEmpty() ||
                roomsState.error != null

            when {
                state.loading && !hasAnyContent -> {
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 28.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = ConduitColors.Accent,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = tr("Loading bots…"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                }

                state.unsupported && roomsState.rooms.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ConduitEmptyState(
                            icon = Icons.Rounded.SmartToy,
                            title = tr("Bot Mode unavailable"),
                            description = tr("This Hermes has no Bot Mode yet."),
                        )
                    }
                }

                state.loadFailed && !hasAnyContent -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ConduitEmptyState(
                            icon = Icons.Rounded.ErrorOutline,
                            title = tr("Couldn't load your bots."),
                            description = tr("Check your connection and try again."),
                            actionLabel = tr("Try again"),
                            actionIcon = Icons.Rounded.Refresh,
                            onAction = triggerRefresh,
                        )
                    }
                }

                !hasAnyContent -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ConduitEmptyState(
                            icon = Icons.Rounded.SmartToy,
                            title = tr("No bots yet"),
                            description = tr("Create your first bot with its own personality, memory, and tools."),
                            actionLabel = if (onNewBot != null) tr("Create Bot") else tr("Refresh"),
                            actionIcon = if (onNewBot != null) Icons.Rounded.Add else Icons.Rounded.Refresh,
                            onAction = onNewBot ?: triggerRefresh,
                        )
                    }
                }

                else -> {
                    PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = triggerRefresh,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val groupSectionData = BotsHomeGroupSectionData(
                            visible = showsGroupSection,
                            rooms = roomsState.rooms,
                            talkingRoomIds = effectiveTalkingRoomIds,
                            pendingApprovals = roomsState.pendingApprovals,
                            error = roomsState.error,
                            showHint = !isSearching &&
                                roomsState.rooms.isEmpty() &&
                                roomsState.error == null &&
                                roomsState.supported == true &&
                                state.visible.size >= 2,
                            hintBots = state.visible.take(2),
                            botsByLowerName = botsByLowerName,
                            botPictures = state.pictures,
                            onOpenRoom = handleOpenRoom,
                            onOpenGroups = onOpenGroups,
                            onRetryRooms = { roomsRefreshNonce += 1 },
                        )

                        if (layout == BotsLayout.List) {
                            BotsList(
                                state = state,
                                isSearching = isSearching,
                                hiddenBots = hiddenBots,
                                matchingHiddenBots = matchingHiddenBots,
                                showHiddenBots = showHiddenBots,
                                onToggleHidden = { showHiddenBots = !showHiddenBots },
                                motionAllowed = !reduceMotion,
                                onOpen = openBot,
                                actions = actions,
                                menuCallbacks = botMenuCallbacks,
                                workUi = workUi,
                                groupSection = groupSectionData,
                                bottomPadding = bottomPadding,
                            )
                        } else {
                            val hasCategories = state.sections != null
                            val hasPinnedBand = !isSearching &&
                                state.shown.any { it.isPinned } &&
                                state.shown.any { !it.isPinned }
                            val adaptiveMode = when {
                                // Matches iOS `BotsHomeLayout.of`: 1 bot stays Solo even at large font scale;
                                // 2 bots fall back to Grid at large font scale so two faces never crowd.
                                !isSearching && !hasCategories && !hasPinnedBand && state.shown.size == 1 ->
                                    BotsAdaptiveLayout.Solo
                                !isSearching && !hasCategories && !hasPinnedBand && !largeFontScale && state.shown.size == 2 ->
                                    BotsAdaptiveLayout.Pair
                                else -> BotsAdaptiveLayout.forGridCount(state.shown.size, largeFontScale)
                            }

                            // Chats lists one profile at a time, so its rows may be another bot's.
                            val soloBot = state.shown.singleOrNull()?.name
                            val soloChats: (@Composable () -> Unit)? = chats
                                ?.takeIf { list -> list.homeChats.firstOrNull()?.let { it.profile ?: list.currentProfile } == soloBot }
                                ?.let { { SoloBotChatsSection(it, onOpenChat, onShowAllChats) } }

                            val soloAlerts = if (adaptiveMode == BotsAdaptiveLayout.Solo) {
                                listOfNotNull(
                                    soloWaits(
                                        bot = state.shown.first(),
                                        status = state.statuses[soloBot],
                                        waitingChatTitle = state.waitingChatTitles[soloBot],
                                        store = effectiveNeedsYouStore,
                                        workUi = workUi,
                                        onOpenItem = onOpenWait,
                                        onOpenAll = onOpenWaiting,
                                    ),
                                    feeds?.let { soloCriticalReport(it, state.shown.first().name, onOpenReport) },
                                )
                            } else {
                                emptyList()
                            }

                            BotsAdaptiveRoster(
                                mode = adaptiveMode,
                                soloChats = soloChats,
                                soloAlerts = soloAlerts,
                                state = state,
                                isSearching = isSearching,
                                hasPinnedBand = hasPinnedBand,
                                hiddenBots = hiddenBots,
                                matchingHiddenBots = matchingHiddenBots,
                                showHiddenBots = showHiddenBots,
                                onToggleHidden = { showHiddenBots = !showHiddenBots },
                                largeFontScale = largeFontScale,
                                motionAllowed = !reduceMotion,
                                onOpen = openBot,
                                askDrafts = viewModel.askDrafts,
                                onAsk = viewModel::ask,
                                actions = actions,
                                menuCallbacks = botMenuCallbacks,
                                workUi = workUi,
                                groupSection = groupSectionData,
                                bottomPadding = bottomPadding,
                            )
                        }
                    }
                }
            }
        }
    }

    renamingCategory?.let { old ->
        CategoryNameDialog(
            title = tr("Rename Category"),
            initial = old,
            confirm = tr("Rename"),
            onDismiss = { renamingCategory = null },
            onConfirm = { name ->
                renamingCategory = null
                viewModel.renameCategory(old, name)
            },
        )
    }

    deletingCategory?.let { name ->
        ConfirmationDialog(
            title = trf("Delete %s?", name),
            message = tr("Its bots go back to Other. Nothing else changes."),
            confirmLabel = tr("Delete"),
            isDestructive = true,
            onConfirm = {
                deletingCategory = null
                viewModel.deleteCategory(name)
            },
            onDismiss = { deletingCategory = null },
        )
    }

    categoryFor?.let { bot ->
        CategoryPickerDialog(
            current = bot.category?.name,
            names = viewModel.categoryNames(),
            onDismiss = { categoryFor = null },
            onPick = { name ->
                categoryFor = null
                viewModel.fileBot(bot, name)
            },
        )
    }

    deleteFor?.let { bot ->
        ConfirmationDialog(
            title = trf("Delete %s?", botDisplayName(bot)),
            message = tr("This permanently deletes the bot's Hermes profile, with its chats, memory and skills. This can't be undone."),
            confirmLabel = tr("Delete"),
            isDestructive = true,
            onConfirm = {
                deleteFor = null
                viewModel.delete(bot)
            },
            onDismiss = { deleteFor = null },
        )
    }

    overviewBot?.let { bot ->
        val store = effectiveWorkStore
        if (store != null) {
            val roomsById = remember(roomsState.rooms) { roomsState.rooms.associateBy { it.roomId } }
            BotOverviewSheet(
                workStore = store,
                profile = bot.name,
                botName = botDisplayName(bot),
                onChat = {
                    overviewBot = null
                    openBot(bot)
                },
                onDismiss = { overviewBot = null },
                onOpenWorkstream = { item ->
                    val sid = item.sessionId.trim()
                    if (sid.isNotEmpty()) {
                        overviewBot = null
                        onOpenWorkstreamSession(sid, bot.name)
                    }
                },
                showsWork = servesBotWorkstreams,
                isConnected = socketState == SocketState.Open,
                botAvatar = {
                    BotFace(
                        bot = bot,
                        size = 52.dp,
                        picture = state.pictures[bot.name],
                        moving = state.moving[bot.name],
                    )
                },
                roomNameForId = { roomId -> roomsById[roomId]?.name },
                hasGroupRoom = { roomId -> roomId in roomsById },
                onOpenGroupRoom = { roomId ->
                    overviewBot = null
                    if (onOpenRoom != null) {
                        onOpenRoom(roomId)
                    } else {
                        onOpenGroupRoom(roomId)
                    }
                },
                onOpenBotScreen = {
                    overviewBot = null
                    if (onScreen != null) {
                        onScreen(bot)
                    } else {
                        onOpenBotScreen(bot.name)
                    }
                },
                onAnswerQuestion = { question, answer ->
                    val answered = store.answerQuestion(
                        profile = bot.name,
                        questionId = question.id,
                        answer = answer,
                    )
                    if (answered) {
                        effectiveNeedsYouStore?.dropAnsweredQuestion(
                            questionId = question.id,
                            profile = bot.name,
                            dashboardId = app?.activeWorkDashboardScope(),
                        )
                    }
                },
                artifactsContent = {
                    BotOverviewArtifactsTab(
                        botName = botDisplayName(bot),
                        connection = effectiveConnection,
                        profile = bot.name,
                        isConnected = socketState == SocketState.Open,
                        onOpenArtifacts = {
                            overviewBot = null
                            onOpenBotArtifacts(bot.name)
                        },
                    )
                },
            )
        }
    }
}

/** Artifacts tab inside `BotOverviewSheet`: previews the bot's recent artifacts with a jump to full Artifacts. */
@Composable
private fun BotOverviewArtifactsTab(
    botName: String,
    connection: ConduitConnection?,
    profile: String,
    isConnected: Boolean,
    onOpenArtifacts: () -> Unit,
) {
    val api = remember(connection) { connection?.artifactsApi() }
    var loading by remember(profile, api) { mutableStateOf(api != null && isConnected) }
    var items by remember(profile, api) { mutableStateOf<List<ArtifactItem>>(emptyList()) }
    var loadFailed by remember(profile, api) { mutableStateOf(false) }

    LaunchedEffect(profile, api, isConnected) {
        if (api == null || !isConnected) {
            loading = false
            return@LaunchedEffect
        }
        loading = items.isEmpty()
        loadFailed = false
        try {
            val page = api.page(profile = profile)
            items = page.items.take(8)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            loadFailed = items.isEmpty()
        } finally {
            loading = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            loading -> {
                item(key = "artifacts_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            color = ConduitColors.Accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
            items.isEmpty() -> {
                item(key = "artifacts_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (loadFailed) {
                                tr("Artifacts couldn't load")
                            } else {
                                tr("No Artifacts Yet")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        ConduitAccentButton(
                            label = tr("Show artifacts"),
                            icon = Icons.Rounded.CollectionsBookmark,
                            style = AccentButtonStyle.TONAL,
                            onClick = onOpenArtifacts,
                        )
                    }
                }
            }
            else -> {
                item(key = "artifacts_list") {
                    ConduitSettingsCard(
                        cornerRadius = 18.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            items.forEachIndexed { index, artifact ->
                                if (index > 0) {
                                    ConduitHairlineDivider(insetStart = 50.dp, insetEnd = 0.dp)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button, onClick = onOpenArtifacts)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = when (artifact.kind) {
                                            ArtifactKind.Image, ArtifactKind.Video -> Icons.Rounded.Image
                                            ArtifactKind.Page -> Icons.Rounded.Web
                                            ArtifactKind.Link -> Icons.Rounded.Link
                                            ArtifactKind.Audio, ArtifactKind.Document, ArtifactKind.File -> Icons.Rounded.Description
                                        },
                                        contentDescription = null,
                                        tint = ConduitColors.Accent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = artifact.name.ifBlank { artifact.kind.title },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = ConduitColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val detail = artifact.sessionTitle.takeIf { it.isNotBlank() } ?: artifact.kind.title
                                        Text(
                                            text = detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = ConduitColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = ConduitColors.TextTertiary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "artifacts_open_all") {
                    ConduitAccentButton(
                        label = tr("Show All"),
                        icon = Icons.Rounded.CollectionsBookmark,
                        style = AccentButtonStyle.TONAL,
                        onClick = onOpenArtifacts,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Resolves a bot's user-configured display label (e.g. "photon") verbatim without mangling
 * custom names through localization, falling back to localized "Default" only when the primary
 * profile has no custom title or display name.
 */
private fun botDisplayName(bot: BotProfile): String {
    val label = bot.displayLabel.trim()
    if (label.isNotEmpty() && !label.equals("default", ignoreCase = true)) return label
    return if (bot.isDefault || BotMode.isDefaultProfile(bot.name)) {
        tr("Default")
    } else {
        label.ifEmpty { bot.name.replaceFirstChar { it.uppercase() } }
    }
}

/** Data bundle for the inline Group Chats section rendered below bots (Grid & List modes). */
private data class BotsHomeGroupSectionData(
    val visible: Boolean,
    val rooms: List<GroupRoom>,
    val talkingRoomIds: Set<String>,
    val pendingApprovals: Map<String, Int>,
    val error: String?,
    val showHint: Boolean,
    val hintBots: List<BotProfile>,
    val botsByLowerName: Map<String, BotProfile>,
    val botPictures: Map<String, ImageBitmap>,
    val onOpenRoom: (GroupRoom) -> Unit,
    val onOpenGroups: (() -> Unit)?,
    val onRetryRooms: () -> Unit,
)

/** What opens a bot's menu and handles category/drag actions on Bots Home. */
class BotMenuActions(
    val onOpenMenu: (BotProfile) -> Unit,
    val onToggleFold: (String) -> Unit = {},
    val onRenameCategory: (String) -> Unit = {},
    val onMoveCategory: (String, Int) -> Unit = { _, _ -> },
    val onDeleteCategory: (String) -> Unit = {},
    /** The drag in progress, and what a drop does ([app.conduit.android.data.BotDrop] key of its target). */
    val drag: BotDragState? = null,
    val onDrop: (moved: String, targetKey: String?) -> Unit = { _, _ -> },
)

/** How Bots Home draws its bots: portraits on an adaptive grid, or rows (iOS `BotsHomeLayoutChoice`). */
enum class BotsLayout(private val titleEn: String) {
    Grid("Grid"),
    List("List");

    val title: String get() = tr(titleEn)
}

/**
 * Adaptive portrait presentation mode matching iOS `BotPortraitStep` + `BotsHomePinnedBand`
 * (`Conduit/Views/V2/V2BotsHome.swift:754-780`):
 * - `<= 4` bots: 2 columns, 112dp portraits
 * - `5..12` bots: 4 columns, 64dp portraits
 * - `> 12` bots: 4 columns, 60dp portraits
 * - Large font scale: 2 columns, 72dp portraits
 */
private sealed interface BotsAdaptiveLayout {
    data object Solo : BotsAdaptiveLayout
    data object Pair : BotsAdaptiveLayout
    data class Grid(val columns: Int, val portraitDp: Int) : BotsAdaptiveLayout

    companion object {
        val PinnedBandStep = Grid(columns = 4, portraitDp = 68)
        val RestBandStep = Grid(columns = 4, portraitDp = 60)

        fun forGridCount(count: Int, largeFontScale: Boolean): Grid {
            if (largeFontScale) return Grid(columns = 2, portraitDp = 72)
            return when {
                count <= 4 -> Grid(columns = 2, portraitDp = 112)
                count <= 12 -> Grid(columns = 4, portraitDp = 64)
                else -> Grid(columns = 4, portraitDp = 60)
            }
        }
    }
}

/** Workstreams UI state and handlers threaded through Bots Home cells and Solo layout. */
private data class BotsHomeWorkUi(
    val workStore: BotWorkStore?,
    val snapshots: Map<String, BotWorkSnapshot>,
    val servesBotWorkstreams: Boolean,
    val dashboardKey: String?,
    val isOverviewOpen: Boolean,
    val onOpenOverview: (BotProfile) -> Unit,
    val onStatusTap: (BotProfile, BotPortraitStatus) -> Unit,
)

private class BotContextMenuCallbacks(
    val canEdit: Boolean,
    val canReorder: Boolean,
    val canDelete: (BotProfile) -> Boolean,
    val canShowWork: (BotProfile) -> Boolean,
    val onOpenChat: (BotProfile) -> Unit,
    val onOpenWork: (BotProfile) -> Unit,
    val onEdit: (BotProfile) -> Unit,
    val onTogglePin: (BotProfile) -> Unit,
    val onCategory: (BotProfile) -> Unit,
    val onScreen: ((BotProfile) -> Unit)?,
    val onDirectory: ((BotProfile) -> Unit)?,
    val onReorder: () -> Unit,
    val onDuplicate: (BotProfile) -> Unit,
    val onToggleHidden: (BotProfile) -> Unit,
    val onDelete: (BotProfile) -> Unit,
)

/**
 * iOS `V2BotsView` top bar (`Conduit/Views/V2/V2BotsView.swift:81-119`):
 * - Title "Bots" + Grid/List segmented toggle + circular Search button + "+" New Bot button
 * - Second row: Pulse & Artifacts compact shortcuts (or inline search bar + Cancel while searching).
 *   Group Chats live below the bots — never in the top shortcuts row.
 */
@Composable
private fun BotsHomeHeader(
    botCount: Int,
    layout: BotsLayout,
    onSelectLayout: (BotsLayout) -> Unit,
    showSearchToggle: Boolean,
    searchActive: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCancelSearch: () -> Unit,
    pulseUnseenCount: Int,
    inboxUnreadCount: Int,
    onNewBot: (() -> Unit)?,
    onOpenPulse: (() -> Unit)?,
    onOpenArtifacts: (() -> Unit)?,
    onOpenInbox: (() -> Unit)?,
) {
    val view = LocalView.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 4.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ClampedFontScale(maxFontScale = 1.35f) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("Bots"),
                    style = MaterialTheme.typography.headlineMedium,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (botCount > 0) {
                        BotsHomeLayoutToggle(
                            selected = layout,
                            onSelect = onSelectLayout,
                        )
                    }
                    if (showSearchToggle && !searchActive) {
                        ConduitGlassControl(
                            cornerRadius = 22.dp,
                            onClick = onOpenSearch,
                            modifier = Modifier
                                .size(44.dp)
                                .semantics { contentDescription = tr("Search bots") },
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = ConduitColors.TextPrimary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                    if (onNewBot != null) {
                        ConduitAddButton(
                            contentDescription = tr("New Bot"),
                            tint = ConduitColors.TextPrimary,
                            onClick = {
                                Haptics.tap(view)
                                onNewBot()
                            },
                        )
                    }
                }
            }
        }

        if (searchActive) {
            BotsHomeInlineSearchBar(
                query = query,
                onQueryChange = onQueryChange,
                onCancel = onCancelSearch,
            )
        } else if (onOpenPulse != null || onOpenArtifacts != null || onOpenInbox != null) {
            ClampedFontScale(maxFontScale = 1.35f) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onOpenPulse != null) {
                        BotsHomeShortcutPill(
                            label = tr("Pulse"),
                            icon = Icons.Rounded.AutoAwesome,
                            iconTint = ConduitColors.Accent,
                            showDot = pulseUnseenCount > 0,
                            onClick = {
                                Haptics.tap(view)
                                onOpenPulse()
                            },
                        )
                    }
                    if (onOpenArtifacts != null) {
                        BotsHomeShortcutPill(
                            label = tr("Artifacts"),
                            icon = Icons.Rounded.CollectionsBookmark,
                            iconTint = ConduitColors.TextPrimary,
                            showDot = false,
                            onClick = {
                                Haptics.tap(view)
                                onOpenArtifacts()
                            },
                        )
                    }
                    if (onOpenInbox != null) {
                        BotsHomeShortcutPill(
                            label = tr("Inbox"),
                            icon = Icons.Rounded.Inbox,
                            iconTint = ConduitColors.Accent,
                            showDot = inboxUnreadCount > 0,
                            contentDescriptionOverride = inboxContentDescription(inboxUnreadCount),
                            onClick = {
                                Haptics.tap(view)
                                onOpenInbox()
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Two-glyph Grid / List switch in one glass capsule (`Conduit/Views/V2/BotsHomeList.swift:48-83`).
 */
@Composable
private fun BotsHomeLayoutToggle(
    selected: BotsLayout,
    onSelect: (BotsLayout) -> Unit,
) {
    ConduitGlassControl(
        cornerRadius = 22.dp,
        modifier = Modifier.height(44.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BotsLayout.entries.forEach { option ->
                val isSelected = selected == option
                val icon = when (option) {
                    BotsLayout.Grid -> Icons.Rounded.GridView
                    BotsLayout.List -> Icons.AutoMirrored.Rounded.FormatListBulleted
                }
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .width(38.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.RadioButton,
                            onClick = { onSelect(option) },
                        )
                        .semantics {
                            contentDescription = option.title
                            this.selected = isSelected
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 38.dp, height = 36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (isSelected) ConduitColors.Accent.copy(alpha = 0.18f) else Color.Transparent,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact shortcut chip under Bots Home's title (`Conduit/Views/V2/V2BotsHome.swift:22-52`):
 * 32dp glass pill inside a 44dp touch target, trailing 6dp accent dot when active.
 */
@Composable
private fun BotsHomeShortcutPill(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    showDot: Boolean,
    contentDescriptionOverride: String? = null,
    onClick: () -> Unit,
) {
    val pillModifier = Modifier.defaultMinSize(minHeight = 32.dp).let { base ->
        contentDescriptionOverride?.let { desc -> base.semantics(mergeDescendants = true) { contentDescription = desc } } ?: base
    }
    Box(
        modifier = Modifier.heightIn(min = 44.dp),
        contentAlignment = Alignment.Center,
    ) {
        ConduitGlassControl(
            cornerRadius = 16.dp,
            onClick = onClick,
            modifier = pillModifier,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    modifier = if (contentDescriptionOverride != null) Modifier.clearAndSetSemantics {} else Modifier,
                )
                if (showDot) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Accent)
                            .clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

/**
 * Inline frosted search bar replacing the shortcuts row while searching, with a Cancel button
 * (`Conduit/Views/V2/V2BotsView.swift:168-218`).
 */
@Composable
private fun BotsHomeInlineSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConduitGlassControl(
            cornerRadius = 20.dp,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 40.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
                    cursorBrush = SolidColor(ConduitColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {}),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = tr("Search bots"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ConduitColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = { onQueryChange("") })
                            .semantics { contentDescription = tr("Clear search") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        TextButton(
            onClick = onCancel,
            colors = ButtonDefaults.textButtonColors(contentColor = ConduitColors.Accent),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
        ) {
            Text(
                text = tr("Cancel"),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            )
        }
    }
}

/**
 * Small-caps uppercase band label matching iOS `BotsHomeBandLabel`
 * (`Conduit/Views/V2/V2BotsHome.swift:800-812`: Pinned, All bots, Group Chats).
 */
@Composable
private fun BotsHomeBandLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(LocalLocale.current.platformLocale),
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        ),
        color = ConduitColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun BotsAdaptiveRoster(
    mode: BotsAdaptiveLayout,
    soloChats: (@Composable () -> Unit)?,
    soloAlerts: List<SoloBotAlert>,
    state: BotsUiState,
    isSearching: Boolean,
    hasPinnedBand: Boolean,
    hiddenBots: List<BotProfile>,
    matchingHiddenBots: List<BotProfile>,
    showHiddenBots: Boolean,
    onToggleHidden: () -> Unit,
    largeFontScale: Boolean,
    motionAllowed: Boolean,
    onOpen: (BotProfile) -> Unit,
    askDrafts: MutableMap<String, String>,
    onAsk: (BotProfile) -> Unit,
    actions: BotMenuActions,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
    groupSection: BotsHomeGroupSectionData,
    bottomPadding: Dp,
) {
    LazyColumn(
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .conduitSoftEdgeFade(top = 10.dp, bottom = 20.dp),
    ) {
        if (isSearching && state.shown.isEmpty() && matchingHiddenBots.isEmpty()) {
            item(key = "search:empty") {
                Text(
                    text = tr("No bots match"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConduitColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 24.dp),
                )
            }
        } else if (state.shown.isNotEmpty()) {
            when (mode) {
                BotsAdaptiveLayout.Solo -> {
                    val soloBot = state.shown.first()
                    item(key = "solo:${soloBot.name}") {
                        SoloBotSection(
                            bot = soloBot,
                            state = state,
                            largeFontScale = largeFontScale,
                            motionAllowed = motionAllowed,
                            onOpen = { onOpen(soloBot) },
                            askDraft = askDrafts[soloBot.name].orEmpty(),
                            onAskDraftChange = { askDrafts[soloBot.name] = it },
                            onAsk = { onAsk(soloBot) },
                            actions = actions,
                            menuCallbacks = menuCallbacks,
                            workUi = workUi,
                            alerts = soloAlerts,
                            chatsSection = soloChats,
                        )
                    }
                }

                BotsAdaptiveLayout.Pair -> {
                    val first = state.shown[0]
                    val second = state.shown[1]
                    item(key = "pair:${first.name}:${second.name}") {
                        PairBotsSection(
                            first = first,
                            second = second,
                            state = state,
                            motionAllowed = motionAllowed,
                            onOpen = onOpen,
                            actions = actions,
                            menuCallbacks = menuCallbacks,
                            workUi = workUi,
                        )
                    }
                }

                is BotsAdaptiveLayout.Grid -> {
                    if (isSearching) {
                        val sizedLayout = BotsAdaptiveLayout.forGridCount(
                            state.shown.size + matchingHiddenBots.size,
                            largeFontScale,
                        )
                        item(key = "search:grid") {
                            BotGridSection(
                                bots = state.shown,
                                layout = sizedLayout,
                                largeFontScale = largeFontScale,
                                motionAllowed = motionAllowed,
                                state = state,
                                onOpen = onOpen,
                                actions = actions,
                                menuCallbacks = menuCallbacks,
                                workUi = workUi,
                                allowDrag = false,
                            )
                        }
                    } else if (hasPinnedBand) {
                        val pinned = state.shown.filter { it.isPinned }
                        val rest = state.shown.filterNot { it.isPinned }
                        val pinnedLayout = if (largeFontScale) {
                            BotsAdaptiveLayout.Grid(columns = 2, portraitDp = 72)
                        } else {
                            BotsAdaptiveLayout.PinnedBandStep
                        }
                        val restLayout = if (largeFontScale) {
                            BotsAdaptiveLayout.Grid(columns = 2, portraitDp = 72)
                        } else {
                            BotsAdaptiveLayout.RestBandStep
                        }
                        item(key = "band:pinned:label") {
                            BotsHomeBandLabel(
                                text = tr("Pinned"),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                            )
                        }
                        item(key = "band:pinned:grid") {
                            BotGridSection(
                                bots = pinned,
                                layout = pinnedLayout,
                                largeFontScale = largeFontScale,
                                motionAllowed = motionAllowed,
                                state = state,
                                onOpen = onOpen,
                                actions = actions,
                                menuCallbacks = menuCallbacks,
                                workUi = workUi,
                            )
                        }
                        val restSections = if (state.sections != null) {
                            BotCategories.sections(rest, state.categoryOrder) { it.category?.name }
                        } else {
                            null
                        }
                        if (restSections != null) {
                            restSections.forEach { section ->
                                item(key = "h:${section.id}") {
                                    CategoryHeading(section = section, state = state, actions = actions)
                                }
                                if (section.id !in state.folded) {
                                    item(key = "grid:${section.id}") {
                                        BotGridSection(
                                            bots = section.items,
                                            layout = restLayout,
                                            largeFontScale = largeFontScale,
                                            motionAllowed = motionAllowed,
                                            state = state,
                                            onOpen = onOpen,
                                            actions = actions,
                                            menuCallbacks = menuCallbacks,
                                            workUi = workUi,
                                        )
                                    }
                                }
                            }
                        } else {
                            item(key = "band:all:label") {
                                BotsHomeBandLabel(
                                    text = tr("All bots"),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = ConduitSpacing.ScreenHorizontal,
                                            end = ConduitSpacing.ScreenHorizontal,
                                            top = 4.dp,
                                        ),
                                )
                            }
                            item(key = "band:all:grid") {
                                BotGridSection(
                                    bots = rest,
                                    layout = restLayout,
                                    largeFontScale = largeFontScale,
                                    motionAllowed = motionAllowed,
                                    state = state,
                                    onOpen = onOpen,
                                    actions = actions,
                                    menuCallbacks = menuCallbacks,
                                    workUi = workUi,
                                )
                            }
                        }
                    } else {
                        val sections = state.sections
                        if (sections == null) {
                            item(key = "grid:all") {
                                BotGridSection(
                                    bots = state.shown,
                                    layout = mode,
                                    largeFontScale = largeFontScale,
                                    motionAllowed = motionAllowed,
                                    state = state,
                                    onOpen = onOpen,
                                    actions = actions,
                                    menuCallbacks = menuCallbacks,
                                    workUi = workUi,
                                )
                            }
                        } else {
                            sections.forEach { section ->
                                item(key = "h:${section.id}") {
                                    CategoryHeading(section = section, state = state, actions = actions)
                                }
                                if (section.id !in state.folded) {
                                    item(key = "grid:${section.id}") {
                                        BotGridSection(
                                            bots = section.items,
                                            layout = mode,
                                            largeFontScale = largeFontScale,
                                            motionAllowed = motionAllowed,
                                            state = state,
                                            onOpen = onOpen,
                                            actions = actions,
                                            menuCallbacks = menuCallbacks,
                                            workUi = workUi,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Hidden bots disclosure (or dimmed matches while searching), matching iOS `BotRosterView.swift`.
        if (isSearching && matchingHiddenBots.isNotEmpty()) {
            val hiddenLayout = BotsAdaptiveLayout.forGridCount(
                state.shown.size + matchingHiddenBots.size,
                largeFontScale,
            )
            item(key = "search:hidden") {
                Box(Modifier.alpha(0.6f)) {
                    BotGridSection(
                        bots = matchingHiddenBots,
                        layout = hiddenLayout,
                        largeFontScale = largeFontScale,
                        motionAllowed = motionAllowed,
                        state = state,
                        onOpen = onOpen,
                        actions = actions,
                        menuCallbacks = menuCallbacks,
                        workUi = workUi,
                        allowDrag = false,
                    )
                }
            }
        } else if (!isSearching && hiddenBots.isNotEmpty()) {
            item(key = "hidden:disclosure") {
                HiddenBotsDisclosureRow(
                    count = hiddenBots.size,
                    expanded = showHiddenBots,
                    onToggle = onToggleHidden,
                )
            }
            if (showHiddenBots) {
                val hiddenLayout = BotsAdaptiveLayout.forGridCount(hiddenBots.size, largeFontScale)
                item(key = "hidden:grid") {
                    Box(Modifier.alpha(0.6f)) {
                        BotGridSection(
                            bots = hiddenBots,
                            layout = hiddenLayout,
                            largeFontScale = largeFontScale,
                            motionAllowed = motionAllowed,
                            state = state,
                            onOpen = onOpen,
                            actions = actions,
                            menuCallbacks = menuCallbacks,
                            workUi = workUi,
                            allowDrag = false,
                        )
                    }
                }
            }
        }

        // Inline Group Chats section directly below the bots (iOS `BotRosterView.homeGroupSection`).
        groupChatsItems(
            section = groupSection,
            isListMode = false,
            largeFontScale = largeFontScale,
            motionAllowed = motionAllowed,
        )
    }
}

@Composable
private fun HiddenBotsDisclosureRow(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                role = Role.Button,
                onClick = {
                    Haptics.tap(view)
                    onToggle()
                },
            )
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp)
            .semantics {
                contentDescription = trf("Hidden bots: %s", count)
                stateDescription = if (expanded) tr("Expanded") else tr("Collapsed")
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = ConduitColors.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = tr("Hidden"),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = ConduitColors.TextSecondary,
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
            color = ConduitColors.TextTertiary,
        )
    }
}

/**
 * Inline Group Chats section appended inside Bots Home's LazyColumn directly below the bots
 * (`Conduit/Views/BotRosterView.swift:2205-2386` + `Conduit/Views/V2/V2BotsHome.swift:112-198`
 * + `Conduit/Views/V2/BotsHomeList.swift:256-335`).
 */
private fun LazyListScope.groupChatsItems(
    section: BotsHomeGroupSectionData,
    isListMode: Boolean,
    largeFontScale: Boolean,
    motionAllowed: Boolean,
) {
    if (!section.visible) return

    item(key = "group-chats:header") {
        val view = LocalView.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(
                    start = ConduitSpacing.ScreenHorizontal,
                    end = ConduitSpacing.ScreenHorizontal,
                    top = 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BotsHomeBandLabel(
                text = tr("Group Chats"),
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (section.rooms.isNotEmpty() && section.onOpenGroups != null) {
                    TextButton(
                        onClick = {
                            Haptics.tap(view)
                            section.onOpenGroups.invoke()
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = ConduitColors.Accent),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text(
                            text = tr("See all"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
                if (section.onOpenGroups != null) {
                    BotsHomeNewGroupButton(
                        onClick = {
                            Haptics.tap(view)
                            section.onOpenGroups.invoke()
                        },
                    )
                }
            }
        }
    }

    section.error?.let { err ->
        item(key = "group-chats:error") {
            SettingsNoticeBanner(
                message = err,
                isError = true,
                modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal),
                trailing = {
                    TextButton(onClick = section.onRetryRooms) {
                        Text(
                            text = tr("Try Again"),
                            color = ConduitColors.Accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
            )
        }
    }

    when {
        section.rooms.isNotEmpty() && isListMode -> {
            items(section.rooms, key = { "room-row:${it.roomId}" }) { room ->
                GroupRoomListRow(
                    room = room,
                    isTalking = room.roomId in section.talkingRoomIds,
                    pendingApprovalCount = section.pendingApprovals[room.roomId] ?: 0,
                    botsByLowerName = section.botsByLowerName,
                    botPictures = section.botPictures,
                    motionAllowed = motionAllowed,
                    onClick = { section.onOpenRoom(room) },
                )
            }
        }

        section.rooms.isNotEmpty() -> {
            item(key = "group-chats:grid") {
                BotRoomGrid(
                    rooms = section.rooms,
                    talkingRoomIds = section.talkingRoomIds,
                    pendingApprovals = section.pendingApprovals,
                    botsByLowerName = section.botsByLowerName,
                    botPictures = section.botPictures,
                    largeFontScale = largeFontScale,
                    motionAllowed = motionAllowed,
                    onOpenRoom = section.onOpenRoom,
                )
            }
        }

        section.showHint -> {
            item(key = "group-chats:hint") {
                BotsHomeRoomHintCard(
                    bots = section.hintBots,
                    botPictures = section.botPictures,
                    onClick = section.onOpenGroups,
                )
            }
        }
    }
}

/**
 * Group Chats' compact "+ New" glass pill beside its section heading
 * (`Conduit/Views/V2/BotsHomeList.swift:258-281`).
 */
@Composable
private fun BotsHomeNewGroupButton(
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.heightIn(min = 44.dp),
        contentAlignment = Alignment.Center,
    ) {
        ConduitGlassControl(
            cornerRadius = 15.dp,
            onClick = onClick,
            modifier = Modifier
                .defaultMinSize(minHeight = 30.dp)
                .semantics { contentDescription = tr("New Group Chat") },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = ConduitColors.TextPrimary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = tr("New"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Dashed hint card when no group chats exist yet (`Conduit/Views/V2/BotsHomeList.swift:286-335`):
 * two overlapping bot faces with a centered "+" accent badge and concise guidance.
 */
@Composable
private fun BotsHomeRoomHintCard(
    bots: List<BotProfile>,
    botPictures: Map<String, ImageBitmap>,
    onClick: (() -> Unit)?,
) {
    val view = LocalView.current
    val shape = RoundedCornerShape(16.dp)
    val dashStrokeColor = ConduitColors.TextPrimary.copy(alpha = 0.14f)
    val fillColor = ConduitColors.TextPrimary.copy(alpha = 0.04f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal)
            .clip(shape)
            .background(fillColor, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClick = {
                            Haptics.tap(view)
                            onClick()
                        },
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .clearAndSetSemantics {},
        ) {
            val radiusPx = 16.dp.toPx()
            val strokePx = 1.dp.toPx()
            drawRoundRect(
                color = dashStrokeColor,
                topLeft = Offset(strokePx / 2f, strokePx / 2f),
                size = Size(size.width - strokePx, size.height - strokePx),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = Stroke(
                    width = strokePx,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (bots.size >= 2) {
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(34.dp)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    BotFace(
                        bot = bots[0],
                        size = 30.dp,
                        picture = botPictures[bots[0].name],
                        modifier = Modifier.offset(x = (-13).dp),
                    )
                    BotFace(
                        bot = bots[1],
                        size = 30.dp,
                        picture = botPictures[bots[1].name],
                        modifier = Modifier.offset(x = 13.dp),
                    )
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Background)
                            .padding(1.5.dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = ConduitColors.OnAccent,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
            Text(
                text = tr("Tap New to bring bots together in a group chat."),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 4-column Group Chats portrait grid directly beneath bots (`Conduit/Views/V2/V2BotsHome.swift:117-198`).
 */
@Composable
private fun BotRoomGrid(
    rooms: List<GroupRoom>,
    talkingRoomIds: Set<String>,
    pendingApprovals: Map<String, Int>,
    botsByLowerName: Map<String, BotProfile>,
    botPictures: Map<String, ImageBitmap>,
    largeFontScale: Boolean,
    motionAllowed: Boolean,
    onOpenRoom: (GroupRoom) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal),
    ) {
        val columns = if (largeFontScale) {
            3
        } else if (maxWidth >= 320.dp) {
            floor(maxWidth.value / 84f).toInt().coerceIn(4, 6)
        } else {
            3
        }
        val rows = remember(rooms, columns) { rooms.chunked(columns) }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            rows.forEach { rowRooms ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    rowRooms.forEach { room ->
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            GroupRoomPortraitTile(
                                room = room,
                                isTalking = room.roomId in talkingRoomIds,
                                pendingApprovalCount = pendingApprovals[room.roomId] ?: 0,
                                botsByLowerName = botsByLowerName,
                                botPictures = botPictures,
                                motionAllowed = motionAllowed,
                                onClick = { onOpenRoom(room) },
                            )
                        }
                    }
                    repeat(columns - rowRooms.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * One hosted room portrait tile (`Conduit/Views/V2/V2BotsHome.swift:151-198, 222-309`):
 * 56dp overlapping member-face cluster inside a 64dp ring (gold while talking), linked/approval
 * corner badges, 2-line room name, and pulsing "Talking now" indicator.
 */
@Composable
private fun GroupRoomPortraitTile(
    room: GroupRoom,
    isTalking: Boolean,
    pendingApprovalCount: Int,
    botsByLowerName: Map<String, BotProfile>,
    botPictures: Map<String, ImageBitmap>,
    motionAllowed: Boolean,
    onClick: () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val accentColor = ConduitColors.Accent
    val idleRingColor = ConduitColors.TextPrimary.copy(alpha = 0.14f)
    val cornerRatio = AppearanceSettings.faceStyle.cornerRatio
    val memberSummary = trf("%s members", room.members.size)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.10f)),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = 2.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = room.name
                stateDescription = if (isTalking) {
                    "${tr("Talking now")}, $memberSummary"
                } else {
                    memberSummary
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier.size(64.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clearAndSetSemantics {},
                ) {
                    val strokePx = 2.dp.toPx()
                    val inset = strokePx / 2f
                    val side = size.minDimension - strokePx
                    val iconPx = 56.dp.toPx()
                    val ringGapPx = ((side - iconPx) / 2f).coerceAtLeast(0f)
                    val cr = CornerRadius(iconPx * cornerRatio + ringGapPx, iconPx * cornerRatio + ringGapPx)
                    val outerGapPx = ((size.minDimension - iconPx) / 2f).coerceAtLeast(0f)
                    val outerCr = CornerRadius(iconPx * cornerRatio + outerGapPx, iconPx * cornerRatio + outerGapPx)
                    if (isTalking) {
                        drawRoundRect(
                            color = accentColor.copy(alpha = 0.18f),
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = outerCr,
                        )
                    }
                    drawRoundRect(
                        color = if (isTalking) accentColor.copy(alpha = 0.85f) else idleRingColor,
                        topLeft = Offset(inset, inset),
                        size = Size(side, side),
                        cornerRadius = cr,
                        style = Stroke(width = strokePx),
                    )
                }
                GroupRoomIcon(
                    members = room.members,
                    size = 56.dp,
                    botsByLowerName = botsByLowerName,
                    botPictures = botPictures,
                )
            }

            if (room.isLinked) {
                PortraitCornerBadge(
                    background = ConduitColors.SurfaceVariant,
                    size = 22.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Groups,
                        contentDescription = tr("With linked people"),
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }

            if (pendingApprovalCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .clip(CircleShape)
                        .background(ConduitColors.Background)
                        .padding(2.dp),
                ) {
                    NeedsYouCountBadge(count = pendingApprovalCount)
                }
            }
        }

        Text(
            text = room.name,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = ConduitColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        if (isTalking) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ConduitLiveDot(
                    color = ConduitColors.Accent,
                    size = 7.dp,
                    pulsing = motionAllowed,
                    bordered = false,
                )
                Text(
                    text = tr("Talking now"),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = ConduitColors.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Compact room row in List mode (`Conduit/Views/BotRosterView.swift:2556-2613`).
 */
@Composable
private fun GroupRoomListRow(
    room: GroupRoom,
    isTalking: Boolean,
    pendingApprovalCount: Int,
    botsByLowerName: Map<String, BotProfile>,
    botPictures: Map<String, ImageBitmap>,
    motionAllowed: Boolean,
    onClick: () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val cardShape = RoundedCornerShape(18.dp)
    val cornerRatio = AppearanceSettings.faceStyle.cornerRatio
    val roomRingColor = if (isTalking) {
        ConduitColors.Accent.copy(alpha = 0.85f)
    } else {
        ConduitColors.TextPrimary.copy(alpha = 0.14f)
    }
    val roomRingStroke = if (isTalking) 2.dp else 1.5.dp

    Box(modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
                .clip(cardShape)
                .background(ConduitColors.CardFill, cardShape)
                .border(0.5.dp, ConduitColors.CardStroke, cardShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.10f)),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(50.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clearAndSetSemantics {},
                ) {
                    val strokePx = roomRingStroke.toPx()
                    val inset = strokePx / 2f
                    val side = size.minDimension - strokePx
                    val iconPx = 44.dp.toPx()
                    val ringGapPx = ((side - iconPx) / 2f).coerceAtLeast(0f)
                    val radius = iconPx * cornerRatio + ringGapPx
                    drawRoundRect(
                        color = roomRingColor,
                        topLeft = Offset(inset, inset),
                        size = Size(side, side),
                        cornerRadius = CornerRadius(radius, radius),
                        style = Stroke(width = strokePx),
                    )
                }
                GroupRoomIcon(
                    members = room.members,
                    size = 44.dp,
                    botsByLowerName = botsByLowerName,
                    botPictures = botPictures,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = room.name,
                    color = ConduitColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isTalking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        ConduitLiveDot(
                            color = ConduitColors.Accent,
                            size = 7.dp,
                            pulsing = motionAllowed,
                            bordered = false,
                        )
                        Text(
                            text = tr("Talking now"),
                            color = ConduitColors.Accent,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = trf("%s members", room.members.size),
                        color = ConduitColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pendingApprovalCount > 0) {
                Spacer(Modifier.width(8.dp))
                NeedsYouCountBadge(count = pendingApprovalCount)
            }
        }
    }
}

/**
 * Overlapping member-avatar cluster matching iOS `GroupRoomIcon` (`Conduit/Views/GroupChatView.swift:1895-1953`):
 * packs up to 3 member portraits/starter faces into one icon in `botFaceShape()` with no borders
 * around the individual bot profile pictures.
 */
@Composable
private fun GroupRoomIcon(
    members: List<GroupMember>,
    size: Dp,
    botsByLowerName: Map<String, BotProfile>,
    botPictures: Map<String, ImageBitmap>,
) {
    val faceShape = botFaceShape()
    if (members.isEmpty()) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(faceShape)
                .background(ConduitColors.TextPrimary.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Groups,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(size * 0.42f),
            )
        }
        return
    }

    val shown = members.take(3)
    val spots: List<Triple<Float, Float, Float>> = when (shown.size) {
        1 -> listOf(Triple(0f, 0f, 1f))
        2 -> listOf(Triple(-0.17f, -0.17f, 0.64f), Triple(0.17f, 0.17f, 0.64f))
        else -> listOf(
            Triple(0f, -0.22f, 0.54f),
            Triple(-0.22f, 0.17f, 0.54f),
            Triple(0.22f, 0.17f, 0.54f),
        )
    }

    Box(
        modifier = Modifier
            .size(size)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        shown.forEachIndexed { index, member ->
            val (ox, oy, diameterRatio) = spots[index]
            val avatarSize = size * diameterRatio
            val matchedBot = member.profile?.lowercase()?.let { botsByLowerName[it] }
                ?: member.memberId?.lowercase()?.let { botsByLowerName[it] }
            Box(
                modifier = Modifier
                    .offset(x = size * ox, y = size * oy)
                    .size(avatarSize),
                contentAlignment = Alignment.Center,
            ) {
                if (matchedBot != null) {
                    BotFace(
                        bot = matchedBot,
                        size = avatarSize,
                        picture = botPictures[matchedBot.name],
                    )
                } else {
                    GroupMemberFallbackAvatar(member = member, size = avatarSize)
                }
            }
        }
    }
}

@Composable
private fun GroupMemberFallbackAvatar(
    member: GroupMember,
    size: Dp,
) {
    val label = member.label.ifEmpty { "?" }
    val seed = abs((member.identityKey.ifEmpty { label }).hashCode())
    val paletteColor = remember(seed) {
        val rgb = StarterFace.hslToRgb(
            hue = (seed * 137.508) % 360.0,
            saturation = 0.54,
            lightness = 0.48,
        )
        toColor(rgb)
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(botFaceShape())
            .background(paletteColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.take(1).uppercase(),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
            maxLines = 1,
        )
    }
}

/** One thing above a lone bot's chats that shouldn't wait: what needs the user, or a critical report. */
private class SoloBotAlert(
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val detail: String,
    val onClick: () -> Unit,
)

/** Everything the bot waits on the user for, as one row; null when nothing does. */
@Composable
private fun soloWaits(
    bot: BotProfile,
    status: BotPortraitStatus?,
    waitingChatTitle: String?,
    store: NeedsYouStore?,
    workUi: BotsHomeWorkUi,
    onOpenItem: (NeedsYouItem) -> Unit,
    onOpenAll: (profile: String) -> Unit,
): SoloBotAlert? {
    val none = remember { MutableStateFlow(emptyList<NeedsYouItem>()) }
    val items by (store?.items ?: none).collectAsStateWithLifecycle()
    val waits = BotsWorkstreamsLogic.waits(bot.name, items, status) ?: return null
    val newest = waits.newest
    // Work tracking that was turned off keeps its last list: it names nothing.
    val work = workUi.snapshots[bot.name]?.takeIf { it.isOn }
    val waitingWork = if (newest == null) work?.items?.firstOrNull { it.needsYou }?.shownTitle else null
    val title = when {
        newest != null -> BotWorkTextRender.plainPreview(newest.summary).ifBlank { newest.kindLine }
        else -> waitingWork ?: tr("Waiting for your input or approval")
    }
    // Known by its count alone, the chat's title says where, unless the row already names a workstream.
    val where = if (newest != null) newest.title else waitingChatTitle?.takeIf { waitingWork == null }.orEmpty()
    return SoloBotAlert(
        icon = if (newest?.kind == NeedsYouKind.APPROVAL) Icons.Rounded.Shield else Icons.AutoMirrored.Rounded.Help,
        tint = ConduitColors.Attention,
        title = title,
        detail = listOfNotNull(
            if (where.isBlank()) tr("Needs you") else trf("Needs you · %s", where),
            (waits.count - 1).takeIf { it > 0 }?.let { trf("%s more waiting", it) },
        ).joinToString(" · "),
        onClick = {
            when {
                // Known by its count alone: it opens where the portrait's own pill does.
                newest == null -> workUi.onStatusTap(bot, BotPortraitStatus.NeedsYou(waits.count))
                waits.count > 1 && waits.allListed -> onOpenAll(bot.name)
                else -> onOpenItem(newest)
            }
        },
    )
}

/** The newest unread critical report of the bot's own feeds; null when there is none. */
@Composable
private fun soloCriticalReport(
    feeds: FeedsStore,
    profile: String,
    onOpen: (dashboard: String?, FeedReportRow) -> Unit,
): SoloBotAlert? {
    val state by feeds.state.collectAsStateWithLifecycle()
    val unread = state.criticalFeeds(profile)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(feeds, state.dashboardId, profile, unread) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (!feeds.readCritical(profile)) delay(CRITICAL_RETRY_MS)
        }
    }
    val row = state.critical(profile) ?: return null
    return SoloBotAlert(
        icon = Icons.Rounded.Warning,
        tint = ConduitColors.Destructive,
        title = row.report.title,
        detail = "${FeedSeverity.CRITICAL.title} · ${row.report.feedName}",
        onClick = { onOpen(state.dashboardId, row) },
    )
}

private const val CRITICAL_RETRY_MS = 60_000L

@Composable
private fun SoloBotAlertRow(alert: SoloBotAlert) {
    val view = LocalView.current
    ConduitSettingsCard(
        cornerRadius = 18.dp,
        onClick = {
            Haptics.tap(view)
            alert.onClick()
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(alert.tint.copy(alpha = 0.10f))
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(alert.icon, contentDescription = null, tint = alert.tint, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = alert.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = alert.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * A lone bot's page, in the order it is needed: what waits on the user, chats to pick up, then its
 * work. A phone folds the work into a line while there are chats; a wide screen has the bot and its
 * Ask field on one side and the rest on the other.
 */
@Composable
private fun SoloBotSection(
    bot: BotProfile,
    state: BotsUiState,
    largeFontScale: Boolean,
    motionAllowed: Boolean,
    onOpen: () -> Unit,
    askDraft: String,
    onAskDraftChange: (String) -> Unit,
    onAsk: () -> Unit,
    actions: BotMenuActions,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
    alerts: List<SoloBotAlert>,
    /** Its chats to pick up again. */
    chatsSection: (@Composable () -> Unit)?,
) {
    val botName = botDisplayName(bot)
    val bio = bot.profileDescription.trim()
    val reply = state.lastReplies[bot.canonicalSession?.id]
    val hasWork = workUi.workStore != null && workUi.servesBotWorkstreams &&
        BotWorkChatChromeLogic.botsHomeWorkPreview(workUi.snapshots[bot.name]).isNotEmpty()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        val columns = if (chatsSection != null && !largeFontScale && maxWidth >= ConduitReadableWidth.SOLO_BOT_SPLIT) 2 else 1
        // TalkBack reads one column, then the other. FlowRow wraps by a column's longest word, so that is capped.
        val columnModifier = Modifier.semantics { isTraversalGroup = true }.widthIn(max = 280.dp)
        FlowRow(
            modifier = Modifier.widthIn(max = ConduitReadableWidth.SOLO_BOT_MAX * columns),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            maxItemsInEachRow = columns,
        ) {
            Column(
                modifier = Modifier.weight(1f).then(columnModifier),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BotPortraitCell(
                    bot = bot,
                    portraitSize = if (columns == 2) 148.dp else 124.dp,
                    showsNeedsYou = false,
                    isHeroName = true,
                    largeFontScale = largeFontScale,
                    motionAllowed = motionAllowed,
                    state = state,
                    onOpen = onOpen,
                    actions = actions,
                    menuCallbacks = menuCallbacks,
                    workUi = workUi,
                )

                if (bio.isNotEmpty()) {
                    Text(
                        text = bio,
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }

                // On a phone, something that needs the user takes its place, so the chats stay in reach.
                if (reply != null && (columns == 2 || alerts.isEmpty())) {
                    BotLastReplyCard(
                        preview = reply.text,
                        timeLabel = BotsListTime.label(reply.at),
                        onClick = onOpen,
                    )
                }

                BotsHomeAskField(
                    botName = botName,
                    text = askDraft,
                    onTextChange = onAskDraftChange,
                    sending = state.opening != null,
                    onSend = onAsk,
                )
            }

            if (alerts.isNotEmpty() || hasWork || chatsSection != null) {
                Column(modifier = Modifier.weight(1f).then(columnModifier), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    alerts.forEach { SoloBotAlertRow(it) }
                    chatsSection?.invoke()
                    if (hasWork) {
                        BotsHomeWorkSection(
                            workStore = workUi.workStore,
                            profile = bot.name,
                            botName = botName,
                            onOpenOverview = { workUi.onOpenOverview(bot) },
                            moving = motionAllowed && !workUi.isOverviewOpen,
                            folds = chatsSection != null && columns == 1,
                        )
                    }
                }
            }
        }
    }
}

/** A few of a lone bot's chats, in the Chats tab's rows without their menu. Android only: iOS shows just its work here. */
@Composable
private fun SoloBotChatsSection(
    chats: SessionsUiState,
    onOpenChat: (String, String?) -> Unit,
    onShowAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BotsHomeSectionHeader(tr("Chats"), onShowAll)
        ConduitSettingsCard(cornerRadius = 18.dp, modifier = Modifier.fillMaxWidth()) {
            Column {
                chats.homeChats.forEach { chat ->
                    SessionRow(
                        session = chat,
                        done = chat.id in chats.doneIds,
                        onClick = { onOpenChat(chat.id, chat.profile) },
                        onLongClick = null,
                        pinned = chat.id in chats.pinnedIds,
                        subtitle = SessionSubtitle.derive(chat, chats.chatPreviews[chat.id]),
                        showDivider = chat != chats.homeChats.last(),
                    )
                }
            }
        }
    }
}

/** A lone bot's Ask field (iOS `BotsHomeAskField`): what is typed here is sent in its Bot Chat, which opens. */
@Composable
private fun BotsHomeAskField(
    botName: String,
    text: String,
    onTextChange: (String) -> Unit,
    sending: Boolean,
    onSend: () -> Unit,
) {
    val view = LocalView.current
    val focus = LocalFocusManager.current
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(ConduitRadius.Composer)
    val canSend = text.isNotBlank() && !sending
    val inView = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val ime = WindowInsets.ime
    val density = LocalDensity.current

    // The field alone keeps only its cursor's line above the keyboard: keep the whole box there, clear of the list's fade.
    LaunchedEffect(focused, density) {
        if (!focused) return@LaunchedEffect
        var last = 0
        snapshotFlow { ime.getBottom(density) to size }.collectLatest { (keyboard, box) ->
            val closing = keyboard < last
            last = keyboard
            if (closing) return@collectLatest // Whoever scrolled on and closed it stays where they are.
            withFrameNanos { }
            inView.bringIntoView(Rect(0f, 0f, box.width.toFloat(), box.height + with(density) { 26.dp.toPx() }))
        }
    }
    val send = {
        if (canSend) {
            Haptics.tap(view)
            focus.clearFocus()
            onSend()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(inView)
            .onFocusChanged { focused = it.hasFocus }
            .onSizeChanged { size = it }
            .background(ConduitColors.ComposerSurface, shape)
            .border(1.dp, ConduitColors.ComposerStroke, shape)
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        BasicTextField(
            value = text,
            onValueChange = onTextChange,
            enabled = !sending,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = ConduitColors.TextPrimary),
            cursorBrush = SolidColor(ConduitColors.Accent),
            keyboardOptions = KeyboardOptions(
                capitalization = if (device.autocorrect) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                autoCorrectEnabled = device.autocorrect,
                imeAction = if (device.returnKeySends) ImeAction.Send else ImeAction.Default,
            ),
            keyboardActions = KeyboardActions(onSend = { send() }),
            maxLines = 5,
            modifier = Modifier
                .weight(1f)
                .align(Alignment.CenterVertically)
                .noAutofill(),
            decorationBox = { inner ->
                Box(Modifier.heightIn(min = 44.dp).padding(vertical = 7.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) {
                        Text(
                            text = trf("Ask %s…", botName),
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(enabled = canSend, role = Role.Button, onClick = send),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (canSend) ConduitColors.Accent else ConduitColors.TextSecondary.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = tr("Send"),
                    tint = ConduitColors.OnAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun BotLastReplyCard(
    preview: String,
    timeLabel: String?,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    ConduitSettingsCard(
        cornerRadius = 18.dp,
        onClick = {
            Haptics.tap(view)
            onClick()
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            // Beside the portrait it reads as the bot talking; TalkBack still says what it is.
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { contentDescription = "${tr("Last reply")}: $preview" },
            )
            if (!timeLabel.isNullOrBlank()) {
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = ConduitColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun PairBotsSection(
    first: BotProfile,
    second: BotProfile,
    state: BotsUiState,
    motionAllowed: Boolean,
    onOpen: (BotProfile) -> Unit,
    actions: BotMenuActions,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
) {
    val view = LocalView.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = ConduitReadableWidth.SOLO_BOT_MAX),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            listOf(first, second).forEach { bot ->
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BotPortraitCell(
                        bot = bot,
                        portraitSize = 108.dp,
                        isHeroName = true,
                        largeFontScale = false,
                        motionAllowed = motionAllowed,
                        state = state,
                        onOpen = { onOpen(bot) },
                        actions = actions,
                        menuCallbacks = menuCallbacks,
                        workUi = workUi,
                    )
                    val preview = bot.canonicalSession?.preview?.let(BotWorkTextRender::plainPreview)?.takeIf { it.isNotEmpty() }
                        ?: bot.profileDescription.trim().takeIf { it.isNotEmpty() }
                    val lastActiveLabel = BotsListTime.label(bot.lastActivity)
                    if (preview != null || !lastActiveLabel.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    Haptics.tap(view)
                                    onOpen(bot)
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (preview != null) {
                                Text(
                                    text = preview,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Normal,
                                    color = ConduitColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            if (!lastActiveLabel.isNullOrBlank()) {
                                Text(
                                    text = lastActiveLabel,
                                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                    color = ConduitColors.TextTertiary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BotGridSection(
    bots: List<BotProfile>,
    layout: BotsAdaptiveLayout.Grid,
    largeFontScale: Boolean,
    motionAllowed: Boolean,
    state: BotsUiState,
    onOpen: (BotProfile) -> Unit,
    actions: BotMenuActions,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
    allowDrag: Boolean = true,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal),
    ) {
        val basePortraitDp = if (largeFontScale) 72 else layout.portraitDp
        val adaptiveColumns = if (maxWidth >= 520.dp) {
            floor(maxWidth.value / (basePortraitDp + 28f)).toInt().coerceIn(layout.columns, 6)
        } else {
            layout.columns
        }
        val rows = remember(bots, adaptiveColumns) { bots.chunked(adaptiveColumns) }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            rows.forEach { rowBots ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    rowBots.forEach { bot ->
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            BotPortraitCell(
                                bot = bot,
                                portraitSize = basePortraitDp.dp,
                                isHeroName = false,
                                largeFontScale = largeFontScale,
                                motionAllowed = motionAllowed,
                                state = state,
                                onOpen = { onOpen(bot) },
                                actions = actions,
                                menuCallbacks = menuCallbacks,
                                workUi = workUi,
                                allowDrag = allowDrag,
                            )
                        }
                    }
                    repeat(adaptiveColumns - rowBots.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * Cardless ringed bot portrait matching iOS `BotPortraitCell` (`Conduit/Views/V2/V2BotsHome.swift:1336-1802`):
 * - Honors `AppearanceSettings.faceStyle` (squircle or circle) for both avatar and animated ring
 * - Animated status ring Canvas (comet sweep, breathing NeedsYou glow, marching WaitingOn dashes)
 * - Cutout corner badges (Pin top-start, NeedsYou count top-end)
 * - Overlapping bottom-center 8-level `BotStatusPillView`
 * - Whole bot name on up to 2 lines (never truncates custom names like "photon")
 * - Drag-to-reorder/file + anchored `DropdownMenu` on long-press.
 */
@Composable
private fun BotPortraitCell(
    bot: BotProfile,
    portraitSize: Dp,
    isHeroName: Boolean,
    largeFontScale: Boolean,
    motionAllowed: Boolean,
    state: BotsUiState,
    onOpen: () -> Unit,
    actions: BotMenuActions,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
    allowDrag: Boolean = true,
    /** False where a row beside the portrait says what waits: then only the ring shows it here. */
    showsNeedsYou: Boolean = true,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val botName = botDisplayName(bot)
    val opening = state.opening == bot.name
    val status = state.statuses[bot.name]
    val activeStatus = status?.takeIf { it != BotPortraitStatus.Idle }
    val pillStatus = activeStatus?.takeIf { showsNeedsYou || it !is BotPortraitStatus.NeedsYou }
    val isDropTarget = allowDrag && actions.drag?.targetKey == BotDrop.botKey(bot.name)
    val botColor = remember(bot.shownColor, bot.starterFace, ConduitColors.Accent) {
        botColorOf(bot.shownColor)
            ?: bot.faceLook?.let { toColor(it.rgb) }
            ?: ConduitColors.Accent
    }

    // Finish ripple & green checkmark badge on live `readyCount` increase (iOS `BotPortraitCell.ReadyCount`).
    val currentSnapshot = if (workUi.servesBotWorkstreams) workUi.snapshots[bot.name] else null
    val readySample = BotReadyCountSample.of(workUi.dashboardKey, currentSnapshot)
    var previousReadySample by remember(bot.name) { mutableStateOf<BotReadyCountSample?>(null) }
    var finishedAtMs by remember(bot.name) { mutableStateOf<Long?>(null) }
    LaunchedEffect(readySample) {
        val prev = previousReadySample
        previousReadySample = readySample
        if (BotFinishRipple.shouldRipple(prev, readySample)) {
            finishedAtMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(finishedAtMs) {
        val stamp = finishedAtMs ?: return@LaunchedEffect
        delay(BotFinishRipple.BADGE_DURATION_MS)
        if (finishedAtMs == stamp) {
            finishedAtMs = null
        }
    }

    var menuExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val cellScale by animateFloatAsState(
        targetValue = if (isDropTarget) 1.08f else 1.0f,
        animationSpec = ConduitMotion.overshootSpec(reduceMotion),
        label = "botPortraitDropScale",
    )

    // 30 fps gated animation phase for comet sweep, breathing NeedsYou halo, marching WaitingOn dashes, and finish ripple.
    val animatesNow = motionAllowed && !workUi.isOverviewOpen
    val needsLiveClock = animatesNow && (
        activeStatus is BotPortraitStatus.NeedsYou ||
            activeStatus is BotPortraitStatus.Working ||
            activeStatus is BotPortraitStatus.Helping ||
            activeStatus is BotPortraitStatus.Agents ||
            activeStatus is BotPortraitStatus.Replying ||
            activeStatus is BotPortraitStatus.WaitingOn ||
            finishedAtMs != null
        )
    val motionSeconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(needsLiveClock) {
        if (!needsLiveClock) {
            motionSeconds.floatValue = 0f
            return@LaunchedEffect
        }
        val startNanos = System.nanoTime()
        while (true) {
            motionSeconds.floatValue = ((System.nanoTime() - startNanos) / 1_000_000_000.0).toFloat()
            delay(33L)
        }
    }

    val ringFrameSize = portraitSize + 10.dp
    val showPillOnFace = !largeFontScale && pillStatus != null
    val attentionColor = ConduitColors.Attention
    val accentColor = ConduitColors.Accent
    val auraColor = ConduitColors.Aura
    val faceShape = botFaceShape()
    val cornerRatio = AppearanceSettings.faceStyle.cornerRatio
    val dragState = if (allowDrag) actions.drag else null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .scale(cellScale)
            .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
            .botDropTarget(BotDrop.botKey(bot.name), dragState)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen()
                },
            )
            // Long-press + drag moves or files the bot; long-press alone opens its anchored DropdownMenu.
            .botDragSource(
                bot = bot.name,
                drag = dragState,
                onMenu = {
                    Haptics.longPress(view)
                    menuExpanded = true
                },
                onDrop = { key -> actions.onDrop(bot.name, key) },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = trf("Open %s", botName)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.padding(bottom = if (showPillOnFace) 10.dp else 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            val hasActiveRing = isDropTarget || activeStatus != null || (animatesNow && finishedAtMs != null)
            Box(
                modifier = Modifier.size(ringFrameSize),
                contentAlignment = Alignment.Center,
            ) {
                // Only draw a status/drop ring when the bot is actively busy, targeted, or rippling a finish.
                // Idle bots sit cleanly on the canvas with zero outer outline or gap.
                if (hasActiveRing) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .clearAndSetSemantics {},
                    ) {
                        val t = motionSeconds.floatValue
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val facePx = portraitSize.toPx()
                        val faceRadius = facePx * cornerRatio
                        val overlapPx = 0.5f

                        fun flushRingGeometry(visibleStrokePx: Float): Triple<Offset, Size, CornerRadius> {
                            // Drawn behind BotFace with a 0.5px inward tuck so the ring meets the
                            // clipped avatar edge seamlessly with zero grey/black gap or corner sliver.
                            val ringSide = facePx + visibleStrokePx - overlapPx
                            val ringTopLeft = Offset((size.width - ringSide) / 2f, (size.height - ringSide) / 2f)
                            val radius = (faceRadius + (visibleStrokePx - overlapPx) / 2f).coerceAtLeast(0f)
                            return Triple(ringTopLeft, Size(ringSide, ringSide), CornerRadius(radius, radius))
                        }

                        when {
                            isDropTarget -> {
                                val strokePx = 3.dp.toPx()
                                val (topLeft, rectSize, cr) = flushRingGeometry(strokePx)
                                drawRoundRect(
                                    color = accentColor,
                                    topLeft = topLeft,
                                    size = rectSize,
                                    cornerRadius = cr,
                                    style = Stroke(width = strokePx + overlapPx),
                                )
                            }

                            activeStatus is BotPortraitStatus.NeedsYou -> {
                                val breath = if (animatesNow) {
                                    ((1.0 - cos(2.0 * PI * (t / 2.6))) / 2.0).toFloat()
                                } else {
                                    0.5f
                                }
                                val strokePx = 2.5.dp.toPx()
                                val (topLeft, rectSize, cr) = flushRingGeometry(strokePx)
                                val glowRadius = (facePx / 2f) + strokePx + (3.dp + 4.dp * breath).toPx()
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            attentionColor.copy(alpha = 0.28f + 0.36f * breath),
                                            Color.Transparent,
                                        ),
                                        center = center,
                                        radius = glowRadius,
                                    ),
                                    radius = glowRadius,
                                    center = center,
                                )
                                drawRoundRect(
                                    color = attentionColor,
                                    topLeft = topLeft,
                                    size = rectSize,
                                    cornerRadius = cr,
                                    style = Stroke(width = strokePx + overlapPx),
                                )
                            }

                            activeStatus is BotPortraitStatus.Working ||
                                activeStatus is BotPortraitStatus.Helping ||
                                activeStatus is BotPortraitStatus.Agents ||
                                activeStatus is BotPortraitStatus.Replying -> {
                                val ringAccent = if (activeStatus is BotPortraitStatus.Working) auraColor else botColor
                                if (!animatesNow) {
                                    val strokePx = 2.5.dp.toPx()
                                    val (topLeft, rectSize, cr) = flushRingGeometry(strokePx)
                                    drawRoundRect(
                                        color = ringAccent,
                                        topLeft = topLeft,
                                        size = rectSize,
                                        cornerRadius = cr,
                                        style = Stroke(width = strokePx + overlapPx),
                                    )
                                } else {
                                    val baseStrokePx = 2.dp.toPx()
                                    val (baseTopLeft, baseSize, baseCr) = flushRingGeometry(baseStrokePx)
                                    drawRoundRect(
                                        color = ringAccent.copy(alpha = 0.35f),
                                        topLeft = baseTopLeft,
                                        size = baseSize,
                                        cornerRadius = baseCr,
                                        style = Stroke(width = baseStrokePx + overlapPx),
                                    )
                                    val cometStrokePx = 3.dp.toPx()
                                    val (cometTopLeft, cometSize, cometCr) = flushRingGeometry(cometStrokePx)
                                    val trailColor = if (activeStatus is BotPortraitStatus.Helping) {
                                        accentColor
                                    } else {
                                        ringAccent.copy(alpha = 0.55f)
                                    }
                                    val angle = (t / 6f) * 360f % 360f
                                    // Rotate only the sweep shader (not the Canvas geometry) so squircle
                                    // rings stay aligned with the avatar while the comet orbits smoothly.
                                    val sweepShader = SweepGradient(
                                        center.x,
                                        center.y,
                                        intArrayOf(
                                            Color.Transparent.toArgb(),
                                            Color.Transparent.toArgb(),
                                            trailColor.toArgb(),
                                            ringAccent.toArgb(),
                                            Color.Transparent.toArgb(),
                                        ),
                                        floatArrayOf(0.00f, 0.55f, 0.80f, 0.96f, 1.00f),
                                    ).apply {
                                        val matrix = Matrix()
                                        matrix.setRotate(angle, center.x, center.y)
                                        setLocalMatrix(matrix)
                                    }
                                    drawRoundRect(
                                        brush = ShaderBrush(sweepShader),
                                        topLeft = cometTopLeft,
                                        size = cometSize,
                                        cornerRadius = cometCr,
                                        style = Stroke(width = cometStrokePx + overlapPx, cap = StrokeCap.Round),
                                    )
                                }
                            }

                            activeStatus is BotPortraitStatus.WaitingOn -> {
                                val strokePx = 2.dp.toPx()
                                val (topLeft, rectSize, cr) = flushRingGeometry(strokePx)
                                val dashPx = 5.dp.toPx()
                                val gapPx = 6.dp.toPx()
                                val phase = if (animatesNow) (t * 18f) % (dashPx + gapPx) else 0f
                                drawRoundRect(
                                    color = botColor.copy(alpha = 0.85f),
                                    topLeft = topLeft,
                                    size = rectSize,
                                    cornerRadius = cr,
                                    style = Stroke(
                                        width = strokePx + overlapPx,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), phase),
                                        cap = StrokeCap.Round,
                                    ),
                                )
                            }

                            activeStatus is BotPortraitStatus.InRooms -> {
                                val strokePx = 2.dp.toPx()
                                val (topLeft, rectSize, cr) = flushRingGeometry(strokePx)
                                drawRoundRect(
                                    color = accentColor.copy(alpha = 0.85f),
                                    topLeft = topLeft,
                                    size = rectSize,
                                    cornerRadius = cr,
                                    style = Stroke(width = strokePx + overlapPx),
                                )
                            }
                        }

                        // Expanding green finish ripple when `readyCount` increased on a live read (iOS `BotPortraitMotion.ripple`).
                        val finishedStamp = finishedAtMs
                        if (animatesNow && finishedStamp != null) {
                            val elapsedMs = System.currentTimeMillis() - finishedStamp
                            if (elapsedMs in 0L until BotFinishRipple.RIPPLE_DURATION_MS) {
                                val (rippleScale, rippleAlpha) = BotFinishRipple.rippleFrame(elapsedMs)
                                val rippleSide = facePx * rippleScale
                                val rippleTopLeft = Offset(
                                    center.x - rippleSide / 2f,
                                    center.y - rippleSide / 2f,
                                )
                                val rippleCorner = rippleSide * cornerRatio
                                drawRoundRect(
                                    color = ConduitColors.Success.copy(alpha = rippleAlpha),
                                    topLeft = rippleTopLeft,
                                    size = Size(rippleSide, rippleSide),
                                    cornerRadius = CornerRadius(rippleCorner, rippleCorner),
                                    style = Stroke(width = 2.dp.toPx()),
                                )
                            }
                        }
                    }
                }

                // Avatar / Starter Face in picked BotFaceStyle
                BotFace(
                    bot = bot,
                    size = portraitSize,
                    picture = state.pictures[bot.name],
                    moving = state.moving[bot.name].takeIf { !workUi.isOverviewOpen },
                )

                if (opening) {
                    Box(
                        modifier = Modifier
                            .size(portraitSize)
                            .clip(faceShape)
                            .background(Color.Black.copy(alpha = 0.35f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    }
                }
            }

            // Cutout Corner Badges (2.dp backdrop cutout rim matching iOS `V2BotsHome.swift:1729-1801`)
            if (bot.isPinned) {
                PortraitCornerBadge(
                    background = ConduitColors.SurfaceVariant,
                    size = 22.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = (-2).dp, y = (-2).dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = tr("Pinned"),
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }

            if (finishedAtMs != null && activeStatus !is BotPortraitStatus.NeedsYou) {
                PortraitCornerBadge(
                    background = ConduitColors.Success,
                    size = 24.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = tr("Ready"),
                        tint = Color.Black,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }

            if (pillStatus is BotPortraitStatus.NeedsYou) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .clip(CircleShape)
                        .background(ConduitColors.Background)
                        .clickable(role = Role.Button) {
                            workUi.onStatusTap(bot, pillStatus)
                        }
                        .padding(2.dp),
                ) {
                    NeedsYouCountBadge(count = pillStatus.count)
                }
            }

            // Overlapping bottom-rim status pill (tappable separately from portrait avatar)
            if (!largeFontScale && pillStatus != null) {
                BotStatusPill(
                    status = pillStatus,
                    onFace = true,
                    moving = animatesNow,
                    onClick = { workUi.onStatusTap(bot, pillStatus) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .offset(y = 8.dp),
                )
            }

            // Anchored context DropdownMenu on long-press
            BotContextDropdownMenu(
                bot = bot,
                expanded = menuExpanded,
                onDismiss = { menuExpanded = false },
                callbacks = menuCallbacks,
            )
        }

        // Whole bot name on up to 2 lines (iOS `BotPortraitName`, issue 3845).
        Text(
            text = botName,
            style = if (isHeroName) {
                MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            } else {
                MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            },
            color = ConduitColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        if (largeFontScale && pillStatus != null) {
            BotStatusPill(
                status = pillStatus,
                onFace = false,
                moving = animatesNow,
                onClick = { workUi.onStatusTap(bot, pillStatus) },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun PortraitCornerBadge(
    background: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(ConduitColors.Background)
            .padding(2.dp)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Anchored long-press menu for a bot (`Icons.Rounded.*`). */
@Composable
private fun BotContextDropdownMenu(
    bot: BotProfile,
    expanded: Boolean,
    onDismiss: () -> Unit,
    callbacks: BotContextMenuCallbacks,
) {
    ConduitDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuItem(
            text = { Text(tr("Open Bot Chat")) },
            leadingIcon = { Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null) },
            onClick = {
                onDismiss()
                callbacks.onOpenChat(bot)
            },
        )
        if (callbacks.canShowWork(bot)) {
            DropdownMenuItem(
                text = { Text(tr("Work (workstreams)", fallback = "Work")) },
                leadingIcon = { Icon(Icons.Rounded.Bolt, contentDescription = null) },
                onClick = {
                    onDismiss()
                    callbacks.onOpenWork(bot)
                },
            )
        }
        if (callbacks.canEdit) {
            DropdownMenuItem(
                text = { Text(tr("Edit Bot")) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                onClick = {
                    onDismiss()
                    callbacks.onEdit(bot)
                },
            )
        }
        DropdownMenuItem(
            text = { Text(if (bot.isPinned) tr("Unpin") else tr("Pin")) },
            leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
            onClick = {
                onDismiss()
                callbacks.onTogglePin(bot)
            },
        )
        DropdownMenuItem(
            text = { Text(tr("Category")) },
            leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
            onClick = {
                onDismiss()
                callbacks.onCategory(bot)
            },
        )
        callbacks.onScreen?.let { openScreen ->
            DropdownMenuItem(
                text = { Text(tr("Bot Screen")) },
                leadingIcon = { Icon(Icons.Rounded.DesktopWindows, contentDescription = null) },
                onClick = {
                    onDismiss()
                    openScreen(bot)
                },
            )
        }
        callbacks.onDirectory?.let { openDirectory ->
            DropdownMenuItem(
                text = { Text(tr("Bot directory")) },
                leadingIcon = { Icon(Icons.Rounded.WorkOutline, contentDescription = null) },
                onClick = {
                    onDismiss()
                    openDirectory(bot)
                },
            )
        }
        if (callbacks.canReorder) {
            DropdownMenuItem(
                text = { Text(tr("Reorder Bots")) },
                leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null) },
                onClick = {
                    onDismiss()
                    callbacks.onReorder()
                },
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
        DropdownMenuItem(
            text = { Text(tr("Duplicate")) },
            leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
            onClick = {
                onDismiss()
                callbacks.onDuplicate(bot)
            },
        )
        DropdownMenuItem(
            text = { Text(if (bot.isHiddenByMeta) tr("Unhide") else tr("Hide")) },
            leadingIcon = {
                Icon(
                    imageVector = if (bot.isHiddenByMeta) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = null,
                )
            },
            onClick = {
                onDismiss()
                callbacks.onToggleHidden(bot)
            },
        )
        if (callbacks.canDelete(bot)) {
            DropdownMenuItem(
                text = { Text(tr("Delete"), color = ConduitColors.Destructive) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = ConduitColors.Destructive,
                    )
                },
                onClick = {
                    onDismiss()
                    callbacks.onDelete(bot)
                },
            )
        }
    }
}

/**
 * Collapsible category section header built on `ConduitSectionHeader` with
 * drag-drop filing target, collapsed waiting count badge, and anchored category management menu.
 */
@Composable
private fun CategoryHeading(
    section: BotCategorySection<BotProfile>,
    state: BotsUiState,
    actions: BotMenuActions,
) {
    val view = LocalView.current
    val folded = section.id in state.folded
    val waiting = if (folded) {
        section.items.sumOf { (state.statuses[it.name] as? BotPortraitStatus.NeedsYou)?.count ?: 0 }
    } else {
        0
    }
    val names = remember(state.sections) { BotCategoryOps.names(state.sections) }
    val hot = actions.drag?.targetKey == BotDrop.headingKey(section.id)

    val dropModifier = Modifier
        .botDropTarget(BotDrop.headingKey(section.id), actions.drag)
        .then(
            if (hot) {
                Modifier
                    .padding(horizontal = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ConduitColors.Accent.copy(alpha = 0.16f))
                    .border(1.dp, ConduitColors.Accent, RoundedCornerShape(12.dp))
            } else {
                Modifier
            },
        )

    ConduitSectionHeader(
        title = section.name ?: tr("Other"),
        count = section.items.size,
        collapsed = folded,
        onToggleCollapse = {
            Haptics.tap(view)
            actions.onToggleFold(section.id)
        },
        modifier = dropModifier,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (waiting > 0) {
                    NeedsYouCountBadge(count = waiting)
                }
                val name = section.name
                if (name != null) {
                    CategoryOptionsButton(
                        name = name,
                        names = names,
                        onRename = { actions.onRenameCategory(name) },
                        onMove = { step -> actions.onMoveCategory(name, step) },
                        onDelete = { actions.onDeleteCategory(name) },
                    )
                }
            }
        },
    )
}

@Composable
private fun BotsList(
    state: BotsUiState,
    isSearching: Boolean,
    hiddenBots: List<BotProfile>,
    matchingHiddenBots: List<BotProfile>,
    showHiddenBots: Boolean,
    onToggleHidden: () -> Unit,
    motionAllowed: Boolean,
    onOpen: (BotProfile) -> Unit,
    actions: BotMenuActions,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
    groupSection: BotsHomeGroupSectionData,
    bottomPadding: Dp,
) {
    val hasPinnedBand = !isSearching &&
        state.shown.any { it.isPinned } &&
        state.shown.any { !it.isPinned }
    LazyColumn(
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxSize()
            .conduitSoftEdgeFade(top = 10.dp, bottom = 20.dp),
    ) {
        if (isSearching && state.shown.isEmpty() && matchingHiddenBots.isEmpty()) {
            item(key = "search:empty") {
                Text(
                    text = tr("No bots match"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConduitColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 24.dp),
                )
            }
        } else if (isSearching) {
            items(state.shown, key = { it.name }) { bot ->
                BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
            }
        } else if (hasPinnedBand) {
            val pinned = state.shown.filter { it.isPinned }
            val rest = state.shown.filterNot { it.isPinned }
            item(key = "list:band:pinned") {
                BotsHomeBandLabel(
                    text = tr("Pinned"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 2.dp),
                )
            }
            items(pinned, key = { "pinned:${it.name}" }) { bot ->
                BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
            }
            val restSections = if (state.sections != null) {
                BotCategories.sections(rest, state.categoryOrder) { it.category?.name }
            } else {
                null
            }
            if (restSections != null) {
                restSections.forEach { section ->
                    item(key = "h:${section.id}") {
                        CategoryHeading(section = section, state = state, actions = actions)
                    }
                    if (section.id !in state.folded) {
                        items(section.items, key = { "${section.id}/${it.name}" }) { bot ->
                            BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
                        }
                    }
                }
            } else {
                item(key = "list:band:all") {
                    BotsHomeBandLabel(
                        text = tr("All bots"),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = ConduitSpacing.ScreenHorizontal,
                                end = ConduitSpacing.ScreenHorizontal,
                                top = 8.dp,
                                bottom = 2.dp,
                            ),
                    )
                }
                items(rest, key = { "rest:${it.name}" }) { bot ->
                    BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
                }
            }
        } else {
            val sections = state.sections
            if (sections == null) {
                items(state.shown, key = { it.name }) { bot ->
                    BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
                }
            } else {
                sections.forEach { section ->
                    item(key = "h:${section.id}") {
                        CategoryHeading(section = section, state = state, actions = actions)
                    }
                    if (section.id !in state.folded) {
                        items(section.items, key = { "${section.id}/${it.name}" }) { bot ->
                            BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
                        }
                    }
                }
            }
        }

        if (isSearching && matchingHiddenBots.isNotEmpty()) {
            items(matchingHiddenBots, key = { "search-hidden:${it.name}" }) { bot ->
                Box(Modifier.alpha(0.6f)) {
                    BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
                }
            }
        } else if (!isSearching && hiddenBots.isNotEmpty()) {
            item(key = "list:hidden:disclosure") {
                HiddenBotsDisclosureRow(
                    count = hiddenBots.size,
                    expanded = showHiddenBots,
                    onToggle = onToggleHidden,
                )
            }
            if (showHiddenBots) {
                items(hiddenBots, key = { "hidden:${it.name}" }) { bot ->
                    Box(Modifier.alpha(0.6f)) {
                        BotRow(bot = bot, state = state, onOpen = onOpen, menuCallbacks = menuCallbacks, workUi = workUi)
                    }
                }
            }
        }

        // Inline Group Chats section directly below the bots in List mode as well.
        groupChatsItems(
            section = groupSection,
            isListMode = true,
            largeFontScale = false,
            motionAllowed = motionAllowed,
        )
    }
}

/**
 * Compact list row matching iOS `BotsHomeListRow` (`Conduit/Views/V2/BotsHomeList.swift:131-254`):
 * ringed `BotFace` honoring `AppearanceSettings.faceStyle`, whole bot name + pin + relative time,
 * active status line (colored dot + status label) or last message preview, and trailing NeedsYou count badge.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotRow(
    bot: BotProfile,
    state: BotsUiState,
    onOpen: (BotProfile) -> Unit,
    menuCallbacks: BotContextMenuCallbacks,
    workUi: BotsHomeWorkUi,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val botName = botDisplayName(bot)
    val opening = state.opening == bot.name
    val activeStatus = state.statuses[bot.name]?.takeIf { it != BotPortraitStatus.Idle }
    val botColor = remember(bot.shownColor, bot.starterFace, ConduitColors.Accent) {
        botColorOf(bot.shownColor)
            ?: bot.faceLook?.let { toColor(it.rgb) }
            ?: ConduitColors.Accent
    }
    var menuExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val cardShape = RoundedCornerShape(18.dp)
    val cornerRatio = AppearanceSettings.faceStyle.cornerRatio
    val attentionColor = ConduitColors.Attention
    val auraColor = ConduitColors.Aura
    val accentColor = ConduitColors.Accent

    Box(modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
                .clip(cardShape)
                .background(ConduitColors.CardFill, cardShape)
                .border(0.5.dp, ConduitColors.CardStroke, cardShape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.10f)),
                    onClick = {
                        Haptics.tap(view)
                        onOpen(bot)
                    },
                    onLongClick = {
                        Haptics.longPress(view)
                        menuExpanded = true
                    },
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier.size(50.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (activeStatus != null) {
                        val ringColor = when (activeStatus) {
                            is BotPortraitStatus.NeedsYou -> attentionColor
                            is BotPortraitStatus.Working, is BotPortraitStatus.Replying -> auraColor
                            is BotPortraitStatus.InRooms -> accentColor
                            else -> botColor
                        }
                        val ringWidth = if (activeStatus is BotPortraitStatus.NeedsYou) 2.dp else 1.5.dp
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .clearAndSetSemantics {},
                        ) {
                            val facePx = 44.dp.toPx()
                            val visibleStrokePx = ringWidth.toPx()
                            val overlapPx = 0.5f
                            val ringSide = facePx + visibleStrokePx - overlapPx
                            val topLeft = Offset((size.width - ringSide) / 2f, (size.height - ringSide) / 2f)
                            val radius = (facePx * cornerRatio + (visibleStrokePx - overlapPx) / 2f).coerceAtLeast(0f)
                            drawRoundRect(
                                color = ringColor,
                                topLeft = topLeft,
                                size = Size(ringSide, ringSide),
                                cornerRadius = CornerRadius(radius, radius),
                                style = Stroke(width = visibleStrokePx + overlapPx),
                            )
                        }
                    }
                    BotFace(bot = bot, size = 44.dp, picture = state.pictures[bot.name])
                }
                if (activeStatus is BotPortraitStatus.NeedsYou) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-3).dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Background)
                            .padding(1.5.dp),
                    ) {
                        NeedsYouCountBadge(count = activeStatus.count)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = botName,
                            color = ConduitColors.TextPrimary,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (bot.isPinned) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = tr("Pinned"),
                                tint = ConduitColors.TextPrimary.copy(alpha = 0.35f),
                                modifier = Modifier
                                    .padding(start = 6.dp)
                                    .size(13.dp),
                            )
                        }
                    }
                    BotsListTime.label(bot.lastActivity)?.let { time ->
                        Text(
                            text = time,
                            color = ConduitColors.TextSecondary,
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            maxLines = 1,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val visual = activeStatus?.let { botStatusVisual(it) }
                    if (activeStatus != null && visual != null) {
                        val orbState = ConduitOrb.stateForPortrait(activeStatus)
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            when {
                                orbState != null -> ConduitOrb(
                                    state = orbState,
                                    displaySize = 12.dp,
                                    moving = false,
                                )
                                activeStatus !is BotPortraitStatus.NeedsYou -> Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(visual.tint)
                                        .clearAndSetSemantics {},
                                )
                            }
                            Text(
                                text = visual.label,
                                color = visual.tint,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        val preview = bot.canonicalSession?.preview?.let(BotWorkTextRender::plainPreview).orEmpty()
                            .ifEmpty { bot.profileDescription.trim() }
                            .ifEmpty { " " }
                        Text(
                            text = preview,
                            color = ConduitColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (activeStatus is BotPortraitStatus.NeedsYou) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    workUi.onStatusTap(bot, activeStatus)
                                },
                        ) {
                            NeedsYouCountBadge(count = activeStatus.count)
                        }
                    }
                }
            }
            if (opening) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(20.dp),
                    strokeWidth = 2.dp,
                    color = ConduitColors.Accent,
                )
            }
        }

        BotContextDropdownMenu(
            bot = bot,
            expanded = menuExpanded,
            onDismiss = { menuExpanded = false },
            callbacks = menuCallbacks,
        )
    }
}

/** When a bot last talked as a chat list says it: now, 14m, 3h, Yesterday, a weekday, else the date (iOS `BotsHomeListTime`). */
object BotsListTime {
    /** Hermes' `last_active`, in seconds or milliseconds; null when unset. */
    fun millis(lastActive: Double?): Long? {
        if (lastActive == null || lastActive <= 0) return null
        return if (lastActive > 10_000_000_000.0) lastActive.toLong() else (lastActive * 1000).toLong()
    }

    fun label(lastActive: Double?, nowMillis: Long = System.currentTimeMillis()): String? {
        val at = millis(lastActive) ?: return null
        val seconds = (nowMillis - at) / 1000
        if (seconds < 60) return "now"
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
        fun sameDay(a: Calendar, b: Calendar) =
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        if (seconds < 12 * 3600 || sameDay(then, now)) {
            return if (seconds < 3600) "${maxOf(seconds, 60) / 60}m" else "${seconds / 3600}h"
        }
        val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (sameDay(then, yesterday)) return tr("Yesterday")
        return if (seconds < 6 * 86_400) {
            SimpleDateFormat("EEE", Locale.getDefault()).format(Date(at))
        } else {
            SimpleDateFormat("M/d", Locale.getDefault()).format(Date(at))
        }
    }
}

/** A bot's face: its picture when it has one, else its starter face on its color (iOS `BotMonogramView`). */
@Composable
internal fun BotFace(
    bot: BotProfile,
    size: Dp,
    modifier: Modifier = Modifier,
    picture: ImageBitmap? = null,
    /** The picture's file where a moving one plays; rows and pickers leave it out and stay still. */
    moving: ByteArray? = null,
) {
    val face = bot.faceLook
    val label = botDisplayName(bot)
    val background = botColorOf(bot.shownColor) ?: face?.let { toColor(it.rgb) } ?: ConduitColors.SurfaceVariant
    Box(
        modifier = modifier
            .size(size)
            .clip(botFaceShape())
            .then(if (picture == null) Modifier.background(background) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (picture != null) {
            BotPicture(picture, moving, contentDescription = label)
        } else if (face != null) {
            Canvas(Modifier.fillMaxSize()) { drawStarterFace(face) }
        } else {
            Text(
                label.take(1).uppercase(),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.42f).sp,
            )
        }
    }
}

/** iOS `StarterFaceView`: a robot head drawn on a 100-unit square (Services/StarterFaces.swift). */
internal fun DrawScope.drawStarterFace(face: StarterFace) {
    val unit = minOf(this.size.width, this.size.height) / 100f
    val head = toColor(face.headRgb)
    val ink = toColor(face.inkRgb)
    fun rounded(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color) = drawRoundRect(
        color = color,
        topLeft = Offset(x * unit, y * unit),
        size = Size(w * unit, h * unit),
        cornerRadius = CornerRadius(r * unit),
    )
    fun circle(x: Float, y: Float, r: Float, color: Color) =
        drawCircle(color, radius = r * unit, center = Offset(x * unit, y * unit))

    val width = if (face.head == StarterFace.Head.Wide) 54f else 46f
    val height = 40f
    val x = 50f - width / 2
    val y = 34f
    when (face.antenna) {
        StarterFace.Antenna.None -> Unit
        StarterFace.Antenna.Pair -> {
            drawLine(head, Offset(43 * unit, (y + 1) * unit), Offset(38 * unit, (y - 10) * unit), 3.4f * unit, StrokeCap.Round)
            drawLine(head, Offset(57 * unit, (y + 1) * unit), Offset(62 * unit, (y - 10) * unit), 3.4f * unit, StrokeCap.Round)
        }
        StarterFace.Antenna.Ball -> {
            drawLine(head, Offset(50 * unit, y * unit), Offset(50 * unit, (y - 9) * unit), 3.2f * unit, StrokeCap.Round)
            circle(50f, y - 12, 4f, head)
        }
        StarterFace.Antenna.Nub -> rounded(46f, y - 6, 8f, 8f, 2.5f, head)
    }
    if (face.bolts) {
        rounded(x - 5, y + 12, 8f, 16f, 3.5f, ink)
        rounded(x + width - 3, y + 12, 8f, 16f, 3.5f, ink)
    }
    rounded(x, y, width, height, if (face.head == StarterFace.Head.Round) 18f else 13f, head)

    val eyeY = y + height / 2 + 1
    val gap = if (face.eyes == StarterFace.Eyes.WideDots) 11f else 8.5f
    when (face.eyes) {
        StarterFace.Eyes.Dots, StarterFace.Eyes.WideDots -> {
            circle(50 - gap, eyeY, 4.6f, ink)
            circle(50 + gap, eyeY, 4.6f, ink)
        }
        StarterFace.Eyes.Pills -> {
            rounded(50 - gap - 3.6f, eyeY - 6, 7.2f, 12f, 3.6f, ink)
            rounded(50 + gap - 3.6f, eyeY - 6, 7.2f, 12f, 3.6f, ink)
        }
        StarterFace.Eyes.BigDots -> {
            circle(50 - gap - 0.5f, eyeY, 6f, ink)
            circle(50 + gap + 0.5f, eyeY, 6f, ink)
            circle(50 - gap + 1.5f, eyeY - 2, 1.7f, Color.White)
            circle(50 + gap + 2.5f, eyeY - 2, 1.7f, Color.White)
        }
    }
}

internal fun toColor(rgb: Triple<Double, Double, Double>): Color =
    Color(rgb.first.toFloat(), rgb.second.toFloat(), rgb.third.toFloat())

/** A bot's color from ui_meta: a hex or an `hsl(...)` string as Desktop writes it; null when it is neither. */
internal fun botColorOf(raw: String?): Color? {
    val css = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val rgb = app.conduit.android.data.BotAvatarColor.rgb(css) ?: return null
    return Color(rgb.red.toFloat(), rgb.green.toFloat(), rgb.blue.toFloat())
}

/** A bot's color from ui_meta: `#rrggbb` or `rrggbb`; null when it isn't one. */
internal fun parseHexColor(raw: String?): Color? {
    val hex = raw?.trim()?.removePrefix("#") ?: return null
    val digits = if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex
    if (digits.length != 6) return null
    val value = digits.toLongOrNull(16) ?: return null
    return Color(0xFF000000 or value)
}

/** What dropping [moved] on [key] does: before another portrait, or filed under a heading (Other takes it out). */
private fun dropPortrait(viewModel: BotsViewModel, state: BotsUiState, moved: String, key: String?) {
    when (val drop = BotDrop.of(key) ?: return) {
        is BotDrop.Before -> viewModel.moveBot(moved, drop.bot, state.shown.map { it.name })
        is BotDrop.File -> {
            val bot = state.roster.firstOrNull { it.name == moved } ?: return
            val (found, name) = BotDrop.categoryFor(drop.sectionId, state.sections)
            if (found) viewModel.fileBot(bot, name)
        }
    }
}
