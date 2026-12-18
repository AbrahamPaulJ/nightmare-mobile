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
     * 49103040318 (patch 002 `YUE_PREVIEW_PCM`, 003 the LoRA merge on the CPU).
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
        Triple(TRANSCRIBE, 25_494_880L, "1638261fb9a86847c5621592c0b806df82175183a87442998d30b29f146d63d6"),
        Triple("libggml-htp-v73.so", 966_248L, "e32c9f3998972f44ce4ecd48a024e732bf3cc1ceb2511378feac5517fbd9af80"),
        Triple("libggml-htp-v75.so", 966_248L, "a6d22446c95b6c9f19e927bf50fa7843164cc876c159066cab9b60ea3f7311b9"),
        Triple("libggml-htp-v79.so", 986_824L, "8b5c2de602eed54436e0d1ec020084e2ed64541e2e6bb688d566e426d7c66a0b"),
        Triple("libggml-htp-v81.so", 999_144L, "fa2def334fbb99164ea4f8bbcae61d7f771a410a57360c05928fa0312a21e47e"),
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
