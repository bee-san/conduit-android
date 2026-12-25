package app.conduit.android.ui.work

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Announcement
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.BotWorkAction
import app.conduit.android.data.BotWorkItem
import app.conduit.android.data.BotWorkKind
import app.conduit.android.data.BotWorkLink
import app.conduit.android.data.BotWorkLook
import app.conduit.android.data.BotWorkSnapshot
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.WorkstreamBrief
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.ConduitIcons
import app.conduit.android.ui.Haptics
import app.conduit.android.ui.MarkdownContent
import app.conduit.android.ui.orbs.ConduitOrb
import app.conduit.android.ui.orbs.OrbState
import app.conduit.android.ui.tabularNumbers
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.rememberReduceMotion
import kotlinx.coroutines.launch

/** Pure filtering and presentation helpers for chat chrome workstream composables. */
object BotWorkChatChromeLogic {
    const val BOTS_HOME_PREVIEW_LIMIT: Int = 3

    enum class TitleDotTone { ORANGE, BLUE, SECONDARY }

    fun titleDotTone(snapshot: BotWorkSnapshot): TitleDotTone = when {
        snapshot.needsYouCount > 0 -> TitleDotTone.ORANGE
        snapshot.workingCount > 0 -> TitleDotTone.BLUE
        else -> TitleDotTone.SECONDARY
    }

    /** Only interrupted workstreams expose [Check first] / [Continue] in [WorkstreamBar]. */
    fun workstreamBarControls(item: BotWorkItem): List<BotWorkAction> {
        if (item.status != "interrupted") return emptyList()
        return listOf(BotWorkAction.CHECK, BotWorkAction.CONTINUE).filter { item.canAct(it) }
    }

    fun showsWorkstreamBar(item: BotWorkItem, refusal: String?): Boolean =
        workstreamBarControls(item).isNotEmpty() || !refusal.isNullOrEmpty()

    /** Active workstreams with non-empty sessionId for [ChatDeckWorkRow], `needsYou` first. */
    fun chatDeckWorkItems(snapshot: BotWorkSnapshot?): List<BotWorkItem> {
        if (snapshot == null || !snapshot.isOn) return emptyList()
        val chips = snapshot.items.filter {
            it.kind == BotWorkKind.WORKSTREAM && it.isActive && it.sessionId.isNotEmpty()
        }
        return chips.filter { it.needsYou } + chips.filter { !it.needsYou }
    }

    /** Active work items for [BotsHomeWorkSection], `needsYou` first. */
    fun botsHomeWork(snapshot: BotWorkSnapshot?): List<BotWorkItem> {
        if (snapshot == null || !snapshot.isOn) return emptyList()
        val open = snapshot.items.filter { it.isActive }
        return open.filter { it.needsYou } + open.filter { !it.needsYou }
    }

    /** The up to 3 of [botsHomeWork] that get a row. */
    fun botsHomeWorkPreview(snapshot: BotWorkSnapshot?): List<BotWorkItem> =
        botsHomeWork(snapshot).take(BOTS_HOME_PREVIEW_LIMIT)

    /** Single-line live status summary rendered by [WorkStartStatusLine]. */
    fun workStartStatusText(item: BotWorkItem): String {
        val detail = (item.doing ?: item.result.takeIf { it.isNotEmpty() }?.let(BotWorkTextRender::plainPreview))
            ?.replace('\n', ' ')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return if (detail != null) "${item.statusText} · $detail" else item.statusText
    }
}

/**
 * Title subtitle line under a Bot Chat's title: 7dp status dot (orange / blue / secondary),
 * `stripText` ("2 working · 1 needs you"), and chevron toggling the Work panel
 * (matches iOS `BotWorkTitleLine`).
 */
@Composable
fun BotWorkTitleLine(
    workStore: BotWorkStore,
    profile: String,
    isPanelOpen: Boolean,
    onTogglePanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by workStore.state.collectAsStateWithLifecycle()
    BotWorkTitleLine(
        snapshot = state.snapshot(profile),
        isPanelOpen = isPanelOpen,
        onTogglePanel = onTogglePanel,
        modifier = modifier,
    )
}

@Composable
fun BotWorkTitleLine(
    snapshot: BotWorkSnapshot?,
    isPanelOpen: Boolean,
    onTogglePanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = snapshot?.takeIf { it.isOn }?.stripText ?: return
    val view = LocalView.current
    val needsYou = snapshot.needsYouCount > 0
    val dotColor = when (BotWorkChatChromeLogic.titleDotTone(snapshot)) {
        BotWorkChatChromeLogic.TitleDotTone.ORANGE -> WorkPalette.Orange
        BotWorkChatChromeLogic.TitleDotTone.BLUE -> WorkPalette.Blue
        BotWorkChatChromeLogic.TitleDotTone.SECONDARY -> ConduitColors.TextSecondary
    }
    val textColor = if (needsYou) WorkPalette.Orange else ConduitColors.TextSecondary

    ClampedFontScale(maxFontScale = 1.35f) {
        Row(
            modifier = modifier
                .heightIn(min = 20.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    onTogglePanel()
                }
                .padding(horizontal = 2.dp, vertical = 1.dp)
                .semantics(mergeDescendants = true) { contentDescription = text },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (isPanelOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * Title subtitle line under a workstream chat's title: `"{botName}’s work · {ref} · {statusText}"`
 * with live [BotWorkGlyph]; tapping returns to the coordinating Bot Chat (matches iOS
 * `WorkstreamTitleLine`).
 */
@Composable
fun WorkstreamTitleLine(
    botName: String,
    item: BotWorkItem,
    onOpenBotChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val text = trf("%s’s work · %s · %s", botName, item.ref, item.statusText)

    ClampedFontScale(maxFontScale = 1.35f) {
        Row(
            modifier = modifier
                .heightIn(min = 20.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    onOpenBotChat()
                }
                .padding(horizontal = 2.dp, vertical = 1.dp)
                .semantics(mergeDescendants = true) { contentDescription = text },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            BotWorkGlyph(item = item, orbSize = 13.dp)
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = ConduitColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Compact floating bar over a workstream's own chat, ONLY shown when `item.status == "interrupted"`
 * (offering `Check first` / `Continue`) or when a refusal exists for `item.ref` (matches iOS
 * `WorkstreamBar`).
 */
@Composable
fun WorkstreamBar(
    workStore: BotWorkStore,
    profile: String,
    item: BotWorkItem,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    onAction: (suspend (BotWorkAction) -> Unit)? = null,
) {
    val state by workStore.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    DisposableEffect(workStore, profile) {
        onDispose { workStore.setRefusal(null, profile) }
    }

    WorkstreamBar(
        item = item,
        refusal = state.refusal(profile, ref = item.ref),
        isActing = state.isActing(item.ref, profile),
        isConnected = isConnected,
        onAction = { action ->
            scope.launch {
                if (onAction != null) {
                    onAction(action)
                } else {
                    workStore.act(profile = profile, ref = item.ref, action = action)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun WorkstreamBar(
    item: BotWorkItem,
    refusal: String?,
    isActing: Boolean,
    isConnected: Boolean,
    onAction: (BotWorkAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val controls = remember(item.status, item.actions) { BotWorkChatChromeLogic.workstreamBarControls(item) }
    if (!BotWorkChatChromeLogic.showsWorkstreamBar(item, refusal)) return

    val view = LocalView.current
    val enabled = !isActing && isConnected
    val isAccessibilityScale = LocalDensity.current.fontScale >= ACCESSIBILITY_FONT_SCALE_THRESHOLD

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (controls.isNotEmpty()) {
            ConduitGlassSurface(cornerRadius = 20.dp) {
                val statusRow: @Composable () -> Unit = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BotWorkGlyph(item = item, orbSize = 14.dp)
                        Text(
                            text = if (item.needsYou) tr("Needs you") else item.statusText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (item.needsYou) WorkPalette.Orange else ConduitColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val buttonRow: @Composable () -> Unit = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        controls.forEach { action ->
                            val title = when (action) {
                                BotWorkAction.CHECK -> tr("Check first")
                                BotWorkAction.CONTINUE -> tr("Continue")
                                else -> tr("Stop")
                            }
                            val tint = if (action == BotWorkAction.STOP) WorkPalette.Red else ConduitColors.Accent
                            Box(
                                modifier = Modifier
                                    .alpha(if (enabled) 1f else 0.45f)
                                    .clip(CircleShape)
                                    .background(tint.copy(alpha = 0.15f))
                                    .clickable(enabled = enabled, role = Role.Button) {
                                        Haptics.tap(view)
                                        onAction(action)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tint,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (isAccessibilityScale) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        statusRow()
                        buttonRow()
                    }
                } else {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        statusRow()
                        buttonRow()
                    }
                }
            }
        }

        if (!refusal.isNullOrEmpty()) {
            Text(
                text = refusal,
                style = MaterialTheme.typography.bodySmall,
                color = WorkPalette.Orange,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
    }
}

/**
 * Live status line under a `work_start` tool call in the transcript, with an optional expanded
 * `"Open %s"` CTA button (matches iOS `WorkStartStatusLine`).
 */
@Composable
fun WorkStartStatusLine(
    workStore: BotWorkStore,
    profile: String,
    ref: String,
    modifier: Modifier = Modifier,
    fallback: String? = null,
    showOpenButton: Boolean = false,
    onOpen: (() -> Unit)? = null,
) {
    val state by workStore.state.collectAsStateWithLifecycle()
    val item = state.snapshot(profile)?.items?.firstOrNull { it.ref == ref }
        ?: state.resolvedList(profile)?.items?.firstOrNull { it.ref == ref }
    WorkStartStatusLine(
        item = item,
        ref = ref,
        fallback = fallback,
        showOpenButton = showOpenButton,
        onOpen = onOpen,
        modifier = modifier,
    )
}

@Composable
fun WorkStartStatusLine(
    item: BotWorkItem?,
    modifier: Modifier = Modifier,
    ref: String? = item?.ref,
    fallback: String? = null,
    showOpenButton: Boolean = false,
    onOpen: (() -> Unit)? = null,
) {
    val view = LocalView.current
    val resolvedRef = ref ?: item?.ref

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item != null) {
            val statusLine = remember(item) { BotWorkChatChromeLogic.workStartStatusText(item) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                BotWorkGlyph(item = item, orbSize = 14.dp)
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (!fallback.isNullOrEmpty()) {
            Text(
                text = fallback,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showOpenButton && !resolvedRef.isNullOrEmpty() && onOpen != null) {
            ConduitAccentButton(
                label = trf("Open %s", resolvedRef),
                style = AccentButtonStyle.TONAL,
                onClick = {
                    Haptics.tap(view)
                    onOpen()
                },
            )
        }
    }
}

/**
 * Workstream link card rendered below a Bot Chat reply bubble for an extracted [BotWorkLink],
 * showing live status, ref, and title; tapping opens the workstream's chat
 * (matches iOS `BotWorkLinkCard`).
 */
@Composable
fun BotWorkLinkCard(
    workStore: BotWorkStore,
    link: BotWorkLink,
    profile: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by workStore.state.collectAsStateWithLifecycle()
    val item = state.snapshot(profile)?.items?.firstOrNull { it.ref == link.ref }
        ?: state.resolvedList(profile)?.items?.firstOrNull { it.ref == link.ref }
    BotWorkLinkCard(
        link = link,
        item = item,
        onOpen = onOpen,
        modifier = modifier,
    )
}

@Composable
fun BotWorkLinkCard(
    link: BotWorkLink,
    item: BotWorkItem?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val shape = RoundedCornerShape(16.dp)
    val tint = item?.let { WorkPalette.colorFor(BotWorkLook.tone(it)) } ?: ConduitColors.Accent
    val isAccessibilityScale = LocalDensity.current.fontScale >= ACCESSIBILITY_FONT_SCALE_THRESHOLD
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
            .clip(shape)
            .background(ConduitColors.overlay(0.06f), shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.10f)),
                role = Role.Button,
                onClick = {
                    Haptics.tap(view)
                    onOpen()
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            if (item != null && BotWorkLook.drawsOrb(item)) {
                ConduitOrb(
                    state = OrbState.Working,
                    displaySize = 18.dp,
                )
            } else {
                Icon(
                    imageVector = item?.let { WorkPalette.iconFor(BotWorkLook.icon(it)) }
                        ?: Icons.AutoMirrored.Rounded.CallSplit,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = link.ref,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextSecondary,
                    maxLines = 1,
                )
                Text(
                    text = item?.shownTitle ?: trf("Open %s’s chat", link.ref),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ConduitColors.TextPrimary,
                    maxLines = if (isAccessibilityScale) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            WorkStartStatusLine(item = item, ref = link.ref)
        }

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = ConduitColors.TextTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Collapsible coordinator brief / follow-up card inside a workstream's transcript:
 * `"Brief from %s"` / `"%s passes on"`, 3 lines collapsed with `"For: “%s”"` and
 * `"Show all"` / `"Show less"` toggle (matches iOS `WorkstreamBriefCard`).
 */
@Composable
fun WorkstreamBriefCard(
    brief: WorkstreamBrief,
    modifier: Modifier = Modifier,
    timestamp: String? = null,
    initialExpanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    var expanded by rememberSaveable(brief.botName, brief.body) { mutableStateOf(initialExpanded) }
    val shape = RoundedCornerShape(16.dp)
    val headerLabel = if (brief.isFollowUp) {
        trf("%s passes on", brief.botName)
    } else {
        trf("Brief from %s", brief.botName)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .clip(shape)
            .background(ConduitColors.Accent.copy(alpha = 0.07f), shape)
            .border(1.dp, ConduitColors.Accent.copy(alpha = 0.18f), shape)
            .clickable(role = Role.Button) {
                Haptics.tap(view)
                val next = !expanded
                expanded = next
                onExpandedChange?.invoke(next)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics {
                stateDescription = if (expanded) tr("Expanded") else tr("Collapsed")
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = headerLabel.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = ConduitColors.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) tr("Show less") else tr("Show all"),
                style = MaterialTheme.typography.labelMedium,
                color = ConduitColors.TextSecondary,
                maxLines = 1,
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(ConduitMotion.settleSpec(reduceMotion)) +
                expandVertically(ConduitMotion.easeSpec(reduceMotion)),
            exit = fadeOut(ConduitMotion.settleSpec(reduceMotion)) +
                shrinkVertically(ConduitMotion.easeSpec(reduceMotion)),
        ) {
            MarkdownContent(
                content = brief.body,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!expanded) {
            val preview = rememberWorkInlineMarkdown(brief.body, ConduitColors.TextPrimary)
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium,
                color = ConduitColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        brief.userWords?.takeIf { it.isNotEmpty() }?.let { words ->
            Text(
                text = trf("For: “%s”", words),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (!timestamp.isNullOrBlank()) {
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = ConduitColors.TextTertiary,
            )
        }
    }
}

/**
 * Horizontal scrollable capsule chips of active workstreams with non-empty `sessionId`,
 * `needsYou` first (matches iOS `ChatDeckWorkRow`). Renders zero height when empty.
 */
@Composable
fun ChatDeckWorkRow(
    workStore: BotWorkStore,
    profile: String,
    onOpenWorkstream: (BotWorkItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by workStore.state.collectAsStateWithLifecycle()
    val items = remember(state.snapshot(profile)) {
        BotWorkChatChromeLogic.chatDeckWorkItems(state.snapshot(profile))
    }
    ChatDeckWorkRow(
        items = items,
        onOpenWorkstream = onOpenWorkstream,
        modifier = modifier,
    )
}

@Composable
fun ChatDeckWorkRow(
    items: List<BotWorkItem>,
    onOpenWorkstream: (BotWorkItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val view = LocalView.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val title = item.shownTitle
            ConduitGlassSurface(
                cornerRadius = 20.dp,
                tint = if (item.needsYou) WorkPalette.Orange.copy(alpha = 0.08f) else Color.Transparent,
                modifier = Modifier.widthIn(max = 220.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            Haptics.tap(view)
                            onOpenWorkstream(item)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "$title, ${item.statusText}"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BotWorkGlyph(item = item, orbSize = 15.dp)
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Solo-bot layout section on Bots Home: up to 3 active work items (`needsYou` first) inside a
 * card with `"Work"` header and `"Show All"` button (matches iOS `BotsHomeWorkSection`).
 * Where it [folds], it starts folded into one line that counts the work and names the first.
 */
@Composable
fun BotsHomeWorkSection(
    workStore: BotWorkStore,
    profile: String,
    botName: String,
    onOpenOverview: () -> Unit,
    modifier: Modifier = Modifier,
    moving: Boolean = true,
    folds: Boolean = false,
) {
    val state by workStore.state.collectAsStateWithLifecycle()
    val snapshot = state.snapshot(profile)
    val items = remember(snapshot) { BotWorkChatChromeLogic.botsHomeWork(snapshot) }
    val resolvedBotName = snapshot?.botName?.takeIf { it.isNotBlank() } ?: botName
    BotsHomeWorkSection(
        botName = resolvedBotName,
        items = items,
        onOpenOverview = onOpenOverview,
        moving = moving,
        folds = folds,
        modifier = modifier,
    )
}

@Composable
fun BotsHomeWorkSection(
    botName: String,
    items: List<BotWorkItem>,
    onOpenOverview: () -> Unit,
    modifier: Modifier = Modifier,
    moving: Boolean = true,
    folds: Boolean = false,
    nowSeconds: Double = System.currentTimeMillis() / 1000.0,
) {
    if (items.isEmpty()) return
    val view = LocalView.current
    var open by rememberSaveable { mutableStateOf(false) }
    val folded = folds && !open

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (folds) {
            BotsHomeWorkFoldHeader(items, folded, onToggle = { open = !open }, onShowAll = onOpenOverview)
        } else {
            BotsHomeSectionHeader(tr("Work (workstreams)", fallback = "Work"), onShowAll = onOpenOverview)
        }
        if (folded) return@Column

        ConduitSettingsCard(
            cornerRadius = 18.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                items.take(BotWorkChatChromeLogic.BOTS_HOME_PREVIEW_LIMIT).forEachIndexed { index, item ->
                    if (index > 0) {
                        ConduitHairlineDivider(insetStart = 56.dp, insetEnd = 0.dp)
                    }
                    val subtitle = remember(item, botName) { BotWorkLook.subtitle(item, botName) }
                    val timeText = remember(item.updatedAt, nowSeconds) {
                        BotWorkLook.relativeTime(item.updatedAt, nowSeconds)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clickable(role = Role.Button) {
                                Haptics.tap(view)
                                onOpenOverview()
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BotWorkMark(item = item, moving = moving)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = item.shownTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = ConduitColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.needsYou) WorkPalette.Orange else ConduitColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (timeText.isNotEmpty()) {
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = ConduitColors.TextTertiary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The Work section's title where it folds: "Work · 3 active", over "Comparing flights and 2 more" while folded. */
@Composable
private fun BotsHomeWorkFoldHeader(items: List<BotWorkItem>, folded: Boolean, onToggle: () -> Unit, onShowAll: () -> Unit) {
    val view = LocalView.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    onToggle()
                }
                .semantics {
                    heading()
                    stateDescription = if (folded) tr("Collapsed") else tr("Expanded")
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (folded) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
            Column {
                Text(
                    text = "${tr("Work (workstreams)", fallback = "Work")} · ${trf("%s active", items.size)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = ConduitColors.TextSecondary,
                )
                if (folded) {
                    val first = items.first().shownTitle
                    Text(
                        text = if (items.size == 1) first else trf("%s and %s more", first, items.size - 1),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!folded) BotsHomeShowAll(onShowAll)
    }
}

/** A section's title on a lone bot's page, with "Show All" beside it. */
@Composable
internal fun BotsHomeSectionHeader(title: String, onShowAll: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = ConduitColors.TextSecondary,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.weight(1f))
        BotsHomeShowAll(onShowAll)
    }
}

@Composable
private fun BotsHomeShowAll(onShowAll: () -> Unit) {
    val view = LocalView.current
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button) {
                Haptics.tap(view)
                onShowAll()
            }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = tr("Show All"),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = ConduitColors.Accent,
        )
    }
}

/**
 * Header for a live workstream chat shown inside the Work panel beside a Bot Chat:
 * Back-to-list chevron, title, and Open Chat button (matches iOS `V2BesideChatPaneHeader`
 * with `inWorkPanel = true` and `BotWorkBesideChat.opening`).
 */
@Composable
fun BotWorkBesideHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenChat: (() -> Unit)? = null,
) {
    val view = LocalView.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    onBack()
                }
                .semantics { contentDescription = tr("Back") },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = null,
                tint = ConduitColors.Accent,
                modifier = Modifier.size(24.dp),
            )
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = ConduitColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )

        if (onOpenChat != null) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        Haptics.tap(view)
                        onOpenChat()
                    }
                    .semantics { contentDescription = tr("Open Chat") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = ConduitIcons.Expand,
                    contentDescription = null,
                    tint = ConduitColors.Accent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * Orange waiting banner pinned over an in-panel beside workstream chat when it waits on the user:
 * `"Waiting on you. Open Chat to answer."` (matches iOS `BotWorkBesideChat.waitingLine`).
 */
@Composable
fun BotWorkBesideBanner(
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(WorkPalette.Orange.copy(alpha = 0.12f))
            .clickable(role = Role.Button) {
                Haptics.tap(view)
                onOpenChat()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.Announcement,
            contentDescription = null,
            tint = WorkPalette.Orange,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = tr("Waiting on you. Open Chat to answer."),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = ConduitColors.TextPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}
