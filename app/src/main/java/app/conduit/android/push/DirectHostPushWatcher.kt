package app.conduit.android.push

import app.conduit.android.data.Feed
import app.conduit.android.data.FeedReport
import app.conduit.android.data.FeedSeverity
import app.conduit.android.data.FeedsApi
import app.conduit.android.data.NeedsYouWorkWait
import app.conduit.android.data.tr
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.HermesCallsStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * One notification alert discovered directly from the authenticated Hermes
 * dashboard over Direct Connection (no third-party relay or FCM required).
 */
data class DirectAlert(
    val id: String,
    val type: String,
    val profile: String?,
    val sessionId: String?,
    val durableSessionId: String? = null,
    val roomId: String? = null,
    val sessionTitle: String? = null,
    val title: String? = null,
    val body: String? = null,
    val collapseId: String? = null,
    val isPrivatePulse: Boolean = false,
    val decision: JsonObject? = null,
    val call: JsonObject? = null,
    /** When the host placed the call, filed the feed report or made the Pulse card (epoch seconds); null for relay/`/waiting` alerts. */
    val sentAtSeconds: Double? = null,
    /** The bot's own name for its profile (the rings feed's `name` or roster display name); null when absent. */
    val profileName: String? = null,
    /** Whose picture the notification shows when not [profile]'s: a Pulse card shows Pulse's own bot. */
    val avatarProfile: String? = null,
    /**
     * Every id the host lists for the wait's chat (`/waiting` `session_ids`),
     * in its order. A workstream's approval names the hook's session key
     * first, which `session.resume` may not find (issue #145): a tap tries
     * the others before giving up.
     */
    val sessionIds: List<String> = emptyList(),
    /** The workstream the wait belongs to (`/waiting` `work`), when it is one's. */
    val workRef: String? = null,
    /** The raw command an approval row carries, when it carries one (preserved untrimmed for SHA-256 parity). */
    val command: String? = null,
    /** Where the chat lives (its project, job, or workstream, from `quiet-turns` / `/waiting` `place`); null when absent. */
    val place: String? = null,
    /** Custom notification headline (e.g. `conduit_notify`). */
    val headline: String? = null,
    /** Interruption level (`passive`, `active`, `time-sensitive`) for Pulse and Feed reports. */
    val level: String? = null,
    /** Number of noticed Pulse items bundled in this alert (`pulse.noticed`). */
    val pulseCount: Int? = null,
    /** Room invite metadata (`{ link, id, name, from }`) for `room.invite`. */
    val room: JsonObject? = null,
    /** Feed report metadata (`{ id, report, name, severity }`) for `feed.report`. */
    val feed: JsonObject? = null,
    /** Server-side wait/request/question identifier for targeted notification dismissal. */
    val waitId: String? = null,
    /** Sub-kind (`approval`, `clarify`, `asked`, `workstream`) for targeted notification dismissal. */
    val waitKind: String? = null,
    /** Whether this alert came from the profile's canonical Bot Chat. */
    val isBotChat: Boolean = false,
    val dashboardId: String? = null,
) {
    /** Whether this alert supports inline approval answering (honors explicit `decision.push_answers = false`). */
    val allowsPushAnswers: Boolean
        get() = type == "approval.needed" &&
            (decision?.get("push_answers") as? JsonPrimitive)?.booleanOrNull != false

    /** Whether this reply alert supports inline Reply action (non-room chat reply with a session id). */
    val canReply: Boolean
        get() = NotificationActions.offersReply(type, sessionId, roomId)

    /** Peer-hosted room approval `run_id`, carried inside [decision] when present. */
    val roomApprovalRunId: String?
        get() = (decision?.get("run_id") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /** Peer-hosted room approval `request_id`, carried inside [decision] when present. */
    val roomApprovalRequestId: String?
        get() = (decision?.get("request_id") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

/** One recent chat row from `GET /api/profiles/sessions`, trimmed to what reply polling checks. */
data class SessionActivityRow(
    val id: String,
    val title: String?,
    val activitySeconds: Double,
    val messageCount: Int,
    /** True when this row is a profile's hidden canonical Bot Chat (issue #162). */
    val isBotChat: Boolean = false,
)

/** One entry from `POST /api/plugins/conduit_push/sessions/latest-preview`. */
data class LatestPreviewRow(
    val role: String,
    val text: String?,
    val atSeconds: Double?,
)

/** One reply decision from `GET /api/plugins/conduit_push/notifications/quiet-turns`. */
data class QuietTurnDecision(
    val quiet: Boolean,
    val place: String?,
)

/** One row of the host's rings feed (`GET /calls/rings`): a call the host placed, or one settled since. */
data class RingFeedRow(
    val id: String,
    val kindWire: String?,
    val title: String?,
    val reason: String?,
    val sessionIds: List<String>,
    val name: String?,
    val heading: String?,
    val body: String?,
    val atSeconds: Double,
    val changedSeconds: Double,
    /** `ringing`, `answered`, `declined`, or `missed` (the host's ring states). */
    val state: String,
)

/** One rings-feed answer: its rows (oldest change first) and the host's `now` (epoch seconds). */
data class RingFeedPage(
    val rows: List<RingFeedRow>,
    val nowSeconds: Double?,
)

/**
 * Day-1 zero-config Direct Connection watcher with full iOS notification type parity.
 *
 * Polls across **every** profile on the signed-in Hermes host (active profile first):
 * - `GET /api/plugins/conduit_push/waiting?after=<cursor>`: approvals, clarify questions,
 *   workstream waits, open questions, and (on `conduit_push >= 0.255.2`) the authoritative
 *   finished-replies feed including Bot Chat & cron replies, enriched with `/sessions/latest-preview`.
 * - `GET /api/plugins/conduit_push/calls/rings?after=<cursor>`: incoming calls with persisted cursors.
 * - `GET /api/plugins/conduit_push/pulse/feed`: unseen push-level Pulse cards (`pulse.noticed`,
 *   `pulse.brief`, `pulse.followup`) — runs before legacy session polling so Pulse's hidden home chat
 *   ID is always known.
 * - `GET /api/profiles/sessions` (fallback on hosts `< 0.255.2` or after long offline gaps > 9m):
 *   visible chats + canonical Bot Chat (issue #162, excluding Pulse's hidden home chat), paired with
 *   `/sessions/latest-preview`, `/notifications/muted-chats`, and `/notifications/quiet-turns`.
 * - `GET /api/plugins/conduit_push/workstreams`: terminal completion/failure transitions for
 *   background workstreams (`background_task.finished` / `turn.failed`).
 * - Root-scoped host feeds: `/rooms/invites`, `/rooms/approvals`, `/links/asks`.
 * - `GET /api/plugins/conduit_push/feeds/reports` per profile: new Inbox feed reports, notified as
 *   their feed's settings say.
 */
class DirectHostPushWatcher(
    private val dashboard: DashboardRequest,
    private val activeProfile: () -> String,
    private val isSignedIn: () -> Boolean,
    private val memory: DirectPollMemory,
    private val onAlert: (DirectAlert) -> Unit,
    /**
     * The loop's base interval, read before every wait so a change of state
     * (screen, socket, battery saver, metered network) applies at the next
     * one: [directPollIntervalMs] in the app (issue #208).
     */
    private val pollIntervalMs: () -> Long = { DEFAULT_POLL_INTERVAL_MS },
    private val ringsPollIntervalMs: (() -> Long)? = null,
    /** How often Inbox feeds alone are checked while the loop waits longer than this: [directFeedsPollIntervalMs]. */
    private val feedsPollIntervalMs: (() -> Long)? = null,
    private val maxBackoffMs: Long = MAX_BACKOFF_MS,
    private val unsupportedBackoffMs: Long = UNSUPPORTED_BACKOFF_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsedClock: () -> Long = clock,
    private val callsAllowed: () -> Boolean = { true },
    private val workstreamsAllowed: () -> Boolean = { true },
    /**
     * The profile's call settings (`GET /calls`), read on cache expiry to gate
     * rings polling; null (unwired) means no gate. A null or failed answer
     * fails closed for that sweep: this cycle's rings wait for the next one.
     */
    private val callsStatus: (suspend (String) -> HermesCallsStatus?)? = null,
    /**
     * Every profile on the signed-in host (the bot roster's names), read by
     * [pollOnce] to poll waits, replies, workstreams, and `/calls/rings` across
     * every bot — not only the active profile.
     */
    private val ringProfiles: (suspend () -> List<String>)? = null,
    /** Persisted namespaced cursor read (`""` legacy replies, `"wait:"` waiting replies, `"ring:"` rings). */
    private val readReplyCursor: (String) -> Double? = { null },
    /** Persisted namespaced cursor write. */
    private val writeReplyCursor: (String, Double) -> Unit = { _, _ -> },
    /** Optional host/dashboard scope prefix so switching hosts isolates cursors and dedupe keys. */
    private val replyCursorScope: () -> String = { "" },
    /** Persisted host profile roster fallback for cold background wakes when WS is closed. */
    private val readKnownProfiles: () -> List<String> = { emptyList() },
    /** Persists discovered host profile names. */
    private val writeKnownProfiles: (List<String>) -> Unit = {},
    /** Returns the display name for [profile] (e.g. `"Atlas"`), or null if unknown. */
    private val readProfileName: (String) -> String? = { null },
    /** Returns all known canonical Bot Chat session IDs (`id` and `resolvedId`) for [profile]. */
    private val readCanonicalBotChatIds: (String) -> Set<String> = { emptySet() },
    /** Persisted Pulse hidden home chat ID for the current dashboard, or null. */
    private val readPulseHomeChatId: () -> String? = { null },
    /** Persists Pulse hidden home chat ID for the current dashboard. */
    private val writePulseHomeChatId: (String) -> Unit = {},
    /**
     * Optional transport for `/api/plugins/conduit_push/workstreams` that honors the host plugin's
     * `dashboard-profiles` capability (`?conduit_profile=` vs `?profile=`); falls back to [dashboard].
     */
    private val workstreamsDashboard: DashboardRequest? = null,
    private val dashboardIdProvider: () -> String? = { null },
    /** False once the plugin says it serves no Inbox feeds. */
    private val feedsAllowed: () -> Boolean = { true },
    /** A feed filed something new, whether or not it notifies. */
    private val onNewFeedReports: () -> Unit = {},
    /** Refreshes host plugin capabilities when unknown (e.g. cold background wake for `dashboard-profiles`). */
    private val ensureCapabilities: (suspend () -> Unit)? = null,
    /** Receives redacted summary telemetry after each full sweep for Settings > Diagnostics & logs. */
    private val onSweepStatus: ((profiles: List<String>, dispatched: Int, anySuccess: Boolean, lastError: String?) -> Unit)? = null,
) {
    private val pollMutex = Mutex()

    /** Not [pollMutex]: a slow feed read between sweeps must not hold up an incoming call's ring. */
    private val feedsMutex = Mutex()

    /** The profiles the last full sweep covered, for the feed checks between sweeps. */
    @Volatile private var sweptProfiles: List<String> = emptyList()
    private val loopLock = Any()
    private val stateLock = Any()

    @Volatile
    private var loopJob: Job? = null

    @Volatile
    private var consecutiveFailures: Int = 0

    /**
     * Cuts the loop's wait short ([wake]). Conflated: wakes that arrive while
     * a sweep runs make one more sweep, not one each. iOS `WakeableSleep`
     * (Conduit/Services/PowerPolicy.swift).
     */
    private val wakeups = Channel<Unit>(Channel.CONFLATED)

    /** Endpoint key (`path` or `path|profile`) -> epoch ms until which it is backed off after HTTP 404/405/501. */
    private val unsupportedUntilMs = ConcurrentHashMap<String, Long>()

    /** Cached `callsStatus` result per profile (lowercase key); guarded by [stateLock]. */
    private val callsStatusCache = mutableMapOf<String, CachedCallsStatus>()

    @Volatile
    private var backoffGeneration: Long = 0L

    /** Monotonic [elapsedClock] timestamp of the last completed full sweep (0L if none yet). */
    @Volatile
    var lastFullSweepElapsedMs: Long = 0L
        private set

    /** Namespaced per-profile cursors (host epoch seconds); guarded by [stateLock]. */
    private val cursors = mutableMapOf<String, Double>()

    /** Last host `now` seen from `/waiting` per profile (detects true offline gaps, not idle time); guarded by [stateLock]. */
    private val lastWaitingPollHostNow = mutableMapOf<String, Double>()

    /** Last observed `message_count` per session at the current legacy cursor (catches same-tick assistant replies); guarded by [stateLock]. */
    private val lastSeenMessageCounts = mutableMapOf<String, Int>()

    /** Last good [ringProfiles] answer and when it was read (clock millis); guarded by [stateLock]. */
    private var ringProfileCache: List<String> = emptyList()
    private var ringProfileFetchedMs: Long = 0L

    /** Cached Pulse home chat ID (hydrated from [readPulseHomeChatId]); guarded by [stateLock]. */
    private var pulseHomeChatId: String? = null

    private val knownActiveWorkstreams = mutableMapOf<String, MutableSet<String>>()
    private val workstreamsSeededProfiles = mutableSetOf<String>()

    /** Incremented by [clearReplyCursors] so an in-flight sweep from before disarm/switch never writes stale state. */
    @Volatile
    private var replyCursorGeneration: Long = 0L

    /** First transient error detail captured during the active [pollMutex]-guarded sweep. */
    private var currentSweepError: String? = null

    /**
     * Pulse-chat replies held for their card, by alert id. While there are any, the loop sweeps at
     * Pulse's own pace; one no sweep has settled by [HeldReply.dueMs] is announced as it is.
     */
    private val heldPulseReplies = ConcurrentHashMap<String, HeldReply>()

    val isRunning: Boolean
        get() = loopJob?.isActive == true

    /** Starts the periodic loop; if already running and [wakeIfRunning] is true, wakes it immediately. */
    fun start(scope: CoroutineScope, wakeIfRunning: Boolean = false) {
        synchronized(loopLock) {
            if (loopJob?.isActive == true) {
                if (wakeIfRunning) wake()
                return
            }
            loopJob = scope.launch {
                while (currentCoroutineContext().isActive) {
                    // Drain stale/burst wakeups before sweeping; wakes during pollOnce still trigger a follow-up.
                    wakeups.tryReceive()
                    if (!runGuarded(false) { pollOnce(); true }) {
                        consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(MAX_BACKOFF_SHIFT)
                    }
                    if (!currentCoroutineContext().isActive) break
                    waitUntilNextFullSweep()
                }
            }
        }
    }

    private suspend fun CoroutineScope.waitUntilNextFullSweep() {
        val fullWaitMs = nextDelayMs()
        val startElapsed = elapsedClock()
        val nextFullAt = if (fullWaitMs > Long.MAX_VALUE - startElapsed) Long.MAX_VALUE else startElapsed + fullWaitMs
        val generation = replyCursorGeneration
        val refreshing = mutableMapOf<String, Job>()
        val feeds = feedsPollIntervalMs?.let { interval ->
            launch {
                while (true) {
                    delay(safeIntervalMs(interval))
                    if (consecutiveFailures == 0) runGuarded(Unit) { pollFeedsOnly(generation) }
                }
            }
        }
        while (currentCoroutineContext().isActive && generation == replyCursorGeneration) {
            val remainingMs = (nextFullAt - elapsedClock()).coerceIn(0L, fullWaitMs)
            if (remainingMs <= 0L) break
            val ringsInterval = ringsPollIntervalMs
                ?.takeIf { consecutiveFailures == 0 && callsAllowed() && enabledCalls(clock()).isNotEmpty() }
                ?.let(::safeIntervalMs)
                ?.takeIf { it < remainingMs }
            val woken = withTimeoutOrNull(ringsInterval ?: remainingMs) { wakeups.receive() } != null
            if (ringsInterval == null || woken || !currentCoroutineContext().isActive) break
            val tickStart = elapsedClock()
            if (nextFullAt - tickStart !in 1L..fullWaitMs) break
            val nowMs = clock()
            for (entry in enabledCalls(nowMs)) {
                val key = entry.profile.lowercase()
                if (entry.fresh(nowMs)) {
                    runGuarded(Unit) { pollCachedRings(entry.profile, generation) }
                } else if (refreshing[key]?.isActive != true) {
                    // Once closer to the next tick, let it use the result instead of ringing twice.
                    val cutoff = tickStart + minOf(ringsInterval, nextFullAt - tickStart) / 2
                    refreshing[key] = launch {
                        runGuarded(Unit) {
                            if (generation == replyCursorGeneration && isSignedIn() &&
                                ringsGateAllows(entry.profile, nowMs, entry)
                            ) pollCachedRings(entry.profile, generation, cutoff)
                            if (generation != replyCursorGeneration) wake()
                        }
                    }
                }
            }
        }
        // Blocking HTTP can outlive cancellation. The loop owns these jobs so the sweep needn't join them.
        refreshing.values.forEach { it.cancel() }
        feeds?.cancel()
    }

    /**
     * Stops the periodic polling loop. A Pulse reply still held is announced now, as nothing is
     * sure to come back for it; [announceHeld] is false when notifications are being disarmed.
     */
    fun stop(announceHeld: Boolean = true) {
        synchronized(loopLock) {
            loopJob?.cancel()
            loopJob = null
        }
        if (announceHeld) announceHeldPulseReplies(replyCursorGeneration, dueByMs = Long.MAX_VALUE)
    }

    /** Ends the loop's current wait so it sweeps now and re-evaluates its cadence (iOS `WakeableSleep.wake`). */
    fun wake() {
        wakeups.trySend(Unit)
    }

    /** Triggers an immediate one-shot check (optionally scoped to a single [profileOverride]). */
    fun checkNow(scope: CoroutineScope, profileOverride: String? = null) {
        scope.launch { runGuarded(Unit) { pollOnce(profileOverride) } }
    }

    /** Triggers a lightweight `/waiting` (and fallback reply) check for [profile] (e.g. WS `MessageComplete`). */
    fun checkWaitingNow(scope: CoroutineScope, profile: String) {
        scope.launch { runGuarded(Unit) { pollWaitingOnly(profile) } }
    }

    /** Updates cached calls-enabled state for [profile] and wakes the running loop when newly enabled. */
    fun updateCallsEnabled(profile: String, enabled: Boolean) {
        val canonical = profile.trim().ifEmpty { DEFAULT_PROFILE }
        val key = canonical.lowercase()
        val wasEnabled = synchronized(stateLock) {
            val prev = callsStatusCache[key]?.enabled == true
            callsStatusCache[key] = CachedCallsStatus(canonical, enabled, clock())
            prev
        }
        val clearedBackoff = unsupportedUntilMs.remove(unsupportedKey(CALLS_STATUS_PATH, key)) != null ||
            unsupportedUntilMs.remove(unsupportedKey(RINGS_PATH, key)) != null
        if (enabled && isRunning && (!wasEnabled || clearedBackoff)) wake()
    }

    private inline fun <T> runGuarded(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        fallback
    }

    private suspend inline fun runSupported(
        path: String,
        nowMs: Long,
        profile: String? = null,
        block: () -> PollOutcome,
    ): PollOutcome? {
        if (!isSupported(path, nowMs, profile)) return null
        val generation = backoffGeneration
        val result = block()
        if (result is PollOutcome.Unsupported) {
            currentCoroutineContext().ensureActive()
            synchronized(stateLock) {
                if (generation == backoffGeneration) markUnsupported(path, nowMs, profile)
            }
        }
        return result
    }

    /** Clears backoff timers (e.g., after signing into a new dashboard, plugin update, or tapping Refresh). */
    fun resetBackoff() {
        consecutiveFailures = 0
        synchronized(stateLock) {
            backoffGeneration += 1L
            callsStatusCache.clear()
            unsupportedUntilMs.clear()
        }
    }

    /** Clears cached in-memory cursors, caches, and seeding state (e.g., on disarm, sign-out, or dashboard switch). */
    fun clearReplyCursors() {
        synchronized(stateLock) {
            replyCursorGeneration += 1L
            backoffGeneration += 1L
            cursors.clear()
            lastWaitingPollHostNow.clear()
            lastSeenMessageCounts.clear()
            ringProfileCache = emptyList()
            ringProfileFetchedMs = 0L
            callsStatusCache.clear()
            pulseHomeChatId = null
            knownActiveWorkstreams.clear()
            workstreamsSeededProfiles.clear()
            unsupportedUntilMs.clear()
            heldPulseReplies.clear()
        }
        lastFullSweepElapsedMs = 0L
    }

    private fun unsupportedKey(path: String, profile: String? = null): String =
        if (profile == null) path else "$path|${profile.trim().lowercase()}"

    private fun isSupported(path: String, nowMs: Long, profile: String? = null): Boolean =
        nowMs >= (unsupportedUntilMs[unsupportedKey(path, profile)] ?: 0L)

    private fun markUnsupported(path: String, nowMs: Long, profile: String? = null) {
        unsupportedUntilMs[unsupportedKey(path, profile)] = nowMs + unsupportedBackoffMs
    }

    private suspend fun requestEndpoint(
        path: String,
        profile: String = DEFAULT_PROFILE,
        query: List<Pair<String, String>> = emptyList(),
        body: JsonObject? = null,
        method: String = "GET",
        transport: DashboardRequest = dashboard,
    ): RequestResult = try {
        RequestResult.Ok(transport.request(method, path, profile, query, body))
    } catch (e: CancellationException) {
        throw e
    } catch (e: DashboardHttpException) {
        if (e.status in UNSUPPORTED_HTTP_STATUSES) return RequestResult.Unsupported
        if (currentSweepError == null) currentSweepError = "$profile $path: HTTP ${e.status}"
        RequestResult.TransientError
    } catch (t: Throwable) {
        if (currentSweepError == null) currentSweepError = "$profile $path: ${t.javaClass.simpleName}"
        RequestResult.TransientError
    }

    /**
     * Runs one full sweep across all host profiles (or [profileOverride] alone when specified),
     * returning the number of newly announced alerts. Safe to call from foreground loops,
     * [DirectNotificationService], and [DirectPushJobService].
     */
    suspend fun pollOnce(profileOverride: String? = null): Int = pollMutex.withLock {
        if (!isSignedIn()) return@withLock 0
        val startGeneration = replyCursorGeneration
        val primary = (profileOverride ?: activeProfile()).trim().ifEmpty { DEFAULT_PROFILE }
        val nowMs = clock()
        var dispatched = 0
        var anySuccess = false
        var anyTransientError = false
        currentSweepError = null
        try {
            runGuarded(Unit) { ensureCapabilities?.invoke() }

            val profiles = if (profileOverride != null) {
                listOf(primary)
            } else {
                profilesToPoll(primary, nowMs)
            }
            if (profileOverride == null && replyCursorGeneration == startGeneration) {
                val activeKeys = profiles.map { it.trim().lowercase() }.toSet()
                synchronized(stateLock) {
                    if (replyCursorGeneration == startGeneration) {
                        callsStatusCache.keys.retainAll(activeKeys)
                    }
                }
            }

            val waitingRepliesCovered = mutableSetOf<String>()

            suspend fun runEndpoint(path: String, block: suspend () -> PollOutcome) {
                when (val result = runSupported(path, nowMs) { block() }) {
                    is PollOutcome.Ok -> { dispatched += result.dispatched; anySuccess = true }
                    PollOutcome.TransientError -> anyTransientError = true
                    else -> Unit
                }
            }

            suspend fun runPerProfile(
                path: String,
                targets: List<String> = profiles,
                onOk: (String, PollOutcome.Ok) -> Unit = { _, _ -> },
                block: suspend (String) -> PollOutcome,
            ) {
                for (profile in targets) {
                    when (val result = runSupported(path, nowMs, profile) { block(profile) }) {
                        is PollOutcome.Ok -> { dispatched += result.dispatched; anySuccess = true; onOk(profile, result) }
                        PollOutcome.TransientError -> anyTransientError = true
                        else -> Unit
                    }
                }
            }

            // 1. Authoritative `/waiting?after=` feed (approvals, questions, workstreams, replies).
            runPerProfile(
                path = WAITING_PATH,
                onOk = { profile, ok -> if (ok.repliesFeedActive) waitingRepliesCovered += profile },
            ) { profile -> pollWaiting(profile, nowMs) }

            // 2. Incoming call rings across every host profile.
            runPerProfile(
                path = RINGS_PATH,
                targets = profiles.filter { ringsGateAllows(it, nowMs) },
            ) { profile -> pollRings(profile) }

            // 3. Root-scoped Pulse feed runs BEFORE legacy `pollReplies()` so `pulseHomeChatId`
            //    is populated and persisted before session snapshots are filtered.
            runEndpoint(PULSE_FEED_PATH) { pollPulseFeed() }
            dispatched += announceHeldPulseReplies(startGeneration)

            // 4. Legacy session-based reply polling on hosts `< 0.255.2` or after offline gaps > 9m.
            runPerProfile(
                path = PROFILE_SESSIONS_PATH,
                targets = profiles.filterNot { it in waitingRepliesCovered },
            ) { profile -> pollReplies(profile, nowMs) }

            // 5. Workstream terminal transitions (`background_task.finished` / `turn.failed`).
            if (workstreamsAllowed()) {
                runPerProfile(WORKSTREAMS_PATH) { profile -> pollWorkstreams(profile) }
            }

            // 6. Root-scoped rooms and link asks.
            runEndpoint(ROOM_INVITES_PATH) { pollSimpleFeed(ROOM_INVITES_PATH, ::parseRoomInviteAlerts) }
            runEndpoint(ROOM_APPROVALS_PATH) { pollSimpleFeed(ROOM_APPROVALS_PATH, ::parseRoomApprovalAlerts) }
            runEndpoint(LINK_ASKS_PATH) { pollSimpleFeed(LINK_ASKS_PATH, ::parseLinkAskAlerts) }

            // 7. Inbox feeds last: every profile keeps its own, and nothing else should wait on them.
            if (feedsAllowed() && replyCursorGeneration == startGeneration) {
                runPerProfile(FEED_REPORTS_PATH) { profile -> pollFeedReports(profile, nowMs) }
                if (profileOverride == null) sweptProfiles = profiles
            }

            if (replyCursorGeneration == startGeneration) {
                consecutiveFailures = when {
                    anySuccess -> 0
                    anyTransientError -> (consecutiveFailures + 1).coerceAtMost(MAX_BACKOFF_SHIFT)
                    else -> consecutiveFailures
                }
                if (profileOverride == null) {
                    if (anySuccess || !anyTransientError) lastFullSweepElapsedMs = elapsedClock()
                    val sweepError = currentSweepError ?: if (anyTransientError) "transient error" else null
                    onSweepStatus?.invoke(profiles, dispatched, anySuccess, sweepError)
                }
            }
            dispatched
        } finally {
            currentSweepError = null
        }
    }

    /** Lightweight single-profile `/waiting` sweep (falls back to sessions if replies feed inactive). */
    suspend fun pollWaitingOnly(profile: String): Int = pollMutex.withLock {
        if (!isSignedIn()) return@withLock 0
        val target = profile.trim().ifEmpty { DEFAULT_PROFILE }
        val startGeneration = replyCursorGeneration
        val nowMs = clock()
        val waiting = runSupported(WAITING_PATH, nowMs, target) { pollWaiting(target, nowMs) } as? PollOutcome.Ok
        val overdue = announceHeldPulseReplies(startGeneration)
        // The loop may be minutes from its next sweep: it has a held reply to come back for.
        if (heldPulseReplies.isNotEmpty()) wake()
        val fallback = if (waiting?.repliesFeedActive != true) {
            runSupported(PROFILE_SESSIONS_PATH, nowMs, target) { pollReplies(target, nowMs) } as? PollOutcome.Ok
        } else null
        (waiting?.dispatched ?: 0) + overdue + (fallback?.dispatched ?: 0)
    }

    private suspend fun pollCachedRings(profile: String, generation: Long, cutoff: Long = Long.MAX_VALUE) = pollMutex.withLock {
        if (elapsedClock() >= cutoff) return@withLock
        if (generation != replyCursorGeneration || !isSignedIn() || !callsAllowed()) return@withLock
        val nowMs = clock()
        val entry = synchronized(stateLock) { callsStatusCache[profile.lowercase()] }
        if (entry != null && entry.enabled && entry.fresh(nowMs)) {
            runSupported(RINGS_PATH, nowMs, entry.profile) { pollRings(entry.profile) }
        }
    }

    /** Off-screen rings-only tick for cached call-enabled profiles (no `GET /calls`). */
    internal suspend fun pollRingsOnly(): Int = pollMutex.withLock {
        if (!isSignedIn() || !callsAllowed()) return@withLock 0
        val nowMs = clock()
        enabledCalls(nowMs).filter { it.fresh(nowMs) }.sumOf { (profile) ->
            (runSupported(RINGS_PATH, nowMs, profile) { pollRings(profile) } as? PollOutcome.Ok)?.dispatched ?: 0
        }
    }

    /** The feeds of every profile that has had a report; one without any waits for the full sweep. */
    private suspend fun pollFeedsOnly(generation: Long) {
        for (profile in sweptProfiles) {
            if (generation != replyCursorGeneration || !isSignedIn() || !feedsAllowed()) return
            if ((loadCursor(feedCursorKey(profile)) ?: 0.0) <= 0.0) continue
            val nowMs = clock()
            runSupported(FEED_REPORTS_PATH, nowMs, profile) { pollFeedReports(profile, nowMs) }
        }
    }

    internal suspend fun pollWaiting(profile: String, nowMs: Long = clock()): PollOutcome {
        val startGeneration = replyCursorGeneration
        val cursorKey = cursorKeyFor(profile)
        val origin = dashboardIdProvider()
        val waitCursorKey = "$WAIT_CURSOR_PREFIX$cursorKey"
        val savedCursor = loadCursor(waitCursorKey)
        val query = listOf("after" to (savedCursor?.toString() ?: "0"))
        val response = when (val res = requestEndpoint(WAITING_PATH, profile, query)) {
            is RequestResult.Ok -> res.body
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(0)

        val profileName = readProfileName(profile)
        val rawReplies = response["replies"] as? JsonArray
        val hostNow = (response["now"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }

        // Parse `waiting` + `questions` once. If a `waiting` row has `kind == "reply"` and no
        // top-level `replies` array exists, dispatch it cleanly instead of dropping it.
        val coreAlerts = parseWaitingCoreAlerts(response, profile, profileName)
        var count = dispatchGuarded(coreAlerts, startGeneration)
        if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(count)

        if (rawReplies != null && hostNow != null) {
            val parsedReplies = parseWaitingReplyRows(rawReplies, profile, profileName)
            if (savedCursor == null) {
                val seed = parsedReplies.maxOfOrNull { it.atSeconds } ?: hostNow
                synchronized(stateLock) {
                    if (replyCursorGeneration == startGeneration) {
                        lastWaitingPollHostNow[cursorKey] = hostNow
                    }
                }
                saveCursor(waitCursorKey, seed, startGeneration)
                return PollOutcome.Ok(count, repliesFeedActive = true)
            }

            // Measure actual offline gap using last successful `/waiting` poll's host clock
            // (not `savedCursor`, which stays still during quiet idle periods).
            val prevHostNow = synchronized(stateLock) {
                val prev = lastWaitingPollHostNow[cursorKey] ?: savedCursor
                if (replyCursorGeneration == startGeneration) {
                    lastWaitingPollHostNow[cursorKey] = hostNow
                }
                prev
            }
            val gapSeconds = hostNow - prevHostNow
            val feedCovered = gapSeconds <= QUIET_TURNS_SAFE_GAP_SECONDS

            val freshReplies = parsedReplies
                .filter { it.atSeconds > savedCursor }
                .sortedWith(compareBy<WaitingReplyRow> { it.atSeconds }.thenBy { it.alert.id })

            if (freshReplies.isNotEmpty()) {
                val needPreviewIds = freshReplies
                    .filter { it.alert.body.isNullOrBlank() && !it.alert.sessionId.isNullOrBlank() }
                    .mapNotNull { it.alert.sessionId }
                    .distinct()
                val previews = if (needPreviewIds.isNotEmpty()) {
                    fetchLatestPreviewsBestEffort(profile, needPreviewIds, nowMs)
                } else {
                    emptyMap()
                }
                if (replyCursorGeneration != startGeneration) {
                    return PollOutcome.Ok(count, repliesFeedActive = feedCovered)
                }

                // A Pulse turn is in this feed and on a Pulse card too: read the cards first, and
                // let the card be its one alert.
                val knownHome = pulseHome()
                val pulse = if (knownHome == null || freshReplies.any { it.alert.sessionId == knownHome }) {
                    runSupported(PULSE_FEED_PATH, nowMs) { pollPulseFeed() } as? PollOutcome.Ok
                } else {
                    null
                }
                count += pulse?.dispatched ?: 0
                val pulseHome = pulseHome()

                var safeCursor: Double? = null
                var pendingTimestamp: Double? = null
                var heldFrom: Double? = null
                var failed = false
                for (entry in freshReplies) {
                    if (replyCursorGeneration != startGeneration) {
                        return PollOutcome.Ok(count, repliesFeedActive = feedCovered)
                    }
                    val ts = entry.atSeconds
                    if (pendingTimestamp != null && ts > pendingTimestamp) {
                        safeCursor = pendingTimestamp
                    }
                    pendingTimestamp = ts

                    if (hasSeenScoped(entry.alert.id)) continue
                    val preview = entry.alert.sessionId?.let { previews[it] }
                    val matchingPreview = preview?.takeIf { row ->
                        row.role == "assistant" &&
                            (row.atSeconds == null || abs(row.atSeconds - ts) <= PREVIEW_MATCH_TOLERANCE_SECONDS)
                    }
                    val enrichedBody = entry.alert.body ?: matchingPreview?.text
                    if (isSilentBody(enrichedBody)) {
                        heldPulseReplies.remove(entry.alert.id)
                        continue
                    }

                    val enrichedAlert = entry.alert.copy(body = enrichedBody, dashboardId = origin)
                    if (pulseHome != null && entry.alert.sessionId == pulseHome) {
                        // A card answers for the last Pulse-chat reply before it. Pulse can stamp
                        // it a moment before the reply is noted.
                        val sinceReply = ts - PULSE_CARD_EARLY_SECONDS
                        val onCard = pulse?.toldCardTimes.orEmpty().any { made ->
                            made >= sinceReply && made - ts <= PULSE_CARD_WAIT_SECONDS && freshReplies.none {
                                it.alert.sessionId == pulseHome && it.atSeconds > ts &&
                                    it.atSeconds <= made + PULSE_CARD_EARLY_SECONDS
                            }
                        }
                        // A report also rewrites older cards, which are not notified again:
                        // only the reply tells the phone that news.
                        val rewrote = pulse?.rewrittenCardTimes.orEmpty().any { (made, updated) ->
                            made < sinceReply && updated >= sinceReply && updated - ts <= PULSE_CARD_WAIT_SECONDS
                        }
                        if (onCard && !rewrote) {
                            claimScoped(entry.alert.id)
                            continue
                        }
                        // Pulse makes the card on its next tick. Wait for it only while the loop
                        // runs: the host lists a reply for ten minutes, so a later job could miss it.
                        if (!rewrote && isRunning && hostNow - ts < PULSE_CARD_WAIT_SECONDS) {
                            heldFrom = heldFrom ?: ts
                            val dueMs = elapsedClock() + (PULSE_CARD_WAIT_SECONDS * 1000).toLong()
                            heldPulseReplies.putIfAbsent(enrichedAlert.id, HeldReply(enrichedAlert, dueMs))
                            continue
                        }
                    }
                    try {
                        onAlert(enrichedAlert)
                        count += 1
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        failed = true
                        break
                    }
                    claimScoped(enrichedAlert.id)
                    enrichedAlert.sessionId?.let { sid ->
                        claimScoped(sessionReplyAlertId(profile, sid, ts))
                        matchingPreview?.atSeconds?.let { previewAt ->
                            claimScoped(sessionReplyAlertId(profile, sid, previewAt))
                        }
                    }
                }
                if (!failed && pendingTimestamp != null) {
                    safeCursor = pendingTimestamp
                }
                // Stop short of a held reply, so the next sweep reads it again.
                heldFrom?.let { held ->
                    if ((safeCursor ?: 0.0) >= held) safeCursor = freshReplies.lastOrNull { it.atSeconds < held }?.atSeconds
                }
                if (safeCursor != null) {
                    saveCursor(waitCursorKey, safeCursor, startGeneration)
                    saveCursor(cursorKey, safeCursor, startGeneration)
                }
            }
            return PollOutcome.Ok(count, repliesFeedActive = feedCovered)
        }

        // Legacy/fixture `/waiting` with `replies` but no `now`: parse once and dispatch with dedupe.
        if (rawReplies != null) {
            count += dispatchGuarded(parseWaitingReplyAlerts(rawReplies, profile, profileName), startGeneration)
        }
        return PollOutcome.Ok(count, repliesFeedActive = false)
    }

    /**
     * The profiles this sweep polls: the active one first, then the host roster's
     * others ([ringProfiles], read at most once per [RINGS_PROFILES_REFRESH_MS],
     * falling back to persisted [readKnownProfiles] when WS is closed).
     */
    private suspend fun profilesToPoll(active: String, nowMs: Long): List<String> {
        val provider = ringProfiles
        val cached = synchronized(stateLock) {
            if (ringProfileCache.isNotEmpty() && nowMs - ringProfileFetchedMs < RINGS_PROFILES_REFRESH_MS) {
                ringProfileCache
            } else {
                null
            }
        }
        val roster = if (cached != null) {
            cached
        } else if (provider != null) {
            val fresh = try {
                provider().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
            if (fresh.isNotEmpty()) {
                synchronized(stateLock) {
                    ringProfileCache = fresh
                    ringProfileFetchedMs = nowMs
                }
                writeKnownProfiles(fresh)
                fresh
            } else {
                synchronized(stateLock) { ringProfileCache }
            }
        } else {
            emptyList()
        }
        val persisted = if (roster.isEmpty()) readKnownProfiles() else emptyList()
        return (listOf(active) + roster + persisted)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    internal suspend fun ringsGateAllows(profile: String, nowMs: Long = clock()): Boolean =
        ringsGateAllows(profile, nowMs, expected = null)

    private suspend fun ringsGateAllows(profile: String, nowMs: Long, expected: CachedCallsStatus?): Boolean {
        if (!callsAllowed() || !isSupported(RINGS_PATH, nowMs, profile)) return false
        val provider = callsStatus ?: return true
        val canonical = profile.trim().ifEmpty { DEFAULT_PROFILE }
        val key = canonical.lowercase()
        val origin = dashboardIdProvider()
        val (generation, previous) = synchronized(stateLock) {
            val entry = callsStatusCache[key]
            if (expected != null && entry !== expected) return false
            if (entry != null && entry.fresh(nowMs)) return entry.enabled
            backoffGeneration to entry
        }
        if (!isSupported(CALLS_STATUS_PATH, nowMs, canonical)) return false
        var unsupported = false
        val enabled = try {
            provider(canonical)?.settings?.enabled
        } catch (e: CancellationException) {
            throw e
        } catch (e: DashboardHttpException) {
            unsupported = e.status in UNSUPPORTED_HTTP_STATUSES
            if (!unsupported && expected == null && currentSweepError == null) {
                currentSweepError = "$canonical $CALLS_STATUS_PATH: HTTP ${e.status}"
            }
            null
        } catch (t: Throwable) {
            if (expected == null && currentSweepError == null) {
                currentSweepError = "$canonical $CALLS_STATUS_PATH: ${t.javaClass.simpleName}"
            }
            null
        }
        // Resets invalidate every request. A settings change replaces only that profile's entry.
        currentCoroutineContext().ensureActive()
        if (origin != dashboardIdProvider()) return false
        synchronized(stateLock) {
            if (backoffGeneration != generation) return false
            if (callsStatusCache[key] !== previous) return expected == null && enabled == true
            if (unsupported) markUnsupported(CALLS_STATUS_PATH, nowMs, canonical)
            if (enabled == null) callsStatusCache.remove(key)
            else callsStatusCache[key] = CachedCallsStatus(canonical, enabled, nowMs)
        }
        return enabled == true
    }

    private fun enabledCalls(nowMs: Long): List<CachedCallsStatus> = synchronized(stateLock) {
        callsStatusCache.values.filter { it.enabled && isSupported(RINGS_PATH, nowMs, it.profile) }
    }

    internal suspend fun pollRings(profile: String): PollOutcome {
        val startGeneration = replyCursorGeneration
        val origin = dashboardIdProvider()
        val ringCursorKey = "$RING_CURSOR_PREFIX${cursorKeyFor(profile)}"
        val savedCursor = loadCursor(ringCursorKey)
        val query = savedCursor?.let { cursor -> listOf("after" to cursor.toString()) } ?: emptyList()
        val result = requestEndpoint(RINGS_PATH, profile, query)
        if (replyCursorGeneration != startGeneration || origin != dashboardIdProvider()) return PollOutcome.Ok(0)
        val response = when (result) {
            is RequestResult.Ok -> result.body
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }

        val page = parseRingRows(response)
        var dispatched = 0
        var handledChanged: Double? = null
        for (row in page.rows) {
            if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(dispatched)
            if (row.state == "ringing") {
                val alert = ringAlert(row, profile, fallbackProfileName = readProfileName(profile))
                try {
                    if (!hasSeenScoped(alert.id)) {
                        onAlert(alert.copy(dashboardId = origin))
                        dispatched += 1
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    break
                }
                claimScoped(alert.id)
            } else {
                // Global call-id claim shared with PushNotifier so a settled call won't ring over another transport.
                memory.claim(callRingClaimKey(row.id))
            }
            handledChanged = maxOf(handledChanged ?: row.changedSeconds, row.changedSeconds)
        }
        if (handledChanged != null) {
            saveCursor(ringCursorKey, handledChanged, startGeneration)
        }
        return PollOutcome.Ok(dispatched)
    }

    suspend fun pollRingsOnce(profile: String): Int = pollMutex.withLock {
        val target = profile.trim().ifEmpty { DEFAULT_PROFILE }
        (runSupported(RINGS_PATH, clock(), target) { pollRings(target) } as? PollOutcome.Ok)?.dispatched ?: 0
    }

    internal suspend fun pollReplies(profile: String, nowMs: Long = clock()): PollOutcome {
        val startGeneration = replyCursorGeneration
        val query = buildList {
            if (profile == DEFAULT_PROFILE) add("profile" to profile)
            addAll(SESSION_REPLIES_QUERY)
            add("limit" to SESSION_REPLIES_LIMIT.toString())
            add("offset" to "0")
        }
        val response = when (val res = requestEndpoint(PROFILE_SESSIONS_PATH, profile, query)) {
            is RequestResult.Ok -> res.body
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(0)
        if (response["sessions"] !is JsonArray) return PollOutcome.Ok(0)

        val canonicalBotChatIds = readCanonicalBotChatIds(profile)
        val effectivePulseHome = pulseHome()
        val rows = parseSessionSnapshots(
            response = response,
            profile = profile,
            canonicalBotChatIds = canonicalBotChatIds,
            pulseHomeChatId = effectivePulseHome,
        )
        val cursorKey = cursorKeyFor(profile)
        val currentCursor = loadCursor(cursorKey)
        if (currentCursor == null) {
            val seed = rows.maxOfOrNull { it.activitySeconds } ?: 0.0
            synchronized(stateLock) {
                if (replyCursorGeneration == startGeneration) {
                    rows.forEach { lastSeenMessageCounts["$cursorKey:${it.id}"] = it.messageCount }
                }
            }
            saveCursor(cursorKey, seed, startGeneration)
            return PollOutcome.Ok(0)
        }

        val candidates = rows
            .filter { row ->
                row.activitySeconds > currentCursor || (
                    row.activitySeconds == currentCursor &&
                        row.messageCount > synchronized(stateLock) {
                            lastSeenMessageCounts["$cursorKey:${row.id}"] ?: Int.MAX_VALUE
                        }
                    )
            }
            .sortedWith(compareBy<SessionActivityRow> { it.activitySeconds }.thenBy { it.id })
        if (candidates.isEmpty()) return PollOutcome.Ok(0)

        if (!isSupported(LATEST_PREVIEW_PATH, nowMs, profile)) return PollOutcome.Ok(0)
        val previewBody = buildJsonObject {
            put("ids", buildJsonArray { candidates.forEach { add(JsonPrimitive(it.id)) } })
        }
        val previewResponse = when (val res = requestEndpoint(LATEST_PREVIEW_PATH, profile, body = previewBody, method = "POST")) {
            is RequestResult.Ok -> res.body
            RequestResult.Unsupported -> {
                markUnsupported(LATEST_PREVIEW_PATH, nowMs, profile)
                return PollOutcome.Ok(0)
            }
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(0)
        if (previewResponse["sessions"] !is JsonObject) return PollOutcome.TransientError

        val previews = parseLatestPreviews(previewResponse)
        val hasAssistantCandidate = candidates.any { session ->
            val sameTick = session.activitySeconds == currentCursor
            isNewAssistantReply(previews[session.id], currentCursor, allowEqualTimestamp = sameTick)
        }
        val mutedSessionIds = if (hasAssistantCandidate && isSupported(MUTED_CHATS_PATH, nowMs, profile)) {
            fetchMutedSessionIds(profile, nowMs)
        } else {
            emptySet()
        }

        val profileName = readProfileName(profile)
        var dispatched = 0
        var safeCursor: Double? = null
        var pendingTimestamp: Double? = null
        var failed = false

        for (session in candidates) {
            if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(dispatched)
            val ts = session.activitySeconds
            if (pendingTimestamp != null && ts > pendingTimestamp) {
                safeCursor = pendingTimestamp
            }
            pendingTimestamp = ts

            // HTTP 200 `/sessions/latest-preview` legitimately omits sessions with no visible
            // user/assistant messages (e.g., tool-only/system-only or deleted chats); record
            // its message_count and continue so it never head-of-line blocks newer replies.
            synchronized(stateLock) {
                if (replyCursorGeneration == startGeneration) {
                    lastSeenMessageCounts["$cursorKey:${session.id}"] = session.messageCount
                }
            }
            val preview = previews[session.id] ?: continue

            val sameTick = ts == currentCursor
            if (!isNewAssistantReply(preview, currentCursor, allowEqualTimestamp = sameTick)) continue
            if (isSilentBody(preview.text)) continue
            if (session.id in mutedSessionIds) continue

            val alertId = sessionReplyAlertId(profile, session.id, preview.atSeconds ?: session.activitySeconds)
            if (hasSeenScoped(alertId)) continue

            val decision = if (isSupported(QUIET_TURNS_PATH, nowMs, profile)) {
                fetchQuietTurn(profile, session.id, nowMs)
            } else {
                null
            }
            if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(dispatched)
            if (decision?.quiet == true) continue

            val alert = sessionReplyAlert(
                session = session,
                preview = preview,
                profile = profile,
                place = decision?.place,
                profileName = profileName,
            )
            try {
                onAlert(alert)
                dispatched += 1
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                failed = true
                break
            }
            claimScoped(alert.id)
        }

        if (!failed && pendingTimestamp != null) {
            safeCursor = pendingTimestamp
        }
        if (safeCursor != null) {
            saveCursor(cursorKey, safeCursor, startGeneration)
        }
        return PollOutcome.Ok(dispatched)
    }

    internal suspend fun pollPulseFeed(): PollOutcome {
        val startGeneration = replyCursorGeneration
        // `looks` is what makes the host say when it last rewrote a card (`updated_at`).
        val response = when (val res = requestEndpoint(PULSE_FEED_PATH, query = listOf("looks" to "1"))) {
            is RequestResult.Ok -> res.body
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(0)

        response.str("home_chat_id")?.let { homeId ->
            synchronized(stateLock) { pulseHomeChatId = homeId }
            writePulseHomeChatId(homeId)
        }

        val alerts = parsePulseAlerts(response)
        val unseenAlerts = alerts.filter { !hasSeenScoped(it.id) }
        val noticedCount = unseenAlerts.count { it.type == "pulse.noticed" }
        val adjustedAlerts = unseenAlerts.map { alert ->
            if (alert.type == "pulse.noticed" && noticedCount > 1 && alert.pulseCount == null) {
                alert.copy(pulseCount = noticedCount)
            } else {
                alert
            }
        }
        val dispatched = dispatchGuarded(adjustedAlerts, startGeneration)
        // Remembers which telling of a card went out: a follow-up retells an open card under
        // the same id, which is not notified again.
        adjustedAlerts.filter { hasSeenScoped(it.id) }.forEach { alert ->
            alert.sentAtSeconds?.let { claimScoped(pulseToldKey(alert.id, it)) }
        }
        val rewritten = (response["cards"] as? JsonArray).orEmpty().mapNotNull { element ->
            val card = element as? JsonObject ?: return@mapNotNull null
            val made = (card["created_at"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val updated = (card["updated_at"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            made to updated
        }
        return PollOutcome.Ok(dispatched, toldCardTimes = toldPulseCardTimes(response), rewrittenCardTimes = rewritten)
    }

    /** When each push-level Pulse card the phone was told about, or the user has seen, was made. */
    private fun toldPulseCardTimes(response: JsonObject): List<Double> =
        (response["cards"] as? JsonArray).orEmpty().mapNotNull { element ->
            val card = element as? JsonObject ?: return@mapNotNull null
            val level = (card["level"] as? JsonPrimitive)?.contentOrNull
            if (level != null && level != "push") return@mapNotNull null
            val id = (card["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val made = (card["created_at"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val seen = card["seen_at"].let { it != null && it !is JsonNull }
            made.takeIf { seen || hasSeenScoped(pulseToldKey("pulse:$id", made)) }
        }

    private fun pulseToldKey(alertId: String, made: Double): String = "told:$alertId:$made"

    /** Pulse's hidden home chat, as the feed last named it (persisted across restarts). */
    private fun pulseHome(): String? = synchronized(stateLock) {
        pulseHomeChatId ?: readPulseHomeChatId()?.also { pulseHomeChatId = it }
    }

    private suspend fun pollSimpleFeed(
        path: String,
        parse: (JsonObject) -> List<DirectAlert>,
    ): PollOutcome {
        val startGeneration = replyCursorGeneration
        val response = when (val res = requestEndpoint(path)) {
            is RequestResult.Ok -> res.body
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        return PollOutcome.Ok(dispatchGuarded(parse(response), startGeneration))
    }

    /**
     * New Inbox feed reports in [profile]. Most sweeps cost one row: the feeds' settings, which
     * decide what notifies, are read only when something new was filed. If they can't be, nothing
     * notifies yet and the next sweep asks again. The first look only notes where the reports end.
     */
    internal suspend fun pollFeedReports(profile: String, nowMs: Long): PollOutcome = feedsMutex.withLock {
        readFeedReports(profile, nowMs)
    }

    private suspend fun readFeedReports(profile: String, nowMs: Long): PollOutcome {
        val startGeneration = replyCursorGeneration
        val origin = dashboardIdProvider()
        val cursorKey = feedCursorKey(profile)
        val cursor = loadCursor(cursorKey)

        val newest = when (val res = requestEndpoint(FEED_REPORTS_PATH, profile, listOf("limit" to "1"))) {
            // An answer without the list says nothing about where the reports end.
            is RequestResult.Ok -> if (res.body["reports"] !is JsonArray) return PollOutcome.Ok(0)
            else feedReports(res.body).firstOrNull()?.at ?: 0.0
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        if (cursor == null) saveCursor(cursorKey, newest, startGeneration)
        if (cursor == null || newest <= cursor) return PollOutcome.Ok(0)

        val unread = listOf("limit" to "$FEED_REPORTS_LIMIT", "unread" to "true", "unmuted" to "true")
        val page = requestEndpoint(FEED_REPORTS_PATH, profile, unread) as? RequestResult.Ok
        val feeds = requestEndpoint(FeedsApi.PATH, profile) as? RequestResult.Ok
        if (page == null || feeds == null) return PollOutcome.TransientError
        var reports = feedReports(page.body)
        // The cursor stops at what this page covered: the critical one below may see past reports it didn't.
        val covered = maxOf(newest, reports.maxOfOrNull { it.at } ?: newest)
        // More came than one page holds: a critical one must not be lost behind them.
        if (reports.size >= FEED_REPORTS_LIMIT && reports.last().at > cursor) {
            val critical = requestEndpoint(FEED_REPORTS_PATH, profile, unread + ("severity" to FeedSeverity.CRITICAL.wire)) as? RequestResult.Ok
                ?: return PollOutcome.TransientError
            reports = (reports + feedReports(critical.body)).distinctBy { it.id }
        }
        if (origin != dashboardIdProvider()) return PollOutcome.Ok(0)
        onNewFeedReports()

        val profileName = readProfileName(profile)
        val alerts = feedReportAlerts(reports, feedRows(feeds.body, "feeds").mapNotNull(Feed::parse), cursor, nowMs)
            .map { it.copy(profile = profile, profileName = profileName, dashboardId = origin) }
        val dispatched = dispatchGuarded(alerts, startGeneration)
        // One that failed to post stays ahead of the cursor for the next sweep.
        if (alerts.all { hasSeenScoped(it.id) }) saveCursor(cursorKey, covered, startGeneration)
        return PollOutcome.Ok(dispatched)
    }

    internal suspend fun pollWorkstreams(profile: String): PollOutcome {
        val startGeneration = replyCursorGeneration
        val response = when (val res = requestEndpoint(WORKSTREAMS_PATH, profile, transport = workstreamsDashboard ?: dashboard)) {
            is RequestResult.Ok -> res.body
            RequestResult.Unsupported -> return PollOutcome.Unsupported
            RequestResult.TransientError -> return PollOutcome.TransientError
        }
        if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(0)

        val rows = (response["work"] as? JsonArray) ?: (response["workstreams"] as? JsonArray) ?: return PollOutcome.Ok(0)
        val profileName = readProfileName(profile)
        val toDispatch = mutableListOf<DirectAlert>()

        synchronized(stateLock) {
            if (replyCursorGeneration != startGeneration) return PollOutcome.Ok(0)
            val activeSet = knownActiveWorkstreams.getOrPut(profile) { mutableSetOf() }
            val seeded = profile in workstreamsSeededProfiles

            for (element in rows) {
                val row = element as? JsonObject ?: continue
                val ref = row.str("ref") ?: continue
                val status = row.str("status")?.lowercase() ?: continue
                if (status in ACTIVE_WORKSTREAM_STATUSES) {
                    activeSet += ref
                    continue
                }
                val wasActive = activeSet.remove(ref)
                if (!seeded || !wasActive) continue
                val isFailed = status in FAILED_WORKSTREAM_STATUSES
                val isDone = status in DONE_WORKSTREAM_STATUSES
                if (!isDone && !isFailed) continue

                val updatedAt = (row["updated_at"] as? JsonPrimitive)?.doubleOrNull
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.let { Math.round(it * 1000.0) }
                    ?: 0L
                val alertId = "workstream:$profile:$ref:$status:$updatedAt"
                if (hasSeenScoped(alertId)) continue

                val title = row.str("title")
                val summary = row.str("result") ?: row.str("error") ?: row.str("summary") ?: row.str("outcome")
                val sessions = allSessionIds(row).ifEmpty { listOfNotNull(firstSessionId(row)) }
                toDispatch += DirectAlert(
                    id = alertId,
                    type = if (isFailed) "turn.failed" else "background_task.finished",
                    profile = profile,
                    profileName = profileName,
                    sessionId = sessions.firstOrNull(),
                    durableSessionId = sessions.firstOrNull(),
                    sessionIds = sessions,
                    workRef = ref,
                    sessionTitle = title,
                    title = title,
                    body = summary,
                    place = ref,
                    collapseId = "direct-workstream-$profile-$ref",
                )
            }
            workstreamsSeededProfiles += profile
        }

        var count = 0
        try {
            count = dispatchGuarded(toDispatch, startGeneration)
        } finally {
            if (count < toDispatch.size) synchronized(stateLock) {
                if (replyCursorGeneration == startGeneration) {
                    val activeSet = knownActiveWorkstreams.getOrPut(profile) { mutableSetOf() }
                    toDispatch.filterNot { hasSeenScoped(it.id) }.mapNotNullTo(activeSet) { it.workRef }
                }
            }
        }
        return PollOutcome.Ok(count)
    }

    private fun dispatchGuarded(alerts: Iterable<DirectAlert>, startGeneration: Long): Int {
        var count = 0
        for (alert in alerts) {
            if (replyCursorGeneration != startGeneration) return count
            if (hasSeenScoped(alert.id)) continue
            try {
                onAlert(alert)
                count += 1
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                break
            }
            claimScoped(alert.id)
        }
        return count
    }

    /** A held reply no sweep has settled by [dueByMs]: announced rather than lost. */
    private fun announceHeldPulseReplies(startGeneration: Long, dueByMs: Long = elapsedClock()): Int {
        val due = heldPulseReplies.values.filter { it.dueMs <= dueByMs }.map { it.alert }
        val count = dispatchGuarded(due, startGeneration)
        heldPulseReplies.keys.removeAll { hasSeenScoped(it) }
        return count
    }

    private fun feedCursorKey(profile: String): String = "feeds:${cursorKeyFor(profile)}"

    private fun cursorKeyFor(profile: String): String {
        val scope = replyCursorScope().trim()
        return if (scope.isEmpty()) profile.lowercase() else "$scope|${profile.lowercase()}"
    }

    private fun scopedMemoryKey(key: String): String {
        val scope = replyCursorScope().trim()
        return if (scope.isEmpty()) key else "$scope|$key"
    }

    private fun claimScoped(key: String): Boolean = memory.claim(scopedMemoryKey(key))

    private fun hasSeenScoped(key: String): Boolean = memory.hasSeen(scopedMemoryKey(key))

    private fun loadCursor(cursorKey: String): Double? = synchronized(stateLock) {
        cursors[cursorKey] ?: readReplyCursor(cursorKey)
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.also { cursors[cursorKey] = it }
    }

    private fun saveCursor(cursorKey: String, value: Double, expectedGeneration: Long) {
        if (!value.isFinite() || value < 0.0) return
        val next = synchronized(stateLock) {
            if (replyCursorGeneration != expectedGeneration) return
            val previous = cursors[cursorKey]
            val advanced = if (previous == null) value else maxOf(previous, value)
            cursors[cursorKey] = advanced
            advanced
        }
        writeReplyCursor(cursorKey, next)
    }

    private suspend fun fetchLatestPreviewsBestEffort(profile: String, ids: List<String>, nowMs: Long = clock()): Map<String, LatestPreviewRow> {
        if (!isSupported(LATEST_PREVIEW_PATH, nowMs, profile)) return emptyMap()
        val previewBody = buildJsonObject {
            put("ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
        }
        return when (val res = requestEndpoint(LATEST_PREVIEW_PATH, profile, body = previewBody, method = "POST")) {
            is RequestResult.Ok -> parseLatestPreviews(res.body)
            RequestResult.Unsupported -> {
                markUnsupported(LATEST_PREVIEW_PATH, nowMs, profile)
                emptyMap()
            }
            RequestResult.TransientError -> emptyMap()
        }
    }

    private suspend fun fetchMutedSessionIds(profile: String, nowMs: Long): Set<String> =
        when (val res = requestEndpoint(MUTED_CHATS_PATH, profile)) {
            is RequestResult.Ok -> parseMutedSessionIds(res.body)
            RequestResult.Unsupported -> {
                markUnsupported(MUTED_CHATS_PATH, nowMs, profile)
                emptySet()
            }
            RequestResult.TransientError -> emptySet()
        }

    private suspend fun fetchQuietTurn(profile: String, sessionId: String, nowMs: Long): QuietTurnDecision? =
        when (val res = requestEndpoint(QUIET_TURNS_PATH, profile, listOf("session_id" to sessionId))) {
            is RequestResult.Ok -> parseQuietTurn(res.body)
            RequestResult.Unsupported -> {
                markUnsupported(QUIET_TURNS_PATH, nowMs, profile)
                null
            }
            RequestResult.TransientError -> null
        }

    private fun safeIntervalMs(provider: () -> Long): Long =
        runGuarded(DEFAULT_POLL_INTERVAL_MS) { provider().takeIf { it > 0L } ?: DEFAULT_POLL_INTERVAL_MS }

    internal fun nextDelayMs(): Long {
        val shift = consecutiveFailures.coerceIn(0, MAX_BACKOFF_SHIFT)
        val base = safeIntervalMs(pollIntervalMs)
        val cap = maxOf(maxBackoffMs, base)
        val delayMs = when {
            shift == 0 -> base
            base > cap ushr shift -> cap
            else -> base shl shift
        }
        return if (heldPulseReplies.isNotEmpty()) minOf(delayMs, PULSE_RECHECK_MS) else delayMs
    }

    private data class HeldReply(val alert: DirectAlert, val dueMs: Long)

    private data class CachedCallsStatus(val profile: String, val enabled: Boolean, val fetchedMs: Long) {
        fun fresh(nowMs: Long) = nowMs - fetchedMs in 0L until CALLS_STATUS_CACHE_MS
    }

    private sealed interface RequestResult {
        data class Ok(val body: JsonObject) : RequestResult
        data object Unsupported : RequestResult
        data object TransientError : RequestResult
    }

    internal sealed interface PollOutcome {
        data class Ok(
            val dispatched: Int,
            val repliesFeedActive: Boolean = false,
            /** Pulse feed only: see [toldPulseCardTimes], and each card's made and rewritten times. */
            val toldCardTimes: List<Double> = emptyList(),
            val rewrittenCardTimes: List<Pair<Double, Double>> = emptyList(),
        ) : PollOutcome
        data object Unsupported : PollOutcome
        data object TransientError : PollOutcome
    }

    internal data class WaitingReplyRow(
        val alert: DirectAlert,
        val atSeconds: Double,
    )

    companion object {
        const val WAITING_PATH = "/api/plugins/conduit_push/waiting"
        const val CALLS_STATUS_PATH = "/api/plugins/conduit_push/calls"
        const val RINGS_PATH = "/api/plugins/conduit_push/calls/rings"
        const val PULSE_FEED_PATH = "/api/plugins/conduit_push/pulse/feed"
        const val PROFILE_SESSIONS_PATH = "/api/profiles/sessions"
        const val LATEST_PREVIEW_PATH = "/api/plugins/conduit_push/sessions/latest-preview"
        const val QUIET_TURNS_PATH = "/api/plugins/conduit_push/notifications/quiet-turns"
        const val MUTED_CHATS_PATH = "/api/plugins/conduit_push/notifications/muted-chats"
        const val ROOM_INVITES_PATH = "/api/plugins/conduit_push/rooms/invites"
        const val ROOM_APPROVALS_PATH = "/api/plugins/conduit_push/rooms/approvals"
        const val FEED_REPORTS_PATH = "${FeedsApi.PATH}/reports"

        /** New reports looked at in one sweep; older ones wait unread in the Inbox. */
        private const val FEED_REPORTS_LIMIT = 20
        private const val FEED_REPORT_MAX_AGE_SECONDS = 24 * 60 * 60
        const val LINK_ASKS_PATH = "/api/plugins/conduit_push/links/asks"
        const val WORKSTREAMS_PATH = "/api/plugins/conduit_push/workstreams"
        const val DEFAULT_PROFILE = "default"
        const val DEFAULT_POLL_INTERVAL_MS = 20_000L
        /** Off screen with the chat socket up: the socket carries waits, the sweep is a backstop (issue #208). */
        const val BACKGROUND_CONNECTED_POLL_INTERVAL_MS = 5L * 60L * 1000L
        /** Inbox feeds alone, between those sweeps. */
        const val FEEDS_POLL_INTERVAL_MS = 60_000L
        /** Fast rings-only cadence when off screen on Battery Saver or metered network (< 45 s unanswered timeout). */
        const val BACKGROUND_RINGS_STRETCHED_INTERVAL_MS = 30_000L
        /** How long one [ringProfiles] roster read serves sweeps before the next read. */
        const val RINGS_PROFILES_REFRESH_MS = 5L * 60L * 1000L
        /** How long one [callsStatus] read per profile serves sweeps before the next read. */
        const val CALLS_STATUS_CACHE_MS = 5L * 60L * 1000L
        const val MAX_BACKOFF_MS = 5L * 60L * 1000L
        const val UNSUPPORTED_BACKOFF_MS = 30L * 60L * 1000L
        /** Below host `quiet_turns.MAX_AGE_S` (600s); wider offline gaps trigger session catch-up. */
        internal const val QUIET_TURNS_SAFE_GAP_SECONDS = 540.0
        /** How long a Pulse-chat reply waits for the card Pulse makes of it (its tick is 30 s). */
        internal const val PULSE_CARD_WAIT_SECONDS = 90.0
        private const val PULSE_RECHECK_MS = 30_000L
        private const val PULSE_CARD_EARLY_SECONDS = 5.0
        internal const val WAIT_CURSOR_PREFIX = "wait:"
        internal const val RING_CURSOR_PREFIX = "ring:"
        private const val PREVIEW_MATCH_TOLERANCE_SECONDS = 5.0
        private const val SESSION_REPLIES_LIMIT = 50
        private val EXCLUDED_REPLY_SOURCES = setOf("cron", "kanban", "oneshot", "tool")
        private val SESSION_REPLIES_QUERY = listOf(
            "min_messages" to "1",
            "archived" to "exclude",
            "order" to "recent",
            "include_hidden" to "true",
            "exclude_sources" to "cron,kanban,oneshot,tool",
        )
        private const val MAX_BACKOFF_SHIFT = 4
        private val UNSUPPORTED_HTTP_STATUSES = setOf(404, 405, 501)
        private val RING_KINDS = setOf("done", "failed", "stopped", "approval", "question")
        private val RING_STATES = setOf("ringing", "answered", "declined", "missed")
        private val ACTIVE_WORKSTREAM_STATUSES = setOf("starting", "working", "running", "active", "waiting", "queued", "in_progress")
        private val DONE_WORKSTREAM_STATUSES = setOf("done", "completed", "finished")
        private val FAILED_WORKSTREAM_STATUSES = setOf("failed", "error")
        private val CALL_ID_PATTERN = Regex("^[A-Za-z0-9_-]{8,64}$")

        fun callRingClaimKey(callId: String): String = "callring:$callId"

        /** What Direct Connection and the relay both remember a notified feed report by. */
        fun feedReportClaimKey(reportId: String): String = "feedpush:$reportId"

        fun parseRingRows(response: JsonObject): RingFeedPage {
            val nowSeconds = (response["now"] as? JsonPrimitive)?.doubleOrNull
            val rows = mutableListOf<RingFeedRow>()
            val rings = response["rings"] as? JsonArray ?: return RingFeedPage(emptyList(), nowSeconds)
            rings.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val id = row.str("id") ?: return@forEach
                if (!CALL_ID_PATTERN.matches(id)) return@forEach
                val kind = row.str("kind")
                if (kind != null && kind !in RING_KINDS) return@forEach
                val state = row.str("state") ?: return@forEach
                if (state !in RING_STATES) return@forEach
                val at = (row["at"] as? JsonPrimitive)?.doubleOrNull ?: return@forEach
                if (!at.isFinite() || at < 0.0) return@forEach
                val changed = ((row["changed"] as? JsonPrimitive)?.doubleOrNull ?: at)
                    .takeIf { it.isFinite() && it >= at } ?: at
                val sessions = (row["session_ids"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                    .filter { it.isNotEmpty() }
                rows += RingFeedRow(
                    id = id,
                    kindWire = kind,
                    title = row.str("title"),
                    reason = row.str("reason"),
                    sessionIds = sessions.take(4),
                    name = row.str("name"),
                    heading = row.str("heading"),
                    body = row.str("body"),
                    atSeconds = at,
                    changedSeconds = changed,
                    state = state,
                )
            }
            rows.sortWith(compareBy<RingFeedRow> { it.changedSeconds }.thenBy { it.atSeconds })
            return RingFeedPage(rows, nowSeconds)
        }

        fun ringAlert(row: RingFeedRow, profile: String, fallbackProfileName: String? = null): DirectAlert {
            val call = buildJsonObject {
                put("id", row.id)
                row.kindWire?.let { put("kind", it) }
                row.title?.let { put("title", it) }
                put("session_ids", buildJsonArray { row.sessionIds.forEach { add(JsonPrimitive(it)) } })
                row.reason?.let { put("reason", it) }
            }
            val firstSession = row.sessionIds.firstOrNull()
            return DirectAlert(
                id = "ring:$profile:${row.id}",
                type = "call.requested",
                profile = profile,
                sessionId = firstSession,
                durableSessionId = firstSession,
                sessionTitle = row.title,
                title = row.heading?.takeIf { it.isNotEmpty() },
                body = row.body?.takeIf { it.isNotEmpty() } ?: row.reason,
                collapseId = "direct-ring-$profile-${row.id}",
                call = call,
                sentAtSeconds = row.atSeconds,
                profileName = row.name?.takeIf { it.isNotEmpty() } ?: fallbackProfileName,
                sessionIds = row.sessionIds,
            )
        }

        /**
         * Parses pending approvals, questions, calls, and replies from
         * `GET /api/plugins/conduit_push/waiting`. Pure function for JVM tests.
         */
        fun parseWaitingAlerts(
            response: JsonObject,
            profile: String,
            profileName: String? = null,
        ): List<DirectAlert> {
            val alerts = parseWaitingCoreAlerts(response, profile, profileName).toMutableList()
            (response["replies"] as? JsonArray)?.let { rawReplies ->
                alerts += parseWaitingReplyAlerts(rawReplies, profile, profileName)
            }
            return alerts
        }

        private fun parseWaitingCoreAlerts(
            response: JsonObject,
            profile: String,
            profileName: String? = null,
        ): List<DirectAlert> {
            val alerts = mutableListOf<DirectAlert>()

            val waiting = response["waiting"] as? JsonArray
            waiting?.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val id = row.scalarText("id") ?: return@forEach
                val callObj = row["call"] as? JsonObject
                val kind = row.str("kind")
                val type = when {
                    callObj != null || kind == "call" -> "call.requested"
                    kind == "approval" -> "approval.needed"
                    kind == "question" || kind == "workstream" -> "input.needed"
                    kind == "reply" || kind == "response" || kind == "response.ready" -> "response.ready"
                    else -> return@forEach
                }
                val sessionId = firstSessionId(row)
                val durableId = row.str("stored_session_id") ?: row.str("session_key")
                val title = row.str("title")
                val body = row.str("summary") ?: row.str("body") ?: row.str("text") ?: if (kind == "workstream") {
                    NeedsYouWorkWait.labelFor(NeedsYouWorkWait.fromWire(row.str("reason")))
                } else {
                    null
                }
                val workAtMs = if (kind == "workstream") {
                    (row["at"] as? JsonPrimitive)?.doubleOrNull
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?.let { Math.round(it * 1000.0) }
                } else {
                    null
                }
                val alertId = if (workAtMs != null) "wait:$profile:$id:$workAtMs" else "wait:$profile:$id"
                val decision = row["decision"] as? JsonObject
                // Preserve raw untrimmed command so SHA-256 matches host `/waiting/approval`.
                val command = row.rawNonBlank("command") ?: decision?.rawNonBlank("command")
                val roomId = row.str("room")
                val waitKind = when (kind) {
                    "approval" -> NotificationTracker.WAIT_KIND_APPROVAL
                    "question" -> NotificationTracker.WAIT_KIND_CLARIFY
                    "workstream" -> NotificationTracker.WAIT_KIND_WORKSTREAM
                    else -> null
                }
                val waitId = when (waitKind) {
                    NotificationTracker.WAIT_KIND_APPROVAL, NotificationTracker.WAIT_KIND_CLARIFY ->
                        decision?.str("request_id") ?: row.str("request_id")
                    NotificationTracker.WAIT_KIND_WORKSTREAM -> id
                    else -> null
                }
                alerts += DirectAlert(
                    id = alertId,
                    type = type,
                    profile = row.str("profile") ?: profile,
                    profileName = row.str("profile_name") ?: profileName,
                    sessionId = sessionId,
                    durableSessionId = durableId,
                    roomId = roomId,
                    sessionTitle = row.str("session_title") ?: row.str("chat_title") ?: title,
                    title = title,
                    body = body,
                    collapseId = "direct-wait-$profile-$id",
                    decision = decision,
                    call = callObj,
                    sessionIds = allSessionIds(row),
                    workRef = row.str("work"),
                    command = command,
                    place = row.str("place"),
                    waitId = waitId,
                    waitKind = waitKind,
                )
            }

            val questions = response["questions"] as? JsonArray
            questions?.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val id = row.scalarText("id") ?: return@forEach
                val status = row.str("status")
                if (status != null && status != "open") return@forEach
                val sessionId = firstSessionId(row)
                val chatTitle = row.str("chat_title") ?: row.str("session_title")
                alerts += DirectAlert(
                    id = "asked:$profile:$id",
                    type = "input.needed",
                    profile = row.str("profile") ?: profile,
                    profileName = row.str("profile_name") ?: profileName,
                    sessionId = sessionId,
                    durableSessionId = row.str("stored_session_id") ?: row.str("session_key"),
                    sessionTitle = chatTitle,
                    title = chatTitle,
                    body = row.str("text") ?: row.str("summary"),
                    collapseId = "direct-asked-$profile-$id",
                    sessionIds = allSessionIds(row),
                    waitId = id,
                    waitKind = NotificationTracker.WAIT_KIND_ASKED,
                )
            }

            return alerts
        }

        private fun parseWaitingReplyAlerts(
            replies: JsonArray,
            profile: String,
            profileName: String?,
        ): List<DirectAlert> = replies.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            parseWaitingReplyAlert(row, profile, profileName)
        }

        internal fun parseWaitingReplyRows(
            replies: JsonArray,
            profile: String,
            profileName: String?,
        ): List<WaitingReplyRow> = replies.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val at = (row["at"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }
                ?: return@mapNotNull null
            val alert = parseWaitingReplyAlert(row, profile, profileName) ?: return@mapNotNull null
            WaitingReplyRow(alert = alert, atSeconds = at)
        }

        private fun parseWaitingReplyAlert(
            row: JsonObject,
            profile: String,
            profileName: String?,
        ): DirectAlert? {
            val id = row.scalarText("id") ?: row.scalarText("message_id") ?: return null
            val sessionId = firstSessionId(row) ?: row.str("chat_id")
            val rawChatTitle = row.str("session_title") ?: row.str("chat_title")
            // A canonical Bot Chat row titled "Bot Chat" shows the bot's own name (iOS parity).
            val isBotChat = rawChatTitle.equals(BotMode.CANONICAL_CHAT_TITLE, ignoreCase = true)
            val chatTitle = rawChatTitle?.takeUnless { isBotChat }
            val roomId = row.str("room")
            return DirectAlert(
                id = "reply:$profile:$id",
                type = "response.ready",
                profile = row.str("profile") ?: profile,
                profileName = row.str("profile_name") ?: profileName,
                sessionId = sessionId,
                durableSessionId = row.str("stored_session_id") ?: row.str("session_key"),
                roomId = roomId,
                sessionTitle = chatTitle,
                title = row.str("headline") ?: row.str("title") ?: chatTitle,
                headline = row.str("headline"),
                body = row.str("body") ?: row.str("summary") ?: row.str("text"),
                collapseId = if (roomId != null) "room-$roomId" else "direct-reply-$profile-${sessionId ?: id}",
                sessionIds = allSessionIds(row),
                workRef = row.str("work"),
                place = row.str("place"),
                isBotChat = isBotChat,
            )
        }

        /**
         * Parses unseen, active push-level Pulse cards from
         * `GET /api/plugins/conduit_push/pulse/feed`. Pure function for JVM tests.
         */
        fun parsePulseAlerts(response: JsonObject): List<DirectAlert> {
            val cards = response["cards"] as? JsonArray ?: return emptyList()
            val pulseProfile = response.str("profile")
            val alerts = mutableListOf<DirectAlert>()
            cards.forEach { element ->
                val card = element as? JsonObject ?: return@forEach
                if (!card.isNullOrAbsent("done_at") || !card.isNullOrAbsent("dismissed_at")) return@forEach
                if (!card.isNullOrAbsent("seen_at")) return@forEach
                val level = card.str("level")
                if (level != null && level != "push") return@forEach
                val id = card.scalarText("id") ?: return@forEach
                val isPrivate = (card["private"] as? JsonPrimitive)?.booleanOrNull == true
                val rawKind = card.str("kind")?.lowercase() ?: "noticed"
                val pulseType = when (rawKind) {
                    "brief", "morning_brief" -> "pulse.brief"
                    "followup", "follow_up" -> "pulse.followup"
                    "noticed", "moment", "report", "card" -> "pulse.noticed"
                    else -> "pulse.$rawKind"
                }
                val title = card.str("title") ?: card.str("subject") ?: tr("Pulse")
                val body = card.str("news") ?: card.str("quote") ?: card.str("why")
                val pushLevel = card.str("interruption_level") ?: card.str("push_level")
                alerts += DirectAlert(
                    id = "pulse:$id",
                    type = pulseType,
                    profile = card.str("profile"),
                    avatarProfile = pulseProfile,
                    sentAtSeconds = (card["created_at"] as? JsonPrimitive)?.doubleOrNull,
                    sessionId = card.str("chat_id") ?: card.str("session_id"),
                    durableSessionId = card.str("stored_session_id") ?: card.str("chat_id"),
                    sessionTitle = card.str("chat_title"),
                    title = title,
                    body = body,
                    collapseId = "direct-pulse-$id",
                    isPrivatePulse = isPrivate,
                    level = pushLevel,
                )
            }
            return alerts
        }

        /** Parses pending Linked Room invites from `GET /api/plugins/conduit_push/rooms/invites`. */
        fun parseRoomInviteAlerts(response: JsonObject): List<DirectAlert> {
            val invites = response["invites"] as? JsonArray ?: return emptyList()
            val alerts = mutableListOf<DirectAlert>()
            invites.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val status = row.str("status")?.lowercase()
                if (status != null && status != "waiting" && status != "pending") return@forEach
                val link = row.str("link") ?: return@forEach
                val roomId = row.str("room_id") ?: row.str("id") ?: return@forEach
                val name = row.str("name") ?: return@forEach
                val sender = row.str("from")
                val roomObj = buildJsonObject {
                    put("link", link)
                    put("id", roomId)
                    put("name", name)
                    sender?.let { put("from", it) }
                }
                alerts += DirectAlert(
                    id = "roominvite:$link:$roomId",
                    type = "room.invite",
                    profile = null,
                    sessionId = null,
                    roomId = roomId,
                    title = name,
                    body = tr("Choose which of your agents join, or decline."),
                    collapseId = "direct-room-invite-$link-$roomId",
                    room = roomObj,
                )
            }
            return alerts
        }

        /** Parses pending peer-hosted room approvals from `GET /api/plugins/conduit_push/rooms/approvals`. */
        fun parseRoomApprovalAlerts(response: JsonObject): List<DirectAlert> {
            val approvals = response["approvals"] as? JsonArray ?: return emptyList()
            val alerts = mutableListOf<DirectAlert>()
            approvals.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val runId = row.str("run_id") ?: return@forEach
                val requestId = row.str("request_id") ?: return@forEach
                val roomId = row.str("room_id")
                val roomName = row.str("room") ?: row.str("room_name")
                val agent = row["agent"] as? JsonObject
                val profile = agent?.str("profile") ?: row.str("profile")
                val profileName = agent?.str("display_name") ?: row.str("profile_name")
                val description = row.str("description")
                val command = row.rawNonBlank("command")
                val commandSha = row.str("command_sha") ?: command?.let { NotificationActions.commandSHA(it) }
                val decision = buildJsonObject {
                    put("kind", "approval")
                    put("session_key", row.str("session_key") ?: runId)
                    put("run_id", runId)
                    put("request_id", requestId)
                    description?.let { put("description", it) }
                    put("push_answers", true)
                    if (command != null) {
                        put("command", command)
                        commandSha?.let { put("command_sha", it) }
                    }
                }
                alerts += DirectAlert(
                    id = "roomapproval:$runId:$requestId",
                    type = "approval.needed",
                    profile = profile,
                    profileName = profileName,
                    sessionId = null,
                    roomId = roomId,
                    sessionTitle = roomName,
                    title = roomName,
                    body = description,
                    command = command,
                    decision = decision,
                    collapseId = "direct-room-approval-$runId-$requestId",
                    waitId = requestId,
                    waitKind = NotificationTracker.WAIT_KIND_APPROVAL,
                )
            }
            return alerts
        }

        private fun feedRows(response: JsonObject, key: String): List<JsonObject> =
            (response[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

        private fun feedReports(response: JsonObject): List<FeedReport> =
            feedRows(response, "reports").mapNotNull(FeedReport::parse)

        /**
         * What reports filed after [sinceSeconds] notify, oldest first, as each feed's settings say
         * ([Feed.pushLevel]). A read or day-old one is left to the Inbox.
         */
        internal fun feedReportAlerts(
            reports: List<FeedReport>,
            feeds: List<Feed>,
            sinceSeconds: Double,
            nowMs: Long,
        ): List<DirectAlert> = reports.sortedBy { it.at }.mapNotNull { report ->
            if (report.read || report.at <= sinceSeconds || report.at < nowMs / 1000.0 - FEED_REPORT_MAX_AGE_SECONDS) return@mapNotNull null
            val feed = feeds.firstOrNull { it.id == report.feedId } ?: return@mapNotNull null
            DirectAlert(
                id = "feedreport:${feed.id}:${report.id}",
                type = "feed.report",
                profile = null,
                sessionId = null,
                title = feed.name,
                body = report.title,
                collapseId = "direct-feed-${feed.id}-${report.id}",
                level = feed.pushLevel(report.severity) ?: return@mapNotNull null,
                sentAtSeconds = report.at,
                feed = buildJsonObject {
                    put("id", feed.id)
                    put("report", report.id)
                    put("name", feed.name)
                    put("severity", report.severity.wire)
                },
            )
        }

        /** Parses held Linked Room asks from `GET /api/plugins/conduit_push/links/asks`. */
        fun parseLinkAskAlerts(response: JsonObject): List<DirectAlert> {
            val asks = response["asks"] as? JsonArray ?: return emptyList()
            val alerts = mutableListOf<DirectAlert>()
            asks.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val status = row.str("status")?.lowercase() ?: return@forEach
                if (status != "held") return@forEach
                val id = row.scalarText("id") ?: return@forEach
                val sender = row.str("name")
                val asked = row.str("asked")
                val title = if (sender != null) "$sender's Hermes asks" else tr("Hermes has a change for you")
                alerts += DirectAlert(
                    id = "linkask:$id",
                    type = "phone.changes",
                    profile = row.str("profile"),
                    sessionId = null,
                    title = title,
                    body = asked,
                    collapseId = "direct-link-ask-$id",
                )
            }
            return alerts
        }

        /**
         * Parses `GET /api/profiles/sessions` into recent chat snapshots belonging to [profile].
         *
         * Admits visible chats AND the profile's hidden canonical Bot Chat (issue #162:
         * `title == "Bot Chat"`, `root_title == "Bot Chat"`, or in [canonicalBotChatIds]),
         * while strictly keeping Pulse's hidden home chat and all other hidden chats excluded.
         * Pure function for JVM tests.
         */
        fun parseSessionSnapshots(
            response: JsonObject,
            profile: String,
            canonicalBotChatIds: Set<String> = emptySet(),
            pulseHomeChatId: String? = null,
        ): List<SessionActivityRow> {
            val sessions = response["sessions"] as? JsonArray ?: return emptyList()
            val expectedProfile = profile.trim()
            val knownBotIds = canonicalBotChatIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val knownPulseId = pulseHomeChatId?.trim()?.takeIf { it.isNotEmpty() }
            val rows = mutableListOf<SessionActivityRow>()
            sessions.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val id = row.str("id") ?: return@forEach
                val owner = row.str("profile") ?: return@forEach
                if (!owner.equals(expectedProfile, ignoreCase = true)) return@forEach
                if (row.isTruthyFlag("archived")) return@forEach
                val title = row.str("title")
                val rootTitle = row.str("root_title")
                val isHidden = row.isTruthyFlag("hidden")
                val isPulseHome = (knownPulseId != null && id == knownPulseId) ||
                    (isHidden && (rootTitle.equals("Pulse", ignoreCase = true) || title.equals("Pulse", ignoreCase = true)))
                if (isPulseHome) return@forEach
                val isCanonicalBotChat = isCanonicalBotChatRow(
                    id = id,
                    title = title,
                    rootTitle = rootTitle,
                    canonicalBotChatIds = knownBotIds,
                )
                if (isHidden && !isCanonicalBotChat) return@forEach
                val source = row.str("source")?.lowercase()
                if (source != null && source in EXCLUDED_REPLY_SOURCES) return@forEach
                val messageCount = (row["message_count"] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: 0
                if (messageCount < 1) return@forEach
                val activity = (row["last_active"] as? JsonPrimitive)?.doubleOrNull
                    ?: (row["started_at"] as? JsonPrimitive)?.doubleOrNull
                    ?: return@forEach
                if (!activity.isFinite() || activity < 0.0) return@forEach
                rows += SessionActivityRow(
                    id = id,
                    title = title,
                    activitySeconds = activity,
                    messageCount = messageCount,
                    isBotChat = isCanonicalBotChat,
                )
            }
            return rows
        }

        internal fun isCanonicalBotChatRow(
            id: String,
            title: String?,
            rootTitle: String?,
            canonicalBotChatIds: Set<String>,
        ): Boolean {
            if (id in canonicalBotChatIds) return true
            return title?.trim().equals(BotMode.CANONICAL_CHAT_TITLE, ignoreCase = true) ||
                rootTitle?.trim().equals(BotMode.CANONICAL_CHAT_TITLE, ignoreCase = true)
        }

        /**
         * Parses `POST /api/plugins/conduit_push/sessions/latest-preview`:
         * per session id, its newest visible message (`role`, `text`, `at`).
         */
        fun parseLatestPreviews(response: JsonObject): Map<String, LatestPreviewRow> {
            val sessions = response["sessions"] as? JsonObject ?: return emptyMap()
            val found = mutableMapOf<String, LatestPreviewRow>()
            sessions.forEach { (id, element) ->
                val row = element as? JsonObject ?: return@forEach
                val role = row.str("role")?.lowercase() ?: return@forEach
                val at = (row["at"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }
                found[id] = LatestPreviewRow(
                    role = role,
                    text = row.str("text"),
                    atSeconds = at,
                )
            }
            return found
        }

        /** Parses `GET /api/plugins/conduit_push/notifications/quiet-turns`. */
        fun parseQuietTurn(response: JsonObject): QuietTurnDecision? {
            val turn = response["turn"] as? JsonObject ?: return null
            val quiet = (turn["quiet"] as? JsonPrimitive)?.booleanOrNull ?: return null
            return QuietTurnDecision(quiet = quiet, place = turn.str("place"))
        }

        /** Parses `GET /api/plugins/conduit_push/notifications/muted-chats` into muted session IDs. */
        fun parseMutedSessionIds(response: JsonObject): Set<String> {
            val chats = response["chats"] as? JsonArray ?: return emptySet()
            val ids = mutableSetOf<String>()
            chats.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                (row["session_ids"] as? JsonArray)?.forEach { item ->
                    (item as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let(ids::add)
                }
                row.str("session_id")?.let(ids::add)
            }
            return ids
        }

        internal fun isNewAssistantReply(
            preview: LatestPreviewRow?,
            cursorSeconds: Double,
            allowEqualTimestamp: Boolean = false,
        ): Boolean {
            if (preview == null || preview.role != "assistant") return false
            val at = preview.atSeconds ?: return true
            return if (allowEqualTimestamp) at >= cursorSeconds else at > cursorSeconds
        }

        internal fun isSilentBody(text: String?): Boolean =
            text?.trim().equals("[SILENT]", ignoreCase = true)

        internal fun sessionReplyAlertId(profile: String, sessionId: String, stampSeconds: Double): String {
            val stampMs = Math.round(stampSeconds * 1000.0)
            return "sessionreply:$profile:$sessionId:$stampMs"
        }

        internal fun sessionReplyAlert(
            session: SessionActivityRow,
            preview: LatestPreviewRow,
            profile: String,
            place: String?,
            profileName: String? = null,
        ): DirectAlert {
            val stampSeconds = preview.atSeconds ?: session.activitySeconds
            // For canonical Bot Chats (issue #162), omit "Bot Chat" as sessionTitle so
            // NotificationCopy titles the notification with the bot's own name (or `place`).
            val displaySessionTitle = if (session.isBotChat) null else session.title
            return DirectAlert(
                id = sessionReplyAlertId(profile, session.id, stampSeconds),
                type = "response.ready",
                profile = profile,
                profileName = profileName,
                sessionId = session.id,
                durableSessionId = session.id,
                sessionTitle = displaySessionTitle,
                title = displaySessionTitle,
                body = preview.text,
                collapseId = "direct-reply-$profile-${session.id}",
                place = place,
                isBotChat = session.isBotChat,
            )
        }

        private fun firstSessionId(row: JsonObject): String? =
            allSessionIds(row).firstOrNull() ?: row.str("stored_session_id") ?: row.str("session_id")

        private fun allSessionIds(row: JsonObject): List<String> =
            (row["session_ids"] as? JsonArray).orEmpty()
                .mapNotNull {
                    (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.trim()?.takeIf { id -> id.isNotEmpty() }
                }
                .distinct()
                .take(TapChat.MAX_CANDIDATES)

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        private fun JsonObject.rawNonBlank(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun JsonObject.scalarText(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        private fun JsonObject.isTruthyFlag(key: String): Boolean {
            val prim = this[key] as? JsonPrimitive ?: return false
            prim.booleanOrNull?.let { return it }
            prim.intOrNull?.let { return it != 0 }
            return false
        }

        private fun JsonObject.isNullOrAbsent(key: String): Boolean {
            val value = this[key] ?: return true
            return value is JsonNull
        }
    }
}
