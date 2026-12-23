package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ An fp8 DiT's NON-matmul fp8 tensors, made `F32` while the import copies the file.
 *
 * ⚠⚠ Why (a tester, 2026-10-19, `krea2Turbo4Step_v10` on a realme SM8750): the engine keeps `F8_E4M3` native, which
 * only the HTP's matmul runs; ggml-cpu has no fp8 at all, so an fp8 tensor any other op reads lands on the CPU and
 * aborts in `dup` (`ops.cpp:571`). The fp8 files that work (the built-in Klein 4B, Z-Image KJ) keep only 2-D matmul
 * weights in fp8 and every 1-D tensor in BF16/F32; that merge had its norm scales, `mod.lin`, `last.modulation.lin`
 * [2, 6144] and `txtfusion.projector.weight` [1, 12] in fp8 too. ⇒ Those become `F32` with the same values; the
 * matmul weights stay fp8, byte for byte (the user's call, 2026-10-21, over a whole-model Q4 conversion).
 *
 * ⭐ **`F8_E5M2` too** (a tester's Klein 9B "pruned_fp8", 1.6.214, 2026-10-22: `unsupported dtype 'F8_E5M2'` at launch): our
 * engine's safetensors reader maps E5M2 to no ggml type at all. Its non-matmul tensors become `F32` (exact: E5M2 is the
 * top byte of an fp16); its matmul weights become `F8_E4M3` by nearest rounding, the same size. Exact from 2^-6 to 448
 * (E4M3 has one more mantissa bit); below 2^-6 they land on E4M3's subnormal grid, as any unscaled `fp8_e4m3fn` cast
 * of the same weights would. ⚠ Not scaled: a per-tensor scale needs the engine to apply it on every path (fused ones too).
 *
 * ⭐ **Matmul weights the engine feeds a 3-D input become `F16`** (Saved #9318, 1.6.409, `lustify-v10-krea-turbo-fp8` on
 * a OnePlus SM8750: exit 134, `ggml-cpu/ops.cpp:571` as segment 1 `krea2.blocks.0` ran). Krea 2's text fusion runs its two
 * `txtfusion.layerwise_blocks` over `[2560, 12 layers, tokens]`; ggml-hexagon takes an fp8 matmul only when the input's
 * third dim is 1 (`ggml_hexagon_supported_mul_mat`: "no broadcasting"), so the engine's `Linear` casts the weight to BF16
 * instead, a CPY the NPU does not offer, and ggml-cpu's `dup` has no fp8 source: abort. Every fp8 Krea 2 on v79+ stopped
 * there, t2i too (below v79 [Fp8Q8Gguf] made them Q8_0, which the CPU runs). `F16` holds every E4M3 and E5M2 value
 * exactly, half the size of `F32` (2 x 86 M weights: 344 MB instead of 688). The other 28 blocks and the refiner blocks
 * see a 2-D input and stay fp8.
 *
 * ⚠ During the copy the import makes anyway, from a stream: no second pass over 12 GB and no second copy on disk.
 */
object Fp8Widen {

    private const val F8 = "F8_E4M3"
    private const val E5M2 = "F8_E5M2"

    /** What the copy does to one tensor. */
    internal enum class Act { F32, F16, E4M3 }

    /**
     * ⭐ Matmul weights whose Linear the engine runs on a 3-D input (one matrix per layer of the text encoder), where
     * the NPU has no fp8 kernel and the CPU no fp8 at all. ⚠ A name, not a family: no other importable family has it
     * (Iris's layerwise text blocks are built in, never imported).
     */
    private val BATCHED_INPUT = Regex("""(^|\.)txtfusion\.layerwise_blocks\.""")

    internal fun batchedInput(name: String): Boolean = BATCHED_INPUT.containsMatchIn(name)

    /** ⚠ ComfyUI's scaled-fp8 marker: the engine never reads it, so it is left exactly as it was. */
    private const val MARKER = "scaled_fp8"

    /** ⚠ Larger than any real checkpoint header (tens of KB); anything bigger is not one. */
    private const val MAX_HEADER = 64L shl 20

    /** ⭐ Whether an fp8 tensor of this [shape] becomes F32: everything but a matmul weight the HTP's fp8 path takes. */
    internal fun widens(name: String, dtype: String, shape: List<Long>): Boolean = actOf(name, dtype, shape) == Act.F32

    /** ⭐ [Act] for one tensor, or null to copy it as it is. */
    internal fun actOf(name: String, dtype: String, shape: List<Long>): Act? {
        // ⚠ The marker's VALUE is never read, but its dtype is: an E5M2 marker alone stopped a KJ Z-Image at load
        // (`unsupported dtype 'F8_E5M2' (tensor 'scaled_fp8')`, the S25, 1.6.215's first build).
        if (name == MARKER) return if (dtype == E5M2) Act.E4M3 else null
        if (dtype != F8 && dtype != E5M2) return null
        val matmul = shape.size == 2 && shape[1] % 32 == 0L && shape[1] > 0 && shape[0] >= 32
        return when {
            !matmul -> Act.F32
            batchedInput(name) -> Act.F16
            dtype == E5M2 -> Act.E4M3
            else -> null
        }
    }

    /**
     * ⭐ How many bytes [copy] would ADD to a file with this header, or 0 when it would copy it unchanged: an import
     * made before one of the rules here existed is not 0 ([CustomModels.refreshFp8], Saved #9318).
     */
    internal fun grows(headerJson: String): Long = runCatching {
        val h = JSONObject(headerJson)
        var grow = 0L
        var changes = false
        for (k in h.keys()) {
            val t = h.optJSONObject(k) ?: continue
            if (k == "__metadata__" || !t.has("shape")) continue
            val act = actOf(k, t.optString("dtype"), shapeOf(t)) ?: continue
            changes = true
            val o = t.optJSONArray("data_offsets") ?: continue
            val n = o.optLong(1) - o.optLong(0)
            grow += when (act) { Act.F32 -> 3 * n; Act.F16 -> n; Act.E4M3 -> 0L }
        }
        // ⚠ An E5M2-only file grows by nothing and still changes: 1 byte says so.
        if (changes) maxOf(grow, 1L) else 0L
    }.getOrDefault(0L)

    /**
     * ⭐ Copies a `.safetensors` from [input] to [out], widening what [widens] says. Returns how many tensors it
     * widened; 0 means the bytes went across unchanged. [onBytes] gets the bytes READ so far.
     */
    fun copy(input: InputStream, out: OutputStream, onBytes: (Long) -> Unit = {}, isCancelled: () -> Boolean = { false }): Int {
        val lenBytes = ByteArray(8)
        if (input.readUpTo(lenBytes) != 8) throw EOFException("this file is too small to be a checkpoint")
        val headerLen = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).long
        if (headerLen !in 2..MAX_HEADER) throw java.io.IOException("this is not a .safetensors file (its header claims $headerLen bytes)")
        val headerBytes = ByteArray(headerLen.toInt())
        if (input.readUpTo(headerBytes).toLong() != headerLen) throw EOFException("the file ends inside its header")
        var read = 8L + headerLen
        val header = JSONObject(String(headerBytes, Charsets.UTF_8))
        val entries = header.keys().asSequence().filter { it != "__metadata__" }
            .mapNotNull { k -> header.optJSONObject(k)?.let { k to it } }.toList()
        // ⚠ Decided BEFORE the offsets are read: a file with nothing to widen is copied as it is, whatever it holds.
        // ⚠ A tensor that states no shape is left alone: the engine decides (`docs/DIT.md` §2e, never refuse on a guess).
        val acts = entries.filter { (_, t) -> t.has("shape") }
            .mapNotNull { (n, t) -> actOf(n, t.optString("dtype"), shapeOf(t))?.let { n to it } }.toMap()
        val wide = acts.keys

        val buf = ByteArray(1 shl 20)
        fun pump(count: Long) {
            var left = count
            while (left > 0) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) throw EOFException("the file ends inside its data")
                out.write(buf, 0, n)
                left -= n
                read += n
                onBytes(read)
            }
        }
        if (wide.isEmpty()) {
            out.write(lenBytes)
            out.write(headerBytes)
            while (true) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                read += n
                onBytes(read)
            }
            // ⭐ Audit A02-5: a download cut short imported as "ready to use" and failed at the first Run. ⚠ Only when every
            // entry says where it lies: a table that does not is copied as it is.
            val ends = entries.map { (_, t) -> t.optJSONArray("data_offsets")?.takeIf { it.length() == 2 }?.optLong(1, -1L) ?: -1L }
            if (ends.isNotEmpty() && ends.none { it < 0 } && read < 8L + headerLen + ends.max()) throw EOFException("the file ends inside its data")
            return 0
        }

        if (entries.any { (_, t) -> t.optJSONArray("data_offsets")?.length() != 2 }) {
            throw java.io.IOException("this checkpoint's tensor table has an entry without its place in the file")
        }
        val tensors = entries.sortedBy { (_, t) -> t.getJSONArray("data_offsets").getLong(0) }
        val newHeader = JSONObject()
        header.optJSONObject("__metadata__")?.let { newHeader.put("__metadata__", it) }
        var at = 0L
        for ((name, t) in tensors) {
            val (b, e) = t.getJSONArray("data_offsets").let { it.getLong(0) to it.getLong(1) }
            // ⚠ Checked before anything is written: `e < b` made a negative size, and the copy below an array of it.
            if (b < 0 || e < b) throw java.io.IOException("tensor '$name' has a broken place in the file ($b..$e)")
            val size = when (acts[name]) { Act.F32 -> (e - b) * 4; Act.F16 -> (e - b) * 2; else -> e - b }
            newHeader.put(name, JSONObject().apply {
                put("dtype", when (acts[name]) { Act.F32 -> "F32"; Act.F16 -> "F16"; Act.E4M3 -> F8; null -> t.getString("dtype") })
                put("shape", t.getJSONArray("shape"))
                put("data_offsets", JSONArray().put(at).put(at + size))
            })
            at += size
        }
        var json = newHeader.toString().toByteArray()
        // ⚠ Padded to 8 bytes with spaces, as the format recommends ([LoraClean] does the same).
        val pad = (8 - json.size % 8) % 8
        if (pad > 0) json += ByteArray(pad) { ' '.code.toByte() }
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
        out.write(json)

        // ⚠ In FILE order, front to back: a stream cannot seek. A gap between tensors is skipped, never copied.
        var pos = 0L
        for ((name, t) in tensors) {
            val (b, e) = t.getJSONArray("data_offsets").let { it.getLong(0) to it.getLong(1) }
            if (b < pos) throw java.io.IOException("tensor '$name' overlaps the one before it")
            if (b > pos) {
                input.skipExactly(b - pos)
                read += b - pos
            }
            val act = acts[name]
            if (act != null) {
                val e5m2 = t.optString("dtype") == E5M2
                // ⚠ In slabs (one byte per element), never the whole tensor: a big one plus its 4x F32 copy was an
                // OutOfMemoryError, an Error the import's `catch (e: Exception)` does not see.
                var left = e - b
                while (left > 0) {
                    if (isCancelled()) throw ModelInstaller.Cancelled()
                    val n = minOf(left, buf.size.toLong()).toInt()
                    if (input.readUpTo(buf, 0, n) != n) throw EOFException("the file ends inside '$name'")
                    if (act == Act.F32) out.write(toF32(buf, n, e5m2))
                    else if (act == Act.F16) out.write(toF16(buf, n, e5m2))
                    else { for (i in 0 until n) buf[i] = E5M2_TO_E4M3[buf[i].toInt() and 0xFF]; out.write(buf, 0, n) }
                    left -= n
                    read += n
                    onBytes(read)
                }
            } else pump(e - b)
            pos = e
        }
        return wide.size
    }

    private fun shapeOf(t: JSONObject): List<Long> =
        t.optJSONArray("shape")?.let { a -> List(a.length()) { a.getLong(it) } }.orEmpty()

    /** E4M3 (fn: no infinities, S.1111.111 is NaN), all 256 codes. */
    internal val LUT = FloatArray(256) { code ->
        val sign = if (code and 0x80 != 0) -1f else 1f
        val exp = (code shr 3) and 0xF
        val man = code and 0x7
        when {
            exp == 0xF && man == 0x7 -> Float.NaN
            exp == 0 -> sign * (man / 8f) * Math.scalb(1f, -6)
            else -> sign * (1f + man / 8f) * Math.scalb(1f, exp - 7)
        }
    }

    /** E5M2, all 256 codes: the top byte of an IEEE fp16 (infinities and NaNs included). */
    private val LUT_E5M2 = FloatArray(256) { code ->
        val sign = if (code and 0x80 != 0) -1f else 1f
        val exp = (code shr 2) and 0x1F
        val man = code and 0x3
        when {
            exp == 0x1F -> if (man == 0) sign * Float.POSITIVE_INFINITY else Float.NaN
            exp == 0 -> sign * (man / 4f) * Math.scalb(1f, -14)
            else -> sign * (1f + man / 4f) * Math.scalb(1f, exp - 15)
        }
    }

    /**
     * ⭐ Each E5M2 code's nearest E4M3 code: ties to the even code, past ±448 saturated to ±448 (E4M3 fn has no
     * infinity), NaN to NaN. Searched over all 256 E4M3 codes once.
     */
    internal val E5M2_TO_E4M3 = ByteArray(256) { code ->
        val v = LUT_E5M2[code]
        when {
            v.isNaN() -> 0x7F.toByte()
            v.isInfinite() || kotlin.math.abs(v) >= 448f -> (if (v < 0) 0xFE else 0x7E).toByte()
            else -> {
                var best = 0
                var bestErr = Float.MAX_VALUE
                for (c in 0 until 256) {
                    val w = LUT[c]
                    if (w.isNaN()) continue
                    // ⚠ The sign kept for zero: -0 stays -0.
                    if ((c and 0x80 != 0) != (code and 0x80 != 0)) continue
                    val err = kotlin.math.abs(w - v)
                    if (err < bestErr || (err == bestErr && c % 2 == 0)) { best = c; bestErr = err }
                }
                best.toByte()
            }
        }
    }

    /**
     * IEEE fp16 bits of a float that fp16 holds exactly: every E4M3 value (2^-9 to 448, all normal in fp16) and every
     * E5M2 one (its top byte). NaN stays NaN, an infinity stays one.
     */
    private fun halfBits(v: Float): Int {
        val bits = java.lang.Float.floatToRawIntBits(v)
        val sign = (bits ushr 16) and 0x8000
        if (v.isNaN()) return sign or 0x7E00
        if (v.isInfinite()) return sign or 0x7C00
        if (v == 0f) return sign
        val exp = ((bits ushr 23) and 0xFF) - 127
        val man = bits and 0x7FFFFF
        // ⚠ E5M2's subnormals (down to 2^-16) are fp16 subnormals too: below 2^-14 the mantissa shifts in its hidden 1.
        if (exp < -14) return sign or ((man or 0x800000) ushr (13 + (-14 - exp)))
        return sign or ((exp + 15) shl 10) or (man ushr 13)
    }

    private val HALF_E4M3 = ShortArray(256) { halfBits(LUT[it]).toShort() }
    private val HALF_E5M2 = ShortArray(256) { halfBits(LUT_E5M2[it]).toShort() }

    /** ⭐ fp8 bytes (E4M3, or E5M2 when [e5m2]) as little-endian `F16`, exact. */
    internal fun toF16(raw: ByteArray, count: Int = raw.size, e5m2: Boolean = false): ByteArray {
        val dst = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
        val lut = if (e5m2) HALF_E5M2 else HALF_E4M3
        for (i in 0 until count) dst.putShort(lut[raw[i].toInt() and 0xFF])
        return dst.array()
    }

    /** ⭐ fp8 bytes (E4M3, or E5M2 when [e5m2]) as little-endian `F32`. */
    internal fun toF32(raw: ByteArray, count: Int = raw.size, e5m2: Boolean = false): ByteArray {
        val dst = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        val lut = if (e5m2) LUT_E5M2 else LUT
        for (i in 0 until count) dst.putFloat(lut[raw[i].toInt() and 0xFF])
        return dst.array()
    }
}
