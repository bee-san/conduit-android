package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.conduit.android.data.FeedLooks
import app.conduit.android.data.FeedOrder
import app.conduit.android.data.FeedRow
import app.conduit.android.data.FeedSections
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.rememberReduceMotion
import kotlin.math.min
import kotlinx.coroutines.launch

/**
 * Puts the Inbox in the reader's order: pinned feeds, folders, the feeds inside a folder and the
 * feeds in none, each dragged by its handle. [sections] is the list as the Inbox shows it.
 * Muted feeds aren't here; they stay at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReorderFeedsSheet(
    sections: FeedSections,
    looks: FeedLooks,
    order: FeedOrder,
    onOrder: (FeedOrder) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConduitColors.Background,
    ) {
        ReorderFeedsContent(sections, looks, order, onOrder)
    }
}

/** What the sheet holds, apart so a test can draw it without the sheet's window. */
@Composable
internal fun ReorderFeedsContent(
    sections: FeedSections,
    looks: FeedLooks,
    order: FeedOrder,
    onOrder: (FeedOrder) -> Unit,
) {
    val view = LocalView.current
    val scroll = rememberScrollState()
    val viewport = remember(scroll) { ReorderViewport(scroll) }
    val folders = sections.groups.associateBy { it.first.lowercase() }
    val open = remember(scroll) { OpenFolder(scroll) }
    // The folder whose feeds show, by its name in lower case. It outlives a fold or unfold.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = opened in folders) { opened = null }
    val scope = rememberCoroutineScope()

    fun toggle(folder: String) {
        // A second finger must not shut a folder from under a drag.
        if (open.dragging || open.draggingFeed) return
        val previous = opened
        val names = folders.keys.toList()
        // A folder closing above takes its feeds with it: scroll by as much, so this one stays put.
        if (previous != null && previous != folder && previous in names && names.indexOf(previous) < names.indexOf(folder)) {
            open.scrollBack(open.heights[previous] ?: 0f)
        }
        opened = folder.takeIf { it != previous }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // Full height with folders, so opening one grows downwards instead of moving the sheet.
            .then(if (folders.isEmpty()) Modifier else Modifier.fillMaxHeight())
            .navigationBarsPadding()
            .then(viewport.modifier())
            .verticalScroll(scroll)
            .padding(bottom = 24.dp),
    ) {
        Text(
            tr("Reorder"),
            color = ConduitColors.TextPrimary,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp)
                .semantics { heading() },
        )
        if (folders.isNotEmpty()) {
            Text(
                tr("Drag to reorder. Tap a folder to arrange its feeds."),
                color = ConduitColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal),
            )
        }

        if (sections.pinned.isNotEmpty()) {
            ConduitSectionHeader(tr("Pinned"))
            FeedCard(sections.pinned, looks, viewport) { onOrder(order.pinnedMoved(it)) }
        }
        if (folders.isNotEmpty()) {
            Gap(open.gapAbove)
            ConduitSectionHeader(tr("Folders"))
            ListCard {
                ReorderList(
                    keys = folders.keys.toList(),
                    viewport = viewport,
                    onMoved = { onOrder(order.foldersMoved(it)) },
                    onDragStart = { dragged ->
                        // Folders are dragged closed. The height they give up is made good, above or
                        // below the dragged one, so it stays under the finger.
                        val names = folders.keys.toList()
                        val was = opened?.takeIf { it in names }
                        open.start(was, above = was != null && names.indexOf(was) < names.indexOf(dragged))
                        opened = null
                    },
                    onDragEnd = { dropped ->
                        val (was, at) = open.end()
                        if (!dropped) {
                            opened = was
                            // An open folder's feeds are back after the next frame, and the place with them.
                            scope.launch {
                                withFrameNanos {}
                                scroll.scrollTo(at)
                            }
                        }
                    },
                    below = { id ->
                        val feeds = folders[id]?.second
                        if (feeds != null && opened == id) {
                            FolderFeeds(
                                feeds,
                                looks,
                                viewport,
                                Modifier.onSizeChanged { open.heights[id] = it.height.toFloat() },
                                onDragging = { open.draggingFeed = it },
                            ) { onOrder(order.insideMoved(id, it)) }
                        }
                    },
                ) { id, index, handle ->
                    val (name, feeds) = folders[id] ?: return@ReorderList
                    if (index > 0) ConduitHairlineDivider()
                    FolderRow(name, feeds.size, opened == id, handle, Modifier.testTag("reorder.folder.$id")) { toggle(id) }
                }
            }
            Gap(open.gapBelow)
        }
        if (sections.loose.isNotEmpty()) {
            ConduitSectionHeader(tr("Feeds"))
            FeedCard(sections.loose, looks, viewport) { onOrder(order.insideMoved(FeedOrder.LOOSE, it)) }
        }
        if (!order.isAutomatic) {
            TextButton(
                onClick = { Haptics.selection(view); onOrder(FeedOrder()) },
                modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
            ) { Text(tr("Reset to automatic order"), color = ConduitColors.Accent) }
        }
    }
}

/** What the folder list remembers to keep a row in place as feeds come and go around it. */
private class OpenFolder(private val scroll: ScrollState) {
    /** Each open folder's feeds, in px. */
    val heights = mutableMapOf<String, Float>()
    var gapAbove by mutableFloatStateOf(0f)
        private set
    var gapBelow by mutableFloatStateOf(0f)
        private set
    var dragging = false
        private set
    var draggingFeed = false
    private var was: String? = null
    private var at = 0

    /** Scrolls back by up to [px], and returns what there was no room to scroll. */
    fun scrollBack(px: Float): Float {
        val by = min(px, scroll.value.toFloat())
        scroll.dispatchRawDelta(-by)
        return px - by
    }

    fun start(folder: String?, above: Boolean) {
        dragging = true
        was = folder
        at = scroll.value
        val height = folder?.let { heights[it] } ?: return
        if (above) gapAbove = scrollBack(height) else gapBelow = height
    }

    /** The folder that was open when the drag began, and where the list was scrolled to. */
    fun end(): Pair<String?, Int> {
        dragging = false
        gapAbove = 0f
        gapBelow = 0f
        return (was to at).also { was = null }
    }
}

@Composable
private fun Gap(px: Float) {
    if (px > 0f) Spacer(Modifier.height(with(LocalDensity.current) { px.toDp() }))
}

@Composable
private fun ListCard(content: @Composable () -> Unit) {
    ConduitSettingsCard(Modifier.fillMaxWidth().padding(horizontal = ConduitSpacing.ScreenHorizontal)) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun FeedCard(rows: List<FeedRow>, looks: FeedLooks, viewport: ReorderViewport, onMoved: (List<String>) -> Unit) {
    ListCard { FeedList(rows, looks, viewport, onMoved = onMoved) }
}

/** An open folder's feeds, set in from its row and on a shade of their own. */
@Composable
private fun FolderFeeds(
    rows: List<FeedRow>,
    looks: FeedLooks,
    viewport: ReorderViewport,
    modifier: Modifier,
    onDragging: (Boolean) -> Unit,
    onMoved: (List<String>) -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    // Faded in only: the rows are placed at once, as the drag and the scroll are measured by them.
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, ConduitMotion.easeSpec(reduceMotion)) }
    Column(
        modifier
            .fillMaxWidth()
            .background(ConduitColors.overlay(0.04f))
            .graphicsLayer { alpha = shown.value },
    ) {
        FeedList(rows, looks, viewport, indent = FOLDER_INDENT, dividedAbove = true, onDragging = onDragging, onMoved = onMoved)
    }
}

@Composable
private fun FeedList(
    rows: List<FeedRow>,
    looks: FeedLooks,
    viewport: ReorderViewport,
    indent: Dp = 0.dp,
    dividedAbove: Boolean = false,
    onDragging: (Boolean) -> Unit = {},
    onMoved: (List<String>) -> Unit,
) {
    val byKey = rows.associateBy { it.key }
    ReorderList(
        keys = rows.map { it.key },
        viewport = viewport,
        onMoved = onMoved,
        onDragStart = { onDragging(true) },
        onDragEnd = { onDragging(false) },
    ) { id, index, handle ->
        val row = byKey[id] ?: return@ReorderList
        if (index > 0 || dividedAbove) ConduitHairlineDivider(insetStart = 58.dp + indent)
        ReorderRow(
            name = row.feed.name,
            // Two profiles may each have a "Backups": say whose, as the Inbox does.
            detail = row.source.label,
            handle = handle,
            modifier = Modifier.testTag("reorder.feed.$id").padding(start = indent),
            mark = { FeedMarkCircle(looks.of(row.feed), size = 32.dp) },
        )
    }
}

/** A folder: tapping it shows or hides its feeds, and its handle moves it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderRow(
    name: String,
    count: Int,
    open: Boolean,
    handle: ReorderRowHandle?,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClickLabel = if (open) tr("Close") else tr("Open"), onClick = onToggle)
                .semantics { stateDescription = if (open) tr("Expanded") else tr("Collapsed") }
                .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (open) ConduitIcons.ChevronDown else ConduitIcons.ChevronRight,
                null,
                Modifier.size(18.dp),
                tint = ConduitColors.TextSecondary,
            )
            Spacer(Modifier.width(8.dp))
            Icon(ConduitIcons.Folder, tr("Folder"), Modifier.size(20.dp), tint = ConduitColors.TextSecondary)
            Spacer(Modifier.width(12.dp))
            // The count drops under the name when both don't fit on a line.
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ConduitColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val spoken = if (count == 1) tr("1 feed") else trf("%s feeds", count)
                Text(
                    "$count",
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                    modifier = Modifier.semantics { contentDescription = spoken },
                )
            }
        }
        if (handle != null) ReorderHandle(name, handle)
    }
}

/** One feed: its mark and name, then the handle that moves it. */
@Composable
private fun ReorderRow(
    name: String,
    handle: ReorderRowHandle?,
    mark: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).heightIn(min = 56.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            mark()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ConduitColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                }
            }
        }
        if (handle != null) ReorderHandle(listOfNotNull(name, detail).joinToString(", "), handle)
    }
}

private val FOLDER_INDENT = 22.dp
