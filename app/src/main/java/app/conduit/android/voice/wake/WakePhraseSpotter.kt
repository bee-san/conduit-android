package app.conduit.android.voice.wake

import android.content.Context
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.Interpreter

/** The small speech model behind the wake phrase. It works in steps of [FRAMES] new frames, each seen with some after it. */
internal interface WakeModel : Closeable {
    /** Takes [WINDOW] frames of [SpeechFeatures], one after the other, and forgets nothing until [reset]. */
    fun listen(frames: FloatArray)
    /** How likely each token is in moment [step] of what [listen] took last, after the tokens [before] and [last]. */
    fun scores(step: Int, before: Int, last: Int): FloatArray
    fun reset()

    companion object {
        const val WINDOW = 45
        const val FRAMES = 32
        const val STEPS = 8
    }
}

/** Hears [phrases] in 16 kHz mono PCM. Keeps under half a second of sound, as numbers in memory. */
internal class WakePhraseSpotter(private val model: WakeModel, tokens: WakePhraseTokens, phrases: List<String>) : Closeable {
    private val features = SpeechFeatures()
    private val search = PhraseSearch(phrases.map(tokens::encode), BOOST, THRESHOLD)
    private val frames = FloatArray(WakeModel.WINDOW * SpeechFeatures.BINS)
    private var filled = 0

    fun hears(pcm: ByteArray): Boolean {
        val samples = ShortArray(pcm.size / 2)
        ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        var heard = false
        features.add(samples, samples.size) { frame ->
            frame.copyInto(frames, filled)
            filled += frame.size
            if (filled == frames.size) heard = step() || heard
        }
        return heard
    }

    private fun step(): Boolean {
        if (search.quietFrames > FORGET_AFTER) { model.reset(); search.reset() }
        model.listen(frames)
        filled = frames.size - WakeModel.FRAMES * SpeechFeatures.BINS
        frames.copyInto(frames, 0, frames.size - filled)
        return (0 until WakeModel.STEPS).count { step -> search.frame { before, last -> model.scores(step, before, last) } != null } > 0
    }

    override fun close() = model.close()

    private companion object {
        /** See docs/ARCHITECTURE.md for the measurements behind these two. */
        const val BOOST = 1f
        const val THRESHOLD = 0.15f
        /** 1.5 s without speech, in steps of 40 ms. */
        const val FORGET_AFTER = 37
    }
}

/** [WakeModel] on LiteRT, from `assets/wake`, which `tools/wake/convert.py` makes. */
internal class LiteRtWakeModel(context: Context) : WakeModel {
    private val encoder = Interpreter(asset(context, "encoder.tflite"), Interpreter.Options().setNumThreads(1))
    private val joiner = Interpreter(asset(context, "joiner.tflite"), Interpreter.Options().setNumThreads(1))
    /** Everything after the sound is memory, which goes back in with the next sound. */
    private var memory = List(encoder.inputTensorCount - 1) { buffer(encoder.getInputTensor(it + 1).numBytes()) }
    private var nextMemory = memory.map { buffer(it.capacity()) }
    private val sound = buffer(encoder.getInputTensor(0).numBytes())
    private val heard = buffer(encoder.getOutputTensor(0).numBytes())
    private val pair = buffer(8)
    private val scores = Array(1) { FloatArray(joiner.getOutputTensor(0).shape()[1]) }

    override fun listen(frames: FloatArray) {
        sound.clear(); sound.asFloatBuffer().put(frames)
        (memory + nextMemory + heard).forEach { it.rewind() }
        encoder.runForMultipleInputsOutputs(arrayOf(sound, *memory.toTypedArray()), mapOf<Int, Any>(0 to heard) + nextMemory.withIndex().associate { it.index + 1 to it.value })
        memory = nextMemory.also { nextMemory = memory }
    }

    override fun scores(step: Int, before: Int, last: Int): FloatArray {
        val size = heard.capacity() / WakeModel.STEPS
        heard.limit((step + 1) * size).position(step * size)
        val moment = heard.slice().order(ByteOrder.nativeOrder())
        heard.clear()
        pair.clear(); pair.putInt(before).putInt(last).rewind()
        joiner.runForMultipleInputsOutputs(arrayOf(moment, pair), mapOf<Int, Any>(0 to scores))
        return scores[0].copyOf()
    }

    override fun reset() = memory.forEach { m -> m.clear(); while (m.hasRemaining()) m.put(0) }

    override fun close() { encoder.close(); joiner.close() }

    private fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun asset(context: Context, name: String): ByteBuffer =
        context.assets.open("wake/$name").use { it.readBytes() }.let { bytes -> buffer(bytes.size).put(bytes).apply { rewind() } }
}
