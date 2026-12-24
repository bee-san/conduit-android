package app.conduit.android.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import app.conduit.android.data.tr

/** Standardized bottom inset so scrollable Settings screens clear the floating V2 tab bar. */
val SettingsBottomClearance: Dp = 104.dp

/**
 * Floating translucent-chrome top bar:
 * leading `48.dp` hit target wrapping a `40.dp` frosted circular `Icons.AutoMirrored.Rounded.ArrowBack`
 * when [onBack] is supplied, left-aligned (or optional centered) `titleMedium` + `labelMedium`
 * subtitle, and optional trailing [actions] slot (e.g. [ConduitControlCapsule] or [SettingsStatusPill]).
 */
@Composable
fun ConduitTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleContent: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    backContentDescription: String = tr("Back"),
    centerTitle: Boolean = false,
    applyStatusBarsPadding: Boolean = true,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val topPaddingModifier = if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier

    ClampedFontScale(maxFontScale = 1.35f) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .then(topPaddingModifier)
                .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 6.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null) {
                navigationIcon()
                Spacer(Modifier.width(8.dp))
            } else if (onBack != null) {
                val reduceMotion = rememberReduceMotion()
                val backInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .conduitPressable(
                            interactionSource = backInteraction,
                            reduceMotion = reduceMotion,
                        )
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = backInteraction,
                            indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.12f)),
                            role = Role.Button,
                            onClick = onBack,
                        )
                        .semantics { contentDescription = backContentDescription },
                    contentAlignment = Alignment.Center,
                ) {
                    ConduitGlassControl(
                        modifier = Modifier.size(40.dp),
                        cornerRadius = 20.dp,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = ConduitColors.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = if (centerTitle) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (centerTitle) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.semantics { heading() },
                )
                if (subtitleContent != null) {
                    subtitleContent()
                } else if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = ConduitColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (centerTitle) TextAlign.Center else TextAlign.Start,
                    )
                }
            }

            if (actions != null) {
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = actions,
                )
            } else if (centerTitle && (onBack != null || navigationIcon != null)) {
                // Keep centered title visually balanced when there are no trailing actions.
                Spacer(Modifier.width(54.dp))
            }
        }
    }
}

/**
 * Frosted glass action capsule grouping compact [ConduitCapsuleIconButton] controls.
 */
@Composable
fun ConduitControlCapsule(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    ConduitGlassControl(
        modifier = modifier,
        cornerRadius = ConduitRadius.ControlCapsule,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * One icon inside [ConduitControlCapsule]: a crisp `20.dp` `Icons.Rounded.*` glyph inside a
 * `44.dp` hit target with [conduitPressable], optional active [tint], and optional `8.dp`
 * top-end status dot ([dotColor]).
 */
@Composable
fun ConduitCapsuleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    dotColor: Color? = null,
    enabled: Boolean = true,
) {
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedTint = (tint ?: ConduitColors.TextPrimary).copy(alpha = if (enabled) 1f else 0.45f)

    Box(
        modifier = modifier
            .size(44.dp)
            .conduitPressable(
                interactionSource = interactionSource,
                enabled = enabled,
                reduceMotion = reduceMotion,
            )
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.12f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(36.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = resolvedTint,
                modifier = Modifier.size(20.dp),
            )
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-3).dp, y = 4.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}

/**
 * Standalone frosted circular glass icon button (used for floating jump-to-bottom, voice stage
 * actions, dismiss buttons, and standalone header controls).
 */
@Composable
fun ConduitCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    containerTint: Color = Color.Transparent,
    prominent: Boolean = false,
    dotColor: Color? = null,
    enabled: Boolean = true,
) {
    ConduitGlassControl(
        modifier = modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics { this.contentDescription = contentDescription },
        cornerRadius = size / 2f,
        tint = containerTint,
        prominent = prominent,
        enabled = enabled,
        onClick = onClick,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint ?: LocalContentColor.current,
                modifier = Modifier.size(iconSize),
            )
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 3.dp, y = (-3).dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}

/**
 * Shared `44.dp` circular `+` button (`Icons.Rounded.Add`, `22.dp`) used for New Bot, New Group,
 * New Project, Saved Dashboards, and Workspace Add.
 */
@Composable
fun ConduitAddButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = tr("Add"),
    prominent: Boolean = false,
    tint: Color? = null,
    enabled: Boolean = true,
) {
    ConduitGlassControl(
        modifier = modifier
            .size(44.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics { this.contentDescription = contentDescription },
        cornerRadius = 22.dp,
        tint = if (prominent) (tint ?: ConduitColors.Accent) else Color.Transparent,
        prominent = prominent,
        enabled = enabled,
        onClick = onClick,
    ) {
        val iconTint = when {
            prominent -> LocalContentColor.current
            tint != null -> tint
            else -> ConduitColors.Accent
        }
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
    }
}

internal fun dropdownGlassFill(isDark: Boolean): Color =
    if (isDark) Color(0xEE161A25) else Color(0xF6FFFFFF)

private fun dropdownGlassSheenBrush(isDark: Boolean): Brush = if (isDark) {
    Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.08f),
        0.38f to Color.White.copy(alpha = 0.02f),
        1.0f to Color.Black.copy(alpha = 0.06f),
    )
} else {
    Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.45f),
        0.40f to Color.White.copy(alpha = 0.10f),
        1.0f to Color.Black.copy(alpha = 0.03f),
    )
}

/**
 * Frosted glass dropdown menu matching Conduit's floating chrome (`ConduitGlassSurface` /
 * `ConduitGlassControl`): `18.dp` continuous corners, high-contrast translucent glass fill with
 * a subtle top specular sheen, `1.dp` vertical specular rim, zero Material 3 tonal wash, and soft
 * floating shadow.
 *
 * Uses standard Material 3 [DropdownMenu] tonal frosted glass instead of cross-window
 * SurfaceFlinger blur (`Window.setBackgroundBlurRadius`), which requires a translucent dialog
 * window theme unsupported by Compose `Dialog` and produces banding/line artifacts on many OEM
 * GPUs.
 */
@Composable
fun ConduitDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 8.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(
        focusable = true,
        dismissOnBackPress = true,
        dismissOnClickOutside = true,
    ),
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = AppearanceSettings.isDark
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier
            .background(dropdownGlassSheenBrush(isDark))
            .then(modifier),
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = RoundedCornerShape(ConduitRadius.GlassSurface),
        containerColor = dropdownGlassFill(isDark),
        tonalElevation = 0.dp,
        shadowElevation = if (isDark) 10.dp else 8.dp,
        border = BorderStroke(1.dp, ConduitColors.glassBorderBrush()),
        content = content,
    )
}

/** High-contrast menu item colors tuned for [ConduitDropdownMenu] in Dark and Light modes. */
@Composable
fun conduitMenuItemColors(
    destructive: Boolean = false,
): MenuItemColors = MenuDefaults.itemColors(
    textColor = if (destructive) ConduitColors.Destructive else ConduitColors.TextPrimary,
    leadingIconColor = if (destructive) ConduitColors.Destructive else ConduitColors.TextSecondary,
    trailingIconColor = if (destructive) ConduitColors.Destructive else ConduitColors.TextSecondary,
    disabledTextColor = ConduitColors.TextPrimary.copy(alpha = 0.38f),
    disabledLeadingIconColor = ConduitColors.TextPrimary.copy(alpha = 0.38f),
    disabledTrailingIconColor = ConduitColors.TextPrimary.copy(alpha = 0.38f),
)

/**
 * Shared scaffold for Settings sub-screens: [ConduitBackdrop] + [ConduitTopBar] +
 * [ReadableContentWidth] scrollable [LazyColumn] with [conduitSoftEdgeFade]. Opened from a
 * Settings search result, it lands on that setting ([SettingsLanding]) once the page isn't [loading]
 * any more: what arrives above the setting would push it off the screen.
 */
@Composable
fun SettingsSubpageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    drifts: Boolean = false,
    glowTint: Color? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    loading: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val bottomChrome = LocalShellBottomChrome.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomClearance = maxOf(SettingsBottomClearance, bottomChrome + 24.dp, navBarBottom + 32.dp)
    val landing = remember { SettingsLanding.take() }
    LaunchedEffect(landing, loading) { if (loading) landing?.yieldToScroll(listState) else landing?.land(listState) }

    ConduitBackdrop(
        modifier = modifier,
        drifts = drifts,
        glowTint = glowTint,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ConduitTopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                actions = actions,
            )
            ReadableContentWidth(
                maxWidth = ConduitReadableWidth.SETTINGS_BASE,
                modifier = Modifier.weight(1f),
            ) {
                CompositionLocalProvider(LocalSettingsLanding provides landing) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .conduitSoftEdgeFade(top = 10.dp, bottom = 28.dp),
                        contentPadding = PaddingValues(
                            start = ConduitSpacing.ScreenHorizontal,
                            end = ConduitSpacing.ScreenHorizontal,
                            top = 6.dp,
                            bottom = bottomClearance,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }
        }
    }
}
