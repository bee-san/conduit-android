package app.conduit.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.Normalizer
import java.util.Locale

enum class SettingsDestination {
    CHAT, VOICE, CALLS, MODEL, PROFILE, MEMORY, CAPABILITIES, WORKSPACE_SAFETY, CREDENTIAL_VAULT, ADVANCED,
    PULSE, HEALTH, LOCATION, PHONE, SHORTCUT_INBOX, SCREEN_QUESTION, MINI_APPS,
    SCHEDULED_JOBS, PROJECTS, WORKSPACE_FILES, ARTIFACTS, BOT_DIRECTORY,
    APPEARANCE, NOTIFICATIONS, PERMISSIONS, APP_LANGUAGE, UPDATES,
    CONNECTION, SAVED_DASHBOARDS, CONNECTION_SETUP, HELP_PRIVACY, CONDUIT_DESKTOP, DIAGNOSTICS,
}

data class SettingsSearchCard(
    val page: SettingsDestination,
    val title: String,
    val rows: List<String> = emptyList(),
    val choices: Map<String, List<String>> = emptyMap(),
)

data class SettingsSearchResult(
    val id: String,
    val label: String,
    val place: List<String>,
    val page: SettingsDestination?,
    val homeRowId: String? = null,
    val anchors: List<String> = emptyList(),
    val words: List<String> = emptyList(),
)

data class SettingsFieldCard(
    val title: String?,
    val fields: List<ProfileSettingField>,
    val extraChoices: Map<String, List<String>> = emptyMap(),
)

/** Pre-folded search index so each keystroke searches without re-normalizing. */
class SettingsSearchIndex(val results: List<SettingsSearchResult>) {
    internal val labels = results.map { SettingsSearchEngine.folded(it.label) }
    internal val haystacks = results.mapIndexed { i, r ->
        (listOf(labels[i]) + (r.place + r.words).map(SettingsSearchEngine::folded)).joinToString("\n")
    }
}

/** Case-, diacritic-, and width-insensitive Settings search matching iOS `SettingsSearch`. */
object SettingsSearchEngine {
    private val WORD_SPLIT = Regex("[\\s\\-–—/&·,.()\"'“”‘’«»„「」]+")
    private val WHITESPACE = Regex("\\s+")

    fun folded(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        .lowercase(Locale.ROOT)

    fun search(results: List<SettingsSearchResult>, query: String): List<SettingsSearchResult> =
        search(SettingsSearchIndex(results), query)

    fun search(index: SettingsSearchIndex, query: String): List<SettingsSearchResult> {
        val words = folded(query).trim().takeIf { it.isNotEmpty() }?.split(WHITESPACE) ?: return emptyList()
        val first = words.first()
        val whole = words.joinToString(" ")
        return index.results.indices
            .filter { i -> words.all { it in index.haystacks[i] } }
            .sortedWith(compareBy({ score(index.labels[it], whole, first) }, { it }))
            .map { index.results[it] }
            .distinctBy { it.id }
    }

    private fun score(label: String, whole: String, first: String): Int = when {
        label.startsWith(whole) -> 0
        label.split(WORD_SPLIT).any { it.startsWith(first) } -> 1
        first in label -> 2
        else -> 3
    }

    fun cardResults(
        cards: List<SettingsSearchCard>,
        pageTitles: Map<SettingsDestination, String>,
        pageFallbacks: Map<SettingsDestination, String> = emptyMap(),
        excluding: Set<Pair<SettingsDestination, String>> = emptySet(),
        excludingRows: Set<Pair<SettingsDestination, String>> = emptySet(),
    ): List<SettingsSearchResult> = buildList {
        for (card in cards) {
            val pageTitle = pageTitles[card.page] ?: continue
            if ((card.page to card.title) in excluding) continue
            val anchors = listOfNotNull(card.title, pageFallbacks[card.page]?.takeIf { it != card.title })
            val path = "${card.page.name}›${card.title}"
            val ownChoices = if (card.title in card.rows) card.choices[card.title].orEmpty() else emptyList()
            if (card.title != pageTitle || ownChoices.isNotEmpty()) {
                add(SettingsSearchResult("card:$path", card.title, listOf(pageTitle), card.page, anchors = anchors, words = ownChoices))
            }
            val rowPlace = listOf(pageTitle, card.title).distinct()
            for (row in card.rows) {
                if (row == card.title || (card.page to row) in excludingRows) continue
                add(SettingsSearchResult("row:$path›$row", row, rowPlace, card.page, anchors = anchors, words = card.choices[row].orEmpty()))
            }
        }
    }

    fun fieldResults(
        page: SettingsDestination,
        pageTitle: String,
        sections: List<SettingsFieldCard>,
        schema: ProfileConfigSchema = ProfileConfigSchema(),
        translate: (String) -> String = { it },
    ): List<SettingsSearchResult> = sections.flatMap { section ->
        val sectionTitle = section.title?.let(translate)
        section.fields.mapNotNull(schema::resolve).map { field ->
            val label = translate(field.label)
            val choices = when (val c = field.control) {
                is ProfileSettingControl.Options -> c.options.flatMap { listOf(it, translate(ProfileSettings.labelFor(field.key, it))) }
                is ProfileSettingControl.LabeledOptions -> c.options.flatMap { listOf(it.value, translate(it.label)) }
                else -> emptyList()
            }
            val extras = section.extraChoices[field.key].orEmpty().flatMap { listOf(it, translate(ProfileSettings.labelFor(field.key, it))) }
            SettingsSearchResult(
                id = "field:${page.name}:${field.key}",
                label = label,
                place = listOfNotNull(pageTitle, sectionTitle),
                page = page,
                anchors = listOfNotNull(label, sectionTitle),
                words = (listOf(translate(field.help)) + choices + extras).distinct(),
            )
        }
    }
}

/** Coordinates search landing on a Settings page (iOS `SettingsLanding`: 1 s fallback settle, 4 s give-up). */
class SettingsLandingController(
    val page: SettingsDestination,
    val anchors: List<String>,
    private val scope: CoroutineScope,
    private val settleDelayMs: Long = SETTLE_DELAY_MS,
    private val giveUpDelayMs: Long = GIVE_UP_DELAY_MS,
) {
    private val _target = MutableStateFlow<String?>(null)
    val target: StateFlow<String?> = _target.asStateFlow()
    private val _scrolling = MutableStateFlow(false)
    val scrolling: StateFlow<Boolean> = _scrolling.asStateFlow()

    private val drawn = LinkedHashMap<String, Int>()
    private val scrolled = HashSet<String>()
    private var claimed = false
    private var finished = false
    private var onFallback = false
    private var expired = false
    private var settleJob: Job? = null
    private var timeoutJob: Job? = scope.launch { delay(giveUpDelayMs); expired = true; finish(best()) }

    fun drew(anchor: String) {
        if (anchor !in anchors) return
        drawn[anchor] = (drawn[anchor] ?: 0) + 1
        if (onFallback && !expired && anchor == anchors.firstOrNull()) {
            onFallback = false; claimed = false; timeoutJob?.cancel(); _target.value = anchor; return
        }
        if (finished) return
        if (anchor == anchors.firstOrNull()) return finish(anchor)
        settleJob?.cancel()
        settleJob = scope.launch { delay(settleDelayMs); best()?.let(::finish) }
    }

    fun erased(anchor: String) {
        val count = drawn[anchor] ?: return
        if (count <= 1) drawn.remove(anchor) else drawn[anchor] = count - 1
        if (drawn.isEmpty()) settleJob?.cancel()
    }

    fun claim(anchor: String): Boolean = (anchor == _target.value && !claimed).also { if (it) claimed = true }
    fun unclaim(anchor: String) { if (anchor == _target.value) claimed = false }
    fun setScrolling(active: Boolean) { _scrolling.value = active }
    fun markScrolled(anchor: String) { scrolled += anchor }
    fun wasScrolled(anchor: String): Boolean = anchor in scrolled
    fun isDrawn(anchor: String): Boolean = anchor in drawn
    fun wantsAnchor(anchor: String): Boolean =
        anchor in anchors && (!finished || (onFallback && !expired && anchor == anchors.firstOrNull()))

    fun cancel() { settleJob?.cancel(); timeoutJob?.cancel(); _scrolling.value = false; expired = true; finished = true }

    private fun best(): String? = anchors.firstOrNull { it in drawn }

    private fun finish(anchor: String?) {
        if (finished) return
        finished = true
        settleJob?.cancel()
        onFallback = anchor != null && anchor != anchors.firstOrNull()
        if (!onFallback) timeoutJob?.cancel()
        _target.value = anchor
    }

    companion object {
        const val SETTLE_DELAY_MS = 1_000L
        const val GIVE_UP_DELAY_MS = 4_000L
        const val PUSH_SETTLE_MS = 350L
        const val FOCUS_DELAY_MS = 250L
        const val MARK_DURATION_MS = 2_400L
        const val FADE_IN_MS = 350
        const val FADE_OUT_MS = 600
    }
}
