package app.conduit.android.voice.wake

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * Turns 16 kHz speech into the 80 log mel energies per 10 ms that the wake phrase model was trained on. The numbers
 * are Kaldi's `fbank` with a Povey window, `snip_edges=false`, no dither and 20 to 7600 Hz, as sherpa-onnx computes them.
 */
internal class SpeechFeatures {
    /** Samples of the frame being filled. The first one begins 7.5 ms before the sound, which Kaldi fills with its mirror image. */
    private val window = FloatArray(LENGTH)
    private var filled = BEFORE
    private var isFirst = true
    private val re = FloatArray(FFT)
    private val im = FloatArray(FFT)

    /** Adds [count] samples and hands each finished frame to [onFrame], which must copy what it keeps. */
    fun add(samples: ShortArray, count: Int, onFrame: (FloatArray) -> Unit) {
        for (i in 0 until count) {
            window[filled++] = samples[i] / 32768f
            if (filled < LENGTH) continue
            if (isFirst) for (k in 0 until BEFORE) window[k] = window[2 * BEFORE - 1 - k]
            isFirst = false
            onFrame(frame())
            window.copyInto(window, 0, SHIFT, LENGTH)
            filled = LENGTH - SHIFT
        }
    }

    private fun frame(): FloatArray {
        val mean = window.average().toFloat()
        re.fill(0f); im.fill(0f)
        for (i in 0 until LENGTH) {
            val previous = window[if (i == 0) 0 else i - 1] - mean
            re[i] = (window[i] - mean - PRE_EMPHASIS * previous) * POVEY[i]
        }
        fft()
        return FloatArray(BINS) { bin ->
            var energy = 0f
            MEL[bin].let { (first, weights) ->
                for (k in weights.indices) energy += weights[k] * (re[first + k] * re[first + k] + im[first + k] * im[first + k])
            }
            ln(maxOf(energy, FLOOR))
        }
    }

    /** In place, radix 2. */
    private fun fft() {
        var j = 0
        for (i in 1 until FFT) {
            var bit = FFT shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var size = 2
        while (size <= FFT) {
            val half = size / 2
            for (start in 0 until FFT step size) for (k in 0 until half) {
                val c = COS[k * (FFT / size)]; val s = SIN[k * (FFT / size)]
                val a = start + k; val b = a + half
                val x = re[b] * c - im[b] * s; val y = re[b] * s + im[b] * c
                re[b] = re[a] - x; im[b] = im[a] - y
                re[a] += x; im[a] += y
            }
            size *= 2
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val BINS = 80
        private const val LENGTH = 400
        private const val SHIFT = 160
        private const val BEFORE = (LENGTH - SHIFT) / 2
        private const val FFT = 512
        private const val PRE_EMPHASIS = 0.97f
        private const val FLOOR = 1.1920929e-7f
        private val COS = FloatArray(FFT / 2) { cos(2 * PI * it / FFT).toFloat() }
        private val SIN = FloatArray(FFT / 2) { -sin(2 * PI * it / FFT).toFloat() }
        private val POVEY = FloatArray(LENGTH) { (0.5 - 0.5 * cos(2 * PI * it / (LENGTH - 1))).pow(0.85).toFloat() }

        private fun mel(hertz: Double) = 1127.0 * ln(1 + hertz / 700)

        /** Per bin, the first spectrum line and the weights from there on: triangles evenly spaced in mel. */
        private val MEL: List<Pair<Int, FloatArray>> = run {
            val low = mel(20.0)
            val step = (mel(7600.0) - low) / (BINS + 1)
            List(BINS) { bin ->
                val left = low + bin * step
                val lines = (0 until FFT / 2).map { it to mel(it * SAMPLE_RATE / FFT.toDouble()) }
                    .filter { (_, m) -> m > left && m < left + 2 * step }
                lines.first().first to FloatArray(lines.size) { i ->
                    val m = lines[i].second
                    ((if (m <= left + step) m - left else left + 2 * step - m) / step).toFloat()
                }
            }
        }
    }
}
