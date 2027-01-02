package com.abrah.nightmare

import android.content.Context

/** ⭐ A DiT model's **Run on** choice ([DitRoute]): Auto is the app's own decision. */
enum class RunOn { AUTO, NPU, NPU_INT8, GPU, CPU }

/**
 * ⭐⭐ Where a DiT model renders, decided in ONE place: the launch ([BackendProcess]), the build it installs
 * ([ModelSpec.buildFor]), the card's NPU / GPU / CPU pill ([com.abrah.nightmare.ui.routeOf]) and the model's Run on menu.
 *
 * - **Auto**: the app's rule. Since 2026-12-13 (TG-028, TG-037, GitHub #105) a phone whose NPU runs DiTs without its
 *   matrix unit ([DeviceProbe.Caps.ditNoHmx], v73+: the 8s Gen 4, the 8s Gen 3, a failed HMX self-test) renders every
 *   model of a family measured on the GPU ([GPU_FAMILIES]) there, imports and Mr.J's included, gated by free RAM at
 *   launch ([DitMemoryPlan.gpuRouteFits]). MOSS 8 steps took 44 min on such a phone's NPU (TG-037).
 *   ⭐ Since 2026-12-19 (the user, walking through 1.6.424) it also means INT8 ([autoInt8]): an [INT8_FAMILIES] model on a
 *   v75-v81 chip with fp16 HMX, unless its file is one INT8 cannot speed up. The plain NPU pick is the 16-bit way back.
 * - **NPU / GPU / CPU**: the person's pick per model (the user, 2026-12-13), kept in its own preferences so it survives
 *   app updates. A pick this phone cannot do ([whyNot]) is shown dimmed with the reason, and is never applied.
 */
object DitRoute {

    private const val PREFS = "run_on"

    @Volatile
    private var choices: Map<String, RunOn> = emptyMap()

    fun load(context: Context) {
        choices = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.mapNotNull { (id, v) ->
            runCatching { RunOn.valueOf(v as String) }.getOrNull()?.let { id to it }
        }.toMap()
    }

    fun choice(id: String): RunOn = choices[id] ?: RunOn.AUTO

    fun set(context: Context, id: String, on: RunOn) {
        // ⚠ The route is in no node's cache key: without this a locked seed served the old route's picture as
        // "cached" after the relaunch, and an NPU / GPU or 16-bit / INT8 A/B showed no difference.
        if (choice(id) != on) RenderSettings.changed()
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (on == RunOn.AUTO) p.remove(id) else p.putString(id, on.name)
        p.remove(BY_APP + id).apply()
        choices = if (on == RunOn.AUTO) choices - id else choices + (id to on)
    }

    /**
     * ⭐ TG-109: an import that failed while drawing on the 8 Gen 1's NPU leaves it by its own Run on, and the built-in models keep the route.
     * ⚠ The CPU: no MOSS runs on the GPU ([whyNot]). The pick is the one the menu shows, so the person can take it back.
     */
    fun offHexAnima(context: Context, spec: ModelSpec) {
        set(context, spec.id, RunOn.CPU)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(BY_APP + spec.id, "1").apply()
    }

    /** ⭐ The file that failed is gone, deleted or imported anew: back to Auto. ⚠ Only from the pick [offHexAnima] made, never from a person's own. */
    fun dropAppPick(context: Context, id: String) {
        if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(BY_APP + id)) set(context, id, RunOn.AUTO)
    }

    /** ⚠ Beside a pick the app made ([offHexAnima]). Its value is no [RunOn], so [load] passes over it; a file name has no slash. */
    private const val BY_APP = "by_app/"

    /** ⚠ A test's choices in place of the stored ones. */
    @androidx.annotation.VisibleForTesting
    internal fun setForTest(map: Map<String, RunOn>) { choices = map }

    /** ⭐ Some model is set to the GPU: this phone needs the GPU engine ([DitGpu.wanted], [DitEngine]). */
    // ⚠ Not an MNN model's ([MnnRoute]): its GPU is the image engine's own, and the pick must not download another engine.
    fun anyGpu(): Boolean = choices.any { (id, on) -> on == RunOn.GPU && !MnnRoute.takes(ModelCatalog.byId(id)) }

    /**
     * ⭐⭐ The families measured on the GPU route (`docs/GPU-ROUTES.md` §8): Auto's default where HMX is off.
     * FLUX.2 (Klein 4B 188 s at 1024², Klein 9B 299 s at 512x768 streamed, the S25's Adreno 830). ⚠ A family joins only
     * with a measured picture, time and footprint ([DitMemoryPlan.gpuFootprint]); the rest stay as before.
     */
    val GPU_FAMILIES: Set<Family> = setOf(Family.FLUX2)

    /**
     * ⚠ Diagnostic only (`nightmare-gpu-families.txt`, family names): more families treated as measured, so one can be
     * measured on the phone before it joins [GPU_FAMILIES]. Read at launch by [BackendProcess.readGpuFamilies].
     */
    @Volatile
    internal var trialFamilies: Set<Family> = emptySet()

    /**
     * ⭐ The families whose INT8 pictures the user approved by eye, side by side with fp16 (`docs/KROMA.md` §8). INT8 makes a
     * step faster (engine `dit/136`, `dit/137`) and changes the picture a little at the same seed. Auto's since 2026-12-19
     * ([autoInt8]). ⚠ A family joins only with that approval and a measured gain. The user's yes, 2026-12-19: whole renders at 1024² on
     * a hot S25 (45 °C), fp16 / INT8: MOSS 8 steps 89 / 56 s, Anima Turbo 10 steps 43 / 38 s; Krea 2 8 steps, sampling alone,
     * 282 / 163 s. FLUX.2 Klein and Z-Image the same day, with the engine that keeps fp8 weights in INT8 (`dit/166`).
     */
    val INT8_FAMILIES: Set<Family> = setOf(Family.MOSS, Family.KREA2, Family.ANIMA_DIT, Family.FLUX2, Family.ZIMAGE)

    /**
     * ⭐ Single models approved like a family of [INT8_FAMILIES], where the rest of their family is not measured. Qwen Image 2.1 Turbo,
     * 2026-12-24 ("make the default the faster one"): 1024² at 42 to 45 °C, 110 to 152 / 74 to 85 s (`dit/240`, `docs/DIT.md` §9b). Its
     * 16-bit launch keeps the graph it had ([BackendProcess.QWEN21_FUSED_KEY]). ⚠ Not the base model: its FP8 file has a scale per row
     * and separate gate weights, so `dit/240` leaves its blocks on separate ops. Nor an import, for the same reason.
     */
    val INT8_MODELS: Set<String> = setOf("qwen_image_2_1_turbo")

    /**
     * ⭐ Where Auto runs an [INT8_MODELS] model in INT8: v79, the S25's class, with a measured pair (2026-12-25, 1024², 8 steps:
     * 98 s of sampling in fp16, 48 in INT8, both clean); and v75, the S25 held to it with the chip's own 2.75 GiB and `all=disk`, no real
     * 8 Gen 3 yet; and v73 the same way at 2.0 GiB, experimental ([ModelSpec.v73ExperimentalOn]). ⚠ v81 keeps fp16 in Auto and INT8 as a pick: its
     * skel packs the 8-bit numbers with code of its own (`dit/115`, `__HVX_ARCH__ >= 81`), and no Gen 5 phone has made the pair.
     */
    private val INT8_MODEL_AUTO_ARCHES = setOf(73, 75, 79)

    /** ⭐ The one video model Auto runs in INT8, where [videoInt8] offers it. */
    private const val INT8_VIDEO_AUTO = "wan22_ti2v_turbo"

    /**
     * ⭐ Single models whose INT8 is a pick on v75 and up, and Auto's only where [INT8_PICK_AUTO] says so: every large product of theirs is a Q4_0 the INT8 unit takes, and their
     * blocks are fused with it (engine `dit/285`, `dit/286`; [BackendProcess.fusedEnv]). FLUX.3 and Fibo 2.0 Edit Turbo ran on
     * the S25, 2026-12-26: text to image passed by eye. Fibo 2.0 Dev has not run in INT8. v75 and up, as the families of [INT8_FAMILIES].
     */
    val INT8_PICKS: Set<String> = setOf("flux3_klein", "fibo2_edit_turbo", "fibo2_dev", "minimax_h3_image", "ideogram_4_turbo", ModelCatalog.KREA2_EDIT, ModelCatalog.KREA2_IDENTITY) + MossModes.IDEOGRAM46_IDS

    /**
     * ⭐ The NPU generations where Auto runs an [INT8_PICKS] model in INT8, each with measured pairs whose pictures passed by eye. The S25,
     * 2026-12-26, 1024², text to image, 37 to 44 °C, four pairs each with the order alternating, sampling in fp16 / INT8: FLUX.3 Klein (16 steps)
     * 117 to 152 / 67 to 77 s, Fibo 2.0 Edit Turbo (4 steps) 65 to 87 / 34 to 41 s.
     * Two edit pairs each the same day, no loss seen: new words on a sign, right in all four; and "a winter night with snow", where Fibo drew the
     * same snow in both and no night, and FLUX.3 hardly anything in both (41.3 dB between them): its own weakness (`docs/FLUX3.md` §3), not INT8's.
     * MiniMax H3 Image (6 steps), 2026-12-29, 24 to 28 °C: 1024² in 54 to 61 s against 59 to 65 in fp16, both with the fused blocks (`dit/293`), and 75 to 77 as
     * it ran before; three prompts, letters and skin at full size. INT8 with the fused blocks against how it ran before: 2048x3072 198 s / 407, an edit at 1536² 208 / 367, one
     * pair each with the order swapped between them, 23 to 29 °C; the edit wrote the new words right in both. ⚠ On v75 and v81 a pick only, on separate ops ([BackendProcess.h3FusedEnv]): never run.
     * Ideogram 4.6 (3 steps), 2026-12-31, 768², 36 to 40 °C, on separate ops: text to image 24.0 and 26.1 s against 29.5 in fp16, an edit 31.9 against 41.9 (started warmer); the
     * words on the sign right in all. On v75 at 2.75 GiB and v73 at 2.0 it is the S25 held to them, one text picture each and an edit on v73, clean; no real one yet, and v73 in fp16 never run. v81 a pick.
     * Ideogram 4 (8 steps), 2026-12-31, 768², 8 to 14 °C, one pair on next16, INT8 with the fused blocks: sampling 57.0 s against 67.1 in fp16, the whole request 62.0 against 72.5; a menu of
     * four lines and prices right in both. v79 alone: nothing else was run.
     * ⚠ The two Krea edits are a pick alone until a phone has made their pair, although Krea 2 itself runs in INT8 ([INT8_FAMILIES]).
     * ⚠ With the fused blocks: an engine without `dit/285` and `dit/286` runs them on separate ops, unmeasured. ⚠ Not Fibo 2.0 Dev: never run.
     */
    private val INT8_PICK_AUTO: Map<String, Set<Int>> = mapOf("flux3_klein" to setOf(79), "fibo2_edit_turbo" to setOf(79), "minimax_h3_image" to setOf(79), "ideogram_4_turbo" to setOf(79)) +
        MossModes.IDEOGRAM46_IDS.associateWith { setOf(73, 75, 79) }

    /** ⭐ The models that run INT8 on v73 beside a right fp16 unit (8 Gen 2; Qwen on the 7+ Gen 3 too). */
    private fun int8OnV73(spec: ModelSpec): Boolean = spec.id in INT8_MODELS || 73 in INT8_PICK_AUTO[spec.id].orEmpty()

    /** ⚠ A test's families in place of [INT8_FAMILIES]. */
    @androidx.annotation.VisibleForTesting
    internal var int8ForTest: Set<Family>? = null

    /** ⭐ The Run on rows a model shows: [RunOn.NPU_INT8] only where it is approved. */
    fun rows(spec: ModelSpec): List<RunOn> =
        // ⭐ Video: the GPU and CPU were never an option. Fun Control's Auto is the 16-bit NPU, so two rows that differ; Wan 2.2
        // Turbo's is INT8 ([INT8_VIDEO_AUTO]), so it has the 16-bit NPU as a row of its own.
        if (MnnRoute.takes(spec)) listOf(RunOn.AUTO, RunOn.GPU, RunOn.CPU)
        else if (spec.id == INT8_VIDEO_AUTO) listOf(RunOn.AUTO, RunOn.NPU, RunOn.NPU_INT8)
        else if (spec.family == Family.WAN) listOf(RunOn.AUTO, RunOn.NPU_INT8)
        else RunOn.entries.filter { it != RunOn.NPU_INT8 || int8Approved(spec) }

    private fun int8Approved(spec: ModelSpec): Boolean =
        int8ForTest?.let { spec.family in it } ?: (spec.family in INT8_FAMILIES || spec.id in INT8_MODELS || spec.id in INT8_PICKS)

    /** ⭐ INT8 in force, picked or Auto's ([autoInt8]): the launch sets `GGML_HEXAGON_W8A8` ([BackendProcess.hmxEnv]). */
    fun int8(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn? = null): Boolean =
        spec != null && when (effective(spec, caps, pick ?: choice(spec.id))) {
            RunOn.NPU_INT8 -> true
            RunOn.AUTO -> autoInt8(spec, caps)
            else -> false
        }

    /**
     * ⭐⭐ Auto runs [spec] in INT8 (the user, 2026-12-19): wherever the INT8 row could be picked ([whyNot] is null), so a
     * 16-bit or K-quant import stays 16-bit, and only where Auto is on the NPU at all.
     */
    fun autoInt8(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        (spec.family != Family.WAN || spec.id == INT8_VIDEO_AUTO) && (spec.id !in INT8_PICKS || caps.arch in INT8_PICK_AUTO[spec.id].orEmpty()) && (spec.id !in INT8_MODELS || caps.arch in INT8_MODEL_AUTO_ARCHES) && offered(spec, caps) && !gpu(spec, caps, RunOn.AUTO) && whyNot(spec, RunOn.NPU_INT8, caps) == null

    fun gpuFamily(f: Family): Boolean = f in GPU_FAMILIES || f in trialFamilies

    /**
     * ⭐ The model's DiT is one the Adreno kernels run: a GGUF (no FP8 on OpenCL). A catalogue model with a GGUF build
     * ([ModelSpec.buildFor] then installs it), an import whose weights are `dit.gguf` (every Mr.J model is Q4_0).
     */
    fun gpuFile(spec: ModelSpec): Boolean =
        if (spec.isCustom) spec.requiredFiles.firstOrNull() == CustomModels.DIT_GGUF
        else (spec.files + spec.builds.flatMap { it.files }).any { it.name == CustomModels.DIT_GGUF }

    /** ⭐ Why this phone cannot do [on] for [spec], or null when it can. */
    enum class No { NO_OPENCL, GPU_FAILED, UNTESTED, NOT_GGUF, NO_NPU, NPU_HANGS, CHIP_BLOCKED, INT8_CHIP, INT8_WEIGHTS, INT8_ALWAYS, INT8_FAILED }

    fun whyNot(spec: ModelSpec, on: RunOn, caps: DeviceProbe.Caps = DeviceProbe.caps()): No? = if (MnnRoute.takes(spec)) when (on) {
        RunOn.AUTO, RunOn.CPU -> null
        RunOn.GPU -> if (MnnRoute.hasOpenCl) null else No.NO_OPENCL
        RunOn.NPU, RunOn.NPU_INT8 -> No.NO_NPU
    } else when (on) {
        RunOn.AUTO -> null
        // ⚠ A CPU pick took a [ModelSpec.hexOnly] model's build away, and with it the menu that undoes the pick.
        RunOn.CPU -> if (spec.hexOnly) No.UNTESTED else null
        RunOn.GPU -> when {
            !DitGpu.hasOpenCl -> No.NO_OPENCL
            DitGpu.failed -> No.GPU_FAILED
            DitGpu.offSnapdragon(caps) -> No.UNTESTED  // ⚠ nobody tried to start it there
            spec.hexOnly -> No.UNTESTED
            !spec.gpu && !spec.gpuNoHmx && !gpuFamily(spec.family) -> No.UNTESTED
            !gpuFile(spec) -> No.NOT_GGUF
            else -> null
        }
        // ⭐ The fused INT8 op is in the v75-v81 skels and wants fp16 HMX beside it (`dit/136`). The 8s Gen 3 and 8s Gen 4 run
        // INT8 already, as their only matrix unit ([ModelSpec.i8HmxOn]): the row says so ([No.INT8_ALWAYS]).
        RunOn.NPU_INT8 -> whyNot(spec, RunOn.NPU, caps) ?: when {
            RunOn.NPU_INT8 !in rows(spec) -> No.UNTESTED  // (no row shows this one)
            spec.i8HmxOn(caps) -> No.INT8_ALWAYS
            // ⭐ v73 with a right fp16 unit (8 Gen 2, 7+ Gen 3) for [INT8_MODELS] and Ideogram 4.6 alone ([int8OnV73]), as Wan runs there ([ModelSpec.v73VideoInt8]).
            (caps.arch !in 75..81 && !(caps.arch == 73 && int8OnV73(spec))) || spec.noHmxOn(caps) -> No.INT8_CHIP
            // ⭐ The engine tests its INT8 products at every INT8 launch. Until 2026-12-24 a failure was remembered and Auto chose INT8 again.
            DeviceProbe.hmxI8Bad -> No.INT8_FAILED
            !spec.int8Helps -> No.INT8_WEIGHTS
            else -> null
        }
        RunOn.NPU -> when {
            !caps.qualcomm -> No.NO_NPU
            HexAnima.wants(spec, caps) -> null
            BackendProcess.ditOnCpu(caps) -> No.NPU_HANGS
            spec.chipBlocked(caps) -> No.CHIP_BLOCKED
            else -> null
        }
    }

    /** ⭐ The Run on menu offers it: DiT picture models, the video models with an INT8 mode to pick ([videoInt8]), and MNN models ([MnnRoute]). */
    fun offered(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        MnnRoute.takes(spec) || spec.isDit && !spec.matte && !GpuSteps.wants(spec, caps) && (spec.family != Family.WAN || videoInt8(spec, caps))

    /**
     * ⭐ Wan 2.2 Turbo and Fun Control on the 8 Elite: 21 % faster measured on Turbo at
     * 1280x704; at 832x480 it was 3 to 14 % (`docs/ENGINE-PERF.md` §6), and the clip is a slightly different take. Turbo's Auto is INT8
     * (the user, 2026-12-25, over two clips side by side); Fun Control's stays 16-bit, never timed. ⚠ v79 alone: the
     * other chips were not asked for or have a route of their own ([ModelSpec.int8VideoOn]). Gone once the int8 self-test fails.
     */
    fun videoInt8(spec: ModelSpec, caps: DeviceProbe.Caps): Boolean =
        spec.id in ModelCatalog.INT8_VIDEO_IDS && caps.known && caps.qualcomm && caps.arch == 79 && !caps.ditNoHmx && !DeviceProbe.hmxI8Bad

    /** ⭐ The pick in force: the person's when this phone can do it, else Auto. */
    fun effective(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn = choice(spec.id)): RunOn {
        if (!offered(spec, caps)) return RunOn.AUTO
        return if (whyNot(spec, pick, caps) == null) pick else RunOn.AUTO
    }

    /**
     * ⭐⭐ Whether [spec] renders on the GPU ([DitGpu.runs] reads this): a GPU pick, or Auto's rule ([ModelSpec.gpuOn]
     * where [DitGpu.autoWanted]). ⚠ An NPU or CPU pick is never the GPU.
     */
    fun gpu(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn = choice(spec.id)): Boolean = if (MnnRoute.takes(spec)) MnnRoute.gpu(spec, caps, effective(spec, caps, pick)) else when (effective(spec, caps, pick)) {
        RunOn.GPU -> true
        RunOn.NPU, RunOn.NPU_INT8 -> false
        // ⚠ Off a Snapdragon the route IS the CPU ([DitGpu.onCpu]): the pick keeps the build and the files Auto has there.
        RunOn.CPU -> DitGpu.offSnapdragon(caps) && auto(spec, caps)
        RunOn.AUTO -> auto(spec, caps)
    }

    /** ⭐ Auto's rule. ⚠ A phone without an OpenCL driver still takes a model proven on the CPU of one ([ModelSpec.anyPhone]). */
    private fun auto(spec: ModelSpec, caps: DeviceProbe.Caps): Boolean =
        spec.gpuOn(caps) && (DitGpu.autoWanted(caps) || spec.anyPhone && DitGpu.offSnapdragon(caps)) && !npuFirst(spec, caps)

    /**
     * ⭐ FLUX.2 Klein 4B, imports too, on the 8s Gen 3 and 8s Gen 4 (the user, 2026-12-22; the 7 Gen 4 follows, unmeasured): the NPU's INT8 matrix unit, not the GPU those chips
     * default to (`docs/ENGINE-PERF.md` §5d). ⚠ Only while INT8 works there ([ModelSpec.i8HmxOn]): without it the NPU is far
     * slower than the GPU. ⚠ Not Klein 9B ([ModelSpec.ownDitParts]): not measured there on INT8, so it keeps the GPU (GitHub #105). The Settings switch set by hand decides, as before; so does a Run on pick.
     */
    internal fun npuFirst(spec: ModelSpec, caps: DeviceProbe.Caps): Boolean =
        spec.family == Family.FLUX2 && !spec.ownDitParts && !Prefs.ditGpuSetByHand && spec.i8HmxOn(caps)

    /** ⭐ A CPU pick: the whole DiT on the CPU (`NM_DIT_BACKEND`, [BlankDiagnosis.CPU_ALL]). */
    fun cpu(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn? = null): Boolean =
        spec != null && effective(spec, caps, pick ?: choice(spec.id)) == RunOn.CPU

    /**
     * ⭐ GitHub #104: HexAnima's v69 NPU route (8 Gen 1) runs under Auto or an NPU pick; a GPU or CPU pick skips it.
     */
    fun hexAnima(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn? = null): Boolean =
        spec != null && HexAnima.wants(spec, caps) &&
            effective(spec, caps, pick ?: choice(spec.id)).let { it == RunOn.AUTO || it == RunOn.NPU || it == RunOn.NPU_INT8 }

    /** ⭐ An NPU pick: the NPU even where Auto would take the GPU. */
    fun npu(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        spec != null && effective(spec, caps).let { it == RunOn.NPU || it == RunOn.NPU_INT8 }
}
