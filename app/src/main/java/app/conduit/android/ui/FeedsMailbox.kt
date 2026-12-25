package app.conduit.android.ui

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AllInbox
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavType
import androidx.navigation.navArgument
import app.conduit.android.data.FeedLists
import app.conduit.android.data.FeedLook
import app.conduit.android.data.FeedOrder
import app.conduit.android.data.FeedOrders
import app.conduit.android.data.FeedRow
import app.conduit.android.data.FeedSeverity
import app.conduit.android.data.FeedsState
import app.conduit.android.data.FeedsStore
import app.conduit.android.data.HermesInboxStore
import app.conduit.android.data.feedErrorText
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitCountBadge
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSourceCircle
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.LocalShellBottomChrome
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** The Inbox feed pages' nav routes. Each names the dashboard it was opened on, so no other answers it. */
internal object FeedRoutes {
    const val DASHBOARD = "dashboard"
    const val PROFILE = "profile"
    const val FEED = "feed"
    const val REPORT_ID = "report"
    private const val SCOPE = "$DASHBOARD={$DASHBOARD}&$PROFILE={$PROFILE}&$FEED={$FEED}"

    const val SCHEDULED = "inbox/scheduled"
    const val REPORTS = "inbox/reports?$SCOPE"
    const val REPORT = "inbox/report?$SCOPE&$REPORT_ID={$REPORT_ID}"
    const val NEW = "inbox/feed/new?$SCOPE"
    const val SETTINGS = "inbox/feed/settings?$SCOPE"

    val arguments = listOf(DASHBOARD, PROFILE, FEED, REPORT_ID).map {
        navArgument(it) { type = NavType.StringType; defaultValue = "" }
    }

    private fun scope(dashboard: String?, profile: String, feed: String) =
        "$DASHBOARD=${Uri.encode(dashboard.orEmpty())}&$PROFILE=${Uri.encode(profile)}&$FEED=${Uri.encode(feed)}"

    /** [row] null opens All unread. */
    fun reports(dashboard: String?, row: FeedRow?) =
        "inbox/reports?${scope(dashboard, row?.source?.profile.orEmpty(), row?.feed?.id.orEmpty())}"

    fun report(dashboard: String?, profile: String, feed: String, report: String) =
        "inbox/report?${scope(dashboard, profile, feed)}&$REPORT_ID=${Uri.encode(report)}"

    fun newFeed(dashboard: String?) = "inbox/feed/new?${scope(dashboard, "", "")}"

    fun settings(dashboard: String?, profile: String, feed: String) = "inbox/feed/settings?${scope(dashboard, profile, feed)}"
}

/** The Inbox: a mailbox once feeds exist, else the scheduled jobs' runs as before (iOS `V2InboxFeedsGate`). */
@Composable
fun InboxHome(
    scheduled: HermesInboxStore,
    feeds: FeedsStore,
    connected: Boolean,
    onOpenChat: (storedId: String, profile: String?) -> Unit,
    onNavigate: (route: String) -> Unit,
    onBack: () -> Unit,
    showBackButton: Boolean = true,
) {
    val state by feeds.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.dashboardId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                feeds.refresh()
                delay(VISIBLE_POLL_MS)
            }
        }
    }
    val inbox by scheduled.state.collectAsStateWithLifecycle()
    val newFeed = { onNavigate(FeedRoutes.newFeed(state.dashboardId)) }
    // A Hermes that takes feeds but has none keeps this list as it was, plus the way to make one.
    if (!state.showsMailbox && !(state.isEmpty && inbox.unsupported)) {
        InboxScreen(scheduled, connected, onOpenChat, onBack, showBackButton, onNewFeed = newFeed.takeIf { state.isEmpty })
        return
    }
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val orders by FeedOrders.saved.collectAsStateWithLifecycle()
    FeedsMailbox(
        state = state,
        scheduledUnread = inbox.unreadCount.takeIf { !inbox.unsupported },
        notice = notice,
        onNoticeShown = { notice = null },
        onRefresh = { feeds.refresh(); scheduled.refresh() },
        onNavigate = onNavigate,
        onMarkAllRead = { row ->
            val upTo = row.feed.latestAt
            if (upTo != null) scope.launch {
                if (!feeds.readAll(state.dashboardId, row.feed.id, mapOf(row.source.profile to upTo))) {
                    notice = tr("Couldn't update the read state.")
                }
            }
        },
        onChange = { row, change ->
            scope.launch {
                feeds.change(state.dashboardId) { update(row.source.profile, row.feed.id, change) }
                    .onFailure { notice = feedErrorText(it) }
            }
        },
        onBack = onBack.takeIf { showBackButton },
        order = orders[state.dashboardId] ?: FeedOrder(),
        onOrder = { order -> state.dashboardId?.let { FeedOrders.save(context, it, order) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedsMailbox(
    state: FeedsState,
    /** Null when this Hermes has no scheduled-job Inbox. */
    scheduledUnread: Int?,
    notice: String?,
    onNoticeShown: () -> Unit,
    onRefresh: suspend () -> Unit,
    onNavigate: (route: String) -> Unit,
    onMarkAllRead: (FeedRow) -> Unit,
    onChange: (FeedRow, JsonObject) -> Unit,
    onBack: (() -> Unit)?,
    order: FeedOrder = FeedOrder(),
    onOrder: (FeedOrder) -> Unit = {},
) {
    var reordering by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val searches = state.rows.size > SEARCH_FROM
    val searching = searches && query.isNotBlank()
    val looks = rememberFeedLooks(state.rows)
    val view = LocalView.current

    fun LazyListScope.feeds(rows: List<FeedRow>, header: String?) {
        if (rows.isEmpty()) return
        if (header != null) item(key = "header:$header:${rows.first().key}") { ConduitSectionHeader(header) }
        items(rows, key = { it.key }) { row ->
            FeedListRow(
                row = row,
                look = looks.of(row.feed),
                onOpen = { onNavigate(FeedRoutes.reports(state.dashboardId, row)) },
                onMarkAllRead = { onMarkAllRead(row) },
                onChange = { onChange(row, it) },
                onSettings = { onNavigate(FeedRoutes.settings(state.dashboardId, row.source.profile, row.feed.id)) },
            )
            ConduitHairlineDivider(insetStart = 66.dp, insetEnd = ConduitSpacing.ScreenHorizontal)
        }
    }

    FeedPage(
        title = tr("Inbox"),
        onBack = onBack,
        notice = notice,
        onNoticeShown = onNoticeShown,
        onRefresh = onRefresh,
        actions = {
            if (FeedLists.canReorder(FeedLists.sections(state.rows, order)) || !order.isAutomatic) {
                ConduitCapsuleIconButton(Icons.Rounded.SwapVert, tr("Reorder"), { Haptics.selection(view); reordering = true })
            }
            ConduitCapsuleIconButton(Icons.Rounded.Add, tr("New Feed"), { onNavigate(FeedRoutes.newFeed(state.dashboardId)) })
        },
    ) {
        if (searches) item(key = "search") {
            Box(Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp)) {
                ExtraSearchBar(query, tr("Search feeds")) { query = it }
            }
        }
        if (searching) {
            val found = FeedLists.matching(state.rows, query)
            val parts = FeedLists.sections(found)
            if (found.isEmpty()) item { FeedPageNote(tr("Nothing here matches.")) }
            feeds(parts.pinned + parts.groups.flatMap { it.second } + parts.loose, tr("Feeds"))
            feeds(parts.muted, tr("Muted"))
            return@FeedPage
        }
        item(key = "unread") {
            MailboxRow(tr("All unread"), Icons.Rounded.AllInbox, state.unread, state.hasCriticalUnread) {
                onNavigate(FeedRoutes.reports(state.dashboardId, null))
            }
        }
        if (scheduledUnread != null) item(key = "scheduled") {
            MailboxRow(tr("Scheduled jobs"), Icons.Rounded.Schedule, scheduledUnread, critical = false) {
                onNavigate(FeedRoutes.SCHEDULED)
            }
        }
        if (state.failed.isNotEmpty()) item(key = "failed") {
            // With one profile the failure is everyone's; with more, name whose feeds are missing or old.
            val whose = state.sources.filter { it.profile in state.failed }.map { it.label ?: it.profile }
            FeedPageNote(
                title = tr("Feeds couldn't load"),
                detail = if (state.sources.size > 1) whose.joinToString(", ") else state.failed.values.first(),
                action = tr("Try Again"),
                onAction = onRefresh,
            )
        }
        val parts = FeedLists.sections(state.rows, order)
        feeds(parts.pinned, tr("Pinned"))
        parts.groups.forEach { (name, rows) -> feeds(rows, name) }
        feeds(parts.loose, tr("Feeds"))
        feeds(parts.muted, tr("Muted"))
    }
    if (reordering) {
        ReorderFeedsSheet(
            sections = FeedLists.sections(state.rows, order),
            looks = looks,
            order = order,
            onOrder = onOrder,
            onDismiss = { reordering = false },
        )
    }
}

/** The backdrop, top bar, notice and pull-to-refresh list every Inbox feed page shares. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedPage(
    title: String,
    onBack: (() -> Unit)?,
    notice: String?,
    onNoticeShown: () -> Unit,
    onRefresh: suspend () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    header: @Composable ColumnScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        scope.launch {
            refreshing = true
            try { onRefresh() } finally { refreshing = false }
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_DURATION_MS)
            onNoticeShown()
        }
    }
    val bottom = maxOf(LocalShellBottomChrome.current, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
    ConduitBackdrop(drifts = false) {
        Column(Modifier.fillMaxSize()) {
            ConduitTopBar(title = title, subtitle = subtitle, onBack = onBack, actions = {
                ConduitControlCapsule {
                    actions()
                    if (refreshing) {
                        Box(Modifier.size(44.dp), Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(16.dp), ConduitColors.Accent, strokeWidth = 2.dp)
                        }
                    } else {
                        ConduitCapsuleIconButton(Icons.Rounded.Refresh, tr("Refresh"), { Haptics.selection(view); refresh() })
                    }
                }
            })
            ReadableContentWidth(Modifier.weight(1f), ConduitReadableWidth.LIST_MAX) {
                Column {
                    notice?.let {
                        SettingsNoticeBanner(it, Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp))
                    }
                    header()
                    PullToRefreshBox(refreshing, ::refresh, Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().conduitSoftEdgeFade(top = 8.dp, bottom = 16.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = bottom + 16.dp),
                            content = content,
                        )
                    }
                }
            }
        }
    }
}

/** A line about the list, with the way to try again when something failed. */
@Composable
internal fun FeedPageNote(title: String, detail: String? = null, action: String? = null, onAction: suspend () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    Box(Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp)) {
        if (action == null) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = ConduitColors.TextSecondary)
        } else {
            SettingsNoticeBanner(listOfNotNull(title, detail).joinToString("\n")) {
                TextButton(onClick = { scope.launch { onAction() } }) {
                    Text(action, color = ConduitColors.Accent)
                }
            }
        }
    }
}

@Composable
private fun MailboxRow(title: String, icon: ImageVector, count: Int, critical: Boolean, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .heightIn(min = 60.dp)
            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ConduitSourceCircle(icon, ConduitColors.Accent)
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        FeedUnreadBadge(count, critical)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = ConduitColors.TextSecondary)
    }
    ConduitHairlineDivider(insetStart = 66.dp, insetEnd = ConduitSpacing.ScreenHorizontal)
}

@Composable
internal fun FeedUnreadBadge(count: Int, critical: Boolean) = ConduitCountBadge(
    count = count,
    containerColor = if (critical) ConduitColors.Destructive else ConduitColors.Accent,
    maxCount = 999,
    contentDescription = trf("%s unread", count),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedListRow(
    row: FeedRow,
    look: FeedLook,
    onOpen: () -> Unit,
    onMarkAllRead: () -> Unit,
    onChange: (JsonObject) -> Unit,
    onSettings: () -> Unit,
) {
    val feed = row.feed
    val unread = feed.unread > 0
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inbox.feed.${row.key}")
                .semantics(mergeDescendants = true) {}
                .combinedClickable(onClick = onOpen, onLongClickLabel = tr("More"), onLongClick = { menuOpen = true })
                .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FeedMarkCircle(look, muted = feed.muted)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        feed.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                        color = ConduitColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (feed.pinned) FeedStateIcon(Icons.Rounded.PushPin, tr("Pinned"))
                    if (feed.muted) FeedStateIcon(Icons.Rounded.NotificationsOff, tr("Muted"))
                }
                row.source.label?.let { FeedSecondLine(it) }
                feed.latestTitle?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (feed.criticalUnread > 0) FeedSeverityIcon(FeedSeverity.CRITICAL)
                        FeedSecondLine(it)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                feed.latestAt?.let {
                    Text(
                        formatInboxRelativeTime(it),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = ConduitColors.TextSecondary,
                        maxLines = 1,
                    )
                }
                FeedUnreadBadge(feed.unread, feed.criticalUnread > 0)
            }
        }
        ConduitDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (unread) FeedMenuItem(tr("Mark All as Read"), Icons.Rounded.MarkEmailRead) { menuOpen = false; onMarkAllRead() }
            FeedManageMenuItems(feed, { menuOpen = false }, onChange, onSettings)
        }
    }
}

@Composable
private fun FeedSecondLine(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = ConduitColors.TextSecondary,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun FeedStateIcon(icon: ImageVector, label: String) =
    Icon(icon, label, Modifier.size(14.dp), tint = ConduitColors.TextSecondary)

@Composable
internal fun FeedMenuItem(label: String, icon: ImageVector, onClick: () -> Unit) =
    DropdownMenuItem(
        text = { Text(label, color = ConduitColors.TextPrimary) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint = ConduitColors.TextPrimary) },
        onClick = onClick,
    )

/** Past this many feeds the mailbox gets a search field. */
private const val SEARCH_FROM = 8
private const val VISIBLE_POLL_MS = 60_000L
