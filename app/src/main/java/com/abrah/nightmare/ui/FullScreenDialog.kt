package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * ⭐ The padding a FULL-SCREEN Compose dialog needs: status bar on top, nav bar (or the keyboard when it is up) at the
 * bottom, cutout and side bars at the sides. Call it inside a `Dialog(... decorFitsSystemWindows = false)` and pad the
 * content by the result.
 *
 * ⚠⚠ Why not `statusBarsPadding().navigationBarsPadding().imePadding()`: inside a Compose dialog `WindowInsets` stay 0
 * for its whole life ([PullDownSheet]'s `sheetInsets`, measured 1.6.083). The prompt editor used them and its Cancel and
 * Done sat under a 3-button nav bar (a tester's screenshot, 2026-12-01). So the window is made the whole screen here and
 * the insets are read from a listener on its decor view, then CONSUMED so the decor does not pad a second time.
 */
@Composable
fun fullScreenDialogPadding(): PaddingValues {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    val density = LocalDensity.current
    var top by remember { mutableStateOf(0) }
    var bottom by remember { mutableStateOf(0) }
    var left by remember { mutableStateOf(0) }
    var right by remember { mutableStateOf(0) }
    SideEffect {
        window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.attributes = it.attributes.apply {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            it.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            it.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            it.isNavigationBarContrastEnforced = false
        }
    }
    DisposableEffect(window) {
        val decor = window?.decorView
        if (decor != null) {
            ViewCompat.setOnApplyWindowInsetsListener(decor) { _, insets ->
                val nav = bottomSafePx(
                    insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
                    insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()).bottom,
                    with(density) { MIN_BOTTOM.roundToPx() },
                )
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                top = bars.top
                left = bars.left
                right = bars.right
                bottom = maxOf(nav, ime)
                WindowInsetsCompat.CONSUMED
            }
            decor.requestApplyInsets()
        }
        onDispose { decor?.let { ViewCompat.setOnApplyWindowInsetsListener(it, null) } }
    }
    return with(density) { PaddingValues(left.toDp(), top.toDp(), right.toDp(), bottom.toDp()) }
}
