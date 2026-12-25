package app.conduit.android.data

import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** Settings > Voice's "Listens with" picker (Hermes `stt.provider`), per bot or for all bots. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpeechToTextTest {

    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        runCatching {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private fun api(): SpeechToTextApi = SpeechToTextApi(
        ProfileConfigApi(DashboardHttp(server.url("/").toString().trimEnd('/'), AuthMode.Token("tok"), client)),
    )

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun schemaWithOptions(vararg options: String): ProfileConfigSchema =
        ProfileConfigSchema.fromJson(
            obj(
                """{"fields":{"stt.provider":{"type":"string","options":${
                    JsonArray(options.map { JsonPrimitive(it) })
                }}}}""",
            ),
        )

    // -- config parse -------------------------------------------------------

    @Test
    fun `a set provider is trimmed and appended when the schema options lack it`() {
        val config = SpeechToTextConfig.parse(
            obj("""{"stt":{"provider":" qwen3 "}}"""),
            schemaWithOptions("local", "openai"),
        )
        assertEquals("qwen3", config.provider)
        assertEquals(listOf("local", "openai", "qwen3"), config.options)
    }

    @Test
    fun `a provider already in the options is not duplicated`() {
        val config = SpeechToTextConfig.parse(
            obj("""{"stt":{"provider":"openai"}}"""),
            schemaWithOptions("local", "openai", "qwen3"),
        )
        assertEquals("openai", config.provider)
        assertEquals(listOf("local", "openai", "qwen3"), config.options)
    }

    @Test
    fun `blank and non-string providers read as unset`() {
        val blank = SpeechToTextConfig.parse(
            obj("""{"stt":{"provider":"  "}}"""),
            schemaWithOptions("local", "openai"),
        )
        assertNull(blank.provider)
        assertEquals(listOf("local", "openai"), blank.options)

        val number = SpeechToTextConfig.parse(
            obj("""{"stt":{"provider":7}}"""),
            schemaWithOptions("local"),
        )
        assertNull(number.provider)
        assertEquals(listOf("local"), number.options)
    }

    @Test
    fun `an unset provider and missing stt section read as null`() {
        val unset = SpeechToTextConfig.parse(
            obj("""{"model":"m"}"""),
            schemaWithOptions("local", "openai"),
        )
        assertNull(unset.provider)
        assertEquals(listOf("local", "openai"), unset.options)

        val notObject = SpeechToTextConfig.parse(
            obj("""{"stt":"local"}"""),
            schemaWithOptions("local"),
        )
        assertNull(notObject.provider)
    }

    @Test
    fun `blank and repeated schema options are dropped in first-seen order`() {
        val config = SpeechToTextConfig.parse(
            obj("""{"stt":{"provider":"qwen3"}}"""),
            schemaWithOptions("local", "  ", "", "local", "openai"),
        )
        assertEquals(listOf("local", "openai", "qwen3"), config.options)
    }

    // -- API ----------------------------------------------------------------

    @Test
    fun `load reads the config and the schema for the named profile`() = kotlinx.coroutines.runBlocking {
        server.enqueue(MockResponse().setBody("""{"stt":{"provider":"local"}}"""))
        server.enqueue(
            MockResponse().setBody("""{"fields":{"stt.provider":{"type":"string","options":["local","openai","qwen3"]}}}"""),
        )

        val loaded = api().load("work")

        assertEquals("local", loaded.provider)
        assertEquals(listOf("local", "openai", "qwen3"), loaded.options)
        val config = server.takeRequest()
        assertEquals("GET", config.method)
        assertEquals("/api/config?profile=work", config.path)
        val schema = server.takeRequest()
        assertEquals("GET", schema.method)
        assertEquals("/api/config/schema?profile=work", schema.path)
    }

    @Test
    fun `pick changes only stt provider and keeps stt providers and other sections`() = kotlinx.coroutines.runBlocking {
        val before = """{"model":"m","stt":{"provider":"local","enabled":true,"providers":{"qwen3":{"command":"qwen3-tts"}},"local":{"model":"base"}},"tts":{"provider":"edge"}}"""
        val after = """{"model":"m","stt":{"provider":"qwen3","enabled":true,"providers":{"qwen3":{"command":"qwen3-tts"}},"local":{"model":"base"}},"tts":{"provider":"edge"}}"""
        server.enqueue(MockResponse().setBody(before))
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody(after))
        server.enqueue(
            MockResponse().setBody("""{"fields":{"stt.provider":{"type":"string","options":["local","qwen3"]}}}"""),
        )

        val confirmed = api().pick("work", "qwen3")

        assertEquals("qwen3", confirmed.provider)
        assertEquals(listOf("local", "qwen3"), confirmed.options)
        val get = server.takeRequest()
        assertEquals("GET", get.method)
        assertEquals("/api/config?profile=work", get.path)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/config?profile=work", put.path)
        val body = Json.parseToJsonElement(put.body.readUtf8()).jsonObject
        assertEquals("work", body["profile"]!!.jsonPrimitive.content)
        assertEquals(obj(after), body["config"])
        assertEquals("GET", server.takeRequest().method)
        val schema = server.takeRequest()
        assertEquals("GET", schema.method)
        assertEquals("/api/config/schema?profile=work", schema.path)
    }

    // -- model --------------------------------------------------------------

    private fun config(provider: String?, vararg options: String) =
        SpeechToTextConfig(provider, options.toList())

    private class FakeBackend(
        var loadedByProfile: Map<String, SpeechToTextConfig> = emptyMap(),
    ) : SpeechToTextBackend {
        val loads = mutableListOf<String>()
        val picks = mutableListOf<Pair<String, String>>()
        var failLoadProfiles: Set<String> = emptySet()
        var failPickProfiles: Set<String> = emptySet()
        var confirmedByProfile: Map<String, SpeechToTextConfig> = emptyMap()
        var pickGate: CompletableDeferred<Unit>? = null

        override suspend fun load(profile: String): SpeechToTextConfig {
            loads += profile
            if (profile in failLoadProfiles) throw IOException("down")
            return loadedByProfile[profile] ?: throw IOException("unknown profile $profile")
        }

        override suspend fun pick(profile: String, provider: String): SpeechToTextConfig {
            picks += profile to provider
            pickGate?.await()
            if (profile in failPickProfiles) throw IOException("refused")
            confirmedByProfile[profile]?.let { return it }
            val current = loadedByProfile[profile] ?: throw IOException("unknown profile $profile")
            val updated = current.copy(provider = provider)
            loadedByProfile = loadedByProfile + (profile to updated)
            return updated
        }
    }

    private fun TestScope.model(
        fake: FakeBackend,
        roster: List<String> = listOf("default", "conduit-chan", "mira"),
        initial: String = roster.first(),
    ) = SpeechToTextModel(this, fake, initial) { roster }

    @Test
    fun `all bots shares a provider when every bot loaded and they match`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local", "qwen3"),
                "b" to config("local", "local", "openai"),
            ),
        )
        val model = model(fake, roster = listOf("a", "b"))
        model.load()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("a", "b"), state.profiles)
        assertNull(state.selectedProfile)
        assertTrue(state.allLoaded)
        assertFalse(state.mixed)
        assertEquals("local", state.selectedProvider)
        assertEquals(listOf("local", "qwen3", "openai"), state.options)
    }

    @Test
    fun `all bots shows mixed and no selection when loaded providers differ`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local", "qwen3"),
                "b" to config("qwen3", "local", "qwen3"),
            ),
        )
        val model = model(fake, roster = listOf("a", "b"))
        model.load()
        advanceUntilIdle()

        val state = model.state.value
        assertNull(state.selectedProfile)
        assertTrue(state.mixed)
        assertNull(state.selectedProvider)
    }

    @Test
    fun `all bots writes every bot that has it and names one that lacks it`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local", "qwen3"),
                "b" to config("openai", "openai", "qwen3"),
                "c" to config("local", "local", "openai"),
            ),
        )
        val model = model(fake, roster = listOf("a", "b", "c"))
        model.load()
        advanceUntilIdle()
        assertEquals(listOf("local", "qwen3", "openai"), model.state.value.options)

        model.pick("qwen3")
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("a" to "qwen3", "b" to "qwen3"), fake.picks)
        assertEquals("qwen3", state.byProfile["a"]?.provider)
        assertEquals("qwen3", state.byProfile["b"]?.provider)
        assertEquals("local", state.byProfile["c"]?.provider)
        assertEquals(listOf("c"), state.unavailable)
        assertTrue(state.saveFailed.isEmpty())
        assertNull(state.savingProvider)
    }

    @Test
    fun `one failed write leaves that bots old value and still saves the others`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local", "qwen3"),
                "b" to config("local", "local", "qwen3"),
                "c" to config("local", "local", "qwen3"),
            ),
        ).apply { failPickProfiles = setOf("b") }
        val model = model(fake, roster = listOf("a", "b", "c"))
        model.load()
        advanceUntilIdle()

        model.pick("qwen3")
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(
            listOf("a" to "qwen3", "b" to "qwen3", "c" to "qwen3"),
            fake.picks,
        )
        assertEquals("qwen3", state.byProfile["a"]?.provider)
        assertEquals("local", state.byProfile["b"]?.provider)
        assertEquals("qwen3", state.byProfile["c"]?.provider)
        assertEquals(listOf("b"), state.saveFailed)
        assertTrue(state.unavailable.isEmpty())
    }

    @Test
    fun `an unconfirmed re-read counts as failed and keeps the old provider`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf("default" to config("local", "local", "qwen3")),
        ).apply {
            confirmedByProfile = mapOf("default" to config("local", "local", "qwen3"))
        }
        val model = model(fake, roster = listOf("default"))
        model.load()
        advanceUntilIdle()

        model.pick("qwen3")
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("default" to "qwen3"), fake.picks)
        assertEquals("local", state.byProfile["default"]?.provider)
        assertEquals(listOf("default"), state.saveFailed)
        assertNull(state.savingProvider)
    }

    @Test
    fun `a failed read is never written and goes in save failed`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local", "qwen3"),
                "b" to config("openai", "openai", "qwen3"),
            ),
        ).apply { failLoadProfiles = setOf("b") }
        val model = model(fake, roster = listOf("a", "b"))
        model.load()
        advanceUntilIdle()

        val loaded = model.state.value
        assertEquals(setOf("a"), loaded.byProfile.keys)
        assertEquals(setOf("b"), loaded.loadFailed)
        assertNull(loaded.selectedProvider)
        assertFalse(loaded.mixed)

        model.pick("qwen3")
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("a" to "qwen3"), fake.picks)
        assertEquals(listOf("b"), state.saveFailed)
        assertNull(state.byProfile["b"])
        assertEquals("qwen3", state.byProfile["a"]?.provider)
    }

    @Test
    fun `single bot opens on that bot and has no All bots choice`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf("only" to config("local", "local", "qwen3")),
        )
        val model = model(fake, initial = "only", roster = listOf("only"))
        model.load()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("only"), state.profiles)
        assertEquals("only", state.selectedProfile)

        model.select(null)
        assertEquals("only", model.state.value.selectedProfile)
    }

    @Test
    fun `roster failure falls back to the active bot alone`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf("conduit-chan" to config("local", "local", "qwen3")),
        )
        val model = SpeechToTextModel(this, fake, "conduit-chan") { throw IOException("down") }
        model.load()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("conduit-chan"), state.profiles)
        assertEquals("conduit-chan", state.selectedProfile)
        assertEquals(listOf("conduit-chan"), fake.loads)
        assertEquals("local", state.byProfile["conduit-chan"]?.provider)
    }

    @Test
    fun `an empty roster falls back to the active bot alone`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf("default" to config("local", "local", "qwen3")),
        )
        val model = SpeechToTextModel(this, fake, "default") { emptyList() }
        model.load()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("default"), state.profiles)
        assertEquals("default", state.selectedProfile)
        assertEquals(listOf("default"), fake.loads)
    }

    @Test
    fun `the roster always includes the active bot`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "default" to config("local", "local", "qwen3"),
                "other" to config("openai", "local", "openai"),
            ),
        )
        val model = SpeechToTextModel(this, fake, "default") { listOf("other") }
        model.load()
        advanceUntilIdle()

        assertEquals(listOf("default", "other"), model.state.value.profiles)
    }

    @Test
    fun `a second pick while saving is ignored`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf("default" to config("local", "local", "qwen3", "openai")),
        ).apply { pickGate = CompletableDeferred() }
        val model = model(fake, roster = listOf("default"))
        model.load()
        advanceUntilIdle()

        model.pick("qwen3")
        advanceUntilIdle()
        assertEquals("qwen3", model.state.value.savingProvider)

        model.pick("openai")
        advanceUntilIdle()
        assertEquals(listOf("default" to "qwen3"), fake.picks)

        fake.pickGate?.complete(Unit)
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("default" to "qwen3"), fake.picks)
        assertEquals("qwen3", state.byProfile["default"]?.provider)
        assertNull(state.savingProvider)
    }

    @Test
    fun `picking for one bot leaves the others alone`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local", "qwen3"),
                "b" to config("local", "local", "qwen3"),
                "c" to config("local", "local", "qwen3"),
            ),
        )
        val model = model(fake, roster = listOf("a", "b", "c"))
        model.load()
        advanceUntilIdle()
        model.select("b")
        advanceUntilIdle()

        model.pick("qwen3")
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(listOf("b" to "qwen3"), fake.picks)
        assertEquals("b", state.selectedProfile)
        assertEquals("local", state.byProfile["a"]?.provider)
        assertEquals("qwen3", state.byProfile["b"]?.provider)
        assertEquals("local", state.byProfile["c"]?.provider)
        assertTrue(state.saveFailed.isEmpty())
        assertTrue(state.unavailable.isEmpty())
    }

    @Test
    fun `select clears save failed and unavailable and ignores unknown bots`() = runTest {
        val fake = FakeBackend(
            loadedByProfile = mapOf(
                "a" to config("local", "local"),
                "b" to config("openai", "openai", "qwen3"),
            ),
        ).apply { failPickProfiles = setOf("b") }
        val model = model(fake, roster = listOf("a", "b"))
        model.load()
        advanceUntilIdle()

        model.pick("qwen3")
        advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.unavailable)
        assertEquals(listOf("b"), model.state.value.saveFailed)

        model.select("nope")
        assertEquals(listOf("a"), model.state.value.unavailable)
        assertEquals(listOf("b"), model.state.value.saveFailed)

        model.select("a")
        assertTrue(model.state.value.unavailable.isEmpty())
        assertTrue(model.state.value.saveFailed.isEmpty())
        assertEquals("a", model.state.value.selectedProfile)
    }

    // -- names --------------------------------------------------------------

    @Test
    fun `speech to text names map built-ins and keep custom ids as written`() {
        assertEquals("Local Whisper", speechToTextName("local"))
        assertEquals("OpenAI", speechToTextName("openai"))
        assertEquals("Groq", speechToTextName("groq"))
        assertEquals("Mistral", speechToTextName("mistral"))
        assertEquals("xAI", speechToTextName("xai"))
        assertEquals("ElevenLabs", speechToTextName("elevenlabs"))
        assertEquals("Gemini", speechToTextName("gemini"))
        assertEquals("DeepInfra", speechToTextName("deepinfra"))
        assertEquals("Nous Subscription", speechToTextName("nous"))
        assertEquals("Local command", speechToTextName("local_command"))
        assertEquals("qwen3", speechToTextName("qwen3"))
    }
}
