package app.conduit.android.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.conduit.android.data.*
import app.conduit.android.net.*
import app.conduit.android.ui.theme.*
import java.io.File
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class ZzPagesShotsTest {
    @get:Rule val rule = createComposeRule()
    private val server = MockWebServer()
    @Volatile private var broken = 0
    private val now = System.currentTimeMillis() / 1000

    private fun row(id: String, title: String, d: String, ago: Int, n: Int) =
        """{"id":"$id","title":"$title","description":"$d","updated_at":${now - ago},"current":$n,"version_count":$n"""

    private fun mount() {
        val tracker = row("habit-1a2b3c", "Habit tracker", "Tick off each day and see the streak", 4000, 3)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path!!
                if (broken != 0) return MockResponse().setResponseCode(broken).setBody("{}")
                val mine = "$tracker}," + row("trip-2b3c4d", "Autumn trip plan with every train, hotel and museum opening time", "", 90000, 1) + "}"
                val hers = row("budget-3c4d", "Monthly budget", "What is left in each category", 600, 12) + "}"
                return MockResponse().setBody(
                    when {
                        "/html" in p -> "<h1>Page</h1>"
                        "habit" in p -> """{"page":$tracker,"versions":[{"n":1,"created_at":${now - 900000},"note":"First version"},{"n":2,"created_at":${now - 90000}},{"n":3,"created_at":${now - 4000},"note":"Added a chart of the last four weeks"}]}}"""
                        "furina" in p -> """{"pages":[$hers]}"""
                        else -> """{"pages":[$mine]}"""
                    },
                )
            }
        }
        server.start()
        val http = DashboardHttp(server.url("/").toString(), AuthMode.Token("t"), OkHttpClient())
        val stores = listOf("default" to null, "furina" to "Furina").map { (p, l) -> PageStore(PagesApi(http) { listOf("profile" to p) }, p, l) }
        val read = suspend { stores }
        rule.setContent { ConduitTheme { PagesScreen(read, onBack = {}) } }
    }

    private fun waitFor(text: String) = rule.waitUntil(15_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.runOnUiThread {
            val views = WindowInspector.getGlobalWindowViews()
            val root = views.maxByOrNull { it.width * it.height }!!
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            views.forEach { v -> val p = IntArray(2); v.getLocationOnScreen(p); c.save(); c.translate(p[0].toFloat(), p[1].toFloat()); v.draw(c); c.restore() }
            File("build/shots").mkdirs()
            File("build/shots/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun walk(tag: String) {
        mount(); waitFor("Monthly budget"); shot("list-$tag")
        rule.onNodeWithText("Habit tracker").performClick(); waitFor("Done"); shot("viewer-$tag")
        rule.onAllNodesWithContentDescription("Version").onLast().performClick(); shot("versions-$tag")
        rule.onNodeWithText("Version 1").performClick(); waitFor("read-only")
        rule.onNodeWithContentDescription("More").performClick(); shot("more-$tag")
        broken = 500
        rule.onNodeWithText("Reload").performClick(); waitFor("previous copy"); shot("failed-$tag")
        broken = 404
        rule.onNodeWithText("Try Again").performClick(); waitFor("no longer"); shot("gone-$tag")
    }

    @Test fun dark() = walk("dark")
    @Test @Config(fontScale = 1.8f) fun large() = walk("large")
    @Test fun light() {
        AppearanceSettings.setPreference(org.robolectric.RuntimeEnvironment.getApplication(), ThemePreference.LIGHT); walk("light")
    }
    @Test fun search() {
        mount(); waitFor("Monthly budget")
        rule.onNode(hasSetTextAction()).performTextInput("zebra"); shot("noresults")
    }
    @Test fun unread() { broken = 500; mount(); waitFor("couldn't load"); shot("unread") }
    @After fun stop() = server.shutdown()
}
