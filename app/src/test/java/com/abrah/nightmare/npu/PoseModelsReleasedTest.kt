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
        val held = root.walkTopDown().filter { it.extension == "kt" && it.name !in setOf("IdleRelease.kt", "ImageCaption.kt", "VisionDescriber.kt") }
            .filter { Regex("""\bIdleRelease\(""").containsMatchIn(it.readText()) }.map { it.nameWithoutExtension }.toList()
        assertTrue("the search itself found $held", "PoseDetector" in held && "WholeBodyPose" in held)
        assertEquals("not let go", emptyList<String>(), held.filterNot { "$it.trim()" in list })
        assertTrue("DescribeMode.models.forEach { it.trim() }" in list)
    }

    /**
     * ⭐ Delete closed the open model whether or not a render was reading with it (an API client's leaves the Delete buttons on). Only
     * the release that counts the readers may close it.
     */
    @Test
    fun aDeleteNeverClosesAModelUnderItsReader() {
        for (name in listOf("PoseDetector", "WholeBodyPose", "DepthEstimator")) {
            val src = File(root, "pose/$name.kt").readText()
            assertTrue("$name: close() goes past the readers", Regex("""fun close\(\) = idle\.releaseNow\(\)""").containsMatchIn(src))
            val delete = src.substringAfter("fun delete(context: Context) {").substringBefore("\n    }")
            assertTrue("$name: $delete", "close()" in delete)
            val closes = Regex("""\b(model|session|finder)\?\.close\(\)""")
            val release = src.substringAfter("private fun releaseModel() {").substringBefore("\n    }")
            assertTrue("the search itself", closes.containsMatchIn(release))
            assertEquals("$name closes its model elsewhere", closes.findAll(release).count(), closes.findAll(src).count())
        }
    }

    /**
     * ⭐ The same Delete for the other models a render or the assistant reads a picture with. ⚠ Not [com.abrah.nightmare.segment.Segmenter]:
     * its model has one lock for reading and closing, so its close waits for the tap being read.
     */
    @Test
    fun theOtherPictureModelsWaitForTheirReadersToo() {
        val held = listOf(
            "segment/Parser.kt" to "Parser", "ImageCaption.kt" to "ImageCaption", "ImageCaption.kt" to "ImageTagger",
            "detail/PartDetector.kt" to "PartDetector", "IpAdapter.kt" to "IpAdapter",
            "ContentFilter.kt" to "ContentFilter",
        )
        val closes = Regex("""\b(model|encoder|session)\?\.close\(\)|\b(sessions|heads)\.values\.forEach \{ runCatching \{ it\.close\(\) \} \}""")
        for ((file, name) in held) {
            val src = File(root, file).readText().substringAfter("\nobject $name ").substringBefore("\nobject ")
            assertTrue("$name: close() goes past the readers", Regex("""\bfun close\(\) (= |\{\s+)idle\.releaseNow\(\)""").containsMatchIn(src))
            // ⚠ The release takes the reader count's lock, then the model's: taken the other way round, a Delete could lock up.
            assertTrue("$name: close() holds the model's lock", !Regex("""@Synchronized\s+fun close\(\)""").containsMatchIn(src))
            val release = Regex("""private fun release(Model|Models|Sessions)\(\) \{(.*?)\n    \}""", RegexOption.DOT_MATCHES_ALL).find(src)!!.value
            assertTrue("$name: the search itself", closes.containsMatchIn(release))
            assertEquals("$name closes its model elsewhere", closes.findAll(release).count(), closes.findAll(src).count())
        }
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
