package com.abrah.nightmare.music

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Log
import com.abrah.nightmare.RunFacts
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Ops
import com.abrah.nightmare.Port
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.Value
import com.abrah.nightmare.Widget
import com.abrah.nightmare.npu.AudioMux
import com.abrah.nightmare.npu.VideoWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * ⭐⭐ **Music** ([MusicEngine]): the wired Prompt describes the music
 * (style, instruments, mood, voice), the node holds the lyrics, the length and the optional tempo and key, and
 * ACE-Step 1.5 turbo makes the song on the NPU ([MusicEngine], [MusicModel]).
 *
 * ⭐ Its result is a CLIP, not a new kind of value: a waveform cover whose playhead moves with the song, the song as its
 * soundtrack (AAC). So Results keeps, plays, shares and saves it as it does every clip, with no new player, and the
 * Output node takes it as it is.
 *
 * ⚠ `appSide = false`: a render is 30 s to 2.5 min of NPU, so it must never run for a preview ([NodeType.appSide]).
 * ⚠ No context key: the engine is its own process per render, not the backend; the backend is unloaded first only
 * when memory is short ([freeMemoryFor]), as picture to prompt does.
 */
object MusicNode : NodeType {

    private const val TAG = "MusicNode"

    override val name = "music.sample"
    override val version = "1"
    const val LYRICS = "lyrics"
    const val SECONDS = "seconds"
    const val BPM = "bpm"
    const val KEY = "key"
    const val PLANNER = "planner"
    const val STEPS = "steps"
    const val MP3 = "mp3"
    const val SCORE = "score"
    const val COVER = "cover"
    const val MODEL = "model"
    const val TURBO = "turbo"
    const val XL = "xl"
    const val YUE = "yue2"
    const val FLASH = "flash"

    /** ⭐ The slowest Tempo the request takes: a lower one runs at this, never as Auto (review knob-parity-8). */
    const val BPM_MIN = 30

    /**
     * ⭐ The knobs a model does not read, hidden on the page (`hiddenKnob`): YuE2 has no tempo or key in its request.
     * ⭐ ACE-Music V1 Flash reads the lyrics, length, seed and steps: it plans tempo, key and structure itself
     * (there is no planner to turn off) and takes no score, cover or LoRA. ⭐ ACE-Step 1.5 XL takes no LoRA either: the
     * ACE-Step LoRAs are made for the 2B (`docs/MUSIC.md`), so its row is hidden and [requestOf] sends none (the owner,
     * 2026-12-24); the param is kept, so switching back to the 2B shows it again. Every other knob is the same control
     * with the same values for every model (the owner, 2026-12-19; the table is `docs/MUSIC.md` §11).
     */
    fun unusedKnobs(model: String?): Set<String> = when {
        isFlash(model) -> setOf(BPM, KEY, PLANNER, SCORE, COVER, com.abrah.nightmare.SdSampler.LORAS)
        isYue(model) -> setOf(BPM, KEY)
        model == XL -> setOf(SCORE, COVER, com.abrah.nightmare.SdSampler.LORAS)
        else -> setOf(SCORE, COVER)
    }

    /** ⭐ ACE-Music V1 Flash ([MusicModel.FLASH_FILES]). */
    fun isFlash(model: String?): Boolean = model == FLASH

    /** ⭐ YuE2: the shipped one or an imported YuE2 GGUF ([MusicImports]). */
    fun isYue(model: String?): Boolean = model == YUE || MusicImports.kindOfId(model) == MusicImports.Kind.YUE

    /**
     * ⚠ Pure: the download a Music node with [model] needs before it runs ([com.abrah.nightmare.NeedsDownload]), or
     * null. ⭐ YuE2 needs only its own files: it asked for ACE-Step's 4.4 GB first (Saved #8958). ⚠ XL on a chip it does
     * not fit asks nothing: the run says why ([XL_NOT_HERE]) rather than fetching 5.3 GB it cannot use (GitHub #185).
     */
    internal fun downloadFor(
        model: String?, ace: Boolean, xl: Boolean, yue: Boolean, xlRuns: Boolean,
        flash: Boolean = false, flashRuns: Boolean = false, yueRuns: Boolean = true, yueVae: Boolean = yue,
    ): String? = when {
        // ⭐ Flash is one file of its own; ⚠ on a chip it may not run on it asks nothing ([FLASH_NEEDS_NPU] says why).
        isFlash(model) -> com.abrah.nightmare.NeedsDownload.MUSIC_FLASH.takeIf { flashRuns && !flash }
        // ⭐ An imported YuE2 runs with the shipped one's VAE, an imported ACE DiT with ACE's text encoder, VAE and planner.
        isYue(model) -> if (yueRuns) yueDownload(model == YUE, yue, yueVae) else null
        else -> when (model) {
            XL -> com.abrah.nightmare.NeedsDownload.MUSIC_XL.takeIf { xlRuns && !xl }
            else -> com.abrah.nightmare.NeedsDownload.MUSIC.takeIf { !ace }
        }
    }

    /**
     * ⚠ Pure: whether this chip runs [model] (a Model value: a shipped one or an import's id), by the run's own gates
     * ([MusicModel.flashRuns], [MusicModel.xlRuns], [MusicModel.yueRuns]). ACE-Step 1.5 and an imported one run everywhere.
     * ⭐ The one answer the node's Model list ([modelsOffered]) and the model's card in Models
     * ([com.abrah.nightmare.ui.musicCardOffer]) both show.
     */
    fun runsOn(model: String?, caps: DeviceProbe.Caps): Boolean = when {
        // ⭐ Cores without the int8 matrix instructions: only ACE-Step 1.5 has a build for them ([MusicEngine.MUSIC_V82]); XL there has never been run.
        !com.abrah.nightmare.CpuFeatures.hasI8mm && (isFlash(model) || isYue(model) || model == XL) -> false
        // ⚠ ...and cores older than that build's (no dotprod or no fp16) have none at all.
        !MusicEngine.startsHere(MusicEngine.MAIN) -> false
        isFlash(model) -> MusicModel.flashRuns(caps.arch, caps.known, caps.musicNpuWrong)
        isYue(model) -> MusicModel.yueRuns(caps.arch, caps.musicNpuWrong, caps.musicInt8)
        model == XL -> MusicModel.xlRuns(caps.arch, caps.known, caps.musicNpuWrong)
        else -> true
    }

    /** ⚠ Pure: whether this chip runs YuE2's covers ([MusicModel.coversRun]): not where YuE2 itself is made in INT8. */
    fun coversOn(caps: DeviceProbe.Caps): Boolean = MusicEngine.startsHere(MusicEngine.TRANSCRIBE) && MusicModel.coversRun(caps.arch, caps.musicNpuWrong)

    /** ⚠ Pure: whether the page shows YuE2's Cover: where covers run ([coversOn]), and wherever one is set, so it can be cleared. */
    fun showsCover(params: Map<String, String>, caps: DeviceProbe.Caps): Boolean =
        isYue(params[MODEL]) && (coversOn(caps) || !params[COVER].isNullOrBlank())

    /**
     * ⚠ Pure: the Model choices this chip runs ([runsOn]), as the Models tab shows them. The node's [current] value always
     * stays, as the video Model chooser keeps its node's type (review knob-parity-1: an 8 Gen 3 was offered Flash, and the
     * run refused it).
     */
    fun modelsOffered(ids: List<String>, current: String?, caps: DeviceProbe.Caps): List<String> =
        ids.filter { id -> id == current || runsOn(id, caps) }

    /**
     * ⚠ Pure: whether [model]'s card in Models says "it does not run on this phone: this chip's NPU gets the sound wrong"
     * (`music_not_here`). Only for a model this chip does not run ([runsOn]), and only where that NPU is the whole reason:
     * - YuE2 and an imported YuE2 wherever they do not run, [installed] or not ([MusicModel.yueRuns]); its covers by [coversOn].
     * - XL once it is installed (review round four): its card has no Use there and said nothing. Not installed, it keeps
     *   "this device cannot run it" alone. [MusicModel.xlRuns] refuses a known chip for that NPU and nothing else.
     * - Flash once it is installed, and only where that NPU is wrong. ⚠ It is also refused below v79 and on a chip nobody knows
     *   ([MusicModel.flashRuns]), where the sentence would not be true: there its card says "this device cannot run it".
     * ACE-Step 1.5 and an imported one run everywhere.
     */
    fun saysNotHere(model: String?, caps: DeviceProbe.Caps, installed: Boolean): Boolean = when {
        runsOn(model, caps) -> false
        !com.abrah.nightmare.CpuFeatures.hasI8mm -> false  // the processor, not the NPU: "this device cannot run it"
        isYue(model) -> true
        model == XL -> installed
        isFlash(model) -> installed && MusicModel.npuWrong(caps.arch, caps.musicNpuWrong)
        else -> false
    }

    /**
     * ⚠ Pure: whether [model] runs on the processor here because this chip's NPU gets the sound wrong (`music_on_cpu`): ACE-Step 1.5
     * and an imported one, on a chip whose fp16 is wrong AND whose INT8 route is off ([Route.INT8]). ⭐ The 8s chips and the 7 Gen 4
     * said so until their songs moved to INT8.
     */
    fun saysOnCpu(model: String?, caps: DeviceProbe.Caps): Boolean =
        runsOn(model, caps) && routeOf(model, caps) == Route.CPU && routeKey(caps).isNotEmpty()

    /**
     * ⭐ ...and because the engine has no file for this NPU (`music_cpu_only`): the 8 Elite Gen 6 (v85), the 8 Gen 1, a chip nobody
     * knows. ⚠ That NPU is not wrong, so the sentence does not say so. Such a phone was told "on the NPU" and nothing else (2026-12-26).
     */
    fun saysCpuOnly(model: String?, caps: DeviceProbe.Caps): Boolean =
        runsOn(model, caps) && chipDevice(caps) == "CPU" && routeKey(caps).isEmpty()

    /** ⚠ Pure: the run log's line about it, or null where the song is made on the NPU, in INT8 ([route]) too. */
    internal fun cpuLine(caps: DeviceProbe.Caps?, route: Route = chipRoute(caps)): String? = when {
        route != Route.CPU -> null
        routeKey(caps).isNotEmpty() -> ON_CPU
        else -> CPU_ONLY
    }

    /**
     * ⚠ Pure: YuE2's download, or null: the shipped model needs both its files ([yue]), an import only the VAE ([yueVae]),
     * since it is the backbone itself (review music-4: an import asked for the 3.8 GB YuE2 3B it never reads).
     */
    internal fun yueDownload(shipped: Boolean, yue: Boolean, yueVae: Boolean): String? =
        if (shipped) com.abrah.nightmare.NeedsDownload.MUSIC_YUE.takeIf { !yue }
        else com.abrah.nightmare.NeedsDownload.MUSIC_YUE_VAE.takeIf { !yueVae }

    /** ⭐ The Model choice in words ("ACE-Step 1.5 XL"), never the stored id ("xl"). */
    fun modelLabel(id: String): String = when (id) {
        XL -> MusicModel.XL_LABEL
        YUE -> MusicModel.YUE_LABEL
        FLASH -> MusicModel.FLASH_LABEL
        TURBO -> MusicModel.LABEL
        else -> MusicImports.nameOf(id)?.removeSuffix(".gguf") ?: id
    }

    /**
     * ⭐ The lengths offered, in seconds: 3 min is the longest measured on the S25 (2 min 26 s, `docs/MUSIC.md` §0b).
     * 90 and 150 too (TG-050, a tester: "60 s to 120 s is a big gap"). ⭐ One list for every model: ACE-Music V1 Flash
     * makes 180 s in the same memory as 60 (§10h).
     */
    val LENGTHS = listOf("10", "30", "60", "90", "120", "150", "180")
    const val DEFAULT_SECONDS = "30"

    override val inputs = listOf(Port("prompt", "PROMPT"))
    override val outputs = listOf(Port("video", "VIDEO"))
    override val category = "generate"
    override val paletteName = "Music"
    override val defaultId = "music"
    override val about = "a song from a description and lyrics, with ACE-Step 1.5 on the NPU"
    override val showsResult = false
    override val appSide = false
    override val prose = listOf(LYRICS)
    override fun titleFor(node: Node): String = "Music"

    // ⚠ A getter: the Model choices grow with the user's imports ([MusicImports.ids], P3).
    override val widgets get() = listOf(
        // ⭐ The DiT: the 2B turbo, or XL turbo, a separate 5.3 GB download (Saved #8745); then any imported music GGUF.
        Widget(MODEL, "string", TURBO, options = listOf(TURBO, XL, YUE, FLASH) + MusicImports.ids),
        Widget(LYRICS, "string", "", hintRes = R.string.hint_music_lyrics, noteRes = R.string.hint_music_lyrics_short),
        Widget(SECONDS, "string", DEFAULT_SECONDS, options = LENGTHS, hintRes = R.string.hint_music_seconds, noteRes = R.string.hint_music_seconds_short),
        // ⭐ 1 to 29 run at 30, and the slider says so ([BPM_MIN], review knob-parity-8).
        Widget(BPM, "int", "0", 0.0, 300.0, hintRes = R.string.hint_music_bpm, leastAboveZero = BPM_MIN),
        Widget(KEY, "string", MusicAudio.AUTO_KEY, options = MusicAudio.KEYS, hintRes = R.string.hint_music_key),
        Widget("seed", "int", "0", hintRes = R.string.hint_seed),
        // ⭐ Testers' asks (Saved #8752-8754): skip the planner, the steps, and the song as an MP3 file.
        Widget(PLANNER, "bool", "true", hintRes = R.string.hint_music_planner),
        // ⭐ 0 = the model's own: 8 for ACE-Step, 32 for YuE2 (the user, 2026-12-09: params by the exact model). It was 8 for
        // every model, so YuE2 ran a quarter of its steps.
        Widget(STEPS, "int", "0", 0.0, MusicAudio.STEPS_MAX.toDouble(), hintRes = R.string.hint_music_steps),
        Widget(MP3, "bool", "false", hintRes = R.string.hint_music_mp3),
        // ⭐ P4: YuE2's score (ABC), which replaces its planning stage when filled; each YuE2 run with it empty says the
        // score it wrote in the run log, to copy here, edit and run again. Hidden for ACE-Step ([unusedKnobs]).
        Widget(SCORE, "string", "", hintRes = R.string.hint_music_score),
        // ⭐ P4: a song (a content URI) YuE2 sings the words to: transcribed into its score first ([renderYue]); drawn as
        // a song picker ([com.abrah.nightmare.canvas.SongPicker]). A Score typed in wins over it.
        Widget(COVER, "string", ""),
        // ⭐ P2: the image nodes' LoRA picker (drawn at the top of the page, [com.abrah.nightmare.canvas.NodeInspector]);
        // ACE-Step takes one, YuE2 stacks them ([MusicAudio.Request.loras]).
        Widget(com.abrah.nightmare.SdSampler.LORAS, "string", "", hintRes = R.string.hint_music_loras),
    )

    override fun contextKey(node: Node): ContextKey? = null

    /** ⚠ Pure: a node's request, from its params and the wired prompt. */
    fun requestOf(p: Map<String, String>, caption: String): MusicAudio.Request = MusicAudio.Request(
        caption = caption,
        lyrics = p[LYRICS].orEmpty(),
        seconds = (p[SECONDS]?.toDoubleOrNull()?.toInt() ?: DEFAULT_SECONDS.toInt())
            .coerceIn(5, LENGTHS.last().toInt()),
        seed = com.abrah.nightmare.clipSeedOf(p["seed"]),
        bpm = p[BPM]?.toIntOrNull()?.let { if (it in 1 until BPM_MIN) BPM_MIN else it }?.takeIf { it in BPM_MIN..300 } ?: 0,
        key = MusicAudio.keyOf(p[KEY]),
        planner = p[PLANNER] != "false",
        steps = MusicAudio.stepsFor(p[STEPS]?.toDoubleOrNull()?.toInt(), isYue(p[MODEL]), isFlash(p[MODEL])),
        mp3 = p[MP3] == "true",
        xl = p[MODEL] == XL,
        yue = isYue(p[MODEL]),
        imported = MusicImports.nameOf(p[MODEL]),
        score = p[SCORE].orEmpty().takeIf { isYue(p[MODEL]) }.orEmpty(),
        cover = p[COVER].orEmpty().takeIf { isYue(p[MODEL]) }.orEmpty(),
        loras = com.abrah.nightmare.LoraSpec.parse(p[com.abrah.nightmare.SdSampler.LORAS]).map { it.name to it.strength }
            .let { if (isFlash(p[MODEL]) || p[MODEL] == XL) emptyList() else if (isYue(p[MODEL])) it else it.take(1) },
        flash = isFlash(p[MODEL]),
    )

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val android = ctx.android ?: throw IllegalStateException("node \"${node.id}\": Music needs the phone")
        val prompt = inputs["prompt"] as? Value.Prompt
            ?: throw IllegalArgumentException("node \"${node.id}\": wire a Prompt into it: the prompt describes the music")
        val caption = prompt.positive.trim()
        require(caption.isNotEmpty()) { "node \"${node.id}\": the prompt is empty. Describe the music: style, instruments, mood, voice" }
        val params = effectiveParams(node)
        // ⚠ An imported model's kind is read from its header ([MusicImports.kinds]); a process started for a run
        // (OpService, a restart) has not read them yet.
        if (MusicImports.nameOf(params[MODEL]) != null && MusicImports.kinds.isEmpty()) MusicImports.refresh(android)
        val req = requestOf(params, caption)
        if (!req.yue && !req.flash && !req.xl && com.abrah.nightmare.LoraSpec.parse(params[com.abrah.nightmare.SdSampler.LORAS]).size > 1) {
            ctx.say("  ACE-Step takes one LoRA: only ${req.loras.first().first} is used")
        }
        return render(android, req, ctx.images, ctx.say) { ctx.onProgress(it) }
    }

    /** ⭐ The cover: square, small (a picture to look at while the song plays), 4 frames a second for the playhead. */
    const val SIDE = 512
    const val FPS = 4

    /** ⚠ Harness only: ace-synth's device, overriding [deviceFor] ("CPU" for the CPU A/B). */
    @Volatile internal var deviceOverride: String? = null

    /** ⚠ Harness only: where the engine's raw WAV is copied before it is read, for checking the sound outside the app. */
    @Volatile internal var keepWavTo: File? = null

    /**
     * ⭐ HTP0 where the engine carries the chip's skel (v73 to v81); the CPU everywhere else (30 s in 102 s on the S25), and
     * where that NPU's sound is wrong ([MusicModel.npuWrong]).
     */
    internal fun deviceFor(arch: Int, noFp16Hmx: Boolean = false): String =
        if (arch in 73..81 && !MusicModel.npuWrong(arch, noFp16Hmx)) "HTP0" else "CPU"

    /** This phone's caps as the picture engine's launch reads them, the diagnostic chip file included; null when unreadable. */
    internal fun chipCaps(context: Context): DeviceProbe.Caps? =
        runCatching { com.abrah.nightmare.BackendProcess.hmxCaps(context, DeviceProbe.caps()) }.getOrNull()

    /** This phone's [deviceFor]: the CPU when the chip is not known. */
    internal fun chipDevice(caps: DeviceProbe.Caps?): String =
        if (caps == null || !caps.known) "CPU" else deviceFor(caps.arch, caps.musicNpuWrong)

    /** ⭐ How a song is made: on the NPU as it is, on the NPU's INT8 matrix unit alone ([INT8_ENV]), or on the processor. */
    internal enum class Route { NPU, INT8, CPU }

    /** ⚠ Pure: the route of a model without an INT8 one (XL, YuE2's covers): [chipDevice]. */
    internal fun chipRoute(caps: DeviceProbe.Caps?): Route = if (chipDevice(caps) == "CPU") Route.CPU else Route.NPU

    /**
     * ⭐⭐ Pure: ACE-Step 1.5's and YuE2's route here, an imported one's too: [chipRoute], but INT8 on a chip whose fp16 is wrong and whose INT8 unit
     * is not ([DeviceProbe.Caps.musicInt8], `docs/MUSIC.md` §13). A real 8s Gen 3 took 15 minutes for a 90 s song on the processor.
     */
    internal fun aceRoute(caps: DeviceProbe.Caps?): Route =
        if (caps != null && caps.known && caps.musicInt8) Route.INT8 else chipRoute(caps)

    /** ⚠ Pure: [model]'s route (a Model value): [aceRoute] for ACE-Step 1.5, YuE2 and an imported one of either, else [chipRoute]. */
    internal fun routeOf(model: String?, caps: DeviceProbe.Caps?): Route =
        if (isFlash(model) || model == XL) chipRoute(caps) else aceRoute(caps)

    /** ⭐ [DitRoute]'s key for a music model's **Run on** pick; its own prefix, so no picture model can share it. */
    internal fun runOnId(model: String): String = "music:$model"

    /**
     * ⭐ Run on in ⋮ of [model]'s card, the pick in force or null where there is no choice. Only where Auto is the INT8 route: the one place a
     * song could come from the NPU or, as these phones made it before, from the processor. ⚠ Not YuE2: it never runs wholly there ([MusicModel.yueRuns]).
     */
    internal fun runOnPick(model: String, caps: DeviceProbe.Caps?): com.abrah.nightmare.RunOn? =
        if (isYue(model) || routeOf(model, caps) != Route.INT8) null
        else com.abrah.nightmare.RunOn.CPU.takeIf { com.abrah.nightmare.DitRoute.choice(runOnId(model)) == it } ?: com.abrah.nightmare.RunOn.AUTO

    /** Said when the person picked the processor ([runOnPick]). */
    internal const val PICKED_CPU = "Run on: CPU, so the song is made on the processor"

    /**
     * ⭐ What an INT8 launch adds, and nothing else does: matmul, attention and convolution on the INT8 matrix unit, and nothing at all on
     * the fp16 one. The engine tests that unit at each start by itself ([wrongUnit] reads its line).
     */
    internal val INT8_ENV = mapOf(BackendProcess.I8ONLY_KEY to "1")

    /** ⚠ Pure: what a launch's route adds to the engine's environment: nothing but in INT8, so every other chip's song stays as it was. */
    internal fun routeEnv(int8: Boolean): Map<String, String> = if (int8) INT8_ENV else emptyMap()

    /** A launch stopped because the engine's own self-test said the matrix unit it was about to use is wrong. ⚠ Not an IllegalStateException: no catch for a crash may take it. */
    internal class UnitWrong(val int8: Boolean, val verdict: String, val remember: Boolean) : Exception(verdict)

    /**
     * ⚠ Pure: what an engine line says against this launch, or null. In [int8] every verdict but "ok" and "skipped" stops it, and only one that
     * says the unit computes wrongly is remembered: "no buffer" or "FAILED" may be this moment's memory. Outside INT8 only a WRONG fp16 unit
     * counts (a chip on no list): a test that could not run leaves the launch as it always was.
     */
    internal fun wrongUnit(line: String, int8: Boolean): UnitWrong? {
        val (kind, verdict) = BackendProcess.engineNpuLine(line) ?: return null
        val wrong = "self-test WRONG" in verdict
        return when {
            int8 && kind == "hmx8" && DeviceProbe.hmxI8SelfTestFailed(verdict) -> UnitWrong(true, verdict, wrong || "NOT ROUTED" in verdict)
            !int8 && kind == "hmx" && wrong -> UnitWrong(false, verdict, true)
            else -> null
        }
    }

    /**
     * ⚠ Pure: whether a song whose INT8 run stopped with [message] is made on the processor instead, as these phones made it before. ⚠ Not
     * after Android ended it for memory (exit 137): the processor needs as much.
     */
    internal fun cpuRetry(route: Route, message: String): Boolean = route == Route.INT8 && "exit 137" !in message

    /**
     * ⭐ What the launch that writes YuE2's notes on the NPU adds ([MusicEngine.YUE_BUILD]). 011: the cache starts at [NOTES_ROWS] rows and doubles, and
     * the embedding stays off the NPU, so more of the weights stay mapped; the same score and notes with and without. 010, `YUE_GUESS`: up to 7 or
     * 15 tokens of the score guessed after a match of 2, or of 3 and more, for one pass over all of them; each is still drawn from its own
     * chances. ⚠ A pass of several rows rounds a little differently, as the processor and the NPU do, so a draw near a tie can fall the other way and
     * the score goes on as another one; the same request gives the same song every time (S25, `docs/MUSIC.md` §7a). ⚠ Never on the processor: a
     * guessed row costs 45 ms there and about 6 here.
     */
    internal val NOTES_ENV = mapOf("YUE_KV_GROW" to "$NOTES_ROWS", "YUE_EMBED_HOST" to "1", "YUE_GUESS" to "0,7,15,15")
    private const val NOTES_ROWS = 1024

    /**
     * ⚠ Pure: where a split YuE2 song's notes are written ([renderYue]): on the NPU with the engine that knows [NOTES_ENV] ([newest]), else on the
     * processor: without them an 8s chip's NPU maps weights anew for 40 ms of each token. ⚠ Also on the processor when [free] would not keep
     * [MusicModel.YUE_FLOOR] beside [need] and [notesMore].
     */
    internal fun notesDevice(device: String, newest: Boolean, free: Long, need: Long, more: Long): String =
        if (newest && free >= need + more + MusicModel.YUE_FLOOR) device else "CPU"

    /**
     * ⚠ Pure: what the notes may need on the NPU beyond the processor's, for a cache of [rows] rows in [cache] bytes: while the cache doubles, the old
     * one is still there. The rest is less there than on the processor: 2,683 MB of the engine's own and shared memory against 2,919, read
     * off both engines for the same 300 tokens (S25 as an 8s chip, 2026-12-29); 200 MB of that is counted.
     */
    internal fun notesMore(rows: Int, cache: Long): Long {
        var old = 0
        var room = NOTES_ROWS
        while (room < rows) { old = room; room *= 2 }
        return (cache / rows * old - 200_000_000L).coerceAtLeast(0L)
    }

    /** Said when the NPU stopped while it wrote the notes: they are written on the processor, and the sound is made on the NPU as before. */
    internal const val NOTES_STOPPED = "the NPU stopped while composing, so the processor (CPU) composes this song, which is slower"

    /** Said when an INT8 run stopped and the song starts again on the processor. */
    internal const val INT8_STOPPED = "the NPU stopped, so this song is made on the processor (CPU), which is slower"

    /**
     * ⚠ Pure: what a kept song's or score's key gets besides its request. Only a phone whose NPU makes songs wrong has any: its
     * noise from before 1.6.438 is kept under the plain key, and the same request would play it again.
     */
    internal fun routeKey(caps: DeviceProbe.Caps?, route: Route = Route.CPU): String = when {
        caps == null || !caps.known || !MusicModel.npuWrong(caps.arch, caps.musicNpuWrong) -> ""
        // ⭐ Another performance of the same request than the processor's, so another file.
        route == Route.INT8 -> "\u0000int8"
        else -> "\u0000cpu"
    }

    /**
     * ⚠ Pure: the most threads an engine run may take. 8, as ever, but [CPU_THREADS] where a whole song runs on the CPU because the
     * NPU gets it wrong: minutes on every core leave nothing for the phone.
     */
    internal fun threadsMost(device: String, caps: DeviceProbe.Caps?): Int =
        if (device == "CPU" && routeKey(caps).isNotEmpty()) CPU_THREADS else 8

    /** ⭐ A sung 30 s song on the S25's CPU: 228 s at 4 threads, 197 s at 6, the same song; both warm the phone to thermal status 2. */
    internal const val CPU_THREADS = 4

    /** Said once a run on a phone [MusicModel.npuWrong] keeps off its NPU. */
    internal const val ON_CPU = "this chip's NPU gets music wrong, so the song is made on the processor (CPU), which is slower"

    /** ...and where the engine has no file for this NPU ([saysCpuOnly]). */
    internal const val CPU_ONLY = "the song is made on the processor (CPU) on this phone, which is slower"

    /** The cores this process may run on now (its cpuset, `Cpus_allowed_list`), which a child inherits; 4 when unreadable. */
    private fun allowedCpus(): Int = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("Cpus_allowed_list:") }
            .substringAfter(':').let { MusicAudio.cpuCount(it) }
    }.getOrNull()?.takeIf { it > 0 } ?: 4

    /** ⚠ Harness only: the planner LM's device, overriding [deviceFor] (the CPU A/B). */
    @Volatile internal var lmDeviceOverride: String? = null

    /**
     * ⭐ One engine run: [exeName] ([MusicEngine.LM] or [MusicEngine.MAIN]) on [request], until [expect] is written.
     * Its log goes to logcat and the progress; cancelling the coroutine kills it.
     */
    private suspend fun runEngine(
        context: Context,
        exeName: String,
        request: File,
        device: String,
        dir: File,
        expect: File,
        say: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
        /** ⭐ Where the engine appends each decoded tile for the live preview ([MusicPreview]); null for the planner. */
        preview: File? = null,
        /** ⭐ The request's LoRAs, linked into one folder ([adaptersFor]); null without any. */
        adapters: File? = null,
        /** ⭐ YuE2's backbone: an imported one ([MusicImports]), else the shipped [MusicModel.YUE_LM]. */
        yueModel: File? = null,
        /** ⭐ Where YuE2 writes the score it planned (`--score`), null for none. */
        scoreOut: File? = null,
        /** ⭐ ACE's `--models` folder: the shipped one, or a folder of links with an imported DiT in it ([MusicImports]). */
        modelsDir: File? = null,
        /** ⭐ The planner's or YuE2's memory in tokens ([MusicAudio.plannerSeq], [MusicAudio.yueSeq]); 0 leaves the engine's own. */
        lmSeq: Int = 0,
        /** ⭐ Flash's whole command line after the executable ([MusicAudio.flashArgs]); null for the other engines. */
        flashArgs: List<String>? = null,
        /** ⭐ On the NPU's INT8 unit alone ([Route.INT8]); a self-test against it ends the run with [UnitWrong]. */
        int8: Boolean = false,
        /** ⭐ YuE2 stops once its notes are written: [expect] is then the request a second launch makes the sound from ([renderYue]). */
        notesOnly: Boolean = false,
        /** ⭐ Every line the engine prints, as it comes. */
        onLine: (String) -> Unit = {},
    ) = coroutineScope {
        val cmd = if (exeName == MusicEngine.FLASH) {
            MusicEngine.command(context, exeName) + requireNotNull(flashArgs)
        } else if (exeName == MusicEngine.TRANSCRIBE) MusicEngine.command(context, exeName) + listOf(
            "--model", MusicModel.COVER_FILES.file(context, MusicModel.COVER_TRANSCRIBER).absolutePath,
            "--audio", request.absolutePath,
            "--device", device,
            "--out", expect.absolutePath,
        ) else if (exeName == MusicEngine.YUE) MusicEngine.command(context, exeName) + listOf(
            "--model", (yueModel ?: MusicModel.yueFile(context, MusicModel.YUE_LM)).absolutePath,
            "--vae", MusicModel.yueFile(context, MusicModel.YUE_VAE).absolutePath,
            "--request", request.absolutePath,
            "--device", device,
            "--out", expect.absolutePath,
        ) + (if (adapters != null) listOf("--adapters", adapters.absolutePath) else emptyList()) +
            (if (scoreOut != null) listOf("--score", scoreOut.absolutePath) else emptyList()) +
            (if (notesOnly) listOf("--tokens-only") else emptyList()) +
            (if (lmSeq > 0) listOf("--max-seq", lmSeq.toString()) else emptyList()) else buildList {
            addAll(MusicEngine.command(context, exeName))
            add("--models"); add((modelsDir ?: MusicModel.dir(context)).absolutePath)
            add("--request"); add(request.absolutePath)
            // ⚠⚠ Always named, "CPU" too: without `--device` the engine takes the best device it finds, and in the app it
            // finds HTP0.
            add("--device"); add(device)
            if (exeName == MusicEngine.LM && lmSeq > 0) { add("--max-seq"); add(lmSeq.toString()) }
            // ⭐ 256-frame VAE tiles with 12 of overlap: the decoder looks 9 frames to each side, so a tile's kept part is exactly
            // the whole decode's; 60 s of song in 19.8 s and 480 MB against 23.9 s and 960 MB at 512 with 64 (S25,
            // `docs/MUSIC.md` §8). ⚠ The engine's default of 1024 crashed the HTP past ~750 frames (§0b).
            if (exeName == MusicEngine.MAIN) { add("--vae-chunk"); add("256"); add("--vae-overlap"); add("12") }
            if (exeName == MusicEngine.MAIN && adapters != null) { add("--adapters"); add(adapters.absolutePath) }
        }
        // ⭐ Flash has its own ggml, so its own skels and libomp.so in a folder of their own ([MusicEngine.flashDir]).
        val engineDir = (if (exeName == MusicEngine.FLASH) MusicEngine.flashDir(context) else MusicEngine.dir(context)).absolutePath
        val dsp = listOf(engineDir, "/vendor/lib/rfsa/adsp", "/vendor/dsp/cdsp", "/system/lib/rfsa/adsp", "/dsp").joinToString(";")
        if (preview != null) MusicPreview.begin(preview)
        val p = ProcessBuilder(cmd).apply {
            directory(dir)
            redirectErrorStream(true)
            environment()["ADSP_LIBRARY_PATH"] = dsp
            environment()["DSP_LIBRARY_PATH"] = dsp
            // ⚠⚠ The vendor folders too, as the backend's launch has them: ggml-hexagon dlopens `libcdsprpc.so` by bare
            // name, which an app-launched binary resolves only through this path. With the skel folder alone, HTP0 never
            // registered and `--device HTP0` was refused (exit 1 with the usage: the first in-app run, 2026-12-02; the
            // same binary ran from the shell, whose linker config already allows /vendor).
            environment()["LD_LIBRARY_PATH"] = listOf(engineDir, "/system/lib64", "/vendor/lib64").joinToString(":")
            // ⭐ Where ggml-hexagon looks for its skel first (`htp_lib_dir`): ours, real names. ⚠ It would look beside the executable
            // next, which is the system's linker for a downloaded engine ([MusicEngine.command]).
            environment()["GGML_HEXAGON_LIBHTP_DIR"] = engineDir
            // ⚠ Every core: its default is half (`hardware_concurrency / 2`), and the VAE's CPU share ran 2x slower in the
            // app than the CLI's runs with `ACE_THREADS=8` (30 s song: VAE 37.8 s against 19.2 s, S25, 2026-12-02).
            // ⚠⚠ But never more threads than the cores the app may use, and the planner at 4 always: ggml's threads
            // spin-wait on each other, and in the background cpuset (4 cores) the planner at 8 threads ran 14+ min for a 3 min
            // song (94 s from the shell); from the shell, 30 s planned on cores 0-1,4-5 at 8 threads was still going at
            // 240 s, at 4 threads 23.5 s, as fast as 8 on every core (S25, 2026-12-02). The renderer gains from 8 (33 s
            // against 41 s) and is mostly on HTP0, so it takes what it is given at launch.
            val most = threadsMost(device, chipCaps(context))
            environment()["ACE_THREADS"] =
                (if (exeName == MusicEngine.LM) 4 else allowedCpus()).coerceIn(1, most).toString()
            environment()["YUE_THREADS"] = allowedCpus().coerceIn(1, most).toString()
            // ⚠⚠ The CondEncoder (lyric and timbre encoder) on the CPU, the rest on HTP0 (patch 003): on HTP0 its output
            // broke every song with words into noise, with or without the planner's codes, while instrumentals were fine.
            // Bisected 2026-12-02 on the S25, one part on the CPU at a time: CondEncoder music (31 s for 30 s, -59.5 to
            // -9.0 dB, as the all-CPU render), TextEncoder and Detokenizer still noise, the whole DiT music but 42 s for it alone.
            // ⭐⭐ 005 (2026-12-09): the Qwen3 MLP's down projection on 1/256 of its input keeps the NPU's half-precision
            // accumulator from overflowing; with it the CondEncoder on HTP0 makes the same song as on the CPU (33 dB apart,
            // 30 s), so it stays on the NPU.
            environment()["ACE_MLP_SCALE"] = "1"
            // ⭐ Live preview (acestep.cpp patch 006, yue2.cpp patch 002): each VAE tile's audio, appended as it is made.
            if (preview != null) {
                environment()["ACE_PREVIEW_PCM"] = preview.absolutePath
                environment()["YUE_PREVIEW_PCM"] = preview.absolutePath
            }
            if (exeName == MusicEngine.FLASH) {
                // ⚠⚠ flash-ci patch 001's CPU fallback refuses to start without it: ggml-hexagon's host buffers hold its
                // repacked quants, which the CPU would read as plain ones, and its quantized matmuls take repack buffers only.
                environment()["GGML_HEXAGON_HOSTBUF"] = "0"
                // ⚠ audio.cpp unpacks the GGUF's configs and tokenizers under the temp folder, which is /data/local/tmp
                // when unset: not an app's to write.
                environment()["TMPDIR"] = File(context.cacheDir, "flash-tmp").apply { mkdirs() }.absolutePath
                // ⚠ The engine's OpenMP loops (the ISTFT, audio chunking) take every core unless told: 79 to 97% of the CPU in
                // a guarded run, which the guard stopped. 4, as everything else it runs on the CPU.
                environment()["OMP_NUM_THREADS"] = "4"
                // ⚠⚠ It raises its own OOM score first thing (patch 003), so under memory pressure Android ends the engine
                // and not the launcher or the app.
                environment()["AUDIOCPP_OOM_SCORE_ADJ"] = "1000"
            }
            environment().putAll(routeEnv(int8))
            if (int8 && notesOnly) environment().putAll(NOTES_ENV)
            // ⚠ Last: a diagnostic file beats every line above, as the picture engine's does.
            environment().putAll(BackendProcess.readMusicEnvOverride(context))
        }.start()
        val unitWrong = java.util.concurrent.atomic.AtomicReference<UnitWrong?>(null)
        val tail = ArrayDeque<String>()
        // ⭐ The live log's lines for this engine: one per stage as it ends, and the plan's tempo and key ([MusicLog]).
        val clock = MusicLog.StageClock(say = say)
        val planLines = HashSet<String>()
        // ⭐ The engine said it finished ([finishedLine]).
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val heardAt = java.util.concurrent.atomic.AtomicLong(System.nanoTime())
        val reader = Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { line ->
                    heardAt.set(System.nanoTime())
                    synchronized(tail) { tail.addLast(line); while (tail.size > 40) tail.removeFirst() }
                    Log.i(TAG, line)
                    // ⭐ Every engine line goes to the full log, none of them to the live one ([MusicLog]).
                    RunFacts.engineLine(line)
                    onLine(line)
                    if (finishedLine(exeName, line)) finished.set(true)
                    if (device != "CPU") wrongUnit(line, int8)?.let { unitWrong.compareAndSet(null, it) }
                    val stage = MusicAudio.stageOf(line)
                    if (stage != null) clock.on(stage)
                    MusicLog.planLine(line)?.let { if (planLines.add(it)) say(it) }
                    when (val s = stage) {
                        is MusicAudio.Stage.Planning -> onProgress(
                            Ops.Progress(0, 0, 0L, phase = if (s.phase == 1) "planning the song" else "writing the melody"),
                        )
                        MusicAudio.Stage.Encoding -> onProgress(Ops.Progress(0, 0, 0L, phase = "reading the description"))
                        MusicAudio.Stage.Scoring -> onProgress(Ops.Progress(0, 0, 0L, phase = "writing the score"))
                        is MusicAudio.Stage.Composing -> onProgress(Ops.Progress(s.step, s.total, 0L, phase = "composing"))
                        is MusicAudio.Stage.Melody -> onProgress(Ops.Progress(s.token, s.total, 0L, phase = "writing the melody"))
                        is MusicAudio.Stage.Decoding -> onProgress(Ops.Progress(0, 0, 0L, phase = "rendering the sound"))
                        MusicAudio.Stage.Writing -> onProgress(Ops.Progress(0, 0, 0L, phase = "writing the song"))
                        null -> Unit
                    }
                }
            } catch (_: Exception) {
                // The stream closes when the engine exits or is killed.
            }
        }.apply { isDaemon = true; name = "$exeName-log"; start() }
        // ⭐ The lowest free RAM while it ran, into the full log whether it finished or not: [MusicModel.yueRam] is tuned from it.
        val ramStart = freeRam(context)
        var ramLow = ramStart
        var ramAt = System.currentTimeMillis()
        // ⭐ And the most the engine itself held, for YuE2's notes: whether the NPU needs more than the processor ([notesMore]) is read from it.
        val pid = if (notesOnly) com.abrah.nightmare.BackendProcess.pidIn(p.toString()) else null
        var held = 0L
        val silence = Silence(silenceLimitMs(device))
        try {
            while (!p.waitFor(250, TimeUnit.MILLISECONDS)) {
                ensureActive()
                if (unitWrong.get() != null) break
                if (silence.over(heardAt.get(), System.nanoTime())) {
                    Log.e(TAG, "$exeName said nothing for ${silence.limitMs / 1000} s and is stopped")
                    break
                }
                if (System.currentTimeMillis() - ramAt >= 1_000) { ramAt = System.currentTimeMillis(); ramLow = minOf(ramLow, freeRam(context)); if (pid != null) held = maxOf(held, heldBy(pid)) }
                if (preview != null) MusicPreview.grew(preview.length())
            }
            if (preview != null) MusicPreview.grew(preview.length())
        } catch (e: CancellationException) {
            if (preview != null) MusicPreview.end(cancelled = true)
            com.abrah.nightmare.BackendProcess.end(p, graceMs = 2_000)
            expect.delete()
            throw e
        }
        // ⭐ Before a note is made: the test is the engine's first line on the NPU. The caller takes the next route ([routed]).
        if ((unitWrong.get() != null || silence.over) && p.isAlive) com.abrah.nightmare.BackendProcess.end(p, graceMs = 2_000)
        reader.join(2_000)
        // ⚠ A song that is finished is kept below, whatever its engine does while closing.
        if (silence.over && !finished.get()) {
            if (preview != null) MusicPreview.end(cancelled = true)
            expect.delete()
            throw IllegalStateException(SILENT)
        }
        unitWrong.get()?.let {
            if (preview != null) MusicPreview.end(cancelled = true)
            expect.delete()
            throw it
        }
        val exit = p.exitValue()
        // ⚠ Review music-3: only a kept song ends the preview as done; a failed engine stops it as a cancel does, so the
        // row never says the song is in Results while the run throws.
        if (preview != null) MusicPreview.end(cancelled = !previewDone(exit, finished.get(), if (expect.isFile) expect.length() else 0L))
        RunFacts.engineLine("[$exeName exited $exit]")
        val ram = "[$exeName RAM: ${ramStart shr 20} MB free at the start, ${ramLow shr 20} MB at the lowest${if (held > 0) ", ${held shr 20} MB held by the engine at most" else ""}]"
        Log.i(TAG, ram)
        RunFacts.engineLine(ram)
        if (exit == 0 || finished.get()) clock.end()
        // ⚠⚠ A crash AFTER the work (Saved #8746-8751, a tester on an 8 Elite Gen 5 class phone, v81, 1.6.359.p3): `ace-synth`
        // wrote the WAV, logged "All done", then exited 139 while closing, every time, at 30 s and 3 min alike, and the app
        // threw the finished song away. The cause (TG-017, `docs/MUSIC.md` §0c): returning from main ran the static
        // destructors with ggml-hexagon's NPU session still open, the dlclose of libcdsprpc.so among them. Since ace-ci 012,
        // flash-ci 010 and yue-ci 006 every engine leaves through _exit(0) once its output is closed, so a non-zero exit
        // after the finish line is something new. The output is whole once that line is out, so it is still kept; the exit is logged.
        if (exit != 0 && finished.get() && expect.isFile && expect.length() > 0) {
            Log.w(TAG, "$exeName exit $exit after it finished; its output is kept")
            say("  the engine exited $exit while closing, after it had finished; the result is kept")
            return@coroutineScope
        }
        if (exit != 0 || !expect.isFile) {
            val last = synchronized(tail) { tail.takeLast(6).joinToString(" | ") }
            Log.e(TAG, "$exeName exit $exit: $last")
            throw IllegalStateException(stoppedMessage(exeName, exit, synchronized(tail) { tail.toList() }))
        }
    }

    /**
     * ⭐ How long a music engine on the NPU may say nothing; 0 for no limit. The longest silence in our logs was 32 s (Flash's planner, S25), and
     * a slower chip gets nineteen times that. ⚠ Not on the processor: a planner there is quiet for as long as it needs, and hangs on no NPU.
     */
    internal fun silenceLimitMs(device: String): Long = if (device == "CPU") 0L else 600_000L

    /**
     * ⚠ Pure: counts an engine's silence in the steps it is asked at, each for 2 s at most: a longer gap between two looks means Android had the
     * whole app stopped, its engine too, and says nothing about the engine.
     */
    internal class Silence(val limitMs: Long) {
        private var heard = 0L
        private var looked = 0L
        private var quietNs = 0L
        var over = false
            private set

        fun over(heardAt: Long, now: Long): Boolean {
            if (heardAt != heard) quietNs = 0L else quietNs += (now - looked).coerceIn(0L, 2_000_000_000L)
            heard = heardAt; looked = now
            if (limitMs > 0 && quietNs / 1_000_000 >= limitMs) over = true
            return over
        }
    }

    /** Said when an engine on the NPU went silent ([silenceLimitMs]). */
    internal const val SILENT = "the music engine did not answer any more, so the song was ended. Make it again; if it happens again, restart the phone"

    /**
     * ⚠ Pure: whether the live preview calls the engine's run done: it exited 0 or said it finished, and wrote some sound
     * ([outBytes]). An empty output is not called done even where [runEngine] returns; every other run here throws.
     */
    internal fun previewDone(exit: Int, finished: Boolean, outBytes: Long): Boolean = outBytes > 0 && (exit == 0 || finished)

    /**
     * ⭐ Said when Flash is chosen on a chip it may not run on ([MusicModel.flashRuns]: v79 to v81), before any download.
     * ⚠ Review music-2: it said "an 8 Elite or newer", which an 8 Elite Gen 6 (v85, refused here) is.
     */
    internal const val FLASH_NEEDS_NPU = "ACE-Music V1 Flash runs only on the NPU of an 8 Elite, 8 Elite Gen 5 or 8 Gen 5: " +
        "choose ACE-Step 1.5 in the Music node's Model"

    /** ⭐ Said when Flash's DiT would put more than its cap of work on the CPU (flash-ci patch 001's refusal). */
    internal const val FLASH_CPU_REFUSED = "part of ACE-Music V1 Flash would run on the phone's CPU, which overheats it, " +
        "so it was stopped: try shorter lyrics or a shorter song"

    /**
     * ⚠ Pure: whether a Flash run that stopped with [message] is tried once more with its LM on the CPU: only when it
     * stopped before its DiT was loaded, and never after Android ended it for memory (exit 137), where a second try meets
     * the same wall, nor after the CPU cap's refusal, which is about the DiT or the decoder.
     */
    internal fun flashLmRetry(message: String, pastLm: Boolean): Boolean =
        !pastLm && "exit 137" !in message && message != FLASH_CPU_REFUSED

    /**
     * ⚠ Pure: whether [line] from [exeName] says its work is done and its output whole: `[Ace-Synth] All done` after the
     * song, `[Ace-LM] Total` after the plan, `[Synth] Done` after a YuE2 song (`[Synth] Tokens only` after its notes alone), and Flash's `audio_out=` once its WAV is
     * renamed into place (flash-ci 010 flushes that line at once; before it, the line came out only at exit).
     */
    internal fun finishedLine(exeName: String, line: String): Boolean =
        line.startsWith("[Ace-Synth] All done") || line.startsWith("[Ace-LM] Total") || line.startsWith("[Synth] Done") ||
            line.startsWith("[Synth] Tokens only") ||
            (exeName == MusicEngine.FLASH && line.startsWith("audio_out="))

    /** ⭐ Said when YuE2 is chosen where the NPU gets its sound wrong ([MusicModel.yueRuns]), before any download. */
    internal const val YUE_NOT_HERE = "YuE2 does not run on this phone: this chip's NPU gets the sound wrong, and YuE2 is " +
        "not ready for the processor yet. Choose ACE-Step 1.5 in the Music node's Model"

    /** Said when the engine could not test the INT8 unit this once (no memory for it): not remembered, so the next run tries again. */
    internal const val YUE_NOT_NOW = "YuE2 could not start on this phone's NPU this time: run it again, or choose ACE-Step 1.5 in the Music node's Model"

    /** ⭐ Said when a Cover is set where YuE2 runs and its covers do not ([coversOn]), before any download. */
    internal const val COVER_NOT_HERE = "covers do not run on this phone: this chip's NPU gets them wrong. Clear the Cover in the Music node to make a song without it"

    /** ⭐ Said when YuE2, XL or Flash is chosen on cores without the int8 matrix instructions ([MusicEngine.startsHere]), before any download. */
    internal fun oldCores(): String = "this music model does not run on this phone" +
        if (MusicEngine.startsHere(MusicEngine.MAIN)) ". Choose ACE-Step 1.5 in the Music node's Model" else ""

    /** ⭐ Said when XL is chosen where the NPU gets its sound wrong ([MusicModel.xlRuns]), before any download. */
    internal const val XL_NOT_HERE = "ACE-Step 1.5 XL does not run on this phone: this chip's NPU gets the sound wrong. " +
        "Choose ACE-Step 1.5 in the Music node's Model"

    /**
     * ⚠ Pure: the error for an engine that stopped. The NPU running out of address space for a weight buffer
     * (GitHub #185: `HTP0 buffer mapping failed ... possibly out of IOVA space`, then abort, exit 134) is said in
     * words; anything else keeps the engine's last lines, which is what a bug report needs.
     */
    internal fun stoppedMessage(exeName: String, exit: Int, lines: List<String>): String =
        if (lines.any { "over max_cpu_gflop" in it }) {
            FLASH_CPU_REFUSED
        } else if (lines.any { "out of IOVA space" in it || "buffer mapping failed" in it }) {
            "the phone's NPU could not hold this music model (out of NPU address space). " +
                "Choose a smaller model in the Music node's Model (ACE-Step 1.5), or a shorter song"
        } else {
            "the music engine stopped ($exeName, exit $exit): " + lines.takeLast(6).joinToString(" | ")
        }

    /**
     * ⭐⭐ One song: the request into `ace-synth`, its WAV into a clip. Shared by the node and the `music` harness op.
     * Cancelling the coroutine kills the engine.
     */
    suspend fun render(
        context: Context,
        r: MusicAudio.Request,
        images: ImageStore,
        say: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
    ): Value.Video = making {
        SongHold.during(context) {
            routed({ e ->
                Log.w(TAG, "${e.verdict}: the song takes the next route")
                if (e.remember) DeviceProbe.recordMusicSelfTest(context, e.int8, e.verdict)
            }) { forceCpu -> renderSong(context, r, images, say, onProgress, forceCpu) }
        }
    }

    /**
     * ⭐⭐ [song], and again on the next route when the engine's own self-test speaks against the one it was launched on ([wrong] is told first
     * and remembers it): fp16 wrong on a chip no list names, then INT8 ([aceRoute]); INT8 wrong, then the processor. At most three launches.
     */
    internal suspend fun <T> routed(wrong: (UnitWrong) -> Unit, song: suspend (forceCpu: Boolean) -> T): T {
        var forceCpu = false
        repeat(2) {
            try {
                return song(forceCpu)
            } catch (e: UnitWrong) {
                wrong(e)
                forceCpu = e.int8
            }
        }
        return song(true)
    }

    private val songs = java.util.concurrent.atomic.AtomicInteger()

    /** ⭐ A song is being made. ⚠ Its engine is a process of its own, so [BackendProcess.launchedKey] says nothing is loaded. */
    internal val generating: Boolean get() = songs.get() > 0

    /** [generating] for as long as [block] runs, a failed or cancelled one too. */
    internal suspend fun <T> making(block: suspend () -> T): T {
        songs.incrementAndGet()
        try { return block() } finally { songs.decrementAndGet() }
    }

    /**
     * ⭐ The download popup for [pack] alone, for someone who has the models from a version that carried the engine. ⚠ Asked after the
     * look for a kept song, which plays without an engine, so here and not before the run ([downloadFor]).
     */
    private fun needEngine(context: Context, pack: MusicEngine.Pack) {
        if (MusicEngine.isInstalled(context, pack)) return
        throw com.abrah.nightmare.NeedsDownload(
            if (pack === MusicEngine.FLASH_PACK) com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE else com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE,
            "This song needs the ${pack.label} (${(pack.bytes + 500_000) / 1_000_000} MB), which is now a download of its own: download it and run again",
        )
    }

    private suspend fun renderSong(
        context: Context,
        r: MusicAudio.Request,
        images: ImageStore,
        say: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
        /** ⭐ ACE-Step on the processor whatever its route: the INT8 one just failed. */
        forceCpu: Boolean = false,
    ): Value.Video = withContext(Dispatchers.IO) {
        // ⚠ Before any download and any engine: a saved graph or a song made elsewhere can name a model these cores cannot run ([runsOn]).
        if (!com.abrah.nightmare.CpuFeatures.hasI8mm && (r.yue || r.flash || r.xl) || !MusicEngine.startsHere(MusicEngine.MAIN)) throw IllegalStateException(oldCores())
        // ⭐ YuE2 reads only its own files ([MusicModel.YUE_FILES]): it must not ask for ACE-Step's 4.4 GB (Saved #8958).
        if (r.yue) return@withContext renderYue(context, r, images, say, onProgress, forceCpu)
        if (r.flash) return@withContext renderFlash(context, r, images, say, onProgress)
        val caps = chipCaps(context)
        if (r.xl) {
            if (caps != null && !MusicModel.xlRuns(caps.arch, caps.known, caps.musicNpuWrong)) throw IllegalStateException(XL_NOT_HERE)
        }
        if (!MusicModel.isInstalled(context)) {
            throw com.abrah.nightmare.NeedsDownload(
                com.abrah.nightmare.NeedsDownload.MUSIC,
                "Music needs ${MusicModel.LABEL} (${MusicModel.bytes / 1_000_000} MB): download it in Models, Music",
            )
        }
        val planned = MusicAudio.needsPlanner(r)
        // ⭐ An imported DiT (P3) is linked into the models folder for this run: `ace-synth` finds DiTs by scanning it.
        val importFile = r.imported?.let { name ->
            MusicImports.file(context, MusicImports.idOf(name))
                ?: throw IllegalStateException("the imported music model \"$name\" is gone: import it again, or choose another Model")
        }
        if (r.xl && !MusicModel.isXlInstalled(context)) {
            throw com.abrah.nightmare.NeedsDownload(
                com.abrah.nightmare.NeedsDownload.MUSIC_XL,
                "Music XL needs ${MusicModel.XL_LABEL} (${MusicModel.xlBytesNeeded(context) / 1_000_000} MB): download it in Models, Music",
            )
        }
        val picked = runOnPick(r.imported?.let { MusicImports.idOf(it) } ?: if (r.xl) XL else TURBO, caps) == com.abrah.nightmare.RunOn.CPU
        val route = if (forceCpu || picked) Route.CPU else routeOf(if (r.xl) XL else TURBO, caps)
        val json = MusicAudio.requestJson(r, r.imported ?: if (r.xl) MusicModel.XL_DIT else MusicModel.DIT, MusicModel.PLANNER.takeIf { planned })
        val key = sha(json + "\u0000" + MusicEngine.BUILD + "\u0000" + version + (importFile?.let { "\u0000${it.name}:${it.length()}" } ?: "") + routeKey(caps, route))
        val dir = File(context.cacheDir, "music").apply { mkdirs() }
        val out = File(dir, "music_$key.mp4")
        val frames = MusicAudio.frames(r.seconds.toDouble(), FPS)
        // ⭐ The same request made before: its clip is still here (a content address), only the poster is redrawn.
        if (out.length() > 0) {
            posterFrom(out)?.let { say(MusicLog.KEPT); return@withContext Value.Video(out.absolutePath, frames, SIDE, SIDE, images.put(it)) }
        }
        needEngine(context, MusicEngine.music)
        if (r.xl && caps != null && MusicModel.xlChecksRam(caps.arch, chipDevice(caps))) requireRam(context, MusicModel.XL_LABEL, MusicModel.XL_RAM, say)
        else freeMemoryFor(context, say, if (r.xl) MusicModel.unloadBelow(MusicModel.XL_RAM) else 4L shl 30)
        val adapters = adaptersFor(context, r, dir, key, say)
        val reqFile = File(dir, "req_$key.json").apply { writeText(json) }
        // ⭐ `ace-lm` writes the request with its codes beside the one it read, `<name>0.json`; `ace-synth` writes `<name>0.wav`.
        val synthReq = if (planned) File(dir, "req_${key}0.json").apply { delete() } else reqFile
        val wav = File(dir, synthReq.nameWithoutExtension + if (r.mp3) "0.mp3" else "0.wav").apply { delete() }
        val device = deviceOverride ?: if (route == Route.CPU) "CPU" else "HTP0"
        val int8 = route == Route.INT8 && device != "CPU"
        if (deviceOverride == null && !forceCpu) (if (picked) PICKED_CPU else cpuLine(caps, route))?.let { say(it) }
        // ⭐ The planner on HTP0 too since engine patch 009 (a 3 min plan in 31 s against 85 s on the CPU, S25): the NPU's
        // 8-bit matmul had rounded its scales in fp16, which ended plans early (`docs/MUSIC.md` §8).
        val lmDevice = lmDeviceOverride ?: device
        say(RunFacts.add(RunFacts.Part(
            model = r.imported ?: if (r.xl) MusicModel.XL_LABEL else MusicModel.LABEL,
            where = MusicLog.where(device, int8),
            params = MusicLog.params(
                r, if (planned) "planner on ${MusicLog.where(lmDevice, int8)}" else if (MusicAudio.needsPlanner(r.copy(planner = true))) "no planner" else "instrumental",
            ),
            engine = MusicEngine.BUILD,
        )))
        // ⭐ An imported DiT runs from a private folder of links: the shipped text encoder, VAE and planner beside it.
        // ⚠ Not links INTO the shipped folder: that may be the shared Download folder, which takes no symlinks
        // ("symlink failed: EACCES", S25, 2026-12-13).
        val importedDit = importFile?.let { f ->
            File(dir, "models_$key").apply {
                deleteRecursively(); mkdirs()
                MusicModel.dir(context).listFiles { x -> x.isFile && x.name.endsWith(".gguf") }.orEmpty().forEach { x ->
                    android.system.Os.symlink(x.absolutePath, File(this, x.name).absolutePath)
                }
                android.system.Os.symlink(f.absolutePath, File(this, f.name).absolutePath)
            }
        }
        val t0 = System.currentTimeMillis()
        var retry = false
        try {
            if (planned) {
                val lmSeq = MusicAudio.plannerSeq(r)
                try {
                    runEngine(context, MusicEngine.LM, reqFile, lmDevice, dir, synthReq, say, onProgress, modelsDir = importedDit, lmSeq = lmSeq, int8 = int8 && lmDevice != "CPU")
                } catch (e: CancellationException) {
                    // ⚠ Also an IllegalStateException: a cancelled song must not be planned again below.
                    throw e
                } catch (e: IllegalStateException) {
                    // ⭐ An NPU that cannot hold the planner still gets its song: the plan is made again on the CPU.
                    if (lmDevice == "CPU") throw e
                    say("the planner stopped on the NPU, planning on the CPU instead")
                    synthReq.delete()
                    runEngine(context, MusicEngine.LM, reqFile, "CPU", dir, synthReq, say, onProgress, modelsDir = importedDit, lmSeq = lmSeq)
                }
            }
            runEngine(context, MusicEngine.MAIN, synthReq, device, dir, wav, say, onProgress, File(dir, "preview.pcm"), adapters, modelsDir = importedDit, int8 = int8)
        } catch (e: CancellationException) {
            wav.delete()
            throw e
        } catch (e: IllegalStateException) {
            // ⭐ These phones made this song on the processor before the INT8 route: a crash on it must not cost them the song.
            if (!int8 || !cpuRetry(route, e.message.orEmpty())) throw e
            say(INT8_STOPPED)
            wav.delete()
            retry = true
        } finally {
            adapters?.deleteRecursively()
            importedDit?.deleteRecursively()
        }
        reqFile.delete()
        synthReq.delete()
        if (retry) return@withContext renderSong(context, r, images, say, onProgress, forceCpu = true)
        clipOf(context, r, key, dir, out, wav, t0, images, say, onProgress)
    }

    /**
     * ⭐ ACE-Music V1 Flash ([MusicModel.FLASH_FILES]): one audio.cpp run ([MusicAudio.flashArgs]), then the same clip as
     * ACE-Step's. ⚠⚠ Only on a chip [MusicModel.flashRuns] allows: never on the CPU, which rebooted the S25 twice.
     */
    private suspend fun renderFlash(
        context: Context,
        r: MusicAudio.Request,
        images: ImageStore,
        say: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
    ): Value.Video = withContext(Dispatchers.IO) {
        val caps = chipCaps(context)
        if (caps == null || !MusicModel.flashRuns(caps.arch, caps.known, caps.musicNpuWrong)) throw IllegalStateException(FLASH_NEEDS_NPU)
        if (!MusicModel.isFlashInstalled(context)) {
            throw com.abrah.nightmare.NeedsDownload(
                com.abrah.nightmare.NeedsDownload.MUSIC_FLASH,
                "Music with ACE-Music V1 Flash needs ${MusicModel.FLASH_LABEL} (${MusicModel.FLASH_FILES.bytes / 1_000_000} MB): " +
                    "download it in Models, Music",
            )
        }
        val model = MusicModel.flashFile(context)
        val key = sha(
            MusicAudio.flashArgs(r, model.name, "song.wav", 4).joinToString("\u0000") +
                "\u0000" + MusicEngine.FLASH_BUILD + "\u0000flash\u0000" + version + if (r.mp3) "\u0000mp3" else "",
        )
        val dir = File(context.cacheDir, "music").apply { mkdirs() }
        val out = File(dir, "music_$key.mp4")
        if (out.length() > 0) {
            posterFrom(out)?.let { say(MusicLog.KEPT); return@withContext Value.Video(out.absolutePath, MusicAudio.frames(r.seconds.toDouble(), FPS), SIDE, SIDE, images.put(it)) }
        }
        needEngine(context, MusicEngine.FLASH_PACK)
        // ⚠ Its parts are loaded one after another and still reach 3.8 GB with the NPU's buffers ([MusicModel.FLASH_RAM]).
        freeMemoryFor(context, say, need = MusicModel.unloadBelow(MusicModel.FLASH_RAM))
        val wav = File(dir, "flash_$key.wav").apply { delete() }
        val threads = allowedCpus().coerceIn(1, 4)
        say(RunFacts.add(RunFacts.Part(
            model = MusicModel.FLASH_LABEL, where = MusicLog.where("HTP0"),
            params = MusicLog.params(r, "reads the text on the CPU"),
            engine = MusicEngine.FLASH_BUILD,
            memory = listOf("its parts loaded one after another", "$threads CPU threads"),
        )))
        onProgress(Ops.Progress(0, 0, 0L, phase = "planning and composing"))
        val t0 = System.currentTimeMillis()
        // ⭐ Set once the LM's work is over and the DiT is in: a failure after that is not the LM's.
        val pastLm = java.util.concurrent.atomic.AtomicBoolean(false)
        suspend fun run(lmOnCpu: Boolean) = runEngine(
            context, MusicEngine.FLASH, model, "HTP0", dir, wav, say, onProgress,
            flashArgs = MusicAudio.flashArgs(r, model.absolutePath, wav.absolutePath, threads, lmOnCpu),
            onLine = { if (it.startsWith("[ace_music.memory] dit loaded")) pastLm.set(true) },
        )
        try {
            try {
                run(lmOnCpu = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                if (!flashLmRetry(e.message.orEmpty(), pastLm.get())) throw e
                say("its planner stopped on the NPU: once more with the planner on the CPU, which is slower")
                wav.delete()
                run(lmOnCpu = true)
            }
        } catch (e: CancellationException) {
            wav.delete()
            throw e
        }
        clipOf(context, r, key, dir, out, wav, t0, images, say, onProgress)
    }

    /**
     * ⭐ YuE2 3B ([MusicModel.YUE_FILES]): one `yue-synth` run, then the same clip as ACE-Step's. ⭐⭐ On the INT8 route two of them, the notes
     * first and then the sound, so the processor can write the notes when the NPU stops at them ([NOTES_STOPPED]). An S25 held to an 8s chip's
     * settings (2026-12-29, one run each): a token of the score 67 ms on the NPU with [NOTES_ENV] and 119 on the processor, of the song 84 and 202.
     * ⚠⚠ No 8s phone has written notes on its NPU: a real 8s Gen 3 took 179 ms a token on its processor. The two draw different scores for one seed.
     * ⚠ Do not ask a short probe on the NPU: 4 notes took 68 ms each where a song's took 112 to 153. A probe has a small cache, so 1 or 2 pieces of
     * the weights are mapped anew for a note, and 5 to 8 in a song (38 to 46 ms of each note).
     */
    private suspend fun renderYue(
        context: Context,
        r0: MusicAudio.Request,
        images: ImageStore,
        say: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
        /** The INT8 unit's test spoke against this launch ([routed]). ⚠ No song on the processor here, as ACE-Step's: [MusicModel.yueRuns]. */
        int8Refused: Boolean = false,
    ): Value.Video = withContext(Dispatchers.IO) {
        val caps = chipCaps(context)
        // ⚠ The harness's device override still runs it, for measuring.
        if (deviceOverride == null && caps != null && !MusicModel.yueRuns(caps.arch, caps.musicNpuWrong, caps.musicInt8)) throw IllegalStateException(YUE_NOT_HERE)
        if (int8Refused) throw IllegalStateException(YUE_NOT_NOW)
        if (deviceOverride == null && caps != null && r0.cover.isNotBlank() && r0.score.isBlank() && !coversOn(caps)) throw IllegalStateException(COVER_NOT_HERE)
        yueDownload(r0.imported == null, MusicModel.isYueInstalled(context), MusicModel.isYueVaeInstalled(context))?.let { need ->
            throw com.abrah.nightmare.NeedsDownload(
                need,
                if (need == com.abrah.nightmare.NeedsDownload.MUSIC_YUE) {
                    "Music with YuE2 needs ${MusicModel.YUE_LABEL} (${MusicModel.YUE_FILES.bytes / 1_000_000} MB): download it in Models, Music"
                } else {
                    "Music with an imported YuE2 model needs ${MusicModel.YUE_VAE_LABEL} (${MusicModel.YUE_VAE_FILES.bytes / 1_000_000} MB)"
                },
            )
        }
        // ⭐ P4: a Cover is transcribed into its score first, unless a Score was typed in.
        val r = if (r0.cover.isNotBlank() && r0.score.isBlank()) r0.copy(score = transcribe(context, r0.cover, say, onProgress)) else r0
        val json = MusicAudio.yueRequestJson(r)
        val yueModel = r.imported?.let { name ->
            (MusicImports.file(context, MusicImports.idOf(name))
                ?: throw IllegalStateException("the imported music model \"$name\" is gone: import it again, or choose another Model"))
        }
        val route = routeOf(YUE, caps)
        val key = sha(json + "\u0000" + MusicEngine.BUILD + "\u0000yue\u0000" + version + (yueModel?.let { "\u0000${it.name}:${it.length()}" } ?: "") + routeKey(caps, route))
        val dir = File(context.cacheDir, "music").apply { mkdirs() }
        val out = File(dir, "music_$key.mp4")
        if (out.length() > 0) {
            posterFrom(out)?.let { say(MusicLog.KEPT); return@withContext Value.Video(out.absolutePath, MusicAudio.frames(r.seconds.toDouble(), FPS), SIDE, SIDE, images.put(it)) }
        }
        needEngine(context, MusicEngine.music)
        val need = MusicModel.yueRam((yueModel ?: MusicModel.yueFile(context, MusicModel.YUE_LM)).length(), MusicAudio.yueCacheBytes(r))
        requireRam(context, MusicModel.YUE_LABEL, need, say, MusicModel.YUE_FLOOR)
        val adapters = adaptersFor(context, r, dir, key, say)
        val reqFile = File(dir, "yue_$key.json").apply { writeText(json) }
        val wav = File(dir, "yue_$key" + if (r.mp3) ".mp3" else ".wav").apply { delete() }
        val device = deviceOverride ?: if (route == Route.CPU) "CPU" else "HTP0"
        val int8 = route == Route.INT8 && device != "CPU"
        val split = int8
        // ⭐ Archives 2 and 3 gain here alone, where the notes are a launch of their own ([MusicEngine.YUE_BUILD]); every other song keeps the one it has.
        if (split && !MusicEngine.isNewest(context, MusicEngine.MUSIC)) {
            val run = currentCoroutineContext()
            onProgress(Ops.Progress(0, 0, 0L, phase = "getting a faster music engine (${MusicEngine.MUSIC.bytes / 1_000_000} MB)"))
            val came = try {
                MusicEngine.refresh(context, MusicEngine.MUSIC, {}) { !run.isActive }
            } catch (e: com.abrah.nightmare.ModelInstaller.Cancelled) {
                throw CancellationException("stopped").apply { initCause(e) }
            }
            say(if (came) "  a faster music engine came" else "  a faster music engine could not be fetched now: this song uses the one on the phone")
        }
        val newest = MusicEngine.isNewest(context, MusicEngine.MUSIC)
        val free = freeRam(context)
        val more = notesMore(MusicAudio.yueSeq(r), MusicAudio.yueCacheBytes(r))
        val notesOn = notesDevice(device, newest, free, need, more)
        // ⭐ The numbers of the choice, either way: [notesMore] is reckoned, and only a real 8s phone's report can correct it.
        if (split) {
            val asked = "${free shr 20} MB free, ${(need + more + MusicModel.YUE_FLOOR) shr 20} asked for on the NPU"
            RunFacts.engineLine("[the notes on ${if (notesOn == device) "the NPU" else "the processor"}: " + (if (newest) asked else "the music engine is an older one, $asked") + "]")
        }
        if (deviceOverride == null) cpuLine(caps, route)?.let { say(it) }
        // ⭐ The sung score carries the lyrics, so no report may ([RunFacts.keepPrivate]).
        RunFacts.keepPrivate(r.score)
        say(RunFacts.add(RunFacts.Part(
            model = r.imported ?: MusicModel.YUE_LABEL, where = MusicLog.where(device, int8),
            params = MusicLog.params(
                r, when {
                    r0.score.isNotBlank() -> "singing your score"
                    r0.cover.isNotBlank() -> "singing the cover's score"
                    r.planner -> "writes its own score"
                    else -> "no score"
                },
            ) + (if (split) listOf("composing on ${MusicLog.where(notesOn, int8)}") else emptyList()),
            engine = MusicEngine.yueBuild(context),
        )))
        onProgress(Ops.Progress(0, 0, 0L, phase = if (r.score.isNotBlank()) "singing your score" else if (r.planner) "writing the score" else "composing"))
        // ⭐ The score YuE2 writes, kept to show in the run log (P4), when it writes one.
        val scoreOut = File(dir, "yue_$key.abc").takeIf { r.planner && r.score.isBlank() }?.apply { delete() }
        val t0 = System.currentTimeMillis()
        val notes = File(dir, "yue_${key}_notes.json").apply { delete() }
        // ⭐ The score as sung: the person's, or the one just written. The second launch keeps room for it and not for a score yet to come.
        var sung = r
        try {
            if (split) {
                suspend fun compose(on: String) {
                    val facts = MusicLog.NotesFacts()
                    val npu = on != "CPU"
                    try {
                        runEngine(
                            context, MusicEngine.YUE, reqFile, on, dir, notes, say, onProgress, adapters = adapters, yueModel = yueModel, scoreOut = scoreOut,
                            lmSeq = MusicAudio.yueSeq(r), int8 = npu, notesOnly = true, onLine = facts::on,
                        )
                    } finally {
                        RunFacts.engineLine("[" + facts.words(MusicLog.where(on, npu)) + "]")
                    }
                }
                try {
                    compose(notesOn)
                } catch (e: IllegalStateException) {
                    // ⚠ A Cancel is an IllegalStateException too. A self-test against the unit ([UnitWrong]) is not: the sound needs that unit as well.
                    if (e is kotlinx.coroutines.CancellationException || notesOn == "CPU" || !cpuRetry(route, e.message.orEmpty())) throw e
                    Log.w(TAG, "the notes on the NPU stopped: ${e.message}")
                    RunFacts.engineLine("[the NPU stopped at the notes: ${e.message}]")
                    say(NOTES_STOPPED)
                    notes.delete()
                    scoreOut?.delete()
                    compose("CPU")
                }
                scoreOut?.takeIf { it.length() > 0 }?.let { sung = r.copy(score = it.readText()) }
            }
            runEngine(
                context, MusicEngine.YUE, if (split) notes else reqFile, device, dir, wav, say, onProgress, File(dir, "preview.pcm"), adapters, yueModel,
                scoreOut.takeIf { !split }, lmSeq = MusicAudio.yueSeq(sung), int8 = int8,
            )
        } catch (e: CancellationException) {
            wav.delete()
            throw e
        } finally {
            adapters?.deleteRecursively()
            notes.delete()
        }
        reqFile.delete()
        scoreOut?.takeIf { it.length() > 0 }?.let { f ->
            say("the score YuE2 wrote (copy it into the node's Score to edit it and sing it again):")
            RunFacts.keepPrivate(f.readText())
            f.readLines().forEach { say("  $it") }
            f.delete()
        }
        clipOf(context, r, key, dir, out, wav, t0, images, say, onProgress)
    }

    /**
     * ⭐ P4: [uri]'s recording into its score with `yue-transcribe` (SheetSage2 on MERT-v2, [MusicModel.COVER_FILES]),
     * kept per recording (its URI and size) so the next run of the same cover skips it. Said in the run log in full.
     */
    private suspend fun transcribe(context: Context, uri: String, say: (String) -> Unit, onProgress: (Ops.Progress) -> Unit): String {
        if (!MusicModel.isCoverInstalled(context)) {
            throw com.abrah.nightmare.NeedsDownload(
                com.abrah.nightmare.NeedsDownload.MUSIC_COVER,
                "A cover needs ${MusicModel.COVER_LABEL} (${MusicModel.COVER_FILES.bytes / 1_000_000} MB): download it in Models, Music",
            )
        }
        val dir = File(context.cacheDir, "music").apply { mkdirs() }
        // ⚠ A picked song is a file of the app's own now ([com.abrah.nightmare.PickedFiles]); an older flow still holds its address.
        val parsed = com.abrah.nightmare.PickedFiles.uriOf(uri)
        val size = runCatching {
            context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        val caps = chipCaps(context)
        val key = sha("$uri\u0000$size\u0000${MusicEngine.BUILD}" + routeKey(caps))
        val abc = File(dir, "cover_$key.abc")
        if (abc.length() > 0) {
            say("the cover's score, transcribed before")
            return abc.readText().also { RunFacts.keepPrivate(it) }
        }
        needEngine(context, MusicEngine.music)
        // ⚠ `yue-transcribe` reads WAV only ("Not a valid WAV buffer" on a tester's MP3s, 1.6.409), and not every WAV: any other song is
        // streamed into a 16-bit WAV file here first ([MusicAudio.decodeToWav]).
        val audio = File(dir, "cover_$key.wav")
        val head = runCatching {
            context.contentResolver.openInputStream(parsed)?.use { s ->
                // ⚠ Not readNBytes: that is API 33, minSdk is 31.
                val b = ByteArray(MusicAudio.WAV_HEAD)
                var n = 0
                while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }
                b.copyOf(n)
            }
        }.getOrNull() ?: throw IllegalStateException("the Cover song cannot be read: choose it again")
        try {
            if (MusicAudio.engineReadsWav(head)) {
                context.contentResolver.openInputStream(parsed)?.use { input -> audio.outputStream().use { input.copyTo(it) } }
            } else {
                onProgress(Ops.Progress(0, 0, 0L, phase = "decoding the cover song"))
                // ⚠ Review music-7: streamed into the WAV, never held: a long video's sound ran out of memory here.
                val run = currentCoroutineContext()
                val got = MusicAudio.decodeToWav(context, parsed, audio) { !run.isActive }
                    ?: throw IllegalStateException(context.getString(com.abrah.nightmare.R.string.music_cover_unreadable, coverFormat(context, parsed)))
                say("the cover song decoded to WAV (${got.rate} Hz, ${got.channels} ch, ${"%.1f".format(java.util.Locale.ROOT, got.seconds)} s)")
            }
        } catch (e: Exception) {
            // ⚠ A half-copied song is not left behind, and a full phone is not a song that cannot be read.
            audio.delete()
            throw if (com.abrah.nightmare.CustomModels.outOfStorage(e)) IllegalStateException(context.getString(R.string.music_cover_no_space), e) else e
        }
        onProgress(Ops.Progress(0, 0, 0L, phase = "reading the cover's melody"))
        val t0 = System.currentTimeMillis()
        val device = deviceOverride ?: chipDevice(caps)
        say(RunFacts.add(RunFacts.Part(
            model = MusicModel.COVER_LABEL, where = MusicLog.where(device), params = listOf("writing down the cover's melody"), engine = MusicEngine.BUILD,
        )))
        val noScore = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            runEngine(
                context, MusicEngine.TRANSCRIBE, audio, device, dir, abc, say, onProgress,
                onLine = { if (MusicLog.noScore(it)) noScore.set(true) },
            )
        } catch (e: IllegalStateException) {
            // ⚠ A Cancel is an IllegalStateException too. ⭐ The song was heard, but no score could be written from it (TG-056): said in
            // words; the engine's own line is in the full log.
            throw if (noScore.get() && e !is kotlinx.coroutines.CancellationException) IllegalStateException(context.getString(com.abrah.nightmare.R.string.music_cover_no_score), e) else e
        } finally {
            audio.delete()
        }
        val text = abc.readText()
        RunFacts.keepPrivate(text)
        say("the cover's score in ${(System.currentTimeMillis() - t0) / 1000.0} s (copy it into Score to edit it):")
        text.lines().forEach { say("  $it") }
        return text
    }

    /** The picked song's type for the error, its MIME type or else its name's extension. */
    private fun coverFormat(context: Context, uri: android.net.Uri): String =
        runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: uri.lastPathSegment?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 5 }
            ?: "unknown"

    /**
     * ⭐ The request's LoRAs ([MusicAudio.Request.loras]) linked into one folder of their own for `--adapters`: the
     * engines scan the folder they are given (yue2.cpp reads every header in it), and the shared LoRA folder holds the
     * image models' too. ⚠⚠ A picked file that is missing is REFUSED by name, the image nodes' rule
     * ([com.abrah.nightmare.SdSampler.parseLoras]). Null without LoRAs.
     */
    private fun adaptersFor(context: Context, r: MusicAudio.Request, dir: File, key: String, say: (String) -> Unit): File? {
        if (r.loras.isEmpty()) return null
        val src = BackendProcess.lorasDir(context)
        val out = File(dir, "adapters_$key").apply { deleteRecursively(); mkdirs() }
        for ((name, _) in r.loras) {
            val f = File(src, name)
            if (!f.isFile) throw IllegalStateException("LoRA \"$name\" is not in ${src.name}. Import it first")
            android.system.Os.symlink(f.absolutePath, File(out, name).absolutePath)
        }
        return out
    }

    /** ⭐ The engine's song into a clip: the waveform cover, the sound as AAC, and the MP3 kept when asked. */
    private suspend fun clipOf(
        context: Context,
        r: MusicAudio.Request,
        key: String,
        dir: File,
        out: File,
        wav: File,
        t0: Long,
        images: ImageStore,
        say: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
    ): Value.Video = withContext(Dispatchers.IO) {
        val engineMs = System.currentTimeMillis() - t0
        say("the song in ${engineMs / 1000.0} s")
        keepWavTo?.let { runCatching { wav.copyTo(it, overwrite = true); say("engine WAV kept at ${it.absolutePath}") } }
        // ⭐ ACE-Step's and YuE2's engines write the MP3 themselves; Flash's writes WAV only, so its MP3 is made here.
        val fromEngine = wav.extension == "mp3"
        val pcm = (if (fromEngine) MusicAudio.decode(wav) else MusicAudio.readWav(wav.readBytes()))
            ?: throw IllegalStateException("the music engine wrote no readable sound")
        // ⭐ The MP3 goes to the phone's Music folder as it is, beside the clip in Results (Saved #8754).
        // ⭐ Review error-paths-3: also with MP3 off when the clip below fails, so minutes of song are not lost to it.
        fun toMusic(): Boolean {
            // ⭐ The engine's own MP3 is gone once the song was decoded with MP3 off: then it is encoded again from the sound.
            val encode = mp3NeedsEncode(fromEngine, wav.isFile)
            val mp3 = if (encode) File(dir, wav.nameWithoutExtension + ".mp3") else wav
            if (encode) onProgress(Ops.Progress(0, 0, 0L, phase = "writing the song"))
            return runCatching {
                if (encode) mp3.writeBytes(Mp3Encoder.encode(pcm) ?: error("${pcm.rate} Hz, ${pcm.channels} ch"))
                MusicAudio.publishMp3(context, mp3, "song_${key.take(12)}.mp3", say)
            }.onFailure { say("  the MP3 could not be saved: ${it.message}") }
                .also { mp3.delete() }.isSuccess
        }
        val inMusic = r.mp3 && toMusic()
        wav.delete()
        ensureActive()
        onProgress(Ops.Progress(0, 0, 0L, phase = "making the clip"))
        val peaks = MusicAudio.peaks(pcm, BARS)
        val title = r.caption
        val total = pcm.seconds
        val n = MusicAudio.frames(total, FPS)
        val bmp = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val poster = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888).also { drawCover(it, peaks, 0f, title, 0, total.toInt()) }
        val tmp = File(dir, "music_$key.part.mp4")
        val tc = System.currentTimeMillis()
        val ta = try {
            VideoWriter.encode(n, SIDE, SIDE, FPS, tmp, {}, { !isActive }) { i ->
                val at = i.toDouble() / FPS
                drawCover(bmp, peaks, (at / total).toFloat(), title, at.toInt(), total.toInt())
                bmp
            }
            System.currentTimeMillis().also {
                if (!AudioMux.muxPcm(tmp, pcm, say)) throw IllegalStateException("the sound would not mux")
            }
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            say("  the clip failed: ${e.message}")
            throw IllegalStateException(clipFailed(if (r.mp3) inMusic else toMusic()), e)
        }
        say("cover $n frames in ${(ta - tc) / 1000.0} s, sound in ${(System.currentTimeMillis() - ta) / 1000.0} s")
        if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
        say("${"%.1f".format(total)} s, clip ${out.length() / 1024} KB in ${(System.currentTimeMillis() - t0) / 1000.0} s")
        Value.Video(out.absolutePath, n, SIDE, SIDE, images.put(poster))
    }

    private const val BARS = 96

    /** ⭐ Whether [clipOf]'s MP3 is encoded here: Flash writes WAV only, and an engine's own MP3 is deleted when MP3 is off. */
    internal fun mp3NeedsEncode(fromEngine: Boolean, engineFileThere: Boolean): Boolean = !fromEngine || !engineFileThere

    /** ⭐ The node's failure when the clip could not be made: where the song is, when it was kept ([clipOf]). */
    internal fun clipFailed(inMusic: Boolean): String =
        if (inMusic) "the song could not be put into the clip. The song is saved in Music/Nightmare"
        else "the song could not be put into the clip"

    /**
     * ⭐ One frame of the cover: the caption at the top, the song's waveform across the middle with what has played
     * lit, and the time under it. Violet Studio's dark ground and accent.
     */
    internal fun drawCover(bmp: Bitmap, peaks: FloatArray, played: Float, title: String, atS: Int, totalS: Int) {
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val bg = Paint().apply { shader = LinearGradient(0f, 0f, w, h, 0xFF1A1230.toInt(), 0xFF0E0B16.toInt(), Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, w, h, bg)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt(); textSize = w * 0.05f; typeface = Typeface.DEFAULT_BOLD }
        var y = h * 0.16f
        for (line in wrap(title, text, w * 0.84f).take(3)) {
            c.drawText(line, w * 0.08f, y, text)
            y += text.textSize * 1.3f
        }
        val lit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB69CFF.toInt() }
        val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B2E57.toInt() }
        val left = w * 0.08f
        val span = w * 0.84f
        val mid = h * 0.58f
        val bar = span / peaks.size
        val r = RectF()
        for (i in peaks.indices) {
            val half = (0.03f + 0.97f * peaks[i]) * h * 0.16f
            r.set(left + i * bar + bar * 0.18f, mid - half, left + (i + 1) * bar - bar * 0.18f, mid + half)
            c.drawRoundRect(r, bar * 0.3f, bar * 0.3f, if ((i + 0.5f) / peaks.size <= played) lit else dim)
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = w * 0.04f }
        c.drawText(MusicAudio.clock(atS) + " / " + MusicAudio.clock(totalS), left, h * 0.86f, small)
    }

    private fun wrap(s: String, p: Paint, width: Float): List<String> {
        val lines = mutableListOf<String>()
        var cur = ""
        for (word in s.replace(Regex("\\s+"), " ").trim().split(' ')) {
            val next = if (cur.isEmpty()) word else "$cur $word"
            if (p.measureText(next) <= width || cur.isEmpty()) cur = next else { lines += cur; cur = word }
        }
        if (cur.isNotEmpty()) lines += cur
        if (lines.size > 3) lines[2] = lines[2].trimEnd() + "..."
        return lines
    }

    private fun posterFrom(clip: File): Bitmap? {
        val m = android.media.MediaMetadataRetriever()
        return try {
            m.setDataSource(clip.absolutePath)
            m.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { m.release() }
        }
    }

    /**
     * ⚠ The checkpoint out when memory is short: a loaded DiT (6 to 10 GB) and this ~2 GB engine (1.7 GB peak measured
     * at 3 min) do not fit together on a 12 GB phone. The next picture relaunches it.
     */
    private fun freeMemoryFor(context: Context, say: (String) -> Unit, need: Long = 4L shl 30) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        if (mi.availMem < need && BackendProcess.launchedKey != null) {
            say("${mi.availMem shr 20} MB free, unloading the picture model first")
            BackendProcess.stop()
        }
    }

    /**
     * ⭐ [freeMemoryFor], then a refusal in one line when the model still does not fit ([MusicModel.ramRefusal]). A picture model
     * just stopped gives its memory back over a few seconds, so a short reading is taken again for up to 5 s.
     */
    private suspend fun requireRam(
        context: Context, label: String, need: Long, say: (String) -> Unit, floor: Long = com.abrah.nightmare.DitMemoryPlan.FLOOR,
    ) {
        freeMemoryFor(context, say, MusicModel.unloadBelow(need))
        var said: String? = null
        for (i in 0 until 10) {
            said = MusicModel.ramRefusal(label, need, freeRam(context), floor) ?: return
            kotlinx.coroutines.delay(500)
        }
        throw IllegalStateException(said)
    }

    /** The phone's free RAM in bytes, 0 when it cannot be read. */
    /** What our own engine [pid] holds now ([MusicLog.held]); 0 where the phone does not let us read it. */
    private fun heldBy(pid: Int): Long = runCatching {
        File("/proc/$pid/maps").useLines { MusicLog.held(File("/proc/$pid/status").readText(), it) }
    }.getOrDefault(0L)

    private fun freeRam(context: Context): Long =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.let { am -> ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem } ?: 0L

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
}
