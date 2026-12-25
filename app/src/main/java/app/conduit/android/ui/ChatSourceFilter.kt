package app.conduit.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.ModeComment
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.PermPhoneMsg
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.Textsms
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Webhook
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.conduit.android.data.SessionSource
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu

/** A source's icon, on its chats' rows and in the filter menu. */
internal val SessionSource.icon: ImageVector
    get() = when (this) {
        SessionSource.Chat -> Icons.Rounded.Forum
        SessionSource.Voice -> Icons.Rounded.Mic
        SessionSource.Discord -> Icons.Rounded.Group
        SessionSource.Telegram -> Icons.AutoMirrored.Rounded.Send
        SessionSource.Slack -> Icons.Rounded.Tag
        SessionSource.WhatsApp -> Icons.Rounded.PermPhoneMsg
        SessionSource.Signal -> Icons.Rounded.EnhancedEncryption
        SessionSource.IMessage -> Icons.Rounded.ChatBubble
        SessionSource.Matrix -> Icons.Rounded.GridOn
        SessionSource.Mattermost -> Icons.Rounded.QuestionAnswer
        SessionSource.Teams -> Icons.Rounded.Groups
        SessionSource.GoogleChat -> Icons.AutoMirrored.Rounded.Chat
        SessionSource.Email -> Icons.Rounded.Email
        SessionSource.Sms -> Icons.Rounded.Smartphone
        SessionSource.Irc -> Icons.Rounded.Numbers
        SessionSource.Line -> Icons.Rounded.ModeComment
        SessionSource.SimpleX -> Icons.Rounded.Lock
        SessionSource.WeChat -> Icons.Rounded.Textsms
        SessionSource.WeCom -> Icons.Rounded.Business
        SessionSource.Feishu -> Icons.Rounded.Flight
        SessionSource.DingTalk -> Icons.Rounded.Notifications
        SessionSource.QQ -> Icons.Rounded.AccountCircle
        SessionSource.Yuanbao -> Icons.Rounded.AutoAwesome
        SessionSource.Buzz -> Icons.Rounded.Sensors
        SessionSource.Raft -> Icons.Rounded.ViewAgenda
        SessionSource.Ntfy -> Icons.Rounded.Campaign
        SessionSource.A2A -> Icons.Rounded.SwapHoriz
        SessionSource.Api -> Icons.Rounded.Public
        SessionSource.Webhook -> Icons.Rounded.Webhook
        SessionSource.Cron -> Icons.Rounded.Schedule
        SessionSource.Other -> Icons.AutoMirrored.Rounded.HelpOutline
    }

/** Names what Show in Chats leaves out; null when that is nothing. */
internal fun hiddenSourcesLabel(hidden: Set<SessionSource>): String? = when (hidden.size) {
    0 -> null
    1 -> trf("%s chats hidden", hidden.first().label)
    else -> trf("%s sources hidden", hidden.size)
}

/** One choice of the filter menu, with a tick while it is on. */
@Composable
internal fun FilterMenuItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    highlighted: Boolean = selected,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                color = if (highlighted) ConduitColors.Accent else ConduitColors.TextPrimary,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) ConduitColors.Accent else ConduitColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon = {
            // Keeps its place while off, so a menu that stays open doesn't change its width.
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = if (selected) ConduitColors.Accent else Color.Transparent,
                modifier = Modifier.size(16.dp),
            )
        },
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected },
    )
}

/**
 * The filter menu's Sources, once the profile has chats from another app (iOS `sourceFilters`): any
 * number of them can be listed alone, so the menu stays open, and Show in Chats comes last.
 */
@Composable
internal fun ChatSourceFilters(
    state: SessionsUiState,
    onSelect: (Set<SessionSource>) -> Unit,
    onShowInChats: () -> Unit,
) {
    if (state.hideableSources.isEmpty() && state.sources.isEmpty()) return
    HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
    Text(
        text = tr("Sources"),
        style = MaterialTheme.typography.labelMedium,
        color = ConduitColors.TextSecondary,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
    )
    SessionSource.entries.filter { it in state.listedSources || it in state.sources }.forEach { source ->
        val chosen = source in state.sources
        FilterMenuItem(
            label = source.label,
            icon = source.icon,
            selected = chosen,
            onClick = { onSelect(if (chosen) state.sources - source else state.sources + source) },
        )
    }
    DropdownMenuItem(
        text = {
            Column {
                Text(tr("Show in Chats"), color = ConduitColors.TextPrimary)
                hiddenSourcesLabel(state.hiddenSources)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                }
            }
        },
        leadingIcon = { MenuIcon(Icons.Rounded.Visibility) },
        trailingIcon = { MenuIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight) },
        onClick = onShowInChats,
    )
}

/** Filter > Show in Chats (iOS `sourcesShownMenu`): every source ticked to start; an unticked one leaves the list. */
@Composable
internal fun ShowInChatsMenu(
    expanded: Boolean,
    state: SessionsUiState,
    onHide: (Set<SessionSource>) -> Unit,
    onDismiss: () -> Unit,
) {
    ConduitDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(tr("Show all sources"), color = ConduitColors.TextPrimary) },
            leadingIcon = { MenuIcon(Icons.Rounded.Visibility) },
            onClick = {
                onDismiss()
                onHide(emptySet())
            },
        )
        HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
        state.hideableSources.forEach { source ->
            val hidden = source in state.hiddenSources
            FilterMenuItem(
                label = source.label,
                icon = source.icon,
                selected = !hidden,
                onClick = { onHide(if (hidden) state.hiddenSources - source else state.hiddenSources + source) },
                highlighted = false,
            )
        }
    }
}

@Composable
private fun MenuIcon(icon: ImageVector) =
    Icon(icon, contentDescription = null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
