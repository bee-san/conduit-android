package app.conduit.android.data

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * On-device copy of workspace text previews (`WorkspaceApi.readText`),
 * keyed by profile + path under [root] (production:
 * `filesDir/workspace-cache`). Only text previews are kept — never
 * binaries (the host's binary answer stores nothing), never images
 * (Coil's cache owns those), and nothing is prefetched: a file enters
 * the cache when it is opened.
 *
 * Validation is against what the folder listing actually gave the
 * opener (`WorkspaceEntry.size` / `modified`, epoch seconds; Hermes' own
 * listing gives neither): a copy is stale when the listing's size
 * differs from the size recorded at fetch time — or, when the fetch-time
 * listing had no size, from the size the host served (`byteSize`) — or
 * when both listings carry a modification time and they differ. A
 * listing with neither field cannot prove a copy stale, so it hits;
 * the viewer's Refresh always re-reads. [loadAny] skips validation for
 * the offline case, where the last copy on this device is better than
 * an error (the same stance `ChatCache` takes for transcripts).
 *
 * Bounded at [maxBytes] total (64 MB: text previews are the host's
 * first-part reads, so this holds hundreds of opened files and images
 * never enter it), least recently opened first, whole files only.
 * Callers do file IO, so call from an IO dispatcher; methods are
 * synchronized like `ChatCache`'s.
 */
class WorkspaceTextCache(
    private val root: File?,
    private val maxBytes: Long = MAX_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    /** Whether there is a directory to write to (tests may pass none). */
    val enabled: Boolean get() = root != null

    /** A cached preview with the listing metadata it was fetched under. */
    private class Cached(
        val preview: WorkspaceFilePreview,
        val entrySize: Long?,
        val entryModified: Double?,
        val fetchedAt: Long,
    )

    /**
     * The cached preview for (profile, path) when it still matches the
     * listing's [entrySize] / [entryModified], else null. A stale copy
     * is kept for [loadAny]; a corrupt one is deleted.
     */
    @Synchronized
    fun load(
        profile: String,
        path: String,
        entrySize: Long? = null,
        entryModified: Double? = null,
    ): WorkspaceFilePreview? {
        val cached = readCached(profile, path) ?: return null
        if (isStale(cached, entrySize, entryModified)) return null
        touch(pathFile(profile, path))
        return cached.preview
    }

    /** The cached preview regardless of listing metadata (offline fallback), or null. */
    @Synchronized
    fun loadAny(profile: String, path: String): WorkspaceFilePreview? {
        val cached = readCached(profile, path) ?: return null
        touch(pathFile(profile, path))
        return cached.preview
    }

    /**
     * Keeps [preview] as the copy for (profile, path), fetched under a
     * listing that reported [entrySize] / [entryModified]. Binary
     * previews and previews larger than the whole budget are not kept.
     */
    @Synchronized
    fun store(
        profile: String,
        path: String,
        preview: WorkspaceFilePreview,
        entrySize: Long? = null,
        entryModified: Double? = null,
    ): Boolean {
        if (path.isBlank() || preview.binary) return false
        val file = pathFile(profile, path) ?: return false
        val json = buildJsonObject {
            put("version", FORMAT_VERSION)
            put("profile", profile)
            put("path", path)
            put("fetched_at", clock())
            entrySize?.let { put("entry_size", it) }
            entryModified?.let { put("entry_modified", it) }
            put("preview", buildJsonObject {
                preview.resolvedPath?.let { put("resolved_path", it) }
                put("binary", preview.binary)
                put("byte_size", preview.byteSize)
                put("language", preview.language)
                put("mime_type", preview.mimeType)
                put("text", preview.text)
                put("truncated", preview.truncated)
            })
        }
        val bytes = json.toString().toByteArray()
        if (bytes.size.toLong() > maxBytes) return false
        if (!writeAtomically(file, bytes)) return false
        touch(file)
        trim(keep = file)
        return true
    }

    /** Forgets the cached preview for (profile, path). */
    @Synchronized
    fun remove(profile: String, path: String) {
        pathFile(profile, path)?.delete()
    }

    /** Forgets every cached preview in [folder], at any depth. */
    @Synchronized
    fun removeUnder(profile: String, folder: String) {
        root?.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { file ->
            val copy = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull()
            val path = copy?.string("path") ?: return@forEach
            if (copy.string("profile") == profile && WorkspacePaths.isIn(path, folder)) file.delete()
        }
    }

    private fun isStale(cached: Cached, entrySize: Long?, entryModified: Double?): Boolean {
        if (entrySize != null) {
            val recorded = cached.entrySize ?: cached.preview.byteSize
            if (entrySize != recorded) return true
        }
        if (entryModified != null && cached.entryModified != null &&
            entryModified != cached.entryModified
        ) {
            return true
        }
        return false
    }

    private fun readCached(profile: String, path: String): Cached? {
        val file = pathFile(profile, path) ?: return null
        if (!file.isFile) return null
        val obj = try {
            Json.parseToJsonElement(file.readText()) as? JsonObject
        } catch (t: Throwable) {
            null
        } ?: run {
            file.delete()
            return null
        }
        if (obj.string("profile") != profile || obj.string("path") != path) {
            file.delete()
            return null
        }
        val raw = obj["preview"] as? JsonObject ?: run {
            file.delete()
            return null
        }
        val preview = WorkspaceFilePreview(
            resolvedPath = raw.string("resolved_path"),
            binary = raw.boolean("binary") ?: false,
            byteSize = raw.long("byte_size") ?: 0L,
            language = raw.string("language") ?: "text",
            mimeType = raw.string("mime_type") ?: "text/plain",
            text = raw.string("text") ?: "",
            truncated = raw.boolean("truncated") ?: false,
        )
        return Cached(
            preview = preview,
            entrySize = obj.long("entry_size"),
            entryModified = obj.double("entry_modified"),
            fetchedAt = obj.long("fetched_at") ?: 0L,
        )
    }

    /** Least recently opened whole files go first; [keep] (just stored) never does. */
    private fun trim(keep: File) {
        if (maxBytes <= 0L) return
        val base = root ?: return
        val files = base.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBytes) break
            if (file.absolutePath == keep.absolutePath) continue
            val length = file.length()
            if (file.delete()) total -= length
        }
    }

    private fun touch(file: File?) {
        // LRU bookkeeping only: a failed touch just evicts by store time.
        try {
            file?.setLastModified(clock())
        } catch (t: Throwable) {
            // Ignored, as above.
        }
    }

    private fun pathFile(profile: String, path: String): File? =
        root?.let { File(it, fileKey(profile, path) + ".json") }

    private fun writeAtomically(file: File, bytes: ByteArray): Boolean = try {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        runCatching {
            temp.writeBytes(bytes)
            temp.renameTo(file) || run { file.delete(); temp.renameTo(file) }
        }.getOrDefault(false).also { if (!it) temp.delete() }
    } catch (t: Throwable) {
        false
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val FORMAT_VERSION = 1

        /** Hundreds of text previews; images and binaries never enter this store. */
        const val MAX_BYTES = 64L * 1024 * 1024

        /** A filesystem-safe, collision-resistant name for a (profile, path) pair. */
        fun fileKey(profile: String, path: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest((profile + "\n" + path).toByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }
    }
}
