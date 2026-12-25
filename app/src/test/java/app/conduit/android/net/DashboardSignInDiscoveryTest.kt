package app.conduit.android.net

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class DashboardSignInDiscoveryTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun auth(): DashboardAuth =
        DashboardAuth(server.url("/").toString().trimEnd('/'), OkHttpClient())

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val oidcOnly =
        """{"providers":[{"name":"self-hosted","display_name":"Self-Hosted OIDC","supports_password":false}]}"""
    private val statusNative =
        """{"auth_required":true,"auth_providers":["self-hosted"],"auth_flows":["cookie","native_pkce"]}"""

    @Test
    fun `oidc only dashboard is browser sign in when status advertises native_pkce`() = runTest {
        server.enqueue(json(oidcOnly))
        server.enqueue(json(statusNative))
        assertEquals(
            DashboardSignInDecision.Browser("self-hosted"),
            auth().discovery(),
        )
    }

    @Test
    fun `oidc only dashboard is browser sign in when providers answer advertises native_pkce`() = runTest {
        server.enqueue(
            json(
                """{"providers":[{"name":"self-hosted","display_name":"Self-Hosted OIDC",""" +
                    """"supports_password":false}],"auth_flows":["cookie","native_pkce"]}""",
            ),
        )
        assertEquals(
            DashboardSignInDecision.Browser("self-hosted"),
            auth().discovery(),
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `password only dashboard is unchanged`() = runTest {
        server.enqueue(
            json("""{"providers":[{"name":"basic","display_name":"Username & Password","supports_password":true}]}"""),
        )
        assertEquals(DashboardSignInDecision.Password, auth().discovery())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `password plus oidc is password or browser with the provider pinned`() = runTest {
        server.enqueue(
            json(
                """{"providers":[{"name":"basic","display_name":"Username & Password","supports_password":true},""" +
                    """{"name":"self-hosted","display_name":"Self-Hosted OIDC","supports_password":false}]}""",
            ),
        )
        assertEquals(
            DashboardSignInDecision.PasswordOrBrowser("self-hosted"),
            auth().discovery(),
        )
    }

    @Test
    fun `several native providers pin none`() = runTest {
        server.enqueue(
            json(
                """{"providers":[{"name":"self-hosted","supports_password":false},""" +
                    """{"name":"nous","supports_password":false}],"auth_flows":["native_pkce"]}""",
            ),
        )
        assertEquals(DashboardSignInDecision.Browser(null), auth().discovery())
    }

    @Test
    fun `oidc only without native advertisement is legacy browser`() = runTest {
        server.enqueue(json(oidcOnly))
        server.enqueue(json("""{"auth_required":true,"auth_providers":["self-hosted"],"auth_flows":["cookie"]}"""))
        assertEquals(DashboardSignInDecision.LegacyBrowser, auth().discovery())
    }

    @Test
    fun `pre password provider shape is legacy browser`() = runTest {
        server.enqueue(json("""{"providers":[{"name":"nous","display_name":"Nous Portal"}]}"""))
        assertEquals(DashboardSignInDecision.LegacyBrowser, auth().discovery())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `empty provider list with the session token provider is token only`() = runTest {
        server.enqueue(json("""{"providers":[]}"""))
        server.enqueue(json("""{"auth_providers":["session-token"]}"""))
        assertEquals(DashboardSignInDecision.SessionTokenOnly, auth().discovery())
    }

    @Test
    fun `empty provider list without a session token has no sign in method`() = runTest {
        server.enqueue(json("""{"providers":[]}"""))
        server.enqueue(json("""{"auth_providers":[]}"""))
        try {
            auth().discovery()
            fail("expected NoSignInMethod")
        } catch (e: AuthError.NoSignInMethod) {
            // expected
        }
    }

    @Test
    fun `a refusal while looking the dashboard up is not about a password`() = runTest {
        for (code in listOf(401, 403)) {
            val lookups = listOf<suspend (DashboardAuth) -> Unit>(
                { it.status() }, { it.discovery() }, { it.passwordProvider() },
            )
            for (lookup in lookups) {
                server.enqueue(MockResponse().setResponseCode(code))
                assertEquals(AuthError.AccessDenied, runCatching { lookup(auth()) }.exceptionOrNull())
            }
            // The provider list names no sign-in and the status that could name one is refused.
            server.enqueue(json("""{"providers":[]}"""))
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals(AuthError.AccessDenied, runCatching { auth().discovery() }.exceptionOrNull())
        }
    }

    @Test
    fun `503 provider list with the session token provider is token only`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"detail":"no auth providers registered"}"""))
        server.enqueue(json("""{"auth_providers":["session-token"]}"""))
        assertEquals(DashboardSignInDecision.SessionTokenOnly, auth().discovery())
    }

    @Test
    fun `discovery answered by a cross origin redirect needs interactive sign in`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader("Location", "https://login.example.com/sign-in"),
        )
        assertEquals(DashboardSignInDecision.InteractiveRequired, auth().discovery())
    }

    @Test
    fun `discovery answered by an access team redirect needs interactive sign in`() = runTest {
        // The reporter shape (#151): Access redirects unauthenticated API
        // probes to its team domain with a Cloudflare-Access challenge.
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader(
                    "Location",
                    "https://your-team.cloudflareaccess.com/cdn-cgi/access/login/app-uuid?redirect_url=%2Fapi%2Fauth%2Fproviders",
                )
                .setHeader("WWW-Authenticate", "Cloudflare-Access"),
        )
        assertEquals(DashboardSignInDecision.InteractiveRequired, auth().discovery())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `discovery status probe redirect after unavailable providers needs interactive sign in`() = runTest {
        // #151 secondary probe: providers answer 503 (token-only shape) but
        // the /api/status probe behind the session-token check is answered
        // by the edge. Discovery must land on interactive-required — this is
        // the answer Connection's expired-cookie re-check acts on — not on
        // NoSignInMethod or a Server(302).
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"detail":"no auth providers registered"}"""))
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader(
                    "Location",
                    "https://your-team.cloudflareaccess.com/cdn-cgi/access/login/app-uuid?redirect_url=%2Fapi%2Fstatus",
                )
                .setHeader("WWW-Authenticate", "Cloudflare-Access"),
        )
        assertEquals(DashboardSignInDecision.InteractiveRequired, auth().discovery())
        assertEquals(2, server.requestCount)
        assertEquals("/api/auth/providers", server.takeRequest().path)
        assertEquals("/api/status", server.takeRequest().path)
    }

    @Test
    fun `discovery status probe redirect after oidc providers needs interactive sign in`() = runTest {
        // #151 secondary probe: providers answer reachable OIDC-only, but
        // the /api/status auth_flows probe behind the native check is
        // answered by the edge redirect.
        server.enqueue(json(oidcOnly))
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader(
                    "Location",
                    "https://your-team.cloudflareaccess.com/cdn-cgi/access/login/app-uuid?redirect_url=%2Fapi%2Fstatus",
                )
                .setHeader("WWW-Authenticate", "Cloudflare-Access"),
        )
        assertEquals(DashboardSignInDecision.InteractiveRequired, auth().discovery())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `exchange sends code and verifier and parses the token set`() = runTest {
        server.enqueue(
            json(
                """{"access_token":"at-1","refresh_token":"rt-1","token_type":"Bearer",""" +
                    """"expires_at":4100000000,"provider":"self-hosted","user_id":"dnny44"}""",
            ),
        )
        val tokens = auth().exchangeCode("gw-code", "verifier-1")
        val sent = server.takeRequest()
        assertEquals("/auth/native/token", sent.path)
        val body = sent.body.readUtf8()
        assertTrue(body.contains(""""code":"gw-code""""))
        assertTrue(body.contains(""""code_verifier":"verifier-1""""))
        assertEquals("at-1", tokens.accessToken)
        assertEquals("rt-1", tokens.refreshToken)
        assertEquals(4_100_000_000L, tokens.expiresAt)
        assertEquals("self-hosted", tokens.provider)
        assertEquals("dnny44", tokens.userId)
        assertEquals(null, sent.getHeader("Authorization"))
    }

    @Test
    fun `exchange without an access token is a server error`() = runTest {
        server.enqueue(json("""{"refresh_token":"rt"}"""))
        try {
            auth().exchangeCode("c", "v")
            fail("expected Server error")
        } catch (e: AuthError.Server) {
            assertEquals(200, e.status)
        }
    }

    @Test
    fun `refresh refusal is an expired session`() = runTest {
        server.enqueue(json("""{"error":"session_expired","detail":"gone"}""").setResponseCode(401))
        try {
            auth().refreshBearer(AuthMode.Bearer("at", "rt", 1L, "self-hosted", "u"))
            fail("expected SessionExpired")
        } catch (e: AuthError.SessionExpired) {
            // expected
        }
        val sent = server.takeRequest()
        assertEquals("/auth/native/refresh", sent.path)
        val body = sent.body.readUtf8()
        assertTrue(body.contains(""""refresh_token":"rt""""))
        assertTrue(body.contains(""""provider":"self-hosted""""))
    }

    @Test
    fun `refresh keeps the previous refresh token when none is rotated`() = runTest {
        server.enqueue(json("""{"access_token":"at-2","refresh_token":"","expires_at":4100000000,"provider":"self-hosted"}"""))
        val refreshed = auth().refreshBearer(AuthMode.Bearer("at-1", "rt-1", 1L, "self-hosted", "u"))
        assertEquals("at-2", refreshed.accessToken)
        assertEquals("rt-1", refreshed.refreshToken)
    }

    @Test
    fun `fresh bearer rotates an expired grant and reports the rotation`() = runTest {
        val a = auth()
        val rotated = mutableListOf<AuthMode.Bearer>()
        a.onTokensRotated = { rotated += it }
        server.enqueue(json("""{"access_token":"at-2","refresh_token":"rt-2","expires_at":4100000000,"provider":"self-hosted"}"""))
        val fresh = a.freshBearer(AuthMode.Bearer("at-1", "rt-1", 1L, "self-hosted", "u"))
        assertEquals("at-2", fresh.accessToken)
        assertEquals(listOf(fresh), rotated)
        assertTrue(fresh.needsRefresh(4_099_999_950L))
    }

    @Test
    fun `ws ticket is minted with the bearer token`() = runTest {
        server.enqueue(json("""{"ticket":"t-1","ttl_seconds":30}"""))
        val ticket = auth().mintTicketWithBearer("at-9")
        assertEquals("t-1", ticket)
        val sent = server.takeRequest()
        assertEquals("/api/auth/ws-ticket", sent.path)
        assertEquals("Bearer at-9", sent.getHeader("Authorization"))
    }

    @Test
    fun `socket url for a fresh bearer mints a ticket`() = runTest {
        server.enqueue(json("""{"ticket":"t-2","ttl_seconds":30}"""))
        val url = auth().socketUrl(
            AuthMode.Bearer("at-fresh", "rt", 4_100_000_000L, "self-hosted", "u"),
        )
        assertTrue(url.endsWith("/api/ws?ticket=t-2"))
    }
}
