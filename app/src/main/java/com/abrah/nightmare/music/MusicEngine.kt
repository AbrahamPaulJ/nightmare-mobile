package com.abrah.nightmare.music

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ The music engine: acestep.cpp's `ace-synth` (ACE-Step 1.5, MIT) on upstream ggml-hexagon, the text encoder, DiT and
 * VAE all on HTP0 (`docs/MUSIC.md` §0b: 30 s in 37 s, 3 min in 2 min 26 s on the S25). Built by the private CI branch
 * `ace-ci` (patches 001 and 002) and BUNDLED in the app (both builds; the GitHub one since 2026-12-09, the owner: "bundle now, download later"):
 * `tools/stage_music_engine.py` checks every file against [FILES] and stages it into jniLibs as [jniName].
 *
 * ⚠ The executable runs from `nativeLibraryDir` (the one place an app may exec from); only the Hexagon skels are
 * linked under their real names into [dir], which `ADSP_LIBRARY_PATH` points at, as the VLM engine's are
 * (`libggml-htp-v79.so` is also the DiT engine's and the VLM's name, so each engine keeps its own folder).
 */
object MusicEngine {

    private const val TAG = "MusicEngine"
    const val MAIN = "ace-synth"

    /** ⭐ The planner LM's executable: lyrics and caption into audio codes, which [MAIN] renders from. */
    const val LM = "ace-lm"

    /** ⭐ YuE2's whole pipeline (yue2.cpp, CI branch `yue-ci`, run in [BUILD]); it shares the ACE skels (same ggml). */
    const val YUE = "yue-synth"

    /** ⭐ P4: a recording into its score (SheetSage2 on MERT-v2), which a YuE2 cover sings ([MusicModel.COVER_FILES]). */
    const val TRANSCRIBE = "yue-transcribe"

    /**
     * ⭐ The CI run the files come from (private branch `ace-ci`: acestep.cpp `973517b` + ggml-hexagon, patches 001-011);
     * the version stamp. 004: SIN on the NPU, so the VAE's snake stays there (3 min: 159 s to 129 s on the S25). 005:
     * `ACE_MLP_SCALE` ([MusicNode]), the fp16 guard that lets the CondEncoder run on HTP0 (`docs/MUSIC.md` §8). 006:
     * `ACE_PREVIEW_PCM`, each VAE tile's audio for the live preview ([MusicPreview]). 007: a LoRA merged on the CPU (on
     * HTP0 the merge asserted, `docs/MUSIC.md` §9). 008: the VAE's transposed convs as convs the NPU has. 009: the NPU's
     * 8-bit matmul scales its inputs in f32, which lets the planner run there (YuE2 uses the same skels). 010: no MLP
     * scale on the planner's single steps. 011: weights larger than the NPU's address space are mapped in turns (XL and YuE2 on
     * v75 and v73, `docs/MUSIC.md` §12); host code only, the skels are byte for byte run 50301378137's. `yue-synth` and `yue-transcribe` (covers) from `yue-ci` run
     * 50933671537 (005 is ace's 011; patch 002 `YUE_PREVIEW_PCM`, 003 the LoRA merge on the CPU, 004 a slip of the beat costs its beat and not the
     * cover, TG-056).
     */
    const val BUILD = "ace-ci-50933671026"

    /**
     * Every file, its exact size and sha256 as CI built it (`tools/stage_music_engine.py` checks them when staging).
     * ⭐ In the APK the executables are STRIPPED (packaging strips every `lib*.so` but the skels: 28 MB to ~2.5 MB each),
     * so on the phone they are checked for presence only; the APK's signature vouches for them. The Hexagon skels ship
     * byte for byte (`keepDebugSymbols`), so their sizes hold on the phone.
     */
    internal val FILES: List<Triple<String, Long, String>> = listOf(
        Triple(MAIN, 28_263_296L, "34671dc146d34cd6e3120897b7063d4f56bad945a5496fe5d2a4ddecac890f33"),
        Triple(LM, 27_374_872L, "f4bd664abedbc851d0c0160c742c259f81d5a4adecf5fff6d6d33f4f3c70616e"),
        Triple(YUE, 27_180_280L, "fa3921a6ba85a9863032f0a356e59751b07b61298b1e6232ad762322bdfa3b8d"),
        Triple(TRANSCRIBE, 25_571_968L, "934ab288fa3a3f850a896f518d154b6f3f4c3ccc4901f88b3e280ae1023c96d2"),
        Triple("libggml-htp-v73.so", 966_248L, "e32c9f3998972f44ce4ecd48a024e732bf3cc1ceb2511378feac5517fbd9af80"),
        Triple("libggml-htp-v75.so", 966_248L, "a6d22446c95b6c9f19e927bf50fa7843164cc876c159066cab9b60ea3f7311b9"),
        Triple("libggml-htp-v79.so", 986_824L, "8b5c2de602eed54436e0d1ec020084e2ed64541e2e6bb688d566e426d7c66a0b"),
        Triple("libggml-htp-v81.so", 999_144L, "fa2def334fbb99164ea4f8bbcae61d7f771a410a57360c05928fa0312a21e47e"),
    )

    /**
     * ⭐ ACE-Music V1 Flash's engine ([MusicModel.FLASH_FILE]): audio.cpp's CLI (ShugoAI, Apache-2.0), the `ace_music`
     * family only, from the public CI branch `flash-ci` with its patches 001 to 009: each module on its own device with the
     * CPU fallback capped (001), the DiT, the decoder and the LM's layers on the NPU (002, 004, 005, 007 to 009), one module
     * loaded at a time (003).
     * ⚠ Its own ggml, so its own Hexagon skels in its own folder ([flashDir]), and the NDK's `libomp.so`, which the CLI
     * loads by that name. `docs/MUSIC.md` §10.
     */
    const val FLASH = "flash-cli"

    /** ⭐ The CI run Flash's files come from: the version stamp of [flashDir]. */
    const val FLASH_BUILD = "flash-ci-50326710147"

    /** Flash's files, as [FILES]: sizes and sha256 as CI built them; the skels and `libomp.so` ship byte for byte. */
    internal val FLASH_FILES: List<Triple<String, Long, String>> = listOf(
        Triple(FLASH, 5_604_624L, "eea04622ae051c4fe5bc50666eb286a6499afc8d8b8197e6d49c015870b234ff"),
        Triple("libomp.so", 1_234_864L, "b0b507bb9e89360304272ba335d5fb2f6661f88842c2b3c749474cb7b8acda76"),
        Triple("libggml-htp-v73.so", 399_816L, "0f77bc78ae61aaa80ba389e6adde82fa0653b8bc8de052193469c1ff1e30e1a6"),
        Triple("libggml-htp-v75.so", 354_440L, "3dbd76012158a9faf3acdb99a63025d17ae625c6af640f6419eb845e179332ad"),
        Triple("libggml-htp-v79.so", 366_696L, "cdf78b43203cb233d8179b8656682f91753bd049dbb6056f37dda0e3b696d158"),
        Triple("libggml-htp-v81.so", 366_696L, "f96ea1862e7d3b15c60d9b79678f041de31f67b6482cefab494546092442402a"),
    )

    /** ⚠ Pure: a Flash file's name in jniLibs (`flash-cli` is `libflash_cli.so`, `libomp.so` `libflash_omp.so`). */
    fun flashJniName(name: String): String =
        if (name == FLASH) "libflash_cli.so" else "libflash_" + name.removePrefix("lib")

    /** ⚠ Pure: a file's name in jniLibs: unique and `lib*.so` (`ace-synth` is `libace_synth.so`, `ace-lm` `libace_lm.so`). */
    fun jniName(name: String): String = when {
        name.startsWith("ace-") -> "libace_" + name.removePrefix("ace-") + ".so"
        name.startsWith("yue-") -> "libyue_" + name.removePrefix("yue-") + ".so"
        else -> "libace_" + name.removePrefix("lib")
    }

    /** The executables, run from `nativeLibraryDir`; every other file is a skel linked into [dir]. */
    private val EXES = FILES.filter { !it.first.startsWith("lib") }
    private val SKELS = FILES.filter { it.first.startsWith("lib") }

    /** ⭐ Both builds carry it. */
    val inThisBuild: Boolean get() = true

    fun dir(context: Context): File = File(context.filesDir, "music-engine")

    fun exe(context: Context, name: String = MAIN): File = File(
        context.applicationInfo.nativeLibraryDir, if (name == FLASH) flashJniName(name) else jniName(name),
    )

    /** ⭐ Flash's folder: its skels and `libomp.so` under their real names (`ADSP_LIBRARY_PATH`, `LD_LIBRARY_PATH`). */
    fun flashDir(context: Context): File = File(context.filesDir, "flash-engine")

    private fun flashStamp(context: Context) = File(flashDir(context), ".flash-engine")

    private fun flashPresent(context: Context): Boolean =
        exe(context, FLASH).length() > 0 &&
            FLASH_FILES.filter { it.first != FLASH }.all { (n, size, _) -> File(flashDir(context), n).length() == size } &&
            runCatching { flashStamp(context).readText().trim() }.getOrNull() == FLASH_BUILD

    /** ⭐ As [isInstalled], for Flash's engine: its links laid again when missing or dangling. */
    fun isFlashInstalled(context: Context): Boolean {
        if (flashPresent(context)) return true
        runCatching { installFlash(context) }.onFailure { Log.w(TAG, "flash link failed: ${it.message}") }
        return flashPresent(context)
    }

    /** Flash's skels and `libomp.so` linked into [flashDir]. ⚠ Blocking, and never a download. */
    fun installFlash(context: Context) = synchronized(lock) {
        if (flashPresent(context)) return@synchronized
        if (exe(context, FLASH).length() <= 0) throw IOException("this build is missing its bundled ${flashJniName(FLASH)}")
        val dir = flashDir(context).apply { mkdirs() }
        for ((name, size, _) in FLASH_FILES.filter { it.first != FLASH }) {
            val dst = File(dir, name)
            link(File(context.applicationInfo.nativeLibraryDir, flashJniName(name)), dst)
            if (dst.length() != size) throw IOException("$name: bundled ${dst.length()} bytes, expected $size")
        }
        flashStamp(context).writeText(FLASH_BUILD)
    }

    private fun stamp(context: Context) = File(dir(context), ".music-engine")

    private fun present(context: Context): Boolean =
        EXES.all { (n, _, _) -> exe(context, n).length() > 0 } &&
            SKELS.all { (n, size, _) -> File(dir(context), n).length() == size } &&
            runCatching { stamp(context).readText().trim() }.getOrNull() == BUILD

    /** ⭐ A missing or dangling link (an app update moves `nativeLibraryDir`) is laid again here. */
    fun isInstalled(context: Context): Boolean {
        if (!inThisBuild) return false
        if (present(context)) return true
        runCatching { install(context) }.onFailure { Log.w(TAG, "link failed: ${it.message}") }
        return present(context)
    }

    private val lock = Any()

    /** The skels linked into [dir]. ⚠ Blocking, and never a download. */
    fun install(context: Context) = synchronized(lock) {
        if (!inThisBuild) throw IOException("Music is not in this build")
        if (present(context)) return@synchronized
        for ((n, _, _) in EXES) {
            val exe = exe(context, n)
            if (exe.length() <= 0) throw IOException("this build is missing its bundled ${exe.name}")
        }
        val dir = dir(context).apply { mkdirs() }
        for ((name, size, _) in SKELS) {
            val dst = File(dir, name)
            link(File(context.applicationInfo.nativeLibraryDir, jniName(name)), dst)
            if (dst.length() != size) throw IOException("$name: bundled ${dst.length()} bytes, expected $size")
        }
        stamp(context).writeText(BUILD)
    }

    /** ⭐ [dst] becomes a link to the bundled [src] (the skels keep their real names for `ADSP_LIBRARY_PATH`). */
    private fun link(src: File, dst: File) {
        if (!src.isFile) throw IOException("this build is missing its bundled ${src.name} (stage it: tools/stage_music_engine.py)")
        dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, dst.name + ".link")
        tmp.delete()
        try {
            android.system.Os.symlink(src.absolutePath, tmp.absolutePath)
        } catch (e: android.system.ErrnoException) {
            throw IOException("cannot link ${dst.name}: ${e.message}", e)
        }
        if (!tmp.renameTo(dst)) {
            tmp.delete()
            throw IOException("cannot place ${dst.name}")
        }
    }
}
