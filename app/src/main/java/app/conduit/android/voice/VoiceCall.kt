package app.conduit.android.voice

/**
 * What the voice conversation screen drives, whichever voice mode runs it:
 * the Classic conversation ([VoiceConversationController]) or a live
 * provider ([app.conduit.android.voice.live.GeminiLiveConversationController]).
 * Every property is Compose state in its implementation.
 */
interface VoiceCall {
    val state: VoiceState
    val isMicrophonePaused: Boolean
    val isOutputMuted: Boolean
    val isActive: Boolean
    /** 0…1, the microphone's level while it is live. */
    val level: Float
    /** 0…1, the model's voice level while it plays; 0 for modes without a metered speaker. */
    val outputLevel: Float get() = 0f
    /** What was said and what Hermes answered, newest last. */
    val lastHeard: String
    val lastReply: String
    val interruptAvailable: Boolean

    /**
     * What Hermes wrote for the call's screen: a table, code or links the reply's speech left out, so
     * it can be read instead of heard. Empty for the modes that show nothing (Local Live fills it).
     */
    val visualText: String get() = ""

    /** A live call's lines as spoken; null for Classic, whose words are the chat's own turns. */
    val transcript: CallTranscript? get() = null

    /** A line under the status of a live call: who pays for it, or why it is ending. Empty when there is nothing to say. */
    val note: String get() = ""

    /** A live call is still opening (or reopening) its connection. */
    val isConnecting: Boolean get() = false

    /** True once the microphone / speech recognizer is open and ready to capture speech. */
    val isListeningReady: Boolean get() = true

    /** Push to talk applies to this call (Settings > Voice > Push to talk): the screen shows a hold button. */
    val isPushToTalk: Boolean get() = false
    val isPushToTalkHeld: Boolean get() = false

    fun start()
    fun listen()
    fun interrupt()
    fun pauseMicrophone()
    fun muteOutput(muted: Boolean)
    fun close()
    fun release()

    /** Tells a live model quietly that a picture came to the call's chat, or was removed. */
    fun notePendingPicture(notice: String) {}

    /** The hold button went down. */
    fun beginPushToTalk() {}
    /** The hold button came up; [send] false is sliding away to cancel. */
    fun endPushToTalk(send: Boolean) {}
}
