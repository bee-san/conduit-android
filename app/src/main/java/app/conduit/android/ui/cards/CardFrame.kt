package app.conduit.android.ui.cards

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.proto.CalloutCard
import app.conduit.android.proto.CardFoot
import app.conduit.android.proto.CardPlace
import app.conduit.android.proto.CardPlacePhoto
import app.conduit.android.proto.CardPlaceRating
import app.conduit.android.proto.CardSourcedFact
import app.conduit.android.proto.CardSource
import app.conduit.android.proto.ChartCard
import app.conduit.android.proto.ChecklistCard
import app.conduit.android.proto.ComparisonCard
import app.conduit.android.proto.ComposedCard
import app.conduit.android.proto.ContactCard
import app.conduit.android.proto.DiffCard
import app.conduit.android.proto.ListCard
import app.conduit.android.proto.MapCard
import app.conduit.android.proto.MediaCard
import app.conduit.android.proto.PlaceCard
import app.conduit.android.proto.PlacesCard
import app.conduit.android.proto.ProgressCard
import app.conduit.android.proto.ReviewCard
import app.conduit.android.proto.RichCard
import app.conduit.android.proto.StatsCard
import app.conduit.android.proto.StatusCard
import app.conduit.android.proto.StepsCard
import app.conduit.android.proto.TableCard
import app.conduit.android.proto.TimelineCard
import app.conduit.android.proto.WeatherCard
import app.conduit.android.ui.ConduitIcons
import app.conduit.android.ui.theme.ConduitColors
import coil3.compose.AsyncImage
import java.text.NumberFormat
import java.util.Locale

/*
 * How rich cards look in a chat (iOS `Conduit/Cards/RichCardViews.swift`,
 * `RichMediaCardViews.swift`, `RichInfoCardViews.swift` and
 * `RichBoardCardViews.swift`). Every card sits on the same 22 dp surface;
 * the shared place parts (a place row, its facts, its rating, Hermes' note
 * and the Maps action) live here because all three place kinds use them.
 *
 * This file holds the one extension point for a new card kind: the `when`
 * in [RichCardView]. It is exhaustive over the sealed [RichCard], so a kind
 * added in `proto/Cards.kt` fails to compile until its view is added here.
 */

/** The surface every rich card sits on (iOS `RichCardSurface`, `RichCardViews.swift:90-101`). */
@Composable
fun CardSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(ConduitColors.Surface),
        content = content,
    )
}

/** A card with a heading, its content and where it's from (iOS `RichInfoCardFrame`, `RichInfoCardViews.swift:17-36`). */
@Composable
fun CardFrame(
    title: String?,
    source: CardSource?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    CardSurface(modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (title != null) {
                Text(
                    text = tr(title),
                    color = ConduitColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            content()
            CardSourceLine(source)
        }
    }
}

/** Where a card's information is from (iOS `RichInfoSourceLine`, `RichInfoCardViews.swift:39-75`). */
@Composable
fun CardSourceLine(source: CardSource?) {
    val context = LocalContext.current
    val icon = when {
        source?.url != null -> ConduitIcons.Link
        source != null -> ConduitIcons.DocText
        else -> ConduitIcons.TextBubble
    }
    Row(
        modifier = Modifier
            .then(
                if (source?.url != null) {
                    Modifier.clickable { openUrl(context, source.url) }
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(11.dp), tint = ConduitColors.TextSecondary)
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (source != null) trf("Source: %s", source.name) else tr("From Hermes"),
            color = ConduitColors.TextSecondary,
            fontSize = 11.sp,
            textDecoration = if (source?.url != null) TextDecoration.Underline else null,
        )
    }
}

/** A board's cards, one under another, or one at a time as tabs (iOS `RichBoardLayout`, `RichBoardCardViews.swift:18-90`). */
@Composable
fun CardBoardView(
    cards: List<RichCard>,
    tabs: Boolean,
    modifier: Modifier = Modifier,
    feet: Map<Int, CardFoot> = emptyMap(),
) {
    if (tabs && cards.size > 1) {
        var selected by remember(cards.size) { mutableIntStateOf(0) }
        val index = selected.coerceAtMost(cards.lastIndex)
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                cards.forEachIndexed { tab, card ->
                    val isSelected = tab == index
                    Text(
                        text = card.title ?: (tab + 1).toString(),
                        color = if (isSelected) ConduitColors.TextPrimary else ConduitColors.TextSecondary,
                        fontSize = 15.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isSelected) {
                                    ConduitColors.Accent.copy(alpha = 0.18f)
                                } else {
                                    ConduitColors.TextPrimary.copy(alpha = 0.06f)
                                },
                            )
                            .clickable { selected = tab }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            BoardCard(cards[index], feet[cards[index].id])
        }
    } else {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            cards.forEach { BoardCard(it, feet[it.id]) }
        }
    }
}

/** A board's card with its buttons under it; a composed card draws its own (`RichCardViews.swift:39-51`). */
@Composable
private fun BoardCard(card: RichCard, foot: CardFoot?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RichCardView(card)
        // Keyed, so one tab's open confirmation never moves to another's.
        foot?.let { key(it) { ComposedButtonRow(it, it.actions, emptyMap()) } }
    }
}

/** One card, by its kind. This `when` is the extension point for a new kind. */
@Composable
fun RichCardView(card: RichCard) {
    when (card) {
        is MapCard -> MapCardView(card)
        is PlaceCard -> PlaceCardView(card)
        is PlacesCard -> PlacesCardView(card)
        is ContactCard -> ContactCardView(card)
        is StatusCard -> StatusCardView(card)
        is CalloutCard -> CalloutCardView(card)
        is StatsCard -> StatsCardView(card)
        is ChartCard -> ChartCardView(card)
        is WeatherCard -> WeatherCardView(card)
        is ComparisonCard -> ComparisonCardView(card)
        is StepsCard -> StepsCardView(card)
        is MediaCard -> MediaCardView(card)
        is TableCard -> TableCardView(card)
        is TimelineCard -> TimelineCardView(card)
        is ChecklistCard -> ChecklistCardView(card)
        is ListCard -> ListCardView(card)
        is ProgressCard -> ProgressCardView(card)
        is DiffCard -> DiffCardView(card)
        is ReviewCard -> ReviewCardView(card)
        is ComposedCard -> ComposedCardView(card)
    }
}

/** Where a live card the chat showed was brought up to date (iOS `RichLiveUpdatedLine`, `RichMediaCardViews.swift:850-869`). */
@Composable
fun LiveUpdatedLine(title: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Icon(
            ConduitIcons.ArrowDownCircle,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = ConduitColors.TextSecondary,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (title != null) "$title · Updated below" else tr("Updated below"),
            color = ConduitColors.TextSecondary,
            fontSize = 13.sp,
        )
    }
}

// MARK: - The shared place parts (`RichCardViews.swift:262-303, 439-541, 614-632`)

/** One place in a map card's list, numbered when the card has several. */
@Composable
internal fun PlaceRow(place: CardPlace, number: Int?) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(ConduitColors.UserBubble),
            contentAlignment = Alignment.Center,
        ) {
            if (number != null) {
                Text(
                    text = number.toString(),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Icon(
                    ConduitIcons.Mappin,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = Color.White,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = place.name,
                color = ConduitColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            PlaceWhere(place)
            PlaceFacts(place)
            place.note?.let { HermesNote(it) }
        }
    }
}

/** The address Hermes gave, under a place's name. */
@Composable
internal fun PlaceWhere(place: CardPlace, maxLines: Int = Int.MAX_VALUE) {
    val address = place.address ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            ConduitIcons.Mappin,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = ConduitColors.TextSecondary,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = address,
            color = ConduitColors.TextSecondary,
            fontSize = 14.sp,
            maxLines = maxLines,
        )
    }
}

/** Ratings, hours and prices Hermes found, each with its source. */
@Composable
internal fun PlaceFacts(place: CardPlace) {
    if (place.rating == null && place.price == null && place.hours == null) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        place.rating?.let { RatingLine(it) }
        place.price?.let { SourcedFactLine(ConduitIcons.Banknote, it) }
        place.hours?.let { SourcedFactLine(ConduitIcons.Clock, it) }
    }
}

@Composable
internal fun RatingLine(rating: CardPlaceRating, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            repeat(5) { star -> RatingStar(rating.value, star) }
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = formatRating(rating.value),
            color = ConduitColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (!compact) {
            rating.count?.let { count ->
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "(${NumberFormat.getInstance().format(count)})",
                    color = ConduitColors.TextSecondary,
                    fontSize = 14.sp,
                )
            }
            Spacer(Modifier.width(4.dp))
            SourceName(rating.source, rating.url)
        }
    }
}

/** A filled star, a half one, or an empty one, as iOS' `RichRatingLine.symbol` picks (RichCardViews.swift:516-521). */
@Composable
private fun RatingStar(value: Double, star: Int) {
    val filled = value - star
    Box(Modifier.size(12.dp)) {
        if (filled >= 0.75) {
            Icon(
                ConduitIcons.StarFill,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = ConduitColors.Attention,
            )
        } else {
            Icon(
                ConduitIcons.Star,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = ConduitColors.Attention,
            )
            if (filled >= 0.25) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(0.5f).clipToBounds()) {
                    Icon(
                        ConduitIcons.StarFill,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = ConduitColors.Attention,
                    )
                }
            }
        }
    }
}

@Composable
private fun SourcedFactLine(icon: ImageVector, fact: CardSourcedFact) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp), tint = ConduitColors.TextSecondary)
        Spacer(Modifier.width(5.dp))
        Text(text = fact.text, color = ConduitColors.TextPrimary, fontSize = 14.sp)
        Spacer(Modifier.width(4.dp))
        SourceName(fact.source, fact.url)
    }
}

/** The source a fact came from, underlined and openable when it has a page. */
@Composable
private fun SourceName(name: String, url: String?) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = "·", color = ConduitColors.TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = name,
            color = ConduitColors.TextSecondary,
            fontSize = 12.sp,
            textDecoration = if (url != null) TextDecoration.Underline else null,
            modifier = if (url != null) Modifier.clickable { openUrl(context, url) } else Modifier,
        )
    }
}

/** Hermes' own note on a place, set apart from the facts (iOS `RichHermesNote`, RichCardViews.swift:614-632). */
@Composable
internal fun HermesNote(note: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(
            ConduitIcons.TextBubble,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = ConduitColors.Accent,
        )
        Text(
            text = note,
            color = ConduitColors.TextSecondary,
            fontSize = 15.sp,
            fontStyle = FontStyle.Italic,
        )
    }
}

/** A photo Hermes found, with where it's from (iOS `RichPhotoHeader`, RichCardViews.swift:398-436). */
@Composable
internal fun PlacePhotoHeader(photo: CardPlacePhoto, height: Dp) {
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth().height(height)) {
        AsyncImage(
            model = photo.url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Text(
            text = photo.source,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                // Still a pill on one line; a long source keeps its letters when it wraps.
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable { openUrl(context, photo.pageUrl ?: photo.url) }
                .padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

/** An "open in Maps" action, the Android translation of iOS' Apple Maps lookups. */
@Composable
internal fun OpenInMapsButton(place: CardPlace) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(ConduitColors.Accent.copy(alpha = 0.14f))
            .clickable { openInMaps(context, place) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ConduitIcons.Mappin, contentDescription = null, modifier = Modifier.size(14.dp), tint = ConduitColors.Accent)
        Spacer(Modifier.width(5.dp))
        Text(text = tr("Open in Maps"), color = ConduitColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

// MARK: - Opening things (the Android translation of iOS' openURL and Apple Maps)

internal fun openUrl(context: Context, url: String) {
    launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}

/** Maps opened at the place's own coordinates, or searched by the facts Hermes gave. */
internal fun openInMaps(context: Context, place: CardPlace) {
    val latitude = place.latitude
    val longitude = place.longitude
    val uri = if (latitude != null && longitude != null) {
        Uri.parse("geo:$latitude,$longitude?q=$latitude,$longitude(${Uri.encode(place.name)})")
    } else {
        val query = listOfNotNull(place.name, place.address).joinToString(", ")
        Uri.parse("geo:0,0?q=" + Uri.encode(query))
    }
    launch(context, Intent(Intent.ACTION_VIEW, uri))
}

internal fun launch(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No app to take it: the card still reads.
    }
}

private fun formatRating(value: Double): String = String.format(Locale.getDefault(), "%.1f", value)
