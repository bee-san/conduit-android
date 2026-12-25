package app.conduit.android.ui

import app.conduit.android.data.BotWorkApi
import app.conduit.android.data.BusyInputMode
import app.conduit.android.data.ChatIds
import app.conduit.android.data.Connection
import app.conduit.android.data.ConnectionStatus
import app.conduit.android.data.Credentials
import app.conduit.android.data.HermesInboxListResponse
import app.conduit.android.data.ModelSwitchOutcome
import app.conduit.android.data.NeedsYouApi
import app.conduit.android.data.NotifierPluginCapabilities
import app.conduit.android.data.ProfileConfigOptions
import app.conduit.android.data.ProfileConfigSchema
import app.conduit.android.data.ProfileSettingValue
import app.conduit.android.data.Resumed
import app.conduit.android.net.SocketState
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ApprovalRespondOutcome
import app.conduit.android.proto.BotChatLookupRow
import app.conduit.android.proto.BotRosterSnapshot
import app.conduit.android.proto.ReplySpeeds
import app.conduit.android.proto.ClarifyOutcome
import app.conduit.android.proto.ConnectionAnswer
import app.conduit.android.proto.ContextBreakdown
import app.conduit.android.proto.ProjectSessionDetail
import app.conduit.android.proto.ProjectSummary
import app.conduit.android.proto.ReactionResult
import app.conduit.android.proto.ReactionTarget
import app.conduit.android.proto.RedirectOutcome
import app.conduit.android.proto.SessionCompress
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.SessionControlAnswer
import app.conduit.android.proto.SessionControlSnapshot
import app.conduit.android.proto.SessionSummary
import app.conduit.android.proto.SessionUsageReadout
import app.conduit.android.proto.SlashCatalog
import app.conduit.android.proto.SlashExecResult
import app.conduit.android.proto.StreamEvent
import app.conduit.android.proto.WorkspaceFolders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The slice of [Connection] the ViewModels need, behind an interface so tests
 * pass fakes. No Android types; no Context.
 */
interface ConduitConnection {
    /** Connection lifecycle. */
    val state: StateFlow<SocketState>
    val dashboardProfile: StateFlow<String?>

    /**
     * What the chat header's dot and ⋯ menu say about the socket, after iOS
     * `ConnectionStatusIndicator` (RootView.swift:1021-1060).
     */
    val status: StateFlow<ConnectionStatus>

    /** Parsed protocol events. */
    val events: SharedFlow<StreamEvent>

    /** Emitted once after each successful reconnect reopen. */
    val reconnected: SharedFlow<Unit>

    /** Last auth error; [AuthError.BadCredentials] stops reconnecting. */
    val lastError: StateFlow<app.conduit.android.net.AuthError?>

    /** Host `conduit_push` plugin capabilities (`GET /api/plugins/conduit_push/capabilities`). */
    val pluginCapabilities: StateFlow<NotifierPluginCapabilities>
        get() = DEFAULT_PLUGIN_CAPABILITIES

    val servesBotWorkstreams: Boolean get() = pluginCapabilities.value.servesBotWorkstreams
    val servesBotWorkSettings: Boolean get() = pluginCapabilities.value.servesBotWorkSettings
    val usesConduitProfileParam: Boolean get() = pluginCapabilities.value.usesConduitProfileParam
    val servesWaitingList: Boolean get() = pluginCapabilities.value.servesWaitingList
    val servesWorkAdopt: Boolean get() = pluginCapabilities.value.servesWorkAdopt
    val servesWorkCallEnded: Boolean get() = pluginCapabilities.value.servesWorkCallEnded

    /** Refreshes `GET /api/plugins/conduit_push/capabilities`. */
    suspend fun refreshPluginCapabilities(): NotifierPluginCapabilities = pluginCapabilities.value

    /** Resume saved credentials without requiring initial connect (offline at launch). */
    fun resumeSaved(c: Credentials)

    suspend fun signIn(c: Credentials)
    /**
     * Switches the active profile on the current dashboard, reusing the open WebSocket
     * and REST cookies when possible; defaults to [signIn] for test fakes.
     */
    suspend fun switchProfile(c: Credentials) {
        signIn(c)
    }
    fun signOut()
    fun savedCredentials(): Credentials?

    /** Settings > Connection > Cloudflare Access: saves the token without reconnecting (blank id clears it). */
    fun updateCloudflareAccess(clientId: String, clientSecret: String) {}

    /** Settings > Connection > Cloudflare Access > Clear. */
    fun clearCloudflareAccess() {}

    /**
     * A message waits for the connection: the quiet return window ends, so
     * the status explains the wait (iOS `endQuietReturn`,
     * AppState+PendingSend.swift:193).
     */
    fun endQuietReturn()

    suspend fun sessions(): List<SessionSummary>
    suspend fun profiles(): List<String>

    /** `profiles.list` as the bot roster; null when this connection has none. */
    suspend fun botRoster(): BotRosterSnapshot? = null

    /** The profile's "Bot Chat" rows; null reads as a failed lookup. */
    suspend fun findBotChatSession(profile: String): List<BotChatLookupRow>? = null

    /** Creates the profile's forever chat; its stored id, if the gateway named one. */
    suspend fun createBotChat(profile: String): String? = null

    /** `session.create {}` -> ChatIds(live, stored). */
    suspend fun createSession(): ChatIds

    /** `session.create {profile?}` -> ChatIds(live, stored) without switching active credentials. */
    suspend fun createSession(profile: String?): ChatIds = createSession()

    /** Resolve a runtime or stored session id to its durable stored id when known. */
    fun durableIdFor(id: String): String? = null

    /**
     * `session.create` in a project's folder (iOS `createNewSession(cwd:inProfile:)`).
     * A connection with no folder support starts a plain chat.
     */
    suspend fun createSessionIn(cwd: String, profile: String?): ChatIds = createSession()

    /**
     * `session.resume {session_id, cols:96, source:"desktop", profile?}`.
     * [profile] is the chat's own profile when it isn't the dashboard's (a
     * bot's chat lives in the bot profile's state.db).
     */
    suspend fun resume(stored: String, profile: String? = null, expectedGeneration: Int? = null): Resumed

    /** `prompt.submit {session_id (live), text[, attachments, voice_turn]}`; [images] are the staged picture paths. */
    suspend fun send(
        id: String,
        text: String,
        images: List<String> = emptyList(),
        submissionId: String? = null,
        expectedGeneration: Int? = null,
        profile: String? = null,
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
    )

    /** `prompt.submit {session_id, text, queued: true}`: the next turn, after the running one. */
    suspend fun sendQueued(
        id: String,
        text: String,
        images: List<String> = emptyList(),
        submissionId: String? = null,
        voiceTurn: Boolean = false,
        spoken: Boolean = voiceTurn,
    )

    /** `session.redirect {session_id, text[, execution_generation]}`: steer the running turn. */
    suspend fun redirect(id: String, text: String): RedirectOutcome

    /** The profile's busy input mode (`config.set {key:"busy", value:"status"}`). */
    suspend fun busyInputMode(): BusyInputMode

    /** Switches one chat's model without changing the profile default. */
    suspend fun setSessionModel(sessionId: String, provider: String, model: String, confirmed: Boolean = false): ModelSwitchOutcome =
        ModelSwitchOutcome(model = model)

    /** Sets reasoning effort for one chat without changing the profile default. */
    suspend fun setSessionReasoning(sessionId: String, effort: String) {}

    /** `message.react {session_id, author, emoji | null, row_id | newest_role}`. */
    suspend fun react(id: String, target: ReactionTarget, emoji: String?): ReactionResult

    /** `commands.catalog {session_id?}`. */
    suspend fun slashCatalog(id: String?): SlashCatalog

    /** `slash.exec {session_id, command}` (with `command.dispatch` fallback) -> parsed action. */
    suspend fun slashExec(id: String, command: String): SlashExecResult

    /** `session.control.read {session_id}`: the chat's goal, loop and heartbeat. */
    suspend fun sessionControl(id: String): SessionControlSnapshot?

    /** `session.control {session_id, action, args?}`; [index] is a criterion's place, from 1. */
    suspend fun runSessionControl(id: String, action: SessionControlAction, index: Int? = null): SessionControlAnswer

    /** `session.interrupt {session_id (live)[, execution_generation]}`. */
    suspend fun interrupt(id: String)

    /** `session.undo {session_id (live), intent: "retry"}`: rewind the last user turn. */
    suspend fun retry(id: String)

    /**
     * `session.branch {session_id (live), count?, idempotency_key?}`: a copy of
     * the chat through [throughCount] user/assistant messages; the new STORED id.
     */
    suspend fun branchSession(id: String, throughCount: Int?, idempotencyKey: String?): String

    /**
     * Answers a chat approval: a session authority's prompt (one with an
     * [Approval.executionGeneration]) with exactly `approval.respond
     * {session_id, execution_generation, prompt_id, choice}`; a live
     * `approval` server request with its result frame; otherwise
     * `approval.respond {session_id, request_id, choice}`. Throws when the
     * answer was refused or not sent; every outcome settles the card.
     */
    suspend fun answerApproval(a: Approval, choice: String): ApprovalRespondOutcome

    /**
     * Answers an approval drawn from a push/`/waiting` row whose chat could
     * not be resumed, through the host plugin's `POST /waiting/approval`
     * (#145): [choice] is only `once` or `deny` there — the caller maps an
     * approve-side choice to `once`. The default (a connection with no
     * dashboard route) answers nothing.
     */
    suspend fun answerWaitingApproval(
        a: Approval,
        choice: String,
        profile: String?,
    ): app.conduit.android.push.ApprovalAnswerOutcome =
        app.conduit.android.push.ApprovalAnswerOutcome.Failed

    // --- clarify (plan 2, task 2.4) ---

    /**
     * Answers one question of a `clarify` request: `clarify.lock` for a
     * gateway qid, the request's response frame when [questionId] is null;
     * a session authority's prompt (an [executionGeneration] given, with the
     * chat's [sessionId]) with exactly `clarify.respond {session_id,
     * execution_generation, prompt_id, answer}`.
     */
    suspend fun answerClarify(
        requestId: String,
        questionId: String?,
        answer: String,
        sessionId: String? = null,
        executionGeneration: Long? = null,
    ): ClarifyOutcome

    suspend fun respondToInputPrompt(requestId: String, value: String) {
        throw app.conduit.android.net.RpcSocketClosedException("socket is not open")
    }

    /** Answers the connect card of operation [opId] in the chat [sessionId]. */
    suspend fun answerConnection(opId: String, sessionId: String, answer: ConnectionAnswer) {
        throw app.conduit.android.net.RpcSocketClosedException("socket is not open")
    }

    // --- chat management (plan 2, task 2.2) ---

    /**
     * `session.title {session_id, title}` -> the title kept; on a
     * session-authority host, the `session.mutate` rename instead.
     */
    suspend fun renameSession(sessionId: String, title: String): String

    /** `PATCH /api/sessions/{id} {pinned}`. */
    suspend fun setPinned(sessionId: String, pinned: Boolean, profile: String)

    /** `PATCH /api/sessions/{id} {archived}`. */
    suspend fun setArchived(sessionId: String, archived: Boolean, profile: String)

    /** `PATCH /api/sessions/{id} {unread}`: the shared read watermark (`docs/protocol/plan2.md` §12). */
    suspend fun setUnread(sessionId: String, unread: Boolean, profile: String)

    /** `DELETE /api/sessions/{id}` with the mutation identity. */
    suspend fun deleteSession(sessionId: String, profile: String)

    /** The Done plugin's marks for one profile. */
    suspend fun doneIds(profile: String): Set<String>

    /** Marks a chat done (or open again); the marks the plugin answers, when it does. */
    suspend fun setDone(sessionIds: List<String>, done: Boolean, profile: String): Set<String>?

    /**
     * A `::preview` page's HTML from the host, decoded and size-checked; null
     * when it can't be read and the file card shows instead.
     */
    suspend fun readPreview(path: String): String?

    // --- review cards (plan 2, task 2.6) ---

    /** A review's round from the plugin (`GET /boards/reviews`), or null. */
    suspend fun reviewRound(id: String, round: Int?): kotlinx.serialization.json.JsonObject?

    /** Posts a card's tap (`POST /boards/taps`); true when the plugin took it. */
    suspend fun tapCard(body: kotlinx.serialization.json.JsonObject): Boolean

    // --- attachments and pictures (plan 2, task 2.3) ---

    /** `image.attach_bytes {session_id, content_base64, filename}` -> staged path. */
    suspend fun attachImage(id: String, base64: String, filename: String): String?

    /** `image.detach {session_id, path}`: takes a staged picture back. */
    suspend fun detachImage(id: String, path: String)

    /** `file.attach {session_id, data_url, name}` -> the prompt's `@file:` reference. */
    suspend fun attachFile(id: String, dataUrl: String, name: String): String?

    /** [attachFile] over HTTP, for a [file] too large for one socket frame. */
    suspend fun uploadFile(id: String, file: java.io.File, name: String): String?

    /** An OkHttp client that signs the dashboard's pictures; null without one. */
    suspend fun pictureClient(): okhttp3.OkHttpClient?

    /** A picture's bounded bytes, for the viewer's Share and Save. */
    suspend fun readPicture(url: String): ByteArray?

    /**
     * A gateway file streamed to [destination] past the data-URL bound (a
     * large reply video). Default: no download, so delegates and fakes
     * without the route stay honestly empty.
     */
    suspend fun downloadGatewayFile(path: String, destination: java.io.File, profile: String? = null): Boolean = false

    // --- context and compression (plan 2, task 2.7 slice A) ---

    /** `session.context_breakdown {session_id}`. */
    suspend fun contextBreakdown(id: String): ContextBreakdown

    /** `session.compress {session_id}`: the chat's `/compress`. */
    suspend fun compressSession(id: String): SessionCompress

    /** One chat's tokens and cost from the notifier plugin. */
    suspend fun sessionUsage(sessionId: String, profile: String): SessionUsageReadout

    /** Each reply's tokens per second (Settings > Chat > Reply speed); null when unavailable. */
    suspend fun replySpeeds(sessionId: String, profile: String): ReplySpeeds? = null

    // --- projects (plan 2, task 2.7 slice B) ---

    /** `projects.tree {preview_limit, profile?}`. */
    suspend fun projects(profile: String? = null): List<ProjectSummary>

    /** `projects.project_sessions {project_id, profile?}`. */
    suspend fun projectSessions(projectId: String, profile: String? = null): ProjectSessionDetail?

    /** `projects.create {name, folders, primary_path, use}`. */
    suspend fun createProject(name: String, folders: List<String>): ProjectSummary?

    /** `projects.update {id, name}`. */
    suspend fun renameProject(projectId: String, name: String)

    /** `projects.delete {id}`. */
    suspend fun deleteProject(projectId: String)

    /** A host folder's entries, for the project folder picker. */
    suspend fun workspaceFolders(path: String, profile: String): WorkspaceFolders

    /** A new folder made through the plugin's workspace route. */
    suspend fun makeFolder(root: String, folder: String, name: String, profile: String): String?

    // --- profile settings (Settings > Chat / Memory & delegation /
    // Approvals & safety / Advanced) ---

    /** The active profile's config values for [keys]; unset keys are left out. */
    suspend fun profileSettings(keys: List<String>): Map<String, ProfileSettingValue> = emptyMap()

    /** `GET /api/config/schema`; empty means show every setting. */
    suspend fun profileConfigSchema(): ProfileConfigSchema = ProfileConfigSchema()

    /** The choices dynamic settings gain from the dashboard. */
    suspend fun profileConfigOptions(): ProfileConfigOptions = ProfileConfigOptions()

    /** Saves one config setting; false when it can't be written. */
    suspend fun setProfileSetting(key: String, value: ProfileSettingValue): Boolean = false

    /** The dashboard's Kanban plugin, for the Tasks tab; null when there is no dashboard. */
    fun kanbanApi(): app.conduit.android.data.KanbanApi? = null

    /** The dashboard's scheduled-job routes, for the Tasks tab; null when there is no dashboard. */
    fun cronApi(): app.conduit.android.data.CronApi? = null

    /** True when the current gateway socket advertised `change_events: true` on `gateway.ready`. */
    val sendsChangeEvents: Boolean get() = false

    /** Profile-scoped scheduled-job Inbox listing (`inbox.list`). */
    suspend fun inboxList(limit: Int = HermesInboxListResponse.DEFAULT_LIMIT): HermesInboxListResponse =
        HermesInboxListResponse(emptyList(), 0)

    /** Marks one scheduled-job Inbox item read or unread (`inbox.read`); returns the server's `unread` flag. */
    suspend fun inboxMarkRead(sessionId: String, read: Boolean = true): Boolean = !read

    /** The dashboard Pulse routes, for the Pulse screen; null when there is no dashboard. */
    fun pulseApi(): app.conduit.android.data.PulseApi? = null

    /** The Folder screen reads (the workspace and fs routes); null when there is no dashboard. */
    fun workspaceApi(): app.conduit.android.data.WorkspaceApi? = null

    /** The Artifacts screen's reads (the notifier plugin's list, `/api/fs/read-data-url`); null when there is no dashboard. */
    fun artifactsApi(): app.conduit.android.data.ArtifactsApi? = null

    /** The pages Hermes published for [profile]; null when there is no dashboard. */
    fun pagesApi(profile: String): app.conduit.android.data.PagesApi? = null

    /** Hosted Group Chat calls; null when there is no connection. */
    fun groupsApi(): app.conduit.android.data.GroupsApi? = null

    /** The `display.*` calls of a bot's screen; null when there is no connection. */
    fun botScreenApi(): app.conduit.android.data.BotScreenApi? = null

    /** Dials a screen's RFB stream; null when there is no connection. */
    fun botScreenOpener(): app.conduit.android.data.BotScreenStreamOpener? = null

    /** `session.active_list` for one profile (the chats it has running or waiting); null when unreadable. */
    suspend fun activeSessions(profile: String): kotlinx.serialization.json.JsonElement? = null

    /** The dashboard's plugin routes for any profile (bot directory); null when there is no dashboard. */
    fun dashboardRequest(): app.conduit.android.push.DashboardRequest? = null

    /** [dashboardRequest] that stays with the dashboard signed in to now; null when there is none. */
    fun currentDashboardRequest(): app.conduit.android.push.DashboardRequest? = null

    /** Workstreams & Work Settings API honoring `dashboard-profiles`; null when there is no dashboard. */
    fun botWorkApi(): BotWorkApi? = null

    /** Waiting-list client (`GET /api/plugins/conduit_push/waiting`); null when there is no dashboard. */
    fun needsYouApi(): NeedsYouApi? = null

    /** The notifier plugin's profile-less room routes (files, invites); null when there is no dashboard. */
    fun roomPluginRequest(): app.conduit.android.data.RoomPluginRequest? = null

    /** Bot management (create, edit, pictures, order); null when there is no connection. */
    fun botManager(): app.conduit.android.data.BotManager? = null

    /** `profiles.get_asset` for a bot's picture; null when it has none or can't be read. */
    suspend fun botAvatar(name: String): ByteArray? = null

    // --- Settings > Models & providers, Skills & tools ---

    /** The Model page's catalog and saved default model; null when it can't be read. */
    suspend fun modelDefaults(): app.conduit.android.data.ProfileModelDefaults? = null

    /** Saves the main model and reasoning effort; throws with Hermes' reason when it can't. */
    suspend fun setMainModel(provider: String, model: String, reasoning: String) {}

    /** The profile's installed skills (`GET /api/skills`). */
    suspend fun skills(): List<app.conduit.android.data.CapabilitySkill> = emptyList()

    /** The profile's toolsets (`GET /api/tools/toolsets`). */
    suspend fun toolsets(): List<app.conduit.android.data.CapabilityToolset> = emptyList()

    suspend fun setSkillEnabled(name: String, enabled: Boolean) {}
    suspend fun setSkillLocked(name: String, locked: Boolean) {}
    suspend fun setToolsetEnabled(name: String, enabled: Boolean) {}

    // Skill Hub, Connectors, Plugins (Settings > Skills & tools).
    suspend fun skillHub(): app.conduit.android.data.SkillHubSnapshot = app.conduit.android.data.SkillHubSnapshot()
    suspend fun searchSkillHub(query: String, source: String?): app.conduit.android.data.SkillHubResults =
        app.conduit.android.data.SkillHubResults()
    suspend fun scanHubSkill(identifier: String): app.conduit.android.data.SkillHubScan? = null
    suspend fun hubSkillPreview(identifier: String): String = ""
    suspend fun installHubSkill(identifier: String) {}
    suspend fun removeHubSkill(name: String) {}
    suspend fun updateHubSkills() {}
    suspend fun checkHubSkillUpdates(): List<app.conduit.android.data.HubSkillUpdate> = emptyList()

    suspend fun connectorServers(): List<app.conduit.android.data.ConnectorServer> = emptyList()
    suspend fun connectorCatalog(): List<app.conduit.android.data.ConnectorCatalogEntry> = emptyList()
    suspend fun testConnector(name: String): app.conduit.android.data.ConnectorProbe =
        app.conduit.android.data.ConnectorProbe(false, null, emptyList())
    suspend fun setConnectorEnabled(name: String, enabled: Boolean) {}
    suspend fun removeConnector(name: String) {}
    suspend fun installConnector(entry: app.conduit.android.data.ConnectorCatalogEntry, env: Map<String, String>) {}
    /** Apps signed in through Nous Portal, for [profile] or the one in use; null without a dashboard. */
    fun hostedAppsApi(profile: String? = null): app.conduit.android.data.HostedAppsApi? = null

    fun canManagePlugins(): Boolean = false
    suspend fun agentPlugins(): List<app.conduit.android.data.AgentPluginRow> = emptyList()
    suspend fun pluginCatalog(): List<app.conduit.android.data.PluginCatalogEntry> = emptyList()
    suspend fun setPluginEnabled(plugin: app.conduit.android.data.AgentPluginRow, enabled: Boolean): app.conduit.android.data.PluginChange =
        app.conduit.android.data.PluginChange(false)
    suspend fun updatePlugin(plugin: app.conduit.android.data.AgentPluginRow, acceptCapabilities: Boolean): app.conduit.android.data.PluginUpdate =
        app.conduit.android.data.PluginUpdate.UpToDate
    suspend fun removePlugin(plugin: app.conduit.android.data.AgentPluginRow) {}
    suspend fun installPlugin(entry: app.conduit.android.data.PluginCatalogEntry): app.conduit.android.data.PluginChange =
        app.conduit.android.data.PluginChange(false)

    // Models & providers: fallback and helper models.
    suspend fun fallbackModels(): List<app.conduit.android.data.ProfileFallbackModel> = emptyList()
    suspend fun setFallbackModels(entries: List<app.conduit.android.data.ProfileFallbackModel>) {}
    suspend fun delegateFallbackModels(): app.conduit.android.data.ProfileFallbackChain = app.conduit.android.data.ProfileFallbackChain()
    suspend fun setDelegateFallbackModels(chain: app.conduit.android.data.ProfileFallbackChain) {}
    suspend fun helperModels(): List<app.conduit.android.data.HelperModelSlot> = emptyList()
    suspend fun helperModelsForProfile(profile: String): List<app.conduit.android.data.HelperModelSlot> = helperModels()
    suspend fun setHelperModel(setting: app.conduit.android.data.HelperModelSetting, confirmed: Boolean): app.conduit.android.data.HelperModelSaveResult =
        app.conduit.android.data.HelperModelSaveResult.Saved
    suspend fun setHelperModelForProfile(
        profile: String,
        setting: app.conduit.android.data.HelperModelSetting,
        confirmed: Boolean,
    ): app.conduit.android.data.HelperModelSaveResult = setHelperModel(setting, confirmed)

    companion object {
        private val DEFAULT_PLUGIN_CAPABILITIES: StateFlow<NotifierPluginCapabilities> =
            MutableStateFlow(NotifierPluginCapabilities())
    }
}

/** Adapts the real [Connection] to [ConduitConnection]. */
class ConnectionAdapter(val inner: Connection) : ConduitConnection {
    override val state: StateFlow<SocketState> get() = inner.state
    override val dashboardProfile get() = inner.dashboardProfile
    override val status: StateFlow<ConnectionStatus> get() = inner.status
    override val events: SharedFlow<StreamEvent> get() = inner.events
    override val reconnected: SharedFlow<Unit> get() = inner.reconnected
    override val lastError: StateFlow<app.conduit.android.net.AuthError?> get() = inner.lastError
    override val pluginCapabilities: StateFlow<NotifierPluginCapabilities> get() = inner.pluginCapabilities

    override suspend fun refreshPluginCapabilities(): NotifierPluginCapabilities = inner.refreshPluginCapabilities()

    override fun resumeSaved(c: Credentials) = inner.resumeSaved(c)
    override fun endQuietReturn() = inner.endQuietReturn()
    override suspend fun signIn(c: Credentials) = inner.signIn(c)
    override suspend fun switchProfile(c: Credentials) = inner.switchProfile(c)
    override fun signOut() = inner.signOut()
    override fun savedCredentials(): Credentials? = inner.savedCredentials()
    override fun updateCloudflareAccess(clientId: String, clientSecret: String) =
        inner.updateCloudflareAccess(clientId, clientSecret)
    override fun clearCloudflareAccess() = inner.clearCloudflareAccess()

    override suspend fun sessions(): List<SessionSummary> = inner.sessions()
    override suspend fun profiles(): List<String> = inner.profiles()
    override suspend fun botRoster(): BotRosterSnapshot? = inner.botRoster()
    override suspend fun findBotChatSession(profile: String): List<BotChatLookupRow>? =
        inner.findBotChatSession(profile)
    override suspend fun createBotChat(profile: String): String? = inner.createBotChat(profile)
    override suspend fun createSession(): ChatIds = inner.createSession()
    override suspend fun createSession(profile: String?): ChatIds = inner.createSession(profile)

    override suspend fun createSessionIn(cwd: String, profile: String?): ChatIds =
        inner.createSessionIn(cwd, profile)
    override suspend fun resume(stored: String, profile: String?, expectedGeneration: Int?): Resumed =
        inner.resume(stored, profile, expectedGeneration)
    override suspend fun send(
        id: String,
        text: String,
        images: List<String>,
        submissionId: String?,
        expectedGeneration: Int?,
        profile: String?,
        voiceTurn: Boolean,
        spoken: Boolean,
    ) = inner.send(id, text, images, submissionId, expectedGeneration, profile, voiceTurn, spoken)
    override suspend fun sendQueued(
        id: String,
        text: String,
        images: List<String>,
        submissionId: String?,
        voiceTurn: Boolean,
        spoken: Boolean,
    ) = inner.sendQueued(id, text, images, submissionId, voiceTurn, spoken)
    override suspend fun redirect(id: String, text: String): RedirectOutcome = inner.redirect(id, text)
    override suspend fun busyInputMode(): BusyInputMode = inner.busyInputMode()
    override suspend fun setSessionModel(sessionId: String, provider: String, model: String, confirmed: Boolean): ModelSwitchOutcome =
        inner.setSessionModel(sessionId, provider, model, confirmed)
    override suspend fun setSessionReasoning(sessionId: String, effort: String) = inner.setSessionReasoning(sessionId, effort)
    override suspend fun react(id: String, target: ReactionTarget, emoji: String?): ReactionResult =
        inner.react(id, target, emoji)
    override suspend fun slashCatalog(id: String?): SlashCatalog = inner.slashCatalog(id)
    override suspend fun slashExec(id: String, command: String): SlashExecResult = inner.slashExec(id, command)
    override suspend fun sessionControl(id: String): SessionControlSnapshot? = inner.sessionControl(id)
    override suspend fun runSessionControl(id: String, action: SessionControlAction, index: Int?): SessionControlAnswer =
        inner.runSessionControl(id, action, index)
    override suspend fun interrupt(id: String) = inner.interrupt(id)
    override suspend fun retry(id: String) = inner.retry(id)
    override suspend fun branchSession(id: String, throughCount: Int?, idempotencyKey: String?): String =
        inner.branchSession(id, throughCount, idempotencyKey)
    override suspend fun answerApproval(a: Approval, choice: String): ApprovalRespondOutcome =
        inner.answerApproval(a, choice)

    override suspend fun answerWaitingApproval(
        a: Approval,
        choice: String,
        profile: String?,
    ): app.conduit.android.push.ApprovalAnswerOutcome {
        val target = app.conduit.android.push.ApprovalAnswerTarget(
            dashboardId = null,
            gatewayId = null,
            profile = profile,
            sessionId = a.sessionId,
            commandSha = a.commandSha,
        )
        return try {
            val response = inner.dashboardPluginRequest(
                method = "POST",
                path = app.conduit.android.push.NotificationActions.answerPath,
                profile = profile?.trim()?.takeIf { it.isNotEmpty() } ?: "default",
                query = emptyList(),
                body = target.body(approve = choice != "deny"),
            )
            app.conduit.android.push.ApprovalAnswerOutcome.from(response)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            app.conduit.android.push.ApprovalAnswerOutcome.Failed
        }
    }

    override suspend fun answerClarify(
        requestId: String,
        questionId: String?,
        answer: String,
        sessionId: String?,
        executionGeneration: Long?,
    ): ClarifyOutcome = inner.answerClarify(requestId, questionId, answer, sessionId, executionGeneration)

    override suspend fun respondToInputPrompt(requestId: String, value: String) = inner.respondToInputPrompt(requestId, value)

    override suspend fun answerConnection(opId: String, sessionId: String, answer: ConnectionAnswer) =
        inner.answerConnection(opId, sessionId, answer)

    override suspend fun renameSession(sessionId: String, title: String): String =
        inner.renameSession(sessionId, title)

    override suspend fun setPinned(sessionId: String, pinned: Boolean, profile: String) =
        inner.setPinned(sessionId, pinned, profile)

    override suspend fun setArchived(sessionId: String, archived: Boolean, profile: String) =
        inner.setArchived(sessionId, archived, profile)

    override suspend fun setUnread(sessionId: String, unread: Boolean, profile: String) =
        inner.setUnread(sessionId, unread, profile)

    override suspend fun deleteSession(sessionId: String, profile: String) =
        inner.deleteSession(sessionId, profile)

    override suspend fun doneIds(profile: String): Set<String> = inner.doneIds(profile)

    override suspend fun setDone(sessionIds: List<String>, done: Boolean, profile: String): Set<String>? =
        inner.setDone(sessionIds, done, profile)

    override suspend fun readPreview(path: String): String? = inner.readPreview(path)

    override suspend fun reviewRound(id: String, round: Int?): kotlinx.serialization.json.JsonObject? =
        inner.reviewRound(id, round)

    override suspend fun tapCard(body: kotlinx.serialization.json.JsonObject): Boolean = inner.tapCard(body)

    override suspend fun attachImage(id: String, base64: String, filename: String): String? =
        inner.attachImage(id, base64, filename)

    override suspend fun detachImage(id: String, path: String) = inner.detachImage(id, path)

    override suspend fun attachFile(id: String, dataUrl: String, name: String): String? =
        inner.attachFile(id, dataUrl, name)

    override suspend fun uploadFile(id: String, file: java.io.File, name: String): String? =
        inner.uploadFile(id, file, name)

    override suspend fun pictureClient(): okhttp3.OkHttpClient? = inner.pictureClient()

    override suspend fun readPicture(url: String): ByteArray? = inner.readPicture(url)

    override suspend fun downloadGatewayFile(path: String, destination: java.io.File, profile: String?): Boolean =
        inner.downloadGatewayFile(path, destination, profile = profile)

    override suspend fun contextBreakdown(id: String): ContextBreakdown = inner.contextBreakdown(id)

    override suspend fun compressSession(id: String): SessionCompress = inner.compressSession(id)

    override suspend fun sessionUsage(sessionId: String, profile: String): SessionUsageReadout =
        inner.sessionUsage(sessionId, profile)

    override suspend fun replySpeeds(sessionId: String, profile: String): ReplySpeeds? =
        inner.replySpeeds(sessionId, profile)

    override suspend fun projects(profile: String?): List<ProjectSummary> = inner.projects(profile)

    override suspend fun projectSessions(projectId: String, profile: String?): ProjectSessionDetail? =
        inner.projectSessions(projectId, profile)

    override suspend fun createProject(name: String, folders: List<String>): ProjectSummary? =
        inner.createProject(name, folders)

    override suspend fun renameProject(projectId: String, name: String) =
        inner.renameProject(projectId, name)

    override suspend fun deleteProject(projectId: String) = inner.deleteProject(projectId)

    override suspend fun workspaceFolders(path: String, profile: String): WorkspaceFolders =
        inner.workspaceFolders(path, profile)

    override suspend fun makeFolder(root: String, folder: String, name: String, profile: String): String? =
        inner.makeFolder(root, folder, name, profile)

    override suspend fun profileSettings(keys: List<String>): Map<String, ProfileSettingValue> =
        inner.profileSettings(keys)

    override suspend fun profileConfigSchema(): ProfileConfigSchema = inner.profileConfigSchema()

    override suspend fun profileConfigOptions(): ProfileConfigOptions = inner.profileConfigOptions()

    override suspend fun setProfileSetting(key: String, value: ProfileSettingValue): Boolean =
        inner.setProfileSetting(key, value)

    override fun kanbanApi(): app.conduit.android.data.KanbanApi? =
        try { inner.kanbanApi() } catch (e: IllegalStateException) { null }

    override fun cronApi(): app.conduit.android.data.CronApi? =
        try { inner.cronApi() } catch (e: IllegalStateException) { null }

    override fun pulseApi(): app.conduit.android.data.PulseApi? =
        try { inner.pulseApi() } catch (e: IllegalStateException) { null }

    override fun workspaceApi(): app.conduit.android.data.WorkspaceApi? =
        try { inner.workspaceApi() } catch (e: IllegalStateException) { null }

    override fun artifactsApi(): app.conduit.android.data.ArtifactsApi? =
        try { inner.artifactsApi() } catch (e: IllegalStateException) { null }

    override fun pagesApi(profile: String): app.conduit.android.data.PagesApi? =
        try { inner.pagesApi(profile) } catch (e: IllegalStateException) { null }

    override fun groupsApi(): app.conduit.android.data.GroupsApi? = inner.groupsApi()

    override fun botScreenApi(): app.conduit.android.data.BotScreenApi = inner.botScreenApi()

    override fun botScreenOpener(): app.conduit.android.data.BotScreenStreamOpener = inner.botScreenOpener()

    override suspend fun activeSessions(profile: String): kotlinx.serialization.json.JsonElement? = inner.activeSessions(profile)

    override fun dashboardRequest(): app.conduit.android.push.DashboardRequest =
        app.conduit.android.push.DashboardRequest { method, path, profile, query, body ->
            inner.dashboardPluginRequest(method, path, profile, query, body)
        }

    override fun currentDashboardRequest(): app.conduit.android.push.DashboardRequest? =
        try { inner.currentDashboardRequest() } catch (e: IllegalStateException) { null }

    override fun botWorkApi(): BotWorkApi = inner.botWorkApi()

    override fun needsYouApi(): NeedsYouApi = inner.needsYouApi()

    override fun roomPluginRequest(): app.conduit.android.data.RoomPluginRequest =
        app.conduit.android.data.RoomPluginRequest { method, path, body ->
            inner.dashboardPluginRequest(method, path, "default", emptyList(), body)
        }

    override fun botManager(): app.conduit.android.data.BotManager? =
        try { inner.botManager() } catch (e: IllegalStateException) { null }

    override suspend fun botAvatar(name: String): ByteArray? = inner.botAvatar(name)

    override suspend fun modelDefaults(): app.conduit.android.data.ProfileModelDefaults? = inner.modelDefaults()

    override suspend fun setMainModel(provider: String, model: String, reasoning: String) =
        inner.setMainModel(provider, model, reasoning)

    override suspend fun skills(): List<app.conduit.android.data.CapabilitySkill> = inner.skills()
    override suspend fun toolsets(): List<app.conduit.android.data.CapabilityToolset> = inner.toolsets()
    override suspend fun setSkillEnabled(name: String, enabled: Boolean) = inner.setSkillEnabled(name, enabled)
    override suspend fun setSkillLocked(name: String, locked: Boolean) = inner.setSkillLocked(name, locked)
    override suspend fun setToolsetEnabled(name: String, enabled: Boolean) = inner.setToolsetEnabled(name, enabled)

    override suspend fun skillHub() = inner.skillHub()
    override suspend fun searchSkillHub(query: String, source: String?) = inner.searchSkillHub(query, source)
    override suspend fun scanHubSkill(identifier: String) = inner.scanHubSkill(identifier)
    override suspend fun hubSkillPreview(identifier: String) = inner.hubSkillPreview(identifier)
    override suspend fun installHubSkill(identifier: String) = inner.installHubSkill(identifier)
    override suspend fun removeHubSkill(name: String) = inner.removeHubSkill(name)
    override suspend fun updateHubSkills() = inner.updateHubSkills()
    override suspend fun checkHubSkillUpdates() = inner.checkHubSkillUpdates()

    override suspend fun connectorServers() = inner.connectorServers()
    override suspend fun connectorCatalog() = inner.connectorCatalog()
    override suspend fun testConnector(name: String) = inner.testConnector(name)
    override suspend fun setConnectorEnabled(name: String, enabled: Boolean) = inner.setConnectorEnabled(name, enabled)
    override suspend fun removeConnector(name: String) = inner.removeConnector(name)
    override suspend fun installConnector(entry: app.conduit.android.data.ConnectorCatalogEntry, env: Map<String, String>) =
        inner.installConnector(entry, env)
    override fun hostedAppsApi(profile: String?) = inner.hostedAppsApi(profile)

    override fun canManagePlugins() = inner.canManagePlugins()
    override suspend fun agentPlugins() = inner.agentPlugins()
    override suspend fun pluginCatalog() = inner.pluginCatalog()
    override suspend fun setPluginEnabled(plugin: app.conduit.android.data.AgentPluginRow, enabled: Boolean) = inner.setPluginEnabled(plugin, enabled)
    override suspend fun updatePlugin(plugin: app.conduit.android.data.AgentPluginRow, acceptCapabilities: Boolean) = inner.updatePlugin(plugin, acceptCapabilities)
    override suspend fun removePlugin(plugin: app.conduit.android.data.AgentPluginRow) = inner.removePlugin(plugin)
    override suspend fun installPlugin(entry: app.conduit.android.data.PluginCatalogEntry) = inner.installPlugin(entry)

    override suspend fun fallbackModels() = inner.fallbackModels()
    override suspend fun setFallbackModels(entries: List<app.conduit.android.data.ProfileFallbackModel>) = inner.setFallbackModels(entries)
    override suspend fun delegateFallbackModels() = inner.delegateFallbackModels()
    override suspend fun setDelegateFallbackModels(chain: app.conduit.android.data.ProfileFallbackChain) = inner.setDelegateFallbackModels(chain)
    override suspend fun helperModels() = inner.helperModels()
    override suspend fun helperModelsForProfile(profile: String) = inner.helperModelsForProfile(profile)
    override suspend fun setHelperModel(setting: app.conduit.android.data.HelperModelSetting, confirmed: Boolean) = inner.setHelperModel(setting, confirmed)
    override suspend fun setHelperModelForProfile(
        profile: String,
        setting: app.conduit.android.data.HelperModelSetting,
        confirmed: Boolean,
    ) = inner.setHelperModelForProfile(profile, setting, confirmed)

    override fun durableIdFor(id: String): String? = inner.durableIdFor(id)
    override val sendsChangeEvents: Boolean get() = inner.sendsChangeEvents
    override suspend fun inboxList(limit: Int) = inner.inboxList(limit)
    override suspend fun inboxMarkRead(sessionId: String, read: Boolean): Boolean = inner.inboxMarkRead(sessionId, read)
}
