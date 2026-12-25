package app.conduit.android.data

import app.conduit.android.proto.SessionSummary

/**
 * The Chats filters this dashboard supports, in iOS menu order
 * (`Conduit/Views/V2/V2ChatsView.swift:24-35`): All, In progress (not marked
 * done), Done and Scheduled (cron runs). Starred, Unread, Needs approval,
 * Running and Voice sit out: this task's scope, and no live status to list
 * them by.
 */
enum class SessionsFilter(private val labelEn: String) {
    All("All"),
    InProgress("In progress"),
    Done("Done"),
    Scheduled("Scheduled"),
    ;
    val label: String get() = tr(labelEn)

    /** In progress and Done: whether a chat's work is finished (iOS `isProgress`). */
    val isProgress: Boolean get() = this == InProgress || this == Done
}

/**
 * Pure list maths behind [app.conduit.android.ui.SessionsViewModel]: the
 * Pinned section in the user's order and the Recent rows under it, the Done
 * marks, and filters. Copied from iOS `PinnedChatOrder.arrange`
 * (`Conduit/Models/PinnedChatOrder.swift:104`) and `V2SessionFilter`.
 */
object SessionManagement {

    /**
     * Rows a list shows: not archived here or on the host, not deleted from this screen,
     * and not one of a bot's unlisted workstream sessions (excluding `from_call` voice jobs,
     * which [BotWorkStore.allWorkstreamSessionIds] already leaves out).
     */
    fun visible(
        rows: List<SessionSummary>,
        archivedIds: Set<String> = emptySet(),
        deletedIds: Set<String> = emptySet(),
        workstreamSessionIds: Set<String> = emptySet(),
    ): List<SessionSummary> = rows.filter { row ->
        !row.archived &&
            row.id !in archivedIds &&
            row.id !in deletedIds &&
            !isWorkstream(row, workstreamSessionIds)
    }

    /** Whether a row is one of a bot's unlisted workstreams (iOS `BotWorkStore.isWorkstream`). */
    fun isWorkstream(row: SessionSummary, workstreamSessionIds: Set<String>): Boolean {
        if (workstreamSessionIds.isEmpty()) return false
        return row.id in workstreamSessionIds || row.id.trim() in workstreamSessionIds
    }

    /** Drops any session belonging to [workstreamSessionIds] (which excludes `from_call` voice jobs). */
    fun excludingWorkstreams(
        rows: List<SessionSummary>,
        workstreamSessionIds: Set<String>,
    ): List<SessionSummary> = if (workstreamSessionIds.isEmpty()) {
        rows
    } else {
        rows.filterNot { isWorkstream(it, workstreamSessionIds) }
    }

    /**
     * Filters chats for search results, excluding unlisted workstreams and matching title,
     * preview, last-message preview, or profile name case-insensitively.
     */
    fun search(
        rows: List<SessionSummary>,
        query: String,
        workstreamSessionIds: Set<String> = emptySet(),
    ): List<SessionSummary> {
        val visibleRows = excludingWorkstreams(rows, workstreamSessionIds)
        val q = query.trim()
        if (q.isEmpty()) return visibleRows
        return visibleRows.filter { s ->
            s.title.contains(q, ignoreCase = true) ||
                s.preview?.contains(q, ignoreCase = true) == true ||
                s.lastMessagePreview?.contains(q, ignoreCase = true) == true ||
                s.profile?.contains(q, ignoreCase = true) == true
        }
    }

    /**
     * Filters an All-Profiles session catalog, dropping archived rows, bot-owned / excluded rows,
     * and unlisted workstreams (iOS `AppState+AllProfilesChats.otherProfileRowsShown`).
     */
    fun filterAllProfiles(
        rows: List<SessionSummary>,
        workstreamSessionIds: Set<String>,
        excludedSessionIds: Set<String> = emptySet(),
    ): List<SessionSummary> = rows.filter { row ->
        !row.archived &&
            row.id !in excludedSessionIds &&
            !isWorkstream(row, workstreamSessionIds)
    }

    /**
     * Filters chats eligible to appear in home-screen widgets (iOS `AppState+Widgets.swift`):
     * excludes archived rows, scheduled cron runs, and unlisted workstreams.
     */
    fun filterWidgetChoices(
        rows: List<SessionSummary>,
        workstreamSessionIds: Set<String>,
    ): List<SessionSummary> = rows.filter { row ->
        !row.archived &&
            !isCron(row) &&
            !isWorkstream(row, workstreamSessionIds)
    }

    /**
     * Picks the newest eligible chat for auto-resume (iOS `AppState+Session.swift` /
     * `AppState+Reconciliation.swift`), never selecting archived chats, cron runs, Pulse home
     * chats, bot-owned / excluded chats, or unlisted workstreams.
     */
    fun pickAutoResumeSession(
        rows: List<SessionSummary>,
        workstreamSessionIds: Set<String>,
        pulseHomeChatId: String? = null,
        pulseHomeProfile: String? = null,
        excludedSessionIds: Set<String> = emptySet(),
    ): SessionSummary? = rows
        .filter { row ->
            !row.archived &&
                !isCron(row) &&
                row.id !in excludedSessionIds &&
                !isPulseHome(row, pulseHomeChatId, pulseHomeProfile) &&
                !isWorkstream(row, workstreamSessionIds)
        }
        .maxWithOrNull(
            compareBy<SessionSummary> { it.updatedAt != null }
                .thenBy { it.updatedAt ?: Double.NEGATIVE_INFINITY },
        )

    /**
     * Whether opening a linked or notification-targeted session requires refreshing the sessions
     * catalog first (iOS `openLinkedSession` & `notificationOpenNeedsAuthoritativeRead`).
     *
     * Workstreams are intentionally unlisted from the catalog (open ones are hidden by Hermes and
     * resolved ones are filtered out), so refreshing the catalog can never find them and only
     * delays opening. Always returns `false` when [sessionId] is in [workstreamSessionIds].
     */
    fun linkedSessionNeedsCatalogRefresh(
        sessionId: String,
        knownSessionIds: Set<String>,
        workstreamSessionIds: Set<String>,
    ): Boolean {
        val id = sessionId.trim()
        if (id.isEmpty()) return false
        if (id in workstreamSessionIds) return false
        return id !in knownSessionIds
    }

    /**
     * Convenience check for navigation/open-chat callers: returns `true` when [sessionId] is a
     * known workstream session and should skip the sessions catalog refresh and resume directly.
     */
    fun shouldSkipCatalogRefreshForOpen(
        sessionId: String,
        botWorkStore: BotWorkStore?,
    ): Boolean = botWorkStore?.isWorkstreamSession(sessionId.trim()) == true

    /** Whether a row is a scheduled (cron) run: Hermes' `source` is `cron` (iOS `SessionSource.cron`). */
    fun isCron(row: SessionSummary): Boolean = row.source?.trim()?.lowercase() == "cron"

    /** Whether a chat can be filed under a category: a scheduled run can't (iOS `canFileChat`). */
    fun canFile(row: SessionSummary): Boolean = !isCron(row)

    /**
     * Whether a row is Pulse's home chat (iOS `isPulseHomeChat`,
     * PulseFeed.swift): the feed's home id on a row of the feed's own
     * profile. Pulse's chat shows as the Pulse screen, never as a chat row,
     * in the list or in search. A row with no profile named is the default
     * profile's, as the listing scopes it.
     */
    fun isPulseHome(row: SessionSummary, homeChatId: String?, homeProfile: String?): Boolean {
        val home = homeChatId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (row.id != home) return false
        return profileOf(row.profile).equals(profileOf(homeProfile), ignoreCase = true)
    }

    /** A row's own profile, defaulting as the listing scopes it (iOS `rowProfile`). */
    private fun profileOf(profile: String?): String =
        profile?.trim()?.takeIf { it.isNotEmpty() } ?: "default"

    /**
     * The filter's rows, `rows` being the chats and `cronRows` the scheduled
     * runs (iOS `V2FilterSelection.rows`, `Conduit/Views/V2/V2ChatsView.swift:242-289`):
     * All leaves the runs out but keeps a pinned one, as iOS's list does
     * (`Conduit/Views/SidebarView.swift:3090-3127`); Scheduled lists the runs
     * alone; In progress and Done look through both, woven by recency, and
     * keep the chats by their Done mark. A pinned run joins All at the top.
     * Chosen [sources] list their chats alone, and Scheduled is then one more
     * source beside them.
     */
    fun filter(
        rows: List<SessionSummary>,
        cronRows: List<SessionSummary>,
        doneIds: Set<String>,
        filter: SessionsFilter,
        sources: Set<SessionSource> = emptySet(),
    ): List<SessionSummary> {
        val chosen = rows.filter { it.chatSource in sources }
        val chats = if (sources.isEmpty()) rows else chosen
        val runs = if (sources.isEmpty()) cronRows else emptyList()
        return when (filter) {
            SessionsFilter.All -> (runs.filter { it.pinned } + chats).distinctBy { it.id }
            SessionsFilter.Scheduled -> mergedByRecency(chosen, cronRows)
            SessionsFilter.InProgress -> mergedByRecency(chats, runs).filter { it.id !in doneIds }
            SessionsFilter.Done -> mergedByRecency(chats, runs).filter { it.id in doneIds }
        }
    }

    /** [rows] without the chats of [hidden] sources. A pinned chat stays, since pinning asks for it. */
    fun withoutSources(
        rows: List<SessionSummary>,
        hidden: Set<SessionSource>,
        pinnedIds: List<String>,
    ): List<SessionSummary> =
        if (hidden.isEmpty()) rows else rows.filter { it.chatSource !in hidden || it.id in pinnedIds }

    /**
     * Two lists, each newest first, merged so each keeps its own order; a row
     * without a time goes after the other list's timed rows (iOS
     * `V2FilterSelection.mergedByRecency`, `Conduit/Views/V2/V2ChatsView.swift:283-289`).
     */
    fun mergedByRecency(first: List<SessionSummary>, second: List<SessionSummary>): List<SessionSummary> {
        val merged = ArrayList<SessionSummary>(first.size + second.size)
        var i = 0
        var j = 0
        while (i < first.size && j < second.size) {
            val firstTime = first[i].updatedAt ?: Double.NEGATIVE_INFINITY
            val secondTime = second[j].updatedAt ?: Double.NEGATIVE_INFINITY
            if (secondTime > firstTime) {
                merged += second[j]
                j += 1
            } else {
                merged += first[i]
                i += 1
            }
        }
        while (i < first.size) merged += first[i++]
        while (j < second.size) merged += second[j++]
        return merged
    }

    /**
     * The Pinned section, top first, in [order] (the user's order): a chat
     * the order doesn't name isn't pinned. iOS `PinnedChatOrder.arrange`
     * (`Conduit/Models/PinnedChatOrder.swift:104`) settles extra unranked
     * pins the same way, ahead of the ranked ones.
     */
    fun pinned(rows: List<SessionSummary>, order: List<String>): List<SessionSummary> {
        val byId = rows.associateBy { it.id }
        return order.mapNotNull { byId[it] }
    }

    /** Rows outside the Pinned section, in the list's own order. */
    fun recent(rows: List<SessionSummary>, pinnedIds: List<String>): List<SessionSummary> {
        val pinnedSet = pinnedIds.toSet()
        return rows.filter { it.id !in pinnedSet }
    }

    /**
     * The chats Bots Home offers to pick up again under a lone bot, whatever filter Chats has:
     * [pinned] in the person's order, then the newest of [rows] not marked Done. iOS lists none there.
     */
    fun homeChats(
        pinned: List<SessionSummary>,
        rows: List<SessionSummary>,
        doneIds: Set<String>,
    ): List<SessionSummary> =
        (pinned + rows.filter { it.id !in doneIds }).distinctBy { it.id }.take(HOME_CHATS)

    private const val HOME_CHATS = 3

    /**
     * Pins after a listing: a row the host reports pinned that this phone
     * doesn't list yet joins the top (it was just pinned), and the order the
     * person set is kept for every chat still pinned. [saved] pins came from
     * the saved list, so they stay only if the host still reports them.
     */
    fun reconcilingPins(rows: List<SessionSummary>, order: List<String>, saved: Set<String>): List<String> {
        val listed = rows.filter { it.pinned }.map { it.id }
        val added = listed.filter { it !in order }
        return added + order.filter { it !in saved || it in listed }
    }

    /**
     * [order] after a chat is pinned or unpinned. A pin goes on top, as iOS's
     * ordering footer says ("A chat you pin next goes on top."); an unpin
     * leaves the order, so pinning it again also puts it on top.
     */
    fun withPin(order: List<String>, id: String, pinned: Boolean): List<String> =
        if (pinned) listOf(id) + order.filterNot { it == id } else order.filterNot { it == id }

    /** [order] after a row was dragged from [from] to [to]. */
    fun moved(order: List<String>, from: Int, to: Int): List<String> {
        if (from !in order.indices || to !in order.indices || from == to) return order
        val next = order.toMutableList()
        val item = next.removeAt(from)
        next.add(to.coerceIn(0, next.size), item)
        return next
    }

    /**
     * A rename's title: trimmed, non-empty, and different from the current
     * one; null means there is nothing to save (iOS
     * `SessionRenameOperation.normalizedTitle`, `Conduit/Services/SessionRenameOperation.swift:37`).
     */
    fun normalizedTitle(title: String, currentTitle: String?): String? {
        val normalized = title.trim()
        if (normalized.isEmpty()) return null
        if (currentTitle != null && normalized == currentTitle) return null
        return normalized
    }
}
