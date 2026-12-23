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

/**
 * ⭐ A phone with no Snapdragon has no Hexagon NPU: it is offered nothing that needs one and fetches none of its files.
 * Until 1.6.481 every one of them downloaded all 23 runtime files, 204 MB, before its first model. ⚠ The second half
 * holds every Snapdragon to exactly the files it got before.
 */
@RunWith(RobolectricTestRunner::class)
class NoSnapdragonTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val all = QnnPack.FILES.keys.toList()

    /** `Build.SOC_MANUFACTURER` to `Build.SOC_MODEL`: a Dimensity, two Exynos, a Tensor, and a MediaTek that names no maker. */
    private val others = listOf("Mediatek" to "MT6989", "Samsung" to "s5e9945", "Samsung" to "Exynos 2400", "Google" to "Tensor G4", "" to "MT6835")

    private fun onChip(maker: String, soc: String) {
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MANUFACTURER", maker)
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", soc)
        ctx.getSharedPreferences("device_probe", Context.MODE_PRIVATE).edit().clear().commit()
        DeviceProbe.measuredForTest(null)
        DeviceProbe.loadHmxVerdict(ctx)
    }

    @After
    fun clear() = onChip("", "")

    @Test
    fun itFetchesNoNpuRuntimeAndIsNotMeasured() {
        for ((maker, soc) in others) {
            onChip(maker, soc)
            assertFalse(soc, DeviceProbe.caps().qualcomm)
            assertEquals(soc, emptyList<String>(), DeviceProbe.runtimeLibs(all))
            assertEquals(soc, 0L, QnnPack.missingBytes(BackendProcess.runtimeDir(ctx), DeviceProbe.runtimeLibs(all)))
            // The probe unpacks and runs that runtime: opening Models started the download.
            assertFalse(soc, DeviceProbe.needsMeasuring())
        }
    }

    @Test
    fun itIsOfferedNoModelThatRunsOnlyOnTheNpu() {
        fun tree(tag: String) = """[{"type":"file","path":"some_v1_qnn2.28_$tag.zip","size":1244200929}]"""
        for ((maker, soc) in others) {
            onChip(maker, soc)
            val caps = DeviceProbe.caps()
            for (spec in ModelCatalog.builtIn.filter { !it.isDit }) assertNull("${spec.id} on $soc", spec.buildFor(caps))
            for (tag in listOf("min", "8gen1", "8gen2", "8sgen3", "8gen3")) {
                val e = MrjCatalog.qnnEntries("Mr-J-369/Some-V1-SD1.5-qnn2.28", tree(tag), caps.arch, caps.vtcmMb, 0L)
                assertTrue("$tag on $soc", e.isNotEmpty() && e.all { MrjCatalog.fitFor(it, caps) == MrjCatalog.Fit.NO })
            }
            // ⭐ What really runs there stays: the engine's upscalers have no chip gate.
            assertTrue(soc, UpscalerCatalog.ALL.flatMap { it.builds }.filter { it.anyChip }.all { it.runsOn(caps) })
            // ⚠ ...and is asked for the CPU: the backend's own default is the NPU, a device the engine does not find there.
            assertEquals(soc, mapOf("X-Upscaler-Device" to "CPU"), Ops.upscalerDevice(caps))
        }
    }

    @Test
    fun everySnapdragonGetsTheFilesItGotBefore() {
        val shared = setOf("libQnnHtp.so", "libQnnSystem.so")
        for ((soc, arch) in DeviceProbe.SOC_TO_ARCH) {
            for (maker in listOf("QTI", "Qualcomm", "")) {
                onChip(maker, soc)
                assertTrue(soc, DeviceProbe.caps().qualcomm)
                assertEquals(soc, shared + setOf("libQnnHtpV$arch.so", "libQnnHtpV${arch}Skel.so", "libQnnHtpV${arch}Stub.so"), DeviceProbe.runtimeLibs(all).toSet())
                // ⚠ Never silent: with these files gone, `prepareRuntime` fetches them or throws, before any process starts.
                assertTrue(soc, QnnPack.missingBytes(java.io.File(ctx.cacheDir, "none"), DeviceProbe.runtimeLibs(all)) > 20_000_000L)
                assertTrue(soc, Ops.upscalerDevice(DeviceProbe.caps()).isEmpty())
            }
        }
        // ⚠ One no table knows still gets every arch and is measured, and so does a chip that names no maker at all.
        for ((maker, soc) in listOf("QTI" to "SM7750", "Samsung" to "SM7750", "" to "")) {
            onChip(maker, soc)
            assertEquals("$maker $soc", all, DeviceProbe.runtimeLibs(all))
            assertTrue("$maker $soc", DeviceProbe.needsMeasuring())
        }
    }
}
