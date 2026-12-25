package app.conduit.android.voice.live

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The small copy of a call's photo that Gemini and Qwen are sent (iOS `LiveVoicePhotoFrame`). Qwen refuses
 * a picture over 256 KB once Base64-encoded and asks for 720p; Gemini takes the same frame.
 */
object LiveVoicePhotoFrame {
    const val MAXIMUM_BYTES = 190_000
    private val LONGEST_SIDES = listOf(1280, 960, 640)
    private val QUALITIES = listOf(70, 50, 35)

    /** A JPEG of [photo] within the limits, or null when even the smallest try isn't. */
    fun jpeg(photo: Bitmap): ByteArray? {
        for (side in LONGEST_SIDES) {
            val factor = min(1f, side.toFloat() / max(photo.width, photo.height))
            val scaled = Bitmap.createScaledBitmap(
                photo,
                (photo.width * factor).roundToInt().coerceAtLeast(1),
                (photo.height * factor).roundToInt().coerceAtLeast(1),
                true,
            )
            for (quality in QUALITIES) {
                val out = ByteArrayOutputStream()
                if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= MAXIMUM_BYTES) return out.toByteArray()
            }
        }
        return null
    }
}
