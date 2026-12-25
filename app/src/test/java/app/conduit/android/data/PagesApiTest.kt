package app.conduit.android.data

import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import app.conduit.android.net.DashboardHttpException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The plugin's Pages routes (`dashboard/api/pages.py`) and `window.hermes.storage` over them. */
class PagesApiTest {
    private val server = MockWebServer()
    private lateinit var api: PagesApi

    @Before fun setUp() {
        server.start()
        val http = DashboardHttp(server.url("/").toString(), AuthMode.Token("tok"), OkHttpClient())
        api = PagesApi(http) { listOf("profile" to "work") }
    }

    @After fun tearDown() = server.shutdown()

    private fun answer(body: String, status: Int = 200) = server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    private fun next() = server.takeRequest().let { "${it.method} ${it.path}" }

    @Test fun `the list keeps the host's order and drops a row it can't open`() = runBlocking {
        answer(
            """{"ok":true,"pages":[
            {"id":"habit-1a2b3c","title":"Habits","description":"Daily","updated_at":1797853221.8,"current":2,"version_count":2},
            {"id":"../etc","title":"Bad","current":1}]}""",
        )
        assertEquals(listOf(ConduitPage("habit-1a2b3c", "Habits", "Daily", 1797853221800, 2, versionCount = 2)), api.list())
        assertEquals("GET /api/plugins/conduit_push/pages?profile=work", next())
    }

    @Test fun `opening a page reads its newest version's HTML, or the one asked for`() = runBlocking {
        val meta = """{"page":{"id":"habit-1a2b3c","title":"Habits","current":3,"updated_at":1}}"""
        answer(meta); answer("<h1>三</h1>")
        assertEquals("<h1>三</h1>", api.open("habit-1a2b3c").html)
        next()
        assertEquals("GET /api/plugins/conduit_push/pages/habit-1a2b3c/html?v=3&profile=work", next())

        answer(meta); answer("<h1>1</h1>")
        api.open("habit-1a2b3c", version = 1)
        next()
        assertEquals("GET /api/plugins/conduit_push/pages/habit-1a2b3c/html?v=1&profile=work", next())
    }

    @Test fun `versions come newest first, without a row that has no number`() = runBlocking {
        answer(
            """{"page":{"id":"habit-1a2b3c","title":"Habits","current":2,"versions":[
            {"n":1,"created_at":1.5,"size":3,"note":null},{"n":2,"created_at":2,"note":"Added a chart"},{"size":1}]}}""",
        )
        assertEquals(
            listOf(PageVersion(2, 2000, "Added a chart"), PageVersion(1, 1500, null, bytes = 3)),
            api.versions("habit-1a2b3c"),
        )
        assertEquals("GET /api/plugins/conduit_push/pages/habit-1a2b3c?profile=work", next())
    }

    @Test fun `a version the host dropped is gone, and one too large to draw says so, without reading either`() {
        val meta = """{"page":{"id":"habit-1a2b3c","title":"Habits","current":3,"versions":[{"n":2,"size":4194305},{"n":3,"size":9}]}}"""
        answer(meta)
        val gone = assertThrows(DashboardHttpException::class.java) { runBlocking { api.open("habit-1a2b3c", version = 1) } }
        assertEquals(404, gone.status)
        answer(meta)
        val large = assertThrows(java.io.IOException::class.java) { runBlocking { api.open("habit-1a2b3c", version = 2) } }
        assertEquals("This page is too large to show here.", large.message)
        assertEquals(2, server.requestCount)
    }

    /** Stores answering from [bodies] by profile; one without a body fails. */
    private fun stores(bodies: Map<String, String>): List<PageStore> {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                bodies[request.requestUrl!!.queryParameter("profile")]?.let { MockResponse().setBody("""{"pages":[$it]}""") }
                    ?: MockResponse().setResponseCode(500).setBody("""{"detail":"Broken"}""")
        }
        val http = DashboardHttp(server.url("/").toString(), AuthMode.Token("tok"), OkHttpClient())
        return listOf("default" to null, "furina" to "Furina").map { (profile, label) ->
            PageStore(PagesApi(http) { listOf("profile" to profile) }, profile, label)
        }
    }

    private fun row(id: String, title: String, at: Int, description: String = "") =
        """{"id":"$id","title":"$title","description":"$description","updated_at":$at,"current":1}"""

    @Test fun `every bot's pages are listed newest first, the same id in two profiles as two pages`() = runBlocking {
        val own = row("habit-1a2b3c", "Habits", 200)
        val rows = stores(mapOf("default" to own, "furina" to row("habit-1a2b3c", "Habits", 300) + "," + row("trips-ccc", "Trips", 100, "By train")))
            .listPages(emptyList())
        assertEquals(listOf("furina|habit-1a2b3c", "default|habit-1a2b3c", "furina|trips-ccc"), rows.map { it.key })
        assertEquals(listOf("furina|trips-ccc"), rows.filter { it.matches("TRAIN ") }.map { it.key })
        assertEquals(2, rows.count { it.matches("furina") })
        assertEquals(3, rows.count { it.matches("  ") })

        // One that can't be read keeps what it showed.
        assertEquals(rows.map { it.key }, stores(mapOf("default" to own)).listPages(rows).map { it.key })
        val none = assertThrows(DashboardHttpException::class.java) { runBlocking { stores(emptyMap()).listPages(rows) } }
        assertEquals(500, none.status)
    }

    @Test fun `a deleted page says 404`() {
        answer("""{"detail":"No page"}""", 404)
        val error = assertThrows(DashboardHttpException::class.java) { runBlocking { api.open("habit-1a2b3c") } }
        assertEquals(404, error.status)
    }

    @Test fun `storage reads once, saves each change and answers from what it saved`() = runBlocking {
        val storage = PageStorage(api, "habit-1a2b3c")
        answer("""{"data":{"days":[1,2]}}"""); answer("{}"); answer("{}")

        assertEquals("[1,2]", storage.call("get", "days", null).toString())
        assertEquals(JsonNull, storage.call("get", "none", null))
        storage.call("set", "goal", """{"n":5}""")
        assertEquals("""{"n":5}""", storage.call("get", "goal", null).toString())
        storage.call("remove", "days", null)
        assertEquals("""["goal"]""", storage.call("keys", "", null).toString())

        assertEquals("GET /api/plugins/conduit_push/pages/habit-1a2b3c/data?profile=work", next())
        val put = server.takeRequest()
        assertEquals("PUT /api/plugins/conduit_push/pages/habit-1a2b3c/data/goal?profile=work", "${put.method} ${put.path}")
        assertEquals("""{"value":{"n":5}}""", put.body.readUtf8())
        assertEquals("DELETE /api/plugins/conduit_push/pages/habit-1a2b3c/data/days?profile=work", next())
    }

    @Test fun `an older version reads the page's data but can't change it`() = runBlocking {
        answer("""{"page":{"id":"habit-1a2b3c","title":"Habits","current":3,"updated_at":1}}"""); answer("<h1>1</h1>")
        val storage = api.open("habit-1a2b3c", version = 1).storage
        answer("""{"data":{"goal":5}}""")
        assertEquals("5", storage.call("get", "goal", null).toString())
        for (op in listOf("set", "remove")) {
            assertThrows(java.io.IOException::class.java) { runBlocking { storage.call(op, "goal", "6") } }
        }
        assertEquals(3, server.requestCount)
    }

    @Test fun `a version picked as the newest can be changed only while it still is`() = runBlocking {
        for ((current, pinned) in listOf(2 to null, 3 to 2)) {
            answer("""{"page":{"id":"habit-1a2b3c","title":"Habits","current":$current,"updated_at":1}}"""); answer("<h1>2</h1>")
            assertEquals(pinned, api.open("habit-1a2b3c", version = 2, editIfCurrent = true).version)
            next()
            assertEquals("GET /api/plugins/conduit_push/pages/habit-1a2b3c/html?v=2&profile=work", next())
        }
    }

    @Test fun `after a save with no answer the page's data is read again`() = runBlocking {
        val http = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        val storage = PageStorage(
            PagesApi(DashboardHttp(server.url("/").toString(), AuthMode.Token("tok"), http)) { emptyList() }, "habit-1a2b3c",
        )
        answer("""{"data":{"n":1}}""")
        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        answer("""{"data":{"n":2}}""")
        val heard = kotlinx.coroutines.CompletableDeferred<Boolean>()
        storage.launch("set", "n", "2") { ok, _ -> heard.complete(ok) }
        assertEquals(false, heard.await())
        assertEquals("2", storage.call("get", "n", null).toString())
    }

    @Test fun `a refused save isn't kept, and the page hears why`() = runBlocking {
        val storage = PageStorage(api, "habit-1a2b3c")
        answer("""{"data":{}}"""); answer("""{"detail":"A page keeps at most 256 KB"}""", 413)
        val heard = kotlinx.coroutines.CompletableDeferred<Pair<Boolean, String>>()
        storage.launch("set", "big", "1") { ok, json -> heard.complete(ok to json) }
        assertEquals(false, heard.await().first)
        assertTrue(heard.await().second.startsWith("\""))
        assertEquals(JsonNull, storage.call("get", "big", null))
    }

    @Test fun `a key can't leave the page's own data`() {
        for (key in listOf("..", ".", "", "a/b", "a?b", "../../pages/other", "x".repeat(129))) {
            assertThrows(key, IllegalArgumentException::class.java) {
                runBlocking { api.save("habit-1a2b3c", key, JsonPrimitive(1)) }
            }
        }
        assertEquals(0, server.requestCount)
    }
}
