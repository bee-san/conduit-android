package app.conduit.android.launch

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Looper
import app.conduit.android.ConduitApp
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

/** The lock-screen controls a mini app's page asks for: `hermes.device.player`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MiniAppPlaybackTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val spec = MiniAppParse.parse("""<meta name="conduit-app-id" content="timer"><title>Timer</title><p>hi</p>""")!!
    private val replies = mutableListOf<JSONObject>()
    private val saved get() = MiniAppStore.get(context, "timer")!!
    private val started = mutableListOf<Context>()
    private var realService: ((Context) -> Unit)? = null
    private val question get() = (ShadowDialog.getLatestDialog() as AlertDialog?)?.takeIf { it.isShowing }

    @Before
    fun reset() {
        File(context.filesDir, "mini-apps").deleteRecursively()
        replies.clear()
        started.clear()
        MiniAppPlayback.clear()
        if (realService == null) realService = MiniAppPlayback.service
        MiniAppPlayback.service = { started += it }
    }

    @After
    fun tearDown() {
        MiniAppPlayback.clear()
        realService?.let { MiniAppPlayback.service = it }
    }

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

    private fun ok(reply: JSONObject) = assertTrue(reply.toString(), reply.getBoolean("ok"))

    private fun refused(reply: JSONObject, text: String) {
        assertEquals(reply.toString(), false, reply.getBoolean("ok"))
        assertEquals(text, reply.getString("text"))
    }

    private fun event(reply: JSONObject): JSONObject = reply.getJSONObject("event")

    @Test
    fun thePageSaysWhatItPlaysAndHearsTheControls() {
        val activity = runningApp()
        activity.page("""{"id":"1","device":"player","options":{"title":"Rain","artist":"Ambient","state":"playing","position":12,"duration":180}}""")
        waitUntil { question != null }
        assertEquals("Allow “Timer” to do this?", shadowOf(question).title)
        assertEquals("Show playback controls on the lock screen", shadowOf(question).message)
        answer(AlertDialog.BUTTON_POSITIVE)
        waitUntil { replies.size == 1 }
        assertEquals("""{"id":"1","ok":true,"stops":true}""", replies.single().toString())
        assertEquals(listOf<Context>(activity), started)
        val first = MiniAppPlayback.state!!
        assertEquals(MiniAppPlayback.State("timer", saved.instance, "Rain", "Ambient", true, 12_000, 180_000), first)

        // Later calls only change what the controls show, keeping what was left out.
        activity.page("""{"id":"2","device":"player","options":{"state":"paused","position":30}}""")
        waitUntil { replies.size == 2 }
        ok(replies.last())
        assertEquals(first.copy(playing = false, positionMs = 30_000), MiniAppPlayback.state)
        assertEquals(1, started.size)

        // A control on the lock screen reaches the page, which tells us what it did.
        MiniAppPlayback.act(MiniAppPlayback.PAUSE)
        waitUntil { replies.size == 3 }
        assertEquals("""{"id":"1","event":{"action":"pause"}}""", replies.last().toString())
        assertFalse(MiniAppPlayback.state!!.playing)
        MiniAppPlayback.act(MiniAppPlayback.SEEK, 45_000)
        waitUntil { replies.size == 4 }
        assertEquals("""{"id":"1","event":{"action":"seek","position":45}}""", replies.last().toString())
        assertEquals(45_000, MiniAppPlayback.state!!.positionMs)
        MiniAppPlayback.act(MiniAppPlayback.PLAY)
        waitUntil { replies.size == 5 }
        assertEquals("""{"id":"1","event":{"action":"play"}}""", replies.last().toString())
        assertTrue(MiniAppPlayback.state!!.playing)

        // Stop on the lock screen ends the controls and tells the page.
        MiniAppPlayback.act(MiniAppPlayback.STOP)
        waitUntil { replies.size == 6 }
        assertEquals("""{"id":"1","event":{"action":"stop"}}""", replies.last().toString())
        assertNull(MiniAppPlayback.state)

        // The page playing again is a new call: it gets its own stop function and hears the controls from now on.
        activity.page("""{"id":"3","device":"player","options":{"title":"Rain","state":"playing","position":2}}""")
        waitUntil { replies.size == 7 }
        assertEquals("""{"id":"3","ok":true,"stops":true}""", replies.last().toString())
        assertEquals(2, started.size)
        assertTrue(MiniAppPlayback.state!!.playing)
        activity.page("""{"stop":"1"}""")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Rain", MiniAppPlayback.state?.title)
        MiniAppPlayback.act(MiniAppPlayback.PAUSE)
        waitUntil { replies.size == 8 }
        assertEquals("""{"id":"3","event":{"action":"pause"}}""", replies.last().toString())

        // Its own stop ends them.
        activity.page("""{"id":"4","device":"player","options":{"state":"stopped"}}""")
        waitUntil { replies.size == 9 }
        ok(replies.last())
        assertNull(MiniAppPlayback.state)
    }

    @Test
    fun refusingLeavesTheAppWorkingAndBadOptionsAreTold() {
        val activity = runningApp()
        activity.page("""{"id":"1","device":"player","options":{"title":"Rain"}}""")
        waitUntil { question != null }
        answer(AlertDialog.BUTTON_NEGATIVE)
        waitUntil { replies.size == 1 }
        refused(replies.single(), "This app isn't allowed to do that. You can allow it in Settings > Mini apps.")
        assertTrue(started.isEmpty())
        assertEquals(mapOf("player" to false), saved.permissions)

        allow(MiniAppFeature.PLAYER)
        activity.page("""{"id":"2","device":"player","options":{"state":"sideways"}}""")
        waitUntil { replies.size == 3 }
        ok(replies[1])
        assertEquals("Playback can be playing or paused", event(replies[2]).getString("error"))
        assertNull(MiniAppPlayback.state)

        // A phone that won't start the service says so, and the app still works.
        MiniAppPlayback.service = { throw IllegalStateException("no") }
        activity.page("""{"id":"3","device":"player","options":{"title":"Rain"}}""")
        waitUntil { replies.size == 5 }
        ok(replies[3])
        assertEquals("Couldn't start the playback controls. Try again.", event(replies[4]).getString("error"))
        assertNull(MiniAppPlayback.state)
    }

    @Test
    fun theControlsGoOnWhenLeftAndEndWhenTakenBackReloadedOrClosed() {
        val activity = runningApp()
        allow(MiniAppFeature.PLAYER)
        activity.page("""{"id":"1","device":"player","options":{"title":"Rain","duration":60}}""")
        waitUntil { replies.size == 1 }
        assertEquals("Rain", MiniAppPlayback.state?.title)

        // Left: the sound and the controls stay, so the phone can be locked, and the page still reports what it is doing and can end them, without a new question.
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onStop")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Rain", MiniAppPlayback.state?.title)
        val seen = replies.size
        activity.page("""{"id":"2","device":"player","options":{"state":"paused","position":5}}""")
        waitUntil { replies.size == seen + 1 }
        ok(replies.last())
        assertEquals(playing("Rain", false, 5_000), MiniAppPlayback.state)
        activity.page("""{"id":"3","device":"player","options":{"state":"stopped"}}""")
        waitUntil { replies.size == seen + 2 }
        ok(replies.last())
        assertNull(MiniAppPlayback.state)
        // Saying it again once the controls are gone is a no-op, not a refused call.
        activity.page("""{"id":"3b","device":"player","options":{"state":"stopped"}}""")
        waitUntil { replies.size == seen + 3 }
        ok(replies.last())
        assertNull(MiniAppPlayback.state)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onStart")
        shadowOf(Looper.getMainLooper()).idle()

        // Taken back in Settings: the controls end and the page is told.
        activity.page("""{"id":"4","device":"player","options":{"title":"Rain"}}""")
        waitUntil { MiniAppPlayback.state?.title == "Rain" }
        assertTrue(MiniAppStore.setPermission(context, "timer", saved.instance, MiniAppFeature.PLAYER, false))
        waitUntil { MiniAppPlayback.state == null }
        waitUntil { replies.any { it.optString("id") == "4" && !it.optBoolean("ok") && it.optString("text").contains("isn't allowed") } }

        // Allowed again: a new call starts them again.
        allow(MiniAppFeature.PLAYER)
        activity.page("""{"id":"5","device":"player","options":{"title":"Rain"}}""")
        waitUntil { MiniAppPlayback.state?.title == "Rain" }
        waitUntil { replies.any { it.optString("id") == "5" && it.optBoolean("ok") } }

        // The page loading again ends them.
        ReflectionHelpers.getField<MiniAppDevice?>(activity, "device")?.reset()
        assertNull(MiniAppPlayback.state)

        // So does closing the app.
        activity.page("""{"id":"6","device":"player","options":{"title":"Rain"}}""")
        waitUntil { MiniAppPlayback.state?.title == "Rain" }
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onDestroy")
        assertNull(MiniAppPlayback.state)
    }

    private fun playing(title: String, playing: Boolean, positionMs: Long) = MiniAppPlayback.State(
        "timer", saved.instance, title, "", playing, positionMs, 60_000,
    )

    @Test
    fun aSecondCallWaitingOnTheQuestionOnlyUpdatesTheControls() {
        val activity = runningApp()
        activity.page("""{"id":"1","device":"player","options":{"title":"Rain","position":1}}""")
        waitUntil { question != null }
        // The app's next call arrives while the user is still deciding the first one.
        activity.page("""{"id":"2","device":"player","options":{"state":"paused","position":7}}""")
        shadowOf(Looper.getMainLooper()).idle()
        answer(AlertDialog.BUTTON_POSITIVE)
        waitUntil { replies.size == 2 }
        assertEquals("""{"id":"1","ok":true,"stops":true}""", replies.first { it.optString("id") == "1" }.toString())
        assertTrue(replies.first { it.optString("id") == "2" }.getBoolean("ok"))
        // One set of controls: the second call updated them instead of replacing the first call's.
        assertEquals(listOf<Context>(activity), started)
        assertEquals(7_000L, MiniAppPlayback.state!!.positionMs)
        assertFalse(MiniAppPlayback.state!!.playing)
        MiniAppPlayback.act(MiniAppPlayback.PLAY)
        waitUntil { replies.any { it.optString("id") == "1" && it.has("event") } }
    }

    @Test
    fun aTapOnThePlaybackNotificationDoesNotReloadThePage() {
        val activity = runningApp()
        allow(MiniAppFeature.PLAYER)
        activity.page("""{"id":"1","device":"player","options":{"title":"Rain"}}""")
        waitUntil { MiniAppPlayback.state?.title == "Rain" }
        val tap = MiniAppActivity.intent(context, "timer", saved.instance).putExtra(MiniAppActivity.EXTRA_KEEP_PLAYING, true)
        assertTrue(activity.keepsPlaying(tap))
        assertFalse(activity.keepsPlaying(MiniAppActivity.intent(context, "timer", saved.instance)))
        // The page changed since it loaded: the tap reloads it like any other.
        MiniAppStore.createOrUpdate(context, spec.copy(html = spec.html + "<p>more</p>"), "dash", "ada")
        assertFalse(activity.keepsPlaying(tap))
    }

    @Test
    fun onlyThisAppsTopPageGetsTheControlsAndOneAppAtATime() {
        val activity = runningApp()
        allow(MiniAppFeature.PLAYER)
        activity.page("""{"id":"x","device":"player","options":{"title":"Rain"}}""", top = false)
        activity.page("""{"id":"y","device":"player","options":{"title":"Rain"}}""", from = "https://example.com")
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(replies.isEmpty())
        assertNull(MiniAppPlayback.state)

        // Another app has the controls.
        assertNull(MiniAppPlayback.update(context, MiniAppPlayback.State("other", "inst", "Other", "", true, 0, 0), null))
        activity.page("""{"id":"1","device":"player","options":{"title":"Rain"}}""")
        waitUntil { replies.size == 2 }
        ok(replies[0])
        assertEquals("Another mini app is showing playback controls now.", event(replies[1]).getString("error"))
        assertEquals("Other", MiniAppPlayback.state?.title)

        // A removed app gets nothing.
        MiniAppPlayback.clear()
        val old = saved
        assertTrue(MiniAppActivity.remove(context, old))
        activity.page("""{"id":"2","device":"player","options":{"title":"Rain"}}""", app = old)
        waitUntil { replies.size == 3 }
        refused(replies.last(), "This app was removed")
        assertNull(MiniAppPlayback.state)
    }
}
