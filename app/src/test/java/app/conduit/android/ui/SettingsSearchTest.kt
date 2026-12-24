package app.conduit.android.ui

import app.conduit.android.data.AppStrings
import app.conduit.android.data.ProfileConfigField
import app.conduit.android.data.ProfileConfigSchema
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Settings search's matching and what it searches (iOS `SettingsSearchTests`). */
class SettingsSearchTest {
    @Before @After fun english() { AppStrings.resolver = null }

    private fun result(label: String, vararg place: String = arrayOf("Voice"), words: List<String> = emptyList()) =
        SettingsSearchResult(SettingsPage.VOICE, label, place.toList(), words = words)

    private fun List<SettingsSearchResult>.find(query: String) = SettingsSearch(this).search(query).map { it.label }

    private fun settings(vararg pages: Pair<SettingsPage, String>, schema: ProfileConfigSchema = ProfileConfigSchema()) =
        SettingsSearch.settings(pages.toMap(), schema)

    @Test fun `every word must match, ignoring case and accents`() {
        val results = listOf(
            result("Push to talk", "Voice", "Conversation"),
            result("Réglages avancés", "Advanced"),
            result("Theme", "Appearance"),
        )
        assertEquals(listOf("Push to talk"), results.find("TALK conversation"))
        assertEquals(listOf("Réglages avancés"), results.find("reglages"))
        assertEquals(emptyList<String>(), results.find("talk theme"))
        assertEquals(emptyList<String>(), results.find("   "))
    }

    @Test fun `labels starting with the query come first`() {
        val results = listOf(
            result("Ask before sending to Hermes", words = listOf("wake")),
            result("Listen for a wake phrase"),
            result("Wake phrase"),
            result("Awakens"),
        )
        assertEquals(listOf("Wake phrase", "Listen for a wake phrase", "Awakens", "Ask before sending to Hermes"), results.find("wake"))
    }

    @Test fun `quote marks end a label word`() {
        assertEquals(listOf("Where \"Do it\" opens", "Undo items"), listOf(result("Undo items"), result("Where \"Do it\" opens")).find("do"))
    }

    @Test fun `the same row is listed once`() {
        assertEquals(listOf("Speed"), listOf(result("Speed"), result("Speed")).find("speed"))
    }

    @Test fun `rows are listed under their card, on the pages home shows only`() {
        val results = settings(SettingsPage.VOICE to "Voice")
        assertTrue(results.all { it.page == SettingsPage.VOICE && it.place.first() == "Voice" })
        val pushToTalk = results.single { it.label == "Push to talk" }
        assertEquals(listOf("Voice", "Classic"), pushToTalk.place)
        // Another voice mode's card isn't drawn: the page lands on what changes the mode.
        assertEquals(listOf("Push to talk", "Classic", "Voice mode"), pushToTalk.titles)
        assertTrue(settings().isEmpty())
    }

    @Test fun `a card on a page a row opens lands on that row's card`() {
        val lock = settings(SettingsPage.VOICE to "Voice").single { it.label == "Allow on lock screen" }
        assertEquals(listOf("Voice", "Digital assistant", "Screen context & lock screen"), lock.place)
        assertTrue("Digital assistant" in lock.titles)
    }

    @Test fun `a row two cards have lands on its own card`() {
        val speaks = settings(SettingsPage.VOICE to "Voice").filter { it.label == "Speaks with" }
        assertEquals(listOf("Classic", "Read Aloud"), speaks.map { it.titles.first() })
    }

    @Test fun `rows the index can't read are found by their card`() {
        val found = { page: SettingsPage, query: String -> SettingsSearch(settings(page to "Page")).search(query).map { it.label } }
        assertEquals(listOf("What to share"), found(SettingsPage.HEALTH, "sleep"))
        assertEquals(listOf("Calls from Hermes"), found(SettingsPage.CALLS, "calls per day"))
        assertEquals(listOf("Saved places"), found(SettingsPage.LOCATION, "saved places"))
    }

    @Test fun `a card is found by the choices its picker offers`() {
        val found = SettingsSearch(settings(SettingsPage.APPEARANCE to "Appearance")).search("dark")
        assertEquals("Theme", found.single().label)
    }

    @Test fun `config fields are found by what they do and their choices, and left out when Hermes lacks them`() {
        val memory = settings(SettingsPage.MEMORY to "Memory & delegation")
        val provider = memory.single { it.label == "Memory provider" }
        assertEquals("Memory provider", provider.titles.first())
        assertEquals("Memory & delegation", provider.place.first())

        val schema = ProfileConfigSchema(mapOf("memory.provider" to ProfileConfigField("select", listOf("honcho"))))
        val shown = settings(SettingsPage.MEMORY to "Memory", schema = schema)
        assertEquals(listOf("Memory provider"), shown.find("honcho"))
        assertTrue("a field this Hermes lacks is left out, as on its page", shown.size < memory.size)

        val chat = settings(SettingsPage.CHAT to "Chat")
        assertEquals(listOf("Personality"), chat.find("pirate"))
    }

    @Test fun `results speak the app's language`() {
        AppStrings.resolver = { mapOf("Theme" to "Thème", "Dark" to "Sombre")[it] }
        val theme = SettingsSearch(settings(SettingsPage.APPEARANCE to "Apparence")).search("sombre").single()
        assertEquals("Thème", theme.label)
        assertEquals(listOf("Thème"), theme.titles)
        assertFalse(theme.place.isEmpty())
    }
}
