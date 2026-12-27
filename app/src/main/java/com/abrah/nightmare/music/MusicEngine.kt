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

    /** ⭐ YuE2's whole pipeline (yue2.cpp, run [YUE_BUILD]); it shares the ACE skels (same ggml). */
    const val YUE = "yue-synth"

    /** ⭐ P4: a recording into its score (SheetSage2 on MERT-v2), which a YuE2 cover sings ([MusicModel.COVER_FILES]). */
    const val TRANSCRIBE = "yue-transcribe"

    /**
     * ⭐ The CI run the files come from (private branch `ace-ci`: acestep.cpp `973517b` + ggml-hexagon, patches 001-015);
     * the version stamp. 004: SIN on the NPU, so the VAE's snake stays there (3 min: 159 s to 129 s on the S25). 005:
     * `ACE_MLP_SCALE` ([MusicNode]), the fp16 guard that lets the CondEncoder run on HTP0 (`docs/MUSIC.md` §8). 006:
     * `ACE_PREVIEW_PCM`, each VAE tile's audio for the live preview ([MusicPreview]). 007: a LoRA merged on the CPU (on
     * HTP0 the merge asserted, `docs/MUSIC.md` §9). 008: the VAE's transposed convs as convs the NPU has. 009: the NPU's
     * 8-bit matmul scales its inputs in f32, which lets the planner run there (YuE2 uses the same skels). 010: no MLP
     * scale on the planner's single steps. 011: weights larger than the NPU's address space are mapped in turns (XL and YuE2 on
     * v75 and v73, `docs/MUSIC.md` §12); host code only, the skels are byte for byte run 50301378137's. 012: `ace-synth` and `ace-lm` leave
     * through `_exit` once their output is closed, so exit() never runs the static destructors with the NPU session open (an exit 139
     * after "All done" on v81, TG-017, `docs/MUSIC.md` §0c); host code only again. 013 to 015: matmul, attention and 1D convolution on the
     * INT8 matrix unit, on only with [MusicNode.INT8_ENV] (`docs/MUSIC.md` §13); without it an S25's song is byte for byte the one of run
     * 51495063877, YuE2's too. Each start on the NPU prints a self-test ([MusicNode.wrongUnit]). `yue-transcribe` (covers) from `yue-ci` run
     * 51491233958 (`yue-synth` has the same patches and [YUE_BUILD]'s; 005 is ace's 011; patch 002 `YUE_PREVIEW_PCM`, 003 the LoRA merge on the CPU, 004 a slip of the beat costs its beat and not the
     * cover, TG-056; 006 is ace's 012, the `_exit`).
     */
    const val BUILD = "ace-ci-51776487689"

    /**
     * ⭐ The run `yue-synth` comes from (the same private line, `yue/`): yue-ci's 001 to 006, 007 (the decoder's upsampling as convs the INT8 unit
     * has, only with [MusicNode.INT8_ENV]), 008 (`--tokens-only`, [YueNotes]) and ace's 013 to 015. ⚠ Not in a kept song's key: without a switch
     * run 51875254837, the same but for 008, sang an S25's song byte for byte as the one before it. [YueNotes] is timed again when it changes.
     */
    const val YUE_BUILD = "ace-ci-52038692320"

    /**
     * Every file, its exact size and sha256 as CI built it (`tools/stage_music_engine.py` checks them when staging).
     * ⭐ In the APK the executables are STRIPPED (packaging strips every `lib*.so` but the skels: 28 MB to ~2.5 MB each),
     * so on the phone they are checked for presence only; the APK's signature vouches for them. The Hexagon skels ship
     * byte for byte (`keepDebugSymbols`), so their sizes hold on the phone.
     */
    internal val FILES: List<Triple<String, Long, String>> = listOf(
        Triple(MAIN, 28_333_360L, "d9438a6ca4d4be5ef408b5e7013b1a45a2a935872c5409f6e0a8e049eae8769e"),
        Triple(LM, 27_540_200L, "823638118f1667a7a42b53c031bd45c60b93af2d20e786faa960b8a5896f1a0a"),
        Triple(YUE, 27_271_816L, "631283c4cef9d5bcae98e0a6d8a6ec99b7d01776399422b01ff47d7401f0eae4"),
        Triple(TRANSCRIBE, 25_572_848L, "1e8e19195ca78acc4955926b3008a6ba905628657988928d337d4d2d42fd1cb6"),
        Triple("libggml-htp-v73.so", 1_063_496L, "fbad3966e5d719e49c9cdd2066560251e4d13b4554babf5cc60317aab0b3a958"),
        Triple("libggml-htp-v75.so", 1_063_496L, "b0daf0c699093e41faa0ad16f7e191bec1b5f8bea2dcc10547ac2f5850e6b7c7"),
        Triple("libggml-htp-v79.so", 1_088_136L, "c4f254eb37e06b2f7c610ce2abd07dea7f4d6bd7ad3ccf618daba020d11f95e0"),
        Triple("libggml-htp-v81.so", 1_100_456L, "fe4ee4731a28001567cb28347bad4385b8bb8782f762e7f873553fc6df931679"),
    )

    /**
     * ⭐ ACE-Music V1 Flash's engine ([MusicModel.FLASH_FILE]): audio.cpp's CLI (ShugoAI, Apache-2.0), the `ace_music`
     * family only, from the public CI branch `flash-ci` with its patches 001 to 010: each module on its own device with the
     * CPU fallback capped (001), the DiT, the decoder and the LM's layers on the NPU (002, 004, 005, 007 to 009), one module
     * loaded at a time (003), and an `_exit` once the song is written, its `audio_out=` line flushed first (010, as ace-ci 012).
     * ⚠ Its own ggml, so its own Hexagon skels in its own folder ([flashDir]), and the NDK's `libomp.so`, which the CLI
     * loads by that name. `docs/MUSIC.md` §10.
     */
    const val FLASH = "flash-cli"

    /** ⭐ The CI run Flash's files come from: the version stamp of [flashDir]. */
    const val FLASH_BUILD = "flash-ci-51491687746"

    /** Flash's files, as [FILES]: sizes and sha256 as CI built them; the skels and `libomp.so` ship byte for byte. */
    internal val FLASH_FILES: List<Triple<String, Long, String>> = listOf(
        Triple(FLASH, 5_605_016L, "eade229367e044baf94bd1a482d33d2d0bdd17726718d515a27cb875aae8cc21"),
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
