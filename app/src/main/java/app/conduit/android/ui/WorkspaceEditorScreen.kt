package app.conduit.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.conduit.android.data.WorkspaceDocument
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitColors

/** A text file's plain editor over the Folder screen (iOS `WorkspaceFileSheet` while editing). */
@Composable
internal fun WorkspaceEditorScreen(editor: WorkspaceEditor, edits: WorkspaceEditsViewModel) {
    Dialog(
        onDismissRequest = { edits.closeEditor() },
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(ConduitColors.Background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            ClampedFontScale {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    WorkspaceDialogButton(tr("Cancel"), enabled = !editor.saving) { edits.closeEditor() }
                    Text(
                        text = editor.entry.name,
                        color = ConduitColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    WorkspaceDialogButton(
                        text = if (editor.saving) tr("Saving…") else tr("Save"),
                        color = ConduitColors.Accent,
                        enabled = editor.hasChanges && !editor.saving,
                    ) { edits.save() }
                }
            }
            HorizontalDivider(color = ConduitColors.overlay(0.12f))
            editor.error?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConduitColors.Destructive.copy(alpha = 0.12f))
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(ConduitIcons.WarningTriangle, null, Modifier.size(18.dp), tint = ConduitColors.Destructive)
                    Text(message, color = ConduitColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                }
            }
            BasicTextField(
                state = editor.text,
                textStyle = TextStyle(color = ConduitColors.TextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                cursorBrush = SolidColor(ConduitColors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { contentDescription = editor.entry.name },
            )
        }
    }

    if (editor.conflict != null) {
        WorkspaceAlert(
            title = tr("This file changed on your Hermes host"),
            message = editor.entry.name + "\n" + tr("It changed after you opened it. Replace it with your version, or keep editing and copy what you need."),
            confirm = tr("Replace It"),
            dismiss = tr("Keep Editing"),
            onConfirm = { edits.save(replacing = true) },
            onDismiss = editor::keepEditing,
        )
    }
    if (editor.confirmsDiscard) {
        WorkspaceAlert(
            title = tr("Discard unsaved changes?"),
            message = editor.entry.name,
            confirm = tr("Discard Draft"),
            dismiss = tr("Keep Editing"),
            onConfirm = { edits.closeEditor(discarding = true) },
            onDismiss = editor::keepEditing,
        )
    }
}

/** The open question about a folder or file, and what came of the last change. */
@Composable
internal fun WorkspaceEditDialogs(edits: WorkspaceEditsViewModel) {
    when (val asked = edits.dialog) {
        is WorkspaceDialog.Create -> WorkspaceNameDialog(
            edits = edits,
            title = if (asked.isDirectory) tr("New Folder") else tr("New File"),
            detail = asked.folder,
            initialName = "",
            confirm = tr("Create"),
        )
        is WorkspaceDialog.Rename -> WorkspaceNameDialog(edits, tr("Rename"), null, asked.entry.name, tr("Rename"))
        is WorkspaceDialog.Delete -> WorkspaceAlert(
            title = trf("Delete %s?", asked.entry.name),
            message = if (asked.entry.isDirectory) {
                tr("The folder and everything in it are deleted from your Hermes host. This can't be undone.") + "\n\n" +
                    tr("That includes anything Conduit doesn't list, such as .git, build folders and files that hold keys.")
            } else {
                tr("The file is deleted from your Hermes host. This can't be undone.")
            },
            confirm = tr("Delete"),
            dismiss = tr("Cancel"),
            enabled = !edits.busy,
            onConfirm = { edits.confirm() },
            onDismiss = edits::dismissDialog,
        )
        null -> Unit
    }
    edits.notice?.let { notice ->
        WorkspaceAlert(notice.title, notice.message, tr("OK"), edits::dismissNotice, edits::dismissNotice)
    }
}

/** A name for a new entry or a rename. A refusal keeps it open with what was typed. */
@Composable
private fun WorkspaceNameDialog(
    edits: WorkspaceEditsViewModel,
    title: String,
    detail: String?,
    initialName: String,
    confirm: String,
) {
    var draft by rememberSaveable { mutableStateOf(initialName) }
    val focus = remember { FocusRequester() }
    val ready = WorkspaceDocument.validName(draft) != null && !edits.busy
    AlertDialog(
        onDismissRequest = edits::dismissDialog,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                detail?.let { Text(it, color = ConduitColors.TextSecondary, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(tr("Name")) },
                    singleLine = true,
                    enabled = !edits.busy,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    colors = editorFieldColors(),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                edits.dialogError?.let {
                    Text(
                        it,
                        color = ConduitColors.Destructive,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            WorkspaceDialogButton(confirm, ConduitColors.Accent, enabled = ready) { edits.confirm(draft) }
        },
        dismissButton = { WorkspaceDialogButton(tr("Cancel"), enabled = !edits.busy, onClick = edits::dismissDialog) },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** A question whose first answer can't be undone, or without [dismiss] a plain notice. */
@Composable
private fun WorkspaceAlert(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String? = null,
    enabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            WorkspaceDialogButton(confirm, if (dismiss == null) ConduitColors.Accent else ConduitColors.Destructive, enabled, onConfirm)
        },
        dismissButton = if (dismiss == null) null else {
            { WorkspaceDialogButton(dismiss, enabled = enabled, onClick = onDismiss) }
        },
    )
}

@Composable
private fun WorkspaceDialogButton(
    text: String,
    color: Color = ConduitColors.TextSecondary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(
            text = text,
            color = if (enabled) color else ConduitColors.TextSecondary.copy(alpha = 0.5f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}
