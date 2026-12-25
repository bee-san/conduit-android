package app.conduit.android.data

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The moving pictures' reader, compositor and writer (iOS `AnimatedAvatarTests`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class AnimatedPictureTest {
    private val palette = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)

    private fun parsed(bytes: ByteArray) = checkNotNull(AnimatedPicture.parse(bytes))

    /** Every frame's pixels, row by row; null for one that can't be decoded. */
    private fun pixels(bytes: ByteArray): List<List<Int>?> {
        val picture = parsed(bytes)
        val painter = AnimatedPicturePainter(picture)
        return picture.frames.map { frame ->
            painter.draw(frame)?.let { shown -> List(shown.width * shown.height) { shown.getPixel(it % shown.width, it / shown.width) } }
        }
    }

    // --- writing ---

    @Test fun `an encoded picture reads back its frames, delays and pixels`() {
        val bytes = runBlocking { AnimatedPicture.encode(palette.map { solid(it, 256) to 250 }) }!!
        val picture = parsed(bytes)
        assertEquals(256 to 256, picture.width to picture.height)
        assertEquals(List(4) { 250 }, picture.frames.map { it.delayMs })
        assertEquals(palette, pixels(bytes).map { it!!.distinct().single() })
    }

    @Test fun `a reader of stills shows the first frame`() {
        val bytes = runBlocking { AnimatedPicture.encode(palette.map { solid(it, 256) to 100 }) }!!
        val still = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(256, still.width)
        assertEquals(Color.RED, still.getPixel(128, 128))
    }

    @Test fun `opaque and transparent frames share one header`() {
        val opaque = solid(Color.RED, 256).apply { setHasAlpha(false) }
        val bytes = runBlocking { AnimatedPicture.encode(listOf(opaque to 100, solid(Color.TRANSPARENT, 256) to 100)) }!!
        assertEquals(listOf(Color.RED, Color.TRANSPARENT), pixels(bytes).map { it!!.first() })
    }

    @Test fun `a light picture keeps its size and frames`() {
        val picture = parsed(runBlocking { AnimatedPicture.encode(List(36) { solid(palette[it % 4], 256) to 80 }) }!!)
        assertEquals(256 to 36, picture.width to picture.frames.size)
    }

    @Test fun `a heavy picture gets smaller before it drops frames, keeping its length`() {
        val random = Random(1)
        val noise = List(36) {
            val colors = IntArray(256 * 256) { random.nextInt() or (0xFF shl 24) }
            Bitmap.createBitmap(colors, 256, 256, Bitmap.Config.ARGB_8888) to 80
        }
        // Each limit is one byte under what the attempt before took.
        var limit = Int.MAX_VALUE
        val attempts = mutableListOf<Pair<Int, Int>>()
        while (true) {
            val bytes = runBlocking { AnimatedPicture.encode(noise, limit) } ?: break
            assertTrue(bytes.size <= limit)
            val picture = parsed(bytes)
            assertEquals(36 * 80, picture.frames.sumOf { it.delayMs })
            attempts += picture.width to picture.frames.size
            limit = bytes.size - 1
        }
        assertEquals(listOf(256 to 36, 192 to 36, 160 to 36, 192 to 18, 160 to 18, 128 to 18), attempts)
        assertTrue(runBlocking { AnimatedPicture.encode(noise) }!!.size <= 1_500_000)
    }

    @Test fun `the file loops forever, numbers its chunks in order and signs each one`() {
        val chunks = chunks(runBlocking { AnimatedPicture.encode(palette.take(3).map { solid(it, 256) to 100 }) }!!)
        assertEquals(listOf("IHDR", "acTL", "fcTL", "IDAT", "fcTL", "fdAT", "fcTL", "fdAT", "IEND"), chunks.map { it.first })
        val control = ByteBuffer.wrap(chunks[1].second)
        assertEquals(3 to 0, control.getInt(0) to control.getInt(4))
        val numbers = chunks.filter { it.first == "fcTL" || it.first == "fdAT" }.map { ByteBuffer.wrap(it.second).getInt(0) }
        assertEquals(listOf(0, 1, 2, 3, 4), numbers)
    }

    @Test fun `a long reduction averages every pixel`() {
        val stripes = IntArray(64 * 64) { if (it % 8 == 0) Color.WHITE else Color.BLACK }
        val small = AnimatedPicture.squared(Bitmap.createBitmap(stripes, 64, 64, Bitmap.Config.ARGB_8888), 8)
        assertEquals(255 / 8.0, Color.red(small.getPixel(4, 4)).toDouble(), 4.0)
    }

    // --- timing ---

    @Test fun `thinning keeps the loop's length`() {
        val thinned = AnimatedPicture.thinned(List(10) { 100 }, 4)
        assertEquals(listOf(0 to 300, 3 to 300, 6 to 300, 9 to 100), thinned)
        assertEquals(3, AnimatedPicture.thinned(List(3) { 100 }, 4).size)
    }

    @Test fun `only the first three seconds are kept`() {
        assertEquals(6, AnimatedPicture.countWithinLimit(List(16) { 500 }))
        assertEquals(2, AnimatedPicture.countWithinLimit(listOf(100, 100)))
    }

    @Test fun `a tiny delay plays at ten frames a second`() {
        assertEquals(listOf(100, 100, 20), listOf(0, 19, 20).map(AnimatedPicture::normalDelay))
        val gif = gif(1, 1, GifFrame(listOf(0), delay = 0), GifFrame(listOf(1), delay = 4))
        assertEquals(listOf(100, 40), parsed(gif).frames.map { it.delayMs })
    }

    // --- GIF ---

    @Test fun `a GIF's frames use the global or their own colors`() {
        val own = listOf(Color.BLACK, Color.YELLOW, Color.CYAN, Color.MAGENTA)
        val gif = gif(2, 1, GifFrame(listOf(0, 1)), GifFrame(listOf(1, 2), colors = own))
        assertEquals(listOf(listOf(Color.RED, Color.GREEN), listOf(Color.YELLOW, Color.CYAN)), pixels(gif))
    }

    @Test fun `a GIF frame's transparent color shows what was there`() {
        val gif = gif(2, 1, GifFrame(listOf(0, 0)), GifFrame(listOf(3, 2), transparent = 3))
        assertEquals(listOf(Color.RED, Color.BLUE), pixels(gif)[1])
    }

    @Test fun `a GIF frame is placed, then cleared or restored`() {
        fun third(dispose: Int) = pixels(
            gif(3, 1, GifFrame(listOf(0, 0, 0)), GifFrame(listOf(2), left = 1, width = 1, dispose = dispose), GifFrame(listOf(1), left = 2, width = 1)),
        ).also { assertEquals(listOf(Color.RED, Color.BLUE, Color.RED), it[1]) }[2]
        assertEquals(listOf(Color.RED, Color.BLUE, Color.GREEN), third(1))
        assertEquals(listOf(Color.RED, Color.TRANSPARENT, Color.GREEN), third(2))
        assertEquals(listOf(Color.RED, Color.RED, Color.GREEN), third(3))
    }

    @Test fun `an interlaced GIF frame keeps its rows in order`() {
        // Interlaced rows are stored 0, 4, 2, 1, 3 for a height of 5.
        val gif = gif(1, 5, GifFrame(listOf(0, 0, 2, 1, 3), interlaced = true), GifFrame(listOf(0, 0, 0, 0, 0)))
        assertEquals(listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE, Color.RED), pixels(gif)[0])
    }

    @Test fun `a cut GIF is damaged, one without its trailer is not`() {
        val gif = gif(1, 1, GifFrame(listOf(0)), GifFrame(listOf(1)))
        assertEquals(2, parsed(gif.copyOf(gif.size - 1)).frames.size)
        assertNull(AnimatedPicture.parse(gif.copyOf(gif.size - 3)))
    }

    @Test fun `bytes left over after the last block end a GIF`() {
        val gif = gif(1, 1, GifFrame(listOf(0)), GifFrame(listOf(1)))
        assertEquals(2, parsed(gif.copyOf(gif.size - 1) + byteArrayOf(0, 7, 9)).frames.size)
    }

    // --- APNG ---

    @Test fun `an APNG's frames share its palette and transparency`() {
        fun row(vararg indexes: Byte) = ApngFrame(solid(Color.BLACK, 2, 1), data = deflated(byteArrayOf(0) + indexes))
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE).flatMap { listOf(Color.red(it), Color.green(it), Color.blue(it)) }
        val bytes = apng(
            2, row(0, 1), row(2, 0),
            palette = listOf("PLTE" to ByteArray(9) { colors[it].toByte() }, "tRNS" to byteArrayOf(-1, 0)),
        )
        assertEquals(listOf(listOf(Color.RED, Color.TRANSPARENT), listOf(Color.BLUE, Color.RED)), pixels(bytes))
    }

    @Test fun `an APNG frame is placed, then cleared or restored`() {
        fun third(dispose: Int) = pixels(
            apng(3, ApngFrame(solid(Color.RED, 3, 1)), ApngFrame(solid(Color.BLUE, 1), left = 1, dispose = dispose), ApngFrame(solid(Color.GREEN, 1), left = 2)),
        )[2]
        assertEquals(listOf(Color.RED, Color.BLUE, Color.GREEN), third(0))
        assertEquals(listOf(Color.RED, Color.TRANSPARENT, Color.GREEN), third(1))
        assertEquals(listOf(Color.RED, Color.RED, Color.GREEN), third(2))
    }

    @Test fun `an APNG frame blends over or replaces`() {
        fun second(blend: Int) = pixels(apng(1, ApngFrame(solid(Color.RED, 1)), ApngFrame(solid(Color.TRANSPARENT, 1), blend = blend)))[1]
        assertEquals(listOf(Color.TRANSPARENT), second(0))
        assertEquals(listOf(Color.RED), second(1))
    }

    @Test fun `a default image outside the animation is not a frame`() {
        val bytes = apng(1, ApngFrame(solid(Color.RED, 1)), ApngFrame(solid(Color.GREEN, 1)), hidden = solid(Color.WHITE, 1))
        assertEquals(listOf(listOf(Color.RED), listOf(Color.GREEN)), pixels(bytes))
    }

    @Test fun `a damaged APNG is refused`() {
        val frames = arrayOf(ApngFrame(solid(Color.RED, 2)), ApngFrame(solid(Color.GREEN, 1), left = 1))
        val good = apng(2, *frames, height = 2)
        assertTrue(parsed(good).isAnimated)
        for (cut in listOf(9, 20, good.size / 2, good.size - 13)) assertNull("cut at $cut", AnimatedPicture.parse(good.copyOf(cut)))
        assertNull("count", AnimatedPicture.parse(apng(2, *frames, height = 2, declared = 9)))
        assertNull("outside", AnimatedPicture.parse(apng(2, frames[0], frames[1].copy(left = 2), height = 2)))
        assertNull("overflow", AnimatedPicture.parse(apng(2, frames[0], frames[1].copy(left = Int.MAX_VALUE), height = 2)))
        assertNull("dispose", AnimatedPicture.parse(apng(2, frames[0], frames[1].copy(dispose = 7), height = 2)))
        val hugeLength = good.copyOf().also { ByteBuffer.wrap(it).putInt(8, Int.MAX_VALUE) }
        assertNull("length", AnimatedPicture.parse(hugeLength))
    }

    @Test fun `a frame whose data is broken does not draw`() {
        val bytes = apng(1, ApngFrame(solid(Color.RED, 1)), ApngFrame(solid(Color.GREEN, 1), data = byteArrayOf(1, 2, 3)))
        assertNotNull(pixels(bytes)[0])
        assertNull(pixels(bytes)[1])
    }

    @Test fun `a huge canvas is seen before any frame is decoded`() {
        val picture = parsed(apng(50_000, ApngFrame(solid(Color.RED, 1)), ApngFrame(solid(Color.GREEN, 1)), height = 50_000))
        assertFalse(picture.fits(1024))
        assertTrue(parsed(gif(1, 1, GifFrame(listOf(0)))).fits(1024))
    }

    @Test fun `a still is not animated`() {
        assertFalse(parsed(png(solid(Color.RED, 4))).isAnimated)
        assertFalse(parsed(gif(1, 1, GifFrame(listOf(0)))).isAnimated)
        assertNull(AnimatedPicture.parse("not a picture".toByteArray()))
    }

    companion object {
        fun solid(color: Int, width: Int, height: Int = width): Bitmap =
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

        fun png(bitmap: Bitmap): ByteArray =
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

        /** [pixels] index a four-color table: red, green, blue and white unless [colors] says otherwise. */
        class GifFrame(
            val pixels: List<Int>,
            val left: Int = 0,
            val width: Int? = null,
            val delay: Int = 10,
            val dispose: Int = 1,
            val transparent: Int? = null,
            val colors: List<Int>? = null,
            val interlaced: Boolean = false,
        )

        fun gif(width: Int, height: Int, vararg frames: GifFrame): ByteArray {
            val out = ByteArrayOutputStream()
            fun write(vararg values: Int) = values.forEach(out::write)
            fun table(colors: List<Int>) = colors.forEach { write(Color.red(it), Color.green(it), Color.blue(it)) }
            out.write("GIF89a".toByteArray())
            write(width, 0, height, 0, 0x81, 0, 0)
            table(listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE))
            for (frame in frames) {
                write(0x21, 0xF9, 4, (frame.dispose shl 2) or (if (frame.transparent != null) 1 else 0), frame.delay, 0, frame.transparent ?: 0, 0)
                val local = if (frame.colors != null) 0x81 else 0
                write(0x2C, frame.left, 0, 0, 0, frame.width ?: width, 0, height, 0, local or (if (frame.interlaced) 0x40 else 0))
                frame.colors?.let(::table)
                // LZW with a clear code (4) before each pixel, so every code stays 3 bits; 5 ends it.
                val codes = frame.pixels.flatMap { listOf(4, it) } + 5
                val packed = IntArray((codes.size * 3 + 7) / 8)
                codes.forEachIndexed { index, code ->
                    for (bit in 0 until 3) if (code shr bit and 1 == 1) (index * 3 + bit).let { packed[it / 8] = packed[it / 8] or (1 shl it % 8) }
                }
                write(2, packed.size, *packed, 0)
            }
            write(0x3B)
            return out.toByteArray()
        }

        data class ApngFrame(
            val bitmap: Bitmap,
            val left: Int = 0,
            val dispose: Int = 0,
            val blend: Int = 0,
            /** Image data in place of [bitmap]'s. */
            val data: ByteArray? = null,
        )

        fun deflated(data: ByteArray): ByteArray =
            ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(data) } }.toByteArray()

        /** A PNG's chunks as type to data, each checked against its CRC. */
        fun chunks(bytes: ByteArray): List<Pair<String, ByteArray>> {
            val input = ByteBuffer.wrap(bytes)
            input.position(8)
            return buildList {
                while (input.hasRemaining()) {
                    val body = ByteArray(input.int + 4).also { input.get(it) }
                    assertEquals(CRC32().apply { update(body) }.value.toInt(), input.int)
                    add(String(body, 0, 4) to body.copyOfRange(4, body.size))
                }
            }
        }

        /** [palette] holds the PLTE and tRNS chunks of frames whose data is indexes into them. */
        fun apng(
            width: Int,
            vararg frames: ApngFrame,
            height: Int = 1,
            declared: Int = frames.size,
            hidden: Bitmap? = null,
            palette: List<Pair<String, ByteArray>> = emptyList(),
        ): ByteArray {
            val out = ByteArrayOutputStream()
            fun chunk(type: String, data: ByteArray) {
                val body = type.toByteArray() + data
                out.write(ByteBuffer.allocate(4).putInt(data.size).array())
                out.write(body)
                out.write(ByteBuffer.allocate(4).putInt(CRC32().apply { update(body) }.value.toInt()).array())
            }
            /** A PNG's chunks of one [type], joined. */
            fun part(bitmap: Bitmap, type: String): ByteArray =
                chunks(png(bitmap)).filter { it.first == type }.fold(ByteArray(0)) { joined, chunk -> joined + chunk.second }
            out.write(png(frames[0].bitmap).copyOf(8))
            chunk("IHDR", part(frames[0].bitmap, "IHDR").also {
                ByteBuffer.wrap(it).putInt(width).putInt(height)
                if (palette.isNotEmpty()) it[9] = 3 // Color type: palette.
            })
            chunk("acTL", ByteBuffer.allocate(8).putInt(declared).array())
            palette.forEach { (type, data) -> chunk(type, data) }
            hidden?.let { chunk("IDAT", part(it, "IDAT")) }
            var sequence = 0
            frames.forEachIndexed { index, frame ->
                chunk("fcTL", ByteBuffer.allocate(26).putInt(sequence++).putInt(frame.bitmap.width).putInt(frame.bitmap.height)
                    .putInt(frame.left).putInt(0).putShort(1).putShort(10).put(frame.dispose.toByte()).put(frame.blend.toByte()).array())
                val data = frame.data ?: part(frame.bitmap, "IDAT")
                if (index == 0 && hidden == null) chunk("IDAT", data)
                else chunk("fdAT", ByteBuffer.allocate(4).putInt(sequence++).array() + data)
            }
            chunk("IEND", ByteArray(0))
            return out.toByteArray()
        }
    }
}
