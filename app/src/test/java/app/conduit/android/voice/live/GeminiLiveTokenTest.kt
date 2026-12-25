package app.conduit.android.voice.live

import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GeminiLiveTokenTest {
    private class Fake(val answer: (String, String) -> JsonObject) : DashboardRequest {
        val calls = mutableListOf<Triple<String, String, String>>()
        override suspend fun request(method: String, path: String, profile: String, query: List<Pair<String, String>>, body: JsonObject?): JsonObject {
            calls += Triple(method, path, profile)
            return answer(method, path)
        }
    }

    private fun obj(vararg pairs: Pair<String, Any>) = buildJsonObject {
        pairs.forEach { (k, v) -> when (v) { is Boolean -> put(k, v); else -> put(k, v.toString()) } }
    }

    @Test fun availabilityReadsTheModel() = runBlocking {
        val fake = Fake { _, _ -> obj("ok" to true, "available" to true, "model" to "gemini-4-live") }
        val a = GeminiLiveTokenClient(fake) { "work" }.availability()
        assertEquals(GeminiLiveAvailability.Available("gemini-4-live"), a)
        assertEquals(Triple("GET", "/api/plugins/conduit_push/gemini-live/status", "work"), fake.calls.single())
    }

    @Test fun availabilityKeepsTheHostsReason() {
        val a = GeminiLiveTokenClient.availability(obj("ok" to true, "available" to false, "reason" to "no_api_key"))
        assertEquals(GeminiLiveAvailability.Unavailable("no_api_key"), a)
        assertEquals(false, a.isAvailable)
    }

    @Test fun aMissingRouteMeansThePluginIsMissing() = runBlocking {
        val client = GeminiLiveTokenClient(Fake { _, _ -> throw DashboardHttpException(404, "") }) { "p" }
        assertEquals(GeminiLiveAvailability.PluginMissing, client.availability())
        try { client.freshToken(); fail() } catch (e: GeminiLiveTokenException) { assertTrue(e.message!!.isNotEmpty()) }
    }

    @Test fun otherErrorsPropagate() = runBlocking {
        val client = GeminiLiveTokenClient(Fake { _, _ -> throw DashboardHttpException(500, "boom") }) { "p" }
        try { client.availability(); fail() } catch (e: DashboardHttpException) { assertEquals(500, e.status) }
    }

    @Test fun tokenNeedsAWssUrl() {
        val good = GeminiLiveTokenClient.token(obj("ok" to true, "token" to "tok", "websocket_url" to "wss://g.example/ws?x=1", "voice" to "Puck"))
        assertEquals("models/gemini-4-live", good.model)
        assertEquals("wss://g.example/ws?x=1&access_token=tok", good.connectUrl)
        assertEquals("Puck", good.voice)
        listOf(
            obj("ok" to true, "token" to "t", "websocket_url" to "ws://insecure"),
            obj("ok" to true, "websocket_url" to "wss://x"),
            obj("ok" to true, "token" to "", "websocket_url" to "wss://x"),
        ).forEach {
            try { GeminiLiveTokenClient.token(it); fail() } catch (_: GeminiLiveTokenException) {}
        }
        try { GeminiLiveTokenClient.token(obj("ok" to false, "reason" to "no_api_key")); fail() } catch (_: GeminiLiveTokenException) {}
    }

    @Test fun tokenUrlKeepsAnExistingAccessToken() {
        val t = GeminiLiveToken("tok", "m", "wss://g/ws?access_token=already", null)
        assertEquals("wss://g/ws?access_token=already", t.connectUrl)
        assertEquals("wss://g/ws?access_token=a%2Bb", GeminiLiveToken("a+b", "m", "wss://g/ws", null).connectUrl)
    }

    @Test fun personalityIsTrimmedAndBounded() {
        assertNull(GeminiLiveTokenClient.personality(obj("ok" to true, "available" to false, "text" to "x")))
        assertNull(GeminiLiveTokenClient.personality(obj("ok" to true, "available" to true, "text" to "   ")))
        assertEquals("kind", GeminiLiveTokenClient.personality(obj("ok" to true, "available" to true, "text" to "  kind \n")))
        val long = "a".repeat(9000)
        assertEquals(8000, GeminiLiveTokenClient.personality(obj("ok" to true, "available" to true, "text" to long))!!.length)
    }

    @Test fun personalityFailuresAreQuiet() = runBlocking {
        assertNull(GeminiLiveTokenClient(Fake { _, _ -> throw DashboardHttpException(404, "") }) { "p" }.personality())
    }

    @Test fun availabilityReadsOptionalAuthAndVoice() {
        val gemini = GeminiLiveTokenClient.availability(
            obj("ok" to true, "available" to true, "model" to "gemini-4-live", "auth" to "ai_ultra", "voice" to "Puck"),
        )
        assertEquals(GeminiLiveAvailability.Available("gemini-4-live", auth = "ai_ultra", voice = "Puck"), gemini)

        val grok = GeminiLiveTokenClient.availability(
            obj("ok" to true, "available" to true, "model" to "grok-2-live", "auth" to "supergrok", "voice" to "Ara"),
            DirectLiveProvider.Grok,
        )
        assertEquals(GeminiLiveAvailability.Available("grok-2-live", auth = "supergrok", voice = "Ara"), grok)
    }

    @Test fun disabledPlugin404ReportsUnavailableNotPluginMissing() = runBlocking {
        val client = GeminiLiveTokenClient(
            Fake { _, _ -> throw DashboardHttpException(404, "Plugin conduit_push is disabled for this profile") },
        ) { "p" }
        assertEquals(
            GeminiLiveAvailability.Unavailable("Plugin conduit_push is disabled for this profile"),
            client.availability(),
        )
        try {
            client.freshToken()
            fail()
        } catch (e: GeminiLiveTokenException) {
            assertTrue(e.message!!.contains("disabled"))
        }
    }

    @Test fun oauthAndBearerTokensAuthenticateViaUpgradeHeaderNotQuery() {
        val response = buildJsonObject {
            put("ok", true)
            put("token", "oauth-access-secret")
            put("websocket_url", "wss://us-central1-aiplatform.googleapis.com/ws/google.cloud.aiplatform.v1beta1.LlmBidiService/BidiGenerateContent")
            put("model", "gemini-4-live")
            put("auth", "ai_ultra")
            put("auth_type", "bearer")
            putJsonObject("headers") {
                put("x-goog-user-project", "my-project")
                put("Host", "evil.example")
                put("Sec-WebSocket-Key", "bad")
                put("Cookie", "session=bad")
                put("Authorization", "Bearer should-not-override")
                put("X-Bad-Value", "one\r\nInjected: two")
            }
        }
        val token = GeminiLiveTokenClient.token(response)
        assertEquals(GeminiLiveAuthMode.BearerHeader, token.authMode)
        assertEquals("ai_ultra", token.auth)
        assertEquals(
            "wss://us-central1-aiplatform.googleapis.com/ws/google.cloud.aiplatform.v1beta1.LlmBidiService/BidiGenerateContent",
            token.connectUrl,
        )
        assertFalse(token.connectUrl.contains("oauth-access-secret"))
        assertEquals(
            mapOf(
                "x-goog-user-project" to "my-project",
                "Authorization" to "Bearer oauth-access-secret",
            ),
            token.upgradeHeaders,
        )

        val request = GeminiLiveSession.buildWebSocketRequest(token)
        assertEquals("us-central1-aiplatform.googleapis.com", request.url.host)
        assertEquals("/ws/google.cloud.aiplatform.v1beta1.LlmBidiService/BidiGenerateContent", request.url.encodedPath)
        assertNull(request.url.queryParameter("access_token"))
        assertNull(request.url.queryParameter("key"))
        assertEquals("Bearer oauth-access-secret", request.header("Authorization"))
        assertEquals("my-project", request.header("x-goog-user-project"))
        assertNull(request.header("Cookie"))
        assertNull(request.header("Host"))
    }

    @Test fun googleYa29OAuthTokenAutomaticallyUsesBearerHeader() {
        val token = GeminiLiveTokenClient.token(
            obj(
                "ok" to true,
                "token" to "ya29.a0AfH6SMC_test_token",
                "websocket_url" to "wss://generativelanguage.googleapis.com/ws/BidiGenerateContent",
            ),
        )
        assertEquals(GeminiLiveAuthMode.BearerHeader, token.authMode)
        assertEquals("wss://generativelanguage.googleapis.com/ws/BidiGenerateContent", token.connectUrl)
        assertEquals("Bearer ya29.a0AfH6SMC_test_token", token.upgradeHeaders["Authorization"])
    }

    @Test fun apiKeyQueryAuthAppendsKeyOnceAndEphemeralRequestHasNoAuthorizationHeader() {
        val apiKeyToken = GeminiLiveTokenClient.token(
            obj(
                "ok" to true,
                "token" to "AIzaSecret",
                "auth_type" to "key",
                "websocket_url" to "wss://generativelanguage.googleapis.com/ws/BidiGenerateContent",
            ),
        )
        assertEquals(GeminiLiveAuthMode.ApiKeyQuery, apiKeyToken.authMode)
        assertEquals(
            "wss://generativelanguage.googleapis.com/ws/BidiGenerateContent?key=AIzaSecret",
            apiKeyToken.connectUrl,
        )
        val keyReq = GeminiLiveSession.buildWebSocketRequest(apiKeyToken)
        assertNull(keyReq.header("Authorization"))

        val ephemeral = GeminiLiveTokenClient.token(
            obj(
                "ok" to true,
                "token" to "ephem-123",
                "websocket_url" to "wss://generativelanguage.googleapis.com/ws/BidiGenerateContentConstrained",
            ),
        )
        assertEquals(GeminiLiveAuthMode.AccessTokenQuery, ephemeral.authMode)
        val ephReq = GeminiLiveSession.buildWebSocketRequest(ephemeral)
        assertEquals("generativelanguage.googleapis.com", ephReq.url.host)
        assertEquals("/ws/BidiGenerateContentConstrained", ephReq.url.encodedPath)
        assertEquals("ephem-123", ephReq.url.queryParameter("access_token"))
        assertNull(ephReq.header("Authorization"))
    }

    @Test fun tokenToStringRedactsSecretAndCleartextNeverEmitsUpgradeHeaders() {
        val secret = "ya29.super-secret-value"
        val secureToken = GeminiLiveToken(
            token = secret,
            model = "gemini-4-live",
            webSocketUrl = "wss://generativelanguage.googleapis.com/ws",
            voice = "Puck",
            authMode = GeminiLiveAuthMode.BearerHeader,
            auth = "ai_ultra",
        )
        assertFalse(secureToken.toString().contains(secret))
        assertTrue(secureToken.toString().contains("<redacted>"))

        val cleartextToken = GeminiLiveToken(
            token = secret,
            model = "gemini-4-live",
            webSocketUrl = "ws://127.0.0.1:8080/ws",
            voice = null,
            authMode = GeminiLiveAuthMode.BearerHeader,
        )
        assertTrue(cleartextToken.upgradeHeaders.isEmpty())
    }

    @Test fun onlyGeminiAndQwenOutsideATokenPlanSeePhotos() {
        fun token(provider: DirectLiveProvider, url: String) = GeminiLiveToken("t", "m", url, voice = null, provider = provider)
        assertTrue(token(DirectLiveProvider.Gemini, "wss://generativelanguage.googleapis.com/ws").takesPhotos)
        assertTrue(token(DirectLiveProvider.Qwen, "wss://ws-1.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime").takesPhotos)
        assertFalse(token(DirectLiveProvider.Qwen, "wss://token-plan.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime").takesPhotos)
        assertFalse(token(DirectLiveProvider.Grok, "").takesPhotos)
    }
}
