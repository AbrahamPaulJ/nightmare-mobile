package com.abrah.nightmare.npu

import com.abrah.nightmare.DeviceProbe
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ GitHub #122: Neodragon's contexts are v79 binaries, so a chip KNOWN to be below v79 never sees it. */
@RunWith(RobolectricTestRunner::class)
class VideoGateTest {

    private val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs get() = ctx.getSharedPreferences("nightmare.prefs", android.content.Context.MODE_PRIVATE)

    @org.junit.After
    fun forget() {
        prefs.edit().clear().commit()
        VideoGate.load(ctx, 1)
    }

    /** ⭐ Audit A12-6: the app swiped away in the seconds after an update hid Neodragon until the next update. */
    @Test
    fun aProbeCutShortIsAskedOnceMoreOnAPhoneThatPassedBefore() {
        prefs.edit().putString("video_gate_1", "yes").putString("video_gate_2", "probing").commit()
        VideoGate.load(ctx, 2)
        assertEquals("asked again", null, VideoGate.supported)
        // It dies again.
        prefs.edit().putString("video_gate_2", "probing").commit()
        VideoGate.load(ctx, 2)
        assertEquals("twice is a no", false, VideoGate.supported)
        VideoGate.load(ctx, 2)
        assertEquals("and stays one", false, VideoGate.supported)
    }

    @Test
    fun aProbeThatDiedOnAPhoneThatNeverPassedIsANo() {
        prefs.edit().putString("video_gate_1", "no").putString("video_gate_2", "probing").commit()
        VideoGate.load(ctx, 2)
        assertEquals(false, VideoGate.supported)
    }

    /** ⭐ Audit A12-6: hidden is hidden, but files already here keep a row, with nothing on it but Delete. */
    @Test
    fun aHiddenNeodragonShowsOnlyWhileItsFilesAreHere() {
        val row = com.abrah.nightmare.ui.VideoRow(installedBytes = 5L, totalBytes = 9L, missing = listOf("x"), weightsMissing = emptyList())
        assertEquals(row, row.shown(hidden = false))
        assertTrue(row.shown(hidden = true)!!.deleteOnly)
        assertEquals(null, row.copy(installedBytes = 0L).shown(hidden = true))
    }

    private fun caps(arch: Int, soc: String, qualcomm: Boolean = true) =
        DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = false, soc = soc, qualcomm = qualcomm)

    @Test
    fun anEightSGen4IsBelowTheFloor() = assertTrue(VideoGate.belowFloor(caps(73, "SM8735")))

    @Test
    fun anEightEliteIsNot() = assertFalse(VideoGate.belowFloor(caps(79, "SM8750")))

    @Test
    fun anUnknownChipStillAsksTheCanary() =
        assertFalse(VideoGate.belowFloor(caps(DeviceProbe.FLOOR_ARCH, "XYZ1234")))

    @Test
    fun aChipKnownNotToBeASnapdragonIsBelowIt() = assertTrue(VideoGate.belowFloor(caps(DeviceProbe.FLOOR_ARCH, "MT6989", qualcomm = false)))
}
