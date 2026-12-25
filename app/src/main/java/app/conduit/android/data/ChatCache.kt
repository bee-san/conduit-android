package app.conduit.android.data

import app.conduit.android.proto.BotRosterParse
import app.conduit.android.proto.BotRosterSnapshot
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.MessageReaction
import app.conduit.android.proto.Parse
import app.conduit.android.proto.Role
import app.conduit.android.proto.SessionSummary
import app.conduit.android.proto.ToolStep
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Offline copy of the Chats list and the transcripts opened from it, ported
 * from iOS `OfflineChatCacheStore` (`Conduit/Services/OfflineChatCache.swift`).
 *
 * Everything lives in JSON files under the app's files directory
 * (`filesDir/chat-cache` in production), one scope for each (dashboard,
 * profile) pair — the saved Chats list (`list.json`) included, in the same
 * scope directory as its transcripts — so a cold launch or a reconnect
 * shows the last list and the last chats at once while the dashboard is
 * asked again. The copy is presentation only: a live listing or
 * `session.resume` replaces it, and [saveTranscript] refuses a snapshot
 * older than the one on disk, so a stale phone can't replace newer live
 * rows. The root used to be the (OS-evictable) cache directory; a copy
 * found at [legacyRoot] is migrated to [root] before the first read (see
 * [ChatCacheMigration]), and a failed migration keeps reading the old
 * location rather than losing chats.
 *
 * Bounded like the iOS store: at most [maxSessions] list rows and
 * [maxTranscripts] chats / [maxScopeBytes] per scope, plus [maxTotalBytes]
 * across every scope, the least recently saved chats going first. A
 * corrupt file is deleted and reads as missing.
 */
class ChatCache(
    private val root: File?,
    private val maxSessions: Int = MAX_SESSIONS,
    private val maxTranscripts: Int = MAX_TRANSCRIPTS,
    private val maxScopeBytes: Long = MAX_SCOPE_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
    /** Where an older build kept the copy (`cacheDir/chat-cache`); migrated once, on first use. */
    private val legacyRoot: File? = null,
) {

    /** The root reads and writes go to; [legacyRoot] until (unless) the migration lands it. */
    private var effectiveRoot: File? = root

    /** The one-time legacy migration runs at most once per process. */
    @Volatile
    private var migrationAttempted = false

    /**
     * Moves a legacy copy at [legacyRoot] into [root] before the first
     * read or write, on that caller's thread (the threads that already do
     * this cache's file IO). The steady state costs one flag check; the
     * first access of a cold process checks whether the legacy directory
     * still exists, and once it is gone (or was never there) that check
     * is the whole cost. A failed migration falls back to the legacy
     * root for this process and is retried on the next cold start.
     */
    @Synchronized
    private fun ensureMigrated() {
        if (migrationAttempted) return
        migrationAttempted = true
        val legacy = legacyRoot ?: return
        val current = root ?: return
        if (legacy.absolutePath == current.absolutePath) return
        effectiveRoot = if (ChatCacheMigration.migrate(legacy, current)) current else legacy
    }

    /** The Chats list as it was last shown for one (dashboard, profile) scope. */
    data class SavedList(val savedAt: Long, val sessions: List<SessionSummary>)

    /** One saved conversation with its rows. */
    data class SavedTranscript(val sessionId: String, val savedAt: Long, val messages: List<ChatMessage>)

    /** Whether there is a directory to write to (tests may pass none). */
    val enabled: Boolean get() = effectiveRoot != null

    /** Device-local chat notes kept in the same dashboard scopes as this cache. */
    val localNotes: LocalChatNoteStore by lazy { ensureMigrated(); LocalChatNoteStore(effectiveRoot) }

    /**
     * Each saved transcript's newest shown message ([SessionSubtitle]),
     * keyed by its file's absolute path, worked out once when the copy is
     * read or written: the Chats list reads these while drawing rows, so
     * a row never re-reads a file per frame (issue #150). A transcript
     * with no copy maps to null, so unopened chats are not re-stat'd on
     * every publish either; [saveTranscript] refreshes the entry.
     */
    private val latestSnippets = mutableMapOf<String, String?>()

    private val _snippetRevision = MutableStateFlow(0L)

    /**
     * Bumped whenever a saved transcript's newest message may have
     * changed (written, forgotten, wiped, trimmed away). The Chats list
     * collects this and re-derives its subtitles; no poller involved.
     */
    val snippetRevision: StateFlow<Long> = _snippetRevision.asStateFlow()

    // ------------------------------------------------------------------
    // Chats list
    // ------------------------------------------------------------------

    /** The scope's saved list, or null when nothing is saved (or it is unreadable). */
    @Synchronized
    fun loadList(dashboard: String, profile: String): SavedList? {
        ensureMigrated()
        val file = listFile(dashboard, profile) ?: return null
        val obj = readObject(file) ?: return null
        val rows = (obj["sessions"] as? JsonArray) ?: return null
        val sessions = rows.mapNotNull { decodeSession(it) }
        val savedAt = obj.long("saved_at") ?: 0L
        if (sessions.isEmpty() && rows.isNotEmpty()) return null
        return SavedList(savedAt = savedAt, sessions = sessions)
    }

    /** Saves the list shown for the scope, capped at [maxSessions] rows. */
    @Synchronized
    fun saveList(dashboard: String, profile: String, sessions: List<SessionSummary>) {
        ensureMigrated()
        val file = listFile(dashboard, profile) ?: return
        val kept = sessions.take(maxSessions)
        val json = buildJsonObject {
            put("version", FORMAT_VERSION)
            put("saved_at", clock())
            put("sessions", JsonArray(kept.map(::encodeSession)))
        }
        writeAtomically(file, json.toString())
    }

    // ------------------------------------------------------------------
    // Bots
    // ------------------------------------------------------------------

    /** The dashboard's last bot roster, or null when none is saved (or it is unreadable). */
    @Synchronized
    fun loadBots(dashboard: String): BotRosterSnapshot? {
        ensureMigrated()
        val file = botsFile(dashboard) ?: return null
        return readObject(file)?.let(BotRosterParse::roster)
    }

    /** Saves the roster Hermes sent, so a cold launch shows the bots before the socket opens. */
    @Synchronized
    fun saveBots(dashboard: String, roster: BotRosterSnapshot) {
        ensureMigrated()
        val raw = roster.raw ?: return
        writeAtomically(botsFile(dashboard) ?: return, raw.toString())
    }

    // ------------------------------------------------------------------
    // Transcripts
    // ------------------------------------------------------------------

    /** One saved conversation, or null when the scope has none (or it is unreadable). */
    @Synchronized
    fun loadTranscript(dashboard: String, profile: String, sessionId: String): SavedTranscript? {
        ensureMigrated()
        if (sessionId.isBlank()) return null
        val file = transcriptFile(dashboard, profile, sessionId) ?: return null
        val obj = readObject(file) ?: return null
        if (obj.string("session_id") != sessionId) return null
        val rows = (obj["messages"] as? JsonArray) ?: return null
        val messages = rows.mapNotNull { decodeMessage(it) }
        if (messages.isEmpty() && rows.isNotEmpty()) return null
        val transcript = SavedTranscript(sessionId, obj.long("saved_at") ?: 0L, messages)
        latestSnippets[file.absolutePath] = SessionSubtitle.fromMessages(messages)
        return transcript
    }

    /**
     * The newest shown message in this scope's saved copy of a chat, as
     * its one-line snippet (issue #150), or null when the chat was never
     * opened on this device (or its copy holds nothing to show). The
     * first ask reads the copy once; later asks are a map lookup until
     * the copy is saved, forgotten or trimmed.
     */
    @Synchronized
    fun latestSnippet(dashboard: String, profile: String, sessionId: String): String? {
        ensureMigrated()
        if (sessionId.isBlank()) return null
        val file = transcriptFile(dashboard, profile, sessionId) ?: return null
        val key = file.absolutePath
        if (latestSnippets.containsKey(key)) return latestSnippets[key]
        loadTranscript(dashboard, profile, sessionId) // remembers the snippet when a copy exists
        if (latestSnippets.containsKey(key)) return latestSnippets[key]
        latestSnippets[key] = null
        return null
    }

    /**
     * Saves a conversation's rows. Returns false when the copy on disk is
     * newer (its newest row postdates this snapshot's), so a stale phone
     * never replaces data the dashboard already brought. An unchanged copy
     * is not rewritten inside [UNCHANGED_REWRITE_MS].
     */
    @Synchronized
    fun saveTranscript(
        dashboard: String,
        profile: String,
        sessionId: String,
        messages: List<ChatMessage>,
        savedAt: Long = clock(),
    ): Boolean {
        ensureMigrated()
        if (sessionId.isBlank()) return false
        val storable = messages.filter {
            it.role != Role.Clarify && it.role != Role.InputPrompt && it.role != Role.Connection && !it.pending && it.sendFailedError == null
        }
        if (storable.isEmpty()) return false
        val file = transcriptFile(dashboard, profile, sessionId) ?: return false
        val existing = loadTranscript(dashboard, profile, sessionId)
        if (existing != null) {
            val onDisk = existing.messages.filterNot { it.id.startsWith("slash-") }.mapNotNull { it.timestamp }.maxOrNull()
            val incoming = storable.filterNot { it.id.startsWith("slash-") }.mapNotNull { it.timestamp }.maxOrNull()
            if (onDisk != null && incoming != null && onDisk > incoming + TIMESTAMP_SLACK) return false
            if (existing.messages == storable && savedAt - existing.savedAt < UNCHANGED_REWRITE_MS) return true
        }
        val json = buildJsonObject {
            put("version", FORMAT_VERSION)
            put("session_id", sessionId)
            put("saved_at", savedAt)
            put("messages", JsonArray(storable.map(::encodeMessage)))
        }
        if (!writeAtomically(file, json.toString())) {
            if (!file.isFile && latestSnippets.remove(file.absolutePath) != null) {
                _snippetRevision.value += 1
            }
            return false
        }
        latestSnippets[file.absolutePath] = SessionSubtitle.fromMessages(storable)
        trimScope(file.parentFile ?: return true, keep = file)
        trimTotal(keep = file)
        _snippetRevision.value += 1
        return true
    }

    /** Forgets one conversation's saved rows (deleted or archived from this phone). */
    @Synchronized
    fun removeTranscript(dashboard: String, profile: String, sessionId: String) {
        ensureMigrated()
        val file = transcriptFile(dashboard, profile, sessionId) ?: return
        file.delete()
        if (latestSnippets.containsKey(file.absolutePath)) {
            latestSnippets.remove(file.absolutePath)
            _snippetRevision.value += 1
        }
    }

    // ------------------------------------------------------------------
    // Wipes
    // ------------------------------------------------------------------

    /** Sign Out: nothing cached for any dashboard or profile remains, in either location. */
    @Synchronized
    fun wipeAll() {
        ensureMigrated()
        effectiveRoot?.deleteRecursively()
        // A migration that fell back (or a both-exist cleanup that could
        // not finish) must not leave the old location behind a sign-out.
        legacyRoot?.takeIf { it.absolutePath != effectiveRoot?.absolutePath }?.deleteRecursively()
        if (latestSnippets.isNotEmpty()) {
            latestSnippets.clear()
            _snippetRevision.value += 1
        }
    }

    /** Remove Dashboard: forget the address's cache, whichever profile was last shown. */
    @Synchronized
    fun wipeDashboard(dashboard: String) {
        ensureMigrated()
        val normalized = normalizeDashboard(dashboard)
        if (normalized.isEmpty()) return
        val rootDir = effectiveRoot ?: return
        val legacy = legacyRoot?.takeIf { it.absolutePath != rootDir.absolutePath }
        var forgot = false
        for (key in setOf(scopeKey(dashboard), scopeKey(normalized))) {
            val dir = File(rootDir, key)
            dir.deleteRecursively()
            legacy?.let { File(it, key).deleteRecursively() }
            val prefix = dir.absolutePath + File.separator
            if (latestSnippets.keys.removeAll { it.startsWith(prefix) }) forgot = true
        }
        if (forgot) _snippetRevision.value += 1
    }

    // ------------------------------------------------------------------
    // Files
    // ------------------------------------------------------------------

    private fun listFile(dashboard: String, profile: String): File? =
        File(scopeDirectory(dashboard, profile) ?: return null, LIST_FILE)

    private fun botsFile(dashboard: String): File? {
        val key = normalizeDashboard(dashboard).ifEmpty { return null }
        return File(File(effectiveRoot ?: return null, scopeKey(key)), BOTS_FILE)
    }

    private fun transcriptFile(dashboard: String, profile: String, sessionId: String): File? =
        File(scopeDirectory(dashboard, profile) ?: return null, "chat-" + scopeKey(sessionId) + ".json")

    private fun scopeDirectory(dashboard: String, profile: String): File? {
        val base = effectiveRoot ?: return null
        return File(File(base, scopeKey(dashboard)), scopeKey(profile))
    }

    private fun readObject(file: File): JsonObject? {
        if (!file.isFile) return null
        return try {
            Json.parseToJsonElement(file.readText()) as? JsonObject
        } catch (t: Throwable) {
            // A half-written or corrupt copy is no copy; the next live answer
            // writes a good one.
            file.delete()
            null
        }
    }

    /** Keeps the scope under its chat and byte budget, oldest file first. */
    private fun trimScope(directory: File, keep: File) {
        val files = directory.listFiles { f -> f.isFile && f.name.startsWith("chat-") }
            ?.sortedBy { it.lastModified() }
            ?: return
        var bytes = files.sumOf { it.length() }
        var count = files.size
        for (file in files) {
            if (file == keep) continue
            if (count <= maxTranscripts && bytes <= maxScopeBytes) break
            val length = file.length()
            if (file.delete()) {
                latestSnippets.remove(file.absolutePath)
                count -= 1
                bytes -= length
            }
        }
    }

    /**
     * Keeps the whole store under [maxTotalBytes] across every scope: the
     * per-scope budgets above bound one (dashboard, profile) at a time,
     * but nothing bounded how many scopes accumulated. Whole transcript
     * files go oldest-saved first — complete `.json` files only, never a
     * `.tmp` still being written, and never [keep], the file just saved.
     * Evicting a file forgets its snippet memo with it, so the Chats list
     * stops deriving a subtitle from a copy that is no longer there.
     */
    private fun trimTotal(keep: File) {
        if (maxTotalBytes <= 0L) return
        val base = effectiveRoot ?: return
        val files = base.walkTopDown().filter { it.isFile }.toList()
        var total = files.sumOf { it.length() }
        if (total <= maxTotalBytes) return
        val transcripts = files
            .filter { it.name.startsWith("chat-") && it.name.endsWith(".json") }
            .sortedBy { it.lastModified() }
        for (file in transcripts) {
            if (total <= maxTotalBytes) break
            if (file.absolutePath == keep.absolutePath) continue
            val length = file.length()
            if (file.delete()) {
                latestSnippets.remove(file.absolutePath)
                total -= length
            }
        }
    }

    // ------------------------------------------------------------------
    // JSON shapes
    // ------------------------------------------------------------------

    private fun encodeSession(s: SessionSummary): JsonObject = buildJsonObject {
        put("id", s.id)
        put("title", s.title)
        s.preview?.let { put("preview", it) }
        s.lastMessagePreview?.let { put("last_message_preview", it) }
        s.updatedAt?.let { put("updated_at", it) }
        s.profile?.let { put("profile", it) }
        put("archived", s.archived)
        put("pinned", s.pinned)
        s.model?.let { put("model", it) }
        s.source?.let { put("source", it) }
        s.lineageRootId?.let { put("lineage_root_id", it) }
        if (s.lineageIds.isNotEmpty()) put("lineage_ids", JsonArray(s.lineageIds.map(::JsonPrimitive)))
    }

    private fun decodeSession(element: kotlinx.serialization.json.JsonElement): SessionSummary? {
        val obj = element as? JsonObject ?: return null
        val id = obj.string("id")?.takeIf { it.isNotBlank() } ?: return null
        return SessionSummary(
            id = id,
            title = obj.string("title") ?: "",
            preview = obj.string("preview"),
            lastMessagePreview = obj.string("last_message_preview")?.takeIf { it.isNotBlank() },
            updatedAt = obj.double("updated_at"),
            profile = obj.string("profile")?.takeIf { it.isNotBlank() },
            archived = obj.boolean("archived") ?: false,
            pinned = obj.boolean("pinned") ?: false,
            model = obj.string("model")?.takeIf { it.isNotBlank() },
            source = obj.string("source")?.takeIf { it.isNotBlank() },
            lineageRootId = obj.string("lineage_root_id")?.takeIf { it.isNotBlank() },
            lineageIds = (obj["lineage_ids"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) },
        )
    }

    private fun encodeMessage(m: ChatMessage): JsonObject = buildJsonObject {
        put("id", m.id)
        put("role", when (m.role) {
            Role.User -> "user"
            Role.Assistant -> "assistant"
            Role.System -> "system"
            Role.Clarify -> "clarify"
            Role.InputPrompt -> "input_prompt"
            Role.Connection -> "connection"
        })
        put("text", m.text)
        // Kept so a saved row reads back as what it was: without this a
        // scheduled-job report (or a steer) loses its kind in the copy and
        // the transcript can no longer tell it from an ordinary row.
        m.displayKind?.let { put("display_kind", it) }
        m.detail?.let { put("detail", it) }
        m.reasoning?.let { put("reasoning", it) }
        m.timestamp?.let { put("timestamp", it) }
        m.rowId?.let { put("row_id", it) }
        if (m.reactions.isNotEmpty()) {
            put("reactions", JsonArray(m.reactions.map { r ->
                buildJsonObject {
                    put("emoji", r.emoji)
                    put("author", r.author)
                    r.at?.let { put("at", it) }
                }
            }))
        }
        if (m.tools.isNotEmpty()) {
            put("tools", JsonArray(m.tools.map { t ->
                buildJsonObject {
                    t.id?.let { put("id", it) }
                    put("name", t.name)
                    t.input?.let { put("input", it) }
                    t.output?.let { put("output", it) }
                    put("done", t.done)
                }
            }))
        }
        if (m.attachments.isNotEmpty()) {
            put("attachments", JsonArray(m.attachments.map { a ->
                buildJsonObject {
                    put("id", a.id)
                    put("name", a.name)
                    put("uri", a.uri)
                    put("mime", a.mimeType)
                    put("kind", a.kind.name)
                    a.byteCount?.let { put("bytes", it) }
                    a.preview?.let { put("preview", it) }
                }
            }))
        }
    }

    private fun decodeMessage(element: kotlinx.serialization.json.JsonElement): ChatMessage? {
        val obj = element as? JsonObject ?: return null
        val id = obj.string("id") ?: return null
        val role = when (obj.string("role")) {
            "user" -> Role.User
            "assistant" -> Role.Assistant
            "system" -> Role.System
            else -> return null
        }
        val reactions = (obj["reactions"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            val emoji = row.string("emoji") ?: return@mapNotNull null
            val author = row.string("author") ?: return@mapNotNull null
            MessageReaction(emoji = emoji, author = author, at = row.double("at"))
        }
        val tools = (obj["tools"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            ToolStep(
                id = row.string("id"),
                name = row.string("name") ?: return@mapNotNull null,
                input = row.string("input"),
                output = row.string("output"),
                done = row.boolean("done") ?: false,
            )
        }
        val attachments = (obj["attachments"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            val kind = runCatching { AttachmentKind.valueOf(row.string("kind").orEmpty()) }.getOrNull()
                ?: return@mapNotNull null
            Attachment(
                id = row.string("id") ?: return@mapNotNull null,
                name = row.string("name") ?: return@mapNotNull null,
                uri = row.string("uri") ?: return@mapNotNull null,
                mimeType = row.string("mime") ?: "application/octet-stream",
                kind = kind,
                byteCount = row.long("bytes"),
                preview = row.string("preview"),
            )
        }
        val storedText = obj.string("text") ?: ""
        var decodedRole = role
        var decodedText = storedText
        var decodedKind = obj.string("display_kind")?.takeIf { it.isNotBlank() }
        if (role == Role.User) {
            val stripped = Parse.stripCronJobPreamble(storedText)
            if (stripped != null) {
                // A pre-fix cache holds a cron job's whole scheduler
                // preamble in a user bubble; fold it out on the way back
                // in so the copy heals without waiting for a live resume.
                if (stripped.isBlank()) return null
                decodedRole = Role.System
                decodedText = stripped
                // The healed row is a scheduled-job report, as `Parse`
                // stamps a live one, so the display setting governs it too.
                decodedKind = ChatCronReports.DISPLAY_KIND
            }
        }
        return ChatMessage(
            id = id,
            role = decodedRole,
            text = decodedText,
            reasoning = obj.string("reasoning"),
            tools = tools,
            timestamp = obj.double("timestamp"),
            rowId = obj.long("row_id"),
            reactions = reactions,
            attachments = attachments,
            displayKind = decodedKind,
            detail = obj.string("detail"),
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val FORMAT_VERSION = 1
        const val MAX_SESSIONS = 200
        const val MAX_TRANSCRIPTS = 50
        const val MAX_SCOPE_BYTES = 4L * 1024 * 1024
        /**
         * Every scope together. Transcripts are text JSON (a scope already
         * holds at most 4 MB), so 512 MB is a safety net against years of
         * accumulated dashboards, not a limit anyone should feel: at the
         * per-scope cap it is over a hundred full scopes before the
         * oldest whole transcript is evicted.
         */
        const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
        /** A copy saved again with the same rows within this long keeps its file. */
        const val UNCHANGED_REWRITE_MS = 5 * 60 * 1000L
        /** Clock skew allowed when comparing row times. */
        const val TIMESTAMP_SLACK = 0.5

        private const val LIST_FILE = "list.json"
        private const val BOTS_FILE = "bots.json"

        internal fun normalizeDashboard(dashboard: String): String =
            dashboard.trim().trimEnd('/').lowercase()

        /** A filesystem-safe, collision-resistant name for a dashboard, profile or chat id. */
        internal fun scopeKey(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
                .joinToString("") { "%02x".format(it) }.take(32)

        internal fun writeAtomically(file: File, text: String): Boolean = try {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            runCatching {
                temp.writeText(text)
                temp.renameTo(file) || run { file.delete(); temp.renameTo(file) }
            }.getOrDefault(false).also { if (!it) temp.delete() }
        } catch (t: Throwable) {
            false
        }
    }
}

/**
 * The one-time move of the chat copy from the app cache directory
 * (`cacheDir/chat-cache`, OS-evictable) to `filesDir/chat-cache`.
 *
 * Returns true when [current] is the root to use: nothing to move, the
 * move landed, or both directories hold a copy (the new one wins and the
 * old one is deleted best-effort, so a later cold start retries the
 * cleanup). Returns false only when a legacy copy exists and could not
 * be moved intact — the caller then keeps reading the legacy location,
 * so a failed migration can never lose chats. The move is a rename when
 * the filesystem allows it (the usual case: both directories live under
 * the app's private data), else copy to a staging sibling, verify every
 * file's path and length, rename the staging tree into place, and only
 * then delete the legacy tree.
 */
object ChatCacheMigration {

    fun migrate(
        legacy: File,
        current: File,
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
    ): Boolean {
        if (!legacy.exists()) return true
        if (legacy.absolutePath == current.absolutePath) return true
        // Anything but a directory is not a shape this cache ever wrote;
        // keep reading it where it is rather than guessing.
        if (!legacy.isDirectory) return false
        if (!legacy.hasAnyFile()) return true
        if (current.exists() && !current.isDirectory) return false
        if (current.hasAnyFile()) {
            // Both hold a copy (a downgrade/upgrade bounce, a restored
            // backup): the new location's chats win.
            runCatching { legacy.deleteRecursively() }
            return true
        }
        current.parentFile?.mkdirs()
        // An empty directory at the destination would refuse the rename
        // on some filesystems; it holds nothing, so it can go.
        if (current.isDirectory) current.delete()
        if (runCatching { rename(legacy, current) }.getOrDefault(false)) return true
        return copyVerifyReplace(legacy, current, rename)
    }

    private fun copyVerifyReplace(
        legacy: File,
        current: File,
        rename: (File, File) -> Boolean,
    ): Boolean {
        val staging = File(current.parentFile ?: current, current.name + ".migrating")
        return try {
            staging.deleteRecursively()
            if (!copyTree(legacy, staging) || !sameFiles(legacy, staging)) {
                staging.deleteRecursively()
                false
            } else {
                if (current.exists()) current.delete()
                val landed = runCatching { rename(staging, current) }.getOrDefault(false)
                if (!landed) {
                    staging.deleteRecursively()
                    false
                } else {
                    // Best-effort: a leftover legacy tree is cleaned (and
                    // ignored in favour of the new one) next cold start.
                    runCatching { legacy.deleteRecursively() }
                    true
                }
            }
        } catch (t: Throwable) {
            runCatching { staging.deleteRecursively() }
            false
        }
    }

    private fun copyTree(from: File, to: File): Boolean = try {
        from.walkTopDown().forEach { source ->
            val target = File(to, source.toRelativeString(from))
            if (source.isDirectory) {
                target.mkdirs()
            } else {
                target.parentFile?.mkdirs()
                source.copyTo(target, overwrite = true)
            }
        }
        true
    } catch (t: Throwable) {
        false
    }

    /** Every file under [a] exists under [b] with the same length, and vice versa. */
    private fun sameFiles(a: File, b: File): Boolean {
        fun snapshot(dir: File): Map<String, Long> =
            dir.walkTopDown().filter { it.isFile }
                .associate { it.toRelativeString(dir) to it.length() }
        return snapshot(a) == snapshot(b)
    }

    private fun File.hasAnyFile(): Boolean =
        isFile || (isDirectory && walkTopDown().any { it.isFile })
}
