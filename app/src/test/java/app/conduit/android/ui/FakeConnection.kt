package app.conduit.android.ui

import app.conduit.android.data.BotWorkApi
import app.conduit.android.data.ChatIds
import app.conduit.android.data.Credentials
import app.conduit.android.data.ModelSwitchOutcome
import app.conduit.android.data.NeedsYouApi
import app.conduit.android.data.NotifierPluginCapabilities
import app.conduit.android.data.Resumed
import app.conduit.android.net.SocketState
import app.conduit.android.proto.Approval
import app.conduit.android.proto.ChatMessage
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Test fake for [ConduitConnection]. */
class FakeConnection(val signInError: Throwable? = null) : ConduitConnection {
    override val state = MutableStateFlow(SocketState.Open)
    override val status = MutableStateFlow(app.conduit.android.data.ConnectionStatus())
    override val events = MutableSharedFlow<StreamEvent>(extraBufferCapacity = 8192)
    override val reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 8192)
    override val lastError = MutableStateFlow<app.conduit.android.net.AuthError?>(null)
    override val pluginCapabilities = MutableStateFlow(NotifierPluginCapabilities())

    var refreshPluginCapabilitiesCalls = 0
    var botWorkApiResult: BotWorkApi? = null
    var needsYouApiResult: NeedsYouApi? = null
    var activeSessionsResult: kotlinx.serialization.json.JsonElement? = null

    override suspend fun refreshPluginCapabilities(): NotifierPluginCapabilities {
        refreshPluginCapabilitiesCalls++
        return pluginCapabilities.value
    }

    var workspaceApiResult: app.conduit.android.data.WorkspaceApi? = null

    override fun workspaceApi(): app.conduit.android.data.WorkspaceApi? = workspaceApiResult

    override fun botWorkApi(): BotWorkApi? = botWorkApiResult

    override fun needsYouApi(): NeedsYouApi? = needsYouApiResult
    override suspend fun activeSessions(profile: String) = activeSessionsResult

    var hostedApps: app.conduit.android.data.HostedAppsApi? = null
    override fun hostedAppsApi(profile: String?) = hostedApps

    var connectors = emptyList<app.conduit.android.data.ConnectorServer>()
    override suspend fun connectorServers() = connectors
    val connectorTests = mutableListOf<String>()
    override suspend fun testConnector(name: String): app.conduit.android.data.ConnectorProbe {
        connectorTests += name
        return app.conduit.android.data.ConnectorProbe(true, null, emptyList())
    }

    var lastCredentials: Credentials? = null
    override val dashboardProfile = MutableStateFlow<String?>(null)
    var saved: Credentials? = null
        set(value) {
            field = value
            dashboardProfile.value = value?.profile
        }
    /** How many times sign-in was attempted (issue #104 gate tests). */
    var signInCalls = 0
    /** Holds signIn open until completed (cancellation tests). */
    var signInGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** How many times a waiting message ended the quiet return window. */
    var endQuietReturnCalls = 0

    // send
    var sendError: Throwable? = null
    var sendHandler: (suspend (id: String, text: String, images: List<String>, submissionId: String?) -> Unit)? = null
    val sendCalls = mutableListOf<Pair<String, String>>()   // (id, text)
    val sendImages = mutableListOf<List<String>>()   // the staged picture paths of each send
    val queuedSendImages = mutableListOf<List<String>>()   // the same, for each queued send

    // queue
    var queuedSendError: Throwable? = null
    /** Thrown per call, in order, before [queuedSendError]; null entries pass. */
    val queuedSendErrors = mutableListOf<Throwable?>()
    val queuedSendCalls = mutableListOf<Pair<String, String>>()   // (id, text)

    // steer / redirect
    var redirectOutcome: RedirectOutcome = RedirectOutcome.Redirected
    var redirectError: Throwable? = null
    val redirectCalls = mutableListOf<Pair<String, String>>()   // (id, text)

    // busy input mode
    var busyInputModeResult: app.conduit.android.data.BusyInputMode = app.conduit.android.data.BusyInputMode.Interrupt
    var busyInputModeError: Throwable? = null
    var busyInputModeCalls = 0

    // reactions
    data class ReactCall(val id: String, val target: ReactionTarget, val emoji: String?)
    var reactResult: ReactionResult = ReactionResult(rowId = 1, reactions = emptyList())
    var reactError: Throwable? = null
    val reactCalls = mutableListOf<ReactCall>()

    // slash commands
    var slashCatalogResult: SlashCatalog = SlashCatalog(commands = emptyList())
    var slashCatalogError: Throwable? = null
    val slashCatalogCalls = mutableListOf<String?>()
    var slashExecResult: SlashExecResult = SlashExecResult.Empty
    var slashExecError: Throwable? = null
    var slashExecHandler: ((String, String) -> SlashExecResult)? = null
    val slashExecCalls = mutableListOf<Pair<String, String>>()   // (id, command)

    // goal, loop and heartbeat
    var sessionControlRead: suspend (String) -> SessionControlSnapshot? = { null }
    var sessionControlRun: suspend (SessionControlAction) -> SessionControlAnswer = { SessionControlAnswer(null, null) }
    val sessionControlReads = mutableListOf<String>()
    val sessionControlCalls = mutableListOf<Triple<String, SessionControlAction, Int?>>()   // (id, action, index)

    // interrupt
    val interruptCalls = mutableListOf<String>()

    // resume
    val resumeCalls = mutableListOf<String>()
    /** The profile each resume named, in order (null when none). */
    val resumeProfiles = mutableListOf<String?>()
    var resumeResult: Resumed? = null
    var resumeMessages: List<ChatMessage> = emptyList()
    var resumeRunning: Boolean = false
    var resumeError: Throwable? = null
    /** Per-id resume failures, thrown before [resumeError]/[resumeHandler]; ids not named pass. */
    val resumeErrorsById = mutableMapOf<String, Throwable>()
    var resumeHandler: (suspend (String, String?) -> Resumed)? = null
    /** Events the gateway sends while the resume answer is on its way. */
    var resumeEmits: List<StreamEvent> = emptyList()

    // approval
    val approvalCalls = mutableListOf<Pair<Approval, String>>()
    var approvalError: Throwable? = null
    var approvalOutcome: app.conduit.android.proto.ApprovalRespondOutcome =
        app.conduit.android.proto.ApprovalRespondOutcome.Accepted
    /** Runs while the answer is on the wire, before it returns (events that land mid-call). */
    var approvalDuringCall: (suspend () -> Unit)? = null

    // waiting approval answered from a push/row (`POST /waiting/approval`, #145)
    data class WaitingApprovalCall(val approval: Approval, val choice: String, val profile: String?)
    val waitingApprovalCalls = mutableListOf<WaitingApprovalCall>()
    var waitingApprovalOutcome: app.conduit.android.push.ApprovalAnswerOutcome =
        app.conduit.android.push.ApprovalAnswerOutcome.Answered
    var waitingApprovalError: Throwable? = null

    // bot chat lookup for a workstream tap's Bot Chat surface (#145)
    var botChatRows: List<app.conduit.android.proto.BotChatLookupRow>? = null
    var botChatFindGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var botChatCreateResult: String? = null
    val botChatFindCalls = mutableListOf<String>()
    val botChatCreateCalls = mutableListOf<String>()

    // clarify (plan 2, task 2.4)
    data class ClarifyCall(val requestId: String, val questionId: String?, val answer: String)
    var clarifyOutcome: ClarifyOutcome = ClarifyOutcome.Accepted(remaining = null)
    var clarifyError: Throwable? = null
    /** Thrown per call, in order, before [clarifyError]; null entries pass. */
    val clarifyErrors = mutableListOf<Throwable?>()
    val clarifyCalls = mutableListOf<ClarifyCall>()
    /** The (sessionId, executionGeneration) each answer named, in call order. */
    val clarifyAuthority = mutableListOf<Pair<String?, Long?>>()

    // private-input prompts (sudo / secret / vault.*)
    val inputPromptCalls = mutableListOf<Pair<String, String>>()   // (requestId, value)
    var inputPromptError: Throwable? = null
    var inputPromptDuringCall: (suspend () -> Unit)? = null
    val connectionAnswers = mutableListOf<Pair<String, ConnectionAnswer>>()   // (sessionId, answer)
    var connectionAnswerDuringCall: (suspend () -> Unit)? = null

    // sessions / profiles
    var sessionsResult: List<SessionSummary> = emptyList()
    var profilesResult: List<String> = listOf("default")
    var botRosterResult: app.conduit.android.proto.BotRosterSnapshot? = null
    var botRosterError: Throwable? = null
    val botAvatars = mutableMapOf<String, ByteArray>()
    var sessionsError: Throwable? = null
    var sessionsCalls = 0

    // models
    data class SessionModelCall(val sessionId: String, val provider: String, val model: String, val confirmed: Boolean)
    var modelDefaultsResult: app.conduit.android.data.ProfileModelDefaults? = null
    var modelDefaultsError: Throwable? = null
    var modelDefaultsCalls = 0
    val setMainModelCalls = mutableListOf<Triple<String, String, String>>()
    var setMainModelError: Throwable? = null
    val setSessionModelCalls = mutableListOf<SessionModelCall>()
    var setSessionModelResult: ModelSwitchOutcome? = null
    var setSessionModelHandler: (suspend (String, String, String, Boolean) -> ModelSwitchOutcome)? = null
    var setSessionModelError: Throwable? = null
    val setSessionReasoningCalls = mutableListOf<Pair<String, String>>()
    var setSessionReasoningError: Throwable? = null

    // chat management (plan 2, task 2.2)
    var renameResult: String? = null
    var renameError: Throwable? = null
    val renameCalls = mutableListOf<Pair<String, String>>()   // (id, title)

    data class PinCall(val id: String, val pinned: Boolean, val profile: String)
    var pinError: Throwable? = null
    val pinCalls = mutableListOf<PinCall>()

    data class ArchiveCall(val id: String, val archived: Boolean, val profile: String)
    var archiveError: Throwable? = null
    val archiveCalls = mutableListOf<ArchiveCall>()

    var deleteError: Throwable? = null
    val deleteCalls = mutableListOf<Pair<String, String>>()   // (id, profile)

    var doneIdsResult: Set<String> = emptySet()
    var doneIdsError: Throwable? = null
    val doneIdsCalls = mutableListOf<String>()

    data class DoneCall(val ids: List<String>, val done: Boolean, val profile: String)
    var doneWriteError: Throwable? = null
    var doneWriteResult: Set<String>? = null
    val doneWriteCalls = mutableListOf<DoneCall>()

    override fun resumeSaved(c: Credentials) { saved = c }
    override suspend fun signIn(c: Credentials) {
        signInCalls++
        signInGate?.await()
        signInError?.let { throw it }
        lastCredentials = c
        saved = c
    }

    override fun signOut() { saved = null }
    override fun savedCredentials(): Credentials? = saved
    override fun endQuietReturn() { endQuietReturnCalls++ }
    override suspend fun sessions(): List<SessionSummary> {
        sessionsCalls++
        sessionsError?.let { throw it }
        return sessionsResult
    }
    override suspend fun profiles(): List<String> = profilesResult
    override suspend fun botRoster(): app.conduit.android.proto.BotRosterSnapshot? =
        botRosterError?.let { throw it } ?: botRosterResult
    override suspend fun botAvatar(name: String): ByteArray? = botAvatars[name]
    override suspend fun modelDefaults(): app.conduit.android.data.ProfileModelDefaults? {
        modelDefaultsCalls++
        modelDefaultsError?.let { throw it }
        return modelDefaultsResult
    }
    override suspend fun setMainModel(provider: String, model: String, reasoning: String) {
        setMainModelCalls += Triple(provider, model, reasoning)
        setMainModelError?.let { throw it }
    }
    override suspend fun setSessionModel(sessionId: String, provider: String, model: String, confirmed: Boolean): ModelSwitchOutcome {
        setSessionModelCalls += SessionModelCall(sessionId, provider, model, confirmed)
        setSessionModelError?.let { throw it }
        return setSessionModelHandler?.invoke(sessionId, provider, model, confirmed)
            ?: setSessionModelResult ?: ModelSwitchOutcome(model = model)
    }
    override suspend fun setSessionReasoning(sessionId: String, effort: String) {
        setSessionReasoningCalls += sessionId to effort
        setSessionReasoningError?.let { throw it }
    }
    var createSessionError: Throwable? = null
    var createSessionResult: ChatIds = ChatIds(live = "live-new", stored = "stored-new")
    var createSessionGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun createSession(): ChatIds {
        createSessionGate?.await()
        createSessionError?.let { throw it }
        return createSessionResult
    }

    override suspend fun resume(stored: String, profile: String?, expectedGeneration: Int?): Resumed {
        resumeCalls += stored
        resumeProfiles += profile
        // A turn that ends while the answer is on its way: the phone's event
        // collector is already listening (it subscribed when the chat
        // opened), and the gateway writes these before its resume answer
        // lands.
        if (resumeEmits.isNotEmpty()) {
            kotlinx.coroutines.yield()
            resumeEmits.forEach { events.tryEmit(it) }
            kotlinx.coroutines.yield()
        }
        resumeErrorsById[stored]?.let { throw it }
        resumeHandler?.let { return it(stored, profile) }
        resumeError?.let { throw it }
        resumeResult?.let { return it }
        return Resumed(ChatIds(live = "live-$stored", stored = stored), resumeMessages, resumeRunning)
    }

    val sendSubmissionIds = mutableListOf<String?>()
    val sendVoiceTurns = mutableListOf<Boolean>()
    val sendSpoken = mutableListOf<Boolean>()
    val queuedSendSubmissionIds = mutableListOf<String?>()
    val queuedSendVoiceTurns = mutableListOf<Boolean>()

    override suspend fun send(
        id: String,
        text: String,
        images: List<String>,
        submissionId: String?,
        expectedGeneration: Int?,
        profile: String?,
        voiceTurn: Boolean,
        spoken: Boolean,
    ) {
        sendCalls += id to text
        sendImages += images
        sendSubmissionIds += submissionId
        sendVoiceTurns += voiceTurn
        sendSpoken += spoken
        sendHandler?.invoke(id, text, images, submissionId)
        sendError?.let { throw it }
    }

    override suspend fun sendQueued(
        id: String,
        text: String,
        images: List<String>,
        submissionId: String?,
        voiceTurn: Boolean,
        spoken: Boolean,
    ) {
        queuedSendCalls += id to text
        queuedSendImages += images
        queuedSendSubmissionIds += submissionId
        queuedSendVoiceTurns += voiceTurn
        if (queuedSendErrors.isNotEmpty()) queuedSendErrors.removeAt(0)?.let { throw it }
        queuedSendError?.let { throw it }
    }

    override suspend fun redirect(id: String, text: String): RedirectOutcome {
        redirectCalls += id to text
        redirectError?.let { throw it }
        return redirectOutcome
    }

    override suspend fun busyInputMode(): app.conduit.android.data.BusyInputMode {
        busyInputModeCalls++
        busyInputModeError?.let { throw it }
        return busyInputModeResult
    }

    override suspend fun react(id: String, target: ReactionTarget, emoji: String?): ReactionResult {
        reactCalls += ReactCall(id, target, emoji)
        reactError?.let { throw it }
        return reactResult
    }

    override suspend fun slashCatalog(id: String?): SlashCatalog {
        slashCatalogCalls += id
        slashCatalogError?.let { throw it }
        return slashCatalogResult
    }

    override suspend fun slashExec(id: String, command: String): SlashExecResult {
        slashExecCalls += id to command
        slashExecHandler?.let { return it(id, command) }
        slashExecError?.let { throw it }
        return slashExecResult
    }

    override suspend fun sessionControl(id: String): SessionControlSnapshot? {
        sessionControlReads += id
        return sessionControlRead(id)
    }

    override suspend fun runSessionControl(id: String, action: SessionControlAction, index: Int?): SessionControlAnswer {
        sessionControlCalls += Triple(id, action, index)
        return sessionControlRun(action)
    }

    override suspend fun interrupt(id: String) { interruptCalls += id }

    // retry and branch
    val retryCalls = mutableListOf<String>()
    var retryError: Throwable? = null

    data class BranchCall(val id: String, val throughCount: Int?, val idempotencyKey: String?)
    var branchResult: String? = null
    var branchError: Throwable? = null
    val branchCalls = mutableListOf<BranchCall>()

    override suspend fun retry(id: String) {
        retryCalls += id
        retryError?.let { throw it }
    }

    override suspend fun branchSession(id: String, throughCount: Int?, idempotencyKey: String?): String {
        branchCalls += BranchCall(id, throughCount, idempotencyKey)
        branchError?.let { throw it }
        return branchResult ?: "branched-stored"
    }

    override suspend fun answerApproval(a: Approval, choice: String): app.conduit.android.proto.ApprovalRespondOutcome {
        approvalCalls += a to choice
        approvalDuringCall?.invoke()
        approvalError?.let { throw it }
        return approvalOutcome
    }

    override suspend fun answerWaitingApproval(a: Approval, choice: String, profile: String?): app.conduit.android.push.ApprovalAnswerOutcome {
        waitingApprovalCalls += WaitingApprovalCall(a, choice, profile)
        waitingApprovalError?.let { throw it }
        return waitingApprovalOutcome
    }

    override suspend fun findBotChatSession(profile: String): List<app.conduit.android.proto.BotChatLookupRow>? {
        botChatFindCalls += profile
        botChatFindGate?.await()
        return botChatRows
    }

    override suspend fun createBotChat(profile: String): String? {
        botChatCreateCalls += profile
        return botChatCreateResult
    }

    override suspend fun answerClarify(
        requestId: String,
        questionId: String?,
        answer: String,
        sessionId: String?,
        executionGeneration: Long?,
    ): ClarifyOutcome {
        clarifyCalls += ClarifyCall(requestId, questionId, answer)
        clarifyAuthority += sessionId to executionGeneration
        if (clarifyErrors.isNotEmpty()) clarifyErrors.removeAt(0)?.let { throw it }
        clarifyError?.let { throw it }
        return clarifyOutcome
    }

    override suspend fun respondToInputPrompt(requestId: String, value: String) {
        inputPromptCalls += requestId to value
        inputPromptDuringCall?.invoke()
        inputPromptError?.let { throw it }
    }

    override suspend fun answerConnection(opId: String, sessionId: String, answer: ConnectionAnswer) {
        connectionAnswers += sessionId to answer
        connectionAnswerDuringCall?.invoke()
    }

    override suspend fun renameSession(sessionId: String, title: String): String {
        renameCalls += sessionId to title
        renameError?.let { throw it }
        return renameResult ?: title
    }

    override suspend fun setPinned(sessionId: String, pinned: Boolean, profile: String) {
        pinCalls += PinCall(sessionId, pinned, profile)
        pinError?.let { throw it }
    }

    override suspend fun setArchived(sessionId: String, archived: Boolean, profile: String) {
        archiveCalls += ArchiveCall(sessionId, archived, profile)
        archiveError?.let { throw it }
    }

    data class UnreadCall(val id: String, val unread: Boolean, val profile: String)
    var unreadError: Throwable? = null
    val unreadCalls = mutableListOf<UnreadCall>()

    override suspend fun setUnread(sessionId: String, unread: Boolean, profile: String) {
        unreadCalls += UnreadCall(sessionId, unread, profile)
        unreadError?.let { throw it }
    }

    override suspend fun deleteSession(sessionId: String, profile: String) {
        deleteCalls += sessionId to profile
        deleteError?.let { throw it }
    }

    override suspend fun doneIds(profile: String): Set<String> {
        doneIdsCalls += profile
        doneIdsError?.let { throw it }
        return doneIdsResult
    }

    override suspend fun setDone(sessionIds: List<String>, done: Boolean, profile: String): Set<String>? {
        doneWriteCalls += DoneCall(sessionIds, done, profile)
        doneWriteError?.let { throw it }
        return doneWriteResult
    }

    // preview pages (`::preview`)
    var previewHtml: String? = null
    var previewError: Throwable? = null
    val previewCalls = mutableListOf<String>()

    override suspend fun readPreview(path: String): String? {
        previewCalls += path
        previewError?.let { throw it }
        return previewHtml
    }

    // review cards (plan 2, task 2.6)
    var reviewRoundAnswer: kotlinx.serialization.json.JsonObject? = null
    var reviewRoundError: Throwable? = null
    val reviewRoundCalls = mutableListOf<Pair<String, Int?>>()
    var tapCardTaken: Boolean = true
    var tapCardError: Throwable? = null
    val tapCardCalls = mutableListOf<kotlinx.serialization.json.JsonObject>()

    override suspend fun reviewRound(id: String, round: Int?): kotlinx.serialization.json.JsonObject? {
        reviewRoundCalls += id to round
        reviewRoundError?.let { throw it }
        return reviewRoundAnswer
    }

    override suspend fun tapCard(body: kotlinx.serialization.json.JsonObject): Boolean {
        tapCardCalls += body
        tapCardError?.let { throw it }
        return tapCardTaken
    }

    // attachments and pictures (plan 2, task 2.3)
    data class ImageAttachCall(val id: String, val base64: String, val filename: String)
    var attachImageError: Throwable? = null
    var attachImagePath: String? = "/staged/photo.png"
    val attachImageCalls = mutableListOf<ImageAttachCall>()

    data class FileAttachCall(val id: String, val dataUrl: String, val name: String)
    var attachFileError: Throwable? = null
    var attachFileReference: String? = "@file:/staged/file.txt"
    val attachFileCalls = mutableListOf<FileAttachCall>()
    val uploadFileCalls = mutableListOf<Triple<String, java.io.File, String>>()   // (id, file, name)
    val detachImageCalls = mutableListOf<Pair<String, String>>()   // (id, path)

    var pictureClientValue: okhttp3.OkHttpClient? = null
    var readPictureBytes: ByteArray? = null
    val readPictureCalls = mutableListOf<String>()

    // context and compression (plan 2, task 2.7 slice A)
    var contextBreakdownResult: ContextBreakdown? = null
    var contextBreakdownError: Throwable? = null
    val contextBreakdownCalls = mutableListOf<String>()
    var compressResult: SessionCompress = SessionCompress(status = "compressed")
    var compressError: Throwable? = null
    val compressCalls = mutableListOf<String>()
    /** Holds `compressSession` open until completed (a compression in flight). */
    var compressGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var sessionUsageReadout: SessionUsageReadout = SessionUsageReadout.Failed
    var sessionUsageError: Throwable? = null
    val sessionUsageCalls = mutableListOf<Pair<String, String>>()

    // projects (plan 2, task 2.7 slice B)
    var projectsResult: List<ProjectSummary> = emptyList()
    var projectsError: Throwable? = null
    val projectsCalls = mutableListOf<String?>()
    var projectSessionsResult: ProjectSessionDetail? = null
    var projectSessionsError: Throwable? = null
    val projectSessionsCalls = mutableListOf<Pair<String, String?>>()
    var createProjectResult: ProjectSummary? = null
    var createProjectError: Throwable? = null
    val createProjectCalls = mutableListOf<Pair<String, List<String>>>()
    var renameProjectResult: String? = null
    var renameProjectError: Throwable? = null
    val renameProjectCalls = mutableListOf<Pair<String, String>>()
    var deleteProjectError: Throwable? = null
    val deleteProjectCalls = mutableListOf<String>()
    var workspaceFoldersResult: WorkspaceFolders = WorkspaceFolders()
    var workspaceFoldersError: Throwable? = null
    val workspaceFoldersCalls = mutableListOf<Pair<String, String>>()
    var makeFolderResult: String? = null
    var makeFolderError: Throwable? = null
    val makeFolderCalls = mutableListOf<List<String>>()

    override suspend fun attachImage(id: String, base64: String, filename: String): String? {
        attachImageCalls += ImageAttachCall(id, base64, filename)
        attachImageError?.let { throw it }
        return attachImagePath
    }

    override suspend fun detachImage(id: String, path: String) {
        detachImageCalls += id to path
    }

    override suspend fun attachFile(id: String, dataUrl: String, name: String): String? {
        attachFileCalls += FileAttachCall(id, dataUrl, name)
        attachFileError?.let { throw it }
        return attachFileReference
    }

    override suspend fun uploadFile(id: String, file: java.io.File, name: String): String? {
        uploadFileCalls += Triple(id, file, name)
        attachFileError?.let { throw it }
        return attachFileReference
    }

    override suspend fun pictureClient(): okhttp3.OkHttpClient? = pictureClientValue

    override suspend fun readPicture(url: String): ByteArray? {
        readPictureCalls += url
        return readPictureBytes
    }

    val downloadProfiles = mutableListOf<String?>()

    override suspend fun downloadGatewayFile(path: String, destination: java.io.File, profile: String?): Boolean {
        downloadProfiles += profile
        return true
    }

    override suspend fun contextBreakdown(id: String): ContextBreakdown {
        contextBreakdownCalls += id
        contextBreakdownError?.let { throw it }
        return contextBreakdownResult ?: ContextBreakdown(emptyList(), 0, 0.0, 0, 0, null)
    }

    override suspend fun compressSession(id: String): SessionCompress {
        compressCalls += id
        compressGate?.await()
        compressError?.let { throw it }
        return compressResult
    }

    override suspend fun sessionUsage(sessionId: String, profile: String): SessionUsageReadout {
        sessionUsageCalls += sessionId to profile
        sessionUsageError?.let { throw it }
        return sessionUsageReadout
    }

    override suspend fun projects(profile: String?): List<ProjectSummary> {
        projectsCalls += profile
        projectsError?.let { throw it }
        return projectsResult
    }

    override suspend fun projectSessions(projectId: String, profile: String?): ProjectSessionDetail? {
        projectSessionsCalls += projectId to profile
        projectSessionsError?.let { throw it }
        return projectSessionsResult
    }

    override suspend fun createProject(name: String, folders: List<String>): ProjectSummary? {
        createProjectCalls += name to folders
        createProjectError?.let { throw it }
        return createProjectResult
    }

    override suspend fun renameProject(projectId: String, name: String) {
        renameProjectCalls += projectId to name
        renameProjectError?.let { throw it }
    }

    override suspend fun deleteProject(projectId: String) {
        deleteProjectCalls += projectId
        deleteProjectError?.let { throw it }
    }

    override suspend fun workspaceFolders(path: String, profile: String): WorkspaceFolders {
        workspaceFoldersCalls += path to profile
        workspaceFoldersError?.let { throw it }
        return workspaceFoldersResult
    }

    override suspend fun makeFolder(root: String, folder: String, name: String, profile: String): String? {
        makeFolderCalls += listOf(root, folder, name, profile)
        makeFolderError?.let { throw it }
        return makeFolderResult
    }

    // scheduled-job Inbox RPCs
    var sendsChangeEventsOverride: Boolean = false
    override val sendsChangeEvents: Boolean get() = sendsChangeEventsOverride
    val inboxListCalls = mutableListOf<Int>()
    var inboxListHandler: (suspend (Int) -> app.conduit.android.data.HermesInboxListResponse)? = null
    var inboxListResult = app.conduit.android.data.HermesInboxListResponse(emptyList(), 0)
    var inboxListError: Throwable? = null
    val inboxMarkReadCalls = mutableListOf<Pair<String, Boolean>>()
    var inboxMarkReadHandler: (suspend (String, Boolean) -> Boolean)? = null
    var inboxMarkReadError: Throwable? = null

    override suspend fun inboxList(limit: Int): app.conduit.android.data.HermesInboxListResponse {
        inboxListCalls += limit
        inboxListHandler?.let { return it(limit) }
        inboxListError?.let { throw it }
        return inboxListResult
    }

    override suspend fun inboxMarkRead(sessionId: String, read: Boolean): Boolean {
        inboxMarkReadCalls += sessionId to read
        inboxMarkReadHandler?.let { return it(sessionId, read) }
        inboxMarkReadError?.let { throw it }
        return !read
    }

    // test helpers
    fun tryEmitEvent(e: StreamEvent): Boolean = events.tryEmit(e)
    suspend fun emitEvent(e: StreamEvent) = events.emit(e)
    fun emitReconnected() { reconnected.tryEmit(Unit) }
}
