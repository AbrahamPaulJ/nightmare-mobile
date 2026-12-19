package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.music.MusicNode
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The user, 2026-12-19: Use on a music model opens the Music flow on that model at once, with no flow popup; and the run
 * bar's mode card ([com.abrah.nightmare.canvas.RunCards]) is for the models that have a Run on choice, not for music.
 */
@RunWith(RobolectricTestRunner::class)
class UseMusicTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() {
        DitRoute.set(app, "moss_image_4step", RunOn.AUTO)
        vm.viewModelScope.cancel()
    }

    @Test
    fun useOnAMusicModelOpensItsFlowWithoutAsking() {
        for (model in listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)) {
            vm.askUseMusic(model)
            assertNull("no flow popup for $model", vm.pendingUse)
            assertEquals(model, vm.canvas.workflow.graph.nodes.single { it.type == MusicNode.name }.params[MusicNode.MODEL])
        }
        assertNull("music has no Run on", vm.runOnSpec)
    }

    /** ⭐ The mode card's model: a DiT picture flow's, never an SD 1.5 or a video one's; and a pick there is kept. */
    @Test
    fun theRunBarsModeIsTheFlowsDitModel() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val sampler = vm.canvas.workflow.graph.nodes.first { isSampler(it.type) }.id
        // ⚠ The param itself: [HarnessViewModel.setNodeModel] refuses a model this machine does not have.
        fun model(id: String) = vm.updateCanvas(vm.canvas.setParam(sampler, "model", id))
        model("absolutereality")
        assertNull("SD 1.5 has one route", vm.runOnSpec)
        model("moss_image_4step")
        assertEquals("moss_image_4step", vm.runOnSpec?.id)
        vm.setRunOn(vm.runOnSpec!!, RunOn.CPU)
        assertEquals(RunOn.CPU, DitRoute.choice("moss_image_4step"))
        vm.openRecipe(RECIPES.first { it.id == com.abrah.nightmare.canvas.T2V })
        assertNull("video has no Run on", vm.runOnSpec)
    }
}
