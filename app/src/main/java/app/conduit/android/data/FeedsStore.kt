package app.conduit.android.data

import app.conduit.android.net.BoundDestinationChangedException
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

data class FeedsState(
    /** The dashboard the rows were read from; every change goes back to it or nowhere. */
    val dashboardId: String? = null,
    val supported: Boolean = false,
    val sources: List<FeedSource> = emptyList(),
    val rows: List<FeedRow> = emptyList(),
    /** Each profile's word on the host's listener. */
    val listeners: Map<String, FeedListener> = emptyMap(),
    /** Profiles whose last read failed, with why. Their earlier rows stay. */
    val failed: Map<String, String> = emptyMap(),
    val answered: Set<String> = emptySet(),
    /** Each profile's newest unread critical report, where [FeedsStore.readCritical] was asked for it. */
    val criticals: Map<String, FeedReportRow> = emptyMap(),
) {
    /** What All unread counts: every feed's unread but a muted one's. */
    val unread: Int get() = rows.filterNot { it.feed.muted }.sumOf { it.feed.unread }
    val hasCriticalUnread: Boolean get() = rows.any { !it.feed.muted && it.feed.criticalUnread > 0 }

    /** The Inbox is a mailbox once a feed exists or a profile couldn't be read; until then, the scheduled runs. */
    val showsMailbox: Boolean
        get() = supported && (rows.isNotEmpty() || failed.isNotEmpty())

    /** Every profile has answered, and none has a feed. */
    val isEmpty: Boolean
        get() = supported && rows.isEmpty() && failed.isEmpty() && sources.isNotEmpty() && sources.all { it.profile in answered }

    /** A profile's unmuted feeds with critical reports to read. */
    fun criticalFeeds(profile: String): List<FeedRow> =
        rows.filter { it.source.profile.equals(profile, ignoreCase = true) && !it.feed.muted && it.feed.criticalUnread > 0 }

    /** The report [criticalFeeds] stand for; null once it is read or its feed muted. */
    fun critical(profile: String): FeedReportRow? =
        criticals[profile]?.takeIf { row -> !row.report.read && criticalFeeds(profile).any { it.feed.id == row.report.feedId } }

    fun row(profile: String, feedId: String?): FeedRow? =
        rows.firstOrNull { it.source.profile == profile && it.feed.id == feedId }
}

/** Reports that turned read or unread here, for every list and page showing them. */
sealed interface FeedMark {
    fun applyTo(row: FeedReportRow): FeedReportRow

    data class One(val key: String, val read: Boolean) : FeedMark {
        override fun applyTo(row: FeedReportRow) =
            if (row.key == key) row.copy(report = row.report.copy(read = read)) else row
    }

    /** Everything a profile filed up to [upTo], in one [feed] or (null) in all. */
    data class UpTo(val profile: String, val feed: String?, val upTo: Double) : FeedMark {
        override fun applyTo(row: FeedReportRow) =
            if (row.profile == profile && row.report.at <= upTo && (feed == null || feed == row.report.feedId)) {
                row.copy(report = row.report.copy(read = true))
            } else {
                row
            }
    }
}

/**
 * App-scoped list of the signed-in dashboard's Inbox feeds, over every profile in [sources]
 * (iOS `FeedsListModel` and `AppState+Feeds`). [bind] pins requests to a dashboard's sign-in and
 * answers null once another one is signed in, so nothing reads or changes the wrong host.
 */
class FeedsStore(
    private val scope: CoroutineScope,
    private val dashboardId: () -> String?,
    private val bind: suspend (dashboardId: String) -> DashboardRequest?,
    private val isSupported: () -> Boolean,
    private val sources: () -> List<FeedSource>,
    private val isForeground: () -> Boolean,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(FeedsState())
    val state: StateFlow<FeedsState> = _state.asStateFlow()

    private val _marks = MutableSharedFlow<FeedMark>(extraBufferCapacity = 64)
    val marks: SharedFlow<FeedMark> = _marks.asSharedFlow()

    private var generation = 0
    private var pollJob: Job? = null

    /** A report's latest wanted read state, and the report as the host last had it. */
    private data class PendingMark(val token: Int, val onHost: FeedReportRow, val wanted: Boolean)

    private val pendingMarks = mutableMapOf<String, PendingMark>()
    private val markTokens = AtomicInteger()
    private val markLock = Mutex()

    fun isSignedInTo(dashboard: String?): Boolean = dashboard != null && dashboard == dashboardId()

    /** The feeds' routes on [dashboard]; throws once that isn't the signed-in one. */
    suspend fun api(dashboard: String?): FeedsApi =
        FeedsApi(dashboard?.let { bind(it) } ?: throw BoundDestinationChangedException())

    /** The dashboard, its plugin, the profiles or the app's visibility changed. */
    fun sync() {
        synchronized(lock) {
            pollJob?.cancel()
            pollJob = null
            val id = dashboardId()
            if (_state.value.dashboardId != id || !isSupported()) clearLocked(id)
            if (id == null || !isSupported() || !isForeground()) return
            pollJob = scope.launch {
                while (true) {
                    refresh()
                    delay(POLL_MS)
                }
            }
        }
    }

    /** [sync], only when the profiles read here changed. */
    fun onSourcesChanged() {
        if (isSupported() && sources() != _state.value.sources) sync()
    }

    /** Signed out, or leaving for another dashboard: nothing of this one stays. */
    fun reset() = synchronized(lock) {
        pollJob?.cancel()
        pollJob = null
        clearLocked(null)
    }

    private fun clearLocked(id: String?) {
        generation++
        pendingMarks.clear()
        _state.value = FeedsState(dashboardId = id)
    }

    /** Reads every profile's feeds at once; each shows as it answers, and one that fails keeps its rows. */
    suspend fun refresh() {
        val id = dashboardId() ?: return
        if (!isSupported()) return
        val wanted = sources()
        val profiles = wanted.map { it.profile }.toSet()
        val reading = synchronized(lock) {
            if (_state.value.dashboardId != id) clearLocked(id)
            _state.value = _state.value.let { old ->
                old.copy(
                    supported = true,
                    sources = wanted,
                    rows = old.rows.filter { it.source.profile in profiles }
                        .map { row -> row.copy(source = wanted.first { it.profile == row.source.profile }) },
                    failed = old.failed.filterKeys { it in profiles },
                    answered = old.answered.intersect(profiles),
                )
            }
            ++generation
        }
        scope.launch {
            wanted.forEach { source -> launch { readSource(id, source, reading) } }
        }.join()
    }

    private suspend fun readSource(id: String, source: FeedSource, reading: Int) {
        val profile = source.profile
        try {
            val listing = api(id).list(profile)
            val feeds = listing.feeds.map { FeedRow(source, it) }
            update(reading) { state ->
                state.copy(
                    rows = state.rows.filterNot { it.source.profile == profile } + feeds,
                    listeners = if (listing.listener == null) state.listeners - profile else state.listeners + (profile to listing.listener),
                    failed = state.failed - profile,
                    answered = state.answered + profile,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            update(reading) { state ->
                // A profile whose plugin has no feeds answers 404: that's none, not a failure.
                if (e is FeedGoneException) {
                    state.copy(
                        rows = state.rows.filterNot { it.source.profile == profile },
                        failed = state.failed - profile,
                        answered = state.answered + profile,
                    )
                } else {
                    state.copy(failed = state.failed + (profile to feedErrorText(e)), answered = state.answered - profile)
                }
            }
        }
    }

    /**
     * Reads the profile's newest unread critical report into [FeedsState.criticals]: a listing only
     * counts them. False when it couldn't be read; the one known before stays.
     */
    suspend fun readCritical(profile: String): Boolean {
        val id = _state.value.dashboardId
        val source = _state.value.criticalFeeds(profile).firstOrNull()?.source?.profile ?: return true
        val newest = try {
            api(id).reports(source, FeedReportsFilter(unread = true, severity = FeedSeverity.CRITICAL), limit = 1).reports.firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        synchronized(lock) {
            val state = _state.value
            if (state.dashboardId != id) return true
            val row = newest?.let { report -> marksInFlight().fold(FeedReportRow(source, report)) { row, mark -> mark.applyTo(row) } }
            _state.value = state.copy(criticals = if (row == null) state.criticals - profile else state.criticals + (profile to row))
        }
        return true
    }

    /** Tells every list of reports, and the critical ones kept here while they are [dashboard]'s. */
    private suspend fun announce(dashboard: String?, mark: FeedMark) {
        synchronized(lock) {
            val state = _state.value
            if (state.dashboardId == dashboard) {
                _state.value = state.copy(criticals = state.criticals.mapValues { (_, row) -> mark.applyTo(row) })
            }
        }
        _marks.emit(mark)
    }

    private inline fun update(reading: Int, change: (FeedsState) -> FeedsState) = synchronized(lock) {
        if (reading == generation) _state.value = change(_state.value)
    }

    /** Marks still on their way, for a list read meanwhile that may answer without them. */
    fun marksInFlight(): List<FeedMark> = synchronized(lock) {
        pendingMarks.map { (key, mark) -> FeedMark.One(key, mark.wanted) }
    }

    /** Shows a report's new read state at once, tells the host, and puts it back if that fails. */
    suspend fun mark(dashboard: String?, row: FeedReportRow, read: Boolean): Boolean {
        val token = markTokens.incrementAndGet()
        synchronized(lock) {
            pendingMarks[row.key] = PendingMark(token, pendingMarks[row.key]?.onHost ?: row, read)
        }
        announce(dashboard, FeedMark.One(row.key, read))
        // In the store's scope: leaving the page doesn't leave the mark half done.
        return scope.async { sendMark(dashboard, row, read, token) }.await().also { scope.launch { refresh() } }
    }

    /** One at a time, so the host ends on the newest wish; a mark a newer one replaced isn't sent. */
    private suspend fun sendMark(dashboard: String?, row: FeedReportRow, read: Boolean, token: Int): Boolean = markLock.withLock {
        if (synchronized(lock) { pendingMarks[row.key]?.token } != token) return true
        val sent = try {
            api(dashboard).mark(row.profile, row.report.id, read)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        val hostHas = synchronized(lock) {
            val pending = pendingMarks[row.key] ?: return sent
            val now = if (sent) FeedMark.One(row.key, read).applyTo(pending.onHost) else pending.onHost
            if (pending.token == token) pendingMarks.remove(row.key) else pendingMarks[row.key] = pending.copy(onHost = now)
            now.report.read.takeIf { !sent && pending.token == token }
        }
        if (hostHas != null) announce(dashboard, FeedMark.One(row.key, hostHas))
        return sent
    }

    /** Marks read what the user saw: each profile's reports up to its own newest one shown. */
    suspend fun readAll(dashboard: String?, feed: String?, newestShown: Map<String, Double>): Boolean {
        // Behind any single mark still being sent, so an older "unread" can't land after this.
        val marked = markLock.withLock {
            newestShown.map { (profile, upTo) ->
                try {
                    api(dashboard).readAll(profile, feed, upTo)
                    val all = FeedMark.UpTo(profile, feed, upTo)
                    synchronized(lock) { pendingMarks.replaceAll { _, mark -> mark.copy(onHost = all.applyTo(mark.onHost)) } }
                    announce(dashboard, all)
                    // One made meanwhile is sent next, so it still stands.
                    marksInFlight().forEach { announce(dashboard, it) }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
        }
        refresh()
        return marked.all { it }
    }

    /**
     * A change to a feed or the listener, in the store's scope so leaving the page doesn't drop its
     * answer. Either way the feeds are read again: a change that failed on the way back shows if it took.
     */
    suspend fun <T> change(dashboard: String?, work: suspend FeedsApi.() -> T): Result<T> = scope.async {
        try {
            Result.success(api(dashboard).work())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }.also { refresh() }
    }.await()

    /**
     * Makes a feed once. Names aren't unique, so when the answer is lost this looks for a feed that
     * wasn't there before instead of asking again. One it can't tell is left to the user.
     */
    suspend fun create(dashboard: String?, profile: String, name: String, push: FeedPush): Result<Feed> = change(dashboard) {
        val before = list(profile).feeds.map { it.id }.toSet()
        try {
            create(profile, name, push)
        } catch (e: IOException) {
            if (e is DashboardHttpException && e.status in 400..499) throw e
            val now = try { list(profile).feeds } catch (_: IOException) { throw FeedUncertainException() }
            now.singleOrNull { it.id !in before && it.name == name } ?: throw FeedUncertainException()
        }
    }

    companion object {
        const val POLL_MS = 300_000L
    }
}
