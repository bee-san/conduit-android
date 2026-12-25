package app.conduit.android.data

import android.app.Application
import app.conduit.android.data.SessionSource.Discord
import app.conduit.android.data.SessionSource.IMessage
import app.conduit.android.data.SessionSource.Telegram
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What Show in Chats leaves out: kept for each dashboard and profile, and shared through the host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HiddenChatSourcesTest {

    /** The plugin's `conduit-prefs` of one host: each profile has its own values. */
    private val host = mutableMapOf<String, JsonObject>()
    private var uploads = 0

    private val prefs = HiddenChatSources.prefs(RuntimeEnvironment.getApplication())
    private val sources = HiddenChatSources(prefs) { profile ->
        BotOrderSync(
            request = { method, _, body ->
                if (method == "PUT") {
                    val changes = body!!["changes"]!!.jsonObject
                    uploads += changes.size
                    host[profile] = JsonObject((host[profile].orEmpty() + changes).filterValues { it != JsonNull })
                }
                buildJsonObject {
                    putJsonObject("values") {
                        host[profile].orEmpty().forEach { (key, value) -> put(key, JsonObject(mapOf("value" to value))) }
                    }
                }
            },
            installationId = { "install-12345678" },
            deviceName = "Pixel",
            key = HiddenChatSources.SYNC_KEY,
        )
    }

    private fun onHost(profile: String): List<String>? =
        (host[profile]?.get("app.hidden_chat_sources") as JsonArray?)?.map { (it as JsonPrimitive).content }

    /** Another device's choice. */
    private fun hostHides(profile: String, vararg ids: String) {
        host[profile] = JsonObject(mapOf("app.hidden_chat_sources" to JsonArray(ids.map(::JsonPrimitive))))
    }

    @Test
    fun `each dashboard and profile keeps its own`() {
        sources.set("A", "default", setOf(Telegram, IMessage))
        sources.set("B", "default", setOf(Discord))

        assertEquals(setOf(Telegram, IMessage), sources.get("A", "default"))
        assertEquals(setOf(Discord), sources.get("B", "default"))
        assertEquals(emptySet<SessionSource>(), sources.get("A", "coder"))
        // A profile is the same in any case.
        assertEquals(setOf(Telegram, IMessage), sources.get("A", " Default "))
    }

    @Test
    fun `a removed dashboard's are forgotten`() = runBlocking {
        sources.set("A", "default", setOf(Telegram))
        sources.set("B", "default", setOf(Discord))
        sources.sync("A", "default")
        sources.sync("B", "work")

        HiddenChatSources.forgetDashboard(prefs, "A")

        assertEquals(emptySet<SessionSource>(), sources.get("A", "default"))
        assertEquals(setOf(Discord), sources.get("B", "default"))
        assertEquals(setOf("B|default", "synced:B|work"), prefs.all.keys)
    }

    @Test
    fun `the first sync takes another device's choice, and only that profile's`() = runBlocking {
        hostHides("work", "telegram")
        sources.sync("A", "work")
        sources.sync("A", "default")

        assertEquals(setOf(Telegram), sources.get("A", "work"))
        assertEquals(emptySet<SessionSource>(), sources.get("A", "default"))
        assertEquals(0, uploads)
    }

    @Test
    fun `a change here reaches the host, and showing all clears it there`() = runBlocking {
        sources.sync("A", "default")
        sources.set("A", "default", setOf(Telegram, IMessage))
        sources.sync("A", "default")
        assertEquals(listOf("imessage", "telegram"), onHost("default"))

        sources.set("A", "default", emptySet())
        sources.sync("A", "default")
        assertEquals(null, onHost("default"))
        assertEquals(emptySet<SessionSource>(), sources.get("A", "default"))
    }

    @Test
    fun `the later choice wins, also over one made elsewhere while nothing was hidden here`() = runBlocking {
        sources.sync("A", "default")
        hostHides("default", "discord")
        sources.set("A", "default", setOf(Telegram))
        sources.sync("A", "default")
        assertEquals(setOf(Telegram), sources.get("A", "default"))
        assertEquals(listOf("telegram"), onHost("default"))

        hostHides("default", "discord")
        sources.sync("A", "default")
        assertEquals(setOf(Discord), sources.get("A", "default"))

        host.clear()
        sources.sync("A", "default")
        assertEquals(emptySet<SessionSource>(), sources.get("A", "default"))
    }

    @Test
    fun `a change taken back before the host answered is sent again`() = runBlocking {
        sources.sync("A", "default")
        sources.set("A", "default", setOf(Telegram))
        // It arrived, but its answer didn't.
        hostHides("default", "telegram")
        sources.set("A", "default", emptySet())
        sources.sync("A", "default")

        assertEquals(emptySet<SessionSource>(), sources.get("A", "default"))
        assertEquals(null, onHost("default"))
    }

    @Test
    fun `a source only a newer Conduit knows is not taken off the host`() = runBlocking {
        hostHides("default", "telegram", "carrier_pigeon")
        repeat(3) { sources.sync("A", "default") }

        assertEquals(setOf(Telegram), sources.get("A", "default"))
        assertEquals(listOf("telegram", "carrier_pigeon"), onHost("default"))
        assertEquals(0, uploads)

        // Nor by a change here, showing all of this app's sources included.
        sources.set("A", "default", setOf(Telegram, Discord))
        sources.sync("A", "default")
        assertEquals(listOf("carrier_pigeon", "discord", "telegram"), onHost("default"))

        sources.set("A", "default", emptySet())
        sources.sync("A", "default")
        assertEquals(listOf("carrier_pigeon"), onHost("default"))
        assertEquals(emptySet<SessionSource>(), sources.get("A", "default"))
    }
}
