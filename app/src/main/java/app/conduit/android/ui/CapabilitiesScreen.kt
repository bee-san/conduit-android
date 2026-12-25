package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.AgentPluginRow
import app.conduit.android.data.CapabilitiesParse
import app.conduit.android.data.CapabilitySkill
import app.conduit.android.data.CapabilityToolset
import app.conduit.android.data.ConnectorServer
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.SocketState
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSourceCircle
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class CapabilityTab(
    private val titleEn: String,
    val icon: ImageVector,
) {
    SKILLS("Skills", Icons.Rounded.AutoAwesome),
    TOOLS("Tools", Icons.Rounded.Build),
    CONNECTORS("Connectors", Icons.Rounded.Hub),
    PLUGINS("Plugins", Icons.Rounded.Extension),
    ;

    val title: String get() = tr(titleEn)
}

/**
 * Capabilities hub screen:
 * `ConduitTopBar("Capabilities")`, frosted search bar with cross-tab match count pills,
 * 4-tab glass bar (`Skills` / `Tools` / `Connectors` / `Plugins` with exact `Icons.Rounded.*`),
 * `ConduitSettingsCard` rows with `SettingsStatusPill` badges, and `SkillHubScreen` entry.
 */
@Composable
fun CapabilitiesScreen(connection: ConduitConnection, onBack: () -> Unit) {
    var showHub by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableStateOf(CapabilityTab.SKILLS) }
    var query by rememberSaveable { mutableStateOf("") }
    val apps = rememberHostedApps(connection)
    val connectorsTab = remember { ConnectorsTabState() }
    // Browse Apps (empty) or one app's page (its slug). Saved like the page's own state, so a rotation keeps both.
    var openApps by rememberSaveable { mutableStateOf<String?>(null) }
    if (showHub) {
        ConduitBackdrop {
            SkillHubScreen(connection, onBack = { showHub = false }, onChanged = { reload += 1 })
        }
        return
    }
    val opened = openApps
    if (apps != null && opened != null) {
        val socket by connection.state.collectAsStateWithLifecycle()
        HostedAppsScreen(apps, connected = socket == SocketState.Open, onBack = { openApps = null }, app = opened.ifEmpty { null })
        return
    }

    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    var skills by remember { mutableStateOf<List<CapabilitySkill>?>(null) }
    var toolsets by remember { mutableStateOf<List<CapabilityToolset>?>(null) }
    var connectors by remember { mutableStateOf<List<ConnectorServer>>(emptyList()) }
    var plugins by remember { mutableStateOf<List<AgentPluginRow>>(emptyList()) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf<String?>(null) }
    var mostUsedFirst by remember { mutableStateOf(true) }
    var updates by remember { mutableStateOf<HubUpdatesState?>(null) }
    var updating by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        loadError = null
        try {
            skills = connection.skills()
            toolsets = connection.toolsets()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = trf("Could not load skills and tools: %s", dashboardErrorMessage(e))
        }
        // Best-effort prefetch for cross-tab search match counts.
        try {
            connectors = connection.connectorServers()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        try {
            plugins = connection.agentPlugins()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    fun flipSkill(name: String, enabled: Boolean) {
        val before = skills
        skills = before?.map { if (it.name == name) it.copy(enabled = enabled) else it }
        actionError = null
        scope.launch {
            try {
                connection.setSkillEnabled(name, enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                skills = skills?.map { if (it.name == name) it.copy(enabled = !enabled) else it }
                actionError = trf("Could not update skill: %s", dashboardErrorMessage(e))
            }
        }
    }

    fun checkUpdates() {
        updates = HubUpdatesState.Checking
        scope.launch {
            updates = try {
                HubUpdatesState.Found(connection.checkHubSkillUpdates())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HubUpdatesState.Failed(dashboardErrorMessage(e))
            }
        }
    }

    fun updateHubSkills() {
        updating = true
        actionError = null
        scope.launch {
            try {
                connection.updateHubSkills()
                updates = HubUpdatesState.Found(emptyList())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionError = trf("Updating hub skills failed: %s", dashboardErrorMessage(e))
            } finally {
                updating = false
            }
        }
    }

    fun flipToolset(name: String, enabled: Boolean) {
        toolsets = toolsets?.map { if (it.name == name) it.copy(enabled = enabled) else it }
        actionError = null
        scope.launch {
            try {
                connection.setToolsetEnabled(name, enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toolsets = toolsets?.map { if (it.name == name) it.copy(enabled = !enabled) else it }
                actionError = trf("Could not update tool: %s", dashboardErrorMessage(e))
            }
        }
    }

    val trimmedQuery = query.trim()
    val appsState = apps?.state?.collectAsStateWithLifecycle()?.value ?: HostedAppsState()

    ConduitBackdrop {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            ConduitTopBar(
                title = tr("Capabilities"),
                onBack = onBack,
            )
            ReadableContentWidth(
                maxWidth = ConduitReadableWidth.SETTINGS_BASE,
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CapabilitySearchHeader(
                        query = query,
                        onQuery = { query = it },
                        activeTab = tab,
                        skillMatches = skills.orEmpty().count { CapabilitiesParse.matches(it, trimmedQuery) },
                        toolMatches = toolsets.orEmpty().count { CapabilitiesParse.isVisible(it) && CapabilitiesParse.matches(it, trimmedQuery) },
                        connectorMatches = connectors.count {
                            trimmedQuery.isNotEmpty() &&
                                (it.name.contains(trimmedQuery, ignoreCase = true) ||
                                    it.url?.contains(trimmedQuery, ignoreCase = true) == true ||
                                    it.command?.contains(trimmedQuery, ignoreCase = true) == true)
                        } + if (trimmedQuery.isEmpty()) 0 else connectorsTabApps(appsState.snapshot?.apps.orEmpty(), trimmedQuery).size,
                        pluginMatches = plugins.count {
                            trimmedQuery.isNotEmpty() &&
                                (it.name.contains(trimmedQuery, ignoreCase = true) ||
                                    it.description.contains(trimmedQuery, ignoreCase = true))
                        },
                        onJumpToTab = { next ->
                            Haptics.tap(view)
                            tab = next
                        },
                    )

                    // Floating glass 4-tab segmented bar
                    ConduitGlassControl(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = ConduitRadius.ControlCapsule,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CapabilityTab.entries.forEach { itemTab ->
                                val isSelected = itemTab == tab
                                val pillShape = RoundedCornerShape(18.dp)
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(pillShape)
                                        .background(
                                            if (isSelected) ConduitColors.Accent.copy(alpha = 0.20f) else Color.Transparent,
                                            pillShape,
                                        )
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(0.5.dp, ConduitColors.Accent.copy(alpha = 0.45f), pillShape)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .clickable(role = Role.Tab) {
                                            if (!isSelected) {
                                                Haptics.tap(view)
                                                tab = itemTab
                                            }
                                        }
                                        .semantics { selected = isSelected }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(
                                        imageVector = itemTab.icon,
                                        contentDescription = null,
                                        tint = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = itemTab.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    actionError?.let {
                        SettingsNoticeBanner(message = it, isError = true)
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            tab == CapabilityTab.CONNECTORS -> ConnectorsTab(
                                connection, connectorsTab, trimmedQuery, appsState,
                                onRetryApps = { apps?.reload() }, onOpenApps = { openApps = it.orEmpty() },
                            )
                            tab == CapabilityTab.PLUGINS -> PluginsTab(connection, trimmedQuery)
                            loadError != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SettingsNoticeBanner(message = loadError.orEmpty(), isError = true)
                                ConduitAccentButton(
                                    label = tr("Try Again"),
                                    icon = Icons.Rounded.Refresh,
                                    style = AccentButtonStyle.TONAL,
                                    onClick = { reload += 1 },
                                )
                            }
                            skills == null || toolsets == null -> CapabilityLoadingRow(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            )
                            tab == CapabilityTab.SKILLS -> SkillsList(
                                skills = skills.orEmpty(),
                                query = trimmedQuery,
                                category = category,
                                onCategory = { category = it },
                                mostUsedFirst = mostUsedFirst,
                                onSort = { mostUsedFirst = it },
                                onToggle = ::flipSkill,
                                hasHubSkills = skills.orEmpty().any { it.provenance == "hub" },
                                updates = updates,
                                updating = updating,
                                onBrowseHub = { showHub = true },
                                onCheckUpdates = ::checkUpdates,
                                onUpdateHubSkills = ::updateHubSkills,
                            )
                            else -> ToolsList(toolsets.orEmpty(), trimmedQuery, ::flipToolset)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilitySearchHeader(
    query: String,
    onQuery: (String) -> Unit,
    activeTab: CapabilityTab,
    skillMatches: Int,
    toolMatches: Int,
    connectorMatches: Int,
    pluginMatches: Int,
    onJumpToTab: (CapabilityTab) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ConduitGlassControl(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = ConduitRadius.ControlCapsule,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = tr("Search skills, tools, connectors, plugins"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
                        cursorBrush = SolidColor(ConduitColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    val clearInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .conduitPressable(interactionSource = clearInteraction)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = clearInteraction,
                                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.12f)),
                                role = Role.Button,
                            ) { onQuery("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = tr("Clear"),
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        if (query.isNotBlank()) {
            val counts = listOf(
                CapabilityTab.SKILLS to skillMatches,
                CapabilityTab.TOOLS to toolMatches,
                CapabilityTab.CONNECTORS to connectorMatches,
                CapabilityTab.PLUGINS to pluginMatches,
            ).filter { (_, count) -> count > 0 }
            if (counts.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    counts.forEach { (itemTab, count) ->
                        val isCurrent = itemTab == activeTab
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (isCurrent) ConduitColors.Accent.copy(alpha = 0.20f) else ConduitColors.CardFill,
                                    CircleShape,
                                )
                                .border(
                                    width = 0.5.dp,
                                    color = if (isCurrent) ConduitColors.Accent.copy(alpha = 0.50f) else ConduitColors.CardStroke,
                                    shape = CircleShape,
                                )
                                .clickable(role = Role.Button) { onJumpToTab(itemTab) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "${itemTab.title} $count",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = if (isCurrent) ConduitColors.Accent else ConduitColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillsList(
    skills: List<CapabilitySkill>,
    query: String,
    category: String?,
    onCategory: (String?) -> Unit,
    mostUsedFirst: Boolean,
    onSort: (Boolean) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    hasHubSkills: Boolean,
    updates: HubUpdatesState?,
    updating: Boolean,
    onBrowseHub: () -> Unit,
    onCheckUpdates: () -> Unit,
    onUpdateHubSkills: () -> Unit,
) {
    val shown = CapabilitiesParse.sorted(
        skills.filter { CapabilitiesParse.matches(it, query) && (category == null || it.category.orEmpty() == category) },
        mostUsedFirst,
    )
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .conduitSoftEdgeFade(top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
    ) {
        item(key = "browse_hub") {
            BrowseHubCard(
                title = tr("Browse Skill Hub"),
                detail = tr("Search skills.sh, GitHub, ClawHub and the other sources Hermes has."),
                onClick = onBrowseHub,
            )
        }
        item(key = "filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val categories = CapabilitiesParse.categories(skills)
                FilterDropdownChip(
                    title = category?.let { CapabilitiesParse.prettyCategory(it) } ?: tr("All Categories"),
                    choices = listOf<Pair<String?, String>>(null to tr("All Categories")) +
                        categories.map { it to CapabilitiesParse.prettyCategory(it) },
                    onPick = onCategory,
                )
                FilterDropdownChip(
                    title = if (mostUsedFirst) tr("Most used first") else tr("Least used first"),
                    choices = listOf(true to tr("Most used first"), false to tr("Least used first")),
                    onPick = onSort,
                )
                if (hasHubSkills) {
                    FilterDropdownChip(
                        title = tr("Hub updates"),
                        choices = listOf(0 to tr("Check for Updates"), 1 to tr("Update Hub Skills")),
                        onPick = { if (it == 0) onCheckUpdates() else onUpdateHubSkills() },
                    )
                }
            }
        }
        updates?.let { state -> item(key = "updates") { HubSkillUpdatesCard(state, updating, onUpdateHubSkills) } }
        if (shown.isEmpty()) {
            item(key = "empty_skills") {
                ConduitEmptyState(
                    icon = if (query.isEmpty()) Icons.Rounded.AutoAwesome else Icons.Rounded.SearchOff,
                    title = if (query.isEmpty()) tr("No skills yet") else tr("No matching skills"),
                    description = if (query.isEmpty()) {
                        tr("Browse the Skill Hub to install reusable skills for Hermes.")
                    } else {
                        tr("Try a different search or clear your category filter.")
                    },
                )
            }
        } else {
            items(shown, key = { it.name }) { skill ->
                val badges = buildList {
                    when (skill.provenance) {
                        "agent" -> add(tr("Learned") to ConduitColors.Aura)
                        "hub" -> add(tr("Hub") to ConduitColors.Accent)
                    }
                    if (skill.locked == true) add(tr("Locked") to ConduitColors.TextSecondary)
                }
                CapabilityCardRow(
                    icon = Icons.Rounded.AutoAwesome,
                    iconTint = ConduitColors.Accent,
                    title = skill.name,
                    detail = skill.description,
                    pills = badges,
                    enabled = skill.enabled,
                    onToggle = { onToggle(skill.name, it) },
                )
            }
            item(key = "footnote") { Footnote(tr("Changes apply to new sessions.")) }
        }
    }
}

@Composable
private fun ToolsList(
    toolsets: List<CapabilityToolset>,
    query: String,
    onToggle: (String, Boolean) -> Unit,
) {
    val shown = toolsets.filter { CapabilitiesParse.isVisible(it) && CapabilitiesParse.matches(it, query) }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .conduitSoftEdgeFade(top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
    ) {
        if (shown.isEmpty()) {
            item(key = "empty_tools") {
                ConduitEmptyState(
                    icon = if (query.isEmpty()) Icons.Rounded.Build else Icons.Rounded.SearchOff,
                    title = if (query.isEmpty()) tr("No tools yet") else tr("No matching tools"),
                    description = if (query.isEmpty()) {
                        tr("Available toolsets from Hermes appear here.")
                    } else {
                        tr("Try a different search term.")
                    },
                )
            }
        } else {
            items(shown, key = { it.name }) { toolset ->
                val badges = if (toolset.configured == false) {
                    listOf(tr("Needs setup") to ConduitColors.Attention)
                } else {
                    emptyList()
                }
                CapabilityCardRow(
                    icon = Icons.Rounded.Build,
                    iconTint = ConduitColors.Aura,
                    title = CapabilitiesParse.label(toolset),
                    detail = toolset.description,
                    pills = badges,
                    enabled = toolset.enabled,
                    onToggle = { onToggle(toolset.name, it) },
                )
            }
            item(key = "footnote") { Footnote(tr("Changes apply to new sessions.")) }
        }
    }
}

@Composable
private fun BrowseHubCard(title: String, detail: String, onClick: () -> Unit) {
    ConduitSettingsCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = ConduitRadius.SettingsCard,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConduitSourceCircle(
                icon = Icons.Rounded.AutoAwesome,
                tint = ConduitColors.Accent,
                size = 38.dp,
                iconSize = 19.dp,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = ConduitColors.Accent,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detail,
                    color = ConduitColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ConduitColors.Accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapabilityCardRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    detail: String?,
    pills: List<Pair<String, Color>>,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val view = LocalView.current
    val badgeShape = RoundedCornerShape(10.dp)
    ConduitSettingsCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = ConduitRadius.SettingsCard,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(badgeShape)
                    .background(iconTint.copy(alpha = 0.14f))
                    .border(0.5.dp, iconTint.copy(alpha = 0.25f), badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = tr(title),
                        color = ConduitColors.TextPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    pills.forEach { (label, tint) ->
                        SettingsStatusPill(label = label, color = tint)
                    }
                }
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = tr(detail),
                        color = ConduitColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = {
                    Haptics.tap(view)
                    onToggle(it)
                },
                colors = accentSwitchColors(),
            )
        }
    }
}

@Composable
private fun <T> FilterDropdownChip(
    title: String,
    choices: List<Pair<T, String>>,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val chipShape = CircleShape
    Box {
        Row(
            modifier = Modifier
                .conduitPressable(interactionSource = interactionSource)
                .clip(chipShape)
                .background(ConduitColors.CardFill, chipShape)
                .border(0.5.dp, ConduitColors.CardStroke, chipShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = ConduitColors.Accent.copy(alpha = 0.14f)),
                    role = Role.Button,
                ) { open = true }
                .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                color = ConduitColors.TextPrimary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(tr(label)) }, onClick = { open = false; onPick(value) })
            }
        }
    }
}
