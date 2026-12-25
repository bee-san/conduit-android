package app.conduit.android.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** A dashboard that's down (502 at sign-in or on a route) reads as such, never a crash. */
class DashboardErrorsTest {

    private val unreachable502 =
        "The Hermes dashboard isn't reachable (HTTP 502). Check that it is running."

    @Test
    fun a502FromSignInReadsAsTheDashboardBeingUnreachable() {
        assertEquals(unreachable502, dashboardErrorMessage(AuthError.Server(502)))
        assertEquals(502, dashboardStatusCode(AuthError.Server(502)))
    }

    @Test
    fun a502FromARouteReadsAsTheDashboardBeingUnreachable() {
        assertEquals(unreachable502, dashboardErrorMessage(DashboardHttpException(502, "Bad Gateway")))
        assertEquals(unreachable502, DashboardHttpException(502, "").userMessage)
    }

    @Test
    fun aSignInFailureConvertsToTheRouteFailureItWas() {
        assertEquals(502, AuthError.Server(502).toDashboardHttpException().status)
        assertEquals(401, AuthError.BadCredentials.toDashboardHttpException().status)
        assertEquals(429, AuthError.RateLimited.toDashboardHttpException().status)
        assertEquals(0, AuthError.Network(IOException("down")).toDashboardHttpException().status)
    }

    @Test
    fun otherStatusesKeepTheRouteWords() {
        assertEquals(
            "Hermes ran into a problem on the server. Check the Hermes logs, then try again.",
            dashboardErrorMessage(AuthError.Server(500)),
        )
        assertEquals(
            "Hermes turned this down because the dashboard sign-in expired or doesn't allow it. " +
                "Sign in again, then try once more.",
            dashboardErrorMessage(AuthError.BadCredentials),
        )
        assertTrue(dashboardErrorMessage(AuthError.AccessDenied).startsWith("Conduit reached the server, but it refused this device."))
        assertEquals(401, dashboardStatusCode(AuthError.BadCredentials))
        assertEquals(429, dashboardStatusCode(AuthError.RateLimited))
        assertNull(dashboardStatusCode(AuthError.NotHermes))
        assertEquals(
            "That address isn't a Hermes dashboard.",
            dashboardErrorMessage(AuthError.NotHermes),
        )
    }

    @Test
    fun transportAndOtherFailuresKeepTheirWordsOrSayHermesDidNotAnswer() {
        assertEquals("boom", dashboardErrorMessage(IOException("boom")))
        assertEquals(DashboardHttpException.NETWORK_MESSAGE, dashboardErrorMessage(IOException()))
        assertEquals("nope", dashboardErrorMessage(IllegalStateException("nope")))
        assertEquals("Hermes didn't answer.", dashboardErrorMessage(IllegalStateException()))
    }

    @Test
    fun aBareRefusalTokenNamesTheRefusedRequest() {
        // iOS RpcError.errorDescription: a bare token tells nobody what
        // failed, so the words name the request (and Hermes' named fields).
        assertEquals(
            "Hermes refused prompt.submit (not_found)",
            dashboardErrorMessage(RpcError(4090, "not_found", null, method = "prompt.submit")),
        )
        assertEquals(
            "Hermes refused prompt.submit (invalid_params, cols, source)",
            dashboardErrorMessage(
                RpcError(
                    4001,
                    "invalid_params",
                    Json.parseToJsonElement("""{"fields":["cols","source"]}"""),
                    method = "prompt.submit",
                )
            ),
        )
        // Hermes' own sentences stand as they are; without a method the
        // token stands too, as iOS has it.
        assertEquals(
            "session not found",
            dashboardErrorMessage(RpcError(4001, "session not found", null, method = "session.resume")),
        )
        assertEquals("not_found", dashboardErrorMessage(RpcError(4090, "not_found", null)))
    }

    @Test
    fun runCatchingDashboardCarriesTheFailureForTheCallerToShow() = runBlocking {
        assertEquals(3, runCatchingDashboard { 3 }.getOrThrow())

        val failed = runCatchingDashboard { throw AuthError.Server(502) }
        assertTrue(failed.isFailure)
        assertEquals(unreachable502, dashboardErrorMessage(failed.exceptionOrNull()!!))
    }

    @Test
    fun runCatchingDashboardRethrowsCancellation() = runBlocking {
        try {
            runCatchingDashboard { throw CancellationException("stop") }
            fail("expected cancellation to propagate")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
        Unit
    }
}
