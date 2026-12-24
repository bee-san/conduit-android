package app.conduit.android.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.PageStore
import app.conduit.android.data.PagesApi
import app.conduit.android.net.AuthMode
import app.conduit.android.net.DashboardHttp
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.BotRosterSnapshot
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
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
    private lateinit var api: PagesApi
    private val stores = suspend { listOf(PageStore(api)) }

    private val meta = """{"id":"habit-1a2b3c","title":"Habit tracker","description":"Daily","updated_at":1,"current":2}"""

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = "${request.method} ${request.path!!.removePrefix(PagesApi.PATH)}"
                requests += call
                return answers[call] ?: MockResponse().setResponseCode(404).setBody("{}")
            }
        }
        server.start()
        api = PagesApi(DashboardHttp(server.url("/").toString(), AuthMode.Token("t"), OkHttpClient())) { emptyList() }
    }

    @After fun tearDown() = server.shutdown()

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
