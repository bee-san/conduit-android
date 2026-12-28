package app.conduit.android.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import app.conduit.android.data.VoiceBackend
import java.io.ByteArrayOutputStream

/**
 * Records the microphone as 16 kHz mono 16-bit PCM, the format iOS records
 * for Hermes (`DictationRecognizers.swift`, "16 kHz mono PCM16"), until
 * [stop]. The caller holds RECORD_AUDIO. A thread reads into memory; the
 * clip is capped at [MAXIMUM_SECONDS], because it is kept in memory.
 *
 * The microphone is opened from [MicInputPolicy.SOURCES]: `VOICE_RECOGNITION`
 * first, then `VOICE_COMMUNICATION`, then `MIC`. Some devices open the first
 * source and then deliver nothing but zeros (issue #220, Xiaomi 14T Pro on
 * Android 16, where the same microphone records fine through
 * `VOICE_COMMUNICATION`); [MicInputPolicy.step] decides when a source is dead
 * so the next one can be tried, and [onDeadInput] fires when every source has
 * been tried and none carried audio. Without that signal the caller would sit
 * on "Listening" with a flat level forever, which is exactly the bug.
 */
class PcmRecorder(
    private val onLevel: (Float) -> Unit = {},
    /** Each slice as it is read (for Hermes' live transcription socket). */
    private val onChunk: (ByteArray) -> Unit = {},
    /**
     * Every source opened but none delivered audio: the input is dead, not
     * merely quiet. Called once, on the recorder thread, after the read loop
     * has stopped; the caller surfaces an error instead of staying on
     * "Listening".
     */
    private val onDeadInput: () -> Unit = {},
    /** True during an active VoIP/Telecom call so `VOICE_COMMUNICATION` is tried first. */
    private val preferCommunication: Boolean = false,
    /** The audio session of each recording, before it starts. */
    private val onOpening: (Int) -> Unit = {},
    /** Off: only [onChunk] gets the sound, nothing is kept and there is no limit. */
    private val keepsAudio: Boolean = true,
) {
    private val sources: List<Int> = MicInputPolicy.sources(preferCommunication)
    private val capture = ActiveCapture<AudioRecord> {
        runCatching { it.stop() }
        it.release()
    }
    private var thread: Thread? = null
    private val out = PcmParts()
    @Volatile
    private var deadInputReported = false

    /** Opens the microphone and starts reading; false when it can't be opened. */
    @SuppressLint("MissingPermission")
    fun start(onLimit: () -> Unit = {}): Boolean {
        val first = openNext(0)
        if (first == null) {
            Log.w(VOICE_LOG_TAG, "PcmRecorder no source opened")
            return false
        }
        capture.begin(first.first)
        thread = Thread({ readLoop(first.second, onLimit) }, "conduit-pcm-recorder").also { it.start() }
        return true
    }

    /** Ends the recording and returns everything captured, in the parts Hermes transcribes. */
    fun stop(): List<ByteArray> {
        capture.markStopped()
        thread?.join(500)
        thread = null
        capture.releaseCurrent()
        return synchronized(out) { out.toList() }
    }

    /** Drops the recording. */
    fun cancel() {
        stop()
    }

    @SuppressLint("MissingPermission")
    private fun open(index: Int): AudioRecord? {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return null
        val r = try {
            AudioRecord(
                sources[index],
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimum, SAMPLE_RATE / 2),
            )
        } catch (e: Exception) {
            return null
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            return null
        }
        onOpening(r.audioSessionId)
        try {
            r.startRecording()
        } catch (e: Exception) {
            r.release()
            return null
        }
        return r
    }

    private fun readLoop(startIndex: Int, onLimit: () -> Unit) {
        val buffer = ByteArray(SAMPLE_RATE / 5)
        val limit = SAMPLE_RATE * 2 * MAXIMUM_SECONDS
        var index = startIndex
        var attemptStartedAt = System.currentTimeMillis()
        var sawAudio = false
        var lastReadAt = attemptStartedAt
        while (capture.isRunning) {
            val r = capture.current() ?: return
            val n = try {
                r.read(buffer, 0, buffer.size)
            } catch (e: Exception) {
                -1
            }
            if (!capture.isRunning) return
            // It worked and then broke: without this, the loop would go on without a sound.
            if (n <= 0 && sawAudio && System.currentTimeMillis() - lastReadAt >= MicInputPolicy.DEAD_INPUT_MILLIS) { reportDeadInput(); return }
            if (n > 0) {
                lastReadAt = System.currentTimeMillis()
                val level = rmsLevel(buffer, n)
                if (level >= MicInputPolicy.MIN_ACTIVE_LEVEL) sawAudio = true
                if (keepsAudio) synchronized(out) { out.write(buffer, n) }
                onLevel(level)
                onChunk(buffer.copyOf(n))
                if (synchronized(out) { out.size } >= limit) {
                    capture.markStopped()
                    onLimit()
                    return
                }
            }
            val elapsed = System.currentTimeMillis() - attemptStartedAt
            when (MicInputPolicy.step(index, elapsed, sawAudio, n > 0, sources = sources.size)) {
                MicInputPolicy.Step.KEEP -> Unit
                MicInputPolicy.Step.NEXT_SOURCE -> {
                    Log.w(VOICE_LOG_TAG, "PcmRecorder dead input, switching source index=$index elapsedMs=$elapsed")
                    // Release the dead input first: most devices allow only one
                    // active capture at a time, so opening the next source while
                    // this one still records would fail.
                    capture.releaseCurrent()
                    val next = openNext(index + 1)
                    if (next == null) {
                        if (capture.isRunning) reportDeadInput()
                        return
                    }
                    if (!capture.publish(next.first)) return
                    index = next.second
                    attemptStartedAt = System.currentTimeMillis()
                    sawAudio = false
                }
                MicInputPolicy.Step.FAIL -> {
                    reportDeadInput()
                    return
                }
            }
        }
    }

    /** The first source from [from] that opens, with its index, or null when none does. */
    private fun openNext(from: Int): Pair<AudioRecord, Int>? {
        for (index in from until sources.size) {
            val opened = open(index)
            if (opened != null) {
                Log.i(VOICE_LOG_TAG, "PcmRecorder opened index=$index source=${sources[index]} preferCommunication=$preferCommunication")
                return opened to index
            }
            Log.w(VOICE_LOG_TAG, "PcmRecorder open failed index=$index source=${sources[index]} preferCommunication=$preferCommunication")
        }
        return null
    }

    private fun reportDeadInput() {
        capture.markStopped()
        if (deadInputReported) return
        deadInputReported = true
        Log.w(VOICE_LOG_TAG, "PcmRecorder reportDeadInput")
        onDeadInput()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        /** Half an hour, 58 MB of audio. iOS stops after 15 minutes (`VoiceMessageRecorder.maximumDuration`). */
        const val MAXIMUM_SECONDS = 30 * 60
        private const val RMS_GAIN = 1.4f

        /** Normalized 0..1 RMS level for a PCM16 little-endian audio slice (rejects single-sample clicks). */
        internal fun rmsLevel(buffer: ByteArray, n: Int): Float {
            val samples = n / 2
            if (samples <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until n - 1 step 2) {
                val s = ((buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)).toShort().toDouble()
                sumSq += s * s
            }
            return ((kotlin.math.sqrt(sumSq / samples) / 32768.0).toFloat() * RMS_GAIN).coerceIn(0f, 1f)
        }
    }
}

/**
 * A recording in parts of at most [PART_BYTES]. Hermes refuses an upload over 25 MB
 * (`_MAX_TRANSCRIPTION_UPLOAD_BYTES`), which is less than 14 minutes of this audio.
 */
internal class PcmParts {
    private val finished = mutableListOf<ByteArray>()
    private val open = ByteArrayOutputStream()

    var size = 0
        private set

    fun write(slice: ByteArray, count: Int) {
        if (open.size() + count > PART_BYTES) finishPart()
        open.write(slice, 0, count)
        size += count
    }

    fun toList(): List<ByteArray> = finished + open.toByteArray()

    /**
     * Cuts at the quietest moment of the last half minute, so that no word is split. The next part begins with at
     * least a second of audio: speech services refuse a clip of nearly nothing.
     */
    private fun finishPart() {
        val audio = open.toByteArray()
        val cut = (audio.size - 30 * SECOND_BYTES..audio.size - SECOND_BYTES step PAUSE_BYTES).minBy {
            PcmRecorder.rmsLevel(audio.copyOfRange(it, it + PAUSE_BYTES), PAUSE_BYTES)
        } + PAUSE_BYTES / 2
        finished += audio.copyOf(cut)
        open.reset()
        open.write(audio, cut, audio.size - cut)
    }

    companion object {
        private const val SECOND_BYTES = PcmRecorder.SAMPLE_RATE * 2
        private const val PAUSE_BYTES = SECOND_BYTES * 3 / 10

        /** Ten minutes. */
        const val PART_BYTES = 10 * 60 * SECOND_BYTES
    }
}

/** What was said in a recording's [parts], uploaded one after the other. */
internal suspend fun VoiceBackend.transcribe(parts: List<ByteArray>): String =
    parts.map { transcribe(HermesSpeech.wavDataUrl(it, PcmRecorder.SAMPLE_RATE)) }.filter { it.isNotEmpty() }.joinToString(" ")

/**
 * Synchronizes [PcmRecorder]'s active capture handle with [PcmRecorder.stop] so
 * a source switch racing shutdown cannot publish an unowned recorder or release
 * one twice. Generic over [T] so the shutdown race unit-tests on the JVM.
 */
internal class ActiveCapture<T : Any>(private val release: (T) -> Unit) {
    private val lock = Any()
    private var running = false
    private var current: T? = null

    val isRunning: Boolean get() = synchronized(lock) { running }

    fun begin(initial: T) = synchronized(lock) {
        running = true
        current = initial
    }

    fun current(): T? = synchronized(lock) { if (running) current else null }

    fun releaseCurrent() {
        val old = synchronized(lock) { current.also { current = null } }
        if (old != null) release(old)
    }

    /** Publishes [next] while running; otherwise releases [next] and returns false. */
    fun publish(next: T): Boolean {
        val accepted = synchronized(lock) {
            if (running) {
                current = next
                true
            } else {
                false
            }
        }
        if (!accepted) release(next)
        return accepted
    }

    fun markStopped() = synchronized(lock) { running = false }
}

/**
 * Which microphone source to open, and when an opened one is dead. Pure so the
 * fallback can be unit-tested without an `AudioRecord` (issue #220).
 *
 * A source is dead when its read fails (a negative or zero read means the
 * record stopped delivering) or when it has delivered only zeros for
 * [DEAD_INPUT_MILLIS]. One switch per source, never a loop: the last source
 * failing is a failure, not another retry.
 */
internal object MicInputPolicy {
    val SOURCES: List<Int> = listOf(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.MIC,
    )

    val CALL_SOURCES: List<Int> = listOf(
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.MIC,
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
    )

    /** Minimum RMS level considered live mic signal rather than digital zeros or 1-LSB noise. */
    const val MIN_ACTIVE_LEVEL = 0.00005f

    fun sources(preferCommunication: Boolean): List<Int> =
        if (preferCommunication) CALL_SOURCES else SOURCES

    /** How long an opened source may deliver only zeros before it counts as dead. */
    const val DEAD_INPUT_MILLIS = 1_800L

    enum class Step { KEEP, NEXT_SOURCE, FAIL }

    fun step(
        index: Int,
        elapsedMillis: Long,
        sawAudio: Boolean,
        lastReadPositive: Boolean,
        sources: Int = SOURCES.size,
    ): Step {
        if (sawAudio) return Step.KEEP
        val dead = !lastReadPositive || elapsedMillis >= DEAD_INPUT_MILLIS
        if (!dead) return Step.KEEP
        return if (index + 1 < sources) Step.NEXT_SOURCE else Step.FAIL
    }
}
