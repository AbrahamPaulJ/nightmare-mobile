package com.abrah.nightmare

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

// A host op's failure, explained in words a person can act on (NPU space, over budget). Split out of
// Executor.kt along top-level declarations (1.6.352).

/**
 * ⭐ A second NPU context that found no room — said in words, with the way round it.
 *
 * ⚠⚠ One HTP process holds just under 4 GB of contexts (a 4.02 GB one failed on the S25,
 * npuforge `SDXL-SWAP-TEMPLATE.md`), so SDXL Swap's 2.7 GB UNet plus a ControlNet (QNN's
 * estimate 1.57 GB) always needs a SECOND DSP session. The S25 opens one; an HONOR SM8650 (8 Gen 3)
 * refused all three (`openSessionForPriority failed … rpc status 0x3ff`, then *"Failed to find
 * available PD for contextId 2 … context size estimate 1568580864"*), 2026-10-10. Whether every
 * 8 Gen 3 refuses is not known. IP-Adapter's head runs on the CPU and LoRA rides in the UNet, so
 * neither needs that space.
 */
internal fun npuSpaceRefused(
    body: String,
    log: Iterable<String>,
    died: Boolean = false,
    lift: (shortMb: Double) -> String? = { null },
    strike: () -> Int = { 1 },
    afterAbnormalEnd: () -> Boolean = { false },
    learn: () -> String? = { null },
): String? {
    // ⚠⚠ Only THIS render's lines (after its `Req Rcvd`, like [LoraPartial]): a map failure earlier in the same launch
    // lowered the budget again on a later death (GitHub #125, a SIGSEGV told "could not map").
    val lines = log.toList()
    val mine = lines.subList(lines.indexOfLast { it.contains("Req Rcvd") }.coerceAtLeast(0), lines.size)
    // ⭐ The learned cap was too small for one block (Saved #8083, GitHub #123: 1.25 GiB against Z-Image's 1.52 GB
    // prelude), so the run failed before mapping anything: lift it, and say so.
    if ("DiT generation failed" in body) {
        fatalShortfall(mine)?.let { m ->
            val need = m.groupValues[1].toDouble()
            val short = need - m.groupValues[2].toDouble()
            // ⚠ [lift] is null when the launch ran at its chip's own budget, not the learned cap (`DeviceProbe.liftFrom`,
            // the 2026-11-30 budget audit): a second Run would fail the same way, so nothing here says "Run again".
            if (short > 0) lift(short)?.let { cap ->
                val now = if (cap.isEmpty()) "its full budget" else "$cap GiB"
                return "the NPU budget this phone had learned was smaller than one block of this model " +
                    "(${"%.2f".format(java.util.Locale.ROOT, need / 1024)} GB). It now runs with $now: press Run again [${body.take(80)}]"
            }
        }
    }
    // ⭐ The DiT engine's form of the same wall: the DSP would not map more weights (the first 8 Gen 3
    // report, OnePlus SM8650, 2026-10-10 — `ggml-hex: HTP0 buffer mapping failed`).
    // ⚠⚠ GitHub #115: or the engine DIED of it (http -1, EOFException): a Fibo edit on an 8 Gen 3 failed twice at ~1 GB
    // and the budget was never lowered, because only the "DiT generation failed" body was matched.
    // ⭐ Engine `dit/105`: or the DSP's own map refused the batch (`dsp-rsp MMAP-FAILED`), which before it was an abort
    // the host never heard of: an 8 Gen 1 waited five minutes for a dead process (GitHub #104).
    if (("DiT generation failed" in body || died) && mine.any { "buffer mapping failed" in it || "fastrpc_mmap failed" in it || "dsp-rsp MMAP-FAILED" in it }) {
        // ⚠⚠ GitHub #125 (S24 Ultra, NitroFusion 2, once in 15+): every block's WEIGHTS mapped; what failed was the last
        // step's WORKING buffer (`ggml_gallocr_reserve_n_impl: failed to allocate HTP0 buffer of size 768937984`), and the
        // engine then died (SIGSEGV). A smaller weights budget does not shrink that buffer: say what it was, learn nothing.
        mine.firstNotNullOfOrNull { GALLOC_FAILED.find(it) }?.let { g ->
            val mb = g.groupValues[1].toLong() / (1 shl 20)
            // ⚠⚠ GitHub #148 (Zenfone 10, SM8550, an imported Anima): but the SAME failure every run is the phone's map
            // ceiling, not chance: five decodes at 512x512 failed at 1.75 GiB and passed at 1.25, and nothing here taught
            // it. Fewer mapped weights leave the DSP room for the buffer, so a second strike lowers the budget.
            if (strike() >= 2 && !afterAbnormalEnd()) learn()?.let {
                return "this phone's NPU could not find $mb MB of working memory for this step again. It now runs with a " +
                    "smaller budget ($it GiB), a little slower: press Run again [${body.take(80)}]"
            }
            return "this phone's NPU could not find $mb MB of working memory for this step, this time (the weights had " +
                "loaded). Press Run again; if it keeps happening at this size, use a smaller canvas [${body.take(80)}]"
        }
        // ⭐⭐ GitHub #154 on 1.6.369: four clean Klein 9B runs, a Cancel mid-run, and the NEXT run failed to map and
        // taught 2.11 GiB, which then failed a 43 MB map one run later. An engine killed mid-render (or crashed) leaves the
        // NPU in doubt for the launch after it, so its first map failure is not this phone's ceiling: the engine is
        // restarted ([BackendProcess.takeCleanRestart]) and the Run repeats once by itself, and nothing is learned.
        if (afterAbnormalEnd()) return busyAfterStop(body)
        // ⭐ Below v79 the phone learns its own ceiling (GitHub #97), so the next Run relaunches under it.
        learn()?.let { return "this phone's NPU could not map the model's weights. It now runs with a smaller budget ($it GiB), a little slower: press Run again [${body.take(80)}]" }
        return "this phone's NPU could not map the model's weights. Try a smaller canvas, and please " +
            "share this report (support below the 8 Elite is new) [${body.take(80)}]"
    }
    // ⭐ GitHub #184 (Galaxy S24, SM8650, 7.46 GB): the QNN Anima's second UNet half asked QNN for a ~2.95 GB context
    // beside the first, found no PD for it, and the run said only "[lowram] Failed init Anima unet_part2". The DiT
    // engine's Anima streams its weights, so it is the way round.
    if (Regex("""Failed init Anima (unet_part\d|\w+)""").containsMatchIn(body) && lines.any { "Failed to find available PD" in it }) {
        val gb = lines.firstNotNullOfOrNull { PD_ESTIMATE.find(it) }?.groupValues?.get(1)?.toLongOrNull()
            ?.let { " (it asked for %.1f GB)".format(java.util.Locale.ROOT, it / 1e9) }.orEmpty()
        return "this phone's NPU could not hold both halves of this Anima model at once$gb. Use an Anima DiT model " +
            "instead (Anima Turbo, or this checkpoint's .safetensors imported as an Anima DiT): it loads its weights a " +
            "part at a time [${body.take(80)}]"
    }
    val m = Regex("""Failed init QNN model: (\w+)""").find(body) ?: return null
    if (lines.none { "Failed to find available PD" in it }) return null
    val what = if (m.groupValues[1] == "controlnet") "the ControlNet" else m.groupValues[1]
    return "this phone's NPU had no room for $what beside the model, and would not open a second " +
        "space for it. Run without it (LoRA and IP-Adapter still work) [${body.take(80)}]"
}

/**
 * ⭐ A context whose graphs need fp16 on an NPU that has none, said as such. ⚠ GitHub #168 (an 8s Gen 4, SM8735, SD 1.5
 * Swap Inpaint + canny): `Request feature fp16 enable with value 1 unsupported`, then `ControlNet Create From Binary
 * failure` in 1 ms, and the app said "could not map it beside the UNet", so the person evicted things that were never the
 * cause. The ControlNet contexts are QAIRT 2.49 fp16 builds; the SM8735 and SM8635 have no fp16 (npuforge `OldChip`).
 */
internal fun fp16Refused(body: String, log: Iterable<String>): String? {
    val lines = log.toList()
    val mine = lines.subList(lines.indexOfLast { it.contains("Req Rcvd") }.coerceAtLeast(0), lines.size)
    if (mine.none { "fp16 enable with value 1 unsupported" in it }) return null
    val what = when {
        "ControlNet" in body || "controlnet" in body -> "the ControlNet"
        else -> "this part of the model"
    }
    return "this phone's NPU has no fp16 operations, and $what was built to need them, so it cannot load on this chip. " +
        "Run without it [${body.take(80)}]"
}

/** QNN's size for a context it found no PD for (GitHub #184: 2948582656). */
private val PD_ESTIMATE = Regex("""Failed to find available PD for contextId \d+ .*context size estimate (\d+)""")

/** ⭐ A map failure right after a stopped run: a picture's ([npuSpaceRefused]) and a clip's ([com.abrah.nightmare.npu.WanVideoNode]). */
internal fun busyAfterStop(body: String): String = "this phone's NPU could not map the model's weights right after the last run was " +
    "stopped, which can leave the NPU busy for a moment. The engine was restarted: press Run again [${body.take(80)}]"

/** ggml's graph allocator could not get the step's working (compute) buffer on the NPU. */
private val GALLOC_FAILED = Regex("""ggml_gallocr_reserve_n_impl: failed to allocate HTP0 buffer of size (\d+)""")

/**
 * The engine's `model manager cannot make enough memory available on HTP0: need X MB device / B MB budget, available … / A MB
 * budget`. ⚠⚠ Budget against BUDGET (GitHub #154): A is the cap less what is already resident, so a Klein 9B block on an
 * 8 Gen 3 that had learned 1.75 GiB asked 1,242.58 of 1,174 (618 MB held) while its DEVICE need, 1,150, looked like it fit,
 * and nothing was lifted. ⚠ "available 17592186044416.00 MB device" is SIZE_MAX, the engine's "unknown", not a wrap.
 */
private val NEED_OVER_BUDGET =
    Regex("""cannot make enough memory available on HTP0: need [\d.]+ MB device / ([\d.]+) MB budget, available [\d.]+ MB device / ([\d.]+) MB budget""")

/**
 * ⭐ The shortfall that ENDED the run, or null. ⚠⚠ GitHub #154 on 1.6.369: the streamed double blocks log "cannot make enough
 * memory available" lines the engine gets past (it evicts and goes on), so the run's FIRST such line (1,177.16 against
 * 1,177.16, nothing short) hid the fatal one (single_blocks.0, 23.94 MB short) and nothing was lifted. The fatal line is
 * the last `[ ERROR ]` before "failed during weight preparation"; when that is a map failure, it is not a shortfall at all.
 * An engine without that line: the last shortfall line.
 */
private fun fatalShortfall(mine: List<String>): MatchResult? {
    val prep = mine.indexOfLast { "failed during weight preparation" in it }
    if (prep < 0) return mine.lastOrNull { NEED_OVER_BUDGET.containsMatchIn(it) }?.let { NEED_OVER_BUDGET.find(it) }
    val last = mine.subList(0, prep).lastOrNull { "[ ERROR ]" in it } ?: return null
    return NEED_OVER_BUDGET.find(last)
}

/**
 * ⭐ Pure: the size to name when the engine refused this render for MEMORY ([fatalShortfall]; Abraham, 2026-12-29: offer every size, and
 * say it), or null for no such refusal. [most] is the area measured to work under the chip's full budget [full] (GiB): named only where the
 * run had that budget and asked for more, as the largest size of the same shape ([ModelCatalog.ditLargest]). A phone that maps less, or one that failed under [most], is told 1024x1024; at that size nothing is.
 */
internal fun sizeThatFits(w: Int, h: Int, most: Int, budget: String?, full: Double, log: Iterable<String>): Res? {
    val lines = log.toList()
    val short = fatalShortfall(lines.subList(lines.indexOfLast { it.contains("Req Rcvd") }.coerceAtLeast(0), lines.size)) ?: return null
    if (short.groupValues[1].toDouble() <= short.groupValues[2].toDouble()) return null
    val asked = w.toLong() * h
    if (asked > most && (budget?.toDoubleOrNull() ?: 0.0) >= full) return ModelCatalog.ditLargest(w, h, most)
    return Res(1024, 1024).takeIf { asked > 1024 * 1024 }
}

/**
 * ⚠ Carries the backend's own words. Its error bodies name the real problem.
 * ⭐ [message] is what a person reads; [toString], which leads the error report's stack, keeps the op, the status and the body as it came.
 */
class OpFailure(private val op: String, val code: Int, val body: String, tooLarge: () -> String? = { null }) :
    RuntimeException(opFailureMessage(op, code, body, tooLarge)) {
    override fun toString(): String = "OpFailure: $op failed http $code. ${body.ifBlank { "(empty body)" }}"
}

/** ⭐ The engine's own sentence stands alone; anything else keeps the op and the status in front of it. */
internal fun opFailureMessage(op: String, code: Int, body: String, tooLarge: () -> String? = { null }): String {
    var large: String? = null
    val why = explainOpFailure(code, body) { tooLarge().also { large = it } }
    return if (why == large || why == engineSays(body)) why.take(300) else "$op failed http $code. ${why.take(200)}"
}

/**
 * ⚠ Pure: the sentence inside the backend's error body, `{"error":{"message":"Server Err: ...","type":"server_error"}}` (main.cpp and
 * VideoEndpoint.hpp; one endpoint sends `{"error":"..."}`). Null when there is none: the caller then shows the body as it is.
 */
internal fun engineSays(body: String): String? {
    if (!body.trimStart().startsWith("{")) return null
    val error = runCatching { org.json.JSONObject(body).opt("error") }.getOrNull()
    val said = (error as? org.json.JSONObject)?.opt("message") as? String ?: error as? String ?: return null
    return said.trim().removePrefix("Server Err:").removePrefix("Invalid Arg:").trim().ifBlank { null }
}

/**
 * ⭐ A live engine that said nothing for the whole of its read timeout (30 minutes for a DiT, 2 for a QNN stage): it hangs. The run's
 * failure stops it too ([HarnessViewModel], `learnFromFailure`), or the next request would wait behind the stuck one.
 */
internal const val ENGINE_SILENT = "the engine did not answer any more, so the run was ended. Run it again; if it happens again, restart the phone"

/** ⚠ Pure but for the process: the call's read timed out and the engine is still there. */
internal fun engineSilent(code: Int, body: String): Boolean = code == -1 && body.startsWith("SocketTimeoutException") && BackendProcess.isRunning

/**
 * ⭐⭐⭐ **A backend that DIED, said as such** — rather than the exception the
 * socket happened to throw on the way down.
 *
 * ⚠⚠⚠ Reported 2026-09-22: a FLUX.2 Klein render with one LoRA failed as
 * `generate failed http -1 — EOFException: no message`, which is the truth and
 * tells a person nothing. `-1` is [Backend]'s code for "the call threw", and
 * when the process is also gone the call did not fail — **the backend did**,
 * and its own last `[ ERROR ]` line is very often precise
 * ([BackendProcess.failureReason], whose whole reason for existing was the same
 * kind of answer being invisible).
 *
 * ⚠⚠ **The socket's words are KEPT, not replaced.** `EOFException` (the
 * process vanished mid-response) and `SocketTimeoutException` (it is alive and
 * slow — `Backend.STAGE_TIMEOUT_MS`) are different failures, and a message that
 * threw the distinction away would cost the next diagnosis what this one cost.
 *
 * ⚠ Memory is *a* likely cause on a phone, never a certain one, so it is
 * offered as the first thing to try and not stated as the reason. When the
 * engine left a real error, that error leads.
 */
internal fun explainOpFailure(code: Int, raw: String, tooLarge: () -> String? = { null }): String {
    // ⚠ Never blank: an answer without a word would leave the person an error with nothing after the colon.
    val body = engineSays(raw) ?: raw.ifBlank { "The image engine gave no reason" }
    fp16Refused(body, BackendProcess.newestLaunch())?.let { return it }
    if (BackendProcess.launchedGpuSteps) GpuSteps.said(BackendProcess.newestLaunch())?.let { return it }
    // ⚠ Before [npuSpaceRefused]: a decode that could not map must not lower the whole model's budget.
    if (BackendProcess.launchedNpuDecode) BackendProcess.npuDecodeFailed(died = code == -1)?.let { return it }
    npuSpaceRefused(
        body, BackendProcess.newestLaunch(), died = code == -1, lift = BackendProcess::liftDitMapCap,
        learn = BackendProcess::learnDitMapLimit, strike = BackendProcess::workingBufferStrike,
        afterAbnormalEnd = BackendProcess::restartCleanInstead,
    )?.let { return it }
    if ("DiT generation failed" in body || code == -1) gpuMemoryRefused(BackendProcess.newestLaunch())?.let { return "$it [${body.take(80)}]" }
    // ⚠ After [npuSpaceRefused]: a budget this phone had learned too low is lifted first, and only what no budget of its chip holds is the size.
    if ("DiT generation failed" in body) tooLarge()?.let { return it }
    if (code != -1) return body
    // ⚠⚠ A backend that just died is still "running" for a few ms after its
    // socket closed ([BackendProcess.awaitExit]); deciding at that instant is
    // what showed users the bare EOFException. A live, slow one costs 1.5 s.
    // ⚠ Waited for whether or not it still counts as running: one the app stopped does not, and its exit comes later.
    if (!BackendProcess.awaitExit(1_500) && BackendProcess.isRunning) return if (engineSilent(code, body)) "$ENGINE_SILENT [$body]" else body
    // ⭐ An assert is not memory: no "close other apps" after it.
    BackendProcess.assertReason()?.let { return "the backend stopped: $it [$body]" }
    // ⭐ Nor is SIGILL, and it leads over the log's last `[ ERROR ]` line: on an S21 FE that was a harmless
    // "Hexagon arch v68 is under supported range" warning, and the report blamed it (Saved #8372, 2026-11-22).
    BackendProcess.lastExit?.takeIf { it.code == 132 && !it.byApp }?.let { return "the backend stopped: ${BackendProcess.describeExit(it.code)} [$body]" }
    // ⚠ No `[ ERROR ]` line is the lmkd signature — then the exit signal is the
    // only evidence there is, and it is named rather than dropped.
    val why = BackendProcess.failureReason() ?: BackendProcess.exitMeaning()
    return "the backend stopped" + (why?.let { ": $it" } ?: "") +
        ". If it keeps happening, close other apps or try a smaller canvas [$body]"
}

/**
 * ⚠ Pure: why the graphics chip's driver refused this render a buffer (`…opencl_buffer_type_alloc_buffer: failed to allocate 1152.00 MiB (err=-61)`),
 * or null. -61 is one buffer over the chip's own limit, whatever is free (919 MB on a Snapdragon 888): closing apps does not help there.
 */
internal fun gpuMemoryRefused(log: List<String>): String? =
    log.drop(log.indexOfLast { "Req Rcvd" in it }.coerceAtLeast(0)).firstNotNullOfOrNull { GPU_REFUSED.find(it) }?.let {
        when (it.groupValues[1].toInt()) {
            -61 -> "This size needs a larger piece of memory than this phone's graphics chip allows. Lower the size, then run again"
            -4, -5, -6 -> "The phone ran out of memory. Lower the size or close other apps, then run again"
            else -> null
        }
    }

private val GPU_REFUSED = Regex("""opencl\S*: failed to allocate [\d.]+ MiB \(err=(-\d+)\)""")
