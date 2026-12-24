package app.conduit.android.ui

import app.conduit.android.data.DiagTraces
import app.conduit.android.data.StepTimeline
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentKind
import app.conduit.android.data.AttachmentSizeLimit
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.AttachmentText
import app.conduit.android.data.AttachmentTypePolicy
import app.conduit.android.data.BusyInputMode
import app.conduit.android.data.BotMentions
import app.conduit.android.data.MiniAppGuidance
import app.conduit.android.data.ChatCache
import app.conduit.android.data.ChatCategories
import app.conduit.android.data.ChatCategoriesStore
import app.conduit.android.data.ComposerSendChoice
import app.conduit.android.data.ChatIds
import app.conduit.android.data.ChatReducer
import app.conduit.android.data.ChatState
import app.conduit.android.data.ConnectionStatus
import app.conduit.android.data.DiagLog
import app.conduit.android.data.FileOutboxStorage
import app.conduit.android.data.HermesInboxStore
import app.conduit.android.data.LocalChatNote
import app.conduit.android.data.LocalChatNoteStore
import app.conduit.android.data.ModelInfo
import app.conduit.android.data.ModelQuickPick
import app.conduit.android.data.OutboxStatus
import app.conduit.android.data.OutboxStorage
import app.conduit.android.data.ProviderInfo
import app.conduit.android.data.rowNamed
import app.conduit.android.data.ReplyPictures
import app.conduit.android.data.ReplySpeedSetting
import app.conduit.android.data.Resumed
import app.conduit.android.data.SessionManagement
import app.conduit.android.data.SilenceMarkerStreamFilter
import app.conduit.android.data.normalizeDashboardScope
import app.conduit.android.data.normalizeProfileScope
import app.conduit.android.launch.PendingScreenshot
import app.conduit.android.launch.ScreenQuestionChatHandoff
import app.conduit.android.launch.ScreenQuestionStore
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.net.RpcError
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.SocketState
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ApprovalStatus
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.ClarifyActivity
import app.conduit.android.proto.ClarifyOutcome
import app.conduit.android.proto.ClarifyQuestion
import app.conduit.android.proto.ClarifyStatus
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.proto.ConnectionAnswer
import app.conduit.android.proto.ContextBreakdown
import app.conduit.android.proto.ContextReading
import app.conduit.android.proto.HermesNotice
import app.conduit.android.proto.MessageReaction
import app.conduit.android.proto.Parse
import app.conduit.android.proto.PromptCacheReading
import app.conduit.android.proto.RedirectOutcome
import app.conduit.android.proto.ReplySpeeds
import app.conduit.android.proto.ReviewRounds
import app.conduit.android.proto.Role
import app.conduit.android.proto.SessionUsageReadout
import app.conduit.android.proto.SlashCommand
import app.conduit.android.proto.SlashExecResult
import app.conduit.android.proto.SlashInvocation
import app.conduit.android.proto.StreamEvent
import app.conduit.android.proto.SessionSummary
import app.conduit.android.push.ApprovalAnswerOutcome
import app.conduit.android.push.NotificationActions
import app.conduit.android.push.TapChat
import app.conduit.android.push.WaitingApprovalHandoff
import app.conduit.android.push.WaitingChatOpen
import app.conduit.android.ui.cards.CardStateAccess
import app.conduit.android.ui.cards.ChecklistSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.Base64
import java.util.UUID
import okhttp3.OkHttpClient

/** Compression may append local notes below the reply without advancing the host transcript. */
internal fun List<ChatMessage>.replyAtEnd(): ChatMessage? =
    lastOrNull { it.role != Role.System || !it.id.startsWith("slash-compress-") }
        ?.takeIf { it.role == Role.Assistant }

/**
 * The open chat's context window and prompt cache, for the composer's ring
 * and the Context sheet (plan 2, task 2.7 slice A; iOS
 * `chatRuntimeState` and `promptCacheWarmUntilOnScreen`).
 */
data class ContextMeter(
    val percent: Double = 0.0,
    val used: Int = 0,
    val max: Int = 0,
    /** The prompt cache's deadline in epoch seconds; nil while unknown. */
    val promptCacheWarmUntil: Double? = null,
    /** A `session.compress` is on the wire. */
    val compressing: Boolean = false,
)

/**
 * Confirmation requested by Hermes before switching to a guarded/expensive model.
 */
data class ModelConfirmPrompt(
    val provider: String,
    val model: String,
    val reasoning: String,
    val message: String,
)

/**
 * Active model catalog, selection, and reasoning effort for the in-chat Model Picker sheet.
 */
data class ChatModelState(
    val providers: List<ProviderInfo> = emptyList(),
    val model: String = "",
    val provider: String = "",
    val reasoning: String = "medium",
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val confirmPrompt: ModelConfirmPrompt? = null,
    val deferredNote: String? = null,
)

/**
 * Ensures the currently active [model] / [provider] appears in [providers] so the picker
 * can always highlight the active row even when a provider has no cached model list yet
 * (matching iOS `modelProvidersIncludingCurrentSelection`).
 */
internal fun modelProvidersIncludingCurrent(
    providers: List<ProviderInfo>,
    model: String,
    provider: String,
): List<ProviderInfo> {
    val cleanProvider = provider.trim()
    val cleanModel = model.trim()
    if (cleanModel.isEmpty() || cleanProvider.isEmpty() || ProviderInfo.normalized(cleanProvider) == "custom") {
        return providers
    }
    val current = ModelInfo(id = cleanModel, label = null, reasoningCapable = false)
    val index = providers.indexOfFirst { it.matches(cleanProvider) }
    if (index < 0) {
        return listOf(ProviderInfo(name = cleanProvider, models = listOf(current), isCurrent = true)) + providers
    }
    if (providers[index].models.isNotEmpty()) return providers
    return providers.mapIndexed { offset, row ->
        if (offset == index) row.copy(models = listOf(current)) else row
    }
}

/**
 * One open chat. Holds [ids] (live + stored), seeds [ChatState] from
 * [ChatReducer], applies [ChatReducer.reduce] to every [Connection] event
 * matching this chat, coalesces state publication to at most one emission per
 * [COALESCE_MS] while events stream, and re-[Connection.resume]s + REPLACES
 * messages (no duplicates) on [Connection.reconnected].
 *
 * No Android Context; dependencies come through the constructor.
 */
class ChatViewModel(
    private val connection: ConduitConnection,
    ids: ChatIds,
    initialMessages: List<ChatMessage> = emptyList(),
    initialBusy: Boolean = false,
    private val source: ChatSource? = null,
    /** Disk and bitmap work's dispatcher; tests pass their own. */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** The offline copy this chat is kept in (plan 2, task 2.8); null keeps it online-only. */
    private val cache: ChatCache? = null,
    private val cacheDashboard: String? = null,
    private val cacheProfile: String? = null,
    private val onNotificationEvent: (ChatNotificationEvent) -> Unit = {},
    private val screenQuestions: ScreenQuestionStore? = null,
    private val dashboardIdProvider: () -> String? = { null },
    private val hermesInboxStore: HermesInboxStore? = null,
    /** App-scoped chat categories; null = feature off, as tests keep it. */
    private val categoryStore: ChatCategoriesStore? = null,
) : ViewModel() {

    private val _resolvedIds = MutableStateFlow(ids)

    /** Live + stored ids for this chat, updated as load/reconnect resolves them. */
    val resolvedIds: StateFlow<ChatIds> = _resolvedIds.asStateFlow()

    /** Live + stored ids for this chat. `send`/`interrupt` use `live ?: stored`. */
    var ids: ChatIds = ids
        private set(value) {
            field = value
            _resolvedIds.value = value
        }

    /** Whether a stored/new chat has completed its initial resume/create. */
    private val resumeResult = MutableStateFlow<Boolean?>(if (source == null) true else null)
    private var hasResumed: Boolean
        get() = resumeResult.value == true
        set(value) { resumeResult.value = value }

    /** Prevents duplicate submissions while awaiting `inbox.list` on a running scheduled-job session. */
    private var runningInboxCheckJob: Job? = null

    // source of truth
    private val _source = MutableStateFlow(
        ChatState(messages = initialMessages, busy = initialBusy, streaming = false),
    )

    // published, coalesced
    private val _state = MutableStateFlow(_source.value)

    /** Coalesced [ChatState]; at most one emission per [COALESCE_MS] while streaming. */
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private val _openChat = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** A branched chat to open, by STORED session id (the screen navigates to it). */
    val openChat: SharedFlow<String> = _openChat.asSharedFlow()

    // the chat's context window and prompt cache (plan 2, task 2.7 slice A)
    private val _contextMeter = MutableStateFlow(ContextMeter())

    /** How full the chat's window is, and when its prompt cache goes cold. */
    val contextMeter: StateFlow<ContextMeter> = _contextMeter.asStateFlow()

    // Show reply speed (iOS `ReplySpeeds`): declared before `init`, which starts its reader.
    private val _replySpeeds = MutableStateFlow<ReplySpeeds?>(null)

    /** Each saved reply's speed, and the newest turn's while its reply isn't saved; null when off. */
    val replySpeeds: StateFlow<ReplySpeeds?> = _replySpeeds.asStateFlow()

    // composer text
    private val _composer = MutableStateFlow("")

    /** Text in the composer. Cleared on send; restored on send failure. */
    val composer: StateFlow<String> = _composer.asStateFlow()

    // the files staged for the next send (the composer's attachment strip)
    private val _attachments = MutableStateFlow<List<Attachment>>(emptyList())

    /** Files staged in the composer, previewed as chips above the field. */
    val attachments: StateFlow<List<Attachment>> = _attachments.asStateFlow()

    /** The dashboard's address, for a reply picture's relative path. */
    private val baseUrl: String? = connection.savedCredentials()?.baseUrl

    // the whole reply attached to the next message (the "Replying to…" chip)
    private val _replyReference = MutableStateFlow<ComposerReplyReference?>(null)

    /** The reply waiting to travel with the next message, or null. */
    val replyReference: StateFlow<ComposerReplyReference?> = _replyReference.asStateFlow()

    // the profile's busy input mode (display.busy_input_mode), read from the gateway
    private val _busyInputMode = MutableStateFlow(BusyInputMode.Interrupt)

    /** Steer, Interrupt or Queue: what a typed message does while a turn runs. */
    val busyInputMode: StateFlow<BusyInputMode> = _busyInputMode.asStateFlow()

    // slash commands (built-ins until the catalog answers)
    private val _slashCommands = MutableStateFlow(Parse.builtInSlashCommands)
    private var slashSubcommands: Map<String, List<String>> = Parse.conduitSlashSubcommands
    private val _slashSuggestions = MutableStateFlow<List<SlashCommand>>(emptyList())

    /** Rows the composer's slash list offers for its current text (empty when none). */
    val slashSuggestions: StateFlow<List<SlashCommand>> = _slashSuggestions.asStateFlow()

    private val _mentionSuggestions = MutableStateFlow<List<app.conduit.android.data.MentionAutocomplete.Candidate>>(emptyList())

    /** The bots an `@` at the end of the composer's text could complete to (iOS `MentionAutocomplete`). */
    val mentionSuggestions: StateFlow<List<app.conduit.android.data.MentionAutocomplete.Candidate>> = _mentionSuggestions.asStateFlow()

    /** Completes the trailing `@query` to the picked bot's tag. */
    fun pickMention(candidate: app.conduit.android.data.MentionAutocomplete.Candidate) {
        setComposer(app.conduit.android.data.MentionAutocomplete.completing(_composer.value, candidate))
    }

    /** Connection lifecycle, for the ⋯ menu's Refresh (an open socket). */
    val socketState: StateFlow<SocketState> get() = connection.state

    /**
     * What the header's dot and ⋯ menu say about the connection, after iOS
     * `ConnectionStatusIndicator` (RootView.swift:1021-1060) and the menu's
     * status word (V2ConversationScreen.swift:1287-1296).
     */
    val connectionStatus: StateFlow<ConnectionStatus> get() = connection.status

    /** Approval choices. */
    val approvalChoices: List<String> = ChatReducer.APPROVAL_CHOICES

    private var pendingPublish: Job? = null

    /** Coalesces writes of the offline copy; cancelled by the next change. */
    private var cacheWrite: Job? = null

    /**
     * Turn-state edges that arrived while a resume was in flight, applied
     * after its answer is seeded (see [withResumeGap]).
     */
    private val resumeEdges = mutableListOf<StreamEvent>()
    private var resumesInFlight = 0
    /** Active input-prompt sends; value is null while live, or the cancel reason if withdrawn mid-flight. */
    private val inFlightInputPrompts = mutableMapOf<String, String?>()

    /** Holds partial silence markers (`[SILENT]`, `NO_REPLY`, etc.) across streamed deltas. */
    private val silenceFilter = SilenceMarkerStreamFilter()

    /**
     * Leaving the chat writes its rows now, as iOS records a chat when it is
     * left (OfflineChatCache.swift:456-470): the queued write above may
     * still be waiting out [CACHE_WRITE_DELAY_MS] when the screen goes.
     */
    override fun onCleared() {
        HeldSends.showing(this, null)
        HeldSends.unregisterObserver(this)
        cacheWrite?.cancel()
        val snapshot = _state.value
        val cache = cache
        val dashboard = cacheDashboard
        val profile = cacheProfile
        val stored = ids.stored
        if (cache != null && dashboard != null && profile != null && stored.isNotBlank() &&
            !snapshot.streaming && snapshot.messages.isNotEmpty()
        ) {
            runCatching { cache.saveTranscript(dashboard, profile, stored, snapshot.messages) }
        }
        super.onCleared()
    }

    /** What keeps one chat's cards' typed values and taps apart from another's (`RichCardActionContext.chat`). */
    val cardChat: String get() = heldKey

    /** The chat's canonical outbox key (its STORED id, which outlives one screen). */
    private val canonicalHeldKey: String
        get() = ids.stored.takeIf { it.isNotBlank() } ?: ids.live.orEmpty()

    /** Keeps reading/showing the old outbox key if persisting `HeldSends.rekey()` failed. */
    private var pendingRekeyFrom: String? = null

    /** The chat's held sends are keyed by its STORED id (or [pendingRekeyFrom] until a failed rekey commits). */
    private val heldKey: String
        get() = pendingRekeyFrom ?: canonicalHeldKey

    // loading state while the VM factory resolves resume/createSession. A
    // chat seeded from the offline copy draws at once and refreshes under it
    // (iOS `OfflineChatCache`, see OfflineChatCache.swift:7-20).
    private val _loading = MutableStateFlow(source != null && initialMessages.isEmpty())

    /** true while [ChatSource] is being resolved (resume / createSession). */
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    // --- chat management (plan 2, task 2.2) ---

    private val _title = MutableStateFlow<String?>(null)

    /** The chat's title as the list knows it, once read, and after a rename. */
    val title: StateFlow<String?> = _title.asStateFlow()

    private val _folder = MutableStateFlow<String?>(null)

    /**
     * The folder this chat works in, from its resume snapshot's `cwd` (or a
     * new chat's project folder): what the Folder screen opens first (iOS
     * `runtime.cwd`, AppState+Workspace.swift:133-137).
     */
    val folder: StateFlow<String?> = _folder.asStateFlow()

    private val _pinned = MutableStateFlow(false)

    /** Whether the chat is pinned (its `session.list` row, then this phone's writes). */
    val pinned: StateFlow<Boolean> = _pinned.asStateFlow()

    private val _listRow = MutableStateFlow<SessionSummary?>(null)

    /** The chat's row in the Chats list, once read: what a category files. */
    val listRow: StateFlow<SessionSummary?> = _listRow.asStateFlow()

    /** The dashboard's chat categories, for the ⋯ menu's Category. */
    val categories: StateFlow<ChatCategories> = categoryStore?.categories ?: MutableStateFlow(ChatCategories())

    private val _done = MutableStateFlow(false)

    /** Whether the chat is marked Done through the plugin. */
    val done: StateFlow<Boolean> = _done.asStateFlow()

    private val _closed = MutableStateFlow(false)

    /** true once the chat was archived or deleted: the screen leaves it. */
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    /**
     * true while a chat drawn from the offline copy waits for its first
     * resume: the composer is up, but there is no live id to send to yet.
     */
    private var opening = source is ChatSource.Stored && initialMessages.isNotEmpty()

    /** True when the chat started with a loaded/cached transcript snapshot (baseline known). */
    private val hasInitialTranscript = initialMessages.isNotEmpty()

    /**
     * Whether this chat finished opening: true at once when the screen was
     * handed an already-open chat, and [load]'s answer otherwise. A Reply from
     * a notification waits on it so its words go to the chat, not a draft.
     */
    private val openedChat = CompletableDeferred<Boolean>()

    /**
     * Sends held before this screen opened keep waiting for a reconnect; only
     * the ones typed while it opens go out right after the resume.
     */
    private val heldBeforeOpen: Set<String> = HeldSends.all(ids.stored).map { it.id }.toSet()

    /** Tracks the failed outbox row whose draft populated the composer, so Retry clears it only if unchanged. */
    private var restoredFailedDraft: Pair<String, String>? = null

    /** A send made now waits: the socket is down, or the chat is still opening. */
    private val mustHold: Boolean
        get() = opening || connection.state.value != SocketState.Open

    /** Waits for the initial open attempt, then reports whether this chat has opened successfully. */
    internal suspend fun awaitOpen(): Boolean = openedChat.await() || hasResumed

    /** Wait through a dropped socket up to [timeoutMs]. An explicit not_found or timeout is terminal for the call. */
    internal suspend fun awaitCallDestination(
        sessionId: String,
        timeoutMs: Long = CALL_DESTINATION_TIMEOUT_MS,
    ): Boolean = sessionId in trackedSessionIds() &&
        withTimeoutOrNull(timeoutMs) { resumeResult.first { it != null } } == true

    /** True when the chat has opened successfully, the socket is open, and a session id is ready for uploads. */
    internal fun canSendAttachmentsNow(): Boolean =
        hasResumed && !mustHold && (ids.live != null || ids.stored.isNotBlank())

    /** The profile the dashboard runs as; [activeProfile] is the chat's own when it has one. */
    val profile: String get() = connection.savedCredentials()?.profile ?: "default"

    /**
     * The profile the chat lives in: its own when the route or the bot that
     * opened it names one (a bot's chat lives in the bot profile's state.db),
     * else the dashboard's. Every per-session read and write carries it, as
     * iOS passes the chat's profile to `session.resume` and the mutation
     * routes.
     */
    val activeProfile: String
        get() {
            val own = when (val src = source) {
                is ChatSource.Stored -> src.profile
                is ChatSource.New -> src.profile
                null -> null
            }
            return own?.takeIf { it.isNotBlank() } ?: profile
        }

    /** Whether this chat is currently on screen; gates broadcast notices with an empty session id. */
    @Volatile
    private var onScreen = true
    private var diagHostRunning: Boolean? = null
    private var diagLastHostEventAt: Long? = null

    fun setOnScreen(visible: Boolean) {
        onScreen = visible
        if (visible) DiagLog.restoreChat(this, diagHostRunning, diagLastHostEventAt)
    }

    private fun markDiagRunning(running: Boolean) {
        diagHostRunning = running
        DiagLog.markRunning(running, owner = this)
    }

    private fun noteDiagHostEvent() {
        val now = System.currentTimeMillis()
        diagLastHostEventAt = now
        DiagLog.noteHostEvent(at = now, owner = this)
    }

    /** Serializes local-note disk reads/writes off the Main thread so rapid Notice/Clear events stay ordered. */
    private val noteIoMutex = Mutex()

    private fun launchNoteIo(block: () -> Unit) {
        viewModelScope.launch(ioDispatcher) { noteIoMutex.withLock { block() } }
    }

    private suspend fun mergeStoredNotes(messages: List<ChatMessage>, pinTail: Boolean = false): List<ChatMessage> {
        if (pinTail && messages.isNotEmpty()) return mergeStoredNotes(messages.dropLast(1)) + messages.last()
        val store = cache?.localNotes ?: return messages
        val dashboard = cacheDashboard ?: return messages
        val profile = activeProfile
        val ownIds = setOfNotNull(ids.stored.ifBlank { null }, ids.live?.ifBlank { null }, (source as? ChatSource.Stored)?.stored?.ifBlank { null })
        return withContext(ioDispatcher) {
            noteIoMutex.withLock { store.mergeInto(dashboard, profile, ownIds, messages) }
        }
    }

    private val _botRoster = MutableStateFlow<List<app.conduit.android.proto.BotProfile>>(emptyList())

    /**
     * The bots read for @mentions, as state: the chat's top bar wears the open
     * profile's face, picture and starter face alike (iOS `BotChatAgentFace`).
     */
    val botRoster: StateFlow<List<app.conduit.android.proto.BotProfile>> = _botRoster.asStateFlow()

    /** Resolved display name for this chat's agent (custom default bot title/displayName, else "Hermes"). */
    fun resolvedAgentName(): String = ComposerPlaceholder.agentName(activeProfile, _botRoster.value)

    private val _modelState = MutableStateFlow(ChatModelState())

    /** Active model catalog, current model/provider, and reasoning effort for this chat. */
    val modelState: StateFlow<ChatModelState> = _modelState.asStateFlow()

    /**
     * The profile's bot picture for the chat's top bar (`profiles.get_asset`,
     * as Bots Home reads it); null when it has none.
     */
    suspend fun botPicture(name: String): ByteArray? = try {
        connection.botAvatar(name)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** The bot roster @mentions resolve against, read when the chat opens. */
    @Volatile private var mentionRoster: List<app.conduit.android.proto.BotProfile> = emptyList()
    @Volatile private var liveRosterLoaded: Boolean = false
    @Volatile private var liveModelCatalogLoaded: Boolean = false

    private data class PendingSessionModel(val provider: String, val model: String, val prevProvider: String, val prevModel: String, val prevKnown: Boolean, val dashboardId: String?)
    private data class PendingSessionReasoning(val effort: String, val prevEffort: String, val prevKnown: Boolean)
    @Volatile private var sessionModelKnown: Boolean = false
    @Volatile private var sessionReasoningKnown: Boolean = false
    @Volatile private var pendingSessionModel: PendingSessionModel? = null
    @Volatile private var pendingSessionReasoning: PendingSessionReasoning? = null

    init {
        val cachedBots = cacheDashboard?.takeIf { it.isNotBlank() }?.let { cache?.loadBots(it)?.bots }.orEmpty()
        if (cachedBots.isNotEmpty()) {
            mentionRoster = cachedBots
            _botRoster.value = cachedBots
            seedModelFromRoster(cachedBots)
        }
        loadMentionRoster()
        // A chat handed over already open has nothing to wait on; the stored
        // route's [load] answers when its resume is done.
        DiagLog.beginChat(owner = this)
        HeldSends.showing(this, heldKey)
        if (source == null) {
            markDiagRunning(initialBusy)
            openedChat.complete(true)
        }
        // when a nav source is supplied, the VM calls resume / createSession itself
        source?.let { src -> viewModelScope.launch { load(src) } }
        // collect connection.events; apply ChatReducer.reduce(state, ids, event)
        viewModelScope.launch {
            connection.events.collect { event -> onEvent(event) }
        }
        // on reconnected -> resume again + REPLACE messages (no duplicates)
        viewModelScope.launch {
            connection.reconnected.collect { onReconnected() }
        }
        // reflect background outbox delivery/failure updates immediately in an open chat
        HeldSends.registerObserver(this) {
            viewModelScope.launch(Dispatchers.Main) { syncHeldRowsFromStore() }
        }
        viewModelScope.launch { loadSlashCommands() }
        viewModelScope.launch { loadBusyInputMode() }
        loadModelCatalog(force = false)
        // A review card reads its rounds from this chat's Hermes, as iOS
        // installs its reader (`AppState+Boards.swift:212-219`).
        ReviewRounds.shared.read = { id, round -> readReviewRound(id, round) }
        // Held sends outlive the screen: show them again when the chat reopens.
        restoreHeldRows()
        // The title, pin and Done mark come from the list's row for this chat.
        viewModelScope.launch { loadSessionRow() }
        // Show reply speed: each reply's tokens per second, read when a turn ends.
        viewModelScope.launch { readReplySpeeds() }
        // A compression outlives the screen that started it.
        followCompressions()
    }

    // Show reply speed (iOS `ReplySpeedReader` and `ReplySpeeds`): the speeds
    // read for this chat, while Settings > Chat > Show reply speed is on.
    /**
     * Reads the speeds when the chat opens and each time a turn ends, as iOS
     * `ReplySpeedReader` does (a task keyed on the chat, busy and the
     * setting). A new turn drops the last read's newest speed, since its
     * reply isn't the one that turn measured; a failed read keeps the saved
     * rows' speeds and never an earlier turn's on the newest reply.
     */
    private suspend fun readReplySpeeds() {
        combine(ReplySpeedSetting.enabled, state) { enabled, chat ->
            Triple(enabled, chat.busy, chat.messages.size)
        }.distinctUntilChanged().collectLatest { (enabled, busy, _) ->
            if (!enabled) {
                _replySpeeds.value = null
                return@collectLatest
            }
            if (busy) {
                _replySpeeds.update { it?.withoutUnsaved() }
                return@collectLatest
            }
            val target = ids.stored.takeIf { it.isNotBlank() } ?: ids.live ?: return@collectLatest
            val read = try {
                connection.replySpeeds(target, activeProfile)
            } catch (t: CancellationException) {
                throw t
            } catch (_: Throwable) {
                null
            }
            _replySpeeds.update { read ?: it?.withoutUnsaved() }
        }
    }

    private suspend fun load(src: ChatSource) {
        var opened = false
        val wasOpening = opening
        // A notification tap's inline approval, taken once for the chat its
        // route opened (#145); null for every ordinary open.
        var waitingOpen: WaitingChatOpen? = null
        var resumeNotFoundExhausted = false
        try {
            withResumeGap {
                when (src) {
                    is ChatSource.Stored -> {
                        waitingOpen = WaitingApprovalHandoff.take(src.stored)
                        // session.resume (with the tap's alternate ids, #145).
                        // When every id answers `not_found` but the tap
                        // carried the approval itself, draw its card here so
                        // it can still be answered through
                        // `POST /waiting/approval`.
                        val resumed = try {
                            resumeStored(src.stored, src.profile)
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            val rpc = t as? RpcError
                            if (rpc == null || !TapChat.isNotFound(rpc)) throw t
                            resumeNotFoundExhausted = true
                            val inline = waitingOpen?.approval ?: throw t
                            markDiagRunning(false)
                            applyImmediate {
                                it.copy(busy = false, streaming = false, error = null, approval = inline)
                            }
                            null
                        }
                        if (resumed != null) {
                            silenceFilter.reset()
                            applyResolvedIds(resumed.ids)
                            hasResumed = true
                            _folder.value = resumed.cwd
                            seedContext(resumed)
                            val merged = mergeStoredNotes(sanitizeSilenceMarkers(resumed.messages))
                            markDiagRunning(resumed.running)
                            applyImmediate {
                                val seeded = it.copy(
                                    messages = mergeLocalSlashNotes(it.messages, merged, includeNotices = cache == null),
                                    busy = resumed.running,
                                    streaming = false,
                                    error = null,
                                    // A resume that lists no approval of its
                                    // own keeps a tap's inline one (the Bot
                                    // Chat a workstream tap lands on, #145).
                                    approval = resumed.approval ?: waitingOpen?.approval,
                                )
                                // Pending questions and private-input prompts land after the
                                // turn that asked them, as live requests would have put them.
                                seedPendingPrompts(seeded, resumed, previousMessages = it.messages)
                            }
                            notifyResumeSettled(resumed)
                        }
                    }
                    is ChatSource.New -> {
                        // session.create -> ChatIds; empty transcript. From a project's page it
                        // starts in the project's folder (iOS `createNewSession(cwd:inProfile:)`).
                        val newIds = when {
                            !src.cwd.isNullOrBlank() -> connection.createSessionIn(src.cwd, src.profile)
                            !src.profile.isNullOrBlank() -> connection.createSession(src.profile)
                            else -> connection.createSession()
                        }
                        applyResolvedIds(newIds)
                        applyPendingSessionModel()
                        hasResumed = true
                        _folder.value = src.cwd?.trim()?.takeIf { it.isNotEmpty() }
                        _contextMeter.value = ContextMeter()
                        markDiagRunning(false)
                        applyImmediate { it.copy(messages = emptyList(), busy = false, streaming = false, error = null) }
                    }
                }
            }
            opened = true
        } catch (t: Throwable) {
            if (!isSocketDown(t)) {
                // An approval tap whose every id named no stored session and
                // which carried no decision to draw inline (#145): say what
                // waits and that the way back is the header's back button,
                // rather than a bare refusal over an empty chat.
                val message = if (resumeNotFoundExhausted && waitingOpen?.approvalTap == true) {
                    tr("Hermes is waiting on an approval, but Conduit couldn't open that chat. Go back and try again.")
                } else {
                    dashboardErrorMessage(t)
                }
                applyImmediate { it.copy(error = message) }
            }
        } finally {
            opening = false
            restoreHeldRows()
            _loading.value = false
            openedChat.complete(opened)
        }
        if (opened && wasOpening) {
            val typed = HeldSends.all(heldKey)
                .takeWhile { it.status == OutboxStatus.Pending && !it.possiblySent }
                .filterNot { it.id in heldBeforeOpen }
            if (typed.isNotEmpty()) {
                applyImmediate { it.copy(busy = true) }
                deliverHeld(typed, ids.live ?: ids.stored)
            }
        }
        if (opened && source is ChatSource.Stored) {
            // Opening the chat reads it: Hermes' shared watermark is cleared
            // so Desktop and other phones see it read (docs/protocol/plan2.md
            // §12). A host without the write just answers an error here.
            markOpenedRead()
        }
        if (opened) {
            cacheTranscript()
            loadSessionRow()
        }
    }

    private data class CompletedReply(val stored: String, val id: String, val text: String)
    private var completedReply: CompletedReply? = null

    internal fun replyVisible(reply: ChatMessage) {
        val current = _source.value
        val tail = current.messages.replyAtEnd() ?: return
        if (!onScreen || current.busy || current.streaming || heldKey in Compressions.running.value ||
            completedReply != CompletedReply(ids.stored, reply.id, reply.text) ||
            tail.id != reply.id || tail.text != reply.text ||
            activeProfile != cacheProfile || connection.savedCredentials()?.baseUrl != cacheDashboard
        ) return
        completedReply = null
        markOpenedRead()
    }

    /** `PATCH /api/sessions/{id} {unread:false}`, ignored when the host refuses it. */
    private fun markOpenedRead() {
        val stored = ids.stored.takeIf { it.isNotBlank() } ?: return
        val profile = activeProfile
        val key = heldKey
        viewModelScope.launch {
            // Not while this chat compresses: the read mark is a session
            // mutation that bumps the chat's revision, and the compression's
            // commit is fenced on the revision it started from, so reopening
            // the chat mid-run threw the whole summary away
            // (revision_conflict). The mark goes out once the run is over.
            Compressions.running.first { key !in it }
            runCatching { connection.setUnread(stored, unread = false, profile = profile) }
        }
    }

    /**
     * Runs a resume and the seeding of its answer, holding the turn-state
     * edges the gateway writes meanwhile. Hermes persists a reply's last words
     * and then emits `message.complete`; an event written between the resume
     * answer and this phone applying it would otherwise be dropped (this chat
     * has no live id yet) or overwritten by the seeded snapshot, leaving a
     * finished turn looking busy. Held edges are applied after the seed, in
     * order.
     */
    private suspend fun withResumeGap(block: suspend () -> Unit) {
        resumesInFlight++
        try {
            block()
        } finally {
            resumesInFlight--
            if (resumesInFlight == 0) drainResumeEdges()
        }
    }

    private fun drainResumeEdges() {
        if (resumeEdges.isEmpty()) return
        val held = resumeEdges.toList()
        resumeEdges.clear()
        held.forEach { edge -> applyStreamEvent(edge) }
        scheduleThrottledPublish()
    }

    // --- slash commands ---

    /** `commands.catalog`; a failure keeps Conduit's built-in commands. */
    private suspend fun loadSlashCommands() {
        try {
            val catalog = connection.slashCatalog(ids.live ?: ids.stored.takeIf { it.isNotBlank() })
            if (catalog.commands.isNotEmpty()) {
                _slashCommands.value = catalog.commands
                slashSubcommands = catalog.subcommands
                refreshSuggestions(_composer.value)
            }
        } catch (_: Throwable) {
            // Non-fatal: keep the built-ins so the list still shows.
        }
    }

    /** A suggestion row picked: its command goes in the composer, cursor after it. */
    fun pickSuggestion(command: SlashCommand) {
        setComposer("/${command.name} ")
    }

    /** The profile's busy mode: `config.set {key:"busy", value:"status"}`, as iOS (HermesClient.swift:3650). */
    private suspend fun loadBusyInputMode() {
        _busyInputMode.value = try {
            connection.busyInputMode()
        } catch (_: Throwable) {
            // A host that can't answer keeps Interrupt, Hermes' own default.
            BusyInputMode.Interrupt
        }
    }

    // --- composer ---

    fun onComposerChange(text: String) = setComposer(text)

    private fun setComposer(text: String) {
        runningInboxCheckJob?.cancel()
        runningInboxCheckJob = null
        _composer.value = text
        refreshSuggestions(text)
    }

    private fun refreshSuggestions(text: String) {
        _slashSuggestions.value = SlashSuggest.suggestions(text, _slashCommands.value, slashSubcommands)
        _mentionSuggestions.value = app.conduit.android.data.MentionAutocomplete.suggestions(text, mentionRoster, cacheProfile)
    }

    // --- quote ---

    /**
     * Quote puts the message's words in the composer as a Markdown blockquote
     * (iOS `ChatQuote.blockquote` + `inserting`), ready for a reply underneath.
     * iOS uses this for selected text and for Quote on your own message.
     */
    fun quote(text: String) {
        val quote = ChatQuote.blockquote(text)
        if (quote.isEmpty()) return
        setComposer(ChatQuote.inserting(quote, _composer.value))
    }

    /**
     * Edit and resend puts a sent message's own words back in the composer,
     * ready to be changed and sent again. Nothing is deleted.
     */
    fun editAndResend(text: String) {
        if (text.isBlank()) return
        setComposer(text)
    }

    /**
     * Quote under a reply (iOS `replyInComposer`, AppState+Composer.swift:48):
     * the whole reply is attached to the next message, shown as a removable
     * "Replying to…" chip instead of pasting `> ` lines.
     */
    fun replyTo(text: String) {
        if (text.isBlank()) return
        _replyReference.value = ComposerReplyReference(authorName = resolvedAgentName(), text = text)
    }

    /** The chip's ×: the reply no longer travels with the next message. */
    fun clearReply() {
        _replyReference.value = null
    }

    /** A picked, captured or pasted file joins the composer's strip. */
    fun addAttachment(attachment: Attachment) {
        runningInboxCheckJob?.cancel()
        runningInboxCheckJob = null
        _attachments.value = _attachments.value + attachment
        applyImmediate { it.copy(error = null) }
    }

    /** The chip's ×: the file leaves the strip and its staged copy goes. */
    fun removeAttachment(id: String) {
        val attachment = _attachments.value.firstOrNull { it.id == id } ?: return
        runningInboxCheckJob?.cancel()
        runningInboxCheckJob = null
        AttachmentStaging.delete(attachment)
        _attachments.value = _attachments.value.filterNot { it.id == id }
    }

    /** A file that couldn't be staged says why in the composer's error line. */
    fun attachmentFailed(message: String) {
        applyImmediate { it.copy(error = message) }
    }

    /** A photo from a call's Camera waits on this chat for its next turn; false when the chat has no session yet. */
    fun addVoicePhoto(photo: Attachment): Boolean {
        val store = screenQuestions ?: return false
        val sessions = trackedSessionIds()
        val sessionId = ids.stored.ifBlank { sessions.firstOrNull() } ?: return false
        store.setPending(photo, sessionId, dashboardIdProvider(), SharedPictureKind.PHOTO, sessions)
        return true
    }

    /** Discards this chat's pending screenshot and deletes its staged file. */
    fun discardPendingScreenshot() {
        screenQuestions?.discardPending(trackedSessionIds(), dashboardIdProvider())
    }

    /**
     * Moves this chat's pending screenshot (and any typed [carryingText]) to a brand-new chat.
     * Restores the screenshot and reports an error if creating the new chat fails.
     */
    suspend fun moveComposerScreenshotToNewChat(
        carryingText: String = _composer.value,
        onCreated: ((String) -> Unit)? = null,
    ): Boolean {
        val store = screenQuestions ?: return false
        val newId = moveVoiceScreenshotToNewChat() ?: return false
        if (carryingText.isNotEmpty()) setComposer("")
        store.requestHandoff(
            ScreenQuestionChatHandoff(
                sessionId = newId,
                prefillText = carryingText.takeIf { it.isNotEmpty() },
                focusComposer = true,
            ),
        )
        if (onCreated != null) onCreated(newId) else _openChat.tryEmit(newId)
        return true
    }

    /**
     * Moves this chat's pending screenshot to a brand-new chat; returns the new session id
     * on success, or null after restoring the screenshot and setting an error on failure.
     */
    suspend fun moveVoiceScreenshotToNewChat(): String? {
        val store = screenQuestions ?: return null
        val errorMsg = tr("Hermes could not start a new chat, so the screenshot is still in this one.")
        if (connection.state.value != SocketState.Open) {
            applyImmediate { it.copy(error = errorMsg) }
            return null
        }
        val previousIds = trackedSessionIds()
        val entry = store.takePendingEntry(previousIds, dashboardIdProvider()) ?: return null
        val created = try {
            connection.createSession()
        } catch (t: CancellationException) {
            store.restorePending(entry, previousIds)
            throw t
        } catch (_: Throwable) {
            null
        }
        val newId = created?.stored?.ifBlank { created.live.orEmpty() }.orEmpty()
        if (newId.isEmpty()) {
            store.restorePending(entry, previousIds)
            applyImmediate { it.copy(error = errorMsg) }
            return null
        }
        store.setPending(entry.attachment, newId, entry.dashboardId, entry.kind, listOfNotNull(created?.live, created?.stored))
        return newId
    }

    private fun referenceFor(
        draft: String,
        hasAttachments: Boolean = _attachments.value.isNotEmpty(),
    ): ComposerReplyReference? =
        _replyReference.value?.takeIf { ComposerReplyReference.appliesToDraft(draft, hasAttachments) }

    // --- send / queue / steer / stop / approval ---

    /**
     * A typed message. A slash command runs on Hermes (`slash.exec`); any
     * other text is sent, or held locally while the socket is down, carrying
     * the attached reply and any pending screenshot when present.
     *
     * `ChatReducer.userSent`, clear composer immediately, then
     * `connection.send(ids.live ?: ids.stored, text)`. On failure set
     * `state.error` and keep the text in the composer. [spoken]: said rather
     * than typed; [voiceTurn] marks Classic voice only.
     */
    fun send(text: String, voiceTurn: Boolean = false, spoken: Boolean = voiceTurn) {
        val slash = Parse.parseSlashCommand(text)
        if (slash != null) {
            // A slash command runs as typed: the reply and any pending screenshot stay waiting.
            // As iOS, a submitted draft's staged files do not go with it.
            app.conduit.android.location.LocationHooks.messageSent?.invoke()
            _attachments.value.forEach { AttachmentStaging.delete(it) }
            _attachments.value = emptyList()
            DiagTraces.send.note(composerTap, "Slash command")
            runSlash(slash)
            return
        }
        val composerAttachments = _attachments.value
        val pendingEntry = screenQuestions?.takePendingEntry(trackedSessionIds(), dashboardIdProvider())
        val allAttachments = listOfNotNull(pendingEntry?.attachment) + composerAttachments
        if (text.isBlank() && allAttachments.isEmpty()) return
        // Location while talking to Hermes (Settings > Location): a fix goes along when it is on.
        app.conduit.android.location.LocationHooks.messageSent?.invoke()
        val reference = referenceFor(text, hasAttachments = allAttachments.isNotEmpty())
        // @mentions of bots: the words go unchanged plus a note that names whom each tag means (iOS `BotMentions`).
        val mentioned = BotMentions.middlewareAnnotation(text, mentionRoster, cacheProfile) ?: text
        // Asking for a mini app: the ```conduit-app guide goes along, hidden from the bubble.
        val guided = withMiniAppGuidance(mentioned)
        val outbound = reference?.outboundText(guided, allAttachments.isNotEmpty()) ?: guided
        if (allAttachments.isNotEmpty()) {
            sendWithAttachments(text, outbound, HeldSendMode.Send, reference, composerAttachments, pendingEntry, voiceTurn = voiceTurn, spoken = spoken)
            return
        }
        sendOrHold(text, outbound, HeldSendMode.Send, reference, voiceTurn = voiceTurn, spoken = spoken)
    }

    /** [text] plus the mini app guide when it asks for or tweaks an app (see [MiniAppGuidance]). */
    private fun withMiniAppGuidance(text: String): String =
        MiniAppGuidance.middlewareAnnotation(
            text,
            dashboardIdProvider(),
            chatHasMiniApp = MiniAppGuidance.chatContainsMiniApp(_source.value.messages),
        ) ?: text

    private fun loadMentionRoster() {
        viewModelScope.launch {
            try {
                val snapshot = connection.botRoster() ?: return@launch
                mentionRoster = snapshot.bots
                _botRoster.value = mentionRoster
                liveRosterLoaded = true
                seedModelFromRoster(mentionRoster)
                // The roster arrives after the first keystrokes: offer again.
                refreshSuggestions(_composer.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A gateway without Bot Mode has no roster: mentions stay plain text.
            }
        }
    }

    private fun seedModelFromRoster(roster: List<app.conduit.android.proto.BotProfile>) {
        val current = _modelState.value
        if (current.model.isNotBlank()) return
        val bot = matchingBot(roster) ?: return
        val botModel = bot.model?.trim().orEmpty()
        if (botModel.isEmpty()) return
        val botProvider = bot.provider?.trim().orEmpty()
        _modelState.update { state ->
            if (state.model.isNotBlank()) {
                state
            } else {
                state.copy(
                    model = botModel,
                    provider = botProvider.ifBlank { state.provider },
                    providers = modelProvidersIncludingCurrent(
                        state.providers,
                        botModel,
                        botProvider.ifBlank { state.provider },
                    ),
                )
            }
        }
    }

    private fun matchingBot(roster: List<app.conduit.android.proto.BotProfile>): app.conduit.android.proto.BotProfile? {
        val target = activeProfile
        return roster.firstOrNull { it.name.equals(target, ignoreCase = true) }
            ?: if (BotMode.isDefaultProfile(target)) {
                roster.firstOrNull { it.isDefault || BotMode.isDefaultProfile(it.name) }
            } else {
                null
            }
    }

    private fun currentSessionId(): String? =
        ids.live?.trim()?.takeIf { it.isNotEmpty() } ?: ids.stored.trim().takeIf { it.isNotEmpty() }

    private fun resolveProvider(providers: List<ProviderInfo>, explicit: String?, model: String, fallback: String): String {
        val clean = explicit?.trim().orEmpty()
        if (clean.isNotEmpty()) return providers.rowNamed(clean)?.name ?: clean
        val wanted = ProviderInfo.normalized(model)
        if (wanted.isNotEmpty()) {
            providers.rowNamed(fallback)?.takeIf { r -> r.models.any { ProviderInfo.normalized(it.id) == wanted } }?.let { return it.name }
            providers.filter { r -> r.models.any { ProviderInfo.normalized(it.id) == wanted } }.singleOrNull()?.let { return it.name }
        }
        return if (providers.isEmpty()) fallback else ""
    }

    private fun seedSessionRuntime(model: String?, provider: String?, reasoningEffort: String?, fromUsage: Boolean = false) {
        val cleanModel = model?.trim()?.takeIf { it.isNotEmpty() }
        val cleanProvider = provider?.trim()?.takeIf { it.isNotEmpty() }
        val cleanReasoning = reasoningEffort?.trim()?.takeIf { it.isNotEmpty() }
        if (fromUsage && _modelState.value.deferredNote != null) return
        val applyModel = pendingSessionModel == null && (cleanModel != null || cleanProvider != null)
        val applyReasoning = pendingSessionReasoning == null && cleanReasoning != null
        if (!applyModel && !applyReasoning) return
        if (applyModel && cleanModel != null) sessionModelKnown = true
        if (applyReasoning) sessionReasoningKnown = true
        _modelState.update { state ->
            val nextModel = if (applyModel) cleanModel ?: state.model else state.model
            val nextProvider = when {
                !applyModel -> state.provider
                cleanProvider == null && cleanModel != null && cleanModel.equals(state.model.trim(), ignoreCase = true) && state.provider.isNotBlank() ->
                    state.provider
                else -> resolveProvider(state.providers, cleanProvider, nextModel, state.provider)
            }
            state.copy(
                providers = modelProvidersIncludingCurrent(state.providers, nextModel, nextProvider),
                model = nextModel,
                provider = nextProvider,
                reasoning = if (applyReasoning) cleanReasoning else state.reasoning,
            )
        }
    }

    /** Sends a session-scoped model and/or reasoning switch. Returns true if it completed immediately. */
    private suspend fun commitSessionModelChange(
        sessionId: String,
        provider: String?,
        model: String?,
        reasoning: String?,
        confirmed: Boolean,
        pendingModel: PendingSessionModel? = null,
        pendingReasoning: PendingSessionReasoning? = null,
    ): Boolean {
        var deferred = false
        fun revertReasoning(state: ChatModelState): ChatModelState =
            pendingReasoning?.let {
                sessionReasoningKnown = it.prevKnown
                state.copy(reasoning = it.prevEffort)
            } ?: state
        if (model != null) {
            // Read before the request: a session event can change the state while it runs.
            val from = pendingModel?.let { ModelQuickPick(it.prevProvider, it.prevModel) }
                ?: _modelState.value.let { ModelQuickPick(it.provider, it.model) }
            val dashboardId = if (pendingModel != null) pendingModel.dashboardId else dashboardIdProvider()
            val outcome = try {
                connection.setSessionModel(sessionId, provider.orEmpty(), model, confirmed)
            } catch (t: Throwable) {
                if (t !is CancellationException && !isSocketDown(t)) {
                    if (pendingModel != null) {
                        pendingSessionModel = null
                        sessionModelKnown = pendingModel.prevKnown
                    }
                    if (pendingReasoning != null) pendingSessionReasoning = null
                    _modelState.update { state ->
                        val reverted = pendingModel?.let { state.copy(provider = it.prevProvider, model = it.prevModel) } ?: state
                        revertReasoning(reverted)
                    }
                }
                throw t
            }
            if (outcome.confirmRequired) {
                val message = outcome.confirmMessage.ifBlank {
                    if (confirmed) tr("Hermes did not accept the model switch.")
                    else tr("Hermes requires confirmation before using this model.")
                }
                if (pendingModel != null) {
                    pendingSessionModel = null
                    sessionModelKnown = pendingModel.prevKnown
                }
                if (pendingReasoning != null) pendingSessionReasoning = null
                _modelState.update { state ->
                    val reverted = pendingModel?.let { state.copy(provider = it.prevProvider, model = it.prevModel) } ?: state
                    val base = revertReasoning(reverted)
                    base.copy(
                        saving = false,
                        confirmPrompt = if (confirmed) null else ModelConfirmPrompt(provider.orEmpty(), model, reasoning ?: base.reasoning, message),
                        error = if (confirmed) message else null,
                    )
                }
                return false
            }
            pendingSessionModel = null
            sessionModelKnown = true
            val resolvedModel = outcome.model.trim().ifEmpty { model }
            // Before the state update, which makes an open picker read the saved picks again.
            onNotificationEvent(
                ChatNotificationEvent.ModelSwitched(dashboardId, to = ModelQuickPick(provider.orEmpty(), resolvedModel), from = from),
            )
            deferred = outcome.deferred
            val note = if (deferred) trf("Switches to %s when this reply finishes.", resolvedModel) else null
            _modelState.update { state ->
                val resolvedProvider = resolveProvider(state.providers, provider, resolvedModel, state.provider)
                state.copy(
                    providers = modelProvidersIncludingCurrent(state.providers, resolvedModel, resolvedProvider),
                    provider = resolvedProvider,
                    model = resolvedModel,
                    saving = reasoning != null,
                    error = null,
                    confirmPrompt = null,
                    deferredNote = note,
                )
            }
        }
        if (reasoning != null) {
            try {
                connection.setSessionReasoning(sessionId, reasoning)
            } catch (t: Throwable) {
                if (t !is CancellationException && !isSocketDown(t) && pendingReasoning != null) {
                    pendingSessionReasoning = null
                    _modelState.update(::revertReasoning)
                }
                throw t
            }
            pendingSessionReasoning = null
            sessionReasoningKnown = true
            _modelState.update { it.copy(reasoning = reasoning, saving = false, error = null) }
        }
        return !deferred
    }

    private suspend fun applyPendingSessionModel() {
        val sessionId = currentSessionId() ?: return
        val pendingModel = pendingSessionModel
        val pendingReasoning = pendingSessionReasoning
        if (pendingModel == null && pendingReasoning == null) return
        _modelState.update { it.copy(saving = true, error = null) }
        try {
            commitSessionModelChange(
                sessionId, pendingModel?.provider, pendingModel?.model, pendingReasoning?.effort,
                confirmed = false, pendingModel = pendingModel, pendingReasoning = pendingReasoning,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (!isSocketDown(t)) {
                _modelState.update { it.copy(saving = false, error = dashboardErrorMessage(t)) }
            }
        } finally {
            if (_modelState.value.saving) _modelState.update { it.copy(saving = false) }
        }
    }

    /**
     * Loads the gateway's provider/model catalog and falls back to the profile default
     * only when the session hasn't reported its own. When [force] is false, failures stay silent.
     */
    fun loadModelCatalog(force: Boolean = true) {
        viewModelScope.launch {
            if (force) {
                _modelState.update { it.copy(loading = true, error = null) }
            }
            try {
                val defaults = connection.modelDefaults()
                if (defaults != null) liveModelCatalogLoaded = true
                val isSeparateBot = !activeProfile.equals(profile, ignoreCase = true)
                val botDetails = if (isSeparateBot) {
                    try {
                        connection.botManager()?.describe(activeProfile)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
                val rosterBot = matchingBot(_botRoster.value)
                val defaultSel = defaults?.selection
                val resolvedProvider = when {
                    isSeparateBot -> botDetails?.provider?.trim().orEmpty()
                        .ifEmpty { rosterBot?.provider?.trim().orEmpty() }
                        .ifEmpty { defaultSel?.first.orEmpty() }
                    else -> defaultSel?.first.orEmpty()
                        .ifEmpty { rosterBot?.provider?.trim().orEmpty() }
                }
                val resolvedModel = when {
                    isSeparateBot -> botDetails?.model?.trim().orEmpty()
                        .ifEmpty { rosterBot?.model?.trim().orEmpty() }
                        .ifEmpty { defaultSel?.second.orEmpty() }
                    else -> defaultSel?.second.orEmpty()
                        .ifEmpty { rosterBot?.model?.trim().orEmpty() }
                }
                val resolvedReasoning = defaults?.reasoning?.trim().orEmpty()
                    .ifEmpty { _modelState.value.reasoning }
                val rawProviders = defaults?.providers ?: _modelState.value.providers
                _modelState.update { state ->
                    val keepSession = sessionModelKnown && state.model.isNotBlank()
                    val finalModel = if (keepSession) state.model else resolvedModel.ifEmpty { state.model }
                    val finalProvider = if (keepSession) {
                        resolveProvider(rawProviders, state.provider, finalModel, resolvedProvider)
                    } else {
                        resolvedProvider.ifEmpty { state.provider }
                    }
                    val providers = modelProvidersIncludingCurrent(rawProviders, finalModel, finalProvider)
                    state.copy(
                        providers = providers,
                        model = finalModel,
                        provider = finalProvider,
                        reasoning = if (sessionReasoningKnown) state.reasoning else resolvedReasoning,
                        loading = false,
                        error = if (force && defaults == null && providers.isEmpty()) {
                            tr("Couldn't load Hermes' model catalog.")
                        } else {
                            null
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _modelState.update { state ->
                    state.copy(
                        loading = false,
                        error = if (force) dashboardErrorMessage(t) else state.error,
                    )
                }
            }
        }
    }

    /** Switches this chat's model (and reasoning effort, if changed) on the open session only. */
    fun selectModel(
        provider: String,
        model: String,
        reasoning: String = _modelState.value.reasoning,
        confirmed: Boolean = false,
        onSuccess: () -> Unit = {},
    ) {
        val current = _modelState.value
        val targetModel = model.trim()
        if (targetModel.isEmpty()) return
        val targetProvider = if (confirmed) {
            provider.trim()
        } else {
            provider.trim()
                .ifEmpty { current.provider.trim() }
                .ifEmpty { current.providers.firstOrNull { it.isCurrent }?.name.orEmpty() }
                .ifEmpty { current.providers.firstOrNull()?.name.orEmpty() }
        }
        val targetReasoning = reasoning.trim().ifEmpty { current.reasoning.ifEmpty { "medium" } }
        val modelChanged = targetModel != current.model.trim() ||
            ProviderInfo.normalized(targetProvider) != ProviderInfo.normalized(current.provider) ||
            pendingSessionModel != null
        val reasoningChanged = !targetReasoning.equals(current.reasoning.trim(), ignoreCase = true) ||
            pendingSessionReasoning != null
        if (!modelChanged && !reasoningChanged && !confirmed) {
            onSuccess()
            return
        }
        val sessionId = currentSessionId()
        if (sessionId == null) {
            if (modelChanged || confirmed) {
                pendingSessionModel = PendingSessionModel(
                    targetProvider, targetModel,
                    pendingSessionModel?.prevProvider ?: current.provider,
                    pendingSessionModel?.prevModel ?: current.model,
                    pendingSessionModel?.prevKnown ?: sessionModelKnown,
                    dashboardIdProvider(),
                )
                sessionModelKnown = true
            }
            if (reasoningChanged) {
                pendingSessionReasoning = PendingSessionReasoning(
                    targetReasoning,
                    pendingSessionReasoning?.prevEffort ?: current.reasoning,
                    pendingSessionReasoning?.prevKnown ?: sessionReasoningKnown,
                )
                sessionReasoningKnown = true
            }
            _modelState.update { state ->
                state.copy(
                    providers = modelProvidersIncludingCurrent(state.providers, targetModel, targetProvider),
                    provider = targetProvider,
                    model = targetModel,
                    reasoning = targetReasoning,
                    saving = false,
                    error = null,
                    confirmPrompt = null,
                    deferredNote = null,
                )
            }
            onSuccess()
            return
        }
        viewModelScope.launch {
            _modelState.update { it.copy(saving = true, error = null, confirmPrompt = null, deferredNote = null) }
            try {
                val done = commitSessionModelChange(
                    sessionId = sessionId,
                    provider = if (modelChanged || confirmed) targetProvider else null,
                    model = if (modelChanged || confirmed) targetModel else null,
                    reasoning = if (reasoningChanged) targetReasoning else null,
                    confirmed = confirmed,
                )
                if (done) onSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _modelState.update { it.copy(saving = false, error = dashboardErrorMessage(t)) }
            }
        }
    }

    /** Updates reasoning effort for this chat only while keeping its current model. */
    fun selectReasoning(reasoning: String) {
        val target = reasoning.trim()
        val current = _modelState.value
        if (target.isEmpty() || (target.equals(current.reasoning.trim(), ignoreCase = true) && pendingSessionReasoning == null)) return
        val sessionId = currentSessionId()
        if (sessionId == null) {
            pendingSessionReasoning = PendingSessionReasoning(
                target,
                pendingSessionReasoning?.prevEffort ?: current.reasoning,
                pendingSessionReasoning?.prevKnown ?: sessionReasoningKnown,
            )
            sessionReasoningKnown = true
            _modelState.update { it.copy(reasoning = target, error = null) }
            return
        }
        viewModelScope.launch {
            _modelState.update { it.copy(saving = true, error = null) }
            try {
                commitSessionModelChange(sessionId, provider = null, model = null, reasoning = target, confirmed = false)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _modelState.update { it.copy(saving = false, error = dashboardErrorMessage(t)) }
            }
        }
    }

    /** Confirms a guarded/expensive model switch that Hermes asked the user to confirm. */
    fun confirmPendingModel(onSuccess: () -> Unit = {}) {
        val pending = _modelState.value.confirmPrompt ?: return
        selectModel(
            provider = pending.provider,
            model = pending.model,
            reasoning = pending.reasoning,
            confirmed = true,
            onSuccess = onSuccess,
        )
    }

    /** Dismisses an expensive-model confirmation prompt without switching. */
    fun dismissModelConfirm() {
        _modelState.update { it.copy(confirmPrompt = null) }
    }

    /** Convenience: send current composer text. */
    fun sendComposer() = forTap(tapped(_composer.value)) { send(_composer.value) }

    /** The Send tap being handled, for the trace of what became of it; null for every other send. */
    private var composerTap: Int? = null

    private fun tapped(text: String): Int = DiagTraces.send.tapped(
        hasText = text.isNotBlank(),
        files = _attachments.value.size,
        screenshot = screenQuestions?.pendingFor(trackedSessionIds(), dashboardIdProvider()) != null,
    )

    private inline fun forTap(tap: Int?, work: () -> Unit) {
        composerTap = tap
        try {
            work()
        } finally {
            composerTap = null
        }
    }

    /**
     * A reply push's Reply (iOS issue 3607) or Bots Home's Ask: its words, sent in this chat as
     * typed, once the chat has finished opening (including a transcript still
     * drawn from the offline copy). A turn already running gets them as the
     * next turn (Queue); they are never read as a slash command, carry no
     * staged files or quote, and leave whatever is in the composer alone.
     * Words that didn't go — the chat failed to open, or the send failed —
     * join the composer above what the person has typed since.
     */
    fun sendNotificationReply(text: String) {
        val words = text.trim()
        if (words.isEmpty()) return
        // The notes a typed message carries for whom it tags and for mini apps.
        fun outbound() = withMiniAppGuidance(BotMentions.middlewareAnnotation(words, mentionRoster, cacheProfile) ?: words)
        viewModelScope.launch {
            val opened = try {
                openedChat.await()
            } catch (t: CancellationException) {
                // The person left before the chat opened: the words wait in the outbox, as typed ones do.
                if (cacheDashboard == null || connection.savedCredentials()?.baseUrl == cacheDashboard) {
                    hold(outbound(), HeldSendMode.Send, draftText = words, clearComposer = false)
                }
                throw t
            }
            if (!opened) {
                keepNotificationReply(words)
                return@launch
            }
            val outbound = outbound()
            val mode = if (_source.value.busy) HeldSendMode.Queue else HeldSendMode.Send
            if (mustHold) {
                // Held like any typed message while the socket is down; the
                // composer keeps what the person typed (the words go above it
                // if the held send fails).
                if (!hold(outbound, mode, draftText = notificationReplyDraft(words), clearComposer = false)) {
                    keepNotificationReply(words)
                }
                return@launch
            }
            val target = ids.live ?: ids.stored.takeIf { it.isNotBlank() }
            if (target == null) {
                keepNotificationReply(words)
                return@launch
            }
            applyImmediate { ChatReducer.userSent(it, outbound) }
            val localId = _source.value.messages.last().id
            val submissionId = UUID.randomUUID().toString()
            try {
                deliver(target, mode, outbound, submissionId = submissionId)
            } catch (t: Throwable) {
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                if (t is RpcSocketClosedException) {
                    // The socket went down under the send: held until a
                    // reconnect can say whether Hermes has it.
                    if (!hold(
                            outbound,
                            mode,
                            possiblySent = !certainlyNotSent(t),
                            existingId = localId,
                            draftText = notificationReplyDraft(words),
                            clearComposer = false,
                            submissionId = submissionId,
                        )
                    ) {
                        keepNotificationReply(words)
                    }
                    return@launch
                }
                applyImmediate { it.copy(error = failureMessage(mode, t), busy = false) }
                keepNotificationReply(words)
            }
        }
    }

    /** A reply's words above what the composer holds now, as iOS restores a failed send. */
    private fun notificationReplyDraft(words: String): String {
        val typed = _composer.value.trim()
        return if (typed.isEmpty()) words else "$words\n\n$typed"
    }

    /** Words that didn't send stay in this chat's composer, joined with what is typed there. */
    private fun keepNotificationReply(words: String) = setComposer(notificationReplyDraft(words))

    /** Queue while a turn runs: `prompt.submit` with `queued: true` (the next turn). */
    fun queue(text: String, spoken: Boolean = false) {
        val composerAttachments = _attachments.value
        val pendingEntry = screenQuestions?.takePendingEntry(trackedSessionIds(), dashboardIdProvider())
        val allAttachments = listOfNotNull(pendingEntry?.attachment) + composerAttachments
        if (text.isBlank() && allAttachments.isEmpty()) return
        val reference = referenceFor(text, hasAttachments = allAttachments.isNotEmpty())
        val guided = withMiniAppGuidance(text)
        val outbound = reference?.outboundText(guided, allAttachments.isNotEmpty()) ?: guided
        if (allAttachments.isNotEmpty()) {
            sendWithAttachments(text, outbound, HeldSendMode.Queue, reference, composerAttachments, pendingEntry, spoken = spoken)
            return
        }
        sendOrHold(text, outbound, HeldSendMode.Queue, reference, spoken = spoken)
    }

    /**
     * Steer the running turn: `session.redirect`. A gateway that rejects the
     * redirect (the turn won the race) gets the text as the next send instead.
     * A socket dropping under either call holds the words, as a send does; a
     * redirect the gateway answered is never replayed blindly.
     */
    fun steer(text: String, spoken: Boolean = false) {
        val composerAttachments = _attachments.value
        val pendingEntry = screenQuestions?.takePendingEntry(trackedSessionIds(), dashboardIdProvider())
        val allAttachments = listOfNotNull(pendingEntry?.attachment) + composerAttachments
        if (text.isBlank() && allAttachments.isEmpty()) return
        val guided = withMiniAppGuidance(text)
        if (allAttachments.isNotEmpty()) {
            val reference = referenceFor(text, hasAttachments = true)
            val outbound = reference?.outboundText(guided, true) ?: guided
            sendWithAttachments(text, outbound, HeldSendMode.Steer, reference, composerAttachments, pendingEntry, spoken = spoken)
            return
        }
        val reference = referenceFor(text)
        val outbound = reference?.outboundText(guided) ?: guided
        val tap = composerTap
        val tappedAt = System.currentTimeMillis()
        if (mustHold) {
            hold(outbound, HeldSendMode.Steer, draftText = text, reference = reference, spoken = spoken, tap = tap)
            return
        }
        _composer.value = ""
        _replyReference.value = null
        refreshSuggestions("")
        val target = ids.live ?: ids.stored
        viewModelScope.launch {
            try {
                flushPendingDetaches(target)
                continueOpenConnection()
                val outcome = connection.redirect(target, outbound)
                if (outcome == RedirectOutcome.Rejected) {
                    val submissionId = UUID.randomUUID().toString()
                    try {
                        submitTurn(target, outbound, submissionId = submissionId, spoken = spoken)
                    } catch (t: Throwable) {
                        if (t is RpcSocketClosedException) {
                            hold(
                                outbound,
                                HeldSendMode.Send,
                                possiblySent = !certainlyNotSent(t),
                                draftText = text,
                                reference = reference,
                                submissionId = submissionId,
                                spoken = spoken,
                                tap = tap,
                            )
                            return@launch
                        }
                        throw t
                    }
                }
                DiagTraces.send.note(tap, "Hermes took it", tappedAt)
                applyImmediate { ChatReducer.userSent(it, outbound) }
            } catch (t: Throwable) {
                DiagTraces.send.note(tap, "Send", tappedAt, t)
                if (t is RpcSocketClosedException) {
                    hold(
                        outbound,
                        HeldSendMode.Steer,
                        possiblySent = !certainlyNotSent(t),
                        draftText = text,
                        reference = reference,
                        spoken = spoken,
                        tap = tap,
                    )
                    return@launch
                }
                if (!isSocketDown(t)) {
                    applyImmediate { it.copy(error = dashboardErrorMessage(t)) }
                }
                _composer.value = text                       // keep the text in the composer
                _replyReference.value = reference
                refreshSuggestions(text)
            }
        }
    }

    /**
     * Steer the running turn by one of the busy modes (the action button's
     * long-press choice): Steer redirects, Queue waits as the next turn,
     * Interrupt stops the turn and sends the words as a new one.
     */
    fun submitInMode(text: String, mode: BusyInputMode) = forTap(tapped(text)) {
        val slash = if (_attachments.value.isEmpty()) Parse.parseSlashCommand(text) else null
        DiagTraces.send.note(composerTap, if (slash != null) "Slash command" else "Hermes is busy: ${mode.name}")
        if (slash != null) runSlash(slash) else when (mode) {
            BusyInputMode.Steer -> steer(text)
            BusyInputMode.Queue -> queue(text)
            BusyInputMode.Interrupt -> interruptAndSend(text)
        }
    }

    /**
     * A long-press choice on the action button (iOS `submit(_ choice:)`,
     * ComposerBar.swift:2038): a busy mode, or a side agent that takes the
     * message, quote and all, as its slash command.
     */
    fun submitChoice(text: String, choice: ComposerSendChoice) {
        if (choice is ComposerSendChoice.Mode) {
            submitInMode(text, choice.mode)
            return
        }
        if (text.isBlank()) return
        val slashCommand = choice.slashCommand ?: return
        val reference = referenceFor(text)
        val outbound = reference?.outboundText(text) ?: text
        val command = "/$slashCommand $outbound"
        val slash = Parse.parseSlashCommand(command) ?: return
        _composer.value = ""
        _replyReference.value = null
        refreshSuggestions("")
        DiagTraces.send.note(tapped(text), "Side agent")
        runSlash(slash)
    }

    /** iOS Interrupt (`AppState+Steering.swift:91`): stop the running turn, then send. */
    private fun interruptAndSend(text: String) {
        val composerAttachments = _attachments.value
        val pendingEntry = screenQuestions?.takePendingEntry(trackedSessionIds(), dashboardIdProvider())
        val allAttachments = listOfNotNull(pendingEntry?.attachment) + composerAttachments
        if (text.isBlank() && allAttachments.isEmpty()) return
        val guided = withMiniAppGuidance(text)
        if (allAttachments.isNotEmpty()) {
            val reference = referenceFor(text, hasAttachments = true)
            val outbound = reference?.outboundText(guided, true) ?: guided
            sendWithAttachments(text, outbound, HeldSendMode.Interrupt, reference, composerAttachments, pendingEntry)
            return
        }
        val reference = referenceFor(text)
        val outbound = reference?.outboundText(guided) ?: guided
        val tap = composerTap
        val tappedAt = System.currentTimeMillis()
        if (mustHold) {
            hold(outbound, HeldSendMode.Interrupt, draftText = text, reference = reference, tap = tap)
            return
        }
        _composer.value = ""
        _replyReference.value = null
        refreshSuggestions("")
        val target = ids.live ?: ids.stored
        viewModelScope.launch {
            try {
                flushPendingDetaches(target)
                connection.interrupt(target)
                val submissionId = UUID.randomUUID().toString()
                try {
                    submitTurn(target, outbound, submissionId = submissionId)
                } catch (t: Throwable) {
                    if (t is RpcSocketClosedException) {
                        hold(
                            outbound,
                            HeldSendMode.Send,
                            possiblySent = !certainlyNotSent(t),
                            draftText = text,
                            reference = reference,
                            submissionId = submissionId,
                            tap = tap,
                        )
                        return@launch
                    }
                    throw t
                }
                DiagTraces.send.note(tap, "Hermes took it", tappedAt)
                applyImmediate { ChatReducer.userSent(it, outbound) }
            } catch (t: Throwable) {
                DiagTraces.send.note(tap, "Send", tappedAt, t)
                if (t is RpcSocketClosedException) {
                    hold(outbound, HeldSendMode.Interrupt, possiblySent = !certainlyNotSent(t), draftText = text, reference = reference, tap = tap)
                    return@launch
                }
                if (!isSocketDown(t)) {
                    applyImmediate { it.copy(error = dashboardErrorMessage(t)) }
                }
                _composer.value = text
                _replyReference.value = reference
                refreshSuggestions(text)
            }
        }
    }

    /**
     * Re-checks `inbox.list` before sending to an Inbox cron run marked running,
     * keeping the draft intact if Hermes would refuse it (`cron_session_read_only`).
     */
    private fun guardRunningInboxSession(mode: HeldSendMode, proceed: () -> Unit): Boolean {
        if (mode != HeldSendMode.Send && mode != HeldSendMode.Queue) return false
        val store = hermesInboxStore ?: return false
        val sessionId = ids.stored.ifBlank { ids.live.orEmpty() }
        if (!store.state.value.isRunningSession(sessionId)) return false
        val tap = composerTap
        DiagTraces.send.note(tap, "Asks whether the scheduled run is over")
        if (runningInboxCheckJob?.isActive == true) return true
        runningInboxCheckJob = viewModelScope.launch {
            store.refresh()
            if (ids.stored.ifBlank { ids.live.orEmpty() } != sessionId) return@launch
            if (store.state.value.isRunningSession(sessionId)) {
                DiagTraces.send.note(tap, "Not sent: the scheduled run isn't over")
                applyImmediate { it.copy(error = tr("This scheduled run is still in progress. You can reply once it finishes.")) }
                return@launch
            }
            forTap(tap, proceed)
        }
        return true
    }

    /**
     * A message with files. Each picture stages with `image.attach_bytes`
     * (the dashboard holds it for this chat's next prompt); every other file
     * stages with `file.attach`, and its `@file:` reference goes ahead of the
     * words. Port of iOS `stageAttachments` (`AppState+SendMessage.swift:1140-1230`).
     *
     * The bubble shows the typed words and the files at once; a failed stage
     * takes back the pictures it staged, removes the row and puts the draft
     * and its files back in the composer.
     */
    /**
     * Sends [attachment] for a single submission owned by the caller (e.g. an opted-in assistant
     * screenshot). Never mutates the composer draft or restores the file into composer attachments
     * on failure; deletes the staged file if delivery fails and reports delivery via [onComplete].
     */
    internal fun sendWithOneShotAttachment(
        text: String,
        attachment: Attachment,
        spoken: Boolean = false,
        onComplete: (Boolean) -> Unit = {},
    ) {
        val mentioned = BotMentions.middlewareAnnotation(text, mentionRoster, cacheProfile) ?: text
        sendWithAttachments(
            draft = text,
            outbound = mentioned,
            mode = HeldSendMode.Send,
            reference = null,
            attachments = listOf(attachment),
            spoken = spoken,
            restoreOnFailure = false,
            deleteOnFailure = true,
            onDelivered = onComplete,
        )
    }

    private fun sendWithAttachments(
        draft: String,
        outbound: String,
        mode: HeldSendMode,
        reference: ComposerReplyReference?,
        attachments: List<Attachment>,
        pendingScreenshot: PendingScreenshot? = null,
        bypassRunningGuard: Boolean = false,
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
        restoreOnFailure: Boolean = true,
        deleteOnFailure: Boolean = false,
        onDelivered: ((Boolean) -> Unit)? = null,
    ) {
        if (!bypassRunningGuard && guardRunningInboxSession(mode) {
                val retryPending = if (pendingScreenshot != null) {
                    screenQuestions?.takePendingEntry(trackedSessionIds(), dashboardIdProvider())
                } else {
                    null
                }
                sendWithAttachments(
                    draft, outbound, mode, reference, attachments, retryPending,
                    bypassRunningGuard = true, voiceTurn = voiceTurn, spoken = spoken,
                    restoreOnFailure = restoreOnFailure,
                    deleteOnFailure = deleteOnFailure,
                    onDelivered = onDelivered,
                )
            }
        ) {
            pendingScreenshot?.let { screenQuestions?.restorePending(it, trackedSessionIds()) }
            return
        }
        val allAttachments = listOfNotNull(pendingScreenshot?.attachment) + attachments
        val tap = composerTap
        val tappedAt = System.currentTimeMillis()
        if (mustHold) {
            DiagTraces.send.note(tap, "Not sent: files can't wait for the connection")
            pendingScreenshot?.let { screenQuestions?.restorePending(it, trackedSessionIds()) }
            if (deleteOnFailure) attachments.forEach { AttachmentStaging.delete(it) }
            applyImmediate {
                it.copy(error = trf("Attachment failed: %s", tr("Gateway connection is unavailable.")))
            }
            onDelivered?.invoke(false)
            return
        }
        val wasBusy = _source.value.busy
        applyImmediate {
            ChatReducer.userSent(it, outbound, attachments = allAttachments)
        }
        val localId = _source.value.messages.last().id
        if (restoreOnFailure) {
            _composer.value = ""
            _replyReference.value = null
            _attachments.value = emptyList()
            refreshSuggestions("")
        }
        val reported = java.util.concurrent.atomic.AtomicBoolean(false)
        val entered = java.util.concurrent.atomic.AtomicBoolean(false)
        fun report(ok: Boolean) {
            if (reported.compareAndSet(false, true)) onDelivered?.invoke(ok)
        }
        val job = viewModelScope.launch {
            entered.set(true)
            var stagedImages: List<String> = emptyList()
            var target = ids.live ?: ids.stored
            try {
                if (target.isBlank()) {
                    openedChat.await()
                    target = ids.live ?: ids.stored
                }
                if (target.isBlank()) {
                    throw IllegalStateException(tr("Gateway connection is unavailable."))
                }
                flushPendingDetaches(target)
                // Reading and re-encoding a file is disk and bitmap work, not
                // the main thread's (iOS does the same detached).
                val staged = withContext(ioDispatcher) { stageUploads(target, allAttachments) }
                stagedImages = staged.imagePaths
                DiagTraces.send.note(tap, "Files uploaded", tappedAt)
                continueOpenConnection()
                deliver(target, mode, AttachmentText.promptText(outbound, staged.fileReferences), staged.imagePaths, voiceTurn = voiceTurn, spoken = spoken)
                DiagTraces.send.note(tap, "Hermes took it", tappedAt)
                report(true)
            } catch (t: Throwable) {
                DiagTraces.send.note(tap, "Send", tappedAt, t)
                val failedDetaches = if (target.isNotBlank()) detachOrRemember(target, stagedImages) else emptyList()
                val baseError = when (t) {
                    is AttachmentTooLarge, is PendingDetachException -> t.message.orEmpty()
                    else -> trf("Attachment failed: %s", reason(t))
                }
                val errorText = if (t !is PendingDetachException && (failedDetaches.isNotEmpty() || hasPendingDetaches(target))) {
                    "$baseError ${tr("Couldn't clear the failed image from the server. Later messages are paused until it clears.")}"
                } else {
                    baseError
                }
                applyImmediate { s ->
                    s.copy(
                        messages = s.messages.filterNot { it.id == localId },
                        error = errorText,
                        busy = wasBusy,
                    )
                }
                if (restoreOnFailure) {
                    // An upload can take minutes: keep what was typed and attached meanwhile.
                    val restored = listOf(draft, _composer.value).filter { it.isNotBlank() }.joinToString("\n")
                    _composer.value = restored
                    _replyReference.value = _replyReference.value ?: reference
                    _attachments.value = attachments + _attachments.value
                    pendingScreenshot?.let { screenQuestions?.restorePending(it, trackedSessionIds()) }
                    refreshSuggestions(restored)
                } else if (deleteOnFailure) {
                    attachments.forEach { AttachmentStaging.delete(it) }
                }
                report(false)
                if (t is CancellationException) throw t
            }
        }
        if (onDelivered != null || deleteOnFailure) {
            job.invokeOnCompletion { cause ->
                if (cause != null) {
                    if (!entered.get() && deleteOnFailure) attachments.forEach { AttachmentStaging.delete(it) }
                    report(false)
                }
            }
        }
    }

    private data class StagedUploads(val fileReferences: List<String>, val imagePaths: List<String>)

    /**
     * Uploads every attachment for one send, in order. A picture Hermes
     * refuses as an image (an extension it doesn't list, or past its image
     * cap) still goes, as a file, and so does one that can't be made to fit
     * a socket frame (a long GIF). Throws on the first file that fails,
     * after taking back the pictures already staged.
     */
    private suspend fun stageUploads(target: String, attachments: List<Attachment>): StagedUploads {
        val references = mutableListOf<String>()
        val images = mutableListOf<String>()
        val limitMegabytes = app.conduit.android.data.ChatDeviceSettings.attachmentLimitMegabytes()
        try {
            for (attachment in attachments) {
                // The file may have grown past the limit since it was staged.
                val file = AttachmentStaging.fileOf(attachment)
                val size = maxOf(attachment.byteCount ?: 0L, file?.length() ?: 0L)
                if (!AttachmentSizeLimit.allows(size, limitMegabytes)) {
                    throw AttachmentTooLarge(AttachmentSizeLimit.tooLargeMessage(listOf(attachment.name), limitMegabytes))
                }
                val prepared = if (attachment.kind == AttachmentKind.Image) AttachmentStaging.preparePicture(attachment) else null
                if (prepared != null) {
                    val base64 = Base64.getEncoder().encodeToString(prepared.bytes)
                    try {
                        val path = connection.attachImage(target, base64, prepared.name)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: throw IllegalStateException(tr("The server didn't return an image path."))
                        images += path
                    } catch (e: RpcError) {
                        if (e.code != 4016 && e.code != 4018) throw e
                        val dataUrl = "data:" + prepared.mimeType + ";base64," + base64
                        connection.attachFile(target, dataUrl, prepared.name)?.let { references += it }
                    }
                } else if (file != null && !AttachmentSizeLimit.allows(file.length(), AttachmentSizeLimit.INLINE_MAXIMUM_MEGABYTES)) {
                    uploadLargeFile(target, file, attachment.name)?.let { references += it }
                } else {
                    val bytes = AttachmentStaging.readBytes(attachment, limitMegabytes)
                        ?: throw IllegalStateException(AttachmentSizeLimit.unreadableMessage(attachment.name))
                    val dataUrl = "data:" + AttachmentTypePolicy.mimeType(attachment.mimeType) +
                        ";base64," + Base64.getEncoder().encodeToString(bytes)
                    connection.attachFile(target, dataUrl, attachment.name)?.let { references += it }
                }
            }
        } catch (t: Throwable) {
            detachOrRemember(target, images)
            throw t
        }
        return StagedUploads(references, images)
    }

    private suspend fun uploadLargeFile(target: String, file: java.io.File, name: String): String? = try {
        connection.uploadFile(target, file, name)
    } catch (e: DashboardHttpException) {
        throw when (e.status) {
            // Often a proxy in front of Hermes: nginx stops at 1 MB unless told otherwise.
            413 -> AttachmentTooLarge(trf("%s is larger than your server takes in one upload. If Hermes is behind a proxy, raise the proxy's upload limit.", name))
            // The folder or the file's name is off limits, not the sign-in: Hermes says which.
            403 -> IllegalStateException(e.detail)
            else -> e
        }
    }

    private fun pendingDetachKeys(target: String): Set<DetachKey> {
        val dashboard = dashboardIdProvider().orEmpty()
        val profileKey = activeProfile.trim().lowercase()
        return trackedSessionIds(target).mapTo(LinkedHashSet()) { DetachKey(dashboard, profileKey, it) }
    }

    private fun hasPendingDetaches(target: String): Boolean =
        PendingImageDetaches.paths(connection, pendingDetachKeys(target)).isNotEmpty()

    /** Attempts `image.detach` for [paths]; keeps any that fail so later prompts cannot pick them up. */
    private suspend fun detachOrRemember(target: String, paths: Collection<String>): List<String> {
        if (paths.isEmpty() || target.isBlank()) return emptyList()
        val liveTarget = ids.live ?: target
        val keys = pendingDetachKeys(target) + pendingDetachKeys(liveTarget)
        val failed = mutableListOf<String>()
        withContext(NonCancellable) {
            for (path in paths) {
                try {
                    connection.detachImage(liveTarget, path)
                    PendingImageDetaches.remove(connection, keys, path)
                } catch (_: Throwable) {
                    PendingImageDetaches.add(connection, keys, path)
                    failed += path
                }
            }
        }
        return failed
    }

    /** Retries pending remote detaches before submitting a prompt; blocks submission if any fail. */
    private suspend fun flushPendingDetaches(target: String) {
        if (target.isBlank()) return
        val liveTarget = ids.live ?: target
        val keys = pendingDetachKeys(target) + pendingDetachKeys(liveTarget)
        val pending = PendingImageDetaches.paths(connection, keys)
        if (pending.isEmpty()) return
        for (path in pending) {
            try {
                connection.detachImage(liveTarget, path)
                PendingImageDetaches.remove(connection, keys, path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RpcSocketClosedException) {
                throw e
            } catch (_: Throwable) {
                throw PendingDetachException()
            }
        }
    }

    private class PendingDetachException :
        IllegalStateException(tr("Couldn't clear a failed image from the server. Try again before sending."))

    private fun sendOrHold(
        draft: String,
        outbound: String,
        mode: HeldSendMode,
        reference: ComposerReplyReference?,
        bypassRunningGuard: Boolean = false,
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
    ) {
        if (!bypassRunningGuard && guardRunningInboxSession(mode) {
                sendOrHold(draft, outbound, mode, reference, bypassRunningGuard = true, voiceTurn = voiceTurn, spoken = spoken)
            }
        ) return
        val tap = composerTap
        val tappedAt = System.currentTimeMillis()
        if (mustHold) {
            hold(outbound, mode, draftText = draft, reference = reference, voiceTurn = voiceTurn, spoken = spoken, tap = tap)
            return
        }
        applyImmediate { ChatReducer.userSent(it, outbound) }   // append user message immediately
        val localId = _source.value.messages.last().id
        _composer.value = ""                                 // clear composer immediately
        _replyReference.value = null
        refreshSuggestions("")
        val target = ids.live ?: ids.stored
        val submissionId = UUID.randomUUID().toString()
        viewModelScope.launch {
            try {
                flushPendingDetaches(target)   // a message this stops must not continue the card
                continueOpenConnection()
                deliver(target, mode, outbound, submissionId = submissionId, voiceTurn = voiceTurn, spoken = spoken)
                DiagTraces.send.note(tap, "Hermes took it", tappedAt)
            } catch (t: Throwable) {
                DiagTraces.send.note(tap, "Send", tappedAt, t)
                if (t is RpcSocketClosedException) {
                    // The socket went down under the send: the row stays, held until
                    // a reconnect can say whether Hermes has it (certainlyNotSent).
                    hold(
                        outbound,
                        mode,
                        possiblySent = !certainlyNotSent(t),
                        existingId = localId,
                        draftText = draft,
                        reference = reference,
                        submissionId = submissionId,
                        voiceTurn = voiceTurn,
                        spoken = spoken,
                        tap = tap,
                    )
                    return@launch
                }
                applyImmediate { s ->
                    if (t is PendingDetachException) {
                        s.copy(messages = s.messages.filterNot { it.id == localId }, error = failureMessage(mode, t), busy = false)
                    } else {
                        s.copy(error = failureMessage(mode, t), busy = false)
                    }
                }
                _composer.value = draft                      // keep the text in the composer
                _replyReference.value = reference
                refreshSuggestions(draft)
            }
        }
    }

    /** One delivery of a message in [mode]: the RPC each composer action names. */
    private suspend fun deliver(target: String, mode: HeldSendMode, text: String, images: List<String> = emptyList(), submissionId: String? = null, voiceTurn: Boolean = false, spoken: Boolean = voiceTurn) {
        when (mode) {
            HeldSendMode.Send -> {
                flushPendingDetaches(target)
                submitTurn(target, text, images, submissionId, voiceTurn, spoken)
            }
            HeldSendMode.Queue -> {
                flushPendingDetaches(target)
                connection.sendQueued(target, text, images, submissionId, voiceTurn, spoken)
            }
            HeldSendMode.Steer -> {
                flushPendingDetaches(target)
                if (connection.redirect(target, text) == RedirectOutcome.Rejected) {
                    submitTurn(target, text, images, submissionId, voiceTurn, spoken)
                }
            }
            HeldSendMode.Interrupt -> {
                flushPendingDetaches(target)
                connection.interrupt(target)
                submitTurn(target, text, images, submissionId, voiceTurn, spoken)
            }
        }
    }

    private suspend fun submitTurn(target: String, text: String, images: List<String> = emptyList(), submissionId: String? = null, voiceTurn: Boolean = false, spoken: Boolean = voiceTurn) {
        onNotificationEvent(ChatNotificationEvent.TurnSubmitting(trackedSessionIds(target)))
        connection.send(target, text, images, submissionId, voiceTurn = voiceTurn, spoken = spoken)
        val linkId = ids.stored.trim().takeIf { it.isNotEmpty() } ?: target
        val chatTitle = _title.value?.trim()?.takeIf { it.isNotEmpty() } ?: tr("Chat")
        onNotificationEvent(
            ChatNotificationEvent.TurnStarted(
                sessionIds = trackedSessionIds(target),
                primaryId = target,
                linkId = linkId,
                title = chatTitle,
                profile = activeProfile,
                profileName = resolvedAgentName(),
            ),
        )
    }

    private fun failureMessage(mode: HeldSendMode, t: Throwable): String {
        if (t is PendingDetachException) return t.message.orEmpty()
        if (mode == HeldSendMode.Queue &&
            t.message.orEmpty().contains("queued", ignoreCase = true)
        ) {
            return QUEUE_UNSUPPORTED
        }
        // iOS: "Failed to send: <the words for the failure>"
        // (AppState+SendMessage showSendFailure); a bare refusal token
        // ("not_found") reads through dashboardErrorMessage's RpcError
        // words, never the token alone.
        return trf("Failed to send: %s", dashboardErrorMessage(t))
    }

    private fun baselineMatchingUserCount(text: String, existingId: String?): Int? {
        val transcriptKnown = hasResumed || source == null || source is ChatSource.New || hasInitialTranscript
        if (!transcriptKnown) return null
        val trimmed = text.trim()
        val existingHeld = HeldSends.all(heldKey)
        val heldIds = existingHeld.mapTo(HashSet()) { it.id }
        val settledCount = _source.value.messages.count { msg ->
            msg.role == Role.User &&
                !msg.pending &&
                msg.sendFailedError == null &&
                msg.id != existingId &&
                msg.id !in heldIds &&
                msg.text.trim() == trimmed
        }
        val earlierQueued = existingHeld.count { it.id != existingId && it.text.trim() == trimmed }
        return settledCount + earlierQueued
    }

    /**
     * Keep a message for this chat until the connection is back ("Sends when
     * connected"): app-wide (it survives the screen), in typed order, and
     * possibly already written when the socket dropped under it.
     * Returns false when durable persistence failed so callers keep the draft intact.
     */
    private fun hold(
        text: String,
        mode: HeldSendMode,
        possiblySent: Boolean = false,
        existingId: String? = null,
        draftText: String? = null,
        reference: ComposerReplyReference? = null,
        clearComposer: Boolean = true,
        submissionId: String = UUID.randomUUID().toString(),
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
        tap: Int? = null,
    ): Boolean {
        retryPendingRekey()
        val held = HeldSends.Held(
            id = existingId ?: "pending-" + UUID.randomUUID(),
            text = text,
            mode = mode,
            voiceTurn = voiceTurn,
            spoken = spoken,
            possiblySent = possiblySent,
            draftText = draftText,
            replyQuote = reference?.text,
            profile = activeProfile,
            dashboard = connection.savedCredentials()?.baseUrl,
            submissionId = submissionId,
            createdAtMs = System.currentTimeMillis(),
            chatTitle = _title.value?.trim()?.takeIf { it.isNotEmpty() },
            botDisplayName = resolvedAgentName().takeIf { it.isNotBlank() },
            dashboardId = dashboardIdProvider(),
            priorMatchingUserCount = baselineMatchingUserCount(text, existingId),
        )
        if (!HeldSends.add(heldKey, held)) {
            if (existingId != null) dropHeldRow(existingId)
            if (clearComposer && draftText != null) {
                _composer.value = draftText
                _replyReference.value = reference
                refreshSuggestions(draftText)
            }
            applyImmediate { it.copy(error = tr("Couldn't save message to send later. Try again."), busy = false) }
            return false
        }
        // A message that waits says why: a reconnect kept quiet after coming
        // back to the app shows from now (iOS `endQuietReturn`,
        // AppState+PendingSend.swift:193).
        connection.endQuietReturn()
        DiagTraces.send.hold(tap, held.id)
        showHeldRow(held, clearBusy = true)
        if (clearComposer) {
            _composer.value = ""
            _replyReference.value = null
            refreshSuggestions("")
        }
        return true
    }

    /** A reopened chat shows the sends another screen left held for it, restoring failed drafts once. */
    private fun restoreHeldRows() {
        val key = heldKey
        if (key.isBlank()) return
        HeldSends.all(key).forEach { held -> showHeldRow(held, clearBusy = false); maybeRestoreFailedDraft(held) }
    }

    /** Reflects background outbox status changes (delivery, failure, eviction, or external retry) into an open chat. */
    private fun syncHeldRowsFromStore() {
        val rekeyed = retryPendingRekey()
        val key = heldKey
        if (key.isBlank()) return
        val entriesById = HeldSends.all(key).associateBy { it.id }
        var changed = false
        val newlyFailed = mutableListOf<HeldSends.Held>()
        val updated = _source.value.messages.mapNotNull { msg ->
            val entry = entriesById[msg.id]
            when {
                entry != null -> {
                    val failedError = entry.failedErrorOrNull()
                    val isPending = failedError == null
                    if (msg.pending != isPending || msg.sendFailedError != failedError) {
                        changed = true
                        if (failedError != null && msg.sendFailedError == null) newlyFailed += entry
                        msg.copy(pending = isPending, sendFailedError = failedError)
                    } else {
                        msg
                    }
                }
                msg.pending || msg.sendFailedError != null -> {
                    changed = true
                    if (HeldSends.wasDelivered(msg.id)) {
                        msg.copy(pending = false, sendFailedError = null)
                    } else {
                        null
                    }
                }
                else -> msg
            }
        }
        if (changed) applyImmediate { it.copy(messages = updated) }
        if (rekeyed) restoreHeldRows()
        newlyFailed.forEach(::maybeRestoreFailedDraft)
    }

    private fun maybeRestoreFailedDraft(held: HeldSends.Held) {
        if (held.status != OutboxStatus.Failed || _composer.value.isNotEmpty() || _replyReference.value != null || restoredFailedDraft?.first == held.id) return
        val draft = held.draftText ?: held.text
        restoredFailedDraft = held.id to draft
        _composer.value = draft
        _replyReference.value = held.replyQuote?.let { ComposerReplyReference(authorName = resolvedAgentName(), text = it) }
        refreshSuggestions(draft)
    }

    /** Show [held] as a pending or failed user row, keeping any row that already has its id. */
    private fun showHeldRow(held: HeldSends.Held, clearBusy: Boolean) {
        val failedError = held.failedErrorOrNull()
        val isPending = failedError == null
        applyImmediate { s ->
            val base = if (s.messages.any { it.id == held.id }) s else ChatReducer.userSent(s, held.text, pending = isPending, localId = held.id)
            base.copy(
                messages = base.messages.map { if (it.id == held.id) it.copy(pending = isPending, sendFailedError = failedError) else it },
                busy = when {
                    clearBusy -> false
                    failedError != null -> s.busy
                    else -> base.busy
                },
            )
        }
    }

    /** Re-queues a failed background outbox row for retry, keeping its submission id. */
    fun retryFailedOutbox(id: String) {
        val key = heldKey.takeIf { it.isNotBlank() } ?: return
        val entry = HeldSends.all(key).firstOrNull { it.id == id && it.status == OutboxStatus.Failed } ?: return
        if (!HeldSends.retry(key, id)) {
            applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again.")) }
            return
        }
        showHeldRow(entry.copy(status = OutboxStatus.Pending, errorMessage = null, possiblySent = false), clearBusy = false)
        if (restoredFailedDraft?.first == id && _composer.value == restoredFailedDraft?.second) {
            _composer.value = ""
            _replyReference.value = null
            refreshSuggestions("")
            restoredFailedDraft = null
        }
        flushPendingHeld()
    }

    /** Removes a failed background outbox row from the transcript and outbox store. */
    fun dismissFailedOutbox(id: String) {
        if (heldKey.isNotBlank() && !HeldSends.remove(heldKey, id, wasDelivered = false)) {
            applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again.")) }
            return
        }
        dropHeldRow(id)
        if (restoredFailedDraft?.first == id) restoredFailedDraft = null
        flushPendingHeld()
    }

    private fun flushPendingHeld() {
        retryPendingRekey()
        if (mustHold) return
        val key = heldKey
        if (key.isNotBlank() && !HeldSends.flushPendingSettlements(key).allPersisted) {
            applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again."), busy = false) }
            return
        }
        val target = currentSessionTarget() ?: return
        val batch = HeldSends.all(key).takeWhile { it.status == OutboxStatus.Pending }
        if (batch.isEmpty()) return
        if (batch.any { it.possiblySent }) {
            onReconnected()
            return
        }
        applyImmediate { it.copy(busy = true) }
        viewModelScope.launch { deliverHeld(batch, target) }
    }

    /** Run a slash command and apply its action (print, send, prefill, or alias; iOS `handleSlashResult`). */
    private fun runSlash(slash: SlashInvocation) {
        var target = currentSessionTarget() ?: return
        _composer.value = ""
        refreshSuggestions("")
        viewModelScope.launch {
            var command = slash.cleaned
            for (depth in 0..MAX_SLASH_ALIAS_DEPTH) {
                val result = try {
                    connection.slashExec(target, command)
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    val msg = if (depth == 0) slashFailure(slash.name, t)
                    else trf("⚠️ Alias target failed: %s", dashboardErrorMessage(t))
                    return@launch appendSlashNote(msg)
                }
                if (depth == MAX_SLASH_ALIAS_DEPTH) return@launch appendSlashNote(tr("⚠️ Too many command aliases."))
                if (result !is SlashExecResult.Alias) {
                    result.printedText?.takeIf { it.isNotBlank() }?.let(::appendSlashNote)
                    when (result) {
                        is SlashExecResult.Send -> if (result.message.isNotBlank()) sendSlashPrompt(result.message)
                        is SlashExecResult.Prefill -> if (!result.message.isNullOrBlank()) setComposer(result.message)
                        else -> Unit
                    }
                    return@launch
                }
                val clean = result.target.trim().trimStart('/').trim().ifEmpty { return@launch }
                command = if (slash.argument.isBlank()) clean else "$clean ${slash.argument}"
                target = currentSessionTarget() ?: target
            }
        }
    }

    private fun currentSessionTarget(): String? = ids.live ?: ids.stored.takeIf { it.isNotBlank() }

    private fun appendSlashNote(text: String) =
        applyImmediate { ChatReducer.systemNote(it, text, "slash-" + UUID.randomUUID()).copy(error = null) }

    /** Submits a `slash.exec` prompt directly without re-parsing as slash or touching the composer. */
    private suspend fun sendSlashPrompt(message: String) {
        val outbound = BotMentions.middlewareAnnotation(message, mentionRoster, cacheProfile) ?: message
        if (mustHold) {
            hold(outbound, HeldSendMode.Send, clearComposer = false)
            return
        }
        val target = currentSessionTarget() ?: return
        val wasBusy = _source.value.busy
        applyImmediate { ChatReducer.userSent(it, outbound) }
        val localId = _source.value.messages.last().id
        val submissionId = UUID.randomUUID().toString()
        try {
            deliver(target, HeldSendMode.Send, outbound, submissionId = submissionId)
        } catch (t: CancellationException) {
            throw t
        } catch (t: RpcSocketClosedException) {
            hold(
                outbound,
                HeldSendMode.Send,
                possiblySent = !certainlyNotSent(t),
                existingId = localId,
                clearComposer = false,
                submissionId = submissionId,
            )
        } catch (t: Throwable) {
            applyImmediate { s ->
                s.copy(messages = s.messages.filterNot { it.id == localId }, error = failureMessage(HeldSendMode.Send, t), busy = wasBusy)
            }
        }
    }

    private fun slashFailure(name: String, t: Throwable): String {
        val rpc = t as? RpcError
        val data = rpc?.data as? JsonObject
        fun field(key: String) = (data?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (rpc?.message == "unsupported_command" || field("reason") == "unsupported_command") {
            val refusal = trf("Hermes doesn't run /%s for Conduit chats.", name)
            val detail = field("detail")?.trim().orEmpty()
            return if (detail.isEmpty()) refusal else "$refusal\n$detail"
        }
        return trf("⚠️ Command failed: %s", reason(t))
    }

    // --- reactions ---

    /**
     * Tapback on a reply: paints at once, then saves with `message.react` and
     * adopts the server's list. Picking the reaction the user already has
     * retracts it; a failed save puts the old list back and says why.
     */
    fun react(messageId: String, emoji: String) {
        val message = _source.value.messages.firstOrNull { it.id == messageId } ?: return
        if (!ChatReducer.canReact(_source.value, message)) return
        val target = ChatReducer.reactionTarget(_source.value, message) ?: return
        val previous = message.reactions
        val picked = MessageReaction
            .applying(emoji, MessageReaction.USER_AUTHOR, previous)
            .firstOrNull { it.isFromUser }
        applyImmediate { ChatReducer.withUserReaction(it, messageId, picked?.emoji) }
        val targetId = ids.live ?: ids.stored
        viewModelScope.launch {
            try {
                val result = connection.react(targetId, target, picked?.emoji)
                applyImmediate { ChatReducer.withReactionResult(it, messageId, result) }
            } catch (t: Throwable) {
                val restored = previous.firstOrNull { it.isFromUser }?.emoji
                applyImmediate {
                    val next = ChatReducer.withUserReaction(it, messageId, restored)
                    if (isSocketDown(t)) next
                    else next.copy(error = trf("Your reaction wasn't saved. %s", reason(t)))
                }
            }
        }
    }

    /** `connection.interrupt(ids.live ?: ids.stored)`. */
    fun stop() {
        val target = ids.live ?: ids.stored
        viewModelScope.launch {
            try {
                connection.interrupt(target)
            } catch (t: Throwable) {
                if (!isSocketDown(t)) {
                    applyImmediate { it.copy(error = dashboardErrorMessage(t)) }
                }
            }
        }
    }

    // --- reply actions (Retry, Branch, Pin reply) ---

    /**
     * Retry the last reply: `session.undo {intent:"retry"}` rewinds the user
     * turn that produced it, the transcript drops those rows, and the same
     * words go out again through the ordinary send path. A turn still running,
     * a message that carried files, or an older reply does nothing.
     */
    fun retry(messageId: String) {
        if (_source.value.busy) {
            applyImmediate { it.copy(error = tr("Wait for the reply to finish")) }
            return
        }
        val messages = _source.value.messages
        val replyIndex = messages.indexOfFirst { it.id == messageId }
        if (replyIndex < 0) return
        // Only the last reply may be retried (iOS hides it on older ones).
        val lastReplyId = messages.lastOrNull { it.role == Role.Assistant && it.clarify == null }?.id
        if (messageId != lastReplyId) return
        val userIndex = (replyIndex - 1 downTo 0).firstOrNull { messages[it].role == Role.User } ?: return
        val userMessage = messages[userIndex]
        if (userMessage.attachments.isNotEmpty()) {
            applyImmediate { it.copy(error = tr("Retry can't resend attached files.")) }
            return
        }
        val text = userMessage.text
        if (text.isBlank()) return
        val target = ids.live ?: ids.stored.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            try {
                connection.retry(target)
                applyImmediate { s -> s.copy(messages = s.messages.take(userIndex), error = null) }
                sendOrHold(text, text, HeldSendMode.Send, reference = null)
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (!isSocketDown(t)) {
                    applyImmediate { it.copy(error = dashboardErrorMessage(t)) }
                }
            }
        }
    }

    /**
     * Branch this chat at a reply: `session.branch` copies the transcript
     * through that reply, then [openChat] asks the screen to open the new chat.
     */
    fun branch(messageId: String) {
        val messages = _source.value.messages
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0) return
        val throughCount = messages.take(index + 1)
            .count { it.role == Role.User || it.role == Role.Assistant }
        val target = ids.live ?: ids.stored.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            try {
                val stored = connection.branchSession(target, throughCount, UUID.randomUUID().toString())
                if (stored.isNotBlank()) _openChat.emit(stored)
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                applyImmediate { it.copy(error = trf("Couldn't branch this chat: %s", reason(t))) }
            }
        }
    }

    /**
     * Answer the pending approval. `choice` in once/session/always/deny.
     *
     * A tap sends once: the card is marked sending before the frame goes, so a
     * second tap can't answer it again. The card clears once Hermes has the
     * answer; a failed send puts it back answerable with why (`HermesClient`
     * `respondToApproval`/`AnswerNotSent`). Nothing is ever answered that the
     * person did not tap.
     */
    fun answerApproval(choice: String) {
        val approval = _source.value.approval ?: return
        if (approval.status != ApprovalStatus.Pending) return
        applyImmediate { ChatReducer.beginApprovalAnswer(it) }
        viewModelScope.launch {
            executeApprovalAnswer(approval, choice)
        }
    }

    /**
     * Answers the pending approval only if it still matches [expected] in every identity field.
     * Returns `true` when answering started, or `false` if the card changed, settled, or disallowed [choice].
     */
    fun answerApproval(expected: Approval, choice: String): Boolean {
        val approval = _source.value.approval ?: return false
        if (
            approval.status != ApprovalStatus.Pending ||
            approval.sessionId != expected.sessionId ||
            approval.executionGeneration != expected.executionGeneration ||
            approval.answerViaWaitingPost != expected.answerViaWaitingPost ||
            !approval.asksSameAs(expected) ||
            (approval.choices != null && choice !in approval.choices)
        ) return false
        applyImmediate { ChatReducer.beginApprovalAnswer(it) }
        viewModelScope.launch {
            executeApprovalAnswer(approval, choice)
        }
        return true
    }

    /**
     * Answers the open chat's pending approval when its [Approval.requestId] matches [requestId],
     * suspending until Hermes accepts or rejects the decision. Returns `true` if answered,
     * `false` if failed, or `null` when this chat does not currently hold that pending approval.
     */
    suspend fun answerMatchingApproval(requestId: String, choice: String): Boolean? {
        val approval = _source.value.approval ?: return null
        if (approval.requestId != requestId || approval.status != ApprovalStatus.Pending) return null
        applyImmediate { ChatReducer.beginApprovalAnswer(it) }
        return executeApprovalAnswer(approval, choice)
    }

    private suspend fun executeApprovalAnswer(approval: Approval, choice: String): Boolean {
        if (approval.answerViaWaitingPost) {
            // Drawn from a push/row because its chat named no resumable
            // session (#145): answered through the host plugin's
            // `POST /waiting/approval`, which knows only once/deny — an
            // approve-side tap ("session"/"always" on the shared card)
            // therefore approves once, never more.
            val postChoice = if (choice == "deny") "deny" else "once"
            val outcome = try {
                connection.answerWaitingApproval(approval, postChoice, activeProfile)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                ApprovalAnswerOutcome.Failed
            }
            applyImmediate { s ->
                val shown = s.approval
                if (shown != null && shown.asksSameAs(approval)) {
                    if (outcome == ApprovalAnswerOutcome.Answered) {
                        s.copy(approval = null)
                    } else {
                        s.copy(
                            approval = shown.copy(status = ApprovalStatus.Pending),
                            error = NotificationActions.notSent(outcome, approve = postChoice != "deny")?.body
                                ?: approvalFailure(IllegalStateException("waiting approval unanswered")),
                        )
                    }
                } else {
                    s
                }
            }
            if (outcome == ApprovalAnswerOutcome.Answered || outcome == ApprovalAnswerOutcome.NotWaiting) {
                onNotificationEvent(
                    ChatNotificationEvent.ApprovalSettled(
                        profile = activeProfile,
                        sessionIds = trackedSessionIds(approval.sessionId),
                        requestId = approval.requestId.takeIf { it.isNotBlank() },
                    ),
                )
            }
            return outcome == ApprovalAnswerOutcome.Answered
        }
        return try {
            // Taken, answered elsewhere (`already_resolved`) or ended
            // (`stale_generation`): nothing waits on the card any more, so
            // it goes without an error or notice, as on iOS. An
            // `approval.settled` that already cleared it leaves nothing to do.
            connection.answerApproval(approval, choice)
            applyImmediate { s ->
                val shown = s.approval
                if (shown != null && shown.asksSameAs(approval)) {
                    s.copy(approval = null)
                } else {
                    s
                }
            }
            onNotificationEvent(
                ChatNotificationEvent.ApprovalSettled(
                    profile = activeProfile,
                    sessionIds = trackedSessionIds(approval.sessionId),
                    requestId = approval.requestId.takeIf { it.isNotBlank() },
                ),
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            applyImmediate { s ->
                val shown = s.approval
                val restored = if (shown != null && shown.asksSameAs(approval)) {
                    shown.copy(status = ApprovalStatus.Pending)
                } else {
                    shown
                }
                s.copy(approval = restored, error = approvalFailure(t))
            }
            false
        }
    }

    /** iOS' words for an answer that did not land (`AppState+Clarify.swift:1688, 1840`). */
    private fun approvalFailure(t: Throwable): String =
        if (t is RpcSocketClosedException) {
            tr("Gateway connection is unavailable.")
        } else {
            tr("Hermes did not accept that decision.")
        }

    // --- preview pages (`::preview`) ---

    /**
     * A `::preview{file="…"}` page's HTML from the host, or null when the
     * file can't be read and its card should show instead (iOS
     * `HTMLPreviewBlock.loadDocument`, `HTMLPreviewBlock.swift:308-373`).
     */
    suspend fun readPreview(path: String): String? = connection.readPreview(path)

    // --- review cards (plan 2, task 2.6) ---

    /**
     * A review card's round from the plugin, with its pages and marks; null
     * when the host has none (iOS `RichReviewLoader.round`,
     * `RichReviewCard.swift:287-310`).
     */
    suspend fun readReviewRound(id: String, round: Int?): JsonObject? = connection.reviewRound(id, round)

    /**
     * Posts a review's marks as a card tap, then sends the user's message
     * about them, as iOS `RichReviewSender.send` does
     * (`RichReviewCardViews.swift:292-321`). True when the host took them.
     */
    suspend fun sendReviewTap(body: JsonObject, message: String): Boolean {
        val named = JsonObject(body + ("sessions" to JsonArray(cardSessions().map(::JsonPrimitive))))
        if (!connection.tapCard(named)) return false
        send(message)
        return true
    }

    /** The chat's ids, which the host files a tap or a tick under (`AppState+Boards.swift:84-86`). */
    private fun cardSessions(): List<String> =
        listOfNotNull(ids.stored, ids.live).filter { it.isNotBlank() }.distinct().take(4)

    /** This chat's checklist ticks, kept on the host. */
    val checklists by lazy {
        ChecklistSync(
            chat = ::cardChat,
            scope = viewModelScope,
            host = { chatStore(ChecklistSync.PATH) },
            onFailed = { t -> applyImmediate { it.copy(error = dashboardErrorMessage(t)) } },
        )
    }

    /** Where this chat's interactive cards keep their state; null while the chat has no id to file it under. */
    fun cardState(): CardStateAccess? = chatStore(CardStateAccess.PATH)?.let(::CardStateAccess)

    /** Reads (null body) or saves what the host keeps for this chat's cards at [path], fixed to the dashboard and chat on screen now. */
    private fun chatStore(path: String): (suspend (JsonObject?) -> JsonObject?)? {
        val sessions = cardSessions()
        val profile = activeProfile
        return connection.currentDashboardRequest()?.takeIf { sessions.isNotEmpty() }?.let { dashboard ->
            { body ->
                if (body == null) {
                    dashboard.request("GET", path, profile, sessions.map { "session" to it }, null)
                } else {
                    dashboard.request(
                        "POST", path, profile, emptyList(),
                        JsonObject(body + ("sessions" to JsonArray(sessions.map(::JsonPrimitive)))),
                    )
                }
            }
        }
    }

    /** Clear the current error. */
    fun clearError() = applyImmediate { it.copy(error = null) }

    // --- context meter and compression (plan 2, task 2.7 slice A) ---

    /**
     * Compress Now's enablement, as the Context sheet's rules
     * (AuxiliaryViews.swift:158-164): not while it already compresses, while
     * a reply runs (Hermes refuses one mid-turn), or while the composer
     * can't act at all (reconnecting, a chat still opening).
     */
    val canCompress: Boolean
        get() = !_contextMeter.value.compressing &&
            !_source.value.busy &&
            connection.state.value == SocketState.Open &&
            !opening

    /**
     * The chat's `/compress`, from where its fullness shows
     * (AuxiliaryViews.swift:129-153): the dedicated `session.compress` RPC,
     * its result written where the chat shows command output, then the
     * window the compression left.
     */
    fun compressNow() {
        if (!canCompress) return
        val target = ids.live ?: ids.stored.takeIf { it.isNotBlank() } ?: return
        // The run belongs to the chat, not this screen ([Compressions]):
        // leaving doesn't cancel it, and its outcome waits for the chat.
        if (Compressions.start(heldKey) { connection.compressSession(target) }) {
            _contextMeter.update { it.copy(compressing = true) }
        }
    }

    /**
     * Follows this chat's compression in [Compressions]: «Compressing…» while
     * one is out (also on a screen opened after it started), and its outcome
     * once the chat has opened. An outcome that finished while no screen of
     * the chat was open is only a note: the resume that opened this screen
     * already read what Hermes kept.
     */
    private fun followCompressions() {
        viewModelScope.launch {
            combine(Compressions.running, resolvedIds) { running, _ -> heldKey.isNotBlank() && heldKey in running }
                .distinctUntilChanged()
                .collect { out -> _contextMeter.update { it.copy(compressing = out) } }
        }
        viewModelScope.launch {
            if (!openedChat.await()) return@launch
            // Finished before this screen opened: what the resume read is newer.
            Compressions.take(heldKey)?.let { applyCompressOutcome(it, adoptTranscript = false) }
            Compressions.outcomes.collect { outcomes ->
                if (heldKey !in outcomes) return@collect
                Compressions.take(heldKey)?.let { applyCompressOutcome(it, adoptTranscript = true) }
            }
        }
    }

    private suspend fun applyCompressOutcome(outcome: Compressions.Outcome, adoptTranscript: Boolean) {
        // `slash-` notes are kept across the transcript replacements a
        // reconnect or reopen does (mergeLocalSlashNotes).
        val id = "slash-compress-" + System.currentTimeMillis()
        when (outcome) {
            is Compressions.Outcome.Finished -> {
                val result = outcome.result
                // A gateway that carries the post-compress history replaces the
                // transcript with it (iOS `adoptCompressedTranscript`,
                // AppState+Compression.swift:459-470), then the record lands
                // under the rows.
                if (adoptTranscript && result.messages.isNotEmpty() && !result.isPending && !result.lockHeld) {
                    val adopted = mergeStoredNotes(result.messages)
                    applyImmediate {
                        it.copy(
                            messages = adopted,
                            streaming = false,
                            busy = false,
                            segmentBase = 0,
                            turnId = null,
                        )
                    }
                }
                result.record?.let { words -> applyImmediate { ChatReducer.systemNote(it, words, id) } }
                if (!result.isPending && !result.lockHeld) refreshContextMeter()
            }
            // The socket dropped with the request out: Hermes runs a manual
            // compression to the end on its side (the mutation is shielded
            // from the request), so this is no failure, only a lost answer.
            // Say so where the answer would have landed.
            Compressions.Outcome.Dropped -> {
                val words = tr("The connection dropped while compressing. Hermes keeps going on the server: reopen the chat in a minute to see the result.")
                applyImmediate { ChatReducer.systemNote(it, "⚠️ $words", id) }
            }
            // As a note, as iOS does (AppState+Compression.swift:131-136): a
            // failure met on reopening the chat stays where the run was asked.
            is Compressions.Outcome.Failed -> {
                val words = trf("⚠️ Compression failed: %s", reason(outcome.error))
                applyImmediate { ChatReducer.systemNote(it, words, id) }
            }
        }
        cacheTranscript()
    }

    /** `session.context_breakdown`, or null when the host can't answer it. */
    suspend fun loadContextBreakdown(): ContextBreakdown? {
        val target = ids.live ?: ids.stored.takeIf { it.isNotBlank() } ?: return null
        val breakdown = try {
            connection.contextBreakdown(target)
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            return null
        }
        // The ring shows what the breakdown measured (iOS
        // `applyContextBreakdown`, AppState+Reconciliation.swift:4155).
        _contextMeter.update {
            it.copy(
                percent = breakdown.resolvedPercent,
                used = breakdown.resolvedUsed,
                max = breakdown.contextMax,
            )
        }
        return breakdown
    }

    /** One chat's tokens and cost from the notifier plugin, for the sheet's Usage card. */
    suspend fun loadSessionUsage(): SessionUsageReadout {
        val target = ids.stored.takeIf { it.isNotBlank() } ?: ids.live ?: return SessionUsageReadout.Failed
        return try {
            connection.sessionUsage(target, activeProfile)
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            SessionUsageReadout.Failed
        }
    }

    /** The window a compression or a fresh crossing left (iOS `refreshContextUsage`). */
    private suspend fun refreshContextMeter() {
        loadContextBreakdown()
    }

    /** A resume or `session.info` snapshot seeds the ring, cache pill, and session model. */
    private fun seedContext(resumed: Resumed) {
        val context = resumed.context
        _contextMeter.update {
            it.copy(
                percent = context?.normalizedPercent ?: it.percent,
                used = context?.used ?: it.used,
                max = context?.max ?: it.max,
                promptCacheWarmUntil = resumed.promptCacheWarmUntil ?: it.promptCacheWarmUntil,
            )
        }
        if (!resumed.running && _modelState.value.deferredNote != null) {
            _modelState.update { it.copy(deferredNote = null) }
        }
        seedSessionRuntime(resumed.model, resumed.provider, resumed.reasoningEffort)
    }

    // --- pictures in replies (plan 2, task 2.3) ---

    /**
     * A reply picture's URL, resolved against the dashboard it came from:
     * an absolute http(s) URL, a bounded `data:` URL, or a path on the
     * dashboard (iOS `BoundedRemoteImage` / gateway media).
     */
    fun pictureUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return ReplyPictures.resolve(raw, baseUrl)
    }

    /** The dashboard's base URL, so a reply picture from another origin can wait for a tap. */
    fun pictureOrigin(): String? = baseUrl

    /** An OkHttp client that signs this dashboard's pictures; null without one. */
    suspend fun pictureClient(): OkHttpClient? = connection.pictureClient()

    /** A picture's bounded bytes, for the viewer's Share and Save. */
    suspend fun pictureBytes(url: String): ByteArray? = connection.readPicture(url)

    /** A gateway file streamed to [destination] past the data-URL bound (a large reply video). */
    suspend fun downloadGatewayFile(path: String, destination: java.io.File): Boolean =
        connection.downloadGatewayFile(path, destination, activeProfile)

    // --- clarify (plan 2, task 2.4) ---

    /** A tap on a choice, or a typed answer: sends it once, then the row reads ANSWERED. */
    fun answerClarify(requestId: String, questionId: String, answer: String) {
        val trimmed = answer.trim()
        if (trimmed.isEmpty()) return
        answerClarifyQuestion(requestId, questionId, trimmed)
    }

    /** Skip: the question goes back blank, which Hermes reads as skipped. */
    fun skipClarify(requestId: String, questionId: String) {
        val activity = clarify(requestId) ?: return
        val question = activity.questions.firstOrNull { it.id == questionId } ?: return
        if (!activity.mayLeaveBlank(question)) return
        answerClarifyQuestion(requestId, questionId, answer = null)
    }

    /** Skip all: every open question of the card that may go blank. */
    fun skipRemainingClarify(requestId: String) {
        val activity = clarify(requestId) ?: return
        if (!activity.offersSkipAll) return
        val sending = activity.questions.filter { it.isAnswerable && activity.mayLeaveBlank(it) }
        if (sending.isEmpty()) return
        applyImmediate { ChatReducer.beginClarifyForm(it, requestId) }
        viewModelScope.launch {
            for (question in sending) sendClarifyAnswer(requestId, question, answer = "")
        }
    }

    /**
     * A form's Send: every field still open goes at once, in question order,
     * blank where the user left one. Never sent twice: the fields are marked
     * sending before the first frame goes (iOS `sendClarifyFields`).
     */
    fun submitClarifyForm(requestId: String, answers: Map<String, String>) {
        val activity = clarify(requestId) ?: return
        if (!activity.isForm || !activity.needsAnswer) return
        if (activity.questions.any { it.status == ClarifyStatus.Submitting }) return
        val sending = activity.questions.filter { it.isAnswerable }
        if (sending.isEmpty()) return
        val wires = sending.associate { it.id to (answers[it.id]?.trim() ?: "") }
        applyImmediate { ChatReducer.beginClarifyForm(it, requestId) }
        viewModelScope.launch {
            for (question in sending) sendClarifyAnswer(requestId, question, wires[question.id] ?: "")
        }
    }

    /** One question's answer; null leaves it blank. */
    private fun answerClarifyQuestion(requestId: String, questionId: String, answer: String?) {
        val activity = clarify(requestId) ?: return
        val question = activity.questions.firstOrNull { it.id == questionId } ?: return
        if (!question.isAnswerable || activity.isExpired) return
        val wire = answer?.let { wireAnswer(question, it) } ?: ""
        applyImmediate { ChatReducer.beginClarifyAnswer(it, requestId, questionId) }
        viewModelScope.launch { sendClarifyAnswer(requestId, question, wire) }
    }

    /**
     * One answer already marked sending. A failure leaves that question
     * answerable again with its reason — never a second send of an answer
     * the gateway already took.
     */
    private suspend fun sendClarifyAnswer(requestId: String, question: ClarifyQuestion, answer: String) {
        try {
            val settled = when (
                val outcome = connection.answerClarify(
                    requestId = requestId,
                    questionId = question.id.takeUnless { question.syntheticId },
                    answer = answer,
                    sessionId = ids.live ?: ids.stored,
                    executionGeneration = clarify(requestId)?.executionGeneration,
                )
            ) {
                is ClarifyOutcome.Accepted -> {
                    applyImmediate {
                        ChatReducer.settleClarifyAnswer(it, requestId, question.id, answer, outcome.remaining)
                    }
                    outcome.remaining?.isEmpty() == true || clarify(requestId)?.hasPendingDecision != true
                }
                ClarifyOutcome.Expired -> {
                    applyImmediate { ChatReducer.expireClarify(it, requestId, reason = null) }
                    true
                }
                // The turn that asked ended: no longer active, not a timeout (iOS `.ended`).
                ClarifyOutcome.Ended -> {
                    applyImmediate { ChatReducer.expireClarify(it, requestId, reason = "ended") }
                    true
                }
                // Not "resolved": that keeps a question still marked sending.
                ClarifyOutcome.AnsweredElsewhere -> {
                    applyImmediate { ChatReducer.expireClarify(it, requestId, reason = "answered_elsewhere") }
                    true
                }
            }
            if (settled) {
                onNotificationEvent(ChatNotificationEvent.ClarifySettled(activeProfile, trackedSessionIds(), requestId))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            applyImmediate {
                ChatReducer.failClarifyAnswer(it, requestId, question.id, clarifyFailure(t))
            }
        }
    }

    /**
     * The wire answer for a multi-select question: a typed custom answer is
     * wrapped as the JSON array the batch parser accepts, as iOS does
     * (`AppState+Clarify.swift:236`). A blank stays empty (skipped).
     */
    private fun wireAnswer(question: ClarifyQuestion, answer: String): String =
        if (question.multiSelect && answer.isNotEmpty() && !ClarifyQuestion.isMultiSelectAnswer(answer)) {
            ClarifyQuestion.multiSelectAnswer(listOf(answer))
        } else {
            answer
        }

    private fun clarify(requestId: String): ClarifyActivity? =
        _source.value.clarifies.firstOrNull { it.requestId == requestId }

    /** The row's words for a failed answer (iOS `AppState+Clarify.swift:290`). */
    private fun clarifyFailure(t: Throwable): String =
        if (t is RpcSocketClosedException) {
            tr("Gateway connection is unavailable.")
        } else {
            tr("Hermes did not accept that answer.")
        }

    // --- private-input prompts (sudo / secret / vault.*) ---

    /** Answers a live private-input card with [value], or skips on null; never stores or logs [value]. */
    fun respondToInputPrompt(requestId: String, value: String?) {
        val current = _source.value.inputPrompts.firstOrNull { it.requestId == requestId } ?: return
        if (!current.isAnswerable) return
        if (current.profile.isNotEmpty() && current.profile != activeProfile) {
            applyImmediate { ChatReducer.expireInputPrompt(it, requestId, reason = null) }
            return
        }
        inFlightInputPrompts[requestId] = null
        applyImmediate { ChatReducer.beginInputPromptAnswer(it, requestId) }
        val sendProfile = activeProfile
        viewModelScope.launch {
            try {
                val error = runCatching { connection.respondToInputPrompt(requestId, value ?: "") }.exceptionOrNull()
                if (error is CancellationException) throw error
                if (sendProfile != activeProfile) {
                    applyImmediate { ChatReducer.expireInputPrompt(it, requestId, reason = null, forceSubmitting = true) }
                    return@launch
                }
                val withdrawn = inFlightInputPrompts.remove(requestId)
                applyImmediate { state ->
                    when {
                        withdrawn != null ->
                            ChatReducer.expireInputPrompt(state, requestId, withdrawn.ifEmpty { null }, forceSubmitting = true)
                        error == null ->
                            ChatReducer.settleInputPromptAnswer(state, requestId, skipped = value == null)
                        else -> ChatReducer.failInputPromptAnswer(
                            state, requestId,
                            if (error is RpcSocketClosedException) tr("Gateway connection is unavailable.")
                            else tr("Hermes did not receive that answer."),
                        )
                    }
                }
            } finally {
                inFlightInputPrompts.remove(requestId)
            }
        }
    }

    // --- connect cards (connection.request) ---

    /** Sends one connect card answer; its buttons then wait for Hermes' next frame. Never stores or logs typed keys. */
    fun answerConnection(opId: String, answer: ConnectionAnswer) {
        fun update(f: (ConnectionActivity) -> ConnectionActivity) = applyImmediate { ChatReducer.updateConnection(it, opId, f) }
        val card = _source.value.connections.firstOrNull { it.opId == opId }?.takeIf { it.needsUser } ?: return
        // Shown before a profile switch: the operation is that profile's.
        if (card.profile.isNotEmpty() && card.profile != activeProfile) return update { it.copy(settled = true) }
        val pageClosed = answer == ConnectionAnswer.PageClosed
        if (!pageClosed) update { it.copy(sentAtSeq = card.seq, failed = false) }
        viewModelScope.launch {
            try {
                connection.answerConnection(opId, ids.live ?: ids.stored, answer)
            } catch (t: Throwable) {
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                // Hermes looks at the account on its own soon anyway.
                if (pageClosed) return@launch
                // Hermes may have stopped waiting: the operation is gone.
                val gone = (t as? RpcError)?.code == UNKNOWN_OPERATION_CODE
                update {
                    // A newer frame or a later answer owns the card now.
                    if (it.sentAtSeq != card.seq) it else it.copy(sentAtSeq = null, settled = gone, failed = !gone)
                }
            }
        }
    }

    /**
     * The turn waits inside an open connect card, so a message sent from the chat behind it continues the
     * card first. A held message or a notification reply doesn't: the user may not have seen the card.
     */
    private fun continueOpenConnection() {
        _source.value.connections.filter { it.needsUser }.forEach { answerConnection(it.opId, ConnectionAnswer.Continue) }
    }

    private fun seedPendingPrompts(
        base: ChatState,
        resumed: Resumed,
        previousMessages: List<ChatMessage> = emptyList(),
    ): ChatState = seedPendingPrompts(base, resumed, activeProfile, inFlightInputPrompts.keys, previousMessages)

    // --- chat management (plan 2, task 2.2) ---

    /**
     * Read this chat's row from the profile's listing (the dashboard's
     * `GET /api/profiles/sessions`, the gateway's `session.list` on an older
     * host): its title, whether it is pinned, and the plugin's Done marks. A
     * failed read leaves what is known (iOS reads the same row from the
     * list's catalog).
     */
    private suspend fun loadSessionRow() {
        val stored = ids.stored.takeIf { it.isNotBlank() } ?: return
        try {
            val rows = connection.sessions()
            // A chat compacted since it was opened is listed under a newer id.
            val row = rows.firstOrNull { it.id == stored || it.id == ids.live } ?: rows.firstOrNull { stored in it.pinIds }
            if (row != null) {
                _listRow.value = row
                _title.value = row.title
                _pinned.value = row.pinned
            }
        } catch (_: Throwable) {
            // The menu keeps its defaults; the chat still opens.
        }
        try {
            val marks = connection.doneIds(activeProfile)
            _done.value = markIds().any { it in marks }
        } catch (_: Throwable) {
            // A host without the plugin: the mark stays as this screen has it.
        }
    }

    /** The ids a Done mark answers to: the chat's stored and live id. */
    private fun markIds(): List<String> = listOfNotNull(
        ids.stored.takeIf { it.isNotBlank() },
        ids.live?.takeIf { it.isNotBlank() },
    ).distinct()

    /**
     * `session.title` from the chat's ⋯ menu (iOS `SessionActionMenuItems`
     * Rename…). The current title, when the list has told it, is what an
     * unchanged draft is compared with.
     */
    fun rename(title: String) {
        val normalized = SessionManagement.normalizedTitle(title, _title.value) ?: return
        val target = ids.live ?: ids.stored
        viewModelScope.launch {
            try {
                _title.value = connection.renameSession(target, normalized)
            } catch (t: Throwable) {
                applyImmediate { it.copy(error = trf("Could not rename this conversation: %s", reason(t))) }
            }
        }
    }

    /**
     * Pin or unpin the chat (`PATCH /api/sessions/{id} {pinned}`). As iOS,
     * the pin stays on the phone when Hermes refuses it, and the notice says
     * so.
     */
    fun togglePin() {
        val target = ids.stored.takeIf { it.isNotBlank() } ?: ids.live ?: return
        val pinned = !_pinned.value
        _pinned.value = pinned
        viewModelScope.launch {
            try {
                connection.setPinned(target, pinned, activeProfile)
            } catch (t: Throwable) {
                val where = if (pinned) "Pinned on this phone only." else "Unpinned on this phone only."
                applyImmediate { it.copy(error = "$where ${reason(t)}") }
            }
        }
    }

    /** Whether the ⋯ menu offers Category: the chat is in the list, and isn't a scheduled run. */
    fun canFile(row: SessionSummary?): Boolean = categoryStore != null && row != null && SessionManagement.canFile(row)

    /** The category the chat is filed under. */
    fun categoryOf(row: SessionSummary): String? = categories.value.name(row.pinIds, row.profile ?: activeProfile)

    /**
     * Files the chat under [name] (null: takes it out). A pinned chat leaves
     * Pinned for its category; returns whether it did, for the notice.
     */
    fun fileChat(row: SessionSummary, name: String?): Boolean {
        val store = categoryStore ?: return false
        store.file(row.pinIds, row.pinId, row.profile ?: activeProfile, name)
        if (name == null || !_pinned.value) return false
        togglePin()
        return true
    }

    fun renameCategory(old: String, new: String) { categoryStore?.rename(old, new) }

    fun deleteCategory(name: String) { categoryStore?.delete(name) }

    /** Mark the chat Done, or open again, through the plugin (`/chats/done`). */
    fun toggleDone() {
        val target = ids.stored.takeIf { it.isNotBlank() } ?: ids.live ?: return
        val done = !_done.value
        _done.value = done
        viewModelScope.launch {
            try {
                val marks = connection.setDone(listOf(target), done, activeProfile)
                if (marks != null) _done.value = markIds().any { it in marks }
            } catch (_: Throwable) {
                // As iOS: a refused mark is put back by the next read, silently.
                _done.value = !done
            }
        }
    }

    /** Archive the chat (`PATCH … {archived:true}`); the screen then leaves it. */
    fun archive() {
        val target = ids.stored.takeIf { it.isNotBlank() } ?: ids.live ?: return
        val wasPinned = _pinned.value
        viewModelScope.launch {
            try {
                connection.setArchived(target, archived = true, profile = activeProfile)
                if (wasPinned) {
                    runCatching { connection.setPinned(target, pinned = false, profile = activeProfile) }
                }
                onNotificationEvent(ChatNotificationEvent.ChatRemoved(activeProfile, trackedSessionIds()))
                _closed.value = true
            } catch (t: Throwable) {
                applyImmediate { it.copy(error = trf("Could not archive this conversation: %s", reason(t))) }
            }
        }
    }

    /** Delete the chat for good (`DELETE /api/sessions/{id}`); the caller asks first. */
    fun delete() {
        val target = ids.stored.takeIf { it.isNotBlank() } ?: ids.live ?: return
        val dashboard = categoryStore?.dashboardId
        val row = _listRow.value
        viewModelScope.launch {
            try {
                connection.deleteSession(target, activeProfile)
                categoryStore?.forgetChat(
                    row?.pinIds.orEmpty() + trackedSessionIds(),
                    row?.profile ?: activeProfile,
                    dashboard,
                )
                onNotificationEvent(ChatNotificationEvent.ChatRemoved(activeProfile, trackedSessionIds()))
                _closed.value = true
            } catch (t: Throwable) {
                applyImmediate { it.copy(error = trf("Could not delete this conversation: %s", reason(t))) }
            }
        }
    }

    /**
     * Resumes a stored chat, trying alternate ids from its notification tap on
     * `not_found` until it has resumed once (issue #145). Once resumed, later
     * reconnects and refreshes resume the resolved id directly.
     */
    private suspend fun resumeStored(stored: String, profile: String?): Resumed {
        val alternates = if (!hasResumed) {
            (source as? ChatSource.Stored)?.alternateSessionIds.orEmpty()
        } else {
            emptyList()
        }
        val startedAt = System.currentTimeMillis()
        return try {
            TapChat.resumeWithFallback(stored, alternates) { candidate -> connection.resume(candidate, profile) }
                .also { DiagTraces.connection.note(StepTimeline.CHAT_READY, startedAt) }
        } catch (e: Throwable) {
            DiagTraces.connection.note("Chat open", startedAt, e)
            if (e is RpcError && TapChat.isNotFound(e)) resumeResult.compareAndSet(null, false)
            throw e
        }
    }

    private fun applyResolvedIds(newIds: ChatIds) {
        val previousKey = heldKey
        ids = newIds
        val nextKey = canonicalHeldKey
        if (previousKey.isNotBlank() && nextKey.isNotBlank() && previousKey != nextKey) {
            if (HeldSends.rekey(previousKey, nextKey)) {
                pendingRekeyFrom = null
                HeldSends.registerRekeyWaiter(this, null)
                HeldSends.showing(this, nextKey)
            } else {
                pendingRekeyFrom = previousKey
                HeldSends.registerRekeyWaiter(this, nextKey)
                HeldSends.showing(this, previousKey)
            }
        } else {
            if (pendingRekeyFrom == null) HeldSends.registerRekeyWaiter(this, null)
            HeldSends.showing(this, heldKey)
        }
    }

    private fun retryPendingRekey(): Boolean {
        val from = pendingRekeyFrom ?: return false
        val to = canonicalHeldKey
        if (to.isBlank() || from == to) {
            pendingRekeyFrom = null
            HeldSends.registerRekeyWaiter(this, null)
            HeldSends.showing(this, heldKey)
            return false
        }
        return if (HeldSends.rekey(from, to)) {
            pendingRekeyFrom = null
            HeldSends.registerRekeyWaiter(this, null)
            HeldSends.showing(this, to)
            true
        } else {
            HeldSends.registerRekeyWaiter(this, to)
            false
        }
    }

    /** Refresh conversation (iOS): resume again and replace the transcript. */
    fun refresh() {
        if (connection.state.value != SocketState.Open) return
        viewModelScope.launch {
            try {
                val wasUnopened = !hasResumed
                withResumeGap {
                    val resumeStoredId = ids.stored.takeIf { it.isNotBlank() }
                        ?: (source as? ChatSource.Stored)?.stored.orEmpty()
                    val resumed = resumeStored(resumeStoredId, activeProfile)
                    silenceFilter.reset()
                    applyResolvedIds(resumed.ids)
                    hasResumed = true
                    _folder.value = resumed.cwd
                    seedContext(resumed)
                    applyPendingSessionModel()
                    val merged = mergeStoredNotes(sanitizeSilenceMarkers(resumed.messages))
                    markDiagRunning(resumed.running)
                    applyImmediate {
                        val seeded = it.copy(
                            messages = mergeLocalSlashNotes(it.messages, merged, includeNotices = cache == null),
                            busy = resumed.running,
                            streaming = false,
                            error = null,
                            approval = resumed.approval,
                            turnId = null,
                            segmentBase = 0,
                        )
                        seedPendingPrompts(seeded, resumed, previousMessages = it.messages)
                    }
                    notifyResumeSettled(resumed)
                }
                restoreHeldRows()
                if (wasUnopened && source is ChatSource.Stored) {
                    markOpenedRead()
                    cacheTranscript()
                    if (_title.value == null) loadSessionRow()
                }
            } catch (t: Throwable) {
                if (!isSocketDown(t)) {
                    applyImmediate { it.copy(error = dashboardErrorMessage(t)) }
                }
            }
        }
    }

    private fun reason(t: Throwable): String = dashboardErrorMessage(t)

    // --- internals ---

    private fun onEvent(event: StreamEvent) {
        // The window, cache pill, and runtime model follow every tick, held or not.
        applyContextEvent(event)
        applySessionRuntimeEvent(event)
        // The gateway's word on the turn, held across a resume so a turn that
        // ended while its answer was on the way still settles (see
        // [withResumeGap]).
        if (resumesInFlight > 0 && settlesTurn(event)) {
            resumeEdges += event
            return
        }
        applyStreamEvent(event)
        scheduleThrottledPublish()
    }

    /**
     * Filters [event] through [SilenceMarkerStreamFilter] and applies every released event
     * to [_source], pruning a completely empty assistant shell when a bare silence marker
     * (`[SILENT]` / `NO_REPLY`) settled a hidden turn.
     */
    private fun applyStreamEvent(event: StreamEvent) {
        val aliasMatched = event.sessionId.isNotEmpty() &&
            ids.stored.isNotBlank() &&
            connection.durableIdFor(event.sessionId) == ids.stored
        if (aliasMatched && event.sessionId != ids.live && event.sessionId != ids.stored) {
            applyResolvedIds(ChatIds(live = event.sessionId, stored = ids.stored))
        }
        val forThisChat = event.sessionId.isNotEmpty() &&
            (event.sessionId == ids.live || event.sessionId == ids.stored || aliasMatched)
        if (forThisChat) noteDiagHostEvent()
        if (event is StreamEvent.Notice) return applyNotice(event)
        if (event is StreamEvent.NoticeClear) return applyNoticeClear(event)
        if (!forThisChat) return
        if (event is StreamEvent.TitleChanged) {
            event.title.trim().takeIf { it.isNotEmpty() }?.let { _title.value = it }
        }
        val filtered = silenceFilter.filter(event)
        if (filtered.isEmpty()) return
        var next = _source.value
        for (released in filtered) {
            val previous = next
            next = when (released) {
                is StreamEvent.InputPromptRequest -> ChatReducer.upsertInputPrompt(
                    next, released.activity.copy(profile = activeProfile), activeSubmissions = inFlightInputPrompts.keys,
                )
                is StreamEvent.InputPromptExpired -> if (released.requestId in inFlightInputPrompts) {
                    inFlightInputPrompts[released.requestId] = released.reason.orEmpty()
                    next
                } else {
                    ChatReducer.expireInputPrompt(next, released.requestId, released.reason, forceSubmitting = true)
                }
                is StreamEvent.Connection ->
                    ChatReducer.applyConnection(next, released.activity.copy(profile = activeProfile))
                else -> ChatReducer.reduce(next, ids, released)
            }
            when (released) {
                is StreamEvent.Running -> markDiagRunning(released.running)
                is StreamEvent.Busy -> markDiagRunning(released.busy)
                is StreamEvent.MessageStart,
                is StreamEvent.MessageDelta,
                is StreamEvent.ReasoningDelta,
                is StreamEvent.ToolStart -> markDiagRunning(true)
                is StreamEvent.MessageComplete, is StreamEvent.Interrupted -> markDiagRunning(false)
                else -> Unit
            }
            if (released is StreamEvent.MessageComplete) {
                val tail = next.messages.lastOrNull()
                completedReply = when {
                    source !is ChatSource.Stored || ids.stored.isBlank() || tail?.role != Role.Assistant ||
                        tail.text.isBlank() ||
                        released.status == "interrupted" || released.status == "error" -> null
                    previous.streaming || tail != previous.messages.lastOrNull() ->
                        CompletedReply(ids.stored, tail.id, tail.text)
                    else -> completedReply
                }
                if (tail != null &&
                    tail.role == Role.Assistant &&
                    tail.text.isEmpty() &&
                    tail.tools.isEmpty() &&
                    tail.reasoning.isNullOrBlank() &&
                    tail.clarify == null
                ) {
                    next = next.copy(messages = next.messages.dropLast(1))
                }
            }
        }
        _source.value = next
    }

    private fun applyNotice(e: StreamEvent.Notice) {
        if (e.sessionId.isEmpty()) {
            if (!onScreen) return
            noteDiagHostEvent()
        } else if (e.sessionId != ids.live && e.sessionId != ids.stored) {
            return
        }
        val chatId = ids.stored.ifBlank { ids.live.orEmpty() }.ifBlank { return }
        val now = System.currentTimeMillis() / 1000.0
        val (next, msg) = ChatReducer.upsertNotice(_source.value, chatId, e.notice, now)
        applyImmediate { next }
        val store = cache?.localNotes ?: return
        val dashboard = cacheDashboard ?: return
        val note = LocalChatNote(msg.id, activeProfile, chatId, msg.timestamp ?: now, msg.text, msg.displayKind, msg.detail)
        launchNoteIo { store.upsert(dashboard, note) }
    }

    private fun applyNoticeClear(e: StreamEvent.NoticeClear) {
        val chats = buildSet {
            addAll(ChatReducer.noticeClearChatIds(ids, e))
            connection.durableIdFor(e.sessionId)?.let(::add)
        }
        val next = ChatReducer.reduce(_source.value, ids, e)
        if (next != _source.value) applyImmediate { next }
        val c = cache ?: return
        val dashboard = cacheDashboard ?: return
        val profile = cacheProfile
        val stored = ids.stored
        val dropEmptyCopy = next.messages.isEmpty() && profile != null && stored.isNotBlank()
        launchNoteIo {
            c.localNotes.removeByKey(dashboard, e.key, if (e.everyChat) null else chats, e.everyChat)
            if (dropEmptyCopy && profile != null) c.removeTranscript(dashboard, profile, stored)
        }
    }

    /** Removes a local note row from the transcript and saved notes. */
    fun removeLocalNote(messageId: String) {
        if (!messageId.startsWith("slash-")) return
        val next = ChatReducer.removeMessages(_source.value, setOf(messageId))
        if (next != _source.value) applyImmediate { next }
        val c = cache ?: return
        val dashboard = cacheDashboard ?: return
        val profile = cacheProfile
        val stored = ids.stored
        val dropEmptyCopy = next.messages.isEmpty() && profile != null && stored.isNotBlank()
        launchNoteIo {
            c.localNotes.remove(dashboard, messageId)
            if (dropEmptyCopy && profile != null) c.removeTranscript(dashboard, profile, stored)
        }
    }

    /**
     * Filters interim commentary text through this chat's [SilenceMarkerStreamFilter], returning
     * null when the interim is only a silence marker.
     */
    fun filterInterimText(text: String): SilenceMarkerStreamFilter.InterimResult? {
        val target = ids.live ?: ids.stored.takeIf { it.isNotBlank() } ?: return null
        return silenceFilter.filterInterim(target, text)
    }

    /**
     * `session.usage` / `context.update` / a `session.info` snapshot on this
     * chat: the ring's fullness and the prompt cache's deadline (plan2.md §10;
     * iOS `AppState+StreamEvents.swift:891-908`).
     */
    private fun applyContextEvent(event: StreamEvent) {
        if (event.sessionId != ids.live && event.sessionId != ids.stored) return
        when (event) {
            is StreamEvent.ContextUpdated -> _contextMeter.update {
                it.copy(
                    percent = ContextReading(event.percent, event.used, event.max).normalizedPercent,
                    used = event.used,
                    max = event.max,
                )
            }
            is StreamEvent.UsageTick -> _contextMeter.update {
                it.copy(
                    percent = event.context?.normalizedPercent ?: it.percent,
                    used = event.context?.used ?: it.used,
                    max = event.context?.max ?: it.max,
                    promptCacheWarmUntil = event.promptCache.applied(it.promptCacheWarmUntil),
                )
            }
            is StreamEvent.Running -> _contextMeter.update {
                it.copy(
                    percent = event.context?.normalizedPercent ?: it.percent,
                    used = event.context?.used ?: it.used,
                    max = event.context?.max ?: it.max,
                    promptCacheWarmUntil = event.promptCache.applied(it.promptCacheWarmUntil),
                )
            }
            else -> Unit
        }
    }

    private fun applySessionRuntimeEvent(event: StreamEvent) {
        if (event.sessionId.isEmpty() || (event.sessionId != ids.live && event.sessionId != ids.stored)) return
        val turnSettled = event is StreamEvent.MessageComplete || event is StreamEvent.Interrupted ||
            event is StreamEvent.Error ||
            (event is StreamEvent.Running && !event.running) || (event is StreamEvent.Busy && !event.busy)
        when {
            event is StreamEvent.SessionRuntime -> seedSessionRuntime(event.model, event.provider, event.reasoningEffort, event.fromUsage)
            turnSettled && _modelState.value.deferredNote != null -> _modelState.update { it.copy(deferredNote = null) }
        }
    }

    /** Whether [event] must wait across an in-flight resume instead of being overwritten by the snapshot. */
    private fun settlesTurn(event: StreamEvent): Boolean = when (event) {
        is StreamEvent.MessageComplete, is StreamEvent.Interrupted, is StreamEvent.Error,
        is StreamEvent.Busy, is StreamEvent.Running,
        is StreamEvent.InputPromptRequest, is StreamEvent.InputPromptExpired, is StreamEvent.Connection -> true
        else -> false
    }

    private fun onReconnected() {
        checklists.readAgain()
        viewModelScope.launch {
            try {
                var settlementsPersisted = true
                val wasUnopened = !hasResumed
                withResumeGap {
                    // A chat whose open failed while the socket was down may
                    // never have taken its ids: resume its Stored source then,
                    // trying any alternate ids from its notification tap.
                    val resumeStoredId = ids.stored.takeIf { it.isNotBlank() }
                        ?: (source as? ChatSource.Stored)?.stored.orEmpty()
                    val resumed = resumeStored(resumeStoredId, activeProfile)   // resume again for its session
                    silenceFilter.reset()
                    applyResolvedIds(resumed.ids)
                    hasResumed = true
                    _folder.value = resumed.cwd
                    seedContext(resumed)
                    applyPendingSessionModel()
                    val key = heldKey
                    settlementsPersisted = HeldSends.flushPendingSettlements(key).allPersisted
                    // A send that may have been written is resent only when the resumed
                    // transcript shows it did not arrive (iOS keeps such a send out of
                    // the transcript; AppState+PendingSend.swift:307-360, 367-391).
                    val cleanResumedMessages = sanitizeSilenceMarkers(resumed.messages)
                    HeldSends.reconcileArrived(
                        key,
                        cleanResumedMessages,
                        dashboardScope = connection.savedCredentials()?.baseUrl,
                        profile = activeProfile,
                        allowTextHeuristic = true,
                    )
                    val stillHeld = HeldSends.all(key)
                    // Pending questions and private-input prompts go after the turn that asked
                    // them, before this phone's held rows.
                    val seededMessages = seedPendingPrompts(
                        ChatState(messages = cleanResumedMessages),
                        resumed,
                        previousMessages = _source.value.messages,
                    ).messages
                    val lastIsAssistant = seededMessages.lastOrNull()?.role == Role.Assistant
                    // The resume snapshot is the truth about the turn: a turn
                    // that ended while this phone was away must not keep the
                    // local Stop lit (iOS "The resume snapshot is authoritative
                    // about the turn state", AppState+Reconciliation.swift:3390-3411).
                    // A send this phone still holds goes out below and keeps the
                    // chat busy the way sending does.
                    markDiagRunning(resumed.running)
                    val deliverable = if (settlementsPersisted) {
                        stillHeld.takeWhile { it.status == OutboxStatus.Pending && !it.possiblySent }
                    } else {
                        emptyList()
                    }
                    val busy = resumed.running || deliverable.isNotEmpty()
                    // continue an in-flight assistant message instead of a duplicate
                    val streaming = resumed.running && lastIsAssistant
                    // REPLACE messages (no duplicates), keeping stored notices & local slash notes (and a streaming tail last), then held sends.
                    val merged = mergeStoredNotes(seededMessages, pinTail = streaming)
                    val messages = mergeLocalSlashNotes(_source.value.messages, merged, pinTail = streaming, includeNotices = cache == null) +
                        stillHeld.map { pending ->
                            val failedError = pending.failedErrorOrNull()
                            ChatMessage(
                                id = pending.id,
                                role = Role.User,
                                text = pending.text,
                                timestamp = System.currentTimeMillis() / 1000.0,
                                pending = failedError == null,
                                sendFailedError = failedError,
                            )
                        }
                    applyImmediate {
                        it.copy(
                            messages = messages,
                            busy = busy,
                            streaming = streaming,
                            error = if (settlementsPersisted) null else tr("Couldn't update queued message. Try again."),
                            // A resumed reply's later segment completes with only
                            // its own words; keep the text already saved above them.
                            segmentBase = if (streaming) seededMessages.lastOrNull()?.text?.length ?: 0 else 0,
                            turnId = null,
                            // The resume is the whole truth: a card it no longer
                            // lists was answered, timed out or ended while away.
                            approval = resumed.approval,
                        )
                    }
                    stillHeld.forEach(::maybeRestoreFailedDraft)
                    notifyResumeSettled(resumed)
                }
                if (settlementsPersisted) {
                    retryPendingRekey()
                    HeldSends.awaitIdle(heldKey)
                    retryPendingRekey()
                    val key = heldKey
                    if (!HeldSends.flushPendingSettlements(key).allPersisted) {
                        applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again."), busy = false) }
                    } else {
                        runCatching { flushPendingDetaches(ids.live ?: ids.stored) }
                        val batch = HeldSends.all(key).takeWhile { it.status == OutboxStatus.Pending && !it.possiblySent }
                        if (batch.isNotEmpty()) {
                            deliverHeld(batch, ids.live ?: ids.stored)
                        }
                    }
                }
                if (wasUnopened && source is ChatSource.Stored) {
                    markOpenedRead()
                    cacheTranscript()
                    if (_title.value == null) loadSessionRow()
                }
                viewModelScope.launch { loadBusyInputMode() }
                if (!liveRosterLoaded || _botRoster.value.isEmpty()) loadMentionRoster()
                if (!liveModelCatalogLoaded || _modelState.value.providers.isEmpty()) loadModelCatalog(force = false)
            } catch (t: Throwable) {
                if (!isSocketDown(t)) {
                    applyImmediate { it.copy(error = dashboardErrorMessage(t)) }
                }
            }
        }
    }

    /**
     * Send each held message once, in the order it was typed. An item leaves
     * the held list only after its RPC returns: a socket dropping mid-flush
     * leaves the rest held, pending, for the next reconnect.
     */
    private suspend fun deliverHeld(batch: List<HeldSends.Held>, target: String) {
        retryPendingRekey()
        // The app may be sending this chat's older messages: they go first.
        HeldSends.awaitIdle(heldKey)
        retryPendingRekey()
        val key = heldKey
        if (!HeldSends.flushPendingSettlements(key).allPersisted) {
            applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again."), busy = false) }
            return
        }
        for (held in batch) {
            val current = HeldSends.all(key).firstOrNull { it.id == held.id }
            if (current == null) {
                if (HeldSends.wasDelivered(held.id)) markHeldDelivered(held.id) else dropHeldRow(held.id)
                continue
            }
            if (current.status == OutboxStatus.Failed) {
                showHeldRow(current, clearBusy = true)
                return
            }
            // The app's send may have reached Hermes: the next resume checks the transcript first.
            if (current.possiblySent && !held.possiblySent) return
            if (!HeldSends.markSending(key, held.id)) {
                val remaining = HeldSends.all(key).firstOrNull { it.id == held.id }
                if (remaining == null) {
                    if (HeldSends.wasDelivered(held.id)) markHeldDelivered(held.id) else dropHeldRow(held.id)
                    continue
                }
                if (remaining.status == OutboxStatus.Failed) {
                    showHeldRow(remaining, clearBusy = true)
                } else {
                    applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again."), busy = false) }
                }
                return
            }
            try {
                deliver(
                    target,
                    held.mode,
                    held.text,
                    submissionId = current.submissionId.ifBlank { held.id },
                    voiceTurn = held.voiceTurn,
                    spoken = held.spoken,
                )
                DiagTraces.send.note(DiagTraces.send.tapOf(held.id), "Hermes took it")
                if (!HeldSends.settleDelivered(key, held.id)) {
                    applyImmediate { it.copy(error = tr("Couldn't update queued message. Try again."), busy = false) }
                    return
                }
                markHeldDelivered(held.id)
            } catch (t: Throwable) {
                DiagTraces.send.note(DiagTraces.send.tapOf(held.id), "Send", error = t)
                if (t is CancellationException && t !is TimeoutCancellationException) {
                    HeldSends.settlePending(key, held.id, possiblySent = true, clearError = false)
                    throw t
                }
                if (t is RpcSocketClosedException) {
                    // Keep it (and everything after it) held and in order; note
                    // whether it may already have reached Hermes.
                    HeldSends.settlePending(
                        key,
                        held.id,
                        possiblySent = !certainlyNotSent(t) || current.possiblySent,
                        clearError = false,
                    )
                    return
                }
                val errorMsg = failureMessage(held.mode, t)
                // As iOS: a send that fails is not left looking sent; its words
                // come back to the composer and the row goes.
                if (HeldSends.remove(key, held.id, wasDelivered = false)) {
                    dropHeldRow(held.id)
                    _composer.value = held.draftText ?: held.text
                    _replyReference.value = held.replyQuote?.let {
                        ComposerReplyReference(authorName = resolvedAgentName(), text = it)
                    }
                    refreshSuggestions(_composer.value)
                    applyImmediate { it.copy(error = errorMsg, busy = false) }
                    return
                }
                // Dismissal could not persist: settle as Failed so the draft stays recoverable with Retry/Dismiss.
                val settledFailed = HeldSends.settleFailed(key, held.id, errorMsg)
                val failedEntry = current.copy(status = OutboxStatus.Failed, errorMessage = errorMsg)
                if (settledFailed) showHeldRow(failedEntry, clearBusy = true)
                maybeRestoreFailedDraft(failedEntry)
                applyImmediate { it.copy(error = errorMsg, busy = false) }
                return
            }
        }
    }

    private fun markHeldDelivered(id: String) {
        applyImmediate { s ->
            s.copy(messages = s.messages.map { if (it.id == id) it.copy(pending = false, sendFailedError = null) else it })
        }
    }

    private fun dropHeldRow(id: String) {
        applyImmediate { s -> s.copy(messages = s.messages.filterNot { it.id == id }) }
    }

    private fun applyImmediate(f: (ChatState) -> ChatState) {
        _source.value = f(_source.value)
        pendingPublish?.cancel()
        pendingPublish = null
        _state.value = _source.value   // immediate, no coalescing for user actions
        cacheTranscript()
    }

    /** At most one trailing emission per [COALESCE_MS]. */
    private fun scheduleThrottledPublish() {
        if (_state.value == _source.value) return
        if (pendingPublish?.isActive == true) return
        pendingPublish = viewModelScope.launch {
            delay(COALESCE_MS)
            _state.value = _source.value
            pendingPublish = null
            cacheTranscript()
        }
    }

    /**
     * Keeps the offline copy up to date after a pause in the transcript. A
     * turn still streaming is not written (iOS stores settled rows only);
     * [ChatCache.saveTranscript] itself refuses a snapshot older than the
     * copy already on disk. Held sends and clarify cards are left out.
     */
    private fun cacheTranscript() {
        val cache = cache ?: return
        val dashboard = cacheDashboard ?: return
        val profile = cacheProfile ?: return
        val stored = ids.stored.takeIf { it.isNotBlank() } ?: return
        cacheWrite?.cancel()
        cacheWrite = viewModelScope.launch {
            delay(CACHE_WRITE_DELAY_MS)
            val snapshot = _state.value
            if (snapshot.streaming || snapshot.messages.isEmpty()) return@launch
            withContext(ioDispatcher) {
                cache.saveTranscript(dashboard, profile, stored, snapshot.messages)
            }
        }
    }

    /** All known live/stored/alternate/canonical Bot Chat session IDs for this chat. */
    fun trackedSessionIds(extra: String? = null): Set<String> {
        val base = buildSet {
            ids.live?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
            ids.stored.trim().takeIf { it.isNotEmpty() }?.let(::add)
            (source as? ChatSource.Stored)?.let { src ->
                src.stored.trim().takeIf { it.isNotEmpty() }?.let(::add)
                src.alternateSessionIds.map { it.trim() }.filter { it.isNotEmpty() }.forEach(::add)
            }
            extra?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        }
        val canonical = ChatWorkstreamsLogic.chatBotFor(_botRoster.value, activeProfile)?.canonicalSession
        val canonicalIds = listOfNotNull(
            canonical?.id?.trim()?.takeIf { it.isNotEmpty() },
            canonical?.resolvedId?.trim()?.takeIf { it.isNotEmpty() },
        )
        return if (canonicalIds.any { it in base }) base + canonicalIds else base
    }

    private fun notifyResumeSettled(resumed: Resumed) {
        val sessions = trackedSessionIds()
        if (resumed.approval == null && _source.value.approval == null) {
            onNotificationEvent(
                ChatNotificationEvent.ApprovalSettled(activeProfile, sessions, requestId = null, passiveResume = true),
            )
        }
        if (resumed.pendingClarify == null && _source.value.clarifies.none { it.hasPendingDecision }) {
            onNotificationEvent(ChatNotificationEvent.ClarifySettled(activeProfile, sessions, requestId = null))
        }
    }

    companion object {
        /** Coalescing window: at most one state emission per 50 ms while streaming. */
        const val COALESCE_MS = 50L

        /** Pause after the last change before the offline copy is written. */
        const val CACHE_WRITE_DELAY_MS = 500L

        /** Bounds waiting for an answered call's chat resume so a stall cannot pin the call slot forever. */
        const val CALL_DESTINATION_TIMEOUT_MS = 30_000L

        /** The agent's name in this app, as the transcript's header shows it. */
        const val AGENT_NAME = "Hermes"

        /** iOS `QueueUnsupportedError` wording (HermesClient.swift:4220). */
        const val QUEUE_UNSUPPORTED =
            "This Hermes can't queue messages. Update Hermes, or touch and hold send to steer or interrupt instead."

        /** Approval buttons → choices. */
        val APPROVAL_CHOICES = ChatReducer.APPROVAL_CHOICES

        private const val MAX_SLASH_ALIAS_DEPTH = 4

        /** `UNKNOWN_OPERATION`: Hermes no longer waits on that connect card (`tui_gateway/connector_refusals.py`). */
        private const val UNKNOWN_OPERATION_CODE = 4004

        /** Keeps local `slash-*` notes across transcript replacements, interleaved by timestamp. */
        internal fun mergeLocalSlashNotes(
            existing: List<ChatMessage>,
            resumed: List<ChatMessage>,
            pinTail: Boolean = false,
            includeNotices: Boolean = true,
        ): List<ChatMessage> {
            if (pinTail && resumed.isNotEmpty()) {
                return mergeLocalSlashNotes(existing, resumed.dropLast(1), includeNotices = includeNotices) + resumed.last()
            }
            val shownIds = resumed.mapTo(HashSet()) { it.id }
            val systemTexts = resumed.filter { it.role == Role.System }.mapTo(HashSet()) { it.text }
            val notes = existing.filter {
                it.role == Role.System &&
                    it.id.startsWith("slash-") &&
                    (includeNotices || HermesNotice.levelFromDisplayKind(it.displayKind) == null) &&
                    it.id !in shownIds &&
                    it.text !in systemTexts
            }
            return LocalChatNoteStore.placeNotes(notes, resumed)
        }

        /** Strips bare or trailing silence markers from assistant rows on a resumed transcript. */
        internal fun sanitizeSilenceMarkers(messages: List<ChatMessage>): List<ChatMessage> =
            messages.mapNotNull { message ->
                if (message.role != Role.Assistant) return@mapNotNull message
                val shown = SilenceMarkerStreamFilter.shown(message.text)
                if (shown.isEmpty() &&
                    message.tools.isEmpty() &&
                    message.reasoning.isNullOrBlank() &&
                    message.clarify == null
                ) {
                    null
                } else if (shown != message.text) {
                    message.copy(text = shown)
                } else {
                    message
                }
            }

        /** Open an existing chat: `connection.resume(stored, profile)`. */
        suspend fun open(connection: ConduitConnection, stored: String, profile: String? = null): ChatViewModel {
            val resumed = connection.resume(stored, profile)
            return fromResumed(connection, resumed)
        }

        /** Build from an already-fetched [Resumed]. */
        fun fromResumed(connection: ConduitConnection, resumed: Resumed): ChatViewModel = ChatViewModel(
            connection = connection,
            ids = resumed.ids,
            initialMessages = seedPendingPrompts(
                ChatState(messages = sanitizeSilenceMarkers(resumed.messages)),
                resumed,
                connection.savedCredentials()?.profile.orEmpty(),
            ).messages,
            initialBusy = resumed.running,
        )

        private fun seedPendingPrompts(
            base: ChatState,
            resumed: Resumed,
            profile: String,
            activeSubmissions: Set<String> = emptySet(),
            previousMessages: List<ChatMessage> = emptyList(),
        ): ChatState {
            val withClarify = resumed.pendingClarify?.let { ChatReducer.upsertClarify(base, it) } ?: base
            val openIds = resumed.pendingInputPrompts.mapTo(mutableSetOf()) { it.requestId }
            val connection = resumed.pendingConnection
            // A carried connect card keeps an answer that is still on its way.
            val carried = previousMessages.filter {
                it.inputPrompt?.requestId in openIds ||
                    (connection != null && it.connection?.opId == connection.opId && it.connection.sentAtSeq != null)
            }
            val seed = if (carried.isEmpty()) withClarify else withClarify.copy(messages = withClarify.messages + carried)
            val withPrompts = resumed.pendingInputPrompts.fold(seed) { acc, prompt ->
                ChatReducer.upsertInputPrompt(acc, prompt.copy(profile = profile), authoritative = true, activeSubmissions)
            }
            return connection?.let { ChatReducer.applyConnection(withPrompts, it.copy(profile = profile)) } ?: withPrompts
        }

        /** New empty chat from freshly created [ChatIds]. */
        fun new(connection: ConduitConnection, ids: ChatIds): ChatViewModel =
            ChatViewModel(connection = connection, ids = ids, initialMessages = emptyList(), initialBusy = false)

        /**
         * nav "chat/{stored}": the saved transcript draws at once (plan 2,
         * task 2.8), then `connection.resume(stored)` refreshes it. The live
         * answer replaces the copy by id, so the screen still opens at the
         * newest row. [profile] is the chat's own when it isn't the
         * dashboard's (a bot's chat lives in the bot profile's state.db).
         */
        fun forStored(
            connection: ConduitConnection,
            stored: String,
            cache: ChatCache? = null,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            profile: String? = null,
            alternateSessionIds: List<String> = emptyList(),
            onNotificationEvent: (ChatNotificationEvent) -> Unit = {},
            screenQuestions: ScreenQuestionStore? = null,
            dashboardIdProvider: () -> String? = { null },
            hermesInboxStore: HermesInboxStore? = null,
            categoryStore: ChatCategoriesStore? = null,
        ): ChatViewModel {
            val credentials = connection.savedCredentials()
            val dashboard = credentials?.baseUrl
            val routeProfile = profile?.trim()?.ifEmpty { null }
            val dashboardProfile = routeProfile ?: credentials?.profile
            val initialMessages = if (cache != null && dashboard != null && dashboardProfile != null) {
                val cached = cache.loadTranscript(dashboard, dashboardProfile, stored)?.messages.orEmpty()
                    .filterNot { HermesNotice.levelFromDisplayKind(it.displayKind) != null }
                cache.localNotes.mergeInto(dashboard, dashboardProfile, setOf(stored), cached)
            } else {
                emptyList()
            }
            return ChatViewModel(
                connection = connection,
                ids = ChatIds(live = null, stored = stored),
                initialMessages = initialMessages,
                initialBusy = false,
                source = ChatSource.Stored(
                    stored = stored,
                    profile = routeProfile,
                    alternateSessionIds = TapChat.sanitizeAlternates(stored, alternateSessionIds),
                ),
                ioDispatcher = ioDispatcher,
                cache = cache,
                cacheDashboard = dashboard,
                cacheProfile = dashboardProfile,
                onNotificationEvent = onNotificationEvent,
                screenQuestions = screenQuestions,
                dashboardIdProvider = dashboardIdProvider,
                hermesInboxStore = hermesInboxStore,
                categoryStore = categoryStore,
            )
        }

        /** nav "chat/new": VM factory calls `connection.createSession()`. */
        fun forNew(
            connection: ConduitConnection,
            cwd: String? = null,
            profile: String? = null,
            cache: ChatCache? = null,
            onNotificationEvent: (ChatNotificationEvent) -> Unit = {},
            screenQuestions: ScreenQuestionStore? = null,
            dashboardIdProvider: () -> String? = { null },
            hermesInboxStore: HermesInboxStore? = null,
            categoryStore: ChatCategoriesStore? = null,
        ): ChatViewModel {
            val credentials = connection.savedCredentials()
            return ChatViewModel(
                connection = connection,
                ids = ChatIds(live = null, stored = ""),
                initialMessages = emptyList(),
                initialBusy = false,
                source = ChatSource.New(cwd = cwd, profile = profile),
                cache = cache,
                cacheDashboard = credentials?.baseUrl,
                cacheProfile = profile?.trim()?.ifEmpty { null } ?: credentials?.profile,
                onNotificationEvent = onNotificationEvent,
                screenQuestions = screenQuestions,
                dashboardIdProvider = dashboardIdProvider,
                hermesInboxStore = hermesInboxStore,
                categoryStore = categoryStore,
            )
        }
    }
}

/** Notification-dismissal and model-switch events emitted by [ChatViewModel] without taking an Android Context. */
sealed interface ChatNotificationEvent {
    data class ApprovalSettled(
        val profile: String,
        val sessionIds: Set<String>,
        val requestId: String? = null,
        val passiveResume: Boolean = false,
    ) : ChatNotificationEvent

    data class ClarifySettled(
        val profile: String,
        val sessionIds: Set<String>,
        val requestId: String? = null,
    ) : ChatNotificationEvent

    data class ChatRemoved(val profile: String, val sessionIds: Set<String>) : ChatNotificationEvent

    /** Hermes accepted a model switch asked for on [dashboardId]. */
    data class ModelSwitched(val dashboardId: String?, val to: ModelQuickPick, val from: ModelQuickPick) : ChatNotificationEvent

    data class TurnSubmitting(val sessionIds: Set<String>) : ChatNotificationEvent

    data class TurnStarted(
        val sessionIds: Set<String>,
        val primaryId: String,
        val linkId: String?,
        val title: String,
        val profile: String,
        val profileName: String?,
    ) : ChatNotificationEvent
}

/**
 * Messages held for a chat while the connection is down ("Sends when
 * connected"). iOS keeps them for the chat, not the screen
 * (`AppState+PendingSend.swift`): this copy is app-wide, keyed by the chat's
 * STORED session id, so leaving the chat and coming back (or a ViewModel
 * being cleared) does not lose them. It is also saved on the phone, so a
 * held message survives the app being closed, and [sendWaiting] sends the
 * ones whose chat no screen has open once the connection is up.
 */
object HeldSends {
    const val STORAGE_KEY = "entries"
    const val LEGACY_MIGRATED_KEY = "legacy_migrated"
    const val LEGACY_FILE_NAME = "held-sends.json"
    const val MAX_ENTRIES = 200
    const val MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    @Serializable
    data class Held(
        val id: String,
        val text: String,
        val mode: HeldSendMode,
        /** A Classic voice turn: keep `voice_turn` on replay. */
        val voiceTurn: Boolean = false,
        /** Said rather than typed, in any voice mode. */
        val spoken: Boolean = voiceTurn,
        /** The frame may already have been written: Hermes may have it. */
        val possiblySent: Boolean = false,
        /** What the composer held, for a failure that puts the words back. */
        val draftText: String? = null,
        /** The whole reply the message quotes, for putting the chip back too. */
        val replyQuote: String? = null,
        /** The profile the chat is resumed in (a bot's chat lives in its own). */
        val profile: String? = null,
        /** The dashboard (its address) the message was written for; only that one is sent it. */
        val dashboard: String? = null,
        val submissionId: String = id,
        val status: OutboxStatus = OutboxStatus.Pending,
        val errorMessage: String? = null,
        val createdAtMs: Long = 0L,
        val chatTitle: String? = null,
        val botDisplayName: String? = null,
        val dashboardId: String? = null,
        /** Existing non-pending user rows (plus earlier queued entries) matching [text] when queued; null when unknown. */
        val priorMatchingUserCount: Int? = null,
    ) {
        fun failedErrorOrNull(): String? =
            if (status == OutboxStatus.Failed) errorMessage ?: tr("Failed to send") else null
    }

    private sealed interface PendingSettlement {
        data object RemoveDelivered : PendingSettlement
        data class MarkPending(val possiblySent: Boolean, val clearError: Boolean) : PendingSettlement
        data class MarkFailed(val errorMessage: String) : PendingSettlement
    }

    internal data class SettlementFlushResult(
        val allPersisted: Boolean,
        val deliveredCount: Int = 0,
        val failedEntries: List<Held> = emptyList(),
    )

    internal data class ReconcileResult(
        val arrivedAny: Boolean = false,
        val ambiguousFailed: List<Held> = emptyList(),
        val persisted: Boolean = true,
    )

    private const val MAX_DELIVERED_IDS = 512

    private val outboxJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val bySession = mutableMapOf<String, MutableList<Held>>()
    private val screens = mutableMapOf<Any, String>()
    private val rekeyWaiters = mutableMapOf<Any, String>()
    private val screenObservers = mutableMapOf<Any, () -> Unit>()
    private val pendingSettlements = mutableMapOf<Pair<String, String>, PendingSettlement>()
    private val deliveredIds = LinkedHashSet<String>()
    private val sending = MutableStateFlow<Set<String>>(emptySet())
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private var storage: OutboxStorage? = null
    private var activeLegacyFile: File? = null
    private var clock: () -> Long = { System.currentTimeMillis() }
    private var pendingClearAll: Boolean = false
    private val pendingClearedDashboards = mutableSetOf<String>()

    /**
     * Switches persistence to [to], merges saved entries with crash recovery
     * (`Sending -> Pending + possiblySent`), and optionally migrates & deletes [legacyFile]
     * using a durable completion marker so a failed delete never re-imports stale plaintext.
     */
    @Synchronized
    fun useStorage(to: OutboxStorage?, legacyFile: File? = null, now: () -> Long = { System.currentTimeMillis() }) {
        storage = to
        clock = now
        pendingSettlements.clear()
        deliveredIds.clear()
        if (to == null) {
            activeLegacyFile = null
            return
        }
        if (legacyFile != null) {
            activeLegacyFile = legacyFile.takeIf { it.exists() }
        } else {
            activeLegacyFile = activeLegacyFile?.takeIf { it.exists() }
        }
        val before = snapshotLocked()
        var dirty = pendingClearAll || pendingClearedDashboards.isNotEmpty()
        fun merge(entries: Map<String, List<Held>>, dirtyOnAdd: Boolean, map: (Held) -> Held) {
            entries.forEach { (key, list) ->
                val dest = bySession.getOrPut(key) { mutableListOf() }
                list.forEach { raw ->
                    val entry = map(raw)
                    if (entry != raw) dirty = true
                    if (dest.none { it.id == entry.id }) { dest += entry; if (dirtyOnAdd) dirty = true }
                }
            }
        }
        fun filterPurged(entries: Map<String, List<Held>>): Map<String, List<Held>> =
            if (pendingClearedDashboards.isEmpty()) {
                entries
            } else {
                entries.mapValues { (_, list) ->
                    list.filterNot { normalizeDashboardScope(it.dashboard) in pendingClearedDashboards }
                }.filterValues { it.isNotEmpty() }
            }
        if (pendingClearAll) {
            replayPendingPurgeLocked()
        } else {
            merge(filterPurged(readStored(to)), dirtyOnAdd = false, map = ::recoverSending)
            val hasLegacy = legacyFile != null && legacyFile.exists()
            val alreadyMigrated = runCatching { to.get(LEGACY_MIGRATED_KEY) == "true" }.getOrDefault(false)
            if (hasLegacy && alreadyMigrated) {
                // Best-effort cleanup if a prior delete failed; never re-import already-migrated entries.
                deleteLegacyFileLocked()
                if (pruneLocked(clock())) dirty = true
                if (dirty) save()
            } else if (hasLegacy) {
                val rawLegacy = runCatching { legacyFile!!.readText() }.getOrNull()
                if (rawLegacy == null) {
                    // Unreadable legacy file (I/O error): keep legacyFile and skip legacy_migrated so a later launch retries.
                    if (pruneLocked(clock())) dirty = true
                    if (dirty) save()
                } else {
                    val preMigration = snapshotLocked()
                    val stampedAt = clock()
                    val parsed = runCatching { outboxJson.decodeFromString<Map<String, List<Held>>>(rawLegacy) }.getOrDefault(emptyMap())
                    merge(filterPurged(parsed), dirtyOnAdd = true) { raw ->
                        recoverSending(raw).let {
                            it.copy(
                                submissionId = it.submissionId.ifBlank { UUID.randomUUID().toString() },
                                createdAtMs = if (it.createdAtMs > 0L) it.createdAtMs else stampedAt,
                                priorMatchingUserCount = it.priorMatchingUserCount,
                            )
                        }
                    }
                    pruneLocked(clock())
                    val encoded = outboxJson.encodeToString(bySession)
                    val migratedOk = runCatching {
                        to.putAllSync(mapOf(STORAGE_KEY to encoded, LEGACY_MIGRATED_KEY to "true"))
                    }.getOrDefault(false)
                    if (migratedOk) {
                        val legacyDeleted = deleteLegacyFileLocked()
                        if (legacyDeleted) {
                            pendingClearAll = false
                            pendingClearedDashboards.clear()
                        }
                    } else {
                        restoreLocked(preMigration)
                        if (pruneLocked(clock())) dirty = true
                        if (dirty) save()
                    }
                }
            } else {
                if (pruneLocked(clock())) dirty = true
                if (dirty) save()
            }
        }
        if (snapshotLocked() != before) bumpRevision()
    }

    /** Saves to [to] from now on, after merging in what an earlier run left there. */
    @Synchronized
    fun persistTo(to: File?) = useStorage(to?.let(::FileOutboxStorage))

    private fun readStored(target: OutboxStorage): Map<String, List<Held>> {
        val raw = runCatching { target.get(STORAGE_KEY) }.getOrNull() ?: return emptyMap()
        return runCatching { outboxJson.decodeFromString<Map<String, List<Held>>>(raw) }
            .onFailure { runCatching { target.removeSync(STORAGE_KEY) } }
            .getOrDefault(emptyMap())
    }

    private fun recoverSending(entry: Held): Held =
        if (entry.status == OutboxStatus.Sending) entry.copy(status = OutboxStatus.Pending, possiblySent = true) else entry

    private fun isExpired(entry: Held, nowMs: Long): Boolean =
        entry.createdAtMs > 0L && entry.createdAtMs < nowMs - MAX_AGE_MS

    private fun recordDeliveredLocked(id: String) {
        deliveredIds.remove(id)
        deliveredIds.add(id)
        while (deliveredIds.size > MAX_DELIVERED_IDS) {
            deliveredIds.iterator().let { it.next(); it.remove() }
        }
    }

    @Synchronized
    internal fun wasDelivered(id: String): Boolean = id in deliveredIds

    @Synchronized
    internal fun contains(sessionKey: String, id: String): Boolean =
        bySession[sessionKey]?.any { it.id == id } == true

    private fun pruneLocked(nowMs: Long): Boolean {
        var changed = false
        bySession.entries.removeAll { (_, list) ->
            if (list.removeAll { isExpired(it, nowMs) }) changed = true
            list.isEmpty()
        }
        var total = bySession.values.sumOf { it.size }
        while (total > MAX_ENTRIES) {
            val (oldestKey, oldestList) = bySession.entries.minByOrNull { (_, l) -> l.minOf { it.createdAtMs } } ?: break
            oldestList.removeAt(oldestList.indices.minBy { oldestList[it].createdAtMs })
            if (oldestList.isEmpty()) bySession.remove(oldestKey)
            total -= 1
            changed = true
        }
        return changed
    }

    private fun deleteLegacyFileLocked(): Boolean {
        val file = activeLegacyFile ?: return true
        if (!file.exists()) {
            activeLegacyFile = null
            return true
        }
        runCatching { file.delete() }
        if (!file.exists()) {
            activeLegacyFile = null
            return true
        }
        return false
    }

    private fun purgeLegacyDashboardLocked(target: String): Boolean {
        val file = activeLegacyFile ?: return true
        if (!file.exists()) {
            activeLegacyFile = null
            return true
        }
        val alreadyMigrated = storage?.let { runCatching { it.get(LEGACY_MIGRATED_KEY) == "true" }.getOrDefault(false) } == true
        if (alreadyMigrated) return deleteLegacyFileLocked()
        val raw = runCatching { file.readText() }.getOrNull() ?: return false
        val parsed = runCatching { outboxJson.decodeFromString<Map<String, List<Held>>>(raw) }.getOrNull()
            ?: return deleteLegacyFileLocked()
        var matchedAny = false
        val remaining = buildMap<String, List<Held>> {
            parsed.forEach { (key, list) ->
                val kept = list.filterNot { entry ->
                    val matches = normalizeDashboardScope(entry.dashboard) == target
                    if (matches) matchedAny = true
                    matches
                }
                if (kept.isNotEmpty()) put(key, kept)
            }
        }
        if (!matchedAny) return true
        return if (remaining.isEmpty()) {
            deleteLegacyFileLocked()
        } else {
            runCatching { ChatCache.writeAtomically(file, outboxJson.encodeToString(remaining)) }.getOrDefault(false)
        }
    }

    private fun replayPendingPurgeLocked(): Boolean {
        if (!pendingClearAll && pendingClearedDashboards.isEmpty()) return true
        val target = storage
        if (pendingClearAll) {
            val legacyOk = deleteLegacyFileLocked()
            val storageOk = if (target == null) {
                true
            } else if (bySession.isEmpty()) {
                save() || runCatching { target.removeSync(STORAGE_KEY) }.getOrDefault(false)
            } else {
                save()
            }
            if (storageOk && legacyOk) {
                pendingClearAll = false
                pendingClearedDashboards.clear()
                return true
            }
            return false
        }
        val failedDashboards = pendingClearedDashboards.filterNot { purgeLegacyDashboardLocked(it) }
        val storageOk = if (target == null) true else save()
        if (storageOk) {
            pendingClearedDashboards.retainAll(failedDashboards.toSet())
            return failedDashboards.isEmpty()
        }
        return false
    }

    private fun pruneAndPersistIfNeededLocked() {
        replayPendingPurgeLocked()
        val nowMs = clock()
        val hasExpired = bySession.values.any { list -> list.any { isExpired(it, nowMs) } }
        val overCap = bySession.values.sumOf { it.size } > MAX_ENTRIES
        if (!hasExpired && !overCap) return
        val prev = snapshotLocked()
        if (pruneLocked(nowMs)) commitLocked(prev)
    }

    private fun snapshotLocked(): Map<String, List<Held>> =
        bySession.mapValues { (_, list) -> list.toList() }

    private fun restoreLocked(snapshot: Map<String, List<Held>>) {
        bySession.clear()
        snapshot.forEach { (k, v) -> bySession[k] = v.toMutableList() }
    }

    private fun save(): Boolean {
        val target = storage ?: return true
        val ok = runCatching { target.putSync(STORAGE_KEY, outboxJson.encodeToString(bySession)) }.getOrDefault(false)
        if (ok && (activeLegacyFile == null || !activeLegacyFile!!.exists())) {
            pendingClearAll = false
            pendingClearedDashboards.clear()
        }
        return ok
    }

    private fun commitLocked(previous: Map<String, List<Held>>, sessionKey: String? = null): Boolean {
        if (!save()) {
            restoreLocked(previous)
            return false
        }
        bumpRevision(sessionKey)
        return true
    }

    private fun bumpRevision(sessionKey: String? = null) {
        _revision.update { it + 1L }
        val observers = if (sessionKey == null) {
            screenObservers.values.toList()
        } else {
            screenObservers.mapNotNull { (screen, observer) ->
                if (screens[screen] == sessionKey || rekeyWaiters[screen] == sessionKey) observer else null
            }
        }
        observers.forEach { it() }
    }

    private fun update(sessionKey: String, id: String, guard: (Held) -> Boolean = { true }, transform: (Held) -> Held): Boolean {
        val list = bySession[sessionKey] ?: return false
        val index = list.indexOfFirst { it.id == id }
        if (index < 0 || !guard(list[index])) return false
        val prev = snapshotLocked()
        list[index] = transform(list[index])
        return commitLocked(prev, sessionKey)
    }

    private fun adjustPriorCountsAfterRemoval(list: MutableList<Held>, removedIndex: Int, removedTrimmedText: String) {
        for (i in removedIndex until list.size) {
            val entry = list[i]
            if (entry.text.trim() == removedTrimmedText && entry.priorMatchingUserCount != null) {
                list[i] = entry.copy(priorMatchingUserCount = (entry.priorMatchingUserCount - 1).coerceAtLeast(0))
            }
        }
    }

    private fun hasPendingSettlementLocked(sessionKey: String, id: String): Boolean =
        (sessionKey to id) in pendingSettlements

    internal fun Held.isRunnableFor(scope: String): Boolean =
        normalizeDashboardScope(dashboard) == scope &&
            mode == HeldSendMode.Send &&
            status == OutboxStatus.Pending

    internal fun Held.isActiveForSchedule(scope: String): Boolean =
        normalizeDashboardScope(dashboard) == scope &&
            mode == HeldSendMode.Send &&
            (status == OutboxStatus.Pending || status == OutboxStatus.Sending)

    @Synchronized
    fun add(sessionKey: String, held: Held): Boolean {
        if (sessionKey.isBlank()) return false
        val prev = snapshotLocked()
        val list = bySession.getOrPut(sessionKey) { mutableListOf() }
        if (list.none { it.id == held.id }) list += held
        val pruned = pruneLocked(clock())
        return commitLocked(prev, if (pruned) null else sessionKey)
    }

    /** Held sends in the order they were typed, excluding any expired entries even if disk prune failed. */
    @Synchronized
    fun all(sessionKey: String): List<Held> {
        pruneAndPersistIfNeededLocked()
        val nowMs = clock()
        return bySession[sessionKey].orEmpty().filterNot { isExpired(it, nowMs) }
    }

    /** True when [dashboardScope] has a runnable plain-Send head entry (or a pending settlement / in-flight Sending head). */
    @Synchronized
    fun hasPendingForDashboard(
        dashboardScope: String,
        includeOpen: Boolean = false,
        includeSending: Boolean = false,
    ): Boolean {
        pruneAndPersistIfNeededLocked()
        val nowMs = clock()
        val scope = normalizeDashboardScope(dashboardScope)
        return scope.isNotEmpty() && bySession.entries.any { (key, list) ->
            (includeOpen || key !in screens.values) &&
                list.firstOrNull { !isExpired(it, nowMs) }?.let { head ->
                    (if (includeSending) head.isActiveForSchedule(scope) else head.isRunnableFor(scope)) ||
                        (normalizeDashboardScope(head.dashboard) == scope && hasPendingSettlementLocked(key, head.id))
                } == true
        }
    }

    @Synchronized
    fun remove(sessionKey: String, id: String, wasDelivered: Boolean = true): Boolean {
        val list = bySession[sessionKey] ?: return true
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return true
        val prev = snapshotLocked()
        val removed = list.removeAt(index)
        if (!wasDelivered) adjustPriorCountsAfterRemoval(list, index, removed.text.trim())
        if (list.isEmpty()) bySession.remove(sessionKey)
        if (!commitLocked(prev, sessionKey)) return false
        pendingSettlements.remove(sessionKey to id)
        if (wasDelivered) recordDeliveredLocked(id) else deliveredIds.remove(id)
        return true
    }

    /** Persists removal of an acknowledged send; records pending removal if disk write fails so the RPC is never repeated. */
    @Synchronized
    internal fun settleDelivered(sessionKey: String, id: String): Boolean {
        if (remove(sessionKey, id, wasDelivered = true)) return true
        if (bySession[sessionKey]?.any { it.id == id } == true) {
            pendingSettlements[sessionKey to id] = PendingSettlement.RemoveDelivered
        }
        return false
    }

    /** Persists Pending rollback after an RPC error/cancel; records pending rollback if disk write fails so Sending never strands. */
    @Synchronized
    internal fun settlePending(sessionKey: String, id: String, possiblySent: Boolean, clearError: Boolean = false): Boolean {
        if (markPending(sessionKey, id, possiblySent = possiblySent, clearError = clearError)) {
            pendingSettlements.remove(sessionKey to id)
            return true
        }
        if (bySession[sessionKey]?.any { it.id == id && it.status == OutboxStatus.Sending } == true) {
            pendingSettlements[sessionKey to id] = PendingSettlement.MarkPending(possiblySent, clearError)
        }
        return false
    }

    /** Persists Failed state after a permanent error; records pending settlement for in-flight Sending entries if disk write fails. */
    @Synchronized
    internal fun settleFailed(sessionKey: String, id: String, errorMessage: String): Boolean {
        if (markFailed(sessionKey, id, errorMessage)) {
            pendingSettlements.remove(sessionKey to id)
            return true
        }
        if (bySession[sessionKey]?.any { it.id == id && it.status == OutboxStatus.Sending } == true) {
            pendingSettlements[sessionKey to id] = PendingSettlement.MarkFailed(errorMessage)
        }
        return false
    }

    /** Replays any post-RPC settlements for [sessionKey] whose disk write previously failed without repeating RPCs. */
    @Synchronized
    internal fun flushPendingSettlements(sessionKey: String): SettlementFlushResult {
        val matchingKeys = pendingSettlements.keys.filter { it.first == sessionKey }
        if (matchingKeys.isEmpty()) return SettlementFlushResult(allPersisted = true)
        val list = bySession[sessionKey]
        if (list == null) {
            matchingKeys.forEach(pendingSettlements::remove)
            return SettlementFlushResult(allPersisted = true)
        }
        val prev = snapshotLocked()
        var deliveredCount = 0
        val newlyDeliveredIds = mutableListOf<String>()
        val newlyFailed = mutableListOf<Held>()
        var mutated = false
        for (compoundKey in matchingKeys) {
            val id = compoundKey.second
            val settlement = pendingSettlements[compoundKey] ?: continue
            val index = list.indexOfFirst { it.id == id }
            if (index < 0) continue
            val entry = list[index]
            when (settlement) {
                PendingSettlement.RemoveDelivered -> {
                    list.removeAt(index)
                    deliveredCount++
                    newlyDeliveredIds += id
                    mutated = true
                }
                is PendingSettlement.MarkPending -> {
                    list[index] = entry.copy(
                        status = OutboxStatus.Pending,
                        possiblySent = settlement.possiblySent,
                        errorMessage = if (settlement.clearError) null else entry.errorMessage,
                    )
                    mutated = true
                }
                is PendingSettlement.MarkFailed -> {
                    val updated = entry.copy(status = OutboxStatus.Failed, errorMessage = settlement.errorMessage)
                    list[index] = updated
                    newlyFailed += updated
                    mutated = true
                }
            }
        }
        if (list.isEmpty()) bySession.remove(sessionKey)
        if (mutated && !commitLocked(prev, sessionKey)) {
            return SettlementFlushResult(allPersisted = false)
        }
        matchingKeys.forEach(pendingSettlements::remove)
        newlyDeliveredIds.forEach(::recordDeliveredLocked)
        return SettlementFlushResult(allPersisted = true, deliveredCount = deliveredCount, failedEntries = newlyFailed)
    }

    /**
     * Reconciles `possiblySent` pending entries for [dashboardScope] and [profile] against resumed [messages].
     * Prefers confirmed [ChatMessage.submissionId] identity matches; when no submission identity proves arrival
     * and text heuristic cannot confirm delivery, marks the entry [OutboxStatus.Failed] so it is never auto-resent
     * or silently deleted while giving the user Retry/Dismiss actions in chat.
     */
    @Synchronized
    fun reconcileArrived(
        sessionKey: String,
        messages: List<ChatMessage>,
        dashboardScope: String? = null,
        profile: String? = null,
        allowTextHeuristic: Boolean = false,
    ): Boolean = reconcileArrivedDetailed(sessionKey, messages, dashboardScope, profile, allowTextHeuristic).arrivedAny

    @Synchronized
    internal fun reconcileArrivedDetailed(
        sessionKey: String,
        messages: List<ChatMessage>,
        dashboardScope: String? = null,
        profile: String? = null,
        allowTextHeuristic: Boolean = false,
    ): ReconcileResult {
        pruneAndPersistIfNeededLocked()
        val nowMs = clock()
        val list = bySession[sessionKey] ?: return ReconcileResult()
        val originScope = normalizeDashboardScope(dashboardScope)
        val originProfile = normalizeProfileScope(profile)
        fun matchesScope(entry: Held): Boolean =
            !isExpired(entry, nowMs) &&
                normalizeDashboardScope(entry.dashboard) == originScope &&
                normalizeProfileScope(entry.profile) == originProfile
        if (list.none { it.possiblySent && it.status == OutboxStatus.Pending && matchesScope(it) }) return ReconcileResult()
        val prev = snapshotLocked()
        val resumedUsers = messages.filter { it.role == Role.User && !it.pending && it.sendFailedError == null }
        val resumedSubmissionIds = resumedUsers.mapNotNullTo(HashSet()) { it.submissionId?.trim()?.takeIf { s -> s.isNotEmpty() } }
        val minCountNeeded = mutableMapOf<String, Int>()
        var arrivedAny = false
        var mutated = false
        val retiredIds = mutableListOf<String>()
        val ambiguousFailed = mutableListOf<Held>()
        val iter = list.listIterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (!entry.possiblySent || entry.status != OutboxStatus.Pending || !matchesScope(entry)) continue
            val text = entry.text.trim()
            val entrySubId = entry.submissionId.trim()
            if (entrySubId.isNotEmpty() && entrySubId in resumedSubmissionIds) {
                iter.remove()
                retiredIds += entry.id
                arrivedAny = true
                mutated = true
                continue
            }
            // Count resumed user rows matching this text, excluding rows whose non-null submissionId proves a different send.
            val candidateCount = resumedUsers.count { msg ->
                msg.text.trim() == text &&
                    (msg.submissionId.isNullOrBlank() || entrySubId.isEmpty() || msg.submissionId.trim() == entrySubId)
            }
            val baseline = entry.priorMatchingUserCount
            when {
                candidateCount == 0 -> {
                    iter.set(entry.copy(possiblySent = false))
                    mutated = true
                }
                baseline != null && candidateCount <= maxOf(baseline, minCountNeeded[text] ?: 0) -> {
                    iter.set(entry.copy(possiblySent = false))
                    mutated = true
                }
                allowTextHeuristic && baseline != null -> {
                    val needed = maxOf(baseline, minCountNeeded[text] ?: 0)
                    minCountNeeded[text] = needed + 1
                    iter.remove()
                    retiredIds += entry.id
                    arrivedAny = true
                    mutated = true
                }
                else -> {
                    // Matching text row exists without submissionId proof: mark Failed so the user can Retry or Dismiss.
                    val failed = entry.copy(
                        status = OutboxStatus.Failed,
                        errorMessage = tr("Could not confirm delivery. Check above, then Retry or Dismiss."),
                    )
                    iter.set(failed)
                    ambiguousFailed += failed
                    mutated = true
                }
            }
        }
        if (list.isEmpty()) bySession.remove(sessionKey)
        if (mutated && !commitLocked(prev, sessionKey)) return ReconcileResult(persisted = false)
        retiredIds.forEach(::recordDeliveredLocked)
        return ReconcileResult(arrivedAny = arrivedAny, ambiguousFailed = ambiguousFailed, persisted = true)
    }

    @Synchronized
    fun markPossiblySent(sessionKey: String, id: String): Boolean =
        update(sessionKey, id) { it.copy(possiblySent = true) }

    @Synchronized
    fun markSending(sessionKey: String, id: String): Boolean {
        pruneAndPersistIfNeededLocked()
        val nowMs = clock()
        return update(sessionKey, id, guard = { it.status == OutboxStatus.Pending && !isExpired(it, nowMs) }) {
            it.copy(status = OutboxStatus.Sending)
        }
    }

    @Synchronized
    fun markPending(sessionKey: String, id: String, possiblySent: Boolean? = null, clearError: Boolean = true): Boolean =
        update(sessionKey, id) {
            it.copy(status = OutboxStatus.Pending, possiblySent = possiblySent ?: it.possiblySent, errorMessage = if (clearError) null else it.errorMessage)
        }

    /** Marks [id] permanently failed; returns false if it was already removed (e.g. Sign Out) or save failed. */
    @Synchronized
    fun markFailed(sessionKey: String, id: String, errorMessage: String): Boolean =
        update(sessionKey, id) { it.copy(status = OutboxStatus.Failed, errorMessage = errorMessage) }

    /** Transitions a Failed entry back to Pending while keeping its stable [Held.submissionId]. */
    @Synchronized
    fun retry(sessionKey: String, id: String): Boolean =
        update(sessionKey, id, guard = { it.status == OutboxStatus.Failed }) {
            it.copy(status = OutboxStatus.Pending, possiblySent = false, errorMessage = null)
        }

    /**
     * Removes only the held entries belonging to [dashboardUrl] (normalized match), including any
     * unmigrated entries in a retained legacy plaintext file. Always revokes matching entries in
     * memory so disk-write failures never leave revoked work runnable; records a pending purge to
     * replay when storage recovers.
     */
    @Synchronized
    fun clearDashboard(dashboardUrl: String): Boolean {
        val target = normalizeDashboardScope(dashboardUrl).ifEmpty { return true }
        val removedIds = mutableSetOf<String>()
        var changed = false
        bySession.entries.removeAll { (_, list) ->
            val before = list.size
            list.removeAll { entry ->
                val matches = normalizeDashboardScope(entry.dashboard) == target
                if (matches) removedIds += entry.id
                matches
            }
            if (list.size != before) changed = true
            list.isEmpty()
        }
        val legacyOk = purgeLegacyDashboardLocked(target)
        if (!changed && !pendingClearAll && target !in pendingClearedDashboards) {
            if (!legacyOk) {
                pendingClearedDashboards += target
                bumpRevision()
            }
            return legacyOk
        }
        pendingSettlements.keys.removeAll { it.second in removedIds }
        deliveredIds.removeAll(removedIds)
        val storageOk = save()
        val persisted = storageOk && legacyOk
        if (persisted) {
            pendingClearedDashboards.remove(target)
        } else {
            pendingClearedDashboards += target
        }
        bumpRevision()
        return persisted
    }

    /** Moves held sends from [from] to [to] when fallback resolution discovers the real stored id. */
    @Synchronized
    fun rekey(from: String, to: String): Boolean {
        if (from.isBlank() || to.isBlank() || from == to) return true
        val activeDrains = sending.value
        if (from in activeDrains || to in activeDrains) return false
        if (bySession[from]?.any { it.status == OutboxStatus.Sending } == true) return false
        val prev = snapshotLocked()
        val moved = bySession.remove(from) ?: return true
        val dest = bySession.getOrPut(to) { mutableListOf() }
        moved.forEach { held -> if (dest.none { it.id == held.id }) dest += held }
        if (!commitLocked(prev)) return false
        val movedSettlements = pendingSettlements.entries.filter { it.key.first == from }.map { it.key to it.value }
        movedSettlements.forEach { (oldKey, settlement) ->
            pendingSettlements.remove(oldKey)
            pendingSettlements[to to oldKey.second] = settlement
        }
        return true
    }

    /** [screen] now shows [sessionKey] (null: it closed). */
    @Synchronized
    fun showing(screen: Any, sessionKey: String?) {
        val previous = if (sessionKey.isNullOrBlank()) screens.remove(screen) else screens.put(screen, sessionKey)
        if (previous != null && previous != sessionKey && previous !in screens.values && !bySession[previous].isNullOrEmpty()) {
            bumpRevision(previous)
        }
    }

    /** Returns once [sendWaiting] is not sending [sessionKey]'s held messages. */
    suspend fun awaitIdle(sessionKey: String) {
        sending.first { sessionKey !in it }
    }

    @Synchronized
    internal fun claimForDrain(originScope: String, tried: Set<String>): String? {
        pruneAndPersistIfNeededLocked()
        return claim(originScope, tried, requirePendingHead = true)
    }

    @Synchronized
    internal fun releaseDrain(sessionKey: String) {
        val wasClaimed = sessionKey in sending.value
        sending.update { it - sessionKey }
        if (wasClaimed && (sessionKey in screens.values || sessionKey in rekeyWaiters.values)) {
            bumpRevision(sessionKey)
        }
    }

    /**
     * Sends the held messages of every chat of the current dashboard that no
     * screen has open, in the order they were typed. Each stays saved until
     * its send returns. A chat stops at the first message the app can't
     * safely send by itself (a steer, queue or interrupt, or one that may
     * already have reached Hermes); its chat handles the rest when opened.
     */
    suspend fun sendWaiting(
        dashboard: () -> String?,
        resume: suspend (stored: String, profile: String?) -> String?,
        send: suspend (live: String, text: String) -> Unit,
    ) {
        val origin = normalizeDashboardScope(dashboard()).takeIf { it.isNotEmpty() } ?: return
        val tried = mutableSetOf<String>()
        while (true) {
            val key = claim(origin, tried, requirePendingHead = false) ?: return
            tried += key
            try {
                deliverChat(key, resume, send) { held ->
                    held.isRunnableFor(origin) && !held.possiblySent && normalizeDashboardScope(dashboard()) == origin
                }
            } finally {
                releaseDrain(key)
            }
        }
    }

    /** Sends [key]'s held messages in order while the next one is [ready]. */
    private suspend fun deliverChat(
        key: String,
        resume: suspend (stored: String, profile: String?) -> String?,
        send: suspend (live: String, text: String) -> Unit,
        ready: (Held) -> Boolean,
    ) {
        fun next() = all(key).firstOrNull()?.takeIf(ready)
        val first = next() ?: return
        // A resume that fails sent nothing: the messages wait for the next connect.
        val live = try {
            resume(key, first.profile)
        } catch (t: Throwable) {
            if (t is CancellationException && t !is TimeoutCancellationException) throw t
            null
        } ?: return
        while (true) {
            val held = next() ?: return
            try {
                send(live, held.text)
                DiagTraces.send.note(DiagTraces.send.tapOf(held.id), "Hermes took it")
                remove(key, held.id)
            } catch (t: Throwable) {
                DiagTraces.send.note(DiagTraces.send.tapOf(held.id), "Send", error = t)
                // A timeout or a dropped answer may follow a written frame: its chat checks the transcript.
                if (!certainlyNotSent(t)) markPossiblySent(key, held.id)
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                return
            }
        }
    }

    /** Marks the next chat [sendWaiting] may send as being sent; null when none is left. */
    @Synchronized
    private fun claim(originScope: String, tried: Set<String>, requirePendingHead: Boolean): String? {
        pruneAndPersistIfNeededLocked()
        val nowMs = clock()
        if (originScope.isBlank()) return null
        val key = bySession.entries.firstOrNull { (key, list) ->
            val live = list.filterNot { isExpired(it, nowMs) }
            key !in tried && key !in screens.values && key !in sending.value &&
                if (requirePendingHead) {
                    live.firstOrNull()?.let { head ->
                        head.isRunnableFor(originScope) ||
                            (normalizeDashboardScope(head.dashboard) == originScope && hasPendingSettlementLocked(key, head.id))
                    } == true
                } else {
                    live.any { normalizeDashboardScope(it.dashboard) == originScope }
                }
        }?.key ?: return null
        sending.update { it + key }
        return key
    }

    @Synchronized
    internal fun registerRekeyWaiter(screen: Any, targetKey: String?) {
        if (targetKey.isNullOrBlank()) rekeyWaiters.remove(screen) else rekeyWaiters[screen] = targetKey
    }

    @Synchronized
    internal fun registerObserver(screen: Any, observer: () -> Unit) {
        screenObservers[screen] = observer
    }

    @Synchronized
    internal fun unregisterObserver(screen: Any) {
        screenObservers.remove(screen)
        rekeyWaiters.remove(screen)
    }

    /**
     * Sign Out wipes all held entries as iOS does on an account change (and tests start clean).
     * Always revokes entries in memory, deletes any retained legacy plaintext file, and falls back
     * to [OutboxStorage.removeSync] if [save] fails, recording a pending purge if revocation fails.
     */
    @Synchronized
    fun clear(): Boolean {
        bySession.clear()
        screens.clear()
        rekeyWaiters.clear()
        pendingSettlements.clear()
        deliveredIds.clear()
        screenObservers.clear()
        val legacyCleared = deleteLegacyFileLocked()
        val target = storage
        val storageCleared = if (target == null) {
            true
        } else {
            save() || runCatching { target.removeSync(STORAGE_KEY) }.getOrDefault(false)
        }
        val persisted = storageCleared && legacyCleared
        if (persisted) {
            pendingClearAll = false
            pendingClearedDashboards.clear()
        } else {
            pendingClearAll = true
            pendingClearedDashboards.clear()
        }
        bumpRevision()
        return persisted
    }
}

/** A file past the attachment limit, refused with the ceiling's own words. */
class AttachmentTooLarge(message: String) : Exception(message)

private data class DetachKey(val dashboardId: String, val profile: String, val sessionId: String)

/** Shared per-connection pending `image.detach` registry so reopening a chat keeps blocked sends gated. */
private object PendingImageDetaches {
    private val byConnection = java.util.WeakHashMap<ConduitConnection, MutableMap<DetachKey, MutableSet<String>>>()

    @Synchronized
    fun add(connection: ConduitConnection, keys: Set<DetachKey>, path: String) {
        if (keys.isEmpty() || path.isBlank()) return
        val map = byConnection.getOrPut(connection) { mutableMapOf() }
        for (key in keys) map.getOrPut(key) { LinkedHashSet() }.add(path)
    }

    @Synchronized
    fun remove(connection: ConduitConnection, keys: Set<DetachKey>, path: String) {
        val map = byConnection[connection] ?: return
        for (key in keys) {
            val set = map[key] ?: continue
            set.remove(path)
            if (set.isEmpty()) map.remove(key)
        }
        if (map.isEmpty()) byConnection.remove(connection)
    }

    @Synchronized
    fun paths(connection: ConduitConnection, keys: Set<DetachKey>): List<String> {
        val map = byConnection[connection] ?: return emptyList()
        return LinkedHashSet<String>().apply {
            for (key in keys) map[key]?.let(::addAll)
        }.toList()
    }
}

/** How a held message goes out once the connection is back. */
enum class HeldSendMode { Send, Queue, Steer, Interrupt }

/**
 * Whether [t] is a transient closed-socket failure (`net/RpcSocket.kt`): the
 * next reconnect retries, so it must not leave a stale [ChatState.error].
 */
internal fun isSocketDown(t: Throwable): Boolean = t is RpcSocketClosedException

/**
 * Whether a closed-socket failure happened before the frame was written.
 * `RpcSocket.call` throws these three itself (`net/RpcSocket.kt` for a
 * socket already closed, a mismatched socket generation, or when `send`
 * refused the frame). The fourth shape, `socket closed[: …]` from `socketDown`,
 * fails calls whose frame WAS written and only the answer was lost, so Hermes
 * may have the message and it must not be resent blindly.
 */
internal fun certainlyNotSent(t: Throwable): Boolean =
    t is RpcSocketClosedException &&
        (t.message == "socket is not open" ||
            t.message == "socket closed before frame could be sent" ||
            t.message == "connection changed")

/** Where the open chat comes from. */
sealed interface ChatSource {
    /**
     * Existing chat by STORED id; `session.resume`. [profile] is the chat's
     * own profile when it isn't the dashboard's (a bot's chat lives in the
     * bot profile's state.db); null resumes on the dashboard's, as before.
     */
    data class Stored(
        val stored: String,
        val profile: String? = null,
        /** Alternate ids for the same chat, tried on `not_found` until initial resume succeeds (issue #145). */
        val alternateSessionIds: List<String> = emptyList(),
    ) : ChatSource

    /** New chat; `session.create`, in [cwd] (a project's folder) and [profile] when given. */
    data class New(val cwd: String? = null, val profile: String? = null) : ChatSource
}
