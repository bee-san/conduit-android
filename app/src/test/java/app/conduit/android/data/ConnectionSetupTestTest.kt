package app.conduit.android.data

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The staged connection test reducer and its probe, after iOS `ConnectionSetupTest.swift`. */
class ConnectionSetupTestTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun baseUrl() = server.url("/").toString().trimEnd('/')

    private fun probe() = DashboardConnectionSetupProbe(OkHttpClient())

    private suspend fun runProbe(result: ConnectionSetupResult): List<ConnectionSetupTestEvent> {
        val events = mutableListOf<ConnectionSetupTestEvent>()
        probe().run(result) { events += it }
        return events
    }

    private fun fold(events: List<ConnectionSetupTestEvent>): ConnectionSetupTestState =
        events.fold(ConnectionSetupTestState()) { state, event -> state.apply(event) }

    // --- reducer ---

    @Test
    fun `stage progress is monotonic and ignores duplicates and out-of-order events`() {
        var state = ConnectionSetupTestState()
        assertEquals(ConnectionSetupStageState.Pending, state[ConnectionSetupTestStage.SERVER])
        state = state
            .apply(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.SERVER))
            .apply(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.SERVER))
            .apply(ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.SERVER))
            .apply(ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.DASHBOARD))
            .apply(ConnectionSetupTestEvent.Failed(ConnectionSetupTestStage.DASHBOARD, ConnectionSetupTestFailure.NETWORK))
        assertEquals(ConnectionSetupStageState.Succeeded, state.server)
        assertEquals(ConnectionSetupStageState.Failed(ConnectionSetupTestFailure.NETWORK), state.dashboard)
        assertEquals(ConnectionSetupTestStage.DASHBOARD, state.failedStage)
        assertEquals(ConnectionSetupTestFailure.NETWORK, state.failedFailure)
        assertFalse(state.isRunning)
        assertFalse(state.allSucceeded)
    }

    @Test
    fun `terminal outcomes only read as outcomes once server and dashboard passed`() {
        val partial = ConnectionSetupTestState(authentication = ConnectionSetupStageState.RequiresCredentials)
        assertFalse(partial.requiresCredentials)
        val full = ConnectionSetupTestState(
            server = ConnectionSetupStageState.Succeeded,
            dashboard = ConnectionSetupStageState.Succeeded,
            authentication = ConnectionSetupStageState.RequiresCredentials,
        )
        assertTrue(full.requiresCredentials)
        assertEquals("Credentials required", full.rowLabel(ConnectionSetupTestStage.AUTHENTICATION))
        assertEquals("Dashboard reachable, passed", full.accessibilityLabel(ConnectionSetupTestStage.SERVER))
        assertTrue(full.terminalMessage!!.contains("username and password"))

        val browser = full.copy(authentication = ConnectionSetupStageState.RequiresInteractiveSignIn("google", legacy = false))
        assertTrue(browser.requiresInteractiveOrToken)
        assertFalse(browser.allSucceeded)
        assertTrue(browser.terminalMessage!!.contains("browser-based sign-in"))
    }

    @Test
    fun `failure carry the classified message and retry policy`() {
        assertEquals(ConnectionSetupTestFailure.RATE_LIMITED, ConnectionSetupTestFailure.of(app.conduit.android.net.AuthError.RateLimited))
        assertEquals(ConnectionSetupTestFailure.BAD_CREDENTIALS, ConnectionSetupTestFailure.of(app.conduit.android.net.AuthError.BadCredentials))
        assertFalse(ConnectionSetupTestFailure.RATE_LIMITED.offersRetry)
        assertTrue(ConnectionSetupTestFailure.NETWORK.offersRetry)
        assertEquals(
            "Wrong username or password.",
            ConnectionSetupTestFailure.BAD_CREDENTIALS.message,
        )
    }

    // --- probe against a fake dashboard ---

    @Test
    fun `a password dashboard with credentials gets one login and one ticket mint`() = runTest {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}"""))
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Set-Cookie", "conduit_session=abc; Path=/").setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"ticket":"t1"}"""))

        val events = runProbe(ConnectionSetupResult(baseUrl(), "ana", "s3cret"))
        val state = fold(events)
        assertTrue(state.allSucceeded)
        assertEquals(
            listOf(
                ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.SERVER),
                ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.SERVER),
                ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.DASHBOARD),
                ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.DASHBOARD),
                ConnectionSetupTestEvent.Started(ConnectionSetupTestStage.AUTHENTICATION),
                ConnectionSetupTestEvent.Succeeded(ConnectionSetupTestStage.AUTHENTICATION),
            ),
            events,
        )
        assertEquals("/api/auth/providers", server.takeRequest().path)
        assertEquals("/auth/password-login", server.takeRequest().path)
        assertEquals("/api/auth/ws-ticket", server.takeRequest().path)
    }

    @Test
    fun `a password dashboard without credentials sends no login`() = runTest {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}"""))

        val events = runProbe(ConnectionSetupResult(baseUrl()))
        val state = fold(events)
        assertTrue(state.requiresCredentials)
        assertEquals(1, server.requestCount)
        assertEquals(
            ConnectionSetupTestEvent.RequiresCredentials(ConnectionSetupTestStage.AUTHENTICATION),
            events.last(),
        )
    }

    @Test
    fun `a browser dashboard stops at interactive sign-in without logging in`() = runTest {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"google","supports_password":false}]}"""))
        server.enqueue(MockResponse().setBody("""{"auth_flows":["native_pkce"],"auth_providers":[]}"""))

        val events = runProbe(ConnectionSetupResult(baseUrl()))
        val state = fold(events)
        assertEquals(ConnectionSetupStageState.RequiresInteractiveSignIn("google", legacy = false), state.authentication)
        assertTrue(state.requiresInteractiveOrToken)
        assertEquals(
            ConnectionSetupTestEvent.RequiresInteractiveSignIn(ConnectionSetupTestStage.AUTHENTICATION, "google", legacy = false),
            events.last(),
        )
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `password and browser without credentials stops at sign-in choice`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"providers":[{"name":"basic","supports_password":true},{"name":"google","supports_password":false}]}""",
            ),
        )

        val events = runProbe(ConnectionSetupResult(baseUrl()))
        val state = fold(events)
        assertEquals(ConnectionSetupStageState.RequiresSignInChoice("google"), state.authentication)
        assertEquals(
            ConnectionSetupTestEvent.RequiresSignInChoice(ConnectionSetupTestStage.AUTHENTICATION, "google"),
            events.last(),
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `session-token-only hermes stops at session token required`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("no auth providers registered"))
        server.enqueue(MockResponse().setBody("""{"auth_providers":["session-token"]}"""))

        val events = runProbe(ConnectionSetupResult(baseUrl()))
        val state = fold(events)
        assertTrue(state.requiresSessionToken)
        assertEquals(ConnectionSetupTestEvent.RequiresSessionToken(ConnectionSetupTestStage.AUTHENTICATION), events.last())
    }

    @Test
    fun `rejected credentials fail at authentication and leaked no cookie store`() = runTest {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}"""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("nope"))

        val state = fold(runProbe(ConnectionSetupResult(baseUrl(), "ana", "wrong")))
        assertEquals(ConnectionSetupTestStage.AUTHENTICATION, state.failedStage)
        assertEquals(ConnectionSetupTestFailure.BAD_CREDENTIALS, state.failedFailure)
        assertTrue(state.failedFailure!!.offersRetry)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a proxy that refuses the lookup is not a wrong password`() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))

        val state = fold(runProbe(ConnectionSetupResult(baseUrl(), "ana", "s3cret")))
        assertEquals(ConnectionSetupTestStage.DASHBOARD, state.failedStage)
        assertEquals(ConnectionSetupTestFailure.ACCESS_DENIED, state.failedFailure)
        assertTrue(state.terminalMessage!!.startsWith("Conduit reached the server, but it refused this device."))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `login posts the discovered password provider, not an assumed basic`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"providers":[{"name":"ldap","supports_password":true}]}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Set-Cookie", "conduit_session=abc; Path=/").setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"ticket":"t1"}"""))

        val state = fold(runProbe(ConnectionSetupResult(baseUrl(), "ana", "s3cret")))
        assertTrue(state.allSucceeded)
        assertEquals("/api/auth/providers", server.takeRequest().path)
        val login = server.takeRequest()
        assertEquals("/auth/password-login", login.path)
        assertTrue(login.body.readUtf8().contains("\"provider\":\"ldap\""))
        assertEquals("/api/auth/ws-ticket", server.takeRequest().path)
    }

    @Test
    fun `a legacy browser dashboard fails at the dashboard stage and clears running`() = runTest {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"google","supports_password":false}]}"""))
        server.enqueue(MockResponse().setBody("""{"auth_flows":[]}"""))

        val state = fold(runProbe(ConnectionSetupResult(baseUrl())))
        assertFalse(state.isRunning)
        assertEquals(ConnectionSetupTestStage.DASHBOARD, state.failedStage)
        assertEquals(ConnectionSetupTestFailure.LEGACY_BROWSER_SIGN_IN, state.failedFailure)
    }

    @Test
    fun `too many attempts fails with rate limited and no retry`() = runTest {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("slow down"))

        val state = fold(runProbe(ConnectionSetupResult(baseUrl(), "ana", "s3cret")))
        assertEquals(ConnectionSetupTestFailure.RATE_LIMITED, state.failedFailure)
        assertFalse(state.failedFailure!!.offersRetry)
    }

    @Test
    fun `an unreachable server fails at the server stage`() = runTest {
        val url = baseUrl()
        server.shutdown()

        val state = fold(runProbe(ConnectionSetupResult(url)))
        assertEquals(ConnectionSetupTestStage.SERVER, state.failedStage)
        assertEquals(ConnectionSetupTestFailure.NETWORK, state.failedFailure)
        assertEquals(ConnectionSetupStageState.Pending, state.dashboard)
    }
}
