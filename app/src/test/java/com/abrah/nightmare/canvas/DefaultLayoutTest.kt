package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.columnsFit
import com.abrah.nightmare.ui.zoomSteps
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ZoomedDensity
import com.abrah.nightmare.ui.touchEdge
import androidx.compose.ui.semantics.getOrNull
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Default view's room: two columns sideways ([nodeColumns]) and its zoom mode ([ZoomMode]). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class DefaultLayoutTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** ⚠ Typing in the negative opens its fold for good, and the next test had a page of another height. */
    @org.junit.After fun closeTheFold() = com.abrah.nightmare.Prefs.setNegativeOpen(rule.activity, false)

    private var state by mutableStateOf(CanvasState(defaultWorkflow()))
    private var zoom by mutableStateOf(DefaultZoom.NORMAL)
    private var zooming by mutableStateOf(false)
    private var view by mutableStateOf(MainView.NODES)
    private val made = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawPaint(android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 512f, 512f, 0xFF2B5876.toInt(), 0xFFE0A458.toInt(), android.graphics.Shader.TileMode.CLAMP)
        })
    }.asImageBitmap()

    private fun show(workflow: Workflow, vertical: Boolean = true, picture: Boolean = false, running: Boolean = false) {
        val out = workflow.graph.nodes.last { it.type == "core.output" }.id
        state = CanvasState(workflow).withView(null).let { if (picture) it.copy(previews = mapOf(out to ("p" to 1f)), rendered = mapOf(out to "p")) else it }
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CanvasScreen(
                        state = state, types = NODE_TYPES, status = emptyMap(), busy = running, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                        imageFor = { made.takeIf { picture } }, onRun = {}, onBack = {}, mainView = view, modelLabel = "MOSS-Image Turbo, 8 steps",
                        nodesVertical = vertical, zoom = zoom, onZoom = { zoom = it }, zoomOpen = zooming, onZoomDone = { zooming = false },
                        runCards = RunCards(com.abrah.nightmare.ModelCatalog.byId("moss_image_4step")!!, "NPU INT8"),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun shoot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, name))
    private fun text(id: Int) = rule.activity.getString(id)

    // ---- sideways

    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun sideways() { show(defaultWorkflow(), picture = true); shoot("default-sideways") }

    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun sidewaysBeforeARun() { show(defaultWorkflow()); shoot("default-sideways-empty") }

    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun sidewaysInPages() { show(inpaintWorkflow(), vertical = false, picture = true); shoot("default-sideways-pages") }

    @Test @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun sidewaysOnASmallPhone() { show(img2imgWorkflow(), picture = true); shoot("default-sideways-w640") }

    /** ⭐ The result beside the rest has no pill that names it, so its title stands over it, and the picture is whole under it. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun theResultHasItsTitle() {
        show(defaultWorkflow(), vertical = false, picture = true)
        val name = localizedNodeName(state.workflow.graph.nodes.last { it.type == "core.output" }, NODE_TYPES, rule.activity).primary
        val title = rule.onNodeWithText(name).assertIsDisplayed().getBoundsInRoot()
        val picture = rule.onNode(androidx.compose.ui.test.hasContentDescription(text(R.string.inspector_cd_node_image)) and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNode()
        val d = rule.density.density
        assertTrue("$title", title.left.value > 400f && title.bottom.value * d <= picture.positionInRoot.y)
        assertEquals("whole", picture.size.height.toFloat(), picture.boundsInRoot.height, 1f)
    }

    /** ⭐ Run turns to the output, which has no page of its own here: the page that was open stays. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun runLeavesThePageWhereItWas() {
        show(inpaintWorkflow(), vertical = false)
        rule.runOnIdle { state = state.copy(editing = "image") }
        rule.waitForIdle()
        val page = rule.onNodeWithText("prompt").getBoundsInRoot()
        rule.runOnIdle { state = state.copy(editing = state.workflow.graph.nodes.last { it.type == "core.output" }.id) }
        rule.waitForIdle()
        assertEquals(page, rule.onNodeWithText("prompt").getBoundsInRoot())
    }

    /** ⭐ While typing sideways the two sides stay as they are, the result in its size, and the prompt keeps its focus on the way there and back. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun theKeyboardLeavesBothSides() {
        show(defaultWorkflow(), picture = true)
        val field = { rule.onNodeWithText("a cat on grass", substring = true) }
        val picture = { rule.onNodeWithContentDescription(text(R.string.inspector_cd_node_image)).fetchSemanticsNode().let { it.size to it.positionInRoot } }
        field().performClick()
        field().assertIsFocused()
        val was = field().fetchSemanticsNode().size to picture()
        keyboard(180)
        field().assertIsFocused().assertIsDisplayed()
        assertEquals(was, field().fetchSemanticsNode().size to picture())
        shoot("default-sideways-typing")
        keyboard(0)
        field().assertIsFocused()
        assertEquals(was, field().fetchSemanticsNode().size to picture())
    }

    /** ⭐ Run has the same air over and under it, and the system's own zone counts once: with a gesture bar, three buttons, or a phone that says nothing. */
    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun runStandsOnTheSystemsZoneOnce() {
        show(defaultWorkflow())
        for ((nav, gesture, under) in listOf(Triple(0, 0, 12f), Triple(24, 32, 8f + 32), Triple(48, 48, 8f + 48))) {
            rule.runOnUiThread {
                val d = rule.activity.resources.displayMetrics.density
                ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (nav * d).toInt()))
                    .setInsets(WindowInsetsCompat.Type.mandatorySystemGestures(), Insets.of(0, 0, 0, (gesture * d).toInt())).build())
            }
            rule.waitForIdle()
            val run = rule.onNodeWithText(text(R.string.run)).getBoundsInRoot()
            // ⚠ The label's middle: its button is 40dp high round it.
            val bottom = (run.top + run.bottom).value / 2 + 20
            assertEquals("$nav dp of buttons, $gesture of gestures", under, rule.onRoot().getBoundsInRoot().bottom.value - bottom, 1f)
        }
    }

    /** ⭐ Sideways in pages the pill names the node; the Prefix is at the pills' end and opens its field on the page. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun thePrefixStandsOnThePillsLine() {
        show(inpaintWorkflow(), vertical = false)
        val pill = rule.onNodeWithText("prompt").getBoundsInRoot()
        val prefix = rule.onNodeWithText(text(R.string.prompt_prefix_title)).assertIsDisplayed().getBoundsInRoot()
        assertEquals((pill.top + pill.bottom).value, (prefix.top + prefix.bottom).value, 4f)
        val fields = { rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().size }
        val before = fields()
        rule.onNodeWithText(text(R.string.prompt_prefix_title)).performClick()
        rule.waitForIdle()
        assertEquals(before + 1, fields())
    }

    private fun keyboard(dp: Int) {
        rule.runOnUiThread {
            val px = (dp * rule.activity.resources.displayMetrics.density).toInt()
            ViewCompat.dispatchApplyWindowInsets(
                rule.activity.window.decorView,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px)).build(),
            )
        }
        rule.waitForIdle()
    }

    /** ⭐ After a Run the open step is the Output; a tap on the photo's card is still the photo's, with the photo's buttons. */
    @Test @Config(qualifiers = "w384dp-h3000dp-xhdpi")
    fun aTappedPictureBelongsToItsCard() {
        val flow = img2imgWorkflow()
        val out = flow.graph.nodes.last { it.type == "core.output" }.id
        val photo = flow.graph.nodes.first { it.type == "core.image" }.id
        show(flow, picture = true)
        rule.runOnIdle { state = state.copy(previews = state.previews + (photo to ("photo picture" to 1f)), editing = out) }
        rule.waitForIdle()
        val pictures = { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(com.abrah.nightmare.R.string.inspector_cd_node_image)) and androidx.compose.ui.test.hasClickAction()) }
        pictures()[0].performClick()
        rule.runOnIdle {
            assertEquals("photo picture", state.viewing)
            assertEquals(photo, state.viewedNode)
        }
    }

    // ---- the zoom

    private fun step(z: DefaultZoom, w: Workflow, name: String) { zoom = z; show(w, picture = true); shoot(name) }

    /** One page at the first and the last step: what lies between is measured by the tests below, without a picture. */
    @Test
    fun theFirstAndTheLastStep() {
        show(defaultWorkflow(), picture = true)
        for (z in listOf(DefaultZoom.entries.first(), DefaultZoom.entries.last())) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            shoot("zoom-w384-${z.ordinal + 1}-${z.name.lowercase()}")
        }
    }

    /** ⚠ In one column a node below the edge is not there yet. */
    private fun toText(t: String) {
        rule.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).performScrollToNode(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText(t, substring = true)) or androidx.compose.ui.test.hasText(t, substring = true))
        rule.waitForIdle()
    }

    /** ⭐ A photo of another shape than the clip: the sentence that says so keeps its width beside or over its button. In a row it had one letter a line. */
    private fun shapeLine(columns: Boolean, picture: String? = null) {
        zoom = DefaultZoom.TWO80
        show(wanVideoWorkflow(true), picture = true)
        rule.runOnIdle { state = state.setParam("image", "uri", "/p.png").let { it.copy(previews = it.previews + ("image" to ("p" to 1f))) } }
        val says = text(R.string.wan_shape_differs).substringAfterLast("%2\$s").trim()
        for (z in listOf(DefaultZoom.TWO80, DefaultZoom.TWO50)) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            toText(says)
            val note = rule.onNodeWithText(says, substring = true).fetchSemanticsNode()
            val button = rule.onNodeWithText(text(R.string.wan_match_picture).substringBefore("%1\$s"), substring = true).fetchSemanticsNode()
            val room = rule.onRoot().fetchSemanticsNode().size.width / if (columns) 2 else 1
            assertTrue("$z: ${note.size.width} of $room", note.size.width * 4 >= room)
            val (n, b) = note.positionInRoot to button.positionInRoot
            assertTrue("$z: $n $b", b.y >= n.y + note.size.height || b.x >= n.x + note.size.width)
            if (z == DefaultZoom.TWO80 && picture != null) { rule.onNodeWithText(says, substring = true).performScrollTo(); rule.waitForIdle(); shoot(picture) }
        }
    }

    @Test fun shapeLine384() = shapeLine(columns = true, "columns-w384-video-shape-80")
    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi") fun shapeLineRussian() = shapeLine(columns = true)
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun shapeLine320() = shapeLine(columns = false)

    /** ⭐ …and on an ordinary phone in one column they stay side by side. */
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun shapeLineBeside() {
        show(wanVideoWorkflow(true), picture = true)
        rule.runOnIdle { state = state.setParam("image", "uri", "/p.png").let { it.copy(previews = it.previews + ("image" to ("p" to 1f))) } }
        rule.waitForIdle()
        val says = text(R.string.wan_shape_differs).substringAfterLast("%2\$s").trim()
        toText(says)
        val note = rule.onNodeWithText(says, substring = true).performScrollTo().fetchSemanticsNode()
        val button = rule.onNodeWithText(text(R.string.wan_match_picture).substringBefore("%1\$s"), substring = true).fetchSemanticsNode()
        shoot("video-shape-w411")
        assertTrue("${note.boundsInRoot} ${button.boundsInRoot}", button.positionInRoot.x >= note.positionInRoot.x + note.size.width)
    }

    /** ⭐ The names of the picture boxes stand on one line at every size of the page: "ControlNet" was "ControlNe / t" in two columns. */
    private fun boxNames(names: List<Int>, workflow: () -> Workflow, picture: String? = null) {
        val app = rule.activity.applicationContext
        val before = com.abrah.nightmare.SelectedModel.id
        com.abrah.nightmare.SelectedModel.set(app, "anima_turbo_1_2b")
        val flow = try { workflow() } finally { com.abrah.nightmare.SelectedModel.set(app, before) }
        show(flow, picture = true)
        rule.runOnIdle { state = state.setParam("image", "uri", "/p.png").let { it.copy(previews = it.previews + ("image" to ("p" to 1f))) } }
        val broken = mutableListOf<String>()
        // ⚠ Back to the full size at the end: nothing of the narrow steps may stay.
        for (z in zoomSteps(true) + DefaultZoom.NORMAL) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            toText(text(names.last()))
            val sizes = mutableListOf<Triple<String, Float, Float>>()
            for (id in names) {
                val nodes = rule.onAllNodesWithText(text(id), useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue("$z: no ${text(id)}", nodes.isNotEmpty())
                for (n in nodes) {
                    val lines = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    n.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(lines)
                    if (lines[0].lineCount != 1) broken += "$z ${text(id)}: ${lines[0].lineCount} lines"
                    // ⚠ Not boundsInRoot: the page's edge cuts it. The middle, and how much smaller than its style the name is drawn.
                    val at = n.layoutInfo.coordinates
                    val top = at.localToRoot(androidx.compose.ui.geometry.Offset.Zero).y
                    val foot = at.localToRoot(androidx.compose.ui.geometry.Offset(0f, at.size.height.toFloat())).y
                    sizes += Triple(text(id), (top + foot) / 2 / rule.density.density, (foot - top) / at.size.height)
                }
            }
            // ⭐ The names above the boxes are drawn in one size, and in the full one where the page is not zoomed out. A button's name stands lower.
            val row = sizes.filter { it.second - sizes[0].second < 6f }
            // ⭐ Crop is a heading as Steps is: the ControlNet button beside it does not make it small.
            if (names == photoBoxes && sizes[0].third < 0.99f) broken += "$z: $sizes"
            if (row.maxOf { it.third } - row.minOf { it.third } > 0.01f) broken += "$z sizes: ${row.map { "${it.first} ${it.third}" }}"
            if (z == DefaultZoom.NORMAL && sizes.any { it.third < 0.99f }) broken += "$z smaller than needed: $sizes"
            if (z == DefaultZoom.TWO80 && picture != null) shoot(picture)
        }
        assertEquals(emptyList<String>(), broken)
    }

    private val photoBoxes = listOf(R.string.crop, R.string.cn_label)
    private val inpaintBoxes = listOf(R.string.crop, R.string.inspector_mask, R.string.draw_title, R.string.cn_label)

    @Test fun boxNames384() = boxNames(photoBoxes, ::img2imgWorkflow, "columns-w384-box-names-80")
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun boxNames360() = boxNames(photoBoxes, ::img2imgWorkflow)
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun boxNames320() = boxNames(photoBoxes, ::img2imgWorkflow)
    @Test fun boxNamesInpaint384() = boxNames(inpaintBoxes, ::inpaintWorkflow)
    @Test @Config(qualifiers = "ru-w360dp-h780dp-xhdpi") fun boxNamesInpaintRussian() = boxNames(inpaintBoxes, ::inpaintWorkflow, "columns-w360-box-names-ru-80")
    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi") fun boxNamesInpaintRussian384() = boxNames(inpaintBoxes, ::inpaintWorkflow)
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun boxNamesInpaint320() = boxNames(inpaintBoxes, ::inpaintWorkflow)

    /** How much smaller than its style [name] is drawn: 1 is the full size. */
    private fun drawnSize(name: String): Float = rule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.coordinates.let { c ->
        (c.localToRoot(androidx.compose.ui.geometry.Offset(0f, c.size.height.toFloat())).y - c.localToRoot(androidx.compose.ui.geometry.Offset.Zero).y) / c.size.height
    }

    /** ⭐ A name too long for its share makes the row small; with less room its box goes below, and the names that stay are full size again. */
    @Test fun aNameThatLeftTheRowHoldsNoneSmall() {
        val node = inpaintWorkflow().graph.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val long = "Pictureboxwithalongname"
        val filled = listOf("Crop", "Mask").map { EditorTile(it, androidx.compose.ui.graphics.ImageBitmap(8, 8)) {} }
        var wide by mutableStateOf(290)
        rule.setContent { NightmareTheme(darkTheme = true) { Box(Modifier.width(wide.dp)) {
            InpaintEditors(node, null, null, null, {}, {}, {}, paints = false, pair = filled, control = EditorTile(long, null, empty = true, onTap = {}) {})
        } } }
        fun top(name: String) = rule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        rule.waitForIdle()
        assertEquals("beside", top("Crop"), top(long), 1f)
        assertTrue("${drawnSize("Crop")}", drawnSize("Crop") < 0.9f)
        rule.runOnIdle { wide = 240 }
        rule.waitForIdle()
        assertTrue("below", top(long) > top("Crop") + 40f)
        for (n in listOf("Crop", "Mask")) assertEquals(n, 1f, drawnSize(n), 0.01f)
    }

    /** ⭐ …and every name a box can have, in the five languages, down to a box of 40 dp: one line, drawn inside its box. */
    @Test fun everyBoxName() {
        val rows = mutableListOf<List<String>>()
        val names = listOf("en", "ru", "zh", "ja", "ko").flatMap { l ->
            val c = rule.activity.createConfigurationContext(android.content.res.Configuration(rule.activity.resources.configuration).apply { setLocale(java.util.Locale(l)) })
            rows += inpaintBoxes.map { c.getString(it) }
            (inpaintBoxes + listOf(R.string.ip_label, R.string.inspector_reference, R.string.references_title, R.string.driving_tab)).map { c.getString(it) } + (c.getString(R.string.inspector_reference) + " 1")
        }.distinct()
        var wide by mutableStateOf(100)
        var row by mutableStateOf<List<String>?>(null)
        rule.setContent { NightmareTheme(darkTheme = true) {
            row?.let { r -> androidx.compose.runtime.key(r) {
                val one = androidx.compose.runtime.remember { NameSizes() }
                androidx.compose.foundation.layout.Row { r.forEach { n -> Box(Modifier.width(wide.dp)) { TileName(n, row = one) } } }
            } } ?: androidx.compose.foundation.layout.Column { names.forEach { n -> Box(Modifier.width(wide.dp)) { TileName(n) } } }
        } }
        for (w in listOf(100, 60, 40)) {
            rule.runOnIdle { wide = w }
            rule.waitForIdle()
            for (n in names) {
                val node = rule.onNodeWithText(n).fetchSemanticsNode()
                val lines = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(lines)
                val words = n.split(' ', '-').size
                assertTrue("$n at $w dp: ${lines[0].lineCount} lines", lines[0].lineCount <= words)
                assertTrue("$n at $w dp: ${node.boundsInRoot}", node.boundsInRoot.right <= w * rule.density.density + 1f)
            }
        }
        // ⭐ Beside each other they share one size, and grow back to the full one with the room.
        for (r in rows) for (w in listOf(40, 60, 94)) { // ⚠ Four times 94 still fits the page of 384.
            rule.runOnIdle { row = r; wide = w }
            rule.waitForIdle()
            val sizes = r.map { drawnSize(it) }
            assertTrue("$r at $w dp: $sizes", sizes.max() - sizes.min() < 0.01f && (w < 94 || sizes.min() > 0.99f))
        }
    }

    /** ⭐ The two columns' names stand on one line, with an icon button beside one of them or not (Abraham, 1.6.501). */
    @Test fun theColumnsNamesStandOnOneLine() {
        val flow = defaultWorkflow()
        show(flow)
        val names = listOf("prompt", "generate").map { localizedNodeName(flow.graph.byId.getValue(it), NODE_TYPES, rule.activity).primary }
        for (z in listOf(DefaultZoom.TWO80, DefaultZoom.TWO50)) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            val seen = rule.onRoot().captureToImage().toPixelMap()
            val at = names.map { rule.onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes().first() }
            val top = at[1].positionInRoot.y.toInt()
            /** ⚠ The lowest ink of a name, both have a letter that goes under the line: after a new size the node's own place was the old one's. */
            fun foot(i: Int): Int {
                val x = at[i].positionInRoot.x.toInt()
                return (top - 6 until top + at[1].size.height + 6).last { y -> (x until x + at[i].size.width).any { seen[it, y].luminance() > 0.12f } }
            }
            assertEquals("$z $names", foot(0).toFloat(), foot(1).toFloat(), 2f)
        }
    }

    @Test fun aPhotoInTwoColumns() = step(DefaultZoom.TWO80, img2imgWorkflow(), "columns-w384-photo-80")

    /** ⭐ At the smallest size the whole flow is seen at once, its output too. */
    @Test
    fun theWholeFlowOnOneScreen() {
        zoom = DefaultZoom.TWO50
        show(defaultWorkflow(), picture = true)
        val list = rule.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).fetchSemanticsNode()
        val range = list.config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
        assertEquals("nothing left to scroll to", 0f, range.maxValue(), 0f)
        // The control: at the size before it there is.
        rule.runOnIdle { zoom = DefaultZoom.P80 }
        rule.waitForIdle()
        assertTrue(rule.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f)
    }

    private fun prompt() = rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("a cat on grass", substring = true))
    private fun dialogs() = rule.onAllNodes(androidx.compose.ui.test.isDialog()).fetchSemanticsNodes().size
    private val slides = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)

    /** ⭐ At every size of two columns a tap is the control's own: no window comes between (the user, 2026-12-30). */
    @Test
    fun aTapWorksInPlace() {
        show(defaultWorkflow(), picture = true)
        for (z in DefaultZoom.entries.filter { it.columns }) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            prompt().performTouchInput { down(center); up() }
            rule.waitForIdle()
            prompt().assertIsFocused()
            assertEquals("$z", 0, dialogs())
        }
    }

    /** ⭐ A finger that scrolls from a tiny slider moves the page and not the slider; one that goes along it moves the slider. */
    @Test @Config(qualifiers = "w384dp-h500dp-xhdpi")
    fun aScrollMovesNoSlider() {
        zoom = DefaultZoom.TWO50
        show(inpaintWorkflow(), picture = true)
        val was = state.workflow.graph
        val sliders = rule.onAllNodes(slides)
        val n = sliders.fetchSemanticsNodes().size
        assertTrue("no slider on the page", n > 0)
        fun scrolled() = rule.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        for (i in 0 until n) {
            // ⚠ Up, and back down from the same slider: the page is where it was for the next one.
            val at = scrolled()
            sliders[i].performTouchInput { swipe(center, center + Offset(10f, -120f)) }
            rule.waitForIdle()
            assertTrue("the page did not move from slider $i", scrolled() != at)
            sliders[i].performTouchInput { swipe(center, center + Offset(10f, 400f)) }
            rule.waitForIdle()
            assertEquals("slider $i", was, state.workflow.graph)
        }
        sliders[0].performTouchInput { swipe(center, center + Offset(width * 0.4f, 0f)) }
        rule.waitForIdle()
        assertTrue("the control: along it", was != state.workflow.graph)
    }

    /** ⭐ Between a slider and a chip at half size a tap goes to the nearer one, and neither has the whole gap. */
    @Test
    fun aTapBetweenTwoGoesToTheNearer() {
        val hits = mutableListOf<String>()
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                com.abrah.nightmare.ui.Zoomed(DefaultZoom.TWO50) {
                    androidx.compose.foundation.layout.Column {
                        androidx.compose.foundation.layout.Spacer(Modifier.size(100.dp))
                        androidx.compose.material3.Slider(0f, { hits += "slider" }, Modifier.width(200.dp).touchEdge().testTag("slider"))
                        androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
                        com.abrah.nightmare.ui.StudioFilterChip(false, { hits += "chip" }, label = { androidx.compose.material3.Text("a chip of some length") }, modifier = Modifier.testTag("chip"))
                    }
                }
            }
        }
        rule.waitForIdle()
        val slider = rule.onNodeWithTag("slider").fetchSemanticsNode().boundsInRoot
        val chip = rule.onNodeWithTag("chip").fetchSemanticsNode().boundsInRoot
        val gap = chip.top - slider.bottom
        assertTrue("a gap between $slider and $chip", gap >= 8f)
        for ((part, wanted) in listOf(0.1f to "slider", 0.35f to "slider", 0.75f to "chip", 0.9f to "chip")) {
            hits.clear()
            rule.onRoot().performTouchInput { val at = Offset(chip.center.x, slider.bottom + gap * part); down(at); up() }
            rule.waitForIdle()
            assertEquals("$part of the gap", setOf(wanted), hits.toSet())
        }
    }

    /**
     * ⭐ A control's touch area is 48dp to the eye at every size, though it is drawn smaller; where two meet each has up to the middle.
     * ⚠ Prints what that leaves of the narrowest one.
     */
    @Test
    fun theTouchAreaDoesNotShrink() {
        show(defaultWorkflow(), picture = true)
        for (z in DefaultZoom.entries.filter { it.columns }) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            val list = rule.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot
            val all = rule.onAllNodes(androidx.compose.ui.test.hasClickAction() or slides).fetchSemanticsNodes().filter { list.contains(it.boundsInRoot.center) && it.boundsInRoot.height > 0f }
            val px = rule.density.density
            // ⚠ A slider's is not told here: Compose reports the larger area only of what is clicked ([aTapBetweenTwoGoesToTheNearer]).
            fun touch(a: androidx.compose.ui.semantics.SemanticsNode) = a.touchBoundsInRoot.let { t ->
                val x = maxOf(0f, (48 * px - t.width) / 2); val y = maxOf(0f, (48 * px - t.height) / 2)
                androidx.compose.ui.geometry.Rect(t.left - x, t.top - y, t.right + x, t.bottom + y)
            }
            // ⚠ The (i) at the end of a row reaches 32dp across, not 48: a tap in the middle of a narrow row is the row's (NameWithInfo).
            for (a in all.filter { androidx.compose.ui.semantics.SemanticsActions.OnClick in it.config }) {
                val info = a.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.any { it.startsWith("About ") } == true
                // ⚠ In a row of icons each has its own width and the gap, never the next one's taps ([IconAreas]).
                val b = a.boundsInRoot
                val beside = all.any { o -> val x = o.boundsInRoot; o !== a && x.top < b.bottom && b.top < x.bottom && maxOf(x.left - b.right, b.left - x.right) in 0f..3 * px }
                val wide = if (info) 32 * px else if (beside) minOf(48 * px, b.width) else 48 * px
                assertTrue("$z ${a.config}: ${a.touchBoundsInRoot}", a.touchBoundsInRoot.width >= wide - 1.5f && a.touchBoundsInRoot.height >= 48 * px - 1.5f)
            }
            val least = all.map { a ->
                val t = touch(a)
                val b = a.boundsInRoot
                var (l, u, r, d) = listOf(t.left, t.top, t.right, t.bottom)
                for (o in all) {
                    val x = o.boundsInRoot
                    if (o === a || x.overlaps(b)) continue
                    if (x.left < b.right && b.left < x.right) { if (x.top >= b.bottom) d = minOf(d, (x.top + b.bottom) / 2) else u = maxOf(u, (x.bottom + b.top) / 2) }
                    if (x.top < b.bottom && b.top < x.bottom) { if (x.left >= b.right) r = minOf(r, (x.left + b.right) / 2) else l = maxOf(l, (x.right + b.left) / 2) }
                }
                minOf(r - l, d - u) / px to a
            }.minBy { it.first }
            println("TOUCH $z ${all.size} controls, narrowest ${least.first}dp: ${least.second.boundsInRoot} ${least.second.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)}")
        }
    }

    /**
     * ⭐ A crop window opens once for one request, which stays in the state. Open, it is kept by a page built anew (one column made two, the phone
     * turned: [PageWindows]); closed, none of that and no look at the Chat opens it again, and only another request does.
     */
    @Test
    fun aCropRequestIsAnsweredOnce() {
        zoom = DefaultZoom.P80
        val flow = img2imgWorkflow()
        show(flow, picture = true)
        val photo = flow.graph.nodes.first { it.type == "core.image" }.id
        val sampler = flow.graph.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        rule.runOnIdle { state = state.copy(previews = state.previews + (photo to ("photo" to 1f)), editing = sampler, cropRequest = sampler to 1) }
        rule.waitForIdle()
        assertTrue("the control: it opens", dialogs() > 0)
        val anew = listOf<Pair<String, () -> Unit>>(
            "two columns" to { zoom = DefaultZoom.TWO50 }, "one column" to { zoom = DefaultZoom.P80 },
            "sideways" to { turnPhone(rule.activity, true) }, "upright" to { turnPhone(rule.activity, false) },
        )
        for ((what, change) in anew) { change(); rule.waitForIdle(); assertEquals("open, $what", 1, dialogs()) }
        rule.onNode(androidx.compose.ui.test.hasContentDescription(text(R.string.cd_close)) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        rule.waitForIdle()
        assertEquals("closed", 0, dialogs())
        for ((what, change) in anew + listOf<Pair<String, () -> Unit>>("the Chat" to { view = MainView.AGENT }, "back from it" to { view = MainView.NODES })) {
            change()
            rule.waitForIdle()
            assertEquals("closed, $what", 0, dialogs())
        }
        rule.runOnIdle { state = state.copy(cropRequest = sampler to 2) }
        rule.waitForIdle()
        assertTrue("another one", dialogs() > 0)
    }

    // ---- typing: the page stays as it is (the user, 2026-12-31)

    private fun ownNegative(w: Workflow = defaultWorkflow()) = w.copy(graph = w.graph.withParams("prompt", mapOf("negative" to "blurry hands")))
    private fun box(words: String) = rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText(words, substring = true))

    /** The page's own root, known by its prompt. ⚠ A tap in a box brings the caret's handle, a small window and a root of its own. */
    private fun whole() = rule.onNode(androidx.compose.ui.test.isRoot() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("cat on", substring = true)))

    /** Every text that stands on the page once: its size, and its place seen from the prompt. */
    private fun places(): Map<String, List<Float>> {
        val at = box("a cat on grass").fetchSemanticsNode().positionInRoot.y
        return rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            .groupBy { n -> n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text } }.filterValues { it.size == 1 }
            .mapValues { (_, n) -> n.single().let { listOf(it.size.width.toFloat(), it.size.height.toFloat(), it.positionInRoot.x, it.positionInRoot.y - at) } }
    }

    private fun samePlaces(what: String, was: Map<String, List<Float>>) {
        val now = places()
        val both = was.keys intersect now.keys
        val half = whole().fetchSemanticsNode().boundsInRoot.width / 2
        assertTrue("$what: both columns are compared: $both", both.size >= 6 && both.any { was.getValue(it)[2] > half } && both.any { was.getValue(it)[2] < half })
        for (k in both) was.getValue(k).zip(now.getValue(k)).forEach { (a, b) -> assertEquals("$what: $k, ${was[k]} to ${now[k]}", a, b, 1f) }
    }

    /** A tap [low] in the box with [words], the keyboard up, a letter typed, the keyboard down. */
    private fun typesInPlace(z: DefaultZoom, words: String, low: Float, picture: String? = null) {
        val was = places()
        val stood = box(words).fetchSemanticsNode().positionInRoot.y
        val size = box(words).fetchSemanticsNode().size
        var at = 0f
        box(words).performTouchInput { at = height * low; click(Offset(width * 0.9f, at)) }
        rule.waitForIdle()
        box(words).assertIsFocused()
        samePlaces("$z, $words, tapped", was)
        keyboard(300)
        box(words).assertIsFocused()
        assertEquals("$z, $words", size, box(words).fetchSemanticsNode().size)
        samePlaces("$z, $words, typing", was)
        val line = box(words).fetchSemanticsNode().positionInRoot.y + at
        val keys = whole().fetchSemanticsNode().boundsInRoot.bottom - 300 * rule.density.density
        assertTrue("$z, $words: the line at $line, the keyboard from $keys", line > 0f && line < keys)
        picture?.let { whole().captureRoboImage(goldenPath(this, it)) }
        val before = state.workflow.graph.byId["prompt"]!!.params.values.sumOf { it.length }
        box(words).performTextInput("x")
        rule.waitForIdle()
        assertEquals("$z, $words: the letter", before + 1, state.workflow.graph.byId["prompt"]!!.params.values.sumOf { it.length })
        keyboard(0)
        assertEquals("$z, $words: back", stood, box(words).fetchSemanticsNode().positionInRoot.y, 2f)
    }

    /** ⭐ At every step of two columns a tap on the prompt types there: no other size, no other columns, no other height. */
    @Test
    fun aPromptIsTypedInWhereItStands() {
        show(ownNegative(), picture = true)
        for (z in DefaultZoom.entries.filter { it.columns }) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            typesInPlace(z, "cat on", low = 0.9f, picture = "columns-typing-80".takeIf { z == DefaultZoom.TWO80 })
        }
    }

    /** ⭐ …and the negative, which stands at the end of its column. */
    @Test
    fun theNegativeToo() {
        show(ownNegative(), picture = true)
        for (z in DefaultZoom.entries.filter { it.columns }) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            typesInPlace(z, "blurry", low = 0.5f)
        }
    }

    /** ⭐ The tags' line stands over the keyboard, and works on the box typed in; with the box left it is gone. */
    @Test
    fun theToolsStandOverTheKeyboard() {
        zoom = DefaultZoom.TWO50
        show(ownNegative(), picture = true)
        val undo = rule.onNodeWithContentDescription(text(R.string.tag_undo))
        undo.assertDoesNotExist()
        for (words in listOf("cat on", "blurry")) {
            box(words).performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
            keyboard(300)
            val at = undo.fetchSemanticsNode().boundsInRoot
            val keys = whole().fetchSemanticsNode().boundsInRoot.bottom - 300 * rule.density.density
            assertTrue("$at over $keys", at.bottom <= keys && at.bottom > keys - 60 * rule.density.density)
            val was = state.workflow.graph
            box(words).performTextInput("x")
            rule.waitForIdle()
            assertTrue("typed", was != state.workflow.graph)
            undo.performClick()
            rule.waitForIdle()
            assertEquals("taken back in $words", was, state.workflow.graph)
        }
        // ⭐ Left as a person leaves it: the zoom's panel ends the typing, and the page is back without the line.
        keyboard(0)
        open()
        rule.onNodeWithText(text(R.string.crop_done)).performClick()
        rule.waitForIdle()
        box("cat on").assertExists()
        undo.assertDoesNotExist()
    }

    private val inWindow = androidx.compose.ui.test.SemanticsMatcher("in the window") { n -> generateSequence(n) { it.parent }.any { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.IsDialog) } }

    /** What Android does as a window opens over the page, and as it goes. */
    private fun covered(on: Boolean) {
        rule.runOnUiThread {
            // ⚠ The listeners Compose has: the views' own dispatch does not reach them.
            android.view.ViewTreeObserver::class.java.getDeclaredMethod("dispatchOnWindowFocusChange", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(rule.activity.window.decorView.viewTreeObserver, !on)
        }
        rule.waitForIdle()
    }

    /** ⭐ The full-screen prompt's own keyboard is told to the page too: the page behind it does not move, and the window stays until Done. */
    @Test
    fun theExpandedPromptStaysOpen() {
        show(ownNegative(), picture = true)
        covered(false)
        val field = { rule.onNode(androidx.compose.ui.test.hasSetTextAction() and inWindow) }
        for (z in DefaultZoom.entries.filter { it.scale <= 0.8f }) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            val page = { rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("blurry", substring = true)).fetchSemanticsNode().let { it.size to it.positionInRoot } }
            val was = page()
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.prompt_expand)))[0].performClick()
            rule.waitForIdle()
            field().assertExists()
            covered(true)
            keyboard(300)
            field().assertExists()
            assertEquals("$z: the page behind it", was, page())
            field().performTextInput(" ${z.name}")
            keyboard(0)
            field().assertExists()
            assertTrue("not before Done", z.name !in state.workflow.graph.byId["prompt"]!!.params["prompt"]!!)
            rule.onNode(androidx.compose.ui.test.hasText(text(R.string.prompt_expand_done)) and inWindow).performClick()
            covered(false)
            assertEquals(0, dialogs())
            assertTrue("$z written", state.workflow.graph.byId["prompt"]!!.params["prompt"]!!.endsWith(" ${z.name}"))
        }
    }

    /** ⭐ …also when the page under it is built anew, with what was typed in it. */
    @Test
    fun theExpandedPromptOutlivesItsBox() {
        zoom = DefaultZoom.TWO50
        show(ownNegative(), picture = true)
        rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.prompt_expand)))[0].performClick()
        val field = { rule.onNode(androidx.compose.ui.test.hasSetTextAction() and inWindow) }
        field().performTextInput(" typed here")
        for (z in listOf(DefaultZoom.TWO80, DefaultZoom.P80, DefaultZoom.TWO60)) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            field().assert(androidx.compose.ui.test.hasText("typed here", substring = true))
        }
        rule.onNode(androidx.compose.ui.test.hasText(text(R.string.prompt_expand_done)) and inWindow).performClick()
        rule.waitForIdle()
        assertTrue(state.workflow.graph.byId["prompt"]!!.params["prompt"]!!.endsWith(" typed here"))
    }

    /** ⚠ It belongs to its node and its flow: starter flows share their node ids, and it must neither open there nor write there. */
    @Test
    fun theExpandedPromptGoesWithItsNodeAndItsFlow() {
        zoom = DefaultZoom.TWO50
        show(ownNegative(), picture = true)
        val whole = state
        val expand = { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.prompt_expand)))[0].performClick(); rule.waitForIdle(); assertEquals(1, dialogs()) }
        expand()
        rule.runOnIdle { state = CanvasState(Workflow(com.abrah.nightmare.Graph(listOf(com.abrah.nightmare.Node("other", "core.output"))), mapOf("other" to Pt(0f, 0f)))) }
        rule.waitForIdle()
        rule.runOnIdle { state = whole }
        rule.waitForIdle()
        assertEquals("its node was gone", 0, dialogs())
        expand()
        rule.runOnIdle { PromptFlow.opened++ }
        rule.waitForIdle()
        assertEquals("another flow", 0, dialogs())
    }

    /** ⭐ The app turned the page while a person typed (a Run that opens its output): it stays there when the keyboard goes. */
    @Test @Config(qualifiers = "w384dp-h500dp-xhdpi")
    fun aTurnWhileTypingIsNotUndone() {
        zoom = DefaultZoom.TWO80
        show(ownNegative(), picture = true)
        box("cat on").performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        keyboard(200)
        rule.runOnIdle { state = state.copy(editing = state.workflow.graph.nodes.last { it.type == "core.output" }.id) }
        rule.waitForIdle()
        val seen = { rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("cat on", substring = true)).fetchSemanticsNodes().any { it.boundsInRoot.height > 0f } }
        assertEquals("the output has the screen", false, seen())
        keyboard(0)
        assertEquals("…and keeps it", false, seen())
    }

    /** ⭐ Turned to a node in the columns, the page goes up to it; to the output, down. */
    @Test @Config(qualifiers = "w384dp-h500dp-xhdpi")
    fun aTurnGoesToTheNodeInItsColumn() {
        zoom = DefaultZoom.TWO80
        show(defaultWorkflow(), picture = true)
        val seen = { rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("a cat on grass", substring = true)).fetchSemanticsNodes().any { it.boundsInRoot.height > 0f } }
        rule.runOnIdle { state = state.copy(editing = state.workflow.graph.nodes.last { it.type == "core.output" }.id) }
        rule.waitForIdle()
        assertEquals("the output has the screen", false, seen())
        rule.runOnIdle { state = state.copy(editing = "prompt") }
        rule.waitForIdle()
        assertEquals(true, seen())
    }

    /** ⚠ The least there is: 360dp, the longest words, and the largest font two columns take. */
    @Test @Config(qualifiers = "ru-w360dp-h760dp-xhdpi", fontScale = 1.3f)
    fun columnsAtTheirLimit() = step(DefaultZoom.TWO80, defaultWorkflow(), "columns-w360-ru-font13")

    /** The whole of a long page: what stands under the fold too. */
    @Test @Config(qualifiers = "w384dp-h2000dp-xhdpi")
    fun columnsWhole() = step(DefaultZoom.TWO80, inpaintWorkflow(), "columns-w384-inpaint-whole")

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi", fontScale = 2f)
    fun smallWithALargeFont() = step(DefaultZoom.P80, defaultWorkflow(), "zoom-small-big-font")

    /** ⭐ Where two columns have room, by the phone and its font. */
    @Test
    fun whereColumnsFit() {
        assertEquals(listOf(true, true, false, false, false, true), listOf(
            columnsFit(384, 832, 1f), columnsFit(360, 760, 1.3f), columnsFit(359, 760, 1f), columnsFit(384, 832, 1.5f), columnsFit(832, 384, 1f), columnsFit(600, 960, 1f),
        ))
        // ⭐ The step is remembered: held sideways the page is the smallest size, and two columns again upright.
        assertEquals(DefaultZoom.P80, DefaultZoom.TWO60.among(zoomSteps(false)))
        assertEquals(DefaultZoom.TWO60, DefaultZoom.TWO60.among(zoomSteps(true)))
        assertEquals(DefaultZoom.P92, DefaultZoom.P92.among(zoomSteps(false)))
    }

    /** ⭐ The steps before the output beside each other, the output under both and as wide as the page: its picture at the left, its settings at the right. */
    @Test @Config(qualifiers = "w384dp-h2000dp-xhdpi")
    fun theOutputHasTheWholeWidth() {
        zoom = DefaultZoom.TWO80
        show(defaultWorkflow(), picture = true)
        // ⚠ In pixels: `getBoundsInRoot` divides by the page's own density, and at 80 % a half of 192dp is said to be 240.
        val half = rule.onRoot().fetchSemanticsNode().boundsInRoot.width / 2
        val prompt = rule.onNodeWithText("a cat on grass", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$prompt", prompt.right < half)
        val picture = rule.onNodeWithContentDescription(text(R.string.inspector_cd_node_image)).fetchSemanticsNode().boundsInRoot
        assertTrue("$picture under $prompt", picture.top > prompt.bottom && picture.left < half)
        val setting = rule.onNodeWithText("Autosave").fetchSemanticsNode().boundsInRoot
        assertTrue("$setting beside $picture", setting.left >= picture.right && setting.right > half && setting.top < picture.bottom)
    }

    /** ⭐ A box of the second column is typed in where it stands, too. */
    @Test
    fun theKeyboardKeepsABoxOfTheSecondColumn() {
        zoom = DefaultZoom.TWO80
        show(com.abrah.nightmare.canvas.musicWorkflow())
        val lyrics = state.workflow.graph.byId["music"]!!.params[com.abrah.nightmare.music.MusicNode.LYRICS]!!.lines().first { it.isNotBlank() }
        val field = { rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText(lyrics, substring = true)) }
        val was = field().fetchSemanticsNode().let { it.size to it.positionInRoot.x }
        field().performClick()
        field().assertIsFocused()
        keyboard(300)
        field().assertIsFocused().assertIsDisplayed()
        assertEquals(was, field().fetchSemanticsNode().let { it.size to it.positionInRoot.x })
    }

    /** ⭐ The icons on the prompt's border are one row of one size at every step. */
    @Test
    fun thePromptsIconsStandInOneRow() {
        show(defaultWorkflow())
        for (z in DefaultZoom.entries) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            val expand = rule.onNodeWithContentDescription(text(R.string.prompt_expand)).fetchSemanticsNode()
            val batch = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.inspector_sweep_this)))[0].fetchSemanticsNode()
            assertEquals("$z", expand.size, batch.size)
            assertEquals("$z", expand.positionInRoot.y, batch.positionInRoot.y, 0.5f)
        }
    }

    /** ⭐ The zoom's panel stands where the keyboard would be: opening it ends the typing. */
    @Test
    fun theModeEndsTheTyping() {
        show(defaultWorkflow())
        val field = { rule.onNodeWithText("a cat on grass", substring = true) }
        field().performClick()
        field().assertIsFocused()
        open()
        field().assertDoesNotExist()
        rule.onNodeWithText(text(R.string.crop_done)).performClick()
        rule.waitForIdle()
        field().assertIsNotFocused()
    }

    /** ⭐ In pages there is one node on the page, nothing to set beside it: the steps end at the smallest size. */
    @Test
    fun pagesHaveNoColumns() {
        zoom = DefaultZoom.P84
        show(defaultWorkflow(), vertical = false); open()
        repeat(3) { rule.onNodeWithContentDescription(text(R.string.zoom_smaller)).performClick(); rule.waitForIdle() }
        assertEquals(DefaultZoom.P80, zoom)
    }

    @Test fun theMode() { show(defaultWorkflow()); open(); shoot("zoom-mode") }

    @Test @Config(qualifiers = "ru-w360dp-h760dp-xhdpi")
    fun theModeInRussian() { show(defaultWorkflow()); open(); shoot("zoom-mode-ru-w360") }

    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun theModeSideways() { show(defaultWorkflow()); open(); shoot("zoom-mode-sideways") }

    /** ⭐ Done is whole on the narrowest phone and sideways, also in the largest letters; the advice stands under the pinch line, upright only. */
    private fun doneIsWhole(advice: Boolean) {
        show(defaultWorkflow()); open()
        val done = rule.onNodeWithText(text(R.string.crop_done)).fetchSemanticsNode()
        val screen = rule.onNodeWithTag("zoom-mode").fetchSemanticsNode().size.height
        val d = done.layoutInfo.density.density
        assertTrue("Done at ${done.positionInRoot.y}, ${done.size} high, of $screen", done.size.height >= 40 * d - 1 && done.positionInRoot.y + done.size.height <= screen)
        rule.onAllNodes(androidx.compose.ui.test.hasText(text(R.string.zoom_advice))).assertCountEquals(if (advice) 1 else 0)
    }

    @Test @Config(qualifiers = "ru-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun doneIsWholeOnTheNarrowest() = doneIsWhole(advice = true)

    @Test @Config(qualifiers = "ru-w640dp-h320dp-land-xhdpi", fontScale = 2f)
    fun doneIsWholeSideways() = doneIsWhole(advice = false)

    private fun open() { rule.runOnIdle { zooming = true }; rule.waitForIdle() }

    /** ⭐ Fingers and buttons go through the same steps, and stop at both ends. */
    @Test
    fun aPinchAndTheButtonsAgree() {
        show(defaultWorkflow()); open()
        val seen = mutableListOf<DefaultZoom>()
        repeat(10) { rule.onNodeWithContentDescription(text(R.string.zoom_smaller)).performClick(); rule.waitForIdle(); seen += zoom }
        assertEquals(DefaultZoom.entries.drop(1) + DefaultZoom.TWO50, seen)
        seen.clear()
        repeat(10) { rule.onNodeWithContentDescription(text(R.string.zoom_larger)).performClick(); rule.waitForIdle(); seen += zoom }
        assertEquals(DefaultZoom.entries.reversed().drop(1) + DefaultZoom.NORMAL, seen)
        val fingers = { from: Float, to: Float ->
            rule.onNodeWithTag("zoom-mode").performTouchInput {
                val at = Offset(centerX, height * 0.3f)
                pinch(at - Offset(0f, from), at - Offset(0f, to), at + Offset(0f, from), at + Offset(0f, to))
            }
            rule.waitForIdle()
        }
        // The control: fingers that only move are no step.
        fingers(200f, 190f); assertEquals(DefaultZoom.NORMAL, zoom)
        // ⭐ One step for each 7 in 100 the fingers close, in one go.
        fingers(200f, 184f); assertEquals(DefaultZoom.P96, zoom)
        fingers(200f, 159f); assertEquals(DefaultZoom.P84, zoom)
        fingers(200f, 100f); assertEquals(DefaultZoom.TWO50, zoom)
        fingers(150f, 165f); assertEquals(DefaultZoom.TWO50, zoom)
        fingers(150f, 180f); assertEquals(DefaultZoom.TWO60, zoom)
        // ⭐ Two columns need more of a pinch than a size, to come and to go.
        val all = DefaultZoom.entries
        assertEquals(null, pinchStep(DefaultZoom.P80, 0.87f, all))
        assertEquals(DefaultZoom.TWO80, pinchStep(DefaultZoom.P80, 0.85f, all)?.first)
        assertEquals(null, pinchStep(DefaultZoom.TWO80, 1.15f, all))
        assertEquals(DefaultZoom.P80, pinchStep(DefaultZoom.TWO80, 1.18f, all)?.first)
        fingers(100f, 240f); assertEquals(DefaultZoom.NORMAL, zoom)
    }

    @Test
    fun doneAndBackLeaveIt() {
        show(defaultWorkflow()); open()
        rule.onNodeWithText(text(R.string.crop_done)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("zoom-mode").assertDoesNotExist()
        open()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("zoom-mode").assertDoesNotExist()
    }

    /** ⭐ In one column no text under 11sp, the person's font size on top, and nothing small made larger. */
    @Test
    fun theFloors() {
        for (font in listOf(1f, 1.3f)) for (z in DefaultZoom.entries) {
            val phone = Density(2f, font)
            val page = ZoomedDensity(phone, z)
            // ⚠ Against the phone's own size for it: Android enlarges big text less than small, so 20sp at 1.3 is not 26.
            fun Density.px(size: Float) = size.sp.toPx()
            for (size in listOf(20f, 16f, 13f, 12f, 11f, 9f, 0.5f)) {
                assertEquals("$size at $z", phone.px(if (z.columns) size * z.scale else maxOf(size * z.scale, minOf(size, 11f))), page.px(size), 0.05f)
            }
            assertEquals(z.scale * 100f, with(page) { 100.dp.toPx() } / 2f, 0.01f)
        }
    }
}
