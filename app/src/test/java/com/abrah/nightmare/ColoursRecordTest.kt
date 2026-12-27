package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.knobLabel
import com.abrah.nightmare.npu.WanParts
import com.abrah.nightmare.npu.WanVideoNode
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ A clip of one part says in Info whether its run held the colours: from the run's record, through the canvas, into Results. */
@RunWith(RobolectricTestRunner::class)
class ColoursRecordTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() = vm.viewModelScope.cancel()

    private fun flow(parts: Int = 1) = Workflow(
        Graph(listOf(
            Node("photo", LoadImageNode.name, mapOf("uri" to "/a.png")),
            Node("words", "core.prompt", mapOf("prompt" to "a red fox")),
            Node("clip", WanVideoNode.name, mapOf("seed" to "5", "seconds" to "1", WanParts.PARTS to "$parts"), mapOf("prompt" to Source("words", "prompt"), "image" to Source("photo", "image"))),
            Node("output", MediaOutputNode.name, inputs = mapOf("media" to Source("clip", "video"))),
        )),
        emptyMap(),
    )

    /** What Info says for Keep colours on a clip of [parts] whose run recorded [held], or that they [wentOn] from latents; its node renamed to [name] before it is kept. */
    private fun row(held: Boolean?, name: String? = null, parts: Int = 1, wentOn: Boolean = false): String? {
        vm.openWorkflow(flow(parts))
        RunFacts.begin(vm.canvas.workflow.graph)
        RunFacts.add(RunFacts.Part("Wan 2.2 Turbo", where = "GPU", coloursHeld = held))
        if (wentOn) RunFacts.partsWentOn()
        vm.noteNodeRun(NodeRun("clip", WanVideoNode.name, Outcome.RAN, 1000, "seed 5"))
        if (name != null) vm.editCanvas { it.renameNode("clip", name) }
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepLanded(mapOf("output" to Value.Image(id, 8, 8)), vm.canvas.workflow)
        for (k in 1..200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (vm.kept.any { it.imageId == id }) break
            Thread.sleep(10)
        }
        val info = vm.detailsOf(vm.kept.first { it.imageId == id }).toMap()
        assertFalse("the mark is no route: $info", info.values.any { it == "true" || it == "false" || it == WanParts.WENT_ON })
        return info[WanParts.KEEP_COLOURS.knobLabel(app)]
    }

    @Test
    fun aHeldClipSaysSo() {
        val said = row(held = true)
        assertFalse("no row at all", said.isNullOrBlank())
        assertEquals("under its sampler's new name too", said, row(held = true, name = "hero"))
    }

    @Test
    fun aRunThatRecordedNothingClaimsNothing() = assertEquals(null, row(held = null))

    /** ⭐ Parts that went on from each other's latents were not held ([WanParts.HELD]): the switch did nothing, and Info does not name it. */
    @Test
    fun partsThatWentOnFromLatentsDoNotNameTheSwitch() = assertEquals(null, row(held = null, parts = 3, wentOn = true))

    @Test
    fun partsJoinedAsBeforeNameIt() = assertFalse(row(held = null, parts = 3).isNullOrBlank())
}
