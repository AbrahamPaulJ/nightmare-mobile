package com.abrah.nightmare

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * ⭐ Anima's two small control nets (LLLite) as the engine reads them (`dit/312`): ONE file, the sums that do not depend on a picture already
 * done. The scene net (kohya-ss, inpainting v2) is slot 0, the pose net (toyxyz, 3D pose outline) slot 1. Slot 1 reads what slot 0 left, so
 * a product of both ("cross") is in the file too.
 *
 * ⚠ A port of `backend-patches/dit/tests/312-anima-lllite/pack.py`: the same names, shapes and order. What is only copied is the same to the
 * byte; `film_a/g/b.bias` and `cross.*` are sums of floats and may end one step beside numpy's (AnimaPosePackTest).
 */
object AnimaPosePack {
    private const val FORMAT = "nm-anima-lllite"
    private const val MAX_HEADER = 16L shl 20

    /** ⚠ The FILE's bytes from the two published nets, its header among them; the tensors alone are 142,046,720. */
    const val BYTES = 142_156_496L

    /** …and of the pose net's alone, for a pose without a scene to keep: the same picture up to rounding (nm-pose, 2026-12-29). */
    const val POSE_BYTES = 66_996_472L

    private val ATTENTION = listOf("self_attn_q_proj", "self_attn_k_proj", "self_attn_v_proj")
    private val MLP = listOf("mlp_layer1")

    /** A row of the file: written when its turn comes, so only a few matrices are in memory at a time. */
    private class Out(val name: String, val half: Boolean, val shape: List<Int>, val make: () -> FloatArray) {
        val bytes get() = shape.fold(1L) { a, b -> a * b } * if (half) 2 else 4
    }

    private class Net(f: RandomAccessFile) {
        class At(val dtype: String, val shape: List<Int>, val begin: Long, val end: Long)
        private val channel = f.channel
        private val base: Long
        val tensors: Map<String, At>

        init {
            val lead = ByteArray(8).also(f::readFully)
            val n = ByteBuffer.wrap(lead).order(ByteOrder.LITTLE_ENDIAN).long
            if (n !in 2..MAX_HEADER) throw IOException("this is not a .safetensors file (its header claims $n bytes)")
            val h = JSONObject(String(ByteArray(n.toInt()).also(f::readFully), Charsets.UTF_8))
            base = 8 + n
            // ⚠ In the file's own order: JSONObject gives the names back in another on a PC.
            tensors = h.keys().asSequence().filter { it != "__metadata__" }.map { k ->
                val t = h.getJSONObject(k); val s = t.getJSONArray("shape"); val o = t.getJSONArray("data_offsets")
                k to At(t.getString("dtype"), List(s.length()) { s.getInt(it) }, o.getLong(0), o.getLong(1))
            }.sortedBy { it.second.begin }.toMap()
        }

        fun shape(name: String) = tensors[name]?.shape ?: throw IOException("$name is missing")

        fun read(name: String): FloatArray {
            val t = tensors[name] ?: throw IOException("$name is missing")
            val raw = channel.map(FileChannel.MapMode.READ_ONLY, base + t.begin, t.end - t.begin).order(ByteOrder.LITTLE_ENDIAN)
            val n = t.shape.fold(1) { a, b -> a * b }
            return when (t.dtype) {
                "BF16" -> raw.asShortBuffer().let { b -> FloatArray(n) { Float.fromBits(b.get(it).toInt() shl 16) } }
                "F32" -> FloatArray(n).also { raw.asFloatBuffer().get(it) }
                else -> throw IOException("$name is ${t.dtype}, which these nets are not published in")
            }
        }
    }

    /** ⭐ [scene] (null: the pose net alone) and [pose] into [dst]; the bytes written, counted after a sync. ⚠ Blocking, seconds. */
    fun pack(scene: File?, pose: File, dst: File, onProgress: (Long, Long) -> Unit = { _, _ -> }, isCancelled: () -> Boolean = { false }): Long =
        RandomAccessFile(pose, "r").use { b ->
            if (scene == null) write(plan(listOf(null, Net(b))), dst, onProgress, isCancelled)
            else RandomAccessFile(scene, "r").use { a -> write(plan(listOf(Net(a), Net(b))), dst, onProgress, isCancelled) }
        }

    private fun plan(slots: List<Net?>): List<Out> {
        val out = ArrayList<Out>()
        val nets = slots.withIndex().mapNotNull { (s, net) -> net?.let { s to it } }.toMap()
        for ((s, net) in nets) {
            for ((k, t) in net.tensors) if (k.startsWith("lllite_conditioning1.")) out += Out("lllite.cond.s$s." + k.substringAfter('.'), false, t.shape) { net.read(k) }
        }
        fun key(block: Int, target: String, part: String) = "lllite_dit_blocks_${block}_$target.$part"
        val blocks = generateSequence(0) { it + 1 }.takeWhile { n -> nets.values.any { key(n, ATTENTION[0], "up.weight") in it.tensors } }.count()
        if (blocks == 0) throw IOException("no net for Anima's blocks in these files")
        for (n in 0 until blocks) for ((group, targets) in listOf("attn" to ATTENTION, "mlp" to MLP)) {
            val have = nets.keys.filter { key(n, targets[0], "up.weight") in nets[it]!!.tensors }
            if (have.isEmpty()) continue
            val p = "lllite.blocks.$n."
            val (m, dim) = nets[have[0]]!!.shape(key(n, targets[0], "down.weight"))
            val c = nets[have[0]]!!.shape(key(n, targets[0], "mid.weight"))[1] - m
            val parts = targets.size
            for (s in have) {
                val net = nets[s]!!
                if (net.shape(key(n, targets[0], "down.weight")) != listOf(m, dim) || net.shape(key(n, targets[0], "mid.weight")) != listOf(m, c + m)) {
                    throw IOException("the two nets do not fit together at block $n")
                }
                val q = "$p" + "s$s.$group."
                fun joined(make: (String) -> FloatArray): () -> FloatArray = { join(targets.map(make)) }
                fun get(t: String, part: String) = net.read(key(n, t, part))
                out += Out(q + "down.weight", true, listOf(parts * m, dim), joined { get(it, "down.weight") })
                out += Out(q + "down.bias", false, listOf(parts * m), joined { get(it, "down.bias") })
                out += Out(q + "mid.weight", true, listOf(parts * m, parts * m)) { diagonal(targets.map { columns(get(it, "mid.weight"), c + m, c, c + m) }, m) }
                out += Out(q + "film_a.weight", true, listOf(parts * m, c), joined { columns(get(it, "mid.weight"), c + m, 0, c) })
                out += Out(q + "film_a.bias", false, listOf(parts * m), joined { t ->
                    val b = get(t, "mid.bias")
                    product(columns(get(t, "mid.weight"), c + m, 0, c), m, get(t, "depth_embed"), 1).also { r -> for (i in r.indices) r[i] += b[i] }
                })
                for ((name, from, one) in listOf(Triple("film_g", 0, 1f), Triple("film_b", m, 0f))) {
                    fun film(t: String) = get(t, "cond_to_film.weight").copyOfRange(from * c, (from + m) * c)
                    out += Out("$q$name.weight", true, listOf(parts * m, c), joined(::film))
                    out += Out("$q$name.bias", false, listOf(parts * m), joined { t ->
                        val b = get(t, "cond_to_film.bias")
                        product(film(t), m, get(t, "depth_embed"), 1).also { r -> for (i in r.indices) r[i] = r[i] + b[from + i] + one }
                    })
                }
            }
            fun up(s: Int, t: String, part: String) = nets[s]!!.read(key(n, t, "up.$part"))
            if (have.size == 2) { // what slot 1's `down` makes of slot 0's sum
                out += Out(p + "s1.$group.cross.weight", true, listOf(parts * m, parts * m)) { diagonal(targets.map { product(nets[1]!!.read(key(n, it, "down.weight")), m, up(0, it, "weight"), m) }, m) }
                out += Out(p + "s1.$group.cross.bias", false, listOf(parts * m)) { join(targets.map { product(nets[1]!!.read(key(n, it, "down.weight")), m, up(0, it, "bias"), 1) }) }
            }
            for ((i, name) in (if (group == "attn") listOf("q", "k", "v") else listOf("mlp")).withIndex()) {
                val wide = m * have.size + 32 // m of each slot, then each slot's strength for its bias
                out += Out(p + "up_$name.weight", true, listOf(dim, wide)) {
                    FloatArray(dim * wide).also { w ->
                        have.forEachIndexed { j, s ->
                            val u = up(s, targets[i], "weight"); val b = up(s, targets[i], "bias")
                            for (r in 0 until dim) { u.copyInto(w, r * wide + j * m, r * m, (r + 1) * m); w[r * wide + have.size * m + j] = b[r] }
                        }
                    }
                }
            }
        }
        return out
    }

    private fun write(outs: List<Out>, dst: File, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean): Long {
        val head = StringBuilder("{\"__metadata__\":{\"format\":\"$FORMAT\",\"version\":\"1\"}")
        var total = 0L
        for (o in outs) {
            head.append(",\"${o.name}\":{\"dtype\":\"${if (o.half) "F16" else "F32"}\",\"shape\":[${o.shape.joinToString(",")}],\"data_offsets\":[$total,${total + o.bytes}]}")
            total += o.bytes
        }
        head.append('}')
        while (head.length % 8 != 0) head.append(' ')
        val fos = FileOutputStream(dst)
        return BufferedOutputStream(fos, 1 shl 20).use { file ->
            val json = head.toString().toByteArray(Charsets.US_ASCII)
            file.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
            file.write(json)
            var done = 0L
            for (o in outs) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val v = o.make()
                val b = ByteBuffer.allocate(o.bytes.toInt()).order(ByteOrder.LITTLE_ENDIAN)
                if (v.size * (if (o.half) 2L else 4L) != o.bytes) throw IOException("${o.name}: ${v.size} values for ${o.shape}")
                if (o.half) for (x in v) b.putShort(half(x).toShort()) else b.asFloatBuffer().put(v)
                file.write(b.array())
                done += o.bytes
                onProgress(done, total)
            }
            file.flush()
            fos.fd.sync()
            fos.channel.position()
        }
    }

    private fun join(parts: List<FloatArray>): FloatArray = FloatArray(parts.sumOf { it.size }).also { r ->
        var at = 0
        for (p in parts) { p.copyInto(r, at); at += p.size }
    }

    /** Columns [from] until [to] of [a], a matrix [wide] across. */
    private fun columns(a: FloatArray, wide: Int, from: Int, to: Int): FloatArray {
        val n = to - from
        return FloatArray(a.size / wide * n) { a[it / n * wide + from + it % n] }
    }

    /** [parts], each [m] by [m], down the middle of a larger square of zeros. */
    private fun diagonal(parts: List<FloatArray>, m: Int): FloatArray {
        val n = parts.size * m
        return FloatArray(n * n).also { r -> parts.forEachIndexed { i, p -> for (y in 0 until m) p.copyInto(r, (i * m + y) * n + i * m, y * m, (y + 1) * m) } }
    }

    /** [a] ([rows] by k) times [b] (k by [cols]). */
    private fun product(a: FloatArray, rows: Int, b: FloatArray, cols: Int): FloatArray {
        val k = a.size / rows
        val out = FloatArray(rows * cols)
        val sum = DoubleArray(cols)
        for (r in 0 until rows) {
            sum.fill(0.0)
            for (i in 0 until k) { val x = a[r * k + i].toDouble(); for (c in 0 until cols) sum[c] += x * b[i * cols + c] }
            for (c in 0 until cols) out[r * cols + c] = sum[c].toFloat()
        }
        return out
    }

    /** float32 to float16, half to even, as numpy casts. */
    internal fun half(x: Float): Int {
        val u = x.toRawBits()
        val sign = (u ushr 16) and 0x8000
        val a = u and 0x7FFFFFFF
        if (a > 0x7F800000) return sign or 0x7E00
        if (a >= 0x477FF000) return sign or 0x7C00
        if (a >= 0x38800000) { // a normal number there
            val v = a - 0x38000000
            return sign or ((v + 0xFFF + ((v ushr 13) and 1)) ushr 13)
        }
        if (a < 0x33000000) return sign
        val shift = 126 - (a ushr 23)
        val m = (a and 0x7FFFFF) or 0x800000
        val r = m ushr shift
        val rest = m and ((1 shl shift) - 1)
        val middle = 1 shl (shift - 1)
        return sign or (r + if (rest > middle || (rest == middle && r and 1 == 1)) 1 else 0)
    }
}
