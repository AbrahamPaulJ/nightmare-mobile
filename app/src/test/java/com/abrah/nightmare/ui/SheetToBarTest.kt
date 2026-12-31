package com.abrah.nightmare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.abrah.nightmare.FastIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * ⭐ A sheet's list runs down to the navigation bar, and its last row still scrolls clear of it (the phone, 2026-12-28: twice the bar stood
 * empty under every list). ⚠ Robolectric has no bars: the insets are handed to the sheet's window here.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-mdpi")
class SheetToBarTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    /** The foot of the list, and of its last row once scrolled there, over the window's end. */
    private fun feet(nav: Int, ime: Int, toBar: Boolean): Pair<Int, Int> {
        rule.setContent {
            NightmareTheme {
                PullDownSheet(onDismiss = {}, listToBar = toBar) {
                    LazyColumn(Modifier.fillMaxSize().testTag("list"), contentPadding = PaddingValues(bottom = LocalSheetTail.current)) {
                        items(60) { Box(Modifier.fillMaxWidth().height(40.dp).testTag("row$it")) }
                    }
                }
            }
        }
        val decor = bars(nav, ime)
        rule.onNodeWithTag("list").performScrollToIndex(59)
        rule.waitForIdle()
        fun foot(tag: String) = decor.height - rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow.bottom.toInt()
        return foot("list") to foot("row59")
    }

    /** The phone's own bars, in px, handed to the sheet's window. */
    private fun bars(nav: Int, ime: Int = 0): android.view.View {
        rule.waitForIdle()
        val decor = ShadowDialog.getLatestDialog().window!!.decorView
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
                .setInsets(WindowInsetsCompat.Type.mandatorySystemGestures(), Insets.of(0, 0, 0, nav))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ime)).build()
            ViewCompat.dispatchApplyWindowInsets(decor, insets)
        }
        rule.waitForIdle()
        return decor
    }

    /** The flows in their sheet, with the bar of the phone drawn over them; [end]: scrolled to the last one. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun flows(name: String, navDp: Int, end: Boolean) {
        // ⚠ Step by step, each with its own wait: the sheet, the tabs, the list's head, one flow, all of them. Three quarters of the first draw is Java
        // loading 2,200 classes (measured 2027-01-01), and whichever of these tests runs first pays for it: in one wait that passed 5 s on a busy PC.
        val all = com.abrah.nightmare.canvas.RECIPES
        var step by androidx.compose.runtime.mutableStateOf(0)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                PullDownSheet(
                    onDismiss = {}, listToBar = true,
                    overlay = {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(navDp.dp).background(Color.Red.copy(alpha = 0.35f)))
                        }
                    },
                ) {
                    if (step > 0) LibraryScreen(tab = LibraryTab.FLOWS, onTab = {}, showTabs = false, models = {}, flows = {
                        if (step > 1) WorkflowsScreen(recipes = when (step) { 2 -> emptyList(); 3 -> all.take(1); else -> all }, saved = emptyList(), error = null, onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {})
                    })
                }
            }
        }
        bars((navDp * rule.density.density).toInt())
        repeat(4) { rule.runOnIdle { step++ }; rule.waitForIdle() }
        // ⚠ Again: what the list adds asks the window for its insets anew, and Robolectric answers with none.
        bars((navDp * rule.density.density).toInt())
        // ⚠ Swipe by swipe, each with its own wait: the cards on the way are drawn for the first time too.
        if (end) rule.onAllNodes(hasScrollToIndexAction()).onLast().let { l -> repeat(14) { l.performTouchInput { swipeUp(durationMillis = 60) }; rule.waitForIdle() } }
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, name))
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun narrowWithButtons() = flows("sheet-bar-buttons-narrow", 48, end = false)

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun narrowWithButtonsAtTheEnd() = flows("sheet-bar-buttons-narrow-end", 48, end = true)

    @Test @Config(qualifiers = "w700dp-h840dp-xhdpi")
    fun wideWithGestures() = flows("sheet-bar-gestures-wide", 24, end = false)

    @Test @Config(qualifiers = "w700dp-h840dp-xhdpi")
    fun wideWithGesturesAtTheEnd() = flows("sheet-bar-gestures-wide-end", 24, end = true)

    @Test
    fun threeButtons() = assertEquals(48 to 48 + 48 + 16, feet(48, 0, toBar = true))

    @Test
    fun gestures() = assertEquals(24 to 24 + 24 + 16, feet(24, 0, toBar = true))

    /** The keyboard covers the bar: nothing is kept clear over it but the list's own end. */
    @Test
    fun keyboard() = assertEquals(300 to 300 + 16, feet(48, 300, toBar = true))

    /** ⚠ A body with buttons at its foot is not a list: the clear band stays under it. */
    @Test
    fun aBodyWithButtonsKeepsItsRoom() = assertEquals(96 to 96, feet(48, 0, toBar = false))

    /** ⭐ Each of the lists adds the room itself, or its last row would end on the bar. */
    @Test
    fun everyListInThoseSheetsPadsItsEnd() {
        val src = java.io.File("src/main/java/com/abrah/nightmare")
        for ((file, lists) in mapOf("ui/ModelsScreen.kt" to 1, "ui/WorkflowsScreen.kt" to 1, "ui/ResultsScreen.kt" to 1, "canvas/NodePalette.kt" to 1)) {
            assertEquals(file, lists, Regex("LocalSheetTail\\.current").findAll(java.io.File(src, file).readText()).count())
        }
        assertTrue(src.walk().filter { it.extension == "kt" }.count { "listToBar = true" in it.readText() } == 2)
    }
}
