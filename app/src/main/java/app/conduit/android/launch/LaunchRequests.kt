package app.conduit.android.launch

import app.conduit.android.data.Attachment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A share waiting for a chat: its words and the files already staged for upload. */
data class ShareDraft(
    val text: String,
    val attachments: List<Attachment>,
    /** Files left out (over the limit, unreadable, too large), said once in the chat. */
    val problems: List<String> = emptyList(),
    /** The profile its new chat must be on; null for the one in use. */
    val profile: String? = null,
    /** The dashboard its new chat must be on (`PushService.signedInDashboardId`); null for the one in use. */
    val dashboard: String? = null,
) {
    /** Whether a new chat on [profile] of [dashboard] may take it. */
    fun isFor(profile: String, dashboard: String?): Boolean =
        this.profile in setOf(null, profile) && this.dashboard in setOf(null, dashboard)
}

/** The share the app was opened with, until a new chat takes it (iOS `ShareDraftInbox`, one at a time). */
object ShareDraftBus {
    private val _pending = MutableStateFlow<ShareDraft?>(null)
    val pending: StateFlow<ShareDraft?> = _pending.asStateFlow()

    fun set(draft: ShareDraft) { _pending.value = draft }

    /** Takes the draft once; null when none waits. */
    fun take(): ShareDraft? {
        val draft = _pending.value ?: return null
        _pending.value = null
        return draft
    }
}

/** A tap on the home-screen widget, an app shortcut or a `conduit://widget` link, until AppNav acts on it. */
object WidgetLaunchBus {
    private val _pending = MutableStateFlow<WidgetLaunchLink?>(null)
    val pending: StateFlow<WidgetLaunchLink?> = _pending.asStateFlow()

    fun set(link: WidgetLaunchLink) { _pending.value = link }

    fun consume() { _pending.value = null }
}

/** A `conduit://session` link, from an intent or a tap in a chat, until AppNav opens its chat (#167). */
object SessionLinkBus {
    private val _pending = MutableStateFlow<ConduitSessionLink?>(null)
    val pending: StateFlow<ConduitSessionLink?> = _pending.asStateFlow()

    fun set(link: ConduitSessionLink) { _pending.value = link }

    fun consume() { _pending.value = null }
}

/** A `conduit://bot/<profile>` link, from an intent or a tap in a chat, until AppNav opens its Bot Chat. */
object BotLinkBus {
    private val _pending = MutableStateFlow<ConduitBotLink?>(null)
    val pending: StateFlow<ConduitBotLink?> = _pending.asStateFlow()

    fun set(link: ConduitBotLink) { _pending.value = link }

    fun consume() { _pending.value = null }
}

/**
 * A tap in a chat on `conduit://settings/voice`, until AppNav opens Voice settings: Hermes gives this link
 * when "Let Hermes change settings" is off. Only from inside the app, as on iOS.
 */
object VoiceSettingsLinkBus {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    fun isLink(uri: String): Boolean = uri.trimEnd('/').equals("conduit://settings/voice", ignoreCase = true)

    fun set() { _pending.value = true }

    fun consume() { _pending.value = false }
}

/** A `conduit://new?profile=<name>` handoff, keeping the requested profile without switching shared credentials. */
object NewChatLinkBus {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun set(profile: String) {
        profile.trim().takeIf { it.isNotEmpty() }?.let { _pending.value = it }
    }

    fun consume() { _pending.value = null }
}

/** A Call a Bot request with a 30-second TTL ([PendingVoiceLaunch.DEFAULT_TTL_MS]), taken once by AppNav. */
object CallBotBus {
    private val _pending = MutableStateFlow<CallBotRequest?>(null)
    val pending: StateFlow<CallBotRequest?> = _pending.asStateFlow()
    private var waiting: PendingVoiceRequest? = null

    @Synchronized
    fun set(
        request: CallBotRequest,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = PendingVoiceLaunch.DEFAULT_TTL_MS,
    ) {
        waiting = PendingVoiceRequest(profile = request.profile, dashboardId = null, expiresAtMs = nowMs + ttlMs)
        _pending.value = request
    }

    /** Takes the waiting request once if still fresh; expired requests are discarded. */
    @Synchronized
    fun take(
        request: CallBotRequest? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): CallBotRequest? {
        val current = _pending.value ?: return null
        if (request != null && current != request) return null
        val slot = waiting
        _pending.value = null
        waiting = null
        return current.takeIf { slot?.isFresh(nowMs) == true }
    }

    @Synchronized
    fun consume(request: CallBotRequest? = null) {
        if (request == null || _pending.value == request) {
            _pending.value = null
            waiting = null
        }
    }
}

/** A `GET_THING` `thingName` fallback from Assistant when no shortcut URI was attached. */
object ThingLookupBus {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun set(thingName: String) {
        thingName.trim().takeIf { it.isNotEmpty() }?.let { _pending.value = it }
    }

    fun consume() { _pending.value = null }
}
