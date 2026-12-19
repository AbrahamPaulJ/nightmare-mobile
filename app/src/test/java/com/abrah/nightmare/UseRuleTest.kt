package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanFunNode
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ Use's one rule (the user, 2026-12-19): a model with exactly one flow opens it at once, one with two or more asks
 * which. ⚠ Counted per model here as in the app, so a flow added to a model changes what is expected with no edit.
 */
@RunWith(RobolectricTestRunner::class)
class UseRuleTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun nodes() = vm.canvas.workflow.graph.nodes.map { it.type }

    /** Motion transfer and H3 Reference have one flow each: opened, on that model. */
    @Test
    fun aVideoModelWithOneFlowOpensIt() {
        vm.askUseWan(ModelCatalog.WAN22_FUN)
        assertNull(vm.pendingUse)
        assertTrue(nodes().toString(), WanFunNode.name in nodes())
        vm.askUseWan(ModelCatalog.MINIMAX_H3_REF)
        assertNull(vm.pendingUse)
        assertTrue(nodes().toString(), H3Node.name in nodes())
    }

    /** …and the ones with a real choice still ask, leaving the canvas alone until it is made. */
    @Test
    fun aModelWithTwoFlowsStillAsks() {
        for (ask in listOf({ vm.askUseWan(ModelCatalog.WAN22) }, { vm.askUseWan(ModelCatalog.MINIMAX_H3) }, { vm.askUseLivePortrait() }, { vm.askUseVideo() })) {
            val before = vm.canvas.workflow.graph
            ask()
            assertTrue(vm.pendingUse!!.offer.size > 1)
            assertEquals(before, vm.canvas.workflow.graph)
            vm.cancelUse()
        }
        // ⭐ The choice still carries what Use was pressed on.
        vm.askUseWan(ModelCatalog.MINIMAX_H3)
        val p = vm.pendingUse!!
        vm.confirmUse(p.spec, p.offer.first())
        assertTrue(nodes().toString(), H3Node.name in nodes())
        assertNull(vm.pendingUse)
    }

    /** ⭐ Mr.J's tab too: its Use went round the rule and only selected the model. */
    @Test
    fun aMrjModelFollowsTheSameRule() {
        val spec = ModelCatalog.byId("flux2_klein_4b")!!
        vm.useMrj(MrjCatalog.Entry("repo", "f.gguf", 1L, MrjCatalog.Kind.entries.first { it != MrjCatalog.Kind.UPSCALER }, spec.family, spec.id, spec.label, false))
        assertEquals(RECIPES.filter { it.runsOn(spec) }, vm.pendingUse!!.offer)
    }

    /** Every checkpoint in the catalogue: the popup exactly where its flows number more than one. */
    @Test
    fun theCountDecidesForEveryCheckpoint() {
        val counts = ModelCatalog.builtIn.associateWith { spec -> RECIPES.count { it.runsOn(spec) } }.filterValues { it > 0 }
        // ⚠ One per family and count: opening a flow for each of ~50 checkpoints is slow and proves the same thing.
        val picked = counts.entries.groupBy { it.key.family to (it.value == 1) }.map { it.value.first() }
        assertTrue("both kinds are covered", picked.any { it.value == 1 } && picked.any { it.value > 1 })
        for ((spec, n) in picked) {
            vm.askUse(spec)
            if (n == 1) assertNull("${spec.id} has one flow", vm.pendingUse) else assertNotNull("${spec.id} has $n flows", vm.pendingUse)
            vm.cancelUse()
        }
    }
}
