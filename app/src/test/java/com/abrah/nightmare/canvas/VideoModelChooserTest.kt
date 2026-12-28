package com.abrah.nightmare.canvas

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Node
import com.abrah.nightmare.Source
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.VideoGate
import com.abrah.nightmare.npu.WanA14Node
import com.abrah.nightmare.npu.WanNsfw13Node
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Review chip-gates-1 (2026-12-24): below v79 the Neodragon gate hid the whole video Model chooser, so an 8 Gen 3
 * (Galaxy S24 Ultra, v75) could never pick Wan 2.2 14B or MiniMax H3 on the node. Only Neodragon goes there now.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class VideoModelChooserTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    @After
    fun reset() {
        DeviceProbe.measuredForTest(null)
        ctx.getSharedPreferences("nightmare.prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        VideoGate.load(ctx, 1)
    }

    @Test
    fun anEightGen3KeepsTheModelsItRunsWhenNeodragonIsHidden() {
        val s24 = caps(75, "SM8650")
        assertEquals(
            "a picture wired",
            listOf(WanVideoNode.name, WanA14Node.name, H3Node.name),
            videoModelChoices(WanVideoNode.name, hasImage = true, mature = false, caps = s24, neodragonHidden = true),
        )
        assertEquals(
            "no picture",
            listOf(WanVideoNode.name, H3Node.name),
            videoModelChoices(WanVideoNode.name, hasImage = false, mature = true, caps = s24, neodragonHidden = true),
        )
    }

    @Test
    fun aCanaryNoOnAnEightEliteHidesOnlyNeodragon() {
        val s25 = caps(79, "SM8750")
        assertEquals(
            listOf(WanVideoNode.name, WanNsfw13Node.name, H3Node.name),
            videoModelChoices(WanVideoNode.name, hasImage = false, mature = true, caps = s25, neodragonHidden = true),
        )
        assertEquals(
            listOf(WanVideoNode.name, WanNsfw13Node.name, H3Node.name, VideoGate.VIDEO_TYPE),
            videoModelChoices(WanVideoNode.name, hasImage = false, mature = true, caps = s25, neodragonHidden = false),
        )
    }

    /** ⭐ An 8 Gen 2 (v73) runs only Turbo of these: a choice of one, so the sheet draws no chooser. */
    @Test
    fun anEightGen2HasOnlyTurbo() {
        assertEquals(
            listOf(WanVideoNode.name),
            videoModelChoices(WanVideoNode.name, hasImage = true, mature = true, caps = caps(73, "SM8550"), neodragonHidden = true),
        )
    }

    /**
     * ⭐ A measured chip newer than every NPU arch this APK has runtime files for runs none of the NPU video models
     * ([DeviceProbe.Caps.supportsArch]), so the node offers only Turbo: a choice of one, no chooser. A raw arch
     * comparison offered it the 14B, NSFW 1.3B and H3 there.
     */
    @Test
    fun aChipNewerThanEveryStagedArchHasOnlyTurbo() {
        val tooNew = caps(89, "SM9999")
        assertTrue("known", tooNew.known)
        assertTrue("no runtime here", !tooNew.staged)
        assertEquals(
            "a picture wired",
            listOf(WanVideoNode.name),
            videoModelChoices(WanVideoNode.name, hasImage = true, mature = true, caps = tooNew, neodragonHidden = true),
        )
        assertEquals(
            "no picture",
            listOf(WanVideoNode.name),
            videoModelChoices(WanVideoNode.name, hasImage = false, mature = true, caps = tooNew, neodragonHidden = true),
        )
    }

    /** ⭐ The node sheet itself, on an 8 Gen 3: the chooser is drawn and opens, and does not offer Neodragon. */
    @Test
    fun theSheetOfAnEightGen3ShowsTheChooser() {
        DeviceProbe.measuredForTest(caps(75, "SM8650"))
        VideoGate.load(ctx, 1)
        assertTrue("the gate hides Neodragon below v79", VideoGate.hidden)
        rule.setContent {
            MaterialTheme {
                NodeInspectorBody(
                    nodeId = "video",
                    node = Node("video", WanVideoNode.name, params = mapOf("seed" to "0"), inputs = mapOf("image" to Source("img"))),
                    type = WanVideoNode,
                    onSetParam = { _, _, _ -> },
                    onDelete = {},
                    onReset = {},
                )
            }
        }
        fun count(t: String) = rule.onAllNodesWithText(t, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals("no text under the chooser (the user, 2026-12-28)", 0, count("is the best and slowest"))
        // ⭐ Opened: the 14B is there for a wired picture, Neodragon is not.
        rule.onNode(androidx.compose.ui.test.hasText("Model") and androidx.compose.ui.test.hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("the chooser opens", 1, count("Wan 2.2 14B"))
        assertEquals("Neodragon is not offered here", 0, count("Neodragon"))
    }
}
