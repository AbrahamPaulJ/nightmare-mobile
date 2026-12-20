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

    /** ⭐ YuE2's whole pipeline (yue2.cpp, CI branch `yue-ci` run 49103040318); it shares the ACE skels (same ggml). */
    const val YUE = "yue-synth"

    /** ⭐ P4: a recording into its score (SheetSage2 on MERT-v2), which a YuE2 cover sings ([MusicModel.COVER_FILES]). */
    const val TRANSCRIBE = "yue-transcribe"

    /**
     * ⭐ The CI run the files come from (private branch `ace-ci`: acestep.cpp `973517b` + ggml-hexagon, patches 001-010);
     * the version stamp. 004: SIN on the NPU, so the VAE's snake stays there (3 min: 159 s to 129 s on the S25). 005:
     * `ACE_MLP_SCALE` ([MusicNode]), the fp16 guard that lets the CondEncoder run on HTP0 (`docs/MUSIC.md` §8). 006:
     * `ACE_PREVIEW_PCM`, each VAE tile's audio for the live preview ([MusicPreview]). 007: a LoRA merged on the CPU (on
     * HTP0 the merge asserted, `docs/MUSIC.md` §9). 008: the VAE's transposed convs as convs the NPU has. 009: the NPU's
     * 8-bit matmul scales its inputs in f32, which lets the planner run there (YuE2 uses the same skels). 010: no MLP
     * scale on the planner's single steps. `yue-synth` and `yue-transcribe` (covers) from `yue-ci` run
     * 50606529801 (patch 002 `YUE_PREVIEW_PCM`, 003 the LoRA merge on the CPU, 004 a slip of the beat costs its beat and not the
     * cover, TG-056: `yue-transcribe` alone, the rest is byte for byte run 49103040318's).
     */
    const val BUILD = "ace-ci-50301378137"

    /**
     * Every file, its exact size and sha256 as CI built it (`tools/stage_music_engine.py` checks them when staging).
     * ⭐ In the APK the executables are STRIPPED (packaging strips every `lib*.so` but the skels: 28 MB to ~2.5 MB each),
     * so on the phone they are checked for presence only; the APK's signature vouches for them. The Hexagon skels ship
     * byte for byte (`keepDebugSymbols`), so their sizes hold on the phone.
     */
    internal val FILES: List<Triple<String, Long, String>> = listOf(
        Triple(MAIN, 28_218_952L, "823b2f92d83099a29778f7b8cb57ff7ea2132ef780820d115a40feac1d8f3708"),
        Triple(LM, 27_330_384L, "5b3ca4267bd636df4a8b6e1241de987ba0dd6d133745be22732d229b2ec35283"),
        Triple(YUE, 27_135_776L, "78e1c94a606c12b5fb05459b9d2dc763f26a401f5a118b526e243499a2fa410d"),
        Triple(TRANSCRIBE, 25_527_696L, "54dc1888ea30bde700cf5da0e4c816e806ad8335e499a68dd631e50a7754d15d"),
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
