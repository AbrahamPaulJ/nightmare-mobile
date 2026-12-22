package com.abrah.nightmare.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.*
import com.abrah.nightmare.canvas.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Results' full screen: a picture against its original on the strip, and the original brought back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
open class ResultOriginalTest {
    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun pic(blue: Int) = Bitmap.createBitmap(192, 256, Bitmap.Config.ARGB_8888).also { b ->
        for (y in 0 until 256) for (x in 0 until 192) b.setPixel(x, y, android.graphics.Color.rgb(60 + x / 2, 70 + y / 3, blue))
    }.asImageBitmap()

    private val asked = mutableListOf<String>()

    private fun show(r: Result) {
        val after = pic(60); val before = pic(200)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultViewer(
                    items = listOf(r), startIndex = 0, imageFor = { if (it.endsWith(".orig")) before else after }, detailsFor = { emptyList() },
                    onDismiss = {}, onOpenFlow = {}, onDelete = {}, onBringBackOriginal = { asked += it.id },
                )
            }
        }
        rule.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))

    private val r = Result(id = "r1", savedAt = 0L, seed = "1521459070", model = "m", prompt = "p", width = 3072, height = 4096)

    @Test
    fun aLookHasTheStripAndTheWayBack() {
        show(r.copy(original = Result.Original("base", 768, 1024)))
        rule.onNode(hasContentDescription(ctx.getString(R.string.compare_handle_cd))).assertIsDisplayed()
        // ⚠ Android's Back starts at the screen's side (2026-12-22): the handle rests clear of it.
        val screen = rule.onRoot().getBoundsInRoot()
        val handle = rule.onNode(hasContentDescription(ctx.getString(R.string.compare_handle_cd))).getBoundsInRoot()
        assertTrue("$handle in $screen", screen.right - handle.right >= 23.5.dp)
        capture("result-original")
        rule.onNode(hasText(ctx.getString(R.string.results_bring_back))).performClick()
        assertEquals(listOf("r1"), asked)
    }

    @Test
    fun afterItIsBackOnlyUndoIsLeft() {
        show(r.copy(canUndo = true, width = 768, height = 1024))
        rule.onNode(hasContentDescription(ctx.getString(R.string.compare_handle_cd))).assertDoesNotExist()
        rule.onNode(hasText(ctx.getString(R.string.tag_undo))).performClick()
        assertEquals(listOf("r1"), asked)
        capture("result-original-undo")
    }

    @Test
    fun anOldResultLooksAsItDid() {
        show(r)
        rule.onNode(hasText(ctx.getString(R.string.results_bring_back))).assertDoesNotExist()
        rule.onNode(hasContentDescription(ctx.getString(R.string.compare_handle_cd))).assertDoesNotExist()
    }
}
