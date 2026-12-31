package app.conduit.android.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.data.*
import app.conduit.android.data.SettingsDestination.*
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotProfile
import app.conduit.android.ui.theme.*
import app.conduit.android.update.AppRelease
import app.conduit.android.update.UpdateState
import app.conduit.android.update.hasPendingUpdate
import kotlinx.coroutines.delay

data class SettingsHomeRow(
    val id: String,
    val destination: SettingsDestination?,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val iconTint: Color,
    val trailingValue: String? = null,
    val statusDot: Color? = null,
    val statusPill: Pair<String, Color>? = null,
    val showChevron: Boolean = true,
    val enabled: Boolean = true,
    val anchors: List<String> = emptyList(),
    val onClick: () -> Unit,
)

data class SettingsHomeGroup(val id: String, val title: String, val rows: List<SettingsHomeRow>)

/** Six-group Settings home (iOS parity) with a pinned indexed search bar at the top. */
@Composable
internal fun SettingsHomeTab(
    state: SessionsUiState,
    botsByName: Map<String, BotProfile>,
    dashboardUrl: String,
    activeDashboardName: String,
    socketState: SocketState,
    savedDashboardsCount: Int,
    biometricOn: Boolean,
    notificationsAvailable: Boolean,
    updatesAvailable: Boolean = true,
    showsCallsSettings: Boolean,
    showsPulseSettings: Boolean,
    showsBotDirectory: Boolean,
    showsPhoneSettings: Boolean,
    showsShortcutInbox: Boolean,
    excludedSearchCards: Set<Pair<SettingsDestination, String>> = emptySet(),
    excludedSearchRows: Set<Pair<SettingsDestination, String>> = emptySet(),
    configSchema: ProfileConfigSchema,
    updateState: UpdateState,
    hasAvailableUpdate: Boolean,
    currentVersionName: String,
    onDownloadUpdate: (AppRelease) -> Unit,
    onInstallUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onOpenProfiles: () -> Unit,
    onSignOut: () -> Unit,
    onOpenDestination: (SettingsDestination, List<String>) -> Unit,
) {
    val bottomPadding = maxOf(SettingsBottomClearance, LocalShellBottomChrome.current + 20.dp)
    val focusManager = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    val searching = SettingsSearchEngine.folded(query).trim().isNotEmpty()
    BackHandler(enabled = searching) {
        query = ""
        focusManager.clearFocus()
    }
    val dismissOnScroll = remember(focusManager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) focusManager.clearFocus()
                return Offset.Zero
            }
        }
    }

    val host = remember(dashboardUrl) {
        runCatching { Uri.parse(dashboardUrl).host }.getOrNull()
            ?: dashboardUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
    }
    val activeProfileLabel = profileDisplayName(state.currentProfile, botsByName)
    val dashboardLabel = activeDashboardName.ifBlank { host.ifBlank { tr("Hermes dashboard") } }
    val accentDisplay = when (val acc = AppearanceSettings.accent) {
        is AccentChoice -> acc.title
        is CustomAccentColorPick -> acc.custom.hex
    }
    val languageDisplay = remember(AppLanguageController.selection) {
        if (AppLanguageController.selection == AppLanguages.SYSTEM) tr("System")
        else AppLanguages.shipped.firstOrNull { it.tag == AppLanguageController.selection }?.name ?: AppLanguageController.selection
    }
    val (statusWord, statusColor) = when (socketState) {
        SocketState.Open -> tr("Connected") to ConduitColors.Success
        SocketState.Connecting -> tr("Connecting…") to ConduitColors.Attention
        SocketState.Closed -> tr("Not connected") to ConduitColors.Destructive
    }
    val connectionDetail = if (host.isNotBlank()) "$statusWord · $host" else statusWord
    val savedDashboardsDetail = if (savedDashboardsCount <= 0) {
        tr("Add your first Hermes dashboard")
    } else {
        val countText = trf("%s dashboards", savedDashboardsCount)
        if (activeDashboardName.isNotBlank()) "$activeDashboardName · $countText" else countText
    }

    fun MutableList<SettingsHomeRow>.row(
        id: String, dest: SettingsDestination?, title: String, subtitle: String, icon: ImageVector, tint: Color,
        trailing: String? = null, dot: Color? = null, pill: Pair<String, Color>? = null,
        chevron: Boolean = true, enabled: Boolean = true, anchors: List<String> = emptyList(),
        onClick: (() -> Unit)? = null,
    ) = add(SettingsHomeRow(id, dest, title, subtitle, icon, tint, trailing, dot, pill, chevron, enabled, anchors, onClick ?: { if (dest != null) onOpenDestination(dest, anchors) }))

    val biometricAnchor = listOf(tr("Sign-in"))
    val homeGroups = buildList {
        add(SettingsHomeGroup("talk", tr("Talk to Hermes"), buildList {
            row("chat", CHAT, tr("Chat"), tr("Response behavior, visibility, and timezone"), Icons.AutoMirrored.Rounded.Chat, ConduitColors.Accent)
            row("voice", VOICE, tr("Voice"), tr("Voice mode, who listens and speaks, Read Aloud, calls"), Icons.Rounded.GraphicEq, ConduitColors.Voice)
            if (showsCallsSettings) row("calls", CALLS, tr("Calls from Hermes"), tr("When Hermes may phone you"), Icons.Rounded.PhoneInTalk, ConduitColors.Voice)
        }))
        add(SettingsHomeGroup("hermes", tr("How Hermes works"), buildList {
            row("model", MODEL, tr("Models & providers"), tr("Default model, reasoning, and providers"), Icons.Rounded.AutoAwesome, ConduitColors.Accent)
            row("profile", PROFILE, tr("Edit profile"), tr("Profile-specific preferences"), Icons.Rounded.AccountCircle, ConduitColors.Accent, trailing = activeProfileLabel)
            row("memory", MEMORY, tr("Memory & delegation"), tr("Memory, compression, and child agents"), Icons.Rounded.Psychology, ConduitColors.AccentSoft)
            row("capabilities", CAPABILITIES, tr("Skills & tools"), tr("Skills, tools, connectors, and plugins"), Icons.Rounded.Extension, ConduitColors.Scheduled)
            row("workspace-safety", WORKSPACE_SAFETY, tr("Approvals & safety"), tr("Working directory, approvals, and privacy"), Icons.Rounded.Shield, ConduitColors.Attention)
            row("vault", CREDENTIAL_VAULT, tr("Passwords & logins"), tr("Logins, cards and password managers Hermes signs in with"), Icons.Rounded.Key, ConduitColors.Accent)
            row("advanced", ADVANCED, tr("Advanced"), tr("Turn limits, terminal, and tool output"), Icons.Rounded.Tune, ConduitColors.TextSecondary)
        }))
        add(SettingsHomeGroup("sees", tr("What Hermes can see & do"), buildList {
            if (showsPulseSettings) row("pulse", PULSE, tr("Pulse"), tr("What Hermes would bring up on its own"), Icons.Rounded.WbSunny, ConduitColors.Attention)
            row("health", HEALTH, tr("Health"), tr("Share what Health Connect holds"), Icons.Rounded.Favorite, ConduitColors.Destructive)
            row("location", LOCATION, tr("Location"), tr("Share where you are with Hermes"), Icons.Rounded.LocationOn, ConduitColors.Success)
            if (showsPhoneSettings) row("phone", PHONE, tr("Calendar & phone"), tr("Share your calendar, reminders, Focus and phone status with Hermes"), Icons.Rounded.CalendarMonth, ConduitColors.Accent)
            if (showsShortcutInbox) row("shortcut-inbox", SHORTCUT_INBOX, tr("Shortcuts inbox"), tr("What your automations logged for Hermes"), Icons.Rounded.NotificationsActive, ConduitColors.Scheduled)
            row("screen-question", SCREEN_QUESTION, tr("Ask Hermes About Screen"), tr("Quick Settings tile for screenshots"), Icons.Rounded.PhotoCamera, ConduitColors.Accent)
            row("mini-apps", MINI_APPS, tr("Mini apps"), tr("Apps your agent made for this phone"), Icons.Rounded.Apps, ConduitColors.Accent)
            row("scheduled-jobs", SCHEDULED_JOBS, tr("Scheduled Jobs"), tr("Recurring runs, blueprints & schedules"), Icons.Rounded.Schedule, ConduitColors.Scheduled)
            row("projects", PROJECTS, tr("Projects"), tr("Server-owned workspaces & project folders"), Icons.Rounded.Folder, ConduitColors.AuraText)
            row("workspace-files", WORKSPACE_FILES, tr("Workspace"), tr("Browse host files & folders"), Icons.Rounded.FolderOpen, ConduitColors.AuraText)
            row("artifacts", ARTIFACTS, tr("Artifacts"), tr("Files, images & outputs from chats"), Icons.Rounded.CollectionsBookmark, ConduitColors.Accent)
        }))
        if (showsBotDirectory) {
            add(SettingsHomeGroup("people", tr("People"), buildList {
                row("bot-directory", BOT_DIRECTORY, tr("Bot directory"), tr("Who can find what your bots have"), Icons.Rounded.SmartToy, ConduitColors.Accent)
            }))
        }
        add(SettingsHomeGroup("app", tr("This app"), buildList {
            row("profiles", null, tr("Profiles"), tr("Switch active Hermes profile"), Icons.Rounded.Groups, ConduitColors.Accent, trailing = activeProfileLabel, onClick = onOpenProfiles)
            row("appearance", APPEARANCE, tr("Appearance"), tr("Theme and interface preferences"), Icons.Rounded.Palette, ConduitColors.Accent, trailing = accentDisplay)
            row("notifications", NOTIFICATIONS, tr("Notifications"), tr("Delivery status and setup"), Icons.Rounded.NotificationsActive, ConduitColors.Success, enabled = notificationsAvailable)
            row("permissions", PERMISSIONS, tr("Permissions"), tr("What Conduit can use on this phone"), Icons.Rounded.Security, ConduitColors.Accent)
            row("app-language", APP_LANGUAGE, tr("App Language"), tr("Per-app locale (instant switch)"), Icons.Rounded.Language, ConduitColors.AuraText, trailing = languageDisplay)
            row("biometric-lock", null, tr("Biometric Lock"), tr("Protect saved dashboards with fingerprint or face"), Icons.Rounded.Fingerprint, ConduitColors.Scheduled, pill = if (biometricOn) tr("On") to ConduitColors.Success else null, anchors = biometricAnchor, onClick = { onOpenDestination(CONNECTION, biometricAnchor) })
            row("updates", UPDATES, tr("Updates"), tr("Auto-update, release channel & Wi-Fi preference"), Icons.Rounded.SystemUpdate, ConduitColors.AuraText, trailing = if (!hasAvailableUpdate && currentVersionName.isNotBlank()) "v$currentVersionName" else null, pill = if (hasAvailableUpdate) tr("Update") to ConduitColors.AuraText else null, enabled = updatesAvailable)
        }))
        add(SettingsHomeGroup("server", tr("Server & help"), buildList {
            row("connection", CONNECTION, tr("Connection"), connectionDetail, Icons.Rounded.CloudDone, statusColor, dot = statusColor)
            row("saved-dashboards", SAVED_DASHBOARDS, tr("Saved Dashboards"), savedDashboardsDetail, Icons.Rounded.Dns, ConduitColors.Accent)
            row("connection-setup", CONNECTION_SETUP, tr("Connection Setup"), tr("Test, troubleshoot, or change your connection"), Icons.Rounded.SettingsEthernet, ConduitColors.AuraText)
            row("help-privacy", HELP_PRIVACY, tr("Help & privacy"), tr("App information and data handling"), Icons.Rounded.Info, ConduitColors.TextSecondary)
            row("conduit-desktop", CONDUIT_DESKTOP, tr("Conduit for desktop"), tr("Windows, Mac and Linux"), Icons.Rounded.Computer, ConduitColors.Accent)
            row("diagnostics", DIAGNOSTICS, tr("Diagnostics"), tr("Recent app events, for troubleshooting"), Icons.Rounded.BugReport, ConduitColors.TextSecondary)
            row("sign-out", null, tr("Sign Out of This Dashboard"), dashboardLabel, Icons.AutoMirrored.Rounded.Logout, ConduitColors.Destructive, chevron = false, onClick = onSignOut)
        }))
    }

    val groupsKey = remember(homeGroups) {
        homeGroups.joinToString("\u001E") { g -> g.title + "\u001F" + g.rows.joinToString("\u001F") { "${it.id}:${it.title}:${it.subtitle}:${it.enabled}" } }
    }
    val searchIndex = remember(AppLanguageController.selection, dashboardUrl, state.currentProfile, configSchema, groupsKey, excludedSearchCards, excludedSearchRows) {
        SettingsSearchIndex(SettingsSearchIndexRegistry.buildResults(homeGroups, configSchema, excludedSearchCards, excludedSearchRows))
    }
    val searchResults = remember(searchIndex, query) {
        if (searching) SettingsSearchEngine.search(searchIndex, query) else emptyList()
    }

    fun openResult(result: SettingsSearchResult) {
        focusManager.clearFocus()
        result.homeRowId?.let { id ->
            homeGroups.asSequence().flatMap { it.rows.asSequence() }.firstOrNull { it.id == id }?.onClick?.invoke()
            return
        }
        result.page?.let { onOpenDestination(it, result.anchors) }
    }

    Column(Modifier.fillMaxSize()) {
        ConduitTopBar(
            title = tr("Settings"),
            subtitle = when (socketState) {
                SocketState.Closed -> tr("Offline")
                SocketState.Connecting -> tr("Connecting…")
                SocketState.Open -> if (host.isNotBlank()) "$activeProfileLabel · $host" else trf("%s profile", activeProfileLabel)
            },
            actions = {
                SettingsStatusPill(
                    label = if (socketState == SocketState.Closed) tr("Offline") else statusWord,
                    color = if (socketState == SocketState.Closed) ConduitColors.TextSecondary else statusColor,
                )
            },
        )
        ReadableContentWidth(modifier = Modifier.weight(1f), maxWidth = ConduitReadableWidth.SETTINGS_BASE) {
            Column(Modifier.fillMaxSize()) {
                SettingsSearchField(query, { query = it }, { focusManager.clearFocus() }, Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 6.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().nestedScroll(dismissOnScroll).conduitSoftEdgeFade(top = 8.dp, bottom = 32.dp),
                    contentPadding = PaddingValues(start = ConduitSpacing.ScreenHorizontal, end = ConduitSpacing.ScreenHorizontal, top = 4.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(if (searching) 0.dp else 10.dp),
                ) {
                    if (searching) {
                        item(key = "settings-search-summary") { SettingsSearchSummary(searchResults.size, query) }
                        itemsIndexed(searchResults, key = { _, result -> "res:${result.id}" }) { index, result ->
                            SettingsSearchResultRow(
                                result = result,
                                isFirst = index == 0,
                                isLast = index == searchResults.lastIndex,
                                onOpen = ::openResult,
                            )
                        }
                    } else {
                        if (updateState.hasPendingUpdate()) {
                            item(key = "sec-update-banner") {
                                UpdateAvailableBanner(updateState, onDownloadUpdate, onInstallUpdate, onCancelUpdateDownload, Modifier.padding(vertical = 4.dp))
                            }
                        }
                        homeGroups.forEach { group ->
                            item(key = "sec-${group.id}") {
                                Column(Modifier.fillMaxWidth()) {
                                    ConduitSectionHeader(title = group.title, horizontalPadding = 0.dp)
                                    ConduitSettingsCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.fillMaxWidth()) {
                                            group.rows.forEachIndexed { index, row ->
                                                if (index > 0) ConduitHairlineDivider()
                                                SettingsBadgeRow(
                                                    title = row.title, subtitle = row.subtitle, icon = row.icon, iconTint = row.iconTint,
                                                    trailingValue = row.trailingValue, statusDot = row.statusDot, showChevron = row.showChevron,
                                                    enabled = row.enabled, onClick = row.onClick,
                                                    statusPill = row.statusPill?.let { (lbl, c) -> { SettingsStatusPill(lbl, c) } },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "sec-footer") { SettingsHomeFooter() }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHomeFooter() {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Hermes settings follow the active profile. Appearance, notifications, and privacy controls stay on this device."), style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary, modifier = Modifier.padding(horizontal = 4.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(tr("Hermes Conduit for Android"), style = MaterialTheme.typography.labelMedium, color = ConduitColors.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((icon, label) in listOf(Icons.Rounded.VerifiedUser to tr("Keystore E2EE"), Icons.Rounded.Lock to tr("Write-only secrets"))) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(icon, null, tint = ConduitColors.TextTertiary, modifier = Modifier.size(13.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall, color = ConduitColors.TextTertiary, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsSearchField(query: String, onQueryChange: (String) -> Unit, onSubmit: () -> Unit, modifier: Modifier = Modifier) {
    val placeholder = tr("Search settings")
    val clearLabel = tr("Clear search")
    ConduitGlassSurface(modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Search, null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = ConduitColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
                BasicTextField(
                    value = query, onValueChange = onQueryChange, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
                    cursorBrush = SolidColor(ConduitColors.Accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
                )
            }
            if (query.isNotEmpty()) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { onQueryChange("") }.semantics { contentDescription = clearLabel }, Alignment.Center) {
                    Icon(Icons.Rounded.Close, null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
            } else {
                Spacer(Modifier.width(10.dp))
            }
        }
    }
}

@Composable
internal fun SettingsSearchSummary(count: Int, query: String, modifier: Modifier = Modifier) {
    val trimmed = query.trim()
    val summary = if (count == 0) trf("No matching settings for “%s”", trimmed) else trf("Matching settings: %s", count)
    var announced by remember { mutableStateOf("") }
    LaunchedEffect(trimmed, summary) { delay(700L); announced = summary }

    Box(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) {
        Text(summary, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
        Box(
            Modifier.size(1.dp).semantics {
                liveRegion = LiveRegionMode.Polite
                if (announced.isNotEmpty()) contentDescription = announced
            },
        )
    }
}

@Composable
internal fun SettingsSearchResultRow(
    result: SettingsSearchResult,
    isFirst: Boolean,
    isLast: Boolean,
    onOpen: (SettingsSearchResult) -> Unit,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val maxLines = if (LocalDensity.current.fontScale >= 1.3f) Int.MAX_VALUE else 2
    val interaction = remember(result.id) { MutableInteractionSource() }
    val breadcrumb = result.place.joinToString(" › ")
    val spoken = if (result.place.isEmpty()) result.label else "${result.label}, ${result.place.joinToString(", ")}"
    val topRadius = if (isFirst) ConduitRadius.SettingsCard else 0.dp
    val bottomRadius = if (isLast) ConduitRadius.SettingsCard else 0.dp
    val shape = RoundedCornerShape(topStart = topRadius, topEnd = topRadius, bottomStart = bottomRadius, bottomEnd = bottomRadius)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ConduitColors.CardFill, shape),
    ) {
        if (!isFirst) ConduitHairlineDivider(insetStart = 16.dp, insetEnd = 14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                .conduitPressable(interaction, reduceMotion = reduceMotion)
                .clickable(interaction, ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.08f)), role = Role.Button) {
                    Haptics.selection(view); onOpen(result)
                }
                .padding(horizontal = 16.dp, vertical = 11.dp)
                .semantics(mergeDescendants = true) { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(result.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = ConduitColors.TextPrimary, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                if (breadcrumb.isNotEmpty()) Text(breadcrumb, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = ConduitColors.TextTertiary, modifier = Modifier.size(20.dp))
        }
    }
}
