package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.touchEdge
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.IconHintBubble
import com.abrah.nightmare.ui.StudioTextField
import com.abrah.nightmare.ui.iconHint
import com.abrah.nightmare.ui.rememberIconHint
import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.ui.StudioTextButton
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.AnnotatedString
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.CropGeometry
import com.abrah.nightmare.CropNode
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.MaskRaster
import com.abrah.nightmare.Widget
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.lazy.items
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.fadingEdges
import com.abrah.nightmare.ui.NoteTextStyle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card

// The node sheet's controls: knob sets, the footer, pickers, rows, the picture actions. Split out of
// NodeInspector.kt along top-level declarations (1.6.350, CLAUDE.md: a file past ~2,000 lines).

/**
 * ⭐ The node types whose inspector draws a FRAMING view, and the ones that
 * draw a PAINTING view.
 *
 * ⚠⚠ Sets rather than `==`, because the answer stopped being one type on
 * 2026-09-15: the fused sampler frames and paints as well (§5.7). FOUR places
 * ask this question — the two editors and the two "nothing wired yet" notes —
 * and they must all ask the same list.
 */
/**
 * ⭐⭐⭐ Knobs the fused sampler hides, because nothing they do could apply.
 *
 * `docs/ARCHITECTURE.md` §5.7: the rework moved ten nodes of complexity into one
 * node, and the bill for that lands in this sheet. Fifteen knobs in a column,
 * four of them meaningless until a photo is wired, is a worse interface than the
 * ten nodes were.
 *
 * ⚠⚠ Hidden, never disabled. A greyed control still costs a line and still
 * invites a tap; the honest version of "this cannot apply" is an absence, and
 * the knob returns the moment the wire that gives it meaning is drawn.
 *
 * ⚠⚠⚠ **The rectangle is hidden on EVERY node that draws a framing view**,
 * which is [FRAMES] and not just the SD samplers. `image.crop` was excused on
 * the reasoning that there "the rectangle IS the node's whole content" — which
 * was a reason to keep the numbers when the crop node had no editor, and stopped
 * being one the day it got the same [CropEditor] the samplers have. So `x`, `y`,
 * `Width`, `Height` and a **"Crop locked" checkbox** sat under the picture on
 * the crop node and on the video sampler, restating the control above them and
 * duplicating the padlock in the section title. Reported from the phone,
 * 2026-09-15: *"dont expose X, Y, Width, Height etc for all croppers. and why
 * tf is there a Crop locked checkbox?"*.
 *
 * ⚠⚠ It is the N−1-of-N rule again (`docs/ARCHITECTURE.md` §5.6): one
 * surface honoured the rule, the others did not, and the ones that did not are
 * where the finger went.
 */
/**
 * ⭐ An image sampler's Scheduler, seed and CFG, folded under one header ABOVE More options, closed by default (the
 * user's call, 2026-10-25); closed, the header shows their values. The seed's padlock above Run stays where it is.
 */
internal val SAMPLING_KNOBS = setOf("scheduler", "seed", "cfg", com.abrah.nightmare.SdSampler.SHIFT)

/** ⭐ A count as a person writes it: "150,000". */
internal fun grouped(n: Int): String = if (n < 10_000) n.toString() else java.text.NumberFormat.getIntegerInstance().format(n)

/** ⭐ A sampler's after-render knobs, drawn under [MoreOptionsHeader]. */
internal val MORE_OPTIONS = setOf(
    com.abrah.nightmare.detail.Detailer.FIX_FACES, com.abrah.nightmare.detail.Detailer.FIX_HANDS,
    com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE, com.abrah.nightmare.detail.Detailer.FIX_SEED,
    com.abrah.nightmare.SdSampler.HIRES, com.abrah.nightmare.SdSampler.ENLARGE,
    com.abrah.nightmare.SdSampler.MATCH_COLORS,
    com.abrah.nightmare.SdSampler.SUBSEED, com.abrah.nightmare.SdSampler.SUBSEED_STRENGTH,
)

/**
 * ⭐ The Output node's after-render knobs, folded the same way under **Post-processing** (the user's call,
 * 2026-10-23): Autosave stays out, it is what the node is for.
 */
internal val OUTPUT_POST = setOf(
    com.abrah.nightmare.MediaOutputNode.UPSCALE, com.abrah.nightmare.MediaOutputNode.UPSCALER, com.abrah.nightmare.MediaOutputNode.SCALE, com.abrah.nightmare.MediaOutputNode.CREATIVITY,
    com.abrah.nightmare.MediaOutputNode.AUTO_COLOR, com.abrah.nightmare.MediaOutputNode.ADJUST,
    com.abrah.nightmare.MediaOutputNode.BRIGHTNESS, com.abrah.nightmare.MediaOutputNode.CONTRAST, com.abrah.nightmare.MediaOutputNode.SATURATION, com.abrah.nightmare.MediaOutputNode.WARMTH,
    com.abrah.nightmare.three.ObjectNode.DETAILS, com.abrah.nightmare.three.ObjectNode.REPAINT,
)

/** ⭐ The Output switches drawn as cards ([OutputPostCard]), in the knob order. */
internal val OUTPUT_POST_CARDS = setOf(com.abrah.nightmare.MediaOutputNode.UPSCALE, com.abrah.nightmare.MediaOutputNode.AUTO_COLOR, com.abrah.nightmare.MediaOutputNode.ADJUST)

/**
 * ⭐⭐ Each card's SETTINGS, drawn in its popup and never on the page (the user's call, 2026-10-23: drawn under the cards,
 * the upscaler and the four sliders took the whole sheet). Colour correction has none.
 */
internal val OUTPUT_POST_SETTINGS = mapOf(
    com.abrah.nightmare.MediaOutputNode.UPSCALE to listOf(com.abrah.nightmare.MediaOutputNode.UPSCALER, com.abrah.nightmare.MediaOutputNode.SCALE, com.abrah.nightmare.MediaOutputNode.CREATIVITY),
    com.abrah.nightmare.MediaOutputNode.ADJUST to listOf(
        com.abrah.nightmare.MediaOutputNode.BRIGHTNESS, com.abrah.nightmare.MediaOutputNode.CONTRAST,
        com.abrah.nightmare.MediaOutputNode.SATURATION, com.abrah.nightmare.MediaOutputNode.WARMTH,
    ),
)

/**
 * ⭐ An upscaler id in words: the catalogue's label, as the Models tab names it. ⭐ A button (#189) adds the model
 * Settings put behind it when that is not its built-in: "Realistic 4x (Remacri 4x)".
 */
@Composable
private fun upscalerName(id: String): String {
    val spec = com.abrah.nightmare.UpscalerCatalog.byId(id) ?: return id
    val name = spec.labelRes?.let { stringResource(it) } ?: spec.label
    val slot = com.abrah.nightmare.UpscaleSlot.of(id) ?: return name
    val behind = com.abrah.nightmare.UpscalerChoice.wanted(slot).takeIf { it.id != slot.id } ?: return name
    return name + " (" + (behind.labelRes?.let { stringResource(it) } ?: behind.label) + ")"
}

/**
 * ⭐ What a card's settings are set to, one line, so nothing that changes the picture is out of sight while
 * they sit in the popup. Null when there is nothing to say (Adjust colours with every slider at 0).
 */
@Composable
internal fun outputPostSummary(card: String, widgets: List<Widget>, params: Map<String, String>): String? {
    fun value(name: String) = params[name] ?: widgets.firstOrNull { it.name == name }?.default.orEmpty()
    return when (card) {
        com.abrah.nightmare.MediaOutputNode.UPSCALE ->
            upscalerName(value(com.abrah.nightmare.MediaOutputNode.UPSCALER)) + " · " + value(com.abrah.nightmare.MediaOutputNode.SCALE) +
                com.abrah.nightmare.UpscalerChoice.creativityOf(params)
                    .takeIf { it != com.abrah.nightmare.UpscalerChoice.CREATIVITY && com.abrah.nightmare.UpscalerChoice.takesCreativity(LocalContext.current, value(com.abrah.nightmare.MediaOutputNode.UPSCALER)) }
                    ?.let { " · " + com.abrah.nightmare.MediaOutputNode.CREATIVITY.localizedKnobLabel() + " " + it }.orEmpty()
        com.abrah.nightmare.MediaOutputNode.ADJUST -> OUTPUT_POST_SETTINGS.getValue(card).mapNotNull { name ->
            val v = value(name).toFloatOrNull()?.takeIf { kotlin.math.abs(it) >= 0.005f } ?: return@mapNotNull null
            name.localizedKnobLabel() + " " + "%+.2f".format(java.util.Locale.ROOT, v)
        }.joinToString(" · ").ifEmpty { null }
        else -> null
    }
}

/**
 * ⭐ One setting inside a card's popup: the SAME [Chooser] and [SliderRow] the knob list draws. ⭐⭐ The Upscaler row
 * (GitHub #189, the user 2026-12-17) is the two upscale buttons as SPLIT buttons ([OutputUpscalerButtons]), the
 * control the upscale chooser draws; [upscaleButtons] null (a golden, a preview) keeps the plain chips.
 */
@Composable
internal fun OutputPostSetting(
    w: Widget,
    current: String,
    onSet: (String) -> Unit,
    upscaleButtons: com.abrah.nightmare.ui.UpscaleButtons? = null,
) {
    val options = w.options
    if (options != null) {
        val upscaler = w.name == com.abrah.nightmare.MediaOutputNode.UPSCALER
        if (upscaler && upscaleButtons != null && upscaleButtons.rows.isNotEmpty()) {
            OutputUpscalerButtons(w, current, onSet, upscaleButtons)
            return
        }
        val names = options.map { if (upscaler) upscalerName(it) else it }
        Chooser(
            label = w.name.localizedKnobLabel(),
            hint = w.localizedHint(),
            note = w.localizedNote(),
            options = names,
            current = names.getOrNull(options.indexOf(current)) ?: current,
            onPick = { label -> onSet(options.getOrNull(names.indexOf(label)) ?: label) },
        )
    } else SliderRow(widget = w, current = current, onSet = onSet)
}

/**
 * ⭐⭐ **Which upscale button this Output uses**, drawn as the chooser's SPLIT buttons
 * ([com.abrah.nightmare.ui.UpscaleSplitButton]): the main part marks the button the node's (filled when it is), the
 * joined arrow picks the model behind THAT button, the preference Settings writes, and "Using <model>" names it.
 * Selecting is this surface's own meaning; the model list and the write are the shared ones.
 */
@Composable
private fun OutputUpscalerButtons(
    w: Widget,
    current: String,
    onSet: (String) -> Unit,
    buttons: com.abrah.nightmare.ui.UpscaleButtons,
) {
    Column(verticalArrangement = Arrangement.spacedBy(com.abrah.nightmare.ui.Space.s)) {
        com.abrah.nightmare.ui.NameWithInfo(w.name.localizedKnobLabel(), w.localizedHint(), small = true)
        for (u in buttons.rows) {
            val slot = u.slot ?: continue
            val shown = com.abrah.nightmare.UpscalerChoice.builtIn(slot)
            val name = shown.labelRes?.let { stringResource(it) } ?: shown.label
            val chosen = current == slot.id
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                com.abrah.nightmare.ui.UpscaleSplitButton(
                    u, name, filled = chosen, onChoose = buttons.onChoose, modifier = Modifier.fillMaxWidth(),
                ) { shape ->
                    val mark = Modifier.weight(1f).semantics { selected = chosen; role = Role.RadioButton }
                    if (chosen) com.abrah.nightmare.ui.StudioButton(onClick = { onSet(slot.id) }, modifier = mark, shape = shape) { Text(name) }
                    else com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { onSet(slot.id) }, modifier = mark, shape = shape) { Text(name) }
                }
                Text(
                    stringResource(R.string.upscale_model_using, u.spec.modelName(androidx.compose.ui.platform.LocalContext.current)),
                    style = NoteTextStyle, color = MaterialTheme.studio.accentText, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * ⭐⭐ One post-processing step on the Output node: More options' own row ([com.abrah.nightmare.ui.OptionRow], the user
 * 2026-12-22: no icon, the description behind the (i)), with what it is set to under the name.
 *
 * ⭐ With [settings], that line opens a POPUP holding them. ⚠ The settings are never drawn on the page: under the cards
 * they took every line of the sheet (the user, 2026-10-23).
 *
 * ⭐⭐ The switch works on the picture that is there and on each new one ([com.abrah.nightmare.PostLooks]), so there is no
 * button to apply with. What is chosen in the popup lands when it closes, as ONE change: one visit is one look, however
 * many sliders moved. The colours show on a small copy of the picture inside it while they move. ⭐ Upscale's settings are only
 * SAVED when it closes, for the next Run; [onEnlarge] is its "Upscale now" (Abraham, 2026-12-30).
 */
@Composable
internal fun OutputPostCard(
    nodeId: String,
    name: String,
    checked: Boolean,
    enabled: Boolean,
    locked: String?,
    onChange: (Boolean) -> Unit,
    summary: String? = null,
    settings: List<Widget> = emptyList(),
    params: Map<String, String> = emptyMap(),
    onSettings: (Map<String, String>) -> Unit = {},
    upscaleButtons: com.abrah.nightmare.ui.UpscaleButtons? = null,
    /** ⭐ The picture before any post-processing, for the colours' small copy; null when there is none yet. */
    original: androidx.compose.ui.graphics.ImageBitmap? = null,
    /** ⭐ The Upscale window's second button, on the picture that is there; null when there is none to enlarge. */
    onEnlarge: (() -> Unit)? = null,
    /** ⭐ Why the picture there stays as it is with the switch off ([LooksNav.staysEnlarged]), in the line's place. */
    stays: String? = null,
) {
    val (title, desc) = when (name) {
        com.abrah.nightmare.MediaOutputNode.UPSCALE -> R.string.post_upscale_title to R.string.post_upscale_desc
        com.abrah.nightmare.MediaOutputNode.AUTO_COLOR -> R.string.post_colour_title to R.string.post_colour_desc
        else -> R.string.post_adjust_title to R.string.post_adjust_desc
    }
    var open by rememberOnPage(nodeId, "post open $name") { mutableStateOf(false) }
    // ⭐ Kept by the page, with what was moved in it ([OnPage]).
    OnPage(nodeId, "post $name") { now -> if (open) {
        @Suppress("NAME_SHADOWING") val params = now?.params ?: params
        var draft by remember { mutableStateOf(emptyMap<String, String>()) }
        fun closeWith(also: Map<String, String>) {
            open = false
            val moved = draft.filter { (k, v) -> v != (params[k] ?: settings.firstOrNull { it.name == k }?.default.orEmpty()) } + also
            // ⭐ Moving a colour is asking for it: its switch goes on with it.
            if (moved.isNotEmpty()) onSettings(
                if (enabled) com.abrah.nightmare.MediaOutputNode.withColourSwitch(moved) else moved,
            )
        }
        val close = { closeWith(emptyMap()) }
        val done = stringResource(R.string.crop_done)
        com.abrah.nightmare.ui.StudioDialog(
            ownScroll = true,
            onDismissRequest = close,
            title = { Text(stringResource(title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(com.abrah.nightmare.ui.Space.m)) {
                    // ⚠ Above the scroll, not in it: on a small phone the last slider is under the fold, and its effect must show.
                    if (name == com.abrah.nightmare.MediaOutputNode.ADJUST && original != null) ColourPreview(original, params + draft)
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(com.abrah.nightmare.ui.Space.m),
                    ) {
                        // ⭐ GitHub #235: Creativity only while the upscaler chosen here reads it.
                        val upscaler = (params + draft).let { p -> p[com.abrah.nightmare.MediaOutputNode.UPSCALER] ?: settings.firstOrNull { it.name == com.abrah.nightmare.MediaOutputNode.UPSCALER }?.default }.orEmpty()
                        val creative = com.abrah.nightmare.UpscalerChoice.takesCreativity(LocalContext.current, upscaler)
                        for (w in settings) if (creative || w.name != com.abrah.nightmare.MediaOutputNode.CREATIVITY) OutputPostSetting(
                            w, draft[w.name] ?: params[w.name] ?: w.default.orEmpty(), { draft = draft + (w.name to it) }, upscaleButtons,
                        )
                    }
                }
            },
            dismissButton = if (onEnlarge == null) null else ({ com.abrah.nightmare.ui.StudioOutlinedButton(onClick = close) { Text(done) } }),
            confirmButton = {
                if (onEnlarge == null) com.abrah.nightmare.ui.StudioButton(onClick = close) { Text(done) }
                else com.abrah.nightmare.ui.StudioButton(onClick = {
                    closeWith(mapOf(com.abrah.nightmare.MediaOutputNode.UPSCALE to "true"))
                    onEnlarge()
                }) { Text(stringResource(R.string.post_upscale_now)) }
            },
        )
    } }
    com.abrah.nightmare.ui.OptionRow(
        stringResource(title), stringResource(desc), checked, onChange, enabled = enabled,
        // ⚠ A row with settings always has a line to open them by: what they are set to, or the word itself.
        value = locked ?: stays ?: summary ?: if (settings.isNotEmpty()) stringResource(R.string.post_adjust_now) else null,
        onOpen = if (settings.isEmpty()) null else {{ open = true }},
    )
}

/**
 * ⭐ The fold's header: the LoRA picker's folder row (chevron right or down, `titleSmall`), and under it,
 * while closed, which of the knobs inside are on.
 */
@Composable
internal fun MoreOptionsHeader(
    open: Boolean,
    on: List<String>,
    onToggle: () -> Unit,
    title: Int = R.string.more_options,
    /** ⭐ Shown under a CLOSED header instead of [on]: what the knobs inside are set to. */
    summary: String? = null,
    /** ⭐ A touch target taller than the row's own 40dp: the Get checkpoints sheet's "About" fold passes 48dp. */
    minHeight: androidx.compose.ui.unit.Dp = 0.dp,
) {
    // ⭐ A fold is a Button that is open or closed: TalkBack hears "Expanded" or "Collapsed" after the title.
    val state = stringResource(if (open) R.string.fold_expanded else R.string.fold_collapsed)
    Column(
        Modifier.fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .heightIn(min = maxOf(minHeight, com.abrah.nightmare.ui.notUnder(0.dp, 40.dp)))
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (open) Icons.Filled.KeyboardArrowDown
                else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        if (!open && summary != null) Text(
            summary,
            style = NoteTextStyle,
            color = MaterialTheme.studio.accentText,
            modifier = Modifier.padding(start = 30.dp),
        ) else if (!open && on.isNotEmpty()) Text(
            stringResource(R.string.more_options_on, on.joinToString(", ")),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 30.dp),
        )
    }
}

internal fun hiddenKnob(node: com.abrah.nightmare.Node, name: String): Boolean {
    // ⭐ Music: only what the chosen model reads (the user, 2026-12-09). YuE2 has no tempo or key.
    if (node.type == com.abrah.nightmare.music.MusicNode.name &&
        name in com.abrah.nightmare.music.MusicNode.unusedKnobs(
            node.params[com.abrah.nightmare.music.MusicNode.MODEL] ?: com.abrah.nightmare.music.MusicNode.TURBO,
        )
    ) return true
    // ⭐ MOSS on the 8 Gen 1's NPU: its runner reads no sampler, CFG or shift ([com.abrah.nightmare.HexMossKnobs]).
    if (com.abrah.nightmare.HexMossKnobs.unread(node, name)) return true
    // ⚠ The framing rectangle and the mask ops belong to their EDITOR, on every
    // node that draws one — asked first, because the checks below are about the
    // sampler's own conditional knobs.
    if (node.type in FRAMES &&
        name in setOf("x", "y", "w", "h", com.abrah.nightmare.CropNode.LOCKED)
    ) return true
    // ⭐ The reference region belongs to ITS editor too, for the same reason:
    // it is dragged on the picture, and four more sliders under the size
    // control is the duplicate the 2026-09-18 report named.
    // ⭐ …and the reference's own SIZE, drawn at the top of that editor
    // where the base's Shape + Resolution sit in the Crop one.
    if (name in setOf(
            com.abrah.nightmare.SdSampler.REF_X, com.abrah.nightmare.SdSampler.REF_Y,
            com.abrah.nightmare.SdSampler.REF_W, com.abrah.nightmare.SdSampler.REF_H,
            com.abrah.nightmare.SdSampler.REF_MAX,
        )
    ) return true
    if (node.type in PAINTS && name == com.abrah.nightmare.MaskNode.OPS) return true
    // ⭐ SnapRef's two are drawn together, and only with a picture wired ([SnapRefControls]).
    if (name == com.abrah.nightmare.SnapRef.TAKES || name == com.abrah.nightmare.SnapRef.STRENGTH) return true
    // ⭐ Face edit's 14 sliders are its three category rows ([FaceSliders]), on the page and in the viewer.
    if (node.type == com.abrah.nightmare.portrait.FaceEditNode.name && name in com.abrah.nightmare.portrait.LivePortrait.SLIDERS) return true
    // ⭐ Motion transfer's window and video crop belong to its Video tab ([DrivingVideoPanel]).
    if (node.type == com.abrah.nightmare.npu.WanFunNode.name && name in com.abrah.nightmare.npu.WanFun.VIDEO_PARAMS) return true
    // ⭐ Set by the Text to video (14B) flow, never a switch on the page ([com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE]).
    if (name == com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE) return true
    // ⭐ Part prompts mean nothing for a one-part clip, and Keep colours only where it acts ([com.abrah.nightmare.npu.WanParts.holds]).
    if (name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS &&
        com.abrah.nightmare.npu.WanParts.countOf(node.params) <= 1) return true
    if (name == com.abrah.nightmare.npu.WanParts.KEEP_COLOURS && !com.abrah.nightmare.npu.WanParts.holds(node)) return true
    // ⭐ A one-frame still (Seconds 0) has no motion to smooth and no second part (review knob-parity-2).
    if (node.type in com.abrah.nightmare.WAN_TYPES &&
        (name == com.abrah.nightmare.npu.WanVideoNode.SMOOTH || name in com.abrah.nightmare.npu.WanParts.KNOBS) &&
        com.abrah.nightmare.npu.WanVideoNode.isStill(node)
    ) return true
    // ⭐ No IFRNet build below the 8 Gen 3 (review knob-parity-3): the saved value stays for a phone that has one.
    if (name == com.abrah.nightmare.npu.WanVideoNode.SMOOTH && com.abrah.nightmare.npu.FrameInterp.tierFor() == null) return true
    if (name == com.abrah.nightmare.three.ObjectNode.DETAILS && !com.abrah.nightmare.three.ObjectNode.detailsOffered) return true
    // ⭐ Only where Klein 4B and the painter run. ⚠ Above the image samplers' return below, as Wan's size.
    if (name == com.abrah.nightmare.three.ObjectNode.REPAINT && !com.abrah.nightmare.three.ObjectBrush.offeredOn(com.abrah.nightmare.DeviceProbe.caps())) return true
    if (name == com.abrah.nightmare.SdSampler.LORAS && com.abrah.nightmare.npu.WanVideoNode.lorasUnread(node)) return true
    // ⭐ SD 1.5 Swap's ControlNet knobs live in its ControlNet TILE ([ControlNetPanel]),
    // its IP-Adapter knobs in the IP-Adapter tile ([IpAdapterPanel]).
    if (name in setOf(
            com.abrah.nightmare.SdSampler.CONTROLNET, com.abrah.nightmare.SdSampler.CONTROL_STRENGTH,
            com.abrah.nightmare.SdSampler.CONTROL_IMAGE, com.abrah.nightmare.SdSampler.POSE_DETECTOR, com.abrah.nightmare.OwnBody.PARAM,
            com.abrah.nightmare.SdSampler.IP_ADAPTER, com.abrah.nightmare.SdSampler.IP_SCALE,
            com.abrah.nightmare.SdSampler.IP_IMAGE,
            com.abrah.nightmare.SdSampler.CTL_X, com.abrah.nightmare.SdSampler.CTL_Y,
            com.abrah.nightmare.SdSampler.CTL_W, com.abrah.nightmare.SdSampler.CTL_H,
        )
    ) return true
    // ⭐⭐⭐ **The Upscaler chooser only when `auto upscale` is ON** — the
    // user's call, 2026-09-22.
    //
    // ⚠⚠ Which weights to enlarge with is a question only the node that is
    // enlarging has. On an output with the box unticked it was a heading, a
    // pair of chips and a line of help text about something the node does not
    // do — and it sat directly under the checkbox that decides, so it read as
    // part of it.
    // ⚠ Rule changed 2026-10-23: shown whether or not Auto upscale is on, because the card's Upscale button uses them.
    // ⚠ The colour sliders show whether or not Adjust colours is on (2026-10-23): its Adjust button applies them now.
    // ⭐ No fixes where the model works from a prompt alone ([com.abrah.nightmare.GpuSteps]).
    if (name in com.abrah.nightmare.detail.Detailer.PARAMS && com.abrah.nightmare.GpuSteps.wants(com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty()))) return true
    // ⭐ Fix strength and Fix seed only while Fix faces or Fix hands is on: the Upscaler chooser's rule, above.
    if ((name == com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE || name == com.abrah.nightmare.detail.Detailer.FIX_SEED) &&
        !isOn(node.params[com.abrah.nightmare.detail.Detailer.FIX_FACES]) &&
        !isOn(node.params[com.abrah.nightmare.detail.Detailer.FIX_HANDS])
    ) return true
    // ⭐ The variation seed only once Variation strength is above 0 (review knob-parity-10): at 0 the run never reads it.
    if (name == com.abrah.nightmare.SdSampler.SUBSEED &&
        (node.params[com.abrah.nightmare.SdSampler.SUBSEED_STRENGTH]?.toDoubleOrNull() ?: 0.0) <= 0.0
    ) return true
    // ⭐ Match colours only where a picture goes in or a fix is on (review knob-parity-7): text to image has nothing to match.
    if (name == com.abrah.nightmare.SdSampler.MATCH_COLORS && node.inputs["image"] == null &&
        node.type !in com.abrah.nightmare.INPAINT_TYPES &&
        !isOn(node.params[com.abrah.nightmare.detail.Detailer.FIX_FACES]) &&
        !isOn(node.params[com.abrah.nightmare.detail.Detailer.FIX_HANDS])
    ) return true
    // ⭐ An inpaint node's grow and feather are drawn IN the Mask tab of its
    // popup, under the picture they change — never loose in the knob list
    // (the user's call, 2026-09-17).
    if (node.type in com.abrah.nightmare.INPAINT_TYPES && (name == "grow" || name == "feather")) return true
    // ⭐ No Pad on image-to-image (asked for 2026-09-17): its bars are always the
    // blurred mirror and are cut from the output ([com.abrah.nightmare.PadRule.ZOOM]),
    // so the choice of fill cannot matter.
    if (name == com.abrah.nightmare.CropNode.PAD &&
        com.abrah.nightmare.padRuleOf(node).hidesPadChoice
    ) return true

    // ⭐ The Wan video node's size is drawn by `wanPanel`'s pair of sliders. ⚠⚠ ABOVE the
    // image-sampler return just below: Wan is not an image sampler, so a rule placed after it
    // never ran and Width and Height drew twice (the phone, 2026-10-15; `WanSheetTest`).
    if ((name == "width" || name == "height") && node.type in com.abrah.nightmare.WAN_TYPES) return true
    if (node.type !in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) return false
    // ⭐ A DiT sampler's size belongs to the shape + size pair at the top of the
    // sheet, the same way every other family's does. Its `width`/`height` are
    // ordinary params rather than [Widget.contextKey] ones, so nothing above
    // hides them and they drew as two loose sliders under the size control that
    // already sets them — the duplicate the 2026-09-18 report named on the SD
    // nodes, re-made on this one.
    if ((name == "width" || name == "height") &&
        com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())?.isDit == true
    ) return true
    val hasImage = node.inputs["image"] != null
    val painted = !com.abrah.nightmare.MaskNode.opsOf(node.type, node.params).isNullOrBlank()
    // ⭐ A mask PICTURE, wired or picked, is a mask too (review canvas-and-mask-3): Only masked and Stitch act on it.
    val hasPicture = node.inputs[com.abrah.nightmare.SdSampler.MASK_PORT] != null ||
        !node.params[com.abrah.nightmare.SdSampler.MASK_IMAGE].isNullOrBlank()
    // ⚠ A `sample` type declares none of the mask widgets, so this branch never
    // fires for one — it is the inpaint types that need the conditional.
    val hasMask = painted || hasPicture
    return when (name) {
        // ⚠ Nothing to start FROM, so nothing to soften. `start_from`, `pad` and
        // `encode_seed` are not listed because the sampler no longer declares
        // them at all (2026-09-15) — hiding a widget that does not exist is a
        // rule nobody can check.
        "denoise" -> !hasImage
        com.abrah.nightmare.InpaintFix.PARAM -> !hasImage || !com.abrah.nightmare.InpaintFix.offered(node)
        // The mask half only exists once something is painted or wired.
        // ⚠ …and a pose draws the whole picture ([com.abrah.nightmare.AnimaPose]).
        com.abrah.nightmare.MaskCropNode.ONLY_MASKED -> !hasMask || com.abrah.nightmare.AnimaPose.on(node)
        com.abrah.nightmare.PasteNode.STITCH -> !hasMask
        // ⚠ …but grow and feather only act on painting: the picture is exact. (On an inpaint node the Mask tab rule above hides them first.)
        "grow", "feather",
        -> !painted
        else -> false
    }
}

/**
 * ⭐⭐ One installed checkpoint, as the node's picker needs it.
 *
 * ⚠⚠ The FAMILY is carried, not looked up. It decides which chip the entry
 * sits under and what the field's label says, and a picker that re-derived it
 * from `ModelCatalog` would be a second place that knows what family an
 * IMPORTED model is — which is inferred from its files
 * (`docs/MODELS.md` §3b) and is exactly the kind of answer that must have one
 * home.
 */
data class CheckpointChoice(
    val id: String,
    val label: String,
    val family: com.abrah.nightmare.Family,
    /** ⭐ The other modes of this model that are here ([com.abrah.nightmare.MossModes]): a node on one of them shows this entry. */
    val modes: Set<String> = emptySet(),
)

internal val FRAMES = com.abrah.nightmare.FRAMES_PICTURE_TYPES

// ⚠⚠ Only the INPAINT types paint. That is the whole point of the fork: an
// image-to-image node was being handed a mask editor it has no use for.
internal val PAINTS = com.abrah.nightmare.PAINTS_PICTURE_TYPES

/**
 * ⭐ A reference wired runs MiniMax H3 Reference, its 2 GB turbo LoRA on every clip: say what that costs (measured on
 * the S25, seed 42, 1.6 s: 384² 457 s vs FastH3's 186, a 384x672 first frame 433 vs 310). ⚠ Outside
 * [NodeInspectorBody]: blocks added in that body failed ART's verifier twice (HANDOFF).
 */
@Composable
internal fun H3ReferenceNote(node: com.abrah.nightmare.Node) {
    // ⭐ …and a picture wired into MiniMax H3 Image: the size an edit needs, and what it takes ([com.abrah.nightmare.H3ImageEdit]).
    if (com.abrah.nightmare.H3ImageEdit.edits(node)) {
        Text(
            stringResource(R.string.h3_edit_note),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    if (node.type != com.abrah.nightmare.npu.H3Node.name || node.inputs[com.abrah.nightmare.npu.H3Node.REFERENCE] == null) return
    Text(
        stringResource(R.string.h3_ref_slower),
        style = NoteTextStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * ⭐ Pure: the video models a video node offers, in the chooser's order. ⚠ Review chip-gates-1 (2026-12-24): the whole
 * chooser used to hide where [com.abrah.nightmare.npu.VideoGate] hides Neodragon, so an 8 Gen 3 (v75) could never pick
 * Wan 2.2 14B or MiniMax H3 on the node, nor go back to Turbo. Now only Neodragon goes ([neodragonHidden]), and each
 * model keeps its own floor. The node's own type always stays, so the chooser can show it.
 */
internal fun videoModelChoices(
    nodeType: String,
    hasImage: Boolean,
    mature: Boolean,
    caps: com.abrah.nightmare.DeviceProbe.Caps,
    neodragonHidden: Boolean,
): List<String> {
    val a14 = com.abrah.nightmare.npu.WanA14Node.name
    val nsfw13 = com.abrah.nightmare.npu.WanNsfw13Node.name
    val h3 = com.abrah.nightmare.npu.H3Node.name
    val nd = com.abrah.nightmare.npu.VideoGate.VIDEO_TYPE
    // ⭐ Wan 2.2 14B: image to video only, so offered with a picture wired (text to video on the 14B is its own flow, `T2V14`).
    val a14Ok = hasImage &&
        // ⚠ [com.abrah.nightmare.ModelSpec.buildFor], not the arch alone: the 14B also needs the 12 GB class (2026-12-26).
        (!caps.known || com.abrah.nightmare.ModelCatalog.WAN22_A14B_I2V.buildFor(caps) != null)
    // ⭐ NSFW Wan 1.3B: text to video only, so offered with NO picture wired.
    val nsfw13Ok = !hasImage && mature &&
        (!caps.known || com.abrah.nightmare.ModelCatalog.WAN21_NSFW13.buildFor(caps) != null)
    // ⭐ MiniMax H3: text or image to video with sound, on the 8 Gen 3 and up, and the 12 GB class as the 14B.
    val h3Ok = !caps.known || com.abrah.nightmare.ModelCatalog.MINIMAX_H3.buildFor(caps) != null
    return listOfNotNull(
        com.abrah.nightmare.npu.WanVideoNode.name,
        a14.takeIf { a14Ok || nodeType == it },
        nsfw13.takeIf { nsfw13Ok || nodeType == it },
        h3.takeIf { h3Ok || nodeType == it },
        nd.takeIf { !neodragonHidden || nodeType == it },
    )
}

/**
 * ⭐⭐ The video nodes' Model: Wan 2.2 Turbo by default, the others where this phone runs them ([videoModelChoices]).
 * A DROPDOWN, as the image nodes' model picker (the user, 2026-10-25): its length depends on the picture and the chip.
 * ⚠ Not drawn when only one model is left: a choice of one does nothing. ⚠ Outside [NodeInspectorBody]: blocks added in
 * that body failed ART's verifier twice (HANDOFF).
 */
@Composable
internal fun VideoModelChooser(node: com.abrah.nightmare.Node, onSetVideoModel: (String) -> Unit) {
    if (node.type !in com.abrah.nightmare.VIDEO_MODEL_TYPES) return
    val caps = remember { com.abrah.nightmare.DeviceProbe.caps() }
    val neodragonHidden = com.abrah.nightmare.npu.VideoGate.hidden
    val keys = videoModelChoices(
        nodeType = node.type,
        hasImage = node.inputs["image"] != null,
        mature = com.abrah.nightmare.Prefs.matureContent,
        caps = caps,
        neodragonHidden = neodragonHidden,
    )
    if (keys.size < 2) return
    val names = mapOf(
        com.abrah.nightmare.npu.WanVideoNode.name to stringResource(R.string.video_model_wan),
        com.abrah.nightmare.npu.WanA14Node.name to stringResource(R.string.video_model_wan14),
        com.abrah.nightmare.npu.WanNsfw13Node.name to stringResource(R.string.video_model_nsfw13),
        com.abrah.nightmare.npu.H3Node.name to stringResource(R.string.video_model_h3),
        com.abrah.nightmare.npu.VideoGate.VIDEO_TYPE to stringResource(R.string.video_model_neodragon),
    )
    val types = keys.associateWith { names.getValue(it) }
    Chooser(
        label = stringResource(R.string.video_model),
        // ⚠ No text under a Model dropdown (the user, 2026-12-28).
        hint = null,
        options = types.values.toList(),
        current = types[node.type] ?: types.values.first(),
        onPick = { label -> types.entries.firstOrNull { it.value == label }?.let { onSetVideoModel(it.key) } },
        variesInLength = true,
    )
}


/**
 * ⭐ The node sheet's footer: Reset, Delete and the Default view's Reset defaults, with their confirms. Moved out of
 * [NodeInspectorBody] whole (1.6.212): that body sits at the edge where R8 builds a class ART's verifier rejects
 * (`notes/HANDOFF.md` §3b, `tools/verify_dex.sh`), so blocks move OUT of it, never in.
 */
@Composable
internal fun NodeActionsFooter(
    nodeId: String,
    nodeActions: Boolean,
    isImage: Boolean,
    isSampler: Boolean,
    onReset: ((String) -> Unit)?,
    onResetDefaults: ((String) -> Unit)?,
    onDelete: (String) -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingReset by remember { mutableStateOf(false) }
    var confirmingDefaults by remember { mutableStateOf(false) }
    // ⚠ Delete lives here rather than on the canvas: a gesture that
    // removes a node is a gesture someone makes by accident, and this
    // is already the "I meant this node" surface.
    //
    // ⚠⚠ …which was the whole argument for it NOT asking, and it was
    // wrong. Being the deliberate surface makes the button reachable, not
    // the tap deliberate: this sits at the bottom of a scrolling sheet
    // full of knobs, so it is one mis-scrolled tap away from taking the
    // node and every wire on it with no undo. Every other destructive
    // action in the app already asks -- multi-select delete, a saved flow,
    // a model -- and this was the one that did not. `docs/UI.md` §5.
    if (nodeActions) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // ⭐⭐ **Reset — the knobs back to their defaults**, asked for
        // 2026-09-22. ⚠ Behind a confirm like Delete beside it: it is not
        // undoable and it can throw away a prompt somebody typed.
        // ⚠⚠ NOT error-coloured. It keeps the node, its wires and its
        // picture, so it is not the same kind of act as the button next to
        // it, and colouring them alike would make the pair read as two ways
        // to destroy something.
        // ⚠⚠ **Not on a `core.image` node** — the user's call, 2026-09-22.
        // Its only knob IS the photo, and the bin beside the picker already
        // forgets it, so Reset would be the same button twice — one of them
        // behind a confirm that says "every knob" when there is one.
        //
        // ⚠⚠⚠ The rule lives HERE, where `node` is, and not at the call
        // site that passes `onReset` in. Gated there, it was still drawn in
        // every screenshot test, because the goldens call this function
        // directly — which is `docs/UI.md` §5's blind spot exactly: a test
        // that does not drive the production wiring cannot see it.
        // ⭐ Violet Studio: Reset a quiet outlined button, Delete a red one, side by side and as wide as
        // their words: across the page they weighed as much as Run (the user, 2026-12-29).
        if (onReset != null && !isImage) {
            com.abrah.nightmare.ui.StudioOutlinedButton(
                onClick = { confirmingReset = true },
            ) { Text(stringResource(R.string.inspector_reset_node)) }
        }
        com.abrah.nightmare.ui.StudioOutlinedButton(
            onClick = { confirmingDelete = true },
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.inspector_delete_node)) }
    }
    // ⭐ The Default view's half of Reset, on every sampler (the user, 2026-10-20): no Delete there,
    // and it keeps what was picked ([CanvasState.resetSamplerDefaults]). Same quiet outlined button.
    if (!nodeActions && onResetDefaults != null && isSampler) {
        com.abrah.nightmare.ui.StudioOutlinedButton(
            onClick = { confirmingDefaults = true },
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(stringResource(R.string.inspector_reset_defaults)) }
    }

    if (confirmingDefaults && onResetDefaults != null) {
        com.abrah.nightmare.ui.ConfirmDelete(
            title = stringResource(R.string.inspector_reset_defaults_title),
            confirmLabel = stringResource(R.string.inspector_reset),
            body = stringResource(R.string.inspector_reset_defaults_body),
            onConfirm = { onResetDefaults(nodeId) },
            onDismiss = { confirmingDefaults = false },
        )
    }

    if (confirmingReset && onReset != null) {
        com.abrah.nightmare.ui.ConfirmDelete(
            title = stringResource(R.string.inspector_reset_title),
            confirmLabel = stringResource(R.string.inspector_reset),
            // ⚠ Says exactly what survives, because the word "reset" does not.
            body = stringResource(R.string.inspector_reset_body, nodeId),
            onConfirm = { onReset(nodeId) },
            onDismiss = { confirmingReset = false },
        )
    }

    if (confirmingDelete) {
        // ⚠ Closed BEFORE the delete (ConfirmDelete dismisses first): `onDelete`
        // closes the sheet this dialog belongs to.
        ConfirmDeleteNodes(
            ids = listOf(nodeId),
            onConfirm = { onDelete(nodeId) },
            onDismiss = { confirmingDelete = false },
        )
    }
}

/**
 * One knob whose values are a short fixed set, as a row of chips.
 *
 * ⚠⚠ It exists because a widget with two legal values rendered as a free
 * text field invites `Black`, `mirrored`, and a typo that reads as valid and
 * fails at Run -- and because `Widget.options` is declared in the manifest, so a
 * Tier 0 plugin gets this for free the day it wants an enum.
 */
@OptIn(ExperimentalMaterial3Api::class)
/**
 * Past this many options a chip row becomes a scrolling strip, so the choice
 * moves into a dropdown. ⚠ Four fits a 411dp phone without scrolling.
 */
private const val CHIP_LIMIT = 4

/** Below this, a [Widget.fine] knob keeps two decimals. The distilled-model band. */
private const val FINE_EDGE = 2f

/**
 * ⭐⭐⭐ **Which checkpoint this sampler runs** — one dropdown, its list
 * grouped under family headings.
 *
 * ⚠⚠⚠ **There is no filter and no browsing state, and that is the point.**
 * A family chip strip beside the field was tried twice and failed twice, in
 * opposite directions:
 *
 * | shipped | what broke |
 * |---|---|
 * | chip filters the list, field keeps showing the node's model | tap SDXL, field still reads "AbsoluteReality" over a list of SDXL models |
 * | chip picks that family's first checkpoint | tapping a chip fires the switch dialog, *"as if a dropdown item was chosen"* |
 * | chip browses, field follows, a line says "not applied" | still two controls, still two states, still wrong |
 *
 * ⇒ The user's call, 2026-09-16: *"lets not do chips just do dropdown that
 * shows by family"*. A grouped menu has **one** state — the node's `model`
 * param — so there is nothing to keep in step: the family is a HEADING over
 * rows, not a control with an opinion of its own. Every failure above came from
 * a second control that could disagree with the first.
 *
 * ⚠ The LABEL still names the family the node is set to, per the user's call on
 * the closed field. ⚠ No hint underneath: the cost of a second checkpoint is
 * said once, in the run bar, in the units that matter ("2 model loads this run
 * — about 7 s") and at the moment it applies.
 */
/**
 * ⭐⭐⭐ **The LoRA knob is a summary line that opens a picker**, not a
 * text field. A LoRA is chosen from what is on the phone; typing its filename
 * from memory is the one way to get it wrong, and a strength typed into a box
 * has no bounds at all.
 *
 * ⚠ It reads its own summary from [com.abrah.nightmare.LoraSpec] — the same
 * tokeniser the picker and Run use, so the line under the label cannot disagree
 * with what will be applied.
 *
 * ⚠⚠ Lifted out of the knob loop 2026-09-22 so it can be drawn directly
 * under the checkpoint picker. Its own drawing did not change.
 * ⭐ On a MOSS import the app's own speed-up stands under it ([OwnSpeedRow]).
 */
@Composable
internal fun LoraRow(
    widget: com.abrah.nightmare.Widget,
    value: String,
    why: String?,
    onOpen: () -> Unit,
) {
    val entries = com.abrah.nightmare.LoraSpec.parse(value)
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = why == null) { onOpen() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            com.abrah.nightmare.ui.NameWithInfo(
                if (why != null) stringResource(R.string.knob_locked, widget.name.localizedKnobLabel())
                else widget.name.localizedKnobLabel(),
                widget.localizedHint(), small = true,
            )
            Text(
                // ⚠⚠⚠ The REASON beats everything when the knob is locked — a
                // row that still reads "adapters applied on top of this
                // checkpoint" over a dead button is the lie the lock exists to
                // stop.
                why ?: if (entries.isEmpty()) stringResource(R.string.inspector_none)
                else com.abrah.nightmare.LoraSpec.summary(entries),
                style = NoteTextStyle,
                // ⚠ Not error red: a LOCKED knob is information, not a failure (`docs/UI.md` §8.5).
                color = if (why != null || entries.isEmpty())
                    MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
            )
        }
        if (why == null) {
            StudioTextButton(onClick = onOpen) {
                Text(stringResource(if (entries.isEmpty()) R.string.inspector_choose else R.string.inspector_change))
            }
        }
    }
    OwnSpeedRow(value)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CheckpointPicker(
    installed: List<CheckpointChoice>,
    currentId: String,
    onPick: (String) -> Unit,
) {
    val here = installed.firstOrNull { it.id == currentId || currentId in it.modes }
    // ⚠⚠ Families in the CATALOGUE's order, not in whatever order the installs
    // happened to land — SD 1.5 before SDXL, every time this sheet opens.
    val families = com.abrah.nightmare.Family.entries
        .mapNotNull { f -> installed.filter { it.family == f }.takeIf { it.isNotEmpty() }?.let { f to it } }
    var open by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        com.abrah.nightmare.ui.DropdownField(
            value = here?.label ?: currentId,
            open = open,
            label = {
                Text(
                    here?.family?.let { stringResource(R.string.inspector_checkpoint_family, it.label) }
                        ?: stringResource(R.string.inspector_checkpoint)
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(androidx.compose.material3.ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((family, models) in families) {
                // ⚠⚠ A HEADING, not a menu item — `enabled = false` so it cannot
                // be tapped and reads as a section rather than as a checkpoint
                // that happens to be unavailable.
                // ⚠ Only when there is more than one family: a single "SD 1.5"
                // heading over every row labels nothing.
                if (families.size > 1) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                family.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                        onClick = {},
                        enabled = false,
                    )
                }
                for (m in models) {
                    DropdownMenuItem(
                        text = { Text(m.label) },
                        // ⚠ The model it is on already, in another mode: the run bar changes that.
                        onClick = { if (currentId !in m.modes) onPick(m.id); open = false },
                    )
                }
            }
            // ⚠⚠ The node's OWN checkpoint is listed even when it is not
            // installed. [installed] is installed-only, and a picker that cannot
            // show the value it is set to reads as blank on exactly the graph
            // that needs explaining — one saved against a model since deleted.
            // ⚠ Not clickable: picking it again would refuse with the reason,
            // which is a refusal the user did not ask for.
            if (here == null && currentId.isNotBlank()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.inspector_not_installed, currentId)) },
                    onClick = {},
                    enabled = false,
                )
            }
        }
    }
}

/**
 * ⭐⭐⭐ **One value out of a list — and the ONE place that decides how.**
 *
 * ⚠⚠⚠ The [CHIP_LIMIT] rule existed and was written out by hand at each
 * call site, which is the shape CLAUDE.md warns about: *two hand-rolled lookups
 * will stop agreeing*. They did. Two call sites branched on it and the THIRD —
 * the checkpoint picker — called [ChoiceRow] directly with **fifteen**
 * checkpoints in it, so the control that decides what the sampler runs was a
 * horizontally-scrolling strip of chips inside a vertically-scrolling sheet,
 * which could hide its own current value and fought the sheet for the gesture.
 * Reported from the phone, 2026-09-15, as *"the checkpoint picker is broken"*.
 *
 * ⚠ So the branch lives HERE and nothing outside this file chooses a control.
 */
@Composable
internal fun Chooser(
    label: String,
    hint: String?,
    options: List<String>,
    current: String,
    onPick: (String) -> Unit,
    /**
     * ⚠⚠ True when the NUMBER of options depends on something else — the
     * resolutions a checkpoint ships. Such a list is always a dropdown: under
     * [CHIP_LIMIT] it flipped to chips for a model with two sizes and back for
     * one with seven, on the same node (reported 2026-09-19, AbsoluteReality
     * Inpaint). The checkpoint picker's rule, `docs/UI.md` §8.6.
     */
    variesInLength: Boolean = false,
    /**
     * ⭐ An ⓘ after the choices that opens [onInfo]'s explanation: which option to use when
     * (Motion transfer's Mode, the user's call 2026-10-15). Null draws none.
     */
    onInfo: (() -> Unit)? = null,
    /** ⭐ The short line that stays visible under the choices; [hint] is behind the (i). */
    note: String? = null,
) {
    if (variesInLength || options.size > CHIP_LIMIT) {
        ChoiceDropdown(label, hint, options, current, onPick, onInfo, note)
    } else {
        ChoiceRow(label, hint, options, current, onPick, onInfo, note)
    }
}

/** ⭐ [Chooser]'s ⓘ: the same small icon button wherever a choice explains itself. */
@Composable
private fun ChoiceInfoButton(label: String, onInfo: () -> Unit) {
    HintIconButton(onClick = onInfo, hint = stringResource(R.string.inspector_cd_choice_info, label), modifier = Modifier.size(36.dp)) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One value out of a list too long for chips.
 *
 * ⚠ The look of a text field ([com.abrah.nightmare.ui.DropdownField]) rather than a bare button: it matches
 * every other row in this sheet, and the label stays visible while a value is
 * chosen — a plain button showing only the current value gives no clue what it
 * sets.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceDropdown(
    label: String,
    hint: String?,
    options: List<String>,
    current: String,
    onPick: (String) -> Unit,
    onInfo: (() -> Unit)? = null,
    note: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = Modifier.weight(1f)) {
        com.abrah.nightmare.ui.DropdownField(
            value = current,
            open = open,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            supportingText = note?.let {
                {
                    Text(
                        it,
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(androidx.compose.material3.ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                DropdownMenuItem(
                    text = { Text(o) },
                    onClick = { onPick(o); open = false },
                )
            }
        }
    }
    onInfo?.let { ChoiceInfoButton(label, it) }
    if (hint != null) com.abrah.nightmare.ui.InfoBubble(label, hint)
    }
}

/**
 * A bounded number, as a slider with its value in the label.
 *
 * ⚠⚠ The VALUE IS IN THE LABEL, and that is not decoration: a slider with no
 * readout cannot tell you that cfg is 1.5 rather than 1.6, and on a distilled
 * checkpoint that difference is visible in the picture.
 *
 * ⚠ An `int` knob snaps to whole numbers via `steps`; a `float` keeps one
 * decimal. Writing back the raw float would put `7.500000119` into the graph
 * and into every cache key derived from it.
 */
@Composable
internal fun SliderRow(
    widget: Widget,
    current: String,
    onSet: (String) -> Unit,
    /**
     * ⭐⭐ Called once when the finger LIFTS, for a knob whose [onSet] is too
     * expensive to run per frame.
     *
     * ⚠⚠ Null for every ordinary knob, and that is deliberate: writing a
     * param on each change is what makes the preview and the node title follow
     * the thumb. The DiT size sliders are the exception — a size write
     * invalidates every derived picture on the canvas and prints a line in the
     * run log ([HarnessViewModel.setNodeResolution]), so per-frame it would be
     * sixty invalidations and sixty log lines for one drag.
     */
    onCommit: (() -> Unit)? = null,
    /** ⭐ A label of its own, for a slider outside a node (Settings); null = the knob's name, localised. */
    label: String? = null,
    /** Printed after the value: " °C". */
    unit: String = "",
    /** ⭐ The value in words of its own ("1 h 30 min"), and what it snaps to. */
    said: ((Int) -> String)? = null,
    snap: (Int) -> Int = { it },
    /** ⭐ From this value on the name, the value and the track are red. */
    redFrom: Int = Int.MAX_VALUE,
) {
    val min = widget.min!!.toFloat()
    val max = widget.max!!.toFloat()
    val isInt = widget.type == "int"
    // ⚠ Decimals follow the RANGE, not the type. One decimal is right for cfg
    // over 1..20 and useless for feather over 0..0.2, where every value a user
    // can pick rounds to "0.0" — which reads as a slider that does nothing.
    // ⚠ Decimals follow the VALUE for a [Widget.fine] knob: two below 2.0,
    // where a distilled model lives and 1.02 differs visibly from 1.2, and one
    // above it, where nobody is choosing between 7.4 and 7.45.
    fun decimalsAt(v: Float) =
        if (widget.fine) (if (v < FINE_EDGE) 2 else 1)
        else if (max - min <= 1f) 2 else 1
    // ⚠ Falls back to the DEFAULT, not to `min`: a param that failed to parse
    // is a bug, and pinning the slider to the low end of the range would
    // quietly change what the node renders with.
    val value = current.toFloatOrNull()
        ?: widget.default?.toFloatOrNull()
        ?: min
    val shown = value.coerceIn(min, max)
    // ⭐ Audit A10-6: a value past the track's end (100 steps read from an imported picture) is what the Run uses, so it is
    // the number shown, with the thumb at the end. ⚠ Not clamped: that would change the picture's recipe.
    // ⚠ Except where the run itself cuts it there ([Widget.cutsPastMax]): then the end IS what runs.
    val told = (if (value > max && !widget.cutsPastMax) value else shown)
        // ⭐ ...and a number the run raises ([Widget.leastAboveZero]) shows what it is raised to.
        .let { if (isInt) widget.raised(it.roundToInt()).toFloat() else it }
    // ⭐⭐ A [Widget.fine] slider is NOT linear in its value: the track position
    // is the square root of the normalised value, so the bottom of the range
    // gets far more travel. On cfg 1..20 that turns the 1.0-2.0 band from 5% of
    // the track into ~23% -- enough to land 1.02 on with a finger, which is the
    // whole point of the request.
    //
    // ⚠ Monotonic and exactly invertible, so the thumb sits where the value
    // says it does; a piecewise mapping would have a visible kink at the joint.
    // ⚠ The VALUE written to the graph is unchanged by any of this -- the
    // curve is presentation, and the param stays a plain number.
    fun toTrack(v: Float): Float =
        if (!widget.fine || max <= min) v
        else min + (max - min) * sqrt(((v - min) / (max - min)).coerceIn(0f, 1f))
    fun fromTrack(t: Float): Float {
        if (!widget.fine || max <= min) return t
        val n = ((t - min) / (max - min)).coerceIn(0f, 1f)
        return min + (max - min) * n * n
    }
    // ⭐ Review accessibility-and-small-screens-2: the name and the readout are built once, for the label and for TalkBack,
    // which otherwise reads only a percent of the track (of a square-root track on a fine knob).
    val name = label ?: widget.name.localizedKnobLabel()
    val red = told >= redFrom
    val readout = said?.invoke(told.roundToInt()) ?: (if (isInt) grouped(told.roundToInt()) else fixed(told, decimalsAt(told))) + unit
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (red) Text("$name   $readout", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        else com.abrah.nightmare.ui.NameWithInfo(
            "$name   $readout",
            widget.localizedHint(), small = true,
        )
        Slider(
            colors = if (red) androidx.compose.material3.SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.error, activeTrackColor = MaterialTheme.colorScheme.error,
                inactiveTrackColor = MaterialTheme.colorScheme.errorContainer,
            ) else androidx.compose.material3.SliderDefaults.colors(),
            // ⭐ The thumb sits where the readout says, also for a number the run raises ([Widget.leastAboveZero]).
            value = toTrack(if (isInt && (widget.leastAboveZero != null || widget.skips != null)) widget.raised(shown.roundToInt()).toFloat() else shown),
            onValueChange = { t ->
                val v = fromTrack(t)
                // ⭐ A [Widget.step] snaps to its grid from `min` — 512, 768, …
                val step = widget.step
                onSet(
                    if (isInt && step != null && step > 0) {
                        (min + ((v - min) / step).roundToInt() * step).roundToInt().coerceIn(min.roundToInt(), max.roundToInt()).toString()
                    } else if (isInt) snap(widget.raised(v.roundToInt())).toString() else fixed(v, decimalsAt(v))
                )
            },
            valueRange = min..max,
            // ⚠⚠ CONTINUOUS, even for an int knob — the snapping is done in
            // onValueChange instead. Material3 draws a tick mark per position
            // whenever `steps > 0`, so `steps` over 1..50 came out as 48 dots
            // stippled across the track: unreadable, and it made a slider that
            // is really about "roughly how many" look like a precision
            // instrument. Rounding the written value gives the same snap with
            // none of that.
            steps = 0,
            onValueChangeFinished = onCommit ?: {},
            modifier = Modifier.fillMaxWidth().touchEdge().semantics { contentDescription = name; stateDescription = readout },
        )
        widget.localizedNote()?.let {
            Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * ⭐ One picture editor on a node: its name, the preview that opens it, and
 * the panel behind it.
 *
 * ⚠ A type rather than parallel lists, because the thumbnail row, the tab
 * row and the index the popup is open at are all read from one order.
 */
/**
 * ⚠ The longest edge the CROP and MASK tiles are rendered at. They are a
 * third of a phone wide; building them at the render resolution cost a
 * dropped frame every time the sheet opened.
 */
internal const val THUMB_MAX_EDGE = 384


@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceRow(
    label: String,
    hint: String?,
    options: List<String>,
    current: String,
    onPick: (String) -> Unit,
    onInfo: (() -> Unit)? = null,
    note: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // ⚠ The same label style as a slider's (`bodyMedium`), not the hint's:
        // a knob's name reads alike whichever control draws it (§7.4).
        com.abrah.nightmare.ui.NameWithInfo(label, hint, small = true)
        // ⭐ It wraps: scrolled sideways, the last choice was cut at 320 dp (Openpose), and nothing said there was more.
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (o in options) {
                com.abrah.nightmare.ui.StudioFilterChip(
                    modifier = Modifier.align(Alignment.CenterVertically),
                    selected = o == current,
                    onClick = { onPick(o) },
                    // ⚠ A chip is pressed, so it is Capitalised (§7.1). The VALUE
                    // written stays `black` — only what is drawn changes.
                    label = { Text(o.replaceFirstChar { it.uppercase() }, fontSize = 12.sp) },
                    shape = RoundedCornerShape(10.dp),
                )
            }
            // ⭐ Right after the last choice ("As is" on Motion transfer).
            onInfo?.let { Box(Modifier.align(Alignment.CenterVertically)) { ChoiceInfoButton(label, it) } }
        }
        note?.let {
            Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * ⭐ The node page's LoRA picker, out of [NodeInspectorBody]. ⚠ Its own function for size, not reuse: R8 built that
 * ~17k-instruction method with one register an object on one path and an int on another, which ART below 17 rejects
 * (1.6.207's crash on open, and again before 1.6.210's release: `tools/verify_dex.sh`). Every block moved out of it
 * keeps it further from that edge.
 */
@Composable
internal fun NodeLoraPicker(
    nodeId: String,
    node: com.abrah.nightmare.Node,
    type: NodeType?,
    loraEpoch: Int,
    onSetParam: (node: String, name: String, value: String) -> Unit,
    onImportLora: (() -> Unit)?,
    onBrowseLoras: ((com.abrah.nightmare.LoraSources.Target) -> Unit)?,
    onAddToPrompt: ((String) -> Unit)?,
    onReplacePrompt: ((String) -> Unit)?,
    onDeleteLora: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    @Suppress("NAME_SHADOWING") val loraEpoch = LocalLoraEpoch.current ?: loraEpoch
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // ⚠ Re-read every time it opens: an import on the Settings tab
    // happens while a graph is on the canvas, and a list cached at
    // composition would not show the file that was just added.
    // ⚠⚠ Keyed on [loraEpoch] as well, so an Add made from INSIDE this
    // dialog lands in its own list. Without it the read is remembered
    // across the import and the file a person just picked is invisible
    // until they close and reopen — which is exactly the shape of bug
    // the Add button was added to remove.
    // ⚠⚠ OFF the main thread ([rememberOffMain], `docs/UI.md` §8.9a): a directory scan in composition is what
    // made this sheet open choppy once already (the note at the top of [NodeInspector]).
    val installed = rememberOffMain(nodeId, "lora files", loraEpoch) {
        com.abrah.nightmare.BackendProcess.lorasDir(ctx).listFiles { f ->
            f.isFile && f.extension.equals("safetensors", ignoreCase = true)
        }.orEmpty().map { it.name to it.length() }.sortedBy { it.first.lowercase() }
    }
    // ⭐ Each file's date and base (headers only, cached), read off the main thread.
    val library by androidx.compose.runtime.produceState<List<com.abrah.nightmare.LoraLibrary.Item>?>(null, loraEpoch) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.abrah.nightmare.LoraLibrary.list(
                com.abrah.nightmare.BackendProcess.lorasDir(ctx), com.abrah.nightmare.LoraLibrary.baseOverrides(ctx),
            )
        }
    }
    // ⭐ Notes beside the files ([com.abrah.nightmare.LoraNotes]); re-read
    // with the list, written straight back on save.
    val loraDir = com.abrah.nightmare.BackendProcess.lorasDir(ctx)
    val notesRead = rememberOffMain(nodeId, "lora notes", loraEpoch) { com.abrah.nightmare.LoraNotes.read(loraDir) }
    var savedNotes by remember(loraEpoch) { mutableStateOf<Map<String, String>?>(null) }
    // ⚠ Nothing until both land (a frame or two): a picker drawn on an EMPTY list marks every chosen LoRA missing.
    if (installed == null || notesRead == null) return
    val loraNotes = savedNotes ?: notesRead
    LoraPicker(
        installed = installed,
        spec = node.params[com.abrah.nightmare.SdSampler.LORAS].orEmpty(),
        onSet = { onSetParam(nodeId, com.abrah.nightmare.SdSampler.LORAS, it) },
        onDismiss = onDismiss,
        onImport = onImportLora,
        // ⭐ Only where this family's LoRAs can be searched ([com.abrah.nightmare.LoraSources.Target.of]).
        onBrowse = (type as? com.abrah.nightmare.SdSampler)?.family
            ?.let { com.abrah.nightmare.LoraSources.Target.of(it) }
            ?.let { t -> onBrowseLoras?.let { cb -> { cb(t) } } },
        notes = loraNotes,
        onSaveNote = { name, note ->
            savedNotes = com.abrah.nightmare.LoraNotes.write(loraDir, name, note)
        },
        onAddToPrompt = onAddToPrompt,
        onReplacePrompt = onReplacePrompt,
        onDelete = onDeleteLora,
        library = library,
        nodeBase = if (node.type == com.abrah.nightmare.npu.H3Node.name) com.abrah.nightmare.LoraLibrary.Base.H3
        else if (node.type in com.abrah.nightmare.WAN_TYPES) com.abrah.nightmare.LoraLibrary.Base.WAN
        else if (node.type == com.abrah.nightmare.music.MusicNode.name) {
            if (com.abrah.nightmare.music.MusicNode.isYue(node.params[com.abrah.nightmare.music.MusicNode.MODEL])) com.abrah.nightmare.LoraLibrary.Base.YUE2
            else com.abrah.nightmare.LoraLibrary.Base.ACE
        }
        else (type as? com.abrah.nightmare.SdSampler)?.family?.let { f ->
            com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())?.takeIf { it.family == f }
                ?.let { com.abrah.nightmare.LoraLibrary.Base.of(it) } ?: com.abrah.nightmare.LoraLibrary.Base.of(f)
        },
        experimental = com.abrah.nightmare.LoraSources.Target.experimental((type as? com.abrah.nightmare.SdSampler)?.family),
        // ⭐ GitHub #51: below 0 where the engine takes it, the DiT families and Wan (`LoraSpec.MIN_NEGATIVE`).
        allowNegative = node.type in com.abrah.nightmare.WAN_TYPES ||
            (type as? com.abrah.nightmare.SdSampler)?.family?.dit == true,
    )
}

/**
 * Choose an image, and keep it.
 *
 * ⚠⚠ The picked file is COPIED into the app ([PickCopy], [com.abrah.nightmare.PickedFiles]): a picked address stops
 * opening when its grant goes, with the process or at Android's 512-grant cap, and a workflow saved today then fails
 * with "pick the image again".
 *
 * ⚠ `OpenDocument`, not `GetContent`: a file too large to copy keeps its address, and only the former's (and the PHOTO
 * PICKER's, `PickVisualMedia`) can be persisted. `GetContent` hands back a one-shot grant that looks identical until it
 * stops working.
 */
/**
 * ⭐⭐ The two ways to choose a picture: [photos] (the system photo picker, the
 * default — the user's call, 2026-10-01: *"use photo & video picker instead of
 * the file app"*) and [files] (the document picker, for a picture the gallery
 * does not index — a PNG in an app folder). Invoking it opens [photos], so every
 * caller that took a `() -> Unit` keeps working; [ImageActions] and the empty
 * frame offer [files] as the folder icon ([FilesButton]).
 *
 * ⚠⚠ [photos] on a phone WITHOUT Android's photo picker (no Google services on
 * Android ≤ 12 — Chinese phones) opens the phone's own GALLERY app, which shows
 * every album; androidx's own fallback there is the file browser, where a Xiaomi
 * user could not find their albums (report, 2026-10-08).
 */
internal class ImagePick(val photos: () -> Unit, val files: () -> Unit) : () -> Unit {
    override fun invoke() = photos()
}

/**
 ⭐ The system picker, as a plain `() -> Unit` anything can call.
 *
 * ⚠⚠ Hoisted out of [ImagePicker] because the FULLSCREEN viewer needs the same
 * launcher, and an activity-result launcher may not be registered inside an `if`
 * -- it is registered and torn down as the condition flips, which is precisely
 * when the result arrives: the picker runs while this activity is stopped.
 */
@Composable
internal fun rememberImagePick(
    /**
     * ⭐ GitHub #107: several pictures at once, from the photo picker and Files. Null keeps the one-picture pickers.
     * ⚠ The phone's own Gallery fallback still hands back one. ⚠ First, so a trailing lambda stays [onPicked].
     */
    onPickedMany: ((List<String>) -> Unit)? = null,
    onPicked: (String) -> Unit,
): ImagePick {
    val ctx = LocalContext.current
    // ⚠ Read through `rememberUpdatedState`: the launcher outlives the
    // composition that made it, so a captured callback would write the chosen
    // photo into a node the user has since navigated away from.
    val current = rememberUpdatedState(onPicked)
    val currentMany = rememberUpdatedState(onPickedMany)
    val copy = rememberPickCopy()
    val onResult: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            val land = current.value
            copy.bring(listOf(uri)) { land(it.first()) }
        }
    }
    val onResults: (List<android.net.Uri>) -> Unit = { uris ->
        val one = current.value
        val many = currentMany.value
        copy.bring(uris) { held -> if (many != null && held.size > 1) many(held) else one(held.first()) }
    }
    // ⚠ All registered unconditionally, for the reason in the note above.
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onResult)
    val docs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onResult)
    val mediaMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK), onResults)
    val docsMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onResults)
    val many = onPickedMany != null
    // ⭐ The phone's own Gallery app (`ACTION_PICK`) — [ImagePick]'s note.
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        onResult(r.data?.data)
    }
    val openGallery: () -> Unit = {
        try {
            gallery.launch(
                Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                    .setType("image/*"),
            )
        } catch (e: android.content.ActivityNotFoundException) {
            docs.launch(arrayOf("image/*"))
        }
    }
    // ⚠⚠ Asked BEFORE the Gallery opens, and the Gallery opens whatever the answer:
    // its URI cannot be persisted (`takePersistableUriPermission` throws), so a picture
    // that could not be copied is readable after a restart only with "Photos and videos".
    // A denied permission answers at once with no dialog, so this never nags.
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { openGallery() }
    return remember(media, docs, gallery, askPhotos, mediaMany, docsMany, many) {
        ImagePick(
            photos = {
                if (many && ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                    mediaMany.launch(
                        androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                } else if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                    media.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                        ),
                    )
                } else {
                    val perm = if (android.os.Build.VERSION.SDK_INT >= 33) {
                        android.Manifest.permission.READ_MEDIA_IMAGES
                    } else {
                        android.Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                    if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, perm) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) openGallery() else askPhotos.launch(perm)
                }
            },
            files = { if (many) docsMany.launch(arrayOf("image/*")) else docs.launch(arrayOf("image/*")) },
        )
    }
}

/** ⭐ The most pictures one pick takes (GitHub #107): a picture and its references with room to spare. */
private const val MAX_PICK = 9

/**
 * ⭐ The Video node's picker: Choose a video (the system picker on videos) and Files, then the
 * clip's first and last frames ([VideoEnds]) and ✕ to clear it. Its first frame shows on the node once it has run, like any clip.
 */
@Composable
internal fun VideoPicker(current: String, onPicked: (String) -> Unit, onClear: () -> Unit) {
    val pick = rememberVideoPick(onPicked)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.abrah.nightmare.ui.StudioOutlinedButton(onClick = pick.photos) { Text(stringResource(R.string.video_in_choose)) }
            FilesButton(pick.files)
        }
        // ⭐ Under the buttons: the clip's first and last frames, not its file name (the user's
        // call, 2026-10-16), with ✕ to clear it.
        if (current.isBlank()) {
            Text(stringResource(R.string.video_in_none), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(verticalAlignment = Alignment.Top) {
                VideoEnds(current, Modifier.weight(1f))
                HintIconButton(onClick = onClear, hint = stringResource(R.string.video_in_clear), modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }
        }
    }
}

/**
 * ⭐ The Music node's Cover (P4, YuE2): Choose a song (the document picker on any audio or a video, [com.abrah.nightmare.music.MusicAudio.COVER_MIMES], copied into the app as
 * a video is, [PickCopy]), its name, and ✕ to clear it. [VideoPicker]'s shape.
 */
@Composable
internal fun SongPicker(current: String, onPicked: (String) -> Unit, onClear: () -> Unit) {
    val picked = rememberUpdatedState(onPicked)
    val copy = rememberPickCopy()
    val docs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val land = picked.value
            copy.bring(listOf(uri)) { land(it.first()) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.music_cover_title), style = MaterialTheme.typography.labelLarge)
        com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { docs.launch(com.abrah.nightmare.music.MusicAudio.COVER_MIMES) }) {
            Text(stringResource(R.string.music_cover_choose))
        }
        if (current.isBlank()) {
            Text(stringResource(R.string.music_cover_none), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(displayNameOf(current), style = NoteTextStyle, modifier = Modifier.weight(1f))
                HintIconButton(onClick = onClear, hint = stringResource(R.string.music_cover_clear), modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }
        }
    }
}

/**
 * ⭐ [rememberImagePick] for a VIDEO: the system picker on videos, or the document picker, the file copied into the app
 * as there. ⚠ Registered unconditionally, as there.
 */
@Composable
internal fun rememberVideoPick(onPicked: (String) -> Unit): ImagePick {
    val ctx = LocalContext.current
    val current = rememberUpdatedState(onPicked)
    val copy = rememberPickCopy()
    val onResult: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            val land = current.value
            copy.bring(listOf(uri)) { land(it.first()) }
        }
    }
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onResult)
    val docs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onResult)
    return remember(media, docs) {
        ImagePick(
            photos = {
                if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                    media.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                } else {
                    docs.launch(arrayOf("video/*"))
                }
            },
            files = { docs.launch(arrayOf("video/*")) },
        )
    }
}

/**
 * ⭐⭐ **A picked photo's name**, for the one line under the swap and bin.
 *
 * ⚠ `DISPLAY_NAME` from the provider, which is what the gallery calls the
 * file. ⚠⚠ Falling back to the last path segment rather than to the whole
 * URI: a provider that answers nothing still leaves something a person can read,
 * and the URI is the string this function exists to keep off the screen.
 *
 * ⚠ `remember`ed on the URI — it is a `ContentResolver` query, and the sheet
 * recomposes on every keystroke in a prompt two nodes away.
 */
@Composable
private fun displayNameOf(uri: String): String {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // ⚠⚠ Off the main thread: a provider query is IPC to another process, and
    // it ran in the frame that opens the node (2026-09-24). The URI's last
    // segment shows until the name lands.
    return rememberOffMain(uri, "display name") {
        if (uri.isBlank()) return@rememberOffMain uri
        val parsed = runCatching { android.net.Uri.parse(uri) }.getOrNull()
            ?: return@rememberOffMain uri
        val fromProvider = runCatching {
            ctx.contentResolver.query(
                parsed,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        fromProvider?.takeIf { it.isNotBlank() }
            ?: parsed.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: uri
    } ?: runCatching { android.net.Uri.parse(uri).lastPathSegment }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri
}

/** ⭐ The Image node's picker: [PictureSources] while it is empty, the row of icons ([ImageActions]) once it holds a picture. */
@Composable
internal fun ImagePicker(
    current: String,
    onPicked: (String) -> Unit,
    onClear: () -> Unit,
    /** ⭐ "Blank page", the empty frame's last cell. */
    onBlank: () -> Unit,
    /** ⭐ The Draw tile beside the picker's ([ImageActions] tiles); null draws none. */
    onDraw: (() -> Unit)? = null,
    /** ⭐ Several pictures picked at once (GitHub #107); null takes one. */
    onPickedMany: ((List<String>) -> Unit)? = null,
) {
    val pick = rememberImagePick(onPickedMany = onPickedMany, onPicked = onPicked)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // ⭐⭐ A WORD while there is no picture, ICONS once there is one, and the
        // asymmetry is deliberate. An empty node has nothing on it to explain
        // itself, so the one control it carries says what it does; a node with a
        // photo already explains itself, and a full-width "choose another" then
        // spends the sheet's widest row restating it. Asked for from the phone.
        if (current.isBlank()) {
            // ⭐⭐⭐ **A framed place where the picture will go**, not a button saying so (the user, 2026-09-22), in cells: the
            // photos, the files, a blank page. ⭐ One low row of them, each an icon and its two lines, the whole cell the
            // target (the user, 2026-12-28: no Add buttons, and no more height than it needs).
            PictureSources(
                listOf(
                    PictureSource(R.string.pick_photos_title, R.string.pick_photos_sub, pick.photos) { SourceIcon(painterResource(R.drawable.ic_gallery)) },
                    PictureSource(R.string.pick_files_title, R.string.pick_files_sub, pick.files) { SourceIcon(rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon)) },
                    PictureSource(R.string.draw_blank, R.string.draw_blank_sub, onBlank) { SourceIcon(rememberVectorPainter(com.abrah.nightmare.ui.EaselIcon)) },
                ),
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImageActions(
                    onPick = pick,
                    onClear = onClear,
                    onDraw = onDraw,
                    tiles = true,
                )
                // ⭐⭐⭐ **The FILE's name, not the URI.** The user's call,
                // 2026-09-22: *"show the correct image name not the content://
                // bullshit"*.
                //
                // ⚠⚠ `content://media/picker/0/com.android.providers.../media/
                // 1000000034` is not a name of anything — it is the handle the
                // picker returned, it means nothing to the person who chose the
                // photo, and it is the widest string on the sheet.
                // [displayNameOf] asks the provider for `DISPLAY_NAME` and falls
                // back to the last path segment, so a provider that answers
                // nothing still gets something shorter than this.
                Text(
                    displayNameOf(current),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
    }

}

/**
 * ⭐ Swap flow's list: the flows this model runs, the open one marked. ⚠ Rows like the Use dialog's
 * ([com.abrah.nightmare.ui.ModelsScreen]), so the two lists of flows read as one thing.
 */
@Composable
internal fun SwapFlowDialog(
    flows: List<com.abrah.nightmare.canvas.SwapFlow>,
    onPick: (com.abrah.nightmare.canvas.Recipe) -> Unit,
    onDismiss: () -> Unit,
) {
    // ⭐ The flow picked, while it is asked whether what the person added may go ([SwapFlow.drops]). ⚠ The app has no undo for it.
    var asking by remember { mutableStateOf<com.abrah.nightmare.canvas.SwapFlow?>(null) }
    asking?.let { f ->
        val r = f.recipe
        com.abrah.nightmare.ui.StudioDialog(
            onDismissRequest = onDismiss,
            title = { Text(r.labelRes?.let { stringResource(it) } ?: r.label) },
            text = { Text(swapLossText(f.drops, LocalContext.current)) },
            confirmButton = { StudioButton(onClick = { onPick(r) }) { Text(stringResource(R.string.swap_flow)) } },
            dismissButton = { com.abrah.nightmare.ui.StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }
    com.abrah.nightmare.ui.StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.swap_flow)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.swap_flow_note), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (f in flows) {
                    val r = f.recipe
                    com.abrah.nightmare.ui.ChoiceWithInfo(
                        (r.labelRes?.let { stringResource(it) } ?: r.label) + if (f.current) "  ·  " + stringResource(R.string.swap_flow_current) else "",
                        r.aboutOn()?.let { stringResource(it) } ?: r.about,
                        color = if (f.current) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                    ) { if (!f.current) { if (f.drops.isNotEmpty()) asking = f else onPick(r) } }
                }
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** ⭐ One place a picture can come from: a cell of [PictureSources]. */
internal class PictureSource(
    @androidx.annotation.StringRes val title: Int,
    @androidx.annotation.StringRes val sub: Int,
    val onClick: () -> Unit,
    val icon: @Composable () -> Unit,
)

@Composable
internal fun SourceIcon(painter: androidx.compose.ui.graphics.painter.Painter) {
    Icon(painter, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
}

/**
 * ⭐⭐ Where a picture can come from, while there is none: the Image node's and the ControlNet tile's. One dashed frame, a cell a
 * source, as tall as the longest text needs. ⚠ The dashes are drawn: `Modifier.border` cannot dash.
 */
@Composable
internal fun PictureSources(sources: List<PictureSource>) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    val dash = remember { androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f)) }
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).drawBehind {
            drawRoundRect(
                color = outline, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), pathEffect = dash),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
            )
        },
    ) {
        sources.forEachIndexed { i, s ->
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .drawBehind {
                        if (i > 0) drawLine(outline, androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, size.height), 1.dp.toPx(), pathEffect = dash)
                    }
                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = s.onClick).padding(horizontal = 6.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                s.icon()
                Spacer(Modifier.height(4.dp))
                Text(stringResource(s.title), style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text(
                    stringResource(s.sub), style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Pick a different picture, or forget this one.
 *
 * ⭐ Shared with the fullscreen viewer, which is the other place a person is
 * looking straight at the photo and wants to swap or drop it -- and having it in
 * one composable is what keeps the two from drifting into different gestures for
 * the same two jobs.
 */
@Composable
internal fun ImageActions(
    onPick: () -> Unit,
    onClear: () -> Unit,
    tint: Color? = null,
    /** ⭐ The Draw tile, shown with [tiles]. */
    onDraw: (() -> Unit)? = null,
    /**
     * ⭐ The Image node's row as square tiles (the user's mock, 2026-10-23): Photos (filled), Files, Draw, Delete (red),
     * then the name. ⚠ The fullscreen viewer keeps the plain icons over its picture.
     */
    tiles: Boolean = false,
) {
    if (tiles) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionTile(painterResource(R.drawable.ic_gallery), stringResource(R.string.inspector_cd_choose_different), filled = true, onClick = onPick)
            (onPick as? ImagePick)?.let {
                ActionTile(androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon), stringResource(R.string.pick_files), onClick = it.files)
            }
            onDraw?.let {
                ActionTile(androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.EaselIcon), stringResource(R.string.draw_on_picture), onClick = it)
            }
            RemovePictureTile(onClear)
        }
        return
    }
    HintIconButton(onClick = onPick, hint = stringResource(R.string.inspector_cd_choose_different)) {
        Icon(
            painterResource(R.drawable.ic_gallery),
            contentDescription = null,
            tint = tint ?: MaterialTheme.colorScheme.primary,
        )
    }
    // ⭐ The document picker, for a picture the photo picker does not show: the folder ICON the tile row draws, not
    // the word (the user's call, 2026-10-23: the viewer's row is icons).
    (onPick as? ImagePick)?.let {
        HintIconButton(onClick = it.files, hint = stringResource(R.string.pick_files)) {
            Icon(
                com.abrah.nightmare.ui.FolderIcon,
                contentDescription = null,
                tint = tint ?: MaterialTheme.colorScheme.primary,
            )
        }
    }
    // ⚠ Removes the PICTURE, not the node. Both are destructive and they sit two
    // rows apart in this sheet, which is why this one carries a label saying so
    // rather than being a second bare bin.
    HintIconButton(onClick = onClear, hint = stringResource(R.string.inspector_cd_remove_picture)) {
        Icon(
            Icons.Filled.Delete,
            contentDescription = null,
            tint = tint ?: MaterialTheme.colorScheme.error,
        )
    }
}

/** ⭐ The red bin of [ImageActions]' row, alone where the picture cannot be another photo (Anima's pose). */
@Composable
internal fun RemovePictureTile(onClear: () -> Unit) = ActionTile(
    androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Filled.Delete), stringResource(R.string.inspector_cd_remove_picture),
    danger = true, onClick = onClear,
)

/** ⭐ One square tile of [ImageActions]' row: as high as the buttons beside it, outlined; [filled] violet, [danger] a red glyph. */
@Composable
private fun ActionTile(
    painter: androidx.compose.ui.graphics.painter.Painter,
    description: String,
    filled: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    com.abrah.nightmare.ui.OwnTarget {
        androidx.compose.material3.Surface(
            onClick = onClick,
            shape = RoundedCornerShape(com.abrah.nightmare.ui.Radius.button),
            color = if (filled) MaterialTheme.colorScheme.primary else Color.Transparent,
            border = if (filled) null else BorderStroke(1.dp, MaterialTheme.studio.controlBorder),
            modifier = Modifier.size(width = 44.dp, height = 36.dp).semantics { this.contentDescription = description },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter, contentDescription = null,
                    tint = when {
                        filled -> MaterialTheme.colorScheme.onPrimary
                        danger -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * ⭐⭐ "A file" — the document picker, as the FOLDER ICON tile the Image node's row draws ([ActionTile]), never the
 * word (the user, 2026-10-23: "i still see Files across the app"). ONE function for every place that offers it: the
 * empty Image frame, the Video picker and the LoRA picker. The word stays as the content description.
 */
@Composable
internal fun FilesButton(onClick: () -> Unit) {
    ActionTile(
        androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon),
        stringResource(R.string.pick_files),
        onClick = onClick,
    )
}

/**
 * ⭐ The pills under a picture or a 3D object on its page, the seed's on a second line where both do not fit, as in full screen ([ViewerPills]).
 * ⚠ In one row the first took its width and left the seed's number and its buttons almost none (320 dp, or a large font).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PagePills(modifier: Modifier, pills: @Composable () -> Unit) = androidx.compose.foundation.layout.FlowRow(
    modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) { pills() }

/**
 * ⭐⭐ **The picture's SIZE, in a container of its own.**
 *
 * Asked for 2026-09-22: *"in fullscreen views show output dimension as well
 * before the seed and its copy btn, separate containers for both."*
 *
 * ⚠ Its own pill rather than a field inside [SeedRow]: they are facts about
 * different things — the size is what came out, the seed is what would make it
 * again — and the seed's container exists to bind the number to its own two
 * buttons (see that function's note). Putting a third, unrelated value inside it
 * would undo exactly that.
 * ⚠ `512x512`, the app's spelling everywhere (`docs/UI.md` §8.11).
 */
@Composable
internal fun SizePill(
    width: Int, height: Int, tint: Color? = null,
    /** ⭐ Room for a size this many letters long, whatever this one is. */
    room: Int = 0,
) {
    // ⭐ [com.abrah.nightmare.ui.MetaPill] — the same height, typeface and corners as the seed beside it.
    // A [tint] means it sits over a picture (the fullscreen viewers).
    com.abrah.nightmare.ui.MetaPill(onPicture = tint != null) {
        androidx.compose.foundation.layout.Box(Modifier.padding(end = 8.dp), contentAlignment = Alignment.Center) {
            if (room > 0) Text("0".repeat(room), Modifier.alpha(0f).clearAndSetSemantics {}, style = com.abrah.nightmare.ui.metaValueStyle())
            Text("${width}x$height", style = com.abrah.nightmare.ui.metaValueStyle())
        }
    }
}

/**
 * ⭐ A clip's length beside its size, "5.1 s" (the owner, 2026-12-24: the clip's resolution was shown, not its duration).
 * [known] when it is stored ([Result.clipLength]); else the file at [path] is read once, on IO. Nothing until it is known.
 */
@Composable
internal fun LengthPill(path: String, known: ClipLength? = null, tint: Color? = null) {
    val ctx = LocalContext.current
    // ⚠ Fresh for each clip: the Results viewer swipes [path] under one pill, and a kept state showed the last clip's length.
    val length = remember(path, known) { mutableStateOf(known) }
    LaunchedEffect(path, known) {
        if (length.value == null) length.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ClipLength.reader(java.io.File(path)) }
    }
    val c = length.value?.takeIf { !it.still } ?: return
    com.abrah.nightmare.ui.MetaPill(onPicture = tint != null) {
        Text(clipLengthText(ctx, c, framesToo = false), Modifier.padding(end = 8.dp), style = com.abrah.nightmare.ui.metaValueStyle())
    }
}

/**
 * `seed 1234567` and a copy button.
 *
 * ⚠ The clipboard write is the whole point, and there is no confirmation of our
 * own: Android 13+ shows one already, and a second toast on top of the system's
 * reads as the app not knowing what just happened.
 */
@Composable
internal fun SeedRow(
    /** ⚠ Null = "rolls a new one each Run" — the row still shows, saying so. */
    seed: String?,
    tint: Color? = null,
    /** ⭐ Whether the seed is pinned — draws the padlock closed. */
    locked: Boolean = false,
    /**
     * ⭐ Flip the lock ([toggleSeedLock]). Null draws no padlock at all (a
     * kept result has no sampler to pin to).
     */
    onToggleLock: (() -> Unit)? = null,
    /**
     * ⭐⭐ Compact — the number and its copy button, no container, no caption.
     *
     * ⚠ For a row that is already crowded: the Results card carries five
     * controls beside this, and the full pill pushed the primary button off the
     * edge. ⚠ The caption is dropped rather than the copy button, because the
     * button is the reason the seed is on screen at all.
     */
    compact: Boolean = false,
    /** ⭐ For a narrow column (a viewer held sideways): the name, the number and the buttons one under the other. */
    stacked: Boolean = false,
) {
    val clipboard = LocalClipboardManager.current
    val muted = if (tint != null) tint.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant
    val iconTint = if (tint != null) tint else MaterialTheme.studio.accentText
    val target = Modifier.size(if (stacked) 48.dp else 36.dp)
    val name: @Composable () -> Unit = { Text(stringResource(R.string.inspector_seed_label), style = MaterialTheme.typography.labelLarge, color = muted) }
    val number: @Composable (Modifier) -> Unit = { m ->
        Text(
            seed ?: stringResource(R.string.inspector_seed_random_short),
            style = com.abrah.nightmare.ui.metaValueStyle(),
            color = if (tint != null) tint else MaterialTheme.colorScheme.onSurface,
            // ⚠ A very long seed gives way, never its buttons: copy still takes all of it.
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = m,
        )
    }
    // ⚠ 36dp targets with 18dp glyphs — inside a 36dp pill a 48dp IconButton made the
    // pill taller than the size pill beside it.
    val buttons: @Composable () -> Unit = {
        seed?.let { value ->
            HintIconButton(onClick = { clipboard.setText(AnnotatedString(value)) }, hint = stringResource(R.string.inspector_cd_copy_seed), modifier = target) {
                Icon(
                    painterResource(R.drawable.ic_copy),
                    contentDescription = null,
                    tint = iconTint, modifier = Modifier.size(18.dp),
                )
            }
        }
        onToggleLock?.let {
            HintIconButton(onClick = it, hint = stringResource(if (locked) R.string.inspector_cd_release_seed else R.string.inspector_cd_keep_seed), modifier = target) {
                Icon(
                    if (locked) Icons.Filled.Lock else com.abrah.nightmare.ui.LockOpenIcon,
                    contentDescription = null,
                    tint = iconTint, modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    if (compact) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) { number(Modifier); buttons() }
    } else if (stacked) com.abrah.nightmare.ui.MetaPill(onPicture = tint != null) {
        Column(Modifier.padding(top = 8.dp, bottom = if (seed == null && onToggleLock == null) 8.dp else 0.dp)) {
            name()
            number(Modifier.padding(end = 8.dp))
            // ⚠ Drawn from the pill's edge: a 48dp button has 15 of nothing before its glyph.
            Row(Modifier.offset(x = (-14).dp)) { buttons() }
        }
    } else {
        com.abrah.nightmare.ui.MetaPill(onPicture = tint != null) { name(); number(Modifier.weight(1f, fill = false)); buttons() }
    }
}

/**
 * ⚠⚠ The brush, as DreamUI defines it — `../LocalDream/dreamui`'s
 * `GenerateViewModel.brushRadiusFrac` and `GenerateScreen`'s `MaskParam.BRUSH`
 * range. Kept as named constants so the next person can see they were COPIED
 * rather than chosen, and so a drift between the two apps is a diff rather than
 * an argument.
 */
internal const val BRUSH_DEFAULT = 0.08f
internal const val BRUSH_MIN = 0.02f
internal const val BRUSH_MAX = 0.25f

/**
 * ⭐ A field's label, with the token count beside it when the field is prose —
 * `local-dream`'s `PromptCountLabel`, `Prompt 23/77`.
 *
 * ⚠⚠ ONE function for both text-field branches above (the focused one and the
 * plain one): a label added to one rendering branch and not the other is the
 * bug `docs/UI.md` §7.4 records three times.
 */
@Composable
internal fun ProseLabel(name: String, why: String?, count: com.abrah.nightmare.PromptTokens.Count?, /** Null: all the room it needs. */ most: androidx.compose.ui.unit.Dp? = null) {
    Row(if (most == null) Modifier else Modifier.widthIn(max = most), verticalAlignment = Alignment.CenterVertically) {
        // ⚠ The name gives way, never the count.
        Text(
            if (why != null) stringResource(R.string.knob_locked, name.localizedKnobLabel())
            else name.localizedKnobLabel(),
            maxLines = if (most == null) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
            modifier = if (most == null) Modifier else Modifier.weight(1f, fill = false),
        )
        if (count != null) {
            Text(
                "  ${count.label}",
                color = if (count.over) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        }
    }
}

/**
 * ⭐ Where a prompt box's token count stands ([ProseLabel]): beside the name while name, count and the icons on the border fit, which is measured.
 * With the dice and Translate they do not at 360 dp, and the icons lay over the count. ⇒ Then on the right of the line under the box ([CountLine]).
 */
internal class CountSpot {
    /** The left end of the icons, from the box's own left; null before they are placed. */
    var icons by mutableStateOf<Int?>(null)

    /** The height of the icons' own lines over the box, in pixels; 0 while they stand on its border. */
    var over by androidx.compose.runtime.mutableIntStateOf(0)

    /** [place], moved down under the icons' own lines. ⚠ They are drawn 8dp higher than they are placed. */
    @Composable
    fun under(place: Modifier): Modifier =
        if (over == 0) place else Modifier.padding(top = with(androidx.compose.ui.platform.LocalDensity.current) { (over.toDp() - 8.dp).coerceAtLeast(0.dp) }).then(place)

    /** The room from the label's start to the icons, when [name] and [count] need more than that; null when they fit. */
    @Composable
    fun tooNarrow(name: String, count: com.abrah.nightmare.PromptTokens.Count?): androidx.compose.ui.unit.Dp? {
        val left = icons ?: return null
        if (count == null) return null
        val words = name.localizedKnobLabel()
        val style = MaterialTheme.typography.bodySmall
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val need = remember(words, count, style, density) { listOf(words, "  ${count.label}").sumOf { measurer.measure(it, style, maxLines = 1).size.width } }
        // 16dp: where Material starts an outlined field's label.
        return with(density) { (left.toDp() - 16.dp).coerceAtLeast(0.dp).takeIf { it < need.toDp() } }
    }
}

/** ⭐ [line] under a prompt box, with [count] on its right when it has no room beside the name; null leaves the line as it was. */
@Composable
internal fun CountLine(count: com.abrah.nightmare.PromptTokens.Count?, line: @Composable () -> Unit) {
    if (count == null) return line()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { line() }
        Text(
            count.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp),
            color = if (count.over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * ⭐⭐ A bool knob: a checkbox, its label, and the hint under it. ⚠ THE one
 * drawing of it — the knob list and the crop tab's Enable auto crop both call
 * this, so the two cannot drift apart (`CLAUDE.md`, "call the existing
 * function"). ⚠ Not error red for a hint: a locked knob is information, not a
 * failure (`docs/UI.md` §8.5).
 */
@Composable
internal fun BoolKnobRow(
    label: String,
    hint: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    /** ⚠ Why it is locked, or its one short line: always visible, where [hint] is behind the (i). */
    note: String? = null,
) {
    // ⭐ Violet Studio (2026-10-08): every bool is the shared switch row, label left, Switch right.
    com.abrah.nightmare.ui.SwitchRow(label, hint, checked, onChange, enabled = enabled, note = note)
}

/**
 * ⭐⭐ A picture in a FRAME — 12dp corners and a 1dp soft outline, drawn round
 * the picture's own shape rather than round a letterboxed box, so the outline
 * hugs the pixels. The user's call, 2026-09-23 ("frames for all images in image
 * and output nodes"). ⚠ The ONE drawing of it: every framed picture calls this.
 *
 * @param box the space the picture may take — a fixed height for a before/after
 *   pair, a cap for a lone picture. The picture is centred in it.
 */
@Composable
internal fun FramedPicture(
    bitmap: androidx.compose.ui.graphics.ImageBitmap,
    contentDescription: String,
    box: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
    Box(box.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                // ⚠ Height first: a tall picture fills the box's height and a
                // wide one falls back to the width — either way the frame is
                // the picture's size, not the box's.
                .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(onClick = onClick),
        )
    }
}

/**
 * ⚠ Where [rememberOffMain] does its work: a background thread — except under
 * Robolectric, where it runs inline. Compose's test idling cannot see a
 * background thread, so a golden would capture a tile before its picture
 * landed (seen 2026-09-24: an empty Mask tile in every inpaint golden).
 */
internal val pictureDispatcher: kotlinx.coroutines.CoroutineDispatcher =
    if (android.os.Build.FINGERPRINT == "robolectric") kotlinx.coroutines.Dispatchers.Unconfined
    else kotlinx.coroutines.Dispatchers.Default

/**
 * ⭐ The licence's credit on the Music node's page while ACE-Music V1 Flash is its Model (the ACE Music v1 Flash
 * Community License §3: "ACE Music" linked to acemusic.ai on the screen where music is made, legible, clickable; §5.2:
 * users bound to its Acceptable Use Policy). Supporting text, the links in the accent text colour ([com.abrah.nightmare.ui.inlineOf]).
 */
@Composable
internal fun FlashCredit() {
    val text = androidx.compose.ui.res.stringResource(
        R.string.music_flash_credit,
        com.abrah.nightmare.music.MusicModel.FLASH_ATTRIBUTION_URL,
        com.abrah.nightmare.music.MusicModel.FLASH_LICENSE_URL,
    )
    val link = MaterialTheme.studio.accentText
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    Text(
        androidx.compose.runtime.remember(text, link) { com.abrah.nightmare.ui.inlineOf(text, codeBg, link) },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

/**
 * ⭐ A sentence and the button that answers it: side by side while the sentence keeps at least a third of the width, else the
 * button under it. ⚠ In a plain row the button took what it wanted, and in one of two columns the sentence had one letter a line.
 */
@Composable
internal fun NoteWithButton(note: String, button: String, onClick: () -> Unit) {
    androidx.compose.ui.layout.Layout(content = {
        Text(note, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StudioTextButton(onClick = onClick) { Text(button) }
    }, modifier = Modifier.fillMaxWidth()) { (text, action), c ->
        val b = action.measure(c.copy(minWidth = 0, minHeight = 0))
        val left = c.maxWidth - b.width - 8.dp.roundToPx()
        val beside = left * 3 >= c.maxWidth
        val t = text.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = if (beside) left else c.maxWidth))
        val gap = if (beside) 0 else 4.dp.roundToPx()
        val height = if (beside) maxOf(t.height, b.height) else t.height + gap + b.height
        layout(c.maxWidth, height) {
            t.placeRelative(0, if (beside) (height - t.height) / 2 else 0)
            b.placeRelative(if (beside) c.maxWidth - b.width else 0, if (beside) (height - b.height) / 2 else t.height + gap)
        }
    }
}
