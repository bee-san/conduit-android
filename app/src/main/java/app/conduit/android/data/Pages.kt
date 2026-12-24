package app.conduit.android.data

import app.conduit.android.net.DashboardHttp
import app.conduit.android.net.DashboardHttpException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** An HTML page Hermes published with `conduit_page_publish` (the plugin's `page_store.py`). */
data class ConduitPage(
    val id: String,
    val title: String,
    val description: String?,
    val updatedAtMs: Long,
    /** The newest version's number. */
    val current: Int,
    /** How many versions the host still keeps. */
    val versionCount: Int = 1,
) {
    companion object {
        fun parse(raw: JsonElement?): ConduitPage? {
            val obj = raw as? JsonObject ?: return null
            fun text(name: String) = (obj[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val id = text("id")?.takeIf(PagesApi::isPageId) ?: return null
            return ConduitPage(
                id = id,
                title = text("title") ?: id,
                description = text("description"),
                updatedAtMs = (((obj["updated_at"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) * 1000).toLong(),
                current = (obj["current"] as? JsonPrimitive)?.intOrNull ?: return null,
                versionCount = (obj["version_count"] as? JsonPrimitive)?.intOrNull ?: 1,
            )
        }
    }
}

/** One version of a page the host keeps. */
data class PageVersion(val number: Int, val createdAtMs: Long, val note: String?, val bytes: Long = 0)

/** A page ready to draw: its title, one version's HTML, and what it saved. */
class OpenPage(
    val title: String,
    val html: String,
    val storage: PageStorage,
    /** The version asked for by number, which is read-only; null for the newest. */
    val version: Int? = null,
    /** The newest version's number when this was read. */
    val current: Int = version ?: 1,
    /** The versions the host keeps, newest first. */
    val versions: List<PageVersion> = emptyList(),
)

/** One profile's pages; [label] names whose they are, null for the profile in use. */
class PageStore(val api: PagesApi, val profile: String = "", val label: String? = null)

/** A page in the list with the store that keeps it, as two profiles may each keep one of the same id. */
data class ListedPage(val store: PageStore, val page: ConduitPage) {
    val key: String get() = "${store.profile}|${page.id}"

    /** Whether the list's search finds it: by title, description or whose it is (iOS `PagesListModel.matching`). */
    fun matches(query: String): Boolean =
        listOfNotNull(page.title, page.description, store.label).any { it.contains(query.trim(), ignoreCase = true) }
}

/**
 * Every store's pages, the one updated last first. A store that can't be read keeps its rows
 * from [shown]; only when none answers does this fail (iOS `PagesListModel.reload`).
 */
suspend fun List<PageStore>.listPages(shown: List<ListedPage>): List<ListedPage> = coroutineScope {
    val answers = map { store -> async { runCatching { store.api.list().map { ListedPage(store, it) } } } }.awaitAll()
    if (answers.none { it.isSuccess }) throw answers.firstOrNull()?.exceptionOrNull() ?: DashboardHttpException(0, "")
    zip(answers) { store, answer -> answer.getOrElse { shown.filter { it.store.profile == store.profile } } }
        .flatten()
        .sortedByDescending { it.page.updatedAtMs }
}

/** The notifier plugin's Pages routes (`dashboard/api/pages.py`) for one profile. */
class PagesApi(
    private val http: DashboardHttp,
    private val profileQuery: () -> List<Pair<String, String>>,
) {
    /** Every page, the one updated last first. */
    suspend fun list(): List<ConduitPage> =
        (http.json("GET", PATH, profileQuery(), callTimeoutMs = STORE_TIMEOUT_MS)["pages"] as? JsonArray
            ?: throw IOException(tr(ArtifactsApi.MALFORMED)))
            .mapNotNull(ConduitPage::parse)

    /**
     * The page's newest version, or [version] read-only: it shows the page's data but can't change it, as on iOS.
     * With [editIfCurrent], a [version] that is still the newest can be changed too.
     */
    suspend fun open(id: String, version: Int? = null, editIfCurrent: Boolean = false): OpenPage {
        val meta = meta(id)
        val page = ConduitPage.parse(meta) ?: throw IOException(tr(ArtifactsApi.MALFORMED))
        val versions = versionsOf(meta)
        val number = version ?: page.current
        val wanted = versions.firstOrNull { it.number == number }
        if (versions.isNotEmpty() && wanted == null) throw DashboardHttpException(404, "")
        if (wanted != null && wanted.bytes > HtmlPreviewDocument.maxDocumentBytes) {
            throw IOException(tr("This page is too large to show here."))
        }
        val query = listOf("v" to number.toString()) + profileQuery()
        val html = withTimeoutOrNull(STORE_TIMEOUT_MS) {
            http.bytes("${path(id)}/html", query, HtmlPreviewDocument.maxDocumentBytes.toLong())
        } ?: throw IOException(tr("Live Pages couldn't load"))
        val pinned = version.takeUnless { editIfCurrent && it == page.current }
        return OpenPage(
            page.title, html.decodeToString(), PageStorage(this, id, readOnly = pinned != null), pinned, page.current, versions,
        )
    }

    /** The versions the host keeps of the page, newest first. */
    suspend fun versions(id: String): List<PageVersion> {
        val page = meta(id)
        if (page?.get("versions") !is JsonArray) throw IOException(tr(ArtifactsApi.MALFORMED))
        return versionsOf(page)
    }

    private suspend fun meta(id: String): JsonObject? =
        http.json("GET", path(id), profileQuery(), callTimeoutMs = STORE_TIMEOUT_MS)["page"] as? JsonObject

    private fun versionsOf(page: JsonObject?): List<PageVersion> =
        (page?.get("versions") as? JsonArray).orEmpty().mapNotNull { raw ->
            val entry = raw as? JsonObject ?: return@mapNotNull null
            PageVersion(
                number = (entry["n"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null,
                createdAtMs = (((entry["created_at"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) * 1000).toLong(),
                note = (entry["note"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                bytes = (entry["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            )
        }.sortedByDescending { it.number }

    suspend fun delete(id: String) {
        http.json("DELETE", path(id), profileQuery(), callTimeoutMs = STORE_TIMEOUT_MS)
    }

    suspend fun data(id: String): JsonObject =
        http.json("GET", "${path(id)}/data", profileQuery(), callTimeoutMs = STORE_TIMEOUT_MS)["data"] as? JsonObject
            ?: throw IOException(tr(ArtifactsApi.MALFORMED))

    suspend fun save(id: String, key: String, value: JsonElement) {
        http.json(
            "PUT", dataPath(id, key), profileQuery(), buildJsonObject { put("value", value) },
            callTimeoutMs = STORE_TIMEOUT_MS,
        )
    }

    suspend fun remove(id: String, key: String) {
        http.json("DELETE", dataPath(id, key), profileQuery(), callTimeoutMs = STORE_TIMEOUT_MS)
    }

    private fun path(id: String): String {
        require(isPageId(id)) { "Not a page id" }
        return "$PATH/$id"
    }

    /** [key] comes from the page's own script, so it is checked before it joins a signed-in request's path. */
    private fun dataPath(id: String, key: String): String {
        require(DATA_KEY.matches(key)) { "A storage key is 1 to 128 letters, digits, dots, dashes or underscores" }
        return "${path(id)}/data/$key"
    }

    companion object {
        const val PATH = "/api/plugins/conduit_push/pages"

        /** How long one read, save or delete may take: saved data's calls wait in line, so a stalled one would hold up the rest. */
        const val STORE_TIMEOUT_MS = 30_000L

        // The host's own rules (`page_store.py` PAGE_ID, DATA_KEY).
        private val PAGE_ID = Regex("[a-z0-9-]{3,64}")
        private val DATA_KEY = Regex("""(?!\.{1,2}$)[A-Za-z0-9._-]{1,128}""")

        fun isPageId(id: String): Boolean = PAGE_ID.matches(id)
    }
}

/**
 * What a page keeps through `window.hermes.storage`, saved on the host. Calls
 * run one at a time in the order the page made them. They outlive the page's
 * view, so a tap just before closing it is still saved.
 */
class PageStorage(private val api: PagesApi, private val pageId: String, private val readOnly: Boolean = false) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val order = Mutex()
    private var held: JsonObject? = null

    /** Runs one call and answers with its result as JSON text, or the reason it failed as a JSON string. */
    fun launch(op: String, key: String, value: String?, answer: (ok: Boolean, json: String) -> Unit) {
        // UNDISPATCHED: the call takes its place in line before the page makes its next one.
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            val result = try {
                Result.success(call(op, key, value))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // No answer: the host may have saved it, so the next call reads again.
                if ((t as? DashboardHttpException)?.status == 0) order.withLock { held = null }
                Result.failure(t)
            }
            result.fold(
                onSuccess = { answer(true, it.toString()) },
                onFailure = { answer(false, JsonPrimitive(it.message.orEmpty()).toString()) },
            )
        }
    }

    internal suspend fun call(op: String, key: String, value: String?): JsonElement = order.withLock {
        if (readOnly && (op == "set" || op == "remove")) throw IOException("read_only")
        val data = held ?: api.data(pageId).also { held = it }
        when (op) {
            "get" -> data[key] ?: JsonNull
            "keys" -> JsonArray(data.keys.map(::JsonPrimitive))
            "set" -> {
                val json = Json.parseToJsonElement(requireNotNull(value))
                api.save(pageId, key, json)
                held = JsonObject(data + (key to json))
                JsonNull
            }
            "remove" -> {
                api.remove(pageId, key)
                held = JsonObject(data - key)
                JsonNull
            }
            else -> throw IllegalArgumentException("Unknown storage call")
        }
    }
}
