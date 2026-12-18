package app.conduit.android.ui

import app.conduit.android.data.tr
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.voice.ComposerDictation
import app.conduit.android.voice.ComposerDictationService
import app.conduit.android.voice.DictationCustomWords
import app.conduit.android.voice.DictationDraftSession
import app.conduit.android.voice.DictationEngine
import app.conduit.android.voice.DictationException

private class DraftSessionHolder(var active: DictationDraftSession? = null)

/** What the composer needs from its dictation: the service (for state) and the mic's tap. */
class ComposerDictationController(
    val service: ComposerDictationService,
    val onMicTap: () -> Unit,
)

/**
 * Wires the composer's dictate mic to [ComposerDictationService], as iOS'
 * `ComposerBar.beginDictation` (ComposerBar.swift:2491-2536): the words go
 * after what the draft held when dictation began, replacing only what this
 * dictation wrote; if the draft changed by other means the dictation ends
 * rather than write over it. Asks for the microphone the first time.
 * Not built or run (see the PR).
 */
@Composable
fun rememberComposerDictation(
    text: String,
    onTextChange: (String) -> Unit,
    onError: (String) -> Unit,
): ComposerDictationController {
    val context = LocalContext.current
    val app = context.applicationContext as? app.conduit.android.ConduitApp
    val service = remember { ComposerDictationService(context) { app?.voiceBackend } }
    val sessionHolder = remember(service) { DraftSessionHolder() }
    val latestText = rememberUpdatedState(text)
    val latestChange = rememberUpdatedState(onTextChange)
    val latestError = rememberUpdatedState(onError)

    // Keep the active dictation session synced with every committed composer state so
    // pending dictation writes aren't mistaken for typing, while genuine external edits end dictation.
    SideEffect {
        val session = sessionHolder.active
        if (session != null && service.isDictating && !service.isTranscribing) {
            if (!session.observeDraft(text)) {
                sessionHolder.active = null
                service.cancel()
            }
        }
    }

    fun begin() {
        // Reserved first: it ends a dictation still settling, whose callbacks
        // must not be the new ones.
        val token = service.reserveStart() ?: return
        val session = DictationDraftSession(latestText.value)
        sessionHolder.active = session
        service.onTranscript = { transcript ->
            val previous = session.lastWritten
            val draft = session.nextDraft(latestText.value, transcript)
            // Typed or replaced since dictation last wrote it: end the dictation
            // instead of writing over the change.
            if (draft == null) {
                sessionHolder.active = null
                service.cancel()
            } else if (draft != previous) {
                latestChange.value(draft)
            }
        }
        service.onFinish = {
            if (sessionHolder.active === session) sessionHolder.active = null
        }
        service.onFailure = { message -> latestError.value(message) }
        try {
            service.start(token, DictationCustomWords.load(context), app?.voicePrefs?.dictationEngine ?: DictationEngine.Android)
        } catch (e: DictationException) {
            if (sessionHolder.active === session) sessionHolder.active = null
            latestError.value(e.message ?: tr("Dictation isn't available right now."))
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else latestError.value(MICROPHONE_DENIED)
    }

    val onMicTap = {
        when (
            ComposerDictation.tap(
                isCapturing = service.isCapturing,
                isStarting = service.isStarting,
                canDictate = true,
                isTranscribing = service.isTranscribing,
            )
        ) {
            ComposerDictation.Tap.Start ->
                if (hasMicrophone(context)) begin() else permission.launch(Manifest.permission.RECORD_AUDIO)
            ComposerDictation.Tap.Stop -> service.stop()
            ComposerDictation.Tap.CancelStart -> service.cancel()
            ComposerDictation.Tap.Nothing -> Unit
        }
    }
    val latestMicTap = rememberUpdatedState(onMicTap)

    // The composer going away mid-dictation ends it; the screen stays on while
    // the microphone is open (iOS ScreenAwakeCoordinator, #3900).
    DisposableEffect(service) {
        onDispose {
            sessionHolder.active = null
            service.destroy()
        }
    }
    val view = LocalView.current
    DisposableEffect(service.isCapturing) {
        view.keepScreenOn = service.isCapturing
        onDispose { view.keepScreenOn = false }
    }

    return remember(service) { ComposerDictationController(service) { latestMicTap.value() } }
}

private val MICROPHONE_DENIED: String
    get() = tr("Dictation needs microphone access. You can allow it in Settings.")

private fun hasMicrophone(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * Send's place while a dictation runs (iOS `ComposerDictationStopButton`,
 * #1309): a wide red Stop, so the words land in the draft to be looked over
 * before anything goes. Send comes back once they're in. One width for every
 * face so the row keeps its layout.
 */
@Composable
internal fun DictationStopButton(service: ComposerDictationService) {
    val face = service.slotFace
    val waits = face == ComposerDictation.SlotFace.Transcribing
    val label = when (face) {
        ComposerDictation.SlotFace.Stop -> tr("Stop")
        ComposerDictation.SlotFace.CancelStart -> tr("Cancel")
        ComposerDictation.SlotFace.Finishing -> tr("Done")
        ComposerDictation.SlotFace.Transcribing -> tr("Transcribing")
    }
    val description = when (face) {
        ComposerDictation.SlotFace.Stop -> tr("Stop dictation")
        ComposerDictation.SlotFace.CancelStart -> tr("Cancel dictation")
        ComposerDictation.SlotFace.Finishing -> tr("Done")
        ComposerDictation.SlotFace.Transcribing -> tr("Transcribing")
    }
    val content = if (waits) ConduitColors.TextSecondary else Color.White
    Row(
        modifier = Modifier
            .width(112.dp)
            .height(32.dp)
            .background(
                if (waits) ConduitColors.overlay(0.04f) else ConduitColors.Destructive,
                RoundedCornerShape(16.dp),
            )
            // Its last words are on their way: stopping now would lose them.
            .clickable(enabled = !waits) { service.tapSlot() }
            .semantics {
                contentDescription = description
                if (waits) disabled()
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (waits) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = content)
        } else {
            Icon(
                when (face) {
                    ComposerDictation.SlotFace.Stop -> ConduitIcons.Stop
                    ComposerDictation.SlotFace.CancelStart -> ConduitIcons.Xmark
                    else -> ConduitIcons.Checkmark
                },
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = "  $label",
            color = content,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}
