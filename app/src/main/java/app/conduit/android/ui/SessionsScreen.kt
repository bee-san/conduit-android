package app.conduit.android.ui

import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pending
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.conduit.android.ConduitApp
import app.conduit.android.computer.DesktopOffer
import app.conduit.android.data.AppLanguages
import app.conduit.android.data.BotCategoryOps
import app.conduit.android.data.BotOrderSync
import app.conduit.android.data.BotPortraitStatus
import app.conduit.android.data.BotWorkFeed
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.CategorizedChats
import app.conduit.android.data.ChatCategories
import app.conduit.android.data.CombinedDashboard
import app.conduit.android.data.CombinedWait
import app.conduit.android.data.DashboardMark
import app.conduit.android.data.ChatListSections
import app.conduit.android.data.ChatMutes
import app.conduit.android.data.FeedDots
import app.conduit.android.data.FeedsState
import app.conduit.android.data.HermesInboxState
import app.conduit.android.data.HermesInboxStore
import app.conduit.android.data.NotifierPluginCapabilities
import app.conduit.android.data.InstallationId
import app.conduit.android.data.NeedsYouItem
import app.conduit.android.data.NeedsYouKind
import app.conduit.android.data.NeedsYouStore
import app.conduit.android.data.ProfileConfigSchema
import app.conduit.android.data.ProfileSettingsPage
import app.conduit.android.data.SessionManagement
import app.conduit.android.data.SessionSource
import app.conduit.android.data.SessionSubtitle
import app.conduit.android.data.SessionsFilter
import app.conduit.android.data.SettingsDestination
import app.conduit.android.data.SettingsLandingController
import app.conduit.android.data.chatSource
import app.conduit.android.data.distinctWaits
import app.conduit.android.launch.ShortcutInboxLocalState
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.launch.ShortcutSendRuntime
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.ProjectSummary
import app.conduit.android.proto.SessionSummary
import app.conduit.android.push.PushPairingClient
import app.conduit.android.ui.orbs.ConduitOrb
import app.conduit.android.ui.orbs.OrbState
import app.conduit.android.ui.theme.AccentChoice
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.BottomActionMode
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSourceCircle
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.ConduitUnreadDot
import app.conduit.android.ui.theme.CustomAccentColorPick
import app.conduit.android.ui.theme.LocalShellBottomChrome
import app.conduit.android.ui.theme.NeedsYouCountBadge
import app.conduit.android.ui.theme.NeedsYouDot
import app.conduit.android.ui.theme.ProfileGlowAssignment
import app.conduit.android.ui.theme.ProfileGlowColors
import app.conduit.android.ui.theme.ProfileGlowRgb
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.SettingsBottomClearance
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.ShellBottomChrome
import app.conduit.android.ui.theme.V2CapsuleTabBar
import app.conduit.android.ui.theme.V2Tab
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.update.AppRelease
import app.conduit.android.update.AppUpdateController
import app.conduit.android.update.UpdateState
import app.conduit.android.update.hasPendingUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val EMPTY_INBOX_STATE_FLOW = MutableStateFlow(HermesInboxState())
private val EMPTY_FEEDS_STATE_FLOW = MutableStateFlow(FeedsState())
private val EMPTY_GROUP_FLOW = MutableStateFlow(emptyList<CombinedDashboard>())
private val EMPTY_WAITS_FLOW = MutableStateFlow(emptyList<CombinedWait>())

private val INFO_KEY_TO_DESTINATION: Map<String, SettingsDestination> = mapOf(
    "help" to SettingsDestination.HELP_PRIVACY, "diagnostics" to SettingsDestination.DIAGNOSTICS,
    "connection" to SettingsDestination.CONNECTION, "desktop" to SettingsDestination.CONDUIT_DESKTOP,
    "calls" to SettingsDestination.CALLS, "health" to SettingsDestination.HEALTH,
    "phone" to SettingsDestination.PHONE, "location" to SettingsDestination.LOCATION,
    "shortcuts" to SettingsDestination.SHORTCUT_INBOX, "screen-question" to SettingsDestination.SCREEN_QUESTION,
    "mini-apps" to SettingsDestination.MINI_APPS, "skills" to SettingsDestination.CAPABILITIES,
    "vault" to SettingsDestination.CREDENTIAL_VAULT, "directory" to SettingsDestination.BOT_DIRECTORY,
    "permissions" to SettingsDestination.PERMISSIONS,
    "appearance" to SettingsDestination.APPEARANCE, "updates" to SettingsDestination.UPDATES,
    "setup" to SettingsDestination.CONNECTION_SETUP, "dashboards" to SettingsDestination.SAVED_DASHBOARDS,
)
private val DESTINATION_TO_INFO_KEY = INFO_KEY_TO_DESTINATION.entries.associate { (k, v) -> v to k }

/** Local UI refinement over [SessionsFilter] for Pinned and Unread slices without altering the ViewModel. */
internal enum class LocalChatFilter(private val labelEn: String) {
    None(""),
    Pinned("Pinned"),
    Unread("Needs you"),
    ;

    val label: String get() = tr(labelEn)
}

/**
 * Main V2 App Shell, Chats tab (`V2ChatsView`), and Settings Hub (`SettingsHome`),
 * built on floating glass chrome (`ShellBottomChrome`, `V2CapsuleTabBar`,
 * `V2ProfileStrip`, `ConduitTopBar`, `ConduitSettingsCard`, `SettingsBadgeRow`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    connection: ConduitConnection,
    onOpenChat: (storedId: String, profile: String?) -> Unit,
    onNewChat: () -> Unit,
    onSignOut: () -> Unit,
    onProjects: () -> Unit = {},
    onPulse: () -> Unit = {},
    onPulseSettings: () -> Unit = onPulse,
    onOpenInbox: () -> Unit = {},
    /** Opens one of the Inbox feeds' pages by its [FeedRoutes] route. */
    onOpenInboxPage: (route: String) -> Unit = {},
    socketState: SocketState = SocketState.Open,
    dashboardUrl: String = "",
    pushClient: PushPairingClient? = null,
    appUpdater: AppUpdateController? = null,
    /** A saved dashboard was opened: the app reloads on it. */
    onSwitched: () -> Unit = {},
    /** Add Dashboard: an empty sign-in opens over this screen; the open dashboard stays signed in until a new sign-in replaces it (#149). */
    onAddDashboard: () -> Unit = {},
    /** Opening a saved dashboard with no sign-in left: its sign-in replaces this screen (the switch already signed the open dashboard out). */
    onSignInForSavedDashboard: (() -> Unit)? = null,
    /** App-scoped reactive workstreams store; defaults to [ConduitApp.botWorkStore]. */
    botWorkStore: BotWorkStore? = null,
    /** App-scoped waiting/needs-you store; defaults to [ConduitApp.needsYouStore]. */
    needsYouStore: NeedsYouStore? = null,
    /** App-scoped scheduled-job Inbox store; defaults to [ConduitApp.hermesInboxStore]. */
    hermesInboxStore: HermesInboxStore? = null,
    /** Explicit override for `bot-workstreams` plugin capability; null derives from [ConduitConnection.pluginCapabilities]. */
    servesBotWorkstreams: Boolean? = null,
    /** Opens a workstream session directly (no approval-card scroll); falls back to [onOpenChat]. */
    onOpenWorkstreamSession: ((sessionId: String, profile: String) -> Unit)? = null,
    /** Opens a waiting chat from a portrait pill or Needs You row; falls back to [onOpenChat]. */
    onOpenNeedsYouChat: ((sessionId: String, profile: String) -> Unit)? = null,
    /** Opens a specific hosted group room by id; falls back to the Group Chats screen. */
    onOpenGroupRoom: ((roomId: String) -> Unit)? = null,
    /** Opens Edit Bot > Work settings for a bot profile (`profile`, `botName`). */
    onOpenBotWorkSettings: ((profile: String, botName: String) -> Unit)? = null,
    /** Opens a chat of another combined dashboard in place: its dashboard, stored id and profile. */
    onOpenFarChat: (dashboardId: String, sessionId: String, profile: String?) -> Unit = { _, _, _ -> },
    /** Opens a group room of another combined dashboard in place. */
    onOpenFarRoom: (dashboardId: String, roomId: String) -> Unit = { _, _ -> },
    onPairComputer: () -> Unit = {},
    /** Active Settings search landing controller shared with NavHost destinations (e.g. Pulse). */
    activeSettingsLanding: SettingsLandingController? = null,
    onSetSettingsLanding: ((SettingsDestination?, List<String>) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val stateHolder = rememberSaveableStateHolder()
    val tabLayout = AppearanceSettings.tabs
    var selectedTabToken by rememberSaveable { mutableStateOf(tabLayout.first().token) }
    val selectedTab = V2Tab.fromToken(selectedTabToken) ?: tabLayout.first()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var localFilterName by rememberSaveable { mutableStateOf(LocalChatFilter.None.name) }
    val localFilter = LocalChatFilter.entries.firstOrNull { it.name == localFilterName } ?: LocalChatFilter.None

    var profileSheetOpen by remember { mutableStateOf(false) }
    var needsYouSheetOpen by remember { mutableStateOf(false) }
    /** The one bot the sheet lists waits for; null lists every bot's, and unread chats. */
    var needsYouSheetBot by remember { mutableStateOf<BotProfile?>(null) }
    val prefsContext = LocalContext.current.applicationContext
    val collapsedSections = remember { mutableStateOf(ChatListSections.load(prefsContext)) }
    val profileSheetState = rememberModalBottomSheetState()
    val needsYouSheetState = rememberModalBottomSheetState()

    // Chat management dialogs
    var renameTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var reorderOpen by remember { mutableStateOf(false) }
    var categoryPrompt by remember { mutableStateOf<ChatCategoryPrompt?>(null) }

    // Settings & shell sub-screens
    var openSettingsPage by rememberSaveable { mutableStateOf<ProfileSettingsPage?>(null) }
    var openNotifications by rememberSaveable { mutableStateOf(false) }
    var openInfoPage by rememberSaveable { mutableStateOf<String?>(null) }
    var openVoice by rememberSaveable { mutableStateOf(false) }
    var openGroups by rememberSaveable { mutableStateOf(false) }
    var openWorkspace by rememberSaveable { mutableStateOf(false) }
    var workspaceInitialPath by rememberSaveable { mutableStateOf<String?>(null) }
    var openArtifacts by rememberSaveable { mutableStateOf(false) }
    var artifactsProfile by rememberSaveable { mutableStateOf<String?>(null) }
    /** The combined dashboard whose bot's artifacts are open; null for the one on screen. */
    var artifactsDashboard by rememberSaveable { mutableStateOf<String?>(null) }
    var openScheduledJobs by rememberSaveable { mutableStateOf(false) }
    var openAppLanguage by rememberSaveable { mutableStateOf(false) }
    var biometricOn by remember { mutableStateOf(viewModel.requiresBiometric()) }
    val updateState by (appUpdater?.state?.collectAsStateWithLifecycle() ?: remember { mutableStateOf<UpdateState>(UpdateState.Idle) })
    val hasAvailableUpdate by (appUpdater?.hasAvailableUpdate?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) })

    // Bots tab editors & modals
    var botEditorToken by rememberSaveable { mutableStateOf<String?>(null) }
    var botEditorDashboard by rememberSaveable { mutableStateOf<String?>(null) }
    val botEditor: BotEditorTarget? = botEditorToken?.let { token ->
        when {
            token == "__new__" -> BotEditorTarget.New
            token.startsWith("edit:") -> BotEditorTarget.Edit(token.removePrefix("edit:"))
            else -> null
        }
    }
    fun setBotEditor(target: BotEditorTarget?) {
        botEditorToken = when (target) {
            null -> null
            BotEditorTarget.New -> "__new__"
            is BotEditorTarget.Edit -> "edit:${target.name}"
        }
    }
    var botReorderOpen by remember { mutableStateOf(false) }
    var screenBot by remember { mutableStateOf<BotProfile?>(null) }
    var holdsBot by remember { mutableStateOf<BotProfile?>(null) }
    var botNotice by remember { mutableStateOf<String?>(null) }

    val botContext = LocalContext.current
    val appInstance = botContext.applicationContext as? ConduitApp
    val effectiveWorkStore = remember(botWorkStore, appInstance) {
        botWorkStore ?: appInstance?.botWorkStore
    }
    val effectiveNeedsYouStore = remember(needsYouStore, appInstance) {
        needsYouStore ?: appInstance?.needsYouStore
    }
    val combined = remember(appInstance) { appInstance?.let { app -> runCatching { app.combinedDashboards }.getOrNull() } }
    val group by (combined?.group ?: EMPTY_GROUP_FLOW).collectAsStateWithLifecycle()
    val farWaits by (combined?.waits ?: EMPTY_WAITS_FLOW).collectAsStateWithLifecycle()

    /**
     * The connection of the dashboard a bot is on. Null once that dashboard isn't connected any more:
     * its screen closes then, as this dashboard may have a bot of the same name.
     */
    fun linkOf(dashboardId: String?): ConduitConnection? =
        if (dashboardId == null) connection else group.firstOrNull { it.id == dashboardId }?.kept?.link
    val effectiveInboxStore = remember(hermesInboxStore, appInstance) {
        hermesInboxStore ?: appInstance?.let { app -> runCatching { app.hermesInboxStore }.getOrNull() }
    }
    val inboxState by (effectiveInboxStore?.state ?: EMPTY_INBOX_STATE_FLOW).collectAsStateWithLifecycle()
    val pluginCaps by connection.pluginCapabilities.collectAsStateWithLifecycle()
    val feedsStore = remember(appInstance) { appInstance?.let { app -> runCatching { app.feedsStore }.getOrNull() } }
    val feedSnapshot by (feedsStore?.state ?: EMPTY_FEEDS_STATE_FLOW).collectAsStateWithLifecycle()
    val feedsState = feedSnapshot.forSignedInDashboard(feedsStore)
    val inboxAvailable = inboxState.available || pluginCaps.servesFeeds
    val criticalOnlyFeeds by FeedDots.criticalOnly.collectAsStateWithLifecycle()
    val inboxScope = HermesInboxState.scopeKey(appInstance?.activeWorkDashboardScope(), state.currentProfile)
    val currentInbox = inboxState.takeIf { it.scope == inboxScope } ?: HermesInboxState()
    val inboxUnread = feedsState.dotUnread(criticalOnlyFeeds, scheduled = currentInbox.unreadCount)
    val noFeeds = !pluginCaps.servesFeeds && pluginCaps.state != NotifierPluginCapabilities.State.Unknown
    val inboxUnsupported = currentInbox.unsupported && noFeeds
    val unavailableTabs = buildSet {
        if (inboxUnsupported) add(V2Tab.INBOX)
        if (!pluginCaps.mayServe("pages")) add(V2Tab.PAGES)
    }
    val availablePlaces = availablePlaces(pluginCaps, unavailableTabs)
    val places = viewModel.placesFor(viewModel.activeDashboardId() ?: dashboardUrl, state.currentProfile)
    val opening = places.opening.takeIf { selectedTab == V2Tab.PLACES }
    val shownTab = opening?.tab ?: selectedTab
    // Where Conduit opens, and where Back from another tab returns.
    val firstTab = tabLayout.first(unavailableTabs)
    LaunchedEffect(selectedTab, unavailableTabs) {
        if (selectedTab in unavailableTabs) {
            selectedTabToken = firstTab.token
        }
    }
    val shortcutInbox = remember(appInstance) {
        appInstance?.let { app -> runCatching { app.shortcutInbox }.getOrNull() }
    }
    val shortcutSnapshotFlow = remember(shortcutInbox) {
        shortcutInbox?.localState?.snapshot ?: MutableStateFlow(ShortcutInboxLocalState.Snapshot())
    }
    val shortcutSnapshot by shortcutSnapshotFlow.collectAsStateWithLifecycle()
    val shortcutScope = remember(state.currentProfile, socketState, pluginCaps) {
        shortcutInbox?.activeScope()
    }
    LaunchedEffect(shortcutScope) {
        shortcutScope?.let { shortcutInbox?.loadLocalState(it) }
    }
    val localHasShortcutData = shortcutScope?.let { shortcutSnapshot.hasLocalData(it) } == true
    val showsShortcutInbox = pluginCaps.servesShortcutInbox || localHasShortcutData
    val phoneSyncPrefsFlow = remember(appInstance) {
        appInstance?.let { app -> runCatching { app.phoneSyncController.preferences }.getOrNull() }
            ?: MutableStateFlow(app.conduit.android.phone.PhoneSyncPreferences())
    }
    val phoneSyncPrefs by phoneSyncPrefsFlow.collectAsStateWithLifecycle()
    val showsPhoneSettings = pluginCaps.servesPhoneSync || phoneSyncPrefs.isOn
    val effectiveServesBotWorkstreams = servesBotWorkstreams ?: pluginCaps.servesBotWorkstreams
    val handleOpenWorkstream: (String, String) -> Unit = { sessionId, profile ->
        (onOpenWorkstreamSession ?: onOpenChat)(sessionId, profile)
    }
    val handleOpenNeedsYouChat: (String, String) -> Unit = { sessionId, profile ->
        (onOpenNeedsYouChat ?: onOpenChat)(sessionId, profile)
    }
    val handleOpenGroupRoom: (String) -> Unit = { roomId ->
        if (onOpenGroupRoom != null) {
            onOpenGroupRoom(roomId)
        } else {
            openGroups = true
        }
    }

    fun openFarWait(dashboardId: String, item: NeedsYouItem) {
        when (val action = BotsWorkstreamsLogic.resolveNeedsYouTap(item)) {
            is NeedsYouTapAction.OpenGroupRoom -> onOpenFarRoom(dashboardId, action.roomId)
            is NeedsYouTapAction.OpenChat -> onOpenFarChat(dashboardId, action.sessionId, action.profile)
            null -> Unit
        }
    }
    val openWait: (NeedsYouItem) -> Unit = { item ->
        when (val action = BotsWorkstreamsLogic.resolveNeedsYouTap(item)) {
            is NeedsYouTapAction.OpenGroupRoom -> handleOpenGroupRoom(action.roomId)
            // Both workstream waits and asked-questions have `revealsCard == false`
            // and open their target chat directly without scrolling to an approval card.
            is NeedsYouTapAction.OpenChat ->
                (if (action.isWorkstream) handleOpenWorkstream else handleOpenNeedsYouChat)(action.sessionId, action.profile)
            null -> Unit
        }
    }

    val botsVm: BotsViewModel = viewModel(
        key = "bots",
        factory = viewModelFactory {
            initializer {
                val app = botContext.applicationContext as ConduitApp
                BotsViewModel(
                    connection,
                    DeviceBotOrderStore(botContext),
                    orderSync = BotOrderSync(
                        request = { method, path, body ->
                            val profile = connection.savedCredentials()?.profile ?: "default"
                            app.connection.dashboardPluginRequest(method, path, profile, emptyList(), body)
                        },
                        installationId = { InstallationId.of(botContext) },
                        deviceName = Build.MODEL.orEmpty(),
                    ),
                    orderLedger = DeviceBotOrderLedger(botContext),
                    categoryStore = DeviceBotCategoryStore(botContext),
                    categorySync = BotOrderSync(
                        request = { method, path, body ->
                            val profile = connection.savedCredentials()?.profile ?: "default"
                            app.connection.dashboardPluginRequest(method, path, profile, emptyList(), body)
                        },
                        installationId = { InstallationId.of(botContext) },
                        deviceName = Build.MODEL.orEmpty(),
                        key = BotCategoryOps.SYNC_KEY,
                    ),
                    categoryLedger = DeviceBotCategoryLedger(botContext),
                    workFeed = { bot ->
                        app.connection.dashboardPluginRequest("GET", BotWorkFeed.PATH, bot, emptyList(), null)
                    },
                    pictureStore = app.botPictureStore,
                    botWorkStore = effectiveWorkStore ?: app.botWorkStore,
                    needsYouStore = effectiveNeedsYouStore ?: app.needsYouStore,
                    dashboardIdProvider = { app.activeWorkDashboardScope() },
                    servesBotWorkstreamsProvider = { servesBotWorkstreams ?: connection.servesBotWorkstreams },
                    onBotsIndexed = { bots -> app.chatShortcuts.updateBots(bots) },
                    rosterCache = app.chatCache,
                    rosterDashboard = { (connection.savedCredentials() ?: app.credentialStore.load())?.baseUrl },
                    group = combined?.group,
                    groupOrderStore = DeviceBotOrderStore(botContext, DeviceBotOrderStore.COMBINED_KEY),
                    botsOf = { kept -> farBotsViewModel(app, kept) },
                    onBotDeleted = app.chatCategories::forgetProfile,
                    lastReply = { stored, profile -> ShortcutSendRuntime.lastReply(app.connection, stored, profile) },
                    sendToChat = { stored, text -> sendAskToChat(app.dashboardRegistry.activeId(), stored, text) },
                )
            }
        },
    )

    val botsState by botsVm.state.collectAsStateWithLifecycle()
    val profilePictures = rememberBotPictures(
        { name -> connection.botAvatar(name) },
        (botContext.applicationContext as? ConduitApp)?.botPictureStore,
    )
    val botsByName = remember(botsState.roster) { botsState.roster.associateBy { it.name } }
    val stripProfiles = remember(state.profiles, state.currentProfile, botsState.order.names) {
        orderProfilesForStrip(
            profiles = state.profiles.ifEmpty { listOf(state.currentProfile) },
            customOrder = botsState.order.names,
        )
    }
    val activeBot = botsByName[state.currentProfile]
        ?: if (BotMode.isDefaultProfile(state.currentProfile)) {
            botsState.roster.firstOrNull { it.isDefault || BotMode.isDefaultProfile(it.name) }
        } else {
            null
        }
    val activePicture = botsState.pictures[state.currentProfile]
        ?: profilePictures.pictures[state.currentProfile]
        ?: activeBot?.let { botsState.pictures[it.name] ?: profilePictures.pictures[it.name] }
    val activeDashboardName = viewModel.savedDashboards()
        .firstOrNull { it.id == viewModel.activeDashboardId() }
        ?.displayName
        .orEmpty()

    // Inline Projects shelf for V2ChatsView: cached per profile & debounced so rapid profile
    // switches do not flood `projects.tree` RPCs.
    val projectsByProfile = remember(dashboardUrl) { mutableStateMapOf<String, List<ProjectSummary>>() }
    val projects = projectsByProfile[state.currentProfile].orEmpty()
    LaunchedEffect(state.currentProfile, socketState) {
        if (socketState != SocketState.Open) return@LaunchedEffect
        val targetProfile = state.currentProfile
        if (projectsByProfile.containsKey(targetProfile)) return@LaunchedEffect
        delay(180L)
        val fetched = try {
            connection.projects(targetProfile).filterNot { it.isHome }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (fetched != null) {
            projectsByProfile[targetProfile] = fetched
        }
    }

    val activeAvatarGlow by produceState<ProfileGlowRgb?>(
        initialValue = null,
        key1 = state.currentProfile,
        key2 = activePicture,
    ) {
        val img = activePicture
        value = if (img == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching {
                    ProfileGlowColors.extractPalette(img.asAndroidBitmap()).firstOrNull()
                }.getOrNull()
            }
        }
    }
    val botGlowHex = remember(activeBot) {
        val raw = if (activeBot != null && !activeBot.isDefault && !BotMode.isDefaultProfile(activeBot.name)) {
            activeBot.shownColor
        } else {
            activeBot?.appearanceColor
        }
        raw?.let { css ->
            botColorOf(css)?.let { color ->
                ProfileGlowRgb(color.red.toDouble(), color.green.toDouble(), color.blue.toDouble()).hex
            } ?: css
        }
    }
    val backdropGlowTint = ProfileGlowAssignment.resolveGlowColor(
        pickedHex = null,
        assignedFromAvatar = activeAvatarGlow,
        botColorHex = botGlowHex,
        fallbackAccent = ConduitColors.Accent,
    )

    // Needs-you aggregate across NeedsYouStore items, bots without /waiting rows, and unread chats.
    val fallbackNeedsYouFlow = remember { MutableStateFlow<List<NeedsYouItem>>(emptyList()) }
    val needsYouItems by (effectiveNeedsYouStore?.items ?: fallbackNeedsYouFlow).collectAsStateWithLifecycle()
    val waitsLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(needsYouSheetOpen, socketState, stripProfiles, effectiveNeedsYouStore, pluginCaps.servesWaitingList) {
        if (socketState != SocketState.Open) return@LaunchedEffect
        val store = effectiveNeedsYouStore ?: return@LaunchedEffect
        if (!pluginCaps.servesWaitingList) return@LaunchedEffect
        val api = connection.needsYouApi() ?: return@LaunchedEffect
        // Read while on screen: a wait that ran out, or was answered elsewhere, says nothing to a phone that isn't
        // in its chat (iOS `runNeedsYouPoll`).
        waitsLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val scopeId = appInstance?.activeWorkDashboardScope() ?: store.currentDashboardId()
                for (profile in stripProfiles) {
                    try {
                        val listed = api.fetchWaiting(profile)
                        if (listed != null) store.apply(listed, profile = profile, dashboardId = scopeId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Keep last known waits on transient failure.
                    }
                }
                store.forgetProfilesOtherThan(stripProfiles.toSet())
                delay(NEEDS_YOU_POLL_MS)
            }
        }
    }
    // One Hermes saved at two addresses lists a wait on both: it shows once, as this dashboard's.
    val otherWaits = remember(farWaits, needsYouItems) { distinctWaits(farWaits, here = needsYouItems) }
    val uncoveredNeedsYouBots = remember(needsYouItems, botsState.statuses) {
        BotsWorkstreamsLogic.uncoveredNeedsYouBots(needsYouItems, botsState.statuses)
    }
    val unreadSessions = remember(state.sessions) {
        state.sessions.filter { it.unread == true }
    }
    val totalNeedsYou = remember(needsYouItems, botsState.statuses, unreadSessions, otherWaits) {
        BotsWorkstreamsLogic.totalNeedsYouCount(needsYouItems, botsState.statuses, unreadSessions.size) + otherWaits.size
    }

    // Chats > All: the combined group's every profile. Picking a profile goes back to its own list.
    var allChatsPicked by rememberSaveable { mutableStateOf(false) }
    val allChatsVm: CombinedChatsViewModel? = if (allChatsPicked && combined != null && group.isNotEmpty()) {
        viewModel(
            key = "combined-chats",
            factory = viewModelFactory {
                initializer {
                    CombinedChatsViewModel(
                        group = combined.group,
                        workOf = { member -> if (member.kept == null) effectiveWorkStore else member.kept.botWork },
                        onCleared = { member, chat, gone ->
                            if (member.kept == null) viewModel.onChatCleared(chat.profile, chat.session.id, gone)
                            val dashboard = member.link.savedCredentials()?.baseUrl
                            if (gone && dashboard != null) appInstance?.chatCache?.removeTranscript(dashboard, chat.profile, chat.session.id)
                        },
                        onDeleted = { chat ->
                            appInstance?.chatCategories?.forgetChat(chat.session.pinIds, chat.profile, chat.mark.dashboardId)
                        },
                    )
                }
            },
        )
    } else {
        null
    }
    var renameFarTarget by remember { mutableStateOf<CombinedChat?>(null) }
    var deleteFarTarget by remember { mutableStateOf<CombinedChat?>(null) }

    fun perform(session: SessionSummary, action: SessionAction) {
        when (action) {
            SessionAction.Rename -> renameTarget = session
            SessionAction.Pin, SessionAction.Unpin -> viewModel.togglePin(session)
            SessionAction.ReorderPinned -> reorderOpen = true
            SessionAction.MarkDone -> viewModel.setDone(session, done = true)
            SessionAction.MarkNotDone -> viewModel.setDone(session, done = false)
            SessionAction.Unmute -> viewModel.setChatMute(listOf(session), null)
            SessionAction.MuteFifteenMinutes -> viewModel.setChatMute(listOf(session), ChatMutes.Duration.FIFTEEN_MINUTES)
            SessionAction.MuteOneHour -> viewModel.setChatMute(listOf(session), ChatMutes.Duration.ONE_HOUR)
            SessionAction.MuteOneDay -> viewModel.setChatMute(listOf(session), ChatMutes.Duration.ONE_DAY)
            SessionAction.MuteUntilUnmuted -> viewModel.setChatMute(listOf(session), ChatMutes.Duration.UNTIL_UNMUTED)
            SessionAction.Category -> categoryPrompt = ChatCategoryPrompt.File(session)
            SessionAction.Archive -> viewModel.archive(session)
            SessionAction.Delete -> deleteTarget = session
        }
    }

    val openPage = openSettingsPage
    val editorBots = botsVm.on(botEditorDashboard)
    val editorLink = linkOf(botEditorDashboard)
    val editor = botEditor.takeIf { editorBots != null && editorLink != null }
    val artifactsLink = linkOf(artifactsDashboard).takeIf { openArtifacts }
    val sessionsScope = rememberCoroutineScope()
    var localSettingsLanding by remember { mutableStateOf<SettingsLandingController?>(null) }
    val currentSettingsLanding = if (onSetSettingsLanding != null) activeSettingsLanding else localSettingsLanding
    fun setSettingsLanding(destination: SettingsDestination?, anchors: List<String>) {
        if (onSetSettingsLanding != null) {
            onSetSettingsLanding(destination, anchors)
        } else {
            localSettingsLanding?.cancel()
            localSettingsLanding = if (destination != null && anchors.isNotEmpty()) {
                SettingsLandingController(destination, anchors, sessionsScope)
            } else {
                null
            }
        }
    }

    var settingsConfigSchema by remember(dashboardUrl, state.currentProfile) {
        mutableStateOf(ProfileConfigSchema())
    }
    LaunchedEffect(selectedTab, dashboardUrl, state.currentProfile, socketState) {
        if (selectedTab != V2Tab.SETTINGS || socketState != SocketState.Open) return@LaunchedEffect
        if (!settingsConfigSchema.isEmpty) return@LaunchedEffect
        settingsConfigSchema = try {
            connection.profileConfigSchema()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ProfileConfigSchema()
        }
    }
    val hasSubscreen = editor != null ||
        botReorderOpen ||
        openGroups ||
        openVoice ||
        (openNotifications && pushClient != null) ||
        openWorkspace ||
        artifactsLink != null ||
        openScheduledJobs ||
        openAppLanguage ||
        openInfoPage != null ||
        openPage != null

    LaunchedEffect(hasSubscreen) {
        if (!hasSubscreen && currentSettingsLanding?.page != SettingsDestination.PULSE) {
            setSettingsLanding(null, emptyList())
        }
    }

    val activeSubscreenDestination: SettingsDestination? = when {
        editor != null -> SettingsDestination.PROFILE
        openVoice -> SettingsDestination.VOICE
        openNotifications && pushClient != null -> SettingsDestination.NOTIFICATIONS
        openWorkspace -> SettingsDestination.WORKSPACE_FILES
        artifactsLink != null -> SettingsDestination.ARTIFACTS
        openScheduledJobs -> SettingsDestination.SCHEDULED_JOBS
        openAppLanguage -> SettingsDestination.APP_LANGUAGE
        openInfoPage != null -> INFO_KEY_TO_DESTINATION[openInfoPage]
        openPage == ProfileSettingsPage.CHAT -> SettingsDestination.CHAT
        openPage == ProfileSettingsPage.MODEL -> SettingsDestination.MODEL
        openPage == ProfileSettingsPage.MEMORY -> SettingsDestination.MEMORY
        openPage == ProfileSettingsPage.WORKSPACE -> SettingsDestination.WORKSPACE_SAFETY
        openPage == ProfileSettingsPage.ADVANCED -> SettingsDestination.ADVANCED
        else -> null
    }

    fun openSettingsDestination(destination: SettingsDestination, anchors: List<String>) {
        setSettingsLanding(destination, anchors)
        DESTINATION_TO_INFO_KEY[destination]?.let { key ->
            openInfoPage = key
            return
        }
        when (destination) {
            SettingsDestination.CHAT -> openSettingsPage = ProfileSettingsPage.CHAT
            SettingsDestination.VOICE -> openVoice = true
            SettingsDestination.MODEL -> openSettingsPage = ProfileSettingsPage.MODEL
            SettingsDestination.PROFILE -> {
                val targetBot = activeBot?.name
                if (targetBot != null) {
                    botEditorDashboard = null
                    setBotEditor(BotEditorTarget.Edit(targetBot))
                } else {
                    profileSheetOpen = true
                }
            }
            SettingsDestination.MEMORY -> openSettingsPage = ProfileSettingsPage.MEMORY
            SettingsDestination.WORKSPACE_SAFETY -> openSettingsPage = ProfileSettingsPage.WORKSPACE
            SettingsDestination.ADVANCED -> openSettingsPage = ProfileSettingsPage.ADVANCED
            SettingsDestination.PULSE -> onPulseSettings()
            SettingsDestination.SCHEDULED_JOBS -> openScheduledJobs = true
            SettingsDestination.PROJECTS -> onProjects()
            SettingsDestination.WORKSPACE_FILES -> openWorkspace = true
            SettingsDestination.ARTIFACTS -> {
                artifactsDashboard = null
                openArtifacts = true
            }
            SettingsDestination.NOTIFICATIONS -> if (pushClient != null) openNotifications = true
            SettingsDestination.APP_LANGUAGE -> openAppLanguage = true
            else -> Unit
        }
    }

    // Return to the first tab when pressing Back from another root tab.
    fun leavePage() {
        if (opening != null) places.close() else selectedTabToken = firstTab.token
    }
    BackHandler(enabled = !hasSubscreen && (opening != null || selectedTab != firstTab)) { leavePage() }

    // Bots Home reads the bots' statuses when it shows; when another tab opens first, read them for the Chats strip.
    val shownBotNames = remember(botsState.roster) { shownNames(botsState.roster) }
    LaunchedEffect(shownBotNames, socketState, effectiveServesBotWorkstreams, pluginCaps.servesWaitingList) {
        if (firstTab != V2Tab.BOTS && socketState == SocketState.Open && botsState.roster.isNotEmpty()) {
            botsVm.refreshStatuses()
        }
    }

    // Dynamic trailing 56.dp action button following the V2 shell rule:
    // Voice on Bots/Settings/Pulse/Artifacts/Tasks, or New Chat when user switches to New Chat mode.
    val actionMode = when (selectedTab) {
        V2Tab.CHATS -> BottomActionMode.NEW_CHAT
        else -> BottomActionMode.VOICE
    }

    ConduitBackdrop(drifts = true, glowTint = backdropGlowTint) {
        CompositionLocalProvider(
            LocalSettingsLanding provides currentSettingsLanding?.takeIf {
                activeSubscreenDestination != null && it.page == activeSubscreenDestination
            },
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                editor != null && editorBots != null && editorLink != null -> {
                    BackHandler { setBotEditor(null) }
                    val editProfile = (editor as? BotEditorTarget.Edit)?.name
                    val editBotName = editProfile?.let { p ->
                        botsByName[p]?.botTitle?.takeIf { it.isNotBlank() } ?: p
                    }
                    BotEditorScreen(
                        viewModel = editorBots,
                        connection = editorLink,
                        target = editor,
                        onClose = { notice ->
                            setBotEditor(null)
                            botNotice = notice
                        },
                        onOpenChat = onOpenChat,
                        servesBotWorkSettings = botEditorDashboard == null && pluginCaps.servesBotWorkSettings &&
                            editProfile != null &&
                            onOpenBotWorkSettings != null,
                        onOpenWorkSettings = {
                            if (editProfile != null && editBotName != null) {
                                onOpenBotWorkSettings?.invoke(editProfile, editBotName)
                            }
                        },
                    )
                }
                botReorderOpen -> {
                    BackHandler { botReorderOpen = false }
                    BotReorderScreen(viewModel = botsVm, onBack = { botReorderOpen = false })
                }
                openGroups -> {
                    GroupChatsScreen(connection = connection, onBack = { openGroups = false })
                }
                openVoice -> {
                    BackHandler { openVoice = false }
                    VoiceSettingsScreen(onBack = { openVoice = false }, profile = state.currentProfile)
                }
                openNotifications && pushClient != null -> {
                    BackHandler { openNotifications = false }
                    PairingScreen(
                        pairing = pushClient,
                        profile = state.currentProfile,
                        onBack = { openNotifications = false },
                    )
                }
                openWorkspace -> {
                    BackHandler { openWorkspace = false; workspaceInitialPath = null }
                    WorkspaceScreen(
                        connection = connection,
                        profile = state.currentProfile,
                        initialPath = workspaceInitialPath,
                        onBack = { openWorkspace = false; workspaceInitialPath = null },
                        onOpenArtifacts = {
                            openWorkspace = false
                            workspaceInitialPath = null
                            if (selectedTab != V2Tab.ARTIFACTS) {
                                openArtifacts = true
                            }
                        },
                    )
                }
                artifactsLink != null -> {
                    fun closeArtifacts() {
                        openArtifacts = false
                        artifactsProfile = null
                        artifactsDashboard = null
                    }
                    BackHandler { closeArtifacts() }
                    // A kept dashboard's artifacts belong to that dashboard, as their pages' shortcuts do.
                    val artifactsFar = group.firstOrNull { it.id == artifactsDashboard }?.kept
                    CompositionLocalProvider(LocalFarDashboard provides artifactsFar) {
                        ArtifactsScreen(
                            connection = artifactsLink,
                            profile = artifactsProfile ?: state.currentProfile,
                            sessionIds = emptyList(),
                            chatFolder = null,
                            onBack = { closeArtifacts() },
                            onOpenFolder = { path ->
                                workspaceInitialPath = path
                                closeArtifacts()
                                openWorkspace = true
                            },
                            chatScoped = false,
                            // One bot's artifacts are its own dashboard's; the page itself lists the group's.
                            group = if (artifactsProfile == null) group else emptyList(),
                            showsFolder = artifactsDashboard == null,
                        )
                    }
                }
                openScheduledJobs -> {
                    BackHandler { openScheduledJobs = false }
                    Column(modifier = Modifier.fillMaxSize()) {
                        ConduitTopBar(
                            title = tr("Scheduled Jobs"),
                            subtitle = profileDisplayName(state.currentProfile, botsByName),
                            onBack = { openScheduledJobs = false },
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            ScheduledJobsScreen(
                                connection = connection,
                                hermesInboxStore = effectiveInboxStore,
                            )
                        }
                    }
                }
                openAppLanguage -> {
                    BackHandler { openAppLanguage = false }
                    AppLanguageSubpage(onBack = { openAppLanguage = false })
                }
                openInfoPage == "help" -> {
                    BackHandler { openInfoPage = null }
                    HelpPrivacyScreen(
                        profileName = profileDisplayName(state.currentProfile, botsByName),
                        onDeleteSavedChats = viewModel::deleteSavedChats,
                        onBack = { openInfoPage = null },
                    )
                }
                openInfoPage == "diagnostics" -> {
                    BackHandler { openInfoPage = null }
                    DiagnosticsScreen(onBack = { openInfoPage = null })
                }
                openInfoPage == "connection" -> {
                    BackHandler { openInfoPage = null }
                    ConnectionSettingsScreen(
                        server = dashboardUrl,
                        socketState = socketState,
                        onReconnect = { connection.savedCredentials()?.let { connection.resumeSaved(it) } },
                        onSignOut = { openInfoPage = null; onSignOut() },
                        onBack = { openInfoPage = null },
                        useBiometrics = if (BiometricAuth.isAvailable(botContext)) biometricOn else null,
                        onUseBiometrics = { biometricOn = it; viewModel.setRequireBiometric(it) },
                        cfClientId = connection.savedCredentials()?.cfClientId.orEmpty(),
                        cfHasSecret = connection.savedCredentials()?.cfClientSecret.orEmpty().isNotEmpty(),
                        onSaveCloudflareAccess = { id, secret -> viewModel.setCloudflareAccess(id, secret) },
                        onClearCloudflareAccess = { viewModel.clearCloudflareAccess() },
                        onPairComputer = onPairComputer,
                    )
                }
                openInfoPage == "desktop" -> ConduitDesktopScreen(
                    readDesktopSeen = { DesktopOffer.desktopSeen(connection.currentDashboardRequest()) },
                    connected = socketState == SocketState.Open,
                    onPairComputer = onPairComputer,
                    onBack = { openInfoPage = null },
                )
                openInfoPage == "calls" -> {
                    BackHandler { openInfoPage = null }
                    CallsSettingsScreen(
                        connection = connection,
                        onBack = { openInfoPage = null },
                        profile = state.currentProfile,
                        // Notifications renders above this page while it is open, so
                        // its Back returns here and Calls re-reads the paired gate.
                        onOpenNotifications = { if (pushClient != null) openNotifications = true },
                    )
                }
                openInfoPage == "health" -> {
                    BackHandler { openInfoPage = null }
                    HealthSettingsScreen(onBack = { openInfoPage = null })
                }
                openInfoPage == "permissions" -> {
                    BackHandler { openInfoPage = null }
                    PermissionsSettingsScreen(
                        onBack = { openInfoPage = null },
                        onOpenHealth = {
                            setSettingsLanding(null, emptyList())
                            openInfoPage = "health"
                        },
                    )
                }
                openInfoPage == "phone" -> {
                    BackHandler { openInfoPage = null }
                    PhoneSettingsScreen(
                        onBack = { openInfoPage = null },
                        pluginCapabilities = pluginCaps,
                    )
                }
                openInfoPage == "location" -> {
                    BackHandler { openInfoPage = null }
                    LocationSettingsScreen(onBack = { openInfoPage = null })
                }
                openInfoPage == "shortcuts" -> {
                    BackHandler { openInfoPage = null }
                    ShortcutInboxScreen(onBack = { openInfoPage = null })
                }
                openInfoPage == "screen-question" -> {
                    BackHandler { openInfoPage = null }
                    ScreenQuestionSettingsScreen(onBack = { openInfoPage = null })
                }
                openInfoPage == "mini-apps" -> {
                    BackHandler { openInfoPage = null }
                    MiniAppsSettingsScreen(onBack = { openInfoPage = null })
                }
                openInfoPage == "skills" -> {
                    BackHandler { openInfoPage = null }
                    CapabilitiesScreen(connection = connection, onBack = { openInfoPage = null })
                }
                openInfoPage == "vault" -> {
                    BackHandler { openInfoPage = null }
                    val vaultProfile = connection.dashboardProfile.collectAsStateWithLifecycle().value ?: state.currentProfile
                    val vault = remember(dashboardUrl, vaultProfile) {
                        connection.credentialVault(dashboardUrl, vaultProfile, (botContext.applicationContext as? ConduitApp)?.chatCache?.vaults)
                    }
                    vault?.let {
                        CredentialVaultScreen(
                            it, connection.reconnected, profileDisplayName(vaultProfile, botsByName),
                            onBack = { openInfoPage = null },
                        )
                    }
                }
                openInfoPage == "directory" -> {
                    BackHandler { openInfoPage = null }
                    BotDirectorySettingsScreen(connection = connection, onBack = { openInfoPage = null })
                }
                openInfoPage == "appearance" -> {
                    BackHandler { openInfoPage = null }
                    AppearanceSettingsScreen(onBack = { openInfoPage = null }, unavailableTabs = unavailableTabs)
                }
                openInfoPage == "updates" && appUpdater != null -> {
                    BackHandler { openInfoPage = null }
                    UpdatesSettingsScreen(
                        controller = appUpdater,
                        onBack = { openInfoPage = null },
                    )
                }
                openInfoPage == "setup" -> {
                    BackHandler { openInfoPage = null }
                    ConnectionSetupScreen(
                        connection = connection,
                        dashboardUrl = dashboardUrl,
                        socketState = socketState,
                        onChangeConnection = { openInfoPage = null; onSignOut() },
                        onBack = { openInfoPage = null },
                    )
                }
                openInfoPage == "dashboards" -> {
                    BackHandler { openInfoPage = null }
                    val appLock = (botContext.applicationContext as ConduitApp).appLock
                    val dashboardScope = rememberCoroutineScope()
                    var dashboardsVersion by remember { mutableIntStateOf(0) }
                    val keptStatuses by remember(group) {
                        val kept = group.mapNotNull { it.kept }
                        if (kept.isEmpty()) MutableStateFlow(emptyMap())
                        else combine(kept.map { it.status }) { statuses -> kept.map { it.id }.zip(statuses).toMap() }
                    }.collectAsStateWithLifecycle(emptyMap())
                    dashboardsVersion.let {
                        SavedDashboardsScreen(
                            keptStatuses = keptStatuses,
                            onCombine = { id, on ->
                                viewModel.setDashboardCombined(id, on)
                                dashboardsVersion++
                                val guarded = viewModel.savedDashboards().firstOrNull { it.id == id }?.credentials()
                                // The person is here: one unlock lets the group connect now, not first on a switch to it.
                                if (on && appLock.needsUnlock(guarded)) {
                                    dashboardScope.launch {
                                        val activity = botContext.findFragmentActivity() ?: return@launch
                                        if (!BiometricAuth.authenticate(activity, tr("Unlock Conduit"))) return@launch
                                        appLock.unlocked()
                                        combined?.refresh()
                                    }
                                }
                            },
                            dashboards = viewModel.savedDashboards(),
                            activeId = viewModel.activeDashboardId(),
                            socketState = socketState,
                            onSwitch = { entry ->
                                dashboardScope.launch {
                                    val guarded = entry.credentials()
                                    if (appLock.needsUnlock(guarded)) {
                                        val activity = botContext.findFragmentActivity() ?: return@launch
                                        if (!BiometricAuth.authenticate(activity, tr("Unlock Conduit"))) return@launch
                                        appLock.unlocked()
                                    }
                                    openInfoPage = null
                                    if (viewModel.switchDashboard(entry.id)) {
                                        onSwitched()
                                    } else {
                                        (onSignInForSavedDashboard ?: onAddDashboard)()
                                    }
                                }
                            },
                            onRename = { id, name -> viewModel.renameDashboard(id, name); dashboardsVersion++ },
                            onRemove = { entry ->
                                if (viewModel.removeSavedDashboard(entry.id)) {
                                    openInfoPage = null
                                    onSignOut()
                                } else {
                                    dashboardsVersion++
                                }
                            },
                            onAdd = {
                                openInfoPage = null
                                viewModel.addDashboard()
                                onAddDashboard()
                            },
                            onBack = { openInfoPage = null },
                        )
                    }
                }
                openPage != null -> {
                    BackHandler { openSettingsPage = null }
                    ProfileSettingsScreen(
                        connection = connection,
                        page = openPage,
                        onBack = { openSettingsPage = null },
                    )
                }
                else -> {
                    ShellBottomChrome(
                        visible = opening == null,
                        bar = {
                            V2CapsuleTabBar(
                                tabs = tabLayout.bar(selectedTab, unavailableTabs),
                                selected = selectedTab,
                                actionMode = actionMode,
                                pulseHasUnseen = places.unseen > 0 && V2Tab.PULSE in availablePlaces,
                                inboxHasUnread = inboxUnread > 0,
                                inboxHasCritical = feedsState.hasCriticalDot(criticalOnlyFeeds),
                                settingsHasUpdate = hasAvailableUpdate,
                                onSelect = { tab -> selectedTabToken = tab.token },
                                onAction = {
                                    when (actionMode) {
                                        BottomActionMode.NEW_CHAT -> onNewChat()
                                        BottomActionMode.VOICE,
                                        BottomActionMode.RESUME_CALL,
                                        -> {
                                            VoiceLaunch.request()
                                            onNewChat()
                                        }
                                    }
                                },
                            )
                        },
                    ) {
                        val holder = if (opening == null) stateHolder else rememberSaveableStateHolder()
                        holder.SaveableStateProvider(shownTab.token) {
                            when (shownTab) {
                                V2Tab.BOTS -> {
                                    LaunchedEffect(botNotice) {
                                        botNotice?.let { botsVm.showNotice(it); botNotice = null }
                                    }
                                    BotsScreen(
                                        viewModel = botsVm,
                                        onOpenChat = onOpenChat,
                                        chats = state,
                                        onShowAllChats = {
                                            viewModel.setFilter(SessionsFilter.All)
                                            viewModel.setSources(emptySet())
                                            localFilterName = LocalChatFilter.None.name
                                            searchQuery = ""
                                            searchExpanded = false
                                            selectedTabToken = V2Tab.CHATS.token
                                        },
                                        onRefreshChats = viewModel::reload,
                                        onOpenWait = { bot, item ->
                                            if (bot.dashboardId == null) openWait(item) else openFarWait(bot.dashboardId, item)
                                        },
                                        onOpenWaiting = { bot ->
                                            needsYouSheetBot = bot
                                            needsYouSheetOpen = true
                                        },
                                        feeds = feedsStore,
                                        onOpenReport = { dashboard, row ->
                                            onOpenInboxPage(FeedRoutes.report(dashboard, row.profile, row.report.feedId, row.report.id))
                                        },
                                        onOpenGroups = { openGroups = true },
                                        onNewBot = {
                                            botEditorDashboard = null
                                            setBotEditor(BotEditorTarget.New)
                                        },
                                        onEditBot = {
                                            botEditorDashboard = it.dashboardId
                                            setBotEditor(BotEditorTarget.Edit(it.name))
                                        },
                                        onReorder = { botReorderOpen = true },
                                        onDirectory = { holdsBot = it },
                                        onScreen = { screenBot = it },
                                        onOpenPulse = onPulse,
                                        onOpenArtifacts = {
                                            artifactsProfile = null
                                            openArtifacts = true
                                        },
                                        onOpenInbox = if (inboxAvailable) onOpenInbox else null,
                                        inboxUnreadCount = inboxUnread,
                                        onOpenRoom = onOpenGroupRoom,
                                        connection = connection,
                                        botWorkStore = effectiveWorkStore,
                                        needsYouStore = effectiveNeedsYouStore,
                                        servesBotWorkstreams = effectiveServesBotWorkstreams,
                                        onOpenWorkstreamSession = handleOpenWorkstream,
                                        onOpenNeedsYouChat = handleOpenNeedsYouChat,
                                        onOpenBotScreen = { profile ->
                                            screenBot = botsByName[profile] ?: BotProfile(name = profile)
                                        },
                                        onOpenGroupRoom = handleOpenGroupRoom,
                                        onOpenBotArtifacts = { bot ->
                                            artifactsProfile = bot.name
                                            artifactsDashboard = bot.dashboardId
                                            openArtifacts = true
                                        },
                                        group = group,
                                        onOpenFarChat = onOpenFarChat,
                                    )
                                    screenBot?.let { bot ->
                                        val link = linkOf(bot.dashboardId) ?: return@let
                                        val far = group.firstOrNull { it.id == bot.dashboardId }?.kept
                                        CompositionLocalProvider(LocalFarDashboard provides far) {
                                            ChatBotScreenDialog(
                                                connection = link,
                                                bot = bot,
                                                onDismiss = { screenBot = null },
                                                botWorkStore = far?.botWork ?: effectiveWorkStore,
                                            )
                                        }
                                    }
                                    holdsBot?.let { bot ->
                                        BotHoldsSheet(
                                            connection = linkOf(bot.dashboardId) ?: return@let,
                                            profile = bot.name,
                                            botName = bot.displayLabel,
                                            onDismiss = { holdsBot = null },
                                        )
                                    }
                                }

                                V2Tab.CHATS -> {
                                    var offersDesktop by rememberDesktopOffer(connection, dashboardUrl, socketState == SocketState.Open)
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        V2ChatsTab(
                                            state = state,
                                            stripProfiles = stripProfiles,
                                            botsByName = botsByName,
                                            botStatuses = botsState.statuses,
                                            needsYouItems = needsYouItems,
                                            botPictures = botsState.pictures,
                                            profilePictures = profilePictures,
                                            projects = projects,
                                            searchQuery = searchQuery,
                                            searchExpanded = searchExpanded,
                                            localFilter = localFilter,
                                            needsYouCount = totalNeedsYou,
                                            inboxAvailable = inboxAvailable,
                                            inboxUnreadCount = inboxUnread,
                                            collapsedSections = collapsedSections.value,
                                            allChats = allChatsVm?.let { vm ->
                                                AllChats(
                                                    viewModel = vm,
                                                    marks = group.map { it.mark },
                                                    faceOf = { chat ->
                                                        val onScreen = group.firstOrNull { it.id == chat.mark.dashboardId }?.kept == null
                                                        val bots = if (onScreen) botsState.roster else botsState.combined?.bots.orEmpty()
                                                        bots.firstOrNull { bot ->
                                                            bot.name == chat.profile &&
                                                                (onScreen || bot.dashboardId == chat.mark.dashboardId)
                                                        }?.let { it to botsState.pictureOf(it) }
                                                    },
                                                    onOpen = { chat ->
                                                        val kept = group.firstOrNull { it.id == chat.mark.dashboardId }?.kept
                                                        if (kept == null) onOpenChat(chat.session.id, chat.profile)
                                                        else onOpenFarChat(kept.id, chat.session.id, chat.profile)
                                                    },
                                                    onRename = { renameFarTarget = it },
                                                    onDelete = { deleteFarTarget = it },
                                                    hiddenOf = { viewModel.hiddenSourcesOf(it.mark.dashboardId, it.profile) },
                                                )
                                            },
                                            onOpenAll = {
                                                if (group.isEmpty()) {
                                                    profileSheetOpen = true
                                                } else {
                                                    if (state.filter == SessionsFilter.Scheduled) viewModel.setFilter(SessionsFilter.All)
                                                    allChatsPicked = true
                                                }
                                            },
                                            combinesDashboards = group.isNotEmpty(),
                                            onPickProfile = { profile ->
                                                if (allChatsVm != null) {
                                                    allChatsPicked = false
                                                    if (profile != state.currentProfile) viewModel.switchProfile(profile)
                                                } else if (profile == state.currentProfile) {
                                                    profileSheetOpen = true
                                                } else {
                                                    viewModel.switchProfile(profile)
                                                }
                                            },
                                            onOpenProfiles = { profileSheetOpen = true },
                                            onOpenDashboards = { openInfoPage = "dashboards" },
                                            onSelectFilter = { filter, local ->
                                                // Scheduled runs are listed for one profile, not for All.
                                                if (filter == SessionsFilter.Scheduled) allChatsPicked = false
                                                viewModel.setFilter(filter)
                                                localFilterName = local.name
                                                // All clears the rest.
                                                if (filter == SessionsFilter.All && local == LocalChatFilter.None) {
                                                    viewModel.setSources(emptySet())
                                                }
                                            },
                                            onSelectSources = viewModel::setSources,
                                            onHideSources = viewModel::setHiddenSources,
                                            onToggleSearch = {
                                                searchExpanded = !searchExpanded
                                                if (!searchExpanded) searchQuery = ""
                                            },
                                            onSearchChange = { searchQuery = it },
                                            onOpenNeedsYou = {
                                                needsYouSheetBot = null
                                                needsYouSheetOpen = true
                                            },
                                            onOpenInbox = onOpenInbox,
                                            onOpenGroups = { openGroups = true },
                                            onNewChat = onNewChat,
                                            onPulse = onPulse,
                                            onProjects = onProjects,
                                            onOpenCapabilities = { openInfoPage = "skills" },
                                            onOpenWorkspace = { openWorkspace = true },
                                            onOpenArtifacts = { openArtifacts = true },
                                            onOpenScheduledJobs = { openScheduledJobs = true },
                                            onOpenReorderPinned = { reorderOpen = true },
                                            onToggleSection = { key ->
                                                val next = collapseToggle(collapsedSections.value, key)
                                                collapsedSections.value = next
                                                ChatListSections.save(prefsContext, next)
                                            },
                                            categoryActions = ChatCategoryActions(
                                                onUseFolders = viewModel::setUseFolders,
                                                onToggleFolder = viewModel::toggleFolder,
                                                onToggleFold = { viewModel.toggleCategoryFold(it) },
                                                onMove = { name, step, shown -> viewModel.moveCategory(name, step, shown) },
                                                onPrompt = { categoryPrompt = it },
                                            ),
                                            onOpenChat = onOpenChat,
                                            onAction = ::perform,
                                            onRefresh = viewModel::refresh,
                                            onClearError = viewModel::clearError,
                                            offersDesktop = offersDesktop,
                                            onRetireDesktopOffer = {
                                                DesktopOffer(prefsContext).retire()
                                                offersDesktop = false
                                            },
                                        )
                                        ChatListUpdatingPill(isUpdating = showsChatListUpdating(state, socketState))
                                    }
                                }

                                V2Tab.TASKS -> {
                                    DashboardPicker(group, connection) { link, far, chips ->
                                        TasksScreen(link, hermesInboxStore = effectiveInboxStore.takeIf { far == null }, chips = chips)
                                    }
                                }

                                V2Tab.PLACES -> {
                                    PlacesScreen(
                                        state = places,
                                        connection = connection,
                                        profile = state.currentProfile,
                                        connected = socketState == SocketState.Open,
                                        available = availablePlaces,
                                        inboxStore = effectiveInboxStore,
                                        feedsStore = feedsStore,
                                        feeds = feedsState,
                                        criticalOnly = criticalOnlyFeeds,
                                        onNavigate = onOpenInboxPage,
                                        inbox = currentInbox,
                                        unread = inboxUnread,
                                        bots = botsByName,
                                        pictures = profilePictures,
                                        noFeeds = noFeeds,
                                        onOpenChat = onOpenChat,
                                    )
                                }

                                V2Tab.PAGES -> {
                                    val profile = state.currentProfile
                                    PagesScreen(
                                        stores = remember(places) { suspend { connection.pageStores(profile) } },
                                        onBack = if (opening == null) null else ::leavePage,
                                        initialPage = opening?.page,
                                    )
                                }

                                V2Tab.PULSE -> {
                                    CombinedPulseScreen(
                                        initialCardId = opening?.cardId,
                                        group = group,
                                        connection = connection,
                                        onBack = ::leavePage,
                                        onOpenChat = onOpenChat,
                                        onOpenFarChat = onOpenFarChat,
                                        onNewChat = onNewChat,
                                        showBackButton = opening != null,
                                        onOpenPhoneSettings = { openInfoPage = "phone" },
                                    )
                                }

                                V2Tab.ARTIFACTS -> {
                                    ArtifactsScreen(
                                        initialArtifact = opening?.artifact,
                                        connection = connection,
                                        profile = state.currentProfile,
                                        sessionIds = emptyList(),
                                        chatFolder = null,
                                        onBack = ::leavePage,
                                        onOpenFolder = { path ->
                                            workspaceInitialPath = path
                                            openWorkspace = true
                                        },
                                        chatScoped = false,
                                        group = group,
                                        showBackButton = opening != null,
                                    )
                                }

                                V2Tab.INBOX -> {
                                    if (effectiveInboxStore != null && feedsStore != null) {
                                        InboxHome(
                                            scheduled = effectiveInboxStore,
                                            feeds = feedsStore,
                                            connected = socketState == SocketState.Open,
                                            onOpenChat = onOpenChat,
                                            onNavigate = onOpenInboxPage,
                                            onBack = ::leavePage,
                                            showBackButton = opening != null,
                                        )
                                    }
                                }

                                V2Tab.SETTINGS -> {
                                    SettingsHomeTab(
                                        state = state,
                                        botsByName = botsByName,
                                        dashboardUrl = dashboardUrl,
                                        activeDashboardName = activeDashboardName,
                                        socketState = socketState,
                                        savedDashboardsCount = viewModel.savedDashboards().size,
                                        biometricOn = biometricOn,
                                        notificationsAvailable = pushClient != null,
                                        updatesAvailable = appUpdater != null,
                                        showsCallsSettings = pluginCaps.mightSupport(NotifierPluginCapabilities.CAPABILITY_HERMES_CALLS),
                                        showsPulseSettings = pluginCaps.mayServe(NotifierPluginCapabilities.CAPABILITY_PULSE),
                                        showsBotDirectory = pluginCaps.mayServe(NotifierPluginCapabilities.CAPABILITY_BOT_DIRECTORY),
                                        showsPhoneSettings = showsPhoneSettings,
                                        showsShortcutInbox = showsShortcutInbox,
                                        excludedSearchCards = buildSet {
                                            if (!pluginCaps.servesConduitSettings) add(SettingsDestination.VOICE to tr("Hermes and your settings"))
                                            if (!pluginCaps.reports(NotifierPluginCapabilities.CAPABILITY_PHONE_ALARMS) && !phoneSyncPrefs.alarms) add(SettingsDestination.PHONE to tr("Alarms and timers"))
                                            if (!pluginCaps.reports(NotifierPluginCapabilities.CAPABILITY_PHONE_CONTACTS) && !phoneSyncPrefs.contacts) add(SettingsDestination.PHONE to tr("People"))
                                            if (!pluginCaps.reports(NotifierPluginCapabilities.CAPABILITY_PHONE_SHORTCUTS) && !phoneSyncPrefs.shortcuts) add(SettingsDestination.PHONE to tr("Shortcuts"))
                                            if (!pluginCaps.servesPhoneHealthProfiles && !phoneSyncPrefs.otherProfiles) add(SettingsDestination.PHONE to tr("Other profiles"))
                                        },
                                        excludedSearchRows = buildSet {
                                            if (!pluginCaps.reports(NotifierPluginCapabilities.CAPABILITY_PHONE_CONTACT_EDITS) && !phoneSyncPrefs.contactsEdit) add(SettingsDestination.PHONE to tr("Let Hermes edit contacts"))
                                        },
                                        configSchema = settingsConfigSchema,
                                        updateState = updateState,
                                        hasAvailableUpdate = hasAvailableUpdate,
                                        currentVersionName = appUpdater?.currentVersionName.orEmpty(),
                                        onDownloadUpdate = { release -> appUpdater?.downloadUpdate(release) },
                                        onInstallUpdate = { appUpdater?.installReadyUpdate() },
                                        onCancelUpdateDownload = { appUpdater?.cancelDownload() },
                                        onOpenProfiles = { profileSheetOpen = true },
                                        onSignOut = onSignOut,
                                        onOpenDestination = ::openSettingsDestination,
                                    )
                                }
                            }
                        }
                        ComingSoonHost()
                    }
                }
            }
        }
        }

        // Profiles bottom sheet (accessible from Profile Strip & Settings > Edit Profile)
        if (profileSheetOpen) {
            var profileBots by remember(botsByName) { mutableStateOf(botsByName) }
            LaunchedEffect(botsByName) {
                if (botsByName.isNotEmpty()) {
                    profileBots = botsByName
                } else {
                    profileBots = try {
                        connection.botRoster()?.bots.orEmpty().associateBy { it.name }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
            }
            ModalBottomSheet(
                onDismissRequest = { profileSheetOpen = false },
                sheetState = profileSheetState,
                containerColor = ConduitColors.Background,
                shape = RoundedCornerShape(topStart = ConduitRadius.Sheet, topEnd = ConduitRadius.Sheet),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                    ConduitSheetHeader(
                        title = tr("Profiles"),
                        subtitle = tr("Switch active Hermes profile"),
                        onDismiss = { profileSheetOpen = false },
                    )
                    Spacer(Modifier.height(8.dp))
                    ConduitSettingsCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                    ) {
                        Column {
                            stripProfiles.forEachIndexed { index, profile ->
                                if (index > 0) ConduitHairlineDivider(insetStart = 60.dp, insetEnd = 14.dp)
                                val isCurrent = profile == state.currentProfile
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            profileSheetOpen = false
                                            allChatsPicked = false
                                            viewModel.switchProfile(profile)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                ) {
                                    val bot = resolveBotProfile(profile, profileBots)
                                    val loadedPicture = botsState.pictures[profile]
                                        ?: profilePictures.pictures[profile]
                                        ?: bot?.let { botsState.pictures[it.name] ?: profilePictures.pictures[it.name] }
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .then(
                                                if (isCurrent) Modifier.border(1.5.dp, ConduitColors.Accent, CircleShape)
                                                else Modifier,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ProfileAvatarContent(
                                            profile = profile,
                                            bot = bot,
                                            picture = loadedPicture,
                                            pictures = profilePictures,
                                            size = 34.dp,
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = profileDisplayName(profile, profileBots),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isCurrent) ConduitColors.Accent else ConduitColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isCurrent) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = ConduitColors.Accent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Needs You modal bottom sheet (from Chats header NotificationsActive control)
        if (needsYouSheetOpen) {
            val only = needsYouSheetBot
            fun isOf(profile: String, dashboardId: String?) =
                only == null || (only.dashboardId == dashboardId && profile.equals(only.name, ignoreCase = true))
            val listed = needsYouItems.filter { isOf(it.profile, null) }
            val others = (if (only == null) otherWaits else farWaits).filter { (mark, item) -> isOf(item.profile, mark.dashboardId) }
            val uncovered = uncoveredNeedsYouBots.filter { (profile, _) -> isOf(profile, null) }
            val unread = if (only == null) unreadSessions else emptyList()
            val waiting = listed.size + others.size + uncovered.sumOf { it.second } + unread.size
            ModalBottomSheet(
                onDismissRequest = { needsYouSheetOpen = false },
                sheetState = needsYouSheetState,
                containerColor = ConduitColors.Background,
                shape = RoundedCornerShape(topStart = ConduitRadius.Sheet, topEnd = ConduitRadius.Sheet),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                    ConduitSheetHeader(
                        title = tr("Needs you"),
                        subtitle = if (waiting > 0) trf("%s waiting", waiting) else tr("All caught up"),
                        onDismiss = { needsYouSheetOpen = false },
                    )
                    Spacer(Modifier.height(8.dp))
                    if (listed.isEmpty() && others.isEmpty() && uncovered.isEmpty() && unread.isEmpty()) {
                        ConduitEmptyState(
                            icon = Icons.Rounded.NotificationsActive,
                            title = tr("All caught up"),
                            description = tr("Nothing is waiting for your approval or reply right now."),
                        )
                    } else {
                        if (listed.isNotEmpty()) {
                            ConduitSectionHeader(title = tr("Needs you"), count = listed.size)
                            ConduitSettingsCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                            ) {
                                Column {
                                    listed.forEachIndexed { index, item ->
                                        if (index > 0) ConduitHairlineDivider(insetStart = 58.dp, insetEnd = 14.dp)
                                        NeedsYouRow(
                                            item = item,
                                            who = profileDisplayName(item.profile, botsByName),
                                            onClick = {
                                                needsYouSheetOpen = false
                                                openWait(item)
                                            },
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (others.isNotEmpty()) {
                            ConduitSectionHeader(title = tr("Other dashboards"), count = others.size)
                            ConduitSettingsCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                            ) {
                                Column {
                                    others.forEachIndexed { index, (mark, item) ->
                                        if (index > 0) ConduitHairlineDivider(insetStart = 58.dp, insetEnd = 14.dp)
                                        val bots = botsState.combined?.bots.orEmpty().filter { it.dashboardId == mark.dashboardId }
                                        NeedsYouRow(
                                            item = item,
                                            who = profileDisplayName(item.profile, bots.associateBy { it.name }),
                                            mark = mark,
                                            onClick = {
                                                needsYouSheetOpen = false
                                                openFarWait(mark.dashboardId, item)
                                            },
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (uncovered.isNotEmpty()) {
                            ConduitSectionHeader(title = tr("Bots"), count = uncovered.size)
                            ConduitSettingsCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                            ) {
                                Column {
                                    uncovered.forEachIndexed { index, (profile, count) ->
                                        if (index > 0) ConduitHairlineDivider(insetStart = 58.dp, insetEnd = 14.dp)
                                        SettingsBadgeRow(
                                            title = profileDisplayName(profile, botsByName),
                                            subtitle = tr("Waiting for your input or approval"),
                                            icon = Icons.Rounded.Shield,
                                            iconTint = ConduitColors.Attention,
                                            statusPill = {
                                                SettingsStatusPill(
                                                    label = trf("%s waiting", count),
                                                    color = ConduitColors.Attention,
                                                )
                                            },
                                            onClick = {
                                                needsYouSheetOpen = false
                                                val targetBot = botsByName[profile]
                                                if (targetBot != null) {
                                                    botsVm.openChat(targetBot, onOpenChat)
                                                } else {
                                                    viewModel.switchProfile(profile)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (unread.isNotEmpty()) {
                            ConduitSectionHeader(title = tr("Unread chats"), count = unread.size)
                            ConduitSettingsCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                            ) {
                                Column {
                                    unread.take(8).forEachIndexed { index, session ->
                                        if (index > 0) ConduitHairlineDivider(insetStart = 58.dp, insetEnd = 14.dp)
                                        SettingsBadgeRow(
                                            title = session.title.ifBlank { tr("Untitled chat") },
                                            subtitle = if (AppearanceSettings.showChatPreview) {
                                                SessionSubtitle.derive(session, cachedSnippet = state.chatPreviews[session.id])
                                            } else {
                                                null
                                            },
                                            icon = Icons.Rounded.Forum,
                                            iconTint = ConduitColors.Accent,
                                            onClick = {
                                                needsYouSheetOpen = false
                                                onOpenChat(session.id, session.profile)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Rename dialog
    renameTarget?.let { session ->
        RenameSessionDialog(
            initialTitle = session.title,
            onDismiss = { renameTarget = null },
            onRename = { title ->
                renameTarget = null
                viewModel.rename(session, title)
            },
        )
    }

    // Delete confirmation
    deleteTarget?.let { session ->
        DeleteSessionDialog(
            onDismiss = { deleteTarget = null },
            onDelete = {
                deleteTarget = null
                viewModel.delete(session)
            },
        )
    }

    renameFarTarget?.let { chat ->
        RenameSessionDialog(
            initialTitle = chat.session.title,
            onDismiss = { renameFarTarget = null },
            onRename = { title ->
                renameFarTarget = null
                allChatsVm?.rename(chat, title)
            },
        )
    }
    deleteFarTarget?.let { chat ->
        DeleteSessionDialog(
            onDismiss = { deleteFarTarget = null },
            onDelete = {
                deleteFarTarget = null
                allChatsVm?.delete(chat)
            },
        )
    }

    ChatCategoryPrompts(
        prompt = categoryPrompt,
        names = state.categories.names,
        useFolders = state.useFolders,
        onUseFolders = viewModel::setUseFolders,
        categoryOf = state::categoryOf,
        onPrompt = { categoryPrompt = it },
        onFile = viewModel::fileChat,
        onRename = { old, new -> viewModel.renameCategory(old, new) },
        onDelete = { viewModel.deleteCategory(it) },
    )

    // Reorder pinned chats sheet
    if (reorderOpen) {
        ReorderPinnedSheet(
            pinned = state.pinnedAll,
            onMove = viewModel::movePinned,
            onDismiss = { reorderOpen = false },
        )
    }
}

internal fun profileDisplayName(profile: String): String =
    profileDisplayName(profile, emptyMap())

/**
 * Resolves the user-facing display label for [profile] using the loaded [botsByName] roster
 * (iOS `AppState.profileDisplayName`): prefers the bot's customized `botTitle` / `displayName`
 * even for `"default"` (e.g. a primary bot named `"photon"`), falling back to `"Hermes"` only
 * when no custom display name is set.
 */
internal fun profileDisplayName(
    profile: String,
    botsByName: Map<String, BotProfile>,
): String {
    val trimmed = profile.trim()
    val isMain = trimmed.isEmpty() || trimmed.equals("default", ignoreCase = true)
    val bot = resolveBotProfile(trimmed, botsByName)
    if (bot != null) {
        val title = bot.botTitle?.trim().orEmpty()
        if (title.isNotEmpty() && !title.equals("default", ignoreCase = true)) {
            return title
        }
        val shown = bot.displayName.trim()
        if (
            shown.isNotEmpty() &&
            !shown.equals(bot.name, ignoreCase = true) &&
            !shown.equals("default", ignoreCase = true)
        ) {
            return shown
        }
        if (isMain && !BotMode.isDefaultProfile(bot.name) && bot.name.isNotBlank()) {
            return bot.name
        }
    }
    return if (isMain) {
        "Hermes"
    } else {
        trimmed.replaceFirstChar { it.uppercase() }
    }
}

private fun resolveBotProfile(
    profile: String,
    botsByName: Map<String, BotProfile>,
): BotProfile? {
    if (botsByName.isEmpty()) return null
    val trimmed = profile.trim()
    botsByName[trimmed]?.let { return it }
    val isMain = trimmed.isEmpty() || trimmed.equals("default", ignoreCase = true)
    if (isMain) {
        botsByName["default"]?.let { return it }
        botsByName.values.firstOrNull { it.isDefault || BotMode.isDefaultProfile(it.name) }?.let { return it }
    }
    return botsByName.values.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
}

/**
 * Deterministic ordering for [V2ProfileStripRow] and the Profiles sheet: respects any saved
 * user bot order first, then keeps `"default"` first followed by remaining profiles sorted
 * case-insensitively. Selecting a profile never reorders the strip.
 */
internal fun orderProfilesForStrip(
    profiles: List<String>,
    customOrder: List<String> = emptyList(),
): List<String> {
    val canonical = SessionsViewModel.orderProfiles(profiles)
    if (customOrder.isEmpty()) return canonical
    val byLower = canonical.associateBy { it.lowercase(Locale.ROOT) }
    val ordered = mutableListOf<String>()
    val seen = HashSet<String>()
    for (name in customOrder) {
        val match = byLower[name.trim().lowercase(Locale.ROOT)] ?: continue
        if (seen.add(match.lowercase(Locale.ROOT))) ordered += match
    }
    for (name in canonical) {
        if (seen.add(name.lowercase(Locale.ROOT))) ordered += name
    }
    return ordered
}

// ---------------------------------------------------------------------------
// Chats Tab (V2ChatsView 1:1)
// ---------------------------------------------------------------------------

/** One wait in the Needs you sheet; [mark] names the combined dashboard it is on when that isn't this one. */
@Composable
private fun NeedsYouRow(item: NeedsYouItem, who: String, onClick: () -> Unit, mark: DashboardMark? = null) {
    val timeLabel = if (item.hasTimestamp) BotsListTime.label(item.since) else null
    val subtitleLine = buildString {
        append(who)
        append(" · ")
        append(item.kindLine)
        if (item.summary.isNotBlank()) {
            append(" — ")
            append(item.summary)
        }
    }
    SettingsBadgeRow(
        title = item.title.ifBlank { tr("Untitled chat") },
        subtitle = subtitleLine,
        icon = when (item.kind) {
            NeedsYouKind.WORKSTREAM -> Icons.Rounded.Hub
            NeedsYouKind.QUESTION -> Icons.Rounded.NotificationsActive
            NeedsYouKind.APPROVAL -> Icons.Rounded.Shield
        },
        iconTint = ConduitColors.Attention,
        statusPill = if (timeLabel == null && mark == null) null else {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (timeLabel != null) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = ConduitColors.TextTertiary,
                            maxLines = 1,
                        )
                    }
                    if (mark != null) DashboardBadge(mark)
                }
            }
        },
        onClick = onClick,
    )
}

/** What Chats > All draws and does while it is picked. */
internal class AllChats(
    val viewModel: CombinedChatsViewModel,
    val marks: List<DashboardMark>,
    /** The bot whose profile a chat is in, with its picture. */
    val faceOf: (CombinedChat) -> Pair<BotProfile, ImageBitmap?>?,
    val onOpen: (CombinedChat) -> Unit,
    val onRename: (CombinedChat) -> Unit,
    val onDelete: (CombinedChat) -> Unit,
    /** What Show in Chats leaves out for a chat's own dashboard and profile. */
    val hiddenOf: (CombinedChat) -> Set<SessionSource> = { emptySet() },
)

@Composable
private fun AllChatsContent(
    all: AllChats,
    choice: SessionsUiState,
    localFilter: LocalChatFilter,
    query: String,
    showPreview: Boolean,
    bottomPadding: Dp,
) {
    val state by all.viewModel.state.collectAsStateWithLifecycle()
    var pickedId by rememberSaveable { mutableStateOf<String?>(null) }
    val dashboardId = pickedId?.takeIf { id -> all.marks.any { it.dashboardId == id } }
    Column(Modifier.fillMaxSize()) {
        DashboardChips(marks = all.marks, selectedId = dashboardId, onPick = { pickedId = it }, showsAll = true)
        state.error?.let { message ->
            SettingsNoticeBanner(
                message = message,
                isError = true,
                modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                trailing = {
                    TextButton(onClick = all.viewModel::clearError) { Text(tr("Dismiss"), color = ConduitColors.Accent) }
                },
            )
        }
        CombinedChatList(
            chats = remember(state, choice.filter, choice.sources, choice.hiddenSources, localFilter, query, dashboardId) {
                state.shown(choice.filter, localFilter, query, dashboardId, choice.sources, all.hiddenOf)
            },
            state = state,
            bottomPadding = bottomPadding,
            onRefresh = all.viewModel::refresh,
        ) { chat ->
            SessionRowWithMenu(
                session = chat.session,
                pinned = chat.session.pinned,
                done = chat.done,
                muted = false,
                isRunning = false,
                needsApproval = false,
                subtitle = SessionSubtitle.derive(chat.session, cachedSnippet = null, showPreview = showPreview),
                showSubtitle = showPreview,
                onOpen = { all.onOpen(chat) },
                onAction = { action ->
                    when (action) {
                        SessionAction.Pin -> all.viewModel.setPinned(chat, true)
                        SessionAction.Unpin -> all.viewModel.setPinned(chat, false)
                        SessionAction.MarkDone -> all.viewModel.setDone(chat, true)
                        SessionAction.MarkNotDone -> all.viewModel.setDone(chat, false)
                        SessionAction.Rename -> all.onRename(chat)
                        SessionAction.Archive -> all.viewModel.archive(chat)
                        SessionAction.Delete -> all.onDelete(chat)
                        else -> Unit
                    }
                },
                managesList = false,
                leading = {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        val face = all.faceOf(chat)
                        if (face != null) BotFace(face.first, size = 36.dp, picture = face.second)
                        else ProfileInitial(chat.profile)
                        DashboardBadge(chat.mark, Modifier.align(Alignment.BottomEnd))
                    }
                },
            )
        }
    }
}

/** A profile with no bot listed for it: its initial on a plain circle. */
@Composable
private fun ProfileInitial(profile: String) {
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(ConduitColors.SurfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(profile.take(1).uppercase(), color = ConduitColors.TextPrimary, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun V2ChatsTab(
    state: SessionsUiState,
    stripProfiles: List<String>,
    botsByName: Map<String, BotProfile>,
    botStatuses: Map<String, BotPortraitStatus>,
    needsYouItems: List<NeedsYouItem>,
    botPictures: Map<String, ImageBitmap>,
    profilePictures: BotPictureCache,
    projects: List<ProjectSummary>,
    searchQuery: String,
    searchExpanded: Boolean,
    localFilter: LocalChatFilter,
    needsYouCount: Int,
    inboxAvailable: Boolean,
    inboxUnreadCount: Int,
    collapsedSections: Set<String>,
    /** The combined group's chats while All is picked, else null. */
    allChats: AllChats? = null,
    combinesDashboards: Boolean = false,
    onOpenAll: () -> Unit = {},
    onPickProfile: (String) -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenDashboards: () -> Unit,
    onSelectFilter: (SessionsFilter, LocalChatFilter) -> Unit,
    onSelectSources: (Set<SessionSource>) -> Unit,
    onHideSources: (Set<SessionSource>) -> Unit,
    onToggleSearch: () -> Unit,
    onSearchChange: (String) -> Unit,
    onOpenNeedsYou: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenGroups: () -> Unit,
    onNewChat: () -> Unit,
    onPulse: () -> Unit,
    onProjects: () -> Unit,
    onOpenCapabilities: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenArtifacts: () -> Unit,
    onOpenScheduledJobs: () -> Unit,
    onOpenReorderPinned: () -> Unit,
    onToggleSection: (String) -> Unit,
    categoryActions: ChatCategoryActions,
    onOpenChat: (String, String?) -> Unit,
    onAction: (SessionSummary, SessionAction) -> Unit,
    onRefresh: () -> Unit,
    onClearError: () -> Unit,
    offersDesktop: Boolean,
    onRetireDesktopOffer: () -> Unit,
) {
    val bottomChrome = LocalShellBottomChrome.current
    val bottomPadding = maxOf(bottomChrome + 16.dp, 96.dp)
    // Sources add to the other choice; on their own they stand instead of All.
    val otherFilter = when {
        localFilter != LocalChatFilter.None -> localFilter.label
        state.filter != SessionsFilter.All || state.sources.isEmpty() -> state.filter.label
        else -> null
    }
    val activeFilterLabel = (listOfNotNull(otherFilter) + state.sources.sorted().map { it.label }).joinToString(", ")
    val isFilterActive = state.filter != SessionsFilter.All || localFilter != LocalChatFilter.None || state.sources.isNotEmpty()
    // In All the filter menu offers every dashboard's sources, and no one profile's hidden ones.
    val combinedChats = allChats?.viewModel?.state?.collectAsStateWithLifecycle()?.value
    val menuState = if (combinedChats == null) state
    else state.copy(listedSources = combinedChats.listedSources, hiddenSources = emptySet())
    val currentStatus = botStatuses[state.currentProfile]
    val profileHasUnread = remember(state.sessions) { state.sessions.any { it.unread == true } }
    // Settings > Appearance > Show chat preview in session list (issue #150):
    // a Compose-state pick, so flipping it redraws the rows at once.
    val showChatPreview = AppearanceSettings.showChatPreview
    // Categories past Show more, listing every chat until the tab is left.
    var categoriesShownInFull by remember(state.useFolders) { mutableStateOf(emptySet<String>()) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Exact 2-row V2TopBar: Row 1 = V2ProfileStrip, Row 2 = Filter pill + ConduitControlCapsule
        V2ChatsTopBar(
            profiles = stripProfiles,
            currentProfile = state.currentProfile,
            allPicked = allChats != null,
            onUseFolders = categoryActions.onUseFolders,
            combinesDashboards = combinesDashboards,
            onOpenAll = onOpenAll,
            botsByName = botsByName,
            botStatuses = botStatuses,
            needsYouItems = needsYouItems,
            botPictures = botPictures,
            profilePictures = profilePictures,
            activeProfileHasUnread = profileHasUnread,
            state = menuState,
            localFilter = localFilter,
            activeFilterLabel = activeFilterLabel,
            isFilterActive = isFilterActive,
            searchExpanded = searchExpanded,
            searchQuery = searchQuery,
            needsYouCount = needsYouCount,
            inboxAvailable = inboxAvailable,
            inboxUnreadCount = inboxUnreadCount,
            canReorderPinned = state.pinnedAll.size > 1,
            onPickProfile = onPickProfile,
            onOpenProfiles = onOpenProfiles,
            onOpenDashboards = onOpenDashboards,
            onSelectFilter = onSelectFilter,
            onSelectSources = onSelectSources,
            onHideSources = onHideSources,
            onToggleSearch = onToggleSearch,
            onOpenNeedsYou = onOpenNeedsYou,
            onOpenInbox = onOpenInbox,
            onOpenGroups = onOpenGroups,
            onNewChat = onNewChat,
            onPulse = onPulse,
            onProjects = onProjects,
            onOpenCapabilities = onOpenCapabilities,
            onOpenWorkspace = onOpenWorkspace,
            onOpenArtifacts = onOpenArtifacts,
            onOpenScheduledJobs = onOpenScheduledJobs,
            onOpenReorderPinned = onOpenReorderPinned,
        )

        // Collapsible Search Bar
        AnimatedVisibility(visible = searchExpanded || searchQuery.isNotEmpty()) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = {
                    Text(
                        text = trf("Search %s", if (allChats != null) tr("All") else profileDisplayName(state.currentProfile, botsByName)),
                        color = ConduitColors.TextSecondary,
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
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchChange("") }) {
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
                shape = RoundedCornerShape(ConduitRadius.GlassSurface),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ConduitColors.Accent,
                    unfocusedBorderColor = ConduitColors.CardStroke,
                    focusedContainerColor = ConduitColors.CardFill,
                    unfocusedContainerColor = ConduitColors.CardFill,
                    focusedTextColor = ConduitColors.TextPrimary,
                    unfocusedTextColor = ConduitColors.TextPrimary,
                    cursorColor = ConduitColors.Accent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
            )
        }

        state.error?.let { message ->
            SettingsNoticeBanner(
                message = tr(message),
                isError = true,
                modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                trailing = {
                    TextButton(onClick = onClearError) {
                        Text(tr("Dismiss"), color = ConduitColors.Accent)
                    }
                },
            )
        }

        if (allChats != null) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AllChatsContent(allChats, state, localFilter, searchQuery, showChatPreview, bottomPadding)
            }
            return@Column
        }

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            val matches: (SessionSummary) -> Boolean = { s ->
                val textOk = if (searchQuery.isBlank()) {
                    true
                } else {
                    s.title.contains(searchQuery, ignoreCase = true) ||
                        (s.preview?.contains(searchQuery, ignoreCase = true) == true) ||
                        (s.profile?.contains(searchQuery, ignoreCase = true) == true)
                }
                val localOk = when (localFilter) {
                    LocalChatFilter.None -> true
                    LocalChatFilter.Pinned -> s.id in state.pinnedIds || s.pinned
                    LocalChatFilter.Unread -> s.unread == true
                }
                textOk && localOk
            }
            val pinnedRows = if (localFilter == LocalChatFilter.Pinned) {
                state.pinnedAll.filter { matches(it) && (state.sources.isEmpty() || it.chatSource in state.sources) }
            } else {
                state.pinned.filter(matches)
            }
            val recentRows = if (localFilter == LocalChatFilter.Pinned) {
                emptyList()
            } else {
                // A search finds a hidden source's chats too.
                (if (searchQuery.isBlank()) state.recent else state.searched).filter(matches)
            }
            val showProjectsShelf = projects.isNotEmpty() &&
                state.filter == SessionsFilter.All &&
                localFilter == LocalChatFilter.None &&
                state.sources.isEmpty() &&
                searchQuery.isBlank()

            val activeProfileRunning = currentStatus is BotPortraitStatus.Working ||
                currentStatus is BotPortraitStatus.Replying ||
                currentStatus is BotPortraitStatus.Agents
            val activeProfileNeedsApproval = currentStatus is BotPortraitStatus.NeedsYou
            val waitingSessionIds = remember(needsYouItems, state.currentProfile) {
                needsYouItems
                    .filter { it.roomId == null && it.profile.equals(state.currentProfile, ignoreCase = true) }
                    .flatMap { it.sessionIds }
                    .toSet()
            }
            val nowMs = System.currentTimeMillis()
            val isMuted: (SessionSummary) -> Boolean = { session ->
                state.mutes.muteFor(listOf(session.id), state.currentProfile, nowMs) != null
            }

            val needsApproval: (SessionSummary) -> Boolean = { session ->
                (activeProfileNeedsApproval && session.hasUnreadActivity) || session.id in waitingSessionIds
            }
            val working: (SessionSummary) -> Boolean = { activeProfileRunning && it.hasUnreadActivity }
            val chatRow: @Composable (SessionSummary, Boolean, String?, Dp) -> Unit = { session, pinned, category, indent ->
                SessionRowWithMenu(
                    session = session,
                    pinned = pinned,
                    done = session.id in state.doneIds,
                    muted = isMuted(session),
                    isRunning = working(session),
                    needsApproval = needsApproval(session),
                    subtitle = SessionSubtitle.derive(
                        session,
                        cachedSnippet = state.chatPreviews[session.id],
                        showPreview = showChatPreview,
                    ),
                    showSubtitle = showChatPreview,
                    category = category,
                    indent = indent,
                    onOpen = { onOpenChat(session.id, session.profile) },
                    onAction = { onAction(session, it) },
                )
            }

            val grouped = state.filter == SessionsFilter.All && searchQuery.isBlank()
            val folders = grouped && state.useFolders && localFilter == LocalChatFilter.None
            val folderLists = if (folders) {
                val days = groupByDay(recentRows)
                remember(days, state.categories, state.currentProfile) {
                    val lists = CategorizedChats.folders(days, state.categories, state::categoryOf)
                    lists.copy(headings = lists.headings.map { heading ->
                        heading.copy(items = heading.items.sortedByDescending { chat ->
                            chat.updatedAt?.let { if (it > 1e12) it / 1000 else it }
                        })
                    })
                }
            } else null

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .conduitSoftEdgeFade(top = 10.dp, bottom = 20.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding),
            ) {
                // Inline collapsible Projects shelf right above day-grouped sessions
                if (showProjectsShelf) {
                    val projectsCollapsed = "projects_shelf" in collapsedSections
                    item(key = "header-projects-shelf") {
                        ConduitSectionHeader(
                            title = tr("Projects"),
                            count = projects.size,
                            collapsed = projectsCollapsed,
                            onToggleCollapse = { onToggleSection("projects_shelf") },
                            trailing = {
                                TextButton(onClick = onProjects) {
                                    Text(
                                        text = tr("Browse"),
                                        color = ConduitColors.Accent,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            },
                        )
                    }
                    if (!projectsCollapsed) {
                        items(items = projects, key = { "project-${it.listId}" }) { project ->
                            ProjectSummaryShelfRow(project = project, onClick = onProjects)
                        }
                    }
                }

                if (pinnedRows.isEmpty() && recentRows.isEmpty()) {
                    item(key = "empty-chats") {
                        if (state.loading) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = ConduitColors.Accent)
                            }
                        } else {
                            val isDefaultView = !isFilterActive && searchQuery.isBlank()
                            // With every source shown, the list wouldn't be empty. Pinned chats are never hidden.
                            val hidesAll = localFilter != LocalChatFilter.Pinned && state.searched.any(matches)
                            val emptyTitle = when {
                                hidesAll -> tr("No chats to show")
                                searchQuery.isNotBlank() -> tr("No matching chats")
                                localFilter == LocalChatFilter.Pinned -> tr("No pinned chats")
                                localFilter == LocalChatFilter.Unread -> tr("All caught up")
                                !isFilterActive -> tr("No chats here yet.")
                                else -> filterEmptyState(state.filter, searching = false).substringBefore('\n')
                            }
                            val emptyDesc = when {
                                hidesAll -> tr("The chats here are hidden in Filter > Sources > Show in Chats. Tick them again to show them.")
                                searchQuery.isNotBlank() -> tr("Try another filter or clear your search query.")
                                localFilter == LocalChatFilter.Pinned -> tr("Touch and hold a chat to pin it to the top.")
                                localFilter == LocalChatFilter.Unread -> tr("No unread chats in this profile right now.")
                                !isFilterActive -> trf(
                                    "Start a conversation with %s or switch profiles above.",
                                    profileDisplayName(state.currentProfile, botsByName),
                                )
                                else -> filterEmptyState(state.filter, searching = false)
                                    .substringAfter('\n', tr("Try another filter or start a new chat."))
                            }
                            ConduitEmptyState(
                                icon = if (isDefaultView) Icons.Rounded.Forum else Icons.Rounded.Search,
                                title = emptyTitle,
                                description = emptyDesc,
                                actionLabel = when {
                                    hidesAll -> tr("Show all sources")
                                    isDefaultView -> tr("New chat")
                                    else -> tr("Show all")
                                },
                                actionIcon = if (isDefaultView && !hidesAll) Icons.Rounded.Add else Icons.Rounded.FilterList,
                                onAction = {
                                    when {
                                        hidesAll -> onHideSources(emptySet())
                                        isDefaultView -> onNewChat()
                                        else -> {
                                            onSelectFilter(SessionsFilter.All, LocalChatFilter.None)
                                            onSearchChange("")
                                        }
                                    }
                                },
                            )
                        }
                    }
                } else {
                    if (pinnedRows.isNotEmpty()) {
                        val pinnedCollapsed = "pinned" in collapsedSections
                        item(key = "header-pinned") {
                            ConduitSectionHeader(
                                title = tr("Pinned"),
                                count = pinnedRows.size,
                                collapsed = pinnedCollapsed,
                                onToggleCollapse = { onToggleSection("pinned") },
                                trailing = if (pinnedRows.size > 1) {
                                    {
                                        TextButton(onClick = onOpenReorderPinned) {
                                            Text(
                                                text = tr("Reorder"),
                                                color = ConduitColors.Accent,
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                        if (!pinnedCollapsed) {
                            items(items = pinnedRows, key = { "pinned-${it.id}" }) { session ->
                                chatRow(session, true, null, 0.dp)
                            }
                        }
                    }

                    if (state.filter.isProgress || localFilter != LocalChatFilter.None) {
                        items(items = recentRows, key = { "flat-${it.id}" }) { session ->
                            chatRow(session, session.id in state.pinnedIds || session.pinned, state.categoryOf(session), 0.dp)
                        }
                    } else {
                        // A search or a filter looks chats up, so it lists every match by day. A source
                        // alone only narrows the list, so it keeps the headings, as on iOS.
                        val lists = folderLists ?: CategorizedChats.of(
                            days = groupByDay(recentRows),
                            categories = if (grouped) state.categories else ChatCategories(),
                            isToday = { it.key == "today" },
                            category = state::categoryOf,
                        )
                        fun days(sections: List<Pair<DaySection, List<SessionSummary>>>) =
                            sections.forEach { (section, sessions) ->
                                val isCollapsed = section.key in collapsedSections
                                item(key = "header-${section.key}") {
                                    ConduitSectionHeader(
                                        title = section.title,
                                        count = sessions.size,
                                        collapsed = isCollapsed,
                                        onToggleCollapse = { onToggleSection(section.key) },
                                    )
                                }
                                if (!isCollapsed) {
                                    items(items = sessions, key = { "${section.key}-${it.id}" }) { session ->
                                        chatRow(session, false, state.categoryOf(session), 0.dp)
                                    }
                                }
                            }
                        days(lists.above)
                        val shown = lists.headings.mapNotNull { it.name }
                        val foldersCollapsed = folders && "folders" in collapsedSections
                        if (folders && shown.isNotEmpty()) {
                            item(key = "header-folders") {
                                ConduitSectionHeader(
                                    title = tr("Folders"),
                                    count = shown.size,
                                    collapsed = foldersCollapsed,
                                    onToggleCollapse = { onToggleSection("folders") },
                                    trailing = {
                                        if (foldersCollapsed) {
                                            HiddenChatMarks(lists.headings.flatMap { it.items }, needsApproval)
                                        }
                                    },
                                )
                            }
                        }
                        if (!foldersCollapsed) lists.headings.forEach { heading ->
                            val chats = heading.items
                            val folded = if (folders) heading.id !in state.openFolders else heading.id in state.foldedCategories
                            val inFull = heading.id in categoriesShownInFull
                            val listed = when {
                                folded -> emptyList()
                                inFull -> chats
                                else -> chats.take(CategorizedChats.PREVIEW_COUNT)
                            }
                            // What a fold or Show more hides still says that it waits.
                            val hidden = chats.drop(listed.size)
                            item(key = "category-header-${heading.id}") {
                                if (folders) ChatFolderRow(
                                    name = heading.name.orEmpty(),
                                    chats = chats,
                                    closed = folded,
                                    needsApproval = needsApproval,
                                    working = working,
                                    previews = state.chatPreviews,
                                    showPreview = showChatPreview,
                                    names = shown,
                                    actions = categoryActions,
                                ) else ChatCategoryHeading(
                                    name = heading.name.orEmpty(),
                                    count = chats.size,
                                    folded = folded,
                                    hiddenUnread = hidden.any { it.unread == true },
                                    hiddenWaiting = hidden.count(needsApproval),
                                    names = shown,
                                    actions = categoryActions,
                                )
                            }
                            val indent = if (folders) FOLDER_INDENT else 0.dp
                            items(items = listed, key = { "category-${heading.id}-${it.id}" }) { session ->
                                chatRow(session, false, null, indent)
                            }
                            if (!folded && chats.size > CategorizedChats.PREVIEW_COUNT) {
                                item(key = "category-more-${heading.id}") {
                                    TextButton(
                                        onClick = {
                                            categoriesShownInFull = BotCategoryOps.toggled(categoriesShownInFull, heading.id)
                                        },
                                        modifier = Modifier.padding(start = 4.dp + indent, end = 4.dp),
                                    ) {
                                        Text(
                                            text = if (inFull) tr("Show fewer") else trf("Show %s more", hidden.size),
                                            color = ConduitColors.Accent,
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        if (folders && !inFull) {
                                            Spacer(Modifier.width(ConduitSpacing.SM))
                                            HiddenChatMarks(hidden, needsApproval)
                                        }
                                    }
                                }
                            }
                        }
                        days(lists.below)
                    }
                }

                if (offersDesktop && !isFilterActive && searchQuery.isBlank()) {
                    item(key = "conduit-desktop") {
                        ConduitDesktopCard(
                            onRetire = onRetireDesktopOffer,
                            modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun V2ChatsTopBar(
    profiles: List<String>,
    currentProfile: String,
    allPicked: Boolean,
    onUseFolders: (Boolean) -> Unit,
    combinesDashboards: Boolean,
    onOpenAll: () -> Unit,
    botsByName: Map<String, BotProfile>,
    botStatuses: Map<String, BotPortraitStatus>,
    needsYouItems: List<NeedsYouItem>,
    botPictures: Map<String, ImageBitmap>,
    profilePictures: BotPictureCache,
    activeProfileHasUnread: Boolean,
    state: SessionsUiState,
    localFilter: LocalChatFilter,
    activeFilterLabel: String,
    isFilterActive: Boolean,
    searchExpanded: Boolean,
    searchQuery: String,
    needsYouCount: Int,
    inboxAvailable: Boolean,
    inboxUnreadCount: Int,
    canReorderPinned: Boolean,
    onPickProfile: (String) -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenDashboards: () -> Unit,
    onSelectFilter: (SessionsFilter, LocalChatFilter) -> Unit,
    onSelectSources: (Set<SessionSource>) -> Unit,
    onHideSources: (Set<SessionSource>) -> Unit,
    onToggleSearch: () -> Unit,
    onOpenNeedsYou: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenGroups: () -> Unit,
    onNewChat: () -> Unit,
    onPulse: () -> Unit,
    onProjects: () -> Unit,
    onOpenCapabilities: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenArtifacts: () -> Unit,
    onOpenScheduledJobs: () -> Unit,
    onOpenReorderPinned: () -> Unit,
) {
    var filterMenuOpen by remember { mutableStateOf(false) }
    var showInChatsOpen by remember { mutableStateOf(false) }
    var overflowMenuOpen by remember { mutableStateOf(false) }

    ClampedFontScale(maxFontScale = 1.35f) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 4.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Row 1: Full-bleed edge-faded horizontal profile strip (V2ProfileStrip 1:1)
            V2ProfileStripRow(
                profiles = profiles,
                currentProfile = currentProfile.takeUnless { allPicked },
                combinesDashboards = combinesDashboards,
                botsByName = botsByName,
                botStatuses = botStatuses,
                needsYouItems = needsYouItems,
                botPictures = botPictures,
                profilePictures = profilePictures,
                activeProfileHasUnread = activeProfileHasUnread,
                onPickProfile = onPickProfile,
                onOpenAllProfiles = onOpenAll,
                onLongPressActive = onOpenDashboards,
            )

            // Row 2: Leading labelled Filter dropdown pill + trailing ConduitControlCapsule
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    ConduitGlassControl(
                        cornerRadius = ConduitRadius.ControlCapsule,
                        onClick = { filterMenuOpen = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = null,
                                tint = if (isFilterActive) ConduitColors.Accent else ConduitColors.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = activeFilterLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isFilterActive) ConduitColors.Accent else ConduitColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            hiddenSourcesLabel(state.hiddenSources)?.let { hidden ->
                                Icon(
                                    imageVector = Icons.Rounded.VisibilityOff,
                                    contentDescription = hidden,
                                    tint = ConduitColors.TextSecondary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = tr("Filter chats"),
                                tint = ConduitColors.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    ConduitDropdownMenu(
                        expanded = filterMenuOpen,
                        onDismissRequest = { filterMenuOpen = false },
                    ) {
                        val options = listOf(
                            Triple(tr("All"), Icons.Rounded.Forum, Pair(SessionsFilter.All, LocalChatFilter.None)),
                            Triple(tr("Needs you"), Icons.Rounded.NotificationsActive, Pair(SessionsFilter.All, LocalChatFilter.Unread)),
                            Triple(tr("Pinned"), Icons.Rounded.PushPin, Pair(SessionsFilter.All, LocalChatFilter.Pinned)),
                            Triple(tr("In progress"), Icons.Rounded.Pending, Pair(SessionsFilter.InProgress, LocalChatFilter.None)),
                            Triple(tr("Done"), Icons.Rounded.CheckCircle, Pair(SessionsFilter.Done, LocalChatFilter.None)),
                            Triple(tr("Scheduled"), Icons.Rounded.Schedule, Pair(SessionsFilter.Scheduled, LocalChatFilter.None)),
                        )
                        val all = options.first().third
                        options.forEach { (label, icon, target) ->
                            FilterMenuItem(
                                label = label,
                                icon = icon,
                                selected = target == Pair(state.filter, localFilter) &&
                                    (target != all || state.sources.isEmpty()),
                                onClick = {
                                    filterMenuOpen = false
                                    onSelectFilter(target.first, target.second)
                                },
                            )
                        }
                        if (!allPicked) {
                            CategoryDisplay(state.useFolders) {
                                onUseFolders(it)
                                filterMenuOpen = false
                            }
                        }
                        ChatSourceFilters(
                            state = state,
                            onSelect = onSelectSources,
                            onShowInChats = {
                                filterMenuOpen = false
                                showInChatsOpen = true
                            }.takeUnless { allPicked },
                        )
                    }
                    ShowInChatsMenu(
                        expanded = showInChatsOpen,
                        state = state,
                        onHide = onHideSources,
                        onDismiss = { showInChatsOpen = false },
                    )
                }

                Box {
                    ConduitControlCapsule {
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.Search,
                            contentDescription = tr("Search chats"),
                            tint = if (searchExpanded || searchQuery.isNotEmpty()) ConduitColors.Accent else ConduitColors.TextPrimary,
                            onClick = onToggleSearch,
                        )
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.NotificationsActive,
                            contentDescription = if (needsYouCount > 0) trf("%s waiting", needsYouCount) else tr("Needs you"),
                            tint = if (needsYouCount > 0) ConduitColors.Attention else ConduitColors.TextPrimary,
                            dotColor = if (needsYouCount > 0) ConduitColors.Attention else null,
                            onClick = onOpenNeedsYou,
                        )
                        if (inboxAvailable) {
                            ConduitCapsuleIconButton(
                                icon = Icons.Rounded.Inbox,
                                contentDescription = inboxContentDescription(inboxUnreadCount),
                                dotColor = if (inboxUnreadCount > 0) ConduitColors.Accent else null,
                                onClick = onOpenInbox,
                            )
                        }
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.Groups,
                            contentDescription = tr("Group Chats"),
                            onClick = onOpenGroups,
                        )
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.Add,
                            contentDescription = tr("New chat"),
                            onClick = onNewChat,
                        )
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.MoreHoriz,
                            contentDescription = tr("More options"),
                            onClick = { overflowMenuOpen = true },
                        )
                    }

                    ConduitDropdownMenu(
                        expanded = overflowMenuOpen,
                        onDismissRequest = { overflowMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(tr("Pulse")) },
                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onPulse() },
                        )
                        DropdownMenuItem(
                            text = { Text(tr("Projects")) },
                            leadingIcon = { Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onProjects() },
                        )
                        DropdownMenuItem(
                            text = { Text(tr("Capabilities")) },
                            leadingIcon = { Icon(Icons.Rounded.Hub, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onOpenCapabilities() },
                        )
                        DropdownMenuItem(
                            text = { Text(tr("Workspace")) },
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onOpenWorkspace() },
                        )
                        DropdownMenuItem(
                            text = { Text(tr("Artifacts")) },
                            leadingIcon = { Icon(Icons.Rounded.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onOpenArtifacts() },
                        )
                        DropdownMenuItem(
                            text = { Text(tr("Scheduled Jobs")) },
                            leadingIcon = { Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onOpenScheduledJobs() },
                        )
                        DropdownMenuItem(
                            text = { Text(tr("Saved dashboards")) },
                            leadingIcon = { Icon(Icons.Rounded.Dns, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { overflowMenuOpen = false; onOpenDashboards() },
                        )
                        if (canReorderPinned) {
                            DropdownMenuItem(
                                text = { Text(tr("Reorder pinned chats")) },
                                leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = { overflowMenuOpen = false; onOpenReorderPinned() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun V2ProfileStripRow(
    profiles: List<String>,
    /** Null while All is picked. */
    currentProfile: String?,
    combinesDashboards: Boolean,
    botsByName: Map<String, BotProfile>,
    botStatuses: Map<String, BotPortraitStatus>,
    needsYouItems: List<NeedsYouItem>,
    botPictures: Map<String, ImageBitmap>,
    profilePictures: BotPictureCache,
    activeProfileHasUnread: Boolean,
    onPickProfile: (String) -> Unit,
    onOpenAllProfiles: () -> Unit,
    onLongPressActive: () -> Unit,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val scrollState = rememberScrollState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalEdgeFade(fadeWidth = 16.dp)
            .horizontalScroll(scrollState)
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // "All" stack pill when multiple profiles exist, here or on another combined dashboard
        if (profiles.size > 1 || combinesDashboards) {
            val allLabel = tr("All")
            val allPicked = currentProfile == null
            Box(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = allLabel
                        selected = allPicked
                    }
                    .then(
                        if (allPicked) {
                            Modifier
                                .clip(RoundedCornerShape(ConduitRadius.SettingsCard))
                                .background(ConduitColors.GlassBarFill)
                        } else {
                            Modifier
                        },
                    )
                    .combinedClickable(
                        onClick = {
                            Haptics.tap(view)
                            onOpenAllProfiles()
                        },
                    )
                    .padding(3.dp)
                    .alpha(if (allPicked) 1f else 0.76f),
                contentAlignment = Alignment.Center,
            ) {
                AllProfilesAvatarStack(
                    profiles = profiles.take(3),
                    botsByName = botsByName,
                    botPictures = botPictures,
                    profilePictures = profilePictures,
                )
            }
        }

        profiles.forEach { profile ->
            key(profile) {
                val isActive = profile == currentProfile
                val bot = resolveBotProfile(profile, botsByName)
                val picture = botPictures[profile]
                    ?: profilePictures.pictures[profile]
                    ?: bot?.let { botPictures[it.name] ?: profilePictures.pictures[it.name] }
                val waitingCount = BotsWorkstreamsLogic.waitingCountForProfile(
                    profile = profile,
                    botStatuses = botStatuses,
                    needsYouItems = needsYouItems,
                )
                val hasUnread = isActive && activeProfileHasUnread
                val displayName = profileDisplayName(profile, botsByName)
                val chipDescription = buildString {
                    append(displayName)
                    if (waitingCount > 0) append(", ").append(trf("%s waiting", waitingCount))
                    if (hasUnread) append(", ").append(tr("Unread"))
                }
                val avatarAlpha by animateFloatAsState(
                    targetValue = if (isActive) 1f else 0.66f,
                    animationSpec = ConduitMotion.easeSpec(reduceMotion),
                    label = "profileChipAlpha",
                )
                val pillFill by animateColorAsState(
                    targetValue = if (isActive) ConduitColors.GlassBarFill else Color.Transparent,
                    animationSpec = ConduitMotion.easeSpec(reduceMotion),
                    label = "profileChipFill",
                )
                val pillShape = RoundedCornerShape(ConduitRadius.SettingsCard)

                Box(
                    modifier = Modifier
                        .animateContentSize(animationSpec = ConduitMotion.overshootSpec(reduceMotion))
                        .heightIn(min = 44.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = chipDescription
                            selected = isActive
                        }
                        .clip(pillShape)
                        .background(pillFill, pillShape)
                        .then(
                            if (isActive) {
                                Modifier.border(
                                    width = 1.dp,
                                    brush = ConduitColors.glassBorderBrush(),
                                    shape = pillShape,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .combinedClickable(
                            onClick = {
                                Haptics.tap(view)
                                onPickProfile(profile)
                            },
                            onLongClickLabel = tr("Switch dashboard"),
                            onLongClick = if (isActive) {
                                {
                                    Haptics.tap(view)
                                    onLongPressActive()
                                }
                            } else {
                                null
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.alpha(avatarAlpha)) {
                            ProfileChipAvatar(
                                profile = profile,
                                bot = bot,
                                picture = picture,
                                pictures = profilePictures,
                                isActive = isActive,
                                waitingCount = waitingCount,
                                hasUnread = hasUnread,
                            )
                        }
                        AnimatedVisibility(
                            visible = isActive,
                            enter = expandHorizontally(ConduitMotion.overshootSpec(reduceMotion)) + fadeIn(),
                            exit = shrinkHorizontally(ConduitMotion.easeSpec(reduceMotion)) + fadeOut(),
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ConduitColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 7.dp, end = 9.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileChipAvatar(
    profile: String,
    bot: BotProfile?,
    picture: ImageBitmap?,
    pictures: BotPictureCache,
    isActive: Boolean,
    waitingCount: Int,
    hasUnread: Boolean,
) {
    Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .then(
                    if (isActive) Modifier.border(1.5.dp, ConduitColors.Accent, CircleShape)
                    else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            ProfileAvatarContent(
                profile = profile,
                bot = bot,
                picture = picture,
                pictures = pictures,
                size = 34.dp,
            )
        }
        if (waitingCount > 0) {
            NeedsYouCountBadge(
                count = waitingCount,
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 5.dp, y = (-4).dp),
            )
        } else if (hasUnread) {
            ConduitUnreadDot(
                size = 9.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 1.dp, y = (-1).dp),
            )
        }
    }
}

@Composable
private fun ProfileAvatarContent(
    profile: String,
    bot: BotProfile?,
    picture: ImageBitmap?,
    pictures: BotPictureCache,
    size: Dp,
) {
    if (bot != null) {
        val resolved = (picture ?: pictures.pictures[bot.name]).takeIf { bot.hasAvatar }
        // Also reads a changed picture again, and forgets one that was removed.
        if (resolved == null || bot.name in pictures.pictures) {
            LaunchedEffect(pictures, bot.name, bot.hasAvatar, bot.pictureRevision) { pictures.load(bot) }
        }
        BotFace(bot, size = size, picture = resolved)
    } else {
        NamedFace(profile, profileDisplayName(profile), size = size, pictures = pictures)
    }
}

/** Up to 3 overlapping `22.dp` circular faces inside a `34.dp` ring for the Chats "All" chip. */
@Composable
private fun AllProfilesAvatarStack(
    profiles: List<String>,
    botsByName: Map<String, BotProfile>,
    botPictures: Map<String, ImageBitmap>,
    profilePictures: BotPictureCache,
) {
    val shown = profiles.take(3)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(ConduitColors.CardFill)
            .border(1.dp, ConduitColors.Accent.copy(alpha = 0.40f), CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) {
        shown.forEachIndexed { index, profile ->
            Box(
                modifier = Modifier
                    .offset(x = (index * 6).dp)
                    .zIndex((shown.size - index).toFloat())
                    .size(22.dp)
                    .clip(CircleShape)
                    .border(1.dp, ConduitColors.Background, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                ProfileAvatarContent(
                    profile = profile,
                    bot = botsByName[profile],
                    picture = botPictures[profile] ?: profilePictures.pictures[profile],
                    pictures = profilePictures,
                    size = 22.dp,
                )
            }
        }
    }
}

private fun Modifier.horizontalEdgeFade(fadeWidth: Dp): Modifier =
    this
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            val px = fadeWidth.toPx().coerceAtMost(size.width * 0.2f)
            if (px > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        1.0f to Color.Black,
                        startX = 0f,
                        endX = px,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(px, size.height),
                    blendMode = BlendMode.DstIn,
                )
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.0f to Color.Black,
                        1.0f to Color.Transparent,
                        startX = size.width - px,
                        endX = size.width,
                    ),
                    topLeft = Offset(size.width - px, 0f),
                    size = Size(px, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
        }

@Composable
private fun ProjectSummaryShelfRow(
    project: ProjectSummary,
    onClick: () -> Unit,
) {
    val tint = project.colorHex?.let { botColorOf(it) } ?: ConduitColors.Accent
    ConduitSettingsCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 3.dp),
        cornerRadius = ConduitRadius.RowHighlight,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConduitSourceCircle(
                icon = if (project.isHome) Icons.Rounded.Home else Icons.Rounded.Folder,
                tint = tint,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                project.primaryPath?.takeIf { it.isNotBlank() }?.let { path ->
                    Text(
                        text = path,
                        style = MaterialTheme.typography.labelMedium,
                        color = ConduitColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (project.sessionCount > 0) {
                Text(
                    text = project.sessionCount.toString(),
                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    color = ConduitColors.TextTertiary,
                )
            }
        }
    }
}

/** A session row with its touch-and-hold `Icons.Rounded.*` menu. */
@Composable
private fun SessionRowWithMenu(
    session: SessionSummary,
    pinned: Boolean,
    done: Boolean,
    muted: Boolean,
    isRunning: Boolean,
    needsApproval: Boolean,
    subtitle: String? = null,
    showSubtitle: Boolean = true,
    /** The category a filed chat names where it isn't listed under its heading. */
    category: String? = null,
    onOpen: () -> Unit,
    onAction: (SessionAction) -> Unit,
    /** Offers Mute, Reorder pinned chats and Category, which only one profile's own list has. */
    managesList: Boolean = true,
    indent: Dp = 0.dp,
    leading: (@Composable () -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var muteMenuOpen by remember { mutableStateOf(false) }
    val view = LocalView.current
    Box {
        SessionRow(
            session = session,
            done = done,
            onClick = onOpen,
            onLongClick = {
                Haptics.tap(view)
                menuOpen = true
            },
            pinned = pinned,
            muted = muted,
            isRunning = isRunning,
            needsApproval = needsApproval,
            subtitle = subtitle,
            showSubtitle = showSubtitle,
            leading = leading,
            category = category,
            indent = indent,
        )
        ConduitDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            if (!managesList) {
                // Neither is offered here.
            } else if (muted) {
                DropdownMenuItem(
                    text = { Text(tr("Unmute")) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onAction(SessionAction.Unmute)
                    },
                )
            } else {
                DropdownMenuItem(
                    text = { Text(tr("Mute…")) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsOff,
                            contentDescription = null,
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        muteMenuOpen = true
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(if (pinned) tr("Unpin") else tr("Pin")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuOpen = false
                    onAction(if (pinned) SessionAction.Unpin else SessionAction.Pin)
                },
            )
            if (pinned && managesList) {
                DropdownMenuItem(
                    text = { Text(tr("Reorder pinned chats")) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = null,
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onAction(SessionAction.ReorderPinned)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(if (done) tr("Mark active") else tr("Mark done")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuOpen = false
                    onAction(if (done) SessionAction.MarkNotDone else SessionAction.MarkDone)
                },
            )
            if (managesList && SessionManagement.canFile(session)) {
                DropdownMenuItem(
                    text = { Text(tr("Category")) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onAction(SessionAction.Category)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(tr("Rename…")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuOpen = false
                    onAction(SessionAction.Rename)
                },
            )
            DropdownMenuItem(
                text = { Text(tr("Archive")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Archive,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuOpen = false
                    onAction(SessionAction.Archive)
                },
            )
            DropdownMenuItem(
                text = { Text(tr("Delete"), color = ConduitColors.Error) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = ConduitColors.Error,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuOpen = false
                    onAction(SessionAction.Delete)
                },
            )
        }
        ConduitDropdownMenu(
            expanded = muteMenuOpen,
            onDismissRequest = { muteMenuOpen = false },
        ) {
            listOf(
                tr("For 15 minutes") to SessionAction.MuteFifteenMinutes,
                tr("For 1 hour") to SessionAction.MuteOneHour,
                tr("For 1 day") to SessionAction.MuteOneDay,
                tr("Until I unmute it") to SessionAction.MuteUntilUnmuted,
            ).forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        muteMenuOpen = false
                        onAction(action)
                    },
                )
            }
        }
    }
}

private fun collapseToggle(current: Set<String>, key: String): Set<String> =
    if (current.contains(key)) current - key else current + key

/**
 * One chat row in the V2 sessions list:
 * `38.dp` [ConduitSourceCircle] source-tinted circular icon, unread/waiting corner dots,
 * semibold title + pinned/done icons + tabular timestamp, live working/approve indicator +
 * 1-line preview + trailing status word, and `0.5.dp` hairline divider inset `(66.dp, 16.dp)`.
 *
 * Signature preserves backward compatibility with `ProjectsScreen.kt` (4 required args).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SessionRow(
    session: SessionSummary,
    done: Boolean,
    onClick: () -> Unit,
    /** Opens the row's menu; null where it has none (Bots Home). */
    onLongClick: (() -> Unit)?,
    pinned: Boolean = session.pinned,
    muted: Boolean = false,
    isRunning: Boolean = false,
    needsApproval: Boolean = false,
    /**
     * The derived second line (issue #150: [SessionSubtitle.derive] over
     * the server preview, the saved copy's newest message and the model).
     * Null derives from the row alone, as callers without a saved copy do.
     */
    subtitle: String? = null,
    /** Settings > Appearance > Show chat preview in session list. */
    showSubtitle: Boolean = true,
    /** Drawn in place of the source icon: Chats > All shows whose chat it is. */
    leading: (@Composable () -> Unit)? = null,
    /** The category the chat is filed under, named before the preview. */
    category: String? = null,
    showDivider: Boolean = true,
    indent: Dp = 0.dp,
) {
    val context = LocalContext.current
    // Callers without the setting (Projects) still honour it: the pick is
    // Compose state, read here so the row redraws when it flips (issue #150).
    val showPreviewLine = showSubtitle && AppearanceSettings.showChatPreview
    val preview = subtitle?.takeIf { it.isNotBlank() }
        ?: session.lastMessagePreview?.takeIf { it.isNotBlank() }
        ?: session.preview?.takeIf { it.isNotBlank() }
        ?: session.model?.takeIf { it.isNotBlank() }
    val sourceTint = sessionSourceTint(session, pinned = pinned, needsApproval = needsApproval)
    val sourceIcon = sessionSourceIcon(session)
    val highlightShape = RoundedCornerShape(ConduitRadius.RowHighlight)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 1.dp)
                .clip(highlightShape)
                .combinedClickable(
                    onClickLabel = tr("Open chat"),
                    onLongClickLabel = tr("Chat actions"),
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(start = 10.dp + indent, top = 11.dp, end = 10.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                if (leading != null) {
                    leading()
                } else {
                    ConduitSourceCircle(
                        icon = sourceIcon,
                        tint = sourceTint.copy(alpha = if (done) 0.55f else 1f),
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                }
                if (session.unread == true) {
                    ConduitUnreadDot(
                        size = 9.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 1.dp, y = (-1).dp)
                            .semantics { stateDescription = tr("Unread") },
                    )
                }
                if (needsApproval) {
                    NeedsYouDot(
                        size = 9.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 1.dp, y = 1.dp),
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                // Row 1: Title + marks + tabular timestamp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = session.title.ifBlank { tr("Untitled chat") },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary.copy(alpha = if (done) 0.50f else 1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (pinned) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = tr("Pinned"),
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    if (muted) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsOff,
                            contentDescription = tr("Muted"),
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (done) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = tr("Done"),
                            tint = ConduitColors.Success,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    session.updatedAt?.let { updatedAt ->
                        Text(
                            text = sessionTime(context, updatedAt),
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            color = ConduitColors.TextTertiary,
                            maxLines = 1,
                        )
                    }
                }

                // Row 2: Live status glyph + preview + trailing status label.
                // With the preview setting off the line goes entirely, unless
                // a status word still has to show (issue #150).
                if (showPreviewLine || needsApproval || isRunning || category != null) {
                    val workingState = if (!needsApproval && isRunning && showPreviewLine) tr("Working") else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (workingState != null) {
                                    Modifier.semantics { stateDescription = workingState }
                                } else {
                                    Modifier
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when {
                            needsApproval -> Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = ConduitColors.Attention,
                                modifier = Modifier.size(14.dp),
                            )
                            isRunning -> ConduitOrb(
                                state = OrbState.Working,
                                displaySize = 14.dp,
                            )
                        }
                        if (category != null) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = tr("Category"),
                                tint = ConduitColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = category,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = ConduitColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 120.dp),
                            )
                        }
                        if (showPreviewLine) {
                            Text(
                                text = preview ?: tr("No messages yet"),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextPrimary.copy(alpha = if (done) 0.35f else 0.54f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        when {
                            needsApproval -> Text(
                                text = tr("Approve"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ConduitColors.Attention,
                                maxLines = 1,
                            )
                            isRunning -> Text(
                                text = tr("Working"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ConduitColors.WorkingOrb,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        if (showDivider) ConduitHairlineDivider(insetStart = 66.dp + indent, insetEnd = 16.dp)
    }
}

private fun sessionSourceTint(
    session: SessionSummary,
    pinned: Boolean,
    needsApproval: Boolean,
): Color {
    val src = session.source?.trim()?.lowercase(Locale.ROOT)
    return when {
        needsApproval -> ConduitColors.Attention
        src == "voice" -> ConduitColors.Voice
        src == "cron" -> ConduitColors.Scheduled
        pinned -> ConduitColors.Accent
        else -> ConduitColors.AuraText
    }
}

private fun sessionSourceIcon(session: SessionSummary): ImageVector {
    val src = session.source?.trim()?.lowercase(Locale.ROOT)
    return when (src) {
        "voice" -> Icons.Rounded.Mic
        "desktop", "gui" -> Icons.Rounded.Computer
        else -> session.chatSource.icon
    }
}

@Composable
private fun AppLanguageSubpage(onBack: () -> Unit) {
    val context = LocalContext.current
    val selectedTag = AppLanguageController.selection
    val options = remember {
        listOf(AppLanguages.SYSTEM to tr("System Default")) +
            AppLanguages.shipped.map { it.tag to it.name }
    }

    SettingsSubpageScaffold(
        title = tr("App Language"),
        subtitle = tr("Instant locale switch"),
        onBack = onBack,
        anchorItemKeys = mapOf(tr("App Language") to "language-card"),
    ) {
        item(key = "language-card") {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    options.forEachIndexed { index, (tag, label) ->
                        if (index > 0) ConduitHairlineDivider(insetStart = 16.dp, insetEnd = 16.dp)
                        val isSelected = tag == selectedTag
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    context.findFragmentActivity()?.let { activity ->
                                        AppLanguageController.select(activity, tag)
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = ConduitColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Day sections, timestamps, updating pill & activity helper (preserved API)
// ---------------------------------------------------------------------------

/**
 * A day bucket of the Chats list: [key] is the stable value that picks its
 * collapse state (a day key from [ChatListSections.KEYS]), [title] is what
 * the header shows, in the app language.
 */
internal data class DaySection(val key: String, val title: String)

fun daySectionLabel(epochSeconds: Double, nowMillis: Long): String =
    daySectionTitle(daySectionKey(epochSeconds, nowMillis))

/**
 * The stable key of the bucket [epochSeconds] falls in, for the collapse
 * state. It is kept apart from the translated label so a Chinese "今天" is
 * still the "today" section, open on a first launch.
 */
fun daySectionKey(epochSeconds: Double, nowMillis: Long): String {
    val cal = Calendar.getInstance()
    cal.timeInMillis = nowMillis
    val todayStart = cal.clone() as Calendar
    todayStart.set(Calendar.HOUR_OF_DAY, 0)
    todayStart.set(Calendar.MINUTE, 0)
    todayStart.set(Calendar.SECOND, 0)
    todayStart.set(Calendar.MILLISECOND, 0)
    val startOfYesterday = (todayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val startOfWeek = (todayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -6) }
    val dateMs = (if (epochSeconds > 1e12) epochSeconds / 1000.0 else epochSeconds) * 1000.0
    return when {
        dateMs >= todayStart.timeInMillis -> "today"
        dateMs >= startOfYesterday.timeInMillis -> "yesterday"
        dateMs >= startOfWeek.timeInMillis -> "lastSevenDays"
        else -> "older"
    }
}

/** A day bucket's header text, in the app language. */
internal fun daySectionTitle(key: String): String = when (key) {
    "today" -> tr("Today")
    "yesterday" -> tr("Yesterday")
    "lastSevenDays" -> tr("Last 7 days")
    else -> tr("Older")
}

private fun groupByDay(sessions: List<SessionSummary>): List<Pair<DaySection, List<SessionSummary>>> {
    val now = Calendar.getInstance()
    val order = listOf("today", "yesterday", "lastSevenDays", "older")
    val buckets = linkedMapOf<String, MutableList<SessionSummary>>()
    order.forEach { buckets[it] = mutableListOf() }
    sessions.forEach { s ->
        val epoch = s.updatedAt ?: 0.0
        val key = daySectionKey(epoch, now.timeInMillis)
        buckets.getOrPut(key) { mutableListOf() }.add(s)
    }
    return order.mapNotNull { k ->
        buckets[k]?.takeIf { it.isNotEmpty() }?.let { DaySection(k, daySectionTitle(k)) to it }
    }
}

/**
 * A row's time: clock time alone today, else abbreviated day and time.
 */
internal fun sessionTime(context: android.content.Context, epochSeconds: Double): String {
    val then = (if (epochSeconds > 1e12) epochSeconds else epochSeconds * 1000.0).toLong()
    val date = Date(then)
    val now = Calendar.getInstance()
    val was = Calendar.getInstance().apply { timeInMillis = then }
    val sameDay = now.get(Calendar.YEAR) == was.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == was.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) {
        null
    } else {
        DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMdjm")
    }
    val format = if (pattern == null) {
        DateFormat.getTimeFormat(context)
    } else {
        SimpleDateFormat(pattern, Locale.getDefault())
    }
    return format.format(date)
}

/**
 * Whether the Chats list says "Updating…" over its rows: rows are on screen and a read
 * or a connecting socket is on its way. A pull to refresh has its own spinner, and
 * a list with no rows says "Loading…" itself.
 */
internal fun showsChatListUpdating(state: SessionsUiState, socketState: SocketState): Boolean =
    !state.refreshing &&
        (state.pinned.isNotEmpty() || state.recent.isNotEmpty()) &&
        (state.reading || socketState == SocketState.Connecting)

/** Between reads of the waiting list while on screen (iOS `NeedsYouStore.pollInterval`). */
private const val NEEDS_YOU_POLL_MS = 20_000L
private const val UPDATING_SHOW_DELAY_MS = 400L
private const val UPDATING_HIDE_DELAY_MS = 300L

/**
 * "Updating…" pill floating calmly above the bottom capsule bar while rows that may be
 * out of date are read again.
 */
@Composable
fun ChatListUpdatingPill(isUpdating: Boolean) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(isUpdating) {
        delay(if (isUpdating) UPDATING_SHOW_DELAY_MS else UPDATING_HIDE_DELAY_MS)
        if (shown != isUpdating) shown = isUpdating
    }
    val bottomChrome = LocalShellBottomChrome.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = bottomChrome + 8.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (shown) {
            ConduitGlassControl(cornerRadius = 20.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        color = ConduitColors.TextSecondary,
                        strokeWidth = 1.5.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tr("Updating…"),
                        style = MaterialTheme.typography.labelMedium,
                        color = ConduitColors.TextSecondary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The activity behind a Compose context (the context may be wrapped for the app language). */
internal fun android.content.Context.findFragmentActivity(): androidx.fragment.app.FragmentActivity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is androidx.fragment.app.FragmentActivity) return c
        c = c.baseContext
    }
    return null
}
