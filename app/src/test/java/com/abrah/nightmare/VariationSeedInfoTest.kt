package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.underNames
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ A random variation seed is named by its number in Info and in the saved file: "0" would not make the picture again. */
@RunWith(RobolectricTestRunner::class)
class VariationSeedInfoTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun infoNamesTheVariationSeedThatWasUsed() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g0 = vm.canvas.workflow.graph
        val s = g0.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val out = g0.nodes.first { it.type == MediaOutputNode.name }.id
        // ⚠ SD 1.5, whichever model the flow opened with: the DiT models take no variation seed.
        val sd = Graph(g0.nodes.map {
            if (it.id != s.id) it else it.copy(type = SdSampler.SD15.name, params = it.params + mapOf(SdSampler.SUBSEED to "0", SdSampler.SUBSEED_STRENGTH to "0.3"))
        }).withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "false"))
        val ran = vm.canvas.workflow.copy(graph = sd)
        vm.updateCanvas(vm.canvas.copy(workflow = ran))
        val label = app.getString(R.string.knob_subseed)
        fun land(detail: String): String {
            vm.noteNodeRun(NodeRun(s.id, SdSampler.SD15.name, Outcome.RAN, 900L, detail))
            val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
            vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), ran)
            return id
        }
        val id = land("seed 11  variation seed 22  900 ms")
        assertEquals("22", vm.detailsOfNode(out).toMap()[label])
        val png = vm.canvasPngInfo(id, always = true)!!
        assertTrue(png.parameters, "$label: 22" in png.parameters)
        // ⚠ The next picture, whose seed was typed or is not known, does not borrow this one's.
        land("seed 11  900 ms")
        assertFalse(label in vm.detailsOfNode(out).toMap())
    }

    @Test
    fun itsRecordFollowsARenamedNodeAndLeavesATypedSeedAlone() {
        assertEquals(mapOf(variationMark("b") to "22"), mapOf(variationMark("a") to "22").underNames(mapOf("a" to "b")))
        val mark = mapOf(variationMark("a") to "22")
        assertEquals("22", withRolledVariation(mapOf(SdSampler.SUBSEED to "0"), mark, "a")[SdSampler.SUBSEED])
        assertEquals("7", withRolledVariation(mapOf(SdSampler.SUBSEED to "7"), mark, "a")[SdSampler.SUBSEED])
        assertEquals("fix seed 2 is not it", null, rolledVariationIn("seed 1  fix seed 2  900 ms"))
    }
}
