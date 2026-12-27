package app.conduit.android.voice.wake

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p

/**
 * Looks for [phrases], each a list of the model's tokens, in what the model hears. This is sherpa-onnx's keyword search
 * (`transducer-keyword-decoder.cc` and `context-graph.cc`, Apache-2.0): a beam search that favours the phrases' tokens,
 * and forgets everything as soon as nothing heard could begin one.
 */
internal class PhraseSearch(
    private val phrases: List<List<Int>>,
    private val boost: Float,
    private val threshold: Float,
) {
    /** [matched] is the part of a phrase said so far; [before] and [last] are the last two tokens, whatever they belong to. */
    private data class Path(
        val matched: List<Int>, val before: Int, val last: Int,
        val chances: List<Float>, val score: Double, val pause: Int,
    )

    private val beginnings = phrases.flatMap { p -> p.indices.map { p.subList(0, it + 1) } }.toSet()
    private var paths = listOf(START)

    /** How long nothing but silence and unrelated sounds has been heard, in frames. */
    var quietFrames = 0
        private set

    fun reset() { paths = listOf(START); quietFrames = 0 }

    /**
     * Takes one frame. [scores] gives the model's raw scores for the token that follows the two given ones.
     * Returns the index in [phrases] of the one that was just said, or null.
     */
    fun frame(scores: (Int, Int) -> FloatArray): Int? {
        val chances = paths.map { logSoftmax(scores(it.before, it.last)) }
        paths = likeliest(chances).map { (path, token) -> paths[path].next(token, chances[path][token]) }
            .groupBy { Triple(it.matched, it.before, it.last) }.values.map { same -> same.reduce(::merge) }
        val best = paths.maxBy { it.score }
        quietFrames = best.pause
        val said = phrases.indices.filter { best.matched.endsWith(phrases[it]) }.maxByOrNull { phrases[it].size } ?: return null
        if (best.pause <= PAUSE || best.chances.takeLast(phrases[said].size).average() < threshold) return null
        reset()
        return said
    }

    /** The [WIDTH] best ways to go on, as path and token. A plain loop, because it runs over 2,000 numbers 25 times a second. */
    private fun likeliest(chances: List<FloatArray>): List<Pair<Int, Int>> {
        val best = ArrayList<Pair<Int, Int>>(WIDTH + 1)
        val scores = ArrayList<Double>(WIDTH + 1)
        chances.forEachIndexed { path, row ->
            for (token in row.indices) {
                val score = paths[path].score + row[token]
                if (best.size == WIDTH && score <= scores.last()) continue
                val place = scores.indexOfFirst { it < score }.let { if (it < 0) best.size else it }
                best.add(place, path to token); scores.add(place, score)
                if (best.size > WIDTH) { best.removeAt(WIDTH); scores.removeAt(WIDTH) }
            }
        }
        return best
    }

    private fun Path.next(token: Int, chance: Float): Path {
        if (token == BLANK || token == UNKNOWN) return copy(score = score + chance, pause = pause + 1)
        var kept = matched + token
        while (kept.isNotEmpty() && kept !in beginnings) kept = kept.drop(1)
        val whole = phrases.filter { kept.endsWith(it) }.sumOf { it.size }
        val next = score + chance + boost * (kept.size - matched.size + whole)
        return if (kept.isEmpty()) START.copy(score = next)
        else Path(kept, last, token, (chances + exp(chance)).takeLast(kept.size), next, 0)
    }

    private fun merge(a: Path, b: Path): Path {
        val (high, low) = if (a.score >= b.score) a to b else b to a
        return high.copy(score = high.score + ln1p(exp(low.score - high.score)))
    }

    private fun List<Int>.endsWith(end: List<Int>) = size >= end.size && subList(size - end.size, size) == end

    private fun logSoftmax(scores: FloatArray): FloatArray {
        val top = scores.max()
        val sum = ln(scores.sumOf { exp((it - top).toDouble()) }).toFloat()
        return FloatArray(scores.size) { scores[it] - top - sum }
    }

    private companion object {
        const val BLANK = 0
        const val UNKNOWN = 2
        /** Paths kept per frame, and the frames of quiet after a phrase that end it. */
        const val WIDTH = 4
        const val PAUSE = 1
        val START = Path(emptyList(), -1, BLANK, emptyList(), 0.0, 0)
    }
}
