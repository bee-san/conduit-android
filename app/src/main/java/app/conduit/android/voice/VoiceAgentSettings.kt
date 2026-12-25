package app.conduit.android.voice

import app.conduit.android.data.AgentSetting
import app.conduit.android.data.tr
import app.conduit.android.voice.live.LiveAnswerLength
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean

/**
 * The voice settings Conduit lets Hermes change: those of iOS' list (`AppState+AgentSettings.swift`) this
 * port has, with iOS' keys and tiers. Each writes through the property the Voice page writes.
 *
 * Left out on purpose: speech providers and keys (Hermes' own settings), the wake phrase, Calls from
 * Hermes, the "Let Hermes change settings" mode itself, and anything that needs a permission prompt.
 */
fun voiceAgentSettings(prefs: VoicePrefs): List<AgentSetting> = listOf(
    choice(
        key = "voice.mode", section = "Voice mode", title = "Voice mode", isSmall = false,
        description = "Which engine voice conversations use, from the next one on. classic: Hermes' own speech to text and voice, " +
            "works with any server. gemini: Gemini Live, needs a Gemini key on the host. qwen: Qwen Live, a DashScope key. " +
            "gpt: GPT-Live, a ChatGPT sign-in. grok: Grok Live, an xAI sign-in. " +
            "local-live: a call through the user's own speech server. " +
            "All but classic need the notifier plugin.",
        choices = VoiceMode.entries.map { it.key to it.title },
        display = { tr(VoiceMode.of(it).title) },
        read = { prefs.voiceMode.key },
        write = { prefs.voiceMode = VoiceMode.of(it) },
    ),
    choice(
        key = "voice.live.answer_length", section = "Live voice", title = "Answer length", isSmall = true,
        description = "How much live models say when asked something: concise (the point), standard (the answer with the details that make it useful), detailed.",
        choices = LiveAnswerLength.entries.map { it.key to it.name },
        display = { tr(LiveAnswerLength.of(it).label) },
        read = { LiveAnswerLength.of(prefs.liveAnswerLength).key },
        write = { prefs.liveAnswerLength = it },
    ),
    switch(
        key = "voice.read_replies_aloud", section = "Read Aloud", title = "Read replies aloud",
        description = "Reads each reply in the open chat aloud as it arrives, typed or dictated messages included. Off means only the speaker button under a reply reads it.",
        read = { prefs.readRepliesAloud },
        write = { prefs.readRepliesAloud = it },
    ),
    // It keeps the microphone on: asks, like every such setting.
    switch(
        key = "voice.continuous_conversation", section = "Conversation", title = "Continuous Conversation",
        description = "In Classic voice, listens again after each reply instead of waiting for a tap. Not used while push to talk is on.",
        read = { prefs.continuousConversation },
        write = { prefs.continuousConversation = it },
    ),
    switch(
        key = "voice.push_to_talk", section = "Conversation", title = "Push to talk",
        description = "In Classic voice, the user holds the voice screen's main button to speak and releases it to send, instead of a pause ending the turn.",
        read = { prefs.pushToTalk },
        write = { prefs.pushToTalk = it },
    ),
    choice(
        key = "voice.turn_pause", section = "Conversation", title = "Pause before sending", isSmall = true,
        description = "In Classic voice, how long the user can pause before their turn ends and is sent. standard: about 1 to 2 seconds. " +
            "longer: 3.5 seconds. longest: 5 seconds. Also in calls from Hermes. Not used while push to talk is on.",
        choices = TurnPause.entries.map { it.key to it.title },
        display = { tr(TurnPause.of(it).title) },
        read = { prefs.turnPause.key },
        write = { prefs.turnPause = TurnPause.of(it) },
    ),
)

/** A switch, which always asks: so far none of them only changes how voice sounds. */
private fun switch(
    key: String,
    section: String,
    title: String,
    description: String,
    read: () -> Boolean,
    write: (Boolean) -> Unit,
) = AgentSetting(
    key, section, title, description, isSmall = false, choices = null,
    display = { if (it.boolean) tr("On") else tr("Off") },
    read = { JsonPrimitive(read()) },
    write = { write(it.boolean) },
)

private fun choice(
    key: String,
    section: String,
    title: String,
    description: String,
    isSmall: Boolean,
    choices: List<Pair<String, String>>,
    display: (String) -> String,
    read: () -> String,
    write: (String) -> Unit,
) = AgentSetting(
    key, section, title, description, isSmall, choices,
    display = { display(it.content) },
    read = { JsonPrimitive(read()) },
    write = { write(it.content) },
)
