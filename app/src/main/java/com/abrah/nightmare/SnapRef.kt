package com.abrah.nightmare

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ **SnapRef v3: a character from one picture on Anima, no LoRA** (0ppxnhximxr, CircleStone Non-Commercial, GitHub
 * #182, `docs/SNAPREF.md`). The engine (`dit/190`) reads the `reference` picture once and every step attends to it.
 * Character mode at full strength, the only mode the app offers (the user, 2026-12-20: keep it small). ⭐ Two pictures are two
 * characters, one each (`dit/192`, §7): the wires say how many ([characters]), never a setting that could disagree with them.
 *
 * ⚠ Nothing re-hosted: the phone downloads the author's own fp8 file and [convert] rewrites it once into what the engine
 * reads, as [AnimaGguf] does for the model itself. Shaped like [com.abrah.nightmare.pose.WholeBodyPose].
 *
 * ⚠⚠ Never in the other build flavour ([BuildConfig.PLAY]): the weights are non-commercial.
 */
object SnapRef {

    private const val TAG = "SnapRef"

    const val ID = "snapref"
    const val LABEL = "SnapRef v3 (Anima character reference)"

    /** ⚠ Bumped whenever the FILE changes ([com.abrah.nightmare.pose.PoseDetector.REVISION]'s rule). */
    const val REVISION = 3

    const val FILE = "snapref_v3_all.safetensors"

    /**
     * ⚠⚠ Revision 1's file (1.6.439 to 1.6.454), without the two-character branches. One character reads the same weights from either, so
     * a phone that has it is asked for the download again only when a second character is wired.
     */
    private const val FILE_ONE = "snapref_v3_char.safetensors"
    private const val FILE_ONE_BYTES = 381_840_280L

    /** Revision 2's, in no release: cleared by the next [install]. */
    private const val FILE_DUO = "snapref_v3_duo.safetensors"

    /** ⚠ Pinned to a commit: the sizes below are exact, and an upstream change would stop every install. */
    const val URL = "https://huggingface.co/0ppxnhximxr/snapref-v3/resolve/b956e7786a0fe55ce3f02178dcb75015c2369932/snapref_v3_fp8.safetensors"

    /** The download, what the popup and the Tools row state. */
    const val BYTES = 391_988_064L

    /** [FILE]'s size, as [convert] writes it. */
    const val FILE_BYTES = 763_742_272L

    /** ⚠ Measured on the S25 (v79) only; a forced v75 run is owed before the 8 Gen 3 is let in (`docs/SNAPREF.md`). */
    const val MIN_ARCH = 79

    /** ⭐ The env the engine reads the adapter's path from: without it `dit/190` does nothing at all. */
    const val ENV = "NM_SNAPREF"

    /** ⭐ The second character's port, after `reference`. */
    const val SECOND = "reference_2"

    val PORTS = listOf("reference", SECOND)

    /**
     * ⭐ The part of the SECOND picture the engine reads, x y w h normalised, the sibling of [SdSampler.REF_X]'s four: cropping each
     * picture to its one character is what keeps the two apart. ⚠ No widget declares them, so a node nobody cropped carries none
     * and its picture is byte for byte what it was; once written they are saved with the flow and hashed like any param.
     */
    val CROP2 = listOf("ref2_x", "ref2_y", "ref2_w", "ref2_h")

    /** The first picture's four, then the second's, by port. */
    fun cropParams(port: String): List<String> =
        if (port == SECOND) CROP2 else listOf(SdSampler.REF_X, SdSampler.REF_Y, SdSampler.REF_W, SdSampler.REF_H)

    /** The engine's name for two characters (`dit/192`): the mode the author trained for it, §7. `char_duo` is the other one. */
    private const val TWO = "duo"

    /** ⭐ Whether this build has it at all. */
    val inBuild: Boolean get() = !BuildConfig.PLAY

    /** ⭐ Whether [family] has a `reference` port for it. ⚠ The NPU DiT only: the QNN Anima is a fixed graph. */
    fun takes(family: Family, inpaint: Boolean, inBuild: Boolean = this.inBuild): Boolean =
        inBuild && family == Family.ANIMA_DIT && !inpaint

    /** ⭐ Whether this phone runs it: an 8 Elite or newer, and not HexAnima's own runners ([HexAnima.wants]). */
    fun runsOn(caps: DeviceProbe.Caps, hexAnima: Boolean = false): Boolean =
        caps.known && caps.qualcomm && caps.arch >= MIN_ARCH && !hexAnima

    /** ⭐ How many characters [node] reads, a picture each: 0 for every node but an Anima sampler with a reference wired. */
    fun characters(family: Family, inpaint: Boolean, node: Node): Int =
        if (takes(family, inpaint)) PORTS.count { node.inputs[it] != null } else 0

    /** ⭐ Whether [node] renders with it. */
    fun wired(family: Family, inpaint: Boolean, node: Node): Boolean = characters(family, inpaint, node) > 0

    /** ⭐ Whether Run stops to offer the download: wired, on a chip that runs it, and not here. */
    fun asks(family: Family, inpaint: Boolean, node: Node, caps: DeviceProbe.Caps, installed: Boolean): Boolean =
        wired(family, inpaint, node) && runsOn(caps) && !installed

    /** ⭐ What a launch for [characters] adds to the engine's environment. ⚠ The backend refuses references without the second. */
    fun env(context: Context, characters: Int): Map<String, String> =
        mapOf(ENV to file(context).absolutePath, "NM_DIT_NATIVE_EDIT" to "1") +
            (if (characters > 1) mapOf("NM_SNAPREF_MODE" to TWO) else emptyMap())

    fun dir(context: Context): File = File(BackendProcess.modelsDir(context), ID)

    internal fun file(context: Context): File =
        File(dir(context), FILE).takeIf { complete(context) || !oneOnly(context) } ?: File(dir(context), FILE_ONE)

    private fun complete(context: Context) =
        File(dir(context), FILE).length() == FILE_BYTES && installedRevision(context) >= REVISION

    private fun oneOnly(context: Context) = File(dir(context), FILE_ONE).length() == FILE_ONE_BYTES

    private fun stamp(context: Context) = File(dir(context), ".rev")

    private fun installedRevision(context: Context): Int =
        runCatching { stamp(context).readText().trim().toInt() }.getOrDefault(0)

    /** Present, with what [characters] need. */
    fun isInstalled(context: Context, characters: Int = 1): Boolean =
        complete(context) || (characters <= 1 && oneOnly(context))

    fun bytesOnDisk(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** ⭐ The cheap answer for a preview. Refreshed by [install], [delete] and app start. */
    @Volatile
    var installed: Boolean = false
        private set

    /** ⭐ …and for two characters: what a download always gives. */
    @Volatile
    var installedForTwo: Boolean = false
        private set

    fun refresh(context: Context) {
        installed = isInstalled(context)
        installedForTwo = isInstalled(context, 2)
    }

    /** Fetch and convert it. ⚠ Blocking: off the main thread. */
    fun install(
        context: Context,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        val dir = dir(context).apply { mkdirs() }
        val source = File(dir, "source.part")
        val made = File(dir, "$FILE.part")
        UpscalerCatalog.download(URL, source, BYTES, onProgress, isCancelled)
        if (source.length() != BYTES) {
            val got = source.length()
            source.delete()
            throw IOException("$LABEL: downloaded $got bytes, expected $BYTES from $URL")
        }
        try {
            val wrote = convert(source, made, { d, t -> onProgress(ModelInstaller.Progress("converting", d, t)) }, isCancelled)
            if (wrote != FILE_BYTES) throw IOException("$LABEL: converted to $wrote bytes, expected $FILE_BYTES")
            val target = File(dir, FILE)
            if (!made.renameTo(target)) {
                made.copyTo(target, overwrite = true)
                made.delete()
            }
        } catch (e: Exception) {
            made.delete()
            throw e
        }
        source.delete()
        stamp(context).writeText(REVISION.toString())
        File(dir, FILE_ONE).delete()
        File(dir, FILE_DUO).delete()
        refresh(context)
        Log.i(TAG, "installed $LABEL revision $REVISION (${bytesOnDisk(context)} bytes)")
    }

    fun delete(context: Context) {
        dir(context).deleteRecursively()
        refresh(context)
    }

    // ---- the author's fp8 file into the engine's -------------------------

    private const val SCALE = "_scale"
    private const val MAX_HEADER = 16L shl 20

    private class Entry(val name: String, val dtype: String, val shape: LongArray, val begin: Long, val end: Long) {
        val outDtype get() = if (dtype == "F8_E4M3") "BF16" else dtype
        val outBytes get() = if (dtype == "F8_E4M3") (end - begin) * 2 else end - begin
    }

    /**
     * ⭐⭐ The author's fp8 `.safetensors` → the same weights in BF16, every branch of them: the engine reads the ones
     * its mode names and leaves the style branch alone (`dit/192`), and a phone that has the file never needs it twice. Each matrix is `F8_E4M3` with a factor per row beside it (`<name>_scale`, [rows, 1]); the value is
     * `fp8 * factor` in float32 rounded to BF16, as the author's own node reads it (checked bit for bit, SnapRefTest).
     * ⚠ The header is written by hand: `JSONObject` orders keys one way on a phone and another on a PC, and the file's
     * size is what says it is whole. Returns the bytes written to [dst], counted after a sync ([Converter]).
     */
    fun convert(src: File, dst: File, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean): Long =
        RandomAccessFile(src, "r").use { f ->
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
            val keep = all.values.filter { !it.name.endsWith(SCALE) }.sortedBy { it.name }
            if (keep.none { it.name.endsWith("mode_embed") }) throw IOException("not a SnapRef v3 adapter (no mode_embed)")

            val head = StringBuilder("{\"__metadata__\":{\"format\":\"anima_ref_kv/1\"}")
            var offset = 0L
            for (e in keep) {
                head.append(",\"").append(e.name).append("\":{\"dtype\":\"").append(e.outDtype).append("\",\"shape\":[")
                    .append(e.shape.joinToString(",")).append("],\"data_offsets\":[").append(offset).append(',')
                    .append(offset + e.outBytes).append("]}")
                offset += e.outBytes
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
                for (e in keep) {
                    if (isCancelled()) throw ModelInstaller.Cancelled()
                    val raw = read(e)
                    out.write(
                        if (e.dtype != "F8_E4M3") raw else {
                            val scale = all[e.name + SCALE] ?: throw IOException("${e.name}: no row factors beside it")
                            widen(raw, read(scale), e.shape[0].toInt(), e.name)
                        },
                    )
                    done += e.outBytes
                    onProgress(done, total)
                }
                out.flush()
                fos.fd.sync()
                fos.channel.position()
            }
        }

    /** [raw] (fp8, [rows] rows) times its row factors, as BF16 bytes. */
    private fun widen(raw: ByteArray, scales: ByteArray, rows: Int, name: String): ByteArray {
        if (scales.size != rows * 4 || raw.size % rows != 0) throw IOException("$name: ${scales.size} bytes of factors for $rows rows")
        val factor = ByteBuffer.wrap(scales).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val cols = raw.size / rows
        val out = ByteArray(raw.size * 2)
        for (r in 0 until rows) {
            val s = factor.get(r)
            for (i in r * cols until (r + 1) * cols) {
                val b = bf16(Fp8Widen.LUT[raw[i].toInt() and 0xFF] * s)
                out[i * 2] = b.toByte()
                out[i * 2 + 1] = (b shr 8).toByte()
            }
        }
        return out
    }

    /** float32 → BF16, round half to even, as torch casts. */
    internal fun bf16(x: Float): Int {
        val u = x.toRawBits()
        return (u + 0x7FFF + ((u ushr 16) and 1)) ushr 16
    }
}
