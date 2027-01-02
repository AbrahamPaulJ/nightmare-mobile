package com.abrah.nightmare.vlm

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.util.Log
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.CpuFeatures
import com.abrah.nightmare.DescribeModel
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelFiles
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ⭐⭐ Picture to prompt with a vision language model (GitHub #120): Qwen3-VL 4B Instruct, prithivMLmods' "Unredacted
 * MAX" abliteration (Apache-2.0, the reporter's pick, the user's 2026-11-21), our Q4_0 of it with their q8_0 vision projector, run
 * by our llama.cpp bridge in a process of its own ([VlmService]). The describe dialog's fourth chip; what it writes
 * follows the checkpoint the prompt feeds ([VisionPrompts.Style]).
 *
 * ⚠ Q4_0, not their Q8_0: Q8_0 held 6.2 GB of NPU memory and the low-memory killer took it (and the app) on a used
 * 12 GB S25; Q4_0 holds ~4 GB and writes the same sentences (`docs/FLORENCE.md` §6). 2.8 GB of downloads, offered
 * only where it can run ([offered]), and the checkpoint is unloaded first when free memory is short ([describe]).
 */
object VisionDescriber : DescribeModel {

    private const val TAG = "VisionDescriber"

    override val id = "qwen3vl4b"
    override val label = "Qwen3-VL 4B"
    override val labelRes = R.string.describe_vlm_label

    private const val BASE =
        "https://huggingface.co/prithivMLmods/Qwen3-VL-4B-Instruct-Unredacted-MAX-GGUF/resolve/beb6b720c111f05aa0d33bdb8a80e9cdc4f5a7b9/"
    /** Ours (`llama-quantize` Q4_0 of their F16, sha256 `c26fac69…81b8`): the NPU runs Q4_0 natively. */
    private const val MODEL =
        "https://huggingface.co/AbrahamPJ/qwen3-vl-4b-unredacted-max-q4_0-gguf/resolve/cbb71fe03b897d11e552318d743357dfdc00d59e/Qwen3-VL-4B-Instruct-Unredacted-MAX.Q4_0.gguf"
    private const val MMPROJ = "Qwen3-VL-4B-Instruct-Unredacted-MAX.mmproj-q8_0.gguf"

    private const val MODEL_BYTES = 2_369_548_000L
    private const val MMPROJ_BYTES = 453_974_368L

    internal val FILES = ModelFiles("qwen3vl4b", BASE, listOf(MODEL to MODEL_BYTES, MMPROJ to MMPROJ_BYTES))

    override val bytes: Long get() = FILES.bytes + VlmEngine.BYTES

    /** ⭐ What this download still needs: the engine alone when its files are here ([PhoneChat.missing]'s rule). */
    internal fun missing(context: Context): DescribeModel = if (FILES.isInstalled(context)) VlmEngineModel else this

    override fun fetchBytes(context: Context): Long = missing(context).bytes

    /**
     * ⭐ Where it is offered: cores with i8mm (the engine is built for them, as llama.cpp's Snapdragon preset is) and
     * 10 GB of RAM or an unknown amount. ⚠ An 8 GB phone holds the ~4 GB model only with nothing else loaded, and
     * Android kills the process that asked first.
     */
    val offered: Boolean by lazy {
        val ram = runCatching { DeviceProbe.caps().ramBytes }.getOrDefault(0L)
        CpuFeatures.hasI8mm && (ram == 0L || ram >= MIN_RAM)
    }
    private const val MIN_RAM = 10_000_000_000L

    /**
     * ⭐ The NPU sessions: two on v75 and newer (each its own 3.5 GB window), one on v73, none below or off Snapdragon.
     * A chip whose fp16 matrix unit is wrong keeps its NPU, with that unit off ([matrixUnitOff]).
     */
    internal fun devicesFor(caps: DeviceProbe.Caps): String = when {
        caps.supportsArch(75) -> TWO_SESSIONS
        caps.supportsArch(73) -> "HTP0"
        else -> "none"
    }

    /**
     * ⭐⭐ GitHub #238 (an 8s Gen 4): Enhance wrote a soup of languages and symbols. That NPU's matrix unit (HMX) returns wrong fp16
     * numbers ("HMX self-test: WRONG (zeros)" on two real ones, `docs/DEVICES.md` §3b), and this engine is plain llama.cpp on it, with no
     * self-test. The engine then starts with the unit off (`GGML_HEXAGON_NHMX=0`) and its vector units do the work.
     * ⚠ The image engine's own decision, not a second chip list, so the two cannot disagree: [DeviceProbe.Caps.ditNoHmx] is the 8s Gen 4,
     * 8s Gen 3 and 7 Gen 4 by name, and any phone whose self-test failed.
     * ⚠⚠ Do not take this back for speed. On 2026-12-24 the CPU was used there (e98c8602) and undone the same day (0b6749e9), because a
     * picture took over a minute on the S25's CPU and nobody had reported nonsense. Now somebody has, and this keeps the NPU.
     */
    internal fun matrixUnitOff(caps: DeviceProbe.Caps?, devices: String): Boolean = devices != "none" && caps?.ditNoHmx == true

    /**
     * ⭐ GitHub #151 (a HONOR Magic6 Pro and another 8 Gen 3): "could not load the model" on every use, where the S25 loads
     * it. HONOR's SM8650 already refused the backend extra NPU sessions (GitHub #61, #62, #142), and this model opens two.
     * ⇒ A load that fails is tried again with one session, then on the CPU, and the phone keeps what loaded.
     */
    internal fun fallbackDevices(devices: String): String? = when (devices) {
        TWO_SESSIONS -> "HTP0"
        "HTP0" -> "none"
        else -> null
    }

    /**
     * Where one try runs: the NPU sessions, whether the vision encoder reads the picture on the NPU, and [matrixUnitOff].
     * ⭐ [less]: one session with fewer layers there ([PromptSources.npuLayers]), the smaller context where the question fits it, and the
     * CPU's part out of the NPU's reach ([VlmService.K_HOSTBUF_OFF]).
     * ⭐ [lowMap]: v81 and newer only, the weights mapped as on the older chips ([VlmService.K_LOW_MAP]).
     * [again]: the same once more, in a new process.
     */
    internal data class Route(
        val devices: String, val visionNpu: Boolean, val matrixOff: Boolean = false, val less: Boolean = false, val lowMap: Boolean = false,
        val again: Boolean = false,
    )

    /** ⭐ The engine's words for a buffer the NPU's driver did not take, in its log or in the error itself (GitHub #264). */
    internal fun mapRefused(error: String, engine: List<String>): Boolean = (engine + error).any { "buffer mapping failed" in it || "fastrpc_mmap failed" in it }

    /**
     * ⭐ The route to try after [route] failed with [error], or null to give up. Two ladders:
     * - a model that did not LOAD (GitHub #151): fewer NPU sessions, then the CPU ([fallbackDevices]); only for a file that
     *   is there ([fileOk]) and sessions the harness did not pin ([pinned]); ⚠ never for an 8B or 9B ([big], TG-009): one
     *   session's window is smaller than the file and the CPU alone takes minutes, so it is passed over next time instead;
     * - ⭐ a picture the vision encoder could not read (GitHub #196 on an S23 Ultra, v73; #190 on an S24 Ultra, v75:
     *   "reading the picture failed (1)", while a text-only Enhance on the same model works): once more with the encoder
     *   on the CPU, the language model staying where it loaded. ⭐ The same when the encoder did not LOAD on the NPU (the owner,
     *   2026-12-24), for a file that is there ([fileOk]); the shipped model loads it for Enhance too, so that needs no [picture].
     * ⭐ And one step for a process that CRASHED on two sessions ([crashed]; TG-099, a HONOR with an 8 Gen 3): once on one session. ⚠ Not when
     *   Android ended it for memory: the second load would be taken as well.
     * ⭐ GitHub #248 (an S23 Ultra, v73): a big model on ONE session crashed at the first graph, the session's address window being full. Then once more
     *   with [Route.less], then on the CPU alone: slow, but an answer. The same when the load, its context or a graph was refused there ([ON_THE_NPU]).
     * ⭐ GitHub #257 (an S24 Ultra whose second session was refused): the Chat's 4B crashed there the same way, so after a CRASH a small model walks
     *   those two steps too. ⚠ Its picture is then read on the CPU: the projector alone takes the room the step makes.
     * ⭐ GitHub #264 (an 8 Elite Gen 5, v81): before all of these, when the driver [refused] the engine's 64-bit mapping: the same once more with
     *   [Route.lowMap]. ⚠ Read in that phone's log and the engine's source, not run on a v81 phone.
     * ⭐ TG-100 (an 8 Gen 3): an NPU that wrote [RepeatedSigns]: the same route once more in a new process, for a fault that comes now and then; then
     *   without the matrix unit; then the CPU (⚠ not an 8B or 9B, minutes there). Null = the last route: what it writes is the answer.
     * ⭐ A big model on two sessions that loaded and then [cannotRun]: once more in a new process, as it can be a moment's hiccup.
     */
    internal fun nextRoute(
        route: Route, error: String?, picture: Boolean, fileOk: Boolean, pinned: Boolean, big: Boolean = false, crashed: Boolean = false, fell: Boolean = false,
        refused: Boolean = false,
    ): Route? = when {
        error == null -> null
        refused && !route.lowMap && route.devices != "none" && fileOk && !pinned && (crashed || error != PROCESS_ENDED) -> route.copy(lowMap = true)
        big && route.devices == "HTP0" && fileOk && !pinned && (crashed && error == PROCESS_ENDED || ON_THE_NPU.any { error.startsWith(it) }) ->
            if (!route.less) route.copy(less = true) else Route("none", visionNpu = false)
        !big && route.less && fileOk && !pinned && (crashed && error == PROCESS_ENDED || ON_THE_NPU.any { error.startsWith(it) }) -> Route("none", visionNpu = false)
        error == PROCESS_ENDED -> if (!crashed || !fileOk || pinned || big) null else when (route.devices) {
            TWO_SESSIONS -> route.copy(devices = "HTP0")
            "HTP0" -> route.copy(less = true, visionNpu = false)
            else -> null
        }
        big && route.devices == TWO_SESSIONS && !route.again && fileOk && !pinned && cannotRun(error) -> route.copy(again = true)
        error.startsWith(REPEATED_SIGNS) -> when {
            pinned || !fileOk || route.devices == "none" -> null
            !route.again -> route.copy(again = true)
            !route.matrixOff -> route.copy(matrixOff = true)
            big -> null
            else -> Route("none", visionNpu = false)
        }
        // ⭐ [fell]: a crash had moved it down before. A refusal is then the same full window, and not "the CPU for good" ([KEY_DEVICES]).
        fell && !big && route.devices == "HTP0" && fileOk && !pinned && error.startsWith(LOAD_FAILED) -> route.copy(less = true, visionNpu = false)
        error.startsWith(LOAD_FAILED) ->
            if (fileOk && !pinned && !big) fallbackDevices(route.devices)?.let { route.copy(devices = it) } else null
        error.startsWith(PICTURE_FAILED) && picture && route.visionNpu && route.devices != "none" -> route.copy(visionNpu = false)
        error.startsWith(PROJECTOR_FAILED) && fileOk && route.visionNpu && route.devices != "none" -> route.copy(visionNpu = false)
        else -> null
    }

    /**
     * ⭐ The picture's token budget: [IMAGE_TOKENS] on the NPU; fewer on the CPU, where 1024 took the S25 over 100 s and
     * pushed it into the low-memory killer (`docs/FLORENCE.md` §6).
     */
    internal fun imageTokens(visionNpu: Boolean): Int = if (visionNpu) IMAGE_TOKENS else CPU_IMAGE_TOKENS

    /** The message when the CPU retry failed too: the CPU try's words (the engine's own detail rides on them) first. */
    internal fun bothFailed(npuError: String, cpuError: String): String =
        "$cpuError (the picture read on the CPU, after the NPU failed: $npuError)"

    internal const val TWO_SESSIONS = "HTP0:0,HTP0:1"

    private const val PREFS = "vlm"
    private const val KEY_DEVICES = "devices"
    private const val KEY_VISION_CPU = "vision_cpu"
    /** ⚠ Up to 1.6.501 "did not load here", for good, on a phone with two NPU sessions. It counts no longer and is only cleared away ([KEYS]). */
    private const val KEY_NOT_LOADED = "not_loaded"

    /** ⭐ A big model that did not load here, as a [Step]: for a day, then for a month. */
    private const val KEY_NOT_LOADED_ONE = "one_no_step"

    /** ⭐ How far down a model went after a crash ([nextRoute]), as a [Step]: [STEP_ONE], [STEP_LESS] or [STEP_CPU]. */
    private const val KEY_STEP = "one_step"
    private const val STEP_ONE = "one"
    private const val STEP_LESS = "less"
    private const val STEP_CPU = "cpu"
    private const val STEP_NO = "no"

    /** ⭐ What ended [RepeatedSigns] ([nextRoute]), as a [Step]: [STEP_NO_UNIT] or [STEP_CPU]. Apart from [KEY_STEP]: that one is about memory. */
    private const val KEY_SIGNS = "signs"
    private const val STEP_NO_UNIT = "nounit"

    /** From the best way to none. */
    private val STEPS = listOf(STEP_ONE, STEP_LESS, STEP_CPU, STEP_NO)

    /**
     * ⭐ This phone's driver refused the 64-bit mapping ([Route.lowMap]), for every model: what it was learned on. Another engine, chip or system
     * version (the driver comes with it) has not refused yet.
     */
    private const val KEY_LOW_MAP = "low_map"
    private fun driver(ctx: Context): String = "${where(ctx, newest = false)}@${android.os.Build.VERSION.INCREMENTAL}"
    private val KEYS = listOf(KEY_DEVICES, KEY_VISION_CPU, KEY_NOT_LOADED, KEY_NOT_LOADED_ONE, KEY_STEP, KEY_SIGNS)

    /**
     * ⭐ One crash can be chance, so a step is never kept for good: after [FIRST_MS] the better way is tried again, and a model that [falls] again
     * keeps its step for [LATER_MS]. Written as "less 1 <time> <[where]>": another engine or another chip (Android moves the settings to a new
     * phone) has not fallen yet.
     */
    private class Step(val name: String, val falls: Int, val at: Long, val where: String) {
        fun holds(now: Long = System.currentTimeMillis()): Boolean = now - at in 0 until if (falls > 1) LATER_MS else FIRST_MS
        override fun toString() = "$name $falls $at $where"
    }
    internal const val FIRST_MS = 24L * 3_600_000
    internal const val LATER_MS = 30 * FIRST_MS

    /** ⭐ v81 and newer: the engine has two ways to map a model there ([Route.lowMap]). */
    private fun hasTwoMaps(caps: DeviceProbe.Caps?): Boolean = (caps?.arch ?: 0) > 79

    private fun oneSession(): Boolean = runCatching { devicesFor(DeviceProbe.caps()) }.getOrNull() == "HTP0"

    /**
     * ⭐ The engine's version and the chip, in one word: what a [Step] was learned on. [newest] for the mark that passes a model over: a question
     * is what fetches a newer engine, and none is asked of that model while the mark counts.
     */
    private fun where(ctx: Context, newest: Boolean): String {
        val engine = if (newest) VlmEngine.URL.substringAfterLast('/').removeSuffix(".zip") else runCatching { VlmEngine.named(ctx) }.getOrDefault("")
        return "$engine@${runCatching { DeviceProbe.caps().soc }.getOrNull().orEmpty()}".replace(' ', '_')
    }

    private fun stepAt(ctx: Context, key: String): Step? = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)?.split(' ')
        // ⚠ Shorter is how a build before this rule wrote it: it gets its new try at once.
        ?.takeIf { it.size == 4 && it[3] == where(ctx, newest = it[0] == STEP_NO) }?.let { Step(it[0], it[1].toIntOrNull() ?: 1, it[2].toLongOrNull() ?: 0L, it[3]) }

    private fun learnedStep(ctx: Context, s: PromptSources.Source): Step? =
        if (s.kind.big && !oneSession()) null else stepAt(ctx, PromptSources.prefKey(KEY_STEP, s))

    /**
     * ⭐ [name] after [before], the step there was. ⚠ A second fall only where the way tried again [crashed] and it came no farther down than
     * then: a lower step is reached for the first time, and a refusal can be a moment's lack of memory.
     */
    private fun stepAfter(ctx: Context, name: String, before: Step?, crashed: Boolean): Step {
        val again = crashed && before != null && !before.holds() && STEPS.indexOf(name) <= STEPS.indexOf(before.name)
        return Step(name, if (again) 2 else 1, System.currentTimeMillis(), where(ctx, newest = name == STEP_NO))
    }

    /** ⭐ The NPU sessions [s] loaded on here, per model ([PromptSources.prefKey], TG-009). */
    private fun learnedDevices(ctx: Context, s: PromptSources.Source): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PromptSources.prefKey(KEY_DEVICES, s), null)
            // ⚠ Up to 1.6.501 "none" was a big model's mark for "did not load", also after an idle end that was none: it counts no longer.
            .takeUnless { s.kind.big && it == "none" }

    /** ⭐ A big model that did not load here ([remembersBigFailure]). */
    private fun notLoaded(ctx: Context, s: PromptSources.Source): Boolean =
        stepAt(ctx, PromptSources.prefKey(KEY_NOT_LOADED_ONE, s))?.holds() == true

    /** ⭐ This phone's NPU could not read a picture once and the CPU could ([nextRoute]): the encoder stays on the CPU. */
    private fun learnedVisionCpu(ctx: Context, s: PromptSources.Source): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PromptSources.prefKey(KEY_VISION_CPU, s), false)

    /** ⭐ Back to the chip's own choice for [s] alone. */
    internal fun forgetDevices(ctx: Context, s: PromptSources.Source) {
        val edit = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        KEYS.forEach { edit.remove(PromptSources.prefKey(it, s)) }
        edit.apply()
    }

    /**
     * ⭐ Back to the chip's own choice, for every model: at [delete] (a reinstall starts fresh) and from the `describe` and
     * `enhance` probes' "reset".
     */
    fun forgetDevices(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        prefs.all.keys.filter { k -> KEYS.any { k == it || k.startsWith("$it:") } }.forEach { edit.remove(it) }
        edit.remove(KEY_LOW_MAP)
        edit.apply()
    }

    /**
     * ⚠ Harness only (`describe_probe`'s A/B): the vision encoder on the CPU. On the NPU it reads a picture in 1.4 s;
     * on the CPU (S25, 6 threads) it took over a minute and pushed the phone into the low-memory killer.
     */
    @Volatile
    internal var visionOnCpu = false

    /**
     * ⚠ Harness only (`describe_probe`'s `failnpu`): a picture read on the NPU fails as it does on the S23 and S24 Ultra
     * (GitHub #196, #190), so a phone whose NPU reads it can walk the CPU retry and what it remembers.
     */
    @Volatile
    internal var failNpuPicture = false

    /** ⚠ Harness only: a model file in place of the installed weights (a quant A/B). */
    @Volatile
    internal var modelOverride: String? = null

    /** ⚠ Harness only: the NPU sessions, overriding [devicesFor] ("none" = the CPU alone). */
    @Volatile
    internal var devicesOverride: String? = null

    /** ⚠ Harness only: the NPU with its matrix unit off (GitHub #238), on a phone whose unit works. */
    @Volatile
    internal var matrixOffOverride = false

    /**
     * ⚠ Harness only: where the probes run, in a word: `cpu`, `one` (one NPU session), `nounit` (the matrix unit off), or the sessions
     * themselves; `one+nounit` is what an 8s Gen 4 gets. Empty or `reset`: the chip's own.
     */
    internal fun pinRoute(words: String?) {
        val all = words.orEmpty().split('+').map { it.trim() }.filter { it.isNotEmpty() && it != "reset" }
        matrixOffOverride = "nounit" in all
        devicesOverride = when (val d = all.firstOrNull { it != "nounit" }) {
            "cpu" -> "none"
            "one" -> "HTP0"
            else -> d
        }
    }

    /** ⚠ Harness only (TG-009's A/B): this kind of source in place of the order ([PromptSources.pick]), when installed. */
    @Volatile
    internal var sourcePin: PromptSources.Kind? = null

    /**
     * ⭐ The shipped download (its files and the engine): the Tools row, its Delete and the download popup. Whether Enhance
     * or Describe can run is [canEnhance] and [canDescribe], which also count an image model's encoder (TG-009).
     */
    override fun isInstalled(context: Context): Boolean = FILES.isInstalled(context) && VlmEngine.isInstalled(context)

    /** ⭐ The shipped download as a source, when its two files are whole. */
    private fun shippedSource(ctx: Context): PromptSources.Source? = if (FILES.isInstalled(ctx)) shippedPaths(ctx) else null

    private fun shippedPaths(ctx: Context) =
        PromptSources.Source(PromptSources.Kind.SHIPPED, FILES.file(ctx, MODEL), MODEL_BYTES, FILES.file(ctx, MMPROJ), MMPROJ_BYTES)

    /**
     * ⚠ What a call runs on when nothing is installed: the shipped paths, as before TG-009, so the engine's own "could not
     * load" comes back (the buttons ask for the download first; the harness and `CancelThenRunTest` call straight in).
     */
    private fun sourceFor(ctx: Context, picture: Boolean): PromptSources.Source = source(ctx, picture) ?: shippedPaths(ctx)

    /** ⭐ Every source on this phone, the shipped download first ([PromptSources.installed]). */
    internal fun sources(ctx: Context): List<PromptSources.Source> {
        val root = com.abrah.nightmare.ModelCatalog.root(ctx)
        return PromptSources.installed(shippedSource(ctx)) { PromptSources.copyIn(root, it) }
    }

    /** ⭐⭐ The source a call runs on ([PromptSources.pick]): a picture for Describe, none for Enhance. Null = none here. */
    internal fun source(ctx: Context, picture: Boolean): PromptSources.Source? =
        // ⭐ Enhance alone has a choice (the user, 2026-12-27); Describe keeps the order.
        PromptSources.pick(sources(ctx), picture, env(ctx), sourcePin, if (picture) null else EnhanceSettings.model(ctx))

    /**
     * ⭐ Whether the model Enhance runs on can read the flow's picture too: it has its projector, and the phone the memory
     * ([PromptSources.usable]). ⚠ That model or none: the person picked it. None installed: the download brings one that can.
     */
    internal fun enhanceSees(ctx: Context): Boolean = source(ctx, picture = false)?.let { PromptSources.usable(it, picture = true, env(ctx)) } ?: true

    /** ⭐ The models Enhance's window offers ([PromptSources.choices]). */
    internal fun enhanceChoices(ctx: Context): List<PromptSources.Source> = PromptSources.choices(sources(ctx), env(ctx))

    /** ⭐ Whether one of them reads pictures, so a window can send the person to it. */
    internal fun enhanceChoiceSees(ctx: Context): Boolean = env(ctx).let { e -> enhanceChoices(ctx).any { PromptSources.usable(it, picture = true, e) } }

    private fun env(ctx: Context): PromptSources.Env {
        val caps = runCatching { DeviceProbe.caps() }.getOrNull()
        val devices = devicesOverride ?: caps?.let { devicesFor(it) }
        return PromptSources.Env(
            twoSessions = devices == TWO_SESSIONS,
            oneSession = devices == "HTP0",
            ramBytes = caps?.ramBytes ?: 0L,
            failedHere = { notLoaded(ctx, it) },
        )
    }

    /** ⭐ Enhance can run now: a source and the engine. */
    fun canEnhance(context: Context): Boolean = VlmEngine.isInstalled(context) && source(context.applicationContext, picture = false) != null

    /** ⭐ Describe can run now: a source with a projector, and the engine. */
    fun canDescribe(context: Context): Boolean = VlmEngine.isInstalled(context) && source(context.applicationContext, picture = true) != null

    /**
     * ⭐ What the download popup asks for when [canEnhance] or [canDescribe] is false: the engine alone (9 MB) when a
     * source is there, else the shipped download (2.8 GB, the engine with it).
     */
    fun missingFor(context: Context, picture: Boolean): DescribeModel =
        if (source(context.applicationContext, picture) != null) VlmEngineModel else this

    /** ⭐ [canDescribe] for the describe dialog's tap, which has no context ([DescribeMode.ready]): the last [refresh]'s. */
    @Volatile
    private var checkContext: Context? = null

    fun describeReadyNow(): Boolean = checkContext?.let { canDescribe(it) } ?: installed

    override fun bytesOnDisk(context: Context): Long = FILES.bytesOnDisk(context) + VlmEngine.bytesOnDisk(context)

    /** ⚠ The engine too: it is fetched first and goes with this model's Delete, so a download stopped after it left it. */
    override fun leftBytes(context: Context): Long = FILES.leftBytes(context) + if (PhoneChat.leftBytes(context) > 0L) 0L else VlmEngine.bytesOnDisk(context)

    @Volatile
    override var installed: Boolean = false
        private set

    /** ⭐ Its own files, whole, with the engine or without: the last [refresh]'s. */
    @Volatile
    internal var filesHere: Boolean = false
        private set

    override fun refresh(context: Context) {
        checkContext = context.applicationContext
        filesHere = FILES.isInstalled(context)
        installed = isInstalled(context)
    }

    override fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        val total = fetchBytes(context)
        VlmEngine.install(context, { p -> onProgress(ModelInstaller.Progress(p.phase, p.done, total)) }, isCancelled)
        FILES.install(context, context.getString(labelRes), { p ->
            onProgress(ModelInstaller.Progress(p.phase, VlmEngine.BYTES + p.done, total))
        }, isCancelled)
        refresh(context)
        Log.i(TAG, "installed (${bytesOnDisk(context)} bytes)")
    }

    override fun delete(context: Context) {
        end()
        forgetDevices(context)
        FILES.dir(context).deleteRecursively()
        // ⚠ The Chat's model runs on it too.
        if (!PhoneChat.filesHere(context)) VlmEngine.delete(context)
        refresh(context)
    }

    /**
     * ⭐ The answer so far, as it streams: the Describing dialog shows it, because a picture takes the 4B model tens
     * of seconds and a spinner that long reads as a hang. Empty between describes.
     */
    val live = kotlinx.coroutines.flow.MutableStateFlow("")

    /** ⭐ Enhance is writing: its dialog comes back when a tap on the model popup started it ([com.abrah.nightmare.canvas.EnhanceToggle]). */
    internal val rewriting = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** ⭐ What the window says in place of its own line while the model tries again, or runs on the CPU because of it ([nextRoute]); null = nothing. */
    internal val again = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)

    private val asks = Asks()

    /** ⭐ Audit A14-4: the dialog's Cancel. The model stops at its next word, and what it was asked is not answered. */
    fun cancel() = asks.cancel()

    /** [Asks.chain]. */
    internal fun chain(): () -> Boolean = asks.chain()

    @Volatile
    internal var appContext: Context? = null

    private val answering = java.util.concurrent.atomic.AtomicInteger()

    /** ⭐ Audit A05-2: [trim] leaves the process alone while [block] waits for its answer. */
    internal fun <T> whileAnswering(block: () -> T): T {
        idle.begin()
        synchronized(answering) { answering.incrementAndGet() }
        try { return block() } finally {
            synchronized(answering) { if (answering.decrementAndGet() == 0 && trimOwed) { trimOwed = false; end() } }
            idle.end()
        }
    }

    /** ⭐ The model goes this long after the last answer, with the app in front too (Abraham, 2027-01-02: "5 minutes after the last answer"). */
    internal const val IDLE_MS = 5 * 60_000L

    /**
     * ⚠⚠ Counted here, in the app: Android freezes the `:vlm` process once nobody is bound to it, and a frozen one never hears its own timer
     * ([IdleExit]), so ~4 GB stayed taken until a Run. ⚠ Not [trim]: a question that has just come would owe it, and lose the model after its answer.
     */
    private val idle = com.abrah.nightmare.segment.IdleRelease(IDLE_MS) { synchronized(answering) { if (answering.get() == 0) end() } }

    /** Not now: a job holds the memory, or another answer is being written. The same question can work later. */
    internal class Busy(message: String) : IOException(message)

    /**
     * ⭐ [block] as the one question at work, or [Busy]: a caller on the network is told, where the app's own dialogs wait their turn.
     * ⚠ Never [whileLaunching]: a script asking without a pause slipped in between two looks of a Run's wait ([release]), or into the
     * seconds after it, when the memory the checkpoint is about to take still looks free. The app's own Describe is not held to it:
     * on a phone with room for both it works in those seconds too.
     */
    internal fun <T> onlyIfIdle(block: () -> T): T {
        synchronized(answering) {
            if (launching > 0) throw Busy(RENDERING)
            if (answering.get() > 0) throw Busy(ANSWERING)
            answering.incrementAndGet()
        }
        // ⚠ Counted once more by [whileAnswering], whose end does the owed [trim]; so this one's place is given back inside it.
        return whileAnswering { answering.decrementAndGet(); block() }
    }

    /** How many launches are under way ([whileLaunching]; one can be inside another). Guarded by [answering]. */
    private var launching = 0

    /** ⭐ [block] makes room for a checkpoint and starts it: until it is up (or has failed), [onlyIfIdle] lets no question in. */
    internal suspend fun <T> whileLaunching(block: suspend () -> T): T {
        synchronized(answering) { launching++ }
        try { return block() } finally { synchronized(answering) { launching-- } }
    }

    internal const val ANSWERING = "the vision model is writing another answer. Try again when it is done"

    /** ⚠ A [trim] asked under an answer: done when the answer is there, or ~4 GB stayed loaded beside the render for 90 s. */
    private var trimOwed = false

    suspend fun awaitAnswer() { while (answering.get() > 0) kotlinx.coroutines.delay(100) }

    /**
     * ⭐⭐ Before a launch: waits for the answer in flight, ends the `:vlm` process and waits until it is GONE. A checkpoint
     * and this model do not fit together. ⚠ Audit A14-4: a Cancel lets go of the question at once, while the process is
     * still loading the model or reading the picture, which nothing in it can stop.
     */
    suspend fun release(context: Context) {
        appContext = context.applicationContext
        awaitAnswer()
        trim()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(GONE_S)
        // ⚠ Bounded: a process that will not go must not hold every Run.
        while (stillEnding(context) && System.nanoTime() < until) kotlinx.coroutines.delay(50)
        if (stillEnding(context)) Log.w(TAG, "the vision process is still there after $GONE_S s")
    }

    private const val GONE_S = 10L

    /** ⭐ Ends the `:vlm` process now, if it is up ([com.abrah.nightmare.PictureModels.releaseAll] before a render). */
    // ⚠ Audit A05-2: never under an answer in flight, as every other model's trim. Leaving the app or starting a Run cut
    // the second describe short, and its first words went into the prompt as the whole answer.
    override fun trim() = synchronized(answering) { if (answering.get() == 0) end() else { trimOwed = true } }

    /** The `:vlm` processes [end] killed, until Android no longer lists them ([stillEnding]). */
    @Volatile private var ending: Set<Int> = emptySet()

    /** ⚠ Forgets them once they are gone: Android reuses pids, and a new process with an old number held every question 5 s. */
    private fun stillEnding(ctx: Context): Boolean = synchronized(answering) {
        if (ending.isNotEmpty() && processes(ctx).none { it in ending }) ending = emptySet()
        ending.isNotEmpty()
    }

    /** This app's `:vlm` process, while Android lists it (an app sees its own processes). */
    private fun processes(ctx: Context): List<Int> = runCatching {
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses.orEmpty()
            .filter { it.processName == ctx.packageName + ":vlm" }.map { it.pid }
    }.getOrDefault(emptyList())

    /**
     * ⚠⚠ Audit A14-2: killed, not asked. Each answer unbinds, so no service instance is left to ask: a binding with flags 0
     * waits for the next one and told THAT question to exit. An ask also queues behind a model that is still loading. Android
     * lets an app kill its own processes, and the native memory and the NPU sessions go with it.
     */
    private fun end() = synchronized(answering) {
        val ctx = appContext ?: return@synchronized
        ending = processes(ctx).filter { it > 0 && it != android.os.Process.myPid() }.toSet()
        if (ending.isNotEmpty()) ends.incrementAndGet()
        ending.forEach { Log.i(TAG, "ending the vision process $it"); android.os.Process.killProcess(it) }
    }

    /**
     * ⭐ The prompt for [photo] in [style] ([own], [seed]: [VisionPrompts.ask]), or null. Blocking (the describe paths call it off the main thread).
     * [onPart] sees the answer as it streams.
     */
    fun describe(
        context: Context, photo: Bitmap, style: VisionPrompts.Style, own: String? = null, seed: Int? = null, onPart: (String) -> Unit = {},
    ): String? {
        // ⚠ The person's own text goes to the model: screened as Enhance's idea is ([PromptEnhance.write]).
        own?.let(com.abrah.nightmare.MinorSafety::require)
        val raw = look(context, photo, VisionPrompts.ask(style, own, seed), onPart)
        return if (own == null) VisionPrompts.finish(style, raw) else VisionPrompts.finishOwn(style, raw)
    }

    /** ⭐ The model's own words on [photo] for [question]: [describe], and the local API's `POST /describe` (GitHub #233). Blocking. */
    fun look(context: Context, photo: Bitmap, question: VisionPrompts.Ask, onPart: (String) -> Unit = {}): String =
        look(context.applicationContext, sourceFor(context.applicationContext, picture = true), photo, question, onPart)

    private fun look(ctx: Context, source: PromptSources.Source, photo: Bitmap, question: VisionPrompts.Ask, onPart: (String) -> Unit): String {
        stub?.let { return it(question, photo) }
        val ask = asks.next()
        // ⚠ A file per question: a second describe overwrote the pixels a cancelled one had not read yet.
        val rgbFile = File(ctx.cacheDir, "vlm-in-$ask.rgb")
        try {
            val (w, h) = writeRgb(photo, rgbFile)
            return run(ctx, source, ask, question, rgbFile, w, h, onPart)
        } finally {
            rgbFile.delete()
        }
    }

    /**
     * ⭐ A text-only answer to [ask], or the engine's error: the prompt enhancer ([PromptEnhance]), the same model, process and
     * NPU sessions as [describe]. [photo]: the flow's picture, only where [enhanceSees]. Blocking. ⚠ Needs engine 4 for an image model's encoder (TG-009: no
     * projector); engine 2 always tokenized a picture.
     */
    fun rewrite(context: Context, ask: VisionPrompts.Ask, photo: Bitmap? = null, onPart: (String) -> Unit = {}): String {
        val ctx = context.applicationContext
        startWriting()
        try {
            stub?.let { return it(ask, photo) }
            val source = sourceFor(ctx, picture = false)
            if (photo != null) return look(ctx, source, photo, ask, onPart)
            return run(ctx, source, asks.next(), ask, null, 0, 0, onPart)
        } finally {
            endWriting()
        }
    }

    private val writers = java.util.concurrent.atomic.AtomicInteger()

    /** ⭐ [rewriting] over a step of several questions ([startWriting], then [endWriting]): in the gaps between them it was false, and the window with Cancel went. */
    internal fun startWriting() { writers.incrementAndGet(); rewriting.value = true }

    internal fun endWriting() { if (writers.decrementAndGet() == 0) rewriting.value = false }

    /**
     * ⭐ The Chat's question to [source] ([PhoneChat]), on the same process, NPU sessions and memory rule as [rewrite]. [asked] gets its number,
     * for [cancel]. Blocking.
     */
    internal fun chat(
        context: Context, source: PromptSources.Source, ask: VisionPrompts.Ask, stats: (String?) -> Unit = {}, asked: (Int) -> Unit,
    ): String {
        val n = asks.nextOfChat()
        asked(n)
        newestEngine(context.applicationContext, n)
        // ⚠ The agent asks again by itself after each tool, and a Run can have been pressed meanwhile: the memory it freed for its
        // checkpoint still looked free. So the Chat waits while one is starting ([whileLaunching]), and counts as answering before the next can.
        while (true) {
            if (asks.isCancelled(n)) throw java.util.concurrent.CancellationException("cancelled")
            if (synchronized(answering) { (launching == 0).also { if (it) answering.incrementAndGet() } }) break
            Thread.sleep(100)
        }
        return whileAnswering {
            answering.decrementAndGet()
            answer(context.applicationContext, source, n, ask, null, 0, 0) {}.also { stats(costs.remove(n)) }
        }
    }

    /** What the `:vlm` process said an answer cost, by the question: the Chat's alone are kept. */
    private val costs = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /** ⭐ The Chat's Stop: its question alone ([Asks.nextOfChat]). */
    internal fun cancel(ask: Int) = asks.cancel(ask)

    private fun run(
        ctx: Context, source: PromptSources.Source, n: Int, ask: VisionPrompts.Ask, rgbFile: File?, w: Int, h: Int,
        onPart: (String) -> Unit,
    ): String {
        newestEngine(ctx, n)
        return whileAnswering { answer(ctx, source, n, ask, rgbFile, w, h, onPart) }
    }

    /**
     * ⭐ [VlmEngine.update] for question [n]. ⚠ Before [whileAnswering]: a Run waits for an answer, not for a download. Not while the
     * `:vlm` process is up: that one goes on with the library it has open, and ends soon ([IDLE_MS]).
     */
    private fun newestEngine(ctx: Context, n: Int) {
        if (processes(ctx).isEmpty()) VlmEngine.update(ctx) { asks.isCancelled(n) }
    }

    /** ⭐ How often the app itself ended the `:vlm` process ([end], [endProcess]): a question cut off by that has not failed ([VlmEnded.ours]). */
    private val ends = java.util.concurrent.atomic.AtomicInteger()

    /** The questions sent to the process now: the Chat's and a window's can both be. */
    private val sent = java.util.concurrent.atomic.AtomicInteger()

    /** ⚠ A process [end] killed a moment ago would take the next question down with it. */
    private fun waitForEnding(ctx: Context) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(endMs)
        while (stillEnding(ctx) && System.nanoTime() < until) Thread.sleep(50)
    }

    private fun answer(
        ctx: Context, source: PromptSources.Source, n: Int, ask: VisionPrompts.Ask, rgbFile: File?, w: Int, h: Int,
        onPart: (String) -> Unit,
    ): String {
        appContext = ctx
        // ⭐ Here, not in the `:vlm` process: each process keeps its own copy of the preferences. An image model's own encoder is no tool.
        when {
            source.shipped -> com.abrah.nightmare.LastUse.mark(ctx, id)
            source.kind == PromptSources.Kind.QWEN35_4B -> com.abrah.nightmare.LastUse.mark(ctx, PhoneChat.id)
        }
        waitForEnding(ctx)
        val picture = rgbFile != null && w > 0 && h > 0
        // ⭐ The shipped pair loads as it always has, its projector even for Enhance (a describe after it reuses the load);
        // an image model's encoder loads its projector only for a picture, ~0.8 to 1.2 GB less for Enhance.
        val projector = source.mmproj != null && (picture || source.shipped)
        val caps = runCatching { DeviceProbe.caps() }.getOrNull()
        val signsKey = PromptSources.prefKey(KEY_SIGNS, source)
        val signsBefore = if (devicesOverride == null) stepAt(ctx, signsKey) else null
        val signsStep = signsBefore?.takeIf { it.holds() }?.name
        // ⚠ On the CPU because of its signs, no step about the NPU's memory is used, ended or written.
        val before = if (devicesOverride == null && signsStep != STEP_CPU) learnedStep(ctx, source) else null
        val held = before?.takeIf { it.holds() }
        var step = held?.name
        val devices = devicesOverride ?: "none".takeIf { signsStep == STEP_CPU } ?: when (step) { STEP_CPU -> "none"; STEP_ONE, STEP_LESS -> "HTP0"; else -> null }
            ?: learnedDevices(ctx, source) ?: caps?.let { devicesFor(it) } ?: "none"
        // ⭐ A step found by a crash keeps the older mapping.
        val twoMaps = hasTwoMaps(caps)
        val settings = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val first = Route(
            devices, visionNpu = !visionOnCpu && !learnedVisionCpu(ctx, source) && devices != "none" && (step != STEP_LESS || source.kind.big),
            matrixOff = matrixUnitOff(caps, devices) || matrixOffOverride || signsStep == STEP_NO_UNIT && devices != "none", less = step == STEP_LESS,
            lowMap = twoMaps && devices != "none" && PromptSources.fitsWindows(source, devices) && (step != null || settings.getString(KEY_LOW_MAP, null) == driver(ctx)),
        )
        // ⚠ Still loaded from the answer before: its memory is taken already, and asking for it again stopped the checkpoint for nothing,
        // or refused a second Describe during a render for want of memory it did not need.
        fun tokensOn(r: Route) = PromptSources.ctxFor(ask, if (picture) IMAGE_TOKENS else 0, r.less)
        var ctxTokens = tokensOn(first)
        val room = PromptSources.needFree(source, projector, ctxTokens, PromptSources.splits(source, devices), ask.keep)
        val need = if (stillLoaded(ctx, loadKey(source, projector, first, ctxTokens))) null else room
        val log = PromptModelLog.start(ctx, source, projector, ctxTokens, ask.keep, need).also { it.twoMaps = twoMaps }
        try { need?.let { freeMemoryFor(ctx, it, chat = n < 0) } } catch (e: Busy) { throw log.onto(e) }
        var route = first
        var npuError: String? = null
        // ⚠ Only a model that IS there: a missing or cut-short file fails on every route, and the phone would then
        // remember the CPU for a fault of the file. ⚠ The chosen source's files (TG-009), not the shipped pair's.
        val fileOk = modelOverride?.let { File(it).isFile } ?: source.whole()
        val pinned = devicesOverride != null
        var askedAgain = false
        var cutOff = false
        /** The sessions a load was refused down to, and whether the encoder alone went to the CPU: these two are kept as they always were. */
        var refusedTo: String? = null
        var readOnCpu = false
        /** ⚠ Kept only once the older mapping has answered: a crash can have another reason as well. */
        var mapRefusedNow = false
        /** The NPU wrote [RepeatedSigns], and what was taken because of it ([KEY_SIGNS]). */
        var wroteSigns = false
        var signsTo: String? = null
        val stepKey = PromptSources.prefKey(KEY_STEP, source)
        val noKey = PromptSources.prefKey(KEY_NOT_LOADED_ONE, source)
        /** ⚠ [before] is read once: a step kept a moment ago is not the one that ran out. */
        val ranOut = before.takeIf { held == null }
        var fellNow = false
        fun keep(name: String) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(stepKey, stepAfter(ctx, name, ranOut, fellNow).toString()).apply()
        // ⚠ Android gives the ended process's 4 to 5 GB back over a moment: looked at once, a checkpoint was stopped for nothing.
        fun roomAgain() {
            val by = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (freeNow(ctx) < room && !asks.isCancelled(n) && System.nanoTime() < by) Thread.sleep(50)
            if (asks.isCancelled(n)) throw java.util.concurrent.CancellationException("cancelled")
            try { freeMemoryFor(ctx, room, chat = n < 0) } catch (b: Busy) { throw log.onto(b) }
        }
        fun say(r: Route) {
            if (asks.shows(n)) again.value = when {
                step == STEP_CPU || r.devices == "none" && STEP_CPU in listOf(signsTo, signsStep) -> R.string.prompt_on_cpu
                r.less && !first.less -> R.string.prompt_again_less
                r.again || cutOff -> R.string.prompt_again
                else -> null
            }
        }
        try { while (true) {
            say(route)
            val since = System.currentTimeMillis()
            vlmPid = 0
            val seen = RepeatedSigns()
            // ⚠ On the last route nothing is stopped: somebody may have asked for just such a text, and it is not lost.
            val watched = nextRoute(route, REPEATED_SIGNS, picture, fileOk, pinned, source.kind.big) != null
            try {
                val key = loadKey(source, projector, route, ctxTokens)
                loaded?.let { if (it.second != key) loaded = null }
                val answer = runOn(ctx, n, source, projector, route, ctxTokens, ask, rgbFile, w, h, seen, watched, onPart)
                loaded = processes(ctx).firstOrNull()?.let { it to key }
                // ⭐ Remembered only once it has LOADED (and read the picture) there, for this model only.
                val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                refusedTo?.let { prefs.putString(PromptSources.prefKey(KEY_DEVICES, source), it) }
                if (readOnCpu) prefs.putBoolean(PromptSources.prefKey(KEY_VISION_CPU, source), true)
                // ⭐ The better way, tried again, answered: the crash before was chance.
                if (step == null && before != null) prefs.remove(stepKey)
                prefs.remove(noKey)
                // ⚠ Where the same signs came again nothing is learned: the NPU was not the reason.
                signsTo?.let { if (seen.found == null) prefs.putString(signsKey, stepAfter(ctx, it, signsBefore, crashed = true).toString()) }
                if (!wroteSigns && seen.found == null && signsBefore != null && signsStep == null) prefs.remove(signsKey)
                if (mapRefusedNow && route.lowMap) prefs.putString(KEY_LOW_MAP, driver(ctx))
                prefs.apply()
                // ⚠ Not written again by each answer on it, or its time would never be up.
                if (step != null && step != held?.name) keep(step)
                log.tried(route, picture, System.currentTimeMillis() - since, null, emptyList(), seen.found)
                lastLog.set(if (n < 0) 1 else 0, log.text())
                return answer
            } catch (e: IOException) {
                val msg = e.message.orEmpty()
                val engine = PromptModelLog.engineLines(vlmPid, since)
                log.tried(route, picture, System.currentTimeMillis() - since, e, engine)
                // ⭐⭐ The process ended before this question's turn came (its idle time was up): asked once more, and no word on the route or the
                // model. ⚠ Loaded anew, so its memory is asked for as for a first question.
                // ⭐⭐ The app ended it for another question ([ends]): the same, each time. ⚠ Only once that one is through, or two questions on
                // different sessions would end each other's process in turn.
                if (e is VlmEnded && (e.ours || !e.taken && !askedAgain)) {
                    if (e.ours) {
                        cutOff = true
                        say(route)
                        while (sent.get() > 0 && !asks.isCancelled(n)) Thread.sleep(50)
                        waitForEnding(ctx)
                    } else askedAgain = true
                    Log.w(TAG, "the process ended " + (if (e.ours) "for another question" else "before it took the question") + ": asked once more")
                    loaded = null
                    roomAgain()
                    continue
                }
                // ⭐ The CPU could not read it either: say both, the engine's own words first.
                if (npuError != null && !route.visionNpu && readerFailed(msg)) throw log.onto(IOException(bothFailed(npuError, msg), e))
                val big = source.kind.big
                val next = nextRoute(
                    route, msg, picture, fileOk, pinned, big, crashed = (e as? VlmEnded)?.let { it.taken && (it.exit?.crashed ?: big) } == true,
                    fell = step != null || before != null,
                    refused = twoMaps && PromptSources.fitsWindows(source, route.devices) && mapRefused(msg, engine),
                // ⚠ Some phones let no app read its log: after a crash every later way has it, seen or not.
                )?.let { if (twoMaps && e is VlmEnded && it.devices != "none") it.copy(lowMap = true) else it }
                if (next == null) {
                    // ⭐ An 8B or 9B that did not load on two sessions, or whose process was killed: remembered, so the next
                    // call passes over it ([PromptSources.usable]) instead of trying it again or walking it down to the CPU.
                    // ⚠ One that ended before the question's turn says nothing about the model.
                    // ⚠ Nor does one after signs: it had loaded and written here a moment ago.
                    if ((e as? VlmEnded)?.taken != false && !wroteSigns && remembersBigFailure(msg, big, route.copy(lowMap = first.lowMap, again = false) == first || route.devices == "none", fileOk, pinned)) {
                        settings.edit().putString(noKey, stepAfter(ctx, STEP_NO, stepAt(ctx, noKey), e is VlmEnded).toString()).apply()
                        throw log.onto(DidNotLoad(source.kind, msg, e))
                    }
                    val crashed = (e as? VlmEnded)?.exit?.crashed == true
                    if ((step == STEP_CPU || refusedTo == "none") && !big && (crashed || msg.startsWith(LOAD_FAILED) || msg.startsWith(CONTEXT_FAILED))) {
                        // ⚠ No step answered, so none is the right one: the next question may try them all. Not after a refusal: see below.
                        if (crashed) ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(stepKey).apply()
                        throw log.onto(Nowhere(ctx.getString(R.string.chat_phone_nowhere), e))
                    }
                    throw log.onto(e)
                }
                // ⭐ After a crash there, kept at once: the CPU is slow, and a Cancel in it sent the next tap through both crashes again.
                // ⚠ Not after a refused load: that can be a moment's lack of memory.
                val mapOnly = next == route.copy(lowMap = true)
                val signs = msg.startsWith(REPEATED_SIGNS)
                if (signs) wroteSigns = true
                when {
                    mapOnly -> mapRefusedNow = true
                    signs -> if (next.devices == "none") signsTo = STEP_CPU else if (next.matrixOff != route.matrixOff) signsTo = STEP_NO_UNIT
                    next == route.copy(again = true) -> Unit
                    next == route.copy(visionNpu = false) -> readOnCpu = true
                    next.less -> step = STEP_LESS
                    big || route.less -> step = STEP_CPU
                    e is VlmEnded -> step = STEP_ONE
                    else -> refusedTo = next.devices
                }
                if (e is VlmEnded && !mapOnly) { fellNow = true; step?.let(::keep) }
                say(next)
                if (next.visionNpu != route.visionNpu && !signs) npuError = msg
                // ⚠ The sessions are read once per process ([VlmService]), and a session whose graph failed is not
                // trusted with the next try: a fresh `:vlm` process either way.
                Log.w(TAG, "failed on $route ($msg): ending the process, then $next")
                // ⚠ One that ended by itself is gone: asking for it would start a new one only to end it.
                if (signs) {
                    // ⚠⚠ Seen in the window, the signs invite a Cancel and a new question, which would meet the process told to exit. So in one step
                    // with the look at the Cancel: that question finds it marked as [ending] and waits, as every one does.
                    synchronized(answering) { if (!asks.isCancelled(n)) end() }
                    waitForEnding(ctx)
                    if (asks.isCancelled(n)) throw java.util.concurrent.CancellationException("cancelled")
                } else if (processes(ctx).isNotEmpty()) endProcess(ctx)
                if (signs || next.again != route.again || next.less != route.less) { loaded = null; roomAgain(); ctxTokens = tokensOn(next) }
                route = next
            }
        } } finally { if (asks.shows(n) || n > 0 && asks.isCancelled(n)) again.value = null }
    }

    /** The `:vlm` process the question under way went to; 0 = not known. ⚠ Android's list no longer has it once it is gone. */
    @Volatile
    private var vlmPid = 0

    private val lastLog = java.util.concurrent.atomic.AtomicReferenceArray<String?>(2)

    /** ⭐ The log of the last answer that came, the [chat]'s or the others': for an answer that came and was of no use. */
    internal fun lastLog(chat: Boolean): String? = lastLog.get(if (chat) 1 else 0)

    /** ⚠ Before a new Describe, Enhance or swap: one that fails before it asks must not show the log of the one before. */
    internal fun forgetLog() = lastLog.set(0, null)

    /** ⭐ The `:vlm` process that answered last, and what it has loaded ([loadKey]). It keeps that until it ends ([IDLE_MS]). */
    @Volatile
    private var loaded: Pair<Int, String>? = null

    /** What makes [VlmService] load again when it changes: the files, the sessions, where the encoder runs, the context's size. */
    private fun loadKey(s: PromptSources.Source, projector: Boolean, r: Route, ctxTokens: Int): String =
        listOf(modelOverride ?: s.model.path, if (projector) s.mmproj?.path else null, r.devices, r.visionNpu, imageTokens(r.visionNpu), ctxTokens, r.matrixOff, r.less, r.lowMap)
            .joinToString("|")

    private fun stillLoaded(ctx: Context, key: String): Boolean = loaded?.let { (pid, k) -> k == key && pid in processes(ctx) } == true

    /**
     * ⭐ Whether a big model's [error] is remembered as "did not load here" ([KEY_NOT_LOADED_ONE]), so the next call
     * passes over it. Not only the engine's own refusal: on a 12 GB phone the likelier end of a 5 GB model is the
     * low-memory killer taking the `:vlm` process ([PROCESS_ENDED]), or no memory left for the context ([CONTEXT_FAILED]).
     * Without them every Enhance tap loaded the 9B again and was killed again. ⭐ And one that loads and then
     * cannot read the prompt or write its first word ([cannotRun]), twice ([nextRoute]). All these only on the [firstRoute]; never
     * for a file that is not whole ([fileOk]) or sessions the harness pinned ([pinned]). ⭐ [firstRoute]: or the last one, the CPU after a crash.
     */
    internal fun remembersBigFailure(error: String, big: Boolean, firstRoute: Boolean, fileOk: Boolean, pinned: Boolean): Boolean =
        big && fileOk && !pinned &&
            (error.startsWith(LOAD_FAILED) || (firstRoute && (error == PROCESS_ENDED || error.startsWith(CONTEXT_FAILED) || cannotRun(error))))

    /** ⭐ A big model that did not load here, and is passed over from now on: the view model says so and offers the download. */
    internal class DidNotLoad(val kind: PromptSources.Kind, message: String, cause: Throwable) : IOException(message, cause)

    /** ⭐ No way was left: the NPU had no room for the model, and it ended on the CPU as well. The message is the person's sentence, wherever it is shown. */
    internal class Nowhere(message: String, cause: Throwable) : IOException(message, cause)

    /** The engine's words for a model it could not open (`engines/vlm/nmvlm.cpp`). */
    private const val LOAD_FAILED = "could not load the model"

    /** The engine's words for a prompt or an answer whose graph did not run. */
    private const val PROMPT_FAILED = "reading the prompt failed"
    private const val DECODE_FAILED = "decode failed after"

    /** ⭐ It loaded, and no graph of it ran. ⚠ After a word it does run on this phone. */
    private fun cannotRun(error: String) = error.startsWith(PROMPT_FAILED) || error.startsWith("$DECODE_FAILED 0 ")

    /** The engine's words when the model loaded and its context did not (`engines/vlm/nmvlm.cpp`). */
    private const val CONTEXT_FAILED = "could not create a context"

    /** ⭐ What a full address window can come back as on one session when it is not a crash ([nextRoute]). */
    private val ON_THE_NPU = listOf(LOAD_FAILED, CONTEXT_FAILED, PROMPT_FAILED, DECODE_FAILED)

    /** What [call] says when the `:vlm` process died under it (a native crash, or the low-memory killer). */
    internal const val PROCESS_ENDED = "the vision model's process ended"

    /** The engine's words when `mtmd_helper_eval_chunks` (the picture's encode, then its tokens' decode) fails. */
    private const val PICTURE_FAILED = "reading the picture failed"

    /** The engine's words for a vision encoder it could not open (`engines/vlm/nmvlm.cpp`). */
    private const val PROJECTOR_FAILED = "could not load the vision projector"

    /** ⭐ The app's own words for an answer that became [RepeatedSigns]. The log's alone: another route follows. */
    internal const val REPEATED_SIGNS = "the answer became repeated signs"

    /** Whether [error] is the vision encoder's, loading or reading: the two the CPU is tried for ([nextRoute]). */
    internal fun readerFailed(error: String): Boolean = error.startsWith(PICTURE_FAILED) || error.startsWith(PROJECTOR_FAILED)

    /** How long an ending `:vlm` process is waited for. ⚠ A test's process ends at once or never: it sets less. */
    @Volatile
    internal var endMs = 5_000L

    /** ⭐ Ends the `:vlm` process and waits (up to [endMs]) until it is gone, so the next bind starts a fresh one. */
    private fun endProcess(ctx: Context) {
        val gone = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                ends.incrementAndGet()
                runCatching { Messenger(service).send(Message.obtain(null, VlmService.MSG_EXIT)) }
            }
            override fun onServiceDisconnected(name: ComponentName?) { gone.countDown() }
        }
        // ⚠ AUTO_CREATE: after a failed load the service instance is gone (each call unbinds) but the PROCESS is not.
        if (runCatching { ctx.bindService(Intent(ctx, VlmService::class.java), conn, Context.BIND_AUTO_CREATE) }.getOrDefault(false)) {
            // ⚠ The wait throws when the local API is switched off under it.
            try { gone.await(endMs, TimeUnit.MILLISECONDS) } finally { runCatching { ctx.unbindService(conn) } }
        }
    }

    /**
     * ⚠ The NPU sessions and the matrix unit's state the `:vlm` process was started with: it reads them once ([VlmService]), so a call
     * on others (another model's learned route, TG-009; a self-test that failed since) starts a fresh process.
     */
    @Volatile
    private var sentDevices: String? = null

    private fun runOn(
        ctx: Context, n: Int, source: PromptSources.Source, projector: Boolean, route: Route, ctxTokens: Int, ask: VisionPrompts.Ask,
        rgbFile: File?, w: Int, h: Int, seen: RepeatedSigns, watched: Boolean, onPart: (String) -> Unit,
    ): String {
        val devices = route.devices
        if (failNpuPicture && route.visionNpu && rgbFile != null) throw IOException("$PICTURE_FAILED (1) [harness: failnpu]")
        val started = (if (route.matrixOff) "$devices, matrix unit off" else devices) + (if (route.less) ", less" else "") + (if (route.lowMap) ", low map" else "") + if (com.abrah.nightmare.BuildConfig.ENGINE_TRY && EngineTry.folder != null) ", trial engine" else ""
        if (sentDevices != null && sentDevices != started && processes(ctx).isNotEmpty()) endProcess(ctx)
        sentDevices = started
        val req = Bundle().apply {
            putString(VlmService.K_ENGINE_DIR, VlmEngine.runDir(ctx).path)
            putString(VlmService.K_DEVICES, devices)
            putBoolean(VlmService.K_MATRIX_OFF, route.matrixOff)
            putBoolean(VlmService.K_HOSTBUF_OFF, route.less)
            putBoolean(VlmService.K_LOW_MAP, route.lowMap)
            putString(VlmService.K_MODEL, modelOverride ?: source.model.path)
            // ⭐ Empty: the model loads alone (engine 4), a text-only source or Enhance on an image model's encoder.
            putString(VlmService.K_MMPROJ, if (projector) source.mmproj?.path.orEmpty() else "")
            putInt(VlmService.K_CTX, ctxTokens)
            putBoolean(VlmService.K_KEEP, ask.keep)
            putInt(VlmService.K_THREADS, 6)
            putInt(VlmService.K_NPU_LAYERS, PromptSources.npuLayers(source, devices, route.less))
            putBoolean(VlmService.K_VISION_NPU, route.visionNpu)
            putInt(VlmService.K_IMAGE_TOKENS, imageTokens(route.visionNpu))
            putString(VlmService.K_RGB, rgbFile?.path.orEmpty())
            putInt(VlmService.K_W, w)
            putInt(VlmService.K_H, h)
            putInt(VlmService.K_ASK, n)
            putString(VlmService.K_SYSTEM, ask.system)
            putString(VlmService.K_USER, ask.user)
            putInt(VlmService.K_MAX_TOKENS, ask.maxTokens)
            putFloat(VlmService.K_TEMP, ask.temp)
            putInt(VlmService.K_SEED, ask.seed)
        }
        if (asks.shows(n)) live.value = ""
        val raw = try {
            // ⚠ What a dialog shows is screened at every piece: a refused answer is never readable while it is written.
            val soFar = StringBuilder()
            sent.incrementAndGet()
            call(ctx, n, req, { if (watched) seen.found else null }) { part ->
                seen.add(part)
                // ⚠ A think block, if a model still writes one, is never shown ([PromptSources.stripThink]).
                val text = com.abrah.nightmare.MinorSafety.shown(PromptSources.stripThink(soFar.append(part).toString()))
                if (asks.shows(n)) live.value = text
                onPart(part)
            }
        } finally {
            sent.decrementAndGet()
            // ⚠ Not over a newer question's words; a given-up one leaves none behind.
            if (asks.shows(n) || n > 0 && asks.isCancelled(n)) live.value = ""
        }
        // Whole, in pieces under logcat's line limit: a layout that does not repair is read from here.
        // ⚠ Never the Chat's: a conversation is no log line.
        if (n > 0 && !com.abrah.nightmare.MinorSafety.refuses(raw)) raw.chunked(900).forEachIndexed { i, part -> Log.i(TAG, "raw answer ${i + 1}: $part") }
        // ⭐ What a thinking model may still write before its answer goes (the engine starts it without, TG-009).
        return PromptSources.stripThink(raw)
    }

    private fun freeNow(ctx: Context): Long =
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.let { am -> ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem } ?: Long.MAX_VALUE

    /**
     * ⚠ The checkpoint out when memory is short: a loaded DiT (6 to 10 GB) and this ~4 GB model do not fit together on
     * a 12 GB phone, and the low-memory killer takes whichever it likes. The next render relaunches it (2 to 5 s).
     */
    private fun freeMemoryFor(ctx: Context, needBytes: Long, chat: Boolean = false) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val rendering = com.abrah.nightmare.RunLock.rendering || com.abrah.nightmare.Backend.streaming()
        val song = com.abrah.nightmare.music.MusicNode.generating
        val solid = com.abrah.nightmare.three.SolidEngine.making
        // ⚠ [chat]: refused under any run short of memory, also one with no checkpoint up yet or between two.
        when (unloadFor(mi.availMem, BackendProcess.launchedKey != null || chat && rendering, rendering, needBytes, song || solid)) {
            Unload.NO -> Unit
            Unload.REFUSE -> throw Busy(if (song) ctx.getString(com.abrah.nightmare.R.string.vlm_song_running) else if (solid) ctx.getString(com.abrah.nightmare.R.string.vlm_solid_running) else RENDERING)
            Unload.STOP -> {
                Log.i(TAG, "free ${mi.availMem shr 20} MB: unloading the checkpoint first")
                BackendProcess.stop()
            }
        }
    }

    internal enum class Unload { NO, STOP, REFUSE }

    /** ⚠ What Describe and Enhance say when they would have to stop the backend under a render ([unloadFor]). */
    internal const val RENDERING = "a picture is rendering and there is no memory for both. Try again when it has finished"

    /**
     * ⚠⚠ Audit A14-1: whether the checkpoint goes out first. Short of memory with a model [loaded], yes, unless a
     * job holds the backend ([rendering]: the run lock every backend job takes, or an open stream): Describe or
     * Enhance tapped during a Run stopped the backend under it and the render was gone. A stream alone is not the
     * test: a Run that is launching, decoding, upscaling or between two nodes has none. [needBytes]: what the chosen
     * model needs free ([PromptSources.needFree], TG-009: 5 GiB for the shipped 4B, more for an 8B or 9B).
     * ⭐ A [song] being made refuses too (the owner, 2026-12-24): its engine is not a model [loaded] here, so the question went ahead
     * and Android could end the song.
     */
    internal fun unloadFor(
        availBytes: Long, loaded: Boolean, rendering: Boolean, needBytes: Long = PromptSources.MIN_FREE, song: Boolean = false,
    ): Unload = when {
        availBytes >= needBytes -> Unload.NO
        song -> Unload.REFUSE
        !loaded -> Unload.NO
        rendering -> Unload.REFUSE
        else -> Unload.STOP
    }

    /**
     * ⭐ Every picture becomes about this many tokens (the engine resizes to it): Qwen-VL places boxes well only from
     * 1024 up, and a fixed budget caps the projector's working memory (it reserved for 1472x1472 without one).
     */
    private const val IMAGE_TOKENS = 1024

    /** ⚠ The CPU's budget (GitHub #196, #190): fewer tokens, less encoder work (not yet timed); boxes place less well. */
    private const val CPU_IMAGE_TOKENS = 576

    /**
     * The picture as packed RGB, the long side at most [MAX_SIDE]. Qwen3-VL reads 32 px a token, so 1024 tokens is
     * about 1024x1024: a wide picture is sent larger and resized down by the engine, not up.
     */
    internal fun writeRgb(photo: Bitmap, out: File): Pair<Int, Int> {
        val s = minOf(1f, MAX_SIDE.toFloat() / maxOf(photo.width, photo.height))
        val w = maxOf(32, (photo.width * s).toInt())
        val h = maxOf(32, (photo.height * s).toInt())
        val src = if (w != photo.width || h != photo.height) Bitmap.createScaledBitmap(photo, w, h, true) else photo
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        if (src !== photo) src.recycle()
        val rgb = ByteArray(w * h * 3)
        for (i in px.indices) {
            // ⚠ See-through on grey: the colour kept under a clear pixel, often black, is nothing the person sees.
            val c = androidx.core.graphics.ColorUtils.compositeColors(px[i], 0xFF808080.toInt())
            rgb[i * 3] = (c shr 16).toByte()
            rgb[i * 3 + 1] = (c shr 8).toByte()
            rgb[i * 3 + 2] = c.toByte()
        }
        out.writeBytes(rgb)
        return w to h
    }
    private const val MAX_SIDE = 1536

    /** ⚠ Tests only: answers [rewrite], [describe] and [look] in the model's place. */
    @Volatile
    internal var stub: ((VisionPrompts.Ask, Bitmap?) -> String)? = null

    /** ⚠ By its number: the Chat and Enhance can both be waiting on the one process, and a stop for one cut the other's answer short. */
    private fun tellToStop(engine: Messenger?, n: Int) {
        engine?.let { runCatching { it.send(Message.obtain(null, VlmService.MSG_STOP, n, 0)) } }
    }

    /** How long [call] waits for an answer. ⚠ A test's own, so it does not wait ten minutes. */
    @Volatile
    internal var answerLimitMs = 600_000L

    /** [spoilt]: what is wrong with the words so far, or null. The question is then stopped and fails with it. */
    private fun call(ctx: Context, n: Int, req: Bundle, spoilt: () -> String?, onPart: (String) -> Unit): String {
        val thread = HandlerThread("vlm-client").apply { start() }
        val done = CountDownLatch(1)
        val since = System.currentTimeMillis()
        val endsBefore = ends.get()
        var result: String? = null
        var error: String? = null
        // ⭐ Any word from the process: the question was at work in it.
        val taken = java.util.concurrent.atomic.AtomicBoolean()
        val replies = Messenger(object : Handler(thread.looper) {
            override fun handleMessage(msg: Message) {
                taken.set(true)
                val text = msg.data?.getString(VlmService.K_TEXT).orEmpty()
                when (msg.what) {
                    VlmService.MSG_PART -> onPart(text)
                    VlmService.MSG_DONE -> { if (n < 0) msg.data?.getString(VlmService.K_STATS)?.let { costs[n] = it }; result = text; done.countDown() }
                    VlmService.MSG_FAIL -> { error = text; done.countDown() }
                }
            }
        })
        val engine = java.util.concurrent.atomic.AtomicReference<Messenger?>()
        val givenUp = java.util.concurrent.atomic.AtomicBoolean()
        // ⚠ Marked first: a stop that overtook its question meant nothing to the process, so it is said again once the question is sent.
        fun stop() { givenUp.set(true); tellToStop(engine.get(), n) }
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (asks.isCancelled(n) || givenUp.get()) return
                vlmPid = processes(ctx).firstOrNull() ?: 0
                runCatching {
                    engine.set(Messenger(service))
                    Messenger(service).send(Message.obtain(null, VlmService.MSG_DESCRIBE).apply { data = req; replyTo = replies })
                    if (givenUp.get()) tellToStop(engine.get(), n)
                }.onFailure { error = it.message; done.countDown() }
            }
            // ⚠ The process died (a native crash, or the low-memory killer): say so rather than wait forever.
            override fun onServiceDisconnected(name: ComponentName?) {
                if (error == null && result == null) error = PROCESS_ENDED
                done.countDown()
            }
        }
        try {
            if (!ctx.bindService(Intent(ctx, VlmService::class.java), conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) {
                throw IOException("cannot start the vision model's process")
            }
            val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(answerLimitMs)
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                if (asks.isCancelled(n)) {
                    stop()
                    throw java.util.concurrent.CancellationException("cancelled")
                }
                if (spoilt() != null) { stop(); break }
                if (System.nanoTime() > until) {
                    // ⚠ Told to stop as well: it went on writing an answer nobody waits for, and the next question waited behind it.
                    stop()
                    throw IOException("the vision model did not answer in 10 minutes")
                }
            }
        } catch (e: InterruptedException) {
            // ⚠ The local API switched off under its question: nobody waits for the answer any more.
            stop()
            throw e
        } finally {
            runCatching { ctx.unbindService(conn) }
            thread.quitSafely()
        }
        // ⚠ Also for an answer that was whole before the look at it.
        spoilt()?.let { throw IOException("$REPEATED_SIGNS: $it") }
        if (ends.get() != endsBefore && (error == PROCESS_ENDED || error == VlmService.CLOSED)) throw VlmEnded(null, taken.get(), ours = true)
        error?.let { throw if (it == PROCESS_ENDED) VlmEnded(VlmExit.of(ctx, vlmPid, since), taken.get()) else IOException(it) }
        return result.orEmpty()
    }
}
