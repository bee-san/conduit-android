package app.conduit.android.launch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.conduit.android.R
import app.conduit.android.data.tr

/**
 * The playback controls of one mini app's page, on the lock screen, in the
 * notification shade and on headphones. The sound stays the page's own
 * `<audio>` or WebAudio: its page says what it is playing ([State]) and hears
 * which control the user pressed, then pauses, starts or seeks its own sound.
 * One app has the controls at a time.
 *
 * The service lives only while there is something to control: ending the player
 * clears [state] and the service stops itself, so it is never asked to stop
 * before Android has made it foreground (which crashes an app).
 */
object MiniAppPlayback {
    /** What the page last said it is playing. Positions and length are milliseconds; 0 means unknown. */
    data class State(
        val id: String,
        val instance: String,
        val title: String,
        val artist: String,
        val playing: Boolean,
        val positionMs: Long,
        val durationMs: Long,
    )

    const val PLAY = "play"
    const val PAUSE = "pause"
    const val STOP = "stop"
    const val SEEK = "seek"

    /** The app whose page has the controls now, or null. Main thread only. */
    @Volatile
    internal var state: State? = null

    /** Tells the page which control the user pressed; [positionMs] comes only with [SEEK]. Main thread only. */
    @Volatile
    internal var control: ((action: String, positionMs: Long?) -> Unit)? = null

    /** Called when the user presses Stop on the lock screen or in the notification, so the page's call is finished. Main thread only. */
    @Volatile
    private var finished: (() -> Unit)? = null

    /** When [state]'s position was sampled ([SystemClock.elapsedRealtime], ms), for Android's clock between reports. Main thread only. */
    @Volatile
    internal var positionAtMs: Long = 0
        private set

    /** The running service, while it is up. Main thread only. */
    internal var shown: MiniAppPlaybackService? = null

    /** Starts the media service. Replaceable in tests. */
    @Volatile
    internal var service: (Context) -> Unit = { context ->
        ContextCompat.startForegroundService(context, Intent(context, MiniAppPlaybackService::class.java))
    }

    /**
     * Starts the controls for [next], or changes what they show. Null when
     * done, else why not in the page's words. [onControl] and [onFinished]
     * are only needed to start them: a later call keeps hearing the page that
     * started them. [onFinished] runs when the user presses Stop, so the
     * page's call is over and a later one starts afresh.
     */
    fun update(
        context: Context,
        next: State,
        onControl: ((String, Long?) -> Unit)? = null,
        onFinished: (() -> Unit)? = null,
        /** When [next]'s position was sampled; null keeps the previous sample's time when only the title or artist changed. */
        atMs: Long? = null,
    ): String? {
        val current = state
        if (current != null && (current.id != next.id || current.instance != next.instance)) {
            return tr("Another mini app is showing playback controls now.")
        }
        val starting = current == null
        state = next
        if (onControl != null) control = onControl
        if (onFinished != null) finished = onFinished
        if (starting || atMs != null) {
            positionAtMs = atMs ?: SystemClock.elapsedRealtime()
        } else if (next.positionMs != current.positionMs || next.playing != current.playing) {
            positionAtMs = SystemClock.elapsedRealtime()
        }
        if (starting) {
            if (runCatching { service(context) }.isFailure) {
                failed()
                return tr("Couldn't start the playback controls. Try again.")
            }
        } else {
            shown?.show()
        }
        return null
    }

    /**
     * Ends this call's controls: [control] is what its page sends, so an old
     * call's stop function can't end a later one for the same app. Without it,
     * any control of the app's is ended.
     */
    fun stop(context: Context, id: String, instance: String, control: ((String, Long?) -> Unit)? = null) =
        drop(id, instance, control)

    /** The app is gone or its permission taken back: its controls end. */
    fun stopForApp(context: Context, id: String, instance: String) = drop(id, instance, null)

    private fun drop(id: String, instance: String, mine: ((String, Long?) -> Unit)?) {
        val current = state ?: return
        if (current.id != id || current.instance != instance) return
        if (mine != null && control !== mine) return
        leave()
    }

    /** Nothing to control any more: the service stops itself when it sees this. */
    private fun leave() {
        state = null
        control = null
        finished = null
        positionAtMs = 0
        shown?.show()
    }

    /** Starting the service or its promotion failed: the app may ask again and nothing stays claimed. */
    internal fun failed() = leave()

    /** The user pressed a control. Play and pause show at once, before the page has answered. */
    internal fun act(action: String, positionMs: Long? = null) {
        val page = control
        val endedByUser = finished
        val current = state
        val ended = action == STOP
        val now = SystemClock.elapsedRealtime()
        when (action) {
            STOP -> leave()
            PLAY -> {
                state = current?.copy(playing = true)
                positionAtMs = now
                shown?.show()
            }
            PAUSE -> {
                if (current != null) {
                    // How far it got since the page last said where it was.
                    val reached = if (current.playing) current.positionMs + (now - positionAtMs).coerceAtLeast(0L) else current.positionMs
                    state = current.copy(playing = false, positionMs = if (current.durationMs > 0) reached.coerceAtMost(current.durationMs) else reached)
                    positionAtMs = now
                }
                shown?.show()
            }
            SEEK -> {
                if (current != null && positionMs != null) {
                    state = current.copy(positionMs = positionMs)
                    positionAtMs = now
                }
                shown?.show()
            }
        }
        page?.invoke(action, positionMs)
        // The page's call is over: its next player call starts the controls afresh and gets the controls it sends.
        if (ended) endedByUser?.invoke()
    }

    /** The service is gone. */
    internal fun gone(service: MiniAppPlaybackService) {
        if (shown === service) shown = null
    }

    /** Forget everything (tests start from a clean process). */
    internal fun clear() {
        state = null
        control = null
        finished = null
        positionAtMs = 0
        shown = null
    }
}

/** Android's media controls for a mini app's playback, kept up by [MiniAppPlayback]. */
class MiniAppPlaybackService : Service() {
    private lateinit var session: MediaSession

    /** Headphones unplugged: the page is told to pause, as for a reply. */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) MiniAppPlayback.act(MiniAppPlayback.PAUSE)
        }
    }

    internal val controls = object : MediaSession.Callback() {
        override fun onPlay() = MiniAppPlayback.act(MiniAppPlayback.PLAY)
        override fun onPause() = MiniAppPlayback.act(MiniAppPlayback.PAUSE)
        override fun onStop() = MiniAppPlayback.act(MiniAppPlayback.STOP)
        override fun onSeekTo(pos: Long) = MiniAppPlayback.act(MiniAppPlayback.SEEK, pos)
        override fun onCustomAction(action: String, extras: Bundle?) = act(action)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "ConduitMiniApp").apply {
            setCallback(controls)
            isActive = true
        }
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MiniAppPlayback.shown = this
        act(intent?.action)
        ensureChannel(this)
        // Always first, even for controls that have just ended: Android insists once it was asked to start.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val entered = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(MiniAppPlayback.state), type)
        }.isSuccess
        if (!entered) {
            // Android refused to promote the service: nothing is claimed, so a later call may try again.
            MiniAppPlayback.failed()
            leave()
            return START_NOT_STICKY
        }
        if (MiniAppPlayback.state == null) {
            leave()
            return START_NOT_STICKY
        }
        show()
        return START_NOT_STICKY
    }

    /** Shows what the page last reported: the lock screen's controls and the notification. */
    internal fun show() {
        val now = MiniAppPlayback.state
        if (now == null) {
            leave()
            return
        }
        session.setMetadata(metadata(now))
        session.setPlaybackState(playbackState(now))
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(now))
    }

    private fun act(action: String?) {
        when (action) {
            ACTION_PLAY -> MiniAppPlayback.act(MiniAppPlayback.PLAY)
            ACTION_PAUSE -> MiniAppPlayback.act(MiniAppPlayback.PAUSE)
            ACTION_STOP -> MiniAppPlayback.act(MiniAppPlayback.STOP)
        }
    }

    private fun leave() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        MiniAppPlayback.gone(this)
        runCatching { unregisterReceiver(noisy) }
        session.release()
        super.onDestroy()
    }

    internal fun metadata(now: MiniAppPlayback.State): MediaMetadata = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, now.title)
        .putString(MediaMetadata.METADATA_KEY_ARTIST, now.artist.ifEmpty { null })
        .apply { if (now.durationMs > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, now.durationMs) }
        .build()

    /** Android 13 and newer draw the buttons from this, not from the notification. */
    internal fun playbackState(now: MiniAppPlayback.State): PlaybackState {
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            if (now.durationMs > 0) PlaybackState.ACTION_SEEK_TO else 0L
        return PlaybackState.Builder()
            .setState(
                if (now.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                if (now.positionMs > 0) now.positionMs else PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                if (now.playing) 1f else 0f,
                // The moment the page's position was taken, so Android's own clock carries it on and a title change doesn't restart it.
                MiniAppPlayback.positionAtMs.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
            )
            .setActions(actions)
            .build()
    }

    private fun notification(now: MiniAppPlayback.State?): Notification {
        val playing = now?.playing != false
        val toggle = if (playing) action(ACTION_PAUSE, tr("Pause"), R.drawable.ic_media_pause) else action(ACTION_PLAY, tr("Resume"), R.drawable.ic_media_play)
        val actions = listOf(toggle, action(ACTION_STOP, tr("Stop"), R.drawable.ic_media_stop))
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_conduit)
            .setContentTitle(now?.title ?: tr("Playback"))
            .setContentText(now?.artist.orEmpty().ifEmpty { if (playing) tr("Playing") else tr("Paused") })
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(*actions.indices.toList().toIntArray()))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
        if (now != null) {
            val open = MiniAppActivity.intent(this, now.id, now.instance).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MiniAppActivity.EXTRA_KEEP_PLAYING, true)
            builder.setContentIntent(PendingIntent.getActivity(this, 0, open, PENDING_FLAGS))
        }
        actions.forEach(builder::addAction)
        return builder.build()
    }

    private fun action(name: String, title: String, icon: Int): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(this, icon), title,
        PendingIntent.getService(this, 0, Intent(this, MiniAppPlaybackService::class.java).setAction(name), PENDING_FLAGS),
    ).build()

    companion object {
        const val CHANNEL = "mini_app_playback"
        const val NOTIFICATION_ID = 42113
        private const val PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        internal const val ACTION_PLAY = "app.conduit.android.action.PLAY_MINI_APP"
        internal const val ACTION_PAUSE = "app.conduit.android.action.PAUSE_MINI_APP"
        internal const val ACTION_STOP = "app.conduit.android.action.STOP_MINI_APP"

        private fun ensureChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, tr("Mini app playback"), NotificationManager.IMPORTANCE_LOW).apply {
                    description = tr("Play, pause and stop for a mini app's sound.")
                    setShowBadge(false)
                },
            )
        }
    }
}
