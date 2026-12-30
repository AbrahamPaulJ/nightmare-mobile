package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowToast

/** ⭐ Settings, the models folder, while something downloads: the tap is answered. */
@RunWith(RobolectricTestRunner::class)
class ModelsPlaceBusyTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() { vm.installing = null; vm.viewModelScope.cancel() }

    @Test
    fun theFolderChoiceSaysWhyItDoesNotMoveNow() {
        vm.installing = "pose-tool"
        ShadowToast.reset()
        vm.chooseModelsPlace(ModelStorage.Place.DOWNLOAD)
        assertEquals(app.getString(R.string.models_place_busy), ShadowToast.getTextOfLatestToast())
        assertEquals(ModelStorage.Place.APP, ModelStorage.place(app))
    }
}
