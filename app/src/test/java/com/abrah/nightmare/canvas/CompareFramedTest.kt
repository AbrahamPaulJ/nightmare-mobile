package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.Source
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The before and after of a flow that starts from a picture (Abraham, 2026-12-29): a transparent PNG let the result through its
 * empty parts, and one framed past its edges was squeezed, because Image to image gives back the photo's own part only.
 * ⚠ Everything goes through [compareWithFor], as the page and the viewer do.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CompareFramedTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val wide = mapOf("x" to "-0.5", "y" to "0", "w" to "2", "h" to "1", "width" to "512", "height" to "512")

    private fun picture(w: Int, h: Int, colour: Int, paint: (Bitmap) -> Unit = {}) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(colour); paint(it) }

    /** What the slider of a [type] node with [params] over [before] compares with. */
    private fun with(type: String, params: Map<String, String>, before: Bitmap): CompareWith {
        val graph = Graph(listOf(
            Node("photo", "core.image"),
            Node("gen", type, params, mapOf("image" to Source("photo"))),
            Node("out", "core.output", inputs = mapOf("media" to Source("gen"))),
        ))
        val state = CanvasState(Workflow(graph, graph.nodes.associate { it.id to Pt(0f, 0f) }), previews = mapOf("photo" to ("p" to 1f)))
        return compareWithFor(state, NODE_TYPES, "out") { before.asImageBitmap() }!!
    }

    private fun page(after: Bitmap, with: CompareWith) = rule.setContent {
        NightmareTheme(darkTheme = true) { Surface { ComparePicture(after.asImageBitmap(), with, "output", Modifier.fillMaxWidth().height(400.dp), {}) } }
    }

    private fun viewer(after: Bitmap, with: CompareWith) = rule.setContent {
        NightmareTheme(darkTheme = true) { Surface { Box(Modifier.testTag("viewer")) { FullscreenImage(after.asImageBitmap(), onDismiss = {}, compare = with) } } }
    }

    /** The line all the way to the left, then the screen's pixels. */
    private fun allBefore(): Bitmap {
        val handle = rule.onNodeWithContentDescription(rule.activity.getString(R.string.compare_handle_cd))
        handle.performTouchInput { down(center); repeat(20) { moveBy(Offset(-60f, 0f)) }; up() }
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        return Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> rule.runOnIdle { v.draw(android.graphics.Canvas(b)) } }
    }

    private fun count(b: Bitmap, what: (Int) -> Boolean): Int {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.count(what)
    }

    private fun near(c: Int, to: Int) = listOf(16, 8, 0).all { kotlin.math.abs((c shr it and 255) - (to shr it and 255)) < 12 }

    private val green = Color.rgb(20, 220, 60)
    private val blue = Color.rgb(40, 60, 230)

    /** A cut-out: a blue square in the middle of nothing. */
    private val cutOut get() = picture(256, 256, Color.TRANSPARENT) { b -> for (x in 100 until 156) for (y in 100 until 156) b.setPixel(x, y, blue) }

    private fun nothingShowsThrough(b: Bitmap) {
        assertTrue("the input is there", count(b) { near(it, blue) } > 500)
        // ⚠ The line itself stands on the picture's first column.
        assertTrue("the result shows through: ${count(b) { near(it, green) }} px", count(b) { near(it, green) } < 1500)
    }

    @Test
    fun aTransparentPictureHidesTheResultOnThePage() {
        page(picture(512, 512, green), with("sd15.sample", mapOf("width" to "512", "height" to "512"), cutOut))
        nothingShowsThrough(allBefore())
    }

    @Test
    fun aTransparentPictureHidesTheResultInTheViewer() {
        viewer(picture(512, 512, green), with("sd15.sample", mapOf("width" to "512", "height" to "512"), cutOut))
        nothingShowsThrough(allBefore())
    }

    /** ⭐ An Inpaint keeps its bars: beside the photo the result stays, transparent photo or not. */
    @Test
    fun anInpaintsBarsStayTheResult() {
        page(picture(512, 512, green), with("sd15.inpaint", wide, picture(256, 512, blue)))
        val b = allBefore()
        val inBars = count(b) { near(it, green) }.toFloat()
        val inPhoto = count(b) { near(it, blue) }
        assertEquals("half photo, half bars", 1f, inBars / inPhoto, 0.05f)
    }

    /** ⭐ A frame twice as wide as the photo: the result is the photo's own part, so the input fills it, unsqueezed. */
    @Test
    fun theInputIsAsWideAsTheResult() {
        val before = picture(256, 512, blue) { b -> for (x in 60 until 80) for (y in 0 until 512) b.setPixel(x, y, Color.WHITE) }
        val with = with("sd15.sample", wide, before)
        val (from, to) = beforePart(with.rect, 256, 512, androidx.compose.ui.unit.IntSize(256, 512))!!
        assertEquals(androidx.compose.ui.unit.IntRect(0, 0, 256, 512), from)
        assertEquals(from, to)
        page(picture(256, 512, green), with)
        val b = allBefore()
        // ⚠ Above the handle, which stands over the picture's left edge at mid height.
        val y = 200
        val row = (0 until b.width).filter { near(b.getPixel(it, y), blue) }
        assertTrue("the input is on the picture", row.isNotEmpty())
        val mark = (row.first()..row.last()).filter { near(b.getPixel(it, y), Color.WHITE) }.average()
        val span = (row.last() - row.first()).toFloat()
        assertEquals("the mark stands where it is in the result", 70f / 256, ((mark - row.first()) / span).toFloat(), 0.02f)
    }

    /** ⚠ Inpaint and an edit with Allow padding give the whole frame back, bars and all. */
    @Test
    fun whoKeepsItsBarsKeepsTheWholeFrame() {
        val photo = picture(256, 512, blue)
        assertEquals(CropRect(-0.5f, 0f, 2f, 1f), with("sd15.inpaint", wide, photo).rect)
        assertEquals(CropRect(0f, 0f, 1f, 1f), with("sd15.sample", wide, photo).rect)
    }

    private fun tiles(type: String, params: Map<String, String>) {
        val photo = picture(256, 512, blue).asImageBitmap()
        rule.setContent {
            NightmareTheme(darkTheme = true) { Surface { NodeInspectorBody(
                nodeId = "gen", node = Node("gen", type, params, mapOf("image" to Source("photo"))), type = NODE_TYPES[type],
                onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {}, cropSource = photo, maskSource = photo,
            ) } }
        }
        val crop = rule.activity.getString(R.string.inspector_cd_edit_tile, rule.activity.getString(R.string.crop).lowercase())
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(crop)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun shapeOf(label: Int) = rule.onNodeWithContentDescription(
        rule.activity.getString(R.string.inspector_cd_edit_tile, rule.activity.getString(label).lowercase()),
    ).fetchSemanticsNode().size.let { it.width.toFloat() / it.height }

    /** ⭐ The Crop preview is what comes back (Abraham, 2026-12-29: "avoid showing mirrored region in the preview"). */
    @Test
    fun theCropPreviewHasTheResultsShape() {
        tiles("sd15.sample", wide)
        assertEquals(0.5f, shapeOf(R.string.crop), 0.01f)
    }

    /** ⚠ …and an Inpaint's keeps its bars, for they are painted. */
    @Test
    fun anInpaintsPreviewsKeepTheFrame() {
        tiles("sd15.inpaint", wide)
        assertEquals(1f, shapeOf(R.string.crop), 0.01f)
        assertEquals(1f, shapeOf(R.string.inspector_mask), 0.01f)
    }
}
