package com.abrah.nightmare.canvas

import com.abrah.nightmare.DeviceProbe
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review strings-1: the Reference tab's red "a reference is encoded at your output size" note showed on every chip.
 * Below v79 the backend reads a reference at about 0.5 MP whatever the output, so the note was false there.
 */
class ReferenceCostNoteTest {

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    @Test
    fun belowV79TheNoteIsNotShown() {
        assertFalse("8 Gen 3", showsReferenceCost(1024, 1024, caps(75, "SM8650")))
        assertFalse("8 Gen 2", showsReferenceCost(1024, 1024, caps(73, "SM8550")))
        assertFalse("8 Gen 1", showsReferenceCost(1024, 1024, caps(69, "SM8450")))
    }

    @Test
    fun anEightEliteStillSeesItAbove512() {
        assertTrue(showsReferenceCost(1024, 1024, caps(79, "SM8750")))
        assertTrue(showsReferenceCost(768, 768, caps(81, "SM8850")))
    }

    @Test
    fun at512OrBelowNoChipSeesIt() {
        assertFalse(showsReferenceCost(512, 512, caps(79, "SM8750")))
        assertFalse(showsReferenceCost(512, 512, caps(75, "SM8650")))
    }
}
