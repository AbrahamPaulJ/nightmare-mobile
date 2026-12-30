package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.ui.iconHint
import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.R
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.ui.MeasureTextStyle

/** ⭐ A knob armed for a sweep, as the run bar shows it. */
data class ArmedSweep(
    val nodeId: String,
    val param: String,
    val count: Int,
    /** ⭐ The actual values, so the bar can show them rather than just a count. */
    val values: List<String> = emptyList(),
)

/** One finished node, as the run log shows it. */
data class RunLine(val id: String, val text: String, val bad: Boolean = false)

/**
 * ⭐ The canvas's seed, as the run bar shows it.
 *
 * ⚠ [value] null means "rolls a new one each Run", which is a state worth
 * naming rather than an absence — the row says "seed: random" for it. The whole
 * object is null only when the graph has no sampler, i.e. when there is no such
 * thing as its seed.
 *
 * ⚠ [lastRolled] is what a LOCK would pin. Without it the lock has nothing to
 * offer on a canvas that has not run yet, and the control must then be absent
 * rather than doing nothing.
 */
data class SeedState(
    val value: String?,
    val lastRolled: String? = null,
    /** ⭐ The sampler this seed belongs to — what the lock writes. */
    val nodeId: String = "",
    /**
     * ⭐ Its name on the row, or null when the graph has ONE sampler. ⚠ The node
     * id, not "seed 1 / seed 2": ids are what the canvas shows, and a chain can
     * have three (the user's call, 2026-09-17).
     */
    val label: String? = null,
    /**
     * ⭐ Which seed: the picture's (`seed`), or its Fix faces / hands pass's
     * ([com.abrah.nightmare.detail.Detailer.FIX_SEED], the user's call 2026-10-23: keep the picture, try another face).
     */
    val param: String = "seed",
) {
    val isFix: Boolean get() = param == com.abrah.nightmare.detail.Detailer.FIX_SEED
}

/**
 * ⭐⭐ What the canvas shows WHILE it renders.
 *
 * ⚠⚠ It exists because a Run was previously silent for its whole duration. The
 * only live signal was a progress bar a few dp wide drawn inside the node, and
 * on SDXL a single `sample` is **24 seconds** — long enough that a person with
 * no feedback concludes the button did nothing and presses it again. The node
 * bar is easy to miss even when you know where to look, and it says nothing at
 * all about the nodes that are not the sampler.
 *
 * ⚠ [startedAtMs] is `SystemClock.elapsedRealtime`, NOT wall clock: the
 * elapsed time must not jump when the clock is corrected or a timezone changes.
 * 0 means idle.
 *
 * ⚠ [totalMs] is set when the run finishes and [startedAtMs] returns to 0, so
 * the panel can keep showing what the last run cost instead of blanking the
 * moment it is over — the number a user most wants is the one they get after
 * they stop watching.
 */
data class RunLogState(
    val lines: List<RunLine> = emptyList(),
    /** The node executing right now, or null when nothing is. */
    val now: String? = null,
    /**
     * How far through [now] the backend says it is, as done-of-total.
     *
     * ⚠⚠ **NOT the user's step count, and it must not be shown as one.** The
     * backend's denominator counts pipeline PHASES:
     * `steps + (img2img ? 1 : 0) + 2` — the +2 being the CLIP encode and the
     * VAE decode — and for img2img it then subtracts the steps `denoise` skips.
     * So a 20-step txt2img reports `22`, and a 20-step img2img at denoise 0.65
     * reports `16`. Both were seen on the phone and both read as a bug in the
     * app, because a user compares the number against the one they typed.
     *
     * ⇒ Rendered as a PERCENTAGE. The fraction is exactly right whatever the
     * backend counts, where any attempt to recover "step 14 of 20" means
     * re-deriving `Pipeline.hpp`'s phase accounting in Kotlin — a guess that
     * silently rots the next time the backend adds a stage.
     */
    val step: Pair<Int, Int>? = null,
    /**
     * ⭐ The steps the node's sampler was asked for, when this is a run whose fraction IS its steps (GitHub #95). A DiT
     * text-to-image or video reports `step` of `steps + 1`, the +1 being the decode. Anything else (the QNN pipeline's
     * `steps + 2`, an img2img's trimmed count) stays a plain percentage, for the reason [step] gives.
     */
    val askedSteps: Int? = null,
    /**
     * ⭐ The phase [step] counts, when it is not the node's main work: "pose" while Motion transfer
     * reads the driving video (a large share of its run). Shown with its own count, never a %.
     */
    val phase: String? = null,
    val startedAtMs: Long = 0L,
    val totalMs: Long? = null,
    /**
     * ⭐⭐ How many pictures this run filed into Results, or 0.
     *
     * ⚠⚠ A sweep keeps EVERY run, and the canvas only shows the last one — so
     * without this the other seven are invisible and read as lost. The run log
     * already says what happened; this says where it went, and offers to take
     * you there. Asked for from the phone, 2026-09-11.
     */
    val keptCount: Int = 0,
    /** ⭐ Where the bar's clock starts ([RunProgress]): the run's start, then the start of the node after a stepped one. */
    val clockFromMs: Long = 0L,
    /** The model (or node type) [RunProgress] learns this node's split under; null for a node with no steps. */
    val progressKey: String? = null,
    /** The node's time from [clockFromMs] to its first step, once that step has come. */
    val prepMs: Long? = null,
    /** A DiT's count: the backend keeps its last slot for the decode in every mode (`PipelineDit.hpp`), an edit's too. */
    val lastIsDecode: Boolean = false,
    /** A node with steps has finished in this run: what runs after it (save, output) is the run's last part. */
    val stepsDone: Boolean = false,
    /**
     * ⭐ When this node's last step landed (`elapsedRealtime`), so its decode slot can fill by time (TG-019); 0 when it
     * has not, or the node keeps no slot for a decode.
     */
    val decodeFromMs: Long = 0L,
    /**
     * ⭐ How long this node's decode took when its count reached its end before the node did: a video's count goes to
     * total/total at its first frame (`PipelineDit.hpp` forwardVideoFrame), so at the node's end it is no longer
     * [decoding]. 0 when that has not happened.
     */
    val decodedMs: Long = 0L,
    /** ⭐ This node drew or measured something beside its picture first ([beside]), so its times are not the model's. */
    val besideSeen: Boolean = false,
) {
    val running: Boolean get() = startedAtMs > 0L

    /**
     * ⭐ The count is not the picture's: the person drawn once without the pose, and measured ([com.abrah.nightmare.OwnBody]). The label
     * says so with its own count; the bar stays in the preparing part, or it ran forward here and fell back when the picture began.
     */
    val beside: Boolean get() = phase == com.abrah.nightmare.OwnBody.DRAWING || phase == com.abrah.nightmare.OwnBody.MEASURING

    /** ⭐ What the node's own small bar draws of a count: nothing done yet while it is [beside] the picture. */
    fun nodeStep(step: Int, total: Int): Pair<Int, Int> = (if (beside) 0 else step) to total

    /** ⭐ The state after the count [step] of [total] lands at [clock] (`elapsedRealtime`) on the node called [name]. */
    fun counted(name: String, step: Int, total: Int, asked: Int?, clock: Long): RunLogState {
        if (beside) return copy(now = name, step = step to total, askedSteps = asked, decodeFromMs = 0L, decodedMs = 0L, besideSeen = true)
        // ⭐ TG-019: a DiT's last step landed, so its decode starts now and the bar's last slot fills by time from here.
        // A repeat of the same count keeps the first time; any other count is not the decode.
        val decodeFrom = when {
            !(lastIsDecode && step >= 1 && step == total - 1) -> 0L
            decodeFromMs > 0L && this.step == (step to total) -> decodeFromMs
            else -> clock
        }
        return copy(
            now = name, step = step to total, askedSteps = asked,
            prepMs = prepMs ?: if (step >= 1 && progressKey != null) clock - clockOrigin() else null,
            decodeFromMs = decodeFrom, decodedMs = decodedAfter(step, total, clock),
        )
    }

    /**
     * ⭐ [decodedMs] after the count [step] of [total] lands at [clock] (`elapsedRealtime`), this state being the one
     * before it: the count that ends a decode measures it from [decodeFromMs], a repeat of the end keeps it, any other
     * count clears it.
     */
    fun decodedAfter(step: Int, total: Int, clock: Long): Long = when {
        step < 1 || step != total -> 0L
        decodeFromMs > 0L -> clock - decodeFromMs
        else -> decodedMs
    }

    /** ⭐ The decode this node teaches [RunProgress] when it ends at [clock]: still decoding (an image), or [decodedMs]. */
    fun decodeMsAt(clock: Long): Long = if (decoding && decodeFromMs > 0L) clock - decodeFromMs else decodedMs

    /** The clock [fraction] measures from, in `elapsedRealtime`. */
    fun clockOrigin(): Long = if (clockFromMs > 0L) clockFromMs else startedAtMs

    /**
     * ⭐ Every step is done and the picture is being turned into pixels. Said in words: on a chip that decodes on the CPU it takes
     * minutes, and "8/8 · 88%" standing still was reported as a hang (GitHub #212).
     */
    val decoding: Boolean
        get() = lastIsDecode && phase == null && step != null && step.first > 0 && step.first == step.second - 1

    /** ⭐ [stepLabel], or the decode by its name ([decoding]): `8/8 · decoding`. */
    fun stepLabel(decodingWord: String): String? =
        if (decoding) askedSteps?.takeIf { it == step?.first }?.let { "$it/$it · $decodingWord" } ?: decodingWord else stepLabel

    /** ⭐ [stepLabel] in the app's language, the phase's word too ([com.abrah.nightmare.phaseText]). What the screens and the notice call. */
    fun stepLabel(ctx: android.content.Context): String? =
        copy(phase = phase?.let { com.abrah.nightmare.phaseText(ctx, it) }).stepLabel(ctx.getString(R.string.run_decoding))

    /** ⭐ Counting nothing yet: a sampler loading its model and reading its prompt. The label says "preparing". */
    val preparing: Boolean
        get() = running && progressKey != null && phase == null && (step == null || step.first <= 0)

    /**
     * ⭐⭐ The whole run's progress, the ONE number the run bar, the output page's ring and the shade all draw (item 88,
     * [RunProgress]). [elapsedMs] is since [startedAtMs].
     */
    fun fraction(elapsedMs: Long): Float {
        if (stepsDone && progressKey == null && step == null) return 1f
        val origin = if (clockFromMs > 0L) clockFromMs - startedAtMs else 0L
        val decodingFor = if (decoding && decodeFromMs > 0L) elapsedMs - (decodeFromMs - startedAtMs) else null
        return RunProgress.fraction(step.takeUnless { beside }, elapsedMs - origin, RunProgress.of(progressKey), decodingFor)
    }
    val idle: Boolean get() = !running && lines.isEmpty() && totalMs == null

    /**
     * ⭐⭐ [step] as people read it — a PERCENTAGE, for the reason [step] gives. The ONE label:
     * the run panel and Chat's live line both call it (Chat printed `21/22` for a 20-step run,
     * the user, 2026-10-10).
     */
    val stepLabel: String?
        get() = step?.takeIf { it.second > 0 && !preparing }?.let { (s, t) ->
            // ⭐ A phase counts real things (frames, a song's tokens), so it says how many: "12/49 · pose".
            // ⚠ The count comes FIRST, as in the decode's "28/28 · decoding": a line too narrow for all of it cuts the end,
            // and the end was the number ("writing the melody 250/...", the user, 2026-12-26).
            phase?.let { "$s/$t · $it" }
                ?: askedSteps?.takeIf { it + 1 == t && s <= it }?.let { "$s/$it · ${s * 100 / t}%" }
                ?: "${s * 100 / t}%"
        }
}

/** `1.2s` / `24.3s` / `1m04s` — short enough to sit in a status line. */
fun formatMs(ms: Long): String = when {
    ms < 1000 -> "${ms}ms"
    ms < 60_000 -> "%.1fs".format(ms / 1000.0)
    else -> "%dm%02ds".format(ms / 60_000, (ms % 60_000) / 1000)
}

/**
 * ⭐ The run's time: live while it runs, the total once it is over. The ONE clock: the log panel
 * and the folded Run bar both call it, so the two can never show different times.
 */
@Composable
internal fun rememberRunElapsed(state: RunLogState): Long {
    var nowMs by remember { mutableLongStateOf(0L) }
    val covered = com.abrah.nightmare.ui.LocalCovered.current
    LaunchedEffect(state.startedAtMs, covered) {
        while (state.running) {
            nowMs = android.os.SystemClock.elapsedRealtime()
            // ⭐ Under a sheet the clock stands; it is right again the moment the sheet goes.
            if (covered) break
            kotlinx.coroutines.delay(100)
        }
    }
    return when {
        state.running -> (nowMs - state.startedAtMs).coerceAtLeast(0)
        else -> state.totalMs ?: 0L
    }
}

/**
 * ⭐ What stands above the bar's row and is no status: the sweeps that are armed, the one going, a song to listen to, and where a sweep's
 * pictures went. ⚠ The run's own lines are one tap away on the status ([RunStatusLine]); they were a list here (`docs/LEGACY.md` §9).
 */
@Composable
internal fun RunRows(
    /** ⭐ How many pictures the sweep that ended put into Results ([RunLogState.keptCount]); 0 while anything runs. */
    keptCount: Int,
    /** ⭐ Open the Results tab — the destination of the "kept" row. */
    onResults: () -> Unit = {},
    /**
     * ⭐⭐ The knobs armed for a sweep, as `node param values` triples.
     *
     * ⚠⚠ Here, beside the seed, for exactly the reason the seed row is here: an
     * armed sweep changes what Run does, silently and indefinitely. A user who
     * armed `cfg` yesterday and comes back to "why does Run take twenty
     * minutes" has nothing to look at otherwise — the range lives in an
     * inspector field they have no reason to open.
     */
    armed: List<ArmedSweep> = emptyList(),
    onRelease: (ArmedSweep) -> Unit = {},
    /** ⭐ Which run of how many, while a sweep is going. Null when it is not. */
    batch: Pair<Int, Int>? = null,
    onCancelBatch: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current

    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // ⭐⭐ One chip per armed sweep, with a ✕ that releases it. ⚠ Its own
        // container, like the seed: it is a property of the CANVAS and it
        // survives closing the run log.
        if (armed.isNotEmpty()) {
            // ⚠⚠⚠ **ONE ROW PER SWEEP, and the text is WEIGHTED.**
            //
            // It was one Row holding a joined string plus one ✕ per sweep, and
            // the Text carried no `weight` — so the moment the label wrapped to
            // a second line it took the full width and pushed every ✕ outside
            // the row's bounds. The release button simply vanished. Reported
            // from the phone, 2026-09-10.
            //
            // ⚠ Per-row is also the honest shape: each ✕ now sits beside the
            // sweep it releases, where a row of identical ✕s after a merged
            // sentence could not say which was which.
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                for (a in armed) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (a.values.isEmpty()) {
                                stringResource(R.string.log_batching_knob, a.count, a.param.knobWord(context))
                            } else {
                                stringResource(
                                    R.string.log_batching_knob_values,
                                    a.count, a.param.knobWord(context), com.abrah.nightmare.BatchParams.joined(a.param, a.values),
                                )
                            },
                            style = MeasureTextStyle,
                            color = MaterialTheme.colorScheme.primary,
                            // ⚠ THE fix: the label may take every line it needs
                            // and the button keeps its own space regardless.
                            modifier = Modifier.weight(1f),
                        )
                        HintIconButton(
                            onClick = { onRelease(a) },
                            hint = stringResource(R.string.log_cd_release_knob_batch, a.param.knobWord(context)),
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
                // ⚠ The product, only when there is one to state.
                if (armed.size > 1) {
                    Text(
                        stringResource(R.string.log_total_runs, armed.fold(1) { n, a -> n * a.count }),
                        style = MeasureTextStyle,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // ⭐⭐ The live sweep, in a container of its OWN — above the run and
        // below the locked knobs.
        //
        // ⚠⚠ It used to sit above the whole panel, which put it above the seed
        // and the armed chips. That reads as a heading for them rather than as
        // a status for the run underneath. The order that means something is:
        // what is ARMED (a property of the canvas), then what is HAPPENING (this
        // sweep), then what the current render is doing. Asked for from the
        // phone, 2026-09-10.
        batch?.let { p ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.batch_progress, p.first, p.second),
                    style = MeasureTextStyle,
                    color = MaterialTheme.colorScheme.primary,
                )
                StudioTextButton(onClick = onCancelBatch) {
                    Text(stringResource(R.string.batch_stop), fontSize = 12.sp)
                }
            }
        }
        // ⭐ A song being made can be heard before it is finished (live preview); nothing otherwise.
        com.abrah.nightmare.music.MusicPreviewRow()
        // ⭐⭐ Where the pictures went — and a way to get there.
        //
        // ⚠⚠ A sweep keeps every run but the canvas shows only the LAST one,
        // so without this the other seven are invisible and read as lost. Shown
        // only once the run is over: mid-sweep the count is still climbing and
        // a moving number invites a tap onto a half-finished set.
        if (keptCount > 0) {
            Surface(
                onClick = onResults,
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        pluralStringResource(
                            R.plurals.kept_in_results, keptCount, keptCount,
                        ),
                        style = MeasureTextStyle,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Spacer(Modifier.weight(1f))
                    // ⚠ A chevron rather than a button label: the whole row is
                    // the target, which is what makes it easy to hit.
                    Text(
                        "›",
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}


/** How a finished node reads in the log. */
fun runLineOf(id: String, outcome: Outcome, ms: Long, detail: String, waits: Boolean = false): RunLine = RunLine(
    id = id,
    text = when (outcome) {
        // ⚠⚠ The DETAIL is shown, not dropped. It used to be kept only for a
        // failure, so a successful run said "ran 12ms" and a reused one said
        // "cached" — and neither carried the one fact that mattered when a
        // render came out wrong: the size the node actually produced.
        //
        // A whole session went into "switching model degrades the output" while
        // the run bar was reporting, truthfully and uselessly, that everything
        // ran. `frame ran 1.2s · 3024x4032` would have ended it in one glance.
        Outcome.RAN -> "ran ${formatMs(ms)}" + brief(detail)
        // ⚠ Especially here. "cached" alone hides WHAT was reused, and a
        // wrongly-reused value is exactly the failure that looks like a bad
        // model rather than a stale cache.
        Outcome.CACHED -> "cached" + brief(detail)
        Outcome.FAILED -> "failed: $detail"
        // ⭐ Waiting for the person ([com.abrah.nightmare.NeedsInput]): the sentence says what to do, and it is no fault, so not in red.
        Outcome.BLOCKED -> if (waits) detail else "blocked: $detail"
    },
    bad = outcome == Outcome.FAILED || outcome == Outcome.BLOCKED && !waits,
)

/**
 * The useful half of a node's detail, for a one-line run log.
 *
 * ⚠ Handles and image ids are dropped: they are content addresses, forty
 * characters wide, and say nothing a person can act on. What is kept is the
 * SHAPE — `1024x1024`, `20st cfg 7.5 dpm`, `seed 12345` — which is what a
 * reader is checking against what they expect.
 */
private fun brief(detail: String): String {
    if (detail.isBlank()) return ""
    val kept = detail.split(' ').filterNot {
        it.startsWith("img_") || it.startsWith("lat_") || it.startsWith("cond_")
    }.joinToString(" ").replace(Regex("\b(image|latent|cond)\b"), "").trim()
    return if (kept.isEmpty()) "" else "  ·  $kept"
}

/**
 * ⭐⭐ The seed with its lock, and where the model runs ([RunBarCards]): the bar's left side ([RunBar]). ONE line, never two.
 * ⭐ One seed: its chip. Two or more (several samplers, or a picture's and its Fix pass's): one summary and a list of the same chips
 * (the user's pick, 2026-10-12), so the bar never grows with the flow.
 */
@Composable
internal fun SeedChipRow(
    seeds: List<SeedState>,
    onToggleSeed: (SeedState) -> Unit,
    seedSweeps: List<ArmedSweep>,
    onReleaseSeedSweep: (ArmedSweep) -> Unit,
    cards: RunCards? = null,
    /** ⭐ A download's "↓ 64%", at the row's right end ([RunStatus.beside]). */
    download: String? = null,
    /** ⭐ The locks without their words, beside "Done in 26.5 s": the moment a seed is kept (the user's lock may not take a tap more there). */
    bare: Boolean = false,
    modifier: Modifier = Modifier,
) = androidx.compose.foundation.layout.BoxWithConstraints(modifier, propagateMinConstraints = true) {
    val card = cards?.takeIf { it.spec != null }
    // ⭐ The seed is what a person reads here: the card says less before a digit of it goes, and is cut itself before the seed is nearly gone.
    val words = card?.let { runCardWords(it) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    // ⚠ Kept: a download's share draws the row again at each percent.
    val wide: @Composable (String) -> androidx.compose.ui.unit.Dp = { t -> remember(t, density) { with(density) { measurer.measure(t, MeasureTextStyle, maxLines = 1).size.width.toDp() } + 1.dp } }
    val one = seeds.singleOrNull()
    val ofSeed = when {
        one == null -> if (seeds.isEmpty()) 0.dp else wide(stringResource(R.string.log_seeds_title)) + SEEDS_ICONS
        bare -> SEED_LOCK
        else -> wide(seedWords(one, seedSweeps.firstOrNull { it.nodeId == one.nodeId }?.takeIf { !one.isFix }).second) + SEED_LOCK
    }
    val room = maxWidth - CARD_GAP - (download?.let { wide(it) + 8.dp } ?: 0.dp)
    val said = words?.let { (long, short) -> if (wide(long) + RUN_CARD_AROUND + ofSeed <= room) long else short }.orEmpty()
    val cardMost = (room - minOf(ofSeed, wide(SEED_LEAST) + SEED_LOCK)).coerceAtLeast(48.dp)
    Row(verticalAlignment = Alignment.CenterVertically) {
    val chip: @Composable (SeedState, Modifier) -> Unit = { st, m ->
        SeedChip(st, seedSweeps.firstOrNull { it.nodeId == st.nodeId }?.takeIf { !st.isFix }, onToggleSeed, onReleaseSeedSweep, m, bare && seeds.size == 1)
    }
    // ⚠ Weighted, not fill: the chip is measured last, so a long seed is cut and never what stands beside it.
    Box(Modifier.weight(1f, fill = false).padding(end = if (card != null) CARD_GAP else 0.dp)) {
        if (seeds.size == 1) chip(seeds.single(), Modifier) else if (seeds.isNotEmpty()) SeedsSummary(seeds, seedSweeps, bare, chip)
    }
    card?.let { RunBarCards(it, said, Modifier.widthIn(max = cardMost)) }
    download?.let { DownloadShare(it) }
    }
}

/** Between the seed and the run card. */
private val CARD_GAP = 8.dp

/** Beside the word "Seeds": its lock, its arrow and their gaps. */
private val SEEDS_ICONS = 48.dp

/** ⚠ What is always left of a seed: its first and last digits. */
private const val SEED_LEAST = "13…168"

/** ⭐ What a seed's chip says, and the least of it: a locked seed is its number alone, the closed lock beside it says the rest. */
@Composable
private fun seedWords(st: SeedState, sweep: ArmedSweep?): Pair<String, String> {
    // ⚠⚠ A batch outranks both other states: "random" is wrong when four specific seeds are about to run, and a
    // lock cannot coexist with a sweep of the same knob.
    val said = when {
        sweep != null -> pluralStringResource(R.plurals.log_batching_seeds, sweep.count, sweep.count)
        st.isFix && st.value != null -> stringResource(R.string.log_fix_seed_locked, st.value)
        st.isFix -> stringResource(R.string.log_fix_seed_random)
        st.value != null -> stringResource(R.string.log_seed_locked, st.value)
        else -> stringResource(R.string.log_seed_random)
    }
    val text = st.label?.let { stringResource(R.string.log_labeled_status, it, said) } ?: said
    return text to if (sweep == null && st.label == null && st.value != null) st.value else text
}

/** ⭐ How far a download is, small, at the right end of the bar's left side; its name and its page are in Models. */
@Composable
internal fun DownloadShare(text: String, modifier: Modifier = Modifier) = Text(
    text, style = MeasureTextStyle, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(start = 8.dp),
)

/** ⭐ One seed: "seed: random", its number, or the batch it rolls through, and the one button that changes it. */
@Composable
private fun SeedChip(st: SeedState, sweep: ArmedSweep?, onToggleSeed: (SeedState) -> Unit, onRelease: (ArmedSweep) -> Unit, modifier: Modifier, bare: Boolean = false) {
    val (text, least) = seedWords(st, sweep)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val room = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth - SEED_LOCK).toPx() }
        val shown = if (measurer.measure(text, MeasureTextStyle, maxLines = 1).size.width > room) least else text
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!bare) Text(
                shown,
                style = MeasureTextStyle,
                color = if (st.value != null) MaterialTheme.studio.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                // ⭐ A number is cut in its middle: two seeds are told apart by their ends.
                maxLines = 1, overflow = if (shown == st.value) androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis else androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                // ⚠⚠ Weighted: measured first and unweighted, a long text gave the padlock beside it ZERO
                // width, so a locked seed showed no lock at all (phone screenshot, 2026-10-12).
                modifier = Modifier.weight(1f, fill = false),
            )
            // ⚠⚠ A ✕ while swept, the padlock otherwise: releasing a sweep and locking a seed are opposites.
            if (sweep != null) HintIconButton(onClick = { onRelease(sweep) }, hint = stringResource(R.string.log_cd_release_seed_sweep), modifier = Modifier.size(SEED_LOCK, 40.dp)) {
                Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            } else HintIconButton(
                onClick = { onToggleSeed(st) },
                hint = stringResource(if (st.value != null) R.string.cd_unlock_seed else R.string.cd_lock_seed),
                modifier = Modifier.size(SEED_LOCK, 40.dp),
            ) { SeedLockIcon(st.value != null, blinks = LocalSeedBlinks.current) }
        }
    }
}

/** The padlock's target beside a seed. */
private val SEED_LOCK = 32.dp

/** ⭐ The toast "the result stays the same" stands, and the closed seed locks blink with it ([com.abrah.nightmare.HarnessViewModel.runPressed]). */
internal val LocalSeedBlinks = androidx.compose.runtime.compositionLocalOf { false }

/** ⭐ [blinks]: only a closed one does, and with "Remove animations" none: it keeps its colour. */
@Composable
internal fun SeedLockIcon(locked: Boolean, blinks: Boolean = false) = Icon(
    if (locked) Icons.Filled.Lock else com.abrah.nightmare.ui.LockOpenIcon, contentDescription = null,
    tint = if (locked) MaterialTheme.studio.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.size(18.dp).then(if (locked && blinks && !com.abrah.nightmare.ui.animationsRemoved()) blinking() else Modifier),
)

@Composable
private fun blinking(): Modifier {
    val seen = androidx.compose.animation.core.rememberInfiniteTransition(label = "seed").animateFloat(
        1f, 0.15f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(250), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "seed",
    )
    return Modifier.graphicsLayer { alpha = seen.value }
}

/**
 * ⭐ Two or more seeds as ONE button: "Seeds", closed where any is locked; a tap lists every seed's own chip, lock and sweep release
 * included ([SeedState.label] names each), a hold says how many are locked.
 */
@Composable
private fun SeedsSummary(seeds: List<SeedState>, sweeps: List<ArmedSweep>, bare: Boolean, chip: @Composable (SeedState, Modifier) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val locked = seeds.count { it.value != null }
    val swept = sweeps.filter { s -> seeds.any { it.nodeId == s.nodeId } }.fold(1) { n, s -> n * s.count }
    val title = stringResource(R.string.log_seeds_title)
    val hint = com.abrah.nightmare.ui.rememberIconHint(stringResource(R.string.log_seeds_summary, locked, seeds.size - locked))
    Row(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(com.abrah.nightmare.ui.Radius.badge)).iconHint(hint).clickable { open = true },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!bare) Text(
            // ⭐ A batch of seeds is said here too: it is what Run is about to do.
            if (swept > 1) pluralStringResource(R.plurals.log_batching_seeds, swept, swept) else title,
            style = MeasureTextStyle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            color = if (locked > 0) MaterialTheme.studio.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SeedLockIcon(locked > 0, blinks = LocalSeedBlinks.current)
        Icon(
            com.abrah.nightmare.ui.ChevronDownIcon, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp),
        )
        com.abrah.nightmare.ui.IconHintBubble(hint)
    }
    if (open) com.abrah.nightmare.ui.StudioDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            com.abrah.nightmare.ui.StudioButton(onClick = { open = false }) { Text(stringResource(R.string.ok)) }
        },
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { seeds.forEach { chip(it, Modifier) } } },
    )
}
