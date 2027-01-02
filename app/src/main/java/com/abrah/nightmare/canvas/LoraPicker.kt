package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.StudioTextField
import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import com.abrah.nightmare.ui.StudioButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle

/**
 * ⭐⭐⭐ **Pick LoRAs by tapping them, and set each one's strength on a slider.**
 *
 * The `loras` param shipped as free text (1.5.557) with its own format in a
 * hint — which works and is the wrong control: a name is typed from memory, a
 * strength has no bounds, and the one thing the app knows for certain — WHICH
 * FILES ARE ACTUALLY THERE — was not on screen. The user's call, 2026-09-21.
 *
 * ⚠⚠ **A named-but-missing LoRA is SHOWN, not dropped.** A workflow that came
 * from another phone names files this one does not have, and silently hiding
 * them would leave a graph that refuses at Run naming a LoRA the sheet swore
 * was not in it. Same rule as a flow this phone cannot run (`CLAUDE.md`):
 * shown, marked, and refusing is recoverable — hidden is not.
 *
 * ⚠ Writes LIVE, with no confirm button. Every other knob in the inspector
 * commits as you touch it; a picker that needed an OK would be the one control
 * where backing out means something different.
 */
@Composable
fun LoraPicker(
    installed: List<Pair<String, Long>>,
    spec: String,
    onSet: (String) -> Unit,
    onDismiss: () -> Unit,
    /**
     * ⭐⭐⭐ **Import a `.safetensors` from HERE.** Null hides the button —
     * a golden draws the content with no Activity to launch a picker from.
     *
     * ⚠⚠ Asked for 2026-09-22: the empty state said "import one on the
     * Settings tab", which is a screen away, behind the gear, past the theme
     * and the battery rows — and it is the one moment a person is certain they
     * want a LoRA. A hint that names another screen is a hint that could have
     * been a button.
     */
    onImport: (() -> Unit)? = null,
    /**
     * ⭐⭐ "Search online" — the LoRA browser (`docs/LORA-BROWSER.md`), on this
     * node's family. Null hides it: a golden, or a family it does not serve.
     */
    onBrowse: (() -> Unit)? = null,
    /** ⭐ Each LoRA's note ([com.abrah.nightmare.LoraNotes]), by file name. */
    notes: Map<String, String> = emptyMap(),
    /** ⭐ Save one note. Null hides the ⋮ — a golden has no folder to write to. */
    onSaveNote: ((name: String, note: String) -> Unit)? = null,
    /**
     * ⭐ Append text to the prompt wired into this sampler. Null = no prompt node
     * to append to; the button is then DIMMED and says why (`docs/UI.md` §8.18).
     */
    onAddToPrompt: ((String) -> Unit)? = null,
    /** ⭐ Replace that prompt's text with the trigger words; null exactly when [onAddToPrompt] is. */
    onReplacePrompt: ((String) -> Unit)? = null,
    /**
     * ⭐⭐ Delete the file from `_loras` — the SAME `HarnessViewModel.deleteLora`
     * Settings → Add-ons calls, behind the same [ConfirmDeleteLora]. Null hides it.
     */
    onDelete: ((String) -> Unit)? = null,
    /** ⭐ Each file's date and base ([com.abrah.nightmare.LoraLibrary]); null = names and sizes only. */
    library: List<com.abrah.nightmare.LoraLibrary.Item>? = null,
    /** ⭐ The base this node takes — its filter chip comes first. */
    nodeBase: com.abrah.nightmare.LoraLibrary.Base? = null,
    /** ⭐ LoRAs are hit and miss on this family ([com.abrah.nightmare.LoraSources.Target.experimental]). */
    experimental: Boolean = false,
    /** ⭐ This family takes a negative weight ([LoraSpec.MIN_NEGATIVE]): the DiT engine, not the SD templates. */
    allowNegative: Boolean = false,
) {
    com.abrah.nightmare.ui.StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.loras_title)) },
        text = {
            LoraPickerContent(installed, spec, onSet, onImport, notes, onSaveNote, onAddToPrompt, onReplacePrompt, onDelete, library, nodeBase, experimental, allowNegative)
        },
        // ⭐ Search online sits beside Files: both are ways to get a LoRA in, on one row of two
        // halves, and Done full width under them ([com.abrah.nightmare.ui.DialogButtonStack]: three
        // contained buttons do not fit one row).
        // ⭐ FILES, not "Add" — it opens the file browser, and "Add" read as adding the
        // LoRA to the node (the user's call, 2026-10-08). The same word as `FilesButton`.
        confirmButton = {
            com.abrah.nightmare.ui.DialogButtonStack {
                if (onImport != null || onBrowse != null) Row(horizontalArrangement = Arrangement.spacedBy(com.abrah.nightmare.ui.Space.s)) {
                    // ⭐ The folder icon tile ([FilesButton]), as everywhere a file is picked.
                    onImport?.let { FilesButton(it) }
                    onBrowse?.let {
                        com.abrah.nightmare.ui.StudioOutlinedButton(onClick = it, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.lb_open))
                        }
                    }
                }
                StudioButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.crop_done)) }
            }
        },
    )
}

/**
 * ⭐ "A LoRA on this model can make a render noticeably slower" — FLUX.2, Z-Image, Qwen 2.1 and Krea 2.
 * Was "experimental" (2026-10-13); softened 2026-10-27, the user: DiT LoRAs confirmed working. ONE line
 * for the node's picker and the Get LoRAs browser. ⚠ Not [com.abrah.nightmare.ui.ErrorNotice]:
 * nothing failed; a caution is information.
 */
@Composable
internal fun ExperimentalLoraNote(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.lora_experimental),
        style = com.abrah.nightmare.ui.NoteTextStyle,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/**
 * ⭐ The dialog's content, separate so a golden can draw it — an [AlertDialog]
 * is a window of its own and a screenshot test cannot reach inside one. Same
 * split, for the same reason, as [NodePaletteContent].
 */
@Composable
fun LoraPickerContent(
    installed: List<Pair<String, Long>>,
    spec: String,
    onSet: (String) -> Unit,
    onImport: (() -> Unit)? = null,
    notes: Map<String, String> = emptyMap(),
    onSaveNote: ((name: String, note: String) -> Unit)? = null,
    onAddToPrompt: ((String) -> Unit)? = null,
    onReplacePrompt: ((String) -> Unit)? = null,
    onDelete: ((String) -> Unit)? = null,
    library: List<com.abrah.nightmare.LoraLibrary.Item>? = null,
    nodeBase: com.abrah.nightmare.LoraLibrary.Base? = null,
    experimental: Boolean = false,
    allowNegative: Boolean = false,
) {
    // ⚠ Seeded from the param and re-seeded when it changes, so the sheet shows
    // what the node actually carries rather than a copy that drifted.
    var chosen by remember(spec) { mutableStateOf(LoraSpec.parse(spec)) }

    fun commit(next: List<LoraSpec.Entry>) {
        chosen = next
        onSet(LoraSpec.format(next))
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    // ⭐ The bases set by hand in this sheet apply at once, over what the caller read.
    var overrides by remember { mutableStateOf(com.abrah.nightmare.LoraLibrary.baseOverrides(ctx)) }
    // ⭐ GitHub #36: the folders LoRAs were put in (the ⋮), and which are open. Closed by default:
    // folders are for a long list, and a long list is what they tidy away.
    var folders by remember { mutableStateOf(com.abrah.nightmare.LoraLibrary.folders(ctx)) }
    var openFolders by remember { mutableStateOf(emptySet<String>()) }
    val items = (library ?: installed.map { com.abrah.nightmare.LoraLibrary.Item(it.first, it.second, 0L, com.abrah.nightmare.LoraLibrary.Base.OTHER) })
        .map { it.copy(base = overrides[it.name] ?: it.detected) }

    // ⭐ Which LoRA's note is open, if any; which one is being deleted.
    var noting by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    // ⭐ Which LoRA's weight is being typed (GitHub #51).
    var typing by remember { mutableStateOf<String?>(null) }
    typing?.let { name ->
        val entry = chosen.firstOrNull { it.name == name }
        if (entry == null) typing = null
        else LoraWeightDialog(entry.strength, allowNegative, onDismiss = { typing = null }) { w ->
            com.abrah.nightmare.LoraLibrary.rememberWeight(ctx, name, w)
            commit(chosen.map { if (it.name == name) it.copy(strength = w) else it })
            typing = null
        }
    }
    noting?.let { name ->
        val item = items.firstOrNull { it.name == name }
        LoraNoteDialog(
            name = name,
            note = notes[name].orEmpty(),
            base = item?.base,
            detected = item?.detected,
            onSetBase = { b ->
                com.abrah.nightmare.LoraLibrary.setBase(ctx, name, b)
                overrides = com.abrah.nightmare.LoraLibrary.baseOverrides(ctx)
            },
            folder = folders[name],
            folderChoices = com.abrah.nightmare.LoraLibrary.foldersFor(items, folders, item?.base),
            onSetFolder = { fo ->
                com.abrah.nightmare.LoraLibrary.setFolder(ctx, name, fo)
                folders = com.abrah.nightmare.LoraLibrary.folders(ctx)
                fo?.let { openFolders = openFolders + it.trim() }
            },
            onSave = { onSaveNote?.invoke(name, it) },
            onAddToPrompt = onAddToPrompt,
            onReplacePrompt = onReplacePrompt,
            onDelete = onDelete?.let { { deleting = name } },
            onDismiss = { noting = null },
        )
    }
    deleting?.let { name ->
        ConfirmDeleteLora(
            name,
            onConfirm = {
                noting = null
                // ⚠ Unticked on THIS node too: deleting a LoRA from the node
                // that uses it means "not this one", and leaving it named would
                // only make the next Run refuse.
                if (chosen.any { it.name == name }) commit(chosen.filterNot { it.name == name })
                onDelete?.invoke(name)
            },
            onDismiss = { deleting = null },
        )
    }

    // ⚠⚠ Chosen ones FIRST and in their own order, then everything else
    // alphabetically. The order in the param is the order the engine applies
    // them in, so re-sorting the list would silently re-sort the stack.
    // ⭐⭐ The library view (a user, 2026-10-09: "sorting like ComfyUI's LoRA Manager"): sort by
    // name / newest / most used / size, filter by base model and by name, favourites first.
    // ⚠⚠ The CHOSEN ones stay first and in their own order, whatever the sort and filter: the order
    // in the param is the order the engine applies them in, and a LoRA that is on must stay visible.
    var sort by remember { mutableStateOf(com.abrah.nightmare.LoraLibrary.Sort.NAME) }
    var base by remember { mutableStateOf<com.abrah.nightmare.LoraLibrary.Base?>(null) }
    var query by remember { mutableStateOf("") }
    var favourites by remember { mutableStateOf(com.abrah.nightmare.LoraLibrary.favourites(ctx)) }
    val uses = remember { com.abrah.nightmare.LoraLibrary.uses(ctx) }
    val fits = com.abrah.nightmare.LoraLibrary.Base.takenBy(nodeBase)
    val bases = items.map { it.base }.distinct().sortedBy { b -> fits.indexOf(b).let { if (it >= 0) it - fits.size else b.ordinal } }
    val arranged = com.abrah.nightmare.LoraLibrary.arrange(items, sort, base, query, favourites, uses)
    val installedNames = items.map { it.name }.toSet()
    val rows = chosen.map { it.name }.distinct() + arranged.map { it.name }.filter { name -> chosen.none { it.name == name } }
    val sizes = items.associate { it.name to it.bytes }
    val baseOf = items.associate { it.name to it.base }

    // ⚠⚠ Only when the PHONE has none (Saved #8445, a screen video): it tested the FILTERED rows, so a search with no match
    // (one pinyin letter was enough) swapped the whole sheet, search box and all, for "no LoRAs on this phone yet", and
    // the only way back was to close it. A filter with no match now says so under the box.
    if (items.isEmpty() && chosen.isEmpty()) {
        Text(
            // ⚠ It names the button below it rather than another screen. The
            // Settings tab still imports; it is no longer the only way.
            if (onImport != null) stringResource(R.string.lora_none_add)
            else stringResource(R.string.lora_none_settings),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (experimental) ExperimentalLoraNote(Modifier.fillMaxWidth())
        // ⭐ The controls, once there is something to sort.
        if (items.size >= 2) {
            // ⚠ The sort menu OUTSIDE the scrolling chips: its label is weighted, and inside a
            // horizontal scroll it was measured to nothing (the golden showed a bare arrow).
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                com.abrah.nightmare.ui.PillMenu(
                    com.abrah.nightmare.LoraLibrary.Sort.entries, sort,
                    { stringResource(sortLabel(it)) },
                ) { sort = it }
                if (bases.size > 1) Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.abrah.nightmare.ui.Pill(stringResource(R.string.lora_base_all), base == null) { base = null }
                    for (b in bases) com.abrah.nightmare.ui.Pill(b.label, base == b) { base = if (base == b) null else b }
                }
            }
            if (items.size >= 8) {
                StudioTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text(stringResource(R.string.lora_search_installed)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (rows.isEmpty()) Text(
            stringResource(R.string.lora_no_match),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // ⭐⭐ GitHub #36: the chosen LoRAs first (their order is the engine's), then the folders,
        // then the LoRAs in no folder. ⚠ Flat while searching: a match inside a closed folder must show.
        val chosenRows = rows.filter { name -> chosen.any { it.name == name } }
        val rest = rows.filter { name -> chosen.none { it.name == name } }
        val (groups, loose) = if (query.isBlank()) com.abrah.nightmare.LoraLibrary.grouped(rest, folders)
        else emptyList<Pair<String, List<String>>>() to rest
        val loraRow: @Composable (String) -> Unit = { name ->
            val entry = chosen.firstOrNull { it.name == name }
            val missing = name !in installedNames
            // ⭐ Violet Studio: each LoRA a card; a chosen one tinted with a violet edge, its
            // strength inside it (the actual 0–2 range, 1.0 at the middle).
            com.abrah.nightmare.ui.StudioCard(selected = entry != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = entry != null,
                    onCheckedChange = { on ->
                        // ⭐ GitHub #210: off and on again keeps the weight ([com.abrah.nightmare.LoraLibrary.lastWeight]).
                        // ⚠ Within what THIS node takes: a negative one from a DiT is not a weight on SD.
                        val weight = com.abrah.nightmare.LoraLibrary.lastWeight(ctx, name)?.takeIf { it in LoraSpec.typedRange(allowNegative) }
                        if (on) com.abrah.nightmare.LoraLibrary.markUsed(ctx, name)
                        else entry?.let { com.abrah.nightmare.LoraLibrary.rememberWeight(ctx, name, it.strength) }
                        commit(
                            if (on) chosen + LoraSpec.Entry(name, weight ?: LoraSpec.FULL)
                            else chosen.filterNot { it.name == name },
                        )
                    },
                )
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyMedium)
                    baseOf[name]?.takeIf { it != com.abrah.nightmare.LoraLibrary.Base.OTHER }?.let { b ->
                        Text(b.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(
                        // ⚠ The MB is why the size is carried at all: an
                        // adapter is tens of megabytes and a merged checkpoint
                        // is gigabytes, and someone who picked the wrong file
                        // sees it here rather than at Run.
                        if (missing) stringResource(R.string.lora_missing)
                        else stringResource(R.string.device_mb, (sizes[name] ?: 0L) shr 20),
                        style = NoteTextStyle,
                        color = if (missing) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // ⭐⭐ ⋮ = this LoRA's note. A dot beside it says one exists, so
                // the LoRAs that have a recipe written down are findable at a
                // glance (the mockup's indicator).
                // ⚠ Not on a missing file: there is nothing to note or delete.
                // ⭐ Favourite: the app's one star, its colour the state (`PictureActions`).
                if (!missing) {
                    val fav = name in favourites
                    HintIconButton(onClick = {
                        com.abrah.nightmare.LoraLibrary.setFavourite(ctx, name, !fav)
                        favourites = com.abrah.nightmare.LoraLibrary.favourites(ctx)
                    }, hint = stringResource(if (fav) R.string.lora_cd_unfavourite else R.string.lora_cd_favourite, name), modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = if (fav) MaterialTheme.studio.warning else MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (onSaveNote != null && !missing) {
                    if (!notes[name].isNullOrBlank()) {
                        Box(
                            Modifier.size(6.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                    HintIconButton(onClick = { noting = name }, hint = stringResource(R.string.lora_cd_note, name), modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // ⚠ Only for a LoRA that is ON. A slider under an unticked row is a
            // control for a thing that will not happen.
            if (entry != null) {
                // ⭐⭐ GitHub #210, the jumping slider: the finger moves THIS, unrounded, and the node is written once, when it lifts.
                // Every 0.05 used to rewrite the whole graph and come back, rounded, as the thumb's own position.
                var drag by remember(name) { mutableStateOf<Float?>(null) }
                val shown = drag?.let { LoraSpec.snapped(it.toDouble(), allowNegative) } ?: entry.strength
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Slider(
                        value = drag ?: entry.strength.toFloat(),
                        onValueChange = { v -> drag = v },
                        onValueChangeFinished = {
                            // ⚠ Snapped to the step before it is stored, so the
                            // string never carries a float's tail — `0.8500001`
                            // is not a strength anyone typed.
                            drag?.let { v ->
                                val snapped = LoraSpec.snapped(v.toDouble(), allowNegative)
                                com.abrah.nightmare.LoraLibrary.rememberWeight(ctx, name, snapped)
                                commit(chosen.map { if (it.name == name) it.copy(strength = snapped) else it })
                            }
                            drag = null
                        },
                        valueRange = LoraSpec.range(allowNegative).let { it.start.toFloat()..it.endInclusive.toFloat() },
                        // ⚠⚠ **No `steps`, so no TICKS.** Passing the step count
                        // makes Material draw a mark per stop — forty of them
                        // across a phone-width slider, which came out as a
                        // barcode and was the only ticked slider in the app.
                        // Not one [SliderRow] in the inspector passes `steps`
                        // either. The quantising happens above, on the VALUE,
                        // which is the half that actually matters.
                        modifier = Modifier.weight(1f),
                    )
                    // ⭐ GitHub #51: tap the weight to type it (0.35, -0.5, 1.25), [LoraWeightDialog].
                    com.abrah.nightmare.ui.MetaPill(modifier = Modifier.padding(start = 8.dp).clickable { typing = name }) {
                        // ⚠⚠ As wide as the widest weight a drag shows, always. The pill took its number's width ("1", "0.55"), the
                        // slider beside it takes what is left, so each step moved the track under a still finger, which moved the
                        // value, which moved the track (#210, the reporter's video).
                        Box(Modifier.padding(end = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                if (allowNegative) "-0.00" else "0.00", style = com.abrah.nightmare.ui.metaValueStyle(),
                                modifier = Modifier.alpha(0f).clearAndSetSemantics { },
                            )
                            Text(LoraSpec.number(shown), style = com.abrah.nightmare.ui.metaValueStyle())
                        }
                    }
                }
            }
            }
        }
        for (name in chosenRows) loraRow(name)
        for ((folder, names) in groups) {
            val isOpen = folder in openFolders
            LoraFolderHeader(folder, names.size, isOpen) { openFolders = if (isOpen) openFolders - folder else openFolders + folder }
            if (isOpen) for (name in names) loraRow(name)
        }
        for (name in loose) loraRow(name)
    }
}

/**
 * ⭐ A LoRA folder's row: an arrow, its name and how many it holds; a tap opens or closes it (GitHub #36).
 * ⚠ The ONE folder header: the node's picker and Settings, LoRAs both call it (GitHub #137).
 */
@Composable
internal fun LoraFolderHeader(folder: String, count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = stringResource(R.string.lora_cd_folder, folder), onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.lora_folder_count, folder, count),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/**
 * ⭐⭐ One LoRA's note: trigger words on the first line, then whatever helps —
 * strength, sampler, what it is good for. Copy takes the whole note; "Add to
 * prompt" appends the first line to the prompt wired into this sampler.
 *
 * ⚠⚠ SAVED ON CLOSE, however it closes — Done, back, or a tap outside. A
 * field the user typed into and then dismissed must not silently discard what
 * they typed (the inspector's own rule, [NodeInspector]).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LoraNoteDialog(
    name: String,
    note: String,
    onSave: (String) -> Unit,
    onAddToPrompt: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    /** ⭐ Replace the wired prompt with the trigger words — beside "Add to prompt", same rules. */
    onReplacePrompt: ((String) -> Unit)? = null,
    /** ⭐ Opens [ConfirmDeleteLora]; null hides Delete. */
    onDelete: (() -> Unit)? = null,
    /** ⭐ The model family it is filed under, and what its header says; null hides the row. */
    base: com.abrah.nightmare.LoraLibrary.Base? = null,
    detected: com.abrah.nightmare.LoraLibrary.Base? = null,
    /** ⭐ Set it by hand; null = back to the header's (Telegram #6322: Krea 2 / Z-Image LoRAs unsorted). */
    onSetBase: ((com.abrah.nightmare.LoraLibrary.Base?) -> Unit)? = null,
    /** ⭐ GitHub #36: the folder it is in, the folders its family already has, and the setter (null hides the row). */
    folder: String? = null,
    folderChoices: List<String> = emptyList(),
    onSetFolder: ((String?) -> Unit)? = null,
) {
    var text by remember(name) { mutableStateOf(note) }
    // ⭐ A new folder's name, while it is being typed; null when the field is closed.
    var newFolder by remember(name) { mutableStateOf<String?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun close() {
        if (text != note) onSave(text)
        onDismiss()
    }
    fun toast(msg: String) =
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
    com.abrah.nightmare.ui.StudioDialog(
        ownScroll = true,
        onDismissRequest = ::close,
        title = { Text(name, style = MaterialTheme.typography.titleMedium) },
        text = {
            // ⚠ Scrolls: an AlertDialog does not scroll its own text slot (as [BatchSheet]).
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 10,
                    placeholder = {
                        Text(
                            stringResource(R.string.lora_note_hint),
                            style = NoteTextStyle,
                        )
                    },
                )
                // ⭐ Which model it is for: Auto (what the header says) or a family by hand.
                if (onSetBase != null && detected != null) {
                    Text(stringResource(R.string.lora_model_family), style = MaterialTheme.typography.labelMedium)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val manual = base != null && base != detected
                        com.abrah.nightmare.ui.Pill(stringResource(R.string.lora_base_auto, detected.label), !manual) { onSetBase(null) }
                        for (b in com.abrah.nightmare.LoraLibrary.Base.entries) {
                            if (b == com.abrah.nightmare.LoraLibrary.Base.OTHER) continue
                            com.abrah.nightmare.ui.Pill(b.label, manual && base == b) { onSetBase(b) }
                        }
                    }
                }
                // ⭐ GitHub #36: which folder it sits in. The files stay where they are.
                if (onSetFolder != null) {
                    Text(stringResource(R.string.lora_folder), style = MaterialTheme.typography.labelMedium)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        com.abrah.nightmare.ui.Pill(stringResource(R.string.lora_folder_none), folder == null) { onSetFolder(null) }
                        for (fo in (folderChoices + listOfNotNull(folder)).distinct()) {
                            com.abrah.nightmare.ui.Pill(fo, folder == fo) { onSetFolder(fo) }
                        }
                        com.abrah.nightmare.ui.Pill(stringResource(R.string.lora_folder_new), newFolder != null) { newFolder = newFolder?.let { null } ?: "" }
                    }
                    newFolder?.let { typed ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StudioTextField(
                                value = typed,
                                onValueChange = { newFolder = it },
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.lora_folder_name_hint), style = NoteTextStyle) },
                                modifier = Modifier.weight(1f),
                            )
                            StudioTextButton(
                                enabled = typed.isNotBlank(),
                                onClick = { onSetFolder(typed.trim()); newFolder = null },
                            ) { Text(stringResource(R.string.lora_folder_add)) }
                        }
                    }
                }
                val trigger = com.abrah.nightmare.LoraNotes.trigger(text)
                // ⭐ A FlowRow: three buttons do not fit one dialog-wide row.
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StudioOutlinedButton(
                        enabled = text.isNotBlank(),
                        onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(text.trim()))
                            toast(ctx.getString(R.string.lora_note_copied))
                        },
                    ) { Text(stringResource(R.string.err_copy)) }
                    // ⚠ DIMMED, never removed, and it says why (`docs/UI.md`
                    // §8.18): the row must not change shape with the graph.
                    // ⭐ Add appends; Replace swaps the whole prompt for the
                    // trigger words (asked for 2026-10-07). No confirm on Replace:
                    // replacing is the button's whole meaning.
                    for ((label, act, done) in listOf(
                        Triple(stringResource(R.string.lora_add_prompt), onAddToPrompt, R.string.lora_added_prompt),
                        Triple(stringResource(R.string.lora_replace_prompt), onReplacePrompt, R.string.lora_prompt_replaced),
                    )) {
                        StudioOutlinedButton(
                            enabled = trigger != null,
                            onClick = {
                                val t = trigger ?: return@StudioOutlinedButton
                                if (act == null) {
                                    toast(ctx.getString(R.string.lora_no_prompt))
                                } else {
                                    act(t)
                                    toast(ctx.getString(done, t))
                                }
                            },
                            modifier = if (act == null) Modifier.alpha(0.38f) else Modifier,
                        ) { Text(label) }
                    }
                }
            }
        },
        // ⚠ Delete in the dismiss slot, left of Done — destructive left,
        // primary right (`docs/UI.md` §8.1). It asks first ([ConfirmDeleteLora]).
        dismissButton = onDelete?.let {
            {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = it, colors = com.abrah.nightmare.ui.dangerOutlinedColors()) {
                    Text(androidx.compose.ui.res.stringResource(com.abrah.nightmare.R.string.delete))
                }
            }
        },
        confirmButton = { StudioButton(onClick = ::close) { Text(stringResource(R.string.crop_done)) } },
    )
}

/**
 * ⭐ "Delete <LoRA>?" — ONE confirm for both places a LoRA file is deleted
 * (Settings → Add-ons and the node's ⋮), so the two name the same cost (§8.2).
 */
@Composable
fun ConfirmDeleteLora(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    com.abrah.nightmare.ui.ConfirmDelete(
        title = stringResource(R.string.lora_delete_title, name),
        body = stringResource(R.string.lora_delete_body),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

private fun sortLabel(s: com.abrah.nightmare.LoraLibrary.Sort): Int = when (s) {
    com.abrah.nightmare.LoraLibrary.Sort.NAME -> R.string.lora_sort_name
    com.abrah.nightmare.LoraLibrary.Sort.NEWEST -> R.string.lora_sort_newest
    com.abrah.nightmare.LoraLibrary.Sort.MOST_USED -> R.string.lora_sort_used
    com.abrah.nightmare.LoraLibrary.Sort.SIZE -> R.string.lora_sort_size
}

/**
 * ⭐ GitHub #51: a LoRA's weight TYPED, for the value a slider cannot land on (0.35, -0.5, 1.25). Kept to two
 * decimals and to the family's range ([LoraSpec.typed]); Set stays dimmed while the text is not a number.
 * ⚠ Untested as a dialog: a text field in a dialog window never idles under Robolectric (bisected 2026-10-17:
 * the field alone and the dialog alone render, the pair times out), so its rules live in [LoraSpec.typed] and
 * `LoraSpecTest` pins those. Checked on the phone.
 */
@Composable
internal fun LoraWeightDialog(
    current: Double,
    allowNegative: Boolean,
    onDismiss: () -> Unit,
    onSet: (Double) -> Unit,
) {
    var text by remember { mutableStateOf(LoraSpec.number(current)) }
    val parsed = LoraSpec.typed(text, allowNegative)
    val range = LoraSpec.typedRange(allowNegative)
    com.abrah.nightmare.ui.StudioDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lora_weight_title)) },
        text = {
            StudioTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                supportingText = {
                    Text(
                        stringResource(
                            if (allowNegative) R.string.lora_weight_range_negative else R.string.lora_weight_range,
                            LoraSpec.number(range.start), LoraSpec.number(range.endInclusive),
                        ),
                    )
                },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            StudioButton(onClick = { parsed?.let(onSet) }, enabled = parsed != null) { Text(stringResource(R.string.lora_weight_set)) }
        },
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
