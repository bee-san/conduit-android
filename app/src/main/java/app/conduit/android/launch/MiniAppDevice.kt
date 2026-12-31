package app.conduit.android.launch

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.widget.Toast
import app.conduit.android.ConduitApp
import app.conduit.android.data.MiniAppFeature
import app.conduit.android.data.MiniAppLimits
import app.conduit.android.data.MiniAppParse
import app.conduit.android.data.MiniAppRecord
import app.conduit.android.data.MiniAppStore
import app.conduit.android.data.MiniAppStore.Slot
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.location.LocationFixProvider
import app.conduit.android.location.LocationPrecisionRules
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * What the page of one open mini app may use of the phone, one
 * [MiniAppFeature] at a time, each only after the user allowed it for this
 * app: `hermes.device`, `navigator.geolocation` and `getUserMedia`. The answer
 * is kept with the app ([MiniAppRecord.permissions]).
 *
 * What goes on, like a brighter screen, ends when the page stops it or loads
 * again, when the app closes, or when the user takes the permission back. It
 * pauses while the app isn't on screen, unless the feature keeps going there
 * (a background task, an ongoing notification, an overlay). WebView can't
 * pause a live camera or microphone, so a page that keeps one on after the
 * user left is loaded again ([reload]).
 */
class MiniAppDevice(
    private val activity: Activity,
    private val loaded: MiniAppRecord,
    private val reload: () -> Unit,
    /** The page on screen, for printing it. */
    private val page: () -> WebView? = { null },
) {
    /** What one call of the page started. [start] gives what stops it, or null when the phone can't do it now. */
    private class Running(
        val feature: MiniAppFeature,
        val call: String,
        val reply: (JSONObject) -> Unit,
        val start: () -> (() -> Unit)?,
    ) {
        var stop: (() -> Unit)? = null
    }

    /** A switch in Android's own settings that [feature] needs before it may act. */
    private class Special(val allowed: (Context) -> Boolean, val why: () -> String, val open: (Context) -> Intent)

    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val asking = Mutex()
    private val running = mutableListOf<Running>()
    private val capture = MiniAppCapture(activity)
    private val overlay = MiniAppOverlay(activity)
    private val speech by lazy { MiniAppSpeech(activity) }
    private val controls by lazy { MiniAppControls(activity, loaded.spec.title, page) }
    private val player by lazy { MiniAppPlayer(activity, loaded) }
    private var inFront = false
    private var androidAnswer: CancellableContinuation<Unit>? = null
    private var scanned: CancellableContinuation<String?>? = null
    private var confirmAnswer: CancellableContinuation<Boolean>? = null
    private var leaving: Job? = null

    init {
        // A camera can open after the permission was taken back; checking again closes that gap.
        capture.opened = { stopRevoked() }
    }

    /** One message from the page: `{id, device, options}` starts a feature, `{stop: id}` ends what that call started. */
    fun receive(message: JSONObject, reply: (JSONObject) -> Unit) {
        val call = message.optString("id")
        if (message.has("stop")) return end(running.filter { it.call == message.optString("stop") })
        val api = message.optString("device")
        val feature = MiniAppFeature.forApi(api) ?: return
        val options = message.optJSONObject("options") ?: JSONObject()
        calls.launch {
            val done = JSONObject().put("id", call).put("ok", true)
            if (feature == MiniAppFeature.PLAYER && (running.any { it.feature == MiniAppFeature.PLAYER } || options.optString("state") == "stopped")) {
                // An app that has the controls changes or ends them while its sound goes on in the background, with no new question.
                val why = unusable() ?: if (answer(feature) != true) notAllowed() else null
                return@launch reply(
                    when {
                        why != null -> failure(call, why)
                        // A stop after the controls already ended (on the lock screen, or earlier) is simply done.
                        else -> playerReply(call, options, done) ?: done.put("value", JSONObject.NULL)
                    },
                )
            }
            val refused = asking.withLock { refusal(feature, options) }
            if (refused != null) return@launch reply(failure(call, refused))
            if (feature == MiniAppFeature.PLAYER && running.any { it.feature == MiniAppFeature.PLAYER }) {
                // Another call for this app started the controls while this one waited: it only changes them.
                return@launch reply(playerReply(call, options, done) ?: done.put("value", JSONObject.NULL))
            }
            if (feature == MiniAppFeature.SCAN) {
                val code = scan()
                return@launch reply(lost(feature)?.let { failure(call, it) } ?: done.put("value", code ?: JSONObject.NULL))
            }
            if (feature in ONE_OFF) {
                val result = MiniAppActions.run(activity, loaded, api, options)
                return@launch reply(
                    if (result.ok) done.put("value", result.value ?: JSONObject.NULL)
                    else JSONObject().put("id", call).put("ok", false).put("text", result.text),
                )
            }
            if (feature in ONCE) {
                val value = try {
                    once(feature, options)
                } catch (e: MiniAppRefusal) {
                    return@launch reply(failure(call, e.message.orEmpty()))
                }
                return@launch reply(lost(feature)?.let { failure(call, it) } ?: done.put("value", value ?: JSONObject.NULL))
            }
            val same = running.filter { it.feature == feature }
            if (!feature.web) end(same)
            else if (same.size >= MAX_WATCHES) return@launch reply(failure(call, tr("Too many at once. Try again later."), POSITION_UNAVAILABLE))
            val new = Running(feature, call, reply) {
                start(
                    feature,
                    options,
                    { reply(JSONObject().put("id", call).put("event", it)) },
                ) { running.removeAll { it.call == call } }
            }
            if (feature in KEEPS_ALIVE) {
                // Start it before saying yes, so a refusal to run is an error the page can show.
                val began = new.start()
                if (began == null) return@launch reply(failure(call, tr("Couldn't keep the task running. Try again.")))
                new.stop = began
                running += new
                return@launch reply(done.put("stops", true))
            }
            running += new
            reply(done.put("stops", true))
            resume(new)
        }
    }

    /**
     * The page's `player`: the first call starts the lock-screen controls and
     * hears the controls the user presses; a later call only changes what they
     * show, and `state: 'stopped'` ends them.
     */
    private fun playerReply(call: String, options: JSONObject, done: JSONObject): JSONObject? {
        val running = running.firstOrNull { it.feature == MiniAppFeature.PLAYER } ?: return null
        if (options.optString("state") == "stopped") {
            end(listOf(running))
            return done.put("value", JSONObject.NULL)
        }
        val why = try {
            player.update(options)
        } catch (e: MiniAppRefusal) {
            e.message.orEmpty()
        }
        return if (why != null) failure(call, why) else done.put("value", JSONObject.NULL)
    }

    /** The page's `getUserMedia`. WebView takes one answer for everything it asks for at once. */
    fun receive(request: PermissionRequest) {
        val features = request.resources.mapNotNull(CAPTURE::get)
        if (features.isEmpty() || features.size < request.resources.size) return request.deny()
        calls.launch {
            val refused = asking.withLock { features.firstNotNullOfOrNull { refusal(it) } ?: features.firstNotNullOfOrNull(::lost) }
                ?: if (scanned != null) tr("Open the app, then try again") else null
            if (refused == null) {
                capture.allow(features)
                request.grant(request.resources)
            } else {
                // The page only learns that it was refused, not why.
                request.deny()
                if (inFront) Toast.makeText(activity, refused, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** The app is on screen (again). */
    fun comeBack() {
        leaving?.cancel()
        inFront = true
        capture.inFront = true
        stopRevoked()
        running.toList().forEach(::resume)
    }

    /** The app isn't on screen any more. */
    fun leave() {
        inFront = false
        capture.inFront = false
        // A paused stream can end itself (a sentence that just finished), which removes it from the list.
        running.toList().forEach { if (!it.feature.keptWhenLeft) pause(it) }
        if (capture.allowed.isEmpty()) return
        leaving = calls.launch {
            // Twice, for a camera that was only just opening.
            repeat(2) {
                delay(LET_GO_MS)
                if (capture.isOn()) return@launch reload()
            }
        }
    }

    /** The page loads again: nothing it asked for or started goes on. */
    fun reset() {
        calls.coroutineContext.cancelChildren()
        confirmAnswer = null
        end(running.toList())
        capture.reset()
        speech.release()
    }

    fun close() {
        reset()
        capture.close()
    }

    /** Ends what the user no longer allows. */
    fun stopRevoked() {
        for (one in running.toList()) lost(one.feature)?.let { fail(one, failure(one.call, it)) }
        if (activity.isInPictureInPictureMode && answer(MiniAppFeature.PIP) == false) activity.finish()
        if (capture.allowed.any { lost(it) != null } && capture.isOn()) reload()
    }

    /** Android's own permission question was answered. */
    fun onPermissions() {
        androidAnswer?.takeIf { it.isActive }?.resume(Unit)
        androidAnswer = null
    }

    /** Android's screen-lock prompt closed: true when the user confirmed it was them. */
    fun onConfirmed(resultCode: Int) {
        confirmAnswer?.takeIf { it.isActive }?.resume(resultCode == Activity.RESULT_OK)
        confirmAnswer = null
    }

    /** The scanner closed, with the code it read. */
    fun onScanned(code: String?) {
        capture.scanning = false
        capture.inFront = inFront
        scanned?.takeIf { it.isActive }?.resume(code)
        scanned = null
    }

    /** Starts [one], or tells the page why it can't now. It is tried again when the user comes back. */
    private fun resume(one: Running) {
        if (one.stop == null) {
            one.stop = try {
                one.start()
            } catch (e: MiniAppRefusal) {
                // The page gets the reason as an event: the call already resolved with its stop function.
                fail(one, JSONObject().put("id", one.call).put("event", JSONObject().put("error", e.message.orEmpty())))
                return
            }
        }
        if (one.stop != null) return
        val why = JSONObject().put("code", POSITION_UNAVAILABLE).put("message", tr("Location is turned off on this phone."))
        one.reply(JSONObject().put("id", one.call).put("event", why))
    }

    private fun pause(one: Running) {
        one.stop?.invoke()
        one.stop = null
    }

    private fun end(some: List<Running>) {
        some.forEach(::pause)
        running -= some.toSet()
    }

    private fun fail(one: Running, why: JSONObject) {
        end(listOf(one))
        one.reply(why)
    }

    /** [code] as in the web's GeolocationPositionError. */
    private fun failure(call: String, text: String, code: Int = PERMISSION_DENIED) =
        JSONObject().put("id", call).put("ok", false).put("text", text).put("code", code)

    /** Why the app may not use [feature] with these [options] now, or null. */
    private suspend fun refusal(feature: MiniAppFeature, options: JSONObject): String? {
        refusal(feature)?.let { return it }
        if (feature in TAKES_FULL_SCREEN && options.optBoolean("fullScreen")) {
            refusal(MiniAppFeature.FULL_SCREEN)?.let { return it }
        }
        if (feature == MiniAppFeature.REMIND && options.optBoolean("exact")) {
            exactRefusal()?.let { return it }
        }
        return null
    }

    /**
     * Why the app may not use [feature] now, or null. Asks the user the first
     * time, then Android if Conduit itself needs its permission or a switch in
     * its settings, and checks everything again after each. All on the main
     * thread, so nothing changes between the last check and the start.
     */
    private suspend fun refusal(feature: MiniAppFeature): String? {
        var askedAndroid = false
        while (true) {
            if (!inFront) return tr("Open the app, then try again")
            unusable()?.let { return it }
            if (feature in lacking(activity)) return missing(activity, feature)
            when (answer(feature)) {
                false -> return notAllowed()
                null -> {
                    val allowed = ask(feature, loaded.spec.title)
                    val saved = MiniAppStore.setPermission(activity, loaded.id, loaded.instance, feature, allowed)
                    if (!saved) return tr("Couldn’t save that change. Try again.")
                }
                true -> {
                    val needed = ANDROID[feature]
                    if (needed != null) {
                        if (askedAndroid || needed.all(::granted)) return if (needed.any(::granted)) null else androidRefused(feature)
                        askedAndroid = true
                        askAndroid(needed)
                        continue
                    }
                    val special = special(feature) ?: return null
                    if (special.allowed(activity)) return null
                    runCatching { activity.startActivity(special.open(activity)) }
                    return special.why()
                }
            }
        }
    }

    /** Why the app may not set exact alarms now, or null. Opens Android's screen for it once. */
    private fun exactRefusal(): String? {
        if (MiniAppAccess.exactAlarms(activity)) return null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                activity.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${activity.packageName}")))
            }
        }
        return tr("Allow Conduit to set alarms and reminders in Settings, then try again.")
    }

    /** Why the app may no longer use a [feature] it was allowed, or null. */
    private fun lost(feature: MiniAppFeature): String? = unusable() ?: if (answer(feature) == true) null else notAllowed()

    /** Why the app may use nothing at all now, or null. */
    private fun unusable(): String? {
        val slot = MiniAppStore.slot(activity, loaded.id)
        if (slot == Slot.Unreadable) return tr("Conduit can't read this app right now. Try again.")
        val record = (slot as? Slot.Saved)?.record?.takeIf { it.instance == loaded.instance } ?: return tr("This app was removed")
        return if (MiniAppAsk.locked(activity.application as ConduitApp, record)) tr("Open Conduit and unlock it, then try again") else null
    }

    /** The user's answer for [feature], null before there is one. Who may see the precise position isn't asked about the approximate one. */
    private fun answer(feature: MiniAppFeature): Boolean? {
        val permissions = MiniAppStore.get(activity, loaded.id)?.permissions.orEmpty()
        val precise = feature == MiniAppFeature.LOCATION && permissions[MiniAppFeature.PRECISE_LOCATION.id] == true
        return permissions[feature.id] ?: if (precise) true else null
    }

    private fun notAllowed() = tr("This app isn't allowed to do that. You can allow it in Settings > Mini apps.")

    private fun androidRefused(feature: MiniAppFeature) = when (feature) {
        MiniAppFeature.CAMERA -> tr("Conduit needs camera access for this. You can allow it in Settings.")
        MiniAppFeature.MICROPHONE, MiniAppFeature.LISTEN ->
            tr("Conduit needs microphone access for this. You can allow it in Settings.")
        MiniAppFeature.NOTIFY, MiniAppFeature.REMIND, MiniAppFeature.BACKGROUND, MiniAppFeature.FOREGROUND ->
            tr("Conduit needs notification access for this. You can allow it in Settings.")
        else -> tr("Conduit needs location access for this. You can allow it in Settings.")
    }

    private fun granted(permission: String): Boolean =
        (permission == Manifest.permission.POST_NOTIFICATIONS && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) ||
            activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private suspend fun askAndroid(permissions: List<String>) = suspendCancellableCoroutine { answer ->
        androidAnswer = answer
        activity.requestPermissions(permissions.toTypedArray(), REQUEST_PERMISSION)
    }

    private suspend fun ask(feature: MiniAppFeature, title: String): Boolean = suspendCancellableCoroutine { answer ->
        // Two quick taps can both arrive.
        fun done(allowed: Boolean) {
            if (answer.isActive) answer.resume(allowed)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(trf("Allow “%s” to do this?", title))
            .setMessage(if (feature.web || feature.sharesData) feature.label() + "\n\n" + tr("The app can send what it gets to the internet.") else feature.label())
            .setPositiveButton(tr("Allow")) { _, _ -> done(true) }
            .setNegativeButton(tr("Deny")) { _, _ -> done(false) }
            .setOnCancelListener { done(false) }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        // A page could ask just as its own button in the same place is tapped, or cover this with an alert() of its own.
        val allow = dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply { isEnabled = false }
        val enable = Runnable { allow.isEnabled = true }
        allow.viewTreeObserver.addOnWindowFocusChangeListener { inFront ->
            allow.removeCallbacks(enable)
            allow.isEnabled = false
            if (inFront) allow.postDelayed(enable, ALLOW_DELAY_MS)
        }
        answer.invokeOnCancellation { dialog.dismiss() }
    }

    /** The code the user scans, or null when they close the scanner. */
    private suspend fun scan(): String? {
        if (scanned != null) return null // A second tap while the scanner opens.
        return suspendCancellableCoroutine {
            scanned = it
            capture.scanning = true
            capture.inFront = false // The next camera to open is the scanner's.
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(activity, MiniAppScanActivity::class.java), REQUEST_SCAN)
        }
    }

    /** Starts [feature], which may [send] events; the result ends it. Null when it can't start. */
    private fun start(
        feature: MiniAppFeature,
        options: JSONObject,
        send: (JSONObject) -> Unit,
        finished: () -> Unit,
    ): (() -> Unit)? = when (feature) {
        MiniAppFeature.BRIGHTNESS -> {
            // Never fully dark, which would look like the phone is off. NaN gives the least too.
            val level = options.optDouble("level", 1.0).let { if (it > MIN_BRIGHTNESS) minOf(it, 1.0) else MIN_BRIGHTNESS }
            setBrightness(level.toFloat());
            { setBrightness(BRIGHTNESS_OVERRIDE_NONE) }
        }
        MiniAppFeature.LOCATION -> LocationFixProvider(activity).watch(precise = false, APPROXIMATE_EVERY_MS) { send(position(it, precise = false)) }
        MiniAppFeature.PRECISE_LOCATION -> LocationFixProvider(activity).watch(precise = true, PRECISE_EVERY_MS) { send(position(it, precise = true)) }
        MiniAppFeature.BACKGROUND -> keepGoing(MiniAppFeature.BACKGROUND, loaded.spec.title, tr("Running in the background"))
        MiniAppFeature.FOREGROUND -> {
            val title = MiniAppParse.cut(options.optString("title").trim(), MiniAppLimits.MAX_TITLE).ifEmpty { loaded.spec.title }
            val body = MiniAppParse.cut(options.optString("body").trim(), MiniAppLimits.MAX_BODY).ifEmpty { tr("Running") }
            keepGoing(MiniAppFeature.FOREGROUND, title, body)
        }
        MiniAppFeature.OVERLAY -> showOverlay(options)
        MiniAppFeature.SPEAK -> speech.speak(options, send, finished)
        MiniAppFeature.LISTEN -> speech.listen(options, send, finished)
        MiniAppFeature.PLAYER -> player.start(options, send, finished)
        MiniAppFeature.ROTATE -> controls.rotate(options)
        MiniAppFeature.TORCH -> controls.torch()
        MiniAppFeature.SCAN, MiniAppFeature.CAMERA, MiniAppFeature.MICROPHONE, MiniAppFeature.NOTIFY,
        MiniAppFeature.REMIND, MiniAppFeature.REFRESH, MiniAppFeature.FULL_SCREEN,
        MiniAppFeature.READ_NOTIFICATIONS, MiniAppFeature.DND,
        MiniAppFeature.CONFIRM, MiniAppFeature.VOLUME, MiniAppFeature.BATTERY, MiniAppFeature.OPEN,
        MiniAppFeature.PRINT, MiniAppFeature.PIP, MiniAppFeature.CAST, MiniAppFeature.MEDIA,
        -> error("$feature isn't started here")
    }

    /** An ongoing notification that keeps the app alive after it leaves the screen; stopping removes it. */
    private fun keepGoing(feature: MiniAppFeature, title: String, body: String): (() -> Unit)? {
        if (!MiniAppForeground.show(activity, loaded, feature, title, body)) return null
        return { MiniAppForeground.stop(activity, loaded, feature) }
    }

    /** A text chip over other apps; stopping takes it away. */
    private fun showOverlay(options: JSONObject): () -> Unit {
        val text = MiniAppParse.cut(options.optString("text").trim(), MiniAppLimits.MAX_OVERLAY).ifEmpty { loaded.spec.title }
        overlay.show(text)
        return { overlay.remove() }
    }

    /** What a feature in [ONCE] gives back: a code, a yes or no, or what the phone said. */
    private suspend fun once(feature: MiniAppFeature, options: JSONObject): Any? = when (feature) {
        MiniAppFeature.CONFIRM -> confirmIdentity()
        MiniAppFeature.VOLUME -> controls.volume(options)
        MiniAppFeature.BATTERY -> controls.battery()
        MiniAppFeature.OPEN -> controls.open(options)
        MiniAppFeature.PRINT -> controls.print(options)
        MiniAppFeature.PIP -> controls.pip(options)
        MiniAppFeature.CAST -> controls.cast()
        else -> null
    }

    /** Asks for the phone's screen lock (fingerprint, face, PIN or pattern) and gives only the yes or no. */
    @Suppress("DEPRECATION")
    private suspend fun confirmIdentity(): Boolean {
        val keyguard = activity.getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isDeviceSecure) throw MiniAppRefusal(tr("Set a screen lock on this phone first"))
        if (confirmAnswer != null) throw MiniAppRefusal(tr("Already asking"))
        val prompt = keyguard.createConfirmDeviceCredentialIntent(loaded.spec.title.take(MiniAppParse.MAX_TITLE), null)
            ?: throw MiniAppRefusal(tr("Set a screen lock on this phone first"))
        return suspendCancellableCoroutine { answer ->
            confirmAnswer = answer
            try {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(prompt, REQUEST_CONFIRM)
            } catch (_: ActivityNotFoundException) {
                confirmAnswer = null
                if (answer.isActive) answer.resume(false)
            }
        }
    }

    private fun setBrightness(level: Float) {
        activity.window.attributes = activity.window.attributes.apply { screenBrightness = level }
    }

    companion object {
        const val REQUEST_PERMISSION = 3
        const val REQUEST_SCAN = 4
        const val REQUEST_CONFIRM = 8
        private const val ALLOW_DELAY_MS = 500L
        private const val MIN_BRIGHTNESS = 0.05
        private const val MAX_WATCHES = 8
        private const val PRECISE_EVERY_MS = 1_000L
        private const val APPROXIMATE_EVERY_MS = 60_000L

        /** How long a page has to turn its camera and microphone off after the app was left. */
        private const val LET_GO_MS = 2_000L
        private const val PERMISSION_DENIED = 1
        private const val POSITION_UNAVAILABLE = 2

        private val CAPTURE = mapOf(
            PermissionRequest.RESOURCE_VIDEO_CAPTURE to MiniAppFeature.CAMERA,
            PermissionRequest.RESOURCE_AUDIO_CAPTURE to MiniAppFeature.MICROPHONE,
        )

        /** Features kept alive by a foreground service, which starts before the page is told yes. */
        private val KEEPS_ALIVE = setOf(MiniAppFeature.BACKGROUND, MiniAppFeature.FOREGROUND)

        /** Features whose call is done in one go rather than started and stopped (MiniAppActions). */
        private val ONE_OFF = setOf(
            MiniAppFeature.NOTIFY, MiniAppFeature.REMIND, MiniAppFeature.REFRESH,
            MiniAppFeature.READ_NOTIFICATIONS, MiniAppFeature.DND, MiniAppFeature.MEDIA,
        )

        /** One-off calls the open app makes itself, which need its activity rather than a background context. */
        private val ONCE = setOf(
            MiniAppFeature.CONFIRM, MiniAppFeature.VOLUME, MiniAppFeature.BATTERY,
            MiniAppFeature.OPEN, MiniAppFeature.PRINT, MiniAppFeature.PIP, MiniAppFeature.CAST,
        )

        /** Notifications that may ask for a full-screen alert as well. */
        private val TAKES_FULL_SCREEN = setOf(MiniAppFeature.NOTIFY, MiniAppFeature.REMIND)

        /** Android's permissions for a feature. One of them is enough: Android's own question offers only the approximate location too. */
        private val ANDROID = mapOf(
            MiniAppFeature.CAMERA to listOf(Manifest.permission.CAMERA),
            MiniAppFeature.MICROPHONE to listOf(Manifest.permission.RECORD_AUDIO),
            MiniAppFeature.LISTEN to listOf(Manifest.permission.RECORD_AUDIO),
            MiniAppFeature.LOCATION to listOf(Manifest.permission.ACCESS_COARSE_LOCATION),
            MiniAppFeature.PRECISE_LOCATION to listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            MiniAppFeature.NOTIFY to listOf(Manifest.permission.POST_NOTIFICATIONS),
            MiniAppFeature.REMIND to listOf(Manifest.permission.POST_NOTIFICATIONS),
            MiniAppFeature.BACKGROUND to listOf(Manifest.permission.POST_NOTIFICATIONS),
            MiniAppFeature.FOREGROUND to listOf(Manifest.permission.POST_NOTIFICATIONS),
        )

        /** A feature's switch in Android's own settings, when it has one. */
        private fun special(feature: MiniAppFeature): Special? = when (feature) {
            MiniAppFeature.FULL_SCREEN -> Special(
                allowed = { context -> MiniAppAccess.fullScreen(context) },
                why = { tr("Allow Conduit to show full-screen alerts in Settings, then try again.") },
                open = { context ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    }
                },
            )
            MiniAppFeature.OVERLAY -> Special(
                allowed = { context -> MiniAppOverlay.allowed(context) },
                why = { tr("Allow Conduit to draw over other apps in Settings, then try again.") },
                open = { context ->
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                },
            )
            MiniAppFeature.READ_NOTIFICATIONS, MiniAppFeature.MEDIA -> Special(
                allowed = { context -> MiniAppAccess.listenerEnabled(context) },
                why = { tr("Allow Conduit to read notifications in Settings, then try again.") },
                open = { Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
            )
            MiniAppFeature.DND -> Special(
                allowed = { context -> MiniAppAccess.dndAllowed(context) },
                why = { tr("Allow Conduit to change Do Not Disturb in Settings, then try again.") },
                open = { Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) },
            )
            else -> null
        }

        /** What `hermes.device` can't offer on this phone. */
        fun lacking(activity: Activity): Set<MiniAppFeature> = buildSet {
            val manager = activity.packageManager
            if (!manager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) add(MiniAppFeature.SCAN)
            if (!manager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) add(MiniAppFeature.TORCH)
            if (!manager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) || !MiniAppSpeech.available(activity)) {
                add(MiniAppFeature.LISTEN)
            }
            val keyguard = activity.getSystemService(KeyguardManager::class.java)
            if (keyguard == null || !keyguard.isDeviceSecure) add(MiniAppFeature.CONFIRM)
        }

        /** Why this phone can't do [feature], or null when it can. */
        internal fun missing(activity: Activity, feature: MiniAppFeature): String? = when (feature) {
            MiniAppFeature.SCAN -> tr("This phone has no camera")
            MiniAppFeature.TORCH -> tr("This phone has no flashlight")
            MiniAppFeature.LISTEN ->
                if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) tr("This phone has no microphone")
                else tr("This phone can't turn speech into text")
            MiniAppFeature.CONFIRM -> tr("Set a screen lock on this phone first")
            else -> null
        }

        /** [at] as the web's GeolocationPosition. Without [precise], as rough as the area Conduit shares with Hermes. */
        internal fun position(at: Location, precise: Boolean): JSONObject {
            fun place(degrees: Double) = if (precise) degrees else LocationPrecisionRules.rounded(degrees, 2)
            fun detail(known: Boolean, value: Number): Any = if (precise && known) value else JSONObject.NULL
            val accuracy = at.accuracy.toDouble()
            val coords = JSONObject()
                .put("latitude", place(at.latitude))
                .put("longitude", place(at.longitude))
                .put("accuracy", if (precise) accuracy else maxOf(accuracy, LocationPrecisionRules.AREA_MINIMUM_ACCURACY))
                .put("altitude", detail(at.hasAltitude(), at.altitude))
                .put("altitudeAccuracy", detail(at.hasVerticalAccuracy(), at.verticalAccuracyMeters))
                .put("heading", detail(at.hasBearing(), at.bearing))
                .put("speed", detail(at.hasSpeed(), at.speed))
            return JSONObject().put("coords", coords).put("timestamp", at.time)
        }
    }
}
