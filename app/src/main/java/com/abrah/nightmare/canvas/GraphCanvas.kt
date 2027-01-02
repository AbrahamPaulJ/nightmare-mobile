package com.abrah.nightmare.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Outcome

/**
 * The node canvas: custom-drawn, because M3 has no opinion about port hit-boxes
 * or edge routing (docs/UI.md §1).
 *
 * ⚠ This file DRAWS and nothing else. Where things are, what a tap hits and
 * whether a wire is legal all live in `CanvasModel.kt`, which has no Compose
 * types in it and is tested on the JVM. Mixing the two would put the arithmetic
 * that actually breaks behind a screenshot.
 */

/**
 * ⭐⭐ The floor the LABEL FONT stops shrinking at — not a floor below which
 * labels vanish, which is what this used to be.
 *
 * ⚠⚠ Dropping the text at 0.45x was defended as "the graph is still navigable
 * by colour and shape", and on a phone it is not: zoom out far enough to see a
 * six-node workflow at once and every node becomes an anonymous grey box, so the
 * one view that shows the whole graph is the one view that cannot say which node
 * is which. Reported from the phone, 2026-09-09.
 *
 * ⇒ Below this the NODE keeps shrinking with the zoom and the TEXT does not.
 * The cost is that a label no longer scales with the box it sits in, which is
 * why every label below is measured against the room it actually has and
 * ellipsised into it, or dropped on its own when there is none.
 */
internal const val LABEL_MIN_ZOOM = 0.5f

/** A port's name, at zoom 1. */
private const val PORT_FONT_SP = 10f

/** ⚠ Two names in one row are cut rather than smaller than this. */
private const val PORT_MIN_SP = 3.5f

/** What the canvas knows about a node's last run, so it can say so on the node. */
data class NodeStatus(
    val outcome: Outcome? = null,
    /** step to total while this node is rendering, null otherwise. */
    val progress: Pair<Int, Int>? = null,
    val detail: String? = null,
)

/**
 * ⚠ Node CATEGORY is the only thing that earns a hue (docs/UI.md §1). Spending
 * colour anywhere else here would make the one signal that matters compete with
 * decoration.
 */
object CanvasColors {
    /**
     * ⭐⭐ The LIGHT canvas — white, the user's call 2026-09-26 (`ui/Theme.kt`).
     * Set by `NightmareTheme`. ⚠ Compose state, so the draw lambdas that read
     * these colours redraw when it flips. Every colour below is a (dark, light)
     * pair; the hues stay the same and only their lightness moves, so a node's
     * category reads the same in both.
     */
    var light by androidx.compose.runtime.mutableStateOf(false)

    /** ⭐ The Black theme ([com.abrah.nightmare.Prefs.Theme.BLACK]): the canvas behind the nodes is true black. */
    var black by androidx.compose.runtime.mutableStateOf(false)

    private fun pick(dark: Long, light: Long) = Color(if (this.light) light else dark)

    val background get() = if (black && !light) Color.Black else pick(0xFF0B0B10, 0xFFFFFFFF)
    val grid get() = pick(0xFF16161F, 0xFFE8E8EE)
    val nodeBody get() = pick(0xFF1A1A24, 0xFFF6F6F9)
    val nodeStroke get() = pick(0xFF2A2A38, 0xFFD3D3DD)
    /**
     * ⭐ The selection hue and a selected node's raised body, in the accent the theme picked (`NightmareTheme`,
     * `ui/Accents.kt`), already for this light or dark. Violet's are the original (dark, light) pairs.
     */
    var selection by androidx.compose.runtime.mutableStateOf(Color(0xFF9B6BFF) to Color(0xFF26263A))

    val selectedStroke get() = selection.first

    /**
     * ⭐ A selected node is drawn RAISED, and these are the two halves of it: a
     * lighter surface (the dark-theme convention for a thing nearer the viewer)
     * and a halo in the selection hue.
     *
     * ⚠ Not a violation of "category is the only thing that earns a hue" — the
     * halo is the SAME purple as the selection stroke it surrounds, so the
     * canvas still spends exactly one colour on state and one on category.
     */
    val selectedBody get() = selection.second
    val selectedGlow get() = selection.first

    /** ⚠ Under a raised node. Only ever drawn against [background]; a grey on white. */
    val shadow get() = pick(0xFF000000, 0xFF9A9AAA)
    val title get() = pick(0xFFEDEDF2, 0xFF16161D)
    val label get() = pick(0xFF9A9AA8, 0xFF5E5E6E)
    val edge get() = pick(0xFF4A4A5C, 0xFFB4B4C2)
    val edgeLive get() = selection.first
    val ran get() = pick(0xFF6BFF9B, 0xFF1C9E55)
    val cached get() = pick(0xFF6BA8FF, 0xFF2F74D6)
    val failed get() = pick(0xFFFF6B6B, 0xFFD93838)

    /** Deterministic per category, so a shared screenshot means the same thing everywhere. */
    fun forCategory(category: String?): Color = when (category) {
        // ⭐ The four of docs/ARCHITECTURE.md §5.7, in the order a flow runs.
        "source" -> pick(0xFF7BFFB0, 0xFF1FAF66)
        "generate" -> pick(0xFFB07BFF, 0xFF8A4DFF)
        // ⚠ Its own hue since inpaint became its own palette section (2026-09-16).
        "inpaint" -> pick(0xFFFF9B7B, 0xFFEE6A3E)
        "edit" -> pick(0xFFFFD37B, 0xFFD99A12)
        "output" -> pick(0xFF7BC7FF, 0xFF2893E0)
        // ⚠ The old categories, still worn by the video nodes and by plugin types.
        "sampling" -> pick(0xFFB07BFF, 0xFF8A4DFF)
        "latent" -> pick(0xFF7BC7FF, 0xFF2893E0)
        "image" -> pick(0xFF7BFFB0, 0xFF1FAF66)
        "mask" -> pick(0xFFFFD37B, 0xFFD99A12)
        "video" -> pick(0xFFFF7BD4, 0xFFDB45AE)
        else -> pick(0xFF8A8A9A, 0xFF7A7A8A)
    }

    fun forType(portType: String): Color = when (portType) {
        "LATENT" -> pick(0xFF7BC7FF, 0xFF2893E0)
        "IMAGE" -> pick(0xFF7BFFB0, 0xFF1FAF66)
        "COND" -> pick(0xFFFFB07B, 0xFFEB7F2F)
        // ⭐ Text, not a conditioning — and a colour of its own, because a
        // PROMPT wire and a COND wire accept different things (§5.7).
        "PROMPT" -> pick(0xFFFFB07B, 0xFFEB7F2F)
        // ⚠ The one port that takes either a picture or a clip, so it may not
        // look like only one of them.
        "MEDIA" -> pick(0xFFCFCFE0, 0xFF8C8CA0)
        // ⭐ The segmenter capability — the inpaint hue, since that is all it feeds.
        "SEGMENTER" -> pick(0xFFFF9B7B, 0xFFEE6A3E)
        // ⚠ A pink of its own rather than IMAGE's green: a VIDEO port does not
        // accept an image wire and the canvas refuses the drop, so two ports
        // that mean different things must not look alike.
        "VIDEO" -> pick(0xFFFF7BD4, 0xFFDB45AE)
        "OBJECT" -> pick(0xFFFFE07B, 0xFFB98A00)
        // ⚠⚠ The video path's own conditioning and latent. They are NOT
        // `COND`/`LATENT` — those live in the backend process — so they must
        // not look like them either: a port that refuses a wire while looking
        // identical to one that accepts it reads as a bug.
        // ⚠ Kin to their SD counterparts (a warmer orange, a deeper blue) so
        // the family is legible without the two being confusable.
        "VIDEO_COND" -> pick(0xFFFF9E5C, 0xFFE0701F)
        "FRAME_COND" -> pick(0xFFFFC98A, 0xFFE09A3A)
        "VIDEO_LATENT" -> pick(0xFF5C9EFF, 0xFF2F6FE0)
        else -> pick(0xFF8A8A9A, 0xFF7A7A8A)
    }
}

/**
 * A wire being dragged, before it lands.
 *
 * ⚠ Carries [error] so the canvas can show WHY a drop will be refused while the
 * finger is still down. Refusing silently on release is the worst outcome: the
 * user has already committed the gesture.
 */
data class PendingWire(val from: PortRef, val to: Pt, val error: String? = null)

@Composable
fun GraphCanvas(
    workflow: Workflow,
    types: Map<String, NodeType>,
    viewport: Viewport,
    modifier: Modifier = Modifier,
    /** The selected nodes. ⚠ A set: a long press starts a multi-selection. */
    selected: Set<String> = emptySet(),
    /** The wire the user picked, and whether its confirm is showing. */
    wire: WireRef? = null,
    wireConfirming: Boolean = false,
    status: Map<String, NodeStatus> = emptyMap(),
    pending: PendingWire? = null,
    /**
     * node id -> (image id, aspect). ⚠ Must be the SAME map the state uses for
     * hit-testing, or a node is drawn one height and tapped at another.
     */
    previews: Map<String, Pair<String, Float>> = emptyMap(),
    /** ⭐ What a before/after node RECEIVED. See [CanvasState.beforePreviews]. */
    beforePreviews: Map<String, Pair<String, Float>> = emptyMap(),
    /** ⭐ What each Swap node's ControlNet sees. See [CanvasState.controlHints]. */
    controlHints: Map<String, Pair<String, Float>> = emptyMap(),
    /** ⭐ See [CanvasState.held]. ⚠ The state's own, like the pictures: a card is tapped where it is drawn. */
    held: Map<String, HeldCard> = emptyMap(),
    /** Resolves an image id to pixels. Null while the bitmap is not resident. */
    imageFor: (String) -> ImageBitmap? = { null },
    /**
     * ⭐⭐ The frame a node holding a CLIP should draw right now, by node id.
     *
     * ⚠⚠ It takes the node id, not an image id, because the answer changes
     * with time and an id cannot: a looping thumbnail is the same node showing
     * a different picture twelve times a second. The caller owns the clock.
     *
     * ⚠ Reading an animated [androidx.compose.runtime.State] inside this
     * lambda is what redraws the canvas — a draw scope records its state reads
     * and invalidates on change, so no explicit invalidation is needed here.
     *
     * ⚠ Null for every ordinary node, which then draws its [imageFor] picture
     * exactly as before.
     */
    clipFrameFor: (String) -> ImageBitmap? = { null },
    /** ⭐ The frame of what a node READS, looping in its hint slot: Motion transfer's driving window ([DrivingLoops]). */
    controlClipFor: (String) -> ImageBitmap? = { null },

) {
    // ⚠⚠ Sized to the graph: `drawNode` measures ~8 texts a node (title, captions, tags, status, ports), each up to three times ([wholeText]), and
    // the default cache of 8 thrashed on any graph past one node, re-laying-out every paragraph each pan frame.
    // Rounded up to 64 so adding a node does not throw the cache away.
    val measurer = rememberTextMeasurer(cacheSize = ((16 + 24 * workflow.graph.nodes.size + 63) / 64) * 64)
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(modifier.background(CanvasColors.background)) {
        Canvas(Modifier.fillMaxSize()) {
            // ⚠ Geometry in device pixels, fonts in sp. See Viewport.forDevice.
            val vp = viewport.forDevice(density)
            drawGrid(vp)
            val boxes = layout(workflow, types, previews, beforePreviews, controlHints, held = held) { com.abrah.nightmare.PromptPrefix.get(context, it) }
            val byId = boxes.associateBy { it.id }

            // Edges first, so a node always sits on top of its own wires.
            for (box in boxes) {
                box.node.inputs.forEach { (portName, src) ->
                    val up = byId[src.node] ?: return@forEach
                    val portIndex = box.inputs.indexOfFirst { it.name == portName }
                    if (portIndex < 0) return@forEach
                    // ⚠ The wire's OWN output port. A bare source (no port named)
                    // is the sole-output case and draws from dot 0; an unknown
                    // name also falls back to 0 rather than dropping the wire,
                    // because a graph the executor will refuse by name must still
                    // be VISIBLE -- an edge that silently vanished would leave the
                    // user looking at two unconnected nodes and no explanation.
                    val outIndex = src.port
                        ?.let { p -> up.outputs.indexOfFirst { it.name == p } }
                        ?.takeIf { it >= 0 } ?: 0
                    // ⚠ A picked wire is drawn hot, so the controls that appear
                    // over it are visibly attached to something.
                    val picked = wire?.toNode == box.id && wire.toPort == portName
                    drawEdge(
                        vp.toScreen(up.outputPort(outIndex)),
                        vp.toScreen(box.inputPort(portIndex)),
                        if (picked) CanvasColors.edgeLive else CanvasColors.edge,
                        vp.scale * (if (picked) 1.6f else 1f),
                    )
                }
            }

            pending?.let { p ->
                drawEdge(
                    vp.toScreen(p.from.at),
                    vp.toScreen(p.to),
                    if (p.error == null) CanvasColors.edgeLive else CanvasColors.failed,
                    vp.scale,
                )
            }

            // ⚠ Selected nodes LAST, so a raised node is not overpainted by the
            // flat one beside it. `sortedBy` is stable, so everything else keeps
            // the graph's own order. A halo half-covered by its neighbour is
            // exactly how a "pop out" stops reading as one.
            for (box in boxes.sortedBy { if (it.id in selected) 1 else 0 }) {
                drawNode(box, vp, viewport.scale, measurer, box.id in selected,
                    status[box.id], imageFor, clipFrameFor, types, context, controlClipFor)
            }

            // ⭐⭐ The picked wire's controls, LAST, so they sit over every node
            // -- they are transient and they are what the finger is aiming at.
            wire?.let { w ->
                val ends = wires(boxes).firstOrNull { it.first.id == w.id }?.second
                if (ends != null) {
                    val mid = vp.toScreen(wireMidpoint(ends.first, ends.second))
                    if (wireConfirming) {
                        // ⚠⚠ The tick takes the delete mark's EXACT place, which
                        // is what makes a double tap on the middle of a wire
                        // delete it. The cancel is offset, so the destructive tap
                        // repeats and the safe one is a deliberate move.
                        drawWireButton(mid, CanvasColors.ran, vp.scale, Glyph.TICK)
                        // ⚠ Floored in device pixels via THIS scope's density,
                        // same reasoning as `drawWireButton`'s own radius floor
                        // — see `Sizes.WIRE_BUTTON_MIN_GAP_DP`.
                        val gap = maxOf(Sizes.WIRE_BUTTON_GAP * vp.scale, Sizes.WIRE_BUTTON_MIN_GAP_DP * density)
                        drawWireButton(
                            Pt(mid.x + gap, mid.y),
                            CanvasColors.label, vp.scale, Glyph.CROSS,
                        )
                    } else {
                        drawWireButton(mid, CanvasColors.failed, vp.scale, Glyph.BIN)
                    }
                }
            }
        }
    }
}

/**
 * ⭐ One picture drawn inside a node's body, at [top] (world units) — shared by
 * [NodeBox.preview] and [NodeBox.beforePreview] so the two draw identically
 * and cannot drift apart. Extracted 2026-09-18 when the before/after preview
 * was added ([NodeBox.beforePreview]).
 */
private fun DrawScope.drawPreviewImage(
    box: NodeBox,
    p: NodeBox.Preview,
    top: Float,
    tl: Pt,
    w: Float,
    viewport: Viewport,
    imageFor: (String) -> ImageBitmap?,
    clipFrameFor: (String) -> ImageBitmap?,
) {
    // ⭐ A clip's current frame wins over its poster. ⚠ The poster is still
    // the fallback, so a node whose loop has been evicted (or whose process
    // restarted) shows the still rather than the empty placeholder.
    val bmp = clipFrameFor(box.id) ?: imageFor(p.imageId)
    val pad = Sizes.BODY_PADDING * viewport.scale
    val screenTop = viewport.toScreen(Pt(box.topLeft.x, top))
    val pw = p.width?.let { it * viewport.scale } ?: (w - 2 * pad)
    val ph = p.height * viewport.scale
    val left = tl.x + pad + p.left * viewport.scale
    val r = androidx.compose.ui.geometry.CornerRadius(6f * viewport.scale, 6f * viewport.scale)
    if (bmp == null) {
        // ⚠ A placeholder rather than nothing: a node laid out with room for
        // a picture and no picture in it reads as a broken render, when in
        // fact the graph has simply not been run yet.
        drawRoundRect(
            color = CanvasColors.nodeStroke,
            topLeft = Offset(left, screenTop.y),
            size = Size(pw, ph),
            cornerRadius = r,
        )
        // ⭐ The empty half of two characters: a +, as its tile has in the Default view.
        if (p.pickFor != null) {
            val c = Offset(left + pw / 2f, screenTop.y + ph / 2f)
            val k = minOf(pw, ph) * 0.12f
            val stroke = 2f * viewport.scale
            drawLine(CanvasColors.label, Offset(c.x - k, c.y), Offset(c.x + k, c.y), stroke)
            drawLine(CanvasColors.label, Offset(c.x, c.y - k), Offset(c.x, c.y + k), stroke)
        }
    } else {
        clipPath(androidx.compose.ui.graphics.Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    Rect(left, screenTop.y, left + pw, screenTop.y + ph), r,
                )
            )
        }) {
            drawImage(
                image = bmp,
                srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                srcSize = androidx.compose.ui.unit.IntSize(bmp.width, bmp.height),
                dstOffset = androidx.compose.ui.unit.IntOffset(
                    left.toInt(), screenTop.y.toInt(),
                ),
                dstSize = androidx.compose.ui.unit.IntSize(pw.toInt(), ph.toInt()),
            )
        }
    }
}

/**
 * ⚠ Drawn in SCREEN space with the world positions transformed, rather than by
 * scaling the whole canvas. A `scale()` would multiply stroke widths and text
 * with everything else, so a zoomed-out graph would have hairline borders and
 * unreadable labels — the two things that must stay constant.
 */
private fun DrawScope.drawNode(
    box: NodeBox,
    /** Device-pixel viewport: geometry only. */
    viewport: Viewport,
    /** The LOGICAL zoom, for font sizes — `sp` applies density itself. */
    zoom: Float,
    measurer: TextMeasurer,
    selected: Boolean,
    status: NodeStatus?,
    imageFor: (String) -> ImageBitmap?,
    clipFrameFor: (String) -> ImageBitmap? = { null },
    /** ⚠ For [com.abrah.nightmare.nodeNameOf] — a plugin's type is in here and not in `NODE_TYPES`. */
    types: Map<String, NodeType>,
    context: android.content.Context,
    controlClipFor: (String) -> ImageBitmap? = { null },
) {
    val tl = viewport.toScreen(box.topLeft)
    val w = box.width * viewport.scale
    val h = box.height * viewport.scale
    val corner = Sizes.CORNER * viewport.scale

    // ⭐⭐ A selected node POPS OUT of the canvas: a shadow cast below it, a halo
    // around it, and a lighter body under everything that follows.
    //
    // ⚠⚠ This is the whole signal that multi-select is ON, so it has to survive
    // being glanced at. A 3px stroke did not: the stroke says "this node", the
    // lift says "the canvas is in a mode", and only the second one is legible
    // from arm's length on a graph zoomed out to 0.55x.
    //
    // ⚠ Every pixel of it is spent OUTSIDE the body, never on making the body
    // bigger — `Sizes.SELECT_LIFT` says why.
    if (selected) {
        val lift = Sizes.SELECT_LIFT * viewport.scale
        drawRoundRect(
            color = CanvasColors.shadow.copy(alpha = 0.55f),
            topLeft = Offset(tl.x + lift * 0.35f, tl.y + lift),
            size = Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
        )
        // Two rings rather than one: a single hard outline reads as a second
        // border, two of falling alpha read as a glow.
        for ((grow, alpha) in listOf(lift to 0.10f, lift * 0.5f to 0.22f)) {
            drawRoundRect(
                color = CanvasColors.selectedGlow.copy(alpha = alpha),
                topLeft = Offset(tl.x - grow, tl.y - grow),
                size = Size(w + 2 * grow, h + 2 * grow),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                    corner + grow, corner + grow,
                ),
            )
        }
    }

    drawRoundRect(
        color = if (selected) CanvasColors.selectedBody else CanvasColors.nodeBody,
        topLeft = Offset(tl.x, tl.y),
        size = Size(w, h),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
    )

    // The category stripe: the one place colour is spent.
    val headerH = Sizes.HEADER_HEIGHT * viewport.scale
    clipRect(Rect(tl.x, tl.y, tl.x + w, tl.y + headerH)) {
        drawRoundRect(
            color = CanvasColors.forCategory(box.type?.category).copy(alpha = 0.22f),
            topLeft = Offset(tl.x, tl.y),
            size = Size(w, headerH * 2),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
        )
    }

    // ⭐ The picture the node is showing, drawn INSIDE its body at the image's
    // own aspect ratio (the box was laid out to fit it, so no stretch).
    //
    // ⭐⭐ [box.beforePreview] draws the SAME way, directly above — what the
    // node RECEIVED, where [box.preview] is what it MADE. Only a before/after
    // node (`image.upscale` today) ever has one; every other node draws
    // exactly as it did before this existed.
    // ⭐ The REFERENCE, topmost: what the node READS, above what it received
    // and what it made. Same function as the other two, so the three cannot
    // drift apart in how they clip or scale.
    box.refPreview?.let { p ->
        drawPreviewImage(box, p, box.refPreviewTop, tl, w, viewport, imageFor, controlClipFor)
    }
    box.refSecond?.let { p ->
        drawPreviewImage(box, p, box.refPreviewTop, tl, w, viewport, imageFor, controlClipFor)
    }
    box.beforePreview?.let { p ->
        drawPreviewImage(box, p, box.beforePreviewTop, tl, w, viewport, imageFor, clipFrameFor)
    }
    box.preview?.let { p ->
        drawPreviewImage(box, p, box.previewTop, tl, w, viewport, imageFor, clipFrameFor)
    }

    // ⚠ The resize corner, drawn so the handle is discoverable. Without a mark
    // the only way to learn a node can be resized is to be told.
    val grip = 5f * viewport.scale
    if (zoom >= CANVAS_FAR_ZOOM) for (i in 1..2) {
        drawCircle(
            color = CanvasColors.label,
            radius = grip * 0.35f,
            center = Offset(tl.x + w - i * grip * 1.6f, tl.y + h - grip * 1.6f),
        )
    }

    drawRoundRect(
        color = when {
            selected -> CanvasColors.selectedStroke
            status?.outcome == Outcome.FAILED -> CanvasColors.failed
            else -> CanvasColors.nodeStroke
        },
        topLeft = Offset(tl.x, tl.y),
        size = Size(w, h),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
        style = Stroke(width = if (selected) 3f else 1.5f),
    )

    // ⚠⚠ Text scales with the viewport DOWN TO A FLOOR, and both halves of
    // that were bought the hard way. The first version clamped at 0.8x, so a
    // node drawn at 0.55x carried 0.8x text and every label overflowed its box.
    // The second dropped labels below 0.45x entirely, which turned the
    // zoomed-out view -- the only one that shows a whole workflow -- into a
    // field of unlabelled rectangles.
    //
    // ⇒ [LABEL_MIN_ZOOM] is the floor, and the overflow it would otherwise
    // cause is handled where it happens instead: every label is measured against
    // the room it has, ellipsised into it, and dropped only when there is none.
    val textZoom = maxOf(zoom, LABEL_MIN_ZOOM)
    if (zoom < CANVAS_FAR_ZOOM) {
        farTitle(box, viewport.scale, measurer, types, context)?.let {
            drawText(it, topLeft = Offset(tl.x + (w - it.size.width) / 2f, tl.y + (h - it.size.height) / 2f))
        }
        status?.let { drawStatus(it, tl, w, h, viewport.scale) }
        return
    }
    val inset = 12f * viewport.scale
    val header = headerTexts(box, viewport.scale, textZoom, measurer, types, context)
    drawText(header.title, topLeft = Offset(tl.x + inset, tl.y + header.top))
    header.subtitle?.let { drawText(it, topLeft = Offset(tl.x + inset, tl.y + header.top + header.title.size.height)) }

    // ⭐⭐ The node's own text, drawn in its body — each field in its own BOX
    // with its caption, mirroring the inspector's text fields.
    //
    // ⚠⚠ Both captions always, even for an empty value. Drawing only what was
    // typed made an empty negative vanish, so a node with one prompt filled in
    // looked like a node that HAS one field. Reported from the phone
    // 2026-09-11.
    //
    // ⚠ Display only -- never hit-tested. That is what makes this cheap where
    // the batch thumbnail strip is not (`docs/ROADMAP.md`): a tappable body
    // needs hit-testing against the same viewport transform the pan/zoom uses,
    // and text needs none of it.
    val ports = portTexts(measurer, box, viewport.scale, textZoom)
    box.prose?.let { prose ->
        val bodyW = (w - 2 * Sizes.BODY_PADDING * viewport.scale)
            .toInt().coerceAtLeast(1)
        val boxPad = Sizes.PROSE_BOX_PAD * viewport.scale
        // ⭐ Where what is drawn above a field ends: the ports' names, then the field before it.
        var above = ports.end
        for ((i, pair) in prose.fields.withIndex()) {
            val (field, value) = pair
            // ⚠ Grey too when the field is LOCKED — a value you cannot
            // change (`mask.segment_model`'s one model) reads as a fact.
            val ink = if (value.isBlank() || box.type?.widgets?.firstOrNull { it.name == field }?.locked != null)
                CanvasColors.label else CanvasColors.title
            // ⚠ The inspector's label for the same field (`knobLabel`).
            val drawn = proseField(measurer, box, i, field.knobLabel(context), ink, viewport.scale, textZoom, bodyW, above)
            above = drawn.top + drawn.height
            val top = tl.y + drawn.top
            drawText(drawn.caption, topLeft = Offset(tl.x + inset, top - drawn.caption.size.height))
            // ⭐ The token count, right-aligned on the caption row — where
            // `local-dream` puts it beside the field's label.
            drawn.count?.let { drawText(it, topLeft = Offset(tl.x + inset + bodyW - it.size.width, top - it.size.height)) }
            drawRoundRect(
                color = CanvasColors.label.copy(alpha = 0.30f),
                topLeft = Offset(tl.x + inset, top),
                size = Size(bodyW.toFloat(), drawn.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                    6f * viewport.scale, 6f * viewport.scale,
                ),
                style = Stroke(width = 1f * viewport.scale),
            )
            drawText(drawn.body, topLeft = Offset(tl.x + inset + boxPad, top + boxPad))
        }
    }

    box.inputs.forEachIndexed { i, port ->
        val at = viewport.toScreen(box.inputPort(i))
        drawPort(at, port.type, viewport.scale)
        ports.inputs[i]?.let { drawText(it, topLeft = Offset(at.x + PORT_INSET * viewport.scale, at.y - it.size.height / 2f)) }
    }
    box.outputs.forEachIndexed { i, port ->
        val at = viewport.toScreen(box.outputPort(i))
        drawPort(at, port.type, viewport.scale)
        ports.outputs[i]?.let { drawText(it, topLeft = Offset(at.x - PORT_INSET * viewport.scale - it.size.width, at.y - it.size.height / 2f)) }
    }

    status?.let { drawStatus(it, tl, w, h, viewport.scale) }

    // ⭐ The message, UNDER the node rather than inside it. A node's body is
    // sized for its ports, so text inside would either be clipped to nothing or
    // force every node in the graph to be as tall as the worst error in it.
    if (status?.outcome == Outcome.FAILED) {
        val note = failureNote(status.detail)
        // ⚠⚠ A positive constraint, always. `drawText(measurer, string, …)`
        // derives its own from the canvas and asks for a negative width for
        // anything near the right edge -- the `maxWidth(-40)` crash that took a
        // golden out on 2026-09-08. Measuring first is what avoids it, and the
        // width here is the node's, so the note wraps to the node.
        fun measureNote(k: Float) = measurer.measure(
            note,
            TextStyle(
                color = CanvasColors.failed,
                fontSize = (10f * textZoom * k).sp,
                fontFamily = com.abrah.nightmare.ui.Inter,
            ),
            overflow = TextOverflow.Ellipsis,
            maxLines = 2,
            constraints = Constraints(maxWidth = w.toInt().coerceAtLeast(1)),
        )
        val measured = wholeText(measureNote(1f), box.text, Float.MAX_VALUE, Float.MAX_VALUE, ::measureNote)
        drawText(measured, topLeft = Offset(tl.x, tl.y + h + 4f * viewport.scale))
    }
}

/** The three marks a picked wire can carry. */
private enum class Glyph { BIN, TICK, CROSS }

/**
 * One of a wire's controls: a filled disc with a mark on it.
 *
 * ⚠⚠ Drawn on the canvas rather than composed as a button, because it has to
 * follow a curve through world space that only this layer knows. ⚠ Its hit-box
 * is `Sizes.WIRE_BUTTON_RADIUS`, floored the same way, in `CanvasState`, and
 * the two must agree — a control drawn one size and tapped at another is the
 * silent kind of broken. ⭐ Reported 2026-09-18: at a low zoom the radius
 * shrank below anything a finger could aim at; see `Sizes.WIRE_BUTTON_MIN_SCREEN_DP`.
 */
private fun DrawScope.drawWireButton(at: Pt, color: Color, scale: Float, glyph: Glyph) {
    // ⚠⚠ Floored at [Sizes.WIRE_BUTTON_MIN_SCREEN_DP], converted through THIS
    // scope's own `density` — [scale] here is already device pixels per world
    // unit (`viewport.forDevice(density)`, in `drawNode`'s caller), so a floor
    // in dp has to multiply by density too, not stand in for the whole term.
    // `CanvasState.wireButtonAt` floors the same way but in WORLD units against
    // the LOGICAL (pre-density) scale — see [Sizes.wireButtonRadius] — and the
    // two must keep agreeing, or the circle drawn and the circle tapped are
    // two different sizes again.
    val r = maxOf(Sizes.WIRE_BUTTON_RADIUS * scale, Sizes.WIRE_BUTTON_MIN_SCREEN_DP * density)
    drawCircle(CanvasColors.background, radius = r, center = Offset(at.x, at.y))
    drawCircle(color, radius = r, center = Offset(at.x, at.y), style = Stroke(width = 2.5f))
    val k = r * 0.42f
    val w = 2.5f
    when (glyph) {
        Glyph.BIN -> {
            // A lid and a body: readable at a glance, and no font needed.
            drawLine(color, Offset(at.x - k, at.y - k * 0.7f), Offset(at.x + k, at.y - k * 0.7f), w)
            drawLine(color, Offset(at.x - k * 0.6f, at.y - k * 0.7f), Offset(at.x - k * 0.45f, at.y + k), w)
            drawLine(color, Offset(at.x + k * 0.6f, at.y - k * 0.7f), Offset(at.x + k * 0.45f, at.y + k), w)
            drawLine(color, Offset(at.x - k * 0.45f, at.y + k), Offset(at.x + k * 0.45f, at.y + k), w)
        }
        Glyph.TICK -> {
            drawLine(color, Offset(at.x - k, at.y), Offset(at.x - k * 0.2f, at.y + k * 0.8f), w)
            drawLine(color, Offset(at.x - k * 0.2f, at.y + k * 0.8f), Offset(at.x + k, at.y - k * 0.8f), w)
        }
        Glyph.CROSS -> {
            drawLine(color, Offset(at.x - k, at.y - k), Offset(at.x + k, at.y + k), w)
            drawLine(color, Offset(at.x + k, at.y - k), Offset(at.x - k, at.y + k), w)
        }
    }
}

private fun DrawScope.drawPort(at: Pt, type: String, scale: Float) {
    drawCircle(
        color = CanvasColors.forType(type),
        radius = Sizes.PORT_RADIUS * scale,
        center = Offset(at.x, at.y),
    )
    drawCircle(
        color = CanvasColors.background,
        radius = Sizes.PORT_RADIUS * scale * 0.45f,
        center = Offset(at.x, at.y),
    )
}

/** ⭐ A card's header as it is drawn: the title, the line under it where there is room for one, and how far down they start. */
internal class HeaderTexts(val title: TextLayoutResult, val subtitle: TextLayoutResult?, val top: Float)

/**
 * ⭐ Measured apart from the drawing, so a test asks the names it draws. [scale] is device pixels a world unit ([Viewport.forDevice]),
 * [textZoom] the logical zoom, floored at [LABEL_MIN_ZOOM]. ⚠ What is shown and what is cut is decided at the smallest text size; a larger one
 * ([NodeBox.text]) only grows into what is left.
 */
internal fun headerTexts(
    box: NodeBox, scale: Float, textZoom: Float, measurer: TextMeasurer, types: Map<String, NodeType>, context: android.content.Context,
): HeaderTexts {
    val w = box.width * scale
    val headerH = Sizes.HEADER_HEIGHT * scale
    val pad = 8f * scale
    val inset = 12f * scale
    // ⚠⚠ Never negative, and never zero. `drawText(measurer, string, ...)`
    // derives its own constraints from the canvas and asks for a negative width
    // for anything near the right edge -- the `maxWidth(-40) must be >=
    // minWidth(0)` crash that took a golden out on 2026-09-08. Measuring first
    // against a positive constraint is what avoids it.
    val room = (w - 2 * inset).toInt().coerceAtLeast(1)

    // ⚠ Measured, not guessed from the font size. A baseline computed from
    // `fontSize` put the title half outside the stripe. ⚠ Ellipsised to the
    // node's own width, which is what makes a floored font safe: below the floor
    // the type no longer shrinks with the node, so without this a long id would
    // run out over the canvas.
    // ⭐⭐⭐ **[com.abrah.nightmare.nodeNameOf], not `box.node.id`.** The big
    // line is what the node DOES while its id is still the generated one, and
    // the user's name the moment they give it one — the inspector's tabs call
    // the same function, so the two cannot drift apart again.
    val naming = localizedNodeName(box.node, types, context)
    // ⭐ Each name first as it is without the person's text size ([NodeBox.text]), which decides what is shown at all, then larger.
    var titleSp = 14f * textZoom
    fun measureTitle(k: Float) = measurer.measure(
        naming.primary,
        TextStyle(
            color = CanvasColors.title,
            fontSize = (titleSp * k).sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.SansSerif,
        ),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = room),
    )
    var plainTitle = measureTitle(1f)
    val tallest = (Sizes.HEADER_HEIGHT + 2 * TITLE_OVER) * scale
    if (plainTitle.size.height > tallest) {
        titleSp *= (tallest - 1f) / plainTitle.size.height
        plainTitle = measureTitle(1f)
    }
    // ⚠ The type sits INSIDE the header, under the title. In the body it
    // shared a line with the first port's label, and those two are at the same
    // height by construction -- body padding could never separate them.
    // ⚠⚠ …so it is dropped when the header has no room left for it, rather
    // than drawn over the first port's name. The title is the half that
    // survives: a node's id is what you are looking for, and its type is
    // readable from the stripe colour and the ports.
    // ⭐ The node's own title when its type gives one (`SDXL Inpaint`), so the
    // canvas says what the node DOES rather than the type's id.
    val typeLabel = naming.secondary ?: naming.primary
    fun measureSub(sizeSp: Float) = measurer.measure(
        typeLabel,
        TextStyle(
            color = CanvasColors.label,
            fontSize = sizeSp.sp,
            fontFamily = com.abrah.nightmare.ui.Inter,
        ),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = room),
    )
    var subSp = 10f * textZoom
    var plainSub = measureSub(subSp)
    // ⭐⭐ **A sampler's second line SHRINKS rather than vanishing.** On every
    // other node the type is readable from the stripe colour and the ports; on
    // a sampler it is the only thing separating text-to-image from image edit
    // from inpaint, and those look identical otherwise. ⚠ The drop happens
    // when zoomed out — `textZoom` floors the font while `headerH` keeps
    // shrinking — so the fix is a smaller font, not a taller header, which
    // would move every port and every golden.
    if (box.node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) {
        val free = headerH - pad - plainTitle.size.height
        if (plainSub.size.height > free && free > 0f) {
            val shrunk = subSp * (free / plainSub.size.height)
            // ⚠ A floor: below this it is a grey smudge, and a smudge is worse
            // than the honest nothing the general rule already draws.
            if (shrunk >= 5f) {
                subSp = shrunk
                plainSub = measureSub(shrunk)
            }
        }
    }
    // ⚠⚠ …and dropped when it would only REPEAT the title. `prompt / prompt`
    // and `sample / sample` are a line saying nothing twice; the type earns the
    // line where the id does not already say it (`frame / crop`, a renamed
    // `a / sample`). The user's call in the design review, 2026-09-15.
    val showType = typeLabel != box.node.id &&
        pad + plainTitle.size.height + plainSub.size.height <= headerH
    if (!showType) {
        // ⚠ Alone, the title is CENTRED in the stripe: left at the top it sat
        // over an empty band where the type line used to be.
        val title = wholeText(plainTitle, box.text, room.toFloat(), headerH, ::measureTitle)
        return HeaderTexts(title, null, (headerH - title.size.height) / 2f)
    }
    // ⭐ Both as large as the header holds: the space above them gives way first, then their size.
    val k = minOf(box.text, headerH / (plainTitle.size.height + plainSub.size.height))
    val title = wholeText(plainTitle, k, room.toFloat(), headerH, ::measureTitle)
    val subtitle = wholeText(plainSub, k, room.toFloat(), headerH - title.size.height) { measureSub(subSp * it) }
    return HeaderTexts(title, subtitle, minOf(pad, (headerH - title.size.height - subtitle.size.height) / 2f).coerceAtLeast(0f))
}

/** ⚠ A name smaller than this is a smudge, and is left out. */
internal const val FAR_MIN_SP = 5f

/** ⭐ The size of a name from far out, and the share of the card's width left free on each side of it. */
internal const val FAR_SP = 10f
internal const val FAR_MARGIN = 0.05f

/**
 * ⭐ A card's name from far out ([CANVAS_FAR_ZOOM]), in the middle of the whole card: [FAR_SP] on every card, so the names of one view are alike,
 * and smaller only where that does not fit, on up to three lines, no word broken and none cut, with [FAR_MARGIN] free on each side. Null where it cannot be read, and on a card that shows a picture, which says itself what it is.
 */
internal fun farTitle(box: NodeBox, scale: Float, measurer: TextMeasurer, types: Map<String, NodeType>, context: android.content.Context): TextLayoutResult? {
    // ⚠ An empty frame says nothing: that card keeps its name.
    if (!box.preview?.imageId.isNullOrEmpty() || box.beforePreview != null || box.refPreview != null) return null
    val name = localizedNodeName(box.node, types, context).primary
    val edge = 8f * scale
    val w = (box.width * scale * (1 - 2 * FAR_MARGIN)).toInt()
    val h = box.height * scale - 2 * edge
    if (w < 1) return null
    var sp = FAR_SP * box.text
    while (sp >= FAR_MIN_SP) {
        val t = measurer.measure(
            name,
            TextStyle(
                color = CanvasColors.title, fontSize = sp.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.SansSerif,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            ),
            maxLines = 3,
            constraints = Constraints(maxWidth = w),
        )
        if (!t.hasVisualOverflow && t.size.height <= h && t.multiParagraph.intrinsics.minIntrinsicWidth <= w) return t
        sp -= 0.5f
    }
    return null
}

/** One field of a card's prose as it is drawn, in pixels: its box from [top] under the card's top, [height] high. */
internal class ProseField(val caption: TextLayoutResult, val count: TextLayoutResult?, val top: Float, val height: Float, val body: TextLayoutResult)

/**
 * ⭐ Field [i] of [box]'s prose, [width] pixels wide. ⚠ Text stops shrinking at [LABEL_MIN_ZOOM] and the card does not, so zoomed out:
 * - the box starts lower by what the caption is short of under [above], where the text over it ends (pixels under the card's top), as long as a
 *   line is left in it. Where even that is too little (a two-line box, far out) caption and text are both smaller, so that neither lies on the
 *   other. ⚠ The tap keeps to [NodeBox.proseRects], whose box this one never leaves;
 * - the text has as many lines as the box HOLDS, by the height of a drawn line. ⚠ Not the count [layout] made the box for: more of them ran
 *   through the bottom of the card (2026-09-15), and a count from the world's line height left a line of the box empty under a cut text.
 */
internal fun proseField(measurer: TextMeasurer, box: NodeBox, i: Int, name: String, ink: Color, scale: Float, textZoom: Float, width: Int, above: Float): ProseField {
    val prose = box.prose!!
    val value = prose.fields[i].second
    val (_, from, to) = box.proseRects()[i]
    val pad = Sizes.PROSE_BOX_PAD * scale
    // ⚠⚠ A POSITIVE constraint, always -- the `maxWidth(-40)` crash
    // that took a golden out on 2026-09-08 came from letting drawText
    // derive its own near the canvas edge.
    val inner = (width - 2 * pad).toInt().coerceAtLeast(1)
    // ⚠ Never smaller than a port's name.
    val sp = maxOf(9f * textZoom, PORT_FONT_SP * LABEL_MIN_ZOOM)
    fun small(text: String, color: Color, k: Float) = measurer.measure(
        text,
        TextStyle(
            color = color,
            fontSize = (sp * k).sp,
            fontFamily = com.abrah.nightmare.ui.Inter,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = width),
    )
    val plain = small(name, CanvasColors.label, 1f)
    val count = prose.counts.getOrNull(i)
    val countInk = if (count?.over == true) CanvasColors.failed else CanvasColors.label
    val plainCount = count?.let { small(it.label, countInk, 1f) }?.takeIf { it.size.width + plain.size.width < width }
    // ⭐ Both in one size, as large as they fit side by side.
    val k = minOf(box.text, if (plainCount == null) box.text else 0.97f * width / (plain.size.width + plainCount.size.width))
    val top = (from - box.topLeft.y) * scale
    val end = (to - box.topLeft.y) * scale
    fun need(caption: TextLayoutResult) = caption.size.height * (1f + CAPTION_GAP)
    // How much smaller all of it is, where the room under [above] is less than the caption and one line.
    var tight = 1f
    var caption = wholeText(plain, k, width.toFloat(), Float.MAX_VALUE) { small(name, CanvasColors.label, it) }
    var line = proseText(measurer, box, "", ink, textZoom, inner, 1).size.height
    while (tight > 0.2f && above + need(caption) + 2 * pad + line > end + 0.01f) {
        tight = minOf(tight - 0.02f, tight * (end - above - 2 * pad) / (need(caption) + line)).coerceAtLeast(0.2f)
        caption = small(name, CanvasColors.label, k * tight)
        line = proseText(measurer, box, "", ink, textZoom * tight, inner, 1).size.height
    }
    val tag = if (count == null || plainCount == null) null else small(count.label, countInk, caption.layoutInput.style.fontSize.value / sp)
    val down = (above + need(caption) - top).coerceAtLeast(0f)
    // ⚠⚠ A FIXED height from the line budget -- NOT from the measured
    // text. Sizing it to the content made a short prompt a one-line
    // strip, which is both a poor tap target and a box the vertical
    // drag could not grow.
    val height = (end - top - down).coerceAtLeast(0f)
    val room = height - 2 * pad
    var lines = (room / line).toInt().coerceAtLeast(1)
    var body = proseText(measurer, box, value, ink, textZoom * tight, inner, lines)
    // ⚠ Lines are rounded to whole pixels one by one.
    while (lines > 1 && body.size.height > room) body = proseText(measurer, box, value, ink, textZoom * tight, inner, --lines)
    return ProseField(caption, tag, top + down, height, body)
}

/** The gap over a caption, a share of its own height. */
private const val CAPTION_GAP = 0.2f

/** ⭐ A prompt as it is drawn, in [width] pixels: [layout] counts how many lines it needs, so the two must not have a size each. */
internal fun proseText(measurer: TextMeasurer, box: NodeBox, value: String, ink: Color, textZoom: Float, width: Int, maxLines: Int): TextLayoutResult =
    measurer.measure(
        // ⚠ A placeholder rather than nothing, so an empty box still
        // has a line's height and reads as "empty" instead of "broken".
        value.ifBlank { "-" },
        TextStyle(
            color = ink,
            fontSize = (Sizes.PROSE_FONT_SP * textZoom * box.text).sp,
            fontFamily = com.abrah.nightmare.ui.Inter,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = width),
    )

/** ⚠ How far a title may reach out of its header, world units: far out its letters are taller than it. The first port's name starts under that. */
private const val TITLE_OVER = 4f

/** From a port to its name, world units. */
private const val PORT_INSET = 14f

/** ⭐ A card's port names as they are drawn, null where a row has no room for one; [end]: where the lowest ends, pixels under the card's top. */
internal class PortTexts(val inputs: List<TextLayoutResult?>, val outputs: List<TextLayoutResult?>, val end: Float)

/**
 * ⭐⭐ All port names of a card in ONE size (Abraham's Inpaint card, 2026-12-31: a small `image` beside a large `mask`): the largest, up to the
 * person's own, at which both names of its fullest row are whole. ⚠ A row's two names share its width by what each needs, not by halves: halves
 * cut `prompt` beside a short `image`. Only under [PORT_MIN_SP] is the longer one cut. Apart from the drawing for the same reason as [headerTexts].
 */
internal fun portTexts(measurer: TextMeasurer, box: NodeBox, scale: Float, zoom: Float): PortTexts {
    val names = listOf(box.inputs.map { com.abrah.nightmare.SdSampler.portLabel(box.node.type, it.name) }, box.outputs.map { it.name })
    val rows = names.maxOf { it.size }
    val width = box.width * scale - 2 * PORT_INSET * scale
    // ⚠ The next row, and the header over the first one.
    val height = 2 * (Sizes.PORT_TOP - TITLE_OVER) * scale
    fun measure(name: String, sp: Float, room: Int = Constraints.Infinity) = measurer.measure(
        name,
        TextStyle(color = CanvasColors.label, fontSize = sp.sp, fontFamily = com.abrah.nightmare.ui.Inter),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = room),
    )
    var sp = PORT_FONT_SP * zoom * box.text
    var all = names.map { side -> side.map { measure(it, sp) } }
    /** How much of the room the fullest row takes. */
    fun full(): Float = (0 until rows).maxOfOrNull { i ->
        val both = all.mapNotNull { it.getOrNull(i)?.size }
        maxOf((both.sumOf { it.width } + (if (both.size > 1) both[0].height * 0.4f else 0f)) / width, both.maxOf { it.height } / height)
    } ?: 0f
    while (sp > PORT_MIN_SP && full() > 1f) {
        sp = maxOf(PORT_MIN_SP, minOf(sp - 0.05f, sp / full()))
        all = names.map { side -> side.map { measure(it, sp) } }
    }
    if (full() > 1f) all = all.mapIndexed { s, side ->
        side.mapIndexed { i, mine ->
            // The shorter one stays whole when it takes less than half.
            val other = all[1 - s].getOrNull(i)?.let { it.size.width + it.size.height * 0.4f } ?: 0f
            val room = maxOf(width - other, if (other > 0f) width / 2f - mine.size.height * 0.2f else width)
            if (mine.size.width <= room) mine else measure(names[s][i], sp, room.toInt().coerceAtLeast(1))
        }
    }
    val shown = all.map { side -> side.map { t -> t.takeIf { it.size.height <= height } } }
    val end = shown.maxOf { side ->
        side.mapIndexed { i, t -> if (t == null) 0f else (Sizes.HEADER_HEIGHT + Sizes.PORT_TOP + i * Sizes.PORT_SPACING) * scale + t.size.height / 2f }.maxOrNull() ?: 0f
    }
    return PortTexts(shown[0], shown[1], maxOf(end, Sizes.HEADER_HEIGHT * scale))
}

/**
 * ⭐⭐ A name at the person's text size ([want] times [plain], which is today's): smaller, down to [plain], until all of it is there. So a
 * larger text never cuts a name that was whole, and one that is cut anyway stays as it was. ⚠ [measure] takes the multiple and keeps to the
 * same width and lines as [plain].
 */
internal fun wholeText(plain: TextLayoutResult, want: Float, maxWidth: Float, maxHeight: Float, measure: (Float) -> TextLayoutResult): TextLayoutResult {
    fun cut(r: TextLayoutResult) = r.isLineEllipsized(r.lineCount - 1) || r.hasVisualOverflow
    if (want <= 1f || cut(plain)) return plain
    // ⚠ One line grows as its letters do, so the first try is nearly always the one.
    var k = if (plain.lineCount > 1) want else minOf(want, maxWidth / plain.size.width.coerceAtLeast(1), maxHeight / plain.size.height.coerceAtLeast(1))
    while (k > 1.01f) {
        val r = measure(k)
        if (!cut(r) && r.size.height <= maxHeight) return r
        k -= 0.03f
    }
    return plain
}

/**
 * ⭐ Per-node state, on the node. §4 asks for exactly this rather than a spinner
 * over the whole graph: the backend streams per-step progress and the executor
 * knows which nodes it skipped, so a graph that showed one indeterminate bar
 * would be throwing both away.
 */
private fun DrawScope.drawStatus(
    status: NodeStatus,
    tl: Pt,
    w: Float,
    h: Float,
    scale: Float,
) {
    val color = when (status.outcome) {
        Outcome.RAN -> CanvasColors.ran
        Outcome.CACHED -> CanvasColors.cached
        Outcome.FAILED -> CanvasColors.failed
        Outcome.BLOCKED -> CanvasColors.label
        null -> CanvasColors.label
    }
    val barY = tl.y + h - 6f * scale
    status.progress?.let { (step, total) ->
        val frac = if (total > 0) step.toFloat() / total else 0f
        drawRoundRect(
            color = CanvasColors.grid,
            topLeft = Offset(tl.x + 10f * scale, barY),
            size = Size(w - 20f * scale, 4f * scale),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f * scale, 2f * scale),
        )
        drawRoundRect(
            color = CanvasColors.edgeLive,
            topLeft = Offset(tl.x + 10f * scale, barY),
            size = Size((w - 20f * scale) * frac, 4f * scale),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f * scale, 2f * scale),
        )
        return
    }
    // A dot rather than a word: at a glance the user wants "did this run", and
    // four labels on four nodes is more text than the graph can carry.
    drawCircle(
        color = color,
        radius = 4f * scale,
        center = Offset(tl.x + w - 14f * scale, tl.y + 14f * scale),
    )
}

/**
 * ⚠ A cubic, not a straight line, and the control points are horizontal.
 * Straight wires between stacked nodes overlap into an unreadable bundle; the
 * horizontal tangent is what makes an edge visibly leave one port and arrive at
 * another.
 */
private fun DrawScope.drawEdge(from: Pt, to: Pt, color: Color, scale: Float) {
    val dx = ((to.x - from.x) * 0.5f).coerceAtLeast(40f * scale)
    val path = Path().apply {
        moveTo(from.x, from.y)
        cubicTo(from.x + dx, from.y, to.x - dx, to.y, to.x, to.y)
    }
    drawPath(path, color, style = Stroke(width = 2.5f * scale.coerceAtLeast(0.6f)))
}

/**
 * ⚠ The grid is what makes a pan visible. Without it, dragging empty space on a
 * flat background looks like nothing happened until a node scrolls into view.
 */
private fun DrawScope.drawGrid(viewport: Viewport) {
    val step = 48f * viewport.scale
    if (step < 8f) return   // too dense to read, and expensive to draw
    val startX = viewport.offset.x % step
    val startY = viewport.offset.y % step
    var x = startX
    while (x < size.width) {
        drawLine(CanvasColors.grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        x += step
    }
    var y = startY
    while (y < size.height) {
        drawLine(CanvasColors.grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        y += step
    }
}

private inline fun DrawScope.clipRect(rect: Rect, block: DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.canvas.clipRect(rect)
    block()
    drawContext.canvas.restore()
}
