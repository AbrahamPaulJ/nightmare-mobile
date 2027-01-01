package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.SwipeTabs

/**
 * Every node type that can be placed, in three tabs ([paletteTabs]).
 *
 * ⭐ **Plugins appear here with no special case.** The list is the executor's
 * registry, so a pack pushed to the device shows up beside `sample` and
 * `vae_decode` — which is the whole tier-0 promise made visible: a contributor's
 * node is not a second-class citizen in the palette either.
 *
 * ⚠ A bottom sheet rather than a side rail: a phone has no room for a permanent
 * palette, and docs/CLAUDE.md decided the palette is a sheet when the canvas was
 * still a plan.
 */
@Composable
fun NodePalette(
    types: Map<String, NodeType>,
    onPick: (NodeType) -> Unit,
    onDismiss: () -> Unit,
) {
    // ⚠ The app's own sheet, not Material's: that one is a dialog too, where `navigationBarsPadding()` may read 0.
    com.abrah.nightmare.ui.PullDownSheet(onDismiss = onDismiss, listToBar = true) {
        // ⚠ Three quarters of the screen, whatever the tab — never the page's own height.
        val screen = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
        NodePaletteContent(types, onPick, height = (screen * 0.75f).dp)
    }
}

/**
 * ⭐ The sheet's content, separate so a golden can draw it (a sheet
 * is a window of its own and a screenshot test cannot reach it).
 *
 * ⚠⚠ A FIXED height — [SwipeTabs] with `fillHeight`. Sized by its page, the sheet
 * grew and shrank on every swipe, so taps landed on the scrim and closed it
 * (2026-09-17).
 * ⚠⚠ ONE card per row, full width, name on one line. Two narrow cards a row
 * wrapped "Select object" and "Video" over several lines, and a row of two
 * cards of different heights reads as a broken grid (the same day's report).
 */
@Composable
fun NodePaletteContent(
    types: Map<String, NodeType>,
    onPick: (NodeType) -> Unit,
    height: androidx.compose.ui.unit.Dp = 520.dp,
    initialTab: Int = 0,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 20.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.palette_add_node), fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
        val tabs = paletteTabs(types)
        // ⭐ The same pills as the Models and Flows sub-tabs ([SwipeTabs]).
        SwipeTabs(
            labels = tabs.map { tabTitle(it.first) },
            modifier = Modifier.weight(1f),
            fillHeight = true,
            initialPage = initialTab,
        ) { page ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 10.dp, bottom = maxOf(20.dp, com.abrah.nightmare.ui.LocalSheetTail.current)),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (card in tabs[page].second) PaletteCard(card, onPick, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * ⭐⭐ The palette as three TABS of CARDS — Common, Generate, Inpaint. The
 * user's call, 2026-09-17, replacing six category sections (2026-09-16).
 *
 * ⚠ The tab is decided by [NodeType.category]: `generate` and `inpaint` are
 * their own tabs, and EVERYTHING else — prompt, image, crop, upscale, output,
 * and a plugin's pixel ops — is Common, the light family-agnostic nodes. A
 * plugin that declares `generate` lands beside the samplers with no special
 * case. ⚠ The category still gives the canvas its hue; only the palette folds.
 *
 * ⚠ A card is every type sharing a [NodeType.paletteGroup]; the SD samplers of
 * three families are one card with a chip each. Pure, so the grouping is
 * testable without a composable.
 *
 * ⚠ `hidden` types still RUN — they are the set §5.7 replaces, kept alive for
 * one build to compare against. They must not be offered.
 */
fun paletteTabs(
    types: Map<String, NodeType>,
    mature: Boolean = com.abrah.nightmare.Prefs.matureContent,
): List<Pair<String, List<List<NodeType>>>> {
    // ⭐ An adult model's node only with Show mature content on ([com.abrah.nightmare.ModelSpec.mature]).
    val shown = types.values.filterNot {
        it.hidden || (!mature && com.abrah.nightmare.npu.WanVideoNode.specOf(com.abrah.nightmare.Node("_", it.name))?.mature == true)
    }
    val byTab = shown.groupBy { tabFor(it.category) }
    return TAB_ORDER.filter { it in byTab }.map { tab ->
        tab to byTab.getValue(tab)
            .groupBy { it.paletteGroup }
            .values
            .map { group -> group.sortedBy { FAMILY_ORDER.indexOf(it.paletteVariant).let { i -> if (i < 0) 99 else i } } }
            // ⚠ The order a flow is BUILT in — source, edit, generate, output —
            // then by name, and a plugin's categories after ours. An unordered
            // map reshuffles the sheet between runs, and muscle memory is most
            // of what makes a node editor fast.
            .sortedWith(
                compareBy<List<NodeType>> { card ->
                    CATEGORY_ORDER.indexOf(card.first().category).let { if (it < 0) 99 else it }
                }.thenBy { it.first().paletteName.lowercase() }
            )
    }
}

private fun tabFor(category: String): String = when (category) {
    "generate", "inpaint" -> category
    else -> "common"
}

private val TAB_ORDER = listOf("common", "generate", "inpaint")
private val CATEGORY_ORDER = listOf("source", "edit", "generate", "inpaint", "output")
/**
 * ⚠⚠ Read off [com.abrah.nightmare.Family], never written out — the same
 * correction as `IMAGE_SAMPLER_TYPES` (`Graph.kt`) and found in the same pass.
 * It was `listOf("SD 1.5", "SDXL", "Anima")`, so when the two DiT families were
 * registered their chips matched nothing, sorted to 99 and took whatever order
 * the grouping map happened to hand back. The enum's declaration order IS the
 * family order (`docs/MODELS.md` §7), so a new family is now placed by being
 * declared rather than by being remembered here.
 */
private val FAMILY_ORDER = com.abrah.nightmare.Family.entries.map { it.label }

/**
 * ⚠ How far a chip's text sits below the chip's top edge — its 6.dp vertical
 * padding. Nudging the card's name down by this puts it on the first chip
 * line's baseline band, which is what a centred alignment used to do for free
 * before the chips could wrap onto a second line.
 */
private val CHIP_CENTRE = 6.dp

@Composable
private fun tabTitle(tab: String): String = when (tab) {
    "common" -> stringResource(R.string.palette_tab_common)
    "generate" -> stringResource(R.string.palette_tab_generate)
    "inpaint" -> stringResource(R.string.palette_tab_inpaint)
    else -> tab.replaceFirstChar { it.uppercase() }
}

@Composable
private fun paletteName(type: NodeType): String =
    paletteNameRes(type)?.let { stringResource(it) } ?: type.paletteName.replaceFirstChar { it.uppercase() }

/** ⚠ A built-in node missing here is English in every language (Remove background, 2026-12-26). */
internal fun paletteNameRes(type: NodeType): Int? =
    when (type.paletteName) {
        "Image" -> R.string.palette_node_image
        "Inpaint" -> R.string.palette_node_inpaint
        "Video" -> R.string.palette_node_video
        "Segment model" -> R.string.palette_node_segment_model
        "Face edit" -> R.string.palette_node_face_edit
        com.abrah.nightmare.segment.CutoutNode.paletteName -> R.string.flow_remove_bg_name
        "Animate portrait" -> R.string.palette_node_animate
        com.abrah.nightmare.three.ObjectNode.paletteName -> R.string.flow_image_to_3d_name
        "prompt" -> R.string.palette_node_prompt
        "output" -> R.string.palette_node_output
        "image" -> R.string.palette_node_image
        "vae_decode" -> R.string.palette_node_vae_decode
        "clip_encode" -> R.string.palette_node_clip_encode
        "vae_encode" -> R.string.palette_node_vae_encode
        "mask" -> R.string.palette_node_mask
        "mask_crop" -> R.string.palette_node_mask_crop
        "paste" -> R.string.palette_node_paste
        "latent_blend" -> R.string.palette_node_latent_blend
        "upscale" -> R.string.palette_node_upscale
        "first_frame" -> R.string.palette_node_first_frame
        else -> null
    }

@Composable
private fun paletteAbout(type: NodeType): String = paletteAboutRes(type)?.let { stringResource(it) } ?: type.about

internal fun paletteAboutRes(type: NodeType): Int? =
    when (type.about) {
        "paint an area of a photo and re-imagine only that" -> R.string.palette_about_inpaint
        "a prompt, or a prompt and a photo, into a picture" -> R.string.palette_about_image
        "a prompt, or a prompt and a photo, into a 2 second clip" -> R.string.palette_about_video
        "wire into Inpaint, then tap objects in its mask editor to select them" -> R.string.palette_about_segment_model
        com.abrah.nightmare.portrait.FaceEditNode.about -> R.string.palette_about_face_edit
        com.abrah.nightmare.portrait.AnimatePortraitNode.about -> R.string.palette_about_animate
        com.abrah.nightmare.segment.CutoutNode.about -> R.string.palette_about_cutout
        com.abrah.nightmare.three.ObjectNode.about -> R.string.palette_about_object
        else -> null
    }

// ⚠ For the wrapping chip row below — the same opt-in `RunLog`'s seed chips use.
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PaletteCard(card: List<NodeType>, onPick: (NodeType) -> Unit, modifier: Modifier) {
    val first = card.first()
    val shownName = paletteName(first)
    val shownAbout = paletteAbout(first)
    // ⭐ Tapping the card itself adds the SELECTED model's family when this card
    // offers it — the node a person most likely wants — else the first chip.
    val preferred = card.firstOrNull { it.paletteVariant == com.abrah.nightmare.SelectedModel.spec.family.label }
        ?: first
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onPick(preferred) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // ⚠ Name and chips on ONE row: the name never wraps, and a card is the
        // same shape whether it offers one family or three.
        // ⚠⚠ Aligned to the TOP, not centred, since the chips learned to wrap.
        // Centred, a two-line chip block pushed "Image" halfway down the card
        // with a gap above it, reading as a label for nothing. The dot and the
        // name are nudged down by [CHIP_CENTRE] instead, so they sit on the
        // FIRST chip line and the name still reads as a heading over the rest.
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The same hue the node will have on the canvas.
            Box(
                Modifier
                    .padding(top = CHIP_CENTRE + 5.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(CanvasColors.forCategory(first.category))
            )
            Text(
                shownName,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(top = CHIP_CENTRE),
            )
            if (card.size <= 1) Spacer(Modifier.weight(1f))
            if (card.size > 1) {
                // ⭐⭐ **They WRAP; they used to scroll sideways.** With a fifth
                // family registered (Z-Image, 2026-09-19) the Generate card's
                // chip strip ran off the edge: FLUX.2 was cut through the middle
                // and Z-Image was not on screen at all, behind a horizontal
                // scroll with no affordance saying so. A picker that hides two
                // of its five options is the "control that conceals its own
                // state" this app already refuses elsewhere (`Chooser`'s
                // chips-or-dropdown rule, `docs/UI.md` §8.6).
                // ⚠ [Modifier.weight] is what bounds it — a FlowRow with no
                // width to wrap inside behaves exactly like the Row it replaces.
                // ⚠ The card is one line taller only when it has to be, so a
                // one- or three-family card is the shape it always was.
                // ⚠ [androidx.compose.foundation.layout.FlowRow] fully qualified,
                // following `RunLog`'s seed chips — the one other place this app
                // wraps chips.
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (variant in card) {
                        Surface(
                            onClick = { onPick(variant) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                variant.paletteVariant ?: paletteName(variant),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
        if (shownAbout.isNotBlank()) {
            Text(
                shownAbout,
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        // ⚠ The qualified name, so two packs shipping a `Resize` are
        // distinguishable in the one place the user picks between them.
        if (first.name.contains(':')) {
            Text(
                first.name.substringBeforeLast(':'),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
