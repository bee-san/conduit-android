package app.conduit.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.conduit.android.data.HostedApps
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.proto.ConnectionAnswer
import app.conduit.android.proto.ConnectionKind
import app.conduit.android.proto.ConnectionTarget
import app.conduit.android.proto.ConnectionTargetState
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitChatCard
import app.conduit.android.ui.theme.ConduitColors

/**
 * The card Hermes waits on when it connects or installs something, ported from iOS `ConnectionCard`:
 * a row per app, MCP server, plugin or skill, and Continue, which lets Hermes carry on without the rest.
 * Typed keys live only in this card's Compose state and go once with the approval.
 */
@Composable
fun ConnectionCard(
    card: ConnectionActivity,
    onAnswer: (ConnectionAnswer) -> Unit,
    modifier: Modifier = Modifier,
    onBrowseApps: (suggested: List<String>) -> Unit = {},
) {
    val drafts = remember(card.opId) { mutableStateMapOf<Pair<String, String>, String>() }
    val openedPages = remember(card.opId) { mutableStateListOf<String>() }
    val currentOnAnswer by rememberUpdatedState(onAnswer)
    LaunchedEffect(card) {
        drafts.keys.removeAll { (name, _) -> card.settled || card.targets.any { it.name == name && it.isResolved } }
    }
    LifecycleResumeEffect(card.opId) {
        if (openedPages.isNotEmpty()) currentOnAnswer(ConnectionAnswer.PageClosed)
        onPauseOrDispose { }
    }

    val (caption, tint) = cardStatus(card)
    ConduitChatCard(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp), tint = tint.copy(alpha = 0.08f)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val icon = if (card.suggested != null) Icons.Rounded.Apps else Icons.Rounded.Link
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                    Text(caption, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                    if (card.sentAtSeq != null) Spinner()
                }
                Text(card.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold))
            }

            card.suggested?.let { suggested ->
                suggested.forEach { slug ->
                    val title = ConnectionActivity.title(slug)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        HostedAppLogo(title, HostedApps.logoUrl(slug), 28.dp)
                        Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
                if (!card.settled) {
                    ConduitAccentButton(tr("Browse Apps"), { onBrowseApps(suggested) }, icon = Icons.Rounded.Apps, enabled = card.needsUser)
                }
            }
            card.targets.forEach { target ->
                key(target.name) {
                    TargetRow(
                        target = target,
                        live = !card.settled,
                        enabled = card.needsUser,
                        pageOpened = target.name in openedPages,
                        env = target.fields.associate { it.name to (drafts[target.name to it.name] ?: it.defaultValue) },
                        onType = { field, value -> drafts[target.name to field] = value },
                        onPageOpened = { openedPages += target.name },
                        onAnswer = {
                            if (it is ConnectionAnswer.NewPage) openedPages -= target.name
                            onAnswer(it)
                        },
                    )
                }
            }

            if (card.failed) {
                StatusRow(
                    Icons.Rounded.ErrorOutline, tr("Hermes did not receive that answer."),
                    ConduitColors.Destructive, MaterialTheme.typography.bodySmall,
                )
            }
            if (!card.settled) {
                ConduitAccentButton(
                    tr("Continue"), { onAnswer(ConnectionAnswer.Continue) }, style = AccentButtonStyle.TONAL, enabled = card.needsUser,
                )
                when {
                    card.suggested != null ->
                        Note(tr("Continue when you're done; Hermes carries on with the apps you connected."))
                    card.targets.none { it.takesAway } -> Note(tr("Continue lets Hermes carry on without what isn't connected yet."))
                }
            }
        }
    }
}

@Composable
private fun TargetRow(
    target: ConnectionTarget,
    live: Boolean,
    enabled: Boolean,
    pageOpened: Boolean,
    env: Map<String, String>,
    onType: (String, String) -> Unit,
    onPageOpened: () -> Unit,
    onAnswer: (ConnectionAnswer) -> Unit,
) {
    @Composable
    fun Action(verb: String, style: AccentButtonStyle, enabled: Boolean, onClick: () -> Unit) = ConduitAccentButton(
        verb, onClick, Modifier.semantics { contentDescription = "$verb ${target.title}" }, style = style, enabled = enabled,
    )
    val context = LocalContext.current
    var noBrowser by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            val icon = when (target.kind) {
                ConnectionKind.Connector -> null
                ConnectionKind.Mcp -> Icons.Rounded.Dns
                ConnectionKind.Plugin -> Icons.Rounded.Extension
                ConnectionKind.Skill -> Icons.Rounded.AutoAwesome
            }
            if (icon == null) {
                HostedAppLogo(target.title, HostedApps.logoUrl(target.name), 32.dp)
            } else {
                Icon(icon, contentDescription = null, tint = ConduitColors.AuraText, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(target.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
                val connected = target.state == ConnectionTargetState.Connected && target.discoveryError == null
                Note(stateWord(target, live, pageOpened), if (connected) ConduitColors.Success else ConduitColors.TextSecondary)
            }
            val url = target.connectUrl
            when {
                !live -> Unit
                target.opensPage && url != null -> Action(tr("Connect"), AccentButtonStyle.PRIMARY, enabled) {
                    noBrowser = !openInBrowserTab(context, url)
                    if (!noBrowser) onPageOpened()
                }
                target.needsNewPage -> Action(tr("Try Again"), AccentButtonStyle.TONAL, enabled) {
                    onAnswer(ConnectionAnswer.NewPage(target.name))
                }
                target.isWorking -> Spinner()
            }
        }
        if (target.isInstall) {
            target.summary?.let { Note(it) }
            val warns = target.scanStatus == "warnings" || target.scanStatus == "failed"
            scanLine(target)?.let {
                StatusRow(
                    if (warns) Icons.Rounded.GppMaybe else Icons.Rounded.VerifiedUser, it,
                    if (warns) ConduitColors.Attention else ConduitColors.TextSecondary, MaterialTheme.typography.bodySmall,
                )
            }
        }
        // What approving runs or contacts, whole, as Hermes Desktop shows it.
        if (live && !target.isResolved && target.launch.isNotEmpty()) {
            Text(
                target.launch.joinToString("\n"),
                Modifier.fillMaxWidth().heightIn(max = 120.dp)
                    .background(ConduitColors.TextPrimary.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
                    .verticalScroll(rememberScrollState()).padding(12.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val detail = target.detail?.takeIf { !target.isResolved } ?: target.discoveryError
        detail?.let { Note(it) }
        if (live && noBrowser) Note(tr("No browser is available to sign in with."), ConduitColors.Destructive)

        if (live && target.asksApproval) {
            if (target.fields.isNotEmpty()) target.instructions?.let { Note(it) }
            target.fields.forEach { field ->
                PromptField(
                    env[field.name].orEmpty(), { onType(field.name, it) }, placeholder = "", enabled = enabled,
                    keyboardType = if (field.secret) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done,
                    masked = field.secret, resetKey = field.name,
                    label = if (field.required) trf("%s (required)", field.label) else field.label,
                )
            }
        }
        if (live && target.canSkip) {
            Row(Modifier.fillMaxWidth(), if (target.asksApproval) Arrangement.SpaceBetween else Arrangement.End, Alignment.CenterVertically) {
                if (target.asksApproval) {
                    val style = if (target.action == "remove") AccentButtonStyle.DESTRUCTIVE else AccentButtonStyle.PRIMARY
                    Action(approveVerb(target), style, enabled && target.hasRequired(env)) {
                        onAnswer(ConnectionAnswer.Approve(target.name, env))
                    }
                }
                Action(tr("Skip"), AccentButtonStyle.TONAL, enabled) { onAnswer(ConnectionAnswer.Skip(target.name)) }
            }
        }
    }
}

@Composable
private fun Note(text: String, color: Color = ConduitColors.TextSecondary) =
    Text(text, color = color, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Spinner() = CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.5.dp, color = ConduitColors.Attention)

private fun cardStatus(card: ConnectionActivity): Pair<String, Color> = when {
    card.sentAtSeq != null -> tr("SENDING") to ConduitColors.Attention
    card.failed -> tr("TRY AGAIN") to ConduitColors.Destructive
    !card.settled -> tr("HERMES IS WAITING") to ConduitColors.Attention
    else -> tr("DONE") to ConduitColors.TextSecondary
}

/** iOS calls every approval but an install or a turn on "Connect"; Hermes also asks before it turns off or removes a server. */
private fun approveVerb(target: ConnectionTarget): String = when (target.action) {
    "install" -> tr("Install")
    "enable" -> tr("Turn on")
    "disable" -> tr("Turn off")
    "remove" -> tr("Remove")
    else -> tr("Connect")
}

internal fun stateWord(target: ConnectionTarget, live: Boolean, pageOpened: Boolean): String {
    val undone = when {
        target.takesAway -> tr("Unchanged")
        target.isInstall -> tr("Not installed")
        else -> tr("Not connected")
    }
    return when (target.state) {
        ConnectionTargetState.Connected -> when {
            target.action == "disable" -> tr("Turned off")
            target.action == "remove" -> tr("Removed")
            target.discoveryError != null -> tr("Connected, but its tools didn't load")
            target.isInstall -> tr("Installed")
            else -> tr("Connected")
        }
        ConnectionTargetState.Skipped -> tr("Skipped")
        ConnectionTargetState.Pending, ConnectionTargetState.Initiated -> when {
            live && target.isWorking -> tr("Working…")
            live && target.opensPage && pageOpened -> tr("Waiting for the sign-in…")
            target.alreadyInstalled -> tr("Already installed")
            else -> undone
        }
        else -> undone
    }
}

/** A catalog item's tier and the catalog's scan of it, as they come. */
private fun scanLine(target: ConnectionTarget): String? = listOfNotNull(
    when (target.tier) {
        "official" -> tr("Official")
        "verified" -> tr("Verified")
        "community" -> tr("Community")
        else -> null
    },
    when (target.scanStatus) {
        "passed" -> tr("Security scan passed")
        "warnings" -> tr("Security scan found warnings")
        "failed" -> tr("Security scan failed")
        else -> null
    },
    target.scanSummary.takeIf { target.scanStatus != "passed" },
).joinToString(" · ").ifEmpty { null }
