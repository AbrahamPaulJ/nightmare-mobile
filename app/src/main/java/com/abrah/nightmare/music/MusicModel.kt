package com.abrah.nightmare.music

import android.content.Context
import com.abrah.nightmare.ModelFiles
import com.abrah.nightmare.ModelInstaller
import java.io.File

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
     * ⚠ Pure: whether XL can run on this chip. GitHub #185 (Poco F7 Pro, SM8650, v75, 11.6 GB): its DiT is 4.4 GB
     * in buffers of at most 1 GiB, and `ace-synth` aborted on one of them (`HTP0 buffer mapping failed ... possibly out of
     * IOVA space`) at 10 s and 30 s alike: a v75 NPU has about 3.1 GB of address space for a process, a v73 less, and the engine
     * never lets a buffer go (`docs/MUSIC.md` §12). Measured on v75 only; v73 maps less, so it is refused too. An unknown chip is offered it, as every flow
     * is ([com.abrah.nightmare.DeviceProbe.Caps.known]); a chip below v73, whose music runs on the CPU, never maps it.
     * ⚠ Nor where [npuWrong] moved music to the CPU: 5.3 GB there is no way round the block.
     */
    fun xlRuns(arch: Int, known: Boolean, noFp16Hmx: Boolean = false): Boolean =
        !known || (arch !in 73 until XL_MIN_ARCH && !npuWrong(arch, noFp16Hmx))

    /**
     * ⚠⚠ Pure: an NPU the music engines would run on and get wrong. [noFp16Hmx] is the picture engine's own test
     * ([com.abrah.nightmare.DeviceProbe.Caps.ditNoHmx]): the 8s Gen 3 and 8s Gen 4, whose fp16 HMX returns zeros, and any
     * phone whose self-test failed. These engines run every matmul there, with no self-test and no INT8 route, and they
     * raise a song to full level at the end, so it would come out as loud noise (`docs/MUSIC.md` §12).
     */
    fun npuWrong(arch: Int, noFp16Hmx: Boolean): Boolean = noFp16Hmx && arch in 73..81

    /**
     * ⚠ Pure: whether YuE2 and its covers are offered: not where [npuWrong]. Their 3.8 GB model on a phone's CPU is not
     * measured; ACE-Step's is, so that one moves to the CPU instead ([MusicNode.deviceFor]).
     */
    fun yueRuns(arch: Int, noFp16Hmx: Boolean): Boolean = !npuWrong(arch, noFp16Hmx)

    /** ⭐ The 8 Elite's v79: the lowest NPU XL has run on (the S25). */
    const val XL_MIN_ARCH = 79

    /** What XL still needs: the shared files too when the base set is missing. */
    fun xlBytesNeeded(context: Context): Long = XL_FILES.bytes + if (isInstalled(context)) 0L else bytes

    fun isXlInstalled(context: Context): Boolean = isInstalled(context) && XL_FILES.isInstalled(context)

    fun xlOnDisk(context: Context): Long = XL_FILES.file(context, XL_DIT).length()

    fun installXl(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) {
        FILES.install(context, LABEL, onProgress, isCancelled)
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
        COVER_FILES.install(context, COVER_LABEL, onProgress, isCancelled)

    fun deleteCover(context: Context) {
        COVER_FILES.files.forEach { (p, _) -> COVER_FILES.file(context, p).delete() }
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

    /** ⭐ The 8 Elite's v79: the NPU Flash's DiT has run on (`docs/MUSIC.md` §10). */
    const val FLASH_MIN_ARCH = 79

    /**
     * ⚠⚠ Pure: whether Flash may run on this chip. Only an NPU it is built and checked for, and NEVER on the CPU: its
     * DiT on the S25's CPU rebooted the phone twice (`docs/MUSIC.md` §10). So, unlike XL, an unknown chip is refused
     * too: there its music would run on the CPU ([MusicNode.deviceFor]).
     */
    fun flashRuns(arch: Int, known: Boolean, noFp16Hmx: Boolean = false): Boolean =
        known && arch in FLASH_MIN_ARCH..81 && !npuWrong(arch, noFp16Hmx)

    fun isFlashInstalled(context: Context): Boolean = FLASH_FILES.isInstalled(context)

    fun flashFile(context: Context): File = FLASH_FILES.file(context, FLASH_FILE)

    fun flashOnDisk(context: Context): Long = FLASH_FILES.bytesOnDisk(context)

    fun installFlash(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        FLASH_FILES.install(context, FLASH_LABEL, onProgress, isCancelled)

    fun deleteFlash(context: Context) {
        FLASH_FILES.dir(context).deleteRecursively()
    }

    fun yueOnDisk(context: Context): Long = YUE_FILES.bytesOnDisk(context)

    fun yueFile(context: Context, name: String): File = YUE_FILES.file(context, name)

    fun installYue(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        YUE_FILES.install(context, YUE_LABEL, onProgress, isCancelled)

    fun deleteYue(context: Context) {
        YUE_FILES.dir(context).deleteRecursively()
    }

    fun deleteXl(context: Context) {
        XL_FILES.file(context, XL_DIT).delete()
    }

    fun dir(context: Context): File = FILES.dir(context)

    fun isInstalled(context: Context): Boolean = FILES.isInstalled(context)

    fun bytesOnDisk(context: Context): Long = FILES.files.sumOf { (p, _) -> FILES.file(context, p).length() }

    fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) =
        FILES.install(context, LABEL, onProgress, isCancelled)

    fun delete(context: Context) {
        dir(context).deleteRecursively()
    }
}
