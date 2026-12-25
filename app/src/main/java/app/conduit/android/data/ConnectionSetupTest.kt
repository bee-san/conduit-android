package app.conduit.android.data

import app.conduit.android.net.AuthError
import app.conduit.android.net.DashboardAuth
import app.conduit.android.net.DashboardSignInDecision
import okhttp3.OkHttpClient
import java.net.SocketException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

/** The three sequential stages of the setup connection test (iOS `ConnectionSetupTestStage`). */
enum class ConnectionSetupTestStage {
    SERVER,
    DASHBOARD,
    AUTHENTICATION;

    val objectiveLabel: String
        get() = when (this) {
            SERVER -> tr("Dashboard reachable")
            DASHBOARD -> tr("Hermes dashboard found")
            AUTHENTICATION -> tr("Authentication")
        }

    val runningLabel: String
        get() = when (this) {
            SERVER -> tr("Checking server…")
            DASHBOARD -> tr("Checking dashboard…")
            AUTHENTICATION -> tr("Authenticating…")
        }

    val successLabel: String
        get() = when (this) {
            SERVER -> tr("Dashboard reachable")
            DASHBOARD -> tr("Hermes dashboard found")
            AUTHENTICATION -> tr("Login successful")
        }
}

/** Classified wait-for-input / failure outcomes of one stage (iOS `ConnectionFailure`). */
enum class ConnectionSetupTestFailure {
    NETWORK,
    CERTIFICATE_UNTRUSTED,
    CERTIFICATE_DATE,
    CERTIFICATE_NAME,
    TLS,
    NOT_HERMES,
    BAD_CREDENTIALS,
    ACCESS_DENIED,
    RATE_LIMITED,
    SERVER,
    SESSION_EXPIRED,
    NO_SIGN_IN_METHOD,
    LEGACY_BROWSER_SIGN_IN,
    UNEXPECTED;

    val message: String
        get() = when (this) {
            NETWORK -> tr("Couldn't reach that address. Check the URL and your network.")
            CERTIFICATE_UNTRUSTED -> tr("Conduit reached the server, but Android does not trust its TLS certificate. If you use your own certificate authority, make sure its root certificate is installed on this phone.")
            CERTIFICATE_DATE -> tr("The dashboard certificate is expired or not yet valid. Check the certificate dates and this device’s date and time.")
            CERTIFICATE_NAME -> tr("Conduit reached the server, but its TLS certificate isn’t issued for this address. Connect with a name or IP address the certificate lists, or add this address to the certificate.")
            TLS -> tr("Conduit could not establish a secure connection to the dashboard. The server’s TLS certificate may be misconfigured.") +
                " " + tr("If the dashboard doesn’t use HTTPS, start its address with http://.")
            NOT_HERMES -> tr("That address isn't a Hermes dashboard.")
            BAD_CREDENTIALS -> tr("Wrong username or password.")
            ACCESS_DENIED -> tr("Conduit reached the server, but it refused this device. If a proxy, firewall or access list only lets in some networks, connect from one it allows, such as your VPN, Tailscale or home Wi-Fi.")
            RATE_LIMITED -> tr("Too many attempts. Try again shortly.")
            SERVER -> tr("The dashboard returned an error.")
            SESSION_EXPIRED -> tr("Your sign-in expired. Sign in again.")
            NO_SIGN_IN_METHOD -> tr("This dashboard offers no sign-in Conduit can use.")
            LEGACY_BROWSER_SIGN_IN -> tr("This dashboard uses an older browser sign-in that Conduit for Android doesn't support yet.")
            UNEXPECTED -> tr("The dashboard answered unexpectedly. Try again.")
        }

    /** Rate limiting is a login throttle: never invite an immediate retry (iOS recovery plan). */
    val offersRetry: Boolean get() = this != RATE_LIMITED

    /** The HTTPS & certificates page can say more (iOS `helpDestination == .tls`). */
    val offersCertificateHelp: Boolean
        get() = this == CERTIFICATE_UNTRUSTED || this == CERTIFICATE_DATE || this == CERTIFICATE_NAME || this == TLS

    companion object {
        fun of(error: AuthError): ConnectionSetupTestFailure = when (error) {
            AuthError.BadCredentials -> BAD_CREDENTIALS
            AuthError.AccessDenied -> ACCESS_DENIED
            AuthError.RateLimited -> RATE_LIMITED
            AuthError.NotHermes -> NOT_HERMES
            is AuthError.Network -> ofTransport(error.cause)
            is AuthError.Server -> SERVER
            AuthError.SessionExpired -> SESSION_EXPIRED
            AuthError.NoSignInMethod -> NO_SIGN_IN_METHOD
            AuthError.UnexpectedResponse -> UNEXPECTED
        }

        /** Read from the types along the cause chain, never the text. A connection that broke is [NETWORK]. */
        private fun ofTransport(error: Throwable): ConnectionSetupTestFailure {
            val causes = generateSequence(error) { it.cause }.take(10).toList()
            return when {
                causes.any { it is SSLPeerUnverifiedException } -> CERTIFICATE_NAME
                causes.none { it is SSLException } || causes.any { it is SocketException } -> NETWORK
                causes.any { it is CertificateExpiredException || it is CertificateNotYetValidException } -> CERTIFICATE_DATE
                causes.any { it is CertificateException } -> CERTIFICATE_UNTRUSTED
                else -> TLS
            }
        }
    }
}

/** Per-stage result of the staged test (iOS `ConnectionSetupStageState`). */
sealed interface ConnectionSetupStageState {
    data object Pending : ConnectionSetupStageState
    data object Running : ConnectionSetupStageState
    data object Succeeded : ConnectionSetupStageState

    /** Dashboard answers, authentication must continue interactively (browser sign-in). */
    data class RequiresInteractiveSignIn(val provider: String?, val legacy: Boolean) : ConnectionSetupStageState

    /** Password dashboard without usable credentials: no login was sent. */
    data object RequiresCredentials : ConnectionSetupStageState

    /** Password and browser sign-in both offered, no credentials to test. */
    data class RequiresSignInChoice(val provider: String?) : ConnectionSetupStageState

    /** Only Hermes' deployment session token is offered: sign in on the login screen. */
    data object RequiresSessionToken : ConnectionSetupStageState

    data class Failed(val failure: ConnectionSetupTestFailure) : ConnectionSetupStageState
}

/** One probe progress report (iOS `ConnectionSetupTestEvent`). */
sealed interface ConnectionSetupTestEvent {
    data class Started(val stage: ConnectionSetupTestStage) : ConnectionSetupTestEvent
    data class Succeeded(val stage: ConnectionSetupTestStage) : ConnectionSetupTestEvent
    data class RequiresInteractiveSignIn(
        val stage: ConnectionSetupTestStage,
        val provider: String?,
        val legacy: Boolean,
    ) : ConnectionSetupTestEvent
    data class RequiresCredentials(val stage: ConnectionSetupTestStage) : ConnectionSetupTestEvent
    data class RequiresSignInChoice(val stage: ConnectionSetupTestStage, val provider: String?) : ConnectionSetupTestEvent
    data class RequiresSessionToken(val stage: ConnectionSetupTestStage) : ConnectionSetupTestEvent
    data class Failed(val stage: ConnectionSetupTestStage, val failure: ConnectionSetupTestFailure) : ConnectionSetupTestEvent
}

/**
 * The staged test's state: one source of truth for all three stages, after iOS
 * `ConnectionSetupTestState`. The reducer is monotonic within a run — a
 * terminal stage never reverts — so out-of-order or duplicate events degrade
 * gracefully.
 */
data class ConnectionSetupTestState(
    val server: ConnectionSetupStageState = ConnectionSetupStageState.Pending,
    val dashboard: ConnectionSetupStageState = ConnectionSetupStageState.Pending,
    val authentication: ConnectionSetupStageState = ConnectionSetupStageState.Pending,
) {
    operator fun get(stage: ConnectionSetupTestStage): ConnectionSetupStageState = when (stage) {
        ConnectionSetupTestStage.SERVER -> server
        ConnectionSetupTestStage.DASHBOARD -> dashboard
        ConnectionSetupTestStage.AUTHENTICATION -> authentication
    }

    fun apply(event: ConnectionSetupTestEvent): ConnectionSetupTestState = when (event) {
        is ConnectionSetupTestEvent.Started -> {
            if (get(event.stage) != ConnectionSetupStageState.Pending) this
            else set(event.stage, ConnectionSetupStageState.Running)
        }
        is ConnectionSetupTestEvent.Succeeded -> {
            if (get(event.stage) != ConnectionSetupStageState.Running) this
            else set(event.stage, ConnectionSetupStageState.Succeeded)
        }
        is ConnectionSetupTestEvent.RequiresInteractiveSignIn ->
            terminal(event.stage, ConnectionSetupStageState.RequiresInteractiveSignIn(event.provider, event.legacy))
        is ConnectionSetupTestEvent.RequiresCredentials ->
            terminal(event.stage, ConnectionSetupStageState.RequiresCredentials)
        is ConnectionSetupTestEvent.RequiresSignInChoice ->
            terminal(event.stage, ConnectionSetupStageState.RequiresSignInChoice(event.provider))
        is ConnectionSetupTestEvent.RequiresSessionToken ->
            terminal(event.stage, ConnectionSetupStageState.RequiresSessionToken)
        is ConnectionSetupTestEvent.Failed ->
            terminal(event.stage, ConnectionSetupStageState.Failed(event.failure))
    }

    private fun terminal(stage: ConnectionSetupTestStage, state: ConnectionSetupStageState): ConnectionSetupTestState =
        when (get(stage)) {
            ConnectionSetupStageState.Pending, ConnectionSetupStageState.Running -> set(stage, state)
            else -> this
        }

    private fun set(stage: ConnectionSetupTestStage, state: ConnectionSetupStageState): ConnectionSetupTestState =
        when (stage) {
            ConnectionSetupTestStage.SERVER -> copy(server = state)
            ConnectionSetupTestStage.DASHBOARD -> copy(dashboard = state)
            ConnectionSetupTestStage.AUTHENTICATION -> copy(authentication = state)
        }

    val allSucceeded: Boolean
        get() = ConnectionSetupTestStage.entries.all { get(it) == ConnectionSetupStageState.Succeeded }

    val isRunning: Boolean
        get() = ConnectionSetupTestStage.entries.any { get(it) == ConnectionSetupStageState.Running }

    private val authenticationState: ConnectionSetupStageState get() = authentication
    private val firstTwoSucceeded: Boolean
        get() = server == ConnectionSetupStageState.Succeeded && dashboard == ConnectionSetupStageState.Succeeded

    val interactiveSignIn: ConnectionSetupStageState.RequiresInteractiveSignIn?
        get() = if (firstTwoSucceeded) authenticationState as? ConnectionSetupStageState.RequiresInteractiveSignIn else null

    val requiresCredentials: Boolean
        get() = firstTwoSucceeded && authenticationState == ConnectionSetupStageState.RequiresCredentials

    val signInChoice: ConnectionSetupStageState.RequiresSignInChoice?
        get() = if (firstTwoSucceeded) authenticationState as? ConnectionSetupStageState.RequiresSignInChoice else null

    val requiresSessionToken: Boolean
        get() = firstTwoSucceeded && authenticationState == ConnectionSetupStageState.RequiresSessionToken

    /** Server and dashboard proven, authentication ended without a password proof. */
    val requiresInteractiveOrToken: Boolean
        get() = interactiveSignIn != null || signInChoice != null || requiresSessionToken

    val failedStage: ConnectionSetupTestStage?
        get() = ConnectionSetupTestStage.entries.firstOrNull { stage ->
            get(stage) is ConnectionSetupStageState.Failed
        }

    val failedFailure: ConnectionSetupTestFailure?
        get() = failedStage?.let { (get(it) as? ConnectionSetupStageState.Failed)?.failure }

    /** The visible row label for a stage in its current state (iOS `rowLabel`). */
    fun rowLabel(stage: ConnectionSetupTestStage): String = when (val state = get(stage)) {
        ConnectionSetupStageState.Running -> stage.runningLabel
        ConnectionSetupStageState.Succeeded -> stage.successLabel
        is ConnectionSetupStageState.RequiresInteractiveSignIn -> tr("Browser sign-in required")
        ConnectionSetupStageState.RequiresCredentials -> tr("Credentials required")
        is ConnectionSetupStageState.RequiresSignInChoice -> tr("Choose how to sign in")
        ConnectionSetupStageState.RequiresSessionToken -> tr("Session token required")
        ConnectionSetupStageState.Pending, is ConnectionSetupStageState.Failed -> stage.objectiveLabel
    }

    fun accessibilityLabel(stage: ConnectionSetupTestStage): String {
        val state = when (val s = get(stage)) {
            ConnectionSetupStageState.Pending -> tr("waiting")
            ConnectionSetupStageState.Running -> tr("checking")
            ConnectionSetupStageState.Succeeded -> tr("passed")
            is ConnectionSetupStageState.RequiresInteractiveSignIn -> tr("browser sign-in required")
            ConnectionSetupStageState.RequiresCredentials -> tr("credentials required")
            is ConnectionSetupStageState.RequiresSignInChoice -> tr("choice of sign-in method")
            ConnectionSetupStageState.RequiresSessionToken -> tr("session token required")
            is ConnectionSetupStageState.Failed -> tr("failed")
        }
        return "${stage.objectiveLabel}, $state"
    }

    /** The terminal explanation shown on the test/Review screens, if any. */
    val terminalMessage: String?
        get() = when {
            failedFailure != null -> failedFailure?.message
            requiresCredentials -> tr("This dashboard uses username and password sign-in. Enter your credentials to finish testing the connection.")
            interactiveSignIn != null ->
                tr("This dashboard uses browser-based sign-in. Conduit will open the sign-in page after you return to the login screen.")
            signInChoice != null ->
                tr("This dashboard offers more than one way to sign in. Choose one on the login screen, or enter your username and password to test them now.")
            requiresSessionToken ->
                tr("This dashboard signs in with a session token. Continue on the sign-in screen to enter it.")
            allSucceeded -> tr("This connection is ready to use.")
            else -> null
        }
}

/**
 * Runs the staged test, reporting progress through [onEvent]. The production
 * probe never writes cookies, credentials or settings: password login and the
 * ticket mint use the returned cookie list only.
 */
interface ConnectionSetupProbe {
    suspend fun run(result: ConnectionSetupResult, onEvent: (ConnectionSetupTestEvent) -> Unit)
}

/**
 * The production probe, after iOS `ConnectionSetupProbe`: discovery proves
 * transport (server) and dashboard identity/sign-in mode (dashboard), then a
 * password-capable dashboard with credentials gets one login plus one ws-ticket
 * mint (authentication). Browser-only, password+browser-without-credentials,
 * and session-token dashboards stop at their supported terminal outcomes
 * without sending any login.
 */
class DashboardConnectionSetupProbe(private val http: OkHttpClient) : ConnectionSetupProbe {

    override suspend fun run(result: ConnectionSetupResult, onEvent: (ConnectionSetupTestEvent) -> Unit) {
        val auth = DashboardAuth(result.serverURL, http)

        // Stages 1 and 2 share the same provider discovery the login flow
        // performs first. Transport errors fail the server stage; a server
        // that answered with anything else fails the dashboard stage.
        onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.SERVER))
        val decision: DashboardSignInDecision
        try {
            decision = auth.discovery()
        } catch (e: AuthError) {
            if (e is AuthError.Network) {
                onEvent(ConnectionSetupTestEvent.Failed(ConnectionSetupTestStage.SERVER, ConnectionSetupTestFailure.of(e)))
            } else {
                onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.SERVER))
                onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.DASHBOARD))
                onEvent(ConnectionSetupTestEvent.Failed(ConnectionSetupTestStage.DASHBOARD, ConnectionSetupTestFailure.of(e)))
            }
            return
        }
        onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.SERVER))
        onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.DASHBOARD))

        when (decision) {
            is DashboardSignInDecision.Browser -> {
                onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.DASHBOARD))
                onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.AUTHENTICATION))
                onEvent(
                    ConnectionSetupTestEvent.RequiresInteractiveSignIn(
                        ConnectionSetupTestStage.AUTHENTICATION, decision.provider, legacy = false,
                    ),
                )
                return
            }
            DashboardSignInDecision.InteractiveRequired -> {
                onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.DASHBOARD))
                onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.AUTHENTICATION))
                onEvent(
                    ConnectionSetupTestEvent.RequiresInteractiveSignIn(
                        ConnectionSetupTestStage.AUTHENTICATION, null, legacy = true,
                    ),
                )
                return
            }
            DashboardSignInDecision.LegacyBrowser -> {
                // Android Sign-In rejects LegacyBrowser (no embedded-browser port merged): say so
                // honestly instead of promising a browser sheet that cannot open. Fail the
                // DASHBOARD stage that is running, so isRunning clears and Edit goes to details.
                onEvent(ConnectionSetupTestEvent.Failed(ConnectionSetupTestStage.DASHBOARD, ConnectionSetupTestFailure.LEGACY_BROWSER_SIGN_IN))
                return
            }
            DashboardSignInDecision.SessionTokenOnly -> {
                onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.DASHBOARD))
                onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.AUTHENTICATION))
                onEvent(ConnectionSetupTestEvent.RequiresSessionToken(ConnectionSetupTestStage.AUTHENTICATION))
                return
            }
            is DashboardSignInDecision.PasswordOrBrowser -> {
                if (!result.hasUsableCredentials) {
                    onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.DASHBOARD))
                    onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.AUTHENTICATION))
                    onEvent(
                        ConnectionSetupTestEvent.RequiresSignInChoice(
                            ConnectionSetupTestStage.AUTHENTICATION, decision.provider,
                        ),
                    )
                    return
                }
            }
            DashboardSignInDecision.Password -> Unit
            DashboardSignInDecision.NoSignInMethod -> {
                onEvent(
                    ConnectionSetupTestEvent.Failed(
                        ConnectionSetupTestStage.DASHBOARD, ConnectionSetupTestFailure.NO_SIGN_IN_METHOD,
                    ),
                )
                return
            }
        }
        onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.DASHBOARD))

        // Stage 3: password login + ws-ticket mint, with an empty credential
        // never sent. Cookies and ticket stay local to this call.
        onEvent(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.AUTHENTICATION))
        if (!result.hasUsableCredentials) {
            onEvent(ConnectionSetupTestEvent.RequiresCredentials(ConnectionSetupTestStage.AUTHENTICATION))
            return
        }
        try {
            // Log in with the password provider discovery already found: no
            // second providers request, no swallowed AuthError/Cancellation.
            val provider = auth.discoveredPasswordProvider ?: "basic"
            val cookies = auth.login(result.username, result.password, provider)
            auth.mintTicket(cookies)
            onEvent(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.AUTHENTICATION))
        } catch (e: AuthError) {
            onEvent(
                ConnectionSetupTestEvent.Failed(
                    ConnectionSetupTestStage.AUTHENTICATION, ConnectionSetupTestFailure.of(e),
                ),
            )
        }
    }
}
