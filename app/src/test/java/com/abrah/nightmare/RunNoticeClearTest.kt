package com.abrah.nightmare

import android.app.NotificationManager
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The progress bar and the finish notice are two notices: the bar's end took the finish notice with it from 2026-11-14 on. */
@RunWith(RobolectricTestRunner::class)
class RunNoticeClearTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private fun ids() = nm.activeNotifications.map { it.id }.toSet()

    @After
    fun clean() {
        RunNotice.clear(ctx)
        nm.cancelAll()
    }

    @Test
    fun clearingTheBarLeavesTheFinishNotice() {
        assertNotEquals(RunNotice.ID, RunAlert.ID)
        RunNotice.progress(ctx, "Generate", "5/8", 0.6f)
        assertEquals(setOf(RunNotice.ID), ids())
        // The order a run ends in: the notice is posted, and the once-a-second loop then clears the bar.
        assertTrue(RunAlert.notify(ctx, 63_000, null, null))
        RunNotice.clear(ctx)
        assertEquals(setOf(RunAlert.ID), ids())
    }

    /** ⚠ Android ended the app in a run: "Running, 3/8" stayed in the shade, for a new process does not know that it was shown. */
    @Test
    fun aBarLeftByAProcessThatDiedGoesWhenTheAppOpens() {
        RunNotice.progress(ctx, "Generate", "3/8", 0.4f)
        val left = nm.activeNotifications.single { it.id == RunNotice.ID }.notification
        RunNotice.clear(ctx)
        nm.notify(RunNotice.ID, left)
        RunNotice.clear(ctx)
        assertEquals("what the new process finds", setOf(RunNotice.ID), ids())
        val vm = HarnessViewModel(ctx.applicationContext as android.app.Application)
        try { assertTrue(RunNotice.ID !in ids()) } finally { vm.viewModelScope.cancel() }
    }

    /** ⚠ The next run's bar takes the old notice's place, as it did while they shared a number. */
    @Test
    fun theNextRunsBarReplacesTheLastNotice() {
        assertTrue(RunAlert.notify(ctx, 63_000, null, null))
        RunNotice.progress(ctx, "Generate", "1/8", 0.1f)
        assertEquals(setOf(RunNotice.ID), ids())
    }
}
