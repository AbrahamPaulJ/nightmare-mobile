package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** ⭐ GitHub #211 and #209: MOSS on the 8 Gen 1 route, its 4-pixel grid and its step previews ([MossGrid], [MossPreview]). */
@RunWith(RobolectricTestRunner::class)
class HexMossTest {

    private val w = 256
    private val h = 320

    /** A soft picture: a ramp, a slow wave and a hard edge. */
    private fun picture() = FloatArray(w * h) { i ->
        val x = i % w
        val y = i / w
        90f + 60f * x / w + 20f * cos(2 * PI * y / 90).toFloat() + (if (x > 170) 25f else 0f)
    }

    private fun off(a: FloatArray, b: FloatArray, keep: (Int) -> Boolean): Double {
        var s = 0.0
        var n = 0
        for (i in a.indices) if (keep(i)) { s += (a[i] - b[i]).toDouble().let { it * it }; n++ }
        return sqrt(s / n)
    }

    @Test
    fun theFourPixelGridGoesAndThePictureStays() {
        val clean = picture()
        val grid = FloatArray(w * h) { i -> clean[i] + 5f * cos(PI * (i % w) / 2).toFloat() + 5f * cos(PI * (i / w) / 2 + 0.8).toFloat() }
        // ⚠ Away from the borders and the edge, where the average is over the grid alone.
        val inside = { i: Int -> i % w in 40..130 && i / w in 40..h - 40 }
        assertTrue(off(grid, clean, inside) > 4.5)
        val a = grid.copyOf()
        MossGrid.clean(a, w, h)
        assertTrue("left ${off(a, clean, inside)}", off(a, clean, inside) < 0.6)
        // ⭐ A picture without the grid comes back as it was, its hard edge too.
        val b = clean.copyOf()
        MossGrid.clean(b, w, h)
        assertTrue("changed ${off(b, clean) { true }}", off(b, clean) { true } < 0.6)
    }

    /** ⚠ Detail of another period is not a grid of 4. */
    @Test
    fun otherDetailStays() {
        val a = FloatArray(w * h) { i -> 120f + 20f * cos(2 * PI * (i % w) / 5.3).toFloat() }
        val b = a.copyOf()
        MossGrid.clean(b, w, h)
        assertTrue(off(a, b) { it % w in 40..w - 40 } < 1.0)
    }

    @Test
    fun onlyThatRoutesPicturesTakeIt() {
        assertTrue(MossGrid.appliesTo(Family.MOSS, hexAnima = true))
        assertFalse("our own NPU route", MossGrid.appliesTo(Family.MOSS, hexAnima = false))
        assertFalse("Anima there has no such grid", MossGrid.appliesTo(Family.ANIMA_DIT, hexAnima = true))
    }

    private val map: MossPreview.Map by lazy {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        MossPreview.parse(ctx.assets.open("hexanima/preview_moss.map").use { it.readBytes() })
    }

    private fun estimate(h: Int, w: Int, c: Int, step: Int, v: Float = 0f): ByteArray =
        ByteBuffer.allocate(16 + 4 * c * h * w).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(h); putInt(w); putInt(c); putInt(step)
            repeat(c * h * w) { putFloat(v) }
        }.array()

    @Test
    fun theRunnersEstimateBecomesAPicture() {
        assertEquals(32, map.channels)
        assertEquals(2, map.block)
        val (px, width) = MossPreview.pixels(map, estimate(96, 64, 32, 0))!!
        assertEquals("512x768 at a quarter", 128, width)
        assertEquals(128 * 192, px.size)
        // An empty latent is the map's own bias: one mid grey-ish colour, never black.
        assertTrue(px.all { (it ushr 24) == 255 && abs((it and 255) - (px[0] and 255)) <= 40 && (it and 255) in 40..215 })
    }

    /** ⚠ Half a file, or another model's, is no preview and never a crash. */
    @Test
    fun aFileThatIsNotOursIsSkipped() {
        assertNull(MossPreview.pixels(map, ByteArray(8)))
        assertNull(MossPreview.pixels(map, estimate(96, 64, 16, 0)))
        assertNull(MossPreview.pixels(map, estimate(96, 64, 32, 0).copyOf(5000)))
    }

    @Test
    fun eachStepShowsOnceAndNeverTheLastPictures() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        MossPreview.load(ctx)
        val f = File(ctx.cacheDir, "preview.raw")
        MossPreview.file = f
        try {
            f.writeBytes(estimate(16, 16, 32, 7))
            MossPreview.begin()
            assertNull("the last picture's estimate is gone", MossPreview.frame())
            f.writeBytes(estimate(16, 16, 32, 0))
            assertNotNull(MossPreview.frame())
            assertNull("the same step again", MossPreview.frame())
            f.writeBytes(estimate(16, 16, 32, 1))
            assertNotNull(MossPreview.frame())
        } finally {
            MossPreview.file = null
            f.delete()
        }
    }

    /** ⭐ GitHub #209: this route's events carry no picture, and that is exactly when the file must be read. */
    @Test
    fun anEventWithNoPictureReadsTheFile() {
        val file = byteArrayOf(1, 2, 3)
        val sent = byteArrayOf(9)
        assertTrue(file.contentEquals(MossPreview.orSent(null, onRoute = true) { file }))
        assertTrue("the engine's own picture wins", sent.contentEquals(MossPreview.orSent(sent, onRoute = true) { file }))
        assertNull("off the route the file is never read", MossPreview.orSent(null, onRoute = false) { error("read") })
        assertNull("a file that cannot be read is no picture", MossPreview.orSent(null, onRoute = true) { error("half written") })
    }

    /** No grid, a little noise, and an outermost pixel that differs from the one beside it: what the repeated edge sample blew up. */
    private fun rimmed() = java.util.Random(222).let { r ->
        picture().also { a ->
            for (i in a.indices) {
                val rim = i % w == 0 || i % w == w - 1 || i / w == 0 || i / w == h - 1
                a[i] = 60f + a[i] / 2 + (if (rim) 10f else 0f) + 4f * r.nextGaussian().toFloat()
            }
        }
    }

    /** Strength of 4 px lines that keep their place, in the outer 32 px of each side (left, right, top, bottom). */
    private fun lines(a: FloatArray): List<Double> {
        fun side(across: Int, from: Int, at: (Int, Int) -> Float): Double =
            (0 until across / 24).map { s ->
                val m = DoubleArray(32) { k -> (0 until 24).sumOf { at(from + k, s * 24 + it).toDouble() } / 24 }
                val mean = m.average()
                var re = 0.0; var im = 0.0; var sum = 0.0
                for (k in 0 until 32) {
                    val win = 0.5 - 0.5 * cos(2 * PI * k / 31)
                    re += (m[k] - mean) * win * cos(PI * k / 2); im += (m[k] - mean) * win * kotlin.math.sin(PI * k / 2); sum += win
                }
                2 * sqrt(re * re + im * im) / sum
            }.sorted().let { it[it.size / 2] }
        val col = { x: Int, y: Int -> a[y * w + x] }
        val row = { y: Int, x: Int -> a[y * w + x] }
        return listOf(side(h, 0, col), side(h, w - 32, col), side(w, 0, row), side(w, h - 32, row))
    }

    /** ⭐ GitHub #222: the filter itself drew 4 px lines along the edges of a picture that had none. */
    @Test
    fun aPictureWithoutAGridGetsNoLinesAtItsEdges() {
        val a = rimmed()
        val before = lines(a)
        MossGrid.clean(a, w, h)
        val after = lines(a)
        for (s in before.indices) assertTrue("side $s: $before became $after", after[s] <= before[s] + 0.6)
    }

    @Test
    fun aGridGoesAtTheEdgesToo() {
        val a = rimmed()
        for (i in a.indices) a[i] += 3f * cos(PI * (i % w + 1) / 2).toFloat() + 3f * cos(PI * (i / w + 1) / 2).toFloat()
        val before = lines(a)
        assertTrue("the control: the grid is there, $before", before.all { it > 2.0 })
        MossGrid.clean(a, w, h)
        val after = lines(a)
        for (s in after.indices) assertTrue("side $s: $before became $after", after[s] < 1.0)
    }
}
