package com.abrah.nightmare.canvas

import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The before/after line in the FULLSCREEN viewer (a tester, Saved #9529: it was on the output's page and gone once the
 * picture was tapped). ⚠ The point of these: the handle moves the line and nothing else, and pinch, pan, the swipe
 * between pictures and the tap that closes are what they were.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class ViewerCompareTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private var closed = 0
    private var page = 0

    private fun solid(color: Int, w: Int, h: Int): ImageBitmap {
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        for (x in w / 2 - 4 until w / 2 + 4) for (y in h / 2 - 4 until h / 2 + 4) b.setPixel(x, y, android.graphics.Color.WHITE)
        return b.asImageBitmap()
    }

    private fun show(w: Int = 64, h: Int = 64, pages: Boolean = false) {
        val after = solid(android.graphics.Color.rgb(40, 160, 90), w, h)
        val before = solid(android.graphics.Color.rgb(40, 90, 200), w, h)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface {
                    Box(Modifier.testTag("viewer")) {
                        FullscreenImage(
                            after,
                            onDismiss = { closed++ },
                            onSave = {},
                            pages = if (pages) listOf(solid(android.graphics.Color.RED, w, h), after) else emptyList(),
                            pageIndex = if (pages) 1 else 0,
                            onPage = { page = it },
                            compare = CompareWith(before, CropRect(0f, 0f, 1f, 1f)),
                            comparePage = if (pages) 1 else 0,
                        )
                    }
                }
            }
        }
    }

    private val handleName get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        .getString(com.abrah.nightmare.R.string.compare_handle_cd)

    private fun handle() = rule.onNodeWithContentDescription(handleName)

    private fun state() = handle().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun percent(n: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        .getString(com.abrah.nightmare.R.string.compare_handle_state, n)

    private fun handleX() = handle().fetchSemanticsNode().boundsInRoot.center.x

    /** A drag that starts on the handle, [dx] px. */
    private fun dragHandle(dx: Float) {
        val at = handle().fetchSemanticsNode().boundsInRoot.center
        rule.onNodeWithTag("viewer").performTouchInput {
            down(at)
            repeat(10) { moveBy(Offset(dx / 10f, 0f)) }
            up()
        }
        rule.waitForIdle()
    }

    private fun pinchIn() {
        rule.onNodeWithTag("viewer").performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f))
        }
        rule.waitForIdle()
    }

    /** ⭐ Full screen the same: another look's line moves too, a hold asks and moves nothing. */
    @Test
    fun onEveryLookTheLineMovesAndAHoldAsks() {
        val after = solid(android.graphics.Color.GREEN, 64, 64)
        val befores = listOf(solid(android.graphics.Color.BLUE, 64, 64), solid(android.graphics.Color.RED, 64, 64))
        var at by androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface { Box(Modifier.testTag("viewer")) { FullscreenImage(after, onDismiss = { closed++ }, onSave = {}, compare = CompareWith(befores[at], CropRect(0f, 0f, 1f, 1f), choice = true)) } }
            }
        }
        val previous = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.abrah.nightmare.R.string.compare_with_previous)
        for (i in listOf(0, 1, 0)) {
            at = i
            rule.waitForIdle()
            assertEquals(percent(0), state())
            dragHandle(rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x - handleX())
            assertEquals("look $i", percent(50), state())
        }
        val hold = handle().fetchSemanticsNode().boundsInRoot.center
        rule.onNodeWithTag("viewer").performTouchInput { down(hold); advanceEventTime(1000); move(); up() }
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasText(previous)).assertExists()
        assertEquals("the line stays", percent(50), state())
        assertEquals(0, closed)
    }

    /** ⚠ Turned with a zoomed picture, its place belonged to the other shape and it could be off the screen: it starts whole again. */
    @Test
    fun aZoomedSinglePictureIsWholeAgainAfterATurn() {
        val green = android.graphics.Color.GREEN
        val pic = solid(green, 64, 64)
        var wide by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Box(Modifier.testTag("viewer").size(if (wide) 320.dp else 160.dp, if (wide) 160.dp else 320.dp)) { FullscreenImage(pic, onDismiss = { closed++ }, chromeless = true) }
            }
        }
        // Where the picture is drawn, as part of the viewer: its green, in 20 steps across and down.
        fun seen(): List<Boolean> {
            rule.waitForIdle()
            val b = rule.onNodeWithTag("viewer").captureToImage().asAndroidBitmap()
            return (0 until 20).flatMap { y -> (0 until 20).map { x -> b.getPixel((x * 2 + 1) * b.width / 40, (y * 2 + 1) * b.height / 40) == green } }
        }
        wide = true
        val whole = seen()
        assertTrue("control: some of it green, not all", whole.any { it } && whole.any { !it })
        wide = false
        rule.waitForIdle()
        rule.onNodeWithTag("viewer").performTouchInput { pinch(center - Offset(20f, 0f), center - Offset(140f, 0f), center + Offset(20f, 0f), center + Offset(140f, 0f)) }
        rule.onNodeWithTag("viewer").performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 30f)) }; up() }
        assertTrue("control: zoomed", seen().count { it } > whole.count { it })
        wide = true
        assertEquals(whole, seen())
        assertEquals(0, closed)
    }

    /** ⚠ The line is kept in screen pixels: turned, it goes back to its rest, as when the viewer opens. */
    @Test
    fun theLineRestsAgainAfterATurn() {
        val after = solid(android.graphics.Color.GREEN, 64, 64)
        val before = solid(android.graphics.Color.BLUE, 64, 64)
        var conf by androidx.compose.runtime.mutableStateOf<android.content.res.Configuration?>(null)
        rule.setContent {
            val now = androidx.compose.ui.platform.LocalConfiguration.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides (conf ?: now)) {
                NightmareTheme(darkTheme = true) { Surface { Box(Modifier.testTag("viewer")) { FullscreenImage(after, onDismiss = { closed++ }, onSave = {}, compare = CompareWith(before, CropRect(0f, 0f, 1f, 1f))) } } }
            }
        }
        rule.waitForIdle()
        assertEquals(percent(0), state())
        dragHandle(rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x - handleX())
        assertEquals(percent(50), state())
        conf = android.content.res.Configuration(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.configuration)
            .apply { orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE }
        rule.waitForIdle()
        assertEquals(percent(0), state())
    }

    @Test
    fun theHandleDividesATallPicture() {
        show(w = 36, h = 96)
        assertEquals("at rest the output shows whole", percent(0), state())
        // From its rest right of the narrow picture to the picture's middle, which is the screen's.
        dragHandle(rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x - handleX())
        assertEquals(percent(50), state())
        rule.onRoot().captureRoboImage(goldenPath(this, "viewer-compare-tall"))
    }

    @Test
    fun aWidePictureAtRestHasNoLineOnIt() {
        show(w = 96, h = 54)
        rule.onRoot().captureRoboImage(goldenPath(this, "viewer-compare-wide-rest"))
    }

    @Test
    fun aSquarePictureHalfAndHalf() {
        show()
        dragHandle(rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x - handleX())
        rule.onRoot().captureRoboImage(goldenPath(this, "viewer-compare-square"))
    }

    /** ⭐ At any zoom the picture stops above the slider's frame (the user, 2026-12-22). */
    @Test
    fun zoomedInThePictureStopsAboveTheStrip() {
        show(w = 36, h = 96)
        repeat(2) { pinchIn() }
        dragHandle(-300f)
        rule.onRoot().captureRoboImage(goldenPath(this, "viewer-compare-zoomed"))
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun inLandscapeThePictureStopsAboveTheStripToo() {
        show(w = 96, h = 54)
        dragHandle(rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x - handleX())
        rule.onRoot().captureRoboImage(goldenPath(this, "viewer-compare-landscape"))
    }

    /** ⭐ The bottom frame is the slider's alone: a finger beside the strip pans nothing and closes nothing. */
    @Test
    fun theBottomFrameTakesOnlyTheSlider() {
        show()
        pinchIn()
        dragHandle(-200f)
        val split = state()
        rule.onNodeWithTag("viewer").performTouchInput {
            down(Offset(20f, height - 30f))
            repeat(10) { moveBy(Offset(12f, -2f)) }
            up()
        }
        rule.waitForIdle()
        assertEquals("the picture did not pan", split, state())
        // A tap on the strip away from the handle brings the line there.
        val y = handle().fetchSemanticsNode().boundsInRoot.center.y
        rule.onNodeWithTag("viewer").performTouchInput { down(Offset(width * 0.25f, y)); up() }
        rule.waitForIdle()
        assertEquals(rule.onRoot().fetchSemanticsNode().boundsInRoot.width * 0.25f, handleX(), 2f)
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(0, closed)
    }

    private fun tap(x: Float, y: Float = 0.5f) {
        rule.onNodeWithTag("viewer").performTouchInput { down(Offset(width * x, height * y)); up() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    /** ⭐ The user, 2026-12-28: a tap at the side goes to the node's picture before or after, as in Results. */
    @Test
    fun aTapAtTheSideGoesToThePictureBeforeOrAfter() {
        show(pages = true)
        assertEquals(1, page)
        tap(0.1f)
        assertEquals("the one before, and the buttons follow it", 0, page)
        tap(0.1f)
        assertEquals("nothing before the first", 0, page)
        tap(0.9f)
        assertEquals("the one after", 1, page)
        tap(0.9f)
        assertEquals("nothing after the last", 1, page)
        assertEquals("a side tap never closes", 0, closed)
        tap(0.5f)
        assertEquals("the middle does", 1, closed)
        assertEquals(1, page)
    }

    @Test
    fun zoomedInATapAtTheSideStays() {
        show(pages = true)
        pinchIn()
        tap(0.1f)
        assertEquals(1, page)
        assertEquals(0, closed)
    }

    @Test
    fun withOnePictureTheSideClosesToo() {
        show()
        tap(0.1f)
        assertEquals(1, closed)
    }

    /** ⚠ The bottom frame is the slider's: a tap there, beside the strip or on it, brings no other picture. */
    @Test
    fun aTapInTheSlidersFrameBringsNoOtherPicture() {
        show(pages = true)
        val strip = handle().fetchSemanticsNode().boundsInRoot
        val h = rule.onRoot().fetchSemanticsNode().boundsInRoot.height
        tap(0.1f, strip.center.y / h)
        assertEquals("on the strip", 1, page)
        tap(0.1f, (h - 4f) / h)
        assertEquals("under it", 1, page)
        assertEquals(0, closed)
    }

    private fun swipe(from: Offset, by: Offset, steps: Int = 12) {
        rule.onNodeWithTag("viewer").performTouchInput {
            down(from)
            repeat(steps) { moveBy(by / steps.toFloat(), delayMillis = 30) }
            up()
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    /** ⭐ Swipe down from above the picture closes (the user, 2026-12-22); from the picture, short, or up it does not. */
    @Test
    fun aSwipeDownFromAboveThePictureCloses() {
        show()
        val x = rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        swipe(Offset(x, 640f), Offset(0f, 400f))
        assertEquals("from the picture: nothing", 0, closed)
        swipe(Offset(x, 10f), Offset(0f, 400f))
        assertEquals("from the system's own edge: nothing", 0, closed)
        swipe(Offset(x, 240f), Offset(0f, 90f))
        assertEquals("a short one springs back", 0, closed)
        swipe(Offset(x, 240f), Offset(20f, 400f))
        assertEquals(1, closed)
    }

    /** ⚠ A portrait leaves nothing above it, so the buttons' band counts, a button under the finger included. */
    @Test
    fun onATallPictureTheButtonsBandCounts() {
        show(w = 36, h = 96)
        swipe(Offset(rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x, 110f), Offset(0f, 400f))
        assertEquals(1, closed)
    }

    @Test
    fun zoomedInASwipeDownPans() {
        show()
        pinchIn()
        swipe(Offset(320f, 200f), Offset(0f, 400f))
        assertEquals(0, closed)
    }

    @Test
    fun aSwipeSidewaysFromTheTopStillTurnsThePage() {
        show(pages = true)
        page = 1
        swipe(Offset(100f, 240f), Offset(450f, 60f))
        assertEquals("the page turned", 0, page)
        assertEquals(0, closed)
    }

    @Test
    fun zoomedInTheLineStillMovesAndThePictureStillPans() {
        show()
        pinchIn()
        assertEquals("zooming alone shows nothing of the input", percent(0), state())
        dragHandle(-150f)
        val split = state()
        val x = handleX()
        assertTrue("the line moved: $split", split != percent(0))
        // A drag off the handle pans the picture under the line, which stays where it is on the screen.
        rule.onNodeWithTag("viewer").performTouchInput {
            down(Offset(center.x - 100f, center.y + 200f))
            repeat(10) { moveBy(Offset(6f, 0f)) }
            up()
        }
        rule.waitForIdle()
        assertEquals("the line stays on the screen", x, handleX(), 1f)
        assertTrue("the picture moved under it: $split", state() != split)
        assertEquals("nothing closed the viewer", 0, closed)
    }

    @Test
    fun theHandleNeitherSwipesThePageNorClosesTheViewer() {
        show(pages = true)
        page = 1
        dragHandle(200f)
        dragHandle(-200f)
        assertTrue("the line moved", state() != percent(0))
        assertEquals("still on the output's page", 1, page)
        handle().performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(0, closed)
        // On the picture the swipe is still the pager's.
        rule.onNodeWithTag("viewer").performTouchInput {
            down(Offset(width * 0.2f, height * 0.3f))
            repeat(10) { moveBy(Offset(width * 0.07f, 0f)) }
            up()
        }
        rule.waitForIdle()
        assertEquals("a swipe elsewhere turns the page", 0, page)
    }

    @Test
    fun aTapOnThePictureStillCloses() {
        show()
        rule.onNodeWithTag("viewer").performTouchInput { down(center - Offset(60f, 0f)); up() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(1, closed)
    }
}
