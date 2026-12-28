package app.conduit.android.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.conduit.android.ConduitApp
import app.conduit.android.assistant.AssistantRole
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.voice.wake.LockedWake
import app.conduit.android.voice.wake.WakePhraseTokens

/** Listening for the wake phrase on a locked phone, which only the phone's assistant may do. */
@Composable
internal fun LockedWakeRows(app: ConduitApp, phrases: List<String>) {
    val context = LocalContext.current
    val prefs = app.voicePrefs
    var on by remember { mutableStateOf(prefs.wakeWhileLocked) }
    var onlyCharging by remember { mutableStateOf(prefs.wakeOnlyCharging) }
    var isAssistant by remember { mutableStateOf(AssistantRole.isHeld(context)) }
    var canNotify by remember { mutableStateOf(LockedWake.canNotify(context)) }
    LifecycleResumeEffect(Unit) {
        on = prefs.wakeWhileLocked
        isAssistant = AssistantRole.isHeld(context)
        canNotify = LockedWake.canNotify(context)
        onPauseOrDispose {}
    }
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = LockedWake.canNotify(context) }
    val button = Modifier.fillMaxWidth().heightIn(min = 44.dp)

    SettingsToggleRow(
        title = tr("Listen while locked"),
        subtitle = tr("Hear the phrase with the screen off or the phone locked. You unlock the phone, then the assistant listens. Works best in a quiet room."),
        icon = Icons.Rounded.Lock,
        iconTint = ConduitColors.Voice,
        checked = on,
        onCheckedChange = {
            on = it
            prefs.wakeWhileLocked = it
            app.lockedWake.refresh()
            if (it && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
    )
    if (!on) return
    val unheard = phrases.filterNot(WakePhraseTokens::canHear)
    if (!isAssistant || !canNotify || unheard.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isAssistant) {
            SettingsNoticeBanner(message = tr("Set Conduit as the phone's assistant to use this."))
            ConduitAccentButton(tr("Set as default assistant"), { AssistantRole.openSettings(context) }, button, style = AccentButtonStyle.TONAL)
        }
        if (!canNotify) {
            SettingsNoticeBanner(message = tr("Allow notifications to use this. One shows while the phone listens, with a button to stop."))
            ConduitAccentButton(tr("Open notification settings"), {
                runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
            }, button, style = AccentButtonStyle.TONAL)
        }
        if (unheard.isNotEmpty()) {
            SettingsNoticeBanner(message = trf("Not heard while locked: %s. Use English words of the letters A to Z.", unheard.joinToString(", ")))
        }
    }
    ConduitHairlineDivider(insetStart = 14.dp)
    SettingsToggleRow(
        title = tr("Only while charging"),
        subtitle = tr("Listening all day drains the battery faster."),
        icon = Icons.Rounded.BatteryChargingFull,
        iconTint = ConduitColors.Success,
        checked = onlyCharging,
        onCheckedChange = { onlyCharging = it; prefs.wakeOnlyCharging = it; app.lockedWake.refresh() },
    )
}
