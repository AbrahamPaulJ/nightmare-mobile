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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.CanvasScreen
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.NodeStatus
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.canvas.imageTo3dWorkflow
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultViewer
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
    private var closed = 0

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
            NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CanvasScreen(
                        state = state, types = NODE_TYPES,
                        status = if (made) mapOf("object" to NodeStatus(detail = "seed 1521459070")) else emptyMap(),
                        busy = false, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                        imageFor = { still.takeIf { made } }, onRun = {}, onBack = {}, mainView = view, modelLabel = "TRELLIS.2",
                        nodesVertical = true, zoom = zoom, onZoom = {}, runLog = RunLogState(),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun viewer(at: Int) {
        val items = List(2) { Result(id = "r$it", savedAt = 0L, seed = "1521459070", model = "TRELLIS.2", prompt = null, width = 768, height = 768, videoPath = glb.path, triangles = 139_212) }
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    ResultViewer(
                        items = items, startIndex = at, imageFor = { still }, detailsFor = { emptyList() }, onDismiss = { closed++ }, onOpenFlow = {}, onDelete = {},
                        onToggleFavourite = {}, onSendTo = {}, onUpscale = { _, _, _, _ -> }, onEditFace = { _, _ -> true },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun thePageBeforeARun() {
        page(made = false)
        rule.onNodeWithText("TRELLIS.2", useUnmergedTree = true).assertExists()
        shoot("page-empty")
    }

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

    @Test
    fun twoColumns() { page(made = true, zoom = DefaultZoom.TWO50); shoot("page-two-columns") }

    @Test
    fun theGraph() { page(made = true, view = MainView.GRAPH); shoot("graph") }

    @Test
    fun theArrowsTurnThePageAndADragOnTheObjectDoesNot() {
        viewer(0)
        shoot("viewer")
        rule.onNodeWithText("139K triangles").assertExists()
        for (gone in listOf(R.string.results_cd_upscale_picture, R.string.picture_cd_save_frame, R.string.picture_cd_send_to_flow))
            assertEquals(0, rule.onAllNodes(hasContentDescription(text(gone))).fetchSemanticsNodes().size)
        rule.onNodeWithText("1 / 2").assertExists()
        rule.onNodeWithTag("object-page").performTouchInput { swipe(center, center.copy(x = 20f), 200) }
        rule.waitForIdle()
        rule.onNodeWithText("1 / 2").assertExists()
        rule.onNodeWithContentDescription(text(R.string.cd_result_forward)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 / 2").assertExists()
        rule.onNodeWithTag("object-pages").performTouchInput { swipeRight() }
        rule.waitForIdle()
        rule.onNodeWithText("1 / 2").assertExists()
        assertEquals("none of it closed the viewer", 0, closed)
        rule.onNodeWithTag("object-page").performClick()
        rule.waitForIdle()
        assertTrue("a tap closes, as on a picture", closed > 0)
    }

    @Test
    @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun theViewerSideways() { viewer(1); shoot("viewer-sideways") }
}
