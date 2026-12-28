package app.conduit.android.voice.wake

import android.content.Context
import app.conduit.android.voice.WakePhraseMatcher

/**
 * Splits a phrase into the pieces of words the model knows, as its SentencePiece unigram model does: the split with the
 * highest total score. [pieces] is that model's list, each with its score, in token order.
 */
internal class WakePhraseTokens(pieces: List<Pair<String, Float>>) {
    private val known = pieces.withIndex().associate { (id, piece) -> piece.first to (id to piece.second) }

    fun encode(phrase: String): List<Int> {
        val text = spoken(phrase).joinToString("") { WORD + it.uppercase() }
        // The best split of the first n letters. Every letter is a piece too, so there always is one.
        val best = arrayOfNulls<Pair<List<Int>, Float>>(text.length + 1)
        best[0] = emptyList<Int>() to 0f
        for (end in 1..text.length) {
            best[end] = (0 until end).mapNotNull { start ->
                val (id, score) = known[text.substring(start, end)] ?: return@mapNotNull null
                best[start]?.let { (ids, sum) -> ids + id to sum + score }
            }.maxByOrNull { it.second }
        }
        return best[text.length]?.first.orEmpty()
    }

    companion object {
        private const val WORD = "\u2581"

        fun load(context: Context) = WakePhraseTokens(
            context.assets.open("wake/tokens.txt").bufferedReader().readLines().map { line ->
                line.substringBefore('\t') to line.substringAfter('\t').toFloat()
            },
        )

        /** Whether the model has letters for [phrase]: A to Z only, and at least two words. */
        fun canHear(phrase: String): Boolean =
            spoken(phrase).let { words -> words.size >= 2 && words.all { word -> word.all { it in 'a'..'z' } } }

        /** The words, without accents and apostrophes. The matcher shortens "okay", which the model has written out. */
        private fun spoken(phrase: String) = WakePhraseMatcher.tokens(phrase.replace(Regex("['’]"), "")).map { if (it == "ok") "okay" else it }
    }
}
