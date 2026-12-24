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
        // ⚠ The chip name decides routes by itself now ([DeviceProbe.NO_FP16_SOCS]): never left to the next test class.
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", "")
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

    /**
     * ⭐ 2026-12-24: known by name to have no fp16, and still measured. Their arch and memory are not in a table: a 7 Gen 4's 4 MB is what
     * opens Mr.J's `8sgen3` SDXL there (GitHub #197), and nobody has read a 7s Gen 3 at all.
     */
    @Test
    fun aChipKnownOnlyToLackFp16IsStillMeasured() {
        for ((soc, name) in listOf("SM7750" to "7 Gen 4", "SM7635" to "7s Gen 3")) {
            ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", soc)
            DeviceProbe.measuredForTest(null)
            assertTrue(soc, DeviceProbe.needsMeasuring())
            val c = DeviceProbe.caps()
            assertTrue(soc, c.noNpuFp16)
            assertEquals(name, DeviceProbe.DIT_NO_HMX_SOCS[soc])
            assertFalse("$soc is not judged before that", c.known)
            assertEquals(DeviceProbe.FLOOR_ARCH, c.arch)
            assertEquals(DeviceProbe.FLOOR_VTCM_MB, c.vtcmMb)
        }
        // ⚠ The 7+ Gen 3 is in the arch table (v73), so it is not measured: its memory stays the floor, never the 8s Gen 3's 4 MB.
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", "SM7675")
        DeviceProbe.measuredForTest(null)
        assertEquals(73, DeviceProbe.caps().arch)
        assertEquals(DeviceProbe.FLOOR_VTCM_MB, DeviceProbe.caps().vtcmMb)
    }
}
