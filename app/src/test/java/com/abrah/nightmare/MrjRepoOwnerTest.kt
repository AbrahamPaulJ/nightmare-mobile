package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round 3: a repo of several models gives the repo's id to one of them, and a model he adds later must not take
 * it over: the new row read installed and its Use opened the other model, whose own row offered a download again.
 * ⚠ A bare [ServerSocket], as [ParallelFetchTest]: the unit-test classpath has no HTTP server.
 */
@RunWith(RobolectricTestRunner::class)
class MrjRepoOwnerTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val cache get() = File(ctx.filesDir, "mrj_catalog2.json")
    private val repo = "${MrjCatalog.AUTHOR}/SDXL-Test"
    private lateinit var server: ServerSocket
    /** The zips [repo] holds now, as the server lists them. */
    @Volatile private var zips = listOf<String>()

    private fun tree(names: List<String>) =
        names.joinToString(",", "[", "]") { """{"type":"file","path":"$it","size":10}""" }

    @Before fun up() {
        cache.delete()
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { serve(s) }
            }
        }.apply { isDaemon = true }.start()
        Prefs.setDownloadBase(ctx, "http://127.0.0.1:${server.localPort}/")
    }

    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = reader.readLine()?.split(' ')?.getOrNull(1) ?: return
        while (true) if (reader.readLine().isNullOrEmpty()) break
        val body = when {
            "author=" in path -> """[{"id":"$repo","tags":["qnn"],"createdAt":"2026-12-01T00:00:00.000Z"}]"""
            repo in path -> tree(zips)
            else -> "[]"
        }.toByteArray()
        val out = s.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body)
        out.flush()
    }

    @After fun down() {
        Prefs.setDownloadBase(ctx, Prefs.HF_ORIGIN)
        server.close()
        cache.delete()
    }

    private fun refresh(vararg names: String): Map<String, String> {
        zips = names.toList()
        return MrjCatalog.load(ctx, force = true).associate { it.file to it.id }
    }

    private val a = "alpha_v1_qnn2.51_8sgen3.zip"
    private val m = "mixer_v2_qnn2.51_8sgen3.zip"
    private val z = "zebra_v1_qnn2.51_8sgen3.zip"

    @Test
    fun aModelAddedLaterDoesNotTakeTheInstalledOnesId() {
        assertEquals(mapOf(a to "mrj_alpha_v1", m to "mrj_SDXL-Test"), refresh(a, m))
        val after = mapOf(a to "mrj_alpha_v1", m to "mrj_SDXL-Test", z to "mrj_zebra_v1")
        assertEquals(after, refresh(a, m, z))
        assertEquals("and from the kept list", after, MrjCatalog.load(ctx).associate { it.file to it.id })
        assertEquals("and at the Refresh after", after, refresh(a, m, z))
    }

    /** ⭐ A repo that held one model: its install has the repo's id, whatever he adds beside it. */
    @Test
    fun theFirstModelOfARepoKeepsItsIdWhenASecondArrives() {
        assertEquals(mapOf(m to "mrj_SDXL-Test"), refresh(m))
        assertEquals(mapOf(m to "mrj_SDXL-Test", z to "mrj_zebra_v1"), refresh(m, z))
    }

    /** ⭐ A list kept by an earlier version names no owner: the one its listing showed under the repo's id keeps it. */
    @Test
    fun aListFromBeforeThisRuleKeepsWhatItShowed() {
        refresh(a, m)
        cache.writeText(org.json.JSONObject(cache.readText()).apply { remove("owners") }.toString())
        assertEquals("mrj_SDXL-Test", refresh(a, m, z).getValue(m))
    }

    /** ⚠ The owner's zip is gone: no other model reads as the one on the phone. */
    @Test
    fun aRemovedModelsIdGoesToNoOther() {
        refresh(a, m)
        assertEquals(mapOf(a to "mrj_alpha_v1", z to "mrj_zebra_v1"), refresh(a, z))
        // ⚠ Alone in the repo it does take the repo's id, as a one-model repo always has, and then keeps it.
        assertEquals(mapOf(a to "mrj_SDXL-Test"), refresh(a))
        assertEquals(mapOf(a to "mrj_SDXL-Test", z to "mrj_zebra_v1"), refresh(a, z))
    }
}
