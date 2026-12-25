package app.conduit.android.ui

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.conduit.android.data.AnimatedPicture
import app.conduit.android.data.AnimatedPictureTest.Companion.ApngFrame
import app.conduit.android.data.AnimatedPictureTest.Companion.GifFrame
import app.conduit.android.data.AnimatedPictureTest.Companion.apng
import app.conduit.android.data.AnimatedPictureTest.Companion.gif
import app.conduit.android.data.AnimatedPictureTest.Companion.png
import app.conduit.android.data.AnimatedPictureTest.Companion.solid
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

/** What Choose GIF or Video makes of each kind of file (iOS `AnimatedAvatar.pick`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class MovingPicturePickerTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun pick(bytes: ByteArray, limit: Int = 1_000_000): PickedPicture {
        val uri = Uri.parse("content://pictures/one")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return runBlocking { MovingPicturePicker.pick(context, uri, limit) }
    }

    private fun animation(picked: PickedPicture) = checkNotNull(AnimatedPicture.parse((picked as PickedPicture.Ready).png))

    @Test fun `a GIF becomes a square animated PNG`() {
        val picture = animation(pick(gif(2, 1, GifFrame(listOf(0, 0), delay = 7), GifFrame(listOf(1, 1), delay = 9))))
        assertEquals(256 to 256, picture.width to picture.height)
        assertEquals(listOf(70, 90), picture.frames.map { it.delayMs })
    }

    @Test fun `a long GIF keeps its first three seconds`() {
        val picture = animation(pick(gif(1, 1, *Array(20) { GifFrame(listOf(it % 4), delay = 50) })))
        assertEquals(6, picture.frames.size)
    }

    @Test fun `a frame that can't be decoded is skipped, and one left is not enough`() {
        val good = ApngFrame(solid(Color.RED, 1))
        val broken = good.copy(data = byteArrayOf(1, 2, 3))
        assertEquals(2, animation(pick(apng(1, good, broken, good))).frames.size)
        assertEquals(PickedPicture.Unreadable, pick(apng(1, good, broken)))
    }

    @Test fun `a still picked there is used as a photo`() {
        val picked = pick(png(solid(Color.BLUE, 40, 20))) as PickedPicture.Ready
        assertFalse(AnimatedPicture.parse(picked.png)!!.isAnimated)
        assertEquals(Color.BLUE, BitmapFactory.decodeByteArray(picked.png, 0, picked.png.size).getPixel(128, 128))
    }

    @Test fun `other moving formats and damaged files are refused`() {
        val webp = "RIFF....WEBPVP8X....".toByteArray() + byteArrayOf(2) + ByteArray(20)
        assertEquals(PickedPicture.Unreadable, pick(webp))
        assertEquals(PickedPicture.Unreadable, pick("....ftypavis".toByteArray() + ByteArray(20)))
        val gif = gif(1, 1, GifFrame(listOf(0)), GifFrame(listOf(1)))
        assertEquals(PickedPicture.Unreadable, pick(gif.copyOf(gif.size - 3)))
    }

    @Test fun `a file or canvas over the limits is too large`() {
        val gif = gif(1, 1, GifFrame(listOf(0)), GifFrame(listOf(1)))
        assertEquals(PickedPicture.TooLarge, pick(gif, limit = gif.size - 1))
        val frame = ApngFrame(solid(Color.RED, 1))
        assertEquals(PickedPicture.TooLarge, pick(apng(3_000, frame, frame)))
    }

    @Test fun `a video becomes a square picture at ten frames a second`() {
        val uri = video(duration = "400", hasVideo = "yes")
        val source = DataSource.toDataSource(context, uri)
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE).forEachIndexed { index, color ->
            ShadowMediaMetadataRetriever.addScaledFrame(source, index * 100_000L, 512, 512, solid(color, 50, 100))
        }
        val picture = animation(runBlocking { MovingPicturePicker.pick(context, uri) })
        assertEquals(List(4) { 100 }, picture.frames.map { it.delayMs })
    }

    @Test fun `a video with no length, no picture or that fails is refused`() {
        val failing = video(duration = "400", hasVideo = "yes")
        ShadowMediaMetadataRetriever.addException(DataSource.toDataSource(context, failing), IllegalStateException("broken"))
        for (uri in listOf(video(null, "yes"), video("400", null), failing)) {
            assertEquals(PickedPicture.Unreadable, runBlocking { MovingPicturePicker.pick(context, uri) })
        }
    }

    private var videos = 0

    private fun video(duration: String?, hasVideo: String?): Uri {
        if (videos++ == 0) Robolectric.setupContentProvider(Videos::class.java, "videos")
        val uri = Uri.parse("content://videos/$videos")
        val source = DataSource.toDataSource(context, uri)
        mapOf(
            MediaMetadataRetriever.METADATA_KEY_DURATION to duration,
            MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO to hasVideo,
        ).forEach { (key, value) -> if (value != null) ShadowMediaMetadataRetriever.addMetadata(source, key, value) }
        return uri
    }

    class Videos : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "video/mp4"
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }
}
