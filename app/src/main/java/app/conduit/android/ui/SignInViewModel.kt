package app.conduit.android.ui

import app.conduit.android.data.tr
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.conduit.android.data.ChatCache
import app.conduit.android.data.ConnectionSetupTestFailure
import app.conduit.android.data.CredentialStore
import app.conduit.android.data.Credentials
import app.conduit.android.net.AuthError
import app.conduit.android.net.AuthMode
import app.conduit.android.net.BrowserSignInRejectedException
import app.conduit.android.net.CloudflareAccessCookies
import app.conduit.android.net.CloudflareAccessHolder
import app.conduit.android.net.CloudflareAccessToken
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.net.DashboardProviderCheck
import app.conduit.android.net.DashboardSignInDecision
import app.conduit.android.net.DashboardUrl
import app.conduit.android.net.LegacySessionCookies
import app.conduit.android.net.LoopbackCallbackServer
import app.conduit.android.net.NativeOAuthFlow
import app.conduit.android.net.SocketSignInRefusedException
import app.conduit.android.net.originOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One sign-in screen step. */
enum class SignInStep { Url, Password, Token, Browser }

/** What the sign-in screen's back affordance (top bar or system Back) does. */
enum class SignInBackAction {
    /** Later steps return to URL entry; the attempt stays on this screen. */
    BackToUrl,

    /** The URL step pops back to the already-connected session below (#149). */
    ReturnToExistingSession,

    /** The URL step is the app's root (fresh install, signed out): Back exits. */
    ExitApp,
}

/**
 * Back from the sign-in screen: any step past URL goes back to URL entry; on
 * the URL step itself, back returns to the existing session when one sits
 * below this screen in the back stack ([canReturnToExistingSession]) and
 * otherwise leaves the app to the system (this screen is the root).
 */
fun signInBackAction(step: SignInStep, canReturnToExistingSession: Boolean): SignInBackAction = when {
    step != SignInStep.Url -> SignInBackAction.BackToUrl
    canReturnToExistingSession -> SignInBackAction.ReturnToExistingSession
    else -> SignInBackAction.ExitApp
}

/** UI state for [SignInViewModel]. */
data class SignInUiState(
    val url: String = "",
    val insecureWarning: Boolean = false,
    val step: SignInStep = SignInStep.Url,
    val username: String = "",
    val password: String = "",
    val token: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val signedIn: Boolean = false,
    val signedInWithPassword: Boolean = false,
    val confirmHost: String? = null,
    /**
     * Host awaiting confirmation for a public-http connection (issue #104);
     * non-null shows the "Unencrypted connection" dialog. Not persisted: every
     * sign-in attempt over public http must be confirmed again.
     */
    val pendingInsecureHost: String? = null,
    /** True while a saved dashboard's address is remembered (iOS Saved Dashboard). */
    val hasRememberedDashboard: Boolean = false,
    /** Biometric unlock guards the saved sign-in at launch (iOS "Use Face ID"). */
    val useBiometrics: Boolean = false,
    /** Cloudflare Access service token Client ID for this dashboard (iOS `LoginFlowModel.typedCloudflare`). */
    val cfClientId: String = "",
    val cfClientSecret: String = "",
    /** The password step also offers browser sign-in (discovery advertised a native provider). */
    val browserOffer: Boolean = false,
    /** The native provider discovery pinned (exactly one), or null for Hermes' own choice. */
    val browserProvider: String? = null,
    /** The dashboard's interactive provider predates native sign-in advertising. */
    val browserLegacy: Boolean = false,
    /** Set while the browser is open: the authorize URL the UI launches (and only launches). */
    val browserAuthorizeUrl: String? = null,
    /** The Browser step is the Cloudflare-edge WebView sign-in (#124), not Hermes' native browser. */
    val browserEdge: Boolean = false,
    /** Set while the edge WebView sheet is open: the dashboard URL it loads. */
    val edgeBrowserUrl: String? = null,
    /** Set while the legacy embedded-browser sign-in sheet is open: the dashboard URL it loads. */
    val legacyBrowserUrl: String? = null,
    /**
     * The harvested `CF_Authorization` cookie header for [cfCookieOrigin]
     * (#124). A credential like the Access secret: held here for the attempt,
     * persisted only inside the saved [Credentials], never shown or logged.
     */
    val cfCookieHeader: String = "",
    /** The origin [cfCookieHeader] was harvested for; the cookie never applies elsewhere. */
    val cfCookieOrigin: String = "",
) {
    /** The error on screen is about the server's certificate: the HTTPS & certificates page can help. */
    val offersCertificateHelp: Boolean
        get() = ConnectionSetupTestFailure.entries.any { it.offersCertificateHelp && it.message == error }
}

/**
 * Sign-in: user types the dashboard URL → `GET /api/status` via
 * [DashboardAuthSource.status]. Three modes:
 *  - `auth_required == false` → connect with `mode = null` (loopback token);
 *  - `needsPassword()` → Username + Password → [AuthMode.Password];
 *  - otherwise → "Session token" → [AuthMode.Token].
 *
 * No Android Context; dependencies come through the constructor.
 */
class SignInViewModel(
    private val connection: ConduitConnection,
    private val authSource: DashboardAuthSource,
    private val credentialStore: CredentialStore? = null,
    /** The offline copy Remove Dashboard forgets with the address (task 2.8). */
    private val cache: ChatCache? = null,
    /** Whether this phone can guard a sign-in (a screen lock or biometric is set up); iOS `BiometricAuth.isAvailable`. */
    private val biometricsAvailable: Boolean = false,
    /**
     * Opens on an empty form for connecting a NEW dashboard while another
     * dashboard stays signed in below (#149): the saved dashboard is not
     * prefilled and — above all — not touched, so abandoning this attempt
     * (or force-stopping the app mid-attempt) leaves the existing session
     * exactly as it was. Only a completed sign-in replaces it.
     */
    private val startEmptyForNewDashboard: Boolean = false,
) : ViewModel() {

    // iOS starts the switch on when the phone has Face ID / Touch ID.
    private val _state = MutableStateFlow(SignInUiState(useBiometrics = biometricsAvailable))
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    /** The connect action withheld behind the public-http confirmation (issue #104). */
    private var pendingInsecureAction: (() -> Unit)? = null

    /** The in-flight browser sign-in's loopback listener and bookkeeping. */
    private var browserServer: LoopbackCallbackServer? = null
    private var browserJob: Job? = null
    private var browserCallbackReceived = false
    private var browserLaunched = false
    private var browserCancelled = false

    /** The in-flight edge WebView sign-in's timeout watch (#124). */
    private var edgeJob: Job? = null

    /** The in-flight legacy embedded-browser sign-in's timeout watch or post-harvest connect. */
    private var legacyJob: Job? = null

    /** True when the legacy sheet was opened from a PasswordOrBrowser lazy fallback. */
    private var legacyStartedFromPassword = false
    private var legacyFallbackProvider: String? = null

    /** True between an edge harvest and the discovery re-run it triggers. */
    private var edgeJustHarvested = false

    /**
     * The dashboard Sign Out kept (iOS `SavedDashboard`): its address, the
     * username that signed in here and the non-secret half of its Cloudflare
     * Access token fill the screen so none is retyped. A sign-in still saved
     * (sent back here, not signed out) fills its password, token and Access
     * secret too; Sign Out deleted those.
     */
    init {
        val remembered = credentialStore?.rememberedDashboard()
        if (!startEmptyForNewDashboard && remembered != null && remembered.baseUrl.isNotBlank()) {
            val saved = credentialStore.load()
            _state.update {
                it.copy(
                    url = remembered.baseUrl,
                    username = remembered.username,
                    password = (saved?.mode as? AuthMode.Password)?.pass.orEmpty(),
                    token = (saved?.mode as? AuthMode.Token)?.token.orEmpty(),
                    hasRememberedDashboard = true,
                    insecureWarning = insecureWarning(remembered.baseUrl),
                    cfClientId = remembered.cfClientId.ifBlank { saved?.cfClientId.orEmpty() },
                    cfClientSecret = saved?.cfClientSecret.orEmpty(),
                    // A still-saved Access cookie rides along for its own
                    // origin only; discovery refusing it clears it (#124).
                    cfCookieHeader = saved?.cfCookieHeader.orEmpty(),
                    cfCookieOrigin = saved?.let { originOf(it.baseUrl) }.orEmpty(),
                )
            }
        }
    }

    // --- field edits ---

    fun onUrlChange(url: String) {
        clearPendingInsecure()
        // An Access cookie harvested for another dashboard never applies to
        // the address now typed (#124): drop it the moment the origin moves.
        val keepCookie = _state.value.cfCookieHeader.isNotBlank() &&
            _state.value.cfCookieOrigin.isNotBlank() &&
            originOf(url) == _state.value.cfCookieOrigin
        _state.update {
            it.copy(
                url = url,
                insecureWarning = insecureWarning(url),
                error = null,
                cfCookieHeader = if (keepCookie) it.cfCookieHeader else "",
                cfCookieOrigin = if (keepCookie) it.cfCookieOrigin else "",
            )
        }
    }

    fun onUsernameChange(username: String) = _state.update { it.copy(username = username, error = null) }
    fun onPasswordChange(password: String) = _state.update { it.copy(password = password, error = null) }
    fun onTokenChange(token: String) = _state.update { it.copy(token = token, error = null) }
    fun onCfClientIdChange(id: String) = _state.update { it.copy(cfClientId = id, error = null) }
    fun onCfClientSecretChange(secret: String) = _state.update { it.copy(cfClientSecret = secret, error = null) }
    fun onUseBiometricsChange(on: Boolean) = _state.update { it.copy(useBiometrics = on && biometricsAvailable) }
    val canUseBiometrics: Boolean get() = biometricsAvailable

    // --- public-http confirmation (issue #104) ---

    /**
     * Withhold [action] behind the "Unencrypted connection" confirmation when
     * [rawUrl] is public http ([insecureWarning]); returns true when withheld.
     * Gating at the entry points means nothing is sent — not even the
     * `/api/status` probe, which carries any typed Cloudflare Access secret —
     * until the user confirms this one attempt. The confirmation is never
     * persisted, so every attempt over public http asks again.
     */
    private fun gateInsecureConnection(rawUrl: String, action: () -> Unit): Boolean {
        if (!insecureWarning(rawUrl)) return false
        pendingInsecureAction = action
        val host = normalizeOrNull(rawUrl)?.toHttpUrlOrNull()?.host ?: rawUrl.trim()
        _state.update { it.copy(pendingInsecureHost = host) }
        return true
    }

    /** Run the connect action withheld by [gateInsecureConnection]. */
    fun onConfirmInsecure() {
        val action = pendingInsecureAction
        pendingInsecureAction = null
        _state.update { it.copy(pendingInsecureHost = null) }
        action?.invoke()
    }

    /** Drop the withheld connect action; nothing was sent. */
    fun onCancelInsecure() {
        pendingInsecureAction = null
        _state.update { it.copy(pendingInsecureHost = null, busy = false) }
    }

    private fun clearPendingInsecure() {
        pendingInsecureAction = null
        if (_state.value.pendingInsecureHost != null) {
            _state.update { it.copy(pendingInsecureHost = null) }
        }
    }

    /**
     * Prefill the screen from a `conduit://connect` link. Never connects on its
     * own; the user must press Connect. Sets [SignInUiState.confirmHost] so the
     * screen shows "Sign in to <host>?".
     */
    fun applyConnectLink(link: ConnectLink) {
        clearPendingInsecure()
        val host = link.url.toHttpUrlOrNull()?.host
        _state.update {
            // What the form holds belongs to its own address: a link to another one must not take it there.
            val kept = it.takeIf { normalizeOrNull(it.url) == link.url }
            it.copy(
                url = link.url,
                username = link.username ?: kept?.username.orEmpty(),
                password = link.password ?: kept?.password.orEmpty(),
                token = link.token ?: kept?.token.orEmpty(),
                cfClientId = link.cfClientId ?: kept?.cfClientId.orEmpty(),
                cfClientSecret = link.cfClientSecret ?: kept?.cfClientSecret.orEmpty(),
                error = null,
                insecureWarning = insecureWarning(link.url),
                confirmHost = host ?: link.url,
            )
        }
    }

    /**
     * Connect after the user confirms a `conduit://connect` link. Chooses the
     * auth mode from the prefilled fields; never silent. Over public http the
     * connection itself waits for the unencrypted-connection confirmation
     * (issue #104), so a crafted link plus one tap sends nothing.
     */
    fun connectConfirmed() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doConnectConfirmed(s) }) return
        doConnectConfirmed(s)
    }

    private fun doConnectConfirmed(s: SignInUiState) {
        val baseUrl = normalizeOrNull(s.url) ?: run {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL.")) }; return
        }
        _state.update { it.copy(url = baseUrl, busy = true, error = null, legacyBrowserUrl = null) }
        viewModelScope.launch {
            try {
                applyCloudflareAccess(baseUrl, s.cfClientId, s.cfClientSecret)
                val probe = statusProbe(baseUrl)
                if (!probe.authRequired) {
                    connect(baseUrl, mode = null, s.cfClientId, s.cfClientSecret)
                } else if (!probe.redirected && s.token.isNotBlank()) {
                    connect(baseUrl, AuthMode.Token(s.token), s.cfClientId, s.cfClientSecret)
                } else {
                    val harvested = edgeJustHarvested
                    edgeJustHarvested = false
                    when (val decision = authSource.discovery(baseUrl)) {
                        DashboardSignInDecision.Password ->
                            connect(baseUrl, AuthMode.Password(user = s.username, pass = s.password), s.cfClientId, s.cfClientSecret)
                        is DashboardSignInDecision.PasswordOrBrowser -> {
                            if (s.username.isNotBlank() && s.password.isNotBlank()) {
                                connect(baseUrl, AuthMode.Password(user = s.username, pass = s.password), s.cfClientId, s.cfClientSecret)
                            } else {
                                _state.update {
                                    it.copy(
                                        step = SignInStep.Password, busy = false,
                                        browserOffer = true, browserProvider = decision.provider,
                                        browserLegacy = false, browserEdge = false, edgeBrowserUrl = null,
                                    )
                                }
                            }
                        }
                        is DashboardSignInDecision.Browser -> _state.update {
                            it.copy(
                                step = SignInStep.Browser, busy = false,
                                browserProvider = decision.provider, browserLegacy = false,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        DashboardSignInDecision.LegacyBrowser -> _state.update {
                            it.copy(
                                step = SignInStep.Browser, busy = false,
                                browserProvider = null, browserLegacy = true,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        DashboardSignInDecision.SessionTokenOnly -> _state.update {
                            it.copy(
                                step = SignInStep.Token, busy = false, browserOffer = false,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        DashboardSignInDecision.InteractiveRequired -> routeToEdgeBrowser(
                            baseUrl, s.cfClientId, s.cfClientSecret, harvested,
                        )
                        DashboardSignInDecision.NoSignInMethod -> throw AuthError.NoSignInMethod
                    }
                }
            } catch (e: AuthError) {
                restoreCloudflareAccess()
                _state.update { it.copy(busy = false, error = messageFor(e), signedIn = false) }
            } catch (t: Throwable) {
                restoreCloudflareAccess()
                _state.update { it.copy(busy = false, error = messageFor(AuthError.NotHermes), signedIn = false) }
            }
        }
    }

    /** Clear the connect-link confirmation (e.g. after consuming). */
    fun clearConnectConfirmation() = _state.update { it.copy(confirmHost = null) }

    /** `http://` + non-private host → warn. Private/Tailscale/localhost/https → no warning. */
    val insecureWarning: Boolean get() = _state.value.insecureWarning

    // --- flow ---

    /**
     * Check the typed URL with `GET /api/status` and pick the sign-in mode.
     * Loopback (`auth_required == false`) connects immediately. Over public
     * http nothing connects — probe included — until the user confirms the
     * unencrypted connection (issue #104).
     */
    fun checkUrl() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doCheckUrl(s) }) return
        doCheckUrl(s)
    }

    private fun doCheckUrl(s: SignInUiState) {
        val baseUrl = normalizeOrNull(s.url)
        if (baseUrl == null) {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL."), insecureWarning = insecureWarning(s.url)) }
            return
        }
        _state.update {
            it.copy(
                url = baseUrl, insecureWarning = insecureWarning(baseUrl), busy = true, error = null,
                legacyBrowserUrl = null,
            )
        }
        viewModelScope.launch {
            try {
                // The probe of a dashboard behind Cloudflare Access needs the
                // token too; a wrong one is corrected on the next attempt.
                applyCloudflareAccess(baseUrl, s.cfClientId, s.cfClientSecret)
                val probe = statusProbe(baseUrl)
                if (!probe.authRequired) {
                    // loopback token scraped fresh on connect; mode = null
                    connect(baseUrl, mode = null, s.cfClientId, s.cfClientSecret)
                } else {
                    val harvested = edgeJustHarvested
                    edgeJustHarvested = false
                    when (val decision = authSource.discovery(baseUrl)) {
                        DashboardSignInDecision.Password -> _state.update {
                            it.copy(
                                step = SignInStep.Password, busy = false, browserOffer = false,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        is DashboardSignInDecision.PasswordOrBrowser -> _state.update {
                            it.copy(
                                step = SignInStep.Password, busy = false,
                                browserOffer = true, browserProvider = decision.provider,
                                browserLegacy = false, browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        is DashboardSignInDecision.Browser -> _state.update {
                            it.copy(
                                step = SignInStep.Browser, busy = false,
                                browserProvider = decision.provider, browserLegacy = false,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        DashboardSignInDecision.LegacyBrowser -> _state.update {
                            it.copy(
                                step = SignInStep.Browser, busy = false,
                                browserProvider = null, browserLegacy = true,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        DashboardSignInDecision.SessionTokenOnly -> _state.update {
                            it.copy(
                                step = SignInStep.Token, busy = false, browserOffer = false,
                                browserEdge = false, edgeBrowserUrl = null,
                            )
                        }
                        DashboardSignInDecision.InteractiveRequired -> routeToEdgeBrowser(
                            baseUrl, s.cfClientId, s.cfClientSecret, harvested,
                        )
                        DashboardSignInDecision.NoSignInMethod -> throw AuthError.NoSignInMethod
                    }
                }
            } catch (e: AuthError) {
                restoreCloudflareAccess()
                _state.update { it.copy(busy = false, error = messageFor(e)) }
            } catch (t: Throwable) {
                restoreCloudflareAccess()
                _state.update { it.copy(busy = false, error = messageFor(AuthError.NotHermes)) }
            }
        }
    }

    /**
     * The `/api/status` probe's auth answer. A redirect answer is not an
     * error yet (#151): report auth-required so the caller falls through to
     * discovery, the one place that classifies it (cross-origin redirect to
     * an auth proxy -> interactive sign-in; reachable providers ->
     * password/token/browser). Same-origin redirects never reach here as
     * [AuthError.Server]: DashboardAuth's interceptor follows them, so a
     * same-host login answer keeps its old handling instead of being routed
     * to the edge sheet. Every other error propagates unchanged. Callers
     * apply any Cloudflare Access token first, so the fallback discovery
     * sends it too.
     */
    private suspend fun statusProbe(baseUrl: String): StatusProbe =
        try {
            val status = authSource.status(baseUrl)
            StatusProbe(
                authRequired = (status["auth_required"] as? JsonPrimitive)?.booleanOrNull == true,
                redirected = false,
            )
        } catch (e: AuthError.Server) {
            if (e.status.isRedirectStatus) {
                StatusProbe(authRequired = true, redirected = true)
            } else {
                throw e
            }
        }

    private data class StatusProbe(val authRequired: Boolean, val redirected: Boolean)

    /** The codes OkHttp's `Response.isRedirect` surfaces; the set discovery classifies. */
    private val Int.isRedirectStatus: Boolean
        get() = this == 301 || this == 302 || this == 303 || this == 307 || this == 308

    /** Password mode → [AuthMode.Password]. Over public http, withheld for confirmation first (issue #104). */
    fun signInWithPassword() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doSignInWithPassword(s) }) return
        doSignInWithPassword(s)
    }

    private fun doSignInWithPassword(s: SignInUiState) {
        val baseUrl = normalizeOrNull(s.url) ?: run {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL.")) }; return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            connect(baseUrl, AuthMode.Password(user = s.username, pass = s.password), s.cfClientId, s.cfClientSecret)
        }
    }

    /** Token mode → [AuthMode.Token]. Over public http, withheld for confirmation first (issue #104). */
    fun signInWithToken() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doSignInWithToken(s) }) return
        doSignInWithToken(s)
    }

    private fun doSignInWithToken(s: SignInUiState) {
        val baseUrl = normalizeOrNull(s.url) ?: run {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL.")) }; return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            connect(baseUrl, AuthMode.Token(s.token), s.cfClientId, s.cfClientSecret)
        }
    }

    /** Browser mode → Hermes' native sign-in in the system browser (#125). */
    fun signInWithBrowser() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doSignInWithBrowser(s) }) return
        doSignInWithBrowser(s)
    }

    private fun doSignInWithBrowser(s: SignInUiState) {
        if (s.busy || _state.value.busy) return
        val baseUrl = normalizeOrNull(s.url) ?: run {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL.")) }; return
        }
        abortBrowserSignIn(error = null)
        _state.update {
            it.copy(url = baseUrl, busy = true, error = null, browserEdge = false, edgeBrowserUrl = null)
        }
        browserJob = viewModelScope.launch {
            applyCloudflareAccess(baseUrl, s.cfClientId, s.cfClientSecret)
            try {
                if (s.browserOffer) {
                    if (!authSource.supportsNativeOAuth(baseUrl)) {
                        startLegacyBrowserSignIn(baseUrl, s)
                        return@launch
                    }
                }
                if (needsSessionToken(baseUrl)) {
                    _state.update { it.copy(step = SignInStep.Token, busy = false, browserOffer = false) }
                    return@launch
                }
                val pkce = NativeOAuthFlow.generatePkce()
                val state = NativeOAuthFlow.randomState()
                val server = LoopbackCallbackServer(expectedState = state)
                browserServer = server
                browserCallbackReceived = false
                browserLaunched = false
                browserCancelled = false
                val port = server.start()
                val authorizeUrl = NativeOAuthFlow.authorizeUrl(
                    baseUrl = baseUrl,
                    challenge = pkce.challenge,
                    redirectUri = NativeOAuthFlow.redirectUri(port),
                    state = state,
                    provider = s.browserProvider,
                )
                _state.update { it.copy(browserAuthorizeUrl = authorizeUrl) }
                val code = try {
                    withTimeoutOrNull(BROWSER_SIGN_IN_TIMEOUT_MS) { server.awaitCode() }
                } catch (e: CancellationException) {
                    if (browserCancelled) {
                        null
                    } else {
                        throw e
                    }
                }
                server.stop()
                if (code == null) {
                    browserServer = null
                    _state.update {
                        it.copy(
                            busy = false,
                            browserAuthorizeUrl = null,
                            error = if (browserCancelled) {
                                tr("Browser sign-in was cancelled.")
                            } else {
                                tr("Browser sign-in timed out. Try again.")
                            },
                        )
                    }
                    return@launch
                }
                // The loopback page told the person to come back; closing the
                // tab from here is expected and must not read as a cancel.
                browserCallbackReceived = true
                _state.update { it.copy(browserAuthorizeUrl = null) }
                val tokens = authSource.exchangeCode(baseUrl, code, pkce.verifier)
                browserServer = null
                connect(baseUrl, tokens, s.cfClientId, s.cfClientSecret)
            } catch (e: BrowserSignInRejectedException) {
                restoreCloudflareAccess()
                _state.update {
                    it.copy(
                        busy = false,
                        browserAuthorizeUrl = null,
                        error = tr("The identity provider did not complete sign-in."),
                    )
                }
            } catch (e: AuthError) {
                restoreCloudflareAccess()
                _state.update { it.copy(busy = false, browserAuthorizeUrl = null, error = messageFor(e)) }
            } catch (e: CancellationException) {
                if (browserCancelled) {
                    _state.update {
                        it.copy(
                            busy = false,
                            browserAuthorizeUrl = null,
                            error = tr("Browser sign-in was cancelled."),
                        )
                    }
                } else {
                    throw e
                }
            } catch (t: Throwable) {
                restoreCloudflareAccess()
                _state.update {
                    it.copy(
                        busy = false,
                        browserAuthorizeUrl = null,
                        error = tr("Browser sign-in failed. Try again."),
                    )
                }
            } finally {
                browserServer?.stop()
                browserServer = null
            }
        }
    }

    /**
     * A proxy that takes the `Authorization` header leaves no room for the
     * bearer a browser sign-in sends, so Hermes' session token is asked for
     * instead when Hermes takes one (iOS `NativeOAuthSignInSheet.step`). A
     * status that can't be read leaves the browser sign-in.
     */
    private suspend fun needsSessionToken(baseUrl: String): Boolean {
        if (!CustomHeaderStore.shared.sendsAuthorization(baseUrl)) return false
        val providers = try {
            authSource.status(baseUrl)["auth_providers"]
        } catch (e: AuthError) {
            null
        }
        return DashboardProviderCheck.advertisesSessionToken(DashboardProviderCheck.stringList(providers).orEmpty())
    }

    /** The UI opened the browser tab (Custom Tab or a plain browser intent). */
    fun onBrowserLaunched() {
        browserLaunched = true
    }

    /** Neither a Custom Tab nor a browser could open the authorize URL. */
    fun onBrowserLaunchFailed() {
        cancelBrowserSignIn()
        _state.update {
            it.copy(
                busy = false,
                browserAuthorizeUrl = null,
                error = tr("No browser is available to sign in with."),
            )
        }
    }

    /**
     * The app came back to the foreground while the browser was open and no
     * callback has arrived: the person closed the tab (or switched away),
     * which Android cannot distinguish — the pending sign-in is cancelled
     * and can be retried. Once the loopback callback landed, returning is
     * the expected path and never cancels the exchange.
     */
    fun onBrowserHostResumed() {
        if (browserLaunched && !browserCallbackReceived && browserServer != null) {
            cancelBrowserSignIn()
        }
    }

    /** Cancel the pending browser sign-in, if any. */
    fun cancelBrowserSignIn() {
        abortBrowserSignIn(error = tr("Browser sign-in was cancelled."))
    }

    private fun abortBrowserSignIn(error: String?) {
        browserCancelled = true
        browserServer?.stop()
        browserServer = null
        browserLaunched = false
        if (!browserCallbackReceived) {
            browserJob?.cancel()
        }
        browserJob = null
        edgeJob?.cancel()
        edgeJob = null
        legacyJob?.cancel()
        legacyJob = null
        _state.update {
            it.copy(
                busy = false,
                browserAuthorizeUrl = null,
                edgeBrowserUrl = null,
                legacyBrowserUrl = null,
                error = error ?: it.error,
            )
        }
    }

    /**
     * Discovery answered InteractiveRequired: the dashboard sits behind an
     * auth proxy (Cloudflare Access, #124). Route to the Browser step in its
     * edge mode. Any cookie discovery just refused is stale and dropped, so
     * the probe that follows a fresh harvest starts clean.
     */
    private fun routeToEdgeBrowser(
        baseUrl: String,
        cfClientId: String,
        cfClientSecret: String,
        justHarvested: Boolean,
    ) {
        // The cookie discovery just refused is stale (#124): clear the
        // persisted copy for this origin too, so the next launch starts
        // from the browser step rather than a dead session.
        val store = credentialStore
        val saved = store?.load()
        if (store != null && saved != null && saved.cfCookieHeader.isNotBlank() &&
            originOf(saved.baseUrl) == originOf(baseUrl)
        ) {
            store.save(saved.copy(cfCookieHeader = ""))
        }
        applyCloudflareAccess(baseUrl, cfClientId, cfClientSecret, cookieHeader = "")
        _state.update {
            it.copy(
                step = SignInStep.Browser, busy = false,
                browserOffer = false, browserProvider = null, browserLegacy = false,
                browserEdge = true, edgeBrowserUrl = null,
                cfCookieHeader = "", cfCookieOrigin = "",
                error = if (justHarvested) {
                    tr("Cloudflare sign-in did not complete. Try again.")
                } else {
                    null
                },
            )
        }
    }

    /** Edge mode → open the embedded WebView sign-in sheet (#124). Withheld over public http first (issue #104). */
    fun signInWithEdgeBrowser() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doSignInWithEdgeBrowser(s) }) return
        doSignInWithEdgeBrowser(s)
    }

    private fun doSignInWithEdgeBrowser(s: SignInUiState) {
        val baseUrl = normalizeOrNull(s.url) ?: run {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL.")) }; return
        }
        abortBrowserSignIn(error = null)
        _state.update {
            it.copy(
                url = baseUrl, step = SignInStep.Browser, busy = false, error = null,
                browserOffer = false, browserProvider = null, browserLegacy = false,
                browserEdge = true, edgeBrowserUrl = baseUrl,
            )
        }
        applyCloudflareAccess(baseUrl, s.cfClientId, s.cfClientSecret)
        edgeJob?.cancel()
        edgeJob = viewModelScope.launch {
            delay(BROWSER_SIGN_IN_TIMEOUT_MS)
            if (_state.value.edgeBrowserUrl != null) {
                _state.update {
                    it.copy(
                        edgeBrowserUrl = null, busy = false,
                        error = tr("Browser sign-in timed out. Try again."),
                    )
                }
            }
        }
    }

    /**
     * The edge WebView reported its sign-in finished (a navigation back on
     * the dashboard host, or the person's manual "I've finished" tap):
     * [rawCookieHeader] is the CookieManager value for the dashboard host.
     * Only its `CF_Authorization` pairs are kept; discovery then re-runs
     * past the edge with the cookie in force.
     */
    fun onEdgeBrowserFinished(rawCookieHeader: String?) {
        val baseUrl = _state.value.edgeBrowserUrl ?: return
        edgeJob?.cancel()
        edgeJob = null
        val harvested = CloudflareAccessCookies.sanitize(rawCookieHeader)
        if (harvested.isEmpty()) {
            _state.update {
                it.copy(
                    edgeBrowserUrl = null, busy = false,
                    error = tr("Cloudflare sign-in did not complete. Try again."),
                )
            }
            return
        }
        edgeJustHarvested = true
        _state.update {
            it.copy(
                edgeBrowserUrl = null, busy = true, error = null,
                cfCookieHeader = harvested, cfCookieOrigin = originOf(baseUrl).orEmpty(),
            )
        }
        applyCloudflareAccess(baseUrl, _state.value.cfClientId, _state.value.cfClientSecret)
        doCheckUrl(_state.value)
    }

    /** The edge WebView sheet was dismissed before sign-in finished. */
    fun cancelEdgeBrowserSignIn() {
        edgeJob?.cancel()
        edgeJob = null
        _state.update {
            it.copy(
                edgeBrowserUrl = null, busy = false,
                error = tr("Browser sign-in was cancelled."),
            )
        }
    }

    /**
     * No WebView can load the edge sign-in on this device: the one place the
     * old "cannot open yet" explanation is still the honest answer (#124).
     */
    fun onEdgeWebViewUnavailable() {
        edgeJob?.cancel()
        edgeJob = null
        _state.update {
            it.copy(
                edgeBrowserUrl = null, busy = false,
                error = tr("This dashboard asks for sign-in through its sign-in service, which Conduit cannot open yet."),
            )
        }
    }

    /** Legacy mode → open the embedded WebView sign-in sheet. Withheld over public http first (issue #104). */
    fun signInWithLegacyBrowser() {
        val s = _state.value
        if (gateInsecureConnection(s.url) { doSignInWithLegacyBrowser(s) }) return
        doSignInWithLegacyBrowser(s)
    }

    private fun doSignInWithLegacyBrowser(s: SignInUiState) {
        val baseUrl = normalizeOrNull(s.url) ?: run {
            _state.update { it.copy(error = tr("Enter a valid dashboard URL.")) }; return
        }
        abortBrowserSignIn(error = null)
        startLegacyBrowserSignIn(baseUrl, s)
    }

    private fun startLegacyBrowserSignIn(baseUrl: String, s: SignInUiState) {
        val fromPassword = s.step == SignInStep.Password
        legacyStartedFromPassword = fromPassword
        legacyFallbackProvider = if (fromPassword) s.browserProvider else null
        _state.update {
            it.copy(
                url = baseUrl, step = SignInStep.Browser, busy = false, error = null,
                browserOffer = false, browserProvider = null, browserLegacy = true,
                browserEdge = false, edgeBrowserUrl = null, legacyBrowserUrl = baseUrl,
            )
        }
        applyCloudflareAccess(baseUrl, s.cfClientId, s.cfClientSecret)
        legacyJob?.cancel()
        legacyJob = viewModelScope.launch {
            delay(BROWSER_SIGN_IN_TIMEOUT_MS)
            if (_state.value.legacyBrowserUrl != null) {
                legacyJob = null
                dismissLegacyBrowser(tr("Browser sign-in timed out. Try again."))
            }
        }
    }

    /** Leave the legacy sheet with [errorText]: clean up cookies and the held Access token. */
    private fun dismissLegacyBrowser(errorText: String) {
        legacyJob?.cancel()
        legacyJob = null
        LegacyWebViewCookies.clearAll()
        restoreCloudflareAccess()
        val returnToPassword = legacyStartedFromPassword
        val provider = legacyFallbackProvider
        legacyStartedFromPassword = false
        legacyFallbackProvider = null
        _state.update { s ->
            s.copy(
                legacyBrowserUrl = null, busy = false, error = errorText,
                step = if (returnToPassword) SignInStep.Password else s.step,
                browserOffer = if (returnToPassword) true else s.browserOffer,
                browserProvider = if (returnToPassword) provider else s.browserProvider,
                browserLegacy = if (returnToPassword) false else s.browserLegacy,
            )
        }
    }

    /**
     * The legacy WebView sheet harvested the dashboard session cookies (a
     * signed-in dashboard page loaded, or the person tapped "I've finished
     * signing in"): connect with them as a [AuthMode.CookieSession].
     */
    fun onLegacyBrowserFinished(rawCookieHeader: String?) {
        val baseUrl = _state.value.legacyBrowserUrl ?: return
        legacyJob?.cancel()
        legacyJob = null
        val sanitized = LegacySessionCookies.sanitize(rawCookieHeader)
        if (sanitized.isEmpty()) {
            dismissLegacyBrowser(tr("Unable to start the Hermes session."))
            return
        }
        val s = _state.value
        // The session cookie is now handed to the credential store; don't leave
        // a second copy behind in the process-wide WebView cookie jar.
        LegacyWebViewCookies.clearAll()
        _state.update {
            it.copy(
                legacyBrowserUrl = null, busy = true, error = null,
            )
        }
        legacyJob = viewModelScope.launch {
            connect(baseUrl, AuthMode.CookieSession(sanitized), s.cfClientId, s.cfClientSecret)
        }
    }

    /** The legacy WebView sheet was dismissed before sign-in finished. */
    fun cancelLegacyBrowserSignIn() {
        dismissLegacyBrowser(tr("Browser sign-in was cancelled."))
    }

    /** No WebView is available for the embedded legacy sign-in on this device. */
    fun onLegacyWebViewUnavailable() {
        dismissLegacyBrowser(tr("This device has no WebView available for embedded sign-in."))
    }

    /** Back to URL entry. */
    fun backToUrl() {
        clearPendingInsecure()
        abortBrowserSignIn(error = null)
        legacyStartedFromPassword = false
        legacyFallbackProvider = null
        _state.update {
            it.copy(
                step = SignInStep.Url, error = null, busy = false,
                browserEdge = false, edgeBrowserUrl = null, legacyBrowserUrl = null,
                browserLegacy = false,
            )
        }
    }

    /**
     * Applies an address from guided Connection Setup: returns to the address
     * step, clears a stale confirmation banner, and fills the field (no
     * automatic check — the operator taps Continue).
     */
    fun applySetupAddress(url: String, username: String = "", password: String = "") {
        backToUrl()
        // Replace the previous dashboard's credentials wholesale: a
        // browser/token hand-off must not leave a stale username/password/token.
        _state.update { it.copy(confirmHost = null, username = username, password = password, token = "") }
        onUrlChange(url)
    }

    /**
     * iOS Remove Dashboard: forget the remembered address and username too,
     * so the fields start empty (only after the caller confirms).
     */
    fun forgetDashboard() {
        // The saved chats and list belong to the dashboard being removed
        // (iOS `wipeOfflineChatCache`, AppState+Dashboards.swift:1092).
        val remembered = credentialStore?.rememberedDashboard()?.baseUrl
        setOf(remembered, _state.value.url)
            .filterNotNull()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { cache?.wipeDashboard(it) }
        credentialStore?.forgetDashboard()
        LegacyWebViewCookies.clearAll()
        pendingInsecureAction = null
        legacyStartedFromPassword = false
        legacyFallbackProvider = null
        abortBrowserSignIn(error = null)
        _state.update {
            it.copy(
                url = "",
                username = "",
                password = "",
                token = "",
                browserOffer = false,
                browserProvider = null,
                browserLegacy = false,
                browserEdge = false,
                edgeBrowserUrl = null,
                legacyBrowserUrl = null,
                cfCookieHeader = "",
                cfCookieOrigin = "",
                browserAuthorizeUrl = null,
                confirmHost = null,
                pendingInsecureHost = null,
                error = null,
                insecureWarning = false,
                hasRememberedDashboard = false,
                cfClientId = "",
                cfClientSecret = "",
            )
        }
    }

    private suspend fun connect(
        baseUrl: String,
        mode: AuthMode?,
        cfClientId: String,
        cfClientSecret: String,
    ) {
        // This attempt's own token, before its probe/login/ticket (a dashboard
        // behind Cloudflare Access refuses them without it).
        applyCloudflareAccess(baseUrl, cfClientId, cfClientSecret)
        try {
            // Loopback sign-ins keep no secret, so there is nothing to guard.
            val guarded = mode != null && biometricsAvailable && _state.value.useBiometrics
            connection.signIn(
                Credentials(
                    baseUrl = baseUrl,
                    mode = mode,
                    profile = "default",
                    requireBiometric = guarded,
                    cfClientId = cfClientId.trim(),
                    cfClientSecret = cfClientSecret,
                    // The edge cookie that carried this attempt past the
                    // proxy is persisted with the sign-in (#124).
                    cfCookieHeader = cfCookieHeaderFor(baseUrl),
                ),
            )
            _state.update {
                it.copy(
                    busy = false, error = null, signedIn = true,
                    signedInWithPassword = mode is AuthMode.Password && it.step == SignInStep.Password,
                    hasRememberedDashboard = true,
                )
            }
        } catch (e: AuthError) {
            restoreCloudflareAccess()
            _state.update { it.copy(busy = false, error = messageFor(e), signedIn = false, signedInWithPassword = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            restoreCloudflareAccess()
            val message = if (mode is AuthMode.Token && t is SocketSignInRefusedException) {
                refusedTokenMessage(behindProxy = CustomHeaderStore.shared.sendsAuthorization(baseUrl))
            } else {
                messageFor(AuthError.NotHermes)
            }
            _state.update { it.copy(busy = false, error = message, signedIn = false, signedInWithPassword = false) }
        }
    }

    /**
     * The Access credentials these fields name for [baseUrl], or none (the
     * client then sends none): the service token when typed, the harvested
     * edge cookie for its own origin (#124), or both. [cookieHeader]
     * overrides the held cookie when given ("" clears it at the edge).
     */
    private fun applyCloudflareAccess(
        baseUrl: String,
        clientId: String,
        clientSecret: String,
        cookieHeader: String? = null,
    ) {
        CloudflareAccessHolder.current = CloudflareAccessToken.ofAny(
            baseUrl, clientId, clientSecret, cookieHeader ?: cfCookieHeaderFor(baseUrl),
        )
    }

    /** The held edge cookie when it was harvested for [baseUrl]'s origin, else "". */
    private fun cfCookieHeaderFor(baseUrl: String): String {
        val s = _state.value
        return if (s.cfCookieHeader.isNotBlank() && s.cfCookieOrigin.isNotBlank() &&
            originOf(baseUrl) == s.cfCookieOrigin
        ) {
            s.cfCookieHeader
        } else {
            ""
        }
    }

    /** Stops an attempt under way, for a caller that leaves this form but not its screen. */
    fun abandon() {
        viewModelScope.coroutineContext.cancelChildren()
        restoreCloudflareAccess()
    }

    /** After a failed attempt the saved dashboard's own token is the one in force again (iOS restores it). */
    private fun restoreCloudflareAccess() {
        CloudflareAccessHolder.current = credentialStore?.load()?.let {
            CloudflareAccessToken.ofAny(
                it.baseUrl, it.cfClientId, it.cfClientSecret, it.cfCookieHeader,
            )
        }
    }

    // --- helpers ---

    private fun normalizeOrNull(raw: String): String? =
        try {
            DashboardUrl.normalize(raw.trim())
        } catch (e: IllegalArgumentException) {
            null
        }

    companion object {
        /** User-facing message for each [AuthError]. */
        fun messageFor(e: AuthError): String = when (e) {
            AuthError.BadCredentials -> "Wrong username or password."
            AuthError.RateLimited -> "Too many attempts. Try again shortly."
            AuthError.NotHermes -> "That address isn't a Hermes dashboard."
            AuthError.AccessDenied, is AuthError.Network -> ConnectionSetupTestFailure.of(e).message
            is AuthError.Server -> "The dashboard returned an error (HTTP ${e.status})."
            AuthError.SessionExpired -> tr("Your sign-in expired. Sign in again.")
            AuthError.NoSignInMethod -> tr("This dashboard offers no sign-in Conduit can use.")
            AuthError.UnexpectedResponse -> tr("The dashboard answered unexpectedly. Try again.")
        }

        /**
         * What a refused session token says. Behind a proxy that checks
         * `Authorization`, the proxy may be what refused it (iOS
         * `SessionTokenSignInForm.refusalProblem`).
         */
        fun refusedTokenMessage(behindProxy: Boolean): String =
            if (behindProxy) {
                tr("Hermes, or the proxy in front of it, refused this. Check the token, and the Authorization header in Extra headers.")
            } else {
                tr("Hermes didn’t accept this token. Check it and try again.")
            }

        /** How long the browser sign-in waits for Hermes' loopback redirect (iOS: five minutes). */
        const val BROWSER_SIGN_IN_TIMEOUT_MS = 5 * 60 * 1000L

        /**
         * Insecure-transport warning: `http://` AND host not private. No warning
         * for `https://`, loopback (127/8, localhost), RFC-1918 (10/8,
         * 172.16/12, 192.168/16), Tailscale CGNAT (100.64/10), `*.ts.net`.
         */
        fun insecureWarning(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return false
            val normalized = try {
                DashboardUrl.normalize(trimmed)
            } catch (e: IllegalArgumentException) {
                return false
            }
            val httpUrl = normalized.toHttpUrlOrNull() ?: return false
            if (httpUrl.scheme != "http") return false
            return !isPrivateHost(httpUrl.host)
        }

        fun isPrivateHost(host: String): Boolean {
            val h = host.lowercase().trim().removeSuffix(".")
            if (h.isEmpty()) return false
            if (h == "localhost") return true
            if (h == "::1" || h == "[::1]" || h == "0:0:0:0:0:0:0:1") return true
            // Tailscale MagicDNS
            if (h == "ts.net" || h.endsWith(".ts.net")) return true

            // IPv4 dotted quad?
            val parts = h.split(".")
            if (parts.size == 4 && parts.all { it.toIntOrNull() != null && it.toInt() in 0..255 }) {
                val a = parts[0].toInt()
                val b = parts[1].toInt()
                return a == 127 ||                // 127.0.0.0/8 loopback
                    a == 10 ||                    // 10.0.0.0/8
                    (a == 172 && b in 16..31) ||  // 172.16.0.0/12
                    (a == 192 && b == 168) ||     // 192.168.0.0/16
                    (a == 100 && b in 64..127)    // 100.64.0.0/10 Tailscale
            }
            return false
        }
    }
}
