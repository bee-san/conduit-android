package app.conduit.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Debug
import android.util.Log
import app.conduit.android.voice.wake.LiteRtWakeModel
import app.conduit.android.voice.wake.WakePhraseSpotter
import app.conduit.android.voice.wake.WakePhraseTokens
import java.io.File
import kotlin.concurrent.thread

/** Test only: runs the real spotter over the wav files in files/wavs, one spotter as on a phone that listens for hours. */
class WakeEval : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("record")?.let { name -> thread { record(File(context.filesDir, name)) }; return }
        thread {
            val phrases = intent.getStringExtra("phrases")!!.split("_")
            val spotter = WakePhraseSpotter(LiteRtWakeModel(context), WakePhraseTokens.load(context), phrases.map { it.replace("+", " ") })
            var seconds = 0.0
            val start = Debug.threadCpuTimeNanos()
            File(context.filesDir, "wavs").listFiles()!!.sortedBy { it.name }.forEach { f ->
                val pcm = f.readBytes().let { it.copyOfRange(44, it.size) }
                seconds += pcm.size / 32000.0
                val hits = (pcm.indices step 3200).count { spotter.hears(pcm.copyOfRange(it, minOf(it + 3200, pcm.size))) }
                Log.i("WakeEval", "${f.name} $hits")
            }
            Log.i("WakeEval", "DONE seconds=$seconds cpu=${(Debug.threadCpuTimeNanos() - start) / 1e9}")
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun record(to: File) {
        val r = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, 32000)
        r.startRecording(); val b = ByteArray(3200)
        to.outputStream().use { o -> repeat(100) { val n = r.read(b, 0, b.size); if (n > 0) o.write(b, 0, n) } }
        r.stop(); r.release()
    }
}
