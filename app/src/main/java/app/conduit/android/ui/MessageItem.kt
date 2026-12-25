package app.conduit.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.Attachment
import app.conduit.android.data.MiniAppGuidance
import app.conduit.android.data.AttachmentKind
import app.conduit.android.data.AttachmentTypePolicy
import app.conduit.android.data.BotWorkCall
import app.conduit.android.data.BotWorkLink
import app.conduit.android.data.BotWorkLinks
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.BotWorkStoreState
import app.conduit.android.data.ChatCronReports
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.ChatLongReplies
import app.conduit.android.data.ChatStepSummary
import app.conduit.android.data.MarkdownPlainText
import app.conduit.android.data.ScheduledReport
import app.conduit.android.data.scheduledReport
import app.conduit.android.data.WorkstreamBrief
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.launch.ConduitSessionLink
import app.conduit.android.launch.SessionLinkBus
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.CardBoard
import app.conduit.android.proto.Cards
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.HermesNotice
import app.conduit.android.proto.Role
import app.conduit.android.ui.orbs.ConduitOrb
import app.conduit.android.ui.orbs.OrbState
import app.conduit.android.proto.ToolStep
import app.conduit.android.ui.cards.BoardFollowUps
import app.conduit.android.ui.cards.CardBoardView
import app.conduit.android.ui.cards.LiveUpdatedLine
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitChatCard
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.ui.work.BotWorkLinkCard
import app.conduit.android.ui.work.WorkStartStatusLine
import app.conduit.android.ui.work.WorkstreamBriefCard
import app.conduit.android.voice.ReadAloudController
import app.conduit.android.voice.faceOf
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.delay

/**
 * One transcript row:
 * gradient user bubble with leading gap & quote card, typography-first assistant column with
 * breathing [ConduitAgentMark], grouped [ChatStepGroupCard], inline [TapbackPickerStrip],
 * and footer speed pill + rounded action row.
 */
@Composable
fun MessageItem(
    message: ChatMessage,
    canReact: Boolean = false,
    onQuote: (String) -> Unit = {},
    onReply: (String) -> Unit = {},
    onReact: (String) -> Unit = {},
    onBranch: (String) -> Unit = {},
    onRetry: (String) -> Unit = {},
    onPinReply: (String) -> Unit = {},
    onEditAndResend: (String) -> Unit = {},
    onRetryFailedSend: (String) -> Unit = {},
    onDismissFailedSend: (String) -> Unit = {},
    /** Only the chat's last reply offers Retry. */
    canRetry: Boolean = false,
    canRemove: Boolean = false,
    onRemoveLocalNote: ((String) -> Unit)? = null,
    /** Whether this reply is pinned on this device. */
    pinned: Boolean = false,
    readPreview: (suspend (String) -> String?)? = null,
    isComplete: Boolean = true,
    /** Signs the dashboard's pictures; the platform loader when null. */
    imageLoader: coil3.ImageLoader? = null,
    /** Resolves a reply picture against the dashboard. */
    resolvePicture: (String) -> String? = { it },
    /** The dashboard's base URL, so reply pictures from other origins wait for a tap. */
    pictureBaseUrl: String? = null,
    /** A tap on any picture opens the full-screen viewer at it. */
    onOpenPicture: (String) -> Unit = {},
    /** Signs a reply video's own-origin stream; the plain client when null. */
    videoClient: okhttp3.OkHttpClient? = null,
    /** A `MEDIA:` video's host-path bytes, through the gateway picture read. */
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    /** Each live card name's last chat row (iOS `latestLiveRows`), so only the last one draws. */
    liveRows: Map<String, String> = emptyMap(),
    /** This reply's last board offers its follow-ups. */
    showsFollowUps: Boolean = false,
    /** Show reply speed: how fast this reply was written, in tokens per second. */
    replySpeed: Double? = null,
    /** Active agent's display name for assistant headers; defaults to [ChatViewModel.AGENT_NAME]. */
    agentName: String = ChatViewModel.AGENT_NAME,
    /** Active bot profile when known, used to render its avatar / starter face. */
    agentBot: BotProfile? = null,
    /** Active profile key for picture lookup when [agentBot] is not yet loaded. */
    agentProfileName: String? = null,
    /** Shared picture cache for rendering the active bot's avatar. */
    botPictures: BotPictureCache? = null,
    /** True when this transcript belongs to a canonical Bot Chat (enables work link cards & auto-linking). */
    isBotChat: Boolean = false,
    /** Reactive workstreams store for live link cards, ref auto-linking, and `work_start` status lines. */
    botWorkStore: BotWorkStore? = null,
    /** Bot profile owning this chat's workstreams; defaults to [agentProfileName]. */
    botWorkProfile: String? = null,
    /** Active dashboard id for same-dashboard link ID mending in [BotWorkLinks.resolveTarget]. */
    listDashboardId: String? = null,
    /** When the running turn began (epoch millis), for the working line's timer. */
    turnStartedAtMillis: Long? = null,
    /** Opens an extracted [BotWorkLink] card (in beside pane on wide Bot Chat, or full chat). */
    onOpenWorkstreamLink: ((BotWorkLink) -> Unit)? = null,
    /** Opens a workstream referenced by a [BotWorkCall] tool card's expanded "Open W#" button. */
    onOpenWorkCallSession: ((sessionId: String, profile: String?) -> Unit)? = null,
    /** The chat's stable identity (session id), scoping each widget card's remembered record. */
    widgetScope: String = "",
    modifier: Modifier = Modifier,
    /** Reads a scheduled report aloud on tap; null hides its speaker. */
    reportPlayer: ReadAloudController? =
        (LocalContext.current.applicationContext as? app.conduit.android.ConduitApp)?.readAloud,
) {
    when (message.role) {
        Role.User -> {
            val brief = remember(message.text, message.displayKind, message.sendFailedError) {
                if (message.displayKind == "steer" || message.sendFailedError != null) null
                else WorkstreamBrief.parseAny(message.text)
            }
            if (brief != null) {
                Column(
                    modifier = modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WorkstreamBriefCard(
                        brief = brief,
                        timestamp = formatMessageTime(message.timestamp),
                    )
                    if (message.reactions.isNotEmpty()) {
                        ReactionChips(
                            reactions = message.reactions,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            } else {
                UserBubble(
                    message = message,
                    widgetScope = widgetScope,
                    canReact = canReact,
                    pinned = pinned,
                    onQuote = onQuote,
                    onReact = onReact,
                    onEditAndResend = onEditAndResend,
                    onRetryFailedSend = onRetryFailedSend,
                    onDismissFailedSend = onDismissFailedSend,
                    readPreview = readPreview,
                    isComplete = isComplete,
                    imageLoader = imageLoader,
                    resolvePicture = resolvePicture,
                    pictureBaseUrl = pictureBaseUrl,
                    onOpenPicture = onOpenPicture,
                    videoClient = videoClient,
                    readVideoBytes = readVideoBytes,
                    downloadVideoFile = downloadVideoFile,
                    modifier = modifier,
                )
            }
        }
        Role.Assistant -> AssistantMessage(
            message = message,
            widgetScope = widgetScope,
            canReact = canReact,
            onReply = onReply,
            onReact = onReact,
            onBranch = onBranch,
            onRetry = onRetry,
            onPinReply = onPinReply,
            canRetry = canRetry,
            pinned = pinned,
            readPreview = readPreview,
            isComplete = isComplete,
            turnStartedAtMillis = turnStartedAtMillis,
            imageLoader = imageLoader,
            resolvePicture = resolvePicture,
            pictureBaseUrl = pictureBaseUrl,
            onOpenPicture = onOpenPicture,
            videoClient = videoClient,
            readVideoBytes = readVideoBytes,
            downloadVideoFile = downloadVideoFile,
            liveRows = liveRows,
            showsFollowUps = showsFollowUps,
            replySpeed = replySpeed,
            agentName = agentName,
            agentBot = agentBot,
            agentProfileName = agentProfileName,
            botPictures = botPictures,
            isBotChat = isBotChat,
            botWorkStore = botWorkStore,
            botWorkProfile = botWorkProfile ?: agentProfileName,
            listDashboardId = listDashboardId,
            onOpenWorkstreamLink = onOpenWorkstreamLink,
            onOpenWorkCallSession = onOpenWorkCallSession,
            modifier = modifier,
        )
        Role.System -> {
            val noticeLevel = HermesNotice.levelFromDisplayKind(message.displayKind)
            val report = remember(message.displayKind, message.text) {
                scheduledReport(message.displayKind, message.text)
            }
            if (report != null) {
                ScheduledReportCard(
                    message = message,
                    report = report,
                    imageLoader = imageLoader,
                    resolvePicture = resolvePicture,
                    pictureBaseUrl = pictureBaseUrl,
                    onOpenPicture = onOpenPicture,
                    onQuote = onQuote,
                    player = reportPlayer,
                    modifier = modifier,
                )
            } else if (noticeLevel != null) {
                val context = LocalContext.current
                HermesNoticeRow(
                    message = message,
                    level = noticeLevel,
                    canRemove = canRemove && onRemoveLocalNote != null,
                    onCopy = { copyMessageText(context, it, markdown = false) },
                    onRemove = { onRemoveLocalNote?.invoke(message.id) },
                    modifier = modifier,
                )
            } else if (ChatCronReports.isCronReport(message)) {
                // Only the cron_job kind collapses (display only; the #135
                // cronReports filter in ChatScreen still hides these rows
                // entirely when the setting is off). Every other system row
                // renders exactly as before.
                CronJobMessage(message = message, modifier = modifier)
            } else {
                SystemMessage(message.text, modifier)
            }
        }
        Role.Clarify, Role.InputPrompt, Role.Connection -> Unit
    }
}

/** Pure Bot Chat reply work-link extraction, ID mending, and bare-ref auto-linking helpers. */
internal object ChatWorkMessageLogic {
    data class PreparedReply(
        val prose: String,
        val links: List<BotWorkLink>,
    )

    fun knownRefsToSessionIds(state: BotWorkStoreState?, profile: String?): Map<String, String> {
        if (state == null || profile.isNullOrBlank()) return emptyMap()
        return buildMap {
            state.resolvedList(profile)?.items?.forEach { item ->
                if (item.sessionId.isNotEmpty()) put(item.ref, item.sessionId)
            }
            state.snapshot(profile)?.items?.forEach { item ->
                if (item.sessionId.isNotEmpty()) put(item.ref, item.sessionId)
            }
        }
    }

    fun prepareAssistantReply(
        text: String,
        isBotChat: Boolean,
        profile: String?,
        knownRefsToSessionIds: Map<String, String>,
        listDashboardId: String?,
    ): PreparedReply {
        if (!isBotChat || text.isEmpty()) return PreparedReply(prose = text, links = emptyList())
        val split = BotWorkLinks.split(
            original = text,
            knownRefsToSessionIds = knownRefsToSessionIds,
            listDashboard = listDashboardId,
            keptLink = { written ->
                BotWorkLinks.resolveTarget(
                    link = written,
                    knownRefsToSessionIds = knownRefsToSessionIds,
                    listDashboard = listDashboardId,
                ).url
            },
        )
        val proseBase = split?.text ?: text
        val linkedProse = if (
            proseBase.isNotEmpty() &&
            knownRefsToSessionIds.isNotEmpty() &&
            BotWorkLinks.mayNameWork(proseBase)
        ) {
            BotWorkLinks.linkingNamedRefs(proseBase) { ref ->
                val sid = knownRefsToSessionIds[ref] ?: return@linkingNamedRefs null
                BotWorkLinks.sessionUrl(
                    sessionId = sid,
                    profile = profile?.takeIf { it.isNotBlank() },
                    dashboardId = listDashboardId,
                )
            }
        } else {
            proseBase
        }
        return PreparedReply(prose = linkedProse, links = split?.links.orEmpty())
    }
}

internal fun resolveMessageAgentName(
    agentName: String,
    agentBot: BotProfile? = null,
    agentProfileName: String? = null,
): String {
    val explicit = agentName.trim()
    if (explicit.isNotEmpty() && !explicit.equals(ChatViewModel.AGENT_NAME, ignoreCase = true)) {
        return explicit
    }
    if (agentBot != null) {
        return ComposerPlaceholder.agentName(agentProfileName ?: agentBot.name, listOf(agentBot))
    }
    return explicit.ifEmpty { ChatViewModel.AGENT_NAME }
}

/**
 * `30.dp` assistant avatar with a subtle accent glow ring. While [active] and motion is enabled,
 * breathes on a `2.2 s` cosine cycle (`scale 1.0 -> 1.06`, pulsing glow halo).
 */
@Composable
internal fun ConduitAgentMark(
    name: String,
    modifier: Modifier = Modifier,
    agentBot: BotProfile? = null,
    agentProfileName: String? = null,
    botPictures: BotPictureCache? = null,
    size: Dp = 30.dp,
    active: Boolean = false,
) {
    val reduceMotion = rememberReduceMotion()
    var breathPhase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(active, reduceMotion) {
        if (!active || reduceMotion) {
            breathPhase = 0f
            return@LaunchedEffect
        }
        val start = System.nanoTime()
        while (true) {
            val elapsedSec = (System.nanoTime() - start) / 1_000_000_000.0
            breathPhase = ((1.0 - cos(2.0 * PI * (elapsedSec / 2.2))) / 2.0).toFloat()
            delay(33L)
        }
    }

    val scale = if (active && !reduceMotion) 1f + 0.06f * breathPhase else 1f
    val ringAlpha = if (active) 0.52f else 0.22f
    val haloAlpha = if (active) 0.16f + 0.24f * breathPhase else 0f
    val resolvedName = resolveMessageAgentName(name, agentBot, agentProfileName)

    Box(
        modifier = modifier.size(size + 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (haloAlpha > 0f) {
            Box(
                modifier = Modifier
                    .size(size + 6.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(ConduitColors.Accent.copy(alpha = haloAlpha)),
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .border(1.dp, ConduitColors.Accent.copy(alpha = ringAlpha), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                agentBot != null && botPictures != null -> {
                    BotPictureFace(bot = agentBot, size = size, pictures = botPictures)
                }
                agentBot != null -> {
                    BotFace(bot = agentBot, size = size)
                }
                !agentProfileName.isNullOrBlank() && botPictures != null -> {
                    NamedFace(
                        name = agentProfileName,
                        label = resolvedName,
                        size = size,
                        pictures = botPictures,
                    )
                }
                else -> {
                    InitialFace(label = resolvedName, size = size)
                }
            }
        }
    }
}

/**
 * Live turn status row: static [ConduitAgentMark], activity-mapped [ConduitOrb],
 * cross-fading status phrase, and live tabular elapsed timer.
 */
@Composable
internal fun ChatWorkingLine(
    agentName: String,
    modifier: Modifier = Modifier,
    activeToolName: String? = null,
    hasReasoning: Boolean = false,
    agentBot: BotProfile? = null,
    agentProfileName: String? = null,
    botPictures: BotPictureCache? = null,
    /** When the turn began (epoch millis), so leaving and reopening the chat keeps the count; null counts from now. */
    turnStartedAtMillis: Long? = null,
) {
    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    val started = remember(turnStartedAtMillis) { turnStartedAtMillis ?: System.currentTimeMillis() }
    var elapsedSeconds by remember(started) {
        mutableLongStateOf(((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(0L))
    }
    LaunchedEffect(started) {
        while (true) {
            elapsedSeconds = ((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    val orbState = when {
        !activeToolName.isNullOrBlank() -> ConduitOrb.stateForTool(activeToolName)
        hasReasoning -> OrbState.Composing
        else -> OrbState.Working
    }
    val phrase = when {
        !activeToolName.isNullOrBlank() -> trf("Running %s…", prettyToolName(activeToolName))
        hasReasoning -> tr("Thinking…")
        else -> tr("Working…")
    }
    val elapsedText = formatElapsed(elapsedSeconds)
    val stackVertically = density.fontScale >= 1.35f
    val resolvedName = resolveMessageAgentName(agentName, agentBot, agentProfileName)

    val nameText: @Composable () -> Unit = {
        Text(
            text = resolvedName,
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val statusRow: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ConduitOrb(state = orbState)
            AnimatedContent(
                targetState = phrase,
                transitionSpec = {
                    fadeIn(ConduitMotion.settleSpec(reduceMotion)) togetherWith
                        fadeOut(ConduitMotion.settleSpec(reduceMotion))
                },
                modifier = if (stackVertically) Modifier else Modifier.weight(1f),
                label = "workingPhrase",
            ) { currentPhrase ->
                Text(
                    text = currentPhrase,
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.WorkingOrb,
                    maxLines = if (stackVertically) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val elapsedLabel: @Composable () -> Unit = {
        Text(
            text = elapsedText,
            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
            color = ConduitColors.TextSecondary,
        )
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The orb carries the working motion now, so the avatar holds still (matches iOS ChatActivityRows).
        ConduitAgentMark(
            name = resolvedName,
            agentBot = agentBot,
            agentProfileName = agentProfileName,
            botPictures = botPictures,
            active = false,
        )
        if (stackVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                nameText()
                statusRow(Modifier)
                elapsedLabel()
            }
        } else {
            nameText()
            statusRow(Modifier.weight(1f))
            elapsedLabel()
        }
    }
}

/**
 * User bubble content:
 * leading 44.dp gap, 21.dp gradient bubble with 1.dp white@20% rim, optional steered pill,
 * quote card, attachments, and footer timestamp + Copy + MoreHoriz.
 */
@Composable
private fun UserBubble(
    message: ChatMessage,
    widgetScope: String,
    canReact: Boolean,
    pinned: Boolean,
    onQuote: (String) -> Unit,
    onReact: (String) -> Unit,
    onEditAndResend: (String) -> Unit,
    onRetryFailedSend: (String) -> Unit,
    onDismissFailedSend: (String) -> Unit,
    readPreview: (suspend (String) -> String?)?,
    isComplete: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: (String) -> String?,
    pictureBaseUrl: String? = null,
    onOpenPicture: (String) -> Unit,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var menuOpen by remember { mutableStateOf(false) }
    // A mini app request carries a guide for the agent; the bubble (and copy, quote, edit) shows only the user's words.
    val ownText = remember(message.text) { MiniAppGuidance.strippingAnnotation(message.text) }
    val reply = remember(ownText) { ReplyQuoteEnvelope.parse(ownText) }
    val displayText = reply?.message?.let(MiniAppGuidance::strippingAnnotation) ?: ownText
    val bubbleShape = RoundedCornerShape(ConduitRadius.UserBubble)
    val isSteer = message.displayKind == "steer"

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .padding(start = 44.dp, top = 4.dp, bottom = 4.dp)
                    .shadow(
                        elevation = 10.dp,
                        shape = bubbleShape,
                        ambientColor = ConduitColors.Accent.copy(alpha = 0.16f),
                        spotColor = ConduitColors.Accent.copy(alpha = 0.18f),
                    )
                    .clip(bubbleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(ConduitColors.UserBubble, ConduitColors.UserBubbleShade),
                        ),
                        shape = bubbleShape,
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.20f), bubbleShape)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            Haptics.longPress(view)
                            menuOpen = true
                        },
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 17.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    if (isSteer) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.CallSplit,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = tr("Steered"),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                        }
                    }
                    reply?.let {
                        ReplyReferenceQuoteCard(quote = it.quote)
                    }
                    if (displayText.isNotEmpty()) {
                        MarkdownContent(
                            content = displayText,
                            modifier = Modifier.width(IntrinsicSize.Max),
                            textColor = ConduitColors.OnUserBubble,
                            usesAccentSurface = true,
                            readPreview = readPreview,
                            isComplete = isComplete,
                            imageLoader = imageLoader,
                            resolvePicture = resolvePicture,
                            pictureBaseUrl = pictureBaseUrl,
                            onOpenPicture = onOpenPicture,
                            videoClient = videoClient,
                            readVideoBytes = readVideoBytes,
                            downloadVideoFile = downloadVideoFile,
                            messageKey = "$widgetScope:${message.id}:prose",
                        )
                    }
                    if (message.attachments.isNotEmpty()) {
                        UserAttachmentPreviews(
                            attachments = message.attachments,
                            imageLoader = imageLoader,
                            onOpenPicture = onOpenPicture,
                        )
                    }
                }
            }
            MessageLongPressMenu(
                expanded = menuOpen,
                role = Role.User,
                canReact = canReact,
                selectedEmoji = message.reactions.firstOrNull { it.isFromUser }?.emoji,
                onDismiss = { menuOpen = false },
                onCopy = { copyMessageText(context, displayText) },
                onQuote = { onQuote(displayText) },
                onReact = onReact,
            )
        }
        if (message.reactions.isNotEmpty()) {
            ReactionChips(
                reactions = message.reactions,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (message.sendFailedError != null) {
            FlowRow(
                modifier = Modifier.padding(end = 4.dp, top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = ConduitColors.Error, modifier = Modifier.size(16.dp))
                Text(tr("Failed to send"), style = MaterialTheme.typography.labelSmall, color = ConduitColors.Error)
                TextButton(
                    onClick = { onRetryFailedSend(message.id) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) { Text(tr("Retry"), style = MaterialTheme.typography.labelSmall, color = ConduitColors.Accent) }
                TextButton(
                    onClick = { onDismissFailedSend(message.id) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) { Text(tr("Dismiss"), style = MaterialTheme.typography.labelSmall, color = ConduitColors.TextSecondary) }
            }
        } else if (message.pending) {
            Text(
                text = tr("Sends when connected"),
                style = MaterialTheme.typography.labelSmall,
                color = ConduitColors.TextSecondary,
                modifier = Modifier.padding(end = 8.dp, top = 2.dp),
            )
        }
        MessageActionsRow(
            role = Role.User,
            timestamp = formatMessageTime(message.timestamp),
            canReact = canReact,
            mine = message.reactions.firstOrNull { it.isFromUser }?.emoji,
            onReact = {},
            onCopy = { copyMessageText(context, displayText) },
            onQuote = { onQuote(displayText) },
            onEditAndResend = { onEditAndResend(displayText) },
            pinned = pinned,
        )
    }
}

/**
 * The compact "Replying to" card at the top of a quoted user message:
 * white 3.dp bar, rounded quote icon, label, and 2-line excerpt on a white@15% rounded card.
 */
@Composable
fun ReplyReferenceQuoteCard(quote: String, modifier: Modifier = Modifier) {
    val excerpt = remember(quote) { ChatQuote.excerpt(markdown = quote) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 34.dp)
                .background(Color.White.copy(alpha = 0.72f), RoundedCornerShape(1.5.dp)),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.FormatQuote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = tr("Replying to"),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = excerpt,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Assistant typography-first full-width column with breathing mark, step group card, and footer. */
@Composable
private fun AssistantMessage(
    message: ChatMessage,
    widgetScope: String,
    turnStartedAtMillis: Long? = null,
    canReact: Boolean,
    onReply: (String) -> Unit,
    onReact: (String) -> Unit,
    onBranch: (String) -> Unit,
    onRetry: (String) -> Unit,
    onPinReply: (String) -> Unit,
    canRetry: Boolean,
    pinned: Boolean,
    readPreview: (suspend (String) -> String?)?,
    isComplete: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: (String) -> String?,
    pictureBaseUrl: String? = null,
    onOpenPicture: (String) -> Unit,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    liveRows: Map<String, String>,
    showsFollowUps: Boolean,
    replySpeed: Double?,
    agentName: String,
    agentBot: BotProfile?,
    agentProfileName: String?,
    botPictures: BotPictureCache?,
    isBotChat: Boolean,
    botWorkStore: BotWorkStore?,
    botWorkProfile: String?,
    listDashboardId: String?,
    onOpenWorkstreamLink: ((BotWorkLink) -> Unit)?,
    onOpenWorkCallSession: ((sessionId: String, profile: String?) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val readAloud = (context.applicationContext as app.conduit.android.ConduitApp).readAloud
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val workState = botWorkStore?.state?.collectAsStateWithLifecycle()?.value
    val view = LocalView.current
    var menuOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember(message.id) { mutableStateOf(false) }
    var replyExpanded by remember(message.id) { mutableStateOf(false) }
    val knownRefs = remember(workState, botWorkProfile) {
        ChatWorkMessageLogic.knownRefsToSessionIds(workState, botWorkProfile)
    }
    val preparedReply = remember(message.text, isBotChat, botWorkProfile, knownRefs, listDashboardId) {
        ChatWorkMessageLogic.prepareAssistantReply(
            text = message.text,
            isBotChat = isBotChat,
            profile = botWorkProfile,
            knownRefsToSessionIds = knownRefs,
            listDashboardId = listDashboardId,
        )
    }
    val proseForDisplay = preparedReply.prose
    val workLinks = preparedReply.links
    val collapses = ChatLongReplies.shouldCollapse(
        proseForDisplay,
        device.collapseLongReplies,
        device.longReplyLines,
    )
    val shownReply = if (collapses && !replyExpanded) {
        ChatLongReplies.firstLines(proseForDisplay, device.longReplyLines)
    } else {
        proseForDisplay
    }
    val hasVisibleReply = proseForDisplay.isNotEmpty() || workLinks.isNotEmpty()
    val mine = message.reactions.firstOrNull { it.isFromUser }?.emoji
    val parsedTools = remember(message.id, message.tools) {
        message.tools.map { tool -> tool to Cards.boardFor(tool) }
    }
    val boards = parsedTools.mapNotNull { it.second }
    val stepTools = parsedTools.filter { it.second == null }.map { it.first }
    val resolvedName = resolveMessageAgentName(agentName, agentBot, agentProfileName)
    val isStreaming = !isComplete

    // Group reasoning and tool steps into one collapsible ChatStepGroupCard.
    val stepItems = remember(message.id, message.reasoning, stepTools, device.stepSummary, isStreaming) {
        buildList {
            message.reasoning?.takeIf { it.isNotBlank() }?.let { reasoning ->
                add(
                    ChatStepEntry.Reasoning(
                        label = "${message.id}:thinking",
                        content = reasoning,
                        isLive = isStreaming && message.text.isEmpty() && stepTools.none { !it.done },
                    ),
                )
            }
            if (stepTools.isNotEmpty() && device.stepSummary != ChatStepSummary.Hidden) {
                stepTools.forEachIndexed { index, tool ->
                    add(
                        ChatStepEntry.Tool(
                            label = "${message.id}:tool:${tool.id ?: "$index:${tool.name}"}",
                            tool = tool,
                        ),
                    )
                }
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            Haptics.longPress(view)
                            menuOpen = true
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isStreaming && message.text.isEmpty()) {
                    val runningTool = stepTools.lastOrNull { !it.done }
                    ChatWorkingLine(
                        agentName = resolvedName,
                        activeToolName = runningTool?.name,
                        hasReasoning = !message.reasoning.isNullOrBlank(),
                        agentBot = agentBot,
                        agentProfileName = agentProfileName,
                        botPictures = botPictures,
                        turnStartedAtMillis = turnStartedAtMillis,
                    )
                } else if (hasVisibleReply) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ConduitAgentMark(
                            name = resolvedName,
                            agentBot = agentBot,
                            agentProfileName = agentProfileName,
                            botPictures = botPictures,
                            active = false,
                        )
                        Text(
                            text = resolvedName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = ConduitColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isStreaming) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(ConduitColors.WorkingOrb.copy(alpha = 0.13f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                ConduitOrb(
                                    state = OrbState.Working,
                                    displaySize = 14.dp,
                                )
                                Text(
                                    text = tr("Responding"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ConduitColors.WorkingOrb,
                                )
                            }
                        } else {
                            Text(
                                text = formatMessageTime(message.timestamp),
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                color = ConduitColors.TextTertiary,
                            )
                            if (pinned) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = tr("Pinned reply"),
                                    tint = ConduitColors.Accent,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }

                if (stepItems.isNotEmpty()) {
                    ChatStepGroupCard(
                        steps = stepItems,
                        initiallyExpandedTools = device.stepSummary == ChatStepSummary.Detailed,
                        botWorkStore = botWorkStore,
                        botWorkProfile = botWorkProfile,
                        onOpenWorkCallSession = onOpenWorkCallSession,
                    )
                }

                if (proseForDisplay.isNotEmpty()) {
                    MarkdownContent(
                        content = shownReply,
                        modifier = Modifier.fillMaxWidth(),
                        readPreview = readPreview,
                        isComplete = isComplete,
                        imageLoader = imageLoader,
                        resolvePicture = resolvePicture,
                        pictureBaseUrl = pictureBaseUrl,
                        onOpenPicture = onOpenPicture,
                        videoClient = videoClient,
                        readVideoBytes = readVideoBytes,
                        downloadVideoFile = downloadVideoFile,
                        messageKey = "$widgetScope:${message.id}:prose",
                        allowMiniApps = true,
                        allowFileCards = true,
                        miniAppProfile = agentProfileName,
                        cutOff = proseForDisplay.substring(shownReply.length).removePrefix("\n"),
                    )
                    if (collapses) {
                        TextButton(onClick = { replyExpanded = !replyExpanded }) {
                            Text(tr(if (replyExpanded) "Show less" else "Show more"), fontSize = 13.sp)
                        }
                    }
                }

                if (workLinks.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        workLinks.forEach { written ->
                            val linkProfile = written.profile ?: botWorkProfile.orEmpty()
                            val openLink: () -> Unit = {
                                val targetKnown = ChatWorkMessageLogic.knownRefsToSessionIds(
                                    workState,
                                    linkProfile.ifBlank { botWorkProfile },
                                )
                                val resolved = BotWorkLinks.resolveTarget(
                                    link = written,
                                    knownRefsToSessionIds = targetKnown,
                                    listDashboard = listDashboardId,
                                )
                                if (onOpenWorkstreamLink != null) {
                                    onOpenWorkstreamLink(resolved)
                                } else {
                                    SessionLinkBus.set(
                                        ConduitSessionLink(
                                            sessionId = resolved.sessionId,
                                            profile = resolved.profile ?: linkProfile.takeIf { it.isNotBlank() },
                                        ),
                                    )
                                }
                            }
                            if (botWorkStore != null && linkProfile.isNotBlank()) {
                                BotWorkLinkCard(
                                    workStore = botWorkStore,
                                    link = written,
                                    profile = linkProfile,
                                    onOpen = openLink,
                                )
                            } else {
                                BotWorkLinkCard(
                                    link = written,
                                    item = null,
                                    onOpen = openLink,
                                )
                            }
                        }
                    }
                }

                if (boards.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        boards.forEachIndexed { index, board ->
                            AssistantCardBoard(
                                board = board,
                                rowId = message.id,
                                widgetKey = "$widgetScope:${message.id}:board:$index",
                                liveRows = liveRows,
                                readPreview = readPreview,
                                isComplete = isComplete,
                                imageLoader = imageLoader,
                                resolvePicture = resolvePicture,
                                pictureBaseUrl = pictureBaseUrl,
                                onOpenPicture = onOpenPicture,
                                videoClient = videoClient,
                                readVideoBytes = readVideoBytes,
                                downloadVideoFile = downloadVideoFile,
                                miniAppProfile = agentProfileName,
                            )
                        }
                        if (showsFollowUps) BoardFollowUps(boards.last().followUps)
                    }
                }
            }
            MessageLongPressMenu(
                expanded = menuOpen,
                role = Role.Assistant,
                canReact = canReact,
                selectedEmoji = mine,
                onDismiss = { menuOpen = false },
                onCopy = { copyMessageText(context, message.text) },
                onQuote = { onReply(message.text) },
                onReact = onReact,
            )
        }

        if (message.reactions.isNotEmpty()) {
            ReactionChips(
                reactions = message.reactions,
                onTap = if (canReact) ({ Haptics.tap(view); pickerOpen = !pickerOpen }) else null,
            )
        }

        AnimatedVisibility(visible = pickerOpen && canReact) {
            TapbackPickerStrip(selected = mine) { emoji ->
                Haptics.tap(view)
                pickerOpen = false
                onReact(emoji)
            }
        }

        if (message.text.isNotEmpty() && isComplete) {
            MessageActionsRow(
                role = Role.Assistant,
                timestamp = formatMessageTime(message.timestamp),
                canReact = canReact,
                mine = mine,
                onReact = {
                    Haptics.tap(view)
                    pickerOpen = !pickerOpen
                },
                onCopy = { copyMessageText(context, message.text) },
                onQuote = { onReply(message.text) },
                onBranch = { onBranch(message.id) },
                onRetry = { onRetry(message.id) },
                onPinReply = { onPinReply(message.id) },
                canRetry = canRetry,
                pinned = pinned,
                readAloud = readAloud.faceOf(message.id),
                onReadAloud = {
                    if (readAloud.isPaused && readAloud.isActive(message.id)) readAloud.togglePause()
                    else readAloud.toggle(message.id, message.text)
                },
                replySpeed = replySpeed,
                tapbackOpen = pickerOpen,
            )
        }
    }
}

private sealed interface ChatStepEntry {
    val label: String

    data class Reasoning(
        override val label: String,
        val content: String,
        val isLive: Boolean,
    ) : ChatStepEntry

    data class Tool(
        override val label: String,
        val tool: ToolStep,
    ) : ChatStepEntry
}

/**
 * Grouped reasoning + tool step card:
 * `ConduitChatCard(cornerRadius = 22.dp)`, `0.5.dp` dividers inset `51.dp`, `26.dp` tinted
 * category icon discs, tabular status, and streaming-safe `remember(label, initiallyExpanded)`.
 */
@Composable
private fun ChatStepGroupCard(
    steps: List<ChatStepEntry>,
    initiallyExpandedTools: Boolean,
    modifier: Modifier = Modifier,
    botWorkStore: BotWorkStore? = null,
    botWorkProfile: String? = null,
    onOpenWorkCallSession: ((sessionId: String, profile: String?) -> Unit)? = null,
) {
    if (steps.isEmpty()) return
    ConduitChatCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = ConduitRadius.ChatCard,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            steps.forEachIndexed { idx, step ->
                if (idx > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 51.dp),
                        thickness = 0.5.dp,
                        color = ConduitColors.Divider,
                    )
                }
                val initiallyExpanded = when (step) {
                    is ChatStepEntry.Reasoning -> false
                    is ChatStepEntry.Tool -> initiallyExpandedTools
                }
                ChatStepRow(
                    step = step,
                    initiallyExpanded = initiallyExpanded,
                    botWorkStore = botWorkStore,
                    botWorkProfile = botWorkProfile,
                    onOpenWorkCallSession = onOpenWorkCallSession,
                )
            }
        }
    }
}

@Composable
private fun ChatStepRow(
    step: ChatStepEntry,
    initiallyExpanded: Boolean,
    botWorkStore: BotWorkStore? = null,
    botWorkProfile: String? = null,
    onOpenWorkCallSession: ((sessionId: String, profile: String?) -> Unit)? = null,
) {
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val label = step.label
    var expanded by remember(label, initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = ConduitMotion.easeSpec(reduceMotion),
        label = "stepChevronRotation",
    )

    val workCall = remember(step) {
        if (step is ChatStepEntry.Tool) {
            BotWorkCall.parse(step.tool.name, step.tool.input, step.tool.output)
        } else {
            null
        }
    }

    val isRunning: Boolean
    val title: String
    val subtitle: String?
    val icon: ImageVector
    val tint: Color
    val detailInput: String?
    val detailOutput: String?

    when (step) {
        is ChatStepEntry.Reasoning -> {
            isRunning = step.isLive
            title = if (step.isLive) tr("Thinking…") else tr("Thought process")
            subtitle = trf("%s chars", step.content.length)
            icon = Icons.Rounded.Psychology
            tint = ConduitColors.Scheduled
            detailInput = null
            detailOutput = step.content
        }
        is ChatStepEntry.Tool -> {
            val visual = if (workCall != null) {
                Icons.AutoMirrored.Rounded.CallSplit to ConduitColors.Accent
            } else {
                toolCategoryVisual(step.tool.name)
            }
            isRunning = !step.tool.done
            title = workCall?.title(running = isRunning) ?: prettyToolName(step.tool.name)
            subtitle = if (isRunning) tr("Running") else tr("Done")
            icon = visual.first
            tint = visual.second
            detailInput = step.tool.input?.takeIf { it.isNotBlank() }
            detailOutput = step.tool.output?.takeIf { it.isNotBlank() }
        }
    }

    val workSessionId = workCall?.sessionId?.takeIf { it.isNotBlank() }
    val workRef = workCall?.ref?.takeIf { it.isNotBlank() }
    val workProfile = workCall?.profile?.takeIf { it.isNotBlank() } ?: botWorkProfile.orEmpty()
    val hasWorkOpenCta = workSessionId != null && workRef != null
    val hasDetail = detailInput != null || detailOutput != null || hasWorkOpenCta
    val showCollapsedWorkStartStatus =
        !expanded &&
            !isRunning &&
            workCall?.tool == BotWorkCall.Tool.Start &&
            workRef != null &&
            botWorkStore != null &&
            workProfile.isNotBlank()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (hasDetail) {
                        Modifier.clickable(role = SemanticsRole.Button) {
                            Haptics.tap(view)
                            expanded = !expanded
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = tint,
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showCollapsedWorkStartStatus) {
                    WorkStartStatusLine(
                        workStore = botWorkStore,
                        profile = workProfile,
                        ref = workRef,
                        fallback = workCall.text,
                    )
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = if (isRunning) ConduitColors.Accent else ConduitColors.TextTertiary,
                )
            }
            if (hasDetail) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) tr("Collapse") else tr("Expand"),
                    tint = ConduitColors.TextTertiary,
                    modifier = Modifier
                        .size(17.dp)
                        .rotate(chevronRotation),
                )
            }
        }

        AnimatedVisibility(visible = expanded && hasDetail) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 51.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasWorkOpenCta) {
                    val openWorkSession: () -> Unit = {
                        if (onOpenWorkCallSession != null) {
                            onOpenWorkCallSession(workSessionId, workProfile.takeIf { it.isNotBlank() })
                        } else {
                            SessionLinkBus.set(
                                ConduitSessionLink(
                                    sessionId = workSessionId,
                                    profile = workProfile.takeIf { it.isNotBlank() },
                                ),
                            )
                        }
                    }
                    if (workCall.tool == BotWorkCall.Tool.Start && botWorkStore != null && workProfile.isNotBlank()) {
                        WorkStartStatusLine(
                            workStore = botWorkStore,
                            profile = workProfile,
                            ref = workRef,
                            fallback = workCall.text,
                            showOpenButton = true,
                            onOpen = openWorkSession,
                        )
                    } else {
                        ConduitAccentButton(
                            label = trf("Open %s", workRef),
                            style = AccentButtonStyle.TONAL,
                            onClick = {
                                Haptics.tap(view)
                                openWorkSession()
                            },
                        )
                    }
                }
                detailInput?.let { input ->
                    Text(
                        text = input.lineSequence().take(12).joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp * device.textSize.scale,
                        lineHeight = 17.sp * device.textSize.scale,
                        color = ConduitColors.TextSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ConduitColors.TextPrimary.copy(alpha = 0.04f))
                            .padding(8.dp),
                    )
                }
                detailOutput?.let { output ->
                    SelectionContainer {
                        val isReasoning = step is ChatStepEntry.Reasoning
                        Text(
                            text = output.lineSequence().take(24).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (isReasoning) device.fontStyle.fontFamily() else FontFamily.Monospace,
                            fontWeight = if (isReasoning) device.fontStyle.bodyFontWeight() else null,
                            fontSize = (if (isReasoning) 13.sp else 12.sp) * device.textSize.scale,
                            lineHeight = (if (isReasoning) 18.sp else 17.sp) * device.textSize.scale,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                }
            }
        }
    }
}

private fun toolCategoryVisual(rawName: String): Pair<ImageVector, Color> {
    val name = rawName.lowercase(Locale.ROOT)
    return when {
        name.contains("terminal") || name.contains("shell") || name.contains("bash") || name.contains("exec") ->
            Icons.Rounded.Terminal to ConduitColors.Success
        name.contains("code") || name.contains("python") || name.contains("script") ->
            Icons.Rounded.Code to ConduitColors.Success
        name.contains("file") || name.contains("read") || name.contains("write") || name.contains("patch") || name.contains("dir") ->
            Icons.Rounded.FolderOpen to ConduitColors.Accent
        name.contains("browser") || name.contains("navigate") ->
            Icons.Rounded.Web to ConduitColors.Aura
        name.contains("web") || name.contains("fetch") || name.contains("search") || name.contains("http") ->
            Icons.Rounded.Language to ConduitColors.Aura
        name.contains("delegate") || name.contains("agent") || name.contains("team") ->
            Icons.Rounded.Group to ConduitColors.Accent
        name.contains("memory") || name.contains("recall") || name.contains("session_search") ->
            Icons.Rounded.Memory to ConduitColors.Scheduled
        name.contains("image") || name.contains("vision") || name.contains("photo") ->
            Icons.Rounded.Image to ConduitColors.Voice
        name.contains("audio") || name.contains("tts") || name.contains("voice") || name.contains("speech") ->
            Icons.Rounded.GraphicEq to ConduitColors.Voice
        name.contains("todo") || name.contains("plan") || name.contains("task") ->
            Icons.Rounded.TaskAlt to ConduitColors.Accent
        name.contains("cron") || name.contains("schedule") || name.contains("timer") ->
            Icons.Rounded.Schedule to ConduitColors.Scheduled
        name.contains("message") || name.contains("send") || name.contains("notify") ->
            Icons.AutoMirrored.Rounded.Send to ConduitColors.Accent
        name.contains("skill") ->
            Icons.Rounded.AutoAwesome to ConduitColors.Accent
        name.contains("mcp") || name.contains("connect") ->
            Icons.Rounded.Hub to ConduitColors.Aura
        name.contains("phone") || name.contains("call") ->
            Icons.Rounded.PhoneAndroid to ConduitColors.Accent
        name.contains("home") || name.contains("ha_") ->
            Icons.Rounded.Home to ConduitColors.Attention
        else -> Icons.Rounded.Build to ConduitColors.TextSecondary
    }
}

private fun copyMessageText(context: android.content.Context, text: String, markdown: Boolean = true) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val plain = if (markdown) MarkdownPlainText.forCopy(text) else text
    clipboard?.setPrimaryClip(ClipData.newPlainText("Message", plain))
}

private fun prettyToolName(raw: String): String = raw
    .replace('_', ' ')
    .replace('-', ' ')
    .trim()
    .replaceFirstChar { it.uppercase() }

private fun formatElapsed(totalSeconds: Long): String {
    val m = totalSeconds / 60L
    val s = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", m, s)
}

/**
 * One board inside an assistant row: its cards where Hermes could draw them,
 * the plugin's Markdown where it couldn't, and "Updated below" where a later live card replaced it.
 */
@Composable
private fun AssistantCardBoard(
    board: CardBoard,
    rowId: String,
    widgetKey: String,
    liveRows: Map<String, String>,
    readPreview: (suspend (String) -> String?)?,
    isComplete: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: (String) -> String?,
    pictureBaseUrl: String? = null,
    onOpenPicture: (String) -> Unit,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    miniAppProfile: String? = null,
) {
    val markdown = board.markdown
    if (board.cards.isEmpty() && markdown != null) {
        MarkdownContent(
            content = markdown,
            modifier = Modifier.fillMaxWidth(),
            readPreview = readPreview,
            isComplete = isComplete,
            imageLoader = imageLoader,
            resolvePicture = resolvePicture,
            pictureBaseUrl = pictureBaseUrl,
            onOpenPicture = onOpenPicture,
            videoClient = videoClient,
            readVideoBytes = readVideoBytes,
            downloadVideoFile = downloadVideoFile,
            messageKey = widgetKey,
            allowMiniApps = true,
            allowFileCards = true,
            miniAppProfile = miniAppProfile,
        )
        return
    }
    val current = Cards.current(board.cards, rowId, liveRows)
    if (current.isEmpty()) {
        LiveUpdatedLine(board.cards.firstOrNull()?.title)
    } else {
        CardBoardView(cards = current, tabs = board.tabs, feet = board.feet)
    }
}

@Composable
private fun SystemMessage(text: String, modifier: Modifier = Modifier) {
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = device.fontStyle.fontFamily(),
            fontWeight = device.fontStyle.bodyFontWeight(),
            fontSize = MaterialTheme.typography.bodySmall.fontSize * device.textSize.scale,
        ),
        color = ConduitColors.TextSecondary,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

/** A finished scheduled report: job name, time and a preview that opens to the full Markdown. */
@Composable
private fun ScheduledReportCard(
    message: ChatMessage,
    report: ScheduledReport,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: (String) -> String?,
    pictureBaseUrl: String?,
    onOpenPicture: (String) -> Unit,
    onQuote: (String) -> Unit,
    player: ReadAloudController?,
    modifier: Modifier = Modifier,
) {
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    var expandedOverride by rememberSaveable(message.id) { mutableStateOf<Boolean?>(null) }
    val expanded = expandedOverride ?: device.openReportsInFull
    val expansionState = if (expanded) tr("Expanded") else tr("Collapsed")
    @Composable
    fun scaled(style: TextStyle) = style.copy(
        fontFamily = device.fontStyle.fontFamily(),
        fontSize = style.fontSize * device.textSize.scale,
    )
    ConduitChatCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = ConduitColors.Scheduled,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = report.name,
                    style = scaled(MaterialTheme.typography.titleSmall),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val time = message.timestamp?.let { " · " + formatMessageTime(it) }.orEmpty()
            Text(
                text = tr("Scheduled job report") + time,
                style = scaled(MaterialTheme.typography.bodySmall),
                color = ConduitColors.TextSecondary,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            if (expanded) {
                MarkdownContent(
                    content = report.body,
                    imageLoader = imageLoader,
                    resolvePicture = resolvePicture,
                    pictureBaseUrl = pictureBaseUrl,
                    onOpenPicture = onOpenPicture,
                    allowFileCards = true,
                )
            } else {
                Text(
                    text = remember(report) { report.preview },
                    style = scaled(MaterialTheme.typography.bodyMedium)
                        .copy(fontWeight = device.fontStyle.bodyFontWeight()),
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { expandedOverride = !expanded },
                    modifier = Modifier.semantics { stateDescription = expansionState },
                ) {
                    Text(tr(if (expanded) "Show less" else "Show all"))
                }
                TextButton(onClick = { onQuote(report.quote) }) { Text(tr("Quote")) }
                if (player != null) {
                    ReadAloudButton(player.faceOf(message.id)) {
                        if (player.isPaused && player.isActive(message.id)) player.togglePause()
                        else player.toggle(message.id, report.body)
                    }
                }
            }
        }
    }
}

/**
 * A `cron_job` system row collapsed by default: a compact header
 * (schedule glyph, the short label from [ChatCronReports.headerLabel],
 * chevron) that taps open to the full row text, rendered exactly as
 * [SystemMessage] renders every other system row. Display only — the
 * expansion lives in saveable UI state keyed by message id (rotation
 * keeps it; nothing is written to the offline cache), and the
 * `cronReports` setting still hides these rows entirely when off.
 */
@Composable
private fun CronJobMessage(message: ChatMessage, modifier: Modifier = Modifier) {
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    var expanded by rememberSaveable(message.id) { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = ConduitMotion.easeSpec(reduceMotion),
        label = "cronJobChevronRotation",
    )
    val label = ChatCronReports.headerLabel(message.text, tr("Cron job"))

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = SemanticsRole.Button) {
                    Haptics.tap(view)
                    expanded = !expanded
                }
                .defaultMinSize(minHeight = 48.dp)
                .padding(vertical = 6.dp)
                .semantics(mergeDescendants = true) {
                    stateDescription = if (expanded) tr("Expanded") else tr("Collapsed")
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = ConduitColors.Scheduled,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = device.fontStyle.fontFamily(),
                    fontWeight = device.fontStyle.bodyFontWeight(),
                    fontSize = MaterialTheme.typography.bodySmall.fontSize * device.textSize.scale,
                ),
                color = ConduitColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) tr("Collapse cron job") else tr("Expand cron job"),
                tint = ConduitColors.TextTertiary,
                modifier = Modifier
                    .size(17.dp)
                    .rotate(chevronRotation),
            )
        }
        if (expanded) {
            SystemMessage(message.text)
        }
    }
}

@Composable
private fun formatMessageTime(timestamp: Double?): String {
    val context = LocalContext.current
    val epochMs = remember(timestamp) {
        timestamp?.let { (if (it > 1e12) it else it * 1000).toLong() } ?: System.currentTimeMillis()
    }
    return DateFormat.getTimeFormat(context).format(Date(epochMs))
}

@Composable
private fun UserAttachmentPreviews(
    attachments: List<Attachment>,
    imageLoader: coil3.ImageLoader?,
    onOpenPicture: (String) -> Unit,
) {
    val pictures = attachments.filter { it.kind == AttachmentKind.Image }
    Column(
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (pictures.size > 1) {
            PictureMosaic(
                pictures = pictures,
                imageLoader = imageLoader,
                onOpenPicture = onOpenPicture,
            )
        }
        attachments.forEach { attachment ->
            if (attachment.kind == AttachmentKind.Image) {
                if (pictures.size == 1) {
                    UserPicturePreview(
                        attachment = attachment,
                        imageLoader = imageLoader,
                        onOpenPicture = onOpenPicture,
                    )
                }
            } else if (attachment.kind == AttachmentKind.Video) {
                // A sent video plays where its row sat, through the same
                // inline player as reply videos (its uri is a file:// URL).
                InlineVideoPlayer(
                    url = attachment.uri,
                    label = attachment.displayName,
                    usesAccentSurface = true,
                )
            } else {
                UserDocumentPreview(attachment)
            }
        }
    }
}

@Composable
private fun PictureMosaic(
    pictures: List<Attachment>,
    imageLoader: coil3.ImageLoader?,
    onOpenPicture: (String) -> Unit,
) {
    val shown = PictureGridLayout.shownCount(pictures.size)
    val more = PictureGridLayout.moreCount(pictures.size)
    BoxWithConstraints(modifier = Modifier.widthIn(max = PictureGridLayout.MAX_WIDTH.dp)) {
        val plan = remember(maxWidth, shown) { PictureGridLayout.plan(shown, maxWidth.value) }
        Box(
            modifier = Modifier
                .size(plan.width.dp, plan.height.dp)
                .clip(RoundedCornerShape(PictureGridLayout.CORNER.dp)),
        ) {
            plan.tiles.forEachIndexed { index, tile ->
                PictureTile(
                    attachment = pictures[index],
                    more = if (index == plan.tiles.lastIndex) more else null,
                    imageLoader = imageLoader,
                    onOpenPicture = onOpenPicture,
                    modifier = Modifier
                        .offset(tile.x.dp, tile.y.dp)
                        .size(tile.width.dp, tile.height.dp),
                )
            }
        }
    }
}

@Composable
private fun PictureTile(
    attachment: Attachment,
    more: Int?,
    imageLoader: coil3.ImageLoader?,
    onOpenPicture: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileShape = RoundedCornerShape(PictureGridLayout.TILE_CORNER.dp)
    var state by remember(attachment.uri) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    Box(
        modifier = modifier
            .clip(tileShape)
            .border(1.dp, Color.White.copy(alpha = AttachmentPictureLayout.RIM_ALPHA), tileShape)
            .clickable { onOpenPicture(attachment.uri) },
        contentAlignment = Alignment.Center,
    ) {
        PictureTilePlaceholder(
            state = when {
                attachment.uri.isEmpty() -> PictureState.Attached
                state is AsyncImagePainter.State.Error -> PictureState.Unavailable
                state is AsyncImagePainter.State.Success -> PictureState.Loaded
                else -> PictureState.Loading
            },
        )
        if (attachment.uri.isNotEmpty()) {
            AsyncImage(
                model = attachment.uri,
                contentDescription = attachment.displayName,
                imageLoader = imageLoader ?: SingletonImageLoader.get(LocalContext.current),
                contentScale = ContentScale.Crop,
                onState = { state = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (more != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = PictureGridLayout.BADGE_ALPHA), tileShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+$more",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private enum class PictureState { Loading, Loaded, Unavailable, Attached }

@Composable
private fun PictureTilePlaceholder(state: PictureState) {
    if (state == PictureState.Loaded) return
    Box(
        modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center,
    ) {
        if (state == PictureState.Loading) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.dp,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Icon(
                imageVector = if (state == PictureState.Unavailable) Icons.Rounded.BrokenImage else Icons.Rounded.Image,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun UserPicturePreview(
    attachment: Attachment,
    imageLoader: coil3.ImageLoader?,
    onOpenPicture: (String) -> Unit,
) {
    var intrinsic by remember(attachment.uri) { mutableStateOf(Size.Zero) }
    val height = if (intrinsic.width > 0f && intrinsic.height > 0f) {
        AttachmentPictureLayout.previewHeight(intrinsic.width, intrinsic.height)
    } else {
        AttachmentPictureLayout.previewHeight()
    }
    val shape = RoundedCornerShape(AttachmentPictureLayout.CORNER.dp)
    val modifier = Modifier
        .size(AttachmentPictureLayout.WIDTH.dp, height.dp)
        .clip(shape)
        .border(1.dp, Color.White.copy(alpha = AttachmentPictureLayout.RIM_ALPHA), shape)
        .clickable { onOpenPicture(attachment.uri) }
    if (attachment.uri.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            PictureChip(PictureState.Attached)
        }
        return
    }
    SubcomposeAsyncImage(
        model = attachment.uri,
        contentDescription = attachment.displayName,
        imageLoader = imageLoader ?: SingletonImageLoader.get(LocalContext.current),
        modifier = modifier,
        contentScale = ContentScale.Crop,
        onSuccess = { state -> intrinsic = state.painter.intrinsicSize },
        loading = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PictureChip(PictureState.Loading)
            }
        },
        error = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PictureChip(PictureState.Unavailable)
            }
        },
    )
}

@Composable
private fun PictureChip(state: PictureState) {
    Row(
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.13f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state == PictureState.Loading) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 1.5.dp,
                modifier = Modifier.size(12.dp),
            )
        } else {
            Icon(
                imageVector = if (state == PictureState.Unavailable) Icons.Rounded.BrokenImage else Icons.Rounded.Image,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = when (state) {
                PictureState.Loading -> tr("Loading image…")
                PictureState.Unavailable -> tr("Image unavailable")
                else -> tr("Image attached")
            },
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun UserDocumentPreview(attachment: Attachment) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Description,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.88f),
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = AttachmentTypePolicy.displayName(attachment),
                color = Color.White,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = AttachmentTypePolicy.detailLabel(attachment),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
