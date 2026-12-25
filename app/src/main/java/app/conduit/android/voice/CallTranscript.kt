package app.conduit.android.voice

import androidx.compose.runtime.mutableStateListOf

/** One spoken line of a call, for its captions, its transcript and the saved call. */
data class CallTranscriptEntry(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    /** When the line was opened, in epoch milliseconds. */
    val at: Long = 0L,
)

/**
 * A live call's lines as they are spoken (iOS `appendTranscript`,
 * `GeminiLiveConversationController.swift`). A line stays open while its
 * engine streams into it; the other side speaking, or the turn's end, settles
 * it. It outlives the call's sheet, so a minimised call keeps its transcript.
 * Main thread only.
 */
class CallTranscript(
    /** Gemini drops the space between some of its reply's chunks: put it back. */
    private val restoresSpaces: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lines = mutableStateListOf<CallTranscriptEntry>()
    private var open: Long? = null
    private val held = mutableSetOf<Long>()
    private var nextId = 1L

    val entries: List<CallTranscriptEntry> get() = lines

    /** The lines no engine adds to any more: every one before the first open line. */
    val settled: List<CallTranscriptEntry> get() = lines.takeWhile { it.id != open && it.id !in held }

    /** The user's words; [spaced] for an engine that sends whole utterances. */
    fun heard(text: String, spaced: Boolean = false) = append(isUser = true, text, spaced)

    fun replied(text: String) = append(isUser = false, text, spaced = false)

    /**
     * A finished utterance named whole (Local Live's turn): it takes the place
     * of what was heard of it so far.
     */
    fun heardWhole(text: String) {
        val said = text.trim()
        if (said.isEmpty()) return
        val last = lines.lastOrNull()
        when {
            last == null || !last.isUser -> add(isUser = true, said)
            last.id == open -> lines[lines.lastIndex] = last.copy(text = said)
            last.text != said -> add(isUser = true, said)
        }
        settle()
    }

    /** Opens a line for an engine whose two sides can speak at once (GPT-Live): [revise] it until [close]. */
    fun hold(isUser: Boolean, text: String): Long {
        add(isUser, text.trim())
        open = null
        return lines.last().id.also { held += it }
    }

    fun revise(id: Long, text: String) {
        val index = lines.indexOfFirst { it.id == id }
        if (index >= 0) lines[index] = lines[index].copy(text = text.trim())
    }

    /** A held line is finished; one that turned out to be a noise isn't [keep]t. */
    fun close(id: Long, keep: Boolean) {
        held -= id
        if (!keep) lines.removeAll { it.id == id }
    }

    /** Nothing more is added to any line. */
    fun settle() {
        open = null
        held.clear()
    }

    private fun append(isUser: Boolean, text: String, spaced: Boolean) {
        val last = lines.lastOrNull()
        if (last != null && last.id == open && last.isUser == isUser) {
            val joined = when {
                spaced -> last.text + " " + text.trim()
                restoresSpaces && !isUser -> join(last.text, text)
                else -> last.text + text
            }
            lines[lines.lastIndex] = last.copy(text = joined)
            return
        }
        val opening = text.trimStart()
        if (opening.isEmpty()) return
        // Local Live can transcribe an utterance after naming it whole.
        if (spaced && last != null && last.isUser && last.text == opening.trim()) return
        add(isUser, opening)
    }

    private fun add(isUser: Boolean, text: String) {
        val entry = CallTranscriptEntry(id = nextId++, isUser = isUser, text = text, at = now())
        lines.add(entry)
        open = entry.id
    }

    companion object {
        /**
         * Gemini streams word-sized chunks and sometimes drops the space
         * between two of them ("you" + "please"): put it back where both
         * sides are words of a script that uses spaces (iOS
         * `joinTranscriptChunk`).
         */
        internal fun join(existing: String, chunk: String): String {
            val last = existing.lastOrNull() ?: return existing + chunk
            val first = chunk.firstOrNull() ?: return existing + chunk
            if (last.isWhitespace() || first.isWhitespace()) return existing + chunk
            val needsSpace = when {
                isSpacedWord(last) -> isSpacedWord(first)
                last in ".,!?;:" -> first.isLetter() && isSpacedWord(first)
                else -> false
            }
            return if (needsSpace) "$existing $chunk" else existing + chunk
        }

        private fun isSpacedWord(c: Char): Boolean = c.isLetterOrDigit() && when (c.code) {
            in 0x0E00..0x0EFF, in 0x1000..0x109F, in 0x1780..0x17FF, in 0x3040..0x30FF,
            in 0x3400..0x4DBF, in 0x4E00..0x9FFF, in 0xF900..0xFAFF, in 0xFF66..0xFF9F -> false
            else -> true
        }
    }
}
