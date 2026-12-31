package app.conduit.android.ui

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.conduit.android.data.PermissionAccessScreen
import app.conduit.android.data.PermissionSnapshot
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ThemePreference
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Throwaway render check for the Permissions page (not part of the PR). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZzPermissionsShotsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val outDir = File("build/shots").apply { mkdirs() }

    private class FakeProbe(private val snapshot: PermissionSnapshot) : PermissionProbe {
        override suspend fun snapshot() = snapshot
    }

    private val probe = FakeProbe(
        PermissionSnapshot(
            granted = setOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION),
            access = mapOf(PermissionAccessScreen.OVERLAY to true, PermissionAccessScreen.BATTERY to true),
            healthAllowed = false,
        ),
    )

    private fun capture(name: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        FileOutputStream(File(outDir, name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w360dp-h2300dp-xxhdpi")
    fun darkFullPage() {
        AppearanceSettings.setPreference(compose.activity, ThemePreference.DARK)
        compose.setContent { ConduitTheme { PermissionsSettingsScreen(onBack = {}, onOpenHealth = {}, probe = probe) } }
        capture("permissions-dark-full.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h900dp-xxhdpi")
    fun lightTop() {
        AppearanceSettings.setPreference(compose.activity, ThemePreference.LIGHT)
        compose.setContent { ConduitTheme { PermissionsSettingsScreen(onBack = {}, onOpenHealth = {}, probe = probe) } }
        capture("permissions-light-top.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h1700dp-xxhdpi", fontScale = 1.5f)
    fun darkLargeText() {
        AppearanceSettings.setPreference(compose.activity, ThemePreference.DARK)
        compose.setContent { ConduitTheme { PermissionsSettingsScreen(onBack = {}, onOpenHealth = {}, probe = probe) } }
        capture("permissions-dark-large.png")
    }
}
