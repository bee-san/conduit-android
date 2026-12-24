package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.computer.DesktopOffer
import app.conduit.android.data.SavedDashboardEntry
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.CustomHeaderPolicy
import app.conduit.android.net.SocketState
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.CombinedDashboardBadge
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitAddButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.SettingsInfoRow
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.settingsSearchAnchor

/*
 * Settings pages that need no Hermes call: Help & privacy, Connection, and Saved Dashboards.
 * Built directly on the shared Settings chrome (`SettingsSubpageScaffold`,
 * `ConduitSectionHeader`, `ConduitSettingsCard`, `ConduitAccentButton`, `ConfirmationDialog`).
 */

private const val PRIVACY_URL = "https://github.com/twbluenaxela/conduit-android/blob/master/docs/PRIVACY.md"
private const val SUPPORT_URL = "https://github.com/twbluenaxela/conduit-android/issues"
private const val GITHUB_URL = "https://github.com/twbluenaxela/conduit-android"
private const val IOS_GITHUB_URL = "https://github.com/kaishi00/hermes-conduit"
private const val NOTICE_URL = "https://github.com/twbluenaxela/conduit-android/blob/master/NOTICE.md"

/** A settings page's frame: [SettingsSubpageScaffold] wrapping a scrolling column of cards. */
@Composable
internal fun InfoPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr(title),
        onBack = onBack,
    ) {
        item(key = "info-page-content") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
    }
}

/** A titled quiet settings card built on [ConduitSectionHeader] + [ConduitSettingsCard]. */
@Composable
internal fun InfoSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSectionHeader(
            title = tr(title),
            horizontalPadding = 0.dp,
        )
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun Footnote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = ConduitColors.TextSecondary,
    )
}

/** Key-value readout row matching [SettingsInfoRow] with optional colored status dot. */
@Composable
internal fun MetricRow(label: String, value: String, valueColor: Color = ConduitColors.TextPrimary, dot: Color? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = tr(label),
            style = MaterialTheme.typography.bodyMedium,
            color = ConduitColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        if (dot != null) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dot),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.4f, fill = false),
        )
    }
}

@Composable
internal fun LinkRow(title: String, url: String) {
    val uriHandler = LocalUriHandler.current
    val interactionSource = remember { MutableInteractionSource() }
    val rowShape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .conduitPressable(interactionSource = interactionSource)
            .clip(rowShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.Accent.copy(alpha = 0.12f)),
                role = Role.Button,
            ) { runCatching { uriHandler.openUri(url) } }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = tr(title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = ConduitColors.Accent,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = null,
            tint = ConduitColors.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
internal fun ActionButton(label: String, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    val style = if (tint == ConduitColors.Destructive) {
        AccentButtonStyle.DESTRUCTIVE
    } else {
        AccentButtonStyle.TONAL
    }
    ConduitAccentButton(
        label = tr(label),
        onClick = onClick,
        style = style,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun appVersion(context: android.content.Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
}.getOrNull().orEmpty().ifBlank { "—" }

/** Settings > Help & privacy. */
@Composable
fun HelpPrivacyScreen(
    profileName: String,
    onDeleteSavedChats: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember(context) { appVersion(context) }
    var confirming by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Help & privacy"),
        subtitle = trf("v%s", version),
        onBack = onBack,
    ) {
        item(key = "about-app") {
            ConduitSectionHeader(title = tr("Hermes Conduit"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = tr("A touch-first native client for your Hermes gateway."),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                    ConduitHairlineDivider(insetStart = 14.dp)
                    SettingsInfoRow(label = tr("Active profile"), value = profileName)
                    ConduitHairlineDivider(insetStart = 14.dp)
                    SettingsInfoRow(label = tr("Version"), value = version)
                }
            }
        }

        item(key = "data-handling") {
            ConduitSectionHeader(title = tr("Data handling"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Footnote(tr("Conduit connects to the dashboard and gateway you configure. Conversations and attachments are handled by that Hermes installation."))
                    Footnote(tr("Conduit keeps your Chats lists, recent conversations and what each screen last showed on this device, so it opens straight to them while it connects. Each dashboard keeps its own until you sign out of it or remove it."))
                    ConduitAccentButton(
                        label = if (deleted) tr("Saved Chats Deleted") else tr("Delete Saved Chats"),
                        icon = Icons.Rounded.DeleteOutline,
                        style = AccentButtonStyle.DESTRUCTIVE,
                        enabled = !deleted,
                        onClick = { confirming = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "links") {
            ConduitSectionHeader(title = tr("Links"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    LinkRow(tr("Privacy policy"), PRIVACY_URL)
                    ConduitHairlineDivider(insetStart = 4.dp, insetEnd = 4.dp)
                    LinkRow(tr("Support"), SUPPORT_URL)
                    ConduitHairlineDivider(insetStart = 4.dp, insetEnd = 4.dp)
                    LinkRow("GitHub", GITHUB_URL)
                }
            }
        }

        item(key = "open-source") {
            ConduitSectionHeader(title = tr("Open source"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Footnote(tr("Conduit for Android is based on Hermes Conduit for iOS by kaishi00, © 2026 kaishi00, used under the MIT License. The permission notice must stay with copies of it, and it is printed in full in the notice page linked below."))
                    Footnote(tr("The line icons follow the Lucide set (ISC License). Conduit also uses open-source libraries, including Jetpack Compose, OkHttp, Coil, Tink and Firebase Cloud Messaging, under the Apache License 2.0."))
                    LinkRow(tr("License notices"), NOTICE_URL)
                    ConduitHairlineDivider(insetStart = 4.dp, insetEnd = 4.dp)
                    LinkRow(tr("Hermes Conduit for iOS"), IOS_GITHUB_URL)
                }
            }
        }

        item(key = "disclaimer") {
            ConduitSectionHeader(title = tr("Disclaimer"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    Footnote(tr("Hermes Conduit is an independent client and is not affiliated with or endorsed by Nous Research. © 2026 Hermes Conduit."))
                }
            }
        }
    }

    if (confirming) {
        ConfirmationDialog(
            title = tr("Delete the chats saved on this device?"),
            message = tr("This deletes the saved Chats lists, conversation copies, pictures, command notes and what each screen last showed, for every dashboard. Nothing changes on Hermes, and Conduit saves them again as you use it, except the command notes, which Hermes doesn't keep."),
            confirmLabel = tr("Delete Saved Chats"),
            isDestructive = true,
            onConfirm = {
                confirming = false
                onDeleteSavedChats()
                deleted = true
            },
            onDismiss = { confirming = false },
        )
    }
}

private fun statusOf(state: SocketState): Pair<String, Color> = when (state) {
    SocketState.Open -> tr("Connected") to ConduitColors.Success
    SocketState.Connecting -> tr("Connecting…") to ConduitColors.Attention
    SocketState.Closed -> tr("Disconnected") to ConduitColors.Destructive
}

/**
 * Settings > Connection: the server and live status, optional biometric lock toggle,
 * Reconnect, optional Cloudflare Access service token and extra proxy headers, and signing out of this dashboard.
 */
@Composable
fun ConnectionSettingsScreen(
    server: String,
    socketState: SocketState,
    onReconnect: () -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
    /** Null when the phone has no screen lock or biometric to guard with. */
    useBiometrics: Boolean? = null,
    onUseBiometrics: (Boolean) -> Unit = {},
    /** The saved Cloudflare Access Client ID for this dashboard, and whether a secret is saved. */
    cfClientId: String = "",
    cfHasSecret: Boolean = false,
    onSaveCloudflareAccess: (clientId: String, clientSecret: String) -> Unit = { _, _ -> },
    onClearCloudflareAccess: () -> Unit = {},
    onPairComputer: () -> Unit = {},
) {
    val (statusText, statusColor) = statusOf(socketState)
    var cfId by remember(cfClientId) { mutableStateOf(cfClientId) }
    var cfSecret by remember(cfClientId) { mutableStateOf("") }
    var editingHeaders by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    if (editingHeaders) {
        CustomHeadersScreen(serverUrl = server, onClose = { editingHeaders = false })
        return
    }
    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Connection"),
        subtitle = server.ifBlank { null },
        onBack = onBack,
        listState = listState,
        actions = {
            SettingsStatusPill(label = statusText, color = statusColor)
        },
    ) {
        if (useBiometrics != null) {
            item(key = "conn-biometrics") {
                ConduitSectionHeader(title = tr("Sign-in"), horizontalPadding = 0.dp)
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        title = tr("Use biometrics"),
                        subtitle = tr("Your fingerprint, face or screen lock unlocks the saved sign-in when Conduit opens."),
                        icon = Icons.Rounded.Fingerprint,
                        iconTint = ConduitColors.Scheduled,
                        checked = useBiometrics,
                        onCheckedChange = onUseBiometrics,
                    )
                }
            }
        }

        item(key = "conn-details") {
            ConduitSectionHeader(title = tr("Connection"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsInfoRow(label = tr("Server"), value = server.ifBlank { "—" })
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("Status"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                        )
                        SettingsStatusPill(label = statusText, color = statusColor)
                    }
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ConduitAccentButton(
                            label = if (socketState == SocketState.Connecting) tr("Reconnecting…") else tr("Reconnect"),
                            icon = Icons.Rounded.Refresh,
                            style = AccentButtonStyle.TONAL,
                            enabled = socketState != SocketState.Connecting && server.isNotBlank(),
                            onClick = onReconnect,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Footnote(tr("Reconnect only reconnects Conduit."))
                    }
                }
            }
        }

        item(key = "conn-pair-computer") {
            InfoSection(tr("Pair a Computer")) {
                Footnote(pairComputerIntro())
                ActionButton(tr("Pair a Computer"), ConduitColors.Accent, onClick = onPairComputer)
                LinkRow(tr("Get Conduit for desktop"), DesktopOffer.DOWNLOAD_URL)
            }
        }

        item(key = "conn-cloudflare-access") {
            ConduitSectionHeader(title = tr("Cloudflare Access"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Footnote(
                        tr("Only for a dashboard behind Cloudflare Access. Create a service token in Cloudflare Zero Trust and paste its Client ID and secret; the secret stays on this device, bound to this dashboard's address."),
                    )
                    OutlinedTextField(
                        value = cfId,
                        onValueChange = { cfId = it },
                        label = { Text(tr("Cloudflare Client ID")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().noAutofill(),
                    )
                    OutlinedTextField(
                        value = cfSecret,
                        onValueChange = { cfSecret = it },
                        label = { Text(tr("Cloudflare Client Secret")) },
                        placeholder = if (cfHasSecret) {
                            { Text(tr("Saved — leave blank to keep it")) }
                        } else {
                            null
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().noAutofill(),
                    )
                    ConduitAccentButton(
                        label = tr("Save Cloudflare Access Token"),
                        style = AccentButtonStyle.TONAL,
                        onClick = {
                            onSaveCloudflareAccess(cfId, cfSecret)
                            cfSecret = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (cfClientId.isNotBlank() || cfHasSecret) {
                        ConduitAccentButton(
                            label = tr("Clear Cloudflare Access Token"),
                            style = AccentButtonStyle.DESTRUCTIVE,
                            onClick = {
                                cfId = ""
                                cfSecret = ""
                                onClearCloudflareAccess()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Footnote(tr("Reconnect if sign-in was refused."))
                }
            }
        }

        item(key = "conn-extra-headers") {
            val headers = CustomHeaderPolicy.sendable(savedExtraHeaders(server).orEmpty())
            ConduitSectionHeader(title = tr("Extra headers"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) { Footnote(extraHeadersIntro()) }
                    headers.forEach {
                        ConduitHairlineDivider(insetStart = 14.dp)
                        SettingsInfoRow(label = it.name, value = "••••••")
                    }
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ConduitAccentButton(
                            label = if (headers.isEmpty()) tr("Add headers") else tr("Edit headers"),
                            style = AccentButtonStyle.TONAL,
                            enabled = server.isNotBlank(),
                            onClick = { editingHeaders = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Footnote(tr("Reconnect after changing them."))
                    }
                }
            }
        }

        item(key = "conn-signout") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ConduitAccentButton(
                    label = tr("Sign Out of This Dashboard"),
                    icon = Icons.AutoMirrored.Rounded.Logout,
                    style = AccentButtonStyle.DESTRUCTIVE,
                    onClick = onSignOut,
                    modifier = Modifier.fillMaxWidth().settingsSearchAnchor(tr("Sign Out of This Dashboard"), markOutset = 4.dp),
                )
                Footnote(
                    if (server.isNotBlank()) {
                        trf("Signs out of %s and all its profiles on this device.", server)
                    } else {
                        tr("Signs out of this Hermes dashboard and all its profiles on this device.")
                    },
                )
            }
        }

        item(key = "conn-security") {
            Text(
                text = tr("TLS verification is always enforced. Credentials are encrypted on this device and never written to plain preferences."),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * Settings > Saved Dashboards: every dashboard saved on this phone with its badge, live status
 * pill, Open / Sign in, Rename, Remove, and top-bar Add Dashboard button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SavedDashboardsScreen(
    dashboards: List<SavedDashboardEntry>,
    activeId: String?,
    socketState: SocketState,
    onSwitch: (SavedDashboardEntry) -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onRemove: (SavedDashboardEntry) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
) {
    var removing by remember { mutableStateOf<SavedDashboardEntry?>(null) }
    var renaming by remember { mutableStateOf<SavedDashboardEntry?>(null) }
    var newName by remember { mutableStateOf("") }
    val (statusText, statusColor) = statusOf(socketState)

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Saved Dashboards"),
        subtitle = if (dashboards.isEmpty()) null else trf("%s saved", dashboards.size),
        onBack = onBack,
        actions = {
            ConduitAddButton(
                contentDescription = tr("Add Dashboard"),
                onClick = onAdd,
            )
        },
    ) {
        if (dashboards.isEmpty()) {
            item(key = "dashboards-empty") {
                ConduitEmptyState(
                    icon = Icons.Rounded.Dns,
                    title = tr("No saved dashboards yet."),
                    description = tr("Add your first Hermes dashboard"),
                    actionLabel = tr("Add Dashboard"),
                    actionIcon = Icons.Rounded.Add,
                    onAction = onAdd,
                )
            }
        } else {
            item(key = "dashboards-note") {
                Text(
                    text = tr("Each dashboard keeps its own sign-in and cookies on this device."),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            dashboards.forEachIndexed { index, d ->
                item(key = "dashboard-${d.id}") {
                    val active = d.id == activeId
                    val letter = d.displayName.trim().firstOrNull()?.uppercase() ?: "H"
                    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { if (!active) onSwitch(d) },
                                        onLongClickLabel = tr("Rename"),
                                        onLongClick = {
                                            newName = d.name
                                            renaming = d
                                        },
                                    )
                                    .padding(start = 14.dp, end = 8.dp, top = 14.dp, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CombinedDashboardBadge(
                                    letter = letter,
                                    colorIndex = index,
                                    dashboardName = d.displayName,
                                    size = 28.dp,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = d.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = ConduitColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (active) {
                                            SettingsStatusPill(
                                                label = tr("LIVE"),
                                                color = ConduitColors.Accent,
                                            )
                                        }
                                    }
                                    Text(
                                        text = d.baseUrl,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ConduitColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        newName = d.name
                                        renaming = d
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = tr("Rename"),
                                        tint = ConduitColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            ConduitHairlineDivider(insetStart = 14.dp)

                            if (d.username.isNotBlank()) {
                                SettingsInfoRow(label = tr("Signed in as"), value = d.username)
                                ConduitHairlineDivider(insetStart = 14.dp)
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tr("Status"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ConduitColors.TextSecondary,
                                )
                                if (active) {
                                    SettingsStatusPill(label = statusText, color = statusColor)
                                } else {
                                    SettingsStatusPill(
                                        label = if (d.signedIn) tr("Saved sign-in") else tr("Sign in needed"),
                                        color = if (d.signedIn) ConduitColors.TextSecondary else ConduitColors.Attention,
                                    )
                                }
                            }

                            ConduitHairlineDivider(insetStart = 14.dp)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (!active) {
                                    ConduitAccentButton(
                                        label = if (d.signedIn) tr("Open") else tr("Sign in"),
                                        icon = Icons.Rounded.Dns,
                                        style = AccentButtonStyle.TONAL,
                                        onClick = { onSwitch(d) },
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    ConduitAccentButton(
                                        label = tr("Rename"),
                                        icon = Icons.Rounded.Edit,
                                        style = AccentButtonStyle.TONAL,
                                        onClick = {
                                            newName = d.name
                                            renaming = d
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                ConduitAccentButton(
                                    label = tr("Remove"),
                                    icon = Icons.Rounded.DeleteOutline,
                                    style = AccentButtonStyle.DESTRUCTIVE,
                                    onClick = { removing = d },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "dashboards-add-btn") {
                ConduitAccentButton(
                    label = tr("Add Dashboard"),
                    icon = Icons.Rounded.Add,
                    style = AccentButtonStyle.TONAL,
                    onClick = onAdd,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    removing?.let { d ->
        ConfirmationDialog(
            title = trf("Remove %s?", d.displayName),
            message = tr("This dashboard's saved sign-in and cookies will be deleted from this device, and location, health and phone sharing with it stops. Its notifications stop coming to this device. Other dashboards are not affected."),
            confirmLabel = tr("Remove Dashboard"),
            isDestructive = true,
            onConfirm = {
                removing = null
                onRemove(d)
            },
            onDismiss = { removing = null },
        )
    }

    renaming?.let { d ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = tr("Rename"),
                    style = MaterialTheme.typography.titleMedium,
                    color = ConduitColors.TextPrimary,
                )
            },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text(tr("Name")) },
                    placeholder = { Text(SavedDashboardEntry.hostOf(d.baseUrl)) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renaming = null
                        onRename(d.id, newName)
                    },
                ) {
                    Text(tr("Save"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) {
                    Text(tr("Cancel"), color = ConduitColors.TextSecondary)
                }
            },
        )
    }
}
