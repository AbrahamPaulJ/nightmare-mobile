package com.abrah.nightmare.canvas

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.VIDEO_SAMPLER_TYPES
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.nodeNameOf
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Default view headed a sampler with its generated id ("generate", "video"); it names the job, and a typed name wins (2026-12-29). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h300dp-xhdpi")
class SamplerHeaderTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun sheet(node: Node) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            NodeInspectorBody(
                nodeId = node.id, node = node, type = NODE_TYPES[node.type], onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {}, nodeActions = false,
                swapFlows = RECIPES.take(2).mapIndexed { i, r -> SwapFlow(r, takesPicture = i == 1, current = i == 0) },
            )
        }
    }

    /** ⚠ Every flow of the app, so a new sampler cannot come back to its id. */
    @Test
    fun noFlowsSamplerIsCalledByItsId() {
        val samplers = RECIPES.flatMap { r -> r.build().graph.nodes.filter { it.type in IMAGE_SAMPLER_TYPES + VIDEO_SAMPLER_TYPES }.map { r.id to it } }
        assertTrue("${samplers.size}", samplers.size > 10 && samplers.any { it.second.type == "music.sample" } && samplers.any { it.second.type == H3Node.name })
        assertEquals(emptyList<String>(), samplers.filter { (_, n) -> nodeNameOf(n).primary == n.id }.map { (r, n) -> "$r: ${n.id} (${n.type})" })
    }

    @Test
    fun theOtherNodesAndATypedNameStay() {
        assertEquals("prompt", nodeNameOf(Node("prompt", "core.prompt")).primary)
        assertEquals("harbour clip", nodeNameOf(Node("harbour clip", H3Node.name)).primary)
        assertEquals("Text to video with sound", nodeNameOf(Node("harbour clip", H3Node.name)).secondary)
    }

    /** A picture wired or taken out renames it at once: it reads the node, nothing is kept. */
    @Test
    fun aPictureNodeSaysTextToImage() {
        sheet(Node("generate", SdSampler.SD15.name))
        rule.onNodeWithText("Text to image").assertIsDisplayed()
        assertEquals("Image to video with sound", nodeNameOf(Node("video", H3Node.name, inputs = mapOf("image" to Source("photo")))).primary)
        assertEquals("Text to video with sound", nodeNameOf(Node("video", H3Node.name)).primary)
    }

    /** ⭐ The longest name there is, beside the swap icon, on the narrowest phone: whole, and the icon in reach. */
    private fun longest(lang: String) {
        RuntimeEnvironment.setQualifiers("+$lang")
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        sheet(Node("video", H3Node.name, inputs = mapOf(H3Node.REFERENCE to Source("photo"))))
        val title = rule.onNodeWithText(app.getString(R.string.title_ref2v_sound)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val swap = rule.onNodeWithContentDescription(app.getString(R.string.swap_flow)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("$title $swap", !title.overlaps(swap) && swap.right <= 640f && title.right <= 640f)
        rule.onRoot().captureRoboImage(goldenPath(this, "sampler-header-$lang"))
    }

    @Test fun longestEn() = longest("en")
    @Test fun longestRu() = longest("ru")
    @Test fun longestZh() = longest("zh")
    @Test fun longestJa() = longest("ja")
    @Test fun longestKo() = longest("ko")

    private fun text(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)
    private var swapped = 0
    private val DROPS = listOf(SwapLoss(R.string.palette_node_image), SwapLoss(R.string.snapref_takes_character), SwapLoss(R.string.snapref_takes_character), SwapLoss(node = Node("upscale 2", "core.upscale")))
    private val ASKS = "Not carried over: Image, Character, upscale 2. This cannot be undone."

    /** ⭐ Remove input on the photo's page: what goes besides the picture and its mask is named, those two are its own words. */
    private fun removeInput(drops: List<SwapLoss>) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                NodeInspectorBody(
                    nodeId = "image", node = Node("image", "core.image", mapOf("uri" to "/p/cat.png")), type = NODE_TYPES["core.image"], onSetParam = { _, _, _ -> },
                    onDelete = {}, onReset = {}, nodeActions = false, onSwapFlow = { swapped++ },
                    swapFlows = RECIPES.take(2).mapIndexed { i, r -> SwapFlow(r, takesPicture = i == 1, current = i == 1, drops = drops) },
                )
            }
        }
        rule.onNodeWithContentDescription(text(R.string.remove_input)).performClick()
        rule.waitForIdle()
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun removeInputNamesWhatElseGoes() {
        removeInput(listOf(SwapLoss(R.string.palette_node_image), SwapLoss(R.string.inspector_mask), SwapLoss(R.string.cn_label)))
        rule.onNodeWithText(text(R.string.remove_input_body) + " Not carried over: ControlNet. This cannot be undone.").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun removeInputSaysThePictureOnce() {
        removeInput(listOf(SwapLoss(R.string.palette_node_image), SwapLoss(R.string.inspector_mask)))
        rule.onNodeWithText(text(R.string.remove_input_body)).assertExists()
    }

    /** Advanced's sheet of a sampler, its Swap flow opened and the other flow picked. */
    private fun pickInAdvanced(drops: Boolean) {
        val flows = RECIPES.take(2).mapIndexed { i, r -> SwapFlow(r, takesPicture = i == 1, current = i == 0, drops = if (drops) DROPS else emptyList()) }
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                NodeInspectorBody(
                    nodeId = "generate", node = Node("generate", SdSampler.SD15.name), type = NODE_TYPES[SdSampler.SD15.name], onSetParam = { _, _, _ -> },
                    onDelete = {}, onReset = {}, nodeActions = true, swapFlows = flows, onSwapFlow = { swapped++ },
                )
            }
        }
        rule.onNodeWithContentDescription(text(com.abrah.nightmare.R.string.swap_flow)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(flows[1].recipe.labelRes?.let(::text) ?: flows[1].recipe.label).performClick()
        rule.waitForIdle()
    }

    /** ⭐ Swap flow in Advanced too (Abraham, 2026-12-29), at once on a plain flow. */
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun advancedSwapsAPlainFlowAtOnce() {
        pickInAdvanced(drops = false)
        rule.onNodeWithText(ASKS).assertDoesNotExist()
        assertEquals(1, swapped)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun withNodesOfOnesOwnItAsksAndCancelChangesNothing() {
        pickInAdvanced(drops = true)
        rule.onNodeWithText(ASKS).assertExists()
        assertEquals(0, swapped)
        rule.onNodeWithText(text(com.abrah.nightmare.R.string.cancel)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(ASKS).assertDoesNotExist()
        assertEquals(0, swapped)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun withNodesOfOnesOwnSwapFlowSwaps() {
        pickInAdvanced(drops = true)
        rule.onNodeWithText(text(com.abrah.nightmare.R.string.swap_flow)).performClick()
        rule.waitForIdle()
        assertEquals(1, swapped)
    }
}
