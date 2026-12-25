package app.conduit.android.launch

import android.content.Context
import android.content.SharedPreferences
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentStaging
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a picture waiting on a chat came from, for voice instructions and the voice banner. */
enum class SharedPictureKind { SCREENSHOT, PHOTO }

/** How the chat opened by Ask Hermes About Screen takes the user's question. */
enum class ScreenQuestionStart { VOICE, KEYBOARD }

/** One screenshot (or voice photo) waiting on a chat for its next turn, scoped by [dashboardId]. */
data class PendingScreenshot(
    val sessionId: String,
    val attachment: Attachment,
    val dashboardId: String?,
    val kind: SharedPictureKind = SharedPictureKind.SCREENSHOT,
)

/** One staged screenshot handed to Conduit by Ask Hermes About Screen. */
data class ScreenQuestionRequest(
    val attachment: Attachment,
    val question: String? = null,
    val startWith: ScreenQuestionStart? = null,
    val enqueuedAtMs: Long,
    val startsNewChat: Boolean = false,
    val profile: String? = null,
    val dashboardId: String? = null,
    /** True when triggered by an untrusted external caller: never auto-sends or auto-opens mic. */
    val untrustedExternal: Boolean = false,
)

/** A screenshot Hermes could not attach yet (offline or create failed), resumed on reconnect. */
data class ParkedScreenQuestion(
    val request: ScreenQuestionRequest,
    val profile: String? = request.profile,
    val dashboardId: String? = request.dashboardId,
)

/** Lightweight snapshot of the chat currently visible on screen, for screen-question routing. */
data class ActiveChatSnapshot(
    val sessionId: String,
    val aliases: Set<String>,
    val profile: String,
    val hasMessages: Boolean,
    val busy: Boolean,
)

/** One-shot composer handoff for a routed screen question or a screenshot moved to a new chat. */
data class ScreenQuestionChatHandoff(
    val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val prefillText: String? = null,
    val autoSendQuestion: String? = null,
    val focusComposer: Boolean = false,
)

/** Pure rules for where a screenshot lands and how input starts (port of iOS `ScreenQuestionPolicy`). */
object ScreenQuestionPolicy {
    const val RECENT_CHAT_WINDOW_MS: Long = 5L * 60_000L
    const val ON_SCREEN_GRACE_MS: Long = 5_000L
    const val MAX_PENDING_SCREENSHOTS: Int = 4
    const val LAUNCH_WINDOW_MS: Long = PendingVoiceLaunch.DEFAULT_TTL_MS

    /** Too long after the press to open the mic or send: the screenshot then waits beside the keyboard. */
    fun isLate(request: ScreenQuestionRequest, nowMs: Long): Boolean = nowMs - request.enqueuedAtMs >= LAUNCH_WINDOW_MS

    /** What the composer holds once [question] joins it: below an unsent draft, never in its place. */
    fun besideDraft(draft: String, question: String): String =
        if (draft.isBlank() || draft.trim() == question.trim()) question else "${draft.trimEnd()}\n\n$question"

    /** True when an open chat exists and Conduit left foreground within [RECENT_CHAT_WINDOW_MS]. */
    fun continuesOpenChat(lastLeftForegroundAtMs: Long?, enqueuedAtMs: Long, hasOpenChat: Boolean): Boolean =
        hasOpenChat && lastLeftForegroundAtMs != null && enqueuedAtMs - lastLeftForegroundAtMs <= RECENT_CHAT_WINDOW_MS

    /** True when Conduit was already active on screen for at least [ON_SCREEN_GRACE_MS] before capture. */
    fun wasOnScreen(activeSinceMs: Long?, enqueuedAtMs: Long): Boolean =
        activeSinceMs != null && enqueuedAtMs - activeSinceMs >= ON_SCREEN_GRACE_MS

    /** Whether [request] should attach to the open chat rather than opening a fresh one. */
    fun shouldContinueOpenChat(
        request: ScreenQuestionRequest,
        hasOpenChat: Boolean,
        switchedProfile: Boolean,
        resumingParked: Boolean,
        voiceActive: Boolean,
        activeSinceMs: Long?,
        leftForegroundAtMs: Long?,
    ): Boolean = when {
        switchedProfile -> false
        request.startsNewChat && !voiceActive -> false
        resumingParked || voiceActive || wasOnScreen(activeSinceMs, request.enqueuedAtMs) -> hasOpenChat
        else -> continuesOpenChat(leftForegroundAtMs, request.enqueuedAtMs, hasOpenChat)
    }

    /** Untrusted external callers, parked resumes, busy chats, and slash commands never auto-send. */
    fun shouldAutoSendQuestion(
        request: ScreenQuestionRequest,
        resumingParked: Boolean,
        chatBusy: Boolean,
        isSlashCommand: Boolean,
    ): Boolean =
        !request.untrustedExternal &&
            !resumingParked &&
            !chatBusy &&
            !isSlashCommand &&
            !request.question.isNullOrBlank()

    /** Untrusted external callers, late/parked resumes, busy chats, and active calls never auto-open the mic. */
    fun shouldStartVoice(
        request: ScreenQuestionRequest,
        resumingParked: Boolean,
        chatBusy: Boolean,
        voiceActive: Boolean,
        hasActiveCall: Boolean,
    ): Boolean =
        !request.untrustedExternal &&
            !resumingParked &&
            !chatBusy &&
            !voiceActive &&
            !hasActiveCall &&
            request.question.isNullOrBlank() &&
            (request.startWith ?: ScreenQuestionStart.VOICE) == ScreenQuestionStart.VOICE
}

/**
 * App-scoped state store for Ask Hermes About Screen: pending screenshots (max 4, dashboard-scoped),
 * incoming request bus (consume-once), offline parked question, foreground timestamps,
 * active-chat snapshot, and persisted `lastUsedAt` timestamp.
 */
class ScreenQuestionStore(
    private val prefs: SharedPreferences? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val deleteFile: (Attachment) -> Unit = AttachmentStaging::delete,
) {
    private val lock = Any()

    private val _pendingScreenshots = MutableStateFlow<List<PendingScreenshot>>(emptyList())
    val pendingScreenshots: StateFlow<List<PendingScreenshot>> = _pendingScreenshots.asStateFlow()

    private val _parked = MutableStateFlow<ParkedScreenQuestion?>(null)
    val parked: StateFlow<ParkedScreenQuestion?> = _parked.asStateFlow()

    private val _incoming = MutableStateFlow<ScreenQuestionRequest?>(null)
    val incoming: StateFlow<ScreenQuestionRequest?> = _incoming.asStateFlow()

    private val _handoff = MutableStateFlow<ScreenQuestionChatHandoff?>(null)
    val handoff: StateFlow<ScreenQuestionChatHandoff?> = _handoff.asStateFlow()

    private val _lastUsedAtMs = MutableStateFlow(prefs?.getLong(KEY_LAST_USED_AT, 0L)?.takeIf { it > 0L })
    val lastUsedAtMs: StateFlow<Long?> = _lastUsedAtMs.asStateFlow()

    private var newestRequestAtMs: Long? = null
    private var sceneActiveSinceMs: Long? = null
    private var lastLeftForegroundAtMs: Long? = null
    private var sceneActive: Boolean = false

    @Volatile
    var activeChat: ActiveChatSnapshot? = null
        private set

    val isForeground: Boolean get() = synchronized(lock) { sceneActive }
    val activeSinceMs: Long? get() = synchronized(lock) { if (sceneActive) sceneActiveSinceMs else null }
    val leftForegroundAtMs: Long? get() = synchronized(lock) { lastLeftForegroundAtMs }

    fun noteResumed(atMs: Long = nowMs()) = synchronized(lock) {
        sceneActive = true
        if (sceneActiveSinceMs == null) sceneActiveSinceMs = atMs
    }

    fun noteStopped(atMs: Long = nowMs()) = synchronized(lock) {
        sceneActive = false
        sceneActiveSinceMs = null
        lastLeftForegroundAtMs = atMs
    }

    fun setActiveChat(snapshot: ActiveChatSnapshot) { activeChat = snapshot }

    fun clearActiveChat(sessionId: String? = null) {
        if (sessionId == null || activeChat?.sessionId == sessionId) activeChat = null
    }

    /** Records when Ask Hermes About Screen last ran (for Settings > Ask Hermes about screen). */
    fun recordUse(atMs: Long = nowMs()) = synchronized(lock) {
        prefs?.edit()?.putLong(KEY_LAST_USED_AT, atMs)?.apply()
        _lastUsedAtMs.value = atMs
    }

    fun lastUsedAt(): Long? = _lastUsedAtMs.value

    /** Queues an incoming screen question (newest wins; replaced file is deleted). */
    fun enqueue(request: ScreenQuestionRequest) =
        withDeferredDeletes { toDelete ->
            _incoming.value?.takeIf { it.attachment.uri != request.attachment.uri }?.let { toDelete += it.attachment }
            noteRequestLocked(request)
            _incoming.value = request
        }

    /** Takes the waiting incoming request once, however long the app lock or an unopened notification held it. */
    fun takeIncoming(expected: ScreenQuestionRequest? = null): ScreenQuestionRequest? = synchronized(lock) {
        _incoming.value?.takeIf { expected == null || it == expected }?.also { _incoming.value = null }
    }

    fun isOutdated(request: ScreenQuestionRequest): Boolean = synchronized(lock) { isOutdatedLocked(request) }

    /**
     * Whether an in-flight route for [request] on [expectedDashboardId] is still valid to attach
     * or re-park, versus needing immediate staged-file deletion (signed out, switched dashboard,
     * or superseded by a newer request).
     */
    fun canRetainInFlight(
        request: ScreenQuestionRequest,
        expectedDashboardId: String?,
        currentDashboardId: String?,
        signedIn: Boolean,
    ): Boolean = signedIn && currentDashboardId == expectedDashboardId && !isOutdated(request)

    /**
     * Settles an in-flight route interrupted before `setPending`: re-parks when still valid for
     * [expectedDashboardId], otherwise deletes [request]'s staged file so nothing leaks on disk.
     */
    fun settleInterruptedRoute(
        request: ScreenQuestionRequest,
        profile: String?,
        expectedDashboardId: String?,
        currentDashboardId: String?,
        signedIn: Boolean,
    ) {
        if (canRetainInFlight(request, expectedDashboardId, currentDashboardId, signedIn)) {
            park(request, profile = profile, dashboardId = expectedDashboardId)
        } else {
            deleteFile(request.attachment)
        }
    }

    fun pendingFor(sessionId: String?, dashboardId: String?): PendingScreenshot? =
        pendingFor(listOfNotNull(sessionId), dashboardId)

    fun pendingFor(sessionIds: Collection<String>, dashboardId: String?): PendingScreenshot? = synchronized(lock) {
        indexOfPendingLocked(_pendingScreenshots.value, sessionIds, dashboardId)?.let { _pendingScreenshots.value[it] }
    }

    /**
     * Attaches [attachment] for [sessionId] under [dashboardId], replacing any earlier screenshot
     * on the same chat and evicting the oldest beyond [ScreenQuestionPolicy.MAX_PENDING_SCREENSHOTS].
     */
    fun setPending(
        attachment: Attachment,
        sessionId: String,
        dashboardId: String?,
        kind: SharedPictureKind = SharedPictureKind.SCREENSHOT,
        aliases: Collection<String> = emptyList(),
    ) {
        val cleanId = sessionId.trim()
        if (cleanId.isEmpty()) return
        withDeferredDeletes { toDelete ->
            val list = _pendingScreenshots.value.toMutableList()
            indexOfPendingLocked(list, aliases + cleanId, dashboardId)?.let { idx ->
                val replaced = list.removeAt(idx)
                if (replaced.attachment.uri != attachment.uri) toDelete += replaced.attachment
            }
            list += PendingScreenshot(cleanId, attachment, dashboardId, kind)
            trimLocked(list, toDelete)
            _pendingScreenshots.value = list
        }
    }

    /** Removes the chat's pending screenshot and deletes its staged file. */
    fun discardPending(sessionIds: Collection<String>, dashboardId: String?): PendingScreenshot? =
        takePendingEntry(sessionIds, dashboardId)?.also { deleteFile(it.attachment) }

    fun discardPending(sessionId: String?, dashboardId: String?): PendingScreenshot? =
        discardPending(listOfNotNull(sessionId), dashboardId)

    /** Takes the chat's pending screenshot without deleting the staged file (for sending or moving). */
    fun takePendingEntry(sessionIds: Collection<String>, dashboardId: String?): PendingScreenshot? = synchronized(lock) {
        val list = _pendingScreenshots.value.toMutableList()
        val index = indexOfPendingLocked(list, sessionIds, dashboardId) ?: return null
        list.removeAt(index).also { _pendingScreenshots.value = list }
    }

    fun takePendingEntry(sessionId: String?, dashboardId: String?): PendingScreenshot? =
        takePendingEntry(listOfNotNull(sessionId), dashboardId)

    /**
     * Restores a taken screenshot after a failed send or chat creation, unless a newer screenshot
     * already landed on that chat meanwhile (in which case the stale entry's file is deleted).
     */
    fun restorePending(entry: PendingScreenshot, aliases: Collection<String> = emptyList()) =
        withDeferredDeletes { toDelete ->
            val list = _pendingScreenshots.value.toMutableList()
            val existing = indexOfPendingLocked(list, aliases + entry.sessionId, entry.dashboardId)?.let { list[it] }
            if (existing != null) {
                if (existing.attachment.uri != entry.attachment.uri) toDelete += entry.attachment
            } else {
                list += entry
                trimLocked(list, toDelete)
                _pendingScreenshots.value = list
            }
        }

    /** Keeps a screenshot Hermes could not take yet. Newest request wins. */
    fun park(
        request: ScreenQuestionRequest,
        profile: String? = request.profile,
        dashboardId: String? = request.dashboardId,
    ) = withDeferredDeletes { toDelete ->
        if (isOutdatedLocked(request)) {
            toDelete += request.attachment
        } else {
            noteRequestLocked(request)
            _parked.value?.takeIf { it.request.attachment.uri != request.attachment.uri }?.let { toDelete += it.request.attachment }
            _parked.value = ParkedScreenQuestion(request, profile, dashboardId)
        }
    }

    /** Takes the parked question only if it belongs to [activeDashboardId]. */
    fun takeParked(activeDashboardId: String?): ParkedScreenQuestion? = synchronized(lock) {
        _parked.value?.takeIf { it.dashboardId == activeDashboardId }?.also { _parked.value = null }
    }

    fun requestHandoff(handoff: ScreenQuestionChatHandoff) = synchronized(lock) { _handoff.value = handoff }

    fun takeHandoff(sessionIds: Collection<String>): ScreenQuestionChatHandoff? = synchronized(lock) {
        val current = _handoff.value ?: return null
        if (current.sessionId !in normalizedIds(sessionIds)) return null
        _handoff.value = null
        current
    }

    /** Sign-out / dashboard-switch / lock sign-out cleanup: deletes all staged screenshots and resets state. */
    fun discardAll() = withDeferredDeletes { toDelete ->
        _pendingScreenshots.value.forEach { toDelete += it.attachment }
        _pendingScreenshots.value = emptyList()
        _parked.value?.let { toDelete += it.request.attachment }
        _parked.value = null
        _incoming.value?.let { toDelete += it.attachment }
        _incoming.value = null
        newestRequestAtMs = null
        _handoff.value = null
        activeChat = null
    }

    private inline fun <T> withDeferredDeletes(block: (MutableList<Attachment>) -> T): T {
        val toDelete = mutableListOf<Attachment>()
        return synchronized(lock) { block(toDelete) }
            .also { toDelete.distinctBy { f -> f.uri }.forEach(deleteFile) }
    }

    private fun indexOfPendingLocked(
        list: List<PendingScreenshot>,
        sessionIds: Collection<String>,
        dashboardId: String?,
    ): Int? {
        val ids = normalizedIds(sessionIds)
        if (ids.isEmpty()) return null
        return list.indexOfLast { it.dashboardId == dashboardId && it.sessionId in ids }.takeIf { it >= 0 }
    }

    private fun trimLocked(list: MutableList<PendingScreenshot>, toDelete: MutableList<Attachment>) {
        while (list.size > ScreenQuestionPolicy.MAX_PENDING_SCREENSHOTS) {
            toDelete += list.removeAt(0).attachment
        }
    }

    private fun noteRequestLocked(request: ScreenQuestionRequest) {
        val newest = newestRequestAtMs
        if (newest == null || request.enqueuedAtMs > newest) newestRequestAtMs = request.enqueuedAtMs
    }

    private fun isOutdatedLocked(request: ScreenQuestionRequest): Boolean =
        newestRequestAtMs?.let { it > request.enqueuedAtMs } ?: false

    private fun normalizedIds(ids: Collection<String>): Set<String> =
        ids.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    companion object {
        const val PREFS_NAME = "conduit.screenQuestion.lastUsedAt"
        const val KEY_LAST_USED_AT = "conduit.screenQuestion.lastUsedAt"

        fun create(context: Context): ScreenQuestionStore = ScreenQuestionStore(
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        )
    }
}
