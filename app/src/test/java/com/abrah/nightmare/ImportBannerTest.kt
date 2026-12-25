package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit V1-4: the "Importing …" banner is for an import. Every tool, upscaler and engine download lit it. */
@RunWith(RobolectricTestRunner::class)
class ImportBannerTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.installing = null; vm.viewModelScope.cancel() }

    @Test
    fun aDownloadIsNeverCalledAnImport() {
        val downloads = listOf(
            "pose-tool", "interp-tool", "wholebody-tool", "snapref-tool", "music-tool", "music-xl-tool", "music-yue-tool",
            "music-flash-tool", "music-cover-tool", HarnessViewModel.MissingModel.Engine.installId,
            HarnessViewModel.MissingModel.Segment.installId, HarnessViewModel.MissingModel.Parse.installId,
            "upscaler_realistic", "\u0000video",
        )
        for (id in downloads) {
            vm.installing = id
            assertNull("$id is a download", vm.importing)
            vm.installing = null
        }
    }

    @Test
    fun anImportIsStillShown() {
        vm.importLatch = "my-model"
        vm.installing = "my-model"
        assertEquals("my-model", vm.importing)
    }

    /** ⚠ An import that ended incomplete is repaired under the same name, by a download: the banner said "Importing" for it. */
    @Test
    fun aRepairOfWhatWasImportedIsADownload() {
        vm.importLatch = "my-model"
        vm.installing = "my-model"
        vm.installing = null
        vm.installing = "my-model"
        assertNull(vm.importing)
    }
}
