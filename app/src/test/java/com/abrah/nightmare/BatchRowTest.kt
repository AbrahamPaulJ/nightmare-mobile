package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit V3-6: a batch ended by the run bar's Cancel takes its "batch 3 of 8, Stop" row with it. */
@RunWith(RobolectricTestRunner::class)
class BatchRowTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun aCancelledBatchLeavesNoRow() {
        val job = vm.viewModelScope.launch {
            vm.sweeping { row ->
                row(3, 8)
                awaitCancellation()
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3 to 8, vm.batchProgress)
        job.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(vm.batchProgress)
    }
}
