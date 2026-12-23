package app.conduit.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.ReasoningLevel
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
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

/**
 * In-chat Model & Reasoning Effort picker bottom sheet: loads available providers & models
 * from the gateway, highlights the active model with [Icons.Rounded.Check], supports searching
 * or entering a custom model ID, and switches the active chat/profile model immediately.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatModelPickerSheet(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
) {
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    val view = LocalView.current
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.loadModelCatalog(force = true)
    }

    val trimmedQuery = query.trim()
    val filteredProviders = remember(modelState.providers, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            modelState.providers.filter { it.models.isNotEmpty() }
        } else {
            modelState.providers.mapNotNull { provider ->
                val providerMatches = provider.title.contains(trimmedQuery, ignoreCase = true) ||
                    provider.name.contains(trimmedQuery, ignoreCase = true)
                val matchingModels = if (providerMatches) {
                    provider.models
                } else {
                    provider.models.filter { model ->
                        model.id.contains(trimmedQuery, ignoreCase = true) ||
                            model.label?.contains(trimmedQuery, ignoreCase = true) == true
                    }
                }
                if (matchingModels.isNotEmpty()) provider.copy(models = matchingModels) else null
            }
        }
    }
    val hasExactListedMatch = remember(modelState.providers, trimmedQuery) {
        trimmedQuery.isNotEmpty() && modelState.providers.any { provider ->
            provider.models.any { it.id.equals(trimmedQuery, ignoreCase = true) }
        }
    }
    val activeShort = remember(modelState.model) {
        modelState.model.substringAfterLast('/').trim().takeIf { it.isNotEmpty() }
    }
    val activeReasoningLevel = remember(modelState.reasoning) {
        ReasoningLevel.fromWord(modelState.reasoning)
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
            ) {
                ConduitGlassControl(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = ConduitRadius.ControlCapsule,
                ) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = tr("Search models or enter ID"),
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
                item(key = "reasoning-effort") {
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
                if (trimmedQuery.isNotEmpty() && !hasExactListedMatch) {
                    item(key = "custom-model-$trimmedQuery") {
                        ConduitSettingsCard(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !modelState.saving,
                            onClick = {
                                Haptics.tap(view)
                                val customProvider = modelState.provider.ifBlank {
                                    modelState.providers.firstOrNull { it.isCurrent }?.name
                                        ?: modelState.providers.firstOrNull()?.name.orEmpty()
                                }
                                viewModel.selectModel(
                                    provider = customProvider,
                                    model = trimmedQuery,
                                    reasoning = modelState.reasoning,
                                    onSuccess = onDismiss,
                                )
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
                                    text = trf("Use \"%s\"", trimmedQuery),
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
                } else if (filteredProviders.isEmpty() && modelState.error == null) {
                    item(key = "models-empty") {
                        Text(
                            text = if (trimmedQuery.isNotEmpty()) {
                                tr("No matching models found.")
                            } else {
                                tr("No models available.")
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
                    items(items = filteredProviders, key = { it.name }) { provider ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ConduitSectionHeader(
                                title = provider.title,
                                count = provider.models.size,
                                horizontalPadding = 4.dp,
                            )
                            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    provider.models.forEachIndexed { index, item ->
                                        if (index > 0) {
                                            ConduitHairlineDivider(insetStart = 14.dp, insetEnd = 14.dp)
                                        }
                                        val isActive = item.id.equals(modelState.model.trim(), ignoreCase = true) &&
                                            (modelState.provider.isBlank() || provider.matches(modelState.provider))
                                        val primaryLabel = item.label?.trim()?.takeIf { it.isNotEmpty() } ?: item.id
                                        val secondaryLabel = if (primaryLabel != item.id) item.id else null

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .clickable(
                                                    enabled = !modelState.saving,
                                                    role = SemanticsRole.RadioButton,
                                                ) {
                                                    Haptics.tap(view)
                                                    viewModel.selectModel(
                                                        provider = provider.name,
                                                        model = item.id,
                                                        reasoning = modelState.reasoning,
                                                        onSuccess = onDismiss,
                                                    )
                                                }
                                                .semantics { selected = isActive }
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = primaryLabel,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (isActive) ConduitColors.Accent else ConduitColors.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (secondaryLabel != null) {
                                                    Text(
                                                        text = secondaryLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = ConduitColors.TextTertiary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            if (item.reasoningCapable) {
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
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
