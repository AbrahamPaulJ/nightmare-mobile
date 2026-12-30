package com.abrah.nightmare.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitDecoder
import com.abrah.nightmare.DitGpu
import com.abrah.nightmare.DitRoute
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.R
import com.abrah.nightmare.RunOn

/** ⭐ A route's word: NPU, GPU, CPU, or Auto. */
@Composable
internal fun runOnLabel(on: RunOn): String = stringResource(
    when (on) {
        RunOn.AUTO -> R.string.run_on_auto
        RunOn.NPU -> R.string.run_on_npu
        RunOn.NPU_INT8 -> R.string.run_on_int8
        RunOn.GPU -> R.string.run_on_gpu
        RunOn.CPU -> R.string.run_on_cpu
    },
)

/** ⭐ Why this phone cannot do a pick ([DitRoute.whyNot]), in words. */
@Composable
internal fun runOnWhyNot(no: DitRoute.No): String = stringResource(
    when (no) {
        DitRoute.No.NO_OPENCL -> R.string.run_on_no_opencl
        DitRoute.No.GPU_FAILED -> R.string.run_on_gpu_failed
        DitRoute.No.UNTESTED -> R.string.run_on_untested
        DitRoute.No.NOT_GGUF -> R.string.run_on_not_gguf
        DitRoute.No.NO_NPU -> R.string.run_on_no_npu
        DitRoute.No.NPU_HANGS -> R.string.run_on_npu_hangs
        DitRoute.No.CHIP_BLOCKED -> R.string.run_on_chip_blocked
        DitRoute.No.INT8_CHIP -> R.string.run_on_int8_chip
        DitRoute.No.INT8_WEIGHTS -> R.string.run_on_int8_weights
        DitRoute.No.INT8_ALWAYS -> R.string.run_on_int8_always
        DitRoute.No.INT8_FAILED -> R.string.run_on_int8_failed
    },
)

/** ⭐ ⋮ → Run on, with the pick in force: a picture model's menu and a video model's ([AddonCard]) both show this row. */
@Composable
internal fun RunOnMenuItem(spec: ModelSpec, enabled: Boolean, onClick: () -> Unit) {
    RunOnMenuItem(DitRoute.choice(spec.id), routeOf(spec, DeviceProbe.caps()), enabled, onClick)
}

/** ...and a music model's: [autoRoute] is where Auto runs it here. */
@Composable
internal fun RunOnMenuItem(pick: RunOn, autoRoute: String, enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.DropdownMenuItem(
        text = {
            Text(stringResource(R.string.run_on_menu, if (pick == RunOn.AUTO) runOnLabel(pick) + " (" + autoRoute + ")" else runOnLabel(pick)))
        },
        enabled = enabled,
        onClick = onClick,
    )
}

/**
 * ⭐⭐ **Run on** for one DiT model (the user, 2026-12-13; TG-028, TG-037): Auto, NPU, GPU or CPU, from the model's ⋮.
 * `docs/UI.md` §8.10's *alternatives* shape: tapping a row IS the choice, one Cancel. Auto says what it picks on this
 * phone ([routeOf]); a pick this phone cannot do is dimmed with the reason ([DitRoute.whyNot]) and cannot be tapped.
 */
@Composable
internal fun RunOnDialog(
    spec: ModelSpec,
    onPick: (RunOn) -> Unit,
    onDecoder: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.run_on_title, spec.label)) },
        text = {
            RunOnContent(
                spec, DeviceProbe.caps(), DitRoute.choice(spec.id), DitDecoder.full(spec.id), Modifier.verticalScroll(rememberScrollState()),
                onDecoder = { onDismiss(); onDecoder(it) },
            ) { onDismiss(); onPick(it) }
        },
        confirmButton = {},
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * ⭐ The dialog's rows, apart from the [AlertDialog] window so a screenshot test can draw them (Roborazzi cannot reach
 * inside a dialog window; same split as `LoraPickerContent`).
 */
@Composable
internal fun RunOnContent(
    spec: ModelSpec,
    caps: DeviceProbe.Caps,
    current: RunOn,
    fullDecoder: Boolean,
    modifier: Modifier = Modifier,
    onDecoder: (Boolean) -> Unit,
    onPick: (RunOn) -> Unit,
) {
    // ⚠ What Auto picks is what Auto WOULD pick, not the current pick's route.
    val autoRoute = autoRouteOf(spec, caps)
    // ⭐ Where Auto is INT8, the popup says so and names the way back to 16-bit; the NPU row says it is the 16-bit one.
    val autoInt8 = DitRoute.autoInt8(spec, caps)
    // ⭐ A video model's rows say clip.
    val video = spec.family == com.abrah.nightmare.Family.WAN
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (on in DitRoute.rows(spec)) {
            val no = DitRoute.whyNot(spec, on, caps)
            val detail = no?.let {
                if (it == DitRoute.No.CHIP_BLOCKED && spec.videoFp16Blocked(caps)) stringResource(R.string.video_fp16_blocked, spec.label) else runOnWhyNot(it)
            } ?: when (on) {
                RunOn.AUTO -> stringResource(if (!autoInt8) R.string.run_on_auto_detail else R.string.run_on_auto_int8_detail, autoRoute)
                RunOn.NPU -> stringResource(if (!autoInt8) R.string.run_on_npu_detail else R.string.run_on_npu_16bit_detail)
                RunOn.NPU_INT8 -> stringResource(if (video) R.string.run_on_int8_video_detail else R.string.run_on_int8_detail)
                // ⭐ An MNN model's GPU is any phone's, and brings no other engine ([com.abrah.nightmare.MnnRoute]).
                RunOn.GPU -> stringResource(if (com.abrah.nightmare.MnnRoute.takes(spec)) R.string.run_on_gpu_mnn_detail else R.string.run_on_gpu_detail)
                RunOn.CPU -> stringResource(R.string.run_on_cpu_detail)
            }
            val enabled = no == null
            RadioChoice(
                selected = on == current,
                label = runOnLabel(on) + if (on == RunOn.AUTO) " " + stringResource(R.string.run_on_recommended) else "",
                detail = detail,
                enabled = enabled,
            ) { onPick(on) }
        }
        // ⭐ Decoder ([DitDecoder]): only where this model has a small one on the route in force, so where the choice changes something.
        if (DitGpu.smallTae(spec, caps, current) != null) {
            Column(Modifier.padding(top = Space.s)) { SectionHeading(stringResource(R.string.decoder_title)) }
            RadioChoice(
                !fullDecoder, stringResource(R.string.run_on_auto) + " " + stringResource(R.string.run_on_recommended), stringResource(R.string.decoder_auto_detail),
            ) { onDecoder(false) }
            RadioChoice(fullDecoder, stringResource(R.string.decoder_full), stringResource(R.string.decoder_full_detail)) { onDecoder(true) }
        }
    }
}

/** ⭐ Auto's word on a music model's Run on, where it has one ([com.abrah.nightmare.music.MusicNode.runOnPick]). */
internal const val MUSIC_AUTO = "NPU INT8"

/** ⭐ **Run on** for an ACE-Step model: [RunOnDialog]'s two rows that differ there, Auto and CPU. */
@Composable
internal fun MusicRunOnDialog(label: String, current: RunOn, onPick: (RunOn) -> Unit, onDismiss: () -> Unit) {
    StudioDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.run_on_title, label)) },
        text = { MusicRunOnContent(current) { onDismiss(); onPick(it) } },
        confirmButton = {},
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** ⭐ Its rows, apart from the window as [RunOnContent]. */
@Composable
internal fun MusicRunOnContent(current: RunOn, modifier: Modifier = Modifier, onPick: (RunOn) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RadioChoice(
            current != RunOn.CPU, runOnLabel(RunOn.AUTO) + " " + stringResource(R.string.run_on_recommended),
            stringResource(R.string.run_on_auto_detail, MUSIC_AUTO),
        ) { onPick(RunOn.AUTO) }
        RadioChoice(current == RunOn.CPU, runOnLabel(RunOn.CPU), stringResource(R.string.run_on_cpu_detail)) { onPick(RunOn.CPU) }
    }
}

/** ⭐ One row of a dialog's choice: the radio, its name, and a line saying what it does. Run on's and Diagnose's. */
@Composable
internal fun RadioChoice(selected: Boolean, label: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(detail, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** ⭐ Where Auto renders [spec] on this phone: [routeOf] with the person's pick set aside. */
internal fun autoRouteOf(spec: ModelSpec, caps: DeviceProbe.Caps): String = routeOf(spec, caps, RunOn.AUTO)
