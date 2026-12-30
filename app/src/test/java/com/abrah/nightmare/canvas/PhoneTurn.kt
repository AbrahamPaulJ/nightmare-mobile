package com.abrah.nightmare.canvas

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The phone turned, as MainActivity has it: the same screen stays, and every window is told and drawn in the new size.
 * ⚠ Robolectric builds an activity anew at a change its manifest entry does not name in `configChanges`, and the test's own names none:
 * the page was then gone and "closed" said nothing about its windows (2026-12-31). It asks at every change, so it is told here.
 * ⚠ Not by providing `LocalConfiguration`: a dialog has its own from its window, and would stay upright.
 */
internal fun turnPhone(activity: ComponentActivity, sideways: Boolean) {
    val packages = activity.packageManager
    shadowOf(packages).addOrUpdateActivity(packages.getActivityInfo(activity.componentName, 0).apply { configChanges = -1 })
    RuntimeEnvironment.setQualifiers(if (sideways) "+w832dp-h384dp-land" else "+w384dp-h832dp-port")
    activity.runOnUiThread {
        val now = activity.resources.configuration
        for (v in WindowInspector.getGlobalWindowViews()) { v.dispatchConfigurationChanged(now); v.requestLayout() }
    }
    org.robolectric.shadows.ShadowLooper.idleMainLooper()
    check(!activity.isDestroyed) { "the page was built anew, not turned" }
}

/** ⚠ A turn the page was only told of, in a window still upright, would prove little. */
internal fun checkTurned(activity: ComponentActivity, sideways: Boolean) {
    val page = activity.window.decorView
    check(page.width > page.height == sideways) { "the page's window is ${page.width} x ${page.height}, sideways $sideways" }
}
