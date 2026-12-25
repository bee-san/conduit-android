package app.conduit.android.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.ConduitApp
import app.conduit.android.data.EdgeSpeakingVoices
import app.conduit.android.data.SpeakingVoiceModel
import app.conduit.android.data.SpeechServerStatus
import app.conduit.android.data.SpeechServerTestResult
import app.conduit.android.data.SpeechToTextModel
import app.conduit.android.data.speechToTextName
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.voice.DictationCustomWords
import app.conduit.android.voice.DictationEngine
import app.conduit.android.voice.ReadAloudSpeed
import app.conduit.android.voice.TurnPause
import app.conduit.android.voice.VoiceMode
import app.conduit.android.voice.VoiceSpeechOutput
import app.conduit.android.voice.WakePhraseMatcher
import app.conduit.android.voice.history.VoiceSavesState
import app.conduit.android.voice.live.DirectLiveProvider
import app.conduit.android.voice.live.GeminiLiveAvailability
import app.conduit.android.voice.live.GptLiveProvider
import app.conduit.android.voice.live.LiveAnswerLength
import app.conduit.android.voice.live.LocalLiveStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings > Voice: Voice Mode radio card, live provider status & answer
 * length segmented bar, Local Live speech server configuration, Classic controls, Call audio &
 * screen, Read Aloud controls, Wake phrase editor, and Dictation & voice message settings.
 */
@Composable
fun VoiceSettingsScreen(onBack: () -> Unit, profile: String? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as ConduitApp
    val prefs = app.voicePrefs
    // Hermes may change these while the page is open.
    val agentRevision by app.agentSettings.revision.collectAsStateWithLifecycle()
    var readReplies by remember(agentRevision) { mutableStateOf(prefs.readRepliesAloud) }
    var speed by remember { mutableStateOf(prefs.readAloudSpeed) }
    var speechOutput by remember { mutableStateOf(prefs.speechOutput) }
    val hermesVoice = speechOutput == VoiceSpeechOutput.Hermes
    fun pickSpeechOutput(picked: VoiceSpeechOutput) {
        speechOutput = picked
        prefs.speechOutput = picked
        app.voiceBackend.resetSpeechFallback()
    }
    var continuous by remember(agentRevision) { mutableStateOf(prefs.continuousConversation) }
    var awake by remember { mutableStateOf(prefs.keepScreenAwake) }
    var orb by remember { mutableStateOf(prefs.animateCallOrb) }
    var keepListening by remember { mutableStateOf(prefs.keepListeningWhenLocked) }
    var saveCalls by remember { mutableStateOf(prefs.saveVoiceCalls) }
    var mode by remember(agentRevision) { mutableStateOf(prefs.voiceMode) }
    var pushToTalk by remember(agentRevision) { mutableStateOf(prefs.pushToTalk) }
    var turnPause by remember(agentRevision) { mutableStateOf(prefs.turnPause) }
    var answerLength by remember(agentRevision) { mutableStateOf(LiveAnswerLength.of(prefs.liveAnswerLength)) }
    fun pickAnswerLength(picked: LiveAnswerLength) {
        answerLength = picked
        prefs.liveAnswerLength = picked.key
    }
    val liveConsent by prefs.liveConsent.collectAsStateWithLifecycle()
    var openScreenQuestion by rememberSaveable { mutableStateOf(false) }
    var openAssistant by rememberSaveable { mutableStateOf(false) }
    val pluginCapabilities by app.connection.pluginCapabilities.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.agentSettings.sync() }

    if (openAssistant) {
        BackHandler { openAssistant = false }
        AssistantSettingsScreen(onBack = { openAssistant = false })
        return
    }
    if (openScreenQuestion) {
        BackHandler { openScreenQuestion = false }
        ScreenQuestionSettingsScreen(onBack = { openScreenQuestion = false })
        return
    }

    // The active profile (the caller names it, as CallsSettings does; the
    // signed-in profile is only the fallback): the speaking voice is set on
    // Hermes for this profile, and other profiles keep their own.
    val requestedProfile = profile
    val speakingProfile = remember(requestedProfile) {
        requestedProfile?.takeIf { it.isNotBlank() }
            ?: app.connection.savedCredentials()?.profile
            ?: "default"
    }
    val speakingVoiceModel = remember(speakingProfile) {
        SpeakingVoiceModel(
            scope = app.appScope,
            backend = app.connection.speakingVoiceBackend(),
            previewer = app.connection.speakingVoicePreviewer(context),
            initialProfile = speakingProfile,
            loadProfiles = {
                SessionsViewModel.orderProfiles(
                    app.connection.profiles(),
                    fallback = listOf(speakingProfile),
                )
            },
        )
    }
    val speakingVoiceState by speakingVoiceModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(speakingVoiceModel) { speakingVoiceModel.load() }
    val speechToTextModel = remember(speakingProfile) {
        SpeechToTextModel(
            scope = app.appScope,
            backend = app.connection.speechToTextBackend(),
            initialProfile = speakingProfile,
            loadProfiles = {
                SessionsViewModel.orderProfiles(
                    app.connection.profiles(),
                    fallback = listOf(speakingProfile),
                )
            },
        )
    }
    LaunchedEffect(speechToTextModel) { speechToTextModel.load() }
    // A preview never outlives this screen or a switch to "This phone":
    // both stop its synth/playback instead of leaving orphan audio.
    LaunchedEffect(speechOutput) { if (!hermesVoice) speakingVoiceModel.stopPreview() }
    DisposableEffect(speakingVoiceModel) { onDispose { speakingVoiceModel.stopPreview() } }

    // The host's word on the live provider, asked when the page opens in that mode.
    var geminiStatus by remember { mutableStateOf<GeminiLiveAvailability?>(null) }
    var readinessTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(mode, readinessTick) {
        val provider = mode.liveProvider
        if (provider != null) {
            geminiStatus = null
            geminiStatus = try {
                app.liveTokens(provider).availability()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                GeminiLiveAvailability.Unavailable(dashboardErrorMessage(e))
            }
        }
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Voice"),
        subtitle = tr(mode.title),
        onBack = onBack,
    ) {
        // 1. Voice mode radio card
        item(key = "voice-mode") {
            ConduitSectionHeader(title = tr("Voice mode"), horizontalPadding = 0.dp)
            VoiceModeSelectorCard(
                selectedMode = mode,
                onSelectMode = { picked ->
                    mode = picked
                    prefs.voiceMode = picked
                },
            )
        }

        // 2. Direct live provider status & answer length
        val liveProvider = mode.liveProvider
        if (liveProvider != null) {
            item(key = "live-provider-${liveProvider.name}") {
                ConduitSectionHeader(title = liveProvider.displayName, horizontalPadding = 0.dp)
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val status = geminiStatus
                        LiveStatusRow(
                            text = when (status) {
                                null -> tr("Checking with Hermes…")
                                is GeminiLiveAvailability.Available -> liveProviderReadyText(status)
                                else -> status.userFacingReason(liveProvider)
                                    ?: GeminiLiveAvailability.notAvailable(liveProvider)
                            },
                            isAvailable = status?.isAvailable,
                            onCheck = { readinessTick += 1 },
                        )
                        if (liveProvider == DirectLiveProvider.Gemini &&
                            status is GeminiLiveAvailability.Unavailable &&
                            status.reason == "no_api_key"
                        ) {
                            SettingsNoticeBanner(
                                message = tr("Gemini Live currently requires GEMINI_API_KEY or GOOGLE_API_KEY on your Hermes server. The conduit_push plugin does not yet mint Live tokens from a Google AI Ultra OAuth sign-in."),
                            )
                        }
                        ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                        LiveVoiceConsentRow(liveProvider, granted = liveProvider in liveConsent) {
                            prefs.setLiveConsent(liveProvider, granted = false)
                        }
                        ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                        AnswerLengthPicker(answerLength, ::pickAnswerLength)
                        SaveCallsRow(saveCalls) { saveCalls = it; prefs.saveVoiceCalls = it }
                        Footnote(
                            when (liveProvider) {
                                DirectLiveProvider.Qwen -> tr("Qwen Live credentials stay on your Hermes server (DASHSCOPE_API_KEY), which mints a short-lived token for each call.")
                                DirectLiveProvider.Grok -> tr("Grok Live runs through your Hermes server, which connects to xAI with its own sign-in. The xAI key never reaches this phone.")
                                DirectLiveProvider.Gemini -> tr("Gemini Live credentials stay on your Hermes server, which mints a short-lived token for each call. The key never reaches this phone.")
                            },
                        )
                    }
                }
            }
        }

        if (mode == VoiceMode.GptLive) {
            item(key = "gpt-live") {
                val client = remember(speakingProfile) { app.gptLiveClient { speakingProfile } }
                GptLiveSettingsSection(client, prefs, granted = GptLiveProvider in liveConsent, answerLength, ::pickAnswerLength)
            }
        }

        // 3. Local Live speech server
        if (mode == VoiceMode.LocalLive) {
            item(key = "speech-server") { SpeechServerSection(app) }
        }

        // The direct providers have this switch in their own card.
        if (mode == VoiceMode.GptLive || mode == VoiceMode.LocalLive) {
            item(key = "save-calls") {
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    SaveCallsRow(saveCalls) { saveCalls = it; prefs.saveVoiceCalls = it }
                }
            }
        }

        // 4. Classic voice controls
        if (mode == VoiceMode.Classic) {
            item(key = "classic-voice") {
                ConduitSectionHeader(title = tr("Classic"), horizontalPadding = 0.dp)
                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsToggleRow(
                            title = tr("Push to talk"),
                            subtitle = tr("Classic voice: hold the microphone button while you speak and let go to send, so pauses never end your turn. Slide away before letting go to cancel. Pressing while Hermes speaks stops the reply. Calls from Hermes stay hands-free."),
                            icon = Icons.Rounded.TouchApp,
                            iconTint = ConduitColors.Voice,
                            checked = pushToTalk,
                            onCheckedChange = {
                                pushToTalk = it
                                prefs.pushToTalk = it
                            },
                        )
                        ConduitHairlineDivider(insetStart = 14.dp)
                        TurnPauseSetting(turnPause, pushToTalk) {
                            turnPause = it
                            prefs.turnPause = it
                        }
                        ConduitHairlineDivider(insetStart = 14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = tr("Speaks with"),
                                style = MaterialTheme.typography.titleSmall,
                                color = ConduitColors.TextPrimary,
                            )
                            SettingsSegmentedBar(
                                options = VoiceSpeechOutput.entries,
                                selectedOption = speechOutput,
                                labelOf = { speechOutputLabel(it) },
                                onSelect = ::pickSpeechOutput,
                            )
                            Footnote(speechOutputFootnote(speechOutput))
                        }
                        ConduitHairlineDivider(insetStart = 14.dp)
                        SettingsToggleRow(
                            title = tr("Continuous Conversation"),
                            subtitle = if (pushToTalk) {
                                tr("Not used while push to talk is on: each turn starts when you hold the button.")
                            } else {
                                tr("When enabled, Conduit automatically listens again after each response and keeps listening through long silences until you pause the mic. When disabled, the session stays open and you start the next listening turn manually. This does not change Pause Mic, Interrupt, Close, or wake-word settings.")
                            },
                            icon = Icons.Rounded.RecordVoiceOver,
                            iconTint = ConduitColors.Voice,
                            checked = continuous && !pushToTalk,
                            enabled = !pushToTalk,
                            onCheckedChange = {
                                continuous = it
                                prefs.continuousConversation = it
                            },
                        )
                        ConduitHairlineDivider(insetStart = 14.dp)
                        SettingsToggleRow(
                            title = tr("Keep listening when locked"),
                            subtitle = tr("A voice conversation that is already listening keeps going when you lock the phone or switch apps, so you can talk hands-free. While locked, Conduit always listens again after each response and keeps listening through silence. End it from its notification or from the app. Uses more battery."),
                            icon = Icons.Rounded.Lock,
                            iconTint = ConduitColors.Voice,
                            checked = keepListening,
                            onCheckedChange = {
                                keepListening = it
                                prefs.keepListeningWhenLocked = it
                            },
                        )
                    }
                }
            }
        }

        item(key = "unsaved-calls") {
            val saves by app.voiceCalls.saves.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { app.voiceCalls.publish() }
            UnsavedCallsSection(saves, saveCalls) { app.appScope.launch { app.voiceCalls.saveNow() } }
        }

        // 5. Call audio & screen
        item(key = "call-audio-screen") {
            ConduitSectionHeader(title = tr("Call audio & screen"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        title = tr("Keep phone awake during voice conversations"),
                        subtitle = tr("The screen stays on while a voice conversation is open. When off, the phone locks on its usual timer. Applies to this device."),
                        icon = Icons.Rounded.Smartphone,
                        iconTint = ConduitColors.Accent,
                        checked = awake,
                        onCheckedChange = {
                            awake = it
                            prefs.keepScreenAwake = it
                        },
                    )
                    ConduitHairlineDivider()
                    SettingsToggleRow(
                        title = tr("Animate the call orb"),
                        subtitle = tr("The orb on the live call screen moves with the call. Turn this off for a still orb that uses less battery. Applies to this device."),
                        icon = Icons.Rounded.AutoAwesome,
                        iconTint = ConduitColors.Voice,
                        checked = orb,
                        onCheckedChange = {
                            orb = it
                            prefs.animateCallOrb = it
                        },
                    )
                }
            }
        }

        // 6. Read Aloud
        item(key = "read-aloud") {
            ConduitSectionHeader(title = tr("Read Aloud"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        title = tr("Read replies aloud"),
                        subtitle = tr("Reads each reply in the open chat as it arrives, whether you typed or dictated the message. Stop it from the player or the speaker button. A reading starts only while Conduit is on screen, then carries on with the phone locked."),
                        icon = Icons.Rounded.Speed,
                        iconTint = ConduitColors.Accent,
                        checked = readReplies,
                        onCheckedChange = {
                            readReplies = it
                            prefs.readRepliesAloud = it
                        },
                    )
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = tr("Speed"),
                                style = MaterialTheme.typography.titleSmall,
                                color = ConduitColors.TextPrimary,
                            )
                            Text(
                                text = speed.label,
                                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                color = ConduitColors.Accent,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        SettingsSegmentedBar(
                            options = ReadAloudSpeed.entries,
                            selectedOption = speed,
                            labelOf = { it.label },
                            onSelect = { picked ->
                                speed = picked
                                prefs.readAloudSpeed = picked
                            },
                        )
                        Footnote(tr("How fast a reply is read aloud, without changing the voice's pitch. Applies from the next reply read, on this device. Voice conversations always play at normal speed."))
                    }
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = tr("Speaks with"),
                            style = MaterialTheme.typography.titleSmall,
                            color = ConduitColors.TextPrimary,
                        )
                        SettingsSegmentedBar(
                            options = VoiceSpeechOutput.entries,
                            selectedOption = speechOutput,
                            labelOf = { speechOutputLabel(it) },
                            onSelect = ::pickSpeechOutput,
                        )
                        Footnote(
                            if (speechOutput == VoiceSpeechOutput.SpeechServer) speechOutputFootnote(speechOutput)
                            else tr("Classic voice speaks with this voice too."),
                        )
                    }
                    ConduitHairlineDivider(insetStart = 14.dp)
                    SpeakingVoicePicker(
                        state = speakingVoiceState,
                        hermesVoice = hermesVoice,
                        onSelectProfile = speakingVoiceModel::select,
                        onPick = speakingVoiceModel::pick,
                        onRetry = speakingVoiceModel::retry,
                    )
                }
            }
        }

        // 7. Wake phrase
        item(key = "wake-phrase") {
            WakePhraseSection(app)
        }

        // 8. Let Hermes change settings
        if (pluginCapabilities.servesConduitSettings) {
            item(key = "agent-settings") {
                AgentSettingsModeSection(app.agentSettings)
            }
        }

        // 9. Dictation & voice messages
        item(key = "dictation") {
            DictationSection(app, speechToTextModel)
        }

        // 10. Ask Hermes About Screen
        item(key = "screen-question") {
            ConduitSectionHeader(title = tr("Ask Hermes About Screen"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                SettingsBadgeRow(
                    title = tr("Ask Hermes About Screen"),
                    subtitle = tr("Quick Settings tile for screenshots"),
                    icon = Icons.Rounded.PhotoCamera,
                    iconTint = ConduitColors.Accent,
                    onClick = { openScreenQuestion = true },
                )
            }
        }

        // 11. Digital assistant
        item(key = "digital-assistant") {
            ConduitSectionHeader(title = tr("Digital assistant"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                SettingsBadgeRow(
                    title = tr("Digital assistant"),
                    subtitle = tr("Set Conduit as your phone's assistant and choose its defaults"),
                    icon = Icons.Rounded.SmartToy,
                    iconTint = ConduitColors.Accent,
                    onClick = { openAssistant = true },
                )
            }
        }
    }
}

/** What the Hermes host says about a live mode; [isAvailable] is null while it is being asked. */
@Composable
internal fun LiveStatusRow(text: String, isAvailable: Boolean?, onCheck: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (isAvailable) {
            null -> CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = ConduitColors.Accent,
            )
            true -> Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = ConduitColors.Success,
                modifier = Modifier.size(20.dp),
            )
            false -> Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = ConduitColors.Attention,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        ConduitAccentButton(
            label = tr("Check"),
            icon = Icons.Rounded.Refresh,
            style = AccentButtonStyle.TONAL,
            enabled = isAvailable != null,
            onClick = onCheck,
        )
    }
}

/** How long a live call's answers run; every live mode shares the setting. */
@Composable
internal fun AnswerLengthPicker(selected: LiveAnswerLength, onSelect: (LiveAnswerLength) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = tr("Answer length"),
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
        SettingsSegmentedBar(
            options = LiveAnswerLength.entries,
            selectedOption = selected,
            labelOf = { tr(it.label) },
            onSelect = onSelect,
        )
    }
}

/** Radio-card selector for all 6 Voice modes with circular icon badges & accent wash. */
@Composable
private fun VoiceModeSelectorCard(
    selectedMode: VoiceMode,
    onSelectMode: (VoiceMode) -> Unit,
) {
    val view = LocalView.current
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            VoiceMode.entries.forEachIndexed { index, mode ->
                val isSelected = selectedMode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.RadioButton) {
                            Haptics.tap(view)
                            onSelectMode(mode)
                        }
                        .background(if (isSelected) ConduitColors.Accent.copy(alpha = 0.08f) else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { selected = isSelected },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) ConduitColors.Accent.copy(alpha = 0.18f) else ConduitColors.CardFill,
                            )
                            .then(
                                if (isSelected) {
                                    Modifier.border(0.75.dp, ConduitColors.Accent.copy(alpha = 0.45f), CircleShape)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = voiceModeIcon(mode),
                            contentDescription = null,
                            tint = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr(mode.title),
                            style = MaterialTheme.typography.titleSmall,
                            color = ConduitColors.TextPrimary,
                        )
                        Text(
                            text = voiceModeDescription(mode),
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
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
                if (index < VoiceMode.entries.lastIndex) {
                    ConduitHairlineDivider(insetStart = 16.dp, insetEnd = 0.dp)
                }
            }
        }
    }
}

private fun voiceModeIcon(mode: VoiceMode): ImageVector = when (mode) {
    VoiceMode.Classic -> Icons.Rounded.Mic
    VoiceMode.GeminiLive -> Icons.Rounded.AutoAwesome
    VoiceMode.QwenLive -> Icons.Rounded.GraphicEq
    VoiceMode.GptLive -> Icons.Rounded.Forum
    VoiceMode.GrokLive -> Icons.Rounded.RecordVoiceOver
    VoiceMode.LocalLive -> Icons.Rounded.Dns
}

private fun liveProviderReadyText(status: GeminiLiveAvailability.Available): String {
    val authLabel = status.auth?.let(::liveAuthDisplayLabel)
    return if (authLabel != null) {
        trf("Ready on this Hermes server (%s · %s).", status.model, authLabel)
    } else {
        trf("Ready on this Hermes server (%s).", status.model)
    }
}

private fun liveAuthDisplayLabel(auth: String): String = when (auth.trim().lowercase()) {
    "api_key" -> tr("API key")
    "supergrok" -> "SuperGrok"
    "ai_ultra" -> "Google AI Ultra"
    "oauth", "oauth2", "google_oauth" -> "OAuth"
    "subscription" -> tr("Subscription")
    "vertex" -> "Vertex AI"
    else -> auth
}

private fun speechOutputLabel(output: VoiceSpeechOutput): String = when (output) {
    VoiceSpeechOutput.OnDevice -> tr("This phone")
    VoiceSpeechOutput.Hermes -> tr("Hermes")
    VoiceSpeechOutput.SpeechServer -> tr("Speech server")
}

private fun speechOutputFootnote(output: VoiceSpeechOutput): String = when (output) {
    VoiceSpeechOutput.OnDevice -> tr("Replies are spoken with the voices built into Android, on this phone. Nothing to set up or pay for on Hermes.")
    VoiceSpeechOutput.Hermes -> tr("Replies are spoken by the text to speech your Hermes uses. If it can't speak a reply, this phone does.")
    VoiceSpeechOutput.SpeechServer -> tr("Replies in your speech server's own voice, so one server listens and speaks. Needs plugin 0.42 or later.")
}

private fun voiceModeDescription(mode: VoiceMode): String = when (mode) {
    VoiceMode.Classic -> tr("Hermes listens and replies with the speech to text and assistant voice set up above. Works with any Hermes server.")
    VoiceMode.GeminiLive -> tr("A real-time conversation with Gemini that hands the work to Hermes. Needs the Hermes notifier plugin and Gemini Live credentials on your Hermes server.")
    VoiceMode.QwenLive -> tr("A real-time conversation with Qwen that hands the work to Hermes. Needs the Hermes notifier plugin and a DashScope key on your Hermes server.")
    VoiceMode.GptLive -> tr("A real-time conversation on your Hermes server's ChatGPT sign-in that hands the work to Hermes. Needs the Hermes notifier plugin.")
    VoiceMode.GrokLive -> tr("A real-time conversation with Grok that hands the work to Hermes. Needs the Hermes notifier plugin and a signed-in xAI account or key on your Hermes server.")
    VoiceMode.LocalLive -> tr("A hands-free call through a speech server you run, such as Hugging Face speech-to-speech. Everything you say goes to Hermes as a turn in the call's chat, and Hermes' reply is spoken as it is written.")
}

@Composable
private fun VoiceIconLabel(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color = ConduitColors.Accent,
) {
    val badgeShape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(badgeShape)
                .background(tint.copy(alpha = 0.14f))
                .border(0.5.dp, tint.copy(alpha = 0.25f), badgeShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                )
            }
        }
    }
}

/**
 * The bot chips shared by the speaking voice and speech-to-text pickers.
 * Chips, not a segmented bar: five long bot names would squeeze and clip
 * there; chips wrap instead (the ApprovalCard FlowRow pattern). [includeAllBots]
 * puts "All bots" first for the speech-to-text picker, where null selects every bot.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BotChipFlowRow(
    bots: List<String>,
    selected: String?,
    enabled: Boolean,
    includeAllBots: Boolean,
    onSelect: (String?) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (includeAllBots) {
            BotChip(
                label = tr("All bots"),
                isSelected = selected == null,
                enabled = enabled,
                onClick = { onSelect(null) },
            )
        }
        bots.forEach { bot ->
            BotChip(
                label = profileDisplayName(bot),
                isSelected = bot == selected,
                enabled = enabled,
                onClick = { onSelect(bot) },
            )
        }
    }
}

@Composable
private fun BotChip(
    label: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    val chipShape = RoundedCornerShape(18.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(chipShape)
            .background(if (isSelected) ConduitColors.Accent.copy(alpha = 0.22f) else ConduitColors.CardFill, chipShape)
            .border(
                0.5.dp,
                if (isSelected) ConduitColors.Accent.copy(alpha = 0.45f) else ConduitColors.CardStroke,
                chipShape,
            )
            .clickable(role = Role.Tab, enabled = enabled) {
                if (!isSelected) {
                    Haptics.tap(view)
                    onClick()
                }
            }
            .semantics { this.selected = isSelected }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The heading naming the bot whose voice the list below sets. */
private fun speakingVoiceTargetTitle(profile: String): String =
    if (profile.isBlank() || profile.equals("default", ignoreCase = true)) {
        tr("The default profile's speaking voice")
    } else {
        trf("%s's speaking voice", profileDisplayName(profile))
    }

/**
 * The Hermes (server) speaking voice, per bot, inside Read Aloud under
 * Speaks with: Edge TTS voices in each bot's own Hermes config
 * (`tts.edge.voice`, read and written under that bot's profile). The
 * chips pick which bot is being set without switching chats; the line
 * under them names that bot. When Speaks with is "This phone" the
 * picker stays visible but dimmed and disabled — no layout jump. Rows
 * mirror `VoiceModeSelectorCard`; a pick is shown only once the re-read
 * after the write confirms it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeakingVoicePicker(
    state: SpeakingVoiceModel.State,
    hermesVoice: Boolean,
    onSelectProfile: (String) -> Unit,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val slice = state.profileState
    val config = slice.config
    val selectedProfile = state.selectedProfile
    val view = LocalView.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (hermesVoice) 1f else 0.45f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = tr("Hermes voice"),
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
            Footnote(tr("The voice your Hermes server uses to speak replies and read them aloud. When replies are spoken on this phone instead, Android's own voice is used and this has no effect."))
            if (!hermesVoice) {
                Footnote(tr("This applies when Hermes speaks replies. Choose Hermes above to change this voice."))
            }
            if (state.profiles.size > 1) {
                BotChipFlowRow(
                    bots = state.profiles,
                    selected = selectedProfile,
                    enabled = hermesVoice,
                    includeAllBots = false,
                    onSelect = { profile -> if (profile != null) onSelectProfile(profile) },
                )
            }
            Text(
                text = speakingVoiceTargetTitle(selectedProfile),
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
            when {
                slice.loading && config == null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = ConduitColors.Accent,
                    )
                    Text(
                        text = tr("Checking with Hermes…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextPrimary,
                    )
                }
                slice.loadFailed && config == null -> {
                    SettingsNoticeBanner(
                        message = tr("Couldn't load the speaking voice from Hermes. Check the connection and try again."),
                    )
                    ConduitAccentButton(
                        label = tr("Check"),
                        icon = Icons.Rounded.Refresh,
                        style = AccentButtonStyle.TONAL,
                        enabled = hermesVoice,
                        onClick = onRetry,
                    )
                }
                else -> {
                    if (slice.loadFailed) {
                        SettingsNoticeBanner(
                            message = tr("Couldn't load the speaking voice from Hermes. Check the connection and try again."),
                        )
                    }
                    if (slice.saveFailed) {
                        SettingsNoticeBanner(
                            message = tr("Couldn't save the speaking voice. The previous voice is still in use."),
                            isError = true,
                        )
                    }
                    if (slice.previewFailed) {
                        SettingsNoticeBanner(
                            message = tr("Voice saved, but the preview couldn't play."),
                        )
                    }
                    if (config != null && !config.isEdgeProvider) {
                        val provider = config.provider.orEmpty()
                        val voice = config.providerVoice
                        SettingsNoticeBanner(
                            message = if (voice != null) {
                                trf("This profile uses %s (%s) to speak, not Edge. Edge voices can't be picked until the speech provider is changed on Hermes.", provider, voice)
                            } else {
                                trf("This profile uses the %s speech provider, not Edge. Edge voices can't be picked until the speech provider is changed on Hermes.", provider)
                            },
                        )
                    }
                    if (config?.isEdgeProvider == true && config.edgeVoice == null) {
                        Footnote(tr("This bot hasn't saved a speaking voice, so Hermes' default voice is in force. Picking one saves it for this bot."))
                    }
                    config?.takeIf { it.isEdgeProvider }?.edgeVoice
                        ?.takeIf { EdgeSpeakingVoices.byId(it) == null }
                        ?.let { unknown ->
                            Footnote(trf("Hermes is using a voice that isn't in this list: %s.", unknown))
                        }
                    if (slice.savingVoiceId != null) {
                        Footnote(tr("Saving…"))
                    }
                }
            }
        }
        if (!(slice.loading && config == null) && !(slice.loadFailed && config == null)) {
            EdgeSpeakingVoices.catalog.forEachIndexed { index, voice ->
                val selected = slice.selectedVoiceId == voice.id
                val saving = slice.savingVoiceId == voice.id
                val previewing = slice.previewingVoiceId == voice.id
                // The saved row stays tappable: tapping it replays its sample.
                val enabled = hermesVoice && slice.canPick
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.RadioButton, enabled = enabled) {
                            Haptics.tap(view)
                            onPick(voice.id)
                        }
                        .background(if (selected) ConduitColors.Accent.copy(alpha = 0.08f) else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { this.selected = selected },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) ConduitColors.Accent.copy(alpha = 0.18f) else ConduitColors.CardFill,
                            )
                            .then(
                                if (selected) {
                                    Modifier.border(0.75.dp, ConduitColors.Accent.copy(alpha = 0.45f), CircleShape)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = if (selected) ConduitColors.Accent else ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = voice.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = ConduitColors.TextPrimary,
                        )
                        Text(
                            text = "${tr(voice.descriptor)} · ${voice.id}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    when {
                        saving || previewing -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ConduitColors.Accent,
                        )
                        selected -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = tr("Hear a sample"),
                                tint = ConduitColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = tr("Selected"),
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                if (index < EdgeSpeakingVoices.catalog.lastIndex) {
                    ConduitHairlineDivider(insetStart = 16.dp, insetEnd = 0.dp)
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            if (selectedProfile.isBlank() || selectedProfile.equals("default", ignoreCase = true)) {
                Footnote(tr("This sets the Hermes speaking voice for the default profile. Other bots keep their own."))
            } else {
                Footnote(trf("This sets the Hermes speaking voice for profile %s. Other bots keep their own.", profileDisplayName(selectedProfile)))
            }
        }
    }
}

/**
 * "Listens with": the Hermes speech recognizer (`stt.provider`) per bot, or
 * for every bot at once ("All bots"). When neither dictation nor voice
 * messages use Hermes the picker stays visible but dimmed and disabled.
 */
@Composable
private fun SpeechToTextPicker(
    state: SpeechToTextModel.State,
    enabled: Boolean,
    onSelectProfile: (String?) -> Unit,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val view = LocalView.current
    val botNames = { bots: List<String> -> bots.joinToString(", ") { profileDisplayName(it) } }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = tr("Listens with"),
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
            Footnote(tr("The speech to text your Hermes uses when Engine or Voice message is set to Hermes."))
            if (!enabled) {
                Footnote(tr("Choose Hermes above to change this."))
            }
            if (state.profiles.size > 1) {
                BotChipFlowRow(
                    bots = state.profiles,
                    selected = state.selectedProfile,
                    enabled = enabled,
                    includeAllBots = true,
                    onSelect = onSelectProfile,
                )
            }
            when {
                state.loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = ConduitColors.Accent,
                    )
                    Text(
                        text = tr("Checking with Hermes…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextPrimary,
                    )
                }
                state.byProfile.isEmpty() -> {
                    SettingsNoticeBanner(
                        message = tr("Couldn't load the speech to text from Hermes. Check the connection and try again."),
                    )
                    ConduitAccentButton(
                        label = tr("Check"),
                        icon = Icons.Rounded.Refresh,
                        style = AccentButtonStyle.TONAL,
                        enabled = enabled,
                        onClick = onRetry,
                    )
                }
                else -> {
                    if (state.loadFailed.isNotEmpty()) {
                        SettingsNoticeBanner(
                            message = trf(
                                "Couldn't load the speech to text for %s. Check the connection and try again.",
                                botNames(state.profiles.filter { it in state.loadFailed }),
                            ),
                        )
                        ConduitAccentButton(
                            label = tr("Check"),
                            icon = Icons.Rounded.Refresh,
                            style = AccentButtonStyle.TONAL,
                            enabled = enabled && state.savingProvider == null,
                            onClick = onRetry,
                        )
                    }
                    if (state.saveFailed.isNotEmpty()) {
                        SettingsNoticeBanner(
                            message = trf(
                                "Couldn't save the speech to text for %s. The previous choice is still in use.",
                                botNames(state.saveFailed),
                            ),
                            isError = true,
                        )
                    }
                    if (state.unavailable.isNotEmpty()) {
                        SettingsNoticeBanner(
                            message = trf(
                                "Not set up on Hermes for %s, so nothing changed there.",
                                botNames(state.unavailable),
                            ),
                        )
                    }
                    if (state.selectedProfile == null && state.mixed) {
                        Footnote(tr("Your bots use different ones. Picking one sets it for all of them."))
                    }
                    val selectedConfig = state.selectedProfile?.let { state.byProfile[it] }
                    if (selectedConfig != null && selectedConfig.provider == null) {
                        Footnote(tr("Hermes picks one itself for this bot until you choose."))
                    }
                    if (state.selectedProfile == null && state.allLoaded && !state.mixed && state.selectedProvider == null) {
                        Footnote(tr("Hermes picks one itself until you choose."))
                    }
                    if (state.savingProvider != null) {
                        Footnote(tr("Saving…"))
                    }
                }
            }
        }
        if (!state.loading && state.byProfile.isNotEmpty()) {
            val options = state.options
            val selected = state.selectedProvider
            val saving = state.savingProvider
            val rowsEnabled = enabled && saving == null
            options.forEachIndexed { index, provider ->
                val isSelected = selected == provider
                val isSaving = saving == provider
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.RadioButton, enabled = rowsEnabled) {
                            if (!isSelected) {
                                Haptics.tap(view)
                                onPick(provider)
                            }
                        }
                        .background(if (isSelected) ConduitColors.Accent.copy(alpha = 0.08f) else Color.Transparent)
                        .padding(vertical = 12.dp)
                        .semantics { this.selected = isSelected },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) ConduitColors.Accent.copy(alpha = 0.18f) else ConduitColors.CardFill,
                            )
                            .then(
                                if (isSelected) {
                                    Modifier.border(0.75.dp, ConduitColors.Accent.copy(alpha = 0.45f), CircleShape)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = tr(speechToTextName(provider)),
                        style = MaterialTheme.typography.titleSmall,
                        color = ConduitColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        isSaving -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ConduitColors.Accent,
                        )
                        isSelected -> Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = tr("Selected"),
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (index < options.lastIndex) {
                    ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                }
            }
        }
    }
}

@Composable
private fun SaveCallsRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsToggleRow(
        title = tr("Save calls to Sessions"),
        subtitle = tr("When a live call ends, its transcript is saved to your Hermes server's history: with the chat it was started in, or as a chat of its own that you can read or resume. When a chat called you, the save also hands that chat what you said after its last request. Needs an up-to-date Hermes notifier plugin. Shared by every live voice mode."),
        icon = Icons.Rounded.CloudUpload,
        iconTint = ConduitColors.Voice,
        checked = checked,
        onCheckedChange = onChange,
    )
}

/**
 * The calls the host hasn't taken yet, and why (iOS `VoiceCallSaveStatusSection`); nothing when all are saved.
 * With [saveCalls] off they stay on the phone until the user saves them here, which iOS doesn't do.
 */
@Composable
internal fun UnsavedCallsSection(saves: VoiceSavesState, saveCalls: Boolean, onSaveNow: () -> Unit) {
    if (saves.pending == 0) return
    ConduitSectionHeader(title = tr("Unsaved voice calls"), horizontalPadding = 0.dp)
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = trf("Voice calls waiting to save: %s", saves.pending),
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
            Footnote(
                if (!saveCalls) {
                    tr("Saving calls is off, so these calls stay on this device unless you tap Save Now. A call that hasn't been saved after 7 days is deleted.")
                } else if (saves.blocked) {
                    tr("Your Hermes server can't save voice calls yet. Install or update the Hermes notifier plugin on your Hermes server, then tap Save Now.")
                } else {
                    tr("These calls are kept on this device and Conduit retries them automatically. It keeps up to 20 calls, and a call that still hasn't saved after 7 days is dropped.")
                },
            )
            ConduitAccentButton(
                label = if (saves.saving) tr("Saving…") else tr("Save Now"),
                onClick = onSaveNow,
                modifier = Modifier.fillMaxWidth(),
                style = AccentButtonStyle.TONAL,
                enabled = !saves.saving,
            )
            saves.result?.let { Footnote(it) }
        }
    }
}

/** Wake phrase section: listening while Conduit is open, for phrases of two words or more. */
@Composable
private fun WakePhraseSection(app: ConduitApp) {
    val context = LocalContext.current
    val prefs = app.voicePrefs
    val profile = remember { app.connection.savedCredentials()?.profile ?: "default" }
    var phrases by remember { mutableStateOf(prefs.wakePhrases(profile)) }
    var fresh by remember { mutableStateOf(prefs.wakeStartsFresh) }
    var denied by remember { mutableStateOf(false) }

    fun save(updated: List<String>) {
        prefs.setWakePhrases(profile, updated)
        phrases = prefs.wakePhrases(profile)
        app.wake.refresh()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) save(listOf(WakePhraseMatcher.suggested(ChatViewModel.AGENT_NAME)))
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSectionHeader(title = tr("Wake phrase"), horizontalPadding = 0.dp)
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = tr("Listen for a wake phrase"),
                    subtitle = tr("Say the phrase while Conduit is open to start voice on this profile. Listening runs on this phone, stops during calls and in the background, and the microphone indicator stays on while it listens."),
                    icon = Icons.Rounded.AutoAwesome,
                    iconTint = ConduitColors.Voice,
                    checked = phrases.isNotEmpty(),
                    onCheckedChange = { enabled ->
                        if (!enabled) {
                            denied = false
                            save(emptyList())
                        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            save(listOf(WakePhraseMatcher.suggested(ChatViewModel.AGENT_NAME)))
                        } else {
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                )
                if (denied) {
                    Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        SettingsNoticeBanner(
                            message = tr("Allow Microphone and Speech Recognition for Conduit in Settings to use a wake phrase."),
                        )
                    }
                }
                if (phrases.isNotEmpty()) {
                    ConduitHairlineDivider(insetStart = 14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        WordListEditor(
                            title = tr("Wake phrases"),
                            purpose = tr("Use at least two words, such as \"%s\". Add a second spelling if Conduit mishears a name.").replace(
                                "%s",
                                WakePhraseMatcher.suggested(ChatViewModel.AGENT_NAME),
                            ),
                            placeholder = tr("Add a word or name"),
                            items = phrases,
                            maximumCount = 20,
                            maximumLength = 60,
                            canonical = { it.trim() },
                            onChange = ::save,
                        )
                        if (phrases.any { !WakePhraseMatcher.isUsable(it) }) {
                            SettingsNoticeBanner(
                                message = tr("Phrases with a single word are ignored."),
                            )
                        }
                    }
                    ConduitHairlineDivider(insetStart = 14.dp)
                    SettingsToggleRow(
                        title = tr("Start a new conversation"),
                        subtitle = tr("Off: the phrase continues the chat you were in last, as the chat's voice button does, and the call starts knowing what was said there. On: each phrase starts a new conversation."),
                        icon = Icons.Rounded.Tune,
                        iconTint = ConduitColors.Accent,
                        checked = fresh,
                        onCheckedChange = {
                            fresh = it
                            prefs.wakeStartsFresh = it
                        },
                    )
                }
            }
        }
    }
}

/** Dictation & voice messages card: engine segmented bars, speech-to-text picker, and custom word list. */
@Composable
private fun DictationSection(app: ConduitApp, speechToTextModel: SpeechToTextModel) {
    val context = LocalContext.current
    val prefs = app.voicePrefs
    var engine by remember { mutableStateOf(prefs.dictationEngine) }
    var voiceMessageChoice by remember { mutableStateOf(prefs.voiceMessageEngineChoice) }
    var words by remember { mutableStateOf(DictationCustomWords.load(context)) }
    val speechToTextState by speechToTextModel.state.collectAsStateWithLifecycle()
    val voiceMessageEngine = DictationEngine.forVoiceMessage(voiceMessageChoice?.key, engine)
    val hermesListens = engine == DictationEngine.Hermes || voiceMessageEngine == DictationEngine.Hermes

    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSectionHeader(title = tr("Dictation & voice messages"), horizontalPadding = 0.dp)
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceIconLabel(
                        icon = Icons.Rounded.Mic,
                        title = tr("Engine"),
                        subtitle = tr(engine.summary),
                        tint = ConduitColors.Accent,
                    )
                    SettingsSegmentedBar(
                        options = DictationEngine.entries,
                        selectedOption = engine,
                        labelOf = { tr(it.title) },
                        onSelect = { picked ->
                            engine = picked
                            prefs.dictationEngine = picked
                        },
                    )
                }
                ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                SpeechToTextPicker(
                    state = speechToTextState,
                    enabled = hermesListens,
                    onSelectProfile = speechToTextModel::select,
                    onPick = speechToTextModel::pick,
                    onRetry = speechToTextModel::retry,
                )
                ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceIconLabel(
                        icon = Icons.Rounded.GraphicEq,
                        title = tr("Voice message"),
                        subtitle = tr("The words sent with a voice message, which are what Hermes reads. Choose another engine here to keep dictation on this phone while voice messages use Hermes, or the other way round."),
                        tint = ConduitColors.Voice,
                    )
                    val vmOptions: List<DictationEngine?> = listOf(null) + DictationEngine.entries
                    SettingsSegmentedBar(
                        options = vmOptions,
                        selectedOption = voiceMessageChoice,
                        labelOf = { option -> option?.let { tr(it.title) } ?: tr("Same") },
                        descriptionOf = { option -> option?.let { tr(it.title) } ?: tr("Same as dictation") },
                        onSelect = { picked ->
                            voiceMessageChoice = picked
                            prefs.voiceMessageEngineChoice = picked
                            engine = prefs.dictationEngine
                        },
                    )
                }
                ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                WordListEditor(
                    title = tr("Custom words"),
                    purpose = if (engine == DictationEngine.Hermes) {
                        tr("Names and terms dictation should expect, written the way you want them. Hermes uses the words in its own speech to text settings (stt.prompt), not this list.")
                    } else {
                        tr("Names and terms dictation should expect, written the way you want them: your company, people, products.")
                    },
                    placeholder = tr("Add a word or name"),
                    items = words,
                    maximumCount = DictationCustomWords.MAXIMUM_COUNT,
                    maximumLength = DictationCustomWords.MAXIMUM_LENGTH,
                    canonical = { DictationCustomWords.canonicalized(it) },
                    onChange = {
                        DictationCustomWords.save(context, it)
                        words = DictationCustomWords.load(context)
                    },
                )
            }
        }
    }
}

/** Classic's "Pause before sending" (Android only). Push to talk has no pause to time. */
@Composable
internal fun TurnPauseSetting(selected: TurnPause, pushToTalk: Boolean, onSelect: (TurnPause) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = tr("Pause before sending"),
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
        SettingsSegmentedBar(
            options = TurnPause.entries,
            selectedOption = selected,
            labelOf = { tr(it.title) },
            enabled = !pushToTalk,
            onSelect = onSelect,
        )
        Footnote(
            if (pushToTalk) {
                tr("Not used while push to talk is on: each turn starts when you hold the button.")
            } else {
                tr("How long you can stop to think in a hands-free turn, calls from Hermes included, before it is sent. Longer waits about 3.5 seconds and Longest about 5, so replies start later too.")
            },
        )
    }
}

/** Shared editable phrase/word list for wake phrases and custom dictation vocabulary. */
@Composable
private fun WordListEditor(
    title: String,
    purpose: String,
    placeholder: String,
    items: List<String>,
    maximumCount: Int,
    maximumLength: Int,
    canonical: (String) -> String,
    onChange: (List<String>) -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }

    fun add() {
        val item = canonical(draft)
        if (item.isEmpty()) return
        val current = editing
        if (current != null) {
            val index = items.indexOf(current)
            if (index >= 0) onChange(items.toMutableList().also { it[index] = item })
        } else {
            if (items.size >= maximumCount) return
            onChange(items + item)
        }
        draft = ""
        editing = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
        Footnote(purpose)
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ConduitColors.CardFill)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConduitColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { draft = item; editing = item }) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = tr("Edit"),
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = {
                        if (editing == item) {
                            editing = null
                            draft = ""
                        }
                        onChange(items.filter { it != item })
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = tr("Delete"),
                        tint = ConduitColors.Destructive,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(maximumLength) },
                placeholder = { Text(placeholder) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            ConduitAccentButton(
                label = if (editing == null) tr("Add") else tr("Save"),
                icon = if (editing == null) Icons.Rounded.Add else Icons.Rounded.Save,
                style = AccentButtonStyle.TONAL,
                enabled = canonical(draft).isNotEmpty() && (editing != null || items.size < maximumCount),
                onClick = ::add,
            )
        }
    }
}

/** The address field's example: an address on the user's own network, never translated. */
private const val SPEECH_SERVER_URL_PLACEHOLDER = "ws://192.168.1.20:8765/v1/realtime"

/**
 * Settings > Voice > Local Live's "Your speech server": host-synced `voice.speech_server`
 * config, test connection, key rotation, and agent setup copy.
 */
@Composable
private fun SpeechServerSection(app: ConduitApp) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var status by remember { mutableStateOf<SpeechServerStatus?>(null) }
    var localLive by remember { mutableStateOf<LocalLiveStatus?>(null) }
    var answered by remember { mutableStateOf(false) }
    var urlDraft by rememberSaveable { mutableStateOf("") }
    var urlTouched by rememberSaveable { mutableStateOf(false) }
    // Intentionally excluded from saved instance state because it holds an API key.
    var keyDraft by remember { mutableStateOf("") }
    var driveTurnsDraft by remember { mutableStateOf<Boolean?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<SpeechServerTestResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var rotating by remember { mutableStateOf(false) }
    var rotateError by remember { mutableStateOf<String?>(null) }

    suspend fun readStatus() {
        val loaded = try {
            app.speechServerApi.status()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = dashboardErrorMessage(e)
            null
        }
        if (loaded != null) {
            status = loaded
            answered = true
            if (!urlTouched) urlDraft = loaded.url.orEmpty()
        }
        localLive = try {
            app.localLiveClient.status()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LocalLiveStatus.unavailable(dashboardErrorMessage(e))
        }
    }

    fun runTest() {
        scope.launch {
            testing = true
            testResult = app.speechServerApi.test()
            testing = false
        }
    }

    fun save() {
        scope.launch {
            errorMessage = null
            testResult = null
            val url = urlDraft.trim()
            if (url != (status?.url ?: "")) {
                if (!app.speechServerApi.saveUrl(url)) {
                    errorMessage = tr("Could not load voice settings to save this change.")
                    readStatus()
                    return@launch
                }
            }
            val key = keyDraft.trim()
            if (key.isNotEmpty()) {
                if (!app.speechServerApi.saveKey(key)) {
                    errorMessage = tr("Could not load voice settings to save this change.")
                    readStatus()
                    return@launch
                }
                keyDraft = ""
            }
            urlTouched = false
            readStatus()
            if (status?.available == true) runTest()
        }
    }

    fun removeKey() {
        scope.launch {
            errorMessage = null
            testResult = null
            if (!app.speechServerApi.saveKey("")) {
                errorMessage = tr("Could not load voice settings to save this change.")
            }
            readStatus()
        }
    }

    fun rotate() {
        scope.launch {
            rotating = true
            rotateError = null
            try {
                app.localLiveClient.rotateKey()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rotateError = dashboardErrorMessage(e)
            }
            rotating = false
            readStatus()
        }
    }

    LaunchedEffect(Unit) { readStatus() }

    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSectionHeader(title = tr("Speech server & Local Live"), horizontalPadding = 0.dp)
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        VoiceIconLabel(
                            icon = Icons.Rounded.Dns,
                            title = tr("Your speech server"),
                            subtitle = when {
                                localLive == null -> tr("Checking with Hermes…")
                                localLive!!.available -> tr("Ready on this Hermes server.")
                                else -> localLive!!.reason ?: tr("Local Live is not available on this Hermes server.")
                            },
                            tint = ConduitColors.Accent,
                        )
                    }
                    SettingsStatusPill(
                        label = when {
                            localLive == null -> tr("Checking")
                            localLive!!.available -> tr("Ready")
                            else -> tr("Unavailable")
                        },
                        color = when {
                            localLive == null -> ConduitColors.TextSecondary
                            localLive!!.available -> ConduitColors.Success
                            else -> ConduitColors.Attention
                        },
                    )
                }

                Footnote(tr("A hands-free call through a speech server you run, such as Hugging Face speech-to-speech. Everything you say goes to Hermes as a turn in the call's chat, and Hermes' reply is spoken as it is written."))

                Text(
                    text = tr("1. Your speech server"),
                    style = MaterialTheme.typography.titleSmall,
                    color = ConduitColors.TextPrimary,
                )
                Footnote(tr("Your voice is recognized by a server you run, such as Hugging Face speech-to-speech or the one Hermes Live Voice starts. Hermes connects to it for Conduit, so it can run on another machine on your network."))

                val current = status
                if (current != null && current.pluginMissing) {
                    SettingsNoticeBanner(
                        message = current.reason
                            ?: tr("Update the Conduit plugin on your Hermes host to use your own speech server."),
                    )
                } else {
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it; urlTouched = true },
                        label = { Text(tr("Server address")) },
                        placeholder = { Text(SPEECH_SERVER_URL_PLACEHOLDER) },
                        singleLine = true,
                        enabled = answered,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Footnote(tr("Plain ws:// works for home network and Tailscale addresses. A server on the internet needs wss://."))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = tr("Key"),
                            style = MaterialTheme.typography.labelLarge,
                            color = ConduitColors.TextSecondary,
                        )
                        SettingsStatusPill(
                            label = if (current?.hasKey == true) tr("Set") else tr("None"),
                            color = if (current?.hasKey == true) ConduitColors.Success else ConduitColors.TextSecondary,
                        )
                    }
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text(tr("Key")) },
                        placeholder = { Text(tr("Optional, for a server behind a login")) },
                        singleLine = true,
                        enabled = answered,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (current != null && current.driveTurns != null && current.configured) {
                        SettingsToggleRow(
                            title = tr("Hermes answers"),
                            subtitle = tr("For a server with a model of its own, such as a hosted realtime model: it then only listens and reads Hermes' replies aloud. Leave it off for a server you point at Conduit, such as speech-to-speech."),
                            icon = Icons.Rounded.SmartToy,
                            iconTint = ConduitColors.Accent,
                            checked = driveTurnsDraft ?: (current.driveTurns == true),
                            enabled = answered,
                            onCheckedChange = { on ->
                                driveTurnsDraft = on
                                scope.launch {
                                    val saved = app.speechServerApi.saveDrivesTurns(on)
                                    if (!saved) errorMessage = tr("Could not load voice settings to save this change.")
                                    driveTurnsDraft = null
                                    readStatus()
                                }
                            },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ConduitAccentButton(
                            label = tr("Save"),
                            icon = Icons.Rounded.Save,
                            style = AccentButtonStyle.TONAL,
                            enabled = answered && (urlDraft.trim() != (current?.url ?: "") || keyDraft.trim().isNotEmpty()),
                            onClick = ::save,
                            modifier = Modifier.weight(1f),
                        )
                        ConduitAccentButton(
                            label = if (testing) tr("Testing…") else tr("Test connection"),
                            icon = Icons.Rounded.Refresh,
                            style = AccentButtonStyle.PRIMARY,
                            enabled = current?.configured == true && !testing,
                            onClick = ::runTest,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (current?.hasKey == true) {
                        ConduitAccentButton(
                            label = tr("Remove key"),
                            icon = Icons.Rounded.DeleteOutline,
                            style = AccentButtonStyle.DESTRUCTIVE,
                            onClick = ::removeKey,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    errorMessage?.let {
                        SettingsNoticeBanner(message = it, isError = true)
                    }
                    val result = testResult
                    if (result != null) {
                        SettingsNoticeBanner(
                            message = result.message,
                            isPositive = result.connected,
                            isError = !result.connected,
                        )
                        if (result.connected && result.answersAlone == true && current?.driveTurns == false) {
                            SettingsNoticeBanner(
                                message = tr("This server has a model of its own. Turn on Hermes answers to have Hermes answer your calls on it."),
                            )
                        }
                    } else if (current != null && current.configured && !current.available) {
                        current.reason?.let { reason ->
                            SettingsNoticeBanner(message = reason)
                        }
                    }
                }

                ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)

                Text(
                    text = tr("2. Point the server at Hermes"),
                    style = MaterialTheme.typography.titleSmall,
                    color = ConduitColors.TextPrimary,
                )
                SpeechServerVoicePart(
                    status = localLive,
                    rotating = rotating,
                    rotateError = rotateError,
                    onRotate = ::rotate,
                    copy = { text ->
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Conduit", text))
                    },
                )
            }
        }
    }
}

@Composable
private fun SpeechServerVoicePart(
    status: LocalLiveStatus?,
    rotating: Boolean,
    rotateError: String?,
    onRotate: () -> Unit,
    copy: (String) -> Unit,
) {
    if (status == null) {
        Footnote(tr("Checking with Hermes…"))
        return
    }
    when {
        status.ownModel == true && status.available -> Footnote(
            tr("This server's own model answers Live calls, and the Conduit plugin runs every other call's turns on it, so there's nothing to set up on it."),
        )
        status.drivesTurns && status.available -> Footnote(
            tr("Hermes answers on this server, so there's nothing to set up on it. The Conduit plugin runs each turn and has the server read the reply aloud."),
        )
        status.modelAddress != null && status.apiKey != null -> {
            val address = status.modelAddress
            val apiKey = status.apiKey
            Footnote(
                trf(
                    "On the speech server, set its language model to this address and key, with the model name %s. It then reads Hermes' replies aloud instead of writing its own.",
                    status.modelName,
                ),
            )
            SpeechServerCopyRow(tr("Model address"), address, copy)
            SpeechServerCopyRow(tr("Key"), apiKey, copy)
            status.serverFlags?.let { flags -> SpeechServerCopyRow(tr("Flags for speech-to-speech"), flags, copy) }
            Footnote(tr("Run it with two pipelines so it can listen and speak at once."))
            if (status.answersAlone) {
                SettingsNoticeBanner(
                    message = tr("Your speech server answered a call by itself, so Hermes never got a turn. Turn on Hermes answers under Your speech server."),
                )
            } else {
                SpeechServerLastAskedRow(status.lastRequestAtMs)
            }
            ConduitAccentButton(
                label = if (rotating) tr("Making a new key…") else tr("Make a new key"),
                icon = Icons.Rounded.Key,
                style = AccentButtonStyle.TONAL,
                enabled = !rotating,
                onClick = onRotate,
                modifier = Modifier.fillMaxWidth(),
            )
            rotateError?.let {
                SettingsNoticeBanner(message = it, isError = true)
            }
            status.agentSetupText?.let { setup ->
                ConduitAccentButton(
                    label = tr("Copy setup for your agent"),
                    icon = Icons.Rounded.ContentCopy,
                    style = AccentButtonStyle.TONAL,
                    onClick = { copy(setup) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Footnote(tr("One block with the address, key and flags, written for whoever sets up the server, such as your Hermes agent."))
            }
        }
    }
    if (!status.available || (status.modelAddress == null && !status.drivesTurns)) {
        SettingsNoticeBanner(
            message = status.reason ?: tr("Your Hermes host didn't send a key."),
        )
    }
}

@Composable
private fun SpeechServerCopyRow(title: String, value: String, copy: (String) -> Unit) {
    var copied by remember(value) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ConduitColors.CardFill)
            .border(0.5.dp, ConduitColors.CardStroke, RoundedCornerShape(12.dp))
            .clickable {
                copy(value)
                copied = true
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = ConduitColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(8.dp))
            Icon(
                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = if (copied) tr("Copied") else tr("Copy"),
                tint = if (copied) ConduitColors.Success else ConduitColors.Accent,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = ConduitColors.TextSecondary,
        )
    }
}

@Composable
private fun SpeechServerLastAskedRow(lastRequestAtMs: Long?) {
    if (lastRequestAtMs != null) {
        val time = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(lastRequestAtMs))
        Footnote(trf("Your speech server last asked for words at %s. It's pointed here.", time))
    } else {
        Footnote(tr("Your speech server hasn't asked for words yet. Set the address and key on it, then restart it."))
    }
}
