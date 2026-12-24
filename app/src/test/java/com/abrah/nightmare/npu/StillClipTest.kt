package com.abrah.nightmare.npu

import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.OpHost
import com.abrah.nightmare.Value
import com.abrah.nightmare.canvas.clipOwner
import com.abrah.nightmare.canvas.textToVideoWorkflow
import com.abrah.nightmare.canvas.videosAfter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Wan's Seconds 0 makes ONE frame, a picture: it was saved and shared as a one-frame MP4 (Movies, "Clip saved"),
 * and video.output published that MP4 on every Run. A still leaves its node without a clip, so the poster is the
 * picture Save, Share and Results act on, and video.output writes nothing to Movies for it.
 */
class StillClipTest {
    private fun video(path: String, frames: Int) = Value.Video(path, frames, 832, 480, "img_$frames")

    @Test
    fun aStillLeavesItsNodeWithoutAClipAndAnOlderClipGoesToo() {
        val g = textToVideoWorkflow().graph
        // The node played a 2 s clip from the Run before.
        val before = mapOf("video" to "/c/video/old.mp4", "output" to "/c/video/old.mp4")
        val still = video("/c/video/still.mp4", 1)
        val after = videosAfter(before, mapOf("video" to still, "output" to still))
        assertTrue(after.isEmpty())
        val previews = mapOf("video" to (still.posterId to 1.7f), "output" to (still.posterId to 1.7f))
        assertNull(clipOwner(g, previews, after, still.posterId))
    }

    @Test
    fun aClipOfMoreFramesIsStillAClip() {
        val clip = video("/c/video/clip.mp4", 49)
        assertEquals(mapOf("video" to clip.path, "output" to clip.path), videosAfter(emptyMap(), mapOf("video" to clip, "output" to clip)))
        val pictures = mapOf("video" to "/c/video/old.mp4")
        assertSame(pictures, videosAfter(pictures, mapOf("decode" to Value.Image("img_x", 8, 8))))
    }

    /** No platform context: a save would throw "saving needs a platform context", so returning proves nothing was published. */
    private val ctx = NodeCtx(
        host = java.lang.reflect.Proxy.newProxyInstance(OpHost::class.java.classLoader, arrayOf(OpHost::class.java)) { _, m, _ ->
            error("${m.name} is not used here")
        } as OpHost,
        images = ImageStore(),
        onProgress = {},
    )
    private val out = Node("save", VideoOutputNode.name, mapOf("save" to "true"))

    @Test
    fun videoOutputPublishesNoStill() {
        val still = video("/c/video/still.mp4", 1)
        assertSame(still, runBlocking { VideoOutputNode.run(ctx, out, mapOf("video" to still)) })
        val clip = video("/c/video/clip.mp4", 49)
        assertTrue(runCatching { runBlocking { VideoOutputNode.run(ctx, out, mapOf("video" to clip)) } }.isFailure)
    }
}
