package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/** ⭐ A LoHa stopped the engine on a quantized model; [LoraLoha] writes it as the plain LoRA it equals. */
@RunWith(RobolectricTestRunner::class)
class LoraLohaTest {
    private val rnd = Random(3)
    private val nOut = 24
    private val nIn = 40
    private fun gauss(n: Int, s: Float) = FloatArray(n) { (rnd.nextGaussian() * s).toFloat() }
    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun f32(x: FloatArray) = le(x.size * 4).also { b -> x.forEach { b.putFloat(it) } }.array()

    private fun write(f: File, tensors: List<Triple<String, List<Int>, FloatArray>>) {
        val h = JSONObject()
        var at = 0L
        for ((n, s, x) in tensors) {
            h.put(n, JSONObject().put("dtype", "F32").put("shape", JSONArray(s)).put("data_offsets", JSONArray().put(at).put(at + x.size * 4L)))
            at += x.size * 4L
        }
        val json = h.toString().toByteArray()
        f.outputStream().use { o -> o.write(le(8).putLong(json.size.toLong()).array()); o.write(json); tensors.forEach { o.write(f32(it.third)) } }
    }

    private fun loha(stem: String, r: Int, alpha: Float?, s2: Float = 0.3f): Pair<List<Triple<String, List<Int>, FloatArray>>, FloatArray> {
        val a1 = gauss(nOut * r, 0.02f); val b1 = gauss(r * nIn, 0.01f); val a2 = gauss(nOut * r, s2); val b2 = gauss(r * nIn, 0.01f)
        val delta = FloatArray(nOut * nIn) { k ->
            val o = k / nIn; val i = k % nIn
            var x = 0.0; var y = 0.0
            for (q in 0 until r) { x += a1[o * r + q].toDouble() * b1[q * nIn + i]; y += a2[o * r + q].toDouble() * b2[q * nIn + i] }
            (x * y * (alpha?.div(r) ?: 1f)).toFloat()
        }
        return listOf(
            Triple("$stem.hada_w1_a", listOf(nOut, r), a1), Triple("$stem.hada_w1_b", listOf(r, nIn), b1),
            Triple("$stem.hada_w2_a", listOf(nOut, r), a2), Triple("$stem.hada_w2_b", listOf(r, nIn), b2),
        ) + listOfNotNull(alpha?.let { Triple("$stem.alpha", emptyList(), floatArrayOf(it)) }) to delta
    }

    /** What the engine adds for [stem]: up x down x alpha / rank, the rank from up. */
    private fun applied(f: File, stem: String): FloatArray {
        val all = f.readBytes()
        val len = ByteBuffer.wrap(all, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        val h = JSONObject(String(all, 8, len))
        fun raw(n: String) = h.getJSONObject(n).getJSONArray("data_offsets").let { ByteBuffer.wrap(all, 8 + len + it.getInt(0), it.getInt(1) - it.getInt(0)).order(ByteOrder.LITTLE_ENDIAN) }
        fun halves(n: String) = raw(n).let { b -> FloatArray(b.remaining() / 2) { android.util.Half.toFloat(b.short) } }
        val up = halves("$stem.lora_up.weight"); val down = halves("$stem.lora_down.weight")
        val r = h.getJSONObject("$stem.lora_up.weight").getJSONArray("shape").getInt(1)
        assertEquals(listOf(r, nIn), h.getJSONObject("$stem.lora_down.weight").getJSONArray("shape").let { listOf(it.getInt(0), it.getInt(1)) })
        val s = raw("$stem.alpha").float / r
        return FloatArray(nOut * nIn) { k -> var x = 0.0; for (q in 0 until r) x += up[k / nIn * r + q].toDouble() * down[q * nIn + k % nIn]; (x * s).toFloat() }
    }

    private fun error(a: FloatArray, b: FloatArray): Double {
        var d = 0.0; var n = 0.0
        for (i in a.indices) { d += (a[i] - b[i]).toDouble().let { it * it }; n += b[i].toDouble() * b[i] }
        return sqrt(d / n)
    }

    private fun temp() = File.createTempFile("loha", ".safetensors").apply { deleteOnExit() }

    @Test
    fun theRewriteAddsTheSameChange() {
        val f = temp()
        val (a, da) = loha("diffusion_model.a", 4, 6f)
        val (b, db) = loha("diffusion_model.b", 8, null, s2 = 1e-4f) // factors far below F16's range once multiplied
        val other = gauss(6, 1f)
        write(f, a + b + Triple("diffusion_model.c.lora_up.weight", listOf(3, 2), other))
        assertEquals(LoraLoha.Result.Rewritten(2, 8), LoraLoha.ensure(f))
        assertTrue("alpha 6 of rank 4: ${error(applied(f, "diffusion_model.a"), da)}", error(applied(f, "diffusion_model.a"), da) < 1e-3)
        assertTrue("no alpha: ${error(applied(f, "diffusion_model.b"), db)}", error(applied(f, "diffusion_model.b"), db) < 1e-3)
        assertArrayEquals("a tensor that is no LoHa is copied", f32(other), f.readBytes().takeLast(24).toByteArray())
        assertEquals("the second pass finds nothing to do", LoraLoha.Result.None, LoraLoha.ensure(f))
        assertFalse(File(f.path + ".part").exists())
    }

    @Test
    fun aHighRankIsRefusedAndTheFileKept() {
        val f = temp()
        write(f, loha("diffusion_model.a", 9, 9f).first)
        val before = f.readBytes()
        assertEquals(LoraLoha.Result.TooBig(9), LoraLoha.ensure(f))
        assertArrayEquals(before, f.readBytes())
    }

    @Test
    fun aPlainLoraAndATuckerLohaAreLeftAlone() {
        val f = temp()
        write(f, listOf(Triple("a.lora_up.weight", listOf(3, 2), gauss(6, 1f))))
        assertEquals(LoraLoha.Result.None, LoraLoha.ensure(f))
        write(f, loha("a", 2, 2f).first + Triple("a.hada_t1", listOf(2, 2, 1, 1), gauss(4, 1f)))
        assertEquals(LoraLoha.Result.None, LoraLoha.ensure(f))
    }

    @Test
    fun halvesRoundToNearestEven() {
        val x = FloatArray(4000) { (rnd.nextGaussian() * Math.pow(10.0, -(it % 8).toDouble())).toFloat().coerceIn(-1f, 1f) } + floatArrayOf(0f, 1f, -1f, 6.1035156e-5f, 6.1e-5f, 5.9604645e-8f)
        val b = ByteBuffer.wrap(LoraLoha.halves(x)).order(ByteOrder.LITTLE_ENDIAN)
        for (v in x) { val h = b.short; assertTrue("$v", abs(android.util.Half.toFloat(h) - v) <= abs(android.util.Half.toFloat(android.util.Half.toHalf(v)) - v)) }
    }
}
