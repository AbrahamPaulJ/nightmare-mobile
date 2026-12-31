package com.abrah.nightmare.music

import android.content.Context
import com.abrah.nightmare.ModelFiles
import com.abrah.nightmare.ModelInstaller
import java.io.File

/** ⭐ The music models' families, as Models lists them ([com.abrah.nightmare.ui.familyCounts]). An import belongs to its [MusicImports.Kind]'s. */
enum class MusicFamily(val label: String) { ACE_STEP("ACE-Step"), ACE_MUSIC("ACE-Music"), YUE("YuE") }

/**
 * ⭐⭐ ACE-Step 1.5 turbo's weights (ACE Studio and StepFun, MIT), as Serveurperso's GGUFs at a pinned commit: the 2B DiT
 * at Q8_0 (K-quants would run on the CPU here, `docs/MUSIC.md` §3), Qwen3-Embedding-0.6B Q8_0 as the text encoder and
 * the BF16 VAE, and the 0.6B planner LM at Q8_0 ([PLANNER]), which a song with words needs
 * ([MusicAudio.needsPlanner]). 4.38 GB. The engines tell them apart by their GGUF metadata, so the names are only
 * what they are told to load.
 */
object MusicModel {

    const val ID = "acestep15_turbo"
    const val LABEL = "ACE-Step 1.5"

    private const val BASE =
        "https://huggingface.co/Serveurperso/ACE-Step-1.5-GGUF/resolve/666ac70204440867d8c01ba4b119cc79c95b370a/"

    /** The DiT the request names (`synth_model`). */
    const val DIT = "acestep-v15-turbo-Q8_0.gguf"

    /** The planner LM the request names (`lm_model`): sha256 bdaf9e29..., as Hugging Face lists it at the pin. */
    const val PLANNER = "acestep-5Hz-lm-0.6B-Q8_0.gguf"

    internal val FILES = ModelFiles(
        ID, BASE,
        listOf(
            DIT to 2_549_528_000L,
            "Qwen3-Embedding-0.6B-Q8_0.gguf" to 784_144_960L,
            "vae-BF16.gguf" to 337_420_928L,
            PLANNER to 709_846_656L,
        ),
    )

    val bytes: Long get() = FILES.bytes

    /**
     * ⭐ ACE-Step 1.5 XL turbo (testers, Saved #8745): the larger DiT, an ADD-ON beside [FILES] in the same folder (the
     * text encoder, VAE and planner are shared). Q8_0, since K-quants run on the CPU here; 5.3 GB.
     */
    const val XL_DIT = "acestep-v15-xl-turbo-Q8_0.gguf"
    const val XL_LABEL = "ACE-Step 1.5 XL"
    internal val XL_FILES = ModelFiles(ID, BASE, listOf(XL_DIT to 5_305_828_736L))

    /**
     * ⚠ Pure: whether XL can run on this chip: not where [npuWrong] moved music to the CPU (5.3 GB there is not measured).
     * Its 4.4 GB DiT is larger than a v75's or a v73's NPU address space and aborted there (GitHub #185) until engine patch 011
     * mapped the weights in turns (`docs/MUSIC.md` §12: the S25 held to 3.0 and to 1.9 GB makes the same song). An
     * unknown chip is offered it, as every flow is ([com.abrah.nightmare.DeviceProbe.Caps.known]). Its RAM: [XL_RAM].
     */
    fun xlRuns(arch: Int, known: Boolean, noFp16Hmx: Boolean = false): Boolean = !known || !npuWrong(arch, noFp16Hmx)

    /** ⭐ What an XL song takes of the phone's free RAM: 4.2 to 4.4 GiB in six guarded S25 runs (`docs/MUSIC.md` §12). */
    const val XL_RAM = 4_600_000_000L

    /**
     * ⚠ Pure: whether XL's launch checks [XL_RAM]: on every chip below v79; a v79 and newer run as before. ⚠ Audit A11-7: it
     * began at v73, so an 8 Gen 1, which runs all of XL on the CPU, was the one phone that loaded 5.3 GB unasked.
     */
    fun xlChecksRam(arch: Int): Boolean = arch < 79

    /**
     * ⚠ Pure: the same, keyed on where XL runs too ([MusicNode.chipDevice]): a phone that runs it on the CPU is checked
     * whatever its arch. ⚠ Review chip-gates-3: an 8 Elite Gen 6 (v85, no music skel) and an unknown chip ran all 5.3 GB of
     * XL on the CPU with no check, the A11-7 case again.
     */
    fun xlChecksRam(arch: Int, device: String): Boolean = device == "CPU" || xlChecksRam(arch)

    /** ⭐ What a Flash song takes: its parts loaded one after another still reach 3.8 GB with the NPU's buffers (S25, `docs/MUSIC.md` §10). */
    const val FLASH_RAM = 3_800_000_000L

    /**
     * ⚠ Pure: the free RAM under which a song's launch unloads the picture model first: what its model takes plus the
     * [com.abrah.nightmare.DitMemoryPlan.FLOOR] every other launch keeps. ⚠ Review memory-plans-5: XL on v79 unloaded only
     * under 4 GiB and Flash under 5 GiB, so with 5 GB free a loaded picture model stayed and XL (4.2 GB) left under 1 GB.
     */
    fun unloadBelow(need: Long): Long = need + com.abrah.nightmare.DitMemoryPlan.FLOOR

    /**
     * ⚠ Pure: YuE2's RAM: its LM half (2.3 GB of the shipped 3.8 GB file, so an import by its own size), 0.6 GB beside it and
     * the cache for THIS song ([MusicAudio.yueCacheBytes]). The same runs took 2.6 to 2.8 GB beside the cache.
     */
    fun yueRam(modelBytes: Long, cacheBytes: Long): Long =
        600_000_000L + (2_300_000_000.0 * modelBytes / 3_810_232_064L).toLong() + cacheBytes

    /**
     * ⭐ What YuE2's check keeps free: 1 GB, not XL's 2. It took its whole 2.8 GB cache for every song before (5.7 GB in all), so
     * with 1 GB no length asks for more than that did (3 min: 5.5 GB), and only a phone that could not hold a song is refused.
     */
    const val YUE_FLOOR = 1_000_000_000L

    /**
     * ⚠ Pure: null when a model taking [need] bytes leaves [floor] of [avail] free, else the
     * one line that says what to do. Without it Android closed the app in the middle of a song. 0 is an unread [avail]: let it run.
     */
    fun ramRefusal(label: String, need: Long, avail: Long, floor: Long = com.abrah.nightmare.DitMemoryPlan.FLOOR): String? {
        val total = need + floor
        if (avail <= 0L || avail >= total) return null
        fun gb(b: Long) = String.format(java.util.Locale.ROOT, "%.1f", b / 1e9)
        return "$label needs ${gb(total)} GB of free memory and this phone has ${gb(avail)} GB now: close other apps and run it again"
    }

    /**
     * ⚠⚠ Pure: an NPU the music engines would run on and get wrong. [noFp16Hmx] is
     * [com.abrah.nightmare.DeviceProbe.Caps.musicNpuWrong]: the chips without fp16 ([com.abrah.nightmare.DeviceProbe.NO_FP16_SOCS]; the 8s Gen 3's and 8s Gen 4's HMX returns zeros), and any
     * phone where the picture engine's self-test or the music engine's own failed. On fp16 a song there comes out as loud noise, since it is
     * raised to full level at the end (`docs/MUSIC.md` §12). ACE-Step 1.5 and YuE2 have an INT8 route for them ([MusicNode.Route.INT8]); YuE2's
     * covers, XL and Flash have none.
     */
    fun npuWrong(arch: Int, noFp16Hmx: Boolean): Boolean = noFp16Hmx && arch in 73..81

    /**
     * ⚠ Pure: whether YuE2 is offered: where [npuWrong] only on the INT8 route ([int8] is [com.abrah.nightmare.DeviceProbe.Caps.musicInt8]).
     * ⚠ Never wholly on such a phone's CPU, as ACE-Step is: a 10 s song took an S25 176 s at 8 steps, 106 s of them the sound's, and the
     * app asks for 32 (2026-12-27).
     */
    fun yueRuns(arch: Int, noFp16Hmx: Boolean, int8: Boolean = false): Boolean = !npuWrong(arch, noFp16Hmx) || int8

    /** ⚠ Pure: whether YuE2's covers are offered: never where [npuWrong], since `yue-transcribe` has no INT8 kernels. */
    fun coversRun(arch: Int, noFp16Hmx: Boolean): Boolean = !npuWrong(arch, noFp16Hmx)

    /** What XL still needs: the shared files too when the base set is missing. */
    fun xlBytesNeeded(context: Context): Long = XL_FILES.bytes + if (isInstalled(context)) 0L else bytes

    fun isXlInstalled(context: Context): Boolean = isInstalled(context) && XL_FILES.isInstalled(context)

    fun xlOnDisk(context: Context): Long = XL_FILES.file(context, XL_DIT).length()

    /**
     * ⭐ downloads-5: XL's card says "Incomplete" when its DiT's bytes are here (a stopped download's `.part` / `.mt`, or the
     * whole file without the shared base) and XL is not installed. The base's own leftovers are the base card's.
     */
    fun isXlPartial(context: Context): Boolean = ModelFiles.incomplete(isXlInstalled(context), XL_FILES.leftBytes(context))

    fun installXl(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) {
        MusicEngine.withEngine(context, MusicEngine.music, FILES.bytes, onProgress, isCancelled) { FILES.install(context, LABEL, it, isCancelled) }
        XL_FILES.install(context, XL_LABEL, onProgress, isCancelled)
    }

    /**
     * ⭐ YuE2 3B (M-A-P, weights CC BY-NC 4.0, the GitHub build only), as Serveurperso's GGUFs at a pinned commit: the
     * 3.6B AR+NAR backbone at Q8_0 and the VAE (F32 only, its weights are the audio). Its own folder; run by
     * yue2.cpp's `yue-synth` ([MusicEngine.YUE]). 4.3 GB.
     */
    const val YUE_LABEL = "YuE2 3B"
    const val YUE_LM = "YuE2-3B-Q8_0.gguf"
    const val YUE_VAE = "YuE2-Vae-F32.gguf"
    internal val YUE_FILES = ModelFiles(
        "yue2",
        "https://huggingface.co/Serveurperso/YuE2-GGUF/resolve/e630f2b8f6aedf8254c3186438633c1b5eeaf80a/",
        listOf(YUE_LM to 3_810_232_064L, YUE_VAE to 530_497_344L),
    )

    fun isYueInstalled(context: Context): Boolean = YUE_FILES.isInstalled(context)

    /**
     * ⭐ Review music-4: all an imported YuE2 reads of the shipped set, its VAE (the import is the backbone, `--model`).
     * It asked for the whole 4.3 GB, 3.8 GB of it never read. The same folder and pinned file as [YUE_FILES], so a later
     * YuE2 3B download skips it ([ModelFiles.install] keeps a file at its size).
     */
    const val YUE_VAE_LABEL = "YuE2 VAE"
    internal val YUE_VAE_FILES = ModelFiles(YUE_FILES.dirName, YUE_FILES.base, YUE_FILES.files.filter { it.first == YUE_VAE })

    fun isYueVaeInstalled(context: Context): Boolean = YUE_VAE_FILES.isInstalled(context)

    fun installYueVae(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        MusicEngine.withEngine(context, MusicEngine.music, YUE_VAE_FILES.bytes, onProgress, isCancelled) { YUE_VAE_FILES.install(context, YUE_VAE_LABEL, it, isCancelled) }

    /**
     * ⭐ P4, YuE2 covers: the SheetSage2 transcriber (m-a-p, CC BY-NC 4.0) and the MERT-v2 audio encoder it runs on, at
     * the same pinned commit, in YuE2's own folder: `yue-transcribe` finds MERT BESIDE the transcriber. 1.0 GB.
     */
    const val COVER_LABEL = "YuE2 covers"
    const val COVER_TRANSCRIBER = "SheetSage2-Q8_0.gguf"
    internal val COVER_FILES = ModelFiles(
        "yue2",
        "https://huggingface.co/Serveurperso/YuE2-GGUF/resolve/e630f2b8f6aedf8254c3186438633c1b5eeaf80a/",
        listOf(COVER_TRANSCRIBER to 105_629_856L, "MERT-v2-FullSong-Q8_0.gguf" to 902_283_712L),
    )

    fun isCoverInstalled(context: Context): Boolean = COVER_FILES.isInstalled(context)

    fun coverOnDisk(context: Context): Long = COVER_FILES.files.sumOf { (p, _) -> COVER_FILES.file(context, p).length() }

    fun installCover(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        MusicEngine.withEngine(context, MusicEngine.music, COVER_FILES.bytes, onProgress, isCancelled) { COVER_FILES.install(context, COVER_LABEL, it, isCancelled) }

    /** ⚠ downloads-5: [ModelInstaller.discard], as [deleteYue]: a plain delete left a stopped download's `.part` / `.mt` beside it. */
    fun deleteCover(context: Context) {
        COVER_FILES.files.forEach { (p, _) -> ModelInstaller.discard(COVER_FILES.file(context, p)) }
    }

    /**
     * ⭐ ACE-Music V1 Flash (TimeDomain, the ACE Music v1 Flash Community License: commercial use under USD 500k a year,
     * the "ACE Music" link to acemusic.ai where music is made, users bound to its Acceptable Use Policy), as audio.cpp's
     * single-file Q4_0 GGUF (the LM, loop, both text towers, DiT, decoder and tokenizers in one), at a pinned commit.
     * Its own folder; run by [MusicEngine.FLASH]. 4.89 GB, sha256 6c29a9a2... as Hugging Face lists it.
     */
    const val FLASH_LABEL = "ACE-Music V1 Flash"
    const val FLASH_FILE = "ace-music-v1-flash-q4_0.gguf"
    internal val FLASH_FILES = ModelFiles(
        "ace-music-flash",
        "https://huggingface.co/audio-cpp/ACE-Music-V1-Flash-GGUF/resolve/b31947a2f4ed738e25ec3f6afc50578bbbfb1cf8/",
        listOf(FLASH_FILE to 4_889_678_528L),
    )

    /** ⭐ Where the licence's "ACE Music" link points (its §3, on the screen where music is made). */
    const val FLASH_ATTRIBUTION_URL = "https://acemusic.ai"

    /** ⭐ The licence and its Acceptable Use Policy, which a user accepts by downloading the model (its §5.2). */
    const val FLASH_LICENSE_URL =
        "https://huggingface.co/audio-cpp/ACE-Music-V1-Flash-GGUF/blob/b31947a2f4ed738e25ec3f6afc50578bbbfb1cf8/LICENSE"

    /** ⭐ The 8 Gen 3's v75: from here on by arch, below it the 8 Gen 2 alone and by name (`docs/MUSIC.md` §10). */
    const val FLASH_MIN_ARCH = 75

    /**
     * ⚠⚠ Pure: whether Flash may run on this chip. Only an NPU it is built and checked for, and NEVER on the CPU: its
     * DiT on the S25's CPU rebooted the phone twice (`docs/MUSIC.md` §10). So, unlike XL, an unknown chip is refused
     * too: there its music would run on the CPU ([MusicNode.deviceFor]).
     * ⭐ On v73 the 8 Gen 2 alone ([gen2] is [com.abrah.nightmare.DeviceProbe.Caps.gen2]): not the 7+ Gen 3, whose fp16 nobody has seen right yet.
     */
    fun flashRuns(arch: Int, known: Boolean, noFp16Hmx: Boolean = false, gen2: Boolean = false): Boolean =
        known && (arch in FLASH_MIN_ARCH..81 || arch == 73 && gen2) && !npuWrong(arch, noFp16Hmx)

    /** ⚠ Pure: whether Flash's launch checks [FLASH_RAM] first, as XL's does ([xlChecksRam]): on the chips below v79, where no real phone has run it yet. */
    fun flashChecksRam(arch: Int): Boolean = arch < 79

    /** ⚠ Pure: whether Flash's card says it is experimental: run on an S25 held to that chip, never on a real one. */
    fun flashExperimental(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
        caps.arch < 79 && flashRuns(caps.arch, caps.known, caps.musicNpuWrong, caps.gen2)

    fun isFlashInstalled(context: Context): Boolean = FLASH_FILES.isInstalled(context)

    fun flashFile(context: Context): File = FLASH_FILES.file(context, FLASH_FILE)

    fun flashOnDisk(context: Context): Long = FLASH_FILES.bytesOnDisk(context)

    fun installFlash(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        MusicEngine.withEngine(context, MusicEngine.FLASH_PACK, FLASH_FILES.bytes, onProgress, isCancelled) { FLASH_FILES.install(context, FLASH_LABEL, it, isCancelled) }

    fun deleteFlash(context: Context) {
        FLASH_FILES.dir(context).deleteRecursively()
    }

    /** ⚠ Audit V2-1: YuE2's own two files. The folder holds the covers' as well ([COVER_FILES]), a card and a Delete of their own. */
    fun yueOnDisk(context: Context): Long = YUE_FILES.files.sumOf { (p, _) -> YUE_FILES.file(context, p).length() }

    fun yueFile(context: Context, name: String): File = YUE_FILES.file(context, name)

    fun installYue(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        MusicEngine.withEngine(context, MusicEngine.music, YUE_FILES.bytes, onProgress, isCancelled) { YUE_FILES.install(context, YUE_LABEL, it, isCancelled) }

    /** ⚠ Audit V2-1: never the folder: it took the covers' 1.0 GB with it, and their card went on saying Installed. */
    fun deleteYue(context: Context) {
        YUE_FILES.files.forEach { (p, _) -> ModelInstaller.discard(YUE_FILES.file(context, p)) }
        YUE_FILES.dir(context).let { d -> if (d.list().isNullOrEmpty()) d.delete() }
    }

    /** ⚠ downloads-5: [ModelInstaller.discard], as [deleteYue]: a plain delete left a stopped download's `.part` / `.mt` beside it. */
    fun deleteXl(context: Context) {
        ModelInstaller.discard(XL_FILES.file(context, XL_DIT))
    }

    fun dir(context: Context): File = FILES.dir(context)

    fun isInstalled(context: Context): Boolean = FILES.isInstalled(context)

    /** ⚠ These files only: XL lives in the same folder with a card of its own. */
    fun bytesOnDisk(context: Context): Long = FILES.files.sumOf { (p, _) -> FILES.file(context, p).length() }

    fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        MusicEngine.withEngine(context, MusicEngine.music, FILES.bytes, onProgress, isCancelled) { FILES.install(context, LABEL, it, isCancelled) }

    /**
     * ⚠ ACE-Step's own files, a stopped download's included, never the folder: XL (5.3 GB) is in it, and the question before
     * this names only what the base frees. XL's card then says Incomplete and has its own Delete.
     */
    fun delete(context: Context) {
        FILES.files.forEach { (p, _) -> ModelInstaller.discard(FILES.file(context, p)) }
        dir(context).let { d -> if (d.list().isNullOrEmpty()) d.delete() }
    }
}
