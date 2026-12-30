package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.zoomSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The view settings of 2026-10-13: top to bottom for NEW users only, and Hide chat view. */
@RunWith(RobolectricTestRunner::class)
class PrefsViewsTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    @Before
    fun clean() {
        // ⚠ `Prefs.FILE`'s value: a fresh install has none of these keys.
        ctx.getSharedPreferences("nightmare.prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun aNewInstallOpensTheDefaultViewTopToBottom() {
        Prefs.load(ctx)
        assertTrue(Prefs.nodesVertical)
    }

    @Test
    fun someoneAlreadyAskedKeepsSideToSide() {
        Prefs.setDefaultView(ctx, MainView.NODES)
        Prefs.load(ctx)
        assertFalse(Prefs.nodesVertical)
    }

    @Test
    fun hideChatIsRemembered() {
        Prefs.setHideChat(ctx, true)
        Prefs.load(ctx)
        assertTrue(Prefs.hideChat)
    }

    /** ⭐ Everybody starts at 88 % in one column: a fresh install, and an app that had a size stored before it. What is chosen then stays. */
    @Test
    fun theDefaultViewStartsAtEightyEightPercent() {
        Prefs.load(ctx)
        assertEquals(DefaultZoom.P88, Prefs.defaultZoom)
        val stored = ctx.getSharedPreferences("nightmare.prefs", Context.MODE_PRIVATE)
        stored.edit().putString(Prefs.OLD_KEY_DEFAULT_ZOOM, DefaultZoom.TWO50.name).commit()
        Prefs.load(ctx)
        assertEquals(DefaultZoom.P88, Prefs.defaultZoom)
        // ⚠ The start is no choice: nothing is written for it, or a later start would not reach this phone.
        assertFalse(stored.contains("default_view_size"))
        assertFalse(stored.contains(Prefs.OLD_KEY_DEFAULT_ZOOM))
        for (z in listOf(DefaultZoom.TWO60, DefaultZoom.P80, DefaultZoom.NORMAL)) {
            Prefs.setDefaultZoom(ctx, z)
            Prefs.load(ctx)
            assertEquals(z, Prefs.defaultZoom)
        }
        // ⚠ …and where two columns have no room it is still a step, so nobody starts at another size.
        assertEquals(DefaultZoom.P88, DefaultZoom.P88.among(zoomSteps(withColumns = false)))
    }

    /** ⭐ The Advanced view's text starts larger than it was, and what is chosen stays. */
    @Test
    fun theAdvancedViewsTextSizeIsRemembered() {
        val text = com.abrah.nightmare.canvas.CanvasText
        val sizes = com.abrah.nightmare.canvas.CanvasTextSize.entries
        try {
            text.size = com.abrah.nightmare.canvas.CanvasTextSize.SMALLEST
            Prefs.load(ctx)
            assertEquals(1.4f, text.size.scale, 0f)
            for (s in sizes) {
                Prefs.setCanvasText(ctx, s)
                text.size = sizes.first { it != s }
                Prefs.load(ctx)
                assertEquals(s, text.size)
            }
        } finally { Prefs.setCanvasText(ctx, com.abrah.nightmare.canvas.CanvasTextSize.NORMAL) }
    }
}
