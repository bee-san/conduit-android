package app.conduit.android.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * A host text file as the editor holds it: [text] has plain `\n` line ends and
 * no byte order mark, and [encode] puts both back, so a save changes only what
 * was typed.
 */
class WorkspaceDocument private constructor(
    val text: String,
    private val crlf: Boolean,
    private val byteOrderMark: Boolean,
) {
    /** [edited] as the file has it. Pasted line ends follow the file's own. */
    fun encode(edited: String): String {
        val unix = edited.replace("\r\n", "\n").replace('\r', '\n')
        return (if (byteOrderMark) BOM else "") + if (crlf) unix.replace("\n", "\r\n") else unix
    }

    companion object {
        /** The largest file the editor opens; Compose's text field stalls well past it. */
        const val MAX_BYTES = 256 * 1024

        private const val BOM = "\uFEFF"

        /**
         * Null when [bytes] can't be edited without changing more than what is
         * typed: binary, broken UTF-8, or a mix of line ends.
         */
        fun decode(bytes: ByteArray): WorkspaceDocument? {
            if (0.toByte() in bytes) return null
            val raw = try {
                // A new decoder reports bad input instead of replacing it.
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                return null
            }
            val body = raw.removePrefix(BOM)
            val document = WorkspaceDocument(body.replace("\r\n", "\n"), "\r\n" in body, body.length != raw.length)
            return document.takeIf { it.encode(it.text) == raw }
        }

        /** A new entry's name without the spaces around it, or null when the host would refuse it. */
        fun validName(raw: String): String? = raw.trim().takeIf { name ->
            name.isNotEmpty() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == '\u0000' }
        }
    }
}
