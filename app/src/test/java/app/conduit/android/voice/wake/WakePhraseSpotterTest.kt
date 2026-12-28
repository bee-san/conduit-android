package app.conduit.android.voice.wake

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseSpotterTest {
    private val tokens = WakePhraseTokens(listOf("<blk>" to 0f, "<sos/eos>" to 0f, "<unk>" to 0f, "\u2581HEY" to -1f, "\u2581YOU" to -1f))

    /** Hears [script], one token a step, and quiet after it. */
    private class FakeModel(val script: List<Int> = emptyList()) : WakeModel {
        val windows = mutableListOf<FloatArray>()
        var resets = 0
        var isClosed = false
        override fun listen(frames: FloatArray) { windows += frames.copyOf() }
        override fun scores(step: Int, before: Int, last: Int): FloatArray {
            val token = script.getOrElse((windows.size - 1) * WakeModel.STEPS + step) { 0 }
            return FloatArray(5) { if (it == token) 8f else 0f }
        }
        override fun reset() { resets++ }
        override fun close() { isClosed = true }
    }

    private fun sound(seconds: Double, sample: (Int) -> Int = { 0 }) = ByteArray((seconds * 32_000).toInt()).also { bytes ->
        for (i in 0 until bytes.size / 2) sample(i).let { bytes[2 * i] = it.toByte(); bytes[2 * i + 1] = (it shr 8).toByte() }
    }

    @Test fun hearsAPhraseHoweverTheSoundIsCut() {
        for (piece in listOf(320, 3200, 32_000)) {
            val spotter = WakePhraseSpotter(FakeModel(listOf(0, 3, 4)), tokens, listOf("Hey you"))
            assertEquals("pieces of $piece bytes", 1, sound(2.0).toList().chunked(piece).count { spotter.hears(it.toByteArray()) })
        }
    }

    @Test fun staysQuietForSomethingElse() {
        val spotter = WakePhraseSpotter(FakeModel(listOf(0, 4, 3)), tokens, listOf("Hey you"))
        assertFalse(spotter.hears(sound(2.0)))
    }

    @Test fun eachStepSeesTheEndOfTheLastOneAgain() {
        val model = FakeModel()
        WakePhraseSpotter(model, tokens, listOf("Hey you")).hears(sound(1.2) { (3000 * sin(it * it / 90_000.0)).roundToInt() })
        val overlap = (WakeModel.WINDOW - WakeModel.FRAMES) * SpeechFeatures.BINS
        assertTrue(model.windows.size >= 2)
        model.windows.zipWithNext { a, b -> assertEquals(a.takeLast(overlap), b.take(overlap)) }
    }

    @Test fun forgetsAfterASilence() {
        val model = FakeModel()
        val spotter = WakePhraseSpotter(model, tokens, listOf("Hey you"))
        spotter.hears(sound(1.5))
        assertEquals(0, model.resets)
        spotter.hears(sound(1.5))
        assertEquals(1, model.resets)
        spotter.close()
        assertTrue(model.isClosed)
    }

    /** Against kaldi-native-fbank 1.22, which sherpa-onnx uses: a tone, a sweep and some noise. */
    @Test fun featuresAreTheOnesTheModelLearnedFrom() {
        var seed = 1L
        val samples = ShortArray(8000) { n ->
            seed = (seed * 1103515245 + 12345) and 0x7fffffff
            val t = n / 16_000.0
            val tones = 8000 * sin(2 * PI * (200 * t + 3000 * t * t)) + 1000 * sin(2 * PI * 1234 * t)
            (Math.rint(tones) + (seed shr 16) % 400 - 200).toInt().toShort()
        }
        val frames = mutableListOf<FloatArray>()
        SpeechFeatures().add(samples, samples.size) { frames += it.copyOf() }
        EXPECTED.forEach { (number, bins) ->
            bins.forEachIndexed { i, bin -> assertEquals("frame $number bin ${i * 8}", bin, frames[number][i * 8], 0.02f) }
        }
    }

    private companion object {
        val EXPECTED = mapOf(
            0 to floatArrayOf(-4.302f, 1.309f, -3.726f, -6.39f, 0.795f, -4.327f, -4.219f, -3.64f, -4.366f, -3.243f),
            5 to floatArrayOf(-11.709f, -9.843f, 2.783f, -9.043f, 1.076f, -7.926f, -4.609f, -4.515f, -3.269f, -3.303f),
            20 to floatArrayOf(-14.942f, -11.63f, -11.345f, -8.668f, 1.15f, -5.613f, -5.452f, -5.075f, -4.45f, -2.726f),
        )
    }
}
