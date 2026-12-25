package app.conduit.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.data.ArtifactFilter
import app.conduit.android.data.ArtifactItem
import app.conduit.android.data.ArtifactKind
import app.conduit.android.data.ArtifactLogic
import app.conduit.android.data.ArtifactOpenKind
import app.conduit.android.data.ArtifactParse
import app.conduit.android.data.ArtifactSource
import app.conduit.android.data.ArtifactsApi
import app.conduit.android.data.DataURLLimits
import app.conduit.android.data.HtmlPreviewDocument
import app.conduit.android.data.tr
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.WorkspaceEntry
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.LocalShellBottomChrome
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import coil3.ImageLoader
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Artifacts browser with `ConduitTopBar`, 2-tab glass switcher
 * (`Artifacts` / `Folder`), grounded search pill + Grid/List toggle, icon filter chips,
 * `ConduitSectionHeader` day headers, and `ConduitSettingsCard` rows while preserving
 * `PictureViewer`, `PullToRefreshBox`, auto-pagination, `Copy Link`/`Copy Path`, `Save to Files`,
 * `Share`, and external open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactsScreen(
    connection: ConduitConnection,
    profile: String,
    /** The open chat's ids; empty with [chatScoped] says the chat has none yet. */
    sessionIds: List<String>,
    /** The open chat's folder, for the Folder screen's way in; null opens the projects' folders. */
    chatFolder: String?,
    onBack: () -> Unit,
    onOpenFolder: (String?) -> Unit,
    /** Read one chat's artifacts ([sessionIds]); false reads the profile's every chat. */
    chatScoped: Boolean = true,
    /** False as a tab, where there is no page to go back to. */
    showBackButton: Boolean = true,
) {
    val api = remember(connection) { connection.artifactsApi() }
    val workspace = remember(connection) { connection.workspaceApi() }
    val controller = remember(connection, profile, sessionIds, chatScoped) {
        ArtifactsController(api, profile, sessionIds, chatScoped)
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val bottomChrome = LocalShellBottomChrome.current
    val chatIsOpen = chatScoped && sessionIds.isNotEmpty()

    val imageLoader = remember(api, profile, context) {
        ImageLoader.Builder(context)
            .components {
                add(GatewayPictureFetcherFactory { path ->
                    api?.dataUrl(path, profile)?.let { DataURLLimits.decodeBase64DataUrl(it) }
                })
            }
            .build()
    }

    var showsPages by rememberSaveable { mutableStateOf(false) }
    var preferGrid by rememberSaveable { mutableStateOf(true) }
    var viewing by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var gallery by remember { mutableStateOf<ArtifactGalleryRequest?>(null) }
    var pageView by remember { mutableStateOf<ArtifactPageView?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf<ArtifactItem?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var pendingSave by remember { mutableStateOf<ArtifactSaveRequest?>(null) }

    val savePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val request = pendingSave
        pendingSave = null
        if (uri != null && request != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(request.bytes) }
            }
        }
    }

    fun readBytes(item: ArtifactItem, onRead: (ByteArray) -> Unit) {
        val path = item.openPath ?: return
        if (busyId != null) return
        busyId = item.id
        scope.launch {
            val bytes = try {
                api?.dataUrl(path, profile)?.let { DataURLLimits.decodeBase64DataUrl(it) }
            } catch (t: CancellationException) {
                throw t
            } catch (_: Throwable) {
                null
            } finally {
                busyId = null
            }
            if (bytes == null) missing = item else onRead(bytes)
        }
    }

    fun openPage(item: ArtifactItem) {
        val path = item.openPath ?: return
        if (busyId != null) return
        busyId = item.id
        scope.launch {
            val html = try {
                api?.dataUrl(path, profile)?.let { HtmlPreviewDocument.decodedDocument(it) }
            } catch (t: CancellationException) {
                throw t
            } catch (_: Throwable) {
                null
            } finally {
                busyId = null
            }
            if (html == null) missing = item else pageView = ArtifactPageView(item.name, html)
        }
    }

    fun openFile(item: ArtifactItem) {
        readBytes(item) { bytes ->
            val uri = PictureSharing.stage(context, bytes, item.name)
            if (uri == null) {
                failure = tr("Couldn't save the file. Try again.")
                return@readBytes
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, ArtifactLogic.mimeType(item.name))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(Intent.createChooser(intent, tr("Open"))) }
                .onFailure { failure = tr("Couldn't open the share sheet. Try again.") }
        }
    }

    fun openWeb(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { failure = tr("Couldn't open the link. Try again.") }
    }

    fun open(item: ArtifactItem) {
        if (item.url != null && item.path == null) {
            openWeb(item.url)
            return
        }
        if (item.path == null) {
            missing = item
            return
        }
        when (ArtifactLogic.openKind(item.kind, item.name)) {
            ArtifactOpenKind.Image -> {
                val pictures = controller.items.filter { other ->
                    other.kind == ArtifactKind.Image && other.openPath != null
                }
                val listed = pictures.ifEmpty { listOf(item) }
                gallery = ArtifactGalleryRequest(
                    pictures = listed.map { Picture(it.openPath ?: it.path.orEmpty(), it.name) },
                    index = listed.indexOfFirst { it.id == item.id }.coerceAtLeast(0),
                )
            }
            ArtifactOpenKind.Page -> openPage(item)
            ArtifactOpenKind.Markdown, ArtifactOpenKind.Text -> {
                val path = item.openPath ?: return
                viewing = WorkspaceEntry(
                    name = item.name,
                    path = path,
                    isDirectory = false,
                    size = item.size,
                    modified = item.date,
                )
            }
            ArtifactOpenKind.File, ArtifactOpenKind.Link -> openFile(item)
        }
    }

    fun share(item: ArtifactItem) {
        if (item.path == null) {
            val url = item.url ?: return
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
            }
            runCatching { context.startActivity(Intent.createChooser(send, tr("Share"))) }
                .onFailure { failure = tr("Couldn't open the share sheet. Try again.") }
            return
        }
        readBytes(item) { bytes ->
            val uri = PictureSharing.stage(context, bytes, item.name)
            if (uri == null) {
                failure = tr("Couldn't open the share sheet. Try again.")
                return@readBytes
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = ArtifactLogic.mimeType(item.name)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(Intent.createChooser(send, tr("Share"))) }
                .onFailure { failure = tr("Couldn't open the share sheet. Try again.") }
        }
    }

    fun saveToFiles(item: ArtifactItem) {
        readBytes(item) { bytes ->
            pendingSave = ArtifactSaveRequest(bytes, item.name)
            savePicker.launch(item.name)
        }
    }

    fun copy(item: ArtifactItem) {
        val text = item.url ?: item.path.orEmpty()
        if (text.isNotEmpty()) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(item.name, text))
        }
    }

    LaunchedEffect(controller, controller.filter, controller.query, controller.showMissing) {
        if (controller.loaded && controller.query != controller.loadedQuery) delay(350)
        controller.reload()
    }

    if (showsPages) {
        PagesScreen(connection, profile, onBack = { showsPages = false })
        return
    }

    ConduitBackdrop {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            ConduitTopBar(
                title = tr("Artifacts"),
                onBack = onBack.takeIf { showBackButton },
                actions = {
                    ConduitControlCapsule {
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.Web,
                            contentDescription = tr("Live Pages"),
                            onClick = {
                                Haptics.tap(view)
                                showsPages = true
                            },
                        )
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.FolderOpen,
                            contentDescription = tr("Folder"),
                            onClick = {
                                Haptics.tap(view)
                                onOpenFolder(chatFolder)
                            },
                        )
                    }
                },
            )

            // 2-tab glass switcher chrome (Artifacts / Folder)
            WorkspaceModeBar(
                selectedFolder = false,
                onSelectArtifacts = {},
                onSelectFolder = { onOpenFolder(chatFolder) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
            )

            // Grounded Search Pill + Grid/List Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val searchShape = RoundedCornerShape(ConduitRadius.Composer)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .clip(searchShape)
                        .background(ConduitColors.ComposerSurface, searchShape)
                        .border(1.dp, ConduitColors.ComposerStroke, searchShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (controller.query.isEmpty()) {
                            Text(
                                text = tr("Search names and chats"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = ConduitColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = controller.query,
                            onValueChange = { controller.query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
                            cursorBrush = SolidColor(ConduitColors.Accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (controller.query.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = tr("Clear search"),
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable(role = Role.Button) { controller.query = "" },
                        )
                    }
                }

                ConduitGlassControl(
                    cornerRadius = 18.dp,
                    onClick = {
                        Haptics.tap(view)
                        preferGrid = !preferGrid
                    },
                    modifier = Modifier
                        .size(42.dp)
                        .semantics {
                            contentDescription = if (preferGrid) tr("Switch to list view") else tr("Switch to thumbnail grid")
                        },
                ) {
                    Icon(
                        imageVector = if (preferGrid) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                        contentDescription = null,
                        tint = ConduitColors.TextPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            // Icon filter chips + Show Missing Files toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (option in ArtifactFilter.legacy) {
                    ArtifactPillChip(
                        title = option.title,
                        icon = filterIcon(option),
                        isOn = controller.filter == option,
                        onClick = {
                            Haptics.tap(view)
                            if (controller.filter != option) controller.filter = option
                        },
                    )
                }
                ArtifactPillChip(
                    title = tr("Show Missing Files"),
                    icon = if (controller.showMissing) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    isOn = controller.showMissing,
                    onClick = {
                        Haptics.tap(view)
                        controller.showMissing = !controller.showMissing
                    },
                )
            }

            PullToRefreshBox(
                isRefreshing = controller.loading && controller.loaded,
                onRefresh = { scope.launch { controller.reload() } },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                when {
                    !controller.loaded -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp)
                    }
                    controller.items.isEmpty() && controller.error != null -> ConduitEmptyState(
                        icon = Icons.Rounded.CollectionsBookmark,
                        title = tr("Artifacts couldn't load"),
                        description = controller.error.orEmpty(),
                        actionLabel = tr("Try Again"),
                        actionIcon = Icons.Rounded.Refresh,
                        onAction = { scope.launch { controller.reload() } },
                    )
                    controller.items.isEmpty() -> {
                        val narrowed = controller.query.isNotBlank() || controller.filter != ArtifactFilter.All
                        val hiddenNote = if (controller.showMissing) {
                            ""
                        } else {
                            " " + tr("Files no longer on your Hermes host are hidden.")
                        }
                        ConduitEmptyState(
                            icon = if (narrowed) Icons.Rounded.SearchOff else Icons.Rounded.CollectionsBookmark,
                            title = if (narrowed) tr("No Results") else tr("No Artifacts Yet"),
                            description = when {
                                narrowed -> tr("Nothing here matches.") + hiddenNote
                                chatScoped && sessionIds.isEmpty() ->
                                    tr("Files, pages and links from this chat show up here once Hermes has saved it.") + hiddenNote
                                else ->
                                    tr("Files Hermes sends or writes, pages it draws, files you attach and links show up here.") +
                                        hiddenNote
                            },
                        )
                    }
                    else -> LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .conduitSoftEdgeFade(top = 8.dp, bottom = 16.dp),
                        contentPadding = PaddingValues(
                            start = ConduitSpacing.ScreenHorizontal,
                            end = ConduitSpacing.ScreenHorizontal,
                            top = 4.dp,
                            bottom = if (bottomChrome > 0.dp) bottomChrome + 24.dp else 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (day in ArtifactParse.days(controller.items)) {
                            item(key = "day-header-${day.day}") {
                                ConduitSectionHeader(
                                    title = ArtifactLogic.dayTitle(day.day),
                                    count = day.items.size,
                                    horizontalPadding = 2.dp,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            if (preferGrid) {
                                val visual = day.items.filter { it.isVisual }
                                if (visual.isNotEmpty()) {
                                    item(key = "day-grid-${day.day}") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            for (row in visual.chunked(3)) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    for (item in row) {
                                                        Box(modifier = Modifier.weight(1f)) {
                                                            ArtifactTile(
                                                                item = item,
                                                                imageLoader = imageLoader,
                                                                busy = busyId == item.id,
                                                                onOpen = { open(item) },
                                                                onSave = { saveToFiles(item) },
                                                                onShare = { share(item) },
                                                                onCopy = { copy(item) },
                                                            )
                                                        }
                                                    }
                                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                                }
                                            }
                                        }
                                    }
                                }
                                val listItems = day.items.filter { !it.isVisual }
                                listItems.forEach { item ->
                                    item(key = "row-${day.day}-${item.id}") {
                                        ArtifactCardRow(
                                            item = item,
                                            detail = artifactDetailLine(context, item, chatIsOpen),
                                            imageLoader = imageLoader,
                                            busy = busyId == item.id,
                                            onOpen = { open(item) },
                                            onSave = { saveToFiles(item) },
                                            onShare = { share(item) },
                                            onCopy = { copy(item) },
                                        )
                                    }
                                }
                            } else {
                                day.items.forEach { item ->
                                    item(key = "list-${day.day}-${item.id}") {
                                        ArtifactCardRow(
                                            item = item,
                                            detail = artifactDetailLine(context, item, chatIsOpen),
                                            imageLoader = imageLoader,
                                            busy = busyId == item.id,
                                            onOpen = { open(item) },
                                            onSave = { saveToFiles(item) },
                                            onShare = { share(item) },
                                            onCopy = { copy(item) },
                                        )
                                    }
                                }
                            }
                        }
                        controller.nextBefore?.let { before ->
                            item(key = "more") {
                                ArtifactsLoadMore(
                                    before = before,
                                    loading = controller.loadingMore,
                                    error = controller.loadMoreError,
                                    onLoad = { scope.launch { controller.loadMore() } },
                                    onRetry = {
                                        controller.loadMoreError = null
                                        scope.launch { controller.loadMore() }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    viewing?.let { entry ->
        WorkspaceFileViewer(
            api = workspace,
            profile = profile,
            entry = entry,
            onClose = { viewing = null },
            cache = (context.applicationContext as? app.conduit.android.ConduitApp)?.workspaceTextCache,
        )
    }

    gallery?.let { request ->
        PictureViewer(
            pictures = request.pictures,
            startIndex = request.index,
            imageLoader = imageLoader,
            onBytes = { url -> api?.dataUrl(url, profile)?.let { DataURLLimits.decodeBase64DataUrl(it) } },
            onClose = { gallery = null },
        )
    }

    pageView?.let { page ->
        ArtifactPageViewer(name = page.name, html = page.html, onClose = { pageView = null })
    }

    missing?.let { item ->
        AlertDialog(
            onDismissRequest = { missing = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            confirmButton = { AlertTextButton(tr("OK")) { missing = null } },
            title = { Text(tr("This file is no longer on your Hermes host."), style = MaterialTheme.typography.titleMedium) },
            text = { Text(item.path.orEmpty(), style = MaterialTheme.typography.bodySmall) },
        )
    }

    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            confirmButton = { AlertTextButton(tr("OK")) { failure = null } },
            text = { Text(message, style = MaterialTheme.typography.bodySmall) },
        )
    }
}

@Composable
private fun AlertTextButton(title: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(title, color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
    }
}

private data class ArtifactGalleryRequest(val pictures: List<Picture>, val index: Int)

private data class ArtifactPageView(val name: String, val html: String)

private data class ArtifactSaveRequest(val bytes: ByteArray, val name: String)

private class ArtifactsController(
    private val api: ArtifactsApi?,
    private val profile: String,
    private val sessionIds: List<String>,
    private val chatScoped: Boolean,
) {
    var items by mutableStateOf<List<ArtifactItem>>(emptyList())
        private set
    var nextBefore by mutableStateOf<Int?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadMoreError by mutableStateOf<String?>(null)

    var filter by mutableStateOf(ArtifactFilter.All)
    var query by mutableStateOf("")
    var showMissing by mutableStateOf(false)

    val loadedQuery: String get() = loadedKey?.query.orEmpty()

    private data class ListKey(val filter: ArtifactFilter, val query: String, val showMissing: Boolean)

    private var loadedKey by mutableStateOf<ListKey?>(null)
    private var generation = 0

    suspend fun reload() {
        if (chatScoped && sessionIds.isEmpty()) {
            items = emptyList()
            nextBefore = null
            error = null
            loadMoreError = null
            loaded = true
            loading = false
            return
        }
        val client = api ?: run {
            error = tr("Conduit isn't connected to Hermes right now. It reconnects on its own, so try again in a moment.")
            loaded = true
            return
        }
        generation += 1
        val ticket = generation
        val key = ListKey(filter, query.trim(), showMissing)
        loading = true
        error = null
        loadMoreError = null
        try {
            val page = client.page(profile, sessionIds, key.filter, key.query, key.showMissing)
            if (ticket != generation) return
            items = page.items
            nextBefore = page.nextBefore
            loadedKey = key
            loaded = true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (ticket != generation) return
            if (loadedKey != key) {
                items = emptyList()
                nextBefore = null
                error = message(t)
            }
            loaded = true
        } finally {
            if (ticket == generation) loading = false
        }
    }

    suspend fun loadMore() {
        val before = nextBefore ?: return
        val client = api ?: return
        val key = loadedKey ?: return
        if (loading || loadingMore) return
        val ticket = generation
        loadingMore = true
        loadMoreError = null
        try {
            val page = client.page(profile, sessionIds, key.filter, key.query, key.showMissing, before)
            if (ticket != generation) return
            items = ArtifactParse.merge(items, page.items)
            nextBefore = page.nextBefore
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (ticket == generation) loadMoreError = message(t)
        } finally {
            if (ticket == generation) loadingMore = false
        }
    }

    private fun message(t: Throwable): String = dashboardErrorMessage(t)
}

private fun filterIcon(filter: ArtifactFilter): ImageVector = when (filter) {
    ArtifactFilter.All -> Icons.Rounded.Apps
    ArtifactFilter.Images -> Icons.Rounded.Image
    ArtifactFilter.Videos -> Icons.Rounded.PlayCircleOutline
    ArtifactFilter.Audios -> Icons.Rounded.GraphicEq
    ArtifactFilter.Pages -> Icons.Rounded.Web
    ArtifactFilter.Files -> Icons.Rounded.Description
    ArtifactFilter.Links -> Icons.Rounded.Link
}

private fun artifactKindIcon(kind: ArtifactKind): ImageVector = when (kind) {
    ArtifactKind.Image -> Icons.Rounded.Image
    ArtifactKind.Video -> Icons.Rounded.PlayCircleOutline
    ArtifactKind.Audio -> Icons.Rounded.GraphicEq
    ArtifactKind.Page -> Icons.Rounded.Web
    ArtifactKind.Document, ArtifactKind.File -> Icons.Rounded.Description
    ArtifactKind.Link -> Icons.Rounded.Link
}

private fun artifactKindTint(kind: ArtifactKind): Color = when (kind) {
    ArtifactKind.Page -> ConduitColors.Accent
    ArtifactKind.Document, ArtifactKind.File -> ConduitColors.Error
    ArtifactKind.Audio -> ConduitColors.Aura
    ArtifactKind.Image, ArtifactKind.Video -> ConduitColors.Voice
    ArtifactKind.Link -> ConduitColors.TextSecondary
}

private fun artifactDetailLine(context: Context, item: ArtifactItem, chatIsOpen: Boolean): String {
    val parts = ArrayList<String>()
    parts += item.kind.title
    if (item.source == ArtifactSource.Attached) parts += tr("You sent")
    if (!item.exists) {
        parts += tr("No longer on the host")
    } else if (item.kind != ArtifactKind.Link) {
        item.size?.let { parts += Formatter.formatShortFileSize(context, it) }
    }
    if (item.kind == ArtifactKind.Link) item.host?.let { parts += it }
    if (chatIsOpen) {
        parts += DateFormat.getTimeFormat(context).format(Date((item.date * 1000).toLong()))
    } else {
        item.sessionTitle.takeIf { it.isNotBlank() }?.let { parts += it }
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtifactCardRow(
    item: ArtifactItem,
    detail: String,
    imageLoader: ImageLoader,
    busy: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val tint = artifactKindTint(item.kind)
    val thumbShape = RoundedCornerShape(11.dp)
    val model = item.openPath ?: item.url

    Box {
        ConduitSettingsCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = ConduitRadius.GlassSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (item.kind == ArtifactKind.Image && model != null) {
                    AsyncImage(
                        model = model,
                        contentDescription = null,
                        imageLoader = imageLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(thumbShape)
                            .background(ConduitColors.CardFill, thumbShape),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(thumbShape)
                            .background(tint.copy(alpha = 0.14f), thumbShape)
                            .border(0.5.dp, tint.copy(alpha = 0.25f), thumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = artifactKindIcon(item.kind),
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.name,
                        color = ConduitColors.TextPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = detail,
                        color = ConduitColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = ConduitColors.Accent,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { menuOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = tr("More"),
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        ArtifactMenu(
            item = item,
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            onOpen = onOpen,
            onSave = onSave,
            onShare = onShare,
            onCopy = onCopy,
        )
    }
}

@Composable
private fun ArtifactPillChip(
    title: String,
    icon: ImageVector,
    isOn: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .background(
                if (isOn) ConduitColors.Accent.copy(alpha = 0.16f) else ConduitColors.CardFill,
                CircleShape,
            )
            .border(
                width = if (isOn) 1.dp else 0.5.dp,
                color = if (isOn) ConduitColors.Accent.copy(alpha = 0.50f) else ConduitColors.CardStroke,
                shape = CircleShape,
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = isOn }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isOn) ConduitColors.Accent else ConduitColors.TextSecondary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = title,
            color = if (isOn) ConduitColors.Accent else ConduitColors.TextPrimary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isOn) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ArtifactsLoadMore(
    before: Int,
    loading: Boolean,
    error: String?,
    onLoad: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            error != null -> TextButton(onClick = onRetry) {
                Text(
                    text = tr("Try Again"),
                    color = ConduitColors.Accent,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            loading -> CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = ConduitColors.Accent,
                strokeWidth = 2.dp,
            )
            else -> LaunchedEffect(before) { onLoad() }
        }
    }
}
