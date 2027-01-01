package com.abrah.nightmare.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.Space
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.studio
import kotlinx.coroutines.launch

/** ⭐ Over and under Run, the same upright and the same sideways; the phone's own safe edge comes under that ([com.abrah.nightmare.ui.bottomSafeUnder]). */
private val BAR_AIR = 8.dp
private val BAR_AIR_SIDEWAYS = 4.dp

/** Run's own height ([com.abrah.nightmare.ui.StudioButton], `main`). */
private val RUN_HEIGHT = 40.dp

/** Run upright, beside what a run says of itself. */
private val RUN_WIDTH = 104.dp

/** ⚠ …and beside the seed, where it takes all that is left (the user, 2026-12-19: a wide Run): with less than this, the mode's card goes to a line above. */
private val RUN_LEAST = 88.dp

/** ⭐ …and sideways, where the whole rest of the row would be a button as long as the phone. */
private val RUN_WIDTH_SIDEWAYS = 180.dp

/** ⚠ The width from which + Node, the zoom and its locks fit the row, beside a locked seed and a model's mode. */
private const val WIDE_ROW_DP = 700

/**
 * ⭐⭐⭐ **The flat bar at the screen's bottom edge, in all three views, upright and sideways** (the user, 2026-12-30: "rework the style
 * and the info displayed so we can make bottom bar shorter"): the seed with its lock, where the model runs, Run. Its colour runs on
 * under the navigation bar. ⚠ The phone's NPU is on the Device page; it replaced a floating card of 144dp with a fold strip
 * (`docs/LEGACY.md` §9). ⭐ Its first button chooses what more it shows ([BarShows]).
 *
 * ⚠ Nothing in the row is cut: what does not fit beside Run stands on a line above it, whole ([movedUp]).
 *
 * ⭐ In the Advanced view + Node, the zoom and the two locks stand on the canvas just above it: at 384dp they do not fit the row.
 */
@Composable
internal fun RunBar(
    state: CanvasState,
    busy: Boolean,
    onRun: () -> Unit,
    /** ⚠ The SAME callback the top bar uses, so the run log's "in Results" row
     *  and the Results button cannot land anywhere different. */
    onResults: () -> Unit = {},
    onCancelRun: (() -> Unit)? = null,
    onBatch: () -> Unit,
    /** ⭐ Which run of how many, while a sweep is going. Null when it is not. */
    batchProgress: Pair<Int, Int>? = null,
    /** ⭐ …until a time is over ([com.abrah.nightmare.TimedRun]). */
    timedNow: com.abrah.nightmare.TimedRun.Now? = null,
    onCancelBatch: () -> Unit = {},
    armedSweeps: List<ArmedSweep> = emptyList(),
    onReleaseSweep: (ArmedSweep) -> Unit = {},
    onAdd: () -> Unit,
    onBack: () -> Unit,
    onToggleZoomLock: () -> Unit,
    onTogglePanLock: () -> Unit,
    onSelectAll: () -> Unit,
    onDeleteSelected: () -> Unit,
    onClearSelection: () -> Unit,
    /** ⭐⭐ Duplicate the selection — [CanvasState.cloneSelected]. */
    onCloneSelected: () -> Unit = {},
    runError: String? = null,
    onDismissRunError: () -> Unit = {},
    onDismissMessage: () -> Unit = {},
    /** ⭐ [RunLogState.keptCount], 0 while anything runs. */
    keptCount: Int = 0,
    /** ⭐⭐ What goes on, in the seed's place ([RunStatusLine]). ⚠ A download alone leaves the seed there and shows small beside it: it takes minutes, and the seed's lock would be gone for as long. */
    status: RunStatus? = null,
    /** ⭐ When the run that goes on began ([RunLogState.startedAtMs]): its clock beside [status]. 0 = none goes. */
    startedAtMs: Long = 0L,
    /** ⚠ [status] is the other side's ([RunElsewhere]): its log is not this flow's, so a tap opens none. */
    others: Boolean = false,
    onCloseStatus: () -> Unit = {},
    /** This flow's failed run's own log (`HarnessViewModel.lastFailedLog`). */
    failedLog: suspend () -> String? = { null },
    /**
     * ⚠ Computed by the caller, which is the only scope with the run status and
     * an editor. This composable draws the bar; it does not know how a seed is
     * found or written.
     */
    seeds: List<SeedState> = emptyList(),
    onToggleSeed: (SeedState) -> Unit = {},
    /** ⭐ Backend relaunches this graph will cost. 0 on a single-checkpoint one. */
    plannedLoads: Int = 0,
    /** ⚠ False in the Default view and the Chat: no + Node, no zoom or pan locks — there is no graph on screen. */
    graphControls: Boolean = true,
    /** ⭐ Where the model runs, right of the seed ([RunBarCards]). */
    cards: RunCards? = null,
    /** ⭐ RAM and temperatures, and the button that chooses them ([BarShows]). Null (a test's bar) draws neither. */
    shows: BarShows? = null,
    modifier: Modifier = Modifier,
) {
    val sideways = com.abrah.nightmare.ui.shortWindow()
    val inRow = sideways && LocalConfiguration.current.screenWidthDp >= WIDE_ROW_DP
    // ⭐⭐ While nodes are being selected the row is theirs. ⚠ Keyed on the MODE, not on `selection.isNotEmpty()`: an ordinary tap used to
    // select, so the bar vanished on every tap; and un-toggling the last node put Run back while taps were still toggling.
    val graph = graphControls && !state.multiSelect
    val told = status?.takeIf { (busy && it.kind != RunStatus.Kind.BACKGROUND) || it.kind == RunStatus.Kind.FAILED || it.kind == RunStatus.Kind.FINISHED }
    val download = status?.takeIf { told == null && it.kind == RunStatus.Kind.BACKGROUND }?.let { s -> s.percent?.let { "↓ $it%" } }
    val add: @Composable () -> Unit = { AddNodeButton(onAdd) }
    val zoom: @Composable () -> Unit = { ZoomAndLocks(state, onToggleZoomLock, onTogglePanLock) }
    Column(modifier.fillMaxWidth()) {
        if (graph && !inRow) Row(
            Modifier.fillMaxWidth().padding(horizontal = com.abrah.nightmare.ui.SCREEN_GUTTER).padding(bottom = Space.s),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            add()
            Surface(
                shape = RoundedCornerShape(Radius.button), color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), content = zoom,
            )
        }
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
            val air = if (sideways) BAR_AIR_SIDEWAYS else BAR_AIR
            // ⚠ The safe edge INSIDE the colour: the row keeps clear of the system's strip, the bar does not float.
            // ⭐ A hairline on its top edge: the page above it is nearly the same colour.
            val line = MaterialTheme.colorScheme.outlineVariant
            // ⭐ …which a run fills, 3dp high.
            val track = MaterialTheme.colorScheme.secondaryContainer
            val fill = MaterialTheme.studio.accentText
            val going = told?.fraction.takeIf { !state.multiSelect }
            Column(Modifier.fillMaxWidth().drawBehind {
                if (going == null) return@drawBehind drawRect(line, size = Size(size.width, 1.dp.toPx()))
                val high = 3.dp.toPx()
                drawRect(track, size = Size(size.width, high))
                drawRect(fill, size = Size(size.width * going, high))
            }.windowInsetsPadding(com.abrah.nightmare.ui.bottomSafeUnder(air)).padding(horizontal = com.abrah.nightmare.ui.PANEL_PAD)) {
                // ⚠ Run failures first: they are the ones a user is waiting on. ⚠ Both through [ErrorNotice] (`docs/UI.md` §8.5), and
                // they stay until closed: a message that vanishes teaches nothing.
                // ⭐ Its share only where the row below has none for it: a failed run's Log and share say the same (Abraham, 2026-12-31).
                val shared = told?.kind == RunStatus.Kind.FAILED && !state.multiSelect && com.abrah.nightmare.ui.LocalErrorReport.current != null
                // ⭐ One at a time, the newest ([com.abrah.nightmare.HarnessViewModel.failed]); the one it stands before is there again once it is closed.
                if (com.abrah.nightmare.ui.LocalFailure.current?.now != null) com.abrah.nightmare.ui.FailureNotice(Modifier.gapAbove())
                else {
                    runError?.let { Box(Modifier.gapAbove()) { com.abrah.nightmare.ui.ErrorNotice(it, reportable = !shared, onClose = onDismissRunError) } }
                    state.message?.let { Box(Modifier.gapAbove()) { com.abrah.nightmare.ui.ErrorNotice(it, onClose = onDismissMessage) } }
                }
                RunRows(
                    keptCount = keptCount,
                    onResults = onResults,
                    // ⚠ A seed's sweep is on its own seed; one whose node has no seed here is listed with the others, or it would run with
                    // nothing on screen to release it (GitHub #34's screenshot: "batch 1 of 2").
                    armed = armedSweeps.filter { a -> a.param != "seed" || seeds.none { it.nodeId == a.nodeId } },
                    onRelease = onReleaseSweep,
                    batch = batchProgress,
                    timed = timedNow,
                    start = if (shows != null) CHOOSE_WIDTH + Space.s else 0.dp,
                    onCancelBatch = onCancelBatch,
                    modifier = Modifier.gapAbove(),
                )
                // ⭐⭐⭐ **What the relaunches will cost, BEFORE the button is pressed** (`docs/ARCHITECTURE.md` §4: no refusal and no silent
                // reorder, which only works if the cost is visible while they can still change the graph). ⚠ Hidden at zero.
                if (plannedLoads > 0 && !busy) Text(
                    // ⚠ ~3.5 s, the middle of the measured 2.3–5 s.
                    "$plannedLoads model load${if (plannedLoads == 1) "" else "s"} this run " +
                        "(about ${plannedLoads * 7 / 2} s of loading)",
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.gapAbove(),
                )
                val rowHigh = RUN_HEIGHT + air * 2
                if (state.multiSelect) {
                    Row(Modifier.fillMaxWidth().heightIn(min = rowHigh), verticalAlignment = Alignment.CenterVertically) {
                        SelectionBar(
                            count = state.selection.size,
                            total = state.workflow.graph.nodes.size,
                            onSelectAll = onSelectAll,
                            onClone = onCloneSelected,
                            onDelete = onDeleteSelected,
                            onDone = onClearSelection,
                        )
                    }
                    return@Column
                }
                shows?.let { BarReadout(it) }
                val seedSweeps = armedSweeps.filter { it.param == "seed" }
                val door = told?.takeIf { !others }?.let { rememberLogDoor(it, runError, failedLog) }
                // ⚠ The bar's windows are held here: what opens them changes its line, or goes with "Done", while they are open.
                var choosing by remember { mutableStateOf(false) }
                var listing by remember { mutableStateOf(false) }
                if (choosing && shows != null) BarShowsDialog(shows) { choosing = false }
                if (listing && seeds.size > 1) SeedsDialog(seeds, onToggleSeed, seedSweeps, onReleaseSweep) { listing = false }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    // ⚠ Kept: a download's share draws the row again at each percent.
                    val wide: @Composable (String, androidx.compose.ui.text.TextStyle) -> androidx.compose.ui.unit.Dp = { t, style ->
                        remember(t, style, density) { with(density) { measurer.measure(t, style, maxLines = 1, softWrap = false).size.width.toDp() } + 1.dp }
                    }
                    val small: @Composable (String) -> androidx.compose.ui.unit.Dp = { wide(it, MeasureTextStyle) }
                    val label = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
                    val finishing = busy && onCancelRun != null && com.abrah.nightmare.FinishNow.shown
                    val runWide = maxOf(
                        if (sideways) RUN_WIDTH_SIDEWAYS else if (told != null) RUN_WIDTH else RUN_LEAST,
                        wide(stringResource(if (!busy) R.string.run else if (onCancelRun != null) R.string.cancel_run else R.string.running), label) + RUN_AROUND +
                            if (finishing) wide(stringResource(R.string.finish_now), label) + RUN_AROUND + Space.s else 0.dp,
                    )
                    // Sideways the graph's own buttons stand in the row too.
                    val graphWide = if (graph && inRow) wide(stringResource(R.string.add_node), label) + 30.dp + small(zoomLabel(state.viewport.scale)) + 96.dp + Space.s * 2 else 0.dp
                    // ⚠ The mode not while it works: it cannot be changed then, and Cancel may have Finish now beside it.
                    val card = cards?.takeIf { told == null && !busy && it.spec != null }
                    val words = card?.let { runCardWords(it) }
                    val downloading = if (told != null) told.beside else download
                    val lockOnly = told != null && !busy && seeds.isNotEmpty()
                    val seedWide = when {
                        told == null -> seedRoom(seeds, seedSweeps, bare = false, small)
                        lockOnly -> seedRoom(seeds, seedSweeps, bare = true, small)
                        else -> 0.dp
                    }
                    val widths = buildMap {
                        downloading?.let { put(BarPart.DOWNLOAD, small(it)) }
                        words?.let { put(BarPart.CARD, small(it.second) + RUN_CARD_AROUND) }
                        if (told?.isOver == true && door != null) put(BarPart.LOG, wide(stringResource(R.string.run_bar_log), LogLetters) + LOG_AROUND)
                        if (shows != null) put(BarPart.CHOOSE, CHOOSE_WIDTH)
                    }
                    /** What the parts [here], the seed or its lock, and Run leave of the row. */
                    fun left(here: Collection<BarPart>, seed: androidx.compose.ui.unit.Dp = seedWide): androidx.compose.ui.unit.Dp {
                        var used = runWide + graphWide
                        for (p in here) used += widths.getValue(p) + Space.s
                        if (seed > 0.dp) used += seed + Space.s
                        return maxWidth - used
                    }
                    val line = told?.let { statusStyle(it) }
                    // ⭐ The whole run through, loading and decoding too (TG-098).
                    val began = startedAtMs.takeIf { it > 0L && busy && told?.isOver == false }
                    val clock = if (began != null) clockWidth() + Space.s else 0.dp
                    fun saidIn(room: androidx.compose.ui.unit.Dp) = told != null && with(density) { (room - clock).roundToPx() }.let { px ->
                        px > 0 && told.said().any { statusFits(measurer, it, line!!, px) }
                    }
                    // ⚠ While it works what went up stays up: the words change every second, and the bar would jump with them.
                    val stuck = remember(busy, told == null, maxWidth, density) { StuckUp() }
                    val up = movedUp(BarPart.entries.filter { it in widths }) { here -> if (told != null) saidIn(left(here) - Space.s) else left(here) >= 0.dp } +
                        stuck.parts.filter { it in widths }
                    val here = widths.keys - up
                    // ⚠ The last way out: large letters and two buttons beside them.
                    val saidAbove = told != null && (stuck.said || !saidIn(left(here) - Space.s))
                    if (busy && told != null) { stuck.parts += up; stuck.said = saidAbove }
                    val cardSaid = words?.let { (long, short) -> if (BarPart.CARD in up || left(here) + widths.getValue(BarPart.CARD) >= small(long) + RUN_CARD_AROUND) long else short }
                    // ⚠ …and what the long words take is no longer the seed's.
                    val seedMost = left(here, 0.dp) - Space.s - if (BarPart.CARD in here && words != null && cardSaid == words.first) small(words.first) - small(words.second) else 0.dp
                    val part: @Composable (BarPart) -> Unit = { p ->
                        when (p) {
                            BarPart.DOWNLOAD -> downloading?.let { DownloadShare(it) }
                            BarPart.CARD -> card?.let { RunBarCards(it, cardSaid.orEmpty()) }
                            BarPart.LOG -> door?.let { LogAndShare(it) }
                            BarPart.CHOOSE -> ChooseButton { choosing = true }
                        }
                    }
                    Column {
                        if (saidAbove) RunStatusLine(told!!, line!!, began, door, onCloseStatus, Modifier.gapAbove().fillMaxWidth())
                        if (up.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(
                            Modifier.gapAbove().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) { for (p in BarPart.entries.reversed()) if (p in up) part(p) }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = rowHigh),
                            horizontalArrangement = Arrangement.spacedBy(Space.s),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (BarPart.CHOOSE in here) part(BarPart.CHOOSE)
                            if (graph && inRow) add()
                            if (told != null) {
                                if (saidAbove) Spacer(Modifier.weight(1f)) else RunStatusLine(told, line!!, began, door, onCloseStatus, Modifier.weight(1f))
                                if (BarPart.DOWNLOAD in here) part(BarPart.DOWNLOAD)
                                if (lockOnly) SeedChipRow(seeds, onToggleSeed, seedSweeps, onReleaseSweep, onList = { listing = true }, bare = true)
                                if (BarPart.LOG in here) part(BarPart.LOG)
                            } else {
                                // ⚠ Never wider than what the others leave: Run is measured last.
                                if (seeds.isNotEmpty()) SeedChipRow(seeds, onToggleSeed, seedSweeps, onReleaseSweep, onList = { listing = true }, modifier = Modifier.widthIn(max = seedMost.coerceAtLeast(SEED_LEAST)))
                                if (BarPart.CARD in here) part(BarPart.CARD)
                                if (BarPart.DOWNLOAD in here) part(BarPart.DOWNLOAD)
                                // ⭐ Run stands at the right, where the thumb is; with nothing beside it (the Chat, a flow with no seed) it takes the row.
                                if (sideways && (seeds.isNotEmpty() || widths.keys.any { it != BarPart.CHOOSE })) Spacer(Modifier.weight(1f))
                            }
                            if (graph && inRow) zoom()
                            // ⭐⭐ Run BECOMES Cancel while a render is in flight. ⚠⚠ Completed nodes keep their outputs, so Cancel is cheap to press:
                            // Run again resumes from the cache.
                            val own = told != null || sideways && (seeds.isNotEmpty() || widths.keys.any { it != BarPart.CHOOSE })
                            RunButton(
                                busy = busy, onRun = onRun, onCancelRun = onCancelRun,
                                modifier = if (own) Modifier.widthIn(min = if (sideways) RUN_WIDTH_SIDEWAYS else RUN_WIDTH) else Modifier.weight(1f),
                                wraps = own,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** ⭐ What stands beside Run, in the order in which it goes to the line above where the row has no room for it; the seed, or what goes on, stays. */
internal enum class BarPart { DOWNLOAD, CARD, LOG, CHOOSE }

/** ⭐ The fewest of [parts], from the first on, without which the rest fits. All of them where nothing does. */
internal fun <T> movedUp(parts: List<T>, fits: (List<T>) -> Boolean): Set<T> =
    parts.take((0..parts.size).firstOrNull { fits(parts.drop(it)) } ?: parts.size).toSet()

/** What has gone to a line above while this run goes ([RunBar]). ⚠ No state: it is written while the bar is laid out, for the next time. */
private class StuckUp { var parts = emptySet<BarPart>(); var said = false }

/** ⚠ A seed's lock and two digits, where even that has no room. */
private val SEED_LEAST = 48.dp

/** Run's own sides ([RunButton]). */
private val RUN_AROUND = 26.dp

/** ⭐ Its run is over: [RunStatus] stays until the person goes on ([com.abrah.nightmare.HarnessViewModel.closeRunStatus]). */
internal val RunStatus.isOver: Boolean get() = kind == RunStatus.Kind.FAILED || kind == RunStatus.Kind.FINISHED

/** ⭐ The end is said in smaller letters: the log and Run stand beside it. */
@Composable
private fun statusStyle(status: RunStatus) = MaterialTheme.typography.labelLarge.let { if (status.isOver) it.copy(fontSize = 13.sp, lineHeight = 16.sp) else it }

/** A number and its unit stay on one line. */
private fun unitsKept(text: String) = text.replace(Regex("(?<=\\d) (?=\\p{L}{1,3}\\b)"), "\u00A0")

/** [text] stands on two lines of [width] pixels, no word of it broken. */
private fun statusFits(measurer: androidx.compose.ui.text.TextMeasurer, text: String, style: androidx.compose.ui.text.TextStyle, width: Int): Boolean {
    val said = unitsKept(text)
    val drawn = measurer.measure(said, style, maxLines = 2, constraints = androidx.compose.ui.unit.Constraints(maxWidth = width))
    return !drawn.hasVisualOverflow && measurer.measure(said.split(' ').maxBy { it.length }, style, maxLines = 1, softWrap = false).size.width <= width
}

/** ⭐ [RunStatus.text], then without the time left, which stands after the percentage, then the short form: the first with room is shown. */
private fun RunStatus.said(): List<String> = listOfNotNull(text, text.lastIndexOf('%').takeIf { it >= 0 && it < text.lastIndex }?.let { text.take(it + 1) }, short)

/**
 * ⭐⭐⭐ **What goes on, in the seed's place** (the user, 2026-12-30: "rework" the moving line): [RunStatus]' one sentence, on up to two lines, its
 * short form where that does not fit, and the run's clock at its end from [began] on. A tap opens the full log; on "Done", where [LogAndShare] does that, it brings the seed back.
 */
@Composable
private fun RunStatusLine(status: RunStatus, style: androidx.compose.ui.text.TextStyle, began: Long?, door: LogDoor?, onClose: () -> Unit, modifier: Modifier) {
    val failed = status.kind == RunStatus.Kind.FAILED
    val done = status.kind == RunStatus.Kind.FINISHED
    // ⚠ As high as two lines from the start, in large letters too: the words change from one line to two all through a run. By the letters: Android
    // enlarges big sizes less than small ones, so two lines' height converted at once came out as 40dp of the 62 they take.
    val twoLines = with(androidx.compose.ui.platform.LocalDensity.current) { style.fontSize.toDp() * (style.lineHeight.value / style.fontSize.value * 2) }
    Row(
        modifier.heightIn(min = maxOf(40.dp, twoLines)).clickable(
            enabled = done || door != null, onClickLabel = stringResource(if (done) R.string.cd_close else R.string.full_log), role = androidx.compose.ui.semantics.Role.Button,
        ) { if (done) onClose() else door?.open?.invoke() },
        horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically,
    ) {
      BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val said = status.said().firstOrNull { statusFits(measurer, it, style, constraints.maxWidth) } ?: status.short
        Text(
            unitsKept(said), style = style, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString(said) },
        )
      }
      if (began != null) RunClockFrom(began, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** ⭐ The last run's log: [open] shows it, [share] hands it on at once. */
private class LogDoor(val open: () -> Unit, val share: () -> Unit)

/**
 * Null where nothing can write a report (a test's bar). ⚠ After a failure it is that run's own log, not the app's as it is now; unless the red
 * [error] over the bar is not in it: a Run refused since. That one's report is made now, as [com.abrah.nightmare.ui.ErrorNotice]'s share does.
 */
@Composable
private fun rememberLogDoor(status: RunStatus, error: String?, failedLog: suspend () -> String?): LogDoor? {
    val report = com.abrah.nightmare.ui.LocalErrorReport.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var shown by remember { mutableStateOf<Pair<String, com.abrah.nightmare.ErrorReport.Kind>?>(null) }
    val diagnose = com.abrah.nightmare.ui.LocalBlankDiagnose.current
    shown?.let { (text, kind) ->
        com.abrah.nightmare.ui.ErrorDetails(
            text, kind, onDismiss = { shown = null },
            onDiagnose = diagnose?.takeIf { kind == com.abrah.nightmare.ErrorReport.Kind.ERROR && error != null && com.abrah.nightmare.ui.BLANK_PICTURE_MARK in error }
                ?.let { d -> { shown = null; d() } },
        )
    }
    if (report == null) return null
    suspend fun log() = if (status.kind == RunStatus.Kind.FAILED) (failedLog()?.takeIf { error == null || error in it } ?: report(error)) to com.abrah.nightmare.ErrorReport.Kind.ERROR
    else report(null) to com.abrah.nightmare.ErrorReport.Kind.LOG
    return LogDoor(
        open = { scope.launch { shown = log() } },
        share = { scope.launch { log().let { (text, kind) -> com.abrah.nightmare.ui.shareReport(ctx, text, kind) } } },
    )
}

private val LogLetters = androidx.compose.ui.text.TextStyle(fontFamily = com.abrah.nightmare.ui.Inter, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
private val LOG_SHARE = 32.dp

/** Beside the word "Log": its sides and the share. */
private val LOG_AROUND = 20.dp + LOG_SHARE

/** ⭐ The same box for a log that is a [text] of its own: the Chat's. */
@Composable
internal fun LogAndShare(
    text: String,
    /** ⭐ What the window's tick adds under [text], and the share here too: on by default. */
    more: String? = null, moreLabel: Int = 0,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    val kind = com.abrah.nightmare.ErrorReport.Kind.LOG
    if (open) com.abrah.nightmare.ui.ErrorDetails(text, kind, onDismiss = { open = false }, more = more, moreLabel = moreLabel)
    LogAndShare(LogDoor(open = { open = true }, share = { com.abrah.nightmare.ui.shareReport(ctx, com.abrah.nightmare.ui.withMore(text, more), kind) }))
}

/** ⭐ (the user, 2026-12-30: "a small container that says log and the share icon next to it … so its clear") Two targets: the word opens the log, the icon shares it. */
@Composable
private fun LogAndShare(door: LogDoor) = Row(
    // ⚠ Its height from the letters, not measured: the share's 48dp target would make the box as high.
    Modifier.height(maxOf(30.dp, with(androidx.compose.ui.platform.LocalDensity.current) { 18.sp.toDp() })).clip(RoundedCornerShape(Radius.badge)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(
        Modifier.fillMaxHeight().clickable(onClickLabel = stringResource(R.string.full_log), role = androidx.compose.ui.semantics.Role.Button, onClick = door.open).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(R.string.run_bar_log), style = LogLetters, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurface) }
    HintIconButton(
        onClick = door.share, hint = stringResource(R.string.share_log),
        modifier = Modifier.width(LOG_SHARE).fillMaxHeight().background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    ) { Icon(com.abrah.nightmare.ui.ShareIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp)) }
}

/**
 * ⭐⭐ What the bar shows beside the run (the user, 2026-12-30: "an icon to open a popup to configure the bottom (Run) bar"; "Default bottom bar to
 * everything off"). [chips] is Settings' own switch, "Show the chip's temperatures", and is not offered where the phone does not tell them.
 */
class BarShows(
    val ram: Boolean = false,
    val battery: Boolean = false,
    val chips: Boolean = false,
    /** ⚠ It reads the phone's sensors, some hundred small files the first time: asked off the main thread, and only by the popup. */
    val chipsOffered: () -> Boolean = { false },
    /** One of [com.abrah.nightmare.Prefs]' keys, on or off. */
    val onSet: (String, Boolean) -> Unit = { _, _ -> },
    /** ⚠ The sidebar's own reading ([com.abrah.nightmare.HarnessViewModel.load]), asked for only while something is shown. */
    val load: () -> com.abrah.nightmare.ui.ShellLoad? = { null },
)

/** ⭐ RAM and temperatures on a line of their own, over the row. */
@Composable
private fun BarReadout(shows: BarShows) {
    if (!shows.ram && !shows.battery && !shows.chips) return
    val now = shows.load() ?: return
    val parts = listOfNotNull(
        if (shows.ram) stringResource(R.string.shell_ram, now.ramFree, now.ramTotal) else null,
        if (shows.battery) now.tempC?.let { stringResource(R.string.run_bar_battery_now, it) } else null,
        if (shows.chips) now.chip?.let { (c, g, n) -> "CPU\u00A0$c° GPU\u00A0$g° NPU\u00A0$n°" } else null,
    )
    if (parts.isEmpty()) return
    val style = MeasureTextStyle.copy(fontSize = 11.sp, lineHeight = 14.sp)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    BoxWithConstraints(Modifier.gapAbove()) {
        // ⚠ It breaks between two of them, and no dot is left where it does.
        val said = parts.reduce { a, p ->
            val line = "${a.substringAfterLast('\n')} · $p"
            a + (if (measurer.measure(line, style, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth) " · " else "\n") + p
        }
        Text(said, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What [ChooseButton] takes of the row: its own sides reach into the bar's edge and the gap. */
private val CHOOSE_WIDTH = 22.dp

@Composable
private fun ChooseButton(onOpen: () -> Unit) {
    HintIconButton(
        onClick = onOpen, hint = stringResource(R.string.run_bar_choose),
        modifier = Modifier.layout { m, c ->
            val p = m.measure(c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity))
            layout(CHOOSE_WIDTH.roundToPx(), p.height) { p.placeRelative(-8.dp.roundToPx(), 0) }
        }.size(34.dp, 36.dp),
    ) { Icon(com.abrah.nightmare.ui.TuneIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
}

/** ⭐ The switches of [BarShows]. */
@Composable
private fun BarShowsDialog(shows: BarShows, onClose: () -> Unit) {
    val offered by androidx.compose.runtime.produceState(shows.chips) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { shows.chipsOffered() } }
    com.abrah.nightmare.ui.StudioDialog(
        onDismissRequest = onClose,
        confirmButton = { StudioButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
        title = { Text(stringResource(R.string.run_bar_title)) },
        text = {
            Column {
                Text(stringResource(R.string.run_bar_subtitle), Modifier.padding(bottom = Space.s))
                BoolKnobRow(stringResource(R.string.run_bar_ram), null, shows.ram, { shows.onSet(com.abrah.nightmare.Prefs.KEY_BAR_RAM, it) })
                BoolKnobRow(stringResource(R.string.run_bar_battery), null, shows.battery, { shows.onSet(com.abrah.nightmare.Prefs.KEY_BAR_BATTERY, it) })
                if (offered) BoolKnobRow(
                    stringResource(R.string.run_bar_chip), null, shows.chips, { shows.onSet(com.abrah.nightmare.Prefs.KEY_CHIP_TEMPS, it) }, note = stringResource(R.string.run_bar_chip_note),
                )
            }
        },
    )
}

/** ⚠ The space over a part of the bar that may draw nothing: a plain padding, or an arrangement's spacing, would stay behind when it does. */
private fun Modifier.gapAbove(): Modifier = layout { m, c ->
    val p = m.measure(c)
    val gap = if (p.height == 0) 0 else Space.s.roundToPx()
    layout(p.width, p.height + gap) { p.placeRelative(0, gap) }
}

/** ⚠ On its own ground: it stands on the canvas, over whatever node or wire is there. */
@Composable
private fun AddNodeButton(onAdd: () -> Unit) = StudioOutlinedButton(
    onClick = onAdd,
    colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.studio.accentText),
    contentPadding = PaddingValues(horizontal = 14.dp),
) {
    // ⚠ One line, never wrapped: a two-line "+ Node" is what a squeezed slot looks like.
    Text(stringResource(R.string.add_node), maxLines = 1, softWrap = false)
}

/**
 * ⭐⭐ The zoom's figure and two locks, because they solve different annoyances: one keeps the graph the same SIZE while you work at
 * it, the other keeps it in the same PLACE.
 */
@Composable
private fun ZoomAndLocks(state: CanvasState, onToggleZoomLock: () -> Unit, onTogglePanLock: () -> Unit) = Row(
    Modifier.padding(start = Space.s), verticalAlignment = Alignment.CenterVertically,
) {
    Text(zoomLabel(state.viewport.scale), style = MeasureTextStyle, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LockButton(LockMark.ZOOM, state.zoomLocked, onToggleZoomLock, if (state.zoomLocked) R.string.cd_zoom_unlock else R.string.cd_zoom_lock)
    LockButton(LockMark.PAN, state.panLocked, onTogglePanLock, if (state.panLocked) R.string.cd_pan_unlock else R.string.cd_pan_lock)
}

/**
 * The zoom readout: one place (`0.3x`, `1.0x`), two only below the old 0.25 floor (`0.15x`),
 * where one place read 0.15 as "0.1x" or "0.2x". ⚠ Not two places everywhere: at 320dp the
 * wider `0.28x` squeezed Run (`screen-running-w320`, 2026-10-15).
 */
internal fun zoomLabel(scale: Float): String =
    if (scale >= 0.245f) "%.1fx".format(java.util.Locale.ROOT, scale)
    else "%.2f".format(java.util.Locale.ROOT, scale).trimEnd('0') + "x"

/** Which lock a padlock glyph stands for. */
private enum class LockMark { ZOOM, PAN }

/**
 * ⭐ The seed's own padlock ([SeedLockIcon]) with a mark before it saying WHICH lock it is: a magnifier for the zoom, a four-way arrow
 * for moving the canvas. ⚠ The shackle opens: a control whose state is a colour alone is one nobody reads.
 */
@Composable
private fun LockButton(
    mark: LockMark,
    locked: Boolean,
    onClick: () -> Unit,
    /** What a tap does now: it says the state too. */
    @androidx.annotation.StringRes what: Int,
) {
    val tint = if (locked) MaterialTheme.studio.accentText else MaterialTheme.colorScheme.onSurfaceVariant
    HintIconButton(onClick = onClick, hint = stringResource(what), modifier = Modifier.size(44.dp, 36.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(14.dp)) {
                val w = 1.8.dp.toPx()
                val m = size.width / 2 - w / 2
                fun line(x: Float, y: Float, x2: Float, y2: Float) =
                    drawLine(tint, center + Offset(x * m, y * m), center + Offset(x2 * m, y2 * m), w, androidx.compose.ui.graphics.StrokeCap.Round)
                when (mark) {
                    LockMark.ZOOM -> {
                        drawCircle(tint, m * 0.68f, center + Offset(-m * 0.28f, -m * 0.28f), style = Stroke(w))
                        line(0.24f, 0.24f, 1f, 1f)
                    }
                    LockMark.PAN -> {
                        line(-1f, 0f, 1f, 0f)
                        line(0f, -1f, 0f, 1f)
                        for (d in listOf(-1f, 1f)) for (a in listOf(-0.4f, 0.4f)) {
                            line(d, 0f, d * 0.6f, a)
                            line(0f, d, a, d * 0.6f)
                        }
                    }
                }
            }
            SeedLockIcon(locked)
        }
    }
}

/**
 * What the run bar becomes while nodes are selected.
 *
 * ⭐ Icons here and words elsewhere, deliberately: this is a contextual action
 * bar, where a glyph is the convention and the row is tightest. ⚠ Every one is
 * from `material-icons-core`, which material3 already brings in --
 * `material-icons-extended` is thousands of generated classes and cost 55 MB of
 * dex when it was last on the classpath (`app/build.gradle.kts`).
 */
@Composable
private fun SelectionBar(
    count: Int,
    total: Int,
    onSelectAll: () -> Unit,
    onClone: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$count of $total selected",
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        // ⚠ Hidden once everything IS selected, rather than shown doing
        // nothing. A control that cannot change anything is noise.
        if (count < total) {
            StudioOutlinedButton(
                onClick = onSelectAll,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            ) { Text(stringResource(R.string.all), fontSize = 12.sp) }
        }
        // ⭐⭐ Clone — asked for 2026-09-22. ⚠ BEFORE the bin, because the row
        // is ordered by consequence and the destructive one comes last here
        // (this bar is not [PictureActions]; its Done sits at the end and the
        // bin beside it is the thing a finger must not find by accident).
        HintIconButton(onClick = onClone, hint = stringResource(R.string.canvas_cd_duplicate_selected), enabled = count > 0) {
            Icon(
                com.abrah.nightmare.ui.CloneIcon,
                contentDescription = null,
                tint = if (count > 0) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            )
        }
        // ⚠ Disabled, not hidden, at zero: the row must not change shape as the
        // count crosses one, or the Done button moves under the finger reaching
        // for it.
        HintIconButton(onClick = onDelete, hint = stringResource(R.string.canvas_cd_delete_selected), enabled = count > 0) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = null,
                tint = if (count > 0) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                },
            )
        }
        HintIconButton(onClick = onDone, hint = stringResource(R.string.canvas_cd_clear_selection)) {
            Icon(Icons.Filled.Close, contentDescription = null)
        }
    }
}

/** Cancel, as [RunButton] draws it alone or beside Finish now. */
@Composable
private fun CancelRunButton(onCancelRun: () -> Unit, modifier: Modifier) {
    StudioButton(
        onClick = onCancelRun,
        // ⚠ The SAME width as Run — it replaces it in place, and a
        // button that resizes as it changes job makes the bar jump
        // mid-render.
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp), main = true,
    ) {
        Text(
            stringResource(R.string.cancel_run),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * ⭐⭐⭐ **Run, becoming Cancel while a render is in flight** — THE one drawing
 * of it. The canvas bar and the node sheet's pinned bar both call this (the
 * user's call, 2026-09-23: *"show run button persisting at bottom … for node
 * view"*), so the two cannot disagree about a label, a colour or a width.
 */
@Composable
internal fun RunButton(
    busy: Boolean,
    onRun: () -> Unit,
    onCancelRun: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Its width is its own (the sideways bar), so the two buttons of a DiT's run do not share a given one. */
    wraps: Boolean = false,
) {
    val runModifier = modifier
    // ⭐ TG-078: [FinishNow] beside Cancel, while the engine that is drawing can. Cancel first, as in every row (docs/UI.md).
    if (busy && onCancelRun != null && com.abrah.nightmare.FinishNow.shown) {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val both: @Composable (Modifier) -> Unit = { each ->
            CancelRunButton(onCancelRun, each)
            StudioButton(
                onClick = { scope.launch { com.abrah.nightmare.FinishNow.ask() } },
                enabled = com.abrah.nightmare.FinishNow.enabled,
                modifier = each,
                contentPadding = PaddingValues(horizontal = 12.dp), main = true,
            ) {
                Text(stringResource(R.string.finish_now), fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        // ⚠ Under one another where both words do not fit (320dp, large letters): "Завершить" broke inside the word.
        if (wraps) androidx.compose.foundation.layout.FlowRow(
            modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(Space.xs), itemVerticalAlignment = Alignment.CenterVertically,
        ) { both(Modifier) }
        else Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { both(Modifier.weight(1f)) }
    } else if (busy && onCancelRun != null) {
        CancelRunButton(onCancelRun, runModifier)
    } else {
        StudioButton(
            onClick = onRun,
            enabled = !busy,
            // ⭐⭐ **About 60% wider than it wraps to** — the user's call,
            // 2026-09-22. It is the button pressed on every single
            // render and it was the smallest thing on the bar.
            modifier = runModifier,
            // ⚠ 12 rather than M3's 24, and ONE line: at 320dp Run gives
            // way to its neighbours and "Running…" wrapped to "Runni /
            // ng…" (`NarrowSweep`, 2026-09-23).
            contentPadding = PaddingValues(horizontal = 12.dp), main = true,
        ) {
            Text(
                stringResource(if (busy) R.string.running else R.string.run),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
