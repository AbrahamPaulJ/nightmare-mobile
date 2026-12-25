package com.abrah.nightmare.canvas

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Family
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The two "LoRA, ControlNet, IP-Adapter" flows looked open on the 8 Gen 1, 7+ Gen 3 and 8s Gen 3, where no SD 1.5 Swap model runs, and
 * Run ended in "no model at ... Push one there first" (2026-12-26).
 */
@RunWith(RobolectricTestRunner::class)
class SwapFlowGateTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val flows = RECIPES.filter { it.id == "swap_t2i" || it.id == "swap_i2i" }
    private fun caps(soc: String, arch: Int, vtcm: Int = 8) = DeviceProbe.Caps(arch = arch, vtcmMb = vtcm, measured = true, soc = soc, ramBytes = 11L shl 30)
    private val without = listOf(caps("SM8450", 69), caps("SM7675", 73, 2), caps("SM8635", 73, 4))

    @After
    fun backToThisPhone() = DeviceProbe.measuredForTest(null)

    @Test
    fun theyAreDimmedWhereNoSwapModelRuns() {
        assertEquals(2, flows.size)
        for (c in without) for (f in flows) {
            assertFalse("${f.id} on ${c.soc}", f.runsOnDevice(c))
            assertEquals("the chip's generation is not the reason", Refusal(R.string.cannot_run_it), flowRefusal(f, c, c.soc))
        }
        for (c in listOf(caps("SM8550", 73), caps("SM8735", 73), caps("SM8650", 75), caps("SM8750", 79), caps("SM8850", 81), caps("SM8975", 85)))
            for (f in flows) assertTrue("${f.id} on ${c.soc}", f.runsOnDevice(c))
        for (f in flows) assertTrue("a chip nobody knows", f.runsOnDevice(DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 2, measured = false, soc = "")))
    }

    @Test
    fun anImportedSwapModelOpensThem() {
        val mine = ModelCatalog.all.first { it.family == Family.SD15_SWAP }.copy(id = "mine", isCustom = true, builds = emptyList())
        for (c in without) assertTrue(c.soc, flows.first().copy(models = { listOf(mine) }).runsOnDevice(c))
    }

    /** ⚠ A saved flow still opens there, so Run says it too, before any launch. */
    @Test
    fun runSaysThisDeviceCannotRunIt() {
        val mine = ModelCatalog.all.first { it.family == Family.SD15_SWAP && !it.isCustom }
        assertEquals(mine.label + ": " + app.getString(R.string.cannot_run_it), refusedAtRun(mine.id))
    }

    /** ⭐ An import that was deleted ran on this very phone: the chip is not the reason, and nothing can be downloaded. */
    @Test
    fun runSaysAnImportThatIsGoneIsNotHere() {
        assertEquals(app.getString(R.string.model_not_here, "my-deleted-import"), refusedAtRun("my-deleted-import"))
    }

    /** What the run bar says for a kept Swap flow that names [model], on a chip with no Swap build. */
    private fun refusedAtRun(model: String): String {
        DeviceProbe.measuredForTest(without.last())
        val vm = HarnessViewModel(app)
        try {
            val w = flows.first().build()
            vm.openWorkflow(w.copy(graph = w.graph.copy(nodes = w.graph.nodes.map { if (it.type == com.abrah.nightmare.SdSampler.SD15_SWAP.name) it.copy(params = it.params + ("model" to model)) else it })))
            vm.runCanvas()
            repeat(400) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                if (vm.runError == null) Thread.sleep(5)
            }
            assertNull("nothing to download", vm.missingModel)
            return vm.runError.orEmpty()
        } finally { vm.viewModelScope.cancel() }
    }
}
