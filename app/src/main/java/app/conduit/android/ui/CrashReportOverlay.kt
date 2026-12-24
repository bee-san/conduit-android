package app.conduit.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.conduit.android.data.ChatTrace
import app.conduit.android.data.DeviceReport
import app.conduit.android.data.DeviceReports
import app.conduit.android.data.tr
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.rememberReduceMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The card over the main screen after Conduit crashed or froze (iOS `CrashReportBanner`), once per
 * report. iOS sends the report to its developer's server. This project has none, so Share hands the
 * file to Android's share sheet, and it goes nowhere else.
 */
@Composable
fun CrashReportOverlay(reports: DeviceReports) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf<List<DeviceReport>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(reports) { asking = withContext(Dispatchers.IO) { reports.unasked() } }

    fun answered() {
        reports.markAsked(asking)
        asking = emptyList()
    }

    val reduceMotion = rememberReduceMotion()
    AnimatedVisibility(
        visible = asking.isNotEmpty(),
        enter = if (reduceMotion) fadeIn() else slideInVertically { -it / 2 } + fadeIn(),
        exit = if (reduceMotion) fadeOut() else slideOutVertically { -it / 2 } + fadeOut(),
    ) {
        // The card keeps its words while it goes away.
        val shown = remember { asking }
        CrashReportCard(
            froze = shown.firstOrNull()?.kind == DeviceReport.Kind.Freeze,
            failed = failed,
            onShare = {
                scope.launch {
                    failed = !shareTextFile(context, DEVICE_REPORTS_FILE) {
                        val stalls = shown.filter { it.kind == DeviceReport.Kind.Freeze }.mapNotNull { ChatTrace.shared.stallBefore(it.at) }
                        (listOf(DeviceReports.export(shown)) + stalls).joinToString("\n")
                    }
                    if (!failed) answered()
                }
            },
            onDismiss = ::answered,
        )
    }
}

@Composable
internal fun CrashReportCard(froze: Boolean, failed: Boolean, onShare: () -> Unit, onDismiss: () -> Unit) {
    Column(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .floatingBanner(ConduitRadius.Banner, ConduitColors.Attention.copy(alpha = 0.35f), 6.dp)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 2.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(end = 8.dp)) {
            Icon(Icons.Rounded.BugReport, contentDescription = null, tint = ConduitColors.Attention, modifier = Modifier.size(18.dp))
            Column(
                modifier = Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (froze) tr("Conduit froze last time") else tr("Conduit closed unexpectedly last time"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextPrimary,
                )
                Text(
                    text = if (failed) {
                        tr("Couldn't share the report. Try again, or find it later in Settings > Diagnostics & logs.")
                    } else {
                        tr("Share the report to help get it fixed? It shows where the app stopped, never your messages.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (failed) ConduitColors.Destructive else ConduitColors.TextSecondary,
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDismiss) { Text(tr("Not now"), color = ConduitColors.TextSecondary) }
            TextButton(onClick = onShare) {
                Text(if (failed) tr("Try Again") else tr("Share"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
