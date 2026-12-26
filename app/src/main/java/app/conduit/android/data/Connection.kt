package app.conduit.android.data

import android.content.Context
import app.conduit.android.net.AuthError
import app.conduit.android.net.AuthMode
import app.conduit.android.net.CloudflareAccessCell
import app.conduit.android.net.CloudflareAccessHolder
import app.conduit.android.net.CloudflareAccessToken
import app.conduit.android.net.DashboardAuth
import app.conduit.android.net.DashboardSignInDecision
import app.conduit.android.net.BoundDestinationChangedException
import app.conduit.android.net.DashboardHttp
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.DashboardResponseTooLargeException
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.net.DashboardUrl
import app.conduit.android.net.RpcSocket
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.RpcError
import app.conduit.android.net.SocketState
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ApprovalRespondOutcome
import app.conduit.android.proto.BotChatLookupParse
import app.conduit.android.proto.BotChatLookupRow
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.BotRosterParse
import app.conduit.android.proto.BotRosterSnapshot
import app.conduit.android.proto.ReplySpeeds
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.ClarifyActivity
import app.conduit.android.proto.ClarifyOutcome
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.proto.ConnectionAnswer
import app.conduit.android.proto.InputPromptActivity
import app.conduit.android.proto.ContextBreakdown
import app.conduit.android.proto.ContextParse
import app.conduit.android.proto.ContextReading
import app.conduit.android.proto.MutationIdentity
import app.conduit.android.proto.Parse
import app.conduit.android.proto.ProjectSessionDetail
import app.conduit.android.proto.ProjectSummary
import app.conduit.android.proto.ProjectsParse
import app.conduit.android.proto.ReactionResult
import app.conduit.android.proto.ReactionTarget
import app.conduit.android.proto.RedirectOutcome
import app.conduit.android.proto.ReviewRounds
import app.conduit.android.proto.SessionCompress
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.SessionControlAnswer
import app.conduit.android.proto.SessionControlSnapshot
import app.conduit.android.proto.SessionSummary
import app.conduit.android.proto.SessionUsageParse
import app.conduit.android.proto.SessionUsageReadout
import app.conduit.android.proto.SlashCatalog
import app.conduit.android.proto.SlashExecResult
import app.conduit.android.proto.StreamEvent
import app.conduit.android.proto.WorkspaceFolders
import app.conduit.android.ui.certainlyNotSent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Cookie
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * One connection to a Hermes dashboard: sign-in, reconnect, session RPCs and
 * a parsed [StreamEvent] feed. No UI; pure Kotlin/JVM except [CredentialStore].
 *
 * @param store persistence for saved [Credentials].
 * @param http OkHttp client for REST auth + the WebSocket.
 * @param scope coroutine scope for event mapping + reconnect.
 * @param delays backoff schedule; `delays(attempt)` returns milliseconds to
 *   wait before reconnect attempt `attempt` (0-based). Default: 1,2,4,8,16,30,
 *   30,… seconds. Tests inject e.g. `{ 10 }`.
 * @param quietReturnWindowMs how long a reconnect back in the app is kept
 *   quiet before the status says so (iOS `quietReturnWindow`,
 *   AppState+Lifecycle.swift:141).
 */
/** Result of [Connection.resume]. */
data class Resumed(
    val ids: ChatIds,
    val messages: List<ChatMessage>,
    val running: Boolean,
    /** An approval Hermes still waits on (`pending_approval`), if any. */
    val approval: Approval? = null,
    /**
     * A question Hermes still waits on (`pending_clarify`), if any. iOS
     * applies this authoritative snapshot before the live stream
     * (`AppState+StreamEvents.swift:779-781`).
     */
    val pendingClarify: ClarifyActivity? = null,
    /** Unanswered `sudo` / `secret` / `vault.*` requests re-announced in `open_requests`. */
    val pendingInputPrompts: List<InputPromptActivity> = emptyList(),
    /** The connect card Hermes still waits on (`pending_connection`), if any. */
    val pendingConnection: ConnectionActivity? = null,
    /**
     * The resume snapshot's context window (`info.context_*`, else
     * `info.usage.*`), so the composer's ring is full before the first
     * usage tick (iOS `SessionRuntimeSnapshot`, HermesClient.swift:621-690).
     */
    val context: ContextReading? = null,
    /** The prompt cache's deadline from the same snapshot (`info.usage.cache_warm_until`). */
    val promptCacheWarmUntil: Double? = null,
    /** The folder this chat works in, when the snapshot names one (iOS `runtime.cwd`). */
    val cwd: String? = null,
    /**
     * The snapshot's `execution_generation`, when it carries one (a canonical
     * `CanonicalSnapshot` does; an older gateway's resume may not): the fence
     * a steer/interrupt of the running turn must echo (#136).
     */
    val executionGeneration: Long? = null,
    /** Subscription handle returned by a session-authority `session.resume`, if any. */
    val subscriptionId: String? = null,
    val model: String? = null,
    val provider: String? = null,
    val reasoningEffort: String? = null,
)

class Connection(
    private val store: CredentialStore,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val delays: (attempt: Int) -> Long = DEFAULT_BACKOFF,
    private val log: (String) -> Unit = {},
    private val quietReturnWindowMs: Long = QUIET_RETURN_WINDOW_MS,
    /** How long one page of the chat list may take, a sign-in retry and a 429 wait included. */
    private val sessionListTimeoutMs: Long = SESSION_LIST_TIMEOUT_MS,
    /**
     * This device's installation id for the plugin's `present/exchange`
     * ([InstallationId]); blank says nothing, as the host refuses an id it
     * can't take (`present_store.py:162`).
     */
    private val installationId: String = "",
    /**
     * The phone's model name (`Build.MODEL`), sent as the report's `device`
     * (iOS sends `UIDevice.current.name`; Android has no user-set one to read).
     */
    private val deviceName: String = "",
    /** The app's version string, as iOS sends `CFBundleShortVersionString`. */
    private val appVersion: String = "",
    /**
     * When true (set by [app.conduit.android.ConduitApp]), fetches
     * `GET /api/plugins/conduit_push/capabilities` automatically on sign-in and reconnect.
     * Defaults to false so unit tests asserting exact socket/HTTP request counts are unaffected.
     */
    private val autoRefreshPluginCapabilities: Boolean = false,
    /** Where this connection's Cloudflare Access token goes, for the client it sends through. */
    private val access: CloudflareAccessCell = CloudflareAccessHolder,
    /** Whether Read replies aloud will read the replies of the chat with this id ([TurnSurface]). */
    private val readsReplyAloud: (id: String) -> Boolean = { false },
) {

    private val socket = RpcSocket(http, scope, log = log)

    /** Connection lifecycle. */
    val state: StateFlow<SocketState> get() = socket.state

    private val _status = MutableStateFlow(ConnectionStatus())

    /**
     * What the chat header's dot and ⋯ menu say about the socket, after iOS
     * `ConnectionStatusIndicator` (RootView.swift:1021-1060) and the
     * conversation menu's status word (V2ConversationScreen.swift:1287-1296).
     */
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** Server→client requests (a clarify) join the same parsed feed as the socket's events. */
    private val serverEvents = MutableSharedFlow<StreamEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Live `display.*` stream events and `display.install.sudo` requests/cancellations. */
    private val displayEvents = MutableSharedFlow<BotScreenEvent>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val botScreenEvents: SharedFlow<BotScreenEvent> = displayEvents.asSharedFlow()

    /** Open `display.install.sudo` requests (`requestId -> profileKey`), kept across reconnects. */
    private val pendingDisplaySudo = ConcurrentHashMap<String, String>()

    fun pendingDisplaySudoRequests(): Map<String, String> = pendingDisplaySudo.toMap()

    /**
     * Parsed events; raw socket events mapped through [Parse.event], nulls
     * dropped. A frame carrying an `execution_generation` notes it for its
     * session on the way through (see [noteGenerationFromEvent]), before the
     * parse drops frames it doesn't draw.
     */
    val events: SharedFlow<StreamEvent> =
        merge(
            socket.events.onEach { noteGenerationFromEvent(it) }.transform { frame ->
                Parse.event(frame)?.let { emit(it) }
                Parse.sessionRuntime(frame)?.let { emit(it) }
            },
            serverEvents,
        ).shareIn(scope, SharingStarted.Eagerly)

    private val _reconnected = MutableSharedFlow<Unit>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val _lastError = MutableStateFlow<AuthError?>(null)

    private val _pluginCapabilities = MutableStateFlow(NotifierPluginCapabilities())

    /** Emitted once after each successful reconnect reopen (not on initial sign-in). */
    val reconnected: SharedFlow<Unit> = _reconnected.asSharedFlow()

    /** Last auth error (e.g. [AuthError.BadCredentials] stopping the reconnect loop); null when healthy. */
    val lastError: StateFlow<AuthError?> = _lastError.asStateFlow()

    /** Host `conduit_push` plugin capabilities (`GET /api/plugins/conduit_push/capabilities`). */
    val pluginCapabilities: StateFlow<NotifierPluginCapabilities> = _pluginCapabilities.asStateFlow()

    val servesBotWorkstreams: Boolean get() = _pluginCapabilities.value.servesBotWorkstreams
    val servesBotWorkSettings: Boolean get() = _pluginCapabilities.value.servesBotWorkSettings
    val usesConduitProfileParam: Boolean get() = _pluginCapabilities.value.usesConduitProfileParam
    val servesWaitingList: Boolean get() = _pluginCapabilities.value.servesWaitingList
    val servesWorkAdopt: Boolean get() = _pluginCapabilities.value.servesWorkAdopt
    val servesWorkCallEnded: Boolean get() = _pluginCapabilities.value.servesWorkCallEnded

    /** Approval choices understood by the gateway. */
    val approvalChoices: List<String> get() = ChatReducer.APPROVAL_CHOICES

    // --- reconnect bookkeeping ---
    private val lifecycleLock = Any()
    private var lifecycleGen = 0L
    /** Active open socket generation bound to its committed normalized dashboard scope, guarded by [lifecycleLock]. */
    private var openSocketOwner: Pair<Int, String>? = null
    /** Saved credentials that already failed terminal auth in [reconnectLoop], guarded by [lifecycleLock]. */
    private var terminalAuthFailedCredentials: Credentials? = null
    @Volatile private var signedIn = false
    @Volatile private var manualClose = false
    private val reconnectLock = Any()
    private var activeReconnectJob: Job? = null
    private val connectingInSignIn = AtomicBoolean(false)
    // A profile switch can keep the socket open without emitting a connection state.
    private val _dashboardProfile = MutableStateFlow<String?>(null)
    val dashboardProfile = _dashboardProfile.asStateFlow()

    @Volatile private var credentials: Credentials? = null
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var pendingSignIn: Credentials? = null
    @Volatile private var pendingSignInRotation: AuthMode.CookieSession? = null

    /** Cached password-mode provider and session cookies so reconnects mint ws-tickets in 1 RTT. */
    private class PasswordAuthCache(
        val baseUrl: String,
        val mode: AuthMode.Password,
        val provider: String,
        val cookies: List<Cookie> = emptyList(),
    )

    private val passwordAuthMutex = Mutex()
    @Volatile private var passwordAuthCache: PasswordAuthCache? = null
    @Volatile private var passwordAuthGen = 0L

    /** The running loop's backoff wait, guarded by [reconnectLock]. */
    private var backoffWake: CompletableDeferred<Unit>? = null

    /**
     * Highest [RpcSocket.generation] at which [foregrounded] asked for an
     * immediate retry, or -1 when none is pending. Guarded by [reconnectLock]
     * alongside [backoffWake] so check-then-publish cannot lose a wakeup and a
     * finishing connect never clears a foreground return from a newer drop.
     */
    private var retryNowGen: Int = -1

    /** Whether a path can reach the dashboard: iOS `networkPathUsable` (AppState.swift:257). */
    @Volatile private var networkPathUsable = true

    /**
     * Reconnect cycles the current drop has run, counted as iOS counts them
     * (`reconnectAttempts`, AppState+Connection.swift:1359): the first quiet
     * retries still read as reconnecting.
     */
    @Volatile private var reconnectAttempts = 0

    /**
     * Just back in the app: the first seconds of its reconnect stay quiet
     * (iOS `isReturningQuietly`, AppState.swift:3399). Only a return from the
     * background arms it, never an inactive dip.
     */
    @Volatile private var returningQuietly = false
    private var quietReturnJob: Job? = null

    /** known chats keyed by both stored and live id -> ChatIds. */
    private val knownChats = ConcurrentHashMap<String, ChatIds>()

    /**
     * The profile each chat was opened or made under, when another than
     * this sign-in's own (iOS `sessionProfiles`, HermesClient.swift): a
     * request naming such a session goes to that profile, whose connection
     * holds the resume the send needs.
     */
    private val sessionProfiles = ConcurrentHashMap<String, String>()

    /**
     * True while the current socket has said it answers server→client
     * requests: Hermes never sends a clarify to a client that hasn't
     * (iOS `advertiseClientCapabilities`, `HermesClient.swift:2288`).
     */
    @Volatile private var advertisedServerRequests = false

    /**
     * True while the current socket is served by the session authority, which
     * says so in its `gateway.ready` (`session_authority: true`; iOS
     * `speaksSessionAuthority`, HermesClient.swift:1320,2200). The authority
     * has no `session.title`: a rename there is a `session.mutate`. Reset on
     * every new socket (`connect`), as iOS resets it on disconnect.
     */
    @Volatile var speaksSessionAuthority = false
        private set

    /**
     * True while the current socket's `gateway.ready` advertised `change_events: true`
     * (pushing `sessions.changed`; iOS `sendsChangeEvents`, HermesClient.swift:1339,2214).
     */
    @Volatile var sendsChangeEvents = false
        private set

    /**
     * The revision a `session.mutate` expects, per session id, from the
     * snapshots and mutation answers this socket has seen (iOS
     * `sessionRevisions`, HermesClient.swift:1333).
     */
    private val sessionRevisions = SessionRevisions()

    /**
     * The `execution_generation` a busy-path call fences on, per session id,
     * from the snapshots, acks, handles and events this socket has seen
     * (#136). A gateway whose canonical contracts require the fence
     * (`CanonicalControlParams`, `canonical_sessions.py:312`) refuses a
     * steer/interrupt without it; one that predates the fence never names a
     * generation, so none is sent and the call keeps its old shape.
     */
    private val sessionGenerations = SessionGenerations()

    /** The authority's `confirm` token per `(sessionId, model, provider)` (iOS `modelConfirmTokens`). */
    private val modelConfirmTokens = ConcurrentHashMap<String, String>()

    init {
        socket.serverRequestHandler = { id, method, params -> onServerRequest(id, method, params) }
        socket.sessionProfileLookup = { sessionId -> sessionProfiles[sessionId] }
        // `gateway.ready` is the first frame on every socket: say once per
        // connection that this client answers server requests, and learn
        // whether this socket speaks the session authority.
        scope.launch {
            socket.events.collect { frame ->
                val type = (frame["type"] as? JsonPrimitive)?.contentOrNull
                when {
                    type == "gateway.ready" -> {
                        speaksSessionAuthority = SessionAuthority.isSessionAuthorityReady(frame)
                        val readyPayload = frame["payload"] as? JsonObject
                        sendsChangeEvents = (readyPayload?.get("change_events") as? JsonPrimitive)?.booleanOrNull == true
                        advertiseServerRequests()
                    }
                    type != null && type.startsWith("display.") -> {
                        val payload = frame["payload"] as? JsonObject ?: JsonObject(emptyMap())
                        if (type == "display.install.done") {
                            val doneKey = payload.botScreenStr("profile_key").orEmpty()
                            if (doneKey.isNotEmpty()) pendingDisplaySudo.entries.removeIf { it.value == doneKey }
                        }
                        displayEvents.tryEmit(BotScreenEvent.Display(type, payload))
                    }
                    type == "request.cancel" -> {
                        val id = ((frame["payload"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull?.trim()
                        if (!id.isNullOrEmpty() && pendingDisplaySudo.remove(id) != null) {
                            displayEvents.tryEmit(BotScreenEvent.SudoCancelled(id))
                        }
                    }
                }
            }
        }
    }

    /** REST client for the session mutations that live on HTTP; rebuilt on sign-in. */
    @Volatile private var rest: DashboardHttp? = null

    /**
     * The profile settings API, sharing [rest]'s client so its writes stay
     * serialized; rebuilt with it.
     */
    @Volatile private var configApi: ProfileConfigApi? = null

    // ------------------------------------------------------------------
    // sign in / out
    // ------------------------------------------------------------------

    /**
     * Connect and persist [c] on success. Reconnect loop starts while signed in.
     * @throws AuthError (e.g. [AuthError.BadCredentials], [AuthError.NotHermes],
     *   [AuthError.Network], [AuthError.Server]) on failure.
     */
    suspend fun signIn(c: Credentials) {
        log("signIn")
        val sameDashboard = credentials != null &&
            credentials?.baseUrl == c.baseUrl &&
            credentials?.mode == c.mode &&
            credentials?.cfClientId == c.cfClientId &&
            credentials?.cfClientSecret == c.cfClientSecret &&
            credentials?.cfCookieHeader == c.cfCookieHeader
        val (attemptGen, previousOwner) = synchronized(lifecycleLock) {
            manualClose = false
            val prev = openSocketOwner
            if (!sameDashboard) openSocketOwner = null
            ++lifecycleGen to prev
        }
        _lastError.value = null
        // Before the probe, login and ticket of this very attempt: a dashboard
        // behind Cloudflare Access refuses them otherwise.
        applyCloudflareAccess(c)
        var latest = c
        connectingInSignIn.set(true)
        pendingSignIn = c
        pendingSignInRotation = null
        val openedGen: Int
        try {
            openedGen = connect(c)
            pendingSignInRotation?.let { rotated ->
                if (c.mode is AuthMode.CookieSession) latest = c.copy(mode = rotated)
            }
        } catch (t: Throwable) {
            if (t is AuthError) {
                log("signIn failed: ${t::class.simpleName}")
                // The attempt failed: the saved dashboard's own token (if any) is
                // the one the app was using before (iOS restores it on failure).
                applyCloudflareAccess(store.load())
                _lastError.value = t
            }
            synchronized(lifecycleLock) {
                if (lifecycleGen == attemptGen &&
                    previousOwner != null &&
                    socket.state.value == SocketState.Open &&
                    socket.generation == previousOwner.first
                ) {
                    openSocketOwner = previousOwner
                    // The refusal was the other dashboard's: this one is still signed in.
                    _lastError.value = null
                }
            }
            throw t
        } finally {
            connectingInSignIn.set(false)
            pendingSignIn = null
            pendingSignInRotation = null
        }
        val nextDashScope = normalizeDashboardScope(c.baseUrl)
        val credentialsReplaced = synchronized(lifecycleLock) {
            if (lifecycleGen != attemptGen) {
                socket.closeIfGeneration(openedGen)
                applyCloudflareAccess(store.load())
                throw CancellationException("session changed during sign-in")
            }
            val previousForTarget =
                credentials?.takeIf { normalizeDashboardScope(it.baseUrl) == nextDashScope }
                    ?: store.load()?.takeIf { normalizeDashboardScope(it.baseUrl) == nextDashScope }
                    ?: (store as? RegistryCredentialStore)?.registry?.find(c.baseUrl)?.credentials()
            previousForTarget != null && authIdentityChanged(previousForTarget.mode, c.mode)
        }
        if (credentialsReplaced) {
            clearPasswordAuthCache()
            val revoked = try {
                onDashboardCredentialsReplaced?.invoke(nextDashScope) != false
            } catch (t: Throwable) {
                socket.closeIfGeneration(openedGen)
                synchronized(lifecycleLock) {
                    if (lifecycleGen == attemptGen) applyCloudflareAccess(store.load())
                }
                throw t
            }
            if (!revoked) {
                socket.closeIfGeneration(openedGen)
                synchronized(lifecycleLock) {
                    if (lifecycleGen == attemptGen) applyCloudflareAccess(store.load())
                }
                throw IOException("Couldn't clear previous account's queued messages before switching accounts.")
            }
        }
        val (previousDashboard, previousProfile, nextDashboard) = synchronized(lifecycleLock) {
            if (lifecycleGen != attemptGen) {
                socket.closeIfGeneration(openedGen)
                applyCloudflareAccess(store.load())
                throw CancellationException("session changed during sign-in")
            }
            sessionProfiles.clear()
            if (!sameDashboard) {
                if (c.mode !is AuthMode.Password) clearPasswordAuthCache()
                rest = null
                configApi = null
                _pluginCapabilities.value = NotifierPluginCapabilities()
                pendingDisplaySudo.clear()
                BotScreenModel.clearAllForSignOut()
            } else {
                if (credentialsReplaced && c.mode !is AuthMode.Password) clearPasswordAuthCache()
                if (latest != c) {
                    rest = null
                    configApi = null
                }
            }
            signedIn = true
            terminalAuthFailedCredentials = null
            val prevDash = credentials?.baseUrl?.trim()?.trimEnd('/')?.lowercase()
            val prevProf = credentials?.profile
            val nextDash = nextDashScope
            credentials = latest
            store.save(latest)
            _dashboardProfile.value = latest.profile
            openSocketOwner = if (socket.state.value == SocketState.Open && socket.generation == openedGen) {
                openedGen to nextDash
            } else {
                null
            }
            reconnectAttempts = 0
            synchronized(reconnectLock) {
                if (retryNowGen <= openedGen) retryNowGen = -1
            }
            ensureReconnectCollector()
            Triple(prevDash, prevProf, nextDash)
        }
        publishStatus()
        if (previousDashboard != nextDashboard) {
            onDashboardChanged?.invoke(nextDashboard)
        } else if (previousProfile != c.profile) {
            onProfileChanged?.invoke(c.profile)
        }
        onSignedIn?.invoke(nextDashboard)
        // What this app can draw goes out before the user's first prompt
        // (iOS `syncPresentedScreens` on connect,
        // AppState+NotifierPlugin.swift:149).
        scope.launch { reportPresentedCapabilities() }
        if (autoRefreshPluginCapabilities) {
            scope.launch { refreshPluginCapabilities() }
        }
        log("signIn ok")
    }

    /**
     * Switches the active profile on the current dashboard without tearing down
     * the already-open WebSocket or re-running `/auth/password-login` +
     * `/api/auth/ws-ticket` (matching iOS `socketToKeepForProfileSwitch` /
     * `handOffSocket`).
     *
     * The gateway WebSocket and dashboard REST session cookies are dashboard-wide;
     * only [RpcSocket.profile] and persisted [Credentials.profile] change. Falls
     * back to [signIn] only when disconnected or targeting a different dashboard/auth.
     */
    suspend fun switchProfile(c: Credentials) {
        val kept = synchronized(lifecycleLock) {
            val current = credentials ?: store.load()
            val sameDashboard = current != null &&
                current.baseUrl == c.baseUrl &&
                current.mode == c.mode &&
                current.cfClientId == c.cfClientId &&
                current.cfClientSecret == c.cfClientSecret &&
                current.cfCookieHeader == c.cfCookieHeader
            if (signedIn && !manualClose && sameDashboard && socket.state.value == SocketState.Open) {
                log("switchProfile (keep socket)")
                val previousProfile = credentials?.profile
                applyCloudflareAccess(c)
                socket.profile = c.profile
                credentials = c
                store.save(c)
                _dashboardProfile.value = c.profile
                _lastError.value = null
                true to previousProfile
            } else {
                false to null
            }
        }
        if (kept.first) {
            if (kept.second != c.profile) {
                onProfileChanged?.invoke(c.profile)
            }
            return
        }
        signIn(c)
    }

    /**
     * Resume a saved [Credentials] WITHOUT requiring the initial connect to
     * succeed: marks signed in, persists [c], starts the reconnect collector,
     * and launches [connect] in [scope]. A connect failure is fed to the
     * backoff reconnect loop; [AuthError.BadCredentials] stops it and sets
     * [lastError]. Used at app launch when offline.
     */
    fun resumeSaved(c: Credentials) {
        log("resumeSaved")
        val after = synchronized(lifecycleLock) { resumeSavedLocked(c) }
        after()
    }

    /** Caller must hold [lifecycleLock]; returns callbacks to run after releasing the lock. */
    private fun resumeSavedLocked(c: Credentials): () -> Unit {
        ++lifecycleGen
        manualClose = false
        terminalAuthFailedCredentials = null
        sessionProfiles.clear()
        rest = null
        configApi = null
        _pluginCapabilities.value = NotifierPluginCapabilities()
        _lastError.value = null
        val previousDashboard = credentials?.baseUrl?.trim()?.trimEnd('/')?.lowercase()
        val previousProfile = credentials?.profile
        val nextDashboard = normalizeDashboardScope(c.baseUrl)
        if (previousDashboard != nextDashboard) openSocketOwner = null
        val samePassword = c.mode is AuthMode.Password &&
            credentials?.mode == c.mode &&
            credentials?.baseUrl?.let(::normalizeDashboardBase) == normalizeDashboardBase(c.baseUrl)
        if (!samePassword) clearPasswordAuthCache()
        signedIn = true
        credentials = c
        applyCloudflareAccess(c)
        store.save(c)
        _dashboardProfile.value = c.profile
        reconnectAttempts = 0
        synchronized(reconnectLock) {
            retryNowGen = -1
        }
        // Start the initial connect without the 1 s backoff wait before
        // attaching the collector so the collector sees an active loop.
        if (networkPathUsable && socket.state.value != SocketState.Open) {
            startReconnect(immediateFirst = true)
        }
        ensureReconnectCollector()
        return {
            publishStatus()
            if (previousDashboard != null && previousDashboard != nextDashboard) {
                onDashboardChanged?.invoke(nextDashboard)
            } else if (previousProfile != null && previousProfile != c.profile) {
                onProfileChanged?.invoke(c.profile)
            }
            onSignedIn?.invoke(nextDashboard)
        }
    }

    /** Stop reconnecting, close the socket, end the saved sign-in (its address and username stay). */
    fun signOut() {
        log("signOut")
        close(endsSignIn = true)
        onSignedOut?.invoke()
    }

    /** Lets a kept combined dashboard's connection go for good. Its saved sign-in stays. */
    fun release() {
        log("release")
        close(endsSignIn = false)
    }

    /** This dashboard's sign-in [from] was renewed by a connection let go meanwhile: go on with [renewed]. */
    fun adoptRenewal(from: AuthMode?, renewed: Credentials) = synchronized(lifecycleLock) {
        val current = credentials ?: return@synchronized
        if (current.mode != from || current.baseUrl != renewed.baseUrl) return@synchronized
        credentials = current.copy(mode = renewed.mode)
        rest = null
        configApi = null
    }

    private fun close(endsSignIn: Boolean) {
        synchronized(lifecycleLock) {
            ++lifecycleGen
            manualClose = true
            signedIn = false
            credentials = null
            openSocketOwner = null
            terminalAuthFailedCredentials = null
            synchronized(reconnectLock) {
                activeReconnectJob?.cancel()
                activeReconnectJob = null
                reconnectJob?.cancel()
                reconnectJob = null
                backoffWake?.complete(Unit)
                backoffWake = null
                retryNowGen = -1
            }
            socket.close()
            sendsChangeEvents = false
            if (endsSignIn) store.clear()
            _dashboardProfile.value = null
            // The token goes with the sign-in; the client must not carry it.
            access.current = null
            clearPasswordAuthCache()
            rest = null
            configApi = null
            _pluginCapabilities.value = NotifierPluginCapabilities()
            _lastError.value = null
            pendingDisplaySudo.clear()
            if (endsSignIn) BotScreenModel.clearAllForSignOut()
        }
        endQuietReturn()
        publishStatus()
    }

    /**
     * Called when the default network is lost/available: drop the socket WITHOUT
     * signing out, so the reconnect loop runs immediately (attempt 0).
     *
     * [available] is the path's state, as iOS's `networkPathUsable`
     * (AppState.swift:3954): without it the status says Disconnected at once
     * rather than claiming a reconnect nobody can make. Defaults to available,
     * as the call sites before this did.
     */
    fun networkChanged(available: Boolean = true) {
        log("networkChanged(available=$available): dropping socket")
        networkPathUsable = available
        if (!manualClose) {
            synchronized(lifecycleLock) { openSocketOwner = null }
            socket.close()
        }
        publishStatus()
    }

    /** True when the currently saved credentials failed terminal authentication and need updated sign-in. */
    val hasTerminalAuthError: Boolean
        get() = synchronized(lifecycleLock) {
            val failed = terminalAuthFailedCredentials ?: return false
            val current = credentials ?: store.load()
            current == failed && (_lastError.value is AuthError.BadCredentials || _lastError.value is AuthError.SessionExpired)
        }

    /** Ensures a reconnect is underway without resurrecting credentials cleared by [signOut] or rejected by terminal auth. */
    fun ensureConnecting(loadCredentials: () -> Credentials? = store::load) {
        val action: (() -> Unit)? = synchronized(lifecycleLock) {
            when {
                signedIn -> ({ foregrounded() })
                manualClose -> null
                else -> {
                    val saved = loadCredentials()
                    if (saved != null && saved == terminalAuthFailedCredentials) {
                        null
                    } else {
                        saved?.let { resumeSavedLocked(it) }
                    }
                }
            }
        }
        action?.invoke()
    }

    /** Returns the active open socket generation committed to [dashboardScope], or null when closed/mismatched/uncommitted. */
    fun openSocketGeneration(dashboardScope: String? = null): Int? = synchronized(lifecycleLock) {
        if (!signedIn || manualClose) return null
        val currentScope = normalizeDashboardScope(credentials?.baseUrl ?: store.load()?.baseUrl)
        if (currentScope.isEmpty()) return null
        if (dashboardScope != null && currentScope != normalizeDashboardScope(dashboardScope)) return null
        val (ownerGen, ownerScope) = openSocketOwner ?: return null
        if (ownerScope != currentScope) return null
        if (socket.state.value == SocketState.Open && socket.openedGeneration == ownerGen && socket.generation == ownerGen) {
            ownerGen
        } else {
            null
        }
    }

    /**
     * Called when the app returns to the foreground: retry at once instead of
     * waiting out the backoff, as iOS cancels its scheduled reconnect and
     * connects on `scenePhase == .active` (`AppState+Connection.swift:1501`,
     * `handleScenePhase`). Signed out, or already open: nothing.
     *
     * Only one reconnect loop ever runs: a loop already waiting is woken, and
     * one that isn't is started. [reconnectLock] and [activeReconnectJob] own
     * the single active loop.
     */
    fun foregrounded() {
        if (manualClose || !signedIn) return
        // Back in the app: the host hears the features again, as iOS does on
        // every active scene (AppState+ConnectionTimeline.swift:250) — even
        // when the socket never dropped.
        scope.launch { reportPresentedCapabilities() }
        if (socket.state.value == SocketState.Open) return
        log("foregrounded: retrying now")
        val gen = socket.generation
        val jobToStart = synchronized(reconnectLock) {
            if (manualClose || !signedIn || credentials == null) return
            if (hasActiveReconnectLocked()) {
                if (gen > retryNowGen) retryNowGen = gen
                backoffWake?.complete(Unit)
                null
            } else {
                retryNowGen = -1
                launchReconnectLocked(immediateFirst = true)
            }
        }
        jobToStart?.start()
    }

    /**
     * Back in the app after being away: the first [quietReturnWindowMs] of a
     * reconnect stay quiet, as iOS `beginQuietReturn`
     * (AppState+ConnectionTimeline.swift:611-620): the dot goes grey and the
     * status words wait for a reconnect that usually lands before they could
     * be read (#1624).
     */
    fun returnedFromBackground() {
        quietReturnJob?.cancel()
        returningQuietly = true
        publishStatus()
        quietReturnJob = scope.launch {
            delay(quietReturnWindowMs)
            returningQuietly = false
            publishStatus()
        }
    }

    /**
     * The quiet window is over: back off screen, or a message waits for the
     * connection, which must show so its wait is explained. iOS `endQuietReturn`
     * (AppState+ConnectionTimeline.swift:626-630).
     */
    fun endQuietReturn() {
        quietReturnJob?.cancel()
        quietReturnJob = null
        if (returningQuietly) {
            returningQuietly = false
            publishStatus()
        }
    }

    /** Left the app: nothing is on screen to keep quiet (iOS :466). */
    fun enteredBackground() = endQuietReturn()

    /** Publish the status the socket, the path and the quiet window make up. */
    private fun publishStatus() {
        _status.value = connectionStatus(
            socket = socket.state.value,
            signedIn = signedIn,
            manualClose = manualClose,
            networkPathUsable = networkPathUsable,
            reconnectAttempts = reconnectAttempts,
            returningQuietly = returningQuietly,
        )
    }

    /** Saved credentials, if any. */
    fun savedCredentials(): Credentials? = store.load()

    /**
     * Settings > Connection > Cloudflare Access: saves [clientId] and
     * [clientSecret] for the open dashboard without reconnecting; the next
     * request, reconnect or launch carries them. A blank secret keeps the
     * saved one (the form cannot show it again), and a blank Client ID clears
     * the token.
     */
    fun updateCloudflareAccess(clientId: String, clientSecret: String) {
        if (clientId.isBlank()) {
            clearCloudflareAccess()
            return
        }
        synchronized(lifecycleLock) {
            val current = credentials ?: store.load() ?: return
            val updated = current.copy(
                cfClientId = clientId.trim(),
                cfClientSecret = clientSecret.trim().ifBlank { current.cfClientSecret },
            )
            store.save(updated)
            if (credentials != null) credentials = updated
            applyCloudflareAccess(updated)
        }
    }

    /** Settings > Connection > Cloudflare Access > Clear: the token goes and the next reconnect runs without it. */
    fun clearCloudflareAccess() {
        synchronized(lifecycleLock) {
            val current = credentials ?: store.load() ?: return
            val updated = current.copy(cfClientId = "", cfClientSecret = "")
            store.save(updated)
            if (credentials != null) credentials = updated
            // An interactive Access cookie (#124) is a separate credential and
            // stays in force; only the service token was cleared.
            applyCloudflareAccess(updated)
        }
    }

    /**
     * Sets what the shared client adds at the edge: the service-token headers
     * and/or the interactive Access cookie (#124), only on requests to this
     * dashboard's own origin (iOS binds them to the gateway's origin).
     */
    private fun applyCloudflareAccess(c: Credentials?) {
        access.current = c?.let {
            CloudflareAccessToken.ofAny(
                it.baseUrl, it.cfClientId, it.cfClientSecret, it.cfCookieHeader,
            )
        }
    }

    // ------------------------------------------------------------------
    // session RPCs
    // ------------------------------------------------------------------

    /**
     * The profile's chats and scheduled (cron) runs, as one list the caller
     * splits by source.
     *
     * Read from the dashboard's profile-scoped listing, not the gateway's
     * `session.list`: that RPC reads the main DB, which on a host serving
     * several profiles can list nothing for this one, and iOS says never to
     * merge it into the list (`HermesClient.swift:25`). iOS reads
     * `GET /api/profiles/sessions` for the chats and again with `source=cron`
     * for the runs (`profileSessionsPath`/`cronSessionsPath`,
     * AppState+SessionCatalog.swift:759-784); a host older than the route
     * (404) still answers the RPC, so the list stays as it was.
     */
    suspend fun sessions(): List<SessionSummary> = try {
        val profile = profileName()
        val generation = synchronized(lifecycleLock) { lifecycleGen }
        coroutineScope {
            val chats = async {
                dashboardSessionPages(profile, generation)
            }
            // A failed cron read keeps the chats, as iOS keeps its cron snapshot
            // and lists on (`timedCronCatalogFetch`, AppState+SessionCatalog.swift:420-440).
            val cron = async {
                runCatching { dashboardSessionPage(profile, SESSION_LIST_CRON_QUERY).rows }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrDefault(emptyList())
            }
            val rows = (chats.await() + cron.await()).distinctBy { it.id }
            withVisibleUnread(rows, profile, generation)
        }
    } catch (e: DashboardHttpException) {
        // Any other failure keeps the list on screen: these rows have no pins and stop at the newest 200.
        if (e.status != 404) throw e
        Parse.sessions(socket.call(METHOD_SESSION_LIST))
    }

    /** The newest [limit] chats of [profile], whichever profile this connection runs as: Chats > All. */
    suspend fun profileChats(profile: String, limit: Int): List<SessionSummary> = try {
        val generation = synchronized(lifecycleLock) { lifecycleGen }
        val answer = dashboardPluginRequest(
            method = "GET",
            path = PROFILE_SESSIONS_PATH,
            profile = profile,
            query = SESSION_LIST_CHAT_QUERY + listingProfileQuery(profile) + ("limit" to limit.toString()),
        )
        withVisibleUnread(Parse.dashboardSessions(answer, profile), profile, generation, ofActiveProfile = false)
    } catch (e: DashboardHttpException) {
        // A host older than the route lists one profile's chats, as for [sessions]: the one this runs as.
        if (e.status != 404 || profile != profileName()) throw e
        Parse.sessions(socket.call(METHOD_SESSION_LIST)).filterNot(SessionManagement::isCron)
            .sortedByDescending { it.updatedAt ?: 0.0 }.take(limit)
    }

    // Like iOS ChatReadState, check whether anything visible arrived after the read.
    // Keep the answer local to this listing. A shared read could clear a newer reply.
    private suspend fun withVisibleUnread(
        rows: List<SessionSummary>,
        profile: String,
        generation: Long,
        ofActiveProfile: Boolean = true,
    ): List<SessionSummary> {
        val ids = rows.asSequence().filter { row ->
            val read = row.lastReadAt ?: return@filter false
            row.unread == true && row.profile == profile && read > 0 && (row.updatedAt ?: 0.0) > read
        }.map { it.id }.take(200).toSet()
        if (ids.isEmpty()) return rows
        val client = synchronized(lifecycleLock) {
            if (generation != lifecycleGen || (ofActiveProfile && profileName() != profile)) return rows
            restClient()
        }
        val answer = try {
            client.json(
                "POST", "/api/plugins/conduit_push/sessions/last-visible",
                BotWorkApi.profileQuery(profile, usesConduitProfileParam),
                buildJsonObject { put("ids", JsonArray(ids.map(::JsonPrimitive))) },
                callTimeoutMs = 2_000,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return rows
        }
        if (answer["ok"] != JsonPrimitive(true) || synchronized(lifecycleLock) { generation != lifecycleGen }) return rows
        val visible = answer["sessions"] as? JsonObject ?: return rows
        return rows.map { row ->
            if (row.id !in ids) return@map row
            val read = row.lastReadAt ?: return@map row
            val value = visible[row.id]
            val at = (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            if (value == JsonNull || (at != null && at > 0 && at <= read)) row.copy(unread = false) else row
        }
    }

    /** One page of `/api/profiles/sessions`; [total] is how many chats the host counts in the whole list. */
    private class SessionPage(val rows: List<SessionSummary>, val total: Int?, val hasMore: Boolean)

    /** Every chat a walk of the pages found, for the reads after it; with no [total], only for a walk that fails. */
    private class WholeChatList(
        val profile: String,
        val generation: Long,
        val readAt: Long,
        val total: Int?,
        val rows: List<SessionSummary>,
    )

    /** One walk at a time: a chat opened while the list is read waits for that walk instead of sending its own. */
    private val chatWalk = Mutex()

    /** Read and written under [chatWalk]. */
    private var wholeChatList: WholeChatList? = null

    /** Chats changed from this app since the last walk began, so its rows for them are old. */
    private val changedChats: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Chats deleted or archived here, by profile, so a walk that fails must not bring them back. */
    private val removedChats: ConcurrentHashMap<String, MutableSet<String>> = ConcurrentHashMap()

    private fun noteChanged(sessionId: String, profile: String?) {
        if (profile == null || profile == profileName()) changedChats += sessionId
    }

    private fun noteRemoved(sessionId: String, profile: String?, removed: Boolean = true) {
        val chats = removedChats.computeIfAbsent(profile ?: profileName()) { ConcurrentHashMap.newKeySet() }
        if (removed) chats += sessionId else chats -= sessionId
    }

    /** Pull to refresh: the next [sessions] reads every page again. */
    fun forgetWholeChatList() {
        changedChats += "" // on no page, so neither the last walk nor one under way is used again
    }

    /**
     * Every chat of [profile], newest first. The newest page is always read;
     * the older ones only when [olderChats] can't vouch for the last walk, as
     * Hermes says the chats changed after every turn and a long list has many
     * pages. The first page's failure is the read's; a later one keeps the
     * pages already read, as iOS keeps the rows the dashboard gave (issue 4081),
     * and the last walk's chats past them.
     */
    private suspend fun dashboardSessionPages(profile: String, generation: Long): List<SessionSummary> = chatWalk.withLock {
        wholeChatList = wholeChatList?.takeIf { it.profile == profile && it.generation == generation }
        val removed = removedChats.computeIfAbsent(profile) { ConcurrentHashMap.newKeySet() }
        val removedBefore = removed.toSet()
        var page = dashboardSessionPage(profile, SESSION_LIST_CHAT_QUERY)
        val total = page.total
        if (!page.hasMore) {
            // The whole list fits one page: that page is the walk, so the kept rows are these.
            val listed = page.rows.filter { it.id !in removed || it.id in removedBefore }
            removed.removeAll(listed.mapTo(HashSet()) { it.id })
            wholeChatList = WholeChatList(profile, generation, System.currentTimeMillis(), total, listed)
            changedChats.clear()
            return@withLock listed
        }
        olderChats(page)?.let { return@withLock page.rows + it }

        // The ones deleted or archived here are gone; the rest may only have been changed.
        val before = wholeChatList?.rows.orEmpty().filter { it.id !in removed }
        wholeChatList = WholeChatList(profile, generation, readAt = 0, total = null, before)
        changedChats.clear()
        val rows = page.rows.toMutableList()
        for (index in 1 until SESSION_LIST_MAX_PAGES) {
            if (!page.hasMore) break
            page = try {
                dashboardSessionPage(profile, SESSION_LIST_CHAT_QUERY, index)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return@withLock (rows + before).distinctBy { it.id }.filter { it.id !in removed }
                    .take(SESSION_LIST_MAX_PAGES * SESSION_LIST_PAGE_SIZE)
            }
            rows += page.rows
        }
        // A chat the host lists again was restored elsewhere; one removed while this walk ran stays out.
        val listed = rows.filter { it.id !in removed || it.id in removedBefore }
        removed.removeAll(listed.mapTo(HashSet()) { it.id })
        wholeChatList = WholeChatList(profile, generation, System.currentTimeMillis(), total, listed)
        listed
    }

    /**
     * The last walk's chats past [newest], or null when they have to be read
     * again: the walk is old, the host's count moved by anything but the chats
     * new on this page (one was deleted, archived or compacted), or a chat
     * further back was changed here or unpinned (Hermes puts every pinned chat
     * on the first page).
     */
    private fun olderChats(newest: SessionPage): List<SessionSummary>? {
        val whole = wholeChatList ?: return null
        if (System.currentTimeMillis() - whole.readAt !in 0 until WHOLE_CHAT_LIST_MAX_AGE_MS) return null
        val grownBy = (newest.total ?: return null) - (whole.total ?: return null)
        val listed = newest.rows.mapTo(HashSet()) { it.id }
        val known = whole.rows.mapTo(HashSet()) { it.id }
        val older = whole.rows.filter { it.id !in listed }
        return older.takeIf {
            listed.count { it !in known } == grownBy && listed.containsAll(changedChats) && older.none { it.pinned }
        }?.take(SESSION_LIST_MAX_PAGES * SESSION_LIST_PAGE_SIZE - newest.rows.size)
    }

    /**
     * Page [index] of the listing [query] asks for. A short page is the
     * list's end, unless the host counts more: an older one drops rows after
     * cutting the page (iOS `dashboardSessions`, AppState+SessionCatalog.swift).
     */
    private suspend fun dashboardSessionPage(
        profile: String,
        query: List<Pair<String, String>>,
        index: Int = 0,
    ): SessionPage {
        val offset = index * SESSION_LIST_PAGE_SIZE
        // One deadline for the whole page: a sign-in retry or a 429 wait would each get the full
        // call timeout again, and the walk holds its lock meanwhile.
        val answer = try {
            withTimeoutOrNull(sessionListTimeoutMs) {
                dashboardPluginRequest(
                    method = "GET",
                    path = PROFILE_SESSIONS_PATH,
                    profile = profile,
                    query = query + listingProfileQuery(profile) + listOf(
                        "limit" to SESSION_LIST_PAGE_SIZE.toString(),
                        "offset" to offset.toString(),
                    ),
                    callTimeoutMs = SESSION_LIST_TIMEOUT_MS,
                )
            }
        } catch (e: CancellationException) {
            // The call reports the deadline as a cancelled HTTP call; only the caller's own
            // cancellation ends the read.
            if (!currentCoroutineContext().isActive) throw e
            null
        } ?: throw IOException("Hermes didn't answer.")
        val batch = (answer["sessions"] as? JsonArray)?.size ?: 0
        // A store Hermes couldn't read answers 200 with no chats and a total of 0: a failure, not the end.
        val failure = (answer["errors"] as? JsonArray)?.firstOrNull() as? JsonObject
        if (batch == 0 && failure != null) throw IOException((failure["error"] as? JsonPrimitive)?.contentOrNull)
        val total = (answer["total"] as? JsonPrimitive)?.intOrNull
        return SessionPage(
            rows = Parse.dashboardSessions(answer, profile),
            total = total,
            hasMore = batch >= SESSION_LIST_PAGE_SIZE || (batch > 0 && total != null && total > offset + SESSION_LIST_PAGE_SIZE),
        )
    }

    /**
     * The profile parameter [dashboardPluginRequest]'s [profileQuery] leaves
     * out for the dashboard's own profile: `/api/profiles/sessions` defaults
     * it to `all`, every profile's store (`web_routers/profiles.py:577`), so
     * the default profile names itself, as iOS names it on every listing
     * (`DashboardPath.withExplicitProfile`, DashboardPath.swift:51-57).
     */
    private fun listingProfileQuery(profile: String): List<Pair<String, String>> =
        if (profile == DEFAULT_PROFILE) listOf("profile" to profile) else emptyList()

    /**
     * Optional observer notified whenever `botRoster()` loads, with its captured dashboard scope, and
     * again when a bot's picture turns out to have changed.
     */
    @Volatile
    var onBotRosterLoaded: ((BotRosterSnapshot, String) -> Unit)? = null

    private val _botRosters = MutableSharedFlow<BotRosterSnapshot>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** What [onBotRosterLoaded] gets, for the screens: whichever one read the roster, all show it. */
    val botRosters: SharedFlow<BotRosterSnapshot> = _botRosters.asSharedFlow()

    /** Held while a roster goes out, so an older one never follows a newer one. */
    private val rosterLock = Any()
    private var newestRoster: BotRosterSnapshot? = null

    /** The picture each bot wore when last asked, for the dashboard it was asked on. */
    @Volatile
    private var pictureRevisions: Pair<String, Map<String, String>> = "" to emptyMap()

    @Volatile
    private var pictureCheck: Job? = null

    /** Optional observer notified whenever `botAvatar()` fetches bytes, with its captured dashboard scope. */
    @Volatile
    var onBotAvatarLoaded: ((String, ByteArray, String) -> Unit)? = null

    /** Optional observer notified on [signOut] so background notification services/caches clean up. */
    @Volatile
    var onSignedOut: (() -> Unit)? = null

    /** Optional observer notified when [signIn] or [resumeSaved] completes. */
    @Volatile
    var onSignedIn: ((String) -> Unit)? = null

    /**
     * Optional observer notified right before [signIn] commits replacement credentials at the same
     * normalized dashboard URL with a different account identity. Must return true only when
     * durable outbox revocation succeeded; returning false aborts the replacement sign-in.
     */
    @Volatile
    var onDashboardCredentialsReplaced: ((String) -> Boolean)? = null

    private fun authIdentityChanged(previous: AuthMode?, next: AuthMode?): Boolean {
        if (previous == null && next == null) return false
        if (previous == null || next == null || previous::class != next::class) return true
        return when (previous) {
            is AuthMode.Password -> previous.user != (next as AuthMode.Password).user
            is AuthMode.Token -> previous.token != (next as AuthMode.Token).token
            is AuthMode.Bearer -> {
                val n = next as AuthMode.Bearer
                when {
                    previous.provider != n.provider -> true
                    previous.userId.isNotBlank() && n.userId.isNotBlank() -> previous.userId != n.userId
                    else -> previous.accessToken != n.accessToken
                }
            }
            is AuthMode.CookieSession -> previous.cookieHeader != (next as AuthMode.CookieSession).cookieHeader
        }
    }

    /** Optional observer notified when [signIn] or [resumeSaved] switches to a different dashboard URL. */
    @Volatile
    var onDashboardChanged: ((String) -> Unit)? = null

    /** Optional observer notified when [switchProfile] or [signIn] changes the active profile on the same dashboard. */
    @Volatile
    var onProfileChanged: ((String) -> Unit)? = null

    /** Profile-scoped scheduled-job Inbox listing (`inbox.list`). */
    suspend fun inboxList(limit: Int = HermesInboxListResponse.DEFAULT_LIMIT): HermesInboxListResponse =
        HermesInboxParse.decodeList(
            socket.call("inbox.list", buildJsonObject { put("limit", limit.coerceIn(1, HermesInboxListResponse.DEFAULT_LIMIT)) }),
        )

    /** Marks one scheduled-job Inbox item read or unread (`inbox.read`); returns the server's `unread` flag. */
    suspend fun inboxMarkRead(sessionId: String, read: Boolean = true): Boolean =
        HermesInboxParse.decodeReadResult(
            socket.call("inbox.read", buildJsonObject { put("session_id", sessionId); put("read", read) }),
            requestedRead = read,
        )

    /** Optional observer notified whenever [refreshPluginCapabilities] updates plugin capabilities. */
    @Volatile
    var onPluginCapabilitiesLoaded: ((NotifierPluginCapabilities) -> Unit)? = null

    suspend fun profiles(): List<String> = Parse.profiles(socket.call(METHOD_PROFILES_LIST, scoped = false))

    /**
     * Profile list that works even while backgrounded without an open WebSocket:
     * tries `profiles.list` over WS first, then HTTP `GET /api/profiles`, then
     * the Kanban plugin's `GET /api/plugins/kanban/profiles`.
     */
    suspend fun profilesForBackground(): List<String> {
        try {
            val ws = profiles()
            if (ws.isNotEmpty()) return ws
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        try {
            val response = restClient().json("GET", PROFILES_PATH)
            val names = Parse.profiles((response["_array"] as? JsonArray) ?: response)
            if (names.isNotEmpty()) return names.distinct()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        return try {
            KanbanApi(restClient()).profiles().map { it.name }.filter { it.isNotBlank() }.distinct()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // ------------------------------------------------------------------
    // Bots (iOS HermesClient.swift:2970-3020)
    // ------------------------------------------------------------------

    private fun captureScope(): Pair<Long, String>? = synchronized(lifecycleLock) {
        normalizeDashboardScope((credentials ?: store.load())?.baseUrl).takeIf { it.isNotEmpty() }?.let { lifecycleGen to it }
    }

    private fun isScopeCurrent(captured: Pair<Long, String>): Boolean = synchronized(lifecycleLock) {
        lifecycleGen == captured.first && normalizeDashboardScope((credentials ?: store.load())?.baseUrl) == captured.second
    }

    /**
     * `profiles.list` read as the bot roster. Gateway-wide, so it is sent
     * unscoped. Null when the answer isn't a profiles envelope.
     */
    suspend fun botRoster(): BotRosterSnapshot? {
        val captured = captureScope()
        val read = BotRosterParse.roster(socket.call(METHOD_PROFILES_LIST, scoped = false)) ?: return null
        if (captured == null || !isScopeCurrent(captured)) return read
        val known = pictureRevisions.takeIf { it.first == captured.second }?.second.orEmpty()
        return BotPictureRevisions.stamp(read, known).also { snapshot ->
            synchronized(rosterLock) {
                newestRoster = snapshot
                publishRoster(snapshot, captured.second)
                // Names never wait for the pictures: a roster with moved ones follows this one.
                pictureCheck?.cancel()
                pictureCheck = scope.launch { recheckPictures(snapshot, captured) }
            }
        }
    }

    private fun publishRoster(snapshot: BotRosterSnapshot, dashboard: String) {
        onBotRosterLoaded?.invoke(snapshot, dashboard)
        _botRosters.tryEmit(snapshot)
    }

    /** Asks which picture each bot of [snapshot] wears now (iOS `recheckBotPictures`). A failed ask changes nothing. */
    private suspend fun recheckPictures(snapshot: BotRosterSnapshot, captured: Pair<Long, String>) {
        val plugin = pluginCapabilities.first { it.state != NotifierPluginCapabilities.State.Unknown }
        // Another dashboard may have been opened meanwhile: it must not be sent this one's bots.
        if (!isScopeCurrent(captured)) return
        val revisions = if (plugin.reports(BotPictureRevisions.CAPABILITY)) {
            val names = snapshot.bots.joinToString(",") { it.name }
            val dashboard = pinnedPluginClient(captured.second, null, PICTURE_REVISIONS_TIMEOUT_MS) ?: return
            try {
                BotPictureRevisions.read(
                    dashboard.request("GET", BotPictureRevisions.PATH, DEFAULT_PROFILE, listOf("names" to names), null),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return
        } else {
            BotPictureRevisions.ofLooks(snapshot.bots)
        }
        if (!isScopeCurrent(captured)) return
        // Two dashboards' bots can share a name and a revision, but not a picture.
        val dashboard = Integer.toHexString(captured.second.hashCode())
        val stamped = revisions.mapValues { (_, revision) -> "$dashboard:$revision" }
        val moved = BotPictureRevisions.stamp(snapshot, stamped)
        synchronized(rosterLock) {
            if (newestRoster !== snapshot) return
            pictureRevisions = captured.second to stamped
            if (moved != snapshot) publishRoster(moved, captured.second)
        }
    }

    /**
     * The bot's canonical-chat registry lookup: the profile's session titled
     * exactly "Bot Chat", hidden rows included. Null reads as a failed lookup.
     */
    suspend fun findBotChatSession(profile: String): List<BotChatLookupRow>? {
        val result = socket.call(
            METHOD_SESSION_LIST,
            buildJsonObject {
                put("profile", profile)
                put("title", BotMode.CANONICAL_CHAT_TITLE)
                put("limit", BotMode.LOOKUP_SESSION_LIMIT)
                put("include_hidden", true)
            },
        )
        return BotChatLookupParse.rows(result)
    }

    /**
     * Creates the bot's ONE forever chat: born hidden, titled "Bot Chat",
     * following the profile's current config. Returns the stored id, or null
     * when the gateway named none (the caller finds it by its title).
     */
    suspend fun createBotChat(profile: String): String? {
        val result = socket.call(
            METHOD_SESSION_CREATE,
            buildJsonObject {
                put("profile", profile)
                put("title", BotMode.CANONICAL_CHAT_TITLE)
                put("hidden", true)
                put("follow_profile_config", true)
                put("source", "gui")
            },
        )
        val obj = result as? JsonObject ?: JsonObject(emptyMap())
        val live = stringOf(obj["session_id"])?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("The gateway named no session")
        val stored = listOf("stored_session_id", "storedSessionId", "session_key")
            .firstNotNullOfOrNull { stringOf(obj[it])?.trim()?.takeIf { s -> s.isNotEmpty() } }
        sessionRevisions.noteFromResult(result, live, stored)
        sessionGenerations.noteFromResult(result, live, stored)
        noteSessionProfile(profile, listOf(live, stored))
        // The eager title write materializes the lazy row before any open.
        setSessionTitle(live, BotMode.CANONICAL_CHAT_TITLE, profile)
        return stored
    }

    // ------------------------------------------------------------------
    // context and compression (plan 2, task 2.7 slice A)
    // ------------------------------------------------------------------

    /**
     * `session.context_breakdown {session_id}` (docs/protocol/plan2.md §8;
     * iOS `contextBreakdown`, HermesClient.swift:5218).
     */
    suspend fun contextBreakdown(id: String): ContextBreakdown {
        val result = socket.call(
            METHOD_CONTEXT_BREAKDOWN,
            buildJsonObject { put("session_id", liveIdFor(id)) },
        )
        return ContextParse.breakdown(result)
            ?: throw IllegalStateException("session.context_breakdown returned no breakdown")
    }

    /**
     * `session.compress {session_id}` — the dedicated manual-compression RPC
     * the chat's `/compress` runs (docs/protocol/plan2.md §9; iOS
     * `compressSession`, HermesClient.swift:5417-5442). Its LLM-scale budget
     * lets a large chat finish. The session authority has no
     * `session.compress`: there a compression is a `session.mutate`
     * (operation `compress`, fenced by revision and generation), and its
     * `slash.exec` refuses `/compress` (iOS `compressSession`,
     * HermesClient.swift:5507-5531). A socket that hasn't said it is the
     * authority tries `session.compress` first; a shape refusal goes on to
     * the mutation, and only a gateway that has neither falls back to the
     * typed command through `slash.exec`.
     *
     * The mutation goes out on a short-lived socket of its own
     * ([onSideSocket]): the authority runs a connection's requests one at a
     * time and holds the turn for the whole summarization, which on the main
     * socket parked every resume, list and keepalive behind it until they
     * timed out. The authority authorizes the mutation by the caller's login,
     * not by the socket that resumed the chat. `session.compress` and the
     * `slash.exec` fallback stay on the main socket: on the older gateways
     * that answer them a live session id belongs to the connection that
     * resumed it.
     */
    suspend fun compressSession(id: String): SessionCompress {
        val target = liveIdFor(id)
        if (!speaksSessionAuthority) {
            val params = buildJsonObject { put("session_id", target) }
            try {
                val result = socket.call(METHOD_SESSION_COMPRESS, params, timeoutMs = SESSION_COMPRESS_TIMEOUT_MS)
                return ContextParse.compressResult(result)
            } catch (e: RpcError) {
                if (!SessionAuthority.refusesShape(e)) throw e
                // No `session.compress` here: the authority's mutation next.
            }
        }
        val result = try {
            // On a socket of its own: the gateway runs one connection's
            // requests one at a time, and the mutation holds its turn for the
            // whole summarization, so on the shared socket every resume, list
            // and send behind it would time out at 30 s.
            onSideSocket { via ->
                suspend fun compress() = authorityMutation(
                    target,
                    "compress",
                    JsonObject(emptyMap()),
                    fencesGeneration = true,
                    timeoutMs = SESSION_COMPRESS_TIMEOUT_MS,
                    via = via,
                )
                try {
                    compress()
                } catch (e: RpcError) {
                    // The authority fences the commit, after the summary, on the
                    // revision the request named: anything that moved the chat
                    // meanwhile (a message, a read mark, a rename) refuses it and
                    // nothing is kept. The refusal carries the fresh fences and
                    // authorityMutation has already gone once more with them;
                    // a second refusal is said plainly.
                    throw compressConflictOr(e)
                }
            }
        } catch (e: RpcError) {
            if (speaksSessionAuthority || !SessionAuthority.refusesShape(e)) throw e
            // Neither verb: an older gateway that still runs the typed command.
            return SessionCompress(status = "compressed", headline = slashExec(id, "compress").printedText)
        }
        return ContextParse.compressResult(result)
    }

    /** A compress the chat's own changes refused: said plainly, not as the bare code. */
    private fun compressConflictOr(e: RpcError): Throwable =
        if (SessionAuthority.reason(e) == REVISION_CONFLICT) CompressConflictException(e) else e

    /**
     * One chat's tokens and cost from the notifier plugin
     * (`GET /api/plugins/conduit_push/sessions/usage`, iOS `SessionUsage.path`
     * and `SessionUsageReadout`, SessionUsage.swift:29-109).
     */
    suspend fun sessionUsage(sessionId: String, profile: String): SessionUsageReadout {
        val http = try {
            restClient()
        } catch (_: Throwable) {
            return SessionUsageReadout.Failed
        }
        return try {
            val answer = http.json(
                "GET",
                SESSION_USAGE_PATH,
                listOf("session_id" to sessionId) + profileQuery(profile),
            )
            SessionUsageReadout.Loaded(SessionUsageParse.sessionUsage(answer))
        } catch (e: DashboardHttpException) {
            when {
                // Hermes has no row for the chat yet: nothing has run in it.
                e.status == 404 && e.detail.contains(SessionUsageParse.MISSING_SESSION_DETAIL, ignoreCase = true) ->
                    SessionUsageReadout.NothingYet
                // No such route, or the plugin is off for this profile.
                e.status == 404 -> SessionUsageReadout.NeedsPluginUpdate
                else -> SessionUsageReadout.Failed
            }
        } catch (_: Throwable) {
            SessionUsageReadout.Failed
        }
    }

    /**
     * Each reply's tokens per second from the notifier plugin
     * (`GET /api/plugins/conduit_push/sessions/reply-speeds`, iOS
     * `AppState.loadOpenChatReplySpeeds`, AppState+ReplySpeeds.swift:15-31).
     * Null when there is nothing to show: no route (a plugin older than
     * 0.204.0), a chat Hermes has no row for yet, or a failed read.
     */
    suspend fun replySpeeds(sessionId: String, profile: String): ReplySpeeds? {
        val http = try {
            restClient()
        } catch (_: Throwable) {
            return null
        }
        return try {
            ReplySpeeds.parse(
                http.json("GET", ReplySpeeds.PATH, listOf("session_id" to sessionId) + profileQuery(profile)),
            )
        } catch (_: Throwable) {
            null
        }
    }

    // ------------------------------------------------------------------
    // projects (plan 2, task 2.7 slice B)
    // ------------------------------------------------------------------

    /**
     * `projects.tree {preview_limit: 3, profile?}` (docs/protocol/plan2.md
     * §11; iOS `projects`, HermesClient.swift:3284). An explicit [profile]
     * reads another profile's projects.db for a project's page.
     */
    suspend fun projects(profile: String? = null): List<ProjectSummary> {
        val params = buildJsonObject {
            put("preview_limit", 3)
            if (!profile.isNullOrBlank()) put("profile", profile)
        }
        return ProjectsParse.tree(socket.call(METHOD_PROJECTS_TREE, params), profile)
    }

    /** `projects.project_sessions {project_id, profile?}` (iOS `projectSessions`, HermesClient.swift:3291). */
    suspend fun projectSessions(projectId: String, profile: String? = null): ProjectSessionDetail? {
        val params = buildJsonObject {
            put("project_id", projectId)
            if (!profile.isNullOrBlank()) put("profile", profile)
        }
        return ProjectsParse.projectSessions(socket.call(METHOD_PROJECTS_PROJECT_SESSIONS, params), profile)
    }

    /**
     * `projects.create {name, folders, primary_path, use: true}`
     * (docs/protocol/plan2.md §11; iOS `createProject`,
     * HermesClient.swift:3298).
     */
    suspend fun createProject(name: String, folders: List<String>): ProjectSummary? {
        val result = socket.call(
            METHOD_PROJECTS_CREATE,
            buildJsonObject {
                put("name", name)
                put("folders", JsonArray(folders.map { JsonPrimitive(it) }))
                put("primary_path", folders.firstOrNull() ?: "")
                put("use", true)
            },
        )
        return ProjectsParse.createdProject(result, profileName())
    }

    /** `projects.update {id, name}` (iOS `renameProject`, HermesClient.swift:3310). */
    suspend fun renameProject(projectId: String, name: String) {
        socket.call(
            METHOD_PROJECTS_UPDATE,
            buildJsonObject {
                put("id", projectId)
                put("name", name)
            },
        )
    }

    /** `projects.delete {id}`: the record and folder list go; files and chats stay (iOS `deleteProject`). */
    suspend fun deleteProject(projectId: String) {
        socket.call(METHOD_PROJECTS_DELETE, buildJsonObject { put("id", projectId) })
    }

    /**
     * A folder of the Hermes host's filesystem, for the project folder
     * picker: `GET /api/fs/list?path=` (iOS `workspaceDirectoryEntries`,
     * AppState+Workspace.swift:380-410).
     */
    suspend fun workspaceFolders(path: String, profile: String): WorkspaceFolders {
        val http = try {
            restClient()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return WorkspaceFolders(error = dashboardErrorMessage(t))
        }
        return try {
            val answer = http.json("GET", FS_LIST_PATH, listOf("path" to path) + profileQuery(profile))
            val error = (answer["error"] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!error.isNullOrEmpty()) {
                WorkspaceFolders(error = error)
            } else {
                WorkspaceFolders(entries = ProjectsParse.workspaceListing(answer))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            WorkspaceFolders(error = dashboardErrorMessage(t))
        }
    }

    /**
     * A new folder in [folder] through the plugin's workspace route
     * (`POST /workspace/mkdir`, iOS `WorkspaceFilesClient.makeFolder`,
     * WorkspaceFiles.swift:106-108). Nil when it couldn't be made.
     */
    suspend fun makeFolder(root: String, folder: String, name: String, profile: String): String? {
        val http = try {
            restClient()
        } catch (_: Throwable) {
            return null
        }
        val body = buildJsonObject {
            put("root", root)
            put("path", folder)
            put("name", name)
        }
        return try {
            ProjectsParse.madeFolder(http.json("POST", WORKSPACE_MKDIR_PATH, profileQuery(profile), body))?.path
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * `session.create {"source": "gui", "profile"?, "hidden"?}` -> ChatIds(live = session_id, stored = stored_session_id).
     * A [hidden] chat stays out of the chat list.
     */
    suspend fun createSession(profile: String? = null, expectedGeneration: Int? = null, hidden: Boolean = false): ChatIds {
        val params = buildJsonObject {
            put("source", "gui")
            if (hidden) put("hidden", true)
            val named = profile?.trim()
            if (!named.isNullOrEmpty()) put("profile", named)
        }
        val result = socket.call(METHOD_SESSION_CREATE, params, expectedGeneration = expectedGeneration)
        val obj = result as? JsonObject ?: JsonObject(emptyMap())
        val live = stringOf(obj["session_id"])
        val stored = stringOf(obj["stored_session_id"]) ?: live ?: ""
        val ids = ChatIds(live = live, stored = stored)
        registerChat(ids)
        noteSessionProfile(profile, listOf(live, stored))
        sessionRevisions.noteFromResult(result, ids.live, ids.stored)
        sessionGenerations.noteFromResult(result, ids.live, ids.stored)
        return ids
    }

    /**
     * New conversation in a project's folder: `session.create {cwd, cwd_explicit,
     * profile?}` (iOS `HermesClient.createSession(cwd:inProfile:)`,
     * HermesClient.swift:3690-3740). `cwd_explicit` makes the chat land in the
     * folder even on a gateway whose profile configures `terminal.cwd`; a
     * Hermes from before it refuses the unknown key, so it goes again once
     * without it.
     */
    suspend fun createSessionIn(cwd: String, profile: String?): ChatIds {
        fun params(explicit: Boolean) = buildJsonObject {
            put("source", "gui")
            if (!profile.isNullOrBlank()) put("profile", profile)
            put("cwd", cwd)
            if (explicit) put("cwd_explicit", true)
        }
        val result = try {
            socket.call(METHOD_SESSION_CREATE, params(explicit = true))
        } catch (e: RpcError) {
            if (!e.message.contains("cwd_explicit")) throw e
            socket.call(METHOD_SESSION_CREATE, params(explicit = false))
        }
        val obj = result as? JsonObject ?: JsonObject(emptyMap())
        val live = stringOf(obj["session_id"])
        val stored = stringOf(obj["stored_session_id"]) ?: live ?: ""
        val ids = ChatIds(live = live, stored = stored)
        registerChat(ids)
        noteSessionProfile(profile, listOf(live, stored))
        sessionRevisions.noteFromResult(result, ids.live, ids.stored)
        sessionGenerations.noteFromResult(result, ids.live, ids.stored)
        return ids
    }

    /**
     * `session.resume {"session_id": stored, "cols": 96, "source": "desktop",
     * "profile"?}`. Result `session_id` = LIVE id, `resumed` = stored id,
     * `running` = whether a turn is in progress.
     *
     * [profile] is the chat's own profile when it isn't the dashboard's (a
     * bot's chat lives in the bot profile's state.db): the gateway opens that
     * profile's store, where without it the resume lands on the dashboard's
     * and cannot see the session (iOS
     * `resumeSessionObject(_:omitMessages:profile:)`).
     */
    suspend fun resume(stored: String, profile: String? = null, expectedGeneration: Int? = null): Resumed {
        val params = buildJsonObject {
            put("session_id", stored)
            put("cols", 96)
            put("source", "desktop")
            if (!profile.isNullOrBlank()) put("profile", profile)
        }
        val result = socket.call(METHOD_SESSION_RESUME, params, expectedGeneration = expectedGeneration)
        val obj = result as? JsonObject ?: JsonObject(emptyMap())
        val live = stringOf(obj["session_id"])
        val storedId = stringOf(obj["resumed"]) ?: stored
        val ids = ChatIds(live = live, stored = storedId)
        registerChat(ids)
        // The profile the resume went to: the one named, else the one
        // recorded for this chat (iOS `noteSessionProfile` at resume).
        noteSessionProfile(
            profile?.takeIf { it.isNotBlank() } ?: sessionProfiles[stored],
            listOf(stored, ids.live, ids.stored),
        )
        sessionRevisions.noteFromResult(result, stored, ids.live, ids.stored)
        sessionGenerations.noteFromResult(result, stored, ids.live, ids.stored)
        val running = (obj["running"] as? JsonPrimitive)?.booleanOrNull ?: false
        val messages = Parse.transcript(result)
        val approval = Parse.pendingApproval(result)
        val pendingClarify = Parse.pendingClarify(result)
        replayOpenDisplaySudoRequests(obj["open_requests"])
        // The snapshot's window and prompt cache deadline (iOS parses them off
        // `session.info`/resume; PromptCache.swift:53-60).
        val info = obj["info"] as? JsonObject
        val context = info?.let { ContextParse.snapshotContext(it) }
        val promptCacheWarmUntil = info?.let { ContextParse.snapshotPromptCache(it) }
        // The chat's working folder, from the snapshot's `cwd` (iOS
        // `SessionRuntimeSnapshot.cwd`, HermesClient.swift:627).
        val cwd = stringOf(obj["cwd"]) ?: info?.let { stringOf(it["cwd"]) }
        val usage = info?.get("usage") as? JsonObject
        val model = stringOf(info?.get("model")) ?: stringOf(obj["model"]) ?: stringOf(usage?.get("model"))
        val provider = stringOf(info?.get("provider")) ?: stringOf(obj["provider"]) ?: stringOf(usage?.get("provider"))
        val reasoningEffort = Parse.reasoningEffortOf(info) ?: Parse.reasoningEffortOf(obj)
        log("resume ids=${ids.live}/${ids.stored} messages=${messages.size} running=$running approval=${approval?.requestId} clarify=${pendingClarify?.requestId}")
        return Resumed(
            ids = ids,
            messages = messages,
            running = running,
            approval = approval,
            pendingClarify = pendingClarify,
            pendingInputPrompts = InputPromptActivity.pendingFromOpenRequests(obj["open_requests"]),
            pendingConnection = (obj["pending_connection"] as? JsonObject)?.let(ConnectionActivity::from),
            context = context,
            promptCacheWarmUntil = promptCacheWarmUntil,
            cwd = cwd?.trim()?.takeIf { it.isNotEmpty() },
            executionGeneration = SessionAuthority.executionGenerationOf(result),
            subscriptionId = stringOf(obj["subscription_id"]),
            model = model?.trim()?.takeIf { it.isNotEmpty() },
            provider = provider?.trim()?.takeIf { it.isNotEmpty() },
            reasoningEffort = reasoningEffort?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * `prompt.submit {session_id (LIVE), text[, attachments]}`. [images] are
     * the paths `image.attach_bytes` returned for this send. [submissionId]
     * lets retries reuse the same admission key for Hermes 0.23+ dedupe.
     * [profile] pins the explicit profile scope when provided (including `"default"`).
     * [spoken] is what the plugin is told ([TurnSurface]); [voiceTurn] marks Classic voice only.
     */
    suspend fun send(
        id: String,
        text: String,
        images: List<String> = emptyList(),
        submissionId: String? = null,
        expectedGeneration: Int? = null,
        profile: String? = null,
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
    ) = reportingTurnSurface(id, text, spoken) {
        promptSubmit(
            id,
            text,
            queued = false,
            profile = profile,
            images = images,
            submissionId = submissionId,
            expectedGeneration = expectedGeneration,
            voiceTurn = voiceTurn,
        )
    }

    /**
     * `prompt.submit {session_id, text, profile?}` -> its gateway result object
     * (`status`, `admission_id`, `forwarded`, ...), for Send to Hermes.
     */
    suspend fun sendPromptResult(
        id: String,
        text: String,
        profile: String? = null,
        expectedGeneration: Int? = null,
    ): JsonObject? =
        promptSubmit(id, text, queued = false, profile = profile, expectedGeneration = expectedGeneration) as? JsonObject

    /**
     * `prompt.submit {session_id, text, queued: true}` (Queue, #842): Hermes
     * keeps the message as the next turn instead of steering the running one.
     */
    suspend fun sendQueued(
        id: String,
        text: String,
        images: List<String> = emptyList(),
        submissionId: String? = null,
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
    ) = reportingTurnSurface(id, text, spoken) {
        promptSubmit(id, text, queued = true, images = images, submissionId = submissionId, voiceTurn = voiceTurn)
    }

    /**
     * Runs [submit] once the plugin was told where [text] comes from ([TurnSurface]). A report that is slow
     * or fails never stops the send. A send Hermes refused, or that never left, takes its report back, so
     * the same words from another device don't get its line.
     */
    private suspend fun reportingTurnSurface(id: String, text: String, spoken: Boolean, submit: suspend () -> Unit) {
        // Taken together: whatever is signed in next must hear nothing about this message.
        val (dashboard, http) = synchronized(lifecycleLock) {
            captureScope()?.takeIf { pluginCapabilities.value.reports(TurnSurface.CAPABILITY) }?.let { it to restClient() }
        } ?: return submit()
        val live = liveIdFor(id)
        val report = TurnSurface.report(live, text, spoken, readsReplyAloud(id))
        // Left to finish when it is slow: cancelling it could lose a sign-in it was refreshing.
        val upload = scope.launch { runCatching { http.json("POST", TurnSurface.PATH, body = report) } }
        // Leaving the chat during the wait must not stop the send.
        withContext(NonCancellable) { withTimeoutOrNull(TurnSurface.WAIT_MS) { upload.join() } }
        try {
            if (!isScopeCurrent(dashboard)) throw RpcSocketClosedException("connection changed")
            submit()
        } catch (e: Exception) {
            if (e is RpcError || certainlyNotSent(e)) discardTurnSurface(live, text, http)
            throw e
        }
    }

    /** Never waited on. [http] is the client the report went through, so only its dashboard is told. */
    private fun discardTurnSurface(live: String, text: String, http: DashboardHttp) {
        scope.launch {
            for (pause in TurnSurface.DISCARD_DELAYS_MS) {
                delay(pause)
                val error = runCatching { http.json("POST", TurnSurface.DISCARD_PATH, body = TurnSurface.discard(live, text)) }
                    .exceptionOrNull() ?: return@launch
                if (!TurnSurface.discardMayGoLater(error)) return@launch
            }
        }
    }

    /**
     * `prompt.submit {session_id, text[, queued][, profile], submission_id[, attachments]}`:
     * Hermes 0.23+ refuses a send with no `submission_id` (hermes-agent#151715), so
     * each one mints a UUID unless [submissionId] supplies a stable retry id. Gateways older than that reject the unknown
     * field as extra input, so they get the same send once more without it.
     *
     * A current gateway only stages `image.attach_bytes`; a picture reaches
     * the turn when the submit names it in `attachments: [{path, mime}]`.
     * An older gateway holds the staged picture for the next prompt itself
     * and refuses `attachments`, so its retry drops that field too.
     */
    private suspend fun promptSubmit(
        id: String,
        text: String,
        queued: Boolean,
        profile: String? = null,
        images: List<String> = emptyList(),
        submissionId: String? = null,
        expectedGeneration: Int? = null,
        voiceTurn: Boolean = false,
    ): JsonElement {
        val live = liveIdFor(id)
        val (stored, recordedProfile) = resumeTarget(id, profile)
        val effectiveProfile = recordedProfile ?: profileName()
        val submitId = submissionId?.trim()?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString()
        val params = buildJsonObject {
            put("session_id", live)
            put("text", text)
            if (voiceTurn) put(VOICE_TURN, true)
            if (queued) put("queued", true)
            val named = profile?.trim()
            if (!named.isNullOrEmpty()) put("profile", named)
            put("submission_id", submitId)
            val staged = images.mapNotNull { path -> imageMimeOf(path)?.let { path to it } }
            if (staged.isNotEmpty()) {
                putJsonArray(ATTACHMENTS) {
                    staged.forEach { (path, mime) ->
                        add(buildJsonObject { put("path", path); put("mime", mime) })
                    }
                }
            }
        }
        try {
            val result = socket.call(METHOD_PROMPT_SUBMIT, params, expectedGeneration = expectedGeneration)
            sessionGenerations.noteFromResult(result, live, id)
            return result
        } catch (error: RpcError) {
            if (SessionAuthority.isStaleGeneration(error)) {
                // A typed refusal admitted nothing, so the same submit (the
                // same submission_id, an admission key a gateway may dedupe
                // on) goes once more after the generation fence refreshes;
                // a second failure propagates unchanged (#136).
                refreshGeneration(id, error, expectedGeneration = expectedGeneration, profile = profile) ?: throw error
                val result = socket.call(METHOD_PROMPT_SUBMIT, params, expectedGeneration = expectedGeneration)
                sessionGenerations.noteFromResult(result, live, id)
                return result
            }
            if (SessionAuthority.isSubscriptionRequired(error)) {
                // This socket lost its subscription for the session (for example
                // after a reconnect). Resume the same session and profile on the
                // same socket generation, confirm the subscription, then retry
                // once with the same submission_id (#370).
                val resumeGen = expectedGeneration ?: socket.openedGeneration.takeIf { it >= 0 }
                val resumed = resumeForSubscription(stored, effectiveProfile, expectedGeneration = resumeGen)
                    ?: throw error
                val retryLive = resumed.ids.live?.takeIf { it.isNotBlank() } ?: live
                val retryParams = JsonObject(
                    params + mapOf(
                        "session_id" to JsonPrimitive(retryLive),
                        "profile" to JsonPrimitive(effectiveProfile),
                    ),
                )
                val result = socket.call(METHOD_PROMPT_SUBMIT, retryParams, expectedGeneration = resumeGen)
                sessionGenerations.noteFromResult(result, retryLive, id)
                return result
            }
            // The id is the app's own to mint, so any 4000 refusal of the
            // first call retries once without it: a gateway whose contract
            // lacks the field refuses it as extra input — and not every
            // gateway's refusal message names the field (#136). The legacy
            // shape is what such a gateway expects; a second failure
            // propagates unchanged. A gateway of that age predates the
            // voice-turn marker too, so the retry drops it with the rest.
            if (error.code != 4000) throw error
            val legacy = JsonObject(
                params.filterKeys { it != SUBMISSION_ID && it != ATTACHMENTS && it != VOICE_TURN },
            )
            val result = socket.call(METHOD_PROMPT_SUBMIT, legacy, expectedGeneration = expectedGeneration)
            sessionGenerations.noteFromResult(result, live, id)
            return result
        }
    }

    /**
     * `session.redirect {session_id, text[, execution_generation]}` (Steer):
     * Hermes rebuilds the live turn. A canonical gateway fences the call on
     * the running turn's `execution_generation` (`CanonicalCorrectionParams`,
     * `canonical_sessions.py:322`), so the generation this socket has seen
     * for the chat rides along when one is known; a gateway that never named
     * one gets the old shape. A `stale_generation` refusal refreshes the
     * fence once and retries once; a second refusal propagates, and a
     * `rejected` verdict still falls back to a plain send in the caller
     * (#136).
     */
    suspend fun redirect(id: String, text: String): RedirectOutcome {
        val live = liveIdFor(id)
        fun params(generation: Long?) = buildJsonObject {
            put("session_id", live)
            put("text", text)
            generation?.let { put("execution_generation", it) }
        }
        val result = try {
            socket.call(METHOD_SESSION_REDIRECT, params(knownGeneration(id, live)))
        } catch (error: RpcError) {
            if (!SessionAuthority.isStaleGeneration(error)) throw error
            val fresh = refreshGeneration(id, error) ?: throw error
            socket.call(METHOD_SESSION_REDIRECT, params(fresh))
        }
        sessionGenerations.noteFromResult(result, live, id)
        return Parse.redirectOutcome(result)
    }

    /**
     * The profile's busy input mode (`display.busy_input_mode`), read the way
     * iOS does (`HermesClient.swift:3650`): `config.set {key:"busy",
     * value:"status"}` asks without changing it. Unset or unknown is
     * Interrupt; a host that refuses keeps Interrupt.
     */
    suspend fun busyInputMode(): BusyInputMode {
        return try {
            val result = socket.call(
                METHOD_CONFIG_SET,
                buildJsonObject {
                    put("key", "busy")
                    put("value", "status")
                },
            )
            val value = (result as? JsonObject)
                ?.get("value")
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
            BusyInputMode.fromGatewayValue(value)
        } catch (_: Throwable) {
            BusyInputMode.Interrupt
        }
    }

    /** Switches one chat's model without touching the profile default (iOS `HermesClient.setModel`). */
    suspend fun setSessionModel(sessionId: String, provider: String, model: String, confirmed: Boolean = false): ModelSwitchOutcome {
        val target = liveIdFor(sessionId)
        val m = model.trim()
        val p = provider.trim()
        if (speaksSessionAuthority) return authorityModelPick(target, p, m, confirmed)
        val value = listOfNotNull(m, p.takeIf { it.isNotEmpty() }?.let { "--provider $it" }, "--session").joinToString(" ")
        val params = buildJsonObject {
            put("key", "model"); put("session_id", target); put("value", value)
            if (confirmed) put("confirm_expensive_model", true)
        }
        val result = try {
            socket.call(METHOD_CONFIG_SET, params)
        } catch (e: RpcError) {
            if (!SessionAuthority.modelViaAuthority(e)) throw e
            return try { authorityModelPick(target, p, m, confirmed) }
            catch (fb: RpcError) { throw if (SessionAuthority.isUnknownMethod(fb)) e else fb }
        }
        return parseModelSwitchOutcome(result, m, fromConfigSet = true)
    }

    private suspend fun authorityModelPick(target: String, provider: String, model: String, confirmed: Boolean): ModelSwitchOutcome {
        val key = "${durableIdFor(target) ?: target}\n$model\n$provider"
        val payload = buildJsonObject {
            put("model", model)
            if (provider.isNotEmpty()) put("provider", provider)
            if (confirmed) modelConfirmTokens[key]?.let { put("confirm", it) }
        }
        val obj = authorityMutation(target, "model", payload, fencesGeneration = true) as? JsonObject ?: JsonObject(emptyMap())
        val outcome = parseModelSwitchOutcome(obj, model, fromConfigSet = false)
        if (outcome.confirmRequired) stringOf(obj["confirm"])?.trim()?.takeIf { it.isNotEmpty() }?.let { modelConfirmTokens[key] = it }
        else modelConfirmTokens.remove(key)
        return outcome
    }

    private fun parseModelSwitchOutcome(result: JsonElement, requestedModel: String, fromConfigSet: Boolean): ModelSwitchOutcome {
        val obj = result as? JsonObject ?: JsonObject(emptyMap())
        val cfgModel = if (fromConfigSet) stringOf(obj["value"])?.substringBefore(" --")?.trim()?.takeIf { it.isNotEmpty() } else null
        return ModelSwitchOutcome(
            model = cfgModel ?: stringOf(obj["model"]) ?: stringOf(obj["target_model"]) ?: requestedModel,
            confirmRequired = (obj["confirm_required"] as? JsonPrimitive)?.booleanOrNull == true,
            confirmMessage = (stringOf(obj["confirm_message"]) ?: stringOf(obj["warning"]))?.trim().orEmpty(),
            deferred = (obj["deferred"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    /** Sets reasoning effort for one chat (`config.set {key:"reasoning", session_id, value}`). */
    suspend fun setSessionReasoning(sessionId: String, effort: String) {
        socket.call(METHOD_CONFIG_SET, buildJsonObject { put("key", "reasoning"); put("session_id", liveIdFor(sessionId)); put("value", effort.trim()) })
    }

    /**
     * `message.react {session_id, author, emoji | null, row_id | newest_role}`.
     * A null [emoji] retracts the user's reaction.
     */
    suspend fun react(id: String, target: ReactionTarget, emoji: String?): ReactionResult {
        val params = buildJsonObject {
            put("session_id", liveIdFor(id))
            put("author", "user")
            if (emoji == null) put("emoji", JsonNull) else put("emoji", emoji)
            when (target) {
                is ReactionTarget.Row -> put("row_id", target.rowId)
                is ReactionTarget.Newest -> put("newest_role", target.role)
            }
        }
        val result = socket.call(METHOD_MESSAGE_REACT, params)
        return Parse.reactionResult(result) ?: throw IllegalStateException("message.react returned no row")
    }

    /** `commands.catalog {session_id?}` -> commands + Hermes' subcommand words. */
    suspend fun slashCatalog(id: String?): SlashCatalog {
        val params = buildJsonObject {
            if (!id.isNullOrBlank()) put("session_id", liveIdFor(id))
        }
        return Parse.slashCatalog(socket.call(METHOD_COMMANDS_CATALOG, params))
    }

    /** `slash.exec {session_id, command}` with RPC-only fallback to `command.dispatch` (iOS `executeGatewaySlash`). */
    suspend fun slashExec(id: String, command: String): SlashExecResult {
        val live = liveIdFor(id)
        val cleaned = command.trim().trimStart('/').trim()
        val result = try {
            socket.call(METHOD_SLASH_EXEC, buildJsonObject {
                put("session_id", live)
                put("command", cleaned)
            })
        } catch (rejection: RpcError) {
            val parsed = Parse.parseSlashCommand("/$cleaned") ?: throw rejection
            try {
                socket.call(METHOD_COMMAND_DISPATCH, buildJsonObject {
                    put("session_id", live)
                    put("name", parsed.name)
                    put("arg", parsed.argument)
                })
            } catch (e: Throwable) {
                val unknown = (e as? RpcError)?.message?.startsWith("not a quick/plugin") == true
                val useDispatch = e is CancellationException ||
                    if (parsed.name in Parse.slashCommandsWithoutConduitRoute) !unknown
                    else rejection.message.contains(METHOD_COMMAND_DISPATCH)
                throw if (useDispatch) e else rejection
            }
        }
        return Parse.slashExecResult(result)
    }

    /** `session.control.read {session_id (LIVE)}`: the chat's goal, loop and heartbeat. */
    suspend fun sessionControl(id: String): SessionControlSnapshot? = SessionControlSnapshot.from(
        socket.call(METHOD_SESSION_CONTROL_READ, buildJsonObject { put("session_id", liveIdFor(id)) }),
    )

    /** `session.control {session_id (LIVE), action[, args: {index}]}`; [index] is a criterion's place, from 1. */
    suspend fun runSessionControl(id: String, action: SessionControlAction, index: Int? = null): SessionControlAnswer =
        SessionControlAnswer.from(
            socket.call(
                METHOD_SESSION_CONTROL,
                buildJsonObject {
                    put("session_id", liveIdFor(id))
                    put("action", action.wire)
                    if (index != null) putJsonObject("args") { put("index", index) }
                },
            ),
        )

    /**
     * `session.interrupt {session_id (LIVE)[, execution_generation]}`: like
     * [redirect], a canonical gateway fences the interrupt on the running
     * turn's generation (`CanonicalInterruptParams`,
     * `canonical_sessions.py:316`), so a known generation rides along and a
     * `stale_generation` refusal refreshes once and retries once; with no
     * generation known the old shape goes out as before (#136).
     */
    suspend fun interrupt(id: String) {
        val live = liveIdFor(id)
        fun params(generation: Long?) = buildJsonObject {
            put("session_id", live)
            generation?.let { put("execution_generation", it) }
        }
        val result = try {
            socket.call(METHOD_SESSION_INTERRUPT, params(knownGeneration(id, live)))
        } catch (error: RpcError) {
            if (!SessionAuthority.isStaleGeneration(error)) throw error
            val fresh = refreshGeneration(id, error) ?: throw error
            socket.call(METHOD_SESSION_INTERRUPT, params(fresh))
        }
        sessionGenerations.noteFromResult(result, live, id)
    }

    /**
     * `session.undo {session_id (LIVE), intent: "retry"}`: Hermes rewinds the
     * last user turn so the same words can be sent again.
     */
    suspend fun retry(id: String) {
        socket.call(
            METHOD_SESSION_UNDO,
            buildJsonObject {
                put("session_id", liveIdFor(id))
                put("intent", "retry")
            },
        )
    }

    /**
     * `session.branch {session_id (LIVE), count?, name?, idempotency_key?}`:
     * a copy of this chat's first [throughCount] user/assistant messages (the
     * whole chat when null). Returns the new chat's STORED id.
     */
    suspend fun branchSession(id: String, throughCount: Int?, idempotencyKey: String?): String {
        val params = buildJsonObject {
            put("session_id", liveIdFor(id))
            if (throughCount != null) put("count", throughCount)
            if (!idempotencyKey.isNullOrBlank()) put("idempotency_key", idempotencyKey)
        }
        val result = socket.call(METHOD_SESSION_BRANCH, params)
        val obj = result as? JsonObject ?: JsonObject(emptyMap())
        val live = stringOf(obj["session_id"])
        val stored = stringOf(obj["stored_session_id"]) ?: live
            ?: throw IllegalStateException("session.branch returned no session")
        if (live != null) registerChat(ChatIds(live = live, stored = stored))
        sessionGenerations.noteFromResult(result, live, stored)
        return stored
    }

    /**
     * Answers an approval. A card that arrived as a live `approval` server
     * request answers with that request's own result frame — the contract's
     * `ApprovalResult {choice}` (`tui_gateway/contracts/server_requests.py:234`)
     * — which settles the request it belongs to. A card restored from a
     * resume's `pending_approval` has no open request to answer, so it goes
     * through the queue: `approval.respond {session_id (LIVE), request_id,
     * choice}` (iOS `HermesClient.swift:4593`, Desktop `answerApproval`).
     *
     * The frame is written at most once. When the socket refuses it (nothing
     * was sent) the queue call answers instead, so a failed send can be
     * retried; a frame that went out is never followed by a second answer.
     *
     * A session authority's prompt (one carrying its [Approval.executionGeneration])
     * answers in the authority's own shape instead, exactly
     * `approval.respond {session_id, execution_generation, prompt_id, choice}`
     * (`gateway/session_controls.py:1142-1146`, iOS `respondToApprovalOutcome`,
     * `HermesClient.swift:4707-4780`); its `profile` is the socket's to add for
     * a chat opened under another (`RpcSocket.scopedParams`).
     */
    suspend fun answerApproval(a: Approval, choice: String): ApprovalRespondOutcome {
        val generation = a.executionGeneration
        if (generation != null) {
            return authorityRespond(
                METHOD_APPROVAL_RESPOND,
                buildJsonObject {
                    put("session_id", liveIdFor(a.sessionId))
                    put("execution_generation", generation)
                    put("prompt_id", a.requestId)
                    put("choice", choice)
                },
            )
        }
        val serverRequestId = a.serverRequestId
        if (serverRequestId != null) {
            val written = socket.respondToServerRequest(
                serverRequestId,
                buildJsonObject { put("choice", choice) },
            )
            if (written) return ApprovalRespondOutcome.Accepted
        }
        socket.call(
            METHOD_APPROVAL_RESPOND,
            buildJsonObject {
                put("session_id", liveIdFor(a.sessionId))
                // A legacy card names no request; the queue answers its oldest.
                a.requestId.takeIf { it.isNotBlank() }?.let { put("request_id", it) }
                put("choice", choice)
            },
        )
        return ApprovalRespondOutcome.Accepted
    }

    /**
     * One authority `approval.respond` / `clarify.respond`: `resolved` is
     * taken; `already_resolved` another surface's answer; `stale_generation`
     * (the turn that asked ended) and any other word mean nothing waits any
     * more (`session_pending_controls.py:76-113`, iOS `HermesClient.swift:4749-4780`).
     * No retry with a fresher generation: an ended turn's prompt can't be
     * revived. Any other refusal propagates.
     */
    private suspend fun authorityRespond(method: String, params: JsonObject): ApprovalRespondOutcome {
        val result = try {
            socket.call(method, params)
        } catch (e: RpcError) {
            if (SessionAuthority.isStaleGeneration(e)) return ApprovalRespondOutcome.Ended
            throw e
        }
        return when ((result as? JsonObject)?.get("status")?.let { (it as? JsonPrimitive)?.contentOrNull }?.lowercase()) {
            "resolved" -> ApprovalRespondOutcome.Accepted
            "already_resolved" -> ApprovalRespondOutcome.AnsweredElsewhere
            else -> ApprovalRespondOutcome.Ended
        }
    }

    // ------------------------------------------------------------------
    // clarify (plan 2, task 2.4)
    // ------------------------------------------------------------------

    /**
     * Answers one question of a clarification the gateway asked over its
     * `clarify` server request. A gateway-minted qid goes through
     * `clarify.lock {request_id, question_id, answer}` (blank = skipped on a
     * form); a legacy scalar question with no qid is answered with the
     * request's response frame, `{answer}` under the request's id.
     *
     * The backend source (`~/.hermes/hermes-agent/tui_gateway`) has no
     * `clarify.respond` method: batch questions settle through
     * `clarify.lock` (`methods_prompt.py:1311`, `server_requests.py:349`),
     * a single one through its response frame (`rpc_dispatch.py:62`), so
     * that is what the app sends.
     *
     * A session authority's prompt (an [executionGeneration] given) is one
     * question, answered with exactly `clarify.respond {session_id,
     * execution_generation, prompt_id, answer}` (`gateway/session_controls.py:1148-1152`,
     * iOS `HermesClient.swift:4520-4566`); a blank answer is its skip.
     */
    suspend fun answerClarify(
        requestId: String,
        questionId: String?,
        answer: String,
        sessionId: String? = null,
        executionGeneration: Long? = null,
    ): ClarifyOutcome {
        if (executionGeneration != null && !sessionId.isNullOrBlank()) {
            val outcome = authorityRespond(
                METHOD_CLARIFY_RESPOND,
                buildJsonObject {
                    put("session_id", liveIdFor(sessionId))
                    put("execution_generation", executionGeneration)
                    put("prompt_id", requestId)
                    put("answer", answer)
                },
            )
            return when (outcome) {
                // One question per prompt: taken means none remain.
                ApprovalRespondOutcome.Accepted -> ClarifyOutcome.Accepted(remaining = emptyList())
                ApprovalRespondOutcome.AnsweredElsewhere -> ClarifyOutcome.AnsweredElsewhere
                ApprovalRespondOutcome.Ended -> ClarifyOutcome.Ended
            }
        }
        if (questionId == null) {
            val written = socket.respondToServerRequest(
                requestId,
                buildJsonObject { put("answer", answer) },
            )
            if (!written) throw RpcSocketClosedException("socket is not open")
            return ClarifyOutcome.Accepted(remaining = null)
        }
        val result = socket.call(
            METHOD_CLARIFY_LOCK,
            buildJsonObject {
                put("request_id", requestId)
                put("question_id", questionId)
                put("answer", answer)
            },
        )
        val obj = result as? JsonObject
        val status = (obj?.get("status") as? JsonPrimitive)?.contentOrNull?.lowercase()
        if (status == "expired") return ClarifyOutcome.Expired
        // Presence matters: `remaining` omitted and `remaining: []` are different states.
        val remaining = (obj?.get("remaining") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        return ClarifyOutcome.Accepted(remaining = remaining)
    }

    /**
     * A server→client request -> the chat's event feed; false (→ -32601) for
     * anything malformed, so a request no card can show is declined instead of
     * half-presented or answered.
     *
     * `approval` becomes the existing approval card, keyed by the approval
     * queue's own `request_id`; the request's own id rides along so the answer
     * can be written as its result frame (iOS `HermesClient.swift:2321`).
     */
    private fun onServerRequest(id: String, method: String, params: JsonObject): Boolean =
        when (method) {
            CLARIFY_METHOD -> {
                val activity = Parse.clarify(params, id) ?: return false
                val sessionId = (params["session_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                serverEvents.tryEmit(StreamEvent.ClarifyRequest(sessionId = sessionId, activity = activity))
            }
            APPROVAL_METHOD -> {
                val sessionId = (params["session_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val approval = Parse.approval(params, sessionId, serverRequestId = id) ?: return false
                serverEvents.tryEmit(
                    StreamEvent.ApprovalRequest(sessionId = approval.sessionId, approval = approval),
                )
            }
            DISPLAY_INSTALL_SUDO_METHOD -> {
                recordDisplaySudo(id, params)
                true
            }
            else -> {
                val activity = InputPromptActivity.fromServerRequest(id, method, params) ?: return false
                serverEvents.tryEmit(StreamEvent.InputPromptRequest(activity.sessionId, activity))
            }
        }

    /** Answers a `display.install.sudo` server request; an empty password cancels the install. */
    fun respondToDisplaySudo(requestId: String, password: String): Boolean {
        val written = socket.respondToServerRequest(requestId, buildJsonObject { put("value", password) })
        if (written) pendingDisplaySudo.remove(requestId)
        return written
    }

    private fun recordDisplaySudo(id: String, params: JsonObject?) {
        val profileKey = (params?.get("profile_key") as? JsonPrimitive)?.contentOrNull.orEmpty()
        pendingDisplaySudo[id] = profileKey
        displayEvents.tryEmit(BotScreenEvent.SudoRequested(id, profileKey))
    }

    private fun replayOpenDisplaySudoRequests(openRequests: JsonElement?) {
        val rows = openRequests as? JsonArray ?: return
        for (item in rows) {
            val row = item as? JsonObject ?: continue
            if ((row["method"] as? JsonPrimitive)?.contentOrNull != DISPLAY_INSTALL_SUDO_METHOD) continue
            val id = (row["id"] as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
            if (id.isNotEmpty() && !pendingDisplaySudo.containsKey(id)) {
                recordDisplaySudo(id, row["params"] as? JsonObject)
            }
        }
    }

    /** Answers a `sudo` / `secret` / `vault.*` server request with `{value}` (`""` = skip). Never logs [value]. */
    fun respondToInputPrompt(requestId: String, value: String) {
        if (!socket.respondToServerRequest(requestId, buildJsonObject { put("value", value) })) {
            throw RpcSocketClosedException("socket is not open")
        }
    }

    /** Sends a connect card's answer; the next `connection.update` shows what Hermes made of it. Never logs typed keys. */
    suspend fun answerConnection(opId: String, sessionId: String, answer: ConnectionAnswer) {
        fun respond(result: JsonObjectBuilder.() -> Unit) = "connection.respond" to buildJsonObject {
            put("op_id", opId)
            putJsonObject("result", result)
        }
        fun row(name: String, status: String, env: Map<String, String> = emptyMap()) = respond {
            putJsonArray("targets") {
                addJsonObject {
                    put("name", name)
                    put("status", status)
                    if (env.isNotEmpty()) putJsonObject("env") { env.forEach { (key, value) -> put(key, value) } }
                }
            }
        }
        val (method, params) = when (answer) {
            is ConnectionAnswer.Approve -> row(answer.name, "approved", answer.env.filterValues { it.isNotBlank() })
            is ConnectionAnswer.Skip -> row(answer.name, "skipped")
            ConnectionAnswer.Continue -> respond { put("settled_by", "continue") }
            is ConnectionAnswer.NewPage -> "connectors.connect" to buildJsonObject {
                putJsonArray("connectors") { add(answer.name) }
                put("reconnect", true)
            }
            ConnectionAnswer.PageClosed -> "connectors.operation.wake" to buildJsonObject { put("op_id", opId) }
        }
        val owner = buildJsonObject {
            put("type", "session")
            put("session_id", liveIdFor(sessionId))
        }
        socket.call(method, JsonObject(params + ("owner" to owner)), timeoutMs = CONNECTION_ANSWER_TIMEOUT_MS)
    }

    /** `client.capabilities {server_requests: true}`, once per connection (iOS `HermesClient.swift:2288`). */
    private suspend fun advertiseServerRequests() {
        if (advertisedServerRequests) return
        advertisedServerRequests = true
        try {
            socket.call(
                METHOD_CLIENT_CAPABILITIES,
                buildJsonObject { put("server_requests", true) },
                scoped = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // A gateway older than server requests answers -32601: ask again
            // on the next connection.
            advertisedServerRequests = false
        }
    }

    // ------------------------------------------------------------------
    // chat management (plan 2, task 2.2)
    // ------------------------------------------------------------------

    /**
     * `session.title {session_id, title}` -> the title Hermes kept. The
     * dashboard path for a rename (`docs/protocol/plan2.md` §6, iOS
     * `Conduit/Services/HermesClient.swift:3682`); its PATCH of a title is
     * refused here (`http_rename.json`). A host served by the session
     * authority has no `session.title` — the rename is a `session.mutate`
     * there (iOS `setSessionTitle`, HermesClient.swift:3822).
     */
    suspend fun renameSession(
        sessionId: String,
        title: String,
        profile: String? = null,
        expectedGeneration: Int? = null,
    ): String = try {
        setSessionTitle(sessionId, title, profile, expectedGeneration)
    } finally {
        noteChanged(sessionId, profile)
    }

    /**
     * The title write both shapes share (iOS `setSessionTitle`): the
     * dashboard's `session.title`, unless this socket speaks the session
     * authority or that verb was refused as unknown / shape-refused, in
     * which case the authority's `session.mutate` rename. [profile] is the
     * owning profile when it isn't the socket's (a Bot Chat's eager title);
     * omitted, the socket's own profile scoping applies as before.
     */
    private suspend fun setSessionTitle(
        sessionId: String,
        title: String,
        profile: String? = null,
        expectedGeneration: Int? = null,
    ): String {
        if (!speaksSessionAuthority) {
            try {
                val result = socket.call(
                    METHOD_SESSION_TITLE,
                    buildJsonObject {
                        put("session_id", sessionId)
                        put("title", title)
                        val named = profile?.trim()
                        if (!named.isNullOrEmpty()) put("profile", named)
                    },
                    expectedGeneration = expectedGeneration,
                )
                return Parse.keptTitle(result) ?: title
            } catch (e: RpcError) {
                if (!SessionAuthority.renameViaAuthority(e, speaksSessionAuthority)) throw e
                // The authority has no `session.title`: fall through to the mutation.
            }
        }
        val result = authorityMutateRename(sessionId, title, profile, expectedGeneration)
        return Parse.keptTitle(result) ?: title
    }

    /**
     * The authority's rename (iOS `authorityMutation` with operation
     * `rename`, HermesClient.swift:2904,3841): `session.mutate
     * {session_id, request_id, operation: "rename", payload: {title},
     * expected_revision, profile?}`, fenced by the tracked revision (`0` when
     * none was noted). A `revision_conflict` / `stale_generation` refusal
     * carrying the current revision goes again once with it, under a fresh
     * `request_id`; a successful answer's revision is noted for the next
     * rename. A rename fences no generation (iOS sends none for `rename`),
     * so a generation-only refusal retries on revision alone.
     */
    private suspend fun authorityMutateRename(
        sessionId: String,
        title: String,
        profile: String?,
        expectedGeneration: Int? = null,
    ): JsonElement =
        authorityMutation(
            sessionId,
            "rename",
            buildJsonObject { put("title", title) },
            profile = profile,
            expectedGeneration = expectedGeneration,
        )

    /**
     * A `session.mutate` on the authority (iOS `authorityMutation`,
     * HermesClient.swift:2954): fenced by the session's revision, and by its
     * turn generation for what changes the conversation ([fencesGeneration]:
     * compress), which Hermes refuses without one. A `revision_conflict` /
     * `stale_generation` refusal carrying the current fences goes again once
     * with them, under a fresh `request_id`.
     */
    private suspend fun authorityMutation(
        sessionId: String,
        operation: String,
        payload: JsonObject,
        fencesGeneration: Boolean = false,
        profile: String? = null,
        timeoutMs: Long? = null,
        via: RpcSocket = socket,
        expectedGeneration: Int? = null,
    ): JsonElement {
        fun params(): JsonObject = buildJsonObject {
            put("session_id", sessionId)
            put("request_id", java.util.UUID.randomUUID().toString().lowercase())
            put("operation", operation)
            put("payload", payload)
            put("expected_revision", sessionRevisions.expected(sessionId))
            if (fencesGeneration) put("expected_generation", knownGeneration(sessionId, sessionId) ?: 0L)
            val named = profile?.trim()
            if (!named.isNullOrEmpty()) put("profile", named)
        }
        suspend fun send(): JsonElement =
            if (timeoutMs != null) via.call(METHOD_SESSION_MUTATE, params(), timeoutMs = timeoutMs, expectedGeneration = expectedGeneration)
            else via.call(METHOD_SESSION_MUTATE, params(), expectedGeneration = expectedGeneration)
        val result = try {
            send()
        } catch (e: RpcError) {
            if (!SessionAuthority.isRevisionRetry(e)) throw e
            SessionAuthority.errorRevision(e)?.let { sessionRevisions.note(sessionId, it) }
            if (fencesGeneration) SessionAuthority.errorExecutionGeneration(e)?.let { noteGeneration(sessionId, it) }
            send()
        }
        sessionRevisions.noteFromResult(result, sessionId)
        if (fencesGeneration) noteGeneration(sessionId, SessionAuthority.executionGenerationOf(result))
        return result
    }

    /**
     * `PATCH /api/sessions/{id} {pinned}` (iOS `sendSessionMutation` +
     * `["pinned": pinned]`, `Conduit/Services/AppState+PinSync.swift:298`;
     * fixture `http_pin.json`).
     */
    suspend fun setPinned(sessionId: String, pinned: Boolean, profile: String) {
        mutateSession(
            sessionId = sessionId,
            profile = profile,
            change = buildJsonObject { put("pinned", pinned) },
        )
    }

    /**
     * `PATCH /api/sessions/{id} {archived}` (iOS
     * `Conduit/Services/AppState+OneChatTwoDevices.swift:853`; fixtures
     * `http_archive.json`, `http_restore.json`).
     */
    suspend fun setArchived(sessionId: String, archived: Boolean, profile: String) {
        mutateSession(
            sessionId = sessionId,
            profile = profile,
            change = buildJsonObject { put("archived", archived) },
        )
        noteRemoved(sessionId, profile, removed = archived)
    }

    /**
     * `PATCH /api/sessions/{id} {unread}`: Hermes' shared read watermark
     * (`docs/protocol/plan2.md` §12; iOS `writeSessionUnreadFlag`,
     * `Conduit/Services/AppState+ChatList.swift:1371-1391`). Opening a chat
     * clears the flag, so Desktop and other phones see it read too.
     */
    suspend fun setUnread(sessionId: String, unread: Boolean, profile: String) {
        mutateSession(
            sessionId = sessionId,
            profile = profile,
            change = buildJsonObject { put("unread", unread) },
        )
    }

    /** `DELETE /api/sessions/{id}` with the mutation identity in its query (fixture `http_delete.json`). */
    suspend fun deleteSession(sessionId: String, profile: String) {
        mutateSession(sessionId = sessionId, profile = profile, change = null)
        noteRemoved(sessionId, profile)
    }

    /**
     * The Done plugin's marks for one profile: `{ done: [{ ids, at, by }] }`.
     * iOS `ChatDoneMarks.readPath` (`Conduit/Models/ChatDoneMarks.swift:56`,
     * `/api/plugins/conduit_push/chats/done`).
     */
    suspend fun doneIds(profile: String): Set<String> {
        val http = restClient()
        val answer = http.json("GET", DONE_PATH, profileQuery(profile))
        return Parse.doneMarks(answer) ?: emptySet()
    }

    /**
     * Marks [sessionIds] done (or open again) through the plugin, returning
     * the marks it answers with (null when its answer isn't one).
     */
    suspend fun setDone(sessionIds: List<String>, done: Boolean, profile: String): Set<String>? {
        if (sessionIds.isEmpty()) return null
        val http = restClient()
        val body = buildJsonObject {
            put("ids", JsonArray(sessionIds.map { JsonPrimitive(it) }))
            put("done", done)
        }
        val answer = http.json("POST", DONE_PATH, profileQuery(profile), body)
        return Parse.doneMarks(answer)
    }

    // ------------------------------------------------------------------
    // the capability report (present/exchange)
    // ------------------------------------------------------------------

    /**
     * Tells Hermes what this app draws, so the profile's agent is offered
     * `conduit_show` in a chat: `POST
     * /api/plugins/conduit_push/present/exchange?profile=…` with this
     * device's id, model and version, the answers it owes (none: this app
     * shows no confirm prompts, so `results` is always empty) and
     * [PRESENTED_FEATURES] — iOS `PresentedScreensSync.syncOnce`
     * (`PresentedScreens.swift:697-710`), whose route reads the same fields
     * (`dashboard/api/notifications.py:480`, `present_store.py:205-236`).
     * What the host answers (prompts still waiting, cards) is not kept.
     *
     * A host without the plugin, or without this profile's relay pairing
     * (`dashboard/api/notifications.py:466-468`), is silent.
     */
    suspend fun reportPresentedCapabilities() {
        // The host refuses an id it can't take: saying nothing is better than
        // a report it must turn down (`present_store.py:162`).
        if (installationId.isBlank()) return
        val c = credentials ?: store.load() ?: return
        val body = buildJsonObject {
            put("installation_id", installationId)
            put("device", deviceName)
            put("app_version", appVersion)
            put("results", JsonArray(emptyList()))
            put("features", JsonArray(PRESENTED_FEATURES.map { JsonPrimitive(it) }))
        }
        try {
            restClient().json("POST", PRESENTED_EXCHANGE_PATH, profileQuery(c.profile), body)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // A host without the plugin (404), without the pairing (409) or
            // in any other trouble: silently ignored, as iOS returns.
        }
    }

    /**
     * Reads `GET /api/plugins/conduit_push/capabilities` and publishes the result to
     * [pluginCapabilities] (iOS `NotifierPluginStatus`, `AppState+NotifierPlugin.swift`).
     *
     * Drops the result if the user signed out or switched dashboards while the request was in flight.
     */
    suspend fun refreshPluginCapabilities(): NotifierPluginCapabilities {
        val (c, expectedGen) = synchronized(lifecycleLock) {
            if (manualClose) return _pluginCapabilities.value
            (credentials ?: store.load()) to lifecycleGen
        }
        val expectedDashboard = c?.baseUrl?.trim()?.trimEnd('/')?.lowercase() ?: return _pluginCapabilities.value
        val next = try {
            val response = restClient().json("GET", NotifierPluginCapabilities.PATH)
            NotifierPluginCapabilities.parse(response)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val errorState = NotifierPluginCapabilities.stateFromError(t)
            if (errorState == NotifierPluginCapabilities.State.PredatesCapabilities) {
                NotifierPluginCapabilities(state = errorState)
            } else {
                return _pluginCapabilities.value
            }
        }
        val accepted = synchronized(lifecycleLock) {
            val currentDashboard = (credentials ?: store.load())?.baseUrl?.trim()?.trimEnd('/')?.lowercase()
            if (manualClose || lifecycleGen != expectedGen || currentDashboard != expectedDashboard) {
                false
            } else {
                if (_pluginCapabilities.value != next) _pluginCapabilities.value = next
                true
            }
        }
        if (!accepted) return _pluginCapabilities.value
        onPluginCapabilitiesLoaded?.invoke(next)
        return next
    }

    /**
     * A JSON request to a route over this sign-in's dashboard client: the
     * push pairing and encryption-key routes (iOS `dashboardRequest`, which
     * `PushNotificationService` passes every call through), and the
     * profile-scoped session listing [sessions] reads. [profile] selects the
     * profile the request acts for; [query] adds parameters beside the profile
     * parameter. When [useConduitProfileParam] is true, sends `?conduit_profile=`
     * instead of `?profile=` (omitting the parameter for `"default"`).
     */
    suspend fun dashboardPluginRequest(
        method: String,
        path: String,
        profile: String,
        query: List<Pair<String, String>> = emptyList(),
        body: JsonObject? = null,
        useConduitProfileParam: Boolean = usesConduitProfileParam &&
            path.startsWith(NotifierPluginCapabilities.CONDUIT_PUSH_PREFIX) &&
            path != "${NotifierPluginCapabilities.CONDUIT_PUSH_PREFIX}waiting",
        callTimeoutMs: Long? = null,
    ): JsonObject = restClient().json(
        method,
        path,
        BotWorkApi.profileQuery(profile, useConduitProfileParam) + query,
        body,
        callTimeoutMs = callTimeoutMs,
    )

    /** [dashboardPluginRequest] on the dashboard signed in to now, even if the call is made after switching to another. */
    fun currentDashboardRequest(): app.conduit.android.push.DashboardRequest {
        val http = restClient()
        val conduitProfile = usesConduitProfileParam
        return app.conduit.android.push.DashboardRequest { method, path, profile, query, body ->
            http.json(
                method, path, BotWorkApi.profileQuery(profile, conduitProfile) + query, body,
                callTimeoutMs = PagesApi.STORE_TIMEOUT_MS,
            )
        }
    }

    /**
     * Pins a plugin request handle to the active dashboard client; aborts if the sign-in changes, or
     * the profile when [expectedProfile] names one.
     */
    fun pinnedPluginClient(
        expectedBaseUrl: String,
        expectedProfile: String?,
        callTimeoutMs: Long? = null,
        useConduitProfileParam: Boolean = false,
    ): app.conduit.android.push.DashboardRequest? {
        val scope = normalizeDashboardScope(expectedBaseUrl)
        fun matches(c: Credentials) =
            normalizeDashboardScope(c.baseUrl) == scope && (expectedProfile == null || c.profile == expectedProfile)
        val (gen, pinnedHttp) = synchronized(lifecycleLock) {
            val c = credentials ?: store.load() ?: return null
            if (!matches(c)) return null
            lifecycleGen to restClient()
        }
        return app.conduit.android.push.DashboardRequest { method, path, profile, query, body ->
            val ok = synchronized(lifecycleLock) {
                val c = credentials ?: store.load()
                lifecycleGen == gen && c != null && matches(c)
            }
            if (!ok) throw BoundDestinationChangedException()
            pinnedHttp.json(method, path, BotWorkApi.profileQuery(profile, useConduitProfileParam) + query, body, callTimeoutMs = callTimeoutMs)
        }
    }

    /**
     * [BotWorkTransport] backed by this connection's active dashboard REST client, honoring
     * `?conduit_profile=` when `dashboard-profiles` is reported and omitting it for `"default"`.
     */
    fun botWorkTransport(): BotWorkTransport =
        BotWorkTransport { method, path, profile, query, body, useConduitProfileParam ->
            dashboardPluginRequest(
                method = method,
                path = path,
                profile = profile,
                query = query,
                body = body,
                useConduitProfileParam = useConduitProfileParam,
            )
        }

    /** Workstreams & Work Settings API over this connection, reacting to [usesConduitProfileParam]. */
    fun botWorkApi(): BotWorkApi = BotWorkApi(
        transport = botWorkTransport(),
        usesConduitProfileParam = { _pluginCapabilities.value.usesConduitProfileParam },
    )

    /** Waiting-list client (`GET /api/plugins/conduit_push/waiting`) returning parsed [NeedsYouItem] rows. */
    fun needsYouApi(): NeedsYouApi = NeedsYouApi(
        request = app.conduit.android.push.DashboardRequest { method, path, profile, query, body ->
            dashboardPluginRequest(method, path, profile, query, body)
        },
        installationId = { installationId.takeIf { it.isNotBlank() } },
    )

    /**
     * Best-effort voice-call job adoption (`POST /api/plugins/conduit_push/workstreams/adopt`),
     * gated on `work-adopt` capability (iOS `AppState.keepVoiceJobInRegistry`).
     */
    suspend fun keepVoiceJobInRegistry(
        profile: String,
        sessionId: String,
        title: String,
        instructions: String,
        fromWatch: Boolean = false,
        callChat: String? = null,
        endedWith: String? = null,
        call: String? = null,
    ): BotWorkItem? {
        val via = voiceJobAdoptVia(
            capabilities = _pluginCapabilities.value,
            sessionId = sessionId,
            fromWatch = fromWatch,
        ) ?: return null
        return try {
            botWorkApi().adoptVoiceJob(
                profile = profile,
                sessionId = sessionId,
                title = title,
                via = via,
                goal = instructions,
                chat = callChat,
                result = endedWith,
                call = call,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Best-effort notification that a voice call left [chat] (`POST /workstreams/call-ended`),
     * gated on `work-call-ended` capability (iOS `AppState.voiceCallLeftChat`).
     */
    suspend fun voiceCallLeftChat(
        profile: String,
        chat: String,
        call: String? = null,
    ): Boolean {
        if (!servesWorkCallEnded || chat.isEmpty()) return false
        return try {
            botWorkApi().callEnded(profile = profile, chat = chat, call = call)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Opens one of Hermes' audio sockets (`/api/audio/transcribe-stream`,
     * `/api/audio/speak-stream`) for [profile]; null when it can't be reached
     * or there is no sign-in (the caller then uses the upload route, as iOS
     * does when a ticket or URL fails).
     */
    suspend fun openAudioSocket(path: String, profile: String, listener: okhttp3.WebSocketListener): okhttp3.WebSocket? =
        openAudioSocket(path, profile, emptyList(), 0L, false, listener)

    suspend fun openAudioSocket(
        path: String,
        profile: String,
        extraQuery: List<Pair<String, String>> = emptyList(),
        pingIntervalMs: Long = 0L,
        requireSecure: Boolean = false,
        listener: okhttp3.WebSocketListener,
    ): okhttp3.WebSocket? = try {
        restClient().openSocket(
            path,
            listOf("profile" to profile) + extraQuery,
            listener,
            pingIntervalMs,
            requireSecure = requireSecure,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    /**
     * A review's round from the plugin (`GET /boards/reviews?id=…&round=…`),
     * as iOS' `RichReviewLoader.readPath` asks (`RichReviewCard.swift:275-281`);
     * nil when Hermes couldn't be asked or the answer isn't a round. The
     * round's own checks are `ReviewCards.round`.
     */
    suspend fun reviewRound(id: String, round: Int?): JsonObject? {
        credentials ?: store.load() ?: return null
        val query = mutableListOf("id" to id)
        round?.let { query += "round" to it.toString() }
        return try {
            restClient().json("GET", ReviewRounds.Path, query)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Posts a card's tap, the marks of a review (`POST /boards/taps`), as iOS'
     * `RichCardActionContext.tapPath` sends it (`RichComposedCard.swift:213-220`);
     * true when the plugin took it.
     */
    suspend fun tapCard(body: JsonObject): Boolean {
        val profile = credentials?.profile ?: store.load()?.profile ?: return false
        return try {
            // iOS' tap path always names the profile, the default one included.
            restClient().json("POST", TAP_PATH, listOf("profile" to profile), body)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * A `::preview` page's host file as a data URL, or why there's none:
     * Hermes answered that it can't give the file ([PreviewRead.Gone]), or it
     * couldn't be asked just now ([PreviewRead.Failed]: no connection, a
     * cancelled or timed-out ask, a gateway in trouble), which a later ask
     * may get past (iOS `gatewayMediaRead`, `AppState+ChatSupport.swift:133-140`).
     */
    suspend fun readPreviewDataUrl(path: String): PreviewRead {
        credentials ?: store.load() ?: return PreviewRead.Failed
        val http = try {
            restClient()
        } catch (t: Throwable) {
            return PreviewRead.Failed
        }
        return try {
            val query = listOf("path" to path) + profileQuery(profileName())
            val answer = http.json(
                "GET",
                PREVIEW_DATA_URL_PATH,
                query,
                maxResponseBytes = DashboardHttp.MAX_RESPONSE_BYTES,
            )
            val dataUrl = (answer["dataUrl"] as? JsonPrimitive)?.contentOrNull
            if (dataUrl != null && HtmlPreviewDocument.isBoundedBase64DataUrl(dataUrl)) {
                PreviewRead.DataUrl(dataUrl)
            } else {
                PreviewRead.Gone
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DashboardResponseTooLargeException) {
            PreviewRead.Gone
        } catch (e: DashboardHttpException) {
            if (isPreviewRefusal(e.status)) PreviewRead.Gone else PreviewRead.Failed
        } catch (t: Throwable) {
            PreviewRead.Failed
        }
    }

    /**
     * `image.attach_bytes {session_id, content_base64, filename}`: stages a
     * picture for this chat's next prompt. The dashboard holds it until the
     * submit consumes it; the returned path names the staged copy. iOS
     * `attachImage` (`HermesClient.swift:5519-5534`).
     *
     * The upload budget scales with the payload, two minutes at the least
     * (`uploadTimeout`, HermesClient.swift:1478-1482).
     */
    suspend fun attachImage(id: String, base64: String, filename: String): String? {
        val result = socket.call(
            METHOD_IMAGE_ATTACH_BYTES,
            buildJsonObject {
                put("session_id", liveIdFor(id))
                put("content_base64", base64)
                put("filename", filename)
            },
            timeoutMs = PictureUpload.uploadTimeoutMs(base64.length),
        )
        return stringOf((result as? JsonObject)?.get("path"))
    }

    /** `image.detach {session_id, path}`: takes back a staged picture. */
    suspend fun detachImage(id: String, path: String) {
        socket.call(
            METHOD_IMAGE_DETACH,
            buildJsonObject {
                put("session_id", liveIdFor(id))
                put("path", path)
            },
        )
    }

    /**
     * `file.attach {session_id, data_url, name}`: stages any non-image file
     * and returns the `@file:` reference the prompt must carry. iOS
     * `attachFile` (`HermesClient.swift:5568-5576`).
     */
    suspend fun attachFile(id: String, dataUrl: String, name: String): String? {
        val result = socket.call(
            METHOD_FILE_ATTACH,
            buildJsonObject {
                put("session_id", liveIdFor(id))
                put("data_url", dataUrl)
                put("name", name)
                put("path", "")
            },
            timeoutMs = PictureUpload.uploadTimeoutMs(dataUrl.length),
        )
        return Parse.fileAttachmentReference(result)
    }

    /**
     * [attachFile] for a file one socket frame can't carry: streamed over HTTP into the
     * attachments folder of the chat's profile, then attached by its path there. Hermes copies
     * it, unless the chat's workspace holds that folder: then the reference names the upload
     * itself (`uploaded: false`), which has to stay.
     */
    suspend fun uploadFile(id: String, file: java.io.File, name: String): String? {
        val http = restClient()
        val profiles = (http.json("GET", PROFILES_PATH)["profiles"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        // A server started for one profile lists only that one, whatever this sign-in calls it.
        val profile = profiles.firstOrNull { stringOf(it["name"]).equals(profileFor(id), ignoreCase = true) } ?: profiles.firstOrNull()
        val home = stringOf(profile?.get("path")) ?: throw DashboardHttpException(404, "")
        val folder = "$home/attachments/conduit-${UUID.randomUUID()}"
        val path = folder + "/" + name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "attachment" }
        var inUse = false
        try {
            http.uploadFile(UPLOAD_PATH, path, file)
            // The socket may have dropped meanwhile, as when the phone changes network.
            withTimeoutOrNull(UPLOAD_RECONNECT_WAIT_MS) { state.first { it == SocketState.Open } }
            val result = socket.call(
                METHOD_FILE_ATTACH,
                buildJsonObject {
                    put("session_id", liveIdFor(id))
                    put("path", path)
                    put("name", name)
                },
                timeoutMs = PictureUpload.uploadTimeoutMs(0),
            ) as? JsonObject
            inUse = (result?.get("uploaded") as? JsonPrimitive)?.booleanOrNull != true
            return Parse.fileAttachmentReference(result)
        } finally {
            if (!inUse) withContext(NonCancellable) { deleteUpload(http, folder) }
        }
    }

    private suspend fun deleteUpload(http: DashboardHttp, folder: String) {
        val body = buildJsonObject {
            put("path", folder)
            put("recursive", true)
        }
        try {
            http.json("DELETE", FILES_PATH, body = body, callTimeoutMs = 10_000)
        } catch (_: IOException) {
            // Only a spare copy stays behind.
        }
    }

    // --- pictures in replies (plan 2, task 2.3) ---

    /**
     * An OkHttp client that signs requests to the dashboard's own origin,
     * for a reply's pictures (never anyone else's: a public image host must
     * not see the session cookie). Nil when there is no sign-in yet.
     */
    suspend fun pictureClient(): OkHttpClient? = try {
        restClient().pictureClient()
    } catch (_: Throwable) {
        null
    }

    /**
     * A picture's bytes for the viewer's Share and Save, bounded like every
     * downloaded picture (iOS `BoundedRemoteImage`/`DataURLLimits`). A
     * `data:` URL is decoded within its bounds; a path on the gateway is read
     * through the signed-in dashboard, as iOS reads a gateway picture
     * (`GatewayMediaDataURLResolver.dataURL(for:)`,
     * GatewayMediaDataURLResolver.swift:206-223); a dashboard file is fetched
     * with the sign-in; any other http(s) picture is fetched unsigned.
     */
    suspend fun readPicture(url: String): ByteArray? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        return try {
            when {
                trimmed.startsWith("data:", ignoreCase = true) ->
                    DataURLLimits.decodeBase64DataUrl(trimmed)
                // A picture a stored prompt names by its place on the gateway
                // (`/home/redna/.hermes/images/upload_x.jpg`): the dashboard's
                // file route hands it over as a data URL the way it does a
                // preview page (iOS `gatewayMediaRead`).
                trimmed.startsWith("/") -> when (val read = readPreviewDataUrl(trimmed)) {
                    is PreviewRead.DataUrl -> DataURLLimits.decodeBase64DataUrl(read.dataUrl)
                    else -> null
                }
                trimmed.startsWith("file:", ignoreCase = true) -> {
                    val path = java.net.URI(trimmed).path ?: return null
                    val file = java.io.File(path)
                    if (file.length() > DataURLLimits.MAX_DECODED_BYTES) null else file.readBytes()
                }
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> {
                    val c = credentials ?: store.load() ?: return null
                    if (sameOrigin(trimmed, c.baseUrl)) {
                        restClient().bytes(trimmed, DataURLLimits.MAX_DECODED_BYTES.toLong())
                    } else {
                        withContext(Dispatchers.IO) {
                            http.newCall(okhttp3.Request.Builder().url(trimmed).get().build()).execute().use { response ->
                                if (!response.isSuccessful) return@use null
                                response.body?.byteStream()?.let { boundedBytes(it) }
                            }
                        }
                    }
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Downloads a gateway file at a host [path] into [destination], streaming
     * through `/api/fs/download` — the route past the 16 MB data-URL bound
     * ([readPreviewDataUrl]), for the generated videos a reply names by their
     * place on the dashboard host. Signed like every dashboard request, and
     * bounded by storage rather than memory: 512 MB, as iOS bounds it
     * (`DashboardFileDownloadLimits.maxBytes`). False when Hermes has no such
     * route, refuses the path, or the file outgrows the bound; no partial
     * file is left behind either way.
     * The file is read as [profile] (the chat's own), or the signed-in one.
     */
    suspend fun downloadGatewayFile(
        path: String,
        destination: java.io.File,
        maxBytes: Long = MAX_GATEWAY_FILE_DOWNLOAD_BYTES,
        profile: String? = null,
    ): Boolean {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return false
        val http = try {
            credentials ?: store.load() ?: return false
            restClient()
        } catch (_: Throwable) {
            return false
        }
        return try {
            http.downloadFile(
                DOWNLOAD_PATH,
                listOf("path" to trimmed) + profileQuery(profile ?: profileName()),
                destination,
                maxBytes,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    /** Whether two URLs share a scheme, host and port (the sign-in's own origin). */
    private fun sameOrigin(url: String, base: String): Boolean = try {
        val a = java.net.URI(url)
        val b = java.net.URI(base)
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port
    } catch (_: Throwable) {
        false
    }

    /** At most [limit] bytes read from [input]; nil past the bound. */
    private fun boundedBytes(input: java.io.InputStream, limit: Long = DataURLLimits.MAX_DECODED_BYTES.toLong()): ByteArray? {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            total += read
            if (total > limit) return null
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }

    /**
     * The file's text from [readPreviewDataUrl]'s data URL, or nil. Port of
     * iOS `HTMLPreviewDocuments.read` (`HTMLPreviewBlock.swift:568-598`):
     * a kept page this young is answered locally, and a file that couldn't be
     * read isn't asked again at once.
     */
    suspend fun readPreview(path: String): String? {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return null
        val c = credentials ?: store.load() ?: return null
        val key = c.baseUrl + "|" + c.profile + "|" + trimmed
        return PreviewDocuments.shared.read(key) { readPreviewDataUrl(trimmed) }
    }

    private fun profileName(): String = credentials?.profile ?: store.load()?.profile ?: DEFAULT_PROFILE

    /**
     * A session write with Hermes' mutation identity: a snapshot read, then
     * the write with its `request_id` and expected revision/generation. A
     * write that lost a race (409 `revision_conflict` / `stale_generation` /
     * `mutation_identity_required`) gets one retry with a fresh snapshot,
     * as iOS `sendSessionMutation` (`Conduit/Services/AppState+OneChatTwoDevices.swift:1241`).
     */
    private suspend fun mutateSession(sessionId: String, profile: String, change: JsonObject?) {
        val http = restClient()
        suspend fun attempt() {
            val identity = snapshotIdentity(http, sessionId, profile)
            if (change == null) {
                val query = mutableListOf<Pair<String, String>>()
                if (profile != DEFAULT_PROFILE) query += "profile" to profile
                if (identity != null) {
                    query += "request_id" to identity.requestId
                    query += "expected_revision" to identity.revision.toString()
                    identity.generation?.let { query += "expected_generation" to it.toString() }
                }
                http.json("DELETE", sessionPath(sessionId), query)
            } else {
                val body = buildJsonObject {
                    change.forEach { (key, value) -> put(key, value) }
                    if (identity != null) {
                        put("request_id", identity.requestId)
                        put("expected_revision", identity.revision)
                        identity.generation?.let { put("expected_generation", it) }
                    }
                    if (profile != DEFAULT_PROFILE) put("profile", profile)
                }
                http.json("PATCH", sessionPath(sessionId), emptyList(), body)
            }
        }
        try {
            attempt()
        } catch (e: DashboardHttpException) {
            val retryable = e.status == 409 &&
                MUTATION_CONFLICTS.any { e.detail.contains(it, ignoreCase = true) }
            if (retryable) attempt() else throw e
        } finally {
            noteChanged(sessionId, profile)
        }
    }

    /** The identity a write carries, or null when the host has no snapshot route / no revision. */
    private suspend fun snapshotIdentity(
        http: DashboardHttp,
        sessionId: String,
        profile: String,
    ): MutationIdentity? = try {
        Parse.mutationIdentity(
            http.json("GET", "${sessionPath(sessionId)}/mutation-snapshot", profileQuery(profile)),
        )
    } catch (e: DashboardHttpException) {
        // An older host has no snapshot route; a failed read sends the bare
        // write, which a refusal retries with a fresh one (iOS
        // `sendSessionMutation`).
        null
    }

    @Synchronized
    private fun restClient(): DashboardHttp {
        rest?.let { return it }
        val c = credentials ?: store.load()
            ?: throw IllegalStateException(RECONNECT_NOTICE)
        lateinit var client: DashboardHttp
        var grant = c.mode
        client = DashboardHttp(
            c.baseUrl,
            c.mode,
            http,
            onTokensRotated = { rotated ->
                val from = grant.also { grant = rotated }
                val late = synchronized(lifecycleLock) {
                    // A late refresh must not restore a previous sign-in or profile.
                    if (manualClose || rest !== client) return@synchronized true
                    val current = credentials ?: store.load() ?: return@synchronized false
                    if (current.baseUrl != c.baseUrl || current.mode !is AuthMode.Bearer) return@synchronized false
                    val updated = current.copy(mode = rotated)
                    credentials = updated
                    store.save(updated)
                    false
                }
                // Outside the lock: a kept dashboard's store tells the connection that has taken over.
                if (late) store.saveLate(from, c.copy(mode = rotated))
            },
            onCookiesRotated = { rotated ->
                onCookieSessionRotated(c, rotated, resetClient = false)
            },
        )
        rest = client
        return client
    }

    /** The profile settings API over the current dashboard; one instance per sign-in. */
    @Synchronized
    private fun profileConfigApi(): ProfileConfigApi {
        configApi?.let { return it }
        return ProfileConfigApi(restClient()).also { configApi = it }
    }

    /** The active profile's config values for [keys]; unset keys are left out. */
    suspend fun profileSettings(keys: List<String>): Map<String, ProfileSettingValue> =
        profileConfigApi().readValues(profileName(), keys)

    /** `GET /api/config/schema` for the active profile. */
    suspend fun profileConfigSchema(): ProfileConfigSchema =
        profileConfigApi().schema(profileName())

    /** The choices `memory.provider` / `context.engine` / Personality gain from the dashboard. */
    suspend fun profileConfigOptions(): ProfileConfigOptions =
        profileConfigApi().options(profileName())

    /** Saves one config setting for the active profile; false when it can't be written. */
    suspend fun setProfileSetting(key: String, value: ProfileSettingValue): Boolean =
        profileConfigApi().save(profileName(), key, value)

    /**
     * Settings > Voice's speaking-voice picker over the shared config write
     * queue, for the profile the screen names (the active bot, which need
     * not be the signed-in profile): reads and the Edge-voice write both go
     * through [profileConfigApi], so this save waits its turn with every
     * other config save.
     */
    fun speakingVoiceBackend(): SpeakingVoiceBackend = SpeakingVoiceApi(profileConfigApi())

    /** Settings > Voice's "Listens with" picker over the shared config write queue, for the profile the screen names. */
    fun speechToTextBackend(): SpeechToTextBackend = SpeechToTextApi(profileConfigApi())

    /**
     * The picker's sample player over the signed-in dashboard, synthesizing
     * under whichever profile the caller names (the bot whose voice was
     * just saved), so a preview is always that bot's Hermes voice.
     */
    fun speakingVoicePreviewer(context: Context): VoicePreviewer = app.conduit.android.voice.HermesVoicePreviewer(
        context,
        request = app.conduit.android.push.DashboardRequest { method, path, profile, query, body ->
            dashboardPluginRequest(method, path, profile, query, body)
        },
    )

    /** Settings > Models & providers: the catalog and the saved default model. */
    suspend fun modelDefaults(): ProfileModelDefaults =
        ModelApi(restClient(), profileConfigApi()).load(profileName())

    /** Saves the main model and reasoning effort for the active profile. */
    suspend fun setMainModel(provider: String, model: String, reasoning: String) =
        ModelApi(restClient(), profileConfigApi()).setMain(profileName(), provider, model, reasoning)

    // Settings > Skills & tools.
    suspend fun skills(): List<CapabilitySkill> = CapabilitiesApi(restClient()).skills(profileName())
    suspend fun toolsets(): List<CapabilityToolset> = CapabilitiesApi(restClient()).toolsets(profileName())
    suspend fun setSkillEnabled(name: String, enabled: Boolean) =
        CapabilitiesApi(restClient()).setSkillEnabled(profileName(), name, enabled)
    suspend fun setSkillLocked(name: String, locked: Boolean) =
        CapabilitiesApi(restClient()).setSkillLocked(profileName(), name, locked)
    suspend fun setToolsetEnabled(name: String, enabled: Boolean) =
        CapabilitiesApi(restClient()).setToolsetEnabled(profileName(), name, enabled)

    // Skills & tools: Skill Hub, Connectors, Plugins.
    private fun skillHubApi(): SkillHubApi = SkillHubApi(restClient())
    suspend fun skillHub(): SkillHubSnapshot = skillHubApi().sources(profileName())
    suspend fun searchSkillHub(query: String, source: String?): SkillHubResults = skillHubApi().search(profileName(), query, source)
    suspend fun scanHubSkill(identifier: String): SkillHubScan = skillHubApi().scan(profileName(), identifier)
    suspend fun hubSkillPreview(identifier: String): String = skillHubApi().preview(profileName(), identifier)
    suspend fun installHubSkill(identifier: String) = skillHubApi().install(profileName(), identifier)
    suspend fun removeHubSkill(name: String) = skillHubApi().uninstall(profileName(), name)
    suspend fun updateHubSkills() = skillHubApi().updateAll(profileName())
    suspend fun checkHubSkillUpdates(): List<HubSkillUpdate> = skillHubApi().checkUpdates(profileName())

    private fun connectorsApi(): ConnectorsApi = ConnectorsApi(restClient(), skillHubApi())
    suspend fun connectorServers(): List<ConnectorServer> = connectorsApi().servers(profileName())
    suspend fun connectorCatalog(): List<ConnectorCatalogEntry> = connectorsApi().catalog(profileName())
    suspend fun testConnector(name: String): ConnectorProbe = connectorsApi().test(profileName(), name)
    suspend fun setConnectorEnabled(name: String, enabled: Boolean) = connectorsApi().setEnabled(profileName(), name, enabled)
    suspend fun removeConnector(name: String) = connectorsApi().remove(profileName(), name)
    suspend fun installConnector(entry: ConnectorCatalogEntry, env: Map<String, String>) =
        connectorsApi().install(profileName(), entry, env)

    /**
     * The apps signed in through Nous Portal, for [profile] (the one in use when null). Bound to the dashboard signed in
     * to now: its calls fail while another one is, so a sign-in is never given up on a Hermes that didn't start it.
     */
    fun hostedAppsApi(profile: String? = null): HostedAppsApi? {
        val dashboard = normalizeDashboardScope((credentials ?: store.load())?.baseUrl).ifEmpty { return null }
        val owner = profile?.trim()?.ifEmpty { null } ?: profileName()
        return HostedAppsApi("$dashboard|$owner") { method, params ->
            val generation = openSocketGeneration(dashboard) ?: throw IOException(tr("Connect to Hermes to manage its apps."))
            val named = if (owner == DEFAULT_PROFILE) params else JsonObject(params + ("profile" to JsonPrimitive(owner)))
            socket.call(method, named, timeoutMs = CONNECTION_ANSWER_TIMEOUT_MS, scoped = false, expectedGeneration = generation)
        }
    }

    private fun pluginsApi(): PluginsApi = PluginsApi(restClient())
    fun canManagePlugins(): Boolean = pluginsApi().canManage(profileName())
    suspend fun agentPlugins(): List<AgentPluginRow> = pluginsApi().installed(profileName())
    suspend fun pluginCatalog(): List<PluginCatalogEntry> = pluginsApi().catalog()
    suspend fun setPluginEnabled(plugin: AgentPluginRow, enabled: Boolean): PluginChange =
        pluginsApi().setEnabled(profileName(), plugin, enabled)
    suspend fun updatePlugin(plugin: AgentPluginRow, acceptCapabilities: Boolean): PluginUpdate =
        pluginsApi().update(profileName(), plugin, acceptCapabilities)
    suspend fun removePlugin(plugin: AgentPluginRow) = pluginsApi().remove(profileName(), plugin)
    suspend fun installPlugin(entry: PluginCatalogEntry): PluginChange = pluginsApi().install(profileName(), entry)

    // Models & providers: fallback and helper models.
    private fun modelExtrasApi(): ModelExtrasApi = ModelExtrasApi(restClient(), profileConfigApi())
    suspend fun fallbackModels(): List<ProfileFallbackModel> = modelExtrasApi().fallbacks(profileName())
    suspend fun setFallbackModels(entries: List<ProfileFallbackModel>) = modelExtrasApi().setFallbacks(profileName(), entries)
    suspend fun delegateFallbackModels(): ProfileFallbackChain = modelExtrasApi().delegateFallbacks(profileName())
    suspend fun setDelegateFallbackModels(chain: ProfileFallbackChain) = modelExtrasApi().setDelegateFallbacks(profileName(), chain)
    suspend fun helperModels(): List<HelperModelSlot> = modelExtrasApi().helperModels(profileName())
    suspend fun helperModelsForProfile(profile: String): List<HelperModelSlot> =
        modelExtrasApi().helperModels(profile.trim().ifEmpty { profileName() })
    suspend fun setHelperModel(setting: HelperModelSetting, confirmed: Boolean): HelperModelSaveResult =
        modelExtrasApi().setHelperModel(profileName(), setting, confirmed)
    suspend fun setHelperModelForProfile(
        profile: String,
        setting: HelperModelSetting,
        confirmed: Boolean,
    ): HelperModelSaveResult =
        modelExtrasApi().setHelperModel(profile.trim().ifEmpty { profileName() }, setting, confirmed)

    /** The Kanban plugin over the current dashboard (the Tasks tab). */
    fun kanbanApi(): KanbanApi = KanbanApi(restClient())

    /** The scheduled-job routes over the current dashboard (the Tasks tab's Scheduled page). */
    fun cronApi(): CronApi = CronApi(restClient())

    /** The Pulse routes over the current dashboard (the Pulse screen; one per host, no profile). */
    fun pulseApi(): PulseApi = PulseApi(restClient()) { pluginCapabilities.value }

    /** The Folder screen's reads over the current dashboard (iOS `WorkspaceFilesClient`). */
    fun workspaceApi(): WorkspaceApi = WorkspaceApi(restClient())

    /** The Artifacts screen's reads over the current dashboard (iOS `ArtifactsClient`). */
    fun artifactsApi(): ArtifactsApi = ArtifactsApi(restClient())

    /** The pages Hermes published for [profile], over the current dashboard. */
    fun pagesApi(profile: String): PagesApi {
        val http = restClient()
        fun dashboard() = (credentials ?: store.load())?.baseUrl
        val own = dashboard()
        var conduitProfile = usesConduitProfileParam
        return PagesApi(http) {
            // A page's save can outlast a switch to another dashboard, whose answer isn't this one's.
            if (dashboard() == own) conduitProfile = usesConduitProfileParam
            // "default" is named too: left out, the host reads the profile its dashboard was started with.
            val parameter = if (conduitProfile) BotWorkApi.CONDUIT_PROFILE_PARAM else BotWorkApi.PROFILE_PARAM
            if (profile.isEmpty()) emptyList() else listOf(parameter to profile)
        }
    }

    /** Hosted Group Chat calls, unscoped: rooms are gateway-wide, so no profile is added. */
    fun groupsApi(): GroupsApi = GroupsApi { method, params -> socket.call(method, params, scoped = false) }

    /**
     * [profile]'s credential vault on [dashboard]. Each call goes only onto the socket opened for that
     * dashboard while that profile is in use, so what is typed for one Hermes never reaches another.
     */
    fun credentialVault(dashboard: String, profile: String, kept: KeptVaults?): CredentialVault {
        fun generation(): Int? = synchronized(lifecycleLock) {
            openSocketGeneration(dashboard)?.takeIf { credentials?.profile == profile }
        }
        return CredentialVault(dashboard, profile, kept, isInUse = { generation() != null }) { method, params, timeoutMs ->
            // "default" is named too: left out, Hermes uses the profile its dashboard was started with.
            socket.call(
                method, JsonObject(params + ("profile" to JsonPrimitive(profile))), timeoutMs, scoped = false,
                expectedGeneration = generation() ?: throw RpcSocketClosedException("connection changed"),
            )
        }
    }

    /** The `display.*` calls of a bot's screen, unscoped: each names its profile. */
    fun botScreenApi(): BotScreenApi = BotScreenApi(
        events = botScreenEvents,
        respondToDisplaySudo = ::respondToDisplaySudo,
        pendingDisplaySudo = ::pendingDisplaySudoRequests,
    ) { method, params, timeoutMs ->
        socket.call(method, params, timeoutMs = timeoutMs, scoped = false) as? JsonObject ?: JsonObject(emptyMap())
    }

    /**
     * Dials a screen's RFB stream (`/api/display/ws`) with the single-use ticket `display.observe`
     * minted, signed in like a REST call (iOS `displayStreamRequest`); null when it can't be reached.
     */
    fun botScreenOpener(): BotScreenStreamOpener = BotScreenStreamOpener { path, ticket, listener ->
        val closedOnce = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish(code: Int) { if (closedOnce.compareAndSet(false, true)) listener.onClosed(code) }
        val socket = try {
            restClient().openSocket(
                "/${path.trimStart('/')}",
                listOf("display_ticket" to ticket),
                object : okhttp3.WebSocketListener() {
                    override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) = listener.onOpen()
                    override fun onMessage(webSocket: okhttp3.WebSocket, bytes: okio.ByteString) = listener.onBytes(bytes.toByteArray())
                    override fun onMessage(webSocket: okhttp3.WebSocket, text: String) = listener.onBytes(text.toByteArray())
                    override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                    override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) = finish(code)
                    override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) = finish(1006)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        socket?.let { ws ->
            object : BotScreenStreamSocket {
                override fun send(bytes: ByteArray) { ws.send(okio.ByteString.of(*bytes)) }
                override fun close() { ws.close(1000, null) }
            }
        }
    }

    /** Invoked whenever `session.active_list` succeeds with that profile's live (non-idle) session IDs. */
    @Volatile
    var onActiveSessionsLoaded: ((profile: String, liveSessionIds: Set<String>) -> Unit)? = null

    /**
     * `session.active_list` for [profile]'s registry: the chats running or waiting on the user,
     * read without resuming or switching anything (iOS `activeSessions(inProfile:)`).
     */
    suspend fun activeSessions(profile: String): JsonElement =
        socket.call("session.active_list", buildJsonObject { put("profile", profile) }, timeoutMs = 8_000, scoped = false).also { result ->
            onActiveSessionsLoaded?.invoke(
                profile,
                app.conduit.android.push.LiveTurnProgressReducer.liveSessionIds(BotLiveStatus.rows(result)),
            )
        }

    /**
     * One page of a chat's persisted transcript through the dashboard's
     * history route (`GET /api/sessions/{id}/messages`, iOS
     * `sessionMessagesPath`), read-only: it never resumes or mutates the chat.
     */
    suspend fun sessionMessages(
        sessionId: String,
        profile: String? = null,
        query: List<Pair<String, String>> = emptyList(),
        dashboardScope: String? = null,
    ): JsonObject {
        val encoded = java.net.URLEncoder.encode(sessionId, "UTF-8").replace("+", "%20")
        val params = query.toMutableList()
        val named = profile?.trim()
        if (!named.isNullOrEmpty() && named != DEFAULT_PROFILE) params += "profile" to named
        val http = if (dashboardScope == null) restClient()
        else restClientFor(dashboardScope) ?: throw RpcSocketClosedException("connection changed")
        return http.json("GET", "/api/sessions/$encoded/messages", params)
    }

    /**
     * The REST client for [dashboardScope]'s saved sign-in, or null when another
     * dashboard is active. The client is built for that dashboard's base URL, so
     * a switch after this returns still sends the request to the saved dashboard.
     */
    @Synchronized
    private fun restClientFor(dashboardScope: String): DashboardHttp? {
        val current = credentials ?: store.load() ?: return null
        if (normalizeDashboardScope(current.baseUrl) != normalizeDashboardScope(dashboardScope)) return null
        return restClient()
    }

    /**
     * Bot management over the gateway (`profiles.*`, unscoped) and the dashboard's
     * `DELETE /api/profiles/{name}` (iOS `HermesClient` "Bot management").
     */
    fun botProfilesApi(): BotProfilesApi = BotProfilesApi(
        rpc = { method, params, timeoutMs -> socket.call(method, params, timeoutMs = timeoutMs, scoped = false) },
        deleteProfile = { name ->
            val encoded = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
            restClient().json("DELETE", "/api/profiles/$encoded")
        },
    )

    /** `profiles.get_asset` for a bot's picture; null when it has none. */
    suspend fun botAvatar(name: String): ByteArray? {
        val scope = captureScope()
        return botProfilesApi().avatar(name)?.also { bytes ->
            if (scope != null && isScopeCurrent(scope)) onBotAvatarLoaded?.invoke(name, bytes, scope.second)
        }
    }

    /** Create, edit, duplicate, pin, hide and delete bots; reasoning is written to the bot's own config. */
    fun botManager(): BotManager = BotManager(botProfilesApi()).also { manager ->
        manager.reasoningWriter = { name, level ->
            profileConfigApi().update(name) { cfg ->
                val agent = (cfg["agent"] as? JsonObject) ?: JsonObject(emptyMap())
                val newAgent = JsonObject(agent + ("reasoning_effort" to kotlinx.serialization.json.JsonPrimitive(level)))
                JsonObject(cfg + ("agent" to newAgent))
            }
            true
        }
    }

    private fun sessionPath(sessionId: String): String = "/api/sessions/$sessionId"

    private fun profileQuery(profile: String): List<Pair<String, String>> =
        if (profile == DEFAULT_PROFILE) emptyList() else listOf("profile" to profile)

    /**
     * An HTTP status saying the file itself can't be given, rather than that
     * the gateway is in trouble (408, 429 and 5xx): iOS
     * `GatewayMediaRead.isRefusal` (`GatewayMediaDataURLResolver.swift:37-39`).
     */
    private fun isPreviewRefusal(status: Int): Boolean =
        status in 400..499 && status != 408 && status != 429

    // ------------------------------------------------------------------
    // reconnect (CHANGE C)
    // ------------------------------------------------------------------

    /** [c]'s dashboard auth; a rotated native grant is saved before it is spent again. */
    private fun dashboardAuth(
        c: Credentials,
        onAttemptModeRotated: ((AuthMode) -> Unit)? = null,
    ): DashboardAuth {
        val auth = DashboardAuth(c.baseUrl, http)
        // ...and becomes the credentials the next reconnect starts from.
        var grant = c.mode
        auth.onTokensRotated = { rotated ->
            val from = grant.also { grant = rotated }
            val late = synchronized(lifecycleLock) {
                if (manualClose) return@synchronized true
                val current = credentials
                val base = current?.takeIf { it.baseUrl == c.baseUrl && it.mode is AuthMode.Bearer } ?: c
                val updated = base.copy(mode = rotated)
                credentials = updated
                store.save(updated)
                false
            }
            if (late) store.saveLate(from, c.copy(mode = rotated))
            onAttemptModeRotated?.invoke(rotated)
            rest = null
            configApi = null
        }
        auth.onCookiesRotated = { rotated ->
            onCookieSessionRotated(c, rotated, resetClient = true, onAttemptModeRotated = onAttemptModeRotated)
        }
        return auth
    }

    /**
     * Persist a rotated [AuthMode.CookieSession] while the same dashboard is
     * still on a cookie session (session cookies are dashboard-wide, so this
     * also applies after `switchProfile()`). During `signIn`'s initial connect
     * the rotation is held for `signIn` to save on success, so a failed attempt
     * never replaces the saved dashboard.
     */
    private suspend fun onCookieSessionRotated(
        source: Credentials,
        rotated: AuthMode.CookieSession,
        resetClient: Boolean,
        onAttemptModeRotated: ((AuthMode) -> Unit)? = null,
    ) {
        if (connectingInSignIn.get()) {
            if (pendingSignIn?.baseUrl == source.baseUrl &&
                pendingSignIn?.profile == source.profile &&
                source.mode is AuthMode.CookieSession
            ) {
                pendingSignInRotation = rotated
            }
            return
        }
        val persisted = synchronized(lifecycleLock) {
            val current = credentials ?: return@synchronized false
            // Session cookies belong to the dashboard, not the profile: keep
            // accepting rotations after switchProfile() moved the active profile.
            if (current.baseUrl != source.baseUrl) return@synchronized false
            if (current.mode !is AuthMode.CookieSession) return@synchronized false
            val updated = current.copy(mode = rotated)
            credentials = updated
            store.save(updated)
            true
        }
        if (!persisted) return
        onAttemptModeRotated?.invoke(rotated)
        if (resetClient) {
            rest = null
            configApi = null
        }
    }

    /**
     * Runs [block] on a short-lived socket of its own, opened like the main
     * one (its own ticket, the same profile scoping) and closed when [block]
     * ends. For a request whose handler holds the gateway's per-connection
     * lane for minutes (a compression): the main socket stays free for
     * resumes, lists and sends meanwhile. When no side socket can be opened
     * the main one carries the request, as before.
     */
    private suspend fun <T> onSideSocket(block: suspend (RpcSocket) -> T): T {
        val side = openSideSocket() ?: return block(socket)
        try {
            return block(side)
        } finally {
            side.close()
        }
    }

    private suspend fun openSideSocket(): RpcSocket? {
        val c = credentials ?: return null
        if (socket.state.value != SocketState.Open) return null
        val side = RpcSocket(http, scope, log = { log("side: $it") })
        side.profile = socket.profile
        side.sessionProfileLookup = { sessionId -> sessionProfiles[sessionId] }
        return try {
            val opened = withTimeoutOrNull(SIDE_SOCKET_OPEN_TIMEOUT_MS) {
                val auth = dashboardAuth(c)
                val mode: AuthMode = c.mode ?: AuthMode.Token(auth.loopbackToken() ?: throw AuthError.NotHermes)
                side.open(socketUrlForConnect(auth, c.baseUrl, mode))
                true
            }
            if (opened == true) {
                side
            } else {
                log("side socket: open timed out, using the main socket")
                side.close()
                null
            }
        } catch (e: CancellationException) {
            side.close()
            throw e
        } catch (t: Throwable) {
            log("side socket: open failed (${t::class.simpleName}), using the main socket")
            side.close()
            null
        }
    }

    /**
     * Same connect as sign-in: fresh DashboardAuth, fresh loopback scrape /
     * login + ws-ticket, fresh `socket.open`. [Credentials.profile] applied.
     */
    private suspend fun connect(
        c: Credentials,
        onAttemptModeRotated: ((AuthMode) -> Unit)? = null,
        onAttemptCfCookieCleared: (() -> Unit)? = null,
    ): Int {
        // Every connect (sign-in, resume, each reconnect) sends the token of
        // the credentials it actually uses.
        applyCloudflareAccess(c)
        val auth = dashboardAuth(c, onAttemptModeRotated = onAttemptModeRotated)
        // Interactive Access cookie expired (#124): discovery is answered by
        // the edge again despite the stored cookie, so the cookie is stale.
        // Clear it and fail as an expired session: the reconnect loop stops
        // on SessionExpired instead of retrying forever, and a fresh sign-in
        // reaches the edge browser step again (the saved cookie is gone).
        // A service token needs no such check — when one is configured it is
        // what carries the probe past the edge.
        if (c.cfCookieHeader.isNotBlank() &&
            CloudflareAccessToken.of(c.baseUrl, c.cfClientId, c.cfClientSecret) == null
        ) {
            val decision = try {
                auth.discovery()
            } catch (e: AuthError) {
                null // the ordinary connect below surfaces the real failure
            }
            if (decision == DashboardSignInDecision.InteractiveRequired) {
                synchronized(lifecycleLock) {
                    val current = credentials
                    if (current == null) {
                        val cleared = c.copy(cfCookieHeader = "")
                        credentials = cleared
                        store.save(cleared)
                        applyCloudflareAccess(cleared)
                        onAttemptCfCookieCleared?.invoke()
                    } else if (current.baseUrl == c.baseUrl &&
                        current.cfClientId == c.cfClientId &&
                        current.cfClientSecret == c.cfClientSecret &&
                        current.cfCookieHeader == c.cfCookieHeader
                    ) {
                        val cleared = current.copy(cfCookieHeader = "")
                        credentials = cleared
                        store.save(cleared)
                        applyCloudflareAccess(cleared)
                        onAttemptCfCookieCleared?.invoke()
                    }
                }
                throw AuthError.SessionExpired
            }
        }
        // mode = c.mode ?: Token(loopbackToken() ?: throw NotHermes); loopback scraped fresh each connect
        val mode: AuthMode = c.mode ?: AuthMode.Token(auth.loopbackToken() ?: throw AuthError.NotHermes)
        val url = socketUrlForConnect(auth, c.baseUrl, mode)
        log("connect to ${stripQuery(url)}")
        advertisedServerRequests = false   // a new socket says it again on its gateway.ready
        speaksSessionAuthority = false     // ditto: its gateway.ready says which shape this socket is
        sendsChangeEvents = false          // ditto: its gateway.ready says whether sessions.changed is pushed
        sessionRevisions.clear()           // fences belong to the old socket (iOS clears them on disconnect)
        sessionGenerations.clear()         // ditto: a fresh socket re-reads every chat's generation
        modelConfirmTokens.clear()         // authority confirm tokens are scoped to the live socket
        socket.profile = c.profile
        val openedGen = socket.openReturningGeneration(url)
        // `gateway.ready` also triggers this; asking here too means a frame
        // that arrives before the event collector is subscribed can't cost
        // the connection its clarifies.
        scope.launch { advertiseServerRequests() }
        return openedGen
    }

    /** Reuses cached password-mode session cookies to mint a ws-ticket in 1 RTT. */
    private suspend fun socketUrlForConnect(auth: DashboardAuth, baseUrl: String, mode: AuthMode): String =
        if (mode is AuthMode.Password) passwordSocketUrl(auth, baseUrl, mode) else auth.socketUrl(mode)

    private suspend fun passwordSocketUrl(auth: DashboardAuth, baseUrl: String, mode: AuthMode.Password): String =
        passwordAuthMutex.withLock {
            val gen = passwordAuthGen
            val normalized = normalizeDashboardBase(baseUrl)
            fun save(entry: PasswordAuthCache?) { if (passwordAuthGen == gen) passwordAuthCache = entry }
            val cached = passwordAuthCache?.takeIf { it.baseUrl == normalized && it.mode == mode }
            if (cached != null && cached.cookies.isNotEmpty()) {
                try {
                    val (ticket, merged) = auth.mintTicket(cached.cookies)
                    save(PasswordAuthCache(normalized, mode, cached.provider, merged))
                    return@withLock DashboardUrl.webSocket(baseUrl, ticket)
                } catch (e: AuthError) {
                    if (isTransientPasswordAuthFailure(e)) throw e
                    save(PasswordAuthCache(normalized, mode, cached.provider))
                }
            }
            val (provider, cookies) = if (cached == null) {
                (auth.passwordProvider() ?: "basic").let { it to auth.login(mode.user, mode.pass, it) }
            } else {
                try {
                    cached.provider to auth.login(mode.user, mode.pass, cached.provider)
                } catch (e: AuthError) {
                    if (isTransientPasswordAuthFailure(e)) throw e
                    save(null)
                    val probed = try { auth.passwordProvider() ?: "basic" } catch (pe: AuthError) {
                        throw if (isTransientPasswordAuthFailure(pe)) pe else e
                    }
                    if (probed == cached.provider) throw e
                    probed to auth.login(mode.user, mode.pass, probed)
                }
            }
            val (ticket, merged) = auth.mintTicket(cookies)
            save(PasswordAuthCache(normalized, mode, provider, merged))
            DashboardUrl.webSocket(baseUrl, ticket)
        }

    private fun isTransientPasswordAuthFailure(e: AuthError): Boolean =
        e is AuthError.Network || e is AuthError.AccessDenied || e is AuthError.RateLimited || (e is AuthError.Server && e.status >= 500)

    private fun clearPasswordAuthCache() { passwordAuthGen++; passwordAuthCache = null }

    private fun normalizeDashboardBase(baseUrl: String): String =
        runCatching { DashboardUrl.normalize(baseUrl) }.getOrElse { baseUrl.trim().trimEnd('/').lowercase() }

    private fun ensureReconnectCollector() {
        synchronized(reconnectLock) {
            if (reconnectJob?.isActive == true) return
            reconnectJob = scope.launch {
                socket.state.collect { st ->
                    log("socket state: $st")
                    // The header's dot follows every socket transition, the
                    // first quiet retries included (iOS `isRecoveringConnection`).
                    publishStatus()
                    if (st == SocketState.Closed && signedIn && !manualClose && !connectingInSignIn.get()) {
                        scheduleReconnect()
                    }
                }
            }
        }
    }

    private fun scheduleReconnect() = startReconnect(immediateFirst = false)

    /**
     * Starts THE reconnect loop unless one is already running. [immediateFirst]
     * connects without the first backoff wait (a foreground return owes the
     * retry now); later attempts keep the ordinary backoff.
     */
    private fun startReconnect(immediateFirst: Boolean) {
        if (!signedIn || manualClose || credentials == null) return
        val jobToStart = synchronized(reconnectLock) {
            if (!signedIn || manualClose || credentials == null) return
            if (hasActiveReconnectLocked()) return
            launchReconnectLocked(immediateFirst = immediateFirst)
        }
        jobToStart.start()
    }

    /**
     * True while a reconnect job has been created (including while still in its
     * initial [CoroutineStart.LAZY] `New` state before [Job.start] runs, where
     * [Job.isActive] is still false) and has neither completed nor cancelled.
     * Caller must hold [reconnectLock].
     */
    private fun hasActiveReconnectLocked(): Boolean {
        val job = activeReconnectJob ?: return false
        return !job.isCompleted && !job.isCancelled
    }

    /** Caller must hold [reconnectLock]; returns a LAZY job to start outside the lock. */
    private fun launchReconnectLocked(immediateFirst: Boolean): Job {
        return scope.launch(start = CoroutineStart.LAZY) {
            try {
                reconnectLoop(immediateFirst = immediateFirst)
            } finally {
                val myJob = coroutineContext[Job]
                val nextJob = synchronized(reconnectLock) {
                    val owned = activeReconnectJob === myJob
                    if (owned) {
                        activeReconnectJob = null
                    }
                    if (
                        owned &&
                        signedIn &&
                        !manualClose &&
                        !connectingInSignIn.get() &&
                        credentials != null &&
                        socket.state.value == SocketState.Closed &&
                        scope.isActive
                    ) {
                        // A drop or foreground return arrived while this loop
                        // was unwinding and saw activeReconnectJob still active.
                        val immediate = retryNowGen >= 0
                        if (immediate) retryNowGen = -1
                        launchReconnectLocked(immediateFirst = immediate)
                    } else {
                        null
                    }
                }
                nextJob?.start()
            }
        }.also { activeReconnectJob = it }
    }

    /**
     * While signed in and the socket is Closed: wait `delays(attempt)`, re-run
     * the same connect (fresh token/ticket), emit [reconnected]. Backoff
     * 1,2,4,8,16,30,30… s by default. [AuthError.BadCredentials] stops the
     * loop and surfaces [lastError]; other errors are retried.
     *
     * The wait is cut short by [foregrounded], so a return to the app retries
     * at once rather than at the end of a long backoff step.
     */
    private suspend fun reconnectLoop(immediateFirst: Boolean = false) {
        var attempt = 0
        while (signedIn && !manualClose && socket.state.value != SocketState.Open) {
            // Re-read each attempt: a saved Access token changed in Settings
            // rides the next reconnect (iOS reads it per request).
            val c = credentials ?: return
            if (!(immediateFirst && attempt == 0)) {
                val delayMs = delays(attempt)
                log("reconnect attempt=$attempt delayMs=$delayMs")
                awaitRetryOrBackoff(delayMs)
                // A backed-off cycle that runs counts, as iOS counts one when
                // it runs (AppState+Connection.swift:1359): after three the
                // status stops saying "Reconnecting…" (:25-32).
                reconnectAttempts += 1
                publishStatus()
            }
            attempt++
            if (!signedIn || manualClose) return
            val (expectedLifecycleGen, initialAttemptCredentials) = synchronized(lifecycleLock) {
                if (!signedIn || manualClose) return
                val current = credentials ?: return
                lifecycleGen to current
            }
            var attemptCredentials = initialAttemptCredentials
            val attemptStartGen = socket.generation
            synchronized(reconnectLock) {
                if (retryNowGen <= attemptStartGen) retryNowGen = -1
            }
            try {
                val openedGen = connect(
                    c = attemptCredentials,
                    onAttemptModeRotated = { rotated -> attemptCredentials = attemptCredentials.copy(mode = rotated) },
                    onAttemptCfCookieCleared = { attemptCredentials = attemptCredentials.copy(cfCookieHeader = "") },
                )
                val committed = synchronized(lifecycleLock) {
                    if (lifecycleGen != expectedLifecycleGen || !signedIn || manualClose) {
                        false
                    } else {
                        openSocketOwner = if (socket.state.value == SocketState.Open && socket.generation == openedGen) {
                            openedGen to normalizeDashboardScope(attemptCredentials.baseUrl)
                        } else {
                            null
                        }
                        true
                    }
                }
                if (!committed) {
                    socket.closeIfGeneration(openedGen)
                    return
                }
                synchronized(reconnectLock) {
                    if (retryNowGen <= openedGen) retryNowGen = -1
                }
                reconnectAttempts = 0
                _lastError.value = null
                publishStatus()
                log("reconnect succeeded")
                _reconnected.tryEmit(Unit)
                // The host hears this app's features again on every fresh
                // connect (iOS `syncPresentedScreens` on connect).
                scope.launch { reportPresentedCapabilities() }
                if (autoRefreshPluginCapabilities) {
                    scope.launch { refreshPluginCapabilities() }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthError.BadCredentials) {
                log("reconnect bad credentials")
                if (recordTerminalAuthFailure(expectedLifecycleGen, attemptCredentials, AuthError.BadCredentials)) return
                if (synchronized(lifecycleLock) { lifecycleGen != expectedLifecycleGen || !signedIn || manualClose }) return
                attempt = 0
            } catch (e: AuthError.NotHermes) {
                log("reconnect not a hermes dashboard")
                if (recordTerminalAuthFailure(expectedLifecycleGen, attemptCredentials, AuthError.BadCredentials)) return
                if (synchronized(lifecycleLock) { lifecycleGen != expectedLifecycleGen || !signedIn || manualClose }) return
                attempt = 0
            } catch (e: AuthError.SessionExpired) {
                // The native grant's refresh token is spent: retrying cannot
                // revive it, so stop and let the sign-in screen take over.
                log("reconnect session expired")
                if (recordTerminalAuthFailure(expectedLifecycleGen, attemptCredentials, AuthError.SessionExpired)) return
                if (synchronized(lifecycleLock) { lifecycleGen != expectedLifecycleGen || !signedIn || manualClose }) return
                attempt = 0
            } catch (e: AuthError) {
                log("reconnect auth error: ${e::class.simpleName}")
                _lastError.value = e
                // transient: retry with next backoff
            } catch (t: Throwable) {
                log("reconnect failure: ${t::class.simpleName}: ${t.message}")
                // socket-level failure: retry with next backoff
            }
        }
    }

    private fun recordTerminalAuthFailure(
        expectedLifecycleGen: Long,
        attemptCredentials: Credentials,
        error: AuthError,
    ): Boolean {
        val recorded = synchronized(lifecycleLock) {
            if (lifecycleGen != expectedLifecycleGen) return@synchronized false
            val current = credentials ?: store.load()
            if (current != null && current != attemptCredentials) return@synchronized false
            signedIn = false
            openSocketOwner = null
            terminalAuthFailedCredentials = current ?: attemptCredentials
            clearPasswordAuthCache()
            _lastError.value = error
            true
        }
        if (recorded) publishStatus()
        return recorded
    }

    /** Sleep [ms], or less when [foregrounded] asks for the retry now. */
    private suspend fun awaitRetryOrBackoff(ms: Long) {
        val wake = synchronized(reconnectLock) {
            if (retryNowGen >= 0) {
                retryNowGen = -1
                return
            }
            if (ms <= 0L) return
            CompletableDeferred<Unit>().also { backoffWake = it }
        }
        try {
            withTimeoutOrNull(ms) { wake.await() }
        } finally {
            synchronized(reconnectLock) {
                if (backoffWake === wake) backoffWake = null
                if (wake.isCompleted) retryNowGen = -1
            }
        }
    }

    // ------------------------------------------------------------------
    // chat identity
    // ------------------------------------------------------------------

    private fun registerChat(ids: ChatIds) {
        val previousLive = knownChats[ids.stored]?.live?.takeIf { it.isNotBlank() }
        knownChats[ids.stored] = ids
        ids.live?.let { knownChats[it] = ids }
        if (previousLive != null && previousLive != ids.live) {
            knownChats[previousLive] = ids
        }
    }

    /**
     * Records the profile [ids] were opened or made under, when it is
     * another than this sign-in's own; the own profile (or none) forgets
     * them, so they take the socket's scope again (iOS `noteSessionProfile`,
     * HermesClient.swift:2702). A resume that names no profile keeps the
     * one recorded for the chat.
     */
    private fun noteSessionProfile(profile: String?, ids: Iterable<String?>) {
        val named = profile?.trim().orEmpty()
        val own = profileName().trim().ifEmpty { DEFAULT_PROFILE }
        val isOwn = named.isEmpty() || named.equals(own, ignoreCase = true)
        for (raw in ids) {
            val id = raw?.trim().orEmpty()
            if (id.isEmpty()) continue
            if (isOwn) sessionProfiles.remove(id) else sessionProfiles[id] = named
        }
    }

    /** Resolve a caller-supplied id (live or stored) to the LIVE id when known. */
    private fun liveIdFor(id: String): String {
        val chat = knownChats[id] ?: return id
        return chat.live ?: chat.stored
    }

    /** Resolve a runtime or stored session id to its durable stored id when known. */
    fun durableIdFor(id: String): String? =
        knownChats[id]?.stored?.takeIf { it.isNotBlank() }

    /** Every known live/stored alias for [id] (including [id] itself when non-blank). */
    fun sessionAliases(id: String): Set<String> = setOfNotNull(
        id.trim().takeIf { it.isNotEmpty() },
        knownChats[id]?.stored?.takeIf { it.isNotBlank() },
        knownChats[id]?.live?.takeIf { it.isNotBlank() },
    )

    /** Profile a session was opened under, falling back to the dashboard's active profile. */
    fun profileFor(id: String): String =
        sessionProfiles[id.trim()] ?: durableIdFor(id)?.let(sessionProfiles::get) ?: profileName()

    // ------------------------------------------------------------------
    // execution generation (busy-path fences, #136)
    // ------------------------------------------------------------------

    /** The generation known for the chat named by either of its ids, if any. */
    private fun knownGeneration(id: String, live: String): Long? =
        sessionGenerations.known(live)
            ?: sessionGenerations.known(id)
            ?: sessionGenerations.known(knownChats[id]?.stored)
            ?: sessionGenerations.known(knownChats[live]?.stored)

    /** Note [generation] under [id] and every alias [knownChats] has for it. */
    private fun noteGeneration(id: String, generation: Long?) {
        val gen = generation ?: return
        sessionGenerations.note(id, gen)
        val chat = knownChats[id] ?: return
        sessionGenerations.note(chat.stored, gen)
        sessionGenerations.note(chat.live, gen)
    }

    /**
     * Note the generation a raw event frame carries for its session (the
     * frame's own `execution_generation`, else its payload's), under the
     * chat's live and stored ids alike. Runs ahead of [Parse.event], so a
     * frame the parser drops still arms the next steer/interrupt.
     */
    private fun noteGenerationFromEvent(frame: JsonObject) {
        val generation = SessionAuthority.eventExecutionGeneration(frame) ?: return
        val sessionId = stringOf(frame["session_id"]) ?: return
        noteGeneration(sessionId, generation)
    }

    private fun resumeTarget(id: String, profile: String?): Pair<String, String?> {
        val stored = knownChats[id]?.stored
            ?: knownChats[liveIdFor(id)]?.stored
            ?: id
        val targetProfile = profile?.trim()?.takeIf { it.isNotEmpty() }
            ?: sessionProfiles[stored]
            ?: sessionProfiles[id]
        return stored to targetProfile
    }

    /**
     * Re-subscribes this socket to [id] after Hermes refuses a submit for a
     * missing subscription. Returns null if the resume fails or confirms no
     * `subscription_id`, so the caller propagates the original refusal.
     */
    private suspend fun resumeForSubscription(
        stored: String,
        profile: String,
        expectedGeneration: Int?,
    ): Resumed? {
        return try {
            resume(stored, profile, expectedGeneration = expectedGeneration)
                .takeIf { !it.subscriptionId.isNullOrBlank() }
        } catch (t: Throwable) {
            if (t is CancellationException || t is RpcSocketClosedException) throw t
            log("subscription resume failed: ${t.message}")
            null
        }
    }

    /**
     * The current generation after a `stale_generation` refusal: the fence
     * the refusal itself carries (`error.data.execution_generation`), else
     * the one a fresh `session.resume` snapshot reports. The refreshed value
     * is noted for the chat (the resume notes it too); null when neither
     * source names one, and the caller then propagates the refusal instead
     * of retrying blind. A failed resume never masks the original refusal.
     */
    private suspend fun refreshGeneration(
        id: String,
        error: RpcError,
        expectedGeneration: Int? = null,
        profile: String? = null,
    ): Long? {
        SessionAuthority.errorExecutionGeneration(error)?.let { generation ->
            noteGeneration(id, generation)
            noteGeneration(liveIdFor(id), generation)
            return generation
        }
        val (stored, targetProfile) = resumeTarget(id, profile)
        return try {
            resume(stored, targetProfile, expectedGeneration = expectedGeneration).executionGeneration
                ?: sessionGenerations.known(stored)
                ?: sessionGenerations.known(id)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (expectedGeneration != null && t is RpcSocketClosedException) throw t
            log("generation refresh resume failed: ${t.message}")
            null
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private fun stringOf(el: JsonElement?): String? = when (el) {
        null, JsonNull -> null
        is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }
        else -> null
    }

    companion object {
        /** Strip query string from a URL for logging (never log tickets/tokens). */
        fun stripQuery(url: String): String = url.substringBefore('?')

        /** Default backoff: 1,2,4,8,16,30,30… s in ms. */
        val DEFAULT_BACKOFF: (attempt: Int) -> Long = { attempt ->
            minOf(1000L shl attempt.coerceAtLeast(0), 30_000L)
        }

        private const val METHOD_SESSION_LIST = "session.list"
        private const val METHOD_PROFILES_LIST = "profiles.list"
        private const val METHOD_SESSION_CREATE = "session.create"
        private const val METHOD_SESSION_RESUME = "session.resume"
        private const val METHOD_PROMPT_SUBMIT = "prompt.submit"
        private const val METHOD_SESSION_INTERRUPT = "session.interrupt"
        private const val METHOD_SESSION_UNDO = "session.undo"
        private const val METHOD_SESSION_BRANCH = "session.branch"
        private const val METHOD_SESSION_REDIRECT = "session.redirect"
        private const val METHOD_MESSAGE_REACT = "message.react"
        private const val METHOD_COMMANDS_CATALOG = "commands.catalog"
        private const val METHOD_SLASH_EXEC = "slash.exec"
        private const val METHOD_COMMAND_DISPATCH = "command.dispatch"
        private const val METHOD_SESSION_CONTROL_READ = "session.control.read"
        private const val METHOD_SESSION_CONTROL = "session.control"
        private const val METHOD_APPROVAL_RESPOND = "approval.respond"
        private const val METHOD_CONFIG_SET = "config.set"
        private const val METHOD_SESSION_TITLE = "session.title"
        private const val METHOD_SESSION_MUTATE = "session.mutate"
        private const val METHOD_CLARIFY_LOCK = "clarify.lock"
        private const val METHOD_CLARIFY_RESPOND = "clarify.respond"
        /** The call source string (`"phone"` or `"watch"`) when `work-adopt` is supported and [sessionId] is non-empty. */
        fun voiceJobAdoptVia(
            capabilities: NotifierPluginCapabilities,
            sessionId: String,
            fromWatch: Boolean = false,
        ): String? {
            if (!capabilities.servesWorkAdopt || sessionId.isEmpty()) return null
            return if (fromWatch) "watch" else "phone"
        }

        private const val METHOD_CLIENT_CAPABILITIES = "client.capabilities"
        private const val METHOD_IMAGE_ATTACH_BYTES = "image.attach_bytes"
        private const val METHOD_IMAGE_DETACH = "image.detach"
        private const val METHOD_FILE_ATTACH = "file.attach"
        private const val METHOD_CONTEXT_BREAKDOWN = "session.context_breakdown"
        private const val METHOD_SESSION_COMPRESS = "session.compress"
        private const val METHOD_PROJECTS_TREE = "projects.tree"
        private const val METHOD_PROJECTS_PROJECT_SESSIONS = "projects.project_sessions"
        private const val METHOD_PROJECTS_CREATE = "projects.create"
        private const val METHOD_PROJECTS_UPDATE = "projects.update"
        private const val METHOD_PROJECTS_DELETE = "projects.delete"

        /** The LLM-scale budget a manual compression gets (iOS `sessionCompressTimeout`, HermesClient.swift:1520). */
        private const val SESSION_COMPRESS_TIMEOUT_MS = 660_000L

        private const val REVISION_CONFLICT = "revision_conflict"

        /** How long a side socket may take to open before the main one carries the request. */
        private const val SIDE_SOCKET_OPEN_TIMEOUT_MS = 15_000L

        /** Hermes asks Nous Portal before it answers (iOS `hostedAppsTimeout`). */
        private const val CONNECTION_ANSWER_TIMEOUT_MS = 45_000L

        /** iOS's limit for `recheckBotPictures`. */
        private const val PICTURE_REVISIONS_TIMEOUT_MS = 10_000L

        /** One chat's usage on the notifier plugin (iOS `SessionUsage.path`). */
        private const val SESSION_USAGE_PATH = "/api/plugins/conduit_push/sessions/usage"

        /** The dashboard's profile-scoped session listing (iOS `profileSessionsPath`, AppState+SessionCatalog.swift:759-764). */
        private const val PROFILE_SESSIONS_PATH = "/api/profiles/sessions"

        /** One page of that listing, as iOS asks it (`limit=200`). Hermes refuses more than 500. */
        private const val SESSION_LIST_PAGE_SIZE = 200

        /** Where a walk of the chats gives up, at 5,000 (iOS `maximumHistoryPages`): each page costs the host more than the last. */
        private const val SESSION_LIST_MAX_PAGES = 25

        /** One page's limit: without it a dead connection would hold up every later read of the list. */
        private const val SESSION_LIST_TIMEOUT_MS = 30_000L

        /** How long the older pages serve again (iOS `fullHistoryRefreshInterval`). */
        private const val WHOLE_CHAT_LIST_MAX_AGE_MS = 30 * 60_000L

        /**
         * The chat list's own parameters (iOS `profileSessionsPath`,
         * AppState+SessionCatalog.swift:759-764): persisted chats with a
         * message, unarchived, newest first, cron runs left to their own list
         * (`SessionSource.chatListExcludedSources`, Models.swift:213) along
         * with Hermes' non-conversation sources.
         */
        private val SESSION_LIST_CHAT_QUERY = listOf(
            "min_messages" to "1",
            "archived" to "exclude",
            "order" to "recent",
            "exclude_sources" to "cron,kanban,oneshot,tool",
        )

        /** The scheduled runs' parameters (iOS `cronSessionsPath`, AppState+SessionCatalog.swift:818-823). */
        private val SESSION_LIST_CRON_QUERY = listOf(
            "min_messages" to "1",
            "archived" to "exclude",
            "order" to "recent",
            "source" to "cron",
        )

        /** Hermes' own folder listing (iOS `workspaceDirectoryEntries`). */
        private const val FS_LIST_PATH = "/api/fs/list"

        /** The plugin's new-folder route (iOS `WorkspaceFilesClient`). */
        private const val WORKSPACE_MKDIR_PATH = "/api/plugins/conduit_push/workspace/mkdir"

        /** The server→client request method a clarification arrives as. */
        private const val CLARIFY_METHOD = "clarify"

        /** The server→client request method an approval arrives as (`server.py:_emit_approval_request`). */
        private const val APPROVAL_METHOD = "approval"

        /** The server→client request method for Bot Screen host install sudo prompts. */
        private const val DISPLAY_INSTALL_SUDO_METHOD = "display.install.sudo"

        /** The Done marks plugin route (iOS `ChatDoneMarks.path`). */
        private const val DONE_PATH = "/api/plugins/conduit_push/chats/done"

        /** A `::preview` page's file, as a data URL (iOS `AppState+ChatSupport.swift:137`). */
        private const val PREVIEW_DATA_URL_PATH = "/api/fs/read-data-url"

        /** A gateway file streamed raw to disk (iOS `DashboardFileDownload.swift`). */
        private const val DOWNLOAD_PATH = "/api/fs/download"

        private const val PROFILES_PATH = "/api/profiles"

        /** The dashboard's own file routes: delete, and a multipart upload written as it arrives (100 MB). */
        private const val FILES_PATH = "/api/files"
        private const val UPLOAD_PATH = "/api/files/upload-stream"
        private const val UPLOAD_RECONNECT_WAIT_MS = 30_000L

        /** The largest gateway file a download lands on the phone (iOS `DashboardFileDownloadLimits.maxBytes`). */
        private const val MAX_GATEWAY_FILE_DOWNLOAD_BYTES = 512L * 1024 * 1024

        /** A card's tap, the marks of a review (iOS `RichCardActionContext.path`). */
        private const val TAP_PATH = "/api/plugins/conduit_push/boards/taps"

        /** The path the host hears this app's features on (iOS `PresentedScreensSync.path`). */
        private const val PRESENTED_EXCHANGE_PATH = "/api/plugins/conduit_push/present/exchange"

        /**
         * What this app really draws, told to the host in each exchange (iOS
         * `PresentedScreensSync.features`, `PresentedScreens.swift:621-626`):
         * conduit_show's map and place cards in a chat, stats, charts,
         * forecasts, comparisons and steps, photos, videos, audio and
         * contacts, statuses and cards kept under a live name, tables,
         * timelines, checklists, lists, progress and callouts, changes line by
         * line, and options to mark.
         *
         * Left out because this app has no such screen or shape: "show-cards"
         * (no voice call's screen), "maps-navigate" (no Go prompt that opens a
         * map), "room-*", "link-asks", "pc-asks" (no rooms, Links or computer
         * asks), "composed-cards" (no buttons or fields Hermes builds),
         * "placed-boards", "reply-html", "pulse-*". "text-drafts" is left out
         * on purpose: the contact card's Send text opens the phone's messaging
         * app (ContactCard.kt:145-157), but this port advertises only the card
         * shapes it draws.
         */
        val PRESENTED_FEATURES = listOf(
            "chat-cards", "info-cards", "media-cards", "live-cards",
            "board-cards", "diff-cards", "review-cards", "composed-cards",
            "card-code",
        )

        /** The profile the dashboard runs as; its routes take no `profile` parameter. */
        private const val DEFAULT_PROFILE = "default"

        /** iOS's words when a chat cannot be changed without a live dashboard. */
        val RECONNECT_NOTICE: String get() = tr("Reconnect to Hermes to change this conversation.")

        /** Hermes' session-write conflicts, retried once with a fresh snapshot. */
        private val MUTATION_CONFLICTS = listOf(
            "revision_conflict", "stale_generation", "mutation_identity_required",
        )
    }
}

/** The `prompt.submit` param Hermes 0.23 asks for (hermes-agent#151715). */
private const val SUBMISSION_ID = "submission_id"
private const val ATTACHMENTS = "attachments"
private const val VOICE_TURN = "voice_turn"

/** The image type the gateway stages a picture as, from its path's extension (png, jpeg, gif, webp). */
private fun imageMimeOf(path: String): String? = when (path.substringAfterLast('.', "").lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    else -> null
}

/**
 * Whether [error] is an older gateway refusing [SUBMISSION_ID] as an unknown
 * param (`4000 … submission_id: Extra inputs are not permitted`). Hermes
 * 0.23+ wants the id; one before it knows only the legacy shape.
 */
internal fun isSubmissionIdRefusal(error: RpcError): Boolean =
    error.code == 4000 &&
        error.message.contains(SUBMISSION_ID, ignoreCase = true) &&
        error.message.contains("Extra inputs are not permitted", ignoreCase = true)
