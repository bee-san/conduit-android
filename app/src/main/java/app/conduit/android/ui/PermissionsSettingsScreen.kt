package app.conduit.android.ui

import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.conduit.android.data.PermissionAccessScreen
import app.conduit.android.data.PermissionCatalog
import app.conduit.android.data.PermissionGroup
import app.conduit.android.data.PermissionPrompt
import app.conduit.android.data.PermissionRow
import app.conduit.android.data.PermissionRule
import app.conduit.android.data.PermissionSnapshot
import app.conduit.android.data.PermissionState
import app.conduit.android.data.tr
import app.conduit.android.health.HealthConnectSource
import app.conduit.android.health.HealthController
import app.conduit.android.launch.MiniAppAccess
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold

/** What Settings > Permissions reads from the phone, and what it remembers about asking it. */
internal interface PermissionProbe {
    suspend fun snapshot(): PermissionSnapshot

    /** Notes that Android was asked for [permissions], so a refusal it won't repeat can be told apart. */
    fun rememberAsked(permissions: Collection<String>) {}
}

@Composable
internal fun rememberAndroidPermissionProbe(): PermissionProbe {
    val context = LocalContext.current
    return remember(context) { AndroidPermissionProbe(context) }
}

private class AndroidPermissionProbe(context: Context) : PermissionProbe {
    private val app = context.applicationContext
    private val activity: Activity? = context.findActivity()
    private val prefs = app.getSharedPreferences("permission_prompts", Context.MODE_PRIVATE)

    override suspend fun snapshot(): PermissionSnapshot {
        val names = PermissionCatalog.permissionNames(PermissionCatalog.rows(Build.VERSION.SDK_INT))
        val granted = names.filter { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }.toSet()
        val asked = prefs.getStringSet(KEY_ASKED, emptySet()).orEmpty()
        val wontAsk = names.filter { permission ->
            val askable = activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) }
            permission !in granted && permission in asked && askable == false
        }.toSet()
        val notificationsOn = NotificationManagerCompat.from(app).areNotificationsEnabled()
        val access = mapOf(
            PermissionAccessScreen.APP_NOTIFICATIONS to notificationsOn,
            PermissionAccessScreen.OVERLAY to Settings.canDrawOverlays(app),
            PermissionAccessScreen.EXACT_ALARMS to (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || app.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true),
            PermissionAccessScreen.FULL_SCREEN_INTENT to (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || app.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true),
            PermissionAccessScreen.UNKNOWN_APP_SOURCES to app.packageManager.canRequestPackageInstalls(),
            PermissionAccessScreen.NOTIFICATION_ACCESS to MiniAppAccess.listenerEnabled(app),
            PermissionAccessScreen.DND_ACCESS to MiniAppAccess.dndAllowed(app),
            PermissionAccessScreen.BATTERY to (app.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(app.packageName) == true),
        )
        val healthAllowed = HealthController.readGrantedPermissions(app)?.let(HealthConnectSource::hasAnyCategoryReadPermission) ?: false
        return PermissionSnapshot(granted, wontAsk, access, notificationsOn, healthAllowed)
    }

    override fun rememberAsked(permissions: Collection<String>) {
        val asked = prefs.getStringSet(KEY_ASKED, emptySet()).orEmpty() + permissions
        prefs.edit().putStringSet(KEY_ASKED, asked).apply()
    }

    private companion object {
        const val KEY_ASKED = "asked"
    }
}

/**
 * Settings > This app > Permissions: what Conduit can use on this phone, whether it is allowed,
 * and one place to allow it. Android-only: iOS has no counterpart.
 */
@Composable
internal fun PermissionsSettingsScreen(
    onBack: () -> Unit,
    onOpenHealth: () -> Unit,
    probe: PermissionProbe = rememberAndroidPermissionProbe(),
) {
    val context = LocalContext.current
    val rows = remember { PermissionCatalog.rows(Build.VERSION.SDK_INT) }
    var snapshot by remember { mutableStateOf<PermissionSnapshot?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    LaunchedEffect(revision) { snapshot = probe.snapshot() }
    // Android's own prompt and settings screens sit over this page; the list never keeps an old state.
    LifecycleResumeEffect(probe) {
        revision++
        onPauseOrDispose { }
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        probe.rememberAsked(result.filterValues { !it }.keys)
        revision++
    }
    val openSystem = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { revision++ }

    fun launch(intent: Intent) {
        runCatching { openSystem.launch(intent) }.onFailure {
            runCatching { openSystem.launch(permissionAccessIntent(context, PermissionAccessScreen.APP_SETTINGS)) }
        }
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Permissions"),
        subtitle = tr("What Conduit can use on this phone"),
        onBack = onBack,
        anchorItemKeys = mapOf(
            tr("On this phone") to "permissions-phone",
            tr("Special access") to "permissions-access",
            tr("From a computer") to "permissions-computer",
        ),
    ) {
        PermissionGroup.entries.forEach { group ->
            val groupRows = rows.filter { it.group == group }
            if (groupRows.isEmpty()) return@forEach
            item(key = "permissions-${group.name.lowercase()}") {
                Column(Modifier.fillMaxWidth()) {
                    ConduitSectionHeader(title = groupTitle(group), horizontalPadding = 0.dp)
                    ConduitSettingsCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            groupRows.forEachIndexed { index, row ->
                                if (index > 0) ConduitHairlineDivider()
                                val current = snapshot
                                val state = current?.let { PermissionCatalog.stateOf(row, it) }
                                PermissionRowItem(
                                    row = row,
                                    state = state,
                                    prompt = if (current != null && state != null) PermissionCatalog.promptFor(row, current, state) else null,
                                    onAsk = { ask.launch(it.toTypedArray()) },
                                    onOpenAccess = { launch(permissionAccessIntent(context, it)) },
                                    onOpenHealth = onOpenHealth,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PermissionRowItem(
    row: PermissionRow,
    state: PermissionState?,
    prompt: PermissionPrompt?,
    onAsk: (List<String>) -> Unit,
    onOpenAccess: (PermissionAccessScreen) -> Unit,
    onOpenHealth: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = RoundedCornerShape(9.dp)
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(shape)
                .background(ConduitColors.Accent.copy(alpha = 0.14f))
                .border(0.5.dp, ConduitColors.Accent.copy(alpha = 0.25f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(permissionIcon(row.id), contentDescription = null, tint = ConduitColors.Accent, modifier = Modifier.size(18.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge, color = ConduitColors.TextPrimary)
            Text(row.detail, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
            val rule = row.rule
            if (rule is PermissionRule.FromComputer) {
                CommandBox(rule.commands.joinToString("\n"), caption = tr("This can only be turned on from a computer with your phone connected. Run this:"))
                rule.checkCommand?.let {
                    CommandBox(it, caption = tr("To check whether it is on, run this:"))
                }
            }
            if (state == PermissionState.WONT_ASK) {
                Text(tr("Android won't ask again. Turn it on in this phone's settings."), style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
            }
            if (state != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
                    verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
                ) {
                    SettingsStatusPill(label = PermissionCatalog.stateText(state), color = stateTint(state))
                    val action: Pair<String, () -> Unit>? = when (prompt) {
                        is PermissionPrompt.Ask -> tr("Allow") to { onAsk(prompt.permissions) }
                        is PermissionPrompt.Open -> tr("Open phone settings") to { onOpenAccess(prompt.screen) }
                        PermissionPrompt.Health -> tr("Open Health settings") to onOpenHealth
                        null -> null
                    }
                    action?.let { (label, onClick) ->
                        ConduitAccentButton(
                            label = label,
                            onClick = onClick,
                            style = AccentButtonStyle.TONAL,
                            modifier = Modifier.heightIn(min = 44.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun groupTitle(group: PermissionGroup): String = when (group) {
    PermissionGroup.PHONE -> tr("On this phone")
    PermissionGroup.ACCESS -> tr("Special access")
    PermissionGroup.COMPUTER -> tr("From a computer")
}

private fun stateTint(state: PermissionState): Color = when (state) {
    PermissionState.ALLOWED, PermissionState.ALLOWED_ALL_TIME -> ConduitColors.Success
    PermissionState.FOREGROUND_ONLY -> ConduitColors.Attention
    PermissionState.NOT_ALLOWED, PermissionState.WONT_ASK, PermissionState.NOT_CHECKABLE -> ConduitColors.TextSecondary
}

private fun permissionIcon(id: String): ImageVector = when (id) {
    PermissionCatalog.CAMERA -> Icons.Rounded.PhotoCamera
    PermissionCatalog.MICROPHONE -> Icons.Rounded.Mic
    PermissionCatalog.NOTIFICATIONS -> Icons.Rounded.Notifications
    PermissionCatalog.LOCATION -> Icons.Rounded.LocationOn
    PermissionCatalog.LOCATION_ALL_TIME -> Icons.Rounded.MyLocation
    PermissionCatalog.CONTACTS -> Icons.Rounded.Contacts
    PermissionCatalog.CALENDAR -> Icons.Rounded.CalendarMonth
    PermissionCatalog.HEALTH -> Icons.Rounded.Favorite
    PermissionCatalog.OVERLAY -> Icons.Rounded.Layers
    PermissionCatalog.CALLS -> Icons.Rounded.PhoneInTalk
    PermissionCatalog.EXACT_ALARMS -> Icons.Rounded.Alarm
    PermissionCatalog.READ_NOTIFICATIONS -> Icons.Rounded.NotificationsActive
    PermissionCatalog.DO_NOT_DISTURB -> Icons.Rounded.DoNotDisturbOn
    PermissionCatalog.INSTALL_UPDATES -> Icons.Rounded.SystemUpdate
    PermissionCatalog.BACKGROUND -> Icons.Rounded.BatteryChargingFull
    else -> Icons.Rounded.Security
}

/** The screen in Android's settings that switches [screen] on or off. */
internal fun permissionAccessIntent(context: Context, screen: PermissionAccessScreen): Intent {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
    return when (screen) {
        PermissionAccessScreen.APP_SETTINGS -> appDetails
        PermissionAccessScreen.APP_NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        PermissionAccessScreen.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        PermissionAccessScreen.EXACT_ALARMS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri) else appDetails
        PermissionAccessScreen.FULL_SCREEN_INTENT ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri) else appDetails
        PermissionAccessScreen.UNKNOWN_APP_SOURCES -> Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)
        PermissionAccessScreen.NOTIFICATION_ACCESS -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        PermissionAccessScreen.DND_ACCESS -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        PermissionAccessScreen.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }
}
