package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import com.abrah.nightmare.MaskState
import com.abrah.nightmare.MaskStrokeData
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Review canvas-and-mask-7: a new picture under the mask editor resets its zoom and pan, and the touch handler
 * follows. It held the zoom of the picture before, so after a pinch there and a new picture a stroke went through
 * a zoom no longer on screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class MaskEditorViewKeyTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun solid(color: Int): ImageBitmap {
        val b = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        return b.asImageBitmap()
    }

    private val pictureName get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        .getString(com.abrah.nightmare.R.string.cd_picture_being_masked)

    @Test
    fun aStrokeAfterANewPictureIsNotMappedThroughTheOldZoom() {
        val strokes = mutableListOf<MaskStrokeData>()
        var source by mutableStateOf(solid(android.graphics.Color.BLUE))
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface {
                    Box(Modifier.testTag("editor")) {
                        MaskEditor(
                            source = source,
                            state = MaskState(),
                            tool = MaskTool.BRUSH,
                            brushRadiusFrac = 0.05f,
                            onStroke = { strokes += it },
                        )
                    }
                }
            }
        }
        val picture = rule.onNodeWithContentDescription(pictureName)
        // Zoom in on the first picture: the handler is running from here on.
        picture.performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(100f, 0f), center + Offset(20f, 0f), center + Offset(100f, 0f))
        }
        rule.waitForIdle()
        // A new picture: the view starts again at no zoom.
        source = solid(android.graphics.Color.RED)
        rule.waitForIdle()
        strokes.clear()
        // A dab a quarter of the way in, on the picture as now shown.
        picture.performTouchInput { click(Offset(width * 0.25f, height * 0.25f)) }
        rule.waitForIdle()
        val p = strokes.single().points.first()
        assertEquals("x", 0.25f, p.first, 0.03f)
        assertEquals("y", 0.25f, p.second, 0.03f)
    }

    /** ⭐ The other half: a stroke is never paired with a frame its picture was not cut by. */
    @Test
    fun theRawPhotoGoesWithTheWholeFrameAndACutWithItsOwnRect() {
        val raw = Any()
        val cut = Any()
        val rect = CropRect(0.2f, 0.1f, 0.5f, 0.5f)
        assertEquals(raw to CropRect.WHOLE, maskViewOf(raw, null))
        val shown = maskViewOf(raw, cut to rect)
        assertSame(cut, shown.first)
        assertEquals(rect, shown.second)
    }
}
