package app.conduit.android.ui

import app.conduit.android.data.ProfileConfigOptions
import app.conduit.android.data.ProfileConfigSchema
import app.conduit.android.data.ProfileSettingControl
import app.conduit.android.data.ProfileSettingField
import app.conduit.android.data.ProfileSettings
import app.conduit.android.data.ProfileSettingsPage
import app.conduit.android.data.tr
import app.conduit.android.ui.theme.BotFaceStyle
import app.conduit.android.ui.theme.ThemePreference
import app.conduit.android.voice.VoiceMode
import java.text.Normalizer
import java.util.Locale

/** The pages Settings home links to. A config page names the [profile] page it draws, a page of the app its [info] id. */
internal enum class SettingsPage(val info: String? = null, val profile: ProfileSettingsPage? = null) {
    CHAT(profile = ProfileSettingsPage.CHAT),
    VOICE,
    CALLS("calls"),
    MODELS(profile = ProfileSettingsPage.MODEL),
    MEMORY(profile = ProfileSettingsPage.MEMORY),
    SKILLS("skills"),
    APPROVALS(profile = ProfileSettingsPage.WORKSPACE),
    ADVANCED(profile = ProfileSettingsPage.ADVANCED),
    PULSE,
    HEALTH("health"),
    LOCATION("location"),
    PHONE("phone"),
    SHORTCUTS("shortcuts"),
    SCREEN_QUESTION("screen-question"),
    MINI_APPS("mini-apps"),
    JOBS,
    PROJECTS,
    WORKSPACE,
    ARTIFACTS,
    DIRECTORY("directory"),
    PROFILES,
    APPEARANCE("appearance"),
    NOTIFICATIONS,
    UPDATES("updates"),
    CONNECTION("connection"),
    DASHBOARDS("dashboards"),
    SETUP("setup"),
    HELP("help"),
    DESKTOP("desktop"),
    DIAGNOSTICS("diagnostics"),
}

/** A card on a Settings page: its title, its rows, and the card [within] whose row opens the page it's on. English, as [tr] takes it. */
internal class SettingsSearchCard(
    val page: SettingsPage,
    val title: String?,
    val rows: List<String> = emptyList(),
    val within: String? = null,
)

/**
 * One thing Settings search finds: what its row says, where it is (its page, then the cards it's in),
 * and the titles to land on, its own first. [words] are other words it is found by.
 */
internal data class SettingsSearchResult(
    val page: SettingsPage,
    val label: String,
    val place: List<String>,
    val titles: List<String> = emptyList(),
    val words: List<String> = emptyList(),
)

/** Settings search's matching, ported from iOS `SettingsSearch.swift`. */
internal class SettingsSearch(results: List<SettingsSearchResult>) {
    private class Entry(val result: SettingsSearchResult) {
        val label = folded(result.label)
        val haystack = (listOf(result.label) + result.place + result.words).joinToString("\n", transform = ::folded)
    }

    private val entries = results.map(::Entry)

    /**
     * The results that hold every typed word. Labels that start with the query come first, then those
     * with a word that starts with it, then those that hold it, then those found by where they are.
     */
    fun search(query: String): List<SettingsSearchResult> {
        val words = folded(query).split(SPACE).filter { it.isNotEmpty() }
        val first = words.firstOrNull() ?: return emptyList()
        val whole = words.joinToString(" ")
        return entries.filter { entry -> words.all { it in entry.haystack } }
            .sortedBy { entry ->
                when {
                    entry.label.startsWith(whole) -> 0
                    entry.label.split(WORD_END).any { it.startsWith(first) } -> 1
                    first in entry.label -> 2
                    else -> 3
                }
            }
            .map { it.result }
            .distinctBy { it.label to it.place }
    }

    companion object {
        private val SPACE = Regex("\\s+")
        private val WORD_END = Regex("[^\\p{L}\\p{N}]+")
        private val ACCENTS = Regex("\\p{Mn}+")

        /** The card that changes what a page draws, landed on when a setting isn't drawn (another voice mode's). */
        private val pageFallbacks = mapOf(SettingsPage.VOICE to "Voice mode")

        /** Lower case, without accents: "Réglages" finds "reglages". */
        fun folded(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFKD).replace(ACCENTS, "").lowercase(Locale.ROOT)

        /** Everything the pages in [pageTitles] hold (each with its row's title on Settings home), as this Hermes' [schema] has them. */
        fun settings(pageTitles: Map<SettingsPage, String>, schema: ProfileConfigSchema): List<SettingsSearchResult> =
            pageTitles.flatMap { (page, title) ->
                val cards = settingsSearchCards.filter { it.page == page }
                val rows = cards.flatMap { it.rows }
                cards.flatMap { card -> cardResults(card, title, repeated = card.rows.filter { row -> rows.count { it == row } > 1 }) } +
                    page.profile?.let { fieldResults(page, it, title, schema) }.orEmpty()
            }

        /** A row in [repeated] has a namesake in another card, so it lands on its card. */
        private fun cardResults(card: SettingsSearchCard, pageTitle: String, repeated: List<String>): List<SettingsSearchResult> {
            val title = card.title?.let { tr(it) }
            val around = listOfNotNull(pageTitle, card.within?.let { tr(it) })
            val fallbacks = listOfNotNull(title, card.within?.let { tr(it) }, pageFallbacks[card.page]?.let { tr(it) })
            val heading = title?.let { SettingsSearchResult(card.page, it, around, fallbacks, choices(card.title)) }
            return listOfNotNull(heading) + card.rows.filter { tr(it) != title }.map { row ->
                SettingsSearchResult(card.page, tr(row), around + listOfNotNull(title), listOfNotNull(tr(row).takeIf { row !in repeated }) + fallbacks)
            }
        }

        /** What a card's picker offers, and rows whose names the index can't read. */
        private fun choices(title: String): List<String> = when (title) {
            "Theme" -> ThemePreference.entries.map { it.title }
            "Avatar shape" -> BotFaceStyle.entries.map { it.title }
            "Voice mode" -> VoiceMode.entries.map { tr(it.title) }
            "Release channel" -> listOf(tr("Stable"), tr("Pre-release"))
            "Calls from Hermes" -> listOf(tr("Calls per hour: %s"), tr("Calls per day: %s"))
            "What to share" -> HealthSettingsText.shown.flatMap { listOf(HealthSettingsText.title(it), HealthSettingsText.detail(it)) }
            else -> emptyList()
        }

        /** A config page's fields, each found by its label, what it does and its choices. */
        private fun fieldResults(page: SettingsPage, profile: ProfileSettingsPage, pageTitle: String, schema: ProfileConfigSchema) =
            (listOf(profile.fieldsHeader to profile.fields) + profile.sections.map { it.title to it.fields }).flatMap { (header, fields) ->
                val card = listOfNotNull(header?.let { tr(it) })
                fields.mapNotNull(schema::resolve).map { field ->
                    val label = tr(field.label)
                    SettingsSearchResult(page, label, listOf(pageTitle) + card, listOf(label) + card, listOf(tr(field.help)) + choices(field))
                }
            }

        private fun choices(field: ProfileSettingField): List<String> = when (val control = field.control) {
            is ProfileSettingControl.Options -> ProfileSettings.choices(field, ProfileConfigOptions())
                .map { tr(ProfileSettings.labelFor(field.key, ProfileSettings.shownValue(field.key, it))) }
            is ProfileSettingControl.LabeledOptions -> control.options.map { tr(it.label) }
            else -> emptyList()
        }
    }
}
