package app.conduit.android.ui

import android.content.Context
import android.text.format.Formatter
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.conduit.android.data.WorkspaceApi
import app.conduit.android.data.WorkspaceFileKind
import app.conduit.android.data.WorkspacePaths
import app.conduit.android.data.WorkspaceTextCache
import app.conduit.android.data.WorkspaceRootOption
import app.conduit.android.data.tr
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.ProjectSummary
import app.conduit.android.proto.WorkspaceEntry
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import coil3.ImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Workspace Folder Explorer using `ConduitTopBar`, 2-tab glass switcher
 * chrome (`Artifacts` / `Folder`), horizontal root selector pills, monospace
 * `WorkspaceBreadcrumbBar`, and type-colored `Icons.Rounded.*` file icons while preserving
 * `WorkspaceFileViewer` and `PictureViewer`.
 */
@Composable
fun WorkspaceScreen(
    connection: ConduitConnection,
    profile: String,
    initialPath: String?,
    onBack: () -> Unit,
    onOpenArtifacts: (() -> Unit)? = null,
    cache: WorkspaceTextCache? = (LocalContext.current.applicationContext as? app.conduit.android.ConduitApp)?.workspaceTextCache,
) {
    // The connection object outlives a dashboard switch, so the dashboard is a key of its own.
    // Reading it decrypts the sign-in, so only a socket change, which every switch brings, reads it again.
    val socketState by connection.state.collectAsStateWithLifecycle()
    val dashboard = remember(connection, socketState) { connection.savedCredentials()?.baseUrl }
    val api = remember(connection, dashboard) { connection.workspaceApi() }
    val controller = remember(api, profile) { WorkspaceController(connection, api, profile) }
    val edits: WorkspaceEditsViewModel = viewModel(
        key = "workspace-edits|$dashboard|$profile",
        factory = viewModelFactory {
            initializer { WorkspaceEditsViewModel(cache) { connection.savedCredentials()?.baseUrl } }
        },
    )
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current

    LaunchedEffect(controller, initialPath) { controller.start(initialPath) }
    LaunchedEffect(controller, edits.change) {
        val change = edits.change ?: return@LaunchedEffect
        edits.changeSeen()
        if (!change.found) if (change.succeeded) Haptics.success(view) else Haptics.error(view)
        if (change.root == controller.root) scope.launch { controller.refresh() }
    }

    var gallery by remember { mutableStateOf<GalleryRequest?>(null) }
    var showsRecent by remember { mutableStateOf(false) }
    var focusedFolder by remember { mutableStateOf<String?>(null) }
    val target = remember(controller, controller.root, controller.canChange) {
        controller.root?.takeIf { controller.canChange }?.let { root -> api?.let { WorkspaceTarget(it, dashboard, profile, root) } }
    }

    val images = remember(controller.entries) {
        controller.entries.values.flatten()
            .filter { !it.isDirectory && WorkspaceFileKind.forName(it.name) == WorkspaceFileKind.Picture }
            .distinctBy { it.path }
    }
    val imageLoader = remember(api, profile, context) {
        ImageLoader.Builder(context)
            .components {
                add(GatewayPictureFetcherFactory { path -> api?.imageBytes(path, profile) })
            }
            .build()
    }

    fun open(entry: WorkspaceEntry) {
        if (entry.isDirectory) {
            focusedFolder = entry.path
            scope.launch { controller.toggle(entry) }
            return
        }
        if (WorkspaceFileKind.forName(entry.name) == WorkspaceFileKind.Picture) {
            val listed = if (images.any { it.path == entry.path }) images else listOf(entry)
            gallery = GalleryRequest(
                pictures = listed.map { Picture(it.path, it.name) },
                index = listed.indexOfFirst { it.path == entry.path }.coerceAtLeast(0),
            )
        } else {
            edits.view(entry, target?.takeIf { it.canChange(entry) })
        }
    }

    val root = controller.roots.firstOrNull { it.path == controller.root }
    val rows = controller.rows()
    val breadcrumbPath = focusedFolder?.takeIf { it in controller.expanded } ?: controller.realRoot

    ConduitBackdrop {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            ConduitTopBar(
                title = tr("Workspace"),
                subtitle = root?.title ?: root?.path,
                onBack = onBack,
                actions = {
                    ConduitControlCapsule {
                        if (target != null && breadcrumbPath != null &&
                            WorkspacePaths.isExact(target.root) && WorkspacePaths.isExact(breadcrumbPath)
                        ) {
                            WorkspaceAddButton { isDirectory ->
                                edits.ask(WorkspaceDialog.Create(target, breadcrumbPath, isDirectory))
                            }
                        }
                        ConduitCapsuleIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = tr("Refresh"),
                            onClick = {
                                Haptics.tap(view)
                                scope.launch { controller.refresh() }
                            },
                        )
                    }
                },
            )

            // 2-tab glass switcher chrome (Artifacts <-> Folder)
            WorkspaceModeBar(
                selectedFolder = true,
                onSelectArtifacts = onOpenArtifacts ?: onBack,
                onSelectFolder = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
            )

            // Horizontal root selector pills
            if (controller.roots.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    controller.roots.forEach { option ->
                        val isSelected = option.path == controller.root
                        val shape = CircleShape
                        Row(
                            modifier = Modifier
                                .clip(shape)
                                .background(
                                    if (isSelected) ConduitColors.Accent.copy(alpha = 0.16f) else ConduitColors.CardFill,
                                    shape,
                                )
                                .border(
                                    width = if (isSelected) 1.dp else 0.5.dp,
                                    color = if (isSelected) ConduitColors.Accent.copy(alpha = 0.50f) else ConduitColors.CardStroke,
                                    shape = shape,
                                )
                                .clickable(role = Role.Tab) {
                                    Haptics.tap(view)
                                    focusedFolder = null
                                    scope.launch { controller.open(option.path) }
                                }
                                .semantics { selected = isSelected }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (option.isChat) Icons.Rounded.ChatBubbleOutline else Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = option.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Monospace interactive breadcrumb bar
            val activeRootPath = controller.realRoot
            if (!activeRootPath.isNullOrBlank() && !breadcrumbPath.isNullOrBlank()) {
                WorkspaceBreadcrumbBar(
                    rootPath = activeRootPath,
                    currentPath = breadcrumbPath,
                    onTapSegment = { target ->
                        focusedFolder = target
                        controller.collapseBelow(target)
                    },
                    modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 2.dp),
                )
            }

            when {
                controller.root == null -> ConduitEmptyState(
                    icon = Icons.Rounded.FolderOpen,
                    title = tr("No Folder Yet"),
                    description = controller.error ?: tr("Your projects' folders show here."),
                    actionLabel = controller.error?.let { tr("Try Again") },
                    actionIcon = Icons.Rounded.Refresh,
                    onAction = controller.error?.let {
                        { scope.launch { controller.start(initialPath) } }
                    },
                )
                controller.error != null && controller.root?.let { controller.entries[it] } == null -> ConduitEmptyState(
                    icon = Icons.Rounded.FolderOff,
                    title = tr("This folder couldn't load"),
                    description = controller.error.orEmpty(),
                    actionLabel = tr("Try Again"),
                    actionIcon = Icons.Rounded.Refresh,
                    onAction = { scope.launch { controller.refresh() } },
                )
                else -> LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .conduitSoftEdgeFade(top = 8.dp, bottom = 16.dp),
                    contentPadding = PaddingValues(
                        start = ConduitSpacing.ScreenHorizontal,
                        end = ConduitSpacing.ScreenHorizontal,
                        top = 6.dp,
                        bottom = 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (controller.recent.isNotEmpty()) {
                        val recentItems = controller.recent.take(12)
                        item(key = "recent-header") {
                            ConduitSectionHeader(
                                title = tr("Recently Changed"),
                                count = recentItems.size,
                                collapsed = !showsRecent,
                                onToggleCollapse = { showsRecent = !showsRecent },
                                horizontalPadding = 2.dp,
                            )
                        }
                        if (showsRecent) {
                            item(key = "recent-card") {
                                ConduitSettingsCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    cornerRadius = ConduitRadius.SettingsCard,
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        recentItems.forEachIndexed { idx, entry ->
                                            if (idx > 0) ConduitHairlineDivider(insetStart = 48.dp, insetEnd = 14.dp)
                                            key(entry.path) {
                                                WorkspaceTreeRow(
                                                    entry = entry,
                                                    depth = 0,
                                                    expanded = false,
                                                    loading = false,
                                                    detail = controller.relativeLocation(entry),
                                                    target = target,
                                                    onAsk = edits::ask,
                                                    onClick = { open(entry) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "files-header") {
                        ConduitSectionHeader(
                            title = tr("Files"),
                            count = rows.size,
                            horizontalPadding = 2.dp,
                        )
                    }

                    if (rows.isEmpty()) {
                        item(key = "empty") {
                            if (controller.loading.isNotEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = ConduitColors.Accent,
                                        strokeWidth = 2.dp,
                                    )
                                }
                            } else {
                                ConduitEmptyState(
                                    icon = Icons.Rounded.FolderOpen,
                                    title = tr("Empty Folder"),
                                    description = tr("Nothing in this folder yet."),
                                )
                            }
                        }
                    } else {
                        item(key = "files-card") {
                            ConduitSettingsCard(
                                modifier = Modifier.fillMaxWidth(),
                                cornerRadius = ConduitRadius.SettingsCard,
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    rows.forEachIndexed { idx, (entry, depth) ->
                                        if (idx > 0) ConduitHairlineDivider(insetStart = 44.dp, insetEnd = 14.dp)
                                        key(entry.path) {
                                            WorkspaceTreeRow(
                                                entry = entry,
                                                depth = depth,
                                                expanded = controller.expanded.contains(entry.path),
                                                loading = controller.loading.contains(entry.path),
                                                detail = controller.detail(entry, context),
                                                target = target,
                                                onAsk = edits::ask,
                                                onClick = { open(entry) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val editor = edits.editor
    val viewing = edits.viewing
    if (editor != null) {
        WorkspaceEditorScreen(editor, edits)
    } else if (viewing != null) {
        // Drawn anew after the editor, so it reads what the host has now.
        WorkspaceFileViewer(
            api = api,
            profile = profile,
            entry = viewing.entry,
            onClose = edits::closeViewer,
            cache = cache,
            onEdit = if (viewing.target != null) edits::edit else null,
            preparingEdit = edits.preparing,
        )
    }
    WorkspaceEditDialogs(edits)

    gallery?.let { request ->
        PictureViewer(
            pictures = request.pictures,
            startIndex = request.index,
            imageLoader = imageLoader,
            onBytes = { url -> api?.imageBytes(url, profile) },
            onClose = { gallery = null },
        )
    }
}

private data class GalleryRequest(val pictures: List<Picture>, val index: Int)

private class WorkspaceController(
    private val connection: ConduitConnection,
    private val api: WorkspaceApi?,
    private val profile: String,
) {
    var roots by mutableStateOf<List<WorkspaceRootOption>>(emptyList())
        private set
    var root by mutableStateOf<String?>(null)
        private set
    /** [root] as the host names it, which its rows' paths start with: the root may be a link or `~`. */
    var realRoot by mutableStateOf<String?>(null)
        private set
    /** The last request of each folder; an earlier one's late answer is dropped. */
    private val requests = HashMap<String, Int>()
    private var recentRequest = 0
    var entries by mutableStateOf<Map<String, List<WorkspaceEntry>>>(emptyMap())
    var expanded by mutableStateOf<Set<String>>(emptySet())
        private set
    var loading by mutableStateOf<Set<String>>(emptySet())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var recent by mutableStateOf<List<WorkspaceEntry>>(emptyList())
        private set
    /** The host's plugin listed this root, so it can change it too. */
    var canChange by mutableStateOf(false)
        private set

    suspend fun start(initialPath: String?) {
        if (roots.isEmpty()) roots = loadRoots(initialPath)
        roots.firstOrNull()?.let { if (root == null) open(it.path) }
    }

    private suspend fun loadRoots(initialPath: String?): List<WorkspaceRootOption> {
        val options = ArrayList<WorkspaceRootOption>()
        val chat = initialPath?.trim()?.takeIf { it.isNotEmpty() }
        if (chat != null) options += WorkspaceRootOption(chat, tr("This chat's folder"), isChat = true)
        val projects: List<ProjectSummary> = try {
            connection.projects(profile)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (options.isEmpty()) error = message(t)
            emptyList()
        }
        projects.forEach { project ->
            val path = project.primaryPath?.trim().orEmpty()
            if (path.isEmpty()) return@forEach
            val seen = options.any { WorkspacePaths.normalized(it.path) == WorkspacePaths.normalized(path) }
            if (!seen) options += WorkspaceRootOption(path, project.title)
        }
        return options
    }

    suspend fun open(path: String) {
        if (root == path && entries[path] != null) return
        root = path
        realRoot = path
        entries = emptyMap()
        expanded = emptySet()
        error = null
        recent = emptyList()
        canChange = false
        load(path)
        loadRecent()
    }

    suspend fun refresh() {
        val scope = root ?: return
        load(scope)
        dropGone()
        // Parents first: a folder that went takes the ones inside it along.
        expanded.sortedBy { it.length }.forEach { folder ->
            if (root == scope && folder in expanded) {
                load(folder)
                dropGone()
            }
        }
        if (root == scope) loadRecent()
    }

    /** Forgets the folders no listing leads to any more, and the rows of closed ones, which are read again on opening. */
    private fun dropGone() {
        val reached = LinkedHashSet<String>()
        val waiting = ArrayDeque(listOfNotNull(root))
        while (waiting.isNotEmpty()) {
            val folder = waiting.removeFirst()
            if (reached.add(folder)) entries[folder]?.filter { it.isDirectory }?.mapTo(waiting) { it.path }
        }
        expanded = expanded.filterTo(LinkedHashSet()) { it in reached }
        entries = entries.filterKeys { it == root || it in expanded }
    }

    suspend fun toggle(entry: WorkspaceEntry) {
        if (!entry.isDirectory) return
        if (expanded.contains(entry.path)) {
            expanded = expanded - entry.path
            return
        }
        expanded = expanded + entry.path
        if (entries[entry.path] == null && !load(entry.path)) expanded = expanded - entry.path
    }

    fun collapseBelow(targetPath: String) {
        val clean = targetPath.trimEnd('/')
        if (clean == root?.trimEnd('/')) {
            expanded = emptySet()
        } else {
            expanded = expanded.filter { path ->
                val p = path.trimEnd('/')
                p == clean || clean.startsWith("$p/")
            }.toSet()
        }
    }

    fun rows(): List<Pair<WorkspaceEntry, Int>> {
        val scope = root ?: return emptyList()
        return flatten(scope, 0)
    }

    /** [trail] is the folders above, so a link back to one of them isn't opened inside itself. */
    private fun flatten(folder: String, depth: Int, trail: Set<String> = emptySet()): List<Pair<WorkspaceEntry, Int>> =
        (entries[folder] ?: emptyList()).flatMap { entry ->
            val row = listOf(entry to depth)
            if (entry.isDirectory && entry.path in expanded && entry.path !in trail) {
                row + flatten(entry.path, depth + 1, trail + entry.path)
            } else {
                row
            }
        }

    fun detail(entry: WorkspaceEntry, context: Context): String {
        if (entry.isDirectory) return ""
        val parts = ArrayList<String>()
        entry.size?.let { parts += Formatter.formatShortFileSize(context, it) }
        entry.modified?.let { parts += WorkspacePaths.dateText(it) }
        return parts.joinToString(" · ")
    }

    fun relativeLocation(entry: WorkspaceEntry): String {
        val scope = root ?: return entry.path
        val place = WorkspacePaths.relative(entry.path, scope) ?: entry.path
        val parts = listOf(place, entry.modified?.let { WorkspacePaths.dateText(it) } ?: "").filter { it.isNotEmpty() }
        return parts.joinToString(" · ")
    }

    /** Reads [folder]'s rows; false when that failed. */
    private suspend fun load(folder: String): Boolean {
        val api = api ?: run {
            error = tr("Connect to Hermes to browse its files.")
            return false
        }
        val scope = root ?: return false
        val request = (requests[folder] ?: 0) + 1
        requests[folder] = request
        loading = loading + folder
        try {
            val listing = api.list(scope, folder, profile)
            // Another root was opened, or the folder asked for again, meanwhile.
            if (root != scope || requests[folder] != request) return true
            if (folder == scope) {
                canChange = listing.fromPlugin
                realRoot = listing.path
            }
            entries = entries + (folder to listing.entries)
            error = null
            return true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (root != scope || requests[folder] != request) return true
            if (folder == scope || entries[folder] == null) error = message(t)
            return false
        } finally {
            if (requests[folder] == request) loading = loading - folder
        }
    }

    private suspend fun loadRecent() {
        val api = api ?: return
        val scope = root ?: return
        val request = ++recentRequest
        val found = try {
            api.recent(scope, profile)
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            return
        }
        if (root == scope && recentRequest == request) recent = found
    }

    private fun message(t: Throwable): String = dashboardErrorMessage(t)
}

/** Shared 2-tab glass switcher between Artifacts and Folder. */
@Composable
internal fun WorkspaceModeBar(
    selectedFolder: Boolean,
    onSelectArtifacts: () -> Unit,
    onSelectFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    ConduitGlassControl(
        modifier = modifier,
        cornerRadius = ConduitRadius.ControlCapsule,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WorkspaceModePill(
                label = tr("Artifacts"),
                icon = Icons.Rounded.CollectionsBookmark,
                selected = !selectedFolder,
                onClick = {
                    if (selectedFolder) {
                        Haptics.tap(view)
                        onSelectArtifacts()
                    }
                },
                modifier = Modifier.weight(1f),
            )
            WorkspaceModePill(
                label = tr("Folder"),
                icon = Icons.Rounded.FolderOpen,
                selected = selectedFolder,
                onClick = {
                    if (!selectedFolder) {
                        Haptics.tap(view)
                        onSelectFolder()
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun WorkspaceModePill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillShape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .clip(pillShape)
            .background(
                if (selected) ConduitColors.Accent.copy(alpha = 0.20f) else Color.Transparent,
                pillShape,
            )
            .then(
                if (selected) Modifier.border(0.5.dp, ConduitColors.Accent.copy(alpha = 0.45f), pillShape)
                else Modifier,
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(vertical = 8.dp, horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) ConduitColors.Accent else ConduitColors.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) ConduitColors.Accent else ConduitColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WorkspaceBreadcrumbBar(
    rootPath: String,
    currentPath: String,
    onTapSegment: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segments = remember(rootPath, currentPath) {
        val cleanRoot = rootPath.trimEnd('/')
        val relative = if (currentPath.startsWith(cleanRoot) && currentPath.length > cleanRoot.length) {
            currentPath.removePrefix(cleanRoot).trimStart('/').split('/').filter { it.isNotBlank() }
        } else {
            emptyList()
        }
        buildList {
            add(cleanRoot.ifEmpty { "/" } to rootPath)
            var acc = cleanRoot
            relative.forEach { seg ->
                acc = if (acc.endsWith("/")) "$acc$seg" else "$acc/$seg"
                add(seg to acc)
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segments.forEachIndexed { index, (label, path) ->
            val isLast = index == segments.lastIndex
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                ),
                color = if (isLast) ConduitColors.Accent else ConduitColors.TextSecondary,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !isLast) { onTapSegment(path) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            if (!isLast) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = ConduitColors.TextTertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

private val CODE_EXTENSIONS = setOf(
    "kt", "kts", "java", "swift", "ts", "tsx", "js", "jsx", "py", "rs", "go",
    "json", "yaml", "yml", "xml", "toml", "sh", "bash", "zsh", "css", "scss",
    "sql", "c", "cc", "cpp", "h", "hpp", "rb", "php", "dart", "gradle",
)

private fun workspaceEntryIcon(entry: WorkspaceEntry, expanded: Boolean): Pair<ImageVector, Color> {
    if (entry.isDirectory) {
        return (if (expanded) Icons.Rounded.FolderOpen else Icons.Rounded.Folder) to ConduitColors.Accent
    }
    return when (WorkspaceFileKind.forName(entry.name)) {
        WorkspaceFileKind.Picture -> Icons.Rounded.Image to ConduitColors.Voice
        WorkspaceFileKind.Page -> Icons.Rounded.Web to ConduitColors.Attention
        WorkspaceFileKind.Markdown -> Icons.Rounded.Description to ConduitColors.Aura
        WorkspaceFileKind.Text -> {
            val ext = entry.name.substringAfterLast('.', "").lowercase()
            if (ext in CODE_EXTENSIONS) {
                Icons.Rounded.Code to ConduitColors.Success
            } else {
                Icons.Rounded.Description to ConduitColors.TextSecondary
            }
        }
    }
}

/** The top bar's +, for the folder the breadcrumb ends in (iOS `actions(in:)`). */
@Composable
private fun WorkspaceAddButton(onCreate: (isDirectory: Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ConduitCapsuleIconButton(
            icon = Icons.Rounded.Add,
            contentDescription = tr("Add to Folder"),
            onClick = { open = true },
        )
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(tr("New Folder")) }, onClick = { open = false; onCreate(true) })
            DropdownMenuItem(text = { Text(tr("New File")) }, onClick = { open = false; onCreate(false) })
        }
    }
}

/** Opens on a tap. With a [target], a long press or the ⋯ button offers Rename and Delete. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceTreeRow(
    entry: WorkspaceEntry,
    depth: Int,
    expanded: Boolean,
    loading: Boolean,
    detail: String,
    target: WorkspaceTarget?,
    onAsk: (WorkspaceDialog) -> Unit,
    onClick: () -> Unit,
) {
    val (icon, tint) = workspaceEntryIcon(entry, expanded)
    val view = LocalView.current
    val changes = target?.takeIf { it.canChange(entry) }
    // The questions are made when the menu opens, so a refresh under it can't point them at another file.
    fun questions(): List<Pair<String, WorkspaceDialog>> = changes?.let {
        listOf(tr("Rename") to WorkspaceDialog.Rename(it, entry), tr("Delete") to WorkspaceDialog.Delete(it, entry))
    }.orEmpty()
    var menu by remember { mutableStateOf<List<Pair<String, WorkspaceDialog>>>(emptyList()) }
    val indent = (14 + depth * 18).dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClickLabel = changes?.let { tr("More") },
                onLongClick = changes?.let {
                    {
                        Haptics.longPress(view)
                        menu = questions()
                    }
                },
            )
            .semantics {
                customActions = questions().map { (label, question) ->
                    CustomAccessibilityAction(label) { onAsk(question); true }
                }
            }
            .padding(start = indent, end = if (changes == null) 12.dp else 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (entry.isDirectory) {
            Icon(
                imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Spacer(Modifier.width(18.dp))
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.name,
                color = ConduitColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    color = ConduitColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = ConduitColors.Accent,
                strokeWidth = 1.5.dp,
            )
        }
        if (changes != null) {
            Box {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { menu = questions() }
                        .semantics { contentDescription = tr("More") + ", " + entry.name },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.MoreHoriz, null, Modifier.size(18.dp), tint = ConduitColors.TextSecondary)
                }
                ConduitDropdownMenu(expanded = menu.isNotEmpty(), onDismissRequest = { menu = emptyList() }) {
                    menu.forEach { (label, question) ->
                        DropdownMenuItem(
                            text = {
                                Text(label, color = if (question is WorkspaceDialog.Delete) ConduitColors.Destructive else Color.Unspecified)
                            },
                            onClick = {
                                menu = emptyList()
                                onAsk(question)
                            },
                        )
                    }
                }
            }
        }
    }
}
