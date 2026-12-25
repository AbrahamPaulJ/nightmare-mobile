package com.abrah.nightmare.npu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ [WanParts]: each part's prompt, and the colour lock that stops a long clip drifting darker part by part. */
class WanPartsTest {

    @Test fun aBlankOrMissingLineRepeatsThePartBefore() {
        assertEquals(listOf("a", "b", "b", "c"), WanParts.promptsFor("a", "b\n\nc", 4))
        assertEquals(listOf("a", "a", "a"), WanParts.promptsFor("a", "", 3))
        assertEquals(listOf("a", "x"), WanParts.promptsFor("a", "  x  \ny\nz", 2))
        assertEquals(listOf("a"), WanParts.promptsFor("a", "b", 1))
    }

    @Test fun theCountIsOneToTen() {
        assertEquals(1, WanParts.countOf(emptyMap()))
        assertEquals(10, WanParts.countOf(mapOf(WanParts.PARTS to "40")))
        assertEquals(1, WanParts.countOf(mapOf(WanParts.PARTS to "0")))
    }

    private fun frame(r: Int, g: Int, b: Int, n: Int = 4096): ByteArray =
        ByteArray(n * 3) { i -> val v = when (i % 3) { 0 -> r; 1 -> g; else -> b } + ((i / 3) % 17 - 8) * 3; v.coerceIn(0, 255).toByte() }

    private fun mean(rgb: ByteArray) = WanParts.stats(rgb, 1).mean

    /** ⭐ The tester's drift, part by part (mean 71 → 50, red rising against green): held near the first frame's. */
    @Test fun aDarkeningRedderSequenceIsHeldToTheFirstFrame() {
        val first = frame(80, 70, 63)
        val lock = WanParts.Lock(WanParts.stats(first))
        lock.apply(first.copyOf())
        var last = first
        for (k in 1..40) {
            val drift = k / 40.0
            last = frame((80 - 23 * drift).toInt(), (70 - 30 * drift).toInt(), (63 - 26 * drift).toInt())
            lock.apply(last)
        }
        val m = mean(last)
        assertEquals(80f, m[0], 4f)
        assertEquals(70f, m[1], 4f)
        assertEquals(63f, m[2], 4f)
    }

    /**
     * ⚠⚠ A part that comes out brighter than the frame it started from (S25: 67 → 85 at the first join) must be held on
     * its FIRST frame: smoothed across the join it flashed and faded over 6 frames.
     */
    @Test fun aJumpAtAJoinIsHeldOnItsFirstFrame() {
        val first = frame(80, 70, 63)
        val lock = WanParts.Lock(WanParts.stats(first))
        repeat(20) { lock.apply(first.copyOf()) }
        val jumped = frame(100, 90, 80)
        lock.restart()
        lock.apply(jumped)
        assertEquals(70f, mean(jumped)[1], 3f)
    }

    /** ⚠ A frame meant to look very different is nudged, never repainted: the shift and gain are held. */
    @Test fun aBigChangeIsOnlyNudged() {
        val anchor = WanParts.stats(frame(200, 200, 200))
        val dark = frame(40, 40, 40)
        WanParts.match(dark, WanParts.stats(dark), anchor)
        val m = mean(dark)
        assertTrue("moved at most 40% of the anchor's mean: ${m[0]}", m[0] <= 40 + WanParts.MAX_SHIFT * 200 + 1)
        assertTrue("but towards it: ${m[0]}", m[0] > 45)
    }

    @Test fun theFirstFrameIsUnchanged() {
        val f = frame(90, 60, 30)
        val copy = f.copyOf()
        WanParts.Lock(WanParts.stats(f)).apply(copy)
        val a = mean(f); val b = mean(copy)
        for (c in 0 until 3) assertEquals(a[c], b[c], 0.5f)
    }

    /** ⭐ Turbo from a picture darkens within ONE part too; from words it does not, and no other model was measured. */
    @Test fun onePartIsHeldOnTheFiveBFromAPictureOnly() {
        assertTrue(WanParts.holds(WanVideoNode.name, 1, picture = true))
        assertFalse("from words", WanParts.holds(WanVideoNode.name, 1, picture = false))
        for (other in listOf(WanA14Node.name, WanNsfw13Node.name, H3Node.name, WanFunNode.name))
            assertFalse(other, WanParts.holds(other, 1, picture = true))
        for (type in listOf(WanVideoNode.name, WanA14Node.name)) for (picture in listOf(true, false))
            assertTrue("$type in parts", WanParts.holds(type, 2, picture))
    }

    /** ⭐ The table [WanParts.match] reads gives the bytes the sum gives, clipped ends and all. */
    @Test fun theTableIsTheSum() {
        val rnd = java.util.Random(3)
        repeat(20) {
            val rgb = ByteArray(3 * 512).also(rnd::nextBytes)
            fun some() = WanParts.Stats(FloatArray(3) { rnd.nextFloat() * 255 }, FloatArray(3) { rnd.nextFloat() * 90 })
            val cur = some()
            val anchor = some()
            val want = ByteArray(rgb.size) { i ->
                val c = i % 3
                val gain = if (cur.sd[c] < 1f) 1f else (anchor.sd[c] / cur.sd[c]).coerceIn(1f / WanParts.MAX_GAIN, WanParts.MAX_GAIN)
                val room = WanParts.MAX_SHIFT * maxOf(anchor.mean[c], 8f)
                val target = cur.mean[c] + (anchor.mean[c] - cur.mean[c]).coerceIn(-room, room)
                Math.round(((rgb[i].toInt() and 0xFF) - cur.mean[c]) * gain + target).coerceIn(0, 255).toByte()
            }
            WanParts.match(rgb, cur, anchor)
            assertArrayEquals(want, rgb)
        }
    }

    /** ⭐ A one-part clip's file, held in place as its frames would be one by one, the header and what follows untouched. */
    @Test fun aFrameFileIsHeldInPlace() {
        val frames = (0 until 12).map { k -> frame(140 - 5 * k, 120 - 6 * k, 100 - 5 * k, 64 * 64) }
        val f = java.io.File.createTempFile("hold", ".nmv")
        try {
            val head = ByteArray(20) { it.toByte() }
            f.writeBytes(head + frames.reduce { a, b -> a + b } + byteArrayOf(7))
            var asked = 0
            WanParts.holdFile(f, 20, 64, 64, frames.size) { asked++ }
            val lock = WanParts.Lock(WanParts.stats(frames[0]), driftOnly = true)
            val want = frames.map { fr -> fr.copyOf().also(lock::apply) }.reduce { a, b -> a + b }
            assertArrayEquals(head + want + byteArrayOf(7), f.readBytes())
            assertEquals("a Cancel is asked for at every frame", frames.size, asked)
        } finally { f.delete() }
    }

    /** ⭐ One part is held against drift only. 17 % darker, the most measured, comes back; two channels' worth of cast too. */
    @Test fun aDriftOfOnePartIsHeld() {
        val first = frame(150, 120, 90)
        val lock = WanParts.Lock(WanParts.stats(first), driftOnly = true)
        var last = first
        for (k in 0..40) last = frame((150 * (1 - 0.17f * k / 40)).toInt(), (120 * (1 - 0.15f * k / 40)).toInt(), (90 * (1 - 0.1f * k / 40)).toInt()).also(lock::apply)
        val a = mean(first); val b = mean(last)
        for (c in 0 until 3) assertEquals("channel $c", a[c], b[c], 2f)
    }

    /** ⚠⚠ A scene that truly gets darker: its black was lifted to 118 when the hold took every change for drift. */
    @Test fun aClipThatReallyChangesItsLightIsLeftAlone() {
        val white = WanParts.Stats(FloatArray(3) { 230f }, FloatArray(3) { 45f })
        val room = WanParts.Stats(FloatArray(3) { 140f }, FloatArray(3) { 75f })
        fun black(weight: Float) = ByteArray(3).also { WanParts.match(it, room, white, weight) }[0].toInt() and 0xFF
        assertEquals("what several parts do", 118, black(1f))
        assertTrue("${black(WanParts.driftWeight(room, white))}", black(WanParts.driftWeight(room, white)) < 20)
        // Twice the drift and more: not one byte.
        val night = WanParts.Stats(FloatArray(3) { 60f }, FloatArray(3) { 30f })
        assertEquals(0f, WanParts.driftWeight(night, white), 0f)
        // One channel is enough: red alone gone, and green and blue are not pulled either (the cast).
        assertEquals(0f, WanParts.driftWeight(WanParts.Stats(floatArrayOf(100f, 230f, 230f), FloatArray(3) { 45f }), white), 0f)
        // An object on grey that turns red: held, grey came out teal.
        assertEquals(0f, WanParts.driftWeight(WanParts.Stats(floatArrayOf(150f, 80f, 80f), FloatArray(3) { 45f }), WanParts.Stats(FloatArray(3) { 100f }, FloatArray(3) { 45f })), 0f)
        assertEquals("17 % is drift", 1f, WanParts.driftWeight(WanParts.Stats(FloatArray(3) { 230f * 0.83f }, FloatArray(3) { 45f }), white), 0f)
    }

    /** ⚠ The coffee photo's worst clip, as measured: green and blue lose half of the little they have, and that is drift. */
    @Test fun aDarkChannelsDriftIsDrift() {
        val first = WanParts.Stats(floatArrayOf(128.7f, 39.8f, 15.5f), floatArrayOf(61f, 38.8f, 24.2f))
        for (later in listOf(floatArrayOf(119.6f, 21.1f, 6.2f), floatArrayOf(144.5f, 25.1f, 8.3f), floatArrayOf(118.6f, 22.5f, 6.5f)))
            assertEquals(1f, WanParts.driftWeight(WanParts.Stats(later, floatArrayOf(65f, 35f, 19f)), first), 0f)
    }

    /** ⚠ A start from black has no spread to hold to: every frame of a fade up was a little grey. */
    @Test fun aFadeUpFromBlackKeepsItsBlack() {
        val first = ByteArray(3 * 64)
        val lock = WanParts.Lock(WanParts.stats(first, 1), driftOnly = true)
        for (k in 0..60) {
            // Half the pixels stay black, half come up.
            val f = ByteArray(3 * 64) { i -> if ((i / 3) % 8 < 4) 0 else (k * 4).toByte() }
            lock.apply(f)
            assertEquals("frame $k", 0, f[0].toInt() and 0xFF)
        }
    }

    /** ⭐ The hint is one text for a clip of one part and of several. */
    @Test fun theHintNamesNoParts() {
        for ((dir, word) in listOf("" to "part", "-ja" to "パート", "-ko" to "구간", "-ru" to "част", "-zh" to "段")) {
            val hint = java.io.File("src/main/res/values$dir/strings.xml").readLines().single { "\"hint_wan_keep_colours\"" in it }
            assertFalse("$dir: $hint", word in hint)
        }
    }

    /** ⚠ Motion transfer makes its own parts: the knobs stay off its page. */
    @Test fun motionTransferHasNoPartKnobs() {
        assertTrue(WanFunNode.widgets.none { it.name in WanParts.KNOBS })
        assertTrue(WanVideoNode.widgets.map { it.name }.containsAll(WanParts.KNOBS))
        assertTrue(WanA14Node.widgets.map { it.name }.containsAll(WanParts.KNOBS))
    }
}
