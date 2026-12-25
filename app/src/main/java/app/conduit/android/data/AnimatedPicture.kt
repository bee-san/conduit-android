package app.conduit.android.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One frame of an [AnimatedPicture]; [still] builds it as a picture file of its own, null when its data is damaged. */
class AnimatedFrame(
    /** Where it goes on the canvas. */
    val area: Rect,
    val delayMs: Int,
    val dispose: Dispose,
    /** Drawn over what is there; false replaces it, transparency included. */
    val blends: Boolean,
    val still: () -> ByteArray?,
) {
    /** What happens to its area before the next frame. */
    enum class Dispose { Keep, Clear, Restore }
}

/**
 * Moving bot pictures (iOS `AnimatedAvatar`). Hermes stores PNG, JPEG or WebP
 * up to 2 MB, so a GIF or video becomes a looping square animated PNG (APNG):
 * a reader that knows only stills shows its first frame.
 *
 * GIF and APNG are read the same way: each frame is wrapped as a still file
 * [BitmapFactory] decodes, and [AnimatedPicturePainter] puts them together.
 */
class AnimatedPicture private constructor(val width: Int, val height: Int, val frames: List<AnimatedFrame>) {
    val isAnimated: Boolean get() = frames.size > 1

    /** Whether the canvas and every frame are at most [edge] px a side, checked before decoding any. */
    fun fits(edge: Int): Boolean =
        maxOf(width, height) <= edge && frames.all { maxOf(it.area.width(), it.area.height()) <= edge }

    companion object {
        /** Under Hermes' 2 MB cap, with room for the base64 every fetch sends. */
        const val MAX_BYTES = 1_500_000
        const val MAX_DURATION_MS = 3_000
        const val MAX_FRAMES = 36

        /** Edge and frame count, tried in order until the picture fits: a smaller face before fewer frames. */
        private val ATTEMPTS = listOf(256 to 36, 192 to 36, 160 to 36, 192 to 18, 160 to 18, 128 to 18)
        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        fun isGif(bytes: ByteArray): Boolean = bytes.size > 6 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "GIF8"

        fun isPng(bytes: ByteArray): Boolean =
            bytes.size > 8 && bytes.copyOf(8).contentEquals(PNG_SIGNATURE)

        /** A GIF's or PNG's frames, none for a plain PNG. Null for a damaged file or another format. */
        fun parse(bytes: ByteArray): AnimatedPicture? = try {
            when {
                isGif(bytes) -> parseGif(bytes)
                isPng(bytes) -> parsePng(bytes)
                else -> null
            }
        } catch (e: RuntimeException) {
            null // A length or size that points outside the file.
        }

        /** Browsers and iOS show a frame this short at 10 fps. */
        fun normalDelay(ms: Int): Int = if (ms < 20) 100 else ms

        /** How many frames start within [MAX_DURATION_MS]. */
        fun countWithinLimit(delays: List<Int>): Int {
            var elapsed = 0
            return delays.takeWhile { delay -> (elapsed < MAX_DURATION_MS).also { elapsed += delay } }.size
        }

        /** At most [limit] frames as index to delay: a kept one takes the time of those dropped after it. */
        fun thinned(delays: List<Int>, limit: Int): List<Pair<Int, Int>> {
            val step = ((delays.size + limit - 1) / limit).coerceAtLeast(1)
            return delays.chunked(step).mapIndexed { index, group -> index * step to group.sum() }
        }

        /** The largest attempt within [maxBytes], from square frames and their delays; null when none fits. */
        suspend fun encode(frames: List<Pair<Bitmap, Int>>, maxBytes: Int = MAX_BYTES): ByteArray? {
            for ((edge, limit) in ATTEMPTS) {
                val kept = thinned(frames.map { it.second }, limit).map { (index, delay) -> frames[index].first to delay }
                apng(kept, edge).takeIf { it.size <= maxBytes }?.let { return it }
            }
            return null
        }

        /** [source]'s center square at [edge] px, halved step by step: one long reduction skips pixels. */
        fun squared(source: Bitmap, edge: Int): Bitmap {
            val (x, y, side) = requireNotNull(BotAvatarImage.centerCrop(source.width, source.height))
            var from = source
            var area = Rect(x, y, x + side, y + side)
            do {
                val size = if (area.width() >= edge * 2) area.width() / 2 else edge
                val smaller = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val whole = Rect(0, 0, size, size)
                Canvas(smaller).drawBitmap(from, area, whole, Paint(Paint.FILTER_BITMAP_FLAG))
                if (from !== source) from.recycle()
                from = smaller
                area = whole
            } while (size > edge)
            return from
        }

        private fun parseGif(bytes: ByteArray): AnimatedPicture {
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun byte() = input.get().toInt() and 0xFF
            fun short() = input.short.toInt() and 0xFFFF
            fun take(length: Int) = ByteArray(length).also { input.get(it) }
            fun colors(flags: Int) = if (flags and 0x80 != 0) take(3 shl ((flags and 7) + 1)) else null
            fun skipBlocks() {
                while (true) {
                    val length = byte()
                    if (length == 0) return
                    input.position(input.position() + length)
                }
            }

            input.position(6)
            val width = short()
            val height = short()
            val screenFlags = byte()
            input.position(13)
            val globalColors = colors(screenFlags)
            require(width > 0 && height > 0)

            val frames = mutableListOf<AnimatedFrame>()
            // The graphic control before a frame: its flags, delay and transparent color.
            var control = 0
            var delay = 0
            var transparent = 0
            // Many GIFs end without their trailer (0x3B).
            while (input.hasRemaining()) {
                when (byte()) {
                    0x21 -> {
                        if (byte() == 0xF9) {
                            require(byte() == 4)
                            control = byte()
                            delay = short() * 10
                            transparent = byte()
                        }
                        skipBlocks()
                    }
                    0x2C -> {
                        val left = short()
                        val top = short()
                        val frameWidth = short()
                        val frameHeight = short()
                        val flags = byte()
                        require(frameWidth > 0 && frameHeight > 0)
                        val table = colors(flags) ?: globalColors
                        val start = input.position()
                        byte() // LZW code size.
                        skipBlocks()
                        val end = input.position()
                        val transparency = control and 1
                        val color = transparent
                        frames += AnimatedFrame(
                            area = Rect(left, top, left + frameWidth, top + frameHeight),
                            delayMs = normalDelay(delay),
                            dispose = when ((control shr 2) and 7) {
                                2 -> AnimatedFrame.Dispose.Clear
                                3 -> AnimatedFrame.Dispose.Restore
                                else -> AnimatedFrame.Dispose.Keep
                            },
                            blends = true,
                        ) { stillGif(frameWidth, frameHeight, table, transparency, color, flags and 0x40, bytes.copyOfRange(start, end)) }
                        control = 0
                        delay = 0
                    }
                    else -> break // The trailer (0x3B), or bytes left over after the last block.
                }
            }
            return AnimatedPicture(width, height, frames)
        }

        /** A one-frame GIF whose screen is the frame's size. */
        private fun stillGif(
            width: Int,
            height: Int,
            colors: ByteArray?,
            transparency: Int,
            transparent: Int,
            interlace: Int,
            data: ByteArray,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            fun write(vararg values: Int) = values.forEach(out::write)
            fun size() = write(width and 0xFF, width shr 8, height and 0xFF, height shr 8)
            out.write("GIF89a".toByteArray())
            size()
            // A table of 3 * 2^(n + 1) bytes is written as n.
            write(if (colors == null) 0 else 0x80 or (Integer.numberOfTrailingZeros(colors.size / 3) - 1), 0, 0)
            colors?.let(out::write)
            write(0x21, 0xF9, 4, transparency, 0, 0, transparent, 0)
            write(0x2C, 0, 0, 0, 0)
            size()
            write(interlace)
            out.write(data)
            write(0x3B)
            return out.toByteArray()
        }

        private fun parsePng(bytes: ByteArray): AnimatedPicture {
            val input = ByteBuffer.wrap(bytes)
            var header = ByteArray(0)
            var declared = 0
            // The palette, transparency and color chunks every frame shares.
            val shared = ByteArrayOutputStream()
            // Each frame's fcTL position and its parts of image data.
            val found = mutableListOf<Pair<Int, MutableList<IntRange>>>()
            var seenImage = false
            eachChunk(bytes) { type, start, length ->
                when (type) {
                    "IHDR" -> header = bytes.copyOfRange(start, start + length)
                    "acTL" -> declared = input.getInt(start)
                    "fcTL" -> found += start to mutableListOf()
                    // A default image with no fcTL before it is not part of the animation.
                    "IDAT" -> {
                        seenImage = true
                        found.lastOrNull()?.second?.add(start until start + length)
                    }
                    "fdAT" -> {
                        require(length >= 4)
                        found.last().second.add(start + 4 until start + length)
                    }
                    else -> if (!seenImage) shared.write(bytes, start - 8, length + 12)
                }
            }
            require(header.size == 13 && found.size == declared)
            val width = ByteBuffer.wrap(header).getInt(0)
            val height = ByteBuffer.wrap(header).getInt(4)
            require(width > 0 && height > 0)
            val frames = found.map { (at, parts) ->
                val (frameWidth, frameHeight, left, top) = List(4) { input.getInt(at + 4 + it * 4) }
                require(parts.isNotEmpty() && frameWidth > 0 && frameHeight > 0 && left >= 0 && top >= 0)
                require(left <= width - frameWidth && top <= height - frameHeight)
                val numerator = input.getShort(at + 20).toInt() and 0xFFFF
                val denominator = (input.getShort(at + 22).toInt() and 0xFFFF).let { if (it == 0) 100 else it }
                AnimatedFrame(
                    area = Rect(left, top, left + frameWidth, top + frameHeight),
                    delayMs = normalDelay(numerator * 1000 / denominator),
                    dispose = AnimatedFrame.Dispose.entries[bytes[at + 24].toInt()],
                    blends = bytes[at + 25].toInt() == 1,
                ) {
                    val data = ByteArrayOutputStream()
                    parts.forEach { data.write(bytes, it.first, it.last + 1 - it.first) }
                    if (!inflates(data.toByteArray(), (8L * frameWidth + 16) * frameHeight)) null else pngFile {
                        chunk("IHDR", header.copyOf().also { ByteBuffer.wrap(it).putInt(frameWidth).putInt(frameHeight) })
                        write(shared.toByteArray())
                        chunk("IDAT", data.toByteArray())
                    }
                }
            }
            return AnimatedPicture(width, height, frames)
        }

        /**
         * Whether image data unpacks whole, to at most [limit] bytes.
         * [BitmapFactory] draws damaged data as far as it goes instead of failing.
         */
        private fun inflates(data: ByteArray, limit: Long): Boolean = try {
            InflaterInputStream(data.inputStream()).use { input ->
                val buffer = ByteArray(8 * 1024)
                var total = 0L
                var count = 0
                while (count >= 0 && total <= limit) {
                    total += count
                    count = input.read(buffer)
                }
                total <= limit
            }
        } catch (e: IOException) {
            false
        }

        /** A looping APNG of the frames at [edge] px. */
        private suspend fun apng(frames: List<Pair<Bitmap, Int>>, edge: Int): ByteArray {
            var header: ByteArray? = null
            val body = ByteArrayOutputStream()
            val out = DataOutputStream(body)
            var sequence = 0
            frames.forEachIndexed { index, (bitmap, delay) ->
                currentCoroutineContext().ensureActive()
                val sized = if (bitmap.width == edge) bitmap else squared(bitmap, edge)
                sized.setHasAlpha(true) // Every frame shares one header, so none may drop its alpha.
                val still = ByteArrayOutputStream().also { sized.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                val data = ByteArrayOutputStream()
                eachChunk(still) { type, start, length ->
                    if (type == "IDAT") data.write(still, start, length)
                    if (type == "IHDR") {
                        val own = still.copyOfRange(start, start + length)
                        check(header?.contentEquals(own) != false)
                        header = own
                    }
                }
                out.chunk("fcTL", ByteBuffer.allocate(26).putInt(sequence++).putInt(edge).putInt(edge).putInt(0).putInt(0)
                    .putShort(delay.coerceAtMost(0xFFFF).toShort()).putShort(1000).array())
                if (index == 0) out.chunk("IDAT", data.toByteArray())
                else out.chunk("fdAT", ByteBuffer.allocate(4).putInt(sequence++).array() + data.toByteArray())
            }
            return pngFile {
                chunk("IHDR", checkNotNull(header))
                chunk("acTL", ByteBuffer.allocate(8).putInt(frames.size).array()) // 0 plays: forever.
                write(body.toByteArray())
            }
        }

        private inline fun pngFile(content: DataOutputStream.() -> Unit): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).apply {
                write(PNG_SIGNATURE)
                content()
                chunk("IEND", ByteArray(0))
            }
            return out.toByteArray()
        }

        private fun DataOutputStream.chunk(type: String, data: ByteArray) {
            val body = type.toByteArray() + data
            writeInt(data.size)
            write(body)
            writeInt(CRC32().apply { update(body) }.value.toInt())
        }

        /** Visits each chunk's type, data start and data length up to IEND; throws when one runs past the file. */
        private inline fun eachChunk(bytes: ByteArray, visit: (type: String, start: Int, length: Int) -> Unit) {
            val input = ByteBuffer.wrap(bytes)
            input.position(8)
            while (true) {
                val length = input.int
                val type = String(bytes, input.position(), 4, Charsets.ISO_8859_1)
                val start = input.position() + 4
                require(length in 0..bytes.size - start - 4)
                if (type == "IEND") return
                visit(type, start, length)
                input.position(start + length + 4)
            }
        }
    }
}

/** Draws a picture's frames in order on one canvas, so only one is in memory. */
class AnimatedPicturePainter(private val picture: AnimatedPicture) {
    private val shown = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(shown)
    private val replace = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private var last: AnimatedFrame? = null
    private var beforeLast: Bitmap? = null

    /** The canvas with [frame] on it, which the next call changes; null when the frame can't be decoded. */
    fun draw(frame: AnimatedFrame): Bitmap? {
        if (frame === picture.frames.first()) {
            shown.eraseColor(0)
        } else when (last?.dispose) {
            AnimatedFrame.Dispose.Clear -> canvas.drawRect(last!!.area, clear)
            AnimatedFrame.Dispose.Restore -> beforeLast?.let { canvas.drawBitmap(it, 0f, 0f, replace) }
            else -> Unit
        }
        last = null
        val still = frame.still()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } ?: return null
        if (still.width != frame.area.width() || still.height != frame.area.height()) return null
        beforeLast = if (frame.dispose == AnimatedFrame.Dispose.Restore) shown.copy(Bitmap.Config.ARGB_8888, false) else null
        canvas.drawBitmap(still, null, frame.area, if (frame.blends) null else replace)
        still.recycle()
        last = frame
        return shown
    }
}
