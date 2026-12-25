package app.conduit.android.voice.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAudioBacklogTest {
    private val limit = GeminiLiveSession.MAX_QUEUED_AUDIO_BYTES

    @Test fun `audio past the limit is dropped`() {
        val backlog = LiveAudioBacklog()
        assertTrue(backlog.admitsAudio(limit))
        assertFalse(backlog.admitsAudio(limit + 1))
    }

    @Test fun `audio waits behind a photo, but isn't late for the rest of the call`() {
        val backlog = LiveAudioBacklog()
        backlog.photoQueued(250_000)
        assertTrue(backlog.admitsAudio(250_000))
        backlog.audioQueued(100_000)
        // Some of the photo is still going out.
        assertTrue(backlog.admitsAudio(100_001))
        // Now only audio waits, and more of it than a call may be behind.
        assertFalse(backlog.admitsAudio(100_000))
        assertFalse(backlog.admitsAudio(limit + 1))
        assertTrue(backlog.admitsAudio(limit))
    }
}
