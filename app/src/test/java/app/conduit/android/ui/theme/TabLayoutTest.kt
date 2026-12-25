package app.conduit.android.ui.theme

import app.conduit.android.ui.theme.V2Tab.ARTIFACTS
import app.conduit.android.ui.theme.V2Tab.BOTS
import app.conduit.android.ui.theme.V2Tab.CHATS
import app.conduit.android.ui.theme.V2Tab.INBOX
import app.conduit.android.ui.theme.V2Tab.PULSE
import app.conduit.android.ui.theme.V2Tab.SETTINGS
import app.conduit.android.ui.theme.V2Tab.TASKS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings > Appearance > Tabs: the saved order's rules (iOS `V2TabLayout`). */
class TabLayoutTest {
    private val inboxThird = V2TabLayout.standard.withShown(INBOX, true).moved(INBOX, -1).moved(INBOX, -1).moved(INBOX, -1)

    @Test fun `an untouched bar is the one Conduit always had`() {
        val layout = V2TabLayout.parse(null)
        assertEquals(listOf(BOTS, CHATS, TASKS, SETTINGS), layout.shown)
        assertEquals(V2Tab.allTabs, layout.order)
        assertEquals(BOTS, layout.first())
        assertTrue(layout.isStandard)
    }

    @Test fun `Inbox third is stored and read back`() {
        assertEquals(listOf(BOTS, CHATS, INBOX, TASKS, SETTINGS), inboxThird.shown)
        assertEquals("bots,chats,inbox,tasks,-pulse,-artifacts,settings", inboxThird.stored)
        assertEquals(inboxThird, V2TabLayout.parse(inboxThird.stored))
        assertFalse(inboxThird.isStandard)
    }

    @Test fun `a damaged saved value is forgiven`() {
        assertEquals(V2TabLayout.standard, V2TabLayout.parse(""))
        assertEquals(V2TabLayout.standard, V2TabLayout.parse(",,-,nonsense,-places"))
        val odd = V2TabLayout.parse(" tasks ,tasks,-chats,-settings,studio,-bots")
        assertEquals(listOf(TASKS, CHATS, SETTINGS), odd.shown)
        assertEquals(TASKS, odd.first())
        assertEquals(V2Tab.entries.size, odd.order.size)
    }

    @Test fun `no more than five are shown, and Chats and Settings stay`() {
        val all = V2TabLayout.parse("bots,chats,tasks,pulse,artifacts,inbox,settings")
        assertEquals(listOf(BOTS, CHATS, TASKS, PULSE, SETTINGS), all.shown)

        assertFalse(all.canSwitch(INBOX))
        assertEquals(all, all.withShown(INBOX, true))
        assertFalse(all.canSwitch(CHATS))
        assertEquals(all, all.withShown(SETTINGS, false))
        assertTrue(all.canSwitch(BOTS))
        assertTrue(all.withShown(BOTS, false).canSwitch(INBOX))
    }

    @Test fun `a tab this dashboard lacks is passed over and can't be turned on`() {
        val layout = V2TabLayout.parse("inbox,chats,settings,-bots,-tasks,-pulse,-artifacts")
        assertEquals(INBOX, layout.first())
        assertEquals(CHATS, layout.first(without = setOf(INBOX)))
        assertEquals(listOf(CHATS, SETTINGS), layout.bar(SETTINGS, without = setOf(INBOX)))

        assertFalse(V2TabLayout.standard.canSwitch(INBOX, without = setOf(INBOX)))
        // Already on, it can still come off.
        assertTrue(layout.canSwitch(INBOX, without = setOf(INBOX)))
    }

    @Test fun `a hidden tab that is showing stands in the bar in its place`() {
        val layout = V2TabLayout.standard.withShown(BOTS, false)
        assertEquals(listOf(CHATS, TASKS, SETTINGS), layout.bar(CHATS))
        assertEquals(listOf(BOTS, CHATS, TASKS, SETTINGS), layout.bar(BOTS))
        assertEquals(listOf(CHATS, TASKS, ARTIFACTS, SETTINGS), layout.bar(ARTIFACTS))
    }

    @Test fun `moving past either end changes nothing`() {
        assertEquals(V2TabLayout.standard, V2TabLayout.standard.moved(BOTS, -1))
        assertEquals(V2TabLayout.standard, V2TabLayout.standard.moved(SETTINGS, 1))
    }
}
