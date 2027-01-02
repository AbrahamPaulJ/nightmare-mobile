package com.abrah.nightmare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.BuildConfig
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ErrorReport
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelStorage
import com.abrah.nightmare.MossModes
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.VideoGate
import com.abrah.nightmare.vlm.PhoneChat
import com.abrah.nightmare.vlm.VisionDescriber
import java.util.Locale

/** ⭐ What is free of what, in bytes; a total of 0 is not known and not shown. [storageTotal] is the disk the models folder lies on. */
data class DeviceRoom(val memoryFree: Long, val memoryTotal: Long, val storageFree: Long, val storageTotal: Long) {
    companion object {
        fun read(context: android.content.Context): DeviceRoom {
            val mi = android.app.ActivityManager.MemoryInfo()
            runCatching { (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(mi) }
            // ⚠ The folder may not be there yet, and a File that does not exist has no space at all.
            val disk = runCatching { generateSequence(ModelStorage.root(context)) { it.parentFile }.firstOrNull { it.exists() } }.getOrNull()
            return DeviceRoom(mi.availMem, mi.totalMem, disk?.usableSpace ?: 0L, disk?.totalSpace ?: 0L)
        }
    }
}

/** ⭐ What of the app runs on a phone: the models Models lists counted, videos too, and each kind by the rule its cards in Models, and the Chat, go by. */
data class DeviceRuns(val models: Int, val total: Int, val pictures: Boolean, val videos: Boolean, val music: Boolean, val objects: Boolean, val chat: Boolean) {
    companion object {
        /** [neodragonNo] is the canary's own refusal, [chatEngine] whether the engine behind the Chat runs on these cores and this RAM. */
        fun on(
            caps: DeviceProbe.Caps,
            neodragonNo: Boolean = VideoGate.supported == false,
            chatEngine: Boolean = VisionDescriber.offered,
            /** Adult models are counted where Models shows them. */
            mature: Boolean = Prefs.matureContent,
        ): DeviceRuns {
            // ⚠ The catalogue, NOT `all`: an import has no published build and would drag both halves of the count the wrong way.
            // ⚠ The video models are a list of their own ([ModelCatalog.video]), never in the first one.
            val ours = (ModelCatalog.builtInFor(caps) + ModelCatalog.video).filter { (mature || !it.mature) && !it.hiddenHere(caps, here = false) && MossModes.counts(it.id, caps) }
            val here = ours.filter { it.buildFor(caps) != null }
            return DeviceRuns(
                models = here.size,
                total = ours.size,
                pictures = here.any { it.family != Family.WAN },
                videos = here.any { it.family == Family.WAN } || !(neodragonNo || VideoGate.belowFloor(caps)),
                music = listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH).any { MusicNode.runsOn(it, caps) },
                objects = com.abrah.nightmare.three.Trellis.offeredOn(caps),
                chat = PhoneChat.offeredOn(chatEngine, caps),
            )
        }
    }
}

/** ⭐ Decimal gigabytes, as the Run bar's RAM and the Chat's log say them; a hundred and more without the tenth. */
internal fun roomGb(bytes: Long): String = (bytes / 1e9).let { String.format(Locale.ROOT, if (it >= 100) "%.0f" else "%.1f", it) }

/** ⭐ The line under the chip's name. ⚠ No arch and no VTCM nobody read: an unknown chip's are the floor's, and a chip without a Hexagon has none. */
internal fun chipLine(caps: DeviceProbe.Caps, npu: String, vtcm: String): String {
    val read = caps.qualcomm && caps.known && !caps.npuTooNew
    return listOfNotNull(caps.soc.takeIf { DeviceProbe.title(it) != it }, npu.takeIf { read }, vtcm.takeIf { read }).joinToString(" · ")
}

/**
 * ⭐ The window as a message to hand on, in English as every report ([ErrorReport]). ⚠ No phone name, address or serial: the chip,
 * the room, what runs, the app and Android.
 */
internal fun deviceWords(caps: DeviceProbe.Caps, room: DeviceRoom, runs: DeviceRuns): String = buildString {
    fun free(name: String, free: Long, total: Long) { if (total > 0) appendLine("$name: ${roomGb(free)} GB free of ${roomGb(total)} GB") }
    fun yes(on: Boolean) = if (on) "yes" else "no"
    appendLine("Nightmare Mobile ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${ErrorReport.storeName()}")
    appendLine("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
    DeviceProbe.title(caps.soc).takeIf { it != caps.soc }?.let { appendLine(it) }
    appendLine("chip: ${ErrorReport.chipName(caps)}")
    free("memory", room.memoryFree, room.memoryTotal)
    free("storage", room.storageFree, room.storageTotal)
    appendLine("runs here: ${runs.models} of ${runs.total} models")
    append("pictures: ${yes(runs.pictures)}, videos: ${yes(runs.videos)}, music: ${yes(runs.music)}, 3D: ${yes(runs.objects)}, chat model: ${yes(runs.chat)}")
}

/**
 * ⭐⭐ "This device": the chip by its name, what is free, and what of the app runs here (the user's drawing, 2027-01-01).
 *
 * ⚠⚠ The name is for the person, never for a rule: "Snapdragon 8 Gen 2 or newer" is a date test, and the hardware is not ordered by
 * date. The HTP **arch** and its **VTCM** decide, which is why they stand under it.
 *
 * ⚠ A phone not measured yet says so: an assumption is good enough to pick a download and **not** to tell someone their phone works.
 */
@Composable
fun DeviceSheet(
    caps: DeviceProbe.Caps,
    onDismiss: () -> Unit,
    /** ⭐ The download the measuring needs, or null ([com.abrah.nightmare.HarnessViewModel.chipCheck]). */
    chipCheck: com.abrah.nightmare.ModelInstaller.Progress? = null,
    onCancel: () -> Unit = {},
    onShare: (String) -> Unit = {},
    /** Null reads the phone; a picture gives its own. */
    given: DeviceRoom? = null,
    runs: DeviceRuns = remember(caps) { DeviceRuns.on(caps) },
) {
    val context = LocalContext.current
    val room = given ?: remember { DeviceRoom.read(context) }
    StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.device_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                FailureNotice(of = "share")
                if (chipCheck != null) WorkBanner(stringResource(R.string.chip_checking), chipCheck, onCancel, sizes = true)
                ChipCard(caps)
                Warning(caps)
                if (room.memoryTotal > 0 || room.storageTotal > 0) StudioCard(onDialog = true) {
                    Room(stringResource(R.string.device_memory), room.memoryFree, room.memoryTotal)
                    Room(stringResource(R.string.device_storage), room.storageFree, room.storageTotal, Modifier.padding(top = Space.xs))
                }
                RunsCard(runs)
                if (!caps.measured && caps.qualcomm) {
                    Text(stringResource(R.string.device_measure_note), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        dismissButton = {
            // ⚠ Read anew on the tap: the memory of when the window opened is not the phone's now.
            StudioOutlinedButton(onClick = { onShare(deviceWords(caps, given ?: DeviceRoom.read(context), runs)) }) {
                Icon(ShareIcon, contentDescription = null, modifier = Modifier.padding(end = Space.s).size(18.dp))
                Text(stringResource(R.string.err_share))
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun ChipCard(caps: DeviceProbe.Caps) = StudioCard(onDialog = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(Radius.control), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.studio.accentText) {
            Icon(ChipIcon, contentDescription = null, modifier = Modifier.padding(9.dp).size(26.dp))
        }
        Column {
            Text(
                DeviceProbe.title(caps.soc).ifBlank { stringResource(R.string.device_unknown) },
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
            )
            val line = chipLine(caps, stringResource(R.string.device_npu, caps.arch), stringResource(R.string.device_mb, caps.vtcmMb))
            if (line.isNotEmpty()) Text(line, style = small(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * ⚠ The one that strands a person: without a Skel for this arch the NPU cannot start AT ALL, whatever model is installed, and the
 * engine's error names neither. ⭐ Not a Snapdragon (GitHub #85): no NPU model runs, said before any download.
 */
@Composable
private fun Warning(caps: DeviceProbe.Caps) {
    val said = when {
        // ⭐ Anima on the phone's GPU is named where it is offered ([com.abrah.nightmare.GpuSteps]), not where its check refused this phone.
        !caps.qualcomm -> stringResource(
            if (com.abrah.nightmare.GpuSteps.IDS.any { com.abrah.nightmare.GpuSteps.wants(com.abrah.nightmare.ModelCatalog.byId(it), caps) }) R.string.device_no_snapdragon_anima
            else R.string.device_no_snapdragon,
            caps.soc.ifEmpty { stringResource(R.string.flow_this_chip) })
        caps.staged -> return
        // ⭐ A chip newer than every Skel we ship says so in words, not "v99".
        caps.npuTooNew -> stringResource(R.string.device_npu_too_new, caps.soc.ifEmpty { "?" }, "v" + (DeviceProbe.STAGED_ARCHES.maxOrNull() ?: 0))
        else -> stringResource(R.string.device_qnn_missing, caps.arch, DeviceProbe.STAGED_ARCHES.joinToString { "v$it" })
    }
    Text(said, style = NoteTextStyle, color = MaterialTheme.colorScheme.error)
}

/** ⭐ The cards' small text, as drawn: without the letter spacing, or "109 of 109 models" falls under its name on a 411dp phone. */
@Composable
private fun small() = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.sp)

/** ⭐ A name and its value on one line, the value under the name where the letters are too large for both. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Line(name: String, value: String) = FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(name, Modifier.padding(end = Space.s), style = small(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = small(), fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
}

/**
 * [free] of [total] with a bar of what is USED. ⚠ Not [StudioLinearProgress]: nothing is under way here, and Material 3 style would
 * draw it as a moving wave. The words above say the same, so the bar is silent to a screen reader.
 */
@Composable
private fun Room(name: String, free: Long, total: Long, modifier: Modifier = Modifier) {
    if (total <= 0) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Line(name, stringResource(R.string.device_free_of, roomGb(free), roomGb(total)))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer)) {
            Box(
                Modifier.fillMaxWidth(((total - free).toFloat() / total).coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun RunsCard(runs: DeviceRuns) = StudioCard(onDialog = true) {
    Line(stringResource(R.string.device_runs_here), pluralStringResource(R.plurals.device_models, runs.total, runs.models, runs.total))
    // ⚠ "Chat model", not "Chat": with a key the Chat works on every phone.
    val kinds = listOf(
        stringResource(R.string.flows_section_pictures) to runs.pictures, stringResource(R.string.device_videos) to runs.videos,
        stringResource(R.string.mb_kind_music) to runs.music, stringResource(R.string.mb_kind_objects) to runs.objects,
        stringResource(R.string.device_chat_model) to runs.chat,
    )
    BoxWithConstraints {
        // ⚠ Two beside each other only where every name has its room on ONE line: "Изображения" broke in the middle of the word.
        val words = rememberTextMeasurer()
        val style = small()
        val widest = with(LocalDensity.current) { kinds.maxOf { words.measure(it.first, style, maxLines = 1).size.width }.toDp() }
        val two = widest + TICK + TICK_GAP + Space.m + Space.s <= (maxWidth - Space.s) / 2
        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for (row in kinds.chunked(if (two) 2 else 1)) Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for ((name, on) in row) Kind(name, on, Modifier.weight(1f))
                // ⚠ The last one alone keeps its half.
                if (two && row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
    }
}

private val TICK = 14.dp
private val TICK_GAP = 6.dp

/** ⭐ One kind, with its tick, or grey with a cross. */
@Composable
private fun Kind(name: String, on: Boolean, modifier: Modifier) {
    val said = stringResource(if (on) R.string.device_supported else R.string.cannot_run_it)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier.semantics(mergeDescendants = true) { stateDescription = said },
        shape = RoundedCornerShape(Radius.badge), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.heightIn(min = 32.dp).padding(start = Space.m, end = Space.s, top = Space.xs, bottom = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(TICK_GAP), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (on) Icons.Filled.Check else Icons.Filled.Close, contentDescription = null, tint = if (on) MaterialTheme.studio.success else quiet, modifier = Modifier.size(TICK))
            Text(name, style = small(), color = if (on) MaterialTheme.colorScheme.onSurface else quiet)
        }
    }
}
