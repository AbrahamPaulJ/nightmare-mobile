package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.T2V
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit V3-1: each run of a video batch is kept with ITS clip. `runBatch` never wrote `canvas.videos`, so the keep
 * found no clip (a still in Results) or the clip of an older Run (the same clip on every item).
 */
@RunWith(RobolectricTestRunner::class)
class BatchClipTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun run(name: String): Pair<GraphRun, File> {
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.single { it.type in VIDEO_MODEL_TYPES }.id
        val output = g.nodes.single { it.type == MediaOutputNode.name }.id
        val clip = File(app.cacheDir, "$name.mp4").apply { writeBytes(ByteArray(64) { 1 }) }
        val v = Value.Video(clip.path, frames = 9, w = 32, h = 16, posterId = "poster_$name")
        return GraphRun(emptyList(), mapOf(sampler to v, output to v), totalMs = 1) to clip
    }

    @Test
    fun eachRunOfAVideoBatchIsKeptWithItsOwnClip() {
        vm.openRecipe(RECIPES.first { it.id == T2V })
        val (first, clipA) = run("a")
        vm.landBatchRun(first)
        assertEquals(clipA, vm.clipForImage("poster_a"))
        val (second, clipB) = run("b")
        vm.landBatchRun(second)
        assertEquals(clipB, vm.clipForImage("poster_b"))
    }

    /** ⭐ Settings' share with the Info text: a clip shared from Results had it, the same clip shared from the Output went without. */
    @Test
    fun aClipOnTheOutputIsSharedWithItsInfo() {
        vm.openRecipe(RECIPES.first { it.id == T2V })
        vm.landBatchRun(run("a").first)
        val was = Prefs.shareText
        try {
            Prefs.setLowRam(app, Prefs.KEY_SHARE_TEXT, false)
            org.junit.Assert.assertNull("the switch is off", vm.nodeShareText("poster_a"))
            Prefs.setLowRam(app, Prefs.KEY_SHARE_TEXT, true)
            val shows = vm.canvas.previews.filterValues { it.first == "poster_a" }.keys + vm.canvas.rendered.filterValues { it == "poster_a" }.keys
            val text = vm.nodeShareText("poster_a").orEmpty()
            org.junit.Assert.assertTrue(text, text.isNotBlank())
            org.junit.Assert.assertTrue(text, shows.any { com.abrah.nightmare.ui.infoText(vm.detailsOfNode(it, leaving = true)) == text })
        } finally {
            Prefs.setLowRam(app, Prefs.KEY_SHARE_TEXT, was)
        }
    }
}
