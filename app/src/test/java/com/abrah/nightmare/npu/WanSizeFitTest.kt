package com.abrah.nightmare.npu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review round four: every size the Width and Height sliders can leave is one Run accepts. Within 832x480's pixels
 * (the NSFW 1.3B on every phone, Turbo and the 14B below the 8 Elite) Width dragged to 1280 gave 1280x320, which is
 * over that area: the other side could not go under 320 and the dragged one was never brought down. Run then refused
 * the size the slider had just offered.
 */
class WanSizeFitTest {

    private val profiles = mapOf(
        "Turbo" to WanVideoNode.TURBO,
        "Turbo on an 8 Gen 1" to WanVideoNode.GEN1,
        "Turbo below the 8 Elite" to WanVideoNode.TURBO_V73,
        "14B" to WanVideoNode.A14B,
        "14B below the 8 Elite" to WanVideoNode.A14B_LOW_ARCH,
        "NSFW 1.3B" to WanVideoNode.NSFW13,
        "MiniMax H3" to WanVideoNode.H3,
    )

    @Test
    fun everySizeTheSlidersCanLeaveIsWithinTheArea() {
        for ((name, p) in profiles) {
            for (w in p.minSide..p.maxSide step p.grid) for (h in p.minSide..p.maxSide step p.grid) {
                for (widthMoved in listOf(true, false)) {
                    val (fw, fh) = WanVideoNode.fitArea(w, h, widthMoved, p)
                    val said = "$name: ${w}x$h -> ${fw}x$fh"
                    assertTrue(said, fw.toLong() * fh <= p.maxArea)
                    assertTrue(said, fw in p.minSide..p.maxSide && fh in p.minSide..p.maxSide)
                    assertEquals(said, 0, fw % p.grid)
                    assertEquals(said, 0, fh % p.grid)
                }
            }
        }
    }

    /** ⭐ The longest side 832x480's pixels allow is 1248, with the other at its shortest. */
    @Test
    fun theDraggedSideStopsWhereTheOtherIsAtItsShortest() {
        assertEquals(1248 to 320, WanVideoNode.fitArea(1280, 480, widthMoved = true, WanVideoNode.NSFW13))
        assertEquals(1248 to 320, WanVideoNode.fitArea(1264, 480, widthMoved = true, WanVideoNode.NSFW13))
        assertEquals(320 to 1248, WanVideoNode.fitArea(480, 1280, widthMoved = false, WanVideoNode.GEN1))
        assertEquals(1248 to 320, WanVideoNode.fitArea(1280, 1280, widthMoved = true, WanVideoNode.TURBO_V73))
    }

    /** ⚠ Where the other side still has room, the dragged side is kept, as it was. */
    @Test
    fun aSizeWithRoomKeepsTheDraggedSide() {
        assertEquals(832 to 480, WanVideoNode.fitArea(832, 480, widthMoved = true, WanVideoNode.NSFW13))
        assertEquals(1152 to 336, WanVideoNode.fitArea(1152, 480, widthMoved = true, WanVideoNode.NSFW13))
        assertEquals(1280 to 704, WanVideoNode.fitArea(1280, 1280, widthMoved = true))
        assertEquals(704 to 1280, WanVideoNode.fitArea(1280, 1280, widthMoved = false))
        assertEquals(1280 to 720, WanVideoNode.fitArea(1280, 1280, widthMoved = true, WanVideoNode.A14B))
    }

    // ---- the lowest size (the owner's call, 2026-12-24) ----------------------------------------------

    private val least = 480 * 480
    private val turbos = listOf(WanVideoNode.TURBO, WanVideoNode.TURBO_V73, WanVideoNode.GEN1, WanVideoNode.GEN1_LOW_RAM)

    /** ⭐ Turbo on every chip: no pair of sliders and no saved flow gives fewer pixels than 480x480. */
    @Test
    fun turboNeverGoesUnder480x480WorthOfPixels() {
        for (p in turbos) for (w in p.minSide..p.maxSide step p.grid) for (h in p.minSide..p.maxSide step p.grid) {
            for (widthMoved in listOf(true, false)) {
                val (fw, fh) = WanVideoNode.fitArea(w, h, widthMoved, p)
                assertTrue("${w}x$h -> ${fw}x$fh", fw * fh in least..p.maxArea)
                // The side under the finger is kept: only the other one grows.
                if (w * h < least) assertEquals("${w}x$h", if (widthMoved) w else h, if (widthMoved) fw else fh)
            }
        }
        assertEquals(320 to 736, WanVideoNode.fitArea(320, 480, widthMoved = true))
        assertEquals(736 to 320, WanVideoNode.fitArea(480, 320, widthMoved = false))
        assertEquals(480 to 480, WanVideoNode.fitArea(480, 480, widthMoved = true))
    }

    /** ⚠ A drag reports the same value many times and starts from the pair before: each value gives one size, for good. */
    @Test
    fun aDragNeverJumpsBetweenTwoSizes() {
        for (p in turbos) for (start in p.minSide..p.maxSide step p.grid) {
            var now = WanVideoNode.fitArea(832, start, widthMoved = false, p)
            var other = now.second
            // A finger to the left, a pixel at a time.
            for (x in now.first downTo p.minSide) {
                val next = WanVideoNode.fitArea(x, now.second, widthMoved = true, p)
                assertEquals("${p.maxArea}: $x from $now", next, WanVideoNode.fitArea(x, next.second, widthMoved = true, p))
                assertEquals("and through the other slider", next, WanVideoNode.fitArea(next.first, next.second, widthMoved = false, p))
                assertTrue("the width only shrinks", next.first <= now.first)
                assertTrue("the height only grows", next.second >= other)
                now = next
                other = next.second
            }
        }
    }

    /** ⭐ A saved flow's smaller size: raised, in its shape as near as the grid allows, and no larger than it takes. */
    @Test
    fun aSmallerSizeInAFlowIsRaisedInItsShape() {
        fun size(w: Int, h: Int, p: WanVideoNode.WanProfile = WanVideoNode.TURBO) =
            WanVideoNode.sizeOf(mapOf("width" to "$w", "height" to "$h"), p)
        assertEquals(480 to 480, size(320, 320))
        assertEquals(672 to 384, size(640, 352))
        assertEquals(384 to 672, size(352, 640))
        for (p in turbos) for (w in p.minSide..p.maxSide step p.grid) for (h in p.minSide..p.maxSide step p.grid) {
            val (rw, rh) = size(w, h, p)
            if (w * h >= least) { assertEquals(w to h, rw to rh); continue }
            assertTrue("${w}x$h -> ${rw}x$rh", rw * rh in least..least * 115 / 100)
            val off = kotlin.math.abs(kotlin.math.ln((rw.toDouble() / rh) / (w.toDouble() / h)))
            assertTrue("${w}x$h -> ${rw}x$rh is $off off", off < 0.06)
        }
    }

    /** ⚠ Match picture and a clip that follows its picture ask for as many pixels as the size has: rounding down stays over. */
    @Test
    fun aPicturesShapeIsNotUnderItEither() {
        for ((w, h) in listOf(1024 to 1024, 1080 to 1920, 1920 to 1080, 4032 to 3024, 512 to 768, 333 to 517)) {
            val (mw, mh) = WanVideoNode.matchShape(w, h, WanVideoNode.TURBO, area = least)
            assertTrue("${w}x$h -> ${mw}x$mh", mw * mh >= least)
            WanVideoNode.exactShape(w, h, WanVideoNode.TURBO, area = least)?.let { (ew, eh) -> assertTrue("${ew}x$eh", ew * eh >= least) }
        }
    }

    /** ⚠ A picture framed for the old shape is trimmed to the new one: the run scales a crop's two sides apart. */
    @Test
    fun thePicturesCropFollowsARaisedSize() {
        val p = mapOf("width" to "320", "height" to "576", "x" to "0.1", "y" to "0.2", "w" to "0.5", "h" to "0.6")
        val run = WanVideoNode.atRunSize(p, WanVideoNode.TURBO)
        assertEquals("384" to "672", run["width"] to run["height"])
        fun of(m: Map<String, String>, k: String) = m.getValue(k).toDouble()
        // Its shape against the clip's, before and after: the same, so nothing is stretched.
        assertEquals((0.5 / 0.6) / (320.0 / 576), (of(run, "w") / of(run, "h")) / (384.0 / 672), 1e-4)
        assertTrue(of(run, "w") <= 0.5001 && of(run, "h") <= 0.6001)
        assertEquals("the same centre", 0.35, of(run, "x") + of(run, "w") / 2, 1e-4)
        assertEquals("the same centre", 0.5, of(run, "y") + of(run, "h") / 2, 1e-4)
        // A size that is large enough leaves everything as it was.
        val large = p + ("width" to "480")
        org.junit.Assert.assertSame(large, WanVideoNode.atRunSize(large, WanVideoNode.TURBO))
    }

    /** ⭐ The 14B, the NSFW 1.3B and MiniMax H3 keep their range. */
    @Test
    fun theOtherModelsKeepTheirSmallestSize() {
        for (p in listOf(WanVideoNode.A14B, WanVideoNode.A14B_LOW_ARCH, WanVideoNode.NSFW13, WanVideoNode.H3)) {
            val s = p.minSide
            assertEquals(s to s, WanVideoNode.fitArea(s, s, widthMoved = true, p))
            assertEquals(s to s, WanVideoNode.sizeOf(mapOf("width" to "$s", "height" to "$s"), p))
        }
    }
}
