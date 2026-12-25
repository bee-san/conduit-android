package app.conduit.android.voice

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
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.conduit.android.ConduitApp
import app.conduit.android.MainActivity
import app.conduit.android.R
import app.conduit.android.data.tr
import app.conduit.android.ui.voiceStatusCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps a call's microphone open with the phone locked or another app on
 * screen, as iOS' audio background mode does: Android silences a microphone
 * without a foreground service of its type. Its notification shows the call
 * on the lock screen too, with Mute and End; it never names the chat.
 *
 * It is started while the call's sheet is on screen, the only time Android
 * lets a service take the microphone.
 */
class LiveCallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val calls get() = (application as ConduitApp).liveCalls
    private var following = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END -> calls.end()
            ACTION_MUTE -> calls.toggleMute()
        }
        val call = calls.current
        if (call == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (following) return START_NOT_STICKY
        ensureChannel(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val shown = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(call), type) }
            .onFailure { Log.w(VOICE_LOG_TAG, "no foreground service for the call: ${it.javaClass.simpleName}") }
        if (shown.isFailure) {
            calls.onServiceRefused()
            stopSelf()
            return START_NOT_STICKY
        }
        following = true
        scope.launch {
            val manager = getSystemService(NotificationManager::class.java)
            snapshotFlow { calls.current?.let { it to status(it) } }.collectLatest { now ->
                if (now == null) stopSelf() else manager.notify(NOTIFICATION_ID, notification(now.first))
            }
        }
        return START_NOT_STICKY
    }

    /** Swiped away in Recents: the call ends with the app, as on iOS. */
    override fun onTaskRemoved(rootIntent: Intent?) = calls.end()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun status(call: LiveCall): Pair<String, Boolean> =
        voiceStatusCopy(call.controller, call.mode, "Hermes").first to call.controller.isMicrophonePaused

    private fun notification(call: LiveCall): Notification {
        val (status, muted) = status(call)
        val open = Intent(this, MainActivity::class.java).setAction(ACTION_RETURN)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_conduit)
            .setContentTitle(tr("Voice call") + " · " + tr(call.mode.title))
            .setContentText(status)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PENDING_FLAGS))
            .addAction(0, if (muted) tr("Unmute") else tr("Mute"), action(ACTION_MUTE))
            .addAction(0, tr("End call"), action(ACTION_END))
            .setWhen(call.startedAt)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun action(name: String): PendingIntent =
        PendingIntent.getService(this, 0, Intent(this, LiveCallService::class.java).setAction(name), PENDING_FLAGS)

    companion object {
        /** The notification's tap: MainActivity brings the call's sheet back. */
        const val ACTION_RETURN = "app.conduit.android.action.RETURN_TO_CALL"
        const val CHANNEL = "live_call"
        const val NOTIFICATION_ID = 42109
        private const val ACTION_END = "app.conduit.android.action.END_CALL"
        private const val ACTION_MUTE = "app.conduit.android.action.MUTE_CALL"
        private const val PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        /** Conduit is on screen, so a plain start is allowed and carries no deadline to go foreground. */
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, LiveCallService::class.java)) }
                .onFailure {
                    Log.w(VOICE_LOG_TAG, "couldn't start the call's service: ${it.javaClass.simpleName}")
                    (context.applicationContext as ConduitApp).liveCalls.onServiceRefused()
                }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LiveCallService::class.java))
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, tr("Voice calls"), NotificationManager.IMPORTANCE_LOW).apply {
                    description = tr("Shows a running voice call, with Mute and End.")
                    setShowBadge(false)
                },
            )
        }
    }
}
