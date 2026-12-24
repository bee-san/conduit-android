package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.ProfileConfigOptions
import app.conduit.android.data.ProfileConfigSchema
import app.conduit.android.data.ProfileSettingControl
import app.conduit.android.data.ProfileSettingField
import app.conduit.android.data.ProfileSettingValue
import app.conduit.android.data.ProfileSettings
import app.conduit.android.data.ProfileSettingsPage
import app.conduit.android.data.ReplySpeedSetting
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsLanding
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.settingsSearchAnchor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZoneId

private enum class ModelSettingsTab {
    MODEL,
    FALLBACKS,
    HELPERS,
}

/**
 * Config-driven profile settings page built on [SettingsSubpageScaffold] and
 * [ConduitSettingsCard]. Saves one field at a time; a failed save displays inline
 * and restores the previous value.
 */
@Composable
fun ProfileSettingsScreen(
    connection: ConduitConnection,
    page: ProfileSettingsPage,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    val state = remember(page) { SettingsPageState(connection, scope) }
    var reloadTick by remember(page) { mutableIntStateOf(0) }
    var modelTab by rememberSaveable(page) {
        mutableStateOf(
            when {
                SettingsLanding.isHeadedFor(tr("Fallback models")) -> ModelSettingsTab.FALLBACKS
                SettingsLanding.isHeadedFor(tr("Helper models")) -> ModelSettingsTab.HELPERS
                else -> ModelSettingsTab.MODEL
            },
        )
    }

    LaunchedEffect(page, reloadTick) { state.load(page) }
    LaunchedEffect(state.savedKey) {
        val key = state.savedKey ?: return@LaunchedEffect
        delay(SAVED_CONFIRMATION_MS)
        if (state.savedKey == key) state.savedKey = null
    }

    val cards = buildList {
        if (page.fields.isNotEmpty()) add(page.fieldsHeader?.let { tr(it) } to page.fields)
        page.sections.forEach { add(tr(it.title) to it.fields) }
    }.mapNotNull { (title, fields) ->
        val shown = fields.mapNotNull { state.schema.resolve(it) }
        if (shown.isEmpty()) null else title to shown
    }

    SettingsSubpageScaffold(
        title = tr(page.title),
        subtitle = page.subtitle.takeIf { it.isNotEmpty() }?.let { tr(it) },
        onBack = onBack,
        modifier = modifier,
        loading = state.loading,
        actions = {
            ConduitControlCapsule {
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = tr("Reload"),
                    enabled = !state.loading,
                    onClick = { reloadTick += 1 },
                )
            }
        },
    ) {
        if (page == ProfileSettingsPage.MODEL) {
            item(key = "model-tabs") {
                SettingsSegmentedBar(
                    options = ModelSettingsTab.entries,
                    selectedOption = modelTab,
                    labelOf = { tab ->
                        when (tab) {
                            ModelSettingsTab.MODEL -> tr("Model")
                            ModelSettingsTab.FALLBACKS -> tr("Fallbacks")
                            ModelSettingsTab.HELPERS -> tr("Helpers")
                        }
                    },
                    onSelect = { modelTab = it },
                )
            }
            item(key = "model-tab-${modelTab.name}") {
                when (modelTab) {
                    ModelSettingsTab.MODEL -> ModelDefaultsSection(connection)
                    ModelSettingsTab.FALLBACKS -> FallbackModelsSection(connection)
                    ModelSettingsTab.HELPERS -> HelperModelsSection(connection)
                }
            }
        }

        if (page != ProfileSettingsPage.MODEL || modelTab == ModelSettingsTab.MODEL) {
            if (state.loading) {
                item(key = "profile-loading") {
                    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = ConduitColors.Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = tr("Loading profile settings…"),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                            )
                        }
                    }
                }
            } else {
                state.loadError?.let { message ->
                    item(key = "profile-load-error") {
                        SettingsNoticeBanner(
                            message = tr(message),
                            isError = true,
                        )
                    }
                }
                cards.forEachIndexed { cardIndex, (title, fields) ->
                    item(key = "profile-card-$cardIndex-${title.orEmpty()}") {
                        SettingsFieldCard(title, fields, state)
                    }
                }
            }
        }

        // Kept on this device, so it shows without Hermes' answer.
        if (page == ProfileSettingsPage.CHAT) {
            item(key = "reply-speed") {
                ReplySpeedCard()
            }
            item(key = "chat-device-settings") {
                ChatDeviceSettingsCards()
            }
        }
    }
}

/**
 * Show reply speed: each reply's tokens per second beside its time, kept on this device.
 */
@Composable
private fun ReplySpeedCard() {
    val context = LocalContext.current
    val enabled by ReplySpeedSetting.enabled.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSectionHeader(title = tr("Reply speed"), horizontalPadding = 0.dp)
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = tr("Show reply speed"),
                    subtitle = tr(
                        "Shows how fast each reply was written, in tokens per second, at the start of its row. " +
                            "The Conduit plugin measures it from your provider's token counts and the time the model " +
                            "spent writing, so replies from before plugin 0.204.0 show none.",
                    ),
                    icon = Icons.Rounded.Speed,
                    iconTint = ConduitColors.Accent,
                    checked = enabled,
                    onCheckedChange = { ReplySpeedSetting.set(context, it) },
                )
            }
        }
    }
}

/** The page's state: the values Hermes gave, the schema, the dynamic choices, and each row's save status. */
private class SettingsPageState(
    private val connection: ConduitConnection,
    private val scope: CoroutineScope,
) {
    var values by mutableStateOf<Map<String, ProfileSettingValue>>(emptyMap())
    var drafts by mutableStateOf<Map<String, String>>(emptyMap())
    var schema by mutableStateOf(ProfileConfigSchema())
    var options by mutableStateOf(ProfileConfigOptions())
    var loading by mutableStateOf(true)
    var loadError by mutableStateOf<String?>(null)
    var savingKey by mutableStateOf<String?>(null)
    var savedKey by mutableStateOf<String?>(null)
    var fieldErrors by mutableStateOf<Map<String, String>>(emptyMap())

    suspend fun load(page: ProfileSettingsPage) {
        loading = true
        loadError = null
        schema = try {
            connection.profileConfigSchema()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProfileConfigSchema()
        }
        options = try {
            connection.profileConfigOptions()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProfileConfigOptions()
        }
        val loaded = try {
            connection.profileSettings(page.keys)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = "Could not load profile settings."
            emptyMap()
        }
        values = loaded
        drafts = loaded.mapValues { it.value.textValue ?: "" }
        loading = false
    }

    fun value(field: ProfileSettingField): ProfileSettingValue? = values[field.key]

    fun boolValue(field: ProfileSettingField, defaultValue: Boolean): Boolean =
        value(field)?.boolValue ?: defaultValue

    fun textValue(field: ProfileSettingField, defaultValue: String): String =
        value(field)?.textValue ?: defaultValue

    /** What a text field shows: what was typed here, else the saved value, else the control's default. */
    fun draft(field: ProfileSettingField): String =
        drafts[field.key] ?: defaultValueText(field)

    fun editDraft(field: ProfileSettingField, text: String) {
        drafts = drafts + (field.key to text)
        fieldErrors = fieldErrors - field.key
    }

    /** Saves the typed value of a text, number, list or time-zone field. */
    fun commitDraft(field: ProfileSettingField) {
        if (savingKey != null) return
        val raw = draft(field)
        when (field.control) {
            is ProfileSettingControl.Number -> {
                val number = ProfileSettingValue.parseNumber(raw)
                if (number == null) {
                    fieldErrors = fieldErrors + (field.key to trf("Enter a valid number for %s.", field.label))
                    return
                }
                commit(field, ProfileSettingValue.Number(number))
            }
            ProfileSettingControl.TimeZone -> {
                val zone = resolveTimeZone(raw)
                if (zone == null) {
                    fieldErrors = fieldErrors + (
                        field.key to tr("That isn't a time zone name. Use one like America/Toronto or Europe/Paris, or leave it blank for the server's local time.")
                        )
                    return
                }
                drafts = drafts + (field.key to zone)
                commit(field, ProfileSettingValue.Text(zone))
            }
            ProfileSettingControl.StringList -> {
                commit(field, ProfileSettingValue.StringList(listEntries(raw)))
            }
            else -> {
                commit(field, ProfileSettingValue.Text(raw))
            }
        }
    }

    /** Saves one value, one save at a time; a failure shows and puts the old value back. */
    fun commit(field: ProfileSettingField, value: ProfileSettingValue) {
        if (savingKey != null) return
        val previous = values[field.key]
        values = values + (field.key to value)
        fieldErrors = fieldErrors - field.key
        if (savedKey == field.key) savedKey = null
        savingKey = field.key
        scope.launch {
            val ok = try {
                connection.setProfileSetting(field.key, value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (ok) {
                when (field.control) {
                    is ProfileSettingControl.Text,
                    is ProfileSettingControl.Number,
                    ProfileSettingControl.StringList,
                    ProfileSettingControl.TimeZone -> drafts = drafts + (field.key to (value.textValue ?: ""))
                    else -> Unit
                }
                if (savingKey == field.key) savingKey = null
                savedKey = field.key
            } else {
                values = if (previous == null) values - field.key else values + (field.key to previous)
                fieldErrors = fieldErrors + (field.key to trf("Could not save %s.", field.label))
                if (savingKey == field.key) savingKey = null
            }
        }
    }

    private fun defaultValueText(field: ProfileSettingField): String = when (val control = field.control) {
        is ProfileSettingControl.Text -> control.defaultValue
        is ProfileSettingControl.Number -> ProfileSettingValue.numberText(control.defaultValue)
        is ProfileSettingControl.Options -> control.defaultValue
        is ProfileSettingControl.LabeledOptions -> control.defaultValue
        else -> ""
    }
}

@Composable
private fun SettingsFieldCard(
    title: String?,
    fields: List<ProfileSettingField>,
    state: SettingsPageState,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (title != null) {
            ConduitSectionHeader(title = tr(title), horizontalPadding = 0.dp)
        }
        ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                fields.forEachIndexed { index, field ->
                    if (index > 0) {
                        ConduitHairlineDivider(insetStart = 14.dp)
                    }
                    ProfileFieldRow(field, state)
                }
            }
        }
    }
}

@Composable
private fun ProfileFieldRow(field: ProfileSettingField, state: SettingsPageState) {
    val enabled = state.savingKey == null
    Column(modifier = Modifier.fillMaxWidth()) {
        when (val control = field.control) {
            is ProfileSettingControl.Toggle -> {
                SettingsToggleRow(
                    title = tr(field.label),
                    subtitle = tr(field.help),
                    checked = state.boolValue(field, control.defaultValue),
                    enabled = enabled,
                    onCheckedChange = { state.commit(field, ProfileSettingValue.Bool(it)) },
                )
            }
            is ProfileSettingControl.TextToggle -> {
                val offValue = control.offValue
                val checked = state.textValue(
                    field,
                    if (control.defaultValue) control.onValue else control.offValue,
                ) != offValue
                SettingsToggleRow(
                    title = tr(field.label),
                    subtitle = tr(field.help),
                    checked = checked,
                    enabled = enabled,
                    onCheckedChange = { on ->
                        state.commit(
                            field,
                            ProfileSettingValue.Text(if (on) control.onValue else control.offValue),
                        )
                    },
                )
            }
            is ProfileSettingControl.Options,
            is ProfileSettingControl.LabeledOptions -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FieldLabel(field)
                    ChoiceControl(field, state, enabled)
                }
            }
            is ProfileSettingControl.Text -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FieldLabel(field)
                    TextFieldControl(field, state, enabled, KeyboardType.Text)
                }
            }
            is ProfileSettingControl.Number -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FieldLabel(field)
                    TextFieldControl(field, state, enabled, KeyboardType.Decimal)
                }
            }
            ProfileSettingControl.StringList -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FieldLabel(field)
                    ListFieldControl(field, state, enabled)
                }
            }
            ProfileSettingControl.TimeZone -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FieldLabel(field)
                    TextFieldControl(field, state, enabled, KeyboardType.Text, placeholder = tr("Server's local time"))
                    TimeZoneShortcuts(field, state, enabled)
                }
            }
        }
        SaveStatus(field, state)
    }
}

@Composable
private fun FieldLabel(field: ProfileSettingField) {
    Column(
        modifier = Modifier.fillMaxWidth().settingsSearchAnchor(tr(field.label), markOutset = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = tr(field.label),
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
        Text(
            text = tr(field.help),
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
        )
    }
}

@Composable
private fun ChoiceControl(field: ProfileSettingField, state: SettingsPageState, enabled: Boolean) {
    val choices: List<Pair<String, String>> = when (val control = field.control) {
        is ProfileSettingControl.Options -> ProfileSettings.choices(field, state.options).map { option ->
            option to tr(ProfileSettings.labelFor(field.key, ProfileSettings.shownValue(field.key, option)))
        }
        is ProfileSettingControl.LabeledOptions -> control.options.map { it.value to tr(it.label) }
        else -> emptyList()
    }
    val current = state.textValue(field, defaultChoice(field))

    // Use a frosted glass segmented bar when there are 2–4 concise choices.
    val useSegmented = choices.size in 2..4 &&
        choices.all { it.second.length <= 14 } &&
        choices.any { it.first == current }

    if (useSegmented) {
        SettingsSegmentedBar(
            options = choices.map { it.first },
            selectedOption = current,
            labelOf = { value -> choices.firstOrNull { it.first == value }?.second ?: value },
            onSelect = { value ->
                if (enabled) state.commit(field, ProfileSettingValue.Text(value))
            },
        )
        return
    }

    var expanded by remember(field.key) { mutableStateOf(false) }
    val shown = when (val control = field.control) {
        is ProfileSettingControl.Options ->
            tr(ProfileSettings.labelFor(field.key, ProfileSettings.shownValue(field.key, current)))
        is ProfileSettingControl.LabeledOptions ->
            control.options.firstOrNull { it.value == current }?.label?.let { tr(it) } ?: current
        else -> current
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            val shape = RoundedCornerShape(14.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(ConduitColors.CardFill, shape)
                    .border(0.5.dp, ConduitColors.CardStroke, shape)
                    .clickable(enabled = enabled && choices.isNotEmpty()) { expanded = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = shown,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            ConduitDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                choices.forEach { (value, label) ->
                    val isSelected = value == current
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = label,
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
                            expanded = false
                            state.commit(field, ProfileSettingValue.Text(value))
                        },
                    )
                }
            }
        }
        if (choices.isEmpty()) {
            Text(
                text = tr("No configured choices are available."),
                style = MaterialTheme.typography.labelSmall,
                color = ConduitColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun TextFieldControl(
    field: ProfileSettingField,
    state: SettingsPageState,
    enabled: Boolean,
    keyboardType: KeyboardType,
    placeholder: String? = null,
) {
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.draft(field),
            onValueChange = { state.editDraft(field, it) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text(placeholder ?: tr(field.label), color = ConduitColors.TextSecondary) },
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    state.commitDraft(field)
                    focus.clearFocus()
                },
            ),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ConduitAccentButton(
                label = tr("Save"),
                icon = Icons.Rounded.Save,
                style = AccentButtonStyle.TONAL,
                enabled = enabled,
                onClick = {
                    state.commitDraft(field)
                    focus.clearFocus()
                },
            )
        }
    }
}

@Composable
private fun ListFieldControl(field: ProfileSettingField, state: SettingsPageState, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.draft(field),
            onValueChange = { state.editDraft(field, it) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 8,
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text(tr(field.label), color = ConduitColors.TextSecondary) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Default),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ConduitAccentButton(
                label = tr("Save"),
                icon = Icons.Rounded.Save,
                style = AccentButtonStyle.TONAL,
                enabled = enabled,
                onClick = { state.commitDraft(field) },
            )
        }
    }
}

@Composable
private fun TimeZoneShortcuts(field: ProfileSettingField, state: SettingsPageState, enabled: Boolean) {
    val saved = state.textValue(field, "")
    val device = ZoneId.systemDefault().id
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!saved.trim().equals(device, ignoreCase = true)) {
            ConduitAccentButton(
                label = trf("Use this phone's time zone (%s)", device),
                icon = Icons.Rounded.Schedule,
                style = AccentButtonStyle.TONAL,
                enabled = enabled,
                onClick = {
                    state.editDraft(field, device)
                    state.commit(field, ProfileSettingValue.Text(device))
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (saved.trim().isNotEmpty()) {
            ConduitAccentButton(
                label = tr("Use the server's local time"),
                icon = Icons.Rounded.Schedule,
                style = AccentButtonStyle.TONAL,
                enabled = enabled,
                onClick = {
                    state.editDraft(field, "")
                    state.commit(field, ProfileSettingValue.Text(""))
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SaveStatus(field: ProfileSettingField, state: SettingsPageState) {
    when {
        state.savingKey == field.key -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            ) {
                CircularProgressIndicator(
                    color = ConduitColors.TextSecondary,
                    strokeWidth = 1.5.dp,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = tr("Saving…"),
                    style = MaterialTheme.typography.labelSmall,
                    color = ConduitColors.TextSecondary,
                )
            }
        }
        state.fieldErrors[field.key] != null -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = ConduitColors.Attention,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = state.fieldErrors[field.key].orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.Attention,
                )
            }
        }
        state.savedKey == field.key -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = ConduitColors.Success,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = tr("Saved"),
                    style = MaterialTheme.typography.labelSmall,
                    color = ConduitColors.Success,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
internal fun accentSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = ConduitColors.Background,
    checkedTrackColor = ConduitColors.Accent,
    uncheckedThumbColor = ConduitColors.TextSecondary,
    uncheckedTrackColor = ConduitColors.SurfaceVariant,
)

/** The value a choice field shows before Hermes answers. */
private fun defaultChoice(field: ProfileSettingField): String = when (val control = field.control) {
    is ProfileSettingControl.Options -> control.defaultValue
    is ProfileSettingControl.LabeledOptions -> control.defaultValue
    else -> ""
}

/** One entry per line, trimmed, blank lines dropped. */
private fun listEntries(text: String): List<String> =
    text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

private val zoneNames: Map<String, String> = buildMap {
    for (id in ZoneId.getAvailableZoneIds() + "UTC") {
        val key = id.lowercase()
        if (!containsKey(key)) put(key, id)
    }
}

/** A blank value is the server's local time; a known IANA name keeps its canonical spelling. */
private fun resolveTimeZone(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return zoneNames[trimmed.lowercase()]
        ?: zoneNames[trimmed.lowercase().replace(' ', '_')]
}

private const val SAVED_CONFIRMATION_MS = 2_000L
