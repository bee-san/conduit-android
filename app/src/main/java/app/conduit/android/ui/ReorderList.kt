package app.conduit.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.conduit.android.data.tr
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.conduitMenuItemColors
import app.conduit.android.ui.theme.rememberReduceMotion
import kotlinx.coroutines.flow.first
import kotlin.math.abs

/** Where the rows of one list go while one of them is dragged; heights and offsets in px. */
internal object ReorderDrag {
    private fun top(heights: List<Float>, index: Int): Float {
        var sum = 0f
        for (i in 0 until index) sum += heights[i]
        return sum
    }

    /** [dy] held inside the list: the dragged row can't leave its own. */
    fun clamp(heights: List<Float>, from: Int, dy: Float): Float {
        val above = top(heights, from)
        val below = heights.sum() - above - heights[from]
        return dy.coerceIn(-above, below)
    }

    /** Where the row at [from] lands: past each neighbour whose middle its leading edge crossed. */
    fun target(heights: List<Float>, from: Int, dy: Float): Int {
        val start = top(heights, from) + dy
        val end = start + heights[from]
        var to = from
        for (i in heights.indices) {
            val middle = top(heights, i) + heights[i] / 2
            if (i > from && end > middle) to++
            if (i < from && start < middle) to--
        }
        return to
    }

    /** How far the row at [index] steps aside to make room. */
    fun shift(heights: List<Float>, from: Int, to: Int, index: Int): Float = when {
        index in (from + 1)..to -> -heights[from]
        index in to until from -> heights[from]
        else -> 0f
    }

    fun <T> moved(items: List<T>, from: Int, to: Int): List<T> = items.toMutableList().apply { add(to, removeAt(from)) }
}

/** The scrolling column a list sits in, so a drag near its top or bottom scrolls it. */
@Stable
internal class ReorderViewport(val scroll: ScrollState) {
    var top = 0f
        private set
    var bottom = 0f
        private set

    /** Goes before `verticalScroll`, to measure what is seen rather than what there is. */
    fun modifier(): Modifier = Modifier.onGloballyPositioned {
        val bounds = it.boundsInRoot()
        top = bounds.top
        bottom = bounds.bottom
    }

    /** Px a second for a finger at [y]: nothing in the middle or with nowhere to scroll, faster the nearer an edge. */
    fun speed(y: Float, zone: Float, most: Float): Float {
        if (bottom - top <= 2 * zone) return 0f
        val up = if (scroll.canScrollBackward) ((top + zone - y) / zone).coerceIn(0f, 1f) else 0f
        val down = if (scroll.canScrollForward) ((y - (bottom - zone)) / zone).coerceIn(0f, 1f) else 0f
        return (down - up) * most
    }
}

private class ReorderState {
    var held by mutableStateOf<String?>(null)
    /** The list as it was picked up: a list that changes underneath ends the drag. */
    var list by mutableStateOf(emptyList<String>())
    var dy by mutableFloatStateOf(0f)
    /** Where the finger is, and where it picked the row up. */
    var finger by mutableFloatStateOf(0f)
    var began = 0f
    val heights = mutableStateMapOf<String, Float>()

    fun heightsOf(keys: List<String>) = keys.map { heights[it] ?: 0f }
}

/** What a row's handle can do; [drag] takes each step of the finger's movement, in px. */
internal class ReorderRowHandle(
    val index: Int,
    val count: Int,
    val start: (fingerY: Float) -> Unit,
    val drag: (dy: Float) -> Unit,
    val drop: () -> Unit,
    val cancel: () -> Unit,
    val moveTo: (Int) -> Unit,
)

/**
 * A short list put in order by dragging each row's handle. [row] draws one entry, with a
 * [ReorderHandle] when it is given one; a list of one has nothing to order. [onMoved] gets the
 * whole list once, when the row is dropped or moved from the handle's menu.
 *
 * [below] draws what an entry holds under its row. It travels with the row but isn't measured, so
 * the caller closes it in [onDragStart] and the rows are dragged by their own heights alone.
 * [onDragEnd] says whether the row was dropped, rather than the drag being given up.
 */
@Composable
internal fun ReorderList(
    keys: List<String>,
    viewport: ReorderViewport,
    onMoved: (List<String>) -> Unit,
    onDragStart: (key: String) -> Unit = {},
    onDragEnd: (dropped: Boolean) -> Unit = {},
    below: @Composable (key: String) -> Unit = {},
    row: @Composable (key: String, index: Int, handle: ReorderRowHandle?) -> Unit,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val state = remember { ReorderState() }
    // What was just dropped, shown until the saved order comes back.
    var dropped by remember(keys) { mutableStateOf<List<String>?>(null) }
    val shown = dropped ?: keys
    val current by rememberUpdatedState(shown)
    val moved by rememberUpdatedState(onMoved)
    val show by rememberUpdatedState<(List<String>) -> Unit>({ dropped = it })

    val held = state.held?.takeIf { state.list == shown }
    // A list that changes underneath ends the drag there and then, not when the finger lifts.
    if (state.held != null && held == null) {
        SideEffect {
            state.held = null
            onDragEnd(false)
        }
    }
    val heights = state.heightsOf(shown)
    val from = held?.let { shown.indexOf(it) } ?: -1
    val dy = if (from < 0) 0f else ReorderDrag.clamp(heights, from, state.dy)
    val to = if (from < 0) -1 else ReorderDrag.target(heights, from, dy)

    fun commit(at: Int, next: Int) {
        if (at == next) return
        val order = ReorderDrag.moved(current, at, next)
        show(order)
        moved(order)
    }

    val zone = with(LocalDensity.current) { 64.dp.toPx() }
    val slop = LocalViewConfiguration.current.touchSlop
    val most = with(LocalDensity.current) { 640.dp.toPx() }
    LaunchedEffect(held) {
        val at = state.list.indexOf(held ?: return@LaunchedEffect)
        if (at < 0) return@LaunchedEffect
        // Only as far as the row has left to go: a short list doesn't scroll the sheet away.
        fun room(seconds: Float): Float {
            val sizes = state.heightsOf(state.list)
            val speed = viewport.speed(state.finger, zone, most)
            // Only towards the way the finger has gone: a row picked up near an edge and dragged away stays put.
            val towards = if (speed < 0) state.finger < state.began - slop else state.finger > state.began + slop
            val by = if (towards) speed * seconds else 0f
            return ReorderDrag.clamp(sizes, at, state.dy + by) - ReorderDrag.clamp(sizes, at, state.dy)
        }
        while (true) {
            // Frames are asked for only while there is scrolling to do.
            snapshotFlow { room(1f) != 0f }.first { it }
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val by = room((now - last) / 1_000_000_000f)
                last = now
                if (by != 0f) state.dy += viewport.scroll.scrollBy(by)
                if (room(1f) == 0f) break
            }
        }
    }

    Column {
        shown.forEachIndexed { index, rowKey ->
            key(rowKey) {
                val lifted = rowKey == held
                val aside by animateFloatAsState(
                    targetValue = if (from < 0 || lifted) 0f else ReorderDrag.shift(heights, from, to, index),
                    animationSpec = if (from < 0) snap() else ConduitMotion.easeSpec(reduceMotion),
                    label = "reorderAside",
                )
                val handle = if (shown.size < 2) {
                    null
                } else {
                    ReorderRowHandle(
                        index = index,
                        count = shown.size,
                        start = { fingerY ->
                            if (state.held == null) {
                                state.list = current
                                state.dy = 0f
                                state.finger = fingerY
                                state.began = fingerY
                                state.held = rowKey
                                Haptics.longPress(view)
                                onDragStart(rowKey)
                            }
                        },
                        drag = { total ->
                            if (state.held == rowKey) {
                                state.finger += total
                                state.dy += total
                            }
                        },
                        drop = {
                            if (state.held == rowKey) {
                                state.held = null
                                val at = current.indexOf(rowKey)
                                val unchanged = state.list == current && at >= 0
                                if (unchanged) {
                                    val sizes = state.heightsOf(current)
                                    Haptics.selection(view)
                                    commit(at, ReorderDrag.target(sizes, at, ReorderDrag.clamp(sizes, at, state.dy)))
                                }
                                onDragEnd(unchanged)
                            }
                        },
                        cancel = {
                            if (state.held == rowKey) {
                                state.held = null
                                onDragEnd(false)
                            }
                        },
                        moveTo = { next ->
                            val at = current.indexOf(rowKey)
                            if (at >= 0) {
                                Haptics.selection(view)
                                commit(at, next.coerceIn(0, current.lastIndex))
                            }
                        },
                    )
                }
                Column(
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            // With nothing held the rows are where the order puts them: an offset still
                            // on its way to zero would draw the drop's first frame twice over.
                            translationY = when {
                                lifted -> dy
                                from < 0 -> 0f
                                else -> aside
                            }
                            shadowElevation = if (lifted) 8.dp.toPx() else 0f
                        }
                        // Solid, and lighter than the card, so the rows passing under it don't show through.
                        .then(if (lifted) Modifier.background(ConduitColors.ComposerSurface).background(ConduitColors.overlay(0.08f)) else Modifier),
                ) {
                    Box(Modifier.onSizeChanged { state.heights[rowKey] = it.height.toFloat() }) { row(rowKey, index, handle) }
                    below(rowKey)
                }
            }
        }
    }
}

private class Move(val label: String, val to: Int)

/** The moves that would change something for the entry at [index] of [count]. */
private fun moves(index: Int, count: Int): List<Move> = listOfNotNull(
    Move(tr("Move to top"), 0).takeIf { index > 0 },
    Move(tr("Move up"), index - 1).takeIf { index > 0 },
    Move(tr("Move down"), index + 1).takeIf { index < count - 1 },
    Move(tr("Move to bottom"), count - 1).takeIf { index < count - 1 },
)

/**
 * Drag it to move the row, or tap it for the same moves as a menu. A screen reader reads [name]
 * and offers the moves as actions.
 */
@Composable
internal fun ReorderHandle(name: String, handle: ReorderRowHandle) {
    var menu by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latest by rememberUpdatedState(handle)
    val available = moves(handle.index, handle.count)
    Box {
        Box(
            modifier = Modifier
                .size(48.dp)
                .onGloballyPositioned { place = it }
                // A keyboard or screen reader opens the menu here; a finger is handled below.
                .clickable(role = Role.Button, onClickLabel = tr("Reorder")) { menu = true }
                .semantics(mergeDescendants = true) {
                    contentDescription = name
                    customActions = available.map { move ->
                        CustomAccessibilityAction(move.label) { latest.moveTo(move.to); true }
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        // Taken at once, so the list and the sheet around it stay put.
                        down.consume()
                        var total = 0f
                        var dragging = false
                        var finished = false
                        try {
                            finished = drag(down.id) { change ->
                                val step = change.positionChange().y
                                change.consume()
                                total += step
                                if (dragging) {
                                    latest.drag(step)
                                } else if (abs(total) > viewConfiguration.touchSlop) {
                                    dragging = true
                                    val y = place?.takeIf { it.isAttached }?.positionInRoot()?.y ?: 0f
                                    latest.start(y + down.position.y)
                                    latest.drag(total)
                                }
                            }
                            if (finished) {
                                if (dragging) latest.drop() else menu = true
                            }
                        } finally {
                            if (dragging && !finished) latest.cancel()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.DragHandle, null, tint = ConduitColors.TextSecondary)
        }
        ConduitDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            available.forEach { move ->
                DropdownMenuItem(
                    text = { Text(move.label) },
                    colors = conduitMenuItemColors(),
                    onClick = {
                        menu = false
                        latest.moveTo(move.to)
                    },
                )
            }
        }
    }
}
