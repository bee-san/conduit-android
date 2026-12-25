package app.conduit.android.ui

import android.app.Application
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.Credentials
import app.conduit.android.data.GroupRoomSession
import app.conduit.android.data.GroupsApi
import app.conduit.android.net.AuthMode
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The files bots send in a group room with `MEDIA:` tags. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h1200dp")
class GroupRoomFilesTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fake = FakeConnection().apply { saved = signedInTo("https://one.example") }
    private val downloads = mutableListOf<Pair<String, String?>>()
    private var polls = 0
    private var selectionMenuShown = false
    private var duringDownload: suspend () -> Unit = {}
    private var saveName: Any? = null

    private val connection = object : ConduitConnection by fake {
        override fun groupsApi() = GroupsApi { method, _ ->
            if (method == "groups.log") polls++
            Json.parseToJsonElement(ANSWERS.getValue(method))
        }
        override suspend fun downloadGatewayFile(path: String, destination: File, profile: String?): Boolean {
            downloads += path to profile
            duringDownload()
            destination.parentFile!!.mkdirs()
            destination.writeText("%PDF-1.7")
            return true
        }
    }

    private val picker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(code: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                saveName = input
            }
        }
    }

    private val toolbar = object : TextToolbar {
        override val status = TextToolbarStatus.Hidden
        override fun hide() = Unit
        override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
            selectionMenuShown = true
        }
    }

    @Before
    fun openRoom() {
        // FileProvider remembers its folders for the process, but each Robolectric test has its own cache folder.
        val roots = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (roots.get(null) as MutableMap<*, *>).clear()
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker, LocalTextToolbar provides toolbar) {
                GroupChatsScreen(connection, onBack = {}, initialRoomId = "r1")
            }
        }
        composeRule.waitForIdle()
    }

    private fun signedInTo(url: String) = Credentials(url, AuthMode.Token("secret"))

    @Test
    fun aTapOpensABotsPdfReadFromItsOwnProfile() {
        composeRule.onNodeWithText("Invoices all 3.pdf").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<Pair<String, String?>>("/opt/data/bills/Invoices all 3.pdf" to "ellie"), downloads)
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/pdf", intent.type)
    }

    @Test
    fun aLongPressSavesIt() {
        composeRule.onNodeWithText("Invoices all 3.pdf").performTouchInput {
            // On the file's name: a press in the middle of the card never starts a selection.
            longClick(Offset(width * 0.25f, height * 0.2f))
        }
        assertFalse("the bubble's text was selected too", selectionMenuShown)
        composeRule.onNodeWithText("Save to Files").performClick()
        composeRule.waitForIdle()
        assertEquals("Invoices all 3.pdf", saveName)
    }

    @Test
    fun aBotOnAnotherGatewayAndOneThatLeftKeepTheirTags() {
        composeRule.onNodeWithText("MEDIA:/srv/peer.pdf", substring = true).assertIsDisplayed()
        // Its id is the profile of a bot of ours.
        composeRule.onNodeWithText("MEDIA:/srv/twin.pdf", substring = true).assertIsDisplayed()
        composeRule.onNode(hasTextExactly("Twin")).assertIsDisplayed()
        composeRule.onNodeWithText("MEDIA:/srv/left.pdf", substring = true).assertIsDisplayed()
        // One that left, named like the profile of a bot still here.
        composeRule.onNodeWithText("MEDIA:/srv/vera.pdf", substring = true).assertIsDisplayed()
    }

    @Test
    fun nothingIsFetchedFromADashboardSwitchedToSince() {
        fake.saved = signedInTo("https://two.example")
        composeRule.onNodeWithText("Invoices all 3.pdf").performClick()
        composeRule.onNodeWithText("Couldn't open this file").assertIsDisplayed()
        assertEquals(emptyList<Any>(), downloads)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun aDashboardSwitchedToDuringADownloadOpensNothing() {
        duringDownload = { fake.saved = signedInTo("https://two.example") }
        composeRule.onNodeWithText("Invoices all 3.pdf").performClick()
        composeRule.onNodeWithText("Couldn't open this file").assertIsDisplayed()
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun aDownloadLastsThroughTheRoomsPolls() {
        val gate = CompletableDeferred<Unit>()
        duringDownload = { gate.await() }
        composeRule.onNodeWithText("Invoices all 3.pdf").performClick()
        val before = polls
        composeRule.mainClock.advanceTimeBy(3 * GroupRoomSession.POLL_INTERVAL_MS)
        assertTrue(polls > before)
        gate.complete(Unit)
        composeRule.waitForIdle()
        assertEquals("application/pdf", shadowOf(app).nextStartedActivity.type)
        assertEquals(1, downloads.size)
    }

    private companion object {
        const val ROOM = """{"room_id":"r1","name":"Bills","updated_at":2.0,"members":[
            {"member_id":"ellie","profile":"ellie","display_name":"Ellie"},
            {"member_id":"m2","profile":"mira","display_name":"Mira"},
            {"member_id":"m3","profile":"vera","display_name":"Vera"},
            {"member_id":"mira","profile":"other","display_name":"Twin","target":{"kind":"peer"}},
            {"member_id":"bo","profile":"bo","display_name":"Bo","target":{"kind":"peer"}}]}"""

        fun said(seq: Int, by: String, text: String) =
            """{"room_id":"r1","seq":$seq,"event_id":"e$seq","kind":"message.member",
                "actor":{"kind":"member","id":"$by"},"payload":{"text":"$text"},"created_at":1.5}"""

        val ANSWERS = mapOf(
            "groups.capabilities" to """{"protocol_version":2,"driver":true,"methods":["groups.list","groups.create",
                "groups.state","groups.send","groups.log","groups.disband"]}""",
            "groups.list" to """{"rooms":[$ROOM]}""",
            "groups.state" to """{"room":$ROOM}""",
            "groups.log" to """{"events":[
                ${said(1, "ellie", "All three in one PDF.\\n\\nMEDIA:/opt/data/bills/Invoices all 3.pdf")},
                ${said(2, "bo", "MEDIA:/srv/peer.pdf")},
                ${said(3, "mira", "MEDIA:/srv/twin.pdf")},
                ${said(4, "gone", "MEDIA:/srv/left.pdf")},
                ${said(5, "vera", "MEDIA:/srv/vera.pdf")}],"latest_seq":5,"has_more":false}""",
        )
    }
}
