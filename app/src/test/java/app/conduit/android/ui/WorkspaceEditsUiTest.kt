package app.conduit.android.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.conduit.android.data.Credentials
import app.conduit.android.data.WorkspaceTextCache
import app.conduit.android.net.AuthMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The Folder screen's changes as a person makes them, against an in-memory host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1400dp")
class WorkspaceEditsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val host = FakeWorkspaceHost()
    private val connection = FakeConnection().apply {
        saved = Credentials("http://home", AuthMode.Token("t"))
        workspaceApiResult = host.api
    }

    @After fun tearDown() = host.close()

    private val cache by lazy { WorkspaceTextCache(temp.root) }

    private fun show(waitFor: String = "a.txt", root: String = "/w") {
        compose.activity.runOnUiThread {
            compose.activity.setContent { MaterialTheme { WorkspaceScreen(connection, "default", root, onBack = {}, cache = cache) } }
        }
        waitForText(waitFor)
    }

    private fun waitForText(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun menu(name: String, action: String) {
        compose.onNodeWithContentDescription("More, $name").performClick()
        compose.onNodeWithText(action).performClick()
    }

    private fun openEditor() {
        compose.onNodeWithText("a.txt").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Edit").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Edit").performClick()
        waitForText("Save")
    }

    @Test
    fun `a delete sends nothing until it is confirmed`() {
        host.put("/w/a.txt", "one")
        show()
        menu("a.txt", "Delete")
        waitForText("Delete a.txt?")
        assertTrue(host.posts.isEmpty())
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("a.txt").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf("delete"), host.actions())
    }

    @Test
    fun `deleting a folder warns about what isn't listed`() {
        host.folders += "/w/src"
        show(waitFor = "src")
        menu("src", "Delete")
        waitForText("The folder and everything in it are deleted")
        waitForText("anything Conduit doesn't list")
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(host.posts.isEmpty())
    }

    @Test
    fun `back with changes asks before it leaves`() {
        host.put("/w/a.txt", "one")
        show()
        openEditor()
        compose.onNode(hasSetTextAction()).performTextInput("new ")
        compose.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        waitForText("Discard unsaved changes?")
        compose.onNodeWithText("Keep Editing").performClick()
        compose.onNodeWithText("Save").assertExists()
        assertTrue(host.posts.isEmpty())
    }

    @Test
    fun `a host without the plugin offers no changes`() {
        host.plugin = false
        host.put("/w/a.txt", "one")
        show()
        compose.onNodeWithContentDescription("Add to Folder").assertDoesNotExist()
        compose.onNodeWithContentDescription("More, a.txt").assertDoesNotExist()
        compose.onNodeWithText("a.txt").performClick()
        waitForText("one")
        compose.onNodeWithContentDescription("Edit").assertDoesNotExist()
    }

    @Test
    fun `a name with a space at its end offers no changes`() {
        host.put("/w/a.txt", "one")
        host.put("/w/b.txt ", "two")
        show()
        compose.onNodeWithContentDescription("More, a.txt").assertExists()
        compose.onNodeWithContentDescription("More, b.txt ").assertDoesNotExist()
    }

    /** Recent is read last: once when the folder opens, then once for each refresh. */
    private fun waitForRefreshes(count: Int) = compose.waitUntil(10_000) { host.gets.count { it == "recent" } == count + 1 }

    private fun waitForNo(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    @Test
    fun `a refresh asked for before a delete doesn't bring the row back`() {
        host.put("/w/a.txt", "one")
        host.put("/w/b.txt", "two")
        show()
        // The first refresh is held with the old rows until the delete's own refresh is done.
        val release = CountDownLatch(1)
        val held = AtomicBoolean(true)
        host.afterGet = { if (it == "list" && held.getAndSet(false)) release.await(10, TimeUnit.SECONDS) }
        compose.onNodeWithContentDescription("Refresh").performClick()
        compose.waitUntil(10_000) { !held.get() }
        menu("a.txt", "Delete")
        compose.onNodeWithText("Delete").performClick()
        waitForNo("a.txt")
        waitForRefreshes(1)
        release.countDown()
        waitForRefreshes(2)
        compose.waitForIdle()
        compose.onNodeWithText("a.txt").assertDoesNotExist()
    }

    @Test
    fun `a closed folder is read again after a refresh`() {
        host.folders += "/w/src"
        host.put("/w/src/old.txt", "one")
        show(waitFor = "src")
        compose.onNodeWithText("src").performClick()
        waitForText("old.txt")
        compose.onAllNodesWithText("src").onLast().performClick()
        waitForNo("old.txt")
        host.files.clear()
        host.put("/w/src/new.txt", "two")
        compose.onNodeWithContentDescription("Refresh").performClick()
        waitForRefreshes(1)
        compose.waitForIdle()
        compose.onAllNodesWithText("src").onLast().performClick()
        waitForText("new.txt")
        compose.onNodeWithText("old.txt").assertDoesNotExist()
    }

    @Test
    fun `a link back to its own folder opens once`() {
        host.links["/w/loop"] = "/w"
        host.put("/w/a.txt", "one")
        show()
        compose.onNodeWithText("loop").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("a.txt").fetchSemanticsNodes().size == 2 }
    }

    @Test
    fun `under a linked root the breadcrumb follows the open folder`() {
        host.links["/alias"] = "/w"
        host.folders += "/w/src"
        host.put("/w/src/a.txt", "one")
        show(waitFor = "src", root = "/alias")
        compose.onNodeWithText("src").performClick()
        waitForText("a.txt")
        // The row and the breadcrumb's end, which is where + makes things.
        compose.onAllNodesWithText("src").assertCountEquals(2)
    }

    /** The viewer and the row behind it both say [size]. */
    private fun waitForSize(size: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(size, substring = true).fetchSemanticsNodes().size == 2 }

    @Test
    fun `discarding after a conflict shows the host's text in the viewer and the list`() {
        host.put("/w/a.txt", "hello")
        show()
        openEditor()
        compose.onNode(hasSetTextAction()).performTextInput("mine ")
        host.put("/w/a.txt", "hello\nfrom the host")
        compose.onNodeWithText("Save").performClick()
        waitForText("Replace It")
        compose.onNodeWithText("Keep Editing").performClick()
        compose.onNodeWithText("Cancel").performClick()
        waitForText("Discard Draft")
        compose.onNodeWithText("Discard Draft").performClick()
        waitForText("from the host")
        waitForSize("19 B")
        assertTrue(host.posts.isEmpty())
    }

    @Test
    fun `leaving the editor unchanged shows the text it read`() {
        host.put("/w/a.txt", "hello")
        show()
        compose.onNodeWithText("a.txt").performClick()
        waitForText("hello")
        host.put("/w/a.txt", "hello\nfrom the host")
        compose.onNodeWithContentDescription("Edit").performClick()
        waitForText("Save")
        compose.onNodeWithText("Cancel").performClick()
        waitForText("from the host")
        waitForSize("19 B")
    }

    @Test
    fun `a draft survives the activity being made again`() {
        host.put("/w/a.txt", "one")
        show()
        openEditor()
        compose.onNode(hasSetTextAction()).performTextInput("draft ")
        compose.activityRule.scenario.recreate()
        show(waitFor = "draft ")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            host.files["/w/a.txt"]!!.text.contains("draft ")
        }
    }
}
