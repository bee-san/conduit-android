package app.conduit.android.data

import android.content.Context
import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** The dashboard and profile a request came from, and its answer goes back to. */
data class AgentSettingsTarget(val dashboardId: String, val profile: String)

/** A change waiting for the user's tap. */
data class AgentSettingsReviewItem(
    val target: AgentSettingsTarget,
    val request: AgentSettingRequest,
    val title: String,
    val oldValue: String,
    val newValue: String,
)

/** Changes Conduit just applied for Hermes, oldest first. One Undo covers all since the banner came up. */
class AgentSettingsNotice(val changes: List<Change>) {
    class Change(val target: AgentSettingsTarget, val request: AgentSettingRequest, val previous: JsonPrimitive, val title: String)

    val message: String
        get() {
            val titles = changes.map { it.title }.distinct()
            return titles.singleOrNull()?.let { trf("Hermes changed %s", it) } ?: trf("Hermes changed %s settings", titles.size)
        }
}

/**
 * Hermes changes Conduit's settings (iOS `AgentSettingsSync`). Conduit shares [settings] with the
 * notifier plugin, whose `conduit_settings` tool keeps the changes Hermes asks for until the next sync
 * (`PUT /api/plugins/conduit_push/conduit-settings`, both ways in one call). Conduit stays the owner: it
 * checks every request against its own list again, applies a small one with an Undo when the user allows
 * that, asks about the rest, and reports each outcome.
 *
 * iOS keeps these settings per profile and drops waiting changes on a profile switch. Here they are the
 * phone's own: every profile that ever saw them is kept up to date, and a change a bot asked for in its
 * chat waits next to the active profile's.
 *
 * [scope] runs on the main thread, so a decision never races a tap in Settings. Call [resolve] and
 * [undo] from there; [sync] and [leave] from anywhere.
 */
class AgentSettingsSync(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: List<AgentSetting>,
    private val deviceName: String,
    private val appVersion: String,
    /** The dashboard and profile in use. */
    private val active: () -> AgentSettingsTarget?,
    /** Requests to a target's host; null when it can't be asked now, or its dashboard isn't the one in use. */
    private val host: (AgentSettingsTarget) -> DashboardRequest?,
) {
    private val prefs = context.getSharedPreferences("conduit_agent_settings", Context.MODE_PRIVATE)
    private val installationId = InstallationId.of(context)
    private val waiting = LinkedHashSet<AgentSettingsTarget>()
    private var syncing = false

    private val _review = MutableStateFlow<List<AgentSettingsReviewItem>>(emptyList())
    val review: StateFlow<List<AgentSettingsReviewItem>> = _review.asStateFlow()

    private val _notice = MutableStateFlow<AgentSettingsNotice?>(null)
    val notice: StateFlow<AgentSettingsNotice?> = _notice.asStateFlow()

    /** Goes up whenever a change for Hermes is written, so an open settings page reads its values again. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    var mode: AgentSettingsMode
        get() = AgentSettingsMode.of(prefs.getString(KEY_MODE, null))
        set(value) = prefs.edit().putString(KEY_MODE, value.key).apply()

    /**
     * Shares the settings and waiting answers with [profile] (the active one when null), then with every other
     * profile of this dashboard that has them, and takes what Hermes asked for there.
     */
    fun sync(profile: String? = null) {
        scope.launch {
            val target = active() ?: return@launch
            val key = "profiles.${target.dashboardId}"
            val known = setOf(profile ?: target.profile) + prefs.getStringSet(key, null).orEmpty()
            prefs.edit().putStringSet(key, known).apply()
            known.forEach { waiting += target.copy(profile = it) }
            if (syncing) return@launch
            syncing = true
            val turns = mutableMapOf<AgentSettingsTarget, Int>()
            try {
                while (waiting.isNotEmpty()) {
                    val next = waiting.first().also(waiting::remove)
                    turns[next] = (turns[next] ?: 0) + 1
                    val before = _revision.value
                    // Requests just answered go out in another round, so Hermes hears straight away.
                    var rounds = 1
                    while (syncOnce(next) && rounds < MAX_ROUNDS) rounds++
                    // A change made for this profile leaves those synced before it with the old value.
                    if (_revision.value != before) waiting += turns.filter { it.key != next && it.value < MAX_TURNS }.keys
                }
            } finally {
                syncing = false
            }
        }
    }

    /** One exchange with [target]; true when it left answers to deliver. */
    private suspend fun syncOnce(target: AgentSettingsTarget): Boolean {
        val request = host(target) ?: return false
        val sent = answers(target)
        val body = buildJsonObject {
            put("installation_id", installationId)
            put("device", deviceName)
            put("app_version", appVersion)
            put("mode", mode.key)
            put("settings", JsonArray(settings.map { it.toWire() }))
            put("results", JsonArray(sent))
        }
        val response = try {
            request.request("PUT", PATH, target.profile, emptyList(), body)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        // Its dashboard or the app was left meanwhile: the requests wait on the host for the next sync.
        if (response["ok"] != JsonPrimitive(true) || host(target) == null) return false
        saveAnswers(target, answers(target) - sent.toSet())
        // A request just answered is never decided twice, even if the host lists it again.
        val answered = (sent + answers(target)).map { it["id"] }
        val pending = (response["pending"] as? JsonArray).orEmpty().mapNotNull(AgentSettingRequest::parse)
            .distinctBy { it.id }.filter { JsonPrimitive(it.id) !in answered }
        return take(target, pending)
    }

    /** Decides each waiting request; the ones for the user replace [target]'s in the review list. */
    private fun take(target: AgentSettingsTarget, pending: List<AgentSettingRequest>): Boolean {
        val forReview = mutableListOf<AgentSettingsReviewItem>()
        val applied = mutableListOf<AgentSettingsNotice.Change>()
        for (request in pending) {
            when (val decision = AgentSettingDecision.of(request, setting(request), mode)) {
                is AgentSettingDecision.Answer -> answer(target, request, decision.status, decision.note)
                is AgentSettingDecision.Review -> with(decision.setting) {
                    forReview += AgentSettingsReviewItem(target, request, displayTitle, display(read()), display(request.value))
                }
                is AgentSettingDecision.Apply -> {
                    applied += AgentSettingsNotice.Change(target, request, decision.setting.read(), decision.setting.displayTitle)
                    write(decision.setting, request.value)
                    answer(target, request, "applied")
                }
            }
        }
        // In one order, whichever profile answered last: rows don't trade places while the user reads them.
        _review.value = (_review.value.filter { it.target != target } + forReview).sortedBy { it.target.profile }
        if (applied.isNotEmpty()) _notice.value = AgentSettingsNotice(_notice.value?.changes.orEmpty() + applied)
        return forReview.size < pending.size
    }

    /** The user's answer to [items] of the review list. */
    fun resolve(items: List<AgentSettingsReviewItem>, apply: Boolean) {
        for ((target, request) in items) {
            // Checked again: a value the user changed while the request waited stays, and Off refuses it too.
            val decision = AgentSettingDecision.of(request, setting(request), minOf(mode, AgentSettingsMode.Ask))
            when {
                !apply -> answer(target, request, "dismissed")
                decision is AgentSettingDecision.Answer -> answer(target, request, decision.status, decision.note)
                decision is AgentSettingDecision.Review -> {
                    write(decision.setting, request.value)
                    answer(target, request, "applied", "The user approved it.")
                }
            }
        }
        _review.value -= items.toSet()
        sync()
    }

    /** Puts back what [notice]'s changes replaced, unless the user changed the setting again since. */
    fun undo(notice: AgentSettingsNotice) {
        if (_notice.value !== notice) return
        dismiss(notice)
        for (change in notice.changes.asReversed()) {
            val setting = setting(change.request)?.takeIf { it.read() == change.request.value } ?: continue
            write(setting, change.previous)
            answer(change.target, change.request, "undone", "The user tapped Undo.")
        }
        sync()
    }

    fun dismiss(notice: AgentSettingsNotice) {
        _notice.compareAndSet(notice, null)
    }

    /** Another dashboard, or signed out: what waits for the user stays on its host. */
    fun leave() {
        scope.launch {
            waiting.clear()
            _review.value = emptyList()
            _notice.value = null
        }
    }

    private fun setting(request: AgentSettingRequest) = settings.firstOrNull { it.key == request.key }

    private fun write(setting: AgentSetting, value: JsonPrimitive) {
        setting.write(value)
        _revision.value++
    }

    /** Keeps an answer until a sync delivers it. An "undone" follows its "applied", which may still be waiting too. */
    private fun answer(target: AgentSettingsTarget, request: AgentSettingRequest, status: String, note: String = "") {
        val entry = buildJsonObject {
            put("id", request.id)
            put("status", status)
            if (note.isNotEmpty()) put("note", note)
        }
        saveAnswers(target, (answers(target) + entry).takeLast(MAX_ANSWERS))
    }

    private fun answersKey(target: AgentSettingsTarget) = "answers.${target.dashboardId}|${target.profile}"

    private fun answers(target: AgentSettingsTarget): List<JsonObject> = runCatching {
        (Json.parseToJsonElement(prefs.getString(answersKey(target), null) ?: "[]") as JsonArray).map { it.jsonObject }
    }.getOrDefault(emptyList())

    private fun saveAnswers(target: AgentSettingsTarget, answers: List<JsonObject>) {
        val text = answers.takeIf { it.isNotEmpty() }?.let { JsonArray(it).toString() }
        prefs.edit().putString(answersKey(target), text).apply()
    }

    companion object {
        const val PATH = "${NotifierPluginCapabilities.CONDUIT_PUSH_PREFIX}conduit-settings"
        const val TOOL = "conduit_settings"
        private const val KEY_MODE = "mode"
        private const val MAX_ROUNDS = 3

        /** How often one [sync] comes back to a profile, should two hosts keep changing the same setting. */
        private const val MAX_TURNS = 3

        /** The most the plugin takes in one sync (`settings_store.py`). */
        private const val MAX_ANSWERS = 40
    }
}
