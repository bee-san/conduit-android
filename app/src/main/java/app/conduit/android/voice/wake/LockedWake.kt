package app.conduit.android.voice.wake

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.conduit.android.voice.AndroidOtherAudioMonitor
import app.conduit.android.voice.OtherAudioMonitor
import app.conduit.android.voice.VoicePrefs

/**
 * Listens for the wake phrase while the screen is off or the phone is locked, where [app.conduit.android.voice.WakeController]
 * can't. It works only while Conduit is the phone's assistant: Android then keeps Conduit running, also after a restart,
 * and lets it use the microphone and open the assistant from the background, which it refuses to other apps.
 *
 * [LockedWakeService] does the listening. It runs only while [mayListen], so calls, recordings and media stop it.
 */
class LockedWake internal constructor(
    private val app: Application,
    private val prefs: VoicePrefs,
    private val profile: () -> String,
    private val isSignedIn: () -> Boolean,
    /** Conduit itself is using the microphone or reading aloud. */
    private val isBusy: () -> Boolean,
    private val media: OtherAudioMonitor = AndroidOtherAudioMonitor(app),
    private val listen: (Boolean) -> Unit = { if (it) LockedWakeService.start(app) else LockedWakeService.stop(app) },
) {
    private val handler = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)
    private var openAssistant: (() -> Unit)? = null
    private var isWatching = false
    private var isCharging = false
    private var isResting = false
    private val rested = Runnable { isResting = false; refresh() }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> isCharging = true
                Intent.ACTION_POWER_DISCONNECTED -> isCharging = false
            }
            refresh()
        }
    }
    private val recordings = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) = refresh()
    }
    private var calls: Any? = null

    /** Android made Conduit the assistant and started it; [open] shows the assistant for a phrase that was heard. */
    fun attach(open: () -> Unit) { openAssistant = open; refresh() }
    fun detach() { openAssistant = null; refresh() }

    /** The phrases this can listen for: the model knows English letters only. */
    internal fun phrases(): List<String> = prefs.wakePhrases(profile()).filter(WakePhraseTokens::canHear)

    /** Starts or stops listening to match what should be happening now. */
    fun refresh() {
        // At once where possible, so that it is over before Conduit speaks.
        if (Looper.myLooper() != handler.looper) { handler.post(::refresh); return }
        val wanted = prefs.wakeWhileLocked && openAssistant != null
        if (wanted != isWatching) if (wanted) watch() else unwatch()
        listen(wanted && mayListen())
    }

    internal fun mayListen(): Boolean =
        !isResting && isAway() && !isBusy() && isSignedIn() && phrases().isNotEmpty() &&
            (!prefs.wakeOnlyCharging || isCharging) &&
            canUseMicrophone(app) && canNotify(app) &&
            audio.mode == AudioManager.MODE_NORMAL && !media.isPlaying() && !othersRecord()

    private fun isAway() = !app.getSystemService(PowerManager::class.java).isInteractive ||
        app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun othersRecord() = audio.activeRecordingConfigurations.any { it.clientAudioSessionId != LockedWakeService.audioSession }

    /** The phrase was said. The assistant asks to unlock the phone first, and gets the microphone to itself for a while. */
    internal fun heard() {
        if (!mayListen()) return
        rest(AFTER_PHRASE_MS)
        openAssistant?.invoke()
    }

    /** No sound at all, as when the microphone is switched off in Android. Trying again at once would go on all night. */
    internal fun cannotHear() = rest(AFTER_SILENCE_MS)

    private fun rest(millis: Long) {
        isResting = true
        handler.removeCallbacks(rested)
        handler.postDelayed(rested, millis)
        listen(false)
    }

    /** Stop in the notification: off until it is turned on in Settings again. */
    internal fun turnOff() { prefs.wakeWhileLocked = false; refresh() }

    private fun watch() {
        isWatching = true
        isCharging = (app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val filter = IntentFilter().apply {
            listOf(
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT,
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED,
            ).forEach(::addAction)
        }
        ContextCompat.registerReceiver(app, changes, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        audio.registerAudioRecordingCallback(recordings, handler)
        media.start(handler) { refresh() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            calls = AudioManager.OnModeChangedListener { refresh() }.also { audio.addOnModeChangedListener(app.mainExecutor, it) }
        }
    }

    private fun unwatch() {
        isWatching = false
        app.unregisterReceiver(changes)
        audio.unregisterAudioRecordingCallback(recordings)
        media.stop()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (calls as? AudioManager.OnModeChangedListener)?.let(audio::removeOnModeChangedListener)
        }
    }

    companion object {
        private const val AFTER_PHRASE_MS = 15_000L
        private const val AFTER_SILENCE_MS = 5 * 60_000L

        internal fun canUseMicrophone(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Without its notification nobody would see that the phone listens, so it doesn't. */
        internal fun canNotify(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(LockedWakeService.CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}
