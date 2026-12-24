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
}
