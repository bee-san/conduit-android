package app.conduit.android.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Folder tab's parsers, after iOS `WorkspaceFiles.swift:60-160,340-470`. */
class WorkspaceFilesTest {

    @Test
    fun `a listing carries the plugin's sizes, dates and truncation`() {
        val listing = WorkspaceParse.listing(
            Json.parseToJsonElement(
                """
                {"path":"/w/atlas","truncated":true,"entries":[
                  {"name":"src","path":"/w/atlas/src","isDirectory":true,"mtime":1770000000},
                  {"name":"main.py","path":"/w/atlas/main.py","isDirectory":false,"size":2048,"mtime":1770000100}
                ]}
                """,
            ),
            askedPath = "/w/atlas",
        )!!

        assertEquals("/w/atlas", listing.path)
        assertTrue(listing.truncated)
        assertEquals(2, listing.entries.size)
        val folder = listing.entries.first()
        assertTrue(folder.isDirectory)
        assertEquals(1770000000.0, folder.modified!!, 0.0)
        assertNull(folder.size)
        val file = listing.entries.last()
        assertEquals(2048L, file.size)
        assertEquals(1770000100.0, file.modified!!, 0.0)
    }

    @Test
    fun `a listing without entries is malformed and a row needs name and path`() {
        assertNull(WorkspaceParse.listing(Json.parseToJsonElement("""{"path":"/w"}"""), "/w"))
        val entries = WorkspaceParse.entries(
            Json.parseToJsonElement("""{"entries":[{"name":"","path":"/w/a"},{"path":"/w/b"},{"name":"c"},"x"]}"""),
        )
        assertTrue(entries.isEmpty())
    }

    @Test
    fun `hermes' own listing sorts folders first, then names`() {
        val entries = WorkspaceParse.fsEntries(
            Json.parseToJsonElement(
                """
                {"entries":[
                  {"name":"zeta.txt","path":"/w/zeta.txt"},
                  {"name":"beta","path":"/w/beta","isDirectory":true},
                  {"name":"Alpha.txt","path":"/w/Alpha.txt"},
                  {"name":"alpha","path":"/w/alpha","isDirectory":true}
                ]}
                """,
            ),
        )
        assertEquals(listOf("alpha", "beta", "Alpha.txt", "zeta.txt"), entries.map { it.name })
    }

    @Test
    fun `a read-text answer keeps the host's fields`() {
        val preview = WorkspaceParse.preview(
            Json.parseToJsonElement(
                """
                {"path":"/w/atlas/main.py","binary":false,"byteSize":42,"language":"python",
                 "mimeType":"text/x-python","text":"print(1)\n","truncated":true}
                """,
            ),
        )!!

        assertEquals("/w/atlas/main.py", preview.resolvedPath)
        assertFalse(preview.binary)
        assertEquals(42L, preview.byteSize)
        assertEquals("python", preview.language)
        assertEquals("text/x-python", preview.mimeType)
        assertEquals("print(1)\n", preview.text)
        assertTrue(preview.truncated)
    }

    @Test
    fun `a read-text answer without fields defaults as iOS does`() {
        val preview = WorkspaceParse.preview(Json.parseToJsonElement("""{}"""))!!
        assertNull(preview.resolvedPath)
        assertFalse(preview.binary)
        assertEquals(0L, preview.byteSize)
        assertEquals("text", preview.language)
        assertEquals("text/plain", preview.mimeType)
        assertEquals("", preview.text)
        assertFalse(preview.truncated)
        assertNull(WorkspaceParse.preview(Json.parseToJsonElement("[]")))
    }

    @Test
    fun `a row keeps the spaces around its name and path`() {
        val row = WorkspaceParse.entry(Json.parseToJsonElement("""{"name":"a.txt ","path":"/w/a.txt "}"""))!!
        assertEquals("a.txt ", row.name)
        assertEquals("/w/a.txt ", row.path)
    }

    @Test
    fun `a path the plugin would strip isn't exact`() {
        listOf("/w/a.txt", "/w/a b.txt", "/w/dir /a.txt").forEach { assertTrue(it, WorkspacePaths.isExact(it)) }
        listOf("", "/w/a.txt ", " /w", "/w/a\n", "/w/a\u00a0", "/w/a\u0085").forEach { assertFalse(it, WorkspacePaths.isExact(it)) }
    }
}
