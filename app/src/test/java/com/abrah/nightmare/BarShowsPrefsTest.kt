package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ (the user, 2026-12-30) Free RAM and the battery start off, also after an update, and the choice is remembered. ⚠ The chip's switch is Settings' own: who had it on sees that line. */
@RunWith(RobolectricTestRunner::class)
class BarShowsPrefsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun everythingStartsOffAndIsRemembered() {
        ctx.getSharedPreferences("nightmare.prefs", Context.MODE_PRIVATE).edit().clear().putBoolean(Prefs.KEY_RUN_SOUND, true).commit()
        Prefs.load(ctx)
        Prefs.lowRam(ctx).let { assertFalse(it.barRam || it.barBattery || it.chipTemps) }
        Prefs.setLowRam(ctx, Prefs.KEY_BAR_RAM, true)
        assertEquals(true to false, Prefs.lowRam(ctx).let { it.barRam to it.barBattery })
    }
}
