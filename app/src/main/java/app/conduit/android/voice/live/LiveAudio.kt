package app.conduit.android.voice.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The microphone of a live voice call: 16 kHz mono PCM16 from the
 * `VOICE_COMMUNICATION` source, which turns on the phone's echo cancelling so
 * the model's own voice doesn't interrupt it (iOS: `EchoCancellingVoiceConversationAudio`
 * and `LiveVoiceEchoCancellingAudio`, voice processing I/O). The platform
 * effects are attached where the device has them.
 * **Not built or run:** written without an Android SDK.
 */
class LiveMicrophone(
    private val onChunk: (ByteArray) -> Unit,
    private val onLevel: (Float) -> Unit,
) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private val effects = mutableListOf<android.media.audiofx.AudioEffect>()
    @Volatile private var running = false

    /** While true the chunks are not sent (the call's Pause mic); the level reads 0. */
    @Volatile var muted = false

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return false
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, CHUNK_BYTES * 4),
            )
        } catch (_: Exception) {
            return false
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        val session = r.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session)?.let { it.enabled = true; effects += it }
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session)?.let { it.enabled = true; effects += it }
        if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session)?.let { it.enabled = true; effects += it }
        try {
            r.startRecording()
        } catch (_: Exception) {
            r.release(); releaseEffects()
            return false
        }
        record = r
        running = true
        thread = Thread({
            val buffer = ByteArray(CHUNK_BYTES)
            while (running) {
                val n = r.read(buffer, 0, buffer.size)
                if (n <= 0) break
                if (muted) { onLevel(0f); continue }
                onLevel(pcm16Peak(buffer, n))
                onChunk(buffer.copyOf(n))
            }
        }, "conduit-live-mic").also { it.start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record?.let { runCatching { it.stop() }; it.release() }
        record = null
        releaseEffects()
    }

    private fun releaseEffects() {
        effects.forEach { runCatching { it.release() } }
        effects.clear()
    }

    companion object {
        const val RATE = GeminiLiveProtocol.INPUT_SAMPLE_RATE
        /** 100 ms of audio per frame. */
        const val CHUNK_BYTES = RATE / 10 * 2
    }
}

/**
 * Plays the model's speech: PCM16 at the rate the server names (24 kHz),
 * streamed to an [AudioTrack]. [flush] drops what is queued (the user
 * interrupted); [onDrained] fires once every queued chunk has been written.
 * Writes run on one thread so the socket's reader never blocks on audio.
 */
class LiveSpeaker(private val onDrained: () -> Unit) {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "conduit-live-speaker") }
    private val pending = AtomicInteger(0)
    private var track: AudioTrack? = null
    private var rate = 0
    @Volatile private var generation = 0
    @Volatile var muted = false
        set(value) { field = value; if (value) flush() }

    /** True while queued speech is still to play. */
    val isPlaying: Boolean get() = pending.get() > 0

    private val meter = LevelMeter()

    /** How loud the model's voice is right now (0..1). */
    val outputLevel: Float get() = meter.level

    fun play(pcm: ByteArray, sampleRate: Int) {
        if (muted || pcm.isEmpty()) return
        meter.feed(pcm)
        val gen = generation
        pending.incrementAndGet()
        executor.execute {
            try {
                if (gen != generation) return@execute
                val t = trackFor(sampleRate) ?: return@execute
                var offset = 0
                while (offset < pcm.size && gen == generation) {
                    val written = t.write(pcm, offset, pcm.size - offset)
                    if (written <= 0) break
                    offset += written
                }
            } finally {
                if (pending.decrementAndGet() == 0) onDrained()
            }
        }
    }

    /** Drops what is queued and playing. */
    fun flush() {
        generation++
        meter.reset()
        track?.let { runCatching { it.pause(); it.flush(); it.play() } }
    }

    fun release() {
        generation++
        executor.execute {
            track?.let { runCatching { it.stop() }; it.release() }
            track = null
        }
        executor.shutdown()
    }

    private fun trackFor(sampleRate: Int): AudioTrack? {
        track?.let { if (rate == sampleRate) return it; runCatching { it.stop() }; it.release(); track = null }
        val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return null
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minimum, sampleRate / 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Exception) {
            return null
        }
        t.play()
        track = t
        rate = sampleRate
        return t
    }
}

/**
 * How loud a stream of PCM16 chunks is right now (0..1): the latest chunk's peak, decaying linearly to 0 over
 * [DECAY_MILLIS] after it, so gaps between chunks and pauses fall instead of freezing on a stale peak. Fed from an
 * audio thread and read from the UI thread (plain volatiles, not Compose state: the call screen samples it).
 */
internal class LevelMeter {
    @Volatile private var peak = 0f
    @Volatile private var peakAtMillis = 0L

    val level: Float
        get() {
            val peak = peak
            if (peak <= 0f) return 0f
            val elapsed = (SystemClock.elapsedRealtime() - peakAtMillis).coerceAtLeast(0L)
            val remaining = 1f - elapsed.toFloat() / DECAY_MILLIS
            return if (remaining <= 0f) 0f else peak * remaining
        }

    fun feed(pcm: ByteArray) {
        peak = pcm16Peak(pcm, pcm.size)
        peakAtMillis = SystemClock.elapsedRealtime()
    }

    fun reset() { peak = 0f }

    private companion object {
        /** How long a chunk's peak takes to decay away when nothing follows it. */
        const val DECAY_MILLIS = 400f
    }
}

/** The loudest of the first [n] bytes' PCM16 samples (0..1). */
private fun pcm16Peak(buffer: ByteArray, n: Int): Float {
    var peak = 0
    var i = 0
    while (i + 1 < n) {
        val sample = (buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)
        val v = kotlin.math.abs(sample.toShort().toInt())
        if (v > peak) peak = v
        i += 2
    }
    return (peak / 32768f).coerceIn(0f, 1f)
}
