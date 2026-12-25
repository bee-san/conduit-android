package app.conduit.android.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.PageStore
import app.conduit.android.data.PagesApi
import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterSnapshot
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
class PagesUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<String>()
    private val answers = mutableMapOf<String, MockResponse>()
    /** Holds back the answer to the second read of version 2, the viewer's own, until it is counted down. */
    private var secondRead = CountDownLatch(0)
    private lateinit var api: PagesApi
    private val stores = suspend { listOf(PageStore(api)) }

    private val meta = """{"id":"habit-1a2b3c","title":"Habit tracker","description":"Daily","updated_at":1,"current":2}"""

    @Before fun setUp() {
        // FileProvider remembers its folders for the process, but each Robolectric test has its own cache folder.
        val roots = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (roots.get(null) as MutableMap<*, *>).clear()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = "${request.method} ${request.path!!.removePrefix(PagesApi.PATH)}"
                requests += call
                if (call.endsWith("/html?v=2") && reads(2) == 2) secondRead.await(30, TimeUnit.SECONDS)
                return answers[call] ?: MockResponse().setResponseCode(404).setBody("{}")
            }
        }
        server.start()
        api = PagesApi(DashboardHttp(server.url("/").toString(), AuthMode.Token("t"), OkHttpClient())) { emptyList() }
    }

    @After fun tearDown() {
        secondRead.countDown()
        server.shutdown()
    }

    private fun waitFor(text: String) = composeRule.waitUntil(10_000) {
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun `a page is deleted only after a yes`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""")
        answers["DELETE /habit-1a2b3c"] = MockResponse().setBody("{}")
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("Habit tracker")
        composeRule.onNodeWithContentDescription("Delete").performClick()
        waitFor("Hermes removes the page")
        assertTrue(requests.none { it.startsWith("DELETE") })
        composeRule.onNodeWithText("Delete").performClick()
        waitFor("No Live Pages Yet")
        assertTrue("DELETE /habit-1a2b3c" in requests)
    }

    @Test fun `an older version opens from the page's versions`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[${meta.dropLast(1)},"version_count":2}]}""")
        answers["GET /habit-1a2b3c"] = MockResponse()
            .setBody("""{"page":${meta.dropLast(1)},"versions":[{"n":1,"created_at":1},{"n":2,"created_at":2}]}}""")
        answers["GET /habit-1a2b3c/html?v=1"] = MockResponse().setBody("<h1>Old</h1>")
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("Habit tracker")
        composeRule.onNodeWithContentDescription("Version").performClick()
        waitFor("Version 1")
        composeRule.onNodeWithText("Version 1", substring = true).performClick()
        waitFor("Version 1, read-only")
        assertTrue("GET /habit-1a2b3c/html?v=1" in requests)
    }

    /** The list's page with two versions, opened full screen. */
    private fun openHabits() {
        val versions = """"versions":[{"n":1,"created_at":1},{"n":2,"created_at":2}]"""
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""")
        answers["GET /habit-1a2b3c"] = MockResponse().setBody("""{"page":${meta.dropLast(1)},$versions}}""")
        answers["GET /habit-1a2b3c/html?v=2"] = MockResponse().setBody("<h1>New</h1>")
        answers["GET /habit-1a2b3c/html?v=1"] = MockResponse().setBody("<h1>Old</h1>")
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("Habit tracker")
        composeRule.onNodeWithText("Habit tracker").performClick()
        waitFor("Done")
    }

    private fun more(action: String) {
        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.onNodeWithText(action).performClick()
    }

    @Test fun `the viewer switches versions, and the newest can be changed again`() {
        openHabits()
        composeRule.onNodeWithContentDescription("Version").performClick()
        composeRule.onNodeWithText("Version 1", substring = true).performClick()
        waitFor("Version 1, read-only")
        composeRule.onNodeWithContentDescription("Version").performClick()
        composeRule.onNodeWithText("Version 2 · Current").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("read-only", substring = true).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun `a failed reload keeps the page, and a page gone from the host doesn't`() {
        openHabits()
        answers["GET /habit-1a2b3c"] = MockResponse().setResponseCode(500).setBody("{}")
        more("Reload")
        waitFor("Showing the previous copy")
        answers["GET /habit-1a2b3c"] = MockResponse().setResponseCode(404).setBody("{}")
        composeRule.onNodeWithText("Try Again").performClick()
        waitFor("no longer on the host")
        composeRule.onAllNodesWithText("previous copy", substring = true).assertCountEquals(0)
    }

    @Test fun `the viewer shares the page as an HTML file`() {
        openHabits()
        more("Share")
        composeRule.waitForIdle()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val send = shadowOf(app).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("text/html", send.type)
        val name = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!.lastPathSegment!!
        assertTrue(name, name.endsWith("Habit tracker.html"))
        assertEquals("<h1>New</h1>", File(app.cacheDir, "shares/$name").readText())
    }

    @Test fun `a reply's page lists every page, and Back returns to it`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta,{"id":"trips-ccc","title":"Trips","current":1}]}""")
        answers["GET /habit-1a2b3c"] = MockResponse().setBody("""{"page":$meta}""")
        answers["GET /habit-1a2b3c/html?v=2"] = MockResponse().setBody("<h1>Hi</h1>")
        composeRule.setContent {
            CompositionLocalProvider(LocalPages provides api, LocalPageStores provides stores) {
                MarkdownContent("::page{id=\"habit-1a2b3c\"}")
            }
        }
        waitFor("Open")
        composeRule.onNodeWithText("Open").performClick()
        more("All Live Pages")
        waitFor("Trips")
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onAllNodesWithText("Trips").assertCountEquals(0)
        composeRule.onNodeWithText("Done").assertExists()
    }

    /** A reply whose line is [line], over a page with two versions. */
    private fun openReply(line: String): StateRestorationTester {
        answers["GET /habit-1a2b3c"] = MockResponse()
            .setBody("""{"page":${meta.dropLast(1)},"versions":[{"n":1,"created_at":1},{"n":2,"created_at":2}]}}""")
        answers["GET /habit-1a2b3c/html?v=2"] = MockResponse().setBody("<h1>Two</h1>")
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            CompositionLocalProvider(LocalPages provides api, LocalPageStores provides stores) { MarkdownContent(line) }
        }
        waitFor("Open")
        composeRule.onNodeWithText("Open").performClick()
        return restoration
    }

    private fun reads(version: Int) = requests.count { it == "GET /habit-1a2b3c/html?v=$version" }

    @Test fun `a page opened from a reply is read again, as Hermes may have published since`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""")
        openReply("::page{id=\"habit-1a2b3c\"}")
        composeRule.waitUntil(10_000) { reads(2) == 2 }
    }

    @Test fun `a version named by a reply is read again after the viewer read it as one to change`() {
        openReply("::page{id=\"habit-1a2b3c\" v=\"2\"}")
        composeRule.waitUntil(10_000) { reads(2) == 2 }
        waitFor("Version 2, read-only")
        composeRule.onNodeWithContentDescription("Version").performClick()
        composeRule.onNodeWithText("Version 2 · Current").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("read-only", substring = true).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitUntil(10_000) { reads(2) == 4 }
    }

    /** Taps [node] and lets the held read answer before the next frame, which is what cancels that read. */
    private fun tapAsTheReadAnswers(node: SemanticsNodeInteraction) {
        node.assertExists()
        composeRule.mainClock.autoAdvance = false
        node.performSemanticsAction(SemanticsActions.OnClick)
        secondRead.countDown()
        repeat(20) {
            Thread.sleep(50)
            composeRule.mainClock.scheduler.runCurrent()
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
    }

    @Test fun `a version picked just before an older read answers is still read`() {
        secondRead = CountDownLatch(1)
        openReply("::page{id=\"habit-1a2b3c\" v=\"2\"}")
        composeRule.waitUntil(10_000) { reads(2) == 2 }
        composeRule.onNodeWithContentDescription("Version").performClick()
        tapAsTheReadAnswers(composeRule.onNodeWithText("Version 2 · Current"))
        composeRule.waitUntil(10_000) { reads(2) == 3 }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("read-only", substring = true).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun `Done closes a reply's page although a read answers right after it`() {
        secondRead = CountDownLatch(1)
        openReply("::page{id=\"habit-1a2b3c\"}")
        composeRule.waitUntil(10_000) { reads(2) == 2 }
        tapAsTheReadAnswers(composeRule.onNodeWithText("Done"))
        composeRule.onNodeWithText("Done").assertDoesNotExist()
    }

    @Test fun `Done closes the list's page although a reload answers right after it`() {
        secondRead = CountDownLatch(1)
        openHabits()
        more("Reload")
        composeRule.waitUntil(10_000) { reads(2) == 2 }
        tapAsTheReadAnswers(composeRule.onNodeWithText("Done"))
        composeRule.onNodeWithText("Done").assertDoesNotExist()
    }

    @Test fun `All Live Pages doesn't come back by itself after the phone turns`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""")
        val restoration = openReply("::page{id=\"habit-1a2b3c\"}")
        more("All Live Pages")
        waitFor("Search Live Pages")
        restoration.emulateSavedInstanceStateRestore()
        waitFor("Open")
        composeRule.onNodeWithText("Open").performClick()
        waitFor("Done")
        composeRule.onNodeWithContentDescription("Refresh").assertDoesNotExist() // The list's own button, there before its rows.
    }

    @Test fun `the list is searched, and a bot's page names the bot`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta,{"id":"trips-ccc","title":"Trips","current":1}]}""")
        composeRule.setContent { PagesScreen({ listOf(PageStore(api, "furina", "Furina")) }, onBack = {}) }
        waitFor("Trips")
        composeRule.onAllNodesWithText("Furina · ", substring = true).assertCountEquals(2)
        composeRule.onNode(hasSetTextAction()).performTextInput("daily")
        composeRule.onNodeWithText("Trips").assertDoesNotExist()
        composeRule.onNodeWithText("Habit tracker").assertExists()
        composeRule.onNode(hasSetTextAction()).performTextInput(" nothing")
        composeRule.onNodeWithText("No Results").assertExists()
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        composeRule.onNodeWithText("Trips").assertExists()
    }

    @Test fun `a refresh sent before a delete doesn't put the page back, and a page gone already counts as deleted`() {
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""")
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("Habit tracker")
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""").setHeadersDelay(2, TimeUnit.SECONDS)
        composeRule.onNodeWithContentDescription("Refresh").performClick()
        composeRule.waitUntil(10_000) { requests.count { it == "GET " } == 2 }
        composeRule.onNodeWithContentDescription("Delete").performClick()
        composeRule.onNodeWithText("Delete").performClick() // 404: no longer there
        waitFor("No Live Pages Yet")
        Thread.sleep(2_500)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No Live Pages Yet").assertExists()
    }

    @Test fun `a page that can't be opened says so where it is seen, however far the list is scrolled`() {
        val rows = (1..30).joinToString(",") { """{"id":"page-$it","title":"Page $it","updated_at":${100 - it},"current":1}""" }
        answers["GET "] = MockResponse().setBody("""{"pages":[$rows]}""")
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("Page 1")
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Page 30"))
        composeRule.onNodeWithText("Page 30").performClick()
        waitFor("no longer on the host")
        composeRule.onNodeWithText("no longer on the host", substring = true).assertIsDisplayed()
    }

    @Test fun `a list that can't be read is tried again`() {
        answers["GET "] = MockResponse().setResponseCode(500).setBody("{}")
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("Live Pages couldn't load")
        answers["GET "] = MockResponse().setBody("""{"pages":[$meta]}""")
        composeRule.onNodeWithText("Try Again").performClick()
        waitFor("Habit tracker")
    }

    @Test fun `every bot's store is listed after the profile's own, and none is lost without a roster`() = runBlocking {
        val connection = object : ConduitConnection by FakeConnection() {
            var roster: BotRosterSnapshot? = BotRosterSnapshot(listOf(BotProfile("Default"), BotProfile("furina", displayName = "Furina")))
            override suspend fun botRoster() = roster ?: throw java.io.IOException("offline")
            override fun pagesApi(profile: String) = api
        }
        assertEquals(listOf("default" to null, "furina" to "Furina"), connection.pageStores("default").map { it.profile to it.label })
        connection.roster = null
        assertEquals(listOf("default"), connection.pageStores("default").map { it.profile })
    }

    @Test fun `a host without the route says to update the plugin`() {
        composeRule.setContent { PagesScreen(stores, onBack = {}) }
        waitFor("need a newer Conduit plugin")
    }

    @Test fun `a reply draws its page, and a deleted one can be tried again`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalPages provides api) { MarkdownContent("Here:\n\n::page{id=\"habit-1a2b3c\"}") }
        }
        waitFor("no longer on the host")
        answers["GET /habit-1a2b3c"] = MockResponse().setBody("""{"page":$meta}""")
        answers["GET /habit-1a2b3c/html?v=2"] = MockResponse().setBody("<h1>Hi</h1>")
        composeRule.onNodeWithText("no longer on the host", substring = true).performClick()
        waitFor("Habit tracker")
        composeRule.onNodeWithText("Open").assertExists()
    }
}
