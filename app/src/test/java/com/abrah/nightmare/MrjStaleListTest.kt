package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ The user's choice (2026-12-24): Refresh on Mr.J's tab with no network says the list was not refreshed; it kept quiet. */
@RunWith(RobolectricTestRunner::class)
class MrjStaleListTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val cache = File(app.filesDir, "mrj_catalog2.json")

    @Before
    fun up() {
        // ⚠ A port nothing listens on: refused at once, and never the real site.
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        MrjCatalog.originsForTest = listOf("http://127.0.0.1:$port/api")
        val tree = """[{"type":"file","path":"mix_v1_qnn2.51_8sgen3.zip","size":10}]"""
        cache.writeText(
            org.json.JSONObject().put("dit", "[]")
                .put("qnn", org.json.JSONObject().put("${MrjCatalog.AUTHOR}/Mix-SDXL", tree)).toString(),
        )
    }

    @After
    fun down() {
        MrjCatalog.originsForTest = null
        vm.viewModelScope.cancel()
        cache.delete()
    }

    private fun load(force: Boolean, done: () -> Boolean) {
        vm.loadMrj(force)
        val until = System.currentTimeMillis() + 20_000
        while (!done() && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun aRefreshWithNoNetworkKeepsTheListAndSaysSo() {
        load(force = false) { vm.mrjRows.isNotEmpty() }
        assertEquals(1, vm.mrjRows.size)
        assertFalse("opening the tab reads the kept list: nothing to say", vm.mrjStale)
        load(force = true) { vm.mrjStale }
        assertTrue(vm.mrjStale)
        assertEquals(1, vm.mrjRows.size)
        assertNull("not the error of a list that is not there", vm.mrjStatus)
    }

    @Test
    fun aFirstLoadWithNoNetworkIsStillAnError() {
        cache.delete()
        load(force = true) { vm.mrjStatus != null && vm.mrjStatus != "loading" }
        assertTrue(vm.mrjStatus.orEmpty(), vm.mrjStatus != null && vm.mrjStatus != "loading")
        assertFalse(vm.mrjStale)
    }
}
