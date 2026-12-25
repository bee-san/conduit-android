package app.conduit.android

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import app.conduit.android.assistant.*
import app.conduit.android.data.Credentials
import app.conduit.android.net.AuthMode
import app.conduit.android.update.*
import java.io.File
import java.security.Provider
import java.security.Security
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ConduitApp::class, instrumentedPackages = ["app.conduit.android.updateprompttest"])
class AssistantUpdatePromptTest {
    private val app get() = RuntimeEnvironment.getApplication() as ConduitApp
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        AssistantActivityTestHooks.reset()
        AssistantActivityTestHooks.keyguardLocked = false
        AssistantActivityTestHooks.signedIn = false
        AssistantActivityTestHooks.locked = false
        app.appLock.released()
        UpdateSettingsStore(app).setLastCheckedAtMillis(0L)
        UpdateCache.clearAll(app.cacheDir)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance().apply {
            shadowOf(this).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(this).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            shadowOf(this).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        server = MockWebServer().apply { start() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ConduitApp::class.java.getDeclaredField("appUpdater").apply {
            isAccessible = true
            set(app, newUpdater(app::canPromptForUpdates))
        }
    }

    @After fun tearDown() {
        AssistantActivityTestHooks.reset()
        app.appLock.released()
        UpdateCache.clearAll(app.cacheDir)
        scope.cancel()
        server.shutdown()
    }

    @Test fun hailingAssistantColdDoesNotCheckOrAllowPrompts() {
        withStarted(buildAssistant()) {
            assertFalse(app.canPromptForUpdates())
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun mainAllowsPromptsUntilAssistantOverlaysAndSkipsRotationRecheck() {
        server.enqueue(releaseResponse("v0.1.0"))
        withStarted(Robolectric.buildActivity(MainActivity::class.java)) { main ->
            assertTrue(app.canPromptForUpdates())
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

            main.pause()
            withStarted(buildAssistant()) {
                assertFalse(app.canPromptForUpdates())
                main.resume() // Multi-window with both resumed still blocks prompts.
                assertFalse(app.canPromptForUpdates())
                main.pause()
            }
            main.resume().also { idle() }
            assertTrue(app.canPromptForUpdates())

            // Wait for checkJob to finish so its write cannot overwrite the reset timestamp or hit the active-job guard.
            joinCheckJob()
            assertTrue(app.appUpdater.state.value is UpdateState.UpToDate)
            UpdateSettingsStore(app).setLastCheckedAtMillis(0L)
            main.configurationChange(Configuration(main.get().resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
            })
            idle()
            assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
            joinCheckJob()
            assertTrue(app.canPromptForUpdates())
            assertEquals(1, server.requestCount)
            assertEquals(0L, UpdateSettingsStore(app).lastCheckedAtMillis())
        }
    }

    @Test fun openingMainFromAssistantAllowsPromptsAndChecks() {
        server.enqueue(releaseResponse("v0.1.0"))
        val assistant = buildAssistant().create().start().resume().also { idle() }
        assertFalse(app.canPromptForUpdates())
        assertEquals(0, server.requestCount)
        assistant.pause()
        withStarted(Robolectric.buildActivity(MainActivity::class.java)) {
            assistant.stop().destroy()
            idle()
            assertTrue(app.canPromptForUpdates())
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        }
    }

    @Test fun appLockBlocksChecksAndPromptsInMainAndAssistant() {
        app.appLock.lockIfNeeded(Credentials("https://example.com", AuthMode.Token("tok"), "default", requireBiometric = true))
        withStarted(Robolectric.buildActivity(MainActivity::class.java)) {
            assertFalse(app.canPromptForUpdates())
            assertEquals(0, server.requestCount)
        }
        withStarted(buildAssistant()) {
            app.appLock.unlocked()
            idle()
            assertFalse(app.canPromptForUpdates())
            assertEquals(0, server.requestCount)
        }
    }

    @Test @Config(sdk = [32])
    fun cachedUpdateNotifiesWhenAwayAndPromptsInMainApp() {
        val foreground = AtomicBoolean(false)
        val notifier = RecordingNotifier()
        val apk = File(UpdateCache.updatesDir(app.cacheDir).apply { mkdirs() }, UpdateCache.apkFileName(SemanticVersion(0, 2, 0)))
        apk.writeBytes(byteArrayOf(1, 2, 3, 4))
        shadowOf(app.packageManager).setPackageArchiveInfo(apk.absolutePath, PackageInfo().apply {
            packageName = app.packageName; longVersionCode = 999L
        })
        val controller = newUpdater(foreground::get, notifier)
        try {
            server.enqueue(releaseResponse("v0.2.0"))
            controller.checkForUpdates(manual = false)
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            // _state flips to ReadyToInstall just before showReadyToInstall runs on the coroutine thread.
            waitFor { controller.state.value is UpdateState.ReadyToInstall && notifier.readyCount == 1 }
            assertEquals(0, notifier.cancelCount)

            foreground.set(true)
            server.enqueue(releaseResponse("v0.2.0"))
            controller.checkForUpdates(manual = false)
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            waitFor { controller.state.value is UpdateState.NeedsInstallPermission && notifier.cancelCount == 1 }
        } finally { apk.delete() }
    }

    private fun buildAssistant() = Robolectric.buildActivity(
        AssistantActivity::class.java,
        Intent(app, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST),
    )

    private fun <T : Activity> withStarted(ctrl: ActivityController<T>, block: (ActivityController<T>) -> Unit) {
        ctrl.create().start().resume().also { idle() }
        try { block(ctrl) } finally { ctrl.pause().stop().destroy() }
    }

    private fun newUpdater(foreground: () -> Boolean, notifier: UpdateNotificationSink = RecordingNotifier()) = AppUpdateController(
        app, scope, "0.1.0", notifier = notifier, isAppInForeground = foreground,
        client = GitHubReleaseClient(OkHttpClient(), "Hermes-Conduit-Android/conduit-android", server.url("/").toString(), "Conduit-Android/0.1.0", enforceGitHubHosts = false),
    )

    private fun releaseResponse(tag: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
        .setBody("""{"tag_name":"$tag","name":"$tag","body":"Notes","html_url":"https://github.com/Hermes-Conduit-Android/conduit-android/releases/tag/$tag","draft":false,"prerelease":false,"assets":[{"name":"conduit-android-$tag.apk","browser_download_url":"${server.url("/download/conduit-android-$tag.apk")}","size":4}]}""")

    private fun joinCheckJob() = runBlocking {
        val job = AppUpdateController::class.java.getDeclaredField("checkJob").apply { isAccessible = true }.get(app.appUpdater) as? Job
        job?.join()
    }

    private fun waitFor(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000L
        while (!predicate() && System.currentTimeMillis() < deadline) { idle(); Thread.sleep(10) }
        assertTrue("Timed out waiting for update state", predicate())
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private class RecordingNotifier : UpdateNotificationSink {
        @Volatile var readyCount = 0
        @Volatile var cancelCount = 0
        override fun showProgress(release: AppRelease, bytesDownloaded: Long, totalBytes: Long) = Unit
        override fun showReadyToInstall(release: AppRelease, apkFile: File) { readyCount++ }
        override fun cancel() { cancelCount++ }
    }

    companion object {
        @JvmStatic @BeforeClass fun addKeystore() {
            Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "Keys in memory") {
                init { put("KeyStore.AndroidKeyStore", FakeKeyStoreSpi::class.java.name); put("KeyGenerator.AES", FakeAesSpi::class.java.name) }
            })
        }
        @JvmStatic @AfterClass fun removeKeystore() { Security.removeProvider("AndroidKeyStore") }
    }
}
