package app.conduit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.voice.live.LiveVoiceProvider

/**
 * The one-time question before a live provider first hears the user, shown in place of the call
 * (iOS `LiveVoiceConsentPanel`): names the company and what goes to it. iOS leaves out the photos of a call.
 */
@Composable
internal fun LiveVoiceConsentPanel(
    provider: LiveVoiceProvider,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(ConduitIcons.Waveform, contentDescription = null, tint = ConduitColors.Accent, modifier = Modifier.size(44.dp))
        Text(
            text = trf("Send your voice to %s?", provider.company),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = ConduitColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = trf(
                "During a %s call, Conduit sends your microphone audio, the transcript, and the context and tool results Hermes adds to %s. Their terms and privacy policy apply.",
                provider.displayName,
                provider.company,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = ConduitColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (provider.takesPhotos) {
            Text(
                text = callPhotosGoTo(provider),
                style = MaterialTheme.typography.bodyMedium,
                color = ConduitColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            text = tr("Conduit asks once for each provider. You can take it back in Settings > Voice."),
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        ConduitAccentButton(label = tr("Allow"), onClick = onAllow, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        ConduitAccentButton(label = tr("Not Now"), onClick = onNotNow, modifier = Modifier.fillMaxWidth(), style = AccentButtonStyle.TONAL)
    }
}

private fun callPhotosGoTo(provider: LiveVoiceProvider): String = trf("Photos you take during a call go to %s too.", provider.company)

/** In a live provider's Voice settings: who hears the call, and the way to take the OK back (iOS `LiveVoiceConsentRow`). */
@Composable
internal fun LiveVoiceConsentRow(provider: LiveVoiceProvider, granted: Boolean, onTakeBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(
                text = trf("Your voice goes to %s", provider.company),
                style = MaterialTheme.typography.titleSmall,
                color = ConduitColors.TextPrimary,
            )
            if (provider.takesPhotos) {
                Text(
                    text = callPhotosGoTo(provider),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                )
            }
            Text(
                text = if (granted) tr("Allowed") else tr("Asks before the first call"),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
            )
        }
        if (granted) ConduitAccentButton(label = tr("Take back"), onClick = onTakeBack, style = AccentButtonStyle.TONAL)
    }
}
