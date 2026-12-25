package app.conduit.android.data

import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.proto.WorkspaceEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** The Folder tab's routes, after iOS `WorkspaceFilesClient` and `AppState+Workspace.swift`. */
class WorkspaceApiTest {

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

    private fun api() = WorkspaceApi(
        DashboardHttp(server.url("/").toString().trimEnd('/'), AuthMode.Token("tok"), OkHttpClient()),
    )

    @Test
    fun `a listing reads the plugin's route with the root and folder`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"path":"/w","entries":[{"name":"a.md","path":"/w/a.md","size":12,"mtime":1770000000}]}""",
            ),
        )
        val listing = api().list("/w", "/w", "default")
        assertEquals("/api/plugins/conduit_push/workspace/list?path=%2Fw&root=%2Fw", server.takeRequest().path)
        assertEquals("a.md", listing.entries.single().name)
        assertEquals(12L, listing.entries.single().size)
        assertEquals(1770000000.0, listing.entries.single().modified!!, 0.0)
    }

    @Test
    fun `a host without the plugin falls back to Hermes' own listing`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Plugin not found"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"entries":[{"name":"b.txt","path":"/w/b.txt"},{"name":"src","path":"/w/src","isDirectory":true}]}""",
            ),
        )
        val listing = api().list("/w", "/w", "work")
        assertEquals("/api/plugins/conduit_push/workspace/list?path=%2Fw&root=%2Fw&profile=work", server.takeRequest().path)
        assertEquals("/api/fs/list?path=%2Fw&profile=work", server.takeRequest().path)
        assertEquals(listOf("src", "b.txt"), listing.entries.map { it.name })
    }

    @Test
    fun `a text read names the profile and keeps the host's fields`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"path":"/w/a.md","byteSize":3,"language":"markdown","text":"# a"}"""))
        val preview = api().readText("/w/a.md", "work")
        assertEquals("/api/fs/read-text?path=%2Fw%2Fa.md&profile=work", server.takeRequest().path)
        assertEquals("# a", preview.text)
        assertEquals("markdown", preview.language)
    }

    @Test
    fun `a picture is read as its data URL's bytes`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"dataUrl":"data:image/png;base64,AAEC"}"""))
        val bytes = api().imageBytes("/w/pic.png", "default")
        assertEquals("/api/fs/read-data-url?path=%2Fw%2Fpic.png", server.takeRequest().path)
        assertArrayEquals(byteArrayOf(0, 1, 2), bytes!!)
    }

    private fun answerRow() = server.enqueue(
        MockResponse().setBody("""{"ok":true,"entry":{"name":"b","path":"/w/b","isDirectory":false,"size":1,"mtime":1770000000.123456}}"""),
    )

    /** The one POST sent, as its path and its body. */
    private fun sent(): Pair<String?, JsonElement> = server.takeRequest().let {
        assertEquals("POST", it.method)
        it.path to Json.parseToJsonElement(it.body.readUtf8())
    }

    private fun json(text: String) = Json.parseToJsonElement(text)

    private val base = "/api/plugins/conduit_push/workspace"

    @Test
    fun `each change posts its own route, profile and body`() = runBlocking {
        fun answerPath(path: String) = server.enqueue(MockResponse().setBody("""{"path":"$path"}"""))
        answerPath("/w/src")
        answerRow()
        api().makeFolder("/w", "/w/src", "new", "work")
        assertEquals("$base/list?path=%2Fw%2Fsrc&root=%2Fw&profile=work", server.takeRequest().path)
        assertEquals("$base/mkdir?profile=work" to json("""{"root":"/w","path":"/w/src","name":"new"}"""), sent())
        answerPath("/w")
        answerRow()
        api().makeFile("/w", "/w", "n.md", "default")
        server.takeRequest()
        assertEquals("$base/new-file" to json("""{"root":"/w","path":"/w","name":"n.md","content":""}"""), sent())
        answerPath("/w/a")
        answerRow()
        api().rename("/w", WorkspaceEntry("a", "/w/a", isDirectory = false), "/w", "b", "work")
        assertEquals("/api/fs/stat?path=%2Fw%2Fa&profile=work", server.takeRequest().path)
        assertEquals(
            "$base/move?profile=work" to json("""{"root":"/w","path":"/w/a","to":"/w","name":"b","overwrite":false}"""), sent(),
        )
        answerPath("/w/a")
        answerRow()
        api().delete("/w", WorkspaceEntry("a", "/w/a", isDirectory = true), "work")
        assertEquals("$base/list?path=%2Fw%2Fa&root=%2Fw&profile=work", server.takeRequest().path)
        answerRow()
        assertEquals("$base/delete?profile=work" to json("""{"root":"/w","path":"/w/a"}"""), sent())
        val saved = api().save("/w", "/w/b", "x\r\n", 1770000000.123456, "work")
        val (path, body) = sent()
        assertEquals("$base/save?profile=work", path)
        assertEquals("x\r\n", body.jsonObject["content"]!!.jsonPrimitive.content)
        // The host compares dates to the millisecond.
        assertEquals(1770000000.123456, body.jsonObject["expected_mtime"]!!.jsonPrimitive.double, 0.0)
        assertEquals(1770000000.123456, saved!!.modified!!, 0.0)
    }

    @Test
    fun `a path the plugin would strip is refused before anything is sent`() = runBlocking {
        val api = api()
        val calls = listOf<suspend () -> Unit>(
            { api.delete("/w", WorkspaceEntry("a.txt ", "/w/a.txt ", false), "default") },
            { api.delete("/w ", WorkspaceEntry("a.txt", "/w /a.txt", false), "default") },
            { api.save("/w", "/w/a.txt ", "x", 1.0, "default") },
            { api.rename("/w", WorkspaceEntry("a.txt", "/w/dir /a.txt", false), "/w/dir ", "b", "default") },
            { api.makeFile("/w", "/w/dir ", "b", "default") },
            { api.makeFolder("/w", " /w/dir", "b", "default") },
        )
        calls.forEach { call ->
            val error = runCatching { call() }.exceptionOrNull()
            assertTrue(isWorkspaceRefusal(error!!))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an answer without a clear yes isn't taken as done or as refused`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"path":"/w"}"""))
        server.enqueue(MockResponse().setBody("<html>proxy</html>"))
        val error = runCatching { api().makeFolder("/w", "/w", "a", "default") }.exceptionOrNull()
        assertTrue(error is WorkspaceFailure)
        assertFalse(isWorkspaceRefusal(error!!))
    }

    private fun assertSentOnce(unclear: () -> MockResponse) = runBlocking {
        val entry = WorkspaceEntry("a", "/w/a", isDirectory = false)
        val changes = listOf<Pair<String, suspend () -> Unit>>(
            "/w" to { api().makeFolder("/w", "/w", "b", "default") },
            "/w/a" to { api().rename("/w", entry, "/w", "b", "default") },
            "/w/a" to { api().delete("/w", entry, "default") },
        )
        for ((checked, change) in changes) {
            val posts = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.method != "POST" -> MockResponse().setBody("""{"path":"$checked"}""")
                    posts.incrementAndGet() == 1 -> unclear()
                    else -> MockResponse().setResponseCode(404).setBody("""{"detail":"That file is no longer there"}""")
                }
            }
            val error = runCatching { change() }.exceptionOrNull()!!
            assertEquals(1, posts.get())
            assertFalse(isWorkspaceRefusal(error))
        }
    }

    @Test
    fun `a change answered with 408 is sent once`() = assertSentOnce { MockResponse().setResponseCode(408) }

    @Test
    fun `a change answered with 503 and Retry-After 0 is sent once`() =
        assertSentOnce { MockResponse().setResponseCode(503).setHeader("Retry-After", "0") }

    @Test
    fun `a change whose connection drops is sent once`() =
        assertSentOnce { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }

    @Test
    fun `only a 4xx is a refusal and it shows the host's own words`() {
        assertTrue(isWorkspaceRefusal(DashboardHttpException(409, "taken")))
        listOf(0, 408, 500, 502, 504).forEach { assertFalse(isWorkspaceRefusal(DashboardHttpException(it, ""))) }
        assertEquals("Holds keys", workspaceChangeMessage(DashboardHttpException(403, "Holds keys")))
        assertEquals("Already there", workspaceChangeMessage(DashboardHttpException(409, "Already there")))
    }

    @Test
    fun `an empty file reads as no bytes and a missing one fails`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"dataUrl":"data:text/plain;base64,"}"""))
        assertEquals(0, api().fileBytes("/w/empty", "default").size)
        server.enqueue(MockResponse().setBody("{}"))
        assertTrue(runCatching { api().fileBytes("/w/odd", "default") }.exceptionOrNull() is WorkspaceFailure)
    }

    @Test
    fun `only the plugin's listing offers changes`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"entries":[]}"""))
        assertTrue(api().list("/w", "/w", "default").fromPlugin)
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("""{"entries":[]}"""))
        assertFalse(api().list("/w", "/w", "default").fromPlugin)
    }
}
