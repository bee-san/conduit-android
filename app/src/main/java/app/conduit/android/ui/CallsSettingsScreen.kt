package app.conduit.android.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.conduit.android.ConduitApp
import app.conduit.android.calls.ringtoneTitle
import app.conduit.android.data.CallsSettingsModel
import app.conduit.android.data.HermesAutoAnswer
import app.conduit.android.data.HermesCallPrefs
import app.conduit.android.data.HermesCallsApi
import app.conduit.android.data.InstallationId
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.proto.HermesCallCopy
import app.conduit.android.proto.canEnableCalls
import app.conduit.android.push.ActivePushTransport
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitCircleButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import kotlinx.coroutines.launch

/**
 * Settings > Calls from Hermes: test call, host-synced call rules and limits, per-bot
 * ringtone & auto-answer delay (`SettingsSegmentedBar`), Android call delivery shortcuts,
 * and how calls work.
 */
@Composable
fun CallsSettingsScreen(
    connection: ConduitConnection,
    onBack: () -> Unit,
    profile: String? = null,
    onOpenNotifications: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as ConduitApp
    // The profile on screen (the active bot the caller names), so the paired gate
    // asks for the same profile Settings > Notifications pairs; the signed-in
    // profile is only the fallback when the caller names none.
    val requestedProfile = profile
    val profile = remember(connection, requestedProfile) {
        requestedProfile?.takeIf { it.isNotBlank() } ?: connection.savedCredentials()?.profile ?: "default"
    }
    // Direct Connection pairing (Settings > Notifications) is app-local: it
    // writes no host pairing file, so the host's paired flag alone would keep
    // this gate shut after pairing there. Direct-armed opens it alongside.
    val directEnabled by app.pushClient.directEnabled.collectAsState()
    val activeTransport by app.pushClient.activeTransportState.collectAsState()
    val directArmed = directEnabled && activeTransport == ActivePushTransport.DIRECT
    val prefs = remember { HermesCallPrefs(context) }
    val model = remember(profile) {
        CallsSettingsModel(
            scope = app.appScope,
            backend = HermesCallsApi { method, path, p, query, body ->
                app.connection.dashboardPluginRequest(method, path, p, query, body)
            },
            profile = profile,
            // Read at tap time off the flows, not the composition's snapshot:
            // a test call on a Direct-armed profile rings through the rings
            // feed, fetched at once for this screen's profile (which need
            // not be the profile the watcher sweep is polling).
            directArmed = {
                app.pushClient.directEnabled.value &&
                    app.pushClient.activeTransportState.value == ActivePushTransport.DIRECT
            },
            pollRingsNow = { p -> app.directPushWatcher.pollRingsOnce(p) },
            onSettingsSaved = { p, saved -> app.directPushWatcher.updateCallsEnabled(p, saved.enabled) },
        )
    }
    LaunchedEffect(model) { model.load() }
    DisposableEffect(model) { onDispose { app.appScope.launch { model.flush() } } }
    val state by model.state.collectAsState()
    val status = state.status
    val draft = state.draft

    var rings by remember { mutableStateOf(prefs.ringsLikeCall) }
    var ringtoneAll by remember { mutableStateOf(prefs.ringtoneForAll) }
    var ringtoneOwn by remember { mutableStateOf(prefs.ownRingtone(profile)) }
    var autoAnswer by remember { mutableStateOf(prefs.autoAnswer(profile)) }
    var speaker by remember { mutableStateOf(prefs.startsOnSpeaker) }
    var rulesText by remember(status?.settings?.rules) { mutableStateOf(status?.settings?.rules.orEmpty()) }

    // The system's own ringtone picker: any sound on the phone, as Android allows.
    var pickingOwn by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val picked: Uri? = result.data?.let {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                it.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION") it.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
        }
        // A silent pick (null) keeps the phone's default rather than ringing nothing.
        if (pickingOwn) {
            ringtoneOwn = picked?.toString()
            prefs.setOwnRingtone(profile, ringtoneOwn)
        } else {
            ringtoneAll = picked?.toString()
            prefs.ringtoneForAll = ringtoneAll
        }
    }
    fun pickRingtone(own: Boolean, current: String?) {
        pickingOwn = own
        picker.launch(
            Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                putExtra(
                    RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                    current?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                )
            },
        )
    }

    val botName = remember(profile) {
        if (profile == "default") HermesCallCopy.DEFAULT_NAME else profile.replaceFirstChar { it.uppercase() }
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Calls from Hermes"),
        subtitle = tr("Ringtones & auto-answer"),
        onBack = onBack,
    ) {
        // 1. Try a test call
        item(key = "calls-test") {
            ConduitSectionHeader(title = tr("Try a test call"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Footnote(tr("The host rings the phone calls go to at once, with no chat and no model, and says where it went."))
                    ConduitAccentButton(
                        label = if (state.testing) tr("Ringing…") else tr("Test a call"),
                        icon = Icons.Rounded.PhoneInTalk,
                        style = AccentButtonStyle.PRIMARY,
                        enabled = !state.testing && status?.canEnableCalls(directArmed) == true,
                        onClick = { model.testCall(InstallationId.of(context)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.testMessage?.let {
                        SettingsNoticeBanner(
                            message = it,
                            isPositive = state.testRang,
                            isError = !state.testRang,
                        )
                    }
                }
            }
        }

        // 2. Host-synced call controls, ringtones & auto-answer
        item(key = "calls-main") {
            ConduitSectionHeader(title = tr("Calls from Hermes"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                when {
                    status != null -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsToggleRow(
                                title = tr("Hermes can call me"),
                                subtitle = tr("When a job you asked about is done, Hermes calls you so you can talk it through. Your phone rings like a phone call; where it can't, a “Hermes wants to talk” notification comes instead: tap Talk to answer."),
                                icon = Icons.Rounded.Call,
                                iconTint = ConduitColors.Voice,
                                checked = draft.enabled,
                                enabled = status.canEnableCalls(directArmed),
                                onCheckedChange = { on -> model.change { it.copy(enabled = on) } },
                            )
                            if (!status.canEnableCalls(directArmed)) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SettingsNoticeBanner(
                                        message = tr("Pair this phone with this profile first, in Settings > Notifications. Calls stay off until this profile is paired."),
                                    )
                                    ConduitAccentButton(
                                        label = tr("Open Notifications settings"),
                                        style = AccentButtonStyle.TONAL,
                                        onClick = onOpenNotifications,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            if (draft.enabled) {
                                ConduitHairlineDivider(insetStart = 14.dp)
                                SettingsToggleRow(
                                    title = tr("Ring like a phone call"),
                                    subtitle = tr("On this phone. Off, a “Hermes wants to talk” notification comes instead: tap Talk to answer."),
                                    icon = Icons.Rounded.NotificationsActive,
                                    iconTint = ConduitColors.Accent,
                                    checked = rings,
                                    onCheckedChange = { on ->
                                        rings = on
                                        prefs.ringsLikeCall = on
                                    },
                                )
                                if (rings) {
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsBadgeRow(
                                        title = tr("Ringtone"),
                                        subtitle = tr("Each bot can ring with its own tone, any sound on this phone."),
                                        icon = Icons.Rounded.MusicNote,
                                        iconTint = ConduitColors.Voice,
                                        trailingValue = ringtoneTitle(context, ringtoneAll),
                                        onClick = { pickRingtone(own = false, current = ringtoneAll) },
                                    )
                                    if (profile != "default") {
                                        ConduitHairlineDivider()
                                        SettingsBadgeRow(
                                            title = trf("Ringtone for %s", botName),
                                            icon = Icons.Rounded.SmartToy,
                                            iconTint = ConduitColors.Accent,
                                            trailingValue = if (ringtoneOwn == null) {
                                                tr("Same as other bots")
                                            } else {
                                                ringtoneTitle(context, ringtoneOwn)
                                            },
                                            onClick = { pickRingtone(own = true, current = ringtoneOwn) },
                                        )
                                        if (ringtoneOwn != null) {
                                            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                                                ConduitAccentButton(
                                                    label = tr("Use the same ringtone as other bots"),
                                                    style = AccentButtonStyle.TONAL,
                                                    onClick = {
                                                        ringtoneOwn = null
                                                        prefs.setOwnRingtone(profile, null)
                                                    },
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        }
                                    }
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = tr("Answer automatically"),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = ConduitColors.TextPrimary,
                                        )
                                        SettingsSegmentedBar(
                                            options = HermesAutoAnswer.entries,
                                            selectedOption = autoAnswer,
                                            labelOf = { delay ->
                                                when (delay) {
                                                    HermesAutoAnswer.Off -> tr("Off")
                                                    HermesAutoAnswer.After3 -> tr("3s")
                                                    HermesAutoAnswer.After5 -> tr("5s")
                                                    HermesAutoAnswer.After10 -> tr("10s")
                                                }
                                            },
                                            descriptionOf = { it.title },
                                            onSelect = { picked ->
                                                autoAnswer = picked
                                                prefs.setAutoAnswer(profile, picked)
                                            },
                                        )
                                        Footnote(
                                            trf(
                                                "Calls from %s connect on their own after the wait. Decline while it rings to stop it. A call never answers while you're on another call. Android may keep the call ringing until you tap Answer when the app is closed.",
                                                botName,
                                            ),
                                        )
                                    }
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsToggleRow(
                                        title = tr("Start on the speaker"),
                                        subtitle = tr("A call you answer starts on the speaker instead of the earpiece, unless headphones or a car are connected. For every bot, on this phone. Takes effect once live voice is added."),
                                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                                        iconTint = ConduitColors.Accent,
                                        checked = speaker,
                                        onCheckedChange = { on ->
                                            speaker = on
                                            prefs.startsOnSpeaker = on
                                        },
                                    )
                                }

                                ConduitHairlineDivider(insetStart = 14.dp)
                                SettingsToggleRow(
                                    title = tr("Call when I ask"),
                                    subtitle = tr("Say “call me when it's done” during a live call, or ask Hermes in a chat to call you. Hermes calls about that job once the call has ended; if it finishes while you're still talking, you hear about it in the call instead."),
                                    icon = Icons.Rounded.ChatBubbleOutline,
                                    iconTint = ConduitColors.Accent,
                                    checked = draft.whenAsked,
                                    onCheckedChange = { on -> model.change { it.copy(whenAsked = on) } },
                                )

                                if (draft.decides != null) {
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsToggleRow(
                                        title = tr("Hermes decides when to call"),
                                        subtitle = tr("Hermes may also call on its own when news can't wait, within your limits. It never calls for routine updates."),
                                        icon = Icons.Rounded.AutoAwesome,
                                        iconTint = ConduitColors.Attention,
                                        checked = draft.decides == true,
                                        onCheckedChange = { on -> model.change { it.copy(decides = on) } },
                                    )
                                }

                                if (draft.decides == true && draft.rules != null) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        RulesField(rulesText, status.rulesMax) { text ->
                                            val limited = HermesCallCopy.limitRules(text, status.rulesMax) ?: text
                                            rulesText = limited
                                        }
                                        ConduitAccentButton(
                                            label = tr("Save note"),
                                            icon = Icons.Rounded.Save,
                                            style = AccentButtonStyle.TONAL,
                                            enabled = HermesCallCopy.rules(rulesText) != draft.rules,
                                            onClick = {
                                                model.change { it.copy(rules = HermesCallCopy.rules(rulesText)) }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }

                                if (draft.alerts != null) {
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsToggleRow(
                                        title = tr("Call about approvals and questions"),
                                        subtitle = if (draft.alerts == true && draft.quietAtScreen == true) {
                                            tr("Hermes calls when it has waited for your OK or an answer, or when a request fails. In a live call you can answer out loud.")
                                        } else {
                                            tr("Hermes calls when it has waited a minute for your OK or an answer, or when a request fails. In a live call you can answer out loud.")
                                        },
                                        icon = Icons.Rounded.VerifiedUser,
                                        iconTint = ConduitColors.Success,
                                        checked = draft.alerts == true,
                                        onCheckedChange = { on -> model.change { it.copy(alerts = on) } },
                                    )
                                }

                                if (draft.alerts == true && draft.quietAtScreen != null) {
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsToggleRow(
                                        title = tr("Wait while I'm at a screen"),
                                        subtitle = tr("When this is on, Hermes waits longer before calling, up to 10 minutes, while you're talking to it in Hermes Desktop, the dashboard or a terminal, or have the chat open in Conduit, and a failed request there only sends a notification."),
                                        icon = Icons.Rounded.Timer,
                                        iconTint = ConduitColors.AuraText,
                                        checked = draft.quietAtScreen == true,
                                        onCheckedChange = { on -> model.change { it.copy(quietAtScreen = on) } },
                                    )
                                }

                                ConduitHairlineDivider(insetStart = 14.dp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    val gaps = HermesCallCopy.gapChoices(status.minGapBounds, draft.minGapSeconds)
                                    SettingsPickerRow(
                                        title = tr("Time between calls"),
                                        value = HermesCallCopy.gap(draft.minGapSeconds),
                                        choices = gaps.map(HermesCallCopy::gap),
                                    ) { index ->
                                        model.change { it.copy(minGapSeconds = gaps[index]) }
                                    }
                                    ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                                    StepperRow(
                                        title = trf("Calls per hour: %s", draft.perHour),
                                        value = draft.perHour,
                                        bounds = status.perHourBounds,
                                    ) { v -> model.change { it.copy(perHour = v) } }
                                    ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                                    StepperRow(
                                        title = trf("Calls per day: %s", draft.perDay),
                                        value = draft.perDay,
                                        bounds = status.perDayBounds,
                                    ) { v -> model.change { it.copy(perDay = v) } }
                                    Footnote(tr("Past a limit, a finished job sends its usual notification instead of calling. These settings are this profile's, kept on your Hermes host."))
                                }
                            }

                            if (state.saveFailed) {
                                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                    SettingsNoticeBanner(
                                        message = tr("Hermes didn't take that change. The settings are back as the host keeps them."),
                                        isError = true,
                                    )
                                }
                            }
                        }
                    }

                    state.loadFailed -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SettingsNoticeBanner(
                                message = tr("Couldn't read Hermes' call settings."),
                                isError = true,
                            )
                            ConduitAccentButton(
                                label = tr("Try again"),
                                icon = Icons.Rounded.Refresh,
                                style = AccentButtonStyle.TONAL,
                                onClick = { model.load() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    else -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = ConduitColors.Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = tr("Loading call settings…"),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }

        // 3. Android call delivery shortcuts
        item(key = "calls-delivery") {
            ConduitSectionHeader(title = tr("Android call delivery"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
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
                        val badgeShape = RoundedCornerShape(9.dp)
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(badgeShape)
                                .background(ConduitColors.Voice.copy(alpha = 0.14f))
                                .border(0.5.dp, ConduitColors.Voice.copy(alpha = 0.25f), badgeShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = ConduitColors.Voice,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("Full-screen lock-screen alerts"),
                                style = MaterialTheme.typography.titleSmall,
                                color = ConduitColors.TextPrimary,
                            )
                            Text(
                                text = tr("Allow full-screen incoming call notifications and unrestricted background delivery so Hermes can ring reliably."),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ConduitAccentButton(
                            label = tr("Call alerts"),
                            icon = Icons.Rounded.PhoneInTalk,
                            style = AccentButtonStyle.TONAL,
                            onClick = { openCallNotificationSettings(context) },
                            modifier = Modifier.weight(1f),
                        )
                        ConduitAccentButton(
                            label = tr("Battery"),
                            icon = Icons.Rounded.BatteryChargingFull,
                            style = AccentButtonStyle.TONAL,
                            onClick = { openBatterySettings(context) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 4. How calls work
        item(key = "calls-how") {
            ConduitSectionHeader(title = tr("How to use calls"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HowToCallRow(
                        icon = Icons.Rounded.ChatBubbleOutline,
                        text = tr("Ask in any chat or voice call: “Call me when the tests finish.” Your phone rings once the job is done, and answering opens that chat."),
                    )
                    if (draft.decides != null) {
                        HowToCallRow(
                            icon = Icons.Rounded.Timer,
                            text = tr("To be called when something happens, ask Hermes to watch for it: “Check my homelab every 5 minutes and call me if it's down for more than 10 minutes.” Hermes sets up a scheduled check that calls you."),
                        )
                    }
                    if (draft.rules != null) {
                        HowToCallRow(
                            icon = Icons.Rounded.VerifiedUser,
                            text = tr("To let Hermes call on its own, turn on Hermes decides when to call and write what's worth a call. Hermes checks your note before each call it decides to make."),
                        )
                    } else if (draft.decides != null) {
                        HowToCallRow(
                            icon = Icons.Rounded.VerifiedUser,
                            text = tr("To let Hermes call on its own when news can't wait, turn on Hermes decides when to call."),
                        )
                    }
                    HowToCallRow(
                        icon = Icons.Rounded.Call,
                        text = tr("If you decline or miss a call, Hermes knows the next time you write in that chat."),
                    )
                }
            }
        }
    }
}

/** A setting's name and value; a tap opens its [choices], and [onPick] gets the chosen one's index. */
@Composable
internal fun SettingsPickerRow(title: String, value: String, choices: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { open = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Side by side while both fit on one line, else the value goes below: neither is cut off or broken up.
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium, color = ConduitColors.TextPrimary)
                Text(value, style = MaterialTheme.typography.labelLarge, color = ConduitColors.Accent)
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEachIndexed { index, choice ->
                val isSelected = choice == value
                DropdownMenuItem(
                    text = {
                        Text(
                            text = choice,
                            color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = tr("Selected"),
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        onPick(index)
                    },
                )
            }
        }
    }
}

@Composable
private fun StepperRow(title: String, value: Int, bounds: IntRange, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = ConduitColors.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        ConduitCircleButton(
            icon = Icons.Rounded.Remove,
            contentDescription = tr("Decrease"),
            size = 34.dp,
            iconSize = 18.dp,
            tint = ConduitColors.Accent,
            enabled = value > bounds.first,
            onClick = { onChange(value - 1) },
        )
        Spacer(Modifier.width(8.dp))
        ConduitCircleButton(
            icon = Icons.Rounded.Add,
            contentDescription = tr("Increase"),
            size = 34.dp,
            iconSize = 18.dp,
            tint = ConduitColors.Accent,
            enabled = value < bounds.last,
            onClick = { onChange(value + 1) },
        )
    }
}

@Composable
private fun RulesField(text: String, max: Int, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = tr("What's worth a call"),
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = trf(
                "%s / %s. One line per thing worth a call; Hermes checks it before each call it decides to make.",
                text.codePointCount(0, text.length),
                max,
            ),
            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
            color = ConduitColors.TextSecondary,
        )
    }
}

@Composable
private fun HowToCallRow(icon: ImageVector, text: String, tint: Color = ConduitColors.Accent) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun openCallNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openBatterySettings(context: Context) {
    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { runCatching { context.startActivity(fallback) } }
}
