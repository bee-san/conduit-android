package app.conduit.android.launch

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import app.conduit.android.ConduitApp
import app.conduit.android.data.Credentials
import app.conduit.android.data.DashboardRegistry
import app.conduit.android.data.InMemoryCredentialStore
import app.conduit.android.data.InMemoryRegistryStorage
import app.conduit.android.data.MiniAppFeature
import app.conduit.android.data.MiniAppParse
import app.conduit.android.data.MiniAppRecord
import app.conduit.android.data.MiniAppStore
import java.io.File
import java.time.Duration
import org.json.JSONObject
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
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers

/** The three accesses that need a switch in Android's own settings: overlay, other apps' notifications, Do Not Disturb. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MiniAppProtectedAccessTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val context: Context get() = app
    private val spec = MiniAppParse.parse("""<meta name="conduit-app-id" content="timer"><title>Timer</title><p>hi</p>""")!!
    private val dir get() = File(context.filesDir, "mini-apps")
    private val replies = mutableListOf<JSONObject>()
    private val saved get() = MiniAppStore.get(context, "timer")!!
    private val question get() = (ShadowDialog.getLatestDialog() as AlertDialog?)?.takeIf { it.isShowing }

    private val realMediaActive = MiniAppOtherMedia.active
    private val realMediaControl = MiniAppOtherMedia.control
    private val addedOverlays = mutableListOf<String>()
    private val removedOverlays = mutableListOf<View>()

    @Before
    fun reset() {
        dir.deleteRecursively()
        MiniAppOtherMedia.active = realMediaActive
        MiniAppOtherMedia.control = realMediaControl
        MiniAppAccess.exactAlarms = { true }
        MiniAppAccess.fullScreen = { true }
        MiniAppOverlay.add = { _, view, _ -> addedOverlays += (view as android.widget.TextView).text.toString(); true }
        MiniAppOverlay.remove = { _, view -> removedOverlays += view }
        ShadowSettings.setCanDrawOverlays(false)
        MiniAppNotificationListener.visible = { null }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        shadowOf(notifications).setNotificationListenerAccessGranted(listener(), false)
        shadowOf(notifications).setNotificationPolicyAccessGranted(false)
    }

    private fun listener() = ComponentName(context, MiniAppNotificationListener::class.java)

    private fun runningApp(): MiniAppActivity {
        MiniAppStore.createOrUpdate(context, spec, "dash", "ada")!!
        val controller = Robolectric.buildActivity(MiniAppActivity::class.java, MiniAppActivity.intent(context, "timer"))
        val conduit = ConduitApp()
        ReflectionHelpers.setField(conduit, "credentialStore", InMemoryCredentialStore())
        ReflectionHelpers.setField(conduit, "dashboardRegistry", DashboardRegistry(InMemoryRegistryStorage()))
        ReflectionHelpers.callInstanceMethod<Unit>(
            ContextWrapper::class.java, conduit, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, context),
        )
        ReflectionHelpers.setField(Activity::class.java, controller.get(), "mApplication", conduit)
        return controller.create().start().resume().get()
    }

    private fun allow(vararg features: MiniAppFeature) =
        features.forEach { assertTrue(MiniAppStore.setPermission(context, "timer", saved.instance, it, true)) }

    private fun MiniAppActivity.page(message: String, app: MiniAppRecord = saved, from: String? = null, top: Boolean = true) =
        receive(app, message, Uri.parse(from ?: MiniAppParse.origin(app.id, app.instance)), top) { replies += it }

    private fun waitUntil(done: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("nothing happened in 5 s")
    }

    private fun answer(button: Int) {
        waitUntil { question != null }
        val focus = ReflectionHelpers.ClassParameter.from(Boolean::class.java, true)
        val observer = question!!.getButton(AlertDialog.BUTTON_POSITIVE).viewTreeObserver
        ReflectionHelpers.callInstanceMethod<Unit>(observer, "dispatchOnWindowFocusChange", focus)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        question!!.getButton(button).performClick()
    }

    // ---- draw over other apps

    @Test
    fun anOverlayAsksFirstNeedsAndroidsSwitchAndStaysUntilStopped() {
        val activity = runningApp()
        activity.page("""{"id":"1","device":"overlay","options":{"text":"5:00 left"}}""")
        waitUntil { question != null }
        assertEquals("Allow “Timer” to do this?", shadowOf(question).title)
        assertEquals("Draw over other apps", shadowOf(question).message)
        answer(AlertDialog.BUTTON_POSITIVE)
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals("Allow Conduit to draw over other apps in Settings, then try again.", replies.single().getString("text"))
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, shadowOf(activity).nextStartedActivity?.action)
        assertTrue(addedOverlays.isEmpty())
        assertEquals(mapOf("overlay" to true), saved.permissions)

        ShadowSettings.setCanDrawOverlays(true)
        activity.page("""{"id":"2","device":"overlay","options":{"text":"5:00 left"}}""")
        waitUntil { replies.size == 2 }
        assertTrue(replies.last().getBoolean("ok"))
        assertTrue(replies.last().getBoolean("stops"))
        assertEquals(listOf("5:00 left"), addedOverlays)

        // Leaving the app leaves the chip up: that is what it is for.
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onStop")
        assertTrue(removedOverlays.isEmpty())

        // The page itself waits until it is back in front.
        activity.page("""{"id":"3","device":"overlay","options":{"text":"4:00 left"}}""")
        waitUntil { replies.size == 3 }
        assertFalse(replies.last().getBoolean("ok"))
        assertEquals("Open the app, then try again", replies.last().getString("text"))
        assertEquals(1, addedOverlays.size)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onStart")
        shadowOf(Looper.getMainLooper()).idle()

        // Updating replaces it, and stop() takes it away.
        activity.page("""{"id":"4","device":"overlay","options":{"text":"4:00 left"}}""")
        waitUntil { addedOverlays.size == 2 }
        assertEquals(1, removedOverlays.size)
        assertEquals(listOf("5:00 left", "4:00 left"), addedOverlays)
        activity.page("""{"stop":"4"}""")
        waitUntil { removedOverlays.size == 2 }
    }

    @Test
    fun refusingAnOverlayShowsNothingAndTakeBackRemovesIt() {
        val activity = runningApp()
        activity.page("""{"id":"1","device":"overlay","options":{"text":"hi"}}""")
        waitUntil { question != null }
        answer(AlertDialog.BUTTON_NEGATIVE)
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals("This app isn't allowed to do that. You can allow it in Settings > Mini apps.", replies.single().getString("text"))
        assertTrue(addedOverlays.isEmpty())
        assertEquals(mapOf("overlay" to false), saved.permissions)

        allow(MiniAppFeature.OVERLAY)
        ShadowSettings.setCanDrawOverlays(true)
        activity.page("""{"id":"2","device":"overlay","options":{"text":"hi"}}""")
        waitUntil { replies.size == 2 }
        assertEquals(1, addedOverlays.size)
        // The switch in Settings takes it away.
        assertTrue(MiniAppStore.setPermission(context, "timer", saved.instance, MiniAppFeature.OVERLAY, false))
        shadowOf(Looper.getMainLooper()).idle()
        waitUntil { removedOverlays.size == 1 }
    }

    @Test
    fun iframesAndOtherPagesCannotDrawOverOtherApps() {
        val activity = runningApp()
        allow(MiniAppFeature.OVERLAY)
        ShadowSettings.setCanDrawOverlays(true)
        activity.page("""{"id":"1","device":"overlay","options":{"text":"hi"}}""", top = false)
        activity.page("""{"id":"2","device":"overlay","options":{"text":"hi"}}""", from = "https://example.com")
        activity.page("""{"id":"mine","device":"overlay","options":{"text":"hi"}}""")
        waitUntil { replies.isNotEmpty() }
        assertEquals(listOf("mine"), replies.map { it.getString("id") })
        assertEquals(1, addedOverlays.size)
    }

    @Test
    fun closingTheAppTakesItsOverlayAway() {
        val activity = runningApp()
        allow(MiniAppFeature.OVERLAY)
        ShadowSettings.setCanDrawOverlays(true)
        activity.page("""{"id":"1","device":"overlay","options":{"text":"hi"}}""")
        waitUntil { replies.size == 1 }
        assertEquals(1, addedOverlays.size)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onDestroy")
        assertEquals(1, removedOverlays.size)
    }

    // ---- other apps' notifications

    @Test
    fun readingOtherNotificationsAsksItsOwnYesAndNeedsAndroidAccess() {
        val activity = runningApp()
        MiniAppNotificationListener.visible = {
            listOf(
                MiniAppNotification("Maps", "com.maps", "Directions", "Turn left", 1_700_000_000_000),
                MiniAppNotification("Calendar", "com.cal", "Standup", "In 10 minutes", 1_700_000_060_000),
            )
        }
        activity.page("""{"id":"1","device":"notifications"}""")
        waitUntil { question != null }
        assertEquals("Read notifications from other apps\n\nThe app can send what it gets to the internet.", shadowOf(question).message)
        answer(AlertDialog.BUTTON_POSITIVE)
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals("Allow Conduit to read notifications in Settings, then try again.", replies.single().getString("text"))
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        assertEquals(mapOf("readNotifications" to true), saved.permissions)

        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(listener(), true)
        activity.page("""{"id":"2","device":"notifications"}""")
        waitUntil { replies.size == 2 }
        assertTrue(replies.last().getBoolean("ok"))
        val list = replies.last().getJSONArray("value")
        assertEquals(2, list.length())
        assertEquals("Maps", list.getJSONObject(0).getString("app"))
        assertEquals("com.maps", list.getJSONObject(0).getString("package"))
        assertEquals("Directions", list.getJSONObject(0).getString("title"))
        assertEquals("Turn left", list.getJSONObject(0).getString("text"))
        assertEquals(1_700_000_000_000, list.getJSONObject(0).getLong("time"))
        assertEquals("Calendar", list.getJSONObject(1).getString("app"))

        // Android's listener not connected yet.
        MiniAppNotificationListener.visible = { null }
        activity.page("""{"id":"3","device":"notifications"}""")
        waitUntil { replies.size == 3 }
        assertFalse(replies.last().getBoolean("ok"))
        assertEquals("Notifications aren't ready. Try again.", replies.last().getString("text"))
    }

    @Test
    fun otherNotificationsAreRefusedWhenTheAppMayNotReadThem() {
        val activity = runningApp()
        allow(MiniAppFeature.READ_NOTIFICATIONS)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(listener(), true)
        MiniAppNotificationListener.visible = { listOf(MiniAppNotification("Maps", "com.maps", "Directions", "Turn left", 1L)) }
        activity.page("""{"id":"1","device":"notifications"}""", top = false)
        activity.page("""{"id":"2","device":"notifications"}""", from = "https://example.com")
        assertTrue(replies.isEmpty())

        assertTrue(MiniAppStore.setPermission(context, "timer", saved.instance, MiniAppFeature.READ_NOTIFICATIONS, false))
        activity.page("""{"id":"3","device":"notifications"}""")
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals("This app isn't allowed to do that. You can allow it in Settings > Mini apps.", replies.single().getString("text"))

        val old = saved
        assertTrue(MiniAppActivity.remove(context, old))
        activity.page("""{"id":"4","device":"notifications"}""", app = old)
        waitUntil { replies.size == 2 }
        assertEquals("This app was removed", replies.last().getString("text"))
    }

    // ---- other apps' sound

    @Test
    fun otherAppsMediaAsksItsOwnYesNeedsNotificationAccessAndControlsIt() {
        val activity = runningApp()
        val pressed = mutableListOf<String>()
        MiniAppOtherMedia.active = { listOf(MiniAppMedia("Music", "com.music", "Song", "Band", true, 12_000, 180_000)) }
        MiniAppOtherMedia.control = { _, app, op, posMs -> pressed += "${app ?: "*"}:$op:${posMs ?: "-"}"; true }
        activity.page("""{"id":"1","device":"media"}""")
        waitUntil { question != null }
        assertEquals("See and control what other apps are playing\n\nThe app can send what it gets to the internet.", shadowOf(question).message)
        answer(AlertDialog.BUTTON_POSITIVE)
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals("Allow Conduit to read notifications in Settings, then try again.", replies.single().getString("text"))
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        assertEquals(mapOf("media" to true), saved.permissions)

        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(listener(), true)
        activity.page("""{"id":"2","device":"media"}""")
        waitUntil { replies.size == 2 }
        assertTrue(replies.last().getBoolean("ok"))
        val list = replies.last().getJSONArray("value")
        assertEquals(1, list.length())
        val one = list.getJSONObject(0)
        assertEquals("Music", one.getString("app"))
        assertEquals("com.music", one.getString("package"))
        assertEquals("Song", one.getString("title"))
        assertEquals("Band", one.getString("artist"))
        assertTrue(one.getBoolean("playing"))
        assertEquals(12.0, one.getDouble("position"), 0.001)
        assertEquals(180.0, one.getDouble("duration"), 0.001)

        activity.page("""{"id":"3","device":"media","options":{"op":"pause","app":"com.music"}}""")
        waitUntil { replies.size == 3 }
        assertTrue(replies.last().getBoolean("ok"))
        activity.page("""{"id":"4","device":"media","options":{"op":"seek","position":42.5}}""")
        waitUntil { replies.size == 4 }
        assertTrue(replies.last().getBoolean("ok"))
        assertEquals(listOf("com.music:pause:-", "*:seek:42500"), pressed)

        // A seek needs somewhere to go, and only real controls exist.
        activity.page("""{"id":"5","device":"media","options":{"op":"seek"}}""")
        waitUntil { replies.size == 5 }
        assertFalse(replies.last().getBoolean("ok"))
        assertEquals("Say where to seek to, in seconds", replies.last().getString("text"))
        activity.page("""{"id":"6","device":"media","options":{"op":"loud"}}""")
        waitUntil { replies.size == 6 }
        assertFalse(replies.last().getBoolean("ok"))
        assertEquals("Media can be play, pause, next, previous or seek", replies.last().getString("text"))
        MiniAppOtherMedia.control = { _, _, _, _ -> false }
        activity.page("""{"id":"7","device":"media","options":{"op":"play"}}""")
        waitUntil { replies.size == 7 }
        assertFalse(replies.last().getBoolean("ok"))
        assertEquals("No other app's music can be controlled right now", replies.last().getString("text"))

        // Without Android's access, nothing is read.
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(listener(), false)
        activity.page("""{"id":"8","device":"media"}""")
        waitUntil { replies.size == 8 }
        assertEquals("Allow Conduit to read notifications in Settings, then try again.", replies.last().getString("text"))
    }

    @Test
    fun onlyAdvertisedMediaControlsArePressedAndConduitIsNotAnotherApp() {
        // A session that advertises nothing, or only play and pause, refuses what it doesn't offer.
        assertFalse(MiniAppOtherMedia.offers(null, "play"))
        assertTrue(MiniAppOtherMedia.offers(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE, "play"))
        // ACTION_PLAY_PAUSE is a toggle only: neither play nor pause can be sent on it alone.
        assertFalse(MiniAppOtherMedia.offers(PlaybackState.ACTION_PLAY_PAUSE, "play"))
        assertFalse(MiniAppOtherMedia.offers(PlaybackState.ACTION_PLAY_PAUSE, "pause"))
        assertFalse(MiniAppOtherMedia.offers(PlaybackState.ACTION_PLAY, "next"))
        assertFalse(MiniAppOtherMedia.offers(PlaybackState.ACTION_PLAY, "seek"))
        assertTrue(MiniAppOtherMedia.offers(PlaybackState.ACTION_SKIP_TO_NEXT, "next"))
        assertTrue(MiniAppOtherMedia.offers(PlaybackState.ACTION_SEEK_TO, "seek"))
        // Conduit's own session (a mini app's player) is never listed as another app's.
        val mine = MiniAppMedia("Conduit", "app.conduit.android", "Rain", "", true, 1_000, 60_000)
        val theirs = MiniAppMedia("Music", "com.music", "Song", "Band", true, 0, 0)
        assertEquals(listOf(theirs), MiniAppOtherMedia.others(listOf(mine, theirs), { it.packageName }, "app.conduit.android"))
    }

    @Test
    fun mediaFromAnIframeOrTakenBackAppIsIgnored() {
        val activity = runningApp()
        allow(MiniAppFeature.MEDIA)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(listener(), true)
        MiniAppOtherMedia.active = { emptyList() }
        activity.page("""{"id":"1","device":"media"}""", top = false)
        activity.page("""{"id":"2","device":"media"}""", from = "https://example.com")
        assertTrue(replies.isEmpty())
        assertTrue(MiniAppStore.setPermission(context, "timer", saved.instance, MiniAppFeature.MEDIA, false))
        activity.page("""{"id":"3","device":"media"}""")
        waitUntil { replies.size == 1 }
        assertEquals("This app isn't allowed to do that. You can allow it in Settings > Mini apps.", replies.single().getString("text"))
    }

    // ---- Do Not Disturb

    @Test
    fun doNotDisturbAsksItsOwnYesAndNeedsAndroidAccess() {
        val activity = runningApp()
        activity.page("""{"id":"1","device":"dnd"}""")
        waitUntil { question != null }
        assertEquals("Change Do Not Disturb", shadowOf(question).message)
        answer(AlertDialog.BUTTON_POSITIVE)
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals("Allow Conduit to change Do Not Disturb in Settings, then try again.", replies.single().getString("text"))
        assertEquals(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        assertEquals(mapOf("dnd" to true), saved.permissions)

        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        activity.page("""{"id":"2","device":"dnd"}""")
        waitUntil { replies.size == 2 }
        assertEquals("all", replies.last().getString("value"))

        activity.page("""{"id":"3","device":"dnd","options":{"mode":"priority"}}""")
        waitUntil { replies.size == 3 }
        assertEquals("priority", replies.last().getString("value"))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, context.getSystemService(NotificationManager::class.java).currentInterruptionFilter)
        activity.page("""{"id":"4","device":"dnd"}""")
        waitUntil { replies.size == 4 }
        assertEquals("priority", replies.last().getString("value"))
        activity.page("""{"id":"5","device":"dnd","options":{"mode":"none"}}""")
        waitUntil { replies.size == 5 }
        assertEquals("none", replies.last().getString("value"))
        activity.page("""{"id":"6","device":"dnd","options":{"mode":"alarms"}}""")
        waitUntil { replies.size == 6 }
        assertEquals("alarms", replies.last().getString("value"))

        activity.page("""{"id":"7","device":"dnd","options":{"mode":"loud"}}""")
        waitUntil { replies.size == 7 }
        assertFalse(replies.last().getBoolean("ok"))
        assertEquals("Choose all, priority, alarms or none", replies.last().getString("text"))
    }

    @Test
    fun refusingDoNotDisturbLeavesItAloneAndIframesAreIgnored() {
        val activity = runningApp()
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        activity.page("""{"id":"1","device":"dnd","options":{"mode":"none"}}""")
        waitUntil { question != null }
        answer(AlertDialog.BUTTON_NEGATIVE)
        waitUntil { replies.size == 1 }
        assertFalse(replies.single().getBoolean("ok"))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, context.getSystemService(NotificationManager::class.java).currentInterruptionFilter)
        assertEquals(mapOf("dnd" to false), saved.permissions)

        allow(MiniAppFeature.DND)
        activity.page("""{"id":"2","device":"dnd","options":{"mode":"none"}}""", top = false)
        activity.page("""{"id":"3","device":"dnd","options":{"mode":"none"}}""", from = "https://example.com")
        assertTrue(replies.size == 1)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, context.getSystemService(NotificationManager::class.java).currentInterruptionFilter)
    }

    @Test
    fun aLockedAppCannotUseTheseEither() {
        val activity = runningApp()
        allow(MiniAppFeature.OVERLAY, MiniAppFeature.DND)
        ShadowSettings.setCanDrawOverlays(true)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        val lock = Credentials(baseUrl = "https://dash.example", mode = null, requireBiometric = true)
        (activity.application as ConduitApp).credentialStore.save(lock)
        activity.page("""{"id":"1","device":"overlay","options":{"text":"hi"}}""")
        waitUntil { replies.size == 1 }
        activity.page("""{"id":"2","device":"dnd"}""")
        waitUntil { replies.size == 2 }
        assertEquals(listOf("Open Conduit and unlock it, then try again", "Open Conduit and unlock it, then try again"), replies.map { it.getString("text") })
        assertTrue(addedOverlays.isEmpty())
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, context.getSystemService(NotificationManager::class.java).currentInterruptionFilter)
    }
}
