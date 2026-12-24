package app.conduit.android.ui

import app.conduit.android.data.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.conduit.android.data.ProfileModelDefaults
import app.conduit.android.data.ReasoningLevel
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.settingsSearchAnchor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Settings > Models & providers > Default model, after iOS
 * `ProfileModelSettingsDetail` (AuxiliaryViews.swift:2540-2700): the saved
 * provider, model and reasoning for new sessions in this profile, picked from
 * Hermes' catalog and saved together by "Save model defaults". iOS opens a
 * chooser page; here each pick is a menu. Fallback and helper models are in
 * ModelExtrasSections.kt; image generation is not built.
 */
@Composable
fun ModelDefaultsSection(connection: ConduitConnection) {
    val scope = rememberCoroutineScope()
    var defaults by remember { mutableStateOf<ProfileModelDefaults?>(null) }
    var failed by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var reasoning by remember { mutableStateOf("medium") }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload) {
        failed = false
        val loaded = try {
            connection.modelDefaults()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (loaded == null) {
            failed = true
        } else {
            defaults = loaded
            val (p, m) = loaded.selection
            provider = p
            model = m
            reasoning = loaded.reasoning
        }
    }

    InfoSection(tr("Default model")) {
        Footnote(tr("These defaults apply to new sessions in this profile."))
        val current = defaults
        when {
            current == null && failed -> {
                Footnote("Couldn't load Hermes' model catalog.")
                ActionButton(tr("Try Again"), ConduitColors.Accent) { reload += 1 }
            }
            current == null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp)
            }
            else -> {
                val row = current.providers.firstOrNull { it.name == provider }
                MenuRow(
                    label = tr("Provider"),
                    value = row?.title ?: provider.ifEmpty { tr("Not set") },
                    choices = current.providers.map { it.name to it.title },
                    onPick = { picked ->
                        if (picked != provider) {
                            provider = picked
                            model = current.providers.firstOrNull { it.name == picked }?.models?.firstOrNull()?.id.orEmpty()
                            saved = false
                        }
                    },
                )
                val models = row?.models.orEmpty()
                val shownModels = if (model.isNotEmpty() && models.none { it.id == model }) {
                    // A saved model the catalog no longer lists stays the pick.
                    listOf(model to model) + models.map { it.id to (it.label ?: it.id) }
                } else {
                    models.map { it.id to (it.label ?: it.id) }
                }
                MenuRow(
                    label = tr("Model"),
                    value = shownModels.firstOrNull { it.first == model }?.second ?: model.ifEmpty { tr("Not set") },
                    choices = shownModels,
                    onPick = { model = it; saved = false },
                )
                MenuRow(
                    label = tr("Reasoning"),
                    value = ReasoningLevel.displayTitle(reasoning),
                    choices = ReasoningLevel.entries.map { it.word to it.title },
                    onPick = { reasoning = it; saved = false },
                )
                ActionButton(
                    label = when {
                        saving -> tr("Saving…")
                        saved -> tr("Saved")
                        else -> tr("Save model defaults")
                    },
                    tint = ConduitColors.Accent,
                    enabled = !saving && provider.isNotEmpty() && model.isNotEmpty(),
                ) {
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            connection.setMainModel(provider, model, reasoning)
                            saved = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = dashboardErrorMessage(e)
                        } finally {
                            saving = false
                        }
                    }
                }
                error?.let { Text(it, color = ConduitColors.Attention, fontSize = 13.sp, lineHeight = 17.sp) }
            }
        }
    }
}

/** A label with its current value on the right; tapping opens a menu of [choices] (value to shown title). */
@Composable
internal fun MenuRow(label: String, value: String, choices: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .background(ConduitColors.overlay(0.05f), RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { open = true }
                .settingsSearchAnchor(tr(label))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr(label), color = ConduitColors.TextSecondary, fontSize = 15.sp)
            Spacer(Modifier.width(12.dp))
            Spacer(Modifier.weight(1f))
            Text(
                value,
                color = ConduitColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(2f, fill = false),
            )
            Text("  ⌄", color = ConduitColors.TextSecondary, fontSize = 15.sp)
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (id, title) ->
                DropdownMenuItem(text = { Text(tr(title)) }, onClick = { open = false; onPick(id) })
            }
        }
    }
}
