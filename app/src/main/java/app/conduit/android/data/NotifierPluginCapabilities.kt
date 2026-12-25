package app.conduit.android.data

import app.conduit.android.net.DashboardHttpException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Capabilities and runtime metadata reported by the host's `conduit_push` notifier plugin
 * (`GET /api/plugins/conduit_push/capabilities`), matching iOS `NotifierPluginStatus`
 * (`Conduit/Services/NotifierPluginStatus.swift`).
 */
data class NotifierPluginCapabilities(
    val state: State = State.Unknown,
    val loadedVersion: String? = null,
    val restartNeeded: Boolean = false,
    val bootId: String? = null,
    val hermesName: String? = null,
    val degraded: List<String> = emptyList(),
) {
    sealed interface State {
        /** Not asked yet, or the host could not answer (transient error / offline). */
        data object Unknown : State

        /** The route returned 404/405: the plugin is older than 0.4 or not installed. */
        data object PredatesCapabilities : State

        /** Plugin answered `ok: true` with its capability list. */
        data class Reported(
            val version: String?,
            val capabilities: Set<String>,
        ) : State
    }

    /** Version installed on disk, when reported. */
    val version: String?
        get() = (state as? State.Reported)?.version

    /** Version currently loaded by the dashboard process, when reported. */
    val runningVersion: String?
        get() = loadedVersion ?: version

    /** Capabilities reported by the plugin, or empty when unknown / predates capabilities. */
    val capabilities: Set<String>
        get() = (state as? State.Reported)?.capabilities.orEmpty()

    /** True only when the plugin explicitly reported [capability]. */
    fun reports(capability: String): Boolean =
        (state as? State.Reported)?.capabilities?.contains(capability) == true

    /**
     * False only when the plugin reported its capabilities without [capability].
     * A plugin that predates reporting (or hasn't answered yet) may still serve it.
     */
    fun mightSupport(capability: String): Boolean = when (val s = state) {
        is State.Reported -> capability in s.capabilities
        State.Unknown, State.PredatesCapabilities -> true
    }

    /**
     * True until the plugin says what it serves (offline / just connected) and once it reports
     * [capability], so cached screens can render immediately. Unlike [mightSupport], a plugin
     * that predates reporting (404/405) rules it out.
     */
    fun mayServe(capability: String): Boolean = when (val s = state) {
        State.Unknown -> true
        State.PredatesCapabilities -> false
        is State.Reported -> capability in s.capabilities
    }

    /** `bot-workstreams`: Work strip, Work panel, Bots Home work pills, workstream hiding. */
    val servesBotWorkstreams: Boolean
        get() = reports(CAPABILITY_BOT_WORKSTREAMS)

    /** `bot-work-settings`: Edit Bot > Work settings routes. */
    val servesBotWorkSettings: Boolean
        get() = reports(CAPABILITY_BOT_WORK_SETTINGS)

    /**
     * `dashboard-profiles`: pass `?conduit_profile=<profile>` instead of `?profile=<profile>`
     * on dashboard-hosted plugin routes (omitted when `profile == "default"`).
     */
    val usesConduitProfileParam: Boolean
        get() = reports(CAPABILITY_DASHBOARD_PROFILES)

    /** `waiting-list`: `GET /api/plugins/conduit_push/waiting`. */
    val servesWaitingList: Boolean
        get() = reports(CAPABILITY_WAITING_LIST)

    /** `work-adopt`: `POST /api/plugins/conduit_push/workstreams/adopt`. */
    val servesWorkAdopt: Boolean
        get() = reports(CAPABILITY_WORK_ADOPT)

    /** `work-call-ended`: `POST /api/plugins/conduit_push/workstreams/call-ended`. */
    val servesWorkCallEnded: Boolean
        get() = reports(CAPABILITY_WORK_CALL_ENDED)

    /** `shortcut-inbox`: Log to Hermes sealed inbox routes and Settings > Shortcuts inbox. */
    val servesShortcutInbox: Boolean
        get() = reports(CAPABILITY_SHORTCUT_INBOX)

    /** `phone-sync`: Calendar, Reminders, and phone sync routes (`/api/plugins/conduit_push/phone`). */
    val servesPhoneSync: Boolean
        get() = reports(CAPABILITY_PHONE_SYNC)

    /** `phone-health-profiles`: share phone/health data with other paired profiles on the same host. */
    val servesPhoneHealthProfiles: Boolean
        get() = reports(CAPABILITY_PHONE_HEALTH_PROFILES)

    /** `feeds`: Inbox feeds (`/api/plugins/conduit_push/feeds`, plugin 0.258+). */
    val servesFeeds: Boolean
        get() = reports(CAPABILITY_FEEDS)

    /** `conduit-settings`: Hermes may ask to change the settings Conduit shares ([AgentSettingsSync]). */
    val servesConduitSettings: Boolean
        get() = reports(CAPABILITY_CONDUIT_SETTINGS)

    /** `conduit-prefs`: preferences the person's devices share, one set for each profile. */
    val servesSyncedPreferences: Boolean
        get() = reports(CAPABILITY_SYNCED_PREFERENCES)

    /** Query parameter name for dashboard-hosted plugin routes (`conduit_profile` vs `profile`). */
    val dashboardProfileParameter: String
        get() = if (usesConduitProfileParam) BotWorkApi.CONDUIT_PROFILE_PARAM else BotWorkApi.PROFILE_PARAM

    companion object {
        const val CONDUIT_PUSH_PREFIX = "/api/plugins/conduit_push/"
        const val PATH = "${CONDUIT_PUSH_PREFIX}capabilities"

        const val CAPABILITY_BOT_WORKSTREAMS = BotWorkApi.CAPABILITY_WORKSTREAMS
        const val CAPABILITY_BOT_WORK_SETTINGS = BotWorkApi.CAPABILITY_WORK_SETTINGS
        const val CAPABILITY_DASHBOARD_PROFILES = BotWorkApi.CAPABILITY_DASHBOARD_PROFILES
        const val CAPABILITY_WAITING_LIST = "waiting-list"
        const val CAPABILITY_HERMES_CALLS = "hermes-calls"
        const val CAPABILITY_WORK_ADOPT = BotWorkApi.CAPABILITY_ADOPT
        const val CAPABILITY_WORK_CALL_ENDED = BotWorkApi.CAPABILITY_CALL_ENDED
        const val CAPABILITY_SHORTCUT_INBOX = "shortcut-inbox"
        const val CAPABILITY_FEEDS = "feeds"
        const val CAPABILITY_SYNCED_PREFERENCES = "conduit-prefs"
        const val CAPABILITY_PHONE_SYNC = "phone-sync"
        const val CAPABILITY_PHONE_ALARMS = "phone-alarms"
        const val CAPABILITY_PHONE_CONTACTS = "phone-contacts"
        const val CAPABILITY_PHONE_CONTACT_EDITS = "phone-contact-edits"
        const val CAPABILITY_PHONE_SHORTCUTS = "phone-shortcuts"
        const val CAPABILITY_PHONE_TURN_STATUS = "phone-turn-status"
        const val CAPABILITY_PHONE_HEALTH_PROFILES = "phone-health-profiles"
        const val CAPABILITY_CRON_PUSH_OUTCOMES = "cron-push-outcomes"
        const val CAPABILITY_CONDUIT_SETTINGS = "conduit-settings"

        /** Convenience builder for tests and fakes. */
        fun reported(
            capabilities: Set<String>,
            version: String? = null,
            loadedVersion: String? = null,
        ): NotifierPluginCapabilities = NotifierPluginCapabilities(
            state = State.Reported(version = version, capabilities = capabilities),
            loadedVersion = loadedVersion,
        )

        /** Parses `GET /api/plugins/conduit_push/capabilities`. */
        fun parse(response: JsonObject): NotifierPluginCapabilities {
            val ok = (response["ok"] as? JsonPrimitive)?.booleanOrNull == true
            val rawCaps = response["capabilities"] as? JsonArray
            if (!ok || rawCaps == null) {
                return NotifierPluginCapabilities(state = State.Unknown)
            }
            val caps = LinkedHashSet<String>(rawCaps.size)
            for (el in rawCaps) {
                val str = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (!str.isNullOrEmpty()) caps += str
            }
            val version = response.stringOrNull("version")
            val loadedVersion = if ("loaded_version" in response) response.stringOrNull("loaded_version") else null
            val restartNeeded = (response["restart_needed"] as? JsonPrimitive)?.booleanOrNull == true
            val bootId = response.stringOrNull("boot_id")
            val hermesName = response.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() }
            val seenDegraded = LinkedHashSet<String>()
            val degraded = (response["degraded"] as? JsonArray).orEmpty().mapNotNull { el ->
                val code = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (!code.isNullOrEmpty() && seenDegraded.add(code)) code else null
            }
            return NotifierPluginCapabilities(
                state = State.Reported(version = version, capabilities = caps),
                loadedVersion = loadedVersion,
                restartNeeded = restartNeeded,
                bootId = bootId,
                hermesName = hermesName,
                degraded = degraded,
            )
        }

        /** Maps a transport error to [State.PredatesCapabilities] (404/405) or [State.Unknown]. */
        fun stateFromError(error: Throwable): State = when {
            error is DashboardHttpException && (error.status == 404 || error.status == 405) ->
                State.PredatesCapabilities
            else -> State.Unknown
        }

        private fun JsonObject.stringOrNull(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
