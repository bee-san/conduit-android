package app.conduit.android.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.conduit.android.data.WorkspaceApi
import app.conduit.android.data.WorkspaceFileKind
import app.conduit.android.data.WorkspaceFilePreview
import app.conduit.android.data.WorkspacePaths
import app.conduit.android.data.WorkspaceTextCache
import app.conduit.android.data.tr
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.WorkspaceEntry
import app.conduit.android.ui.theme.ConduitColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A text file from the Folder (iOS `WorkspaceFileSheet`'s reader): Markdown
 * drawn, any other text with line numbers. Pictures open in [PictureViewer];
 * a file the host says is binary says so.
 *
 * With a [cache], an opened file is kept on this device (validated
 * against the listing entry) and reopens from there; Refresh re-reads
 * anyway. When the host cannot be reached, the last copy shows silently
 * rather than an error — the stance the chat copy takes — and only a
 * file with no copy at all reports the failure.
 *
 * With [onEdit], a text file offers Edit; [preparingEdit] while its editor loads.
 */
@Composable
internal fun WorkspaceFileViewer(
    api: WorkspaceApi?,
    profile: String,
    entry: WorkspaceEntry,
    onClose: () -> Unit,
    cache: WorkspaceTextCache? = null,
    onEdit: (() -> Unit)? = null,
    preparingEdit: Boolean = false,
) {
    val context = LocalContext.current
    var preview by remember(entry.path) { mutableStateOf<WorkspaceFilePreview?>(null) }
    var error by remember(entry.path) { mutableStateOf<String?>(null) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var reload by remember(entry.path) { mutableIntStateOf(0) }

    LaunchedEffect(entry, profile, reload) {
        val store = cache
        // A validated hit renders from disk without asking the host;
        // Refresh (reload > 0) always re-reads.
        if (store != null && reload == 0) {
            val hit = withContext(Dispatchers.IO) {
                store.load(profile, entry.path, entry.size, entry.modified)
            }
            if (hit != null) {
                preview = hit
                error = null
                loading = false
                return@LaunchedEffect
            }
        }
        val client = api ?: run {
            val cached = store?.let {
                withContext(Dispatchers.IO) { it.loadAny(profile, entry.path) }
            }
            if (cached != null) {
                preview = cached
                error = null
            } else {
                error = tr("Connect to Hermes to browse its files.")
            }
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        try {
            val fetched = client.readText(entry.path, profile)
            if (store != null && !fetched.binary) {
                withContext(Dispatchers.IO) {
                    store.store(profile, entry.path, fetched, entry.size, entry.modified)
                }
            }
            preview = fetched
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            val cached = store?.let {
                withContext(Dispatchers.IO) { it.loadAny(profile, entry.path) }
            }
            if (cached != null) {
                preview = cached
            } else {
                error = dashboardErrorMessage(t)
            }
        } finally {
            loading = false
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(modifier = Modifier.fillMaxSize().background(ConduitColors.Background)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("Done"),
                    color = ConduitColors.Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onClose).padding(8.dp),
                )
                Text(
                    text = entry.name,
                    color = ConduitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                if (onEdit != null && preview?.binary == false) {
                    Box(
                        modifier = Modifier.size(44.dp).clickable(enabled = !preparingEdit, role = Role.Button, onClick = onEdit),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (preparingEdit) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = ConduitColors.Accent, strokeWidth = 2.dp)
                        } else {
                            Icon(ConduitIcons.Pencil, tr("Edit"), Modifier.size(18.dp), tint = ConduitColors.Accent)
                        }
                    }
                }
                Box(
                    modifier = Modifier.size(40.dp).clickable { reload += 1 },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ConduitIcons.Refresh,
                        contentDescription = tr("Refresh"),
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            HorizontalDivider(color = ConduitColors.overlay(0.12f))

            val shown = preview
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ConduitColors.TextSecondary)
                }
            } else if (error != null || shown == null) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        ConduitIcons.WarningTriangle,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.size(10.dp))
                    Text(tr("Couldn't open this file"), color = ConduitColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = error.orEmpty(),
                        color = ConduitColors.TextSecondary,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        text = tr("Try Again"),
                        color = ConduitColors.Accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp).clickable { reload += 1 },
                    )
                }
            } else if (shown.binary) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        ConduitIcons.DocText,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.size(10.dp))
                    Text(tr("Not a text file"), color = ConduitColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    WorkspaceMetadata(entry, shown, context)
                    if (WorkspaceFileKind.forName(entry.name) == WorkspaceFileKind.Markdown) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 24.dp),
                        ) {
                            MarkdownContent(content = shown.text)
                        }
                    } else {
                        WorkspaceCodeText(text = shown.text, modifier = Modifier.weight(1f))
                    }
                    if (shown.truncated) {
                        Text(
                            text = tr("Only the start of this file shows here. Share or Save opens all of it."),
                            color = ConduitColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** A file's path, size and date above its text (iOS `metadata`). */
@Composable
private fun WorkspaceMetadata(entry: WorkspaceEntry, preview: WorkspaceFilePreview, context: android.content.Context) {
    val parts = ArrayList<String>()
    parts += Formatter.formatShortFileSize(context, preview.byteSize)
    entry.modified?.let { parts += WorkspacePaths.dateText(it) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            text = entry.path,
            color = ConduitColors.TextSecondary,
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = parts.joinToString(" · "),
            color = ConduitColors.TextSecondary,
            fontSize = 11.sp,
        )
    }
}

/** A text file's lines, numbered (iOS `WorkspaceCodeText`). */
@Composable
private fun WorkspaceCodeText(text: String, modifier: Modifier = Modifier) {
    val lines = remember(text) { text.split("\n") }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        itemsIndexed(lines) { index, line ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${index + 1}",
                    color = ConduitColors.TextTertiary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(40.dp),
                )
                Text(
                    text = line.ifEmpty { " " },
                    color = ConduitColors.TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}
