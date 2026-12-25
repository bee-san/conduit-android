package app.conduit.android.ui

import app.conduit.android.data.tr
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.data.SessionManagement
import app.conduit.android.data.SessionsFilter
import app.conduit.android.proto.SessionSummary
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu

// Chat management UI shared by the Chats list and a chat's ⋯ menu
// (Plan 2, task 2.2). Every label is the iOS app's
// (`Conduit/Views/SidebarView.swift:1444`, `V2/V2ChatsView.swift:875`).

/** What a row's menu or a chat's ⋯ menu can ask for. */
sealed interface SessionAction {
    data object Rename : SessionAction
    data object Pin : SessionAction
    data object Unpin : SessionAction
    data object ReorderPinned : SessionAction
    data object MarkDone : SessionAction
    data object MarkNotDone : SessionAction
    data object Unmute : SessionAction
    data object MuteFifteenMinutes : SessionAction
    data object MuteOneHour : SessionAction
    data object MuteOneDay : SessionAction
    data object MuteUntilUnmuted : SessionAction
    data object Category : SessionAction
    data object Archive : SessionAction
    data object Delete : SessionAction
}

/**
 * A row's touch-and-hold menu, in iOS order: Rename…, Pin/Unpin, Reorder
 * pinned chats (a pinned row), Mark as Done/Not Done, Archive, Delete
 * (`Conduit/Views/SidebarView.swift:1535-1589`).
 */
@Composable
fun SessionActionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    pinned: Boolean,
    done: Boolean,
    onAction: (SessionAction) -> Unit,
) {
    ConduitDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(tr("Rename…")) },
            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
            onClick = { onDismiss(); onAction(SessionAction.Rename) },
        )
        DropdownMenuItem(
            text = { Text(if (pinned) tr("Unpin") else tr("Pin")) },
            leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null) },
            onClick = { onDismiss(); onAction(if (pinned) SessionAction.Unpin else SessionAction.Pin) },
        )
        if (pinned) {
            DropdownMenuItem(
                text = { Text(tr("Reorder pinned chats")) },
                leadingIcon = { Icon(Icons.Filled.ArrowUpward, contentDescription = null) },
                onClick = { onDismiss(); onAction(SessionAction.ReorderPinned) },
            )
        }
        DropdownMenuItem(
            text = { Text(if (done) tr("Mark as Not Done") else tr("Mark as Done")) },
            leadingIcon = {
                Icon(if (done) Icons.AutoMirrored.Filled.Undo else Icons.Filled.CheckCircle, contentDescription = null)
            },
            onClick = { onDismiss(); onAction(if (done) SessionAction.MarkNotDone else SessionAction.MarkDone) },
        )
        DropdownMenuItem(
            text = { Text(tr("Archive")) },
            leadingIcon = { Icon(Icons.Filled.Archive, contentDescription = null) },
            onClick = { onDismiss(); onAction(SessionAction.Archive) },
        )
        DropdownMenuItem(
            text = { Text(tr("Delete"), color = ConduitColors.Destructive) },
            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = ConduitColors.Destructive) },
            onClick = { onDismiss(); onAction(SessionAction.Delete) },
        )
    }
}

/** The filter menu's button (iOS `filterIcon`: `line.3.horizontal.decrease`). */
@Composable
fun SessionsFilterButton(
    filter: SessionsFilter,
    onPick: (SessionsFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Filled.FilterList,
                contentDescription = tr("Filter"),
                tint = if (filter == SessionsFilter.All) ConduitColors.TextPrimary else ConduitColors.Accent,
            )
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SessionsFilter.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(tr(option.label)) },
                    trailingIcon = {
                        if (option == filter) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = ConduitColors.Accent)
                        }
                    },
                    onClick = { open = false; onPick(option) },
                )
            }
        }
    }
}

/** The empty list's words for the chosen filter (iOS `V2SessionFilter.emptyTitle/Description`). */
fun filterEmptyState(filter: SessionsFilter, searching: Boolean): String {
    // The title and its note are two iOS keys, so each is translated on its
    // own (`V2ChatsView.swift:154`, `SidebarView.swift:451`).
    val noSessions = tr("No Sessions") + "\n" + tr("Sessions will appear here once created.")
    if (searching) return noSessions
    return when (filter) {
        SessionsFilter.All -> noSessions
        SessionsFilter.InProgress -> "No chats in progress\nEvery chat here is marked done."
        SessionsFilter.Done -> "No done chats\nSwipe a chat or touch and hold it to mark it done."
        // iOS `.scheduled` falls through to the default wording (`V2ChatsView.swift:157-178`).
        SessionsFilter.Scheduled -> noSessions
    }
}

/**
 * Rename a chat, as iOS `RenameSheet.conversation` (`Conduit/Views/SidebarView.swift:3268`):
 * title "Rename", placeholder "Conversation title", Cancel and Rename, with
 * Rename off while the draft is empty or unchanged.
 */
@Composable
fun RenameSessionDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var draft by remember(initialTitle) { mutableStateOf(initialTitle) }
    val focus = remember { FocusRequester() }
    val normalized = SessionManagement.normalizedTitle(draft, initialTitle)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Rename")) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(tr("Conversation title")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(enabled = normalized != null, onClick = { normalized?.let(onRename) }) {
                Text(tr("Rename"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** iOS's delete confirmation for a chat (`Conduit/Views/V2/V2ChatsView.swift:863`). */
@Composable
fun DeleteSessionDialog(onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Delete conversation?")) },
        text = { Text(tr("This permanently deletes the conversation and cannot be undone.")) },
        confirmButton = {
            TextButton(onClick = onDelete) { Text(tr("Delete"), color = ConduitColors.Destructive) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/**
 * Reorder pinned chats (`Conduit/Views/PinnedChatsOrderSheet.swift`): the
 * Pinned section's chats, top first. iOS drags the rows; a list here moves
 * one with the same "Move up" / "Move down" steps iOS offers VoiceOver.
 * Footer, as iOS: a chat pinned next goes on top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReorderPinnedSheet(
    pinned: List<SessionSummary>,
    onMove: (from: Int, to: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ConduitColors.Background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = tr("Reorder pinned chats"),
                color = ConduitColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            pinned.forEachIndexed { index, session ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = session.title.ifBlank { "Untitled" },
                        color = ConduitColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onMove(index, index - 1) }, enabled = index > 0) {
                        Icon(
                            Icons.Filled.ArrowUpward,
                            contentDescription = tr("Move up"),
                            tint = if (index > 0) ConduitColors.TextPrimary else ConduitColors.TextTertiary,
                        )
                    }
                    IconButton(onClick = { onMove(index, index + 1) }, enabled = index < pinned.lastIndex) {
                        Icon(
                            Icons.Filled.ArrowDownward,
                            contentDescription = tr("Move down"),
                            tint = if (index < pinned.lastIndex) ConduitColors.TextPrimary else ConduitColors.TextTertiary,
                        )
                    }
                }
                if (index < pinned.lastIndex) {
                    HorizontalDivider(color = ConduitColors.TextTertiary.copy(alpha = 0.4f))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = tr("A chat you pin next goes on top."),
                color = ConduitColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
