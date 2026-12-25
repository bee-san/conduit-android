package app.conduit.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.GroupMentions
import app.conduit.android.data.MarkdownPlainText
import app.conduit.android.data.ReplyPictures
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.launch.BotLinkBus
import app.conduit.android.launch.ConduitBotLink
import app.conduit.android.launch.ConduitSessionLink
import app.conduit.android.launch.SessionLinkBus
import app.conduit.android.launch.VoiceSettingsLinkBus
import app.conduit.android.proto.GroupMember
import app.conduit.android.ui.render.CodeHighlighter
import app.conduit.android.ui.render.CodePalette
import app.conduit.android.ui.render.HtmlSegment
import app.conduit.android.ui.render.InlineMarkdownPalette
import app.conduit.android.ui.render.InlineMarkdownParser
import app.conduit.android.ui.render.MarkdownBlock
import app.conduit.android.ui.render.MarkdownDocumentParser
import app.conduit.android.ui.render.MarkdownSegment
import app.conduit.android.ui.render.MathSegment
import app.conduit.android.ui.render.MermaidSegment
import app.conduit.android.ui.render.PageSegment
import app.conduit.android.ui.render.PreviewSegment
import app.conduit.android.ui.render.WidgetSegment
import app.conduit.android.ui.render.MiniAppSegment
import app.conduit.android.data.MiniAppSpec
import app.conduit.android.ui.cards.MiniAppCard
import app.conduit.android.ui.cards.AgentWidgetCard
import app.conduit.android.ui.render.ReportBody
import app.conduit.android.ui.render.TableAlignment
import app.conduit.android.ui.render.TextSegment
import app.conduit.android.ui.render.splitMarkdown
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ConduitColors
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult

/** The body's size and leading at the default text size; Settings › Chat scales both. */
private val MESSAGE_TEXT_SIZE = 17.sp
private val MESSAGE_LINE_HEIGHT = 23.sp
private val CODE_TEXT_SIZE = 13.sp
private val CODE_LINE_HEIGHT = 18.sp

private const val CODE_PREVIEW_LINES = 120
private const val CODE_SLICE_LINES = 120
private const val CODE_PREVIEW_CHARS = 12_000
private const val TABLE_PAGE_SIZE = 40
internal const val MAX_TABLE_CELL_CHARS = 2_000

/** One heading level's type, already multiplied by the user's text-size scale. */
internal data class MarkdownHeadingType(
    val fontSize: TextUnit,
    val lineHeight: TextUnit,
    val fontWeight: FontWeight,
)

/**
 * The type ramp [MarkdownContent] draws with. The default ramp is the
 * chat-tuned one; [compact] is the settings-density ramp for notes shown
 * inside a settings card (Updates > What's new), where the surrounding
 * rows are [app.conduit.android.ui.ConduitTypography]'s 13-16sp styles:
 * body sits at the 14sp accessibility floor, headings step up in size and
 * weight, and block/list spacing tightens. Sizes are already scaled, so
 * the caller's text-size setting still grows or shrinks compact text.
 * Pure data so both ramps are unit-testable on the JVM.
 */
internal class MarkdownTypeRamp(
    val compact: Boolean,
    private val scale: Float,
) {
    val bodySize: TextUnit get() = (if (compact) COMPACT_BODY_SIZE else MESSAGE_TEXT_SIZE) * scale
    val bodyLineHeight: TextUnit
        get() = (if (compact) COMPACT_BODY_LINE_HEIGHT else MESSAGE_LINE_HEIGHT) * scale
    val inlineCodeSize: TextUnit
        get() = ((if (compact) COMPACT_BODY_SIZE else MESSAGE_TEXT_SIZE) * 0.90f) * scale
    val blockSpacing: Dp get() = if (compact) 6.dp else 8.dp
    val listItemSpacing: Dp get() = if (compact) 4.dp else 6.dp

    fun heading(level: Int): MarkdownHeadingType {
        val (size, lineHeight, weight) = when {
            compact -> when (level) {
                1 -> Triple(18.sp, 24.sp, FontWeight.Bold)
                2 -> Triple(16.sp, 21.sp, FontWeight.SemiBold)
                3 -> Triple(15.sp, 20.sp, FontWeight.SemiBold)
                else -> Triple(COMPACT_BODY_SIZE, COMPACT_BODY_LINE_HEIGHT, FontWeight.SemiBold)
            }
            level == 1 -> Triple(22.sp, 28.sp, FontWeight.Bold)
            level == 2 -> Triple(20.sp, 26.sp, FontWeight.Bold)
            level == 3 -> Triple(18.sp, 24.sp, FontWeight.SemiBold)
            else -> Triple(MESSAGE_TEXT_SIZE, 22.sp, FontWeight.SemiBold)
        }
        return MarkdownHeadingType(
            fontSize = size * scale,
            lineHeight = lineHeight * scale,
            fontWeight = weight,
        )
    }

    private companion object {
        val COMPACT_BODY_SIZE = 14.sp
        val COMPACT_BODY_LINE_HEIGHT = 20.sp
    }
}

internal fun markdownTypeRamp(compact: Boolean, scale: Float): MarkdownTypeRamp =
    MarkdownTypeRamp(compact = compact, scale = scale)

/**
 * Headings step up to [strongColor] only in the compact (settings-surface)
 * presentation on a normal background; everywhere else — chat bubbles
 * included — they keep the body [textColor], exactly as before.
 */
internal fun markdownHeadingColor(
    compact: Boolean,
    usesAccentSurface: Boolean,
    textColor: Color,
    strongColor: Color,
): Color = if (compact && !usesAccentSurface) strongColor else textColor

/**
 * Highlights the room @mentions in this parsed inline text. [text] is the
 * AnnotatedString's own text, so its offsets match the inline parser's spans;
 * ranges inside [codeSpans] are left alone.
 */
internal fun AnnotatedString.withMentionSpans(
    members: List<GroupMember>,
    color: Color,
    codeSpans: List<IntRange> = emptyList(),
): AnnotatedString {
    if (members.isEmpty()) return this
    val builder = AnnotatedString.Builder(this)
    val style = SpanStyle(color = color, fontWeight = FontWeight.SemiBold)
    for ((range, _) in GroupMentions.spans(text, members)) {
        if (codeSpans.any { !it.isEmpty() && range.first <= it.last && it.first <= range.last }) continue
        builder.addStyle(style, range.first, range.last + 1)
    }
    return builder.toAnnotatedString()
}

@Composable
fun MarkdownContent(
    content: String,
    modifier: Modifier = Modifier,
    textColor: Color = ConduitColors.TextPrimary,
    usesAccentSurface: Boolean = false,
    /** Reads a `::preview` page's host file; null draws its file card. */
    readPreview: (suspend (String) -> String?)? = null,
    /** False while the streaming reply may still be writing the line. */
    isComplete: Boolean = true,
    /** Signs the dashboard's own pictures; the platform loader when null. */
    imageLoader: coil3.ImageLoader? = null,
    /** Resolves a picture a reply names against the dashboard. */
    resolvePicture: ((String) -> String?)? = null,
    /** The signed-in dashboard's base URL; pictures from other origins wait for a tap. */
    pictureBaseUrl: String? = null,
    /** A tap on a reply's picture opens the full-screen viewer. */
    onOpenPicture: ((String) -> Unit)? = null,
    /** Signs a reply video's own-origin stream; the plain client when null. */
    videoClient: okhttp3.OkHttpClient? = null,
    /** A `MEDIA:` video's host-path bytes, through the same gateway read pictures use. */
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    /**
     * Settings-density presentation (see [markdownTypeRamp]): smaller body
     * and headings, tighter spacing, primary-colored headings. Defaults to
     * the chat presentation, so existing callers are unchanged.
     */
    compact: Boolean = false,
    /** Room @mention members to highlight; empty in direct chat. */
    mentionMembers: List<GroupMember> = emptyList(),
    /** Colour of a room @mention highlight. */
    mentionColor: Color = ConduitColors.Accent,
    /** The message's id; keys each widget card so a re-created card finds its record. */
    messageKey: String? = null,
    /** True only for an agent's chat reply: a ```conduit-app fence becomes a card that can save the app. */
    allowMiniApps: Boolean = false,
    /** The Hermes profile that wrote the reply; a saved app asks that profile. Null: the active one. */
    miniAppProfile: String? = null,
    /** True only for an agent's words in the chat: a file its `MEDIA:` tag names becomes a card. */
    allowFileCards: Boolean = false,
    /** What follows [content] in a collapsed reply; a quote cut there is still copied whole. */
    cutOff: String = "",
) {
    val files = LocalReplyFiles.current.takeIf { allowFileCards }
    val segments = remember(content, files != null, isComplete) {
        splitMarkdown(content, files = files != null, complete = isComplete)
    }
    val colModifier = if (usesAccentSurface) modifier else modifier.fillMaxWidth()
    // Compose hands a tap on a link to this first. No activity takes the Voice settings link.
    val uris = LocalUriHandler.current
    val links = remember(uris) {
        object : UriHandler {
            override fun openUri(uri: String) = if (VoiceSettingsLinkBus.isLink(uri)) VoiceSettingsLinkBus.set() else uris.openUri(uri)
        }
    }
    CompositionLocalProvider(LocalReplyFiles provides files, LocalUriHandler provides links) {
        BlocksSelection(colModifier) {
            Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
                segments.forEachIndexed { index, seg ->
                    val segment = @Composable {
                        RenderSegment(
                            seg = seg,
                            textColor = textColor,
                            usesAccentSurface = usesAccentSurface,
                            readPreview = readPreview,
                            isComplete = isComplete,
                            imageLoader = imageLoader,
                            resolvePicture = resolvePicture,
                            pictureBaseUrl = pictureBaseUrl,
                            onOpenPicture = onOpenPicture,
                            videoClient = videoClient,
                            readVideoBytes = readVideoBytes,
                            downloadVideoFile = downloadVideoFile,
                            compact = compact,
                            mentionMembers = mentionMembers,
                            mentionColor = mentionColor,
                            widgetKey = messageKey?.let { "$it:$index" },
                            allowMiniApps = allowMiniApps,
                            miniAppProfile = miniAppProfile,
                            cutOff = if (index == segments.lastIndex) cutOff else "",
                        )
                    }
                    // Cards, players and pages show controls, not the message's words.
                    val isText = seg is TextSegment || (seg is MiniAppSegment && !allowMiniApps)
                    if (isText) segment() else DisableSelection(segment)
                }
            }
        }
    }
}

/**
 * One selection over all of a text's blocks, so a drag can cross them and Copy takes them
 * together (iOS `MarkdownSelectionCoordinator`).
 */
@Composable
private fun BlocksSelection(modifier: Modifier, content: @Composable () -> Unit) =
    SelectionContainer(modifier.then(StayOnSelection), content)

/**
 * Starting a selection focuses its container, and Compose then scrolls all of the container into
 * view, which moves a long message away under the finger. This drops that one request; focus
 * from a keyboard still scrolls.
 */
private data object StayOnSelection : ModifierNodeElement<StayOnSelection.Node>() {
    override fun create() = Node()
    override fun update(node: Node) = Unit

    class Node : Modifier.Node(), BringIntoViewModifierNode, CompositionLocalConsumerModifierNode {
        override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
            val own = requireLayoutCoordinates()
            // Two modifiers of one layout share its parent.
            val isContainer = childCoordinates.parentLayoutCoordinates == own.parentLayoutCoordinates
            if (isContainer && currentValueOf(LocalInputModeManager).inputMode == InputMode.Touch) return
            bringIntoView {
                boundsProvider()?.takeIf { own.isAttached && childCoordinates.isAttached }
                    ?.translate(own.localPositionOf(childCoordinates))
            }
        }
    }
}

@Composable
private fun RenderSegment(
    seg: MarkdownSegment,
    textColor: Color,
    usesAccentSurface: Boolean,
    readPreview: (suspend (String) -> String?)?,
    isComplete: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: ((String) -> String?)?,
    pictureBaseUrl: String? = null,
    onOpenPicture: ((String) -> Unit)?,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    compact: Boolean = false,
    mentionMembers: List<GroupMember> = emptyList(),
    mentionColor: Color = ConduitColors.Accent,
    widgetKey: String? = null,
    allowMiniApps: Boolean = false,
    miniAppProfile: String? = null,
    cutOff: String = "",
) {
    // Settings › Chat's text size and font, read here so a message redraws
    // the moment either moves (a CompositionLocal would need ChatScreen).
    // Compact (settings-surface) text keeps the size scale but takes the
    // settings face/weight instead of the chat font setting.
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val scale = device.textSize.scale
    val ramp = markdownTypeRamp(compact = compact, scale = scale)
    val bodyFamily = if (compact) FontFamily.SansSerif else device.fontStyle.fontFamily()
    val bodyWeight = if (compact) FontWeight.Normal else device.fontStyle.bodyFontWeight()
    val isDark = AppearanceSettings.isDark

    val bodyStyle = TextStyle(
        color = textColor,
        fontFamily = bodyFamily,
        fontWeight = bodyWeight,
        fontSize = ramp.bodySize,
        lineHeight = ramp.bodyLineHeight,
    )
    val palette = InlineMarkdownPalette.create(
        textColor = textColor,
        accentColor = ConduitColors.Accent,
        attentionColor = ConduitColors.Attention,
        isDark = isDark,
        usesAccentSurface = usesAccentSurface,
        inlineCodeFontSize = ramp.inlineCodeSize,
    )
    val headingColor = markdownHeadingColor(
        compact = compact,
        usesAccentSurface = usesAccentSurface,
        textColor = textColor,
        strongColor = ConduitColors.TextPrimary,
    )

    when (seg) {
        is TextSegment -> {
            val blocks = remember(seg.text, cutOff) { MarkdownDocumentParser.parse(seg.text, cutOff) }
            RenderMarkdownBlocks(
                blocks = blocks,
                bodyStyle = bodyStyle,
                textColor = textColor,
                scale = scale,
                bodyFamily = bodyFamily,
                palette = palette,
                usesAccentSurface = usesAccentSurface,
                imageLoader = imageLoader,
                resolvePicture = resolvePicture,
                pictureBaseUrl = pictureBaseUrl,
                onOpenPicture = onOpenPicture,
                videoClient = videoClient,
                readVideoBytes = readVideoBytes,
                downloadVideoFile = downloadVideoFile,
                ramp = ramp,
                headingColor = headingColor,
                mentionMembers = mentionMembers,
                mentionColor = mentionColor,
            )
        }
        is app.conduit.android.ui.render.VideoSegment -> {
            InlineReplyVideo(
                rawUrl = seg.path,
                alt = seg.path.substringAfterLast('/'),
                resolvePicture = resolvePicture,
                videoClient = videoClient,
                readVideoBytes = readVideoBytes,
                downloadVideoFile = downloadVideoFile,
                usesAccentSurface = usesAccentSurface,
            )
        }
        is MathSegment -> {
            val density = LocalDensity.current
            val minHeight = if (seg.display) 36.dp else 24.dp
            val initialHeight = if (seg.display) 64.dp else 32.dp
            var heightDp by remember(seg) { mutableStateOf(initialHeight) }
            val html = remember(seg.latex, seg.display, textColor, isDark) {
                katexHtml(seg.latex, seg.display, textColor = textColor, isDark = isDark)
            }
            WebRender(
                html = html,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heightDp)
                    .heightIn(max = 900.dp),
                javascript = true,
                onHeight = { px ->
                    heightDp = with(density) { px.toDp() }.coerceIn(minHeight, 900.dp)
                },
            )
        }
        is MermaidSegment -> {
            val density = LocalDensity.current
            var heightDp by remember(seg) { mutableStateOf(180.dp) }
            val html = remember(seg.code, textColor, isDark) {
                mermaidHtml(seg.code, textColor = textColor, isDark = isDark)
            }
            val shape = RoundedCornerShape(14.dp)
            val cardFill = if (usesAccentSurface) Color.Black.copy(alpha = 0.22f) else ConduitColors.CardFill
            val cardStroke = if (usesAccentSurface) Color.White.copy(alpha = 0.18f) else ConduitColors.CardStroke
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(cardFill, shape)
                    .border(0.5.dp, cardStroke, shape)
                    .padding(6.dp),
            ) {
                WebRender(
                    html = html,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp)
                        .heightIn(max = 900.dp),
                    javascript = true,
                    onHeight = { px ->
                        heightDp = with(density) { px.toDp() }.coerceIn(60.dp, 900.dp)
                    },
                )
            }
        }
        is HtmlSegment -> {
            val density = LocalDensity.current
            var heightDp by remember(seg) { mutableStateOf(160.dp) }
            val html = remember(seg.html, textColor, ConduitColors.Accent, isDark) {
                wrapHtml(seg.html, textColor = textColor, accentColor = ConduitColors.Accent, isDark = isDark)
            }
            val shape = RoundedCornerShape(14.dp)
            val cardFill = if (usesAccentSurface) Color.Black.copy(alpha = 0.20f) else ConduitColors.CardFill
            val cardStroke = if (usesAccentSurface) Color.White.copy(alpha = 0.18f) else ConduitColors.CardStroke
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(cardFill, shape)
                    .border(0.5.dp, cardStroke, shape)
                    .padding(4.dp),
            ) {
                WebRender(
                    html = html,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp)
                        .heightIn(max = 900.dp),
                    javascript = true,
                    onHeight = { px ->
                        heightDp = with(density) { px.toDp() }.coerceIn(48.dp, 900.dp)
                    },
                )
            }
        }
        is WidgetSegment -> {
            AgentWidgetCard(seg.spec, cardKey = widgetKey)
        }
        is MiniAppSegment -> {
            // Only an agent's chat reply may offer to save a mini app; anywhere
            // else (files, release notes, the user's own bubble) the page stays code.
            if (allowMiniApps) {
                MiniAppCard(seg.spec, miniAppProfile)
            } else {
                // Drawn directly, not re-fenced, so a page containing fence markers stays one block.
                ConduitCodeBlock(seg.spec.html, MiniAppSpec.FENCE_LANGUAGE, usesAccentSurface)
            }
        }
        is PageSegment -> ConduitPageBlock(seg.id, seg.version, Modifier.fillMaxWidth())
        is PreviewSegment -> {
            val written = seg.html
            if (written != null) {
                // HTML the reply wrote itself (ReplyHTML), drawn in place.
                val density = LocalDensity.current
                var heightDp by remember(seg) { mutableStateOf(180.dp) }
                val html = remember(written, textColor, ConduitColors.Accent, isDark) {
                    wrapHtml(written, textColor = textColor, accentColor = ConduitColors.Accent, isDark = isDark)
                }
                val shape = RoundedCornerShape(14.dp)
                val cardFill = if (usesAccentSurface) Color.Black.copy(alpha = 0.20f) else ConduitColors.CardFill
                val cardStroke = if (usesAccentSurface) Color.White.copy(alpha = 0.18f) else ConduitColors.CardStroke
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(cardFill, shape)
                        .border(0.5.dp, cardStroke, shape)
                        .padding(4.dp),
                ) {
                    WebRender(
                        html = html,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(heightDp)
                            .heightIn(max = 900.dp),
                        javascript = true,
                        onHeight = { px ->
                            heightDp = with(density) { px.toDp() }.coerceIn(48.dp, 900.dp)
                        },
                    )
                }
            } else {
                // `::preview{file="…"}`: the host file read and drawn, or its
                // file card (iOS HTMLPreviewBlock, HTMLPreviewBlock.swift:126-152).
                HTMLPreviewBlock(
                    path = seg.path.orEmpty(),
                    read = readPreview,
                    isComplete = isComplete,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * An Inbox feed report's body. Its sender is outside Conduit, so drawing it fetches and runs
 * nothing: no pictures, web views, file reads or `conduit://` links, and only web links open, on a
 * tap (iOS `FeedReport.drawnBody`). A body too heavy to draw shows as its text.
 */
@Composable
internal fun ReportMarkdown(body: String, modifier: Modifier = Modifier) {
    val drawn by produceState<ReportBody?>(null, body) {
        value = withContext(Dispatchers.Default) { ReportBody.of(body) }
    }
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val scale = device.textSize.scale
    val ramp = markdownTypeRamp(compact = false, scale = scale)
    val bodyFamily = device.fontStyle.fontFamily()
    val textColor = ConduitColors.TextPrimary
    val bodyStyle = TextStyle(
        color = textColor,
        fontFamily = bodyFamily,
        fontWeight = device.fontStyle.bodyFontWeight(),
        fontSize = ramp.bodySize,
        lineHeight = ramp.bodyLineHeight,
    )
    BlocksSelection(modifier) {
        when (val shown = drawn) {
            null -> Unit
            is ReportBody.Plain -> Text(shown.text, style = bodyStyle)
            is ReportBody.Blocks -> RenderMarkdownBlocks(
                blocks = shown.blocks,
                bodyStyle = bodyStyle,
                textColor = textColor,
                scale = scale,
                bodyFamily = bodyFamily,
                palette = InlineMarkdownPalette.create(
                    textColor = textColor,
                    accentColor = ConduitColors.Accent,
                    attentionColor = ConduitColors.Attention,
                    isDark = AppearanceSettings.isDark,
                    usesAccentSurface = false,
                    inlineCodeFontSize = ramp.inlineCodeSize,
                ).copy(webLinksOnly = true),
                usesAccentSurface = false,
                imageLoader = null,
                resolvePicture = null,
                onOpenPicture = null,
                ramp = ramp,
            )
        }
    }
}

@Composable
private fun RenderMarkdownBlocks(
    blocks: List<MarkdownBlock>,
    bodyStyle: TextStyle,
    textColor: Color,
    scale: Float,
    bodyFamily: FontFamily,
    palette: InlineMarkdownPalette,
    usesAccentSurface: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: ((String) -> String?)?,
    pictureBaseUrl: String? = null,
    onOpenPicture: ((String) -> Unit)?,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    ramp: MarkdownTypeRamp,
    headingColor: Color? = null,
    mentionMembers: List<GroupMember> = emptyList(),
    mentionColor: Color = ConduitColors.Accent,
) {
    if (blocks.isEmpty()) return
    val colModifier = if (usesAccentSurface) Modifier else Modifier.fillMaxWidth()
    Column(
        modifier = colModifier,
        verticalArrangement = Arrangement.spacedBy(ramp.blockSpacing),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = headingStyleFor(
                        level = block.level,
                        textColor = headingColor ?: textColor,
                        bodyFamily = bodyFamily,
                        ramp = ramp,
                    )
                    val annotated = remember(block.text, palette, mentionMembers, mentionColor) {
                        val codeSpans = mutableListOf<IntRange>()
                        InlineMarkdownParser.parse(block.text, palette, codeSpans)
                            .withMentionSpans(mentionMembers, mentionColor, codeSpans)
                    }
                    LinkTapText(
                        annotated = annotated,
                        style = headingStyle,
                        modifier = Modifier.padding(
                            top = when {
                                block.level <= 2 -> if (ramp.compact) 2.dp else 4.dp
                                else -> if (ramp.compact) 1.dp else 2.dp
                            },
                        ),
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    val annotated = remember(block.text, palette, mentionMembers, mentionColor) {
                        val codeSpans = mutableListOf<IntRange>()
                        InlineMarkdownParser.parse(block.text, palette, codeSpans)
                            .withMentionSpans(mentionMembers, mentionColor, codeSpans)
                    }
                    LinkTapText(
                        annotated = annotated,
                        style = bodyStyle,
                    )
                }

                is MarkdownBlock.CodeBlock -> {
                    ConduitCodeBlock(
                        code = block.code,
                        language = block.language,
                        usesAccentSurface = usesAccentSurface,
                    )
                }

                is MarkdownBlock.BlockQuote -> {
                    ConduitBlockQuoteCard(
                        block = block,
                        bodyStyle = bodyStyle,
                        scale = scale,
                        bodyFamily = bodyFamily,
                        webLinksOnly = palette.webLinksOnly,
                        usesAccentSurface = usesAccentSurface,
                        imageLoader = imageLoader,
                        resolvePicture = resolvePicture,
                        pictureBaseUrl = pictureBaseUrl,
                        onOpenPicture = onOpenPicture,
                        videoClient = videoClient,
                        readVideoBytes = readVideoBytes,
                        downloadVideoFile = downloadVideoFile,
                        ramp = ramp,
                        mentionMembers = mentionMembers,
                        mentionColor = mentionColor,
                    )
                }

                is MarkdownBlock.ListBlock -> {
                    ConduitListBlock(
                        block = block,
                        bodyStyle = bodyStyle,
                        textColor = textColor,
                        palette = palette,
                        usesAccentSurface = usesAccentSurface,
                        itemSpacing = ramp.listItemSpacing,
                        mentionMembers = mentionMembers,
                        mentionColor = mentionColor,
                    )
                }

                is MarkdownBlock.Table -> {
                    ConduitTableBlock(
                        block = block,
                        textColor = textColor,
                        scale = scale,
                        bodyFamily = bodyFamily,
                        palette = palette,
                        usesAccentSurface = usesAccentSurface,
                        mentionMembers = mentionMembers,
                        mentionColor = mentionColor,
                    )
                }

                // Not words: a long press on a file card opens its own menu.
                is MarkdownBlock.Image -> DisableSelection {
                    // A Markdown picture naming a video is a video: Coil would
                    // draw nothing for it, so it plays instead of vanishing.
                    // Audio/documents take neither path: name the file instead
                    // of a blank box that opens a blank viewer.
                    val ext = block.url.substringBefore('?').substringBefore('#')
                        .substringAfterLast('.', "").lowercase()
                    val files = LocalReplyFiles.current
                    if (files != null && block.url.startsWith("MEDIA:")) {
                        val path = block.url.removePrefix("MEDIA:")
                        key(path, files) { ReplyFileCard(path, files) }
                    } else if (app.conduit.android.data.AttachmentTypePolicy.videoExtension(ext)) {
                        InlineReplyVideo(
                            rawUrl = block.url,
                            alt = block.alt,
                            resolvePicture = resolvePicture,
                            videoClient = videoClient,
                            readVideoBytes = readVideoBytes,
                            downloadVideoFile = downloadVideoFile,
                            usesAccentSurface = usesAccentSurface,
                        )
                    } else if (ext in NON_IMAGE_PICTURE_EXTENSIONS) {
                        val name = block.alt.ifBlank {
                            block.url.substringAfterLast('/').substringBefore('?')
                        }
                        if (name.isNotBlank()) {
                            Text(
                                text = name,
                                color = if (usesAccentSurface) Color.White.copy(alpha = 0.80f)
                                else ConduitColors.TextSecondary,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        }
                    } else {
                        ReplyPictureImage(
                            rawUrl = block.url,
                            alt = block.alt,
                            imageLoader = imageLoader,
                            resolvePicture = resolvePicture,
                            pictureBaseUrl = pictureBaseUrl,
                            onOpenPicture = onOpenPicture,
                            usesAccentSurface = usesAccentSurface,
                        )
                    }
                }

                is MarkdownBlock.Details -> {
                    ConduitDetailsBlock(
                        block = block,
                        bodyStyle = bodyStyle,
                        textColor = textColor,
                        scale = scale,
                        bodyFamily = bodyFamily,
                        palette = palette,
                        usesAccentSurface = usesAccentSurface,
                        imageLoader = imageLoader,
                        resolvePicture = resolvePicture,
                        pictureBaseUrl = pictureBaseUrl,
                        onOpenPicture = onOpenPicture,
                        videoClient = videoClient,
                        readVideoBytes = readVideoBytes,
                        downloadVideoFile = downloadVideoFile,
                        ramp = ramp,
                        headingColor = headingColor,
                        mentionMembers = mentionMembers,
                        mentionColor = mentionColor,
                    )
                }

                MarkdownBlock.ThematicBreak -> {
                    HorizontalDivider(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = if (usesAccentSurface) Color.White.copy(alpha = 0.24f) else ConduitColors.Divider,
                    )
                }
            }
        }
    }
}

private fun headingStyleFor(
    level: Int,
    textColor: Color,
    bodyFamily: FontFamily,
    ramp: MarkdownTypeRamp,
): TextStyle {
    val heading = ramp.heading(level)
    return TextStyle(
        color = textColor,
        fontFamily = bodyFamily,
        fontWeight = heading.fontWeight,
        fontSize = heading.fontSize,
        lineHeight = heading.lineHeight,
    )
}

@Composable
private fun ConduitListBlock(
    block: MarkdownBlock.ListBlock,
    bodyStyle: TextStyle,
    textColor: Color,
    palette: InlineMarkdownPalette,
    usesAccentSurface: Boolean,
    itemSpacing: Dp,
    mentionMembers: List<GroupMember> = emptyList(),
    mentionColor: Color = ConduitColors.Accent,
) {
    val bulletColor = if (usesAccentSurface) {
        textColor.copy(alpha = 0.85f)
    } else {
        ConduitColors.Accent.copy(alpha = 0.82f)
    }
    val orderedMarkerColor = if (usesAccentSurface) {
        textColor.copy(alpha = 0.85f)
    } else {
        ConduitColors.TextSecondary
    }
    val checkedColor = if (usesAccentSurface) Color(0xFF8ADBA3) else ConduitColors.Success
    val uncheckedColor = if (usesAccentSurface) textColor.copy(alpha = 0.65f) else ConduitColors.TextTertiary

    Column(
        modifier = if (usesAccentSurface) Modifier else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        block.items.forEach { item ->
            val indentDp = (item.indentLevel * 16).dp
            val annotated = remember(item.text, palette, mentionMembers, mentionColor) {
                val codeSpans = mutableListOf<IntRange>()
                InlineMarkdownParser.parse(item.text, palette, codeSpans)
                    .withMentionSpans(mentionMembers, mentionColor, codeSpans)
            }
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .then(if (usesAccentSurface) Modifier else Modifier.fillMaxWidth())
                    .padding(start = indentDp + 2.dp),
            ) {
                when {
                    item.taskChecked != null -> {
                        Icon(
                            imageVector = if (item.taskChecked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                            contentDescription = if (item.taskChecked) tr("Completed") else tr("Open"),
                            tint = if (item.taskChecked) checkedColor else uncheckedColor,
                            modifier = Modifier.padding(top = 3.dp).size(17.dp),
                        )
                    }
                    item.ordered -> {
                        // Copied text would put the number on a line of its own.
                        DisableSelection {
                            Text(
                                text = item.marker,
                                style = bodyStyle.tabularNumbers().copy(
                                    color = orderedMarkerColor,
                                    fontWeight = FontWeight.Medium,
                                ),
                                modifier = Modifier.widthIn(min = 22.dp),
                            )
                        }
                    }
                    else -> {
                        val bulletTopPadding = (bodyStyle.lineHeight.value * 0.36f).coerceIn(7f, 12f).dp
                        when (item.indentLevel % 3) {
                            0 -> Box(
                                modifier = Modifier
                                    .padding(top = bulletTopPadding)
                                    .size(5.5.dp)
                                    .clip(CircleShape)
                                    .background(bulletColor),
                            )
                            1 -> Box(
                                modifier = Modifier
                                    .padding(top = bulletTopPadding)
                                    .size(5.5.dp)
                                    .border(1.3.dp, bulletColor, CircleShape),
                            )
                            else -> Box(
                                modifier = Modifier
                                    .padding(top = bulletTopPadding)
                                    .size(5.dp)
                                    .clip(RoundedCornerShape(1.5.dp))
                                    .background(bulletColor),
                            )
                        }
                    }
                }
                val itemModifier = if (usesAccentSurface) Modifier else Modifier.weight(1f)
                LinkTapText(
                    annotated = annotated,
                    style = bodyStyle,
                    modifier = itemModifier,
                )
            }
        }
    }
}

@Composable
private fun ConduitBlockQuoteCard(
    block: MarkdownBlock.BlockQuote,
    bodyStyle: TextStyle,
    scale: Float,
    bodyFamily: FontFamily,
    webLinksOnly: Boolean,
    usesAccentSurface: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: ((String) -> String?)?,
    pictureBaseUrl: String? = null,
    onOpenPicture: ((String) -> Unit)?,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    ramp: MarkdownTypeRamp,
    mentionMembers: List<GroupMember> = emptyList(),
    mentionColor: Color = ConduitColors.Accent,
) {
    val isDark = AppearanceSettings.isDark
    val quoteColor = if (usesAccentSurface) {
        bodyStyle.color.copy(alpha = 0.90f)
    } else {
        ConduitColors.TextSecondary
    }
    val quoteStyle = bodyStyle.copy(color = quoteColor, fontStyle = FontStyle.Italic)
    val quotePalette = InlineMarkdownPalette.create(
        textColor = quoteColor,
        accentColor = ConduitColors.Accent,
        attentionColor = ConduitColors.Attention,
        isDark = isDark,
        usesAccentSurface = usesAccentSurface,
        inlineCodeFontSize = ramp.inlineCodeSize,
    ).copy(webLinksOnly = webLinksOnly)
    val shape = RoundedCornerShape(12.dp)
    val fill = if (usesAccentSurface) Color.White.copy(alpha = 0.12f) else ConduitColors.CardFill
    val stroke = if (usesAccentSurface) Color.White.copy(alpha = 0.22f) else ConduitColors.CardStroke
    val barColor = if (usesAccentSurface) {
        Color.White.copy(alpha = 0.78f)
    } else {
        ConduitColors.Accent.copy(alpha = 0.78f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(shape)
            .background(fill, shape)
            .border(0.5.dp, stroke, shape)
            .drawBehind {
                drawRect(
                    color = barColor,
                    size = Size(width = 3.5.dp.toPx(), height = size.height),
                )
            },
    ) {
        Box(Modifier.weight(1f).padding(start = 15.5.dp, top = 9.dp, bottom = 9.dp)) {
            if (block.blocks.isNotEmpty()) {
                // A quoted tag is an example, not a file.
                CompositionLocalProvider(LocalReplyFiles provides null) {
                    RenderMarkdownBlocks(
                        blocks = block.blocks,
                        bodyStyle = quoteStyle,
                        textColor = quoteColor,
                        scale = scale,
                        bodyFamily = bodyFamily,
                        palette = quotePalette,
                        usesAccentSurface = usesAccentSurface,
                        imageLoader = imageLoader,
                        resolvePicture = resolvePicture,
                        pictureBaseUrl = pictureBaseUrl,
                        onOpenPicture = onOpenPicture,
                        videoClient = videoClient,
                        readVideoBytes = readVideoBytes,
                        downloadVideoFile = downloadVideoFile,
                        ramp = ramp,
                        mentionMembers = mentionMembers,
                        mentionColor = mentionColor,
                    )
                }
            } else {
                Text(text = block.rawText, style = quoteStyle)
            }
        }
        if (block.wholeText.isNotEmpty()) CopyQuoteButton(block.wholeText, if (usesAccentSurface) quoteColor else ConduitColors.TextTertiary)
    }
}

/** Copies a whole quote as plain text, as a message's own Copy does. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CopyQuoteButton(quote: String, tint: Color) {
    val context = LocalContext.current
    val view = LocalView.current
    var copyPulse by rememberCopyPulse(quote)
    val copied = copyPulse > 0
    DisableSelection {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(tr("Copy quote")) } },
            state = rememberTooltipState(),
            modifier = Modifier.padding(4.dp),
        ) {
            SmallActionButton(
                contentDescription = if (copied) tr("Copied") else tr("Copy quote"),
                icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                tint = tint,
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Quote", MarkdownPlainText.forCopy(quote)))
                    Haptics.success(view)
                    copyPulse++
                },
            )
        }
    }
}

/** Counts the copies of [key]; back to 0 a moment after the last one, so a button can show its check. */
@Composable
private fun rememberCopyPulse(key: Any): MutableIntState {
    val pulse = remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(pulse.intValue) {
        if (pulse.intValue > 0) {
            delay(1_500L)
            pulse.intValue = 0
        }
    }
    return pulse
}

@Composable
private fun ConduitTableBlock(
    block: MarkdownBlock.Table,
    textColor: Color,
    scale: Float,
    bodyFamily: FontFamily,
    palette: InlineMarkdownPalette,
    usesAccentSurface: Boolean,
    mentionMembers: List<GroupMember> = emptyList(),
    mentionColor: Color = ConduitColors.Accent,
) {
    val paged = block.rows.size > TABLE_PAGE_SIZE
    var visibleRows by remember(block) {
        mutableIntStateOf(if (paged) TABLE_PAGE_SIZE else block.rows.size)
    }
    val shownRows = remember(block, visibleRows) { block.rows.take(visibleRows) }
    val shape = RoundedCornerShape(14.dp)
    val headerFill = if (usesAccentSurface) Color.Black.copy(alpha = 0.18f) else ConduitColors.CardFill
    val stripeFill = if (usesAccentSurface) {
        Color.White.copy(alpha = 0.06f)
    } else {
        ConduitColors.CardFill.copy(alpha = ConduitColors.CardFill.alpha * 0.6f)
    }
    val borderColor = if (usesAccentSurface) Color.White.copy(alpha = 0.20f) else ConduitColors.CardStroke
    val dividerColor = if (usesAccentSurface) Color.White.copy(alpha = 0.14f) else ConduitColors.Divider
    val moreColor = if (usesAccentSurface) Color.White else ConduitColors.Accent

    val headerStyle = TextStyle(
        color = textColor,
        fontFamily = bodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp * scale,
        lineHeight = 19.sp * scale,
    )
    val cellStyle = TextStyle(
        color = textColor,
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp * scale,
        lineHeight = 19.sp * scale,
    )

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(0.5.dp, borderColor, shape)
                .horizontalScroll(rememberScrollState()),
        ) {
            Column {
                Row(modifier = Modifier.background(headerFill)) {
                    block.headers.forEachIndexed { colIdx, header ->
                        val safe = if (header.length > MAX_TABLE_CELL_CHARS) {
                            header.substring(0, MAX_TABLE_CELL_CHARS) + "…"
                        } else {
                            header
                        }
                        val annotated = remember(safe, palette, mentionMembers, mentionColor) {
                            val codeSpans = mutableListOf<IntRange>()
                            InlineMarkdownParser.parse(safe, palette, codeSpans)
                                .withMentionSpans(mentionMembers, mentionColor, codeSpans)
                        }
                        val align = block.alignments.getOrNull(colIdx).toTextAlign()
                        LinkTapText(
                            annotated = annotated,
                            style = headerStyle.copy(textAlign = align),
                            modifier = Modifier
                                .widthIn(min = 104.dp, max = 220.dp)
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = borderColor)
                shownRows.forEachIndexed { rIdx, row ->
                    val bg = if (rIdx % 2 == 1) stripeFill else Color.Transparent
                    Row(modifier = Modifier.background(bg)) {
                        row.forEachIndexed { colIdx, cell ->
                            val safe = if (cell.length > MAX_TABLE_CELL_CHARS) {
                                cell.substring(0, MAX_TABLE_CELL_CHARS) + "…"
                            } else {
                                cell
                            }
                            val annotated = remember(safe, palette, mentionMembers, mentionColor) {
                                val codeSpans = mutableListOf<IntRange>()
                                InlineMarkdownParser.parse(safe, palette, codeSpans)
                                    .withMentionSpans(mentionMembers, mentionColor, codeSpans)
                            }
                            val align = block.alignments.getOrNull(colIdx).toTextAlign()
                            LinkTapText(
                                annotated = annotated,
                                style = cellStyle.copy(textAlign = align),
                                modifier = Modifier
                                    .widthIn(min = 104.dp, max = 220.dp)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                    if (rIdx < shownRows.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                    }
                }
            }
        }
        if (visibleRows < block.rows.size) {
            val remaining = block.rows.size - visibleRows
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(headerFill)
                        .clickable(role = Role.Button) {
                            visibleRows = (visibleRows + TABLE_PAGE_SIZE).coerceAtMost(block.rows.size)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = moreColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = trf("Show more (%s rows remaining)", remaining),
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = moreColor,
                    )
                }
            }
        }
    }
}

private fun TableAlignment?.toTextAlign(): TextAlign = when (this) {
    TableAlignment.CENTER -> TextAlign.Center
    TableAlignment.END -> TextAlign.End
    TableAlignment.START, null -> TextAlign.Start
}

@Composable
private fun ConduitDetailsBlock(
    block: MarkdownBlock.Details,
    bodyStyle: TextStyle,
    textColor: Color,
    scale: Float,
    bodyFamily: FontFamily,
    palette: InlineMarkdownPalette,
    usesAccentSurface: Boolean,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: ((String) -> String?)?,
    pictureBaseUrl: String? = null,
    onOpenPicture: ((String) -> Unit)?,
    videoClient: okhttp3.OkHttpClient? = null,
    readVideoBytes: (suspend (String) -> ByteArray?)? = null,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
    ramp: MarkdownTypeRamp,
    headingColor: Color? = null,
    mentionMembers: List<GroupMember> = emptyList(),
    mentionColor: Color = ConduitColors.Accent,
) {
    var expanded by remember(block) { mutableStateOf(false) }
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        label = "detailsChevron",
    )
    val shape = RoundedCornerShape(14.dp)
    val fill = if (usesAccentSurface) Color.White.copy(alpha = 0.12f) else ConduitColors.CardFill
    val stroke = if (usesAccentSurface) Color.White.copy(alpha = 0.20f) else ConduitColors.CardStroke
    val dividerColor = if (usesAccentSurface) Color.White.copy(alpha = 0.14f) else ConduitColors.Divider
    val accent = if (usesAccentSurface) textColor else ConduitColors.Accent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill, shape)
            .border(0.5.dp, stroke, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp).rotate(rotation),
            )
            DisableSelection {
                Text(
                    text = block.summary.ifBlank { tr("Details") },
                    style = bodyStyle.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (expanded && block.blocks.isNotEmpty()) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            Box(modifier = Modifier.padding(12.dp)) {
                RenderMarkdownBlocks(
                    blocks = block.blocks,
                    bodyStyle = bodyStyle,
                    textColor = textColor,
                    scale = scale,
                    bodyFamily = bodyFamily,
                    palette = palette,
                    usesAccentSurface = usesAccentSurface,
                    imageLoader = imageLoader,
                    resolvePicture = resolvePicture,
                    pictureBaseUrl = pictureBaseUrl,
                    onOpenPicture = onOpenPicture,
                    videoClient = videoClient,
                    readVideoBytes = readVideoBytes,
                    downloadVideoFile = downloadVideoFile,
                    ramp = ramp,
                    headingColor = headingColor,
                    mentionMembers = mentionMembers,
                    mentionColor = mentionColor,
                )
            }
        }
    }
}

/**
 * Markdown text with working link taps (#137): `Text` renders
 * `LinkAnnotation.Url` as styling only, so chat links read as links and did
 * nothing when touched. `onTextLayout` captures the layout, and a tap
 * without movement opens the annotation under the finger in the browser —
 * the same `ACTION_VIEW` the app's cards and HTML previews use. Drags stay
 * selection gestures inside the enclosing SelectionContainer; a failed
 * intent is swallowed quietly. A `conduit://session` link opens its chat
 * inside the app instead (#167).
 */
@Composable
private fun LinkTapText(
    annotated: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = annotated,
        style = style,
        modifier = modifier.pointerInput(annotated) {
            detectTapGestures { position ->
                val result = layout ?: return@detectTapGestures
                // The parser tags every link with a "URL" string annotation
                // alongside the styling-only LinkAnnotation.Url; resolving the
                // tap through getStringAnnotations needs no layout-annotation
                // API (TextLayoutResult has none in this Compose version).
                val offset = result.getOffsetForPosition(position)
                val url = annotated.getStringAnnotations(start = offset, end = offset)
                    .firstOrNull { it.tag == "URL" }
                    ?.item
                val sessionLink = url?.let { ConduitSessionLink.parse(it) }
                val botLink = if (sessionLink == null) url?.let { ConduitBotLink.parse(it) } else null
                if (sessionLink != null) {
                    // A chat by id opens in the app, over this chat, so Back
                    // returns here (#167); AppNav navigates to it.
                    SessionLinkBus.set(sessionLink)
                } else if (botLink != null) {
                    BotLinkBus.set(botLink)
                } else if (url != null && VoiceSettingsLinkBus.isLink(url)) {
                    VoiceSettingsLinkBus.set()
                } else if (url != null) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }
            }
        },
        onTextLayout = { layout = it },
    )
}

/** Extensions a Markdown picture must never be handed to Coil as an image. */
private val NON_IMAGE_PICTURE_EXTENSIONS = setOf(
    "mp3", "wav", "m4a", "ogg", "oga", "flac", "aac", "opus",
    "pdf", "zip", "gz", "tar", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
)

/**
 * A video a reply names — a `MEDIA:<path>` tag or a Markdown picture whose
 * destination is a video file — resolved like a reply picture and played
 * inline where its line puts it. A bare host path resolves to itself and is
 * read through [readVideoBytes]; a link streams.
 */
@Composable
private fun InlineReplyVideo(
    rawUrl: String,
    alt: String,
    resolvePicture: ((String) -> String?)?,
    videoClient: okhttp3.OkHttpClient?,
    readVideoBytes: (suspend (String) -> ByteArray?)?,
    usesAccentSurface: Boolean = false,
    downloadVideoFile: (suspend (String, java.io.File) -> Boolean)? = null,
) {
    val trimmed = rawUrl.trim().removeSurrounding("<", ">")
    val url = remember(trimmed, resolvePicture) {
        when {
            trimmed.isEmpty() -> null
            resolvePicture != null -> resolvePicture(trimmed)
            else -> ReplyPictures.resolve(trimmed, baseUrl = null)
        }
    }
    if (url == null) {
        // Nothing drawable under that name; say the file's name rather than
        // leaving the tag line or an empty gap.
        val name = alt.ifBlank { trimmed.substringAfterLast('/') }
        if (name.isNotBlank()) {
            Text(
                text = name,
                color = if (usesAccentSurface) Color.White.copy(alpha = 0.80f)
                else ConduitColors.TextSecondary,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        return
    }
    InlineVideoPlayer(
        url = url,
        modifier = Modifier
            .padding(vertical = 4.dp)
            .widthIn(max = 420.dp),
        httpClient = videoClient,
        loadBytes = readVideoBytes,
        downloadToFile = downloadVideoFile,
        label = alt.ifBlank { url.substringAfterLast('/').substringBefore('?') },
        usesAccentSurface = usesAccentSurface,
    )
}

/**
 * A picture a reply names (`![alt](url)`), drawn where its line puts it and
 * opened full screen on a tap. A path on the dashboard loads with the signed
 * client; anything else with the platform one. Port of iOS' Markdown image
 * drawing through `BoundedRemoteImage` (`BoundedRemoteImage.swift:1-30`).
 */
@Composable
private fun ReplyPictureImage(
    rawUrl: String,
    alt: String,
    imageLoader: coil3.ImageLoader?,
    resolvePicture: ((String) -> String?)?,
    pictureBaseUrl: String? = null,
    onOpenPicture: ((String) -> Unit)?,
    usesAccentSurface: Boolean = false,
) {
    val trimmed = rawUrl.trim().removeSurrounding("<", ">")
    val url = remember(trimmed, resolvePicture) {
        when {
            trimmed.isEmpty() -> null
            resolvePicture != null -> resolvePicture(trimmed)
            else -> ReplyPictures.resolve(trimmed, baseUrl = null)
        }
    }
    if (url == null) {
        // A data URL past the bounds is never drawn as its base64 wall.
        if (trimmed.startsWith("data:", ignoreCase = true)) return
        if (alt.isNotBlank()) {
            DisableSelection {
                Text(
                    alt,
                    color = if (usesAccentSurface) Color.White.copy(alpha = 0.80f)
                    else ConduitColors.TextSecondary,
                )
            }
        }
        return
    }
    val absolute = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
    val foreign = absolute && !ReplyPictures.isSameOrigin(url, pictureBaseUrl)
    var revealed by remember(url, pictureBaseUrl) { mutableStateOf(!foreign) }
    if (foreign && !revealed) {
        // Not the dashboard's own picture: never fetched until the reader asks.
        Box(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (usesAccentSurface) Color.White.copy(alpha = 0.12f) else ConduitColors.Surface)
                .clickable { revealed = true }
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .semantics { contentDescription = tr("Picture") },
        ) {
            Column {
                Text(
                    alt.ifBlank { url.substringAfterLast('/').substringBefore('?') },
                    color = if (usesAccentSurface) Color.White else ConduitColors.TextPrimary,
                    fontSize = 13.sp,
                )
                Text(
                    runCatching { java.net.URI(url).host }.getOrNull().orEmpty(),
                    color = if (usesAccentSurface) Color.White.copy(alpha = 0.8f) else ConduitColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
        }
        return
    }
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) {
        // A load failure names the picture instead of a blank box that
        // opens a blank viewer (the sent-picture chips already say so).
        val name = alt.ifBlank { url.substringAfterLast('/').substringBefore('?') }
        DisableSelection {
            Column(
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .widthIn(max = 300.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (usesAccentSurface) Color.Black.copy(alpha = 0.22f)
                        else ConduitColors.TextSecondary.copy(alpha = 0.12f),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (name.isNotBlank()) {
                    Text(
                        text = name,
                        color = if (usesAccentSurface) Color.White else ConduitColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = tr("Image unavailable"),
                    color = if (usesAccentSurface) Color.White.copy(alpha = 0.80f)
                    else ConduitColors.TextSecondary,
                    fontSize = 13.sp,
                )
            }
        }
        return
    }
    Box(
        modifier = Modifier
            .padding(vertical = 4.dp)
            .widthIn(max = 300.dp)
            .heightIn(max = 320.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = onOpenPicture != null) { onOpenPicture?.invoke(url) },
    ) {
        if (imageLoader != null) {
            AsyncImage(
                model = url,
                contentDescription = alt.ifBlank { null },
                imageLoader = imageLoader,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
                onError = { failed = true },
            )
        } else {
            AsyncImage(
                model = url,
                contentDescription = alt.ifBlank { null },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
                onError = { failed = true },
            )
        }
    }
}

@Composable
private fun ConduitCodeBlock(
    code: String,
    language: String?,
    usesAccentSurface: Boolean = false,
) {
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val isDark = AppearanceSettings.isDark

    var copyPulse by rememberCopyPulse(code)
    val copied = copyPulse > 0

    val allLines = remember(code) { code.split('\n') }
    val needsPreview = remember(code, allLines) {
        allLines.size > CODE_PREVIEW_LINES || code.length > CODE_PREVIEW_CHARS
    }
    var shownLineLimit by remember(code) {
        mutableIntStateOf(if (needsPreview) CODE_PREVIEW_LINES else allLines.size)
    }
    var shownCharLimit by remember(code) {
        mutableIntStateOf(if (needsPreview) CODE_PREVIEW_CHARS else code.length)
    }
    val displayedCode = remember(code, allLines, shownLineLimit, shownCharLimit, needsPreview) {
        val lineSliced = if (!needsPreview || shownLineLimit >= allLines.size) {
            code
        } else {
            allLines.take(shownLineLimit).joinToString("\n")
        }
        if (!needsPreview || lineSliced.length <= shownCharLimit) {
            lineSliced
        } else {
            lineSliced.substring(0, shownCharLimit)
        }
    }
    val hasMoreCode = displayedCode.length < code.length

    val palette = if (usesAccentSurface || isDark) CodePalette.Dark else CodePalette.Light
    val highlighted = remember(displayedCode, language, palette) {
        CodeHighlighter.highlight(displayedCode, language, palette)
    }
    val shape = RoundedCornerShape(14.dp)
    val bodyFill = when {
        usesAccentSurface -> Color.Black.copy(alpha = 0.24f)
        isDark -> Color(0xFF0E1118)
        else -> Color(0xFFF3F5FB)
    }
    val cardBorder = if (usesAccentSurface) Color.White.copy(alpha = 0.18f) else ConduitColors.CardStroke
    val headerFill = if (usesAccentSurface) Color.Black.copy(alpha = 0.14f) else ConduitColors.CardFill
    val dividerColor = if (usesAccentSurface) Color.White.copy(alpha = 0.14f) else ConduitColors.Divider
    val metaColor = if (usesAccentSurface) Color.White.copy(alpha = 0.80f) else ConduitColors.TextSecondary
    val copiedColor = if (usesAccentSurface) Color(0xFF8ADBA3) else ConduitColors.Success
    val moreColor = if (usesAccentSurface) Color.White else ConduitColors.Accent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(shape)
            .background(bodyFill, shape)
            .border(0.5.dp, cardBorder, shape),
    ) {
        DisableSelection {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerFill)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    tint = metaColor,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = language?.lowercase(Locale.ROOT) ?: tr("code"),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = metaColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText(language.orEmpty(), code))
                            Haptics.success(view)
                            copyPulse++
                        }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = tr("Copy code"),
                        tint = if (copied) copiedColor else metaColor,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (copied) tr("Copied") else tr("Copy"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (copied) copiedColor else metaColor,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                text = highlighted,
                fontFamily = FontFamily.Monospace,
                fontSize = CODE_TEXT_SIZE * device.textSize.scale,
                lineHeight = CODE_LINE_HEIGHT * device.textSize.scale,
                softWrap = false,
                color = palette.plain,
            )
        }
        if (hasMoreCode) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            val remainingLines = (allLines.size - shownLineLimit).coerceAtLeast(0)
            val remainingKb = ((code.length - displayedCode.length) / 1024).coerceAtLeast(1)
            val moreLabel = if (remainingLines > 0) {
                trf("Show more (%s lines remaining)", remainingLines)
            } else {
                trf("Show more (~%s KB remaining)", remainingKb)
            }
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            shownLineLimit = (shownLineLimit + CODE_SLICE_LINES).coerceAtMost(allLines.size)
                            shownCharLimit = (shownCharLimit + CODE_PREVIEW_CHARS).coerceAtMost(code.length)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = moreColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = moreLabel,
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = moreColor,
                    )
                }
            }
        }
    }
}

internal fun katexHtml(
    latex: String,
    display: Boolean,
    textColor: Color = Color(0xFFF5F5F7),
    isDark: Boolean = true,
): String {
    val escaped = latex
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("</", "<\\/")
    val displayStr = if (display) "true" else "false"
    val colorCss = textColor.css()
    val scheme = if (isDark) "dark" else "light"
    val pad = if (display) "8px 4px" else "2px 0"
    return """
        <!DOCTYPE html><html><head>
        <meta charset="utf-8">
        <meta name="color-scheme" content="$scheme">
        <link rel="stylesheet" href="/assets/katex/katex.min.css">
        <script src="/assets/katex/katex.min.js"></script>
        <style>
        html,body{margin:0;padding:0;background:transparent!important;color:$colorCss;overflow-x:auto;}
        body{padding:$pad;}
        .katex{color:$colorCss;}
        </style>
        </head><body>
        <div id="m"></div>
        <script>
        function report(){if(window.ConduitBridge){var h=Math.ceil(document.body.scrollHeight);if(h>0)window.ConduitBridge.reportHeight(h);}}
        try { katex.render("$escaped", document.getElementById('m'), {displayMode:$displayStr,throwOnError:false}); } catch(e){}
        setTimeout(report, 60);
        if(document.fonts&&document.fonts.ready){document.fonts.ready.then(report);}
        </script>
        </body></html>
    """.trimIndent()
}

internal fun mermaidHtml(
    code: String,
    textColor: Color = Color(0xFFF5F5F7),
    isDark: Boolean = true,
): String {
    val escaped = code.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val colorCss = textColor.css()
    val scheme = if (isDark) "dark" else "light"
    val mermaidTheme = if (isDark) "dark" else "default"
    return """
        <!DOCTYPE html><html><head>
        <meta charset="utf-8">
        <meta name="color-scheme" content="$scheme">
        <script src="/assets/mermaid/mermaid.min.js"></script>
        <style>
        html,body{margin:0;padding:8px;background:transparent!important;color:$colorCss;overflow-x:auto;}
        .mermaid svg{max-width:100%;height:auto;background:transparent!important;}
        </style>
        </head><body>
        <div class="mermaid">$escaped</div>
        <script>
        function report(){if(window.ConduitBridge){var h=Math.ceil(document.body.scrollHeight);if(h>0)window.ConduitBridge.reportHeight(h);}}
        try { mermaid.initialize({startOnLoad:false,theme:'$mermaidTheme'}); mermaid.run().then(report).catch(report); } catch(e){report();}
        setTimeout(report, 400);
        </script>
        </body></html>
    """.trimIndent()
}

internal fun wrapHtml(
    html: String,
    textColor: Color = Color(0xFFF5F5F7),
    accentColor: Color = Color(0xFFE0AA47),
    isDark: Boolean = true,
): String {
    val colorCss = textColor.css()
    val accentCss = accentColor.css()
    val scheme = if (isDark) "dark" else "light"
    val baseStyle = "<meta name=\"color-scheme\" content=\"$scheme\">" +
        "<style>html,body{background:transparent;color:$colorCss;font-family:-apple-system,BlinkMacSystemFont,'Roboto',sans-serif;margin:0;padding:8px;line-height:1.45;}a{color:$accentCss;}</style>"
    val bridge = "<script>window.hermes={maxLength:500,send:function(){return Promise.resolve({ok:false,error:'undelivered'})}};setTimeout(function(){if(window.ConduitBridge)window.ConduitBridge.reportHeight(Math.ceil(document.body.scrollHeight));},200);</script>"
    return if (html.contains("<html", ignoreCase = true)) {
        val withHead = if (html.contains("<head>", ignoreCase = true)) {
            html.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>$baseStyle")
        } else {
            html
        }
        if (withHead.contains("</body", ignoreCase = true)) {
            withHead.replace(Regex("</body>", RegexOption.IGNORE_CASE), "$bridge</body>")
        } else {
            withHead + bridge
        }
    } else {
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">$baseStyle</head><body>$html$bridge</body></html>"
    }
}
