package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * ⭐⭐ GitHub #104: Anima (and MOSS-Image) on a Snapdragon 8 Gen 1 / 8+ Gen 1's NPU through HexAnima's own Hexagon
 * kernels (github.com/ayanoby/hexanima, MIT, by ayanoby; Anima LoRA folding by GrimmDev-Glitch). Our ggml engine hangs
 * on that chip's NPU in the first step (`docs/DEVICES.md` §3c); HexAnima's v69 kernels run there. Design and decisions:
 * `docs/HEXANIMA-V69.md`.
 *
 * ⚠⚠ Nothing of it is in the APK (the user's main concern, 2026-12-13): the kernels, runners and converters are one
 * 2.3 MB release asset ([URL]) that only an SM8450 / SM8475 downloads, unpacked into [dir] in internal storage.
 * ⚠ Android forbids exec() from app data, so every executable runs through the system linker ([LINKER]); the skels are
 * FastRPC payloads found by name through `ADSP_LIBRARY_PATH`, and HexAnima's Anima and MOSS skels share one file name,
 * so each lives in its own folder ([skelDir]).
 *
 * Anima: our engine keeps the pipeline (sampler, CFG, text encoder, decoder); each DiT call goes to `animad` + `megarun`
 * (engine `dit/109`, `backend-patches/hexanima/002`). The DiT's tiles are made once on the phone from the model's own
 * `dit.gguf` (Q8_0, repacked exactly by `animaconv`, `backend-patches/hexanima/004`) or an import's `dit.safetensors`.
 *
 * Wan 2.2 Turbo ([wantsWan]): our engine keeps the text encoder, the sampler and the decoder, all on the CPU; each step goes
 * to our own `wanrun` on HexAnima's FLUX.3 kernels (engine `dit/230`), from a pack `wanconv` makes once ([prepareWan]).
 */
object HexAnima {

    private const val TAG = "HexAnima"

    const val LABEL = "8 Gen 1 NPU kernels (HexAnima)"

    /**
     * ⚠⚠ TAG-PINNED, as [DitEngine.URL]: the runners speak `backend-patches/hexanima/002`'s protocol with engine
     * `dit/109`, so a moving pointer could hand an old app a runner it cannot talk to. Built by `hexanima-v69.yml`.
     * ⭐ `-2` is `-1`'s files byte for byte, plus Wan's (`wanrun`, `wanconv`, `dsp/wan`, `dsp/wan73`; CI 51199321663, branch
     * `v69-wan`). `-4` is `-2`'s but for `mossconv`, which reads imports and fp16-fix builds (CI 53296938557): packed by hand, as the workflow's own archive lacks
     * `vaerun` and `vaetile`. ⚠ It must be published under this tag before an app that names it ships.
     */
    const val URL = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-4/hexanima-v69-4.zip"
    /** ⭐ The release before the one whose `mossconv` reads imports: everything else goes on with it ([isInstalled]). */
    internal const val URL_BEFORE_IMPORTS = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-2/hexanima-v69-2.zip"
    /** ⭐ The release before Wan's: every other file in it is [URL]'s, so Anima and MOSS go on with it ([isInstalled]). */
    internal const val URL_BEFORE_WAN = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-1/hexanima-v69-1.zip"
    /** ⭐ The same archive on Hugging Face (and so hf-mirror.com), tried first; GitHub is the fallback (GitHub #194, China). */
    const val HF_URL = "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/hexanima-v69-4.zip"
    const val BYTES = 2_316_784L
    const val SHA256 = "92642ccb289d5ced5ec8b362cd860dec27dd698656504c3ecf28d24b0e2cac06"

    /** ⭐ HexAnima's chips (their `Compat.java`), the only ones offered the route (design §8 Q9). */
    val SOCS = setOf("SM8450", "SM8475")

    const val LINKER = "/system/bin/linker64"

    /** The model's own subfolder for the converted tiles: `blkNN.bin` + `small.bin`. */
    const val ANIMA_TILES = "v69"

    /** TAEHV for the Wan 2.1 / Qwen-Image latent Anima decodes from (madebyollin, MIT): HexAnima's own decoder too. */
    val TAEW21 = DitGpu.Tae(
        "taew2_1.safetensors",
        "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/taew2_1.safetensors",
        22_642_902L,
        "https://raw.githubusercontent.com/madebyollin/taehv/fa579a9a726b0a55951998d73e309bfdf0abd342/safetensors/taew2_1.safetensors",
    )

    /**
     * ⚠⚠ FIXREVIEW-1 on A04-2: a body of the wrong length is not the start of the file, so it is DELETED before
     * anything else is asked. The fetch resumes after what the part holds: the other address appended the real file
     * from byte 1,500 on to a 1,500 byte error page, the length came out right, and the length is all most callers
     * check: a corrupt file installed for good. ⚠ A part left by a dropped connection is a true prefix and stays.
     */
    private fun wrongLength(part: File, bytes: Long) {
        if (bytes <= 0 || part.length() == bytes) return
        val got = part.length()
        part.delete()
        throw IOException("$got of $bytes bytes")
    }

    /** ⚠ What fetches one address; a test puts its own here, to see that a Cancel reaches it. */
    internal var fetcher: (String, File, Long, (ModelInstaller.Progress) -> Unit, () -> Boolean) -> Unit = UpscalerCatalog::download

    /** ⭐ One download: [url] (through the mirror setting), then [fallback] when it fails for any reason but a cancel. */
    internal fun download(
        url: String,
        fallback: String?,
        part: File,
        bytes: Long,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
        fetch: (String) -> Unit = { fetcher(it, part, bytes, onProgress, isCancelled) },
    ) {
        try {
            try {
                fetch(Prefs.apply(url))
                // ⚠ A short body (a captive Wi-Fi's page) is this address's failure: the other one is tried.
                wrongLength(part, bytes)
            } catch (e: IOException) {
                if (fallback == null || isCancelled()) throw e
                Log.w(TAG, "${part.name}: $url failed (${e.message}); trying $fallback")
                try {
                    fetch(fallback)
                    wrongLength(part, bytes)
                } catch (x: ModelInstaller.Cancelled) {
                    throw x
                } catch (x: IOException) {
                    throw ModelInstaller.toTell(listOf(e, x))
                }
            }
        } catch (e: ModelInstaller.Cancelled) {
            throw e
        } catch (e: IOException) {
            throw DownloadFailed(ModelInstaller.clause(part.name.removeSuffix(".part"), e), e)
        }
    }

    /**
     * ⭐ Audit A04-2: a file of the route that could not be FETCHED (no network, a short body). Not the route failing
     * on this chip: `BackendProcess.start` leaves the switch on, and the next Run with a connection takes the NPU.
     */
    class DownloadFailed(message: String, cause: Throwable? = null) : IOException(message, cause)

    fun dir(context: Context): File = File(BackendProcess.runtimeDir(context), "hexanima")
    fun bin(context: Context, name: String): File = File(dir(context), "bin/lib$name.so")
    private fun stamp(context: Context) = File(dir(context), ".hexanima")

    /** ⭐ The v69 skel, or on a v73+ chip (the S25's plumbing tests) the same kernels with the v73 HMX drain. */
    fun skelDir(context: Context, family: String, caps: DeviceProbe.Caps): File =
        File(dir(context), "dsp/" + family + if (caps.known && caps.arch >= 73) "73" else "")

    fun chip(caps: DeviceProbe.Caps): Boolean = caps.soc.uppercase() in SOCS

    /**
     * ⭐ Whether a render of [spec] takes the route: an Anima DiT, a chip HexAnima supports (or the harness's
     * `hexanima_force` on the S25), and the switch on ([Prefs.v69Npu], on by default, turned off by a failure).
     */
    fun wants(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        (spec?.family == Family.ANIMA_DIT || wantsMossSpec(spec) || wantsWan(spec)) && (chip(caps) || Prefs.hexAnimaForce) && Prefs.v69Npu

    /**
     * ⭐ MOSS-Image SFT (6 to 8 steps), from its Q4_0 or its Q8_0 ([MOSS_Q8_ID]), and an import of it ([ModelSpec.mossOnGen1], TG-109): the pack is made from their
     * files with lodestones' DMD in the base slot (`docs/HEXANIMA-V69.md` §9). The 4-step and Base entries and every other import stay on the GPU or CPU.
     */
    fun wantsMossSpec(spec: ModelSpec?): Boolean =
        spec?.family == Family.MOSS && (spec.id == MOSS_ID || spec.id == MOSS_Q8_ID || spec.mossOnGen1 || (Prefs.hexAnimaForce && spec.id == "moss_image_4step"))
    // ⚠ The 4-step entry only under the harness's force_on: it holds the same SFT files, so the S25 can test MOSS on the
    // route without a second 10 GB install; its own LoRA (akhaliq's) is skipped like lodestones' ([mossEnv]).

    const val MOSS_ID = "moss_image"

    /**
     * ⭐ GitHub #217 (the user, 2026-12-24: "Offer Q8_0 as a choice"): the same model with its picture part as Q8_0, for this route
     * alone. Its pack is as big as the Q4_0's and as fast; the download is 2.5 GB more. [MOSS_ID] stays the default.
     */
    const val MOSS_Q8_ID = "moss_image_q8"

    /** ⭐ The route is on for this phone: a chip HexAnima supports and the switch ([wants] without a model). */
    fun routeOn(caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean = (chip(caps) || Prefs.hexAnimaForce) && Prefs.v69Npu

    /**
     * ⭐ Whether Settings shows the route's switch ("NPU for Anima, MOSS and Wan"): only on a chip that has the route.
     * ⚠ It was shown on every known chip below v73 ([BackendProcess.belowDitNpu]): an 888, a 7+ Gen 2 and a phone known
     * not to be a Snapdragon got a switch that did nothing, under a line that said the three models run on the NPU "on this
     * chip". A control that does nothing is not shown.
     * ⚠ Nothing changes for a phone that loses it, whatever it had stored: every read of [Prefs.v69Npu] is behind [chip]
     * or the harness's force ([wants], [routeOn]), or behind a launch that took the route
     * ([BackendProcess.launchedHexAnima]), and both places that turn it off are reached from such a launch only
     * (`HexAnimaSwitchTest` keeps that true).
     */
    fun switchShown(caps: DeviceProbe.Caps): Boolean = chip(caps)

    /** ⭐ Copies in [model] a killed converter left half-made: no use to anything, up to 12 GB. ⚠ None while one is being made. */
    fun halfMade(model: File): List<File> =
        if (converter != null) emptyList() else listOfNotNull(
            File(model, MOSS_PACK).takeIf { it.isDirectory && mossPack(model) == null },
            File(model, ANIMA_TILES).takeIf { it.isDirectory && animaTiles(model) == null },
            File(model, WAN_PACK).takeIf { it.isDirectory && wanPack(model) == null },
        )

    /** ⭐ Every folder the route converts a model into: what Clean temp files offers, and what its confirm speaks for. */
    val COPIES = listOf(MOSS_PACK, ANIMA_TILES, WAN_PACK)

    /**
     * ⭐ Audit A04-12: the converted copies in [model] that Clean temp files offers: every one while the route is off (12.2 GB
     * for MOSS, 2.6 to 3.6 GB an Anima, 5.1 GB for Wan; the next Run on the route makes them again), else the half-made ones.
     * ⚠ Never a pack whose originals gave way to it ([slimMoss]): that pack is the model.
     */
    fun unusedCopies(model: File, on: Boolean = routeOn()): List<File> = when {
        converter != null || mossSlimmed(model) -> emptyList()
        // ⭐ An import whose speed-up was switched off, or whose Run on is the CPU, does not use its 12 GB copy.
        on -> halfMade(model) + listOfNotNull(File(model, MOSS_PACK).takeIf { isMossImport(model) && mossPack(model) != null && (!CustomModels.mossOnGen1(model) || DitRoute.choice(model.name) in setOf(RunOn.GPU, RunOn.CPU)) })
        else -> COPIES.map { File(model, it) }.filter { it.isDirectory }
    }

    /** ⭐ Wan 2.2 Turbo alone: Fun Control and the 14B have other weights and inputs, which `wanconv` refuses. */
    fun wantsWan(spec: ModelSpec?): Boolean = spec?.id == WAN_ID

    const val WAN_ID = "wan22_ti2v_turbo"

    /**
     * ⭐ Whether [spec] runs on an 8 Gen 1 through this route, whatever phone asks: what its chip badge says on a newer one
     * ([com.abrah.nightmare.ui.modelChipLabel]). ⚠ Not [wants], which answers for the phone in the hand, its switch and its harness.
     */
    fun runsOnGen1(spec: ModelSpec): Boolean = spec.family == Family.ANIMA_DIT || spec.id == MOSS_ID || spec.id == MOSS_Q8_ID || spec.mossOnGen1 || spec.id == WAN_ID

    /** The kernels' folder of [spec]'s family under `dsp/` ([skelDir]): every one of them holds the same file name. */
    fun skelFamily(spec: ModelSpec?): String = if (wantsWan(spec)) "wan" else if (wantsMossSpec(spec)) "moss" else "anima"

    /** The converted MOSS pack, beside the model's own files. */
    const val MOSS_PACK = "v69moss"

    /**
     * lodestones' time path and data-space tables at the same pinned commit as `lora_latest` (Apache 2.0), which the
     * pack's `glue.bin` needs; ~41 MB, fetched with the pack, never by phones off the route.
     */
    val MOSS_EXTRA = listOf(
        DitGpu.Tae("time_embedding.safetensors", LODESTONES + "time_embedding.safetensors", 41_017_896L),
        DitGpu.Tae("dataspace.safetensors", LODESTONES + "dataspace.safetensors", 65_728L),
    )
    private const val LODESTONES =
        "https://huggingface.co/lodestones/MOSS-Image-SFT-8-steps-dmd/resolve/f95df83b5e90ae91ea412434b3f9b7f1c8c6314f/"

    /** ⭐ The MOSS decoder as a v69 QNN context (FLUX.2 small decoder, 512 px tiles), from `hexanima-vae.yml`. */
    val MOSS_VAE = DitGpu.Tae(
        "vae_512x512.bin",
        "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/vae_512x512.bin",
        88_870_560L,
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-1/vae_512x512.bin",
    )

    fun mossVae(context: Context): File = File(dir(context), MOSS_VAE.file)

    /**
     * ⭐ Round 2 (the user, 2026-12-13): Anima's decoder on the NPU like HexAnima's own, their static TAEHV (`taew2_1`, one
     * 64x96 latent = 512x768 px) as an fp16 QNN context from `hexanima-vae.yml` (job anima), run by `vaerun` through engine
     * `dit/112`, other sizes in blended tiles. On the tester's 8 Gen 1 the CPU decode was 32 s of a 60 s picture. Any
     * failure and the engine decodes on the CPU as before. v69 for the route; v79 only for the S25's tests (`force_on`).
     */
    val ANIMA_VAE = DitGpu.Tae(
        "anima_vae_v69.bin",
        "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/anima_vae_v69.bin",
        16_432_720L,
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-1/anima_vae_v69.bin",
    )
    val ANIMA_VAE_V79 = DitGpu.Tae(
        "anima_vae_v79.bin",
        "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/anima_vae_v79.bin",
        16_862_800L,
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-1/anima_vae_v79.bin",
    )

    /** ⚠ Test only (the harness's `hexanima vae_cpu`): Anima and Wan decode on the CPU on the route, for an A/B. */
    @Volatile var animaVaeOff: Boolean = false

    /** The decoder context this chip runs, or null (no context for its arch: the CPU decodes). */
    fun animaVaeFor(caps: DeviceProbe.Caps): DitGpu.Tae? = when {
        chip(caps) -> ANIMA_VAE
        caps.known && caps.arch == 79 -> ANIMA_VAE_V79
        else -> null
    }

    fun animaVae(context: Context, caps: DeviceProbe.Caps = DeviceProbe.caps()): File? =
        animaVaeFor(caps)?.let { t -> File(dir(context), t.file).takeIf { it.length() == t.bytes } }

    /**
     * ⭐ Fetches this chip's Anima decoder context (16 MB) once, best effort: a failure is logged and the CPU decodes, the
     * route stays on. Apart from [install] so a phone that installed the route before Round 2 gets it too. ⚠ Blocking.
     * ⚠ A Cancel is no failure to shrug off: it ends the launch.
     */
    fun ensureAnimaVae(context: Context, caps: DeviceProbe.Caps = DeviceProbe.caps(), cancelled: () -> Boolean = { false }) {
        val t = animaVaeFor(caps) ?: return
        val dest = File(dir(context), t.file)
        if (dest.length() == t.bytes) return
        runCatching {
            val part = File(dest.path + ".part")
            download(t.url, t.fallbackUrl, part, t.bytes, {}, cancelled)
            if (part.length() != t.bytes || !part.renameTo(dest)) {
                part.delete()
                throw IOException("${t.file}: download incomplete")
            }
        }.onFailure {
            if (cancelled()) throw ConversionCancelled()
            Log.w(TAG, "anima decoder context: ${it.message}; the CPU decodes")
        }
    }

    /**
     * ⚠ OFF (the user, 2026-12-13, Round 2): MOSS's originals are NOT replaced after the first render on the route; both
     * copies stay until a tester confirms a clean MOSS picture on a real 8 Gen 1. Turn on then, and [slimMoss] runs.
     */
    const val SLIM_MOSS = false

    /** ⭐ Set once the MOSS originals were replaced by header stubs ([slimMoss]): the model runs on the route only. */
    fun mossSlimmed(model: File): Boolean = File(model, "$MOSS_PACK/.originals-removed").isFile

    /**
     * ⭐ The user's decision (2026-12-13, design §8 Q4): after the first good render on the route, MOSS's two big originals
     * (`dit.gguf` 3.2 GB, `llm.gguf` 5.4 GB) give way to the pack. Each becomes its GGUF header followed by a sparse hole
     * to the same length (HexAnima's own stub idea): the engine still reads the headers it starts from, the catalogue's
     * size and completeness checks still pass, and 8.6 GB are freed. ⚠ Only MOSS-Image SFT, never the test-only 4-step
     * entry. A slimmed model refuses to launch off the route ([BackendProcess]); a fresh download restores it.
     */
    fun slimMoss(model: File) {
        if (model.name != MOSS_ID || mossPack(model) == null || mossSlimmed(model)) return
        for (name in listOf("dit.gguf", "llm.gguf")) {
            val f = File(model, name)
            val len = f.length()
            val head = f.inputStream().use { s -> val b = ByteArray(minOf(len, 64L shl 20).toInt()); var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) }
            val start = GgufHeader.dataStart(head) ?: throw IOException("$name: no GGUF header")
            val tmp = File(model, "$name.stub")
            java.io.RandomAccessFile(tmp, "rw").use { r -> r.setLength(0); r.write(head, 0, start.toInt()); r.setLength(len) }
            if (!tmp.renameTo(f)) { tmp.delete(); throw IOException("$name: cannot replace") }
        }
        File(model, "$MOSS_PACK/.originals-removed").writeText("dit.gguf llm.gguf\n")
        Log.i(TAG, "${model.name}: originals replaced by header stubs, the pack is the model now")
    }

    /** `mossconv`'s output, 12.2 GB (measured on the S25), the decoder context, and 0.5 GB to spare. */
    const val MOSS_PACK_ROOM = 12_800_000_000L
    private const val MOSS_PACK_BYTES = 12_200_000_000L

    /** ⭐ Not enough storage for the route's own files: said, and the switch stays on ([BackendProcess]). */
    class NoRoom(message: String) : IOException(message)

    /**
     * ⭐ Audit A04-1: whether this launch will first make the 12 GB MOSS pack: said BEFORE the launch, which is where the
     * copy is made. The warning sat in the sampler node, which runs after the launch, so it could never show.
     */
    fun packFirst(spec: ModelSpec?, dir: File?, onRoute: Boolean): Boolean =
        onRoute && wantsMossSpec(spec) && dir != null && mossPack(dir) == null

    /** ⚠ Audit A04-1: Cancel pressed during a conversion ([cancelConversion]). Not the route's failure. */
    class ConversionCancelled : IOException("cancelled")

    /** ⭐ Who hears how much of a first-time copy is made ([BackendProcess.start] sets it for its launch); null: it is ready. */
    @Volatile var onCopied: (Float?) -> Unit = {}

    @Volatile internal var converter: Process? = null
    @Volatile private var convertCancelled = false

    /**
     * ⭐ Audit A04-1: Cancel reaches the converter. `mossconv` writes 12 GB for minutes inside the launch, where no
     * stream is open and no coroutine can be cancelled: Cancel did nothing until the copy ended. Its half-made pack
     * is removed by [prepareMoss] / [prepareAnima] / [prepareWan], which then throw [ConversionCancelled].
     */
    fun cancelConversion() {
        val p = converter ?: return
        convertCancelled = true
        // ⚠ [convert] watches the flag and ends one that does not go: this may be the main thread, which cannot wait for it.
        p.destroy()
    }

    fun mossPack(model: File): File? = File(model, MOSS_PACK).takeIf {
        File(it, "mossconv.ok").isFile && (!isMossImport(model) || runCatching { File(it, IMPORT_MARK).readText() }.getOrNull() == mossMark(model))
    }

    private fun isMossImport(model: File) = File(model, CustomModels.MOSS_MARK).isFile

    private const val IMPORT_MARK = ".made-from"
    private val marks = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * ⭐ Which `dit.gguf` an import's pack was made from: another one brought in under the same name makes a new pack. ⚠ Its length says nothing,
     * every Q8_0 fine-tune of MOSS has the same one, and its date changes when models move: a hash of its length and 16 pieces across it.
     */
    internal fun mossMark(model: File): String? {
        val f = File(model, "dit.gguf").takeIf { it.isFile } ?: return null
        return marks.getOrPut("${f.path}:${f.length()}:${f.lastModified()}") {
            val md = java.security.MessageDigest.getInstance("SHA-256").apply { update(f.length().toString().toByteArray()) }
            val b = ByteArray(64 shl 10)
            java.io.RandomAccessFile(f, "r").use { r ->
                for (i in 1..16) { r.seek(maxOf(0L, f.length() * i / 16 - b.size)); val n = r.read(b); if (n > 0) md.update(b, 0, n) }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    /**
     * ⭐ Makes the MOSS pack once (`mossconv`, 2-6 min, ~12.2 GB written, measured 7.6 min on the PC through WSL): the two
     * lodestones files and the decoder context first. ⚠ Blocking.
     */
    /**
     * ⭐ MOSS's QNN decoder context is a v69 build: only an SM8450 / SM8475 fetches and runs it. ⚠ Round 2 (the S25,
     * 2026-12-14): the v69 context ran on a v79 HTP without an error and returned zeros, a flat grey picture; elsewhere
     * the engine decodes the latent itself (as [animaVaeFor] does for Anima's).
     */
    fun mossVaeOn(caps: DeviceProbe.Caps): Boolean = chip(caps)

    /**
     * ⚠ [cancelled] is asked during the 130 MB of downloads too: [cancelConversion] finds no converter then, so a Cancel was
     * lost and the 12 GB copy ran to its end.
     */
    fun prepareMoss(
        context: Context, model: File, caps: DeviceProbe.Caps = DeviceProbe.caps(),
        cancelled: () -> Boolean = { false }, onLine: (String) -> Unit = {},
    ): File {
        mossPack(model)?.let { return it }
        // A copy made from another file, or half made, goes first: its 12 GB are the room the new one needs.
        File(model, MOSS_PACK).deleteRecursively()
        // ⚠ Round 2: the originals stay (the user's rule), so the pack needs its own room: said before minutes of work.
        val free = runCatching { android.os.StatFs(model.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (free < MOSS_PACK_ROOM) throw NoRoom(
            "MOSS on the 8 Gen 1 NPU first makes a 12.2 GB copy of the model: free ${CustomModels.gbUp(MOSS_PACK_ROOM - free)} GB more and press Run again",
        )
        for (f in MOSS_EXTRA + listOfNotNull(MOSS_VAE.takeIf { mossVaeOn(caps) })) {
            val dest = if (f === MOSS_VAE) mossVae(context) else File(model, f.file)
            if (dest.length() == f.bytes) continue
            val part = File(dest.path + ".part")
            download(f.url, f.fallbackUrl, part, f.bytes, {}, cancelled)
            if (part.length() != f.bytes || !part.renameTo(dest)) {
                part.delete()
                // ⚠ Not the route failing (FIXREVIEW-1): a plain IOException here switched the route off.
                throw DownloadFailed("${f.file}: download incomplete")
            }
        }
        val out = File(model, MOSS_PACK).apply { deleteRecursively(); mkdirs() }
        try {
            if (isMossImport(model)) File(out, IMPORT_MARK).writeText(mossMark(model) ?: throw IOException("no dit.gguf in ${model.name}"))
            val lines = convert(listOf(LINKER, bin(context, "mossconv").absolutePath, "convert", mossSource(model, File(context.filesDir, "hexanima-src")).absolutePath, out.absolutePath), cancelled, out, MOSS_PACK_BYTES, onLine)
            if (mossPack(model) == null) throw IOException("mossconv failed: ${lines.takeLast(3).joinToString(" / ")}")
        } catch (e: Throwable) {
            out.deleteRecursively()
            throw e
        }
        Log.i(TAG, "converted ${model.name} into ${out.name}")
        return out
    }

    /**
     * ⭐ The one folder `mossconv` reads every file from: [model] itself, or, when it borrows some ([ModelSpec.partsFrom]), [links]
     * filled with symbolic links to them all. ⚠ App-private: `/sdcard` makes no links.
     */
    internal fun mossSource(
        model: File, links: File,
        link: (File, File) -> Unit = { to, at -> android.system.Os.symlink(to.absolutePath, at.absolutePath) },
    ): File {
        val spec = ModelCatalog.byId(model.name) ?: return model
        // ⚠ An import's entry lists no files: the names are SFT's, and what it lacks lies with its lender, or with that one's own.
        val at = if (spec.mossOnGen1) ModelCatalog.byId(MOSS_ID)!!.files.associate { it.name to importPart(spec, model, it.name) }
        else spec.files.associate { f -> f.name to (File(model, f.name).takeIf { it.isFile } ?: SharedFiles.resolve(model, f.name) ?: spec.lenderOf(model, f)) }
        if (at.all { (name, src) -> src == File(model, name) }) return model
        at.entries.firstOrNull { it.value == null }?.let { throw IOException("${it.key} is missing: press Repair on ${spec.label}") }
        links.deleteRecursively()
        links.mkdirs()
        for ((name, src) in at) link(src!!, File(links, name))
        for (f in MOSS_EXTRA) link(File(model, f.file), File(links, f.file))
        return links
    }

    private fun importPart(spec: ModelSpec, model: File, name: String): File? =
        spec.partFile(model, name) ?: spec.donorDirs(model).firstNotNullOfOrNull { d ->
            SharedFiles.resolve(d, name) ?: ModelCatalog.byId(d.name)?.let { s -> s.files.firstOrNull { it.name == name }?.let { s.lenderOf(d, it) } }
        }

    /** The converted Wan pack, beside the model's own files and removed with them. */
    const val WAN_PACK = "v69wan"

    /** `glue.bin` and one file a block, 5.1 GB (4,871 MiB, measured on the S25). */
    const val WAN_PACK_BYTES = 5_108_000_000L
    private const val WAN_BLOCKS = 30

    /** ...and 1 GB to spare, for the clip and whatever else the phone writes meanwhile. ⚠ A var for the harness only (`hexanima limits`). */
    @Volatile var WAN_PACK_ROOM = WAN_PACK_BYTES + 1_000_000_000L

    /** ⚠ Below this a clip is refused, not tried: it used up to 2.1 GB on the S25, and Android closes the app when it runs out. */
    @Volatile var WAN_MIN_FREE_RAM = 3_000_000_000L

    /** ⚠ Seconds a runner may say nothing before it is ended. A step took 5 to 8 s on the S25; a DSP that restarts never answers. */
    private const val WAN_SILENCE_S = 90

    /**
     * ⭐ A start picture on this route, and parts, which start on one. One step differs from our engine by 3.36 % where text to video
     * differs by 1.23 %: rounding on both sides of a harder clip, not a fault. The same clip in CI with the real weights gives 3.16 %
     * and 1.20 %; against float32 the runner is 2.55 % off and our own engine 1.83 % (wan-check 51209455673, `docs/ENGINE-PERF.md` §2k).
     */
    const val WAN_I2V = true

    /** Pure: the text of the finished mark, so a replaced `dit.gguf` makes a new pack. */
    private fun wanMark(dit: File) = "dit.gguf ${dit.length()}"

    /** The finished pack of [model]'s present `dit.gguf`, or null: half-made ones carry no mark. */
    fun wanPack(model: File): File? {
        val dit = SharedFiles.resolve(model, "dit.gguf") ?: return null
        val p = File(model, WAN_PACK)
        return p.takeIf {
            runCatching { File(it, ".done").readText().trim() }.getOrNull() == wanMark(dit) &&
                File(it, "glue.bin").isFile && (0 until WAN_BLOCKS).all { i -> File(it, "blk%02d.bin".format(i)).isFile }
        }
    }

    /**
     * ⭐ Makes the Wan pack once (`wanconv`, 12 to 14 s on the S25): its size is said before it starts ([onSay]), a [cancelled]
     * run or a failure leaves nothing behind. ⚠ Blocking.
     */
    fun prepareWan(
        context: Context,
        model: File,
        cancelled: () -> Boolean = { false },
        onSay: (String) -> Unit = {},
    ): File {
        wanPack(model)?.let { return it }
        val out = File(model, WAN_PACK).apply { deleteRecursively() }
        val dit = SharedFiles.resolve(model, "dit.gguf") ?: throw IOException("no dit.gguf in ${model.name}")
        val free = runCatching { android.os.StatFs(model.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (free < WAN_PACK_ROOM) throw NoRoom(
            "Wan on the 8 Gen 1 NPU first makes a 5.1 GB copy of the model: free ${CustomModels.gbUp(WAN_PACK_ROOM - free)} GB more and press Run again",
        )
        onSay("making a 5.1 GB copy of Wan for this phone's NPU, once; it is removed with the model")
        out.mkdirs()
        val t0 = System.currentTimeMillis()
        try {
            val lines = convert(listOf(LINKER, bin(context, "wanconv").absolutePath, dit.absolutePath, out.absolutePath), cancelled, out, WAN_PACK_BYTES) { l ->
                // "progress 7 31": a line every ten blocks is enough to see it move.
                val at = l.takeIf { it.startsWith("progress ") }?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: return@convert
                if (at in 1 until WAN_BLOCKS && at % 10 == 0) onSay("  $at of ${WAN_BLOCKS + 1} parts")
            }
            if (lines.lastOrNull()?.trim() != "done") throw IOException("wanconv failed: ${lines.takeLast(3).joinToString(" / ")}")
            File(out, ".done").writeText(wanMark(dit))
            if (wanPack(model) == null) throw IOException("wanconv left an incomplete copy")
        } catch (e: Throwable) {
            out.deleteRecursively()
            throw e
        }
        onSay("  the copy is ready, in ${(System.currentTimeMillis() - t0) / 1000} s")
        return out
    }

    /**
     * Runs a converter to its end and returns its last lines. ⚠ [cancelled] is asked while it works, not only between its
     * lines: the process is ended at once and a CancellationException leaves here.
     */
    internal fun convert(cmd: List<String>, cancelled: () -> Boolean, into: File? = null, bytes: Long = 0L, onLine: (String) -> Unit): List<String> {
        // ⚠ Cancelled during the downloads before it: not even started.
        if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled before the model was converted")
        convertCancelled = false
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        converter = p
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val reader = kotlin.concurrent.thread(name = "hexanima-convert") {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { l ->
                    synchronized(lines) { lines += l; if (lines.size > 40) lines.removeAt(0) }
                    onLine(l)
                }
            }
        }
        var ticks = 0
        while (!p.waitFor(200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            // ⭐ Told by what is on disk, once a second: `mossconv` and `animaconv` say nothing while they work.
            if (into != null && bytes > 0 && ticks++ % 5 == 0) runCatching {
                onCopied((into.walk().filter { it.isFile }.sumOf { it.length() }.toDouble() / bytes).toFloat().coerceIn(0f, 1f))
            }
            if (convertCancelled) { BackendProcess.end(p, graceMs = 2_000); continue }
            if (!cancelled()) continue
            BackendProcess.end(p, graceMs = 2_000)
            converter = null
            reader.join(2_000)
            throw kotlinx.coroutines.CancellationException("cancelled while the model was being converted")
        }
        reader.join(2_000)
        converter = null
        if (into != null) runCatching { onCopied(null) }
        if (convertCancelled) throw ConversionCancelled()
        val last = synchronized(lines) { lines.toList() }
        if (p.exitValue() != 0) throw IOException("the converter failed (exit ${p.exitValue()}): ${last.filter { it.isNotBlank() }.takeLast(3).joinToString(" / ")}")
        return last
    }

    /**
     * ⭐ The engine's environment for Wan on the route (engine `dit/230`): `wanrun` through the linker on [pack], everything else on
     * the CPU. The kernels are found through the launch's own ADSP_LIBRARY_PATH, which `wanrun` inherits.
     */
    /**
     * ⭐ The folder the engine and `wanrun` pass their files through, made again when it is gone. ⚠⚠ Asked before EVERY clip
     * ([com.abrah.nightmare.npu.WanVideoNode]), not only at the launch: it is in the cache, which Clean temp files and Android empty
     * while the backend stays up, and then every Run failed with "the text failed ()" until the app was restarted.
     */
    fun wanWork(context: Context): File = File(context.cacheDir, "hexanima-wan").apply { mkdirs() }

    fun wanEnv(context: Context, pack: File): Map<String, String> {
        val work = wanWork(context)
        return wanVaeEnv(dir(context), BackendProcess.runtimeDir(context), DeviceProbe.caps()) + mapOf(
            "NM_WAN_EXTERN" to bin(context, "wanrun").absolutePath,
            "NM_WAN_PACK" to pack.absolutePath,
            "NM_WAN_WORK" to work.absolutePath,
            "NM_MOSS_WORK" to work.absolutePath,
            "NM_MOSS_LINKER" to LINKER,
            "NM_MOSS_TIMEOUT" to "$WAN_SILENCE_S",
            "NM_DIT_BACKEND" to BlankDiagnosis.CPU_ALL,
        )
    }

    /**
     * ⭐ Wan's decoder on the NPU (engine `dit/232`): `wanvae` and this chip's context of TAEHV `taew2_2`, one 512 px tile whatever the
     * clip's size, both from `wan-vae.yml`. The 8 Gen 1's decode on the CPU is the clip's longest stage. The engine compares a phone's first
     * clip with the CPU's decode and falls back to it on any failure; without these files it decodes on the CPU as before.
     * v69 for the route, checked on Qualcomm's emulated DSP; v79 only for the S25's tests.
     */
    val WAN_VAERUN = WanFile("libwanvae.so", 804_496L, "370f1a93d115794d4f2df347a2b050dd415bd2ac693da3a3a791790456b0b58f")
    val WAN_VAE = WanFile("wan_vae_32x32_v69.bin", 20_663_624L, "e93a75350a1f6c5b373e5d99c170d3d8253bb9b0a06ea91f3c4e5e9e03e0035b")
    val WAN_VAE_V79 = WanFile("wan_vae_32x32_v79.bin", 20_766_024L, "8b263f4ff5d025c41e95d169608bf812d767e7a04a9f8919c6bf612e2d3040ad")

    /** A file of the [WAN_VAE_RELEASE] release, by its exact bytes: one of them is run. */
    data class WanFile(val file: String, val bytes: Long, val sha256: String) {
        val url get() = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/$WAN_VAE_RELEASE/$file"
    }
    const val WAN_VAE_RELEASE = "hexanima-wanvae-1"

    fun wanVaeFor(caps: DeviceProbe.Caps): WanFile? = when {
        chip(caps) -> WAN_VAE
        caps.known && caps.arch == 79 -> WAN_VAE_V79
        else -> null
    }

    /** What [wanEnv] adds when both files are here, else nothing. ⚠ Pure but for the file sizes. */
    fun wanVaeEnv(dir: File, runtime: File, caps: DeviceProbe.Caps): Map<String, String> {
        val ctx = wanVaeFor(caps)?.takeIf { !animaVaeOff } ?: return emptyMap()
        if (listOf(ctx, WAN_VAERUN).any { File(dir, it.file).length() != it.bytes }) return emptyMap()
        return mapOf(
            "NM_WAN_VAERUN" to File(dir, WAN_VAERUN.file).absolutePath,
            "NM_WAN_VAE_CTX" to File(dir, ctx.file).absolutePath,
            "NM_WAN_QNN_DIR" to runtime.absolutePath,
        )
    }

    /** ⭐ Fetches them (22 MB) once, best effort like [ensureAnimaVae]: a failure is logged and the CPU decodes. ⚠ Blocking. */
    fun ensureWanVae(context: Context, caps: DeviceProbe.Caps = DeviceProbe.caps(), cancelled: () -> Boolean = { false }, onSay: (String) -> Unit = {}) {
        val missing = listOf(wanVaeFor(caps) ?: return, WAN_VAERUN).filter { File(dir(context), it.file).length() != it.bytes }
        if (missing.isNotEmpty()) onSay("downloading Wan's decoder for this phone's NPU, ${missing.sumOf { it.bytes } / 1_000_000} MB, once")
        for (f in missing) {
            val dest = File(dir(context), f.file)
            val part = File(dest.path + ".part")
            try {
                download(f.url, null, part, f.bytes, {}, cancelled)
                if (part.length() != f.bytes || sha256(part) != f.sha256 || !part.renameTo(dest)) throw IOException("${f.file}: not the release's file")
            } catch (e: ModelInstaller.Cancelled) {
                // ⚠ As the converter's cancel: any other exception here would turn the route off ([BackendProcess]'s routeFailure).
                throw kotlinx.coroutines.CancellationException("cancelled while Wan's decoder was being downloaded")
            } catch (e: Exception) {
                part.delete()
                if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled while Wan's decoder was being downloaded")
                Log.w(TAG, "Wan's decoder: ${e.message}; the CPU decodes")
                return
            }
        }
    }

    /**
     * ⚠ Pure: why the newest Wan clip's runner failed, from the engine's log, or null (engine `dit/230`'s error line). ⚠ Only
     * the newest request's lines: the engine outlives a failed runner, and an older clip's failure was blamed for a later one.
     */
    fun wanFailure(lines: Iterable<String>): String? =
        lines.toList().takeLastWhile { "Video Rcvd: P:" !in it }.lastOrNull { "wan extern:" in it && " failed (" in it }?.substringAfter("wan extern: ")?.substringBefore("; its log:")

    /** ⭐ Every runner the asset holds: an unpack missing one (an older sideloaded build) is fetched again. */
    val RUNNERS = listOf("animad", "megarun", "animaconv", "mossrun", "lorafold", "mossconv", "vaerun", "vaetile", "wanrun", "wanconv")

    // ⚠ Round 2 (the S25, 2026-12-14): a Round 1 sideload stamped with [URL] had no `vaerun`, so the NPU decoder was never
    // offered and the CPU decoded with no word why. Every runner is checked, not just `animad`.
    /**
     * ⭐ Whether a launch has its files: Wan's ([wan]), or Anima's and MOSS's. ⚠ The two ask for different ones: Wan never reads
     * Anima's decoder ([TAEW21], 22.6 MB), and Anima and MOSS run on the release before Wan's, so an update downloads nothing
     * they need and a phone that is offline goes on rendering. [imports]: an imported MOSS, which only the newest release converts.
     */
    fun isInstalled(context: Context, wan: Boolean = false, imports: Boolean = false): Boolean =
        runnersHere(context, wan, imports) && (wan || taeFile(context).length() == TAEW21.bytes)

    private val WAN_RUNNERS = setOf("wanrun", "wanconv")

    private fun runnersHere(context: Context, wan: Boolean, imports: Boolean): Boolean {
        val from = runCatching { stamp(context).readText().trim() }.getOrNull()
        return (from == URL || !imports && (from == URL_BEFORE_IMPORTS || !wan && from == URL_BEFORE_WAN)) && RUNNERS.all { (!wan && it in WAN_RUNNERS) || bin(context, it).isFile }
    }

    fun taeFile(context: Context): File = File(dir(context), TAEW21.file)

    private val installLock = Any()

    /** ⚠ Blocking. What [isInstalled] misses: the asset (2.3 MB) and, not for [wan], TAEHV (22.6 MB), each through a `.part`, length- and hash-checked. */
    fun install(context: Context, wan: Boolean = false, imports: Boolean = false, onSay: (String) -> Unit = {}, isCancelled: () -> Boolean = { false }) =
        synchronized(installLock) {
            if (isInstalled(context, wan, imports)) return@synchronized
            if (BYTES <= 0) throw IOException("$LABEL: this build names no release asset")
            val d = dir(context).apply { mkdirs() }
            onSay("downloading this phone's NPU files, once")
            if (!runnersHere(context, wan, imports)) {
                val zip = File(d, "hexanima.zip.part")
                download(HF_URL, URL, zip, BYTES, {}, isCancelled)
                if (zip.length() != BYTES || sha256(zip) != SHA256) {
                    val got = zip.length()
                    zip.delete()
                    throw DownloadFailed("$LABEL: downloaded $got bytes that are not the release's ($BYTES)")
                }
                installFrom(context, zip)
            }
            val tae = taeFile(context)
            if (!wan && tae.length() != TAEW21.bytes) {
                val part = File(tae.path + ".part")
                download(TAEW21.url, TAEW21.fallbackUrl, part, TAEW21.bytes, {}, isCancelled)
                if (part.length() != TAEW21.bytes || !part.renameTo(tae)) {
                    part.delete()
                    throw DownloadFailed("${TAEW21.file}: download incomplete")
                }
            }
        }

    /**
     * ⭐ Unpacks an asset (downloaded, or pushed by the harness's `hexanima_sideload` before the release exists) into
     * [dir], replacing the old one only once the new one is whole.
     */
    fun installFrom(context: Context, zip: File) = synchronized(installLock) {
        val d = dir(context)
        val tmp = File(d, "unpack.tmp").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val name = e.name.removePrefix("./")
                if (e.isDirectory || name.contains("..")) continue
                val out = File(tmp, name).apply { parentFile?.mkdirs() }
                out.outputStream().use { zin.copyTo(it) }
            }
        }
        if (!File(tmp, "bin/libanimad.so").isFile) throw IOException("$LABEL: ${zip.name} holds no runners")
        for (sub in listOf("bin", "dsp")) File(d, sub).deleteRecursively()
        for (sub in listOf("bin", "dsp")) File(tmp, sub).takeIf { it.exists() }?.renameTo(File(d, sub))
        tmp.deleteRecursively()
        zip.delete()
        stamp(context).writeText(URL)
        Log.i(TAG, "installed $LABEL into $d")
    }

    /**
     * ⭐ The engine's environment for MOSS on the route (engine `dit/110`): `mossrun` on the pack, `lorafold` for a
     * person's LoRA, and the decoder context through `vaetile` on the QNN runtime this phone already has.
     */
    fun mossEnv(context: Context, model: File, pack: File, caps: DeviceProbe.Caps = DeviceProbe.caps()): Map<String, String> {
        val work = File(context.cacheDir, "hexanima-moss").apply { mkdirs() }
        val runtime = BackendProcess.runtimeDir(context)
        return buildMap {
            put("NM_MOSS_EXTERN", bin(context, "mossrun").absolutePath)
            put("NM_MOSS_LINKER", LINKER)
            put("NM_MOSS_PACK", pack.absolutePath)
            put("NM_MOSS_WORK", work.absolutePath)
            put("NM_MOSS_LD", listOf(runtime.absolutePath, "/system/lib64", "/vendor/lib64").joinToString(":"))
            put(
                "NM_MOSS_ADSP",
                listOf(skelDir(context, "moss", caps).absolutePath, runtime.absolutePath, "/vendor/lib/rfsa/adsp", "/vendor/dsp/cdsp", "/dsp")
                    .joinToString(";"),
            )
            put("NM_MOSS_LORAFOLD", bin(context, "lorafold").absolutePath)
            put("NM_MOSS_OWN_LORA", ModelCatalog.byId(model.name)?.ownLora ?: ModelCatalog.MOSS_SFT_LORA)
            // ⚠ One runner on the DSP at a time (design §4f): mossrun stops before vaetile decodes; it reloads next render.
            put("NM_MOSS_VAE_EXCLUSIVE", "1")
            mossVae(context).takeIf { mossVaeOn(caps) && it.length() == MOSS_VAE.bytes && bin(context, "vaetile").isFile }?.let {
                put("NM_MOSS_VAETILE", bin(context, "vaetile").absolutePath)
                put("NM_MOSS_VAE_CTX", it.absolutePath)
                put("NM_MOSS_QNN_DIR", runtime.absolutePath)
            }
            put("NM_DIT_BACKEND", BlankDiagnosis.CPU_ALL)
            // ⭐ GitHub #209: the step previews ([MossPreview]). ⚠ Costs `mossrun` one small write a step, so only where they show.
            MossPreview.load(context)
            MossPreview.file = File(work, "preview.raw").also { put("NM_MOSS_PREVIEW", it.absolutePath) }
        }
    }

    /** The model folder's converted tiles, or null when they are not all there. */
    fun animaTiles(model: File): File? {
        val t = File(model, ANIMA_TILES)
        val n = (0 until 40).count { File(t, "blk%02d.bin".format(it)).isFile }
        return t.takeIf { File(it, "small.bin").isFile && (n == 28 || n == 40) && File(it, ".done").isFile }
    }

    /**
     * ⭐ Makes the tiles once (`animaconv`, ~20 s for 28 blocks on their 12T Pro): from the import's `dit.safetensors`
     * when it has one (BF16/F16/F32), else the model's `dit.gguf` (Q8_0 maps onto the tiles exactly). ⚠ Blocking.
     * Needs 2.6 GB (2B) or 3.6 GB (2.9B) free.
     */
    fun prepareAnima(context: Context, model: File, cancelled: () -> Boolean = { false }, onLine: (String) -> Unit = {}): File {
        animaTiles(model)?.let { return it }
        val src = listOf("dit.safetensors", "dit.gguf").map { File(model, it) }.firstOrNull { it.isFile }
            ?: throw IOException("no dit.gguf or dit.safetensors in ${model.name}")
        val out = File(model, ANIMA_TILES).apply { deleteRecursively(); mkdirs() }
        val stub = File(out, "stub.part")
        try {
            val cmd = listOf(LINKER, bin(context, "animaconv").absolutePath, "convert", src.absolutePath, out.absolutePath, stub.absolutePath)
            // ⚠ The tiles are about as big as what they are made from.
            val lines = convert(cmd, cancelled, out, src.length(), onLine)
            stub.delete()
            if (lines.lastOrNull()?.trim() != "done") throw IOException("animaconv failed: ${lines.takeLast(3).joinToString(" / ")}")
        } catch (e: Throwable) {
            out.deleteRecursively()
            throw e
        }
        File(out, ".done").writeText(src.name)
        Log.i(TAG, "converted ${model.name}/${src.name} into ${out.name}")
        return out
    }

    /**
     * ⭐ The engine's environment for the route (`dit/109`): `animad` through the linker, its tiles, the DSP search path
     * with the Anima skel first, the low-memory streaming mode HexAnima 1.8.3 always sets, and the text encoder and the
     * tiny decoder on the CPU, so no HTP session of ours opens beside `megarun`'s.
     */
    fun animaEnv(context: Context, model: File, tiles: File, caps: DeviceProbe.Caps = DeviceProbe.caps()): Map<String, String> {
        val work = File(context.cacheDir, "hexanima").apply { mkdirs() }
        val skel = skelDir(context, "anima", caps)
        return buildMap {
            put("NM_ANIMA_EXTERN", bin(context, "animad").absolutePath)
            put("NM_ANIMA_LINKER", LINKER)
            put("NM_ANIMA_SMALL", File(tiles, "small.bin").absolutePath)
            put("NM_ANIMA_WORK", work.absolutePath)
            put("NM_ANIMA_LD", "/system/lib64:/vendor/lib64")
            put("NM_ANIMA_ADSP", listOf(skel.absolutePath, "/vendor/lib/rfsa/adsp", "/vendor/dsp/cdsp", "/dsp").joinToString(";"))
            put("NM_ANIMA_LORA", File(work, "lora.txt").also { loraFile = it; if (!it.isFile) it.writeText("") }.absolutePath)
            put("ANIMAD_HOME", work.absolutePath)
            put("ANIMAD_HMXDIR", tiles.absolutePath)
            put("ANIMAD_BIN", File(dir(context), "bin").absolutePath)
            put("ANIMAD_LINKER", LINKER)
            put("ANIMAD_NOMLOCK", "1")
            put("ANIMAD_ECHO", "1")
            put("ANIMA_NOPREVIEW", "1")
            put("MEGA_STREAM", "1")
            put("MEGA_LORA_CACHE", File(work, "lcache").absolutePath)
            put("NM_DIT_BACKEND", BlankDiagnosis.CPU_ALL)
            taeFile(context).takeIf { it.length() == TAEW21.bytes }?.let { put("NM_DIT_TAESD", it.absolutePath) }
            // ⭐ The decoder on the NPU (`dit/112`): the context, `vaerun`, and the QNN runtime this phone already has.
            // An engine without 112 ignores these and decodes on the CPU.
            animaVae(context, caps)?.takeIf { !animaVaeOff && bin(context, "vaerun").isFile }?.let {
                put("NM_ANIMA_VAERUN", bin(context, "vaerun").absolutePath)
                put("NM_ANIMA_VAE_CTX", it.absolutePath)
                put("NM_ANIMA_QNN_DIR", BackendProcess.runtimeDir(context).absolutePath)
            }
        }
    }

    /**
     * ⭐ The render's DiT LoRAs for `megarun`'s fold (`MEGA_LORA`, "file*strength|..."), written where `dit/109` reads
     * it before each call: a changed list restarts `animad`, which folds the new set once and caches it.
     */
    fun writeLoras(loras: List<Pair<File, Float>>) {
        val f = loraFile ?: return
        f.parentFile?.mkdirs()
        f.writeText(loras.joinToString("|") { (lf, s) -> "${lf.absolutePath}*$s" })
    }

    /** Where [animaEnv] told the engine to read the LoRA list; set at launch. */
    @Volatile
    private var loraFile: File? = null

    /** The runners' logs (`animad.log`, `mossrun`'s, `wanrun`'s), last lines of each, for the error report and the harness. */
    fun runnerLogs(context: Context, lines: Int = 40): List<String> =
        listOf("hexanima", "hexanima-moss", "hexanima-wan").flatMap { d ->
            File(context.cacheDir, d).listFiles().orEmpty().filter { it.name.endsWith(".log") }.sortedBy { it.name }.flatMap { f ->
                runCatching { f.readLines().takeLast(lines).map { "[${f.name}] $it" } }.getOrDefault(emptyList())
            }
        }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
