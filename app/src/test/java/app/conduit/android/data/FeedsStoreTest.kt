package app.conduit.android.data

import app.conduit.android.net.DashboardHttpException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedsStoreTest {
    private val hosts = mutableMapOf("home" to FakeFeedsHost(), "other" to FakeFeedsHost())
    private val host get() = hosts.getValue("home")
    private var dashboard: String? = "home"
    private var supported = true
    private var foreground = true
    private var sources = listOf(FeedSource("default"), FeedSource("work", "Work"))

    private fun TestScope.store() = FeedsStore(
        scope = backgroundScope,
        dashboardId = { dashboard },
        bind = { id -> hosts[id].takeIf { id == dashboard } },
        isSupported = { supported },
        sources = { sources },
        isForeground = { foreground },
    )

    private fun runStoreTest(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher(), testBody = body)

    @Test fun oneProfileFailingKeepsTheOthersAndItsOwnEarlierRows() = runStoreTest {
        host.report(host.feed(1, "Backups"), 1, "Failed")
        host.feed(2, "Deploys", "work")
        val store = store()
        store.refresh()
        assertEquals(listOf("Backups", "Deploys"), store.state.value.rows.map { it.feed.name })
        host.before = { if (it.profile == "work") throw DashboardHttpException(502, "bad gateway") }
        host.report(host.feeds.getValue("default").single(), 2, "Failed again")
        store.refresh()
        val state = store.state.value
        assertEquals(setOf("work"), state.failed.keys)
        assertEquals(2, state.unread)
        assertEquals(setOf("Backups", "Deploys"), state.rows.map { it.feed.name }.toSet())
        host.before = {}
        store.refresh()
        assertTrue(store.state.value.failed.isEmpty())
    }

    @Test fun mutedFeedsStayOutOfTheCount() = runStoreTest {
        host.report(host.feed(1, "Backups"), 1, "a")
        host.report(host.feed(2, "Noise") { it.copy(muted = true) }, 2, "b", severity = FeedSeverity.CRITICAL)
        val store = store()
        store.refresh()
        assertEquals(1, store.state.value.unread)
        assertFalse(store.state.value.hasCriticalUnread)
    }

    @Test fun theNewestUnreadCriticalReportShowsUntilItIsRead() = runStoreTest {
        val feed = host.feed(1, "Home monitoring")
        host.report(host.feed(2, "Noise") { it.copy(muted = true) }, 9, "Muted", severity = FeedSeverity.CRITICAL)
        host.report(feed, 1, "Disk full", severity = FeedSeverity.CRITICAL)
        host.report(feed, 2, "Server offline", severity = FeedSeverity.CRITICAL)
        host.report(feed, 3, "Backup slow", severity = FeedSeverity.WARNING)
        val store = store()
        store.refresh()
        assertEquals(null, store.state.value.critical("default"))
        assertTrue(store.readCritical("default"))
        val offline = store.state.value.critical("default")!!
        assertEquals("Server offline", offline.report.title)

        host.before = { if (it.path.endsWith("/reports")) throw DashboardHttpException(502, "bad gateway") }
        assertFalse(store.readCritical("default"))
        assertEquals("a failed read keeps it", offline, store.state.value.critical("default"))
        host.before = {}

        store.mark("home", offline, read = true)
        assertEquals(null, store.state.value.critical("default"))
        store.refresh()
        store.readCritical("default")
        assertEquals("Disk full", store.state.value.critical("default")!!.report.title)
        store.readAll("home", feed.id, mapOf("default" to 3.0))
        assertEquals(null, store.state.value.critical("default"))
    }

    @Test fun aLateReadAllForAnotherDashboardLeavesThisOnesCriticalReport() = runStoreTest {
        val other = hosts.getValue("other")
        other.report(other.feed(1, "Home monitoring"), 1, "Server offline", severity = FeedSeverity.CRITICAL)
        val store = store()
        store.refresh()
        val held = CompletableDeferred<Unit>()
        host.before = { if (it.path.endsWith("/reports/read-all")) held.await() }
        val all = launch { store.readAll("home", null, mapOf("default" to 9.0)) }
        dashboard = "other"
        store.refresh()
        store.readCritical("default")
        held.complete(Unit)
        all.join()
        assertEquals("Server offline", store.state.value.critical("default")!!.report.title)
    }

    @Test fun reportsAreOnlyReadWhereSomethingIsCritical() = runStoreTest {
        host.report(host.feed(1, "Backups"), 1, "Slow", severity = FeedSeverity.WARNING)
        val store = store()
        store.refresh()
        assertTrue(store.readCritical("default"))
        assertEquals(0, host.reads("/reports"))
    }

    @Test fun theMailboxShowsOnceAFeedExistsOrNothingAnswers() = runStoreTest {
        val store = store()
        store.refresh()
        assertTrue(store.state.value.isEmpty)
        assertFalse(store.state.value.showsMailbox)
        host.before = { throw DashboardHttpException(500, "no") }
        store.refresh()
        assertTrue(store.state.value.showsMailbox)
        supported = false
        store.sync()
        assertFalse(store.state.value.showsMailbox)
    }

    @Test fun aProfileThatFailsShowsBeforeAnyFeedDoesAndOneWithoutFeedsDoesNot() = runStoreTest {
        host.before = { if (it.profile == "work") throw DashboardHttpException(502, "bad gateway") }
        val store = store()
        store.refresh()
        assertTrue(store.state.value.showsMailbox)
        host.before = { if (it.profile == "work") throw DashboardHttpException(404, "no route") }
        store.refresh()
        assertFalse(store.state.value.showsMailbox)
        assertTrue(store.state.value.isEmpty)
    }

    @Test fun theInboxIsNotEmptyUntilEveryProfileHasAnswered() = runStoreTest {
        val held = CompletableDeferred<Unit>()
        host.before = { if (it.profile == "work") held.await() }
        val store = store()
        val reading = launch { store.refresh() }
        assertEquals(setOf("default"), store.state.value.answered)
        assertFalse(store.state.value.isEmpty)
        held.complete(Unit)
        reading.join()
        assertTrue(store.state.value.isEmpty)
    }

    @Test fun markAllReadWaitsForAMarkStillOnItsWay() = runStoreTest {
        val feed = host.feed(1, "Backups")
        val report = host.report(feed, 1, "Failed", read = true)
        val store = store()
        store.refresh()
        val held = CompletableDeferred<Unit>()
        host.before = { if (it.path.endsWith("/reports/mark")) held.await() }
        val unread = launch { store.mark("home", FeedReportRow("default", report), false) }
        val all = launch { store.readAll("home", feed.id, mapOf("default" to 1.0)) }
        assertTrue(host.calls.none { it.path.endsWith("/reports/read-all") })
        held.complete(Unit)
        unread.join()
        all.join()
        assertTrue(host.reports.getValue("default").single().read)
    }

    @Test fun aReportTurnedUnreadWhileAllAreMarkedReadStaysUnread() = runStoreTest {
        val feed = host.feed(1, "Backups")
        val report = host.report(feed, 1, "Failed")
        val store = store()
        store.refresh()
        var row = FeedReportRow("default", report)
        backgroundScope.launch { store.marks.collect { row = it.applyTo(row) } }
        val held = CompletableDeferred<Unit>()
        val sending = CompletableDeferred<Unit>()
        host.before = {
            if (it.path.endsWith("/reports/read-all")) held.await()
            if (it.path.endsWith("/reports/mark")) sending.await()
        }
        val all = launch { store.readAll("home", feed.id, mapOf("default" to 1.0)) }
        val unread = launch { store.mark("home", row, false) }
        held.complete(Unit)
        assertFalse(row.report.read)
        sending.complete(Unit)
        all.join()
        unread.join()
        assertFalse(row.report.read)
        assertFalse(host.reports.getValue("default").single().read)
    }

    @Test fun aMarkThatFailsAfterAllWereMarkedReadLeavesTheReportRead() = runStoreTest {
        val feed = host.feed(1, "Backups")
        val report = host.report(feed, 1, "Failed")
        val store = store()
        store.refresh()
        var row = FeedReportRow("default", report)
        backgroundScope.launch { store.marks.collect { row = it.applyTo(row) } }
        val held = CompletableDeferred<Unit>()
        host.before = {
            if (it.path.endsWith("/reports/read-all")) held.await()
            if (it.path.endsWith("/reports/mark")) throw DashboardHttpException(500, "no")
        }
        val all = launch { store.readAll("home", feed.id, mapOf("default" to 1.0)) }
        val read = async { store.mark("home", row, true) }
        held.complete(Unit)
        all.join()
        assertFalse(read.await())
        assertTrue(row.report.read)
        assertTrue(host.reports.getValue("default").single().read)
    }

    @Test fun anAnswerFromTheDashboardLeftBehindIsDropped() = runStoreTest {
        host.feed(1, "Old dashboard's")
        hosts.getValue("other").feed(2, "New dashboard's")
        val held = CompletableDeferred<Unit>()
        host.before = { held.await() }
        val store = store()
        val old = launch { store.refresh() }
        dashboard = "other"
        store.reset()
        store.refresh()
        held.complete(Unit)
        old.join()
        assertEquals("other", store.state.value.dashboardId)
        assertEquals(listOf("New dashboard's"), store.state.value.rows.map { it.feed.name })
    }

    @Test fun aMarkShowsAtOnceAndComesBackWhenTheHostRefuses() = runStoreTest {
        val report = host.report(host.feed(1, "Backups"), 1, "Failed")
        val store = store()
        store.refresh()
        val seen = mutableListOf<FeedMark>()
        backgroundScope.launch { store.marks.collect { seen += it } }
        val row = FeedReportRow("default", report)
        val held = CompletableDeferred<Unit>()
        host.before = { if (it.method == "POST") { held.await(); throw DashboardHttpException(500, "no") } }
        val marked = async { store.mark("home", row, true) }
        assertEquals(listOf<FeedMark>(FeedMark.One(row.key, true)), seen)
        assertEquals(seen, store.marksInFlight())
        held.complete(Unit)
        assertFalse(marked.await())
        assertEquals(FeedMark.One(row.key, false), seen.last())
        assertTrue(store.marksInFlight().isEmpty())
    }

    @Test fun quickTogglesEndOnTheLastWish() = runStoreTest {
        val report = host.report(host.feed(1, "Backups"), 1, "Failed")
        val store = store()
        store.refresh()
        val row = FeedReportRow("default", report)
        val held = CompletableDeferred<Unit>()
        host.before = { if (it.method == "POST") held.await() }
        val wishes = listOf(true, false, true, false).map { async { store.mark("home", row, it) } }
        held.complete(Unit)
        wishes.forEach { assertTrue(it.await()) }
        assertFalse(host.reports.getValue("default").single().read)
        assertEquals(2, host.calls.count { it.method == "POST" })
    }

    @Test fun nothingIsMarkedOnAnotherDashboard() = runStoreTest {
        val report = host.report(host.feed(1, "Backups"), 1, "Failed")
        val store = store()
        dashboard = "other"
        assertFalse(store.mark("home", FeedReportRow("default", report), true))
        assertFalse(store.readAll("home", null, mapOf("default" to 9.0)))
        assertTrue(hosts.values.flatMap { it.calls }.none { it.method == "POST" })
    }

    @Test fun markingAllReadLeavesWhatWasNotShown() = runStoreTest {
        val feed = host.feed(1, "Backups")
        host.report(feed, 1, "Shown")
        host.report(feed, 5, "Landed meanwhile")
        host.report(host.feed(2, "Noise") { it.copy(muted = true) }, 1, "Muted")
        host.report(host.feed(3, "Deploys", "work"), 3, "Other profile", "work")
        val store = store()
        assertTrue(store.readAll("home", null, mapOf("default" to 1.0, "work" to 3.0)))
        assertEquals(listOf(true, false, false), host.reports.getValue("default").map { it.read })
        assertTrue(host.reports.getValue("work").single().read)
        assertEquals(1, store.state.value.unread)
    }

    @Test fun itPollsOnlyInFrontAndOncePerProfile() = runStoreTest {
        val store = store()
        store.sync()
        assertEquals(2, host.reads(""))
        advanceTimeBy(FeedsStore.POLL_MS + 1)
        assertEquals(4, host.reads(""))
        store.onSourcesChanged()
        assertEquals("unchanged profiles read nothing", 4, host.reads(""))
        foreground = false
        store.sync()
        advanceTimeBy(FeedsStore.POLL_MS * 3)
        assertEquals(4, host.reads(""))
    }
}
