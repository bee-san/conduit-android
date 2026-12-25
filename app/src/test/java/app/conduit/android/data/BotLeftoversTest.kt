package app.conduit.android.data

import app.conduit.android.proto.BotCategoryTag
import app.conduit.android.proto.BotProfile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

/** Bots leftovers: synced order, workstreams status, @ autocomplete, Category in the editor. */
class BotLeftoversTest {

    // --- synced order ---

    private class Host(var order: List<String>? = null) {
        val calls = mutableListOf<Pair<String, JsonObject?>>()
        suspend fun request(method: String, path: String, body: JsonObject?): JsonObject {
            calls += method to body
            if (method == "PUT") {
                val changes = body!!["changes"] as JsonObject
                changes[BotOrderSync.KEY]?.let { v -> order = (v as? JsonArray)?.map { (it as JsonPrimitive).content } }
            }
            val value = order?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull
            return obj("""{"ok":true,"values":{"bots.order":{"value":$value}}}""")
        }
    }

    private fun sync(host: Host) = BotOrderSync(host::request, { "inst-12345678" }, "Pixel")

    @Test
    fun `first sync adopts the host's order and sends nothing`() = runBlocking {
        val host = Host(listOf("b", "a"))
        val r = sync(host).sync(local = emptyList(), lastSynced = null)
        assertEquals(listOf("b", "a"), r.adopt)
        assertFalse(r.uploaded)
        assertEquals(BotOrderSync.canonical(listOf("b", "a")), r.synced)
    }

    @Test
    fun `first sync sends this device's order when the host has none`() = runBlocking {
        val host = Host(null)
        val r = sync(host).sync(local = listOf("a", "b"), lastSynced = null)
        assertTrue(r.uploaded)
        assertNull(r.adopt)
        assertEquals(listOf("a", "b"), host.order)
    }

    @Test
    fun `a change made here is sent, an unchanged one takes the host's`() = runBlocking {
        val host = Host(listOf("a", "b"))
        val ledger = BotOrderSync.canonical(listOf("a", "b"))
        val sent = sync(host).sync(listOf("b", "a"), ledger)
        assertTrue(sent.uploaded)
        assertEquals(listOf("b", "a"), host.order)

        host.order = listOf("c", "a", "b")
        val taken = sync(host).sync(listOf("b", "a"), BotOrderSync.canonical(listOf("b", "a")))
        assertFalse(taken.uploaded)
        assertEquals(listOf("c", "a", "b"), taken.adopt)
    }

    @Test
    fun `clearing the order here clears the host's and no GET on later syncs`() = runBlocking {
        val host = Host(listOf("a"))
        val r = sync(host).sync(emptyList(), BotOrderSync.canonical(listOf("a")))
        assertTrue(r.uploaded)
        assertNull(host.order)
        assertEquals(listOf("PUT"), host.calls.map { it.first })
        assertNull(r.synced)
    }

    @Test
    fun `the host clearing the order clears it here`() = runBlocking {
        val host = Host(null)
        val r = sync(host).sync(listOf("a"), BotOrderSync.canonical(listOf("a")))
        assertFalse(r.uploaded)
        assertEquals(emptyList<String>(), r.adopt)
    }

    @Test
    fun `a device that synced with no order sends its first one over the host's`() = runBlocking {
        val host = Host(listOf("b", "a"))
        val r = sync(host).sync(listOf("a", "b"), lastSynced = "")
        assertTrue(r.uploaded)
        assertNull(r.adopt)
        assertEquals(listOf("a", "b"), host.order)
        assertEquals(listOf("b", "a"), sync(Host(listOf("b", "a"))).sync(emptyList(), lastSynced = "").adopt)
    }

    @Test
    fun `an answer that is not the plugin's is read as no order and adopts nothing`() {
        assertNull(BotOrderSync.hostOrder(obj("""{"detail":"nope"}""")))
    }

    @Test
    fun `canonical quotes names`() {
        assertEquals("[\"a\",\"b\\\"c\"]", BotOrderSync.canonical(listOf("a", "b\"c")))
        assertNull(BotOrderSync.canonical(emptyList()))
    }

    // --- workstreams feed ---

    @Test
    fun `the feed reads counts and rows into a pill`() {
        val snap = BotWorkFeed.snapshot(
            obj(
                """{"ok":true,"policy":"open","counts":{"working":2,"needs_you":1,"questions":2},"bot_chat_agents":3,
                   "work":[{"ref":"w1","kind":"ask_in","status":"running","bot":"Ada","closed":false},{"kind":"workstream"},{"ref":"w2","kind":"x"}]}""",
            ),
        )!!
        assertTrue(snap.isOn)
        assertEquals(3, snap.needsYouCount)
        assertEquals(2, snap.workingCount)
        assertEquals(3, snap.botChatAgentCount)
        assertEquals(1, snap.items.size)
        assertEquals(BotPortraitStatus.NeedsYou(3), BotPortraitStatus.of(snap))
        assertEquals(BotPortraitStatus.Helping("Ada"), BotPortraitStatus.of(snap.copy(needsYouCount = 0)))
    }

    @Test
    fun `workstreams off or a non-plugin answer gives no pill`() {
        assertNull(BotWorkFeed.snapshot(obj("""{"ok":false}""")))
        assertNull(BotWorkFeed.snapshot(obj("""{"ok":true}""")))
        val off = BotWorkFeed.snapshot(obj("""{"ok":true,"policy":"off","counts":{"working":4},"work":[]}"""))!!
        assertFalse(off.isOn)
        assertEquals(BotPortraitStatus.Idle, BotPortraitStatus.of(off))
    }

    // --- @ autocomplete ---

    private val ada = BotProfile(name = "ada", botTitle = "Ada Lovelace")
    private val linus = BotProfile(name = "linus", displayName = "Linus")
    private val hidden = BotProfile(name = "ghost", isHiddenByMeta = true)

    @Test
    fun `an active query needs a leading at after whitespace`() {
        assertEquals("", MentionAutocomplete.activeQuery("hi @"))
        assertEquals("ad", MentionAutocomplete.activeQuery("@Ad"))
        assertNull(MentionAutocomplete.activeQuery("mail me@x"))
        assertNull(MentionAutocomplete.activeQuery("hi @ada "))
        assertNull(MentionAutocomplete.activeQuery("@_x"))
        assertNull(MentionAutocomplete.activeQuery("no mention"))
    }

    @Test
    fun `suggestions leave out the active bot and hidden bots and filter by tag or word`() {
        val roster = listOf(ada, linus, hidden)
        assertEquals(listOf("ada-lovelace", "linus"), MentionAutocomplete.suggestions("@", roster, "ghost").map { it.tag })
        assertEquals(listOf("linus"), MentionAutocomplete.suggestions("hey @li", roster, "ada").map { it.tag })
        assertEquals(listOf("ada-lovelace"), MentionAutocomplete.suggestions("@love", roster, null).map { it.tag })
        assertTrue(MentionAutocomplete.suggestions("hello", roster, null).isEmpty())
    }

    @Test
    fun `completing replaces the trailing query and inserting spaces off the draft`() {
        val c = MentionAutocomplete.Candidate("ada", "Ada")
        assertEquals("hey @ada ", MentionAutocomplete.completing("hey @a", c))
        assertEquals("hey @ada ", MentionAutocomplete.inserting("hey", c))
        assertEquals("hey @ada ", MentionAutocomplete.inserting("hey ", c))
        assertEquals("@ada ", MentionAutocomplete.inserting("", c))
    }

    @Test
    fun `a tag two bots could claim falls back to the profile handle`() {
        val a = BotProfile(name = "ada-1", botTitle = "Helper")
        val b = BotProfile(name = "ada-2", botTitle = "Helper")
        val tags = MentionAutocomplete.botCandidates(listOf(a, b), null).map { it.tag }
        assertEquals(listOf("ada-1", "ada-2"), tags)
    }

    // --- Category in the editor ---

    @Test
    fun `filing under a name another bot has reuses its id`() {
        val other = BotProfile(name = "x", category = BotCategoryTag("sec-1", "Work"))
        val patch = BotCategories.editPatch(null, "  work ", listOf(other))!!
        assertEquals(JsonPrimitive("sec-1"), patch["sectionId"])
        assertEquals(JsonPrimitive("work"), patch["sectionName"])
    }

    @Test
    fun `an unchanged category writes nothing and None deletes both fields`() {
        val tag = BotCategoryTag("sec-1", "Work")
        assertNull(BotCategories.editPatch(tag, "Work", emptyList()))
        assertNull(BotCategories.editPatch(null, null, emptyList()))
        assertNull(BotCategories.editPatch(null, "   ", emptyList()))
        val gone = BotCategories.editPatch(tag, null, emptyList())!!
        assertTrue(gone.containsKey("sectionId") && gone["sectionId"] == null && gone["sectionName"] == null)
    }

    @Test
    fun `the same name in another case keeps the bot's id and re-stamps the name`() {
        val patch = BotCategories.editPatch(BotCategoryTag("sec-1", "Work"), "WORK", emptyList())!!
        assertEquals(JsonPrimitive("sec-1"), patch["sectionId"])
        assertEquals(JsonPrimitive("WORK"), patch["sectionName"])
    }

    @Test
    fun `a new category gets an id in Desktop's shape`() {
        val tag = BotCategories.tag("Home", emptyList(), nowMillis = 1_700_000_000_000, )
        assertTrue(Regex("^sec-[0-9a-z]+-[a-z0-9]{5}$").matches(tag.id))
        assertEquals(BotCategories.newId(1_700_000_000_000, Random(1)), BotCategories.newId(1_700_000_000_000, Random(1)))
    }

    @Test
    fun `the editor lists the names Bots Home shows once each`() {
        val bots = listOf(
            BotProfile(name = "a", category = BotCategoryTag("1", "Work")),
            BotProfile(name = "b", category = BotCategoryTag("2", "work")),
            BotProfile(name = "c", category = BotCategoryTag("3", "Home")),
            BotProfile(name = "d"),
        )
        assertEquals(listOf("Work", "Home"), BotCategories.names(bots))
    }
}
