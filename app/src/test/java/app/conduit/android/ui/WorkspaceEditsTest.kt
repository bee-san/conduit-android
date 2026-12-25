package app.conduit.android.ui

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.conduit.android.data.WorkspaceDocument
import app.conduit.android.data.WorkspaceFilePreview
import app.conduit.android.data.WorkspaceTextCache
import app.conduit.android.proto.WorkspaceEntry
import app.conduit.android.ui.FakeWorkspaceHost.Companion.answer
import app.conduit.android.ui.FakeWorkspaceHost.Companion.refuse
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What the Folder screen does with each answer to a change, against an in-memory host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WorkspaceEditsTest {
    @get:Rule val temp = TemporaryFolder()

    private val host = FakeWorkspaceHost()
    private var dashboard = "home"
    private val cache by lazy { WorkspaceTextCache(temp.root) }
    private val edits by lazy { WorkspaceEditsViewModel(cache) { dashboard } }
    private val target = WorkspaceTarget(host.api, "home", "default", "/w")
    private val note = WorkspaceEntry("a.txt", "/w/a.txt", isDirectory = false)
    private val preview = WorkspaceFilePreview(null, false, 1, "text", "text/plain", "old", false)

    @After fun tearDown() = host.close()

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun open(text: String = "one"): WorkspaceEditor {
        host.put(note.path, text)
        edits.view(note, target)
        edits.edit()
        waitUntil("the editor opens") { !edits.preparing }
        return edits.editor!!
    }

    private fun WorkspaceEditor.type(value: String) = text.setTextAndPlaceCursorAtEnd(value)

    private fun save(editor: WorkspaceEditor, replacing: Boolean = false) {
        edits.save(replacing)
        waitUntil("the save settles") { !editor.saving }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun confirm(question: WorkspaceDialog, name: String = "") {
        edits.ask(question)
        edits.confirm(name)
        waitUntil("the change settles") { !edits.busy }
    }

    private fun hosted() = host.files[note.path]?.text

    @Test
    fun `a save sends the opened date and returns to the viewer`() {
        val editor = open()
        val opened = host.files[note.path]!!.modified
        assertFalse(editor.hasChanges)
        editor.type("two")
        cache.store("default", note.path, preview)
        save(editor)
        waitUntil("the editor closes") { edits.editor == null }
        assertEquals("two", hosted())
        assertEquals(opened, host.posts.single().second["expected_mtime"]!!.jsonPrimitive.double, 0.0)
        assertEquals(host.files[note.path]!!.modified, edits.viewing!!.entry.modified!!, 0.0)
        assertNull(cache.loadAny("default", note.path))
    }

    @Test
    fun `a file that can't be edited opens no editor`() {
        listOf("a\u0000b", "a\r\nb\n", "x".repeat(WorkspaceDocument.MAX_BYTES + 1)).forEach { text ->
            host.put(note.path, text)
            edits.view(note, target)
            edits.edit()
            waitUntil("the refusal") { !edits.preparing }
            assertNull(edits.editor)
            assertNotNull(edits.notice)
            edits.dismissNotice()
        }
    }

    @Test
    fun `another version asks, and a third one asks again`() {
        val editor = open()
        editor.type("mine")
        host.put(note.path, "theirs")
        save(editor)
        assertNotNull(editor.conflict)
        assertEquals("theirs", hosted())
        assertEquals("mine", editor.text.text.toString())

        host.put(note.path, "third")
        save(editor, replacing = true)
        assertNotNull(editor.conflict)
        assertEquals("third", hosted())

        save(editor, replacing = true)
        assertEquals("mine", hosted())
        assertTrue(host.posts.all { "expected_mtime" in it.second })
    }

    @Test
    fun `keep editing leaves the old date, so the next save asks again`() {
        val editor = open()
        editor.type("mine")
        host.put(note.path, "theirs")
        save(editor)
        editor.keepEditing()
        editor.type("mine too")
        save(editor)
        assertNotNull(editor.conflict)
        assertEquals("theirs", hosted())
    }

    @Test
    fun `a new date on the same text isn't a conflict`() {
        val editor = open()
        editor.type("two")
        host.put(note.path, "one")
        host.onPost = { _, apply -> host.put(note.path, "one"); apply() }
        save(editor)
        assertNull(editor.conflict)
        assertEquals("Couldn't save the file. Try again.", editor.error)
        host.onPost = null
        save(editor)
        assertEquals("two", hosted())
    }

    @Test
    fun `other text under the same date is a conflict and sends nothing`() {
        val editor = open()
        editor.type("mine")
        host.files[note.path] = FakeWorkspaceHost.HostedFile("two", host.files[note.path]!!.modified)
        save(editor)
        assertNotNull(editor.conflict)
        assertTrue(host.posts.isEmpty())
    }

    /** The copy the viewer would show for its row, without asking the host. */
    private fun shownCopy() = edits.viewing!!.entry.let { cache.load("default", it.path, it.size, it.modified)?.text }

    @Test
    fun `a version found by the editor dates the viewer and keeps the old copy for offline`() {
        val editor = open("old")
        val first = host.files[note.path]!!
        assertEquals(first.modified, edits.viewing!!.entry.modified!!, 0.0)
        cache.store("default", note.path, preview, 3, first.modified)
        assertEquals("old", shownCopy())
        editor.type("mine")
        host.put(note.path, "theirs")
        save(editor)
        assertNotNull(editor.conflict)
        assertEquals(6L, edits.viewing!!.entry.size)
        assertEquals(host.files[note.path]!!.modified, edits.viewing!!.entry.modified!!, 0.0)
        assertEquals("/w", edits.change!!.root)
        assertNull(shownCopy())
        assertEquals("old", cache.loadAny("default", note.path)!!.text)
    }

    @Test
    fun `a failed read after a save doesn't take the viewer back`() {
        val editor = open()
        editor.type("two")
        host.onPost = { _, apply -> apply().also { editor.type("three") } }
        save(editor)
        val saved = edits.viewing!!.entry
        assertEquals(host.files[note.path]!!.modified, saved.modified!!, 0.0)
        host.readsFail = true
        save(editor)
        assertNotNull(editor.error)
        assertEquals(saved, edits.viewing!!.entry)
    }

    @Test
    fun `an old copy under the same size and date is dropped, a true one is kept`() {
        open("new")
        val file = host.files[note.path]!!
        val row = edits.viewing!!.entry
        edits.closeEditor()
        fun reopen() {
            edits.view(row, target)
            edits.edit()
            waitUntil("the editor opens") { edits.editor != null && !edits.preparing }
            edits.closeEditor()
        }
        cache.store("default", note.path, preview.copy(text = "new", byteSize = 3), 3, file.modified)
        reopen()
        assertEquals("new", shownCopy())
        cache.store("default", note.path, preview.copy(byteSize = 3), 3, file.modified)
        reopen()
        assertNull(shownCopy())
    }

    @Test
    fun `a file is dated before its bytes are read`() {
        open()
        assertEquals(listOf("list", "read-data-url"), host.gets)
    }

    @Test
    fun `a size that doesn't match the bytes opens no editor`() {
        host.put(note.path, "one")
        host.afterGet = { if (it == "list") host.put(note.path, "longer") }
        edits.view(note, target)
        edits.edit()
        waitUntil("the refusal") { !edits.preparing }
        assertNull(edits.editor)
        assertNotNull(edits.notice)
    }

    @Test
    fun `a yes for another size or for nothing at all isn't taken as saved`() {
        val row = """{"ok":true,"entry":{"name":"a.txt","path":"/w/a.txt","size":99,"mtime":1.0}}"""
        listOf(row, "<html>").forEach { body ->
            host.posts.clear()
            val editor = open()
            editor.type("two")
            host.onPost = { _, _ -> answer(body) }
            save(editor)
            assertEquals("Hermes didn't confirm the save. Your text is still here.", editor.error)
            assertTrue(editor.hasChanges)
            assertEquals(1, host.posts.size)
            edits.closeEditor(discarding = true)
        }
    }

    @Test
    fun `a draft saves to the host it was opened from`() {
        val editor = open()
        editor.type("two")
        dashboard = "office"
        val office = FakeWorkspaceHost()
        try {
            office.put(note.path, "one")
            edits.view(note, WorkspaceTarget(office.api, "office", "default", "/w"))
            save(editor)
            assertEquals("two", hosted())
            assertTrue(office.posts.isEmpty())
        } finally {
            office.close()
        }
    }

    @Test
    fun `a link, a decoded name and an unanswered check change nothing`() {
        host.folders += "/w/src"
        host.put("/w/a b.txt", "other")
        host.put(note.path, "one")
        host.links["/w/dir-link"] = "/w/src"
        host.links["/w/file-link"] = note.path
        fun refused(entry: WorkspaceEntry) {
            confirm(WorkspaceDialog.Delete(target, entry))
            assertEquals("Couldn't do that", edits.notice!!.title)
            confirm(WorkspaceDialog.Rename(target, entry), "new")
            assertNotNull(edits.dialogError)
            assertTrue(host.posts.isEmpty())
            edits.dismissDialog()
            edits.dismissNotice()
        }
        refused(WorkspaceEntry("dir-link", "/w/dir-link", isDirectory = true))
        refused(WorkspaceEntry("file-link", "/w/file-link", isDirectory = false))
        refused(WorkspaceEntry("a%20b.txt", "/w/a%20b.txt", isDirectory = false))
        host.readsFail = true
        refused(note)
        refused(WorkspaceEntry("src", "/w/src", isDirectory = true))
    }

    @Test
    fun `a plugin turned off under the screen isn't a delete`() {
        host.put(note.path, "one")
        host.onPost = { _, _ -> refuse(404, "Plugin not found") }
        confirm(WorkspaceDialog.Delete(target, note))
        assertEquals("Plugin not found", edits.notice!!.message)
        assertFalse(edits.change!!.succeeded)
    }

    @Test
    fun `nothing is made in a folder the host reads as another`() {
        host.folders += "/w/src"
        host.links["/w/link"] = "/w/src"
        confirm(WorkspaceDialog.Create(target, "/w/link", isDirectory = false), "b.txt")
        assertNotNull(edits.dialogError)
        assertTrue(host.posts.isEmpty())
    }

    @Test
    fun `renaming a folder takes what is inside along`() {
        host.folders += "/w/src"
        host.put("/w/src/a.txt", "one")
        confirm(WorkspaceDialog.Rename(target, WorkspaceEntry("src", "/w/src", isDirectory = true)), "lib")
        assertEquals(setOf("/w/lib/a.txt"), host.files.keys.toSet())
    }

    @Test
    fun `a save that landed without an answer counts as saved and is sent once`() {
        val editor = open()
        editor.type("two")
        host.onPost = { _, apply -> apply(); refuse(504, "may still finish") }
        save(editor)
        waitUntil("the editor closes") { edits.editor == null }
        assertEquals(1, host.posts.size)
        assertEquals("two", hosted())
    }

    @Test
    fun `a save that lands late is asked about, never written over`() {
        val editor = open()
        editor.type("two")
        host.onPost = { _, _ -> refuse(504, "may still finish") }
        save(editor)
        assertNotNull(editor.error)
        assertEquals(1, host.posts.size)

        host.onPost = null
        host.put(note.path, "two")
        editor.type("three")
        save(editor)
        assertNotNull(editor.conflict)
        assertEquals("two", hosted())
    }

    @Test
    fun `an unreadable yes and one without a date are checked against the host`() {
        listOf("<html>", """{"ok":true}""").forEach { body ->
            host.posts.clear()
            val editor = open()
            editor.type("two")
            host.onPost = { _, apply -> apply(); answer(body) }
            save(editor)
            waitUntil("the editor closes") { edits.editor == null }
            assertEquals(1, host.posts.size)
        }
    }

    @Test
    fun `a host that went away keeps the text`() {
        val editor = open()
        editor.type("two")
        host.onPost = { _, _ -> host.readsFail = true; refuse(502, "down") }
        save(editor)
        assertNotNull(editor.error)
        assertTrue(editor.hasChanges)
        assertEquals("two", editor.text.text.toString())
        assertEquals(1, host.posts.size)
    }

    @Test
    fun `a file that is gone is said, not made again`() {
        val editor = open()
        editor.type("two")
        host.files.clear()
        save(editor)
        assertEquals("This file is no longer on your Hermes host.", editor.error)
        assertTrue(host.files.isEmpty())
        assertTrue(editor.hasChanges)
    }

    @Test
    fun `a refusal shows the host's words`() {
        val editor = open()
        editor.type("two")
        host.onPost = { _, _ -> refuse(403, "Hermes can't write this file") }
        save(editor)
        assertEquals("Hermes can't write this file", editor.error)
        assertEquals("two", editor.text.text.toString())
        assertEquals(1, host.posts.size)
    }

    @Test
    fun `words typed during a save stay open, a second save waits and nothing closes`() {
        val editor = open()
        editor.type("two")
        val release = CountDownLatch(1)
        host.onPost = { _, apply -> release.await(10, TimeUnit.SECONDS); apply() }
        edits.save()
        edits.save()
        assertTrue(editor.saving)
        edits.closeEditor()
        edits.closeEditor(discarding = true)
        assertNotNull(edits.editor)
        editor.type("two and more")
        release.countDown()
        waitUntil("the save settles") { !editor.saving }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, host.posts.size)
        assertEquals("two", hosted())
        assertNotNull(edits.editor)
        assertTrue(editor.hasChanges)
        host.onPost = null
        save(editor)
        assertEquals("two and more", hosted())
    }

    @Test
    fun `a save that finishes late leaves the next file and its draft open`() {
        val editor = open()
        host.put("/w/b.txt", "bee")
        val next = WorkspaceEntry("b.txt", "/w/b.txt", isDirectory = false, size = 3, modified = host.files["/w/b.txt"]!!.modified)
        editor.type("two")
        edits.changeSeen()
        // The cache is busy, so the save can't drop its old copy yet.
        synchronized(cache) {
            save(editor)
            edits.closeEditor()
            edits.closeViewer()
            edits.view(next, target)
            edits.edit()
            waitUntil("the next editor opens") { edits.editor != null }
            edits.editor!!.type("bee, drafted")
        }
        waitUntil("the save finishes") { edits.change != null && !edits.preparing }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("two", hosted())
        assertEquals("b.txt", edits.viewing!!.entry.name)
        assertEquals("b.txt", edits.editor!!.entry.name)
        assertEquals("bee, drafted", edits.editor!!.text.text.toString())
        assertTrue(edits.editor!!.hasChanges)
    }

    @Test
    fun `a new file opens even when the host doesn't describe it`() {
        host.onPost = { _, apply -> apply(); answer("""{"ok":true}""") }
        cache.store("default", "/w/new.md", preview)
        confirm(WorkspaceDialog.Create(target, "/w", isDirectory = false), "new.md")
        assertNull(cache.loadAny("default", "/w/new.md"))
        waitUntil("the editor opens") { edits.editor != null }
        assertEquals("/w/new.md", edits.editor!!.entry.path)
    }

    @Test
    fun `deleting a folder doesn't wait for its cached copies`() {
        host.folders += "/w/src"
        cache.store("default", "/w/src/a.txt", preview)
        // Another read holds the cache.
        synchronized(cache) {
            confirm(WorkspaceDialog.Delete(target, WorkspaceEntry("src", "/w/src", isDirectory = true)))
            assertNull(edits.dialog)
            assertTrue(edits.change!!.succeeded)
        }
        waitUntil("the copies go") { cache.loadAny("default", "/w/src/a.txt") == null }
    }

    @Test
    fun `leaving with changes asks and leaving without them doesn't`() {
        val editor = open()
        editor.type("two")
        edits.closeEditor()
        assertTrue(editor.confirmsDiscard)
        assertNotNull(edits.editor)
        edits.closeEditor(discarding = true)
        assertNull(edits.editor)
        edits.edit()
        waitUntil("the editor opens") { edits.editor != null }
        edits.closeEditor()
        assertNull(edits.editor)
        assertTrue(host.posts.isEmpty())
    }

    @Test
    fun `a new file opens in the editor`() {
        confirm(WorkspaceDialog.Create(target, "/w", isDirectory = false), " new.md ")
        waitUntil("the editor opens") { edits.editor != null }
        assertEquals("/w/new.md", edits.editor!!.entry.path)
        assertEquals("", host.files["/w/new.md"]!!.text)
    }

    @Test
    fun `a taken name keeps the question open and replaces nothing`() {
        host.put(note.path, "one")
        host.put("/w/b.txt", "other")
        confirm(WorkspaceDialog.Rename(target, note), "b.txt")
        assertNotNull(edits.dialog)
        assertEquals("Something with that name is already there", edits.dialogError)
        assertEquals("other", host.files["/w/b.txt"]!!.text)
        assertNotNull(edits.change)
    }

    @Test
    fun `an unchanged or invalid name sends nothing`() {
        edits.ask(WorkspaceDialog.Rename(target, note))
        edits.confirm("a/b")
        assertNotNull(edits.dialog)
        edits.confirm(" a.txt ")
        assertNull(edits.dialog)
        assertTrue(host.posts.isEmpty())
    }

    @Test
    fun `a delete without an answer is sent once, said and read again`() {
        host.put(note.path, "one")
        host.onPost = { _, _ -> refuse(504, "may still finish") }
        confirm(WorkspaceDialog.Delete(target, note))
        assertEquals(listOf("delete"), host.actions())
        assertNull(edits.dialog)
        assertNotNull(edits.notice)
        assertEquals("/w", edits.change!!.root)
        assertFalse(edits.change!!.succeeded)
    }

    @Test
    fun `renaming or deleting the viewed file closes its viewer`() {
        host.put(note.path, "one")
        edits.view(note, target)
        confirm(WorkspaceDialog.Rename(target, note), "b.txt")
        assertNull(edits.viewing)
        val renamed = WorkspaceEntry("b.txt", "/w/b.txt", isDirectory = false)
        edits.view(renamed, target)
        confirm(WorkspaceDialog.Delete(target, WorkspaceEntry("w", "/w", isDirectory = true)))
        assertNull(edits.viewing)
    }

    @Test
    fun `another dashboard's cached copies are left alone`() {
        host.put(note.path, "one")
        cache.store("default", note.path, preview)
        dashboard = "office"
        confirm(WorkspaceDialog.Delete(target, note))
        assertEquals("old", cache.loadAny("default", note.path)?.text)
        assertTrue(host.files.isEmpty())
    }

    @Test
    fun `an entry whose path or folder the plugin would strip can't be changed`() {
        assertTrue(target.canChange(note))
        listOf("/w/a.txt ", "/w/dir /a.txt").forEach {
            assertFalse(it, target.canChange(WorkspaceEntry("a.txt", it, isDirectory = false)))
        }
        assertFalse(WorkspaceTarget(host.api, "home", "default", "/w ").canChange(note))
    }
}
