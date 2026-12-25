package app.conduit.android.voice

/**
 * The voice behind the conversation sheet. iOS offers Classic plus the live
 * providers (Gemini Live, Qwen Live, GPT-Live, Grok Live, Local Live);
 * this port has them all, with Local Live in Hermes-turns mode only (its
 * agent mode, Live > Local, is not ported).
 */
enum class VoiceMode(val key: String, val title: String) {
    Classic("classic", "Classic"),
    GeminiLive("gemini", "Gemini Live"),
    QwenLive("qwen", "Qwen Live"),

    /**
     * GPT-Live over WebRTC, on the Hermes host's ChatGPT sign-in or API key. It has a transport, events and session
     * of its own ([app.conduit.android.voice.live.GptLiveSession]), so it is not a
     * [app.conduit.android.voice.live.DirectLiveProvider].
     */
    GptLive("gpt", "GPT-Live"),
    GrokLive("grok", "Grok Live"),

    /**
     * The user's own speech server (Hugging Face speech-to-speech), relayed by the Hermes host.
     * Not a [app.conduit.android.voice.live.DirectLiveProvider]: it runs its own session
     * ([app.conduit.android.voice.live.LocalLiveSession]) and gives every utterance to Hermes as a
     * chat turn, so it has no provider token or wire of its own.
     */
    LocalLive("local-live", "Local Live");

    /** Every mode but Classic is a live call: the model hears the user as they speak. */
    val isLive: Boolean get() = this != Classic

    /** The live provider behind this mode; null for the modes that run a session of their own. */
    val liveProvider: app.conduit.android.voice.live.DirectLiveProvider?
        get() = when (this) {
            Classic -> null
            GeminiLive -> app.conduit.android.voice.live.DirectLiveProvider.Gemini
            QwenLive -> app.conduit.android.voice.live.DirectLiveProvider.Qwen
            GptLive -> null
            GrokLive -> app.conduit.android.voice.live.DirectLiveProvider.Grok
            // Local Live speaks the speech server's own wire through its own session: it is not a
            // DirectLiveProvider, so no provider token, apparatus or branch in GeminiLiveSession applies.
            LocalLive -> null
        }

    /** Whose company hears the call, which the user has to allow first; null when none does. */
    val voiceGoesTo: app.conduit.android.voice.live.LiveVoiceProvider?
        get() = if (this == GptLive) app.conduit.android.voice.live.GptLiveProvider else liveProvider

    companion object {
        fun of(key: String?): VoiceMode = entries.firstOrNull { it.key == key } ?: Classic
    }
}
