package app.conduit.android.data

import app.conduit.android.proto.SessionSummary
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of iOS `ChatCategoriesTests` this port shares, and the wire shape every Conduit reads. */
class ChatCategoriesTest {
    private fun parse(json: String) = ChatCategories.parse(Json.parseToJsonElement(json))
    private fun filed(vararg chats: Pair<String, String>, profile: String = "default", order: List<String> = emptyList()) =
        ChatCategories(BotOrder(order), mapOf(profile to chats.toMap()))

    // --- the synced value ---

    @Test fun `the value is the one iOS and desktop keep`() {
        val json = """{"order":["Work","Home"],"chats":{"default":{"a":"Work"},"coder":{"b":"Home"}}}"""
        assertEquals(Json.parseToJsonElement(json), parse(json).toJson())
        assertNull(ChatCategories().toJson())
    }

    @Test fun `malformed and blank parts of a value are dropped`() {
        val read = parse("""{"order":[" Work ",3,""],"chats":{"default":{"a":" Work ","b":"  ","c":7,"":"Home"},"coder":[],"":{"d":"Home"}}}""")
        assertEquals(filed("a" to "Work", order = listOf("Work")), read)
        assertTrue(parse("""["Work"]""").isEmpty)
        assertTrue(ChatCategories.parse(null).isEmpty)
    }

    @Test fun `a long name is cut between characters and reads back the same`() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val name = BotCategories.clean(family.repeat(50))!!
        assertEquals(family.repeat(BotCategories.MAX_NAME_LENGTH), name)
        assertEquals(name, BotCategories.clean(name))
        val categories = filed("a" to name, order = listOf(name))
        assertEquals(categories, ChatCategories.parse(categories.toJson()))
    }

    // --- filing ---

    @Test fun `a chat is filed by its lineage root and found by any of its ids`() {
        val row = SessionSummary("tip", "t", null, null, "default", false, lineageRootId = "root", lineageIds = listOf("root", "mid", "tip"))
        val categories = filed("mid" to "Home").filing(row.pinIds, row.pinId, "default", "Work")
        assertEquals(mapOf("root" to "Work"), categories.chats["default"])
        assertEquals("Work", categories.name(row.pinIds, "default"))
        // The next compaction gives it another id.
        assertEquals("Work", categories.name(row.copy(id = "tip2").pinIds, "default"))
    }

    @Test fun `taking the last chat out leaves nothing filed`() {
        val categories = filed("a" to "Work").filing(setOf("a"), "a", "default", null)
        assertTrue(categories.chats.isEmpty())
        assertEquals(emptyList<String>(), categories.names)
    }

    @Test fun `a profile is one in any case, and apart from others`() {
        val categories = filed("a" to "Work", profile = "Coder").filing(setOf("b"), "b", "coder", "Home")
        assertEquals(setOf("Coder"), categories.chats.keys)
        assertEquals("Work", categories.name(setOf("a"), "CODER"))
        assertNull(categories.name(setOf("a"), "default"))
        assertTrue(categories.forgetting("coder").isEmpty)
    }

    // --- headings ---

    @Test fun `names follow the order, the rest by name, once in any case`() {
        val categories = filed("a" to "work", "b" to "Work", "c" to "Zoo", "d" to "Art", order = listOf("Zoo"))
        assertEquals(listOf("Zoo", "Art", "Work"), categories.names)
    }

    @Test fun `a rename keeps the place and joins a name already there`() {
        val categories = ChatCategories(
            BotOrder(listOf("Work", "Home")),
            mapOf("default" to mapOf("a" to "Work", "b" to "Home"), "coder" to mapOf("c" to "WORK")),
        )
        val renamed = categories.refiling("work", "Office")
        assertEquals(listOf("Office", "Home"), renamed.names)
        assertEquals("Office", renamed.name(setOf("c"), "coder"))
        assertEquals(listOf("Home"), categories.refiling("Work", "Home").names)
    }

    @Test fun `a delete empties the category in every profile`() {
        val categories = ChatCategories(
            BotOrder(listOf("Work", "Home")),
            mapOf("default" to mapOf("a" to "Work", "b" to "Home"), "coder" to mapOf("c" to "work")),
        ).refiling("Work", null)
        assertEquals(filed("b" to "Home", order = listOf("Home")), categories)
    }

    @Test fun `a heading moves among the shown ones`() {
        val categories = filed("a" to "Art", "b" to "Home", "c" to "Work")
        assertEquals(listOf("Home", "Art", "Work"), categories.moving("Home", -1, listOf("Art", "Home", "Work")).names)
        assertEquals(listOf("Art", "Work", "Home"), categories.moving("Home", 1, listOf("Art", "Home", "Work")).names)
        assertEquals(categories, categories.moving("Art", -1, listOf("Art", "Home", "Work")))
    }

    // --- merging ---

    @Test fun `filings made on two devices both stay`() {
        val base = filed("a" to "Work")
        val merged = ChatCategories.merging(
            local = filed("a" to "Work", "b" to "Home"),
            base = base,
            host = filed("a" to "Work", "c" to "Play"),
        )
        assertEquals(filed("a" to "Work", "b" to "Home", "c" to "Play"), merged)
    }

    @Test fun `only what changed here goes over the host's copy`() {
        val base = filed("moved" to "Work", "out" to "Work", "theirs" to "Work", "gone" to "Work")
        val merged = ChatCategories.merging(
            local = filed("moved" to "Home", "theirs" to "Work", "gone" to "Work"),
            base = base,
            host = filed("moved" to "Work", "out" to "Work", "theirs" to "Play"),
        )
        assertEquals(filed("moved" to "Home", "theirs" to "Play"), merged)
    }

    @Test fun `the order changed here wins, else the host's`() {
        val chats = arrayOf("a" to "Work", "b" to "Home")
        val base = filed(*chats, order = listOf("Work", "Home"))
        val host = filed(*chats, order = listOf("Home", "Work"))
        assertEquals(host, ChatCategories.merging(local = base, base = base, host = host))
        val here = filed(*chats, order = listOf("Home"))
        assertEquals(here, ChatCategories.merging(local = here, base = base, host = host))
    }

    @Test fun `merging keeps the host's spelling of a profile`() {
        val merged = ChatCategories.merging(
            local = filed("a" to "Work", profile = "coder"),
            base = ChatCategories(),
            host = filed("b" to "Home", profile = "Coder"),
        )
        assertEquals(filed("a" to "Work", "b" to "Home", profile = "Coder"), merged)
    }

    // --- the list ---

    private val days = listOf("today" to listOf("t1", "t2"), "yesterday" to listOf("y1", "y2"), "older" to listOf("o1", "o2"))

    private fun lists(categories: ChatCategories) =
        CategorizedChats.of(days, categories, { it == "today" }) { categories.name(setOf(it), "default") }

    @Test fun `with nothing filed the day sections are as before`() {
        assertEquals(CategorizedChats(days, emptyList(), emptyList<Pair<String, List<String>>>()), lists(filed(order = listOf("Work"))))
    }

    @Test fun `today's chats stay on top and older filed ones go under their heading`() {
        val lists = lists(filed("t1" to "Work", "y1" to "Work", "o1" to "Home", "o2" to "Work", order = listOf("Home", "Work")))
        assertEquals(listOf("today" to listOf("t1", "t2")), lists.above)
        assertEquals(listOf(BotCategorySection<String>("Home", listOf("o1")), BotCategorySection("Work", listOf("y1", "o2"))), lists.headings)
        assertEquals(listOf("yesterday" to listOf("y2")), lists.below)
    }

    @Test fun `no chat is lost or listed twice`() {
        val lists = lists(filed("t2" to "Work", "y1" to "work", "y2" to "Home"))
        val listed = (lists.above + lists.below).flatMap { it.second } + lists.headings.flatMap { it.items }
        assertEquals(days.flatMap { it.second }.sorted(), listed.sorted())
    }
}
