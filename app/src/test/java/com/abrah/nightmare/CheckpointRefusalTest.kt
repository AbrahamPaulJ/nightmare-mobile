package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ A checkpoint the import cannot read is refused before its gigabytes: off the header over byte ranges for a CivitAI file, and before the
 * engine and the model's parts for a picked one. The server counts what it sent. ⚠ A bare [ServerSocket], as [ParallelFetchTest].
 */
@RunWith(RobolectricTestRunner::class)
class CheckpointRefusalTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var server: ServerSocket
    private val sent = AtomicLong()
    @Volatile private var body = ByteArray(0)
    @Volatile private var honourRanges = true

    @Before fun up() {
        // ⚠ Robolectric's phone has no free space unless told; blocks of 4 KB.
        org.robolectric.shadows.ShadowStatFs.registerStats(ModelCatalog.downloads(ctx).absolutePath, 1 shl 20, 1 shl 20, 1 shl 20)
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { serve(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun down() = server.close()

    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        val out = s.getOutputStream()
        val part = range != null && honourRanges
        val (a, b) = if (part) range!!.removePrefix("bytes=").split('-') else listOf("0", "")
        val start = a.toInt()
        val end = if (b.isEmpty()) body.size - 1 else b.toInt()
        val status = if (part) "206 Partial Content\r\nContent-Range: bytes $start-$end/${body.size}" else "200 OK"
        out.write("HTTP/1.1 $status\r\nContent-Length: ${end - start + 1}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body, start, end - start + 1)
        out.flush()
        sent.addAndGet((end - start + 1).toLong())
        Unit
    }

    /** An Anima by its names, [WEIGHT] bytes of weight, then the settings tensor, as CloverTech's files lay them out. */
    private fun anima(dtype: String, settings: String?, metadata: String? = null): ByteArray {
        val q = settings.orEmpty().toByteArray()
        val meta = metadata?.let { "\"__metadata__\":{\"_quantization_metadata\":${org.json.JSONObject.quote(it)}}," }.orEmpty()
        val quant = if (settings == null) "" else ""","net.final_layer.linear.comfy_quant":{"dtype":"U8","shape":[${q.size}],"data_offsets":[$WEIGHT,${WEIGHT + q.size}]}"""
        val json = "{" + meta + """"net.llm_adapter.x":{"dtype":"F32","shape":[0],"data_offsets":[0,0]},"net.t_embedder.1":{"dtype":"F32","shape":[0],"data_offsets":[0,0]},""" +
            """"net.x_embedder.proj":{"dtype":"F32","shape":[0],"data_offsets":[0,0]},"net.final_layer.linear.weight":{"dtype":"$dtype","shape":[1024,${WEIGHT / 1024}],"data_offsets":[0,$WEIGHT]}""" + quant + "}"
        val h = json.toByteArray()
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array() + h + ByteArray(WEIGHT) { (it % 7).toByte() } + q
    }

    private fun download(bytes: ByteArray): Result<File> {
        body = bytes
        sent.set(0)
        val file = LoraSources.LoraFile("x.safetensors", bytes.size.toLong(), null, "http://127.0.0.1:${server.localPort}/x.safetensors")
        val version = LoraSources.Version("v${bytes.contentHashCode()}", "v", "Anima", emptyList(), file)
        return runCatching { CheckpointInstall.download(ctx, version, null, Family.ANIMA_DIT, {}, { false }) }
    }

    @Test fun aFormatOnlyTheSettingsTensorsNameIsRefusedBeforeTheDownload() {
        val e = download(anima("U8", """{"format": "nvfp4"}""")).exceptionOrNull()
        assertTrue("$e", e?.message.orEmpty().contains("nvfp4, a 4-bit format"))
        assertTrue("sent ${sent.get()} of ${body.size}", sent.get() < 300_000)
    }

    @Test fun aMixedInt4NamedInTheHeaderIsRefusedBeforeTheDownload() {
        val e = download(anima("I8", null, """{"layers":{"net.final_layer.linear":{"format":"int4_tensorwise_mixed"}}}""")).exceptionOrNull()
        assertTrue("$e", e?.message.orEmpty().contains("int4_tensorwise_mixed, a 4-bit format"))
        assertTrue("sent ${sent.get()} of ${body.size}", sent.get() < 300_000)
    }

    /** ⚠ …and what the import reads still arrives whole, the 4-bit ConvRot it converts included. */
    @Test fun aFileTheImportReadsIsDownloaded() {
        for (b in listOf(anima("F16", null), anima("I8", """{"format":"convrot_w4a4","convrot_groupsize":256}"""))) {
            assertArrayEquals(b, download(b).getOrThrow().also { it.deleteOnExit() }.readBytes())
        }
    }

    /** ⚠ A server without byte ranges proves nothing against the file: the download goes on, and the import checks it. */
    @Test fun aServerWithoutRangesStillDownloads() {
        honourRanges = false
        val b = anima("U8", """{"format": "nvfp4"}""")
        assertArrayEquals(b, download(b).getOrThrow().readBytes())
    }

    /** ⭐ A picked file: refused before the engine and the parts are fetched, and before the folder of that name is emptied. */
    @Test fun aPickedFileIsRefusedBeforeThePartsAreFetched() {
        val old = File(ModelCatalog.root(ctx), "mine/keep.txt").apply { parentFile!!.mkdirs(); writeText("x") }
        for ((bytes, says) in listOf(
            anima("U8", """{"format": "nvfp4"}""") to "nvfp4",
            anima("I8", """{"format": "int4_tensorwise_mixed"}""") to "int4_tensorwise_mixed",
            anima("I8", """{"format": "convrot_w4a4"}""") to "ConvRot group",
        )) {
            val phases = mutableListOf<String>()
            val e = runCatching { CustomModels.importDit(ctx, "mine", null, { ByteArrayInputStream(bytes) }, { phases += it.phase }) }.exceptionOrNull()
            assertTrue("$e", e?.message.orEmpty().contains(says))
            assertEquals(listOf("checking the file"), phases.distinct())
            assertTrue(old.isFile)
        }
        assertFalse(DitEngine.isInstalled(ctx))
    }

    private companion object { const val WEIGHT = 2 shl 20 }
}
