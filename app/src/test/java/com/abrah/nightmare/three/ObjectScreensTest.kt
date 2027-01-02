package com.abrah.nightmare.three

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.CanvasScreen
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.NodeStatus
import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.canvas.imageTo3dWorkflow
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** ⭐ The 3D object on its Output's page and in both full screen viewers, after the drawing of 2026-12-31. ⚠ No OpenGL here: its still stands. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class ObjectScreensTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val folder = TemporaryFolder()

    private var state by mutableStateOf(CanvasState(imageTo3dWorkflow()))

    /** A red ball on nothing. */
    private val still: ImageBitmap = Bitmap.createBitmap(768, 768, Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawCircle(384f, 384f, 260f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(300f, 280f, 420f, 0xFFFF8A80.toInt(), 0xFF7F1010.toInt(), android.graphics.Shader.TileMode.CLAMP)
        })
    }.asImageBitmap()
    private val glb: File by lazy { folder.newFile("solid_1521459070_1.glb").apply { writeBytes(SmallGlb.bytes()) } }

    private fun text(id: Int) = rule.activity.getString(id)
    private fun shoot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, "object-$name"))

    private fun page(made: Boolean, view: MainView = MainView.NODES, zoom: DefaultZoom = DefaultZoom.NORMAL) {
        if (made) state = state.copy(previews = mapOf("output" to ("p" to 1f)), rendered = mapOf("output" to "p"), videos = mapOf("output" to glb.path))
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides picker) { NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CanvasScreen(
                        state = state, types = NODE_TYPES,
                        status = if (made) mapOf("object" to NodeStatus(detail = "seed 1521459070")) else emptyMap(),
                        busy = false, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                        imageFor = { still.takeIf { made } }, onRun = {}, onBack = {}, mainView = view, modelLabel = "TRELLIS.2",
                        nodesVertical = true, zoom = zoom, onZoom = {}, runLog = RunLogState(),
                    )
                }
            } }
        }
        rule.waitForIdle()
    }

    /** ⭐ GitHub #262: the back filled, the other two open, at both widths. */
    private fun sides(name: String) {
        state = state.addReference("object", "content://back", NODE_TYPES, "back")
        page(made = true)
        // ⚠ To the line under the boxes: to their title alone, the narrow picture ended in the middle of them.
        rule.onNode(androidx.compose.ui.test.hasText(text(R.string.object_sides_time)), useUnmergedTree = true).performScrollTo()
        rule.waitForIdle()
        assertTrue("each side named", listOf(R.string.object_side_left, R.string.object_side_right, R.string.object_side_back).all { says(it) })
        shoot(name)
    }

    @Test
    fun theOtherSides() = sides("sides")

    /** ⭐ A tap on the box "Right" puts the picked picture on the right side, and on no other. */
    @Test
    fun aTapOnASideFillsThatSide() {
        val photo = folder.newFile("right.png").apply { outputStream().use { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        picks = android.net.Uri.fromFile(photo)
        page(made = false)
        val box = text(R.string.inspector_cd_choose_tile).format(text(R.string.object_side_right))
        rule.onNode(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasContentDescription(box)), useUnmergedTree = true).performScrollTo().performClick()
        // ⚠ The picture lands through the main looper, which waitUntil does not run.
        for (i in 0 until 300) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (state.workflow.graph.byId.getValue("object").inputs.keys.size > 1) break
            Thread.sleep(10)
        }
        assertEquals(setOf("image", "right"), state.workflow.graph.byId.getValue("object").inputs.keys)
        assertTrue(state.workflow.graph.byId.getValue("right").params["uri"].orEmpty().isNotBlank())
    }

    /** What the picture picker hands back here; null: no picker is asked for. */
    private var picks: android.net.Uri? = null
    private val picker = object : androidx.activity.result.ActivityResultRegistryOwner {
        override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) {
                when (contract) {
                    is androidx.activity.result.contract.ActivityResultContracts.RequestPermission -> dispatchResult(requestCode, true)
                    is androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult ->
                        dispatchResult(requestCode, androidx.activity.result.ActivityResult(android.app.Activity.RESULT_OK, android.content.Intent().setData(picks)))
                    else -> dispatchResult(requestCode, picks)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun theOtherSidesNarrow() = sides("sides-w320")

    @Test
    fun thePageBeforeARun() {
        page(made = false)
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("TRELLIS.2"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("no switch where nothing can repaint", !says(R.string.knob_repaint_object))
        assertTrue("the fold has the details", says(R.string.post_processing))
        shoot("page-empty")
    }

    private fun withRepaint(block: () -> Unit) {
        com.abrah.nightmare.DeviceProbe.measuredForTest(com.abrah.nightmare.DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_500_000_000L))
        ObjectBrush.inBuild = true
        com.abrah.nightmare.Prefs.setPostOpen(rule.activity, true)
        try { block() } finally { com.abrah.nightmare.Prefs.setPostOpen(rule.activity, false); ObjectBrush.inBuild = ObjectBrush.asBuilt; com.abrah.nightmare.DeviceProbe.measuredForTest(null) }
    }

    private fun says(id: Int, within: Boolean = false) = rule.onAllNodes(androidx.compose.ui.test.hasText(text(id), substring = within), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** ⭐ The switch in the Output's Post-processing, alone there, and the seed as the image models have it: closed, and random. */
    @Test
    fun thePageOffersTheRepainting() = withRepaint {
        page(made = false)
        assertTrue(says(R.string.post_processing) && says(R.string.knob_repaint_object)); assertTrue("in the closed fold's line", says(R.string.inspector_seed_random, within = true))
        assertTrue("nothing of a picture's", !says(R.string.post_upscale_title) && !says(R.string.post_colour_title) && !says(R.string.post_adjust_title))
        shoot("page-repaint")
    }

    /** ⭐ Closed, the fold names it while it is on, as with the picture steps. */
    @Test
    fun theClosedFoldSaysThatItRepaints() = withRepaint {
        com.abrah.nightmare.Prefs.setPostOpen(rule.activity, false)
        state = state.setParam("output", ObjectNode.REPAINT, "true")
        page(made = false)
        assertTrue(says(R.string.post_processing) && says(R.string.knob_repaint_object, within = true))
        shoot("page-repaint-closed")
    }

    @Test
    fun theRepaintingBesideAMadeObject() = withRepaint {
        page(made = true)
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("2 triangles"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        shoot("page-repaint-made")
    }

    @Test
    fun theRepaintingInTwoColumns() = withRepaint { page(made = true, zoom = DefaultZoom.TWO50); shoot("page-repaint-two-columns") }

    @Test
    fun theObjectOnItsOutput() {
        page(made = true)
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("2 triangles"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("object-on-page").assertExists()
        rule.onNodeWithContentDescription(text(R.string.picture_cd_save_object)).assertExists()
        assertEquals("no upscale and no flow takes it", 0, rule.onAllNodes(hasContentDescription(text(R.string.picture_cd_send_to_flow))).fetchSemanticsNodes().size)
        shoot("page-made")
        rule.onNodeWithTag("object-on-page").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("p", state.viewing)
    }

    /** ⭐ Steps, triangles and seed: one fold, closed at first, its second line says what is set; open, the three stand in that order. */
    @Test
    fun theOneFold() {
        page(made = false)
        assertTrue(says(R.string.object_fold))
        val line = listOf(rule.activity.getString(R.string.sampling_steps_value, 12), rule.activity.getString(R.string.object_triangles, "150,000"), text(R.string.inspector_seed_random)).joinToString(" · ")
        rule.onNode(androidx.compose.ui.test.hasText(line), useUnmergedTree = true).assertExists()
        assertTrue("closed at first", rule.onAllNodes(androidx.compose.ui.test.hasText("Steps   12"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNode(androidx.compose.ui.test.hasText(text(R.string.object_fold)), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        try {
            for (t in listOf("Steps   12", "Triangles   150,000")) rule.onNode(androidx.compose.ui.test.hasText(t), useUnmergedTree = true).assertExists()
            shoot("page-fold-open")
        } finally {
            com.abrah.nightmare.Prefs.setObjectOpen(rule.activity, false)
        }
    }

    /** ⭐ The image models' fold left open does not open this one, and a flow from a file with 60 steps shows the 50 that run. */
    @Test
    fun theFoldIsItsOwn() {
        com.abrah.nightmare.Prefs.setSamplingOpen(rule.activity, true)
        try {
            state = state.setParam("object", "steps", "60")
            page(made = false)
            assertTrue("closed", rule.onAllNodes(androidx.compose.ui.test.hasText("Steps   50"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            rule.onNode(androidx.compose.ui.test.hasText(text(R.string.object_fold)), useUnmergedTree = true).performClick()
            rule.waitForIdle()
            rule.onNode(androidx.compose.ui.test.hasText("Steps   50"), useUnmergedTree = true).assertExists()
            assertTrue("the other one is left as it was", com.abrah.nightmare.Prefs.samplingOpen)
        } finally {
            com.abrah.nightmare.Prefs.setSamplingOpen(rule.activity, false); com.abrah.nightmare.Prefs.setObjectOpen(rule.activity, false)
        }
    }

    /** ⚠ The seed's buttons keep their size beside a long count of triangles: they go under it. */
    private fun narrow(name: String) {
        page(made = true)
        val copy = hasContentDescription(text(R.string.inspector_cd_copy_seed))
        // ⚠ The page's list makes only what is seen: the Output is under the edge here.
        rule.waitUntil(5_000) {
            runCatching { rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0].performScrollToNode(copy) }
            rule.onAllNodes(copy, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(copy).performScrollTo()
        rule.waitForIdle()
        shoot(name)
        val b = rule.onNode(copy).fetchSemanticsNode().boundsInRoot
        val whole = with(rule.density) { 36.dp.toPx() } - 1f
        assertTrue("$b", b.width >= whole && b.right <= rule.onRoot().fetchSemanticsNode().boundsInRoot.right)
        val seed = rule.onNode(androidx.compose.ui.test.hasText("1521459070"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("the seed can be read: $seed", seed.width > with(rule.density) { 100.dp.toPx() })
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun aNarrowPhoneWithLargeLetters() = narrow("page-narrow")

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun aNarrowPhoneWithLargeLettersInRussian() = narrow("page-narrow-ru")

    @Test
    fun twoColumns() { page(made = true, zoom = DefaultZoom.TWO50); shoot("page-two-columns") }

    @Test
    fun theGraph() { page(made = true, view = MainView.GRAPH); shoot("graph") }
}
