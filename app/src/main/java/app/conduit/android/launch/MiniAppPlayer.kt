package app.conduit.android.launch

import android.app.Activity
import android.os.SystemClock
import app.conduit.android.data.MiniAppLimits
import app.conduit.android.data.MiniAppParse
import app.conduit.android.data.MiniAppRecord
import app.conduit.android.data.tr
import org.json.JSONObject

/**
 * One mini app's own playback, as its page reports it: what the lock screen and
 * headphones show ([MiniAppPlayback]) and which control the user pressed, sent
 * back to the page as an event `{ action: 'play' | 'pause' | 'stop' | 'seek',
 * position }` (seconds for a seek). The page's `<audio>` or WebAudio keeps
 * playing: this only tells Android what it is and passes controls back.
 */
internal class MiniAppPlayer(private val activity: Activity, private val loaded: MiniAppRecord) {
    /** Sends this call's controls to its page; kept so a later update hears the same call and an old one is told apart. */
    private var controls: ((String, Long?) -> Unit)? = null

    /** Ends this call when the user presses Stop on the lock screen; kept for a retry after Android refused to promote the service. */
    private var finished: (() -> Unit)? = null

    /**
     * Starts the controls and sends each control the user presses to [send].
     * Gives what ends them; the page calls it, or calls `player({ state:
     * 'stopped' })`, when its sound has ended. [finished] runs when the user
     * presses Stop on the lock screen or in the notification.
     */
    fun start(options: JSONObject, send: (JSONObject) -> Unit, ended: () -> Unit = {}): () -> Unit {
        val mine = sendTo(send)
        controls = mine
        finished = ended
        val why = MiniAppPlayback.update(activity, read(options), mine, ended)
        if (why != null) throw MiniAppRefusal(why)
        return { MiniAppPlayback.stop(activity, loaded.id, loaded.instance, mine) }
    }

    /** Changes the controls the page already has, keeping what this call leaves out; null when done, else why not. */
    fun update(options: JSONObject): String? {
        val current = MiniAppPlayback.state
        return MiniAppPlayback.update(
            activity,
            read(if (current == null) options else merged(options, current)),
            controls,
            finished,
            if (options.has("position")) SystemClock.elapsedRealtime() else null,
        )
    }

    /** This call's [options] over [current], for anything the page left out. */
    private fun merged(options: JSONObject, current: MiniAppPlayback.State): JSONObject {
        val all = JSONObject()
        val kept = mapOf(
            "title" to current.title,
            "artist" to current.artist,
            "state" to if (current.playing) "playing" else "paused",
            "position" to current.positionMs / 1000.0,
            "duration" to current.durationMs / 1000.0,
        )
        for ((name, value) in kept) if (!options.has(name)) all.put(name, value)
        options.keys().forEach { name -> all.put(name, options.get(name)) }
        return all
    }

    /** What the controls send the page: `{ action }`, and `position` in seconds for a seek. */
    private fun sendTo(emit: (JSONObject) -> Unit): (String, Long?) -> Unit = { action, positionMs ->
        val event = JSONObject().put("action", action)
        if (action == MiniAppPlayback.SEEK && positionMs != null) event.put("position", positionMs / 1000.0)
        emit(event)
    }

    /** What [options] says is playing, or [MiniAppRefusal] when it doesn't say. */
    private fun read(options: JSONObject): MiniAppPlayback.State {
        val playing = when (options.optString("state", "playing")) {
            "playing" -> true
            "paused" -> false
            else -> throw MiniAppRefusal(tr("Playback can be playing or paused"))
        }
        val title = MiniAppParse.cut(options.optString("title").trim(), MiniAppLimits.MAX_TITLE).ifEmpty { loaded.spec.title }
        val artist = MiniAppParse.cut(options.optString("artist").trim(), MiniAppLimits.MAX_ARTIST)
        return MiniAppPlayback.State(
            id = loaded.id,
            instance = loaded.instance,
            title = title,
            artist = artist,
            playing = playing,
            positionMs = ms(options, "position"),
            durationMs = ms(options, "duration"),
        )
    }

    /** [name] in seconds as milliseconds; 0 when absent or nonsense, at most a day. */
    private fun ms(options: JSONObject, name: String): Long {
        val seconds = options.optDouble(name, 0.0)
        if (seconds.isNaN() || seconds <= 0.0) return 0L
        return (seconds.coerceAtMost(MAX_SECONDS) * 1000).toLong()
    }

    private companion object {
        const val MAX_SECONDS = 24 * 60 * 60.0
    }
}
