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
    private val tree = """[{"type":"file","path":"mix_v1_qnn2.51_8sgen3.zip","size":10}]"""

    @Before
    fun up() {
        // ⚠ A port nothing listens on: refused at once, and never the real site.
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        MrjCatalog.originsForTest = listOf("http://127.0.0.1:$port/api")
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

    /**
     * ⭐ Review round 3, second reading: his tab reads its kept list again each time its header scrolls back into view, and
     * that read took the sentence away. It stays until a Refresh reads the list, or the tab is left.
     */
    @Test
    fun theSentenceStaysWhenTheTabReadsItsKeptListAgain() {
        load(force = false) { vm.mrjRows.isNotEmpty() }
        load(force = true) { vm.mrjStale }
        assertTrue(vm.mrjStale)
        // ⚠ The header's own read. [HarnessViewModel.mrjEntries] is a new list when a read ends; the rows compare equal.
        val before = vm.mrjEntries
        load(force = false) { vm.mrjEntries !== before }
        assertTrue("the read ended", vm.mrjEntries !== before)
        assertTrue("the kept list, read again, knows nothing newer", vm.mrjStale)
        assertEquals(1, vm.mrjRows.size)
        vm.leftMrjTab()
        assertFalse("the tab was left", vm.mrjStale)
    }

    /** ⭐ The other way it goes: a Refresh that reads the list. Until it has, the sentence about the last one stands. */
    @Test
    fun aRefreshThatReadsTheListTakesTheSentenceAway() {
        load(force = false) { vm.mrjRows.isNotEmpty() }
        load(force = true) { vm.mrjStale }
        assertTrue(vm.mrjStale)
        site().use { server ->
            MrjCatalog.originsForTest = listOf("http://127.0.0.1:${server.localPort}/api")
            load(force = true) { !vm.mrjStale }
        }
        assertFalse(vm.mrjStale)
        assertEquals("the list it read", 1, vm.mrjRows.size)
    }

    /** His site answering, on a bare socket as [ParallelFetchTest]: one QNN repo with the kept list's zip, and no DiT file. */
    private fun site(): java.net.ServerSocket {
        val server = java.net.ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { s.use(::answer) }
            }
        }.apply { isDaemon = true }.start()
        return server
    }

    private fun answer(s: java.net.Socket) {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val asked = reader.readLine() ?: return
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
        }
        val json = when {
            "author=" in asked -> """[{"id":"${MrjCatalog.AUTHOR}/Mix-SDXL","tags":["qnn"]}]"""
            "/Mix-SDXL/tree/" in asked -> tree
            else -> "[]"
        }
        s.getOutputStream().apply {
            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\nConnection: close\r\n\r\n$json".toByteArray())
            flush()
        }
    }

    @Test
    fun aFirstLoadWithNoNetworkIsStillAnError() {
        cache.delete()
        load(force = true) { vm.mrjStatus != null && vm.mrjStatus != "loading" }
        assertTrue(vm.mrjStatus.orEmpty(), vm.mrjStatus != null && vm.mrjStatus != "loading")
        assertFalse(vm.mrjStale)
    }
}
