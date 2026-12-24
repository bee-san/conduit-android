package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.SettingsInfoRow
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.update.AppRelease
import app.conduit.android.update.AppUpdateController
import app.conduit.android.update.AutoDownloadDeferredReason
import app.conduit.android.update.UpdateChannel
import app.conduit.android.update.UpdateNetworkState
import app.conduit.android.update.UpdateSettingsValues
import app.conduit.android.update.UpdateState
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Top-of-Settings banner alerting the user to an available, downloading, or ready app update.
 *
 * Uses [ConduitGlassSurface] + [ConduitColors.AuraText] so it matches Conduit's active theme
 * in both light and dark modes.
 */
@Composable
fun UpdateAvailableBanner(
    state: UpdateState,
    onDownload: (AppRelease) -> Unit,
    onInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        is UpdateState.Available -> {
            val subtitle = when {
                state.deferredReason == AutoDownloadDeferredReason.DATA_SAVER ->
                    tr("Auto-update is off while Data Saver is enabled.")
                state.deferredReason == AutoDownloadDeferredReason.WAITING_FOR_WIFI ->
                    tr("Waiting for Wi-Fi to download automatically.")
                state.deferredReason == AutoDownloadDeferredReason.METERED_WIFI ->
                    tr("Waiting for unmetered Wi-Fi to download automatically.")
                state.release.isPrerelease ->
                    tr("Pre-release build from GitHub")
                else ->
                    formatSizeOrNull(state.release.apkAsset.sizeBytes)
            }
            UpdateBannerShell(
                tone = ConduitColors.AuraText,
                icon = Icons.Rounded.SystemUpdate,
                title = trf("An update is available! Version %s", state.release.versionName),
                subtitle = subtitle,
                modifier = modifier,
            ) {
                ConduitAccentButton(
                    label = tr("Download"),
                    icon = Icons.Rounded.Download,
                    style = AccentButtonStyle.PRIMARY,
                    onClick = { onDownload(state.release) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        is UpdateState.Downloading -> {
            val progressText = formatDownloadProgress(state.bytesDownloaded, state.totalBytes)
            UpdateBannerShell(
                tone = ConduitColors.AuraText,
                icon = Icons.Rounded.Download,
                title = trf("Downloading version %s…", state.release.versionName),
                subtitle = progressText,
                modifier = modifier,
            ) {
                val fraction = state.progress
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50)),
                        color = ConduitColors.Accent,
                        trackColor = ConduitColors.TextPrimary.copy(alpha = 0.10f),
                        strokeCap = StrokeCap.Round,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50)),
                        color = ConduitColors.Accent,
                        trackColor = ConduitColors.TextPrimary.copy(alpha = 0.10f),
                        strokeCap = StrokeCap.Round,
                    )
                }
                Spacer(Modifier.height(10.dp))
                ConduitAccentButton(
                    label = tr("Cancel"),
                    icon = Icons.Rounded.Close,
                    style = AccentButtonStyle.TONAL,
                    onClick = onCancelDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        is UpdateState.ReadyToInstall -> {
            UpdateBannerShell(
                tone = ConduitColors.Success,
                icon = Icons.Rounded.InstallMobile,
                title = trf("Update ready! Version %s", state.release.versionName),
                subtitle = tr("Downloaded and verified. Tap Install to update Conduit."),
                modifier = modifier,
            ) {
                ConduitAccentButton(
                    label = tr("Install"),
                    icon = Icons.Rounded.InstallMobile,
                    style = AccentButtonStyle.PRIMARY,
                    onClick = onInstall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        is UpdateState.NeedsInstallPermission -> {
            UpdateBannerShell(
                tone = ConduitColors.Attention,
                icon = Icons.Rounded.InstallMobile,
                title = trf("Update ready! Version %s", state.release.versionName),
                subtitle = tr("Allow Conduit to install apps in Android settings to finish updating."),
                modifier = modifier,
            ) {
                ConduitAccentButton(
                    label = tr("Install"),
                    icon = Icons.Rounded.InstallMobile,
                    style = AccentButtonStyle.PRIMARY,
                    onClick = onInstall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        is UpdateState.Error -> {
            val release = state.release ?: return
            UpdateBannerShell(
                tone = ConduitColors.Destructive,
                icon = Icons.Rounded.ErrorOutline,
                title = trf("Update failed (v%s)", release.versionName),
                subtitle = state.message,
                modifier = modifier,
            ) {
                ConduitAccentButton(
                    label = tr("Download"),
                    icon = Icons.Rounded.Download,
                    style = AccentButtonStyle.TONAL,
                    onClick = { onDownload(release) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        UpdateState.Idle,
        UpdateState.Checking,
        is UpdateState.UpToDate,
        -> Unit
    }
}

@Composable
private fun UpdateBannerShell(
    tone: androidx.compose.ui.graphics.Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val badgeShape = RoundedCornerShape(10.dp)
    ConduitGlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = ConduitRadius.Banner,
        tint = tone.copy(alpha = 0.10f),
        borderColor = tone.copy(alpha = 0.35f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(badgeShape)
                        .background(tone.copy(alpha = 0.16f))
                        .border(0.5.dp, tone.copy(alpha = 0.32f), badgeShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tone,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            content()
        }
    }
}

/**
 * Dialog shown whenever a downloaded APK is ready to install but Android's
 * "Install unknown apps" permission has not yet been granted to Conduit.
 */
@Composable
fun UpdateInstallPermissionDialog(
    controller: AppUpdateController,
) {
    val updateState by controller.state.collectAsStateWithLifecycle()
    val pending = updateState as? UpdateState.NeedsInstallPermission ?: return

    ConfirmationDialog(
        title = tr("Allow app installs"),
        message = trf(
            "Version %s is downloaded and verified. Enable \"Allow from this source\" for Conduit in Android settings to finish installing.",
            pending.release.versionName,
        ),
        confirmLabel = tr("Open Settings"),
        dismissLabel = tr("Later"),
        onConfirm = { controller.openInstallPermissionSettings() },
        onDismiss = { controller.dismissInstallPermissionPrompt() },
    )
}

/** Settings > Updates subpage. */
@Composable
fun UpdatesSettingsScreen(
    controller: AppUpdateController,
    onBack: () -> Unit,
) {
    val updateState by controller.state.collectAsStateWithLifecycle()
    val settings by controller.settings.collectAsStateWithLifecycle()
    val networkState by controller.networkState.collectAsStateWithLifecycle()
    val lastCheckedAt by controller.lastCheckedAtMillis.collectAsStateWithLifecycle()

    UpdatesSettingsContent(
        currentVersionName = controller.currentVersionName,
        repo = controller.repo,
        state = updateState,
        settings = settings,
        networkState = networkState,
        lastCheckedAtMillis = lastCheckedAt,
        onCheckNow = { controller.checkForUpdates(manual = true) },
        onDownload = controller::downloadUpdate,
        onInstall = controller::installReadyUpdate,
        onCancelDownload = controller::cancelDownload,
        onSetAutoUpdate = controller::setAutoUpdateEnabled,
        onSetWifiOnly = controller::setWifiOnly,
        onSetChannel = controller::setChannel,
        onBack = onBack,
    )
}

@Composable
internal fun UpdatesSettingsContent(
    currentVersionName: String,
    repo: String,
    state: UpdateState,
    settings: UpdateSettingsValues,
    networkState: UpdateNetworkState,
    lastCheckedAtMillis: Long,
    onCheckNow: () -> Unit,
    onDownload: (AppRelease) -> Unit,
    onInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onSetAutoUpdate: (Boolean) -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetChannel: (UpdateChannel) -> Unit,
    onBack: () -> Unit,
) {
    val dataSaverOn = networkState.isDataSaverEnabled
    val effectiveAutoUpdate = settings.effectiveAutoUpdate(dataSaverOn)
    val isChecking = state is UpdateState.Checking
    val isDownloading = state is UpdateState.Downloading

    val (pillLabel, pillColor) = when (state) {
        UpdateState.Checking -> tr("Checking…") to ConduitColors.Attention
        is UpdateState.Available -> trf("v%s", state.release.versionName) to ConduitColors.AuraText
        is UpdateState.Downloading -> tr("Downloading") to ConduitColors.AuraText
        is UpdateState.ReadyToInstall,
        is UpdateState.NeedsInstallPermission,
        -> tr("Ready") to ConduitColors.Success
        is UpdateState.UpToDate -> tr("Up to date") to ConduitColors.Success
        is UpdateState.Error -> tr("Error") to ConduitColors.Destructive
        UpdateState.Idle -> trf("v%s", currentVersionName.ifBlank { "—" }) to ConduitColors.TextSecondary
    }

    val statusText = when (state) {
        UpdateState.Idle -> tr("Not checked yet")
        UpdateState.Checking -> tr("Checking GitHub Releases…")
        is UpdateState.UpToDate -> tr("You're on the latest version")
        is UpdateState.Available -> trf("Version %s available", state.release.versionName)
        is UpdateState.Downloading -> trf("Downloading version %s…", state.release.versionName)
        is UpdateState.ReadyToInstall -> trf("Version %s ready to install", state.release.versionName)
        is UpdateState.NeedsInstallPermission -> tr("Install permission required")
        is UpdateState.Error -> state.message
    }

    val activeRelease = when (state) {
        is UpdateState.Available -> state.release
        is UpdateState.Downloading -> state.release
        is UpdateState.ReadyToInstall -> state.release
        is UpdateState.NeedsInstallPermission -> state.release
        is UpdateState.Error -> state.release
        else -> null
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Updates"),
        subtitle = trf("v%s", currentVersionName.ifBlank { "—" }),
        onBack = onBack,
        actions = {
            SettingsStatusPill(label = pillLabel, color = pillColor)
        },
    ) {
        // Active update banner (available, downloading, ready, or failed download)
        if (activeRelease != null) {
            item(key = "updates-banner") {
                UpdateAvailableBanner(
                    state = state,
                    onDownload = onDownload,
                    onInstall = onInstall,
                    onCancelDownload = onCancelDownload,
                )
            }
        } else if (state is UpdateState.Error) {
            item(key = "updates-error") {
                SettingsNoticeBanner(
                    message = state.message,
                    isError = true,
                )
            }
        }

        // Release notes preview when a newer release has notes
        if (activeRelease != null && activeRelease.notes.isNotBlank()) {
            item(key = "updates-notes") {
                ConduitSectionHeader(title = tr("What's new"), horizontalPadding = 0.dp)
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    MarkdownContent(
                        content = releaseNotesForDisplay(activeRelease.notes),
                        textColor = ConduitColors.TextSecondary,
                        modifier = Modifier.padding(14.dp),
                        compact = true,
                    )
                }
            }
        }

        // Version & manual check card
        item(key = "updates-status") {
            ConduitSectionHeader(title = tr("App version"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsInfoRow(
                        label = tr("Installed version"),
                        value = if (currentVersionName.isBlank()) "—" else "v$currentVersionName",
                    )
                    ConduitHairlineDivider(insetStart = 14.dp)
                    SettingsInfoRow(label = tr("Status"), value = statusText)
                    if (lastCheckedAtMillis > 0L) {
                        ConduitHairlineDivider(insetStart = 14.dp)
                        SettingsInfoRow(
                            label = tr("Last checked"),
                            value = formatLastChecked(lastCheckedAtMillis),
                        )
                    }
                    ConduitHairlineDivider(insetStart = 14.dp)
                    SettingsInfoRow(label = tr("Repository"), value = repo)
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ConduitAccentButton(
                            label = if (isChecking) tr("Checking…") else tr("Check for Updates"),
                            icon = Icons.Rounded.Refresh,
                            style = AccentButtonStyle.TONAL,
                            enabled = !isChecking && !isDownloading,
                            onClick = onCheckNow,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Footnote(tr("Downloaded APK files are stored in the app cache and cleaned up automatically after updating."))
                    }
                }
            }
        }

        // Automatic update toggles
        item(key = "updates-auto") {
            ConduitSectionHeader(title = tr("Automatic updates"), horizontalPadding = 0.dp)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (dataSaverOn) {
                    SettingsNoticeBanner(
                        message = tr("Android Data Saver is on, so auto-updates are turned off."),
                    )
                }
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsToggleRow(
                            title = tr("Auto-update"),
                            subtitle = if (dataSaverOn) {
                                tr("Turned off while Android Data Saver is on")
                            } else {
                                tr("Automatically download new releases and prompt to install")
                            },
                            icon = Icons.Rounded.SystemUpdate,
                            iconTint = ConduitColors.AuraText,
                            checked = effectiveAutoUpdate,
                            enabled = !dataSaverOn,
                            onCheckedChange = onSetAutoUpdate,
                        )
                        ConduitHairlineDivider()
                        SettingsToggleRow(
                            title = tr("Only update on Wi-Fi"),
                            subtitle = tr("Wait for unmetered Wi-Fi before downloading updates automatically"),
                            icon = Icons.Rounded.Wifi,
                            iconTint = ConduitColors.Success,
                            checked = settings.wifiOnly,
                            enabled = effectiveAutoUpdate,
                            onCheckedChange = onSetWifiOnly,
                        )
                    }
                }
            }
        }

        // Release channel picker (Stable vs Pre-release)
        item(key = "updates-channel") {
            ConduitSectionHeader(title = tr("Release channel"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSegmentedBar(
                        options = listOf(UpdateChannel.STABLE, UpdateChannel.PRERELEASE),
                        selectedOption = settings.channel,
                        labelOf = { channel ->
                            when (channel) {
                                UpdateChannel.STABLE -> tr("Stable")
                                UpdateChannel.PRERELEASE -> tr("Pre-release")
                            }
                        },
                        onSelect = onSetChannel,
                    )
                    Footnote(
                        when (settings.channel) {
                            UpdateChannel.STABLE -> tr("Receives stable GitHub releases.")
                            UpdateChannel.PRERELEASE -> tr("Includes pre-release test builds ahead of stable releases.")
                        },
                    )
                }
            }
        }
    }
}

/**
 * Bounds the What's-new preview without cutting a Markdown line in half: a
 * mid-link or mid-bullet cut would render as literal markers once the notes
 * go through [MarkdownContent]. Keeps the plain-text card's 1200-char budget
 * (a pathological release body should not make this preview compose
 * unbounded blocks); v0.2.4's ~600-char Highlights block sits well inside it.
 */
internal fun releaseNotesForDisplay(notes: String, maxChars: Int = 1200): String {
    if (notes.length <= maxChars) return notes
    val lineBoundary = notes.lastIndexOf('\n', maxChars)
    if (lineBoundary <= 0) return notes.take(maxChars)
    return notes.substring(0, lineBoundary).trimEnd()
}

private fun formatDownloadProgress(downloaded: Long, total: Long): String {
    val downMb = downloaded / (1024.0 * 1024.0)
    return if (total > 0L) {
        val totalMb = total / (1024.0 * 1024.0)
        val pct = ((downloaded * 100L) / total).coerceIn(0L, 100L)
        String.format(Locale.getDefault(), "%.1f / %.1f MB (%d%%)", downMb, totalMb, pct)
    } else {
        String.format(Locale.getDefault(), "%.1f MB", downMb)
    }
}

private fun formatSizeOrNull(sizeBytes: Long): String? {
    if (sizeBytes <= 0L) return null
    val mb = sizeBytes / (1024.0 * 1024.0)
    return String.format(Locale.getDefault(), "%.1f MB", mb)
}

private fun formatLastChecked(timestampMillis: Long): String = runCatching {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestampMillis))
}.getOrDefault("—")
