package app.conduit.android.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Plan 2, task 2.2: the REST routes the session mutations live on. */
class DashboardHttpTest {

    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
        runCatching {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    @Test
    fun `patch sends the session token and the change as JSON`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"pinned":true,"revision":1}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)

        val answer = http.json(
            "PATCH",
            "/api/sessions/20261201_144719_e8aa35",
            emptyList(),
            buildJsonObject { put("pinned", true) },
        )

        val recorded = server.takeRequest()
        assertEquals("PATCH", recorded.method)
        assertEquals("/api/sessions/20261201_144719_e8aa35", recorded.path)
        assertEquals("tok", recorded.getHeader(DashboardHttp.HEADER_SESSION_TOKEN))
        assertEquals("""{"pinned":true}""", recorded.body.readUtf8())
        assertTrue(answer["pinned"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `delete carries the mutation identity in its query`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"revision":5}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)

        http.json(
            "DELETE",
            "/api/sessions/abc",
            listOf("request_id" to "r1", "expected_revision" to "4", "expected_generation" to "0"),
        )

        val recorded = server.takeRequest()
        assertEquals("DELETE", recorded.method)
        assertEquals("/api/sessions/abc?request_id=r1&expected_revision=4&expected_generation=0", recorded.path)
    }

    @Test
    fun `delete sends a JSON body when one is given and no body otherwise`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)

        http.json(
            "DELETE",
            "/api/env",
            emptyList(),
            buildJsonObject {
                put("key", "KEY")
                put("profile", "work")
            },
        )
        val withBody = server.takeRequest()
        assertEquals("DELETE", withBody.method)
        assertEquals("""{"key":"KEY","profile":"work"}""", withBody.body.readUtf8())
        assertTrue(withBody.getHeader("Content-Type")!!.startsWith("application/json"))

        http.json("DELETE", "/api/sessions/abc")
        val withoutBody = server.takeRequest()
        assertEquals("DELETE", withoutBody.method)
        assertEquals("", withoutBody.body.readUtf8())
        assertEquals(null, withoutBody.getHeader("Content-Type"))
    }

    @Test
    fun `password sign-in sends the login cookies on the route`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Set-Cookie", "session=abc; Path=/").setBody("{}"),
        )
        server.enqueue(MockResponse().setBody("""{"done":[]}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Password("user", "pass"), client)

        http.json("GET", "/api/plugins/conduit_push/chats/done", listOf("profile" to "work"))

        assertEquals("/api/auth/providers", server.takeRequest().path)
        val login = server.takeRequest()
        assertEquals("/auth/password-login", login.path)
        val route = server.takeRequest()
        assertEquals("/api/plugins/conduit_push/chats/done?profile=work", route.path)
        assertEquals("session=abc", route.getHeader("Cookie"))
    }

    @Test
    fun `a change sent once still goes out after an expired password session`() = runBlocking {
        val bodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/auth/providers" ->
                    MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")
                "/auth/password-login" -> MockResponse().setHeader("Set-Cookie", "session=s; Path=/").setBody("{}")
                else -> {
                    bodies += request.body.readUtf8()
                    if (bodies.size == 1) MockResponse().setResponseCode(401) else MockResponse().setBody("""{"ok":true}""")
                }
            }
        }
        val http = DashboardHttp(baseUrl(), AuthMode.Password("user", "pass"), client)

        http.json("POST", "/api/change", body = Json.parseToJsonElement("""{"a":1}""").jsonObject, sendOnce = true)

        assertEquals(listOf("""{"a":1}""", """{"a":1}"""), bodies.toList())
    }

    @Test
    fun `password sign-in uses the discovered non-basic provider`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"providers":[{"name":"local","supports_password":true}]}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Set-Cookie", "session=xyz; Path=/").setBody("{}"),
        )
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Password("user", "pass"), client)

        http.json("GET", "/api/status")

        assertEquals("/api/auth/providers", server.takeRequest().path)
        val login = server.takeRequest()
        assertEquals("/auth/password-login", login.path)
        val body = Json.parseToJsonElement(login.body.readUtf8()).jsonObject
        assertEquals("local", body["provider"]!!.jsonPrimitive.content)
    }

    @Test
    fun `password sign-in falls back to basic when providers returns 503`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Set-Cookie", "session=fallback; Path=/").setBody("{}"),
        )
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Password("user", "pass"), client)

        http.json("GET", "/api/status")

        assertEquals("/api/auth/providers", server.takeRequest().path)
        val login = server.takeRequest()
        val body = Json.parseToJsonElement(login.body.readUtf8()).jsonObject
        assertEquals("basic", body["provider"]!!.jsonPrimitive.content)
    }

    @Test
    fun `concurrent password requests share one login`() = runBlocking {
        val logins = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/auth/providers" ->
                    MockResponse().setBody("""{"providers":[{"name":"basic","supports_password":true}]}""")
                "/auth/password-login" -> {
                    logins.incrementAndGet()
                    Thread.sleep(40)
                    MockResponse().setHeader("Set-Cookie", "session=shared; Path=/").setBody("{}")
                }
                else -> MockResponse().setBody("""{"ok":true}""")
            }
        }
        val http = DashboardHttp(baseUrl(), AuthMode.Password("user", "pass"), client)

        val results = (1..4).map { async { http.json("GET", "/api/sessions/$it") } }.awaitAll()

        assertEquals(4, results.size)
        assertEquals(1, logins.get())
    }

    @Test
    fun `a refused write reads as Hermes's own words`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"not_found"}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)

        try {
            http.json("DELETE", "/api/sessions/gone")
            fail("expected a refusal")
        } catch (e: DashboardHttpException) {
            assertEquals(404, e.status)
            assertEquals("not_found", e.userMessage)
        }
    }

    @Test
    fun `a refusal without words says the server does not support it`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)

        try {
            http.json("GET", "/api/plugins/conduit_push/chats/done")
            fail("expected a refusal")
        } catch (e: DashboardHttpException) {
            assertEquals(
                "Your Hermes server doesn't support this yet. Update Hermes, then try again.",
                e.userMessage,
            )
        }
    }

    @Test
    fun `a sign-in refused with 502 reads as the dashboard being unreachable`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(502).setBody("Bad Gateway"))
        val http = DashboardHttp(baseUrl(), AuthMode.Password("user", "pass"), client)

        try {
            http.json("GET", "/api/plugins/conduit_push/chats/done")
            fail("expected a refusal")
        } catch (e: DashboardHttpException) {
            assertEquals(502, e.status)
            assertEquals(
                "The Hermes dashboard isn't reachable (HTTP 502). Check that it is running.",
                e.userMessage,
            )
        }
    }

    @Test
    fun `http 429 on GET honors short Retry-After and succeeds on retry`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "2")
                .setBody("Too Many Requests"),
        )
        server.enqueue(MockResponse().setBody("""{"sessions":[]}"""))
        val waited = mutableListOf<Long>()
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client, delayMs = { waited += it })

        val answer = http.json("GET", "/api/profiles/sessions")

        assertEquals(listOf(2_000L), waited)
        assertTrue(answer.containsKey("sessions"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `http 429 exceeding auto-retry surfaces retryAfterSeconds and allows recovery`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "15")
                .setBody("Too Many Requests"),
        )
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val waited = mutableListOf<Long>()
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client, delayMs = { waited += it })

        try {
            http.json("GET", "/api/profiles/sessions")
            fail("expected 429 refusal")
        } catch (e: DashboardHttpException) {
            assertEquals(429, e.status)
            assertEquals(15L, e.retryAfterSeconds)
            assertEquals("Hermes is busy right now. Try again in 15 seconds.", e.userMessage)
        }
        assertTrue(waited.isEmpty())

        val recovered = http.json("GET", "/api/profiles/sessions")
        assertTrue(recovered["ok"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `downloadFile streams a gateway file to disk signed`() = runBlocking {
        val payload = "x".repeat(300_000)
        server.enqueue(MockResponse().setBody(payload))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)
        val dest = java.nio.file.Files.createTempFile("clip", ".mp4").toFile()

        val ok = http.downloadFile(
            "/api/fs/download",
            listOf("path" to "/home/redna/clips/demo clip.mp4", "profile" to "default"),
            dest,
            maxBytes = 1024L * 1024,
        )

        assertTrue(ok)
        assertEquals(payload, dest.readText())
        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/api/fs/download", recorded.requestUrl?.encodedPath)
        assertEquals("/home/redna/clips/demo clip.mp4", recorded.requestUrl?.queryParameter("path"))
        assertEquals("default", recorded.requestUrl?.queryParameter("profile"))
        assertEquals("tok", recorded.getHeader(DashboardHttp.HEADER_SESSION_TOKEN))
        assertTrue(dest.delete())
    }

    @Test
    fun `downloadFile aborts past the bound and leaves no partial file`() = runBlocking {
        server.enqueue(MockResponse().setBody("y".repeat(10_000)))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)
        // A destination that does not exist yet, as the player passes: the
        // announced-length refusal must not create one.
        val dest = java.nio.file.Files.createTempDirectory("clip").resolve("big.mp4").toFile()

        val ok = http.downloadFile(
            "/api/fs/download",
            listOf("path" to "/home/redna/clips/big.mp4"),
            dest,
            maxBytes = 1024,
        )

        assertTrue(!ok)
        assertTrue(!dest.exists())
    }

    @Test
    fun `downloadFile past the bound without an announced length fails and leaves no file`() = runBlocking {
        server.enqueue(MockResponse().setChunkedBody("y".repeat(10_000), 1_000))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)
        val dest = java.nio.file.Files.createTempDirectory("clip").resolve("big.mp4").toFile()

        val ok = http.downloadFile("/api/fs/download", listOf("path" to "/tmp/big.mp4"), dest, maxBytes = 1024)

        assertTrue(!ok)
        assertTrue(!dest.exists())
    }

    @Test
    fun `a cancelled downloadFile stops and leaves no partial file`() = runBlocking {
        server.enqueue(MockResponse().setBody("z".repeat(4_000_000)).throttleBody(300_000, 100, java.util.concurrent.TimeUnit.MILLISECONDS))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)
        val dest = java.nio.file.Files.createTempDirectory("clip").resolve("big.mp4").toFile()

        val download = launch(Dispatchers.IO) {
            http.downloadFile("/api/fs/download", listOf("path" to "/tmp/big.mp4"), dest, maxBytes = 10_000_000)
        }
        withTimeout(5_000) { while (dest.length() == 0L) delay(5) }
        download.cancelAndJoin()

        assertTrue(!dest.exists())
    }

    @Test
    fun `cancelling a stalled downloadFile ends it at once`() = runBlocking {
        // Announces more than it sends, then keeps the connection open.
        server.enqueue(MockResponse().setBody("z".repeat(300_000)).setHeader("Content-Length", 400_000))
        val patient = client.newBuilder().readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), patient)
        val dest = java.nio.file.Files.createTempDirectory("clip").resolve("big.mp4").toFile()

        val download = launch(Dispatchers.IO) {
            http.downloadFile("/api/fs/download", listOf("path" to "/tmp/big.mp4"), dest, maxBytes = 10_000_000)
        }
        withTimeout(5_000) { while (dest.length() < 300_000L) delay(5) }
        val started = System.nanoTime()
        download.cancelAndJoin()

        assertTrue(System.nanoTime() - started < 5_000_000_000)
        assertTrue(!dest.exists())
    }

    @Test
    fun `downloadFile keeps an empty file`() = runBlocking {
        server.enqueue(MockResponse().setBody(""))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)
        val dest = java.nio.file.Files.createTempDirectory("doc").resolve("empty.txt").toFile()

        assertTrue(http.downloadFile("/api/fs/download", listOf("path" to "/tmp/empty.txt"), dest, maxBytes = 1024))
        assertTrue(dest.exists() && dest.length() == 0L)
    }

    @Test
    fun `downloadFile is false when the route refuses`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("nope"))
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), client)
        val dest = java.nio.file.Files.createTempFile("clip", ".mp4").toFile()

        val ok = http.downloadFile(
            "/api/fs/download",
            listOf("path" to "/home/redna/clips/missing.mp4"),
            dest,
            maxBytes = 1024 * 1024,
        )

        assertTrue(!ok)
        assertEquals(0L, dest.length())
        assertTrue(dest.delete())
    }

    @Test
    fun `cookie session sends the persisted cookie header`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val http = DashboardHttp(baseUrl(), AuthMode.CookieSession("session=abc; theme=dark"), client)

        http.json("GET", "/api/status")

        val recorded = server.takeRequest()
        assertEquals("session=abc; theme=dark", recorded.getHeader("Cookie"))
    }

    @Test
    fun `cookie session 401 throws without retrying a login`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        val http = DashboardHttp(baseUrl(), AuthMode.CookieSession("session=expired"), client)

        try {
            http.json("GET", "/api/status")
            fail("expected 401 refusal")
        } catch (e: DashboardHttpException) {
            assertEquals(401, e.status)
        }
        assertEquals(1, server.requestCount)
        assertEquals("/api/status", server.takeRequest().path)
    }

    @Test
    fun `cookie session set-cookie rotates the header and notifies`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Set-Cookie", "session=rotated; Path=/")
                .setBody("""{"ok":true}"""),
        )
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        var rotated: AuthMode.CookieSession? = null
        val http = DashboardHttp(
            baseUrl(),
            AuthMode.CookieSession("session=old; theme=dark"),
            client,
            onCookiesRotated = { rotated = it },
        )

        http.json("GET", "/api/status")
        http.json("GET", "/api/status")

        val updated = rotated?.cookieHeader.orEmpty()
        assertTrue(updated.contains("session=rotated"))
        assertTrue(updated.contains("theme=dark"))
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("/api/status", first.path)
        assertTrue((first.getHeader("Cookie") ?: "").contains("session=old"))
        assertTrue((second.getHeader("Cookie") ?: "").contains("session=rotated"))
    }

    @Test
    fun `cookie session ignores foreign-domain and path-scoped set-cookie`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Set-Cookie", "session=rotated; Path=/")
                .addHeader("Set-Cookie", "evil=1; Domain=evil.example; Path=/")
                .addHeader("Set-Cookie", "scoped=1; Path=/api/status")
                .setBody("""{"ok":true}"""),
        )
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        var rotated: AuthMode.CookieSession? = null
        val http = DashboardHttp(
            baseUrl(),
            AuthMode.CookieSession("session=old; theme=dark"),
            client,
            onCookiesRotated = { rotated = it },
        )

        http.json("GET", "/api/status")
        http.json("GET", "/api/status")

        val updated = rotated?.cookieHeader.orEmpty()
        assertTrue(updated.contains("session=rotated"))
        assertTrue(updated.contains("theme=dark"))
        assertFalse(updated.contains("evil"))
        assertFalse(updated.contains("scoped"))
    }

    @Test
    fun `cookie session max-age zero deletes the named cookie`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Set-Cookie", "session=gone; Max-Age=0; Path=/")
                .setBody("""{"ok":true}"""),
        )
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        var rotated: AuthMode.CookieSession? = null
        val http = DashboardHttp(
            baseUrl(),
            AuthMode.CookieSession("session=old; theme=dark"),
            client,
            onCookiesRotated = { rotated = it },
        )

        http.json("GET", "/api/status")
        http.json("GET", "/api/status")

        assertEquals("theme=dark", rotated?.cookieHeader)
        server.takeRequest()
        val second = server.takeRequest()
        assertEquals("theme=dark", second.getHeader("Cookie"))
    }

    @Test
    fun `cookie session deleted to empty reports 401 without sending an empty cookie`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Set-Cookie", "session=gone; Max-Age=0; Path=/")
                .setBody("""{"ok":true}"""),
        )
        var rotated: AuthMode.CookieSession? = null
        val http = DashboardHttp(
            baseUrl(),
            AuthMode.CookieSession("session=old"),
            client,
            onCookiesRotated = { rotated = it },
        )

        http.json("GET", "/api/status")
        assertEquals("", rotated?.cookieHeader)
        try {
            http.json("GET", "/api/status")
            fail("expected 401 refusal")
        } catch (e: DashboardHttpException) {
            assertEquals(401, e.status)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `open socket uses the latest rotated cookie header`() = runBlocking {
        val wsListener = object : WebSocketListener() {}
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    path == "/api/status" && request.getHeader("Cookie") == "session=old" ->
                        MockResponse()
                            .setHeader("Set-Cookie", "session=rotated; Path=/")
                            .setBody("""{"ok":true}""")
                    path == "/api/auth/ws-ticket" && request.getHeader("Cookie") == "session=rotated" ->
                        MockResponse()
                            .setHeader("Set-Cookie", "session=socket-rotated; Path=/")
                            .setBody("""{"ticket":"T"}""")
                    path.startsWith("/api/audio/transcribe-stream") ->
                        MockResponse().withWebSocketUpgrade(wsListener)
                    else -> MockResponse().setResponseCode(401)
                }
            }
        }
        var rotated: AuthMode.CookieSession? = null
        val http = DashboardHttp(
            baseUrl(),
            AuthMode.CookieSession("session=old"),
            client,
            onCookiesRotated = { rotated = it },
        )

        http.json("GET", "/api/status")
        val socket = http.openSocket("/api/audio/transcribe-stream", emptyList(), wsListener)

        assertEquals("session=socket-rotated", rotated?.cookieHeader)
        assertTrue(socket.close(1000, null))
    }

    @Test
    fun `stalled HTTP call aborts on coroutine cancellation and callTimeoutMs`() = runBlocking {
        val infiniteClient = client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val http = DashboardHttp(baseUrl(), AuthMode.Token("tok"), infiniteClient)

        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = launch(Dispatchers.Default) { http.json("GET", "/api/plugins/conduit_push/health/status") }
        assertEquals("/api/plugins/conduit_push/health/status", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        withTimeout(2_000L) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)

        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        withTimeout(2_000L) {
            try {
                http.json("GET", "/api/plugins/conduit_push/health/status", callTimeoutMs = 200L)
                fail("expected timeout DashboardHttpException")
            } catch (e: DashboardHttpException) {
                assertEquals(0, e.status)
            }
        }
    }
}
