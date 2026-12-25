package app.conduit.android.ui

import app.conduit.android.data.WorkspaceApi
import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** The plugin's workspace over an in-memory folder `/w`, with a date per write. */
internal class FakeWorkspaceHost : Dispatcher() {
    class HostedFile(val text: String, val modified: Double)

    val files = ConcurrentHashMap<String, HostedFile>()
    val folders = CopyOnWriteArrayList<String>()
    /** Links by path, followed as the host does before anything else. */
    val links = ConcurrentHashMap<String, String>()
    val gets = CopyOnWriteArrayList<String>()
    val posts = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    /** False answers as a host without the plugin. */
    @Volatile var plugin = true

    /** Takes over a POST: gets the action and what applies it, and answers in its place. */
    @Volatile var onPost: ((action: String, apply: () -> MockResponse) -> MockResponse)? = null

    /** Runs between a GET's reading and its answer, with its action. */
    @Volatile var afterGet: (action: String) -> Unit = {}

    /** Refuses every read, as a host that went away. */
    @Volatile var readsFail = false

    private var clock = 1770000000.5
    private val server = MockWebServer().also {
        it.dispatcher = this
        it.start()
    }

    val api = WorkspaceApi(DashboardHttp(server.url("/").toString().trimEnd('/'), AuthMode.Token("tok"), OkHttpClient()))

    @Synchronized
    fun put(path: String, text: String) {
        clock += 1
        files[path] = HostedFile(text, clock)
    }

    /** Where the host lands for [path]: through links, and to the decoded name when this one isn't there. */
    private fun real(path: String): String {
        links.entries.firstOrNull { path == it.key || path.startsWith(it.key + "/") }
            ?.let { return real(it.value + path.removePrefix(it.key)) }
        val decoded = URLDecoder.decode(path, "UTF-8")
        return if (path !in folders && !files.containsKey(path) && files.containsKey(decoded)) decoded else path
    }

    fun actions(): List<String> = posts.map { it.first }

    fun close() {
        runCatching { server.shutdown() }
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val url = request.requestUrl!!
        val action = url.pathSegments.last()
        if (request.method == "POST") {
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            posts += action to body
            return onPost?.invoke(action) { apply(action, body) } ?: apply(action, body)
        }
        gets += action
        return read(action, real(url.queryParameter("path").orEmpty()), "plugins" in url.pathSegments).also { afterGet(action) }
    }

    private fun read(action: String, path: String, fromPlugin: Boolean): MockResponse =
        when {
            readsFail -> refuse(500, "down")
            !plugin && fromPlugin -> refuse(404, "Plugin not found")
            action == "recent" -> answer("""{"ok":true,"entries":[]}""")
            action == "list" -> answer("""{"ok":true,"path":"$path","entries":[${rows(path)}]}""")
            action == "stat" -> files[path]?.let { answer("""{"path":"$path","size":${it.text.length},"stamp":"s"}""") }
            action == "read-text" -> files[path]?.let { answer("""{"path":"$path","byteSize":${it.text.toByteArray().size},"text":${JsonPrimitive(it.text)}}""") }
            else -> files[path]?.let {
                answer("""{"dataUrl":"data:text/plain;base64,${Base64.getEncoder().encodeToString(it.text.toByteArray())}"}""")
            }
        } ?: refuse(404, "That file is no longer there")

    private fun apply(action: String, body: JsonObject): MockResponse {
        fun text(key: String) = body.getValue(key).jsonPrimitive.content
        val path = real(text("path"))
        when (action) {
            "save" -> {
                if (files[path]?.modified != body.getValue("expected_mtime").jsonPrimitive.double) {
                    return refuse(409, "This file changed since you opened it")
                }
                put(path, text("content"))
                return done(path)
            }
            "delete" -> {
                files.keys.removeIf { it == path || it.startsWith("$path/") }
                folders.remove(path)
                return answer("""{"ok":true,"path":"$path"}""")
            }
        }
        val target = (if (action == "move") real(text("to")) else path) + "/" + text("name")
        if (files.containsKey(target) || target in folders) return refuse(409, "Something with that name is already there")
        when (action) {
            "mkdir" -> folders += target
            "new-file" -> put(target, text("content"))
            "move" -> {
                if (folders.remove(path)) folders += target
                files.keys.filter { it == path || it.startsWith("$path/") }
                    .forEach { files[target + it.removePrefix(path)] = files.remove(it)!! }
            }
        }
        return done(target)
    }

    private fun rows(folder: String): String =
        (folders + files.keys + links.keys).filter { it.substringBeforeLast('/') == folder }.sorted().joinToString(",", transform = ::row)

    private fun row(path: String): String {
        val name = path.substringAfterLast('/')
        val file = files[real(path)] ?: return """{"name":"$name","path":"$path","isDirectory":true}"""
        return """{"name":"$name","path":"$path","isDirectory":false,"size":${file.text.toByteArray().size},"mtime":${file.modified}}"""
    }

    private fun done(path: String) = answer("""{"ok":true,"entry":${row(path)}}""")

    companion object {
        fun answer(body: String): MockResponse = MockResponse().setBody(body)

        fun refuse(status: Int, detail: String): MockResponse =
            MockResponse().setResponseCode(status).setBody("""{"detail":"$detail"}""")
    }
}
