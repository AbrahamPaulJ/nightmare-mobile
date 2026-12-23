package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit CK-B1: the fixed prompt a model puts first was in no kept picture's Info, file text or share text. */
@RunWith(RobolectricTestRunner::class)
class FixedPromptKeptTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun aKeptPictureSaysTheFixedPromptItWasRenderedWith() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g0 = vm.canvas.workflow.graph
        val sampler = g0.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val promptId = sampler.inputs["prompt"]!!.node
        val out = g0.nodes.first { it.type == MediaOutputNode.name }.id
        val ran = vm.canvas.workflow.copy(
            graph = g0.withParams(sampler.id, mapOf("model" to "some_model")).withParams(promptId, mapOf("prompt" to "a red fox")),
        )
        PromptPrefix.set(app, "some_model", "90s film photo")
        val fixed = PromptPrefix.of(app, ran.graph)
        assertEquals(mapOf(sampler.id to "90s film photo"), fixed)
        // ⚠ Edited while it rendered: the picture keeps the one it had.
        PromptPrefix.set(app, "some_model", "watercolour")

        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), ran, fixed)
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (vm.kept.any { it.imageId == id }) return@repeat
            Thread.sleep(10)
        }
        val item = vm.kept.first { it.imageId == id }
        assertEquals("what was typed stays the prompt", "a red fox", item.prompt)
        val info = vm.detailsOf(item).toMap()
        assertEquals("90s film photo", info["Fixed prompt"])
        assertEquals("a red fox", info["Prompt"])
        val png = vm.resultPngInfo(item.id, always = true)!!
        assertTrue(png.parameters.startsWith("90s film photo, a red fox"))
        assertEquals("90s film photo", org.json.JSONObject(png.json).getJSONObject("fixedPrompts").getString(sampler.id))
        // The flow itself carries none of it: opened and run again it would be put first twice.
        assertTrue("90s film photo" !in vm.canvas.workflow.graph.toString())
    }
}
