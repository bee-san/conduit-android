package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.data.AgentPluginRow
import app.conduit.android.data.ConnectorCatalogEntry
import app.conduit.android.data.ConnectorProbe
import app.conduit.android.data.ConnectorServer
import app.conduit.android.data.ConnectorState
import app.conduit.android.data.ConnectorsParse
import app.conduit.android.data.HubSkill
import app.conduit.android.data.HubSkillUpdate
import app.conduit.android.data.PluginCatalogEntry
import app.conduit.android.data.PluginUpdate
import app.conduit.android.data.PluginsParse
import app.conduit.android.data.SkillHubParse
import app.conduit.android.data.SkillHubResults
import app.conduit.android.data.SkillHubScan
import app.conduit.android.data.SkillHubSnapshot
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.net.runCatchingDashboard
import app.conduit.android.ui.orbs.ConduitOrb
import app.conduit.android.ui.orbs.OrbState
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun failure(e: Exception): String = dashboardErrorMessage(e)

/** Check for Updates' answer under the installed skills (iOS `HubSkillUpdatesState`). */
sealed class HubUpdatesState {
    object Checking : HubUpdatesState()
    data class Found(val updates: List<HubSkillUpdate>) : HubUpdatesState()
    data class Failed(val reason: String) : HubUpdatesState()
}

/** The Skills tab's card under the installed skills: which hub skills have a newer version, with Update Hub Skills. */
@Composable
internal fun HubSkillUpdatesCard(state: HubUpdatesState, updating: Boolean, onUpdate: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            HubUpdatesState.Checking -> Text(tr("Checking the hub for updates…"), color = ConduitColors.TextSecondary, fontSize = 13.sp)
            is HubUpdatesState.Found ->
                if (state.updates.isEmpty()) {
                    Text(tr("Hub skills are up to date."), color = ConduitColors.TextSecondary, fontSize = 13.sp)
                } else {
                    Text(
                        trf("Updates available: %s", state.updates.joinToString(", ") { it.name }),
                        color = ConduitColors.TextPrimary,
                        fontSize = 13.sp,
                    )
                    ActionButton(if (updating) tr("Updating…") else tr("Update Hub Skills"), ConduitColors.Accent, enabled = !updating, onClick = onUpdate)
                }
            is HubUpdatesState.Failed ->
                Text(trf("Couldn't check for updates: %s", state.reason), color = ConduitColors.Attention, fontSize = 13.sp)
        }
    }
}

/** A tappable card row: a leading slot, title, optional pills, a detail and a trailing slot. */
@Composable
internal fun ExtraRow(
    title: String,
    subtitle: String? = null,
    pills: List<String> = emptyList(),
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ConduitColors.overlay(0.05f), RoundedCornerShape(16.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    title,
                    color = ConduitColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                pills.forEach { Pill(it) }
            }
            if (!subtitle.isNullOrBlank()) Text(subtitle, color = ConduitColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrBlank()) Text(detail, color = ConduitColors.TextSecondary, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        } else if (onClick != null) {
            Text("›", color = ConduitColors.TextSecondary, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun Pill(text: String) {
    Text(
        text,
        color = ConduitColors.TextSecondary,
        fontSize = 11.sp,
        modifier = Modifier
            .background(ConduitColors.overlay(0.08f), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
internal fun CapabilitySectionTitle(text: String) {
    Text(text, color = ConduitColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, start = 4.dp).semantics { heading() })
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
            Icon(ConduitIcons.ChevronBack, tr("Back"), tint = ConduitColors.TextPrimary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(title, color = ConduitColors.TextPrimary, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun trustPill(trust: String): String = when (trust) {
    "builtin" -> tr("Official")
    "trusted" -> tr("Trusted")
    else -> tr("Community")
}

// ---------------------------------------------------------------- Skill Hub

/**
 * Settings > Skills & tools > Skills > Browse Skill Hub, after iOS
 * `SkillHubBrowsePage`: the Hermes Index's featured skills, a search across
 * every source Hermes has (or one), and a skill's page with Hermes' security
 * scan, its SKILL.md and Install.
 */
@Composable
fun SkillHubScreen(connection: ConduitConnection, onBack: () -> Unit, onChanged: () -> Unit) {
    var opened by remember { mutableStateOf<HubSkill?>(null) }
    val skill = opened
    if (skill != null) {
        HubSkillDetailScreen(connection, skill, onBack = { opened = null }, onChanged = onChanged)
    } else {
        SkillHubBrowse(connection, onBack = onBack, onOpen = { opened = it })
    }
}

@Composable
private fun SkillHubBrowse(connection: ConduitConnection, onBack: () -> Unit, onOpen: (HubSkill) -> Unit) {
    BackHandler(onBack = onBack)
    var hub by remember { mutableStateOf<SkillHubSnapshot?>(null) }
    var missing by remember { mutableStateOf(false) }
    var hubError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var source by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<SkillHubResults?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val trimmed = query.trim()

    LaunchedEffect(reload) {
        hubError = null
        try {
            hub = connection.skillHub()
            missing = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (SkillHubParse.isMissingRoute(e)) missing = true else hubError = failure(e)
        }
    }
    // Asks once typing pauses, and again for another source.
    LaunchedEffect(trimmed, source, reload) {
        results = null
        searchError = null
        if (trimmed.isEmpty()) {
            searching = false
            return@LaunchedEffect
        }
        delay(450)
        searching = true
        try {
            results = connection.searchSkillHub(trimmed, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            searchError = failure(e)
        } finally {
            searching = false
        }
    }
    val installed = results?.installed ?: hub?.installed.orEmpty()

    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageHeader(tr("Skill Hub"), onBack)
        ExtraSearchBar(query, tr("Search skills")) { query = it }
        val sources = hub?.searchableSources.orEmpty()
        if (sources.size > 1) {
            Row {
                ExtraChip(
                    title = source?.let { hub?.sourceLabel(it) } ?: tr("All Sources"),
                    choices = listOf<Pair<String?, String>>(null to tr("All Sources")) + sources.map { it.id to it.label },
                    onPick = { source = it },
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            val snapshot = hub
            when {
                trimmed.isNotEmpty() -> {
                    val found = results
                    when {
                        found != null && found.results.isEmpty() -> item {
                            Footnote(
                                listOfNotNull(
                                    trf("Nothing matches “%s”.", trimmed),
                                    timedOutNote(found, snapshot),
                                ).joinToString(" "),
                            )
                        }
                        found != null -> {
                            item { CapabilitySectionTitle(tr("Results")) }
                            items(found.results, key = { it.identifier }) { skill -> HubRowView(skill, snapshot, installed) { onOpen(skill) } }
                            timedOutNote(found, snapshot)?.let { note -> item { Footnote(note) } }
                        }
                        searchError != null -> item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Footnote(trf("The search didn't finish: %s", searchError.orEmpty()))
                                ActionButton(tr("Try Again"), ConduitColors.Accent) { reload += 1 }
                            }
                        }
                    }
                    if (searching) item { CapabilityLoadingRow() }
                }
                snapshot != null -> {
                    if (snapshot.featured.isNotEmpty()) {
                        item { CapabilitySectionTitle(tr("Featured")) }
                        items(snapshot.featured, key = { it.identifier }) { skill -> HubRowView(skill, snapshot, installed) { onOpen(skill) } }
                        item { Footnote(tr("Popular skills from the Hermes Index. Hermes scans each skill before it installs.")) }
                    } else {
                        item {
                            Footnote(
                                trf(
                                    "Type what a skill should do. Hermes searches %s.",
                                    snapshot.searchableSources.joinToString(", ") { it.label },
                                ),
                            )
                        }
                    }
                    hubError?.let { err -> item { Footnote(err) } }
                }
                missing -> item { Footnote(tr("Update Hermes to browse and install skills from the hub.")) }
                hubError != null -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Footnote(trf("Couldn't reach the skill hub: %s", hubError.orEmpty()))
                        ActionButton(tr("Try Again"), ConduitColors.Accent) { reload += 1 }
                    }
                }
                else -> item { CapabilityLoadingRow() }
            }
        }
    }
}

private fun timedOutNote(results: SkillHubResults, hub: SkillHubSnapshot?): String? {
    if (results.timedOut.isEmpty()) return null
    return trf("%s didn't answer in time.", results.timedOut.joinToString(", ") { hub?.sourceLabel(it) ?: it })
}

@Composable
private fun HubRowView(skill: HubSkill, hub: SkillHubSnapshot?, installed: Map<String, String>, onOpen: () -> Unit) {
    val isInstalled = installed[skill.identifier] != null
    ExtraRow(
        title = skill.name,
        subtitle = skill.source.takeIf { it.isNotEmpty() }?.let { hub?.sourceLabel(it) ?: it },
        pills = listOfNotNull(trustPill(skill.trustLevel), if (isInstalled) tr("Installed") else null),
        detail = skill.description,
        onClick = onOpen,
    )
}

/** A hub skill's page: what it is and where it's from, Hermes' scan of it, Install, and its SKILL.md. */
@Composable
private fun HubSkillDetailScreen(connection: ConduitConnection, skill: HubSkill, onBack: () -> Unit, onChanged: () -> Unit) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var scan by remember { mutableStateOf<SkillHubScan?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var document by remember { mutableStateOf<String?>(null) }
    var documentError by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf<Boolean?>(null) }
    var installing by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf<String?>(null) }
    var rescan by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        installed = try {
            connection.skillHub().installed.containsKey(skill.identifier)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }
    LaunchedEffect(rescan) {
        scanError = null
        try {
            scan = connection.scanHubSkill(skill.identifier)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            scanError = failure(e)
        }
    }
    LaunchedEffect(Unit) {
        try {
            document = connection.hubSkillPreview(skill.identifier)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            documentError = failure(e)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageHeader(skill.name, onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (skill.source.isNotEmpty()) Pill(skill.source)
            Pill(trustPill(skill.trustLevel))
        }
        if (skill.description.isNotEmpty()) Text(skill.description, color = ConduitColors.TextPrimary, fontSize = 15.sp, lineHeight = 20.sp)

        val current = scan
        if (installed == true) {
            Text("✓ " + tr("Installed"), color = ConduitColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        } else {
            // Hermes refuses a skill its scan blocks; Install waits for the scan.
            ActionButton(
                if (installing) tr("Installing…") else tr("Install"),
                ConduitColors.Accent,
                enabled = !installing && current != null && current.policy != SkillHubScan.Policy.BLOCK,
            ) {
                installing = true
                installError = null
                scope.launch {
                    try {
                        connection.installHubSkill(skill.identifier)
                        installed = true
                        onChanged()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        installError = failure(e)
                    } finally {
                        installing = false
                    }
                }
            }
            installError?.let { Text(it, color = ConduitColors.Attention, fontSize = 13.sp) }
            when {
                scanError != null -> Footnote(tr("Hermes couldn't scan this skill, so it can't be installed from here."))
                current == null -> Footnote(tr("Install waits for Hermes' security scan."))
            }
        }
        skill.repoUrl?.let { url ->
            Text(
                "↗ " + tr("View Source"),
                color = ConduitColors.Accent,
                fontSize = 15.sp,
                modifier = Modifier.clickable { runCatching { uriHandler.openUri(url) } }.padding(vertical = 6.dp),
            )
        }

        CapabilitySectionTitle(tr("Security Scan"))
        Column(
            Modifier.fillMaxWidth().background(ConduitColors.overlay(0.05f), RoundedCornerShape(16.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                current != null -> {
                    val (title, color) = when (current.policy) {
                        SkillHubScan.Policy.ALLOW -> tr("No problems found") to ConduitColors.Accent
                        SkillHubScan.Policy.ASK -> tr("Worth a look before you install it") to ConduitColors.Attention
                        SkillHubScan.Policy.BLOCK -> tr("Hermes won't install this skill") to ConduitColors.Attention
                    }
                    Text(title, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    (current.policyReason ?: current.summary)?.let { Footnote(it) }
                    current.findings.forEach { f ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Pill(severityLabel(f.severity))
                                if (f.category.isNotEmpty()) Text(f.category, color = ConduitColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (f.description.isNotEmpty()) Footnote(f.description)
                            f.location?.let { Text(it, color = ConduitColors.TextSecondary, fontSize = 11.sp) }
                        }
                    }
                }
                scanError != null -> {
                    Footnote(scanError.orEmpty())
                    ActionButton(tr("Try Again"), ConduitColors.Accent) { rescan += 1 }
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Footnote(tr("Hermes is scanning this skill…"))
                }
            }
        }

        CapabilitySectionTitle("SKILL.md")
        Column(
            Modifier.fillMaxWidth().background(ConduitColors.overlay(0.05f), RoundedCornerShape(16.dp)).padding(14.dp),
        ) {
            when {
                document != null -> Text(document.orEmpty(), color = ConduitColors.TextPrimary, fontSize = 13.sp, lineHeight = 18.sp)
                documentError != null -> Footnote(documentError.orEmpty())
                else -> CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun severityLabel(severity: String): String = when (severity) {
    "critical" -> tr("Critical")
    "high" -> tr("High")
    "medium" -> tr("Medium")
    else -> tr("Low")
}

// ---------------------------------------------------------------- Connectors

/** What the Connectors tab has read. Kept while an app's page covers it, since each test starts a server on the host. */
internal class ConnectorsTabState {
    var servers by mutableStateOf<List<ConnectorServer>?>(null)
    var catalog by mutableStateOf<List<ConnectorCatalogEntry>>(emptyList())
    val probes = mutableStateMapOf<String, ConnectorProbe>()
    val list = LazyListState()
}

/**
 * Settings > Skills & tools > Connectors, after iOS `CapabilityConnectorsTab`:
 * the profile's MCP servers (Connected, tested on open; Turned off), and the
 * catalog's Available ones with Install, under the hosted [apps] signed in
 * through Nous Portal, which [onOpenApps] opens (null: all of them). Not built: a server's own page and
 * editor, OAuth sign-in, Add Server by hand, saved keys.
 */
@Composable
internal fun ConnectorsTab(
    connection: ConduitConnection,
    kept: ConnectorsTabState,
    query: String,
    apps: HostedAppsState,
    onRetryApps: () -> Unit,
    onOpenApps: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var servers by kept::servers
    var catalog by kept::catalog
    var error by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val probes = kept.probes
    val probing = remember { mutableStateMapOf<String, Boolean>() }
    var installing by remember { mutableStateOf<ConnectorCatalogEntry?>(null) }
    var removing by remember { mutableStateOf<ConnectorServer?>(null) }
    val installBusy = remember { mutableStateMapOf<String, Boolean>() }

    suspend fun probe(name: String) {
        if (probing[name] == true) return
        probing[name] = true
        try {
            probes[name] = connection.testConnector(name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            probes[name] = ConnectorProbe(false, failure(e), emptyList())
        } finally {
            probing.remove(name)
        }
    }

    LaunchedEffect(reload) {
        error = null
        try {
            val list = connection.connectorServers()
            servers = list
            catalog = runCatchingDashboard { connection.connectorCatalog() }.getOrDefault(catalog)
            // Each test starts the server on the host: one at a time.
            list.filter { it.enabled && !it.isFromPlugin && probes[it.name] == null }.forEach { probe(it.name) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = failure(e)
        }
    }

    val list = servers
    LazyColumn(state = kept.list, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        hostedAppsSection(apps, query, onRetryApps, onOpenApps)
        when {
            list == null && error != null -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(trf("Could not load connectors: %s", error.orEmpty()), color = ConduitColors.Attention, fontSize = 13.sp)
                    ActionButton(tr("Try Again"), ConduitColors.Accent) { reload += 1 }
                }
            }
            list == null -> item { CapabilityLoadingRow() }
            else -> {
                val states = list.associate { it.name to ConnectorState.of(it, probes[it.name], probing[it.name] == true) }
                val groups = ConnectorsParse.groups(list, catalog, states, query)
                actionError?.let { msg -> item { Text(msg, color = ConduitColors.Attention, fontSize = 13.sp) } }
                if (groups.connected.isNotEmpty()) item { CapabilitySectionTitle(tr("Connected")) }
                items(groups.connected, key = { "c-" + it.name }) { server ->
                    ConnectorRow(server, states[server.name], onSwitch = { on ->
                        actionError = null
                        servers = servers?.map { if (it.name == server.name) it.copy(enabled = on) else it }
                        scope.launch {
                            try {
                                connection.setConnectorEnabled(server.name, on)
                                if (on) probe(server.name) else probes.remove(server.name)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                servers = servers?.map { if (it.name == server.name) it.copy(enabled = !on) else it }
                                actionError = trf("Could not update connector: %s", failure(e))
                            }
                        }
                    }, onRetest = { scope.launch { probe(server.name) } }, onRemove = { removing = server })
                }
                if (groups.available.isNotEmpty()) item { CapabilitySectionTitle(tr("Available")) }
                items(groups.available, key = { "a-" + it.name }) { entry ->
                    ExtraRow(
                        title = entry.name,
                        pills = listOfNotNull(if (entry.authType == "api_key") tr("Needs a key") else if (entry.authType == "oauth") tr("Sign in") else null),
                        detail = entry.description,
                        trailing = {
                            Text(
                                if (installBusy[entry.name] == true) tr("Installing…") else tr("Install"),
                                color = ConduitColors.Accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable(enabled = installBusy[entry.name] != true) { installing = entry }.padding(8.dp),
                            )
                        },
                    )
                }
                if (groups.off.isNotEmpty()) item { CapabilitySectionTitle(tr("Turned off")) }
                items(groups.off, key = { "o-" + it.name }) { server ->
                    ConnectorRow(server, ConnectorState.Off, onSwitch = { on ->
                        actionError = null
                        servers = servers?.map { if (it.name == server.name) it.copy(enabled = on) else it }
                        scope.launch {
                            try {
                                connection.setConnectorEnabled(server.name, on)
                                if (on) probe(server.name)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                servers = servers?.map { if (it.name == server.name) it.copy(enabled = !on) else it }
                                actionError = trf("Could not update connector: %s", failure(e))
                            }
                        }
                    }, onRetest = {}, onRemove = { removing = server })
                }
                if (groups.connected.isEmpty() && groups.available.isEmpty() && groups.off.isEmpty() &&
                    connectorsTabApps(apps.snapshot?.apps.orEmpty(), query).isEmpty()
                ) {
                    item {
                        Text(
                            if (query.isEmpty()) tr("No connectors yet") else tr("No matching connectors"),
                            color = ConduitColors.TextSecondary, fontSize = 15.sp, modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
                item { Footnote(tr("Changes apply to new sessions.")) }
            }
        }
    }

    installing?.let { entry ->
        InstallConnectorDialog(
            entry = entry,
            onDismiss = { installing = null },
            onInstall = { env ->
                installing = null
                actionError = null
                installBusy[entry.name] = true
                scope.launch {
                    try {
                        connection.installConnector(entry, env)
                        reload += 1
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        actionError = trf("Could not install connector: %s", failure(e))
                    } finally {
                        installBusy.remove(entry.name)
                    }
                }
            },
        )
    }
    removing?.let { server ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(trf("Remove %s?", server.name)) },
            text = { Text(tr("Hermes forgets this connector's settings for this profile.")) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch {
                        try {
                            connection.removeConnector(server.name)
                            servers = servers?.filter { it.name != server.name }
                            probes.remove(server.name)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionError = trf("Could not remove connector: %s", failure(e))
                        }
                    }
                }) { Text(tr("Remove"), color = ConduitColors.Attention) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun ConnectorRow(
    server: ConnectorServer,
    state: ConnectorState?,
    onSwitch: (Boolean) -> Unit,
    onRetest: () -> Unit,
    onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val where = server.url ?: listOfNotNull(server.command).plus(server.args).joinToString(" ")
    val status = when (state) {
        is ConnectorState.On -> trf("%s tools", state.tools)
        ConnectorState.Checking -> tr("Checking…")
        ConnectorState.NeedsSignIn -> tr("Needs sign-in")
        is ConnectorState.Failed -> tr("Not responding")
        else -> null
    }
    ExtraRow(
        title = server.name,
        subtitle = where.takeIf { it.isNotBlank() },
        pills = listOfNotNull(status, server.plugin?.let { tr("Plugin") }),
        detail = (state as? ConnectorState.Failed)?.message?.takeIf { it.isNotBlank() },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!server.isFromPlugin) {
                    Box {
                        Text("⋯", color = ConduitColors.TextSecondary, fontSize = 20.sp, modifier = Modifier.clickable { menu = true }.padding(8.dp))
                        ConduitDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (server.enabled) DropdownMenuItem(text = { Text(tr("Test Connection")) }, onClick = { menu = false; onRetest() })
                            DropdownMenuItem(text = { Text(tr("Remove")) }, onClick = { menu = false; onRemove() })
                        }
                    }
                }
                Switch(checked = server.enabled, enabled = !server.isFromPlugin, onCheckedChange = onSwitch, colors = accentSwitchColors())
            }
        },
    )
}

@Composable
private fun InstallConnectorDialog(entry: ConnectorCatalogEntry, onDismiss: () -> Unit, onInstall: (Map<String, String>) -> Unit) {
    val values = remember { mutableStateMapOf<String, String>() }
    val ready = entry.requiredEnv.filter { it.required }.all { values[it.name].orEmpty().isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(trf("Install %s", entry.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entry.description.isNotEmpty()) Text(entry.description, fontSize = 14.sp)
                if (entry.authType == "oauth") Text(tr("This connector signs in with OAuth. Finish signing in from the Hermes dashboard."), fontSize = 13.sp)
                entry.requiredEnv.forEach { field ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(field.prompt, fontSize = 13.sp)
                        ExtraTextField(values[field.name].orEmpty(), field.name) { values[field.name] = it }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = { onInstall(values.filterValues { it.isNotBlank() }.toMap()) }) { Text(tr("Install")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

// ---------------------------------------------------------------- Plugins

internal fun installedPluginKey(index: Int, plugin: AgentPluginRow): String =
    "i-$index-${plugin.name}"

internal fun availablePluginKey(index: Int, entry: PluginCatalogEntry): String =
    "a-$index-${entry.name}"

/**
 * Settings > Skills & tools > Plugins, after iOS `CapabilityPluginsTab`:
 * installed agent plugins (switch, Update, Remove) and the curated catalog's
 * Available ones with Install. Hermes installs plugins for the host's default
 * profile, so other profiles read the list but can't change it. Not built:
 * plugin settings pages, the catalog detail page with screenshots, sign-in
 * commands, restarting the gateway from here.
 */
@Composable
internal fun PluginsTab(connection: ConduitConnection, query: String) {
    val scope = rememberCoroutineScope()
    var plugins by remember { mutableStateOf<List<AgentPluginRow>?>(null) }
    var catalog by remember { mutableStateOf<List<PluginCatalogEntry>?>(null) }
    var catalogFailed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var needsRestart by remember { mutableStateOf(false) }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    var consent by remember { mutableStateOf<Pair<AgentPluginRow, List<String>>?>(null) }
    var removing by remember { mutableStateOf<AgentPluginRow?>(null) }
    var reload by remember { mutableStateOf(0) }
    val canChange = connection.canManagePlugins()

    LaunchedEffect(reload) {
        error = null
        try {
            plugins = connection.agentPlugins()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = failure(e)
        }
        // The catalog is large (about 10 MB on a big host): it follows the installed list.
        catalogFailed = false
        try {
            catalog = connection.pluginCatalog()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            catalogFailed = true
        }
    }

    fun act(key: String, block: suspend () -> Unit) {
        notice = null
        busy[key] = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = failure(e)
                reload += 1
            } finally {
                busy.remove(key)
            }
        }
    }

    val list = plugins
    when {
        list == null && error != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(trf("Could not load plugins: %s", error.orEmpty()), color = ConduitColors.Attention, fontSize = 13.sp)
            ActionButton(tr("Try Again"), ConduitColors.Accent) { reload += 1 }
        }
        list == null -> CapabilityLoadingRow()
        else -> {
            val installed = list.filter { PluginsParse.matches(it, query) }
            val available = PluginsParse.available(catalog.orEmpty(), query)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (!canChange) item { Footnote(tr("Hermes installs plugins for the host's default profile. Switch to it to change them.")) }
                if (needsRestart) item { Footnote(tr("Restart Hermes' gateway for this change to take effect.")) }
                notice?.let { msg -> item { Text(msg, color = ConduitColors.Attention, fontSize = 13.sp) } }
                if (installed.isNotEmpty()) item { CapabilitySectionTitle(tr("Installed")) }
                itemsIndexed(installed, key = { index, plugin -> installedPluginKey(index, plugin) }) { _, plugin ->
                    PluginRow(
                        plugin = plugin,
                        canChange = canChange && busy[plugin.name] != true,
                        onSwitch = { on ->
                            plugins = plugins?.map { if (it.name == plugin.name) it.copy(runtimeStatus = if (on) "enabled" else "disabled") else it }
                            act(plugin.name) { if (connection.setPluginEnabled(plugin, on).restartRequired) needsRestart = true }
                        },
                        onUpdate = {
                            act(plugin.name) {
                                when (val result = connection.updatePlugin(plugin, false)) {
                                    PluginUpdate.UpToDate -> notice = trf("%s is up to date.", plugin.name)
                                    is PluginUpdate.Updated -> { if (result.restartRequired) needsRestart = true; reload += 1 }
                                    is PluginUpdate.NeedsConsent -> consent = plugin to result.lines
                                }
                            }
                        },
                        onRemove = { removing = plugin },
                    )
                }
                if (available.isNotEmpty()) item { CapabilitySectionTitle(tr("Available")) }
                itemsIndexed(available, key = { index, entry -> availablePluginKey(index, entry) }) { _, entry ->
                    ExtraRow(
                        title = entry.displayName,
                        pills = listOf(
                            when (entry.normalizedTier) {
                                "official" -> tr("Official")
                                "verified" -> tr("Verified")
                                else -> tr("Community")
                            },
                        ),
                        detail = entry.description.ifBlank { entry.capabilitySummary },
                        trailing = {
                            Text(
                                if (busy[entry.name] == true) tr("Installing…") else tr("Install"),
                                color = if (canChange) ConduitColors.Accent else ConduitColors.TextSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable(enabled = canChange && busy[entry.name] != true) {
                                    act(entry.name) {
                                        val change = connection.installPlugin(entry)
                                        if (change.restartRequired) needsRestart = true
                                        if (change.missingEnv.isNotEmpty()) {
                                            notice = trf("%s needs these keys set in Hermes: %s", entry.displayName, change.missingEnv.joinToString(", "))
                                        }
                                        reload += 1
                                    }
                                }.padding(8.dp),
                            )
                        },
                    )
                }
                if (catalog == null && !catalogFailed) item { CapabilityLoadingRow() }
                if (catalogFailed) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Footnote(tr("Couldn't load the plugin catalog."))
                        ActionButton(tr("Try Again"), ConduitColors.Accent) { reload += 1 }
                    }
                }
                if (installed.isEmpty() && available.isEmpty() && (catalog != null || catalogFailed)) {
                    item {
                        Text(
                            if (query.isEmpty()) tr("No plugins yet") else tr("No matching plugins"),
                            color = ConduitColors.TextSecondary, fontSize = 15.sp, modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
            }
        }
    }

    consent?.let { (plugin, lines) ->
        AlertDialog(
            onDismissRequest = { consent = null },
            title = { Text(trf("Update %s?", plugin.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("This update asks for new capabilities:"), fontSize = 14.sp)
                    lines.forEach { Text(it, fontSize = 13.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    consent = null
                    act(plugin.name) {
                        val result = connection.updatePlugin(plugin, true)
                        if (result is PluginUpdate.Updated && result.restartRequired) needsRestart = true
                        reload += 1
                    }
                }) { Text(tr("Update")) }
            },
            dismissButton = { TextButton(onClick = { consent = null }) { Text(tr("Cancel")) } },
        )
    }
    removing?.let { plugin ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(trf("Remove %s?", plugin.name)) },
            text = { Text(tr("Hermes deletes the plugin from the host. It stays loaded until the gateway restarts.")) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    act(plugin.name) {
                        connection.removePlugin(plugin)
                        needsRestart = true
                        reload += 1
                    }
                }) { Text(tr("Remove"), color = ConduitColors.Attention) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun PluginRow(plugin: AgentPluginRow, canChange: Boolean, onSwitch: (Boolean) -> Unit, onUpdate: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ExtraRow(
        title = plugin.name,
        subtitle = plugin.version?.let { "v$it" },
        pills = listOfNotNull(if (plugin.authRequired) tr("Needs sign-in") else null),
        detail = plugin.description,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (plugin.canUpdate || plugin.canRemove) {
                    Box {
                        Text("⋯", color = ConduitColors.TextSecondary, fontSize = 20.sp, modifier = Modifier.clickable(enabled = canChange) { menu = true }.padding(8.dp))
                        ConduitDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (plugin.canUpdate) DropdownMenuItem(text = { Text(tr("Update")) }, onClick = { menu = false; onUpdate() })
                            if (plugin.canRemove) DropdownMenuItem(text = { Text(tr("Remove")) }, onClick = { menu = false; onRemove() })
                        }
                    }
                }
                Switch(checked = plugin.isEnabled, enabled = canChange, onCheckedChange = onSwitch, colors = accentSwitchColors())
            }
        },
    )
}

/**
 * Shared loading/searching row for capabilities tabs and Skill Hub (iOS `CapabilityLoadingRow`):
 * searching orb beside localized status text, adding a slow-response note after 10 s.
 */
@Composable
internal fun CapabilityLoadingRow(modifier: Modifier = Modifier) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(10_000L)
        slow = true
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ConduitOrb(state = OrbState.Searching, displaySize = 24.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("Loading from Hermes…"), color = ConduitColors.TextSecondary, fontSize = 15.sp)
            if (slow) {
                Text(tr("This is taking longer than usual."), color = ConduitColors.TextTertiary, fontSize = 12.sp)
            }
        }
    }
}

// ---------------------------------------------------------------- small inputs

@Composable
internal fun ExtraSearchBar(query: String, hint: String, onQuery: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ConduitColors.overlay(0.06f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(hint, color = ConduitColors.TextSecondary, fontSize = 15.sp)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = ConduitColors.TextPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(ConduitColors.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            val clear = tr("Clear search")
            Text(
                "✕",
                color = ConduitColors.TextSecondary,
                fontSize = 15.sp,
                modifier = Modifier
                    .clickable(role = Role.Button) { onQuery("") }
                    .semantics { contentDescription = clear }
                    .padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun ExtraTextField(value: String, hint: String, onChange: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(ConduitColors.overlay(0.08f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (value.isEmpty()) Text(hint, color = ConduitColors.TextSecondary, fontSize = 14.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = ConduitColors.TextPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(ConduitColors.Accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun <T> ExtraChip(title: String, choices: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            "$title ⌄",
            color = ConduitColors.Accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable { open = true }.padding(vertical = 6.dp, horizontal = 4.dp),
        )
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(value) })
            }
        }
    }
}
