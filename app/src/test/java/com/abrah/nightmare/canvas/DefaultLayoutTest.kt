package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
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

    private var state by mutableStateOf(CanvasState(defaultWorkflow()))
    private var zoom by mutableStateOf(DefaultZoom.NORMAL)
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
                        imageFor = { made.takeIf { picture } }, onRun = {}, onBack = {}, mainView = MainView.NODES, modelLabel = "MOSS-Image Turbo, 8 steps",
                        nodesVertical = vertical, zoom = zoom, onZoom = { zoom = it },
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

    /** ⭐ While typing the left column has the whole width, and the prompt keeps its focus on the way there and back. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun theKeyboardTakesTheRightColumn() {
        show(defaultWorkflow())
        val field = { rule.onNodeWithText("a cat on grass", substring = true) }
        field().performClick()
        field().assertIsFocused()
        val narrow = field().getBoundsInRoot().let { it.right - it.left }
        keyboard(180)
        field().assertIsFocused()
        val wide = field().getBoundsInRoot().let { it.right - it.left }
        assertTrue("$narrow to $wide", wide > narrow * 1.7f)
        keyboard(0)
        field().assertIsFocused()
        assertEquals(narrow.value, field().getBoundsInRoot().let { it.right - it.left }.value, 1f)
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

    /** Every size on one page, each a picture of its own; [wide] says the phone. */
    private fun sizes(wide: String) {
        show(defaultWorkflow(), picture = true)
        for (z in DefaultZoom.entries) {
            rule.runOnIdle { zoom = z }
            rule.waitForIdle()
            shoot("zoom-$wide-${z.ordinal + 1}-${z.name.lowercase()}")
        }
    }

    @Test fun everySize384() = sizes("w384")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun everySize411() = sizes("w411")

    @Test fun columnsPhoto384() = step(DefaultZoom.COLUMNS, img2imgWorkflow(), "columns-w384-photo")
    @Test fun columnsInpaint384() = step(DefaultZoom.COLUMNS, inpaintWorkflow(), "columns-w384-inpaint")
    @Test fun columnsVideo384() = step(DefaultZoom.COLUMNS, imageToVideoWorkflow(), "columns-w384-video")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun columnsPhoto411() = step(DefaultZoom.COLUMNS, img2imgWorkflow(), "columns-w411-photo")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun columnsInpaint411() = step(DefaultZoom.COLUMNS, inpaintWorkflow(), "columns-w411-inpaint")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun columnsVideo411() = step(DefaultZoom.COLUMNS, imageToVideoWorkflow(), "columns-w411-video")

    /** ⚠ The least there is: 360dp, the longest words, and the largest font two columns take. */
    @Test @Config(qualifiers = "ru-w360dp-h760dp-xhdpi", fontScale = 1.3f)
    fun columnsAtTheirLimit() = step(DefaultZoom.COLUMNS, defaultWorkflow(), "columns-w360-ru-font13")

    /** The whole of a long page: what stands under the fold too. */
    @Test @Config(qualifiers = "w384dp-h2000dp-xhdpi")
    fun columnsWhole() = step(DefaultZoom.COLUMNS, inpaintWorkflow(), "columns-w384-inpaint-whole")

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi", fontScale = 2f)
    fun smallWithALargeFont() = step(DefaultZoom.P80, defaultWorkflow(), "zoom-small-big-font")

    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi")
    fun smallInRussian() = step(DefaultZoom.P80, defaultWorkflow(), "zoom-small-ru")

    /** ⭐ Where two columns have room, by the phone and its font. */
    @Test
    fun whereColumnsFit() {
        assertEquals(listOf(true, true, false, false, false, true), listOf(
            columnsFit(384, 832, 1f), columnsFit(360, 760, 1.3f), columnsFit(359, 760, 1f), columnsFit(384, 832, 1.5f), columnsFit(832, 384, 1f), columnsFit(600, 960, 1f),
        ))
        // ⭐ The step is remembered: held sideways the page is the smallest size, and two columns again upright.
        assertEquals(DefaultZoom.P80, DefaultZoom.COLUMNS.among(zoomSteps(false)))
        assertEquals(DefaultZoom.COLUMNS, DefaultZoom.COLUMNS.among(zoomSteps(true)))
        assertEquals(DefaultZoom.P92, DefaultZoom.P92.among(zoomSteps(false)))
    }

    /** ⭐ The steps before the output beside each other, the output under both and as wide as the page. */
    @Test @Config(qualifiers = "w384dp-h2000dp-xhdpi")
    fun theOutputHasTheWholeWidth() {
        zoom = DefaultZoom.COLUMNS
        show(defaultWorkflow(), picture = true)
        val prompt = rule.onNodeWithText("a cat on grass", substring = true).getBoundsInRoot()
        assertTrue("$prompt", prompt.right.value < 192f)
        val picture = rule.onNodeWithContentDescription(text(R.string.inspector_cd_node_image)).getBoundsInRoot()
        assertTrue("$picture under $prompt", picture.top > prompt.bottom && picture.left.value < 192f && picture.right.value > 192f)
    }

    /** ⭐ While a person types the box has the page's width, and keeps its focus on the way there and back. */
    @Test
    fun theKeyboardStacksTheColumns() {
        zoom = DefaultZoom.COLUMNS
        show(defaultWorkflow())
        val field = { rule.onNodeWithText("a cat on grass", substring = true) }
        field().performClick()
        field().assertIsFocused()
        val narrow = field().getBoundsInRoot().let { it.right - it.left }
        keyboard(300)
        field().assertIsFocused().assertIsDisplayed()
        val wide = field().getBoundsInRoot().let { it.right - it.left }
        assertTrue("$narrow to $wide", wide > narrow * 1.8f)
        shoot("columns-w384-typing")
        keyboard(0)
        field().assertIsFocused()
        assertEquals(narrow.value, field().getBoundsInRoot().let { it.right - it.left }.value, 1f)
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

    private fun open() { rule.onNodeWithContentDescription(text(R.string.zoom_fit)).performClick(); rule.waitForIdle() }

    /** ⭐ Fingers and buttons go through the same steps, and stop at both ends. */
    @Test
    fun aPinchAndTheButtonsAgree() {
        show(defaultWorkflow()); open()
        val seen = mutableListOf<DefaultZoom>()
        repeat(7) { rule.onNodeWithContentDescription(text(R.string.zoom_smaller)).performClick(); rule.waitForIdle(); seen += zoom }
        assertEquals(DefaultZoom.entries.drop(1) + DefaultZoom.COLUMNS, seen)
        seen.clear()
        repeat(7) { rule.onNodeWithContentDescription(text(R.string.zoom_larger)).performClick(); rule.waitForIdle(); seen += zoom }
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
        fingers(200f, 100f); assertEquals(DefaultZoom.COLUMNS, zoom)
        fingers(150f, 168f); assertEquals("two columns hold on longer", DefaultZoom.COLUMNS, zoom)
        fingers(150f, 180f); assertEquals(DefaultZoom.P80, zoom)
        fingers(100f, 220f); assertEquals(DefaultZoom.NORMAL, zoom)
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

    /** ⭐ No text under 11sp, the person's font size on top, and nothing small made larger. */
    @Test
    fun theFloors() {
        for (font in listOf(1f, 1.3f)) for (z in DefaultZoom.entries) {
            val phone = Density(2f, font)
            val page = ZoomedDensity(phone, z)
            // ⚠ Against the phone's own size for it: Android enlarges big text less than small, so 20sp at 1.3 is not 26.
            fun Density.px(size: Float) = size.sp.toPx()
            for (size in listOf(20f, 16f, 13f, 12f, 11f, 9f, 0.5f)) {
                assertEquals("$size at $z", phone.px(maxOf(size * z.scale, minOf(size, 11f))), page.px(size), 0.05f)
            }
            assertEquals(z.scale * 100f, with(page) { 100.dp.toPx() } / 2f, 0.01f)
        }
    }
}
