package app.conduit.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.phone.PhoneAutoAdded
import app.conduit.android.phone.PhoneChange
import app.conduit.android.phone.PhoneChangeFailure
import app.conduit.android.phone.PhoneChangePrompt
import app.conduit.android.phone.PhoneSyncController
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.rememberReduceMotion
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/** Copy and icon helpers for [PhoneChangeCard] and [PhoneAutoAddedBanner] (mirrors iOS `PhoneChangeWording`). */
object PhoneChangeWording {
    private val REMOVALS = setOf(
        PhoneChange.Kind.DELETE_EVENT, PhoneChange.Kind.DELETE_REMINDER,
        PhoneChange.Kind.CANCEL_ALARM, PhoneChange.Kind.DELETE_CONTACT,
    )

    fun headline(change: PhoneChange): String = when (change.kind) {
        PhoneChange.Kind.ADD_EVENT -> tr("Add event")
        PhoneChange.Kind.UPDATE_EVENT -> tr("Update event")
        PhoneChange.Kind.DELETE_EVENT -> tr("Delete event")
        PhoneChange.Kind.ADD_REMINDER -> tr("Add reminder")
        PhoneChange.Kind.UPDATE_REMINDER -> tr("Update reminder")
        PhoneChange.Kind.COMPLETE_REMINDER -> if (change.fields.completed == false) tr("Reopen reminder") else tr("Complete reminder")
        PhoneChange.Kind.DELETE_REMINDER -> tr("Delete reminder")
        PhoneChange.Kind.SET_ALARM -> tr("Hermes wants to set an alarm")
        PhoneChange.Kind.SET_TIMER -> tr("Hermes wants to start a timer")
        PhoneChange.Kind.CANCEL_ALARM -> tr("Hermes wants to cancel an alarm")
        PhoneChange.Kind.RUN_SHORTCUT -> tr("Hermes wants to run a shortcut")
        PhoneChange.Kind.ADD_CONTACT -> tr("Hermes wants to add a contact")
        PhoneChange.Kind.UPDATE_CONTACT -> tr("Hermes wants to change a contact")
        PhoneChange.Kind.DELETE_CONTACT -> tr("Hermes wants to delete a contact")
        PhoneChange.Kind.SEND_PHOTO -> tr("Hermes wants to see a photo")
    }

    fun approveTitle(change: PhoneChange): String = when (change.kind) {
        PhoneChange.Kind.ADD_EVENT, PhoneChange.Kind.ADD_REMINDER, PhoneChange.Kind.ADD_CONTACT -> tr("Add")
        PhoneChange.Kind.UPDATE_EVENT, PhoneChange.Kind.UPDATE_REMINDER, PhoneChange.Kind.UPDATE_CONTACT -> tr("Update")
        PhoneChange.Kind.DELETE_EVENT, PhoneChange.Kind.DELETE_REMINDER, PhoneChange.Kind.DELETE_CONTACT -> tr("Delete")
        PhoneChange.Kind.COMPLETE_REMINDER -> if (change.fields.completed == false) tr("Reopen") else tr("Mark done")
        PhoneChange.Kind.SET_ALARM -> tr("Set")
        PhoneChange.Kind.SET_TIMER -> tr("Start")
        PhoneChange.Kind.CANCEL_ALARM -> tr("Cancel alarm")
        PhoneChange.Kind.RUN_SHORTCUT -> tr("Run")
        PhoneChange.Kind.SEND_PHOTO -> tr("Send")
    }

    fun isRemoval(kind: PhoneChange.Kind): Boolean = kind in REMOVALS

    fun batchablePrompts(prompts: List<PhoneChangePrompt>): List<PhoneChangePrompt> {
        val first = prompts.firstOrNull() ?: return emptyList()
        if (!first.change.kind.addsWithoutAsking) return listOf(first)
        return prompts.filter { p ->
            p.change.kind == first.change.kind && (
                !first.change.kind.isEvent ||
                    (p.calendarTitle == first.calendarTitle && p.change.fields.calendarId == first.change.fields.calendarId)
                )
        }.takeIf { it.size > 1 } ?: listOf(first)
    }

    fun batchHeadline(kind: PhoneChange.Kind, count: Int): String = when (kind) {
        PhoneChange.Kind.ADD_REMINDER -> trf("Add %d reminders", count)
        PhoneChange.Kind.ADD_EVENT -> trf("Add %d events", count)
        PhoneChange.Kind.SET_ALARM -> trf("Set %d alarms", count)
        PhoneChange.Kind.SET_TIMER -> trf("Start %d timers", count)
        else -> trf("Apply %d changes", count)
    }

    fun batchApproveTitle(kind: PhoneChange.Kind, count: Int): String = when (kind) {
        PhoneChange.Kind.SET_ALARM -> trf("Set all (%d)", count)
        PhoneChange.Kind.SET_TIMER -> trf("Start all (%d)", count)
        else -> trf("Add all (%d)", count)
    }

    fun destinationLabel(prompt: PhoneChangePrompt): String? {
        val title = prompt.calendarTitle ?: return null
        if (!prompt.change.kind.isAddition) return null
        return if (prompt.change.kind == PhoneChange.Kind.ADD_REMINDER) {
            trf("In Conduit · %s (Settings > Calendar & phone)", title)
        } else trf("In %s", title)
    }

    fun icon(kind: PhoneChange.Kind): ImageVector = when {
        kind == PhoneChange.Kind.SET_TIMER -> Icons.Rounded.Timer
        kind == PhoneChange.Kind.RUN_SHORTCUT -> Icons.Rounded.PlayArrow
        kind == PhoneChange.Kind.SEND_PHOTO -> Icons.Rounded.Photo
        kind == PhoneChange.Kind.DELETE_CONTACT -> Icons.Rounded.PersonRemove
        kind.isContact -> Icons.Rounded.PersonAdd
        kind.isAlarm -> Icons.Rounded.Alarm
        kind.isEvent -> Icons.Rounded.Event
        else -> Icons.Rounded.TaskAlt
    }

    private val WEEKDAY_ORDER = mapOf(
        "mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thu" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY,
    )

    fun repeatLabel(repeats: List<String>?): String? {
        val days = repeats?.mapNotNull(WEEKDAY_ORDER::get)?.takeIf { it.isNotEmpty() } ?: return null
        val locale = Locale.getDefault()
        return days.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }

    fun detail(change: PhoneChange, personName: String? = null): String {
        fun fmtDate(ms: Long, dateOnly: Boolean) = (
            if (dateOnly) DateFormat.getDateInstance(DateFormat.MEDIUM)
            else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            ).format(Date(ms))
        val f = change.fields
        val parts = mutableListOf<String>()
        f.title?.takeIf { it.isNotBlank() }?.let(parts::add)
        f.startMillis?.let { start ->
            val text = fmtDate(start, f.allDay == true)
            parts += if (f.allDay != true && f.endMillis != null) {
                "$text–${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(f.endMillis))}"
            } else text
        }
        f.dueMillis?.let { parts += fmtDate(it, f.dueAllDay ?: (f.dueText?.trim()?.length == 10)) }
        f.location?.takeIf { it.isNotBlank() }?.let(parts::add)
        if (parts.isEmpty()) {
            when (change.kind) {
                PhoneChange.Kind.SET_TIMER -> {
                    f.label?.let(parts::add)
                    f.seconds?.let { s ->
                        parts += when {
                            s >= 3600 -> "${s / 3600}h ${(s % 3600) / 60}m"
                            s >= 60 -> "${s / 60}m ${s % 60}s".removeSuffix(" 0s")
                            else -> "${s}s"
                        }
                    }
                }
                PhoneChange.Kind.SET_ALARM -> {
                    f.label?.let(parts::add)
                    f.atMillis?.let { parts += fmtDate(it, dateOnly = false) }
                    f.time?.text?.let(parts::add)
                    repeatLabel(f.repeats)?.let(parts::add)
                }
                PhoneChange.Kind.ADD_CONTACT, PhoneChange.Kind.UPDATE_CONTACT -> {
                    personName?.let(parts::add)
                    f.contact?.summary()?.takeIf { it.isNotEmpty() }?.let(parts::add)
                    if (parts.isEmpty()) f.personName?.let(parts::add)
                }
                PhoneChange.Kind.DELETE_CONTACT -> (personName ?: f.personName)?.let(parts::add)
                PhoneChange.Kind.RUN_SHORTCUT -> f.shortcut?.let(parts::add)
                else -> listOfNotNull(f.label, f.shortcut).firstOrNull()?.let(parts::add)
            }
        }
        return parts.joinToString(" · ")
    }
}

@Composable
internal fun Modifier.floatingBanner(radius: Dp, borderColor: Color, elevation: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return widthIn(max = ConduitReadableWidth.BANNER_MAX)
        .fillMaxWidth()
        .shadow(elevation, shape, clip = false)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surface)
        .border(0.5.dp, borderColor, shape)
}

@Composable
internal fun BannerCloseButton(onClick: () -> Unit) {
    val close = tr("Close")
    Box(
        modifier = Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = close },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Close, contentDescription = null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
    }
}

/** App-wide top overlay showing the oldest pending [PhoneChangeCard], [PhoneAutoAddedBanner], and [PhoneChangeErrorBanner]. */
@Composable
fun PhoneChangeOverlay(controller: PhoneSyncController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    val prompts by controller.prompts.collectAsState()
    val autoAdded by controller.autoAdded.collectAsState()
    val changeError by controller.changeError.collectAsState()
    val reduceMotion = rememberReduceMotion()
    val onBoundDashboard = ui.preferences.destination?.dashboardId != null &&
        ui.preferences.destination?.dashboardId == ui.destination?.dashboardId
    val currentBatch = if (onBoundDashboard) PhoneChangeWording.batchablePrompts(prompts) else emptyList()
    val visibleAutoAdded = if (onBoundDashboard) autoAdded else null
    val visibleChangeError = if (onBoundDashboard) changeError else null

    LaunchedEffect(visibleAutoAdded?.id) {
        visibleAutoAdded?.let { delay(8_000L); controller.dismissAutoAdded(it) }
    }
    LaunchedEffect(visibleChangeError?.id) {
        visibleChangeError?.let { delay(8_000L); controller.dismissChangeError(it) }
    }

    val enter = if (reduceMotion) fadeIn() else slideInVertically { -it / 2 } + fadeIn()
    val exit = if (reduceMotion) fadeOut() else slideOutVertically { -it / 2 } + fadeOut()
    val hasContent = currentBatch.isNotEmpty() || visibleAutoAdded != null || visibleChangeError != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (hasContent) Modifier.padding(horizontal = 12.dp, vertical = 6.dp) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(visible = currentBatch.isNotEmpty(), enter = enter, exit = exit) {
            if (currentBatch.isNotEmpty()) {
                PhoneChangeCard(currentBatch, prompts.size, onAnswer = { controller.answerChanges(currentBatch, it) })
            }
        }
        AnimatedVisibility(visible = visibleAutoAdded != null, enter = enter, exit = exit) {
            visibleAutoAdded?.let { added ->
                val canOpenClock = remember(added.id) { added.isTimer && controller.alarmSource.canShowSystemTimers }
                PhoneAutoAddedBanner(
                    added, onUndo = { controller.undoAutoAdded(added) }, onDismiss = { controller.dismissAutoAdded(added) },
                    canOpenClock = canOpenClock, onOpenClock = { controller.alarmSource.openSystemTimers() },
                )
            }
        }
        AnimatedVisibility(visible = visibleChangeError != null, enter = enter, exit = exit) {
            visibleChangeError?.let { error ->
                PhoneChangeErrorBanner(error, onDismiss = { controller.dismissChangeError(error) })
            }
        }
    }
}

/** Confirmation card for one proposed change, or a batch of safe additions of the same kind. */
@Composable
fun PhoneChangeCard(
    batch: List<PhoneChangePrompt>,
    waiting: Int,
    onAnswer: (approve: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    bodyMaxHeight: Dp = 220.dp,
) {
    val view = LocalView.current
    val prompt = batch.firstOrNull() ?: return
    val change = prompt.change
    val isBatch = batch.size > 1
    val isRemoval = !isBatch && PhoneChangeWording.isRemoval(change.kind)
    val accentTint = if (isRemoval) ConduitColors.Destructive else ConduitColors.Accent

    Column(
        modifier = modifier.floatingBanner(ConduitRadius.SettingsCard, ConduitColors.CardStroke, 8.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).background(accentTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PhoneChangeWording.icon(change.kind), contentDescription = null, tint = accentTint, modifier = Modifier.size(18.dp))
            }
            Text(
                if (isBatch) PhoneChangeWording.batchHeadline(change.kind, batch.size) else PhoneChangeWording.headline(change),
                style = MaterialTheme.typography.titleSmall, color = ConduitColors.TextPrimary, modifier = Modifier.weight(1f),
            )
        }
        if (isBatch) {
            key(batch.joinToString(",") { it.id }) {
                Column(Modifier.fillMaxWidth().heightIn(max = bodyMaxHeight).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    batch.forEach { item ->
                        val line = (item.alarmTitle ?: PhoneChangeWording.detail(item.change, item.personName))
                            .ifEmpty { PhoneChangeWording.headline(item.change) }
                        Text("• $line", style = MaterialTheme.typography.bodyMedium, color = ConduitColors.TextPrimary)
                    }
                }
            }
            if (batch.all { it.calendarTitle == prompt.calendarTitle }) {
                PhoneChangeWording.destinationLabel(prompt)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                }
            }
        } else {
            key(prompt.id) {
                Column(Modifier.fillMaxWidth().heightIn(max = bodyMaxHeight).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val detail = prompt.alarmTitle ?: PhoneChangeWording.detail(change, prompt.personName)
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = ConduitColors.TextPrimary)
                    if (change.kind == PhoneChange.Kind.RUN_SHORTCUT) {
                        change.fields.input?.takeIf { it.isNotBlank() }?.let { rawInput ->
                            var expanded by remember(prompt.id) { mutableStateOf(false) }
                            val isLong = rawInput.length > 140 || rawInput.count { it == '\n' } >= 2
                            Text(
                                text = rawInput,
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                                maxLines = if (expanded) Int.MAX_VALUE else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isLong) {
                                Text(
                                    text = if (expanded) tr("Show less") else tr("Show all"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ConduitColors.Accent,
                                    modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                    if (batch.all { it.calendarTitle == prompt.calendarTitle }) {
                        PhoneChangeWording.destinationLabel(prompt)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                        }
                    }
                    change.reason?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ConduitAccentButton(
                label = tr("Not now"), style = AccentButtonStyle.TONAL, modifier = Modifier.weight(1f),
                onClick = { Haptics.selection(view); onAnswer(false) },
            )
            ConduitAccentButton(
                label = if (isBatch) PhoneChangeWording.batchApproveTitle(change.kind, batch.size) else PhoneChangeWording.approveTitle(change),
                style = if (isRemoval) AccentButtonStyle.DESTRUCTIVE else AccentButtonStyle.PRIMARY,
                modifier = Modifier.weight(1f),
                onClick = { Haptics.success(view); onAnswer(true) },
            )
        }
        val remaining = waiting - batch.size
        if (remaining > 0) {
            Text(trf("%d more waiting", remaining), style = MaterialTheme.typography.labelSmall.tabularNumbers(), color = ConduitColors.TextSecondary)
        }
    }
}

/** Dismissible Undo/status banner shown after a new event, reminder, alarm, or timer was applied under "Add without asking". */
@Composable
fun PhoneAutoAddedBanner(
    added: PhoneAutoAdded,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    canOpenClock: Boolean = false,
    onOpenClock: () -> Unit = {},
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .floatingBanner(ConduitRadius.Banner, ConduitColors.Success.copy(alpha = 0.35f), 6.dp)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val icon = when {
            added.isTimer -> Icons.Rounded.Timer
            added.isAlarm -> Icons.Rounded.Alarm
            added.isEvent -> Icons.Rounded.CalendarMonth
            else -> Icons.Rounded.CheckCircle
        }
        Icon(icon, contentDescription = null, tint = ConduitColors.Success, modifier = Modifier.size(18.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = when {
                    added.isTimer -> tr("Timer started")
                    added.isAlarm -> tr("Alarm set")
                    added.isEvent -> tr("Added to your calendar")
                    else -> tr("Added to Conduit reminders")
                },
                style = MaterialTheme.typography.labelMedium, color = ConduitColors.TextSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (added.title.isNotBlank()) {
                Text(
                    text = added.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            added.canUndo -> TextButton(onClick = { Haptics.selection(view); onUndo() }) { Text(tr("Undo"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold) }
            added.isTimer && canOpenClock -> TextButton(onClick = { Haptics.selection(view); onOpenClock() }) { Text(tr("Clock"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold) }
        }
        BannerCloseButton(onDismiss)
    }
}

/** Dismissible error banner shown when an approved phone change fails on this device. */
@Composable
fun PhoneChangeErrorBanner(error: PhoneChangeFailure, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .floatingBanner(ConduitRadius.Banner, ConduitColors.Destructive.copy(alpha = 0.35f), 6.dp)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = ConduitColors.Destructive, modifier = Modifier.size(18.dp))
        Text(error.message, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        BannerCloseButton(onDismiss)
    }
}
