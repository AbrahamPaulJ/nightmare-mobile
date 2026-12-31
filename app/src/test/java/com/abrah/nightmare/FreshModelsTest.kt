package com.abrah.nightmare

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner

/** ⭐ What a test leaves selected or installed is gone for the next one ([FreshModels]). */
@RunWith(RobolectricTestRunner::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FreshModelsTest {
    @Test
    fun aLeavesAMossSelected() {
        val moss = ModelCatalog.builtIn.first { it.family == Family.MOSS }
        SelectedModel.set(ApplicationProvider.getApplicationContext<Application>(), moss.id)
        ModelCatalog.installedIds = listOf(moss.id)
        assertEquals("the control", Family.MOSS, SelectedModel.spec.family)
    }

    /** ⚠ Asks for no Application, as the tests that went wrong. */
    @Test
    fun bFindsAFirstStart() {
        assertEquals(V1_MODEL, SelectedModel.id)
        assertEquals(ModelCatalog.SD15_NPU_RES, SelectedModel.res)
        assertEquals(emptyList<String>(), ModelCatalog.installedIds)
    }
}
