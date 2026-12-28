package app.conduit.android.voice.wake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ServiceCompat
import app.conduit.android.ConduitApp
import app.conduit.android.R
import app.conduit.android.assistant.BubbleMicrophoneService
import app.conduit.android.data.tr
import app.conduit.android.voice.PcmRecorder
import app.conduit.android.voice.VOICE_LOG_TAG
import java.util.concurrent.Executors

/** Holds the microphone while [LockedWake] wants the phrase to be heard. What it hears stays in memory for a moment only. */
class LockedWakeService : Service() {
    private val lockedWake get() = (application as? ConduitApp)?.lockedWake
    private val main = Handler(Looper.getMainLooper())
    /** Loading the model and listening, away from the main and the microphone's threads. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "conduit-locked-wake") }
    private var spotter: WakePhraseSpotter? = null
    private var recorder: PcmRecorder? = null
    private var isOver = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { lockedWake?.turnOff(); stopSelf(); return START_NOT_STICKY }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val hears = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type); BubbleMicrophoneService.canRecord(this) }
            .onFailure { Log.w(VOICE_LOG_TAG, "no microphone while locked: ${it.javaClass.simpleName}") }.getOrDefault(false)
        if (!hears) stopSelf() else if (recorder == null) listen()
        return START_NOT_STICKY
    }

    private fun listen() {
        val phrases = lockedWake?.phrases().orEmpty()
        worker.execute {
            spotter = runCatching { WakePhraseSpotter(LiteRtWakeModel(this), WakePhraseTokens.load(this), phrases) }
                .onFailure { Log.w(VOICE_LOG_TAG, "wake phrase model: ${it.javaClass.simpleName}") }.getOrNull()
            if (spotter == null) main.post(::stopSelf)
        }
        recorder = PcmRecorder(
            // The last sound can still arrive after the end, when the worker takes nothing more.
            onChunk = { real -> val chunk = app.conduit.android.WakeEval.mix(filesDir, real); runCatching { worker.execute { if (spotter?.hears(chunk) == true) main.post(::heard) } } },
            onDeadInput = { main.post { if (!isOver) lockedWake?.microphoneIsDead() } },
            onOpening = { audioSession = it },
            keepsAudio = false,
        ).also { if (!it.start()) lockedWake?.microphoneIsDead() }
    }

    private fun heard() {
        if (isOver) return
        Log.i(VOICE_LOG_TAG, "wake phrase heard while locked")
        lockedWake?.heard()
    }

    override fun onDestroy() {
        isOver = true
        recorder?.cancel()
        audioSession = 0
        worker.execute { spotter?.close(); spotter = null }
        worker.shutdown()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            // Android leaves quieter channels off the lock screen, the one place where this has to be seen.
            NotificationChannel(CHANNEL, tr("Wake phrase"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, LockedWakeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_conduit)
            .setContentTitle(tr("Listening for your wake phrase"))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat_conduit), tr("Stop"), stop).build())
            .setOngoing(true)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    companion object {
        internal const val CHANNEL = "wake_phrase_locked"
        private const val NOTIFICATION_ID = 42114
        internal const val ACTION_STOP = "app.conduit.android.action.STOP_LOCKED_WAKE"

        /** The recording that is ours, among those Android reports. */
        @Volatile internal var audioSession = 0
            private set

        // Not startForegroundService: stopped before it has run, that crashes the app.
        internal fun start(context: Context) {
            runCatching { context.startService(Intent(context, LockedWakeService::class.java)) }
                .onFailure { Log.w(VOICE_LOG_TAG, "couldn't listen while locked: ${it.javaClass.simpleName}") }
        }

        internal fun stop(context: Context) { context.stopService(Intent(context, LockedWakeService::class.java)) }
    }
}
