package app.conduit.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.testTag
import app.conduit.android.data.AnimatedPicture
import app.conduit.android.data.AnimatedPicturePainter
import app.conduit.android.data.BotManagement
import app.conduit.android.ui.orbs.rememberDeviceMotionAllowed
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Every moving face decodes on this one thread. */
private val frameDispatcher = Dispatchers.Default.limitedParallelism(1)

/** Stored pictures are 256 px; a larger one than this from the server stays still. */
private const val MAX_STORED_EDGE = 1024

/**
 * A bot's picture: [moving]'s frames (iOS `AnimatedAvatarFrames`), or [still]
 * when device motion is off, it is out of view, or [moving] is null, a still
 * or damaged. Unlike iOS a frame takes the still's place instead of covering
 * it, so the still never shows through a transparent one.
 */
@Composable
internal fun BotPicture(still: ImageBitmap, moving: ByteArray?, contentDescription: String) {
    if (moving == null || !rememberDeviceMotionAllowed()) {
        Image(still, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        return
    }
    var visible by remember { mutableStateOf(false) }
    val frame by produceState<ImageBitmap?>(null, moving, visible) {
        value = null
        if (visible) playFrames(moving) { value = it }
    }
    Image(
        frame ?: still,
        contentDescription,
        Modifier.fillMaxSize()
            .onVisibilityChanged(minFractionVisible = 0.01f) { visible = it }
            .then(if (frame != null) Modifier.testTag("movingPicture") else Modifier),
        contentScale = ContentScale.Crop,
    )
}

/**
 * Shows each frame in a loop until cancelled; a damaged one ends it with null.
 * A still shows null too, which clears a frame the picture before it left late.
 */
internal suspend fun playFrames(bytes: ByteArray, show: (ImageBitmap?) -> Unit): Unit = withContext(frameDispatcher) {
    try {
        val picture = AnimatedPicture.parse(bytes)?.takeIf { it.isAnimated && it.fits(MAX_STORED_EDGE) }
            ?: return@withContext show(null)
        val painter = AnimatedPicturePainter(picture)
        while (true) {
            for (frame in picture.frames) {
                val started = System.nanoTime()
                // A copy: the screen may still be drawing the one before.
                val shown = painter.draw(frame)?.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext show(null)
                show(shown.asImageBitmap())
                val spentMs = (System.nanoTime() - started) / 1_000_000
                delay((frame.delayMs - spentMs).coerceAtLeast(1)) // Never 0, so it always suspends.
            }
        }
    } catch (e: OutOfMemoryError) {
        show(null)
    }
}

/** What Choose GIF or Video gave. */
internal sealed interface PickedPicture {
    /** An animated PNG, or the normalized PNG of a still picked there. */
    class Ready(val png: ByteArray) : PickedPicture
    data object Unreadable : PickedPicture
    data object TooLarge : PickedPicture
}

/** Turns a picked GIF, APNG or video into the looping square APNG Hermes stores (iOS `AnimatedAvatar`). */
internal object MovingPicturePicker {
    private const val MAX_PICKED_BYTES = 32 * 1024 * 1024
    private const val MAX_PICKED_EDGE = 2048
    private const val VIDEO_EDGE = 512
    private const val VIDEO_FRAME_MS = 100

    suspend fun pick(context: Context, uri: Uri, maxPickedBytes: Int = MAX_PICKED_BYTES): PickedPicture = withContext(Dispatchers.IO) {
        try {
            if (context.contentResolver.getType(uri)?.startsWith("video/") == true) return@withContext encoded(videoFrames(context, uri))
            val bytes = read(context, uri, maxPickedBytes) ?: return@withContext PickedPicture.TooLarge
            if (isUnsupportedAnimation(bytes)) return@withContext PickedPicture.Unreadable
            if (AnimatedPicture.isGif(bytes) || AnimatedPicture.isPng(bytes)) {
                val picture = AnimatedPicture.parse(bytes) ?: return@withContext PickedPicture.Unreadable
                if (picture.isAnimated) {
                    return@withContext if (picture.fits(MAX_PICKED_EDGE)) encoded(pictureFrames(picture)) else PickedPicture.TooLarge
                }
            }
            BotPictureNormalizer.png(context, uri)?.let { PickedPicture.Ready(it) } ?: PickedPicture.Unreadable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PickedPicture.Unreadable
        } catch (e: OutOfMemoryError) {
            PickedPicture.Unreadable
        }
    }

    private suspend fun encoded(frames: List<Pair<Bitmap, Int>>): PickedPicture =
        if (frames.size < 2) PickedPicture.Unreadable
        else AnimatedPicture.encode(frames)?.let { PickedPicture.Ready(it) } ?: PickedPicture.TooLarge

    /** The picked file, or null when it is over [limit]. */
    private suspend fun read(context: Context, uri: Uri, limit: Int): ByteArray? =
        checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(chunk)
                if (count < 0) break
                if (out.size() + count > limit) return null
                out.write(chunk, 0, count)
            }
            out.toByteArray()
        }

    /** An animated WebP, or a HEIF or AVIF image sequence: refused rather than flattened to one frame. */
    private fun isUnsupportedAnimation(bytes: ByteArray): Boolean {
        if (bytes.size < 21) return false
        fun text(at: Int) = String(bytes, at, 4, Charsets.ISO_8859_1)
        val webp = text(0) == "RIFF" && text(8) == "WEBP" && text(12) == "VP8X" && bytes[20].toInt() and 2 != 0
        return webp || (text(4) == "ftyp" && text(8) in setOf("msf1", "hevc", "hevx", "avis"))
    }

    /** The first seconds' frames, squared. Only the ones kept stay in memory, and one that can't be decoded is skipped. */
    private suspend fun pictureFrames(picture: AnimatedPicture): List<Pair<Bitmap, Int>> {
        val delays = picture.frames.map { it.delayMs }
        val count = AnimatedPicture.countWithinLimit(delays)
        val kept = AnimatedPicture.thinned(delays.take(count), AnimatedPicture.MAX_FRAMES).toMap()
        val painter = AnimatedPicturePainter(picture)
        return picture.frames.take(count).mapIndexedNotNull { index, frame ->
            currentCoroutineContext().ensureActive()
            val shown = painter.draw(frame)
            val delay = kept[index]
            if (shown == null || delay == null) null else AnimatedPicture.squared(shown, BotManagement.AVATAR_EDGE) to delay
        }
    }

    /** A video's first seconds at 10 fps, read by Uri one frame at a time; its sound is never opened. */
    private suspend fun videoFrames(context: Context, uri: Uri): List<Pair<Bitmap, Int>> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            check(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            val duration = checkNotNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            check(duration > 0)
            val length = duration.coerceAtMost(AnimatedPicture.MAX_DURATION_MS.toLong()).toInt()
            val count = (length / VIDEO_FRAME_MS).coerceAtLeast(2)
            return (0 until count).mapNotNull { index ->
                currentCoroutineContext().ensureActive()
                val timeUs = index * length * 1000L / count
                // Both turn the frame upright and keep its shape.
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, VIDEO_EDGE, VIDEO_EDGE)
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }
                frame?.let { AnimatedPicture.squared(it, BotManagement.AVATAR_EDGE).also { _ -> it.recycle() } to length / count }
            }
        } finally {
            runCatching { retriever.release() }
        }
    }
}
