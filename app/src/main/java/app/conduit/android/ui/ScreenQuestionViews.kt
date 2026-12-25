package app.conduit.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.data.Attachment
import app.conduit.android.data.tr
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.conduitPressable

/**
 * Over a voice sheet: the screenshot (or photo) waiting on the call's chat,
 * with a remove chip and an optional "New Chat" button to move it to a fresh chat.
 * Port of iOS `ScreenQuestionVoiceBanner` (`ScreenQuestionViews.swift`).
 */
@Composable
fun ScreenQuestionVoiceBanner(
    screenshot: Attachment?,
    kind: SharedPictureKind = SharedPictureKind.SCREENSHOT,
    onDiscard: () -> Unit,
    onOpen: () -> Unit = {},
    onNewChat: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (screenshot == null) return
    val caption = if (kind == SharedPictureKind.PHOTO) tr("Asking about this photo") else tr("Asking about this screenshot")
    ConduitGlassSurface(
        cornerRadius = ConduitRadius.Banner,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = caption, color = ConduitColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ComposerAttachmentChip(attachment = screenshot, onRemove = onDiscard, onOpen = onOpen)
                if (onNewChat != null) ScreenshotNewChatButton(onClick = onNewChat)
            }
        }
    }
}

/** Why a screenshot still waits for Hermes. Not a toast: Android 12+ cuts those to two lines. */
@Composable
fun ScreenshotWaitingBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .floatingBanner(ConduitRadius.Banner, ConduitColors.Attention.copy(alpha = 0.35f), 6.dp)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = ConduitColors.Attention, modifier = Modifier.size(18.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextPrimary,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        BannerCloseButton(onDismiss)
    }
}

/**
 * "New Chat" capsule beside a pending screenshot in the composer or voice banner:
 * moves the screenshot (and draft text or active voice session) to a fresh chat.
 * Port of iOS `ScreenshotNewChatButton` (`ScreenQuestionViews.swift`).
 */
@Composable
fun ScreenshotNewChatButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    ClampedFontScale(maxFontScale = 1.35f) {
        Box(
            modifier = modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .conduitPressable(interactionSource = interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = tr("Moves the screenshot to a new chat."),
                ) {
                    Haptics.selection(view)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(ConduitColors.Accent.copy(alpha = 0.09f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ConduitIcons.Compose, contentDescription = null, tint = ConduitColors.Accent, modifier = Modifier.size(14.dp))
                Text(tr("New Chat"), color = ConduitColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
