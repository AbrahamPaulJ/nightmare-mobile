package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** ⭐ Plain pixels give the bitmap the PNG gave ([RawPicture]), and either answer is read for what it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawPictureTest {

    private fun pattern(n: Int) = ByteArray(n) { i -> (i * 37 + (i / 7) * 11 + 11).toByte() }

    private fun encoded(px: ByteArray, w: Int, h: Int): ByteArray {
        val c = IntArray(w * h) { i ->
            (0xFF shl 24) or ((px[i * 3].toInt() and 255) shl 16) or ((px[i * 3 + 1].toInt() and 255) shl 8) or (px[i * 3 + 2].toInt() and 255)
        }
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(c, w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun answer(format: String?, image: ByteArray, w: Int, h: Int, channels: Int = 3) = JSONObject()
        .put("type", "complete").put("image", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))
        .put("width", w).put("height", h).put("channels", channels).put("generation_time_ms", 5)
        .apply { format?.let { put("format", it) } }

    private fun read(j: JSONObject) = Ops.readPicture(j, 7L, 0, 0, System.nanoTime())

    @Test
    fun thePixelsAndWhatIsSavedAreThoseThePngGave() {
        for ((w, h) in listOf(1 to 1, 7 to 5, 512 to 768, 640 to 832, 1024 to 1024)) {
            val px = pattern(w * h * 3)
            val before = BitmapFactory.decodeByteArray(encoded(px, w, h), 0, encoded(px, w, h).size)
            val now = RawPicture.bitmap(px, w, h, 3)!!
            val a = ImageStore(); val b = ImageStore()
            val ia = a.put(before); val ib = b.put(now)
            assertEquals("the id is the pixels' hash, ${w}x$h", ia, ib)
            assertEquals(before.hasAlpha(), now.hasAlpha())
            assertEquals(before.config, now.config)
            assertEquals(before.isMutable, now.isMutable)
            assertArrayEquals("what is saved, ${w}x$h", a.png(ia), b.png(ib))
        }
    }

    /** ⚠ The PNG is another encoder's (Pillow), of the same 16x16 see-through pattern. */
    @Test
    fun seeThroughPixelsAreThoseThePngGave() {
        val png = android.util.Base64.decode(SEE_THROUGH, android.util.Base64.DEFAULT)
        val before = BitmapFactory.decodeByteArray(png, 0, png.size)
        val now = RawPicture.bitmap(pattern(16 * 16 * 4), 16, 16, 4)!!
        assertTrue(now.hasAlpha())
        assertEquals(ImageStore().put(before), ImageStore().put(now))
    }

    @Test
    fun anAnswerIsReadForWhatItSaysItIs() {
        val px = pattern(64 * 48 * 3)
        val raw = (read(answer("raw", px, 64, 48)) as Ops.Result.Ok).value
        val png = (read(answer("png", encoded(px, 64, 48), 64, 48)) as Ops.Result.Ok).value
        val unnamed = (read(answer(null, encoded(px, 64, 48), 64, 48)) as Ops.Result.Ok).value
        assertNull("a PNG answer keeps its bytes", png.bitmap)
        assertTrue(png.png.isNotEmpty())
        val ids = listOf(raw, png, unnamed).map { ImageStore().put(it.picture()!!) }.toSet()
        assertEquals("one picture, whichever way it came", 1, ids.size)
    }

    @Test
    fun pixelsThatDoNotFitAndAPictureOfOneColourAreErrors() {
        assertTrue(read(answer("raw", pattern(100), 64, 48)) is Ops.Result.Err)
        val flat = read(answer("raw", ByteArray(64 * 48 * 3) { 90 }, 64, 48))
        assertTrue((flat as Ops.Result.Err).body.contains("blank picture (every pixel #5A5A5A)"))
        assertNull(RawPicture.bitmap(ByteArray(4), 1, 1, 1))
    }

    @Test
    fun pixelsAreAskedForOnlyWhereTheyAreTaken() {
        assertEquals("raw", RawPicture.format(true, 1024, 1024, null))
        assertEquals("raw", RawPicture.format(true, 1536, 1536, "anything"))
        assertEquals("a caller that reads the PNG", "png", RawPicture.format(false, 1024, 1024, null))
        assertEquals("too much for one line of text", "png", RawPicture.format(true, 2048, 2048, null))
        assertEquals("switched off", "png", RawPicture.format(true, 1024, 1024, " PNG\n"))
        assertFalse(RawPicture.format(true, 65536, 65536, null) == "raw")
    }

    private companion object {
        const val SEE_THROUGH = "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAYAAAAf8/9hAAACTElEQVR4nMXTZ1uOYQCA4TskhUJSqZARKkKhUigUkrfICJUyQiGpyCgkiYyQVAgZSSEjVGRkJEkZIakQMpJKGRnHc/0Jf+D8doqW/SatiM+u1Bw6a2NKYUPPcUt2Z5TJD5wWfDinSnXEvC1nihp1HQPirlYoGbmtP36/VsNy4Y4LL+T07FYeuPlBxcQ5XJx8+F3H2jM6s7y5gYP/kbtf2pu5hpx9+rurrXfktbfo+XXoJU3QP7ZB/9EJXcFQwKuZw3cbDd9/Mvyw2eGSbu+LPn0N+vyt6Mv2oocm5QuJ33kR/uAt+FOP4C+/UjB0DIjLrUZ/9gf9XSv0bx3Rm/ay9xXRmeVtB8F3HgnfZwL8kJmhSfl1mmMWoU9ZhT5nE/rSPehrj+ZWqwlzt23n4Pddhz/xAP7SS4mPvv0J/fFP9Nct0L92QP/bXdJFSesB8FrD4XuPhx88A37UAvSJy9HdN6Av3oW++hC62HwaPuYK/LF78Oefw994j15Qj17aDP1zO/RfXdAVRV94dQv4HmPhjafCW81Fl/mhu6xD99qOHrgfPSxZwEelwyfcgU99Ap/1RlHS82rQiwV6pTJ6gza6vL5MSLyqKbyuDbyRE7ylR1hyQb2WnQ+6cxC6ZwS6fyx6SGJejVC3cI9Mg4/Phk8phM8ok9eX+cXkVKEXNaJXKKHXaqDL6dn5RIn0UhUTeB1reAMHeDNXiVe39Uani7IxXbSt6KIvo4upcOGLjRdfnAL54hHGF58ovgQl0CUilS6xWXRJzKNLWrH47xv/AZaz/WFK1BLTAAAAAElFTkSuQmCC"
    }
}
