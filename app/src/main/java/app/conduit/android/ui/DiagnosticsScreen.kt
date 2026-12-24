package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.ChatTrace
import app.conduit.android.data.DeviceReport
import app.conduit.android.data.DeviceReports
import app.conduit.android.data.DiagEntry
import app.conduit.android.data.DiagLog
import app.conduit.android.data.DiagTraces
import app.conduit.android.data.GatewayDiagnostics
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.SocketState
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Diagnostics & logs (iOS `GatewayDiagnosticsSheet`): the gateway, what the last
 * connection did, crashes and freezes, chat traces, the gateway's log, and the app's own redacted
 * events. Nothing leaves the phone until the person copies, saves or shares it. [connection] is
 * null on the sign-in screen, which has no gateway to ask.
 */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit, connection: ConduitConnection? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var gateway by remember { mutableStateOf<GatewayDiagnostics?>(null) }
    var gatewayReads by remember { mutableIntStateOf(0) }
    var gatewayLoading by remember { mutableStateOf(false) }
    val connected = connection?.state?.collectAsStateWithLifecycle()?.value == SocketState.Open
    var reports by remember { mutableStateOf<List<DeviceReport>>(emptyList()) }
    var hasTraces by remember { mutableStateOf(false) }
    val entries by DiagLog.entries.collectAsStateWithLifecycle()
    val chatStatus by DiagLog.chatStatus.collectAsStateWithLifecycle()
    val directStatus by DiagLog.directStatus.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticePositive by remember { mutableStateOf(false) }

    suspend fun loadKept() = withContext(Dispatchers.IO) {
        reports = DeviceReports(context).load()
        hasTraces = !ChatTrace.shared.isEmpty
    }
    LaunchedEffect(Unit) { loadKept() }
    // Read again when the connection comes or goes, so the parts agree.
    LaunchedEffect(connected, gatewayReads) {
        gatewayLoading = true
        gateway = connection?.takeIf { connected }?.currentDashboardRequest()
            ?.let { GatewayDiagnostics.load(it, connection.savedCredentials()?.profile ?: "default") }
        gatewayLoading = false
    }
    // The ages below count up, and the last connection's steps may still be landing.
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val listState = rememberLazyListState()
    fun report(message: String, positive: Boolean) {
        notice = message
        noticePositive = positive
        // The notice is the first row, and the button may be far below it.
        scope.launch { listState.animateScrollToItem(0) }
    }

    val savePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    runCatching {
                        val text = DiagLog.snapshotText(context)
                        context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                            ?: error("no output stream")
                    }.isSuccess
                }
                report(if (written) tr("Diagnostics saved.") else tr("Couldn't save diagnostics."), written)
            }
        }
    }

    fun share(name: String, text: () -> String?) {
        scope.launch { if (!shareTextFile(context, name, text)) report(tr("Couldn't share diagnostics."), false) }
    }

    if (confirmClear) {
        ConfirmationDialog(
            title = tr("Clear diagnostics?"),
            message = tr("This deletes the events, device reports and chat traces on this phone. It can't be undone."),
            confirmLabel = tr("Clear"),
            isDestructive = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        DiagLog.clear(preserveDirectArmed = true)
                        DiagTraces.clear()
                        DeviceReports(context).clear()
                        ChatTrace.shared.clear()
                    }
                    loadKept()
                    report(tr("Diagnostics cleared."), true)
                }
            },
        )
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Diagnostics & logs"),
        onBack = onBack,
        listState = listState,
        actions = {
            ConduitControlCapsule {
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.Share,
                    contentDescription = tr("Share"),
                    onClick = { share("conduit-diagnostics.txt") { DiagLog.snapshotText(context) } },
                )
                Box {
                    ConduitCapsuleIconButton(Icons.Rounded.MoreVert, tr("More"), onClick = { menuOpen = true })
                    ConduitDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        MenuItem(Icons.Rounded.ContentCopy, tr("Copy")) {
                            menuOpen = false
                            val copied = copyText(context, DiagLog.snapshotText(context))
                            report(if (copied) tr("Diagnostics copied to clipboard.") else tr("Couldn't copy diagnostics."), copied)
                        }
                        MenuItem(Icons.Rounded.Save, tr("Save to file")) {
                            menuOpen = false
                            savePicker.launch("conduit-diagnostics.txt")
                        }
                        MenuItem(Icons.Rounded.DeleteOutline, tr("Clear"), ConduitColors.Destructive) {
                            menuOpen = false
                            confirmClear = true
                        }
                    }
                }
            }
        },
    ) {
        notice?.let { message ->
            item(key = "diagnostics-notice") {
                SettingsNoticeBanner(message = message, isPositive = noticePositive, isError = !noticePositive)
            }
        }

        if (connection != null) {
            item(key = "diagnostics-gateway") {
                GatewaySection(
                    connected = connected,
                    status = gateway?.status,
                    loading = gatewayLoading,
                    onRefresh = { gatewayReads++ },
                    onRetry = { connection.savedCredentials()?.let(connection::resumeSaved) },
                )
            }
        }

        item(key = "diagnostics-readouts") {
            val running = when (chatStatus.hostRunning) {
                true -> tr("yes")
                false -> tr("no")
                null -> tr("unknown")
            }
            val lastHostEvent = chatStatus.lastHostEventAt?.let { at ->
                trf("Last host event: %ss ago", ((now - at).coerceAtLeast(0L) / 1000L).toString())
            } ?: tr("Last host event: —")
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = trf("Host reports running: %s", running),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary,
                    )
                    Text(
                        text = lastHostEvent,
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = ConduitColors.TextSecondary,
                    )
                    ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                    Text(
                        text = trf("Direct Connection armed: %s", if (directStatus.armed) tr("yes") else tr("no")),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary,
                    )
                    Text(
                        text = trf("Profiles polled: %s", directStatus.profilesPolled.joinToString(", ").ifEmpty { "—" }),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ConduitColors.TextSecondary,
                    )
                    Text(
                        text = directStatus.lastSweepAt?.let { trf("Last sweep: %ss ago", ((now - it).coerceAtLeast(0L) / 1000L).toString()) }
                            ?: tr("Last sweep: —"),
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = ConduitColors.TextSecondary,
                    )
                    Text(
                        text = trf("Last poll result: %s", directStatus.lastResult ?: "—"),
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = ConduitColors.TextSecondary,
                    )
                    directStatus.lastError?.let { error ->
                        Text(trf("Last error: %s", error), style = MaterialTheme.typography.bodyMedium, color = ConduitColors.Destructive)
                    }
                }
            }
        }

        item(key = "diagnostics-connection") {
            LastConnectionSection(report = remember(now) { DiagTraces.report() }) {
                copyText(context, DiagTraces.fullReport().orEmpty())
            }
        }
        item(key = "diagnostics-reports") {
            DeviceReportsSection(reports) { share(DEVICE_REPORTS_FILE) { DeviceReports.export(reports) } }
        }
        item(key = "diagnostics-traces") {
            ChatTracesSection(hasTraces) { share("conduit-chat-traces.txt") { ChatTrace.shared.export() } }
        }
        gateway?.let { gateway ->
            item(key = "diagnostics-connectors") { ConnectorsSection(gateway.connectors) }
            item(key = "diagnostics-gateway-logs") { GatewayLogsSection(gateway.logs) }
        }

        item(key = "diagnostics-events") {
            ConduitSectionHeader(title = tr("Recent app events"), horizontalPadding = 0.dp)
        }
        if (entries.isEmpty()) {
            item(key = "diagnostics-empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = tr("No events yet."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ConduitColors.TextPrimary,
                    )
                    Text(
                        text = tr("The log keeps only explicit, redacted events."),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                    )
                }
            }
        } else {
            items(entries.asReversed()) { entry ->
                EntryRow(entry)
            }
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, color: Color = ConduitColors.TextPrimary, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(label, color = color) },
    leadingIcon = { Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp)) },
    onClick = onClick,
)

@Composable
private fun EntryRow(entry: DiagEntry) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = entry.tag,
            style = MaterialTheme.typography.labelSmall,
            color = ConduitColors.TextSecondary,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 44.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = entry.message,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = ConduitColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
