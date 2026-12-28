package app.conduit.android.voice.wake

import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhraseSearchTest {
    private val hey = 3
    private val her = 4
    private val mes = 5
    private val other = 6
    private val heyHermes = listOf(hey, her, mes)
    private val quiet = listOf(0 to 0.99)

    /** What the model hears in one moment: chances for some tokens, the rest shared among the others. */
    private fun moment(vararg chances: Pair<Int, Double>) = FloatArray(8) { token ->
        ln(chances.toMap()[token] ?: ((1 - chances.sumOf { it.second }) / (8 - chances.size))).toFloat()
    }

    private fun PhraseSearch.said(vararg moments: List<Pair<Int, Double>>): List<Int> =
        (moments.toList() + List(4) { quiet }).mapNotNull { m -> frame { _, _ -> moment(*m.toTypedArray()) } }

    private fun search(vararg phrases: List<Int>, threshold: Float = 0.25f) = PhraseSearch(phrases.toList(), boost = 1f, threshold = threshold)

    @Test fun hearsThePhraseOnceItEnds() {
        val search = search(heyHermes)
        assertEquals(listOf(0), search.said(listOf(hey to 0.9), quiet, listOf(her to 0.9), listOf(mes to 0.9)))
        assertEquals("and again", listOf(0), search.said(listOf(hey to 0.9), listOf(her to 0.9), listOf(mes to 0.9)))
    }

    @Test fun hearsItAfterOtherWordsAndAFalseStart() {
        assertEquals(listOf(0), search(heyHermes).said(listOf(other to 0.9), listOf(hey to 0.9), listOf(hey to 0.9), listOf(her to 0.9), listOf(mes to 0.9)))
    }

    @Test fun staysQuietForPartsOfItAndOtherOrders() {
        val search = search(heyHermes)
        assertTrue(search.said(listOf(hey to 0.9), listOf(her to 0.9)).isEmpty())
        assertTrue(search.said(listOf(her to 0.9), listOf(mes to 0.9), listOf(hey to 0.9)).isEmpty())
        assertTrue(search.said(listOf(hey to 0.9), listOf(other to 0.9), listOf(mes to 0.9)).isEmpty())
    }

    @Test fun staysQuietWhenTheModelIsUnsure() {
        val unsure = arrayOf(listOf(hey to 0.4), listOf(her to 0.4), listOf(mes to 0.4))
        assertTrue(search(heyHermes, threshold = 0.5f).said(*unsure).isEmpty())
        assertEquals(listOf(0), search(heyHermes, threshold = 0.25f).said(*unsure))
    }

    @Test fun tellsPhrasesApart() {
        val search = search(heyHermes, listOf(hey, other))
        assertEquals(listOf(1), search.said(listOf(hey to 0.9), listOf(other to 0.9)))
        assertEquals(listOf(0), search.said(listOf(hey to 0.9), listOf(her to 0.9), listOf(mes to 0.9)))
    }

    @Test fun theModelIsAskedAboutTheTokensItHeardLast() {
        val search = search(heyHermes)
        val asked = mutableListOf<Pair<Int, Int>>()
        fun next(vararg chances: Pair<Int, Double>) = search.frame { before, last -> asked += before to last; moment(*chances) }
        next(hey to 0.9); next(her to 0.9); assertNull(next(0 to 0.9))
        assertEquals("nothing yet", -1 to 0, asked.first())
        assertTrue(asked.toString(), 0 to hey in asked && hey to her in asked)
    }

    @Test fun countsTheQuietTime() {
        val search = search(heyHermes)
        search.said(listOf(hey to 0.9))
        assertEquals(4, search.quietFrames)
        search.reset()
        assertEquals(0, search.quietFrames)
    }
}
