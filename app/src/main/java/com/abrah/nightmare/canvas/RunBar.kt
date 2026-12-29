package com.abrah.nightmare.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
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

/** ⭐ The bar's one row, its padding included, upright and sideways; the phone's own safe edge comes under it. */
private val BAR_HEIGHT = 56.dp
private val BAR_HEIGHT_SIDEWAYS = 44.dp

/** ⚠ What the seed leaves Run upright, at the least: Run takes all the seed and the mode do not need (the user, 2026-12-19: a wide Run). */
private val RUN_WIDTH = 104.dp

/** ⭐ …and sideways, where the whole rest of the row would be a button as long as the phone. */
private val RUN_WIDTH_SIDEWAYS = 180.dp

/** ⚠ The width from which + Node, the zoom and its locks fit the row, beside a locked seed and a model's mode. */
private const val WIDE_ROW_DP = 700

/**
 * ⭐⭐⭐ **The flat bar at the screen's bottom edge, in all three views, upright and sideways** (the user, 2026-12-30: "rework the style
 * and the info displayed so we can make bottom bar shorter"): the seed with its lock, where the model runs, Run. Its colour runs on
 * under the navigation bar. ⚠ RAM is in the sidebar and the phone's NPU on the Device page; it replaced a floating card of 144dp
 * with a fold strip (`docs/LEGACY.md` §9).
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
    runLog: RunLogState = RunLogState(),
    /** ⭐ True when a [RunFrame] shows the log's lines during a run, so the panel leaves them out. */
    logInFrame: Boolean = false,
    onCloseRunLog: () -> Unit = {},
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
    modifier: Modifier = Modifier,
) {
    val sideways = com.abrah.nightmare.ui.shortWindow()
    val inRow = sideways && LocalConfiguration.current.screenWidthDp >= WIDE_ROW_DP
    // ⭐⭐ While nodes are being selected the row is theirs. ⚠ Keyed on the MODE, not on `selection.isNotEmpty()`: an ordinary tap used to
    // select, so the bar vanished on every tap; and un-toggling the last node put Run back while taps were still toggling.
    val graph = graphControls && !state.multiSelect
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
            // ⚠ [com.abrah.nightmare.ui.BottomSafe] INSIDE the colour: the row keeps clear of the system's strip, the bar does not float.
            // ⭐ A hairline on its top edge: the page above it is nearly the same colour.
            val line = MaterialTheme.colorScheme.outlineVariant
            Column(Modifier.fillMaxWidth().drawBehind { drawRect(line, size = Size(size.width, 1.dp.toPx())) }.windowInsetsPadding(com.abrah.nightmare.ui.BottomSafe).padding(horizontal = com.abrah.nightmare.ui.PANEL_PAD)) {
                // ⚠ Run failures first: they are the ones a user is waiting on. ⚠ Both through [ErrorNotice] (`docs/UI.md` §8.5), and
                // they stay until closed: a message that vanishes teaches nothing.
                runError?.let { Box(Modifier.gapAbove()) { com.abrah.nightmare.ui.ErrorNotice(it, reportable = true, onClose = onDismissRunError) } }
                state.message?.let { Box(Modifier.gapAbove()) { com.abrah.nightmare.ui.ErrorNotice(it, onClose = onDismissMessage) } }
                RunLogPanel(
                    runLog,
                    onClose = onCloseRunLog,
                    linesInFrame = logInFrame,
                    onResults = onResults,
                    // ⚠ A seed's sweep is on its own seed; one whose node has no seed here is listed with the others, or it would run with
                    // nothing on screen to release it (GitHub #34's screenshot: "batch 1 of 2").
                    armed = armedSweeps.filter { a -> a.param != "seed" || seeds.none { it.nodeId == a.nodeId } },
                    onRelease = onReleaseSweep,
                    batch = batchProgress,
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
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (sideways) BAR_HEIGHT_SIDEWAYS else BAR_HEIGHT),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.multiSelect) {
                        SelectionBar(
                            count = state.selection.size,
                            total = state.workflow.graph.nodes.size,
                            onSelectAll = onSelectAll,
                            onClone = onCloneSelected,
                            onDelete = onDeleteSelected,
                            onDone = onClearSelection,
                        )
                        return@Row
                    }
                    if (graph && inRow) add()
                    // ⭐ Run stands at the right, where the thumb is; with nothing beside it (the Chat, a flow with no seed) it takes the row.
                    val alone = seeds.isEmpty() && cards?.spec == null
                    if (!alone) SeedChipRow(
                        seeds, onToggleSeed,
                        seedSweeps = armedSweeps.filter { it.param == "seed" },
                        onReleaseSeedSweep = onReleaseSweep,
                        // ⚠ Not while it works: it cannot be changed then, and Cancel may have Finish now beside it.
                        cards = cards.takeIf { !busy },
                        modifier = if (sideways) Modifier.weight(1f) else Modifier.leaving(RUN_WIDTH + Space.s),
                    )
                    if (graph && inRow) zoom()
                    // ⭐⭐ Run BECOMES Cancel while a render is in flight. ⚠⚠ Completed nodes keep their outputs, so Cancel is cheap to press:
                    // Run again resumes from the cache.
                    RunButton(
                        busy = busy, onRun = onRun, onCancelRun = onCancelRun,
                        modifier = if (sideways && !alone) Modifier.widthIn(min = RUN_WIDTH_SIDEWAYS) else Modifier.weight(1f), wraps = sideways && !alone,
                    )
                }
            }
        }
    }
}

/** ⚠ The space over a part of the bar that may draw nothing: a plain padding, or an arrangement's spacing, would stay behind when it does. */
private fun Modifier.gapAbove(): Modifier = layout { m, c ->
    val p = m.measure(c)
    val gap = if (p.height == 0) 0 else Space.s.roundToPx()
    layout(p.width, p.height + gap) { p.placeRelative(0, gap) }
}

/** ⚠ As wide as it needs and never into the last [room], which is what stands after it. */
private fun Modifier.leaving(room: androidx.compose.ui.unit.Dp): Modifier = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, maxWidth = (c.maxWidth - room.roundToPx()).coerceAtLeast(0)))
    layout(p.width, p.height) { p.placeRelative(0, 0) }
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
 * A padlock with a mark saying WHICH lock it is.
 *
 * ⚠⚠ Drawn rather than taken from `material-icons-core`. That set has exactly
 * one `Lock` and no `LockOpen` (the open one lives in `material-icons-extended`,
 * which costs ~55 MB of dex — `app/build.gradle.kts`), so two locks side by side
 * would have been the same glyph twice, and the unlocked state a tint on it. A
 * control whose meaning is carried entirely by colour is a control nobody reads.
 *
 * ⇒ The shackle OPENS when unlocked, which is the shape everyone already knows,
 * and the mark beside it says which one this is: a magnifier for zoom, a
 * four-way arrow for moving the canvas.
 */
@Composable
private fun LockButton(
    mark: LockMark,
    locked: Boolean,
    onClick: () -> Unit,
    /** What a tap does now: it says the state too. */
    @androidx.annotation.StringRes what: Int,
) {
    val tint =
        if (locked) CanvasColors.selectedStroke
        else MaterialTheme.colorScheme.onSurfaceVariant
    HintIconButton(onClick = onClick, hint = stringResource(what), modifier = Modifier.size(44.dp, 36.dp)) {
        Canvas(Modifier.size(30.dp, 22.dp)) {
            val h = size.height
            val stroke = Stroke(width = h * 0.11f)
            // --- the mark, on the left -------------------------------------
            val m = h * 0.36f
            val cx = h * 0.42f
            val cy = h * 0.52f
            when (mark) {
                LockMark.ZOOM -> {
                    drawCircle(tint, radius = m * 0.62f, center = Offset(cx, cy - m * 0.15f),
                        style = stroke)
                    drawLine(
                        tint,
                        Offset(cx + m * 0.42f, cy + m * 0.28f),
                        Offset(cx + m * 0.95f, cy + m * 0.85f),
                        strokeWidth = h * 0.11f,
                    )
                }
                LockMark.PAN -> {
                    // A four-way arrow: the universal "this moves".
                    drawLine(tint, Offset(cx - m, cy), Offset(cx + m, cy), strokeWidth = h * 0.1f)
                    drawLine(tint, Offset(cx, cy - m), Offset(cx, cy + m), strokeWidth = h * 0.1f)
                    val a = m * 0.42f
                    for (d in listOf(-1f, 1f)) {
                        drawLine(tint, Offset(cx + d * m, cy),
                            Offset(cx + d * (m - a), cy - a), strokeWidth = h * 0.1f)
                        drawLine(tint, Offset(cx + d * m, cy),
                            Offset(cx + d * (m - a), cy + a), strokeWidth = h * 0.1f)
                        drawLine(tint, Offset(cx, cy + d * m),
                            Offset(cx - a, cy + d * (m - a)), strokeWidth = h * 0.1f)
                        drawLine(tint, Offset(cx, cy + d * m),
                            Offset(cx + a, cy + d * (m - a)), strokeWidth = h * 0.1f)
                    }
                }
            }
            // --- the padlock, on the right ----------------------------------
            val bodyW = h * 0.52f
            val bodyH = h * 0.42f
            val left = size.width - bodyW
            val top = h - bodyH
            drawRoundRect(
                color = tint,
                topLeft = Offset(left, top),
                size = Size(bodyW, bodyH),
                cornerRadius = CornerRadius(h * 0.08f, h * 0.08f),
            )
            // ⚠ The shackle: closed sits centred over the body, open is shifted
            // and shortened on one leg -- the difference has to be a SHAPE, not
            // a colour.
            val r = bodyW * 0.34f
            val shackleX = left + bodyW / 2f + if (locked) 0f else r * 0.9f
            drawArc(
                color = tint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(shackleX - r, top - r * 1.35f),
                size = Size(r * 2f, r * 2f),
                style = stroke,
            )
            drawLine(
                tint,
                Offset(shackleX - r, top - r * 0.35f),
                Offset(shackleX - r, top),
                strokeWidth = h * 0.11f,
            )
            if (locked) {
                drawLine(
                    tint,
                    Offset(shackleX + r, top - r * 0.35f),
                    Offset(shackleX + r, top),
                    strokeWidth = h * 0.11f,
                )
            }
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
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val each = if (wraps) Modifier else Modifier.weight(1f)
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
