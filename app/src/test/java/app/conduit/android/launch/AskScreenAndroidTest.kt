package app.conduit.android.launch

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.WindowManager
import app.conduit.android.MainActivity
import app.conduit.android.R
import app.conduit.android.data.AppStrings
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentKind
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.StageResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayInputStream
import java.io.File
import java.lang.reflect.Proxy
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AskScreenAndroidTest {

    private val app get() = RuntimeEnvironment.getApplication()
    private val sampleAttachment = Attachment("id", "screenshot.png", "file:///tmp/screenshot.png", "image/png", AttachmentKind.Image)
    private fun buildTile() = Robolectric.buildService(AskScreenTileService::class.java).create().get()
    private fun resolveActivity(intent: Intent) = app.packageManager
        .queryIntentActivities(intent.setPackage(app.packageName), ResolveInfoFlags.of(0))
        .firstOrNull { it.activityInfo?.name == ScreenCaptureActivity::class.java.name }?.activityInfo

    @Before
    @After
    fun resetHooks() {
        AppStrings.resolver = null
        ScreenCaptureActivity.signedInOverride = null
        ScreenCaptureActivity.stageContentUriOverride = null
        ScreenCaptureService.clearHandoffStateForTest()
    }

    @Test
    fun manifestDeclaresMediaProjectionPermissionAndComponents() {
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet().orEmpty()
        assertTrue("FOREGROUND_SERVICE_MEDIA_PROJECTION required", "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" in permissions)

        val tileInfo = app.packageManager.queryIntentServices(Intent(TileService.ACTION_QS_TILE).setPackage(app.packageName), ResolveInfoFlags.of(0))
            .firstOrNull { it.serviceInfo?.name == AskScreenTileService::class.java.name }?.serviceInfo
        assertNotNull("AskScreenTileService must match QS_TILE", tileInfo)
        assertTrue("AskScreenTileService must be exported", tileInfo!!.exported)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", tileInfo.permission)
        assertEquals(R.drawable.ic_qs_ask_screen, tileInfo.icon)
        assertEquals(R.string.tile_ask_screen_label, tileInfo.labelRes)

        val serviceInfo = app.packageManager.getServiceInfo(ComponentName(app, ScreenCaptureService::class.java), 0)
        assertFalse("ScreenCaptureService must not be exported", serviceInfo.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, serviceInfo.foregroundServiceType)

        val plainResolved = resolveActivity(Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN))
        assertNotNull("ScreenCaptureActivity must resolve plain ASK_ABOUT_SCREEN", plainResolved)
        assertTrue("ScreenCaptureActivity must be exported", plainResolved!!.exported)
        assertEquals("ScreenCaptureActivity must use translucent theme, not NoDisplay", R.style.Theme_Conduit_Translucent, plainResolved.theme)
        assertNotNull("ScreenCaptureActivity must resolve image/* ASK_ABOUT_SCREEN", resolveActivity(Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).setType("image/png")))
    }

    @Test
    fun tileOnStartListeningConfiguresLabelSubtitleAndInactiveState() {
        val service = buildTile()
        val appName = app.getString(R.string.app_name)
        service.onStartListening()
        val tile = service.qsTile!!
        assertEquals(Tile.STATE_INACTIVE, tile.state)
        assertEquals("Ask about screen", tile.label.toString())
        assertEquals(appName, tile.subtitle.toString())
        assertEquals("$appName, Ask about screen", tile.contentDescription.toString())

        AppStrings.resolver = { if (it == "Ask about screen") "询问屏幕内容" else null }
        service.onStartListening()
        assertEquals("询问屏幕内容", tile.label.toString())
        assertEquals("$appName, 询问屏幕内容", tile.contentDescription.toString())
    }

    @Test
    fun tileOnClickLaunchesTrustedScreenCaptureWithImmutablePendingIntentOnApi34Plus() {
        val service = buildTile()
        val launches = mutableListOf<PendingIntent>()
        val iqs = Class.forName("android.service.quicksettings.IQSService")
        val proxy = Proxy.newProxyInstance(iqs.classLoader, arrayOf(iqs)) { _, method, args ->
            if (method.name == "startActivity") (args?.getOrNull(1) as? PendingIntent)?.let(launches::add)
            null
        }
        TileService::class.java.getDeclaredField("mService").apply { isAccessible = true }.set(service, proxy)

        service.onClick()

        assertEquals(1, launches.size)
        val pi = shadowOf(launches[0])
        assertTrue(pi.isImmutable)
        assertEquals(PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, pi.flags)
        assertTrustedCaptureIntent(pi.savedIntent)
    }

    @Test
    fun tileOnClickLaunchesTrustedScreenCaptureWithIntentBeforeApi34() {
        buildTile().apply { sdkInt = android.os.Build.VERSION_CODES.TIRAMISU }.onClick()
        val started = shadowOf(app).nextStartedActivity
        assertNotNull("onClick must start ScreenCaptureActivity on API 26-33", started)
        assertTrustedCaptureIntent(started)
    }

    @Test
    fun externalCallerWithUriCannotAutoSubmitOpenMicOrSwitchProfiles() {
        val contentUri = Uri.parse("content://com.example.provider/screenshots/1.png")
        val external = Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).apply {
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(AskScreenIntent.EXTRA_QUESTION, "Summarize this now")
            putExtra(AskScreenIntent.EXTRA_START_WITH, AskScreenIntent.START_VOICE)
            putExtra(AskScreenIntent.EXTRA_PROFILE, "work")
            putExtra(AskScreenIntent.EXTRA_CHAT, AskScreenIntent.CHAT_NEW)
        }

        val parsed = AskScreenIntent.parse(external)
        assertFalse("External caller must not be trusted", parsed.trustedInternal)
        assertEquals(contentUri, parsed.imageUri)
        assertFalse(parsed.rejectedUri)
        assertEquals("Summarize this now", parsed.question)
        assertFalse("External caller must never silently open mic", parsed.preferVoice)
        assertTrue(parsed.startsNewChat)

        val request = ScreenCaptureService.buildRequest(
            sampleAttachment,
            ScreenCaptureService.CaptureOptions(parsed.preferVoice, parsed.startsNewChat, parsed.question, untrustedExternal = true),
            dashboardId = "dash-1",
            nowMs = 1_000L,
        )
        assertTrue(request.untrustedExternal)
        assertEquals(ScreenQuestionStart.KEYBOARD, request.startWith)
        assertNull("External caller must never switch profiles", request.profile)
        assertFalse("External caller must never auto-submit", ScreenQuestionPolicy.shouldAutoSendQuestion(request, resumingParked = false, chatBusy = false, isSlashCommand = false))
        assertFalse("External caller must never start voice", ScreenQuestionPolicy.shouldStartVoice(request, resumingParked = false, chatBusy = false, voiceActive = false, hasActiveCall = false))

        val serviceIntent = ScreenCaptureService.startIntent(app, Activity.RESULT_OK, Intent(), parsed)
        assertTrue(serviceIntent.getBooleanExtra(ScreenCaptureService.EXTRA_UNTRUSTED_EXTERNAL, false))
        assertFalse(serviceIntent.getBooleanExtra(ScreenCaptureService.EXTRA_PREFER_VOICE, true))
    }

    @Test
    fun externalCallerWithoutUriStillCannotOpenMicOrSwitchProfiles() {
        val externalCapture = Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).apply {
            putExtra(AskScreenIntent.EXTRA_QUESTION, "Auto send me")
            putExtra(AskScreenIntent.EXTRA_START_WITH, AskScreenIntent.START_VOICE)
            putExtra(AskScreenIntent.EXTRA_PROFILE, "admin")
        }

        val parsed = AskScreenIntent.parse(externalCapture)
        assertFalse(parsed.trustedInternal)
        assertNull(parsed.imageUri)
        assertFalse(parsed.rejectedUri)
        assertFalse("Untrusted external caller cannot auto-open mic", parsed.preferVoice)

        val request = ScreenCaptureService.buildRequest(
            sampleAttachment,
            ScreenCaptureService.CaptureOptions(parsed.preferVoice, parsed.startsNewChat, parsed.question, untrustedExternal = !parsed.trustedInternal),
            dashboardId = "dash-1",
            nowMs = 1_000L,
        )
        assertNull("Untrusted external caller cannot switch profiles", request.profile)
        assertFalse(ScreenQuestionPolicy.shouldAutoSendQuestion(request, resumingParked = false, chatBusy = false, isSlashCommand = false))
        assertFalse(ScreenQuestionPolicy.shouldStartVoice(request, resumingParked = false, chatBusy = false, voiceActive = false, hasActiveCall = false))
    }

    @Test
    fun externalCallerUriCanComeFromClipDataAndRejectsFileScheme() {
        val clipUri = Uri.parse("content://com.example.provider/clip/2.png")
        val parsedClip = AskScreenIntent.parse(Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).apply {
            clipData = ClipData.newRawUri("screenshot", clipUri)
        })
        assertEquals(clipUri, parsedClip.imageUri)
        assertFalse(parsedClip.rejectedUri)

        val parsedFile = AskScreenIntent.parse(Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).putExtra(
            Intent.EXTRA_STREAM,
            Uri.parse("file:///data/data/app.conduit.android/shared_prefs/secret.xml"),
        ))
        assertNull("Non-content URI must be rejected", parsedFile.imageUri)
        assertTrue("Non-content URI must flag rejectedUri", parsedFile.rejectedUri)

        val dataUri = Uri.parse("content://com.example.provider/data/3.png")
        val parsedData = AskScreenIntent.parse(Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN, dataUri))
        assertEquals(dataUri, parsedData.imageUri)
        assertFalse(parsedData.rejectedUri)

        val parsedHttp = AskScreenIntent.parse(Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN, Uri.parse("https://example.com/a.png")))
        assertNull("https:// URI must be rejected", parsedHttp.imageUri)
        assertTrue(parsedHttp.rejectedUri)
    }

    @Test
    fun forgedInternalTokenIsUntrustedAndLongQuestionIsTruncated() {
        val forged = Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).apply {
            putExtra("app.conduit.android.internal.capture_token", "forged-token")
            putExtra(AskScreenIntent.EXTRA_START_WITH, AskScreenIntent.START_VOICE)
            putExtra(AskScreenIntent.EXTRA_QUESTION, "q".repeat(AskScreenIntent.MAX_QUESTION_CHARS + 250))
        }
        val parsed = AskScreenIntent.parse(forged)
        assertFalse("Forged token must never be trusted", parsed.trustedInternal)
        assertFalse(parsed.preferVoice)
        assertEquals(AskScreenIntent.MAX_QUESTION_CHARS, parsed.question?.length)
    }

    @Test
    fun trustedInternalCaptureDefaultsToVoiceAndHonorsKeyboardOverride() {
        val parsedDefault = AskScreenIntent.parse(AskScreenIntent.captureIntent(app))
        assertTrue(parsedDefault.trustedInternal)
        assertTrue("Trusted tile capture defaults to voice", parsedDefault.preferVoice)
        assertFalse(parsedDefault.startsNewChat)
        assertNull(parsedDefault.imageUri)

        val voiceRequest = ScreenCaptureService.buildRequest(
            sampleAttachment,
            ScreenCaptureService.CaptureOptions(parsedDefault.preferVoice, parsedDefault.startsNewChat, parsedDefault.question, untrustedExternal = false),
            dashboardId = "dash-1",
            nowMs = 1_000L,
        )
        assertEquals(ScreenQuestionStart.VOICE, voiceRequest.startWith)
        assertTrue(ScreenQuestionPolicy.shouldStartVoice(voiceRequest, resumingParked = false, chatBusy = false, voiceActive = false, hasActiveCall = false))

        val serviceIntent = ScreenCaptureService.startIntent(app, Activity.RESULT_OK, Intent(), parsedDefault)
        assertFalse(serviceIntent.getBooleanExtra(ScreenCaptureService.EXTRA_UNTRUSTED_EXTERNAL, true))
        assertTrue(serviceIntent.getBooleanExtra(ScreenCaptureService.EXTRA_PREFER_VOICE, false))

        val parsedKeyboard = AskScreenIntent.parse(AskScreenIntent.captureIntent(app, startsNewChat = true, startWith = AskScreenIntent.START_KEYBOARD))
        assertTrue(parsedKeyboard.trustedInternal)
        assertFalse(parsedKeyboard.preferVoice)
        assertTrue(parsedKeyboard.startsNewChat)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stageContentUriStagesValidPngAndRejectsNonImages() {
        val pngBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=",
        )
        val goodUri = Uri.parse("content://test.provider/good.png")
        val badUri = Uri.parse("content://test.provider/not-an-image.txt")
        shadowOf(app.contentResolver).registerInputStream(goodUri, ByteArrayInputStream(pngBytes))
        shadowOf(app.contentResolver).registerInputStream(badUri, ByteArrayInputStream("hello world".toByteArray()))

        val staged = AskScreenIntent.stageContentUri(app, goodUri)
        assertTrue("Valid PNG content URI must stage cleanly (got $staged)", staged is StageResult.Staged)
        val attachment = (staged as StageResult.Staged).attachment
        assertEquals("image/png", attachment.mimeType)
        AttachmentStaging.delete(attachment)

        assertTrue("Non-image content URI must fail staging", AskScreenIntent.stageContentUri(app, badUri) is StageResult.Failed)

        // Android skips a user id before the authority, so "0@" names the same provider.
        for (userId in listOf("", "0@")) {
            val ownProviderUri = Uri.parse("content://$userId${app.packageName}.fileprovider/attachments/private.png")
            shadowOf(app.contentResolver).registerInputStream(ownProviderUri, ByteArrayInputStream(pngBytes))
            assertTrue("$ownProviderUri must be rejected", AskScreenIntent.stageContentUri(app, ownProviderUri) is StageResult.Failed)
        }

        val oversizedUri = Uri.parse("content://test.provider/huge.png")
        val oversized = ByteArray(8 * 1024 * 1024 + 1).also { pngBytes.copyInto(it) }
        shadowOf(app.contentResolver).registerInputStream(oversizedUri, ByteArrayInputStream(oversized))
        assertTrue(
            "Oversized content URI must return TooLarge",
            AskScreenIntent.stageContentUri(app, oversizedUri, limitMegabytes = 8) is StageResult.TooLarge,
        )
    }

    @Test
    fun screenCaptureActivityFailsClosedWhenSignedOutOrGivenFileUri() {
        ScreenCaptureActivity.signedInOverride = false
        val signedOut = Robolectric.buildActivity(ScreenCaptureActivity::class.java, AskScreenIntent.captureIntent(app)).create().get()
        assertTrue("Signed-out launch must finish immediately", signedOut.isFinishing)
        assertNull(shadowOf(app).nextStartedService)

        ScreenCaptureActivity.signedInOverride = true
        val fileIntent = Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///etc/hosts"))
        val rejected = Robolectric.buildActivity(ScreenCaptureActivity::class.java, fileIntent).create().get()
        assertTrue("Rejected file:// URI must finish immediately", rejected.isFinishing)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun consentAsksForTheWholeScreenAndNotForOneApp() {
        ScreenCaptureActivity.signedInOverride = true
        val activity = Robolectric.buildActivity(ScreenCaptureActivity::class.java, AskScreenIntent.captureIntent(app)).create().get()
        val wholeScreen = app.getSystemService(MediaProjectionManager::class.java)
            .createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        val key = wholeScreen.extras!!.keySet().single()

        val asked = shadowOf(activity).nextStartedActivity
        assertEquals(
            wholeScreen.getParcelableExtra(key, MediaProjectionConfig::class.java),
            asked.getParcelableExtra(key, MediaProjectionConfig::class.java),
        )
    }

    @Test
    fun screenCaptureActivityDoesNotReLaunchConsentOnRecreation() {
        ScreenCaptureActivity.signedInOverride = true
        val saved = Bundle().apply { putBoolean("consent_launched", true) }
        val recreated = Robolectric.buildActivity(ScreenCaptureActivity::class.java, AskScreenIntent.captureIntent(app))
            .create(saved)
            .get()
        assertFalse(recreated.isFinishing)
        assertNull("Recreated consent activity must not launch a duplicate consent intent", shadowOf(app).nextStartedActivity)
    }

    @Test
    fun screenCaptureActivityConfiguresMinimalWindowAndLaunchesMainFromForegroundOnCompletion() {
        ScreenCaptureActivity.signedInOverride = true
        val saved = Bundle().apply {
            putBoolean("consent_launched", true)
            putString("awaiting_capture_id", "cap-123")
        }
        val controller = Robolectric.buildActivity(ScreenCaptureActivity::class.java, AskScreenIntent.captureIntent(app))
            .create(saved)
            .start()
            .resume()
        val activity = controller.get()

        val attrs = activity.window.attributes
        assertEquals(1, attrs.width)
        assertEquals(1, attrs.height)
        assertTrue(attrs.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(attrs.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertFalse(activity.isFinishing)

        ScreenCaptureService.completeCapture(app, "cap-123", ready = true)
        shadowOf(Looper.getMainLooper()).idle()

        val launched = shadowOf(activity).nextStartedActivity
        assertNotNull("Foreground ScreenCaptureActivity must launch MainActivity directly", launched)
        assertEquals(ComponentName(app, MainActivity::class.java), launched.component)
        assertTrue("ScreenCaptureActivity must finish after handing off to MainActivity", activity.isFinishing)
    }

    @Test
    fun screenCaptureServicePostsClickableFallbackNotificationWhenActivityAbsentOrBackgrounded() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        ScreenCaptureService.completeCapture(app, "orphan-capture", ready = true)
        shadowOf(Looper.getMainLooper()).idle()

        val posted = shadowOf(manager).getNotification(ScreenCaptureService.FALLBACK_NOTIFICATION_ID)
        assertNotNull("Fallback notification must be posted when no foreground Activity claims handoff", posted)
        assertNotNull(posted!!.contentIntent)
        val pi = shadowOf(posted.contentIntent)
        assertTrue(pi.isImmutable)
        assertEquals(ComponentName(app, MainActivity::class.java), pi.savedIntent.component)

        // Backgrounded Activity (stopped before capture completes) must also fall back to notification.
        manager.cancel(ScreenCaptureService.FALLBACK_NOTIFICATION_ID)
        ScreenCaptureActivity.signedInOverride = true
        val saved = Bundle().apply {
            putBoolean("consent_launched", true)
            putString("awaiting_capture_id", "bg-capture")
        }
        val bgController = Robolectric.buildActivity(ScreenCaptureActivity::class.java, AskScreenIntent.captureIntent(app))
            .create(saved)
            .start()
            .resume()
            .pause()
            .stop()
        ScreenCaptureService.completeCapture(app, "bg-capture", ready = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Backgrounded ScreenCaptureActivity must finish", bgController.get().isFinishing)
        assertNull("Backgrounded ScreenCaptureActivity must not attempt BAL startActivity", shadowOf(bgController.get()).nextStartedActivity)
        assertNotNull("Backgrounded handoff must post clickable fallback notification", shadowOf(manager).getNotification(ScreenCaptureService.FALLBACK_NOTIFICATION_ID))

        // Failed capture finishes waiting Activity without launching MainActivity or posting fallback notification.
        manager.cancel(ScreenCaptureService.FALLBACK_NOTIFICATION_ID)
        val failSaved = Bundle().apply {
            putBoolean("consent_launched", true)
            putString("awaiting_capture_id", "fail-capture")
        }
        val failController = Robolectric.buildActivity(ScreenCaptureActivity::class.java, AskScreenIntent.captureIntent(app))
            .create(failSaved)
            .start()
            .resume()
        ScreenCaptureService.completeCapture(app, "fail-capture", ready = false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(failController.get().isFinishing)
        assertNull(shadowOf(failController.get()).nextStartedActivity)
        assertNull(shadowOf(manager).getNotification(ScreenCaptureService.FALLBACK_NOTIFICATION_ID))
    }

    @Test
    fun screenCaptureActivityDeletesStagedFileWhenCancelledDuringContentUriStaging() {
        ScreenCaptureActivity.signedInOverride = true
        val tempStaged = File(app.cacheDir.apply { mkdirs() }, "cancel-leak-check.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val enteredIo = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        ScreenCaptureActivity.stageContentUriOverride = { _, _ ->
            enteredIo.countDown()
            allowFinish.await(5, TimeUnit.SECONDS)
            StageResult.Staged(Attachment("cancel-id", tempStaged.name, Uri.fromFile(tempStaged).toString(), "image/png", AttachmentKind.Image))
        }

        val intent = Intent(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN).putExtra(
            Intent.EXTRA_STREAM,
            Uri.parse("content://com.example.provider/slow.png"),
        )
        val controller = Robolectric.buildActivity(ScreenCaptureActivity::class.java, intent).create().start().resume()
        assertTrue("IO staging must start", enteredIo.await(5, TimeUnit.SECONDS))

        // Destroy the activity while IO staging is still in flight, then let IO return StageResult.Staged.
        controller.pause().stop().destroy()
        allowFinish.countDown()

        val deadline = System.currentTimeMillis() + 5_000L
        while (tempStaged.exists() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertFalse("Staged file must be deleted when Activity lifecycle cancels mid-IO", tempStaged.exists())
    }

    @Test
    fun screenCaptureServiceStopsCleanlyOnCanceledOrMissingConsent() {
        val controller = Robolectric.buildService(ScreenCaptureService::class.java).create()
        val startResult = controller.get().onStartCommand(Intent(app, ScreenCaptureService::class.java), 0, 1)
        assertEquals(android.app.Service.START_NOT_STICKY, startResult)
        assertTrue("Service must stop itself when consent result is missing", shadowOf(controller.get()).isStoppedBySelf)

        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("A capture that fails must say so", "Conduit couldn't take the screenshot. Try again.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun screenCaptureServiceEnsureChannelIsIdempotent() {
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNull(manager.getNotificationChannel(ScreenCaptureService.CHANNEL_SCREEN_CAPTURE))
        ScreenCaptureService.ensureChannel(app)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(ScreenCaptureService.CHANNEL_SCREEN_CAPTURE)?.importance)
        val count = shadowOf(manager).notificationChannels.size
        ScreenCaptureService.ensureChannel(app)
        assertEquals(count, shadowOf(manager).notificationChannels.size)
        assertNotNull(ScreenCaptureService.buildNotification(app))
    }

    private fun assertTrustedCaptureIntent(intent: Intent) {
        assertEquals(ComponentName(app, ScreenCaptureActivity::class.java), intent.component)
        assertEquals(AskScreenIntent.ACTION_ASK_ABOUT_SCREEN, intent.action)
        assertTrue("Tile intent must carry trusted internal token", AskScreenIntent.isTrustedInternal(intent))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
