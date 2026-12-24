package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowStatFs

/**
 * ⭐ The user's choice (2026-12-24, "Keep it, like Mr.J's"): a CivitAI checkpoint whose import failed on the parts or the
 * storage keeps its download, and Repair imports it without the network. It was deleted, 4 to 9 GB fetched again.
 * ⚠ A bare [ServerSocket], as [ParallelFetchTest].
 */
@RunWith(RobolectricTestRunner::class)
class CheckpointKeptTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private lateinit var server: ServerSocket
    @Volatile private var body = ByteArray(0)

    @Before
    fun up() {
        clean()
        // ⚠ Room to download, none in the models folder: the import stops at its parts' space check, before any network.
        ShadowStatFs.registerStats(ModelCatalog.downloads(app).absolutePath, 1 shl 20, 1 shl 20, 1 shl 20)
        sparseFile(DitEngine.file(app), DitEngine.FILE_BYTES)
        File(DitEngine.dir(app), ".dit-engine").writeText(DitEngine.URL)
        assertTrue(DitEngine.isInstalled(app))
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { serve(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun down() {
        server.close()
        vm.viewModelScope.cancel()
        ShadowStatFs.reset()
        clean()
    }

    private fun clean() {
        DitEngine.dir(app).deleteRecursively()
        ModelCatalog.downloads(app).deleteRecursively()
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
    }

    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        val (a, b) = range?.removePrefix("bytes=")?.split('-') ?: listOf("0", "")
        val start = a.toInt()
        val end = if (b.isEmpty()) body.size - 1 else minOf(b.toInt(), body.size - 1)
        val status = if (range == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $start-$end/${body.size}"
        val out = s.getOutputStream()
        out.write("HTTP/1.1 $status\r\nContent-Length: ${end - start + 1}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body, start, end - start + 1)
        out.flush()
    }

    private fun safetensors(json: String): ByteArray {
        val h = json.toByteArray()
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array() + h + ByteArray(1 shl 16)
    }

    private val empty = """{"dtype":"F32","shape":[0],"data_offsets":[0,0]}"""

    /** An Anima by its names, as [CheckpointRefusalTest]'s. */
    private val anima = safetensors(
        """{"net.llm_adapter.x":$empty,"net.t_embedder.1":$empty,"net.x_embedder.proj":$empty,""" +
            """"net.final_layer.linear.weight":{"dtype":"F16","shape":[1024,32],"data_offsets":[0,65536]}}""",
    )

    private fun version(id: String) = LoraSources.Version(
        id, "v1", "Anima", emptyList(),
        LoraSources.LoraFile("mix.safetensors", body.size.toLong(), null, "http://127.0.0.1:${server.localPort}/mix.safetensors"),
    )

    /** Presses the card's button and waits for the end; what the card then says. */
    private fun press(v: LoraSources.Version): String {
        vm.downloadCheckpoint("Mix", v, LoraSources.Target.ANIMA)
        val until = System.currentTimeMillis() + 20_000
        while (vm.installing != null && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull("the try ended", vm.installing)
        return vm.loraFetchError?.second?.message.orEmpty()
    }

    @Test
    fun aDownloadWhoseImportFailedAfterItIsKeptAndRepairNeedsNoNetwork() {
        body = anima
        val v = version("4242")
        val first = press(v)
        assertTrue(first, first.startsWith("not enough free space"))
        assertEquals(anima.size.toLong(), CheckpointInstall.kept(app, v)?.length())
        assertEquals("its card offers Repair", setOf("4242"), vm.checkpointsKept)
        server.close()
        val again = press(v)
        assertTrue("the import is tried again, not the download: $again", again.startsWith("not enough free space"))
        assertEquals(setOf("4242"), vm.checkpointsKept)
    }

    /** ⚠ A file that is no checkpoint would be refused again: it goes, and its card says Download. */
    @Test
    fun aFileTheImportRefusesIsNotKept() {
        body = safetensors("""{"lora_unet_double_blocks_0.lora_down.weight":$empty}""")
        val v = version("77")
        val said = press(v)
        assertTrue(said, "a LoRA" in said)
        assertNull(CheckpointInstall.kept(app, v))
        assertEquals(emptySet<String>(), vm.checkpointsKept)
        assertEquals(emptyList<String>(), ModelCatalog.downloads(app).list().orEmpty().toList())
    }
}
