package app.conduit.android.ui

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.ChatAttachmentLimitPolicy
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.ChatDeviceSettingsValues
import app.conduit.android.data.ChatFontStyle
import app.conduit.android.data.ChatLongReplies
import app.conduit.android.data.ChatStepSummary
import app.conduit.android.data.ChatTextSize
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.settingsSearchAnchor

/**
 * Settings › Chat's device-only cards, in the iOS app's grouping: Text,
 * Typing, Replies, Attachments, Activity and Feedback. Nothing here reaches
 * the host: each choice is kept on this phone and read by the chat and the
 * composer the moment it moves.
 */
@Composable
fun ChatDeviceSettingsCards() {
    val context = LocalContext.current
    val values by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val update: ((ChatDeviceSettingsValues) -> ChatDeviceSettingsValues) -> Unit = { transform ->
        ChatDeviceSettings.update(context, transform)
    }

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        DeviceSettingsCard(
            title = "Text",
            help = "The size and face of chat text on this phone. Every message and reply follows it.",
        ) {
            ChoiceRow(
                label = "Text size",
                options = ChatTextSize.entries.map { it.name to tr(it.label) },
                selected = values.textSize.name,
            ) { name -> update { it.copy(textSize = ChatTextSize.fromStored(name)) } }
            ChoiceRow(
                label = "Font style",
                options = ChatFontStyle.entries.map { it.name to tr(it.label) },
                selected = values.fontStyle.name,
            ) { name -> update { it.copy(fontStyle = ChatFontStyle.fromStored(name)) } }
        }

        DeviceSettingsCard(
            title = "Typing",
            help = "What the keyboard does while you write in the composer.",
        ) {
            SwitchRow(
                label = "Return key sends",
                help = "Off, Return starts a new line in your message.",
                checked = values.returnKeySends,
            ) { on -> update { it.copy(returnKeySends = on) } }
            SwitchRow(
                label = "Autocorrect and capitalise sentences",
                help = "Corrects misspellings and starts each sentence with a capital.",
                checked = values.autocorrect,
            ) { on -> update { it.copy(autocorrect = on) } }
        }

        DeviceSettingsCard(
            title = "Replies",
            help = "How a long reply is drawn in the transcript.",
        ) {
            SwitchRow(
                label = "Collapse long replies",
                help = "A long reply starts folded, with Show more under it.",
                checked = values.collapseLongReplies,
            ) { on -> update { it.copy(collapseLongReplies = on) } }
            if (values.collapseLongReplies) {
                ChoiceRow(
                    label = "Collapse replies longer than",
                    options = ChatLongReplies.THRESHOLDS.map { it.toString() to trf("%s lines", it) },
                    selected = values.longReplyLines.toString(),
                ) { raw ->
                    val lines = raw.toIntOrNull() ?: ChatLongReplies.DEFAULT_LINES
                    update { it.copy(longReplyLines = ChatLongReplies.fromStored(lines)) }
                }
            }
        }

        DeviceSettingsCard(
            title = "Attachments",
            help = "Photos, videos and files larger than this are not attached.",
        ) {
            ChoiceRow(
                label = "Attachment limit",
                options = ChatAttachmentLimitPolicy.CHOICES.map { it.toString() to trf("%s MB", it) },
                selected = values.attachmentLimitMegabytes.toString(),
            ) { raw ->
                val megabytes = raw.toIntOrNull() ?: ChatAttachmentLimitPolicy.DEFAULT_MEGABYTES
                update { it.copy(attachmentLimitMegabytes = ChatAttachmentLimitPolicy.fromStored(megabytes)) }
            }
        }

        DeviceSettingsCard(
            title = "Activity",
            help = "How the agent's working is shown in the chat.",
        ) {
            ChoiceRow(
                label = "Show tool steps as",
                options = ChatStepSummary.entries.map { it.name to tr(it.label) },
                selected = values.stepSummary.name,
            ) { name -> update { it.copy(stepSummary = ChatStepSummary.fromStored(name)) } }
            SwitchRow(
                label = "Show scheduled-job reports in chat",
                help = "A scheduled job's report appears in its chat when it runs.",
                checked = values.cronReports,
            ) { on -> update { it.copy(cronReports = on) } }
            SwitchRow(
                label = "Open reports in full",
                help = "A report a scheduled job shows in a Bot Chat is folded to its first lines until you open it. Turn this on to show every report in full; Show less still folds one.",
                checked = values.openReportsInFull,
            ) { on -> update { it.copy(openReportsInFull = on) } }
        }

        DeviceSettingsCard(
            title = "Feedback",
            help = "The touches this phone acknowledges.",
        ) {
            SwitchRow(
                label = "Haptic feedback",
                help = "A short buzz when a message is sent or held.",
                checked = values.haptics,
            ) { on -> update { it.copy(haptics = on) } }
        }
    }
}

/** A card's dot and title, then its help and controls, in the Reply speed card's style. */
@Composable
private fun DeviceSettingsCard(
    title: String,
    help: String,
    content: @Composable () -> Unit,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).settingsSearchAnchor(tr(title), markOutset = 6.dp),
        ) {
            Box(Modifier.size(6.dp).background(ConduitColors.Aura, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(
                text = tr(title),
                color = ConduitColors.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ConduitColors.overlay(0.05f), RoundedCornerShape(20.dp))
                .border(0.5.dp, ConduitColors.overlay(0.07f), RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = tr(help),
                color = ConduitColors.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
            )
            content()
        }
    }
}

/** A switch row: what it does on the left, the switch on the right (iOS settings rows). */
@Composable
private fun SwitchRow(
    label: String,
    help: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.settingsSearchAnchor(tr(label), markOutset = 6.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tr(label),
                color = ConduitColors.TextPrimary,
                fontSize = 16.sp,
            )
            Text(
                text = tr(help),
                color = ConduitColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, colors = accentSwitchColors())
    }
}

/** A choice row: its name, then the current choice's own box that opens the list. */
@Composable
private fun ChoiceRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val shown = options.firstOrNull { it.first == selected }?.second ?: selected
    Column(Modifier.settingsSearchAnchor(tr(label), markOutset = 6.dp)) {
        Text(
            text = tr(label),
            color = ConduitColors.TextPrimary,
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(8.dp))
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ConduitColors.overlay(0.06f))
                    .border(0.5.dp, ConduitColors.overlay(0.08f), RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { expanded = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = shown,
                    color = ConduitColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    ConduitIcons.ChevronDown,
                    contentDescription = null,
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
            ConduitDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (value, text) ->
                    DropdownMenuItem(
                        text = { Text(text, color = ConduitColors.TextPrimary) },
                        modifier = Modifier.semantics { this.selected = value == selected },
                        onClick = {
                            expanded = false
                            onSelect(value)
                        },
                    )
                }
            }
        }
    }
}

/** The face a chosen font style draws message text in. */
internal fun ChatFontStyle.fontFamily(): FontFamily = when (this) {
    ChatFontStyle.System -> FontFamily.Default
    ChatFontStyle.Serif -> FontFamily.Serif
    ChatFontStyle.Monospace -> FontFamily.Monospace
    ChatFontStyle.Rounded -> FontFamily.SansSerif
}

/** Rounded is the system sans at a medium weight, the nearest the phone's fonts come. */
internal fun ChatFontStyle.bodyFontWeight(): FontWeight? =
    if (this == ChatFontStyle.Rounded) FontWeight.Medium else null
