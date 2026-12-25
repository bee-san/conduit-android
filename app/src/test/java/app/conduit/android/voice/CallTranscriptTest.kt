package app.conduit.android.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class CallTranscriptTest {
    private var clock = 1_000L
    private val transcript = CallTranscript(restoresSpaces = true, now = { clock })

    private fun lines() = transcript.entries.map { (if (it.isUser) "U:" else "H:") + it.text }

    @Test fun `streamed words join one line until the other side speaks`() {
        transcript.heard(" What's")
        clock = 2_000L
        transcript.heard(" the time?")
        transcript.replied("It is")
        transcript.replied(" noon.")

        assertEquals(listOf("U:What's the time?", "H:It is noon."), lines())
        // A line keeps the time it was opened at.
        assertEquals(listOf(1_000L, 2_000L), transcript.entries.map { it.at })
    }

    @Test fun `only the open line is left out of the settled ones`() {
        transcript.heard("Hello")
        assertEquals(emptyList<CallTranscriptEntry>(), transcript.settled)
        transcript.replied("Hi")
        assertEquals(listOf("Hello"), transcript.settled.map { it.text })
        transcript.settle()
        assertEquals(listOf("Hello", "Hi"), transcript.settled.map { it.text })
    }

    @Test fun `the same side starts a new line after a turn ended`() {
        transcript.replied("First.")
        transcript.settle()
        transcript.replied("Second.")
        assertEquals(listOf("H:First.", "H:Second."), lines())
    }

    @Test fun `a space Gemini dropped between two words of a reply is put back`() {
        assertEquals("you please", CallTranscript.join("you", "please"))
        assertEquals("Done. Next", CallTranscript.join("Done.", "Next"))
        assertEquals("it's", CallTranscript.join("it", "'s"))
        assertEquals("3.5", CallTranscript.join("3.", "5"))
        assertEquals("今日は", CallTranscript.join("今日", "は"))
        assertEquals("one two", CallTranscript.join("one ", "two"))
    }

    @Test fun `blank chunks open no line`() {
        transcript.heard("  ")
        transcript.replied("")
        assertEquals(emptyList<String>(), lines())
    }

    @Test fun `both sides can hold a line open at once`() {
        val user = transcript.hold(isUser = true, " Turn on")
        val model = transcript.hold(isUser = false, "Sure")
        transcript.revise(user, "Turn on the light")
        transcript.revise(model, "Sure.")
        assertEquals(listOf("U:Turn on the light", "H:Sure."), lines())
        transcript.close(model, keep = true)
        assertEquals("the user's line may still change", emptyList<CallTranscriptEntry>(), transcript.settled)
        transcript.close(user, keep = true)
        assertEquals(2, transcript.settled.size)
        transcript.close(transcript.hold(isUser = true, "."), keep = false)
        assertEquals("a noise", 2, transcript.entries.size)
    }

    @Test fun `a whole utterance takes the place of what was heard of it`() {
        transcript.heard("what is", spaced = true)
        transcript.heard("the wether", spaced = true)
        transcript.heardWhole("What is the weather?")
        // Its transcription arriving late is the same utterance.
        transcript.heard("What is the weather?", spaced = true)
        transcript.heardWhole("What is the weather?")
        assertEquals(listOf("U:What is the weather?"), lines())
    }
}
