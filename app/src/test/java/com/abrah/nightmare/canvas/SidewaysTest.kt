package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.LibraryTab
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultViewer
import com.abrah.nightmare.ui.WorkflowsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ A phone held sideways (Abraham, 2026-12-29: "we shouldnt obstruct the frame"): nothing lies on the picture, every action is there
 * at its full size, and a page's heads share one line. ⚠ Robolectric has no camera hole or bars: they are handed to the window here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w891dp-h411dp-land-mdpi")
class SidewaysTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = rule.activity.getString(id)

    private fun show(body: @Composable () -> Unit) = rule.setContent { NightmareTheme(darkTheme = true) { body() } }

    /** The camera hole on one side, the navigation bar on the other or at the foot. */
    private fun insets(cutLeft: Int, cutRight: Int, nav: Insets) {
        rule.waitForIdle()
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                rule.activity.window.decorView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(cutLeft, 0, cutRight, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), nav).build(),
            )
        }
        rule.waitForIdle()
    }

    private fun viewer(w: Int, h: Int) = show {
        val pic = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(PINK) }.asImageBitmap()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ResultViewer(
                items = List(9) { Result(id = "r$it", savedAt = 0L, seed = "893515264", model = "m", prompt = "p", width = w, height = h) },
                startIndex = 4, imageFor = { pic }, detailsFor = { emptyList() }, onDismiss = {}, onOpenFlow = {}, onDelete = {},
                onToggleFavourite = {}, onSendTo = {}, onUpscale = { _, _, _ -> }, onEditFace = { _, _ -> },
            )
        }
    }

    /** Where the picture's own colour is on the screen. */
    private fun picture(): Rect {
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val at = px.indices.filter { px[it] == PINK }
        assertTrue("no picture drawn", at.isNotEmpty())
        return Rect(at.minOf { it % b.width }.toFloat(), at.minOf { it / b.width }.toFloat(), at.maxOf { it % b.width } + 1f, at.maxOf { it / b.width } + 1f)
    }

    private fun clearOfThePicture(cutLeft: Int, cutRight: Int, nav: Insets) {
        insets(cutLeft, cutRight, nav)
        val pic = picture()
        val screen = rule.activity.window.decorView.let { Rect(0f, 0f, it.width.toFloat(), it.height.toFloat()) }
        val grid = rule.onNodeWithTag("viewer-actions").fetchSemanticsNode().boundsInRoot
        val pills = rule.onNodeWithText("893515264", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue("actions $grid on the picture $pic", grid.left >= pic.right)
        assertTrue("information $pills on the picture $pic", pills.right <= pic.left)
        assertTrue("actions $grid under the camera or the bar", grid.right <= screen.right - maxOf(cutRight, nav.right) && grid.bottom <= screen.bottom - nav.bottom)
        assertTrue("information $pills under the camera or the bar", pills.left >= maxOf(cutLeft, nav.left))
        val cells = rule.onNodeWithTag("viewer-actions").onChildren().fetchSemanticsNodes()
        assertTrue("${cells.size} actions", cells.size >= 6)
        cells.forEach { assertTrue("${it.boundsInRoot} is cut off", it.boundsInRoot.width >= 48f && it.boundsInRoot.height >= 48f) }
        assertTrue("the picture is a stamp: $pic", pic.height > screen.height * 0.6f || pic.width > screen.width * 0.4f)
    }

    @Test fun cameraLeft() { viewer(1024, 1024); clearOfThePicture(36, 0, Insets.of(0, 0, 0, 24)) }

    @Test fun cameraRight() { viewer(1280, 720); clearOfThePicture(0, 36, Insets.of(0, 0, 0, 24)) }

    @Test fun threeButtonsAtTheSide() { viewer(1512, 648); clearOfThePicture(36, 0, Insets.of(0, 0, 48, 0)) }

    @Test @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun aSmallPhone() { viewer(1280, 720); clearOfThePicture(36, 0, Insets.of(0, 0, 0, 24)) }

    @Test @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun aSmallPhoneWithButtonsAtTheSide() { viewer(1024, 1024); clearOfThePicture(0, 36, Insets.of(48, 0, 0, 0)) }

    /** ⭐ The eye takes both columns away and gives the picture their room. */
    @Test
    fun theEyeGivesThePictureTheScreen() {
        viewer(1512, 648)
        rule.waitForIdle()
        val before = picture()
        rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("viewer-actions").assertDoesNotExist()
        assertTrue("$before to ${picture()}", picture().width > before.width * 1.2f)
    }

    private fun flows() = show {
        LibraryScreen(tab = LibraryTab.FLOWS, onTab = {}, showTabs = false, models = {}, flows = {
            WorkflowsScreen(recipes = RECIPES.take(3), saved = emptyList(), error = null, onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {})
        })
    }

    private fun top(id: Int) = rule.onNodeWithText(text(id)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y

    /** ⭐ The way to Models, the pages and nothing else above the list; ⚠ and still two buttons a finger hits. */
    @Test @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun theHeadsShareOneLine() {
        flows()
        assertEquals(top(R.string.nav_models), top(R.string.flows_recommended), 2f)
        assertTrue(rule.onNodeWithText(text(R.string.nav_models)).fetchSemanticsNode().boundsInRoot.height >= 48f)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-mdpi")
    fun uprightTheyDoNot() {
        flows()
        assertTrue(top(R.string.flows_recommended) - top(R.string.nav_models) > 30f)
    }

    /** ⭐ The Default view of a small phone opens with the prompt in sight, not its node's name twice. */
    @Test @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun thePromptIsInSight() {
        show {
            CanvasScreen(
                version = "", state = CanvasState(defaultWorkflow()).withView(null), types = NODE_TYPES, status = emptyMap(), busy = false,
                image = null, onGesture = {}, onRun = {}, onBack = {}, mainView = MainView.NODES,
            )
        }
        val field = rule.onNodeWithText("a cat on grass", substring = true).assertIsDisplayed().fetchSemanticsNode()
        val run = rule.onNode(hasClickAction() and androidx.compose.ui.test.hasText(text(R.string.run))).fetchSemanticsNode()
        assertTrue("the prompt at ${field.boundsInRoot}, Run at ${run.boundsInRoot}", run.boundsInRoot.top - field.positionInRoot.y > 64f)
    }

    private companion object { const val PINK = 0xFFFF00FF.toInt() }
}
