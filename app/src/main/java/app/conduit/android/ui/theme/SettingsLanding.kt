package app.conduit.android.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Where Settings search lands on the page it opens (iOS `SettingsLanding`): the first of
 * [titles] the page draws. The setting's own title comes first, then the card around it.
 */
class SettingsLanding(val titles: List<String>) {
    internal val drawn = mutableSetOf<String>()
    private var claimed = false

    /** The title landed on, once the page has drawn one of [titles]. */
    var target by mutableStateOf<String?>(null)
        private set

    /** True for the one view that takes the landing: a title drawn twice is marked once. */
    internal fun claim(title: String): Boolean = (title == target && !claimed).also { if (it) claimed = true }

    /**
     * Looks for the setting on the page behind [list]. A page that asks Hermes first draws its
     * rows a moment later, so a fallback is taken only once the setting had time to arrive.
     */
    internal suspend fun land(list: LazyListState) {
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
        repeat(LOOKS) { look ->
            val reachable = if (look < LOOKS_FOR_SETTING) titles.take(1) else titles
            target = reachable.firstOrNull { list.show(it) }
            if (target != null) return
            delay(LOOK_INTERVAL_MS)
        }
    }

    /** Scrolls to the item that draws [title]. A lazy list draws only what is on screen, so it goes screen by screen, all within one frame. */
    private suspend fun LazyListState.show(title: String): Boolean {
        val startIndex = firstVisibleItemIndex
        val startOffset = firstVisibleItemScrollOffset
        var index = 0
        while (index < layoutInfo.totalItemsCount) {
            scrollToItem(index)
            if (title in drawn) return true
            index = (layoutInfo.visibleItemsInfo.lastOrNull() ?: break).index + 1
        }
        scrollToItem(startIndex, startOffset)
        return false
    }

    companion object {
        private const val LOOK_INTERVAL_MS = 500L
        private const val LOOKS_FOR_SETTING = 2
        private const val LOOKS = 8

        private var pending: SettingsLanding? = null

        /** The next settings page to open lands on [titles]; none leaves it as it opens. */
        fun request(titles: List<String>) {
            pending = if (titles.isEmpty()) null else SettingsLanding(titles)
        }

        /** Whether the page about to open lands on [title], for a page that has to show another tab for it. */
        internal fun isHeadedFor(title: String): Boolean = title in pending?.titles.orEmpty()

        internal fun take(): SettingsLanding? = pending.also { pending = null }
    }
}

internal val LocalSettingsLanding = staticCompositionLocalOf<SettingsLanding?> { null }

private const val MARK_DURATION_MS = 2_400L

/**
 * Makes a heading or row something Settings search can land on, by its [title] as shown: scrolled
 * into view, focused so TalkBack reads it, and marked for a moment. `tools/ci/settings_search_index.py`
 * lists the components that call this. On a clickable row it goes right after `clickable`, so
 * Enter still presses the row. Plain text needs a [markOutset], or the mark touches the letters.
 */
@Composable
internal fun Modifier.settingsSearchAnchor(title: String, markOutset: Dp = 0.dp): Modifier {
    val landing = LocalSettingsLanding.current
    if (landing == null || title !in landing.titles) return this

    val intoView = remember { BringIntoViewRequester() }
    val focus = remember { FocusRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var marked by remember { mutableStateOf(false) }
    // What the row belongs to stays in view with it: its card under a heading, its control under a label.
    val margin = with(LocalDensity.current) { 160.dp.toPx() }
    val accent = ConduitColors.Accent
    val strength by animateFloatAsState(
        targetValue = if (marked) 1f else 0f,
        animationSpec = ConduitMotion.easeSpec(rememberReduceMotion()),
        label = "settingsLanding",
    )

    DisposableEffect(landing, title) {
        landing.drawn += title
        onDispose { landing.drawn -= title }
    }
    LaunchedEffect(landing.target) {
        if (!landing.claim(title)) return@LaunchedEffect
        marked = true
        focus.requestFocus()
        intoView.bringIntoView(Rect(0f, -margin, size.width.toFloat(), size.height + margin))
        delay(MARK_DURATION_MS)
        marked = false
    }

    return this
        .onSizeChanged { size = it }
        .bringIntoViewRequester(intoView)
        .focusRequester(focus)
        .focusable()
        .semantics(mergeDescendants = true) {}
        .drawWithContent {
            drawContent()
            val outset = markOutset.toPx()
            val topLeft = Offset(-outset, -outset)
            val area = Size(this.size.width + 2 * outset, this.size.height + 2 * outset)
            val corner = CornerRadius(12.dp.toPx())
            drawRoundRect(accent.copy(alpha = 0.10f * strength), topLeft, area, corner)
            drawRoundRect(accent.copy(alpha = strength), topLeft, area, corner, Stroke(2.dp.toPx()))
        }
}

/** The name over a control that isn't a row of its own (a segmented bar, chips, a word list), found by Settings search. */
@Composable
internal fun SettingsRowTitle(title: String, modifier: Modifier = Modifier.fillMaxWidth()) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = ConduitColors.TextPrimary,
        modifier = modifier.settingsSearchAnchor(title, markOutset = 6.dp),
    )
}
