package app.conduit.android.launch

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Looper
import android.os.SystemClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The media controls Android shows for a mini app's own sound, from [MiniAppPlayback]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MiniAppPlaybackServiceTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val asked = mutableListOf<String>()
    private var realService: ((Context) -> Unit)? = null
    private val playing = MiniAppPlayback.State("timer", "inst", "Rain", "Ambient", playing = true, positionMs = 12_000, durationMs = 180_000)

    @Before
    fun reset() {
        MiniAppPlayback.clear()
        asked.clear()
        if (realService == null) realService = MiniAppPlayback.service
        MiniAppPlayback.service = {} // Each test builds the service itself.
    }

    @After
    fun tearDown() {
        MiniAppPlayback.clear()
        realService?.let { MiniAppPlayback.service = it }
    }

    private fun begin(): ServiceController<MiniAppPlaybackService> {
        assertNull(
            MiniAppPlayback.update(app, playing, onControl = { action, positionMs -> asked += if (positionMs == null) action else "$action $positionMs" }),
        )
        return Robolectric.buildService(MiniAppPlaybackService::class.java).create().startCommand(0, 1)
    }

    private fun shown(): Notification =
        app.getSystemService(NotificationManager::class.java).activeNotifications
            .single { it.id == MiniAppPlaybackService.NOTIFICATION_ID }.notification

    private infix fun PlaybackState.offers(action: Long) = actions and action != 0L

    @Test
    fun theControlsShowWhatThePageSaid() {
        val service = begin()
        shadowOf(Looper.getMainLooper()).idle()
        val shown = shown()
        assertEquals("Rain", shown.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Ambient", shown.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Pause", "Stop"), shown.actions.map { it.title.toString() })
        assertTrue(shown.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS)!!.size <= 3)
        // Tapping it comes back to the page playing, not to a reload that would stop the sound.
        val open = shadowOf(shown.contentIntent).savedIntent
        assertEquals(MiniAppActivity.link("timer", "inst").toString(), open.dataString)
        assertTrue(open.getBooleanExtra(MiniAppActivity.EXTRA_KEEP_PLAYING, false))

        val metadata = service.get().metadata(MiniAppPlayback.state!!)
        assertEquals("Rain", metadata.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Ambient", metadata.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertEquals(180_000L, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION))
        val state = service.get().playbackState(MiniAppPlayback.state!!)
        assertEquals(PlaybackState.STATE_PLAYING, state.state)
        assertEquals(12_000L, state.position)
        assertEquals(1f, state.playbackSpeed)
        assertTrue(state offers PlaybackState.ACTION_PLAY)
        assertTrue(state offers PlaybackState.ACTION_PAUSE)
        assertTrue(state offers PlaybackState.ACTION_STOP)
        assertTrue(state offers PlaybackState.ACTION_SEEK_TO)

        // A page that pauses: the controls say so, and without a length there is no seek bar.
        assertNull(MiniAppPlayback.update(app, playing.copy(playing = false, artist = "", durationMs = 0)))
        shadowOf(Looper.getMainLooper()).idle()
        val paused = shown()
        assertEquals("Paused", paused.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Resume", "Stop"), paused.actions.map { it.title.toString() })
        val pausedState = service.get().playbackState(MiniAppPlayback.state!!)
        assertEquals(PlaybackState.STATE_PAUSED, pausedState.state)
        assertEquals(0f, pausedState.playbackSpeed)
        assertFalse(pausedState offers PlaybackState.ACTION_SEEK_TO)
    }

    @Test
    fun eachControlReachesThePageAndShowsAtOnce() {
        val service = begin()
        val controls = service.get().controls
        controls.onPause()
        assertEquals(listOf("pause"), asked)
        assertFalse(MiniAppPlayback.state!!.playing)
        controls.onPlay()
        assertEquals(listOf("pause", "play"), asked)
        assertTrue(MiniAppPlayback.state!!.playing)
        controls.onSeekTo(45_000)
        assertEquals(listOf("pause", "play", "seek 45000"), asked)
        assertEquals(45_000L, MiniAppPlayback.state!!.positionMs)

        // The notification's buttons come in as intents, and unplugging headphones pauses.
        service.get().onStartCommand(Intent(MiniAppPlaybackService.ACTION_PAUSE), 0, 2)
        assertEquals("pause", asked.last())
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("pause", "play", "seek 45000", "pause", "pause"), asked)

        // Stop ends the controls and the service goes away.
        controls.onStop()
        assertEquals("stop", asked.last())
        assertNull(MiniAppPlayback.state)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun thePositionClockFollowsThePagesReports() {
        val service = begin()
        val at = MiniAppPlayback.positionAtMs
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30))
        // Only the title changed: the position keeps its own sample time, so Android's clock carries it on rather than restarting it.
        assertNull(MiniAppPlayback.update(app, playing.copy(title = "Rain (remix)")))
        assertEquals(at, MiniAppPlayback.positionAtMs)
        assertEquals(at, service.get().playbackState(MiniAppPlayback.state!!).lastPositionUpdateTime)
        assertEquals(12_000L, MiniAppPlayback.state!!.positionMs)

        // Pause shows where the sound has got to, 12 s + 30 s in, before the page answers.
        service.get().controls.onPause()
        assertEquals(42_000L, MiniAppPlayback.state!!.positionMs)
        assertTrue(MiniAppPlayback.positionAtMs > at)
        // A reported position is taken as sampled then.
        val now = MiniAppPlayback.positionAtMs
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        assertNull(MiniAppPlayback.update(app, playing.copy(playing = false, positionMs = 5_000), atMs = SystemClock.elapsedRealtime()))
        assertEquals(SystemClock.elapsedRealtime(), MiniAppPlayback.positionAtMs)
        assertTrue(MiniAppPlayback.positionAtMs > now)
    }

    @Test
    fun oneAppHasTheControlsAndDestroyLetsGo() {
        assertNull(MiniAppPlayback.update(app, playing))
        assertEquals("Another mini app is showing playback controls now.", MiniAppPlayback.update(app, playing.copy(id = "other")))
        assertEquals("timer", MiniAppPlayback.state?.id)
        val service = Robolectric.buildService(MiniAppPlaybackService::class.java).create().startCommand(0, 1)
        MiniAppPlayback.stopForApp(app, "timer", "inst")
        assertNull(MiniAppPlayback.state)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
        assertNull(MiniAppPlayback.shown)
    }
}
