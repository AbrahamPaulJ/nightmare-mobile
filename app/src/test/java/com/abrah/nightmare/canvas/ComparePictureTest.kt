package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The output's before/after ([ComparePicture]; the user's mock, 2026-10-25). At rest the handle sits in the room
 * right of the picture and the output (green) shows whole; dragged left, the input (blue, a dot at its centre) shows
 * right of the line.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ComparePictureTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun solid(color: Int, dot: Boolean = false): ImageBitmap {
        val b = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        if (dot) for (x in 28 until 36) for (y in 28 until 36) b.setPixel(x, y, android.graphics.Color.WHITE)
        return b.asImageBitmap()
    }

    private fun show(compare: Boolean = true) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            Surface {
                ComparePicture(
                    after = solid(android.graphics.Color.rgb(40, 160, 90)),
                    with = if (compare) CompareWith(solid(android.graphics.Color.rgb(40, 90, 200), dot = true), CropRect(0f, 0f, 1f, 1f)) else null,
                    contentDescription = "output",
                    box = Modifier.padding(12.dp).heightIn(max = 360.dp),
                    onClick = {},
                )
            }
        }
    }

    @Test
    fun atRestTheOutputShowsWhole() {
        show()
        rule.onRoot().captureRoboImage(goldenPath(this, "compare-rest"))
    }

    /** ⭐ The original: no line, no handle, and the picture exactly where it is with them. */
    @Test
    fun withNothingToCompareThePictureStaysWhereItIs() {
        show(compare = false)
        rule.onNodeWithContentDescription("output").performTouchInput { swipeLeft(startX = right - 2f, endX = centerX) }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "compare-none"))
    }

    @Test
    fun draggedLeftTheInputShowsRightOfTheLine() {
        show()
        rule.onNodeWithContentDescription("output").performTouchInput { swipeLeft(startX = right - 2f, endX = centerX) }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "compare-dragged"))
    }

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun text(id: Int, vararg a: Any) = ctx.getString(id, *a)
    private fun handle() = rule.onNodeWithContentDescription(text(com.abrah.nightmare.R.string.compare_handle_cd))
    private fun state() = handle().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
    private fun drag(dx: Float) {
        handle().performTouchInput { down(center); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(dx / 10f, 0f)) }; up() }
        rule.waitForIdle()
    }

    /** ⭐⭐ The line moves on EVERY look: after a colour, an enlargement, a second change, and after the arrows. */
    @Test
    fun theSliderWorksAfterEveryStep() {
        fun pic(c: Int, n: Int) = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888).also { it.eraseColor(c) }.asImageBitmap()
        val looks = listOf(pic(-0xff0100, 64), pic(-0xffff01, 64), pic(-0x10000, 256), pic(-0x100, 256))
        var at by androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface {
                    ComparePicture(
                        after = looks[at], with = if (at == 0) null else CompareWith(looks[at - 1], CropRect(0f, 0f, 1f, 1f), choice = true),
                        contentDescription = "output", box = Modifier.padding(12.dp).heightIn(max = 360.dp), onClick = {}, frameOf = looks[0],
                    )
                }
            }
        }
        val rest = text(com.abrah.nightmare.R.string.compare_handle_state, 0)
        for (step in listOf(1, 2, 3, 2, 1, 0, 1, 3)) {
            at = step
            rule.waitForIdle()
            if (step == 0) continue
            org.junit.Assert.assertEquals("look $step at rest", rest, state())
            drag(-500f)
            org.junit.Assert.assertNotEquals("look $step dragged", rest, state())
        }
    }

    private var opened = 0

    private fun choices(choice: Boolean) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            Surface {
                ComparePicture(
                    after = solid(android.graphics.Color.rgb(40, 160, 90)),
                    with = CompareWith(solid(android.graphics.Color.rgb(40, 90, 200)), CropRect(0f, 0f, 1f, 1f), choice),
                    contentDescription = "output", box = Modifier.padding(12.dp).heightIn(max = 360.dp), onClick = { opened++ },
                )
            }
        }
    }

    @org.junit.After fun forget() = com.abrah.nightmare.Prefs.setCompareOriginal(ctx, false)

    /** ⭐ Held, the handle asks and the line stays; the answer is remembered. Previous step is the default. */
    @Test
    fun holdingTheHandleAsksWhatToCompareWith() {
        choices(true)
        val previous = text(com.abrah.nightmare.R.string.compare_with_previous)
        drag(-500f)
        rule.onNodeWithText(previous).assertDoesNotExist()
        val was = state()
        handle().performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText(previous).assertIsSelected()
        org.junit.Assert.assertEquals("the line stays", was, state())
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "compare-choice"))
        rule.onNodeWithText(text(com.abrah.nightmare.R.string.compare_with_original)).performClick()
        rule.waitForIdle()
        org.junit.Assert.assertTrue(com.abrah.nightmare.Prefs.compareOriginal)
        rule.onNodeWithText(previous).assertDoesNotExist()
    }

    /** ⭐⭐ The handle over the picture: letting go of a hold is no tap on it (the S25, 2026-12-23: it opened full screen behind the choice). */
    @Test
    fun lettingGoOfAHoldOverThePictureDoesNotOpenIt() {
        choices(true)
        drag(-500f)
        // ⚠ Quite still: one move, and the press is taken before the release.
        handle().performTouchInput { down(center); advanceEventTime(700); up() }
        rule.waitForIdle()
        org.junit.Assert.assertTrue("it asks", asked())
        org.junit.Assert.assertEquals("full screen", 0, opened)
        rule.onNodeWithText(text(com.abrah.nightmare.R.string.compare_with_original)).performClick()
        rule.waitForIdle()
        handle().performTouchInput { down(center); advanceEventTime(60); up() }
        rule.waitForIdle()
        org.junit.Assert.assertEquals("a tap still opens it", 1, opened)
    }

    /** An image to image original against its input: nothing to choose. */
    @Test
    fun againstTheInputPictureThereIsNoChoice() {
        choices(false)
        handle().performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText(text(com.abrah.nightmare.R.string.compare_with_previous)).assertDoesNotExist()
    }

    private fun press(rolls: List<androidx.compose.ui.geometry.Offset>, ms: Long = 600) {
        handle().performTouchInput { down(center); for (r in rolls) { advanceEventTime(ms / rolls.size); moveBy(r) }; advanceEventTime(20); up() }
        rule.waitForIdle()
    }
    private fun asked() = rule.onAllNodesWithText(text(com.abrah.nightmare.R.string.compare_with_previous)).fetchSemanticsNodes().isNotEmpty()

    /** ⭐⭐ A real finger rolls while it holds: past the usual slop it is still a hold, and the line stays. */
    @Test
    fun aHoldThatRollsStillAsks() {
        choices(true)
        val dp = ctx.resources.displayMetrics.density
        val was = state()
        press(listOf(androidx.compose.ui.geometry.Offset(-6 * dp, 2 * dp), androidx.compose.ui.geometry.Offset(-5 * dp, 1 * dp), androidx.compose.ui.geometry.Offset(1 * dp, 0f)))
        org.junit.Assert.assertTrue("asked", asked())
        org.junit.Assert.assertEquals(was, state())
    }

    /** …and a quick pull is a drag: no question, and the line comes along. */
    @Test
    fun aPullFromTheHandleIsADrag() {
        choices(true)
        val dp = ctx.resources.displayMetrics.density
        val was = state()
        press(List(6) { androidx.compose.ui.geometry.Offset(-20 * dp, 0f) }, ms = 200)
        org.junit.Assert.assertFalse("asked", asked())
        org.junit.Assert.assertNotEquals(was, state())
    }

    /** ⭐ Audit A08-10: a frame that hangs off the photo shows the photo at its own scale, in its own part of the output. */
    @Test
    fun aFrameOffThePhotoIsNotStretched() {
        val dst = androidx.compose.ui.unit.IntSize(400, 400)
        fun rect(l: Int, t: Int, r: Int, b: Int) = androidx.compose.ui.unit.IntRect(l, t, r, b)
        org.junit.Assert.assertEquals(
            rect(0, 0, 100, 100) to rect(100, 100, 300, 300), beforePart(CropRect(-0.5f, -0.5f, 2f, 2f), 100, 100, dst))
        org.junit.Assert.assertEquals(
            "inside the photo, as before", rect(25, 25, 75, 75) to rect(0, 0, 400, 400), beforePart(CropRect(0.25f, 0.25f, 0.5f, 0.5f), 100, 100, dst))
        org.junit.Assert.assertNull(beforePart(CropRect(1.2f, 0f, 0.5f, 1f), 100, 100, dst))
    }

    private var page = -1
    private val scroll = androidx.compose.foundation.ScrollState(0)

    /** The picture on a node's page, which a sideways swipe turns; not [paged]: as the top to bottom view has it. */
    private fun onAPage(paged: Boolean = true, w: Int = 64, h: Int = 64) {
        fun pic(c: Int) = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also { it.eraseColor(c) }.asImageBitmap()
        val body = @androidx.compose.runtime.Composable { shown: Boolean ->
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(scroll)) {
                if (shown) ComparePicture(
                    after = pic(android.graphics.Color.rgb(40, 160, 90)),
                    with = CompareWith(pic(android.graphics.Color.rgb(40, 90, 200)), CropRect(0f, 0f, 1f, 1f), choice = true),
                    contentDescription = "output", box = Modifier.padding(12.dp).heightIn(max = 360.dp), onClick = { opened++ },
                )
                androidx.compose.foundation.layout.Spacer(Modifier.height(1400.dp))
            }
        }
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface {
                    if (paged) com.abrah.nightmare.ui.SwipeTabs(listOf("a", "b", "c"), initialPage = 1, onPage = { page = it }) { n -> body(n == 1) } else body(true)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun shown(p: Int) = text(com.abrah.nightmare.R.string.compare_handle_state, p)
    private fun picture() = rule.onNodeWithContentDescription("output").fetchSemanticsNode().boundsInRoot
    private fun circle() = handle().fetchSemanticsNode().boundsInRoot.center
    private fun by(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * rule.density.density, y * rule.density.density)
    private fun toTop() { rule.runOnIdle { scroll.dispatchRawDelta(-10000f) }; rule.waitForIdle() }

    /** A finger's own pace: small moves, a frame apart, and none of it a hold. */
    private fun pull(from: androidx.compose.ui.geometry.Offset, dx: Float, dy: Float = 0f) {
        rule.onRoot().performTouchInput {
            down(from)
            repeat(30) { moveBy(androidx.compose.ui.geometry.Offset(dx / 30f, dy / 30f), 10) }
            up()
        }
        rule.waitForIdle()
    }

    /**
     * ⭐⭐ On a node's page, which a sideways swipe turns (the user, 2026-12-30: the slider and the pages fought): from its circle the
     * slider goes edge to edge; on the rest of the picture a sideways drag still moves it; under the picture it turns the page.
     */
    @Test
    fun theSliderHasTheFingerOnThePictureAndAroundItsHandle() {
        onAPage()
        val picture = picture()
        org.junit.Assert.assertEquals("at rest, at the far right", shown(0), state())
        pull(circle(), -2 * picture.width)
        org.junit.Assert.assertEquals("from the circle to the far left", shown(100), state())
        org.junit.Assert.assertEquals("the page stays", 1, page)
        pull(circle(), 2 * picture.width)
        org.junit.Assert.assertEquals("and back from the left edge", shown(0), state())
        org.junit.Assert.assertEquals(1, page)

        pull(picture.center, 0f, dy = -300f)
        org.junit.Assert.assertTrue("up from the middle scrolls", scroll.value > 0)
        toTop()
        rule.onRoot().performTouchInput { click(picture.center) }
        rule.waitForIdle()
        org.junit.Assert.assertEquals("a tap opens it", 1, opened)
        pull(picture.center, -picture.width / 2f)
        org.junit.Assert.assertNotEquals("sideways from the middle moves the slider", shown(0), state())
        org.junit.Assert.assertEquals("and the page stays", 1, page)
        pull(androidx.compose.ui.geometry.Offset(picture.center.x, picture.bottom + by(0f, 100f).y), -picture.width)
        org.junit.Assert.assertEquals("under the picture it turns the page", 2, page)
    }

    /**
     * ⭐⭐ The strip along the line, where nothing else would take the finger: 40dp right of a tall picture, which has its handle's room
     * for 32, and 100dp under the circle. Sideways it is the slider's, though the finger wanders; up it is the page's.
     */
    @Test
    fun theStripAlongTheLineTakesASidewaysFingerOnly() {
        onAPage(w = 64, h = 128)
        val picture = picture()
        val strip = androidx.compose.ui.geometry.Offset(picture.right, picture.center.y) + by(40f, 100f)
        pull(strip, 0f, dy = -300f)
        org.junit.Assert.assertTrue("up beside the line scrolls", scroll.value > 0)
        org.junit.Assert.assertEquals("and the line stays", shown(0), state())
        toTop()
        pull(strip, -picture.width, dy = 150f)
        org.junit.Assert.assertNotEquals("sideways moves the line", shown(0), state())
        org.junit.Assert.assertEquals("the page does not turn", 1, page)
        org.junit.Assert.assertEquals("or scroll along", 0, scroll.value)
        // ⭐ The line stands over the picture now.
        val was = state()
        val line = circle() + by(0f, 100f)
        pull(line, 0f, dy = -300f)
        org.junit.Assert.assertTrue("up from the line scrolls", scroll.value > 0)
        org.junit.Assert.assertEquals(was, state())
        toTop()
        org.junit.Assert.assertEquals(0, opened)
        rule.onRoot().performTouchInput { down(line); moveBy(by(2f, 0f), 10); moveBy(by(1f, 1f), 10); up() }
        rule.waitForIdle()
        org.junit.Assert.assertEquals("a tap that rolls by the line opens it", 1, opened)
        pull(strip + by(60f, 0f), -picture.width)
        org.junit.Assert.assertEquals("the control: further out it turns the page", 2, page)
    }

    /** ⭐ Top to bottom there are no pages to hold the finger against: up from the circle itself scrolls. */
    @Test
    fun withoutPagesTheHandleLeavesUpAndDownToThePage() {
        onAPage(paged = false)
        pull(circle(), 0f, dy = -300f)
        org.junit.Assert.assertTrue(scroll.value > 0)
        toTop()
        pull(circle(), -picture().width / 2f)
        org.junit.Assert.assertNotEquals(shown(0), state())
    }
}
