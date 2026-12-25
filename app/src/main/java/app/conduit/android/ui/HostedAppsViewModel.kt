package app.conduit.android.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.conduit.android.ConduitApp
import app.conduit.android.data.HostedAppAccount
import app.conduit.android.data.HostedAppOperation
import app.conduit.android.data.HostedAppsApi
import app.conduit.android.data.HostedAppsSnapshot
import app.conduit.android.data.reason
import app.conduit.android.data.tr
import app.conduit.android.net.RpcError
import app.conduit.android.net.SocketState
import app.conduit.android.net.dashboardErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.coroutines.coroutineContext

data class HostedAppsState(
    /** Null until Hermes answered once. */
    val snapshot: HostedAppsSnapshot? = null,
    val loading: Boolean = false,
    /** Why the last read failed. */
    val error: String? = null,
    /** The app whose sign-in runs; one at a time. */
    val signingIn: String? = null,
    /** The sign-in page to open now. */
    val page: String? = null,
    /** What the last sign-in or change said, per app. */
    val notes: Map<String, String> = emptyMap(),
    /** A switch or an account change is on its way to Hermes. */
    val changing: Boolean = false,
    /** The tools turned off as last switched here, until Hermes' rules come back with them. */
    val switchedOff: Set<String>? = null,
)

/**
 * What the Connectors tab's Apps section, Browse Apps and an app's page share (iOS `HostedAppsModel`): the apps as
 * Hermes last gave them, and an app's sign-in while it runs. The sign-in itself happens in the browser; Hermes is asked
 * every two seconds how far it got, and one that is left unfinished is given up, so no half-made account stays behind.
 */
class HostedAppsViewModel(
    private val api: HostedAppsApi,
    /** Outlives the page, so leaving it still gives the sign-in up. */
    private val signInScope: CoroutineScope,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val _state = MutableStateFlow(HostedAppsState())
    val state: StateFlow<HostedAppsState> = _state.asStateFlow()

    private var reads = 0
    private var signIn: Job? = null

    /** The app is on screen. */
    private var visible = true

    /** Back on screen after the sign-in page opened: the browser was closed. */
    private var returned = false

    fun reload() {
        viewModelScope.launch { refresh() }
    }

    /** Reads the apps again; false when that failed. */
    private suspend fun refresh(): Boolean {
        val read = ++reads
        _state.update { it.copy(loading = true) }
        val result = try {
            Result.success(api.snapshot(keptRules = _state.value.snapshot?.policy))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        // A newer read took over: its answer counts.
        if (read != reads) return _state.first { !it.loading }.error == null
        _state.update {
            it.copy(
                snapshot = result.getOrDefault(it.snapshot), loading = false,
                error = result.exceptionOrNull()?.let(::dashboardErrorMessage),
            )
        }
        return result.isSuccess
    }

    suspend fun tools(slug: String, refresh: Boolean) = api.tools(slug, refresh)

    // --- switches and accounts ---

    fun setEnabled(slug: String, enabled: Boolean) = change(slug) { revision ->
        api.setEnabled(slug, enabled, revision ?: return@change)
        refresh()
    }

    fun setDisabledTools(slug: String, disabled: Set<String>) {
        if (_state.value.changing) return
        _state.update { it.copy(switchedOff = disabled) }
        change(slug) { revision ->
            api.setDisabledTools(slug, disabled.sorted(), revision ?: return@change)
            val policy = api.policy()
            show { it.copy(policy = policy, rulesFailed = false) }
        }
    }

    fun disconnect(account: HostedAppAccount) = change(account.slug) {
        api.removeAccount(account.id)
        show { apps -> apps.copy(accounts = apps.accounts.filter { it.id != account.id }) }
        refresh()
    }

    /** Shows what Hermes just confirmed. A read still on its way may not have it yet, so that one starts again. */
    private fun show(change: (HostedAppsSnapshot) -> HostedAppsSnapshot) {
        _state.update { it.copy(snapshot = it.snapshot?.let(change)) }
        if (_state.value.loading) reload()
    }

    /** Names an account; the reason when Hermes didn't. */
    suspend fun rename(account: HostedAppAccount, name: String): String? = try {
        val renamed = api.renameAccount(account.id, name)
        show { apps -> apps.copy(accounts = apps.accounts.map { if (it.id == account.id) renamed else it }) }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        dashboardErrorMessage(e)
    }

    private fun change(slug: String, write: suspend (revision: String?) -> Unit) {
        if (_state.value.changing) return
        _state.update { it.copy(changing = true, notes = it.notes - slug) }
        viewModelScope.launch {
            try {
                write(_state.value.snapshot?.policy?.revision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val conflict = (e as? RpcError)?.reason == "POLICY_CONFLICT"
                note(
                    slug,
                    if (conflict) tr("The switches changed somewhere else. They show what's set now; try again.") else dashboardErrorMessage(e),
                )
                refresh()
            }
            _state.update { it.copy(changing = false, switchedOff = null) }
        }
    }

    private fun note(slug: String, text: String?) =
        _state.update { it.copy(notes = if (text == null) it.notes - slug else it.notes + (slug to text)) }

    // --- sign-in ---

    /** Connects [slug]: a new account (named [alias] beside others), or the account [repairing] again. */
    fun signIn(slug: String, alias: String? = null, repairing: String? = null) {
        if (_state.value.signingIn != null) return
        _state.update { it.copy(signingIn = slug, page = null, notes = it.notes - slug) }
        returned = false
        val key = "${api.scope}|$slug"
        val previous = signIns[key]
        val had = accounts(slug).mapTo(mutableSetOf()) { it.id }
        // Undispatched, so a try cancelled at once still waits for the one before it.
        val job = signInScope.launch(Dispatchers.Main.immediate, CoroutineStart.UNDISPATCHED) {
            // Hermes hands a matching start the sign-in still open, which would be the one being given up.
            withContext(NonCancellable) { previous?.join() }
            coroutineContext.ensureActive()
            var open: HostedAppOperation? = null
            try {
                val note = connect(slug, alias, repairing) { open = it }
                // Stopped meanwhile, the state may be a newer sign-in's.
                coroutineContext.ensureActive()
                _state.update { it.copy(signingIn = null, page = null) }
                note(slug, note)
            } finally {
                val left = open
                if (left != null) withContext(NonCancellable) { giveUp(left, had) }
                if (left != null || !isActive) reload()
            }
        }
        signIn = job
        signIns[key] = job
    }

    fun pageOpened(opened: Boolean) {
        _state.update { it.copy(page = null) }
        if (opened) return
        val slug = _state.value.signingIn ?: return
        stopSignIn()
        note(slug, tr("No browser is available to sign in with."))
    }

    fun setVisible(onScreen: Boolean) {
        returned = onScreen && (returned || !visible)
        visible = onScreen
    }

    /** Stop Waiting, or the app's page was left. */
    fun stopSignIn() {
        signIn?.cancel()
        signIn = null
        _state.update { it.copy(signingIn = null, page = null) }
    }

    override fun onCleared() = stopSignIn()

    /**
     * Runs one sign-in and says how it ended. [onOpen] gets the sign-in while Hermes waits on it, which has to be given
     * up when this ends, and null once there is nothing left to give up.
     */
    private suspend fun connect(slug: String, alias: String?, repairing: String?, onOpen: (HostedAppOperation?) -> Unit): String? {
        val before = activeAccounts(slug)
        var operation = try {
            // Left while Hermes starts it, the sign-in is still given up once it has an id.
            withContext(NonCancellable) { api.connect(slug, alias, repairing).also(onOpen) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return dashboardErrorMessage(e)
        }
        coroutineContext.ensureActive()
        if (!operation.connected) {
            val url = operation.connectUrl ?: return operation.detail ?: tr("Hermes couldn't open the sign-in page. Try again.")
            _state.update { it.copy(page = url) }
        }
        var toldHermes: Long? = null
        var downSince: Long? = null
        while (!operation.connected) {
            if (operation.over) return operation.detail ?: tr("The sign-in didn't finish. Try again.")
            if (toldHermes != null && now() - toldHermes >= CLOSED_GRACE_MS) return tr("The sign-in wasn't finished.")
            delay(POLL_MS)
            try {
                if (!returned) toldHermes = null
                if (returned && toldHermes == null) {
                    api.wake(operation.id)
                    toldHermes = now()
                }
                operation = api.status(operation)
                onOpen(operation)
                downSince = null
            } catch (e: RpcError) {
                if (e.code != HostedAppsApi.UNKNOWN_OPERATION) return dashboardErrorMessage(e)
                // It ended between two looks, and Hermes forgot it: the accounts say how.
                onOpen(null)
                if (!refresh()) return null
                val done = (activeAccounts(slug) - before).isNotEmpty() || operation.accountId in activeAccounts(slug)
                return if (done) connectedNote() else tr("The sign-in didn't finish. Try again.")
            } catch (e: IOException) {
                // The sign-in lives on Hermes, so a dropped connection waits. Android drops it while the browser is in front.
                toldHermes = null
                if (!visible) downSince = null
                val since = downSince ?: now()
                downSince = since
                if (now() - since >= OUTAGE_GRACE_MS) return tr("The connection to Hermes dropped, so the sign-in stopped. Try again.")
            }
        }
        onOpen(null)
        refresh()
        return connectedNote()
    }

    private fun connectedNote() = tr("Connected. Hermes can use it in new chats.")

    private fun accounts(slug: String) = _state.value.snapshot?.accounts.orEmpty().filter { it.slug == slug }

    private fun activeAccounts(slug: String): Set<String> = accounts(slug).filter { it.status == "active" }.mapTo(mutableSetOf()) { it.id }

    /**
     * Hermes stops waiting, and the account this sign-in started goes; those the app [had] before stay.
     * Hermes itself gives up after ten minutes.
     */
    private suspend fun giveUp(operation: HostedAppOperation, had: Set<String>) {
        withTimeoutOrNull(GIVE_UP_MS) {
            var started = operation.accountId
            untilAnswered { started = api.status(operation).accountId }
            untilAnswered { api.stop(operation.id) }
            started?.takeIf { it !in had }?.let { untilAnswered { api.removeUnfinished(it) } }
        }
    }

    /** Asks again while the connection is down. A refusal is an answer: the sign-in is over there already. */
    private suspend fun untilAnswered(ask: suspend () -> Unit) {
        while (true) {
            try {
                return ask()
            } catch (_: RpcError) {
                return
            } catch (_: IOException) {
                delay(POLL_MS)
            }
        }
    }

    companion object {
        /** The last sign-in per Hermes and app: a new one waits until it has been given up, also from another page. */
        private val signIns = mutableMapOf<String, Job>()

        private const val POLL_MS = 2_000L

        /** How long after the browser closed Hermes gets to see the account. */
        private const val CLOSED_GRACE_MS = 6_000L
        private const val OUTAGE_GRACE_MS = 120_000L
        private const val GIVE_UP_MS = 600_000L
    }
}

/** The hosted apps of [profile] (the one in use when null), read again on every connect; null without a dashboard. */
@Composable
internal fun rememberHostedApps(connection: ConduitConnection, profile: String? = null): HostedAppsViewModel? {
    val socket by connection.state.collectAsStateWithLifecycle()
    val active by connection.dashboardProfile.collectAsStateWithLifecycle()
    val api = remember(connection, profile, active, socket) { connection.hostedAppsApi(profile) } ?: return null
    val app = LocalContext.current.applicationContext as? ConduitApp
    val model: HostedAppsViewModel = viewModel(
        key = "hosted-apps|${api.scope}",
        factory = viewModelFactory { initializer { HostedAppsViewModel(api, app?.appScope ?: MainScope()) } },
    )
    LaunchedEffect(model, socket) { if (socket == SocketState.Open) model.reload() }
    return model
}
