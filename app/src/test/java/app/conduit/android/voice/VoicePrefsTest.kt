package app.conduit.android.voice

import android.app.Application
import android.content.Context
import app.conduit.android.voice.live.DirectLiveProvider
import app.conduit.android.voice.live.GptLiveProvider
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
class VoicePrefsTest {
    @Test fun `speech output migrates from the legacy boolean and keeps the three choices`() {
        val context: Application = RuntimeEnvironment.getApplication()
        val raw = context.getSharedPreferences("conduit_voice", Context.MODE_PRIVATE)
        raw.edit().clear().putBoolean("speaksWithHermes", true).apply()
        val prefs = VoicePrefs(context)
        assertEquals(VoiceSpeechOutput.Hermes, prefs.speechOutput)
        assertTrue(prefs.speaksWithHermes)

        prefs.speechOutput = VoiceSpeechOutput.SpeechServer
        assertEquals(VoiceSpeechOutput.SpeechServer, prefs.speechOutput)
        assertFalse(prefs.speaksWithHermes)
        assertEquals("speechServer", raw.getString("speechOutput", null))
        assertFalse(raw.contains("speaksWithHermes"))

        raw.edit().clear().putBoolean("speaksWithHermes", false).apply()
        assertEquals(VoiceSpeechOutput.OnDevice, VoicePrefs(context).speechOutput)
        raw.edit().clear().apply()
        assertEquals(VoiceSpeechOutput.OnDevice, VoicePrefs(context).speechOutput)
    }

    @Test fun `calls are saved and Classic stops when locked until changed`() {
        val context: Application = RuntimeEnvironment.getApplication()
        assertTrue(VoicePrefs(context).saveVoiceCalls)
        assertFalse(VoicePrefs(context).keepListeningWhenLocked)
        VoicePrefs(context).saveVoiceCalls = false
        VoicePrefs(context).keepListeningWhenLocked = true
        assertFalse(VoicePrefs(context).saveVoiceCalls)
        assertTrue(VoicePrefs(context).keepListeningWhenLocked)
    }

    @Test fun `the pause that ends a turn is standard until another is chosen`() {
        val context: Application = RuntimeEnvironment.getApplication()
        assertEquals(TurnPause.Standard, VoicePrefs(context).turnPause)
        VoicePrefs(context).turnPause = TurnPause.Longest
        assertEquals(TurnPause.Longest, VoicePrefs(context).turnPause)
        context.getSharedPreferences("conduit_voice", Context.MODE_PRIVATE).edit().putString("turnPause", "gone").apply()
        assertEquals(TurnPause.Standard, VoicePrefs(context).turnPause)
    }

    @Test fun `each live provider asks once until its consent is taken back`() {
        val context: Application = RuntimeEnvironment.getApplication()
        val prefs = VoicePrefs(context)
        assertEquals(emptySet<DirectLiveProvider>(), prefs.liveConsent.value)

        prefs.setLiveConsent(DirectLiveProvider.Gemini, granted = true)
        assertEquals("another provider asks again", setOf(DirectLiveProvider.Gemini), prefs.liveConsent.value)
        assertEquals("kept", setOf(DirectLiveProvider.Gemini), VoicePrefs(context).liveConsent.value)

        prefs.setLiveConsent(GptLiveProvider, granted = true)
        assertEquals("GPT-Live too", setOf(DirectLiveProvider.Gemini, GptLiveProvider), VoicePrefs(context).liveConsent.value)
        prefs.setLiveConsent(GptLiveProvider, granted = false)
        prefs.setLiveConsent(DirectLiveProvider.Gemini, granted = false)
        assertEquals(emptySet<DirectLiveProvider>(), prefs.liveConsent.value)
        assertEquals(emptySet<DirectLiveProvider>(), VoicePrefs(context).liveConsent.value)
    }
}
