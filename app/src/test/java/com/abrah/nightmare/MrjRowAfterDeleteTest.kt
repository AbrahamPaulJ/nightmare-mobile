package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit V2-8: a Mr.J row follows the disk at every models refresh; after Delete it still said installed. */
@RunWith(RobolectricTestRunner::class)
class MrjRowAfterDeleteTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun aRowWhoseModelIsGoneStopsSayingInstalled() {
        val e = MrjCatalog.Entry(
            repo = "x/y", file = "m.zip", bytes = 1, kind = MrjCatalog.Kind.SD15, family = null,
            id = "mrj_gone", label = "Gone", mature = false,
        )
        vm.mrjEntries = listOf(e)
        // The row as it was before the delete finished.
        vm.mrjRows = listOf(HarnessViewModel.MrjRow(e, installed = true, progress = null))
        // ⚠ The same read and publish as after a delete, on this thread: the catalogue read on a worker took longer than
        // the 2 s this waited on a slow CI runner (2026-12-24), so the row was judged before it was published.
        vm.refreshModels(offMain = false)
        assertFalse(vm.mrjRows.single().installed)
    }
}
