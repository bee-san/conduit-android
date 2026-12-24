package app.conduit.android.ui

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.formattingLocale
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.SessionControlSnapshot
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.conduitMenuItemColors
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

/**
 * Above the composer: the chat's standing goal, loop and heartbeat, each with a menu to pause, resume or
 * end it (iOS `SessionControlDock`). They are set with `/goal` and `/loop`, which Hermes runs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionControlDock(controls: SessionControls, connected: Boolean, modifier: Modifier = Modifier) {
    val state by controls.state.collectAsStateWithLifecycle()
    val snapshot = state.snapshot
    val notice = state.notice
    var confirming by rememberSaveable(controls) { mutableStateOf<SessionControlAction?>(null) }
    // Ending one can't be undone, so those ask first.
    val pick = { action: SessionControlAction -> if (endWords(action) != null) confirming = action else controls.run(action) }

    LaunchedEffect(notice) {
        if (notice?.failed == false) {
            delay(NOTICE_MS)
            controls.dismissNotice()
        }
    }
    confirming?.let { action ->
        val (title, message, button) = endWords(action) ?: return@let
        ConfirmationDialog(
            title = title,
            message = message,
            confirmLabel = button,
            isDestructive = true,
            onConfirm = { confirming = null; controls.run(action) },
            onDismiss = { confirming = null },
        )
    }
    if (snapshot.isEmpty && notice == null) return
    val windowHeight = LocalWindowInfo.current.containerDpSize.height
    val typing = WindowInsets.isImeVisible
    // The keyboard of a phone on its side leaves room for the composer only.
    if (typing && windowHeight < 480.dp) return

    // The rest scrolls: all rows over an open keyboard would leave no room for the chat and the composer.
    val scroll = rememberScrollState()
    ClampedFontScale {
        Column(
            modifier = modifier
                .heightIn(max = windowHeight * if (typing) 0.2f else 0.45f)
                .conduitSoftEdgeFade(
                    top = if (scroll.canScrollBackward) 16.dp else 0.dp,
                    bottom = if (scroll.canScrollForward) 16.dp else 0.dp,
                )
                .verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            snapshot.goal?.let { goal ->
                ControlRow(
                    icon = if (goal.isDone) Icons.Rounded.Verified else Icons.Rounded.TrackChanges,
                    caption = goalCaption(goal),
                    text = goal.title,
                    detail = goal.subgoals.takeIf { it.isNotEmpty() }?.let { trf("Also: %s", it.joinToString("; ")) },
                    paused = goal.isPaused,
                    working = state.working,
                    connected = connected,
                    menu = goalMenu(goal, controls, pick),
                )
            }
            snapshot.loop?.let { loop ->
                ControlRow(
                    icon = Icons.Rounded.Repeat,
                    caption = loopCaption(loop),
                    text = loop.prompt,
                    detail = loop.until.takeIf { it.isNotBlank() }?.let { trf("Until %s", it) },
                    paused = loop.isPaused,
                    working = state.working,
                    connected = connected,
                    menu = listOf(
                        if (loop.isPaused) MenuEntry(tr("Resume Loop"), Icons.Rounded.PlayCircle) { pick(SessionControlAction.LoopResume) }
                        else MenuEntry(tr("Pause Loop"), Icons.Rounded.PauseCircle) { pick(SessionControlAction.LoopPause) },
                        MenuEntry(tr("Stop Loop"), Icons.Rounded.StopCircle, destructive = true) { pick(SessionControlAction.LoopStop) },
                    ),
                )
            }
            snapshot.heartbeat?.let { heartbeat ->
                ControlRow(
                    icon = Icons.Rounded.MonitorHeart,
                    caption = heartbeatCaption(heartbeat),
                    text = heartbeat.prompt,
                    detail = null,
                    paused = heartbeat.isPaused,
                    working = state.working,
                    connected = connected,
                    menu = listOf(
                        if (heartbeat.isPaused) MenuEntry(tr("Resume Heartbeat"), Icons.Rounded.PlayCircle) { pick(SessionControlAction.HeartbeatResume) }
                        else MenuEntry(tr("Pause Heartbeat"), Icons.Rounded.PauseCircle) { pick(SessionControlAction.HeartbeatPause) },
                        MenuEntry(tr("Clear Heartbeat"), Icons.Rounded.Cancel, destructive = true) { pick(SessionControlAction.HeartbeatClear) },
                    ),
                )
            }
            if (notice != null) NoticeLine(notice)
        }
    }
}

/** One line of a row's menu; with [entries] it opens those in its place. */
private class MenuEntry(
    val label: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val entries: List<MenuEntry> = emptyList(),
    val onPick: () -> Unit = {},
)

private fun goalMenu(
    goal: SessionControlSnapshot.Goal,
    controls: SessionControls,
    pick: (SessionControlAction) -> Unit,
): List<MenuEntry> = listOfNotNull(
    when {
        goal.isDone -> null
        goal.isPaused -> MenuEntry(tr("Resume Goal"), Icons.Rounded.PlayCircle) { pick(SessionControlAction.GoalResume) }
        else -> MenuEntry(tr("Pause Goal"), Icons.Rounded.PauseCircle) { pick(SessionControlAction.GoalPause) }
    },
    MenuEntry(
        label = tr("Remove a Criterion"),
        icon = ConduitIcons.MinusCircle,
        entries = goal.subgoals.mapIndexed { index, criterion ->
            MenuEntry(criterion, destructive = true) { controls.removeCriterion(index, criterion) }
        } + MenuEntry(tr("Remove All"), Icons.Rounded.Cancel, destructive = true) { pick(SessionControlAction.SubgoalClear) },
    ).takeIf { goal.subgoals.isNotEmpty() },
    MenuEntry(tr("Clear Goal"), Icons.Rounded.Cancel, destructive = true) { pick(SessionControlAction.GoalClear) },
)

@Composable
private fun ControlRow(
    icon: ImageVector,
    caption: String,
    text: String,
    detail: String?,
    paused: Boolean,
    working: Boolean,
    connected: Boolean,
    menu: List<MenuEntry>,
) {
    ConduitGlassControl(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (paused) ConduitColors.TextSecondary else ConduitColors.Accent,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f).padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextSecondary,
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (paused) ConduitColors.TextSecondary else ConduitColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelMedium,
                        color = ConduitColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (working) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp).semantics { contentDescription = tr("Working…") },
                        strokeWidth = 2.dp,
                        color = ConduitColors.TextSecondary,
                    )
                }
            } else {
                ControlMenu(label = trf("%s options", caption), enabled = connected, menu = menu)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlMenu(label: String, enabled: Boolean, menu: List<MenuEntry>) {
    var open by remember { mutableStateOf(false) }
    var inner by remember(open) { mutableStateOf<List<MenuEntry>?>(null) }
    Box {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
        ) {
            IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.size(44.dp)) {
                Icon(
                    ConduitIcons.Ellipsis,
                    contentDescription = label,
                    tint = ConduitColors.TextSecondary.copy(alpha = if (enabled) 1f else 0.38f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (inner ?: menu).forEach { entry ->
                DropdownMenuItem(
                    text = { Text(entry.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = entry.icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(18.dp)) } },
                    trailingIcon = if (entry.entries.isEmpty()) null else {
                        { Icon(ConduitIcons.Disclosure, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    },
                    colors = conduitMenuItemColors(entry.destructive),
                    onClick = {
                        if (entry.entries.isEmpty()) {
                            open = false
                            entry.onPick()
                        } else {
                            inner = entry.entries
                        }
                    },
                )
            }
        }
    }
}

/** What Hermes said about the last action, or why it didn't go. */
@Composable
private fun NoticeLine(notice: SessionControls.Notice) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (notice.failed) {
            Icon(
                ConduitIcons.WarningTriangle,
                contentDescription = null,
                tint = ConduitColors.Attention,
                modifier = Modifier.padding(top = 2.dp).size(14.dp),
            )
        }
        Text(
            text = notice.text,
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
            // Hermes repeats the goal in its answer, however long it is.
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

internal fun goalCaption(goal: SessionControlSnapshot.Goal): String = when {
    goal.isDone -> tr("Goal met")
    goal.isPaused -> tr("Goal · paused")
    goal.maxTurns > 0 -> trf("Goal · turn %s of %s", goal.turnsUsed, goal.maxTurns)
    else -> tr("Goal")
}

internal fun loopCaption(loop: SessionControlSnapshot.Loop): String {
    val every = everyText(loop.intervalSeconds.takeIf { it > 0 } ?: loop.currentDelay)
    val runs = loop.times.takeIf { it > 0 } ?: loop.maxTicks
    return when {
        loop.isPaused -> tr("Loop · paused")
        loop.deferredByGoal -> tr("Loop · waiting for the goal")
        runs > 0 -> trf("Loop · %s · run %s of %s", every, loop.runs, runs)
        else -> trf("Loop · %s", every)
    }
}

internal fun heartbeatCaption(heartbeat: SessionControlSnapshot.Heartbeat): String =
    if (heartbeat.isPaused) tr("Heartbeat · paused") else trf("Heartbeat · %s", everyText(heartbeat.intervalSeconds))

/** "every 5 min", "every 1 hr, 30 min": the two largest units, seconds only below an hour. */
private fun everyText(interval: Double): String {
    val seconds = interval.roundToLong().coerceAtLeast(1)
    val units = if (seconds >= 3600) {
        listOf(Measure(seconds / 3600, MeasureUnit.HOUR), Measure(seconds / 60 % 60, MeasureUnit.MINUTE))
    } else {
        listOf(Measure(seconds / 60, MeasureUnit.MINUTE), Measure(seconds % 60, MeasureUnit.SECOND))
    }.filter { it.number.toLong() > 0 }
    val format = MeasureFormat.getInstance(formattingLocale(), MeasureFormat.FormatWidth.SHORT)
    return trf("every %s", format.formatMeasures(*units.toTypedArray()))
}

/** The question, its explanation and its button for an action that ends something; null for the others. */
private fun endWords(action: SessionControlAction): Triple<String, String, String>? = when (action) {
    SessionControlAction.GoalClear ->
        Triple(tr("Clear this goal?"), tr("Hermes stops working toward it. Set a new one with /goal."), tr("Clear Goal"))
    SessionControlAction.LoopStop ->
        Triple(tr("Stop this loop?"), tr("Hermes stops running the prompt. Start another with /loop."), tr("Stop Loop"))
    SessionControlAction.HeartbeatClear ->
        Triple(tr("Clear this heartbeat?"), tr("Hermes stops coming back to this chat when it's idle."), tr("Clear Heartbeat"))
    SessionControlAction.SubgoalClear ->
        Triple(tr("Remove every criterion?"), tr("The goal stays; only its extra criteria go."), tr("Remove All"))
    else -> null
}

/** Long enough to read Hermes' answer; the row itself already shows the change. */
private const val NOTICE_MS = 6_000L
