package com.abrah.nightmare

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐ A SnapRef adapter as its author hosts it into the file the engine reads, for Anima's ([SnapRef]) and MOSS's ([MossSnapRef]).
 * Each matrix is `F8_E4M3` with a factor per row beside it (`<name>_scale`, [rows, 1]); the value is `fp8 * factor` in float32
 * rounded to BF16, as the author's own node reads it (checked bit for bit, SnapRefTest and MossSnapRefTest).
 */
internal object Fp8Adapter {

    private const val SCALE = "_scale"
    private const val FP8 = "F8_E4M3"
    private const val MAX_HEADER = 16L shl 20

    class Entry(val name: String, val dtype: String, val shape: LongArray, val begin: Long, val end: Long)

    /** One tensor of the new file: [from] under [name] as [shape], a corner of the matrix where that is smaller ([rows] by [cols]). */
    class Out(val name: String, val from: Entry, val shape: LongArray = from.shape) {
        val dtype get() = if (from.dtype == FP8) "BF16" else from.dtype
        private val corner get() = !shape.contentEquals(from.shape) && from.dtype == FP8
        val rows get() = if (from.shape.isEmpty()) 1 else (if (corner) shape[0] else from.shape[0]).toInt()
        val cols get() = if (corner) shape[1].toInt() else ((from.end - from.begin) / maxOf(1L, from.shape.firstOrNull() ?: 1L)).toInt()
        val bytes get() = if (from.dtype == FP8) 2L * rows * cols else from.end - from.begin
    }

    /**
     * ⭐ [src] rewritten into [dst]: what [plan] names of the file's tensors (its row factors are left out of the list), in that order.
     * ⚠ The header is written by hand: `JSONObject` orders keys one way on a phone and another on a PC, and the file's
     * size is what says it is whole. Returns the bytes written to [dst], counted after a sync ([Converter]).
     */
    fun rewrite(
        src: File, dst: File, format: String, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean,
        plan: (List<Entry>) -> List<Out>,
    ): Long = RandomAccessFile(src, "r").use { f ->
        val lead = ByteArray(8).also(f::readFully)
        val headerLen = ByteBuffer.wrap(lead).order(ByteOrder.LITTLE_ENDIAN).long
        if (headerLen !in 2..MAX_HEADER) throw IOException("this is not a .safetensors file (its header claims $headerLen bytes)")
        val header = JSONObject(String(ByteArray(headerLen.toInt()).also(f::readFully), Charsets.UTF_8))
        val base = 8 + headerLen
        val all = header.keys().asSequence().filter { it != "__metadata__" }.associateWith { name ->
            val t = header.getJSONObject(name)
            val shape = t.getJSONArray("shape")
            val at = t.getJSONArray("data_offsets")
            Entry(name, t.getString("dtype"), LongArray(shape.length()) { shape.getLong(it) }, at.getLong(0), at.getLong(1))
        }
        val outs = plan(all.values.filter { !it.name.endsWith(SCALE) }.sortedBy { it.name })

        val head = StringBuilder("{\"__metadata__\":{\"format\":\"").append(format).append("\"}")
        var offset = 0L
        for (o in outs) {
            head.append(",\"").append(o.name).append("\":{\"dtype\":\"").append(o.dtype).append("\",\"shape\":[")
                .append(o.shape.joinToString(",")).append("],\"data_offsets\":[").append(offset).append(',')
                .append(offset + o.bytes).append("]}")
            offset += o.bytes
        }
        head.append('}')
        while (head.length % 8 != 0) head.append(' ')
        val total = offset

        fun read(e: Entry): ByteArray {
            f.seek(base + e.begin)
            return ByteArray((e.end - e.begin).toInt()).also(f::readFully)
        }
        val fos = FileOutputStream(dst)
        BufferedOutputStream(fos, 1 shl 20).use { out ->
            val json = head.toString().toByteArray(Charsets.US_ASCII)
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
            out.write(json)
            var done = 0L
            for (o in outs) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val e = o.from
                val raw = read(e)
                out.write(
                    if (e.dtype != FP8) raw else {
                        val scale = all[e.name + SCALE] ?: throw IOException("${e.name}: no row factors beside it")
                        widen(raw, read(scale), e.shape[0].toInt(), o)
                    },
                )
                done += o.bytes
                onProgress(done, total)
            }
            out.flush()
            fos.fd.sync()
            fos.channel.position()
        }
    }

    /** [raw] (fp8, [rows] rows) times its row factors, as BF16 bytes, of it what [out] keeps. */
    private fun widen(raw: ByteArray, scales: ByteArray, rows: Int, out: Out): ByteArray {
        if (scales.size != rows * 4 || raw.size % rows != 0) throw IOException("${out.from.name}: ${scales.size} bytes of factors for $rows rows")
        val factor = ByteBuffer.wrap(scales).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val cols = raw.size / rows
        if (out.rows > rows || out.cols > cols) throw IOException("${out.from.name}: $rows by $cols is less than ${out.rows} by ${out.cols}")
        val made = ByteArray(out.rows * out.cols * 2)
        var at = 0
        for (r in 0 until out.rows) {
            val s = factor.get(r)
            for (i in r * cols until r * cols + out.cols) {
                val b = bf16(Fp8Widen.LUT[raw[i].toInt() and 0xFF] * s)
                made[at++] = b.toByte()
                made[at++] = (b shr 8).toByte()
            }
        }
        return made
    }

    /** float32 → BF16, round half to even, as torch casts. */
    fun bf16(x: Float): Int {
        val u = x.toRawBits()
        return (u + 0x7FFF + ((u ushr 16) and 1)) ushr 16
    }

    /**
     * ⭐ Download, rewrite, put in place: [target] is there whole or not at all. ⚠ The download stays when the rewriting fails or the app
     * ends in the middle, so the next try starts from it; a half-written file never does ([clearHalf]).
     * ⚠ Room for both is checked first: they are on the phone together.
     */
    fun install(
        label: String, url: String, bytes: Long, target: File, targetBytes: Long,
        onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean,
        convert: (File, File, (Long, Long) -> Unit, () -> Boolean) -> Long,
    ) {
        val dir = target.parentFile!!.apply { mkdirs() }
        val source = File(dir, SOURCE)
        val made = half(target)
        made.delete()
        ModelInstaller.requireFreeSpace(dir, bytes - source.length() + targetBytes)
        UpscalerCatalog.download(url, source, bytes, onProgress, isCancelled)
        if (source.length() != bytes) {
            val got = source.length()
            source.delete()
            throw IOException("$label: downloaded $got bytes, expected $bytes from $url")
        }
        try {
            val wrote = convert(source, made, { d, t -> onProgress(ModelInstaller.Progress("converting", d, t)) }, isCancelled)
            if (wrote != targetBytes) throw IOException("$label: converted to $wrote bytes, expected $targetBytes")
            if (!made.renameTo(target)) throw IOException("$label: ${target.name} could not be put in place")
        } catch (e: Exception) {
            made.delete()
            throw e
        }
        source.delete()
    }

    private const val SOURCE = "source.part"
    private fun half(target: File) = File(target.parentFile, "${target.name}.part")

    /** ⚠ What an app that ended while it converted left behind. Never while an [install] runs: at app start only. */
    fun clearHalf(target: File) {
        half(target).delete()
    }
}
