package app.conduit.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.ForkRight
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.data.tr
import app.conduit.android.proto.MessageReaction
import app.conduit.android.proto.ReplySpeeds
import app.conduit.android.proto.Role
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import kotlinx.coroutines.delay

/**
 * Shared rounded message-action icons for chat messages.
 */
object MessageActionIcons {
    val React: ImageVector = Icons.Rounded.AddReaction
    val Steer: ImageVector = Icons.AutoMirrored.Rounded.CallSplit
    val Queue: ImageVector = Icons.Rounded.Schedule
    val More: ImageVector = Icons.Rounded.MoreHoriz
    val Interrupt: ImageVector = Icons.Rounded.FlashOn
    val Quote: ImageVector = Icons.Rounded.FormatQuote
}

/** One pill per emoji, sharing counts across authors. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionChips(
    reactions: List<MessageReaction>,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
) {
    if (reactions.isEmpty()) return
    val grouped = remember(reactions) {
        val order = mutableListOf<String>()
        val byEmoji = mutableMapOf<String, MutableList<MessageReaction>>()
        reactions.forEach { reaction ->
            if (byEmoji[reaction.emoji] == null) order += reaction.emoji
            byEmoji.getOrPut(reaction.emoji) { mutableListOf() } += reaction
        }
        order.map { emoji ->
            val entries = byEmoji[emoji].orEmpty()
            Triple(emoji, entries.size, entries.any { it.isFromUser })
        }
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        grouped.forEach { (emoji, count, includesUser) ->
            val shape = RoundedCornerShape(50)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(shape)
                    .background(
                        if (includesUser) ConduitColors.Accent.copy(alpha = 0.18f) else ConduitColors.CardFill,
                        shape,
                    )
                    .border(
                        width = if (includesUser) 1.dp else 0.5.dp,
                        color = if (includesUser) ConduitColors.Accent.copy(alpha = 0.45f) else ConduitColors.CardStroke,
                        shape = shape,
                    )
                    .then(if (onTap != null) Modifier.clickable(role = SemanticsRole.Button, onClick = onTap) else Modifier)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(text = emoji, fontSize = 13.sp)
                if (count > 1) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = if (includesUser) ConduitColors.Accent else ConduitColors.TextSecondary,
                    )
                }
            }
        }
    }
}

/** Inline 6-tapback frosted pill strip. */
@Composable
fun TapbackPickerStrip(
    selected: String?,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(shape)
            .background(ConduitColors.GlassBarFill, shape)
            .border(0.5.dp, ConduitColors.CardStroke, shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        MessageReaction.tapbacks.forEach { emoji ->
            val active = emoji == selected
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (active) ConduitColors.Accent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable(role = SemanticsRole.Button) { onPick(emoji) },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = emoji, fontSize = 17.sp)
            }
        }
    }
}

/** The Tapback bar: six reactions in a row; the chosen one is circled. */
@Composable
fun TapbackPicker(
    selected: String?,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
) {
    Row(
        modifier = modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MessageReaction.tapbacks.forEach { emoji ->
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (emoji == selected) ConduitColors.Accent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable(role = SemanticsRole.Button) { onPick(emoji) },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = emoji, fontSize = 16.sp)
            }
        }
    }
}

/**
 * Long-press menu on a message:
 * inline 6-tapback strip at top (for assistant rows that support reactions),
 * Copy, Quote, and React.
 */
@Composable
fun MessageLongPressMenu(
    expanded: Boolean,
    role: Role,
    canReact: Boolean,
    selectedEmoji: String?,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onQuote: () -> Unit,
    onReact: (String) -> Unit,
) {
    ConduitDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (role == Role.Assistant && canReact) {
            TapbackPicker(selected = selectedEmoji) { emoji ->
                onReact(emoji)
                onDismiss()
            }
            HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
        }
        DropdownMenuItem(
            text = { Text(tr("Copy")) },
            leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onCopy(); onDismiss() },
        )
        DropdownMenuItem(
            text = { Text(tr("Quote")) },
            leadingIcon = { Icon(Icons.Rounded.FormatQuote, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onQuote(); onDismiss() },
        )
    }
}

/**
 * Footer row under each user or assistant message:
 * - User: optional pin icon, tabular timestamp in tertiary tint, Copy (with 1.4s green check), and MoreHoriz.
 * - Assistant: optional speed pill (`Icons.Rounded.Speed` + tok/s) on the left, then AddReaction,
 *   Copy (with 1.4s green check), VolumeUp (Read Aloud), and MoreHoriz overflow (`Quote`, `Branch`, `Retry`, `Pin`).
 */
@Composable
fun MessageActionsRow(
    role: Role,
    timestamp: String,
    canReact: Boolean,
    mine: String?,
    onReact: () -> Unit,
    onCopy: () -> Unit,
    onQuote: () -> Unit,
    modifier: Modifier = Modifier,
    onBranch: () -> Unit = { comingSoon() },
    onReadAloud: () -> Unit = { comingSoon() },
    readAloud: ReadAloudFace = ReadAloudFace.Idle,
    onPinReply: () -> Unit = { comingSoon() },
    onRetry: () -> Unit = { comingSoon() },
    onEditAndResend: () -> Unit = { comingSoon() },
    /** Only the chat's last reply offers Retry. */
    canRetry: Boolean = true,
    /** This reply is pinned on this device. */
    pinned: Boolean = false,
    /** Reply speed in tokens/sec shown as a subtle footer pill on assistant messages. */
    replySpeed: Double? = null,
    /** Whether the inline tapback strip is currently expanded above this footer. */
    tapbackOpen: Boolean = false,
) {
    val view = LocalView.current
    var copyPulse by remember { mutableIntStateOf(0) }
    val copied = copyPulse > 0
    LaunchedEffect(copyPulse) {
        if (copyPulse > 0) {
            delay(1_400L)
            copyPulse = 0
        }
    }

    val sent = role == Role.User
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, end = if (sent) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(
            if (sent) 6.dp else 4.dp,
            if (sent) Alignment.End else Alignment.Start,
        ),
    ) {
        if (sent) {
            if (pinned) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = tr("Pinned reply"),
                    tint = ConduitColors.Accent,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = ConduitColors.TextTertiary,
            )
            SmallActionButton(
                contentDescription = tr("Copy"),
                icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                tint = if (copied) ConduitColors.Success else ConduitColors.TextTertiary,
                onClick = {
                    Haptics.success(view)
                    onCopy()
                    copyPulse++
                },
                box = 32.dp,
                glyph = 16.dp,
            )
            MessageMoreMenu(
                role = role,
                box = 32.dp,
                glyph = 16.dp,
                onQuote = onQuote,
                onBranch = onBranch,
                onPinReply = onPinReply,
                onRetry = onRetry,
                onEditAndResend = onEditAndResend,
            )
            return@Row
        }

        if (replySpeed != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(ConduitColors.CardFill)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
                    .semantics { contentDescription = ReplySpeeds.spokenLabel(replySpeed) },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Speed,
                    contentDescription = null,
                    tint = ConduitColors.TextTertiary,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = ReplySpeeds.label(replySpeed),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = ConduitColors.TextSecondary,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        SmallActionButton(
            contentDescription = if (mine == null) tr("React to this response") else tr("Change your reaction"),
            icon = Icons.Rounded.AddReaction,
            onClick = onReact,
            enabled = canReact,
            tint = if (tapbackOpen || mine != null) ConduitColors.Accent else ConduitColors.TextTertiary,
            box = 32.dp,
            glyph = 16.dp,
        )
        SmallActionButton(
            contentDescription = tr("Copy response"),
            icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            tint = if (copied) ConduitColors.Success else ConduitColors.TextTertiary,
            onClick = {
                Haptics.success(view)
                onCopy()
                copyPulse++
            },
            box = 32.dp,
            glyph = 16.dp,
        )
        ReadAloudButton(readAloud, onReadAloud)
        MessageMoreMenu(
            role = role,
            onQuote = onQuote,
            onBranch = onBranch,
            onPinReply = onPinReply,
            onRetry = onRetry,
            onEditAndResend = onEditAndResend,
            canRetry = canRetry,
            pinned = pinned,
            box = 32.dp,
            glyph = 16.dp,
        )
    }
}

/** What the Read Aloud button shows. */
enum class ReadAloudFace { Idle, Preparing, Playing, Paused }

@Composable
internal fun ReadAloudButton(face: ReadAloudFace, onClick: () -> Unit) {
    if (face == ReadAloudFace.Preparing) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(15.dp),
                strokeWidth = 2.dp,
                color = ConduitColors.Accent,
            )
        }
        return
    }
    SmallActionButton(
        contentDescription = when (face) {
            ReadAloudFace.Paused -> tr("Resume reading response")
            ReadAloudFace.Playing -> tr("Stop reading response")
            else -> tr("Read response aloud")
        },
        icon = when (face) {
            ReadAloudFace.Paused -> Icons.Rounded.PlayArrow
            ReadAloudFace.Playing -> Icons.Rounded.Stop
            else -> Icons.AutoMirrored.Rounded.VolumeUp
        },
        onClick = onClick,
        tint = if (face == ReadAloudFace.Idle) ConduitColors.TextTertiary else ConduitColors.Accent,
        box = 32.dp,
        glyph = 16.dp,
    )
}

@Composable
internal fun SmallActionButton(
    contentDescription: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = ConduitColors.TextTertiary,
    box: Dp = 32.dp,
    glyph: Dp = 16.dp,
) {
    Box(
        modifier = Modifier
            .size(box)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = SemanticsRole.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.4f),
            modifier = Modifier.size(glyph),
        )
    }
}

@Composable
private fun MessageMoreMenu(
    role: Role,
    onQuote: () -> Unit,
    onBranch: () -> Unit,
    onPinReply: () -> Unit,
    onRetry: () -> Unit,
    onEditAndResend: () -> Unit,
    canRetry: Boolean = true,
    pinned: Boolean = false,
    box: Dp = 32.dp,
    glyph: Dp = 16.dp,
) {
    var moreOpen by remember { mutableStateOf(false) }
    Box {
        SmallActionButton(
            contentDescription = tr("More"),
            icon = Icons.Rounded.MoreHoriz,
            onClick = { moreOpen = true },
            box = box,
            glyph = glyph,
        )
        ConduitDropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
            if (role == Role.Assistant) {
                DropdownMenuItem(
                    text = { Text(tr("Quote")) },
                    leadingIcon = { Icon(Icons.Rounded.FormatQuote, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { moreOpen = false; onQuote() },
                )
                DropdownMenuItem(
                    text = { Text(tr("Branch")) },
                    leadingIcon = { Icon(Icons.Rounded.ForkRight, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { moreOpen = false; onBranch() },
                )
                if (canRetry) {
                    DropdownMenuItem(
                        text = { Text(tr("Retry")) },
                        leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = { moreOpen = false; onRetry() },
                    )
                }
                DropdownMenuItem(
                    text = { Text(if (pinned) tr("Unpin reply") else tr("Pin reply")) },
                    leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { moreOpen = false; onPinReply() },
                )
            } else {
                DropdownMenuItem(
                    text = { Text(tr("Quote")) },
                    leadingIcon = { Icon(Icons.Rounded.FormatQuote, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { moreOpen = false; onQuote() },
                )
                DropdownMenuItem(
                    text = { Text(tr("Edit and resend")) },
                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { moreOpen = false; onEditAndResend() },
                )
            }
        }
    }
}
