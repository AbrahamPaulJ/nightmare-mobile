package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.StudioTextButton
import com.abrah.nightmare.ui.StudioButton
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.MeasureTextStyle

private val STEP_LABEL_SIZE = 34.sp
private val WORD_SIZE = 18.sp

/** ⭐ The run frame's big label: its [word] (the decode's, or a phase's: "writing the melody") in a smaller size after the count. */
internal fun stepLabelText(label: String, word: String?, scale: Float = 1f): AnnotatedString {
    if (word.isNullOrEmpty() || !label.endsWith(word)) return AnnotatedString(label)
    val head = label.removeSuffix(word).removeSuffix(" · ")
    return buildAnnotatedString {
        append(head)
        withStyle(SpanStyle(fontSize = WORD_SIZE * scale)) { append(if (head.isEmpty()) word else " · $word") }
    }
}

/**
 * ⚠ Pure: [label] at the widest its count gets, "3/8 · 33%" as "0/0 · 00%" and "250/1500 · …" as "0000/0000 · …", so the size and the
 * line break chosen from it hold for every step of a count: nothing jumps at 999 to 1000.
 */
internal fun widestLabel(label: String, word: String?, digit: String = "0"): String {
    val tail = word?.takeIf { it.isNotEmpty() && label.endsWith(it) }.orEmpty()
    val head = label.removeSuffix(tail)
    val count = Regex("""^(\d+)/(\d+)""").find(head) ?: return head.replace(Regex("""\d"""), digit) + tail
    val total = digit.repeat(count.groupValues[2].length)
    return "$total/$total" + head.substring(count.range.last + 1).replace(Regex("""\d+"""), digit + digit) + tail
}

/**
 * ⭐ [stepLabelText] on one line in the width it is given, both sizes shrunk together until it fits. The smaller word
 * alone was not enough: `28/28 · декодирование` is 266 dp, and a 320 dp frame leaves 249 to 257 beside the clock.
 * ⭐ The word stops at 11 dp on the screen: where it still does not fit, it goes under the count, whole ("Dont obscure text",
 * the user, 2026-12-26). ⚠ Decided on [widestLabel], never on the count of the moment.
 */
@Composable
private fun StepLabel(label: String, word: String?, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = STEP_LABEL_SIZE, fontWeight = FontWeight.SemiBold))
    // ⚠ The font's digits are not all as wide as its 0.
    val digit = remember(style, density, measurer) { ('0'..'9').maxByOrNull { measurer.measure("$it".repeat(8), style).size.width }.toString() }
    val widest = widestLabel(label, word, digit)
    BoxWithConstraints(modifier) {
        // ⚠ A little less than there is: two digits side by side are not exactly the sum of both.
        val room = constraints.maxWidth - with(density) { 3.dp.roundToPx() }
        val least = with(density) { 11.dp.toPx() / WORD_SIZE.toPx() }.coerceAtMost(1f)
        /** The largest scale at which [text] fits, or null when it does not at the smallest. */
        fun fit(size: androidx.compose.ui.unit.TextUnit, text: (Float) -> AnnotatedString): Float? {
            var s = 1f
            while (true) {
                if (measurer.measure(text(s), style.copy(fontSize = size * s), softWrap = false, maxLines = 1).size.width <= room) return s
                if (s <= least) return null
                s = (s - 0.04f).coerceAtLeast(least)
            }
        }
        val beside = remember(widest, word, room, density, style, measurer) { fit(STEP_LABEL_SIZE) { stepLabelText(widest, word, it) } }
        if (beside != null || word.isNullOrEmpty() || !label.endsWith(word) || label == word) {
            val scale = beside ?: least
            Text(
                stepLabelText(label, word, scale),
                style = style, fontSize = STEP_LABEL_SIZE * scale, color = Color.White,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        } else {
            fun count(of: String) = AnnotatedString(of.removeSuffix(word).removeSuffix(" · "))
            val (big, small) = remember(widest, word, room, density, style, measurer) {
                (fit(STEP_LABEL_SIZE) { count(widest) } ?: least) to (fit(WORD_SIZE) { AnnotatedString(word) } ?: least)
            }
            Column {
                Text(count(label), style = style, fontSize = STEP_LABEL_SIZE * big, color = Color.White, maxLines = 1, softWrap = false)
                Text(word, style = style, fontSize = WORD_SIZE * small, color = Color.White)
            }
        }
    }
}

/**
 * ⭐⭐ **The run, drawn where its picture will be** (the user's calls, 2026-10-10): a frame at the
 * render's aspect — the size of the output it is making — FILLED by the run: a header with the
 * node at work, a big [RunLogState.stepLabel], a ticking clock and a ring, then the log's lines
 * filling the rest and following the tail, over a slowly moving gradient so a long render reads
 * as alive rather than frozen.
 *
 * The Default view and Advanced show it in the OUTPUT page's picture slot while a run goes — the pages stay,
 * the run opens on that one ([NodeInspector]); no dialog on a tap there. Chat shows it in place of
 * its live card (`AgentScreen`), where a tap opens the whole log. One function, so the two cannot
 * drift (`docs/UI.md` §8).
 *
 * ⚠ Fitted INSIDE the space it is given: a 9:16 frame on a short screen is as tall as the room,
 * not as wide as the screen.
 */
@Composable
fun RunFrame(
    log: RunLogState,
    aspect: Float,
    modifier: Modifier = Modifier,
    /** ⭐ A tap opens the whole log — Chat's; the Default view's frame does nothing on a tap. */
    fullLogOnTap: Boolean = true,
    /**
     * ⭐ The sampler's picture forming ([OutputSlot.FORMING]): it fills the frame, scaled up from the engine's small
     * projection, and the run shrinks to a slim line under it. It was drawn nowhere: the frame covered it (1.6.404).
     */
    forming: androidx.compose.ui.graphics.ImageBitmap? = null,
    /** ⭐ [forming] is a finished picture being enlarged: a tap on it, not on the run's line, opens it. Null: it is still being made. */
    onPicture: (() -> Unit)? = null,
    /** ⭐ How far the run is: the bottom bar's number and the notice's ([RunStatus.share]), never a sum of its own. Null: nothing is counted yet. */
    fraction: Float? = null,
    /** ⭐ What works now ([LocalRunAtWork]); the Default view's frame says the node. */
    atWork: String? = log.now,
) {
    var full by remember { mutableStateOf(false) }
    val a = aspect.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.3f, 3f) ?: 1f
    // ⭐ Alive: the gradient drifts and the dot breathes; the clock ticks ten times a second.
    // ⚠⚠ Still under Robolectric: a golden waits for the screen to go idle, and an endless
    // animation never does — every golden with a run in progress sat until its timeout and
    // `verifyRoborazziDebug` ran 25 min instead of ~2 (2026-10-10).
    // ⚠⚠ Held as State and read in DRAW (`drawBehind`, `graphicsLayer`): reading `.value` here recomposed the
    // whole frame, log column included, on every display frame of a run.
    var drift: State<Float>? = null
    var pulse: State<Float>? = null
    // ⭐ Under a sheet nothing moves ([com.abrah.nightmare.ui.LocalCovered]); the gradient waits where it was and goes on from there.
    val moving = ANIMATED && !com.abrah.nightmare.ui.LocalCovered.current
    val held = remember { floatArrayOf(if (ANIMATED) 0f else 0.5f) }
    if (moving) {
        val motion = rememberInfiniteTransition(label = "run")
        val from = remember { StartOffset((held[0] * 6000).toInt(), StartOffsetType.FastForward) }
        drift = motion.animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Reverse, from), label = "drift")
        pulse = motion.animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    }
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    if (moving) LaunchedEffect(log.startedAtMs) {
        while (log.running) {
            now = android.os.SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(100)
        }
    }
    val c1 = MaterialTheme.colorScheme.primaryContainer
    val c2 = MaterialTheme.colorScheme.surfaceVariant
    val c3 = MaterialTheme.colorScheme.secondaryContainer
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val w = if (constraints.hasBoundedHeight) minOf(maxWidth, maxHeight * a) else maxWidth
        Box(
            Modifier
                .size(w, w / a)
                .testTag("run-frame")
                .clip(RoundedCornerShape(12.dp))
                .drawBehind {
                    val d = drift?.value?.also { held[0] = it } ?: held[0]
                    drawRect(
                        Brush.linearGradient(
                            listOf(c1, c2, c3),
                            start = Offset(0f, 1200f * d),
                            end = Offset(900f, 1200f * (1f - d)),
                        ),
                    )
                }
                .then(if (fullLogOnTap) Modifier.clickable { full = true } else Modifier),
        ) {
            if (forming != null) {
                androidx.compose.foundation.Image(
                    forming, contentDescription = stringResource(if (onPicture != null) R.string.inspector_cd_node_image else R.string.run_forming_cd),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().then(if (onPicture != null) Modifier.clickable(onClick = onPicture) else Modifier),
                )
                // ⚠ It takes the touches on it, or they went through to the picture.
                FormingLine(log, atWork, fraction, now, Modifier.align(Alignment.BottomCenter).then(if (onPicture != null) Modifier.pointerInput(Unit) {} else Modifier))
            } else Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).graphicsLayer { alpha = pulse?.value ?: 1f }.clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        atWork ?: stringResource(R.string.run_starting),
                        style = MeasureTextStyle, fontSize = 13.sp, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    // ⚠ Empty while nothing is counted, as the bar is then.
                    com.abrah.nightmare.ui.StudioCircularProgress(progress = { fraction ?: 0f }, modifier = Modifier.size(22.dp), strokeWidth = 3.dp, color = Color.White)
                }
                // ⚠ Review accessibility-and-small-screens-6: the label takes what the clock leaves, on one line. It went first,
                // unweighted, so '28/28 · декодирование' (or English at a large font) wrapped and left the clock no width.
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                    val word = if (log.decoding) stringResource(R.string.run_decoding)
                        else log.phase?.let { com.abrah.nightmare.phaseText(androidx.compose.ui.platform.LocalContext.current, it) }
                    StepLabel(
                        log.stepLabel(androidx.compose.ui.platform.LocalContext.current, fraction) ?: if (log.preparing) stringResource(R.string.run_preparing) else "…",
                        word, Modifier.weight(1f).padding(end = 4.dp),
                    )
                    if (log.running && log.startedAtMs > 0L) {
                        RunClock(now - log.startedAtMs, Color.White.copy(alpha = 0.8f))
                    }
                }
                // ⭐ A song being made can be heard before it is finished (live preview); nothing otherwise.
                com.abrah.nightmare.music.MusicPreviewRow(Modifier.padding(bottom = 8.dp))
                // ⭐ The log fills the rest, newest at the bottom, following the tail.
                val scroll = rememberScrollState()
                // ⚠ Not all of them: a long run's every line was composed here.
                val shown = log.lines.takeLast(MAX_LINES)
                LaunchedEffect(log.lines.size) { scroll.animateScrollTo(scroll.maxValue) }
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.Bottom),
                ) {
                    for ((i, l) in shown.withIndex()) {
                        val last = i == shown.lastIndex
                        Text(
                            "${l.id}  ${l.text}", style = MeasureTextStyle, fontSize = 11.sp,
                            color = when {
                                l.bad -> Color(0xFFFF8A80)
                                last -> Color.White
                                else -> Color.White.copy(alpha = 0.7f)
                            },
                        )
                    }
                }
            }
        }
    }
    if (full) {
        com.abrah.nightmare.ui.StudioDialog(
            ownScroll = true,
            onDismissRequest = { full = false },
            confirmButton = { StudioButton(onClick = { full = false }) { Text(stringResource(R.string.close)) } },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for (l in log.lines) {
                        Text(
                            "${l.id}  ${l.text}", style = MeasureTextStyle, fontSize = 11.sp,
                            color = if (l.bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
    }
}

/** The letters of [RunClock]. */
private val ClockLetters = MeasureTextStyle.copy(fontSize = 13.sp)

/** ⚠ The place of "59m59s" from the start: the clock grew from "9.9s" to "10.0s" to "1m04s", and what stood beside it moved. */
@Composable
internal fun clockWidth(): androidx.compose.ui.unit.Dp {
    val place = rememberTextMeasurer().measure("00m00s", ClockLetters, softWrap = false, maxLines = 1).size.width
    return with(LocalDensity.current) { place.toDp() }
}

/** ⭐ How long a run has gone, in [RunFrame] and in the bar ([RunBar]). */
@Composable
internal fun RunClock(ms: Long, color: Color) = Text(
    formatMs(ms), style = ClockLetters, color = color, maxLines = 1, softWrap = false,
    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.widthIn(min = clockWidth()),
)

/** ⭐ …which counts by itself, from [startedAtMs]: nothing around it is drawn again. ⚠ Still under Robolectric and under a sheet, as [RunFrame]. */
@Composable
internal fun RunClockFrom(startedAtMs: Long, color: Color) {
    var now by remember(startedAtMs) { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    if (ANIMATED && !com.abrah.nightmare.ui.LocalCovered.current) LaunchedEffect(startedAtMs) {
        while (true) {
            now = android.os.SystemClock.elapsedRealtime()
            // ⚠ Past a minute its text changes once a second ([formatMs]), so it draws no oftener.
            val ms = (now - startedAtMs).coerceAtLeast(0L)
            kotlinx.coroutines.delay(if (ms < 60_000) 100L else 1_000L - ms % 1_000L)
        }
    }
    RunClock((now - startedAtMs).coerceAtLeast(0L), color)
}

/** ⭐ The slim run line under a picture forming: the node at work, the step and the clock. ⚠ No bar: the page has one, at the bottom (Abraham, 2026-12-31). */
@Composable
private fun FormingLine(log: RunLogState, atWork: String?, fraction: Float?, now: Long, modifier: Modifier) {
    Column(modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            // ⭐ The count first, then the node at work: what does not fit is cut at the end, never the number.
            // ⚠ The Chat's words in the app's own letters: a model's name is long, and the fixed-width ones cut "Kandinsky 4x" off.
            val count = log.stepLabel(androidx.compose.ui.platform.LocalContext.current, fraction)
            Text(
                if (atWork == null || atWork == log.now) androidx.compose.ui.text.AnnotatedString(listOfNotNull(count, atWork).joinToString("  ").ifEmpty { stringResource(R.string.run_starting) })
                else androidx.compose.ui.text.buildAnnotatedString {
                    count?.let { append("$it ") }
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily = com.abrah.nightmare.ui.NoteTextStyle.fontFamily, fontSize = com.abrah.nightmare.ui.NoteTextStyle.fontSize))
                    append(atWork)
                },
                style = MeasureTextStyle, fontSize = 13.sp, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            if (log.running && log.startedAtMs > 0L) {
                Text(formatMs(now - log.startedAtMs), style = MeasureTextStyle, fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f))
            }
        }
    }
}

/** ⭐ How far what goes on is, for a run's frame. ⚠ Not a download's own share: that is no run. */
internal fun RunStatus?.share(): Float? = this?.takeIf { it.kind != RunStatus.Kind.BACKGROUND }?.fraction

/** ⭐ [share] for the frame on the output's page ([NodeResultPreview]). */
internal val LocalRunShare = androidx.compose.runtime.compositionLocalOf<Float?> { null }

/** ⭐⭐ The model at work and what it does, for the Chat's frame (Abraham, 2027-01-01: "each model running shud be made clear in chat mode"); null: the node, as on its page. */
internal val LocalRunAtWork = androidx.compose.runtime.compositionLocalOf<String?> { null }

/** ⭐ [LocalRunAtWork]'s words. Before the first node: the model being loaded, as the bar says it, without its percent. */
internal fun atWork(log: RunLogState?, status: RunStatus?): String? =
    log?.atWork ?: status?.takeIf { it.kind == RunStatus.Kind.LOADING }?.let { s -> s.percent?.let { s.text.removeSuffix(" · $it%") } ?: s.text }

/** ⭐ The id prefix of a picture forming (`HarnessViewModel.showLivePreview`), so a page can tell it from a result. */
internal const val LIVE_FRAME_PREFIX = "live_"

internal fun isLiveFrame(id: String?): Boolean = id?.startsWith(LIVE_FRAME_PREFIX) == true

/** ⭐ What the Output page's picture slot draws. */
internal enum class OutputSlot {
    /** The result, with its size and seed under it. */
    RESULT,
    /** The run frame with its log: nothing to show of the picture yet. */
    RUN_LOG,
    /** The picture forming, under a slim run line; no size (it is the projection's, not the render's). */
    FORMING,
}

internal fun outputSlot(running: Boolean, previewLive: Boolean): OutputSlot = when {
    !running -> OutputSlot.RESULT
    previewLive -> OutputSlot.FORMING
    else -> OutputSlot.RUN_LOG
}

/**
 * ⚠ False under Robolectric (JVM goldens), where an endless animation never lets a capture settle.
 * ⭐ EVERY endless frame loop reads this ([CanvasScreen]'s clip tick too), so no golden waits on one.
 * (The 2026-10-14 `AppNotIdle` wave was NOT a loop: state built up in one JVM; `build.gradle.kts`.)
 */
internal var ANIMATED: Boolean = android.os.Build.FINGERPRINT != "robolectric"
    @androidx.annotation.VisibleForTesting set

/**
 * ⭐ The aspect of what a run makes: the first node that has a size (a sampler's `width` /
 * `height`, defaults applied). 1 when nothing does.
 */
fun runAspect(graph: com.abrah.nightmare.Graph, types: Map<String, com.abrah.nightmare.NodeType>): Float =
    graph.nodes.firstNotNullOfOrNull { n ->
        val p = com.abrah.nightmare.applyDefaults(types[n.type]?.widgets.orEmpty(), n)
        val w = p["width"]?.toIntOrNull()
        val h = p["height"]?.toIntOrNull()
        if (w != null && h != null && w > 0 && h > 0) w.toFloat() / h else null
    } ?: 1f

/**
 * ⚠ Pure: [previews] with every live frame a run left behind replaced by what its node showed before ([prior], null =
 * nothing). Audit V3-4: a cancelled run skipped this, so the Output kept the blurry forming frame with Save, Share and
 * the star live. ⚠ Only a node STILL showing a live frame: a real picture that landed before the cancel stays.
 */
internal fun restoreLiveFrames(
    previews: Map<String, Pair<String, Float>>,
    prior: Map<String, Pair<String, Float>?>,
): Map<String, Pair<String, Float>> {
    val live = prior.filterKeys { isLiveFrame(previews[it]?.first) }
    return previews - live.keys + live.mapNotNull { (k, v) -> v?.let { k to it } }
}

/** ⭐ The lines the frame shows, the newest ones. The whole log is a tap away on the bar's status. */
internal const val MAX_LINES = 40
