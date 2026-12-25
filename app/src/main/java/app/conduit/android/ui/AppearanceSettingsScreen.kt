package app.conduit.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.conduit.android.data.AppLanguages
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.Accent
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.AccentChoice
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.BotFaceStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.CustomAccentColor
import app.conduit.android.ui.theme.CustomAccentColorPick
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.V2Tab
import app.conduit.android.ui.theme.ThemePreference
import app.conduit.android.ui.theme.conduitPressable

/**
 * Settings > Appearance: Live Preview + Accent color swatches + Custom hex/HSV picker,
 * Theme segmented bar, Avatar shape segmented bar, and App language picker.
 */
@Composable
fun AppearanceSettingsScreen(onBack: () -> Unit, unavailableTabs: Set<V2Tab> = emptySet()) {
    val context = LocalContext.current
    var editingTabs by rememberSaveable { mutableStateOf(false) }
    // Kept here so coming back from Edit Tabs lands where it was left.
    val listState = rememberLazyListState()
    if (editingTabs) {
        TabsSettingsScreen(unavailableTabs, onBack = { editingTabs = false })
        return
    }
    val currentAccent = AppearanceSettings.accent
    val currentAccentLabel = when (currentAccent) {
        is AccentChoice -> currentAccent.title
        is CustomAccentColorPick -> tr("Custom color")
    }

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Appearance"),
        onBack = onBack,
        listState = listState,
    ) {
        // 1. Live Preview & Accent Color
        item(key = "accent-preview") {
            ConduitSectionHeader(title = tr("Accent color"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = tr("Live Preview"),
                        style = MaterialTheme.typography.labelLarge,
                        color = ConduitColors.TextSecondary,
                    )
                    AccentPreview(accentLabel = currentAccentLabel)
                    Footnote(tr("Choose the color of your own messages and Conduit’s highlights."))
                    AccentSwatches(
                        selected = currentAccent,
                        onSelect = { AppearanceSettings.setAccent(context, it) },
                    )
                }
            }
        }

        // 2. Theme
        item(key = "theme") {
            ConduitSectionHeader(title = tr("Theme"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSegmentedBar(
                        options = ThemePreference.entries,
                        selectedOption = AppearanceSettings.preference,
                        labelOf = { it.title },
                        onSelect = { AppearanceSettings.setPreference(context, it) },
                    )
                    Footnote(tr("Choose how Conduit appears across this device."))
                }
            }
        }

        // 3. Avatar shape
        item(key = "avatar-shape") {
            ConduitSectionHeader(title = tr("Avatar shape"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSegmentedBar(
                        options = BotFaceStyle.entries,
                        selectedOption = AppearanceSettings.faceStyle,
                        labelOf = { it.title },
                        onSelect = { AppearanceSettings.setFaceStyle(context, it) },
                    )
                    Footnote(tr("Choose the shape of bot and profile pictures and group chat icons. People’s own pictures stay round."))
                }
            }
        }

        // 4. Chat preview in the session list (issue #150)
        item(key = "chat-preview") {
            ConduitSectionHeader(title = tr("Chats"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        title = tr("Show chat preview in session list"),
                        subtitle = tr("Each chat shows its newest message under its name. Turn this off for a plainer list with only names and times."),
                        checked = AppearanceSettings.showChatPreview,
                        onCheckedChange = { AppearanceSettings.setShowChatPreview(context, it) },
                    )
                }
            }
        }

        // 5. Moving background
        item(key = "moving-background") {
            ConduitSectionHeader(title = tr("Moving background"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        title = tr("Moving background"),
                        subtitle = tr("The soft glows behind your chats drift slowly. Turn this off to keep them still. Reduce Motion and Battery Saver keep them still too."),
                        checked = AppearanceSettings.backdropDrift,
                        onCheckedChange = { AppearanceSettings.setBackdropDrift(context, it) },
                    )
                }
            }
        }

        // 6. Tabs
        item(key = "tabs") {
            ConduitSectionHeader(title = tr("Tabs"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
                        Footnote(tr("Choose the order of the tabs, hide the ones you don't use, and add Pulse, Artifacts or Inbox as tabs. Conduit opens on the first tab."))
                    }
                    SettingsBadgeRow(
                        title = tr("Edit Tabs"),
                        subtitle = AppearanceSettings.tabs.shown.filterNot { it in unavailableTabs }.joinToString(" · ") { it.title },
                        icon = Icons.Rounded.SwapHoriz,
                        onClick = { editingTabs = true },
                    )
                }
            }
        }

        // 7. App language
        item(key = "app-language") {
            ConduitSectionHeader(title = tr("App language"), horizontalPadding = 0.dp)
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LanguageMenuRow(
                        selected = AppLanguageController.selection,
                        onSelect = { tag -> context.findActivity()?.let { AppLanguageController.select(it, tag) } },
                    )
                    Footnote(tr("Choose the language Conduit’s interface uses. Speech, transcription, and provider language settings are unaffected."))
                }
            }
        }
    }
}

/**
 * App language selector with a tinted squircle icon badge and a dropdown menu using
 * `Icons.Rounded.Check` for the active choice.
 */
@Composable
private fun LanguageMenuRow(selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val choices = listOf(AppLanguages.SYSTEM to tr("System Default")) +
        AppLanguages.shipped.map { it.tag to it.name }
    val shown = choices.firstOrNull { it.first == selected }?.second ?: tr("System Default")
    val rowShape = RoundedCornerShape(12.dp)
    val badgeShape = RoundedCornerShape(9.dp)
    val tint = ConduitColors.AuraText

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .conduitPressable(interactionSource = interactionSource)
                .clip(rowShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.08f)),
                    role = Role.Button,
                ) { open = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(tint.copy(alpha = 0.14f))
                    .border(0.5.dp, tint.copy(alpha = 0.25f), badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Language,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = tr("Language"),
                style = MaterialTheme.typography.bodyLarge,
                color = ConduitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = shown,
                    style = MaterialTheme.typography.labelLarge,
                    color = ConduitColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ConduitColors.TextTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (tag, name) ->
                val isSelected = tag == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            text = name,
                            color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = tr("Selected"),
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        onSelect(tag)
                    },
                )
            }
        }
    }
}

/** The Activity under a Compose context (its wrappers peeled off), or null. */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** A frosted glass segmented control backed by [SettingsSegmentedBar]. */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    if (options.isEmpty()) return
    val indices = options.indices.toList()
    val safeSelected = selected.coerceIn(0, options.lastIndex)
    SettingsSegmentedBar(
        options = indices,
        selectedOption = safeSelected,
        labelOf = { tr(options[it]) },
        onSelect = onSelect,
    )
}

/**
 * Six preset swatches plus a custom color wheel swatch, custom hex entry field, and optional
 * HSV sliders. Uses `Icons.Rounded.Check` inside selected swatches.
 */
@Composable
private fun AccentSwatches(selected: Accent, onSelect: (Accent) -> Unit) {
    val view = LocalView.current
    val isDark = AppearanceSettings.isDark
    val isCustom = selected is CustomAccentColorPick
    var sliders by remember { mutableStateOf(isCustom) }
    var customHex by rememberSaveable(AppearanceSettings.lastCustom.hex) {
        mutableStateOf(AppearanceSettings.lastCustom.hex)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccentChoice.entries.forEach { preset ->
                val isSelected = preset == selected
                val fill = preset.color(isDark)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(fill, CircleShape)
                            .border(
                                width = if (isSelected) 2.5.dp else 0.5.dp,
                                color = if (isSelected) ConduitColors.TextPrimary else ConduitColors.CardStroke,
                                shape = CircleShape,
                            )
                            .clickable(role = Role.RadioButton) {
                                Haptics.selection(view)
                                sliders = false
                                onSelect(preset)
                            }
                            .semantics {
                                semanticsSelected = isSelected
                                contentDescription = preset.title
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = markColor(fill),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        text = preset.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) ConduitColors.TextPrimary else ConduitColors.TextSecondary,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }

            // 7th swatch: custom colour wheel
            val customPick = (selected as? CustomAccentColorPick)
                ?: CustomAccentColorPick(AppearanceSettings.lastCustom)
            val shade = customPick.color(isDark)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.sweepGradient(
                                listOf(
                                    Color.Red,
                                    Color.Yellow,
                                    Color.Green,
                                    Color.Cyan,
                                    Color.Blue,
                                    Color.Magenta,
                                    Color.Red,
                                ),
                            ),
                            CircleShape,
                        )
                        .border(
                            width = if (isCustom) 2.5.dp else 0.5.dp,
                            color = if (isCustom) ConduitColors.TextPrimary else ConduitColors.CardStroke,
                            shape = CircleShape,
                        )
                        .clickable(role = Role.RadioButton) {
                            Haptics.selection(view)
                            sliders = !sliders || !isCustom
                            if (!isCustom) onSelect(customPick)
                        }
                        .semantics {
                            semanticsSelected = isCustom
                            contentDescription = tr("Custom color")
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(shade, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isCustom) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = markColor(shade),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                Text(
                    text = tr("Custom"),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCustom) ConduitColors.TextPrimary else ConduitColors.TextSecondary,
                    fontWeight = if (isCustom) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }

        // Custom hex accent entry
        val parsedCustom = CustomAccentColor.fromHex(customHex.trim())
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = customHex,
                onValueChange = { customHex = it.take(7) },
                label = { Text(tr("Custom hex (#RRGGBB)")) },
                singleLine = true,
                isError = customHex.isNotBlank() && parsedCustom == null,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            ConduitAccentButton(
                label = tr("Apply"),
                icon = Icons.Rounded.Palette,
                style = AccentButtonStyle.TONAL,
                enabled = parsedCustom != null,
                onClick = {
                    parsedCustom?.let {
                        sliders = true
                        onSelect(CustomAccentColorPick(it))
                    }
                },
            )
        }

        if (isCustom) {
            if (sliders) {
                CustomColorSliders(AppearanceSettings.lastCustom) {
                    customHex = it.hex
                    onSelect(CustomAccentColorPick(it))
                }
            }
            Footnote(tr("Your color is adjusted where needed so text stays readable in light and dark mode."))
        }
    }
}

/** Hue, saturation and brightness sliders for the custom accent. */
@Composable
private fun CustomColorSliders(current: CustomAccentColor, onPick: (CustomAccentColor) -> Unit) {
    val hsv = remember(current) {
        FloatArray(3).also { android.graphics.Color.RGBToHSV(current.red, current.green, current.blue, it) }
    }
    fun emit(h: Float, s: Float, v: Float) {
        val argb = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
        onPick(
            CustomAccentColor.fromBytes(
                android.graphics.Color.red(argb),
                android.graphics.Color.green(argb),
                android.graphics.Color.blue(argb),
            ),
        )
    }
    val colors = SliderDefaults.colors(
        thumbColor = ConduitColors.Accent,
        activeTrackColor = ConduitColors.Accent,
    )
    Column {
        Text(tr("Hue"), style = MaterialTheme.typography.labelMedium, color = ConduitColors.TextSecondary)
        Slider(hsv[0], { emit(it, hsv[1], hsv[2]) }, valueRange = 0f..360f, colors = colors)
        Text(tr("Saturation"), style = MaterialTheme.typography.labelMedium, color = ConduitColors.TextSecondary)
        Slider(hsv[1], { emit(hsv[0], it, hsv[2]) }, valueRange = 0f..1f, colors = colors)
        Text(tr("Brightness"), style = MaterialTheme.typography.labelMedium, color = ConduitColors.TextSecondary)
        Slider(hsv[2], { emit(hsv[0], hsv[1], it) }, valueRange = 0f..1f, colors = colors)
    }
}

/** Live chat bubble and highlight preview for Appearance settings. */
@Composable
private fun AccentPreview(accentLabel: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.End)
                .clip(RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                .background(
                    Brush.linearGradient(listOf(ConduitColors.UserBubble, ConduitColors.UserBubbleShade)),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = trf("How does %s look in chat?", accentLabel),
                style = MaterialTheme.typography.bodyMedium,
                color = ConduitColors.OnUserBubble,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("Highlights"),
                style = MaterialTheme.typography.labelLarge,
                color = ConduitColors.Accent,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = tr("Your messages"),
                style = MaterialTheme.typography.labelSmall,
                color = ConduitColors.TextSecondary,
            )
        }
    }
}

/** Black or white, whichever stands out on [fill] (higher WCAG contrast). */
internal fun markColor(fill: Color): Color {
    val luminance = fill.luminance()
    val onBlack = (luminance + 0.05f) / 0.05f
    val onWhite = 1.05f / (luminance + 0.05f)
    return if (onBlack >= onWhite) Color.Black else Color.White
}
