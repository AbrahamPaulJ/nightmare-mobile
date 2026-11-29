package com.abrah.nightmare

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers

/** ⭐ GitHub #156: a measured chip no table names keeps its measurement through a restart ([DeviceProbe.loadHmxVerdict]). */
@RunWith(RobolectricTestRunner::class)
class MeasuredCapsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @After
    fun reset() {
        DeviceProbe.measuredForTest(null)
        ctx.getSharedPreferences("device_probe", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun aMeasurementRoundTripsOnlyOnItsOwnChip() {
        val c = DeviceProbe.Caps(arch = 73, vtcmMb = 4, measured = true, soc = "SM7750")
        val back = DeviceProbe.decodeMeasured(DeviceProbe.encodeMeasured(c), "SM7750", 0L)
        assertEquals(c, back)
        assertNull("a backup restored on another phone", DeviceProbe.decodeMeasured(DeviceProbe.encodeMeasured(c), "SM8750", 0L))
        assertNull(DeviceProbe.decodeMeasured(null, "SM7750", 0L))
        assertNull(DeviceProbe.decodeMeasured("SM7750|x|4", "SM7750", 0L))
    }

    @Test
    fun anUntabledChipAsksForOneArchAfterARestart() {
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", "SM7750")
        val all = QnnPack.FILES.keys.toList()
        // Before any measurement: the floor, and every arch's runtime (the 168 MB the reporter's phone wanted offline).
        assertFalse(DeviceProbe.caps().measured)
        assertEquals(all, DeviceProbe.runtimeLibs(all))
        ctx.getSharedPreferences("device_probe", Context.MODE_PRIVATE).edit().putString("measured_caps", "SM7750|73|4").commit()
        DeviceProbe.loadHmxVerdict(ctx)
        assertTrue(DeviceProbe.caps().measured)
        assertEquals(73, DeviceProbe.caps().arch)
        assertEquals(4, DeviceProbe.caps().vtcmMb)
        val libs = DeviceProbe.runtimeLibs(all)
        assertEquals(setOf("libQnnHtp.so", "libQnnSystem.so", "libQnnHtpV73.so", "libQnnHtpV73Skel.so", "libQnnHtpV73Stub.so"), libs.toSet())
    }
}
