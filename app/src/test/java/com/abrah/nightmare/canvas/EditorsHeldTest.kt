package com.abrah.nightmare.canvas

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MaskNode
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ One look at the Crop tab does not cost the mask its Undo, nor the tool in hand ([EditorsHeld]). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h1600dp-xhdpi")
class EditorsHeldTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val painted = "s0.3:0.5,0.5~0,0.02"
    private var node by mutableStateOf(
        Node("inpaint", "sd15.inpaint", mapOf("width" to "512", "height" to "512", "model" to "absolutereality", MaskNode.OPS to painted), mapOf("image" to com.abrah.nightmare.Source("photo"))),
    )
    private var saves = 0
    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
    private fun ops() = MaskNode.stateOf(node).encode()

    private fun tap(what: Int) {
        rule.onNode(hasContentDescription(text(what)) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun tab(what: Int) {
        // ⚠ The last: the tile under the window has the same word.
        rule.onAllNodes(hasText(text(what)) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun show(tab: Int, draw: DrawSource? = null) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "inpaint", node = node, type = NODE_TYPES["sd15.inpaint"],
                        onSetParam = { _, k, v -> node = node.copy(params = node.params + (k to v)) }, onDelete = {}, onReset = {},
                        onEditMask = { _, edit -> node = node.copy(params = node.params + (MaskNode.OPS to edit(MaskNode.stateOf(node)).encode())) },
                        cropSource = stripeSource(300, 220), maskSource = stripeSource(300, 220), inlinePopupTab = tab, drawSource = draw, onSaveDrawingOn = { _, _ -> saves++ },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun theCropTabKeepsUndoAndTheTool() {
        show(1)
        val before = ops()
        tap(R.string.cd_erase)
        tap(R.string.cd_clear_mask)
        assertNotEquals(before, ops())
        tab(R.string.crop)
        tab(R.string.inspector_mask)
        rule.onNode(hasContentDescription(text(R.string.cd_erase)) and hasClickAction()).assertIsSelected()
        tap(R.string.cd_undo_stroke)
        assertEquals(before, ops())
    }

    /** ⭐ …and the Draw tab beside it: its strokes can still be taken back, and the eraser is still in hand. */
    @Test
    fun theCropTabKeepsTheDrawingsUndoToo() {
        val file = java.io.File.createTempFile("photo", ".png").apply { deleteOnExit() }
        file.outputStream().use { android.graphics.Bitmap.createBitmap(300, 220, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        show(2, DrawSource("photo", file.path, ""))
        fun undo() = rule.onNode(hasContentDescription(text(R.string.draw_undo)) and hasClickAction())
        fun drawn() = rule.waitUntil(10_000) { rule.onAllNodes(hasContentDescription(text(R.string.draw_undo))).fetchSemanticsNodes().isNotEmpty() }
        drawn()
        undo().assertIsNotEnabled()
        val under = undo().fetchSemanticsNode().boundsInRoot
        rule.onRoot().performTouchInput {
            down(androidx.compose.ui.geometry.Offset(centerX, under.bottom + 120f)); moveBy(androidx.compose.ui.geometry.Offset(60f, 40f)); up()
        }
        rule.waitForIdle()
        undo().assertIsEnabled()
        rule.onNode(hasContentDescription(text(R.string.draw_eraser)) and hasClickAction()).performClick()
        tab(R.string.crop)
        assertEquals("saved as the tab went", 1, saves)
        tab(R.string.draw_title)
        drawn()
        rule.onNode(hasContentDescription(text(R.string.draw_eraser)) and hasClickAction()).assertIsSelected()
        undo().assertIsEnabled().performClick()
        rule.waitForIdle()
        undo().assertIsNotEnabled()
    }
}
