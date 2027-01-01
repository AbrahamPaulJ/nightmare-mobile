package com.abrah.nightmare.three

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.goldenPath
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

/** ⭐ A 3D object in full screen. ⚠ Apart from [ObjectScreensTest]: a class's first test alone has time for a cold screen ([FastIdle]). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class ObjectViewerTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val folder = TemporaryFolder()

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

    private fun viewer(at: Int, count: Int = 2, label: String = "") {
        val items = List(count) { Result(batchLabel = label, id = "r$it", savedAt = 0L, seed = "1521459070", model = "TRELLIS.2", prompt = null, width = 768, height = 768, videoPath = glb.path, triangles = 139_212) }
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

    /** ⚠ Both arrows whole, on the screen and not under Back or the eye, whatever stands between them: nothing else turns the page on an object. */
    private fun longLabel(name: String) {
        viewer(9, count = 12, label = "seed 1521459070, Repaint with Klein 4B on")
        rule.waitUntil(5_000) { rule.onAllNodes(hasContentDescription(text(R.string.cd_result_forward))).fetchSemanticsNodes().isNotEmpty() }
        shoot(name)
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val whole = with(rule.density) { 48.dp.toPx() } - 1f
        val arrows = listOf(R.string.cd_result_back, R.string.cd_result_forward).map { rule.onNodeWithContentDescription(text(it)).fetchSemanticsNode().boundsInRoot }
        val corner = rule.onNodeWithContentDescription(text(R.string.mb_back)).fetchSemanticsNode().boundsInRoot
        for (a in arrows) {
            assertTrue("$a", a.width >= whole && a.height >= whole && a.left >= screen.left && a.right <= screen.right)
            assertTrue("$a lies on $corner", !a.overlaps(corner))
        }
        rule.onNodeWithContentDescription(text(R.string.cd_result_forward)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("11 / 12", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun aLongLabelLeavesTheArrows() = longLabel("viewer-narrow")

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun aLongLabelLeavesTheArrowsInRussian() = longLabel("viewer-narrow-ru")

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi", fontScale = 2f)
    fun aLongLabelLeavesTheArrowsSideways() = longLabel("viewer-narrow-sideways")
}
