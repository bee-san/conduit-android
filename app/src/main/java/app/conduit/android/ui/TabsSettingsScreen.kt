package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.V2Tab
import app.conduit.android.ui.theme.V2TabLayout

/** Settings > Appearance > Edit Tabs (iOS `V2TabsOrderSheet`), with Reorder Bots' arrows in place of dragging. */
@Composable
internal fun TabsSettingsScreen(unavailable: Set<V2Tab>, onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val layout = AppearanceSettings.tabs

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(title = tr("Tabs"), onBack = onBack) {
        item(key = "tabs") {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    layout.order.forEachIndexed { index, tab ->
                        if (index > 0) ConduitHairlineDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)
                                .testTag("tabs.row.${tab.token}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(tab.icon, null, Modifier.size(20.dp), tint = ConduitColors.TextSecondary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tab.title, style = MaterialTheme.typography.bodyLarge, color = ConduitColors.TextPrimary)
                                val note = when {
                                    layout.first(unavailable) == tab -> tr("Opens first")
                                    tab in unavailable -> tr("Not on this dashboard")
                                    else -> null
                                }
                                if (note != null) {
                                    Text(note, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                                }
                            }
                            MoveButton(tab, by = -1, enabled = index > 0, label = tr("Move Earlier"))
                            MoveButton(tab, by = 1, enabled = index < layout.order.lastIndex, label = tr("Move Later"))
                            // Kept in place for a tab that can't be hidden, so the arrows line up.
                            val hideable = layout.canHide(tab)
                            val toggle = trf("Toggle %s", tab.title)
                            Switch(
                                checked = tab !in layout.hidden,
                                onCheckedChange = if (!hideable) null else { show ->
                                    Haptics.selection(view)
                                    AppearanceSettings.setTabs(context, AppearanceSettings.tabs.withShown(tab, show))
                                },
                                enabled = layout.canSwitch(tab, unavailable),
                                modifier = if (hideable) {
                                    Modifier.semantics { contentDescription = toggle }
                                } else {
                                    Modifier.alpha(0f).clearAndSetSemantics {}
                                },
                            )
                        }
                    }
                }
            }
        }
        item(key = "note") {
            Footnote(
                tr("Put tabs in the order you want, and turn off the ones you don't use. Conduit opens on the first tab. Chats and Settings always stay in the bar, which holds up to five tabs."),
            )
        }
        if (!layout.isStandard) {
            item(key = "reset") {
                TextButton(onClick = {
                    Haptics.selection(view)
                    AppearanceSettings.setTabs(context, V2TabLayout.standard)
                }) { Text(tr("Reset Tabs"), color = ConduitColors.Accent) }
            }
        }
    }
}

@Composable
private fun MoveButton(tab: V2Tab, by: Int, enabled: Boolean, label: String) {
    val context = LocalContext.current
    val view = LocalView.current
    val spoken = "$label: ${tab.title}"
    IconButton(
        enabled = enabled,
        onClick = {
            Haptics.selection(view)
            AppearanceSettings.setTabs(context, AppearanceSettings.tabs.moved(tab, by))
        },
        modifier = Modifier.semantics { contentDescription = spoken },
    ) {
        Icon(
            ConduitIcons.ArrowUp,
            contentDescription = null,
            tint = if (enabled) ConduitColors.TextPrimary else ConduitColors.TextTertiary,
            modifier = Modifier.size(20.dp).rotate(if (by > 0) 180f else 0f),
        )
    }
}
