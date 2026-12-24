package app.conduit.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.FileProvider
import app.conduit.android.data.DeviceReport
import app.conduit.android.data.GatewayDiagnostics
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val DEVICE_REPORTS_FILE = "conduit-device-reports.txt"

@Composable
internal fun GatewaySection(
    connected: Boolean,
    status: GatewayDiagnostics.Status?,
    loading: Boolean,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
) = InfoSection("Gateway") {
    MetricRow(
        label = "Connection",
        value = if (connected) tr("Connected") else tr("Disconnected"),
        dot = if (connected) ConduitColors.Success else ConduitColors.Destructive,
    )
    if (!connected) {
        Footnote(tr("Not connected. The gateway's status, connectors and logs show once Conduit reconnects."))
        SectionButton(tr("Retry connection"), Icons.Rounded.Refresh, onClick = onRetry)
        return@InfoSection
    }
    if (status != null) {
        MetricRow("Gateway", status.state ?: if (status.running == true) tr("Online") else tr("Unavailable"))
        status.version?.let { MetricRow("Version", it) }
        status.pid?.let { MetricRow("Process", trf("PID %s", it.toString())) }
    } else if (!loading) {
        ErrorText(tr("Could not refresh dashboard status."))
    }
    SectionButton(if (loading) tr("Loading…") else tr("Refresh"), Icons.Rounded.Refresh, enabled = !loading, onClick = onRefresh)
}

/** The steps are an English log, like the gateway's below. [onCopy] is false when the clipboard refused. */
@Composable
internal fun LastConnectionSection(report: String?, onCopy: () -> Boolean) = InfoSection("Last connection") {
    if (report == null) {
        Footnote(tr("No connection has been timed since Conduit opened."))
        return@InfoSection
    }
    var copied by remember { mutableStateOf<String?>(null) }
    LogText(report)
    // "Copied" goes away once a newer step lands.
    val isCopied = copied == report
    SectionButton(if (isCopied) tr("Copied") else tr("Copy"), if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy) {
        if (onCopy()) copied = report
    }
}

@Composable
internal fun DeviceReportsSection(reports: List<DeviceReport>, onShare: () -> Unit) = InfoSection("Device reports") {
    Footnote(tr("When Conduit crashes or freezes, a report of where it stopped stays on this phone until you share it. It never holds your messages."))
    if (reports.isEmpty()) {
        Footnote(tr("No crashes or freezes are recorded."))
    } else {
        LogText(reports.joinToString("\n") { it.summary })
        SectionButton(tr("Share device reports"), Icons.Rounded.Share, onClick = onShare)
    }
}

@Composable
internal fun ChatTracesSection(hasTraces: Boolean, onShare: () -> Unit) = InfoSection("Chat traces") {
    Footnote(tr("Conduit notes how the open chat scrolls and lays out: row counts, sizes and timings, never what the messages say. When a chat jumps, freezes, stops scrolling or shows none of its messages, it saves the last few minutes on this device."))
    Footnote(tr("If a chat jumped or got stuck, send its traces right after, while they still hold that moment."))
    SectionButton(tr("Share chat traces"), Icons.Rounded.Share, enabled = hasTraces, onClick = onShare)
}

@Composable
internal fun ConnectorsSection(connectors: List<GatewayDiagnostics.Connector>?) = InfoSection("Connectors") {
    when {
        connectors == null -> ErrorText(tr("Could not refresh dashboard status."))
        connectors.isEmpty() -> Footnote(tr("No configured connectors were reported."))
        else -> connectors.forEach { connector ->
            Column {
                MetricRow(connector.name, connector.state, dot = connectorColor(connector.state))
                connector.error?.let { ErrorText(it) }
            }
        }
    }
}

@Composable
internal fun GatewayLogsSection(logs: List<String>?) = InfoSection("Recent gateway logs") {
    when {
        logs == null -> ErrorText(tr("Could not refresh dashboard status."))
        logs.isEmpty() -> Footnote(tr("No gateway log lines were returned."))
        else -> LogText(logs.joinToString("\n"))
    }
}

private fun connectorColor(state: String) = when (state.lowercase()) {
    "connected", "running", "ready", "online" -> ConduitColors.Success
    "connecting", "starting" -> ConduitColors.Attention
    else -> ConduitColors.Destructive
}

@Composable
private fun SectionButton(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) = ConduitAccentButton(
    label = label,
    icon = icon,
    onClick = onClick,
    enabled = enabled,
    style = AccentButtonStyle.TONAL,
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun ErrorText(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = ConduitColors.Destructive)

/** Lines keep their columns: they scroll sideways instead of wrapping. */
@Composable
private fun LogText(text: String) = SelectionContainer {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = ConduitColors.TextPrimary,
        softWrap = false,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    )
}

/** False when the clipboard refused it. */
internal fun copyText(context: Context, text: String): Boolean = runCatching {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(tr("Diagnostics & logs"), text))
}.isSuccess

/** Hands [text] on as a file through Android's share sheet; false when it couldn't be written or opened. */
internal suspend fun shareTextFile(context: Context, name: String, text: () -> String?): Boolean {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(File(context.cacheDir, "diagnostics").apply { mkdirs() }, name)
            file.writeText(checkNotNull(text()))
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        }.getOrNull()
    } ?: return false
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return runCatching { context.startActivity(Intent.createChooser(send, tr("Share"))) }.isSuccess
}
