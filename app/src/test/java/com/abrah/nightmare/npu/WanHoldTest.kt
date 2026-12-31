package com.abrah.nightmare.npu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor

/** ⭐ [WanHold] (GitHub #224): the model's drift is undone however large it is, and light that really changes is let through. */
class WanHoldTest {
    // Every second pixel of a 320x192 scene: [WanHold] shrinks a frame to 64 wide itself, and a quarter of the pixels says the same.
    private val w = 160
    private val h = 96
    private val n = 48
    private val wide = 2 * w + n

    companion object {
        /** ⚠ Read from several threads ([made]). */
        private val scenes = java.util.concurrent.ConcurrentHashMap<Int, FloatArray>()

        // The drift's two curves, red and the others: once, not two arrays for every value of every frame.
        private val RED_FROM = floatArrayOf(0f, 26f, 40f, 59f, 88f, 114f, 160f, 205f, 255f)
        private val RED_TO = floatArrayOf(0f, 18f, 30f, 43f, 75f, 96f, 158f, 206f, 255f)
        private val REST_FROM = floatArrayOf(0f, 10f, 24f, 40f, 60f, 80f, 115f, 160f, 205f, 255f)
        private val REST_TO = floatArrayOf(0f, 0f, 9f, 20f, 36f, 58f, 98f, 157f, 206f, 255f)
    }

    /** A height at every place, that repeats nowhere: random at the corners of a grid [size] wide, smooth between them. */
    private fun bumps(x: Float, y: Float, size: Int, seed: Int): Float {
        val gx = floor(x / size).toInt(); val gy = floor(y / size).toInt()
        fun soft(t: Float) = t * t * (3 - 2 * t)
        val tx = soft(x / size - gx); val ty = soft(y / size - gy)
        fun at(i: Int, j: Int): Float {
            var v = i * 374761393 + j * 668265263 + seed * 1442695041
            v = (v xor (v ushr 13)) * 1274126177
            return ((v xor (v ushr 16)) and 0xFFFF) / 65535f
        }
        return (at(gx, gy) * (1 - tx) + at(gx + 1, gy) * tx) * (1 - ty) + (at(gx, gy + 1) * (1 - tx) + at(gx + 1, gy + 1) * tx) * ty
    }

    /** A place in a scene, 0..255: shapes of three sizes, dark to bright, warm. [kind] picks another scene. */
    private fun place(x: Int, y: Int, c: Int, kind: Int): Float {
        val v = 1.5f * (0.5f * bumps(x.toFloat(), y.toFloat(), 90, kind * 9 + 1) + 0.3f * bumps(x.toFloat(), y.toFloat(), 34, kind * 9 + 2) + 0.2f * bumps(x.toFloat(), y.toFloat(), 13, kind * 9 + 3)) - 0.25f
        return (6 + 225 * v.coerceIn(0f, 1f)) * (1 - 0.25f * c * bumps(x.toFloat(), y.toFloat(), 70, kind * 9 + 4))
    }

    /** Each scene is worked out once for the class: a frame of it is then only read. */
    private fun scene(kind: Int): FloatArray = scenes.computeIfAbsent(kind) {
        FloatArray(wide * (2 * h + n) * 3) { i -> place(i / 3 % wide, i / 3 / wide, i % 3, kind) }
    }

    /** Frame [k] of a camera moving slowly over the scene, each value through [change]. */
    private fun frame(k: Int, kind: Int = 0, change: (Float, Int, Int, Int) -> Float = { v, _, _, _ -> v }): ByteArray {
        val out = ByteArray(w * h * 3)
        val from = scene(kind)
        var i = 0
        for (y in 0 until h) for (x in 0 until w) for (c in 0 until 3)
            out[i++] = Math.round(change(from[((2 * y + k / 5) * wide + 2 * x + k / 2) * 3 + c], x, y, c)).coerceIn(0, 255).toByte()
        return out
    }

    private fun curve(from: FloatArray, to: FloatArray, v: Float): Float {
        var j = 1
        while (j < from.size - 1 && !(v < from[j])) j++
        return to[j - 1] + (to[j] - to[j - 1]) * (v - from[j - 1]) / (from[j] - from[j - 1])
    }

    /** The drift read off the tester's clips: dark tones crushed, bright ones kept, green and blue more than red. */
    private fun drift(v: Float, c: Int, t: Float): Float {
        val d = if (c == 0) curve(RED_FROM, RED_TO, v) else curve(REST_FROM, REST_TO, v)
        return v + (d - v) * t
    }

    private fun means(rgb: ByteArray) = WanParts.stats(rgb, 1).mean
    private fun luma(rgb: ByteArray) = means(rgb).let { 0.299f * it[0] + 0.587f * it[1] + 0.114f * it[2] }

    /** The clip as the model made it, its frames side by side: [make] may only read what they share. */
    private fun made(frames: Int = n, make: (Int) -> ByteArray): List<ByteArray> =
        (0 until frames).toList().parallelStream().map { make(it) }.toList()

    /** ⚠ The hold itself frame after frame, in order: each one builds on the one before. */
    private fun held(frames: Int = n, make: (Int) -> ByteArray): List<ByteArray> {
        val hold = WanHold(w, h)
        return made(frames, make).onEach(hold::apply)
    }

    /** ⭐⭐ Once and twice what the tester's clips show: the second is past every limit the old hold had. */
    @Test fun aDriftComesBackHoweverLarge() {
        for (much in listOf(1f, 1.8f)) {
            val out = held { k -> frame(k) { v, _, _, c -> drift(v, c, much * minOf(1f, k / 16f)) } }
            for (k in listOf(24, 36, n - 1)) {
                val want = means(frame(k)); val was = means(frame(k) { v, _, _, c -> drift(v, c, much) }); val got = means(out[k])
                for (c in 0 until 3) assertTrue("x$much frame $k channel $c: ${was[c]} came to ${got[c]}, not ${want[c]}", abs(want[c] - got[c]) < 0.3f * abs(want[c] - was[c]) + 1f)
            }
        }
    }

    /** No drift: the clip stays as the model made it, and the first frame to the byte. */
    @Test fun aClipThatDoesNotDriftIsNotChanged() {
        val out = held { frame(it) }
        assertArrayEquals(frame(0), out[0])
        for (k in out.indices) assertEquals("frame $k", luma(frame(k)), luma(out[k]), 2f)
    }

    /** ⚠ Every frame's correction differs little from the one before, also where the model's steps are uneven. */
    @Test fun theHoldDoesNotFlicker() {
        val hold = WanHold(w, h)
        var last: Float? = null
        val clip = made { k -> frame(k) { v, _, _, c -> drift(v, c, minOf(1f, k / 16f) + if (k % 2 == 0) 0.06f else -0.06f) } }
        for ((k, f) in clip.withIndex()) {
            val before = luma(f)
            hold.apply(f)
            val lift = luma(f) - before
            last?.let { assertTrue("frame $k: $it then $lift", abs(lift - it) < 1.8f) }
            last = lift
        }
        assertTrue("something is held: $last", last!! > 6f)
    }

    /** ⭐ A sunset ends as dark and as warm as the model made it, with no jump on the way. */
    @Test fun aSunsetGetsDark() {
        val share = floatArrayOf(0.5f, 0.62f, 0.68f)
        fun sun(k: Int) = frame(k) { v, _, _, c -> v * (1 - share[c] * k / (n - 1)) }
        val out = held { sun(it) }.map(::luma)
        assertTrue("${luma(sun(n - 1))} came to ${out.last()}", out.last() < 1.2f * luma(sun(n - 1)))
        for (k in 1 until n) assertTrue("frame $k: ${out[k - 1]} then ${out[k]}", out[k - 1] - out[k] in -1.5f..6f)
    }

    /** What the hold did to the picture's colour: how far each channel's part of the whole moved, as a share of it. ⚠ The clip itself must not drift. */
    private fun cast(made: ByteArray, out: ByteArray): Float {
        val a = means(made); val b = means(out)
        return (0 until 3).maxOf { abs((b[it] / b.sum()) / (a[it] / a.sum()) - 1) }
    }

    /** ⚠⚠ While the light changes no colour is let go before another: a shade went green, then blue, and a sunset through pink. */
    @Test fun lightThatChangesTakesNoCast() {
        fun shade(k: Int) = frame(k) { v, x, _, _ -> if (x < w * 0.65f * minOf(1f, k / 24f)) v * 0.35f else v }
        val share = floatArrayOf(0.5f, 0.62f, 0.68f)
        fun sun(k: Int) = frame(k) { v, _, _, c -> v * (1 - share[c] * k / (n - 1)) }
        for ((name, make) in listOf<Pair<String, (Int) -> ByteArray>>("shade" to ::shade, "sunset" to ::sun)) {
            val out = held { make(it) }
            val own = made { make(it) }
            for (k in 1 until n) cast(own[k], out[k]).let { assertTrue("$name frame $k: a colour moved by ${100 * it} %", it < 0.08f) }
            // ⚠ The camera leaves the first frame behind at about 40: the shade was lifted by 35 levels there.
            if (name == "shade") for (k in 24 until n) assertEquals("$name frame $k", luma(own[k]), luma(out[k]), 3f)
        }
    }

    /** ⭐ A lamp goes down to a quarter in a clip that drifts, and a fade ends black: black stays black. */
    @Test fun blackStaysBlack() {
        fun dark(rgb: ByteArray) = rgb.map { it.toInt() and 0xFF }.sorted()[rgb.size / 100]
        val lamp = held { k -> frame(k) { v, _, _, c -> drift(v, c, minOf(1f, k / 16f)) * if (k >= 20) 0.25f else 1f } }
        assertTrue("lamp: ${dark(lamp.last())}", dark(lamp.last()) <= 6)
        val fade = held { k -> frame(k) { v, _, _, _ -> v * (1 - k / (n - 1f)) } }
        assertTrue("fade: ${luma(fade.last())}", luma(fade.last()) < 1.5f)
    }

    /**
     * ⭐ Five seconds of a camera that leaves the first frame far behind, in a clip that drifts: every change of reference costs a little
     * contrast, and black came out grey. ⚠ 121 frames, as long as a clip gets.
     */
    @Test fun aLongPanKeepsItsContrast() {
        val long = 121; val by = 3; val pw = 2 * w + long * by
        val strip = FloatArray(pw * 2 * h * 3) { i -> place(i / 3 % pw, i / 3 / pw, i % 3, 0) }
        fun pan(k: Int, much: Float) = ByteArray(w * h * 3) { i -> Math.round(drift(strip[(i / 3 / w * 2 * pw + i / 3 % w * 2 + k * by) * 3 + i % 3], i % 3, much)).coerceIn(0, 255).toByte() }
        val out = held(long) { pan(it, minOf(1f, it / 16f)) }
        for (k in listOf(60, 90, long - 1)) {
            val want = pan(k, 0f); val was = pan(k, 1f)
            fun off(a: ByteArray) = a.indices.sumOf { abs((a[it].toInt() and 0xFF) - (want[it].toInt() and 0xFF)).toDouble() } / a.size
            assertTrue("frame $k: ${off(out[k])} off, ${off(was)} as made", off(out[k]) < 0.25 * off(was))
        }
    }

    /**
     * ⭐ The other limit, shown: a room that goes dark while its window stays lit looks like drift, which leaves the bright parts alone, and
     * comes back as far as [WanHold.MOST_UP] goes. Turning Keep colours off is the way out. ⚠ In its own colours.
     */
    @Test fun aRoomThatGoesDarkBesideALitWindowIsTakenForDrift() {
        fun dusk(k: Int) = frame(k) { v, _, _, _ -> if (v > 140) v else v * (1 - 0.6f * minOf(1f, k / 24f)) }
        val out = held { dusk(it) }
        assertTrue("${luma(dusk(n - 1))} came to ${luma(out.last())}", luma(out.last()) > luma(dusk(n - 1)) + 10)
        assertTrue("not past the first frame's light", luma(out.last()) < luma(frame(n - 1)) + 3)
    }

    /** ⭐ The limit, shown: 15 % darker all over is taken for drift and mostly comes back. Turning Keep colours off is the way out. */
    @Test fun aSlightFadeIsTakenForDrift() {
        val out = held { k -> frame(k) { v, _, _, _ -> v * (1 - 0.15f * k / (n - 1)) } }
        assertTrue("${luma(out.last())}", luma(out.last()) > 0.93f * luma(frame(n - 1)))
    }

    @Test fun aLampSwitchedOnOrOffIsLetThrough() {
        for (by in listOf(0.4f, 1.6f)) {
            fun lamp(k: Int) = frame(k) { v, _, _, _ -> if (k >= 20) v * by else v }
            val out = held { lamp(it) }
            for (k in listOf(20, 24, 32, n - 1)) assertEquals("x$by frame $k", 1f, luma(out[k]) / luma(lamp(k)), 0.12f)
        }
    }

    /** Someone walks into the shade: the place around them does not change, so (nearly) nothing is brought back. */
    @Test fun aWalkIntoTheShadeIsLetThrough() {
        fun walk(k: Int) = frame(k) { v, x, y, _ -> if (y > 25 && x in 55..95) v * (1 - 0.6f * minOf(1f, k / 24f)) else v }
        val out = held { walk(it) }
        for (k in listOf(12, 24, n - 1)) assertEquals("frame $k", luma(walk(k)), luma(out[k]), 5f)
    }

    /** ⚠⚠ The camera turns from a bright place to a dark room: the old hold lifted the room's black to 118 of 255. */
    @Test fun aTurnToADarkRoomKeepsItsBlack() {
        fun turn(k: Int): ByteArray {
            val edge = w - (k - 6).coerceAtLeast(0) * 5
            val bright = frame(k) { v, _, _, _ -> 120 + v * 0.5f }
            val dark = frame(k, kind = 2) { v, _, _, _ -> v * 0.25f }
            return ByteArray(bright.size) { i -> if ((i / 3) % w < edge) bright[i] else dark[i] }
        }
        val out = held { turn(it) }
        for (k in listOf(16, 24, 32, n - 1)) assertEquals("frame $k", luma(turn(k)), luma(out[k]), 8f)
    }

    /** ⚠ After a cut nothing of the first frame is left to compare with: the correction stays what it was. */
    @Test fun aCutKeepsTheCorrection() {
        val out = held { k -> frame(k, kind = if (k < 24) 0 else 3) { v, _, _, c -> drift(v, c, minOf(1f, k / 16f)) } }
        val want = means(frame(n - 1, 3)); val was = means(frame(n - 1, 3) { v, _, _, c -> drift(v, c, 1f) }); val got = means(out.last())
        for (c in 0 until 3) assertTrue("channel $c: ${was[c]} came to ${got[c]}, not ${want[c]}", abs(want[c] - got[c]) < 0.6f * abs(want[c] - was[c]) + 1f)
    }

    /** ⚠ A start from black sets no colours: the fade up is left to the byte. */
    @Test fun aFadeUpFromBlackIsLeftAlone() {
        val hold = WanHold(w, h)
        for (k in 0 until n) {
            val f = frame(k) { v, _, _, _ -> v * k / (n - 1) }
            val copy = f.copyOf()
            hold.apply(f)
            assertArrayEquals("frame $k", copy, f)
        }
    }

    /** One colour all over shows nothing to compare: untouched, at any size of frame. */
    @Test fun aFlatClipIsLeftAlone() {
        for ((fw, fh) in listOf(16 to 16, 40 to 24, 480 to 832)) {
            val hold = WanHold(fw, fh)
            for (k in 0 until 4) {
                val f = ByteArray(fw * fh * 3) { (150 - 10 * k).toByte() }
                hold.apply(f)
                assertTrue("${fw}x$fh frame $k", f.all { it == (150 - 10 * k).toByte() })
            }
        }
    }

    /** The share brought back only falls as it gets darker (or brighter), without a jump. */
    @Test fun theLimitIsSmooth() {
        for (way in listOf(1, -1)) {
            var last = 1f
            for (i in 0..80) {
                val l = WanHold.share(way * i / 100f)
                assertTrue("${way * i} %: $last then $l", l <= last && last - l < 0.11f)
                last = l
            }
            assertEquals("all of the light is let through", 0f, last, 0f)
        }
        assertEquals(1f, WanHold.share(WanHold.DRIFT), 0f)
        assertEquals(0f, WanHold.share(WanHold.REAL), 0f)
    }
}
