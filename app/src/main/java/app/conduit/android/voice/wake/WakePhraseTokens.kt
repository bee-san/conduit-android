package app.conduit.android.voice.wake

import android.content.Context
import app.conduit.android.voice.WakePhraseMatcher

/**
 * Splits a phrase into the pieces of words the model knows, as its SentencePiece BPE model does: letters first, then
 * the best scored neighbours joined until none fit. [pieces] is that model's list, each with its score, in token order.
 */
internal class WakePhraseTokens(pieces: List<Pair<String, Float>>) {
    private val ids = pieces.withIndex().associate { (id, piece) -> piece.first to id }
    private val scores = pieces.toMap()

    fun encode(phrase: String): List<Int> {
        val parts = spoken(phrase).joinToString("") { WORD + it.uppercase() }.map(Char::toString).toMutableList()
        while (true) {
            val best = (0 until parts.size - 1).filter { parts[it] + parts[it + 1] in scores }
                .maxByOrNull { scores.getValue(parts[it] + parts[it + 1]) } ?: break
            parts[best] += parts.removeAt(best + 1)
        }
        return parts.map { ids[it] ?: UNKNOWN }
    }

    companion object {
        private const val WORD = "\u2581"
        private const val UNKNOWN = 2

        fun load(context: Context) = WakePhraseTokens(
            context.assets.open("wake/tokens.txt").bufferedReader().readLines().map { line ->
                line.substringBefore('\t') to line.substringAfter('\t').toFloat()
            },
        )

        /** Whether the model has letters for [phrase]: A to Z only, and at least two words. */
        fun canHear(phrase: String): Boolean =
            WakePhraseMatcher.isUsable(phrase) && spoken(phrase).all { word -> word.all { it in 'a'..'z' } }

        /** The words, without accents and apostrophes. The matcher shortens "okay", which the model has written out. */
        private fun spoken(phrase: String) = WakePhraseMatcher.tokens(phrase.replace(Regex("['’]"), "")).map { if (it == "ok") "okay" else it }
    }
}
