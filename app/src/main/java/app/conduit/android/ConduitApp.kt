package app.conduit.android

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import app.conduit.android.data.AgentSettingsSync
import app.conduit.android.data.AgentSettingsTarget
import app.conduit.android.data.AndroidOutboxStorage
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.BotPictureStore
import app.conduit.android.data.BotWorkAction
import app.conduit.android.data.BotWorkDiskCache
import app.conduit.android.data.BotWorkManageAction
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.ChatCache
import app.conduit.android.data.ChatCategoriesScope
import app.conduit.android.data.ChatCategoriesStore
import app.conduit.android.data.CombinedDashboards
import app.conduit.android.data.Connection
import app.conduit.android.data.AppLock
import app.conduit.android.data.CredentialStore
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.DeviceChatCategoriesStorage
import app.conduit.android.data.CronPins
import app.conduit.android.data.FeedDots
import app.conduit.android.data.FeedIcons
import app.conduit.android.data.FeedOrders
import app.conduit.android.data.DashboardRegistry
import app.conduit.android.data.DiagLog
import app.conduit.android.data.EncryptedCredentialStore
import app.conduit.android.data.EncryptedRegistryStorage
import app.conduit.android.data.FeedSource
import app.conduit.android.data.FeedsStore
import app.conduit.android.data.HermesInboxStore
import app.conduit.android.data.HiddenChatSources
import app.conduit.android.data.KeptCredentialStore
import app.conduit.android.data.KeptDashboard
import app.conduit.android.data.ModelPickerPrefs
import app.conduit.android.data.NeedsYouStore
import app.conduit.android.data.NotifierPluginCapabilities
import app.conduit.android.data.OutboxDrainController
import app.conduit.android.data.RegistryCredentialStore
import app.conduit.android.data.InstallationId
import app.conduit.android.data.PinnedChatOrders
import app.conduit.android.data.SavedDashboardEntry
import app.conduit.android.data.PinnedReplies
import app.conduit.android.data.ReplySpeedSetting
import app.conduit.android.data.WorkspaceTextCache
import app.conduit.android.assistant.AssistantActivity
import app.conduit.android.assistant.AssistantContextStore
import app.conduit.android.assistant.AssistantPrefs
import app.conduit.android.data.normalizeDashboardScope
import app.conduit.android.launch.AppShortcuts
import app.conduit.android.launch.ChatIndex
import app.conduit.android.launch.ChatIndexContext
import app.conduit.android.launch.ChatShortcutIndexer
import app.conduit.android.launch.ScreenQuestionStore
import app.conduit.android.launch.ThingLookupBus
import app.conduit.android.net.BoundDestinationChangedException
import app.conduit.android.net.CloudflareAccessCell
import app.conduit.android.net.CloudflareAccessHolder
import app.conduit.android.net.CloudflareAccessInterceptor
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.net.CustomHeadersInterceptor
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.StreamEvent
import app.conduit.android.push.AndroidLiveTurnNotifier
import app.conduit.android.push.ChatOnScreenSync
import app.conduit.android.push.DashboardRequest
import app.conduit.android.push.DirectHostPushWatcher
import app.conduit.android.push.DirectNotificationService
import app.conduit.android.push.DirectPollMemory
import app.conduit.android.push.DirectPushJobService
import app.conduit.android.push.DirectWebSocketBridge
import app.conduit.android.push.EncryptedPushStore
import app.conduit.android.push.FileSeenStore
import app.conduit.android.push.FirebaseMessagingToken
import app.conduit.android.push.FirebaseRuntime
import app.conduit.android.push.LiveTurnController
import app.conduit.android.push.NotificationAvatarCache
import app.conduit.android.push.OutboxDrainJobService
import app.conduit.android.push.PushNotifier
import app.conduit.android.push.PushPairingClient
import app.conduit.android.push.PushService
import app.conduit.android.push.PushStore
import app.conduit.android.push.RelayClient
import app.conduit.android.push.SeenStore
import app.conduit.android.push.UnifiedPushConnector
import app.conduit.android.push.VisibleChat
import app.conduit.android.push.directPollIntervalMs
import app.conduit.android.push.directFeedsPollIntervalMs
import app.conduit.android.push.directRingsPollIntervalMs
import app.conduit.android.calls.IncomingCalls
import app.conduit.android.launch.AndroidShortcutInboxStorage
import app.conduit.android.launch.ShortcutInboxController
import app.conduit.android.launch.ShortcutInboxRequest
import app.conduit.android.launch.ShortcutInboxScope
import app.conduit.android.launch.ShortcutInboxUnavailable
import app.conduit.android.update.UpdateNotifier
import app.conduit.android.ui.ConduitConnection
import app.conduit.android.ui.ConnectionAdapter
import app.conduit.android.net.AuthError
import app.conduit.android.ui.ChatViewModel
import app.conduit.android.ui.HeldSends
import app.conduit.android.ui.InlineAudio
import app.conduit.android.ui.VoiceLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Application: owns one [OkHttpClient] (pingInterval 25s for WebSocket
 * protocol pings, readTimeout 0 for the socket), one [Connection] on an
 * application `CoroutineScope(SupervisorJob() + Dispatchers.Default)`, and
 * [EncryptedCredentialStore].
 */
class ConduitApp : Application() {
    /** Saved mini apps without their pages, for the mini app guide (see onCreate). */
    @Volatile private var miniAppIndex: List<app.conduit.android.data.MiniAppRecord> = emptyList()

    /** Application-lifetime scope. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** One shared OkHttp client. */
    lateinit var httpClient: OkHttpClient
        private set

    /** One Connection. */
    lateinit var connection: Connection
        private set

    /** [ConduitConnection] adapter over [connection]. */
    lateinit var conduitConnection: ConduitConnection
        private set

    /** The combined dashboards kept connected beside the one on screen (Settings > Saved Dashboards). */
    lateinit var combinedDashboards: CombinedDashboards
        private set

    /** What this phone's notifications know a chat's dashboard by: [far], or the one on screen for null. */
    fun pushIdOf(far: KeptDashboard?): String? =
        if (far != null) pushService.dashboardIdOf(far.baseUrl) else pushService.signedInDashboardId()

    private fun openKeptDashboard(
        entry: SavedDashboardEntry,
        client: (CloudflareAccessCell) -> OkHttpClient,
    ): KeptDashboard {
        val access = CloudflareAccessCell()
        val store = KeptCredentialStore(dashboardRegistry, entry.id)
        val scope = CoroutineScope(SupervisorJob(appScope.coroutineContext[Job]) + Dispatchers.Default)
        val connection = Connection(
            store = store,
            http = client(access),
            scope = scope,
            log = { android.util.Log.i("Conduit", "kept: $it") },
            installationId = InstallationId.of(this),
            deviceName = android.os.Build.MODEL.orEmpty(),
            appVersion = appVersionName(),
            autoRefreshPluginCapabilities = true,
            access = access,
            readsReplyAloud = ::readsReplyAloud,
        )
        return KeptDashboard(
            id = entry.id,
            baseUrl = entry.baseUrl,
            connection = connection,
            botWork = BotWorkStore(
                api = connection::botWorkApi,
                isConnected = { connection.state.value == SocketState.Open },
                servesWorkstreams = { connection.servesBotWorkstreams },
                backgroundScope = scope,
            ),
            store = store,
            scope = scope,
        )
    }

    /** Debounced (2 s) index of pinned, recent and bot chats as long-lived launcher shortcuts. */
    lateinit var chatShortcuts: ChatShortcutIndexer
        private set

    /** Ask Hermes About Screen state: pending screenshots, parked capture, foreground tracking, last-used. */
    lateinit var screenQuestions: ScreenQuestionStore
        private set

    /** Single-slot RAM handoff from the default-assistant session to its overlay. */
    val assistantContext = AssistantContextStore()

    /** Default-assistant choices (Settings > Voice > Digital assistant). */
    lateinit var assistantPrefs: AssistantPrefs
        private set

    /** Encrypted credential persistence (the active dashboard's sign-in). */
    lateinit var credentialStore: CredentialStore
        private set

    /** Every dashboard saved on this phone with its own sign-in. */
    lateinit var dashboardRegistry: DashboardRegistry
        private set

    /** The biometric unlock a saved sign-in can ask for at launch. */
    val appLock = AppLock()

    /** Offline copy of the Chats list and opened chats, kept in `filesDir` so the OS cannot evict it. */
    lateinit var chatCache: ChatCache
        private set

    /** Serialized background drainer for persisted encrypted outbox sends. */
    lateinit var outboxDrainController: OutboxDrainController
        private set

    /** Bot pictures kept on this device (`filesDir/bot-pictures`), shared by every face. */
    lateinit var botPictureStore: BotPictureStore
        private set

    /** Workspace text previews kept on this device (`filesDir/workspace-cache`). */
    lateinit var workspaceTextCache: WorkspaceTextCache
        private set

    /** Offline disk cache for raw `/api/plugins/conduit_push/workstreams` JSON (`filesDir/bot-work-cache`). */
    lateinit var botWorkCache: BotWorkDiskCache
        private set

    /** App-scoped reactive store for all bots' workstreams, resolved lists, and unlisted session IDs. */
    lateinit var botWorkStore: BotWorkStore
        private set

    /** Active dashboard identifier shared by [botWorkCache] and [needsYouStore]. */
    fun activeWorkDashboardScope(): String? =
        (dashboardRegistry.activeId()?.takeIf { it.isNotBlank() }
            ?: (connection.savedCredentials()?.baseUrl ?: credentialStore.load()?.baseUrl)
                ?.trim()
                ?.trimEnd('/')
                ?.lowercase())
            ?.takeIf { it.isNotBlank() }

    private fun currentDashboardScope(): String =
        normalizeDashboardScope(connection.savedCredentials()?.baseUrl ?: credentialStore.load()?.baseUrl)

    /** True when the active signed-in dashboard has any runnable plain-Send outbox entry and healthy credentials. */
    fun hasPendingOutboxForActiveDashboard(includeOpen: Boolean = true, includeSending: Boolean = false): Boolean =
        !connection.hasTerminalAuthError &&
            HeldSends.hasPendingForDashboard(currentDashboardScope(), includeOpen = includeOpen, includeSending = includeSending)

    /** Keeps [OutboxDrainJobService] armed while the active dashboard has pending/in-flight entries and the app is unlocked. */
    fun syncOutboxSchedule() {
        if (hasPendingOutboxForActiveDashboard(includeOpen = true, includeSending = true) && !appLock.locked.value) {
            OutboxDrainJobService.schedule(this)
        } else {
            OutboxDrainJobService.cancel(this)
        }
    }

    /** Keeps [app.conduit.android.health.HealthSyncJobService] aligned with sign-in, lock, and Health Connect state. */
    fun syncHealthSchedule() {
        val action = if (credentialStore.load() == null || appLock.locked.value) {
            app.conduit.android.health.HealthSyncJobService.ScheduleAction.CANCEL
        } else {
            healthController.backgroundScheduleAction()
        }
        when (action) {
            app.conduit.android.health.HealthSyncJobService.ScheduleAction.SCHEDULE -> app.conduit.android.health.HealthSyncJobService.schedule(this)
            app.conduit.android.health.HealthSyncJobService.ScheduleAction.KEEP_EXISTING -> Unit
            app.conduit.android.health.HealthSyncJobService.ScheduleAction.CANCEL -> app.conduit.android.health.HealthSyncJobService.cancel(this)
        }
    }

    /** App-scoped store for `GET /api/plugins/conduit_push/waiting` items (approvals, questions, workstreams). */
    val needsYouStore: NeedsYouStore = NeedsYouStore()

    /** App-scoped store for Hermes scheduled-job Inbox (`inbox.list` / `inbox.read`). */
    lateinit var hermesInboxStore: HermesInboxStore
        private set

    /** App-scoped store for the Inbox feeds the notifier plugin keeps, over every profile. */
    lateinit var feedsStore: FeedsStore
        private set

    /** App-scoped chat categories of the open dashboard, shared with the person's other devices. */
    lateinit var chatCategories: ChatCategoriesStore
        private set

    @Volatile
    private var lastKnownBotProfiles: List<String> = emptyList()

    @Volatile
    private var lastPluginCapabilities: NotifierPluginCapabilities? = null

    /** The push pairing service: relay registration, pairing and encryption keys. */
    lateinit var pushService: PushService
        private set

    /** The push store: pairing keys, the trust facts, and dashboard ids. */
    lateinit var pushStore: PushStore
        private set

    /** The sealed pushes already seen, shared by delivery and the notification's answers. */
    lateinit var pushSeen: SeenStore
        private set

    /** What Settings > Notifications calls to turn notifications on, pair and check. */
    val pushClient: PushPairingClient get() = pushService

    /** Draws a delivered push on the notification channels. */
    lateinit var pushNotifier: PushNotifier
        private set

    /** Drives live ongoing turn-progress notifications for running replies. */
    lateinit var liveTurnController: LiveTurnController
        private set

    /** Disk + memory cache of circular bot avatars for notifications. */
    lateinit var notificationAvatarCache: NotificationAvatarCache
        private set

    /** [profile]'s picture as notifications draw it, or null while there is none. */
    fun notificationPicture(profile: String): android.graphics.Bitmap? = notificationAvatarCache.get(profile, currentDashboardScope())

    private val avatarFillLock = Any()
    private var notificationAvatarFill: Job? = null
    private var rosterScope: String? = null

    /** Direct Connection host poller (foreground loop, live Foreground Service, and JobScheduler sweep). */
    lateinit var directPushWatcher: DirectHostPushWatcher
        private set

    /** Bridges live WebSocket events into instant Direct alerts and immediate watcher sweeps. */
    lateinit var directWebSocketBridge: DirectWebSocketBridge
        private set

    /** Reports the currently visible chat to `PUT /notifications/on-screen`. */
    lateinit var chatOnScreenSync: ChatOnScreenSync
        private set

    @Volatile private var startedActivities: Int = 0
    @Volatile private var startedMainActivities: Int = 0
    @Volatile private var mainActivityRotating: Boolean = false
    @Volatile private var resumedActivities: Int = 0
    @Volatile private var resumedMainActivities: Int = 0
    @Volatile private var resumedAssistantActivities: Int = 0

    fun hasForegroundActivity(): Boolean = startedActivities > 0

    fun hasResumedActivity(): Boolean = resumedActivities > 0

    /** True while [MainActivity] is visible and unlocked (excludes [AssistantActivity] overlay). */
    fun isMainAppInForeground(): Boolean =
        (startedMainActivities > 0 || mainActivityRotating) && !appLock.locked.value

    /** True while [MainActivity] is resumed and unlocked without [AssistantActivity] overlaid. */
    fun canPromptForUpdates(): Boolean =
        resumedMainActivities > 0 && resumedAssistantActivities == 0 && !appLock.locked.value

    /** This phone's voice choices (Settings > Voice). */
    lateinit var voicePrefs: app.conduit.android.voice.VoicePrefs
        private set

    /** Hermes' speech to text and text to speech, over the signed-in dashboard. */
    val voiceBackend: app.conduit.android.data.VoiceBackend by lazy { app.conduit.android.data.hermesVoice(connection) }

    private fun readsReplyAloud(sessionId: String): Boolean = voicePrefs.readRepliesAloud && VisibleChat.isMainChat(sessionId)

    /** Gemini Live's credentials, minted by the Hermes host (never held on this phone). */
    val geminiLiveTokens: app.conduit.android.voice.live.GeminiLiveTokenClient by lazy {
        app.conduit.android.voice.live.GeminiLiveTokenClient(
            request = DashboardRequest { method, path, profile, query, body ->
                connection.dashboardPluginRequest(method, path, profile, query, body)
            },
            profile = { connection.savedCredentials()?.profile ?: "default" },
        )
    }

    /** Qwen Live's credentials, from the same plugin's `qwen-live` routes. */
    val qwenLiveTokens: app.conduit.android.voice.live.GeminiLiveTokenClient by lazy {
        app.conduit.android.voice.live.GeminiLiveTokenClient(
            request = DashboardRequest { method, path, profile, query, body ->
                connection.dashboardPluginRequest(method, path, profile, query, body)
            },
            provider = app.conduit.android.voice.live.DirectLiveProvider.Qwen,
            profile = { connection.savedCredentials()?.profile ?: "default" },
        )
    }

    /** Grok Live's host routes (status only: the host relays the socket and holds xAI's sign-in). */
    val grokLiveTokens: app.conduit.android.voice.live.GeminiLiveTokenClient by lazy {
        app.conduit.android.voice.live.GeminiLiveTokenClient(
            request = DashboardRequest { method, path, profile, query, body ->
                connection.dashboardPluginRequest(method, path, profile, query, body)
            },
            provider = app.conduit.android.voice.live.DirectLiveProvider.Grok,
            profile = { connection.savedCredentials()?.profile ?: "default" },
        )
    }

    /** GPT-Live's host routes for [profile], whose ChatGPT sign-in or API key on the host starts and pays for each call. */
    fun gptLiveClient(profile: () -> String): app.conduit.android.voice.live.GptLiveClient =
        app.conduit.android.voice.live.GptLiveClient(
            request = DashboardRequest { method, path, profile, query, body ->
                val timeout = if (path == app.conduit.android.voice.live.GptLiveClient.SESSION_PATH) {
                    app.conduit.android.voice.live.GptLiveClient.SESSION_TIMEOUT_MS
                } else {
                    app.conduit.android.voice.live.GptLiveClient.STATUS_TIMEOUT_MS
                }
                connection.dashboardPluginRequest(method, path, profile, query, body, callTimeoutMs = timeout)
            },
            profile = profile,
        )

    /** The token client for a live provider. */
    fun liveTokens(provider: app.conduit.android.voice.live.DirectLiveProvider) = when (provider) {
        app.conduit.android.voice.live.DirectLiveProvider.Gemini -> geminiLiveTokens
        app.conduit.android.voice.live.DirectLiveProvider.Qwen -> qwenLiveTokens
        app.conduit.android.voice.live.DirectLiveProvider.Grok -> grokLiveTokens
    }

    /** One connection to the host's Grok Live relay, signed like the speech sockets. */
    suspend fun openGrokRelay(listener: okhttp3.WebSocketListener): okhttp3.WebSocket? =
        connection.openAudioSocket(
            app.conduit.android.voice.live.GrokLiveAdapter.SOCKET_PATH,
            connection.savedCredentials()?.profile ?: "default",
            listener,
        )

    /** Local Live's host routes: the speech server's status, and a new key for it. */
    val localLiveClient: app.conduit.android.voice.live.LocalLiveClient by lazy {
        app.conduit.android.voice.live.LocalLiveClient(
            request = DashboardRequest { method, path, profile, query, body ->
                connection.dashboardPluginRequest(method, path, profile, query, body)
            },
            profile = { connection.savedCredentials()?.profile ?: "default" },
            dashboardBaseURL = { connection.savedCredentials()?.baseUrl },
        )
    }

    /**
     * Settings > Voice: the user's own speech server (`voice.speech_server`). Its values are saved in
     * the profile's Hermes config, not on this phone: the host's relay is what dials the server.
     */
    val speechServerApi: app.conduit.android.data.SpeechServerApi by lazy {
        app.conduit.android.data.SpeechServerApi(
            request = DashboardRequest { method, path, profile, query, body ->
                connection.dashboardPluginRequest(method, path, profile, query, body)
            },
            profile = { connection.savedCredentials()?.profile ?: "default" },
            saveConfig = { key, value -> connection.setProfileSetting(key, value) },
        )
    }

    /** One connection to the host's Local Live relay, signed like the speech sockets. */
    suspend fun openLocalLiveRelay(listener: okhttp3.WebSocketListener): okhttp3.WebSocket? =
        connection.openAudioSocket(
            app.conduit.android.voice.live.LocalLiveProtocol.SOCKET_PATH,
            connection.savedCredentials()?.profile ?: "default",
            listener,
        )

    /** App self-updater watching GitHub Releases (Settings > App > Updates). */
    lateinit var appUpdater: app.conduit.android.update.AppUpdateController
        private set

    /** The wake phrase listener (Settings > Voice > Wake phrase). */
    lateinit var wake: app.conduit.android.voice.WakeController
        private set

    /** The same with the screen off or the phone locked. */
    lateinit var lockedWake: app.conduit.android.voice.wake.LockedWake
        private set

    /** The reply being read aloud, shared by every chat and the player bar. */
    lateinit var readAloud: app.conduit.android.voice.ReadAloudController
        private set

    /** Whichever reply is being spoken, behind the media controls. */
    lateinit var replies: app.conduit.android.voice.ReplyPlayback
        private set

    /** With App Lock on, no reply plays on behind it, whoever is reading it. */
    fun endReplies() { AssistantActivity.endMinimised(); stopReadAloudOnMain() }

    private fun stopReadAloudOnMain() {
        if (!::readAloud.isInitialized) return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            readAloud.stop()
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post { readAloud.stop() }
        }
    }

    /** The dashboard and profile Conduit is signed in to now: where location and health may go. */
    private fun sharingDestination(): app.conduit.android.location.LocationBinding? {
        val entry = dashboardRegistry.active() ?: return null
        return app.conduit.android.location.LocationBinding(
            dashboardId = entry.id,
            profile = connection.savedCredentials()?.profile ?: entry.profile,
            host = app.conduit.android.data.SavedDashboardEntry.hostOf(entry.baseUrl),
        )
    }

    private val sharingRequest = DashboardRequest { method, path, profile, query, body ->
        connection.dashboardPluginRequest(method, path, profile, query, body)
    }

    /** Settings > Location: this phone's position for Hermes, sealed end to end. */
    val locationController: app.conduit.android.location.LocationController by lazy {
        app.conduit.android.location.LocationController(
            context = this, scope = appScope, request = sharingRequest,
            destination = { sharingDestination() }, deviceName = android.os.Build.MODEL.orEmpty(),
        )
    }

    private fun bindHealthHost(bound: app.conduit.android.location.LocationBinding): app.conduit.android.location.HostCall? {
        val entry = dashboardRegistry.active()?.takeIf { it.signedIn && it.id == bound.dashboardId } ?: return null
        val pinned = connection.pinnedPluginClient(entry.baseUrl, bound.profile, app.conduit.android.health.HealthController.REQUEST_TIMEOUT_MS) ?: return null
        return app.conduit.android.location.HostCall { method, path, query, body -> pinned.request(method, path, bound.profile, query, body) }
    }

    /** Settings > Health: what Health Connect holds, sealed end to end. */
    val healthController: app.conduit.android.health.HealthController by lazy {
        app.conduit.android.health.HealthController(
            context = this, scope = appScope, bindHost = ::bindHealthHost,
            destination = { sharingDestination() }, deviceName = android.os.Build.MODEL.orEmpty(),
            onScheduleChanged = { syncHealthSchedule() },
        )
    }

    /** Settings > Calendar & phone: sealed calendar, reminders, alarms, status/Focus, contacts, and shortcuts sync. */
    val phoneSyncController: app.conduit.android.phone.PhoneSyncController by lazy {
        app.conduit.android.phone.PhoneSyncController(
            context = this, scope = appScope, request = sharingRequest,
            destination = { sharingDestination() }, deviceName = android.os.Build.MODEL.orEmpty(),
            isLocked = { appLock.locked.value },
            isForeground = { hasResumedActivity() && !appLock.locked.value },
        )
    }

    /** The settings Hermes may ask to change, and the changes that wait for the user. */
    val agentSettings: AgentSettingsSync by lazy {
        AgentSettingsSync(
            context = this, scope = CoroutineScope(appScope.coroutineContext + Dispatchers.Main.immediate),
            settings = app.conduit.android.voice.voiceAgentSettings(voicePrefs),
            deviceName = android.os.Build.MODEL.orEmpty(), appVersion = appVersionName(),
            active = { sharingDestination()?.let { AgentSettingsTarget(it.dashboardId, it.profile) } },
            host = ::agentSettingsHost,
        )
    }

    /** Only while the app is open: a change must not apply, or its Undo run out, with nobody there to see it. */
    private fun agentSettingsHost(target: AgentSettingsTarget): DashboardRequest? {
        if (!isMainAppInForeground() || !connection.pluginCapabilities.value.servesConduitSettings) return null
        val entry = dashboardRegistry.active()?.takeIf { it.signedIn && it.id == target.dashboardId } ?: return null
        return connection.pinnedPluginClient(entry.baseUrl, null, AGENT_SETTINGS_REQUEST_TIMEOUT_MS, connection.usesConduitProfileParam)
    }

    /** Log to Hermes: sealed inbox queue, sender, and Settings > Shortcuts inbox browser. */
    lateinit var shortcutInbox: ShortcutInboxController
        private set

    private fun activeShortcutInboxScope(): ShortcutInboxScope? {
        val entry = dashboardRegistry.active()?.takeIf { it.signedIn } ?: return null
        return ShortcutInboxScope(entry.id, entry.profile.ifBlank { "default" })
    }

    /** Requests to the plugin's inbox for [scope] over its dashboard's connection, bounded by [deadlineMs]. */
    private fun shortcutInboxRequest(scope: ShortcutInboxScope, deadlineMs: Long?): ShortcutInboxRequest? {
        if (appLock.locked.value || activeShortcutInboxScope() != scope) return null
        return { path, method, body ->
            if (appLock.locked.value) throw ShortcutInboxUnavailable.NotConnected
            if (activeShortcutInboxScope() != scope) throw ShortcutInboxUnavailable.OtherDashboard
            val remaining = deadlineMs?.let { it - System.currentTimeMillis() }
            if (remaining != null && remaining <= 0) throw ShortcutInboxUnavailable.OutOfTime
            val basePath = path.substringBefore('?')
            val query = path.substringAfter('?', "").split('&').filter(String::isNotEmpty).map { part ->
                val decode = { s: String -> runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s) }
                decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
            }
            val timeout = remaining?.coerceAtMost(SHORTCUT_INBOX_REQUEST_TIMEOUT_MS) ?: SHORTCUT_INBOX_REQUEST_TIMEOUT_MS
            try {
                withTimeout(timeout) {
                    connection.dashboardPluginRequest(
                        method = method,
                        path = basePath,
                        profile = scope.profile,
                        query = query,
                        body = body,
                        useConduitProfileParam = connection.usesConduitProfileParam,
                    )
                }
            } catch (_: TimeoutCancellationException) {
                throw ShortcutInboxUnavailable.OutOfTime
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        DiagLog.installCrashHandler(this)
        // The app language first: every string and date below follows it.
        app.conduit.android.ui.AppLanguageController.init(this)
        // Theme and accent first: the first frame already draws in them.
        app.conduit.android.ui.theme.AppearanceSettings.load(this)
        // Launcher shortcuts (New Chat, Talk) and the home-screen widget's words follow the app language.
        app.conduit.android.launch.AppShortcuts.publish(this)
        app.conduit.android.launch.LauncherWidget.refreshAll(this)

        CustomHeaderStore.shared = CustomHeaderStore { EncryptedRegistryStorage(this, "conduit_headers") }
        val baseClient = OkHttpClient.Builder()
            .pingInterval(25, TimeUnit.SECONDS)   // websocket protocol pings: one slow pong must not drop the socket
            .readTimeout(0, TimeUnit.MILLISECONDS)    // no read timeout for the socket
            .build()
        httpClient = clientFor(baseClient, CloudflareAccessHolder)

        dashboardRegistry = DashboardRegistry(EncryptedRegistryStorage(this))
        credentialStore = RegistryCredentialStore(EncryptedCredentialStore(this), dashboardRegistry)
        ReplySpeedSetting.init(this)
        ChatDeviceSettings.init(this)
        PinnedReplies.init(this)
        CronPins.init(this)
        FeedIcons.init(this)
        FeedDots.init(this)
        FeedOrders.init(this)
        voicePrefs = app.conduit.android.voice.VoicePrefs(this)
        assistantPrefs = AssistantPrefs(this)
        readAloud = app.conduit.android.voice.ReadAloudController(this, voicePrefs) { voiceBackend }
        wake = app.conduit.android.voice.WakeController(this, voicePrefs) { connection.savedCredentials()?.profile ?: "default" }
        // From the store, because with App Lock on nothing is connected until the first unlock.
        lockedWake = app.conduit.android.voice.wake.LockedWake(
            this, voicePrefs, profile = { credentialStore.load()?.profile ?: "default" },
            isSignedIn = { credentialStore.load() != null }, isBusy = { wake.isPaused || VoiceLaunch.active },
        )
        wake.onRefresh = lockedWake::refresh
        readAloud.microphoneIsHeld = { wake.microphoneHeld || VoiceLaunch.active }
        readAloud.pauseWake = wake::pauseForReadAloud
        readAloud.resumeWake = wake::resumeFromReadAloud
        replies = app.conduit.android.voice.ReplyPlayback(this)
        readAloud.replies = replies
        VoiceLaunch.onCall = AssistantActivity::endMinimised
        InlineAudio.stopReading = { readAloud.stop(); replies.stopSpeaking() }
        InlineAudio.pauseWake = wake::pauseForReadAloud
        InlineAudio.resumeWake = wake::resumeFromReadAloud
        InlineAudio.microphoneHeld = readAloud.microphoneIsHeld
        appUpdater = app.conduit.android.update.AppUpdateController(
            context = this,
            scope = appScope,
            currentVersionName = appVersionName(),
            isAppInForeground = ::canPromptForUpdates,
        )

        connection = Connection(
            store = credentialStore,
            http = httpClient,
            scope = appScope,
            log = { android.util.Log.i("Conduit", it) },
            // What Hermes hears this app can draw, as iOS tells it on connect
            // (AppState+PresentedScreens.swift:24): this install's id, the
            // phone's model (iOS sends the user's device name) and the version.
            installationId = InstallationId.of(this),
            deviceName = android.os.Build.MODEL.orEmpty(),
            appVersion = appVersionName(),
            autoRefreshPluginCapabilities = true,
            readsReplyAloud = ::readsReplyAloud,
        )

        conduitConnection = ConnectionAdapter(connection)
        combinedDashboards = CombinedDashboards(
            registry = dashboardRegistry,
            onScreen = conduitConnection,
            scope = appScope,
            locked = appLock.locked,
            needsUnlock = appLock::needsUnlock,
        ) { entry -> openKeptDashboard(entry) { access -> clientFor(baseClient, access) } }
        dashboardRegistry.onRenewedLate = { id, from, renewed ->
            (combinedDashboards.kept(id)?.connection ?: connection).adoptRenewal(from, renewed)
        }
        screenQuestions = ScreenQuestionStore.create(this)
        hermesInboxStore = HermesInboxStore(
            connection = conduitConnection,
            scope = appScope,
            dashboardScope = { activeWorkDashboardScope() },
            activeProfile = { connection.savedCredentials()?.profile ?: credentialStore.load()?.profile ?: "default" },
            isForeground = { hasForegroundActivity() },
        )
        chatShortcuts = ChatShortcutIndexer(
            scope = appScope,
            contextProvider = ::chatIndexContext,
            publish = { AppShortcuts.publishChatShortcuts(this, it) },
            maxEntriesProvider = { AppShortcuts.maxChatShortcuts(this) },
        )
        if (chatIndexContext() == null) chatShortcuts.clear()

        shortcutInbox = ShortcutInboxController(
            storage = AndroidShortcutInboxStorage(this),
            scope = ::activeShortcutInboxScope,
            capabilities = { connection.pluginCapabilities.value },
            refreshCapabilities = {
                if (appLock.locked.value) connection.pluginCapabilities.value
                else connection.refreshPluginCapabilities()
            },
            requestForScope = ::shortcutInboxRequest,
            deviceName = { android.os.Build.MODEL.orEmpty().ifBlank { "Android" } },
        )
        dashboardRegistry.onDashboardRemoved = { removed ->
            shortcutInbox.forgetDashboard(removed.id)
            phoneSyncController.forgetDashboard(removed.id)
            ModelPickerPrefs.forgetDashboard(this, removed.id)
            HiddenChatSources.forgetDashboard(HiddenChatSources.prefs(this), removed.id)
            PinnedChatOrders.forgetDashboard(PinnedChatOrders.prefs(this), removed.id)
            CustomHeaderStore.shared.forget(removed.baseUrl, remaining = dashboardRegistry.dashboards().map { it.baseUrl })
            chatCategories.forgetDashboard(removed.id)
            FeedOrders.forgetDashboard(this, removed.id)
        }
        chatCategories = ChatCategoriesStore(
            storage = DeviceChatCategoriesStorage(this),
            scope = appScope,
            activeScope = {
                dashboardRegistry.active()?.let { entry ->
                    ChatCategoriesScope(entry.id, connection.savedCredentials()?.profile ?: entry.profile)
                }
            },
            request = { scope, method, body ->
                val dashboard = dashboardRegistry.active()?.takeIf { it.signedIn && it.id == scope.dashboardId }
                    ?: throw BoundDestinationChangedException()
                // Until the plugin says how it takes a profile, a request could reach another one's copy.
                if (connection.pluginCapabilities.value.state == NotifierPluginCapabilities.State.Unknown) {
                    withTimeoutOrNull(CHAT_CATEGORIES_REQUEST_TIMEOUT_MS) { connection.refreshPluginCapabilities() }
                }
                if (connection.pluginCapabilities.value.state == NotifierPluginCapabilities.State.Unknown) {
                    throw IOException("plugin capabilities unknown")
                }
                val client = connection.pinnedPluginClient(
                    dashboard.baseUrl,
                    scope.profile,
                    CHAT_CATEGORIES_REQUEST_TIMEOUT_MS,
                    connection.usesConduitProfileParam,
                ) ?: throw BoundDestinationChangedException()
                client.request(method, ChatCategoriesStore.PATH, scope.profile, emptyList(), body)
            },
            installationId = { InstallationId.of(this) },
            deviceName = android.os.Build.MODEL.orEmpty(),
        )

        // The offline copy lives in the app's files directory, where the
        // system cannot reclaim it; a copy an older build left in the
        // cache directory is migrated there before its first read (and
        // kept readable in place if that move ever fails).
        chatCache = ChatCache(
            root = File(filesDir, "chat-cache"),
            legacyRoot = File(cacheDir, "chat-cache"),
        )
        HeldSends.useStorage(
            to = AndroidOutboxStorage(this),
            legacyFile = File(filesDir, HeldSends.LEGACY_FILE_NAME),
        )
        botPictureStore = BotPictureStore(File(filesDir, "bot-pictures"))
        workspaceTextCache = WorkspaceTextCache(File(filesDir, "workspace-cache"))

        val workDashboardScope = { activeWorkDashboardScope().orEmpty() }
        needsYouStore.reset(dashboardId = activeWorkDashboardScope())
        botWorkCache = BotWorkDiskCache(
            root = File(filesDir, BotWorkDiskCache.DIR_NAME),
            dashboardId = workDashboardScope,
        )
        botWorkStore = BotWorkStore(
            api = {
                if (connection.savedCredentials() != null || credentialStore.load() != null) {
                    connection.botWorkApi()
                } else {
                    null
                }
            },
            cache = botWorkCache,
            isConnected = { connection.state.value == SocketState.Open },
            servesWorkstreams = { connection.servesBotWorkstreams },
            backgroundScope = appScope,
        )

        // Push transports (Direct Connection, UnifiedPush, FCM relay): the relay
        // registration, transport preferences, and pairing keys live in their own
        // encrypted store, and every dashboard call goes over the signed-in connection.
        pushStore = EncryptedPushStore(this)
        // This phone's own Firebase config, else the one baked into the
        // build, becomes the default Firebase app now — before any push can
        // wake this process — so FCM delivery works with the app killed.
        // With neither, nothing is initialized.
        FirebaseRuntime.ensureInitialized(this, pushStore.firebaseRuntimeConfig)
        pushSeen = FileSeenStore(File(filesDir, "e2e-seen.json"))
        notificationAvatarCache = NotificationAvatarCache(this)
        val currentDashboardScope: () -> String = ::currentDashboardScope
        val scopedProfileKey = { profile: String ->
            val p = profile.trim().lowercase()
            val scope = currentDashboardScope()
            if (scope.isEmpty()) p else "$scope|$p"
        }
        val activeProfile = {
            connection.savedCredentials()?.profile ?: credentialStore.load()?.profile ?: DirectHostPushWatcher.DEFAULT_PROFILE
        }
        val readProfileName = { profile: String ->
            pushStore.directProfileNames[scopedProfileKey(profile)]
        }
        val readCanonicalBotChatIds = { profile: String ->
            pushStore.directCanonicalBotChats[scopedProfileKey(profile)]
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
        }
        val isSignedIn = { connection.savedCredentials() != null || credentialStore.load() != null }
        feedsStore = FeedsStore(
            dotContext = this,
            scope = appScope,
            dashboardId = { pushService.signedInDashboardId() },
            bind = { id ->
                // Until the plugin says how it takes a profile, a request could reach another one's feeds.
                if (connection.pluginCapabilities.value.state == NotifierPluginCapabilities.State.Unknown) {
                    // That request has no time limit of its own, and a page waits on this one.
                    withTimeoutOrNull(FEEDS_REQUEST_TIMEOUT_MS) { connection.refreshPluginCapabilities() }
                }
                if (connection.pluginCapabilities.value.state == NotifierPluginCapabilities.State.Unknown) {
                    throw IOException("plugin capabilities unknown")
                }
                val base = connection.savedCredentials()?.baseUrl ?: credentialStore.load()?.baseUrl
                if (base == null || pushService.signedInDashboardId() != id) null
                else connection.pinnedPluginClient(base, null, FEEDS_REQUEST_TIMEOUT_MS, connection.usesConduitProfileParam)
            },
            isSupported = { connection.pluginCapabilities.value.servesFeeds },
            sources = {
                val active = activeProfile()
                (listOf(active) + lastKnownBotProfiles.ifEmpty { pushStore.directKnownProfiles })
                    .distinctBy { it.trim().lowercase() }
                    .map { FeedSource(it, if (it == active) null else readProfileName(it) ?: it) }
            },
            isForeground = { hasForegroundActivity() },
        )
        val directPollMemory = DirectPollMemory(pushStore)
        pushNotifier = PushNotifier(
            context = this,
            store = pushStore,
            seen = pushSeen,
            sharedPollMemory = directPollMemory,
            avatarCache = notificationAvatarCache,
            dashboardIdProvider = { pushService.signedInDashboardId() },
            dashboardScopeProvider = currentDashboardScope,
            onPhoneChangesPush = { if (!appLock.locked.value) phoneSyncController.onPhoneChangesPush() },
            isAppInForeground = ::isMainAppInForeground,
            canonicalBotChatIdsProvider = readCanonicalBotChatIds,
            isWorkstreamSessionProvider = { profile, ids ->
                app.conduit.android.ui.ChatWorkstreamsLogic.resolveActiveWorkstream(botWorkStore.state.value, ids, profile) != null
            },
            profileNameProvider = readProfileName,
        )
        outboxDrainController = OutboxDrainController(
            activeDashboardScope = currentDashboardScope,
            isLocked = { appLock.locked.value },
            isSocketOpen = { connection.state.value == SocketState.Open },
            ensureConnecting = { connection.ensureConnecting() },
            awaitSocketOpen = { timeoutMs ->
                withTimeoutOrNull(timeoutMs) {
                    combine(connection.state, connection.lastError) { state, error -> state to error }
                        .first { (state, error) ->
                            state == SocketState.Open || error is AuthError.BadCredentials || error is AuthError.SessionExpired
                        }.first == SocketState.Open
                } ?: false
            },
            resumeSession = { stored, profile, expectedGen ->
                connection.resume(stored, profile, expectedGeneration = expectedGen)
            },
            sendMessage = { live, text, submissionId, expectedGen, profile, voiceTurn, spoken ->
                connection.send(
                    live,
                    text,
                    submissionId = submissionId,
                    expectedGeneration = expectedGen,
                    profile = profile,
                    voiceTurn = voiceTurn,
                    spoken = spoken,
                )
            },
            onEntryFailed = pushNotifier::postOutboxFailure,
            isChatVisible = { sessionKey, profile, dashboardId ->
                VisibleChat.matches(sessionId = sessionKey, storedSessionId = sessionKey, profile = profile, dashboardId = dashboardId)
            },
            onScheduleChanged = { syncOutboxSchedule() },
            sanitizeMessages = ChatViewModel::sanitizeSilenceMarkers,
            activeSocketGeneration = { origin -> connection.openSocketGeneration(origin) },
            hasTerminalAuthError = { connection.hasTerminalAuthError },
            drainScope = appScope,
        )
        // Every notification category exists from the first launch, not only
        // once its first notification posts: Android Settings lists a channel
        // only after creation, and a channel's settings lock at creation, so
        // these run the same idempotent ensures the post paths run.
        pushNotifier.ensureChannels()
        liveTurnController = LiveTurnController(
            scope = appScope,
            isEnabled = { pushStore.liveTurnProgressEnabled && isSignedIn() },
            notifier = AndroidLiveTurnNotifier(
                context = this,
                store = pushStore,
                ensureChannels = pushNotifier::ensureChannels,
                avatarCache = notificationAvatarCache,
                dashboardScopeProvider = currentDashboardScope,
            ),
            requestActiveSessions = { profile -> connection.activeSessions(profile) },
            isAppInForeground = ::isMainAppInForeground,
        )
        liveTurnController.adoptExisting()
        connection.onActiveSessionsLoaded = { profile, liveIds ->
            liveTurnController.reconcile(liveIds, profile, pushService.signedInDashboardId())
        }
        botWorkStore.onWorkstreamActed = { prof, ref, actionWire, sessionIds, requestId ->
            when (actionWire) {
                BotWorkAction.APPROVE.wire, BotWorkAction.DENY.wire ->
                    pushNotifier.clearApproval(profile = prof, sessionIds = sessionIds, workRef = ref, requestId = requestId)
                BotWorkAction.CONTINUE.wire, BotWorkAction.CHECK.wire, BotWorkAction.SEND.wire, BotWorkAction.STOP.wire ->
                    pushNotifier.clearForWorkstream(profile = prof, workRef = ref, sessionIds = sessionIds, includeWorkWait = true)
                BotWorkManageAction.RESOLVE.wire -> {
                    pushNotifier.clearForWorkstream(profile = prof, workRef = ref, sessionIds = sessionIds, includeWorkWait = true)
                    pushNotifier.clearApproval(profile = prof, sessionIds = sessionIds, workRef = ref)
                }
            }
        }
        botWorkStore.onQuestionAnswered = { prof, questionId -> pushNotifier.clearQuestion(prof, questionId) }
        DirectNotificationService.ensureChannel(this)
        IncomingCalls(this).ensureStartupChannels()
        UpdateNotifier(this).ensureChannel()
        val pushDashboard = DashboardRequest { method, path, profile, query, body ->
            connection.dashboardPluginRequest(method, path, profile, query, body)
        }
        connection.onBotRosterLoaded = roster@{ snapshot, dashboardUrl ->
            if (dashboardUrl.isEmpty() || currentDashboardScope() != dashboardUrl) return@roster
            updateNotificationAvatarsForRoster(dashboardUrl, snapshot.bots)
            appScope.launch(Dispatchers.IO) {
                if (currentDashboardScope() == dashboardUrl) chatCache.saveBots(dashboardUrl, snapshot)
            }
            val names = snapshot.bots.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
            if (names.isNotEmpty()) {
                pushStore.directKnownProfiles = names
                lastKnownBotProfiles = names
                readUnreadBotsWork(names)
            }
            val displayNames = buildMap {
                putAll(pushStore.directProfileNames)
                for (bot in snapshot.bots) {
                    val label = bot.botTitle?.trim()?.takeIf { it.isNotEmpty() }
                        ?: bot.displayName.trim().takeIf { it.isNotEmpty() }
                    if (label != null) put(scopedProfileKey(bot.name), label) else remove(scopedProfileKey(bot.name))
                }
            }
            if (displayNames != pushStore.directProfileNames) pushStore.directProfileNames = displayNames
            feedsStore.onSourcesChanged()
            val canonicalChats = buildMap {
                putAll(pushStore.directCanonicalBotChats)
                for (bot in snapshot.bots) {
                    val ids = listOfNotNull(
                        bot.canonicalSession?.id?.trim()?.takeIf { it.isNotEmpty() },
                        bot.canonicalSession?.resolvedId?.trim()?.takeIf { it.isNotEmpty() },
                    ).distinct()
                    if (ids.isNotEmpty()) put(scopedProfileKey(bot.name), ids.joinToString(","))
                }
            }
            if (canonicalChats.isNotEmpty()) pushStore.directCanonicalBotChats = canonicalChats
            chatShortcuts.updateBots(snapshot.bots)
        }
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val isPowerSave = { powerManager?.isPowerSaveMode == true }
        val isMetered = { connectivityManager?.isActiveNetworkMetered == true }
        connection.onPluginCapabilitiesLoaded = { caps ->
            val prev = lastPluginCapabilities
            lastPluginCapabilities = caps
            if (prev != null && prev != caps) {
                directPushWatcher.resetBackoff()
                if (directPushWatcher.isRunning) directPushWatcher.wake()
            }
            if (caps.servesBotWorkstreams) {
                val profiles = lastKnownBotProfiles.ifEmpty {
                    pushStore.directKnownProfiles.ifEmpty { listOf(activeProfile()) }
                }
                readUnreadBotsWork(profiles)
            }
            if (caps.servesShortcutInbox) appScope.launch { shortcutInbox.drainShortcutInbox() }
            agentSettings.sync()
            // A reconnect forgets the plugin for a moment, which empties the feeds without changing these.
            if (prev != caps || !feedsStore.state.value.supported) feedsStore.sync()
        }
        connection.onBotAvatarLoaded = { name, bytes, dashboardUrl ->
            if (dashboardUrl.isNotEmpty() && currentDashboardScope() == dashboardUrl) {
                notificationAvatarCache.put(name, bytes, dashboardUrl) { currentDashboardScope() == dashboardUrl }
            }
        }
        directPushWatcher = DirectHostPushWatcher(
            dashboard = pushDashboard,
            dashboardIdProvider = { pushService.signedInDashboardId() },
            activeProfile = activeProfile,
            isSignedIn = isSignedIn,
            memory = directPollMemory,
            onAlert = { alert -> pushNotifier.postDirectNotification(alert) },
            // Issue #208: 20 s on screen or without the socket, 5 min off screen with it, stretched
            // by battery saver / metered network (iOS PowerPolicy.swift `PollCadence.stretched`).
            pollIntervalMs = { directPollIntervalMs(hasForegroundActivity(), connection.status.value.connected, isPowerSave(), isMetered()) },
            ringsPollIntervalMs = { directRingsPollIntervalMs(isPowerSave(), isMetered()) },
            feedsPollIntervalMs = { directFeedsPollIntervalMs(isPowerSave(), isMetered()) },
            elapsedClock = SystemClock::elapsedRealtime,
            callsAllowed = {
                pushStore.notificationPreferences.calls &&
                    connection.pluginCapabilities.value.mightSupport(NotifierPluginCapabilities.CAPABILITY_HERMES_CALLS)
            },
            workstreamsAllowed = {
                connection.pluginCapabilities.value.mightSupport(NotifierPluginCapabilities.CAPABILITY_BOT_WORKSTREAMS)
            },
            callsStatus = { profile -> app.conduit.android.data.HermesCallsApi(pushDashboard).status(profile) },
            ringProfiles = { connection.profilesForBackground() },
            readReplyCursor = { key -> pushStore.directReplyCursors[key] },
            writeReplyCursor = { key, cursor ->
                // Feeds are also polled on their own, so two checks can save at once.
                synchronized(directPollMemory) {
                    val current = pushStore.directReplyCursors
                    if (current[key] != cursor) {
                        pushStore.directReplyCursors = (current - key) + (key to cursor)
                    }
                }
            },
            replyCursorScope = currentDashboardScope,
            readKnownProfiles = { pushStore.directKnownProfiles },
            writeKnownProfiles = { profiles -> pushStore.directKnownProfiles = profiles },
            readProfileName = readProfileName,
            readCanonicalBotChatIds = readCanonicalBotChatIds,
            readPulseHomeChatId = {
                val scope = currentDashboardScope()
                if (scope.isEmpty()) null else pushStore.directPulseHomeChats[scope]
            },
            writePulseHomeChatId = { homeChatId ->
                val scope = currentDashboardScope()
                if (scope.isNotEmpty() && pushStore.directPulseHomeChats[scope] != homeChatId) {
                    pushStore.directPulseHomeChats = (pushStore.directPulseHomeChats - scope) + (scope to homeChatId)
                }
            },
            workstreamsDashboard = pushDashboard,
            feedsAllowed = { connection.pluginCapabilities.value.servesFeeds },
            onNewFeedReports = { if (hasForegroundActivity()) appScope.launch { feedsStore.refresh() } },
            ensureCapabilities = {
                if (connection.pluginCapabilities.value.state == NotifierPluginCapabilities.State.Unknown) {
                    connection.refreshPluginCapabilities()
                }
            },
            onSweepStatus = { profiles, dispatched, ok, error -> DiagLog.noteDirectSweep(profiles, dispatched, ok, error) },
        )
        directWebSocketBridge = DirectWebSocketBridge(
            events = connection.events,
            activeProfile = activeProfile,
            resolveProfile = { connection.profileFor(it) },
            readProfileName = readProfileName,
            isEnabled = { pushService.shouldRunDirectWatcher() },
            memory = directPollMemory,
            memoryScope = currentDashboardScope,
            resolveDurableSessionId = { connection.durableIdFor(it) },
            onAlert = { alert -> pushNotifier.postDirectNotification(alert) },
            onTriggerSweep = { profile -> directPushWatcher.checkWaitingNow(appScope, profile) },
        )
        appScope.launch(Dispatchers.IO) {
            connection.events.collect { event ->
                liveTurnController.observe(event, connection.sessionAliases(event.sessionId))
                when (event) {
                    is StreamEvent.NoticeClear -> {
                        val dashboard = connection.savedCredentials()?.baseUrl ?: return@collect
                        val chats = if (event.everyChat) null else connection.sessionAliases(event.sessionId)
                        chatCache.localNotes.removeByKey(dashboard, event.key, chats, event.everyChat)
                    }
                    is StreamEvent.ApprovalWithdrawn -> pushNotifier.clearApproval(
                        profile = connection.profileFor(event.sessionId),
                        sessionIds = connection.sessionAliases(event.sessionId),
                        // Non-settled request.cancel carries JSON-RPC serverRequestId, not queue requestId.
                        requestId = if (event.reason == app.conduit.android.proto.Parse.APPROVAL_SETTLED) event.requestId else null,
                    )
                    is StreamEvent.ClarifyExpired -> pushNotifier.clearClarify(
                        profile = connection.profileFor(event.sessionId),
                        sessionIds = connection.sessionAliases(event.sessionId),
                        requestId = event.requestId,
                    )
                    is StreamEvent.ToolComplete -> {
                        phoneSyncController.onTurnFinished()
                        // Hermes just read or asked to change Conduit's settings, in this chat's own profile.
                        if (event.name.equals(AgentSettingsSync.TOOL, ignoreCase = true)) {
                            agentSettings.sync(connection.profileFor(event.sessionId))
                        }
                    }
                    is StreamEvent.MessageComplete -> phoneSyncController.onTurnFinished()
                    is StreamEvent.Busy -> if (!event.busy) phoneSyncController.onTurnFinished()
                    else -> Unit
                }
            }
        }
        chatOnScreenSync = ChatOnScreenSync(
            dashboard = pushDashboard,
            isSignedIn = isSignedIn,
            scope = appScope,
        )
        pushService = PushService(
            store = pushStore,
            relay = RelayClient(httpClient),
            tokens = FirebaseMessagingToken(this) { pushStore.firebaseRuntimeConfig },
            dashboard = pushDashboard,
            deviceName = android.os.Build.MODEL.orEmpty(),
            baseUrl = { connection.savedCredentials()?.baseUrl ?: credentialStore.load()?.baseUrl },
            onPaired = { connection.reportPresentedCapabilities() },
            unifiedPush = UnifiedPushConnector(this, pushStore),
            onDirectStateChanged = { syncDirectNotificationRuntime(checkNow = it) },
            onLiveTurnProgressChanged = { enabled -> if (!enabled) liveTurnController.endAll() },
            onSendLocalTestNotification = { pushNotifier.sendLocalTestNotification() },
            listProfiles = { connection.profilesForBackground() },
        )
        connection.onSignedOut = {
            AssistantActivity.endMinimised()
            lastKnownBotProfiles = emptyList()
            lastPluginCapabilities = null
            botWorkStore.switchDashboard()
            botWorkCache.wipeAll()
            needsYouStore.reset()
            hermesInboxStore.resetForSignOut()
            feedsStore.reset()
            clearDashboardNotificationCaches()
            liveTurnController.endAll()
            VoiceLaunch.clear()
            voiceBackend.onDestinationChanged()
            stopReadAloudOnMain()
            assistantContext.clear()
            assistantPrefs.conversationProfile = null
            DiagLog.beginChat()
            chatShortcuts.clear()
            screenQuestions.discardAll()
            ThingLookupBus.consume()
            phoneSyncController.onSignedOut()
            agentSettings.leave()
            healthController.onDestinationChanged()
            syncOutboxSchedule()
            syncHealthSchedule()
            syncDirectNotificationRuntime()
        }
        connection.onDashboardCredentialsReplaced = { dashboardUrl ->
            val cleared = HeldSends.clearDashboard(dashboardUrl)
            pushNotifier.clearOutboxFailures()
            syncOutboxSchedule()
            cleared
        }
        connection.onSignedIn = {
            syncOutboxSchedule()
            syncHealthSchedule()
            syncDirectNotificationRuntime()
            primeBotRosterIfNeeded(currentDashboardScope)
            chatCategories.onDashboardChanged()
            // Signing in connects before it gets here and never reports a reconnect,
            // so what waits for a connection runs now; otherwise `reconnected` runs it.
            if (connection.state.value == SocketState.Open) {
                outboxDrainController.drainNow()
                chatCategories.refresh()
            }
        }
        connection.onDashboardChanged = {
            AssistantActivity.endMinimised()
            lastKnownBotProfiles = emptyList()
            lastPluginCapabilities = null
            botWorkStore.switchDashboard()
            needsYouStore.reset(dashboardId = activeWorkDashboardScope())
            hermesInboxStore.resetForDashboardSwitch(activeWorkDashboardScope())
            feedsStore.reset()
            clearDashboardNotificationCaches()
            liveTurnController.endAll()
            VoiceLaunch.clear()
            voiceBackend.onDestinationChanged()
            stopReadAloudOnMain()
            assistantContext.clear()
            assistantPrefs.conversationProfile = null
            DiagLog.beginChat()
            directPushWatcher.clearReplyCursors()
            chatShortcuts.clear()
            screenQuestions.discardAll()
            ThingLookupBus.consume()
            syncDirectNotificationRuntime(checkNow = true)
            primeBotRosterIfNeeded(currentDashboardScope)
            agentSettings.leave()
            phoneSyncController.onDashboardChanged()
            healthController.onDestinationChanged()
            syncHealthSchedule()
            appScope.launch { shortcutInbox.drainShortcutInbox() }
            phoneSyncController.onDashboardChanged()
        }
        connection.onProfileChanged = { profile ->
            AssistantActivity.endMinimised()
            hermesInboxStore.onProfileChanged(profile)
            agentSettings.sync()
            feedsStore.onSourcesChanged()
            chatCategories.refresh()
            voiceBackend.onDestinationChanged()
            stopReadAloudOnMain()
            healthController.onDestinationChanged()
        }
        syncDirectNotificationRuntime()

        // Staged files outlive their drafts (a sent bubble previews from
        // them), so the old ones go at launch (iOS `sweepStaleFiles`).
        AttachmentStaging.sweepStaleFiles(this)

        // Whether a path exists now, so the status doesn't claim a reconnect
        // nobody can make (iOS `networkPathUsable`, AppState.swift:257).
        connection.networkChanged(available = connectivityManager?.activeNetwork != null)
        combinedDashboards.networkChanged(available = connectivityManager?.activeNetwork != null)

        // Resume saved credentials once per process (not per Activity/onCreate):
        // marks signed in + starts reconnect; offline at launch still retries.
        // A sign-in that asks for biometrics waits for the unlock first
        // (iOS asks Face ID before it connects); MainActivity resumes it.
        val saved = credentialStore.load()
        if (saved != null && !appLock.lockIfNeeded(saved)) {
            connection.resumeSaved(saved)
        } else if (saved == null && credentialStore.rememberedDashboard() == null) {
            // Issue #149: an install trapped by the old Add Dashboard, which
            // cleared the active store (and the registry's active pointer)
            // before the new sign-in — every relaunch landed on a sign-in
            // screen with no way back, while the registry still kept that
            // dashboard's sign-in. Restore the one unambiguous candidate; a
            // merely remembered (signed-out) dashboard — the state a
            // deliberate Sign Out leaves — is excluded above, so first-run
            // and signed-out launches are unchanged. A biometric-guarded
            // restore is only persisted here: the unlock resumes it from
            // the store, exactly like a directly saved sign-in.
            dashboardRegistry.restoreAbandonedAdd()?.let { restored ->
                if (appLock.lockIfNeeded(restored)) {
                    credentialStore.save(restored)
                } else {
                    connection.resumeSaved(restored)
                }
            }
        }
        // Agent-built widgets publish only now that the lock is decided, so a
        // locked cold start never shows cached content (#365).
        app.conduit.android.launch.AgentWidgetProvider.refreshAll(this)
        app.conduit.android.launch.AgentWidgetJobService.schedulePeriodic(this)
        syncOutboxSchedule()
        syncHealthSchedule()
        appScope.launch { HeldSends.revision.drop(1).collect { syncOutboxSchedule() } }
        appScope.launch { connection.lastError.drop(1).collect { syncOutboxSchedule() } }
        appScope.launch {
            appLock.locked.drop(1).collect { locked ->
                if (locked) endReplies()
                app.conduit.android.launch.AgentWidgetProvider.refreshAll(this@ConduitApp)
                syncOutboxSchedule()
                syncHealthSchedule()
                if (!locked) outboxDrainController.drainNow()
                liveTurnController.onForegroundChanged(isMainAppInForeground())
            }
        }

        // Network change detection: drop the socket so the reconnect loop runs.
        // Skip the initial registration callback when a path was already active (iOS `sawFirstPath`).
        val skipInitialAvailable = AtomicBoolean(connectivityManager?.activeNetwork != null)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (skipInitialAvailable.compareAndSet(true, false)) return
                connection.networkChanged(available = true)
                combinedDashboards.networkChanged(available = true)
                appUpdater.refreshNetworkState()
                outboxDrainController.drainNow()
                if (pushService.shouldRunDirectWatcher()) {
                    if (directPushWatcher.isRunning) directPushWatcher.wake() else directPushWatcher.checkNow(appScope)
                }
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: android.net.NetworkCapabilities,
            ) {
                appUpdater.refreshNetworkState()
            }

            override fun onLost(network: Network) {
                skipInitialAvailable.set(false)
                connection.networkChanged(available = false)
                combinedDashboards.networkChanged(available = false)
                appUpdater.refreshNetworkState()
            }
        }
        connectivityManager?.registerDefaultNetworkCallback(callback)

        // Issue #208: wake running loop on recoverable socket drop to return to 20 s pace.
        appScope.launch {
            var wasConnected = false
            connection.status.collect { status ->
                if (wasConnected && !status.connected && status.recovering && directPushWatcher.isRunning) directPushWatcher.wake()
                wasConnected = status.connected
            }
        }
        appScope.launch {
            var lastState: SocketState? = null
            connection.state.collect { state ->
                if (state != lastState) {
                    lastState = state
                    DiagLog.record("conn", "state=${state.name}")
                    // Messages held for a chat no screen has open go out now.
                    if (state == SocketState.Open) {
                        outboxDrainController.drainNow()
                    }
                }
            }
        }
        // Log to Hermes, Calendar & phone sync, and background outbox catch up after reconnect commits socket ownership.
        appScope.launch {
            connection.reconnected.collect {
                outboxDrainController.drainNow()
                shortcutInbox.drainShortcutInbox()
                phoneSyncController.onConnected()
                chatCategories.refresh()
                liveTurnController.recheckActiveProfiles()
                primeBotRosterIfNeeded(currentDashboardScope)
            }
        }

        // Location, health, and calendar/phone sync when Conduit comes to the front, and
        // a sent message takes a location fix / triggers phone sync (all do nothing until on).
        app.conduit.android.location.LocationHooks.messageSent = {
            locationController.onMessageSent()
            phoneSyncController.onMessageSent()
        }
        app.conduit.android.phone.PhoneSyncHooks.shouldHoldIncomingCalls = { phoneSyncController.shouldHoldIncomingCalls() }
        // Finish any mini app removals that didn't clean up last time (icon, web storage).
        appScope.launch(Dispatchers.IO) {
            runCatching { app.conduit.android.launch.MiniAppCleanup.retryAll(this@ConduitApp) }
        }
        // Installed mini apps (Chrome PWAs) reach Conduit through its local web server.
        appScope.launch(Dispatchers.IO) {
            runCatching { app.conduit.android.launch.MiniAppServer.startIfNeeded(this@ConduitApp) }
        }
        // The mini app guide lists this dashboard's saved apps, so "make my timer blue" updates it.
        // Sends read it on the main thread, so it reads an index kept current off it (pages dropped, only names kept).
        appScope.launch(Dispatchers.IO) {
            app.conduit.android.data.MiniAppStore.revision.collect {
                runCatching { app.conduit.android.data.MiniAppStore.list(this@ConduitApp) }.getOrNull()?.let { apps ->
                    miniAppIndex = apps.map { it.copy(spec = it.spec.copy(html = "")) }
                }
            }
        }
        app.conduit.android.data.MiniAppGuidance.savedApps = { dashboardId ->
            miniAppIndex.filter { dashboardId == null || it.dashboardId.equals(dashboardId, ignoreCase = true) }
        }
        app.conduit.android.phone.PhoneSyncHooks.pickedPeopleState = { phoneSyncController.uiState }
        // Walking past geofences wake SpotGeofenceReceiver, which calls this (or the controller itself in a cold process).
        app.conduit.android.location.LocationHooks.spotTransition = { id, entered, atMillis ->
            locationController.spotTransition(id, entered, atMillis)
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                startedActivities += 1
                if (activity is MainActivity) {
                    val wasRotating = mainActivityRotating
                    mainActivityRotating = false
                    if (++startedMainActivities == 1 && !wasRotating && !appLock.locked.value) {
                        liveTurnController.onForegroundChanged(true)
                        if (resumedAssistantActivities == 0) appUpdater.onAppOpened()
                    }
                }
                if (startedActivities == 1) {
                    recheckBotRoster()
                    combinedDashboards.onForegroundChanged(true)
                    hermesInboxStore.onForegroundChanged(true)
                    feedsStore.sync()
                    // A config change recreates the sole activity (stop to
                    // 0, start to 1) without the phone leaving foreground:
                    // its token already reconciled, so skip the relaunch.
                    if (!activity.isChangingConfigurations) {
                        appScope.launch(
                            CoroutineExceptionHandler { _, t ->
                                android.util.Log.w(
                                    "ConduitPush",
                                    "couldn't reconcile this phone's FCM token",
                                    t,
                                )
                            },
                        ) { pushService.reconcileFcmToken() }
                    }
                }
                if (credentialStore.load() == null) return
                locationController.onAppOpened()
                healthController.onAppOpened()
                if (!appLock.locked.value) phoneSyncController.onAppOpened()
                agentSettings.sync()
                syncDirectNotificationRuntime(checkNow = true)
                primeBotRosterIfNeeded(currentDashboardScope)
                if (connection.pluginCapabilities.value.state == NotifierPluginCapabilities.State.Unknown) {
                    appScope.launch { connection.refreshPluginCapabilities() }
                } else if (connection.pluginCapabilities.value.servesShortcutInbox && !appLock.locked.value) {
                    appScope.launch { shortcutInbox.drainShortcutInbox() }
                }
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {
                resumedActivities += 1
                if (activity is MainActivity) resumedMainActivities += 1
                if (activity is AssistantActivity) resumedAssistantActivities += 1
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                resumedActivities = (resumedActivities - 1).coerceAtLeast(0)
                if (activity is MainActivity) resumedMainActivities = (resumedMainActivities - 1).coerceAtLeast(0)
                if (activity is AssistantActivity) resumedAssistantActivities = (resumedAssistantActivities - 1).coerceAtLeast(0)
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (activity is MainActivity) {
                    mainActivityRotating = activity.isChangingConfigurations
                    startedMainActivities = (startedMainActivities - 1).coerceAtLeast(0)
                    if (startedMainActivities == 0 && !mainActivityRotating) liveTurnController.onForegroundChanged(false)
                }
                if (startedActivities == 0) {
                    combinedDashboards.onForegroundChanged(false)
                    hermesInboxStore.onForegroundChanged(false)
                    feedsStore.sync()
                    chatOnScreenSync.clear()
                    syncDirectNotificationRuntime()
                }
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
    }

    /**
     * Single source of truth for starting/stopping Direct Connection watchers,
     * [DirectNotificationService], and [DirectPushJobService].
     *
     * Never calls `startForegroundService()` while backgrounded (`startedActivities == 0`),
     * preventing Android 12-16 `ForegroundServiceStartNotAllowedException` and watcher leaks.
     */
    private fun syncDirectNotificationRuntime(checkNow: Boolean = false) {
        val signedIn = connection.savedCredentials() != null || credentialStore.load() != null
        val armed = pushService.shouldRunDirectWatcher() && signedIn
        DiagLog.setDirectArmed(armed)
        if (!armed) {
            directPushWatcher.stop(announceHeld = false)
            directWebSocketBridge.stop()
            directPushWatcher.clearReplyCursors()
            DirectNotificationService.stop(this)
            DirectPushJobService.cancel(this)
            return
        }
        DirectPushJobService.schedule(this)
        if (startedActivities > 0) {
            directWebSocketBridge.start(appScope)
            // Start or wake atomically: a fresh start sweeps at once without buffering a second
            // sweep, while an already-running background loop wakes immediately (issue #208).
            directPushWatcher.start(appScope, wakeIfRunning = checkNow)
            if (pushStore.liveBackgroundEnabled) {
                DirectNotificationService.startIfEligible(this)
            } else {
                DirectNotificationService.stop(this)
            }
        } else {
            if (!pushStore.liveBackgroundEnabled) {
                DirectNotificationService.stop(this)
            }
            if (!DirectNotificationService.isActive) {
                directPushWatcher.stop()
                directWebSocketBridge.stop()
            }
        }
    }

    /** Signed-in dashboard and profile labels for the chat index, or null when signed out or biometric-locked. */
    private fun chatIndexContext(): ChatIndexContext? =
        ChatIndex.contextFor(connection.savedCredentials() ?: credentialStore.load(), dashboardRegistry.active())

    private fun updateNotificationAvatarsForRoster(scope: String, bots: List<BotProfile>) {
        synchronized(avatarFillLock) {
            if (currentDashboardScope() != scope) return
            rosterScope = scope
            // Cancel before removeWithoutPicture so an in-flight read cannot write a removed photo back.
            notificationAvatarFill?.cancel()
            notificationAvatarCache.removeWithoutPicture(bots, scope)
            notificationAvatarFill = appScope.launch(Dispatchers.IO) {
                val revisions = bots.associate { it.name to it.pictureRevision }
                notificationAvatarCache.readMissing(
                    bots,
                    scope,
                    isCurrent = { currentDashboardScope() == scope },
                    isOutdated = { botPictureStore.isOutdated(it.name, it.pictureRevision) },
                ) { name ->
                    // Without a revision the stored copy could be another dashboard's bot of that name.
                    val revision = revisions[name] ?: return@readMissing connection.botProfilesApi().avatar(name)
                    // Nor may that one stand in when this picture can't be read.
                    botPictureStore.resolve(name, { connection.botAvatar(name) }, appScope, revision = revision)
                        ?.takeUnless { botPictureStore.isOutdated(name, revision) }
                }
            }
        }
    }

    /**
     * A bot renamed or given a new picture on another device while this app was away: Hermes announces
     * neither, so the roster is read again on return. A socket that is still opening reads it by itself.
     */
    private fun recheckBotRoster() {
        if (connection.state.value != SocketState.Open) return
        appScope.launch {
            try {
                connection.botRoster()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The last known names and pictures stay.
            }
        }
    }

    private fun clearDashboardNotificationCaches() {
        pushStore.directKnownProfiles = emptyList()
        chatOnScreenSync.resetForDashboardChange()
        synchronized(avatarFillLock) {
            notificationAvatarFill?.cancel()
            notificationAvatarFill = null
            rosterScope = null
            notificationAvatarCache.clear()
        }
        pushNotifier.clearOutboxFailures()
        pushNotifier.tracker.clear()
    }

    private fun primeBotRosterIfNeeded(currentDashboardScope: () -> String) {
        val scope = currentDashboardScope()
        if (scope.isEmpty() || !pushService.shouldRunDirectWatcher() || connection.state.value != SocketState.Open) return
        synchronized(avatarFillLock) {
            if (rosterScope == scope) return
            rosterScope = scope
        }
        appScope.launch {
            var keepScope = false
            try {
                keepScope = connection.botRoster() != null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Avoid retrying on gateways without profiles.list (-32601).
                keepScope = (e as? app.conduit.android.net.RpcError)?.code == -32601
            } finally {
                if (!keepScope) synchronized(avatarFillLock) { if (rosterScope == scope) rosterScope = null }
            }
        }
    }

    /**
     * Eagerly hydrates cached work and fetches unread bots' workstreams once roster +
     * `servesBotWorkstreams` land (iOS `AppState.readUnreadBotsWork`).
     *
     * Resolved workstreams are listed by Hermes, so hydrating/fetching every bot's work ensures
     * `botWorkStore.allWorkstreamSessionIds()` filters them out of Chats, search, and auto-resume
     * even before the user opens a Bot Chat.
     */
    fun readUnreadBotsWork(profiles: Collection<String> = lastKnownBotProfiles) {
        val targets = profiles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (targets.isEmpty()) return
        val caps = connection.pluginCapabilities.value
        if (!caps.mayServe(NotifierPluginCapabilities.CAPABILITY_BOT_WORKSTREAMS)) return
        val canFetchLive = caps.servesBotWorkstreams
        for (profile in targets) {
            val existing = botWorkStore.snapshot(profile)
            if (existing == null) {
                appScope.launch(Dispatchers.IO) {
                    botWorkStore.hydrateFromCache(profile)
                    if (canFetchLive) {
                        botWorkStore.refresh(profile)
                    }
                }
            } else if (existing.isKept && canFetchLive) {
                appScope.launch {
                    botWorkStore.refresh(profile)
                }
            }
        }
    }

    /**
     * The app's version name (iOS sends `CFBundleShortVersionString`), or ""
     * when the package manager can't say.
     */
    private fun appVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (t: Throwable) {
        ""
    }

    private companion object {
        const val SHORTCUT_INBOX_REQUEST_TIMEOUT_MS = 20_000L
        const val FEEDS_REQUEST_TIMEOUT_MS = 20_000L
        const val CHAT_CATEGORIES_REQUEST_TIMEOUT_MS = 20_000L
        const val AGENT_SETTINGS_REQUEST_TIMEOUT_MS = 20_000L
    }
}

/**
 * [base] for one dashboard's connection. Every request of it (probe, login, ticket, REST and the socket
 * handshake) carries that dashboard's Cloudflare Access token, then the extra headers its reverse proxy checks.
 */
internal fun clientFor(base: OkHttpClient, access: CloudflareAccessCell): OkHttpClient = base.newBuilder()
    .addInterceptor(CloudflareAccessInterceptor { access.current })
    .addInterceptor(CustomHeadersInterceptor())
    .build()
