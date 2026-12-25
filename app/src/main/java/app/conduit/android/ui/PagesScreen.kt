package app.conduit.android.ui

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material.icons.rounded.WebStories
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.conduit.android.data.ListedPage
import app.conduit.android.data.OpenPage
import app.conduit.android.data.PageStore
import app.conduit.android.data.PageVersion
import app.conduit.android.data.PagesApi
import app.conduit.android.data.listPages
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Where the open chat's `::page` blocks read their pages; null where there is no chat around them. */
val LocalPages = compositionLocalOf<PagesApi?> { null }

/** The stores a chat's page lists under All Live Pages; null leaves that out. */
internal val LocalPageStores = compositionLocalOf<(suspend () -> List<PageStore>)?> { null }

/** [profile]'s pages, then every other profile's under its bot's name: a bot publishes into its own. */
internal suspend fun ConduitConnection.pageStores(profile: String): List<PageStore> {
    val bots = try {
        botRoster()?.bots.orEmpty()
    } catch (_: Throwable) {
        // A roster that doesn't answer in time also ends in a CancellationException.
        currentCoroutineContext().ensureActive()
        emptyList()
    }
    val others = bots.filterNot { it.name.equals(profile, ignoreCase = true) }.map { it.name to it.displayLabel }
    return (listOf(profile to null) + others).mapNotNull { (name, label) -> pagesApi(name)?.let { PageStore(it, name, label) } }
}

private fun isGone(error: Throwable) = (error as? DashboardHttpException)?.status == 404

private fun pageFailure(error: Throwable): String =
    if (isGone(error)) tr("Page no longer on the host") else dashboardErrorMessage(error)

/**
 * A page Hermes published, in the reply that shows it (`::page{id="…"}`).
 * Open draws it full screen; both views share one [OpenPage.storage], and the
 * inline one is drawn again on the way back so it shows what changed. Another
 * version picked there stays there: the reply shows the one it named.
 */
@Composable
internal fun ConduitPageBlock(id: String, version: Int?, modifier: Modifier = Modifier) {
    val api = LocalPages.current
    if (api == null) {
        PreviewFileCard(name = id, label = tr("Live Page"), failed = false, modifier = modifier)
        return
    }
    var attempt by remember(api, id, version) { mutableIntStateOf(0) }
    var page by remember(api, id, version) { mutableStateOf<OpenPage?>(null) }
    var failure by remember(api, id, version) { mutableStateOf<String?>(null) }
    var viewed by remember(api, id, version) { mutableStateOf<OpenPage?>(null) }

    LaunchedEffect(api, id, version, attempt) {
        failure = null
        try {
            page = api.open(id, version)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            failure = pageFailure(t)
        }
    }

    val shown = page
    val failed = failure
    val open = viewed
    when {
        failed != null -> PreviewFileCard(
            name = shown?.title ?: id,
            label = "$failed ${tr("Try Again")}",
            failed = true,
            modifier = modifier.clickable(role = Role.Button) { page = null; attempt++ },
        )
        shown == null -> PreviewLoadingCard(name = tr("Live Page"), modifier = modifier)
        open != null -> {
            PreviewLoadingCard(name = shown.title, modifier = modifier)
            PageViewer(
                api = api,
                id = id,
                page = open,
                onPage = {
                    if (viewed != null) {
                        viewed = it
                        if (it.version == version) page = it
                    }
                },
                onClose = {
                    viewed = null
                    // The version this reply names was read apart from what the viewer may have changed.
                    if (version != null && open.storage !== shown.storage) { page = null; attempt++ }
                },
                stale = true,
                stores = LocalPageStores.current,
            )
        }
        else -> PreviewPageCard(
            name = shown.title,
            html = shown.html,
            modifier = modifier,
            onUnavailable = { failure = tr("Live Pages couldn't load") },
            storage = shown.storage,
            onOpen = { viewed = shown },
        )
    }
}

/** What a viewer reads next: [version], or null for the newest. A [picked] version can be changed while it is the newest. */
private class PageRead(val version: Int?, val picked: Boolean = false)

/**
 * A page full screen (iOS `PageViewerSheet`): pick another version, read it again, share its HTML, or list
 * every page. [onPage] hears each page read here, for the caller to hand back as [page], once even after
 * [onClose]; a read that fails keeps the one before, unless the host no longer has it.
 */
@Composable
internal fun PageViewer(
    api: PagesApi,
    id: String,
    page: OpenPage,
    onPage: (OpenPage) -> Unit,
    onClose: () -> Unit,
    /** [page] was read a while ago, so it is read again behind it. */
    stale: Boolean = false,
    stores: (suspend () -> List<PageStore>)? = null,
) {
    val context = LocalContext.current
    var read by remember { mutableStateOf(if (stale) PageRead(page.version) else null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var shareFailed by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(false) }

    LaunchedEffect(read) {
        val wanted = read ?: return@LaunchedEffect
        failure = null
        shareFailed = false
        try {
            val answer = api.open(id, wanted.version, editIfCurrent = wanted.picked)
            // A tap since then asked for something else, and this read is only cancelled with the next frame.
            if (read !== wanted) return@LaunchedEffect
            onPage(answer)
            read = null
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (read === wanted) failure = t
        }
    }
    val failed = failure
    val retry = { read = read?.let { PageRead(it.version, it.picked) } }

    ArtifactPageViewer(
        name = page.title,
        html = page.html,
        onClose = onClose,
        storage = page.storage,
        version = page.version,
        actions = {
            PageActions(
                page = page,
                onPick = { read = PageRead(it, picked = true) },
                onReload = { read = PageRead(page.version) },
                onShare = { shareFailed = !sharePage(context, page) },
                onAllPages = stores?.let { { listing = true } },
            )
        },
        notice = {
            if (read != null && failed == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = ConduitColors.Accent)
            when {
                failed != null && !isGone(failed) -> SettingsNoticeBanner(
                    message = tr("Couldn't reload this page. Showing the previous copy.") + "\n" + pageFailure(failed),
                    modifier = Modifier.padding(ConduitSpacing.SM),
                    isError = true,
                    trailing = { TryAgain(retry) },
                )
                shareFailed -> SettingsNoticeBanner(
                    message = tr("Couldn't open the share sheet. Try again."),
                    modifier = Modifier.padding(ConduitSpacing.SM),
                    isError = true,
                )
            }
        },
        instead = failed?.takeIf(::isGone)?.let {
            {
                ConduitEmptyState(
                    icon = Icons.Rounded.Web,
                    title = tr("Live Page"),
                    description = pageFailure(it),
                    modifier = Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding(),
                    actionLabel = tr("Try Again"),
                    onAction = retry,
                )
            }
        },
    )

    if (listing && stores != null) {
        Dialog(
            onDismissRequest = { listing = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            PagesScreen(stores, onBack = { listing = false })
        }
    }
}

@Composable
private fun RowScope.PageActions(
    page: OpenPage,
    onPick: (Int) -> Unit,
    onReload: () -> Unit,
    onShare: () -> Unit,
    onAllPages: (() -> Unit)?,
) {
    var versions by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    // The newest version shown read-only, as a reply that names it does: picking it makes it editable.
    val named = page.version == page.current
    Box {
        PageIconButton(Icons.Rounded.History, tr("Version"), enabled = page.versions.size > if (named) 0 else 1) { versions = true }
        VersionMenu(
            versions = page.versions.takeIf { versions }, current = page.current,
            shown = if (named) null else page.version ?: page.current,
        ) { picked ->
            versions = false
            picked?.let(onPick)
        }
    }
    Box {
        PageIconButton(Icons.Rounded.MoreVert, tr("More")) { more = true }
        ConduitDropdownMenu(expanded = more, onDismissRequest = { more = false }) {
            @Composable
            fun Action(label: String, icon: ImageVector, action: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = { more = false; action() },
            )
            Action(tr("Reload"), Icons.Rounded.Refresh, onReload)
            Action(tr("Share"), Icons.Rounded.Share, onShare)
            onAllPages?.let { Action(tr("All Live Pages"), Icons.Rounded.WebStories, it) }
        }
    }
}

/** The page's HTML as a file, for the share sheet; false when it couldn't be opened. */
private fun sharePage(context: Context, page: OpenPage): Boolean {
    // A file's name holds 255 bytes, and a host's title up to 200 characters.
    val name = page.title.replace('/', '-').take(60) + ".html"
    val uri = PictureSharing.stage(context, page.html.toByteArray(), name) ?: return false
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/html"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching { context.startActivity(Intent.createChooser(send, tr("Share"))) }.isSuccess
}

@Composable
private fun TryAgain(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(tr("Try Again"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold) }
}

/** An icon with its name as a tooltip, for a long press or a pointer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageIconButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    tint: Color = ConduitColors.TextPrimary,
    onClick: () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(icon, contentDescription = label, tint = if (enabled) tint else ConduitColors.TextTertiary)
        }
    }
}

/** Every page Hermes published, [profile]'s and the other bots': open one, or delete it from the host. */
@Composable
fun PagesScreen(connection: ConduitConnection, profile: String, onBack: () -> Unit) {
    PagesScreen(remember(connection, profile) { suspend { connection.pageStores(profile) } }, onBack)
}

@Composable
internal fun PagesScreen(stores: suspend () -> List<PageStore>, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var pages by remember(stores) { mutableStateOf<List<ListedPage>?>(null) }
    var listFailure by remember(stores) { mutableStateOf<Throwable?>(null) }
    var failure by remember(stores) { mutableStateOf<String?>(null) }
    var attempt by remember(stores) { mutableIntStateOf(0) }
    var query by rememberSaveable(stores) { mutableStateOf("") }
    var open by remember(stores) { mutableStateOf<Pair<ListedPage, OpenPage>?>(null) }
    var busyKey by remember(stores) { mutableStateOf<String?>(null) }
    var versions by remember(stores) { mutableStateOf<Pair<String, List<PageVersion>>?>(null) }
    var deleting by remember(stores) { mutableStateOf<ListedPage?>(null) }
    // A refresh sent before a page was deleted still lists it when it answers.
    val deleted = remember(stores) { mutableSetOf<String>() }

    LaunchedEffect(stores, attempt) {
        failure = null
        listFailure = null
        try {
            pages = stores().listPages(pages.orEmpty()).filterNot { it.key in deleted }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            listFailure = t
            listState.scrollToItem(0)
        }
    }

    /** One call about [row] at a time; a refusal shows above the list. */
    fun run(row: ListedPage, call: suspend (PagesApi) -> Unit) {
        if (busyKey != null) return
        busyKey = row.key
        failure = null
        scope.launch {
            try {
                call(row.store.api)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failure = pageFailure(t)
                listState.scrollToItem(0) // The banner is above the rows.
            } finally {
                busyKey = null
            }
        }
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Live Pages"),
        onBack = onBack,
        actions = {
            PageIconButton(Icons.Rounded.Refresh, tr("Refresh")) { attempt++ }
        },
        listState = listState,
    ) {
        val listed = pages
        val found = listed.orEmpty().filter { it.matches(query) }
        if (!listed.isNullOrEmpty()) {
            item(key = "search") { ExtraSearchBar(query, tr("Search Live Pages")) { query = it } }
            listFailure?.let { error ->
                item(key = "listFailure") {
                    SettingsNoticeBanner(dashboardErrorMessage(error), isError = true, trailing = { TryAgain { attempt++ } })
                }
            }
        }
        failure?.let { message ->
            item(key = "failure") { SettingsNoticeBanner(message = message, isError = true, isPositive = false) }
        }
        when {
            listed.isNullOrEmpty() && listFailure != null -> item(key = "unread") {
                val outdated = listFailure?.let(::isGone) == true
                ConduitEmptyState(
                    icon = Icons.Rounded.ErrorOutline,
                    title = tr(if (outdated) "Update the Conduit plugin" else "Live Pages couldn't load"),
                    description = if (outdated) {
                        tr("Live Pages need a newer Conduit plugin on your Hermes host.")
                    } else {
                        listFailure?.let(::dashboardErrorMessage).orEmpty()
                    },
                    actionLabel = tr("Try Again"),
                    onAction = { attempt++ },
                )
            }
            listed == null -> {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(ConduitSpacing.ScreenHorizontal), Alignment.Center) {
                        CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp)
                    }
                }
            }
            listed.isEmpty() -> item(key = "empty") {
                ConduitEmptyState(
                    icon = Icons.Rounded.Web,
                    title = tr("No Live Pages Yet"),
                    description = tr("Ask Hermes for a tracker, a checklist or a calculator and it can publish one here."),
                )
            }
            found.isEmpty() -> item(key = "noResults") {
                ConduitEmptyState(Icons.Rounded.SearchOff, tr("No Results"), tr("Nothing here matches."))
            }
            else -> for (row in found) {
                val id = row.page.id
                item(key = row.key) {
                    PageRow(
                        row = row,
                        busy = busyKey == row.key,
                        enabled = busyKey == null,
                        onOpen = { run(row) { open = row to it.open(id) } },
                        onDelete = { deleting = row },
                        versions = versions?.takeIf { it.first == row.key }?.second,
                        onVersions = { run(row) { versions = row.key to it.versions(id) } },
                        onVersion = { number ->
                            versions = null
                            if (number != null) run(row) { open = row to it.open(id, number, editIfCurrent = true) }
                        },
                    )
                }
            }
        }
    }

    open?.let { (row, page) ->
        PageViewer(row.store.api, row.page.id, page, onPage = { if (open != null) open = row to it }, onClose = { open = null })
    }

    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(tr("Delete this page?"), style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    row.page.title + "\n\n" + tr("Hermes removes the page, every version of it and what it saved."),
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    run(row) {
                        try {
                            it.delete(row.page.id)
                        } catch (e: DashboardHttpException) {
                            if (!isGone(e)) throw e // Gone already, as asked.
                        }
                        deleted += row.key
                        pages = pages?.filterNot { other -> other.key == row.key }
                    }
                }) { Text(tr("Delete"), color = ConduitColors.Error, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(tr("Cancel"), color = ConduitColors.Accent) }
            },
        )
    }
}

@Composable
private fun PageRow(
    row: ListedPage,
    busy: Boolean,
    /** Off while a call about any page runs. */
    enabled: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    /** The page's versions while its menu shows them. */
    versions: List<PageVersion>?,
    onVersions: () -> Unit,
    /** The version picked from the menu; null closes it. */
    onVersion: (Int?) -> Unit,
) {
    val page = row.page
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth().padding(bottom = ConduitSpacing.SM)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
                .padding(start = ConduitSpacing.ScreenHorizontal, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ConduitColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                page.description?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    // Whose it is, when it changed last, and how many versions it has.
                    text = listOfNotNull(
                        row.store.label,
                        DateUtils.getRelativeTimeSpanString(page.updatedAtMs).toString(),
                        trf("%s versions", page.versionCount),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = ConduitColors.TextSecondary,
                )
            }
            if (page.versionCount > 1) {
                Box {
                    PageIconButton(Icons.Rounded.History, tr("Version"), enabled, ConduitColors.TextSecondary, onVersions)
                    VersionMenu(versions, page.current, onPick = onVersion)
                }
            }
            if (busy) {
                Box(Modifier.size(48.dp), Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = ConduitColors.Accent, strokeWidth = 2.dp)
                }
            } else {
                PageIconButton(Icons.Rounded.Delete, tr("Delete"), enabled, ConduitColors.TextSecondary, onDelete)
            }
        }
    }
}

/** A page's [versions] while they show, the one drawn now ([shown]) ticked. */
@Composable
private fun VersionMenu(versions: List<PageVersion>?, current: Int, shown: Int? = null, onPick: (Int?) -> Unit) {
    ConduitDropdownMenu(expanded = versions != null, onDismissRequest = { onPick(null) }) {
        versions.orEmpty().forEach { version ->
            DropdownMenuItem(
                modifier = Modifier.semantics { selected = version.number == shown },
                text = {
                    Column {
                        val name = trf("Version %s", version.number.toString())
                        Text(if (version.number == current) name + " · " + tr("Current") else name)
                        Text(
                            text = listOfNotNull(
                                DateUtils.getRelativeTimeSpanString(version.createdAtMs).toString(),
                                version.note,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = ConduitColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                trailingIcon = if (version.number == shown) {
                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else {
                    null
                },
                onClick = { onPick(version.number) },
            )
        }
    }
}
