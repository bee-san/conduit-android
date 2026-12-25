package app.conduit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.HostedApp
import app.conduit.android.data.HostedAppAccount
import app.conduit.android.data.HostedAppState
import app.conduit.android.data.HostedAppTool
import app.conduit.android.data.HostedApps
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.conduitMenuItemColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The apps a search on the Connectors tab shows beyond the person's own. */
private const val FOUND_APPS = 8

/** The Connectors tab's rows: the person's own apps, those to sign in again first, then what a search finds. */
internal fun connectorsTabApps(apps: List<HostedApp>, query: String): List<HostedApp> {
    val (yours, others) = apps.filter { it.matches(query) }.partition(HostedApp::isYours)
    return yours.sortedWith(compareByDescending(HostedApp::needsReconnect).thenBy { it.title.lowercase() }) +
        if (query.isBlank()) emptyList() else others.take(FOUND_APPS)
}

/**
 * The Connectors tab's Apps section (iOS `HostedAppsSection`): the person's apps and Browse Apps.
 * Nothing on a Hermes without hosted apps. [onOpen] gets an app's slug, or null for Browse Apps.
 */
internal fun LazyListScope.hostedAppsSection(state: HostedAppsState, query: String, onRetry: () -> Unit, onOpen: (String?) -> Unit) {
    val snapshot = state.snapshot
    if (snapshot == null) {
        val error = state.error ?: return
        item(key = "apps-title") { CapabilitySectionTitle(tr("Apps")) }
        item(key = "apps-error") { RetryNotice(error, state.loading, onRetry) }
        return
    }
    val shown = connectorsTabApps(snapshot.apps, query)
    if (!snapshot.available || (query.isNotBlank() && shown.isEmpty())) return
    item(key = "apps-title") { CapabilitySectionTitle(tr("Apps")) }
    items(shown, key = { "app-" + it.slug }) { app -> HostedAppRow(app) { onOpen(app.slug) } }
    if (query.isBlank()) {
        item(key = "apps-browse") {
            if (shown.isEmpty()) {
                ExtraRow(tr("Connect an App"), detail = tr("Gmail, Slack, Notion and more: sign in once and Hermes can use them."), onClick = { onOpen(null) })
            } else {
                ExtraRow(tr("Browse Apps"), detail = trf("%s apps", snapshot.catalog.size), onClick = { onOpen(null) })
            }
        }
    }
    item(key = "apps-note") { Footnote(tr("Signed in through Nous Portal. Hermes keeps the sign-ins; changes apply to new chats.")) }
}

/** One app: its logo, name and state, opening its page. */
@Composable
private fun HostedAppRow(app: HostedApp, onClick: () -> Unit) = ExtraRow(
    title = app.title,
    pills = listOfNotNull(stateWord(app.state)),
    detail = rowDetail(app),
    onClick = onClick,
    leading = { HostedAppLogo(app.title, app.logo, 32.dp) },
)

/** The account that speaks for the app and how many tools are off, or the catalog's description when it isn't connected. */
private fun rowDetail(app: HostedApp): String = if (!app.connected) app.description else listOfNotNull(
    app.accounts.firstOrNull()?.name,
    app.accounts.size.takeIf { it > 1 }?.let { trf("%s accounts", it) },
    app.disabledTools.size.takeIf { it > 0 }?.let { trf("%s tools off", it) },
).joinToString(" · ")

private fun stateWord(state: HostedAppState): String? = when (state) {
    HostedAppState.Connected -> tr("Connected")
    HostedAppState.Expired -> tr("Sign in again")
    HostedAppState.Broken -> tr("Couldn't connect")
    HostedAppState.Connecting -> tr("Finishing sign-in")
    HostedAppState.Available -> null
    HostedAppState.Off -> tr("Off")
    HostedAppState.OffByOrganization -> tr("Off by your organization")
    HostedAppState.Unknown -> tr("Checking")
}

private fun categoryTitle(category: String): String = if (category.isEmpty()) tr("Other") else ConnectionActivity.title(category)

/**
 * Browse Apps and an app's page. [app] opens on that app's page, and Back leaves from there; null opens on the
 * directory, with the apps Hermes [suggested] in a chat first.
 */
@Composable
internal fun HostedAppsScreen(
    model: HostedAppsViewModel,
    connected: Boolean,
    onBack: () -> Unit,
    app: String? = null,
    suggested: List<String> = emptyList(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val back = { if (picked != null) picked = null else onBack() }
    BackHandler(onBack = back)
    val open = picked ?: app
    if (open == null) {
        HostedAppsDirectory(state, connected, query, { query = it }, suggested, listState, onRetry = model::reload, onOpen = { picked = it }, onBack = back)
    } else {
        HostedAppPage(open, model, state, connected, back)
    }
}

@Composable
private fun HostedAppsDirectory(
    state: HostedAppsState,
    connected: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    suggested: List<String>,
    listState: LazyListState,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
) {
    val apps = remember(state.snapshot, query) { state.snapshot?.apps.orEmpty().filter { it.matches(query) } }
    val picks = suggested.mapNotNull { slug -> apps.firstOrNull { it.slug == slug } }
    val groups = remember(apps) {
        apps.sortedBy { it.title.lowercase() }.groupBy { categoryTitle(it.category) }.toList().sortedBy { it.first.lowercase() }
    }
    SettingsSubpageScaffold(title = tr("Apps"), onBack = onBack, listState = listState) {
        item(key = "about") {
            Footnote(
                tr(
                    "Connect an app once and Hermes can read and act in it for you, in any chat. " +
                        "You sign in on the app's own page; Hermes and Nous Portal keep the sign-in, never Conduit.",
                ),
            )
        }
        item(key = "search") { ExtraSearchBar(query, tr("Search apps"), onQuery) }
        state.error?.let { item(key = "error") { RetryNotice(it, state.loading, onRetry) } }
        if (picks.isNotEmpty()) {
            item(key = "suggested") { CapabilitySectionTitle(tr("Suggested")) }
            items(picks, key = { "suggested-" + it.slug }) { app -> HostedAppRow(app) { onOpen(app.slug) } }
        }
        groups.forEach { (category, members) ->
            item(key = "category-$category") { CapabilitySectionTitle(category) }
            items(members, key = { "app-" + it.slug }) { app -> HostedAppRow(app) { onOpen(app.slug) } }
        }
        when {
            apps.isNotEmpty() -> Unit
            state.snapshot != null -> item(key = "none") {
                ConduitEmptyState(
                    Icons.Rounded.Apps,
                    title = if (query.isBlank()) tr("No apps listed") else tr("No matching apps"),
                    description = if (query.isBlank()) "" else trf("Nothing matches “%s”.", query.trim()),
                )
            }
            state.error == null -> item(key = "loading") { AppsWait(connected) }
        }
    }
}

/** Nothing is read before Hermes is connected. */
@Composable
private fun AppsWait(connected: Boolean) =
    if (connected) CapabilityLoadingRow() else Footnote(tr("Connect to Hermes to manage its apps."))

@Composable
private fun RetryNotice(message: String, loading: Boolean, onRetry: () -> Unit) =
    SettingsNoticeBanner(message = message, isError = true, trailing = {
        TextButton(onClick = onRetry, enabled = !loading) { Text(tr("Try Again")) }
    })

// ---------------------------------------------------------------- an app's page

@Composable
private fun HostedAppPage(slug: String, model: HostedAppsViewModel, state: HostedAppsState, connected: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = state.snapshot?.app(slug)
    var tools by remember { mutableStateOf<Result<List<HostedAppTool>>?>(null) }
    var toolsTry by remember { mutableIntStateOf(0) }
    // By id, so a rotation keeps the dialog; empty names a new account.
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    var disconnecting by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(app?.connected, toolsTry) {
        if (app?.connected != true || tools?.isSuccess == true) return@LaunchedEffect
        tools = null
        tools = try {
            Result.success(model.tools(slug, refresh = toolsTry > 0))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    LaunchedEffect(state.page) {
        state.page?.let { if (state.signingIn == slug) model.pageOpened(openInBrowserTab(context, it)) }
    }
    LifecycleStartEffect(model) {
        model.setVisible(true)
        onStopOrDispose { model.setVisible(false) }
    }
    DisposableEffect(model) {
        // The browser over the page isn't leaving it, and neither is a rotation.
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) model.stopSignIn() }
    }

    val canAct = connected && state.signingIn == null && !state.changing
    SettingsSubpageScaffold(title = app?.title ?: ConnectionActivity.title(slug), onBack = onBack) {
        if (app == null) {
            item(key = "wait") {
                state.error?.let { RetryNotice(it, state.loading, model::reload) } ?: AppsWait(connected)
            }
            return@SettingsSubpageScaffold
        }
        item(key = "header") { AppHeader(app) }
        item(key = "connection") { ConnectionSection(app, model, state, connected, canAct) }
        if (!app.connected) return@SettingsSubpageScaffold
        item(key = "accounts") { CapabilitySectionTitle(tr("Accounts")) }
        items(app.accounts, key = { "account-" + it.id }) { account ->
            AccountRow(
                account, several = app.accounts.size > 1, enabled = canAct,
                onRename = { naming = account.id },
                onSignIn = { model.signIn(slug, repairing = account.id) },
                onDisconnect = { disconnecting = account.id },
            )
        }
        item(key = "add-account") {
            // Without the rules nobody can tell whether the organization turned the app off.
            ConduitAccentButton(
                tr("Add Another Account"), { naming = "" }, style = AccentButtonStyle.TONAL,
                enabled = canAct && state.snapshot?.rulesFailed != true,
            )
        }
        item(key = "tools") { CapabilitySectionTitle(tr("Tools")) }
        toolRows(app, tools, state, canAct, onRetry = { toolsTry++ }, onChange = { model.setDisabledTools(slug, it) })
    }

    naming?.let { id ->
        val account = if (id.isEmpty()) null else app?.accounts?.firstOrNull { it.id == id } ?: return@let
        AccountNameDialog(app?.title.orEmpty(), account, app?.accounts.orEmpty(), onDismiss = { naming = null }) { name ->
            if (account != null) return@AccountNameDialog model.rename(account, name)
            if (state.snapshot?.rulesFailed == true) return@AccountNameDialog rulesUnread(app?.title.orEmpty())
            model.signIn(slug, alias = name)
            null
        }
    }
    app?.accounts?.firstOrNull { it.id == disconnecting }?.let { account ->
        ConfirmationDialog(
            title = tr("Disconnect this account?"),
            message = trf("Hermes signs out of “%s” and can't use it until you connect it again.", account.name),
            confirmLabel = tr("Disconnect"),
            onConfirm = {
                disconnecting = null
                model.disconnect(account)
            },
            onDismiss = { disconnecting = null },
            isDestructive = true,
        )
    }
}

@Composable
private fun AppHeader(app: HostedApp) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        HostedAppLogo(app.title, app.logo, 56.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listOfNotNull(categoryTitle(app.category), stateWord(app.state)).joinToString(" · "),
                color = ConduitColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            )
            if (app.description.isNotEmpty()) Footnote(app.description)
        }
    }
}

@Composable
private fun ConnectionSection(app: HostedApp, model: HostedAppsViewModel, state: HostedAppsState, connected: Boolean, canAct: Boolean) {
    val snapshot = state.snapshot ?: return
    val signingIn = state.signingIn == app.slug
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (app.state == HostedAppState.OffByOrganization) {
            SettingsNoticeBanner(trf("Your organization turned %s off for Hermes.", app.title))
        } else {
            if (app.connected) {
                ConduitSettingsCard {
                    SettingsToggleRow(
                        title = trf("Let Hermes use %s", app.title),
                        subtitle = tr("Off keeps the sign-in but hides the app's tools."),
                        checked = app.state != HostedAppState.Off,
                        onCheckedChange = { model.setEnabled(app.slug, it) },
                        enabled = canAct && !snapshot.rulesFailed && snapshot.policy?.revision != null,
                    )
                }
            }
            if (app.needsReconnect) app.statusReason?.let { Footnote(it) }
            if (!app.connected || app.needsReconnect || app.state == HostedAppState.Connecting) {
                ConduitAccentButton(
                    label = when {
                        signingIn -> tr("Waiting for the sign-in…")
                        app.needsReconnect -> tr("Sign In Again")
                        else -> trf("Connect %s", app.title)
                    },
                    onClick = { model.signIn(app.slug, repairing = app.accounts.firstOrNull()?.id.takeIf { app.needsReconnect }) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canAct && (app.connected || !snapshot.rulesFailed),
                )
            }
        }
        // Also for another account's sign-in, which has no button of its own above.
        if (signingIn) ConduitAccentButton(tr("Stop Waiting"), model::stopSignIn, Modifier.fillMaxWidth(), AccentButtonStyle.TONAL)
        if (snapshot.rulesFailed && !signingIn) {
            RetryNotice(
                if (app.connected || app.state == HostedAppState.OffByOrganization) {
                    tr("Hermes couldn't read the rules just now, so these switches can't change.")
                } else {
                    rulesUnread(app.title)
                },
                state.loading, model::reload,
            )
        }
        state.notes[app.slug]?.let { SettingsNoticeBanner(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (!connected) {
            Footnote(tr("Connect to Hermes to change this app."))
        } else {
            state.error?.let { RetryNotice(it, state.loading, model::reload) }
        }
    }
}

@Composable
private fun AccountRow(
    account: HostedAppAccount,
    several: Boolean,
    enabled: Boolean,
    onRename: () -> Unit,
    onSignIn: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }

    @Composable
    fun Choice(label: String, destructive: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
        text = { Text(label) },
        onClick = {
            menu = false
            onClick()
        },
        colors = conduitMenuItemColors(destructive),
    )
    ExtraRow(
        title = account.name,
        detail = listOfNotNull(
            account.label.takeIf { it != account.name },
            stateWord(HostedAppState.of(account.status)),
            if (account.active && several) tr("In use") else null,
        ).joinToString(" · "),
        trailing = {
            Box {
                ConduitCapsuleIconButton(Icons.Rounded.MoreHoriz, trf("Actions for %s", account.name), { menu = true }, enabled = enabled)
                ConduitDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    Choice(if (account.alias == null) tr("Name Account") else tr("Rename Account"), onClick = onRename)
                    Choice(tr("Sign In Again"), onClick = onSignIn)
                    Choice(tr("Disconnect"), destructive = true, onClick = onDisconnect)
                }
            }
        },
    )
}

private fun LazyListScope.toolRows(
    app: HostedApp,
    tools: Result<List<HostedAppTool>>?,
    state: HostedAppsState,
    canAct: Boolean,
    onRetry: () -> Unit,
    onChange: (Set<String>) -> Unit,
) {
    val list = tools?.getOrNull()
    if (list == null) {
        item(key = "tools-wait") {
            tools?.exceptionOrNull()?.let { RetryNotice(dashboardErrorMessage(it), loading = false, onRetry) } ?: Footnote(tr("Reading the tool list…"))
        }
        return
    }
    val shown = list.filter { !it.deprecated }
    if (shown.isEmpty()) {
        item(key = "tools-none") { Footnote(tr("This app brings no tools.")) }
        return
    }
    val policy = state.snapshot?.policy
    val locked = policy?.lockedTools(app.slug, list).orEmpty()
    val off = state.switchedOff ?: app.disabledTools.toSet()
    val canSwitch = canAct && state.snapshot?.rulesFailed != true && policy?.revision != null
    item(key = "tools-count") {
        Footnote(trf("%s tools on", shown.count { it.slug !in off && it.slug !in locked }) + " · " + tr("Hermes can't use a tool that's off."))
    }
    if (policy?.revision == null && state.snapshot?.rulesFailed != true) {
        item(key = "tools-managed") { Footnote(tr("Your organization manages these switches.")) }
    }
    items(shown, key = { "tool-" + it.slug }) { tool ->
        val facet = when (tool.facet) {
            "write" -> tr("Writes")
            "destructive" -> tr("Deletes")
            else -> null
        }
        ConduitSettingsCard {
            SettingsToggleRow(
                title = tool.name,
                subtitle = listOfNotNull(facet, tool.description.ifEmpty { null }).joinToString(" · "),
                subtitleMaxLines = 3,
                checked = tool.slug !in off && tool.slug !in locked,
                onCheckedChange = { on -> onChange(if (on) off - tool.slug else off + tool.slug) },
                enabled = canSwitch && tool.slug !in locked,
            )
        }
    }
}

private fun rulesUnread(title: String) =
    trf("Hermes couldn't read your organization's rules just now, so it can't tell yet whether %s is allowed.", title)

/** Names a new account before its sign-in, or renames one. [onSave] gives the reason when the name wasn't taken. */
@Composable
private fun AccountNameDialog(
    appTitle: String,
    account: HostedAppAccount?,
    accounts: List<HostedAppAccount>,
    onDismiss: () -> Unit,
    onSave: suspend (String) -> String?,
) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(account?.alias.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    val typed = name.trim().lowercase()
    val problem = if (typed.isEmpty()) null else HostedApps.accountNameProblem(typed, accounts, renaming = account?.id)
    val ready = typed.isNotEmpty() && problem == null && !saving
    fun save() {
        if (!ready) return
        saving = true
        scope.launch {
            refused = onSave(typed)
            saving = false
            if (refused == null) onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (account == null) tr("Add Account") else tr("Rename Account")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.Start) {
                Text(
                    if (account == null) {
                        trf("A short name tells this %s account apart from your others, like work or home. You sign in next.", appTitle)
                    } else {
                        tr("Hermes and you call this account by its name, like work or home.")
                    },
                )
                PromptField(
                    name,
                    {
                        name = it
                        refused = null
                    },
                    placeholder = tr("work"), enabled = !saving, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done,
                    label = tr("Name"), onAction = ::save,
                )
                (problem ?: refused)?.let { Text(it, color = ConduitColors.Destructive, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = ::save, enabled = ready) { Text(if (account == null) tr("Sign In") else tr("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(tr("Cancel")) } },
    )
}
