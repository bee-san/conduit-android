package app.conduit.android.net

import app.conduit.android.data.InMemoryRegistryStorage
import app.conduit.android.data.RegistryStorage
import app.conduit.android.push.RelayClient
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** Extra proxy headers: what may be sent, to which server, and what is kept (iOS `CustomHeadersTests`). */
class CustomHeadersTest {

    private val storage = InMemoryRegistryStorage()
    private val store = CustomHeaderStore { storage }

    private fun h(name: String, value: String = "v") = CustomHeader(name, value)

    @After fun tearDown() {
        CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }
        CloudflareAccessHolder.current = null
    }

    // --- the policy ---

    @Test
    fun `ordinary proxy headers are accepted`() {
        assertNull(CustomHeaderPolicy.issue(h("X-Pangolin-Key", "secret value")))
        assertNull(CustomHeaderPolicy.issue(h("  Authorization ", "Basic dXNlcjpwYXNz")))
        assertNull(CustomHeaderPolicy.issue(h("X-Key", "a\tb")))
    }

    @Test
    fun `names that aren't HTTP tokens are refused`() {
        assertEquals(CustomHeaderIssue.EmptyName, CustomHeaderPolicy.issue(h("  ")))
        // The last one is a Kelvin sign, which only looks like a K once it is lower-cased.
        for (name in listOf("X Key", "X-Key:", "X-K\u00E9y", "X-\u212Aey")) {
            assertEquals(name, CustomHeaderIssue.InvalidName, CustomHeaderPolicy.issue(h(name)))
        }
    }

    @Test
    fun `headers the transport or Conduit owns are refused`() {
        for (name in listOf("Host", "Cookie", "content-length", "Upgrade", "Sec-WebSocket-Key", "Origin", "Accept-Encoding")) {
            assertEquals(name, CustomHeaderIssue.ReservedName, CustomHeaderPolicy.issue(h(name)))
        }
    }

    @Test
    fun `a value can't smuggle in another header`() {
        for (value in listOf("a\r\nX-Evil: 1", "a\nb", "a\u0000", "a\u007F")) {
            assertEquals(CustomHeaderIssue.InvalidValue, CustomHeaderPolicy.issue(h("X-Key", value)))
        }
    }

    @Test
    fun `sendable drops invalid headers, trims names and keeps the first of a repeated one`() {
        val sendable = CustomHeaderPolicy.sendable(
            listOf(h(" X-Key ", "first"), h("x-key", "second"), h("Host", "evil"), h("X-Other", "o")),
        )
        assertEquals(listOf(h("X-Key", "first"), h("X-Other", "o")), sendable)
    }

    @Test
    fun `only an Authorization header carries a note`() {
        assertNotNull(CustomHeaderPolicy.note(h(" authorization ")))
        assertNull(CustomHeaderPolicy.note(h("Proxy-Authorization")))
    }

    @Test
    fun `a header doesn't print its value`() {
        assertFalse(h("X-Key", "hunter2").toString().contains("hunter2"))
    }

    // --- the store ---

    @Test
    fun `headers belong to the HTTPS origin and not to the path`() {
        store.setHeaders("https://Hermes.Example/dash", listOf(h("X-Key")))

        for (same in listOf("https://hermes.example", "hermes.example:443", "https://hermes.example/other/")) {
            assertEquals(same, listOf(h("X-Key")), store.headers(same))
        }
        for (other in listOf("https://hermes.example:8443", "https://evil.example", "http://hermes.example", "", "ftp://x")) {
            assertEquals(other, emptyList<CustomHeader>(), store.headers(other))
        }
    }

    @Test
    fun `a cleartext server gets none`() {
        store.setHeaders("http://192.168.1.20:9119", listOf(h("X-Key")))

        assertEquals(emptyList<CustomHeader>(), store.headers("http://192.168.1.20:9119"))
        assertNull(storage.read())
    }

    @Test
    fun `headers outlive the app and an empty list removes the server`() {
        store.setHeaders("https://keep.example", listOf(h("X-Keep")))
        store.setHeaders("https://hermes.example", listOf(h("X-Key"), h(" ", "")))

        val reopened = CustomHeaderStore { storage }
        assertEquals(listOf(h("X-Key")), reopened.headers("https://hermes.example"))
        reopened.setHeaders("https://hermes.example", emptyList())

        assertEquals("{\"https://keep.example:443\":[{\"name\":\"X-Keep\",\"value\":\"v\"}]}", storage.read())
    }

    @Test
    fun `names are saved without the spaces around them`() {
        store.setHeaders("https://hermes.example", listOf(h(" X-Key ", " v ")))

        assertEquals(listOf(h("X-Key", " v ")), store.headers("https://hermes.example"))
    }

    @Test
    fun `a request waits for a store that is still being opened`() {
        store.setHeaders("https://hermes.example", listOf(h("X-Key")))
        val opening = CountDownLatch(1)
        val opened = CountDownLatch(1)
        val slow = CustomHeaderStore {
            opening.countDown()
            opened.await(5, TimeUnit.SECONDS)
            storage
        }
        val loader = thread { slow.load() }
        assertTrue(opening.await(5, TimeUnit.SECONDS))
        assertNull(slow.saved.value)

        val request = FutureTask { slow.applying(Request.Builder().url("https://hermes.example/").build()) }
        val sender = thread { request.run() }
        assertThrows(TimeoutException::class.java) { request.get(200, TimeUnit.MILLISECONDS) }
        opened.countDown()

        assertEquals("v", request.get(5, TimeUnit.SECONDS).header("X-Key"))
        loader.join()
        sender.join()
    }

    @Test
    fun `an unreadable record counts as no headers`() {
        val broken = object : RegistryStorage {
            override fun read(): String = "not json"
            override fun write(json: String) = Unit
        }
        assertEquals(emptyList<CustomHeader>(), CustomHeaderStore { broken }.headers("https://hermes.example"))
        val locked = CustomHeaderStore { throw SecurityException("keystore") }
        assertEquals(emptyList<CustomHeader>(), locked.headers("https://hermes.example"))
    }

    @Test
    fun `removing a dashboard keeps the headers another one on the same server needs`() {
        store.setHeaders("https://hermes.example/a", listOf(h("X-Key")))

        store.forget("https://hermes.example/a", remaining = listOf("https://other.example", "https://hermes.example/b"))
        assertEquals(1, store.headers("https://hermes.example/b").size)

        store.forget("https://hermes.example/b", remaining = listOf("https://other.example"))
        assertEquals(0, store.headers("https://hermes.example/b").size)
    }

    @Test
    fun `a server sends Authorization only with a valid header of that name`() {
        store.setHeaders("https://hermes.example", listOf(h("X-Key"), h("Authorization", "a\nb")))
        assertFalse(store.sendsAuthorization("https://hermes.example"))

        store.setHeaders("https://hermes.example", listOf(h("authorization", "Basic cHJveHk6cHJveHk=")))
        assertTrue(store.sendsAuthorization("https://hermes.example"))
    }

    // --- on the wire ---

    /** The request as it leaves the app's shared client, whose two interceptors run in this order. */
    private fun sent(request: Request): Request {
        CustomHeaderStore.shared = store
        var out: Request? = null
        OkHttpClient.Builder()
            .addInterceptor(CloudflareAccessInterceptor { CloudflareAccessHolder.current })
            .addInterceptor(CustomHeadersInterceptor())
            .addInterceptor { chain ->
                out = chain.request()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("".toResponseBody()).build()
            }
            .build().newCall(request).execute().close()
        return out!!
    }

    @Test
    fun `requests and socket upgrades to the server carry its headers`() {
        store.setHeaders("https://hermes.example/dash", listOf(h("X-Proxy-Key", "k\u00E9y"), h("Bad Name")))

        for (url in listOf("https://hermes.example/dash/api/status", "wss://hermes.example/dash/api/ws?ticket=t")) {
            val out = sent(Request.Builder().url(url).build())
            assertEquals(url, "k\u00E9y", out.header("X-Proxy-Key"))
            assertEquals(url, setOf("X-Proxy-Key"), out.headers.names())
        }
    }

    @Test
    fun `other origins and cleartext requests stay clean`() {
        store.setHeaders("https://hermes.example", listOf(h("X-Proxy-Key")))

        for (url in listOf("https://hermes.example:8443/", "https://api.hermes.example/", "http://hermes.example/", "ws://hermes.example/")) {
            assertEquals(url, 0, sent(Request.Builder().url(url).build()).headers.size)
        }
    }

    @Test
    fun `what the request or Cloudflare Access already set wins`() {
        store.setHeaders(
            "https://hermes.example",
            listOf(h("authorization", "Basic proxy"), h("CF-Access-Client-Id", "mine"), h("X-Proxy-Key", "k")),
        )
        CloudflareAccessHolder.current = CloudflareAccessToken.of("https://hermes.example", "id-123", "secret-456")

        val out = sent(Request.Builder().url("https://hermes.example/").header("Authorization", "Bearer hermes").build())

        assertEquals(listOf("Bearer hermes"), out.headers("Authorization"))
        assertEquals(listOf("id-123"), out.headers("CF-Access-Client-Id"))
        assertEquals("k", out.header("X-Proxy-Key"))
    }

    @Test
    fun `the push relay never gets them`() {
        val shared = OkHttpClient.Builder().addInterceptor(CustomHeadersInterceptor()).build()

        assertEquals(1, shared.interceptors.size)
        assertEquals(0, RelayClient(shared).client.interceptors.size)
    }
}
