package app.conduit.android.data

import android.app.Application
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** iOS' `HermesVoiceConfigurationServiceTests+AgentSettings.swift`, and what is Android's own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AgentSettingsSyncTest {
    private val values = mutableMapOf("tone" to JsonPrimitive("default"), "memory" to JsonPrimitive(false))
    private val responses = ArrayDeque<String>()
    private val profiles = mutableListOf<String>()
    private val bodies = mutableListOf<JsonObject>()
    private var active: AgentSettingsTarget? = AgentSettingsTarget("home", "default")
    private var served = true

    /** Runs while a request is under way. */
    private var duringRequest: suspend () -> Unit = {}

    private val sync = newSync()

    private fun newSync() = AgentSettingsSync(
        context = RuntimeEnvironment.getApplication(),
        scope = CoroutineScope(UnconfinedTestDispatcher()),
        settings = listOf(
            setting("tone", isSmall = true, choices = listOf("default" to "Model's own", "relaxed" to "Relaxed", "professional" to "Professional")),
            setting("memory", isSmall = false, choices = null),
        ),
        deviceName = "Pixel", appVersion = "1.0",
        active = { active },
        host = { target ->
            DashboardRequest { method, path, profile, _, body ->
                assertEquals("PUT /api/plugins/conduit_push/conduit-settings", "$method $path")
                profiles += profile
                bodies += body!!
                duringRequest()
                Json.parseToJsonElement(responses.removeFirstOrNull() ?: """{"ok":true,"pending":[]}""").jsonObject
            }.takeIf { served && target.dashboardId == active?.dashboardId }
        },
    )

    private fun setting(key: String, isSmall: Boolean, choices: List<Pair<String, String>>?) = AgentSetting(
        key, "Live voice", key, "", isSmall, choices,
        display = { it.content }, read = { values.getValue(key) }, write = { values[key] = it },
    )

    private fun pending(vararg requests: String) = """{"ok":true,"pending":[${requests.joinToString(",")}]}"""

    /** Every request claims to be small: the phone's own tier decides. */
    private fun request(id: String, key: String, value: String, from: String) =
        """{"id":"$id","key":"$key","value":$value,"from":$from,"reason":"You asked for it.","tier":"small"}"""

    private val relaxTone = request("req-tone", "tone", "\"relaxed\"", "\"default\"")
    private val turnOnMemory = request("req-memory", "memory", "true", "false")

    private fun JsonObject.results() = getValue("results").jsonArray.map {
        it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject.getValue("status").jsonPrimitive.content
    }

    private fun JsonObject.tone() = getValue("settings").jsonArray[0].jsonObject.getValue("value").jsonPrimitive.content

    @Test fun `a sync shares the list, the mode and this phone`() {
        assertEquals(AgentSettingsMode.Ask, sync.mode)
        sync.mode = AgentSettingsMode.Small
        sync.sync()

        val body = bodies.single()
        assertEquals("small", body["mode"]?.jsonPrimitive?.content)
        assertEquals("Pixel", body["device"]?.jsonPrimitive?.content)
        assertEquals(InstallationId.of(RuntimeEnvironment.getApplication()), body["installation_id"]?.jsonPrimitive?.content)
        assertEquals(
            Json.parseToJsonElement(
                """[{"key":"tone","section":"Live voice","title":"tone","description":"","tier":"small","kind":"choice",
                "choices":[{"value":"default","title":"Model's own"},{"value":"relaxed","title":"Relaxed"},{"value":"professional","title":"Professional"}],"value":"default"},
                {"key":"memory","section":"Live voice","title":"memory","description":"","tier":"ask","kind":"bool","value":false}]""",
            ),
            body["settings"],
        )
    }

    @Test fun `every change waits for the user when asking every time`() {
        responses += pending(relaxTone)
        sync.sync()

        assertEquals("default", values["tone"]?.content)
        val item = sync.review.value.single()
        assertEquals(listOf("tone", "default", "relaxed", "You asked for it."), listOf(item.title, item.oldValue, item.newValue, item.request.reason))

        sync.resolve(listOf(item), apply = true)

        assertEquals("relaxed", values["tone"]?.content)
        assertTrue(sync.review.value.isEmpty())
        assertEquals(1, sync.revision.value)
        assertEquals(listOf("req-tone" to "applied"), bodies.last().results())
    }

    @Test fun `small changes apply with an undo and the rest still ask`() {
        sync.mode = AgentSettingsMode.Small
        // The host took the first answer in the second round; the change for the user still waits.
        responses += listOf(pending(relaxTone, turnOnMemory), pending(turnOnMemory))
        sync.sync()

        assertEquals("relaxed", values["tone"]?.content)
        assertEquals(JsonPrimitive(false), values["memory"])
        assertEquals(listOf("req-memory"), sync.review.value.map { it.request.id })
        assertEquals(listOf(emptyList(), listOf("req-tone" to "applied")), bodies.map { it.results() })
        val notice = sync.notice.value!!
        assertEquals("Hermes changed tone", notice.message)

        sync.undo(notice)

        assertEquals("default", values["tone"]?.content)
        assertNull(sync.notice.value)
        assertEquals(listOf("req-tone" to "undone"), bodies.last().results())
    }

    @Test fun `an undo tapped while its applied is on the way still reaches Hermes`() {
        sync.mode = AgentSettingsMode.Small
        responses += pending(relaxTone)
        duringRequest = { sync.notice.value?.let(sync::undo) }
        sync.sync()

        assertEquals("default", values["tone"]?.content)
        assertEquals(
            listOf(emptyList(), listOf("req-tone" to "applied"), listOf("req-tone" to "undone")),
            bodies.map { it.results() },
        )
    }

    @Test fun `undo keeps a value the user changed after Hermes`() {
        sync.mode = AgentSettingsMode.Small
        responses += pending(relaxTone)
        sync.sync()

        values["tone"] = JsonPrimitive("professional")
        sync.undo(sync.notice.value!!)

        assertEquals("professional", values["tone"]?.content)
        assertNull(sync.notice.value)
        assertTrue(bodies.last().results().isEmpty())
    }

    @Test fun `one undo covers changes made shortly after each other`() {
        sync.mode = AgentSettingsMode.Small
        responses += listOf(pending(relaxTone), pending(), pending(request("req-2", "tone", "\"professional\"", "\"relaxed\"")))
        sync.sync()
        sync.sync()
        assertEquals("professional", values["tone"]?.content)
        assertEquals("Hermes changed tone", sync.notice.value!!.message)

        sync.undo(sync.notice.value!!)

        assertEquals("default", values["tone"]?.content)
        assertEquals(listOf("req-2" to "undone", "req-tone" to "undone"), bodies.last().results())
    }

    @Test fun `off also refuses a change that already waits`() {
        responses += pending(turnOnMemory)
        sync.sync()
        sync.mode = AgentSettingsMode.Off
        sync.resolve(sync.review.value, apply = true)

        assertEquals(JsonPrimitive(false), values["memory"])
        assertEquals(listOf("req-memory" to "refused"), bodies.last().results())
    }

    @Test fun `apply keeps a value the user changed while the request waited`() {
        responses += pending(relaxTone)
        sync.sync()

        values["tone"] = JsonPrimitive("professional")
        sync.resolve(sync.review.value, apply = true)

        assertEquals("professional", values["tone"]?.content)
        assertEquals(listOf("req-tone" to "conflict"), bodies.last().results())
    }

    @Test fun `dismissing a change leaves the setting and tells Hermes`() {
        responses += pending(turnOnMemory)
        sync.sync()
        sync.resolve(sync.review.value, apply = false)

        assertEquals(JsonPrimitive(false), values["memory"])
        assertTrue(sync.review.value.isEmpty())
        assertEquals(listOf("req-memory" to "dismissed"), bodies.last().results())
    }

    @Test fun `requests outside the list, with a bad value or already met change nothing`() {
        sync.mode = AgentSettingsMode.Small
        responses += pending(
            request("req-1", "calls.enabled", "true", "false"),
            request("req-2", "tone", "\"shouty\"", "\"default\""),
            request("req-3", "memory", "\"true\"", "false"),
            request("req-4", "tone", "\"relaxed\"", "\"professional\""),
            request("req-5", "memory", "false", "true"),
        )
        sync.sync()

        assertEquals(mapOf("tone" to JsonPrimitive("default"), "memory" to JsonPrimitive(false)), values)
        assertEquals(
            listOf("req-1" to "refused", "req-2" to "refused", "req-3" to "refused", "req-4" to "conflict", "req-5" to "applied"),
            bodies.last().results(),
        )
    }

    @Test fun `off refuses every request`() {
        sync.mode = AgentSettingsMode.Off
        responses += pending(relaxTone, turnOnMemory)
        sync.sync()

        assertEquals("default", values["tone"]?.content)
        assertTrue(sync.review.value.isEmpty())
        assertEquals(listOf("req-tone" to "refused", "req-memory" to "refused"), bodies.last().results())
    }

    @Test fun `an answer outlives a failed sync and a restart, and is decided once`() {
        responses += pending(turnOnMemory)
        sync.sync()
        duringRequest = { throw IOException("offline") }
        sync.resolve(sync.review.value, apply = true)
        duringRequest = {}

        val restarted = newSync()
        // The host still lists the request it hasn't heard the answer to.
        responses += pending(turnOnMemory)
        restarted.sync()

        assertEquals(listOf("req-memory" to "applied"), bodies.last().results())
        assertTrue(restarted.review.value.isEmpty())
        restarted.sync()
        assertTrue(bodies.last().results().isEmpty())
    }

    @Test fun `syncs asked for during a sync run after it, one per profile`() {
        val gate = CompletableDeferred<Unit>()
        duringRequest = { gate.await() }
        sync.sync()
        active = AgentSettingsTarget("home", "work")
        repeat(3) { sync.sync() }
        sync.sync("default")
        assertEquals(listOf("default"), profiles)
        gate.complete(Unit)

        assertEquals(listOf("default", "work", "default"), profiles)
    }

    @Test fun `a bot's request waits beside the active profile's and is answered to the bot`() {
        // Each sync asks both profiles, and the host lists what isn't answered yet.
        responses += listOf(pending(turnOnMemory), pending(relaxTone), pending(turnOnMemory))
        sync.sync()
        sync.sync("luna")
        assertEquals(listOf("req-memory", "req-tone"), sync.review.value.map { it.request.id })
        profiles.clear()
        bodies.clear()

        responses += pending(turnOnMemory)
        sync.resolve(sync.review.value.filter { it.target.profile == "luna" }, apply = true)

        assertEquals(listOf("default", "luna"), profiles)
        assertEquals(listOf(emptyList(), listOf("req-tone" to "applied")), bodies.map { it.results() })
        // Both now have the new value.
        assertEquals(listOf("relaxed", "relaxed"), bodies.map { it.tone() })
        assertEquals(listOf("req-memory"), sync.review.value.map { it.request.id })
    }

    @Test fun `every profile that has the settings hears of later changes`() {
        sync.sync()
        responses += pending(turnOnMemory)
        sync.sync("luna")
        duringRequest = { throw IOException("offline") }
        sync.resolve(sync.review.value, apply = true)
        duringRequest = {}
        profiles.clear()
        bodies.clear()

        sync.mode = AgentSettingsMode.Off
        sync.sync()

        assertEquals(setOf("default", "luna"), profiles.toSet())
        assertEquals(setOf("off"), bodies.map { it["mode"]?.jsonPrimitive?.content }.toSet())
        assertEquals(listOf("req-memory" to "applied"), bodies[profiles.indexOf("luna")].results())
    }

    @Test fun `waiting changes keep their order when one is answered`() {
        val ofLuna = pending(relaxTone.replace("req-tone", "req-luna"))
        responses += listOf(pending(turnOnMemory, relaxTone), ofLuna, pending(turnOnMemory, relaxTone))
        sync.sync()
        sync.sync("luna")
        responses += listOf(pending(relaxTone), ofLuna)
        sync.resolve(sync.review.value.take(1), apply = false)
        assertEquals(listOf("req-tone", "req-luna"), sync.review.value.map { it.request.id })
    }

    @Test fun `a host that keeps asking for more doesn't keep the sync going`() {
        sync.mode = AgentSettingsMode.Small
        repeat(10) { responses += pending(request("req-$it", "memory", "false", "true")) }
        sync.sync()
        assertEquals(3, bodies.size)
    }

    @Test fun `a small change for one profile reaches those synced before it`() {
        sync.mode = AgentSettingsMode.Small
        sync.sync("luna")
        profiles.clear()
        bodies.clear()
        // The active profile goes first and has nothing waiting; luna was asked while Conduit was closed.
        responses += listOf(pending(), pending(relaxTone))
        sync.sync()

        assertEquals(listOf("default", "luna", "luna", "default"), profiles)
        assertEquals(listOf("default", "default", "relaxed", "relaxed"), bodies.map { it.tone() })
    }

    @Test fun `two hosts that keep changing the same setting don't keep the sync going`() {
        sync.sync("luna")
        sync.mode = AgentSettingsMode.Small
        bodies.clear()
        duringRequest = {
            val now = values.getValue("tone").content
            val other = if (now == "relaxed") "professional" else "relaxed"
            responses += pending(request("req-${bodies.size}", "tone", "\"$other\"", "\"$now\""))
        }
        sync.sync()
        // Three turns for each of the two profiles, of three rounds each.
        assertEquals(18, bodies.size)
    }

    @Test fun `what a dashboard asked for goes with it`() {
        responses += pending(turnOnMemory)
        sync.sync()
        sync.leave()
        assertTrue(sync.review.value.isEmpty())

        // Left while its answer was under way: nothing is applied.
        sync.mode = AgentSettingsMode.Small
        responses += pending(relaxTone)
        duringRequest = { active = AgentSettingsTarget("work", "default") }
        sync.sync()
        assertEquals("default", values["tone"]?.content)
        assertNull(sync.notice.value)
    }

    @Test fun `nothing is sent to a host whose plugin doesn't serve it, or signed out`() {
        served = false
        sync.sync()
        served = true
        active = null
        sync.sync()
        assertTrue(bodies.isEmpty())
    }

    @Test fun `requests parse only when well formed`() {
        fun parse(json: String) = AgentSettingRequest.parse(Json.parseToJsonElement(json))
        assertEquals(JsonPrimitive(true), parse("""{"id":"req-1","key":"memory","value":true}""")?.value)
        assertNull(parse("""{"id":"req-1","key":"memory","value":true,"from":null}""")?.from)
        assertNotNull(parse(relaxTone))
        listOf(
            """{"id":"req-1","key":"tone"}""", """{"key":"tone","value":"relaxed"}""", """{"id":"req-1","key":"tone","value":null}""",
            """{"id":"req-1","key":"tone","value":["relaxed"]}""", """{"id":7,"key":"tone","value":"relaxed"}""", """"req-1"""",
        ).forEach { assertNull(it, parse(it)) }
    }
}
