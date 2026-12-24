package com.abrah.nightmare.npu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ⭐ Audit A12-8: Motion transfer kept its two pose models open through the first minute of the render. */
class PoseModelsReleasedTest {
    private val root = File("src/main/java/com/abrah/nightmare")

    /** ⚠ The one list a render and low memory let go of ([com.abrah.nightmare.PictureModels]): a model missing from it stays. */
    @Test
    fun everyHeldPictureModelIsOnTheList() {
        val list = File(root, "PictureModels.kt").readText().substringAfter("fun releaseAll()")
        // ⚠ The describe models are on it as one loop, `DescribeMode.models`.
        val held = root.walkTopDown().filter { it.extension == "kt" && it.name != "IdleRelease.kt" && it.name != "ImageCaption.kt" }
            .filter { Regex("""\bIdleRelease\(""").containsMatchIn(it.readText()) }.map { it.nameWithoutExtension }.toList()
        assertTrue("the search itself found $held", "PoseDetector" in held && "WholeBodyPose" in held)
        assertEquals("not let go", emptyList<String>(), held.filterNot { "$it.trim()" in list })
        assertTrue("DescribeMode.models.forEach { it.trim() }" in list)
    }

    /** ⭐ After the last read of a pose model, before anything is sent to the backend. */
    @Test
    fun motionTransferLetsThemGoBeforeTheRender() {
        val run = File(root, "npu/WanVideoNode.kt").readText().substringAfter("suspend fun runClip(")
        val read = run.indexOf("readMotion(ctx,")
        val aligned = run.indexOf("alignedFrame(ctx,")
        val letGo = run.indexOf("if (motion != null) com.abrah.nightmare.PictureModels.releaseAll()")
        val render = run.indexOf("ctx.host.video(")
        assertTrue("$read $aligned $letGo $render", read in 0 until aligned && aligned < letGo && letGo < render)
    }
}
