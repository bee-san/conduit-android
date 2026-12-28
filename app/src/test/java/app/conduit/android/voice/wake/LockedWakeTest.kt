package app.conduit.android.voice.wake

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import app.conduit.android.voice.OtherAudioMonitor
import app.conduit.android.voice.VoicePrefs
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LockedWakeTest {
    private class FakeMedia : OtherAudioMonitor {
        var playing = false
        var changed: ((Boolean) -> Unit)? = null
        override fun isPlaying() = playing
        override fun start(handler: Handler, onChanged: (Boolean) -> Unit): Boolean { changed = onChanged; return true }
        override fun stop() { changed = null }
    }

    private val app: Application = RuntimeEnvironment.getApplication()
    private val prefs = VoicePrefs(app)
    private val media = FakeMedia()
    private val audio = app.getSystemService(AudioManager::class.java)
    private var signedIn = true
    private var busy = false
    private var opened = 0
    private var listens = false
    private val wake = LockedWake(app, prefs, { "default" }, { signedIn }, { busy }, media) { listens = it }

    @Before fun aLockedPhoneThatMayListen() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        prefs.setWakePhrases("default", listOf("Hey Hermes"))
        prefs.wakeWhileLocked = true
        prefs.wakeOnlyCharging = false
        locked(true)
        wake.attach { opened++ }
    }

    private fun locked(locked: Boolean) = shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)

    private fun listening(): Boolean { shadowOf(Looper.getMainLooper()).idle(); return listens }

    private fun assertStopsFor(what: String, on: () -> Unit, off: () -> Unit) {
        assertTrue("before $what", listening())
        on(); wake.refresh()
        assertFalse(what, listening())
        off(); wake.refresh()
        assertTrue("after $what", listening())
    }

    @Test fun listensOnlyWhileThePhoneIsAway() {
        assertTrue(listening())
        locked(false); app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        assertFalse("unlocked", listening())
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false); app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        assertTrue("screen off, before Android locks it", listening())
    }

    @Test fun givesWayToEverythingElseThatIsHeard() {
        assertStopsFor("a call", { audio.mode = AudioManager.MODE_IN_COMMUNICATION }, { audio.mode = AudioManager.MODE_NORMAL })
        assertStopsFor("ringing", { audio.mode = AudioManager.MODE_RINGTONE }, { audio.mode = AudioManager.MODE_NORMAL })
        assertStopsFor("music", { media.playing = true }, { media.playing = false })
        assertStopsFor("Conduit's own voice", { busy = true }, { busy = false })
    }

    @Test fun needsEverythingItWasPromised() {
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        assertStopsFor("no notifications", { notifications.setNotificationsEnabled(false) }, { notifications.setNotificationsEnabled(true) })
        assertStopsFor("signed out", { signedIn = false }, { signedIn = true })
        assertStopsFor("no microphone", { shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO) }, { shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO) })
        assertStopsFor("no phrase it knows", { prefs.setWakePhrases("default", listOf("你好 Hermes", "Hermes")) }, { prefs.setWakePhrases("default", listOf("Hey Hermes")) })
    }

    @Test fun onlyWhileChargingFollowsTheCharger() {
        prefs.wakeOnlyCharging = true
        wake.refresh()
        assertFalse(listening())
        app.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        assertTrue(listening())
        app.sendBroadcast(Intent(Intent.ACTION_POWER_DISCONNECTED))
        assertFalse(listening())
    }

    @Test fun startsOnAPhoneThatIsAlreadyCharging() {
        prefs.wakeOnlyCharging = true
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC))
        assertTrue(listening())
    }

    @Test fun offUntilTurnedOnAndWithoutTheAssistantRole() {
        assertTrue(listening())
        prefs.wakeWhileLocked = false; wake.refresh()
        assertFalse("turned off", listening())
        assertEquals("nothing is followed any more", null, media.changed)
        prefs.wakeWhileLocked = true; wake.refresh()
        assertTrue(listening())
        wake.detach()
        assertFalse("another assistant was chosen", listening())
        assertEquals(null, media.changed)
        assertFalse("off by default", VoicePrefs(app).also { app.getSharedPreferences("conduit_voice", 0).edit().clear().commit() }.wakeWhileLocked)
        assertTrue("charging only by default", prefs.wakeOnlyCharging)
    }

    @Test fun aHeardPhraseOpensTheAssistantAndFreesTheMicrophoneForIt() {
        assertTrue(listening())
        wake.heard()
        assertEquals(1, opened)
        wake.refresh()
        assertFalse(listening())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
        assertTrue("nobody unlocked the phone", listening())
    }

    @Test fun aPhraseThatComesTooLateDoesNothing() {
        assertTrue(listening())
        busy = true
        wake.heard()
        assertEquals(0, opened)
    }

    @Test fun aDeadMicrophoneIsLeftAloneForAWhile() {
        assertTrue(listening())
        wake.cannotHear()
        wake.refresh()
        assertFalse(listening())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(4))
        assertFalse(listening())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        assertTrue(listening())
    }

    @Test fun stopInTheNotificationTurnsItOff() {
        val service = Robolectric.buildService(LockedWakeService::class.java, Intent(LockedWakeService.ACTION_STOP)).create()
        assertTrue(listening())
        service.get().lockedWake = wake
        service.startCommand(0, 1)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertFalse(prefs.wakeWhileLocked)
        wake.refresh()
        assertFalse(listening())
    }

    @Test fun theNotificationSaysSoAndOffersStop() {
        val service = Robolectric.buildService(LockedWakeService::class.java).create().startCommand(0, 1).get()
        val shown = shadowOf(service).lastForegroundNotification
        assertEquals("Listening for your wake phrase", shown.extras.getString("android.title"))
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(shown.channelId)
        assertEquals("on the lock screen", NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertEquals("without a sound", null, channel.sound)
        assertEquals(listOf("Stop"), shown.actions.map { it.title.toString() })
        assertEquals(LockedWakeService.ACTION_STOP, shadowOf(shown.actions.single().actionIntent).savedIntent.action)
    }
}
