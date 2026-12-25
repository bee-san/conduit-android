package app.conduit.android.ui.cards

import app.conduit.android.data.tr
import app.conduit.android.ui.noAutofill
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.proto.ButtonCard
import app.conduit.android.proto.CardButton
import app.conduit.android.proto.CardButtonAction
import app.conduit.android.proto.CardButtonStyle
import app.conduit.android.proto.CardElement
import app.conduit.android.proto.CardElementKind
import app.conduit.android.proto.CardField
import app.conduit.android.proto.CardFieldInput
import app.conduit.android.proto.CardLayout
import app.conduit.android.proto.CardSection
import app.conduit.android.proto.CardSectionNode
import app.conduit.android.proto.CardTextRole
import app.conduit.android.proto.CardTone
import app.conduit.android.proto.ComposedCard
import app.conduit.android.proto.ComposedCards
import app.conduit.android.ui.ConduitIcons
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.SettingsSegmentedBar
import coil3.compose.AsyncImage
import java.util.Calendar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A card Hermes builds itself (`RichComposedCard`,
 * `RichComposedCardViews.swift:12-120`). Conduit owns the fonts, colors and
 * spacing; a section marked "more" folds until the card is opened. Fields
 * keep what the user types until a tap button sends it with the card.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ComposedCardView(
    card: ComposedCard,
    runtime: CardRuntimeHost = CardRuntime.get(LocalContext.current),
) {
    val actions = LocalCardActions.current
    val chat = actions?.chat.orEmpty()
    val values = remember(card, chat) {
        mutableStateMapOf<String, String>().also { map ->
            ComposedFieldMemory.shared.kept(card, chat)?.let { map.putAll(it.values) }
            for (field in card.fields) if (map[field.id] == null) map[field.id] = field.startingValue
        }
    }
    var open by remember(card, chat) {
        mutableStateOf(ComposedFieldMemory.shared.kept(card, chat)?.open ?: false)
    }
    // A board's tabs draw one card at a time, so a tab switch remounts this
    // view: what was typed and folded is kept for when it's back.
    fun keepValues() = ComposedFieldMemory.shared.keep(card, chat, values.toMap(), open)

    // A card with state or code runs it: what it draws shows, each field
    // move reaches it, and its run buttons work.
    val cardState = actions?.cardState
    val program = remember(card, chat, cardState) {
        if (card.runsCode) CardProgram(card, cardState, runtime) else null
    }
    DisposableEffect(program) {
        program?.start()
        onDispose { program?.end() }
    }
    val drawn = program?.drawn ?: card
    // What the code drew shows in each field the user isn't moving now.
    LaunchedEffect(program, program?.answers) {
        if (program == null || !program.running) return@LaunchedEffect
        val changed = drawn.fields.filter { !program.isPending(it.id) && values[it.id] != it.startingValue }
        changed.forEach { values[it.id] = it.startingValue }
        if (changed.isNotEmpty()) keepValues()
    }

    val parts = ComposedParts(
        card = drawn,
        values = values,
        open = open,
        onChange = { path, field, value ->
            values[field.id] = value
            keepValues()
            if (program != null && !program.stopped) {
                // A number still being typed stays here until it is one.
                val written = if (field.input == CardFieldInput.Number) field.numberText(value) else value
                if (written == null) program.hold(field.id) else program.change(path, field.id, written)
            }
        },
        onRun = program?.takeIf { it.running }?.let { it::run },
    )
    CardFrame(title = drawn.title, source = drawn.source) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ComposedCards.tree(drawn.sections).filter { open || !it.section.more }.forEach { node ->
                // By its place, so a picked tab stays with its section as others fold or open.
                key(node.section.place) { ComposedNode(parts, node, inRow = false) }
            }
            if (drawn.sections.any { it.more }) {
                Text(
                    text = if (open) tr("Show less") else tr("Show more"),
                    color = ConduitColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clickable {
                            open = !open
                            keepValues()
                        }
                        .padding(vertical = 14.dp),
                )
            }
            if (drawn.actions.isNotEmpty()) {
                ComposedButtonRow(drawn, drawn.actions, values, parts.onRun?.let { run -> { run("actions.${it.place}") } })
            }
            if (program?.stopped == true) {
                Text(
                    tr("This card's code stopped, so it shows as it came."),
                    color = ConduitColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

/** What every part of one card draws from. */
private class ComposedParts(
    val card: ComposedCard,
    val values: Map<String, String>,
    /** The sections marked "more" show too. */
    val open: Boolean,
    /** A field moved, at its place in the card. */
    val onChange: (path: String, field: CardField, value: String) -> Unit,
    /** Hands a run button's place to the card's code; null while none runs. */
    val onRun: ((path: String) -> Unit)?,
)

/** A section with the sections inside it, laid out as it asks (`RichComposedNode`, `RichComposedCardViews.swift:207-280`). */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ComposedNode(parts: ComposedParts, node: CardSectionNode, inRow: Boolean) {
    val section = node.section
    val inside = node.inside.filter { parts.open || !it.section.more }
    var tab by remember { mutableIntStateOf(0) }

    @Composable
    fun child(child: CardSectionNode, inRow: Boolean = false) =
        key(child.section.place) { ComposedNode(parts, child, inRow) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (section.elements.isNotEmpty()) ComposedSection(parts, section, inRow)
        if (inside.isEmpty()) return@Column
        when (section.layout) {
            CardLayout.Tabs -> {
                val at = tab.coerceAtMost(inside.lastIndex)
                SettingsSegmentedBar(
                    options = inside.indices.toList(),
                    selectedOption = at,
                    labelOf = { inside[it].section.label ?: "${it + 1}" },
                    onSelect = { tab = it },
                )
                child(inside[at])
            }
            CardLayout.Grid -> ComposedGrid(inside, section.columns) { child(it) }
            CardLayout.Row -> FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                inside.forEach { child(it, inRow = true) }
            }
            CardLayout.Column -> inside.forEach { child(it) }
        }
    }
}

/** Rows of [columns] equal cells. */
@Composable
private fun <T> ComposedGrid(cells: List<T>, columns: Int, cell: @Composable (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { Box(Modifier.weight(1f)) { cell(it) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ComposedSection(parts: ComposedParts, section: CardSection, inRow: Boolean) {
    @Composable
    fun element(element: CardElement, inRow: Boolean) =
        ComposedElementView(element, inRow, parts.values) { field, value ->
            parts.onChange(section.path(element.place), field, value)
        }
    val shown = section.elements.filter { it.kind != CardElementKind.Button }
    val buttons = section.elements.mapNotNull { it.button }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shown.isNotEmpty()) {
            if (section.layout == CardLayout.Grid) {
                ComposedGrid(shown, section.columns) { element(it, inRow = false) }
            } else if (section.row) {
                // Side by side while they fit, stacked once the card is too narrow.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    shown.forEach { element(it, inRow = true) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { element(it, inRow) }
                }
            }
        }
        if (buttons.isNotEmpty()) {
            ComposedButtonRow(parts.card, buttons, parts.values, parts.onRun?.let { run -> { run(section.path(it.place)) } })
        }
    }
}

// MARK: - Elements (`RichComposedCardViews.swift:122-230`)

@Composable
private fun ComposedElementView(
    element: CardElement,
    inRow: Boolean,
    values: Map<String, String>,
    onChange: (CardField, String) -> Unit,
) {
    val tint = toneColor(element.tone)
    val width = if (inRow) Modifier else Modifier.fillMaxWidth()
    when (element.kind) {
        CardElementKind.Text -> {
            val neutralCaption = element.tone == CardTone.Neutral && element.role == CardTextRole.Caption
            SelectionContainer {
                Text(
                    text = element.text.orEmpty(),
                    color = if (neutralCaption) ConduitColors.TextSecondary else tint,
                    style = roleStyle(element.role),
                    modifier = width,
                )
            }
        }
        CardElementKind.Metric -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            element.label?.let { Text(it, color = ConduitColors.TextSecondary, fontSize = 12.sp) }
            Text(
                text = element.value.orEmpty(),
                color = tint,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            element.change?.let {
                Text(it, color = ConduitColors.TextSecondary, fontSize = 12.sp, style = TextStyle(fontFeatureSettings = "tnum"))
            }
        }
        CardElementKind.Badge -> {
            val color = if (element.tone == CardTone.Neutral) ConduitColors.TextSecondary else tint
            Text(
                text = element.text.orEmpty(),
                color = color,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    // Still a pill on one line; a fully round corner would cut into longer text.
                    .clip(RoundedCornerShape(12.dp))
                    .background(color.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        CardElementKind.Icon -> Icon(
            imageVector = composedSymbol(element.symbol) ?: ConduitIcons.CircleOutline,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = if (element.tone == CardTone.Neutral) ConduitColors.TextSecondary else tint,
        )
        CardElementKind.Image -> element.url?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = element.label?.takeIf { it.isNotEmpty() },
                contentScale = ContentScale.Fit,
                modifier = (if (inRow) Modifier.width(120.dp) else Modifier.fillMaxWidth())
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ConduitColors.TextSecondary.copy(alpha = 0.1f)),
            )
        }
        CardElementKind.Progress -> Column(
            modifier = if (inRow) Modifier.width(120.dp) else Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            element.label?.let { Text(it, color = ConduitColors.TextSecondary, fontSize = 12.sp) }
            LinearProgressIndicator(
                progress = { (element.progress ?: 0.0).coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier.fillMaxWidth(),
                color = if (element.tone == CardTone.Neutral) ConduitColors.Accent else tint,
                trackColor = ConduitColors.TextPrimary.copy(alpha = 0.12f),
            )
        }
        CardElementKind.Divider -> HorizontalDivider(
            modifier = if (inRow) Modifier.width(40.dp) else Modifier.fillMaxWidth(),
            color = ConduitColors.TextPrimary.copy(alpha = 0.12f),
        )
        CardElementKind.Field -> element.field?.let { field ->
            ComposedFieldView(
                field = field,
                inRow = inRow,
                value = values[field.id] ?: field.startingValue,
                onChange = { onChange(field, it) },
            )
        }
        CardElementKind.Button -> Unit
    }
}

/** Heading, body, caption and mono (`RichComposedCardViews.swift:210-217`). */
private fun roleStyle(role: CardTextRole): TextStyle = when (role) {
    CardTextRole.Heading -> TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    CardTextRole.Body -> TextStyle(fontSize = 15.sp)
    CardTextRole.Caption -> TextStyle(fontSize = 12.sp)
    CardTextRole.Mono -> TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace)
}

/** The tone's color (`RichToneColor`, `RichComposedCardViews.swift:221-231`). */
private fun toneColor(tone: CardTone): Color = when (tone) {
    CardTone.Neutral -> ConduitColors.TextPrimary
    CardTone.Accent -> ConduitColors.Accent
    CardTone.Good -> ConduitColors.Success
    CardTone.Warning -> ConduitColors.Attention
    CardTone.Bad -> ConduitColors.Destructive
}

/**
 * The outline vector for a symbol name Hermes wrote (an SF Symbol name on
 * iOS): the few this app draws, each its own vector. Nil for any other.
 */
internal fun composedSymbol(name: String?): ImageVector? = when (name) {
    "checkmark" -> ConduitIcons.Checkmark
    "checkmark.circle", "checkmark.circle.fill" -> ConduitIcons.CheckCircle
    "xmark" -> ConduitIcons.Xmark
    "star" -> ConduitIcons.Star
    "star.fill" -> ConduitIcons.StarFill
    "link" -> ConduitIcons.Link
    "info.circle", "info.circle.fill" -> ConduitIcons.InfoCircle
    "exclamationmark.triangle", "exclamationmark.triangle.fill" -> ConduitIcons.WarningTriangle
    "doc.on.doc", "doc.on.doc.fill" -> ConduitIcons.Copy
    "arrow.up.right" -> ConduitIcons.ArrowUpRight
    "arrow.down.right" -> ConduitIcons.ArrowDownRight
    "arrow.right" -> ConduitIcons.ArrowRight
    "arrow.up" -> ConduitIcons.ArrowUp
    "plus.circle", "plus.circle.fill" -> ConduitIcons.PlusCircle
    "checklist" -> ConduitIcons.Checklist
    "chevron.right" -> ConduitIcons.ChevronRight
    "chevron.down" -> ConduitIcons.ChevronDown
    "circle" -> ConduitIcons.CircleOutline
    else -> null
}

// MARK: - Fields (`RichComposedCardViews.swift:233-370`)

@Composable
private fun ComposedFieldView(field: CardField, inRow: Boolean, value: String, onChange: (String) -> Unit) {
    Column(
        modifier = if (inRow) Modifier.width(160.dp) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (field.label != null && field.input != CardFieldInput.Toggle) {
            Text(tr(field.label), color = ConduitColors.TextSecondary, fontSize = 12.sp)
        }
        when (field.input) {
            CardFieldInput.Text -> FieldBox(
                value = value,
                placeholder = field.placeholder,
                lines = field.lines,
                // The host keeps this much of a field, so the card holds no more.
                onChange = { onChange(ComposedCards.clampText(it)) },
            )
            CardFieldInput.Number -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FieldBox(
                    value = value,
                    placeholder = field.placeholder,
                    lines = 1,
                    keyboard = if ((field.min ?: -1.0) < 0) KeyboardType.Text else KeyboardType.Decimal,
                    onChange = onChange,
                )
                // The host takes only a number in range, so a tap waits for one.
                if (field.numberText(value) == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(ConduitIcons.InfoCircle, null, Modifier.size(12.dp), tint = ConduitColors.Destructive)
                        Spacer(Modifier.width(4.dp))
                        Text(field.numberRange, color = ConduitColors.Destructive, fontSize = 12.sp)
                    }
                }
            }
            CardFieldInput.Choice -> ChoiceField(field, value, onChange)
            CardFieldInput.Toggle -> Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(field.label ?: field.id, color = ConduitColors.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = value == "on",
                    onCheckedChange = { onChange(if (it) "on" else "off") },
                    colors = SwitchDefaults.colors(checkedTrackColor = ConduitColors.Accent),
                )
            }
            CardFieldInput.Date -> DateField(field, value, onChange)
            CardFieldInput.Slider -> SliderField(field, value, onChange)
            CardFieldInput.Stepper -> StepperField(field, value, onChange)
            CardFieldInput.Segmented -> SettingsSegmentedBar(
                options = field.options,
                selectedOption = value,
                labelOf = { it },
                onSelect = onChange,
            )
        }
    }
}

@Composable
private fun SliderField(field: CardField, value: String, onChange: (String) -> Unit) {
    val number = field.number(value)
    val range = field.sliderRange(number)
    val shown = number.coerceIn(range.start, range.endInclusive)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Slider(
            value = shown.toFloat(),
            onValueChange = { moved ->
                val next = CardField.written(field.snapped(moved.toDouble(), range))
                if (next != value) onChange(next)
            },
            valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
            colors = SliderDefaults.colors(thumbColor = ConduitColors.Accent, activeTrackColor = ConduitColors.Accent),
            modifier = Modifier.weight(1f).semantics {
                contentDescription = field.label ?: field.id
                stateDescription = CardField.written(shown)
            },
        )
        Text(
            CardField.written(shown),
            color = ConduitColors.TextSecondary,
            fontSize = 15.sp,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun StepperField(field: CardField, value: String, onChange: (String) -> Unit) {
    val number = field.number(value)
    val name = field.label ?: field.id

    @Composable
    fun step(up: Boolean) {
        val next = field.stepped(number, up)
        IconButton(onClick = { next?.let { onChange(CardField.written(it)) } }, enabled = next != null) {
            Icon(
                if (up) ConduitIcons.PlusCircle else ConduitIcons.MinusCircle,
                contentDescription = if (up) "$name +" else "$name \u2212",
                tint = if (next != null) ConduitColors.Accent else ConduitColors.TextSecondary.copy(alpha = 0.4f),
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        step(up = false)
        Text(
            CardField.written(number),
            color = ConduitColors.TextPrimary,
            fontSize = 15.sp,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        step(up = true)
    }
}

@Composable
private fun FieldBox(
    value: String,
    placeholder: String?,
    lines: Int,
    onChange: (String) -> Unit,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.noAutofill(),
        minLines = lines,
        maxLines = maxOf(lines, 8),
        textStyle = TextStyle(color = ConduitColors.TextPrimary, fontSize = 15.sp),
        cursorBrush = SolidColor(ConduitColors.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ConduitColors.SurfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty() && placeholder != null) {
                    Text(tr(placeholder), color = ConduitColors.TextSecondary, fontSize = 15.sp)
                }
                inner()
            }
        },
    )
}

@Composable
private fun ChoiceField(field: CardField, value: String, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ConduitColors.SurfaceVariant)
                .clickable { expanded = true }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                // A value outside the options reads as a dash until one is picked.
                text = value.takeIf { it in field.options } ?: "\u2013",
                color = ConduitColors.TextPrimary,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            Icon(ConduitIcons.ChevronDown, null, Modifier.size(14.dp), tint = ConduitColors.TextSecondary)
        }
        ConduitDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            field.options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onChange(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun DateField(field: CardField, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val timed = value.contains("T")
    val parsed = remember(value) { parseDate(value) }
    if (parsed == null) {
        // No day yet: a tap sends none until one is picked.
        Row(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, ConduitColors.TextSecondary.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                .clickable { onChange(dateText(Calendar.getInstance(), timed = false)) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Not set"), color = ConduitColors.TextPrimary, fontSize = 15.sp)
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = value.replace('T', ' '),
            color = ConduitColors.TextPrimary,
            fontSize = 15.sp,
            modifier = Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ConduitColors.SurfaceVariant)
                .clickable {
                    DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            val picked = (parsed.clone() as Calendar).apply { set(year, month, day) }
                            if (timed) {
                                TimePickerDialog(
                                    context,
                                    { _, hour, minute ->
                                        picked.set(Calendar.HOUR_OF_DAY, hour)
                                        picked.set(Calendar.MINUTE, minute)
                                        onChange(dateText(picked, timed = true))
                                    },
                                    parsed.get(Calendar.HOUR_OF_DAY),
                                    parsed.get(Calendar.MINUTE),
                                    true,
                                ).show()
                            } else {
                                onChange(dateText(picked, timed = false))
                            }
                        },
                        parsed.get(Calendar.YEAR),
                        parsed.get(Calendar.MONTH),
                        parsed.get(Calendar.DAY_OF_MONTH),
                    ).show()
                }
                .padding(horizontal = 12.dp, vertical = 12.dp),
        )
        // A field Hermes left without a day can go back to none.
        if (field.value == null) {
            Icon(
                ConduitIcons.Xmark,
                contentDescription = tr("Clear"),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onChange("") }
                    .padding(14.dp)
                    .size(16.dp),
                tint = ConduitColors.TextSecondary,
            )
        }
    }
}

/** A date field's text as a day (and time), or null (`RichFieldDates.date`, `RichComposedCardViews.swift:372-392`). */
private fun parseDate(text: String): Calendar? {
    if (!ComposedCards.isRealDate(text)) return null
    return Calendar.getInstance().apply {
        clear()
        set(text.substring(0, 4).toInt(), text.substring(5, 7).toInt() - 1, text.substring(8, 10).toInt())
        if (text.length > 10) {
            set(Calendar.HOUR_OF_DAY, text.substring(11, 13).toInt())
            set(Calendar.MINUTE, text.substring(14, 16).toInt())
        }
    }
}

/** A date as the schema writes it: YYYY-MM-DD, or with THH:MM (`RichFieldDates.text`). */
internal fun dateText(date: Calendar, timed: Boolean): String {
    val day = "%04d-%02d-%02d".format(
        date.get(Calendar.YEAR),
        date.get(Calendar.MONTH) + 1,
        date.get(Calendar.DAY_OF_MONTH),
    )
    return if (timed) "%sT%02d:%02d".format(day, date.get(Calendar.HOUR_OF_DAY), date.get(Calendar.MINUTE)) else day
}

// MARK: - Buttons (`RichComposedCardViews.swift:416-593`)

/**
 * A card's buttons: open and copy work anywhere; send and tap only where
 * the open chat can send ([LocalCardActions]), and only while it can.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ComposedButtonRow(
    card: ButtonCard,
    buttons: List<CardButton>,
    values: Map<String, String>,
    /** Hands a run button to the card's code; null where none runs, so run buttons are off. */
    onRun: ((CardButton) -> Unit)? = null,
) {
    val actions = LocalCardActions.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val taps = ComposedTapMemory.shared
    var asking by remember { mutableStateOf<CardButton?>(null) }
    // Redraws a "Sent" button when its hold passes; nothing else would.
    var tick by remember { mutableIntStateOf(0) }

    @Suppress("UNUSED_VARIABLE")
    val redraw = tick // read, so a passed hold redraws the row
    val shown = buttons.filter { button ->
        when (button.action) {
            CardButtonAction.Open -> button.opensOnThisPhone
            CardButtonAction.Copy -> true
            CardButtonAction.Send -> actions != null
            CardButtonAction.Tap -> actions != null
            CardButtonAction.Run -> true
        }
    }
    if (shown.isEmpty()) return

    val numbersFit = ComposedCards.numbersFit(card, values)
    val chat = actions?.chat.orEmpty()

    fun run(button: CardButton) {
        // Hermes may have turned busy or the connection dropped while a
        // confirmation was open: check again.
        if (button.action == CardButtonAction.Send || button.action == CardButtonAction.Tap) {
            if (actions == null || !actions.canSend || !actions.composerEmpty) return
            if (button.action == CardButtonAction.Tap && !numbersFit) return
        }
        when (button.action) {
            CardButtonAction.Open -> button.openUrl?.let { openUrl(context, it) }
            CardButtonAction.Copy -> button.target?.let { clipboard.setText(AnnotatedString(it)) }
            CardButtonAction.Send -> button.target?.let { actions?.send?.invoke(it) }
            CardButtonAction.Run -> onRun?.invoke(button)
            CardButtonAction.Tap -> {
                val id = button.id ?: return
                val send = actions ?: return
                val key = taps.key(card, id, chat)
                taps.set(key, ComposedTapMemory.State.Sending)
                val body = ComposedCards.tapBody(card, id, values)
                val message = ComposedCards.tapMessage(button, card)
                (send.scope ?: scope).launch {
                    val took = try {
                        send.tap(body, message)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        taps.set(key, null)
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                    taps.set(key, if (took) ComposedTapMemory.State.Sent else null)
                }
            }
        }
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shown.forEach { button ->
            val key = button.id?.let { taps.key(card, it, chat) }
            val state = key?.let { taps.state(it) }
            val heldUntil = key?.let { taps.heldUntil(it) }
            LaunchedEffect(heldUntil) {
                if (heldUntil != null) {
                    delay((heldUntil - System.currentTimeMillis()).coerceAtLeast(0) + 500)
                    tick++
                }
            }
            val enabled = when (button.action) {
                CardButtonAction.Open, CardButtonAction.Copy -> true
                CardButtonAction.Run -> onRun != null
                CardButtonAction.Send -> actions != null && actions.canSend && actions.composerEmpty
                CardButtonAction.Tap ->
                    state == null && actions != null && actions.canSend && actions.composerEmpty && numbersFit
            }
            val colors = buttonColors(button.style)
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .alpha(if (enabled) 1f else 0.4f)
                    // Half the least height, so a one-line button stays a pill and a taller one keeps its text.
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.second)
                    .clickable(enabled = enabled) {
                        if (button.confirm != null ||
                            button.style == CardButtonStyle.Destructive && button.action == CardButtonAction.Tap
                        ) {
                            asking = button
                        } else {
                            run(button)
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    state == ComposedTapMemory.State.Sending ->
                        CircularProgressIndicator(Modifier.size(14.dp), color = colors.first, strokeWidth = 2.dp)
                    state == ComposedTapMemory.State.Sent ->
                        Icon(ConduitIcons.Checkmark, null, Modifier.size(14.dp), tint = colors.first)
                    else -> composedSymbol(button.symbol)?.let {
                        Icon(it, null, Modifier.size(14.dp), tint = colors.first)
                    }
                }
                Text(
                    text = if (state == ComposedTapMemory.State.Sent) tr("Sent") else button.label,
                    color = colors.first,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    asking?.let { button ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(button.confirm ?: button.label) },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    run(button)
                }) {
                    Text(
                        button.label,
                        color = if (button.style == CardButtonStyle.Destructive) ConduitColors.Destructive else ConduitColors.Accent,
                    )
                }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(tr("Cancel")) } },
        )
    }
}

/** A button's text color and fill (`RichComposedCardViews.swift:482-499`). */
private fun buttonColors(style: CardButtonStyle): Pair<Color, Color> = when (style) {
    CardButtonStyle.Primary -> Color.White to ConduitColors.Accent
    CardButtonStyle.Destructive -> ConduitColors.Destructive to ConduitColors.Destructive.copy(alpha = 0.12f)
    CardButtonStyle.Plain -> ConduitColors.Accent to ConduitColors.Accent.copy(alpha = 0.12f)
}
