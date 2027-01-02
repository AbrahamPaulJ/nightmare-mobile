package com.abrah.nightmare

import android.util.Half
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ An official `.safetensors` DiT → the GGUF the DiT engine runs, on the phone. ONE writer for
 * every model that needs it ([AnimaGguf], [MossGguf], [WanGguf]); a model brings only its [Rule].
 *
 * ⚠ Output is reproducible byte for byte: tensors are written in sorted name order (org.json does
 * not keep the file's), offsets aligned to 32. Dims are ggml-order (the safetensors shape reversed).
 */
object SafetensorsGguf {
    const val F32 = 0
    const val F16 = 1
    const val Q4_0 = 2
    const val Q8_0 = 8
    const val BF16 = 30

    private const val ALIGN = 32
    private const val CHUNK = 1 shl 20

    /**
     * What a model decides per tensor.
     * ⚠⚠ An abstract CLASS, never an interface with default bodies: 1.6.272's R8 merged AnimaGguf's and MossGguf's
     * rules (and two more) into one class each and dropped the empty default [decoded] from both, so
     * every Anima download and MOSS / Z-Image import died with `AbstractMethodError` in the release build only
     * (GitHub #77, #86). Inherited methods survive the merge. `tools/check_dex_abstract.py` finds the bug in an APK.
     */
    abstract class Rule {
        /** The prefixes stripped from a key (ComfyUI's `model.diffusion_model.`). */
        open val prefixes: List<String> get() = emptyList()
        /** GGUF key/values written after the header, as (key, string value). */
        open val kv: List<Pair<String, String>> get() = emptyList()
        /**
         * ⚠ …then these, as (key, uint32 value). They are part of the file's SIZE, which the catalogue
         * checks: Anima's two went missing in the 1.6.167 refactor, its file came out 64 bytes short, and
         * every Anima Turbo 1.1 download failed at the end of the conversion (a tester, 2026-10-16).
         */
        open val kvU32: List<Pair<String, Int>> get() = emptyList()
        /** ⭐ False drops a tensor (after the prefix is stripped): Anima 2.9B's RoPE buffers, which the engine builds itself. */
        open fun keep(name: String): Boolean = true
        /** ⚠ Throws when [names] are not this model's: a wrong file must fail here, not render noise. */
        abstract fun check(names: List<String>)
        /**
         * ⭐ How the source's shape is read: the same bytes, another shape. [MossGguf] flattens a row scale, `[3072, 1]`,
         * into the one dimension the engine's `Linear` declares.
         */
        open fun sourceShape(name: String, shape: LongArray): LongArray = shape
        /** The output shape (torch order) — [shape] unless the model pads it. */
        open fun outShape(name: String, shape: LongArray): LongArray = shape
        /** [F32], [F16], [BF16], [Q8_0] or [Q4_0]; the last two only for a row (last dim) that is a multiple of 32. */
        abstract fun type(name: String, outShape: LongArray, dtype: String): Int
        /**
         * ⭐ The decoded values of [rows] source rows of [name] (rows [firstRow]..), each [rowLen] long at a stride of
         * [stride] in [x], before [F32], [Q8_0] or [Q4_0] encodes them: [Int8Gguf] scales its I8 rows and undoes ConvRot here
         * (and unpacks a 4-bit row, [rowLen] bytes, into the [stride] values [outShape] promised).
         */
        open fun decoded(name: String, firstRow: Long, x: FloatArray, rows: Int, rowLen: Int, stride: Int) {}
    }

    internal class Tensor(val name: String, val shape: LongArray, val outShape: LongArray, val dtype: String, val begin: Long, val end: Long, val type: Int) {
        val elements: Long = shape.fold(1L) { a, b -> a * b }
        val outElements: Long = outShape.fold(1L) { a, b -> a * b }
        val outBytes: Long = when (type) {
            F32 -> outElements * 4
            BF16, F16 -> outElements * 2
            Q4_0 -> outElements / 32 * 18
            else -> outElements / 32 * 34
        }
    }

    /** ⭐ The bytes [convert] will write — what a catalogue entry's size is checked against. */
    internal fun plan(src: File, rule: Rule): Pair<List<Tensor>, Long> = RandomAccessFile(src, "r").use { raf -> read(raf, rule) }

    private fun read(raf: RandomAccessFile, rule: Rule): Pair<List<Tensor>, Long> {
        val lenBuf = ByteArray(8).also { raf.readFully(it) }
        val headerLen = headerLength(lenBuf)
        val header = JSONObject(String(ByteArray(headerLen.toInt()).also { raf.readFully(it) }, Charsets.UTF_8))
        return tensorsOf(header, rule) to (8 + headerLen)
    }

    private fun headerLength(lenBuf: ByteArray): Long {
        val headerLen = ByteBuffer.wrap(lenBuf).order(ByteOrder.LITTLE_ENDIAN).long
        if (headerLen <= 0 || headerLen > 64L shl 20) throw IOException("not a safetensors file")
        return headerLen
    }

    private fun tensorsOf(header: JSONObject, rule: Rule): List<Tensor> {
        val keys = header.keys().asSequence().filter { it != "__metadata__" }.sorted().toList()
        // ⚠ A bundled checkpoint (a tester's Anima "beret mix", 2026-11-29: 194 `first_stage_model.*` VAE tensors beside
        // the DiT) carries parts the GGUF is not: when the file names its DiT by a prefix, only that is written.
        val prefixed = keys.any { k -> rule.prefixes.any { k.startsWith(it) } }
        val tensors = keys.asSequence().filter { key ->
            (!prefixed || rule.prefixes.any { key.startsWith(it) }) &&
                rule.keep(rule.prefixes.firstOrNull { key.startsWith(it) }?.let { key.removePrefix(it) } ?: key) &&
                !comfySettings(key, header.getJSONObject(key))
        }.map { key ->
            val t = header.getJSONObject(key)
            val off = t.getJSONArray("data_offsets")
            val name = rule.prefixes.firstOrNull { key.startsWith(it) }?.let { key.removePrefix(it) } ?: key
            // ⚠⚠ A 0-dim (scalar) tensor is one element: a rule's `outShape.last()` threw "Array is empty" on one and the
            // import failed with nothing naming it (Saved #8520, an Anima 3D import, 1.6.343). GGUF has no 0-dim tensor.
            val raw = t.getJSONArray("shape").let { a -> LongArray(a.length()) { a.getLong(it) } }
            val shape = rule.sourceShape(name, if (raw.isEmpty()) longArrayOf(1) else raw)
            val out = rule.outShape(name, shape)
            val dtype = t.getString("dtype")
            val type = try {
                rule.type(name, out, dtype)
            } catch (e: RuntimeException) {
                throw IOException("$name (${dtype}, ${shape.joinToString("x")}): ${e.message ?: e.javaClass.simpleName}", e)
            }
            if ((type == Q8_0 || type == Q4_0) && (out.size < 2 || out.last() % 32 != 0L)) throw IOException("$name: ${if (type == Q4_0) "Q4_0" else "Q8_0"} needs rows of 32")
            if (type == BF16 && dtype != "BF16") throw IOException("$name: BF16 out needs a BF16 source")
            if (type == F16 && dtype != "F16") throw IOException("$name: F16 out needs an F16 source")
            Tensor(name, shape, out, dtype, off.getLong(0), off.getLong(1), type)
        }.toList()
        rule.check(tensors.map { it.name })
        return tensors
    }

    /**
     * ⭐ ComfyUI's per-layer JSON settings stored as `U8` tensors (`comfy_quant`, `comfy_attention.config`): not weights,
     * and the writer has no type for them. A tester's OneObsession MOSS SFT BF16 has 42 `comfy_attention.config`, and its
     * import failed at `unsupported dtype U8` (Saved #8524, 1.6.343).
     */
    internal fun comfySettings(key: String, t: JSONObject): Boolean =
        t.optString("dtype") == "U8" && key.split('.').any { it.startsWith("comfy_") }

    /** ⭐ Where [write] reads a tensor's bytes from: a seekable file, or a stream read once from front to back. */
    private interface Src {
        /** Positions at [offset] into the data section (after the header). */
        fun seek(offset: Long)
        fun readFully(b: ByteArray)
    }

    /** ⭐ Returns the bytes written, from the open file's position after a sync ([Converter.run]). */
    fun convert(src: File, dst: File, rule: Rule, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean): Long =
        RandomAccessFile(src, "r").use { raf ->
            val (tensors, base) = read(raf, rule)
            write(tensors, dst, rule, onProgress, isCancelled, object : Src {
                override fun seek(offset: Long) = raf.seek(base + offset)
                override fun readFully(b: ByteArray) = raf.readFully(b)
            })
        }

    /**
     * ⭐⭐ The same conversion from a STREAM read once, front to back: an import from Android's picker, whose 9.5 GB
     * fp16 checkpoint cannot first be copied onto a phone with 1 GB free (a tester's MOSS import, 2026-10-23). ⚠ The
     * tensors go out in the FILE's order, so the read never goes back; the engine reads a GGUF by name, and the size
     * is the same in any order.
     */
    fun convertStream(
        open: () -> java.io.InputStream,
        dst: File,
        rule: Rule,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean,
    ): Long = java.io.DataInputStream(java.io.BufferedInputStream(open(), 1 shl 20)).use { input ->
        val lenBuf = ByteArray(8).also { input.readFully(it) }
        val headerLen = headerLength(lenBuf)
        val header = JSONObject(String(ByteArray(headerLen.toInt()).also { input.readFully(it) }, Charsets.UTF_8))
        val tensors = tensorsOf(header, rule).sortedBy { it.begin }
        // ⚠ What the header promises, so a stream that ends sooner says HOW far it got: a tester's 10.16 GB fp16 MOSS
        // import failed as "import failed: null", a bare EOFException from a copy still downloading (2026-10-24).
        val total = 8 + headerLen + (tensors.maxOfOrNull { it.end } ?: 0L)
        var at = 0L
        write(tensors, dst, rule, onProgress, isCancelled, object : Src {
            override fun seek(offset: Long) {
                if (offset < at) throw IOException("the file's tensors overlap")
                var skip = offset - at
                while (skip > 0) {
                    val n = input.skip(skip)
                    if (n <= 0) throw IOException("the file ended early")
                    skip -= n
                }
                at = offset
            }
            override fun readFully(b: ByteArray) {
                try {
                    input.readFully(b)
                } catch (e: java.io.EOFException) {
                    throw IOException(
                        "the file ended at %.2f GB of %.2f GB. It is incomplete: if it is still downloading, wait for it to finish"
                            .format(java.util.Locale.ROOT, (8 + headerLen + at) / 1e9, total / 1e9),
                    )
                }
                at += b.size
            }
        })
    }

    private fun write(
        tensors: List<Tensor>,
        dst: File,
        rule: Rule,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean,
        src: Src,
    ): Long {
        val total = tensors.sumOf { it.outBytes }
        val fos = FileOutputStream(dst)
        BufferedOutputStream(fos, 1 shl 20).use { out ->
            val head = Le()
            head.bytes("GGUF".toByteArray()); head.u32(3); head.u64(tensors.size.toLong()); head.u64((rule.kv.size + rule.kvU32.size).toLong())
            for ((k, v) in rule.kv) { head.str(k); head.u32(8); head.str(v) }
            for ((k, v) in rule.kvU32) { head.str(k); head.u32(4); head.u32(v) }
            var offset = 0L
            for (t in tensors) {
                head.str(t.name); head.u32(t.outShape.size)
                for (d in t.outShape.reversedArray()) head.u64(d)
                head.u32(t.type); head.u64(offset)
                offset += pad(t.outBytes)
            }
            head.zeros((ALIGN - head.size() % ALIGN) % ALIGN)
            out.write(head.toByteArray())

            var done = 0L
            for (t in tensors) {
                val width = when (t.dtype) { "F32" -> 4; "BF16", "F16" -> 2; "I8", "F8_E4M3" -> 1; else -> throw IOException("unsupported dtype ${t.dtype} (tensor ${t.name})") }
                if (t.end - t.begin != t.elements * width) throw IOException("${t.name}: size does not match its shape")
                src.seek(t.begin)
                // ⚠ Row by row, in groups of whole rows: a row is where padding goes and where a Q8_0
                // block must not straddle. A 1-D tensor is one row.
                val rowIn = (if (t.shape.size > 1) t.shape.last() else t.elements).toInt()
                val rowOut = (if (t.outShape.size > 1) t.outShape.last() else t.outElements).toInt()
                val rowsIn = t.elements / rowIn
                val rowsOut = t.outElements / rowOut
                val group = maxOf(1, CHUNK / maxOf(rowOut, 1))
                var written = 0L
                var r = 0L
                while (r < rowsOut) {
                    if (isCancelled()) throw ModelInstaller.Cancelled() // ⚠ Its own type: a plain IOException read as a FAILED download
                    val n = minOf(group.toLong(), rowsOut - r).toInt()
                    val real = minOf(n.toLong(), maxOf(0L, rowsIn - r)).toInt()
                    val raw = ByteArray(real * rowIn * width).also { if (real > 0) src.readFully(it) }
                    val data = encode(t, rule, r, raw, real, n, rowIn, rowOut, width)
                    out.write(data)
                    written += data.size
                    r += n
                }
                out.write(ByteArray((pad(written) - written).toInt()))
                done += t.outBytes
                onProgress(done, total)
            }
            out.flush()
            fos.fd.sync()
            return fos.channel.position()
        }
    }

    /** [n] output rows of [rowOut] values: the first [real] from [raw] (rows of [rowIn]), the rest and every row's tail zero. */
    private fun encode(t: Tensor, rule: Rule, firstRow: Long, raw: ByteArray, real: Int, n: Int, rowIn: Int, rowOut: Int, width: Int): ByteArray {
        if (t.type == BF16 || t.type == F16) {
            val outB = ByteArray(n * rowOut * 2)
            for (i in 0 until real) System.arraycopy(raw, i * rowIn * 2, outB, i * rowOut * 2, rowIn * 2)
            return outB
        }
        val x = floats(t.dtype, raw, real, n, rowIn, rowOut, width)
        rule.decoded(t.name, firstRow, x, real, rowIn, rowOut)
        return when (t.type) { F32 -> f32Bytes(x); Q4_0 -> q4_0(x); else -> q8_0(x) }
    }

    /** [raw] as numbers, [n] rows of [rowOut]. ⚠ The type is asked once a call: asked per number, a phone compared two texts for each of two billion weights. */
    internal fun floats(dtype: String, raw: ByteArray, real: Int, n: Int, rowIn: Int, rowOut: Int, width: Int): FloatArray {
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val x = FloatArray(n * rowOut)
        when (dtype) {
            "BF16" -> eachOf(real, rowIn, rowOut) { k, o -> x[o] = java.lang.Float.intBitsToFloat((bb.getShort(k * 2).toInt() and 0xFFFF) shl 16) }
            "F16" -> eachOf(real, rowIn, rowOut) { k, o -> x[o] = Half.toFloat(bb.getShort(k * 2)) }
            "I8" -> eachOf(real, rowIn, rowOut) { k, o -> x[o] = raw[k].toFloat() }
            "F8_E4M3" -> eachOf(real, rowIn, rowOut) { k, o -> x[o] = Fp8Widen.LUT[raw[k].toInt() and 0xFF] }
            else -> eachOf(real, rowIn, rowOut) { k, o -> x[o] = bb.getFloat(k * width) }
        }
        return x
    }

    private inline fun eachOf(real: Int, rowIn: Int, rowOut: Int, put: (Int, Int) -> Unit) {
        for (i in 0 until real) for (j in 0 until rowIn) put(i * rowIn + j, i * rowOut + j)
    }

    private fun pad(n: Long) = (n + ALIGN - 1) / ALIGN * ALIGN

    private fun f32Bytes(x: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(x)
        return bb.array()
    }

    /** ggml's block_q8_0: an fp16 scale, then 32 int8s — `d = max|x| / 127`, round half to even. */
    internal fun q8_0(x: FloatArray): ByteArray {
        val blocks = x.size / 32
        val out = ByteBuffer.allocate(blocks * 34).order(ByteOrder.LITTLE_ENDIAN)
        for (b in 0 until blocks) {
            val o = b * 32
            var amax = 0f
            for (i in 0 until 32) amax = maxOf(amax, kotlin.math.abs(x[o + i]))
            val d = amax / 127.0f
            val inv = if (d > 0f) 1.0f / d else 0f
            out.putShort(Half.toHalf(d))
            for (i in 0 until 32) {
                out.put(Math.rint((x[o + i] * inv).toDouble()).coerceIn(-127.0, 127.0).toInt().toByte())
            }
        }
        return out.array()
    }

    /**
     * ggml's block_q4_0 as `quantize_row_q4_0_ref` writes it: an fp16 scale `d = m / -8`, `m` the value of largest
     * magnitude with its sign, then 16 bytes, value `j` in the low half of byte `j` and value `j + 16` in the high half,
     * each `min(15, trunc(x / d + 8.5))`; the engine reads `(q - 8) * d`.
     */
    internal fun q4_0(x: FloatArray): ByteArray {
        val blocks = x.size / 32
        val out = ByteBuffer.allocate(blocks * 18).order(ByteOrder.LITTLE_ENDIAN)
        for (b in 0 until blocks) {
            val o = b * 32
            var amax = 0f
            var max = 0f
            for (i in 0 until 32) {
                val v = x[o + i]
                if (amax < kotlin.math.abs(v)) { amax = kotlin.math.abs(v); max = v }
            }
            val d = max / -8f
            val inv = if (d != 0f) 1.0f / d else 0f
            out.putShort(Half.toHalf(d))
            for (j in 0 until 16) {
                val lo = minOf(15, (x[o + j] * inv + 8.5f).toInt())
                val hi = minOf(15, (x[o + 16 + j] * inv + 8.5f).toInt())
                out.put((lo or (hi shl 4)).toByte())
            }
        }
        return out.array()
    }

    /** A little-endian writer for the GGUF header. */
    private class Le : java.io.ByteArrayOutputStream() {
        fun bytes(b: ByteArray) = write(b)
        fun u32(v: Int) = write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun u64(v: Long) = write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun str(s: String) { val b = s.toByteArray(Charsets.UTF_8); u64(b.size.toLong()); write(b) }
        fun zeros(n: Int) = write(ByteArray(n))
    }
}
