package app.conduit.android.data

import app.conduit.android.data.FakeFeedsHost.Companion.feedId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedOrderTest {
    private fun row(n: Int, name: String, group: String = "", profile: String = "default", change: (Feed) -> Feed = { it }) =
        FeedRow(FeedSource(profile), change(Feed(feedId(n), name, group = group)))

    private val api = row(1, "API server", "Code")
    private val mobile = row(2, "Mobile app", "Code")
    private val website = row(3, "Website", "Code") { it.copy(unread = 2) }
    private val bills = row(4, "Bills", "Money")
    private val spending = row(5, "Spending summary", "Money")
    private val brief = row(6, "Morning brief") { it.copy(pinned = true) }
    private val backups = row(7, "Backups") { it.copy(pinned = true) }
    private val all = listOf(api, mobile, website, bills, spending, brief, backups)

    private fun names(rows: List<FeedRow>) = rows.map { it.feed.name }
    private fun folders(sections: FeedSections) = sections.groups.map { it.first }
    private fun inside(sections: FeedSections, folder: String) = names(sections.groups.first { it.first == folder }.second)
    private fun keys(vararg rows: FeedRow) = rows.map { it.key }

    @Test fun nothingChangesUntilSomethingIsArranged() {
        val sections = FeedLists.sections(all, FeedOrder())
        assertEquals(FeedLists.sections(all), sections)
        assertEquals(listOf("Website", "API server", "Mobile app"), inside(sections, "Code"))
        assertEquals(listOf("Code", "Money"), folders(sections))
        assertEquals(listOf("Backups", "Morning brief"), names(sections.pinned))
    }

    @Test fun anArrangedListBeatsUnreadFirstAndOnlyThatList() {
        val foldersOnly = FeedLists.sections(all, FeedOrder().foldersMoved(listOf("money", "code")))
        assertEquals(listOf("Money", "Code"), folders(foldersOnly))
        assertEquals(listOf("Website", "API server", "Mobile app"), inside(foldersOnly, "Code"))

        val codeToo = FeedLists.sections(all, FeedOrder().insideMoved("code", keys(api, mobile, website)))
        assertEquals(listOf("API server", "Mobile app", "Website"), inside(codeToo, "Code"))
        assertEquals(listOf("Code", "Money"), folders(codeToo))

        val pins = FeedLists.sections(all, FeedOrder().pinnedMoved(keys(brief, backups)))
        assertEquals(listOf("Morning brief", "Backups"), names(pins.pinned))
    }

    @Test fun newFeedsAndFoldersComeAfterTheArrangedOnesInAutomaticOrder() {
        val order = FeedOrder().foldersMoved(listOf("money", "code")).insideMoved("code", keys(mobile, api, website))
        val more = all + row(8, "Docs", "Code") + row(9, "Archive", "Code") { it.copy(unread = 1) } + row(10, "Tickets", "Watches") +
            row(11, "Alerts", "Alarms")
        val sections = FeedLists.sections(more, order)
        assertEquals(listOf("Money", "Code", "Alarms", "Watches"), folders(sections))
        assertEquals(listOf("Mobile app", "API server", "Website", "Archive", "Docs"), inside(sections, "Code"))
    }

    @Test fun aRenamedFolderIsANewOneAndADeletedOneDisturbsNothing() {
        val order = FeedOrder().foldersMoved(listOf("money", "code")).insideMoved("code", keys(mobile, api, website))
        val renamed = all.map { if (it.feed.group == "Money") it.copy(feed = it.feed.copy(group = "Finance")) else it }
        assertEquals(listOf("Code", "Finance"), folders(FeedLists.sections(renamed, order)))
        assertEquals(listOf("Mobile app", "API server", "Website"), inside(FeedLists.sections(renamed, order), "Code"))

        val deleted = all - api - bills - spending
        val sections = FeedLists.sections(deleted, order)
        assertEquals(listOf("Code"), folders(sections))
        assertEquals(listOf("Mobile app", "Website"), inside(sections, "Code"))
    }

    @Test fun twoProfilesShareAFolderWhateverItsCapitalsAndKeepOneOrder() {
        val mine = row(1, "Term dates", "School")
        val theirs = row(1, "Term dates", "school", "work")
        val other = row(2, "Lunches", "School", "work")
        val rows = listOf(mine, theirs, other)
        val order = FeedOrder().insideMoved("school", keys(theirs, other, mine))
        val sections = FeedLists.sections(rows, order)
        assertEquals(1, sections.groups.size)
        assertEquals(keys(theirs, other, mine), sections.groups.single().second.map { it.key })
    }

    @Test fun anUnpinnedFeedGoesBackToItsSavedPlace() {
        val arranged = FeedOrder().insideMoved("code", keys(mobile, api, website))
        val pinnedApi = all.map { if (it.key == api.key) it.copy(feed = it.feed.copy(pinned = true)) else it }
        assertEquals(listOf("Mobile app", "Website"), inside(FeedLists.sections(pinnedApi, arranged), "Code"))
        // Arranging the rest while it's pinned keeps its place.
        val again = arranged.insideMoved("code", keys(website, mobile))
        assertEquals(listOf("Website", "Mobile app", "API server"), inside(FeedLists.sections(all, again), "Code"))
        val between = arranged.insideMoved("code", keys(mobile, website))
        assertEquals(listOf("Mobile app", "API server", "Website"), inside(FeedLists.sections(all, between), "Code"))
    }

    @Test fun aListThatDidNotLoadKeepsItsOrder() {
        val order = FeedOrder().foldersMoved(listOf("money", "code")).insideMoved("money", keys(spending, bills))
        // Money's feeds are missing, and the reader arranges what is left.
        val without = all - bills - spending + row(10, "Tickets", "Watches")
        val shown = folders(FeedLists.sections(without, order)).map { it.lowercase() }
        val after = order.foldersMoved(shown.reversed())
        val back = FeedLists.sections(all + row(10, "Tickets", "Watches"), after)
        assertEquals(listOf("Spending summary", "Bills"), inside(back, "Money"))
        // Money wasn't on screen, so it is still first.
        assertEquals(listOf("Money", "Watches", "Code"), folders(back))
    }

    @Test fun mutedFeedsStayAtTheBottomInAutomaticOrder() {
        val muted = website.copy(feed = website.feed.copy(muted = true))
        val rows = all - website + muted
        val sections = FeedLists.sections(rows, FeedOrder().insideMoved("code", keys(website, mobile, api)))
        assertEquals(listOf("Website"), names(sections.muted))
        assertEquals(listOf("Mobile app", "API server"), inside(sections, "Code"))
    }

    @Test fun mergeKeepsWhatIsNotOnScreenAfterTheEntryItFollowed() {
        assertEquals(listOf("b", "a", "x"), FeedOrder.merge(listOf("a", "x", "b"), listOf("b", "a")))
        assertEquals(listOf("x", "b", "a"), FeedOrder.merge(listOf("x", "a", "b"), listOf("b", "a")))
        assertEquals(listOf("b", "a"), FeedOrder.merge(emptyList(), listOf("b", "a")))
    }

    @Test fun thereIsSomethingToArrangeOnlyWhenAListHasTwo() {
        assertFalse(FeedLists.canReorder(FeedLists.sections(listOf(api, brief))))
        assertTrue(FeedLists.canReorder(FeedLists.sections(listOf(api, mobile))))
        assertTrue(FeedLists.canReorder(FeedLists.sections(listOf(api, bills))))
    }
}
