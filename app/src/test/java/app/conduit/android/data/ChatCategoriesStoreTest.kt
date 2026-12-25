package app.conduit.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ChatCategoriesStoreTest {
    /** The plugin's `prefs_store.py`: one map of key to value in each profile, null clears a key. */
    private class Host {
        val values = HashMap<String, MutableMap<String, JsonObject>>()
        val puts = ArrayList<JsonObject>()
        var offline = false

        /** Runs once, while the next PUT is out. */
        var duringPut: (suspend () -> Unit)? = null

        suspend fun request(scope: ChatCategoriesScope, method: String, body: JsonObject?): JsonObject {
            if (offline) throw IOException("offline")
            val kept = values.getOrPut("${scope.dashboardId}|${scope.profile}") { HashMap() }
            if (method == "PUT") {
                puts += body!!
                duringPut?.let { duringPut = null; it() }
                (body["changes"] as JsonObject).forEach { (key, value) ->
                    if (value is JsonNull) kept.remove(key)
                    else kept[key] = JsonObject(mapOf("value" to value, "by_name" to body.getValue("device")))
                }
            }
            return JsonObject(mapOf("revision" to JsonPrimitive(1), "values" to JsonObject(kept.toMap())))
        }

        fun copy(profile: String = "default", dashboard: String = "d1") =
            ChatCategories.parse(values["$dashboard|$profile"]?.get(ChatCategories.SYNC_KEY)?.get("value"))
    }

    private class Memory : ChatCategoriesStorage {
        val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    /** One phone signed in to [host]. */
    private inner class Phone(scope: TestScope, val host: Host, val memory: Memory = Memory()) {
        var at: ChatCategoriesScope? = ChatCategoriesScope("d1", "default")
        val store = ChatCategoriesStore(memory, scope.backgroundScope, { at }, host::request, { "install-1" }, "Pixel")
        val names get() = store.categories.value.names

        fun file(id: String, name: String?, profile: String = "default") = store.file(setOf(id), id, profile, name)
        fun category(id: String, profile: String = "default") = store.categories.value.name(setOf(id), profile)
    }

    private fun TestScope.settle() {
        advanceTimeBy(ChatCategoriesStore.SYNC_DELAY_MS + 1)
        runCurrent()
    }

    @Test fun `a filing shows at once and reaches the other device`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        val tablet = Phone(this, host)
        phone.file("a", "Work")
        assertEquals("Work", phone.category("a"))
        assertTrue(host.puts.isEmpty())
        settle()
        assertEquals(JsonPrimitive("install-1"), host.puts.single()["installation_id"])
        tablet.store.refresh()
        settle()
        assertEquals("Work", tablet.category("a"))
        // Nothing of its own to say.
        assertEquals(1, host.puts.size)
    }

    @Test fun `two devices that each filed a chat keep both`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        val tablet = Phone(this, host)
        phone.file("a", "Work")
        tablet.file("b", "Home")
        settle()
        settle()
        phone.store.refresh()
        tablet.store.refresh()
        settle()
        assertEquals(listOf("Home", "Work"), phone.names)
        assertEquals(phone.store.categories.value, tablet.store.categories.value)
        assertEquals(phone.store.categories.value, host.copy())
    }

    @Test fun `a category removed elsewhere goes here too`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        val tablet = Phone(this, host)
        phone.file("a", "Work")
        settle()
        tablet.store.refresh()
        settle()
        tablet.store.delete("Work")
        settle()
        assertTrue(host.copy().isEmpty)
        // The key is cleared, as the plugin drops an empty preference.
        assertTrue((host.puts.last()["changes"] as JsonObject)[ChatCategories.SYNC_KEY] is JsonNull)
        phone.store.refresh()
        settle()
        assertNull(phone.category("a"))
    }

    @Test fun `chats filed offline or before the host kept any go with the first sync`() = runTest {
        val host = Host()
        val tablet = Phone(this, host)
        tablet.file("b", "Home")
        settle()
        host.offline = true
        val memory = Memory()
        val phone = Phone(this, host, memory)
        phone.file("a", "Work")
        settle()
        assertEquals("Work", phone.category("a"))
        host.offline = false
        // The app was closed meanwhile.
        val reopened = Phone(this, host, memory)
        assertEquals("Work", reopened.category("a"))
        reopened.store.refresh()
        settle()
        assertEquals(listOf("Home", "Work"), reopened.names)
        assertEquals(reopened.store.categories.value, host.copy())
    }

    @Test fun `a send that fails is made up for by the next sync`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        phone.file("a", "Work")
        host.duringPut = { throw IOException("dropped") }
        settle()
        assertTrue(host.copy().isEmpty)
        // Another device files one before this phone is back.
        Phone(this, host).file("b", "Home")
        settle()
        phone.store.refresh()
        settle()
        assertEquals(listOf("Home", "Work"), host.copy().names)
        assertEquals(host.copy(), phone.store.categories.value)
    }

    @Test fun `a chat filed while a sync is out isn't lost`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        phone.file("a", "Work")
        host.duringPut = { phone.file("b", "Home"); phone.file("a", null) }
        settle()
        settle()
        assertEquals(listOf("Home"), phone.names)
        assertEquals(phone.store.categories.value, host.copy())
    }

    @Test fun `each profile's host copy is merged against its own last agreed one`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        phone.file("a", "Work")
        settle()
        phone.at = ChatCategoriesScope("d1", "coder")
        phone.store.refresh()
        settle()
        assertEquals("Work", host.copy("coder").name(setOf("a"), "default"))
        // Taken out while on coder: the default profile's copy still has it, and loses it on return.
        phone.file("a", null)
        settle()
        assertEquals("Work", host.copy().name(setOf("a"), "default"))
        phone.at = ChatCategoriesScope("d1", "default")
        phone.store.refresh()
        settle()
        assertNull(phone.category("a"))
        assertTrue(host.copy().isEmpty)
    }

    @Test fun `each dashboard has its own, and a removed one's are forgotten`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        phone.file("a", "Work")
        settle()
        phone.at = ChatCategoriesScope("d2", "default")
        phone.store.onDashboardChanged()
        assertEquals(emptyList<String>(), phone.names)
        phone.file("z", "Elsewhere")
        settle()
        assertEquals(listOf("Work"), host.copy().names)
        // A delete that answers after the switch still counts for the dashboard it was made on.
        phone.store.forgetChat(setOf("a"), "default", "d1")
        assertEquals(listOf("Elsewhere"), phone.names)
        phone.at = ChatCategoriesScope("d1", "default")
        phone.store.onDashboardChanged()
        assertEquals(emptyList<String>(), phone.names)
        phone.store.forgetDashboard("d2")
        assertTrue(phone.memory.values.keys.none { "d2" in it })
    }

    @Test fun `an answer for a dashboard that was left doesn't show on the open one`() = runTest {
        val host = Host()
        val phone = Phone(this, host)
        val gate = CompletableDeferred<Unit>()
        phone.file("a", "Work")
        host.duringPut = { gate.await() }
        settle()
        phone.at = ChatCategoriesScope("d2", "default")
        phone.store.onDashboardChanged()
        gate.complete(Unit)
        settle()
        assertEquals(emptyList<String>(), phone.names)
        assertEquals(listOf("Work"), host.copy().names)
    }

    @Test fun `a host without the route leaves the categories on this phone`() = runTest {
        val phone = Phone(this, Host())
        val plain = ChatCategoriesStore(
            phone.memory, backgroundScope, { phone.at }, { _, _, _ -> JsonObject(mapOf("detail" to JsonPrimitive("Not Found"))) }, { "i" }, "Pixel",
        )
        plain.file(setOf("a"), "a", "default", "Work")
        settle()
        assertEquals(listOf("Work"), plain.categories.value.names)
    }

    @Test fun `order, folds and renames are kept`() = runTest {
        val host = Host()
        val memory = Memory()
        val phone = Phone(this, host, memory)
        phone.file("a", "Art")
        phone.file("b", "Work")
        phone.store.move("Work", -1, listOf("Art", "Work"))
        phone.store.toggleFold("Work")
        phone.store.rename("Work", " Office ")
        phone.store.rename("Office", "  ")
        settle()
        assertEquals(1, host.puts.size)
        val sent = ((host.puts.single()["changes"] as JsonObject)[ChatCategories.SYNC_KEY] as JsonObject)["order"] as JsonArray
        assertEquals(listOf("Office", "Art"), sent.map { (it as JsonPrimitive).contentOrNull })
        val reopened = Phone(this, host, memory)
        assertEquals(listOf("Office", "Art"), reopened.names)
        assertEquals(setOf("office"), reopened.store.folded.value)
        // One made again under a deleted name starts open.
        reopened.store.delete("Office")
        advanceUntilIdle()
        assertTrue(Phone(this, host, memory).store.folded.value.isEmpty())
    }
}
