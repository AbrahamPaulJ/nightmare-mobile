package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultViewer
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The Results fullscreen viewer — no golden held it until 2026-10-08, when the user found its
 * size, seed and copy button "visually poor" ([com.abrah.nightmare.ui.MetaPill] since).
 * ⚠ A portrait picture, so the pills sit under a picture that does not fill the width.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ViewerScreenshotTest {

    @Test
    fun resultViewer() {
        val bmp = android.graphics.Bitmap.createBitmap(768, 1024, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.rgb(0x6A, 0x4C, 0x9C))
        }.asImageBitmap()
        val r = Result(
            id = "r1", savedAt = 0L, seed = "186592889", model = "Illustrious XL", prompt = "a lighthouse",
            width = 768, height = 1024,
        )
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Black) {
                    ResultViewer(
                        items = listOf(r, r.copy(id = "r2")), startIndex = 0,
                        imageFor = { bmp }, detailsFor = { emptyList() },
                        onDismiss = {}, onOpenFlow = {}, onDelete = {},
                    )
                }
            }
        }
        rule.onRoot().captureRoboImage(goldenPath(this, "viewer-result"))
    }

    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    /** ⭐ The same swipe down as the canvas viewer's ([com.abrah.nightmare.canvas.viewerSwipeDown]). */
    @Test
    fun aSwipeDownFromAboveClosesResultsToo() {
        val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        var closed = 0
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultViewer(
                    items = listOf(Result(id = "r1", savedAt = 0L, seed = "1", model = "m", prompt = "p", width = 64, height = 64)),
                    startIndex = 0, imageFor = { bmp }, detailsFor = { emptyList() },
                    onDismiss = { closed++ }, onOpenFlow = {}, onDelete = {},
                )
            }
        }
        fun swipe(y: Float) {
            rule.onRoot().performTouchInput {
                down(androidx.compose.ui.geometry.Offset(centerX, y))
                repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, 50f), delayMillis = 30) }
                up()
            }
            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
        }
        swipe(1300f)
        org.junit.Assert.assertEquals("from the picture: nothing", 0, closed)
        swipe(400f)
        org.junit.Assert.assertEquals(1, closed)
    }
}
