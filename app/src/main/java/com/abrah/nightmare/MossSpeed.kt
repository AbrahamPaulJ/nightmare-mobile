package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ MOSS-Image SFT's speed LoRA, chosen per node (GitHub #193, the user 2026-12-17: "offer both + a strength").
 *
 * lodestones' repo holds two 8-step LoRAs of the same size: `lora_latest` (since 1.6.286, the default, at 1.0: natural
 * skin, `docs/MOSS.md` §2) and the first `lora` ("Original": a reporter finds the newer one whitish and soft at the
 * edges). The node's Speed LoRA knob picks one, Speed LoRA strength sends it at that weight.
 *
 * ⚠ SFT only ([offeredFor]): Base, the 4-step, Turbo and the imports each have one LoRA that is their speed-up.
 * ⚠ "Latest" at 1.0 is what every render sent before this knob existed, so a saved flow with no value is unchanged.
 * ⚠ Original is a download on use ([NeedsDownload.MOSS_ORIGINAL], the popup before Run), never part of the model's own
 * files: a phone that never chooses it pays nothing. Latest stays required either way (the launch checks it).
 */
object MossSpeed {

    private const val TAG = "MossSpeed"

    /** The node's choice knob, and its strength. */
    const val CHOICE = "speed_lora"
    const val STRENGTH = "speed_lora_strength"

    const val LATEST = "Latest"
    const val ORIGINAL = "Original"
    val CHOICES = listOf(LATEST, ORIGINAL)

    /** ⚠ 1.0 = what shipped before this knob; the range is a LoRA strength's ([LoraSpec.MIN]..[LoraSpec.MAX]). */
    const val DEFAULT_STRENGTH = 1.0
    val STRENGTH_RANGE = LoraSpec.MIN..LoraSpec.MAX

    /**
     * ⭐ The first `lora.safetensors`, in its own file name: it is the SAME size as `lora_latest`, and the name it had
     * on a phone, `dmd8.safetensors` ([ModelCatalog.MOSS_LORA]), is the one [ModelCatalog.reclaimOldMossLora] deletes.
     * ⚠ Pinned to the commit `lora_latest` is pinned to: `lora.safetensors` is byte-identical at every commit of the
     * repo from 2026-10-16 (checked against the Hub's tree for three of them), sha256 below.
     */
    const val ORIGINAL_FILE = "lora_original.safetensors"
    const val ORIGINAL_URL =
        "https://huggingface.co/lodestones/MOSS-Image-SFT-8-steps-dmd/resolve/f95df83b5e90ae91ea412434b3f9b7f1c8c6314f/lora.safetensors"
    const val ORIGINAL_BYTES = 1_189_176_800L
    const val ORIGINAL_SHA256 = "4abb14e39c1a59018907581e609f43616ec6810126144ec2b1d2e6f8969628fe"
    const val LABEL = "MOSS-Image speed LoRA (Original)"

    /** What a render sends: the file (a name inside the model's folder) and the strength. */
    data class Pick(val file: String, val strength: Double)

    /** ⭐ Only the built-in SFT 8-step model has two speed LoRAs to choose between. */
    fun offeredFor(spec: ModelSpec?): Boolean = spec?.id == HexAnima.MOSS_ID

    /** ⭐ A node's choice as its param says it: anything but "Original" is Latest, so an old or mistyped value is the default. */
    fun original(p: Map<String, String>): Boolean = p[CHOICE].equals(ORIGINAL, ignoreCase = true)

    /** ⭐ A node's strength, kept in range; 1.0 when blank or not a number. */
    fun strengthOf(p: Map<String, String>): Double =
        (p[STRENGTH]?.toDoubleOrNull() ?: DEFAULT_STRENGTH).coerceIn(STRENGTH_RANGE.start, STRENGTH_RANGE.endInclusive)

    /** ⭐ The pair a render sends for [p]'s model, or null where the model has one fixed LoRA ([offeredFor]). */
    fun pickOf(p: Map<String, String>): Pick? =
        if (!offeredFor(ModelCatalog.byId(p["model"].orEmpty()))) null
        else Pick(if (original(p)) ORIGINAL_FILE else ModelCatalog.MOSS_SFT_LORA, strengthOf(p))

    /** ⭐ Where Original lives: beside the model's other files (the folder it launches from, else our own). */
    fun originalFile(context: Context): File? {
        val spec = ModelCatalog.byId(HexAnima.MOSS_ID) ?: return null
        return listOf(spec.dir(context), spec.ownDir(context)).map { File(it, ORIGINAL_FILE) }
            .firstOrNull { it.length() == ORIGINAL_BYTES } ?: File(spec.ownDir(context), ORIGINAL_FILE)
    }

    fun isInstalled(context: Context): Boolean = originalFile(context)?.length() == ORIGINAL_BYTES

    /** ⭐ Whether a node with [p] needs the download before it can render: Original chosen on SFT, file not here (the 8 Gen 1 route ignores the choice, so asks for nothing). */
    fun needsDownload(context: Context, p: Map<String, String>): Boolean =
        pickOf(p)?.file == ORIGINAL_FILE && !isInstalled(context) && !DitRoute.hexAnima(ModelCatalog.byId(HexAnima.MOSS_ID))

    /** ⚠ Blocking. A `.part`, the size, then SHA-256 (a push or a mirror can end short or wrong); one of them failing deletes it. */
    fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) {
        val target = originalFile(context) ?: throw IOException("$LABEL: the MOSS-Image SFT model is not in the catalogue")
        if (target.length() == ORIGINAL_BYTES) return
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ORIGINAL_FILE + ".part")
        UpscalerCatalog.download(
            Prefs.apply(ORIGINAL_URL), tmp, ORIGINAL_BYTES,
            { p -> onProgress(ModelInstaller.Progress(p.phase, p.done, ORIGINAL_BYTES)) }, isCancelled,
        )
        if (tmp.length() != ORIGINAL_BYTES) {
            val got = tmp.length()
            tmp.delete()
            throw IOException("$LABEL: downloaded $got bytes, expected $ORIGINAL_BYTES")
        }
        val sha = SharedFiles.sha256(tmp, isCancelled)
        if (sha != ORIGINAL_SHA256) {
            tmp.delete()
            throw IOException("$LABEL: the download is not the file (sha256 $sha)")
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        Log.i(TAG, "installed $LABEL (${target.length()} bytes)")
    }
}
