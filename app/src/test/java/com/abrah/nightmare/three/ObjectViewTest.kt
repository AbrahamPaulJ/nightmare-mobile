package com.abrah.nightmare.three

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⚠ No OpenGL here: what is drawn by it is looked at on the PC and on phones. This is the rest: the still picture, the touches, no crash. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class ObjectViewTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val still = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }

    @Test
    fun theStillPictureStandsWhereNothingCanBeDrawn() {
        val f = folder.newFile().apply { writeBytes(SmallGlb.bytes()) }
        rule.setContent { Box(Modifier.background(Color.Black)) { ObjectView(f, Modifier.size(200.dp).testTag("object"), still = still) } }
        rule.waitForIdle()
        val p = rule.onNodeWithTag("object").captureToImage().toPixelMap()
        assertEquals(Color.Red, p[p.width / 2, p.height / 2])
    }

    @Test
    fun upAndDownScrollsThePageAndATapIsTheCallers() {
        val f = folder.newFile().apply { writeBytes(SmallGlb.bytes()) }
        var taps = 0
        lateinit var page: androidx.compose.foundation.ScrollState
        rule.setContent {
            page = rememberScrollState()
            Column(Modifier.verticalScroll(page)) {
                ObjectView(f, Modifier.fillMaxWidth().height(400.dp).testTag("object").clickable { taps++ }, still = still)
                Box(Modifier.height(1200.dp))
            }
        }
        rule.onNodeWithTag("object").performClick()
        assertEquals(1, taps)
        rule.onNodeWithTag("object").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue("the page scrolled: ${page.value}", page.value > 0)
        assertEquals(1, taps)
    }

    @Test
    fun aStillPictureWithoutOpenGlIsNull() {
        val f = folder.newFile().apply { writeBytes(SmallGlb.bytes()) }
        assertNull(runBlocking { objectStill(f, 64) })
    }
}
