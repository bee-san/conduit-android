package app.conduit.android.ui

import app.conduit.android.data.trf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.conduit.android.data.BotWorkDiskCache
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.ChatCache
import app.conduit.android.data.ChatMutes
import app.conduit.android.data.ChatMutesApi
import app.conduit.android.data.CredentialStore
import app.conduit.android.data.Credentials
import app.conduit.android.data.SessionManagement
import app.conduit.android.data.SessionsFilter
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.net.SocketState
import app.conduit.android.proto.SessionSummary
import app.conduit.android.proto.StreamEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** UI state for [SessionsViewModel]. */
data class SessionsUiState(
    /** Rows the filter lists (archived and deleted ones left out), in the list's order. */
    val sessions: List<SessionSummary> = emptyList(),
    /** The Pinned section, top first, in the order the person set. */
    val pinned: List<SessionSummary> = emptyList(),
    /** Every pinned chat, top first, whatever the filter: what Reorder pinned chats lists. */
    val pinnedAll: List<SessionSummary> = emptyList(),
    /** Rows under Pinned, newest first. */
    val recent: List<SessionSummary> = emptyList(),
    /** A few chats to pick up again from Bots Home, whatever the filter ([SessionManagement.homeChats]). */
    val homeChats: List<SessionSummary> = emptyList(),
    /** Pinned chats' ids, top first: the Pinned order. */
    val pinnedIds: List<String> = emptyList(),
    /** Chats marked Done through the plugin. */
    val doneIds: Set<String> = emptySet(),
    val filter: SessionsFilter = SessionsFilter.All,
    val profiles: List<String> = emptyList(),
    val currentProfile: String = "default",
    val refreshing: Boolean = false,
    val loading: Boolean = false,
    /** A listing read is in flight: the list says "Updating…" over its rows (iOS `isReadingStaleChatList`). */
    val reading: Boolean = false,
    val error: String? = null,
    /**
     * Chat id -> newest shown message in its saved transcript on this
     * phone, for the row's second line (issue #150); absent when the chat
     * was never opened here. Worked out at publish time from
     * [ChatCache]'s in-memory snippets, so drawing a row is a map lookup.
     */
    val chatPreviews: Map<String, String> = emptyMap(),
    /** Muted chats, per profile, as the notifier plugin keeps them (iOS `ChatMutes`). */
    val mutes: ChatMutes = ChatMutes(),
)

/**
 * Sessions list: loads `sessions()` + `profiles()` and the Done marks,
 * reloads on [StreamEvent.SessionsChanged] debounced 500 ms, profile switch
 * saves `Credentials.copy(profile=…)` and signs in again.
 *
 * Chat management (Plan 2, task 2.2): rename (`session.title`), Pin/Unpin,
 * Archive and Delete (`PATCH`/`DELETE /api/sessions/{id}`), Mark Done (the
 * plugin route), and the In progress / Done filters. A chat changed
 * elsewhere makes its write fail: the error is shown and the list reloads
 * (Review Focus 2).
 *
 * No Android Context; dependencies come through the constructor.
 */
@OptIn(FlowPreview::class)
class SessionsViewModel(
    private val connection: ConduitConnection,
    private val credentialStore: CredentialStore,
    /** Offline copy of the list (plan 2, task 2.8); null keeps the list online-only, as tests do. */
    private val cache: ChatCache? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    /** App-scoped workstreams store used to filter unlisted workstream sessions out of Chats/search. */
    private val botWorkStore: BotWorkStore? = null,
    /** Offline disk cache for bot workstreams wiped on Delete Saved Chats / Remove Dashboard. */
    private val botWorkCache: BotWorkDiskCache? = null,
    /** Clears delivered notifications when a chat is marked done, archived, or deleted from the list. */
    private val onChatCleared: (profile: String, sessionId: String, includeWaiting: Boolean) -> Unit = { _, _, _ -> },
    /** Receives the visible dashboard chats and pin order for the launcher chat index. */
    private val onChatListChanged: ((List<SessionSummary>, List<String>) -> Unit)? = null,
    /** Called when the active sign-in's biometric lock setting toggles. */
    private val onBiometricLockChanged: (() -> Unit)? = null,
    /** Muted chats route; null = feature off, tests and hosts without the plugin keep working. */
    private val mutesApi: ChatMutesApi? = null,
) : ViewModel() {

    private data class ProfileSnapshot(
        val rows: List<SessionSummary>,
        val cronRows: List<SessionSummary>,
        val doneIds: Set<String>,
        val pinnedIds: List<String>,
        val fetchedAtMs: Long,
    )

    private val _state = MutableStateFlow(SessionsUiState())
    val state: StateFlow<SessionsUiState> = _state.asStateFlow()

    private val sessionsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 64)

    /** Chats archived or deleted from this screen, kept out of later listings that still carry them. */
    private val archivedIds = mutableSetOf<String>()
    private val deletedIds = mutableSetOf<String>()

    /** Every row the last listing carried, before the filter: the sections are worked out from these. */
    private var rows: List<SessionSummary> = emptyList()

    /** The listing's scheduled (cron) runs, split off so they list under Scheduled alone (iOS `cronSessions`). */
    private var cronRows: List<SessionSummary> = emptyList()

    /** Pins drawn from the saved list: a live listing drops those the host no longer reports. */
    private var savedPins: Set<String> = emptySet()

    /** Pulse's home chat (iOS `pulseHomeChat`): its row never lists as a chat. */
    private var pulseHomeChatId: String? = null
    private var pulseHomeProfile: String? = null
    private var pulseHomeLoaded: Boolean = false

    /** Last profile confirmed by the connection; failed switches roll back here. */
    private var committedProfile: String = profileName()

    /** In-flight switch and reload jobs, cancelled when superseded so rapid taps never flood the gateway. */
    private var profileSwitchJob: Job? = null
    private var reloadJob: Job? = null
    /** [readExtras], apart from the listing so no slow read holds the chats back. */
    private var extrasJob: Job? = null
    /** Its Done and mutes reads: a mark or mute set here is newer than their answer, so it cancels them. */
    private var doneRead: Job? = null
    private var mutesRead: Job? = null
    // Mutation reloads run outside reloadJob. Only the latest listing may publish or save.
    private var listingGeneration = 0L

    /** Short-lived in-memory snapshots per profile so bouncing between profiles is instant and avoids redundant reads. */
    private val profileSnapshots = mutableMapOf<String, ProfileSnapshot>()

    init {
        // Reopening the app resumes the saved sign-in before its socket is
        // open; a listing then would throw "socket is not open". Say the list
        // is loading until the first answer, and load it once the saved
        // sign-in's socket reopens (as ChatViewModel does).
        _state.update { it.copy(loading = true, currentProfile = committedProfile) }
        // The list as it was last shown opens at once, while the dashboard
        // is asked again (iOS `SavedChatList`, OfflineChatCache.swift:211-232).
        seedFromCache(committedProfile)
        seedProfilesFromCache()
        // reload on StreamEvent.SessionsChanged, debounced 500 ms
        viewModelScope.launch {
            connection.events
                .filterIsInstance<StreamEvent.SessionsChanged>()
                .collect { sessionsChanged.tryEmit(Unit) }
        }
        viewModelScope.launch {
            sessionsChanged
                .debounce(RELOAD_DEBOUNCE_MS)
                .collect {
                    profileSnapshots.remove(_state.value.currentProfile)
                    reload()
                }
        }
        // A chat saved in the background (its screen left, a turn settled)
        // moves its row's second line at once (issue #150): re-derive the
        // snippets from the cache's memory, no listing read involved.
        cache?.let { chatCache ->
            viewModelScope.launch {
                chatCache.snippetRevision.collect { publish() }
            }
        }
        // Whenever any bot's known workstream session IDs change (hydrate or
        // live refresh), immediately re-publish so newly discovered workstreams
        // vanish from Chats and search without re-fetching the session catalog.
        botWorkStore?.let { store ->
            viewModelScope.launch {
                var lastGeneration = store.state.value.workstreamsGeneration
                store.state.collect { workState ->
                    if (workState.workstreamsGeneration != lastGeneration) {
                        lastGeneration = workState.workstreamsGeneration
                        publish()
                    }
                }
            }
        }
        viewModelScope.launch {
            connection.reconnected.collect {
                profileSnapshots.clear()
                reloadJob?.cancel()
                reloadJob = launch { reloadInternal(includeProfiles = true, includePulse = true) }
            }
        }
        // An already open socket (a sign-in just made) lists at once.
        if (connection.state.value == SocketState.Open) reload()
    }

    /** Current selected profile. */
    val currentProfile: String get() = _state.value.currentProfile

    /** Reload `session.list` + `profiles.list` + the Done marks. */
    fun reload() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            reloadInternal(includeProfiles = true, includePulse = !pulseHomeLoaded)
        }
    }

    /** Pull-to-refresh. */
    fun refresh() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            profileSnapshots.remove(_state.value.currentProfile)
            _state.update { it.copy(refreshing = true) }
            try {
                reloadInternal(includeProfiles = true, includePulse = true)
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    private suspend fun reloadInternal(
        clearError: Boolean = true,
        includeProfiles: Boolean = true,
        includePulse: Boolean = !pulseHomeLoaded,
    ) {
        // During switch debounce the connection still lists the outgoing profile.
        if (profileSwitchJob?.isActive == true && committedProfile != _state.value.currentProfile) return
        val generation = ++listingGeneration
        _state.update { it.copy(loading = true, reading = true, error = if (clearError) null else it.error) }
        val current = connection.savedCredentials()?.profile ?: _state.value.currentProfile
        extrasJob?.cancel()
        val extras = viewModelScope.launch { readExtras(current, includeProfiles, includePulse) }
        extrasJob = extras
        try {
            val sessions = connection.sessions()
            if (generation != listingGeneration) return
            val fetchedAtMs = nowMs()
            val order = SessionManagement.reconcilingPins(sessions, _state.value.pinnedIds, savedPins)
            // iOS fetches cron runs apart from the main list (`source=cron` vs
            // `exclude_sources=cron`, AppState+SessionCatalog.swift:759-823);
            // Connection's one listing carries both, so split them here.
            rows = sessions.filterNot { SessionManagement.isCron(it) }
            cronRows = sessions.filter { SessionManagement.isCron(it) }
            committedProfile = current
            _state.update {
                it.copy(profiles = it.profiles.ifEmpty { listOf(current) }, currentProfile = current, loading = false)
            }
            publish(order = order)
            cache?.saveList(dashboardKey(), current, sessions)
            // A fresh snapshot skips the next read of this profile, so it waits for the extras too.
            viewModelScope.launch {
                extras.join()
                if (generation == listingGeneration) {
                    profileSnapshots[current] =
                        ProfileSnapshot(rows, cronRows, _state.value.doneIds, _state.value.pinnedIds, fetchedAtMs)
                }
            }
        } catch (t: Throwable) {
            if (isCancellation(t)) throw t
            if (generation != listingGeneration) return
            if (t is IOException && connection.state.value != SocketState.Open) {
                // The saved sign-in is still opening its socket: keep saying
                // the list is loading (no error, no "No Sessions"); the
                // reconnect lists it.
                _state.update { it.copy(loading = true, error = null) }
            } else {
                _state.update { it.copy(loading = false, error = reason(t)) }
            }
        } finally {
            // Only the read itself counts, not the loading state an offline
            // list keeps until its reconnect (iOS `isReadingStaleChatList`).
            if (generation == listingGeneration) _state.update { it.copy(reading = false) }
        }
    }

    /**
     * Reads what shows around the chats: the profile strip, Done marks, mutes and Pulse's home chat.
     * Each fills in when it lands (iOS reads them apart from its list too), and one that fails or
     * times out leaves what was known.
     */
    private suspend fun readExtras(profile: String, includeProfiles: Boolean, includePulse: Boolean) = coroutineScope {
        if (includeProfiles || _state.value.profiles.isEmpty()) launch {
            try {
                val fetched = connection.profiles()
                _state.update { it.copy(profiles = orderProfiles(fetched, it.profiles.ifEmpty { listOf(profile) })) }
            } catch (t: Throwable) {
                if (isCancellation(t)) throw t
                // A socket still opening is no error: the reconnect reads them.
                if (t !is IOException || connection.state.value == SocketState.Open) {
                    _state.update { it.copy(error = it.error ?: reason(t)) }
                }
            }
        }
        // Hosts without the notifier/mutes/pulse plugins keep prior local state.
        doneRead = launch {
            answerOrNull { connection.doneIds(profile) }?.let { publish(done = it) }
        }
        if (mutesApi != null) mutesRead = launch {
            val mutes = answerOrNull { mutesApi.read(nowMs()) } ?: return@launch
            _state.update { it.copy(mutes = it.mutes.droppingEnded(nowMs()).replacing(mutes, profile, activeDashboardId())) }
        }
        // Pulse's home chat (iOS `rememberPulseHome`): gateway-wide, read once per connection / refresh.
        if (includePulse) launch {
            val page = answerOrNull { connection.pulseApi()?.feed(proposals = false, looks = false) } ?: return@launch
            pulseHomeChatId = page.homeChatId
            pulseHomeProfile = page.profile
            pulseHomeLoaded = true
            publish()
        }
    }

    /**
     * Draws the last saved list for this (dashboard, profile) until the live
     * listing lands. Presentation only: [reloadInternal]'s answer replaces
     * it. Its pins show only while no others are known (iOS `isSessionPinned`),
     * and [savedPins] lets that answer drop them.
     */
    private fun seedFromCache(profile: String = profileName()): Boolean {
        val cached = cache?.loadList(dashboardKey(), profile) ?: return false
        rows = cached.sessions.filterNot { SessionManagement.isCron(it) }
        cronRows = cached.sessions.filter { SessionManagement.isCron(it) }
        _state.update {
            it.copy(
                loading = false,
                profiles = it.profiles.ifEmpty { listOf(profile) },
                currentProfile = profile,
            )
        }
        val order = _state.value.pinnedIds.ifEmpty {
            cached.sessions.filter { it.pinned }.map { it.id }.also { savedPins = it.toSet() }
        }
        publish(order = order)
        return true
    }

    /** Seeds the profile switcher strip from cached bot roster before the live catalog arrives. */
    private fun seedProfilesFromCache() {
        val dashboard = dashboardKey().takeIf { it.isNotBlank() } ?: return
        val cached = cache?.loadBots(dashboard)?.bots?.mapNotNull { it.name.trim().ifEmpty { null } }.orEmpty()
        if (cached.isNotEmpty()) _state.update { it.copy(profiles = orderProfiles(cached + committedProfile)) }
    }

    private suspend fun <T> answerOrNull(read: suspend () -> T): T? = try {
        read()
    } catch (t: Throwable) {
        if (isCancellation(t)) throw t
        null
    }

    /** Whether [t] ends this coroutine. An RPC with no answer throws a cancellation too, but is a failure. */
    private fun isCancellation(t: Throwable): Boolean = t is CancellationException && t !is TimeoutCancellationException

    private fun restoreSnapshot(profile: String): Boolean {
        val snap = profileSnapshots[profile] ?: return false
        rows = snap.rows
        cronRows = snap.cronRows
        _state.update { it.copy(loading = false, currentProfile = profile) }
        publish(order = snap.pinnedIds, done = snap.doneIds)
        return true
    }

    /** The dashboard's address, the cache's first key (iOS `dashboardID`). */
    private fun dashboardKey(): String =
        connection.savedCredentials()?.baseUrl ?: credentialStore.load()?.baseUrl ?: ""

    private fun profileName(): String =
        connection.savedCredentials()?.profile ?: credentialStore.load()?.profile ?: "default"

    /** Work out the Pinned and Recent sections from the rows and the filter. */
    private fun publish(
        order: List<String> = _state.value.pinnedIds,
        done: Set<String> = _state.value.doneIds,
    ) {
        // Pulse's home chat shows as the Pulse screen, not in Chats (iOS
        // `isPulseHomeChat`), and bot workstreams live in the Work panel
        // (iOS `isWorkstreamRow`, excluding `from_call` voice jobs): both stay
        // out of every section the publish works out, and so out of search.
        val workstreamIds = botWorkStore?.allWorkstreamSessionIds().orEmpty()
        val visible = SessionManagement.visible(rows, archivedIds, deletedIds, workstreamIds)
            .filterNot { SessionManagement.isPulseHome(it, pulseHomeChatId, pulseHomeProfile) }
        val visibleCron = SessionManagement.visible(cronRows, archivedIds, deletedIds, workstreamIds)
        val filtered = SessionManagement.filter(visible, visibleCron, done, _state.value.filter)
        val pinnedAll = SessionManagement.pinned(visible + visibleCron, order)
        _state.update {
            it.copy(
                sessions = filtered,
                pinnedIds = order,
                pinned = SessionManagement.pinned(filtered, order),
                pinnedAll = pinnedAll,
                recent = SessionManagement.recent(filtered, order),
                homeChats = SessionManagement.homeChats(pinnedAll, visible, done),
                doneIds = done,
                chatPreviews = chatPreviewsFor(visible + visibleCron),
            )
        }
        onChatListChanged?.invoke(visible, order)
    }

    /**
     * The newest saved message per listed chat (issue #150), from
     * [ChatCache]'s in-memory snippets: the first publish for a chat
     * reads its saved copy once, later ones are map lookups.
     */
    private fun chatPreviewsFor(listed: List<SessionSummary>): Map<String, String> {
        val chatCache = cache ?: return emptyMap()
        val dashboard = dashboardKey()
        val profile = _state.value.currentProfile
        if (dashboard.isBlank() || profile.isBlank()) return emptyMap()
        val snippets = LinkedHashMap<String, String>()
        for (row in listed) {
            chatCache.latestSnippet(dashboard, profile, row.id)?.let { snippets[row.id] = it }
        }
        return snippets
    }

    /** The current rows with one changed, then the sections worked out again. */
    private fun replaceRow(id: String, change: (SessionSummary) -> SessionSummary) {
        rows = rows.map { if (it.id == id) change(it) else it }
        cronRows = cronRows.map { if (it.id == id) change(it) else it }
        profileSnapshots.remove(_state.value.currentProfile)
        publish()
    }

    private fun dropRow(id: String) {
        rows = rows.filterNot { it.id == id }
        cronRows = cronRows.filterNot { it.id == id }
        profileSnapshots.remove(_state.value.currentProfile)
        publish(order = _state.value.pinnedIds.filterNot { it == id })
    }

    // --- rename ---

    /** Rename a chat: `session.title`. An unchanged or empty title does nothing. */
    fun rename(session: SessionSummary, title: String) {
        val normalized = SessionManagement.normalizedTitle(title, session.title) ?: return
        viewModelScope.launch {
            try {
                val kept = connection.renameSession(session.id, normalized)
                replaceRow(session.id) { it.copy(title = kept) }
            } catch (t: Throwable) {
                fail(trf("Could not rename this conversation: %s", reason(t)))
            }
        }
    }

    // --- pin ---

    /**
     * Pin or unpin a chat. The Pinned section moves at once, as iOS keeps a
     * pin on the phone until Hermes takes it; a refused write says why and
     * reloads the list.
     */
    fun togglePin(session: SessionSummary) {
        val pinned = session.id !in _state.value.pinnedIds
        val order = SessionManagement.withPin(_state.value.pinnedIds, session.id, pinned)
        profileSnapshots.remove(_state.value.currentProfile)
        if (pinned) savedPins -= session.id
        publish(order = order)
        viewModelScope.launch {
            try {
                connection.setPinned(session.id, pinned, _state.value.currentProfile)
                reloadInternal(clearError = false)
            } catch (t: Throwable) {
                val where = if (pinned) "Pinned on this phone only." else "Unpinned on this phone only."
                fail("$where ${reason(t)}")
            }
        }
    }

    /** A drag in the Reorder pinned chats sheet: [from] and [to] are places in the Pinned section. */
    fun movePinned(from: Int, to: Int) {
        val order = SessionManagement.moved(_state.value.pinnedIds, from, to)
        if (order == _state.value.pinnedIds) return
        profileSnapshots.remove(_state.value.currentProfile)
        publish(order = order)
    }

    // --- archive / delete ---

    /** Archive a chat: it leaves the list, and its pin (iOS `removePinnedState(unpinOnHost: true)`). */
    fun archive(session: SessionSummary) {
        val wasPinned = session.id in _state.value.pinnedIds
        viewModelScope.launch {
            try {
                val profile = _state.value.currentProfile
                connection.setArchived(session.id, archived = true, profile = profile)
                cache?.removeTranscript(dashboardKey(), profile, session.id)
                if (wasPinned) {
                    // The archived chat's pin goes too; a refusal here does not
                    // undo the archive.
                    runCatching { connection.setPinned(session.id, pinned = false, profile = profile) }
                }
                archivedIds += session.id
                onChatCleared(profile, session.id, true)
                dropRow(session.id)
                reloadInternal(clearError = false)
            } catch (t: Throwable) {
                fail(trf("Could not archive this conversation: %s", reason(t)))
            }
        }
    }

    /** Delete a chat for good (the caller asks first). */
    fun delete(session: SessionSummary) {
        viewModelScope.launch {
            try {
                val profile = _state.value.currentProfile
                connection.deleteSession(session.id, profile)
                cache?.removeTranscript(dashboardKey(), profile, session.id)
                deletedIds += session.id
                onChatCleared(profile, session.id, true)
                dropRow(session.id)
                reloadInternal(clearError = false)
            } catch (t: Throwable) {
                fail(trf("Could not delete this conversation: %s", reason(t)))
            }
        }
    }

    // --- done ---

    /**
     * Mark a chat Done or open again through the plugin. The mark shows at
     * once (dimmed with a check); a refused write puts it back and the list
     * reloads, as iOS re-reads the marks without a notice.
     */
    fun setDone(session: SessionSummary, done: Boolean) {
        val previous = _state.value.doneIds
        val next = if (done) previous + session.id else previous - session.id
        profileSnapshots.remove(_state.value.currentProfile)
        doneRead?.cancel()
        publish(done = next)
        viewModelScope.launch {
            try {
                val profile = _state.value.currentProfile
                val marks = connection.setDone(listOf(session.id), done, profile)
                if (done) onChatCleared(profile, session.id, false)
                if (marks != null) publish(done = marks) else reloadInternal(clearError = false)
            } catch (t: Throwable) {
                publish(done = previous)
                reloadInternal(clearError = false)
            }
        }
    }

    // --- mutes ---

    /**
     * Mute the chats for [duration] (null unmutes them): shown at once, then
     * on the host, whose answer replaces what this showed. A failed write puts
     * back the previous mutes and re-reads them without a notice, as iOS does.
     */
    fun setChatMute(sessions: List<SessionSummary>, duration: ChatMutes.Duration?) {
        val api = mutesApi ?: return
        val ids = sessions.flatMap { ChatMutes.idsFor(it) }.distinct().take(ChatMutes.MAX_IDS)
        if (ids.isEmpty()) return
        val profile = _state.value.currentProfile
        val now = nowMs()
        val previous = _state.value.mutes
        mutesRead?.cancel()
        _state.update { it.copy(mutes = previous.setting(ids, duration, profile, now)) }
        viewModelScope.launch {
            val answered = answerOrNull { api.set(ids, duration, now) }
            if (answered != null) {
                val dashboardId = activeDashboardId()
                _state.update { it.copy(mutes = it.mutes.replacing(answered, profile, dashboardId)) }
            } else {
                _state.update { it.copy(mutes = previous) }
                reloadInternal(clearError = false)
            }
        }
    }

    // --- filters ---

    /** All / In progress / Done (iOS `V2SessionFilter`). */
    fun setFilter(filter: SessionsFilter) {
        if (filter == _state.value.filter) return
        _state.update { it.copy(filter = filter) }
        publish()
    }

    /** Clear the error shown over the list. */
    fun clearError() = _state.update { it.copy(error = null) }

    /** Search current listed sessions while excluding unlisted workstreams. */
    fun searchSessions(query: String): List<SessionSummary> =
        SessionManagement.search(_state.value.sessions, query, botWorkStore?.allWorkstreamSessionIds().orEmpty())

    /**
     * Picks the newest eligible chat for auto-resume, never returning archived rows, cron runs,
     * Pulse home chats, or unlisted workstreams.
     */
    fun autoResumeCandidate(): SessionSummary? = SessionManagement.pickAutoResumeSession(
        rows = SessionManagement.visible(rows, archivedIds, deletedIds),
        workstreamSessionIds = botWorkStore?.allWorkstreamSessionIds().orEmpty(),
        pulseHomeChatId = pulseHomeChatId,
        pulseHomeProfile = pulseHomeProfile,
    )

    /** Whether [sessionId] belongs to a known unlisted workstream (excluding `from_call` voice jobs). */
    fun isWorkstreamSession(sessionId: String): Boolean =
        botWorkStore?.isWorkstreamSession(sessionId) == true

    /**
     * True when opening a linked/notified [sessionId] should skip the sessions catalog refresh
     * and resume directly by session ID (iOS `openLinkedSession` / `notificationOpenNeedsAuthoritativeRead`).
     */
    fun shouldSkipCatalogRefreshForOpen(sessionId: String): Boolean =
        SessionManagement.shouldSkipCatalogRefreshForOpen(sessionId, botWorkStore)

    private suspend fun fail(message: String) {
        _state.update { it.copy(error = message) }
        reloadInternal(clearError = false)
    }

    /** What a failed mutation says: the dashboard's own words when it has them. */
    private fun reason(t: Throwable): String = dashboardErrorMessage(t)

    /**
     * Switch profile with rapid-tap coalescing, in-flight cancellation, open-socket
     * hand-off ([ConduitConnection.switchProfile]), and short-TTL snapshot reuse so
     * tapping across profiles never floods gateway login or session routes.
     *
     * A refused switch rolls back to [committedProfile] without overwriting saved
     * credentials and leaves switching fully recoverable on the next tap.
     */
    fun switchProfile(profile: String) {
        val target = profile.trim()
        if (target.isEmpty()) return
        if (target == _state.value.currentProfile && profileSwitchJob?.isActive != true) return

        listingGeneration++
        profileSwitchJob?.cancel()
        reloadJob?.cancel()
        extrasJob?.cancel()

        // Immediately reflect the tapped profile in the strip and show any cached
        // snapshot so switching feels instant; if the switch fails we roll back.
        val hadInMemory = restoreSnapshot(target)
        if (!hadInMemory) {
            val hadDisk = seedFromCache(target)
            if (!hadDisk) {
                _state.update { it.copy(currentProfile = target, error = null) }
            } else {
                _state.update { it.copy(error = null) }
            }
        } else {
            _state.update { it.copy(error = null) }
        }

        profileSwitchJob = viewModelScope.launch {
            delay(PROFILE_SWITCH_DEBOUNCE_MS)
            val current = connection.savedCredentials() ?: credentialStore.load()
            if (current == null) {
                rollbackSwitch(null)
                return@launch
            }
            val updated = current.copy(profile = target)
            try {
                connection.switchProfile(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                rollbackSwitch(reason(t))
                return@launch
            }
            credentialStore.save(updated)
            committedProfile = target
            _state.update { it.copy(currentProfile = target, pinnedIds = profileSnapshots[target]?.pinnedIds ?: emptyList()) }
            archivedIds.clear()
            deletedIds.clear()

            val snap = profileSnapshots[target]
            val isFresh = snap != null && (nowMs() - snap.fetchedAtMs) in 0 until PROFILE_CACHE_FRESH_MS
            if (isFresh) {
                restoreSnapshot(target)
                _state.update { it.copy(loading = false, reading = false) }
            } else {
                if (snap == null && !seedFromCache(target)) {
                    // Nothing saved for this profile: don't leave the last one's chats up if the read fails.
                    rows = emptyList()
                    cronRows = emptyList()
                    publish()
                }
                reloadInternal(
                    includeProfiles = _state.value.profiles.size <= 1,
                    includePulse = !pulseHomeLoaded,
                )
            }
        }
    }

    private fun rollbackSwitch(errorMessage: String?) {
        val prev = committedProfile
        if (!restoreSnapshot(prev)) {
            seedFromCache(prev)
        }
        _state.update {
            it.copy(
                currentProfile = prev,
                loading = false,
                reading = false,
                error = errorMessage,
            )
        }
    }

    private fun resetLocalSessionState() {
        listingGeneration++
        profileSwitchJob?.cancel()
        reloadJob?.cancel()
        extrasJob?.cancel()
        profileSnapshots.clear()
        pulseHomeLoaded = false
        pulseHomeChatId = null
        pulseHomeProfile = null
    }

    /** Sign out: the saved chats and list go with the sign-in (iOS `wipeOfflineChatCache`). */
    fun signOut() {
        resetLocalSessionState()
        cache?.wipeAll()
        botWorkCache?.wipeAll()
        botWorkStore?.clear()
        HeldSends.clear()
        LegacyWebViewCookies.clearAll()
        connection.signOut()
    }

    /** Help & privacy > Delete Saved Chats (iOS `deleteSavedChats`): every saved list and copy goes; Hermes is untouched. */
    fun deleteSavedChats() {
        profileSnapshots.clear()
        cache?.wipeAll()
        botWorkCache?.wipeAll()
        botWorkStore?.clear()
    }

    /**
     * Saved Dashboards > Remove Dashboard (iOS `AppState+Dashboards`): the
     * saved sign-in, the remembered address and its saved chats all go.
     */
    fun removeDashboard() {
        resetLocalSessionState()
        val activeId = registry?.activeId()
        val address = (connection.savedCredentials() ?: credentialStore.load())?.baseUrl
            ?: credentialStore.rememberedDashboard()?.baseUrl
        address?.takeIf { it.isNotBlank() }?.let {
            cache?.wipeDashboard(it)
            botWorkCache?.wipeDashboard(it)
            HeldSends.clearDashboard(it)
        }
        activeId?.takeIf { it.isNotBlank() }?.let { botWorkCache?.wipeDashboard(it) }
        botWorkStore?.clear()
        credentialStore.forgetDashboard()
        LegacyWebViewCookies.clearAll()
        connection.signOut()
    }

    // --- saved dashboards (iOS multi-dashboard, SavedDashboardsView) ---

    private val registry get() = (credentialStore as? app.conduit.android.data.RegistryCredentialStore)?.registry

    /** Every dashboard saved on this phone. */
    fun savedDashboards(): List<app.conduit.android.data.SavedDashboardEntry> = registry?.dashboards().orEmpty()

    /** The dashboard that is open now. */
    fun activeDashboardId(): String? = registry?.activeId()

    /** Whether biometric unlock guards the open dashboard's saved sign-in. */
    fun requiresBiometric(): Boolean = (connection.savedCredentials() ?: credentialStore.load())?.requireBiometric == true

    /** Settings > Connection > Use biometrics: guards (or stops guarding) the saved sign-in. */
    fun setRequireBiometric(on: Boolean) {
        val current = connection.savedCredentials() ?: credentialStore.load() ?: return
        if (current.requireBiometric != on) {
            credentialStore.save(current.copy(requireBiometric = on))
            onBiometricLockChanged?.invoke()
        }
    }

    /**
     * Settings > Connection > Cloudflare Access: saves the service token for
     * the open dashboard without reconnecting (iOS `saveCloudflareAccess`).
     */
    fun setCloudflareAccess(clientId: String, clientSecret: String) =
        connection.updateCloudflareAccess(clientId, clientSecret)

    /** Settings > Connection > Cloudflare Access > Clear (iOS `removeCloudflareAccess`). */
    fun clearCloudflareAccess() = connection.clearCloudflareAccess()

    /**
     * Opens a saved dashboard (iOS switch): its own sign-in connects and its
     * own saved chats show. A dashboard Sign Out left in the list has no
     * sign-in, so its address fills the sign-in screen instead and the
     * result is `false`. The caller asks for the unlock first when the
     * dashboard's sign-in is behind one.
     * @return true when the dashboard connects with its saved sign-in.
     */
    fun switchDashboard(id: String): Boolean {
        val registry = registry ?: return false
        val entry = registry.entry(id) ?: return false
        val credentials = entry.credentials()
        resetLocalSessionState()
        // Nothing active while the outgoing dashboard is closed: its sign-in
        // is not Signed Out, only left.
        registry.setActive(null)
        connection.signOut()
        if (credentials == null) {
            credentialStore.remember(app.conduit.android.data.RememberedDashboard(entry.baseUrl, entry.username))
            return false
        }
        registry.setActive(id)
        connection.resumeSaved(credentials)
        return true
    }

    /**
     * Add Dashboard (#149): deliberately touches nothing. The open dashboard
     * stays signed in, active and saved while the sign-in screen sits on top
     * of this one, so cancelling out of a new-dashboard attempt — Back, the
     * top-bar arrow, or a force-stop and relaunch — returns to it untouched.
     * Only a completed sign-in to the new dashboard replaces it (its save
     * makes the new entry active); a failed one leaves it in force, as
     * Connection.signIn already restores the saved dashboard's Access token
     * on failure.
     */
    fun addDashboard() = Unit

    fun renameDashboard(id: String, name: String) {
        registry?.rename(id, name)
    }

    /**
     * Remove Dashboard for any saved one (iOS `removeDashboard`): its sign-in
     * and saved chats go. Returns true when it was the open one, so the app
     * goes to Sign in.
     */
    fun removeSavedDashboard(id: String): Boolean {
        val registry = registry ?: return false
        if (registry.activeId() == id) {
            removeDashboard()
            return true
        }
        val entry = registry.entry(id)
        entry?.baseUrl?.takeIf { it.isNotBlank() }?.let {
            cache?.wipeDashboard(it)
            botWorkCache?.wipeDashboard(it)
            HeldSends.clearDashboard(it)
        }
        botWorkCache?.wipeDashboard(id)
        LegacyWebViewCookies.clearAll()
        registry.remove(id)
        return false
    }

    companion object {
        const val RELOAD_DEBOUNCE_MS = 500L
        const val PROFILE_SWITCH_DEBOUNCE_MS = 150L
        const val PROFILE_CACHE_FRESH_MS = 5_000L

        /**
         * Stable canonical profile order matching iOS `AppState.orderedProfiles`:
         * `"default"` first when present, then the rest sorted case-insensitively.
         * Prevents active profiles returned first by the server from jumping to index 0.
         */
        internal fun orderProfiles(
            incoming: List<String>,
            fallback: List<String> = emptyList(),
        ): List<String> {
            val cleaned = incoming.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val source = cleaned.ifEmpty {
                fallback.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty { listOf("default") }
            }
            val defaultProfile = source.firstOrNull { it.equals("default", ignoreCase = true) }
            val others = source
                .filterNot { it.equals("default", ignoreCase = true) }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
            return if (defaultProfile != null) listOf(defaultProfile) + others else others
        }
    }
}
