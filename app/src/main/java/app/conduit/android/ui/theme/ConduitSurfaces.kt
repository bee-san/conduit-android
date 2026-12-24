package app.conduit.android.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.Haptics
import app.conduit.android.ui.tabularNumbers
import kotlin.math.floor
import kotlin.math.min

/** Shared spacing grid tokens for Conduit surfaces. */
object ConduitSpacing {
    val XXS: Dp = 2.dp
    val XS: Dp = 4.dp
    val SM: Dp = 8.dp
    val MD: Dp = 12.dp
    val ScreenHorizontal: Dp = 16.dp
    val TranscriptHorizontal: Dp = 18.dp
    val TranscriptRowGap: Dp = 18.dp
    val LG: Dp = 20.dp
    val XL: Dp = 24.dp
    val XXL: Dp = 28.dp
}

/** Shared corner radius tokens for continuous-corner geometry. */
object ConduitRadius {
    val Composer: Dp = 30.dp
    val TabBar: Dp = 28.dp
    val Sheet: Dp = 28.dp
    val ChatCard: Dp = 22.dp
    val ControlCapsule: Dp = 22.dp
    val UserBubble: Dp = 21.dp
    val SegmentedControl: Dp = 21.dp
    val SettingsCard: Dp = 20.dp
    val GlassSurface: Dp = 18.dp
    val Banner: Dp = 18.dp
    val ReplyChip: Dp = 16.dp
    val AttachmentChip: Dp = 14.dp
    val RowHighlight: Dp = 14.dp
}

/** Breakpoints and readable column caps for phones, foldables, and tablets. */
object ConduitReadableWidth {
    val CHAT_BASE: Dp = 760.dp
    val CHAT_MAX: Dp = 1040.dp
    val SETTINGS_BASE: Dp = 720.dp
    val SETTINGS_MAX: Dp = 980.dp
    val LIST_MAX: Dp = 720.dp
    val CALL_MAX: Dp = 640.dp
    val SOLO_BOT_MAX: Dp = 560.dp

    /** Width inside the page's margins from which a lone bot's page takes two columns. */
    val SOLO_BOT_SPLIT: Dp = 600.dp
    val BANNER_MAX: Dp = 560.dp

    val SPLIT_BREAKPOINT: Dp = 806.dp
    val SPLIT_LIST_MIN: Dp = 375.dp
    val SPLIT_LIST_MAX: Dp = 560.dp
    val SPLIT_CHAT_MIN: Dp = 430.dp
    val BESIDE_CHAT_MIN: Dp = 340.dp

    /** Adaptive readable chat column width (`72%` of available, clamped to `760..1040.dp`). */
    fun chatWidth(available: Dp): Dp {
        val proportional = floor(available.value * 0.72f).dp
        return proportional.coerceIn(CHAT_BASE, CHAT_MAX).coerceAtMost(available)
    }

    /** Adaptive readable settings column width (`72%` of available, clamped to `720..980.dp`). */
    fun settingsWidth(available: Dp): Dp {
        val proportional = floor(available.value * 0.72f).dp
        return proportional.coerceIn(SETTINGS_BASE, SETTINGS_MAX).coerceAtMost(available)
    }

    /** Width for a secondary beside chat pane, or `null` when the window lacks room. */
    fun besideChatWidth(chatRoom: Dp): Dp? {
        val half = floor((chatRoom.value - 1f) / 2f)
        val remainder = floor(chatRoom.value - 1f - SPLIT_CHAT_MIN.value)
        val candidate = min(half, remainder)
        return if (candidate >= BESIDE_CHAT_MIN.value) candidate.dp else null
    }

    /** Whether a window of [windowWidth] supports dual-pane split when enabled. */
    fun isSplit(windowWidth: Dp, showListBeside: Boolean = true): Boolean =
        showListBeside && windowWidth >= SPLIT_BREAKPOINT
}

/** Centers content and caps its line width on wide viewports (tablets, foldables, landscape). */
@Composable
fun ReadableContentWidth(
    modifier: Modifier = Modifier,
    maxWidth: Dp = ConduitReadableWidth.CHAT_BASE,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(modifier = Modifier.fillMaxWidth().widthIn(max = maxWidth)) {
            content()
        }
    }
}

/**
 * Clamps [LocalDensity.fontScale] to [maxFontScale] on pinned chrome bars so fixed controls
 * never clip while transcript prose scales freely.
 */
@Composable
fun ClampedFontScale(
    maxFontScale: Float = 1.35f,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val clamped = density.fontScale.coerceAtMost(maxFontScale)
    if (clamped == density.fontScale) {
        content()
    } else {
        CompositionLocalProvider(
            LocalDensity provides Density(density = density.density, fontScale = clamped),
            content = content,
        )
    }
}

/**
 * Translucent Material 3 tonal glass surface with a vertical specular border gradient and soft
 * shadow. Avoids live GPU blur stacks over scrolling lists.
 */
@Composable
fun ConduitGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = ConduitRadius.GlassSurface,
    tint: Color = Color.Transparent,
    borderColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val isDark = AppearanceSettings.isDark
    val shape = RoundedCornerShape(cornerRadius)
    val baseFill = ConduitColors.GlassFill
    val fill = if (tint == Color.Transparent) baseFill else tint.compositeOver(baseFill)
    val border = if (borderColor != null) {
        BorderStroke(1.dp, borderColor)
    } else {
        BorderStroke(width = 1.dp, brush = ConduitColors.glassBorderBrush())
    }
    val shadowColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.12f)
    Surface(
        modifier = modifier.shadow(
            elevation = if (isDark) 8.dp else 6.dp,
            shape = shape,
            ambientColor = shadowColor,
            spotColor = shadowColor,
        ),
        shape = shape,
        color = fill,
        contentColor = ConduitColors.TextPrimary,
        border = border,
        content = content,
    )
}

/**
 * Floating translucent glass control pill used by `V2CapsuleTabBar`, `ConduitControlCapsule`,
 * `SettingsSegmentedBar`, and floating action chips.
 *
 * When [onClick] is supplied, applies tactile [conduitPressable] scale and a restrained bounded
 * ripple.
 */
@Composable
fun ConduitGlassControl(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = ConduitRadius.GlassSurface,
    tint: Color = Color.Transparent,
    prominent: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val isDark = AppearanceSettings.isDark
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(cornerRadius)
    val resolvedProminentTint = if (tint == Color.Transparent) ConduitColors.Accent else tint
    val fill = when {
        prominent -> resolvedProminentTint.copy(alpha = 0.92f)
        tint == Color.Transparent -> ConduitColors.GlassBarFill
        else -> tint.compositeOver(ConduitColors.GlassBarFill)
    }
    val borderBrush = if (prominent) {
        ConduitColors.prominentBorderBrush()
    } else {
        ConduitColors.glassBorderBrush()
    }
    val shadowColor = Color.Black.copy(alpha = if (isDark) 0.38f else 0.12f)
    val contentColor = if (prominent) {
        ConduitColors.markColorOn(resolvedProminentTint)
    } else {
        ConduitColors.TextPrimary
    }

    val pressModifier = if (onClick != null) {
        Modifier.conduitPressable(
            interactionSource = interactionSource,
            enabled = enabled,
            reduceMotion = reduceMotion,
        )
    } else {
        Modifier
    }
    val clickModifier = if (onClick != null) {
        Modifier
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = contentColor.copy(alpha = 0.12f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
    } else {
        Modifier.clip(shape)
    }

    Box(
        modifier = modifier
            .then(pressModifier)
            .shadow(
                elevation = if (isDark) 8.dp else 6.dp,
                shape = shape,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            )
            .then(clickModifier)
            .background(fill, shape)
            .border(width = 1.dp, brush = borderBrush, shape = shape),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/**
 * Quiet tonal card (`onSurface @ 5%` + `0.5.dp` hairline border, zero heavy shadow) used across
 * Settings, Bots Home cards, and list groupings so [ConduitBackdrop] breathes through cleanly.
 */
@Composable
fun ConduitSettingsCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = ConduitRadius.SettingsCard,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(cornerRadius)

    val clickModifier = if (onClick != null) {
        Modifier
            .conduitPressable(
                interactionSource = interactionSource,
                enabled = enabled,
                reduceMotion = reduceMotion,
            )
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.10f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
    } else {
        Modifier.clip(shape)
    }

    Box(
        modifier = modifier
            .then(clickModifier)
            .background(ConduitColors.CardFill, shape)
            .border(width = 0.5.dp, color = ConduitColors.CardStroke, shape = shape),
    ) {
        CompositionLocalProvider(LocalContentColor provides ConduitColors.TextPrimary) {
            content()
        }
    }
}

/**
 * Quiet tinted card inside the chat transcript (Approval, Clarify, InputPrompt, Tool/Thinking
 * step runs). Layers optional semantic [tint] under [ConduitColors.CardFill] & `0.5.dp`
 * hairline stroke so scrolling transcripts stay smooth.
 */
@Composable
fun ConduitChatCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = ConduitRadius.ChatCard,
    tint: Color = Color.Transparent,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val fill = if (tint == Color.Transparent) {
        ConduitColors.CardFill
    } else {
        tint.compositeOver(ConduitColors.CardFill)
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill, shape)
            .border(width = 0.5.dp, color = ConduitColors.CardStroke, shape = shape),
    ) {
        CompositionLocalProvider(LocalContentColor provides ConduitColors.TextPrimary) {
            content()
        }
    }
}

/** Visual variants for [ConduitAccentButton]. */
@Immutable
enum class AccentButtonStyle {
    PRIMARY,
    TONAL,
    DESTRUCTIVE,
}

/**
 * Conduit's signature capsule CTA button: filled primary with WCAG [ConduitColors.OnAccent]
 * label, quiet tinted tonal with `0.5.dp` border, or destructive red.
 */
@Composable
fun ConduitAccentButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: AccentButtonStyle = AccentButtonStyle.PRIMARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(50)

    val tint = if (style == AccentButtonStyle.DESTRUCTIVE) ConduitColors.Destructive else ConduitColors.Accent
    val fill = when (style) {
        AccentButtonStyle.PRIMARY -> tint
        AccentButtonStyle.TONAL -> tint.copy(alpha = 0.15f)
        AccentButtonStyle.DESTRUCTIVE -> tint.copy(alpha = 0.12f)
    }
    val foreground = when (style) {
        AccentButtonStyle.PRIMARY -> ConduitColors.OnAccent
        AccentButtonStyle.TONAL, AccentButtonStyle.DESTRUCTIVE -> tint
    }
    val borderModifier = if (style != AccentButtonStyle.PRIMARY) {
        Modifier.border(0.5.dp, tint.copy(alpha = 0.40f), shape)
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .conduitPressable(
                interactionSource = interactionSource,
                enabled = enabled,
                reduceMotion = reduceMotion,
            )
            .defaultMinSize(minHeight = if (style == AccentButtonStyle.PRIMARY) 40.dp else 36.dp)
            .clip(shape)
            .background(fill, shape)
            .then(borderModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = foreground.copy(alpha = 0.16f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                horizontal = if (style == AccentButtonStyle.PRIMARY) 18.dp else 14.dp,
                vertical = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Calm frameless centered empty state (`56.dp` tinted icon disc, title, supporting copy, and
 * optional CTA) sitting directly on the backdrop or sheet surface, matching iOS
 * `ContentUnavailableView` anatomy. Shared across Chats, Bots, Tasks, Pulse, Settings, and
 * Workspace.
 */
@Composable
fun ConduitEmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(ConduitColors.Accent.copy(alpha = 0.14f))
                    .border(1.dp, ConduitColors.Accent.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = ConduitColors.Accent,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = ConduitColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(Modifier.height(18.dp))
                ConduitAccentButton(
                    label = actionLabel,
                    icon = actionIcon,
                    onClick = onAction,
                    style = AccentButtonStyle.PRIMARY,
                )
            }
        }
    }
}

/**
 * Calm section header supporting static labels, optional tabular item counts, animated
 * collapse/expand chevrons, and trailing action slots (used across Chats, Bots categories,
 * Settings, and Work).
 */
@Composable
fun ConduitSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    collapsed: Boolean? = null,
    onToggleCollapse: (() -> Unit)? = null,
    horizontalPadding: Dp = ConduitSpacing.ScreenHorizontal,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val reduceMotion = rememberReduceMotion()
    val chevronRotation by animateFloatAsState(
        targetValue = if (collapsed == true) -90f else 0f,
        animationSpec = ConduitMotion.easeSpec(reduceMotion = reduceMotion),
        label = "sectionChevron",
    )

    val rowModifier = if (onToggleCollapse != null) {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onToggleCollapse)
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .then(rowModifier)
            .settingsSearchAnchor(title, markOutset = 4.dp)
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (collapsed != null) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation),
            )
            Spacer(Modifier.width(4.dp))
        }
        // A long title gives way to the count and the trailing slot.
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = ConduitColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = ConduitColors.TextTertiary,
                    maxLines = 1,
                )
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/** Glass search field: [placeholder] while it's empty, a clear button while it isn't. */
@Composable
fun ConduitSearchField(query: String, onQuery: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val focusManager = LocalFocusManager.current
    ConduitGlassControl(modifier = modifier.fillMaxWidth(), cornerRadius = ConduitRadius.ControlCapsule) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
                cursorBrush = SolidColor(ConduitColors.Accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.weight(1f).semantics { if (query.isEmpty()) contentDescription = placeholder },
                decorationBox = { field ->
                    Box(Modifier.padding(vertical = 14.dp)) {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ConduitColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                        field()
                    }
                },
            )
            if (query.isEmpty()) {
                Spacer(Modifier.width(14.dp))
            } else {
                IconButton(onClick = { onQuery("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = tr("Clear search"), tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Subtle `0.5.dp` hairline divider inside [ConduitSettingsCard] or list rows. */
@Composable
fun ConduitHairlineDivider(
    modifier: Modifier = Modifier,
    insetStart: Dp = 58.dp,
    insetEnd: Dp = 14.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = insetStart, end = insetEnd),
        thickness = 0.5.dp,
        color = ConduitColors.Divider,
    )
}

/** Small tinted pill badge for status labels (`Connected`, `Offline`, `E2EE`, `Live`). */
@Composable
fun SettingsStatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.15f))
            .border(0.5.dp, color.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Clickable Settings row (`32.dp` `RoundedCornerShape(9.dp)`
 * tinted squircle icon badge (`14%` fill + `0.5.dp` `25%` border + `18.dp` icon), title, optional
 * subtitle, optional [statusPill] / [trailingValue], and `Icons.AutoMirrored.Rounded.KeyboardArrowRight`.
 */
@Composable
fun SettingsBadgeRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingValue: String? = null,
    iconTint: Color? = null,
    showChevron: Boolean = true,
    enabled: Boolean = true,
    statusPill: (@Composable () -> Unit)? = null,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedTint = iconTint ?: ConduitColors.Accent
    val badgeShape = RoundedCornerShape(9.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .conduitPressable(
                interactionSource = interactionSource,
                enabled = enabled,
                reduceMotion = reduceMotion,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.08f)),
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    Haptics.tap(view)
                    onClick()
                },
            )
            .settingsSearchAnchor(title)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(badgeShape)
                .background(resolvedTint.copy(alpha = 0.14f))
                .border(0.5.dp, resolvedTint.copy(alpha = 0.25f), badgeShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = resolvedTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ConduitColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (statusPill != null) {
            statusPill()
        }
        if (!trailingValue.isNullOrBlank()) {
            Text(
                text = trailingValue,
                style = MaterialTheme.typography.labelLarge,
                color = ConduitColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ConduitColors.TextTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** One boolean switch row inside [ConduitSettingsCard] with optional `32.dp` squircle icon badge. */
@Composable
fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    enabled: Boolean = true,
) {
    val view = LocalView.current
    val resolvedTint = iconTint ?: ConduitColors.Accent
    val badgeShape = RoundedCornerShape(9.dp)
    val toggleDescription = trf("Toggle %s", title)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .alpha(if (enabled) 1f else 0.48f)
            .clickable(enabled = enabled, role = Role.Switch) {
                Haptics.selection(view)
                onCheckedChange(!checked)
            }
            .settingsSearchAnchor(title)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(resolvedTint.copy(alpha = 0.14f))
                    .border(0.5.dp, resolvedTint.copy(alpha = 0.25f), badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = resolvedTint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ConduitColors.TextPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                Haptics.selection(view)
                onCheckedChange(it)
            },
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = toggleDescription },
        )
    }
}

/** Compact key-value readout row inside [ConduitSettingsCard]. */
@Composable
fun SettingsInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = ConduitColors.TextSecondary,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = ConduitColors.TextPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Translucent glass segmented bar for 2–5 mutually exclusive choices/tabs. */
@Composable
fun <T> SettingsSegmentedBar(
    options: List<T>,
    selectedOption: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    descriptionOf: ((T) -> String)? = null,
    enabled: Boolean = true,
) {
    val view = LocalView.current
    ConduitGlassControl(
        modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.48f),
        cornerRadius = ConduitRadius.ControlCapsule,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selectedOption
                val pillShape = RoundedCornerShape(18.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .background(
                            if (isSelected) ConduitColors.Accent.copy(alpha = 0.22f) else Color.Transparent,
                            pillShape,
                        )
                        .then(
                            if (isSelected) {
                                Modifier.border(0.5.dp, ConduitColors.Accent.copy(alpha = 0.45f), pillShape)
                            } else {
                                Modifier
                            },
                        )
                        .clickable(enabled = enabled, role = Role.Tab) {
                            if (!isSelected) {
                                Haptics.selection(view)
                                onSelect(option)
                            }
                        }
                        .then(
                            if (descriptionOf == null) {
                                Modifier.semantics { selected = isSelected }
                            } else {
                                Modifier.clearAndSetSemantics {
                                    selected = isSelected
                                    contentDescription = descriptionOf(option)
                                }
                            },
                        )
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Inline tinted feedback banner (error, warning, or positive confirmation). */
@Composable
fun SettingsNoticeBanner(
    message: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    isPositive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val tone = when {
        isError -> ConduitColors.Destructive
        isPositive -> ConduitColors.Success
        else -> ConduitColors.Attention
    }
    ConduitGlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        tint = tone.copy(alpha = 0.10f),
        borderColor = tone.copy(alpha = 0.35f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.Info,
                contentDescription = null,
                tint = tone,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) trailing()
        }
    }
}

/**
 * Standardized modal sheet header matching iOS `ConduitSheetHeader`: a centered `titleMedium`
 * title (up to two lines) and optional centered subtitle, clear of a trailing `44.dp`
 * frosted-glass close button (labelled `Close <title>`, as on iOS), over a `0.5.dp` hairline.
 */
@Composable
fun ConduitSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    ClampedFontScale(maxFontScale = 1.35f) {
        Column(modifier = modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 10.dp)
                    .heightIn(min = 44.dp),
            ) {
                SheetHeaderText(
                    title = title,
                    subtitle = subtitle,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = if (onDismiss != null) 52.dp else 0.dp),
                )
                if (onDismiss != null) {
                    SheetCloseButton(
                        title = title,
                        onDismiss = onDismiss,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
        }
    }
}

@Composable
private fun SheetHeaderText(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = ConduitColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SheetCloseButton(title: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    ConduitGlassControl(
        modifier = modifier
            .size(44.dp)
            .semantics { contentDescription = trf("Close %s", title) },
        cornerRadius = ConduitRadius.GlassSurface,
        onClick = onDismiss,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = null,
            tint = ConduitColors.TextPrimary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Banner shown above a cached transcript when Hermes cannot be reached. */
@Composable
fun OfflineChatBanner(
    showsCopy: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    savedAtLabel: String? = null,
    showSignIn: Boolean = false,
    onSignIn: (() -> Unit)? = null,
    title: String = if (showsCopy) tr("Showing a saved copy") else tr("Can't reach Hermes"),
    retryLabel: String = tr("Retry"),
    signInLabel: String = tr("Sign In"),
) {
    ConduitGlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = ConduitRadius.Banner,
        tint = ConduitColors.Attention.copy(alpha = 0.10f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = ConduitColors.Attention,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = ConduitColors.TextPrimary,
                )
                if (!savedAtLabel.isNullOrBlank()) {
                    Text(
                        text = savedAtLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onRetry) {
                Text(
                    text = retryLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = ConduitColors.Accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (showSignIn && onSignIn != null) {
                TextButton(onClick = onSignIn) {
                    Text(
                        text = signInLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = ConduitColors.Accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** Reusable confirmation dialog supporting destructive and standard actions. */
@Composable
fun ConfirmationDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = tr("Cancel"),
    isDestructive: Boolean = false,
) {
    val confirmColor = if (isDestructive) ConduitColors.Destructive else ConduitColors.Accent
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = ConduitColors.TextPrimary,
        textContentColor = ConduitColors.TextSecondary,
        title = {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Text(text = message, style = MaterialTheme.typography.bodySmall)
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = confirmColor),
            ) {
                Text(text = confirmLabel, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = ConduitColors.TextSecondary),
            ) {
                Text(text = dismissLabel)
            }
        },
    )
}
