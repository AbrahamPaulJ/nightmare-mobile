package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelRow
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The download popup (`HarnessViewModel.missingModel`). */
@RunWith(RobolectricTestRunner::class)
class MissingPopupTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.installing = null; vm.viewModelScope.cancel() }

    /** ⭐ Audit V1-3: a video model that has landed turns the popup into Run; it went back to Download. */
    @Test
    fun aVideoModelThatLandedIsInstalledForThePopup() {
        val wan = ModelCatalog.video.first()
        vm.missingModel = HarnessViewModel.MissingModel.Checkpoint(wan.id, wan, substitute = false)
        vm.wanRows = listOf(ModelRow(wan, installed = false, selected = false))
        assertFalse(vm.missingInstalled)
        vm.wanRows = listOf(ModelRow(wan, installed = true, selected = false))
        assertTrue(vm.missingInstalled)
    }
}
