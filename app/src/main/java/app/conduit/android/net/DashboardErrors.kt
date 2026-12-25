package app.conduit.android.net

import app.conduit.android.data.ConnectionSetupTestFailure
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

/**
 * The words for a dashboard that answered 502 (or whose sign-in did):
 * Hermes' own process is down behind its proxy, which a person can act on
 * by starting it, unlike a bare "Bad Gateway".
 */
const val DASHBOARD_UNREACHABLE_502_MESSAGE =
    "The Hermes dashboard isn't reachable (HTTP 502). Check that it is running."

/** The HTTP status a dashboard failure carries, or null when it has none. */
fun dashboardStatusCode(error: Throwable): Int? = when (error) {
    is DashboardHttpException -> error.status
    is AuthError.Server -> error.status
    AuthError.BadCredentials, AuthError.AccessDenied -> 401
    AuthError.RateLimited -> 429
    is AuthError.Network -> 0
    else -> null
}

/**
 * [this] as the [DashboardHttpException] the REST routes throw, so a sign-in
 * failure reads through the same user words (and the same `IOException`
 * catches) as a refused route.
 */
fun AuthError.toDashboardHttpException(): DashboardHttpException = when (this) {
    AuthError.BadCredentials, AuthError.AccessDenied -> DashboardHttpException(401, "")
    AuthError.RateLimited -> DashboardHttpException(429, "")
    AuthError.NotHermes -> DashboardHttpException(404, tr("That address isn't a Hermes dashboard."))
    is AuthError.Network -> DashboardHttpException(0, cause.message.orEmpty())
    is AuthError.Server -> DashboardHttpException(status, "")
    AuthError.SessionExpired -> DashboardHttpException(401, "")
    AuthError.NoSignInMethod -> DashboardHttpException(404, "")
    AuthError.UnexpectedResponse -> DashboardHttpException(502, "")
}

/**
 * What a failed dashboard call says on screen: Hermes' own words where it
 * gave usable ones, the friendly 502 line above, and plain words for the
 * failures that carry none, a timed-out RPC included. Any other
 * [CancellationException] has no message here; callers rethrow it (see
 * [runCatchingDashboard]).
 */
fun dashboardErrorMessage(error: Throwable): String = when (error) {
    is RpcError -> rpcErrorMessage(error)
    is DashboardHttpException ->
        if (error.status == 502) tr(DASHBOARD_UNREACHABLE_502_MESSAGE) else error.userMessage
    is AuthError -> when (error) {
        is AuthError.Server ->
            if (error.status == 502) tr(DASHBOARD_UNREACHABLE_502_MESSAGE)
            else DashboardHttpException(error.status, "").userMessage
        AuthError.BadCredentials -> DashboardHttpException(401, "").userMessage
        AuthError.AccessDenied -> ConnectionSetupTestFailure.of(error).message
        AuthError.RateLimited -> DashboardHttpException(429, "").userMessage
        is AuthError.Network -> DashboardHttpException.NETWORK_MESSAGE
        AuthError.NotHermes -> tr("That address isn't a Hermes dashboard.")
        AuthError.SessionExpired -> DashboardHttpException(401, "").userMessage
        AuthError.NoSignInMethod -> tr("This dashboard offers no sign-in Conduit can use.")
        AuthError.UnexpectedResponse -> tr("The dashboard answered unexpectedly. Try again.")
    }
    is TimeoutCancellationException -> tr("Hermes didn't answer.")
    is IOException -> error.message?.takeIf { it.isNotBlank() } ?: DashboardHttpException.NETWORK_MESSAGE
    else -> error.message?.takeIf { it.isNotBlank() } ?: tr("Hermes didn't answer.")
}

/**
 * An RPC refusal as people read it (iOS `RpcError.errorDescription`,
 * HermesClient.swift): Hermes' own sentences ("session not found") stand
 * as they are; a bare token ("not_found", "invalid_params") tells nobody
 * what failed, so the words name the refused request and the keys Hermes
 * named in `data.fields` — "Hermes refused prompt.submit (not_found)".
 */
private fun rpcErrorMessage(error: RpcError): String {
    val message = error.message
    val method = error.method
    if (method == null || message.contains(" ")) {
        return message.takeIf { it.isNotBlank() } ?: tr("Hermes didn't answer.")
    }
    val fields = ((error.data as? JsonObject)?.get("fields") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
    val named = (listOf(message) + fields).joinToString(", ")
    return trf("Hermes refused %s (%s)", method, named)
}

/**
 * [block]'s answer, or its failure as a [Result] for the caller to show with
 * [dashboardErrorMessage]. A [CancellationException] is rethrown instead:
 * swallowing it would break structured concurrency (a screen going away
 * would keep running its load and write state into a dead composition).
 */
suspend fun <T> runCatchingDashboard(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
