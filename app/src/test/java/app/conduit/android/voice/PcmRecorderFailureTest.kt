package app.conduit.android.voice

import android.app.Application
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PcmRecorderFailureTest {
    @After fun tearDown() = ShadowAudioRecord.clearSource()

    /** A recording that goes on for hours must notice when the microphone goes away. */
    @Test fun aMicrophoneThatStopsWorkingIsReported() {
        var reads = 0
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInByteArray(audioData: ByteArray, offsetInBytes: Int, sizeInBytes: Int, isBlocking: Boolean): Int {
                if (++reads > 3) { Thread.sleep(5); return -1 }
                audioData.fill(40, offsetInBytes, offsetInBytes + sizeInBytes)
                return sizeInBytes
            }
        })
        val reported = CountDownLatch(1)
        val recorder = PcmRecorder(onDeadInput = reported::countDown, keepsAudio = false)
        assertTrue(recorder.start())
        assertTrue(reported.await(10, TimeUnit.SECONDS))
        recorder.cancel()
    }
}
