package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.canvas.Recipe
import com.abrah.nightmare.canvas.SavedWorkflow

/**
 * Recommended graphs, and the user's own.
 *
 * ⭐ The point of the split: a person opening this app for the first time should
 * find a working img2img graph rather than have to wire one. `RECIPES` are
 * built-ins that always open; the saved list is whatever they kept.
 */
@Composable
fun WorkflowsScreen(
    recipes: List<Recipe>,
    saved: List<SavedWorkflow>,
    error: String?,
    onDismissError: () -> Unit = {},
    onOpenRecipe: (Recipe) -> Unit,
    onOpenSaved: (String) -> Unit,
    onDeleteSaved: (String) -> Unit,
    onRenameSaved: (String, String) -> Unit = { _, _ -> },
    /** Why a flow (first) cannot be given a name (second), or null: the store's rule. */
    renameError: (String, String) -> String? = { _, _ -> null },
    /** ⭐ Hand a saved flow to another app, as importable JSON. */
    onShareSaved: (String) -> Unit = {},
    /**
     * ⭐ What this phone can run, for the per-flow gate ([Recipe.runsOnDevice]).
     *
     * ⚠ A parameter rather than a [com.abrah.nightmare.DeviceProbe] call in
     * the body, so a golden can draw both sides of the gate without a device.
     */
    caps: com.abrah.nightmare.DeviceProbe.Caps = com.abrah.nightmare.DeviceProbe.caps(),
    modifier: Modifier = Modifier,
) {
    // ⚠ The name being edited, and the one being deleted. Local: an
    // unanswered dialog is not something to persist.
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    // ⭐ The search is one for both lists; [section] is what the Category list is set to, null for all.
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    // ⚠ No header and no `statusBarsPadding`: [LibraryScreen] owns both, since
    // this is a TAB now rather than a whole screen. A second inset would
    // double it, and a second header would sit under the tab row.
    Column(modifier.fillMaxSize()) {
        if (error != null) {
            ErrorNotice(error, Modifier.padding(top = 8.dp), reportable = true, onClose = onDismissError, wide = com.abrah.nightmare.GpuSteps.says(androidx.compose.ui.platform.LocalContext.current, error))
        }

        // ⭐⭐ Recommended and Saved as SUB-TABS — the same pills Models uses
        // for its families ([SwipeTabs]), the user's call 2026-09-17. One list
        // with two section headings put every saved flow below every recipe,
        // so the list a returning user wants was always the one scrolled to.
        SwipeTabs(
            labels = listOf(
                stringResource(R.string.flows_recommended),
                stringResource(R.string.flows_saved),
            ),
            modifier = Modifier.padding(top = if (LocalSheetHead.current != null) 0.dp else 8.dp),
            head = LocalSheetHead.current,
            edge = 0.dp,
            browser = true,
        ) { page ->
            val names = recipes.associateWith { r -> r.labelRes?.let { stringResource(it) } ?: r.label }
            val groups = recipes.mapNotNull { it.section }.distinct().associateWith { sectionLabel(it) }
            val words = longestWord(names.values.toList())
            val oneLine = LocalSheetHead.current != null
            LazyColumn(
                // ⚠ No `navigationBarsPadding()` here any more: [LibraryScreen]
                // applies it for all three tabs, and both would double it.
                Modifier.fillMaxWidth().padding(top = 8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalSheetTail.current),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (page == 0) {
                    // ⭐⭐ One CARD per section ([Recipe.section]: Pictures, Faces, Advanced, Edit, Video), the user's
                    // call 2026-10-23; a run of recipes sharing one is a section, so the list's cost order holds.
                    val list = flowRows(recipes, groups)
                    val picked = pickedOf(list, section)
                    browserTop(oneLine, query, { query = it }, R.string.flows_search_hint, R.string.mb_tool_kind, list, picked, { section = it })
                    val shown = flowsShown(recipes, picked, query, names, groups)
                    if (shown.isEmpty()) item { NoFlow() }
                    val sections = shown.fold(mutableListOf<MutableList<Recipe>>()) { acc, r ->
                        if (acc.lastOrNull()?.first()?.section == r.section) acc.last().add(r) else acc.add(mutableListOf(r))
                        acc
                    }
                    items(sections, key = { "s-${it.first().id}" }) { run ->
                        PanelCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(PANEL_PAD), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                run.first().section?.let {
                                    Text(sectionLabel(it), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.studio.accentText)
                                }
                                for (r in run) {
                                    // ⭐ The CARD opens it. An "Open" button beside a row whose
                                    // only purpose is to be opened is a second target for one
                                    // intent -- and on a phone the card is the bigger, easier one.
                                    //
                                    // ⭐⭐⭐ …unless this phone cannot run it. A flow
                                    // needing an arch this chip does not have is drawn dimmed,
                                    // is not clickable, and says why — the Models tab's
                                    // "Unsupported" treatment for a whole flow
                                    // ([Recipe.runsOnDevice]).
                                    val ok = r.runsOnDevice(caps)
                                    RecipeCard(r, ok, caps, words) { onOpenRecipe(r) }
                                }
                            }
                        }
                    }
                } else {
                    if (saved.isEmpty()) {
                        item {
                            Text(
                                // ⚠ Says how, not just that it is empty. "No saved
                                // workflows" tells a user nothing they cannot see.
                                // ⚠ And it names where Save actually IS: this screen no
                                // longer has one, so copy pointing at a button on this
                                // screen would send the user looking for it here.
                                stringResource(R.string.flows_empty_saved),
                                style = NoteTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else browserTop(oneLine, query, { query = it }, R.string.flows_search_hint)
                    val kept = saved.filter { matchesWords(it.name, query) }
                    if (saved.isNotEmpty() && kept.isEmpty()) item { NoFlow() }
                    items(kept, key = { "s-${it.name}" }) { w ->
                        // ⭐ Tap the card to open, as with a recipe.
                        //
                        // ⚠⚠ The rename and delete icons stay ICONS inside it and keep
                        // their own click targets. Delete already asks first, which is
                        // what makes a destructive control safe to sit on a surface
                        // that is itself tappable -- it deleted a workflow on a single
                        // mis-tap once, and that is the fix that has to hold here.
                        Card(
                            Modifier.fillMaxWidth().clickable { onOpenSaved(w.name) },
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    w.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // ⭐ Rename. A saved graph accumulates meaning as it
                                    // is worked on, and the name chosen in the first
                                    // thirty seconds is rarely the one that fits.
                                    HintIconButton(onClick = { renaming = w.name }, hint = stringResource(R.string.flows_cd_rename, w.name)) {
                                        Icon(
                                            Icons.Filled.Create,
                                            contentDescription = null,
                                        )
                                    }
                                    // ⭐ Share the flow as the same JSON the Import
                                    // button accepts — so what you send is what someone
                                    // else can open, with no second format.
                                    HintIconButton(onClick = { onShareSaved(w.name) }, hint = stringResource(R.string.flows_cd_share, w.name)) {
                                        // ⚠ The share ARROW. The node-graph glyph means
                                        // OPEN a flow (Results, the user's swap
                                        // 2026-09-11) — here it meant Share, one tab away.
                                        Icon(
                                            com.abrah.nightmare.ui.ShareIcon,
                                            contentDescription = null,
                                        )
                                    }
                                    // ⚠⚠ Behind a confirm now. This deleted a workflow on
                                    // a single mis-tap, next to "open", with no undo and
                                    // no trace on disk.
                                    HintIconButton(onClick = { deleting = w.name }, hint = stringResource(R.string.flows_cd_delete, w.name)) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // ⚠ No Import card: a flow is imported with the "+" in the sheet's header, as a model is
                // (`LibraryScreen` flowsAction, the user's call 2026-10-23).
            }
        }
    }

    renaming?.let { from ->
        NameDialog(
            title = stringResource(R.string.flows_rename_title, from),
            initial = from,
            confirm = stringResource(R.string.flows_rename),
            onDismiss = { renaming = null },
            onConfirm = { onRenameSaved(from, it); renaming = null },
            validate = { renameError(from, it) },
        )
    }

    deleting?.let { name ->
        ConfirmDelete(
            title = stringResource(R.string.flows_delete_title, name),
            // ⚠ Names what goes and what does not (`docs/UI.md` §7.5) — "this
            // cannot be undone" alone is the ceremony that rule forbids.
            body = stringResource(R.string.flows_delete_body),
            onConfirm = { onDeleteSaved(name) },
            onDismiss = { deleting = null },
        )
    }
}

/** ⚠ Pure: the Category list of the recommended flows, the sections that exist ([groups]: each one's name) with how many flows each has. */
internal fun flowRows(recipes: List<Recipe>, groups: Map<String, String>): List<FilterRow> =
    listOf(FilterRow(null, recipes.size) { stringResource(R.string.flows_all) }) +
        groups.map { (id, name) -> FilterRow(id, recipes.count { it.section == id }) { name } }

/** ⚠ Pure: the flows of [picked] (null: all) that match [query] by their name, in the reader's language or English, or their section's. Their order holds. */
internal fun flowsShown(recipes: List<Recipe>, picked: String?, query: String, names: Map<Recipe, String>, groups: Map<String, String>): List<Recipe> =
    recipes.filter { r ->
        (picked == null || r.section == picked) &&
            searchRank(names[r] ?: r.label, listOfNotNull(r.label, r.section, groups[r.section]).joinToString(" "), query) != null
    }

@Composable
private fun NoFlow() = Text(
    stringResource(R.string.flows_no_match),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(vertical = 16.dp),
)

/**
 * One name, typed into a dialog.
 *
 * ⚠ Shared by save and rename because they are the same question, and two
 * copies of it would drift on the day one of them learns something.
 */
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    /** ⭐ Why a name will not do, or null, said under the field as Save's dialog says it: Rename closed on a refused name and lost it. */
    validate: (String) -> String? = { null },
) {
    var name by remember { mutableStateOf(initial) }
    val why = remember(name) { if (name.isBlank() || name.trim() == initial) null else validate(name) }
    StudioDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                )
                why?.let { Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            StudioButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank() && name.trim() != initial && why == null,
            ) { Text(confirm) }
        },
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * ⭐⭐ A flow, in the Models card's style (the user's call, 2026-10-05):
 * rounded, its name, a chip badge, what it does, and Open on the right.
 * ⚠ The whole card opens it too — the bigger target on a phone. A flow this
 * phone cannot run is dimmed, does not open, and says why ([Recipe.runsOnDevice]).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RecipeCard(
    r: Recipe,
    ok: Boolean,
    caps: com.abrah.nightmare.DeviceProbe.Caps,
    /** [longestWord]: where it does not fit beside the button's word, [OpenFlow] is its arrow alone. */
    words: androidx.compose.ui.unit.Dp,
    onOpen: () -> Unit,
) {
    val fade = if (ok) 1f else 0.45f
    // ⭐ Violet Studio: a plum card with a quiet border, an icon tile naming the kind of flow, the
    // text, and one Open.
    Card(
        Modifier.fillMaxWidth().then(if (ok) Modifier.clickable(onClick = onOpen) else Modifier),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints {
        val wordsFit = openWordsFit(maxWidth, words)
        // ⚠ The narrowest phones, or a long word: no picture before the name, or the name breaks inside a word even beside the arrow alone.
        val tile = maxWidth >= words + 132.dp + 48.dp + 2.dp
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tile) androidx.compose.foundation.layout.Box(
                Modifier.size(48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(recipeIcon(r.id), contentDescription = null, tint = MaterialTheme.studio.accentText.copy(alpha = fade), modifier = Modifier.size(24.dp))
            }
            if (tile) androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
            val name = r.labelRes?.let { stringResource(it) } ?: r.label
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = fade))
                // ⚠ No section badge: the section is the card around this one (its heading). ⚠ No empty row either: the name stood above its (i).
                if (r.minArch > 68) androidx.compose.foundation.layout.Box(Modifier.padding(top = 6.dp)) { Badge(flowChipLabel(r, caps)) }
                if (r.costRes != null) Text(
                    stringResource(r.costRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = fade),
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (!ok) {
                    // ⚠⚠ Names THIS phone, not just the requirement. ⭐ Not a Snapdragon at all: says that (GitHub #85).
                    // ⭐ ...or its RAM, where the chip would do ([com.abrah.nightmare.canvas.flowRefusal]).
                    val why = com.abrah.nightmare.canvas.flowRefusal(r, caps, caps.soc.ifEmpty { stringResource(R.string.flow_this_chip) })
                    Text(
                        stringResource(why.res, *why.args.toTypedArray()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            // ⭐ One column of (i)s down the list, directly left of Open.
            InfoBubble(name, r.aboutOn(caps)?.let { stringResource(it) } ?: r.about, Modifier.padding(end = if (ok) 8.dp else 0.dp))
            // ⭐ On the name's row at every width, as Use on a model's card (2026-12-28: under the name it left room for three flows).
            if (ok) OpenFlow(onOpen, wordsFit)
        }
        }
    }
}

/**
 * ⭐ The longest WORD of these names: names wrap between words, never inside one.
 * ⚠ Measured, not a number: a Russian word is a third longer than an English one, and the font size is the user's.
 */
@Composable
private fun longestWord(names: List<String>): androidx.compose.ui.unit.Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val style = MaterialTheme.typography.titleMedium
    return remember(names, density, style, measurer) {
        // Chinese, Japanese and Korean break between any two characters: no word there sets a width.
        val words = names.flatMap { it.split(' ') }.distinct().filter { w -> w.none { it.code >= 0x2E80 } }
        with(density) { (words.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0).toDp() }
    }
}

/** ⭐ Whether a card this wide holds the longest word, the (i) and the button with its word. The same for every card, so they line up. */
@Composable
private fun openWordsFit(card: androidx.compose.ui.unit.Dp, word: androidx.compose.ui.unit.Dp): Boolean {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val open = with(density) { measurer.measure(stringResource(R.string.flows_open), MaterialTheme.typography.labelLarge, softWrap = false).size.width.toDp() }
    // The row's own: 12 + icon 48 + 12, the (i) 40, 8 before the button, 12 after; the button's: 12 + icon 18 + 4 + 12.
    return card >= word + open + 132.dp + 46.dp + 2.dp
}

@Composable
private fun OpenFlow(onOpen: () -> Unit, words: Boolean) {
    val open = stringResource(R.string.flows_open)
    // ⭐ Only the icon where the word has no room: a hold says it, as on every icon button.
    if (!words) com.abrah.nightmare.ui.HintFilledIconButton(
        onClick = onOpen, hint = open, modifier = Modifier.size(48.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(com.abrah.nightmare.ui.Radius.control),
    ) { Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp)) }
    else com.abrah.nightmare.ui.StudioButton(
        onClick = onOpen, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
    ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
        Text(open)
    }
}

/** ⭐ The icon a recipe's card wears — what kind of flow it is, at a glance (Violet Studio). */
private fun recipeIcon(id: String): androidx.compose.ui.graphics.vector.ImageVector = when (id) {
    "txt2img", "swap_t2i" -> ResultsIcon
    "img2img", "swap_i2i" -> SendToIcon
    "inpaint" -> EraserIcon
    "upscale" -> UpscaleIcon
    "face_edit" -> Icons.Filled.Face
    "animate_portrait" -> Icons.Filled.PlayArrow
    "flux_edit" -> Icons.Filled.Edit
    com.abrah.nightmare.canvas.SNAPREF -> Icons.Filled.Person
    "remove_bg" -> TapObjectIcon
    "t2v", "i2v", "h3_ref", "t2v14", "motion" -> Icons.Filled.PlayArrow
    com.abrah.nightmare.canvas.MUSIC -> MusicIcon
    com.abrah.nightmare.canvas.IMAGE_TO_3D -> ObjectIcon
    else -> FlowsIcon
}

/** ⭐ A music note, drawn here (`material-icons-core` has none; [FlagIcon]'s rule). Material's `music_note` path. */
val MusicIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "MusicNote", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).run {
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser()
                .parsePathString("M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z").toNodes(),
            fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.White),
        )
        build()
    }
}

/** ⭐ A cube: the flow's card and a 3D object's tile in Results. Drawn here, as [MusicIcon]. */
val ObjectIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "Object3d", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).run {
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser()
                .parsePathString("M12 2L3 7v10l9 5 9-5V7zM12 4.3L17.9 7.6 12 10.9 6.1 7.6zM5 9.3l6 3.3v6.6L5 15.8zM13 19.2v-6.6l6-3.3v6.5z").toNodes(),
            fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.White),
            pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
        )
        build()
    }
}

/**
 * ⭐ A recipe section's heading in the reader's language. ⚠ [com.abrah.nightmare.canvas.Recipe.section] stays an id
 * ([com.abrah.nightmare.canvas.ADVANCED]): the list groups by it, so it must not change with the locale.
 */
@Composable
private fun sectionLabel(section: String): String = when (section) {
    com.abrah.nightmare.canvas.PICTURES -> stringResource(R.string.flows_section_pictures)
    com.abrah.nightmare.canvas.FACES -> stringResource(R.string.flows_section_faces)
    com.abrah.nightmare.canvas.ADVANCED -> stringResource(R.string.flows_section_advanced)
    com.abrah.nightmare.canvas.EDIT -> stringResource(R.string.flows_section_edit)
    com.abrah.nightmare.canvas.VIDEO -> stringResource(R.string.flows_section_video)
    com.abrah.nightmare.canvas.MUSIC_SECTION -> stringResource(R.string.flow_music_name)
    com.abrah.nightmare.canvas.OBJECTS_SECTION -> stringResource(R.string.mb_kind_objects)
    else -> section
}
