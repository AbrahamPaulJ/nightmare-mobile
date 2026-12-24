package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round 2, saved-state-and-upgrades-1: until 1.6.370 "dit_v69_npu" was the 8 Gen 1 NPU trial, off by default,
 * and the app itself wrote false when it hung. The HexAnima route took the same key, so that old false turned the
 * route off after an upgrade, for a choice nobody made.
 */
@RunWith(RobolectricTestRunner::class)
class V69KeyUpgradeTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = ctx.getSharedPreferences("nightmare.prefs", Context.MODE_PRIVATE)

    @Before
    fun clean() {
        prefs.edit().clear().commit()
    }

    @After
    fun reset() {
        prefs.edit().clear().commit()
        Prefs.load(ctx)
    }

    @Test
    fun theOldTrialsStoredOffLeavesTheRouteOn() {
        // ⚠ The literal the old trial wrote, not a constant: this is what sits on an upgraded phone.
        prefs.edit().putBoolean("dit_v69_npu", false).commit()
        Prefs.load(ctx)
        assertTrue(Prefs.v69Npu)
        assertTrue(Prefs.lowRam(ctx).v69Npu)
        assertFalse(prefs.contains("dit_v69_npu"))
    }

    /** ⚠ 1.6.371 to 1.6.483 stored the ROUTE's switch under the same key; its files are here only if it was on once. */
    @Test
    fun theRoutesOwnOffFromAnOlderVersionStaysOff() {
        val files = HexAnima.dir(ctx).apply { mkdirs() }
        try {
            prefs.edit().putBoolean("dit_v69_npu", false).commit()
            Prefs.load(ctx)
            assertFalse(Prefs.v69Npu)
            assertFalse(prefs.contains("dit_v69_npu"))
            Prefs.load(ctx)
            assertFalse("and at the next start", Prefs.v69Npu)
            // ⚠ Turned on again by hand since: nothing old overrules it.
            Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
            Prefs.load(ctx)
            assertTrue(Prefs.v69Npu)
        } finally {
            files.deleteRecursively()
        }
    }

    @Test
    fun theRouteTurnedOffStaysOffAfterARestart() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, false)
        Prefs.load(ctx)
        assertFalse(Prefs.v69Npu)
        assertFalse(Prefs.lowRam(ctx).v69Npu)
    }
}
