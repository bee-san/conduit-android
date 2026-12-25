package app.conduit.android.data

import app.conduit.android.proto.BotRosterParse
import app.conduit.android.proto.ChatMessage
import app.conduit.android.proto.Role
import app.conduit.android.proto.SessionSummary
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Plan 2, task 2.8: the offline copy of the Chats list and opened chats. */
class ChatCacheTest {

    private lateinit var root: File

    @Before fun setUp() {
        root = Files.createTempDirectory("chat-cache-test").toFile()
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun cache(
        maxSessions: Int = 200,
        maxTranscripts: Int = 50,
        maxScopeBytes: Long = 4L * 1024 * 1024,
        maxTotalBytes: Long = ChatCache.MAX_TOTAL_BYTES,
    ) = ChatCache(root, maxSessions, maxTranscripts, maxScopeBytes, maxTotalBytes = maxTotalBytes)

    private fun row(id: String, title: String = "Chat $id") = SessionSummary(
        id = id,
        title = title,
        preview = "preview",
        updatedAt = 100.0,
        profile = "default",
        archived = false,
        pinned = false,
    )

    private fun message(id: String, text: String, timestamp: Double = 1.0) = ChatMessage(
        id = id,
        role = Role.Assistant,
        text = text,
        timestamp = timestamp,
    )

    @Test
    fun `a compacted chat keeps its lineage offline`() {
        val compacted = row("tip").copy(lineageRootId = "root", lineageIds = listOf("root", "tip"))
        cache().saveList("https://one.example", "default", listOf(compacted, row("plain")))
        assertEquals(listOf(compacted, row("plain")), cache().loadList("https://one.example", "default")?.sessions)
    }

    @Test
    fun `the list is kept per dashboard and profile`() {
        val cache = cache()
        cache.saveList("https://one.example", "default", listOf(row("a")))
        cache.saveList("https://two.example", "default", listOf(row("b")))
        cache.saveList("https://one.example", "work", listOf(row("c")))

        assertEquals(listOf("a"), cache.loadList("https://one.example", "default")!!.sessions.map { it.id })
        assertEquals(listOf("b"), cache.loadList("https://two.example", "default")!!.sessions.map { it.id })
        assertEquals(listOf("c"), cache.loadList("https://one.example", "work")!!.sessions.map { it.id })
        assertNull(cache.loadList("https://three.example", "default"))
    }

    @Test
    fun `a transcript round-trips its rows`() {
        val cache = cache()
        val kept = listOf(
            message("u1", "hello", timestamp = 1.0),
            message("a1", "there", timestamp = 2.0),
        )

        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", kept))
        val loaded = cache.loadTranscript("https://one.example", "default", "s1")!!

        assertEquals(kept, loaded.messages)
        assertEquals("s1", loaded.sessionId)
        assertNull(cache.loadTranscript("https://one.example", "work", "s1"))
    }

    @Test
    fun `a corrupt file reads as missing and is removed`() {
        val cache = cache()
        cache.saveTranscript("https://one.example", "default", "s1", listOf(message("a1", "hi")))
        val file = root.walk().first { it.isFile && it.name.startsWith("chat-") }
        file.writeText("{not json")

        assertNull(cache.loadTranscript("https://one.example", "default", "s1"))
        assertFalse(file.exists())
    }

    @Test
    fun `a stale snapshot never replaces newer rows`() {
        val cache = cache()
        val newer = listOf(message("a1", "newest", timestamp = 200.0))
        val stale = listOf(message("a1", "older", timestamp = 100.0))

        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", newer))
        assertFalse(cache.saveTranscript("https://one.example", "default", "s1", stale))
        assertEquals("newest", cache.loadTranscript("https://one.example", "default", "s1")!!.messages.single().text)
    }

    @Test
    fun `the scope keeps at most its transcript count`() {
        val cache = cache(maxTranscripts = 2)
        cache.saveTranscript("https://one.example", "default", "old", listOf(message("a", "old")))
        Thread.sleep(20)
        cache.saveTranscript("https://one.example", "default", "middle", listOf(message("b", "middle")))
        Thread.sleep(20)
        cache.saveTranscript("https://one.example", "default", "new", listOf(message("c", "new")))

        assertNull(cache.loadTranscript("https://one.example", "default", "old"))
        assertTrue(cache.loadTranscript("https://one.example", "default", "middle") != null)
        assertTrue(cache.loadTranscript("https://one.example", "default", "new") != null)
    }

    @Test
    fun `the list keeps at most its row count`() {
        val cache = cache(maxSessions = 2)
        cache.saveList("https://one.example", "default", listOf(row("a"), row("b"), row("c")))

        assertEquals(listOf("a", "b"), cache.loadList("https://one.example", "default")!!.sessions.map { it.id })
    }

    @Test
    fun `sign out wipes every dashboard`() {
        val cache = cache()
        cache.saveList("https://one.example", "default", listOf(row("a")))
        cache.saveTranscript("https://one.example", "default", "s1", listOf(message("a1", "hi")))
        cache.saveList("https://two.example", "default", listOf(row("b")))

        cache.wipeAll()

        assertNull(cache.loadList("https://one.example", "default"))
        assertNull(cache.loadTranscript("https://one.example", "default", "s1"))
        assertNull(cache.loadList("https://two.example", "default"))
    }

    @Test
    fun `remove dashboard wipes only its cache`() {
        val cache = cache()
        cache.saveList("https://one.example", "default", listOf(row("a")))
        cache.saveList("https://two.example", "default", listOf(row("b")))

        cache.wipeDashboard("https://one.example")

        assertNull(cache.loadList("https://one.example", "default"))
        assertTrue(cache.loadList("https://two.example", "default") != null)
    }

    // --- newest-message snippets for the session list (issue #150) ---

    @Test
    fun `latestSnippet reads the newest shown message of the saved copy`() {
        val cache = cache()
        val messages = listOf(
            message("u1", "the opening prompt", timestamp = 1.0),
            message("a1", "the latest reply\nwith a newline", timestamp = 2.0),
            ChatMessage(id = "s1", role = Role.System, text = "A trailing notice.", timestamp = 3.0),
            message("a2", "", timestamp = 4.0),
        )

        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", messages))
        assertEquals(
            "the latest reply with a newline",
            cache.latestSnippet("https://one.example", "default", "s1"),
        )
        // A fresh cache over the same files derives it from disk, once.
        assertEquals(
            "the latest reply with a newline",
            cache().latestSnippet("https://one.example", "default", "s1"),
        )
    }

    @Test
    fun `latestSnippet follows a streamed message saved after the first read`() {
        val cache = cache()
        val first = listOf(message("u1", "the opening prompt", timestamp = 1.0))
        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", first))
        assertEquals("the opening prompt", cache.latestSnippet("https://one.example", "default", "s1"))
        val revision = cache.snippetRevision.value

        val streamed = first + listOf(
            message("a1", "the streamed reply", timestamp = 2.0),
            message("u2", "and my follow-up", timestamp = 3.0),
        )
        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", streamed))
        assertEquals("and my follow-up", cache.latestSnippet("https://one.example", "default", "s1"))
        assertTrue(cache.snippetRevision.value > revision)
    }

    @Test
    fun `latestSnippet is null for a chat never opened on this device`() {
        val cache = cache()
        assertNull(cache.latestSnippet("https://one.example", "default", "never-opened"))
        // Saving another chat does not invent one here.
        assertTrue(cache.saveTranscript(
            "https://one.example", "default", "s1",
            listOf(message("u1", "hello", timestamp = 1.0)),
        ))
        assertNull(cache.latestSnippet("https://one.example", "default", "never-opened"))
        // Forgetting the saved chat forgets its snippet too.
        cache.removeTranscript("https://one.example", "default", "s1")
        assertNull(cache.latestSnippet("https://one.example", "default", "s1"))
    }

    @Test
    fun `the total cap evicts the oldest transcript across scopes, whole`() {
        val text = "x".repeat(100)
        val wide = ChatCache(root, clock = { 42L })
        assertTrue(wide.saveTranscript(
            "https://one.example", "default", "s1",
            listOf(message("a1", text, timestamp = 1.0)),
        ))
        Thread.sleep(20)
        assertTrue(wide.saveTranscript(
            "https://two.example", "default", "s2",
            listOf(message("a2", text, timestamp = 1.0)),
        ))
        // Exactly the two stored files fit; a third same-size transcript
        // must evict the oldest, even though it is another scope's.
        val stored = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val capped = ChatCache(root, clock = { 42L }, maxTotalBytes = stored)
        // Populate the snippet memo for the file about to be evicted.
        assertEquals(text, capped.latestSnippet("https://one.example", "default", "s1"))
        Thread.sleep(20)

        assertTrue(capped.saveTranscript(
            "https://two.example", "default", "s3",
            listOf(message("a3", text, timestamp = 1.0)),
        ))

        assertNull(capped.loadTranscript("https://one.example", "default", "s1"))
        assertTrue(capped.loadTranscript("https://two.example", "default", "s2") != null)
        assertTrue(capped.loadTranscript("https://two.example", "default", "s3") != null)
        // The memo went with the file, so no stale subtitle survives.
        assertNull(capped.latestSnippet("https://one.example", "default", "s1"))
    }

    @Test
    fun `a legacy cacheDir copy migrates to the durable root on first read`() {
        val legacy = Files.createTempDirectory("chat-cache-legacy").toFile()
        val currentParent = Files.createTempDirectory("chat-cache-current").toFile()
        val current = File(currentParent, "chat-cache")
        try {
            val old = ChatCache(legacy)
            old.saveList("https://one.example", "default", listOf(row("a")))
            assertTrue(old.saveTranscript(
                "https://one.example", "default", "s1",
                listOf(message("a1", "hi")),
            ))

            val migrated = ChatCache(root = current, legacyRoot = legacy)
            assertEquals(
                listOf("a"),
                migrated.loadList("https://one.example", "default")!!.sessions.map { it.id },
            )
            assertEquals(
                "hi",
                migrated.loadTranscript("https://one.example", "default", "s1")!!.messages.single().text,
            )
            assertFalse(legacy.exists())
            assertTrue(current.isDirectory)
            // A fresh cache over the new root reads the migrated copy.
            assertEquals(
                "hi",
                ChatCache(current).loadTranscript("https://one.example", "default", "s1")!!.messages.single().text,
            )
        } finally {
            legacy.deleteRecursively()
            currentParent.deleteRecursively()
        }
    }

    @Test
    fun `a saved list keeps the host newest-message preview`() {
        val cache = cache()
        val newest = row("a").copy(lastMessagePreview = "the newest words")
        cache.saveList("https://one.example", "default", listOf(newest))

        assertEquals("the newest words", cache.loadList("https://one.example", "default")!!.sessions.single().lastMessagePreview)
    }

    @Test
    fun `a pre-fix cached cron preamble heals into a system row on decode`() {
        val cache = cache()
        val jobPrompt = "Post the morning report."
        // As a pre-fix copy holds it: one user row carrying the whole
        // scheduler preamble ahead of the real job prompt.
        val preFixUser = ChatMessage(
            id = "u1",
            role = Role.User,
            text = "[IMPORTANT: You are running as a scheduled cron job. DELIVERY: Send your final report as your reply in this chat. SILENT: If there is nothing new to report, reply with exactly [SILENT] and nothing else; a lone [SILENT] suppresses delivery entirely. FAILURE: If a check fails, say so plainly in the report; never emit [CRON_FAILURE] yourself. RECURSION: Never schedule another run of this job and never emit [SILENT] as part of a real report.]\n\n[CURRENT RUN TIME: Friday, December 11, 2026 9:00 AM Europe/Berlin]\n\n$jobPrompt",
            timestamp = 1.0,
        )

        assertTrue(cache.saveTranscript(
            "https://one.example", "default", "s1",
            listOf(preFixUser, message("a1", "Report posted.", timestamp = 2.0)),
        ))
        val loaded = cache.loadTranscript("https://one.example", "default", "s1")!!

        assertEquals(Role.System, loaded.messages[0].role)
        assertEquals(jobPrompt, loaded.messages[0].text)
        // The healed row is stamped as a scheduled-job report, so the
        // "Show scheduled-job reports" setting governs it like a live one.
        assertEquals("cron_job", loaded.messages[0].displayKind)
        assertEquals(
            listOf("Report posted."),
            ChatCronReports.visibleMessages(loaded.messages, showCronReports = false).map { it.text },
        )
        assertEquals(
            loaded.messages,
            ChatCronReports.visibleMessages(loaded.messages, showCronReports = true),
        )
        assertEquals("Report posted.", loaded.messages[1].text)
    }

    @Test
    fun `a pre-fix cached cron skill dump heals into a system row on decode`() {
        val cache = cache()
        val jobPrompt = "Sync the group and post a one-line report."
        // As a pre-fix copy holds it: one user row carrying the whole
        // skill payload ahead of the scheduler preamble and job prompt.
        val preFixUser = ChatMessage(
            id = "u1",
            role = Role.User,
            text = "[IMPORTANT: The user has invoked the \"computer-use\" skill, indicating they want you to follow its instructions. The full skill content is loaded below.]\n\n---\nname: computer-use\ntags: [desktop, cua]\n---\n\n# Computer Use\n\nBody [with brackets].\n\nThe user has provided the following instruction alongside the skill invocation: [IMPORTANT: You are running as a scheduled cron job. DELIVERY: Send your final report as your reply in this chat. SILENT: If there is nothing new to report, reply with exactly [SILENT] and nothing else; a lone [SILENT] suppresses delivery entirely. FAILURE: If a check fails, say so plainly in the report; never emit [CRON_FAILURE] yourself. RECURSION: Never schedule another run of this job and never emit [SILENT] as part of a real report.]\n\n[CURRENT RUN TIME: Friday, December 12, 2026 10:01 PM Asia/Taipei]\n\n$jobPrompt",
            timestamp = 1.0,
        )

        assertTrue(cache.saveTranscript(
            "https://one.example", "default", "s1",
            listOf(preFixUser, message("a1", "Report posted.", timestamp = 2.0)),
        ))
        val loaded = cache.loadTranscript("https://one.example", "default", "s1")!!

        assertEquals(Role.System, loaded.messages[0].role)
        assertEquals(jobPrompt, loaded.messages[0].text)
        assertEquals("cron_job", loaded.messages[0].displayKind)
        assertEquals("Report posted.", loaded.messages[1].text)
    }

    @Test
    fun `a saved notice keeps its kind and detail through the cache`() {
        val cache = cache()
        val notice = ChatMessage(
            id = "slash-notice-chat-1-credits.usage",
            role = Role.System,
            text = "Low credit balance",
            timestamp = 1.0,
            displayKind = "conduit.notice.warn",
            detail = "Credits run out on Friday.",
        )

        assertTrue(cache.saveTranscript(
            "https://one.example", "default", "s1",
            listOf(notice, message("a1", "Noted.", timestamp = 2.0)),
        ))
        val loaded = cache.loadTranscript("https://one.example", "default", "s1")!!

        assertEquals(notice, loaded.messages.first())
        assertEquals("conduit.notice.warn", loaded.messages.first().displayKind)
        assertEquals("Credits run out on Friday.", loaded.messages.first().detail)
    }

    @Test
    fun `a saved cron report keeps its kind through the cache`() {
        val cache = cache()
        val cron = ChatMessage(
            id = "cron1",
            role = Role.System,
            text = "Post the morning report.",
            timestamp = 1.0,
            displayKind = "cron_job",
        )
        val notice = ChatMessage(
            id = "sys1",
            role = Role.System,
            text = "Cron job finished.",
            timestamp = 2.0,
            displayKind = "internal_notification",
        )
        val reply = message("a1", "Report posted.", timestamp = 3.0)

        assertTrue(cache.saveTranscript(
            "https://one.example", "default", "s1",
            listOf(cron, notice, reply),
        ))
        val loaded = cache.loadTranscript("https://one.example", "default", "s1")!!

        assertEquals(listOf(cron, notice, reply), loaded.messages)
        // Off hides only the cron report; on shows the copy as saved.
        assertEquals(
            listOf(notice, reply),
            ChatCronReports.visibleMessages(loaded.messages, showCronReports = false),
        )
        assertEquals(
            loaded.messages,
            ChatCronReports.visibleMessages(loaded.messages, showCronReports = true),
        )
    }

    @Test
    fun `removing a newer local notice still updates the cached transcript`() {
        val cache = cache()
        val reply = message("a1", "Answer", timestamp = 100.0)
        val notice = ChatMessage(
            id = "slash-notice-s1-credits",
            role = Role.System,
            text = "Low credits",
            timestamp = 200.0,
            displayKind = "conduit.notice.warn",
        )
        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", listOf(reply, notice)))
        assertTrue(cache.saveTranscript("https://one.example", "default", "s1", listOf(reply)))
        assertEquals(listOf(reply), cache.loadTranscript("https://one.example", "default", "s1")!!.messages)
    }

    @Test
    fun `the bot roster is saved per dashboard and goes with it`() {
        val cache = cache()
        val roster = BotRosterParse.roster(Json.parseToJsonElement("""{"profiles":[{"name":"atlas"}]}"""))!!
        cache.saveBots("https://one.example", roster)
        assertEquals(listOf("atlas"), cache.loadBots("https://one.example")!!.bots.map { it.name })
        assertNull(cache.loadBots("https://two.example"))
        cache.wipeDashboard("https://one.example")
        assertNull(cache.loadBots("https://one.example"))
    }

    @Test
    fun `the bot roster normalizes dashboard casing and trailing slashes`() {
        val cache = cache()
        val roster = BotRosterParse.roster(Json.parseToJsonElement("""{"profiles":[{"name":"atlas"}]}"""))!!
        cache.saveBots("https://ONE.Example/", roster)
        assertEquals(listOf("atlas"), cache.loadBots("https://one.example")!!.bots.map { it.name })
        assertEquals(listOf("atlas"), cache.loadBots("  HTTPS://one.example/// ")!!.bots.map { it.name })
        cache.wipeDashboard("https://One.Example/")
        assertNull(cache.loadBots("https://one.example"))
    }
}
