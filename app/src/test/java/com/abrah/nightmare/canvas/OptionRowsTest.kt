package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.detail.Detailer
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.BesideAnchor
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐⭐ More options and Post-processing are lists of ONE row (the user, 2026-12-22): name, (i), switch. The description is
 * in the bubble the (i) opens, which stays until a tap anywhere else.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
open class OptionRowsTest {
    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @org.junit.After
    fun closeTheFolds() {
        Prefs.setPostOpen(ctx, false)
        Prefs.setMoreOptionsOpen(ctx, false)
    }

    private fun show(node: Node, onSet: (String, String) -> Unit = { _, _ -> }) {
        Prefs.setPostOpen(ctx, true)
        Prefs.setMoreOptionsOpen(ctx, true)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = node.id, node = node, type = NODE_TYPES[node.type],
                        onSetParam = { _, k, v -> onSet(k, v) }, onDelete = {}, onReset = {}, onApplyPostNow = {},
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private val output = Node("out", MediaOutputNode.name, params = mapOf(MediaOutputNode.AUTO_COLOR to "true"))
    private val sampler = Node("sample", "sd15.sample", params = mapOf("model" to "absolutereality", Detailer.FIX_FACES to "true"))

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))

    private fun info(name: Int) = hasContentDescription(ctx.getString(R.string.cd_info_about, ctx.getString(name)))

    @Test
    fun postProcessingIsCompactAndExplainsItselfInABubble() {
        val written = mutableListOf<Pair<String, String>>()
        show(output) { k, v -> written += k to v }
        val desc = ctx.getString(R.string.post_colour_desc)
        rule.onNode(hasText(desc)).assertDoesNotExist()
        capture("options-post")
        val i = rule.onNode(info(R.string.post_colour_title))
        i.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        i.performClick()
        rule.waitForIdle()
        rule.onNode(hasText(desc)).assertIsDisplayed()
        capture("options-post-bubble")
        // It stays, and opening it changed nothing.
        rule.mainClock.advanceTimeBy(20_000)
        rule.onNode(hasText(desc)).assertIsDisplayed()
        assertTrue("$written", written.isEmpty())
    }

    @Test
    @Config(qualifiers = "+h1200dp")
    fun moreOptionsUsesTheSameRow() {
        show(sampler)
        rule.onNode(hasText(ctx.getString(R.string.hint_fix_faces))).assertDoesNotExist()
        capture("options-more")
        rule.onNode(info(R.string.knob_fix_faces)).performClick()
        rule.waitForIdle()
        rule.onNode(hasText(ctx.getString(R.string.hint_fix_faces))).assertIsDisplayed()
        capture("options-more-bubble")
    }

    /** ⭐ GitHub #203: only Wan's TEXT to video asks for the background and the light. */
    @Test
    fun theWanPromptHintIsForTextToVideoOnly() {
        fun graph(vararg inputs: Pair<String, String>, type: String = com.abrah.nightmare.npu.WanVideoNode.name) = com.abrah.nightmare.Graph(
            listOf(Node("prompt", "core.prompt"), Node("photo", "core.image"), Node("video", type, inputs = com.abrah.nightmare.sources(*inputs))),
        )
        assertTrue(feedsWanTextToVideo(graph("prompt" to "prompt"), "prompt"))
        assertTrue(!feedsWanTextToVideo(graph("prompt" to "prompt", "image" to "photo"), "prompt"))
        assertTrue(!feedsWanTextToVideo(graph("prompt" to "prompt", type = com.abrah.nightmare.npu.WanA14Node.name), "prompt"))
    }

    /** ⭐ The bubble is whole on the screen wherever its (i) is. */
    @Test
    fun theBubbleNeverLeavesTheScreen() {
        val at = BesideAnchor(margin = 12)
        val win = androidx.compose.ui.unit.IntSize(320, 600)
        val size = androidx.compose.ui.unit.IntSize(280, 200)
        for (x in listOf(0, 150, 300)) for (y in listOf(0, 300, 580)) {
            val a = androidx.compose.ui.unit.IntRect(x, y, x + 20, y + 20)
            val p = at.calculatePosition(a, win, androidx.compose.ui.unit.LayoutDirection.Ltr, size)
            assertTrue("$a: $p", p.x >= 12 && p.x + size.width <= win.width - 12 && p.y >= 0 && p.y + size.height <= win.height)
            assertTrue("$a covered by $p", p.y >= a.bottom || p.y + size.height <= a.top)
        }
        assertEquals(12, at.calculatePosition(androidx.compose.ui.unit.IntRect(0, 0, 20, 20), win, androidx.compose.ui.unit.LayoutDirection.Ltr, size).x)
    }
}
