package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ⭐ Engine `dit/302` stays asleep: no launch of the DiT engine has the INT8 unit alone without `NM_CONV3D_I8=0`. */
class Int8UnitTest {
    private val chips = listOf("SM8635", "SM8735", "SM7750", "SM8550", "SM8650", "SM8750", "SM8450", "SM7675").map { soc ->
        DeviceProbe.Caps(arch = DeviceProbe.SOC_TO_ARCH[soc] ?: 69, vtcmMb = 4, measured = true, soc = soc)
    }

    @Test
    fun everyLaunchOnTheInt8UnitLeavesThe3dConvolutionsToTheCpu() {
        var asked = 0
        val envs = chips.flatMap { c ->
            ModelCatalog.all.flatMap { m -> listOf(null, "/x/tiny").map { BackendProcess.hmxEnv(m, c, it) } } + BackendProcess.upscalerHmxEnv(c)
        }
        for (e in envs) {
            assertEquals(e.toString(), e[BackendProcess.I8ONLY_KEY]?.let { "0" }, e[BackendProcess.CONV3D_I8_KEY])
            if (BackendProcess.I8ONLY_KEY in e) asked++
        }
        // the control: some of these launches do ask for it, or the loop above proves nothing
        assertTrue("$asked of ${envs.size}", asked > 0)
    }

    /** ⚠ And by the source: the key is set at that one place. Music's engine is another program, without `dit/302`. */
    @Test
    fun theKeyIsSetAtOnePlace() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val set = Regex("""(I8ONLY_KEY|"GGML_HEXAGON_HMX_I8ONLY")\s*(to|,)\s*"1"""")
        val hits = root.walk().filter { it.extension == "kt" }.flatMap { f -> f.readLines().filter { set.containsMatchIn(it) }.map { f.name } }.toList()
        assertEquals(listOf("BackendProcess.kt", "MusicNode.kt"), hits.sorted())
    }
}
