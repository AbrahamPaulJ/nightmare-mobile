package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.TimedRun
import com.abrah.nightmare.Widget
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.studio

/** ⭐ "45 min", "2 h", "1 h 30 min". */
internal fun timeWords(r: android.content.res.Resources, minutes: Int): String = when {
    minutes < 60 -> r.getString(R.string.time_min, minutes)
    minutes % 60 == 0 -> r.getString(R.string.time_h, minutes / 60)
    else -> r.getString(R.string.time_h_min, minutes / 60, minutes % 60)
}

/** ⭐ What a set time says wherever a set count does: the Seed's line, the bar, the closed fold. */
@Composable
internal fun timeArmed(minutes: Int): String = stringResource(R.string.timed_armed, timeWords(LocalContext.current.resources, minutes))

/** ⭐ "Picture 7", the time gone and the time left. ⚠ Still under Robolectric and under a sheet, as [RunClockFrom]. */
@Composable
internal fun timedProgress(picture: Int, timed: TimedRun.Now): String {
    var now by remember(timed) { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    if (ANIMATED && !com.abrah.nightmare.ui.LocalCovered.current) LaunchedEffect(timed) {
        while (true) {
            now = android.os.SystemClock.elapsedRealtime()
            // It changes once a minute.
            kotlinx.coroutines.delay(60_000L - (now - timed.startedAtMs).coerceAtLeast(0L) % 60_000L)
        }
    }
    val r = LocalContext.current.resources
    val gone = timed.gone(maxOf(now, timed.startedAtMs))
    return stringResource(R.string.timed_progress, picture, timeWords(r, gone), timeWords(r, timed.minutes - gone))
}

/** ⭐ [timedProgress] on its lines: the time gone, and the time left beside it or, where it has no room, under it. ⚠ Whole: Chinese broke inside "hour". */
@Composable
internal fun TimedLine(picture: Int, timed: TimedRun.Now, modifier: Modifier = Modifier) = Column(modifier.semantics(mergeDescendants = true) {}) {
    for (line in timedProgress(picture, timed).lines()) FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        val parts = line.split(" · ")
        parts.forEachIndexed { i, part ->
            Text(if (i < parts.lastIndex) "$part ·" else part, style = MeasureTextStyle, color = MaterialTheme.studio.accentText)
        }
    }
}

/** ⭐ A batch of seeds by count or by time. */
@Composable
internal fun CountOrTime(byTime: Boolean, onPick: (Boolean) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    for (time in listOf(false, true)) com.abrah.nightmare.ui.StudioFilterChip(
        selected = byTime == time, onClick = { onPick(time) },
        label = { Text(stringResource(if (time) R.string.timed_how_long else R.string.timed_how_many)) },
        shape = RoundedCornerShape(Radius.button),
    )
}

/** ⭐ The time: the CFG slider's own uneven steps, red from an hour on. */
@Composable
internal fun TimeChoice(minutes: Int, onMinutes: (Int) -> Unit, onCount: () -> Unit) {
    CountOrTime(byTime = true) { if (!it) onCount() }
    val r = LocalContext.current.resources
    SliderRow(
        Widget("time", "int", min = 1.0, max = TimedRun.MOST.toDouble(), fine = true), minutes.toString(),
        onSet = { v -> v.toIntOrNull()?.let { onMinutes(TimedRun.snapped(it)) } }, label = stringResource(R.string.timed_time),
        said = { timeWords(r, it) }, snap = TimedRun::snapped, redFrom = TimedRun.HOT,
    )
}

/** ⭐ What an hour and more costs, and the tick without which it cannot be set. */
@Composable
internal fun HeatTick(cooling: Boolean, onCooling: (Boolean) -> Unit) {
    Text(stringResource(R.string.timed_heat), style = NoteTextStyle, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
    Row(
        Modifier.fillMaxWidth().toggleable(cooling, role = Role.Checkbox, onValueChange = onCooling),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The box stands under the text's edge, its touch room beyond it.
        Checkbox(checked = cooling, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize().offset(x = (-14).dp))
        Text(stringResource(R.string.timed_cooling), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.offset(x = (-14).dp))
    }
}

/** ⭐ Run with an hour or more set in a flow opened later: the same window, whose button runs. */
@Composable
internal fun TimeAsksAgain(node: Node?, types: Map<String, NodeType>, onDismiss: () -> Unit, onRun: (String) -> Unit) {
    val seed = node?.let { types[it.type] }?.widgets?.firstOrNull { it.name == BatchParams.SEED } ?: return
    BatchDialog(node, seed, alreadyArmed = 0, onDismiss = onDismiss, asksToRun = true, onSet = onRun)
}

/** ⭐ What a closed fold says of an armed knob, in place of the one value it is parked on; null = not armed. */
@Composable
internal fun armedSummary(node: Node, param: String): String? {
    val spec = BatchParams.armed(node, param) ?: return null
    if (param == BatchParams.SEED && TimedRun.fits(node.type)) TimedRun.minutesOf(spec)?.let { return timeArmed(it) }
    val values = BatchParams.valuesOf(param, spec, node).ifEmpty { return null }
    return when (param) {
        BatchParams.SEED -> pluralStringResource(R.plurals.log_batching_seeds, values.size, values.size)
        "cfg" -> stringResource(R.string.sampling_cfg_value, values.joinToString(", "))
        else -> values.joinToString(", ") { ModelCatalog.schedulerLabel(it) }
    }
}
