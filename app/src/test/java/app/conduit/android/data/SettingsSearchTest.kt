package app.conduit.android.data

import app.conduit.android.data.SettingsDestination.*
import app.conduit.android.ui.SettingsSearchIndexRegistry
import app.conduit.android.ui.voiceLandingRevealMode
import app.conduit.android.voice.VoiceMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsSearchTest {

    @Before fun setUp() { AppStrings.resolver = null }
    @After fun tearDown() { AppStrings.resolver = null }

    private fun res(
        id: String,
        label: String,
        place: List<String> = emptyList(),
        page: SettingsDestination = VOICE,
        anchors: List<String> = emptyList(),
        words: List<String> = emptyList(),
    ) = SettingsSearchResult(id, label, place, page, anchors = anchors, words = words)

    @Test
    fun `folds case, diacritics, and full-width characters`() {
        assertEquals("reglages", SettingsSearchEngine.folded("Réglages"))
        assertEquals("uber", SettingsSearchEngine.folded("Über"))
        assertEquals("abc", SettingsSearchEngine.folded("ＡＢＣ"))

        val items = listOf(res("r1", "Réglages avancés", listOf("Cette application"), ADVANCED))
        assertEquals(listOf("r1"), SettingsSearchEngine.search(items, "reglages").map { it.id })
        assertEquals(listOf("r1"), SettingsSearchEngine.search(items, "AVANCES").map { it.id })
    }

    @Test
    fun `ranks prefix over word start over substring over breadcrumb and breaks ties by order`() {
        val items = listOf(
            res("breadcrumb", "Timeout", listOf("Voice")),
            res("substring", "Revoice audio", listOf("Audio")),
            res("word-start-1", "Classic voice", listOf("Audio")),
            res("word-start-2", "Audio/voice mode", listOf("Audio")),
            res("prefix-1", "Voice mode", listOf("Talk")),
            res("prefix-2", "Voice message", listOf("Dictation")),
        )
        assertEquals(
            listOf("prefix-1", "prefix-2", "word-start-1", "word-start-2", "substring", "breadcrumb"),
            SettingsSearchEngine.search(items, "voice").map { it.id },
        )
    }

    @Test
    fun `multi-word query matches across label, breadcrumb, and words`() {
        val items = listOf(
            res("speed", "Speed", listOf("Voice", "Read Aloud"), VOICE, listOf("Read Aloud", "Voice mode")),
            res("theme", "Theme", listOf("Appearance"), APPEARANCE, words = listOf("Dark", "Light", "System")),
        )
        assertEquals(listOf("speed"), SettingsSearchEngine.search(items, "voice speed").map { it.id })
        assertEquals(emptyList<String>(), SettingsSearchEngine.search(items, "voice nonexistent").map { it.id })
        assertEquals(listOf("theme"), SettingsSearchEngine.search(items, "dark").map { it.id })
        assertEquals(emptyList<String>(), SettingsSearchEngine.search(items, "   ").map { it.id })
    }

    @Test
    fun `deduplicates results by id keeping highest ranked occurrence`() {
        val items = listOf(
            res("dup", "Other", listOf("Theme"), APPEARANCE),
            res("dup", "Theme", listOf("Appearance"), APPEARANCE),
        )
        val matched = SettingsSearchEngine.search(items, "theme")
        assertEquals(1, matched.size)
        assertEquals("Theme", matched.single().label)
    }

    @Test
    fun `cardResults excludes hidden destinations, deduplicates equal page-card breadcrumbs, and appends page fallbacks`() {
        val cards = listOf(
            SettingsSearchCard(VOICE, "Classic", listOf("Push to talk")),
            SettingsSearchCard(PULSE, "Pulse", listOf("Enable Pulse")),
            SettingsSearchCard(CONNECTION, "Connection", listOf("Server")),
            SettingsSearchCard(DIAGNOSTICS, "Diagnostics"),
            SettingsSearchCard(APPEARANCE, "Theme", listOf("Theme"), mapOf("Theme" to listOf("Dark", "Light", "System"))),
        )
        val results = SettingsSearchEngine.cardResults(
            cards = cards,
            pageTitles = mapOf(VOICE to "Voice", CONNECTION to "Connection", APPEARANCE to "Appearance", DIAGNOSTICS to "Diagnostics"),
            pageFallbacks = mapOf(VOICE to "Voice mode"),
        )
        assertTrue(results.none { it.page == PULSE })
        assertTrue(results.none { it.page == DIAGNOSTICS })
        val ptt = results.first { it.label == "Push to talk" }
        assertEquals(listOf("Voice", "Classic"), ptt.place)
        assertEquals(listOf("Classic", "Voice mode"), ptt.anchors)

        val server = results.first { it.label == "Server" }
        assertEquals(listOf("Connection"), server.place)

        val themeEntries = results.filter { it.label == "Theme" }
        assertEquals(1, themeEntries.size)
        assertEquals(listOf("Dark", "Light", "System"), themeEntries.single().words)
    }

    @Test
    fun `voiceLandingRevealMode resolves mode-specific voice anchors without matching shared cards`() {
        assertEquals(VoiceMode.Classic, voiceLandingRevealMode(listOf("Classic", "Voice mode"), "Classic", "GPT-Live", "Speech server & Local Live"))
        assertEquals(VoiceMode.GptLive, voiceLandingRevealMode(listOf("GPT-Live", "Voice mode"), "Classic", "GPT-Live", "Speech server & Local Live"))
        assertEquals(VoiceMode.LocalLive, voiceLandingRevealMode(listOf("Speech server & Local Live", "Voice mode"), "Classic", "GPT-Live", "Speech server & Local Live"))
        assertNull(voiceLandingRevealMode(listOf("Read Aloud", "Voice mode"), "Classic", "GPT-Live", "Speech server & Local Live"))
    }

    @Test
    fun `fieldResults filters by ProfileConfigSchema and includes extra choices`() {
        val schema = ProfileConfigSchema(
            mapOf(
                "display.personality" to ProfileConfigField("string"),
                "agent.service_tier" to ProfileConfigField("string", listOf("normal", "fast")),
            ),
        )
        val modelResults = SettingsSearchEngine.fieldResults(
            MODEL, "Models & providers", listOf(SettingsFieldCard("Speed & limits", ProfileSettings.modelFields)), schema,
        )
        assertEquals(listOf("Fast mode"), modelResults.map { it.label })
        assertTrue("Always" in modelResults.single().words)
        assertEquals(listOf("Fast mode", "Speed & limits"), modelResults.single().anchors)

        val chatResults = SettingsSearchEngine.fieldResults(
            CHAT, "Chat",
            listOf(SettingsFieldCard("Hermes", ProfileSettings.chatFields, mapOf("display.personality" to ProfileSettings.builtInPersonalities))),
            schema,
        )
        assertTrue("Pirate" in chatResults.first { it.label == "Personality" }.words)
        assertTrue(chatResults.none { it.label == "Auto-archive stale chats" })
    }

    @Test
    fun `every anchored SettingsDestination has indexed entries and preset colors match Accent color`() {
        val homeOnly = setOf(PROFILE, SCHEDULED_JOBS, PROJECTS, WORKSPACE_FILES, ARTIFACTS, CONNECTION_SETUP)
        val pageTitles = SettingsDestination.entries.associateWith { it.name }
        val all = SettingsSearchEngine.cardResults(SettingsSearchIndexRegistry.cards(), pageTitles, SettingsSearchIndexRegistry.pageFallbacks()) +
            SettingsSearchIndexRegistry.profileFieldResults(pageTitles, ProfileConfigSchema())

        val missing = SettingsDestination.entries.filterNot { it in all.mapNotNull { r -> r.page }.toSet() || it in homeOnly }
        assertEquals("Every anchored SettingsDestination should be covered", emptyList<SettingsDestination>(), missing)
        assertTrue(all.all { it.id.isNotBlank() && it.label.isNotBlank() })
        assertEquals("Accent color", SettingsSearchEngine.search(all, "Amber").firstOrNull()?.label)
    }

    @Test
    fun `the assistant's floating bubble is found and opens at its card`() {
        val all = SettingsSearchEngine.cardResults(SettingsSearchIndexRegistry.cards(), mapOf(VOICE to "Voice"), SettingsSearchIndexRegistry.pageFallbacks())
        val bubble = SettingsSearchEngine.search(all, "bubble").first()
        assertEquals("Floating bubble", bubble.label)
        assertEquals(VOICE, bubble.page)
        assertEquals("Behavior", bubble.anchors.first())
    }

    @Test
    fun `permissions page is found by the things it lists and by adb`() {
        val results = SettingsSearchEngine.cardResults(
            SettingsSearchIndexRegistry.cards(),
            mapOf(PERMISSIONS to "Permissions"),
            SettingsSearchIndexRegistry.pageFallbacks(),
        )
        for (query in listOf("permissions", "camera", "microphone", "location", "notifications", "contacts", "calendar", "adb")) {
            assertTrue("expected '$query' to find Permissions", SettingsSearchEngine.search(results, query).any { it.page == PERMISSIONS })
        }
    }

    @Test
    fun `cardResults filters page-scoped excluded cards and rows without affecting other pages`() {
        val cards = listOf(
            SettingsSearchCard(PHONE, "Other profiles", listOf("Share with this host's other profiles")),
            SettingsSearchCard(PHONE, "People", listOf("Share the people you pick", "Let Hermes edit contacts")),
            SettingsSearchCard(HEALTH, "Other profiles"),
        )
        val results = SettingsSearchEngine.cardResults(
            cards = cards,
            pageTitles = mapOf(PHONE to "Calendar & phone", HEALTH to "Health"),
            excluding = setOf(PHONE to "Other profiles"),
            excludingRows = setOf(PHONE to "Let Hermes edit contacts"),
        )
        assertTrue(results.none { it.page == PHONE && it.label == "Other profiles" })
        assertTrue(results.any { it.page == HEALTH && it.label == "Other profiles" })
        assertTrue(results.any { it.page == PHONE && it.label == "Share the people you pick" })
        assertTrue(results.none { it.page == PHONE && it.label == "Let Hermes edit contacts" })
    }

    @Test
    fun `landing unclaim releases an interrupted claim so a replacement anchor can land`() = runTest {
        val landing = SettingsLandingController(MINI_APPS, listOf("On this phone"), this)
        landing.drew("On this phone")
        assertTrue(landing.claim("On this phone"))
        assertFalse(landing.claim("On this phone"))

        landing.unclaim("On this phone")
        assertTrue(landing.claim("On this phone"))
        landing.cancel()
    }

    @Test
    fun `landing claims primary anchor immediately`() = runTest {
        val landing = SettingsLandingController(APPEARANCE, listOf("Theme", "Appearance"), this)
        landing.drew("Theme")
        assertEquals("Theme", landing.target.value)
        assertTrue(landing.claim("Theme"))
        assertFalse(landing.claim("Theme"))
        landing.cancel()
    }

    @Test
    fun `landing settles on fallback after 1s and promotes to primary before 4s timeout`() = runTest {
        val landing = SettingsLandingController(VOICE, listOf("Classic", "Voice mode"), this)
        landing.drew("Voice mode")
        assertNull(landing.target.value)

        advanceTimeBy(999L); runCurrent()
        assertNull(landing.target.value)

        advanceTimeBy(1L); runCurrent()
        assertEquals("Voice mode", landing.target.value)
        assertTrue(landing.claim("Voice mode"))

        advanceTimeBy(1_000L)
        landing.drew("Classic")
        assertEquals("Classic", landing.target.value)
        assertTrue(landing.claim("Classic"))
        landing.cancel()
    }

    @Test
    fun `landing ignores primary arriving after 4s give-up timeout`() = runTest {
        val landing = SettingsLandingController(VOICE, listOf("Classic", "Voice mode"), this)
        landing.drew("Voice mode")
        advanceTimeBy(4_001L); runCurrent()
        assertEquals("Voice mode", landing.target.value)
        landing.drew("Classic")
        assertEquals("Voice mode", landing.target.value)
        landing.cancel()
    }

    @Test
    fun `landing erases removed fallback before settle completes and still accepts primary before 4s timeout`() = runTest {
        val landing = SettingsLandingController(VOICE, listOf("Classic", "Voice mode"), this)
        landing.drew("Voice mode")
        advanceTimeBy(500L)
        landing.erased("Voice mode")
        advanceTimeBy(600L); runCurrent()
        assertNull(landing.target.value)

        // Primary arriving after the erased fallback's settle window but before 4s still lands.
        advanceTimeBy(100L)
        landing.drew("Classic")
        assertEquals("Classic", landing.target.value)
        assertTrue(landing.claim("Classic"))
        landing.cancel()
    }
}
