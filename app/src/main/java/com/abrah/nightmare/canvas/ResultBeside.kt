package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.Graph
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.ui.NoteTextStyle

/** ⭐ What a part of a node's page is, for [NodePagePolicy]; a part without one stands under the others. */
internal enum class PagePart { ICONS, RESULT, FRAME, LOOKS, SEED, PROMPT }

/** ⭐ What the Default view has for its output, in pixels: the page's height, and what stands over the output. Told while the page is measured. */
internal class PageRoom {
    var window by mutableIntStateOf(0)
    var above by mutableIntStateOf(0)
}

/** ⭐ One output's place in the upright two columns. [beside]: its picture at the left of its settings; else the page is one column. */
internal class ResultPlace(val room: PageRoom) {
    var beside by mutableStateOf(false)
}

/** ⭐ An output whose result has a known [size]: its [place], and the frame that stands there before the first Run. */
internal data class ResultSpot(val place: ResultPlace, val size: Pair<Int, Int>)

/** ⚠ Null everywhere but on an output upright in two columns. */
internal val LocalResultSpot = compositionLocalOf<ResultSpot?> { null }

/** ⭐ The height the Prompt box is to have at least, in pixels ([NodePagePolicy]): what its column has to spare. */
internal class PromptRoom {
    var want by mutableIntStateOf(0)
}

/** ⚠ Null everywhere but on the prompt of the left column upright. */
internal val LocalPromptRoom = compositionLocalOf<PromptRoom?> { null }

/** ⚠ The least a picture's frame is worth in the phone's own dp: under it the run's step, clock and log have no room in it. */
private val LEAST_FRAME = 120.dp

/** The settings beside a result: as wide as their longest English row with its (i) and switch, and never over half the page. */
private val SETTINGS_WIDTH = 240.dp

/** ⚠ All eight icons of [PictureActions], 32dp each and 2dp between them: their line is kept before there is a picture. */
private val ICONS_WIDTH = 270.dp
private val ICONS_HEIGHT = 32.dp

/** What stands under a result: the arrows of [LooksRow], and its size and seed. */
private val LOOKS_HEIGHT = 48.dp
private val SEED_HEIGHT = 36.dp

/** ⭐ A prompt box's most lines ([promptLines]) as a height, its padding and its label's half line with them. */
private const val PROMPT_LINES = 8

/**
 * ⭐ The size of what [node], an output, will show: what the node wired into it makes. ⚠ Null when that node has no size of its own (a
 * song, an upscaler): a wrong size in the frame is worse than none.
 */
internal fun resultSize(graph: Graph, node: Node, types: Map<String, NodeType>): Pair<Int, Int>? {
    val from = node.inputs["media"]?.node?.let { graph.byId[it] } ?: return null
    val type = types[from.type] ?: return null
    val full = from.copy(params = com.abrah.nightmare.applyDefaults(type.widgets, from))
    val (w, h) = type.framesTo(full) ?: ((full.params["width"]?.toIntOrNull() ?: 0) to (full.params["height"]?.toIntOrNull() ?: 0))
    if (w <= 0 || h <= 0) return null
    // ⚠ Neodragon states the frame it samples; its Upscale doubles that.
    if (type is com.abrah.nightmare.npu.VideoSampleNode && full.params["upscale"].equals("true", ignoreCase = true)) return w * 2 to h * 2
    com.abrah.nightmare.SdSampler.keptOf(full.type, full.params)?.let { f ->
        return com.abrah.nightmare.CropGeometry.photoPixels(f, w, h)?.let { it[2] to it[3] }
    }
    return w to h
}

/**
 * ⭐ The shape of the empty frame on [node]'s card, an output that shows nothing yet: [resultSize]'s, as in the Default view. ⚠ A repaint that is
 * pasted back gives the whole photo: that one's shape, and no frame before it is chosen.
 */
internal fun emptyShape(graph: Graph, node: Node, types: Map<String, NodeType>, previews: Map<String, Pair<String, Float>>): Float? {
    if (node.type != "core.output") return null
    val from = node.inputs["media"]?.node?.let { graph.byId[it] }
    if (from != null && from.type in com.abrah.nightmare.INPAINT_TYPES && from.params[com.abrah.nightmare.PasteNode.STITCH].equals("true", ignoreCase = true)) {
        return from.inputs["image"]?.node?.let { previews[it]?.second }
    }
    return resultSize(graph, node, types)?.let { (w, h) -> w.toFloat() / h }
}

/** ⭐ [NodePage]'s column. ⚠ Inline, as Column is: [NodeInspectorBody] must stay the method it was (`tools/verify_dex.sh`). */
@Composable
internal inline fun NodePage(modifier: Modifier, gap: Dp, content: @Composable () -> Unit) =
    Layout(content = content, modifier = modifier, measurePolicy = nodePagePolicy(gap))

@Composable
internal fun nodePagePolicy(gap: Dp): MeasurePolicy {
    val spot = LocalResultSpot.current
    val prompt = LocalPromptRoom.current
    val scale = com.abrah.nightmare.ui.zoomHere().scale
    val foot = com.abrah.nightmare.ui.nodeFoot()
    return remember(gap, spot?.place, prompt, scale, foot) { NodePagePolicy(gap, spot?.place, prompt, LEAST_FRAME / scale, foot) }
}

/**
 * ⭐⭐ A node's page, one part under the other with [gap] between them. Two things more, both only in the upright two columns:
 *
 * ⭐ An output with a [place] has its picture at the left and its settings at the right (Abraham, 2026-12-30), the icons at the end of its
 * title's line. The picture gets the height that is left on the screen, less the arrows and the seed that come under it, so the empty
 * frame, the run and the picture have one place and one size. With less than [least] left the page is the one column.
 *
 * ⭐ A page given a least height gives what is over to its [PagePart.PROMPT].
 */
internal class NodePagePolicy(
    private val gap: Dp, private val place: ResultPlace?, private val prompt: PromptRoom?, private val least: Dp, private val foot: Dp,
) : MeasurePolicy {
    internal companion object {
        /** ⚠ How often a page was measured, for the test that it comes to rest: heights are told from one part to another while measuring. */
        @androidx.annotation.VisibleForTesting var passes = 0
    }

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        passes++
        val space = gap.roundToPx()
        if (place != null) {
            val shown = measurables.firstOrNull { it.layoutId == PagePart.RESULT } ?: measurables.firstOrNull { it.layoutId == PagePart.FRAME }
            if (shown != null) besides(place, shown, measurables, constraints, space)?.let { return it }
            place.beside = false
        }
        return column(measurables.filter { it.layoutId != PagePart.FRAME }, constraints, space)
    }

    private fun MeasureScope.column(parts: List<Measurable>, constraints: Constraints, space: Int): MeasureResult {
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        if (parts.none { it.layoutId == PagePart.PROMPT }) return plain(parts, constraints, loose, space)
        val gaps = space * (parts.size - 1).coerceAtLeast(0)
        val stretched = parts.indexOfFirst { it.layoutId == PagePart.PROMPT }
        val placed = arrayOfNulls<Placeable>(parts.size)
        var used = 0
        for ((i, m) in parts.withIndex()) if (i != stretched) {
            placed[i] = m.measure(loose.offset(vertical = -used - space * i)).also { used += it.height }
        }
        run {
            val want = (constraints.minHeight - gaps - used).coerceAtLeast(0)
            // ⚠ The box itself is told by [prompt], past the row it stands in; a whole node in a column by the constraints.
            val most = if (prompt == null) loose.maxHeight
                else maxOf(want, (PROMPT_LINES * 24).sp.roundToPx() + 40.dp.roundToPx())
            prompt?.want = want
            placed[stretched] = parts[stretched].measure(loose.copy(minHeight = want, maxHeight = most))
        }
        val height = placed.sumOf { it!!.height } + gaps
        return layout(constraints.constrainWidth(placed.maxOfOrNull { it!!.width } ?: 0), constraints.constrainHeight(height)) {
            var y = 0
            placed.forEach { it!!.placeRelative(0, y); y += it.height + space }
        }
    }

    /** ⚠ As Column does it to the pixel, on a page that ends before its parts do too: there the last gaps are cut short. */
    private fun MeasureScope.plain(parts: List<Measurable>, constraints: Constraints, loose: Constraints, space: Int): MeasureResult {
        var used = 0
        var after = 0
        val placed = parts.map { m ->
            val p = m.measure(if (loose.hasBoundedHeight) loose.copy(maxHeight = (loose.maxHeight - used).coerceAtLeast(0)) else loose)
            after = if (loose.hasBoundedHeight) minOf(space, (loose.maxHeight - used - p.height).coerceAtLeast(0)) else space
            used += p.height + after
            p
        }
        val height = constraints.constrainHeight((used - after).coerceAtLeast(0))
        return layout(constraints.constrainWidth(placed.maxOfOrNull { it.width } ?: 0), height) {
            var y = 0
            placed.forEach { p ->
                val at = minOf(y, height - p.height)
                p.placeRelative(0, at)
                y = at + p.height + minOf(space, height - at - p.height)
            }
        }
    }

    /** Null when too little height is left for it. */
    private fun MeasureScope.besides(place: ResultPlace, shown: Measurable, parts: List<Measurable>, constraints: Constraints, space: Int): MeasureResult? {
        fun part(p: PagePart) = parts.firstOrNull { it.layoutId == p }
        val wide = constraints.maxWidth
        val name = parts.first()
        val rest = parts.drop(1).filter { it.layoutId !is PagePart }
        val iconsWide = ICONS_WIDTH.roundToPx()
        val oneLine = name.maxIntrinsicWidth(Constraints.Infinity) + space + iconsWide <= wide
        val nameWide = if (oneLine) wide - iconsWide - space else wide
        val iconsHigh = ICONS_HEIGHT.roundToPx()
        fun headOf(nameHigh: Int) = if (oneLine) maxOf(nameHigh, iconsHigh) else nameHigh + space + iconsHigh
        // ⚠⚠ Nothing is measured before this is decided: a part measured here and again in [column] is a crash.
        val under = space + LOOKS_HEIGHT.roundToPx() + space + SEED_HEIGHT.roundToPx()
        val high = place.room.window - place.room.above - foot.roundToPx() - headOf(name.maxIntrinsicHeight(nameWide)) - space - under
        if (high < least.roundToPx()) return null

        place.beside = true
        val title = name.measure(Constraints(maxWidth = nameWide))
        val head = headOf(title.height)
        val top = head + space
        val settingsWide = minOf((SETTINGS_WIDTH * fontScale).roundToPx(), wide / 2)
        val slot = wide - settingsWide
        val picture = shown.measure(Constraints(slot, slot, 0, high))
        val icons = part(PagePart.ICONS)?.measure(Constraints(maxWidth = wide))
        val looks = part(PagePart.LOOKS)?.measure(Constraints(maxWidth = slot - SIDE_ROOM.roundToPx()))
        val seed = part(PagePart.SEED)?.measure(Constraints(maxWidth = wide))
        val settings = rest.map { it.measure(Constraints(maxWidth = settingsWide)) }

        val settingsEnd = top + settings.sumOf { it.height } + space * (settings.size - 1).coerceAtLeast(0)
        val looksAt = top + picture.height + space
        var seedAt = if (looks == null) looksAt else looksAt + looks.height + space
        // ⚠ Too long for the picture's side it goes under the settings, never over them.
        if (seed != null && seed.width > slot) seedAt = maxOf(seedAt, settingsEnd + space)
        val end = maxOf(settingsEnd, if (seed != null) seedAt + seed.height else if (looks != null) looksAt + looks.height else top + picture.height)
        return layout(wide, constraints.constrainHeight(end)) {
            title.placeRelative(0, if (oneLine) (head - title.height) / 2 else 0)
            icons?.placeRelative(if (oneLine) wide - icons.width else 0, if (oneLine) (head - icons.height) / 2 else title.height + space)
            picture.placeRelative(0, top)
            looks?.placeRelative(0, looksAt)
            seed?.placeRelative(0, seedAt)
            var y = top
            settings.forEach { it.placeRelative(slot, y); y += it.height + space }
        }
    }
}

/** ⭐ The height given to what is measured here, told before it is: the parts inside ask for it in the same pass. */
internal fun Modifier.tellRoom(tell: (Int) -> Unit): Modifier = layout { m, c ->
    if (c.hasBoundedHeight) tell(c.maxHeight)
    val p = m.measure(c)
    layout(p.width, p.height) { p.place(0, 0) }
}

/** ⭐ No higher than [cap], but beside its settings a result has the height it is given. */
internal fun Modifier.resultCap(place: ResultPlace?, cap: Dp): Modifier =
    if (place == null) heightIn(max = cap) else layout { m, c ->
        val p = m.measure(if (place.beside) c else c.copy(maxHeight = minOf(c.maxHeight, cap.roundToPx()).coerceAtLeast(c.minHeight)))
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    }

/** ⭐ [SIDE_ROOM] for the slider at rest: at both sides, so the picture is in the middle; beside its settings at their side only. */
internal fun Modifier.resultSides(place: ResultPlace?, both: Boolean = true): Modifier =
    if (place == null) { if (both) padding(horizontal = SIDE_ROOM) else this } else layout { m, c ->
        val end = if (both || place.beside) SIDE_ROOM.roundToPx() else 0
        val start = if (place.beside) 0 else end
        val p = m.measure(c.offset(horizontal = -start - end))
        layout(c.constrainWidth(p.width + start + end), p.height) { p.placeRelative(start, 0) }
    }

/** ⭐ Where the picture will be, before the first Run: its shape and its size, and nothing to press. */
@Composable
internal fun EmptyFrame(spot: ResultSpot) {
    val shape = RoundedCornerShape(12.dp)
    val (w, h) = spot.size
    Box(Modifier.layoutId(PagePart.FRAME).fillMaxWidth().resultSides(spot.place), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier.testTag("empty-frame").aspectRatio(w.toFloat() / h, matchHeightConstraintsFirst = true).clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainer).border(1.dp, MaterialTheme.colorScheme.outline, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$w x $h", Modifier.padding(4.dp).wholeInside(), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/**
 * ⭐ A short text whole inside its box at any shape ("512 x" was all of 512 x 2048 in a narrow one): lines broken between its words first,
 * and smaller letters only where that is not enough. In a low box one line in smaller letters is larger than two in still smaller ones.
 */
private fun Modifier.wholeInside(): Modifier = layout { m, c ->
    fun fit(wide: Int, high: Int) = minOf(1f, c.maxWidth.toFloat() / wide.coerceAtLeast(1), c.maxHeight.toFloat() / high.coerceAtLeast(1))
    val line = m.maxIntrinsicWidth(Constraints.Infinity)
    val broken = maxOf(m.minIntrinsicWidth(Constraints.Infinity), minOf(line, c.maxWidth))
    val p = m.measure(Constraints(maxWidth = if (fit(line, m.minIntrinsicHeight(line)) >= fit(broken, m.minIntrinsicHeight(broken))) line else broken))
    val fit = fit(p.width, p.height)
    val w = c.constrainWidth(p.width)
    val h = c.constrainHeight(p.height)
    layout(w, h) { p.placeWithLayer((w - p.width) / 2, (h - p.height) / 2) { scaleX = fit; scaleY = fit } }
}

/** ⭐ A prompt box's most lines; as many as its column has room for where it is stretched ([PromptRoom]). */
@Composable
internal fun promptLines(name: String): Int = if (name == "prompt" && LocalPromptRoom.current != null) Int.MAX_VALUE else PROMPT_LINES

/** ⭐ The Prompt's row, for [NodePagePolicy]. */
@Composable
internal fun promptPart(name: String): Modifier = if (name == "prompt" && LocalPromptRoom.current != null) Modifier.layoutId(PagePart.PROMPT) else Modifier

/** ⭐ The Prompt box at least as high as its column has to spare. */
@Composable
internal fun promptHeight(name: String): Modifier {
    val room = LocalPromptRoom.current.takeIf { name == "prompt" } ?: return Modifier
    return Modifier.layout { m, c ->
        val p = m.measure(c.copy(minHeight = room.want.coerceIn(c.minHeight, c.maxHeight)))
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    }
}
