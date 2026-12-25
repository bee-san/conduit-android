package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.CustomHeader
import app.conduit.android.net.CustomHeaderIssue
import app.conduit.android.net.CustomHeaderPolicy
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A header being edited. A class, so that rows are told apart by identity and not by what is typed. */
private class HeaderRow(saved: CustomHeader) {
    var name by mutableStateOf(saved.name)
    var value by mutableStateOf(saved.value)
    var revealed by mutableStateOf(false)
    val header get() = CustomHeader(name, value)

    /** Dropped on save, so it never blocks it. */
    val isBlank get() = name.isBlank() && value.isEmpty()
}

internal fun extraHeadersIntro(): String =
    tr("For reverse proxies such as Pangolin, Traefik, or nginx that check a header. Sent only to this server, over HTTPS.")

/**
 * What is saved for [serverUrl], or null for the moment it takes to open the
 * encrypted file, which happens off the main thread.
 */
@Composable
internal fun savedExtraHeaders(serverUrl: String): List<CustomHeader>? {
    val store = CustomHeaderStore.shared
    val saved by store.saved.collectAsState()
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    return saved?.let { store.headers(serverUrl) }
}

/**
 * The extra headers sent to one server (iOS `CustomHeadersEditorSheet`), opened
 * from the sign-in screen and Settings > Connection. Back leaves without saving.
 */
@Composable
fun CustomHeadersScreen(serverUrl: String, onClose: () -> Unit) {
    val saved = savedExtraHeaders(serverUrl)
    val rows = remember(serverUrl, saved != null) { saved.orEmpty().map(::HeaderRow).toMutableStateList() }
    val origin = CustomHeaderPolicy.origin(serverUrl)

    fun problem(row: HeaderRow): String? = when {
        row.isBlank -> null
        else -> CustomHeaderPolicy.issue(row.header)?.message
            ?: tr("This header is already in the list.")
                .takeIf { rows.count { other -> other.name.trim().equals(row.name.trim(), ignoreCase = true) } > 1 }
    }

    BackHandler(onBack = onClose)
    SettingsSubpageScaffold(
        title = tr("Extra headers"),
        subtitle = origin?.removeSuffix(":443"),
        onBack = onClose,
        modifier = Modifier.imePadding(),
    ) {
        item(key = "intro") {
            if (origin != null) {
                Footnote(extraHeadersIntro())
            } else {
                SettingsNoticeBanner(tr("Extra headers are only sent over HTTPS. Enter an https:// server address first."))
            }
        }
        // Not before the saved ones are there: Save would replace them.
        if (saved != null) item(key = "headers") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEachIndexed { index, row ->
                    key(row) { HeaderCard(row, index + 1, problem(row), onRemove = { rows.remove(row) }) }
                }
                ConduitAccentButton(
                    label = tr("Add header"),
                    icon = Icons.Rounded.Add,
                    style = AccentButtonStyle.TONAL,
                    onClick = { rows.add(HeaderRow(CustomHeader("", ""))) },
                    modifier = Modifier.fillMaxWidth(),
                )
                ConduitAccentButton(
                    label = tr("Save"),
                    enabled = origin != null && rows.all { problem(it) == null },
                    onClick = {
                        CustomHeaderStore.shared.setHeaders(serverUrl, rows.map { it.header })
                        onClose()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun HeaderCard(row: HeaderRow, number: Int, problem: String?, onRemove: () -> Unit) {
    val valueIsWrong = CustomHeaderPolicy.issue(row.header) == CustomHeaderIssue.InvalidValue
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = row.name,
                onValueChange = { row.name = it },
                label = { Text(trf("Header %s name", number)) },
                singleLine = true,
                isError = problem != null && !valueIsWrong,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth().noAutofill(),
            )
            OutlinedTextField(
                value = row.value,
                onValueChange = { row.value = it },
                label = { Text(trf("Header %s value", number)) },
                singleLine = true,
                isError = valueIsWrong,
                visualTransformation = if (row.revealed) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { row.revealed = !row.revealed }) {
                        Icon(
                            imageVector = if (row.revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (row.revealed) tr("Hide value") else tr("Show value"),
                            tint = ConduitColors.TextSecondary,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().noAutofill(),
            )
            (problem ?: CustomHeaderPolicy.note(row.header))?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem != null) ConduitColors.Destructive else ConduitColors.Attention,
                )
            }
            ConduitAccentButton(
                label = trf("Remove header %s", number),
                icon = Icons.Rounded.DeleteOutline,
                style = AccentButtonStyle.DESTRUCTIVE,
                onClick = onRemove,
            )
        }
    }
}
