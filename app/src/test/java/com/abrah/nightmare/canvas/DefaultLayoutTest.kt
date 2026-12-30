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

    @Test fun normal() = step(DefaultZoom.NORMAL, defaultWorkflow(), "zoom-text-1normal")
    @Test fun compact() = step(DefaultZoom.COMPACT, defaultWorkflow(), "zoom-text-2compact")
    @Test fun small() = step(DefaultZoom.SMALL, defaultWorkflow(), "zoom-text-3small")
    @Test fun inpaintNormal() = step(DefaultZoom.NORMAL, inpaintWorkflow(), "zoom-inpaint-1normal")
    @Test fun inpaintCompact() = step(DefaultZoom.COMPACT, inpaintWorkflow(), "zoom-inpaint-2compact")
    @Test fun inpaintSmall() = step(DefaultZoom.SMALL, inpaintWorkflow(), "zoom-inpaint-3small")

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi", fontScale = 2f)
    fun smallWithALargeFont() = step(DefaultZoom.SMALL, defaultWorkflow(), "zoom-small-big-font")

    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi")
    fun smallInRussian() = step(DefaultZoom.SMALL, defaultWorkflow(), "zoom-small-ru")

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
        repeat(3) { rule.onNodeWithContentDescription(text(R.string.zoom_smaller)).performClick(); rule.waitForIdle(); seen += zoom }
        repeat(3) { rule.onNodeWithContentDescription(text(R.string.zoom_larger)).performClick(); rule.waitForIdle(); seen += zoom }
        assertEquals(listOf(DefaultZoom.COMPACT, DefaultZoom.SMALL, DefaultZoom.SMALL, DefaultZoom.COMPACT, DefaultZoom.NORMAL, DefaultZoom.NORMAL), seen)
        val fingers = { from: Float, to: Float ->
            rule.onNodeWithTag("zoom-mode").performTouchInput {
                val at = Offset(centerX, height * 0.3f)
                pinch(at - Offset(0f, from), at - Offset(0f, to), at + Offset(0f, from), at + Offset(0f, to))
            }
            rule.waitForIdle()
        }
        fingers(200f, 160f); assertEquals(DefaultZoom.COMPACT, zoom)
        fingers(200f, 160f); assertEquals(DefaultZoom.SMALL, zoom)
        fingers(200f, 100f); assertEquals(DefaultZoom.SMALL, zoom)
        fingers(150f, 185f); assertEquals(DefaultZoom.COMPACT, zoom)
        // The control: fingers that only move are no step.
        fingers(200f, 190f); assertEquals(DefaultZoom.COMPACT, zoom)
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
