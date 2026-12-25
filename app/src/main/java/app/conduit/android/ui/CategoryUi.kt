package app.conduit.android.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.data.BotCategories
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.proto.SessionSummary
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitUnreadDot
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.NeedsYouCountBadge

// What Bots Home's and the Chats list's category headings share, and the
// Chats list's own heading and prompts.

/** A category heading's ⋯ menu: Rename, Move Earlier/Later among the shown [names], Delete. */
@Composable
internal fun CategoryOptionsButton(
    name: String,
    names: List<String>,
    onRename: () -> Unit,
    onMove: (step: Int) -> Unit,
    onDelete: () -> Unit,
    contentDescription: String = tr("Category options"),
) {
    val view = LocalView.current
    var open by remember { mutableStateOf(false) }
    val index = names.indexOfFirst { BotCategories.same(it, name) }
    fun pick(action: () -> Unit): () -> Unit = {
        open = false
        action()
    }
    Box {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClick = {
                        Haptics.tap(view)
                        open = true
                    },
                )
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(tr("Rename")) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                onClick = pick(onRename),
            )
            if (index > 0) {
                DropdownMenuItem(
                    text = { Text(tr("Move Earlier")) },
                    leadingIcon = { Icon(Icons.Rounded.ArrowUpward, contentDescription = null) },
                    onClick = pick { onMove(-1) },
                )
            }
            if (index in 0 until names.lastIndex) {
                DropdownMenuItem(
                    text = { Text(tr("Move Later")) },
                    leadingIcon = { Icon(Icons.Rounded.ArrowDownward, contentDescription = null) },
                    onClick = pick { onMove(1) },
                )
            }
            DropdownMenuItem(
                text = { Text(tr("Delete"), color = ConduitColors.Destructive) },
                leadingIcon = {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = ConduitColors.Destructive)
                },
                onClick = pick(onDelete),
            )
        }
    }
}

/** A category's name field in a dialog (Rename Category, New Category). */
@Composable
internal fun CategoryNameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = ConduitColors.TextPrimary,
        textContentColor = ConduitColors.TextSecondary,
        title = { Text(text = title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = BotCategories.limited(it) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = { Text(tr("Category name")) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ConduitColors.Accent,
                    unfocusedBorderColor = ConduitColors.CardStroke,
                    cursorColor = ConduitColors.Accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text) },
                colors = ButtonDefaults.textButtonColors(contentColor = ConduitColors.Accent),
            ) {
                Text(text = confirm, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

/**
 * A bot's or a chat's Category picker: an existing category, none, or a new
 * one, and Manage Categories… where [onManage] offers it (iOS `BotCategoryMenu`).
 */
@Composable
internal fun CategoryPickerDialog(
    current: String?,
    names: List<String>,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit,
    onManage: (() -> Unit)? = null,
) {
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        CategoryNameDialog(
            title = tr("New Category"),
            initial = "",
            confirm = tr("Create"),
            onDismiss = onDismiss,
            onConfirm = { onPick(it) },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = ConduitColors.TextPrimary,
        textContentColor = ConduitColors.TextSecondary,
        title = { Text(text = tr("Category"), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                names.forEach { name ->
                    val on = BotCategories.same(name, current)
                    CategoryOptionRow(
                        label = name,
                        icon = if (on) Icons.Rounded.Check else Icons.Rounded.FolderOpen,
                        tint = if (on) ConduitColors.Accent else ConduitColors.TextPrimary,
                        onClick = { onPick(name) },
                    )
                }
                CategoryOptionRow(
                    label = tr("New Category…"),
                    icon = Icons.Rounded.CreateNewFolder,
                    tint = ConduitColors.Accent,
                    onClick = { creating = true },
                )
                if (current != null) {
                    CategoryOptionRow(
                        label = tr("No Category"),
                        icon = Icons.Rounded.FolderOff,
                        tint = ConduitColors.TextSecondary,
                        onClick = { onPick(null) },
                    )
                }
                if (onManage != null && names.isNotEmpty()) {
                    CategoryOptionRow(
                        label = tr("Manage Categories…"),
                        icon = Icons.Rounded.Settings,
                        tint = ConduitColors.TextSecondary,
                        onClick = onManage,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { CancelButton(onDismiss) },
    )
}

@Composable
private fun CancelButton(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = ConduitColors.TextSecondary),
    ) {
        Text(tr("Cancel"))
    }
}

@Composable
private fun CategoryOptionRow(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * One category's heading in the Chats list. Folded, or past Show more, it
 * marks an unread chat and the approvals waiting in what it hides
 * ([hiddenUnread], [hiddenWaiting]).
 */
@Composable
internal fun ChatCategoryHeading(
    name: String,
    count: Int,
    folded: Boolean,
    hiddenUnread: Boolean,
    hiddenWaiting: Int,
    names: List<String>,
    actions: ChatCategoryActions,
) {
    val view = LocalView.current
    ConduitSectionHeader(
        title = name,
        count = count,
        collapsed = folded,
        onToggleCollapse = {
            Haptics.tap(view)
            actions.onToggleFold(name)
        },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hiddenUnread) {
                    val unread = tr("Unread")
                    ConduitUnreadDot(modifier = Modifier.semantics { contentDescription = unread })
                }
                if (hiddenWaiting > 0) NeedsYouCountBadge(count = hiddenWaiting)
                CategoryOptionsButton(
                    name = name,
                    names = names,
                    onRename = { actions.onPrompt(ChatCategoryPrompt.Rename(name)) },
                    onMove = { step -> actions.onMove(name, step, names) },
                    onDelete = { actions.onPrompt(ChatCategoryPrompt.Delete(name)) },
                    contentDescription = "$name, ${tr("Category options")}",
                )
            }
        },
    )
}

/** What the Chats list's category headings do. */
internal class ChatCategoryActions(
    val onToggleFold: (name: String) -> Unit = {},
    /** Moves a heading one place among the shown ones. */
    val onMove: (name: String, step: Int, shown: List<String>) -> Unit = { _, _, _ -> },
    val onPrompt: (ChatCategoryPrompt) -> Unit = {},
)

/** What is asked about chat categories, over the Chats list or an open chat (iOS `ChatCategoryPrompt`). */
internal sealed interface ChatCategoryPrompt {
    /** Which category a chat goes under. */
    data class File(val session: SessionSummary) : ChatCategoryPrompt
    data class Rename(val name: String) : ChatCategoryPrompt
    data class Delete(val name: String) : ChatCategoryPrompt

    /** Every category, those with no heading in the list too: one of pinned or archived chats, or of another profile. */
    data object Manage : ChatCategoryPrompt
}

/** The dialogs behind a chat's Category and a heading's menu (iOS `ChatCategoryPrompts`). */
@Composable
internal fun ChatCategoryPrompts(
    prompt: ChatCategoryPrompt?,
    /** Every category, in the headings' order. */
    names: List<String>,
    categoryOf: (SessionSummary) -> String?,
    onPrompt: (ChatCategoryPrompt?) -> Unit,
    /** Files a chat (null: takes it out); returns whether it left Pinned for it. */
    onFile: (SessionSummary, String?) -> Boolean,
    onRename: (old: String, new: String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val context = LocalContext.current
    val close = { onPrompt(null) }
    when (prompt) {
        null -> Unit
        is ChatCategoryPrompt.File -> CategoryPickerDialog(
            current = categoryOf(prompt.session),
            names = names,
            onDismiss = close,
            onPick = { name ->
                close()
                if (onFile(prompt.session, name)) {
                    val title = prompt.session.title.ifBlank { tr("Untitled chat") }
                    val message = trf("“%s” moved from Pinned to %s.", title, BotCategories.clean(name).orEmpty())
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            },
            onManage = { onPrompt(ChatCategoryPrompt.Manage) },
        )
        is ChatCategoryPrompt.Rename -> RenameCategoryDialog(prompt.name, onDismiss = close, onRename = onRename)
        is ChatCategoryPrompt.Delete -> DeleteCategoryDialog(prompt.name, onDismiss = close, onDelete = onDelete)
        ChatCategoryPrompt.Manage -> ManageCategoriesSheet(names, onDismiss = close, onRename = onRename, onDelete = onDelete)
    }
}

@Composable
private fun RenameCategoryDialog(name: String, onDismiss: () -> Unit, onRename: (String, String) -> Unit) {
    CategoryNameDialog(
        title = tr("Rename Category"),
        initial = name,
        confirm = tr("Save"),
        onDismiss = onDismiss,
        onConfirm = {
            onDismiss()
            onRename(name, it)
        },
    )
}

@Composable
private fun DeleteCategoryDialog(name: String, onDismiss: () -> Unit, onDelete: (String) -> Unit) {
    ConfirmationDialog(
        title = trf("Delete %s?", name),
        message = tr("Its chats go back to the list by date."),
        confirmLabel = tr("Delete"),
        onConfirm = {
            onDismiss()
            onDelete(name)
        },
        onDismiss = onDismiss,
        isDestructive = true,
    )
}

/** Renames and deletes categories in one place (iOS `ManageCategoriesSheet`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManageCategoriesSheet(
    names: List<String>,
    onDismiss: () -> Unit,
    onRename: (old: String, new: String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ConduitColors.Background,
        shape = RoundedCornerShape(topStart = ConduitRadius.Sheet, topEnd = ConduitRadius.Sheet),
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            ConduitSheetHeader(title = tr("Manage Categories"), onDismiss = onDismiss)
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
            ) {
                if (names.isEmpty()) {
                    Text(
                        text = tr("No categories yet."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ConduitColors.TextSecondary,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                names.forEach { name ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { renaming = name }) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "${tr("Rename")} $name",
                                tint = ConduitColors.TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(onClick = { deleting = name }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "${tr("Delete")} $name",
                                tint = ConduitColors.Destructive,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    renaming?.let { RenameCategoryDialog(it, onDismiss = { renaming = null }, onRename = onRename) }
    deleting?.let { DeleteCategoryDialog(it, onDismiss = { deleting = null }, onDelete = onDelete) }
}
