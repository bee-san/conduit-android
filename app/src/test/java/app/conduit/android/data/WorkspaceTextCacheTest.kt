package app.conduit.android.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Opened workspace text kept on device, validated against the listing entry. */
class WorkspaceTextCacheTest {

    private lateinit var root: File
    private var now = 100_000L

    @Before fun setUp() {
        root = Files.createTempDirectory("workspace-cache-test").toFile()
        now = 100_000L
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun cache(maxBytes: Long = WorkspaceTextCache.MAX_BYTES) =
        WorkspaceTextCache(root, maxBytes = maxBytes, clock = { now })

    private fun preview(text: String, byteSize: Long = text.length.toLong()) = WorkspaceFilePreview(
        resolvedPath = "/w/file.txt",
        binary = false,
        byteSize = byteSize,
        language = "text",
        mimeType = "text/plain",
        text = text,
        truncated = false,
    )

    @Test
    fun `a stored preview hits for the same profile and path`() {
        val kept = preview("hello\nworld")
        assertTrue(cache().store("default", "/w/file.txt", kept, entrySize = 11L, entryModified = 7.0))

        assertEquals(kept, cache().load("default", "/w/file.txt", entrySize = 11L, entryModified = 7.0))
        assertNull(cache().load("work", "/w/file.txt", entrySize = 11L, entryModified = 7.0))
        assertNull(cache().load("default", "/w/other.txt"))
    }

    @Test
    fun `a copy is stale when the listing size moved`() {
        // Fetch-time listing had no size: the served byteSize is the record.
        cache().store("default", "/w/file.txt", preview("hello", byteSize = 5L))
        assertEquals("hello", cache().load("default", "/w/file.txt", entrySize = 5L)?.text)
        assertNull(cache().load("default", "/w/file.txt", entrySize = 6L))

        // Fetch-time listing had a size: it is the record.
        cache().store("default", "/w/file.txt", preview("hello!", byteSize = 99L), entrySize = 6L)
        assertEquals("hello!", cache().load("default", "/w/file.txt", entrySize = 6L)?.text)
        assertNull(cache().load("default", "/w/file.txt", entrySize = 7L))
    }

    @Test
    fun `a copy is stale when the listing date moved`() {
        cache().store("default", "/w/file.txt", preview("hello"), entryModified = 7.0)
        assertEquals("hello", cache().load("default", "/w/file.txt", entryModified = 7.0)?.text)
        assertNull(cache().load("default", "/w/file.txt", entryModified = 8.0))
        // A listing carrying only a date cannot stale a dateless fetch on size.
        cache().store("default", "/w/file.txt", preview("hello"))
        assertEquals("hello", cache().load("default", "/w/file.txt", entryModified = 8.0)?.text)
    }

    @Test
    fun `a listing with neither size nor date still hits`() {
        cache().store("default", "/w/file.txt", preview("hello"))
        assertEquals("hello", cache().load("default", "/w/file.txt")?.text)
    }

    @Test
    fun `offline fallback serves the stale copy instead of nothing`() {
        cache().store("default", "/w/file.txt", preview("hello"), entrySize = 5L, entryModified = 7.0)
        assertNull(cache().load("default", "/w/file.txt", entrySize = 99L, entryModified = 9.0))
        assertEquals("hello", cache().loadAny("default", "/w/file.txt")?.text)
        assertNull(cache().loadAny("default", "/w/never-opened.txt"))
    }

    @Test
    fun `binaries and oversize previews are not kept`() {
        val binary = preview("", byteSize = 3L).copy(binary = true)
        assertFalse(cache().store("default", "/w/bin.dat", binary))
        assertNull(cache().loadAny("default", "/w/bin.dat"))

        assertFalse(cache(maxBytes = 100L).store("default", "/w/big.txt", preview("x".repeat(500))))
        assertNull(cache(maxBytes = 100L).loadAny("default", "/w/big.txt"))
    }

    @Test
    fun `paths collide only when profile and path both match`() {
        cache().store("default", "/a/file.txt", preview("one"))
        cache().store("default", "/b/file.txt", preview("two"))
        cache().store("work", "/a/file.txt", preview("three"))

        assertEquals("one", cache().loadAny("default", "/a/file.txt")?.text)
        assertEquals("two", cache().loadAny("default", "/b/file.txt")?.text)
        assertEquals("three", cache().loadAny("work", "/a/file.txt")?.text)
    }

    @Test
    fun `the cap evicts the least recently opened file whole`() {
        val cache = cache(maxBytes = 10_000L)
        val text = "x".repeat(4_000)
        assertTrue(cache.store("default", "/w/a.txt", preview(text)))
        now += 1_000L
        assertTrue(cache.store("default", "/w/b.txt", preview(text)))
        // Opening a refreshes its recency, so b is now the oldest.
        now += 1_000L
        assertEquals(text, cache.load("default", "/w/a.txt")?.text)
        now += 1_000L
        assertTrue(cache.store("default", "/w/c.txt", preview(text)))

        assertEquals(text, cache.loadAny("default", "/w/a.txt")?.text)
        assertNull(cache.loadAny("default", "/w/b.txt"))
        assertEquals(text, cache.loadAny("default", "/w/c.txt")?.text)
    }

    @Test
    fun `a corrupt copy reads as missing and is removed`() {
        cache().store("default", "/w/file.txt", preview("hello"))
        val file = root.listFiles()!!.single { it.name.endsWith(".json") }
        file.writeText("{not json")

        assertNull(cache().loadAny("default", "/w/file.txt"))
        assertFalse(file.exists())
    }

    @Test
    fun `remove forgets one preview`() {
        cache().store("default", "/w/file.txt", preview("hello"))
        cache().remove("default", "/w/file.txt")
        assertNull(cache().loadAny("default", "/w/file.txt"))
    }

    @Test
    fun `removing a folder forgets the previews inside it only`() {
        listOf("/w/src/a.txt", "/w/src/deep/b.txt", "/w/src2/c.txt").forEach { cache().store("default", it, preview("x")) }
        cache().store("work", "/w/src/a.txt", preview("x"))

        cache().removeUnder("default", "/w/src")

        assertNull(cache().loadAny("default", "/w/src/a.txt"))
        assertNull(cache().loadAny("default", "/w/src/deep/b.txt"))
        assertEquals("x", cache().loadAny("default", "/w/src2/c.txt")?.text)
        assertEquals("x", cache().loadAny("work", "/w/src/a.txt")?.text)
    }
}
