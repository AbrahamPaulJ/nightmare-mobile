package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐ [SafetensorsGguf] with a rule that pads, on a miniature model: the trunk MLP padded to 256,
 * Q8_0 where rows allow, BF16 copied through, and a file [GgufHeader] proves whole. And
 * [AnimaGguf]'s rule still refuses a file that is not Anima.
 */
@RunWith(RobolectricTestRunner::class)
class SafetensorsGgufTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class T(val name: String, val shape: LongArray, val values: FloatArray)

    /** BF16 safetensors; value i of every tensor is (i % 7) - 3, exact in BF16. */
    private fun safetensors(tensors: List<T>): File {
        val header = JSONObject()
        var off = 0L
        for (t in tensors) {
            val n = t.values.size * 2L
            header.put(t.name, JSONObject().put("dtype", "BF16").put("shape", JSONArray(t.shape.toList()))
                .put("data_offsets", JSONArray(listOf(off, off + n))))
            off += n
        }
        val h = header.toString().toByteArray()
        val f = tmp.newFile("in.safetensors")
        f.outputStream().use { out ->
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array())
            out.write(h)
            for (t in tensors) {
                val b = ByteBuffer.allocate(t.values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (v in t.values) b.putShort((java.lang.Float.floatToIntBits(v) ushr 16).toShort())
                out.write(b.array())
            }
        }
        return f
    }

    private fun t(name: String, vararg shape: Long) =
        T(name, shape, FloatArray(shape.fold(1L) { a, b -> a * b }.toInt()) { (it % 7) - 3f })

    /** A model whose MLP is padded to 256 and whose text embedder stays BF16. */
    private val padding = object : SafetensorsGguf.Rule() {
        private val mlp = Regex("""^(?:blocks\.\d+\.mlp_x|y_embedder\.refiner\.blocks\.\d+\.mlp)\.(w1|w2)\.weight$""")
        override fun check(names: List<String>) {
            if ("y_embedder.layer_pool.weight" !in names) throw IOException("not this model")
        }
        override fun outShape(name: String, shape: LongArray): LongArray {
            val m = mlp.matchEntire(name) ?: return shape
            val axis = if (m.groupValues[1] == "w2") 1 else 0
            return shape.copyOf().also { it[axis] = (it[axis] + 255) / 256 * 256 }
        }
        override fun type(name: String, outShape: LongArray, dtype: String): Int =
            if (outShape.size == 1 || name.startsWith("y_embedder.") || outShape.last() % 32 != 0L) SafetensorsGguf.BF16 else SafetensorsGguf.Q8_0
    }

    private val padded = listOf(
        t("blocks.0.mlp_x.w1.weight", 300, 64),
        t("blocks.0.mlp_x.w2.weight", 64, 300),
        t("blocks.0.norm_x1.weight", 64),
        t("pixel_blocks.0.compress.weight", 32, 64),
        t("pixel_blocks.0.mlp.fc1.weight", 64, 16),
        t("y_embedder.layer_pool.weight", 1, 12),
        t("y_embedder.refiner.proj.weight", 64, 64),
        t("y_embedder.refiner.blocks.0.mlp.w2.weight", 64, 300),
    )

    @Test
    fun aRuleThatPadsProvesWhole() {
        val src = safetensors(padded)
        val dst = File(tmp.root, "dit.gguf")
        val (plan, _) = SafetensorsGguf.plan(src, padding)
        val by = plan.associateBy { it.name }
        assertArrayEquals(longArrayOf(512, 64), by.getValue("blocks.0.mlp_x.w1.weight").outShape)
        assertArrayEquals(longArrayOf(64, 512), by.getValue("blocks.0.mlp_x.w2.weight").outShape)
        assertEquals(SafetensorsGguf.Q8_0, by.getValue("blocks.0.mlp_x.w2.weight").type)
        assertEquals(SafetensorsGguf.Q8_0, by.getValue("pixel_blocks.0.compress.weight").type)
        // 1-D, a 16-wide row, and the text embedder stay BF16.
        assertEquals(SafetensorsGguf.BF16, by.getValue("blocks.0.norm_x1.weight").type)
        assertEquals(SafetensorsGguf.BF16, by.getValue("pixel_blocks.0.mlp.fc1.weight").type)
        assertEquals(SafetensorsGguf.BF16, by.getValue("y_embedder.refiner.proj.weight").type)
        // ⚠ The refiner's MLP pads with the trunk's (the engine reads one hidden size), and stays BF16.
        assertArrayEquals(longArrayOf(64, 512), by.getValue("y_embedder.refiner.blocks.0.mlp.w2.weight").outShape)
        assertEquals(SafetensorsGguf.BF16, by.getValue("y_embedder.refiner.blocks.0.mlp.w2.weight").type)

        var last = 0L to 0L
        SafetensorsGguf.convert(src, dst, padding, { d, total -> last = d to total }, { false })
        assertEquals(last.second, last.first)
        assertTrue("the header must account for every byte", GgufHeader.isComplete(dst))
        assertEquals(setOf("Q8_0", "BF16"), GgufHeader.parse(dst.readBytes()).types)
    }

    @Test
    fun paddedColumnsAreZero() {
        val src = safetensors(listOf(t("blocks.0.mlp_x.w2.weight", 64, 300), t("y_embedder.layer_pool.weight", 1, 12),
            t("pixel_blocks.0.compress.weight", 32, 64)))
        val dst = File(tmp.root, "dit.gguf")
        SafetensorsGguf.convert(src, dst, padding, { _, _ -> }, { false })
        val bytes = dst.readBytes()
        // ⚠ Sorted names put w2 first, so its data starts where the tensor data does.
        val (plan, _) = SafetensorsGguf.plan(src, padding)
        assertEquals("blocks.0.mlp_x.w2.weight", plan.first().name)
        val base = bytes.size - plan.sumOf { (it.outBytes + 31) / 32 * 32 }
        // Row 0: 512 values = 16 Q8_0 blocks of 34 bytes; values 300..511 are padding.
        for (block in 0 until 16) {
            val o = (base + block * 34).toInt()
            for (i in 0 until 32) {
                val col = block * 32 + i
                val q = bytes[o + 2 + i].toInt()
                if (col >= 300) assertEquals("column $col", 0, q)
            }
        }
    }

    /**
     * ⭐ Anima's header carries its three keys, as Bedovyy's file (and so [AnimaGguf.TURBO_11_BYTES]) does.
     * The 1.6.167 writer dropped two, every Anima Turbo 1.1 conversion came out 64 bytes short and failed.
     * The bytes are the 1.6.141 writer's: arch, then quantization_version 2, then file_type 7, then the 32 pad.
     */
    @Test
    fun animaHeaderHasItsThreeKeys() {
        val src = safetensors(listOf(t("model.diffusion_model.llm_adapter.w", 32, 32), t("model.diffusion_model.x_embedder.b", 32)))
        val dst = File(tmp.root, "anima.gguf")
        val written = AnimaGguf.convert(src, dst, { _, _ -> }, { false })
        val b = java.nio.ByteBuffer.wrap(dst.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(dst.length(), written)
        assertEquals(3L, b.getLong(16))
        val head = String(dst.readBytes(), Charsets.ISO_8859_1)
        for (k in listOf("general.architecture", "general.quantization_version", "general.file_type")) {
            assertTrue("missing $k", head.contains(k))
        }
        // The kv block, byte for byte: 3 entries after the 24-byte preamble.
        fun str(s: String) = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(s.length.toLong()).array() + s.toByteArray()
        fun u32(v: Int) = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(v).array()
        val kv = str("general.architecture") + u32(8) + str("cosmos") +
            str("general.quantization_version") + u32(4) + u32(2) +
            str("general.file_type") + u32(4) + u32(7)
        assertTrue(dst.readBytes().copyOfRange(24, 24 + kv.size).contentEquals(kv))
    }

    @Test
    fun aWrongFileIsRefusedBeforeAnyWrite() {
        val src = safetensors(listOf(t("blocks.0.mlp_x.w1.weight", 300, 64)))
        for (rule in listOf(padding, AnimaGguf.rule)) {
            try {
                SafetensorsGguf.plan(src, rule)
                fail("accepted a file that is not this model")
            } catch (_: IOException) {
            }
        }
    }

    @Test
    fun anima29KeepsItsFortyBlocksAndDropsTheRopeTables() {
        // ⭐ Anima 2.9B's shape (1.6.186): `net.` names, a block past the 2B's 28, and the RoPE buffers the 2B lacks.
        val src = safetensors(listOf(
            t("net.llm_adapter.out_proj.weight", 64, 64),
            t("net.blocks.39.mlp.layer1.weight", 64, 64),
            t("net.pos_embedder.seq", 256),
            t("net.pos_embedder.dim_spatial_range", 21),
            t("net.final_layer.linear.weight", 64, 64),
        ))
        val (plan, _) = SafetensorsGguf.plan(src, AnimaGguf.rule)
        assertEquals(listOf("blocks.39.mlp.layer1.weight", "final_layer.linear.weight", "llm_adapter.out_proj.weight"), plan.map { it.name })
        assertEquals(SafetensorsGguf.Q8_0, plan.first().type)
    }

    /**
     * ⚠ Opt-in, on the PC: the REAL 2.9B through the phone's converter, against [AnimaGguf.ANIMA_29_PREVIEW_BYTES].
     * Runs only when `app/build/anima29.safetensors` exists (a hard link to the 5.84 GB download); skipped elsewhere.
     */
    @Test
    fun theRealAnima29ConvertsToTheCataloguedSize() {
        val src = File("build/anima29.safetensors")
        org.junit.Assume.assumeTrue(src.isFile)
        val dst = File(tmp.root, "dit.gguf")
        val written = AnimaGguf.convert(src, dst, { _, _ -> }, { false })
        assertEquals(AnimaGguf.ANIMA_29_PREVIEW_BYTES, dst.length())
        assertEquals(dst.length(), written)
        assertTrue(GgufHeader.isComplete(dst))
    }

    /**
     * ⭐ [SafetensorsGguf.convertStream] (an import read once from the picker, [MossGguf]) writes the same size of whole
     * GGUF as [SafetensorsGguf.convert] from a file, with MOSS's types: block weights Q8_0, the embedders F32.
     * ⚠ The tensors are deliberately not in name order in the file, which is what the stream has to follow.
     */
    @Test
    fun aMossStreamConvertsLikeTheFile() {
        val src = safetensors(listOf(
            t("video_embedder.weight", 64, 32),
            t("layers.0.proj.qkv.weight", 96, 64),
            t("shared_block_modulation.weight", 64, 64),
            t("layers.0.norm1.weight", 64),
            t("time_embedding.0.weight", 64, 32),
        ))
        val fromFile = tmp.newFile("file.gguf")
        val fromStream = tmp.newFile("stream.gguf")
        SafetensorsGguf.convert(src, fromFile, MossGguf.rule, { _, _ -> }, { false })
        val written = SafetensorsGguf.convertStream({ src.inputStream() }, fromStream, MossGguf.rule, { _, _ -> }, { false })
        assertEquals(fromFile.length(), fromStream.length())
        assertEquals(fromStream.length(), written)
        assertTrue(GgufHeader.isComplete(fromStream))
        assertEquals(setOf("Q8_0", "F32"), GgufHeader.parse(fromStream.readBytes()).types)
        val (plan, _) = SafetensorsGguf.plan(src, MossGguf.rule)
        val by = plan.associateBy { it.name }
        assertEquals(SafetensorsGguf.Q8_0, by.getValue("layers.0.proj.qkv.weight").type)
        assertEquals(SafetensorsGguf.Q8_0, by.getValue("shared_block_modulation.weight").type)
        assertEquals(SafetensorsGguf.F32, by.getValue("video_embedder.weight").type)
        assertEquals(SafetensorsGguf.F32, by.getValue("time_embedding.0.weight").type)
        assertEquals(SafetensorsGguf.F32, by.getValue("layers.0.norm1.weight").type)
    }

    /**
     * ⭐ What testers' 16-bit imports carried that the writer refused (1.6.343): ComfyUI's `comfy_attention.config` U8
     * settings in a MOSS SFT (Saved #8524, "unsupported dtype U8"), a 0-dim tensor ("Array is empty", Saved #8520), and a
     * bundled VAE beside the DiT. The settings and the VAE are dropped, the scalar becomes a 1-element F32.
     */
    @Test
    fun comfySettingsScalarsAndABundledVaeConvert() {
        class E(val key: String, val dtype: String, val shape: List<Long>, val bytes: ByteArray)
        fun bf16(key: String, vararg shape: Long) = E(key, "BF16", shape.toList(), ByteArray(shape.fold(1L) { a, b -> a * b }.toInt() * 2))
        val entries = listOf(
            bf16("model.diffusion_model.llm_adapter.out_proj.weight", 64, 64),
            bf16("model.diffusion_model.blocks.0.mlp.layer1.weight", 64, 64),
            bf16("model.diffusion_model.blocks.0.logit_scale"),
            E("model.diffusion_model.blocks.0.comfy_attention.config", "U8", listOf(5L), "{\"a\"}".toByteArray()),
            bf16("first_stage_model.decoder.conv_in.weight", 32, 16, 3, 3),
        )
        val header = JSONObject()
        var off = 0L
        for (e in entries) {
            header.put(e.key, JSONObject().put("dtype", e.dtype).put("shape", JSONArray(e.shape)).put("data_offsets", JSONArray(listOf(off, off + e.bytes.size))))
            off += e.bytes.size
        }
        val h = header.toString().toByteArray()
        val src = tmp.newFile("bundled.safetensors")
        src.outputStream().use { out ->
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array())
            out.write(h)
            for (e in entries) out.write(e.bytes)
        }
        val (plan, _) = SafetensorsGguf.plan(src, AnimaGguf.rule)
        assertEquals(listOf("blocks.0.logit_scale", "blocks.0.mlp.layer1.weight", "llm_adapter.out_proj.weight"), plan.map { it.name })
        assertEquals(SafetensorsGguf.F32, plan.first().type)
        val dst = tmp.newFile("bundled.gguf")
        SafetensorsGguf.convertStream({ src.inputStream() }, dst, AnimaGguf.rule, { _, _ -> }, { false })
        assertTrue(GgufHeader.isComplete(dst))
        // ⚠ The MOSS rule too: its own `comfy_quant` skip is a name test; the U8 test covers what it missed.
        assertTrue(SafetensorsGguf.comfySettings("model.diffusion_model.layers.3.comfy_attention.config", JSONObject().put("dtype", "U8")))
        assertTrue(!SafetensorsGguf.comfySettings("model.diffusion_model.layers.3.attn.weight", JSONObject().put("dtype", "U8")))
    }

    /**
     * ⚠ A stream that ends before its header's data says how far it got, not "import failed: null" (a tester's
     * 10.16 GB fp16 MOSS import, 2026-10-24: a bare EOFException, most likely a copy still downloading).
     */
    @Test
    fun aCutStreamSaysItIsIncomplete() {
        val src = safetensors(listOf(
            t("video_embedder.weight", 64, 32),
            t("layers.0.proj.qkv.weight", 96, 64),
            t("shared_block_modulation.weight", 64, 64),
            t("layers.0.norm1.weight", 64),
            t("time_embedding.0.weight", 64, 32),
        ))
        val cut = src.readBytes().let { it.copyOf(it.size - 100) }
        val e = runCatching {
            SafetensorsGguf.convertStream({ cut.inputStream() }, tmp.newFile("cut.gguf"), MossGguf.rule, { _, _ -> }, { false })
        }.exceptionOrNull()
        assertTrue("$e", e is java.io.IOException && "incomplete" in e.message.orEmpty() && "GB of" in e.message.orEmpty())
    }

    /** ⭐ Only 16- or 32-bit block weights convert: fp8 is already MOSS-sized, int8 is refused before this. */
    @Test
    fun onlySixteenBitMossConverts() {
        fun head(dtype: String) = JSONObject().put(
            "layers.0.proj.qkv.weight",
            JSONObject().put("dtype", dtype).put("shape", JSONArray(listOf(96, 64))).put("data_offsets", JSONArray(listOf(0, 1))),
        ).toString()
        assertTrue(MossGguf.converts(head("F16")))
        assertTrue(MossGguf.converts(head("BF16")))
        assertEquals(false, MossGguf.converts(head("F8_E4M3")))
        assertEquals(false, MossGguf.converts(head("I8")))
    }

    /**
     * ⭐ GitHub #146: a 16-bit Anima import converts to Q8_0 as MOSS's does; fp8, int8, a mixed file, or a file
     * [AnimaGguf.rule] would refuse (no `llm_adapter`) stays as it was.
     */
    @Test
    fun onlySixteenBitAnimaConverts() {
        fun t(dtype: String, vararg shape: Int) =
            JSONObject().put("dtype", dtype).put("shape", JSONArray(shape.toList())).put("data_offsets", JSONArray(listOf(0, 1)))
        fun head(block: String, adapter: Boolean = true) = JSONObject()
            .put("net.blocks.0.self_attn.q_proj.weight", t(block, 64, 64))
            .put("net.blocks.0.layer_norm.weight", t(block, 64))
            .apply { if (adapter) put("net.llm_adapter.blocks.0.mlp.0.weight", t("BF16", 64, 64)) }
            .toString()
        assertTrue(AnimaGguf.converts(head("BF16")))
        assertTrue(AnimaGguf.converts(head("F16")))
        assertEquals(false, AnimaGguf.converts(head("F8_E4M3")))
        assertEquals(false, AnimaGguf.converts(head("I8")))
        assertEquals(false, AnimaGguf.converts(head("BF16", adapter = false)))
        val mixed = JSONObject(head("BF16")).put("net.blocks.1.self_attn.q_proj.weight", t("F8_E4M3", 64, 64)).toString()
        assertEquals(false, AnimaGguf.converts(mixed))
    }

    /**
     * ⭐ #146's path: the streaming writer with Anima's rule writes the catalogue converter's file, in the source's
     * tensor order (⚠ by design, [aMossStreamConvertsLikeTheFile]): same size, whole, Q8_0 blocks, prefix dropped.
     */
    @Test
    fun animaStreamsLikeTheCatalogueConverter() {
        val src = safetensors(listOf(
            t("model.diffusion_model.llm_adapter.w", 32, 64), t("model.diffusion_model.blocks.0.attn.w", 64, 64),
            t("model.diffusion_model.x_embedder.b", 32),
        ))
        val viaFile = File(tmp.root, "file.gguf").also { AnimaGguf.convert(src, it, { _, _ -> }, { false }) }
        val viaStream = File(tmp.root, "stream.gguf")
        val written = SafetensorsGguf.convertStream({ src.inputStream() }, viaStream, AnimaGguf.rule, { _, _ -> }, { false })
        assertEquals(viaFile.length(), viaStream.length())
        assertEquals(viaStream.length(), written)
        assertTrue(GgufHeader.isComplete(viaStream))
        assertEquals(setOf("Q8_0", "F32"), GgufHeader.parse(viaStream.readBytes()).types)
        val (plan, _) = SafetensorsGguf.plan(src, AnimaGguf.rule)
        assertEquals(SafetensorsGguf.Q8_0, plan.single { it.name == "blocks.0.attn.w" }.type)
    }

    /** ⚠ The real fp8-scaled layout (Realism By Stable Yogi Moss v1.5): half BF16, half fp8. It stays a safetensors. */
    @Test
    fun aMixedFp8ScaledMossDoesNotConvert() {
        fun t(dtype: String, vararg shape: Int) =
            JSONObject().put("dtype", dtype).put("shape", JSONArray(shape.toList())).put("data_offsets", JSONArray(listOf(0, 1)))
        val mixed = JSONObject()
            .put("layers.0.norm.weight", t("BF16", 96, 64))
            .put("layers.0.proj.qkv.weight", t("F8_E4M3", 96, 64))
            .put("layers.0.proj.qkv.weight_scale", t("F32"))
            .put("layers.0.proj.qkv.comfy_quant", t("U8", 27))
            .toString()
        assertEquals(false, MossGguf.converts(mixed))
    }

    /**
     * ⭐ The engine's `Linear` declares a scale as one dimension, and refused `[out, 1]` at launch (Saved #7903). A
     * `comfy_quant` is U8 and stops the writer (Saved #7822). The scale's values must come through untouched.
     */
    @Test
    fun aMossConversionFlattensARowScaleAndDropsTheSettings() {
        val src = safetensors(listOf(
            t("video_embedder.weight", 64, 32),
            t("shared_block_modulation.weight", 64, 64),
            t("layers.0.proj.q.weight", 3, 64),
            t("layers.0.proj.q.weight_scale", 3, 1),
        ))
        val (plan, _) = SafetensorsGguf.plan(src, MossGguf.rule)
        val scale = plan.single { it.name == "layers.0.proj.q.weight_scale" }
        assertEquals(listOf(3L), scale.outShape.toList())
        assertEquals(SafetensorsGguf.F32, scale.type)
        assertEquals("a scale writes as many bytes as it reads", 3L * 4, scale.outBytes)
        val out = tmp.newFile("scale.gguf")
        SafetensorsGguf.convert(src, out, MossGguf.rule, { _, _ -> }, { false })
        assertTrue(out.length() > 0)
        assertEquals("the settings tensor is dropped by name", false, MossGguf.rule.keep("layers.0.proj.q.weight_scale").not())
        assertEquals(false, MossGguf.rule.keep("layers.0.proj.q.comfy_quant"))
    }

    /** The type of a tensor is asked once a call and no more once a number: the numbers are those of the loop before, bit for bit. */
    @Test
    fun theNumbersAreTheSameWhereTheTypeIsAskedOnce() {
        val rnd = java.util.Random(7)
        val widths = mapOf("BF16" to 2, "F16" to 2, "F32" to 4, "I8" to 1, "F8_E4M3" to 1)
        // real rows, rows out, row in, row out: one number, around a block of 32, an odd row, padded rows, no real row, and every 16-bit number once.
        val shapes = listOf(listOf(1, 1, 1, 1), listOf(1, 1, 31, 31), listOf(3, 3, 32, 32), listOf(2, 2, 33, 33), listOf(3, 5, 17, 32), listOf(2, 4, 33, 64),
            listOf(0, 2, 8, 32), listOf(1, 1, 65536, 65536))
        for ((dtype, width) in widths) for ((real, n, rowIn, rowOut) in shapes) {
            val raw = ByteArray(real * rowIn * width).also { rnd.nextBytes(it) }
            if (rowIn == 65536 && width == 2) for (v in 0 until rowIn) { raw[v * 2] = v.toByte(); raw[v * 2 + 1] = (v shr 8).toByte() }
            if (rowIn == 65536 && width == 1) for (v in 0 until rowIn) raw[v] = v.toByte()
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val before = FloatArray(n * rowOut)
            for (i in 0 until real) for (j in 0 until rowIn) {
                val k = (i * rowIn + j)
                before[i * rowOut + j] = when (dtype) {
                    "BF16" -> java.lang.Float.intBitsToFloat((bb.getShort(k * 2).toInt() and 0xFFFF) shl 16)
                    "F16" -> android.util.Half.toFloat(bb.getShort(k * 2))
                    "I8" -> raw[k].toFloat()
                    "F8_E4M3" -> Fp8Widen.LUT[raw[k].toInt() and 0xFF]
                    else -> bb.getFloat(k * width)
                }
            }
            val now = SafetensorsGguf.floats(dtype, raw, real, n, rowIn, rowOut, width)
            assertArrayEquals("$dtype, $real of $n rows, $rowIn to $rowOut", bits(before), bits(now))
            if (rowOut % 32 == 0) {
                assertArrayEquals("$dtype, Q8_0", SafetensorsGguf.q8_0(before), SafetensorsGguf.q8_0(now))
                assertArrayEquals("$dtype, Q4_0", SafetensorsGguf.q4_0(before), SafetensorsGguf.q4_0(now))
            }
        }
    }

    private fun bits(x: FloatArray) = IntArray(x.size) { java.lang.Float.floatToRawIntBits(x[it]) }
}
