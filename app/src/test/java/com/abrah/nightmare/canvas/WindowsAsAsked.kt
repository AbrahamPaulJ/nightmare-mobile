package com.abrah.nightmare.canvas

import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowViewRootImpl

/**
 * ⭐⭐ A dialog's window gets the size it asked for, as on a phone. Android measures a dialog at 320 dp first and keeps that when it fits
 * (`ViewRootImpl.measureHierarchy`); its window manager then answers with a frame of that size. Robolectric 4.14.1 never answers: the
 * frame stays the whole display, so the content is measured again at the display's width.
 *
 * ⚠ With anything that fills its width (a text field, `fillMaxWidth`) the two sizes then took turns for ever at every width over 320 dp:
 * 11,006 measures at each in one test, "did not get idle" (2026-12-29). And a dialog was DRAWN wider than the phone shows it.
 */
@Implements(className = "android.view.ViewRootImpl", isInAndroidSdk = false)
class WindowsAsAsked : ShadowViewRootImpl() {
    @RealObject
    private lateinit var root: Any

    @Implementation
    public override fun relayoutWindow(params: WindowManager.LayoutParams?, viewVisibility: Int, insetsPending: Boolean): Int {
        val result = super.relayoutWindow(params, viewVisibility, insetsPending)
        val lp = field("mWindowAttributes") as WindowManager.LayoutParams
        val view = field("mView") as? View ?: return result
        val whole = Rect().also { @Suppress("DEPRECATION") view.display.getRectSize(it) }
        fun side(asked: Int, measured: Int, all: Int) = if (asked == WindowManager.LayoutParams.MATCH_PARENT) all else minOf(measured, all)
        Gravity.apply(
            lp.gravity, side(lp.width, view.measuredWidth, whole.width()), side(lp.height, view.measuredHeight, whole.height()),
            whole, lp.x, lp.y, field("mWinFrame") as Rect,
        )
        return result
    }

    private fun field(name: String): Any? = Class.forName("android.view.ViewRootImpl").getDeclaredField(name).apply { isAccessible = true }.get(root)
}
