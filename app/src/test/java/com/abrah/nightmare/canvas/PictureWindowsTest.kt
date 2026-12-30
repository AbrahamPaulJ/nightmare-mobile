package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Graph
import com.abrah.nightmare.MainView
import com.abrah.nightmare.MaskNode
import com.abrah.nightmare.MaskOp
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.portrait.FaceEditNode
import com.abrah.nightmare.sources
import com.abrah.nightmare.ui.DefaultZoom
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
import java.io.File

/**
 * ⭐⭐ Crop, Mask, Draw and Edit face stay open when the phone is turned, there and back, with what was painted, its Undo and the zoom: turning is
 * what a person does there for more room ([PageWindows.picture], [SideBySide]). ⚠ The page starts on no step, as it does when a person only
 * scrolled to the picture: sideways it would then stand on the prompt, whose row knows no picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class PictureWindowsTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(CanvasState(faceEditWorkflow()))
    private var short = false
    private val drawn = mutableListOf<Bitmap?>()
    private val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2B5876.toInt()) }
    private val picture = bitmap.asImageBitmap()

    private fun text(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private fun node(id: String) = state.workflow.graph.byId.getValue(id)

    private fun show(zoom: DefaultZoom, vararg nodes: Node) {
        state = CanvasState(Workflow(Graph(nodes.toList()), nodes.withIndex().associate { (i, n) -> n.id to Pt(i * 400f, 0f) })).withView(null)
            .copy(previews = mapOf("image" to ("p" to 1f)), rendered = mapOf("image" to "p"))
        rule.setContent {
            val now = com.abrah.nightmare.ui.shortWindow()
            SideEffect { short = now }
            NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    CanvasScreen(
                        state = state, types = NODE_TYPES, status = emptyMap(), busy = false, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                        imageFor = { picture }, onRun = {}, onBack = {}, mainView = MainView.NODES, nodesVertical = true, zoom = zoom, onZoom = {},
                        onInspectNode = { state = state.copy(editing = it) },
                        onEditMask = { id, edit -> state = state.setParams(id, mapOf(MaskNode.OPS to edit(MaskNode.stateOf(node(id))).encode())) },
                        onSaveDrawing = { _, b -> drawn += b },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun photo() = File.createTempFile("photo", ".png").apply { deleteOnExit(); outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }.path

    private fun inpaint(zoom: DefaultZoom) = show(
        zoom,
        Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat")),
        Node("image", "core.image", params = mapOf("uri" to photo())),
        Node(
            "inpaint", "sd15.inpaint", params = mapOf("width" to "512", "height" to "512", "model" to "absolutereality"),
            inputs = sources("prompt" to "prompt", "image" to "image"),
        ),
        Node("output", "core.output", inputs = sources("media" to "inpaint")),
    )

    private fun dialogs() = rule.onAllNodes(isDialog()).fetchSemanticsNodes().size
    private val inWindow = SemanticsMatcher("in a window") { n -> generateSequence(n) { it.parent }.any { it.config.contains(SemanticsProperties.IsDialog) } }

    private fun until(what: SemanticsMatcher) = rule.waitUntil(10_000) { rule.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }

    /** From the page, scrolled to as a person does, into the window. */
    private fun open(what: SemanticsMatcher) {
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(what) }
        until(what)
        rule.onAllNodes(what).onFirst().let { n -> runCatching { n.performScrollTo() }; n.performClick() }
        rule.waitForIdle()
        assertEquals("the window is open", 1, dialogs())
        covered(true)
    }
    private fun tile(name: Int) = hasContentDescription(text(R.string.inspector_cd_edit_tile, text(name).lowercase()))

    /** ⭐ The page is told that a window stands over it, as Android tells it. */
    private fun covered(on: Boolean) {
        rule.runOnUiThread {
            android.view.ViewTreeObserver::class.java.getDeclaredMethod("dispatchOnWindowFocusChange", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(rule.activity.window.decorView.viewTreeObserver, !on)
        }
        rule.waitForIdle()
    }

    /** ⭐ The phone turned, as `configChanges` has it: the same screen, and every window is told. */
    private fun turn(sideways: Boolean) {
        turnPhone(rule.activity, sideways)
        rule.waitForIdle()
        check(short == sideways) { "the page was not turned" }
        checkTurned(rule.activity, sideways)
        assertEquals(if (sideways) "open, turned" else "open, turned back", 1, dialogs())
    }

    /**
     * ⭐⭐ Held sideways the whole picture is seen, on a phone with a status bar: Robolectric has none. ⚠ 34 dp is the S25's, measured upright
     * (96 px at 450 dpi). Its buttons are hidden sideways, so the sheet keeps its floor of 12 dp there (`MIN_BOTTOM`).
     */
    private fun wholePicture(tag: String) {
        val decor = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        rule.runOnUiThread {
            val d = rule.activity.resources.displayMetrics.density
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(
                decor,
                androidx.core.view.WindowInsetsCompat.Builder()
                    .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (34 * d).toInt(), 0, 0))
                    .build(),
            )
        }
        rule.waitForIdle()
        val n = rule.onNodeWithTag(tag).fetchSemanticsNode()
        // The sheet's ✕ is under the status bar: that the bar reached the sheet at all.
        val close = rule.onAllNodes(hasContentDescription(text(R.string.cd_close)) and inWindow).fetchSemanticsNodes().map { it.boundsInRoot.top }
        println("WHOLE $tag ${n.size} seen ${n.boundsInRoot}, the window ${decor.width} x ${decor.height}, its close button at $close")
        assertEquals("$tag: its height, and what is seen of it", n.size.height.toFloat(), n.boundsInRoot.height, 1f)
        assertEquals("$tag: its width, and what is seen of it", n.size.width.toFloat(), n.boundsInRoot.width, 1f)
        assertTrue("$tag is small: ${n.size}", n.size.height > 140 * rule.activity.resources.displayMetrics.density)
    }

    private fun zoomIn(tag: String) {
        rule.onNodeWithTag(tag).performTouchInput { pinch(center - Offset(20f, 0f), center - Offset(80f, 0f), center + Offset(20f, 0f), center + Offset(80f, 0f)) }
        rule.waitForIdle()
    }

    /** A short stroke from [x], [y] of the picture. ⚠ Of all of it: `height` in there is what is SEEN of it, and sideways the Draw tab shows nine tenths. */
    private fun stroke(tag: String, x: Float, y: Float) {
        val whole = rule.onNodeWithTag(tag).fetchSemanticsNode().size
        rule.onNodeWithTag(tag).performTouchInput { down(Offset(whole.width * x, whole.height * y)); moveBy(Offset(whole.width * 0.02f, 0f)); up() }
        rule.waitForIdle()
    }

    private fun strokes() = MaskNode.stateOf(node("inpaint")).ops.map { (it as MaskOp.Stroke).stroke.points.first() }
    private fun button(id: Int) = rule.onNode(hasContentDescription(text(id)) and hasClickAction() and inWindow)
    private fun press(id: Int) { button(id).performClick(); rule.waitForIdle() }

    private fun near(what: String, a: Pair<Float, Float>, b: Pair<Float, Float>) =
        assertTrue("$what: $a, $b", kotlin.math.abs(a.first - b.first) < 0.02f && kotlin.math.abs(a.second - b.second) < 0.02f)

    private fun mask(zoom: DefaultZoom) {
        inpaint(zoom)
        open(tile(R.string.inspector_mask))
        zoomIn("mask-picture")
        stroke("mask-picture", 0.2f, 0.3f)
        val first = strokes().single()
        // The control: without the zoom the finger's place is the picture's.
        assertTrue("zoomed: $first", first.first > 0.25f)
        turn(true)
        assertEquals(listOf(first), strokes())
        wholePicture("mask-picture")
        // ⭐ The same place of the frame is the same place of the picture: zoom and place are kept, and the page hears the stroke.
        stroke("mask-picture", 0.2f, 0.3f)
        assertEquals("a stroke sideways", 2, strokes().size)
        near("sideways", first, strokes()[1])
        turn(false)
        stroke("mask-picture", 0.7f, 0.7f)
        val three = strokes()
        assertEquals(3, three.size)
        press(R.string.cd_undo_stroke)
        assertEquals("Undo takes the last alone", three.take(2), strokes())
        press(R.string.cd_undo_stroke)
        assertEquals("…then the one made sideways", listOf(first), strokes())
        press(R.string.cd_undo_stroke)
        assertEquals("…then the one from before the turn", 0, strokes().size)
    }

    @Test fun theMaskInOneColumn() = mask(DefaultZoom.NORMAL)
    @Test fun theMaskInTwoColumns() = mask(DefaultZoom.TWO60)

    @Test
    fun theCrop() {
        inpaint(DefaultZoom.TWO60)
        open(tile(R.string.crop))
        val whole = cropRectOf(node("inpaint"))
        zoomIn("crop-picture")
        val cut = cropRectOf(node("inpaint"))
        assertNotEquals(whole, cut)
        for (sideways in listOf(true, false)) {
            turn(sideways)
            if (sideways) wholePicture("crop-picture")
            val now = cropRectOf(node("inpaint"))
            near("the corner", cut.x to cut.y, now.x to now.y)
            near("the size", cut.w to cut.h, now.w to now.h)
        }
    }

    /** ⚠ The page keeps a window, not one whose picture is gone: it would hold the page on that step too. */
    @Test
    fun aPictureThatGoesTakesItsWindow() {
        inpaint(DefaultZoom.TWO60)
        open(tile(R.string.inspector_mask))
        rule.runOnIdle { state = state.copy(previews = emptyMap(), rendered = emptyMap()) }
        rule.waitForIdle()
        assertEquals(0, dialogs())
    }

    private fun drawing(from: SemanticsMatcher) {
        inpaint(DefaultZoom.TWO60)
        open(from)
        until(hasContentDescription(text(R.string.draw_undo)))
        stroke("draw-picture", 0.3f, 0.3f)
        turn(true)
        button(R.string.draw_undo).assertIsEnabled()
        wholePicture("draw-picture")
        stroke("draw-picture", 0.7f, 0.7f)
        // ⭐ Both are where the finger was: the canvas has another size now.
        fun at(b: Bitmap?, f: Float) = b?.let { android.graphics.Color.alpha(it.getPixel((it.width * (f + 0.01f)).toInt(), (it.height * f).toInt())) } ?: 0
        rule.waitUntil(5_000) { drawn.lastOrNull().let { at(it, 0.3f) > 0 && at(it, 0.7f) > 0 } }
        turn(false)
        press(R.string.draw_undo)
        rule.waitUntil(5_000) { drawn.lastOrNull().let { at(it, 0.3f) > 0 && at(it, 0.7f) == 0 } }
        press(R.string.draw_undo)
        button(R.string.draw_undo).assertIsNotEnabled()
    }

    @Test fun theDrawTab() = drawing(tile(R.string.draw_title))
    /** ⚠ The Image step's own Draw, a button of exactly that name; the tile's is "edit draw". */
    @Test fun theImagesOwnDrawing() = drawing((hasContentDescription(text(R.string.draw_on_picture)) or hasText(text(R.string.draw_on_picture))) and hasClickAction())

    /** ⭐ With a placed object the layers' chips are there too: sideways they stand beside the picture, upright over it. */
    @Test
    fun theMaskWithLayers() {
        inpaint(DefaultZoom.TWO60)
        val placed = com.abrah.nightmare.AddObjects.Placed(photo(), "s0.3:0.5,0.5", 0.2f, 0.2f, 0.5f, 0.5f, 0.3f, 0.3f, 0.3f, id = 1)
        rule.runOnIdle {
            state = state.setParams("inpaint", mapOf(com.abrah.nightmare.AddObjects.ENABLE to "true", com.abrah.nightmare.AddObjects.PARAM to com.abrah.nightmare.AddObjects.encode(listOf(placed))))
        }
        open(tile(R.string.inspector_mask))
        fun chip() = rule.onNode(hasText(text(R.string.mask_layer_image)) and hasClickAction() and inWindow).fetchSemanticsNode().boundsInRoot
        fun picture() = rule.onNodeWithTag("mask-picture").fetchSemanticsNode().boundsInRoot
        assertTrue("upright: ${chip()} over ${picture()}", chip().bottom <= picture().top)
        turn(true)
        wholePicture("mask-picture")
        assertTrue("sideways: ${chip()} beside ${picture()}", chip().left >= picture().right)
    }

    /** ⭐ Choose your object(s), whose two buttons stand under its list. */
    @Test
    @Config(qualifiers = "w832dp-h384dp-xhdpi")
    fun theObjectsPhoto() {
        val uri = photo()
        rule.setContent { NightmareTheme(darkTheme = true) { ObjectChooser(uri, tapEnabled = false, pickEnabled = false, onCancel = {}, onDone = {}) } }
        until(androidx.compose.ui.test.hasTestTag("mask-picture"))
        wholePicture("mask-picture")
    }

    @Test
    fun editFace() {
        show(
            DefaultZoom.TWO60,
            Node("image", "core.image", params = mapOf("uri" to photo())),
            Node("face", FaceEditNode.name, params = mapOf("mouth_smile" to "0.6"), inputs = sources("image" to "image")),
            Node("output", "core.output", inputs = sources("media" to "face")),
        )
        open(hasText(text(R.string.face_edit_open)) and hasClickAction())
        val slider = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and inWindow
        rule.onAllNodes(slider).onFirst().performSemanticsAction(SemanticsActions.SetProgress) { it(10f) }
        rule.waitForIdle()
        turn(true)
        wholePicture("face-picture")
        turn(false)
        rule.onNode(hasText(text(R.string.face_edit_done)) and inWindow).performClick()
        rule.waitForIdle()
        assertEquals("closed by Done", 0, dialogs())
        val moved = node("face").params["eyebrow_direction"]?.toFloatOrNull() ?: 0f
        assertTrue("the slider moved before the turn: $moved", moved > 0f)
        assertEquals("0.6", node("face").params["mouth_smile"])
    }
}
