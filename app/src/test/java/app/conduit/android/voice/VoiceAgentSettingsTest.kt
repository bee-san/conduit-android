package app.conduit.android.voice

import android.app.Application
import app.conduit.android.voice.live.LiveAnswerLength
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceAgentSettingsTest {
    private val prefs = VoicePrefs(RuntimeEnvironment.getApplication())
    private val settings = voiceAgentSettings(prefs)
    private fun setting(key: String) = settings.single { it.key == key }

    @Test fun `the list holds only what Hermes may change, and only two of them without asking`() {
        assertEquals(
            listOf("voice.mode", "voice.live.answer_length", "voice.read_replies_aloud", "voice.continuous_conversation", "voice.push_to_talk", "voice.turn_pause"),
            settings.map { it.key },
        )
        assertEquals(listOf("voice.live.answer_length", "voice.turn_pause"), settings.filter { it.isSmall }.map { it.key })
    }

    @Test fun `each setting reads and writes what the Voice page does`() {
        setting("voice.mode").write(JsonPrimitive("gemini"))
        setting("voice.live.answer_length").write(JsonPrimitive("concise"))
        setting("voice.turn_pause").write(JsonPrimitive("longest"))
        listOf("voice.read_replies_aloud", "voice.push_to_talk").forEach { setting(it).write(JsonPrimitive(true)) }
        setting("voice.continuous_conversation").write(JsonPrimitive(false))

        assertEquals(VoiceMode.GeminiLive, prefs.voiceMode)
        assertEquals(LiveAnswerLength.Concise.key, prefs.liveAnswerLength)
        assertEquals(TurnPause.Longest, prefs.turnPause)
        assertTrue(prefs.readRepliesAloud && prefs.pushToTalk)
        assertFalse(prefs.continuousConversation)
        assertEquals(listOf("Gemini Live", "Concise", "On", "Off", "On", "Longest"), settings.map { it.display(it.read()) })
    }

    /** The plugin (`settings_store.py`) refuses the whole list for one bad entry, and cuts long text. */
    @Test fun `every entry is one the plugin takes`() {
        for (setting in settings) {
            val wire = setting.toWire()
            fun text(name: String) = wire.getValue(name).jsonPrimitive.content
            assertTrue(setting.key, Regex("[a-z][a-z0-9_.]{0,63}").matches(setting.key))
            assertTrue(setting.key, text("description").length in 1..400 && text("title").length in 1..80)
            assertTrue(setting.key, setting.accepts(setting.read()))
            wire["choices"]?.jsonArray?.forEach { choice ->
                assertTrue(setting.key, choice.jsonObject.getValue("value").jsonPrimitive.content.length in 1..64)
            }
        }
    }
}
