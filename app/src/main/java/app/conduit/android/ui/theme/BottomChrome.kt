package app.conduit.android.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.conduit.android.data.tr
import app.conduit.android.ui.Haptics
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * The V2 shell's tabs, defining the tab order, tokens, labels, and
 * `Icons.Rounded.*` vectors.
 */
enum class V2Tab(
    val token: String,
    private val titleEn: String,
    val icon: ImageVector,
) {
    BOTS("bots", "Bots", Icons.Rounded.SmartToy),
    CHATS("chats", "Chats", Icons.Rounded.Forum),
    TASKS("tasks", "Tasks", Icons.Rounded.TaskAlt),
    PULSE("pulse", "Pulse", Icons.Rounded.Bolt),
    ARTIFACTS("artifacts", "Artifacts", Icons.Rounded.FolderOpen),
    INBOX("inbox", "Inbox", Icons.Rounded.Inbox),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
    ;

    /** Localized tab title via [tr]. */
    val title: String get() = tr(titleEn)

    /** A page made a tab: a chat opened from it is pushed over it and Back returns there. */
    val isPage: Boolean get() = this == PULSE || this == ARTIFACTS || this == INBOX

    companion object {
        /** Bots first: picking a bot and talking to it is Conduit's home. */
        val standardOrder: List<V2Tab> = listOf(BOTS, CHATS, TASKS, SETTINGS)

        /** Pages that can be pinned as tabs when turned on in Settings > Appearance. */
        val optional: List<V2Tab> = listOf(PULSE, ARTIFACTS, INBOX)

        /** Every tab in default display order: optional tabs wait before Settings. */
        val allTabs: List<V2Tab> = listOf(BOTS, CHATS, TASKS, PULSE, ARTIFACTS, INBOX, SETTINGS)

        /** Five labelled items are what fit comfortably beside the main action button on phones. */
        const val MAX_SHOWN: Int = 5

        /** Settings keeps the tab editor reachable; Chats is where deep links land. */
        val alwaysShown: Set<V2Tab> = setOf(CHATS, SETTINGS)

        fun fromToken(token: String?): V2Tab? = entries.firstOrNull { it.token == token }
    }
}

/** Dynamic mode for the trailing `56.dp` circular action button beside [V2CapsuleTabBar]. */
enum class BottomActionMode {
    VOICE,
    NEW_CHAT,
    RESUME_CALL,
}

/**
 * Height, from the window bottom, of the shell chrome floating over tab content: the capsule tab
 * bar, its action button, and the navigation bar padding beneath them. [ShellBottomChrome] measures
 * it and provides it so child tabs know exact bottom inset clearance; `0.dp` when hidden.
 */
val LocalShellBottomChrome: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }

/**
 * Bottom insets a floating bottom surface (action dock, undo bar) must clear: the shell chrome,
 * the system navigation bar, and the keyboard, whichever is tallest.
 */
@Composable
fun bottomChromeInsets(): WindowInsets {
    val chrome = LocalShellBottomChrome.current
    return WindowInsets(bottom = chrome)
        .union(WindowInsets.navigationBars)
        .union(WindowInsets.ime)
}

/**
 * Root shell container that floats [bar] over [content] aligned to [Alignment.BottomCenter],
 * animates its visibility, measures its pixel height, and provides [LocalShellBottomChrome]
 * to every descendant tab.
 */
@Composable
fun ShellBottomChrome(
    visible: Boolean,
    bar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    var barHeightPx by remember { mutableIntStateOf(0) }
    val chromeHeight = if (visible) with(density) { barHeightPx.toDp() } else 0.dp

    CompositionLocalProvider(LocalShellBottomChrome provides chromeHeight) {
        Box(modifier = modifier.fillMaxSize()) {
            content()
            AnimatedVisibility(
                visible = visible,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(
                    animationSpec = ConduitMotion.easeSpec(reduceMotion),
                    initialOffsetY = { it },
                ) + fadeIn(animationSpec = ConduitMotion.settleSpec(reduceMotion)),
                exit = slideOutVertically(
                    animationSpec = ConduitMotion.settleSpec(reduceMotion),
                    targetOffsetY = { it },
                ) + fadeOut(animationSpec = ConduitMotion.settleSpec(reduceMotion)),
            ) {
                Box(
                    modifier = Modifier.onSizeChanged { barHeightPx = it.height },
                ) {
                    bar()
                }
            }
        }
    }
}

/**
 * Floating translucent glass capsule tab bar + dynamic trailing `56.dp` circular action button
 * (`Icons.Rounded.GraphicEq` for [BottomActionMode.VOICE], `Icons.Rounded.Add` for
 * [BottomActionMode.NEW_CHAT], pulsing green `Icons.Rounded.Call` for [BottomActionMode.RESUME_CALL]).
 */
@Composable
fun V2CapsuleTabBar(
    tabs: List<V2Tab>,
    selected: V2Tab,
    actionMode: BottomActionMode,
    onSelect: (V2Tab) -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    pulseHasUnseen: Boolean = false,
    inboxHasUnread: Boolean = false,
    inboxHasCritical: Boolean = false,
    settingsHasUpdate: Boolean = false,
    showActionButton: Boolean = true,
    actionAvailable: Boolean = true,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()

    ClampedFontScale(maxFontScale = 1.35f) {
        Row(
            modifier = modifier
                .navigationBarsPadding()
                .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ConduitGlassControl(
                modifier = Modifier
                    .weight(1f)
                    .testTag("tabBar"),
                cornerRadius = ConduitRadius.TabBar,
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp)
                        .height(52.dp),
                ) {
                    val count = tabs.size.coerceAtLeast(1)
                    val slotWidth = maxWidth / count
                    val selectedIndex = tabs.indexOf(selected)
                    val indicatorOffset by animateDpAsState(
                        targetValue = slotWidth * selectedIndex.coerceAtLeast(0),
                        animationSpec = ConduitMotion.overshootSpec(reduceMotion),
                        label = "tabPillOffset",
                    )

                    if (selectedIndex >= 0) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                                .width(slotWidth)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(ConduitColors.TextPrimary.copy(alpha = 0.08f)),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .selectableGroup(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEach { tab ->
                            val isSelected = tab == selected
                            val tint = if (isSelected) ConduitColors.Accent else ConduitColors.TextSecondary
                            // Colour is never the only signal: the Inbox's dot is spoken too.
                            val spoken = when {
                                tab != V2Tab.INBOX -> null
                                inboxHasCritical -> "${tab.title}, ${tr("critical report unread")}"
                                inboxHasUnread -> "${tab.title}, ${tr("unread reports")}"
                                else -> null
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.Tab,
                                        onClick = {
                                            Haptics.selection(view)
                                            onSelect(tab)
                                        },
                                    )
                                    .then(if (spoken == null) Modifier else Modifier.semantics { contentDescription = spoken })
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        tint = tint,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    if ((tab == V2Tab.PULSE && pulseHasUnseen) || (tab == V2Tab.INBOX && (inboxHasUnread || inboxHasCritical))) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(x = 5.dp, y = (-3).dp)
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (tab == V2Tab.INBOX && inboxHasCritical) ConduitColors.Destructive else ConduitColors.Accent),
                                        )
                                    }
                                    if (tab == V2Tab.SETTINGS && settingsHasUpdate) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(x = 5.dp, y = (-3).dp)
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(ConduitColors.AuraText),
                                        )
                                    }
                                }
                                Text(
                                    text = tab.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tint,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            if (showActionButton) {
                BottomMainActionButton(
                    mode = actionMode,
                    available = actionAvailable,
                    reduceMotion = reduceMotion,
                    onClick = {
                        Haptics.tap(view)
                        onAction()
                    },
                )
            }
        }
    }
}

@Composable
private fun BottomMainActionButton(
    mode: BottomActionMode,
    available: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit,
) {
    val isDark = AppearanceSettings.isDark
    val interactionSource = remember { MutableInteractionSource() }
    val isResume = mode == BottomActionMode.RESUME_CALL
    val containerColor = if (isResume) ConduitColors.CallActiveGreen else ConduitColors.Accent
    val iconColor = if (isResume) Color.White else ConduitColors.markColorOn(containerColor)
    val label = when (mode) {
        BottomActionMode.VOICE -> tr("Voice")
        BottomActionMode.NEW_CHAT -> tr("New chat")
        BottomActionMode.RESUME_CALL -> tr("Return to call")
    }
    val icon = when (mode) {
        BottomActionMode.VOICE -> Icons.Rounded.GraphicEq
        BottomActionMode.NEW_CHAT -> Icons.Rounded.Add
        BottomActionMode.RESUME_CALL -> Icons.Rounded.Call
    }

    val pulseScale = if (isResume && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "resumeCallPulse")
        val anim by transition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.07f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "resumeCallPulseScale",
        )
        anim
    } else {
        1f
    }

    val shadowColor = Color.Black.copy(alpha = if (isDark) 0.38f else 0.14f)

    Box(
        modifier = Modifier
            .size(56.dp)
            .graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
            }
            .alpha(if (available) 1f else 0.55f)
            .conduitPressable(
                interactionSource = interactionSource,
                enabled = available,
                reduceMotion = reduceMotion,
            )
            .shadow(
                elevation = if (isDark) 8.dp else 6.dp,
                shape = CircleShape,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            )
            .clip(CircleShape)
            .background(containerColor.copy(alpha = 0.94f), CircleShape)
            .border(width = 1.dp, brush = ConduitColors.glassBorderBrush(), shape = CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = iconColor.copy(alpha = 0.18f)),
                enabled = available,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .testTag("mainActionButton"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * Conduit's 5-capsule voice waveform graphic: resting fractions `[0.34, 0.62, 0.90, 0.62, 0.34]`,
 * animating at ~15 fps when [animating] is true.
 */
@Composable
fun V2VoiceBars(
    color: Color,
    animating: Boolean,
    modifier: Modifier = Modifier,
) {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animating) {
        if (!animating) {
            phase.floatValue = 0f
            return@LaunchedEffect
        }
        val start = System.nanoTime()
        while (animating) {
            phase.floatValue = ((System.nanoTime() - start) / 1_000_000_000.0).toFloat()
            delay(66L)
        }
    }

    Canvas(modifier = modifier.size(width = 30.dp, height = 22.dp)) {
        val barWidth = 3.5.dp.toPx()
        val gap = 3.dp.toPx()
        val totalWidth = barWidth * 5 + gap * 4
        val startX = (size.width - totalWidth) / 2f
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
        val t = phase.floatValue

        VOICE_BAR_RESTING.forEachIndexed { index, rest ->
            val fraction = if (animating) {
                (rest + 0.30f * sin(t * 6.0 + index * 1.1).toFloat()).coerceIn(0.22f, 1.0f)
            } else {
                rest
            }
            val h = size.height * fraction
            val top = (size.height - h) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(startX + index * (barWidth + gap), top),
                size = Size(barWidth, h),
                cornerRadius = corner,
            )
        }
    }
}

private val VOICE_BAR_RESTING = floatArrayOf(0.34f, 0.62f, 0.90f, 0.62f, 0.34f)
