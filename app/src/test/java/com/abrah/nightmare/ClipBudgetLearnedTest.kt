package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The smaller budget a refused clip teaches: for this session, and one step for each press of Run. */
@RunWith(RobolectricTestRunner::class)
class ClipBudgetLearnedTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val wan = ModelCatalog.WAN22.id

    /** Every word any preference file holds. */
    private fun stored(): String = java.io.File(ctx.dataDir, "shared_prefs").list().orEmpty()
        .joinToString { ctx.getSharedPreferences(it.removeSuffix(".xml"), Context.MODE_PRIVATE).all.toString() }

    @Before
    fun an8Gen2() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550", ramBytes = 12L shl 30))
        DeviceProbe.forgetClipCapsForTest()
        BackendProcess.runStarts(repeat = false)
    }

    @After
    fun back() {
        BackendProcess.launchedForTest(null, null, null)
        BackendProcess.runEnded()
        DeviceProbe.forgetClipCapsForTest()
        DeviceProbe.measuredForTest(null)
    }

    @Test
    fun aClipsBudgetIsNotKeptOnThePhone() {
        BackendProcess.launchedForTest(ctx, wan, "2.0")
        assertEquals("1.5", BackendProcess.learnDitMapLimit())
        assertEquals("the next clip launches at it", "1.5", DeviceProbe.ownDitMapCap(wan))
        // ⚠ A picture's is kept, and its write must not take the clip's along.
        BackendProcess.launchedForTest(ctx, "z_image_turbo", "2.25")
        assertEquals("1.75", BackendProcess.learnDitMapLimit())
        assertTrue(stored(), "z_image_turbo=1.75" in stored())
        assertFalse(stored(), wan in stored())
    }

    @Test
    fun onePressTakesOneStep() {
        BackendProcess.launchedForTest(ctx, wan, "2.0")
        assertEquals("1.5", BackendProcess.learnDitMapLimit())
        BackendProcess.runEnded()
        BackendProcess.runStarts(repeat = true)
        BackendProcess.launchedForTest(ctx, wan, "1.5")
        assertNull("the app's own repeat", BackendProcess.learnDitMapLimit())
        assertEquals("1.5", DeviceProbe.ownDitMapCap(wan))
        BackendProcess.runEnded()
        BackendProcess.runStarts(repeat = false)
        assertEquals("the person pressed Run again", "1.25", BackendProcess.learnDitMapLimit())
        // ⚠ A repeat after a restart that taught nothing may still learn its first step.
        BackendProcess.runStarts(repeat = false)
        BackendProcess.runStarts(repeat = true)
        BackendProcess.launchedForTest(ctx, wan, "2.0")
        assertEquals("1.5", BackendProcess.learnDitMapLimit())
    }
}
