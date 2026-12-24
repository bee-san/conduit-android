package app.conduit.android.data

import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GatewayDiagnosticsTest {
    private val asked = mutableListOf<String>()

    private fun load(answers: Map<String, String>) = runBlocking {
        GatewayDiagnostics.load(
            DashboardRequest { method, path, profile, query, _ ->
                synchronized(asked) { asked += "$method $path $profile $query" }
                Json.parseToJsonElement(answers[path] ?: throw DashboardHttpException(500, "no")).jsonObject
            },
            "mira",
        )
    }

    @Test
    fun `reads the gateway's status, the connectors set up and its log`() {
        val loaded = load(
            mapOf(
                "/api/status" to """{"gateway_running":true,"gateway_state":"running","version":"1.4.0","gateway_pid":812}""",
                "/api/messaging/platforms" to """{"platforms":[
                    {"id":"telegram","name":"Telegram","configured":true,"state":"connected","error_message":null},
                    {"id":"slack","name":"Slack","configured":true,"state":"failed","error_message":"refused token=abc123"},
                    {"id":"line","name":"Line","configured":false,"state":"disabled"}]}""",
                "/api/logs" to """{"lines":["gateway up\n","Authorization: Bearer abc.def"]}""",
            ),
        )
        assertEquals(GatewayDiagnostics.Status(true, "running", "1.4.0", 812), loaded.status)
        assertEquals(
            listOf(
                GatewayDiagnostics.Connector("Telegram", "connected", null),
                GatewayDiagnostics.Connector("Slack", "failed", "refused token=[redacted]"),
            ),
            loaded.connectors,
        )
        assertEquals(listOf("gateway up", "Authorization: Bearer [redacted]"), loaded.logs)
        assertEquals(setOf("GET /api/status mira []", "GET /api/messaging/platforms mira []", "GET /api/logs mira [(lines, 80), (component, gateway)]"), asked.toSet())
    }

    @Test
    fun `one part that can't be read leaves the others`() {
        val loaded = load(mapOf("/api/logs" to """{"lines":[]}"""))
        assertNull(loaded.status)
        assertNull(loaded.connectors)
        assertEquals(emptyList<String>(), loaded.logs)
    }
}
