package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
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
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * ⭐ [Int8Gguf]: ComfyUI int8 (ConvRot or not) to a Q8_0 GGUF. The rotation against a real MOSS row and its bf16
 * original, and miniature files in both layouts uploads use (settings in `comfy_quant` tensors or in the header,
 * scales before or after their weight).
 */
@RunWith(RobolectricTestRunner::class)
class Int8GgufTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** ⭐ The butterfly is the Kronecker power of H4 / 2, symmetric and orthogonal: twice is the identity. */
    @Test fun hadamardIsTheKroneckerPowerAndItsOwnInverse() {
        val h4 = arrayOf(floatArrayOf(1f, 1f, 1f, -1f), floatArrayOf(1f, 1f, -1f, 1f), floatArrayOf(1f, -1f, 1f, 1f), floatArrayOf(-1f, 1f, 1f, 1f))
        val g = 16
        val x = FloatArray(g) { (it * 37 % 11) - 5f }
        val want = FloatArray(g) { i -> (0 until g).sumOf { j -> (h4[i / 4][j / 4] * h4[i % 4][j % 4] / 4f * x[j]).toDouble() }.toFloat() }
        val y = x.copyOf().also { Int8Gguf.hadamard(it, 0, g) }
        for (i in 0 until g) assertEquals("element $i", want[i], y[i], 1e-5f)
        Int8Gguf.hadamard(y, 0, g)
        for (i in 0 until g) assertEquals(x[i], y[i], 1e-5f)
    }

    /**
     * ⭐ Real weights: row 0 of MOSS SFT's `layers.0.proj.q` from Abiray's int8 ConvRot upload, and the same row of
     * OpenMOSS's bf16 release (both Apache-2.0). Unrotated it is the original to int8's error; not unrotated it is noise.
     */
    @Test fun aRealMossRowUnrotatesToTheOriginal() {
        val bytes = javaClass.getResourceAsStream("/int8/moss_sft_q_row0.bin")!!.readBytes()
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val scale = bb.getFloat(3072)
        val orig = FloatArray(3072) { java.lang.Float.intBitsToFloat((bb.getShort(3076 + it * 2).toInt() and 0xFFFF) shl 16) }
        val rule = Int8Gguf.rule(mapOf("layers.0.proj.q" to Int8Gguf.Module(floatArrayOf(scale), 256)), Family.MOSS)
        val x = FloatArray(3072) { bytes[it].toFloat() }
        val rotated = FloatArray(3072) { x[it] * scale }
        rule.decoded("layers.0.proj.q.weight", 0, x, 1, 3072, 3072)
        assertTrue("unrotated: ${rel(x, orig)}", rel(x, orig) < 0.02)
        assertTrue("still rotated: ${rel(rotated, orig)}", rel(rotated, orig) > 1.0)
        // ⭐ …and as the Q8_0 the GGUF holds.
        assertTrue(rel(q8(x), orig) < 0.02)
    }

    private fun rel(a: FloatArray, b: FloatArray): Double {
        var d = 0.0; var n = 0.0
        for (i in a.indices) { d += (a[i] - b[i]).toDouble() * (a[i] - b[i]); n += b[i].toDouble() * b[i] }
        return sqrt(d / n)
    }

    private fun q8(x: FloatArray): FloatArray = readQ8(SafetensorsGguf.q8_0(x), x.size)

    private fun readQ8(b: ByteArray, n: Int, at: Int = 0): FloatArray {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(n) { i ->
            val o = at + i / 32 * 34
            TemplateLora.halfToFloat(bb.getShort(o)) * b[o + 2 + i % 32]
        }
    }

    private class T(val name: String, val dtype: String, val shape: List<Long>, val data: ByteArray)

    /** A safetensors with the tensors' data in the order given, and [meta] as `__metadata__`. */
    private fun safetensors(tensors: List<T>, meta: JSONObject? = null): File {
        val header = JSONObject()
        meta?.let { header.put("__metadata__", it) }
        var off = 0L
        for (t in tensors) {
            header.put(t.name, JSONObject().put("dtype", t.dtype).put("shape", JSONArray(t.shape)).put("data_offsets", JSONArray(listOf(off, off + t.data.size))))
            off += t.data.size
        }
        val h = header.toString().toByteArray()
        return tmp.newFile().also { f ->
            f.outputStream().use { out ->
                out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array())
                out.write(h)
                for (t in tensors) out.write(t.data)
            }
        }
    }

    private fun f32(v: FloatArray) = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach { b.putFloat(it) } }.array()
    private fun bf16(v: FloatArray) = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach { b.putShort((it.toRawBits() ushr 16).toShort()) } }.array()

    /** ComfyUI's quantization of [w] (rows × cols): rotated per [group] (0: not), one scale per row or one in all. */
    private fun quantize(w: FloatArray, rows: Int, cols: Int, group: Int, perRow: Boolean): Pair<ByteArray, FloatArray> {
        val r = w.copyOf()
        if (group > 0) for (i in 0 until rows) for (g in 0 until cols step group) Int8Gguf.hadamard(r, i * cols + g, group)
        val scales = if (perRow) FloatArray(rows) { i -> (0 until cols).maxOf { abs(r[i * cols + it]) } / 127f }
        else floatArrayOf(r.maxOf { abs(it) } / 127f)
        val q = ByteArray(rows * cols) { k -> Math.rint((r[k] / scales[if (perRow) k / cols else 0]).toDouble()).toInt().coerceIn(-127, 127).toByte() }
        return q to scales
    }

    private val rows = 8
    private val cols = 256
    private val w = FloatArray(rows * cols) { k -> (((k * 7919) % 2003) / 2003f - 0.5f) * 0.1f + if (k % 97 == 0) 0.4f else 0f }

    private fun tensors(group: Int, perRow: Boolean): Map<String, T> {
        val (q, s) = quantize(w, rows, cols, group, perRow)
        return listOf(
            T("blocks.0.attn.wq.weight", "I8", listOf(rows.toLong(), cols.toLong()), q),
            T("blocks.0.attn.wq.weight_scale", "F32", if (perRow) listOf(rows.toLong(), 1L) else emptyList(), f32(s)),
            T("blocks.0.attn.wq.bias", "BF16", listOf(rows.toLong()), bf16(FloatArray(rows) { it.toFloat() })),
            T("blocks.0.norm.weight", "F32", listOf(cols.toLong()), f32(FloatArray(cols) { 1f })),
            T("first.weight", "BF16", listOf(32L, 32L), bf16(FloatArray(1024) { (it % 5).toFloat() })),
        ).associateBy { it.name }
    }

    private fun convert(src: File): File {
        val dst = File(tmp.root, "dit.gguf")
        Int8Gguf.convertStream({ src.inputStream() }, dst, Family.KREA2, { _, _, _ -> }, { false })
        return dst
    }

    /** The GGUF's tensors: name to (type, data offset in the file); the writer's kv are strings and u32s only. */
    private fun table(f: File): Map<String, Pair<String, Int>> {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        fun str(): String = ByteArray(b.long.toInt()).also { b.get(it) }.toString(Charsets.UTF_8)
        b.position(8)
        val n = b.long.toInt()
        val kv = b.long.toInt()
        repeat(kv) { str(); if (b.int == 8) str() else b.int }
        val names = mutableListOf<Triple<String, Int, Long>>()
        repeat(n) {
            val name = str()
            repeat(b.int) { b.long }
            names += Triple(name, b.int, b.long)
        }
        val data = (b.position() + 31) / 32 * 32
        val types = mapOf(0 to "F32", 1 to "F16", 2 to "Q4_0", 8 to "Q8_0", 30 to "BF16")
        return names.associate { (name, type, off) -> name to (types.getValue(type) to (data + off).toInt()) }
    }

    /** ⭐ Settings in `comfy_quant` tensors stored AFTER their weight, as Abiray's MOSS and the Krea 2 upload have them. */
    @Test fun comfyQuantTensorsAfterTheWeight() {
        val t = tensors(256, perRow = true)
        val cq = """{"format": "int8_rowwise", "per_row": true, "convrot": true, "convrot_groupsize": 256}""".toByteArray()
        val src = safetensors(listOf(t.getValue("blocks.0.attn.wq.weight"), t.getValue("blocks.0.attn.wq.bias"), t.getValue("first.weight"),
            t.getValue("blocks.0.norm.weight"), t.getValue("blocks.0.attn.wq.weight_scale"),
            T("blocks.0.attn.wq.comfy_quant", "U8", listOf(cq.size.toLong()), cq)))
        val dst = convert(src)
        assertTrue(GgufHeader.isComplete(dst))
        val tab = table(dst)
        // ⚠ The scale and settings are gone: a `weight_scale` left in would be multiplied in again by the engine.
        assertEquals(setOf("blocks.0.attn.wq.weight", "blocks.0.attn.wq.bias", "blocks.0.norm.weight", "first.weight"), tab.keys)
        assertEquals("Q8_0", tab.getValue("blocks.0.attn.wq.weight").first)
        assertEquals("BF16", tab.getValue("blocks.0.attn.wq.bias").first)
        assertEquals("F32", tab.getValue("blocks.0.norm.weight").first)
        val got = readQ8(dst.readBytes(), rows * cols, tab.getValue("blocks.0.attn.wq.weight").second)
        assertTrue("error ${rel(got, w)}", rel(got, w) < 0.02)
    }

    /** ⭐ Settings in the header's `_quantization_metadata` and scales before the weight (toxicdog's MOSS Turbo). */
    @Test fun headerMetadataAndScalesFirst() {
        val t = tensors(256, perRow = true)
        val meta = JSONObject().put("_quantization_metadata",
            """{"format_version": "1.0", "layers": {"blocks.0.attn.wq": {"format": "int8_tensorwise", "convrot": true, "convrot_groupsize": 256}}}""")
        val src = safetensors(listOf(t.getValue("blocks.0.attn.wq.weight_scale"), t.getValue("blocks.0.norm.weight"),
            t.getValue("blocks.0.attn.wq.weight"), t.getValue("blocks.0.attn.wq.bias"), t.getValue("first.weight")), meta)
        val dst = convert(src)
        val tab = table(dst)
        val got = readQ8(dst.readBytes(), rows * cols, tab.getValue("blocks.0.attn.wq.weight").second)
        assertTrue("error ${rel(got, w)}", rel(got, w) < 0.02)
    }

    /**
     * ⭐ Plain `int8_tensorwise`: no rotation, one scale for the tensor, no settings at all. Against the int8 values
     * themselves: one scale over these outliers costs int8 2% by itself; Q8_0's own requantization adds 0.8%.
     */
    @Test fun plainTensorwiseWithOneScale() {
        val t = tensors(0, perRow = false)
        val src = safetensors(t.values.toList())
        val dst = convert(src)
        val tab = table(dst)
        val got = readQ8(dst.readBytes(), rows * cols, tab.getValue("blocks.0.attn.wq.weight").second)
        val (q, s) = quantize(w, rows, cols, 0, false)
        val int8 = FloatArray(q.size) { q[it] * s[0] }
        assertTrue("error ${rel(got, int8)}", rel(got, int8) < 0.01)
    }

    /**
     * ⭐ Weights under `model.diffusion_model.`, their `comfy_quant` WITHOUT it, settings in the header as well (Star
     * Ultimate Model Converter: Jib Mix Moss Realistic's int8 file, Saved #7442). The bare U8 settings must go too.
     */
    @Test fun unprefixedComfyQuantBesidePrefixedWeights() {
        val t = tensors(256, perRow = true)
        val p = "model.diffusion_model."
        val cq = """{"format": "int8_tensorwise", "convrot": true, "convrot_groupsize": 256}""".toByteArray()
        val meta = JSONObject().put("_quantization_metadata",
            """{"format_version": "1.0", "layers": {"blocks.0.attn.wq": {"format": "int8_tensorwise", "convrot": true, "convrot_groupsize": 256}}}""")
        val src = safetensors(listOf(
            t.getValue("blocks.0.attn.wq.weight").let { T(p + it.name, it.dtype, it.shape, it.data) },
            t.getValue("blocks.0.attn.wq.weight_scale").let { T(p + it.name, it.dtype, it.shape, it.data) },
            t.getValue("blocks.0.norm.weight").let { T(p + it.name, it.dtype, it.shape, it.data) },
            T("blocks.0.attn.wq.comfy_quant", "U8", listOf(cq.size.toLong()), cq)), meta)
        val dst = convert(src)
        val tab = table(dst)
        assertEquals(setOf(p + "blocks.0.attn.wq.weight", p + "blocks.0.norm.weight"), tab.keys)
        val got = readQ8(dst.readBytes(), rows * cols, tab.getValue(p + "blocks.0.attn.wq.weight").second)
        assertTrue("error ${rel(got, w)}", rel(got, w) < 0.02)
    }

    /** ⚠ Unrotating a file that was not rotated would scramble it: the settings decide, so they must be read. */
    @Test fun aMissingScaleOrAWrongGroupIsRefused() {
        val t = tensors(256, perRow = true)
        try {
            convert(safetensors(listOf(t.getValue("blocks.0.attn.wq.weight"), t.getValue("first.weight"))))
            fail("converted int8 with no scale")
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains("weight_scale"))
        }
        val cq = """{"format": "int8_tensorwise", "convrot": true, "convrot_groupsize": 128}""".toByteArray()
        try {
            convert(safetensors(listOf(t.getValue("blocks.0.attn.wq.weight"), t.getValue("blocks.0.attn.wq.weight_scale"),
                T("blocks.0.attn.wq.comfy_quant", "U8", listOf(cq.size.toLong()), cq))))
            fail("converted a ConvRot group that is not a power of four")
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains("ConvRot group"))
        }
    }

    /** ⭐ FLUX.2 outside the blocks: the engine reads those off the matmul path ([GgufWiden]), so they become F32. */
    @Test fun flux2OutsideTheBlocksIsF32() {
        val (q, s) = quantize(w, rows, cols, 0, true)
        val src = safetensors(listOf(
            T("img_in.weight", "I8", listOf(rows.toLong(), cols.toLong()), q), T("img_in.weight_scale", "F32", listOf(rows.toLong(), 1L), f32(s)),
            T("double_blocks.0.img_attn.qkv.weight", "I8", listOf(rows.toLong(), cols.toLong()), q),
            T("double_blocks.0.img_attn.qkv.weight_scale", "F32", listOf(rows.toLong(), 1L), f32(s)),
        ))
        val dst = File(tmp.root, "flux.gguf")
        Int8Gguf.convertStream({ src.inputStream() }, dst, Family.FLUX2, { _, _, _ -> }, { false })
        val tab = table(dst)
        assertEquals("F32", tab.getValue("img_in.weight").first)
        assertEquals("Q8_0", tab.getValue("double_blocks.0.img_attn.qkv.weight").first)
    }

    // ---- convrot_w4a4: two 4-bit values a byte (TG-065) -------------------------------------------------------

    private fun readQ4(b: ByteArray, n: Int, at: Int): FloatArray {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(n) { i ->
            val o = at + i / 32 * 18
            val byte = b[o + 2 + i % 16].toInt() and 0xFF
            TemplateLora.halfToFloat(bb.getShort(o)) * ((if (i % 32 < 16) byte and 15 else byte ushr 4) - 8)
        }
    }

    /**
     * The format as the Anima and Krea 2 files hold it: [v] rotated per [group], each row rounded to -7..7 times its
     * own scale, the even input in a byte's low half. Returns the bytes, the scales and the floats the file MEANS
     * (codes times scale, rotation undone): what a lossless reader would get.
     */
    private fun pack4(v: FloatArray, rows: Int, cols: Int, group: Int): Triple<ByteArray, FloatArray, FloatArray> {
        val r = v.copyOf()
        for (i in 0 until rows) for (g in 0 until cols step group) Int8Gguf.hadamard(r, i * cols + g, group)
        val scales = FloatArray(rows) { i -> (0 until cols).maxOf { abs(r[i * cols + it]) } / 7f }
        val q = IntArray(rows * cols) { k -> Math.rint((r[k] / scales[k / cols]).toDouble()).toInt().coerceIn(-7, 7) }
        val bytes = ByteArray(rows * cols / 2) { k -> ((q[2 * k] and 15) or ((q[2 * k + 1] and 15) shl 4)).toByte() }
        val means = FloatArray(rows * cols) { k -> q[k] * scales[k / cols] }
        for (i in 0 until rows) for (g in 0 until cols step group) Int8Gguf.hadamard(means, i * cols + g, group)
        return Triple(bytes, scales, means)
    }

    private val w4 = """{"format":"convrot_w4a4","convrot_groupsize":256}""".toByteArray()

    /** ⭐ The Q4_0 writer is ggml's: values that are whole steps of a block whose extreme is -8 steps come back exactly. */
    @Test fun q4_0HoldsItsOwnGridExactly() {
        val d = 0.03125f
        val x = FloatArray(64) { i -> ((i * 5) % 16 - 8) * d * if (i < 32) 1f else -2f }
        val got = readQ4(SafetensorsGguf.q4_0(x), 64, 0)
        for (i in x.indices) assertEquals("value $i", x[i], got[i], 0f)
    }

    /** ⭐ CloverTech's Anima layout: `comfy_quant` tensors after the weights, no `"convrot": true`, half-wide I8. */
    @Test fun aPackedFourBitWeightBecomesQ4_0() {
        val (bytes, scales, means) = pack4(w, rows, cols, 256)
        val src = safetensors(listOf(
            T("blocks.0.attn.wq.weight", "I8", listOf(rows.toLong(), cols / 2L), bytes),
            T("blocks.0.attn.wq.weight_scale", "F32", listOf(rows.toLong()), f32(scales)),
            T("blocks.0.norm.weight", "BF16", listOf(cols.toLong()), bf16(FloatArray(cols) { 1f })),
            T("blocks.0.attn.wq.comfy_quant", "U8", listOf(w4.size.toLong()), w4)))
        val dst = convert(src)
        assertTrue(GgufHeader.isComplete(dst))
        val tab = table(dst)
        assertEquals(setOf("blocks.0.attn.wq.weight", "blocks.0.norm.weight"), tab.keys)
        assertEquals("Q4_0", tab.getValue("blocks.0.attn.wq.weight").first)
        // ⭐ The size the list shows is the file's: 18 bytes for 32 weights, the full width.
        assertEquals(0L, (dst.length() - tab.getValue("blocks.0.attn.wq.weight").second - rows * cols / 32 * 18 - cols * 2) % 32)
        val got = readQ4(dst.readBytes(), rows * cols, tab.getValue("blocks.0.attn.wq.weight").second)
        // ⭐ The Q4_0 of what the file means: unpacked, unrotated and scaled before the one rounding. ⚠ Not value for
        // value: the converter scales after the rotation and this test before, and a last bit moves a rounding tie.
        val want = readQ4(SafetensorsGguf.q4_0(means), rows * cols, 0)
        assertTrue("against the Q4_0 of the file's floats ${rel(got, want)}", rel(got, want) < 0.03)
        assertTrue((got.indices).count { abs(got[it] - want[it]) > 1e-6f } < rows * cols / 50)
        // ⚠ These weights are Q4_0's worst case (flat, one outlier in every third block): 17 % here, 4 to 11 % on Anima's.
        assertTrue("second rounding ${rel(got, means)}", rel(got, means) < 0.2)
        assertTrue("both roundings ${rel(got, w)}", rel(got, w) < 0.3)
        // ⚠ Read as plain int8 (the bug this would be): noise.
        assertTrue(rel(means, w) < 0.2)
    }

    /**
     * ⭐ The values themselves, with no second rounding to hide behind: 48 inputs are not rows of 32, so the weight is
     * written F32, and every one must be the file's own number (group 16, settings in the header as Krea 2's int4 has
     * them, `quant_group_size` and all).
     */
    @Test fun aPackedWeightOffTheGridIsExactInF32() {
        val r = 4; val c = 48
        val v = FloatArray(r * c) { k -> (((k * 131) % 97) / 97f - 0.5f) * 0.2f }
        val (bytes, scales, means) = pack4(v, r, c, 16)
        val meta = JSONObject().put("_quantization_metadata",
            """{"format_version": "1.0", "layers": {"blocks.0.attn.wq": {"format": "convrot_w4a4", "convrot_groupsize": 16, "quant_group_size": 64}}}""")
        val src = safetensors(listOf(
            T("blocks.0.attn.wq.weight_scale", "F32", listOf(r.toLong()), f32(scales)),
            T("blocks.0.attn.wq.weight", "I8", listOf(r.toLong(), c / 2L), bytes)), meta)
        val dst = convert(src)
        val tab = table(dst)
        assertEquals("F32", tab.getValue("blocks.0.attn.wq.weight").first)
        val bb = ByteBuffer.wrap(dst.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val at = tab.getValue("blocks.0.attn.wq.weight").second
        for (k in 0 until r * c) assertEquals("weight $k", means[k], bb.getFloat(at + k * 4), 1e-6f)
        assertTrue("4-bit rounding ${rel(means, v)}", rel(means, v) < 0.2)
    }

    /** ⚠ A group that does not fit the UNPACKED width, or a 4-bit format the import has not seen, is refused by name. */
    @Test fun aPackedWeightItCannotReadIsRefused() {
        val (bytes, scales, _) = pack4(w, rows, cols, 256)
        fun file(settings: String) = safetensors(listOf(
            T("blocks.0.attn.wq.weight", "I8", listOf(rows.toLong(), cols / 2L), bytes),
            T("blocks.0.attn.wq.weight_scale", "F32", listOf(rows.toLong()), f32(scales)),
            T("blocks.0.attn.wq.comfy_quant", "U8", listOf(settings.length.toLong()), settings.toByteArray())))
        for ((settings, says) in listOf(
            """{"format":"convrot_w4a4","convrot_groupsize":1024}""" to "ConvRot group",
            """{"format":"convrot_w4a4"}""" to "ConvRot group",
            """{"format":"asym_w4a8_int8","convrot_groupsize":256}""" to "asym_w4a8_int8",
        )) try {
            convert(file(settings))
            fail("converted $settings")
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains(says))
        }
        // ⚠ Nothing half-made is left for a retry to trip on: the import writes `.part` and deletes its folder.
    }

    /**
     * ⚠ Opt-in, on the PC: a REAL int8 ConvRot DiT through the phone's converter. Runs only when
     * `app/build/int8.safetensors` exists (a hard link to the download), and writes `app/build/int8.gguf`.
     */
    @Test fun theRealFileConverts() {
        val src = File("build/int8.safetensors")
        org.junit.Assume.assumeTrue(src.isFile)
        val dst = File("build/int8.gguf")
        val written = Int8Gguf.convertStream({ src.inputStream() }, dst, null, { _, _, _ -> }, { false })
        assertEquals(dst.length(), written)
        assertTrue(GgufHeader.isComplete(dst))
    }
}
