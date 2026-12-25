package app.conduit.android.voice.live

import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GptLiveClientTest {
    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private class Host(val answer: (JsonObject?) -> JsonObject) : DashboardRequest {
        var call = ""
        var body: JsonObject? = null
        override suspend fun request(method: String, path: String, profile: String, query: List<Pair<String, String>>, body: JsonObject?): JsonObject {
            call = "$method $path $profile"
            this.body = body
            return answer(body)
        }
    }

    private fun client(host: Host) = GptLiveClient(host) { "work" }
    private fun refusing(status: Int, detail: String) = client(Host { throw DashboardHttpException(status, detail) })
    private fun GptLiveClient.create(billing: GptLiveBilling = GptLiveBilling.Subscription) = runBlocking {
        createSession("offer", billing, emptyList(), voice = null, briefing = "rules")
    }

    private val status = """{"ok":true,"available":true,"auth":"subscription","model":"gpt-live-1-codex","voice":"cove",
        "api":{"available":false,"auth":"api","reason":"Off for this profile."}}"""

    @Test fun eachBillingHasItsOwnReadiness() = runBlocking {
        val host = Host { obj(status) }
        assertEquals(GptLiveAvailability.Available("gpt-live-1-codex", "cove"), client(host).availability(GptLiveBilling.Subscription))
        assertEquals("GET /api/plugins/conduit_push/gpt-live/status work", host.call)
        assertEquals(GptLiveAvailability.Unavailable("Off for this profile."), client(host).availability(GptLiveBilling.Api))
    }

    @Test fun aHostThatNamesAnotherPayerIsNotAvailable() {
        val api = obj("""{"ok":true,"available":true,"auth":"api","model":"m"}""")
        assertTrue(GptLiveClient.availability(api, GptLiveBilling.Subscription) is GptLiveAvailability.Unavailable)
        val old = obj("""{"ok":true,"available":true,"auth":"subscription","model":"m"}""")
        assertTrue(GptLiveClient.availability(old, GptLiveBilling.Api) is GptLiveAvailability.Unavailable)
    }

    @Test fun aMissingRouteMeansThePluginIsMissing() = runBlocking {
        assertEquals(GptLiveAvailability.PluginMissing, refusing(404, "Not Found").availability(GptLiveBilling.Subscription))
        val off = "The plugin is disabled for this profile"
        assertEquals(GptLiveAvailability.Unavailable(off), refusing(404, off).availability(GptLiveBilling.Subscription))
    }

    @Test fun theOfferNamesWhoPays() {
        val host = Host { obj("""{"ok":true,"auth":"api","transport":{"type":"webrtc","sdp":"v=0 answer"},"voice":"cedar","briefing_applied":true}""") }
        val turn = GptLiveProtocol.historyItem(isUser = true, "hi")
        val answer = runBlocking { client(host).createSession("v=0 offer", GptLiveBilling.Api, listOf(turn), "cedar", "rules") }
        assertEquals("POST /api/plugins/conduit_push/gpt-live/session work", host.call)
        assertEquals(
            obj("""{"sdp":"v=0 offer","billing":"api","briefing":"rules","voice":"cedar",
                "history":[{"type":"message","role":"user","content":[{"type":"input_text","text":"hi"}]}]}"""),
            host.body,
        )
        assertEquals("v=0 answer", answer.sdp)
        assertEquals(GptLiveProtocol.Dialect.Ga, answer.dialect)
        assertTrue(answer.briefingApplied)
    }

    @Test fun anAnswerBilledToAnyoneElseIsRefused() {
        for ((asked, billed) in listOf(GptLiveBilling.Subscription to "api", GptLiveBilling.Api to "subscription")) {
            val host = Host { obj("""{"ok":true,"auth":"$billed","transport":{"type":"webrtc","sdp":"v=0"}}""") }
            assertTrue(assertThrows(GptLiveException::class.java) { client(host).create(asked) }.isTerminal)
        }
    }

    @Test fun anAnswerWithoutUsableSdpIsRefused() {
        listOf("""{"type":"webrtc","sdp":"nope"}""", """{"type":"websocket","sdp":"v=0"}""", "{}").forEach { transport ->
            val host = Host { obj("""{"ok":true,"auth":"subscription","transport":$transport}""") }
            assertFalse(assertThrows(GptLiveException::class.java) { client(host).create() }.isTerminal)
        }
    }

    @Test fun codexsGaEndpointNeverTakesTheBriefing() {
        val answer = GptLiveClient.answer(
            obj("""{"ok":true,"auth":"subscription","events":"ga","briefing_applied":true,"briefing_rest":"x","voice_instructions":"Slowly.",
                "transport":{"type":"webrtc","sdp":"v=0"}}"""),
            GptLiveBilling.Subscription,
        )
        assertEquals(GptLiveProtocol.Dialect.Ga, answer.dialect)
        assertFalse(answer.briefingApplied)
        assertNull(answer.briefingRest)
        assertEquals("Slowly.", answer.voiceInstructions)
    }

    @Test fun framelessKeepsWhatIsLeftOfTheBriefing() {
        val answer = GptLiveClient.answer(
            obj("""{"ok":true,"auth":"subscription","briefing_applied":true,"briefing_rest":"the rest","transport":{"type":"webrtc","sdp":"v=0"}}"""),
            GptLiveBilling.Subscription,
        )
        assertEquals(GptLiveProtocol.Dialect.Frameless, answer.dialect)
        assertEquals("the rest", answer.briefingRest)
    }

    @Test fun theHostsRefusalIsShownInItsOwnWords() {
        val limit = "GPT-Live's daily limit is reached. No API fallback was used."
        val cases = listOf(
            Triple(429, limit, true),
            Triple(429, "Slow down", false),
            Triple(403, "Sign in again", true),
            Triple(502, "OpenAI answered HTTP 401", true),
            Triple(504, "GPT-Live session timed out", false),
        )
        for ((status, detail, terminal) in cases) {
            val error = assertThrows(GptLiveException::class.java) { refusing(status, detail).create() }
            assertEquals(detail, error.message)
            assertEquals(detail, terminal, error.isTerminal)
        }
        assertThrows(DashboardHttpException::class.java) { refusing(0, "offline").create() }
        // A lapsed sign-in comes without the host's words, and trying again doesn't help either.
        assertTrue(assertThrows(GptLiveException::class.java) { refusing(401, "").create() }.isTerminal)
        assertThrows(DashboardHttpException::class.java) { refusing(502, "").create() }
    }
}
