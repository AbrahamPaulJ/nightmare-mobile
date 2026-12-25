package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐⭐ The residency gate, against the numbers it was derived from.
 *
 * ⚠⚠ Every figure here is a DEVICE MEASUREMENT from 2026-09-20, not a
 * plausible-looking constant — `Residency` has the table. The point of the test
 * is that the threshold cannot be nudged without one of these failing, because
 * the margin it sits in is the whole reason the gate is a footprint ratio
 * rather than a free-memory reading.
 */
class ResidencyTest {

    /** The dev phone: `MemTotal: 11379968 kB`. */
    private val phone12 = 11_379_968L * 1024

    /** A 16 GB Gen 5, taking the same ~5% firmware carve-out this phone shows. */
    private val phone16 = 15_500_000L * 1024

    /** Weights on disk, summed from the catalogue's `files`. */
    private val flux = 6_680_930_778L
    private val zimage = 8_767_512_164L

    /**
     * ⭐⭐ The pair the gate exists to separate, and the ONLY two DiT models
     * there are. FLUX.2 rendered three times back to back (49 s / 37 s / 38 s);
     * Z-Image rendered once and its second request killed the process.
     */
    @Test fun theTwoDitModelsFallOnOppositeSides() {
        assertFalse(
            "FLUX.2 renders repeatedly on this phone — releasing it would be a regression",
            Residency.releaseAfterRun(flux, phone12),
        )
        assertTrue(
            "Z-Image dies on its second render on this phone",
            Residency.releaseAfterRun(zimage, phone12),
        )
    }

    /**
     * ⭐⭐⭐ **The Gen 5 case, which is why there is no toggle.** More RAM is the
     * whole difference, and the gate reads it — so a 16 GB phone keeps both
     * models loaded without anyone opting out, and nothing here needs editing
     * when a bigger phone ships.
     */
    @Test fun aBiggerPhoneKeepsBothResident() {
        assertFalse(Residency.releaseAfterRun(flux, phone16))
        assertFalse(Residency.releaseAfterRun(zimage, phone16))
    }

    /**
     * ⚠⚠ The margin, asserted as a margin. Z-Image is 75% of this phone and
     * FLUX.2 is 57%; a threshold that drifted to either side of that gap would
     * silently start tearing down a working model or stop saving a broken one,
     * and both failures look like "the app got slower" rather than like a bug.
     */
    @Test fun theThresholdSitsInTheGapWithRoomOnBothSides() {
        val fluxShare = flux * 100 / phone12
        val zShare = zimage * 100 / phone12
        assertTrue("FLUX.2 measured 57% of RAM, got $fluxShare", fluxShare in 55..59)
        assertTrue("Z-Image measured 75% of RAM, got $zShare", zShare in 73..77)
        assertTrue(
            "the threshold must sit strictly between them",
            Residency.RESIDENT_SHARE_PERCENT in (fluxShare + 4)..(zShare - 4),
        )
    }

    /**
     * ⚠⚠ An unknown size answers FALSE. A wrong `true` costs a backend reload on
     * every Run for as long as it is wrong, so "I don't know" must mean "carry
     * on", never "tear down". Reachable for real: an imported checkpoint whose
     * directory cannot be walked reports 0 bytes.
     */
    @Test fun nothingKnownMeansCarryOn() {
        assertFalse(Residency.releaseAfterRun(0, phone12))
        assertFalse(Residency.releaseAfterRun(-1, phone12))
        assertFalse(Residency.releaseAfterRun(zimage, 0))
        assertFalse(Residency.releaseAfterRun(zimage, -1))
    }

    /** ⚠ Every SD/SDXL/Anima checkpoint we ship is far under the gate. */
    @Test fun ordinaryCheckpointsStayResident() {
        for (bytes in listOf(1_700_000_000L, 3_700_000_000L, 4_900_000_000L)) {
            assertFalse("$bytes must stay resident", Residency.releaseAfterRun(bytes, phone12))
        }
    }

    /** ⚠ The line a person reads names the model and both numbers. */
    @Test fun theReasonNamesTheModelAndTheNumbers() {
        val why = Residency.why("Z-Image Turbo", zimage, phone12)
        assertTrue(why, why.contains("Z-Image Turbo"))
        assertTrue(why, why.contains("8.2 GB"))
        assertTrue(why, why.contains("10.9 GB"))
    }

    /**
     * ⭐ The PHONE's floor: Klein 4B on a tester's 12 GB S25 Ultra left 0.8 GB and the phone went black (release);
     * the dev phone keeps 1.5 to 2.0 GB after the same model (keep). Unreadable never releases.
     */
    @Test fun aStarvedPhoneReleasesAndAComfortableOneKeeps() {
        val s25u = 12_508_000_000L
        assertTrue(Residency.phoneStarved(800_000_000L, s25u))
        assertFalse(Residency.phoneStarved(1_530_000_000L, phone12))
        assertFalse(Residency.phoneStarved(2_050_000_000L, phone12))
        assertFalse(Residency.phoneStarved(0L, s25u))
        assertFalse(Residency.phoneStarved(800_000_000L, 0L))
        // ⚠ A small phone still keeps a whole GiB.
        assertTrue(Residency.phoneStarved(900_000_000L, 6_000_000_000L))
    }

    /** ⭐ MOSS runs its parts from disk: what stays is its DiT, so a 12 GB phone keeps it; a launch that keeps nothing counts every file. */
    @Test
    fun aLaunchThatKeepsOnlyItsDitIsCountedByIt() {
        val files = 9_400_000_000L
        val dit = 3_640_000_000L
        assertTrue("by its files it was released after every Run", Residency.releaseAfterRun(Residency.heldBytes(files, 0L, dropsParts = false), phone12))
        assertFalse(Residency.releaseAfterRun(Residency.heldBytes(files, dit, dropsParts = false), phone12))
    }

    /** ⭐ 1.6.486 on the user's own phone (4.5 GB free, other apps open): MOSS keeps nothing then, and was still stopped after every Run. */
    @Test
    fun aLaunchThatDropsEveryPartHoldsNothing() {
        val files = 8_866_287_081L
        assertTrue("counted by its files it goes", Residency.releaseAfterRun(Residency.heldBytes(files, 0L, dropsParts = false), phone12))
        assertEquals(0L, Residency.heldBytes(files, 0L, dropsParts = true))
        assertFalse(Residency.releaseAfterRun(Residency.heldBytes(files, 0L, dropsParts = true), phone12))
        assertEquals("what is kept still counts", 3_217_359_072L, Residency.heldBytes(files, 3_217_359_072L, dropsParts = true))
        // ⚠ The phone's own floor is another rule and stays.
        assertTrue(Residency.phoneStarved(1_000_000_000L, phone12))
        assertEquals(
            "the model is not kept loaded between pictures: 4.5 GB free at launch, 5.8 GB needed. Each picture reads it again",
            Residency.whyNotKept(4_500_000_000L, 5_717_359_072L),
        )
    }

    /** ⚠ 5.70 GB free of 5.72 needed read "5.7 GB free, 5.7 GB needed"; free memory that cannot be read is not "0.0 GB". */
    @Test
    fun theSentenceNeverNamesTheSameNumberTwice() {
        for (free in longArrayOf(5_650_000_000L, 5_700_000_000L, 5_717_359_071L)) {
            val s = Residency.whyNotKept(free, 5_717_359_072L)!!
            assertTrue(s, "${if (free < 5_700_000_000L) "5.6" else "5.7"} GB free at launch, 5.8 GB needed" in s)
        }
        assertEquals(null, Residency.whyNotKept(0L, 5_717_359_072L))
    }

    /** ⭐ A game closed after a launch that could not keep MOSS: the engine is started again once, and not over and over. */
    @Test
    fun aModelNotKeptIsAskedAgainOnceWhenThereIsRoom() {
        val need = 5_717_359_072L
        assertTrue(Residency.keepAgain(7_000_000_000L, need, asked = false))
        assertFalse("once", Residency.keepAgain(7_000_000_000L, need, asked = true))
        assertFalse("at the edge it would flip back", Residency.keepAgain(need + 299_999_999L, need, asked = false))
        assertFalse("a launch that keeps it, or never would", Residency.keepAgain(7_000_000_000L, null, asked = false))
        assertFalse("unread", Residency.keepAgain(0L, need, asked = false))
    }
}
