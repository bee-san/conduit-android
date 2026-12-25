package app.conduit.android.ui

import app.conduit.android.data.ChatIds
import app.conduit.android.data.Credentials
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.data.InMemoryRegistryStorage
import app.conduit.android.data.Resumed
import app.conduit.android.net.AuthMode
import app.conduit.android.net.AuthError
import app.conduit.android.net.DashboardSignInDecision
import app.conduit.android.net.CloudflareAccessHolder
import app.conduit.android.net.CloudflareAccessToken
import app.conduit.android.net.CustomHeader
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.net.SocketSignInRefusedException
import app.conduit.android.net.SocketState
import app.conduit.android.proto.Approval
import app.conduit.android.proto.SessionSummary
import app.conduit.android.proto.StreamEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        CloudflareAccessHolder.current = null
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
        CloudflareAccessHolder.current = null
    }

    // --- insecure warning rule ---

    @Test
    fun `public http host triggers insecure warning`() {
        val vm = newVm()
        vm.onUrlChange("http://203.0.113.5")
        assertTrue(vm.state.value.insecureWarning)
    }

    @Test
    fun `private and tailscale and localhost and https hosts do not warn`() {
        val safe = listOf(
            "http://100.64.1.2",       // Tailscale CGNAT 100.64/10
            "http://100.127.255.254",  // edge of 100.64/10
            "http://192.168.1.4",
            "http://192.168.0.1",
            "http://10.0.0.5",
            "http://10.255.255.255",
            "http://172.16.0.1",
            "http://172.31.255.254",
            "http://127.0.0.1",
            "http://127.5.5.5",        // 127/8
            "http://localhost",
            "http://localhost:9119",
            "http://foo.ts.net",
            "http://foo.bar.ts.net",
            "https://example.com",     // any https
            "https://203.0.113.5",
        )
        for (url in safe) {
            val vm = newVm()
            vm.onUrlChange(url)
            assertFalse("expected no warning for $url", vm.state.value.insecureWarning)
        }
    }

    @Test
    fun `boundary hosts outside private ranges still warn`() {
        val unsafe = listOf(
            "http://203.0.113.5",
            "http://100.63.0.1",   // just below 100.64/10
            "http://100.128.0.1",  // just above 100.64/10
            "http://172.15.0.1",   // just below 172.16/12
            "http://172.32.0.1",   // just above 172.16/12
            "http://11.0.0.1",
            "http://example.com",
        )
        for (url in unsafe) {
            val vm = newVm()
            vm.onUrlChange(url)
            assertTrue("expected warning for $url", vm.state.value.insecureWarning)
        }
    }

    // --- AuthError message mapping ---

    @Test
    fun `BadCredentials maps to wrong username or password`() {
        assertEquals("Wrong username or password.", SignInViewModel.messageFor(AuthError.BadCredentials))
    }

    @Test
    fun `AccessDenied says the server refused this device`() {
        assertTrue(
            SignInViewModel.messageFor(AuthError.AccessDenied)
                .startsWith("Conduit reached the server, but it refused this device."),
        )
    }

    @Test
    fun `RateLimited maps to too many attempts`() {
        assertEquals("Too many attempts. Try again shortly.", SignInViewModel.messageFor(AuthError.RateLimited))
    }

    @Test
    fun `NotHermes maps to not a hermes dashboard`() {
        assertEquals("That address isn't a Hermes dashboard.", SignInViewModel.messageFor(AuthError.NotHermes))
    }

    @Test
    fun `a certificate Android refuses is named and offers help until the next attempt`() = runTest {
        val refused = SSLHandshakeException("refused").apply { initCause(CertificateException()) }
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(statusThrows = AuthError.Network(refused)))
        vm.onUrlChange("https://hermes.home.arpa")
        vm.checkUrl()
        advanceUntilIdle()
        assertTrue(vm.state.value.error!!.contains("does not trust its TLS certificate"))
        assertTrue(vm.state.value.offersCertificateHelp)
        vm.onUrlChange("https://hermes.example.com")
        assertFalse(vm.state.value.offersCertificateHelp)
    }

    @Test
    fun `BadCredentials surfaces message on sign-in and does not sign in`() = runTest {
        val conn = FakeConnection(signInError = AuthError.BadCredentials)
        val auth = FakeAuthSource(authRequired = true, password = true)
        val vm = SignInViewModel(conn, auth)

        vm.onUrlChange("http://100.64.1.2:9119")
        vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)

        vm.onUsernameChange("user"); vm.onPasswordChange("nope")
        vm.signInWithPassword(); advanceUntilIdle()

        assertEquals("Wrong username or password.", vm.state.value.error)
        assertFalse(vm.state.value.signedIn)
    }

    @Test
    fun `RateLimited surfaces message`() = runTest {
        val conn = FakeConnection(signInError = AuthError.RateLimited)
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, password = false))
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()  // -> Token
        vm.onTokenChange("tok"); vm.signInWithToken(); advanceUntilIdle()
        assertEquals("Too many attempts. Try again shortly.", vm.state.value.error)
    }

    @Test
    fun `NotHermes surfaces message`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(statusThrows = AuthError.NotHermes)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://not-hermes.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals("That address isn't a Hermes dashboard.", vm.state.value.error)
    }

    // --- three modes ---

    @Test
    fun `loopback auth_required false connects with mode null`() = runTest {
        val conn = FakeConnection()
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = false))
        vm.onUrlChange("http://127.0.0.1:9119"); vm.checkUrl(); advanceUntilIdle()
        assertTrue(vm.state.value.signedIn)
        assertNull(conn.lastCredentials!!.mode)   // mode = null (loopback token)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `auth_required true plus needsPassword shows username password`() = runTest {
        val conn = FakeConnection()
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, password = true))
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)
    }

    @Test
    fun `auth_required true without password shows session token`() = runTest {
        val conn = FakeConnection()
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, password = false))
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Token, vm.state.value.step)
    }

    // --- browser sign-in discovery (#125) ---

    @Test
    fun `oidc only dashboard discovery shows browser step with pinned provider`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.Browser("self-hosted"),
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertEquals("self-hosted", vm.state.value.browserProvider)
        assertFalse(vm.state.value.browserLegacy)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `password or browser discovery keeps password step and offers browser`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.PasswordOrBrowser("self-hosted"),
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)
        assertTrue(vm.state.value.browserOffer)
        assertEquals("self-hosted", vm.state.value.browserProvider)
    }

    @Test
    fun `legacy dashboard discovery shows browser step as legacy`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserLegacy)
        assertNull(vm.state.value.legacyBrowserUrl)
    }

    // --- legacy embedded-browser sign-in ---

    @Test
    fun `legacy browser sign-in opens embedded sheet for dashboard url`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertTrue(vm.state.value.browserLegacy)

        vm.signInWithLegacyBrowser(); runCurrent()

        assertEquals("https://dash.example", vm.state.value.legacyBrowserUrl)
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserLegacy)
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.browserAuthorizeUrl)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `legacy browser harvest connects with cookie session`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithLegacyBrowser(); runCurrent()

        vm.onLegacyBrowserFinished("session=abc; bad name=1; broken; theme=dark")
        advanceUntilIdle()

        assertTrue(vm.state.value.signedIn)
        assertNull(vm.state.value.legacyBrowserUrl)
        assertNull(vm.state.value.error)
        assertEquals(1, conn.signInCalls)
        assertEquals(
            AuthMode.CookieSession("session=abc; theme=dark"),
            conn.lastCredentials!!.mode,
        )
        assertEquals("https://dash.example", conn.lastCredentials!!.baseUrl)
    }

    @Test
    fun `legacy browser empty harvest does not sign in and says so`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithLegacyBrowser(); runCurrent()

        vm.onLegacyBrowserFinished("broken; bad name=1")

        assertNull(vm.state.value.legacyBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals("Unable to start the Hermes session.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `password or browser falls back to legacy when dashboard lacks native pkce`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.PasswordOrBrowser("self-hosted"),
            nativeOAuth = false,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)
        assertTrue(vm.state.value.browserOffer)

        vm.signInWithBrowser(); runCurrent()

        assertEquals(1, auth.supportsNativeOAuthCalls)
        assertEquals("https://dash.example", vm.state.value.legacyBrowserUrl)
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserLegacy)
        assertNull(vm.state.value.browserAuthorizeUrl)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `password or browser keeps native flow when dashboard supports native pkce`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.PasswordOrBrowser("self-hosted"),
            nativeOAuth = true,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

        vm.signInWithBrowser(); runCurrent()

        assertEquals(1, auth.supportsNativeOAuthCalls)
        assertNull(vm.state.value.legacyBrowserUrl)
        assertTrue(vm.state.value.browserAuthorizeUrl!!.contains("/auth/native/authorize"))
        vm.cancelBrowserSignIn(); runCurrent()
    }

    @Test
    fun `browser sign-in asks for the session token when a proxy takes Authorization`() = runTest {
        // What Hermes lists as sign-ins, whether its proxy takes Authorization, and where the button leads.
        val cases = listOf(
            Triple(listOf("self-hosted", "session-token"), true, SignInStep.Token),
            Triple(listOf("self-hosted"), true, SignInStep.Browser),
            Triple(listOf("self-hosted", "session-token"), false, SignInStep.Browser),
        )
        try {
            for ((providers, proxied, expected) in cases) {
                CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }
                val name = if (proxied) "Authorization" else "X-Proxy-Key"
                CustomHeaderStore.shared.setHeaders("https://dash.example", listOf(CustomHeader(name, "Basic cHJveHk=")))
                val auth = FakeAuthSource(
                    authRequired = true,
                    decision = DashboardSignInDecision.Browser("self-hosted"),
                    authProviders = providers,
                )
                val vm = SignInViewModel(FakeConnection(), auth)
                vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

                vm.signInWithBrowser(); runCurrent()

                assertEquals("$providers $proxied", expected, vm.state.value.step)
                assertEquals("$providers $proxied", expected == SignInStep.Browser, vm.state.value.browserAuthorizeUrl != null)
                assertEquals("$providers $proxied", expected == SignInStep.Browser, vm.state.value.busy)
                vm.cancelBrowserSignIn(); runCurrent()
            }
        } finally {
            CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }
        }
    }

    @Test
    fun `a refused session token says so and names the proxy when that takes Authorization`() = runTest {
        val refused = SocketSignInRefusedException(IOException("Expected HTTP 101 response but was '403 Forbidden'"))
        val behindProxy =
            "Hermes, or the proxy in front of it, refused this. Check the token, and the Authorization header in Extra headers."
        // The extra header set for this server, how the sign-in fails, and what the form says.
        val cases = listOf(
            Triple("Authorization", refused, behindProxy),
            Triple("X-Proxy-Key", refused, "Hermes didn’t accept this token. Check it and try again."),
            Triple("Authorization", IOException("timeout"), "That address isn't a Hermes dashboard."),
        )
        try {
            for ((header, failure, expected) in cases) {
                CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }
                CustomHeaderStore.shared.setHeaders("https://dash.example", listOf(CustomHeader(header, "Basic cHJveHk=")))
                val vm = SignInViewModel(FakeConnection(signInError = failure), FakeAuthSource(authRequired = true))
                vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
                vm.onTokenChange("wrong"); vm.signInWithToken(); advanceUntilIdle()

                assertEquals("$header $failure", expected, vm.state.value.error)
                assertEquals(SignInStep.Token, vm.state.value.step)
                assertFalse(vm.state.value.busy)
                assertFalse(vm.state.value.signedIn)
            }
        } finally {
            CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }
        }
    }

    @Test
    fun `cancelling the legacy sheet leaves saved credentials untouched`() = runTest {
        val saved = Credentials("https://dash.example", AuthMode.CookieSession("session=kept"))
        val store = InMemoryCredentialStore().apply { save(saved) }
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth, store)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithLegacyBrowser(); runCurrent()

        vm.cancelLegacyBrowserSignIn()

        assertNull(vm.state.value.legacyBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals("Browser sign-in was cancelled.", vm.state.value.error)
        assertEquals(saved, store.load())
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `unavailable legacy WebView surfaces no webview message`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithLegacyBrowser(); runCurrent()

        vm.onLegacyWebViewUnavailable()

        assertNull(vm.state.value.legacyBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals("This device has no WebView available for embedded sign-in.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `legacy browser sign-in times out when sheet never finishes`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithLegacyBrowser(); advanceUntilIdle()

        assertNull(vm.state.value.legacyBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals("Browser sign-in timed out. Try again.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `cancelling legacy sign in cancels the in-flight connect`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val conn = FakeConnection().apply { signInGate = gate }
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithLegacyBrowser(); runCurrent()

        vm.onLegacyBrowserFinished("session=abc")
        runCurrent()
        assertTrue(vm.state.value.busy)
        assertEquals(1, conn.signInCalls)
        assertNull(conn.lastCredentials)

        vm.cancelLegacyBrowserSignIn()
        runCurrent()

        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.signedIn)
        assertEquals("Browser sign-in was cancelled.", vm.state.value.error)
        assertNull(vm.state.value.legacyBrowserUrl)
        assertNull(conn.lastCredentials)
    }

    @Test
    fun `legacy exits restore the saved cloudflare access token`() = runTest {
        val saved = Credentials(
            "https://dash.example",
            AuthMode.Password("owner", "pw"),
            cfClientId = "saved-id",
            cfClientSecret = "saved-secret",
            cfCookieHeader = "CF_Authorization=saved-jwt",
        )
        val expected = CloudflareAccessToken.ofAny(
            "https://dash.example",
            "saved-id",
            "saved-secret",
            "CF_Authorization=saved-jwt",
        )
        val typed = CloudflareAccessToken.ofAny(
            "https://dash.example",
            "typed-id",
            "typed-secret",
            "CF_Authorization=saved-jwt",
        )

        suspend fun openSheet(): SignInViewModel {
            val store = InMemoryCredentialStore().apply { save(saved) }
            val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
            val vm = SignInViewModel(FakeConnection(), auth, store)
            vm.onUrlChange("https://dash.example")
            vm.onCfClientIdChange("typed-id"); vm.onCfClientSecretChange("typed-secret")
            vm.checkUrl(); advanceUntilIdle()
            vm.signInWithLegacyBrowser(); runCurrent()
            assertEquals(typed, CloudflareAccessHolder.current)
            return vm
        }

        openSheet().cancelLegacyBrowserSignIn()
        assertEquals(expected, CloudflareAccessHolder.current)

        openSheet().onLegacyBrowserFinished("broken; bad name=1")
        assertEquals(expected, CloudflareAccessHolder.current)

        openSheet().onLegacyWebViewUnavailable()
        assertEquals(expected, CloudflareAccessHolder.current)

        openSheet().let {
            advanceUntilIdle()
            assertEquals(expected, CloudflareAccessHolder.current)
        }
    }

    @Test
    fun `combined cloudflare access and legacy cookie session keeps cf cookie out of cookie session`() = runTest {
        val saved = Credentials(
            "https://dash.example",
            AuthMode.Password("owner", "pw"),
            cfClientId = "cf-id",
            cfClientSecret = "cf-secret",
            cfCookieHeader = "CF_Authorization=edge-jwt",
        )
        val store = InMemoryCredentialStore().apply { save(saved) }
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.LegacyBrowser)
        val vm = SignInViewModel(conn, auth, store)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals("CF_Authorization=edge-jwt", vm.state.value.cfCookieHeader)

        vm.signInWithLegacyBrowser(); runCurrent()
        assertEquals("CF_Authorization=edge-jwt", CloudflareAccessHolder.current?.cfCookieHeader)

        vm.onLegacyBrowserFinished("session=abc; CF_Authorization=webview-jwt; theme=dark")
        advanceUntilIdle()

        assertTrue(vm.state.value.signedIn)
        assertEquals(AuthMode.CookieSession("session=abc; theme=dark"), conn.lastCredentials?.mode)
        assertEquals("CF_Authorization=edge-jwt", conn.lastCredentials?.cfCookieHeader)
        assertEquals("CF_Authorization=edge-jwt", CloudflareAccessHolder.current?.cfCookieHeader)
    }

    @Test
    fun `cancelling password or browser legacy fallback returns to password step`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.PasswordOrBrowser("self-hosted"),
            nativeOAuth = false,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)
        assertTrue(vm.state.value.browserOffer)

        vm.signInWithBrowser(); runCurrent()
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserLegacy)

        vm.cancelLegacyBrowserSignIn()

        assertEquals(SignInStep.Password, vm.state.value.step)
        assertTrue(vm.state.value.browserOffer)
        assertEquals("self-hosted", vm.state.value.browserProvider)
        assertFalse(vm.state.value.browserLegacy)
        assertNull(vm.state.value.legacyBrowserUrl)
    }

    @Test
    fun `password or browser probe shows busy and ignores double taps`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.PasswordOrBrowser("self-hosted"),
            nativeOAuth = false,
        ).apply { supportsNativeOAuthGate = gate }
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

        vm.signInWithBrowser()
        runCurrent()
        assertTrue(vm.state.value.busy)
        assertEquals(1, auth.supportsNativeOAuthCalls)

        vm.signInWithBrowser()
        runCurrent()
        assertEquals(1, auth.supportsNativeOAuthCalls)

        gate.complete(Unit)
        runCurrent()

        assertFalse(vm.state.value.busy)
        assertEquals("https://dash.example", vm.state.value.legacyBrowserUrl)
    }

    // --- Cloudflare edge browser sign-in (#124) ---

    @Test
    fun `interactive discovery routes to the browser step in edge mode`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertFalse(vm.state.value.browserLegacy)
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.error)
        assertNull(vm.state.value.edgeBrowserUrl)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `connect link interactive discovery routes to the edge browser step`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.applyConnectLink(
            ConnectLink(url = "https://dash.example", username = null, password = null, token = null),
        )
        vm.connectConfirmed(); advanceUntilIdle()

        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertNull(vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    // --- redirected /api/status probe (#151) ---
    // A dashboard behind Cloudflare Access answers the unauthenticated
    // status probe with a 302 to the Access team domain; DashboardAuth
    // surfaces that surviving cross-origin redirect as Server(302). The
    // sign-in flow must not show that error: it falls through to discovery,
    // the one classifier, which names the edge (or a reachable password
    // dashboard) from the providers answer.

    @Test
    fun `redirected status probe routes to the edge browser when discovery needs interactive sign in`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            statusThrows = AuthError.Server(302),
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.error)
        assertEquals(1, auth.statusCalls)
        assertEquals(1, auth.discoveryCalls)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `connect link redirected status probe routes to the edge browser step`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            statusThrows = AuthError.Server(302),
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.applyConnectLink(
            ConnectLink(url = "https://dash.example", username = null, password = null, token = null),
        )
        vm.connectConfirmed(); advanceUntilIdle()

        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertNull(vm.state.value.error)
        assertEquals(1, auth.discoveryCalls)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `redirected status probe keeps the password step when discovery finds a password dashboard`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            statusThrows = AuthError.Server(302),
            decision = DashboardSignInDecision.Password,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

        assertEquals(SignInStep.Password, vm.state.value.step)
        assertFalse(vm.state.value.browserEdge)
        assertFalse(vm.state.value.browserOffer)
        assertNull(vm.state.value.error)
        assertEquals(1, auth.discoveryCalls)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `redirected status probe with a service token still sends it to discovery and offers the edge browser`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            statusThrows = AuthError.Server(302),
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example")
        vm.onCfClientIdChange("cf-id"); vm.onCfClientSecretChange("cf-secret")
        vm.checkUrl(); advanceUntilIdle()

        // The refused/absent-token fallback is the designed path (#124): the
        // token was applied before the probe, rides the fallback discovery,
        // and is still in force (cookie cleared only) at the edge step.
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertNull(vm.state.value.error)
        assertEquals(
            CloudflareAccessToken.of("https://dash.example", "cf-id", "cf-secret"),
            auth.discoveryAccessToken,
        )
        assertEquals(
            CloudflareAccessToken.of("https://dash.example", "cf-id", "cf-secret"),
            CloudflareAccessHolder.current,
        )
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `a service token that passes the status probe never reaches the edge browser`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = true)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example")
        vm.onCfClientIdChange("cf-id"); vm.onCfClientSecretChange("cf-secret")
        vm.checkUrl(); advanceUntilIdle()

        assertEquals(SignInStep.Password, vm.state.value.step)
        assertFalse(vm.state.value.browserEdge)
        assertNull(vm.state.value.error)
        assertEquals(1, auth.statusCalls)
        assertEquals(1, auth.discoveryCalls)
        assertEquals(
            CloudflareAccessToken.of("https://dash.example", "cf-id", "cf-secret"),
            CloudflareAccessHolder.current,
        )
    }

    @Test
    fun `non-redirect status errors are unchanged and never reach discovery`() = runTest {
        for (code in listOf(500, 304)) {
            val conn = FakeConnection()
            val auth = FakeAuthSource(
                authRequired = true,
                statusThrows = AuthError.Server(code),
                decision = DashboardSignInDecision.InteractiveRequired,
            )
            val vm = SignInViewModel(conn, auth)
            vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

            assertEquals(SignInStep.Url, vm.state.value.step)
            assertFalse(vm.state.value.browserEdge)
            assertEquals("The dashboard returned an error (HTTP $code).", vm.state.value.error)
            assertEquals(0, auth.discoveryCalls)
            assertEquals(0, conn.signInCalls)
        }
    }

    @Test
    fun `edge harvest refused at the status probe again clears the cookie and says so`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            statusThrows = AuthError.Server(302),
        ).apply {
            decisionQueue += listOf(
                DashboardSignInDecision.InteractiveRequired,
                DashboardSignInDecision.InteractiveRequired,
            )
        }
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertTrue(vm.state.value.browserEdge)

        vm.signInWithEdgeBrowser(); runCurrent()
        vm.onEdgeBrowserFinished("CF_Authorization=edge-jwt")
        advanceUntilIdle()

        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertEquals("", vm.state.value.cfCookieHeader)
        assertEquals("Cloudflare sign-in did not complete. Try again.", vm.state.value.error)
        assertEquals(2, auth.discoveryCalls)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `edge sign-in opens the sheet for the dashboard url`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()

        vm.signInWithEdgeBrowser(); runCurrent()

        assertEquals("https://dash.example", vm.state.value.edgeBrowserUrl)
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `edge harvest re-runs discovery and the cookie rides the sign-in`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = true).apply {
            decisionQueue += listOf(
                DashboardSignInDecision.InteractiveRequired,
                DashboardSignInDecision.Password,
            )
        }
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertTrue(vm.state.value.browserEdge)

        vm.signInWithEdgeBrowser(); runCurrent()
        vm.onEdgeBrowserFinished(
            "hermes_session=not-the-edge; CF_Authorization=edge-jwt; CF_Authorization_001=chunk",
        )
        advanceUntilIdle()

        // Discovery past the edge now names a password dashboard; only the
        // Access pairs were kept, junk ignored, and the holder carries them.
        assertEquals(SignInStep.Password, vm.state.value.step)
        assertFalse(vm.state.value.browserEdge)
        assertNull(vm.state.value.edgeBrowserUrl)
        assertEquals(
            "CF_Authorization=edge-jwt; CF_Authorization_001=chunk",
            vm.state.value.cfCookieHeader,
        )
        assertEquals(
            "CF_Authorization=edge-jwt; CF_Authorization_001=chunk",
            CloudflareAccessHolder.current?.cfCookieHeader,
        )

        vm.onUsernameChange("owner"); vm.onPasswordChange("secret")
        vm.signInWithPassword(); advanceUntilIdle()

        assertTrue(vm.state.value.signedIn)
        assertEquals(
            "CF_Authorization=edge-jwt; CF_Authorization_001=chunk",
            conn.lastCredentials!!.cfCookieHeader,
        )
    }

    @Test
    fun `edge harvest without an authorization cookie does not sign in`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithEdgeBrowser(); runCurrent()

        vm.onEdgeBrowserFinished("hermes_session=abc; theme=dark")

        assertNull(vm.state.value.edgeBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertEquals("Cloudflare sign-in did not complete. Try again.", vm.state.value.error)
        assertEquals("", vm.state.value.cfCookieHeader)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `edge harvest still refused by the edge clears the cookie and says so`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true).apply {
            decisionQueue += listOf(
                DashboardSignInDecision.InteractiveRequired,
                DashboardSignInDecision.InteractiveRequired,
            )
        }
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithEdgeBrowser(); runCurrent()

        vm.onEdgeBrowserFinished("CF_Authorization=edge-jwt")
        advanceUntilIdle()

        assertEquals(SignInStep.Browser, vm.state.value.step)
        assertTrue(vm.state.value.browserEdge)
        assertEquals("", vm.state.value.cfCookieHeader)
        assertEquals("Cloudflare sign-in did not complete. Try again.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `cancelling the edge sheet ends the wait with the cancelled message`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithEdgeBrowser(); runCurrent()

        vm.cancelEdgeBrowserSignIn()

        assertNull(vm.state.value.edgeBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals("Browser sign-in was cancelled.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `edge sign-in times out when the sheet never finishes`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithEdgeBrowser(); advanceUntilIdle()

        assertNull(vm.state.value.edgeBrowserUrl)
        assertFalse(vm.state.value.busy)
        assertEquals("Browser sign-in timed out. Try again.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `an unavailable edge WebView keeps the old explanation`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithEdgeBrowser(); runCurrent()

        vm.onEdgeWebViewUnavailable()

        assertNull(vm.state.value.edgeBrowserUrl)
        assertEquals(
            "This dashboard asks for sign-in through its sign-in service, which Conduit cannot open yet.",
            vm.state.value.error,
        )
    }

    @Test
    fun `a stale saved edge cookie is cleared when discovery refuses it again`() = runTest {
        val store = InMemoryCredentialStore().apply {
            save(
                Credentials(
                    "https://dash.example",
                    AuthMode.Password("owner", "pw"),
                    cfCookieHeader = "CF_Authorization=stale",
                ),
            )
        }
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.InteractiveRequired,
        )
        val vm = SignInViewModel(conn, auth, store)
        assertEquals("CF_Authorization=stale", vm.state.value.cfCookieHeader)

        vm.checkUrl(); advanceUntilIdle()

        assertTrue(vm.state.value.browserEdge)
        assertEquals("", vm.state.value.cfCookieHeader)
        assertEquals("", store.load()?.cfCookieHeader)
    }

    @Test
    fun `typing another dashboard drops the held edge cookie`() {
        val store = InMemoryCredentialStore().apply {
            save(
                Credentials(
                    "https://dash.example",
                    AuthMode.Password("owner", "pw"),
                    cfCookieHeader = "CF_Authorization=jwt",
                ),
            )
        }
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(), store)
        assertEquals("CF_Authorization=jwt", vm.state.value.cfCookieHeader)

        vm.onUrlChange("https://other.example")

        assertEquals("", vm.state.value.cfCookieHeader)
    }

    @Test
    fun `no sign-in method discovery surfaces an error`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.NoSignInMethod)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Url, vm.state.value.step)
        assertEquals("This dashboard offers no sign-in Conduit can use.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `browser sign-in builds loopback authorize url and cancel ends the wait`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.Browser("self-hosted"),
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Browser, vm.state.value.step)

        vm.signInWithBrowser(); runCurrent()
        val authorizeUrl = vm.state.value.browserAuthorizeUrl
        assertTrue(vm.state.value.busy)
        assertTrue(authorizeUrl!!.contains("/auth/native/authorize"))
        val params = authorizeUrl.substringAfter("?").split("&").associate {
            val eq = it.indexOf('=')
            it.substring(0, eq) to URLDecoder.decode(it.substring(eq + 1), "UTF-8")
        }
        assertEquals("S256", params["code_challenge_method"])
        assertEquals("self-hosted", params["provider"])
        assertTrue(params["redirect_uri"]!!.startsWith("http://127.0.0.1:"))
        assertTrue(params["redirect_uri"]!!.endsWith("/callback"))
        assertTrue(params["state"]!!.isNotBlank())
        assertTrue(params["code_challenge"]!!.isNotBlank())

        vm.cancelBrowserSignIn(); runCurrent()
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.browserAuthorizeUrl)
        assertEquals("Browser sign-in was cancelled.", vm.state.value.error)
        assertEquals(0, auth.exchangeCalls)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `browser sign-in times out when no callback arrives`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.Browser(null),
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithBrowser(); advanceUntilIdle()
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.browserAuthorizeUrl)
        assertEquals("Browser sign-in timed out. Try again.", vm.state.value.error)
        assertEquals(0, conn.signInCalls)
        vm.cancelBrowserSignIn()
    }

    @Test
    fun `browser loopback callback exchanges the code and signs in with bearer tokens`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(
            authRequired = true,
            decision = DashboardSignInDecision.Browser("self-hosted"),
        )
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        vm.signInWithBrowser(); runCurrent()
        val authorizeUrl = vm.state.value.browserAuthorizeUrl!!
        val params = authorizeUrl.substringAfter("?").split("&").associate {
            val eq = it.indexOf('=')
            it.substring(0, eq) to URLDecoder.decode(it.substring(eq + 1), "UTF-8")
        }
        val redirect = URI(params["redirect_uri"]!!)
        val state = params["state"]!!

        Socket("127.0.0.1", redirect.port).use { socket ->
            socket.soTimeout = 2_000
            val request = "GET /callback?code=gateway-code&state=$state HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(StandardCharsets.US_ASCII))
            socket.getOutputStream().flush()
            val response = socket.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
            assertTrue(response.contains("200"))
        }

        repeat(100) {
            runCurrent()
            if (vm.state.value.signedIn) return@repeat
            Thread.sleep(10)
        }
        runCurrent()
        assertTrue(vm.state.value.signedIn)
        assertNull(vm.state.value.error)
        assertEquals(1, auth.exchangeCalls)
        assertEquals("gateway-code", auth.lastExchangeCode)
        assertTrue(auth.lastExchangeVerifier!!.isNotBlank())
        val mode = conn.lastCredentials!!.mode as AuthMode.Bearer
        assertEquals("access-token", mode.accessToken)
        assertEquals("self-hosted", mode.provider)
    }

    // --- public-http confirmation (issue #104) ---

    @Test
    fun `public http password sign-in sends nothing until confirmed`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = true)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("http://203.0.113.5:9119")
        vm.onUsernameChange("user"); vm.onPasswordChange("secret")

        // The probe is a connection too (it can carry a Cloudflare secret):
        // checkUrl is withheld before it, and the password sign-in is
        // withheld again before any credential is sent. No ack persists.
        vm.checkUrl(); advanceUntilIdle()
        assertEquals(0, conn.signInCalls)
        assertEquals(0, auth.statusCalls)
        assertEquals("203.0.113.5", vm.state.value.pendingInsecureHost)
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.signedIn)

        vm.onConfirmInsecure(); advanceUntilIdle()
        assertEquals(1, auth.statusCalls)
        assertEquals(SignInStep.Password, vm.state.value.step)
        assertNull(vm.state.value.pendingInsecureHost)
        assertEquals(0, conn.signInCalls)

        vm.signInWithPassword(); advanceUntilIdle()
        assertEquals(0, conn.signInCalls)
        assertEquals("203.0.113.5", vm.state.value.pendingInsecureHost)
        assertFalse(vm.state.value.signedIn)

        vm.onConfirmInsecure(); advanceUntilIdle()
        assertEquals(1, conn.signInCalls)
        assertTrue(vm.state.value.signedIn)
        assertNull(vm.state.value.pendingInsecureHost)
        assertEquals(
            Credentials("http://203.0.113.5:9119", AuthMode.Password("user", "secret")),
            conn.lastCredentials,
        )
    }

    @Test
    fun `cancelling the public http confirmation sends nothing`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = true)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("http://203.0.113.5:9119")
        vm.onUsernameChange("user"); vm.onPasswordChange("secret")

        vm.checkUrl(); advanceUntilIdle()
        assertEquals("203.0.113.5", vm.state.value.pendingInsecureHost)
        vm.onCancelInsecure()
        assertNull(vm.state.value.pendingInsecureHost)
        assertFalse(vm.state.value.busy)
        assertEquals(0, auth.statusCalls)
        assertEquals(0, conn.signInCalls)

        vm.checkUrl(); advanceUntilIdle()
        vm.onConfirmInsecure(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)

        vm.signInWithPassword(); advanceUntilIdle()
        assertEquals("203.0.113.5", vm.state.value.pendingInsecureHost)
        vm.onCancelInsecure()
        assertNull(vm.state.value.pendingInsecureHost)
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.signedIn)
        assertEquals(0, conn.signInCalls)
    }

    @Test
    fun `public http loopback connect waits for confirmation`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = false)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("http://203.0.113.5:9119")

        vm.checkUrl(); advanceUntilIdle()
        assertEquals("203.0.113.5", vm.state.value.pendingInsecureHost)
        assertEquals(0, auth.statusCalls)
        assertEquals(0, conn.signInCalls)

        vm.onConfirmInsecure(); advanceUntilIdle()
        assertTrue(vm.state.value.signedIn)
        assertNull(conn.lastCredentials!!.mode)
        assertEquals(1, conn.signInCalls)
        assertNull(vm.state.value.pendingInsecureHost)
    }

    @Test
    fun `public http token sign-in waits for confirmation`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = false)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("http://203.0.113.5:9119")

        vm.checkUrl(); advanceUntilIdle()
        vm.onConfirmInsecure(); advanceUntilIdle()
        assertEquals(SignInStep.Token, vm.state.value.step)

        vm.onTokenChange("tok")
        vm.signInWithToken(); advanceUntilIdle()
        assertEquals(0, conn.signInCalls)
        assertEquals("203.0.113.5", vm.state.value.pendingInsecureHost)

        vm.onConfirmInsecure(); advanceUntilIdle()
        assertEquals(1, conn.signInCalls)
        assertTrue(vm.state.value.signedIn)
        assertEquals(AuthMode.Token("tok"), conn.lastCredentials!!.mode)
    }

    @Test
    fun `a connect link takes nothing the form holds to another address`() {
        val vm = newVm()
        val home = ConnectLink("https://home.example", "eric", "pw", "token", "id.access", "shh")
        vm.applyConnectLink(home)
        // The same address again keeps what the link leaves out.
        vm.applyConnectLink(ConnectLink("https://home.example", null, null, null))
        val kept = vm.state.value
        assertEquals(home, ConnectLink(kept.url, kept.username, kept.password, kept.token, kept.cfClientId, kept.cfClientSecret))

        vm.applyConnectLink(ConnectLink("https://other.example", "eric", null, null))
        val moved = vm.state.value
        assertEquals("https://other.example" to "eric", moved.url to moved.username)
        assertEquals(listOf("", "", "", ""), listOf(moved.password, moved.token, moved.cfClientId, moved.cfClientSecret))
    }

    @Test
    fun `an abandoned sign-in stops and signs in to nothing`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val conn = FakeConnection().apply { signInGate = gate }
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, decision = DashboardSignInDecision.Password))
        vm.applyConnectLink(ConnectLink("https://dash.example", "eric", "pw", null, "id.access", "shh"))
        vm.connectConfirmed(); advanceUntilIdle()
        assertEquals(1, conn.signInCalls)

        vm.abandon()
        gate.complete(Unit); advanceUntilIdle()
        assertFalse(vm.state.value.signedIn)
        assertNull(conn.lastCredentials)
        assertNull(CloudflareAccessHolder.current)
    }

    @Test
    fun `public http connect link sends nothing until confirmed`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = true)
        val vm = SignInViewModel(conn, auth)

        vm.applyConnectLink(
            ConnectLink(url = "http://203.0.113.7:9119", username = "nick", password = "secret", token = null),
        )
        assertEquals(0, conn.signInCalls)
        assertEquals(0, auth.statusCalls)
        assertNull(vm.state.value.pendingInsecureHost)

        // The one tap a crafted conduit://connect link hopes for.
        vm.connectConfirmed(); advanceUntilIdle()
        assertEquals(0, conn.signInCalls)
        assertEquals(0, auth.statusCalls)
        assertEquals("203.0.113.7", vm.state.value.pendingInsecureHost)
        assertFalse(vm.state.value.signedIn)

        vm.onConfirmInsecure(); advanceUntilIdle()
        assertEquals(1, auth.statusCalls)
        assertEquals(1, conn.signInCalls)
        assertTrue(vm.state.value.signedIn)
        assertEquals(
            Credentials("http://203.0.113.7:9119", AuthMode.Password("nick", "secret")),
            conn.lastCredentials,
        )
    }

    @Test
    fun `private http sign-in connects without confirmation`() = runTest {
        for (url in listOf("http://192.168.1.4:9119", "http://100.64.1.2:9119")) {
            val conn = FakeConnection()
            val auth = FakeAuthSource(authRequired = true, password = true)
            val vm = SignInViewModel(conn, auth)
            vm.onUrlChange(url)
            vm.checkUrl(); advanceUntilIdle()
            assertEquals("no confirmation expected for $url", null, vm.state.value.pendingInsecureHost)
            assertEquals(SignInStep.Password, vm.state.value.step)

            vm.onUsernameChange("user"); vm.onPasswordChange("secret")
            vm.signInWithPassword(); advanceUntilIdle()
            assertEquals(1, conn.signInCalls)
            assertTrue(vm.state.value.signedIn)
            assertNull(vm.state.value.pendingInsecureHost)
        }
    }

    @Test
    fun `https sign-in connects without confirmation`() = runTest {
        val conn = FakeConnection()
        val auth = FakeAuthSource(authRequired = true, password = true)
        val vm = SignInViewModel(conn, auth)
        vm.onUrlChange("https://dash.example")
        vm.checkUrl(); advanceUntilIdle()
        assertNull(vm.state.value.pendingInsecureHost)
        assertEquals(SignInStep.Password, vm.state.value.step)

        vm.onUsernameChange("user"); vm.onPasswordChange("secret")
        vm.signInWithPassword(); advanceUntilIdle()
        assertEquals(1, conn.signInCalls)
        assertTrue(vm.state.value.signedIn)
        assertNull(vm.state.value.pendingInsecureHost)
    }

    // --- the saved dashboard (iOS SavedDashboard / Sign Out) ---

    @Test
    fun `sign out keeps the address and username, but not the password`() {
        val store = InMemoryCredentialStore().apply {
            save(Credentials("https://dash.example", AuthMode.Password("owner", "secret")))
            clear() // Connection.signOut
        }
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(), store)

        assertEquals("https://dash.example", vm.state.value.url)
        assertEquals("owner", vm.state.value.username)
        assertEquals("", vm.state.value.password)
        assertTrue(vm.state.value.hasRememberedDashboard)
        assertNull(store.load())
    }

    @Test
    fun `sent back to sign-in still has the saved password and token to use`() {
        val store = InMemoryCredentialStore().apply {
            save(Credentials("https://dash.example", AuthMode.Password("owner", "secret")))
        }
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(), store)
        assertEquals("secret", vm.state.value.password)

        val tokenStore = InMemoryCredentialStore().apply {
            save(Credentials("https://dash.example", AuthMode.Token("tok")))
        }
        val tokenVm = SignInViewModel(FakeConnection(), FakeAuthSource(), tokenStore)
        assertEquals("tok", tokenVm.state.value.token)
    }

    @Test
    fun `remove dashboard forgets the address and username`() {
        val store = InMemoryCredentialStore().apply {
            save(Credentials("https://dash.example", AuthMode.Password("owner", "secret")))
            clear()
        }
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(), store)
        assertTrue(vm.state.value.hasRememberedDashboard)

        vm.forgetDashboard()

        assertEquals("", vm.state.value.url)
        assertEquals("", vm.state.value.username)
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.hasRememberedDashboard)
        assertNull(store.rememberedDashboard())
    }

    @Test
    fun `a dashboard just signed in to fills the next sign-in`() = runTest {
        val conn = FakeConnection()
        val store = InMemoryCredentialStore()
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, password = true), store)
        assertEquals("", vm.state.value.url)

        vm.onUrlChange("https://dash.example")
        vm.onUsernameChange("owner"); vm.onPasswordChange("secret")
        vm.checkUrl(); advanceUntilIdle()
        vm.signInWithPassword(); advanceUntilIdle()
        assertTrue(vm.state.value.signedIn)

        // Connection.signIn persisted these; the next sign-in screen reads them.
        assertEquals(
            Credentials("https://dash.example", AuthMode.Password("owner", "secret")),
            conn.lastCredentials,
        )
        InMemoryCredentialStore().apply { save(conn.lastCredentials!!) }.let { saved ->
            val next = SignInViewModel(FakeConnection(), FakeAuthSource(), saved)
            assertEquals("https://dash.example", next.state.value.url)
            assertEquals("owner", next.state.value.username)
            assertEquals("secret", next.state.value.password)
        }
    }

    // --- leaving a new-dashboard attempt for the live session (issue #149) ---

    @Test
    fun `back on the url step returns to the existing session when one is below`() {
        assertEquals(
            SignInBackAction.ReturnToExistingSession,
            signInBackAction(SignInStep.Url, canReturnToExistingSession = true),
        )
    }

    @Test
    fun `back on the url step exits the app at the root, as a fresh install should`() {
        assertEquals(
            SignInBackAction.ExitApp,
            signInBackAction(SignInStep.Url, canReturnToExistingSession = false),
        )
    }

    @Test
    fun `back on a later step goes to url entry with or without a session below`() {
        for (step in listOf(SignInStep.Password, SignInStep.Token, SignInStep.Browser)) {
            assertEquals(SignInBackAction.BackToUrl, signInBackAction(step, true))
            assertEquals(SignInBackAction.BackToUrl, signInBackAction(step, false))
        }
    }

    @Test
    fun `a new-dashboard attempt starts empty and leaves the saved sign-in untouched`() {
        val saved = Credentials("https://dash.example", AuthMode.Password("owner", "secret"))
        val store = InMemoryCredentialStore().apply { save(saved) }
        val vm = SignInViewModel(
            FakeConnection(), FakeAuthSource(), store,
            startEmptyForNewDashboard = true,
        )

        assertEquals("", vm.state.value.url)
        assertEquals("", vm.state.value.username)
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.hasRememberedDashboard)
        // Nothing was signed out or forgotten to open the attempt.
        assertEquals(saved, store.load())
        assertEquals("https://dash.example", store.rememberedDashboard()?.baseUrl)
    }

    @Test
    fun `abandoning a new-dashboard attempt relaunches onto the saved dashboard`() {
        val saved = Credentials("https://dash.example", AuthMode.Password("owner", "secret"))
        val store = InMemoryCredentialStore().apply { save(saved) }
        val attempt = SignInViewModel(
            FakeConnection(), FakeAuthSource(), store,
            startEmptyForNewDashboard = true,
        )
        attempt.onUrlChange("https://other.example")
        attempt.onUsernameChange("someone-else")

        // Force-stop and relaunch: the store still holds the first dashboard,
        // so the app resumes it and a root sign-in prefills it again.
        assertEquals(saved, store.load())
        val relaunched = SignInViewModel(FakeConnection(), FakeAuthSource(), store)
        assertEquals("https://dash.example", relaunched.state.value.url)
        assertEquals("owner", relaunched.state.value.username)
        assertEquals("secret", relaunched.state.value.password)
        assertTrue(relaunched.state.value.hasRememberedDashboard)
    }

    @Test
    fun `a fresh install has no saved dashboard to return to`() {
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(), InMemoryCredentialStore())
        assertFalse(vm.state.value.hasRememberedDashboard)
        assertEquals("", vm.state.value.url)
        assertEquals(
            SignInBackAction.ExitApp,
            signInBackAction(vm.state.value.step, canReturnToExistingSession = false),
        )
    }

    @Test
    fun `back to url from the password step keeps the typed address`() = runTest {
        val vm = SignInViewModel(FakeConnection(), FakeAuthSource(authRequired = true, password = true))
        vm.onUrlChange("https://dash.example"); vm.checkUrl(); advanceUntilIdle()
        assertEquals(SignInStep.Password, vm.state.value.step)

        vm.backToUrl()

        assertEquals(SignInStep.Url, vm.state.value.step)
        assertEquals("https://dash.example", vm.state.value.url)
        assertNull(vm.state.value.error)
    }

    // --- helpers ---

    private fun newVm() = SignInViewModel(FakeConnection(), FakeAuthSource())

    // --- Cloudflare Access service token ---

    @Test
    fun `the probe sends the typed cloudflare access token`() = runTest {
        val conn = FakeConnection()
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, password = true))
        vm.onUrlChange("https://dash.example")
        vm.onCfClientIdChange("cf-id"); vm.onCfClientSecretChange("cf-secret")

        vm.checkUrl(); advanceUntilIdle()

        assertEquals(
            CloudflareAccessToken.of("https://dash.example", "cf-id", "cf-secret"),
            CloudflareAccessHolder.current,
        )
    }

    @Test
    fun `connect passes the token into credentials`() = runTest {
        val conn = FakeConnection()
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = false))
        vm.onUrlChange("https://dash.example")
        vm.onCfClientIdChange(" cf-id "); vm.onCfClientSecretChange("cf-secret")

        vm.checkUrl(); advanceUntilIdle()

        assertTrue(vm.state.value.signedIn)
        assertEquals("cf-id", conn.lastCredentials?.cfClientId)
        assertEquals("cf-secret", conn.lastCredentials?.cfClientSecret)
    }

    @Test
    fun `a failed sign-in puts the saved dashboard's token back`() = runTest {
        val store = InMemoryCredentialStore().apply {
            save(
                Credentials(
                    "https://dash.example",
                    AuthMode.Password("owner", "pw"),
                    cfClientId = "saved-id",
                    cfClientSecret = "saved-secret",
                ),
            )
        }
        val conn = FakeConnection(signInError = AuthError.BadCredentials)
        val vm = SignInViewModel(conn, FakeAuthSource(authRequired = true, password = true), store)
        vm.onCfClientIdChange("typed-id"); vm.onCfClientSecretChange("typed-secret")

        vm.signInWithPassword(); advanceUntilIdle()

        assertEquals(
            CloudflareAccessToken.of("https://dash.example", "saved-id", "saved-secret"),
            CloudflareAccessHolder.current,
        )
    }

    class FakeAuthSource(
        val authRequired: Boolean = false,
        val password: Boolean = false,
        val statusThrows: Throwable? = null,
        val decision: DashboardSignInDecision? = null,
        val exchangeThrows: Throwable? = null,
        val nativeOAuth: Boolean = true,
        val authProviders: List<String> = emptyList(),
    ) : DashboardAuthSource {
        var statusCalls = 0
        var discoveryCalls = 0
        var discoveryAccessToken: CloudflareAccessToken? = null
        var needsPasswordCalls = 0
        var exchangeCalls = 0
        var supportsNativeOAuthCalls = 0
        var supportsNativeOAuthGate: CompletableDeferred<Unit>? = null
        var lastExchangeCode: String? = null
        var lastExchangeVerifier: String? = null
        /** Decisions handed out in order before [decision]; an edge harvest re-runs discovery. */
        val decisionQueue = mutableListOf<DashboardSignInDecision>()
        override suspend fun status(baseUrl: String): JsonObject {
            statusCalls++
            statusThrows?.let { throw it }
            return buildJsonObject {
                put("auth_required", authRequired)
                put("auth_providers", JsonArray(authProviders.map(::JsonPrimitive)))
            }
        }
        override suspend fun needsPassword(baseUrl: String): Boolean {
            needsPasswordCalls++
            return password
        }
        override suspend fun discovery(baseUrl: String): DashboardSignInDecision {
            discoveryCalls++
            discoveryAccessToken = CloudflareAccessHolder.current
            return if (decisionQueue.isNotEmpty()) {
                decisionQueue.removeAt(0)
            } else {
                decision ?: if (password) {
                    DashboardSignInDecision.Password
                } else {
                    DashboardSignInDecision.SessionTokenOnly
                }
            }
        }
        override suspend fun exchangeCode(baseUrl: String, code: String, verifier: String): AuthMode.Bearer {
            exchangeCalls++
            lastExchangeCode = code
            lastExchangeVerifier = verifier
            exchangeThrows?.let { throw it }
            return AuthMode.Bearer(
                accessToken = "access-token",
                refreshToken = "refresh-token",
                expiresAt = 4_000_000_000L,
                provider = "self-hosted",
                userId = "dnny44",
            )
        }
        override suspend fun supportsNativeOAuth(baseUrl: String): Boolean {
            supportsNativeOAuthCalls++
            supportsNativeOAuthGate?.await()
            return nativeOAuth
        }
    }
}
