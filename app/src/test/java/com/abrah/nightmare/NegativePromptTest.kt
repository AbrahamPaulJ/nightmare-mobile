package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.T2V14
import com.abrah.nightmare.canvas.recipesWithId
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.musicWorkflow
import com.abrah.nightmare.canvas.textToVideoWorkflow
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.VideoGate
import com.abrah.nightmare.npu.WanA14Node
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ [NegativePrompt] (the user, 2026-12-28, "Hide it there"): the box, and what a result says of it. */
@RunWith(RobolectricTestRunner::class)
class NegativePromptTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() = vm.viewModelScope.cancel()

    private val wire = mapOf("prompt" to Source("p"))
    private fun unread(vararg fed: Node) = NegativePrompt.unread(Graph(listOf(Node("p", PromptNode.name)) + fed), "p")

    @Test
    fun nothingThatMakesAClipOrASongReadsOne() {
        for (type in WAN_TYPES + VideoGate.VIDEO_TYPE + MusicNode.name) assertTrue(type, unread(Node("s", type, inputs = wire)))
        val matte = ModelCatalog.byId("rmbg3")!!
        assertTrue("the background remover", unread(Node("s", samplerTypeOf(matte), mapOf("model" to matte.id), wire)))
    }

    /** ⚠ Fast models start at CFG 1 and read it once CFG is raised: their box stays. */
    @Test
    fun everyOtherPictureModelKeepsIt() {
        for (spec in ModelCatalog.builtIn.filter { !it.matte && it.family != Family.WAN })
            assertFalse(spec.id, unread(Node("s", samplerTypeOf(spec), mapOf("model" to spec.id), wire)))
        assertFalse("a prompt that feeds nothing yet", unread())
    }

    /** ⚠ Text to video (14B): one prompt feeds the first frame's picture model and the clip, and the picture model reads it. */
    @Test
    fun oneReaderIsEnough() {
        val g = recipesWithId(T2V14).single().build().graph
        val clip = g.nodes.single { it.type == WanA14Node.name }
        assertFalse(NegativePrompt.unread(g, clip.inputs["prompt"]!!.node))
        for (n in textToVideoWorkflow().graph.nodes.filter { it.type == PromptNode.name })
            assertTrue(NegativePrompt.unread(textToVideoWorkflow().graph, n.id))
    }

    private fun samplerTypeOf(spec: ModelSpec): String =
        NODE_TYPES.values.first { t -> t.name in IMAGE_SAMPLER_TYPES && (t as? SdSampler)?.family == spec.family }.name

    private fun kept(w: com.abrah.nightmare.canvas.Workflow, colour: Int): Result {
        val prompt = w.graph.nodes.first { it.type == PromptNode.name }.id
        val flow = w.copy(graph = w.graph.withParams(prompt, mapOf("prompt" to "a red fox", "negative" to "blurry")))
        val clip = File(app.cacheDir, "n-$colour.mp4").apply { writeBytes(ByteArray(16)) }
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() + colour) })
        vm.keepResult(id, flow = flow, video = clip)
        var waits = 0
        while (vm.kept.none { it.imageId == id } && waits++ < 200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        return vm.kept.first { it.imageId == id }
    }

    /** ⚠ The flow kept with it stays whole: what was typed is back with a model that reads it. */
    @Test
    fun aClipsAndASongsRecordsNameNone() {
        for ((i, w) in listOf(textToVideoWorkflow(), musicWorkflow()).withIndex()) {
            val r = kept(w, 1 + i)
            val rows = vm.detailsOf(r).toMap()
            assertEquals("a red fox", rows[app.getString(R.string.transfer_prompt)])
            assertFalse(app.getString(R.string.transfer_negative) in rows)
            assertEquals("", vm.resultTags(r).negative)
            assertFalse("negative" in ResultsStore(File(app.filesDir, "results")).details(r.id).toMap())
            val png = vm.resultPngInfo(r.id, always = true)!!
            assertFalse(png.parameters, "blurry" in png.parameters)
            assertTrue("blurry" in png.json)
        }
    }

    /** The control: the same records of a picture whose model does read one. */
    @Test
    fun aPicturesRecordsKeepIt() {
        val r = kept(RECIPES.first { it.id == "txt2img" }.build(), 9)
        assertEquals("blurry", vm.detailsOf(r).toMap()[app.getString(R.string.transfer_negative)])
        assertTrue("blurry" in vm.resultPngInfo(r.id, always = true)!!.parameters)
    }
}
