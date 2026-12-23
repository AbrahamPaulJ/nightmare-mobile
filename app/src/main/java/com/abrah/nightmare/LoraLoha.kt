package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * ⭐⭐ A LoHa rewritten as the plain LoRA it equals, once, in place, before the DiT engine sees the file.
 *
 * ⚠⚠ Why (engine patch 219's measurements, 2026-12-23): a LoHa's change to a layer is `(A1 B1) * (A2 B2)`, element by element. The engine
 * can only build that whole matrix, in f32, for every layer in every step: on a quantized model it stopped the engine, and with
 * the cast patched in Anima took about 41 s a step against 2. But the same change is EXACTLY a plain LoRA of rank r1 x r2: its up
 * columns are the products of a column of A1 and one of A2, its down rows the products of a row of B1 and one of B2. That goes
 * down the engine's fast route.
 *
 * ⚠ The rank multiplies, and so do memory and time: [MAX_RANK] 8 gives 64 (184 MB on Anima's 280 layers), 16 would give 256 (734 MB).
 * Above it the file is left alone and [Result.TooBig] says so. ⚠ A Tucker LoHa (`hada_t1`, convolutions) is not one of these: left alone.
 * ⚠ F16, each matrix scaled to a largest value of 1 with the scale in its `alpha`: a product of two small factors would sink into F16's
 * coarse end otherwise. ⚠ Written to a `.part` and renamed, as [LoraClean] does.
 */
object LoraLoha {
    const val MAX_RANK = 8

    sealed interface Result {
        /** No LoHa in it, or one this cannot rewrite (Tucker): the engine gets the file as it is. */
        data object None : Result
        data class Rewritten(val layers: Int, val rank: Int) : Result
        data class TooBig(val rank: Int) : Result
    }

    private val PARTS = listOf("hada_w1_a", "hada_w1_b", "hada_w2_a", "hada_w2_b")

    private class T(val name: String, val dtype: String, val shape: List<Int>, val at: Long, val bytes: Long)

    /** ⚠ Blocking: off the main thread. */
    fun ensure(file: File): Result {
        if (!file.isFile || !file.name.endsWith(".safetensors", ignoreCase = true)) return Result.None
        val (headerLen, header) = LoraClean.readHeader(file) ?: return Result.None
        val all = header.keys().asSequence().filter { it != "__metadata__" }.associateWith { k ->
            val o = header.getJSONObject(k)
            val s = o.getJSONArray("shape")
            val d = o.getJSONArray("data_offsets")
            T(k, o.getString("dtype"), List(s.length()) { s.getInt(it) }, d.getLong(0), d.getLong(1) - d.getLong(0))
        }
        val stems = all.keys.mapNotNull { k -> k.takeIf { ".hada_w1_a" in it }?.substringBefore(".hada_w1_a") }
            .filter { stem -> PARTS.all { p -> part(all, stem, p)?.let { it.shape.size == 2 && it.dtype in WIDTH } == true } && all.keys.none { it.startsWith("$stem.hada_t") } }
        if (stems.isEmpty()) return Result.None
        val rank = stems.maxOf { s -> maxOf(part(all, s, "hada_w1_a")!!.shape[1], part(all, s, "hada_w2_a")!!.shape[1]) }
        if (rank > MAX_RANK) return Result.TooBig(rank)

        val gone = HashSet<String>()
        val out = JSONObject()
        header.optJSONObject("__metadata__")?.let { out.put("__metadata__", it) }
        var at = 0L
        fun entry(name: String, dtype: String, shape: List<Int>, bytes: Long) {
            out.put(name, JSONObject().put("dtype", dtype).put("shape", JSONArray(shape)).put("data_offsets", JSONArray().put(at).put(at + bytes)))
            at += bytes
        }
        for (s in stems) {
            val (a1, b1, a2, b2) = PARTS.map { part(all, s, it)!! }
            require(a1.shape[0] == a2.shape[0] && b1.shape[1] == b2.shape[1] && a1.shape[1] == b1.shape[0] && a2.shape[1] == b2.shape[0]) { "${file.name}: '$s' has factors that do not fit each other" }
            val r = a1.shape[1] * a2.shape[1]
            entry("$s.lora_up.weight", "F16", listOf(a1.shape[0], r), 2L * a1.shape[0] * r)
            entry("$s.lora_down.weight", "F16", listOf(r, b1.shape[1]), 2L * r * b1.shape[1])
            entry("$s.alpha", "F32", emptyList(), 4)
            PARTS.forEach { gone += part(all, s, it)!!.name }
            gone += "$s.alpha"
        }
        val kept = all.values.filter { it.name !in gone }.sortedBy { it.at }
        kept.forEach { entry(it.name, it.dtype, it.shape, it.bytes) }
        var json = out.toString().toByteArray()
        val pad = (8 - json.size % 8) % 8
        if (pad > 0) json += ByteArray(pad) { ' '.code.toByte() }

        val tmp = File(file.parentFile, file.name + ".part")
        try {
            RandomAccessFile(file, "r").use { src ->
                fun read(t: T): FloatArray {
                    require(t.bytes == t.shape.fold(1L) { n, d -> n * d } * WIDTH.getValue(t.dtype)) { "${file.name}: '${t.name}' has the wrong size" }
                    val raw = ByteArray(t.bytes.toInt())
                    src.seek(8L + headerLen + t.at)
                    src.readFully(raw)
                    return floats(raw, t.dtype)
                }
                tmp.outputStream().buffered(1 shl 20).use { dst ->
                    dst.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
                    dst.write(json)
                    for (s in stems) {
                        val (a1, b1, a2, b2) = PARTS.map { part(all, s, it)!! }
                        val r1 = a1.shape[1]
                        val r2 = a2.shape[1]
                        val (up, down) = plain(read(a1), read(b1), read(a2), read(b2), r1, r2)
                        val su = unit(up)
                        val sd = unit(down)
                        // The engine multiplies by alpha / rank: the LoHa's own alpha / r1 (1 without one), our two scales, times the new rank.
                        val scale = all["$s.alpha"]?.let { read(it)[0] / r1 } ?: 1f
                        dst.write(halves(up))
                        dst.write(halves(down))
                        dst.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(scale * su * sd * r1 * r2).array())
                    }
                    val buf = ByteArray(1 shl 20)
                    for (t in kept) {
                        src.seek(8L + headerLen + t.at)
                        var left = t.bytes
                        while (left > 0) {
                            val n = minOf(left, buf.size.toLong()).toInt()
                            src.readFully(buf, 0, n)
                            dst.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
            }
            if (!tmp.renameTo(file)) tmp.copyTo(file, overwrite = true)
        } finally {
            tmp.delete()
        }
        return Result.Rewritten(stems.size, rank)
    }

    /** ⭐ [ensure] for a node's run: says what it did, and refuses a LoHa of too high a rank by name. */
    internal fun forNode(ctx: NodeCtx, file: File) {
        when (val r = runCatching { ensure(file) }.getOrDefault(Result.None)) {
            is Result.Rewritten -> ctx.say("  ${file.name}: a LoHa of rank ${r.rank}, rewritten as a plain LoRA, once")
            is Result.TooBig -> throw IllegalStateException(ctx.text(R.string.run_loha_too_big, TOO_BIG, file.name.removeSuffix(".safetensors"), r.rank, MAX_RANK))
            Result.None -> Unit
        }
    }

    private const val TOO_BIG = "LoRA \"%1\$s\" is a LoHa of rank %2\$d. This model takes a LoHa up to rank %3\$d"

    internal fun tooBig(file: File, rank: Int): String = TOO_BIG.format(file.name.removeSuffix(".safetensors"), rank, MAX_RANK)

    /** `<stem>.hada_w1_a`, or with a trailing `.weight`, as some trainers write it. */
    private fun part(all: Map<String, T>, stem: String, p: String): T? = all["$stem.$p"] ?: all["$stem.$p.weight"]

    /** ⭐ Pure: up [out x r1 r2] and down [r1 r2 x in], row by row, whose product is `(a1 b1) * (a2 b2)`. */
    internal fun plain(a1: FloatArray, b1: FloatArray, a2: FloatArray, b2: FloatArray, r1: Int, r2: Int): Pair<FloatArray, FloatArray> {
        val r = r1 * r2
        val nOut = a1.size / r1
        val nIn = b1.size / r1
        val up = FloatArray(nOut * r)
        for (o in 0 until nOut) for (i in 0 until r1) for (j in 0 until r2) up[o * r + i * r2 + j] = a1[o * r1 + i] * a2[o * r2 + j]
        val down = FloatArray(r * nIn)
        for (i in 0 until r1) for (j in 0 until r2) for (n in 0 until nIn) down[(i * r2 + j) * nIn + n] = b1[i * nIn + n] * b2[j * nIn + n]
        return up to down
    }

    /** Scales [x] in place to a largest value of 1; what it was divided by. */
    private fun unit(x: FloatArray): Float {
        var m = 0f
        for (v in x) m = maxOf(m, abs(v))
        if (m == 0f || !m.isFinite()) return 1f
        for (i in x.indices) x[i] /= m
        return m
    }

    private val WIDTH = mapOf("F32" to 4, "F16" to 2, "BF16" to 2, "F64" to 8)

    private fun floats(raw: ByteArray, dtype: String): FloatArray {
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(raw.size / WIDTH.getValue(dtype)) {
            when (dtype) {
                "F32" -> b.float
                "F64" -> b.double.toFloat()
                "BF16" -> Float.fromBits((b.short.toInt() and 0xFFFF) shl 16)
                else -> half(b.short.toInt() and 0xFFFF)
            }
        }
    }

    private fun half(h: Int): Float {
        val e = (h ushr 10) and 0x1F
        val m = h and 0x3FF
        val v = when (e) {
            0 -> m * (1f / (1 shl 24))
            31 -> if (m == 0) Float.POSITIVE_INFINITY else Float.NaN
            else -> Float.fromBits(((e + 112) shl 23) or (m shl 13))
        }
        return if (h and 0x8000 != 0) -v else v
    }

    /** [x], all within -1 to 1, as F16, rounded to nearest even. */
    internal fun halves(x: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(x.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in x) {
            val a = abs(v)
            val h = if (a < 6.1035156e-5f) Math.rint(a.toDouble() * (1 shl 24)).toInt() // subnormal; 1024 is the first normal
            else { val bits = a.toRawBits() - (112 shl 23); (bits + 0xFFF + ((bits ushr 13) and 1)) ushr 13 }
            b.putShort((if (v < 0) h or 0x8000 else h).toShort())
        }
        return b.array()
    }
}
