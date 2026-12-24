package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import com.abrah.nightmare.MaskNode
import com.abrah.nightmare.MaskOp
import com.abrah.nightmare.MaskState
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.sources
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Review canvas-and-mask-6: Clear wrote an empty mask string and left the auto-mask chips, which
 * [MaskNode.opsOf] puts back on every read, so the red region stayed and Clear stayed enabled with nothing left for it
 * to do. The owner's call, 2026-12-24: Clear empties both, is enabled while either is there, and Undo restores both.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaskClearChipsTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val stroke = "s0.3:0.35,0.6~0,0.09"
    private var node by mutableStateOf(Node("inpaint", "sd15.inpaint"))

    /** The mask window on a node that keeps what is written to it, as the canvas does. */
    private fun show(params: Map<String, String>) {
        node = Node(
            "inpaint", "sd15.inpaint",
            params = mapOf(
                "x" to "0.1", "y" to "0.1", "w" to "0.8", "h" to "0.8",
                "width" to "512", "height" to "512", "model" to "absolutereality",
            ) + params,
            inputs = sources("image" to "photo"),
        )
        val photo = android.graphics.Bitmap.createBitmap(300, 220, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { eraseColor(android.graphics.Color.rgb(60, 110, 170)) }.asImageBitmap()
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "inpaint",
                        node = node,
                        type = NODE_TYPES["sd15.inpaint"],
                        onSetParam = { _, name, value -> node = node.copy(params = node.params + (name to value)) },
                        onEditMask = { _, change ->
                            node = node.copy(params = node.params + (MaskNode.OPS to change(MaskNode.stateOf(node)).encode()))
                        },
                        onDelete = {},
                        onReset = {},
                        cropSource = photo,
                        maskSource = photo,
                        inlinePopupTab = 1,
                        segmenterInstalled = true,
                        parserInstalled = true,
                        onPickMask = { _, _, _ -> },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun button(what: String) = rule.onNodeWithContentDescription(what)

    private fun press(what: String) {
        button(what).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun mask(): List<MaskOp> = MaskNode.stateOf(node).ops

    // ⚠ TALL on purpose, as in [NarrowPhoneTest]: the whole toolbar is on screen.
    @Test @Config(qualifiers = "w360dp-h1400dp-xxhdpi")
    fun clearTakesTheStrokesAndTheChipsAndUndoRestoresBoth() {
        show(mapOf(SdSampler.PICK_SELECT to "true", SdSampler.PICK_TARGETS to "face,hair", MaskNode.OPS to stroke))
        val before = mask()
        assertEquals("two chips and a stroke", 3, before.size)

        press("Clear the mask")
        assertEquals("nothing is left in the mask", emptyList<MaskOp>(), mask())
        // The second press did nothing, on a button that looked alive.
        button("Clear the mask").assertIsNotEnabled()

        press("Undo the last stroke")
        assertEquals("one Undo brings both back", before, mask())
        button("Clear the mask").assertIsEnabled()
    }

    @Test @Config(qualifiers = "w360dp-h1400dp-xxhdpi")
    fun clearIsEnabledWithOnlyAChip() {
        // ⚠ No chip chosen yet: the switch alone starts from Clothes, and it is as much in the mask as one picked by hand.
        show(mapOf(SdSampler.PICK_SELECT to "true"))
        assertEquals(listOf<MaskOp>(MaskOp.Pick("clothes")), mask())
        press("Clear the mask")
        assertEquals(emptyList<MaskOp>(), mask())
        button("Clear the mask").assertIsNotEnabled()
        press("Undo the last stroke")
        assertEquals(listOf<MaskOp>(MaskOp.Pick("clothes")), mask())
    }

    /** ⚠ Pure: the chips of a node whose auto mask is OFF are not in its mask, so Clear neither counts nor drops them. */
    @Test
    fun chipsThatAreSwitchedOffAreKept() {
        val hidden = mapOf(SdSampler.PICK_SELECT to "false", SdSampler.PICK_TARGETS to "face")
        val empty = MaskSnapshot.of(MaskState(), hidden)
        assertEquals("nothing to clear", empty, empty.cleared(autoMask = false))
        val painted = MaskSnapshot.of(MaskState.decode(stroke), hidden)
        assertNotEquals(painted, painted.cleared(autoMask = false))
        assertTrue(painted.paramWrites(painted.cleared(autoMask = false)).isEmpty())
    }
}
