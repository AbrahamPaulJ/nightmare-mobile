package com.abrah.nightmare

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.concurrent.withLock

/**
 * Starts and stops the forked C++ backend as a child process of this app.
 *
 * ⚠ The shape of this is taken from DreamUI's `BackendService.kt`, deliberately
 * and almost verbatim, because every constraint below was learned the expensive
 * way there:
 *
 *  1. **The executable lives in `nativeLibraryDir`.** It is named `.so` but is
 *     an ELF *executable*, not a library. Android blocks exec from the writable
 *     app data dir; `nativeLibraryDir` is not writable, and is the one place
 *     execution is allowed. `useLegacyPackaging = true` in build.gradle.kts is
 *     what makes it a real file there rather than a zip entry.
 *  2. **The QNN libs ship as ASSETS, not jniLibs**, and are copied to a private
 *     dir at first run. `DSP_LIBRARY_PATH` must point at that dir or the Hexagon
 *     side cannot find `libQnnHtpV79Skel.so` and NPU init fails with
 *     `error: 1002` — a message that names neither the variable nor the file.
 *  3. **`LD_LIBRARY_PATH` alone is not enough.** Both variables are required.
 */
object BackendProcess {

    private const val TAG = "BackendProcess"

    /** ⭐ Anima's ggml-hexagon fusions: all but `MUL_MAT_ADD` (bit 8) — see the launch env. */
    internal const val ANIMA_OPFUSION = "246"

    /** ⭐ The families whose adds `MUL_MAT_ADD` computes wrong — see the launch env. */
    internal val NO_MM_ADD_FUSION = setOf(Family.ANIMA_DIT)

    /** ⭐ The pixels a wired reference is encoded at below v79 (~0.5 MP, 724²) — see the launch env. */
    internal const val REF_CAP_PIXELS = 524_288
    /** ⚠ Internal, not private: [DeviceProbe] runs the same binary with `--device_info`. */
    const val EXECUTABLE = "libstable_diffusion_core.so"

    /** ⭐ The DiT engine the backend dlopens for FLUX.2 / Z-Image (upstream local-dream 3.0). */
    const val DIT_ENGINE = "libdit_engine.so"
    /** ⭐ Where its Hexagon skels ride in the APK — copied into the runtime dir. */
    const val DIT_ASSETS = "ditlibs"
    private const val RUNTIME_DIR = "qnnruntime"
    /** Upstream-compatible package marker for a v-prediction checkpoint. */
    const val V_PRED_MARKER = "V_PRED"

    /** Launch-bound flag derived solely from the selected model directory. */
    internal fun vPredictionArgs(model: File): List<String> =
        if (File(model, V_PRED_MARKER).isFile) listOf("--use_v_pred") else emptyList()

    /** ⭐ Another model's folder [dir] as [spec] launches from it: without what would make another model of it ([ModelSpec.notMineIn]). */
    internal fun lentDir(context: Context, spec: ModelSpec?, dir: File, link: (File, File) -> Unit = SharedFiles::symlink): File {
        val without = spec?.notMineIn(dir).orEmpty()
        return if (without.isEmpty()) runCatching { SharedFiles.launchDir(context, dir) }.getOrDefault(dir)
        else SharedFiles.launchDirWithout(context.filesDir, dir, without, link)
    }

    internal fun modelLaunchArgs(backendType: String, model: File): List<String> = buildList {
        add("--type"); add(backendType)
        add("--model_dir"); add(model.absolutePath)
        addAll(vPredictionArgs(model))
    }

    @Volatile
    private var process: Process? = null

    /**
     * ⚠ Set from [start]'s `context`, read by [stop] and the monitor thread —
     * both need one to drive [BackendKeepAliveService] and neither is handed
     * one directly. `applicationContext`, so it outlives whichever Activity
     * happened to call [start].
     */
    @Volatile
    private var appContext: Context? = null

    /** Newest-first, same convention as the harness log. */
    val output = ArrayDeque<String>()

    /** ⭐ ggml-hexagon's HMX count, 0 where HMX makes a DiT picture grey or noise ([DeviceProbe.DIT_NO_HMX_SOCS]). */
    const val NO_HMX_KEY = "GGML_HEXAGON_NHMX"

    /** ⭐ Engine `dit/115`: eligible matmuls (Q4_0, Q8_0, FP8 weights) through INT8 HMX. */
    const val W8A8_KEY = "GGML_HEXAGON_W8A8"

    /** ⭐ Engine `dit/115`: HMX stays on but runs no fp16 kernel; flash attention, convolutions and the rest take HVX. */
    const val I8ONLY_KEY = "GGML_HEXAGON_HMX_I8ONLY"

    /**
     * ⭐ Engine `dit/302`: one frame of a 3D convolution (the full Wan and Qwen decoders, Wan's start picture) on the INT8 unit. ⚠ The engine has it ON
     * unless "0", and only where [I8ONLY_KEY] is set, so the app says "0" there ([I8_UNIT]) until its pictures have been judged on a phone.
     */
    const val CONV3D_I8_KEY = "NM_CONV3D_I8"

    /** ⚠ The one place that asks the DiT engine for the INT8 unit alone: never [I8ONLY_KEY] without [CONV3D_I8_KEY] (`Int8UnitTest`). */
    internal val I8_UNIT = mapOf(I8ONLY_KEY to "1", CONV3D_I8_KEY to "0")

    /** ⭐ Engine `dit/211`: Q4_1 weights through INT8 HMX too. Wan alone sets it ([hmxEnv]). */
    const val W8A8_Q4_1_KEY = "GGML_HEXAGON_W8A8_Q4_1"

    /**
     * ⭐ Engine `dit/331` (next22): in INT8 a product of this many columns and more goes to the matrix unit in the quicker way, about 7 % off Krea 2's
     * steps on the S25 with the same picture. ⚠ Krea 2 on v79 alone: on other chips it has not
     * run, and Klein was slower with it. Not its edits; with a person's own LoRA the engine keeps its old rule by itself.
     */
    const val W8A8_MIN_COLS_KEY = "GGML_HEXAGON_W8A8_MIN_COLS"

    /** ⭐ The families measured with it: Wan's DiT, and both Ideograms, whose text encoder has four Q4_1 weights. */
    private val Q4_1_IN_INT8 = setOf(Family.WAN, Family.IDEOGRAM, Family.IDEOGRAM46)

    /**
     * ⭐ Engine `dit/240`: "0" builds Qwen Image 2.1's blocks from separate ops, as every engine before it did. INT8 needs the fused ones;
     * 16-bit keeps the old graph, so an NPU pick draws the earlier picture at the same seed and a chip below v75 runs nothing new.
     */
    const val QWEN21_FUSED_KEY = "NM_QWEN21_FUSED"

    /** ⭐ Engine `dit/285` and `dit/286`: "1" fuses FLUX.3's and Fibo 2.0's blocks, which INT8 wants. Off in the engine, so 16-bit keeps its pictures. */
    const val FLUX3_FUSED_KEY = "NM_FLUX3_FUSED"
    const val FIBO2_FUSED_KEY = "NM_FIBO2_FUSED"

    /**
     * ⭐⭐ Pure: the matrix-unit half of a DiT launch's environment. Where the model runs without fp16 HMX
     * ([ModelSpec.noHmxOn]), the decode goes to the CPU (without fp16 HMX the VAE's HMX-repacked convolutions abort at
     * 1024², and on the S25 forced to v73 the INT8 launch's decode on the NPU took 85 s), and the DiT runs on INT8 HMX
     * where [ModelSpec.i8HmxOn] (`docs/ENGINE-PERF.md` §5a), else with HMX off. Empty everywhere else, but for INT8, Auto's or
     * the person's pick ([DitRoute.int8]).
     */
    internal fun hmxEnv(spec: ModelSpec?, caps: DeviceProbe.Caps, tinyDecoder: String? = null): Map<String, String> =
        unitEnv(spec, caps, tinyDecoder) + qwenFusedEnv(spec, DitRoute.int8(spec, caps) || int8Turbo(spec, caps)) + fusedEnv(spec, DitRoute.int8(spec, caps))

    /** ⭐ Qwen Image 2.1 Turbo on the INT8 unit alone: measured there with its fused blocks. ⚠ An import keeps the old graph, as it always ran. */
    private fun int8Turbo(spec: ModelSpec?, caps: DeviceProbe.Caps): Boolean = spec != null && spec.qwenOnSChip(caps) && spec.i8HmxOn(caps)

    /** ⭐ Pure: [QWEN21_FUSED_KEY] off for every Qwen Image 2.1 launch that does not run in [int8]; empty for the rest. */
    internal fun qwenFusedEnv(spec: ModelSpec?, int8: Boolean): Map<String, String> =
        if (spec?.family == Family.QWEN21 && !int8) mapOf(QWEN21_FUSED_KEY to "0") else emptyMap()

    /** ⭐ Pure: a `krea2` launch whose pictures are references, not a start picture ([NATIVE_EDIT_KEY]). ⚠ Not Ideogram 4, which reads none. */
    internal fun nativeEdit(family: Family?, plainStart: Boolean): Boolean =
        family == Family.FLUX3 || family == Family.IDEOGRAM46 || family == Family.KREA2_EDIT || (family == Family.H3IMAGE && !plainStart)
    internal const val NATIVE_EDIT_KEY = "NM_DIT_NATIVE_EDIT"

    /**
     * ⭐ How the engine reads the picture of a Krea edit (`dit/324`, `dit/330`): as its LoRA was trained. ⚠ Boost 1 for both: at 2 the Identity LoRA kept no more of
     * a face over 7 scenes (rented A40, 2027-01-01), held on to the photo's old background, and costs the NPU a table of tokens x tokens.
     */
    internal const val REF_ARGS_KEY = "NM_DIT_REF_ARGS"
    internal fun refArgs(spec: ModelSpec?): String? =
        spec?.takeIf { it.family == Family.KREA2_EDIT }?.let { "preset=krea2_edit,ref_boost=1" }

    /** ⭐ Pure: the fused blocks of a [DitRoute.INT8_PICKS] model, on in [int8] alone. */
    internal fun fusedEnv(spec: ModelSpec?, int8: Boolean): Map<String, String> = when {
        !int8 || spec?.id !in DitRoute.INT8_PICKS -> emptyMap()
        spec?.family == Family.FLUX3 -> mapOf(FLUX3_FUSED_KEY to "1")
        spec?.family == Family.IDEOGRAM46 || spec?.family == Family.IDEOGRAM -> emptyMap()  // their own chips: [ideogramFusedEnv]
        spec?.family == Family.H3IMAGE -> emptyMap()  // fused in fp16 too, by [h3FusedEnv]
        spec?.family == Family.KREA2_EDIT -> emptyMap()  // Krea 2's blocks are fused in the engine as they are
        else -> mapOf(FIBO2_FUSED_KEY to "1")
    }

    /**
     * ⭐ Pure: engine `dit/317`, Ideogram 4.6's blocks from fused ops, in INT8 on v79 and v75. Measured on the S25 (2026-12-31, 768², 3 steps, 18 to 22 °C), sampling off / on:
     * text 18.5 and 18.7 / 16.3 and 16.7 s, small lettering 18.9 / 16.3, an edit 22.7 / 17.7, held to v75 20.9 / 16.6; every op of the 34 blocks fused, the words right in all.
     * ⚠ Not run, so off: 16-bit, v81. On v73 the engine would fuse only a part.
     * ⭐ Ideogram 4 (8 steps) on v79 alone, where it was run: its pair is at [DitRoute.INT8_PICKS]' Auto list.
     */
    internal fun ideogramFusedEnv(spec: ModelSpec?, caps: DeviceProbe.Caps, int8: Boolean, noFusion: Boolean): Map<String, String> =
        if (int8 && (spec?.family == Family.IDEOGRAM46 && likeTheS25(caps, noFusion, arch = 75) ||
                (spec?.family == Family.IDEOGRAM46 || spec?.family == Family.IDEOGRAM) && likeTheS25(caps, noFusion))) mapOf(IDEOGRAM_FUSED_KEY to "1") else emptyMap()

    /** ⭐ Engine `dit/317`: Ideogram's fused blocks, off unless "1" ([ideogramFusedEnv]). */
    const val IDEOGRAM_FUSED_KEY = "NM_IDEOGRAM_FUSED"

    /** ⭐ Pure: a chip somebody measured or the table names, v79, with fp16 HMX, whose fusions work: what the S25's runs speak for. [arch]: another one it was held to. */
    private fun likeTheS25(caps: DeviceProbe.Caps, noFusion: Boolean, arch: Int = 79): Boolean =
        caps.qualcomm && !caps.ditNoHmx && !noFusion && caps.arch == arch && (caps.measured || caps.soc.uppercase() in DeviceProbe.SOC_TO_ARCH)

    /**
     * ⭐ Pure: engine `dit/253`, Wan's q, k, v and first feed-forward layer as fused ops. The engine fuses only when asked, and the app
     * asks only for [WAN_FUSED] on v79: a new Wan model or chip stays off until somebody measures it and adds it here.
     */
    internal fun wanFusedEnv(spec: ModelSpec?, caps: DeviceProbe.Caps, noFusion: Boolean): Map<String, String> =
        if (spec?.id in WAN_FUSED && likeTheS25(caps, noFusion)) mapOf(WAN_FUSED_KEY to "1") else emptyMap()

    /** ⭐ Engine `dit/253`: Wan's fused ops, off unless "1" ([wanFusedEnv]). */
    const val WAN_FUSED_KEY = "NM_WAN_FUSED"

    /**
     * ⭐ Pure: engine `dit/293`, MiniMax H3's blocks from fused ops, for the turbo file ([ModelCatalog.isH3Turbo]) on v79. Measured on the S25
     * (2026-12-27, 1280x704, 22 frames): 54 to 60 s a step against 83 to 104 in 16-bit, 33.3 dB from a graphics card's clip; 8-bit drawn and looked at
     * too. H3 Image the same (2026-12-29): 1024² in 59 to 65 s against 75 to 77, the lowest free memory no lower.
     * ⚠ Not run, so off: FastH3's file, H3 Reference, a person's own GGUF, v81.
     */
    internal fun h3FusedEnv(measuredFile: Boolean, caps: DeviceProbe.Caps, noFusion: Boolean): Map<String, String> =
        if (measuredFile && likeTheS25(caps, noFusion)) mapOf(H3_FUSED_KEY to "1") else emptyMap()

    /**
     * ⭐ Pure: engine `dit/342` (GitHub #246): MiniMax H3's decoder compares each piece's tiles where they overlap, and a piece whose tiles differ by more than
     * [H3_TILE_LIMIT] levels of 255 is decoded once more. Measured (S25, 2027-01-02, next22, one scene at 384x384, 512x512 and 832x480): clean clips 22 to 49,
     * the block of the report mostly 50 to 90. A piece more took 28 s of 56 at 512x512x39. ⚠ A clean piece comes back with the same bytes: a false alarm costs time alone.
     */
    internal fun h3TileCheckEnv(spec: ModelSpec?): Map<String, String> =
        if (spec?.backendType == ModelCatalog.H3) mapOf("NM_H3_TILE_CHECK" to H3_TILE_LIMIT.toString()) else emptyMap()

    const val H3_TILE_LIMIT = 60

    /** ⭐ Engine `dit/293`: H3's fused blocks, off unless "1" ([h3FusedEnv]). */
    const val H3_FUSED_KEY = "NM_H3_FUSED"

    /**
     * ⭐ The 5B models. Turbo at 832x480 on the S25: sampling 16 % faster in 8-bit, 15 % in 16-bit; the 5B with Fun Control's speed LoRA 12 % in 8-bit.
     * ⚠ Not measured, so off: both 14B, the 1.3B, and any of them on v81.
     */
    private val WAN_FUSED = setOf("wan22_ti2v_turbo", "wan22_fun5b_control")

    /**
     * ⭐ Pure: engine `dit/289`, a FLUX.2 decode in the largest pieces that fit. Its group norm takes its statistics from the tile, so the
     * 256 px tiles of a run that reads a picture gave plain skies and walls square patches of another colour (`docs/VAE-TILES.md`).
     * The value is the MB that stay free: the engine reads the free RAM at the decode itself and takes one piece, two large tiles, 512 px tiles, or
     * today's when there is no room. [elsewhere]: the GPU or the CPU does part of this launch.
     * ⚠ FLUX.3 and Fibo 2.0 have the same decoder and stay with their tiles: neither has run with it.
     * ⚠ v79 only. Below it the engine has a budget of 1.5 to 2.75 GiB and a real 8 Gen 3 refused such a buffer; a buffer the DSP
     * cannot map at its first use ends the engine, which no check on the free RAM sees.
     */
    internal fun decodeWholeEnv(spec: ModelSpec?, caps: DeviceProbe.Caps, noFusion: Boolean, elsewhere: Boolean): Map<String, String> =
        if ((spec?.family == Family.FLUX2 || spec?.family == Family.MOSS) && !elsewhere && likeTheS25(caps, noFusion)) mapOf(DECODE_WHOLE_KEY to DECODE_KEEPS_MB.toString()) else emptyMap()

    /** ⭐ Engine `dit/289` ([decodeWholeEnv]). */
    const val DECODE_WHOLE_KEY = "NM_VAE_DECODE_WHOLE"

    /** ⭐ At 1024x1024 two large tiles then ask for 3,660 MB free and 512 px tiles for 2,664. The S25 had 3.3 to 4.1 GB there and never fell under
     * 2,714 MB. Either way the square patches are gone. 1500 would have let Klein's two tiles go down to about 1.7 GB. */
    private const val DECODE_KEEPS_MB = 2000

    private fun unitEnv(spec: ModelSpec?, caps: DeviceProbe.Caps, tinyDecoder: String?): Map<String, String> = when {
        spec == null -> emptyMap()
        // Auto's or the person's pick: INT8 products, fp16 HMX for the rest. ⭐ Wan's Q4_1 weights go with them.
        DitRoute.int8(spec, caps) -> mapOf(W8A8_KEY to "1") + (if (spec.family in Q4_1_IN_INT8) mapOf(W8A8_Q4_1_KEY to "1") else emptyMap()) +
            (if (spec.family == Family.KREA2 && caps.arch == 79) mapOf(W8A8_MIN_COLS_KEY to "64") else emptyMap())
        spec.v73VideoInt8(caps) -> mapOf(W8A8_KEY to "1", W8A8_Q4_1_KEY to "1")  // Wan on the 8 Gen 2: the same, its Q4_1 weights too
        !spec.noHmxOn(caps) -> emptyMap()
        spec.i8HmxOn(caps) -> buildMap {
            putAll(matrixUnit(int8 = true))
            // ⭐ Wan's 30 Q4_1 weights are 88 % of a step on HVX: 376 s of sampling without this, 27.5 with it (`docs/ENGINE-PERF.md` §6d).
            if (spec.family in Q4_1_IN_INT8) put(W8A8_Q4_1_KEY, "1")
            when {
                int8Decode(spec, caps) -> Unit
                // ⭐ On the NPU: Z-Image's at 1024² took 1.4 s there and 33 s on the CPU, the same picture (S25 forced to v73, 43 dB).
                DitGpu.int8Tae(spec) != null && tinyDecoder != null -> put("NM_DIT_TAESD", tinyDecoder)
                else -> put("NM_DIT_BACKEND", BlankDiagnosis.CPU_VAE)
            }
        }
        else -> matrixUnit(int8 = false) + mapOf("NM_DIT_BACKEND" to BlankDiagnosis.CPU_VAE)
    }

    /** ⭐ Pure: a launch that stays off the fp16 matrix unit: on the INT8 one alone, or on none. The one place that says how, for a model ([unitEnv]) and a program ([programHmxEnv]). */
    internal fun matrixUnit(int8: Boolean): Map<String, String> = if (int8) mapOf(W8A8_KEY to "1") + I8_UNIT else mapOf(NO_HMX_KEY to "0")

    /**
     * ⭐ Pure: the same half for a launch with NO model: an ESRGAN (Remacri, UltraSharp, an import) that opens the DiT engine on the NPU by
     * itself ([start]'s `upscalerOnly`), and Image to 3D's program ([com.abrah.nightmare.three.SolidEngine]). ⚠ The upscaler got nothing until GitHub #220 was read (2026-12-24): on a chip whose fp16 matrix unit
     * returns zeros ([DeviceProbe.Caps.ditFp16Wrong], [DeviceProbe.hmxBad]) its convolutions ran on that unit. Now the INT8 one, as in a
     * DiT's process there, else none (`dit/221` then stores the weights plain). ⚠ Nothing below v73: the engine leaves HMX off there by itself.
     */
    internal fun programHmxEnv(caps: DeviceProbe.Caps): Map<String, String> =
        if (!caps.qualcomm || !caps.ditNoHmx || caps.arch < ModelCatalog.DIT_V73_MIN_ARCH) emptyMap() else matrixUnit(caps.ditI8Hmx)

    /**
     * ⭐ Pure: what an upscale-only launch gets for the diffusion upscaler ([UpscalerSpec.diffusion], engine `dit/310`): a DiT, so the 8-bit
     * matrix unit and the fusions it was measured with on the S25 (2026-12-29). ⚠ The engine reads these once, when it first opens the NPU: hence a
     * launch of its own ([restorerServer]) and not a header of the request. ⚠ Below v79 unfused, as every DiT there. ⚠ INT8 by [DitRoute]'s
     * rule: v75 to v81, and not once this phone's INT8 self-test failed; elsewhere it runs in 16 bit.
     * ⭐ Below v79 1 GiB of the model at a time (backend 064): whole it takes 2.2 GB, more than a real 8 Gen 2 gave the NPU. ⚠ On v73 the
     * other DiTs' op filter; on v75 none. That is how each drew the PC's picture on the S25 held to it (2026-12-30).
     */
    internal fun restorerEnv(caps: DeviceProbe.Caps, noFusion: Boolean): Map<String, String> =
        programHmxEnv(caps) + (if (caps.arch in 75..81 && !DeviceProbe.hmxI8Bad) mapOf(W8A8_KEY to "1") else emptyMap()) + mapOf("GGML_HEXAGON_OPFUSION" to if (noFusion || (caps.known && caps.arch < ModelCatalog.DIT_MIN_ARCH)) "0" else ANIMA_OPFUSION) +
            (if (caps.qualcomm && caps.known && caps.arch < ModelCatalog.DIT_MIN_ARCH) mapOf("NM_RESTORE_MAX_VRAM" to "1") else emptyMap()) +
            (if (caps.qualcomm && caps.arch == ModelCatalog.DIT_V73_MIN_ARCH) mapOf("GGML_HEXAGON_OPFILTER" to lowArchOpFilter(caps.arch, caps.ditI8Hmx)) else emptyMap())

    /**
     * ⭐ Pure: on an INT8-only chip this model's own decoder runs on the NPU too (engine `dit/178`, the INT8 2D convolution).
     * The FLUX.2 decoder (MOSS-Image, FLUX.2 Klein): S25 forced to v73, 896x1152, in one piece: 4.8 s against 112 s on the
     * CPU, 55.6 dB between the two, and 852 MB. ⭐ Wan 2.2's tiny TAEHV too: 7.6 s for 25 frames, 16.5 s for 49.
     * ⚠ Not the full Wan / Qwen decoders (causal 3D convolutions, still fp16 only): they stay on the CPU, and Anima takes its tiny decoder on the NPU where the phone has it ([hmxEnv]).
     */
    internal fun int8Decode(spec: ModelSpec?, caps: DeviceProbe.Caps): Boolean =
        spec != null && spec.i8HmxOn(caps) && spec.family in setOf(Family.MOSS, Family.FLUX2, Family.WAN, Family.IDEOGRAM46)

    /**
     * ⭐ One Diagnose leg's environment for the NEXT DiT launch ([BlankDiagnosis.Leg.env]); empty otherwise.
     * ⚠ In memory only and cleared by [HarnessOps.diagnoseBlank]'s `finally`: a leg must never outlive it.
     */
    @Volatile
    var diagnosticEnv: Map<String, String> = emptyMap()

    /**
     * ⭐ Diagnose is running: every launch, its control included, decodes on the NPU even on a
     * [DeviceProbe.DIT_NO_HMX_SOCS] chip, because the NPU decode is what it tests. Cleared with [diagnosticEnv].
     */
    @Volatile
    var diagnosing: Boolean = false

    /**
     * ⭐⭐⭐ **Why the backend gave up, in one line a person can act on.**
     *
     * ⚠⚠⚠ Reported 2026-09-21: importing a community FLUX checkpoint failed
     * with *"the backend would not start — see Settings > Diagnostics"*, and
     * **Settings has had no Diagnostics section since 2026-09-19**. Worse than a
     * stale pointer: [HarnessOps] already `say`s the whole backend log, but
     * `say` writes to the HARNESS log, which lived on exactly the screen that
     * was removed. So the answer existed, in full, and there was no way to read
     * it. The backend had said:
     * `parsing ComfyUI quantization metadata tensor failed:
     * 'model.diffusion_model.double_blocks.0.img_attn.proj.comfy_quant'`
     * — precise, actionable, and invisible.
     *
     * ⭐⭐ **The FIRST error, not the last.** [output] is newest-first, and the
     * last thing a failing launch prints is always the most generic: `engine
     * create failed: new_sd_ctx failed`, then `Pipeline initialization failed!`.
     * The root cause is the FIRST error the process emitted, which is the
     * OLDEST line here. Taking the newest would have reported "new_sd_ctx
     * failed" to a user whose actual problem was a quantisation format.
     *
     * ⚠ Null when nothing looks like an error — the caller then says only that
     * it would not start, rather than inventing a reason.
     */
    fun failureReason(): String? = synchronized(output) {
        // ⚠⚠ Only the NEWEST launch's lines (everything after its `exec:`). The
        // buffer holds 400 lines across launches, and "the oldest error" taken
        // over all of them named an earlier launch's failure as this one's.
        val launch = output.takeWhile { !it.startsWith(EXEC_PREFIX) }
        // ⭐ GitHub #61/#62/#142 (HONOR, SM8975): the DSP refused QNN's session before any model or arch mattered, and the
        // report quoted `loadRemoteSymbols failed with err 4000`. The DiT engine opens its own session, and ran there.
        if (launch.any { QNN_SESSION_REFUSED in it }) return NPU_SESSION_REFUSED
        // ⚠⚠ Audit A01-8: …and once the launch has taken a render, only THAT render's lines (after its `Req Rcvd`,
        // as `npuSpaceRefused` and [endWasAbnormal] cut). A render killed for memory prints nothing, and was
        // explained with an error an earlier render of the same launch had logged. ⚠ Newest-first: the lines after
        // the last request are the ones BEFORE its index.
        val mine = launch.indexOfFirst { REQUEST in it }.let { if (it >= 0) launch.take(it) else launch }
        val raw = mine.lastOrNull {
            (it.contains("[ ERROR ]") || it.trimStart().startsWith("ERROR")) && HARMLESS_ERRORS.none { h -> h in it }
        } ?: return null
        // ⭐ QNN's own words for a phone with no Hexagon NPU (GitHub #85, a MediaTek MT6835), said for a person.
        if ("No Snapdragon SOC detected" in raw) return NO_SNAPDRAGON
        // The engine prefixes `   522.3ms [ ERROR ] [dit] model_loader.cpp:270  - `.
        // Everything before the ` - ` is timing and provenance, and none of it
        // means anything to the person reading the chip.
        val afterLevel = raw.substringAfter("[ ERROR ]", raw)
        val message = if (" - " in afterLevel) afterLevel.substringAfter(" - ") else afterLevel
        return message.trim().removePrefix("ERROR:").trim().takeIf { it.isNotBlank() }
    }

    val isRunning: Boolean get() = process?.isAlive == true

    /** ⭐ Which launch is running (a new one per process), or null: what [com.abrah.nightmare.npu.WanVideoNode] compares. */
    val processId: Int? get() = process?.let { System.identityHashCode(it) }

    private const val EXEC_PREFIX = "exec: "

    /** ⚠ What the backend prints as it takes a render: "Req Rcvd: P:…" (`main.cpp`), "Video Rcvd: P:…" (`VideoEndpoint.hpp`). */
    private const val REQUEST = " Rcvd: P:"

    internal const val QNN_SESSION_REFUSED = "DspTransport.getHandle failed"

    internal const val NPU_SESSION_REFUSED =
        "this phone refused an NPU session to the runtime the SD 1.5, SDXL and Anima models use (QNN), so they cannot " +
            "start on it. The DiT models (FLUX.2, Z-Image, Anima DiT and the others) start the NPU another way, and run"

    internal const val NO_SNAPDRAGON =
        "this phone has no Snapdragon NPU, which this model needs. Nightmare's models run on Qualcomm Snapdragon chips only"

    /**
     * ⚠ `[ ERROR ]` lines every healthy launch prints, never a reason: Wan 2.2's 5-D patch tensor makes
     * ggml's gguf reader complain on every load (sd.cpp's loader copes, `docs/VIDEO-GGML.md` §3). An
     * lmkd kill at 704p was explained to the user as this line (2026-10-15).
     */
    private val HARMLESS_ERRORS = listOf(
        "'patch_embedding.weight' has invalid number of dimensions",
        // ⚠ Krea 2's text encoder is a Qwen3-VL without its vision tower, said as an ERROR on every
        // launch; a LoRA abort was reported to a tester as this line plus memory advice (2026-10-16).
        "no vision weights detected",
        // ⚠ ggml-hexagon's notes on a v73 chip (one session, the static URI), said as ERRORs on every
        // launch there; a tester's text-encoder assert was reported as "forcing ndev to 1" (2026-10-17).
        "forcing ndev to 1",
        "failed to get URI",
        // ⚠ The GPU engine keeps the Hexagon backend for NPU models, and on a v68 chip (Snapdragon 888) it notes the arch
        // as an ERROR at every launch, GPU route or not. The S21 FE's GPU crash was reported as this line (2026-11-22).
        "is under supported range",
        "FASTRPC_GET_DOMAINS query failed",
    )

    /**
     * ⭐⭐ An engine ASSERT in the newest launch, said for a person; null when there is none.
     *
     * ⚠⚠ `GGML_ASSERT` is printed bare (no `[ ERROR ]`), so [failureReason] never sees it, and the
     * backend dies on SIGABRT. `ggml_can_mul_mat` is a shape mismatch, and with a LoRA in the request
     * it is that LoRA's layout (GitHub #31's DoRA, a tester's Krea 2 LoRA loading 264/793 tensors,
     * 2026-10-16): the way round is to run without it, not to free memory.
     */
    fun assertReason(log: List<String> = newestLaunch()): String? {
        npuCrash(log)?.let { return it }
        // ⭐ An int8 file that reached the engine unconverted (Saved #7891): an import can put this right, so it says how.
        if (log.any { "I8 convrot is not available" in it }) {
            return "this imported model is stored as int8, which the engine cannot run as it is. Delete it and import the file again: the app converts it"
        }
        val line = log.lastOrNull { "GGML_ASSERT(" in it } ?: return null
        val what = line.substringAfter("GGML_ASSERT(").substringBeforeLast(") failed").trim()
        val lora = log.asReversed().firstNotNullOfOrNull { LORA_LINE.find(it)?.groupValues?.get(1) }?.substringAfterLast('/')
        return when {
            "ggml_can_mul_mat" in what && lora != null ->
                "the LoRA $lora does not fit this model (the engine stopped on a tensor shape mismatch). Run without it"
            "ggml_can_mul_mat" in what ->
                "the engine stopped on a tensor shape mismatch: this model file's layout is not supported"
            else -> "the engine stopped on an internal check: $what"
        }
    }

    /**
     * ⭐ The NPU itself stopped answering (`ggml-hex: dspqueue_read failed`, a bare `ggml_abort`, SIGABRT): said
     * as the stage it died in, not as "an assert on something in the model". A real 8 Gen 3 died so in Z-Image's
     * decode after all 36 DiT segments (2026-10-17), and Klein's 1024² in #25.
     */
    private fun npuCrash(log: List<String>): String? {
        // ⭐ Alive and silent (engine `dit/303`): the NPU owed an answer for minutes. A smaller size is no remedy for that.
        val silent = log.any { NPU_SILENT in it }
        if (!silent && log.none { "dspqueue_read failed" in it || "dspqueue_write failed" in it || "the NPU process stopped" in it }) return null
        val stage = log.lastOrNull { "executing segment" in it }?.substringAfter("] [dit] ")?.substringAfter(" - ")?.trim()
        val doing = when {
            stage == null -> null
            stage.startsWith("vae ") -> "while decoding the picture"
            else -> "while sampling"
        }
        val at = doing?.let { " $it" } ?: ""
        return if (silent) "the NPU did not answer for minutes$at, so the run was ended. Run it again; if it happens again, restart the phone"
        else "the NPU stopped responding$at. Try a smaller size"
    }

    /** ⚠ `dit/303`'s words, as `ggml_abort` prints them. */
    private const val NPU_SILENT = "the NPU has not answered for"

    /** The engine's `lora <path>:<strength>` line, one per LoRA in the request. */
    private val LORA_LINE = Regex(""" - lora (/\S+\.(?:safetensors|gguf)):[\d.]+\s*$""")

    /**
     * ⭐⭐ How the last backend process ENDED — its exit code, and whether this
     * app asked for it ([stop]). Null until one has exited.
     *
     * ⚠⚠ A backend lmkd kills leaves no `[ ERROR ]` line: the only evidence is
     * the code. Android reports a signal as 128 + its number (`[exited 143]` is
     * [stop]'s SIGTERM), so 137 is SIGKILL — memory, almost always, on a phone.
     */
    data class Exit(val code: Int, val atMs: Long, val byApp: Boolean, internal val pid: Int)

    @Volatile
    var lastExit: Exit? = null
        private set

    /**
     * ⚠ The last process started, never cleared: [stop] clears [process] first and the monitor sets [lastExit] later, so
     * a reader in between explained the end with an OLDER process's exit.
     */
    @Volatile
    private var newest: Process? = null

    @androidx.annotation.VisibleForTesting
    internal fun exitForTest(p: Process?, exit: Exit?) { newest = p; lastExit = exit }

    /** ⚠ The process [stop] is killing — its exit is ours, not a crash. */
    @Volatile
    private var stopping: Process? = null

    /**
     * ⭐⭐⭐ **Wait for a dying backend to finish dying** — up to [ms], true when
     * it has exited and its last lines are in [output].
     *
     * ⚠⚠⚠ Reported 2026-10-01 (three users, 1.6.052): `generate failed http -1 —
     * EOFException: no message`, bare. [explainOpFailure] names a dead backend
     * only when [isRunning] is false, and the socket's EOF reaches the app
     * BEFORE the kernel has reaped the process — so at that instant it was
     * still "running" and the engine's own reason was never read. ⇒ Waits on
     * the monitor's `[exited]`, not on `isAlive`: the reader thread must have
     * drained stdout too, or the reason is still in the pipe.
     */
    fun awaitExit(ms: Long): Boolean {
        val p = newest ?: return true
        val pid = System.identityHashCode(p)
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (lastExit?.pid == pid) return true
            try { Thread.sleep(25) } catch (_: InterruptedException) { return false }
        }
        return lastExit?.pid == pid
    }

    /**
     * ⭐ [lastExit] in words a person can act on, or null when it says nothing
     * (a clean 0, or an exit this app asked for).
     */
    fun exitMeaning(exit: Exit? = lastExit): String? {
        if (exit == null || exit.byApp) return null
        return describeExit(exit.code)
    }

    /** ⭐ The engine ended by itself: killed or crashed, not stopped by this app and not one that only stopped answering. */
    fun endedByItself(): Boolean = awaitExit(1_500) && lastExit?.byApp != true

    /** ⭐ Android ended it for memory, almost always ([describeExit]): nothing is wrong with the engine or its model. */
    const val KILLED = 137

    /** ⚠ Pure, so the JVM tests reach it: Android's 128 + signal convention. */
    fun describeExit(code: Int): String? = when (code) {
        0 -> null
        KILLED -> "killed by the system (SIGKILL). On a phone that is almost always Android freeing memory"
        134 -> "the engine aborted (SIGABRT). Usually an assert on something in the model it could not handle"
        139 -> "the engine crashed (SIGSEGV)"
        // ⚠ Not memory: a CPU instruction the cores lack (the i8mm engine on a Snapdragon 888 or a Tensor G1, #147).
        132 -> "the engine used a CPU instruction this phone's cores do not have (SIGILL). Please report it with this log"
        135 -> "the engine crashed (SIGBUS)"
        143 -> "terminated (SIGTERM)"
        in 129..159 -> "killed by signal ${code - 128}"
        else -> "exited with code $code"
    }

    /** ⭐ The newest launch's lines (everything after its `exec:`), oldest first. */
    fun newestLaunch(): List<String> = synchronized(output) {
        output.takeWhile { !it.startsWith(EXEC_PREFIX) }.asReversed()
    }

    /**
     * ⭐ The model the newest launch was FOR — kept after it dies, unlike
     * [launchedKey], because "which checkpoint crashed" is asked afterwards.
     */
    @Volatile
    var lastModelId: String? = null
        private set

    /** ⭐ The whole buffer (earlier launches too), OLDEST first — for an error report. */
    fun tail(max: Int = 400): List<String> = synchronized(output) {
        output.take(max).asReversed()
    }

    /**
     * ⭐⭐ The [ContextKey] the RUNNING process was launched with, or null when
     * nothing is up.
     *
     * ⚠⚠ **Nothing recorded this before, and once resolution is a live knob
     * nothing could reconstruct it.** Reconciliation used to be model-id-only —
     * `selectModel` stopped the backend, and everything else assumed the
     * running process matched `SelectedModel`. That assumption is exactly what
     * breaks when `--patch` enters the launch line: a process started at 512²
     * answers `/health` identically to one started at 768², and `/vae_decode`
     * at the wrong size decodes plausible garbage rather than failing.
     *
     * ⇒ The launch key is the only thing that can tell them apart, so it is
     * stored at the moment it is used and cleared when the process dies.
     */
    @Volatile
    var launchedKey: ContextKey? = null
        private set

    /** ⭐ The code the engine that held [launchedKey] last ended with by itself, null when [stop] did it. ⚠ Written before the key is cleared; [lastExit] is not there yet when [stop] clears it. */
    @Volatile
    var endedAs: Int? = null
        private set

    /**
     * ⭐⭐ The running launch's backend token, sent by [Backend] on every request (backend-patches
     * 042). ⚠ Never logged or put in a report. Null before the first launch: a hand-run backend
     * started without `NM_BACKEND_TOKEN` checks nothing, so the harness can still drive one.
     */
    @Volatile
    var token: String? = null
        private set

    private const val TOKEN_ENV = "NM_BACKEND_TOKEN"

    /**
     * ⭐ The abstract Unix socket the app's launches listen on (backend-patches 059), per uid so a second profile's
     * Nightmare does not collide with this one. From the PC: `adb forward tcp:18189 localabstract:<it>`.
     */
    val SOCKET_NAME: String by lazy { "nightmare_backend_" + android.os.Process.myUid() }

    /** ⭐ Set by the first launch: from then on [Backend] talks to [SOCKET_NAME], never to TCP. Null: a hand-run backend. */
    @Volatile
    var socketName: String? = null
        private set

    /** 192 random bits, hex. */
    private fun newToken(): String {
        val b = ByteArray(24)
        java.security.SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    /**
     * ⭐ The LoRAs a render goes with: the running model's OWN one first ([ModelSpec.ownLora]: MOSS-Image's speed-up), then the [picked].
     * [Ops.generate] asks this on EVERY render, whoever asks for it: the node, Diagnose, `dit_bench`, the agent API.
     * ⚠⚠ Why here and not in the node (1.6.192): it was added to `Fused.runDit` alone, and `dit_bench` rendered MOSS
     * without it, a mosaic. Derived from [launchedKey], the model that is actually running.
     */
    fun lorasSent(cfg: Double, picked: List<Pair<String, Double>>): List<Pair<String, Double>> {
        val key = launchedKey ?: return picked
        val ctx = appContext ?: return picked
        val spec = ModelCatalog.byId(key.model) ?: return picked
        val taken = if (launchedHexMoss) HexMossKnobs.loras(picked, spec.ownLora).used else picked
        return MossSpeed.sent(spec, spec.dir(ctx), cfg, lorasFitted(ctx, spec, launchedHexAnima, taken), launchedHexMoss, ownLoraWeight())
    }

    /** ⭐ GitHub #261: [picked] as [spec] needs them, an Anima 2B LoRA's blocks moved for a 2.9B ([LoraAnima29]). [hex]: the 8 Gen 1 route runs it. */
    internal fun lorasFitted(ctx: Context, spec: ModelSpec, hex: Boolean, picked: List<Pair<String, Double>>): List<Pair<String, Double>> =
        LoraAnima29.fit(picked, spec.anima29 && !hex, ctx.cacheDir, LoraLibrary.baseOverrides(ctx)).also { fitted ->
            for ((was, now) in picked.zip(fitted)) if (was.first != now.first) Log.i("Backend", "${java.io.File(was.first).name}: an Anima 2B LoRA, its blocks moved for ${spec.id}")
        }

    /** ⭐ [LoraLibrary.rewriting], for a caller with no context of its own. */
    fun <T> rewritingLora(f: java.io.File, block: () -> T): T = LoraLibrary.rewriting(appContext, f, block)

    /** ⭐ The running DiT model's weights file ([LoraKohya.ditFileOf]), or null when none is up. */
    fun launchedDitFile(): java.io.File? {
        val key = launchedKey ?: return null
        val ctx = appContext ?: return null
        val spec = ModelCatalog.byId(key.model)?.takeIf { it.family.dit } ?: return null
        return LoraKohya.ditFileOf(ctx, spec)
    }

    /** ⚠ Diagnostic: `nightmare-own-lora-weight.txt`, the strength [lorasSent] sends the own one at, for an A/B of a LoRA's card. */
    fun ownLoraWeight(): Double =
        appContext?.let { readDiagnosticFile(it, "nightmare-own-lora-weight.txt")?.toDoubleOrNull() } ?: 1.0

    /**
     * True when the running process is an upscale-only server — no checkpoint.
     *
     * ⚠ Distinct from `launchedKey == null`, which also means "nothing is
     * running": a caller has to tell "there is no backend" from "there is one,
     * and it deliberately holds no model".
     */
    @Volatile
    var upscalerServer: Boolean = false
        private set

    /** ⭐ …and that it was started for the diffusion upscaler ([restorerEnv]); it serves the others too. */
    @Volatile
    var restorerServer: Boolean = false
        private set

    /**
     * Lays this phone's QNN runtime out in `filesDir/qnnruntime`, downloading what is missing ([QnnPack]).
     *
     * ⚠ A file is kept only at the exact size [QnnPack.FILES] names, so a runtime left by another SDK (2.50, before
     * 1.6.273) is fetched again: a stale runtime shows up as a QNN context that refuses to load, pointing at the
     * model rather than at the libs.
     *
     * ⚠⚠⚠ **It writes through a `.part` file and a rename, and it does the
     * work ONCE PER PROCESS — because these same libraries are `dlopen`'d into
     * THIS process by `libnmqnn.so`, and rewriting a mapped `.so` in place is
     * fatal.** `FileOutputStream` opens with `O_TRUNC`, and truncating a file
     * makes the kernel zap every page of every mapping of it — COW'd pages
     * included. That throws away the linker's load-bias fixups in
     * `.got.plt`, so the next call into the library reads a slot holding
     * PLT0's *link-time* address and branches into an unmapped page:
     *
     *     signal 11 (SIGSEGV), SEGV_MAPERR, fault addr 0x3d37b0 (== .plt)
     *     x16 = base+0x3e8ff0 (inside .got.plt)   x17 = 0x3d37b0
     *     #01 libQnnSystem.so   #03 NativeQnn_load
     *
     * ⚠⚠ That was the "a context binary can only be loaded once per process"
     * blocker, and it was never about QNN, deserialisation or memory: it is
     * this function, called a second time by the second `QnnRunner`. Whichever
     * of the five libs is called into first after the rewrite is the one that
     * appears to crash, which is why the fault moved between `libQnnSystem`
     * and `libQnnHtp` and looked like two bugs. `docs/NEODRAGON.md` §5b.
     *
     * ⇒ **Never truncate a file this process may have mapped.** A rename swaps
     * the directory entry and leaves the old inode intact for whoever has it
     * open, which is exactly the semantics needed here.
     */
    @Volatile
    private var runtimeUnpacked: File? = null

    /** ⚠ The arch [runtimeUnpacked] was laid out for: a different [DeviceProbe.caps] arch lays it out again. */
    @Volatile
    private var runtimeArch: Int? = null

    /**
     * ⭐ Where the QNN runtime, the DiT skels and the downloaded DiT engine all
     * live: INTERNAL storage, which is the only writable place a `.so` can be
     * mapped `PROT_EXEC` from. ⚠ Separate from [prepareRuntime] because
     * [DitEngine] writes here before any backend has launched, and unpacking
     * 33 MB of QNN libraries is not what an installer wants.
     */
    fun runtimeDir(context: Context): File = File(context.filesDir, RUNTIME_DIR)

    /** ⭐ The next [prepareRuntime] lays the runtime out again ([DeviceProbe.learnPackFallback] changed the arch). */
    @Synchronized
    fun forgetRuntime() {
        runtimeUnpacked = null
        runtimeArch = null
    }

    /** A per-arch QNN library (`libQnnHtpV85Stub.so`) or the part of one, as opposed to the shared pair. */
    private val QNN_ARCH_FILE = Regex("""libQnnHtpV\d{2}(Skel|Stub)?\.so(\.part)?""")

    /** ⭐ Whether [prepareRuntime] has nothing left to download on this phone. */
    fun runtimeHere(context: Context): Boolean = runtimeMissing(context) == 0L

    /** The bytes [prepareRuntime] would download on this phone. */
    fun runtimeMissing(context: Context): Long =
        QnnPack.missingBytes(runtimeDir(context), DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList()))

    @Synchronized
    fun prepareRuntime(
        context: Context,
        isCancelled: () -> Boolean = { false },
        onProgress: (ModelInstaller.Progress) -> Unit = {},
    ): File {
        // ⚠⚠ Keyed on the arch, not "done once per process": the probe runs ON this runtime and can change the arch
        // under it. A v85 phone that had learned the v81 fallback (#61/#62) unpacked 2.50 + V81, then measured v85,
        // and the backend's 2.50 `libQnnHtp` asked for the V85 stub and found a 2.51 one left by an earlier overlay:
        // "Stub lib id mismatch: expected 2.50, detected 2.51", every NPU model dead (TG, SM8975, 1.6.209 and 211).
        val arch = DeviceProbe.caps().arch
        if (runtimeArch == arch) runtimeUnpacked?.let { return it }
        val dir = runtimeDir(context).apply { mkdirs() }
        // ⭐⭐ DOWNLOADED for this phone's NPU ([QnnPack], the user 2026-11-01): QAIRT 2.51's shared pair and the
        // device's arch trio, 35.5 to 37.9 MB once, kept through updates. Until 1.6.272 the APK carried all six 2.50 trios
        // (52 MB) because `libQnnHtp.so` dispatches on the DEVICE's arch and its Skel must be present or NPU init
        // fails outright. ⚠ An SoC we do not recognise gets every arch and lets QNN choose: slower, always correct.
        // A guessed arch is fast and fatal.
        val names = DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList())
        // ⚠ Another arch's trio left by an earlier layout is DELETED, never left for `libQnnHtp` to find: the arch it
        // dispatches to is the DEVICE's, so a stale stub of another SDK beside the wrong shared pair is the failure
        // above. Unlinking a mapped file is safe (the inode lives on for whoever has it open).
        dir.listFiles().orEmpty()
            .filter { f -> QNN_ARCH_FILE.matches(f.name) && f.name.removeSuffix(".part") !in names }
            .forEach { f -> if (f.delete()) Log.i(TAG, "removed stale ${f.name}") }
        QnnPack.legacyDir(context).takeIf { it.exists() }?.deleteRecursively()
        QnnPack.ensure(dir, names, isCancelled, onProgress)
        // ⭐ The DiT engine's Hexagon skels (`libggml-htp-v79/v81.so`), beside
        // the QNN ones on the DSP search path — upstream's `ditlibs`. FastRPC
        // hands them to the DSP by bare name; nothing on the CPU loads them.
        // ⚠ Absent from assets is not an error: a build staged without the
        // engine simply cannot run a DiT model, and says so at launch.
        for (n in context.assets.list(DIT_ASSETS).orEmpty()) {
            val dst = File(dir, n)
            val tmp = File(dir, "$n.tmp")
            context.assets.open("$DIT_ASSETS/$n").use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            tmp.setReadable(true, false)
            tmp.setExecutable(true, false)
            check(tmp.renameTo(dst)) { "cannot replace ${dst.absolutePath}" }
        }
        Log.i(TAG, "runtime: ${names.size}/${QnnPack.FILES.size} libs (${DeviceProbe.caps()}) in ${dir.absolutePath}")
        runtimeUnpacked = dir
        runtimeArch = arch
        return dir
    }

    /** Where a model must live for the app to reach it. */
    fun modelsDir(context: Context): File =
        File(ModelStorage.root(context), "models")

    /**
     * ⭐ The diagnostic override in `nightmare-spillfill.txt`: a plain integer (bytes), or null when the file is
     * absent or unreadable as one. See the note where it is read, in [start]'s `env`. ⚠ Read where every
     * diagnostic file is ([readDiagnosticFile]): it was the one still read from the public Download folder alone.
     */
    private fun readSpillFillOverride(context: Context): String? =
        readDiagnosticFile(context, "nightmare-spillfill.txt")?.takeIf { it.toLongOrNull() != null }

    /**
     * ⭐⭐ **DIAGNOSTIC: the DiT device spec**, from
     * `nightmare-dit-backend.txt` ([readDiagnosticFile]'s folder), e.g.
     * `diffusion=CPU,te=CPU,vae=CPU`. Absent (the normal case) leaves the
     * backend's own `diffusion=HTP0,te=HTP0,vae=HTP0`.
     *
     * ⚠⚠ It exists for ONE question that nothing else can ask: a LoRA applied
     * at runtime logs `apply_loras completed` and 160/160 tensors bound, and the
     * picture comes back byte-identical to the one without it. Either the
     * adapter never reaches the HTP-resident weights or something else is wrong,
     * and the only way to tell them apart is to run the SAME build on the CPU
     * path (`docs/ROADMAP.md` §2f).
     *
     * ⚠ Same shape as [readSpillFillOverride] deliberately: a file in the app's own
     * external files folder, read at launch, no UI, nothing shipped enabled.
     */
    private fun readDitBackendOverride(context: Context): String? =
        readDiagnosticFile(context, "nightmare-dit-backend.txt")?.takeIf { it.isNotEmpty() }

    /** ⚠ DIAGNOSTIC, same shape: `nightmare-dit-params.txt` → `--dit_params_backend`. */
    private fun readDitParamsOverride(context: Context): String? =
        readDiagnosticFile(context, "nightmare-dit-params.txt")?.takeIf { it.isNotEmpty() }

    /** ⚠ Moved to [DitMemoryPlan.lowArchDitBudget] (the reasons live there); kept for its callers. */
    internal fun lowArchDitBudget(spec: ModelSpec?, arch: Int): String = DitMemoryPlan.lowArchDitBudget(spec, arch)

    /** ⚠ Moved to [DitMemoryPlan.vaeTile]; kept for its callers. */
    internal fun vaeTile(spec: ModelSpec?): Int? = DitMemoryPlan.vaeTile(spec)

    /**
     * ⭐ The ops a chip below v79 keeps on the CPU (ggml-hexagon's `GGML_HEXAGON_OPFILTER`).
     * `CONV_2D_UPSCALE|CONCAT` from v75 (comments at the call). ⭐ `SWIGLU` on v73: its DMA queue's
     * 2D descriptors are 16-bit, and a row stride past 64 KB (FLUX.2 Klein's fused single-stream rows)
     * takes a fallback that faults the DSP inside `glu_swiglu_f32_per_thread` (`dspqueue_read failed
     * 0x2e`). On the CPU: Klein 9B 1024² renders the v75 picture (54.9 dB), 166 s against 149 s. v69 has the
     * same 16-bit descriptors (`dma-queue.h`'s `< 75`), so it takes the v73 filter.
     * ⭐ `SITU` (MOSS-Image, engine `dit/118`, in 1.6.411) shares that loop and faults the same way: every MOSS import on
     * a v73 chip stopped the NPU in its first block (a tester's 8s Gen 4, Saved #9376; the S25 forced to v73). Filtered, the
     * engine builds the separate steps it ran before. A new op in `act-ops.c`'s GLU loop must be listed here too.
     * ⭐ On an INT8-only launch ([ModelSpec.i8HmxOn]) neither `CONV_2D_UPSCALE` nor `SITU` is kept back: engine `dit/178` does the
     * first on INT8 HMX, `dit/182` mended the 16-bit group norm that its filter had hidden (sums added as f32, read as qf32, below
     * v79), and `dit/177` copies rows past 64 KB without the fault. ⚠ The 8 Gen 2 and the 8 Gen 3 keep their filter: not proven there.
     * ⭐ Below v75 that INT8-only launch keeps `SWIGLU` back for every family but Z-Image ([Family.ZIMAGE], NitroFusion 2
     * included: the same blocks). Z-Image's SwiGLU is a separate `ggml_swiglu_split` over w1 and w3 outputs 10,240 f32 wide,
     * so a row is 40,960 B and never reaches the wide-stride path; the S25 forced to v73 already ran it on the NPU with no
     * filter at all (`docs/DEVICES.md` lines 213-214: 512² byte for byte the v75 picture, 1024² 8 steps clean), before `dit/177`
     * existed. On the CPU it cost two graph splits in each of its blocks every step (a tester's 8s Gen 3, 168 s of sampling at 1024²).
     * ⚠ Klein keeps it: its wide fused rows were the fault, and its SwiGLU on the v73 NPU has not been rerun since `dit/177`
     * (whose crash was MOSS's SITU rows, not Klein's) and `dit/201`. MOSS and every other family keep it too.
     */
    /**
     * The arches the DiT engine carries a skel for (`assets/ditlibs`). ⭐ v69 (8 Gen 1) is ours, engine `dit/034`:
     * built from the shipped tree with v69 versions of v73's three vconv conversions, HVX only.
     * ⭐ v85 (8 Elite Gen 6) is `dit/033`: the SAME tree, built with Hexagon SDK 6.7 (the first with v85's HVX
     * intrinsics, CI 39445483546), the very change local-dream alpha.6 made. The shipped engine opens it when told 85.
     */
    val DIT_SKEL_ARCHES = setOf(69, 73, 75, 79, 81, 85)

    /**
     * ⭐ `GGML_HEXAGON_ARCH` from the chip table, or null when the table does not name this chip.
     *
     * ⚠⚠ Why (GitHub #52, a vivo SM8650, 2026-10-17): the engine asks the DSP its version, and that query failed
     * (`FastRPC capability query failed (err 12)`, 2.4 GB free); ggml-hexagon then DEFAULTS TO v73, opened a v73
     * session on a v75 DSP, failed, and aborted. [DeviceProbe.SOC_TO_ARCH] already picks which skel the app unpacks,
     * so telling the engine the same arch adds no trust. ⚠ Only a skel the engine ships ([DIT_SKEL_ARCHES]).
     * ⭐ And the 8 Gen 1 needs it: the engine floors a queried v69 at v73 and would open the v73 skel; told 69 it
     * opens ours (an env arch is taken as given, `ggml_hexagon_init`).
     */
    /**
     * ⭐ The whole DiT on the CPU: a chip KNOWN to be below v73 (a real 8 Gen 1's NPU never finishes a DiT graph, see the
     * launch). ⚠⚠ `known` first ([DeviceProbe.Caps.known]): an unrecognised chip reads as the v68 floor, and 1.6.212's
     * `arch < 73` alone put every such phone's Klein 4B encoder on the CPU (a tester: 50 s to 6 min, 2026-10-22).
     */
    internal fun ditOnCpu(caps: DeviceProbe.Caps): Boolean = belowDitNpu(caps)

    /**
     * ⭐ GitHub #104: the 8 Gen 1 trial's map limits (engine `dit/105`). A real v69 process maps far fewer buffers than
     * v73+ (HexAnima's PITFALLS: ~13 in all, 1.5-1.8 GB), and a batch of the text encoder's 64 MB weight blocks past
     * that killed it 300 ms into its first graph, on 1.6.293 and 1.6.307 alike. At most 6 buffers a batch and 640 MB
     * mapped make the DSP drop idle mappings before it holds ten blocks. Empty off the trial; an older engine ignores it.
     */
    internal fun v69MapEnv(caps: DeviceProbe.Caps, trial: Boolean = false): Map<String, String> =
        if (belowDitNpu(caps) && trial) mapOf("GGML_HEXAGON_MAX_BUFS" to "6", "GGML_HEXAGON_VMEM" to "640") else emptyMap()

    /**
     * ⚠ Pure: the launch log says the NPU process died or refused a batch (engine `dit/105`), the failures a real
     * 8 Gen 1 met where the engine used to wait for ever (GitHub #104).
     */
    internal fun npuProcessFailed(lines: Iterable<String>): Boolean = lines.any {
        "the NPU process stopped" in it || "dsp-rsp MMAP-FAILED" in it || "dsp-rsp VTCM-ACQUIRE-FAILED" in it
    }

    /** ⚠ The newest request's lines: the engine stays up after a failure, and an old one (the Chat's, the API's) was blamed on a later Run. */
    private fun newestRequest(lines: Iterable<String>): List<String> = lines.toList().takeLastWhile { "Req Rcvd: P:" !in it }

    /** ⭐ GitHub #104: the HexAnima route's runner failed in the newest request (engine `dit/109`'s error lines). */
    internal fun hexAnimaFailed(lines: Iterable<String>): Boolean = newestRequest(lines).any { l ->
        ROUTE_FAILED.any { it in l } && RUNNER_GONE.none { it in l } && NO_BUFFER.none { it in l }
    }

    /** ⭐ …or could not get its text model's buffers: the phone is short of memory, and neither the chip nor the model failed. */
    internal fun hexNoMemory(lines: Iterable<String>): Boolean = newestRequest(lines).any { l -> NO_BUFFER.any { it in l } }

    /** ⚠ …or only said "error gen": a picture's buffer it did not get reads the same as a DSP call that failed (`mossrun.cpp`, `generate`). */
    internal fun hexUnclear(lines: Iterable<String>): Boolean = newestRequest(lines).any { "(mossrun: error gen)" in it }

    /** ⭐ What the engine's log gives as the reason, without the log's own path: "the render failed (mossrun: error gen)". Null when it gives none. */
    internal fun hexWhy(lines: Iterable<String>): String? = newestRequest(lines)
        .lastOrNull { l -> "extern: " in l && (ROUTE_FAILED + RUNNER_GONE).any { it in l } }
        ?.substringAfter("extern: ")?.replace(Regex("; (its|animad's|mossrun's) log: .*"), "")?.trim()

    /**
     * ⭐ …or its runner was simply gone. Android ending it for memory reads the same as a runner that cannot run at all, so one
     * says nothing about the chip; [RouteHangs] counts them and names the switch at the second in a row. ⚠ The newest request's
     * lines only: the runner is started again for the next picture, and the old line is still in the log.
     */
    internal fun hexRunnerGone(lines: Iterable<String>): Boolean =
        newestRequest(lines).any { l -> "extern:" in l && RUNNER_GONE.any { it in l } }

    /**
     * ⭐ `dit/109`'s and `dit/110`'s lines for a runner that failed. ⚠ Not every `extern:` line: a normal render logs several
     * (a size padded for the tiles), and a size it does not take, full storage or a LoRA it cannot fold is not this chip failing.
     */
    private val ROUTE_FAILED = listOf(
        "anima extern: animad did not start", "anima extern: the DiT call failed", "anima extern: short velocity",
        "moss extern: mossrun did not load the pack", "moss extern: the render failed",
    )

    /** ⚠ What a runner that ended by itself leaves (Android taking its memory, or one that cannot run): the route stays on. */
    private val RUNNER_GONE = listOf(
        "(mossrun exited)", "(mossrun is gone)", "cannot start mossrun",
        "animad did not start ()", "animad is gone", "animad died or timed out",
    )

    private val NO_BUFFER = listOf("(mossrun: error tebuf)", "(mossrun: error teblob)")

    /** ⭐ The newest launch ran Anima's DiT on HexAnima's kernels ([HexAnima]). */
    @Volatile
    var launchedHexAnima: Boolean = false
        private set

    /** ⭐ ...and it was Wan's, whose failure must not end the route for Anima and MOSS ([Prefs.v69Npu]): it has no other. */
    val launchedHexWan: Boolean get() = launchedHexAnima && launchedDitModel == HexAnima.WAN_ID

    /** ⭐ ...or MOSS's, whose runner reads fewer knobs than our engine ([HexMossKnobs]). ⚠ What was launched: an import's Speed-up may have been switched since. */
    val launchedHexMoss: Boolean get() = launchedHexAnima && launchedDitModel?.let { ModelCatalog.byId(it) }?.family == Family.MOSS

    /** ⭐ ...and the MOSS was an import (TG-109): one file's failure is not the built-in models'. ⚠ Kept from the launch: its folder can be gone by then. */
    @Volatile
    var launchedHexImport: ModelSpec? = null
        private set

    @androidx.annotation.VisibleForTesting
    internal fun hexLaunchForTest(onRoute: Boolean, import: ModelSpec?) { launchedHexAnima = onRoute; launchedHexImport = import }

    /** What [DitRoute.hexAnima] said of the newest launch's model; null where no model was launched. */
    @Volatile
    private var launchedHexRoute: Boolean? = null

    /**
     * ⭐ The engine was started on the other route than the one its model takes now. ⚠ The route is bound at launch and not in the [ContextKey]: an import's
     * Speed-up switched off left the 8 Gen 1's runner up, and the next picture still had the speed-up in it (TG-109).
     */
    internal fun hexRouteStale(model: String?): Boolean = hexRouteStale(launchedHexRoute, ModelCatalog.byId(model.orEmpty())?.let { DitRoute.hexAnima(it) })

    /** ⚠ Pure: nothing known on either side is no reason. */
    internal fun hexRouteStale(launched: Boolean?, now: Boolean?): Boolean = launched != null && now != null && launched != now

    /** ⭐ The newest launch draws with the GPU's own program ([GpuSteps]). */
    @Volatile
    var launchedGpuSteps: Boolean = false
        internal set

    /** ⭐ How many launches this app has tried: [launchedHexAnima] outlives a [stop], so "since then" is asked of this. */
    @Volatile
    var launches: Int = 0
        private set

    /** ⭐ A chip whose NPU has only ever hung on a DiT; [Prefs.v69Npu] is the trial that asks again. */
    internal fun belowDitNpu(caps: DeviceProbe.Caps): Boolean = caps.known && caps.arch < ModelCatalog.DIT_V73_MIN_ARCH

    internal fun ditArchEnv(caps: DeviceProbe.Caps): String? =
        caps.arch.takeIf {
            it in DIT_SKEL_ARCHES &&
                // ⭐ …or MEASURED, or the v85 the part number names: the table does not list the 8 Elite Gen 6,
                // and the engine caps a QUERIED arch at v81, so untold it would open v81's skel on a v85 DSP.
                (caps.soc in DeviceProbe.SOC_TO_ARCH || caps.measured || it in DeviceProbe.PACK_ARCHES)
        }?.toString()

    /**
     * ⭐ `llm.gguf` is exactly the encoder the catalogue downloads for [spec] (its name at its exact size), so the
     * NPU-type check does not apply: it was measured with that file. ⚠ Why (MOSS-Image, 2026-10-18): unsloth's
     * Qwen3.5 "Q4_0" has 24 Q5_K `ssm_out` blocks, which ggml-hexagon hands to the CPU; it rendered on the S25 (the
     * timings in `docs/MOSS.md` include them), and the check refused it at launch. A user's swapped-in encoder,
     * any other size, is still checked (Telegram #6290's Q4_K_M).
     */
    /**
     * ⭐ Pure: the engine's Wan 2.2 A14B environment (`dit/044`) for a model folder holding a high-noise expert
     * ([ModelCatalog.WAN_HIGH_DIT]), else nothing: the 5B models launch exactly as before.
     * ⭐ The decode stays on the NPU: TAEHV's `taew2_1` there is 1.4 s for 17 frames at 480x272 and 49 dB from the CPU's
     * 34 s, with the direct convolution the pipeline uses (`docs/VIDEO-GGML.md` §8; without it, purple mush).
     */
    /**
     * ⭐ Two engine speed-ups, both measured on Anima only, so given to Anima only until another family is measured.
     *
     * - `NM_KEEP_RUNNERS` (`dit/095`, LIST-N4 H1c, the user's call 2026-11-10: on for 12 GB phones): the encoder's and
     *   the DiT's weights stay loaded between renders instead of loading again each time. Anima Turbo 4 steps on the
     *   S25, every render after the first: 512x768 9.8 to 6.1 s, 1024² 22.7 to 18.3 s, byte-identical; ~3 GB more held
     *   while the backend is up, hence [Prefs.RAM_12GB_CLASS_BYTES]. A render with a LoRA still loads in full.
     * - `NM_SPECTRUM=4` (`dit/094`, GitHub #98, [Prefs.ditSpectrum]): 4 steps run, then some are predicted; a render of
     *   under 8 steps is not changed by it.
     * ⚠ Both bind at launch, as every variable here: a switch stops a resident Anima backend (`chooseLowRam`).
     */
    internal fun ditSpeedEnv(spec: ModelSpec?, ramBytes: Long, spectrum: Boolean): Map<String, String> = buildMap {
        // ⚠⚠ Keeping is Anima's only. MOSS-Image Turbo with it HUNG after its graph-cut plan, 7 GB still free (S25,
        // 2026-11-10): its 9B encoder stays staged and the DiT's segments find no room; the manager reclaims a runner's
        // workspace, never a kept runner's weights. Klein 4B on the GPU route gained nothing (96 to 101 s, it keeps its
        // weights there already). ⚠ Anima 2.9B is ANIMA_DIT too, but its turbo LoRA on every render ends in full.
        if (spec?.family == Family.ANIMA_DIT && ramBytes >= Prefs.RAM_12GB_CLASS_BYTES) put("NM_KEEP_RUNNERS", "1")
        // ⭐ Spectrum: Anima, and MOSS-Image from 1.6.291 (S25, 512x512 8 steps: Turbo 29.8 to 24.3 s, SFT 35.1 to 30.0 s,
        // PSNR 26-29 dB against off, the same picture a little softer).
        if (spectrum && spec?.family in SPECTRUM_FAMILIES) put("NM_SPECTRUM", "4")
    }

    /**
     * ⭐ Pure: the engine's HVX thread count, when the app sets one.
     * - The v69 trial ([Prefs.v69Npu]): at most 3 workers + main, or main's HVX deadlocks (HexAnima's `docs/PITFALLS.md`).
     * - ⭐ Video ([Family.WAN]: Wan 2.2 and MiniMax H3 video), 4, the S25's own count: RedMagic 8 Elite phones report
     *   `hwinfo: threads 6, hvx 6` and render every clip as a flashing colour grid; `GGML_HEXAGON_NHVX=4` in the
     *   diagnostic env file gave a clean H3 video on a RedMagic 10 Pro (GitHub #169, #186), and its hwinfo line then read
     *   `threads 4, hvx 4`. Stills are clean at 6, so only video is capped. A no-op where the chip has 4 already.
     */
    internal fun hvxEnv(family: Family?, v69Trial: Boolean): Map<String, String> = when {
        v69Trial -> mapOf(NHVX_KEY to "3")
        family == Family.WAN -> mapOf(NHVX_KEY to VIDEO_NHVX)
        else -> emptyMap()
    }

    internal const val NHVX_KEY = "GGML_HEXAGON_NHVX"
    internal const val VIDEO_NHVX = "4"

    /**
     * ⭐ Pure: [Prefs.decodeTwice] for a launch. Qwen Image 2.1 only, the family of both reports, and only where its decode runs on the NPU
     * ([QwenDecode.vaeOnNpu]): on the CPU or the GPU nothing was ever seen, and a second decode there can take minutes. ⚠ [engineHas]: [DitEngine.hasDecodeTwice].
     */
    internal fun decodeTwiceEnv(spec: ModelSpec?, on: Boolean, gpuRoute: Boolean, backend: String?, engineHas: Boolean): Map<String, String> =
        if (on && spec?.family == Family.QWEN21 && notDecodedTwice(gpuRoute, backend, engineHas) == null) mapOf("NM_DECODE_TWICE" to "2") else emptyMap()

    /** ⭐ Pure: why a Qwen launch that was asked to decode twice does not; null where it does. */
    private fun notDecodedTwice(gpuRoute: Boolean, backend: String?, engineHas: Boolean): String? = when {
        gpuRoute -> "the model runs on the GPU"
        !QwenDecode.vaeOnNpu(backend) -> "the picture is decoded on the CPU"
        !engineHas -> "the GPU engine on this phone does not have it"
        else -> null
    }

    /** ⭐ Pure: what the full log says of a launch [Prefs.decodeTwice] was asked of, read off what the engine really got ([env]); null where it was not. */
    internal fun decodeTwiceLine(spec: ModelSpec?, on: Boolean, gpuRoute: Boolean, env: Map<String, String>, engineHas: Boolean): String? = when {
        spec?.family != Family.QWEN21 -> null
        "NM_DECODE_TWICE" in env -> "each picture decoded twice and compared"
        !on -> null
        else -> "decode twice: asked for, NOT done: " + (notDecodedTwice(gpuRoute, env["NM_DIT_BACKEND"], engineHas) ?: "not in this launch")
    }

    /** ⭐ The families [Prefs.ditSpectrum] reaches: the ones measured with it. */
    internal val SPECTRUM_FAMILIES = setOf(Family.ANIMA_DIT, Family.MOSS)

    internal fun wanA14Env(model: File, arch: Int = 0): Map<String, String> {
        val high = File(model, ModelCatalog.WAN_HIGH_DIT).takeIf { it.isFile } ?: return emptyMap()
        return buildMap {
            put("NM_WAN_HIGH_NOISE_MODEL", high.absolutePath)
            File(model, ModelCatalog.WAN_HIGH_LORA).takeIf { it.isFile }?.let { put("NM_WAN_HIGH_LORA", it.absolutePath) }
            File(model, ModelCatalog.WAN_LOW_LORA).takeIf { it.isFile }?.let { put("NM_WAN_LOW_LORA", it.absolutePath) }
            // ⭐ The I2V experts ([ModelCatalog.WAN22_A14B_I2V], distilled: no LoRAs): their trained MoE boundary,
            // and the start picture's clip encoded through TAEHV in time chunks sized by the clip's area (engine
            // `dit/052`): ~340 MB of NPU memory a frame at 720x1280, so [I2V_ENCODE_MPX] gives 8 frames there (2.7 GB)
            // and 18 at 480x832. ⚠ Whole, 480x832 x33 asked 6 GB; a fixed 24 asked 5.7 GB at 720x1280 and failed.
            // [I2V_ENCODE_CHUNK] is for an engine before `dit/052` (it ignores the MPX key; 480x832 is its limit).
            if (model.name == ModelCatalog.WAN22_A14B_I2V.id) {
                put("NM_WAN_MOE_BOUNDARY", I2V_MOE_BOUNDARY)
                // ⭐ Below v79, smaller chunks for the 2.75 GiB budget: 480x832 x17 asked 2,928 MB in one (the S25 forced
                // to v75), 3 fit it (`docs/DEVICES.md` §3e).
                put("SD_TAEHV_ENCODE_CHUNK_MPX", if (arch in 1 until ModelCatalog.DIT_MIN_ARCH) I2V_ENCODE_MPX_LOW_ARCH else I2V_ENCODE_MPX)
                put("SD_TAEHV_ENCODE_CHUNK", I2V_ENCODE_CHUNK.toString())
            }
        }
    }

    /** ⭐ Wan 2.2 I2V A14B's switch from the high-noise to the low-noise expert (Wan-AI's config; T2V's is 0.875). */
    internal const val I2V_MOE_BOUNDARY = "0.9"
    internal const val I2V_ENCODE_CHUNK = 24

    /** ⭐ Million pixel-frames in one TAEHV encode chunk (engine `dit/052`): 8 frames at 720x1280, 18 at 480x832. */
    internal const val I2V_ENCODE_MPX = "7.4"

    /** ⭐ [I2V_ENCODE_MPX] below v79 (2.75 GiB): ~1.3 GB of encode a chunk. */
    internal const val I2V_ENCODE_MPX_LOW_ARCH = "3"

    internal fun shipsThisEncoder(spec: ModelSpec, teBytes: Long): Boolean =
        // ⚠⚠ An IMPORT lists no files: its encoder is a copy of its family's built-in one ([CustomModels.ditPartsPlan]),
        // so the family's catalogue encoders count too. Without this every MOSS import with its own copy of the stock
        // Qwen3.5 was refused at launch ("uses Q5_K", a tester's Moody Moss Mix, 1.6.214); one borrowing the built-in's
        // folder has no `llm.gguf` of its own and was never checked, which is why the S25 passed.
        (spec.files + if (spec.isCustom) ModelCatalog.builtIn.filter { it.family == spec.family }.flatMap { it.files } else emptyList())
            .any { it.name == "llm.gguf" && it.bytes == teBytes }

    /**
     * ⭐ GitHub #143: Qwen 2.1 on a v73 NPU decodes on the CPU. S25 forced to v73, 512², 8 steps: the NPU decode
     * stacks two copies (four on a real 8 Gen 2), full-frame and at tile 16 alike; with `vae=CPU` it is the v79
     * picture, 180 s against 64. ⚠ Only a known v73-class chip: v75 and up decode it right, v69 runs all on the CPU.
     */
    internal fun v73CpuVae(spec: ModelSpec?, caps: DeviceProbe.Caps, small: Boolean = false): Boolean =
        QwenDecode.onCpu(spec, caps, small = small)

    /** ⭐ This launch decodes Qwen on a v73 NPU ([QwenDecode]): only then is a failed or wrong picture held against it. */
    @Volatile
    var launchedNpuDecode = false
        private set

    /** ⭐ [QwenDecode.failed] for the launch that just failed. */
    internal fun npuDecodeFailed(died: Boolean): String? =
        QwenDecode.failed(launchedNpuDecode, died, if (died && awaitExit(1_500)) lastExit else null, newestLaunch(), doubt = launchAfterAbnormalEnd)

    /** ⭐ …and this one runs Qwen on a v73 NPU at all, an import included, wherever it decodes. */
    @Volatile
    var launchedV73Qwen = false
        private set

    /** ⭐ This launch left the engine's rule for a LoRA's wide rows out ([LoraRowRule]). */
    @Volatile
    var launchedWithoutRowRule = false
        private set

    internal fun lowArchOpFilter(arch: Int, int8Only: Boolean = false, family: Family? = null): String = when {
        int8Only -> if (arch < 75 && family != Family.ZIMAGE) "CONCAT|SWIGLU" else "CONCAT"
        arch < 75 -> "CONV_2D_UPSCALE|CONCAT|SWIGLU|SITU"
        else -> "CONV_2D_UPSCALE|CONCAT"
    }

    /** ⚠ Moved to [DitMemoryPlan.kreaBudget] (the reasons live there); this phone's GPU route bound in ([gpuWhole]). */
    internal fun kreaBudget(spec: ModelSpec?, ramBytes: Long, availBytes: Long): String? =
        DitMemoryPlan.kreaBudget(spec, ramBytes, availBytes, gpuWhole(spec))

    /** ⚠ Moved to [DitMemoryPlan.streamsLikeKrea]; this phone's GPU route bound in ([gpuWhole]). */
    internal fun streamsLikeKrea(spec: ModelSpec?, ramBytes: Long): Boolean =
        DitMemoryPlan.streamsLikeKrea(spec, ramBytes, gpuWhole(spec))

    /**
     * ⚠⚠ Z-Image on the GPU route ([DitGpu]) never streams: each step re-uploads every streamed weight to the Adreno at
     * ~40 MB/s (Q4_0 3.5 GB in 36 segments: 99 s a step, 13 min at 1024² on a 12 GB S25, 2026-10-31). Whole it is a
     * 3.5 GB DiT, not the NPU's 6.2 GB FP8; free RAM went from 6.3 to 1.3 GB.
     */
    internal fun gpuWhole(spec: ModelSpec?): Boolean = spec?.family == Family.ZIMAGE && DitGpu.runs(spec)

    /** ⚠ Moved to [DitMemoryPlan.H3_IMAGE_BUDGET]. */
    internal const val H3_IMAGE_BUDGET = DitMemoryPlan.H3_IMAGE_BUDGET

    /** ⭐ FLUX.1's text encoders on the CPU, as measured (`docs/IMPORTS.md`). */
    internal const val FLUX1_BACKEND = "diffusion=HTP0,te=CPU,vae=HTP0"

    /**
     * ⚠⚠ Audit A01-4: FLUX.1's line on top of what the chip's rules already [chosen]. It was put with no condition, so
     * the whole DiT on the CPU (a real 8 Gen 1 or 888 never returns from a DiT graph on the NPU) and the decode on the
     * CPU (a chip with no fp16 matrix unit: the 8s Gen 3 and 8s Gen 4) were overwritten with the NPU, while the run log
     * still said "CPU". Only the text encoders are FLUX.1's to move: `diffusion` and `vae` stay as chosen.
     */
    internal fun flux1Backend(chosen: String?): String =
        chosen?.split(',')?.joinToString(",") { if (it.trim().startsWith("te=")) "te=CPU" else it } ?: FLUX1_BACKEND

    /**
     * ⭐ FLUX.1 Fill's distilled guidance (`NM_DIT_GUIDANCE`, engine `dit/114`): BFL's 30, where the backend sends 3.5 for
     * every guidance-distilled model. S25 A/B (`docs/IMPORTS.md`): same time, 30 draws what the prompt says. FLUX.1 Krea
     * dev has its own ([KREA1_GUIDANCE], GitHub #223). Null for every other model. ⚠ An engine without 114 ignores it and renders at 3.5.
     */
    internal fun ditGuidance(spec: ModelSpec?): String? = when {
        spec?.fill == true -> FILL_GUIDANCE
        spec?.id == ModelCatalog.FLUX1_KREA -> KREA1_GUIDANCE
        else -> null
    }
    internal const val FILL_GUIDANCE = "30"
    /** ⭐ FLUX.1 Krea dev's, from its model card. ⚠ An import of it runs at 3.5: its tensors are FLUX.1 dev's, name for name. */
    internal const val KREA1_GUIDANCE = "4.5"

    /** ⚠ Moved to [DitMemoryPlan.importBudget] (the reasons live there); kept for its callers. */
    internal fun importBudget(spec: ModelSpec?, ditBytes: Long, ramBytes: Long, availBytes: Long): String? =
        DitMemoryPlan.importBudget(spec, ditBytes, ramBytes, availBytes)

    /** ⚠ Moved to [DitMemoryPlan.builtInDitBytes]; kept for its callers. */
    internal fun builtInDitBytes(family: Family): Long = DitMemoryPlan.builtInDitBytes(family)

    /** ⚠ The size of [spec]'s own LoRA ([ModelSpec.ownLora], MOSS's 8-step one), applied at run time on the NPU, or 0. */
    private fun ownLoraBytesOf(context: Context, spec: ModelSpec?): Long = runCatching {
        spec?.ownLoraFile(spec.dir(context))?.length() ?: 0L
    }.getOrDefault(0L)

    /** ⚠ The DiT file's size in [spec]'s folder (`dit.safetensors` / `dit.gguf`), or 0. */
    internal fun ditBytesOf(context: Context, spec: ModelSpec?): Long = runCatching {
        val dits = spec?.dir(context)?.listFiles().orEmpty().filter { it.isFile && (it.name == ModelSpec.DIT_WEIGHTS || it.name == CustomModels.DIT_GGUF) }
        // ⚠ An older Snapdragon has the GPU's stub beside the processor's file: its length is of numbers that are not there.
        (if (dits.size > 1) dits.filterNot { GpuSteps.isStub(it) } else dits).maxOfOrNull { it.length() } ?: 0L
    }.getOrDefault(0L)

    /** ⚠ Diagnostic: the engine's VRAM budget (`DIT_MAX_VRAM`, GiB) on any chip. */
    /** ⚠ Diagnostic: `nightmare-dit-sigmas.txt`, a video's schedule (comma-separated, ending 0) in place of its profile's. */
    internal fun readDitSigmasOverride(context: Context): List<Double>? =
        readDiagnosticFile(context, "nightmare-dit-sigmas.txt")?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size > 1 }

    private fun readDitMaxVramOverride(context: Context): String? =
        readDiagnosticFile(context, "nightmare-dit-max-vram.txt")?.takeIf { it.isNotEmpty() }

    /** ⚠ Diagnostic: `nightmare-wan-vae-tile.txt`, the Wan decode's spatial tile (latent px; 0 = whole frame). */
    internal fun readWanVaeTileOverride(context: Context): Int? =
        readDiagnosticFile(context, "nightmare-wan-vae-tile.txt")?.toIntOrNull()

    /**
     * ⚠ Diagnostic: `nightmare-dit-chip.txt`, a part number (`SM8635`): a DiT launch picks its matrix-unit route
     * ([hmxEnv]), its op filter ([lowArchOpFilter]) and its route line as on that chip, nothing else. With `GGML_HEXAGON_ARCH=73` in `nightmare-dit-env.txt`
     * the S25 runs the 8s Gen 3 launch end to end, its int8 self-test read and learned from (`docs/DEVICES.md` §3b).
     * ⭐ Music asks the same caps ([com.abrah.nightmare.music.MusicNode.chipDevice]), so the file forces its route too.
     */
    internal fun hmxCaps(context: Context, caps: DeviceProbe.Caps): DeviceProbe.Caps =
        readDiagnosticFile(context, "nightmare-dit-chip.txt")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            ?.let { soc -> caps.copy(soc = soc, arch = DeviceProbe.SOC_TO_ARCH[soc] ?: caps.arch) } ?: caps

    /**
     * ⚠ Diagnostic: `nightmare-dit-env.txt`, one `KEY=VALUE` per line, added to a DiT launch's
     * environment — ggml-hexagon's own switches (`GGML_HEXAGON_ARCH=75` runs the v75 skel on a
     * v79 phone, which is how an 8 Gen 3 render is reproduced on the S25; `docs/DIT.md` §9e).
     */
    private fun readDitEnvOverride(context: Context): Map<String, String> =
        diagnosticEnvFile(context, "nightmare-dit-env.txt")

    /** ⚠ Diagnostic: `nightmare-music-env.txt`, the same for the music engines (`GGML_HEXAGON_ARCH=73`: the S25 as an 8s chip, `docs/MUSIC.md` §13). */
    internal fun readMusicEnvOverride(context: Context): Map<String, String> = diagnosticEnvFile(context, "nightmare-music-env.txt")

    private fun diagnosticEnvFile(context: Context, name: String): Map<String, String> =
        readDiagnosticFile(context, name).orEmpty().lineSequence()
            .mapNotNull { line -> line.trim().split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() } }
            .associate { (k, v) -> k.trim() to v.trim() }

    /** ⚠ Diagnostic: `nightmare-gpu-families.txt`, family names ([Family.name]) tried on the GPU ([DitRoute.trialFamilies]). */
    internal fun readGpuFamilies(context: Context): Set<Family> =
        readDiagnosticFile(context, "nightmare-gpu-families.txt")?.split(',', ' ', '\n')
            ?.mapNotNull { n -> Family.entries.firstOrNull { it.name.equals(n.trim(), ignoreCase = true) } }?.toSet().orEmpty()

    /**
     * ⭐ Pure: the key a launch is recorded under ([launchedKey]), from what it was started with. ⚠ The next Run compares its own key with this one: a field
     * left out here starts the engine again for every picture, or serves a run with an engine started for another. DitGpuTest asks for every field back.
     */
    internal fun keyStarted(
        modelId: String, res: Res, memoryBudget: String?, npu: Boolean, flowShift: String?, plainStart: Boolean, snapRef: Int, snapRefStrength: String?,
        snapRefStyle: Boolean, ownEngine: Boolean, control: Boolean, nets: Int, smallParts: Boolean, gpuSteps: Boolean,
    ) = ContextKey(
        ModelCatalog.backendTypeOf(modelId), modelId, res.width, res.height, memoryBudget, npu, flowShift, plainStart, snapRef, snapRefStrength, snapRefStyle,
        ownEngine, control, nets, smallParts, gpuSteps,
    )

    /**
     * ⭐ What a launch asks [DitMemoryPlan] for. ⚠ [res] is the launch KEY's size ([backendContextKey]: the model's native one), never the picture's: a
     * rule that needs that belongs in [DitMemoryPlan.keyBudget].
     */
    internal fun launchRequest(context: Context, spec: ModelSpec?, res: Res, gpu: Boolean) = DitMemoryPlan.Request(
        spec,
        // ⭐ The launch's size: Klein 4B's whole cost grows with it ([DitMemoryPlan.footprint], GitHub #170).
        width = res.width, height = res.height,
        ditBytes = ditBytesOf(context, spec) + ownLoraBytesOf(context, spec),
        gpuWhole = gpuWhole(spec),
        gpu = gpu,
    )

    /**
     * ⭐ Pure: the run log's route line, "route: GPU (Auto)", "route: NPU without HMX (Run on: NPU)". The same decisions the
     * launch makes: [gpuRoute] (the GPU and the free RAM), a CPU pick or a chip whose DiTs run on the CPU, else the NPU.
     */
    internal fun routeLine(spec: ModelSpec, gpuRoute: Boolean, caps: DeviceProbe.Caps, ownEngine: Boolean = false, program: Boolean = GpuSteps.wants(spec, caps)): String {
        val pick = DitRoute.effective(spec, caps)
        return "route: ${routeWhere(spec, gpuRoute, caps, ownEngine, program)} (" + (if (pick == RunOn.AUTO) "Auto" else "Run on: ${pick.name}") + ")"
    }

    /** ⭐ Pure: [routeLine]'s route alone, which both logs name ([RunFacts.modeName]). */
    internal fun routeWhere(spec: ModelSpec, gpuRoute: Boolean, caps: DeviceProbe.Caps, ownEngine: Boolean = false, program: Boolean = GpuSteps.wants(spec, caps)): String =
        when {
            !ownEngine && program -> GpuSteps.WHERE
            gpuRoute -> if (DitGpu.offSnapdragon(caps)) "CPU" else if (DitGpu.failed) "CPU (this GPU would not start)" else "GPU"
            // ⭐ HexAnima's route first, as the run log and the card's badge ask it (`docs/HEXANIMA-V69.md` §11): the engine's
            // backend is the CPU there while HexAnima's runners put the DiT on the NPU. TG-001: an 8 Gen 1 MOSS report said "CPU (Auto)".
            !ownEngine && DitRoute.hexAnima(spec, caps) -> "NPU (HexAnima's 8 Gen 1 kernels)"
            DitRoute.cpu(spec, caps) || ditOnCpu(caps) || !caps.qualcomm -> "CPU"
            spec.i8HmxOn(caps) || spec.v73VideoInt8(caps) || DitRoute.int8(spec, caps) -> "NPU, INT8 HMX"
            spec.noHmxOn(caps) -> "NPU without HMX"
            else -> "NPU"
        }

    /**
     * ⭐ What the newest launch runs, for the two logs ([RunFacts]). ⚠ Kept after the process ends: "what was it running" is asked
     * then. Null after an upscale-only launch.
     */
    data class Launched(val modelId: String, val where: String, val engine: String, val memory: List<String>)

    @Volatile
    var launched: Launched? = null
        internal set

    /** ⚠ Pure: the mode a DiT launch really started in: INT8 only when its environment asks for it (Diagnose's control does not). */
    internal fun launchedMode(where: String, env: Map<String, String>): String =
        RunFacts.modeName(where).let { if (it == "NPU INT8" && env[W8A8_KEY] != "1") "NPU" else it }

    /**
     * ⚠⚠⚠ **Every diagnostic file is read from the app's OWN external files folder
     * (`Android/data/<package>/files/`), and from nowhere else.** Only this app and the shell (adb) can write there.
     *
     * ⚠⚠ Never the public `Download/` folder again (security review, 2026-12-24). It was read as a fallback, and with
     * All files access (the models folder in `Download/Nightmare`) the app reads what ANY app or a browser download
     * put there. `nightmare-dit-env.txt` goes whole into the engine's environment ([readDitEnvOverride]), and the
     * engine starts the program an `NM_*_EXTERN` variable names (`backend-patches/dit/109`, `110`, `230`), as the
     * loader loads what `LD_PRELOAD` names: an app with no permission at all could have run its own code as this
     * app, with its files, its keys and its storage access. The other files only chose a route or a size, which is
     * still a stranger slowing or breaking every render.
     * ⚠ Without that access `Download/` never worked: the app can `stat` a file another app owns there and not read
     * it (measured 2026-09-21 with `nightmare-dit-lora-mode.txt`).
     */
    internal fun readDiagnosticFile(context: Context, name: String): String? =
        diagnosticText(context.getExternalFilesDir(null), name)

    /** ⭐ [name]'s text in [folder], trimmed; null when there is no folder, no such file, or nothing in it. */
    internal fun diagnosticText(folder: File?, name: String): String? {
        if (folder == null) return null
        return runCatching { File(folder, name).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /**
     * ⭐⭐ **DIAGNOSTIC: how a LoRA is applied**, from
     * `nightmare-dit-lora-mode.txt` ([readDiagnosticFile]'s folder): `1` merges into the weights at
     * load, `2` keeps the branches and applies them per pass. Absent leaves the
     * engine's own choice, which is what ships.
     *
     * ⚠ Same shape as [readSpillFillOverride] and [readDitBackendOverride].
     */
    private fun readDitLoraModeOverride(context: Context): String? =
        readDiagnosticFile(context, "nightmare-dit-lora-mode.txt")
            ?.takeIf { it.toIntOrNull() != null }

    /**
     * ⭐ Where a textual-inversion embedding must live for the backend to
     * find it. `main.cpp` computes this itself as `parent_path().parent_path()`
     * of `--model_dir`, i.e. two directories above `modelsDir/<modelId>/` —
     * which lands here, a sibling of [modelsDir] rather than inside it. One
     * embeddings directory serves every model, loaded fresh at every launch.
     */
    fun embeddingsDir(context: Context): File =
        File(ModelStorage.root(context), "embeddings")

    /** ⚠ The embeddings the running engine read at its start ([embeddingsNow]); it reads them only then. */
    @Volatile
    private var launchedEmbeddings: String? = null

    /** ⭐ Pure: which embeddings [dir] holds, by name, size and time, so a replaced file counts as another. */
    internal fun embeddingsNow(dir: File): String =
        dir.listFiles { f -> f.name.endsWith(".safetensors", ignoreCase = true) }.orEmpty().sortedBy { it.name }
            .joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }

    /** ⭐ Pure: an engine that read [launched] answers without what was imported or deleted since. ⚠ A DiT engine and Anima use none. */
    internal fun embeddingsStale(launched: String?, now: String, family: Family?): Boolean =
        family?.dit == false && family != Family.ANIMA && launched != null && launched != now

    fun embeddingsStale(context: Context, model: String): Boolean =
        embeddingsStale(launchedEmbeddings, embeddingsNow(embeddingsDir(context)), ModelCatalog.byId(model)?.family)

    /**
     * ⭐⭐ Where a LoRA adapter has to live for the engine to load it.
     *
     * ⚠⚠⚠ **Under [ModelStorage.root], and that is not a preference.**
     * Without All files access the backend, running as this app's uid, cannot
     * open a file another uid owns in `Download/`: the engine says so by name,
     * `cannot register LoRA source '/sdcard/Download/…'` (measured without the
     * access, `docs/DIT-LORA.md`). So a picked LoRA is brought here before it
     * can be named in a request (`docs/ROADMAP.md` §2f), and an import is a
     * MOVE (TG-029, [HarnessViewModel.importLora], [LoraImport]): the LoRA
     * then exists once, here. With models in Download/Nightmare and All files
     * access a local pick is renamed in, no second copy; otherwise it is copied
     * and the original deleted through its provider when that is a local one
     * that allows it (a cloud pick is kept). A pick of a file already here is
     * always left alone, and a model's own part is never moved out of its model.
     * With models in Download/Nightmare and that access, a LoRA can also be put
     * straight into `Download/Nightmare/models/_loras` with a file manager.
     *
     * ⚠ Beside the model directories rather than inside one: an adapter is not
     * a checkpoint, and the same file is usable by every checkpoint of its
     * architecture. ⚠ The leading underscore keeps it out of the way of
     * `CustomModels.scan`, exactly as `_dit_shared` does.
     */
    fun lorasDir(context: Context): File = File(modelsDir(context), "_loras")

    /** ⚠ Rounded DOWN: "needs 3 GB and 3.0 GB is free" reads as a bug. */
    internal fun freeGb(bytes: Long): String = "%.1f".format(java.util.Locale.ROOT, kotlin.math.floor(bytes / 1e8) / 10.0)

    /**
     * ⭐ Why the 8 Gen 1 NPU route did not start, and whether that ends the trial. ⚠ Audit A04-2: only the route itself
     * failing switches it off. No room and a failed DOWNLOAD (airplane mode, a captive Wi-Fi) are not the route's
     * failure: one of them switched "NPU for Anima and MOSS" off for good, with Settings still drawing it on.
     */
    internal fun routeFailure(context: Context, e: Exception, alone: ModelSpec? = null): Start.Failed = when (e) {
        is HexAnima.NoRoom -> Start.Failed(e.message ?: "not enough storage")
        // ⚠ Audit A04-1: a Cancel during the conversion is not the route failing.
        is HexAnima.ConversionCancelled, is ModelInstaller.Cancelled -> Start.Failed("cancelled")
        is HexAnima.DownloadFailed -> Start.Failed(ModelInstaller.whyFailed(
            context, e, "the 8 Gen 1 NPU route could not download its files (${e.message}). Check the connection and press Run again",
        ))
        // ⚠ [alone]: Wan has no other route on this chip, an import may be the only file that fails, and the other models did nothing wrong: the switch stays on.
        else -> if (alone != null) Start.Failed(
            if (alone.mossOnGen1) "${alone.label} could not be made ready for this phone's NPU (${e.message}). Press Run to try again, or pick CPU under Run on in the model's menu (slow: a step can take minutes)"
            else "${alone.label} could not start on this phone's NPU (${e.message}). Press Run to try again"
        ) else {
            Prefs.setLowRam(context, Prefs.KEY_V69_NPU, false)
            Start.Failed("the 8 Gen 1 NPU route could not start (${e.message}). It is now off: press Run again for the GPU or CPU")
        }
    }

    /** ⭐ Why [GpuSteps] did not start. ⚠ Never [routeFailure]: that one is the 8 Gen 1's, and switches its setting off. */
    internal fun gpuStepsFailure(context: Context, e: Exception): Start.Failed =
        Start.Failed(if (e is ModelInstaller.Cancelled) "cancelled" else ModelInstaller.whyFailed(context, e))

    /**
     * ⭐ CHECK-A, missed 2: the last [start]'s refusal, in its own words ("free 3.1 GB more and press Run again"); null
     * after a start that launched. The run bar built its sentence from the child's output, and a refused start has
     * none: it said "the backend would not start", or quoted an older launch's error.
     */
    @Volatile var lastRefusal: String? = null
        internal set

    sealed interface Start {
        data object Ok : Start
        data class Failed(val why: String) : Start
    }

    /**
     * ⚠ Returns when the process has been *launched*, not when it is serving.
     * A QNN backend takes 4-5 s to load its contexts, so the caller must still
     * poll `/health`. Reporting "started" as though it meant "ready" is how a
     * first request lands on a socket nobody is listening to yet.
     */
    suspend fun start(
        context: Context,
        modelId: String,
        port: Int,
        /**
         * ⚠ The resolution third of the [ContextKey], bound HERE via `--patch`
         * and nowhere else. Defaults to the selection so every existing caller
         * keeps its meaning; a caller that cares passes the graph's own.
         */
        res: Res = SelectedModel.res,
        /**
         * ⭐⭐ Launch with **no diffusion model at all** — upstream's
         * `--upscaler_mode`, "Upscale-only server, no diffusion model".
         *
         * ⚠⚠ For a graph that names no [ContextKey]: an upscale-only flow, or
         * any all-app-side graph that still needs an endpoint. `/upscale`
         * builds its own QNN context per request, so it needs a PROCESS but not
         * a checkpoint — and launching the ordinary way kept a ~1.2 GB SD
         * pipeline resident underneath it for nothing. That is both why the
         * load readout named a model an upscale flow was not using, and the
         * most likely reason an upscale on top of a resident pipeline died with
         * a closed socket.
         *
         * ⚠ No `--model_dir`, so [launchedKey] stays null and the readout
         * honestly reports nothing held.
         */
        upscalerOnly: Boolean = false,
        /** ⭐ …for the diffusion upscaler ([restorerEnv]). */
        restorer: Boolean = false,
        /** ⭐ [ContextKey.memoryBudget]: `DIT_MAX_VRAM` and `all=disk` for this launch. */
        memoryBudget: String? = null,
        /** ⭐ [ContextKey.npu]: no GPU route for this launch, whatever the setting. */
        npu: Boolean = false,
        /** ⭐ [ContextKey.flowShift]: the node's own shift, over the model's. */
        flowShift: String? = null,
        /** ⭐ [ContextKey.plainStart]: H3 Image's photo is only the start, never a reference. */
        plainStart: Boolean = false,
        /** ⭐ [ContextKey.snapRef]: the engine reads [SnapRef]'s adapter. */
        snapRef: Int = 0,
        snapRefStrength: String? = null,
        snapRefStyle: Boolean = false,
        /** ⭐ What a long preparation says in the run log while it works ([HexAnima.prepareWan]). */
        onPrepare: (String) -> Unit = {},
        /** ⭐ How much of a model's first-time copy is made, 0..1, and null once it is ready ([HexAnima.onCopied]). */
        onCopied: (Float?) -> Unit = {},
        /** ⭐ [ContextKey.ownEngine]: not HexAnima's route for this launch, whatever the switch. */
        ownEngine: Boolean = false,
        /** ⭐ [ContextKey.control]: Anima's ControlNet beside its model. */
        control: Boolean = false,
        /** ⭐ [ContextKey.nets]: Anima's small nets beside its model. */
        nets: Int = 0,
        /** ⭐ [ContextKey.smallParts]: Klein 9B may use its smallest parts for this launch. */
        smallParts: Boolean = false,
        /** ⭐ [ContextKey.gpuSteps]: the GPU's own program draws it, if everything of it is right here ([GpuSteps.begin]). */
        gpuSteps: Boolean = false,
        /** ⭐ [ContextKey.clip]: the clip this launch is for, held whole or streamed by the memory free now. */
        clip: DitMemoryPlan.Clip? = null,
    ): Start =
        // ⚠⚠ [launchLock] for the whole launch: the API, OpService and the UI all reach here, and two starts at
        // once orphaned one (A won the port; B's monitor cleared `process` and the key for A, so A was never held,
        // stopped or recognised again). A [stop] in progress also holds it, so nothing launches beside a dying one.
        withContext(Dispatchers.IO) { val job = coroutineContext[kotlinx.coroutines.Job]; launchLock.withLock {
            if (isRunning) return@withContext Start.Failed("already running")
            // ⚠ A self-test line from a previous launch must not relaunch this one.
            launches++
            hmxFailedThisLaunch = false
            fp16WrongThisLaunch = false
            launchedHmxRoute = null
            launchedEmbeddings = embeddingsNow(embeddingsDir(context))
            launchedI8Hmx = false
            launchedDitBudget = null
            launchedDitCeiling = null
            launchedNpuDecode = false
            launchedV73Qwen = false
            launchedWithoutRowRule = false
            launchedDitModel = modelId.takeUnless { upscalerOnly }
            launchedHexAnima = false
            launchedGpuSteps = false
            launchedHexRoute = null
            launchedHexImport = null
            // ⭐ GitHub #154 on 1.6.369: the launch after a Cancel or a crash carries the doubt ([restartCleanInstead]).
            // ⚠ Kept pending until a render finishes or a clean restart spends it: on the S25 (1.6.370) a launch after a
            // Cancel served a cached picture and was released without rendering, and cleared here it took the doubt along.
            launchAfterAbnormalEnd = abnormalEndPending
            cleanRestartWanted = false
            if (launchAfterAbnormalEnd) Log.i(TAG, "launch after an abnormal end: a map failure before the first render restarts the engine")
            // ⚠ Nor its arch / hwinfo / HMX lines reach this launch's error report.
            engineNpu = emptyMap()
            try {
                val nativeDir = context.applicationInfo.nativeLibraryDir
                val exe = File(nativeDir, EXECUTABLE)
                if (!exe.exists()) {
                    return@withContext Start.Failed(
                        "backend binary missing from $nativeDir. " +
                            "run tools/stage_backend.ps1 and rebuild"
                    )
                }

                // ⭐ The model's own resolution ([ModelSpec.dir]) — Local Dream's folder when the
                // files are there and not here ([LocalDreamModels]).
                val model = ModelCatalog.byId(modelId)?.dir(context) ?: File(modelsDir(context), modelId)
                // ⭐ A mode with every file in its sibling's folder has none of its own yet ([MossModes.FULL]).
                if (MossModes.groupOf(modelId) != null && !model.isDirectory && ModelCatalog.byId(modelId)?.installed(context) == true) model.mkdirs()
                // ⚠ Only an ordinary launch needs a model directory. An
                // upscale-only server has none by definition.
                if (!upscalerOnly && !model.isDirectory) {
                    return@withContext Start.Failed(
                        "no model at ${model.absolutePath}. Push one there first"
                    )
                }

                val runtime = prepareRuntime(context, { job?.isActive == false })
                // ⚠⚠ The `--type` comes from the CATALOGUE, through the same
                // function every node's `contextKey()` reads
                // (`backendContextKey`). It was a literal here and in three node
                // types; the day one family became two, a process launched for
                // one `--type` and nodes keyed for another would not fail --
                // `sdxl` forces 1024 inside the request parser whatever the
                // client sends, so the mismatch renders the wrong size and
                // reports success.
                val spec = ModelCatalog.byId(modelId)
                val dit = !upscalerOnly && spec?.isDit == true
                // ⭐ Saved #9318: an import made before today's fp8 rules ([Fp8Widen]) is rewritten once, before the
                // engine reads it (an fp8 Krea 2 from before 1.6.415 aborted at its first segment).
                if (dit) {
                    try {
                        CustomModels.refreshFp8(model)
                    } catch (e: java.io.IOException) {
                        return@withContext Start.Failed(e.message ?: "could not update this import")
                    }
                }
                // ⭐ An older Snapdragon's picture from words alone: the folder to start from, or null and the processor draws it ([GpuSteps.begin]).
                val besides = if (!gpuSteps || !dit || diagnosing || ownEngine || spec == null) null else try {
                    GpuSteps.begin(context, spec, model, { p -> onPrepare(phaseText(context, p.phase)) }, { job?.isActive == false })
                } catch (e: ModelInstaller.Cancelled) {
                    return@withContext gpuStepsFailure(context, e)
                }
                // ⭐ Anima on the GPU's own program, for this launch ([GpuSteps]).
                val onProgram = besides != null || dit && !diagnosing && !ownEngine && GpuSteps.wants(spec)
                // ⭐ Settings → Memory → Video: stream the model (GitHub #48/#59) arrives HERE, in the key: its budget
                // depends on the clip (`WanVideoNode.memoryBudget`), which a launch-time default could not see.
                val budget = memoryBudget
                // ⭐⭐ The launch's memory, decided in ONE place ([DitMemoryPlan]): `all=disk`, `DIT_MAX_VRAM`, the VAE tile and
                // the reference cap below all read this plan. Free RAM is read now, at launch, as it always was.
                // ⚠ Diagnostic: families tried on the GPU before they are measured ([DitRoute.trialFamilies]).
                DitRoute.trialFamilies = readGpuFamilies(context)
                val atFirst = DitMemoryPlan.Device.of(DeviceProbe.caps(), ErrorReport.availableRamBytes())
                val ditReq = launchRequest(context, spec, res, gpu = dit && !npu && !diagnosing && DitGpu.runs(spec)).copy(
                    snapRef = snapRef, snapRefStyle = snapRefStyle, snapRefWeighed = snapRefStrength != null, control = control, nets = nets, clip = clip, smallParts = smallParts,
                )
                // ⭐ Klein 9B or a Krea edit short of its smallest parts ([DitMemoryPlan.leastNeeded]): what this app itself still holds goes first, and the engine just
                // stopped gets its seconds, before anything is decided by that reading. ⚠ Not where the diagnostic budget file decides. Asked as the NPU's: so
                // short of memory the GPU route has no room either.
                val least = if (!dit || readDitMaxVramOverride(context) != null) null else DitMemoryPlan.leastNeeded(ditReq.copy(gpu = false), atFirst, budget)
                // ⭐ A large Krea 2 picture waits the same way, but is never refused here: short of it, it runs at 4 ([DitMemoryPlan.kreaLargeNeed]).
                val waitFor = least?.let { it + DitMemoryPlan.LEAST_FLOOR } ?: if (!dit || readDitMaxVramOverride(context) != null) null else DitMemoryPlan.kreaLargeNeed(budget, ditReq)
                val ditDevice = if (waitFor == null) atFirst else {
                    if (atFirst.availBytes in 1 until waitFor) PictureModels.releaseAll()
                    atFirst.copy(availBytes = DitMemoryPlan.settledFree(waitFor, atFirst.availBytes, ErrorReport::availableRamBytes, { job?.isActive == false }))
                }
                if (least != null && spec != null) com.abrah.nightmare.music.MusicModel.ramRefusal(spec.label, least, ditDevice.availBytes, DitMemoryPlan.LEAST_FLOOR)
                    ?.let { return@withContext Start.Failed(if (job?.isActive == false) "cancelled" else it) }
                // ⭐⭐ GitHub #105: Klein 9B on the GPU route only when free RAM holds its streamed footprint now; short of it
                // this launch takes the NPU route, as every launch did before ([DitMemoryPlan.gpuRouteFits]).
                val gpuRoute = ditReq.gpu && DitMemoryPlan.gpuRouteFits(ditReq, ditDevice)
                if (ditReq.gpu && !gpuRoute) say(
                    "GPU route skipped: ${"%.1f".format(ditDevice.availBytes / 1e9)} GB free, ${spec?.label} needs " +
                        "~${"%.1f".format((DitMemoryPlan.gpuNeed(ditReq) ?: 0L) / 1e9)} GB on the GPU; it runs on the " +
                        // ⚠ Not always the NPU: a chip below v73 has none for this model.
                        "${spec?.let { routeWhere(it, false, hmxCaps(context, DeviceProbe.caps()), ownEngine) }} this time (GitHub #105)",
                )
                // ⭐ The run log says which route ran and why (the user, 2026-12-13).
                if (dit && spec != null) say(routeLine(spec, gpuRoute, hmxCaps(context, DeviceProbe.caps()), ownEngine, onProgram))
                val memPlan = if (dit) DitMemoryPlan.launch(
                    keyBudget = budget,
                    req = ditReq.copy(gpu = gpuRoute),
                    device = ditDevice,
                    maxVramOverride = readDitMaxVramOverride(context),
                ) else null
                launchedKeptBytes = if (memPlan?.keepDit == true) DitMemoryPlan.keptDitBytes(ditReq) else 0L
                launchedDropsParts = memPlan?.dropsParts == true
                launchedKeepNeeds = memPlan?.keepNeeds?.takeIf { !memPlan.keepDit }
                launchedNotKept = launchedKeepNeeds?.let { Residency.whyNotKept(ditDevice.availBytes, it) }
                if (launchedKeptBytes > 0L) askedToKeep = false
                if (launchedKeptBytes > 0L) say("the model ${RunFacts.KEPT_FOR_PROMPT} (${"%.1f".format(ditDevice.availBytes / 1e9)} GB free)")
                launchedDitCeiling = if (dit) DeviceProbe.caps().let { c ->
                    DitMemoryPlan.lowArchDitBudget(spec, c.arch).takeIf { c.known && c.arch < ModelCatalog.DIT_MIN_ARCH && spec?.family != Family.WAN }
                } else null
                // ⚠⚠ The engine is DOWNLOADED, not shipped (`DitEngine`), so
                // "missing" is an ordinary state and not a broken build: an
                // app update replaces the native dir, and before 1.5.502 this
                // file lived there. ⭐ The callers ask `DitEngine.isInstalled`
                // first and offer the download (`modelsPresentOrAsk`); this is
                // the backstop for a path that did not, and it names the fix.
                // ⚠ Under Diagnose as well: such cores end the engine at its first product, so there is nothing to test.
                if (dit && !DitEngine.startsHere) return@withContext Start.Failed(DitEngine.whyNotHere(context, spec?.label ?: "this model"))
                if (dit && !DitEngine.isInstalled(context)) {
                    return@withContext Start.Failed(
                        "the DiT engine ($DIT_ENGINE) is not installed. " +
                            "download it from the model this flow names"
                    )
                }
                // ⭐⭐ GitHub #104: Anima's DiT on HexAnima's v69 kernels ([HexAnima]): the ~1 MB asset and, once per model,
                // the tiles. A failure here is said and the switch goes off, so the next Run takes the GPU or CPU.
                // ⭐ MOSS-Image SFT too: its pack (`mossconv`, minutes once) and the decoder context ([HexAnima.prepareMoss]).
                val hexWan = HexAnima.wantsWan(spec)
                // ⚠ Asked once: the copy takes minutes, and a Run on changed in them left the engine recorded on a route it is not on.
                val hexRoute = dit && DitRoute.hexAnima(spec)
                val hexTiles = if (!diagnosing && !ownEngine && hexRoute) {
                    // ⚠ Before minutes of work, and on every launch: short of this Android closes the app mid clip.
                    if (hexWan && ditDevice.availBytes in 1 until HexAnima.WAN_MIN_FREE_RAM) return@withContext Start.Failed(
                        "${spec?.label} needs 3 GB of free memory on this phone and ${freeGb(ditDevice.availBytes)} GB is free. " +
                            "Close other apps and press Run again"
                    )
                    try {
                        // ⚠ Asked in every wait below, the downloads' too: a Cancel there was lost, and a copy of minutes followed.
                        val cancelled = { job?.isActive == false }
                        HexAnima.onCopied = onCopied
                        HexAnima.install(context, wan = hexWan, imports = spec?.mossOnGen1 == true, onSay = { say(it); onPrepare(it) }, isCancelled = cancelled)
                        if (hexWan) HexAnima.prepareWan(context, model, cancelled = cancelled) { say(it.trim()); onPrepare(it) }
                            .also { HexAnima.ensureWanVae(context, cancelled = cancelled) { l -> say(l); onPrepare(l) } }
                        else if (HexAnima.wantsMossSpec(spec)) HexAnima.prepareMoss(context, model, cancelled = cancelled) { Log.i(TAG, "mossconv: $it") }
                        else HexAnima.prepareAnima(context, model, cancelled = cancelled) { Log.i(TAG, "animaconv: $it") }
                            .also { HexAnima.ensureAnimaVae(context, cancelled = cancelled) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return@withContext routeFailure(context, e, spec?.takeIf { hexWan || it.mossOnGen1 })
                    }
                } else null
                launchedHexAnima = hexTiles != null
                launchedGpuSteps = onProgram
                launchedHexRoute = hexRoute.takeIf { dit && spec != null }
                launchedHexImport = spec?.takeIf { launchedHexAnima && it.family == Family.MOSS && it.isCustom }
                // ⭐ Anima on the GPU of a phone without a Snapdragon ([GpuSteps]), which has no other way.
                if (onProgram && besides == null) {
                    if (ditDevice.availBytes in 1 until GpuSteps.MIN_FREE_RAM) return@withContext Start.Failed(
                        context.getString(R.string.gpu_steps_memory, spec?.label, freeGb(GpuSteps.MIN_FREE_RAM), freeGb(ditDevice.availBytes))
                    )
                    // ⚠ The weights lie beside the file the model is known by: without them it is not whole, and is offered for download again.
                    if (GpuSteps.lacks(model) != null) {
                        File(model, ModelSpec.DIT_WEIGHTS).delete()
                        return@withContext Start.Failed(context.getString(R.string.gpu_steps_incomplete, spec?.label))
                    }
                    try {
                        val told = { p: ModelInstaller.Progress -> onPrepare(phaseText(context, p.phase)) }
                        GpuSteps.prepare(context, told, { job?.isActive == false })
                        GpuSteps.check(context, spec!!, model, told, { job?.isActive == false })
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return@withContext gpuStepsFailure(context, e)
                    }
                }
                // ⭐ Audit A04-12: only the next launch ON the route removed what a killed converter left (up to 12 GB).
                if (dit && hexTiles == null) HexAnima.halfMade(model).forEach { it.deleteRecursively() }
                // ⚠ The switch is off: our own engine hangs on this chip's NPU, and its CPU would take hours a clip.
                if (dit && hexTiles == null && hexWan && !diagnosing && ditOnCpu(DeviceProbe.caps())) return@withContext Start.Failed(
                    context.getString(R.string.run_wan_needs_switch, spec?.label, context.getString(R.string.dit_v69_npu))
                )
                // ⚠ MOSS whose originals gave way to the pack ([HexAnima.slimMoss]) has nothing else to run on.
                if (dit && hexTiles == null && spec?.family == Family.MOSS && HexAnima.mossSlimmed(model)) return@withContext Start.Failed(
                    context.getString(R.string.run_moss_needs_switch, spec.label, context.getString(R.string.dit_v69_npu))
                )

                // ⚠⚠ **A missing patch is FATAL here, and that is a deliberate
                // departure from both upstreams.** `local-dream`'s
                // BackendService logs "Patch file not found … falling back to
                // 512×512" and launches anyway; DreamUI inherits the same shape
                // by passing null. In a node graph that silence is worse than
                // it is in a single-shot app: the nodes are keyed at the size
                // the user asked for, so `/vae_decode` would then be handed a
                // latent of one size against graphs built for another --
                // "decodes plausible garbage rather than failing", which is the
                // exact wording main.cpp's own /vae_decode guard uses.
                //
                // ⇒ Refuse, and name the file, because the cause is always a
                // model directory that shipped fewer patches than the
                // catalogue assumed.
                if (!upscalerOnly) spec?.missingPatch(context, res)?.let { name ->
                    return@withContext Start.Failed(
                        "$modelId cannot render $res. ${File(model, name).absolutePath} is missing. " +
                            "Re-download the model, or pick a size it ships a patch for"
                    )
                }
                // ⭐ A DiT text encoder the NPU cannot run, named before the launch (Telegram #6290: an
                // "uncensored" Q4_K_M encoder copied over Klein 4B's Q4_0 `llm.gguf` did not work). ⚠ Not Wan:
                // its umT5 runs on the CPU, and is Q4_K_M on purpose (`docs/VIDEO-GGML.md` §3).
                // ⭐ The model's own LoRA must be there: without it MOSS-Image renders 8 steps of grain.
                // ⭐ A model this chip cannot run in any way we have ([ModelSpec.chipBlocked]): refused, not 3 minutes
                // of noise. ⚠ Not under Diagnose: ⋮ Test the NPU is how a fix for it would be found.
                if (!upscalerOnly && !diagnosing && spec?.chipBlocked(DeviceProbe.caps()) == true) return@withContext Start.Failed(
                    if (spec.int8Blocked(DeviceProbe.caps())) "${spec.label} needs the NPU's 8-bit mode here, which is switched off or failed its check on this phone"
                    // ⭐ GitHub #219: a model with no 8-bit route, on a phone whose fp16 is wrong ([ModelSpec.videoFp16Blocked]).
                    else if (spec.videoFp16Blocked(DeviceProbe.caps())) context.getString(R.string.video_fp16_blocked, spec.label)
                    else "${spec.label} does not run on the ${DeviceProbe.chipName(DeviceProbe.caps().soc)} yet: " +
                        "every way of running it there gives noise"
                )
                if (!upscalerOnly) spec?.ownLora?.let { name ->
                    if (spec.ownLoraFile(model) == null) return@withContext Start.Failed(
                        "${spec.label} is missing $name. Download it again in Models"
                    )
                }
                // ⭐⭐ A model reading shared parts ([SharedFiles], TG-023) launches from an app-private folder of links (the
                // models folder is FUSE: no links there); every part path below reads through it. Without a `.ref`, [model].
                // ⭐ So does every model in Download/, whatever its kind: its caches are then written where only this app reads.
                val look = if (!upscalerOnly) runCatching { SharedFiles.launchDir(context, model) }
                    .onFailure { android.util.Log.w(TAG, "shared parts: no link folder for ${model.name}", it) }.getOrDefault(model) else model
                // ⭐ An import from before the import refused it: the same sentence, not the engine's "get sd version" (Saved #9849).
                if (!upscalerOnly && spec?.isCustom == true && spec.isDit && CustomModels.importedEncoder(look)) return@withContext Start.Failed(
                    context.getString(R.string.import_is_text_encoder)
                )
                if (!upscalerOnly && spec?.family?.dit == true && spec.family != Family.WAN) {
                    val te = File(look, "llm.gguf")
                    val bad = if (te.isFile && !shipsThisEncoder(spec, te.length())) GgufHeader.unrunnableBlockTypes(te) else emptySet()
                    if (bad.isNotEmpty()) return@withContext Start.Failed(
                        "${te.name} in ${spec.label} uses ${bad.sorted().joinToString()}, which the NPU cannot run. " +
                            "Use a Q4_0 or Q8_0 text encoder (the one this model downloads is Q4_0)"
                    )
                }
                val patch = spec?.patchFor(context, res)

                val cmd = buildList {
                    add(exe.absolutePath)
                    if (upscalerOnly) {
                        // ⚠ QNN upscalers still need `--lib_dir`; everything
                        // else about a diffusion launch is skipped.
                        add("--upscaler_mode")
                    } else {
                        // ⭐ The donor's folder when the DiT is the donor's file ([ModelSpec.launchDir]); either through its links.
                        val dir = ModelCatalog.byId(modelId)?.launchDir(model) ?: model
                        addAll(modelLaunchArgs(ModelCatalog.backendTypeOf(modelId), besides ?: if (dir == model) look else lentDir(context, spec, dir)))
                    }
                    // ⭐ Always the runtime dir. ⚠ It used to be the NATIVE
                    // dir for DiT types (upstream BackendService's shape),
                    // because that is where `libdit_engine.so` shipped; since
                    // 1.5.502 the engine is downloaded into the runtime dir
                    // instead, so one path serves both. ⭐ That also means
                    // `qnn_runtime::init` now finds `libQnnHtp.so` by path in a
                    // DiT process rather than falling back to the bare soname
                    // (`backend-patches/008`) — the fallback stays as a
                    // backstop, but nothing routine depends on it any more.
                    add("--lib_dir"); add(runtime.absolutePath)
                    add("--port"); add(port.toString())
                    // ⭐ backend-patches 059: the app reaches its backend over a Unix socket, which a per-app
                    // network block cannot drop as it drops loopback TCP ([UnixHttpConnection]).
                    add("--unix_socket"); add(SOCKET_NAME)
                    // ⚠⚠ Not a tuning knob. `--lowram` loads and releases each
                    // stage instead of holding the pipeline resident, and every
                    // SDXL checkpoint needs it: a ~3× UNet at 1024² does not fit
                    // beside its VAE and two text encoders. Omitting it does not
                    // run slower, it fails to allocate. ⚠ It is a property of
                    // the MODEL, so it is read off the catalogue entry beside
                    // the `--type` rather than decided here.
                    // ⭐ Since 2026-09-28 SDXL and Anima follow upstream's Settings
                    // switches (defaults from this phone's RAM) — [Prefs.lowRamFor].
                    val lowram = !upscalerOnly && spec != null && Prefs.lowRamFor(context, spec)
                    if (lowram) add("--lowram")
                    // ⚠ Diagnostic, absent on every ordinary launch: the DiT
                    // engine's parameter residency, e.g. `te=disk` — how Qwen's
                    // FP8 DiT is A/B'd at upstream alpha.4's residency against
                    // our `all=disk` (backend 022 lets this win).
                    // ⭐⭐ …and `all=disk` on a chip below v79 (the 8 Gen 3, alpha). The first 8 Gen 3
                    // report (OnePlus SM8650, 2026-10-10): the v75 skel ran the text encoder on the NPU
                    // (1.46 GB mapped), then the DSP refused to map the next 86 MB of Klein 4B's
                    // weights — `ggml-hex: HTP0 buffer mapping failed … fastrpc_mmap failed`, at 512²
                    // and 1024² alike. The NPU process cannot hold the resident set the S25 holds;
                    // weights on disk are mapped per step, as Qwen always runs (`docs/DIT.md` §9e).
                    if (!upscalerOnly && spec?.family?.dit == true) {
                        // ⭐ A memory budget only evicts with `all=disk`; below v79 and Z-Image like Krea 2 too ([DitMemoryPlan.launch]).
                        // ⭐ …and on the HexAnima route, where the DiT is never computed here, so never staged ([HexAnima]).
                        // ⭐ …and a Wan 5B held whole lets its DiT go before the decode ([DitMemoryPlan.Plan.releaseDit]).
                        (readDitParamsOverride(context) ?: "all=disk".takeIf { memPlan?.allDisk == true || hexTiles != null }
                            ?: "diffusion=disk".takeIf { memPlan?.releaseDit == true })
                            ?.let { add("--dit_params_backend"); add(it) }
                    }
                    // ⭐ Only meaningful WITH --lowram, as upstream passes it.
                    if (lowram && spec?.family == Family.ANIMA && Prefs.lowRam(context).animaSeqDit) {
                        add("--anima_seq_dit")
                    }
                    // ⭐ The third launch-bound field of the context key. Absent
                    // for the 512 base (`unet.bin` already IS that graph) and
                    // for every family that ships no patches; a patch that was
                    // wanted and absent never reaches here -- it was refused
                    // above.
                    if (!upscalerOnly && patch != null) { add("--patch"); add(patch.absolutePath) }
                    // ⭐ A Wan model that borrows another's umT5 and TAEHV ([ModelSpec.partsFrom]): the
                    // donor's folder, beside this one (backend 033 reads its own copy first).
                    // ⭐ …or any catalogue model holding the same file, through a folder of links ([ModelSpec.partsDirs]).
                    if (!upscalerOnly) spec?.partsDirs(context, model)?.takeIf { it.isNotEmpty() }?.let { d -> add("--wan_parts"); add(d.joinToString(":") { it.absolutePath }) }
                }
                val env = buildMap {
                    put(
                        "LD_LIBRARY_PATH",
                        listOfNotNull(
                            runtime.absolutePath,
                            "/system/lib64",
                            "/vendor/lib64",
                            "/vendor/lib64/egl",
                            MnnRoute.launchDir(if (upscalerOnly) null else ModelCatalog.backendTypeOf(modelId)),
                        ).distinct().joinToString(":"),
                    )
                    put("DSP_LIBRARY_PATH", runtime.absolutePath)
                    if (upscalerOnly) hmxCaps(context, DeviceProbe.caps()).let { c -> putAll(if (restorer) restorerEnv(c, HexFallback.noFusion(context)) else programHmxEnv(c)) }
                    if (upscalerOnly && restorer) putAll(readDitEnvOverride(context))  // ⚠ Diagnostic, as in a DiT's launch below.
                    // ⭐⭐ ggml-hexagon asks FastRPC for its skel by bare name, so
                    // the runtime dir holding the skels AND the platform
                    // defaults must both be on the DSP search path — dropping
                    // the defaults leaves the skel unable to resolve what it
                    // links against. Upstream's exact list.
                    if (dit) {
                        // ⭐⭐ HMX off where it makes the picture grey or noise ([ModelSpec.noHmxOn]), and the decode
                        // on the CPU with it: without HMX the VAE's HMX-repacked convolutions abort at 1024²
                        // (`dsp-rsp NO-SUPPORT`, Anima 2.9B on the S25, 2026-10-18). ⚠ Not during Diagnose's NPU
                        // legs: HMX is what they test, and a leg that wants it off says so itself ([BlankDiagnosis]).
                        // ⭐ 1.6.394: INT8 HMX instead where [ModelSpec.i8HmxOn] ([hmxEnv]); its self-test is read by [say].
                        val hc = hmxCaps(context, DeviceProbe.caps())
                        if (!diagnosing) putAll(hmxEnv(spec, hc, DitGpu.launchTinyDecoder(context, spec, hc)))
                        else putAll(qwenFusedEnv(spec, int8 = false))  // Diagnose's NPU legs get no INT8 switch, so they are 16-bit
                        launchedI8Hmx = !diagnosing && spec?.i8HmxOn(hc) == true
                        launchedInt8Pick = !diagnosing && DitRoute.int8(spec, hc)
                        launchedSmall = if (diagnosing) null else DitGpu.smallNow(context, spec, hc)
                        // ⭐ GitHub #219: what a relaunch after a failed self-test is compared with ([hmxRoute]).
                        launchedHmxRoute = if (diagnosing) null else hmxRoute(spec, hc, gpuRoute)
                        // ⭐ The DiT stays loaded between pictures where it fits ([DitMemoryPlan.keepsDit], engine `dit/171`).
                        if (memPlan?.keepDit == true) put("NM_KEEP_DIT", "1")
                        // ⚠⚠ A REAL v69 (8 Gen 1, 8+ Gen 1) never returns from a DiT graph on the NPU: two testers'
                        // logs (SM8450, SM8475, 1.6.211) stop at `qwen3 executing segment 1/1`, and with the encoder on
                        // the CPU (1.6.212) Anima's first DiT segment (`anima.prelude`) hangs the same way (Saved #7056,
                        // 1.6.214), the phone idle. The S25 forced to v69 runs both, so it is the hardware. ⇒ The whole
                        // DiT on the CPU there: Anima Turbo 512² 10 steps 520 s on the S25's CPU, so ~15-20 min there.
                        if (ditOnCpu(DeviceProbe.caps()) && !diagnosing) put("NM_DIT_BACKEND", BlankDiagnosis.CPU_ALL)
                        // ⭐ GitHub #143: Qwen 2.1's decode on a v73 NPU (8 Gen 2, 8s Gen 3, 8s Gen 4) stacks the picture
                        // into copies, full-frame or tiled. On the CPU it is the v79 picture ([v73CpuVae], `docs/DEVICES.md` §3b).
                        if (v73CpuVae(spec, hc, small = "NM_DIT_TAESD" in this) && !diagnosing) put("NM_DIT_BACKEND", BlankDiagnosis.CPU_VAE)
                        // ⭐ The NPU's HVX thread count: video's 4 ([hvxEnv]). The v69 trial's 3 is Diagnose-only since the
                        // HexAnima route took [Prefs.v69Npu] (GitHub #104). ⚠ Before the diagnostic file, which still beats it.
                        putAll(hvxEnv(spec?.family, false))
                        // ⭐⭐ …unless the GPU takes it ([DitGpu]): there, and wherever the person turned it on, a
                        // measured model renders on the Adreno with `dit/080`'s cuts and the tiny decoder (backend 052).
                        // ⚠ Not for a render that asked for the NPU ([ContextKey.npu]): the GPU route's tiny decoder
                        // (`NM_DIT_TAESD`) does not decode on HTP (a grey frame, demo night 3), so none of it is sent.
                        // ⭐ [gpuRoute] (not diagnosing, not [npu], [DitGpu.runs]): and not a Klein 9B launch short of free
                        // RAM (GitHub #105). ⚠ Nor the HexAnima route ([HexAnima]), whose DiT is not this engine's.
                        if (gpuRoute && hexTiles == null) putAll(DitGpu.launchEnv(context, spec))
                        // ⭐ FLUX.1 ([Family.FLUX1], `dit/092`): CLIP-L's path, this model's or its donor's, and both its text
                        // encoders on the CPU, which is how it was measured. ⚠ Before the diagnostic override, which beats it.
                        if (spec?.family == Family.FLUX1) {
                            spec.partFile(model, ModelCatalog.FLUX1_CLIP_L)
                                ?.let { put("NM_DIT_CLIP_L", it.absolutePath) }
                            put("NM_DIT_BACKEND", flux1Backend(get("NM_DIT_BACKEND")))
                        }
                        ditGuidance(spec)?.let { put("NM_DIT_GUIDANCE", it) }
                        // ⭐ MiniMax H3 Image ([Family.H3IMAGE]): FastH3's text route, Qwen3-VL-4B through ClipProj (`dit/076`).
                        // The `krea2` launch has no ClipProj argument; the engine reads its path here.
                        if (spec?.family == Family.H3IMAGE) {
                            spec.partFile(model, ModelCatalog.H3_CLIPPROJ)
                                ?.let { put("NM_H3_CLIPPROJ", it.absolutePath) }
                        }
                        // ⭐ Run on: CPU ([DitRoute], the person's pick): the whole DiT on the CPU, whatever the chip.
                        // ⚠ After FLUX.1's backend line, before the diagnostic override (which still beats it).
                        if (!diagnosing && DitRoute.cpu(spec)) put("NM_DIT_BACKEND", BlankDiagnosis.CPU_ALL)
                        // ⭐ A model's own flow shift ([ModelSpec.flowShift]), or the node's (GitHub #129).
                        (flowShift ?: spec?.flowShift)?.let { put("NM_DIT_FLOW_SHIFT", it) }
                        // ⭐ Weights kept between renders, and Spectrum where it is turned on ([ditSpeedEnv]).
                        // ⚠ Nor [GpuSteps]: its program has the weights, and was compared without a predicted step.
                        if (!diagnosing && hexTiles == null && !onProgram) putAll(ditSpeedEnv(spec, DeviceProbe.caps().ramBytes, Prefs.ditSpectrum))

                        // ⚠ Diagnostic only, and absent on every ordinary launch.
                        readDitBackendOverride(context)?.let { put("NM_DIT_BACKEND", it) }
                        readDitLoraModeOverride(context)?.let { put("NM_DIT_LORA_MODE", it) }
                        // ⭐⭐ The engine's VRAM budget in GiB (`backend-patches/dit/006`): why each figure is what it is lives
                        // in [DitMemoryPlan] (the ~3.1 GB map below v79, the free-RAM rules, Wan's budget per clip).
                        val belowV79 = hc.let { it.known && it.arch < ModelCatalog.DIT_MIN_ARCH }
                        memPlan?.budget?.let { put("DIT_MAX_VRAM", it); launchedDitBudget = it }
                        // ⭐⭐ The v75 skel's fused upsample+conv (`CONV_2D_UPSCALE`, the VAE decoder's
                        // up blocks) computes garbage: 1.6.131's 8 Gen 3 renders came back solid red /
                        // black. Reproduced on the S25 with the v75 skel forced (`GGML_HEXAGON_ARCH=75`):
                        // stripes; the VAE on CPU, or ONLY this op on CPU, gives the v79 picture within
                        // 1/255, at 65 s against 59 s (`docs/DIT.md` §9e). ggml-hexagon's own op filter.
                        // ⭐ And `CONCAT`: Qwen 2.1's Wan VAE crashed the v75 skel inside `op_concat`
                        // (`dspqueue_read failed 0x2e`, the vivo report); on the S25 forced to v75 it
                        // reproduced, and with CONCAT on the CPU it renders the v79 picture (mean 0.64/255).
                        // ⭐ And `SWIGLU` and `SITU` on v73: [lowArchOpFilter].
                        val ops = listOfNotNull(
                            lowArchOpFilter(hc.arch, launchedI8Hmx, spec?.family).takeIf { belowV79 },
                            // ⭐ A Diagnose leg's op group goes to the CPU on top of the chip's own filter.
                            diagnosticEnv[BlankDiagnosis.OPFILTER_ADD],
                        )
                        if (ops.isNotEmpty()) put("GGML_HEXAGON_OPFILTER", ops.joinToString("|"))
                        // ⭐ Below v79 a wired reference at ~0.5 MP (GitHub #35), and the VAE in 512 px pieces where one tile
                        // would hold the whole picture, any chip ([DitMemoryPlan.launch]).
                        memPlan?.refCapPixels?.let { put("NM_REF_CAP_PIXELS", it.toString()) }
                        memPlan?.vaeTile?.let { put("NM_VAE_TILE_LATENT", it.toString()) }
                        if (!diagnosing) {
                            val noFusion = HexFallback.noFusion(context)
                            putAll(wanFusedEnv(spec, hc, noFusion))
                            putAll(ideogramFusedEnv(spec, hc, DitRoute.int8(spec, hc), noFusion))
                            putAll(h3FusedEnv(ModelCatalog.h3FusedRan(spec, model), hc, noFusion))
                            putAll(h3TileCheckEnv(spec))
                            putAll(decodeWholeEnv(spec, hc, noFusion, elsewhere = gpuRoute || get("NM_DIT_BACKEND") != null))
                            putAll(decodeTwiceEnv(spec, Prefs.decodeTwice, gpuRoute, get("NM_DIT_BACKEND"), DitEngine.hasDecodeTwice))
                        }
                        // ⭐ FLUX.3 Klein edits (GitHub #72): a `krea2` launch is an editor to the backend only with a
                        // vision tower (Fibo) or this, so without it the Image edit flow's picture went in as img2img at
                        // 1.0 and came back a new picture. With it the engine takes sd.cpp's own reference preset for
                        // FLUX.3 (`dit/048` "default"), the path its sd-cli edit matched upstream on (`docs/FLUX3.md` §3).
                        // ⭐ MiniMax H3 Image the same (GitHub #149): `dit/100` reads the pictures as H3's reference blocks.
                        // ⚠ Not for its image to image ([ContextKey.plainStart]).
                        // ⭐ Ideogram 4.6 the same (`dit/316`): its pictures are references, never a start picture at full strength.
                        if (nativeEdit(spec?.family, plainStart)) put(NATIVE_EDIT_KEY, "1")
                        refArgs(spec)?.let { put(REF_ARGS_KEY, it) }
                        // ⭐ SnapRef on Anima (`dit/190`) and MOSS (`dit/280`, [ContextKey.snapRef]): the adapter, and the backend's leave to pass a reference.
                        if (nets != 0) putAll(AnimaNets.env(context, nets)) else AnimaNets.idle()
                        if (nets == 0 && control) putAll(AnimaControl.env(context))
                        if (snapRef > 0) putAll(SnapRef.env(context, snapRef, snapRefStrength, snapRefStyle, hc.arch, spec?.family))
                        // ⭐⭐ Anima, on ANY chip: every fusion but `MUL_MAT_ADD` (ggml-hexagon's bit 8;
                        // 246 = the other six). That fusion computes Anima's adds wrong and the picture
                        // comes back black. ⚠ It replaced `OPFILTER=ADD` (1.6.141–145), which was right
                        // but sent EVERY add to the CPU, a LoRA's included: one NPU/CPU round trip per
                        // adapted layer, and a LoRA render ×2.7 (148 s at 1024²). This: 74 s, pictures
                        // byte-identical with and without a LoRA, at v79 and the S25 forced to v75
                        // (`docs/ANIMA-GGML.md` §3).
                        if (spec?.family in NO_MM_ADD_FUSION) put("GGML_HEXAGON_OPFUSION", ANIMA_OPFUSION)
                        // ⭐ A chip that ran short of VTCM runs unfused ([HexFallback]).
                        if (HexFallback.noFusion(context)) put("GGML_HEXAGON_OPFUSION", "0")
                        // ⭐⭐ Below v79, unfused: the 8 Gen 3 regression from 1.6.251 to 1.6.272 (Wan 2.2 14B all noise,
                        // Fibo failing; Saved #7721-7761). Below v79 every DiT streams, and a streamed graph fused NOTHING
                        // until `dit/060` (1.6.256), which turned `MUL_MAT_ADD` on for them, the fusion that computes adds
                        // wrong for Anima above. Off is 1.6.251's state. The S25 forced to v75 (Wan 14B 480x832
                        // 1 s): the same 700 MB compute, sampling 126 s against 138 fused, both clean; a real 8 Gen 3 owed.
                        if (belowV79) put("GGML_HEXAGON_OPFUSION", "0")
                        // ⭐ A LoRA on an 8 Gen 2: without the engine's old rule until this phone's NPU objects ([LoraRowRule]).
                        putAll(LoraRowRule.env(hc, LoraRowRule.holds(context)))
                        // ⭐ MOSS-Image's Qwen3.5 is not Qwen2's vocabulary: the engine reads its tokenizer.json from here
                        // (`dit/028`), and refuses to start without it.
                        // ⭐ Its own tokenizer, else whichever model holds it now ([ModelSpec.partFile]).
                        if (spec?.family == Family.MOSS) put(
                            "SD_QWEN35_TOKENIZER",
                            (spec.partFile(model, "tokenizer.json") ?: File(model, "tokenizer.json")).absolutePath,
                        )
                        // ⭐ Wan 2.2 A14B (engine `dit/044`): its high-noise expert and Lightning's two halves, one per
                        // expert, read by the engine from here so the `--type wan` launch stays the 5B's.
                        putAll(wanA14Env(model, DeviceProbe.caps().let { if (it.known) it.arch else 0 }))
                        // ⭐ The arch from the chip table, so a failed DSP query cannot fall back to v73 ([ditArchEnv]).
                        ditArchEnv(DeviceProbe.caps())?.let { put("GGML_HEXAGON_ARCH", it) }
                        putAll(v69MapEnv(DeviceProbe.caps()))
                        // ⭐ GitHub #104: the route's runners, tiles, skel path and CPU text encoder and decoder ([HexAnima.animaEnv]).
                        hexTiles?.let {
                            putAll(if (hexWan) HexAnima.wanEnv(context, it) else if (HexAnima.wantsMossSpec(spec)) HexAnima.mossEnv(context, model, it) else HexAnima.animaEnv(context, model, it))
                        }
                        if (onProgram && spec != null) putAll(GpuSteps.env(context, spec, model))
                        putAll(readDitEnvOverride(context))
                        // ⭐ Last, so a Diagnose leg wins over everything above ([BlankDiagnosis]).
                        putAll(diagnosticEnv - BlankDiagnosis.OPFILTER_ADD)
                        // ⚠ Read back from what the engine really gets: a CPU pick and the diagnostic files come after [v73CpuVae].
                        val runsOn = get("NM_DIT_BACKEND")
                        launchedV73Qwen = QwenDecode.applies(spec, hc) && !diagnosing && runsOn != BlankDiagnosis.CPU_ALL
                        launchedWithoutRowRule = get(LoraRowRule.KEY) == "0"
                        launchedNpuDecode = launchedV73Qwen && QwenDecode.vaeOnNpu(runsOn)
                        // ⭐ GitHub #104: the HexAnima skel's folder first on the route. ⚠ FastRPC reads DSP_LIBRARY_PATH before
                        // ADSP_LIBRARY_PATH, and the runners inherit it: without it `mega_open` failed 0x80000406 (S25, 1.6.372).
                        val dsp = (listOfNotNull(hexTiles?.let { HexAnima.skelDir(context, HexAnima.skelFamily(spec), DeviceProbe.caps()).absolutePath }) + listOf(
                            runtime.absolutePath, "/vendor/lib/rfsa/adsp", "/vendor/dsp/cdsp", "/dsp",
                        )).joinToString(";")
                        put("ADSP_LIBRARY_PATH", dsp)
                        put("DSP_LIBRARY_PATH", dsp)
                    }
                    // ⭐ A device-side diagnostic knob, reachable over adb with
                    // no rebuild: `PipelineAnima.hpp`'s lowram path
                    // (`loadUnetPartsIfNeeded`, the ONLY path this app ever
                    // takes for Anima) shares a spill-fill buffer between
                    // `unet_part1`/`unet_part2` sized from a HARDCODED constant
                    // tuned on this project's own v79 device — `spillFillGroupBytes()`
                    // already reads `LOCALDREAM_ANIMA_SPILL_FILL_BYTES` as an
                    // override, unconditionally, but nothing ever SET it.
                    // Reported 2026-09-18 (GitHub #2): `unet_part2` fails to
                    // init on a v75 (SM8650) device -- plausibly because that
                    // arch needs a different size. `adb shell "echo <bytes> >
                    // /sdcard/Android/data/<package>/files/nightmare-spillfill.txt"`
                    // lets someone try a different value with no APK change;
                    // absent, this is a no-op and nothing here changes.
                    // ⚠ In the app's own folder since the security review of 2026-12-24
                    // ([readDiagnosticFile]); it was read from the public Download folder.
                    // ⭐⭐ The size this checkpoint's own QNN error asked for, learned
                    // on an earlier launch ([SpillFill]), or `0` when its group could
                    // not be made at all. Before the diagnostic file, so a hand-set
                    // value still wins.
                    if (!upscalerOnly) {
                        val sfVar = SpillFill.envFor(spec?.family)
                        val value = SpillFill.envValue(context, modelId)
                        if (sfVar != null && value != null) put(sfVar, value)
                    }
                    readSpillFillOverride(context)?.let {
                        put("LOCALDREAM_ANIMA_SPILL_FILL_BYTES", it)
                    }
                }

                say(EXEC_PREFIX + cmd.joinToString(" "))
                if ("--use_v_pred" in cmd) {
                    say("v-prediction: $V_PRED_MARKER marker detected; backend flag enabled")
                }
                if (!upscalerOnly) lastModelId = modelId
                MnnRoute.lastOnGpu = false  // ⚠ A cancelled picture leaves it on: a crash of this engine is not that GPU's.
                launched = if (upscalerOnly || spec == null) null else Launched(
                    modelId,
                    where = if (dit) launchedMode(routeWhere(spec, gpuRoute, hmxCaps(context, DeviceProbe.caps()), ownEngine, onProgram), env) else MnnRoute.where(spec) ?: "NPU",
                    engine = if (dit) DitEngine.pin + (if (hexTiles != null) " + HexAnima" else "") else if (MnnRoute.takes(spec)) "MNN" else QnnPack.SDK,
                    memory = if (dit && memPlan != null) {
                        RunFacts.ditMemory(memPlan, spectrum = "NM_SPECTRUM" in env, keepsRunners = "NM_KEEP_RUNNERS" in env, availBytes = ditDevice.availBytes) +
                            listOfNotNull(
                                RunFacts.decoder(spec.family, env, DitDecoder.full(spec.id), ownRoute = hexTiles != null),
                                decodeTwiceLine(spec, Prefs.decodeTwice, gpuRoute, env, DitEngine.hasDecodeTwice),
                            )
                    } else RunFacts.qnnMemory("--lowram" in cmd),
                )
                launched?.let { say("running: ${it.where}; engine ${it.engine}; ${it.memory.joinToString("; ")}") }
                // ⚠ Named, so a report shows which size the launch really used.
                for (k in listOf("LOCALDREAM_SDXL_SPILL_FILL_BYTES", "LOCALDREAM_ANIMA_SPILL_FILL_BYTES")) {
                    env[k]?.let { say("spill-fill group: $k=$it") }
                }
                // ⭐ A fresh token per launch, in the ENVIRONMENT (backend-patches 042): Android hides
                // another app's /proc, and a command line would be printed in every report.
                val launchToken = newToken()
                token = launchToken
                socketName = SOCKET_NAME
                val p = ProcessBuilder(cmd).apply {
                    directory(File(nativeDir))
                    redirectErrorStream(true)
                    environment().putAll(env)
                    environment()[TOKEN_ENV] = launchToken
                }.start()
                process = p
                newest = p
                // ⚠ Recorded from the values actually placed on the command
                // line, not from `SelectedModel` -- the caller may have passed
                // a graph's own key, and a launch key read back off a global is
                // a launch key that can lie.
                // ⚠ Null for an upscale-only process: it holds no checkpoint, so
                // there is no context key and nothing for the readout to name.
                launchedKey = if (upscalerOnly) null else keyStarted(
                    modelId, res, memoryBudget, npu, flowShift, plainStart, snapRef, snapRefStrength, snapRefStyle, ownEngine, control, nets, smallParts, gpuSteps,
                )
                upscalerServer = upscalerOnly
                restorerServer = upscalerOnly && restorer
                appContext = context.applicationContext
                // ⭐⭐ Hold the process priority up for as long as this backend
                // is resident — not just while a render is in flight. See
                // [BackendKeepAliveService].
                BackendKeepAliveService.hold(context.applicationContext, BackendKeepAliveService.BACKEND)
                monitor(p)
                Start.Ok
            } catch (e: Exception) {
                Log.e(TAG, "start failed", e)
                Start.Failed(ModelInstaller.whyFailed(context, e, "${e.javaClass.simpleName}: ${e.message}"))
            }
        } }.also { lastRefusal = (it as? Start.Failed)?.why }

    /**
     * ⚠ Serialises [start] and [stop] — NOT `this`'s monitor, which [prepareRuntime] holds across a QNN pack
     * download and [monitor]'s exit bookkeeping takes; neither of those ever takes this lock, so there is no
     * cycle. Reentrant only so a future stop inside a launch cannot deadlock itself.
     */
    private val launchLock = java.util.concurrent.locks.ReentrantLock()

    /**
     * Drains the child's stdout.
     *
     * ⚠ Not optional. A process whose output nobody reads will block on a full
     * pipe buffer and appear to hang, which reads as "the NPU is slow" rather
     * than "nobody is listening". It is also the only place the QNN errors go.
     */
    private fun monitor(p: Process) {
        Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { say(it) }
            } catch (_: Exception) {
                // Stream closes when the process dies; that is not an error.
            }
            // ⚠⚠ waitFor(), NOT exitValue(). `destroy()` closes the child's
            // stdout at once but the process is still dying, so exitValue()
            // throws IllegalThreadStateException("process hasn't exited") --
            // on a bare Thread with no handler, which kills the WHOLE APP.
            //
            // MEASURED 2026-09-08, by the first in-app restart this project
            // ever performed (the executor's `graph` pass D): the harness
            // died mid-op and Android relaunched it with the task's original
            // intent, so the log showed a completed op followed by "intent op:
            // start" from a new pid -- which reads as the restart having
            // worked, not as a crash. Nothing before pass D had ever called
            // stop() on a live backend, so the bug shipped in 0.5.
            val code = try { p.waitFor() } catch (e: Exception) { -1 }
            // ⚠ A crashed backend has no launch key. Leaving the last one set
            // would make [ensureBackend] believe the right process is up and
            // skip the relaunch that is the whole point of recording it.
            // ⚠⚠⚠ **But only if THIS is still the process.** The monitor of a
            // process [stop] killed fires AFTER the relaunch that replaced it,
            // and clearing then wiped the NEW process's key — so every later
            // Run saw "a backend this app did not start", killed it and
            // started again, twice per Run. Measured on the phone 2026-09-16:
            // `[exited 143]` logged 60 ms after the new `exec:`. It only showed
            // when a NODE switched checkpoint, because that is the one path
            // where stop and start are milliseconds apart; the Models tab stops
            // the backend seconds before the next Run launches.
            val byApp = stopping === p
            synchronized(this@BackendProcess) {
                // ⚠ Audit A01-10: BEFORE `process` is cleared. A reader that finds no process ([awaitExit] returns at
                // once then) must find THIS exit: it was set after the block, and a death was explained with the
                // previous exit's code, or with none.
                lastExit = Exit(code, System.currentTimeMillis(), byApp, System.identityHashCode(p))
                if (process === p) {
                    process = null
                    endedAs = if (byApp) null else code
                    launchedKey = null
                    upscalerServer = false
                    restorerServer = false
                    // ⚠ Same guard as the rest of this block: only when THIS
                    // is still the live process. A relaunch already replaced
                    // it and already re-started the keep-alive service for
                    // the new one -- stopping it here would drop the priority
                    // out from under a process that is still running.
                    appContext?.let { BackendKeepAliveService.release(it, BackendKeepAliveService.BACKEND) }
                }
            }
            // ⭐ A crash leaves the next launch in doubt ([endWasAbnormal]); [stop] marks a stop mid-render itself.
            if (!byApp && endWasAbnormal(byApp = false, streaming = false, lines = newestLaunch())) abnormalEndPending = true
            say("[exited $code]" + if (byApp) " (stopped by the app)" else "")
        }.apply { isDaemon = true; name = "backend-monitor" }.start()
    }

    /**
     * ⭐ Ends [p]: SIGTERM, [graceMs] to go by itself, and SIGKILL only if it is still there and still OUR child.
     * ⚠⚠ Android's `destroyForcibly()` is `destroy()` again, a second SIGTERM: a backend that did not take the first one outlived a
     * model switch by 29 s and the next model loaded beside it (the S25, 2026-12-24: 1.7 GB left of 12). `Process.pid()` is not on
     * Android either; the pid is in `toString()` ("Process[pid=123, …]").
     */
    internal fun end(
        p: Process,
        graceMs: Long,
        ours: (Int) -> Boolean = ::isOurChild,
        kill: (Int) -> Unit = { android.os.Process.killProcess(it) },
    ) {
        p.destroy()
        // ⚠ The local API switched off interrupts its thread here: no more grace then, but it is ended all the same.
        var interrupted = false
        try {
            val gone = try { p.waitFor(graceMs, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { interrupted = true; false }
            if (gone) return
            val pid = pidIn(p.toString())
            if (pid != null && p.isAlive && ours(pid)) runCatching { kill(pid) } else runCatching { p.destroyForcibly() }
            p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    internal fun pidIn(text: String): Int? = Regex("""\bpid=(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 1 }

    /** ⚠ A number can be another process by now: ours has this app as its parent and this app's path in its command. */
    private fun isOurChild(pid: Int): Boolean = runCatching {
        childOf(
            java.io.File("/proc/$pid/status").readText(), java.io.File("/proc/$pid/cmdline").readText(),
            android.os.Process.myPid(), appContext?.packageName ?: return false,
        )
    }.getOrDefault(false)

    internal fun childOf(status: String, cmdline: String, parent: Int, pkg: String): Boolean =
        Regex("""(?m)^PPid:\s*(\d+)\s*$""").find(status)?.groupValues?.get(1)?.toIntOrNull() == parent && "/$pkg" in cmdline

    fun stop(): Unit = launchLock.withLock {
        val p = synchronized(this) {
            val was = process
            process = null
            // ⚠ Nothing running: how the last one ended stands.
            if (was != null) endedAs = null
            launchedKey = null
            upscalerServer = false
            restorerServer = false
            was
        }
        appContext?.let { BackendKeepAliveService.release(it, BackendKeepAliveService.BACKEND) }
        p?.let {
            say("[stopping]")
            // ⭐ Stopped with a render still streaming (the stuck-engine stop): the next launch is in doubt ([endWasAbnormal]).
            if (Backend.streaming()) abnormalEndPending = true
            stopping = it
            // ⚠ Wait for it to be GONE before anyone relaunches: until then it
            // still holds the port, and a `/health` probe could be answered by
            // the process being killed. Bounded, and escalated, so a wedged
            // backend cannot hang the caller.
            end(it, graceMs = 3_000)
        }
    }

    /**
     * ⭐ What the DiT engine itself measured about the NPU (`ggml-hex: Hexagon Arch version v73`,
     * `ggml-hex: HTP0 hwinfo: threads 4, hvx 4, hmx 1, vtcm 8 MB`), newest launch. [ErrorReport] prints it on the
     * chip line: the 400-line [output] had scrolled it out of every 8s Gen 4 report (2026-10-17), and our chip
     * table's v73 / 8 MB for that chip is a guess.
     */
    @Volatile
    var engineNpu: Map<String, String> = emptyMap()
        private set

    internal fun engineNpuLine(line: String): Pair<String, String>? {
        val at = line.indexOf("ggml-hex: ")
        if (at < 0) return null
        val t = line.substring(at + "ggml-hex: ".length).trim()
        return when {
            t.startsWith("Hexagon Arch version ") -> "arch" to t.removePrefix("Hexagon Arch version ")
            " hwinfo: " in t -> "hwinfo" to t.substringAfter(" hwinfo: ")
            // ⭐ Engine `dit/030`: one Q4_0 matmul on HMX against the CPU at session start ("ok", "WRONG", "WRONG
            // (zeros)", "FAILED", "skipped (HMX off)"), the check the 8s Gen 3/4 HMX question was missing.
            " HMX self-test: " in t -> "hmx" to "HMX self-test " + t.substringAfter(" HMX self-test: ")
            // ⭐ Engine `dit/115`: the same check through INT8 HMX, at a launch that uses it ([hmxEnv]); "ok", "WRONG",
            // "FAILED", "NOT ROUTED", "no buffer". ⚠ Its words never contain " HMX self-test: ", so the line above never takes it.
            " HMX int8 self-test: " in t -> "hmx8" to "HMX int8 self-test " + t.substringAfter(" HMX int8 self-test: ")
            // ⭐ Engine `dit/105` (GitHub #105): the DSP could not lock HMX, the first thing the self-test runs into; it
            // ends the launch before the self-test's own line, so it IS that line: FAILED, HMX off from now on.
            " HMX lock failed: " in t -> "hmx" to "HMX self-test FAILED (HMX lock failed: " + t.substringAfter(" HMX lock failed: ") + ")"
            else -> null
        }
    }

    /**
     * ⭐ This launch's HMX self-test failed for the first time on this phone ([DeviceProbe.recordHmxSelfTest]):
     * [HarnessOps.launchBackend] relaunches once with HMX off. Consumed by [takeHmxFailure].
     */
    @Volatile
    private var hmxFailedThisLaunch = false

    fun takeHmxFailure(): Boolean = hmxFailedThisLaunch.also { hmxFailedThisLaunch = false }

    /**
     * ⭐ GitHub #219 (fix c): this launch's fp16 self-test said WRONG or FAILED, whether [DeviceProbe.hmxBad] was new or already
     * known. The self-test runs only where fp16 HMX is on, so this launch computes on HMX that returns wrong numbers: its render
     * must not go on as it is ([HarnessOps.launchBackend]). ⚠ Not under Diagnose, whose legs run HMX on a bad phone on purpose.
     */
    @Volatile
    private var fp16WrongThisLaunch = false

    fun takeFp16Wrong(): Boolean = fp16WrongThisLaunch.also { fp16WrongThisLaunch = false }

    /** ⭐ The matrix-unit route of the newest DiT launch ([hmxRoute]); null for any other launch, and under Diagnose. */
    @Volatile
    var launchedHmxRoute: String? = null
        private set

    /** ⭐ [hmxRoute]'s words for a launch on the GPU, and for a model this phone refuses ([ModelSpec.chipBlocked]). */
    const val ROUTE_GPU = "GPU"
    const val ROUTE_BLOCKED = "blocked"

    /**
     * ⚠ Pure: what a DiT launch of [spec] runs its matrix unit on, as one comparable string: [hmxEnv]'s keys in order (empty =
     * plain fp16 HMX), [ROUTE_GPU] first on the GPU route, or [ROUTE_BLOCKED] where the launch is refused. GitHub #219 (fix d): a
     * relaunch after a failed self-test happens only when this differs from the launch's own ([launchedHmxRoute]), so "Starting
     * again without it" is true. ⚠ The tiny decoder is left out on both sides: it moves the decode, not the matrix unit.
     * ⚠ The GPU route keeps [hmxEnv]'s half (the launch sends it whatever the route), so a verdict that changes it on a GPU
     * launch still relaunches, as every new verdict did before, and is never read as "the same route" ([afterSelfTest]'s stop).
     */
    internal fun hmxRoute(spec: ModelSpec?, caps: DeviceProbe.Caps, gpu: Boolean): String? {
        if (spec == null || !spec.isDit) return null
        if (spec.chipBlocked(caps)) return ROUTE_BLOCKED
        val env = hmxEnv(spec, caps).toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }
        return if (!gpu) env else if (env.isEmpty()) ROUTE_GPU else "$ROUTE_GPU;$env"
    }

    /** ⭐ [hmxRoute] for [modelId] as the next launch would read it now; null for an upscaler-only or non-DiT launch. */
    fun hmxRouteNow(context: Context, modelId: String, upscalerOnly: Boolean, npu: Boolean): String? {
        if (upscalerOnly) return null
        val spec = ModelCatalog.byId(modelId) ?: return null
        return hmxRoute(spec, hmxCaps(context, DeviceProbe.caps()), gpu = !npu && DitGpu.runs(spec))
    }

    /** ⚠ Pure: [kv] ([engineNpuLine]) is a WRONG or FAILED fp16 self-test of an ordinary launch ([fp16WrongThisLaunch]). */
    internal fun fp16Wrong(kv: Pair<String, String>, diagnosing: Boolean): Boolean =
        !diagnosing && kv.first == "hmx" && DeviceProbe.hmxSelfTestFailed(kv.second)

    /** ⭐ This launch asked for INT8 HMX ([hmxEnv]): its fp16 self-test must then say "skipped" ([i8Ignored]). */
    @Volatile
    private var launchedI8Hmx = false

    /** ⭐ The small decoder's file this launch could take ([DitGpu.smallNow]); null = the full one. */
    @Volatile
    private var launchedSmall: String? = null

    /**
     * ⭐ Pure: the running engine decodes with the other decoder than the next Run should: Auto or Full was chosen since ([DitDecoder]), or the
     * missing file came in ([DitGpu.launchTinyDecoder]). ⚠ Not in [ContextKey], as [i8HmxStale]'s; both go through [HarnessOps.ensureBackend].
     */
    internal fun decoderStale(launched: String?, now: String?): Boolean = launched != now

    /** ⭐ This launch ran INT8, Auto's or picked ([DitRoute.int8]). */
    @Volatile
    private var launchedInt8Pick = false

    /** ⭐ What this launch keeps in memory between pictures when it runs its parts from disk ([DitMemoryPlan.keepsDit]): its DiT, else 0. */
    @Volatile
    var launchedKeptBytes = 0L
        private set

    /** ⭐ This launch holds no part of its model between pictures ([DitMemoryPlan.dropsParts]), unless [launchedKeptBytes] says so. */
    @Volatile
    var launchedDropsParts = false
        private set

    /** ⭐ What must be free for a launch to keep the model this one does not ([DitMemoryPlan.Plan.keepNeeds]); null where it keeps it or never would. */
    @Volatile
    var launchedKeepNeeds: Long? = null
        private set

    /** ⚠ The engine was stopped once to keep its model ([Residency.keepAgain]); false again when a launch does keep one. */
    @Volatile
    var askedToKeep = false

    /** ⭐ Why this launch does not keep a model it could have kept ([Residency.whyNotKept]), for the run log; else null. */
    @Volatile
    var launchedNotKept: String? = null
        private set

    @Volatile
    private var notKeptSaid = false

    /** ⭐ [launchedNotKept] as the launch says it… */
    fun notKeptAtLaunch(): String? = launchedNotKept.also { notKeptSaid = it != null }

    /** ⭐ …and for each later picture of the same engine, which are the ones that pay for it; null right after the launch said it. */
    fun notKeptForPicture(): String? = if (notKeptSaid) null.also { notKeptSaid = false } else launchedNotKept

    /**
     * ⭐ Pure: the running DiT backend was launched on a different INT8 HMX route than [spec] would get now ([hmxEnv]),
     * because [Prefs.ditInt8Hmx] changed (Settings, `spillfill dit_int8_hmx`) or a self-test taught [DeviceProbe.hmxI8Bad].
     * The preference is not in [ContextKey] (it is not a graph property), so [HarnessOps.ensureBackend] asks this too.
     */
    internal fun i8HmxStale(launched: Boolean, spec: ModelSpec?, caps: DeviceProbe.Caps): Boolean =
        launched != (spec?.i8HmxOn(caps) == true)

    /** [i8HmxStale] against the running process, with the caps as a launch reads them. */
    fun i8HmxStale(context: Context, spec: ModelSpec?): Boolean =
        spec != null && spec.isDit && hmxCaps(context, DeviceProbe.caps()).let {
            i8HmxStale(launchedI8Hmx, spec, it) || launchedInt8Pick != DitRoute.int8(spec, it) || decoderStale(launchedSmall, DitGpu.smallNow(context, spec, it))
        }

    /**
     * ⚠ Pure: an INT8 launch whose fp16 self-test RAN (any verdict but "skipped") was served by an engine without
     * `dit/115`, which ignores the INT8 switches and runs fp16 HMX: as bad as a failed int8 test. Cannot happen with the
     * pinned engine ([DitEngine]); kept so a wrong engine costs one relaunch, not a wrong picture on every run.
     */
    internal fun i8Ignored(launchedI8: Boolean, kv: Pair<String, String>): Boolean =
        launchedI8 && kv.first == "hmx" && !kv.second.removePrefix("HMX self-test").trim().startsWith("skipped")

    /** ⭐ This launch's `DIT_MAX_VRAM`, or null: what [learnDitMapLimit] lowers. */
    @Volatile
    internal var launchedDitBudget: String? = null
        private set

    /** ⭐ This launch's model: a budget is learned and lifted per model (GitHub #144). Kept after the process dies. */
    @Volatile
    private var launchedDitModel: String? = null

    /**
     * ⭐ The NPU refused a mapping (GitHub #97): below v79 the next DiT launch gets a smaller budget ([DeviceProbe.ditMapCap]),
     * and the changed [ContextKey.memoryBudget] relaunches it ([cappedDitBudget]). Null when there is nothing lower to try:
     * ⚠ a v79 phone runs without a budget or with one sized to its RAM, and is not told to shrink.
     */
    fun learnDitMapLimit(): String? {
        val ctx = appContext ?: return null
        val caps = DeviceProbe.caps()
        if (!caps.known || caps.arch >= ModelCatalog.DIT_MIN_ARCH) return null
        val clip = ModelCatalog.video.any { it.id == launchedDitModel }
        if (clip && clipHeld) return null
        return DeviceProbe.learnDitMapLimit(ctx, launchedDitModel, launchedDitBudget, clip)?.also { if (clip) clipLearned = true }
    }

    /** ⭐ This press of Run taught a clip's budget already. */
    @Volatile
    private var clipLearned = false

    /** ⭐ The app is repeating a Run that taught one: a second refusal takes no second step. */
    @Volatile
    private var clipHeld = false

    /**
     * ⭐ A Run starts, [repeat] = the app's own repeat of the one before. One press takes a clip's budget down ONE step at most:
     * refused and refused again in the repeat, an 8 Gen 2 went from 2.0 to 1.25 GiB at once. [runEnded] opens it again.
     */
    fun runStarts(repeat: Boolean) {
        clipHeld = repeat && clipLearned
        clipLearned = false
    }

    fun runEnded() { clipHeld = false }

    @androidx.annotation.VisibleForTesting
    internal fun lastModelForTest(id: String?) { lastModelId = id }

    @androidx.annotation.VisibleForTesting
    internal fun launchedForTest(context: Context?, model: String?, budget: String?) {
        appContext = context; launchedDitModel = model; launchedDitBudget = budget
    }

    /**
     * ⭐ How many times the launched DiT model's working buffer failed to map within the last hour, this one included
     * (GitHub #148): one is chance (#125, once in 15+ renders), two is this phone's ceiling. In memory only: a restart
     * forgets, which costs one more failed Run at worst.
     */
    fun workingBufferStrike(now: Long = System.currentTimeMillis()): Int = synchronized(workingBufferFails) {
        val model = launchedDitModel ?: return 1
        val recent = workingBufferFails.getOrPut(model) { ArrayDeque() }
        while (recent.isNotEmpty() && now - recent.first() > 60 * 60_000L) recent.removeFirst()
        recent.addLast(now)
        recent.size
    }
    private val workingBufferFails = HashMap<String, ArrayDeque<Long>>()

    /**
     * ⚠ Pure: whether a backend's end leaves the NPU in doubt for the launch after it (GitHub #154 on 1.6.369): stopped
     * while a render was [streaming] (Cancel, the stuck-engine stop), or a crash. ⚠ Not a death FROM a map failure
     * (GitHub #115): that is the phone's ceiling and must keep teaching, or a phone whose engine dies of it would be told
     * "Run again" for ever.
     */
    internal fun endWasAbnormal(byApp: Boolean, streaming: Boolean, lines: List<String>): Boolean {
        if (byApp && !streaming) return false
        val mine = lines.subList(lines.indexOfLast { "Req Rcvd" in it }.coerceAtLeast(0), lines.size)
        return mine.none { "buffer mapping failed" in it || "fastrpc_mmap failed" in it || "dsp-rsp MMAP-FAILED" in it }
    }

    /** ⭐ The last backend ended abnormally ([endWasAbnormal]) and no launch has taken that over yet. */
    @Volatile
    private var abnormalEndPending = false

    /** ⭐ This launch followed an abnormal end, and has not rendered since: its first map failure teaches nothing. */
    @Volatile
    internal var launchAfterAbnormalEnd = false
        private set

    /** ⭐ A map failure asked for a clean restart instead of a smaller budget ([takeCleanRestart]). */
    @Volatile
    private var cleanRestartWanted = false

    /** ⭐ Cancel cut a render ([Backend.abortInFlight]): the engine goes on in doubt, and so does the next launch. */
    fun renderInterrupted() {
        abnormalEndPending = true
        launchAfterAbnormalEnd = true
    }

    /** ⭐ A render finished: the doubt is over, and the budget it ran at is one that renders ([DeviceProbe.recordDitRendered]). */
    fun renderSucceeded() {
        launchAfterAbnormalEnd = false
        abnormalEndPending = false
        val ctx = appContext ?: return
        QwenDecode.rendered(launchedV73Qwen, launchedNpuDecode) { QwenDecode.save(ctx) }
        // ⭐ GitHub #104: MOSS's first good render on the HexAnima route frees its originals ([HexAnima.slimMoss]), only
        // once [HexAnima.SLIM_MOSS] is on: OFF until a tester confirms a clean MOSS picture (the user, 2026-12-13).
        if (HexAnima.SLIM_MOSS && launchedHexAnima && launchedDitModel == HexAnima.MOSS_ID) {
            val dir = ModelCatalog.byId(HexAnima.MOSS_ID)?.dir(ctx)
            if (dir != null) Thread { runCatching { HexAnima.slimMoss(dir) }.onFailure { Log.w(TAG, "slimMoss: ${it.message}") } }.start()
        }
        val caps = DeviceProbe.caps()
        if (caps.known && caps.arch < ModelCatalog.DIT_MIN_ARCH) DeviceProbe.recordDitRendered(ctx, launchedDitModel, launchedDitBudget)
    }

    /**
     * ⭐ [npuSpaceRefused]'s question: is this map failure the first after an abnormal end? Then the engine restarts clean
     * ([takeCleanRestart]) and nothing is learned. Idempotent: an error explained twice gets the same answer.
     */
    fun restartCleanInstead(): Boolean {
        if (!launchAfterAbnormalEnd) return false
        // ⚠ Spent: the restart's own launch is clean, so a second map failure there teaches (a ceiling, not a Cancel).
        abnormalEndPending = false
        cleanRestartWanted = true
        return true
    }

    /** ⭐ True once after [restartCleanInstead] said yes: the caller stops the backend so the next Run launches fresh. */
    fun takeCleanRestart(): Boolean = cleanRestartWanted.also { cleanRestartWanted = false }

    /** ⭐ This launch's chip budget for its model, without the learned cap: no lift goes over it ([DeviceProbe.liftFrom]). */
    @Volatile
    private var launchedDitCeiling: String? = null

    /** ⭐ A block needed more than the learned cap ([DeviceProbe.liftDitMapCap]); the changed budget relaunches. */
    fun liftDitMapCap(shortMb: Double): String? {
        val ctx = appContext ?: return null
        return DeviceProbe.liftDitMapCap(ctx, launchedDitModel, shortMb, launchedDitBudget, launchedDitCeiling)
    }

    /** ⚠ Moved to [DitMemoryPlan.cappedDitBudget]; a launch key applies it through [DitMemoryPlan.keyBudget]. */
    internal fun cappedDitBudget(budget: String?, cap: String?): String? = DitMemoryPlan.cappedDitBudget(budget, cap)

    /** ⭐ The newest launch's per-op NPU times, when it runs with [OpTotals.PROFILE] (Diagnose's first render). */
    @Volatile
    internal var opTotals = OpTotals()
        private set

    private fun say(line: String) {
        Log.i(TAG, line)
        if (line.startsWith(EXEC_PREFIX)) opTotals = OpTotals()
        // ⚠ Before [output]: a step prints more of these than it holds, and they would push everything else out of a report.
        if (opTotals.take(line)) return
        engineNpuLine(line)?.let { kv ->
            engineNpu = engineNpu + kv
            val ctx = appContext
            if (kv.first == "hmx" && ctx != null && DeviceProbe.recordHmxSelfTest(ctx, kv.second)) hmxFailedThisLaunch = true
            // ⭐ GitHub #219 (fix c): learned now or long ago, a WRONG fp16 test means THIS launch computes on that HMX.
            if (fp16Wrong(kv, diagnosing)) fp16WrongThisLaunch = true
            // ⭐ dit/115: a failed int8 self-test is learned the same way ([DeviceProbe.hmxI8Bad]) and relaunches with HMX off.
            if (kv.first == "hmx8" && ctx != null && DeviceProbe.recordHmxI8SelfTest(ctx, kv.second)) hmxFailedThisLaunch = true
            if (i8Ignored(launchedI8Hmx, kv) && ctx != null &&
                DeviceProbe.recordHmxI8SelfTest(ctx, "HMX int8 self-test NOT RUN (the engine ran fp16 HMX: ${kv.second})")
            ) hmxFailedThisLaunch = true
        }
        RunFacts.backendLine(line)
        LoraRowRule.line(line)
        synchronized(output) {
            output.addFirst(line)
            while (output.size > 400) output.removeLast()
        }
        LastLines.add(line)
        // ⭐ A model loaded or released goes into the restart report ([CrashReport.backendEvent]).
        appContext?.let { CrashReport.backendEvent(it, line) }
    }
}
