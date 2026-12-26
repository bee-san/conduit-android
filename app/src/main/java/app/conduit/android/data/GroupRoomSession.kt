package app.conduit.android.data

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.RpcError
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.GroupCapabilities
import app.conduit.android.proto.GroupDriverStatus
import app.conduit.android.proto.GroupPendingApproval
import app.conduit.android.proto.GroupRoom
import app.conduit.android.proto.GroupRoomContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** What an open room shows. */
data class GroupRoomUiState(
    val room: GroupRoom,
    val rows: List<GroupRow> = emptyList(),
    val statuses: Map<String, GroupMemberStatus> = emptyMap(),
    val driver: GroupDriverStatus? = null,
    /** Turn-limit pauses Continue can reopen, by the cap event's id. */
    val pauses: Map<String, GroupPause> = emptyMap(),
    val continuing: Set<String> = emptySet(),
    val loading: Boolean = true,
    val sending: Boolean = false,
    /** A message whose send's outcome is unknown: Retry sends it again under the same id. */
    val pendingText: String? = null,
    val error: String? = null,
    /** The room was disbanded or no longer exists: its page closes. */
    val gone: Boolean = false,
) {
    val pendingApprovals: List<GroupPendingApproval> get() = driver?.pendingApprovals.orEmpty()
    val working: Boolean get() = driver?.working == true
}

/**
 * One open room (iOS `AppState+GroupChats`: `openGroupRoom`,
 * `pollActiveRoomOnce`, `sendGroupRoomMessage`, stop, disband, approve).
 * The room log has no stream, so the screen calls [poll] every
 * [POLL_INTERVAL_MS]; no Android types, so tests drive it with a fake rpc.
 */
class GroupRoomSession(
    private val api: GroupsApi,
    initial: GroupRoom,
    private val capabilities: GroupCapabilities? = null,
    private val mintEventId: () -> String = { "conduit-${UUID.randomUUID().toString().lowercase()}" },
) {
    private val replay = GroupRoomReplay(initial.roomId)
    /** One read of the log at a time: a send or a stop polls beside the screen's own timer. */
    private val reading = Mutex()
    private val outbox = GroupRoomOutbox()
    private val _state = MutableStateFlow(GroupRoomUiState(initial))
    val state: StateFlow<GroupRoomUiState> = _state.asStateFlow()

    val canStop: Boolean get() = capabilities?.supports("groups.stop") != false
    val canApprove: Boolean get() = capabilities?.supports("groups.approve") != false
    val canRename: Boolean get() = capabilities?.supports("groups.rename") == true
    val canContinue: Boolean get() = capabilities?.supports("groups.continue") == true

    /** Whether the room's settings can be changed: the host has `groups.context` and told us the current ones. */
    val canEditSettings: Boolean
        get() = capabilities?.supports("groups.context") == true &&
            _state.value.driver?.roomContext != null && !_state.value.room.isDisbanded

    /** Reads the room's tail and status; the room opens with whatever loaded. */
    suspend fun open() = reading.withLock {
        try {
            val (room, driver) = api.state(replay.roomId)
            if (room.isDisbanded) return@withLock close(room)
            readTail(room.latestSeq ?: 0)
            publish(room, driver, loading = false, error = null)
        } catch (e: Throwable) {
            if (isCancellation(e)) throw e
            if (isGone(e)) return@withLock close(null)
            _state.update { it.copy(loading = false, error = trf("Could not load this group chat: %s", describe(e))) }
        }
    }

    /**
     * Reads the newest of a log that ends at [latestSeq]. Hermes pages forward from `since_seq`, so 0 would
     * bring a long room's oldest events, and it cuts a page at 2 MB, so large ones take more than one.
     */
    private suspend fun readTail(latestSeq: Int) {
        val window = minOf(GroupRoomReplay.TAIL_WINDOW, capabilities?.maxLogLimit ?: GroupRoomReplay.TAIL_WINDOW)
        var page = api.log(replay.roomId, (latestSeq - window).coerceAtLeast(0), window)
        replay.adoptInitialTail(page)
        while (replay.cursor < latestSeq && page.events.isNotEmpty()) {
            page = api.log(replay.roomId, replay.sinceSeq, window)
            replay.adopt(page)
        }
    }

    /** One poll tick: the log's delta since the cursor, then the driver status. */
    suspend fun poll() = reading.withLock {
        try {
            val page = api.log(replay.roomId, replay.sinceSeq)
            if (replay.pageSkipsAhead(page)) {
                // A gap: rebuild from the authoritative tail rather than draw a truncated room.
                readTail(page.latestSeq)
            } else {
                replay.adopt(page)
            }
            val (room, driver) = api.state(replay.roomId)
            if (room.isDisbanded) return@withLock close(room)
            publish(room, driver, loading = false, error = _state.value.error?.takeUnless { it.startsWith("Could not load") })
        } catch (e: Throwable) {
            if (isCancellation(e)) throw e
            // A transient failure keeps the room and tries again next tick.
            if (isGone(e)) close(null)
        }
    }

    /**
     * Sends [raw] to the room. A retry of the pending text reuses its event
     * id, so an ambiguous failure never posts a twin. Returns whether the
     * send was registered (the composer clears its draft only then).
     */
    suspend fun send(raw: String): Boolean {
        val text = raw.trim()
        val now = _state.value
        if (text.isEmpty() || now.sending || now.room.isDisbanded) return false
        if (!outbox.accepts(text)) {
            _state.update { it.copy(error = tr("Your previous message is still pending. Retry it from the room, or wait for it to deliver.")) }
            return false
        }
        val pending = outbox.beginSend(text, mintEventId)
        _state.update { it.copy(sending = true, pendingText = pending.text, error = null) }
        try {
            api.send(replay.roomId, pending.eventId, pending.text)
            outbox.accept(pending.eventId)
            _state.update { it.copy(sending = false, pendingText = null) }
            poll()
        } catch (e: CancellationException) {
            _state.update { it.copy(sending = false) }
            throw e
        } catch (e: Throwable) {
            _state.update { it.copy(sending = false, error = "Could not send: ${describe(e)}") }
        }
        return true
    }

    /** Retries the pending message under its first id. */
    suspend fun retry(): Boolean = _state.value.pendingText?.let { send(it) } ?: false

    suspend fun stop() = act("stop") {
        api.stop(replay.roomId)
        poll()
    }

    suspend fun disband(): Boolean = act("disband") { api.disband(replay.roomId) }
        .also { if (it) close(null) }

    suspend fun rename(name: String): Boolean = act("rename") {
        api.rename(replay.roomId, name.trim())
        poll()
    }

    /** Continues a discussion paused at its cap (`groups.continue`). */
    suspend fun continueDiscussion(discussionEventId: String): Boolean {
        val now = _state.value
        if (!canContinue || discussionEventId in now.continuing ||
            now.pauses.values.none { it.discussionEventId == discussionEventId }
        ) return false
        _state.update { it.copy(continuing = it.continuing + discussionEventId) }
        return try {
            api.continueDiscussion(replay.roomId, discussionEventId)
            poll()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update { it.copy(error = trf("Could not continue this conversation: %s", describe(e))) }
            false
        } finally {
            _state.update { it.copy(continuing = it.continuing - discussionEventId) }
        }
    }

    /**
     * Saves the room's settings. [eventId] is the save's retry key (the same
     * settings sent again keep it). Returns the error to show, or null once
     * the host took it.
     */
    suspend fun saveSettings(context: GroupRoomContext, eventId: String, original: GroupRoomContext?): String? {
        if (!canEditSettings) return tr("Connect to Hermes to change this group chat's settings.")
        val driver = _state.value.driver
        val offers = !driver?.routingModes.isNullOrEmpty() || original?.newerRouting?.isNotEmpty() == true
        val includeRouting = GroupRoomSettings.includesRouting(context, original ?: driver?.roomContext, offers)
        return try {
            val saved = api.context(replay.roomId, eventId, context, includeRouting)
            _state.update { s -> s.copy(driver = s.driver?.copy(roomContext = saved)) }
            poll()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            describe(e)
        }
    }

    suspend fun approve(approval: GroupPendingApproval, choice: String): Boolean {
        if (!approval.allows(choice)) return false
        return act("answer") {
            api.approve(replay.roomId, approval, choice)
            poll()
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private suspend fun act(what: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        _state.update { it.copy(error = "Could not $what: ${describe(e)}") }
        false
    }

    private fun publish(room: GroupRoom, driver: GroupDriverStatus?, loading: Boolean, error: String?) {
        _state.update {
            it.copy(
                room = room,
                rows = GroupTranscript.rows(replay.events, room.members),
                statuses = GroupTranscript.memberStatuses(replay.events, room.members, driver),
                pauses = GroupRoomSettings.continuable(replay.events, driver?.maxContinues),
                driver = driver,
                loading = loading,
                error = error,
            )
        }
    }

    private fun close(room: GroupRoom?) {
        _state.update { it.copy(room = room ?: it.room, loading = false, gone = true) }
    }

    /** Whether [e] ends this coroutine. A call with no answer throws a cancellation too, but is a failure. */
    private suspend fun isCancellation(e: Throwable): Boolean =
        e is CancellationException && (e !is TimeoutCancellationException || !currentCoroutineContext().isActive)

    private fun isGone(e: Throwable): Boolean =
        e is RpcError && e.message.contains("not found", ignoreCase = true)

    private fun describe(e: Throwable): String = dashboardErrorMessage(e)

    companion object {
        const val POLL_INTERVAL_MS = 3_000L
    }
}
