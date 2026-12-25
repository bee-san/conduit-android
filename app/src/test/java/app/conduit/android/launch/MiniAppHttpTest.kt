package app.conduit.android.launch

import app.conduit.android.data.MiniAppParse
import app.conduit.android.data.MiniAppRecord
import app.conduit.android.data.MiniAppWeb
import java.io.File
import java.net.Socket
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The local web server over real loopback sockets, with the real routes and fake app plumbing. */
class MiniAppHttpTest {
    private val inst = "0123456789abcdef"
    private val record = MiniAppRecord(
        "timer",
        MiniAppParse.parse("""<!doctype html><html><head><meta name="conduit-app-id" content="timer"><meta name="conduit-app-icon" content="🍅"><meta name="theme-color" content="#c0392b"><title>Pomodoro</title></head><body><button id="go" onclick="hermes.ask('hi').then(function(t){document.getElementById('out').textContent=t;},function(e){document.getElementById('out').textContent='ERR '+e.message;})">Ask</button><p id="out"></p><script>var n=+(localStorage.getItem('n')||0)+1;localStorage.setItem('n',n);document.title='Pomodoro '+n;</script></body></html>""")!!,
        "dash", "ada", 0L, instance = inst,
    )
    private var saved: MiniAppRecord? = record
    private var insideOnly = false
    private val asked = mutableListOf<String>()
    private var whileAsking: () -> Unit = {}
    private lateinit var server: MiniAppHttp
    private var port = 0

    @Before
    fun start() {
        // The routes need the real port, so bind first on a free port, then hand it over.
        java.net.ServerSocket(0).use { port = it.localPort }
        val routes = MiniAppRoutes(
            port = port,
            lookup = { id -> saved?.takeIf { it.id == id } },
            fallbackColor = { 0xFF336699.toInt() },
            icon = { _, size, maskable -> "png:$size:$maskable".toByteArray() },
            insideOnly = { insideOnly },
            ask = { _, prompt -> asked += prompt; whileAsking(); true to "reply to $prompt" },
        )
        server = MiniAppHttp(port, routes::handle)
        assertTrue(server.start())
        assertEquals(port, server.boundPort)
    }

    @After
    fun stop() = server.stop()

    private data class Reply(val status: Int, val headers: Map<String, String>, val body: String)

    private fun send(raw: String): Reply {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().write(raw.toByteArray(Charsets.UTF_8))
            s.getOutputStream().flush()
            val text = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            val head = text.substringBefore("\r\n\r\n")
            val lines = head.split("\r\n")
            val headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            return Reply(lines.first().split(" ")[1].toInt(), headers, text.substringAfter("\r\n\r\n"))
        }
    }

    private val host get() = "timer-$inst.localhost:$port"
    private val origin get() = "http://$host"

    private fun get(path: String, host: String = this.host) = send("GET $path HTTP/1.1\r\nHost: $host\r\n\r\n")

    private fun ask(prompt: String, origin: String? = this.origin, site: String? = "same-origin", type: String = "application/json"): Reply {
        val body = """{"prompt":"$prompt"}"""
        val extra = buildString {
            origin?.let { append("Origin: $it\r\n") }
            site?.let { append("Sec-Fetch-Site: $it\r\n") }
        }
        return send("POST /api/ask HTTP/1.1\r\nHost: $host\r\n${extra}Content-Type: $type\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body")
    }

    @Test
    fun servesThePageManifestWorkerAndIcons() {
        val page = get("/")
        assertEquals(200, page.status)
        assertTrue(page.headers["content-type"]!!.startsWith("text/html"))
        assertEquals("no-cache", page.headers["cache-control"])
        assertEquals("close", page.headers["connection"])
        assertEquals("nosniff", page.headers["x-content-type-options"])
        assertTrue(page.body.contains("rel=\"manifest\""))
        assertEquals(200, get("/index.html").status)
        val manifest = get("/manifest.webmanifest")
        assertEquals("application/manifest+json", manifest.headers["content-type"])
        assertEquals("Pomodoro", Json.parseToJsonElement(manifest.body).jsonObject["name"]!!.jsonPrimitive.content)
        val sw = get("/sw.js?v=1")
        assertTrue(sw.headers["content-type"]!!.startsWith("text/javascript"))
        assertTrue(sw.body.contains("self.addEventListener('fetch'"))
        assertEquals("png:192:false", get("/icon-192.png").body)
        assertEquals("png:512:true", get("/icon-maskable-512.png").body)
        assertEquals(404, get("/nope").status)
    }

    @Test
    fun unknownHostsAreRefused() {
        assertEquals(421, get("/", host = "127.0.0.1:$port").status)
        assertEquals(421, get("/", host = "localhost:$port").status)
        assertEquals(421, get("/", host = "attacker.example:$port").status)
        assertEquals(421, get("/", host = "timer-$inst.localhost:1").status)
        assertEquals(421, send("GET / HTTP/1.1\r\n\r\n").status)
    }

    @Test
    fun aRemovedOrReplacedAppIsGone() {
        assertEquals(410, get("/", host = "timer-fedcba9876543210.localhost:$port").status)
        saved = null
        val page = get("/")
        assertEquals(410, page.status)
        assertTrue(page.body.contains("This app was removed"))
        val api = ask("hi")
        assertEquals(410, api.status)
        assertFalse(Json.parseToJsonElement(api.body).jsonObject["ok"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun askWorksOnlyFromTheAppsOwnOrigin() {
        val ok = ask("hello")
        assertEquals(200, ok.status)
        val json = Json.parseToJsonElement(ok.body).jsonObject
        assertEquals("true", json["ok"]!!.jsonPrimitive.content)
        assertEquals("reply to hello", json["text"]!!.jsonPrimitive.content)
        assertEquals(403, ask("x", origin = null).status)
        assertEquals(403, ask("x", origin = "https://evil.example").status)
        assertEquals(403, ask("x", origin = "http://other-$inst.localhost:$port").status)
        assertEquals(403, ask("x", site = "cross-site").status)
        assertEquals(415, ask("x", type = "text/plain").status)
        assertEquals(405, get("/api/ask").status)
        assertEquals(405, send("OPTIONS /api/ask HTTP/1.1\r\nHost: $host\r\nOrigin: https://evil.example\r\n\r\n").status)
        assertEquals(listOf("hello"), asked)
    }

    @Test
    fun appLockRetiresInstalledCopies() {
        insideOnly = true
        val page = get("/")
        assertEquals(423, page.status)
        assertFalse(page.body.contains("Pomodoro"))
        assertTrue(page.body.contains("localStorage.clear()"))
        assertEquals(423, get("/manifest.webmanifest").status)
        assertEquals(423, get("/icon-192.png").status)
        // The worker script is still served, so an installed copy can update and retire itself.
        assertEquals(200, get("/sw.js").status)
        val api = ask("hi")
        assertEquals(423, api.status)
        assertEquals("false", Json.parseToJsonElement(api.body).jsonObject["ok"]!!.jsonPrimitive.content)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun appLockTurnedOnDuringAnAskRetiresTheCopy() {
        // The route admitted the ask, then App Lock was turned on while the agent was answering.
        whileAsking = { insideOnly = true }
        val api = ask("hello")
        assertEquals(423, api.status)
        assertEquals("false", Json.parseToJsonElement(api.body).jsonObject["ok"]!!.jsonPrimitive.content)
    }

    @Test(timeout = 25_000)
    fun aTricklingClientIsCutOffAtTheRequestDeadline() {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 20_000
            val out = s.getOutputStream()
            // One byte a second: every read is well inside the 5 s per-read timeout.
            val sender = Thread {
                runCatching {
                    for (c in "GET / HTTP/1.1\r\nHost: $host\r\nX-Slow: " + "a".repeat(60)) {
                        out.write(c.code)
                        out.flush()
                        Thread.sleep(1_000)
                    }
                }
            }.apply { isDaemon = true; start() }
            val started = System.currentTimeMillis()
            val end = runCatching { s.getInputStream().read() }.getOrDefault(-1)
            val elapsed = System.currentTimeMillis() - started
            sender.interrupt()
            assertEquals(-1, end)
            assertTrue("closed after ${elapsed}ms", elapsed in (MiniAppHttp.REQUEST_DEADLINE_MS - 1_000)..(MiniAppHttp.REQUEST_DEADLINE_MS + 3_000))
        }
        // The server still answers normal requests.
        assertEquals(200, get("/").status)
    }

    @Test
    fun startFailsWhenAnotherAppOwnsTheIpv6Port() {
        // Free on IPv4 too: a port picked on ::1 alone can be taken on 127.0.0.1.
        val free = java.net.ServerSocket(0).use { it.localPort }
        val squatter = runCatching {
            java.net.ServerSocket().apply { bind(java.net.InetSocketAddress(java.net.InetAddress.getByName("::1"), free)) }
        }.getOrNull() ?: return // No IPv6 loopback in this environment: nothing to test.
        squatter.use {
            val p = it.localPort
            val server = MiniAppHttp(p) { MiniAppHttp.Response.text(200, "x") }
            server.ipv6Loopback = { true }
            assertFalse(server.start())
            // And the IPv4 side was released, so a later start can retry cleanly.
            java.net.ServerSocket().use { v4 -> v4.bind(java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), p)) }
        }
    }

    @Test
    fun aPhoneWithoutIpv6LoopbackStartsOnIpv4() {
        java.net.ServerSocket(0).use { probe ->
            val p = probe.localPort
            probe.close()
            val server = MiniAppHttp(p) { MiniAppHttp.Response.text(200, "x") }
            server.ipv6Loopback = { false }
            assertTrue(server.start())
            server.stop()
        }
    }

    @Test
    fun malformedAndOversizedRequestsAreRejected() {
        assertEquals(400, send("garbage\r\n\r\n").status)
        assertEquals(400, send("GET nopath HTTP/1.1\r\nHost: $host\r\n\r\n").status)
        assertEquals(400, send("POST /api/ask HTTP/1.1\r\nHost: $host\r\nTransfer-Encoding: chunked\r\n\r\n").status)
        assertEquals(413, send("POST /api/ask HTTP/1.1\r\nHost: $host\r\nContent-Length: ${MiniAppHttp.MAX_BODY + 1}\r\n\r\n").status)
        assertEquals(431, send("GET / HTTP/1.1\r\nHost: $host\r\nX-Big: ${"a".repeat(MiniAppHttp.MAX_HEAD)}\r\n\r\n").status)
    }

    @Test
    fun aSecondServerCantTakeTheSamePort() {
        val other = MiniAppHttp(port) { MiniAppHttp.Response.text(200, "x") }
        assertFalse(other.start())
    }

    /**
     * Not a check: with MINIAPP_SERVE_SECONDS=N in the environment, keeps serving a sample app
     * so a real browser can be pointed at it (install, offline, removal).
     */
    @Test
    fun serveForABrowser() {
        val seconds = System.getenv("MINIAPP_SERVE_SECONDS")?.toLongOrNull() ?: return
        val fixed = System.getenv("MINIAPP_PORT")?.toIntOrNull() ?: MiniAppWeb.PORT
        val removedFlag = File(System.getenv("MINIAPP_REMOVED_FLAG") ?: "/tmp/miniapp-removed")
        val lockedFlag = File(System.getenv("MINIAPP_LOCKED_FLAG") ?: "/tmp/miniapp-locked")
        val png = System.getenv("MINIAPP_PNG")?.let(::File)?.takeIf { it.isFile }?.readBytes()
        val routes = MiniAppRoutes(
            port = fixed,
            lookup = { id -> record.takeIf { it.id == id && !removedFlag.exists() } },
            fallbackColor = { 0xFF336699.toInt() },
            icon = { _, _, _ -> png ?: ByteArray(0) },
            insideOnly = { lockedFlag.exists() },
            ask = { _, prompt -> true to "Hermes says hi to: $prompt" },
        )
        val live = MiniAppHttp(fixed, routes::handle)
        assertTrue(live.start())
        println("MINIAPP_URL=" + MiniAppWeb.url(record, fixed))
        Thread.sleep(seconds * 1000)
        live.stop()
    }
}
