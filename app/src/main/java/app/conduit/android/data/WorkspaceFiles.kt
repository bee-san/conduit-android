package app.conduit.android.data

import app.conduit.android.net.DashboardHttp
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.WorkspaceEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * The Folder tab's reads and changes (iOS `WorkspaceFilesClient`, `WorkspaceFiles.swift:1-489`):
 * one root at a time, read through the host's notifier plugin
 * (`/api/plugins/conduit_push/workspace/...`, plugin 0.109+), with the file's
 * own contents read through Hermes' `/api/fs/...` routes. A listing the plugin
 * doesn't serve (an older host, or the plugin off for the profile) falls back
 * to Hermes' own `/api/fs/list`, which has names only.
 *
 * The plugin also makes, saves, renames and deletes. No change is ever sent
 * twice: one without an answer may still have been done ([isWorkspaceRefusal]).
 * Moving to another folder, uploads, copies and search stay out of this port.
 */
class WorkspaceApi(private val http: DashboardHttp) {

    /** A folder of the plugin's tree, or Hermes' own listing when the plugin can't serve it. */
    suspend fun list(root: String, path: String, profile: String, callTimeoutMs: Long? = null): WorkspaceListing {
        return try {
            val answer = http.json(
                "GET",
                "$PLUGIN_PATH/list",
                // iOS `requestPath` sorts the query's keys: path, then root.
                listOf("path" to path, "root" to root) + profileQuery(profile),
                callTimeoutMs = callTimeoutMs,
            )
            WorkspaceParse.listing(answer, path) ?: throw WorkspaceFailure(errorOf(answer) ?: tr(MALFORMED))
        } catch (e: DashboardHttpException) {
            // "Plugin not found" on a host without the workspace routes, and a
            // profile that has the plugin off: Hermes' own listing shows the
            // folder's names meanwhile (iOS `workspaceDirectoryEntries`).
            if (e.status == 400 || e.status == 404 || e.status == 405) directory(path, profile, callTimeoutMs) else throw e
        }
    }

    /** The folder's files changed lately (iOS `recent`). */
    suspend fun recent(root: String, profile: String): List<WorkspaceEntry> {
        val answer = http.json("GET", "$PLUGIN_PATH/recent", listOf("root" to root) + profileQuery(profile))
        errorOf(answer)?.let { throw WorkspaceFailure(it) }
        return WorkspaceParse.entries(answer)
    }

    /** A text file's first part, through `/api/fs/read-text` (iOS `readWorkspaceText`). */
    suspend fun readText(path: String, profile: String): WorkspaceFilePreview {
        val answer = http.json("GET", FS_READ_TEXT_PATH, listOf("path" to path) + profileQuery(profile))
        errorOf(answer)?.let { throw WorkspaceFailure(it) }
        return WorkspaceParse.preview(answer) ?: throw WorkspaceFailure(tr(MALFORMED))
    }

    /** A picture's bytes, through `/api/fs/read-data-url` (iOS `GatewayMediaDataURLResolver`). */
    suspend fun imageBytes(path: String, profile: String): ByteArray? {
        val answer = http.json("GET", FS_READ_DATA_URL_PATH, listOf("path" to path) + profileQuery(profile))
        val dataUrl = (answer["dataUrl"] as? JsonPrimitive)?.contentOrNull ?: return null
        return DataURLLimits.decodeBase64DataUrl(dataUrl)
    }

    /** All of a file's bytes, for the editor; an empty file is an empty array. */
    suspend fun fileBytes(path: String, profile: String): ByteArray {
        val answer = http.json(
            "GET", FS_READ_DATA_URL_PATH, listOf("path" to path) + profileQuery(profile),
            callTimeoutMs = CALL_TIMEOUT_MS,
        )
        val dataUrl = (answer["dataUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        // The shared decoder answers null for no bytes, which here is a valid file.
        if (DataURLLimits.isBoundedBase64DataUrl(dataUrl) && dataUrl.endsWith(",")) return ByteArray(0)
        return DataURLLimits.decodeBase64DataUrl(dataUrl) ?: throw WorkspaceFailure(tr(MALFORMED))
    }

    /** Makes a folder; the host answers 409 when the name is taken. */
    suspend fun makeFolder(root: String, folder: String, name: String, profile: String): WorkspaceEntry? =
        change("mkdir", profile, mapOf("root" to root, "path" to folder), folderAt(folder)) { put("name", name) }

    /** Makes an empty file; the host answers 409 when the name is taken. */
    suspend fun makeFile(root: String, folder: String, name: String, profile: String): WorkspaceEntry? =
        change("new-file", profile, mapOf("root" to root, "path" to folder), folderAt(folder)) {
            put("name", name)
            put("content", "")
        }

    /**
     * Replaces a file's text. The host answers 409 when its date isn't
     * [expectedModified], which is required: without it the host overwrites anything.
     */
    suspend fun save(root: String, path: String, content: String, expectedModified: Double, profile: String): WorkspaceEntry? =
        change("save", profile, mapOf("root" to root, "path" to path)) {
            put("content", content)
            put("expected_mtime", expectedModified)
        }

    /** A rename is a move within [folder], the one holding [entry]; it never replaces anything. */
    suspend fun rename(root: String, entry: WorkspaceEntry, folder: String, name: String, profile: String): WorkspaceEntry? =
        change("move", profile, mapOf("root" to root, "path" to entry.path, "to" to folder), entry) {
            put("name", name)
            put("overwrite", false)
        }

    /** Deletes a file, or a folder with everything in it. The host keeps no copy. */
    suspend fun delete(root: String, entry: WorkspaceEntry, profile: String) {
        change("delete", profile, mapOf("root" to root, "path" to entry.path), entry) {}
    }

    private fun folderAt(path: String) = WorkspaceEntry(path, path, isDirectory = true)

    /**
     * Refuses unless the host reads [entry]'s path as it is. The plugin follows
     * links, and decodes a missing "a%20b", before it changes anything, so the
     * change would land somewhere else.
     */
    private suspend fun checkPath(root: String, entry: WorkspaceEntry, profile: String) {
        val (route, query) = if (entry.isDirectory) {
            "$PLUGIN_PATH/list" to listOf("path" to entry.path, "root" to root)
        } else {
            FS_STAT_PATH to listOf("path" to entry.path)
        }
        val real = try {
            (http.json("GET", route, query + profileQuery(profile), callTimeoutMs = CALL_TIMEOUT_MS)["path"] as? JsonPrimitive)?.contentOrNull
        } catch (e: IOException) {
            if (isWorkspaceRefusal(e)) throw e
            null
        }
        if (real != entry.path) throw DashboardHttpException(400, tr(if (real == null) UNCHECKED_PATH else LINKED_PATH))
    }

    /** One change through the plugin, and the row it answers with. Anything but a clear yes throws. */
    private suspend fun change(
        action: String,
        profile: String,
        paths: Map<String, String>,
        checked: WorkspaceEntry? = null,
        fields: JsonObjectBuilder.() -> Unit,
    ): WorkspaceEntry? {
        if (!paths.values.all(WorkspacePaths::isExact)) throw DashboardHttpException(400, tr(INEXACT_PATH))
        if (checked != null) checkPath(paths.getValue("root"), checked, profile)
        val body = buildJsonObject {
            paths.forEach { (key, path) -> put(key, path) }
            fields()
        }
        val answer = http.json("POST", "$PLUGIN_PATH/$action", profileQuery(profile), body, callTimeoutMs = CALL_TIMEOUT_MS, sendOnce = true)
        if ((answer["ok"] as? JsonPrimitive)?.booleanOrNull != true) throw WorkspaceFailure(tr(MALFORMED))
        return answer["entry"]?.let(WorkspaceParse::entry)
    }

    /** Hermes' own folder listing, without sizes or dates. */
    private suspend fun directory(path: String, profile: String, callTimeoutMs: Long?): WorkspaceListing {
        val answer = http.json(
            "GET", FS_LIST_PATH, listOf("path" to path) + profileQuery(profile), callTimeoutMs = callTimeoutMs,
        )
        errorOf(answer)?.let { throw WorkspaceFailure(it) }
        return WorkspaceListing(
            path = (answer["path"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: path,
            entries = WorkspaceParse.fsEntries(answer),
        )
    }

    /** The host's own words when it refused, or null. */
    private fun errorOf(answer: JsonObject): String? =
        (answer["error"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun profileQuery(profile: String): List<Pair<String, String>> =
        if (profile.isBlank() || profile == DEFAULT_PROFILE) emptyList() else listOf("profile" to profile)

    companion object {
        /** The plugin's workspace routes (iOS `WorkspaceFilesClient.path`). */
        const val PLUGIN_PATH = "/api/plugins/conduit_push/workspace"

        /** Hermes' own routes (iOS `AppState+Workspace.swift:345-388`). */
        const val FS_LIST_PATH = "/api/fs/list"
        const val FS_STAT_PATH = "/api/fs/stat"
        const val FS_READ_TEXT_PATH = "/api/fs/read-text"
        const val FS_READ_DATA_URL_PATH = "/api/fs/read-data-url"

        /** Past the 30 s after which the plugin itself gives up on a change. */
        const val CALL_TIMEOUT_MS = 45_000L

        private const val DEFAULT_PROFILE = "default"
        private const val INEXACT_PATH = "Conduit can't change files or folders whose path starts or ends with a space."
        private const val UNCHECKED_PATH = "Conduit couldn't check this on your Hermes host, so nothing was changed. Try again."
        private const val LINKED_PATH =
            "This is a link, or its path leads somewhere else, so nothing was changed. Change it from your computer."

        /** iOS `Failure.malformed`, in the words the room files' upload uses. */
        const val MALFORMED = "The host's answer couldn't be read. Update the Conduit plugin and try again."
    }
}

/** A folder's listing as the workspace routes answer it (iOS `WorkspaceListing`). */
data class WorkspaceListing(
    val path: String,
    val entries: List<WorkspaceEntry> = emptyList(),
    /** The folder holds more than the host lists. */
    val truncated: Boolean = false,
    /** The plugin answered, so its changes are there too; Hermes' own listing has none. */
    val fromPlugin: Boolean = false,
)

/** A text file's first part, as `/api/fs/read-text` answers it (iOS `WorkspaceFilePreview`). */
data class WorkspaceFilePreview(
    /** Where Hermes says the file is; null when it didn't say. */
    val resolvedPath: String?,
    val binary: Boolean,
    val byteSize: Long,
    val language: String,
    val mimeType: String,
    val text: String,
    val truncated: Boolean,
)

/** A folder the Folder screen can open (iOS `WorkspaceRoot`). */
data class WorkspaceRootOption(
    val path: String,
    val title: String,
    /** The open chat's own folder, rather than a project's. */
    val isChat: Boolean = false,
)

/** Why the workspace routes couldn't be read: the host's own words. */
class WorkspaceFailure(message: String) : IOException(message)

/** Whether the host said no, so nothing changed. After any other failure the change may have been done. */
fun isWorkspaceRefusal(error: Throwable): Boolean =
    error is DashboardHttpException && error.status in 400..499 && error.status != 408

/**
 * Why a change failed. The plugin's own words come first: the shared messages
 * read its 403 as an expired sign-in and its 409 as a busy Hermes.
 */
fun workspaceChangeMessage(error: Throwable): String =
    (error as? DashboardHttpException)
        ?.takeIf { isWorkspaceRefusal(it) && it.status != 401 && it.detail.isNotBlank() }?.detail
        ?: dashboardErrorMessage(error)

/** Parsers for the workspace routes and Hermes' file listing. */
object WorkspaceParse {

    /** A `list` answer; null when it holds no `entries` at all (iOS `listing`). */
    fun listing(result: JsonElement, askedPath: String): WorkspaceListing? {
        val obj = result as? JsonObject ?: return null
        val rows = obj["entries"] as? JsonArray ?: return null
        return WorkspaceListing(
            path = (obj["path"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: askedPath,
            entries = rows.mapNotNull { entry(it) },
            truncated = (obj["truncated"] as? JsonPrimitive)?.booleanOrNull ?: false,
            fromPlugin = true,
        )
    }

    /** An `entries` array's rows, with sizes and dates when the plugin gives them. */
    fun entries(result: JsonElement): List<WorkspaceEntry> {
        val obj = result as? JsonObject ?: return emptyList()
        val rows = obj["entries"] as? JsonArray ?: return emptyList()
        return rows.mapNotNull { entry(it) }
    }

    /**
     * One row: its name and path are required, as iOS `WorkspaceEntry(row:)` has them.
     * Both stay as sent: "a.txt " trimmed would name another file.
     */
    fun entry(row: JsonElement): WorkspaceEntry? {
        val obj = row as? JsonObject ?: return null
        val name = text(obj["name"])?.takeIf { it.isNotBlank() } ?: return null
        val path = text(obj["path"])?.takeIf { it.isNotBlank() } ?: return null
        return WorkspaceEntry(
            name = name,
            path = path,
            isDirectory = (obj["isDirectory"] as? JsonPrimitive)?.booleanOrNull ?: false,
            size = number(obj["size"])?.toLong(),
            modified = number(obj["mtime"]),
        )
    }

    /** Hermes' own listing: names only, folders first, each kind by name (iOS `workspaceDirectoryEntries`). */
    fun fsEntries(result: JsonElement): List<WorkspaceEntry> {
        val obj = result as? JsonObject ?: return emptyList()
        val rows = obj["entries"] as? JsonArray ?: return emptyList()
        return rows.mapNotNull { entry(it) }
            .sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    /** A `read-text` answer (iOS `readWorkspaceText`), or null when it can't be read. */
    fun preview(result: JsonElement): WorkspaceFilePreview? {
        val obj = result as? JsonObject ?: return null
        return WorkspaceFilePreview(
            resolvedPath = text(obj["path"])?.takeIf { it.isNotBlank() },
            binary = (obj["binary"] as? JsonPrimitive)?.booleanOrNull ?: false,
            byteSize = number(obj["byteSize"])?.toLong() ?: 0,
            language = text(obj["language"]) ?: "text",
            mimeType = text(obj["mimeType"]) ?: "text/plain",
            text = text(obj["text"]) ?: "",
            truncated = (obj["truncated"] as? JsonPrimitive)?.booleanOrNull ?: false,
        )
    }

    private fun text(el: JsonElement?): String? = when (el) {
        null, JsonNull -> null
        is JsonPrimitive -> el.contentOrNull
        else -> null
    }

    private fun number(el: JsonElement?): Double? = (el as? JsonPrimitive)?.doubleOrNull
        ?: (el as? JsonPrimitive)?.longOrNull?.toDouble()
}
