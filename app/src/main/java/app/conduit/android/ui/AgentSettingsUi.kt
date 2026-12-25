package app.conduit.android.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.AgentSettingsMode
import app.conduit.android.data.AgentSettingsReviewItem
import app.conduit.android.data.AgentSettingsSync
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.rememberReduceMotion
import kotlinx.coroutines.delay

/**
 * The banners over the main screen when Hermes asked for a settings change or Conduit just made a
 * small one, and the sheet they open (iOS `AgentSettingsBanner`).
 */
@Composable
fun AgentSettingsOverlay(sync: AgentSettingsSync) {
    val review by sync.review.collectAsStateWithLifecycle()
    val notice by sync.notice.collectAsStateWithLifecycle()
    var reviewing by rememberSaveable { mutableStateOf(false) }
    // Requests whose banner was closed still wait in Voice settings; a new one brings it back.
    var hidden by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val visible = review.filter { it.request.id !in hidden }
    val accessibility = LocalContext.current.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

    LaunchedEffect(notice) {
        // With TalkBack on, the Undo stays until it is closed.
        val shown = notice?.takeUnless { accessibility?.isTouchExplorationEnabled == true } ?: return@LaunchedEffect
        delay(NOTICE_MS)
        sync.dismiss(shown)
    }

    val reduceMotion = rememberReduceMotion()
    val enter = if (reduceMotion) fadeIn() else slideInVertically { -it / 2 } + fadeIn()
    val exit = if (reduceMotion) fadeOut() else slideOutVertically { -it / 2 } + fadeOut()
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(visible = notice != null, enter = enter, exit = exit) {
            notice?.let {
                AgentSettingsBanner(Icons.Rounded.Tune, it.message, tr("Undo"), onAction = { sync.undo(it) }, onClose = { sync.dismiss(it) })
            }
        }
        AnimatedVisibility(visible = visible.isNotEmpty(), enter = enter, exit = exit) {
            if (visible.isNotEmpty()) {
                AgentSettingsBanner(
                    icon = Icons.Rounded.VerifiedUser,
                    text = visible.singleOrNull()?.let { trf("Hermes wants to change %s", it.title) }
                        ?: trf("Hermes wants to change %s settings", visible.size),
                    action = tr("Review"),
                    onAction = { reviewing = true },
                    onClose = { hidden = review.map { it.request.id }.toSet() },
                )
            }
        }
    }
    if (reviewing) AgentSettingsReviewSheet(sync, onDismiss = { reviewing = false })
}

@Composable
private fun AgentSettingsBanner(icon: ImageVector, text: String, action: String, onAction: () -> Unit, onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .floatingBanner(ConduitRadius.Banner, ConduitColors.Accent.copy(alpha = 0.35f), 6.dp)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = ConduitColors.Accent, modifier = Modifier.size(18.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = ConduitColors.TextPrimary,
            // Large text wraps early, and the setting's name comes last.
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        TextButton(onClick = onAction) {
            Text(action, color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
        }
        BannerCloseButton(onClose)
    }
}

/** Each change Hermes asked for, with its reason, to apply or dismiss (iOS `AgentSettingsReviewSheet`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentSettingsReviewSheet(sync: AgentSettingsSync, onDismiss: () -> Unit) {
    val items by sync.review.collectAsStateWithLifecycle()
    LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) onDismiss() }
    if (items.isEmpty()) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConduitColors.Background,
    ) {
        ConduitSheetHeader(title = tr("Changes from Hermes"), onDismiss = onDismiss)
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = tr("Hermes asked to change these settings. Nothing changes until you apply it."),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
            )
            items.forEach { item ->
                key(item.request.id) { AgentSettingsReviewRow(item) { apply -> sync.resolve(listOf(item), apply) } }
            }
        }
        if (items.size > 1) {
            ReviewButtons(
                tr("Dismiss All"), tr("Apply All"), onResolve = { sync.resolve(items, it) },
                modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun AgentSettingsReviewRow(item: AgentSettingsReviewItem, onResolve: (apply: Boolean) -> Unit) {
    val change = trf("From %s to %s", item.oldValue, item.newValue)
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = ConduitColors.TextPrimary)
            Text(
                text = "${item.oldValue} → ${item.newValue}",
                style = MaterialTheme.typography.bodyMedium,
                color = ConduitColors.TextPrimary,
                modifier = Modifier.clearAndSetSemantics { contentDescription = change },
            )
            if (item.request.reason.isNotEmpty()) {
                // Hermes' own words: shown as a quote, never as Conduit's.
                Text("“${item.request.reason}”", style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
            }
            ReviewButtons(tr("Dismiss"), tr("Apply"), onResolve)
        }
    }
}

@Composable
private fun ReviewButtons(dismiss: String, apply: String, onResolve: (apply: Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ConduitAccentButton(dismiss, onClick = { onResolve(false) }, style = AccentButtonStyle.TONAL, modifier = Modifier.weight(1f))
        ConduitAccentButton(apply, onClick = { onResolve(true) }, modifier = Modifier.weight(1f))
    }
}

/** "Let Hermes change settings" in Voice settings, on this phone (iOS `AgentSettingsModeSection`). */
@Composable
fun AgentSettingsModeSection(sync: AgentSettingsSync) {
    val review by sync.review.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(sync.mode) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    ConduitSectionHeader(title = tr("Hermes and your settings"), horizontalPadding = 0.dp)
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = tr("Let Hermes change settings"),
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp),
            )
            AgentSettingsMode.entries.forEach { choice ->
                ModeRow(choice, isSelected = choice == mode) {
                    mode = choice
                    sync.mode = choice
                    sync.sync()
                }
            }
            if (review.isNotEmpty()) {
                // Requests whose banner was closed are still here.
                ConduitHairlineDivider(insetStart = 14.dp)
                TextButton(onClick = { reviewing = true }, modifier = Modifier.padding(horizontal = 2.dp)) {
                    Text(tr("Review changes from Hermes"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
                }
            }
            ConduitHairlineDivider(insetStart = 14.dp)
            Text(
                text = tr("Hermes never sees your keys, wake phrase or call permissions, and can't change this choice."),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                modifier = Modifier.padding(14.dp),
            )
        }
    }
    if (reviewing) AgentSettingsReviewSheet(sync, onDismiss = { reviewing = false })
}

@Composable
private fun ModeRow(mode: AgentSettingsMode, isSelected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .semantics { selected = isSelected }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tr(mode.title),
                style = MaterialTheme.typography.bodyMedium,
                color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
            )
            // Only the choice in use explains itself, as on iOS.
            if (isSelected) Text(tr(mode.summary), style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
        }
        if (isSelected) Icon(Icons.Rounded.Check, contentDescription = null, tint = ConduitColors.Accent, modifier = Modifier.size(20.dp))
    }
}

/** How long an applied change offers its Undo (iOS: 10 s). */
private const val NOTICE_MS = 10_000L
