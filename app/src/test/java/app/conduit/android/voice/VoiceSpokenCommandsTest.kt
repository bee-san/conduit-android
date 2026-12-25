package app.conduit.android.voice

import app.conduit.android.data.AppStrings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSpokenCommandsTest {
    private fun ends(utterance: String) = VoiceSpokenCommands.asksToEndCall(utterance)

    @Test fun aWholeGoodbyeEndsTheCall() {
        listOf(
            "Goodbye.", "Good bye", "bye bye", "Bye. Goodbye.", "Okay, goodbye.", "Bye, thanks!", "That\u2019s all for now",
            "All right, thank you, bye", "Hang up", "Please end the call now.",
        ).forEach { assertTrue(it, ends(it)) }
    }

    @Test fun aGoodbyeInsideASentenceDoesNot() {
        listOf(
            "", "Okay.", "thanks", "Say goodbye to the old server", "Remind me to say bye", "bye bye bye bye",
            "How do I end a call on Android?",
        ).forEach { assertFalse(it, ends(it)) }
    }

    @Test fun phrasesOfAnotherLanguageMatchWithoutSpaces() {
        val chinese = listOf("再见", "就这样吧")
        assertTrue(VoiceSpokenCommands.asksToEndCall("好的，再见。", chinese))
        assertTrue(VoiceSpokenCommands.asksToEndCall("就这样吧，谢谢", chinese))
        assertFalse(VoiceSpokenCommands.asksToEndCall("再见到他的时候告诉我", chinese))
    }

    @Test fun theAppLanguagesOwnGoodbyeWorksToo() {
        // The German resource of the English phrases, as `AppStrings` finds it.
        AppStrings.resolver = { if (AppStrings.resourceName(it) == "l_43fef29d83f4") "tschüss|gespräch beenden" else null }
        try {
            assertTrue(ends("Okay, tschüss!"))
            assertTrue(ends("Hang up"))
        } finally {
            AppStrings.resolver = null
        }
    }

    @Test fun readsTheModelsEndMarker() {
        listOf("End call:", " end the call: bye", "End-call:").forEach { assertTrue(it, VoiceSpokenCommands.isEndCallMarker(it)) }
        listOf("End call", "Tell Sam to end call: now").forEach { assertFalse(it, VoiceSpokenCommands.isEndCallMarker(it)) }
    }
}
