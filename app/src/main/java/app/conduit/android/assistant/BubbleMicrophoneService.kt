package app.conduit.android.assistant

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import androidx.core.app.ServiceCompat
import app.conduit.android.R
import app.conduit.android.data.tr
import app.conduit.android.voice.VOICE_LOG_TAG

/**
 * Runs only while the bubble listens. Out of sight, Android gives an app and the recognizers it asks a
 * microphone only through a foreground service of this type, which it lets the bubble's visible window start.
 */
class BubbleMicrophoneService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val hears = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type); canRecord(this) }
            .onFailure { Log.w(VOICE_LOG_TAG, "no microphone for the bubble: ${it.javaClass.simpleName}") }.getOrDefault(false)
        if (!hears) stopSelf()
        onAnswer?.also { onAnswer = null }?.invoke(hears)
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Listening"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val opens = Intent(this, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST)
            .putExtra(AssistantActivity.EXTRA_RETURN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_conduit)
            .setContentTitle(tr("Digital assistant"))
            .setContentText(tr("Listening"))
            .setContentIntent(PendingIntent.getActivity(this, 0, opens, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "assistant_listening"
        private const val NOTIFICATION_ID = 42113
        private var onAnswer: ((Boolean) -> Unit)? = null

        /** Runs [onAnswer] with whether the microphone can really be heard, which before Android 14 isn't an error if not. */
        fun start(context: Context, onAnswer: (Boolean) -> Unit) {
            this.onAnswer = onAnswer
            // Not startForegroundService: stopped before it has run, that crashes the app.
            val started = runCatching { context.startService(Intent(context, BubbleMicrophoneService::class.java)) }
                .onFailure { Log.w(VOICE_LOG_TAG, "couldn't start the bubble's microphone: ${it.javaClass.simpleName}") }.getOrNull()
            if (started == null) { this.onAnswer = null; onAnswer(false) }
        }

        fun stop(context: Context) { onAnswer = null; context.stopService(Intent(context, BubbleMicrophoneService::class.java)) }

        /** The permission alone is granted out of sight too; this is also false when Android would send silence. */
        internal fun canRecord(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.getSystemService(AppOpsManager::class.java)
                .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }
}
