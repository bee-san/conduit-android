package app.conduit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.voice.LiveCall
import app.conduit.android.voice.LiveCalls
import app.conduit.android.voice.VoiceState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * A live call whose sheet was put away keeps running. This bar sits above
 * the composer and the tab bar while it does (iOS `MinimisedLiveVoiceBar`):
 * tap it or swipe it up to bring the sheet back, or mute or end the call here.
 */
@Composable
fun LiveCallBar(calls: LiveCalls, onReturn: () -> Unit, modifier: Modifier = Modifier) {
    val call = calls.current?.takeIf { it.isMinimised } ?: return
    val controller = call.controller
    val failed = controller.state is VoiceState.Failed
    val chat by call.viewModel.title.collectAsStateWithLifecycle()
    val name = tr(call.mode.title)
    val title = chat?.takeIf { it.isNotBlank() }?.let { "$name · $it" } ?: name
    val status = if (failed) tr("Call stopped. Tap to see why.") else voiceStatusCopy(controller, call.mode, call.viewModel.resolvedAgentName()).first
    val seconds = callSeconds(call, ticking = !failed)

    var lift by remember { mutableFloatStateOf(0f) }
    val restoreDistance = with(LocalDensity.current) { RESTORE_DISTANCE.toPx() }
    ConduitGlassSurface(
        cornerRadius = 20.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ConduitSpacing.MD, vertical = ConduitSpacing.XS)
            .offset { IntOffset(0, lift.roundToInt()) },
    ) {
        Row(
            modifier = Modifier.padding(start = ConduitSpacing.MD, end = ConduitSpacing.XS, top = ConduitSpacing.XS, bottom = ConduitSpacing.XS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { lift = (lift + it).coerceIn(-restoreDistance * 1.5f, 0f) },
                        onDragStopped = {
                            if (lift <= -restoreDistance) onReturn()
                            lift = 0f
                        },
                    )
                    .clickable(onClickLabel = tr("Return to call"), role = Role.Button, onClick = onReturn),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
            ) {
                Icon(
                    ConduitIcons.Waveform,
                    contentDescription = null,
                    tint = if (failed) ConduitColors.Destructive else ConduitColors.Voice,
                    modifier = Modifier.size(20.dp),
                )
                Column {
                    Text(
                        title,
                        color = ConduitColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (failed) status else "$status · ${formatCallClock(seconds)}",
                        style = TextStyle(color = ConduitColors.TextSecondary, fontSize = 12.sp, fontFeatureSettings = "tnum"),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        // TalkBack reads the state without the ticking time.
                        modifier = Modifier.clearAndSetSemantics { contentDescription = status },
                    )
                }
            }
            val muted = controller.isMicrophonePaused
            val muteLabel = if (muted) tr("Unmute microphone") else tr("Mute microphone")
            IconTooltip(muteLabel) {
                IconButton(onClick = calls::toggleMute, enabled = !failed) {
                    Icon(
                        if (muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                        contentDescription = muteLabel,
                        tint = ConduitColors.TextPrimary.copy(alpha = if (failed) 0.4f else 1f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            IconTooltip(tr("End call")) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button) { calls.end() }
                        .semantics { contentDescription = tr("End call") },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(shape = CircleShape, color = ConduitColors.Destructive, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.padding(ConduitSpacing.SM))
                    }
                }
            }
        }
    }
}

private val RESTORE_DISTANCE = 32.dp

/** Names an icon-only button on press-and-hold, hover and keyboard focus. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IconTooltip(label: String, button: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        content = button,
    )
}

/** [call]'s length, once a second while [ticking]. */
@Composable
internal fun callSeconds(call: LiveCall, ticking: Boolean): Int {
    var seconds by remember(call) { mutableIntStateOf(call.elapsedSeconds) }
    LaunchedEffect(call, ticking) {
        while (ticking) {
            seconds = call.elapsedSeconds
            delay(1_000L)
        }
    }
    return seconds
}

/** A switch that would end the running call, waiting for the user's answer (iOS `CallEndingSwitch`). */
internal data class CallEndingSwitch(val destination: String, val perform: () -> Unit)

/** Asks before [pending] ends the call; once no call runs there is nothing left to ask. */
@Composable
internal fun CallEndingSwitchDialog(calls: LiveCalls, pending: CallEndingSwitch?, onDismiss: () -> Unit) {
    if (pending == null) return
    val running = calls.current != null
    LaunchedEffect(running) { if (!running) onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("End the call and switch?")) },
        text = { Text(trf("Switching to %s ends the call that's running.", pending.destination)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                calls.end()
                pending.perform()
            }) { Text(tr("End Call and Switch"), color = ConduitColors.Destructive) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}
