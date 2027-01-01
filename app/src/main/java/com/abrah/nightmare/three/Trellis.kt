package com.abrah.nightmare.three

import android.content.Context
import com.abrah.nightmare.CpuFeatures
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.LoraInstall
import com.abrah.nightmare.ModelFiles
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.music.MusicEngine
import com.abrah.nightmare.Prefs
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ Image to 3D's model: Microsoft's TRELLIS.2 (MIT) as ilintar's 8-bit GGUFs, for objects of 512 (`docs/TRELLIS2.md`). Seven files, one for
 * each stage, so memory never holds two of them. ⚠ Without the port's own BiRefNet: the app cuts the background out itself.
 * ⭐ [installed] is the cheap answer, refreshed by [install], [delete] and app start.
 */
object Trellis {
    const val ID = "trellis2"
    const val LABEL = "TRELLIS.2"

    /** ⚠ A fixed revision: the sizes and sums below are this one's. */
    private const val BASE = "https://huggingface.co/ilintar/trellis2-gguf/resolve/b351a711f70feb136c98297c501a69b28586e594/q8/"

    /** ⭐ Name, size and the published sha256. */
    internal val PARTS: List<Triple<String, Long, String>> = listOf(
        Triple("dinov3.gguf", 323_657_920L, "0dd4ffd4b46a248f5b7d49c35275d68461fbf73f57ddb4c1fa8afb4f7bb45a0d"),
        Triple("ss_flow.gguf", 1_376_059_040L, "ea6d8a42b20661a5c6a52e5ffbdc1df7aca9b212792193873b418c69f871422c"),
        Triple("ss_dec.gguf", 147_379_392L, "2790b5eecb261cc877d9bf175ce2bd6dd48cd65be8c042c5f5bc023dfca01cf7"),
        Triple("shape_flow_512.gguf", 1_376_125_952L, "29b639f4ff22ded8f91b619376a835f64b9874b0ebcadb9ac6c305195bf5d1f9"),
        Triple("shape_dec.gguf", 881_361_568L, "0de7c7a675022dd8696d526a9279e5a50b2a35c8a79452f434a72dc53d40f169"),
        Triple("tex_flow_512.gguf", 1_376_178_176L, "389a2cbdda59d53b21e5989650d9d36b7ac603266eaef06712cd07a9fc377210"),
        Triple("tex_dec.gguf", 881_344_576L, "88b4fced46455e02f316664d5c43584a311921dd9a1cdc1b7b7d981cca9214d4"),
    )

    internal val FILES = ModelFiles(ID, BASE, PARTS.map { it.first to it.second })

    val BYTES: Long = FILES.bytes

    /** ⚠ DINOv3's licence asks for a copy of itself beside the file. */
    private const val LICENCE = "licences/dinov3.md"
    internal const val LICENCE_FILE = "DINOv3-LICENSE.md"

    /** ⭐ The HTP versions its program is built for (`docs/TRELLIS2.md` §4). */
    private val ARCHS = setOf(73, 75, 79, 81)

    /**
     * ⭐ Pure: where it is offered. An NPU it is built for, on v73 the 8 Gen 2 and the 8s chips by name, and a phone of the 12 GB class.
     * ⭐ An unknown chip is offered it, as every flow is ([DeviceProbe.Caps.known]): its flow and this card give one answer. ⚠ Not with cores that
     * lack the int8 matrix instructions its program is built with: it would die after 6 GB. Every chip named here has them.
     * ⚠ The memory line is a guess on the safe side: a stage took up to 2.4 GB on a processor, and no phone has run them all yet. RAM 0 is unknown, not small.
     */
    fun offeredOn(caps: DeviceProbe.Caps): Boolean =
        if (!caps.known) CpuFeatures.hasI8mm else caps.qualcomm && caps.arch in ARCHS && (caps.arch != 73 || caps.gen2 || caps.sChip) &&
            (caps.ramBytes == 0L || caps.ramBytes >= Prefs.RAM_12GB_CLASS_BYTES)

    /** ⭐ Pure: offered, and not run on a real one yet: every chip but the 8 Elite. */
    fun experimentalOn(caps: DeviceProbe.Caps): Boolean = offeredOn(caps) && caps.arch != 79

    fun dir(context: Context): File = FILES.dir(context)

    /** ⭐ The sums of the files that were found right, one a line: another pinned file is checked anew. */
    private fun checked(context: Context) = File(dir(context), ".sha256-ok")

    private fun sumsRead(context: Context): Set<String> = runCatching { checked(context).readLines().toSet() }.getOrDefault(emptySet())

    @Volatile
    var installed: Boolean = false
        private set

    fun refresh(context: Context) { installed = isInstalled(context) }

    /**
     * ⚠ Whole and checked: [ModelFiles] looks at the sizes alone, and the app can be killed between the last byte and the check.
     * ⭐ Its program too ([SolidEngine.PACK], a few MB): without it the card says "Incomplete", and Repair fetches the program alone.
     */
    fun isInstalled(context: Context): Boolean = isInstalled(context, SolidEngine.PACK)

    internal fun isInstalled(context: Context, pack: MusicEngine.Pack?): Boolean =
        FILES.isInstalled(context) && sumsRead(context).containsAll(PARTS.map { it.third }) && (pack == null || MusicEngine.isInstalled(context, pack))

    /** ⭐ Some of it is here: the card says "Incomplete", with Repair and Delete. Repair checks what is here and fetches what is not. */
    fun partial(context: Context): Boolean = partial(context, SolidEngine.PACK)

    internal fun partial(context: Context, pack: MusicEngine.Pack?): Boolean = ModelFiles.incomplete(isInstalled(context, pack), FILES.leftBytes(context))

    fun bytesOnDisk(context: Context): Long = FILES.leftBytes(context)

    /** ⭐ What a download would fetch now: the rest of the model, and its program if that is not here. */
    fun missingBytes(context: Context): Long = missingBytes(context, SolidEngine.PACK)

    internal fun missingBytes(context: Context, pack: MusicEngine.Pack?): Long =
        (BYTES - FILES.leftBytes(context)).coerceAtLeast(0L) + (if (pack == null || MusicEngine.isInstalled(context, pack)) 0L else pack.bytes)

    /** ⚠ Blocking, off the main thread. */
    fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        install(context, onProgress, isCancelled, SolidEngine.PACK)

    /** ⭐ The program first, and one bar for both, as the music models' ([MusicEngine.withEngine]). */
    internal fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean, pack: MusicEngine.Pack?) {
        if (pack == null) model(context, onProgress, isCancelled)
        else MusicEngine.withEngine(context, pack, BYTES, onProgress, isCancelled) { model(context, it, isCancelled) }
        refresh(context)
    }

    private fun model(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        FILES.install(context, LABEL, onProgress, isCancelled)
        context.assets.open(LICENCE).use { from -> File(dir(context), LICENCE_FILE).outputStream().use { from.copyTo(it) } }
        check(context, PARTS, onProgress, isCancelled)
    }

    /** ⭐ Each file's sum, once: what was right is written down at once, so a stop costs one file. A wrong one is deleted and the next try fetches it alone. */
    internal fun check(
        context: Context, parts: List<Triple<String, Long, String>>, onProgress: (ModelInstaller.Progress) -> Unit = {}, isCancelled: () -> Boolean = { false },
    ) {
        val ok = sumsRead(context).toMutableSet()
        val total = parts.sumOf { it.second }
        var done = 0L
        for ((name, size, sum) in parts) {
            if (sum !in ok) {
                onProgress(ModelInstaller.Progress("verifying", done, total))
                val file = FILES.file(context, name)
                if (!LoraInstall.sha256(file, isCancelled).equals(sum, ignoreCase = true)) {
                    file.delete()
                    throw IOException("$LABEL: $name is damaged (SHA-256 does not match). Download again.")
                }
                ok += sum
                checked(context).writeText(ok.joinToString("\n"))
            }
            done += size
        }
    }

    fun delete(context: Context) = delete(context, SolidEngine.PACK)

    internal fun delete(context: Context, pack: MusicEngine.Pack?) {
        dir(context).deleteRecursively()
        pack?.dir(context)?.deleteRecursively()
        refresh(context)
    }
}
