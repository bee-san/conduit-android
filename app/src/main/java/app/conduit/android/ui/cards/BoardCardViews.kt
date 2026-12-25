package app.conduit.android.ui.cards

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.proto.CardChecklistItem
import app.conduit.android.proto.CardListItem
import app.conduit.android.proto.CardProgress
import app.conduit.android.proto.CardTable
import app.conduit.android.proto.CardTimelineStop
import app.conduit.android.proto.ChecklistCard
import app.conduit.android.proto.ChecklistKey
import app.conduit.android.proto.ListCard
import app.conduit.android.proto.ProgressCard
import app.conduit.android.proto.TableCard
import app.conduit.android.proto.TimelineCard
import app.conduit.android.ui.ConduitIcons
import app.conduit.android.ui.theme.ConduitColors
import coil3.compose.AsyncImage
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.delay

/*
 * How the board kinds look (iOS `Conduit/Cards/RichBoardCardViews.swift`): a
 * table to sort, a timeline, a checklist, a list and progress. Each sits on
 * the same surface as the other rich cards and says where its information is
 * from. The board's layout (one under another, or tabs) is `CardBoardView`.
 */

// MARK: - Table (`RichTableCard`, RichBoardCardViews.swift:175-253)

/** Rows shown before Show all. */
private const val TableShownRows = 12

@Composable
fun TableCardView(card: TableCard) {
    val table = card.table
    var sort by remember(card.id) { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var showsAll by remember(card.id) { mutableStateOf(false) }
    val rows = sort?.let { table.sorted(by = it.first, ascending = it.second) } ?: table.rows
    val shown = if (showsAll) rows else rows.take(TableShownRows)
    val widths = table.columns.indices.map { column ->
        val longest = max(table.columns[column].length, table.rows.maxOfOrNull { it[column].length } ?: 0)
        (longest * 7.2f).coerceIn(72f, 220f).dp
    }
    CardFrame(title = card.title, source = card.source) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val sideways = rememberScrollState()
            Row(Modifier.edgeFade(sideways).horizontalScroll(sideways)) {
                Column {
                    Row {
                        table.columns.forEachIndexed { column, name ->
                            TableHeader(
                                name = name,
                                width = widths[column],
                                sort = sort,
                                column = column,
                                onSort = {
                                    val current = sort
                                    sort = if (current != null && current.first == column) {
                                        column to !current.second
                                    } else {
                                        // Numbers start biggest first, text from A.
                                        column to !table.isNumeric(column)
                                    }
                                },
                            )
                        }
                    }
                    Divider(color = ConduitColors.TextSecondary.copy(alpha = 0.25f))
                    shown.forEach { row ->
                        Row {
                            row.forEachIndexed { column, cell ->
                                Text(
                                    text = cell,
                                    color = if (cell == CardTable.blankCell) {
                                        ConduitColors.TextSecondary
                                    } else {
                                        ConduitColors.TextPrimary
                                    },
                                    fontSize = 13.sp,
                                    maxLines = 3,
                                    textAlign = if (table.isNumeric(column)) TextAlign.End else TextAlign.Start,
                                    modifier = Modifier
                                        .width(widths[column])
                                        .padding(vertical = 4.dp, horizontal = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (rows.size > TableShownRows) {
                Text(
                    text = if (showsAll) tr("Show fewer") else tr("Show all"),
                    color = ConduitColors.Accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showsAll = !showsAll }
                        .padding(vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun TableHeader(
    name: String,
    width: androidx.compose.ui.unit.Dp,
    sort: Pair<Int, Boolean>?,
    column: Int,
    onSort: () -> Unit,
) {
    val active = sort?.first == column
    Row(
        modifier = Modifier
            .width(width)
            .semantics { contentDescription = trf("%s. Sorts the table by this column", name) }
            .clickable(onClick = onSort)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = name,
            color = ConduitColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (active) {
            Icon(
                imageVector = ConduitIcons.ChevronDown,
                contentDescription = null,
                modifier = Modifier
                    .size(9.dp)
                    .rotate(if (sort?.second == true) 180f else 0f),
                tint = ConduitColors.TextSecondary,
            )
        }
    }
}

// MARK: - Timeline (`RichTimelineCard`, RichBoardCardViews.swift:255-347)

@Composable
fun TimelineCardView(card: TimelineCard) {
    val context = LocalContext.current
    CardFrame(title = card.title, source = card.source) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            card.timeline.forEach { day ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr(day.label),
                            color = ConduitColors.Accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        day.title?.let {
                            Text(
                                text = it,
                                color = ConduitColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    day.stops.forEachIndexed { index, stop ->
                        TimelineStop(
                            stop = stop,
                            last = index == day.stops.lastIndex,
                            onOpen = { place -> openMapsSearch(context, place) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineStop(stop: CardTimelineStop, last: Boolean, onOpen: (String) -> Unit) {
    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier
                .width(8.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(ConduitColors.Accent),
            )
            if (!last) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(ConduitColors.Accent.copy(alpha = 0.3f)),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (last) 0.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                stop.time?.let {
                    Text(
                        text = it,
                        color = ConduitColors.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = stop.text,
                    color = ConduitColors.TextPrimary,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            stop.place?.let { place ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpen(place) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        ConduitIcons.Mappin,
                        contentDescription = null,
                        modifier = Modifier.size(11.dp),
                        tint = ConduitColors.Accent,
                    )
                    Text(place, color = ConduitColors.Accent, fontSize = 12.sp)
                }
            }
            stop.note?.let {
                Text(it, color = ConduitColors.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

// MARK: - Checklist (`RichChecklistCard`, RichBoardCardViews.swift:349-432)

@Composable
fun ChecklistCardView(card: ChecklistCard) {
    val sync = LocalCardActions.current?.checklists
    val key = sync?.key(card) ?: ChecklistKey.of(card)
    LaunchedEffect(sync, key) { sync?.read() }
    val ticked = CardTicks.checklists[key] ?: emptySet()
    val done = card.checklist.count { ticked.contains(it.text.lowercase()) }
    CardFrame(title = card.title, source = card.source) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = trf("%s of %s done", done, card.checklist.size),
                color = ConduitColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            checklistGroups(card.checklist).forEach { (name, items) ->
                // No spacing: each row's own padding keeps the items apart.
                Column {
                    name?.let {
                        Text(
                            text = it.uppercase(),
                            color = ConduitColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items.forEach { item ->
                        val checked = ticked.contains(item.text.lowercase())
                        ChecklistRow(
                            item = item,
                            done = checked,
                            onToggle = {
                                if (sync != null) sync.toggle(card, item.text) else CardTicks.toggleChecklist(key, item.text)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistRow(item: CardChecklistItem, done: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // A small corner: a fully round one grows with the row and cuts into the circle.
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .heightIn(min = 48.dp)
            .wrapContentHeight()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = if (done) ConduitIcons.CheckCircle else ConduitIcons.CircleOutline,
            contentDescription = if (done) tr("Done") else null,
            modifier = Modifier.size(20.dp),
            tint = if (done) ConduitColors.Accent else ConduitColors.TextSecondary,
        )
        Text(
            text = item.text,
            color = if (done) ConduitColors.TextSecondary else ConduitColors.TextPrimary,
            fontSize = 14.sp,
            textDecoration = if (done) TextDecoration.LineThrough else null,
        )
    }
}

/**
 * Items under their group headings, in the order Hermes gave: a group that
 * comes back later continues where it first appeared
 * (`RichChecklistCard.groups`).
 */
private fun checklistGroups(items: List<CardChecklistItem>): List<Pair<String?, List<CardChecklistItem>>> {
    val order = mutableListOf<String?>()
    val grouped = LinkedHashMap<String, MutableList<CardChecklistItem>>()
    items.forEach { item ->
        val name = item.group ?: ""
        if (name !in grouped) order += item.group
        grouped.getOrPut(name) { mutableListOf() } += item
    }
    return order.map { name -> name to (grouped[name ?: ""] ?: emptyList()) }
}

// MARK: - List (`RichListCard`, RichBoardCardViews.swift:434-501)

@Composable
fun ListCardView(card: ListCard) {
    val context = LocalContext.current
    CardFrame(title = card.title, source = card.source) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            card.list.forEachIndexed { index, item ->
                val opens = item.url != null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (opens) {
                                Modifier.clickable { openUrl(context, item.url!!) }
                            } else {
                                Modifier
                            },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (card.ranked) {
                        Text(
                            text = (index + 1).toString(),
                            color = ConduitColors.Accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(22.dp),
                        )
                    }
                    item.photo?.let { photo ->
                        AsyncImage(
                            model = photo.url,
                            contentDescription = trf("Source: %s", photo.source),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = tr(item.title),
                            color = if (opens) ConduitColors.Accent else ConduitColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        item.detail?.let {
                            Text(it, color = ConduitColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                    item.value?.let {
                        Text(
                            text = it,
                            color = ConduitColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

// MARK: - Progress (`RichProgressCard`, RichBoardCardViews.swift:503-539)

@Composable
fun ProgressCardView(card: ProgressCard) {
    CardFrame(title = card.title, source = card.source) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            card.progress.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = tr(item.label),
                            color = ConduitColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = progressAmount(item),
                            color = ConduitColors.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { item.fraction.toFloat() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "${(item.fraction * 100).toInt()}%" },
                        color = if (item.fraction >= 1) ConduitColors.Success else ConduitColors.Accent,
                        trackColor = ConduitColors.Accent.copy(alpha = 0.20f),
                    )
                }
            }
        }
    }
}

/** "1,250 of 5,000 USD", in the user's number format (`RichProgressCard.amount`). */
private fun progressAmount(item: CardProgress): String {
    val unit = item.unit?.let { " $it" } ?: ""
    return "${number(item.value)} of ${number(item.goal)}$unit"
}

private fun number(value: Double): String {
    val format = NumberFormat.getNumberInstance(Locale.getDefault())
    format.maximumFractionDigits = 2
    return format.format(value)
}

/** A stop's place opened on the phone's maps, the Android translation of iOS' Apple Maps search. */
private fun openMapsSearch(context: Context, place: String) {
    launch(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))
}

/**
 * Fades each side with columns past it, so a wide table reads as one to
 * scroll rather than one cut off (iOS `RichTableCard.edgeFade`).
 */
private fun Modifier.edgeFade(scroll: ScrollState): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val fade = 24.dp.toPx()
        fun side(left: Float, colors: List<Color>) = drawRect(
            brush = Brush.horizontalGradient(colors, startX = left, endX = left + fade),
            topLeft = Offset(left, 0f),
            size = Size(fade, size.height),
            blendMode = BlendMode.DstIn,
        )
        if (scroll.value > 0) side(0f, listOf(Color.Transparent, Color.Black))
        if (scroll.value < scroll.maxValue) side(size.width - fade, listOf(Color.Black, Color.Transparent))
    }

/**
 * A board's follow-ups under it (iOS `RichBoardFollowUps`): a tap sends one as
 * the user's message, a long press puts it in the composer. A tap sends, so they
 * show only while a send can go and the composer holds no words or files
 * (`ChatRowState.swift:159-161`).
 */
@Composable
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
fun BoardFollowUps(followUps: List<String>) {
    val actions = LocalCardActions.current ?: return
    if (!actions.composerEmpty || !actions.canSend) return
    // A finger already on its way as they appear sends nothing (`Predictive.tapGuard`).
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(400)
        ready = true
    }
    // The arrow grows with the text, as iOS' caption glyph does.
    val arrow = with(LocalDensity.current) { 12.sp.toDp() }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        followUps.forEachIndexed { index, text ->
            val shape = RoundedCornerShape(18.dp)
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(shape)
                    .background(ConduitColors.Aura.copy(alpha = if (index == 0) 0.2f else 0.1f))
                    .border(1.dp, ConduitColors.Aura.copy(alpha = if (index == 0) 0.6f else 0.35f), shape)
                    .combinedClickable(
                        onClickLabel = tr("Send"),
                        onLongClickLabel = tr("Edit"),
                        onLongClick = { if (ready) actions.edit(text) },
                        onClick = { if (ready) actions.send(text) },
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // A tap sends it, so it shows all of it: it wraps, never cut short.
                Text(text, Modifier.widthIn(max = 250.dp), color = ConduitColors.TextPrimary, fontSize = 15.sp)
                Icon(ConduitIcons.ArrowUp, contentDescription = null, Modifier.size(arrow), tint = ConduitColors.Aura)
            }
        }
    }
}
