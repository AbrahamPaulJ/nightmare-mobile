package com.abrah.nightmare.ui

import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.OnBackInvokedOverlayInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ A tester's crash in 1.6.501: a menu or a hint bubble closed while the back swipe went on, and Android's next progress of that swipe reached the
 * library's callback, which threw. ⚠ The library's own callback, called in Android's order: no PC test can swipe over a real window.
 */
@RunWith(RobolectricTestRunner::class)
class BackSwipeOnAClosedMenuTest {
    /** Android's side: it keeps calling the callback it began the swipe with. */
    private class Window : OnBackInvokedDispatcher {
        var registered: OnBackInvokedCallback? = null
        override fun registerOnBackInvokedCallback(priority: Int, callback: OnBackInvokedCallback) { registered = callback }
        override fun unregisterOnBackInvokedCallback(callback: OnBackInvokedCallback) { registered = null }
    }

    private fun at(progress: Float) = BackEvent(0f, 500f, progress, BackEvent.EDGE_LEFT)

    @Test
    fun aSwipeThatOutlivesItsMenuIsIgnored() {
        var closed = 0
        val window = Window()
        // What a Compose popup sets up when it opens, and takes away when it goes.
        val menu = NavigationEventDispatcher()
        menu.addHandler(object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, true) {
            override fun onBackCompleted() { closed++ }
        })
        val input = OnBackInvokedOverlayInput(window)
        menu.addInput(input)
        val swipe = window.registered as OnBackAnimationCallback
        swipe.onBackStarted(at(0f))
        swipe.onBackProgressed(at(0.2f))
        menu.removeInput(input)
        assertNull(window.registered)
        swipe.onBackProgressed(at(0.3f))
        swipe.onBackCancelled()
        swipe.onBackInvoked()
        assertEquals("the menu is gone: nothing is closed a second time", 0, closed)
    }
}
