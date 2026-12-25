package app.conduit.android.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The editor's text against the file's bytes: nothing but what was typed may change. */
class WorkspaceDocumentTest {

    @Test
    fun `an untouched file goes back byte for byte`() {
        listOf("", "a", "a\n", "a\nb", "a\r\nb\r\n", "\r\n", "\uFEFFa\n", "\uFEFFa\r\nb", "\uFEFF", "ñ 漢 🙂\n").forEach { file ->
            val bytes = file.toByteArray()
            val document = WorkspaceDocument.decode(bytes)!!
            assertArrayEquals(file, bytes, document.encode(document.text).toByteArray())
        }
    }

    @Test
    fun `the editor sees plain line ends and no byte order mark`() {
        assertEquals("a\nb\n", WorkspaceDocument.decode("\uFEFFa\r\nb\r\n".toByteArray())!!.text)
    }

    @Test
    fun `typed and pasted line ends follow the file's`() {
        assertEquals("a\r\nb\r\nc", WorkspaceDocument.decode("a\r\n".toByteArray())!!.encode("a\nb\r\nc"))
        assertEquals("a\nb\nc", WorkspaceDocument.decode("a\n".toByteArray())!!.encode("a\nb\r\nc"))
    }

    @Test
    fun `binary, broken and mixed files can't be edited`() {
        listOf(
            byteArrayOf(97, 0, 98),
            byteArrayOf(0xC3.toByte(), 0x28),
            byteArrayOf(97, 0xE2.toByte(), 0x82.toByte()),
            "a\r\nb\n".toByteArray(),
            "a\rb".toByteArray(),
            "a\r\nb\rc".toByteArray(),
        ).forEach { assertNull(WorkspaceDocument.decode(it)) }
    }

    @Test
    fun `a name is trimmed and never leads out of its folder`() {
        assertEquals("a b.txt", WorkspaceDocument.validName("  a b.txt "))
        listOf("", "  ", ".", "..", "a/b", "a\\b", "a\u0000").forEach { assertNull(WorkspaceDocument.validName(it)) }
    }
}
