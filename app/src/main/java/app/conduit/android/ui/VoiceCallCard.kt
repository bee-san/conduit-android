package app.conduit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.voice.CallTranscriptEntry
import app.conduit.android.voice.history.VoiceCallLink
import app.conduit.android.voice.history.VoiceCallStore
import app.conduit.android.voice.history.VoiceChatCall
import app.conduit.android.voice.history.VoiceHistoryException
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

/** A saved call's card among its chat's rows (iOS `VoiceCallChatLinks.merge` and `VoiceCallMarkerCard`). */
internal object VoiceCallCards {
    const val DISPLAY_KIND = "conduit_voice_call"

    fun rowId(link: VoiceCallLink) = "voice-call-${link.callId}"

    /** [messages] with a row for each of the chat's [calls], placed where the call started. */
    fun merge(messages: List<ChatMessage>, calls: List<VoiceCallLink>): List<ChatMessage> {
        if (calls.isEmpty()) return messages
        val rows = messages.toMutableList()
        calls.sortedBy { it.startedAt }.forEach { link ->
            val started = link.startedAt / 1000.0
            val index = rows.indexOfFirst { row -> row.timestamp?.let { it > started } == true }
            val card = ChatMessage(rowId(link), Role.System, text = "", timestamp = started, displayKind = DISPLAY_KIND)
            rows.add(if (index < 0) rows.size else index, card)
        }
        return rows
    }

    fun duration(link: VoiceCallLink): String = formatCallClock(((link.endedAt - link.startedAt) / 1000).toInt())
}

/** "Voice call", how long it was and when it started; a tap opens what was said. */
@Composable
internal fun VoiceCallCard(link: VoiceCallLink, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    ConduitGlassSurface(cornerRadius = 16.dp, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.clickable(role = SemanticsRole.Button, onClick = onOpen).padding(ConduitSpacing.MD),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
        ) {
            Surface(shape = CircleShape, color = ConduitColors.Accent.copy(alpha = 0.14f), modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Call, contentDescription = null, tint = ConduitColors.Accent, modifier = Modifier.padding(6.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    tr("Voice call"),
                    color = ConduitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row {
                    Text(
                        trf("%s · Open transcript", VoiceCallCards.duration(link)),
                        color = ConduitColors.TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(link.startedAt)),
                        color = ConduitColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                }
            }
            Icon(ConduitIcons.ChevronRight, contentDescription = null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(14.dp))
        }
    }
}

/** What was said on a call kept with its chat, read from the host when its card is tapped (iOS `VoiceChatCallTranscriptSheet`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceCallTranscriptSheet(link: VoiceCallLink, store: VoiceCallStore, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConduitColors.Background,
    ) {
        VoiceCallTranscript(link, store, onDone = onDismiss, modifier = Modifier.navigationBarsPadding())
    }
}

/** The sheet's content. */
@Composable
internal fun VoiceCallTranscript(link: VoiceCallLink, store: VoiceCallStore, onDone: () -> Unit, modifier: Modifier = Modifier) {
    var call by remember(link) { mutableStateOf<VoiceChatCall?>(null) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    // A transcript that is gone stays gone: only the rest can be tried again.
    var gone by remember(link) { mutableStateOf(false) }
    var attempt by remember(link) { mutableIntStateOf(0) }
    LaunchedEffect(link, attempt) {
        problem = null
        try {
            call = store.transcript(link)
            gone = call == null
        } catch (e: CancellationException) {
            throw e
        } catch (_: VoiceHistoryException.CannotSave) {
            gone = true
        } catch (_: VoiceHistoryException.RowUnavailable) {
            gone = true
        } catch (_: VoiceHistoryException) {
            problem = tr("Hermes is busy right now. Wait a moment, then try again.")
        } catch (e: DashboardHttpException) {
            problem = e.userMessage
        } catch (_: Exception) {
            problem = tr("Conduit couldn't reach your Hermes server.")
        }
    }
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = ConduitSpacing.ScreenHorizontal)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("Voice call"),
                color = ConduitColors.TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = onDone) { Text(tr("Done")) }
        }
        val said = call
        when {
            said != null -> LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = ConduitSpacing.SM),
                verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
            ) {
                itemsIndexed(said.turns) { index, turn ->
                    val entry = CallTranscriptEntry(index.toLong(), turn.isUser, turn.text)
                    CallTranscriptBubble(entry, spokenLine(entry, said.engine))
                }
            }
            gone -> Text(
                tr("That call's transcript is no longer available."),
                color = ConduitColors.TextSecondary,
                modifier = Modifier.padding(vertical = ConduitSpacing.XL),
            )
            problem != null -> Column(
                modifier = Modifier.padding(vertical = ConduitSpacing.XL),
                verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD),
            ) {
                Text(problem.orEmpty(), color = ConduitColors.TextSecondary)
                ConduitAccentButton(label = tr("Try Again"), onClick = { attempt++ }, style = AccentButtonStyle.TONAL)
            }
            else -> Box(Modifier.fillMaxWidth().padding(ConduitSpacing.XL), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}
