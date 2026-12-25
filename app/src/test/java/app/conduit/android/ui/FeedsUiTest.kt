package app.conduit.android.ui

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.conduit.android.data.FakeFeedsHost
import app.conduit.android.data.Feed
import app.conduit.android.data.FeedLink
import app.conduit.android.data.FeedLists
import app.conduit.android.data.FeedOrder
import app.conduit.android.data.FeedOrders
import app.conduit.android.data.FeedRow
import app.conduit.android.data.FeedSeverity
import app.conduit.android.data.FeedSource
import app.conduit.android.data.FeedsState
import app.conduit.android.data.FeedsStore
import app.conduit.android.launch.SessionLinkBus
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.voice.ReadAloudController
import app.conduit.android.voice.ReadAloudControllerTest
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The Inbox feed pages over an in-memory host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1400dp")
class FeedsUiTest {
    @get:Rule val compose = createComposeRule()

    private val host = FakeFeedsHost()
    private val scope = MainScope()
    private var dashboard: String? = "home"
    private var supported = true
    private var reconnecting = false
    private val store = FeedsStore(
        scope = scope,
        dashboardId = { dashboard },
        bind = { if (reconnecting) throw IOException("plugin capabilities unknown") else host.takeIf { _ -> it == dashboard } },
        isSupported = { supported },
        sources = { listOf(FeedSource("default"), FeedSource("work", "Work")) },
        isForeground = { true },
    )
    private val opened = mutableListOf<String>()

    @After fun tearDown() {
        scope.cancel()
        SessionLinkBus.consume()
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent { MaterialTheme { content() } }

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun loaded(): FeedsState {
        scope.launch { store.refresh() }
        shadowOf(Looper.getMainLooper()).idle()
        return store.state.value
    }

    private fun mailbox(state: FeedsState, scheduledUnread: Int? = 1) = show {
        FeedsMailbox(state, scheduledUnread, null, {}, {}, { opened += it }, {}, { _, _ -> }, onBack = null)
    }

    private fun history(feed: String?, profile: String? = "default".takeIf { feed != null }) =
        FeedReportsViewModel(store, "home", profile, feed).also { model ->
            show {
                FeedReportsScreen(model, "Reports page", null, null, { it.report.feedName }, { opened += it.report.id }, {})
            }
        }

    private fun report(
        viewModel: FeedReportViewModel,
        player: ReadAloudController? = null,
        onAsk: (String, String) -> Unit = { _, _ -> },
    ) = show { FeedReportScreen(viewModel, connected = true, onAsk = onAsk, onBack = {}, player = player) }

    @Test fun theMailboxCountsUnmutedFeedsAndKeepsScheduledJobsApart() {
        val backups = host.feed(1, "Backups") { it.copy(pinned = true) }
        host.report(backups, 1, "Nightly backup failed", severity = FeedSeverity.CRITICAL)
        repeat(4) { host.report(host.feed(10 + it, "Feed $it", "work"), 10 + it, "Quiet", "work") }
        host.report(host.feed(3, "Noise") { it.copy(muted = true) }, 30, "Ignored")
        mailbox(loaded())
        compose.onNodeWithContentDescription("5 unread").assertIsDisplayed()
        compose.onNodeWithText("Pinned").assertIsDisplayed()
        compose.onNodeWithText("Muted").assertIsDisplayed()
        compose.onNodeWithText("Nightly backup failed").assertIsDisplayed()
        compose.onAllNodesWithText("Work").assertCountEquals(4)
        compose.onNodeWithText("Scheduled jobs").performClick()
        compose.onNodeWithTag("inbox.feed.default|${backups.id}").performClick()
        assertEquals(listOf(FeedRoutes.SCHEDULED, "inbox/reports?dashboard=home&profile=default&feed=${backups.id}"), opened)
    }

    @Test fun theInboxIsArrangedKeptOnThePhoneAndPutBack() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val api = host.feed(1, "API server") { it.copy(group = "Code") }
        host.feed(2, "Website") { it.copy(group = "Code") }
        host.feed(3, "Bills") { it.copy(group = "Money") }
        val rows = loaded().rows
        var order by mutableStateOf(FeedOrder())
        show {
            ReorderFeedsContent(FeedLists.sections(rows, order), rememberFeedLooks(rows), order) {
                order = it
                FeedOrders.save(app, "home", it)
            }
        }
        compose.onNodeWithText("Reset to automatic order").assertDoesNotExist()
        // A tap on the handle offers only the moves that would change something.
        compose.onNodeWithContentDescription("Code").performClick()
        compose.onNodeWithText("Move up").assertDoesNotExist()
        compose.onNodeWithText("Move to top").assertDoesNotExist()
        compose.onNodeWithText("Move down").assertIsDisplayed()
        compose.onNodeWithText("Move to bottom").performClick()
        assertEquals(listOf("money", "code"), order.folders)
        compose.onNodeWithText("Code").performClick()
        compose.onNodeWithContentDescription("API server").performClick()
        compose.onNodeWithText("Move down").performClick()
        assertEquals("default|${api.id}", order.inside.getValue("code").last())

        // What a restart reads is what was arranged.
        FeedOrders.init(app)
        assertEquals(order, FeedOrders.saved.value["home"])

        compose.onNodeWithText("Reset to automatic order").performClick()
        assertTrue(order.isAutomatic)
        FeedOrders.init(app)
        assertTrue(FeedOrders.saved.value.isEmpty())
    }

    /** Folders of so many feeds each, then a loose feed, in a sheet's content that keeps what is saved. */
    private inner class Foldered(vararg sizes: Pair<String, Int>, height: Dp? = null) {
        var rows by mutableStateOf(emptyList<FeedRow>())
        var order by mutableStateOf(FeedOrder())
        var saves = 0

        init {
            var n = 0
            sizes.forEach { (folder, count) -> repeat(count) { host.feed(++n, "$folder ${it + 1}") { feed -> feed.copy(group = folder) } } }
            host.feed(++n, "Loose")
            rows = loaded().rows
            show {
                Box(height?.let { Modifier.height(it) } ?: Modifier) {
                    ReorderFeedsContent(FeedLists.sections(rows, order), rememberFeedLooks(rows), order) {
                        order = it
                        saves++
                    }
                }
            }
        }

        fun handle(name: String) = compose.onNodeWithContentDescription(name)

        fun top(name: String) = handle(name).fetchSemanticsNode().positionInRoot.y

        fun open(folder: String) {
            compose.onNodeWithText(folder).performScrollTo().performClick()
            compose.waitForIdle()
        }

        fun shows(name: String) = compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()

        fun folders() = FeedLists.sections(rows, order).groups.map { it.first }

        /** A finger on [name]'s handle, moved [by] px in small steps and not lifted. */
        fun pull(name: String, by: Float) {
            handle(name).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(0f, by / 10)) }
            }
            compose.waitForIdle()
        }

        fun letGo(name: String) {
            handle(name).performTouchInput { up() }
            compose.waitForIdle()
        }
    }

    private fun state(described: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, described)

    @Test fun aFolderOpensInPlaceOneAtATimeAndItsHandleDoesNotOpenIt() {
        val list = Foldered("Code" to 2, "Money" to 1)
        compose.onNodeWithText("Drag to reorder. Tap a folder to arrange its feeds.").assertIsDisplayed()
        compose.onNodeWithText("Code").assertTextContains("2")
        assertFalse(list.shows("Code 1"))
        compose.onNodeWithText("Code").assert(state("Collapsed")).performClick()
        compose.onNodeWithText("Code").assert(state("Expanded"))
        assertTrue(list.top("Code") < list.top("Code 1") && list.top("Code 2") < list.top("Money"))
        list.handle("Money").performClick()
        compose.onNodeWithText("Move to top").assertIsDisplayed()
        assertTrue(list.shows("Code 1"))
        assertFalse(list.shows("Money 1"))
        compose.onNodeWithText("Move to top").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Money", "Code"), list.folders())
        // Another folder closes this one; a folder of one has nothing to order.
        list.open("Money")
        assertFalse(list.shows("Code 1"))
        compose.onNodeWithText("Money 1").assertIsDisplayed()
        assertFalse(list.shows("Money 1"))
        list.open("Money")
        compose.onNodeWithText("Money 1").assertDoesNotExist()
    }

    @Test fun aSingleFolderOpensAndHasNoHandle() {
        val list = Foldered("Code" to 2)
        assertFalse(list.shows("Code"))
        list.open("Code")
        assertTrue(list.shows("Code 2"))
    }

    @Test fun draggingAnOpenFolderClosesItUnderTheFinger() {
        val list = Foldered("Code" to 3, "Money" to 2, "Work" to 2)
        list.open("Code")
        val before = list.top("Code")
        val step = list.top("Money") - list.top("Code 3")
        list.pull("Code", step * 0.4f)
        assertFalse(list.shows("Code 1"))
        assertEquals(before + step * 0.4f, list.top("Code"), 2f)
        list.letGo("Code")
        // A drop, even where it began, leaves every folder closed.
        assertFalse(list.shows("Code 1"))
        assertEquals(listOf("Code", "Money", "Work"), list.folders())
    }

    @Test fun aFolderDraggedPastAnOpenOneStaysUnderTheFingerAndReachesBothEnds() {
        val list = Foldered("Art" to 12, "Money" to 2, "Work" to 2, height = 500.dp)
        list.open("Art")
        list.handle("Work").performScrollTo()
        compose.waitForIdle()
        // Scrolled well down, with the open folder's feeds above what is being dragged.
        val before = list.top("Work")
        val row = list.top("Work") - list.top("Money")
        list.pull("Work", -30f)
        assertFalse(list.shows("Art 1"))
        assertEquals(before - 30f, list.top("Work"), 2f)
        list.handle("Work").performTouchInput { repeat(20) { moveBy(Offset(0f, -row / 8)) } }
        compose.waitForIdle()
        list.letGo("Work")
        assertEquals(listOf("Work", "Art", "Money"), list.folders())
        assertFalse(list.shows("Art 1"))
        // And back to the last place, with the folder that is open now below.
        list.open("Money")
        list.handle("Work").performScrollTo()
        compose.waitForIdle()
        val top = list.top("Work")
        list.pull("Work", 30f)
        assertFalse(list.shows("Money 1"))
        assertEquals(top + 30f, list.top("Work"), 2f)
        list.handle("Work").performTouchInput { repeat(20) { moveBy(Offset(0f, row / 6)) } }
        compose.waitForIdle()
        list.letGo("Work")
        assertEquals(listOf("Art", "Money", "Work"), list.folders())
    }

    @Test fun aFolderOpenAtOrBelowTheDraggedRowClosesWithoutMovingIt() {
        val list = Foldered(
            "Art" to 1, "Bank" to 1, "Cars" to 1, "Dogs" to 1, "Eggs" to 1, "Fish" to 1, "Zed" to 6,
            height = 500.dp,
        )
        list.open("Zed")
        list.handle("Zed 6").performScrollTo()
        compose.waitForIdle()
        // Scrolled further than the list is long once Zed's feeds are gone.
        for (name in listOf("Fish", "Zed")) {
            val before = list.top(name)
            list.pull(name, -30f)
            assertFalse(list.shows("Zed 1"))
            assertEquals(name, before - 30f, list.top(name), 2f)
            list.handle(name).performTouchInput { cancel() }
            compose.waitForIdle()
            assertTrue(list.shows("Zed 1"))
            assertEquals(name, before, list.top(name), 2f)
        }
    }

    @Test fun aListThatChangesMidDragEndsItAtOnce() {
        val list = Foldered("Art" to 3, "Money" to 2, "Work" to 2)
        list.open("Art")
        fun y(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
        val heading = y("Folders")
        val arrived = list.rows.last().let { it.copy(feed = it.feed.copy(id = "f_new", name = "New", group = "Zoo")) }
        // Work has the open folder's place made good above it, and Art, open itself, below.
        for (name in listOf("Work", "Art")) {
            val below = y("Feeds") - list.top("Work")
            list.pull(name, -30f)
            assertFalse(list.shows("Art 1"))
            list.rows = if (name == "Work") list.rows + arrived else list.rows - arrived
            compose.waitForIdle()
            // The finger is still down.
            assertTrue(list.shows("Art 1"))
            assertEquals(name, heading, y("Folders"), 1f)
            val row = list.top("Money") - list.top("Art 3")
            val added = if (name == "Work") row else -row
            assertEquals(name, below + added, y("Feeds") - list.top("Work"), 1f)
            list.letGo(name)
            assertTrue(list.shows("Art 1"))
            assertEquals(0, list.saves)
        }
    }

    @Test fun aRemovedDashboardTakesItsOrderWithIt() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        FeedOrders.init(app)
        FeedOrders.save(app, "home", FeedOrder(pinned = listOf("a")))
        FeedOrders.save(app, "work", FeedOrder(pinned = listOf("b")))
        FeedOrders.forgetDashboard(app, "home")
        assertEquals(null, FeedOrders.saved.value["home"])
        FeedOrders.init(app)
        assertEquals(setOf("work"), FeedOrders.saved.value.keys)
    }

    @Test fun aCancelledDragWithNothingOpenPutsThePlaceBack() {
        val list = Foldered(
            "Art" to 1, "Bank" to 1, "Cars" to 1, "Dogs" to 1, "Eggs" to 1, "Fish" to 1, "Gym" to 1, "Home" to 1,
            height = 300.dp,
        )
        list.handle("Home").performScrollTo()
        compose.waitForIdle()
        val before = list.top("Home")
        // To the top edge, where the list scrolls under the finger.
        compose.mainClock.autoAdvance = false
        list.handle("Home").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -before / 10)) }
        }
        repeat(60) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(list.top("Art") > 0f)
        list.handle("Home").performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(before, list.top("Home"), 2f)
    }

    @Test fun backClosesTheOpenFolderAndThenTheSheet() {
        var dismissed = 0
        host.feed(1, "Website") { it.copy(group = "Code") }
        val rows = loaded().rows
        show {
            ReorderFeedsSheet(FeedLists.sections(rows), rememberFeedLooks(rows), FeedOrder(), {}) { dismissed++ }
        }
        compose.onNodeWithText("Code").performClick()
        compose.onNodeWithText("Website").assertIsDisplayed()
        fun back() {
            compose.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        back()
        compose.onNodeWithText("Website").assertDoesNotExist()
        compose.onNodeWithText("Code").assertIsDisplayed()
        assertEquals(0, dismissed)
        back()
        assertEquals(1, dismissed)
    }

    @Test fun aCancelledFolderDragPutsBackTheOpenFolderAndThePlace() {
        val list = Foldered("Art" to 12, "Money" to 2, "Work" to 2, height = 500.dp)
        list.open("Art")
        list.handle("Work").performScrollTo()
        compose.waitForIdle()
        val before = list.top("Work")
        list.pull("Work", -40f)
        list.handle("Work").performTouchInput { cancel() }
        compose.waitForIdle()
        assertTrue(list.shows("Art 12"))
        assertEquals(before, list.top("Work"), 2f)
        assertEquals(0, list.saves)
    }

    @Test fun aFeedDraggedInItsFolderStopsAtItsEndsAndMovesNothingElse() {
        val list = Foldered("Code" to 3, "Money" to 2)
        list.open("Code")
        val money = list.top("Money")
        list.pull("Code 1", 2000f)
        assertEquals(money, list.top("Money"), 1f)
        list.letGo("Code 1")
        assertEquals(listOf("Code 2", "Code 3", "Code 1"), FeedLists.sections(list.rows, list.order).groups.first().second.map { it.feed.name })
        assertEquals(listOf("Code", "Money"), list.folders())
        assertTrue(list.shows("Code 1"))
    }

    @Test fun openingAFolderBelowAnOpenOneKeepsItWhereItWas() {
        val list = Foldered(
            "Art" to 4, "Bank" to 1, "Cars" to 1, "Dogs" to 1, "Eggs" to 1, "Fish" to 1, "Money" to 2,
            height = 400.dp,
        )
        list.open("Art")
        compose.onNodeWithText("Money").performScrollTo()
        compose.waitForIdle()
        val before = list.top("Money")
        compose.onNodeWithText("Money").performClick()
        compose.waitForIdle()
        assertFalse(list.shows("Art 1"))
        assertTrue(list.shows("Money 1"))
        assertEquals(before, list.top("Money"), 2f)
    }

    @Test fun theOpenFolderAndThePlaceOutliveAFold() {
        val restoration = StateRestorationTester(compose)
        repeat(12) { host.feed(it + 1, "Art ${it + 1}") { feed -> feed.copy(group = "Art") } }
        val rows = loaded().rows
        restoration.setContent {
            MaterialTheme { Box(Modifier.height(500.dp)) { ReorderFeedsContent(FeedLists.sections(rows), rememberFeedLooks(rows), FeedOrder()) {} } }
        }
        compose.onNodeWithText("Art").performClick()
        compose.onNodeWithContentDescription("Art 9").performScrollTo()
        compose.waitForIdle()
        val before = compose.onNodeWithContentDescription("Art 9").fetchSemanticsNode().positionInRoot.y
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithContentDescription("Art 9").fetchSemanticsNode().positionInRoot.y, 2f)
    }

    /** The loose feeds Alpha, Bravo, Charlie, ... in a sheet's content that keeps what is saved. */
    private inner class Arranging(count: Int, height: Dp? = null) {
        val names = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel", "India", "Juliet", "Kilo", "Lima").take(count)
        val ids = names.mapIndexed { index, name -> "default|${host.feed(index + 1, name).id}" }
        var rows by mutableStateOf(loaded().rows)
        var order by mutableStateOf(FeedOrder())
        var saves = 0
        var height by mutableStateOf(height)

        init {
            show {
                Box(this.height?.let { Modifier.height(it) } ?: Modifier) {
                    ReorderFeedsContent(FeedLists.sections(rows, order), rememberFeedLooks(rows), order) {
                        order = it
                        saves++
                    }
                }
            }
        }

        fun handle(name: String) = compose.onNodeWithContentDescription(name)

        fun top(name: String) = handle(name).fetchSemanticsNode().positionInRoot.y

        fun saved() = order.inside.getValue(FeedOrder.LOOSE).map { names[ids.indexOf(it)] }

        /** A finger on [name]'s handle, moved [rows] rows in small steps and not lifted. */
        fun pull(name: String, rows: Float) {
            val row = (top("Bravo") - top("Alpha")) * rows
            handle(name).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(0f, row / 10)) }
            }
            compose.waitForIdle()
        }

        fun letGo(name: String) {
            handle(name).performTouchInput { up() }
            compose.waitForIdle()
        }
    }

    @Test fun aHandleDragsItsRowAndSavesOnceOnTheDrop() {
        val list = Arranging(4)
        val start = list.top("Alpha")
        val step = list.top("Bravo") - start
        list.pull("Alpha", 2f)
        // Nothing is saved yet; the two rows it passed have stepped up to make room.
        assertEquals(0, list.saves)
        assertEquals(start + 2 * step, list.top("Alpha"), 2f)
        assertEquals(start, list.top("Bravo"), 2f)
        assertEquals(start + step, list.top("Charlie"), 2f)
        list.letGo("Alpha")
        assertEquals(1, list.saves)
        assertEquals(listOf("Bravo", "Charlie", "Alpha", "Delta"), list.saved())
        assertEquals(start + 2 * step, list.top("Alpha"), 2f)
        assertEquals(start, list.top("Bravo"), 2f)
    }

    @Test fun aRowCantBeDraggedOutOfItsList() {
        val list = Arranging(3)
        val start = list.top("Alpha")
        list.pull("Bravo", -9f)
        assertEquals(start, list.top("Bravo"), 2f)
        list.letGo("Bravo")
        assertEquals(listOf("Bravo", "Alpha", "Charlie"), list.saved())
    }

    @Test fun aDragThatGoesNowhereOrIsCancelledLeavesTheOrderAutomatic() {
        val list = Arranging(3)
        val start = list.top("Alpha")
        list.pull("Alpha", 0.3f)
        list.letGo("Alpha")
        list.pull("Alpha", 2f)
        list.handle("Alpha").performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(0, list.saves)
        assertTrue(list.order.isAutomatic)
        assertEquals(start, list.top("Alpha"), 2f)
        compose.onNodeWithText("Move down").assertDoesNotExist()
    }

    @Test fun aListThatChangesUnderADragEndsItAndKeepsTheNewList() {
        val list = Arranging(3)
        list.pull("Alpha", 2f)
        host.feed(9, "Aardvark")
        list.rows = loaded().rows
        compose.waitForIdle()
        assertTrue(list.top("Aardvark") < list.top("Alpha"))
        assertTrue(list.top("Alpha") < list.top("Bravo"))
        list.letGo("Alpha")
        assertEquals(0, list.saves)
        // And the next drag works.
        list.pull("Alpha", 1f)
        list.letGo("Alpha")
        assertEquals(1, list.saves)
    }

    @Test fun aHandleOffersTheSameMovesAsScreenReaderActions() {
        val list = Arranging(3)
        fun actions(name: String) = list.handle(name).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move down", "Move to bottom"), actions("Alpha").map { it.label })
        assertEquals(listOf("Move to top", "Move up", "Move down", "Move to bottom"), actions("Bravo").map { it.label })
        assertEquals(listOf("Move to top", "Move up"), actions("Charlie").map { it.label })
        compose.runOnUiThread { actions("Charlie").first { it.label == "Move to top" }.action() }
        compose.waitForIdle()
        assertEquals(listOf("Charlie", "Alpha", "Bravo"), list.saved())
        assertEquals(listOf("Move down", "Move to bottom"), actions("Charlie").map { it.label })
        list.handle("Charlie").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    @Test fun aListOfOneHasNoHandle() {
        val list = Arranging(1)
        list.handle("Alpha").assertDoesNotExist()
        compose.onNodeWithText("Alpha").assertIsDisplayed()
    }

    @Test fun draggingAHandleDoesNotScrollAndSwipingElsewhereDoes() {
        val list = Arranging(12, height = 500.dp)
        val title = compose.onNodeWithText("Reorder")
        val start = title.fetchSemanticsNode().positionInRoot.y
        list.pull("Delta", -2f)
        assertEquals(start, title.fetchSemanticsNode().positionInRoot.y, 1f)
        list.letGo("Delta")
        compose.onNodeWithText("Delta").performTouchInput { swipeUp(startY = centerY, endY = centerY - 300f) }
        compose.waitForIdle()
        assertTrue(title.fetchSemanticsNode().positionInRoot.y < start)
    }

    @Test fun aRowHeldAtTheEdgeScrollsALongListToItsEnd() {
        val list = Arranging(12, height = 400.dp)
        val step = list.top("Bravo") - list.top("Alpha")
        val title = compose.onNodeWithText("Reorder")
        val start = title.fetchSemanticsNode().positionInRoot.y
        val bottom = with(compose.density) { 400.dp.toPx() }
        val from = list.handle("Alpha").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height / 2 }
        list.handle("Alpha").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, (bottom - 4f - from) / 10)) }
        }
        // Waiting runs the frames the scroll asks for, and ends because the scroll does.
        compose.waitForIdle()
        assertTrue(title.fetchSemanticsNode().positionInRoot.y < start - 3 * step)
        list.letGo("Alpha")
        assertEquals("Alpha", list.saved().last())
        assertEquals(1, list.saves)
    }

    @Test fun aRowPickedUpNearAnEdgeAndDraggedAwayFromItDoesNotScroll() {
        val list = Arranging(12, height = 400.dp)
        // The column ends just under India, so its handle starts inside the bottom edge's zone.
        val node = list.handle("India").fetchSemanticsNode()
        list.height = with(compose.density) { (node.positionInRoot.y + node.size.height).toDp() } + 4.dp
        compose.waitForIdle()
        val title = compose.onNodeWithText("Reorder")
        val start = title.fetchSemanticsNode().positionInRoot.y
        // Upwards, but not yet out of the zone.
        list.pull("India", -0.3f)
        assertEquals(start, title.fetchSemanticsNode().positionInRoot.y, 1f)
        list.letGo("India")
        assertEquals(0, list.saves)
    }

    @Test fun theDropShowsTheNewOrderInItsFirstFrame() {
        val list = Arranging(4)
        val start = list.top("Alpha")
        val step = list.top("Bravo") - start
        list.pull("Alpha", 2f)
        compose.mainClock.autoAdvance = false
        list.handle("Alpha").performTouchInput { up() }
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(1, list.saves)
        assertEquals(start, list.top("Bravo"), 2f)
        assertEquals(start + step, list.top("Charlie"), 2f)
        assertEquals(start + 2 * step, list.top("Alpha"), 2f)
    }

    @Test fun aDroppedOrderGivesWayToTheNextListThatArrives() {
        var keys by mutableStateOf(listOf("a", "b", "c"))
        show {
            ReorderList(keys, ReorderViewport(rememberScrollState()), {}) { id, _, handle ->
                Row(Modifier.height(56.dp)) { handle?.let { ReorderHandle("row $id", it) } }
            }
        }
        fun order() = keys.sortedBy { compose.onNodeWithContentDescription("row $it").fetchSemanticsNode().positionInRoot.y }
        compose.onNodeWithContentDescription("row a").performClick()
        compose.onNodeWithText("Move to bottom").performClick()
        compose.waitForIdle()
        // Shown as dropped while the save is still on its way.
        assertEquals(listOf("b", "c", "a"), order())
        keys = listOf("c", "a", "b")
        compose.waitForIdle()
        assertEquals(listOf("c", "a", "b"), order())
    }

    @Test fun foldersAndPinnedFeedsDragTheSameWay() {
        host.feed(1, "Alpha") { it.copy(pinned = true) }
        host.feed(2, "Bravo") { it.copy(pinned = true) }
        host.feed(3, "Website") { it.copy(group = "Code") }
        host.feed(4, "Bills") { it.copy(group = "Money") }
        val rows = loaded().rows
        var order by mutableStateOf(FeedOrder())
        show { ReorderFeedsContent(FeedLists.sections(rows, order), rememberFeedLooks(rows), order) { order = it } }
        for (name in listOf("Alpha", "Code")) {
            compose.onNodeWithContentDescription(name).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(0f, height / 10f * 1.5f)) }
                up()
            }
            compose.waitForIdle()
        }
        assertEquals(listOf("Bravo", "Alpha"), FeedLists.sections(rows, order).pinned.map { it.feed.name })
        assertEquals(listOf("money", "code"), order.folders)
    }

    @Test fun draggingInTheSheetItselfKeepsItOpen() {
        host.feed(1, "Alpha")
        host.feed(2, "Bravo")
        host.feed(3, "Charlie")
        val rows = loaded().rows
        var order by mutableStateOf(FeedOrder())
        var dismissed = 0
        show { ReorderFeedsSheet(FeedLists.sections(rows, order), rememberFeedLooks(rows), order, { order = it }) { dismissed++ } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Alpha").performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, 40f)) }
            up()
        }
        compose.waitForIdle()
        assertEquals(0, dismissed)
        assertEquals("default|${rows.first { it.feed.name == "Alpha" }.feed.id}", order.inside.getValue(FeedOrder.LOOSE).last())
        compose.onNodeWithText("Reorder").assertIsDisplayed()
    }

    @Test fun theInboxShowsTheArrangedOrderAndOffersReorderOnlyWhenThereIsSomethingToArrange() {
        val alpha = host.feed(1, "Alpha")
        var state by mutableStateOf(loaded())
        var order by mutableStateOf(FeedOrder())
        show { FeedsMailbox(state, null, null, {}, {}, {}, {}, { _, _ -> }, onBack = null, order = order) }
        compose.onNodeWithContentDescription("Reorder").assertDoesNotExist()
        val beta = host.feed(2, "Beta")
        state = loaded()
        compose.onNodeWithContentDescription("Reorder").assertIsDisplayed()

        fun top(feed: Feed) = compose.onNodeWithTag("inbox.feed.default|${feed.id}").fetchSemanticsNode().positionInRoot.y
        assertTrue(top(alpha) < top(beta))
        order = FeedOrder().insideMoved(FeedOrder.LOOSE, listOf("default|${beta.id}", "default|${alpha.id}"))
        compose.waitForIdle()
        assertTrue(top(beta) < top(alpha))
    }

    @Test fun aSourceThatFailsIsNamedAndHidesNothingElse() {
        host.feed(1, "Backups")
        val state = loaded()
        mailbox(state.copy(failed = mapOf("work" to "bad gateway")), scheduledUnread = null)
        compose.onNodeWithText("Feeds couldn't load\nWork").assertIsDisplayed()
        compose.onNodeWithText("Backups").assertIsDisplayed()
        compose.onNodeWithText("Scheduled jobs").assertDoesNotExist()
    }

    @Test fun aLongListOfFeedsCanBeSearched() {
        repeat(9) { host.feed(it, "Feed $it") }
        mailbox(loaded())
        compose.onNode(hasSetTextAction()).performTextInput("feed 7")
        compose.onNodeWithText("Feed 7").assertIsDisplayed()
        compose.onNodeWithText("Feed 6").assertDoesNotExist()
        compose.onNodeWithText("All unread").assertDoesNotExist()
    }

    @Test fun aDeletedFeedIsNotAnEmptyOne() {
        // The host answers an empty page for a feed it no longer has.
        val model = FeedReportsViewModel(store, "home", "default", FakeFeedsHost.feedId(1))
        show { FeedReportsScreen(model, "Reports", null, null, { null }, {}, {}, gone = true) }
        waitFor("This feed is gone from its host.")
        compose.onNodeWithText("No reports yet").assertDoesNotExist()
    }

    @Test fun aReportThatArrivesJoinsTheOpenList() {
        val feed = host.feed(1, "Backups")
        host.report(feed, 1, "First night", at = 1_000.0)
        scope.launch { store.refresh() }
        shadowOf(Looper.getMainLooper()).idle()
        history(feed.id)
        waitFor("First night")
        host.report(feed, 2, "Second night", at = 2_000.0)
        scope.launch { store.refresh() }
        waitFor("Second night")
        compose.onNodeWithText("First night").assertIsDisplayed()
    }

    @Test fun askHermesStaysOnTheReportsOwnDashboard() {
        val feed = host.feed(1, "Backups")
        val filed = host.report(feed, 1, "Nightly backup failed")
        var asked = 0
        report(FeedReportViewModel(store, "home", "default", feed.id, filed.id)) { _, _ -> asked += 1 }
        waitFor("Ask Hermes")
        // While Hermes reconnects no request can be made, and none is needed.
        reconnecting = true
        compose.onNodeWithText("Ask Hermes").performClick()
        compose.waitForIdle()
        assertEquals(1, asked)
        dashboard = "other"
        compose.onNodeWithText("Ask Hermes").performClick()
        waitFor("This report is on another dashboard.")
        assertEquals(1, asked)
    }

    @Test fun openingAFeedMarksNothingAndSearchReadsReportText() {
        val feed = host.feed(1, "Transactions")
        host.report(feed, 1, "Card payment", body = "Coffee Corner 4.50")
        host.report(feed, 2, "Card payment", body = "Book shop 21.00", read = true)
        history(feed.id)
        waitFor("Coffee Corner")
        compose.onNodeWithContentDescription("Search reports").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("book SHOP")
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        compose.waitUntil(5_000) { host.calls.any { it.query["q"] == "book SHOP" } }
        compose.waitForIdle()
        compose.onNodeWithText("Book shop 21.00").assertIsDisplayed()
        compose.onNodeWithText("Coffee Corner 4.50").assertDoesNotExist()
        // The host's read-all knows nothing of the search, so it isn't offered over one.
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Severity").assertIsDisplayed()
        compose.onNodeWithText("Mark All as Read").assertDoesNotExist()
        assertTrue(host.calls.none { it.method == "POST" })
    }

    @Test fun severityIsPickedInTheMenuAndTakenOffByItsChip() {
        val feed = host.feed(1, "Checks")
        host.report(feed, 1, "Disk full", severity = FeedSeverity.CRITICAL)
        host.report(feed, 2, "All fine")
        history(feed.id)
        waitFor("All fine")
        compose.onNodeWithText("Critical").assertDoesNotExist()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Severity").performClick()
        compose.onNodeWithText("Critical").performClick()
        compose.waitUntil(5_000) { host.calls.last().query["severity"] == "critical" }
        compose.waitForIdle()
        compose.onNodeWithText("All fine").assertDoesNotExist()
        compose.onNodeWithText("Critical").performClick()
        waitFor("All fine")
        compose.onNodeWithText("Critical").assertDoesNotExist()
    }

    @Test fun aRowShowsOnePlainLineAndAnIconOnlyForTrouble() {
        val feed = host.feed(1, "Checks")
        host.report(feed, 1, "Merged", body = "_Merged_ **#424** in `bot_screen`\nSecond line")
        host.report(feed, 2, "Disk full", severity = FeedSeverity.CRITICAL)
        host.report(feed, 3, "Disk filling", severity = FeedSeverity.WARNING)
        history(feed.id)
        waitFor("Merged #424 in bot_screen")
        compose.onAllNodesWithText("Second line", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Critical").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Warning").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Info").assertCountEquals(0)
    }

    @Test fun pagesOverProfilesKeepOneOrderWithoutGapsOrRepeats() {
        val home = host.feed(1, "Deploys")
        val work = host.feed(2, "Builds", "work")
        repeat(130) { host.report(home, it, "home $it", at = it * 2.0) }
        repeat(3) { host.report(work, 1_000 + it, "work $it", "work", at = it * 100.0 + 1) }
        val model = FeedReportsViewModel(store, "home", null, null)
        // The page asks for more whenever its end shows.
        compose.waitUntil(5_000) {
            compose.waitForIdle()
            model.loadMore()
            model.state.value.run { answered && !loading && cursors.isEmpty() && rows.size == 133 }
        }
        val rows = model.state.value.rows
        assertEquals(rows.map { it.report.at }.sortedDescending(), rows.map { it.report.at })
        assertEquals(133, rows.distinctBy { it.key }.size)
    }

    @Test fun aReadToggleComesBackWhenTheHostRefuses() {
        val feed = host.feed(1, "Backups")
        val report = host.report(feed, 1, "Nightly failed")
        history(feed.id)
        waitFor("Nightly failed")
        host.before = { if (it.method == "POST") throw DashboardHttpException(500, "no") }
        compose.onNodeWithTag("inbox.report.${report.id}").performTouchInput { longClick() }
        compose.onNodeWithText("Mark as Read").performClick()
        waitFor("Couldn't update the read state.")
        compose.onNodeWithTag("inbox.report.${report.id}").performTouchInput { longClick() }
        compose.onNodeWithText("Mark as Read").assertIsDisplayed()
    }

    @Test fun aReportIsReadAloudOnlyOnATapAndWithoutItsLinks() {
        val feed = host.feed(1, "Backups")
        val filed = host.report(feed, 1, "Nightly failed", body = "Disk full")
        host.reports.getValue("default")[0] = filed.copy(links = listOf(FeedLink("Full log", "https://example.com/log")))
        val spoken = mutableListOf<String>()
        val finishes = mutableListOf<Boolean>()
        val done = CompletableDeferred<Boolean>()
        val player = ReadAloudControllerTest().controller(RuntimeEnvironment.getApplication(), spoken, finishes, onFinish = { done.await() })
        try {
            report(FeedReportViewModel(store, "home", "default", feed.id, filed.id), player)
            waitFor("Disk full")
            assertEquals(emptyList<String>(), spoken)
            compose.onNodeWithContentDescription("Read response aloud").performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Nightly failed\n\nDisk full", spoken.joinToString(""))
            // The player bar, where the reading is paused, stopped or says why it failed.
            compose.onNodeWithText("Preparing…").assertIsDisplayed()
            player.stop()
            // Another dashboard is signed in: its speech server is not given this report.
            dashboard = "other"
            compose.onNodeWithContentDescription("Read response aloud").performClick()
            waitFor("This report is on another dashboard.")
            assertEquals("Nightly failed\n\nDisk full", spoken.joinToString(""))
        } finally {
            player.release()
        }
    }

    @Test fun aReportShownIsReadOnceAndCanBeAskedAbout() {
        val feed = host.feed(1, "Backups", "work")
        val report = host.report(feed, 1, "Nightly failed", "work", body = "Disk full")
        var asked: Pair<String, String>? = null
        report(FeedReportViewModel(store, "home", "work", feed.id, report.id)) { profile, words -> asked = profile to words }
        waitFor("Disk full")
        compose.waitUntil(5_000) { host.reports.getValue("work").single().read }
        compose.onNodeWithText("Mark as Unread").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(host.reports.getValue("work").single().read)
        compose.onNodeWithText("Ask Hermes").performScrollTo().performClick()
        assertEquals("work", asked!!.first)
        assertTrue(asked!!.second.contains("Disk full"))
    }

    @Test fun aReportThatIsGoneOrFromAnotherFeedOrDashboardNeverOpensOrMarks() {
        val feed = host.feed(1, "Backups")
        val report = host.report(feed, 1, "Private title")
        val cases = listOf(
            FeedReportViewModel(store, "home", "default", feed.id, FakeFeedsHost.reportId(9)),
            FeedReportViewModel(store, "home", "default", FakeFeedsHost.feedId(9), report.id),
            FeedReportViewModel(store, "elsewhere", "default", feed.id, report.id),
        )
        compose.waitForIdle()
        assertEquals(
            listOf(false, false, true),
            cases.map { (it.phase.value as FeedReportPhase.Failed).canRetry },
        )
        assertTrue(host.calls.none { it.method == "POST" })
    }

    @Test fun aReportsLinksNeverReachTheAppItself() {
        val text = "[open](conduit://session/abc)"
        val followed = mutableListOf<String>()
        val uris = object : UriHandler {
            override fun openUri(uri: String) { followed += uri }
        }
        show {
            CompositionLocalProvider(LocalUriHandler provides uris) {
                Column {
                    ReportMarkdown("> $text\n\nafter")
                    MarkdownContent(content = "$text ")
                }
            }
        }
        waitFor("after")
        fun tapped(n: Int): Boolean {
            compose.onAllNodes(hasText("open"))[n].performTouchInput { down(centerLeft.copy(x = 1f)); up() }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            return followed.isNotEmpty() || SessionLinkBus.pending.value != null
        }
        assertFalse(tapped(0))
        assertTrue("the same tap in Hermes' own words is followed", tapped(1))
        SessionLinkBus.consume()
    }

    @Test fun aRestoredPageOverEveryFeedFillsOnceTheDashboardIsKnown() {
        host.report(host.feed(1, "Backups"), 1, "Backup finished")
        supported = false
        val page = history(feed = null)
        compose.waitForIdle()
        assertTrue(host.calls.isEmpty())
        compose.mainClock.advanceTimeBy(100)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
        waitFor("Reports couldn't load")
        val refresh = page.reload()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
        assertTrue("a refresh ends", refresh.isCompleted)
        supported = true
        store.sync()
        waitFor("Backup finished")
        compose.onNodeWithText("Reports couldn't load").assertDoesNotExist()
        store.reset()
    }

    @Test fun aSecondReportTappedOpensItsOwnPage() {
        lateinit var nav: NavHostController
        show {
            nav = rememberNavController()
            NavHost(nav, ROUTE_INBOX) {
                composable(ROUTE_INBOX) { Text("Inbox") }
                composable(FeedRoutes.REPORT, FeedRoutes.arguments) { entry ->
                    val kept = rememberSaveable { entry.arguments?.getString(FeedRoutes.REPORT_ID).orEmpty() }
                    Text("Report $kept")
                }
            }
        }
        fun tap(n: Int) = compose.runOnIdle {
            nav.openFeedTap(FeedTapOutcome.Open(FeedRoutes.report("home", "default", FakeFeedsHost.feedId(1), FakeFeedsHost.reportId(n))))
        }
        tap(1)
        waitFor("Report ${FakeFeedsHost.reportId(1)}")
        tap(2)
        waitFor("Report ${FakeFeedsHost.reportId(2)}")
    }
}
