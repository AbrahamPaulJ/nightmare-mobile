package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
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

    /** A pink picture with its page's number as the colour of its middle ([pageShown]). */
    private fun marked(w: Int, h: Int, n: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(PINK)
        Canvas(this).drawRect(w / 2f - 60, h / 2f - 60, w / 2f + 60, h / 2f + 60, android.graphics.Paint().apply { color = android.graphics.Color.rgb(0, 20 * n + 20, 0) })
    }.asImageBitmap()

    private fun pageShown(): Int {
        val at = picture().center
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        return (android.graphics.Color.green(b.getPixel(at.x.toInt(), at.y.toInt())) - 10) / 20
    }

    private fun viewer(w: Int, h: Int, pages: Int = 9) = show {
        val pics = List(9) { marked(w, h, it) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ResultViewer(
                items = List(pages) { Result(id = "r$it", savedAt = 0L, seed = "893515264", model = "m", prompt = "p", width = w, height = h) },
                startIndex = pages / 2, imageFor = { pics[it.drop(1).toInt()] }, detailsFor = { emptyList() }, onDismiss = { closed++ }, onOpenFlow = {}, onDelete = {},
                onToggleFavourite = {}, onSendTo = {}, onUpscale = { _, _, _, _ -> }, onEditFace = { _, _ -> true },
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

    /** ⭐ No name in Edit face's dropdowns is broken inside a word, in the language with the longest. */
    @Test @Config(qualifiers = "ru-w640dp-h360dp-land-mdpi")
    fun theFaceEditorInRussian() {
        show { FaceEditSheet(marked(768, 1024, 3), mapOf("lip_open_ratio" to "0.6"), onDone = {}, onCancel = {}) }
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "face-edit-sideways-ru"))
    }

    /** ⚠ Edit face had no room for its picture sideways: the rows and buttons took the whole height. */
    @Test @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun theFaceEditorKeepsItsPicture() {
        show { FaceEditSheet(marked(768, 1024, 3), mapOf("mouth_smile" to "0.6"), onDone = {}, onCancel = {}) }
        rule.waitForIdle()
        val pic = rule.onNodeWithTag("face-picture").fetchSemanticsNode().boundsInWindow
        assertTrue("the picture at $pic", pic.height >= 240f && pic.width >= 240f)
        val slider = rule.onNodeWithText(text(R.string.face_edit_group_mouth)).fetchSemanticsNode().boundsInWindow
        assertTrue("$slider beside $pic", slider.left >= pic.right)
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "face-edit-sideways"))
        // The buttons are a scroll away, and the picture stays.
        rule.onNodeWithText(text(R.string.face_edit_done)).performScrollTo().assertIsDisplayed()
        assertEquals(pic.top, rule.onNodeWithTag("face-picture").fetchSemanticsNode().boundsInWindow.top, 2f)
    }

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

    private var tab by androidx.compose.runtime.mutableStateOf(LibraryTab.FLOWS)

    private fun flows() = show {
        LibraryScreen(tab = tab, onTab = { tab = it }, showTabs = false, models = {}, flows = {
            WorkflowsScreen(recipes = RECIPES.take(3), saved = emptyList(), error = null, onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {})
        })
    }

    private fun top(id: Int) = rule.onNodeWithText(text(id)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y

    /** ⭐ The way to Models, the pages and nothing else above the list; ⚠ and still two buttons a finger hits. */
    @Test @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun theHeadsShareOneLine() {
        flows()
        assertEquals(top(R.string.nav_models), top(R.string.flows_recommended), 2f)
        // ⭐ The card is drawn 40dp high (the user, 2026-12-30) and a finger still has 48: a tap 3dp over it and one 3dp under it open Models.
        val card = rule.onNodeWithText(text(R.string.nav_models)).fetchSemanticsNode().boundsInRoot
        assertTrue("the card at $card", card.height >= 40f)
        for (y in listOf(card.top - 3f, card.bottom + 3f)) {
            rule.runOnIdle { tab = LibraryTab.FLOWS }
            rule.waitForIdle()
            rule.onRoot().performTouchInput { click(Offset(card.center.x, y)) }
            rule.waitForIdle()
            assertEquals("a tap at $y beside $card", LibraryTab.MODELS, tab)
        }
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
                state = CanvasState(defaultWorkflow()).withView(null), types = NODE_TYPES, status = emptyMap(), busy = false,
                image = null, onGesture = {}, onRun = {}, onBack = {}, mainView = MainView.NODES,
            )
        }
        val field = rule.onNodeWithText("a cat on grass", substring = true).assertIsDisplayed().fetchSemanticsNode()
        val run = rule.onNode(hasClickAction() and androidx.compose.ui.test.hasText(text(R.string.run))).fetchSemanticsNode()
        assertTrue("the prompt at ${field.boundsInRoot}, Run at ${run.boundsInRoot}", run.boundsInRoot.top - field.positionInRoot.y > 64f)
    }

    private var closed = 0

    /** The canvas's own viewer, two pictures of one node. */
    private fun canvasViewer(many: Boolean = true) = show {
        val pics = List(3) { marked(1512, 648, it) }
        FullscreenImage(pics[1], onDismiss = { closed++ }, onSave = {}, onShare = {}, seed = "893515264", pages = if (many) pics else emptyList(), pageIndex = if (many) 1 else 0)
    }

    private fun touch(block: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) {
        rule.onRoot().performTouchInput(block)
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun zoomOut(at: Offset) = touch { doubleClick(at) }

    /**
     * ⭐ Every gesture of a viewer from [at], where nothing is drawn: a pinch zooms and a double tap ends it, a swipe
     * turns the page and so does a tap (at 1x the two edges are the pages').
     */
    private fun answers(where: String, at: Offset) {
        val rest = picture()
        touch { pinch(at - Offset(0f, 8f), at - Offset(0f, 30f), at + Offset(0f, 8f), at + Offset(0f, 30f)) }
        assertTrue("$where: a pinch at $at", picture() != rest)
        zoomOut(at)
        val was = pageShown()
        val left = at.x < 445f
        touch { swipe(at, at + Offset(if (left) 400f else -400f, 0f), 120) }
        val turned = pageShown()
        assertEquals("$where: a swipe from $at", was + (if (left) -1 else 1), turned)
        touch { swipe(Offset(445f, 200f), Offset(if (left) 45f else 845f, 200f), 120) }
        assertEquals("$where: and back again", was, pageShown())
        touch { click(at) }
        assertEquals("$where: a tap at $at", was + (if (left) -1 else 1), pageShown())
        touch { click(Offset(if (left) 700f else 190f, 200f)) }
        assertEquals("$where: and back by a tap", was, pageShown())
        assertEquals("$where: nothing closed it", 0, closed)
    }

    private fun everywhere() {
        rule.waitForIdle()
        val info = rule.onNodeWithTag("viewer-info").fetchSemanticsNode().boundsInRoot
        val eye = rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).fetchSemanticsNode().boundsInRoot
        val grid = rule.onNodeWithTag("viewer-actions").fetchSemanticsNode().boundsInRoot
        assertTrue("the strip has an empty part: $info, $eye", eye.top - info.bottom > 100f)
        val strip = Offset(info.center.x, (info.bottom + eye.top) / 2f)
        answers("the information's strip", strip)
        answers("above the actions", Offset(grid.center.x, grid.top / 2f + 16f))
        answers("below the actions", Offset(grid.center.x, (grid.bottom + 411f) / 2f))
        // ⭐ …and with the eye pressed the whole of both columns is the picture's.
        rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("viewer-info").assertDoesNotExist()
        answers("hidden, where the pills were", info.center)
        answers("hidden, the strip", strip)
        answers("hidden, where the actions were", grid.center)
    }

    /** ⭐ (the second reader, 2026-12-29) The empty parts of both columns took every touch: no tap, swipe, double tap or pinch there. */
    @Test
    fun theEmptyPartsAnswerInResults() {
        viewer(1512, 648)
        everywhere()
    }

    @Test
    fun theEmptyPartsAnswerOnTheCanvas() {
        canvasViewer()
        everywhere()
    }

    /** ⭐ …and with one picture, where the edges turn nothing: a double tap zooms there, a tap closes. */
    private fun alone() {
        rule.waitForIdle()
        val at = rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).fetchSemanticsNode().boundsInRoot.let { Offset(it.center.x, it.top - 60f) }
        for (hidden in listOf(false, true)) {
            if (hidden) rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).performClick()
            rule.waitForIdle()
            closed = 0
            val rest = picture()
            touch { doubleClick(at) }
            assertTrue("hidden $hidden: a double tap at $at", picture() != rest)
            zoomOut(at)
            assertEquals("hidden $hidden: and back", rest, picture())
            touch { click(at) }
            assertEquals("hidden $hidden: a tap at $at", 1, closed)
        }
    }

    @Test fun oneResultAlone() { viewer(1512, 648, pages = 1); alone() }

    @Test fun oneCanvasPictureAlone() { canvasViewer(many = false); alone() }

    private fun shown(type: Int): Boolean {
        val c = rule.activity.window.insetsController!!
        val asked = c.javaClass.getMethod("getRequestedVisibleTypes").apply { isAccessible = true }.invoke(c) as Int
        return asked and type != 0
    }

    /** ⭐ (the second reader) Turned with a viewer open, the app hid the bar the viewer had just shown: the first Back was spent on it. */
    @Test
    fun turnedWithAViewerOpenTheNavigationBarIsThere() {
        val upright = android.content.res.Configuration(rule.activity.resources.configuration).apply { screenWidthDp = 411; screenHeightDp = 891; orientation = android.content.res.Configuration.ORIENTATION_PORTRAIT }
        val side = android.content.res.Configuration(rule.activity.resources.configuration)
        var conf by androidx.compose.runtime.mutableStateOf(upright)
        var open by androidx.compose.runtime.mutableStateOf(true)
        val nav = android.view.WindowInsets.Type.navigationBars(); val status = android.view.WindowInsets.Type.statusBars()
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides conf) {
                com.abrah.nightmare.ui.SidewaysBars(rule.activity.window, androidx.compose.ui.platform.LocalView.current, com.abrah.nightmare.ui.shortWindow())
                if (open) com.abrah.nightmare.ui.ViewerBarsAway()
            }
        }
        rule.waitForIdle()
        assertTrue("upright, both bars", shown(nav) && shown(status))
        conf = side; rule.waitForIdle()
        assertTrue("sideways in the viewer: Back's bar, no clock", shown(nav) && !shown(status))
        open = false; rule.waitForIdle()
        assertTrue("closed: the app hides it again", !shown(nav) && shown(status))
        open = true; rule.waitForIdle()
        assertTrue("opened sideways", shown(nav) && !shown(status))
        conf = upright; rule.waitForIdle()
        assertTrue("turned upright", shown(nav) && shown(status))
    }

    private companion object { const val PINK = 0xFFFF00FF.toInt() }
}
