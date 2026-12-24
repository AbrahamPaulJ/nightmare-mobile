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

    /**
     * ⭐ downloads-3: a download stopped 1,000 bytes short resumes on a phone with room for the rest and the import's
     * copy. The check read the scratch name, while the bytes sit in its `.part`, and asked for the whole file twice.
     */
    @Test fun aNearlyFinishedDownloadResumesOnANearlyFullPhone() {
        val b = anima("F16", null)
        val scratch = ModelCatalog.downloads(ctx).apply { mkdirs() }
        val name = "ckpt_${"v${b.contentHashCode()}".filter { it.isLetterOrDigit() }.take(16)}.safetensors.part"
        File(scratch, "$name.part").writeBytes(b.copyOf(b.size - 1_000))
        // Room for one and a half files, in blocks of 4 KB: the whole file twice does not fit.
        val blocks = (b.size * 3L / 2 / 4096).toInt()
        org.robolectric.shadows.ShadowStatFs.registerStats(scratch.absolutePath, blocks, blocks, blocks)
        assertArrayEquals(b, download(b).getOrThrow().also { it.deleteOnExit() }.readBytes())
    }

    /** A real CivitAI file's header, names, types and shapes only (`resources/headers`), and no weights behind it. */
    private fun header(name: String): ByteArray {
        val h = java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/headers/$name.json.gz")!!).readBytes()
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array() + h
    }

    /** ⭐ Two real 4-bit files that name no format (MOSS 3528536, Qwen 2.1 3374771): refused off the header, by link and when picked. */
    @Test fun aPackedFileThatNamesNoFormatIsRefused() {
        val says = ctx.getString(R.string.import_packed_unnamed)
        for (name in listOf("moss_quantfunc_u8", "qwen21_quantfunc_qweight")) {
            val b = header(name)
            body = b
            val at = LoraSources.Resolved("http://127.0.0.1:${server.localPort}/x.safetensors", b.size.toLong())
            assertEquals(name, says, CheckpointInstall.refusal(ctx, at, null)?.message)
            assertEquals(name, says, runCatching { CustomModels.importDit(ctx, "mine", null, { ByteArrayInputStream(b) }) }.exceptionOrNull()?.message)
        }
    }

    /** ⭐ A text encoder on CivitAI: refused off the header, not after its 4 GB (the download went on for every kind it did not know). */
    @Test fun aTextEncoderIsRefusedBeforeTheDownload() {
        val json = """{"model.layers.0.self_attn.q_proj.weight":{"dtype":"F16","shape":[1024,1024],"data_offsets":[0,$WEIGHT]}}""".toByteArray()
        val e = download(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array() + json + ByteArray(WEIGHT)).exceptionOrNull()
        assertEquals(ctx.getString(R.string.import_is_text_encoder), e?.message)
        assertTrue("sent ${sent.get()} of ${body.size}", sent.get() < 300_000)
    }

    /** ⚠ …and what is read must pass: the real Krea 2 W4A4 (3116427, converted at import), and `U8` that is not a packed weight. */
    @Test fun whatTheImportReadsIsNotTakenForAPackedFile() {
        val krea = CustomModels.ditHeader { ByteArrayInputStream(header("krea2_convrot_w4a4")) }
        assertFalse(CustomModels.packedUnnamed(krea))
        CustomModels.checkDit(krea, Family.KREA2)
        fun head(json: String) = CustomModels.DitHead(json, false, emptySet())
        fun t(dtype: String, shape: String) = """{"dtype":"$dtype","shape":$shape,"data_offsets":[0,0]}"""
        assertFalse("settings beside it: judged by its format", CustomModels.packedUnnamed(head("""{"a.weight":${t("U8", "[4,4]")},"a.comfy_quant":${t("U8", "[9]")}}""")))
        assertFalse("mxfp8's scales", CustomModels.packedUnnamed(head("""{"a.weight":${t("F8_E4M3", "[4,4]")},"a.weight_scale":${t("U8", "[4,1]")}}""")))
        assertFalse("not a matrix", CustomModels.packedUnnamed(head("""{"a.weight":${t("U8", "[4]")}}""")))
    }

    private companion object { const val WEIGHT = 2 shl 20 }
}
