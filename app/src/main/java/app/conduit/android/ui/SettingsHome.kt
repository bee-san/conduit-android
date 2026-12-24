package app.conduit.android.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.data.ProfileConfigSchema
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentChoice
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSearchField
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.CustomAccentColorPick
import app.conduit.android.ui.theme.LocalShellBottomChrome
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.SettingsBottomClearance
import app.conduit.android.ui.theme.SettingsLanding
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import app.conduit.android.update.AppRelease
import app.conduit.android.update.UpdateState
import app.conduit.android.update.hasPendingUpdate
import kotlinx.coroutines.CancellationException

/** A row of Settings home: the page it opens, and how it looks. */
internal class SettingsHomeRow(
    val page: SettingsPage,
    val title: String,
    val detail: String,
    val icon: ImageVector,
    val tint: Color,
    val value: String? = null,
    val enabled: Boolean = true,
    val statusPill: (@Composable () -> Unit)? = null,
)

internal class SettingsHomeGroup(val title: String, val rows: List<SettingsHomeRow>)

/**
 * Settings home (iOS `SettingsHome`): a search field over six groups of links, in the order the
 * iPhone and the desktop have them. No setting lives here itself, and each page is linked once.
 * Rows only Android has come last in their group.
 */
@Composable
internal fun SettingsTab(
    connection: ConduitConnection,
    profile: String,
    profileLabel: String,
    dashboardUrl: String,
    connected: Boolean,
    savedDashboardsCount: Int,
    notificationsAvailable: Boolean,
    showsPhoneSettings: Boolean,
    showsShortcutInbox: Boolean,
    updateState: UpdateState,
    hasAvailableUpdate: Boolean,
    currentVersionName: String,
    onDownloadUpdate: (AppRelease) -> Unit,
    onInstallUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onOpen: (SettingsPage) -> Unit,
) {
    val host = remember(dashboardUrl) {
        runCatching { Uri.parse(dashboardUrl).host }.getOrNull()
            ?: dashboardUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
    }
    val groups = settingsHomeGroups(
        profileLabel = profileLabel,
        dashboardUrl = dashboardUrl,
        connected = connected,
        savedDashboardsCount = savedDashboardsCount,
        notificationsAvailable = notificationsAvailable,
        showsPhoneSettings = showsPhoneSettings,
        showsShortcutInbox = showsShortcutInbox,
        hasAvailableUpdate = hasAvailableUpdate,
        currentVersionName = currentVersionName,
    )
    // Kept while a result's page is open, so Back comes back to the results.
    var query by rememberSaveable { mutableStateOf("") }
    val searching = query.isNotBlank()
    val results = if (searching) searchSettings(groups, query, connection, profile) else emptyList()
    val open = { page: SettingsPage, titles: List<String> ->
        SettingsLanding.request(titles)
        onOpen(page)
    }
    BackHandler(enabled = query.isNotEmpty()) { query = "" }

    Column(modifier = Modifier.fillMaxSize()) {
        ConduitTopBar(
            title = tr("Settings"),
            subtitle = when {
                !connected -> tr("Offline")
                host.isNotBlank() -> "$profileLabel · $host"
                else -> trf("%s profile", profileLabel)
            },
            actions = {
                SettingsStatusPill(
                    label = if (connected) tr("Connected") else tr("Offline"),
                    color = if (connected) ConduitColors.Success else ConduitColors.TextSecondary,
                )
            },
        )
        ReadableContentWidth(maxWidth = ConduitReadableWidth.SETTINGS_BASE, modifier = Modifier.weight(1f)) {
            Column(modifier = Modifier.fillMaxSize().imePadding()) {
                ConduitSearchField(
                    query = query,
                    onQuery = { query = it },
                    placeholder = tr("Search settings"),
                    modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                )
                // The groups keep their place while the results show, which start at the top for each search.
                val homeList = rememberLazyListState()
                val resultList = rememberSaveable(query, saver = LazyListState.Saver) { LazyListState() }
                LazyColumn(
                    state = if (searching) resultList else homeList,
                    modifier = Modifier.weight(1f).fillMaxWidth().conduitSoftEdgeFade(top = 10.dp, bottom = 32.dp),
                    contentPadding = PaddingValues(
                        start = ConduitSpacing.ScreenHorizontal,
                        end = ConduitSpacing.ScreenHorizontal,
                        top = 8.dp,
                        bottom = maxOf(SettingsBottomClearance, LocalShellBottomChrome.current + 20.dp),
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (searching) {
                        settingsResults(results, query) { open(it.page, it.titles) }
                    } else {
                        if (updateState.hasPendingUpdate()) {
                            item(key = "update-banner") {
                                UpdateAvailableBanner(
                                    state = updateState,
                                    onDownload = onDownloadUpdate,
                                    onInstall = onInstallUpdate,
                                    onCancelDownload = onCancelUpdateDownload,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                            }
                        }
                        settingsGroups(groups) { open(it, emptyList()) }
                    }
                }
            }
        }
    }
}

/** The settings [query] finds: home's rows, the cards on the pages they open, and the config pages' fields. */
@Composable
private fun searchSettings(
    groups: List<SettingsHomeGroup>,
    query: String,
    connection: ConduitConnection,
    profile: String,
): List<SettingsSearchResult> {
    // Every field is searched until Hermes says which ones it has, as the pages show them all until then.
    var schema by remember(profile) { mutableStateOf(ProfileConfigSchema()) }
    LaunchedEffect(profile) {
        try {
            schema = connection.profileConfigSchema()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The pages show every field then, too.
        }
    }
    val rows = groups.flatMap { group -> group.rows.filter { it.enabled }.map { row -> SettingsSearchResult(row.page, row.title, listOf(group.title), words = listOf(row.detail)) } }
    val search = remember(rows, schema) { SettingsSearch(rows + SettingsSearch.settings(rows.associate { it.page to it.label }, schema)) }
    return remember(search, query) { search.search(query) }
}

private fun LazyListScope.settingsGroups(groups: List<SettingsHomeGroup>, onOpen: (SettingsPage) -> Unit) {
    groups.forEach { group ->
        item(key = group.title) {
            ConduitSectionHeader(title = group.title, horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    group.rows.forEachIndexed { index, row ->
                        if (index > 0) ConduitHairlineDivider()
                        SettingsBadgeRow(
                            title = row.title,
                            subtitle = row.detail,
                            icon = row.icon,
                            iconTint = row.tint,
                            trailingValue = row.value,
                            statusPill = row.statusPill,
                            enabled = row.enabled,
                            onClick = { onOpen(row.page) },
                        )
                    }
                }
            }
        }
    }
    item(key = "footer") { TrustFooter() }
}

/** What the search found: how many, which TalkBack reads out as it changes, then each setting with where it is. */
private fun LazyListScope.settingsResults(results: List<SettingsSearchResult>, query: String, onOpen: (SettingsSearchResult) -> Unit) {
    item(key = "summary") {
        Text(
            text = if (results.isEmpty()) trf("No matching settings for “%s”", query.trim()) else trf("Matching settings: %s", results.size),
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (results.isEmpty()) return
    item(key = "results") {
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column {
                results.forEachIndexed { index, result ->
                    if (index > 0) ConduitHairlineDivider(insetStart = 14.dp)
                    SettingsResultRow(result) { onOpen(result) }
                }
            }
        }
    }
}

@Composable
private fun SettingsResultRow(result: SettingsSearchResult, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = result.label, style = MaterialTheme.typography.bodyLarge, color = ConduitColors.TextPrimary)
            Text(
                text = result.place.joinToString(" › "),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                modifier = Modifier.semantics { contentDescription = result.place.joinToString() },
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = ConduitColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun settingsHomeGroups(
    profileLabel: String,
    dashboardUrl: String,
    connected: Boolean,
    savedDashboardsCount: Int,
    notificationsAvailable: Boolean,
    showsPhoneSettings: Boolean,
    showsShortcutInbox: Boolean,
    hasAvailableUpdate: Boolean,
    currentVersionName: String,
): List<SettingsHomeGroup> = listOf(
    SettingsHomeGroup(
        tr("Talk to Hermes"),
        listOf(
            SettingsHomeRow(SettingsPage.CHAT, tr("Chat"), tr("Response behavior, visibility, and timezone"), Icons.AutoMirrored.Rounded.Chat, ConduitColors.Accent),
            SettingsHomeRow(SettingsPage.VOICE, tr("Voice"), tr("Voice mode, who listens and speaks, Read Aloud, calls"), Icons.Rounded.GraphicEq, ConduitColors.Voice),
            SettingsHomeRow(SettingsPage.CALLS, tr("Calls from Hermes"), tr("When Hermes may phone you"), Icons.Rounded.PhoneInTalk, ConduitColors.Voice),
        ),
    ),
    SettingsHomeGroup(
        tr("How Hermes works"),
        listOf(
            SettingsHomeRow(SettingsPage.MODELS, tr("Models & providers"), tr("Default model, reasoning, and providers"), Icons.Rounded.AutoAwesome, ConduitColors.Accent),
            SettingsHomeRow(SettingsPage.MEMORY, tr("Memory & delegation"), tr("Memory, compression, and child agents"), Icons.Rounded.Psychology, ConduitColors.AccentSoft),
            SettingsHomeRow(SettingsPage.SKILLS, tr("Skills & tools"), tr("Skills, tools, connectors, and plugins"), Icons.Rounded.Extension, ConduitColors.Scheduled),
            SettingsHomeRow(SettingsPage.APPROVALS, tr("Approvals & safety"), tr("Working directory, approvals, and privacy"), Icons.Rounded.Shield, ConduitColors.Attention),
            SettingsHomeRow(SettingsPage.ADVANCED, tr("Advanced"), tr("Turn limits, terminal, and tool output"), Icons.Rounded.Tune, ConduitColors.TextSecondary),
        ),
    ),
    SettingsHomeGroup(
        tr("What Hermes can see & do"),
        listOfNotNull(
            SettingsHomeRow(SettingsPage.PULSE, tr("Pulse"), tr("What Hermes would bring up on its own"), Icons.Rounded.WbSunny, ConduitColors.Attention),
            SettingsHomeRow(SettingsPage.HEALTH, tr("Health"), tr("Share what Health Connect holds"), Icons.Rounded.Favorite, ConduitColors.Destructive),
            SettingsHomeRow(SettingsPage.LOCATION, tr("Location"), tr("Share where you are with Hermes"), Icons.Rounded.LocationOn, ConduitColors.Success),
            SettingsHomeRow(SettingsPage.PHONE, tr("Calendar & phone"), tr("Calendar, reminders, alarms, Focus, people & shortcuts"), Icons.Rounded.CalendarMonth, ConduitColors.Accent)
                .takeIf { showsPhoneSettings },
            SettingsHomeRow(SettingsPage.SHORTCUTS, tr("Shortcuts inbox"), tr("What your automations logged for Hermes"), Icons.Rounded.Inbox, ConduitColors.Scheduled)
                .takeIf { showsShortcutInbox },
            SettingsHomeRow(SettingsPage.SCREEN_QUESTION, tr("Ask Hermes About Screen"), tr("Quick Settings tile for screenshots"), Icons.Rounded.PhotoCamera, ConduitColors.Accent),
            SettingsHomeRow(SettingsPage.MINI_APPS, tr("Mini apps"), tr("Apps your agent made for this phone"), Icons.Rounded.Apps, ConduitColors.Accent),
            SettingsHomeRow(SettingsPage.JOBS, tr("Scheduled Jobs"), tr("Recurring runs, blueprints & schedules"), Icons.Rounded.Schedule, ConduitColors.Scheduled),
            SettingsHomeRow(SettingsPage.PROJECTS, tr("Projects"), tr("Server-owned workspaces & project folders"), Icons.Rounded.Folder, ConduitColors.AuraText),
            SettingsHomeRow(SettingsPage.WORKSPACE, tr("Workspace"), tr("Browse host files & folders"), Icons.Rounded.FolderOpen, ConduitColors.AuraText),
            SettingsHomeRow(SettingsPage.ARTIFACTS, tr("Artifacts"), tr("Files, images & outputs from chats"), Icons.Rounded.CollectionsBookmark, ConduitColors.Accent),
        ),
    ),
    SettingsHomeGroup(
        tr("People"),
        listOf(
            SettingsHomeRow(SettingsPage.DIRECTORY, tr("Bot directory"), tr("Who can find what your bots have"), Icons.Rounded.SmartToy, ConduitColors.Accent),
        ),
    ),
    SettingsHomeGroup(
        tr("This app"),
        listOf(
            SettingsHomeRow(SettingsPage.PROFILES, tr("Profiles"), tr("Switch active Hermes profile"), Icons.Rounded.People, ConduitColors.Accent, value = profileLabel),
            SettingsHomeRow(
                SettingsPage.APPEARANCE, tr("Appearance"), tr("Theme and interface preferences"), Icons.Rounded.Palette, ConduitColors.Accent,
                value = when (val accent = AppearanceSettings.accent) {
                    is AccentChoice -> accent.title
                    is CustomAccentColorPick -> accent.custom.hex
                },
            ),
            SettingsHomeRow(
                SettingsPage.NOTIFICATIONS, tr("Notifications"), tr("Delivery status and setup"), Icons.Rounded.NotificationsActive, ConduitColors.Success,
                enabled = notificationsAvailable,
            ),
            SettingsHomeRow(
                SettingsPage.UPDATES, tr("Updates"), tr("Auto-update, release channel & Wi-Fi preference"), Icons.Rounded.SystemUpdate, ConduitColors.AuraText,
                value = "v$currentVersionName".takeIf { !hasAvailableUpdate && currentVersionName.isNotBlank() },
                statusPill = if (hasAvailableUpdate) {
                    { SettingsStatusPill(label = tr("Update"), color = ConduitColors.AuraText) }
                } else {
                    null
                },
            ),
        ),
    ),
    SettingsHomeGroup(
        tr("Server & help"),
        listOf(
            SettingsHomeRow(
                SettingsPage.CONNECTION, tr("Connection"), dashboardUrl.ifBlank { tr("No active dashboard") }, Icons.Rounded.CloudDone,
                if (connected) ConduitColors.Success else ConduitColors.TextSecondary,
                value = if (connected) tr("Live") else tr("Offline"),
            ),
            SettingsHomeRow(
                SettingsPage.DASHBOARDS, tr("Saved Dashboards"), tr("Switch, rename or sign out dashboards"), Icons.Rounded.Dns, ConduitColors.Accent,
                value = savedDashboardsCount.takeIf { it > 0 }?.toString(),
            ),
            SettingsHomeRow(SettingsPage.SETUP, tr("Connection Setup"), tr("Test, troubleshoot, or change your connection"), Icons.Rounded.SettingsEthernet, ConduitColors.AuraText),
            SettingsHomeRow(SettingsPage.HELP, tr("Help & privacy"), tr("App information and data handling"), Icons.Rounded.Info, ConduitColors.TextSecondary),
            SettingsHomeRow(SettingsPage.DESKTOP, tr("Conduit for desktop"), tr("Windows, Mac and Linux"), Icons.Rounded.Computer, ConduitColors.Accent),
            SettingsHomeRow(SettingsPage.DIAGNOSTICS, tr("Diagnostics"), tr("Recent app events, for troubleshooting"), Icons.Rounded.BugReport, ConduitColors.TextSecondary),
        ),
    ),
)

@Composable
private fun TrustFooter() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = tr("Hermes Conduit for Android"),
            style = MaterialTheme.typography.labelMedium,
            color = ConduitColors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TrustBadgeHint(icon = Icons.Rounded.VerifiedUser, label = tr("Keystore E2EE"))
            TrustBadgeHint(icon = Icons.Rounded.Lock, label = tr("Write-only secrets"))
        }
    }
}

@Composable
private fun TrustBadgeHint(icon: ImageVector, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ConduitColors.TextTertiary,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = ConduitColors.TextTertiary,
            maxLines = 1,
        )
    }
}
