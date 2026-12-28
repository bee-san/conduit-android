package app.conduit.android.voice

import android.content.Context
import app.conduit.android.voice.live.DirectLiveProvider
import app.conduit.android.voice.live.GptLiveBilling
import app.conduit.android.voice.live.GptLiveProvider
import app.conduit.android.voice.live.LiveVoiceProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * This phone's voice choices (iOS keeps them in `UserDefaults`:
 * `conduit.voice.*`, `conduit.dictation.engine`, `conduit.voiceMessage.engine`,
 * and the wake store). Plain preferences: none is a secret, and each applies
 * to this device only, as iOS' do.
 */
class VoicePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** Read replies aloud: the open chat's replies are read as they arrive (off by default). */
    var readRepliesAloud: Boolean
        get() = prefs.getBoolean("readRepliesAloud", false)
        set(value) = prefs.edit().putBoolean("readRepliesAloud", value).apply()

    var readAloudSpeed: ReadAloudSpeed
        get() = ReadAloudSpeed.of(if (prefs.contains("readAloudSpeed")) prefs.getFloat("readAloudSpeed", 1f) else null)
        set(value) = prefs.edit().putFloat("readAloudSpeed", value.rate).apply()

    /**
     * Who speaks replies (iOS `VoiceSpeechOutput`): Hermes' voice, this
     * phone's, or the user's own speech server. An older build stored a
     * boolean `speaksWithHermes`; it is read once when no choice is saved.
     * With no choice iOS picks Hermes when the profile has a ready non-Edge
     * voice; this port has no capability check yet, so the phone speaks.
     */
    var speechOutput: VoiceSpeechOutput
        get() = if (prefs.contains("speechOutput")) {
            VoiceSpeechOutput.resolved(prefs.getString("speechOutput", null))
        } else if (prefs.contains("speaksWithHermes")) {
            if (prefs.getBoolean("speaksWithHermes", false)) VoiceSpeechOutput.Hermes else VoiceSpeechOutput.OnDevice
        } else {
            VoiceSpeechOutput.OnDevice
        }
        set(value) = prefs.edit()
            .putString("speechOutput", value.key)
            .remove("speaksWithHermes")
            .apply()

    /** Compatibility view of [speechOutput] for callers that only ask whether Hermes speaks. */
    var speaksWithHermes: Boolean
        get() = speechOutput == VoiceSpeechOutput.Hermes
        set(value) { speechOutput = if (value) VoiceSpeechOutput.Hermes else VoiceSpeechOutput.OnDevice }

    var dictationEngine: DictationEngine
        get() = DictationEngine.resolved(prefs.getString("dictationEngine", null))
        set(value) = prefs.edit().putString("dictationEngine", value.key).apply()

    /** The engine voice messages use; unset, dictation's. */
    var voiceMessageEngineChoice: DictationEngine?
        get() = prefs.getString("voiceMessageEngine", null)?.let { raw -> DictationEngine.entries.firstOrNull { it.key == raw } }
        set(value) = prefs.edit().apply { if (value == null) remove("voiceMessageEngine") else putString("voiceMessageEngine", value.key) }.apply()

    /** The engine a voice conversation listens with (iOS `VoiceMessageEngine.current`). */
    fun voiceMessageEngine(): DictationEngine = DictationEngine.forVoiceMessage(voiceMessageEngineChoice?.key, dictationEngine)

    /** Listens again after each reply (iOS "Continuous Conversation"; on by default). */
    var continuousConversation: Boolean
        get() = prefs.getBoolean("continuousConversation", true)
        set(value) = prefs.edit().putBoolean("continuousConversation", value).apply()

    /** Which voice runs the conversation (iOS "Voice mode": Classic or a live provider). */
    var voiceMode: VoiceMode
        get() = VoiceMode.of(prefs.getString("voiceMode", null))
        set(value) = prefs.edit().putString("voiceMode", value.key).apply()

    /** Hold the button to talk and let go to send (iOS `pushToTalk`); off: each turn starts and ends hands-free. */
    var pushToTalk: Boolean
        get() = prefs.getBoolean("pushToTalk", false)
        set(value) = prefs.edit().putBoolean("pushToTalk", value).apply()

    /** How long a pause ends a hands-free Classic turn; push to talk doesn't use it. */
    var turnPause: TurnPause
        get() = TurnPause.of(prefs.getString("turnPause", null))
        set(value) = prefs.edit().putString("turnPause", value.key).apply()

    /** The same for the digital assistant overlay, which has its own choice. */
    var assistantTurnPause: TurnPause
        get() = TurnPause.of(prefs.getString("assistantTurnPause", null))
        set(value) = prefs.edit().putString("assistantTurnPause", value.key).apply()

    /** How long a live call's answers run (iOS `LiveVoiceAnswerLength`). */
    var liveAnswerLength: String
        get() = prefs.getString("liveAnswerLength", null) ?: "standard"
        set(value) = prefs.edit().putString("liveAnswerLength", value).apply()

    /** Who pays for GPT-Live calls (iOS `gptLiveBilling`): the ChatGPT plan until the user confirms the API key. */
    var gptLiveBilling: GptLiveBilling
        get() = GptLiveBilling.of(prefs.getString("gptLiveBilling", null))
        set(value) = prefs.edit().putString("gptLiveBilling", value.key).apply()

    /** GPT-Live's voice on the ChatGPT plan, and on the API key, which has other voices; null uses the host's. */
    var gptLiveVoice: String?
        get() = prefs.getString("gptLiveVoice", null)
        set(value) = prefs.edit().putString("gptLiveVoice", value).apply()

    var gptLiveApiVoice: String?
        get() = prefs.getString("gptLiveApiVoice", null)
        set(value) = prefs.edit().putString("gptLiveApiVoice", value).apply()

    /** The minutes an API-key call may run; 0 is no limit (iOS `GPTLiveAPICallLimit`). */
    var gptLiveApiMaxMinutes: Int
        get() = prefs.getInt("gptLiveApiMaxMinutes", 20)
        set(value) = prefs.edit().putInt("gptLiveApiMaxMinutes", value).apply()

    /** Calls Hermes places may use the API key too. Off: nobody pays per minute for a call they didn't start. */
    var gptLiveApiHermesCalls: Boolean
        get() = prefs.getBoolean("gptLiveApiHermesCalls", false)
        set(value) = prefs.edit().putBoolean("gptLiveApiHermesCalls", value).apply()

    /** GPT-Live speaks as the profile's SOUL.md persona. Off until turned on: it sends SOUL.md to OpenAI. */
    var gptLivePersonality: Boolean
        get() = prefs.getBoolean("gptLivePersonality", false)
        set(value) = prefs.edit().putBoolean("gptLivePersonality", value).apply()

    private val _liveConsent = MutableStateFlow(
        (DirectLiveProvider.entries + GptLiveProvider).filter { prefs.getBoolean(consentKey(it), false) }.toSet(),
    )

    /**
     * The live providers the user lets hear their calls (iOS `LiveVoiceProviderConsent`). Each asks once,
     * so another provider asks again; Local Live stays with the user's own server and never does.
     */
    val liveConsent: StateFlow<Set<LiveVoiceProvider>> = _liveConsent.asStateFlow()

    fun setLiveConsent(provider: LiveVoiceProvider, granted: Boolean) {
        prefs.edit().apply { if (granted) putBoolean(consentKey(provider), true) else remove(consentKey(provider)) }.apply()
        _liveConsent.update { if (granted) it + provider else it - provider }
    }

    private fun consentKey(provider: LiveVoiceProvider) = "liveConsent.${provider.key}"

    var keepScreenAwake: Boolean
        get() = prefs.getBoolean("keepScreenAwake", true)
        set(value) = prefs.edit().putBoolean("keepScreenAwake", value).apply()

    var animateCallOrb: Boolean
        get() = prefs.getBoolean("animateCallOrb", true)
        set(value) = prefs.edit().putBoolean("animateCallOrb", value).apply()

    /** Wake phrases, per profile, as kept (empty: wake is off). */
    fun wakePhrases(profile: String): List<String> =
        WakePhraseMatcher.canonicalizedList(
            (prefs.getString("wake.$profile", null) ?: "").split(SEPARATOR),
        )

    fun setWakePhrases(profile: String, phrases: List<String>) {
        val kept = WakePhraseMatcher.canonicalizedList(phrases)
        prefs.edit().apply {
            if (kept.isEmpty()) remove("wake.$profile") else putString("wake.$profile", kept.joinToString(SEPARATOR))
        }.apply()
    }

    /** Whether a wake phrase starts a new conversation rather than continuing the last (iOS `startsFreshConversation`). */
    var wakeStartsFresh: Boolean
        get() = prefs.getBoolean("wakeStartsFresh", false)
        set(value) = prefs.edit().putBoolean("wakeStartsFresh", value).apply()

    /** Listens for the wake phrases with the screen off or the phone locked too. */
    var wakeWhileLocked: Boolean
        get() = prefs.getBoolean("wakeWhileLocked", false)
        set(value) = prefs.edit().putBoolean("wakeWhileLocked", value).apply()

    /** [wakeWhileLocked] only on a charger; on until changed, as listening for hours costs battery. */
    var wakeOnlyCharging: Boolean
        get() = prefs.getBoolean("wakeOnlyCharging", true)
        set(value) = prefs.edit().putBoolean("wakeOnlyCharging", value).apply()

    /** The chat last on screen for [dashboard] (stored session id and profile), kept for a wake phrase said elsewhere. */
    fun lastChat(dashboard: String?): Pair<String, String?>? {
        val key = dashboard?.takeIf { it.isNotBlank() } ?: return null
        if (prefs.getString("lastChat.dashboard", null) != key) return null
        return prefs.getString("lastChat.stored", null)?.let { it to prefs.getString("lastChat.profile", null) }
    }

    fun setLastChat(dashboard: String?, stored: String, profile: String?) {
        if (dashboard.isNullOrBlank() || stored.isBlank()) return
        prefs.edit().putString("lastChat.dashboard", dashboard).putString("lastChat.stored", stored)
            .putString("lastChat.profile", profile).apply()
    }

    private companion object {
        const val NAME = "conduit_voice"
        const val SEPARATOR = "\n"
    }
}
