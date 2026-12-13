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
     * ⭐ The CI run the files come from (private branch `ace-ci`: acestep.cpp `973517b` + ggml-hexagon, patches 001-007);
     * the version stamp. 004: SIN on the NPU, so the VAE's snake stays there (3 min: 159 s to 129 s on the S25). 005:
     * `ACE_MLP_SCALE` ([MusicNode]), the fp16 guard that lets the CondEncoder run on HTP0 (`docs/MUSIC.md` §8). 006:
     * `ACE_PREVIEW_PCM`, each VAE tile's audio for the live preview ([MusicPreview]). 007: a LoRA merged on the CPU (on
     * HTP0 the merge asserted, `docs/MUSIC.md` §9). `yue-synth` and `yue-transcribe` (covers) from `yue-ci` run
     * 49103040318 (patch 002 `YUE_PREVIEW_PCM`, 003 the LoRA merge on the CPU).
     */
    const val BUILD = "ace-ci-49103032284"

    /**
     * Every file, its exact size and sha256 as CI built it (`tools/stage_music_engine.py` checks them when staging).
     * ⭐ In the APK the executables are STRIPPED (packaging strips every `lib*.so` but the skels: 28 MB to ~2.5 MB each),
     * so on the phone they are checked for presence only; the APK's signature vouches for them. The Hexagon skels ship
     * byte for byte (`keepDebugSymbols`), so their sizes hold on the phone.
     */
    internal val FILES: List<Triple<String, Long, String>> = listOf(
        Triple(MAIN, 28_190_384L, "6cafaf6adb7e1bdc165f8789451f147e1dbf050912b2ce713215f25f0298cf99"),
        Triple(LM, 27_305_128L, "97de850698d57a101c3f4cccb55249e946621fa5696ba3c2e382166dc72692e5"),
        Triple(YUE, 27_135_776L, "78e1c94a606c12b5fb05459b9d2dc763f26a401f5a118b526e243499a2fa410d"),
        Triple(TRANSCRIBE, 25_494_880L, "1638261fb9a86847c5621592c0b806df82175183a87442998d30b29f146d63d6"),
        Triple("libggml-htp-v73.so", 966_184L, "ceec674997e58177a90df91c2ebb6200f6d3bb334f7dbeb0621ef0461369a0c1"),
        Triple("libggml-htp-v75.so", 970_280L, "8855e3104e8807630871496dffe19f0744803b40eab66dcdca7ae3249f47bc91"),
        Triple("libggml-htp-v79.so", 990_856L, "62c5dce95c257d2af16c303b568f967e2a245443feddecb2cf521bf84ddf1c98"),
        Triple("libggml-htp-v81.so", 1_003_176L, "da47f0ff29b45a185c53fa976267f7b92634b164a54a165fdef3f1396a4a9f3f"),
    )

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

    fun exe(context: Context, name: String = MAIN): File = File(context.applicationInfo.nativeLibraryDir, jniName(name))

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
