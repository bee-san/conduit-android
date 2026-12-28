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

    companion object {
        private var said = ByteArray(0)

        /** An emulator without a sound card records silence: puts files/say.pcm into what the service records. */
        fun mix(dir: File, real: ByteArray): ByteArray {
            val file = File(dir, "say.pcm")
            if (file.exists()) { said = file.readBytes(); file.delete(); Log.i("WakeEval", "say ${said.size}") }
            if (said.isEmpty()) return real
            val n = minOf(real.size, said.size)
            return (said.copyOf(n) + real.copyOfRange(n, real.size)).also { said = said.copyOfRange(n, said.size) }
        }
    }
}
