package com.abrah.nightmare

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziComposeOptions
import com.github.takahirom.roborazzi.activityTheme
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * ⭐ Where a golden is written. A `Narrow…` subclass ([NarrowSweep]) re-runs a
 * whole golden class at a phone width, and its pictures go to
 * `screenshots/narrow/<name>-w<dp>.png` instead of over the 411dp original.
 */
fun goldenPath(test: Any, name: String): String {
    ComposeMain.repost()
    if (!test.javaClass.simpleName.startsWith("Narrow")) return "src/test/screenshots/$name.png"
    val w = ApplicationProvider.getApplicationContext<Context>().resources.configuration.screenWidthDp
    return "src/test/screenshots/narrow/$name-w$w.png"
}

/**
 * ⭐ Draws [content] alone and writes it to [filePath], in a window with the APP's theme: Roborazzi 1.57's own is
 * see-through, and a screen that leaves its background to the window came out transparent. ⚠ Not in a class that also has a Compose
 * rule: the rule holds the clock and the picture stays empty. Use the rule's `setContent` and `onRoot()` there.
 */
@OptIn(ExperimentalRoborazziApi::class)
fun drawGolden(filePath: String, content: @Composable () -> Unit) = captureRoboImage(
    filePath = filePath,
    roborazziComposeOptions = RoborazziComposeOptions { activityTheme(R.style.Theme_Nightmare) },
    content = content,
)
