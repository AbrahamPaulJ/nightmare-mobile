package com.abrah.nightmare.music

import android.content.Context
import android.util.Log
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.SharedFiles
import com.abrah.nightmare.UpscalerCatalog
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

/**
 * ⭐⭐ The music engine: acestep.cpp's `ace-synth` (ACE-Step 1.5, MIT) on upstream ggml-hexagon, the text encoder, DiT and
 * VAE all on HTP0 (`docs/MUSIC.md` §0b: 30 s in 37 s, 3 min in 2 min 26 s on the S25). Built by the CI branch `ace-ci`.
 *
 * ⭐⭐ A DOWNLOAD since 1.6.489 (10 MB of the APK, for people who may never make a song): two archives, [MUSIC] and [FLASH_PACK],
 * pinned by sha256, on GitHub and mirrored on Hugging Face, made by `tools/pack_music_engine.py`. A model's download brings the
 * archive it runs on ([withEngine]); someone who has the models from before is asked once, by the usual popup, at the first song.
 * A build that carries the files in its jniLibs (`pack_music_engine.py --stage`) uses those and downloads nothing ([bundled]).
 *
 * ⚠ An app may not exec() a file of its own data folder (targetSdk 29 and up): a downloaded program is started through the
 * system's linker ([command]), as [com.abrah.nightmare.HexAnima]'s are. A bundled one runs from `nativeLibraryDir`.
 * ⚠ `libggml-htp-v79.so` is also the DiT engine's and the VLM's name, so each engine keeps its own folder ([dir], [flashDir]),
 * which `ADSP_LIBRARY_PATH` points at.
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
     * ⭐ The CI run the programs come from (private branch `ace-ci`: acestep.cpp `973517b` + ggml-hexagon, patches 001-015), and what a kept song is
     * filed under: [MUSIC_BUILD]'s are byte for byte the same. ⚠ An engine that makes another song moves it. 004: SIN on the NPU, so the VAE's snake stays there (3 min: 159 s to 129 s on the S25). 005:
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
     * ⭐ The run the four NPU libraries come from: [BUILD]'s source and patches and 016. A job of the NPU's threads could get lost, and the song stood still for
     * ever (as Flash's, [FLASH]; never seen on these engines). 017 and 018, Flash's 013 for this ggml: a job of the matrix unit counts as done, and a range as
     * cleaned out of the cache, only when its stores have landed, and no 64-byte line of the range is left out. Archive 5 is archive 2 with these libraries
     * and [YUE_BUILD]'s `yue-synth`.
     */
    const val MUSIC_BUILD = "ace-ci-52914233559"

    /**
     * ⭐ The run `yue-synth` comes from (the same private line, `yue/`): yue-ci's 001 to 006, 007 (the decoder's upsampling as convs the INT8 unit
     * has, only with [MusicNode.INT8_ENV]), 008 (`--tokens-only`, the notes alone) and ace's 013 to 015. ⚠ Not in a kept song's key: without a switch
     * run 51875254837, the same but for 008, sang an S25's song byte for byte as the one before it.
     * ⭐ 009: a score of its own is not read a second time before the notes. On the processor (the 8s chips) that took 10.7 s of a 10 s song and
     * now 0.06; the same score, notes and WAV to the byte (S25 as an 8s chip, 2026-12-29, `docs/MUSIC.md` §7a).
     * ⭐ 012 (TG-094, a 180 s song on an 8s phone): the notes' cache goes before the sound decoder comes, and the engine tells what the NPU answers when it gives
     * memory back. The same song to the byte; whether a real 8s phone now has room for 180 s is open. ⚠ Without 010 and 011, the score from the NPU.
     */
    const val YUE_BUILD = "ace-ci-52038692320+009+012"

    /** Archive 2's. */
    private const val YUE_BUILD_2 = "ace-ci-52038692320+009"

    /** What archive 1's `yue-synth` was. */
    private const val YUE_BUILD_1 = "ace-ci-52038692320"

    /**
     * Every file, its exact size and sha256: the programs as CI built them and then STRIPPED (28 MB to ~2.5 MB each, the same
     * programs), the Hexagon skels byte for byte. `tools/pack_music_engine.py` makes and checks them.
     */
    internal val FILES: List<Triple<String, Long, String>> = listOf(
        Triple(MAIN, 2_486_040L, "0b1b49986ffd8f8d5715a6c964aa53f75d067ebcf1d713801e16a10a92c739a1"),
        Triple(LM, 2_280_168L, "3bf52fdd7b642d421d1008c02d55b75cdff76816ff4d689b49f16da5cc287723"),
        Triple(YUE, 2_401_584L, "31869acc343f677399787bcbf6b56092ed7d97e21ca3217d93ee71724c0ec911"),
        Triple(TRANSCRIBE, 2_202_952L, "5ed4861b41ed3495de22b3b3a9418ec491823c7189a1e563cfc54ce58789259b"),
        Triple("libggml-htp-v73.so", 1_063_496L, "a3005cae56457f960d93db9554525a3af946d748dc1ee1823a4c65f858c03513"),
        Triple("libggml-htp-v75.so", 1_063_496L, "dfd56ee856286bd19ba599a93353e2827307f65558ad2a2b57c4af6b07cbefb8"),
        Triple("libggml-htp-v79.so", 1_088_136L, "b13cba4436accfe9ba238769ed706b190869d71c7e17d8610f8ad92a9e7163df"),
        Triple("libggml-htp-v81.so", 1_100_456L, "804f6e057e0260283b8633962af2fbe64840710110679a4a4ba7dda7c51a3a0a"),
    )

    /**
     * ⭐ ACE-Music V1 Flash's engine ([MusicModel.FLASH_FILE]): audio.cpp's CLI (ShugoAI, Apache-2.0), the `ace_music`
     * family only, from the public CI branch `flash-ci` with its patches 001 to 013: each module on its own device with the
     * CPU fallback capped (001), the DiT, the decoder and the LM's layers on the NPU (002, 004, 005, 007 to 009), one module
     * loaded at a time (003), and an `_exit` once the song is written, its `audio_out=` line flushed first (010, as ace-ci 012). 011: the DiT
     * is freed before the decoder comes, which the NPU of an 8 Gen 2 needs. 012 and 013: a job of the NPU's threads could get lost and the song stood
     * still for ever (seen once, on an S25), and a job counts as done only when its results have landed.
     * ⚠ Its own ggml, so its own Hexagon skels in its own folder ([flashDir]), and the NDK's `libomp.so`, which the CLI
     * loads by that name. `docs/MUSIC.md` §10.
     */
    const val FLASH = "flash-cli"

    /** ⭐ The CI run Flash's files come from: the version stamp of [flashDir]. */
    const val FLASH_BUILD = "flash-ci-52887668025"

    /** ⭐ The build a kept Flash song is filed under: the first one whose songs are byte for byte [FLASH_BUILD]'s for the same seed (S25, 2026-12-31). ⚠ An engine that makes another song moves it. */
    const val FLASH_SONGS = "flash-ci-51491687746"

    /** Flash's files, as [FILES]; `libomp.so` too is byte for byte the NDK's. */
    internal val FLASH_FILES: List<Triple<String, Long, String>> = listOf(
        Triple(FLASH, 5_606_744L, "7b8e407c63ebe2621c6bd8a7abba6c2c82e925c8a227e1b05a3bb5226565c864"),
        Triple("libomp.so", 1_234_864L, "b0b507bb9e89360304272ba335d5fb2f6661f88842c2b3c749474cb7b8acda76"),
        Triple("libggml-htp-v73.so", 399_816L, "86c157da52bec5a94443f7124cd584ebb8689c397a0e90323128ca5bf51e2439"),
        Triple("libggml-htp-v75.so", 354_440L, "50ba853cc4393f50c70ae40089d334cd0492b810eb0c05fc16ea714faa6c2634"),
        Triple("libggml-htp-v79.so", 366_696L, "ab37967293d89d8589f2a93308551e5d3c197ce3454685dbd3bb92ee9d68b58d"),
        Triple("libggml-htp-v81.so", 366_696L, "3eb5c976fdc4c9c2f0763c24f8f895a608ad630f0b85f2978e98cfcdf79f5626"),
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

    private const val RELEASES = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/"

    /**
     * ⭐ One archive of the engines and the folder it lives in. ⚠ A new archive gets a new number: its address is the version stamp,
     * so a phone with the older one fetches it, and an archive on a release is never replaced.
     */
    internal class Pack(
        val label: String, val url: String, val bytes: Long, val sha256: String,
        val files: List<Triple<String, Long, String>>,
        /** The files' version while they are the build's own ([bundled]). */
        val build: String,
        private val folder: String, private val stampName: String, private val jni: (String) -> String,
        /** ⭐ The archive before this one, where a phone that has it goes on with it: its address and its files' sizes ([isNewest], [refresh]). */
        val before: Pair<String, Map<String, Long>>? = null,
        /** ⭐ …and the ones before that, as good for a phone that skipped a version of the app. */
        val older: List<Pair<String, Map<String, Long>>> = emptyList(),
        /** ⚠ False: this archive's files do not run beside an older one's, so a folder with some of each is no engine ([hasBefore]). */
        val mixes: Boolean = true,
    ) {
        val hfUrl: String get() = "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/" + url.substringAfterLast('/')
        val unpacked: Long = files.sumOf { it.second }

        fun dir(context: Context) = File(context.filesDir, folder)
        fun stamp(context: Context) = File(dir(context), stampName)
        fun bundledFile(context: Context, name: String) = File(context.applicationInfo.nativeLibraryDir, jni(name))

        /** ⭐ The file's name in the archive and in [dir]: a program as in jniLibs, every other file its real name. */
        fun fileName(name: String): String = if (name.startsWith("lib")) name else jni(name)
        fun file(context: Context, name: String) = File(dir(context), fileName(name))
        fun isProgram(name: String) = !name.startsWith("lib")
    }

    /** ⭐ ACE-Step 1.5, YuE2 and YuE2's covers: [FILES]. */
    internal val MUSIC = Pack(
        "Music engine", RELEASES + "music-engine-5/music-engine-5.zip", 6_813_082L,
        "7e851b145c924bc635ffa8676947d54502e063e1c2191f46970e16c60330b0db",
        FILES, MUSIC_BUILD, "music-engine", ".music-engine", ::jniName,
        // ⭐ Archives 2 (1.6.492 to 1.6.500) and 1 (1.6.489 to 1.6.491), each with its own `yue-synth`, go on offline; with a network the next new song on the
        // NPU fetches this one first ([MusicNode]). ⚠ 3 and 4 were never on a release.
        before = RELEASES + "music-engine-2/music-engine-2.zip" to FILES.associate { (n, size, _) -> n to if (n == YUE) 2_399_472L else size },
        older = listOf(RELEASES + "music-engine-1/music-engine-1.zip" to FILES.associate { (n, size, _) -> n to if (n == YUE) 2_398_768L else size }),
    )

    /**
     * ⭐ [MAIN] and [LM] once more, built for ARMv8.2 (`-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16`, else the same source and patches): for a phone
     * whose cores lack the int8 matrix instructions ([com.abrah.nightmare.CpuFeatures.hasI8mm]: the 888, a Pixel 6), where the programs of [FILES]
     * stop with SIGILL (as the DiT engine did, GitHub #147). ⚠ No skels: no NPU these run on has such cores. ⚠ [YUE], [TRANSCRIBE] and [FLASH] have
     * no such build and never start there ([startsHere]).
     */
    internal val V82_FILES: List<Triple<String, Long, String>> = listOf(
        Triple(MAIN, 2_484_568L, "0a3caae81297d8f5f61b19a4d22b1f677a4fcbe02418c93494dd1f9199e7385d"),
        Triple(LM, 2_278_696L, "ad024a0534359557c5a278fec98698f4bd2d530da615a155886a086089478729"),
    )

    /** ⭐ [V82_FILES]: ACE-Step 1.5 alone. */
    internal val MUSIC_V82 = Pack(
        "Music engine", RELEASES + "music-engine-2/music-engine-2-v82.zip", 2_157_938L,
        "3451765850adba1d3110b7e8f6a2d515e0608925e64df194f38adeed340e15c2",
        V82_FILES, BUILD, "music-engine-v82", ".music-engine", ::jniName,
    )

    /** ⭐ The archive with [MAIN] and [LM] this phone's cores can run. */
    internal val music: Pack get() = if (com.abrah.nightmare.CpuFeatures.hasI8mm) MUSIC else MUSIC_V82

    /** ⚠ Whether [name] was built for this phone's cores: a program that was not dies of SIGILL at its first matrix product. */
    internal fun startsHere(name: String): Boolean = com.abrah.nightmare.CpuFeatures.let { it.hasI8mm || it.runsV82 && V82_FILES.any { f -> f.first == name } }

    /** ⭐ ACE-Music V1 Flash: [FLASH_FILES]. */
    internal val FLASH_PACK = Pack(
        "ACE-Music V1 Flash engine", RELEASES + "flash-engine-2/flash-engine-2.zip", 3_577_920L,
        "4d2f4454530e4aa4a7d7ca4227023fc80e91e33818be0efd905964c3cd1aae15",
        FLASH_FILES, FLASH_BUILD, "flash-engine", ".flash-engine", ::flashJniName,
        // ⭐ Archive 1 (1.6.489 to 1.6.500) goes on offline; with a network the next new song fetches this one first ([MusicNode]).
        before = RELEASES + "flash-engine-1/flash-engine-1.zip" to FLASH_FILES.associate { (n, size, _) -> n to if (n == FLASH) 5_605_016L else size },
    )

    internal fun packOf(name: String): Pack = if (name == FLASH) FLASH_PACK else music

    fun dir(context: Context): File = music.dir(context)

    /** ⭐ Flash's folder: its skels and `libomp.so` under their real names (`ADSP_LIBRARY_PATH`, `LD_LIBRARY_PATH`). */
    fun flashDir(context: Context): File = FLASH_PACK.dir(context)

    /**
     * ⭐ The files of [pack] this build carries itself: none in a build that downloads them. ⚠ It may carry a part of them, for the models it
     * offers, and then nothing of that pack is downloaded.
     */
    private fun carried(context: Context, pack: Pack) = pack.files.filter { pack.bundledFile(context, it.first).length() == it.second }

    internal fun bundled(context: Context, pack: Pack): Boolean = carried(context, pack).any { pack.isProgram(it.first) }

    fun exe(context: Context, name: String = MAIN): File = packOf(name).let {
        if (bundled(context, it)) it.bundledFile(context, name) else it.file(context, name)
    }

    /** ⭐ What starts [name]: the program itself where the build carries it, the system's linker with it where it was downloaded. */
    fun command(context: Context, name: String): List<String> = exe(context, name).let {
        check(startsHere(name)) { MusicNode.oldCores() }  // ⚠ the last gate: the models it serves are not offered here ([MusicNode.runsOn])
        if (it.parentFile == packOf(name).dir(context)) listOf(com.abrah.nightmare.HexAnima.LINKER, it.absolutePath) else listOf(it.absolutePath)
    }

    /**
     * ⭐ [pack] is on the phone. ⚠ The links an older version of the app laid point at files its update took away: their length is
     * 0, so they count as missing.
     */
    internal fun isInstalled(context: Context, pack: Pack): Boolean {
        if (!bundled(context, pack)) return isNewest(context, pack) || hasBefore(context, pack)
        fun linked() = version(context, pack) == pack.build &&
            carried(context, pack).all { (n, size, _) -> pack.isProgram(n) || pack.file(context, n).length() == size }
        if (!linked()) runCatching { link(context, pack) }.onFailure { Log.w(TAG, "link failed: ${it.message}") }
        return linked()
    }

    /** ⭐ …and it is this version's own archive, or the build's own files. */
    internal fun isNewest(context: Context, pack: Pack): Boolean =
        bundled(context, pack) || version(context, pack) == pack.url && pack.files.all { pack.file(context, it.first).length() == it.second }

    /** ⚠ A file may be the new archive's already: [unpack] cut off between two of its renames. Every program runs with every skel of the two, but for [Pack.mixes]. */
    private fun hasBefore(context: Context, pack: Pack): Boolean = (listOfNotNull(pack.before) + pack.older).any { (url, sizes) ->
        version(context, pack) == url && pack.files.all { (n, size, _) -> pack.file(context, n).length().let { it == sizes[n] || pack.mixes && it == size } }
    }

    /**
     * ⭐ The new archive in place of [Pack.before], for the song that gains by it. ⚠ It never stops that song: no network, no space or a host
     * that is down leaves the old engine as it was, and it plays. False = the old one stays.
     */
    internal fun refresh(context: Context, pack: Pack, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }): Boolean {
        if (isNewest(context, pack)) return true
        return try {
            install(context, pack, onProgress, isCancelled)
            true
        } catch (e: ModelInstaller.Cancelled) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "${pack.label} stays as it is: ${e.message}")
            false
        }
    }

    /** ⭐ The build of `yue-synth` on this phone, for the run log; +016 = with [MUSIC_BUILD]'s NPU libraries. */
    internal fun yueBuild(context: Context): String = when {
        isNewest(context, MUSIC) -> "$YUE_BUILD+016"
        version(context, MUSIC) == MUSIC.before?.first -> YUE_BUILD_2
        else -> YUE_BUILD_1
    }

    /** ⭐ …and of ACE-Step 1.5 and the covers. */
    internal fun build(context: Context): String = if (isNewest(context, MUSIC)) MUSIC_BUILD else BUILD

    fun isInstalled(context: Context): Boolean = isInstalled(context, music)

    fun isFlashInstalled(context: Context): Boolean = isInstalled(context, FLASH_PACK)

    internal fun version(context: Context, pack: Pack): String? = runCatching { pack.stamp(context).readText().trim() }.getOrNull()

    internal fun sources(pack: Pack, downloadBase: String): List<String> =
        if (downloadBase != Prefs.HF_ORIGIN) listOf(pack.hfUrl, pack.url) else listOf(pack.url, pack.hfUrl)

    private val lock = Any()

    /** Fetch, check, unpack. ⚠ Blocking. */
    internal fun install(context: Context, pack: Pack, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) = synchronized(lock) {
        if (isInstalled(context, pack) && isNewest(context, pack)) return@synchronized
        val zip = File(pack.dir(context).apply { mkdirs() }, "engine.zip.part")
        ModelInstaller.requireFreeSpace(pack.dir(context), pack.bytes - zip.length() + pack.unpacked)
        val failures = mutableListOf<Pair<String, IOException>>()
        for (src in sources(pack, Prefs.downloadBase)) {
            try {
                UpscalerCatalog.download(src, zip, pack.bytes, onProgress, isCancelled)
                onProgress(ModelInstaller.Progress("verifying", 0, 0))
                check(pack, zip)
                failures.clear()
                break
            } catch (e: ModelInstaller.Cancelled) {
                throw e
            } catch (e: IOException) {
                val host = java.net.URL(Prefs.apply(src)).host
                Log.w(TAG, "${pack.label} from $host failed: ${e.message}")
                failures += host to e
            }
        }
        if (failures.isNotEmpty()) throw ModelInstaller.noSource(pack.label, failures)
        unpack(context, pack, zip, onProgress, isCancelled)
    }

    /** ⭐ An archive pushed by hand (the harness's `music_engine_sideload`), held to the same size and sha256 as a download. */
    internal fun installFrom(context: Context, pack: Pack, zip: File) = synchronized(lock) {
        pack.dir(context).mkdirs()
        val part = File(pack.dir(context), "engine.zip.part")
        zip.copyTo(part, overwrite = true)
        check(pack, part)
        unpack(context, pack, part, {}, { false })
    }

    /** ⚠ A wrong archive is deleted here: the next try starts over instead of resuming it. */
    private fun check(pack: Pack, zip: File) {
        val size = zip.length()
        val sum = if (size == pack.bytes) SharedFiles.sha256(zip) else ""
        if (sum == pack.sha256) return
        zip.delete()
        throw IOException(if (sum.isEmpty()) "downloaded $size bytes, expected ${pack.bytes}" else "archive sha256 is $sum, expected ${pack.sha256}. The download is corrupt")
    }

    /**
     * ⚠ Every file to `.part` first, and only when all are here and whole are they renamed over the old ones: a download that breaks leaves the
     * engine before it ([Pack.before]) as it was. A rename, because a song being made may have the old file mapped, and a link of an older version
     * is replaced itself, never written through.
     */
    private fun unpack(context: Context, pack: Pack, zip: File, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        onProgress(ModelInstaller.Progress("extracting", 0, 0))
        val want = pack.files.associate { (n, size, _) -> pack.fileName(n) to size }
        val got = mutableSetOf<String>()
        ZipInputStream(zip.inputStream().buffered(1 shl 16)).use { z ->
            while (true) {
                val name = (z.nextEntry ?: break).name
                val size = want[name] ?: continue
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val tmp = File(pack.dir(context), "$name.part")
                tmp.outputStream().use { out -> z.copyTo(out, 1 shl 16) }
                if (tmp.length() != size) {
                    val n = tmp.length()
                    tmp.delete()
                    throw IOException("$name: unpacked $n bytes, expected $size")
                }
                got += name
            }
        }
        val missing = want.keys - got
        if (missing.isNotEmpty()) throw IOException("the engine archive had no ${missing.joinToString()}")
        for (name in got) Files.move(File(pack.dir(context), "$name.part").toPath(), File(pack.dir(context), name).toPath(), StandardCopyOption.REPLACE_EXISTING)
        zip.delete()
        pack.stamp(context).writeText(pack.url)
        if (pack === MUSIC_V82) MUSIC.dir(context).deleteRecursively()  // engine 1 from before could only crash on these cores
        Log.i(TAG, "installed ${pack.label} (${pack.unpacked} bytes)")
    }

    /**
     * ⭐ A model's download with the engine it runs on in front of it, as one: [modelBytes] is what [model] reports as its total. The
     * engine first: it is the small part, so what stops it stops nothing that took an hour.
     */
    internal fun withEngine(
        context: Context, pack: Pack, modelBytes: Long, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean,
        model: ((ModelInstaller.Progress) -> Unit) -> Unit,
    ) {
        if (isInstalled(context, pack)) return model(onProgress)
        val all = pack.bytes + modelBytes
        install(context, pack, { p -> onProgress(if (p.total > 0) p.copy(total = all) else p) }, isCancelled)
        model { p -> onProgress(if (p.total > 0) p.copy(done = p.done + pack.bytes, total = p.total + pack.bytes) else p) }
    }

    /** ⭐ A build's own skels (and `libomp.so`) linked into [Pack.dir] under their real names, for `ADSP_LIBRARY_PATH`. */
    private fun link(context: Context, pack: Pack) = synchronized(lock) {
        val dir = pack.dir(context).apply { mkdirs() }
        // A program downloaded by an earlier version of the app is not needed beside the build's own.
        for ((name, _, _) in pack.files) if (pack.isProgram(name)) pack.file(context, name).delete()
        for ((name, _, _) in carried(context, pack).filterNot { pack.isProgram(it.first) }) {
            val tmp = File(dir, "$name.link")
            tmp.delete()
            try {
                android.system.Os.symlink(pack.bundledFile(context, name).absolutePath, tmp.absolutePath)
            } catch (e: android.system.ErrnoException) {
                throw IOException("cannot link $name: ${e.message}", e)
            }
            if (!tmp.renameTo(pack.file(context, name))) {
                tmp.delete()
                throw IOException("cannot place $name")
            }
        }
        pack.stamp(context).writeText(pack.build)
    }
}
