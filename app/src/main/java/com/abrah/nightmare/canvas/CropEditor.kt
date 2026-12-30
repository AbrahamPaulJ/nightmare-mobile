package com.abrah.nightmare.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.abrah.nightmare.CropNode
import com.abrah.nightmare.blurSource
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.CropGeometry
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The crop rectangle, in fractions of the source image.
 *
 * ⚠ Normalised rather than pixels, exactly as [com.abrah.nightmare.CropNode]
 * stores it: a saved workflow re-pointed at a photo of a different size must
 * still mean the same framing.
 *
 * ⚠⚠ It may reach OUTSIDE the picture — `x` below zero, `x + w` above one — and
 * that is deliberate. A photo too small to fill the size its consumer demands is
 * padded rather than enlarged (`CropGeometry.needsPadding`), and the frame that
 * expresses that is one that hangs over the edge. Clamping it back inside would
 * silently re-frame the crop instead.
 */
data class CropRect(val x: Float, val y: Float, val w: Float, val h: Float) {

    /**
     * ⚠ Clamped so the rect always has area and always still OVERLAPS the
     * image. It is no longer clamped *inside* it — see the class comment — so
     * this is a guard against a malformed param rather than the policy it was.
     * The policy lives in `CropGeometry.minScale` and [CropView.clampOffset],
     * which is where the viewport can enforce it against real dimensions.
     */
    fun clamped(): CropRect {
        val cw = w.coerceIn(MIN, MAX_SPAN)
        val ch = h.coerceIn(MIN, MAX_SPAN)
        return CropRect(
            x.coerceIn(-cw + MIN, 1f - MIN),
            y.coerceIn(-ch + MIN, 1f - MIN),
            cw,
            ch,
        )
    }

    /** Within a rounding step of [o]? ⚠ The params are stored to 3 decimals. */
    fun near(o: CropRect) =
        abs(x - o.x) < 2e-3f && abs(y - o.y) < 2e-3f &&
            abs(w - o.w) < 2e-3f && abs(h - o.h) < 2e-3f

    companion object {
        /**
         * The whole picture, unframed — the identity crop.
         *
         * ⚠ Named rather than written out at each call site: a mask editor on a
         * node that does no framing still has to say WHICH picture its strokes
         * are normalised against ([com.abrah.nightmare.MaskFraming]), and
         * `CropRect(0f, 0f, 1f, 1f)` sprinkled around says it four numbers at a
         * time.
         */
        val WHOLE = CropRect(0f, 0f, 1f, 1f)

        /** ⚠ 5%: below this a pinch can zoom past anything useful. */
        const val MIN = 0.05f

        /**
         * ⚠ A ceiling on how far outside the picture a frame may reach. 64x is
         * a 64-pixel thumbnail asked for 4096 — far past anything sane, which
         * is what a guard is for.
         */
        const val MAX_SPAN = 64f
        val FULL = CropRect(0f, 0f, 1f, 1f)
    }
}

/**
 * ⚠⚠ The pan/zoom arithmetic, as PURE FUNCTIONS with no Compose in them, for
 * the reason `CanvasModel` gives at length: this is the part that fails
 * silently. A framing that is off by a factor renders the wrong region of the
 * photo and never throws, and no screenshot of the editor shows it -- the
 * editor would look right and the output would be wrong.
 *
 * `scale` maps picture pixels to viewport pixels; `offset` is where the
 * picture's top-left corner sits inside the viewport.
 *
 * ⚠ The zoom FLOOR lives in `com.abrah.nightmare.CropGeometry.minScale`, beside
 * the node that has to honour it. One fact, one home: the editor and `CropNode`
 * disagreeing about when a picture may be padded is precisely the silent
 * failure this file exists to prevent.
 */
object CropView {

    /** What the viewport currently frames, in fractions of the picture. */
    fun rectOf(
        viewW: Float, viewH: Float, imgW: Float, imgH: Float,
        scale: Float, offsetX: Float, offsetY: Float,
    ) = CropRect(
        x = -offsetX / (imgW * scale),
        y = -offsetY / (imgH * scale),
        w = viewW / (imgW * scale),
        h = viewH / (imgH * scale),
    ).clamped()

    /** …and the scale that puts [rect] back in a viewport of this width. */
    fun scaleFor(viewW: Float, imgW: Float, rect: CropRect) =
        viewW / (rect.w.coerceAtLeast(CropRect.MIN) * imgW)

    /**
     * ⚠ Bounds written both ways round, and both are load-bearing now.
     *
     * Zoomed in, `dx` is negative and the range is `[dx, 0]`: the picture is
     * bigger than the frame and may not be panned off its own edge. **Padded,
     * `dx` is positive and the range is `[0, dx]`**: the picture is SMALLER than
     * the frame, and this is what keeps it inside — it slides within the bars
     * rather than escaping them.
     */
    fun clampOffset(
        viewW: Float, viewH: Float, imgW: Float, imgH: Float,
        scale: Float, offsetX: Float, offsetY: Float,
    ): Offset {
        val dx = viewW - imgW * scale
        val dy = viewH - imgH * scale
        return Offset(
            offsetX.coerceIn(min(0f, dx), max(0f, dx)),
            offsetY.coerceIn(min(0f, dy), max(0f, dy)),
        )
    }
}

/**
 * ⭐⭐ Framing, the way a camera does it: **a fixed viewport, and the picture
 * moves behind it.** Drag to pan, pinch to zoom.
 *
 * ⚠⚠ The viewport IS the output, so it cannot be the wrong shape — the aspect
 * lock is geometry rather than a feature. What decides that shape is
 * [aspect], and it comes from whatever consumes this node: a `crop` feeding a
 * `vae_encode` frames a square because that is what will be encoded, and the
 * user is never offered a framing that cannot be produced.
 *
 * ⚠⚠ **The picture may be smaller than the frame**, and the bars are then real
 * output — black, or the picture's own edges mirrored. That happens only when
 * the photo cannot fill the demanded size without being enlarged; a photo big
 * enough is still held to covering the frame exactly as before. See
 * `CropGeometry.minScale`.
 *
 * ⚠ The pan/zoom lives in the picture's own pixel space and the [CropRect] is
 * derived from it, not the other way round. The rect stays the single stored
 * truth -- it is still what the node's params hold, what the cache keys on and
 * what a workflow file round-trips -- but a gesture cannot be expressed in it
 * without the viewport, so the viewport is what the fingers move.
 *
 * ⚠ This is the pattern every interactive node after it should copy; see
 * `docs/UI.md`.
 */
@Composable
fun CropEditor(
    source: ImageBitmap,
    rect: CropRect,
    onChange: (CropRect) -> Unit,
    /** Output width/height, or 0 when the framed pixels are the output. */
    outW: Int = 0,
    /** The viewport's shape: width / height. */
    aspect: Float = 1f,
    /**
     * The fill the bars get — [CropNode.PAD_BLUR] (the picture's own edges,
     * mirrored and blurred), [CropNode.PAD_GREEN] or black. ⚠ The same fill
     * [CropNode.render] paints; this draws it. Null is black.
     */
    pad: String? = null,
    /**
     * ⚠⚠ False when the crop is LOCKED, and then the editor takes no gesture at
     * all. Ignoring the write alone still swallowed the drag, so the inspector's
     * scroll could only be reached by a finger outside the frame — which on a
     * phone is a thin strip of margin. Reported from the phone, 2026-09-16.
     */
    interactive: Boolean = true,
    /**
     * ⭐⭐ When the frame may leave the picture — [com.abrah.nightmare.padRuleFor].
     * ⚠ On [com.abrah.nightmare.PadRule.OUTPAINT] the bars are drawn BLUE: they
     * are masked and will be generated, not kept.
     */
    rule: com.abrah.nightmare.PadRule = com.abrah.nightmare.PadRule.WHEN_TOO_SMALL,
    /**
     * ⭐⭐ A picture drawn BEHIND, filling the viewport — the render's own framed
     * photo, so a ControlNet or IP-Adapter picture can be lined up against what
     * it will steer (the user's call, 2026-10-01: *"show the input img behind
     * the control img / ip like a layer"*). [source] is then drawn see-through.
     */
    underlay: ImageBitmap? = null,
    modifier: Modifier = Modifier,
) {
    val onChangeNow by rememberUpdatedState(onChange)
    val pw = source.width.toFloat()
    val ph = source.height.coerceAtLeast(1).toFloat()

    // Scale maps picture px -> viewport px; offset is the picture's top-left
    // corner within the viewport (so it is zero or negative when zoomed in, and
    // positive when the picture is smaller than the frame).
    var scale by remember(source) { mutableFloatStateOf(0f) }
    var offset by remember(source) { mutableStateOf(Offset.Zero) }
    var view by remember(source) { mutableStateOf(Size.Zero) }
    var laidOut by remember { mutableStateOf(Size.Zero) }
    // ⚠⚠ What this editor last handed upstream. Without it the emitted rect
    // comes straight back as the `rect` argument and re-frames the view mid
    // gesture -- the picture would jump on every pointer event. Compared with a
    // tolerance because the params are rounded to three decimals on the way out.
    var emitted by remember(source) { mutableStateOf<CropRect?>(null) }

    // ⚠⚠ The small copy the bars are tiled from, made ONCE per picture. It is
    // the same [blurSource] the node uses, so the preview blurs by exactly the
    // amount the render will -- and computing it per frame would scale a bitmap
    // on every pointer event of a drag.
    val blurred = remember(source, pad) {
        if (pad == CropNode.PAD_BLUR) blurSource(source.asAndroidBitmap()).asImageBitmap() else source
    }

    fun clamp() {
        if (view.width <= 0f || view.height <= 0f) return
        scale = max(scale, CropGeometry.minScale(view.width, view.height, pw, ph, outW, rule))
        // ⚠⚠ …and a CEILING: past the smallest rect the node stores ([CropRect.MIN]) the view kept zooming
        // while the stored frame stopped, so the render reached further than the screen showed.
        scale = minOf(scale, view.width / (CropRect.MIN * pw), view.height / (CropRect.MIN * ph))
        offset = CropView.clampOffset(
            view.width, view.height, pw, ph, scale, offset.x, offset.y,
        )
    }

    /** Put the stored rect on screen. */
    fun frameFrom(r: CropRect) {
        if (view.width <= 0f) return
        scale = CropView.scaleFor(view.width, pw, r)
        offset = Offset(-r.x * pw * scale, -r.y * ph * scale)
        clamp()
    }

    /** …and read it back off the screen. */
    fun current(): CropRect =
        CropView.rectOf(view.width, view.height, pw, ph, scale, offset.x, offset.y)

    // ⚠⚠ **The frame must fit the SCREEN, not just the column it sits in.**
    //
    // `fillMaxWidth().aspectRatio(a)` derives the height from the width alone,
    // so a portrait frame (a < 1) is taller than it is wide and runs off the
    // bottom of the sheet -- and in landscape, where the whole window is ~360dp
    // tall, even a square one does. Reported from the phone, 2026-09-09.
    //
    // ⚠⚠ And the height cannot come from the layout: this composable lives
    // inside the inspector's `verticalScroll`, which offers an INFINITE height
    // constraint by definition. There is nothing to fit against, so the bound
    // has to come from the window itself.
    //
    // ⇒ Fit inside `min(available width, cap x aspect)`, where the cap is a
    // fraction of the window height. Then the whole frame is visible with the
    // knobs under it, in either orientation, without scrolling to find its edge.
    // Sideways it stands beside its knobs and has the window's height ([SideBySide]).
    val cap = editorCap()
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // ⚠ Whichever axis binds first. `aspect` is width/height, so a frame
        // capped by height is `cap * aspect` wide.
        val frameW = minOf(maxWidth, cap * aspect)
        val frameH = frameW / aspect.coerceAtLeast(0.01f)
        Box(
            Modifier
                .size(frameW, frameH)
                .testTag("crop-picture")
                .clip(RoundedCornerShape(10.dp))
        ) {
        // ⚠⚠ The view is measured in LAYOUT and the stored rect followed in an effect, never in the draw
        // lambda: drawing wrote `view` and `emitted` and called [onChangeNow], a graph write plus an autosave,
        // from inside the draw phase.
        LaunchedEffect(laidOut, source, rect) {
            if (laidOut.width <= 0f) return@LaunchedEffect
            // ⚠ [view] is keyed on the picture and [laidOut] is not: a new picture in the same frame size
            // resets [view] while the layout does not change again.
            if (view != laidOut) { view = laidOut; emitted = null }
            if (scale <= 0f || emitted == null) {
                frameFrom(rect)
                emitted = current()
                // ⚠⚠ A stored frame the rule does not allow — padding on an
                // image-to-image node, from before the rule, or past the
                // outpaint limit — is WRITTEN BACK as the clamped one. Showing
                // the clamp while the node kept the old rect would render a
                // framing the editor never showed.
                val shown = emitted
                if (interactive && shown != null && !shown.near(rect)) onChangeNow(shown)
            } else if (emitted?.near(rect) == false) {
                // Changed from outside -- someone typed in the number fields.
                frameFrom(rect)
                emitted = current()
            }
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged {
                    // ⚠ Re-framed when the SHAPE changes too, not only the picture: a
                    // rewire that changes the demanded size changes the viewport, and a
                    // scale computed for the old one frames the wrong region.
                    laidOut = Size(it.width.toFloat(), it.height.toFloat())
                }
                .then(if (!interactive) Modifier else Modifier.pointerInput(source, outW, aspect, rule) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        if (scale <= 0f) return@detectTransformGestures
                        // Zoom about the pinch centroid, so whatever is between
                        // the fingers stays between them instead of sliding away.
                        val next = scale * zoom
                        offset = Offset(
                            centroid.x - (centroid.x - offset.x) * (next / scale) + pan.x,
                            centroid.y - (centroid.y - offset.y) * (next / scale) + pan.y,
                        )
                        scale = next
                        clamp()
                        val r = current()
                        emitted = r
                        onChangeNow(r)
                    }
                })
        ) {
            if (scale <= 0f) return@Canvas

            val iw = (pw * scale).roundToInt()
            val ih = (ph * scale).roundToInt()

            // ⭐ The bars are OUTPUT, not chrome, so they are drawn as the node
            // will render them. Black underneath in both modes: a mirror that
            // does not quite reach the corner must not show the sheet's
            // background, which is not a colour the picture will ever have.
            drawRect(if (pad == CropNode.PAD_GREEN) Color(CropNode.GREEN_RGB) else Color.Black)
            if (pad == CropNode.PAD_BLUR) drawMirroredEdges(blurred, offset, iw, ih, size)
            underlay?.let {
                drawImage(image = it, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            }
            drawImage(
                image = source,
                dstOffset = IntOffset(offset.x.roundToInt(), offset.y.roundToInt()),
                dstSize = IntSize(iw, ih),
                alpha = if (underlay != null) UNDERLAY_ALPHA else 1f,
            )
            // ⭐ Image-to-image zoomed out: the bars are cut from the output, so
            // they are drawn as NOTHING — a checkerboard ([PadRule.ZOOM]).
            if (rule == com.abrah.nightmare.PadRule.ZOOM) {
                drawCheckerboard(
                    com.abrah.nightmare.Frame(
                        offset.x / size.width, offset.y / size.height,
                        (offset.x + iw) / size.width, (offset.y + ih) / size.height,
                    ),
                )
            }
            // ⭐ Outpaint: the bars are the mask, so they are drawn as it will be.
            if (rule == com.abrah.nightmare.PadRule.OUTPAINT) {
                drawPadding(
                    com.abrah.nightmare.Frame(
                        offset.x / size.width, offset.y / size.height,
                        (offset.x + iw) / size.width, (offset.y + ih) / size.height,
                    ),
                )
            }

            // Thirds, the way every camera draws them. ⚠ Over the whole
            // viewport, because the whole viewport is the crop now -- there is
            // no "outside the rectangle" left to dim.
            for (i in 1..2) {
                val gx = size.width * i / 3f
                val gy = size.height * i / 3f
                drawLine(Color.White.copy(alpha = 0.25f), Offset(gx, 0f), Offset(gx, size.height))
                drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, gy), Offset(size.width, gy))
            }
            drawRect(
                color = CanvasColors.selectedStroke,
                size = size,
                style = Stroke(width = 3f),
            )
        }
        }
    }
}

/**
 * ⚠ How much of the window the framing view may take.
 *
 * Half leaves room for the padding chips, the number fields and the delete
 * button beneath it — in landscape, where the window is ~360dp tall, that is the
 * difference between seeing the frame and scrolling to find its bottom edge.
 */
internal const val HEIGHT_SHARE = 0.5f

/** ⚠ How see-through the cropped picture is over an [CropEditor] underlay. */
internal const val UNDERLAY_ALPHA = 0.55f

/** ⚠ …but never so small that a finger cannot frame anything in it. */
internal val MIN_FRAME = 140.dp

/**
 * The picture's own edges, reflected outwards to fill the frame -- BLURRED.
 *
 * ⚠⚠ A reflected TILING, not four stretched edge strips. Reflection is what
 * `Shader.TileMode.MIRROR` does in `CropNode`, and the editor has to agree with
 * the node exactly or the preview is a lie about the thing it is previewing —
 * tile `(i, j)` is flipped on an axis whenever that index is odd.
 *
 * ⚠⚠ …and it is handed the SAME downscaled copy the node tiles ([blurSource]),
 * which is what makes both blurred by the same amount. Drawing a tiny bitmap
 * over a large area IS the blur here: the bilinear filter does the work, and it
 * is the only form of it the node and this preview can both perform identically
 * -- a `RenderEffect` needs a hardware layer, which the node's software bitmap
 * is not.
 *
 * ⚠ Bounded. A 32-pixel thumbnail in a 4096 frame would ask for thousands of
 * tiles, and past a handful nobody can tell what they are looking at anyway.
 */
private fun DrawScope.drawMirroredEdges(
    image: ImageBitmap,
    offset: Offset,
    iw: Int,
    ih: Int,
    view: Size,
) {
    if (iw <= 0 || ih <= 0) return
    val iMin = floor(-offset.x / iw).toInt()
    val iMax = ceil((view.width - offset.x) / iw).toInt()
    val jMin = floor(-offset.y / ih).toInt()
    val jMax = ceil((view.height - offset.y) / ih).toInt()
    if ((iMax - iMin + 1).toLong() * (jMax - jMin + 1) > MAX_TILES) return

    for (i in iMin..iMax) {
        for (j in jMin..jMax) {
            if (i == 0 && j == 0) continue   // the picture itself is drawn after
            val tx = offset.x + i * iw
            val ty = offset.y + j * ih
            withTransform({
                // ⚠ Odd index -> flipped, about the tile's own centre. That is
                // what makes neighbouring tiles meet edge-to-edge with no seam.
                scale(
                    if (i % 2 == 0) 1f else -1f,
                    if (j % 2 == 0) 1f else -1f,
                    pivot = Offset(tx + iw / 2f, ty + ih / 2f),
                )
            }) {
                drawImage(
                    image = image,
                    dstOffset = IntOffset(tx.roundToInt(), ty.roundToInt()),
                    dstSize = IntSize(iw, ih),
                )
            }
        }
    }
}

private const val MAX_TILES = 81L

/**
 * ⭐⭐ Outpaint padding, drawn BLUE over everything outside [photo] (fractions
 * of this draw area) — the crop editor, the mask editor and the mask preview
 * all show it this way, so it is recognised as the same thing in each.
 *
 * ⚠ Bands rather than a clip, as `MaskRaster.forcePadding` writes them: any of
 * the four can be empty when the frame hangs off one edge only.
 */
internal fun DrawScope.drawPadding(photo: com.abrah.nightmare.Frame, alpha: Float = PADDING_ALPHA) {
    val l = (photo.left * size.width).coerceIn(0f, size.width)
    val t = (photo.top * size.height).coerceIn(0f, size.height)
    val r = (photo.right * size.width).coerceIn(0f, size.width)
    val b = (photo.bottom * size.height).coerceIn(0f, size.height)
    val c = Color(0xFF000000 or com.abrah.nightmare.MaskRaster.PADDING_RGB.toLong()).copy(alpha = alpha)
    for ((x0, y0, x1y1) in listOf(
        Triple(0f, 0f, Offset(size.width, t)),
        Triple(0f, b, Offset(size.width, size.height)),
        Triple(0f, t, Offset(l, b)),
        Triple(r, t, Offset(size.width, b)),
    )) {
        if (x1y1.x - x0 <= 0f || x1y1.y - y0 <= 0f) continue
        drawRect(c, topLeft = Offset(x0, y0), size = Size(x1y1.x - x0, x1y1.y - y0))
    }
}

/**
 * ⭐⭐ The bars of a [com.abrah.nightmare.PadRule.ZOOM] frame as small black-and-
 * white squares — the universal "nothing here" — over everything outside
 * [photo] (fractions of this draw area). Asked for 2026-10-05: an image-to-image
 * render keeps only the photo, so its bars must not look like picture.
 */
internal fun DrawScope.drawCheckerboard(photo: com.abrah.nightmare.Frame, cell: Float = 12.dp.toPx()) {
    val l = (photo.left * size.width).coerceIn(0f, size.width)
    val t = (photo.top * size.height).coerceIn(0f, size.height)
    val r = (photo.right * size.width).coerceIn(0f, size.width)
    val b = (photo.bottom * size.height).coerceIn(0f, size.height)
    if (l <= 0f && t <= 0f && r >= size.width && b >= size.height) return
    val light = Color(0xFFFFFFFF)
    val dark = Color(0xFFBDBDBD)
    var y = 0f
    var row = 0
    while (y < size.height) {
        var x = 0f
        var col = 0
        while (x < size.width) {
            val x1 = minOf(x + cell, size.width)
            val y1 = minOf(y + cell, size.height)
            // ⚠ Only the parts of the cell outside the photo: four bands, as
            // [drawPadding] does, so a cell straddling the edge is clipped.
            for ((bx0, by0, bx1, by1) in listOf(
                floatArrayOf(x, y, x1, minOf(y1, t)),
                floatArrayOf(x, maxOf(y, b), x1, y1),
                floatArrayOf(x, maxOf(y, t), minOf(x1, l), minOf(y1, b)),
                floatArrayOf(maxOf(x, r), maxOf(y, t), x1, minOf(y1, b)),
            )) {
                if (bx1 - bx0 <= 0f || by1 - by0 <= 0f) continue
                drawRect(
                    if ((row + col) % 2 == 0) light else dark,
                    topLeft = Offset(bx0, by0), size = Size(bx1 - bx0, by1 - by0),
                )
            }
            x += cell
            col++
        }
        y += cell
        row++
    }
}

/** ⚠ Translucent, so the fill underneath (black or blurred) still reads. */
internal const val PADDING_ALPHA = 0.55f

/** ⚠ Ignores a malformed param rather than throwing: the sheet must still open. */
fun cropRectOf(node: com.abrah.nightmare.Node): CropRect = CropRect(
    node.params["x"]?.toFloatOrNull() ?: 0f,
    node.params["y"]?.toFloatOrNull() ?: 0f,
    node.params["w"]?.toFloatOrNull() ?: 1f,
    node.params["h"]?.toFloatOrNull() ?: 1f,
).clamped()

/**
 * ⭐⭐ [r] refitted to a new output shape — **same centre, as large as fits
 * inside the old framing** (the user's call, 2026-09-17).
 *
 * ⚠ In the SOURCE's pixels, because the rect is normalised per axis: a 0.5 x 0.5
 * rect on a 4:3 photo is not square. ⚠ Pure, so it is tested without a device.
 */
fun refitToAspect(r: CropRect, srcW: Int, srcH: Int, aspect: Float): CropRect {
    val pw = r.w * srcW
    val ph = r.h * srcH
    if (pw <= 0f || ph <= 0f || aspect <= 0f || srcW <= 0 || srcH <= 0) return r
    val (nw, nh) = if (pw / ph > aspect) (ph * aspect) to ph else pw to (pw / aspect)
    val w = nw / srcW
    val h = nh / srcH
    val cx = r.x + r.w / 2f
    val cy = r.y + r.h / 2f
    return CropRect(cx - w / 2f, cy - h / 2f, w, h)
}

/**
 * ⭐⭐ [r] at a new output shape: **the same centre and the same ZOOM** ([wholePhotoFraming]'s two frames are its marks).
 *
 * ⚠⚠ GitHub #208: [refitToAspect] fits inside the old frame, so 512x512 to 704x512 to 704x704 zoomed in twice and nothing
 * zoomed back out. Here a frame that filled the photo fills it at the new shape, a tighter one stays as tight, one past the
 * photo stays as far past, and a size put back gives the old frame back.
 */
fun refitToSize(r: CropRect, srcW: Int, srcH: Int, aspect: Float, rule: com.abrah.nightmare.PadRule): CropRect {
    val pw = r.w * srcW
    val ph = r.h * srcH
    if (pw <= 0f || ph <= 0f || aspect <= 0f || srcW <= 0 || srcH <= 0) return r
    val old = pw / ph
    fun cover(a: Float) = wholePhotoFraming(srcW, srcH, a, com.abrah.nightmare.PadRule.NEVER).h
    fun whole(a: Float) = wholePhotoFraming(srcW, srcH, a, com.abrah.nightmare.PadRule.PAD).h
    val c0 = cover(old); val w0 = whole(old)
    val c1 = cover(aspect); val w1 = whole(aspect)
    // ⚠ The params are stored to three decimals: a frame within a rounding step of a mark is on it.
    val eps = 0.004f
    val pads = rule == com.abrah.nightmare.PadRule.OUTPAINT || rule == com.abrah.nightmare.PadRule.PAD
    val h = when {
        // The whole photo in view, or further out. ⚠ Where the photo has the frame's own shape both marks are one: the rule says which.
        // ⚠⚠ Audit A08-1: …and a frame PAST them is this branch whatever the rule. It fell to the last one, which
        // divides by ln(w0 / c0) = ln(1) = 0: the frame came out infinite and was stored as 64 times the photo.
        r.h >= w0 * (1 - eps) && (pads || w0 > c0 * (1 + eps) || r.h > c0 * (1 + eps)) -> w1 * maxOf(1f, r.h / w0)
        r.h <= c0 * (1 + eps) -> c1 * minOf(1f, r.h / c0)
        // Between the two: as far along the way.
        else -> c1 * Math.pow((w1 / c1).toDouble(), Math.log((r.h / c0).toDouble()) / Math.log((w0 / c0).toDouble())).toFloat()
    }
    // ⚠ A frame left alone is better than one thrown away, whatever shape reaches the arithmetic next.
    if (!h.isFinite() || h <= 0f) return r
    val w = h * srcH * aspect / srcW
    // ⚠ Kept over the photo as [CropView.clampOffset] keeps it, so the editor has nothing left to correct.
    fun at(centre: Float, span: Float) = (centre - span / 2f).coerceIn(minOf(0f, 1f - span), maxOf(0f, 1f - span))
    return CropRect(at(r.x + r.w / 2f, w), at(r.y + r.h / 2f, h), w, h)
}

/**
 * ⭐⭐ A video node's params [p] with the crop its [w] x [h] clip is really cut with, from a [srcW] x [srcH] picture: the stored one, or,
 * where that has another SHAPE than the clip, refitted as a size change refits it ([refitToSize]): the same centre, cropped, never stretched.
 *
 * ⚠⚠ [com.abrah.nightmare.CropNode.render] scales x and y apart. A new photo sets the crop to the whole picture and nothing fitted it to
 * the clip, nor after a model change: a portrait photo came out wide and short at 832x480 while the page said it would be cropped.
 * ⚠ The run, the node's preview and the Crop tile all ask THIS, so a flow saved with such a crop is right too.
 * ⭐ [p] itself where the shape fits: a person's own crop, one with borders, "Match picture". ⚠ And for a clip that takes its picture's
 * shape ([com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE]), which is cut by its own rule.
 */
internal fun clipParams(type: String, p: Map<String, String>, srcW: Int, srcH: Int, w: Int, h: Int): Map<String, String> {
    if (type !in com.abrah.nightmare.WAN_TYPES && type != com.abrah.nightmare.npu.VideoSampleNode.name) return p
    // ⚠ Not Neodragon: it follows nothing, and keeps the mark for a change back ([com.abrah.nightmare.HarnessViewModel.setVideoModel]).
    val follows = type in com.abrah.nightmare.WAN_TYPES && p[com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE] == "true"
    if (follows || srcW <= 0 || srcH <= 0 || w <= 0 || h <= 0) return p
    // ⚠ As stored, not [cropRectOf]: its clamp gives a very small crop another shape, and the run cuts the stored one.
    fun f(k: String, d: Float) = p[k]?.toFloatOrNull() ?: d
    val r = CropRect(f("x", 0f), f("y", 0f), f("w", 1f), f("h", 1f))
    if (r.w <= 0f || r.h <= 0f) return p
    val aspect = w.toFloat() / h
    // ⚠ Both sides are stored to three decimals ([asParams]): what that rounding makes of the shape is not another shape.
    val want = r.h * srcH * aspect / srcW
    if (abs(want - r.w) <= 0.001f * (1f + want / r.h)) return p
    val fit = refitToSize(r, srcW, srcH, aspect, com.abrah.nightmare.padRuleFor(type))
    return p + mapOf("x" to "${fit.x}", "y" to "${fit.y}", "w" to "${fit.w}", "h" to "${fit.h}")
}

/**
 * ⭐ [clipParams] of [p] with the size [node]'s picture is drawn at: its own ([framingOutSize]), or, for a clip that takes its picture's
 * shape, that size and its cut ([com.abrah.nightmare.npu.WanVideoNode.followedSize]). The node showed that picture pressed into the sliders' shape.
 */
internal fun clipCut(
    node: com.abrah.nightmare.Node, type: com.abrah.nightmare.NodeType?, p: Map<String, String>, srcW: Int, srcH: Int,
): Pair<Map<String, String>, Pair<Int, Int>> {
    val wan = com.abrah.nightmare.npu.WanVideoNode
    if (node.type in com.abrah.nightmare.WAN_TYPES && p[wan.FOLLOW_PICTURE] == "true" && node.inputs["image"] != null && srcW > 0 && srcH > 0) {
        val (w, h) = wan.followedSize(p, srcW, srcH, wan.profileOf(node.type, wan.deviceArch()))
        val (x, y, cw, ch) = wan.centredFrame(srcW, srcH, w, h)
        return p + mapOf("x" to "$x", "y" to "$y", "w" to "$cw", "h" to "$ch") to (w to h)
    }
    val size = framingOutSize(node, type)
    return clipParams(node.type, p, srcW, srcH, size.first, size.second) to size
}

/** ⭐ The picture a [w] x [h] clip starts from: [src] in the crop [clipParams] gives. Both video runs send this. */
internal fun clipFrame(type: String, p: Map<String, String>, src: android.graphics.Bitmap, w: Int, h: Int): android.graphics.Bitmap {
    val c = clipParams(type, p, src.width, src.height, w, h)
    fun f(k: String, d: Float) = c[k]?.toFloatOrNull() ?: d
    return com.abrah.nightmare.CropNode.render(src, f("x", 0f), f("y", 0f), f("w", 1f), f("h", 1f), w, h, com.abrah.nightmare.CropNode.PAD_BLACK).first
}

/**
 * ⭐⭐ The framing a node gets when its MODEL is picked — the whole photo in
 * view (the user's call, 2026-09-17).
 *
 * ⚠⚠ Per [com.abrah.nightmare.PadRule]: an OUTPAINT node shows the ENTIRE photo
 * and pads the short axis (the bands become blue, generated padding); a node that
 * may NOT pad (image-to-image) takes the largest centred frame INSIDE the photo
 * instead — the user's answer to "i2i covers instead". ⚠ Pure; tested without a
 * device.
 */
fun wholePhotoFraming(
    srcW: Int, srcH: Int, aspect: Float, rule: com.abrah.nightmare.PadRule,
): CropRect {
    if (srcW <= 0 || srcH <= 0 || aspect <= 0f) return CropRect.WHOLE
    val photo = srcW.toFloat() / srcH
    val wider = photo > aspect
    val fit = rule == com.abrah.nightmare.PadRule.OUTPAINT || rule == com.abrah.nightmare.PadRule.PAD
    // ⚠ Normalised per axis: a frame `aspect` wide in PIXELS is
    // `aspect / photo` wide relative to its own height in photo fractions.
    val (w, h) = if (wider == fit) 1f to (photo / aspect) else (aspect / photo) to 1f
    return CropRect((1f - w) / 2f, (1f - h) / 2f, w, h)
}

/** Rounded, so the params a workflow stores stay short and stable. */
fun CropRect.asParams(): List<Pair<String, String>> = listOf(
    "x" to round3(x), "y" to round3(y), "w" to round3(w), "h" to round3(h),
)

/**
 * ⭐⭐ The same rect under the REFERENCE's param names
 * ([com.abrah.nightmare.SdSampler.REF_X] and friends).
 *
 * ⚠⚠ A pair of thin wrappers rather than a second geometry: one node can
 * carry a framed base AND a cropped reference, so the two rects need separate
 * storage — but they must behave identically under a drag, and two copies of
 * the clamping would stop agreeing. `CLAUDE.md`: two surfaces that must agree
 * call the same function.
 */
fun portCropRectOf(node: com.abrah.nightmare.Node, port: String): CropRect =
    com.abrah.nightmare.SnapRef.cropParams(port).map { node.params[it]?.toFloatOrNull() }
        .let { (x, y, w, h) -> CropRect(x ?: 0f, y ?: 0f, w ?: 1f, h ?: 1f).clamped() }

/** [refCropRectOf]'s other half, for the picture on [port]: Anima's second character has four of its own. */
fun CropRect.asPortParams(port: String): Map<String, String> =
    com.abrah.nightmare.SnapRef.cropParams(port).zip(listOf(x, y, w, h).map(::round3)).toMap()

fun refCropRectOf(node: com.abrah.nightmare.Node): CropRect = CropRect(
    node.params[com.abrah.nightmare.SdSampler.REF_X]?.toFloatOrNull() ?: 0f,
    node.params[com.abrah.nightmare.SdSampler.REF_Y]?.toFloatOrNull() ?: 0f,
    node.params[com.abrah.nightmare.SdSampler.REF_W]?.toFloatOrNull() ?: 1f,
    node.params[com.abrah.nightmare.SdSampler.REF_H]?.toFloatOrNull() ?: 1f,
).clamped()

fun CropRect.asRefParams(): List<Pair<String, String>> = listOf(
    com.abrah.nightmare.SdSampler.REF_X to round3(x),
    com.abrah.nightmare.SdSampler.REF_Y to round3(y),
    com.abrah.nightmare.SdSampler.REF_W to round3(w),
    com.abrah.nightmare.SdSampler.REF_H to round3(h),
)

/** ⭐ Motion transfer's driving window ([com.abrah.nightmare.npu.WanFun.VX]): rounded like [asParams]. */
fun CropRect.asVideoParams(): Map<String, String> = mapOf(
    com.abrah.nightmare.npu.WanFun.VX to round3(x),
    com.abrah.nightmare.npu.WanFun.VY to round3(y),
    com.abrah.nightmare.npu.WanFun.VW to round3(w),
    com.abrah.nightmare.npu.WanFun.VH to round3(h),
)

/** ⭐ The ControlNet picture's own region ([com.abrah.nightmare.SdSampler.CTL_X]) — [refCropRectOf]'s sibling. */
fun ctlCropRectOf(node: com.abrah.nightmare.Node): CropRect = CropRect(
    node.params[com.abrah.nightmare.SdSampler.CTL_X]?.toFloatOrNull() ?: 0f,
    node.params[com.abrah.nightmare.SdSampler.CTL_Y]?.toFloatOrNull() ?: 0f,
    node.params[com.abrah.nightmare.SdSampler.CTL_W]?.toFloatOrNull() ?: 1f,
    node.params[com.abrah.nightmare.SdSampler.CTL_H]?.toFloatOrNull() ?: 1f,
).clamped()

fun CropRect.asCtlParams(): List<Pair<String, String>> = listOf(
    com.abrah.nightmare.SdSampler.CTL_X to round3(x),
    com.abrah.nightmare.SdSampler.CTL_Y to round3(y),
    com.abrah.nightmare.SdSampler.CTL_W to round3(w),
    com.abrah.nightmare.SdSampler.CTL_H to round3(h),
)

private fun round3(v: Float) = (Math.round(v * 1000f) / 1000f).toString()

/**
 * The viewport's shape for a crop node: what its consumer demands, or the shape
 * the user chose when nothing does.
 *
 * ⚠⚠ `"source"` is the default and it means *the photo's own shape*, so an
 * unwired crop opens showing the whole picture rather than a square guess at
 * what might be wanted. The alternative — a free-form rectangle the user drags
 * the corners of — is the model this editor deliberately replaced, and having
 * both would mean two gesture languages in one view (`docs/UI.md` §5).
 */
/**
 * ⭐ The size the framing will be emitted at — `out_w`/`out_h` on `image.crop`,
 * the RENDER size on the fused sampler.
 *
 * ⚠⚠ One function because two surfaces read it: the editor sizes its viewport
 * from this and [cropAspect] shapes the frame from it. Two spellings of "what
 * size is this crop for" would eventually disagree, and the symptom is a frame
 * whose shape is not the shape of the picture it produces.
 */
/**
 * ⚠⚠⚠ **Ask the node TYPE first.** A framing view has to be the shape of
 * what the node will actually feed its encoder, and two of the three ways to
 * know that are params — `out_w`/`out_h` on a crop node, `width`/`height` on an
 * SD sampler. The **video sampler has neither**: its frame size is a property of
 * the compiled QNN context (`VideoStructure.frameSize`, 512x320) and appears in
 * no param, so this fell through to "no idea" and [cropAspect] used the source
 * photo's own aspect. The image-to-video cropper was therefore whatever shape
 * the user's photo was, and the 512x320 the sampler wants was taken by a
 * centre-crop afterwards — silently, on a frame they thought they had chosen.
 * Reported from the phone, 2026-09-15.
 *
 * ⚠ [com.abrah.nightmare.NodeType.framesTo] is where a node states it, so a
 * plugin node that frames gets the same treatment without a case added here.
 */
fun framingOutSize(
    node: com.abrah.nightmare.Node,
    type: com.abrah.nightmare.NodeType? = null,
): Pair<Int, Int> {
    type?.framesTo(node)?.let { return it }
    val ow = node.params["out_w"]?.toIntOrNull() ?: 0
    val oh = node.params["out_h"]?.toIntOrNull() ?: 0
    if (ow > 0 && oh > 0) return ow to oh
    // The sampler frames FOR its own render, so that is the size it emits at.
    val w = node.params["width"]?.toIntOrNull() ?: 0
    val h = node.params["height"]?.toIntOrNull() ?: 0
    return if (w > 0 && h > 0) w to h else 0 to 0
}

/**
 * ⭐ The part of the photo a node's result shows: its frame, or where the bars are cut away ([com.abrah.nightmare.SdSampler.keptOf])
 * the part of the frame that is photo, rounded at the render's size as the cut itself is.
 */
internal fun keptRectOf(node: com.abrah.nightmare.Node, type: com.abrah.nightmare.NodeType?): CropRect {
    val r = cropRectOf(node)
    val f = com.abrah.nightmare.SdSampler.keptOf(node.type, node.params) ?: return r
    val (w, h) = framingOutSize(node, type)
    if (w <= 0 || h <= 0) return CropRect(r.x + f.left * r.w, r.y + f.top * r.h, f.width() * r.w, f.height() * r.h)
    val k = com.abrah.nightmare.CropGeometry.photoPixels(f, w, h) ?: return r
    return CropRect(r.x + r.w * k[0] / w, r.y + r.h * k[1] / h, r.w * k[2] / w, r.h * k[3] / h)
}

fun cropAspect(
    node: com.abrah.nightmare.Node,
    srcW: Int,
    srcH: Int,
    type: com.abrah.nightmare.NodeType? = null,
): Float {
    val (ow, oh) = framingOutSize(node, type)
    if (ow > 0 && oh > 0) return ow.toFloat() / oh
    val chosen = node.params["aspect"].orEmpty()
    val parts = chosen.split(':')
    if (parts.size == 2) {
        val a = parts[0].toFloatOrNull()
        val b = parts[1].toFloatOrNull()
        if (a != null && b != null && a > 0f && b > 0f) return a / b
    }
    return if (srcW > 0 && srcH > 0) srcW.toFloat() / srcH else 1f
}
