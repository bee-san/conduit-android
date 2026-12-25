package app.conduit.android.ui.cards

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.conduit.android.data.HtmlPreviewDocument
import app.conduit.android.data.PageStore
import app.conduit.android.data.PagesApi
import app.conduit.android.proto.CardReview
import app.conduit.android.ui.noAutofill
import app.conduit.android.proto.CardReviewDecision
import app.conduit.android.proto.CardReviewLayout
import app.conduit.android.proto.CardReviewMark
import app.conduit.android.proto.CardReviewMarkKind
import app.conduit.android.proto.CardReviewOption
import app.conduit.android.proto.CardReviewRound
import app.conduit.android.proto.CardReviewSettled
import app.conduit.android.proto.ReviewCard
import app.conduit.android.proto.ReviewRounds
import app.conduit.android.proto.ReviewCards
import app.conduit.android.ui.ConduitIcons
import app.conduit.android.ui.LocalPageStores
import app.conduit.android.ui.LocalPages
import app.conduit.android.ui.WebRender
import app.conduit.android.ui.css
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import coil3.compose.AsyncImage
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/*
 * How a review card looks (iOS `Conduit/Cards/RichReviewCardViews.swift`): a
 * quick pick draws its options in the chat to tap one and send it; a review
 * lists its decisions and opens the review sheet, where each option's page
 * draws at a phone, tablet or desktop width, light or dark, and each decision
 * is marked Approve, Change or Skip with a note. A round already marked, and
 * earlier rounds, open read-only with their marks.
 */

/**
 * What a card's Send and marks go through (iOS `RichCardActionContext`,
 * `RichComposedCard.swift:203-280`): the open chat's prompt send, while the
 * composer holds no draft. Null where only looking works (a card drawn with
 * no chat around it).
 */
data class CardActions(
    /** A send goes in the composer's place, so it waits for an empty one. */
    val composerEmpty: Boolean,
    /** Hermes is free and connected, as iOS' `canSend` (`RichComposedCard.swift:214-217`). */
    val canSend: Boolean,
    /** Posts the marks as a tap, then sends the user's message about them. */
    val tap: suspend (body: JsonObject, message: String) -> Boolean,
    /** Sends a message as the user's, as a board's follow-up does (`RichCardActionContext.send`). */
    val send: (text: String) -> Unit = {},
    /** Puts a board's follow-up in the composer instead. */
    val edit: (text: String) -> Unit = {},
    /**
     * The chat these cards are in, which keeps what was typed and tapped on
     * one chat's card from showing on the same card in another
     * (`RichCardActionContext.chat`).
     */
    val chat: String = "",
    /** Keeps the chat's checklist ticks on the host; null keeps them on this phone. */
    val checklists: ChecklistSync? = null,
    /** Where an interactive card keeps its state; null starts it from the card's own values each time. */
    val cardState: CardStateAccess? = null,
    /**
     * Where a button's tap runs, so it finishes after its row scrolls away or
     * its tab is switched (iOS runs it in a task of its own). Null runs it in
     * the row's scope.
     */
    val scope: CoroutineScope? = null,
)

/** The open chat's way to work a card, as iOS' `richCardActions` environment value. */
val LocalCardActions = compositionLocalOf<CardActions?> { null }

/** A review card, by the kind's view (`RichReviewCard`, `RichReviewCardViews.swift:15-290`). */
@Composable
fun ReviewCardView(card: ReviewCard) {
    val actions = LocalCardActions.current
    val review = card.review
    val state = remember(card) { ReviewCardState(card) }
    var reviewing by remember(card) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(card) { state.load() }

    CardFrame(title = card.title, source = card.source) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ReviewHeader(review)
            if (review.isQuickPick) {
                QuickPick(
                    decision = review.decisions.first(),
                    state = state,
                    actions = actions,
                    onPick = { option -> state.picked = option },
                    onSend = {
                        val picked = state.picked ?: return@QuickPick
                        scope.launch {
                            state.send(
                                marks = mapOf(
                                    review.decisions.first().id to CardReviewMark(
                                        kind = CardReviewMarkKind.Approve,
                                        option = picked,
                                        note = state.note,
                                    ),
                                ),
                                note = "",
                                actions = actions,
                                onSent = { scope.launch { state.load() } },
                            )
                        }
                    },
                )
            } else {
                DecisionRows(review.decisions, state.round)
            }
            SettledLines(review.settled)
            if (state.failed) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("The options couldn't be loaded."), color = ConduitColors.TextSecondary, fontSize = 13.sp)
                    TryAgain { scope.launch { state.load() } }
                }
            } else if (state.stale) {
                TryAgain { scope.launch { state.load() } }
            }
            Footer(
                review = review,
                sent = state.isSent,
                canReview = actions != null,
                onReview = { reviewing = true },
            )
        }
    }

    if (reviewing) {
        ReviewSheet(
            card = card,
            actions = actions,
            onSent = { scope.launch { state.load() } },
            onClose = { reviewing = false },
        )
    }
    state.fullScreen?.let { page ->
        FullPage(page, onClose = { state.fullScreen = null })
    }
}

// MARK: - The card's parts (`RichReviewCardViews.swift:324-480`)

/** "Pick one", or the review's round, and the workstream it's for (`RichReviewHeader`). */
@Composable
private fun ReviewHeader(review: CardReview) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            if (review.isQuickPick) ConduitIcons.HandTap else ConduitIcons.RectangleSplit,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = ConduitColors.Accent,
        )
        Text(
            text = reviewHeaderText(review.isQuickPick, review.round),
            color = ConduitColors.Accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.weight(1f))
        review.forRef?.let { ref ->
            Text(
                text = reviewForText(ref),
                color = Color(0xFF0A84FF),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xFF0A84FF).copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** A mark sent on a decision, as its row shows it (`RichReviewMarkBadge`). */
@Composable
private fun ReviewMarkBadge(mark: CardReviewMark, decision: CardReviewDecision) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            reviewMarkSymbol(mark.kind),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = reviewMarkColor(mark.kind),
        )
        Text(
            text = reviewMarkWord(mark.kind),
            color = reviewMarkColor(mark.kind),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (mark.kind != CardReviewMarkKind.Skip) {
            decision.option(mark.option)?.let { option ->
                Text(
                    text = option.id,
                    color = reviewMarkColor(mark.kind),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** Decisions an earlier round settled (`RichReviewSettledLines`). */
@Composable
private fun SettledLines(settled: List<CardReviewSettled>) {
    if (settled.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        settled.forEach { entry ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    if (entry.approved) ConduitIcons.CheckCircle else ConduitIcons.ForwardCircle,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = if (entry.approved) ConduitColors.Success else ConduitColors.TextSecondary,
                )
                Text(text = settledText(entry.title, entry.choice), color = ConduitColors.TextPrimary, fontSize = 13.sp)
                Text(
                    text = settledWord(entry.approved),
                    color = ConduitColors.TextSecondary,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

/** The decisions a review lists, with the marks a sent round carries (`RichReviewCard.decisionRows`). */
@Composable
private fun DecisionRows(decisions: List<CardReviewDecision>, round: CardReviewRound?) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        decisions.forEach { decision ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ConduitColors.TextPrimary.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text(
                    text = tr(decision.title),
                    color = ConduitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                val mark = round?.marks?.get(decision.id)
                if (mark != null) {
                    ReviewMarkBadge(mark, decision)
                } else {
                    Text(
                        text = decision.options.joinToString(" · ") { it.id },
                        color = ConduitColors.TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

/** A retry for a round the host couldn't be asked for (`RichReviewCardViews.swift:50-61`). */
@Composable
private fun TryAgain(onClick: () -> Unit) {
    Text(
        text = tr("Try again"),
        color = ConduitColors.Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

/** "Sent", and the Review button that opens the options (`RichReviewCardViews.swift:187-221`). */
@Composable
private fun Footer(review: CardReview, sent: Boolean, canReview: Boolean, onReview: () -> Unit) {
    if (review.isQuickPick && !sent) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (sent) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                    ConduitIcons.Checkmark,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = ConduitColors.TextSecondary,
                )
                Text(
                    text = tr("Sent"),
                    color = ConduitColors.TextSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (!review.isQuickPick && canReview) {
            ReviewPill(text = tr("Review"), filled = !sent, onClick = onReview)
        }
    }
}

/** A capsule button, accent filled or a wash of it (`RichReviewCardViews.swift:209-216`). */
@Composable
private fun ReviewPill(text: String, filled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (filled) ConduitColors.Accent else ConduitColors.Accent.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (filled) Color.White else ConduitColors.Accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

// MARK: - A quick pick (`RichReviewCardViews.swift:97-161, 420-480`)

@Composable
private fun QuickPick(
    decision: CardReviewDecision,
    state: ReviewCardState,
    actions: CardActions?,
    onPick: (String) -> Unit,
    onSend: () -> Unit,
) {
    val canPick = !state.isSent && actions != null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        decision.text?.let { text ->
            Text(text = text, color = ConduitColors.TextSecondary, fontSize = 15.sp)
        }
        OptionGrid(
            decision = decision,
            round = state.round,
            selected = state.shownPick(decision),
            canPick = canPick,
            onPick = onPick,
            onExpand = { option, html -> state.fullScreen = CardFullPage(option, html) },
        )
        if (!state.isSent && state.known && actions != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReviewNoteField(
                    value = state.note,
                    placeholder = tr("Add a note (optional)"),
                    maxLines = 4,
                    onValueChange = { state.note = CardReviewMark.capped(it) },
                    modifier = Modifier.weight(1f),
                )
                SendPill(
                    enabled = state.picked != null && !state.sending && actions.canSend && actions.composerEmpty,
                    sending = state.sending,
                    onClick = onSend,
                )
            }
        }
    }
}

/** The options, as many to a row as fit 100 dp each (`LazyVGrid(.adaptive(minimum: 100))`). */
@Composable
private fun OptionGrid(
    decision: CardReviewDecision,
    round: CardReviewRound?,
    selected: String?,
    canPick: Boolean,
    onPick: (String) -> Unit,
    onExpand: (CardReviewOption, String?) -> Unit,
) {
    val html = remember(round, decision.id) {
        decision.options.associate { it.id to round?.page(decision.id, it.id) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = max(1, ((maxWidth.value + 8f) / 108f).toInt())
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            decision.options.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { option ->
                        OptionTile(
                            option = option,
                            html = html[option.id],
                            selected = selected == option.id,
                            canPick = canPick,
                            onPick = { onPick(option.id) },
                            onExpand = { onExpand(option, html[option.id]) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** One option of a quick pick: its picture or page, label and line (`RichReviewOptionTile`). */
@Composable
private fun OptionTile(
    option: CardReviewOption,
    html: String?,
    selected: Boolean,
    canPick: Boolean,
    onPick: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) ConduitColors.Accent.copy(alpha = 0.10f) else ConduitColors.TextPrimary.copy(alpha = 0.04f))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) ConduitColors.Accent else ConduitColors.TextPrimary.copy(alpha = 0.10f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(enabled = canPick, onClick = onPick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(9.dp))
                .clipToBounds(),
        ) {
            ReviewPreview(option = option, html = html, width = ReviewWidth.Phone, light = null)
            // The page doesn't take touches here; the tile picks and this opens.
            Box(Modifier.matchParentSize().clickable(enabled = canPick, onClick = onPick))
            ExpandButton(
                onClick = onExpand,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = option.name,
                color = ConduitColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (selected) {
                Icon(
                    ConduitIcons.Checkmark,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = ConduitColors.Accent,
                )
            }
        }
        option.text?.let { text ->
            Text(
                text = text,
                color = ConduitColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The button that opens an option full screen (`RichReviewCardViews.swift:436-445`). */
@Composable
private fun ExpandButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(ConduitColors.SurfaceVariant.copy(alpha = 0.85f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            ConduitIcons.Expand,
            contentDescription = tr("Open full screen"),
            modifier = Modifier.size(12.dp),
            tint = ConduitColors.TextPrimary,
        )
    }
}

/** The Send of a quick pick: a capsule that fills with the accent (`RichReviewCardViews.swift:140-161`). */
@Composable
private fun SendPill(enabled: Boolean, sending: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(ConduitColors.Accent.copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (sending) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = Color.White,
            )
        }
        Text(text = tr("Send"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

// MARK: - An option's page (`RichReviewCardViews.swift:482-589`)

/** The widths a page can be drawn at, as on the device it's for (`RichReviewWidth`). */
enum class ReviewWidth(val css: Float, val symbol: ImageVector, private val titleEn: String) {
    Phone(390f, ConduitIcons.Iphone, "Phone"),
    Tablet(820f, ConduitIcons.Ipad, "Tablet"),
    Desktop(1280f, ConduitIcons.Desktop, "Desktop"),;
    val title: String get() = tr(titleEn)
}

internal fun reviewWidthCss(width: ReviewWidth): Float = width.css

internal fun reviewWidthTitle(width: ReviewWidth): String = width.title

/** An option drawn small: a picture, or its page laid out at a device's width (`RichReviewPreview`). */
@Composable
private fun ReviewPreview(
    option: CardReviewOption,
    html: String?,
    width: ReviewWidth,
    light: Boolean?,
    modifier: Modifier = Modifier,
) {
    val url = option.url
    when {
        url != null -> AsyncImage(
            model = url,
            contentDescription = option.name,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize(),
        )
        html != null -> PagePreview(html = html, width = width, light = light, modifier = modifier)
        else -> Box(
            modifier = modifier
                .fillMaxSize()
                .background(ConduitColors.TextPrimary.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = ConduitColors.Accent,
            )
        }
    }
}

/** A page laid out at [width]'s CSS width and scaled down to fit (`RichReviewPreview`'s GeometryReader). */
@Composable
private fun PagePreview(html: String, width: ReviewWidth, light: Boolean?, modifier: Modifier = Modifier) {
    val theme = previewTheme(light)
    val framed = remember(html, theme) { HtmlPreviewDocument.framed(html, theme) }
    val background = light?.let { if (it) Color.White else Color.Black } ?: Color.Transparent
    BoxWithConstraints(modifier.background(background).clipToBounds()) {
        val cssWidth = reviewWidthCss(width)
        val scale = min(1f, maxWidth.value / cssWidth)
        Box(Modifier.fillMaxSize()) {
            WebRender(
                html = framed,
                modifier = Modifier
                    .width(cssWidth.dp)
                    .graphicsLayer(scaleX = scale, scaleY = scale, transformOrigin = TransformOrigin(0f, 0f)),
            )
        }
    }
}

/** The app's colors handed to an option's page (`HTMLPreviewTheme`, HTMLPreviewBlock.swift:483-509). */
@Composable
private fun previewTheme(light: Boolean?): HtmlPreviewDocument.HtmlPreviewTheme {
    val scheme = MaterialTheme.colorScheme
    val isLight = light ?: (scheme.background.luminance() > 0.5f)
    return remember(isLight, scheme.background, scheme.onBackground, scheme.onSurfaceVariant, scheme.primary, scheme.outline, scheme.surface) {
        HtmlPreviewDocument.HtmlPreviewTheme(
            light = isLight,
            foreground = scheme.onBackground.css(),
            mutedForeground = scheme.onSurfaceVariant.css(),
            accent = scheme.primary.css(),
            border = scheme.outline.css(),
            card = scheme.surface.css(),
        )
    }
}

/** An option full screen, where its page can be touched, scrolled and zoomed (`RichReviewFullScreen`). */
private data class CardFullPage(val option: CardReviewOption, val html: String?, val light: Boolean? = null)

@Composable
private fun FullPage(page: CardFullPage, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(page.light?.let { if (it) Color.White else Color.Black } ?: ConduitColors.Background),
        ) {
            Box(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp)) {
                Text(
                    text = page.option.name,
                    color = ConduitColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp),
                )
                Text(
                    text = tr("Done"),
                    color = ConduitColors.Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clickable(onClick = onClose)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
            val html = page.html
            if (html != null) {
                val theme = previewTheme(page.light)
                val framed = remember(html, theme) { HtmlPreviewDocument.framed(html, theme) }
                WebRender(
                    html = framed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .navigationBarsPadding(),
                )
            } else {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    val url = page.option.url
                    if (url != null) {
                        AsyncImage(
                            model = url,
                            contentDescription = page.option.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                        )
                    } else {
                        ReviewPreview(
                            option = page.option,
                            html = null,
                            width = ReviewWidth.Phone,
                            light = page.light,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

// MARK: - The review sheet (`RichReviewCardViews.swift:591-1011`)

@Composable
private fun ReviewSheet(card: ReviewCard, actions: CardActions?, onSent: () -> Unit, onClose: () -> Unit) {
    val review = card.review
    val state = remember(card) { ReviewSheetState(card) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.roundNumber) { state.load() }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ConduitColors.Background)
                .statusBarsPadding(),
        ) {
            SheetBar(
                title = reviewTitle(card.title),
                state = state,
                onClose = onClose,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DecisionStrip(state = state, actions = actions)
                HorizontalDivider(color = ConduitColors.SurfaceVariant)
            }
            val editable = state.editable(actions)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                state.decisions.getOrNull(state.decisionIndex)?.let { decision ->
                    SheetDecision(
                        decision = decision,
                        review = review,
                        state = state,
                        editable = editable,
                        onChoose = { option -> state.choose(option, decision) },
                        onMark = { kind -> state.mark(kind, decision) },
                        onExpand = { option, html -> state.fullScreen = CardFullPage(option, html, state.light) },
                    )
                }
                if (state.failed) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("The options couldn't be loaded."), color = ConduitColors.TextSecondary, fontSize = 13.sp)
                        TryAgain { scope.launch { state.load() } }
                    }
                } else if (state.stale) {
                    TryAgain { scope.launch { state.load() } }
                }
                if (state.roundNumber == review.round) {
                    SettledLines(review.settled)
                }
                val sentNote = state.loaded?.note
                if (editable) {
                    ReviewNoteField(
                        value = state.note,
                        placeholder = tr("Note on this round (optional)"),
                        maxLines = 5,
                        onValueChange = { state.note = CardReviewMark.capped(it) },
                    )
                } else if (sentNote != null) {
                    Text(text = sentNote, color = ConduitColors.TextSecondary, fontSize = 13.sp)
                }
            }
            if (editable) {
                SheetSendBar(
                    ready = state.marks.values.any { it.isComplete } && !state.sending,
                    enabled = actions != null && actions.canSend && actions.composerEmpty,
                    onSend = {
                        scope.launch {
                            state.send(
                                marks = state.marks,
                                note = state.note,
                                actions = actions,
                                onSent = {
                                    onSent()
                                    onClose()
                                },
                            )
                        }
                    },
                )
            }
        }
    }
    state.fullScreen?.let { page ->
        FullPage(page, onClose = { state.fullScreen = null })
    }
}

/** The sheet's bar: Close, the card's title, and the width, look and round menus (`RichReviewSheet.toolbar`). */
@Composable
private fun SheetBar(title: String, state: ReviewSheetState, onClose: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        Text(
            text = tr(title),
            color = ConduitColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
        )
        Text(
            text = tr("Close"),
            color = ConduitColors.Accent,
            fontSize = 16.sp,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .clickable(onClick = onClose)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        )
        Box(Modifier.align(Alignment.CenterEnd)) {
            var menuOpen by remember { mutableStateOf(false) }
            Icon(
                state.width.symbol,
                contentDescription = tr("Width"),
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .size(22.dp)
                    .clickable { menuOpen = true },
                tint = ConduitColors.Accent,
            )
            ConduitDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                MenuLabel(tr("Width"))
                ReviewWidth.entries.forEach { width ->
                    DropdownMenuItem(
                        text = { Text(reviewWidthTitle(width)) },
                        leadingIcon = { Icon(width.symbol, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (width == state.width) Icon(ConduitIcons.Checkmark, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        onClick = {
                            state.width = width
                            menuOpen = false
                        },
                    )
                }
                HorizontalDivider()
                MenuLabel(tr("Appearance"))
                listOf<Pair<String, Boolean?>>(
                    "Automatic" to null,
                    "Light" to true,
                    "Dark" to false,
                ).forEach { (label, choice) ->
                    DropdownMenuItem(
                        text = { Text(tr(label)) },
                        trailingIcon = {
                            if (choice == state.light) Icon(ConduitIcons.Checkmark, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        onClick = {
                            state.light = choice
                            menuOpen = false
                        },
                    )
                }
                if (state.review.round > 1) {
                    HorizontalDivider()
                    MenuLabel(tr("Round"))
                    (state.review.round downTo 1).forEach { number ->
                        DropdownMenuItem(
                            text = { Text(trf("Round %s", number)) },
                            trailingIcon = {
                                if (number == state.roundNumber) {
                                    Icon(ConduitIcons.Checkmark, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            },
                            onClick = {
                                state.shownRound = number
                                state.decisionIndex = 0
                                menuOpen = false
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuLabel(text: String) {
    Text(
        text = text,
        color = ConduitColors.TextSecondary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** The decisions, in a strip to switch between (`RichReviewSheet.decisionStrip`). */
@Composable
private fun DecisionStrip(state: ReviewSheetState, actions: CardActions?) {
    val editable = state.editable(actions)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.decisions.forEachIndexed { index, decision ->
            val selected = index == state.decisionIndex
            val mark = state.shownMark(decision, editable)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (selected) ConduitColors.Accent.copy(alpha = 0.16f) else ConduitColors.TextPrimary.copy(alpha = 0.06f),
                    )
                    .clickable { state.decisionIndex = index }
                    .defaultMinSize(minHeight = 36.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (mark != null) {
                    Icon(
                        reviewMarkSymbol(mark.kind),
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = reviewMarkColor(mark.kind),
                    )
                }
                Text(
                    text = tr(decision.title),
                    color = ConduitColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One decision, as its layout draws it (`RichReviewSheet.decisionView`). */
@Composable
private fun SheetDecision(
    decision: CardReviewDecision,
    review: CardReview,
    state: ReviewSheetState,
    editable: Boolean,
    onChoose: (String) -> Unit,
    onMark: (CardReviewMarkKind) -> Unit,
    onExpand: (CardReviewOption, String?) -> Unit,
) {
    val html = remember(state.loaded, decision.id) {
        decision.options.associate { it.id to state.loaded?.page(decision.id, it.id) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        decision.text?.let { text ->
            Text(text = text, color = ConduitColors.TextSecondary, fontSize = 15.sp)
        }
        when (decision.layout) {
            CardReviewLayout.Side -> Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                decision.options.forEach { option ->
                    OptionPanel(
                        option = option,
                        html = html[option.id],
                        selected = state.choice(decision, editable) == option.id,
                        width = state.width,
                        light = state.light,
                        modifier = Modifier.width(260.dp),
                        onChoose = { onChoose(option.id) },
                        onExpand = { onExpand(option, html[option.id]) },
                    )
                }
            }
            CardReviewLayout.Switch, CardReviewLayout.BeforeAfter -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedPicker(
                    decision = decision,
                    selected = state.choice(decision, editable),
                    onChoose = onChoose,
                )
                decision.option(state.choice(decision, editable))?.let { option ->
                    OptionPanel(
                        option = option,
                        html = html[option.id],
                        selected = true,
                        width = state.width,
                        light = state.light,
                        modifier = Modifier.fillMaxWidth(),
                        onChoose = { onChoose(option.id) },
                        onExpand = { onExpand(option, html[option.id]) },
                    )
                }
            }
        }
        val shown = state.shownMark(decision, editable)
        when {
            editable -> MarkControls(decision = decision, state = state, onMark = onMark)
            shown != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ReviewMarkBadge(shown, decision)
                if (shown.note.isNotEmpty()) {
                    Text(text = shown.note, color = ConduitColors.TextSecondary, fontSize = 13.sp)
                }
            }
            state.roundNumber != review.round || state.loaded?.wasSent == true -> Text(
                text = tr("Not marked"),
                color = ConduitColors.TextSecondary,
                fontSize = 13.sp,
            )
        }
    }
}

/** Side-by-side option, or the one a switch shows: its page at the width picked (`optionPanel`). */
@Composable
private fun OptionPanel(
    option: CardReviewOption,
    html: String?,
    selected: Boolean,
    width: ReviewWidth,
    light: Boolean?,
    modifier: Modifier = Modifier,
    onChoose: () -> Unit,
    onExpand: () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .clip(RoundedCornerShape(12.dp))
                .clipToBounds()
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) ConduitColors.Accent else ConduitColors.TextPrimary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                ),
        ) {
            ReviewPreview(option = option, html = html, width = width, light = light)
            Box(Modifier.matchParentSize().clickable(onClick = onChoose))
            ExpandButton(
                onClick = onExpand,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = option.name,
                color = ConduitColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (option.recommended) {
                Text(
                    text = tr("Recommended"),
                    color = ConduitColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ConduitColors.Accent.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        option.text?.let { text ->
            Text(text = text, color = ConduitColors.TextSecondary, fontSize = 13.sp)
        }
    }
}

/** One at a time: a segmented picker of the options (`oneAtATime`). */
@Composable
private fun SegmentedPicker(decision: CardReviewDecision, selected: String, onChoose: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(ConduitColors.TextPrimary.copy(alpha = 0.06f))
            .padding(2.dp),
    ) {
        decision.options.forEachIndexed { index, option ->
            val on = option.id == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (on) ConduitColors.SurfaceVariant else Color.Transparent)
                    .clickable { onChoose(option.id) }
                    .defaultMinSize(minHeight = 32.dp)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (decision.layout == CardReviewLayout.BeforeAfter && decision.options.size == 2) {
                        if (index == 0) tr("Before") else tr("After")
                    } else {
                        option.id
                    },
                    color = if (on) ConduitColors.TextPrimary else ConduitColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Approve, Change or Skip, then a note (`markControls`). */
@Composable
private fun MarkControls(decision: CardReviewDecision, state: ReviewSheetState, onMark: (CardReviewMarkKind) -> Unit) {
    val mark = state.marks[decision.id]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CardReviewMarkKind.entries.forEach { kind ->
                val on = mark?.kind == kind
                val color = reviewMarkColor(kind)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) color else ConduitColors.TextPrimary.copy(alpha = 0.06f))
                        .clickable { onMark(kind) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        reviewMarkSymbol(kind),
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = if (on) Color.White else color,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = reviewMarkWord(kind),
                        color = if (on) Color.White else color,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
        if (mark != null && mark.kind != CardReviewMarkKind.Skip) {
            decision.option(mark.option)?.let { option ->
                Text(text = option.name, color = ConduitColors.TextSecondary, fontSize = 13.sp)
            }
        }
        // A note goes with a mark: typing one never marks the decision.
        if (mark != null) {
            ReviewNoteField(
                value = mark.note,
                placeholder = tr("Add a note (optional)"),
                maxLines = 4,
                onValueChange = { text ->
                    state.marks = state.marks + (decision.id to mark.copy(note = CardReviewMark.capped(text)))
                },
            )
        }
    }
}

/** The sheet's Send: the marks go, and the sheet stays up until they land (`sendBar`). */
@Composable
private fun SheetSendBar(ready: Boolean, enabled: Boolean, onSend: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(ConduitColors.Surface)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(ConduitColors.Accent.copy(alpha = if (ready) 1f else 0.4f))
                .clickable(enabled = ready && enabled, onClick = onSend)
                .defaultMinSize(minHeight = 50.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = tr("Send"), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A note's field, its corners rounded as the system's (`TextField(.roundedBorder)`). */
@Composable
private fun ReviewNoteField(
    value: String,
    placeholder: String,
    maxLines: Int,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = {
            Text(text = tr(placeholder), color = ConduitColors.TextSecondary, fontSize = 14.sp)
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
        shape = RoundedCornerShape(10.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            cursorColor = ConduitColors.Accent,
        ),
        minLines = 1,
        maxLines = maxLines,
        modifier = modifier
            .fillMaxWidth()
            .noAutofill()
            .border(1.dp, ConduitColors.TextPrimary.copy(alpha = 0.12f), RoundedCornerShape(10.dp)),
    )
}

// MARK: - The card's state (`RichReviewCard.body`'s @State and `load`)

/** One card's pick, note and round, kept for the card it was done on. */
private class ReviewCardState(val card: ReviewCard) {
    val review: CardReview get() = card.review

    var round by mutableStateOf<CardReviewRound?>(null)
    var failed by mutableStateOf(false)
    /** The host has said whether the round was answered (on another device, say). */
    var known by mutableStateOf(false)
    /** The round shows (kept, or from its pictures), but the host couldn't be asked. */
    var stale by mutableStateOf(false)
    var sending by mutableStateOf(false)
    var sent by mutableStateOf(false)
    var picked by mutableStateOf<String?>(null)
    var note by mutableStateOf("")
    var fullScreen by mutableStateOf<CardFullPage?>(null)

    /** Counts reads, so a retry's older read can't overwrite a newer one's answer. */
    private var reads = 0

    val isSent: Boolean get() = sent || round?.wasSent == true

    /** The pick shown selected: the user's, or the one sent. */
    fun shownPick(decision: CardReviewDecision): String? =
        round?.marks?.get(decision.id)?.option ?: picked

    suspend fun load() {
        // A kept round draws at once; one not yet answered is asked again,
        // since another device may have answered it since, but not each time
        // the row scrolls back: within `rowFreshFor` of its last read the
        // kept one stands (issue 2149).
        reads += 1
        val read = reads
        val kept = ReviewRounds.shared.kept(review.id, review.round)
        known = false
        if (kept != null) {
            round = kept
            failed = false
            if (kept.wasSent) {
                known = true
                stale = false
                return
            }
        }
        val loaded = ReviewRounds.shared.round(
            review.id,
            review.round,
            fresh = kept != null,
            freshFor = ReviewRounds.rowFreshFor,
        )
        if (read != reads) return
        if (loaded != null) {
            round = loaded
            failed = false
            known = true
            stale = false
        } else {
            // Pictures draw without the host; pages need it.
            failed = kept == null && review.hasPages
            known = false
            // A shown round the host couldn't answer for can be asked again.
            stale = !failed
        }
    }

    /** Posts the marks, then the user's message about them (iOS `RichReviewSender.send`). */
    suspend fun send(
        marks: Map<String, CardReviewMark>,
        note: String,
        actions: CardActions?,
        onSent: () -> Unit,
    ) {
        sending = true
        if (sendReview(card, marks, note, actions, onSent)) sent = true
        sending = false
    }
}

/** The review sheet's state (iOS `RichReviewSheet`'s @State and `load`). */
private class ReviewSheetState(val card: ReviewCard) {
    val review: CardReview get() = card.review

    var shownRound by mutableStateOf<Int?>(null)
    var loaded by mutableStateOf<CardReviewRound?>(null)
    var failed by mutableStateOf(false)
    /** The host answered for the card's round this time the sheet opened. */
    var answered by mutableStateOf(false)
    /** The round shows (read before, or from its pictures), but the host couldn't be asked. */
    var stale by mutableStateOf(false)
    var decisionIndex by mutableIntStateOf(0)
    var sending by mutableStateOf(false)
    /** The option each decision shows, by round and decision id. */
    var choices by mutableStateOf<Map<String, String>>(emptyMap())
    var marks by mutableStateOf<Map<String, CardReviewMark>>(emptyMap())
    var note by mutableStateOf("")
    var width by mutableStateOf(ReviewWidth.Phone)
    var light by mutableStateOf<Boolean?>(null)
    var fullScreen by mutableStateOf<CardFullPage?>(null)

    /** Counts reads, so a retry's older read can't overwrite a newer one's answer. */
    private var reads = 0

    val roundNumber: Int get() = shownRound ?: review.round

    /** The round's decisions: the card's for its own round, the host's for an earlier one. */
    val decisions: List<CardReviewDecision>
        get() = if (roundNumber == review.round) review.decisions else loaded?.decisions.orEmpty()

    /**
     * Marks go only on the card's own round, once, and only once the host
     * has said whether it was already answered (on another device, say).
     */
    fun editable(actions: CardActions?): Boolean =
        actions != null && !sending && roundNumber == review.round && answered && loaded?.wasSent != true

    /** The mark a decision shows: the sheet's while it's editable, the host's otherwise. */
    fun shownMark(decision: CardReviewDecision, editable: Boolean): CardReviewMark? =
        if (editable) marks[decision.id] else loaded?.marks?.get(decision.id)

    /** The option shown is kept per round, so browsing an earlier round leaves this round's as they were. */
    fun choice(decision: CardReviewDecision, editable: Boolean): String {
        choices["$roundNumber/${decision.id}"]?.let { return it }
        // A round already marked opens on the option its mark names.
        if (!editable) {
            shownMark(decision, editable = false)?.option
                ?.takeIf { marked -> decision.options.any { it.id == marked } }
                ?.let { return it }
        }
        return decision.options.firstOrNull { it.recommended }?.id ?: decision.options.first().id
    }

    fun choose(option: String, decision: CardReviewDecision) {
        choices = choices + ("$roundNumber/${decision.id}" to option)
        // An approval or a change follows the option shown, on the round being marked.
        val mark = marks[decision.id]
        if (roundNumber == review.round && mark != null && mark.kind != CardReviewMarkKind.Skip) {
            marks = marks + (decision.id to mark.copy(option = option))
        }
    }

    fun mark(kind: CardReviewMarkKind, decision: CardReviewDecision) {
        val existing = marks[decision.id]
        if (existing != null && existing.kind == kind && existing.note.isEmpty()) {
            marks = marks - decision.id
            return
        }
        val base = existing ?: CardReviewMark(kind = kind)
        marks = marks + (
            decision.id to base.copy(
                kind = kind,
                option = if (kind == CardReviewMarkKind.Skip) null else choice(decision, editable = true),
            )
            )
        // On to the next decision not marked yet.
        if (kind != CardReviewMarkKind.Change) {
            val next = decisions.indices.firstOrNull { index ->
                index > decisionIndex && marks[decisions[index].id] == null
            }
            if (next != null) decisionIndex = next
        }
    }

    suspend fun load() {
        // A round the user has since left doesn't answer for the one shown.
        val number = roundNumber
        reads += 1
        val read = reads
        answered = false
        val loadedRound = ReviewRounds.shared.round(review.id, number, fresh = number == review.round)
        if (number != roundNumber || read != reads) return
        if (loadedRound != null) {
            loaded = loadedRound
            failed = false
            answered = number == review.round
            stale = false
        } else {
            // A round read before still shows, to look at; marking waits for the host.
            loaded = ReviewRounds.shared.kept(review.id, number)
            failed = loaded == null && (review.hasPages || number != review.round)
            answered = false
            stale = !failed
        }
    }

    /** The marks' send, kept from a second tap while it's on its way. */
    suspend fun send(marks: Map<String, CardReviewMark>, note: String, actions: CardActions?, onSent: () -> Unit) {
        if (sending) return
        sending = true
        sendReview(card, marks, note, actions, onSent)
        sending = false
    }
}

/**
 * Posts a review's marks as a tap, then the user's message about them (iOS
 * `RichReviewSender.send`, `RichReviewCardViews.swift:292-321`). True when
 * the host took them.
 */
private suspend fun sendReview(
    card: ReviewCard,
    marks: Map<String, CardReviewMark>,
    note: String,
    actions: CardActions?,
    onSent: () -> Unit,
): Boolean {
    if (actions == null || !actions.canSend || !actions.composerEmpty) return false
    if (marks.values.none { it.isComplete }) return false
    val review = card.review
    val body = ReviewCards.body(card, review, marks, note)
    val message = ReviewCards.message(review, marks, card.title)
    if (!actions.tap(body, message)) return false
    ReviewRounds.shared.forget(review.id, review.round)
    onSent()
    return true
}

// MARK: - The words (`RichReviewCardViews.swift:324-511`)

/** The header's words: "Pick one", or "Review · Round 2". */
internal fun reviewHeaderText(quickPick: Boolean, round: Int): String =
    if (quickPick) tr("Pick one") else "Review · Round $round"

/** The workstream's capsule: "For W3". */
internal fun reviewForText(ref: String): String = trf("For %s", ref)

/** A mark's word (`RichReviewMarkBadge.word`). */
internal fun reviewMarkWord(kind: CardReviewMarkKind): String = when (kind) {
    CardReviewMarkKind.Approve -> tr("Approve")
    CardReviewMarkKind.Change -> tr("Change")
    CardReviewMarkKind.Skip -> tr("Skip")
}

/** A settled decision's word (`RichReviewSettledLines`). */
internal fun settledWord(approved: Boolean): String = if (approved) tr("Approved earlier") else tr("Skipped earlier")

/** A settled decision as it reads: "Icons: Outline". */
internal fun settledText(title: String, choice: String?): String =
    if (choice != null) "$title: $choice" else title

/** The sheet's title: the card's, or "Review" (`RichReviewSheet`). */
internal fun reviewTitle(title: String?): String = if (title.isNullOrEmpty()) tr("Review") else title

/** A mark's symbol (`RichReviewMarkBadge.symbol`). */
internal fun reviewMarkSymbol(kind: CardReviewMarkKind): ImageVector = when (kind) {
    CardReviewMarkKind.Approve -> ConduitIcons.CheckCircle
    CardReviewMarkKind.Change -> ConduitIcons.PencilCircleFill
    CardReviewMarkKind.Skip -> ConduitIcons.ForwardCircle
}

/** A mark's color (`RichReviewMarkBadge.color`). */
internal fun reviewMarkColor(kind: CardReviewMarkKind): Color = when (kind) {
    CardReviewMarkKind.Approve -> ConduitColors.Success
    CardReviewMarkKind.Change -> ConduitColors.Attention
    CardReviewMarkKind.Skip -> ConduitColors.TextSecondary
}

/** Keeps [LocalCardActions], [LocalPages] and [LocalPageStores] set around the cards of one chat. */
@Composable
internal fun ProvideCardActions(
    actions: CardActions?,
    pages: PagesApi? = null,
    pageStores: (suspend () -> List<PageStore>)? = null,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalCardActions provides actions, LocalPages provides pages, LocalPageStores provides pageStores, content = content,
    )
}
