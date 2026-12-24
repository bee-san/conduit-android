package app.conduit.android.ui

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.conduit.android.ConduitApp
import app.conduit.android.assistant.*
import app.conduit.android.data.tr
import app.conduit.android.net.runCatchingDashboard
import app.conduit.android.proto.BotProfile
import app.conduit.android.ui.theme.*
import app.conduit.android.ui.theme.SettingsRowTitle

/** Settings > Voice > Digital assistant. */
@Composable
fun AssistantSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as? ConduitApp
    val prefs = remember(context) { app?.assistantPrefs ?: AssistantPrefs(context) }
    var held by remember { mutableStateOf(AssistantRole.isHeld(context)) }
    var appLockEnabled by remember { mutableStateOf(app?.connection?.savedCredentials()?.requireBiometric == true) }
    var systemAccess by remember { mutableStateOf(AssistantRole.systemScreenAccess(context)) }
    fun readActiveProfile() = app?.connection?.savedCredentials()?.profile?.trim()?.takeIf { it.isNotEmpty() } ?: "default"
    var activeProfile by remember { mutableStateOf(readActiveProfile()) }
    var startWith by remember { mutableStateOf(prefs.startWith) }
    var target by remember { mutableStateOf(prefs.conversationTarget) }
    var selectedProfile by remember { mutableStateOf(prefs.conversationProfile ?: activeProfile) }
    var menuOpen by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var roster by remember { mutableStateOf<Map<String, BotProfile>>(emptyMap()) }
    var speakReplies by remember { mutableStateOf(prefs.speakTypedReplies) }
    var offerScreenContext by remember { mutableStateOf(prefs.offerScreenContext) }
    var allowOnLockScreen by remember { mutableStateOf(prefs.allowOnLockScreen) }
    LifecycleResumeEffect(Unit) {
        held = AssistantRole.isHeld(context)
        appLockEnabled = app?.connection?.savedCredentials()?.requireBiometric == true
        systemAccess = AssistantRole.systemScreenAccess(context)
        val latestActive = readActiveProfile()
        activeProfile = latestActive
        selectedProfile = prefs.conversationProfile ?: latestActive
        speakReplies = prefs.speakTypedReplies
        offerScreenContext = prefs.offerScreenContext
        allowOnLockScreen = prefs.allowOnLockScreen
        onPauseOrDispose {}
    }
    LaunchedEffect(app) {
        val conduit = app ?: return@LaunchedEffect
        profiles = runCatchingDashboard { conduit.conduitConnection.profiles() }.getOrDefault(emptyList())
        roster = runCatchingDashboard { conduit.conduitConnection.botRoster()?.bots.orEmpty() }.getOrDefault(emptyList()).associateBy { it.name }
    }
    val profileChoices = remember(profiles, selectedProfile, activeProfile) { SessionsViewModel.orderProfiles(profiles + selectedProfile + activeProfile, listOf(activeProfile)) }
    val openSystemSettings = { AssistantRole.openSettings(context) }
    val btnMod = Modifier.fillMaxWidth().heightIn(min = 44.dp)

    SettingsSubpageScaffold(title = tr("Digital assistant"), onBack = onBack) {
        item(key = "assistant-status") {
            AssistantSection(tr("Default assistant")) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Default assistant"), style = MaterialTheme.typography.titleSmall, color = ConduitColors.TextPrimary)
                        Text(if (held) tr("Conduit is your phone's assistant.") else tr("Not set as your phone's assistant yet."), style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                    }
                    SettingsStatusPill(if (held) tr("Active") else tr("Not set"), if (held) ConduitColors.Success else ConduitColors.TextSecondary)
                }
                ConduitHairlineDivider(insetStart = 14.dp)
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConduitAccentButton(if (held) tr("Open assistant settings") else tr("Set as default assistant"), openSystemSettings, btnMod)
                    if (!held) ConduitAccentButton(tr("Open assistant settings"), openSystemSettings, btnMod, style = AccentButtonStyle.TONAL)
                    Footnote(tr("Android's Digital assistant app setting controls which assistant opens from the power button, Home long press, or gesture. On some phones it is under Settings > Apps > Default apps."))
                }
            }
        }
        item(key = "assistant-behavior") {
            AssistantSection(tr("Behavior")) {
                SegmentedSetting(tr("Start with"), AssistantStart.entries, startWith, { tr(it.title) }) { startWith = it; prefs.startWith = it }
                ConduitHairlineDivider(insetStart = 14.dp)
                SegmentedSetting(tr("Conversation"), AssistantConversationTarget.entries, target, { tr(it.title) }) { target = it; prefs.conversationTarget = it }
                ConduitHairlineDivider(insetStart = 14.dp)
                Box(Modifier.fillMaxWidth()) {
                    SettingsBadgeRow(
                        title = tr("Bot / Profile"), subtitle = if (target == AssistantConversationTarget.BotChat) tr("The bot whose Bot Chat the assistant opens.") else tr("The profile new assistant chats use."),
                        icon = Icons.Rounded.SmartToy, iconTint = ConduitColors.Voice, trailingValue = profileDisplayName(selectedProfile, roster), onClick = { menuOpen = true },
                    )
                    ProfileDropdownMenu(menuOpen, selectedProfile, profileChoices, roster, { menuOpen = false }) { selectedProfile = it; prefs.conversationProfile = it; menuOpen = false }
                }
                ConduitHairlineDivider(insetStart = 14.dp)
                SettingsToggleRow(title = tr("Speak typed replies"), subtitle = tr("Read replies aloud in the assistant overlay when you ask with the keyboard."), icon = Icons.AutoMirrored.Rounded.VolumeUp, iconTint = ConduitColors.Voice, checked = speakReplies, onCheckedChange = { speakReplies = it; prefs.speakTypedReplies = it })
            }
        }
        item(key = "assistant-screen-context") {
            AssistantSection(tr("Screen context & lock screen")) {
                SettingsToggleRow(
                    title = tr("Offer screen context"),
                    subtitle = tr("Offer the current screen's text or a screenshot in the assistant overlay. Nothing is sent unless you turn it on for that turn. Password, OTP, and payment fields and hidden views are skipped in extracted screen text when apps mark them, but screenshots are not redacted and may include visible sensitive content."),
                    icon = Icons.Rounded.PhotoCamera, iconTint = ConduitColors.Accent, checked = offerScreenContext, onCheckedChange = { offerScreenContext = it; prefs.offerScreenContext = it },
                )
                if (offerScreenContext && systemAccess.anyDisabled) {
                    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val notice = when {
                            systemAccess.allDisabled -> tr("Android's screen text and screenshot access are off for Conduit. Turn them on in Digital assistant settings.")
                            systemAccess.textEnabled == false -> tr("Android's on-screen text access is off for Conduit. Turn it on in Digital assistant settings.")
                            else -> tr("Android's screenshot access is off for Conduit. Turn it on in Digital assistant settings.")
                        }
                        SettingsNoticeBanner(message = notice)
                        ConduitAccentButton(tr("Open assistant settings"), openSystemSettings, btnMod, style = AccentButtonStyle.TONAL)
                    }
                }
                ConduitHairlineDivider(insetStart = 14.dp)
                SettingsToggleRow(
                    title = tr("Allow on lock screen"),
                    subtitle = if (appLockEnabled) tr("Disabled while App Lock is on.") else tr("Open the assistant from the lock screen without unlocking. Voice-only new chat, no history and no screen context."),
                    icon = Icons.Rounded.Lock, iconTint = ConduitColors.Accent, checked = allowOnLockScreen && !appLockEnabled, enabled = !appLockEnabled, onCheckedChange = { allowOnLockScreen = it; prefs.allowOnLockScreen = it },
                )
            }
        }
        item(key = "assistant-preview") {
            AssistantSection(tr("Preview")) {
                SettingsBadgeRow(title = tr("Try assistant overlay"), subtitle = tr("Open the assistant over this screen."), icon = Icons.Rounded.AutoAwesome, iconTint = ConduitColors.Accent, onClick = {
                    val intent = Intent(context, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST)
                    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                })
            }
        }
    }
}

@Composable
private fun AssistantSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    ConduitSectionHeader(title, horizontalPadding = 0.dp)
    ConduitSettingsCard(Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth(), content = content) }
}

@Composable
private fun <T> SegmentedSetting(title: String, options: List<T>, selected: T, labelOf: (T) -> String, onSelect: (T) -> Unit) =
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsRowTitle(title)
        SettingsSegmentedBar(options, selected, labelOf, onSelect)
    }

/** Frosted profile / bot picker shared by the assistant overlay header and Settings. */
@Composable
internal fun ProfileDropdownMenu(
    expanded: Boolean, current: String, profiles: List<String>,
    rosterByName: Map<String, BotProfile>, onDismiss: () -> Unit, onPick: (String) -> Unit,
) = ConduitDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    profiles.forEach { profile ->
        val selected = profile.equals(current, ignoreCase = true)
        DropdownMenuItem(
            text = { Text(profileDisplayName(profile, rosterByName), color = if (selected) ConduitColors.Accent else ConduitColors.TextPrimary, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
            trailingIcon = if (selected) { { Icon(Icons.Rounded.Check, tr("Selected"), tint = ConduitColors.Accent) } } else null,
            onClick = { onPick(profile) },
            colors = conduitMenuItemColors(),
        )
    }
}
