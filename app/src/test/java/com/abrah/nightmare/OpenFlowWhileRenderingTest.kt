package com.abrah.nightmare

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultViewer
import com.abrah.nightmare.ui.ResultsScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Open flow on a result only failed with a message while a run was on: it is greyed until the run ends (2026-12-29). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class OpenFlowWhileRenderingTest {

    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val picture = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        .apply { eraseColor(android.graphics.Color.rgb(40, 160, 90)) }.asImageBitmap()
    private val r = Result(id = "r1", savedAt = 0L, seed = "1", model = "m", prompt = "p", width = 64, height = 64)
    private var free by mutableStateOf(false)
    private var opened = 0

    private fun check(name: String) {
        val label = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.open_flow)
        val button = rule.onNodeWithContentDescription(label)
        button.assertIsNotEnabled().performClick()
        assertEquals(0, opened)
        rule.onRoot().captureRoboImage(goldenPath(this, name))
        // The hold still says what the grey icon is.
        rule.onNodeWithText(label).assertDoesNotExist()
        button.performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText(label).assertExists()
        rule.runOnUiThread { free = true }
        rule.waitForIdle()
        button.assertIsEnabled().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun theRow() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = listOf(ResultGroup(null, listOf(r))), results = listOf(r), thumbnailFor = { picture },
                    onOpenFlow = { opened++ }, canOpenFlow = free, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0,
                )
            }
        }
        check("open-flow-greyed-row")
    }

    @Test
    fun theViewer() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultViewer(
                    items = listOf(r), startIndex = 0, imageFor = { picture }, detailsFor = { emptyList() },
                    onDismiss = {}, onOpenFlow = { opened++ }, canOpenFlow = free, onDelete = {},
                )
            }
        }
        check("open-flow-greyed-viewer")
    }
}
