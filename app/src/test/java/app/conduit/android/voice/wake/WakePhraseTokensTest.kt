package app.conduit.android.voice.wake

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTokensTest {
    private val tokens = WakePhraseTokens(
        File("src/main/assets/wake/tokens.txt").readLines().map { it.substringBefore('\t') to it.substringAfter('\t').toFloat() },
    )

    /** What SentencePiece makes of the same words with the model's own file. */
    @Test fun splitsPhrasesAsTheModelLearnedThem() {
        assertEquals(listOf(49, 17, 151, 145, 3), tokens.encode("Hey Hermes"))
        assertEquals(listOf(49, 17, 104, 11, 28, 65), tokens.encode("hey, conduit!"))
        assertEquals(listOf(472, 271, 28, 81), tokens.encode("OK computer"))
        assertEquals(listOf(311, 107, 24, 9, 12, 151, 145, 3), tokens.encode("Good morning Hermes"))
        assertEquals(listOf(94, 3, 141, 424, 24, 168, 3), tokens.encode("What's up Jarvis"))
    }

    @Test fun knowsWhichPhrasesItCanHear() {
        listOf("Hey Hermes", "What's up Jarvis", "Okay computer").forEach { assertTrue(it, WakePhraseTokens.canHear(it)) }
        listOf("Hermes", "don't", "\u4f60\u597d Hermes", "Hey R2D2", "").forEach { assertFalse(it, WakePhraseTokens.canHear(it)) }
    }
}
