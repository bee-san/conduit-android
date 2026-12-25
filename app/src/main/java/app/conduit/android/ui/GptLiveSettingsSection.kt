package app.conduit.android.ui

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.conduit.android.data.formattingLocale
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.voice.VoicePrefs
import app.conduit.android.voice.live.GptLiveAvailability
import app.conduit.android.voice.live.GptLiveBilling
import app.conduit.android.voice.live.GptLiveClient
import app.conduit.android.voice.live.GptLiveProvider
import app.conduit.android.voice.live.LiveAnswerLength
import app.conduit.android.voice.live.badge
import kotlinx.coroutines.CancellationException

/**
 * Settings > Voice > GPT-Live (iOS `GPTLiveSettingsSection`): whether the host can start a call, who pays for it, and
 * the voice. The API key is billed per minute, so choosing it asks first, and nothing else ever turns it on.
 */
@Composable
internal fun GptLiveSettingsSection(
    client: GptLiveClient,
    prefs: VoicePrefs,
    /** The user lets OpenAI hear their calls. */
    granted: Boolean,
    answerLength: LiveAnswerLength,
    onAnswerLength: (LiveAnswerLength) -> Unit,
) {
    var billing by remember { mutableStateOf(prefs.gptLiveBilling) }
    var voice by remember { mutableStateOf(prefs.gptLiveVoice) }
    var apiVoice by remember { mutableStateOf(prefs.gptLiveApiVoice) }
    var maxMinutes by remember { mutableIntStateOf(prefs.gptLiveApiMaxMinutes) }
    var hermesCalls by remember { mutableStateOf(prefs.gptLiveApiHermesCalls) }
    var personality by remember { mutableStateOf(prefs.gptLivePersonality) }
    var confirmingApi by remember { mutableStateOf(false) }
    fun pickBilling(picked: GptLiveBilling) {
        billing = picked
        prefs.gptLiveBilling = picked
    }

    var status by remember { mutableStateOf<GptLiveAvailability?>(null) }
    var checks by remember { mutableIntStateOf(0) }
    LaunchedEffect(client, billing, checks) {
        status = null
        status = try {
            client.availability(billing)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GptLiveAvailability.Unavailable(dashboardErrorMessage(e))
        }
    }

    ConduitSectionHeader(title = tr("GPT-Live"), horizontalPadding = 0.dp)
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val chosenVoice = if (billing == GptLiveBilling.Api) apiVoice else voice
            LiveStatusRow(
                text = when (val checked = status) {
                    null -> tr("Checking with Hermes…")
                    is GptLiveAvailability.Available ->
                        if (checked.voice == null || chosenVoice != null) trf("Available (%s)", checked.model)
                        else trf("Available (%s, voice %s)", checked.model, checked.voice)
                    else -> checked.userFacingReason.orEmpty()
                },
                isAvailable = status?.let { it is GptLiveAvailability.Available },
                onCheck = { checks += 1 },
            )
            ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
            LiveVoiceConsentRow(GptLiveProvider, granted) { prefs.setLiveConsent(GptLiveProvider, granted = false) }
            ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)

            SettingsPickerRow(tr("Billing"), billing.badge, GptLiveBilling.entries.map { it.badge }) { index ->
                val picked = GptLiveBilling.entries[index]
                if (picked == GptLiveBilling.Api && billing != picked) confirmingApi = true else pickBilling(picked)
            }
            if (billing == GptLiveBilling.Subscription) {
                Footnote(tr("Bills the ChatGPT subscription your Hermes server is signed in to. A call never moves to the API key on its own."))
                VoicePickerRow(voice, GptLiveClient.voices.map { (name, style) -> name to "${GptLiveClient.voiceName(name)} · $style" }) {
                    voice = it
                    prefs.gptLiveVoice = it
                }
                Footnote(tr("Haetsal and Hanul are ChatGPT's Korean voices. Like the others, they speak the call's language. If your ChatGPT plan doesn't offer a voice, the call won't start."))
            } else {
                Footnote(tr("Bills your Hermes server's OpenAI API key per minute of call time, separately from any ChatGPT plan. The call screen shows which one a call is on."))
                VoicePickerRow(apiVoice, GptLiveClient.apiVoices.map { it to GptLiveClient.voiceName(it) }) {
                    apiVoice = it
                    prefs.gptLiveApiVoice = it
                }
                SettingsPickerRow(tr("Time limit per call"), limitLabel(maxMinutes), LIMIT_CHOICES.map(::limitLabel)) { index ->
                    maxMinutes = LIMIT_CHOICES[index]
                    prefs.gptLiveApiMaxMinutes = maxMinutes
                }
                Footnote(tr("An API-key call says goodbye and ends when it reaches this limit."))
                SettingsToggleRow(
                    title = tr("Calls from Hermes on the API key"),
                    subtitle = tr("When Hermes calls you, the call uses the ChatGPT subscription unless this is on."),
                    checked = hermesCalls,
                    onCheckedChange = {
                        hermesCalls = it
                        prefs.gptLiveApiHermesCalls = it
                    },
                )
            }
            ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)

            SettingsToggleRow(
                title = tr("Use Hermes personality"),
                subtitle = tr("GPT-Live talks with the personality in this profile's SOUL.md. SOUL.md is sent to OpenAI with the conversation. Applies to the next conversation."),
                checked = personality,
                onCheckedChange = {
                    personality = it
                    prefs.gptLivePersonality = it
                },
            )
            AnswerLengthPicker(answerLength, onAnswerLength)
        }
    }

    if (confirmingApi) {
        AlertDialog(
            onDismissRequest = { confirmingApi = false },
            title = { Text(tr("Bill GPT-Live to the API key?")) },
            text = { Text(tr("GPT-Live calls will use your Hermes server's OpenAI API key, which OpenAI bills per minute of call time, separately from any ChatGPT plan. Your Hermes server has to allow it too (voice.gpt_live.conduit_api_billing in the profile's config).")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingApi = false
                    pickBilling(GptLiveBilling.Api)
                }) { Text(tr("Use the API key")) }
            },
            dismissButton = { TextButton(onClick = { confirmingApi = false }) { Text(tr("Cancel")) } },
        )
    }
}

/** [choices] are voice names and their labels; picking the first row (null) leaves the voice to the server. */
@Composable
private fun VoicePickerRow(selected: String?, choices: List<Pair<String, String>>, onPick: (String?) -> Unit) {
    val rows = listOf(null to tr("Server default")) + choices
    SettingsPickerRow(
        title = tr("Voice"),
        value = rows.firstOrNull { it.first == selected }?.second ?: selected.orEmpty(),
        choices = rows.map { it.second },
    ) { index -> onPick(rows[index].first) }
}

/** iOS `GPTLiveAPICallLimit.choices`; 0 is no limit. */
private val LIMIT_CHOICES = listOf(5, 10, 20, 30, 60, 0)

private fun limitLabel(minutes: Int): String {
    if (minutes == 0) return tr("No limit")
    val length = if (minutes % 60 == 0) Measure(minutes / 60, MeasureUnit.HOUR) else Measure(minutes, MeasureUnit.MINUTE)
    return MeasureFormat.getInstance(formattingLocale(), MeasureFormat.FormatWidth.SHORT).format(length)
}
