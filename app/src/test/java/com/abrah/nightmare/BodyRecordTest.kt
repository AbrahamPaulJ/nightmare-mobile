package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.knobLabel
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Info says when "Keep the person's body" took the plain figure all the same ([OwnBody.mark]): from the run's record, through the canvas, into Results. */
@RunWith(RobolectricTestRunner::class)
class BodyRecordTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() = vm.viewModelScope.cancel()

    private fun flow() = Workflow(
        Graph(listOf(
            Node("pose", LoadImageNode.name, mapOf("uri" to "/x/drawings/pose_walking_512x1024.png")),
            Node("words", "core.prompt", mapOf("prompt" to "a girl")),
            Node("generate", SdSampler.ANIMA_DIT.name,
                mapOf("model" to "anima_turbo_1_1", "seed" to "7", SdSampler.CONTROLNET to "openpose", OwnBody.PARAM to "true"),
                mapOf("prompt" to Source("words", "prompt"), SdSampler.CONTROL to Source("pose", "image"))),
            Node("output", MediaOutputNode.name, inputs = mapOf("media" to Source("generate", "image"))),
        )),
        emptyMap(),
    )

    private fun row(plain: Boolean, name: String? = null): String? {
        vm.openWorkflow(flow())
        RunFacts.begin(vm.canvas.workflow.graph)
        RunFacts.add(RunFacts.Part("Anima", where = "NPU"))
        RunFacts.person("someone", plain)
        vm.noteNodeRun(NodeRun("generate", SdSampler.ANIMA_DIT.name, Outcome.RAN, 1000, "seed 7"))
        if (name != null) vm.editCanvas { it.renameNode("generate", name) }
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(if (plain) 0xFF336699.toInt() else 0xFF993366.toInt()) })
        vm.keepLanded(mapOf("output" to Value.Image(id, 8, 8)), vm.canvas.workflow)
        for (k in 1..200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (vm.kept.any { it.imageId == id }) break
            Thread.sleep(10)
        }
        val info = vm.detailsOf(vm.kept.first { it.imageId == id }).toMap()
        assertFalse("the mark is no row: $info", info.values.any { it == "true" || it == "false" })
        return info[OwnBody.PARAM.knobLabel(app)]
    }

    @Test
    fun itSaysWhichFigureWasUsed() {
        assertEquals(app.getString(R.string.info_on), row(plain = false))
        assertEquals(app.getString(R.string.info_on_plain_figure), row(plain = true))
        assertEquals("under its sampler's new name too", app.getString(R.string.info_on_plain_figure), row(plain = true, name = "hero"))
    }
}
