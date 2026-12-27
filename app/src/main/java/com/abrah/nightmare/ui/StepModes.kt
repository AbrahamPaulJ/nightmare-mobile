package com.abrah.nightmare.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitRoute
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.MossModes
import com.abrah.nightmare.R
import com.abrah.nightmare.RunOn

/**
 * ⭐ One way to run a model: its catalogue id, its name, one line of what differs, and what is still to be downloaded (0 = ready).
 * [wait] stands in place of the Download button while it comes. [refused]: it cannot be chosen for this flow, and [detail] says why.
 */
data class StepMode(val id: String, val label: String, val detail: String, val fetch: Long = 0L, val wait: String? = null, val refused: Boolean = false)

/** ⭐ [MossModes.states] in words. */
@Composable
internal fun stepModes(states: List<MossModes.State>): List<StepMode> = states.map { s ->
    val (label, detail) = when (s.kind) {
        MossModes.Kind.FOUR -> R.string.mode_4_steps to R.string.mode_4_steps_detail
        MossModes.Kind.SIX -> R.string.mode_8_steps to R.string.mode_8_steps_detail
        MossModes.Kind.FULL -> R.string.mode_full to R.string.mode_full_detail
        MossModes.Kind.FAST -> R.string.mode_fast to R.string.mode_fast_detail
    }
    StepMode(
        s.id, stringResource(label), stringResource(if (s.refused) R.string.mode_not_with_character else detail), s.fetch,
        wait = s.fraction?.let { stringResource(R.string.mode_downloading, (it * 100).toInt()) } ?: if (s.queued) stringResource(R.string.download_queued) else null,
        refused = s.refused,
    )
}

/** ⭐ What the change of a mode did to the node: "Steps 4 to 25, CFG 1 to 3". A number that stays is not named. */
data class ModeChange(val steps: Pair<Int, Int>, val cfg: Pair<Double, Double>)

@Composable
internal fun modeChangeLine(c: ModeChange): String {
    return listOfNotNull(
        c.steps.takeIf { it.first != it.second }?.let { stringResource(R.string.mode_steps_changed, it.first, it.second) },
        c.cfg.takeIf { it.first != it.second }?.let { stringResource(R.string.mode_cfg_changed, cfgText(it.first), cfgText(it.second)) },
    ).joinToString(", ")
}

/** ⭐ Steps or CFG were set by hand: the change of mode asks before it replaces them. */
@Composable
internal fun ModeAsk(mode: String, change: ModeChange, onReplace: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.mode_ask_title, mode)) },
    text = { ModeAskContent(change, onReplace, onKeep, onDismiss) },
    confirmButton = {},
)

@Composable
internal fun ModeAskContent(change: ModeChange, onReplace: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) = DialogButtonStack {
    StudioButton(onReplace, Modifier.fillMaxWidth()) { Text(stringResource(R.string.mode_ask_use, change.steps.second, cfgText(change.cfg.second))) }
    StudioOutlinedButton(onKeep, Modifier.fillMaxWidth()) { Text(stringResource(R.string.mode_ask_keep, change.steps.first, cfgText(change.cfg.first))) }
    StudioOutlinedButton(onDismiss, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
}

private fun cfgText(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()

/** ⭐ The mode card's window for a model with modes: Steps, open first, and Run on, the rows [RunOnDialog] has. */
@Composable
internal fun ModeDialog(
    spec: ModelSpec, title: String, modes: List<StepMode>, current: String,
    onMode: (StepMode) -> Unit, onDownload: (StepMode) -> Unit, onRunOn: (RunOn) -> Unit, onDismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            ModeContent(spec, DeviceProbe.caps(), DitRoute.choice(spec.id), modes, current, tab, { tab = it },
                onMode = { onDismiss(); onMode(it) }, onDownload = { onDismiss(); onDownload(it) }, onRunOn = { onDismiss(); onRunOn(it) })
        },
        confirmButton = {},
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** ⚠ Apart from the window, as [RunOnContent] is: a screenshot test cannot reach inside one. */
@Composable
internal fun ModeContent(
    spec: ModelSpec, caps: DeviceProbe.Caps, runOn: RunOn, modes: List<StepMode>, current: String, tab: Int, onTab: (Int) -> Unit,
    onMode: (StepMode) -> Unit, onDownload: (StepMode) -> Unit, onRunOn: (RunOn) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
        PillTabs(listOf(stringResource(R.string.mode_tab_steps), stringResource(R.string.mode_tab_run_on)), tab, onTab)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (tab == 0) Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                for (m in modes) Column {
                    // ⚠ A mode with a missing part is not chosen by a tap: it is downloaded first, from its own button, which says how much.
                    RadioChoice(m.id == current, m.label, m.detail, enabled = m.fetch == 0L && !m.refused) { onMode(m) }
                    if (m.wait != null) Text(m.wait, Modifier.padding(start = Space.xl + Space.s), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else if (m.fetch > 0 && !m.refused) StudioTextButton(onClick = { onDownload(m) }, modifier = Modifier.padding(start = Space.xl + Space.s)) { Text(stringResource(R.string.mode_download, gb2(m.fetch))) }
                }
            } else RunOnContent(spec, caps, runOn, onPick = onRunOn)
        }
    }
}

/** ⭐ Two or three tabs side by side in the pill look of the picture popup (`InspectorPanels.kt`). */
@Composable
private fun PillTabs(labels: List<String>, tab: Int, onTab: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        labels.forEachIndexed { i, label ->
            val on = tab == i
            Surface(
                onClick = { onTab(i) },
                shape = RoundedCornerShape(Radius.sheet),
                color = if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                border = if (on) null else BorderStroke(1.dp, MaterialTheme.studio.controlBorder),
                modifier = Modifier.weight(1f).semantics { role = Role.Tab; selected = on },
            ) {
                Text(
                    label, Modifier.fillMaxWidth().heightIn(min = 40.dp).wrapContentHeight(),
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
