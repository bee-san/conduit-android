package app.conduit.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.conduit.android.data.HtmlPreviewDocument
import app.conduit.android.data.PageStorage
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.ConduitColors

/**
 * An artifact's HTML page, full screen, as the chat draws a `::preview`
 * page (iOS `HTMLPreviewSheet`, HTMLPreviewBlock.swift:1033-1054): the
 * file's own scripts run, its links open in the browser, and Done closes.
 */
@Composable
internal fun ArtifactPageViewer(
    name: String,
    html: String,
    onClose: () -> Unit,
    /** What a published page saves through; null for a file, which keeps nothing. */
    storage: PageStorage? = null,
    /** A published page's older version, named under the title as read-only. */
    version: Int? = null,
    /** Buttons after the title. */
    actions: @Composable RowScope.() -> Unit = { Spacer(Modifier.width(40.dp)) },
    /** Drawn between the title and the page. */
    notice: @Composable () -> Unit = {},
    /** Drawn in place of the page. */
    instead: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val light = scheme.background.luminance() > 0.5f
    val theme = remember(html, light, scheme.background, scheme.onBackground, scheme.onSurfaceVariant, scheme.primary, scheme.outline, scheme.surface) {
        HtmlPreviewDocument.HtmlPreviewTheme(
            light = light,
            foreground = scheme.onBackground.css(),
            mutedForeground = scheme.onSurfaceVariant.css(),
            accent = scheme.primary.css(),
            border = scheme.outline.css(),
            card = scheme.surface.css(),
        )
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
                Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = name,
                        color = ConduitColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    version?.let {
                        Text(
                            text = trf("Version %s, read-only", it.toString()),
                            style = MaterialTheme.typography.labelSmall,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                }
                actions()
            }
            HorizontalDivider(color = ConduitColors.overlay(0.12f))
            notice()
            if (instead != null) {
                instead()
            } else if (storage != null) {
                // Each read of a page has a storage of its own, so one read again is drawn afresh.
                key(storage) {
                    PreviewWebView(
                        html = HtmlPreviewDocument.framed(html, theme, storage = true),
                        storage = storage,
                        onHeight = {},
                        onFailed = onClose,
                        modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
                    )
                }
            } else {
                WebRender(
                    html = HtmlPreviewDocument.framed(html, theme),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
