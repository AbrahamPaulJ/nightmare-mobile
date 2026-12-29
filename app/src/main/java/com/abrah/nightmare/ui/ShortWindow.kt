package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration

/** ⚠ Below this the portrait stack (brand row, views row, seed row, Run row) leaves no canvas. A tablet's landscape is taller. */
private const val SHORT_WINDOW_DP = 480

/**
 * ⭐ A phone held sideways (GitHub #95): one top row, one Run row, Results in two panes, the navigation buttons
 * hidden until swiped in. ⭐ The ONE test, so the shell, the sheets and Results cannot disagree about what landscape is.
 */
@Composable
@ReadOnlyComposable
internal fun shortWindow(): Boolean = LocalConfiguration.current.let {
    it.screenHeightDp < SHORT_WINDOW_DP && it.screenWidthDp > it.screenHeightDp
}

/**
 * ⭐ Sideways, the navigation buttons stay away until swiped in; upright they are back. ⚠ Per WINDOW: a sheet is its own
 * window, and its focus would bring them back over its left edge, so [PullDownSheet] calls this too.
 */
internal fun applySidewaysBars(window: android.view.Window, view: android.view.View, sideways: Boolean) {
    androidx.core.view.WindowCompat.getInsetsController(window, view).run {
        systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val nav = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
        if (sideways) hide(nav) else show(nav)
    }
}

/**
 * ⭐ The app's own window. ⚠ Not a LaunchedEffect: that runs after every DisposableEffect, so a turn with a viewer open hid the
 * navigation bar [ViewerBarsAway] had just shown, and the first Back only brought it back. This one runs before the viewer's.
 */
@Composable
internal fun SidewaysBars(window: android.view.Window, view: android.view.View, sideways: Boolean) {
    androidx.compose.runtime.DisposableEffect(sideways) {
        applySidewaysBars(window, view, sideways)
        onDispose { }
    }
}

/**
 * ⭐ A fullscreen viewer on a phone held sideways hides the status bar (the clock lay on the picture), in whichever window
 * it is in: the activity's, or its own dialog's. A swipe from the edge brings it back for a moment; closing or turning puts it back.
 * ⚠ The navigation bar SHOWS here, though the app hides it sideways: Android spends the first back swipe on a hidden one, and
 * Back is how a viewer is left. The viewer keeps clear of it.
 */
@Composable
internal fun ViewerBarsAway() {
    val view = androidx.compose.ui.platform.LocalView.current
    val sideways = shortWindow()
    androidx.compose.runtime.DisposableEffect(view, sideways) {
        val own = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        var c = view.context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val window = own ?: (c as? android.app.Activity)?.window
        val bars = window?.takeIf { sideways }?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val status = androidx.core.view.WindowInsetsCompat.Type.statusBars()
        val nav = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
        bars?.run {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(status)
            show(nav)
        }
        onDispose {
            bars?.show(status)
            // ⚠ Only if still sideways: turned upright, the activity has just shown it ([applySidewaysBars]).
            val r = view.resources.configuration
            if (own == null && r.screenWidthDp > r.screenHeightDp) bars?.hide(nav)
        }
    }
}
