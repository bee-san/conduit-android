package app.conduit.android.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.conduit.android.ConduitApp
import app.conduit.android.data.PulseQuietReason
import app.conduit.android.data.PulseRest
import app.conduit.android.data.formattingLocale
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.push.ActivePushTransport
import app.conduit.android.push.FirebaseConfigFile
import app.conduit.android.push.NotificationBadgeMode
import app.conduit.android.push.NotificationDetail
import app.conduit.android.push.NotificationPreferences
import app.conduit.android.push.PairedDevice
import app.conduit.android.push.PairedGatewayInfo
import app.conduit.android.push.ProfilePairing
import app.conduit.android.push.PushPairingClient
import app.conduit.android.push.PushTransportPreference
import app.conduit.android.push.UnifiedPushDistributor
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.LocalSettingsLanding
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import java.text.DateFormat
import java.util.Date

/**
 * Settings > Notifications: Notifications settings UI built on `SettingsSubpageScaffold`
 * with Pulse quiet-mode banner, master notifications toggle & active transport status,
 * Send Test Notification, Push Transport selector (`Auto` / `Direct` / `UnifiedPush` / `FCM`),
 * UnifiedPush distributor picker, Lock-Screen Privacy, End-to-End Encryption status & rotation,
 * Paired Gateways management (Main / Remove), collapsible Advanced Push Relay section, and
 * Android Notification Channels shortcut.
 */
@Composable
fun PairingScreen(
    pairing: PushPairingClient,
    profile: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val pulseQuietClient = remember(context.applicationContext) {
        val app = context.applicationContext as? ConduitApp
        app?.let { conduitApp ->
            object : PulseQuietClient {
                override suspend fun loadQuietState(): PulseQuietStatus {
                    val api = conduitApp.conduitConnection.pulseApi() ?: return PulseQuietStatus()
                    val page = api.feed(proposals = false, looks = false)
                    return PulseQuietStatus(
                        quietNow = page.quietNow,
                        quietEndsAt = page.quietEndsAt,
                    )
                }

                override suspend fun clearQuiet(): PulseQuietStatus {
                    val api = conduitApp.conduitConnection.pulseApi() ?: return PulseQuietStatus()
                    val updated = api.update(buildJsonObject { put("quiet_until", JsonNull) })
                    return PulseQuietStatus(
                        quietNow = updated.quietNow,
                        quietEndsAt = updated.quietEndsAt,
                    )
                }
            }
        }
    }

    val vm: PairingViewModel = viewModel(
        key = "pairing-$profile",
        factory = viewModelFactory {
            initializer { PairingViewModel(pairing, profile, pulseQuietClient, context.packageName) }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)

    var advancedExpanded by rememberSaveable(profile) {
        mutableStateOf(
            state.transportPreference == PushTransportPreference.FCM ||
                state.relayUrl.isNotBlank() ||
                state.relayDraft.isNotBlank() ||
                state.relayDraftInvalid ||
                state.hasStoredFirebaseConfig,
        )
    }
    LaunchedEffect(state.transportPreference, state.relayDraftInvalid) {
        if (state.transportPreference == PushTransportPreference.FCM || state.relayDraftInvalid) {
            advancedExpanded = true
        }
    }

    // POST_NOTIFICATIONS is asked for (API 33+) before notifications turn on or a test push posts.
    var pendingPermissionAction by remember { mutableStateOf<NotificationPermissionAction?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingPermissionAction
        pendingPermissionAction = null
        if (!granted) {
            vm.onPermissionDenied()
        } else {
            when (action) {
                NotificationPermissionAction.ENABLE, null -> vm.enable()
                NotificationPermissionAction.TEST -> vm.sendTestNotification()
            }
        }
    }

    // The file picker stays registered at this level so a result delivered
    // after recreation still lands; a launcher nested in the advanced
    // section would be gone while that section is collapsed or off-screen.
    val firebaseFileScope = rememberCoroutineScope()
    val chooseFirebaseFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        advancedExpanded = true
        if (uri == null) return@rememberLauncherForActivityResult
        firebaseFileScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { FirebaseConfigFile.read(it) }
                }.getOrNull()
            }
            vm.importFirebaseConfigFile(text)
        }
    }
    val needsNotificationPermission = {
        Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    }
    val onSwitch = { on: Boolean ->
        when {
            !on -> vm.disable()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && needsNotificationPermission() -> {
                pendingPermissionAction = NotificationPermissionAction.ENABLE
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> vm.enable()
        }
    }
    val onSendTest = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && needsNotificationPermission()) {
            pendingPermissionAction = NotificationPermissionAction.TEST
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.sendTestNotification()
        }
    }

    var confirmRemoveGateway by remember { mutableStateOf<PairedGatewayInfo?>(null) }

    val topSubtitle = when {
        state.working -> tr("Updating…")
        state.isRegistered -> state.activeTransport.title
        else -> tr("Off")
    }
    val showUnifiedPushCard = state.transportPreference == PushTransportPreference.UNIFIED_PUSH ||
        (state.transportPreference == PushTransportPreference.AUTO && state.distributors.isNotEmpty())
    val gatewayCount = maxOf(state.pairedGateways.size, state.devices.size)

    SettingsSubpageScaffold(
        title = tr("Notifications"),
        subtitle = topSubtitle,
        onBack = onBack,
        modifier = modifier,
        actions = {
            ConduitControlCapsule {
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = tr("Refresh"),
                    enabled = !state.readingStatus && !state.working,
                    onClick = vm::refreshAll,
                )
            }
        },
    ) {
        // 1. Pulse Quiet Mode Banner (when Pulse is currently quieted)
        state.pulseQuietNow?.let { quietReason ->
            item(key = "pairing-pulse-quiet") {
                PulseQuietNoticeBanner(
                    reason = quietReason,
                    endsAt = state.pulseQuietEndsAt,
                    resuming = state.resumingPulse,
                    onResume = vm::resumePulse,
                )
            }
        }
        state.pulseError?.let { error ->
            item(key = "pairing-pulse-error") {
                SettingsNoticeBanner(message = error, isError = true)
            }
        }

        // 2. Master Notifications Card + Active Transport Status + Send Test Notification
        item(key = "pairing-this-phone") {
            ConduitSectionHeader(title = tr("This phone"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        title = tr("Notifications"),
                        subtitle = when {
                            state.working -> tr("Updating…")
                            state.isRegistered -> trf("Enabled · %s", state.activeTransport.title)
                            else -> tr("Off")
                        },
                        icon = Icons.Rounded.NotificationsActive,
                        iconTint = if (state.isRegistered) ConduitColors.Success else ConduitColors.TextSecondary,
                        checked = state.isRegistered,
                        enabled = !state.working,
                        onCheckedChange = onSwitch,
                    )
                    ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                    ActiveTransportStatusBlock(
                        state = state,
                        onSendTest = onSendTest,
                    )
                }
            }
        }

        // 3. Push Transport Selector (Auto / Direct / UnifiedPush / FCM)
        item(key = "pairing-transport") {
            ConduitSectionHeader(title = tr("Push transport"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                PushTransportSelectorCardContent(
                    state = state,
                    onSelect = vm::setTransportPreference,
                )
            }
        }

        // 4. UnifiedPush Distributors Card (when UnifiedPush selected or distributors installed under Auto)
        if (showUnifiedPushCard) {
            item(key = "pairing-unifiedpush") {
                ConduitSectionHeader(
                    title = tr("UnifiedPush distributors"),
                    count = state.distributors.size.takeIf { it > 0 },
                    horizontalPadding = 0.dp,
                    trailing = {
                        if (!state.selectedDistributor.isNullOrBlank()) {
                            SettingsStatusPill(
                                label = if (!state.unifiedPushEndpoint.isNullOrBlank()) {
                                    tr("Connected")
                                } else {
                                    tr("Pending")
                                },
                                color = if (!state.unifiedPushEndpoint.isNullOrBlank()) {
                                    ConduitColors.Success
                                } else {
                                    ConduitColors.Attention
                                },
                            )
                        }
                    },
                )
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    UnifiedPushDistributorsContent(
                        state = state,
                        onSelectDistributor = vm::selectUnifiedPushDistributor,
                        onRefresh = vm::refreshDistributors,
                    )
                }
            }
        }

        // 5. Direct Live Background Connection (when Direct Connection is active)
        if (state.activeTransport == ActivePushTransport.DIRECT) {
            item(key = "pairing-direct-live") {
                ConduitSectionHeader(title = tr("Background delivery"), horizontalPadding = 0.dp)
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsToggleRow(
                            title = tr("Instant background delivery"),
                            subtitle = if (state.liveBackgroundEnabled) {
                                tr("Keeps a quiet Direct Connection to Hermes for instant replies, Bot Chat, approvals, and calls.")
                            } else {
                                tr("Off · falls back to ~15 min periodic background checks (calls may miss while backgrounded).")
                            },
                            icon = Icons.Rounded.Hub,
                            iconTint = if (state.liveBackgroundEnabled) ConduitColors.Success else ConduitColors.TextSecondary,
                            checked = state.liveBackgroundEnabled,
                            enabled = !state.working,
                            onCheckedChange = vm::setLiveBackgroundEnabled,
                        )
                        ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                        SettingsBadgeRow(
                            title = tr("Battery optimization"),
                            subtitle = tr("Allow Unrestricted battery use so Android doesn't pause background delivery"),
                            icon = Icons.Rounded.Smartphone,
                            iconTint = ConduitColors.Accent,
                            onClick = { openBatteryOptimizationSettings(context) },
                        )
                    }
                }
            }
        }

        // 6. Lock-Screen Privacy (NotificationDetail)
        item(key = "pairing-detail") {
            ConduitSectionHeader(title = tr("Lock-screen privacy"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSegmentedBar(
                        options = NotificationDetail.entries,
                        selectedOption = state.detail,
                        labelOf = { it.title },
                        onSelect = vm::setDetail,
                    )
                    Footnote(state.detail.caption)
                }
            }
        }

        // 7. Turn Progress Notification
        item(key = "pairing-turn-progress") {
            ConduitSectionHeader(title = tr("Turn progress"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = tr("Turn progress notification"),
                    subtitle = tr("While Hermes works on a message you sent: what it's doing, how long it has run, its tools and context."),
                    icon = Icons.Rounded.AutoAwesome,
                    iconTint = ConduitColors.Accent,
                    checked = state.liveTurnProgressEnabled,
                    enabled = !state.working,
                    onCheckedChange = vm::setLiveTurnProgressEnabled,
                )
            }
        }

        // 8. App Icon Badge Mode
        item(key = "pairing-badge-mode") {
            ConduitSectionHeader(title = tr("App icon badge"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSegmentedBar(
                        options = NotificationBadgeMode.entries,
                        selectedOption = state.badgeMode,
                        labelOf = { it.title },
                        onSelect = vm::setBadgeMode,
                    )
                    Footnote(state.badgeMode.caption)
                }
            }
        }

        // 8. Notification Types (per-event toggles)
        item(key = "pairing-event-types") {
            NotificationTypesCard(
                prefs = state.notificationPreferences,
                enabled = !state.working,
                onUpdate = vm::updateNotificationPreferences,
            )
        }

        // 9. End-to-End Encryption Card
        item(key = "pairing-e2ee") {
            ConduitSectionHeader(title = tr("End-to-end encryption"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                E2EEStatusContent(
                    state = state,
                    onRotateKeys = vm::rotateE2EKeys,
                )
            }
        }

        // 7. Paired Gateways Card
        item(key = "pairing-gateways") {
            ConduitSectionHeader(
                title = tr("Paired gateways"),
                count = gatewayCount.takeIf { it > 0 },
                horizontalPadding = 0.dp,
                trailing = {
                    if (state.isRegistered) {
                        ConduitAccentButton(
                            label = if (state.pairing) tr("Pairing…") else tr("Pair all bots"),
                            icon = Icons.Rounded.Add,
                            style = AccentButtonStyle.TONAL,
                            enabled = !state.pairDisabled,
                            onClick = vm::pair,
                        )
                    }
                },
            )
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                PairedGatewaysContent(
                    state = state,
                    profile = profile,
                    onRetry = vm::loadStatus,
                    onSetMain = vm::setMainGateway,
                    onRequestRemove = { confirmRemoveGateway = it },
                )
            }
        }

        // 8. Advanced · Push Relay URL (Collapsible Section)
        item(key = "pairing-advanced-relay") {
            ConduitSectionHeader(
                title = tr("Advanced · Push relay"),
                collapsed = !advancedExpanded,
                onToggleCollapse = { advancedExpanded = !advancedExpanded },
                horizontalPadding = 0.dp,
            )
            AnimatedVisibility(
                visible = advancedExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    AdvancedRelayContent(
                        state = state,
                        onRelayChange = vm::setRelayDraft,
                        onRelaySave = vm::saveRelay,
                        onPair = vm::pair,
                        onDisable = vm::disable,
                        onRequestRemoveThisDevice = { gw -> confirmRemoveGateway = gw },
                        onFirebaseApiKeyChange = vm::setFirebaseApiKeyDraft,
                        onFirebaseProjectIdChange = vm::setFirebaseProjectIdDraft,
                        onFirebaseGcmSenderIdChange = vm::setFirebaseGcmSenderIdDraft,
                        onFirebaseApplicationIdChange = vm::setFirebaseApplicationIdDraft,
                        onFirebaseStorageBucketChange = vm::setFirebaseStorageBucketDraft,
                        onFirebaseJsonChange = vm::setFirebaseJsonDraft,
                        onFirebaseImport = vm::importFirebaseConfigJson,
                        onChooseFirebaseFile = {
                            chooseFirebaseFile.launch(
                                arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"),
                            )
                        },
                        onFirebaseSave = vm::saveFirebaseConfig,
                        onFirebaseClear = vm::clearFirebaseConfig,
                    )
                }
            }
        }

        // 9. Android Notification Channels
        item(key = "pairing-system-channels") {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                SettingsBadgeRow(
                    title = tr("Android Notification Channels"),
                    subtitle = tr("Sound, vibration, and priority per alert category"),
                    icon = Icons.Rounded.Tune,
                    iconTint = ConduitColors.Accent,
                    onClick = { openAppNotificationSettings(context) },
                )
            }
        }
    }

    confirmRemoveGateway?.let { gw ->
        ConfirmationDialog(
            title = tr("Remove paired gateway"),
            message = trf(
                "Remove %s (%s) from %s push notifications? You can pair it again anytime.",
                gw.deviceName ?: tr("this device"),
                gw.gatewayId.take(12),
                profile,
            ),
            confirmLabel = tr("Remove"),
            isDestructive = true,
            onConfirm = {
                vm.removeGateway(gw)
                confirmRemoveGateway = null
            },
            onDismiss = { confirmRemoveGateway = null },
        )
    }
}

private enum class NotificationPermissionAction { ENABLE, TEST }

@Composable
private fun PulseQuietNoticeBanner(
    reason: PulseQuietReason,
    endsAt: Long?,
    resuming: Boolean,
    onResume: () -> Unit,
) {
    val message = when {
        reason == PulseQuietReason.DAY && endsAt != null ->
            trf("Pulse is quiet today (scheduled weekday). %s.", PulseRest.backText(endsAt))
        reason == PulseQuietReason.DAY ->
            tr("Pulse is quiet today on your scheduled quiet weekday.")
        endsAt != null ->
            trf("Pulse notifications are quiet today. %s.", PulseRest.backText(endsAt))
        else ->
            tr("Pulse notifications are quiet today.")
    }
    SettingsNoticeBanner(
        message = message,
        trailing = if (reason == PulseQuietReason.UNTIL) {
            {
                ConduitAccentButton(
                    label = if (resuming) tr("Resuming…") else tr("Resume"),
                    style = AccentButtonStyle.TONAL,
                    enabled = !resuming,
                    onClick = onResume,
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun ActiveTransportStatusBlock(
    state: PairingUiState,
    onSendTest: () -> Unit,
) {
    val transportReady = isTransportReady(state)
    val pillColor = when {
        state.isRegistered && transportReady -> ConduitColors.Success
        !transportReady -> ConduitColors.Attention
        else -> ConduitColors.Accent
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("Active transport"),
                style = MaterialTheme.typography.bodyMedium,
                color = ConduitColors.TextSecondary,
            )
            SettingsStatusPill(
                label = state.activeTransport.title,
                color = pillColor,
            )
        }
        Text(
            text = activeTransportReadinessNote(state),
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
        )
        if (state.activeTransport == ActivePushTransport.DIRECT && state.isRegistered) {
            Text(
                text = tr("Direct Connection also covers approvals, questions, Pulse, workstream waits and finished replies. It checks your Hermes host periodically, so a finished reply found in the background can take a few minutes to appear."),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
            )
        }
        state.notificationsError?.let { message ->
            SettingsNoticeBanner(message = message, isError = true)
        }
        ConduitAccentButton(
            label = tr("Send Test Notification"),
            icon = Icons.Rounded.NotificationsActive,
            style = AccentButtonStyle.TONAL,
            enabled = !state.working,
            onClick = onSendTest,
            modifier = Modifier.fillMaxWidth(),
        )
        state.testNotificationFeedback?.let { feedback ->
            SettingsNoticeBanner(
                message = feedback.message,
                isPositive = feedback.isPositive,
                isError = feedback.isError,
            )
        }
    }
}

private fun isTransportReady(state: PairingUiState): Boolean = when (state.activeTransport) {
    ActivePushTransport.DIRECT -> true
    ActivePushTransport.UNIFIED_PUSH -> !state.selectedDistributor.isNullOrBlank()
    ActivePushTransport.FCM -> state.fcmAvailable && state.relayUrl.isNotBlank()
}

private fun activeTransportReadinessNote(state: PairingUiState): String = when (state.activeTransport) {
    ActivePushTransport.DIRECT -> if (state.isRegistered) {
        if (state.liveBackgroundEnabled) {
            tr("Connected directly to your Hermes host for replies, Bot Chat, cron reports, approvals, questions, calls, Pulse, rooms, and feeds — no relay or Firebase needed.")
        } else {
            tr("Polling your Hermes host directly (~20 s while open, ~15 min in the background). Turn on Instant background delivery below for real-time background alerts and calls.")
        }
    } else {
        tr("Ready for Direct Connection with zero Push Relay setup. Turn on Notifications to receive all Hermes alerts immediately.")
    }
    ActivePushTransport.UNIFIED_PUSH -> when {
        !state.unifiedPushEndpoint.isNullOrBlank() && state.relayUrl.isNotBlank() ->
            tr("UnifiedPush endpoint is registered with your push relay and ready to deliver alerts.")
        !state.unifiedPushEndpoint.isNullOrBlank() ->
            tr("UnifiedPush endpoint is ready. Enter a Push Relay URL under Advanced below to deliver through UnifiedPush — Direct Connection covers alerts meanwhile.")
        !state.selectedDistributor.isNullOrBlank() ->
            tr("Waiting for your UnifiedPush distributor to assign an endpoint. Direct Connection covers alerts meanwhile.")
        else ->
            tr("Select a UnifiedPush distributor below (ntfy, NextPush, or Sunup) to receive self-hosted pushes.")
    }
    ActivePushTransport.FCM -> when {
        !state.fcmAvailable ->
            tr("Firebase Cloud Messaging is not configured in this build. Switch to Automatic, Direct Connection, or UnifiedPush.")
        state.relayUrl.isBlank() ->
            tr("Firebase is available. Enter a Push Relay URL under Advanced below to enable FCM.")
        else ->
            tr("Firebase Cloud Messaging and your push relay are ready.")
    }
}

@Composable
private fun PushTransportSelectorCardContent(
    state: PairingUiState,
    onSelect: (PushTransportPreference) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        PushTransportPreference.entries.forEachIndexed { idx, choice ->
            val isSelected = state.transportPreference == choice
            val isActiveTransport = when (choice) {
                PushTransportPreference.AUTO -> false
                PushTransportPreference.DIRECT -> state.activeTransport == ActivePushTransport.DIRECT
                PushTransportPreference.UNIFIED_PUSH -> state.activeTransport == ActivePushTransport.UNIFIED_PUSH
                PushTransportPreference.FCM -> state.activeTransport == ActivePushTransport.FCM
            }
            val available = when (choice) {
                PushTransportPreference.AUTO, PushTransportPreference.DIRECT -> true
                PushTransportPreference.UNIFIED_PUSH -> state.distributors.isNotEmpty()
                PushTransportPreference.FCM -> state.fcmAvailable
            }
            val needsRelay = choice == PushTransportPreference.FCM && state.fcmAvailable && state.relayUrl.isBlank()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !state.working) { onSelect(choice) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = choice.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.TextPrimary,
                        )
                        when {
                            isActiveTransport && state.isRegistered ->
                                SettingsStatusPill(label = tr("Active"), color = ConduitColors.Success)
                            !available ->
                                SettingsStatusPill(label = tr("Unavailable"), color = ConduitColors.TextTertiary)
                            needsRelay ->
                                SettingsStatusPill(label = tr("Needs relay"), color = ConduitColors.Attention)
                            isActiveTransport ->
                                SettingsStatusPill(label = tr("Ready"), color = ConduitColors.Accent)
                        }
                    }
                    Text(
                        text = choice.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                    )
                }
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = tr("Selected"),
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (idx < PushTransportPreference.entries.lastIndex) {
                ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
            }
        }
    }
}

@Composable
private fun UnifiedPushDistributorsContent(
    state: PairingUiState,
    onSelectDistributor: (String?) -> Unit,
    onRefresh: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (state.distributors.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr("No UnifiedPush distributor installed"),
                            style = MaterialTheme.typography.titleSmall,
                            color = ConduitColors.TextPrimary,
                        )
                        Text(
                            text = tr("Install a UnifiedPush app such as ntfy, NextPush, or Sunup to receive self-hosted pushes without Google Play Services, then tap Refresh."),
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                }
                ConduitAccentButton(
                    label = tr("Refresh distributors"),
                    icon = Icons.Rounded.Refresh,
                    style = AccentButtonStyle.TONAL,
                    enabled = !state.working,
                    onClick = onRefresh,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            state.distributors.forEachIndexed { idx, distributor ->
                UnifiedPushDistributorRow(
                    distributor = distributor,
                    selected = state.selectedDistributor == distributor.packageName,
                    hasEndpoint = state.selectedDistributor == distributor.packageName &&
                        !state.unifiedPushEndpoint.isNullOrBlank(),
                    enabled = !state.working,
                    onClick = { onSelectDistributor(distributor.packageName) },
                )
                if (idx < state.distributors.lastIndex) {
                    ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                }
            }
            if (!state.selectedDistributor.isNullOrBlank()) {
                ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (!state.unifiedPushEndpoint.isNullOrBlank()) {
                            tr("Endpoint active")
                        } else {
                            tr("Waiting for distributor endpoint…")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !state.working,
                        onClick = { onSelectDistributor(null) },
                    ) {
                        Text(
                            text = tr("Disconnect"),
                            color = ConduitColors.Destructive,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
        state.distributorError?.let { error ->
            Box(modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
                SettingsNoticeBanner(message = error, isError = true)
            }
        }
    }
}

@Composable
private fun UnifiedPushDistributorRow(
    distributor: UnifiedPushDistributor,
    selected: Boolean,
    hasEndpoint: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) ConduitColors.Accent else ConduitColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = distributor.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected) {
                    SettingsStatusPill(
                        label = if (hasEndpoint) tr("Connected") else tr("Pending"),
                        color = if (hasEndpoint) ConduitColors.Success else ConduitColors.Attention,
                    )
                }
            }
            Text(
                text = distributor.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = tr("Selected"),
                tint = ConduitColors.Accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun E2EEStatusContent(
    state: PairingUiState,
    onRotateKeys: () -> Unit,
) {
    val e2e = state.e2eStatus
    val rotating = state.rotatingKeys || e2e.isRotating
    val canRotate = !rotating && !state.working && (
        e2e.hasKeys ||
            state.pairingStatus == ProfilePairing.ThisDevice ||
            state.pairedGateways.any { it.isThisDevice }
        )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            (if (e2e.hasKeys) ConduitColors.Success else ConduitColors.Accent).copy(alpha = 0.14f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = if (e2e.hasKeys) ConduitColors.Success else ConduitColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = "conduit-e2e/1",
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                    color = ConduitColors.TextPrimary,
                )
            }
            SettingsStatusPill(
                label = when {
                    e2e.hasKeys -> trf("Sealed · %s active", e2e.activeKeyCount)
                    state.activeTransport == ActivePushTransport.DIRECT -> tr("Direct TLS")
                    else -> tr("Not provisioned")
                },
                color = when {
                    e2e.hasKeys -> ConduitColors.Success
                    state.activeTransport == ActivePushTransport.DIRECT -> ConduitColors.Accent
                    else -> ConduitColors.Attention
                },
            )
        }

        if (e2e.hasKeys) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                e2e.currentKid?.takeIf { it.isNotBlank() }?.let { kid ->
                    Text(
                        text = trf("Key ID: %s", kid.take(12)),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = ConduitColors.TextSecondary,
                    )
                }
                val timestampText = e2e.lastRotatedAtMs?.let { ms ->
                    trf("Last rotated: %s", formatTimestamp(ms))
                } ?: e2e.currentKeyCreatedAtMs?.let { ms ->
                    trf("Provisioned: %s", formatTimestamp(ms))
                }
                if (timestampText != null) {
                    Text(
                        text = timestampText,
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                    )
                }
            }
        } else {
            Footnote(
                if (state.activeTransport == ActivePushTransport.DIRECT) {
                    tr("Direct Connection fetches alerts over your encrypted dashboard session. Relay E2EE keys are provisioned automatically if you pair with a push relay.")
                } else {
                    tr("Sealed push encryption keys are provisioned automatically when you pair this phone with your Hermes bots.")
                },
            )
        }

        ConduitAccentButton(
            label = if (rotating) tr("Rotating Keys…") else tr("Rotate Keys Now"),
            icon = Icons.Rounded.Key,
            style = AccentButtonStyle.TONAL,
            enabled = canRotate,
            onClick = onRotateKeys,
            modifier = Modifier.fillMaxWidth(),
        )

        state.e2eFeedback?.let { feedback ->
            SettingsNoticeBanner(
                message = feedback.message,
                isPositive = feedback.isPositive,
                isError = feedback.isError,
            )
        }
    }
}

@Composable
private fun PairedGatewaysContent(
    state: PairingUiState,
    profile: String,
    onRetry: () -> Unit,
    onSetMain: (PairedGatewayInfo) -> Unit,
    onRequestRemove: (PairedGatewayInfo) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.pairingStatus == ProfilePairing.OtherDevice) {
            SettingsNoticeBanner(
                message = tr("Another phone is paired. Pairing here moves its notifications to this one."),
            )
        }
        if (state.outcomeShownFor(profile)) {
            val error = state.pairingError
            if (error != null) {
                SettingsNoticeBanner(message = error, isError = true)
            } else {
                SettingsNoticeBanner(
                    message = if (state.activeTransport == ActivePushTransport.DIRECT) {
                        tr("Paired for all bots on this host. Notifications and calls now come to this phone over Direct Connection.")
                    } else {
                        tr("Paired all bots. Notifications and calls now come to this phone.")
                    },
                    isPositive = true,
                )
            }
        }
        state.statusError?.let { message ->
            SettingsNoticeBanner(
                message = tr(message),
                isError = true,
                trailing = {
                    TextButton(enabled = !state.readingStatus, onClick = onRetry) {
                        Text(tr("Try Again"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
                    }
                },
            )
        }
        state.gatewayFeedback?.let { feedback ->
            SettingsNoticeBanner(
                message = feedback.message,
                isPositive = feedback.isPositive,
                isError = feedback.isError,
            )
        }

        when {
            state.pairedGateways.isNotEmpty() -> {
                state.pairedGateways.forEachIndexed { idx, gateway ->
                    if (idx > 0) ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                    PairedGatewayRow(
                        gateway = gateway,
                        busy = state.gatewayActionId != null || state.working,
                        isActing = state.gatewayActionId == gateway.gatewayId,
                        onSetMain = { onSetMain(gateway) },
                        onRequestRemove = { onRequestRemove(gateway) },
                    )
                }
            }
            state.devices.isNotEmpty() -> {
                state.devices.forEachIndexed { idx, device ->
                    if (idx > 0) ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                    PairedDeviceRow(device)
                }
            }
            else -> {
                Footnote(
                    if (state.activeTransport == ActivePushTransport.DIRECT && state.isRegistered) {
                        tr("Direct Connection is active — no relay gateway pairing is required. Expand Advanced below if you want to pair with a push relay.")
                    } else {
                        tr("No paired gateways yet. Pair all bots to receive encrypted push alerts and incoming calls.")
                    },
                )
            }
        }
    }
}

@Composable
private fun PairedGatewayRow(
    gateway: PairedGatewayInfo,
    busy: Boolean,
    isActing: Boolean,
    onSetMain: () -> Unit,
    onRequestRemove: () -> Unit,
) {
    val tint = if (gateway.isMain) ConduitColors.Accent else ConduitColors.TextSecondary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (gateway.isMain) Icons.Rounded.Smartphone else Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = gateway.deviceName?.takeIf { it.isNotBlank() } ?: tr("Unnamed device"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = ConduitColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (gateway.isMain) {
                        SettingsStatusPill(label = tr("MAIN"), color = ConduitColors.Accent)
                    }
                    if (gateway.isThisDevice) {
                        SettingsStatusPill(label = tr("This phone"), color = ConduitColors.Success)
                    }
                }
                Text(
                    text = gateway.gatewayId.take(16),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = ConduitColors.TextSecondary,
                )
                if (gateway.isMain) {
                    Text(
                        text = tr("Incoming calls ring here"),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                    )
                }
                if (gateway.relayRejected) {
                    Text(
                        text = tr("The relay no longer knows this device. Pair it again."),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.Attention,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!gateway.isMain) {
                ConduitAccentButton(
                    label = if (isActing) tr("Updating…") else tr("Set as Main"),
                    icon = Icons.Rounded.Star,
                    style = AccentButtonStyle.TONAL,
                    enabled = !busy,
                    onClick = onSetMain,
                    modifier = Modifier.weight(1f),
                )
            }
            ConduitAccentButton(
                label = tr("Remove"),
                icon = Icons.Rounded.Delete,
                style = AccentButtonStyle.DESTRUCTIVE,
                enabled = !busy,
                onClick = onRequestRemove,
                modifier = if (gateway.isMain) Modifier.fillMaxWidth() else Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PairedDeviceRow(device: PairedDevice) {
    val tint = if (device.isMain) ConduitColors.Accent else ConduitColors.TextSecondary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (device.isMain) Icons.Rounded.Smartphone else Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = device.name ?: tr("Unnamed device"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = ConduitColors.TextPrimary,
                )
                if (device.isMain) {
                    SettingsStatusPill(label = tr("MAIN"), color = ConduitColors.Accent)
                }
            }
            if (device.isMain) {
                Text(
                    text = tr("Incoming calls ring here"),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                )
            }
            if (device.relayRejected) {
                Text(
                    text = tr("The relay no longer knows this device. Pair it again."),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.Attention,
                )
            }
        }
    }
}

@Composable
private fun AdvancedRelayContent(
    state: PairingUiState,
    onRelayChange: (String) -> Unit,
    onRelaySave: () -> Unit,
    onPair: () -> Unit,
    onDisable: () -> Unit,
    onRequestRemoveThisDevice: (PairedGatewayInfo) -> Unit,
    onFirebaseApiKeyChange: (String) -> Unit,
    onFirebaseProjectIdChange: (String) -> Unit,
    onFirebaseGcmSenderIdChange: (String) -> Unit,
    onFirebaseApplicationIdChange: (String) -> Unit,
    onFirebaseStorageBucketChange: (String) -> Unit,
    onFirebaseJsonChange: (String) -> Unit,
    onFirebaseImport: () -> Unit,
    onChooseFirebaseFile: () -> Unit,
    onFirebaseSave: () -> Unit,
    onFirebaseClear: () -> Unit,
) {
    val thisDeviceGateway = state.pairedGateways.firstOrNull { it.isThisDevice }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RelayField(
            state = state,
            onChange = onRelayChange,
            onSave = onRelaySave,
        )
        ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
        FirebaseRuntimeConfigContent(
            state = state,
            onApiKeyChange = onFirebaseApiKeyChange,
            onProjectIdChange = onFirebaseProjectIdChange,
            onGcmSenderIdChange = onFirebaseGcmSenderIdChange,
            onApplicationIdChange = onFirebaseApplicationIdChange,
            onStorageBucketChange = onFirebaseStorageBucketChange,
            onJsonChange = onFirebaseJsonChange,
            onImport = onFirebaseImport,
            onChooseFirebaseFile = onChooseFirebaseFile,
            onSave = onFirebaseSave,
            onClear = onFirebaseClear,
        )
        ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConduitAccentButton(
                label = if (state.pairing) tr("Pairing…") else tr("Pair all bots"),
                icon = Icons.Rounded.Link,
                style = AccentButtonStyle.PRIMARY,
                enabled = !state.pairDisabled,
                onClick = onPair,
                modifier = Modifier.weight(1f),
            )
            if (thisDeviceGateway != null) {
                ConduitAccentButton(
                    label = tr("Unpair"),
                    icon = Icons.Rounded.LinkOff,
                    style = AccentButtonStyle.DESTRUCTIVE,
                    enabled = !state.working && state.gatewayActionId == null,
                    onClick = { onRequestRemoveThisDevice(thisDeviceGateway) },
                    modifier = Modifier.weight(1f),
                )
            } else if (state.isRegistered) {
                ConduitAccentButton(
                    label = tr("Turn off"),
                    icon = Icons.Rounded.LinkOff,
                    style = AccentButtonStyle.DESTRUCTIVE,
                    enabled = !state.working,
                    onClick = onDisable,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (state.relayUrl.isNotBlank() && state.isRegistered) {
            ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
            Footnote(tr("After pairing with a push relay, run these on your Hermes host to verify delivery:"))
            SetupCommand(step = 1, title = tr("Check pairing status"), command = "hermes conduit-push status")
            SetupCommand(step = 2, title = tr("Send a test notification"), command = "hermes conduit-push test")
        }
    }
}

@Composable
private fun RelayField(state: PairingUiState, onChange: (String) -> Unit, onSave: () -> Unit) {
    OutlinedTextField(
        value = state.relayDraft,
        onValueChange = onChange,
        enabled = !state.working,
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        placeholder = { Text("https://push.example.com", fontFamily = FontFamily.Monospace) },
        label = { Text(tr("Push relay URL")) },
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSave() }),
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.relayDraftInvalid) {
        SettingsNoticeBanner(
            message = tr("Enter a full HTTPS relay URL, like https://push.example.com."),
            isError = true,
        )
    }
    if (state.relayUrl.isBlank()) {
        Footnote(tr("Optional — only needed for Firebase (FCM) or relay-backed UnifiedPush. Direct Connection works without a push relay."))
    }
    if (state.relayDraftUnsaved) {
        ConduitAccentButton(
            label = tr("Save Relay URL"),
            icon = Icons.Rounded.Check,
            style = AccentButtonStyle.TONAL,
            enabled = !state.working,
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FirebaseRuntimeConfigContent(
    state: PairingUiState,
    onApiKeyChange: (String) -> Unit,
    onProjectIdChange: (String) -> Unit,
    onGcmSenderIdChange: (String) -> Unit,
    onApplicationIdChange: (String) -> Unit,
    onStorageBucketChange: (String) -> Unit,
    onJsonChange: (String) -> Unit,
    onImport: () -> Unit,
    onChooseFirebaseFile: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
) {
    var showApiKey by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = tr("Your own Firebase settings"),
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
        Footnote(
            if (state.fcmAvailable) {
                tr("Firebase is available on this phone.")
            } else {
                tr("Firebase is not configured on this phone. Add your own Firebase settings below — only this phone gets them.")
            },
        )
        ConduitAccentButton(
            label = tr("Import google-services.json file"),
            icon = Icons.Rounded.FolderOpen,
            style = AccentButtonStyle.PRIMARY,
            enabled = !state.working,
            onClick = onChooseFirebaseFile,
            modifier = Modifier.fillMaxWidth(),
        )
        FirebaseConfigField(
            label = tr("Paste google-services.json"),
            value = state.firebaseJsonDraft,
            onChange = onJsonChange,
            enabled = !state.working,
            singleLine = false,
            minLines = 3,
        )
        Footnote(tr("Paste your Firebase project's google-services.json here, then fill the settings below and save."))
        ConduitAccentButton(
            label = tr("Fill settings from pasted JSON"),
            icon = Icons.Rounded.ContentCopy,
            style = AccentButtonStyle.TONAL,
            enabled = !state.working && state.firebaseJsonDraft.isNotBlank(),
            onClick = onImport,
            modifier = Modifier.fillMaxWidth(),
        )
        FirebaseConfigField(
            label = tr("Firebase API key"),
            value = state.firebaseApiKeyDraft,
            onChange = onApiKeyChange,
            enabled = !state.working,
            masked = true,
            showMasked = showApiKey,
            onToggleMasked = { showApiKey = !showApiKey },
        )
        FirebaseConfigField(
            label = tr("Firebase project ID"),
            value = state.firebaseProjectIdDraft,
            onChange = onProjectIdChange,
            enabled = !state.working,
        )
        FirebaseConfigField(
            label = tr("Firebase sender ID"),
            value = state.firebaseGcmSenderIdDraft,
            onChange = onGcmSenderIdChange,
            enabled = !state.working,
        )
        FirebaseConfigField(
            label = tr("Firebase app ID"),
            value = state.firebaseApplicationIdDraft,
            onChange = onApplicationIdChange,
            enabled = !state.working,
        )
        FirebaseConfigField(
            label = tr("Firebase storage bucket (optional)"),
            value = state.firebaseStorageBucketDraft,
            onChange = onStorageBucketChange,
            enabled = !state.working,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConduitAccentButton(
                label = tr("Save Firebase settings"),
                icon = Icons.Rounded.Check,
                style = AccentButtonStyle.TONAL,
                enabled = !state.working,
                onClick = onSave,
                modifier = Modifier.weight(1f),
            )
            ConduitAccentButton(
                label = tr("Clear Firebase settings"),
                icon = Icons.Rounded.Delete,
                style = AccentButtonStyle.DESTRUCTIVE,
                enabled = !state.working && state.hasStoredFirebaseConfig,
                onClick = onClear,
                modifier = Modifier.weight(1f),
            )
        }
        state.firebaseConfigFeedback?.let { feedback ->
            SettingsNoticeBanner(
                message = feedback.message,
                isPositive = feedback.isPositive,
                isError = feedback.isError,
            )
        }
        Footnote(tr("These Firebase values stay only on this phone, in the same encrypted store as your pairing settings. While saved, they are used instead of any Firebase configuration in this build."))
    }
}

@Composable
private fun FirebaseConfigField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    masked: Boolean = false,
    showMasked: Boolean = false,
    onToggleMasked: (() -> Unit)? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        shape = RoundedCornerShape(14.dp),
        label = { Text(label) },
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        visualTransformation = if (masked && !showMasked) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (masked && onToggleMasked != null) {
            {
                IconButton(onClick = onToggleMasked) {
                    Icon(
                        imageVector = if (showMasked) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showMasked) tr("Hide API key") else tr("Show API key"),
                        tint = ConduitColors.TextSecondary,
                    )
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (masked) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SetupCommand(step: Int, title: String, command: String) {
    val context = LocalContext.current
    var copied by remember(command) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(ConduitColors.UserBubble),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "$step",
                    color = ConduitColors.OnUserBubble,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ConduitColors.Accent.copy(alpha = 0.08f))
                .border(0.5.dp, ConduitColors.Accent.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .clickable {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText(title, command))
                    copied = true
                }
                .padding(12.dp),
        ) {
            Text(
                text = command,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = ConduitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = if (copied) trf("Copied %s command", title) else trf("Copy %s command", title),
                tint = if (copied) ConduitColors.Success else ConduitColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private data class NotificationTypeToggle(
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val apply: (NotificationPreferences, Boolean) -> NotificationPreferences,
)

@Composable
private fun NotificationTypesCard(
    prefs: NotificationPreferences,
    enabled: Boolean,
    onUpdate: ((NotificationPreferences) -> NotificationPreferences) -> Unit,
) {
    val landing = LocalSettingsLanding.current
    var expanded by remember { mutableStateOf(tr("Notification types") in landing?.titles.orEmpty()) }
    ConduitSectionHeader(
        title = tr("Notification types"),
        collapsed = !expanded,
        onToggleCollapse = { expanded = !expanded },
        horizontalPadding = 0.dp,
    )
    val toggles = listOf(
        NotificationTypeToggle(tr("Replies & Bot Chat"), tr("Finished replies in chats, Bot Chats, and scheduled jobs"), prefs.responseReady) { p, on -> p.copy(responseReady = on) },
        NotificationTypeToggle(tr("Approvals"), tr("Tool and command approvals waiting on you"), prefs.approvalNeeded) { p, on -> p.copy(approvalNeeded = on) },
        NotificationTypeToggle(tr("Questions"), tr("Clarifying questions and workstream waits"), prefs.inputNeeded) { p, on -> p.copy(inputNeeded = on) },
        NotificationTypeToggle(tr("Failures & background tasks"), tr("Failed turns and finished delegated workstreams"), prefs.turnFailed && prefs.backgroundTaskFinished) { p, on -> p.copy(turnFailed = on, backgroundTaskFinished = on) },
        NotificationTypeToggle(tr("Pulse"), tr("Morning briefs, noticed items, and follow-ups"), prefs.pulse) { p, on -> p.copy(pulse = on) },
        NotificationTypeToggle(tr("Room invites & asks"), tr("Linked Room invitations and cross-bot asks"), prefs.roomInvite && prefs.phoneChanges) { p, on -> p.copy(roomInvite = on, phoneChanges = on) },
        NotificationTypeToggle(tr("Inbox feeds"), tr("Reports posted to your Inbox feeds"), prefs.feedReport) { p, on -> p.copy(feedReport = on) },
        NotificationTypeToggle(tr("Calls from Hermes"), tr("Incoming rings when Hermes calls you"), prefs.calls) { p, on -> p.copy(calls = on) },
    )
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                toggles.forEachIndexed { index, item ->
                    if (index > 0) ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                    SettingsToggleRow(
                        title = item.title,
                        subtitle = item.subtitle,
                        checked = item.checked,
                        enabled = enabled,
                        onCheckedChange = { on -> onUpdate { item.apply(it, on) } },
                    )
                }
            }
        }
    }
}

private fun formatTimestamp(epochMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, formattingLocale())
        .format(Date(epochMs))

private fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openBatteryOptimizationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = android.net.Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
    }
}
