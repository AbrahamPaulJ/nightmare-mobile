package com.abrah.nightmare

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * ⭐ Checkpoints the USER brought — imported from a zip, or copied into the
 * models directory by hand.
 *
 * ⚠⚠ **A custom model is a full [ModelSpec], not a special case.** It is merged
 * into [ModelCatalog.all], so `byId`, `backendTypeOf`, `resolutionOf`,
 * `SelectedModel.set` and the executor's context key all resolve it exactly
 * like a built-in. That is not tidiness: `backendTypeOf` **falls back to
 * `sd15npu` for an id it does not know**, so a custom SDXL model the catalogue
 * could not see would launch the backend `--type sd15npu` and render at 512 in
 * silence. Being invisible to `byId` is the failure mode, not being absent from
 * a list.
 *
 * ## How a folder's family is decided — three ways, in this order
 *
 * **1. A marker the person put there, including UPSTREAM's** ([UPSTREAM_MARKS]).
 * `ZIMAGE`, `KLEIN`, `ANIMA`, `SDXL`, `finished`, `npucustom` — read in
 * upstream's own precedence, so a folder that works in LocalDream works here
 * unchanged.
 *
 * ⚠⚠⚠ **This file used to argue the opposite**, at length: that a marker is
 * a claim that can be wrong, that upstream's importer writes `npucustom` onto
 * every import including SDXL ones, and therefore that inference from files is
 * strictly better. Every word of that is still TRUE and the conclusion was
 * still wrong, because it optimised for a mislabelled zip nobody had and taxed
 * a person who assembles folders by hand every single time. Reported
 * 2026-09-22: *"for most users they have to unzip, create the proper dummy file
 * and zip it, and or keep two zip files just to import a flux/z-image model.
 * That's a huge hassle and storage being used up."*
 *
 * ⇒ A marker is somebody SAYING what this is. Inference is a guess made when
 * nobody has. A guess does not outrank a statement, and `CLAUDE.md`'s rule —
 * follow upstream, justify every deviation — was the tiebreak all along.
 *
 * **2. The files, when no marker says.** The CLIP side is unambiguous: SD 1.5
 * ships one `clip_v2.mnn`, SDXL ships `clip_2.mnn` (CLIP-G) beside `clip.mnn`.
 * No archive contains both.
 *
 * **3. The weights themselves**, for a DiT folder with neither ([ditFamilyOf]).
 *
 * ⚠ The property worth keeping from 2: a *partial* directory can never be
 * MISCLASSIFIED, only unclassifiable — the discriminators are disjoint, so a
 * half-extracted SDXL model is never mistaken for an SD 1.5 one. It is listed
 * as partial with [ModelSpec.missing] naming what is absent, exactly like a
 * half-downloaded built-in.
 *
 * ⇒ A model directory pushed over adb (`notes/HANDOFF.md` §5) is picked up
 * with no extra step whichever of the three applies.
 *
 * ⚠ What IS taken from upstream — and what DreamUI dropped — is
 * [Config]: an optional `config.json` inside the model directory carrying the
 * checkpoint's own label and prompts. DreamUI replaced it with one hardcoded
 * neutral prompt for every import.
 */
object CustomModels {

    private const val TAG = "CustomModels"
    private const val BUFFER = 1 shl 16

    /** ⚠ SD 1.5's CLIP, and only SD 1.5's. See the class note. */
    private const val SD15_MARK = "clip_v2.mnn"

    /** ⚠ SDXL's second encoder (CLIP-G). Absent from every SD 1.5 archive. */
    private const val SDXL_MARK = "clip_2.mnn"

    /**
     * ⭐ npuforge's SD 1.5 inpainting export: an empty file beside a 9-channel
     * `unet.bin`. Nothing else in the folder distinguishes it from a plain SD
     * 1.5 package, and launching it as `sd15npu` feeds a 4-channel latent to a
     * 9-channel `conv_in`. ⇒ It selects [ModelCatalog.SD15_NPU_INPAINT].
     */
    private const val INPAINT_MARK = "INPAINT"

    /**
     * ⚠ Anima's first DiT half. Absent from SD 1.5 and SDXL, which ship one
     * `unet.bin`. ⚠⚠ Not `tokenizer_t5.json` alone and not the upstream `ANIMA`
     * marker file: a marker is a claim (see the class note), a 2 GB graph is not.
     */
    private const val ANIMA_MARK = "unet_part1.bin"

    /**
     * ⭐⭐⭐ **The DiT markers, and the one kind this app WRITES.**
     *
     * ⚠⚠⚠ Every other marker above is a file that came with the model — a
     * marker is a claim, and a 2 GB graph is a better claim than a note
     * saying so. A DiT package was held not to work that way: FLUX.2 Klein
     * and Z-Image ship the SAME four filenames, so nothing in the directory
     * distinguishes them.
     *
     * ⭐⭐⭐ **Rule changed 2026-09-22, at the user's ask.** The filenames do
     * not distinguish them; the first 36–60 KB of `dit.safetensors` does, and
     * [ditFamilyOf] reads it. ⇒ **A marker is no longer required.** It is
     * written by [importDit] and by [detectDit] as a CACHE, so a scan stays
     * one `stat` per directory, and a folder pushed over adb with no marker is
     * adopted on the next scan instead of being ignored.
     *
     * ⚠ What forced it: a user reported *"you have to import from the app
     * now"* and *"please get rid of the verifying stuff"*. The marker was the
     * wall, not the size and header checks they blamed — and it is the one
     * requirement nobody could have guessed from the outside, because the file
     * is empty and its name appears in no error message.
     *
     * ⚠ Empty files. Only the name means anything.
     */
    const val ZIMAGE_MARK = "zimage.dit"
    const val FLUX2_MARK = "flux2.dit"

    /**
     * ⭐ Ours, because upstream has no Krea 2 import and no 9B one: an imported
     * Krea 2 checkpoint, and a FLUX.2 folder (`KLEIN`) whose weights are
     * **Klein 9B** — same family and sampler, but its parts are the 9B's
     * Qwen3-8B encoder, never the shared 4B one ([ModelSpec.ownDitParts]).
     */
    const val KREA2_MARK = "KREA2"
    /** ⭐ Ours: an Anima `.safetensors` imported for the DiT engine ([Family.ANIMA_DIT]). */
    const val ANIMA_DIT_MARK = "ANIMADIT"
    const val KLEIN9B_MARK = "KLEIN9B"
    /** ⭐ Ours: a FLUX.1 import that is a FILL model ([isFluxFill], GitHub #183): inpaint only ([ModelSpec.fill]). */
    const val FLUX_FILL_MARK = "FLUXFILL"

    /** ⭐ An Anima DiT folder holding the 2.9B (40 blocks, [ANIMA_BLOCKS]): a base model, so base defaults. */
    const val ANIMA29_MARK = "ANIMA29"

    /** ⭐ Ours: an imported MOSS-Image checkpoint ([Family.MOSS]), which upstream has no import for. */
    const val MOSS_MARK = "MOSS"

    /** ⭐ Ours: an imported FLUX.3 Image Klein checkpoint ([Family.FLUX3]), the tester's ask (TG #7254, 2026-10-27). */
    const val FLUX3_MARK = "FLUX3"

    /** ⭐ Ours: an imported FLUX.1 checkpoint ([Family.FLUX1]); it read as Klein 4B before 1.6.285. */
    const val FLUX1_MARK = "FLUX1"

    /** ⭐ Ours: an imported Fibo 2.0 checkpoint ([Family.FIBO2]); a Fibo GGUF read as Z-Image before 1.6.249. */
    const val FIBO2_MARK = "FIBO2"

    /** ⭐ Ours: an imported MiniMax H3 Image checkpoint ([Family.H3IMAGE], the user 2026-11-20). */
    const val H3IMAGE_MARK = "H3IMAGE"

    /**
     * ⭐ A MOSS import whose NAME says it is few-step (a DMD LoRA baked in: molbal's "Turbo GGUF (8 step)"): 8 steps at
     * CFG 1. Without it a MOSS import is taken for a base fine-tune (Moody Moss Mix: 25 steps, CFG 3), since nothing in
     * the weights says which ([mossFewStep]).
     */
    const val MOSS_FEW_STEP_MARK = "MOSSFAST"

    /**
     * ⭐ A MOSS import with the 8-step speed-up switched OFF (the model card's ⋮). The speed-up is ON by default
     * (the user's call, 2026-10-24, a tester asking why an import is slower than the built-in): the built-in's
     * lodestones DMD LoRA, read from the donor's folder ([PARTS_FROM_FILE]), at 8 steps and CFG 1.
     */
    const val MOSS_NO_SPEED_MARK = "MOSSNOSPEED"

    /** ⭐ Whether [dir] (a MOSS import) can take the speed-up: not few-step already, and its donor holds the LoRA. */
    fun mossSpeedAvailable(dir: File): Boolean =
        File(dir, MOSS_MARK).isFile && !mossIsFewStep(dir) && mossSpeedLora(dir) != null

    /**
     * ⭐ A few-step MOSS import: the mark written at import, or its folder's name (Telegram #9488, 2026-11-20: an import
     * named `...-6step-Q4_0`, made before the mark, got the 8-step LoRA on top once its donor had one: 10 to 17+ min on
     * the CPU, and the "made for 8 steps" note at 4).
     */
    internal fun mossIsFewStep(dir: File): Boolean = File(dir, MOSS_FEW_STEP_MARK).isFile || mossFewStep(dir.name)

    /**
     * ⭐ The speed-up's file in [dir]'s donor, or null. SFT's since GitHub #94, else `dmd8.safetensors`: what Base holds,
     * what the 4-step model calls its own 4-step one ([mossSpeedSteps]), and what an SFT not yet updated still holds.
     */
    internal fun mossSpeedLora(dir: File): String? {
        // ⭐ Its own reference first: what a deleted donor left it ([SharedFiles.referDonorParts]).
        val donor = runCatching { File(dir, PARTS_FROM_FILE).readText().trim() }.getOrNull()?.takeIf { isValidName(it) }
        return listOf(ModelCatalog.MOSS_SFT_LORA, ModelCatalog.MOSS_LORA).firstOrNull {
            SharedFiles.resolve(dir, it) != null || (donor != null && File(File(dir.parentFile, donor), it).isFile)
        }
    }

    /**
     * ⭐ The steps that LoRA was made for. ⚠ The 4-step model's has the 8-step one's old NAME: an import beside it alone ran a 4-step LoRA
     * at 8 steps. Its length tells them apart.
     */
    internal fun mossSpeedSteps(dir: File): Int {
        val name = mossSpeedLora(dir) ?: return 8
        val donor = runCatching { File(dir, PARTS_FROM_FILE).readText().trim() }.getOrNull()?.takeIf { isValidName(it) }
        val file = SharedFiles.resolve(dir, name) ?: donor?.let { File(File(dir.parentFile, it), name) } ?: return 8
        val four = ModelCatalog.byId(MossModes.FOUR)
        return if (name == ModelCatalog.MOSS_LORA && four != null && file.length() == four.files.firstOrNull { it.name == name }?.bytes) four.steps else 8
    }

    fun mossSpeedOn(dir: File): Boolean = mossSpeedAvailable(dir) && !File(dir, MOSS_NO_SPEED_MARK).isFile

    /**
     * ⭐ TG-109: whether an imported MOSS in [dir] runs on the 8 Gen 1's NPU ([HexAnima.wantsMossSpec]): a file its converter reads, with the
     * speed-up of SFT (6 to 8 steps) on, for that runner has no other way to draw. ⚠ So never one that is few-step already, one beside the
     * 4-step or Base model alone, or one with its speed-up off: those go on with the GPU or CPU.
     */
    fun mossOnGen1(dir: File): Boolean =
        mossSpeedOn(dir) && mossSpeedLora(dir) == ModelCatalog.MOSS_SFT_LORA && DitWeights.mossConverts(File(dir, DIT_GGUF))

    fun setMossSpeed(dir: File, on: Boolean) {
        val mark = File(dir, MOSS_NO_SPEED_MARK)
        if (on) mark.delete() else mark.writeBytes(ByteArray(0))
    }

    /**
     * ⭐ One line, a model id: an import that borrows that installed model's parts ([ModelSpec.partsFrom]) instead of
     * a copy of its own. A MOSS import beside the built-in reads its 5.6 GB of encoder, VAE and tokenizer from there.
     */
    const val PARTS_FROM_FILE = "parts-from"

    /** The DiT weights as GGUF — the backend prefers it to `dit.safetensors` (014). */
    const val DIT_GGUF = "dit.gguf"

    /**
     * ⭐⭐⭐ **UPSTREAM's marker filenames, honoured as-is.**
     *
     * Reported 2026-09-22 by a user who assembles model folders by hand:
     * *"a couple updates back, having only SDXL or ANIMA or KLEIN or ZIMAGE or
     * npucustom or v3 or finished files was enough. i want that back — also why
     * use flux2.dit instead of KLEIN?"*
     *
     * ⚠⚠⚠ **A fair question with no good answer.** `flux2.dit` and
     * `zimage.dit` were invented here while `xororz/local-dream` has used
     * `KLEIN` and `ZIMAGE` all along — and `CLAUDE.md` says in plain words to
     * follow upstream and treat a deviation as needing its own justification.
     * This one had none. The cost fell on people: a folder that works in
     * LocalDream had to be re-zipped with a second dummy file to work here, or
     * kept twice.
     *
     * ⇒ These are read FIRST, in upstream's own precedence
     * (`data/Model.kt`, `scanCustomModels`), and [markOf] WRITES `KLEIN` /
     * `ZIMAGE` now. Our two old names are still read so folders this app
     * already created keep working.
     *
     * ⚠ `finished` and `npucustom` do not name a family — upstream uses them
     * for a CPU and an NPU SD 1.5 respectively. Both read as SD 1.5, and
     * [isSd15Mnn] tells them apart by their files; a folder that is not one fails at LAUNCH with the
     * backend's own words, which is what §3b already argues for a QNN import.
     */
    /**
     * ⭐ An SDXL package for the CPU (MNN, upstream's `sdxlmnn`, backend 036): `unet.mnn` beside SDXL's second
     * CLIP and no `unet.bin`. GitHub #58: 8 Gen 2 users on Local Dream's light SDXL models.
     */
    fun isSdxlMnn(dir: File): Boolean =
        File(dir, "unet.mnn").isFile && !File(dir, "unet.bin").isFile && File(dir, SDXL_MARK).isFile

    /** ⭐ An SD 1.5 package for the CPU and GPU ([ModelCatalog.SD15_CPU]): `unet.mnn`, no `unet.bin`, not [isSdxlMnn]. */
    fun isSd15Mnn(dir: File): Boolean =
        File(dir, "unet.mnn").isFile && !File(dir, "unet.bin").isFile && !isSdxlMnn(dir)

    val UPSTREAM_MARKS: List<Pair<String, Family>> = listOf(
        "ZIMAGE" to Family.ZIMAGE,
        "KLEIN" to Family.FLUX2,
        "QWEN_IMAGE_2_1" to Family.QWEN21,
        "ANIMA" to Family.ANIMA,
        "SDXL" to Family.SDXL,
        "finished" to Family.SD15,
        "npucustom" to Family.SD15,
    )

    /**
     * ⭐⭐ Where a DiT family's SHARED parts live — the text encoder, VAE
     * and tokenizer, which are ours and identical for every model of the
     * family. Beside the model directories, never inside one.
     *
     * ⚠⚠ The backend resolves them from here too, and the two must agree:
     * `backend-patches/010`, `ditFile()` in `main.cpp`. An imported model
     * that the app calls installed and the backend cannot open is the worst
     * of both.
     * ⚠ Symlinks would avoid the copy and do not work: this is FUSE-emulated
     * external storage.
     */
    const val DIT_SHARED = "_dit_shared"

    /** ⚠ npuforge's graph-contract marker, beside the weights. */
    const val LONG_CONTEXT_FILE = "qnn_context.txt"
    const val LONG_CONTEXT_231 = "231_masked_v1"

    /** `<N>_masked_v1`: 231 (plain SDXL, 3 chunks) or 462 (SDXL Swap v2, 6). */
    private val LONG_CONTEXT = Regex("""(\d+)_masked_v1""")

    /**
     * The scan result, as a process-global.
     *
     * ⚠ Same reasoning as [SelectedModel]: [ModelCatalog] is a static object
     * read from a static node registry built without a `Context`, so a scan
     * that needed one passed down would have to change every caller. It is
     * refreshed by [scan] and read by [ModelCatalog.all].
     *
     * ⚠⚠ Empty until [scan] runs, which is why [SelectedModel.load] calls it
     * rather than documenting an ordering rule: `load` drops a stored id the
     * catalogue cannot see, so a scan that happened afterwards would silently
     * reset a user whose selected checkpoint is a custom one back to
     * [V1_MODEL] on every launch. Both entry points already call `load`.
     */
    @Volatile
    private var scanned: List<ModelSpec> = emptyList()

    /** What the last [scan] found. ⚠ Merged into [ModelCatalog.all]. */
    val registered: List<ModelSpec> get() = scanned

    /**
     * Where a zip waits to be imported headlessly.
     *
     * ⚠ Deliberately the same shape as the plugin inbox
     * (`files/plugins-inbox/`, `notes/HANDOFF.md` §5) so there is one pattern
     * for "the user put a file here for the app to install", and so the import
     * is drivable with no screen and no SAF picker.
     */
    fun inbox(context: Context): File = File(context.getExternalFilesDir(null), "models-inbox")

    // ---- scanning --------------------------------------------------------

    /**
     * Re-reads the models directory and replaces [registered].
     *
     * ⚠ Re-scanned rather than cached, because the normal way a custom model
     * arrives is a copy made while the app was running.
     *
     * ⚠ Blocking (it stats a directory per model). Cheap enough for the main
     * thread at startup; the harness runs it on IO anyway.
     */
    fun scan(context: Context): List<ModelSpec> {
        runCatching { recoverReplaced(context) }
        runCatching { clearRemoved(context) }.onFailure { Log.w(TAG, "a removed model's folder stays: ${it.message}") }
        runCatching { freeTakenNames(ModelCatalog.root(context)) }
        val builtIn = ModelCatalog.builtIn.map { it.id }.toSet()
        // ⚠ Without case, as the storage matches folder names (audit A02-2).
        val builtInLower = builtIn.mapTo(HashSet()) { it.lowercase() }
        val videoLower = ModelCatalog.video.mapTo(HashSet()) { it.id.lowercase() }
        val found = ModelCatalog.root(context).listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(ASIDE) }
            .mapNotNull { dir ->
                when {
                    // ⚠ A collision would SHADOW a built-in: `byId` returns the
                    // first match, so a directory named `absolutereality` would
                    // answer for the catalogue entry and point its downloads at
                    // someone else's files.
                    dir.name.lowercase() in builtInLower -> {
                        Log.w(TAG, "skipping '${dir.name}': id collides with a built-in")
                        null
                    }
                    // ⚠ Audit A02-6: a video model is the catalogue's own too, and never one of these. Its `dit.gguf` names no
                    // picture family, so no marker was ever written and 8 MB of it were read on every refresh.
                    dir.name.lowercase() in videoLower -> null
                    else -> specFor(dir)?.also { relinkLost(context, it, dir) }
                }
            }
            .sortedBy { it.label.lowercase() }
            .let { own -> own + localDream(builtIn + own.map { it.id }) }
        scanned = found
        Log.i(TAG, "scan found ${found.size}: ${found.joinToString { "${it.id}(${it.family})" }}")
        return found
    }

    /**
     * ⭐⭐ Local Dream's own models in its public folder ([LocalDreamModels]): its imports (by its
     * markers — never a guess, never a marker written). Its SDXL built-ins are this catalogue's own ([LocalDreamModels.SDXL_BUILT_INS]).
     * Each carries its folder as [ModelSpec.home]. ⚠ An id this app already has (a built-in, or
     * one of our imports) is skipped: ours wins, and a catalogue id resolves to Local Dream's copy
     * through [ModelSpec.dir] anyway.
     */
    private fun localDream(taken: Set<String>): List<ModelSpec> {
        if (!LocalDreamModels.available()) return emptyList()
        return LocalDreamModels.root().listFiles().orEmpty()
            .filter { it.isDirectory && it.name !in taken && it.name !in LocalDreamModels.SDXL_BUILT_INS && !it.name.startsWith("_") }
            .mapNotNull { dir ->
                val family = UPSTREAM_MARKS.firstOrNull { (name, _) -> File(dir, name).isFile }?.second
                    ?: return@mapNotNull null
                val cfg = Config.read(dir)
                val label = cfg.label ?: dir.name
                longIf(dir, customSpec(dir, cfg, swapIf(dir, family)))
                    .copy(label = label, home = dir.absolutePath)
            }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * A [ModelSpec] for one directory, or null when it is not a model at all.
     *
     * ⚠ Null for an unrecognisable directory rather than a guess. The models
     * root also holds `cache/` subdirectories the backend writes, and a
     * half-copied tree with no CLIP file yet is not something to describe.
     */
    private fun specFor(dir: File): ModelSpec? {
        // ⭐⭐⭐ **A DECLARED family wins, and upstream's names count.**
        //
        // ⚠⚠ First and alone: a marker is somebody saying what this folder is,
        // and the file-based inference below is a guess made when nobody has.
        // Guessing over a statement is how a folder someone assembled by hand
        // gets classified as something else.
        // ⚠ Upstream's precedence, not ours: ZIMAGE, KLEIN, ANIMA, SDXL, then
        // the two that only mean "SD 1.5" ([UPSTREAM_MARKS]).
        UPSTREAM_MARKS.firstOrNull { (name, _) -> File(dir, name).isFile }
            ?.let { (_, family) -> return longIf(dir, customSpec(dir, Config.read(dir), swapIf(dir, family))) }

        val marked = listOfNotNull(
            Family.SD15.takeIf { File(dir, SD15_MARK).isFile },
            Family.SDXL.takeIf { File(dir, SDXL_MARK).isFile },
            Family.ANIMA.takeIf { File(dir, ANIMA_MARK).isFile },
            // ⚠ Our own two, kept readable for folders this app already wrote
            // before it adopted upstream's names.
            Family.ZIMAGE.takeIf { File(dir, ZIMAGE_MARK).isFile },
            Family.FLUX2.takeIf { File(dir, FLUX2_MARK).isFile },
            Family.KREA2.takeIf { File(dir, KREA2_MARK).isFile },
            Family.ANIMA_DIT.takeIf { File(dir, ANIMA_DIT_MARK).isFile },
            Family.MOSS.takeIf { File(dir, MOSS_MARK).isFile },
            Family.FLUX3.takeIf { File(dir, FLUX3_MARK).isFile },
            Family.FLUX1.takeIf { File(dir, FLUX1_MARK).isFile },
            Family.FIBO2.takeIf { File(dir, FIBO2_MARK).isFile },
            Family.H3IMAGE.takeIf { File(dir, H3IMAGE_MARK).isFile },
        )
        // ⭐⭐⭐ **A DiT folder pushed over adb has no marker, and is a model
        // anyway** — [detectDit] reads the family out of `dit.safetensors`.
        // Reported by a user 2026-09-22: *"you have to import from the app
        // now"*. They were right, and nothing in a hand-assembled directory
        // could have told them to `touch zimage.dit`.
        //
        // ⚠ Only when no marker matched, so this costs one header read per
        // adopted directory, once — [detectDit] writes the marker.
        val found = if (marked.isNotEmpty()) marked else listOfNotNull(detectDit(dir))
        // ⚠ Two present is not a family, it is a mixed directory — someone
        // unpacked two archives into one place. Refusing beats picking one.
        if (found.size != 1) {
            if (found.size > 1) Log.w(TAG, "skipping '${dir.name}': markers for ${found.joinToString()}")
            return null
        }
        // ⭐⭐ An SD 1.5 folder carrying the template's target list is **SD 1.5
        // Swap** — npuforge writes [TemplateLora.TARGETS_FILE] into every Swap
        // export, and it is the one file a LoRA pack cannot do without, so it is
        // the claim and the requirement at once.
        return longIf(dir, customSpec(dir, Config.read(dir), swapIf(dir, found.single())))
    }

    /**
     * ⭐ npuforge SDXL: N = 3x77 or 6x77 tokens (`backend-patches/005`, the
     * backend parses the same marker). Read, never assumed.
     *
     * ⚠ On BOTH of [specFor]'s returns: npuforge writes upstream's `SDXL`
     * marker beside `qnn_context.txt`, so the marker branch is the one its
     * imports take — the counter read 77 on every one until 1.6.077.
     */
    private fun longIf(dir: File, spec: ModelSpec): ModelSpec {
        if (spec.family == Family.SD15) return longPatchIf(dir, spec)
        if (spec.family != Family.SDXL && spec.family != Family.SDXL_SWAP) return spec
        // ⭐ SDXL MNN: up to three chunks of 77, the context following the prompt (`backend-patches/048`, TG #7227).
        if (isSdxlMnn(dir)) return spec.copy(promptTokens = SDXL_MNN_TOKENS)
        val n = runCatching {
            LONG_CONTEXT.find(File(dir, LONG_CONTEXT_FILE).readText())?.groupValues?.get(1)?.toInt()
        }.getOrNull() ?: return spec
        return if (n > 77 && n % 77 == 0) spec.copy(promptTokens = n) else spec
    }

    /**
     * ⭐ npuforge 1.0.13's plain SD 1.5 export with the masked 231-token UNet as a patch:
     * `swap_features.json` `"long_prompt":{"text_tokens":231,"chunk":77,"patch":"231_masked.patch",...}`.
     * Only when the patch file is there, so a folder that lost it renders at 77 as before.
     */
    private fun longPatchIf(dir: File, spec: ModelSpec): ModelSpec {
        val json = runCatching { File(dir, LONG_PROMPT_FILE).readText() }.getOrNull() ?: return spec
        val block = Regex(""""long_prompt"\s*:\s*\{([^}]*)\}""").find(json)?.groupValues?.get(1) ?: return spec
        val patch = Regex(""""patch"\s*:\s*"([^"/\\]+)""").find(block)?.groupValues?.get(1) ?: return spec
        val n = Regex(""""text_tokens"\s*:\s*(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: return spec
        if (n <= 77 || n % 77 != 0 || !File(dir, patch).isFile) return spec
        return spec.copy(promptTokens = n, longPromptPatch = patch)
    }

    /** npuforge's feature list beside an export, `long_prompt` included. */
    const val LONG_PROMPT_FILE = "swap_features.json"

    /** ⚠ The backend's `kMaxChunks` x 77 (`backend-patches/048`): change both together. */
    internal const val SDXL_MNN_TOKENS = 231

    private fun swapIf(dir: File, family: Family): Family = when {
        !File(dir, TemplateLora.TARGETS_FILE).isFile -> family
        family == Family.SD15 -> Family.SD15_SWAP
        // ⭐ npuforge 1.0.10+ writes it beside an SDXL Swap UNet that kept a feature.
        family == Family.SDXL -> Family.SDXL_SWAP
        else -> family
    }

    /**
     * ⚠ Every family-dependent field comes from [ModelCatalog]'s own constants,
     * never from a literal here. A custom SDXL model that carried its own copy
     * of `SDXL_REQUIRED` would drift from the built-in entries the first time
     * the backend's file list changed, and the symptom is a 3.7 GB import that
     * reports "not installed" forever.
     */
    /** What [familyDefaults] answers: the three knobs a package may omit. */
    private data class Defaults(val scheduler: String, val steps: Int, val cfg: Double)

    /**
     * ⭐⭐⭐ **The generation defaults for a package that declares none.**
     *
     * ⚠⚠⚠ **A `when`, not a chain of `if (family == X)`, and that shape is
     * the whole point.** This was two ternaries reading
     * `if (family == ANIMA) 10 else DEFAULT_STEPS`, and when the DiT families
     * arrived on 2026-09-21 nobody extended them — so an imported Z-Image
     * inherited SD's `dpm`/20/7.5 instead of `euler`/8/1.0. It ran, which is
     * why nothing caught it: **cfg above 1 makes the engine compute the
     * unconditional pass as well**, so 20 steps at cfg 7.5 is ~5x the work of
     * 8 steps at cfg 1, and the output is burnt on a turbo checkpoint.
     * ⇒ An exhaustive `when` makes the next family a compile error.
     *
     * ⚠ `DEFAULT_*` is the BACKEND's default and is correct only for the two
     * QNN families it was written for. Every other family's numbers here are
     * copied from that family's built-in entries, not invented:
     * `ModelCatalog.dit()` and the nine Anima `config.json`s.
     */
    private fun familyDefaults(family: Family): Defaults = when (family) {
        // The backend's own defaults — neutral, and what every SD archive has
        // always been imported with.
        Family.SD15, Family.SD15_SWAP, Family.SDXL, Family.SDXL_SWAP -> Defaults(
            ModelCatalog.DEFAULT_SCHEDULER, ModelCatalog.DEFAULT_STEPS, ModelCatalog.DEFAULT_CFG,
        )
        // ⚠ Every published Anima checkpoint is turbo (`euler`, 10, cfg 1 in
        // all nine `config.json`s), and `dpm` is not even a sampler there.
        Family.ANIMA -> Defaults("euler", 10, 1.0)
        // ⚠⚠ The DiT engine hardcodes euler and expects cfg 1; a fine-tune of
        // a turbo base is still a turbo model. Same numbers as the built-ins.
        Family.ZIMAGE -> Defaults("euler", 8, 1.0)
        Family.FLUX2 -> Defaults("euler", 4, 1.0)
        // ⚠ NOT turbo: upstream's own 20 steps at cfg 1 (440899f).
        Family.QWEN21 -> Defaults("euler", 20, 1.0)
        // Krea 2 Turbo: the fork's README runs 8 steps at cfg 1.
        Family.KREA2 -> Defaults("euler", 8, 1.0)
        // Wan 2.2 Turbo: 4 Self-Forcing steps through `lcm` (`docs/VIDEO-GGML.md` §3).
        Family.WAN -> Defaults("lcm", 4, 1.0)
        // Anima's official turbo: CFG 1, 8–12 steps; the QNN packages' 10.
        Family.ANIMA_DIT -> Defaults("euler", 10, 1.0)
        // MOSS-Image with its 8-step LoRA: 8 steps, no CFG (lodestones' card).
        Family.MOSS -> Defaults("euler", 8, 1.0)
        // Ideogram 4 with its TurboTime LoRA: 8 steps, no CFG (ostris' card, the measured run).
        Family.IDEOGRAM -> Defaults("euler", 8, 1.0)
        // Ideogram 4.6 with its 3-step LoRA: no CFG (its maker's card).
        Family.IDEOGRAM46 -> Defaults("euler", 3, 1.0)
        // ⚠ Never an import: only the catalogue builds the Krea edits. Krea 2 Turbo's recipe.
        Family.KREA2_EDIT -> Defaults("euler", 8, 1.0)
        // MiniMax H3 Image: its six PDD sigmas, at CFG 1 (`dit/100`).
        Family.H3IMAGE -> Defaults("euler", 6, 1.0)
        // FLUX.3 Image Klein, the distilled model: 16 steps, no CFG (upstream sd.cpp's docs/flux3.md).
        Family.FLUX3 -> Defaults("euler", 16, 1.0)
        // FLUX.1 dev: 20 steps, CFG 1 (its guidance is the distilled 3.5). ⚠ A schnell or a turbo import lowers it by hand.
        Family.FLUX1 -> Defaults("euler", 20, 1.0)
        // Fibo 2.0 Edit Turbo: 4 steps, CFG 1 (its recipe in upstream sd.cpp, `fibo2-edit-turbo.json`).
        Family.FIBO2 -> Defaults("euler", 4, 1.0)
    }

    /**
     * ⭐ [familyDefaults], but Anima 2.9B ([ANIMA29_MARK]) is a base model, not the turbo: 28 steps at CFG 4, the
     * floor of its card's 28-50 and 3.5-5 (Gazingstars123/Anima-2.9B). Turbo's 10 at CFG 1 would come out mushy.
     */
    private fun dirDefaults(dir: File, family: Family): Defaults = when {
        family == Family.ANIMA_DIT && File(dir, ANIMA29_MARK).isFile -> Defaults("euler", 28, 4.0)
        // ⭐ The speed-up on ([mossSpeedOn]): the built-in's recipe.
        family == Family.MOSS && mossSpeedOn(dir) -> Defaults("euler", mossSpeedSteps(dir), 1.0)
        // ⭐ An imported MOSS runs without the built-in's LoRA: a base fine-tune unless its name says few-step
        // (25 steps at CFG 3, Moody Moss Mix's card and the DeBand quality variants').
        family == Family.MOSS && File(dir, MOSS_MARK).isFile && !mossIsFewStep(dir) ->
            Defaults("euler", 25, 3.0)
        else -> familyDefaults(family)
    }

    private fun customSpec(dir: File, cfg: Config, family: Family): ModelSpec {
        // ⭐ A FLUX.2 folder holding Klein 9B weights ([KLEIN9B_MARK]): the 9B's
        // own parts, `te=disk` and a 768² start, exactly as the built-in 9B.
        val klein9b = family == Family.FLUX2 && File(dir, KLEIN9B_MARK).isFile
        // ⭐ The weights the backend will load: `dit.gguf` wins (backend 014).
        val weights = if (File(dir, DIT_GGUF).isFile) DIT_GGUF else ModelSpec.DIT_WEIGHTS
        return customSpec(dir, cfg, family, klein9b, weights)
    }

    private fun customSpec(
        dir: File, cfg: Config, family: Family, klein9b: Boolean, weights: String,
    ): ModelSpec = ModelSpec(
        startRes = if (klein9b) Res(768, 768) else if (family == Family.H3IMAGE) ModelCatalog.H3_IMAGE_START else null,
        // ⚠ Qwen and Krea 2 read their own directory only (backend 013/014);
        // a 9B's encoder is not the family's shared one.
        ownDitParts = klein9b || family == Family.QWEN21 || family == Family.KREA2 || family == Family.ANIMA_DIT ||
            family == Family.MOSS || family == Family.FLUX3 || family == Family.FLUX1 || family == Family.FIBO2 ||
            family == Family.H3IMAGE,
        // ⭐ An import that borrows an installed model's parts ([PARTS_FROM_FILE]): MOSS beside the built-in.
        partsFrom = runCatching { File(dir, PARTS_FROM_FILE).readText().trim() }.getOrNull()?.takeIf { isValidName(it) },
        // ⭐ The donor's 8-step LoRA ([mossSpeedOn]), found through [ModelSpec.ownLoraFile].
        ownLora = if (family == Family.MOSS && mossSpeedOn(dir)) mossSpeedLora(dir) else null,
        anima29 = family == Family.ANIMA_DIT && File(dir, ANIMA29_MARK).isFile,
        mossOnGen1 = family == Family.MOSS && mossOnGen1(dir),
        int8Helps = family !in DitRoute.INT8_FAMILIES || DitWeights.int8Helps(File(dir, weights)),
        fill = family == Family.FLUX1 && File(dir, FLUX_FILL_MARK).isFile,
        id = dir.name,
        label = cfg.label ?: dir.name,
        // ⭐ What the conversion kept ([ModelFeatures]) — the node dims the rest.
        features = ModelFeatures.of(dir, family),
        // ⚠⚠ EMPTY, and that is the definition of a custom model: there is no
        // URL that could produce these files. It is also why [ModelSpec.best]
        // is nullable — see the note there.
        builds = emptyList(),
        prompt = cfg.prompt.orEmpty(),
        negative = cfg.negative.orEmpty(),
        // ⭐ The FAMILY's defaults when the package says nothing
        // ([familyDefaults]) — `dpm`/20/7.5 is only right for SD 1.5 and SDXL.
        scheduler = cfg.scheduler?.takeIf { it in ModelCatalog.schedulersFor(family) }
            ?: familyDefaults(family).scheduler,
        steps = cfg.steps ?: dirDefaults(dir, family).steps,
        cfg = cfg.cfg ?: dirDefaults(dir, family).cfg,
        family = family,
        runtime = if (family == Family.SDXL && isSdxlMnn(dir) || family == Family.SD15 && isSd15Mnn(dir)) Runtime.CPU else Runtime.NPU,
        backendType = when (family) {
            Family.SD15 -> if (isSd15Mnn(dir)) ModelCatalog.SD15_CPU
                else if (File(dir, INPAINT_MARK).isFile) ModelCatalog.SD15_NPU_INPAINT
                else ModelCatalog.SD15_NPU
            // ⭐ The same `--type` as SD 1.5: patch 015 finds the template's extra
            // inputs by probing the UNet at load, so nothing at launch says "Swap".
            Family.SD15_SWAP -> ModelCatalog.SD15_NPU
            Family.SDXL -> if (isSdxlMnn(dir)) ModelCatalog.SDXL_MNN else ModelCatalog.SDXL_NPU
            // ⭐ Same `--type` as SDXL: patch 018 probes the UNet for `lora_S` at load.
            Family.SDXL_SWAP -> ModelCatalog.SDXL_NPU
            Family.ANIMA -> ModelCatalog.ANIMA_NPU
            // ⭐ Detected since 2026-09-21 — [importDit] writes [FLUX2_MARK]
            // and [ZIMAGE_MARK], so these two are reached by a real import.
            Family.FLUX2 -> ModelCatalog.KLEIN
            Family.ZIMAGE -> ModelCatalog.ZIMAGE
            // ⭐ A folder with upstream's QWEN_IMAGE_2_1 marker: a LocalDream download, or an import (since 1.6.249).
            Family.QWEN21 -> ModelCatalog.QWEN21
            // ⭐ An imported Krea 2 ([KREA2_MARK], since 1.6.069).
            Family.KREA2 -> ModelCatalog.KREA2
            // ⚠ Krea 2's launch on purpose: "own files, no edit" (ModelCatalog's entry).
            Family.ANIMA_DIT -> ModelCatalog.KREA2
            // ⭐ An imported MOSS-Image ([MOSS_MARK]): the built-in's launch (the engine reads MOSS off the weights).
            Family.MOSS -> ModelCatalog.KREA2
            // ⚠ Unreachable, as MOSS: only the catalogue builds Ideogram 4.
            Family.IDEOGRAM, Family.IDEOGRAM46, Family.KREA2_EDIT -> ModelCatalog.KREA2
            // ⭐ An imported FLUX.3 ([FLUX3_MARK]): the built-in's launch (the engine reads FLUX.3 off the weights).
            Family.FLUX3 -> ModelCatalog.KREA2
            // ⭐ An imported FLUX.1 ([FLUX1_MARK]): the built-in's launch (`dit/092`).
            Family.FLUX1 -> ModelCatalog.KREA2
            // ⭐ An imported Fibo 2.0 ([FIBO2_MARK]): Krea 2's launch; backend 049 adds the vision tower.
            Family.FIBO2 -> ModelCatalog.KREA2
            // ⭐ An imported MiniMax H3 Image ([H3IMAGE_MARK]): the built-in's launch, ClipProj beside it.
            Family.H3IMAGE -> ModelCatalog.KREA2
            // ⚠ Unreachable: nothing imports a video model ([ModelCatalog.WAN22]).
            Family.WAN -> ModelCatalog.WAN
        },
        resolutions = if (family == Family.SD15 && isSd15Mnn(dir)) ModelCatalog.SD15_CPU_SIZES else listOf(
            when (family) {
                // ⚠ 512² for Swap and nothing else: the template ships no patches.
                Family.SD15, Family.SD15_SWAP -> ModelCatalog.SD15_NPU_RES
                Family.SDXL, Family.SDXL_SWAP -> ModelCatalog.SDXL_NPU_RES
                Family.ANIMA -> ModelCatalog.ANIMA_NPU_RES
                Family.FLUX2, Family.ZIMAGE, Family.QWEN21, Family.KREA2, Family.ANIMA_DIT, Family.WAN, Family.MOSS, Family.IDEOGRAM, Family.IDEOGRAM46, Family.KREA2_EDIT, Family.FLUX3, Family.FLUX1, Family.FIBO2, Family.H3IMAGE -> ModelCatalog.DIT_RES
            },
        ),
        requiredFiles = when (family) {
            Family.SD15 -> if (isSd15Mnn(dir)) ModelCatalog.sd15CpuFiles(dir) else ModelCatalog.SD15_REQUIRED
            Family.SD15_SWAP -> ModelCatalog.SD15_SWAP_REQUIRED
            Family.SDXL -> if (isSdxlMnn(dir)) ModelCatalog.SDXL_MNN_REQUIRED else ModelCatalog.SDXL_REQUIRED
            Family.SDXL_SWAP -> ModelCatalog.SDXL_SWAP_REQUIRED
            Family.ANIMA -> ModelCatalog.ANIMA_REQUIRED
            // ⚠ The weights by the name actually on disk — a `.gguf` import
            // has no `dit.safetensors`, and would read as incomplete forever.
            Family.FLUX2, Family.ZIMAGE, Family.KREA2, Family.ANIMA_DIT -> listOf(weights) + DIT_PARTS
            // ⭐ No LoRA here: the speed-up's is the DONOR's file ([mossSpeedOn]), never copied.
            Family.MOSS -> listOf(weights) + DIT_PARTS
            Family.IDEOGRAM -> listOf(weights) + DIT_PARTS + ModelCatalog.IDEOGRAM_LORA
            Family.IDEOGRAM46 -> listOf(weights) + DIT_PARTS + ModelCatalog.IDEOGRAM46_LORA
            Family.FLUX3 -> listOf(weights) + DIT_PARTS
            // ⭐ `llm.gguf` is its T5 (`dit/092`).
            Family.FLUX1 -> listOf(weights) + DIT_PARTS + ModelCatalog.FLUX1_CLIP_L
            // ⭐ Its vision tower too: Fibo reads the picture through it (backend 049).
            Family.FIBO2, Family.KREA2_EDIT -> listOf(weights) + DIT_PARTS + "llm_vision.gguf"
            Family.H3IMAGE -> listOf(weights) + DIT_PARTS + ModelCatalog.H3_CLIPPROJ
            // ⚠ Either format: an alpha.3 folder has `dit.gguf`, alpha.4's `dit.safetensors`.
            Family.QWEN21 -> listOf(weights) + ModelCatalog.QWEN21_PARTS
            Family.WAN -> ModelCatalog.WAN22.requiredFiles
        },
        // ⚠ Not a preference: SDXL's UNet and Anima's two DiT halves do not fit
        // beside their encoders at 1024², and the backend needs telling
        // regardless of where the files came from.
        //
        // ⚠⚠ Per family, matching that family's built-in entries, never written as `!= SD15`: an imported checkpoint is the same
        // weights as the built-in, so it gets the same answer ([ModelCatalog.dit], `te=disk` on a DiT).
        lowram = when (family) {
            Family.SD15, Family.SD15_SWAP -> false
            Family.SDXL, Family.SDXL_SWAP, Family.ANIMA, Family.ZIMAGE, Family.FLUX2 -> true
            // ⚠ The backend runs Qwen `all=disk` whatever this says (013).
            Family.QWEN21 -> false
            // ⚠ Same as Qwen: the backend runs Krea 2 `all=disk` (014).
            Family.KREA2 -> false
            // ⚠ The same launch as Krea 2 (all=disk); 3.1 GB of parts fit anyway.
            Family.ANIMA_DIT -> false
            // ⚠ The same launch as Krea 2 (all=disk), as measured.
            Family.MOSS -> false
            // ⚠ The same launch as Krea 2 (all=disk), as measured.
            Family.IDEOGRAM, Family.IDEOGRAM46, Family.KREA2_EDIT -> false
            // ⚠ The same launch as Krea 2 (all=disk).
            Family.FLUX3 -> false
            // ⚠ The same launch as Krea 2; the engine streams its DiT alone (`dit/092`).
            Family.FLUX1 -> false
            // ⚠ The same launch as Krea 2 (all=disk).
            Family.FIBO2 -> false
            Family.H3IMAGE -> false
            Family.WAN -> false
        },
        // ⚠⚠ **No arch claim.** Nothing in a QNN context directory says which
        // HTP it was compiled for — `QnnSystemContext` gives the IO contract
        // and nothing else — so any number here would be invented. A built-in
        // entry knows because we recorded which archive it came from; this one
        // cannot. ⇒ Let it try and let the failure say what happened, which is
        // upstream's position too (`../LocalDream/docs/DEVICE-SUPPORT.md`).
        // ⭐⭐ …but a DiT family's floor IS known, and the paragraph above
        // does not apply to it. The reason a QNN import claims nothing is that
        // the context binary alone says which HTP it was built for; a DiT
        // package has no context binary at all — the arch floor belongs to
        // `libdit_engine.so`, is the same for every checkpoint of the family,
        // and is the number the built-in entries and the Flows gate both use.
        // ⭐ An imported DiT may be any dtype; v75 runs a quantised one on the NPU ([ModelCatalog.DIT_GGML_MIN_ARCH]).
        minHtpArch = if (family.dit) ModelCatalog.DIT_GGML_MIN_ARCH else 0,
        isCustom = true,
    )

    /**
     * ⭐⭐ **An imported DiT that is probably too big for this phone's RAM** —
     * a WARNING, never a refusal (the user's call, 2026-10-01: an estimate that
     * guesses wrong must not block a file that would have run).
     *
     * ⚠ The line is the weights against [DIT_RAM_SHARE] of `MemTotal`, from
     * the 12 GB S25 Ultra (11.4 GB visible): Z-Image's 6.16 GB DiT renders
     * (te=disk), Krea 2's 6.84 GB was reaped while loading, Klein 9B's 5.6 GB
     * renders at 768² and is sometimes reaped at 1024² (`docs/DIT.md` §9c).
     * 0.55 × 11.4 = 6.3 GB sits between the two. Reported 2026-10-01: a 9.74 GB
     * Q8_0 Klein 9B on a 16 GB phone failed with a bare EOF — 9.74 > 8.7.
     */
    fun ramTight(spec: ModelSpec, context: Context, ramBytes: Long): Boolean {
        if (!spec.isCustom || !spec.isDit || ramBytes <= 0L) return false
        val d = spec.dir(context)
        val weights = listOf(File(d, DIT_GGUF), File(d, ModelSpec.DIT_WEIGHTS)).firstOrNull { it.isFile }
            ?: return false
        return weights.length() > ramBytes * DIT_RAM_SHARE
    }

    const val DIT_RAM_SHARE = 0.55

    /** ⚠ A DiT package's parts besides its weights — the same three in every family but Qwen. */
    private val DIT_PARTS = listOf("llm.gguf", "vae.safetensors", "tokenizer.json")

    // ---- importing -------------------------------------------------------

    /**
     * The last path segment of a zip entry name, splitting on **both**
     * separators.
     *
     * ⚠⚠ **`\` as well as `/`, and this is not defensive programming.** The ZIP
     * spec mandates forward slashes, but Windows PowerShell's `Compress-Archive`
     * writes backslashes — and it is the obvious way a contributor on Windows
     * packages a model they just converted, since the conversion pipeline is a
     * PC step (`../LocalDream/docs/CONVERSION.md`).
     *
     * ⚠⚠ The failure it caused was silent and misleading. Backslash is an
     * ordinary filename character on Android, so every entry extracted
     * *successfully* under a literal name like
     * `output_512\qnn_models_8gen2\clip_v2.mnn`; nothing threw, the directory
     * filled up, and the import was then rejected as "not a checkpoint" — which
     * blames the archive for holding the right files under the wrong names.
     * Measured on device 2026-09-10, and invisible to the JVM tests because
     * `ZipOutputStream` writes conformant names.
     *
     * ⚠ Note `java.util.zip` does NOT normalise this and neither do the usual
     * inspection tools: Python's `namelist()` shows forward slashes for the same
     * archive, which is what made the first reading of the bug wrong.
     *
     * ⭐ Taking the last segment is also what makes Zip Slip impossible here —
     * a `../../evil` entry flattens to `evil` — so the flattening the backend
     * needs and the traversal guard are the same line.
     */
    private fun basename(entry: String): String =
        entry.substringAfterLast('/').substringAfterLast('\\')

    /**
     * ⚠ A directory name: no separators, no leading dot or underscore, not empty.
     * ⚠⚠ The underscore because `_loras`, `_dit_shared`, `_controlnet` live beside the models, and both imports
     * `deleteRecursively` the directory they are given first: a typed `_loras` deleted every installed LoRA.
     */
    fun isValidName(name: String): Boolean =
        name.isNotBlank() &&
            name.none { it == '/' || it == '\\' || it == ':' } &&
            !name.startsWith(".") && !name.startsWith("_")

    /**
     * ⭐ The name an import takes when the user left the box EMPTY — the zip's own
     * file name. Asked for 2026-09-16.
     *
     * ⚠ Made safe by the same rule [isValidName] checks (no separators, no
     * leading dot), and numbered past anything [taken] — a built-in id or a
     * model already on disk — because [import] DELETES an existing directory of
     * that name before unpacking. A typed name is the user's explicit choice; a
     * derived one must never silently replace a model.
     *
     * ⚠ A provider can report no name, or `document.zip`; both still give a
     * usable id rather than a refusal.
     */
    fun nameFromFile(displayName: String?, taken: Set<String>): String {
        // ⚠⚠ EVERY extension an import can arrive with, not just `.zip`.
        // The DiT import takes a bare `.safetensors`, and leaving the suffix on
        // produced the model directory — and the label on the card —
        // `intorealism_zitV90_(1).safetensors`.
        val base = displayName.orEmpty()
            .substringAfterLast('/')
            .let { n ->
                val ext = listOf(".zip", ".safetensors", ".gguf", ".ckpt")
                    .firstOrNull { n.endsWith(it, ignoreCase = true) }
                if (ext != null) n.dropLast(ext.length) else n
            }
            .map { if (it == '/' || it == '\\' || it == ':' || it.isWhitespace()) '_' else it }
            .joinToString("")
            // ⚠ Both at once: `_.name` lost its `_` last and kept the dot, a name [isValidName] refuses.
            .trimStart('.', '_')
            .trimEnd('_')
            .ifBlank { "imported" }
        // ⚠ Audit A02-2: names are compared without case. Shared storage matches folder names that way, so
        // `ponyrealism_v23` WAS the installed `PonyRealism_v23`, and the import replaced it unasked.
        val lower = taken.mapTo(HashSet()) { it.lowercase() }
        if (base.lowercase() !in lower) return base
        var n = 2
        while ("${base}_$n".lowercase() in lower) n++
        return "${base}_$n"
    }

    /** Whether [name] would shadow a catalogue entry (a built-in or a video model; ⚠ without case, audit A02-2). */
    fun isReserved(name: String): Boolean =
        (ModelCatalog.builtIn + ModelCatalog.video).any { it.id.equals(name, ignoreCase = true) }

    // ---- replacing a folder that is already there (audit A02-1) ----------------------------------------------

    private const val ASIDE = ".replaced-"

    /** ⚠ CK-B4: whether [t] is the storage running out (a write's ENOSPC, at any depth). */
    internal fun outOfStorage(t: Throwable): Boolean =
        generateSequence(t) { it.cause }.take(6).any { "ENOSPC" in it.message.orEmpty() || "No space left" in it.message.orEmpty() }

    /**
     * ⭐ What an import of [name] says when it failed with [t]: that the storage is full when it is, with how much more it
     * needs when that is known ([missing]), else [t] as it came. ⚠ [t] stays its cause: [outOfStorage] asks the causes, so
     * [MrjCatalog.keepsSaved] still knows it in every language.
     */
    internal fun storageSaid(context: Context, name: String, t: Throwable, missing: Long? = null, replaces: Boolean = false): Throwable {
        if (!outOfStorage(t)) return t
        val words = if (missing == null) context.getString(if (replaces) R.string.import_full_replace else R.string.import_full_new, name)
        else context.getString(if (replaces) R.string.import_full_replace_gb else R.string.import_full_new_gb, name, gbUp(missing))
        return IOException(words, t)
    }

    /**
     * ⭐ What the import of [name] says when it failed with [t]. ⚠ No room for the parts it shares is an import that did not fit, never
     * "download again" ([ModelInstaller.whyFailed]): the person picked a file. ⚠ Without a number: the parts are known here, the file's size is not.
     */
    internal fun importFailed(context: Context, name: String, t: Throwable): String =
        if (generateSequence(t) { it.cause }.take(6).any { it is ModelInstaller.NoSpace })
            context.getString(R.string.models_import_failed, context.getString(R.string.import_full_new, name))
        else ModelInstaller.whyFailed(context, t, context.getString(R.string.models_import_failed, t.message.toString()))

    /** ⚠ In a folder an import is still writing: one left by a killed app is an import's, and the next try may take it. */
    private const val IMPORTING = ".importing"

    /** ⭐ What [beginReplace] did with the folder an import takes the name of: put back by [failed], dropped by [done]. */
    internal class Replace(
        private val context: Context, private val dir: File, internal val aside: File?,
        /** ⭐ The label of the model set aside when every file of it was here; null when it already missed some, or there was none. */
        internal val whole: String? = null,
    ) {
        /**
         * ⭐ CK-B4: what to say when the import failed. A copy that ran out of storage with the old model kept beside
         * it says what to do; the old model is back by then ([failed]). Anything else is said as it came.
         * ⭐ With no old model the same sentence without it ([storageSaid]): the first import of a name showed "write failed:
         * ENOSPC (No space left on device)" (the user's choice, 2026-12-24).
         */
        fun said(t: Throwable, missing: Long? = null): Throwable = storageSaid(context, dir.name, t, missing, replaces = aside != null)
        fun failed() { dir.deleteRecursively(); if (aside?.isDirectory == true) aside.renameTo(dir); replacing.remove(dir.name) }
        // ⚠ The mark first: deleting gigabytes takes seconds, and killed in them the whole model stayed "unfinished" for good.
        fun done() { DitRoute.dropAppPick(context, dir.name); landed(dir); aside?.let { keepOwn(it, dir); dropAside(dir.parentFile!!, it) }; replacing.remove(dir.name) }
    }

    /**
     * ⭐ Deletes a folder set aside, after giving away what is still read in it. ⚠⚠ The new import's parts are often the OLD
     * folder's (same size, so [ownPartsPlan] and [ditPartsPlan] refer to them instead of downloading): deleted with it, the new
     * model had no encoder or VAE and Repair fetched gigabytes again. ⚠ A part that cannot be moved keeps the folder: the next
     * [recoverReplaced] tries again.
     */
    private fun dropAside(root: File, aside: File) {
        if (runCatching { SharedFiles.handOver(root, aside) }.isSuccess) aside.deleteRecursively()
    }

    /**
     * ⭐ GitHub #239: a MOSS import made again under its name keeps its Speed-up switched off. The new folder had no mark, so it was on again, unsaid.
     */
    private fun keepMossSpeed(old: File, new: File) {
        if (File(old, MOSS_NO_SPEED_MARK).isFile && File(new, MOSS_MARK).isFile) runCatching { setMossSpeed(new, false) }
    }

    /** ⚠ In a folder set aside whose settings the new one has already. */
    private const val CARRIED = ".carried"

    /**
     * ⭐ What the person set on a model stays when it is imported again under its name: MOSS's Speed-up, its name and its saved defaults.
     * ⚠ Once ([CARRIED]): an old folder that cannot be dropped ([dropAside]) is asked at every scan, and it undid what was set since.
     * ⚠ Nothing is taken out of it: it is put back, name and all, when the new one loses a file ([recoverReplaced]).
     */
    private fun keepOwn(old: File, new: File) {
        if (File(old, CARRIED).isFile) return
        keepMossSpeed(old, new)
        // ⚠ Another kind of model under the same name takes neither: the steps and the name belonged to the old one.
        val was = specFor(old)?.family
        if (was != null && specFor(new)?.family == was) runCatching { Config.carry(old, new) }.onFailure { Log.w(TAG, "'${new.name}' lost its name and defaults: ${it.message}") }
        runCatching { File(old, CARRIED).writeBytes(ByteArray(0)) }
    }

    /** ⭐ An import is whole. ⚠ What its archive notes as set in the app was set in somebody else's ([Config.disown]): asked while the mark is there. */
    private fun landed(dir: File) {
        val mark = File(dir, IMPORTING)
        if (!mark.isFile) return
        runCatching { Config.disown(dir) }
        mark.delete()
    }

    /** ⚠ Rounded UP to a tenth: a number a person frees and still falls short of is worse than none. */
    internal fun gbUp(bytes: Long): String =
        "%.1f".format(java.util.Locale.ROOT, kotlin.math.ceil(bytes.coerceAtLeast(1L) / 1e8) / 10.0)

    /**
     * ⭐ The picked file as an import reads it, counted, so a full disk can say how much is still missing. ⚠ The size is the
     * open file's own; a provider that streams (a cloud drive) has none, and then nothing is claimed.
     */
    internal class Picked(private val source: () -> InputStream) {
        private var size = 0L
        private var read = 0L

        fun open(): InputStream {
            val s = source()
            size = (s as? java.io.FileInputStream)?.let { f -> runCatching { f.channel.size() }.getOrNull() } ?: 0L
            read = 0L
            return object : java.io.FilterInputStream(s) {
                override fun read(): Int = super.read().also { if (it >= 0) read++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
                override fun skip(n: Long): Long = super.skip(n).also { read += it }
                override fun markSupported() = false
            }
        }

        /** ⭐ What was still to be written when the disk filled: the unread rest, at the size [written] made of what was read. */
        fun missing(written: Long): Long? {
            if (size <= 0L || size <= read) return null
            val rest = size - read
            return if (read > 0L && written > 0L) (rest * (written.toDouble() / read)).toLong() else rest
        }
    }

    /** ⚠ The names an import is replacing right now: a scan in the middle must not take its half-made folder for a dead one. */
    private val replacing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * ⭐⭐ Audit A02-1: an import took a name by deleting whatever folder had it, BEFORE the picked file was read: a
     * tool's or an upscaler's folder (`sam2`, `translate`) became a checkpoint, and a wrong zip or a Cancel over an
     * earlier import left nothing. ⇒ A folder that is not one of this app's imports is refused. An import's own
     * folder is moved aside (a rename, free) and comes back if this import fails.
     * ⚠ What another model reads in it goes to that model first ([SharedFiles.handOver]: references are paths); an old folder
     * that comes back finds those parts there at the next scan ([relinkLost]).
     * ⚠⚠ CK-B4: NOT when the storage is short. It was deleted first whenever free space was under its size, which is
     * the normal state of a phone that holds models, so a wrong file or a Cancel still left nothing. The old folder
     * is always kept aside now; an import that cannot fit beside it fails, the old one comes back, and [Replace.said]
     * says to free space or delete it first.
     * ⚠⚠ A folder an import never finished ([IMPORTING]; [Replace.done] removes it) is no model to keep: it goes first, as
     * before CK-B4. Kept aside, a killed 6 GB download could never be retried on a full phone, and it has no row to delete.
     */
    internal fun beginReplace(context: Context, name: String): Replace {
        val root = ModelCatalog.root(context)
        val dir = File(root, name)
        fun begun() = File(dir.apply { mkdirs() }, IMPORTING).writeBytes(ByteArray(0))
        // ⚠ A new name too: [recoverReplaced] removes the half-made folders of names that are not here.
        if (!dir.exists()) return Replace(context, dir, null).also { replacing.add(name); begun() }
        val unfinished = File(dir, IMPORTING).isFile || (dir.isDirectory && specFor(dir) == null && leftover(dir))
        require(dir.isDirectory && (unfinished || specFor(dir) != null)) { "\"$name\" is the folder of something else on this phone; pick another name" }
        // ⚠ Asked before the hand-over: what another model reads in it moves out on the next lines.
        val whole = if (unfinished) null else specFor(dir)?.takeIf { it.missing(context).isEmpty() }?.label
        val aside = File(root, ASIDE + name).also { if (it.exists()) dropAside(root, it) }
        replacing.add(name)
        try {
            SharedFiles.handOver(root, dir)
        } catch (t: Throwable) {
            replacing.remove(name)
            throw t
        }
        if (!unfinished) {
            if (dir.renameTo(aside)) return Replace(context, dir, aside, whole).also { begun() }
            replacing.remove(name)
            throw IOException("could not set \"$name\" aside to replace it; nothing was changed. Delete it in Models and import again")
        }
        dir.deleteRecursively()
        return Replace(context, dir, null).also { begun() }
    }

    /**
     * ⭐ What an import killed before [IMPORTING] existed (1.6.479 and older) left: weights still in their `.part`, beside nothing
     * but parts. Its own name was refused as "the folder of something else". ⚠ Every file is asked, so no tool's folder passes.
     */
    private fun leftover(dir: File): Boolean {
        val all = dir.listFiles().orEmpty()
        return all.any { it.name == "$DIT_GGUF.part" || it.name == "${ModelSpec.DIT_WEIGHTS}.part" } &&
            all.all { f -> f.isFile && f.name.removeSuffix(SharedFiles.REF).removeSuffix(".part").let { it == DIT_GGUF || it == ModelSpec.DIT_WEIGHTS || it == PARTS_FROM_FILE || SharedFiles.isPart(it) } }
    }

    /**
     * ⭐ Models this app no longer has, each with the files other models read from it ([ModelSpec.lentBy]). Their folders are GBs that no row
     * could delete. ⚠ The files as the catalogue listed them: the model is in it no more, so nobody else knows whose they were.
     */
    private val REMOVED = mapOf(
        "iris_3b_turbo" to listOf(
            RemoteFile("https://huggingface.co/bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
            RemoteFile("https://huggingface.co/Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
        ),
    )

    /**
     * ⭐ Every catalogue model with a folder here that has no copy of [f] of its own and finds none elsewhere gets a reference to [dir]'s, which
     * [SharedFiles.handOver] then follows. ⚠ Download writes none, the lending is read from the catalogue: a removed Iris took its text encoder
     * from Krea 2, Klein, Fibo 2 and MiniMax H3 with it.
     */
    private fun referReaders(root: File, dir: File, f: RemoteFile) {
        val src = File(dir, f.name).takeIf { it.length() == f.bytes } ?: return
        for (m in ModelCatalog.all + ModelCatalog.video) {
            val theirs = File(root, m.id)
            if (m.isCustom || !theirs.isDirectory) continue
            val want = m.filesHere(theirs).firstOrNull { it.name == f.name && it.url == f.url && it.bytes == f.bytes } ?: continue
            if (SharedFiles.resolve(theirs, want.name)?.length() == want.bytes || m.lenderOf(theirs, want) != null) continue
            SharedFiles.writeRef(theirs, want.name, src)
        }
    }

    /**
     * ⭐ An import whose name a built-in of 1.6.492 took gets a free one (`_2`): under the old one it left the list, and the built-in's Download and
     * Delete acted on it. ⚠ Known by the `SDXL` marker, which a zip import keeps and a download never unpacks ([ModelSpec.wanted]). An SD 1.5
     * import and a download hold the same files, so those are left alone. ⚠ The first ten SDXL are older: no import could take their names.
     */
    private fun freeTakenNames(root: File) {
        val new = (ModelCatalog.sdxlModels.drop(10) + ModelCatalog.plainSdxlModels).mapTo(HashSet()) { it.id }
        for (dir in root.listFiles().orEmpty().filter { it.name.lowercase() in new && it.name !in replacing && File(it, "SDXL").isFile }) {
            val name = nameFromFile(dir.name, root.list().orEmpty().toSet() + ModelCatalog.builtIn.map { it.id })
            Log.i(TAG, "'${dir.name}' is now a built-in's name; the import becomes '$name' (${dir.renameTo(File(root, name))})")
        }
    }

    /**
     * ⭐ A [REMOVED] model's folder goes, but for the parts another model reads ([SharedFiles.handOver], as Delete does it).
     * ⚠ Only one that no family matches: an import of the same name is somebody's own model. A part that cannot be handed
     * over throws, and the folder stays for the next scan.
     */
    internal fun clearRemoved(context: Context) {
        val root = ModelCatalog.root(context)
        for ((id, lent) in REMOVED) {
            val dir = File(root, id)
            if (!dir.isDirectory || specFor(dir) != null) continue
            lent.forEach { referReaders(root, dir, it) }
            val kept = SharedFiles.handOver(root, dir)
            val whole = dir.deleteRecursively()
            SharedFiles.dropLaunchDirs(context, dir.name)
            Log.i(TAG, "cleared ${dir.name}, a model this app no longer has (whole: $whole, kept for others: ${kept.joinToString { it.name }})")
        }
    }

    /**
     * ⭐ A folder left aside by an app killed mid-import: put back when the import it made way for is not whole, else deleted.
     * ⭐ …and a NEW import killed half way goes: no row in Models could delete it, and its name was counted as taken.
     * ⚠ A whole model loses the mark: with it, its next replace deleted it before the new file was read.
     */
    internal fun recoverReplaced(context: Context) {
        val root = ModelCatalog.root(context)
        for (aside in root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(ASIDE) }) {
            val dir = File(root, aside.name.removePrefix(ASIDE))
            if (dir.name in replacing) continue
            if (specFor(dir)?.missing(context)?.isEmpty() == true) { landed(dir); keepOwn(aside, dir); dropAside(root, aside) }
            // ⚠ It is the model again, and its settings go along the next time.
            else { dir.deleteRecursively(); if (aside.renameTo(dir)) File(dir, CARRIED).delete() }
        }
        for (dir in root.listFiles().orEmpty().filter { File(it, IMPORTING).isFile && it.name !in replacing && !it.name.startsWith(ASIDE) }) {
            val spec = specFor(dir)
            if (spec == null) dropAside(root, dir) else if (spec.missing(context).isEmpty()) landed(dir)
        }
    }

    /**
     * Unpacks a zip of model files into `models/[name]/` and rescans.
     *
     * ⚠ **Flattened.** The archives people find on Hugging Face wrap everything
     * in a build directory (`output_512/qnn_models_8gen2/`), and the backend
     * needs the files directly in the model directory — each `.bin` refers to
     * its siblings by bare filename.
     *
     * ⚠ Written `<name>.part` then renamed, the same as [ModelInstaller]. That
     * is what makes the marker-less design safe: a file only ever appears under
     * its real name once it is complete, so an interrupted import cannot leave
     * a truncated `clip_2.mnn` that [scan] then reads as a family declaration.
     *
     * ⚠ Blocking, and it is gigabytes. Call it off the main thread.
     *
     * @param open opens the archive. ⚠ A lambda rather than a `File` or a
     *   `Uri`: the SAF picker hands back a `Uri` needing a `ContentResolver`
     *   and the headless inbox path has a plain file, and neither should be the
     *   other's problem.
     * @return the spec that was created.
     */
    /**
     * ⭐⭐⭐ **Import a DiT checkpoint — one plain `.safetensors`, no
     * conversion.**
     *
     * A DiT family loads its weights at run time, so a community fine-tune of
     * the same architecture just works — proven on device 2026-09-21 with a
     * CivitAI Z-Image model (`docs/ROADMAP.md` §2b). This is that, with a
     * button on it.
     *
     * ⚠⚠ [family] is given, never inferred. Klein and Z-Image ship
     * identical filenames and a bare `.safetensors` says nothing about which
     * it is; the tab the user pressed Import on is the only thing that knows.
     *
     * ⚠ The shared parts are copied ONCE into [DIT_SHARED] from the family's
     * installed built-in, so the second import of a family costs only its own
     * weights. That is also why the built-in has to be installed first: there
     * is nowhere else for them to come from.
     */
    fun importDit(
        context: Context,
        name: String,
        /** ⚠ Null: the file's own tensor names decide ([ditFamilyOf]) — the Models "+" import. */
        family: Family?,
        open: () -> InputStream,
        onProgress: (ModelInstaller.Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        /** ⚠ Audit A02-3: the picked file's own name, when the caller knows it ([mossFewStepImport]). */
        fileName: String? = null,
        /**
         * ⚠ downloads-6: true once the file's own checks pass (before the engine, the parts and the copy), false when the
         * finished import is not a model this app recognises. A failure with no true before it refused the file itself.
         */
        onVerdict: (accepted: Boolean) -> Unit = {},
    ): ModelSpec {
        require(isValidName(name)) { "\"$name\" is not a usable directory name" }
        require(!isReserved(name)) { "\"$name\" is the id of a built-in model; pick another name" }

        // ⚠⚠⚠ **Checked BEFORE the gigabytes.** Copying 6 GB and failing at
        // Run leaves a dead 8.8 GB directory and minutes of a person's time
        // spent to learn something the first kilobyte could have said.
        onProgress(ModelInstaller.Progress("checking the file", 0, 0))
        val head = ditHeader(open)
        if (isVideoModel(head.json)) throw IOException(videoModelText(context))
        if (isTextEncoder(head.json)) throw IOException(context.getString(R.string.import_is_text_encoder))
        val variant = checkDit(head, expect = family)
        // ⚠⚠ …and what only the file's small settings tensors say, before the engine, the parts (Qwen's are 6.6 GB) and the copy: a 4-bit
        // file whose format its header does not name was refused after all of them.
        packedTensorProblem(head, open)?.let { throw IOException(it) }
        if (packedUnnamed(head)) throw IOException(context.getString(R.string.import_packed_unnamed))
        val int8Modules = if (Int8Gguf.converts(head)) Int8Gguf.scan(open, isCancelled = isCancelled) else null
        onVerdict(true)
        val mark = markOf(variant.family)

        val dir = File(ModelCatalog.root(context), name)
        // ⚠ A retry after a failure starts clean, exactly as [import] does. ⚠ What another model reads here goes to it first.
        val swap = beginReplace(context, name)
        val picked = Picked(open)
        @Suppress("NAME_SHADOWING")
        val open = picked::open
        dir.mkdirs()
        try {
            // ⭐⭐⭐ **The engine, then the parts, then the weights** — in
            // ascending order of cost, so the cheapest thing that can fail
            // fails first.
            //
            // ⚠⚠ `libdit_engine.so` is downloaded HERE as well as in
            // [ModelInstaller.installOnce], and that is the whole point of this
            // change: an import no longer requires a built-in DiT package, so
            // it can no longer assume the engine rode in with one. A checkpoint
            // that imports perfectly and has no code to run it is the same
            // class of failure the installer already guards against.
            if (!DitEngine.isInstalled(context)) {
                DitEngine.install(context, onProgress, isCancelled)
            }
            // ⚠⚠ Before the weights: these are 2.6 GB at worst and the
            // checkpoint is 4-9 GB, so a failure to produce them should not cost
            // the bigger copy. ⚠ `dir` exists already because the VAE lands in
            // it ([ensureDitParts]).
            // ⭐ A MOSS or FLUX.3 import borrows an installed built-in's parts rather than copying them ([partsLender]).
            val lender = if (variant.lends) partsLender(context, dir, variant.family) else null
            if (lender != null) File(dir, PARTS_FROM_FILE).writeText(lender.id)
            else ensureDitParts(context, variant, dir, onProgress, isCancelled)
            // ⭐⭐ A 16-bit MOSS safetensors becomes a Q8_0 GGUF AS it is read ([MossGguf]): a 9.5 GB fp16 one was reaped at
            // its first render on a 12 GB phone and needs that much free to copy; ~5 GB as Q8_0, read once, no copy.
            // ⭐⭐ An int8 (ComfyUI `int8_tensorwise`, ConvRot) safetensors becomes a Q8_0 GGUF the same way ([Int8Gguf]):
            // the engine cannot run int8 here (GitHub #71).
            val int8 = int8Modules != null
            // ⭐ And an mxfp8 one ([MxFp8Gguf]): its per-block scales are something the engine cannot read at all.
            val mx = MxFp8Gguf.converts(head)
            // ⭐ GitHub #146: and a 16-bit Anima, by the rule the catalogue's own Anima downloads use ([AnimaGguf]).
            val toQ8 = !int8 && !mx && !head.gguf && when (variant) {
                DitVariant.MOSS -> MossGguf.converts(head.json)
                DitVariant.ANIMA -> AnimaGguf.converts(head.json)
                else -> false
            }
            // ⭐ And a plain fp8 Krea 2 below v79 ([Fp8Q8Gguf]): its first block outgrew the NPU budget on an 8 Gen 3.
            val fp8q8 = !int8 && !mx && !toQ8 && Fp8Q8Gguf.converts(head, variant.family, DeviceProbe.caps())
            // ⭐ A `.gguf` keeps its format: the engine picks the loader by name.
            val dest = File(dir, if (head.gguf || toQ8 || int8 || mx || fp8q8) DIT_GGUF else ModelSpec.DIT_WEIGHTS)
            // ⚠⚠ Into `.part`, renamed when whole: a process killed mid-copy left a truncated `dit.safetensors` whose
            // header [detectDit] read on the next scan and marked, so a custom spec (no sizes to check) listed it
            // installed and Run failed inside the engine. The `catch` below cannot run when the process dies.
            val part = File(dir, dest.name + ".part")
            if (mx) {
                val bytes = MxFp8Gguf.convertStream(
                    open, part, variant.family,
                    { what, done, total -> onProgress(ModelInstaller.Progress(what, done, total)) }, isCancelled,
                )
                Log.i(TAG, "converted mxfp8 '$name' to a Q8_0 GGUF: $bytes bytes")
            } else if (int8Modules != null) {
                val bytes = Int8Gguf.convertStream(
                    int8Modules, open, part, variant.family,
                    { what, done, total -> onProgress(ModelInstaller.Progress(what, done, total)) }, isCancelled,
                )
                Log.i(TAG, "converted int8 '$name' to a Q8_0 GGUF: $bytes bytes")
            } else if (toQ8) {
                val bytes = SafetensorsGguf.convertStream(
                    open, part, if (variant == DitVariant.ANIMA) AnimaGguf.rule else MossGguf.rule,
                    { done, total -> onProgress(ModelInstaller.Progress("converting to Q8_0", done, total)) }, isCancelled,
                )
                Log.i(TAG, "converted '$name' to a Q8_0 GGUF: $bytes bytes")
            } else if (fp8q8) {
                val bytes = SafetensorsGguf.convertStream(
                    open, part, Fp8Q8Gguf.rule(variant.family),
                    { done, total -> onProgress(ModelInstaller.Progress("converting fp8 to Q8_0", done, total)) }, isCancelled,
                )
                Log.i(TAG, "converted fp8 '$name' to a Q8_0 GGUF for this chip: $bytes bytes")
            }
            // ⭐ A safetensors goes through [Fp8Widen]: its non-matmul fp8 tensors become F32 on the way.
            else if (!head.gguf) open().use { input ->
                part.outputStream().buffered(BUFFER).use { outS ->
                    val widened = Fp8Widen.copy(input, outS, { done -> onProgress(ModelInstaller.Progress("importing", done, 0)) }, isCancelled)
                    if (widened > 0) Log.i(TAG, "converted $widened fp8 tensors of '$name' (non-matmul to F32, E5M2 matmuls to E4M3, Krea 2 layerwise text fusion to F16)")
                }
            // ⭐ A GGUF through [GgufWiden]: a quantized tensor the engine reads off the matmul path becomes BF16.
            } else open().use { input ->
                part.outputStream().buffered(BUFFER).use { outS ->
                    val r = GgufWiden.copy(input, outS, variant.family, { done -> onProgress(ModelInstaller.Progress("importing", done, 0)) }, isCancelled)
                    if (r.widened > 0) Log.i(TAG, "widened ${r.widened} quantized tensors of '$name' to BF16")
                    if (r.left.isNotEmpty()) Log.w(TAG, "'$name' keeps quantized tensors off the matmul path: ${r.left.joinToString()}")
                }
            }
            if (part.length() <= 0L) throw java.io.IOException("the picked file was empty")
            if (!part.renameTo(dest)) throw java.io.IOException("could not move ${part.name} into place")
            File(dir, mark).writeBytes(ByteArray(0))
            if (variant == DitVariant.KLEIN_9B) File(dir, KLEIN9B_MARK).writeBytes(ByteArray(0))
            if (variant.family == Family.FLUX1 && isFluxFill(head.json)) File(dir, FLUX_FILL_MARK).writeBytes(ByteArray(0))
            if (variant.family == Family.ANIMA_DIT && animaBlocks(head.json) == 40) File(dir, ANIMA29_MARK).writeBytes(ByteArray(0))
            if (variant == DitVariant.MOSS && mossFewStepImport(name, fileName)) File(dir, MOSS_FEW_STEP_MARK).writeBytes(ByteArray(0))
            // ⭐ The weights are the user's, so their SIZE is not ours to check
            // ([ModelSpec.BRING_YOUR_OWN]).
            File(dir, ModelSpec.BRING_YOUR_OWN).writeBytes(ByteArray(0))
        } catch (t: Throwable) {
            // ⚠ Counted before [Replace.failed] deletes what was written.
            val missing = picked.missing(dir.listFiles().orEmpty().filter { it.name == DIT_GGUF + ".part" || it.name == ModelSpec.DIT_WEIGHTS + ".part" }.sumOf { it.length() })
            swap.failed()
            throw swap.said(t, missing)
        }
        // ⚠ CHECK-B: the old model comes back here too; it stayed aside for the life of the process.
        specFor(dir) ?: run {
            swap.failed()
            onVerdict(false)
            throw java.io.IOException("imported, but the directory is not a model this app recognises")
        }
        swap.done()
        // ⚠⚠⚠ **The catalogue has to be re-scanned HERE**, exactly as
        // [import] does it. A [ModelSpec] is not a model until `scan` has put
        // it in [registered]: `ModelCatalog.byId` reads that list and
        // `SelectedModel.set` requires a hit — so returning a freshly built
        // spec without scanning made the very next `selectModel` throw
        // "unknown model", and the import reported itself as FAILED after
        // copying 6 GB perfectly well.
        scan(context)
        // ⚠ Re-read from the scan so the returned spec is the one the
        // catalogue now holds, rather than an equal-looking copy.
        val installed = registered.firstOrNull { it.id == name }
            ?: throw java.io.IOException("imported, but the catalogue did not pick it up")
        Log.i(TAG, "imported '$name' as ${installed.family} (${installed.bytesOnDisk(context)} bytes)")
        return installed
    }

    /**
     * ⭐⭐⭐ **The two files that are the same for BOTH DiT families** —
     * measured on device 2026-09-21, not assumed.
     *
     * `llm.gguf` is `47ae93b4c5355273d6333ea12f52bd36` and `tokenizer.json` is
     * `6423133b9cc1a2077b57822c30c211aa` in the Klein 4B package AND in the
     * Z-Image Turbo one — byte-identical, 2.27 GB of it. Both families embed
     * Qwen3-4B, so this is a property of the models rather than a coincidence
     * of packaging.
     *
     * ⚠⚠⚠ **`vae.safetensors` is NOT**: Klein's is
     * `1f01ec904ab02e44c0b4d04c83dc856d` (336,213,556 bytes) and Z-Image's is
     * `5c8c2087d13d0951b36be6dfbd3cd157` (335,304,388). They are different
     * files with different sizes, and [DIT_SHARED] is ONE directory for both
     * families — which is the bug this constant exists to end. Until
     * 2026-09-21 an import of either family copied its own VAE over the shared
     * one, so importing a FLUX checkpoint silently gave every previously
     * imported Z-Image the wrong VAE, and re-importing a Z-Image flipped it
     * back. The two families' imports could not coexist.
     *
     * ⇒ The family-agnostic two stay shared; the VAE goes in the importing
     * model's OWN directory, which `ditFile()` already prefers
     * (`backend-patches/010`) — so this needed no backend change.
     */
    private val DIT_FAMILY_AGNOSTIC = setOf("llm.gguf", "tokenizer.json")

    /**
     * ⭐⭐⭐ **Puts the text encoder, VAE and tokenizer where an imported
     * checkpoint's backend will find them — copying them if any model on the
     * device has them, and DOWNLOADING them if none does.**
     *
     * ⚠⚠ **It used to refuse instead**, with *"install <family> first — an
     * imported checkpoint uses its text encoder, VAE and tokenizer, and there
     * is nowhere else to get them"*. That sentence was wrong about the last
     * clause: the parts have public URLs, they are already declared as
     * [RemoteFile]s on the built-in spec, and [ModelInstaller.fetch] is the one
     * downloader in the app. Reported 2026-09-21 by a user who pressed Import
     * on the FLUX.2 tab and was told to download a 6.7 GB package to get 2.6 GB
     * of it. ⇒ An import now costs **2.6 GB at most**, and nothing at all
     * once either DiT family is installed.
     *
     * ⚠ Copy before download, always, and the search widens on purpose:
     * the family's built-in, then any OTHER model directory holding the file at
     * exactly its published size — which is what makes a SECOND import of the
     * same family free, and what lets an existing [DIT_SHARED] VAE serve the
     * family it actually belongs to.
     *
     * ⚠⚠ Size-checked against [RemoteFile.bytes] at every step, never
     * existence. A half-fetched 2.2 GB text encoder is a real file of the right
     * name, and [ModelSpec.missing] would call the import complete.
     */
    /**
     * ⭐⭐ One shared part and how it is going to be obtained — see [ditPartsPlan].
     *
     * ⚠ [from] null means DOWNLOAD. The distinction is the whole reason this
     * is a value rather than a side effect: which files are copied and which
     * are fetched is the behaviour worth testing, and it is not observable
     * once the copying has happened.
     */
    data class PartStep(val file: RemoteFile, val dest: File, val from: File?)

    /**
     * ⭐⭐⭐ **What an import of [family] still needs, and where each piece
     * will come from** — the decision, separated from the doing.
     *
     * ⚠ Copy before download, always, and the search widens on purpose: the
     * family's built-in, then any OTHER model directory holding the file at
     * exactly its published size — which is what makes a SECOND import of the
     * same family free.
     *
     * ⚠⚠ Size-checked against [RemoteFile.bytes] at every step, never
     * existence. A half-fetched 2.2 GB text encoder is a real file of the right
     * name, and [ModelSpec.missing] would call the import complete.
     */
    internal fun ditPartsPlan(context: Context, family: Family, modelDir: File): List<PartStep> =
        ditPartsPlan(context, DitVariant.defaultFor(family), modelDir)

    /**
     * ⭐⭐ [variant]'s parts. A variant with its OWN parts (Klein 9B, Krea 2 —
     * [ModelSpec.ownDitParts]) gets every one in the model's own directory,
     * because the backend reads them from nowhere else for Krea and the shared
     * directory holds the WRONG encoder for the 9B. ⚠ That costs a copy per
     * import (4.8 GB for the 9B's encoder): FUSE storage has no links, and the
     * alternative is a backend change.
     */
    internal fun ditPartsPlan(context: Context, variant: DitVariant, modelDir: File): List<PartStep> {
        val family = variant.family
        val donor = ModelCatalog.builtIn.firstOrNull { it.id == variant.donorId }
            ?: throw IOException("${family.label} has no built-in package to take its parts from")
        if (variant.ownParts) return ownPartsPlan(context, donor, modelDir)
        val shared = File(ModelCatalog.root(context), DIT_SHARED)
        // ⚠ Where each file has to END UP. The two family-agnostic ones are
        // read from [DIT_SHARED] by `ditFile()`; the VAE is read from the
        // model's own directory, which that same function prefers.
        fun destOf(name: String) =
            if (name in DIT_FAMILY_AGNOSTIC) File(shared, name) else File(modelDir, name)

        // ⚠⚠ Every model directory, the family's own built-in FIRST so the
        // right VAE wins when two could serve.
        val own = donor.dir(context)
        val roots = listOf(own) +
            ModelCatalog.root(context).listFiles().orEmpty().filter { it.isDirectory && it != own }

        return donor.files
            .filter { it.name != ModelSpec.DIT_WEIGHTS && it.name != DIT_GGUF }
            .mapNotNull { f ->
                val dest = destOf(f.name)
                if (dest.length() == f.bytes) return@mapNotNull null
                // ⚠⚠⚠ A family-specific file may only be copied from something
                // that PROVES it belongs to this family: the family's own
                // built-in, or a directory carrying this family's import
                // marker. The size check would already refuse a cross-family
                // VAE, because the two differ by 909 KB — but that is an
                // accident of these two packages rather than a rule, and
                // leaning on it is how the shared-VAE bug happened.
                //
                // ⚠⚠ [DIT_SHARED] is the ONE exception, and only at an exact
                // size match. A VAE left there by an import made before
                // 2026-09-21 carries no marker and cannot say which family
                // wrote it — but its length can, and being wrong costs a 336 MB
                // download rather than a bad render. ⇒ Read, never written: the
                // file stays, because imports made under the old code still
                // resolve their VAE through it.
                val allowed = if (f.name in DIT_FAMILY_AGNOSTIC) roots else roots.filter { d ->
                    d == own || File(d, markOf(family)).isFile || d == shared
                }
                val src = allowed.map { File(it, f.name) }
                    .firstOrNull { it != dest && it.length() == f.bytes }
                PartStep(f, dest, src)
            }
    }

    /**
     * ⭐ Own parts: everything into [modelDir], copied from wherever on the
     * device a file of that name has the exact published size — the donor
     * built-in first — and downloaded otherwise. ⚠ Size and name together are
     * the proof here: the files are multi-GB and the families' parts differ in
     * size (Qwen3-8B 4,787,332,640 B vs Qwen3-VL-8B 4,787,333,600 B).
     */
    private fun ownPartsPlan(context: Context, donor: ModelSpec, modelDir: File): List<PartStep> {
        val own = donor.dir(context)
        val roots = listOf(own) + ModelCatalog.root(context).listFiles().orEmpty()
            .filter { it.isDirectory && it != own && it != modelDir }
        // ⚠ Not the donor's own LoRA (MOSS-Image's 1.19 GB 8-step one): an import runs without it.
        return donor.files
            .filter { it.name != ModelSpec.DIT_WEIGHTS && it.name != DIT_GGUF && it.name != donor.ownLora }
            .mapNotNull { f ->
                val dest = File(modelDir, f.name)
                if (dest.length() == f.bytes) return@mapNotNull null
                val src = roots.map { File(it, f.name) }.firstOrNull { it.length() == f.bytes }
                PartStep(f, dest, src)
            }
    }

    /**
     * ⭐ downloads-6: at most what [importDit] of a file into [modelDir] will DOWNLOAD beside its weights: the engine when
     * it is missing, and the parts its plan fetches (the sum [runPartsPlan] checks; a part found on the phone costs
     * nothing, and neither does a lender's). Asked BEFORE the file is read, so the variant is not known yet: the largest
     * of [family]'s variants, or of every variant when the name says no family. Null when no variant has a plan here
     * (no built-in to take its parts from), as the import would then fail anyway. ⚠ Blocking, reads the model folders.
     */
    internal fun ditFetchBytes(context: Context, family: Family?, modelDir: File): Long? {
        val engine = if (DitEngine.isInstalled(context)) 0L else DitEngine.BYTES
        val parts = DitVariant.values().filter { family == null || it.family == family }.mapNotNull { v ->
            if (v.lends && partsLender(context, modelDir, v.family) != null) 0L
            else runCatching { ditPartsPlan(context, v, modelDir).filter { it.from == null }.sumOf { it.file.bytes } }.getOrNull()
        }.maxOrNull() ?: return null
        return engine + parts
    }

    /**
     * ⭐⭐⭐ **Puts the text encoder, VAE and tokenizer where an imported
     * checkpoint's backend will find them — copying them from any model on the
     * device that has them, and DOWNLOADING them if none does.**
     *
     * ⚠⚠ **It used to refuse instead**, with *"install <family> first — an
     * imported checkpoint uses its text encoder, VAE and tokenizer, and there
     * is nowhere else to get them"*. That sentence was wrong about its last
     * clause: the parts have public URLs, they are already declared as
     * [RemoteFile]s on the built-in spec, and [ModelInstaller.fetch] is the one
     * downloader in the app. Reported 2026-09-21 by a user who pressed Import
     * on the FLUX.2 tab and was told to download a 6.7 GB package to obtain 2.6
     * GB of it. ⇒ An import now costs **2.6 GB at most**, and nothing at all
     * once either DiT family is installed.
     */
    private fun ensureDitParts(
        context: Context,
        variant: DitVariant,
        modelDir: File,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        runPartsPlan(context, ditPartsPlan(context, variant, modelDir), modelDir, onProgress, isCancelled)
    }

    private fun runPartsPlan(
        context: Context, plan: List<PartStep>, modelDir: File,
        onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean,
    ) {
        if (plan.isEmpty()) return
        // ⚠⚠ The DOWNLOAD only, not the copies. A copy needs the space too,
        // but `copyTo` reports ENOSPC perfectly well and the copy path behaved
        // this way before 2026-09-21 — this check exists for the gigabytes this
        // change newly makes possible, and widening it would be a second
        // behaviour change hiding inside the first.
        // ⚠ Review round 3: less what a stopped download of each already holds (downloads-3's rule, [ModelInstaller.toFetch]):
        // Qwen's 6.6 GB of parts dropped at 6 GB asked for 6.6 GB again, and Repair was refused with 5 GB free.
        ModelInstaller.requireFreeSpace(modelDir, plan.filter { it.from == null }.sumOf { ModelInstaller.toFetch(it.file, it.dest) })

        val total = plan.sumOf { it.file.bytes }
        var before = 0L
        // ⚠ Copies first: they are the cheap ones, so a cancelled import still
        // leaves progress made rather than a half-fetched 2.2 GB file.
        for (step in plan.sortedBy { it.from == null }) {
            if (isCancelled()) throw ModelInstaller.Cancelled()
            val f = step.file
            step.dest.parentFile?.mkdirs()
            if (step.from != null) {
                // ⭐⭐ NOT copied (TG-023, `docs/ALPHA.md` §2): the import points at the identical installed copy
                // ([SharedFiles]); its launch reads it through a folder of links. Two MOSS imports held 5.6 GB each of
                // the same encoder, tokenizer and VAE; an imported Klein 9B the built-in's 4.5 GB encoder. ⚠ The proof is
                // the one the copy trusted: the part's name and its exact published size.
                onProgress(ModelInstaller.Progress("preparing the shared parts", before, total))
                SharedFiles.writeRef(modelDir, f.name, step.from)
                before += f.bytes
                continue
            } else {
                DownloadJob.alongside(context) {
                    ModelInstaller.fetch(f.url, step.dest, f.bytes, "downloading the shared parts", { p ->
                        onProgress(ModelInstaller.Progress(p.phase, before + p.done, total))
                    }, isCancelled)
                }
            }
            if (step.dest.length() != f.bytes) {
                throw IOException("${f.name}: got ${step.dest.length()} bytes, expected ${f.bytes}")
            }
            // ⚠ A reference that pointed at a file now gone: this is the file ([repair]).
            SharedFiles.refFile(modelDir, f.name).delete()
            before += f.bytes
        }
        Log.i(TAG, "dit parts ready for ${modelDir.name}: " +
            "${plan.count { it.from != null }} shared, ${plan.count { it.from == null }} downloaded")
    }

    /** ⭐ Which import [dir] is, for its parts: [DitVariant.defaultFor] but for a Klein 9B; null for a family that is not a DiT. */
    private fun variantOf(spec: ModelSpec, dir: File): DitVariant? = when {
        !spec.isCustom || !spec.isDit || spec.home != null || spec.family == Family.WAN || spec.family == Family.IDEOGRAM || spec.family == Family.IDEOGRAM46 -> null
        File(dir, KLEIN9B_MARK).isFile -> DitVariant.KLEIN_9B
        else -> DitVariant.defaultFor(spec.family)
    }

    /**
     * ⭐⭐ What brings back the parts an import lost (its encoder, VAE or tokenizer went with the model it borrowed them
     * from), as [ditPartsPlan] would for a new import: a reference to an identical installed copy, else a download.
     * Null when nothing here can: its own weights are gone, or it is not a DiT import.
     */
    fun repairPlan(context: Context, spec: ModelSpec): List<PartStep>? {
        val dir = spec.ownDir(context)
        val variant = variantOf(spec, dir) ?: return null
        val missing = spec.missing(context).toSet()
        if (missing.isEmpty()) return null
        val plan = runCatching { ditPartsPlan(context, variant, dir) }.getOrNull().orEmpty().filter { it.file.name in missing }
        return plan.takeIf { p -> p.map { it.file.name }.toSet() == missing }
    }

    /** ⭐ What Repair downloads for [spec], or null when this import cannot be repaired ([repairPlan]). */
    fun repairBytes(context: Context, spec: ModelSpec): Long? =
        repairPlan(context, spec)?.filter { it.from == null }?.sumOf { it.file.bytes }

    /** ⭐ Repair, the button on an incomplete import. ⚠ Blocking. */
    fun repair(
        context: Context, spec: ModelSpec,
        onProgress: (ModelInstaller.Progress) -> Unit = {}, isCancelled: () -> Boolean = { false },
    ) {
        val plan = repairPlan(context, spec) ?: throw IOException("${spec.label}: nothing to download for what is missing")
        if (!DitEngine.isInstalled(context)) DitEngine.install(context, onProgress, isCancelled)
        runPartsPlan(context, plan, spec.ownDir(context), onProgress, isCancelled)
        scan(context)
        val still = (ModelCatalog.byId(spec.id) ?: spec).missing(context)
        if (still.isNotEmpty()) throw IOException("still missing: ${still.joinToString()}")
    }

    /**
     * ⭐ An import whose part has gone finds an identical installed copy again, at no cost: the phones where a Delete before
     * 1.6.441 moved the file to another model and left the import pointing at nothing. ⚠ References only, never a download.
     */
    private fun relinkLost(context: Context, spec: ModelSpec, dir: File) {
        if (!spec.isDit) return
        runCatching {
            for (s in repairPlan(context, spec).orEmpty()) s.from?.let {
                SharedFiles.writeRef(dir, s.file.name, it)
                Log.i(TAG, "${spec.id}: ${s.file.name} found again in ${it.parentFile?.name}")
            }
        }.onFailure { Log.w(TAG, "${spec.id}: could not look for its parts", it) }
    }

    /** ⚠ The marker an import of [family] writes — see [importDit]. */
    private fun markOf(family: Family): String = when (family) {
        // ⚠⚠ UPSTREAM's names since 2026-09-22 — see [UPSTREAM_MARKS]. A folder
        // this app writes is now one LocalDream can read, and the reverse was
        // always true; it is the same model either way.
        Family.ZIMAGE -> "ZIMAGE"
        Family.FLUX2 -> "KLEIN"
        Family.KREA2 -> KREA2_MARK
        Family.ANIMA_DIT -> ANIMA_DIT_MARK
        Family.MOSS -> MOSS_MARK
        Family.FLUX3 -> FLUX3_MARK
        Family.FLUX1 -> FLUX1_MARK
        Family.FIBO2 -> FIBO2_MARK
        Family.H3IMAGE -> H3IMAGE_MARK
        Family.QWEN21 -> "QWEN_IMAGE_2_1"
        else -> throw IllegalArgumentException("$family does not import a single weights file")
    }

    /**
     * ⭐⭐ A structural check of a safetensors file, from its first bytes.
     *
     * The format is an 8-byte little-endian header length, that many bytes of
     * JSON naming every tensor, then the data. ⇒ Reading a few hundred KB
     * says whether this is a safetensors at all, and whether it is obviously
     * the WRONG kind.
     *
     * ⚠⚠ It does not verify the architecture, and is not pretending to.
     * The engine does that properly — it reads the layer count, hidden size and
     * channels out of the file and refuses a mismatch (`docs/ROADMAP.md` §2b).
     * This only catches the cheap mistakes early: a zip, a truncated download,
     * or an SD/SDXL checkpoint picked by hand.
     */
    private fun safetensorsHeader(open: () -> InputStream): String {
        val head = ByteArray(8)
        val json: String
        open().use { input ->
            if (input.readUpTo(head, 0, 8) != 8) {
                throw java.io.IOException("this file is too small to be a checkpoint")
            }
            var len = 0L
            for (i in 7 downTo 0) len = (len shl 8) or (head[i].toLong() and 0xFF)
            // ⚠ A safetensors header is tens of KB to a few MB. A wild number
            // here means the file is not one — a zip reads as ~1.2 quintillion.
            if (len !in 2..(64L * 1024 * 1024)) {
                throw java.io.IOException(
                    "this is not a .safetensors file (its header claims $len bytes)"
                )
            }
            // ⚠⚠ All of it, as [Fp8Widen] reads it. It stopped at 512 KB, and a ComfyUI workflow in `__metadata__` comes
            // first: GitHub #90's 570,872-byte header was cut at block 24 before its width, so a plain Anima 2B was refused
            // as "25 blocks, width ?". Everything that reads a header (family, size, int8) saw the same cut.
            val body = ByteArray(len.toInt())
            input.readUpTo(body)
            json = String(body, Charsets.UTF_8)
        }
        if (!json.trimStart().startsWith("{")) {
            throw java.io.IOException("this is not a .safetensors file (no tensor table)")
        }
        return json
    }

    /**
     * ⭐⭐⭐ **Which DiT family a checkpoint belongs to, read off its own
     * tensor names** — or null when nothing in it says.
     *
     * ⚠⚠⚠ **This is the claim that [ZIMAGE_MARK] was invented to work
     * around, and it was wrong.** That comment says *"FLUX.2 Klein and Z-Image
     * ship the SAME four filenames, so nothing in the directory distinguishes
     * them"*. The FILENAMES do not, and the first 36–60 KB of
     * `dit.safetensors` does, unmistakably. Measured 2026-09-22 against both
     * packages on the phone:
     *
     * ```
     * Klein 4B   309 tensors  double_blocks.N.img_attn.qkv.weight, single_blocks.N.linear1.weight, img_in.weight, txt_in.weight
     * Z-Image    453 tensors  model.diffusion_model.layers.N.attention.qkv.weight, cap_embedder.N.weight, noise_refiner.N…, context_refiner.N…
     * ```
     *
     * ⚠ Matched on the BLOCK names, not on the `model.diffusion_model.`
     * prefix: our Z-Image repack carries that prefix and Klein's does not, but
     * a community repack may carry either, and the prefix is exactly the part
     * a repacker changes. `cap_embedder`/`noise_refiner` is Lumina2's shape and
     * `double_blocks`/`single_blocks` is FLUX's, and neither survives being
     * repacked as the other family.
     *
     * ⚠⚠ **Two hits required, and exactly one family.** One substring could
     * appear in a merge or a wrapper; both families matching means the file is
     * not what either of them looks like, and guessing beats nothing only when
     * being wrong is cheap. Here it costs a 6 GB import.
     */
    /**
     * ⭐ Audit A02-4: [json] without its `__metadata__` object, for every match on TENSOR names. A maker's ComfyUI workflow
     * is kept there, and its text ("my_lora_test.safetensors", a block-merge node's "vector_in.") read as names: a 6 GB
     * checkpoint was "a LoRA", or another family. ⚠ [packedQuantProblem] and [Int8Gguf] mean to read it: they get it whole.
     */
    internal fun tensorTable(json: String): String {
        val key = json.indexOf("\"__metadata__\"")
        if (key < 0) return json
        val open = json.indexOf('{', key)
        if (open < 0 || json.substring(key + 14, open).trim() != ":") return json
        var depth = 0
        var quoted = false
        var i = open
        while (i < json.length) {
            when (json[i]) {
                '\\' -> if (quoted) i++
                '"' -> quoted = !quoted
                '{' -> if (!quoted) depth++
                '}' -> if (!quoted && --depth == 0) return json.substring(0, open) + "{}" + json.substring(i + 1)
            }
            i++
        }
        return json
    }

    fun ditFamilyOf(header: String): Family? {
        @Suppress("NAME_SHADOWING")
        val header = tensorTable(header)
        // ⚠ Chroma carries FLUX.2's four names and read as Klein 4B (GitHub #201): it is no family here ([isChroma]).
        if (isChroma(header)) return null
        val signatures = mapOf(
            Family.ZIMAGE to listOf("cap_embedder", "noise_refiner.", "context_refiner.", "attention.qkv."),
            Family.FLUX2 to listOf("double_blocks.", "single_blocks.", "img_in.", "txt_in."),
            // ⭐ Krea 2's own names, read off `gguf-org/krea-2-gguf` 2026-10-01:
            // `txtfusion.*`, `tproj`, `tmlp`, `blocks.N.attn.qknorm` — none of
            // them FLUX's or Lumina2's.
            Family.KREA2 to listOf("txtfusion.", "tproj.", "tmlp.", "qknorm."),
            // ⭐ Anima (Cosmos-Predict2 + its LLM adapter): no other family has these.
            Family.ANIMA_DIT to listOf("llm_adapter.", "t_embedder.", "x_embedder.", "adaln_modulation_self_attn"),
            // ⭐ MOSS-Image's own names (molbal's Turbo GGUF and a ComfyUI fp8, read 2026-10-22; the engine detects it by
            // the first two, `dit/028`). ⚠ `proj.qkv` fused or `proj.q/k/v` apart: the engine reads both.
            Family.MOSS to listOf("video_embedder.", "shared_block_modulation.", "final_linear_video.", "video_head_modulation."),
            // ⭐ FLUX.3 Image Klein (leejet's GGUF, read 2026-10-27; the engine detects it by `emb_in.image` +
            // `txt_mode_blocks.`, `dit/042`). ⚠ It ALSO has FLUX.2's `single_blocks.` and `txt_in.`: see [OUTRANKS].
            Family.FLUX3 to listOf("content_mode_blocks.", "txt_mode_blocks.", "emb_in.", "single_stream_modulations."),
            // ⭐ FLUX.1 dev and schnell (city96's GGUF header, read 2026-11-09): `vector_in.` is CLIP's pooled input, which no
            // FLUX.2 has. ⚠ It ALSO has FLUX.2's four names, and read as Klein 4B: see [OUTRANKS]. Chroma has no `vector_in.`.
            Family.FLUX1 to listOf("vector_in.", "time_in."),
            // ⭐ Qwen Image 2.1 (leejet's GGUF and unsloth's FP8, read 2026-10-27): shared `modulation.N`, no `txt_mlp`.
            // ⚠ It ALSO has FLUX's `img_in.` and `txt_in.`, and read as Klein 9B until 1.6.249 ([OUTRANKS]).
            Family.QWEN21 to listOf("transformer_blocks.", "img_mlp.gate_up", "txt_in.text_norm", "attn.norm_q"),
            // ⭐ Fibo 2.0: the perceiver and the gated cross-attention (realrebelai's GGUF, read 2026-10-27). ⚠ Its DiT is
            // Z-Image's, so `noise_refiner.` and `attention.qkv.` are two Z-Image hits ([OUTRANKS]).
            Family.FIBO2 to listOf("perceiver.", "latent_queries", "cross_attention.", "cross_attn_gate"),
            // ⭐ MiniMax H3 Image (our Q4_0's header, read 2026-11-21): H3's DiT without its audio branch. The video model
            // has the same four plus `audio_patch_proj.` and `final_layer.audio_out`, and is not a picture model.
            Family.H3IMAGE to listOf("video_patch_proj.", "token_refiner.", "condition_proj.", "final_layer.video_out"),
        )
        // ⚠ Anima only with `llm_adapter.`: Z-Image's own `t_embedder.` and `x_embedder.` are two Anima hits, and a KJ
        // Z-Image read as Z-Image AND Anima, so as nothing (2026-10-22, `docs/IMPORTS.md` §4).
        val hits = signatures.filter { (family, keys) ->
            keys.count(header::contains) >= 2 && (family != Family.ANIMA_DIT || "llm_adapter." in header) &&
                (family != Family.H3IMAGE || "audio_patch_proj." !in header)
        }.keys
        return (hits - hits.flatMap { OUTRANKS[it].orEmpty() }.toSet()).singleOrNull()
    }

    /**
     * ⚠ A family whose files carry another's names too, and wins over it: FLUX.3 and Qwen 2.1 both hold FLUX.2's
     * `img_in.`/`txt_in.`/`single_blocks.`, and two hits read as FLUX.2. Their own four names never appear in FLUX.2.
     */
    private val OUTRANKS = mapOf(
        Family.FLUX3 to setOf(Family.FLUX2),
        Family.FLUX1 to setOf(Family.FLUX2),
        Family.QWEN21 to setOf(Family.FLUX2),
        Family.FIBO2 to setOf(Family.ZIMAGE),
    )

    /**
     * ⭐ Chroma (Chroma1-HD, Flash, ...): a FLUX.1 fork that swaps `time_in.`, `vector_in.` and `guidance_in.` for
     * `distilled_guidance_layer.` (`.in_proj`, `.layers.N`, `.out_proj`), so it holds FLUX.2's four names and none of
     * FLUX.1's: read as Klein 4B, it copied gigabytes and died at launch (T5 and a 16-channel VAE it does not get,
     * GitHub #201). Not supported, so refused at the header ([chromaProblem]).
     */
    fun isChroma(header: String): Boolean = "distilled_guidance_layer." in tensorTable(header)

    /**
     * ⭐ A text encoder alone (Qwen, T5, CLIP) or its vision reader (`mmproj`), by its layers' own names (Saved #9849: a
     * Qwen3 4B sold as "Z-Image-AbliteratedV1.Q8_0.gguf" copied 4 GB, asked which family it was, and died at Run).
     * ⚠ Never a file with a picture model in it: one that also carries its encoder ([ditFamilyOf], or ComfyUI's
     * `diffusion_model.`). ⚠ The bare layer weights only: a LoRA for an encoder has more behind the same names.
     */
    fun isTextEncoder(header: String): Boolean {
        val names = tensorTable(header)
        return ENCODER_LAYER.containsMatchIn(names) && "diffusion_model." !in names && ditFamilyOf(names) == null
    }

    private val ENCODER_LAYER = Regex(
        "\"(?:" +
            // A GGUF: Qwen's `blk.0.attn_q`, Qwen3.5's `attn_qkv`, T5's `enc.blk.0`, mmproj's `v.blk.0`.
            "(?:enc\\.|v\\.)?blk\\.\\d+\\.attn_(?:q|qkv)|" +
            // A safetensors, whatever its prefix: Qwen, CLIP, a vision reader, T5.
            "(?:[A-Za-z0-9_]+\\.)*layers\\.\\d+\\.self_attn\\.q_proj|" +
            "(?:[A-Za-z0-9_]+\\.)*visual\\.blocks\\.\\d+\\.attn\\.qkv|" +
            "(?:[A-Za-z0-9_]+\\.)*block\\.\\d+\\.layer\\.0\\.SelfAttention\\.q" +
            ")\\.weight\"",
    )

    /**
     * ⭐ A video model (GitHub #229: a Wan file met the family question, whose every answer is a picture family, and died at
     * Run), by names read off real files on 2026-12-27: Wan 1.3B, 5B and 14B (Wan's own names and Diffusers'), HunyuanVideo
     * (it holds FLUX.2's four names and read as Klein), LTX Video, and MiniMax H3's film model.
     * ⚠ HunyuanImage has HunyuanVideo's names too, and `byt5_in.`: a picture model, not named here.
     */
    fun isVideoModel(header: String): Boolean {
        val names = tensorTable(header)
        fun all(vararg keys: String) = keys.all(names::contains)
        return all("patch_embedding.", "head.modulation", "time_projection.") || all("patch_embedding.", "condition_embedder.time_proj") ||
            (all("double_blocks.", "img_in.proj.", "individual_token_refiner.") && "byt5_in." !in names) ||
            all("patchify_proj.", "adaln_single.") || all("video_patch_proj.", "audio_patch_proj.")
    }

    /** ⭐ What a video model's import says: that it cannot be added, and the video models this phone can have. */
    fun videoModelText(context: Context, caps: DeviceProbe.Caps = DeviceProbe.caps()): String {
        val own = with(ModelCatalog) { listOf(WAN22, WAN22_A14B_I2V, WAN22_FUN, MINIMAX_H3) }
            .filter { !caps.known || it.buildFor(caps) != null }.map { it.label } +
            listOfNotNull(context.getString(R.string.video_model_neodragon).takeIf { !com.abrah.nightmare.npu.VideoGate.hidden && !com.abrah.nightmare.npu.VideoGate.belowFloor(caps) })
        return if (own.isEmpty()) context.getString(R.string.import_is_video_none)
        else context.getString(R.string.import_is_video, own.joinToString(", "))
    }

    internal fun chromaProblem(header: String): String? =
        if (!isChroma(header)) null else "this looks like a Chroma checkpoint, which Nightmare cannot run yet"

    /**
     * ⭐ Why the ORIGINAL Qwen-Image layout (and Qwen-Image-Edit, 2509, 2512) cannot import, or null: per-stream
     * `img_mod`/`txt_mod`/`txt_mlp` blocks. The app runs Qwen Image 2.1, whose encoder and blocks differ, so the file
     * would copy gigabytes and fail at the first step. ⚠ Checked before [ditFamilyOf]: its FLUX names read as Klein.
     */
    internal fun oldQwenProblem(header: String): String? {
        val names = tensorTable(header)
        val old = "transformer_blocks." in names && ("txt_mlp." in names || "img_mod." in names)
        return if (!old) null else "that is an original Qwen-Image (or Qwen-Image-Edit) checkpoint. The app runs " +
            "Qwen Image 2.1 only, which is a different model. Import a Qwen Image 2.1 fine-tune instead"
    }

    /**
     * ⭐⭐ A FLUX.2 **Klein 9B** checkpoint — refused on import (the user's
     * call, 2026-09-28).
     *
     * ⚠ Same tensor NAMES as 4B, so [ditFamilyOf] calls it FLUX.2 and it would
     * import happily, then launch with the family's shared Qwen3-4B encoder
     * where it needs Qwen3-8B — an engine error at Run, after gigabytes copied.
     * The width is the tell: `img_in.weight` is `[3072, 128]` on 4B and
     * `[4096, 128]` on 9B (read off both headers 2026-09-28: our 4B package and
     * `wikeeyang/Flux2-Klein-9B-True-V3`).
     */
    /**
     * ⭐ FLUX.1 Fill (GitHub #183): `img_in` 384 wide (16-channel latent x 2x2 patch, the masked picture's again, and
     * the 8x8 mask as 256), against 64 for FLUX.1 dev. Either dimension order (GGUF lists them the other way round).
     */
    fun isFluxFill(header: String): Boolean =
        FLUX_IMG_IN.find(header)?.groupValues?.drop(1)?.any { it == "384" } == true

    private val FLUX_IMG_IN = Regex("\"(?:[^\"]*\\.)?img_in\\.weight\"\\s*:\\s*\\{[^}]*\"shape\"\\s*:\\s*\\[\\s*(\\d+)\\s*,\\s*(\\d+)")

    fun isKlein9b(header: String): Boolean =
        KLEIN_IMG_IN.find(header)?.groupValues?.get(1) == "4096"

    // ⚠ Any prefix (`model.diffusion_model.img_in.weight`, ComfyUI-style): anchored on the quote, a prefixed 9B read as
    // a 4B and launched on the shared Qwen3-4B, `ggml_can_mul_mat` at its first step (TG 2026-10-22, Klein-Pmaster).
    private val KLEIN_IMG_IN = Regex("\"(?:[^\"]*\\.)?img_in\\.weight\"\\s*:\\s*\\{[^}]*\"shape\"\\s*:\\s*\\[\\s*(\\d+)")

    /**
     * ⭐⭐ The family of a marker-less DiT directory, and the marker written so
     * the next scan costs a `stat` again.
     *
     * ⚠ Best effort on the write: a directory the app cannot write to is
     * re-detected on every scan — slower, still correct. The marker is a cache,
     * not the mechanism, which is the whole change.
     *
     * ⚠⚠ A checkpoint still being COPIED reads as a family the moment its
     * header lands, so a folder mid-`adb push` can appear in the list and fail
     * at Run. That is the same "listed and incomplete" state a half-downloaded
     * built-in is in (`ModelSpec.missing`), it corrects itself on the next
     * scan, and the alternative is a size threshold no file declares. ⇒ Left
     * deliberately, not overlooked.
     */
    private val noFamily: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** ⚠ Tests only: how many headers [detectDit] has read. */
    @Volatile internal var detectReads = 0

    /** ⭐ True when [dir]'s weights are a text encoder ([isTextEncoder]). A header that cannot be read is the engine's to report. */
    internal fun importedEncoder(dir: File): Boolean = runCatching {
        val f = listOf(File(dir, DIT_GGUF), File(dir, ModelSpec.DIT_WEIGHTS)).firstOrNull { it.isFile && it.length() > 0L }
        f != null && isTextEncoder(ditHeader { f.inputStream() }.json)
    }.getOrDefault(false)

    private fun detectDit(dir: File): Family? {
        val weights = listOf(File(dir, DIT_GGUF), File(dir, ModelSpec.DIT_WEIGHTS))
            .firstOrNull { it.isFile && it.length() > 0L } ?: return null
        // ⭐ Audit A02-6: weights of no family this app has are read once, not on every scan, until the file changes.
        val seen = "${weights.path}:${weights.length()}:${weights.lastModified()}"
        if (seen in noFamily) return null
        detectReads++
        val header = runCatching { ditHeader { weights.inputStream() }.json }.getOrNull()
        val family = header?.let { ditFamilyOf(it) } ?: run { noFamily += seen; return null }
        // ⭐ A 9B launches with its OWN parts ([KLEIN9B_MARK]); the folder must
        // hold them, or it reads as incomplete — which says what is missing.
        if (family == Family.FLUX2 && isKlein9b(header)) {
            runCatching { File(dir, KLEIN9B_MARK).createNewFile() }
        }
        if (family == Family.FLUX1 && isFluxFill(header)) runCatching { File(dir, FLUX_FILL_MARK).createNewFile() }
        runCatching { File(dir, markOf(family)).createNewFile() }
        Log.i(TAG, "adopted '${dir.name}' as $family from its tensor names")
        return family
    }

    /** ⚠ Spelled out for the log: R8 renames the classes, and `::class.simpleName` printed "is i0" in a tester's report. */
    fun importKindName(kind: ImportKind): String = when (kind) {
        is ImportKind.Zip -> "a converted model zip"
        is ImportKind.Checkpoint -> "a checkpoint" + (kind.family?.let { " ($it)" } ?: "")
        is ImportKind.Lora -> "a LoRA"
        is ImportKind.Embedding -> "an embedding"
        is ImportKind.Upscaler -> "an upscaler"
        is ImportKind.GgmlUpscaler -> "an ESRGAN upscaler"
        is ImportKind.OtherUpscaler -> "an upscaler the engine cannot read"
        is ImportKind.NeedsConverting -> "${kind.what}, which needs converting first"
        is ImportKind.Chroma -> "a Chroma checkpoint, which the app cannot run"
        is ImportKind.TextEncoder -> "a text encoder, not a picture model"
        is ImportKind.Video -> "a video model, which cannot be added"
        is ImportKind.Music -> "a music model"
        is ImportKind.Unknown -> "a file of an unknown kind"
    }

    /** ⭐ What a picked file is, for the Models "+" import ([sniffImport]). */
    sealed interface ImportKind {
        /** A zip of QNN files ([import]): SD 1.5, SDXL or Anima converted for the NPU. */
        object Zip : ImportKind
        /** One DiT checkpoint ([importDit]); [family] null when its names do not say. */
        data class Checkpoint(val family: Family?) : ImportKind
        object Lora : ImportKind
        object Embedding : ImportKind
        /** A converted upscaler (`.bin`). */
        object Upscaler : ImportKind
        /** ⭐ An ESRGAN-family upscaler as CivitAI ships it (`.pth` / `.safetensors`), run by the DiT engine (S#7774). */
        data class GgmlUpscaler(val ext: String) : ImportKind
        /** ⭐ An upscaler the engine cannot read ([isOtherUpscalerKeys]): refused, with the reason. */
        object OtherUpscaler : ImportKind
        /** A checkpoint of a family that needs converting first; [what] names it. */
        data class NeedsConverting(val what: String) : ImportKind
        /** ⭐ A Chroma checkpoint ([isChroma]): refused at once, GitHub #201. */
        object Chroma : ImportKind
        /** ⭐ A text encoder, or its vision reader ([isTextEncoder]): refused at once. */
        object TextEncoder : ImportKind
        /** ⭐ A video model ([isVideoModel]): refused at once, with the ones the app has ([videoModelText]). */
        object Video : ImportKind
        /** ⭐ A music GGUF (an ACE-Step DiT or YuE2, by its own header): the Music tab's ([com.abrah.nightmare.music.MusicImports]). */
        object Music : ImportKind
        object Unknown : ImportKind
    }

    /**
     * ⭐⭐ **One import for every kind of model** (the user, 2026-10-14: a "+" by the Models title
     * and a popup that works out what the file is, after testers picked a CivitAI Anima file on the
     * Anima page, which asks for a zip). Read off the first bytes, never the extension alone:
     * a zip's magic, a GGUF's, or a safetensors' JSON table — whose tensor names then say whether
     * it is a checkpoint (and of which family), a LoRA or an embedding. ⚠ Only a `.bin` goes by its
     * name: an upscaler has no header to read.
     */
    fun sniffImport(displayName: String?, open: () -> InputStream): ImportKind {
        val magic = ByteArray(9)
        val n = open().use { it.readUpTo(magic, 0, 9) }
        if (n >= 4 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
            magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()
        ) {
            // ⚠ A torch `.pth` is a zip too: its first entry is `…/data.pkl`, stored uncompressed, naming the layers.
            // ⚠⚠ Read off the first bytes, never through `ZipInputStream`: torch sets the data-descriptor flag on STORED
            // entries, which Java refuses (`only DEFLATED entries can have EXT descriptor`), so every real zip `.pth`
            // (Remacri, AnimeSharpV3: GitHub #93) fell through as "not a checkpoint"; and walking a QNN zip's entries
            // read all of it before the import said a word, 3.86 GB of silence (S#7927).
            val head = runCatching { open().use { String(it.readUpTo(PTH_HEAD_BYTES), Charsets.ISO_8859_1) } }.getOrDefault("")
            if ("data.pkl" in head.take(1024)) {
                if (isEsrganKeys(head)) return ImportKind.GgmlUpscaler("pth")
                if (isOtherUpscalerKeys(head)) return ImportKind.OtherUpscaler
            }
            return ImportKind.Zip
        }
        val gguf = n >= 4 && magic.copyOf(4).contentEquals(GgufHeader.MAGIC)
        val safetensors = n == 9 && magic[8] == '{'.code.toByte()
        // ⚠ Review round 3: before the tensor names, which name no picture family. The popup promises music models, and one
        // picked there was asked which picture family it was: the check sat in the zip import, which no GGUF reaches.
        if (gguf) {
            val head = runCatching { open().use { com.abrah.nightmare.music.MusicImports.head(it, 1 shl 20) } }.getOrNull()
            val arch = head?.let { com.abrah.nightmare.music.MusicImports.architecture(it) }
            if (com.abrah.nightmare.music.MusicImports.kindOf(arch) != null) return ImportKind.Music
        }
        if (gguf || safetensors) {
            val json = runCatching { ditHeader(open).json }.getOrNull() ?: return ImportKind.Unknown
            return kindOfHeader(json)
        }
        // ⚠ PyTorch's older format is a bare pickle, not a zip (4x-UltraSharp: `80 02 8a 0a` then the layer names).
        if (n >= 2 && magic[0] == 0x80.toByte() && magic[1] == 0x02.toByte() &&
            runCatching { open().use { isEsrganKeys(String(it.readUpTo(4 shl 20), Charsets.ISO_8859_1)) } }.getOrDefault(false)
        ) return ImportKind.GgmlUpscaler("pth")
        if (displayName.orEmpty().endsWith(".bin", ignoreCase = true)) return ImportKind.Upscaler
        return ImportKind.Unknown
    }

    /** ⚠ Pure — [sniffImport]'s reading of a tensor table. */
    internal fun kindOfHeader(json: String): ImportKind {
        val whole = json.length
        @Suppress("NAME_SHADOWING")
        val json = tensorTable(json)
        val wrong = listOf(
            "conditioner.embedders" to "an SDXL checkpoint",
            "model.diffusion_model.input_blocks" to "an SD 1.5 or SDXL checkpoint",
            "cond_stage_model.transformer" to "an SD 1.5 checkpoint",
        )
        if (isEsrganKeys(json)) return ImportKind.GgmlUpscaler("safetensors")
        if (isOtherUpscalerKeys(json)) return ImportKind.OtherUpscaler
        LORA_KEYS.firstOrNull { it in json }?.let { return ImportKind.Lora }
        wrong.firstOrNull { it.first in json }?.let { return ImportKind.NeedsConverting(it.second) }
        if (EMBEDDING_KEYS.any { "\"$it\"" in json } && whole < 4096) return ImportKind.Embedding
        if (isChroma(json)) return ImportKind.Chroma
        if (isVideoModel(json)) return ImportKind.Video
        if (isTextEncoder(json)) return ImportKind.TextEncoder
        return ImportKind.Checkpoint(ditFamilyOf(json))
    }

    /**
     * ⭐ ESRGAN's layer names, both architectures stable-diffusion.cpp's upscaler reads: Real-ESRGAN's (`conv_first`,
     * `body.N.rdb1`) and the original's (`model.0`, `model.1.sub.N.RDB1`), as 4x-UltraSharp and most CivitAI ones are.
     */
    internal fun isEsrganKeys(text: String): Boolean =
        ("conv_first" in text && ("rdb1" in text || "RDB1" in text)) || ("model.0.weight" in text && "RDB1" in text)

    /**
     * ⭐ An upscaler of an architecture the engine does not read (DAT, SwinIR: `conv_first` and `conv_last` with no RRDB
     * blocks; 4xNomos8kDAT, S#7874), told so at once instead of being asked which image model it is. ⚠ After
     * [isEsrganKeys], which those same two names also appear in.
     */
    internal fun isOtherUpscalerKeys(text: String): Boolean =
        !isEsrganKeys(text) && "conv_first" in text && ("conv_last" in text || "before_RG" in text)

    private const val PTH_HEAD_BYTES = 4 shl 20

    private val LORA_KEYS = listOf("lora_down", "lora_up", ".lora_A.", ".lora_B.", "lora_unet_", "lora_te", ".hada_w", ".lokr_w")
    private val EMBEDDING_KEYS = listOf("emb_params", "string_to_param", "clip_l", "clip_g")

    /**
     * ⭐ A DiT file's header, either format: a `.gguf`'s tensor table rendered
     * as safetensors-shaped JSON ([GgufHeader]), so one set of signatures reads
     * both. [types] is the weight types — GGUF only; empty for safetensors.
     */
    class DitHead(val json: String, val gguf: Boolean, val types: Set<String>)

    fun ditHeader(open: () -> InputStream): DitHead {
        val magic = ByteArray(4)
        open().use {
            if (it.readUpTo(magic, 0, 4) != 4) throw IOException("this file is too small to be a checkpoint")
        }
        if (!magic.contentEquals(GgufHeader.MAGIC)) return DitHead(safetensorsHeader(open), false, emptySet())
        val head = open().use { it.readUpTo(GGUF_HEAD_BYTES) }
        val t = GgufHeader.parse(head)
        return DitHead(t.json, true, t.types)
    }

    /**
     * ⭐⭐ An imported DiT `.safetensors` brought up to what today's import writes ([Fp8Widen]), once, before a launch.
     * Returns how many tensors it converted; 0 when the file was already current (a header read, nothing more).
     *
     * ⚠ Why (Saved #9318, 1.6.409): every fp8 Krea 2 imported on v79+ before 1.6.415 kept its text fusion's layerwise
     * weights in fp8 and aborted at its first segment. Importing again would mean downloading 12.8 GB again; this rewrites
     * the copy already on the phone (S25: a 1.1 GB file in 3.0 s, so ~35 s for 12.8 GB). ⚠ Needs its size free while it runs (`.part`, then a
     * rename); without it the launch fails with a message saying how much.
     */
    fun refreshFp8(dir: File): Int {
        if (!File(dir, ModelSpec.BRING_YOUR_OWN).isFile) return 0
        val f = File(dir, ModelSpec.DIT_WEIGHTS)
        if (!f.isFile) return 0
        val json = runCatching { safetensorsHeader { f.inputStream() } }.getOrNull() ?: return 0
        val grows = Fp8Widen.grows(json)
        if (grows == 0L) return 0
        val part = File(dir, f.name + ".part")
        // ⚠ One a killed launch left behind would count against the space this one needs.
        part.delete()
        val need = f.length() + grows + (256L shl 20)
        if (dir.usableSpace < need) throw IOException(
            "this import was made by an older version and must be updated once before it runs, which needs " +
                "%.1f GB free beside it (%.1f GB free now)".format(need / 1e9, dir.usableSpace / 1e9),
        )
        val t0 = System.nanoTime()
        try {
            val n = f.inputStream().buffered(BUFFER).use { input ->
                part.outputStream().buffered(BUFFER).use { out -> Fp8Widen.copy(input, out) }
            }
            if (!part.renameTo(f)) throw IOException("could not move ${part.name} into place")
            Log.i(TAG, "refreshed '${dir.name}': $n fp8 tensors converted in ${(System.nanoTime() - t0) / 1_000_000} ms")
            return n
        } finally {
            part.delete()
        }
    }

    /** ⚠ A DiT GGUF's table is 15–50 KB; 8 MB not being enough means it is not one. */
    private const val GGUF_HEAD_BYTES = 8 shl 20

    /**
     * ⭐⭐ The four checkpoint kinds an import can be, each with the built-in
     * whose parts it runs with ([ditPartsPlan]).
     */
    enum class DitVariant(val family: Family, val donorId: String, val ownParts: Boolean) {
        KLEIN_4B(Family.FLUX2, "flux2_klein_4b", false),
        KLEIN_9B(Family.FLUX2, "flux2_klein_9b", true),
        ZIMAGE(Family.ZIMAGE, "z_image_turbo", false),
        KREA2(Family.KREA2, "krea2_turbo", true),
        ANIMA(Family.ANIMA_DIT, "anima_turbo_1_1", true),
        /** ⭐ Borrows an installed MOSS-Image's parts when one has them whole ([mossLender]), else its own copy. */
        MOSS(Family.MOSS, "moss_image", true),
        /** ⭐ Borrows an installed FLUX.3's parts when it holds them whole ([partsLender]), else its own copy. */
        FLUX3(Family.FLUX3, "flux3_klein", true),
        /** ⭐ Borrows an installed FLUX.1's T5, CLIP-L, VAE and tokenizer when it holds them whole ([partsLender]), else its own copy. */
        FLUX1(Family.FLUX1, "flux1_dev", true),
        /** ⚠ Its OWN copy of Qwen's 6.6 GB of parts, always: Qwen's backend reads the model's folder only (013). */
        QWEN21(Family.QWEN21, "qwen_image_2_1_turbo", true),
        /** ⭐ Borrows an installed Fibo 2.0's encoder, vision tower, VAE and tokenizer, else its own copy (3.6 GB). */
        FIBO2(Family.FIBO2, "fibo2_edit_turbo", true),
        /** ⭐ Borrows an installed H3 Image's encoder, ClipProj, VAE and tokenizer when it holds them whole, else its own copy. */
        H3IMAGE(Family.H3IMAGE, "minimax_h3_image", true);

        /** ⭐ Launched as `krea2`, whose backend reads a donor's folder ([ModelSpec.partsFrom], backend 040). */
        val lends: Boolean get() = this == MOSS || this == FLUX3 || this == FLUX1 || this == FIBO2 || this == H3IMAGE

        companion object {
            /** When the file's names say nothing, the tab's family decides. */
            fun defaultFor(family: Family): DitVariant = when (family) {
                Family.ZIMAGE -> ZIMAGE
                Family.KREA2 -> KREA2
                Family.ANIMA_DIT -> ANIMA
                Family.MOSS -> MOSS
                Family.FLUX3 -> FLUX3
                Family.FLUX1 -> FLUX1
                Family.QWEN21 -> QWEN21
                Family.FIBO2 -> FIBO2
                Family.H3IMAGE -> H3IMAGE
                else -> KLEIN_4B
            }
        }
    }

    /**
     * ⭐ Refuses the cheap mistakes and says which [DitVariant] this is.
     * ⚠⚠ Klein 9B is no longer refused (2026-10-01, users bringing 9B
     * fine-tunes): it imports with the 9B's own Qwen3-8B parts.
     */
    internal fun checkDit(head: DitHead, expect: Family?): DitVariant {
        val json = head.json
        // ⚠⚠ Named signatures of the families that do NOT import this way.
        // Picking an SD or SDXL checkpoint here is the likely mistake, and
        // those need the conversion pipeline, not a copy.
        val wrong = mapOf(
            "model.diffusion_model.input_blocks" to "an SD 1.5 or SDXL checkpoint",
            "conditioner.embedders" to "an SDXL checkpoint",
            "cond_stage_model.transformer" to "an SD 1.5 checkpoint",
        )
        val names = tensorTable(json)
        for ((key, what) in wrong) {
            if (names.contains(key)) {
                throw java.io.IOException(
                    "that looks like $what. Those need converting for the NPU first " +
                        "(npuforge), then import the .zip it makes"
                )
            }
        }
        // ⭐ …and the mistake the list above cannot catch: the RIGHT kind of
        // file on the WRONG family's tab. Only a confident disagreement is an
        // error — [ditFamilyOf] returning null means the file says nothing
        // either way, and the engine is the one that decides that properly.
        oldQwenProblem(json)?.let { throw IOException(it) }
        chromaProblem(json)?.let { throw IOException(it) }
        val actual = ditFamilyOf(json)
        if (expect != null && actual != null && actual != expect) {
            throw java.io.IOException(
                "that is a ${actual.label} checkpoint, not a ${expect.label} one. " +
                    "import it on the ${actual.label} tab"
            )
        }
        val family = actual ?: expect ?: throw IOException(
            "nothing in this file says which model family it is"
        )
        // ⭐ Anima comes in sizes the engine does not run (a tester's "Anima 3.8B" rendered a blur, 2026-10-17).
        if (family == Family.ANIMA_DIT) animaSizeProblem(json)?.let { throw IOException(it) }
        packedQuantProblem(json, Int8Gguf.converts(head))?.let { throw IOException(it) }
        int8Problem(head)?.let { throw IOException(it) }
        return if (family == Family.FLUX2 && isKlein9b(json)) DitVariant.KLEIN_9B
        else DitVariant.defaultFor(family)
    }

    /**
     * ⭐ The Anima sizes the engine runs, by DiT block count, all at width [ANIMA_2B_WIDTH]: 2B (28, read off
     * `anima-turbo-v1.1`) and 2.9B (40, Gazingstars123's depth expansion: rendered clean on the S25, 1.6.185,
     * 2026-10-17, `docs/ANIMA-GGML.md` §4). The engine reads the count from the weights (`anima.hpp`).
     */
    val ANIMA_BLOCKS = mapOf(28 to "2B", 40 to "2.9B")
    const val ANIMA_2B_BLOCKS = 28
    const val ANIMA_2B_WIDTH = 2048

    /**
     * ⭐ Why an Anima checkpoint is not a size the engine runs ([ANIMA_BLOCKS]), said for a person; null when it
     * is, or when the header says nothing either way (never refuse on silence, as [isKlein9b]). ⚠ The DiT's blocks
     * only: the LLM adapter has `llm_adapter.blocks.N` of its own. The count tells 2B from 2.9B; the width catches
     * a wider one (a tester's "Anima 3.8B" imported on 1.6.175 and rendered a blur).
     */
    internal fun animaSizeProblem(header: String): String? {
        val width = ANIMA_X_EMBED.find(header)?.groupValues?.get(1)?.toIntOrNull()
        val blocks = animaBlocks(header)
        val other = (width != null && width != ANIMA_2B_WIDTH) || (blocks != null && blocks !in ANIMA_BLOCKS)
        if (!other) return null
        return "that is an Anima size the app does not run (${blocks ?: "?"} blocks, width ${width ?: "?"}), so it " +
            "would render a blur. Anima 2B ($ANIMA_2B_BLOCKS blocks) and 2.9B (40), both at width $ANIMA_2B_WIDTH, import"
    }

    /**
     * ⭐ ComfyUI's 4-bit formats, packed two weights to a byte: the engine reads none of them (GitHub #50).
     * ⚠ Only `int8_tensorwise` (and its ConvRot form) is read; fp8 needs no format entry at all.
     * ⭐ `convrot_w4a4` in a safetensors with I8 weights is converted to Q4_0 at import ([Int8Gguf], TG-065).
     */
    val PACKED_QUANTS = setOf("convrot_w4a4", "asym_w4a8_int8", "nvfp4", "mxfp4", "nf4", "fp4", "int4")

    private val QUANT_FORMAT = Regex("format\\\\*\"\\s*:\\s*\\\\*\"([A-Za-z0-9_]+)")

    /**
     * ⭐ Why a checkpoint's weights are in a format the engine cannot read, said for a person; null when they are not.
     *
     * ⚠⚠ Why (GitHub #50, 2026-10-17): a Krea 2 fine-tune's "int4" build (`convrot_w4a4`, read off its header: I8
     * weights half as wide as the model, F32 row scales) imported, then the launch died on 200 "wrong shape" lines.
     * ⚠ Not a dtype guess (declined 2026-09-21, `docs/DIT.md` §2e): the file names its format in
     * `__metadata__._quantization_metadata`, a JSON string, so its quotes arrive escaped.
     */
    internal fun packedQuantProblem(header: String, int8Safetensors: Boolean = false): String? {
        val format = QUANT_FORMAT.findAll(header).map { it.groupValues[1].lowercase() }
            // ⚠ By prefix too: `int4_tensorwise_mixed` is not in the list, and the next one will not be either.
            .firstOrNull { (it in PACKED_QUANTS || it.startsWith("int4")) && !(int8Safetensors && it == "convrot_w4a4") } ?: return null
        return "this file stores its weights as $format, a 4-bit format made for NVIDIA cards that the engine " +
            "cannot read. Import the GGUF or fp8 version of this model instead"
    }

    /**
     * ⭐ [packedQuantProblem] for a safetensors that names its format in `<module>.comfy_quant` tensors only: its header says nothing.
     * ⚠ Those are ~60 bytes each, hundreds of them between gigabytes of weights, and the same but for the format: one of each LENGTH is
     * read, so a remote file ([CheckpointInstall]) costs a few small requests.
     */
    internal fun packedTensorProblem(head: DitHead, open: () -> InputStream): String? {
        if (head.gguf || ".comfy_quant\"" !in head.json) return null
        val header = runCatching { org.json.JSONObject(head.json) }.getOrNull() ?: return null
        val spans = header.keys().asSequence().filter { it.endsWith(".comfy_quant") }
            .mapNotNull { header.optJSONObject(it)?.optJSONArray("data_offsets") }.map { it.getLong(0) to it.getLong(1) }
            .filter { (a, b) -> a >= 0 && b - a in 1..4096 }.distinctBy { (a, b) -> b - a }.take(8).sortedBy { it.first }.toList()
        java.io.DataInputStream(open()).use { input ->
            var at = -java.lang.Long.reverseBytes(input.readLong())
            for ((begin, end) in spans) {
                while (at < begin) {
                    val n = input.skip(begin - at)
                    if (n <= 0) throw IOException("the file ended early")
                    at += n
                }
                val settings = ByteArray((end - begin).toInt()).also { input.readFully(it) }
                at = end
                packedQuantProblem(String(settings, Charsets.UTF_8), Int8Gguf.converts(head))?.let { return it }
            }
        }
        return null
    }

    /**
     * ⭐ A 4-bit safetensors that names no format anywhere (the quantfunc files on CivitAI, read off their headers 2026-12-23): its weights
     * two to a byte in a 2-D `U8` `.weight` with no `comfy_quant` beside it, or under `.qweight` with no `.weight` at all.
     * ⚠⚠ These two patterns and no more, each one nothing here reads: the engine skips every `U8` tensor (`safetensors_io.cpp` at its
     * pinned 35a3d48) and knows no `.qweight`, and no converter takes either. Never a guess from sizes or types alone.
     */
    internal fun packedUnnamed(head: DitHead): Boolean {
        if (head.gguf || ("\"U8\"" !in head.json && ".qweight\"" !in head.json)) return false
        val h = runCatching { org.json.JSONObject(head.json) }.getOrNull() ?: return false
        return h.keys().asSequence().any { k ->
            k.endsWith(".qweight") || k.endsWith(".weight") && !h.has(k.removeSuffix("weight") + "comfy_quant") &&
                h.optJSONObject(k)?.let { it.optString("dtype") == "U8" && it.optJSONArray("shape")?.length() == 2 } == true
        }
    }

    /**
     * ⭐ Why a checkpoint whose matmul weights are int8 cannot run, said for a person; null when they are not.
     *
     * ⚠⚠ Why (2026-10-22, MOSS uploads on CivitAI): ComfyUI's `int8_tensorwise` (often with ConvRot) is read by the
     * loader but every int8 matmul in our engine's ggml aborts (`ggml_ext_linear_i8_tensorwise`: "not available in
     * this ggml revision"). ⭐ A safetensors is converted to Q8_0 at import ([Int8Gguf], GitHub #71); a ComfyUI GGUF
     * (I8 tensors with `comfy.gguf.quant.*` metadata) is still refused.
     */
    internal fun int8Problem(head: DitHead): String? {
        if (!head.gguf || "I8" !in head.types) return null
        return "this GGUF stores its weights as int8 (ComfyUI's int8 or ConvRot format), which the engine cannot " +
            "run. Import the int8 .safetensors instead (the app converts it), or a Q4_0, Q8_0 or fp8 version"
    }

    /**
     * ⭐ The installed built-in of [family] whose encoder, VAE and tokenizer an import can read instead of copying them
     * (MOSS-Image's 5.6 GB, FLUX.3's 2.7 GB), or null: its folder beside [modelDir] holding all three at their exact
     * published sizes. ⚠ The donor is read as a sibling folder ([ModelSpec.donorDir]), so it must share [modelDir]'s
     * parent; and ONE level only, so a FLUX.3 built-in that borrows Krea 2's encoder lends nothing (the import copies).
     */
    private fun partsLender(context: Context, modelDir: File, family: Family): ModelSpec? =
        ModelCatalog.builtIn.filter { it.family == family }.firstOrNull { spec ->
            val d = File(modelDir.parentFile, spec.id)
            // ⚠ EVERY part the entry lists (not the weights, not its speed-up LoRA): Fibo's vision tower too, or an
            // import would launch without one. For MOSS and FLUX.3 this is the encoder, VAE and tokenizer, as before.
            val parts = spec.files.filter { it.name != ModelSpec.DIT_WEIGHTS && it.name != DIT_GGUF && it.name != spec.ownLora }
            d.isDirectory && parts.isNotEmpty() && parts.all { File(d, it.name).length() == it.bytes }
        }

    /** ⚠ Pure: whether a MOSS import's name says few-step ([MOSS_FEW_STEP_MARK]). */
    internal fun mossFewStep(name: String): Boolean = MOSS_FEW_STEP.containsMatchIn(name)

    /**
     * ⭐ Audit A02-3: a MOSS import is few-step when its typed name OR the picked file's own name says so. Only the
     * typed name was read: `mossImageTurboGGUF8_v10.gguf` imported as `mymoss` was taken for a base fine-tune and got
     * the 8-step LoRA on top of the one baked in (the state of Telegram #9488).
     */
    internal fun mossFewStepImport(name: String, fileName: String?): Boolean =
        mossFewStep(name) || (fileName != null && mossFewStep(fileName))

    private val MOSS_FEW_STEP = Regex("(?i)turbo|dmd|lightning|hyper|lcm|fast|(?<![0-9])(4|6|8|10)[-_ ]?steps?")

    /** ⚠ Pure: an Anima header's DiT block count (the LLM adapter's own never count); null when it lists none. */
    internal fun animaBlocks(header: String): Int? = KEY.findAll(header).map { it.groupValues[1] }
        .filterNot { "llm_adapter" in it }
        .mapNotNull { DIT_BLOCK.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        .maxOrNull()?.plus(1)

    private val ANIMA_X_EMBED = Regex("\"[^\"]*x_embedder\\.proj\\.1\\.weight\"\\s*:\\s*\\{[^}]*\"shape\"\\s*:\\s*\\[\\s*(\\d+)")
    private val KEY = Regex("\"([^\"]+)\"\\s*:\\s*\\{")
    private val DIT_BLOCK = Regex("(?:^|\\.)blocks\\.(\\d+)\\.")

    fun import(
        context: Context,
        name: String,
        open: () -> InputStream,
        onProgress: (ModelInstaller.Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ModelSpec {
        require(isValidName(name)) { "\"$name\" is not a usable directory name" }
        require(!isReserved(name)) { "\"$name\" is the id of a built-in model; pick another name" }

        val dir = File(ModelCatalog.root(context), name)
        // ⚠ A retry after a failure must start clean, or a stale file from the
        // previous attempt counts toward "complete" and the model reads as
        // installed while missing whatever failed.
        val swap = beginReplace(context, name)
        val picked = Picked(open)
        dir.mkdirs()

        try {
            picked.open().use { raw ->
                ZipInputStream(raw.buffered(BUFFER)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val entryName = basename(entry.name)
                        // ⚠ `__MACOSX` and dotfiles: a zip made on a Mac carries
                        // a parallel tree of `._` resource forks with the same
                        // basenames, and flattening puts them on top of the real
                        // files. Upstream skips them; DreamUI does not.
                        if (entry.isDirectory ||
                            entryName.isEmpty() ||
                            entryName.startsWith(".") ||
                            entry.name.startsWith("__MACOSX")
                        ) {
                            zip.closeEntry()
                            continue
                        }
                        onProgress(ModelInstaller.Progress("extracting $entryName", 0, 0))
                        val target = File(dir, entryName)
                        val tmp = File(dir, "$entryName.part")
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(BUFFER)
                            while (true) {
                                if (isCancelled()) throw ModelInstaller.Cancelled()
                                val n = zip.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                            }
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                        zip.closeEntry()
                    }
                }
            }
        } catch (e: Exception) {
            val missing = picked.missing(dir.listFiles().orEmpty().sumOf { it.length() })
            swap.failed()
            throw swap.said(e, missing)
        }

        val spec = specFor(dir)
        if (spec == null) {
            swap.failed()
            // ⚠⚠ Names the discriminator rather than saying "invalid". The
            // likely causes are a zip of something else entirely and an archive
            // whose CLIP file is nested deeper than one directory, and the user
            // can tell those apart only if told what was looked for.
            throw IOException(
                "not a checkpoint: no $SD15_MARK (SD 1.5), $SDXL_MARK (SDXL) or " +
                    "$ANIMA_MARK (Anima) in the archive",
            )
        }
        // ⭐ The user's choice (2026-12-24, "Keep the old model"): a zip without one of its files over a model that has them
        // all is refused, and that model stays. It was deleted, and the name then held one that could not run. ⚠ With no
        // whole model there, the incomplete one is still kept: its card names what is absent.
        val lacks = spec.missing(context)
        if (swap.whole != null && lacks.isNotEmpty()) {
            swap.failed()
            throw IOException(context.getString(R.string.import_kept_incomplete, swap.whole, lacks.joinToString()))
        }
        swap.done()
        scan(context)
        // ⚠ Re-read from the scan so the returned spec is the one the catalogue
        // now holds, rather than an equal-looking copy.
        val installed = registered.firstOrNull { it.id == name } ?: spec
        val missing = installed.missing(context)
        if (missing.isNotEmpty()) {
            // ⚠ Kept, not deleted. The files are the user's and a near-miss
            // archive is worth having on disk so the card can name what is
            // absent — deleting it would mean re-importing to find out.
            Log.w(TAG, "imported '$name' is incomplete, missing ${missing.joinToString()}")
        }
        Log.i(TAG, "imported '$name' as ${installed.family} (${installed.bytesOnDisk(context)} bytes)")
        return installed
    }

    /**
     * Imports every checkpoint sitting in [inbox], deleting each on success.
     *
     * ⚠ The model name is the file's basename, so `my-model.zip` becomes
     * `models/my-model/`. That is the whole naming rule and it is the one a
     * shell user can predict.
     *
     * ⭐⭐⭐ **`.safetensors` too, since 2026-09-21, and the name carries the
     * FAMILY**: `my-flux.flux2.safetensors` and `mine.zimage.safetensors`.
     *
     * ⚠⚠ Because a DiT checkpoint cannot say which family it is — the same
     * reason the Models tab takes it from the TAB rather than the file
     * ([importDit]). A shell has no tab, so the name is where it goes.
     *
     * ⚠⚠⚠ **The gap this closes is why the FLUX import path reached
     * 2026-09-21 unrun on a device.** `model_import` handled zips only, so the
     * whole DiT import path had no headless route at all and could only be
     * exercised through a SAF picker by hand — which is to say, it was not
     * exercised. A path with no way to drive it is a path that is not tested.
     *
     * @return one line per file, for a log.
     */
    fun importInbox(
        context: Context,
        onProgress: (ModelInstaller.Progress) -> Unit = {},
    ): List<String> {
        val files = inbox(context).listFiles().orEmpty().filter {
            it.isFile && (it.extension.equals("zip", ignoreCase = true) ||
                it.extension.equals("safetensors", ignoreCase = true) ||
                it.extension.equals("gguf", ignoreCase = true))
        }
        if (files.isEmpty()) return emptyList()
        return files.map { file ->
            val stem = file.nameWithoutExtension
            // ⚠ The family suffix is stripped from the NAME as well — a model
            // called `my-flux.flux2` would be a directory with a dot in it and a
            // name the user did not choose.
            val single = file.extension.equals("safetensors", ignoreCase = true) ||
                file.extension.equals("gguf", ignoreCase = true)
            val dit = if (single) {
                val suffix = stem.substringAfterLast('.', "")
                DIT_INBOX_FAMILIES[suffix.lowercase()]
            } else null
            val name = if (dit != null) stem.substringBeforeLast('.') else stem
            try {
                val spec = if (dit != null) {
                    importDit(context, name, dit, { file.inputStream() }, onProgress)
                } else if (single) {
                    throw IOException(
                        "a .${file.extension} needs its family in the name. " +
                            "$name.<${DIT_INBOX_FAMILIES.keys.joinToString("|")}>.${file.extension}"
                    )
                } else {
                    import(context, name, { file.inputStream() }, onProgress)
                }
                file.delete()
                val missing = spec.missing(context)
                if (missing.isEmpty()) {
                    "ok   ${spec.id} -> ${spec.family.label} ${spec.native}, " +
                        "${spec.bytesOnDisk(context) shr 20} MB"
                } else {
                    "warn ${spec.id} incomplete. Missing ${missing.joinToString()}"
                }
            } catch (e: Exception) {
                // ⚠ The file is KEPT on failure so a retry needs no second push.
                "FAIL $name. ${e.message}"
            }
        }
    }

    /** ⚠ The family suffixes [importInbox] accepts on a `.safetensors`. */
    private val DIT_INBOX_FAMILIES = mapOf(
        "flux2" to Family.FLUX2,
        "zimage" to Family.ZIMAGE,
        "krea2" to Family.KREA2,
        "anima" to Family.ANIMA_DIT,
        "moss" to Family.MOSS,
        "flux3" to Family.FLUX3,
        "flux1" to Family.FLUX1,
        "qwen21" to Family.QWEN21,
        "fibo2" to Family.FIBO2,
        "h3image" to Family.H3IMAGE,
    )

    // ---- config.json -----------------------------------------------------

    /**
     * Optional per-model metadata, read from `config.json` in the model
     * directory.
     *
     * ⭐ Taken from the ORIGINAL local-dream (`data/ModelConfig.kt`), which
     * DreamUI dropped in favour of one hardcoded prompt for every import. A
     * checkpoint's prompt style is the thing its author knows and we cannot
     * guess — an anime model and a photographic one want opposite negatives —
     * so the archive gets to say.
     *
     * ⚠ **Metadata only, and deliberately no family or resolution key.** Those
     * are inferred from the files (see the class note) and an override would be
     * a way to make the catalogue disagree with the disk — which is the exact
     * failure this design exists to prevent.
     *
     * ⚠ Null means "not specified"; every field falls back. A malformed file is
     * a warning and an empty config, never a failed import: the model's files
     * are fine and a bad `config.json` should not cost the user the download.
     */
    data class Config(
        val label: String? = null,
        val prompt: String? = null,
        val negative: String? = null,
        /**
         * ⭐⭐ The sampler this checkpoint was tuned for — the field that turns
         * `config.json` from a nicety into the thing that makes a distilled
         * model usable. Measured on device 2026-09-10: an imported SDXL model
         * published as "8-12 steps, CFG 1.5, Euler A" rendered crunchy and
         * over-sharpened under the backend's `dpm` default and cleanly under
         * `euler_a`, everything else held fixed.
         *
         * ⚠ **Validated against [ModelCatalog.SCHEDULERS] and the DiT engine's, and an unknown value
         * is dropped with a warning.** The backend does not reject one — it
         * falls through to `dpm` in silence — so a typo here would otherwise
         * produce exactly the bug this field exists to fix, and blame the
         * checkpoint.
         */
        val scheduler: String? = null,
        /**
         * ⭐ Step count and guidance, the other two thirds of a distilled
         * checkpoint's recipe. ⚠ Clamped to the widget's range rather than
         * refused: an author who writes 60 steps meant "a lot", and dropping
         * the value entirely would silently give them 20.
         */
        val steps: Int? = null,
        val cfg: Double? = null,
    ) {
        companion object {
            private const val FILE = "config.json"
            /** ⭐ The keys the person set in the app, by name: a new archive's own `config.json` does not undo those ([carry]). */
            private const val OWN = "set_in_app"
            private val KEYS = listOf("label", "default_steps", "default_cfg", "default_scheduler", "default_prompt", "default_negative_prompt")

            /**
             * ⭐ Renames an imported model: its `label` in `config.json`, every other key kept (GitHub #29,
             * the user's pick 2026-10-15: the shown name only). ⚠ The folder, and so the model's id and every
             * flow that names it, stay as they were.
             */
            fun writeLabel(dir: File, label: String) = write(dir) { put("label", label.trim()); own("label") }

            /**
             * ⭐ "Save as this model's defaults" (the user, 2026-12-30): [steps], [cfg] and [scheduler], and the prompts unless null.
             * ⚠ They win over everything the folder's kind says, MOSS's speed-up too ([mossSpeedOn]): its switch then turns only the LoRA.
             * ⚠ An empty prompt takes its key out, so the family's stands: this file cannot say "none".
             */
            fun writeDefaults(dir: File, steps: Int?, cfg: Double?, scheduler: String?, prompt: String?, negative: String?) = write(dir) {
                fun set(key: String, v: Any?) { put(key, v); own(key) }
                steps?.let { set("default_steps", it) }
                cfg?.let { set("default_cfg", it) }
                scheduler?.let { set("default_scheduler", it) }
                prompt?.let { set("default_prompt", it.ifBlank { null }) }
                negative?.let { set("default_negative_prompt", it.ifBlank { null }) }
            }

            private fun JSONObject.owned(): Set<String> = optJSONArray(OWN)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().toSet()
            private fun JSONObject.own(vararg keys: String) { put(OWN, org.json.JSONArray(owned() + keys)) }

            /**
             * ⭐ The name and the defaults of [old] go to [new], the same model imported again. What the person set wins over the new
             * archive's own, a prompt they emptied too; a key without that note (an archive's, or from before there was a note) only fills a gap.
             */
            internal fun carry(old: File, new: File) {
                val file = File(old, FILE)
                if (!file.isFile) return
                val was = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
                val mine = was.owned()
                write(new) {
                    for (k in KEYS) if (k in mine) { put(k, was.opt(k)); own(k) } else if (!has(k) && was.has(k)) put(k, was.get(k))
                }
            }

            /** ⭐ A model folder zipped and shared brings its owner's note along: here nobody set those yet. */
            internal fun disown(dir: File) {
                val file = File(dir, FILE)
                if (file.isFile && runCatching { JSONObject(file.readText()).has(OWN) }.getOrDefault(false)) write(dir) { remove(OWN) }
            }

            private fun write(dir: File, change: JSONObject.() -> Unit) {
                val file = File(dir, FILE)
                // ⚠ One that is there and cannot be read is not an empty one: its name and the rest would be lost. That throws.
                val was = if (file.exists()) file.readText() else ""
                val json = runCatching { JSONObject(was) }.getOrNull() ?: JSONObject()
                json.change()
                val tmp = File(dir, "$FILE.tmp")
                tmp.writeText(json.toString(2))
                if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
            }

            fun read(dir: File): Config {
                val file = File(dir, FILE)
                if (!file.isFile) return Config()
                return try {
                    val json = JSONObject(file.readText())
                    Config(
                        label = json.str("label"),
                        // ⚠ Upstream's key names, so a `config.json` written for
                        // local-dream is read here unchanged.
                        prompt = json.str("default_prompt"),
                        negative = json.str("default_negative_prompt"),
                        steps = json.num("default_steps")?.let {
                            it.toInt().coerceIn(ModelCatalog.STEPS_RANGE)
                        },
                        cfg = json.num("default_cfg")?.coerceIn(ModelCatalog.CFG_RANGE),
                        scheduler = json.str("default_scheduler")?.let { v ->
                            // ⚠ Every family's: which one this model has is [customSpec]'s question. With the SD names alone, "Save as
                            // this model's defaults" lost most samplers of a DiT import.
                            v.takeIf { it in ModelCatalog.SCHEDULERS || it in ModelCatalog.DIT_SCHEDULERS || it == ModelCatalog.H3_SPECTRAL }.also {
                                if (it == null) {
                                    Log.w(TAG, "ignoring unknown scheduler '$v' in ${file.path}")
                                }
                            }
                        },
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "ignoring ${file.path}: ${e.message}")
                    Config()
                }
            }

            /** ⚠ NaN is how `optDouble` reports absent, and it is not a number. */
            private fun JSONObject.num(key: String): Double? {
                val v = optDouble(key)
                return if (v.isNaN()) null else v
            }

            private fun JSONObject.str(key: String): String? =
                if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null
        }
    }
}
