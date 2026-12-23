package app.conduit.android.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.ModelInfo
import app.conduit.android.data.ModelPickerPrefs
import app.conduit.android.data.ModelQuickPick
import app.conduit.android.data.ModelQuickPicks
import app.conduit.android.data.ModelVisibility
import app.conduit.android.data.ProviderInfo
import app.conduit.android.data.ReasoningLevel
import app.conduit.android.data.modelSearchMatches
import app.conduit.android.data.modelSearchTypedID
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsStatusPill

/** One dashboard's pinned, recent, hidden and folded models, as Compose state that saves itself. */
internal class ModelPickerChoices(private val context: Context, private val dashboardId: String?) {
    var quickPicks by mutableStateOf(ModelPickerPrefs.loadQuickPicks(context, dashboardId))
        private set
    var visibility by mutableStateOf(ModelPickerPrefs.loadVisibility(context, dashboardId))
        private set

    fun updateQuickPicks(change: (ModelQuickPicks) -> ModelQuickPicks) {
        quickPicks = change(quickPicks)
        ModelPickerPrefs.saveQuickPicks(context, dashboardId, quickPicks)
    }

    fun updateVisibility(change: (ModelVisibility) -> ModelVisibility) {
        visibility = change(visibility)
        ModelPickerPrefs.saveVisibility(context, dashboardId, visibility)
    }
}

/** The open chat's [ModelPickerChoices]; each switch Hermes accepts joins the recent models. */
@Composable
internal fun rememberModelPickerChoices(viewModel: ChatViewModel, dashboardId: String?): ModelPickerChoices {
    val context = LocalContext.current
    val choices = remember(dashboardId) { ModelPickerChoices(context, dashboardId) }
    LaunchedEffect(viewModel, choices) {
        viewModel.modelSwitches.collect { (to, from) -> choices.updateQuickPicks { it.recordSwitch(to, from) } }
    }
    return choices
}

/**
 * In-chat Model & Reasoning Effort picker bottom sheet: loads available providers & models
 * from the gateway, highlights the active model with [Icons.Rounded.Check], supports searching
 * or entering a custom model ID, and switches the active chat/profile model immediately.
 * Pinned and recent models lead the provider groups, which fold; Edit hides providers and
 * models (iOS `ModelPickerView`). [choices] keeps all of that on this phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatModelPickerSheet(
    viewModel: ChatViewModel,
    choices: ModelPickerChoices,
    onDismiss: () -> Unit,
) {
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    val view = LocalView.current
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadModelCatalog(force = true)
    }

    val trimmedQuery = query.trim()
    val searching = trimmedQuery.isNotEmpty()
    // Edit lists what is hidden too, so it can be shown again.
    val listedProviders = remember(modelState.providers, choices.visibility, editing) {
        if (editing) modelState.providers.filter { it.models.isNotEmpty() } else choices.visibility.visible(modelState.providers)
    }
    val shownProviders = remember(listedProviders, trimmedQuery) {
        if (!searching) {
            listedProviders
        } else {
            listedProviders.mapNotNull { provider ->
                val matches = modelSearchMatches(trimmedQuery, listOf(provider)).map { it.model }
                if (matches.isEmpty()) null else provider.copy(models = matches)
            }
        }
    }
    val quickRows = remember(listedProviders, choices.quickPicks, modelState.provider, modelState.model) {
        val current = ModelQuickPick(modelState.provider, modelState.model.trim())
        choices.quickPicks.run { pinnedRows(listedProviders) + recentRows(listedProviders, current) }
    }
    val typedId = remember(modelState.providers, trimmedQuery) { modelSearchTypedID(trimmedQuery, modelState.providers) }
    val activeShort = remember(modelState.model) {
        modelState.model.substringAfterLast('/').trim().takeIf { it.isNotEmpty() }
    }
    val activeReasoningLevel = remember(modelState.reasoning) {
        ReasoningLevel.fromWord(modelState.reasoning)
    }

    fun pick(provider: String, model: String) {
        Haptics.tap(view)
        viewModel.selectModel(provider, model, reasoning = modelState.reasoning, onSuccess = onDismiss)
    }

    val modelRow: @Composable (ProviderInfo, ModelInfo, Boolean) -> Unit = { provider, model, isQuickPick ->
        ModelRow(
            provider = provider,
            model = model,
            isQuickPick = isQuickPick,
            isActive = model.id.equals(modelState.model.trim(), ignoreCase = true) &&
                (modelState.provider.isBlank() || provider.matches(modelState.provider)),
            isPinned = choices.quickPicks.isPinned(provider, model.id),
            enabled = !modelState.saving,
            onPick = { pick(provider.name, model.id) },
            onTogglePin = {
                Haptics.selection(view)
                choices.updateQuickPicks { it.togglePin(provider, model.id) }
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConduitColors.Background,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .navigationBarsPadding(),
        ) {
            ConduitSheetHeader(
                title = tr("Model"),
                subtitle = activeShort,
                onDismiss = onDismiss,
            )

            // Search or enter a custom model ID
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConduitGlassControl(
                    modifier = Modifier.weight(1f),
                    cornerRadius = ConduitRadius.ControlCapsule,
                ) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = if (editing) tr("Search providers or models") else tr("Search models or enter ID"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = ConduitColors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = ConduitColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = { query = "" }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = tr("Clear search"),
                                        tint = ConduitColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = ConduitColors.Accent,
                            focusedTextColor = ConduitColors.TextPrimary,
                            unfocusedTextColor = ConduitColors.TextPrimary,
                        ),
                    )
                }
                TextButton(
                    onClick = {
                        Haptics.tap(view)
                        editing = !editing
                    },
                ) {
                    Text(if (editing) tr("Done") else tr("Edit"), color = ConduitColors.Accent)
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(
                    start = ConduitSpacing.ScreenHorizontal,
                    end = ConduitSpacing.ScreenHorizontal,
                    top = 4.dp,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Reasoning effort selector
                if (!editing) item(key = "reasoning-effort") {
                    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Psychology,
                                    contentDescription = null,
                                    tint = ConduitColors.Scheduled,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = tr("Reasoning effort"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ConduitColors.TextSecondary,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReasoningLevel.entries.forEach { level ->
                                    val isSelected = activeReasoningLevel == level
                                    val pillShape = RoundedCornerShape(50)
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 32.dp)
                                            .clip(pillShape)
                                            .background(
                                                if (isSelected) {
                                                    ConduitColors.Accent.copy(alpha = 0.16f)
                                                } else {
                                                    ConduitColors.overlay(0.05f)
                                                },
                                                pillShape,
                                            )
                                            .border(
                                                width = if (isSelected) 1.dp else 0.5.dp,
                                                color = if (isSelected) ConduitColors.Accent else ConduitColors.CardStroke,
                                                shape = pillShape,
                                            )
                                            .clickable(
                                                enabled = !modelState.saving,
                                                role = SemanticsRole.RadioButton,
                                            ) {
                                                Haptics.tap(view)
                                                viewModel.selectReasoning(level.word)
                                            }
                                            .semantics { selected = isSelected }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = level.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Deferred switch banner when a reply is still running
                modelState.deferredNote?.takeIf { it.isNotBlank() }?.let { note ->
                    item(key = "model-deferred-note") {
                        SettingsNoticeBanner(message = note)
                    }
                }

                // Error banner (non-blocking when providers are cached, retry CTA when empty)
                modelState.error?.takeIf { it.isNotBlank() }?.let { err ->
                    item(key = "model-error") {
                        ConduitGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 16.dp,
                            tint = ConduitColors.Error.copy(alpha = 0.12f),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = ConduitColors.Error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ConduitColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (modelState.providers.isEmpty()) {
                                    ConduitAccentButton(
                                        label = tr("Try Again"),
                                        style = AccentButtonStyle.TONAL,
                                        onClick = { viewModel.loadModelCatalog(force = true) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Custom model ID row when user types a model ID not already listed
                if (typedId != null && !editing) {
                    item(key = "custom-model-$typedId") {
                        ConduitSettingsCard(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !modelState.saving,
                            onClick = {
                                val customProvider = modelState.provider.ifBlank {
                                    modelState.providers.firstOrNull { it.isCurrent }?.name
                                        ?: modelState.providers.firstOrNull()?.name.orEmpty()
                                }
                                pick(customProvider, typedId)
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = ConduitColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = trf("Use \"%s\"", typedId),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ConduitColors.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                SettingsStatusPill(label = tr("Custom"), color = ConduitColors.Accent)
                            }
                        }
                    }
                }

                if (editing) {
                    item(key = "visibility-note") {
                        Text(
                            text = tr("Hiding a provider preserves its individual model choices. These filters stay on this device."),
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                } else if (!searching && quickRows.isNotEmpty()) {
                    item(key = "pinned-and-recent") {
                        ModelGroup(title = tr("Pinned and recent")) {
                            quickRows.forEachIndexed { index, row ->
                                if (index > 0) ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                                modelRow(row.provider, row.model, true)
                            }
                        }
                    }
                }

                // Loading indicator while first catalog load is in flight
                if (modelState.loading && modelState.providers.isEmpty()) {
                    item(key = "models-loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = ConduitColors.Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                } else if (shownProviders.isEmpty() && modelState.error == null) {
                    item(key = "models-empty") {
                        Text(
                            text = when {
                                searching -> tr("No matching models found.")
                                modelState.providers.any { it.models.isNotEmpty() } ->
                                    tr("All providers are hidden. Tap Edit to restore one.")
                                else -> tr("No models available.")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                        )
                    }
                } else {
                    items(items = shownProviders, key = { it.name }) { provider ->
                        ModelGroup(
                            title = provider.title,
                            count = provider.models.size,
                            // A search shows every match, whatever is folded.
                            collapsed = if (searching) null else choices.visibility.isCollapsed(provider.name),
                            onToggleCollapse = {
                                Haptics.tap(view)
                                choices.updateVisibility { it.toggleCollapsed(provider.name) }
                            },
                            trailing = { if (editing) ProviderVisibilitySwitch(provider, choices) },
                        ) {
                            if (editing) {
                                ModelVisibilityRows(provider, choices)
                            } else {
                                provider.models.forEachIndexed { index, model ->
                                    if (index > 0) ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                                    modelRow(provider, model, false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A titled card of model rows; one with a null [collapsed] can't be folded. */
@Composable
private fun ModelGroup(
    title: String,
    count: Int? = null,
    collapsed: Boolean? = null,
    onToggleCollapse: () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    rows: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ConduitSectionHeader(
            title = title,
            modifier = if (collapsed == null) Modifier else Modifier
                .heightIn(min = 44.dp)
                .semantics { stateDescription = if (collapsed) tr("Collapsed") else tr("Expanded") },
            count = count,
            collapsed = collapsed,
            onToggleCollapse = onToggleCollapse.takeIf { collapsed != null },
            horizontalPadding = 4.dp,
            trailing = trailing,
        )
        if (collapsed != true) {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) { rows() }
            }
        }
    }
}

private val ModelInfo.title: String get() = label?.trim()?.takeIf { it.isNotEmpty() } ?: id

/** One model: a tap picks it, a long press offers Pin. A quick pick names its provider and has a pin button. */
@Composable
private fun ModelRow(
    provider: ProviderInfo,
    model: ModelInfo,
    isQuickPick: Boolean,
    isActive: Boolean,
    isPinned: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val view = LocalView.current
    var menuOpen by remember { mutableStateOf(false) }
    val title = model.title
    val detail = if (isQuickPick) provider.title else model.id.takeIf { it != title }
    val pinLabel = if (isPinned) tr("Unpin") else tr("Pin")
    val verticalPadding = if (isQuickPick) 2.dp else 10.dp

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .combinedClickable(
                    enabled = enabled,
                    role = SemanticsRole.RadioButton,
                    onLongClickLabel = pinLabel,
                    onLongClick = {
                        Haptics.longPress(view)
                        menuOpen = true
                    },
                    onClick = onPick,
                )
                .semantics { selected = isActive }
                .padding(start = 14.dp, top = verticalPadding, end = if (isQuickPick) 2.dp else 14.dp, bottom = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isActive) ConduitColors.Accent else ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isQuickPick) ConduitColors.TextSecondary else ConduitColors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (model.reasoningCapable) {
                Icon(
                    imageVector = Icons.Rounded.Psychology,
                    contentDescription = tr("Supports reasoning"),
                    tint = ConduitColors.TextTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (isActive) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = tr("Active model"),
                    tint = ConduitColors.Accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (isQuickPick) {
                // Several providers can serve one model, so the spoken label names both.
                val spokenName = "$title, ${provider.title}"
                IconButton(onClick = onTogglePin, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (isPinned) trf("Unpin %s", spokenName) else trf("Pin %s", spokenName),
                        tint = if (isPinned) ConduitColors.Accent else ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        // Composed only while open, as a provider can list hundreds of models.
        if (menuOpen) ConduitDropdownMenu(expanded = true, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(pinLabel) },
                leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onTogglePin()
                },
            )
        }
    }
}

/** Edit's switch for a whole provider, at the end of its header. */
@Composable
private fun ProviderVisibilitySwitch(provider: ProviderInfo, choices: ModelPickerChoices) {
    val view = LocalView.current
    val hidden = choices.visibility.isProviderHidden(provider.name)
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .toggleable(value = !hidden, role = SemanticsRole.Switch) { visible ->
                Haptics.selection(view)
                choices.updateVisibility { it.setProviderHidden(provider.name, !visible) }
            }
            .semantics { contentDescription = provider.title },
        contentAlignment = Alignment.Center,
    ) {
        VisibilityPill(hidden)
    }
}

/** Edit's rows for one provider: each listed model's id with a switch, under Show all and Hide all. */
@Composable
private fun ModelVisibilityRows(provider: ProviderInfo, choices: ModelPickerChoices) {
    val view = LocalView.current
    fun setHidden(models: List<ModelInfo>, hidden: Boolean) {
        Haptics.selection(view)
        choices.updateVisibility { saved -> saved.setModelsHidden(provider.name, models.map { it.id }, hidden) }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        listOf(tr("Show all") to false, tr("Hide all") to true).forEach { (label, hidden) ->
            TextButton(
                onClick = { setHidden(provider.models, hidden) },
                modifier = Modifier.semantics { contentDescription = "$label, ${provider.title}" },
            ) {
                Text(label, color = ConduitColors.Accent)
            }
        }
    }
    provider.models.forEach { model ->
        val hidden = choices.visibility.isModelHidden(provider.name, model.id)
        ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .toggleable(value = !hidden, role = SemanticsRole.Switch) { visible -> setHidden(listOf(model), !visible) }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = model.id,
                style = MaterialTheme.typography.bodyMedium,
                color = if (hidden) ConduitColors.TextSecondary else ConduitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            VisibilityPill(hidden)
        }
    }
}

@Composable
private fun VisibilityPill(hidden: Boolean) = SettingsStatusPill(
    label = if (hidden) tr("Hidden") else tr("Visible"),
    color = if (hidden) ConduitColors.TextSecondary else ConduitColors.Success,
)
