package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A14-3: "Send to a flow" offered flows the phone's chip cannot run, and opened them. */
@RunWith(RobolectricTestRunner::class)
class SendToChipTest {

    @Test
    fun sendToOffersOnlyFlowsThisChipRuns() {
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext())
        try {
            val gen2 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = false, soc = "SM8550")
            val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = false, soc = "SM8750")
            val gated = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOnDevice(elite) && !it.runsOnDevice(gen2) }.map { it.id }.toSet()
            val onElite = vm.sendRecipes(elite).map { it.id }.toSet()
            // The control: the gate is what removes them, so the newer chip must be offered at least one of them.
            assertTrue("no gated flow takes a picture: $gated", onElite.any { it in gated })
            assertEquals(emptySet<String>(), vm.sendRecipes(gen2).map { it.id }.toSet() intersect gated)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
