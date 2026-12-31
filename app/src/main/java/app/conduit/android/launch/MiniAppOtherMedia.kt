package app.conduit.android.launch

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState

/** One media session another app has open, as a mini app may see and control it. */
data class MiniAppMedia(
    val app: String,
    val packageName: String,
    val title: String,
    val artist: String,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
)

/**
 * What other apps are playing, and the controls on it. Android gives this only
 * to an app with notification access turned on ([MiniAppAccess.listenerEnabled]),
 * the same switch [MiniAppNotificationListener] needs. Nothing is kept here:
 * each call reads the sessions open now.
 */
object MiniAppOtherMedia {
    /** The sessions other apps have open now, or null when Android refuses them. Replaceable in tests. */
    @Volatile
    var active: (Context) -> List<MiniAppMedia>? = ::readNow

    /** Presses `op` on the session of `packageName` (or the first one when null). Replaceable in tests. */
    @Volatile
    var control: (Context, String?, String, Long?) -> Boolean = ::press

    private fun controllers(context: Context): List<MediaController>? {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val listener = ComponentName(context, MiniAppNotificationListener::class.java)
        return runCatching { manager.getActiveSessions(listener) }.getOrNull()
    }

    private fun readNow(context: Context): List<MiniAppMedia>? =
        controllers(context)?.let { all -> others(all, { it.packageName }, context.packageName).map { describe(context, it) } }

    /**
     * [all] without Conduit's own sessions (a mini app's player, Read Aloud), so
     * only other apps' sound is listed and controlled.
     */
    internal fun <T> others(all: List<T>, packageOf: (T) -> String, own: String): List<T> = all.filter { packageOf(it) != own }

    private fun describe(context: Context, controller: MediaController): MiniAppMedia {
        val metadata = controller.metadata
        val playback = controller.playbackState
        val packageName = controller.packageName
        val app = runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
        val position = playback?.position ?: 0L
        return MiniAppMedia(
            app = app,
            packageName = packageName,
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            playing = playback?.state == PlaybackState.STATE_PLAYING,
            positionMs = if (position < 0) 0L else position,
            durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L,
        )
    }

    private fun press(context: Context, packageName: String?, op: String, positionMs: Long?): Boolean {
        val target = controllers(context)?.let { others(it, { c -> c.packageName }, context.packageName) }
            ?.firstOrNull { packageName == null || it.packageName == packageName } ?: return false
        // A control the session doesn't offer would do nothing, so it is refused instead of reported done.
        if (!offers(target.playbackState?.actions, op)) return false
        val controls = target.transportControls
        return runCatching {
            when (op) {
                "play" -> controls.play()
                "pause" -> controls.pause()
                "next" -> controls.skipToNext()
                "previous" -> controls.skipToPrevious()
                "seek" -> if (positionMs != null) controls.seekTo(positionMs) else return false
                else -> return false
            }
        }.isSuccess
    }

    /**
     * Whether a session that advertises [actions] can take [op]; a session that
     * advertises nothing (no playback state) can take none. Play and pause are
     * also offered by ACTION_PLAY_PAUSE alone.
     */
    internal fun offers(actions: Long?, op: String): Boolean {
        if (actions == null) return false
        return when (op) {
            "play" -> actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L
            "pause" -> actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE) != 0L
            "next" -> actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L
            "previous" -> actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L
            "seek" -> actions and PlaybackState.ACTION_SEEK_TO != 0L
            else -> false
        }
    }
}
