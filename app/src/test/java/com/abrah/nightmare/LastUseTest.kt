package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.detail.PartDetector
import com.abrah.nightmare.pose.DepthEstimator
import com.abrah.nightmare.pose.PoseDetector
import com.abrah.nightmare.pose.WholeBodyPose
import com.abrah.nightmare.segment.Parser
import com.abrah.nightmare.segment.Segmenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ "Recently used first" on the installed tools is true only if a run writes it down: each tool's own entry point, called as the app calls it. */
@RunWith(RobolectricTestRunner::class)
class LastUseTest {

    private val app = ApplicationProvider.getApplicationContext<Context>()

    @org.junit.Before fun fresh() = LastUse.forget()

    private fun marks(key: String, run: () -> Unit) {
        assertTrue("$key: not before its run", key !in LastUse.all(app))
        run()
        assertTrue("$key: its run is not written down", key in LastUse.all(app))
    }

    /** ⚠ No model is on this phone: the mark stands beside the line that takes one, so the call reaches it all the same. */
    @Test
    fun aRunIsWrittenDown() {
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        marks(Segmenter.ID) { runCatching { Segmenter.segment(app, photo, 0.5f, 0.5f) } }
        marks(Parser.ID) { runCatching { Parser.map(app, photo) } }
        marks(PoseDetector.ID) { runCatching { PoseDetector.people(app, photo) } }
        marks(WholeBodyPose.ID) { runCatching { WholeBodyPose.largest(app, photo) } }
        marks(DepthEstimator.ID) { runCatching { DepthEstimator.depth(app, photo) } }
        marks(PartDetector.ID) { runCatching { PartDetector.detect(app, photo, PartDetector.Part.entries.first()) } }
        marks(ContentFilter.ID) { runCatching { ContentFilter.score(app, photo) } }
        val pack = PromptPacks.Pack("anima", listOf(PromptPacks.Entry("a", "a tree")))
        marks(PromptPacks.useKey("anima")) { PromptPacks.roll(app, pack) }
    }

    /** ⭐ A song is filed under the key its model's card asks with, an imported one too. */
    @Test
    fun aSongsModelIsTheNodesOwnValue() {
        val m = com.abrah.nightmare.music.MusicNode
        val imported = com.abrah.nightmare.music.MusicImports.idOf("mine.gguf")
        for (model in listOf(m.TURBO, m.XL, m.YUE, m.FLASH, imported)) assertEquals(model, m.modelOf(m.requestOf(mapOf(m.MODEL to model), "a song")))
    }

    @Test
    fun theNewestTimeIsKept() {
        LastUse.mark(app, "x", 10_000L)
        // ⚠ Within a second of the last: a clip asks for its model at every frame.
        LastUse.mark(app, "x", 10_500L)
        assertEquals(10_000L, LastUse.all(app)["x"])
        LastUse.mark(app, "x", 11_000L)
        assertEquals(11_000L, LastUse.all(app)["x"])
    }
}
