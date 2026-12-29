package com.abrah.nightmare

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultViewer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ GitHub #237: Results' viewer shows the picture looked at closely at its own size, and holds only that one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class ViewerWholeTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun plain(edge: Int, argb: Long) =
        android.graphics.Bitmap.createBitmap(edge, edge, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(argb.toInt()) }.asImageBitmap()

    private val quick = plain(1024, 0xFFCC3322)
    private val whole = plain(2100, 0xFF22AA44)
    private val asked = mutableListOf<String>()

    private fun open(quick: ImageBitmap = this.quick, whole: (String) -> ImageBitmap? = { this.whole }) {
        val r = Result(id = "a", savedAt = 0L, seed = "1", model = "m", prompt = "p", width = 2100, height = 2100)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultViewer(
                    items = listOf(r, r.copy(id = "b"), r.copy(id = "c")), startIndex = 0, imageFor = { quick },
                    wholeFor = { asked += it; whole(it) }, detailsFor = { emptyList() }, onDismiss = {}, onOpenFlow = {}, onDelete = {},
                )
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
    }

    private fun shown(): String {
        rule.waitForIdle()
        val b = rule.onRoot().captureToImage().asAndroidBitmap()
        return when (val c = b.getPixel(b.width / 2, b.height / 2)) {
            0xFFCC3322.toInt() -> "quick"
            0xFF22AA44.toInt() -> "whole"
            else -> Integer.toHexString(c)
        }
    }

    private fun zoom() {
        rule.onRoot().performTouchInput { doubleClick(Offset(centerX, centerY)) }
        rule.mainClock.advanceTimeBy(500)
    }

    @Test
    fun zoomedInItIsThePictureItself() {
        open()
        assertEquals("one, the page in view", listOf("a"), asked)
        assertEquals("this one covers the screen", "quick", shown())
        zoom()
        assertEquals("whole", shown())
        zoom()
        rule.onRoot().performTouchInput { swipeLeft() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals("the next one, once it has settled", listOf("a", "b"), asked)
    }

    /** ⭐ 2816 came out as 1408, less than some screens have: the picture itself is shown at once. */
    @Test
    fun aSmallOneIsReplacedWithoutAZoom() {
        open(quick = plain(300, 0xFFCC3322))
        assertEquals("whole", shown())
    }

    /** ⚠ Nothing larger to show, or no memory for it: the first one stays. */
    @Test
    fun withoutAWholeOneTheFirstStays() {
        open(whole = { null })
        zoom()
        assertEquals("quick", shown())
    }
}
