package com.abrah.nightmare

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

// The built-in node objects (decode, load image, output, crop, mask, paste, upscale) and their picture helpers.
// Split out of Executor.kt along top-level declarations (1.6.352).

/** latent handle -> pixels. */
object VaeDecodeNode {
    suspend fun decode(
        ctx: NodeCtx,
        latentId: String,
        w: Int,
        h: Int,
        aspect: String?,
    ): Value.Image {
        return when (val r = ctx.host.vaeDecode(latentId, w, h)) {
            is Ops.Result.Ok -> {
                val full = ctx.images.decode(r.value.png)
                    ?: throw OpFailure("vae_decode", 200,
                        "returned ${r.value.png.size} B that would not decode as an image")
                val target = aspect?.let { ModelCatalog.aspectTarget(it, Res(w, h)) }
                if (target == null || (target.width == full.width && target.height == full.height)) {
                    // ⭐ The backend already hashed these pixels, so its rgb_sha
                    // IS the content address -- no reason to hash a megabyte
                    // again, and using the same id everywhere means a decode and
                    // a re-decode are interchangeable to everything downstream.
                    val id = ctx.images.put(full, png = r.value.png, id = "img_" + r.value.rgbSha)
                    return Value.Image(id, full.width, full.height)
                }
                // ⚠ Refuse rather than clamp: a target bigger than the canvas
                // means [ModelCatalog.aspectTarget] and the backend disagree,
                // and silently shrinking the crop would hide exactly the drift
                // that comment warns about.
                if (target.width > full.width || target.height > full.height) {
                    throw OpFailure("vae_decode", 200,
                        "aspect $aspect wants ${target.width}x${target.height} " +
                            "out of a ${full.width}x${full.height} canvas")
                }
                val cropped = cropCenter(full, target.width, target.height)
                // ⚠⚠ A DIFFERENT id, derived from the backend's hash plus the
                // crop. Reusing `rgb_sha` would address the uncropped frame,
                // so a graph that changed only its aspect would serve the
                // previous shape's pixels out of the image store.
                val id = ctx.images.put(
                    cropped, id = "img_" + r.value.rgbSha + "_${target.width}x${target.height}",
                )
                Value.Image(id, cropped.width, cropped.height)
            }
            is Ops.Result.Err -> throw OpFailure("vae_decode", r.code, r.body)
        }
    }
}


/**
 * ⭐ A picture from the device, as the start of a graph — **whole, and at its
 * own size.**
 *
 * ⚠⚠ It used to scale-and-centre-crop to a declared square, and that was a
 * framing decision made silently by the node that can least justify one: a
 * portrait photo lost its head before anything downstream could say otherwise,
 * and a `crop` node placed after it was choosing a framing inside a framing
 * somebody else had already imposed. ⇒ The node is deliberately DUMB now. It
 * decodes the file and hands it on; `crop` is where framing is decided, and it
 * is the node that knows what shape is wanted (`docs/UI.md` §5).
 *
 * ⚠⚠ Consequently it PROMISES NO SIZE — [outputSize] is null, because the
 * answer is "whatever the user photographed". That is what refuses a wire
 * straight into `vae_encode`, which needs an exact 512²: not because the size is
 * wrong but because nothing can say it is right.
 *
 * ⚠ NOT cacheable. The file behind a URI can change while its id does not, and
 * a graph that quietly kept rendering last week's photo would be very hard to
 * disbelieve.
 */
object LoadImageNode : NodeType {
    override val name = "core.image"
    /**
     * ⚠⚠ **`image`, not `photo`** — the user's call, 2026-09-22: *"dont call
     * it a photo node, image is the correct term"*. The node takes anything the
     * picker hands it, and a render fed into a flow from Results is not a photo.
     * ⚠ `defaultId` names NEW nodes only; a saved flow keeps the ids it has.
     */
    override val defaultId = "image"
    // ⚠ 3: pictures are decoded UPRIGHT now (EXIF orientation, `ImageStore.decode`).
    // ⚠ 4: a `drawing` layer is painted over the picture (`canvas/DrawWindow.kt`).
    override val version = "4"
    override val inputs = emptyList<Port>()
    override val outputs = listOf(Port("image", "IMAGE"))
    /** ⚠ `source`, with the prompt: it is where a flow STARTS, not a pixel op. */
    override val category = "source"
    override val cacheable = false
    override val widgets = listOf(
        // The picked picture's own copy, or its content:// address ([PickedFiles]).
        Widget("uri", "string", ""),
        // ⭐ A doodle over it: a transparent PNG (`files/drawings/`), stretched to the picture.
        Widget(DRAWING, "string", ""),
    )

    /** ⭐ The doodle layer's param — `canvas/DrawWindow.kt` writes it, [run] paints it. */
    const val DRAWING = "drawing"

    override fun contextKey(node: Node): ContextKey? = null

    /**
     * ⚠⚠ The long edge a decode is allowed to reach, and it is a memory
     * limit rather than a quality one.
     *
     * A 12 MP phone photo is ~48 MB as ARGB_8888; `ImageStore` holds a dozen
     * images and `hashPixels` copies the whole buffer to content-address it, so
     * a handful of untouched originals is an OOM rather than a slowdown. 4096 is
     * far above anything a 512² pipeline can use and far above what a finger can
     * frame, so nothing visible is lost. ⚠ Done with `inSampleSize`, so the
     * bytes are never decoded at full size in the first place.
     */
    const val MAX_EDGE = 4096

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val uri = node.str("uri")
        require(uri.isNotBlank()) { "node \"${node.id}\": no image chosen" }
        // ⚠ NOT named `android`: a local of that name shadows the `android.*`
        // package, and `android.net.Uri` then resolves against the Context.
        val platform = ctx.android
            ?: throw IllegalStateException(
                "node \"${node.id}\": loading an image needs a platform context"
            )

        val bytes = try {
            if (uri.startsWith("content://")) {
                platform.contentResolver.openInputStream(android.net.Uri.parse(uri))
                    ?.use { it.readBytes() }
                    ?: throw IllegalArgumentException("nothing to read at $uri")
            } else {
                java.io.File(uri).readBytes()
            }
        } catch (e: SecurityException) {
            // ⚠ Named, because this is what a URI outliving its permission grant
            // looks like -- a saved workflow reopened after a reboot.
            throw IllegalStateException(
                "node \"${node.id}\": no longer permitted to read $uri. Pick the image again"
            )
        }

        val decoded = ctx.images.decode(bytes, MAX_EDGE)
            ?: throw IllegalArgumentException(
                "node \"${node.id}\": $uri is not an image this device can decode"
            )
        val out = withDrawing(decoded, node.str(DRAWING))
        return Value.Image(ctx.images.put(out), out.width, out.height)
    }

    /**
     * ⭐ [picture] with the drawing at [path] painted over it, stretched to fit (the layer is the
     * picture's shape, at most 2048 long). ⚠ A missing or unreadable layer leaves the picture as
     * it is: a doodle is never a reason for a render to fail.
     */
    internal fun withDrawing(picture: android.graphics.Bitmap, path: String): android.graphics.Bitmap {
        if (path.isBlank()) return picture
        val layer = runCatching { android.graphics.BitmapFactory.decodeFile(path) }.getOrNull() ?: return picture
        val out = picture.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        android.graphics.Canvas(out).drawBitmap(
            layer, null, android.graphics.Rect(0, 0, out.width, out.height),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        layer.recycle()
        return out
    }
}

/**
 * ⭐ The end of a graph: show the picture, and optionally keep it.
 *
 * ARCHITECTURE §5.3 node 8 merges Comfy's `PreviewImage` and `SaveImage` — on a
 * phone canvas, two nodes that differ by one boolean is one node too many.
 *
 * ⚠⚠ NOT cacheable, because saving is a side effect: a cached Output would skip
 * the write on the second Run and the user would press the button twice for one
 * file.
 */
object OutputNode : NodeType {
    override val name = "image.output"
    override val version = "1"
    override val inputs = listOf(Port("image", "IMAGE"))
    // ⚠ No outputs: this is where a graph ends. It still returns its input so
    // the harness and the canvas can show what was produced.
    override val outputs = emptyList<Port>()
    override val category = "image"
    override val cacheable = false
    override val widgets = listOf(
        Widget("save", "bool", "false"),
        Widget("name", "string", "nightmare"),
    )

    override fun contextKey(node: Node): ContextKey? = null

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val image = inputs["image"] as? Value.Image
            ?: throw IllegalArgumentException(
                "node \"${node.id}\": input \"image\" is not connected"
            )
        // ⚠ `effectiveParams`, so an unset knob reads its declared default
        // rather than being false by accident. See [VideoOutputNode].
        if (!effectiveParams(node)["save"].equals("true", ignoreCase = true)) return image

        val png = ctx.images.png(image.id)
            ?: throw IllegalStateException(
                "node \"${node.id}\": image ${image.id} is no longer in the store"
            )
        val android = ctx.android
            ?: throw IllegalStateException(
                "node \"${node.id}\": saving needs a platform context and this executor has none"
            )
        ImageSaver.savePng(android, png, node.params["name"].orEmpty())
        return image
    }
}

/**
 * ⭐⭐ Framing, as pixels — the helpers every framing node uses.
 *
 * ⚠⚠ **No longer a node.** `image.crop` was deleted 2026-09-17 at the user's call:
 * no flow used it and the samplers frame their own input (§5.7). What survived is
 * what the SAMPLERS are made of — [render], the padding choices and the lock — so
 * the name stays on the one implementation of a crop rather than moving to a new
 * one. `WorkflowIo.migrateCropNodes` rebuilds a saved flow that still names one.
 *
 * ⚠ The rect is NORMALISED (0..1 of the source). Pixel coordinates would be
 * wrong the moment the same graph was pointed at a photo of a different size,
 * which is exactly what a saved workflow does.
 */
object CropNode {

    /** How the bars are filled when the picture cannot fill the frame. */
    const val PAD_BLACK = "black"

    /**
     * ⭐⭐ The picture's own edges, mirrored outwards and BLURRED.
     *
     * ⚠⚠ It replaced a hard mirror, which was the obvious thing and the wrong
     * one: a reflection meets the photo at a seam the eye goes straight to, and
     * the bars end up busier than the picture they surround. Blurred, the same
     * fill reads as depth -- it is what a phone gallery and every video player
     * put behind a letterboxed frame, for the same reason.
     *
     * ⚠ The blur is a MIRROR TILING OF A DOWNSCALED COPY, not a convolution.
     * One 64-px bitmap drawn back up through a bilinear filter is a soft, wide
     * blur for the price of a scale -- and it is a blur the CANVAS EDITOR can
     * reproduce exactly, which a RenderEffect on a hardware layer could not.
     * [CropEditor] tiles the same small bitmap, so the preview is not a lie.
     */
    const val PAD_BLUR = "blur"

    /**
     * ⭐⭐ A GREEN SCREEN — pure `#00FF00`, for an outpaint LoRA trained to
     * paint over green padding (asked for by a user, 2026-09-27). Inpaint and
     * image edit only ([SdSampler.padOptions]).
     */
    const val PAD_GREEN = "green"

    /** ⚠ Pure chroma green, the one every green-screen workflow keys on. */
    const val GREEN_RGB = 0xFF00FF00.toInt()

    /** ⚠ How wide the downscaled copy is, in pixels. Smaller is blurrier. */
    const val BLUR_SOURCE_WIDTH = 48
    const val PAD = "pad"

    /**
     * ⭐⭐ The crop is FINISHED — a tick locks it, a pencil unlocks it.
     *
     * ⚠⚠ Asked for 2026-09-15, and the reason is the drag: framing and painting
     * now share one node, so a finger meant for the mask that lands on the
     * cropper re-frames the shot and silently moves every stroke with it. A
     * lock makes "I am done framing" a thing the user can say.
     *
     * ⚠ A PARAM, not editor state: it is part of what a saved flow means, and a
     * crop that unlocked itself on reload would be a lock that protects nothing.
     */
    const val LOCKED = "crop_locked"

    /** ⚠ A ceiling on a derived-from-nothing output, so a silly rect cannot OOM. */
    const val MAX_OUT = 8192

    /**
     * ⭐⭐ The framing, as pixels — and the ONLY implementation of it.
     *
     * ⚠⚠ The fused sampler fits a photo to the model's size by calling THIS
     * (docs/ARCHITECTURE.md §5.7). Two surfaces that must agree call the same
     * function; two hand-rolled croppers stop agreeing the first time one of
     * them learns about padding (§5.6 step 4).
     *
     * @return the pixels, and the frame in SOURCE coordinates that produced them
     *   — the caller needs the second to say where the picture was cut from.
     */
    fun render(
        src: android.graphics.Bitmap,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        outW: Int,
        outH: Int,
        pad: String?,
    ): Pair<android.graphics.Bitmap, Frame> {
        // The frame in SOURCE pixels. ⚠ Floats, and they may fall outside the
        // bitmap: that is the padded case, and clamping here would silently
        // re-frame the crop rather than pad it.
        val rect = CropGeometry.frameOf(x, y, w, h, src.width, src.height)
        val (ow, oh) = CropGeometry.outputSize(outW, outH, rect, MAX_OUT)

        val bmp = android.graphics.Bitmap.createBitmap(
            ow, oh, android.graphics.Bitmap.Config.ARGB_8888,
        )
        val canvas = android.graphics.Canvas(bmp)
        // Source pixels -> output pixels.
        val m = android.graphics.Matrix().apply {
            setScale(ow / rect.width(), oh / rect.height())
            preTranslate(-rect.left, -rect.top)
        }
        val paint = android.graphics.Paint().apply { isFilterBitmap = true; isAntiAlias = true }

        if (pad == PAD_BLUR) {
            // ⭐ The picture's own edges, reflected outwards and softened.
            //
            // ⚠ A MIRROR shader rather than eight hand-placed copies: the tiling
            // is exact at every scale and there is no seam to get wrong. ⚠⚠ Over
            // a DOWNSCALED copy, which is what makes it blurred -- and the local
            // matrix therefore carries the extra scale, or the small bitmap's
            // tiles would land at a fraction of the size the source's would.
            val small = blurSource(src)
            val k = src.width.toFloat() / small.width
            paint.shader = android.graphics.BitmapShader(
                small,
                android.graphics.Shader.TileMode.MIRROR,
                android.graphics.Shader.TileMode.MIRROR,
            ).apply { setLocalMatrix(android.graphics.Matrix(m).apply { preScale(k, k) }) }
            // ⚠ Black underneath: a shader that does not quite reach a corner
            // must not leave the bitmap's own transparency there.
            canvas.drawColor(android.graphics.Color.BLACK)
            canvas.drawRect(0f, 0f, ow.toFloat(), oh.toFloat(), paint)
            // ⚠⚠ …and the picture SHARP on top of it. The blur is padding, not
            // a filter: blurring the part the user framed would be destroying
            // the thing they framed.
            canvas.drawBitmap(src, m, android.graphics.Paint(paint).apply { shader = null })
        } else {
            canvas.drawColor(if (pad == PAD_GREEN) GREEN_RGB else android.graphics.Color.BLACK)
            canvas.drawBitmap(src, m, paint)
        }
        return bmp to rect
    }
}

/**
 * ⭐ Cut a [w]x[h] rectangle from the middle of [src].
 *
 * ⚠⚠ **The same rectangle `Pipeline.hpp`'s `cropCenter` cuts**, and the offset
 * arithmetic is deliberately the C++'s: integer `(full - target) / 2`, which
 * truncates. Rounding the other way would shift the crop a pixel on every odd
 * difference — invisible in a test that checks only the SIZE, and visible as a
 * one-pixel drift against `/generate`'s output for the same request.
 *
 * ⚠ No scaling: this is a cut, not a resize. `createBitmap` with an origin is
 * the cheap path — it shares the source's pixel buffer where it can.
 */
fun cropCenter(
    src: android.graphics.Bitmap,
    w: Int,
    h: Int,
): android.graphics.Bitmap {
    if (w == src.width && h == src.height) return src
    val x = (src.width - w) / 2
    val y = (src.height - h) / 2
    return android.graphics.Bitmap.createBitmap(src, x, y, w, h)
}

/**
 * ⭐⭐ [cropCenter]'s inverse: [src] centred on a black [w]x[h] canvas.
 *
 * ⚠⚠ How a fixed-canvas family is handed a non-square picture. The backend
 * renders the whole 1024² canvas and keeps only the centred aspect rectangle
 * (`RequestParser.hpp`, `aspect_pad_inpaint`), so the picture and the mask must
 * sit in exactly that rectangle — upstream's `padBitmapToCanvas` does the same.
 * ⚠ The SAME truncating offset as [cropCenter], or the cut would come back a
 * pixel off the place it was put.
 */
fun padToCanvas(
    src: android.graphics.Bitmap,
    w: Int,
    h: Int,
): android.graphics.Bitmap {
    if (w == src.width && h == src.height) return src
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    canvas.drawColor(android.graphics.Color.BLACK)
    canvas.drawBitmap(src, ((w - src.width) / 2).toFloat(), ((h - src.height) / 2).toFloat(), null)
    return out
}

/**
 * A small copy of [src], for the blurred padding.
 *
 * ⚠ Shared with [CropEditor] through the same constant so the node and its own
 * preview blur by the same amount. ⚠ Never smaller than 1 px in either axis: a
 * very wide, very short picture rounds an axis to zero and
 * `createScaledBitmap` throws.
 */
fun blurSource(src: android.graphics.Bitmap): android.graphics.Bitmap {
    val w = CropNode.BLUR_SOURCE_WIDTH
    if (src.width <= w) return src
    val h = (src.height.toFloat() * w / src.width).toInt().coerceAtLeast(1)
    return android.graphics.Bitmap.createScaledBitmap(src, w, h, true)
}

/** Shared mask parameter names and readers used by inpaint editing and rendering. */
object MaskNode {
    /** The whole mask, as one string. ⚠ See [MaskState.encode]. */
    const val OPS = "ops"

    /**
     * ⭐⭐ Grow, in px at 512 as the slider shows it: −20…+41, default 10 — the
     * user's numbers, 2026-09-24. It acts on tapped and picked regions only
     * ([MaskState.growFrac]); negative shrinks them.
     */
    const val GROW_DEFAULT = 10f / 512f
    const val GROW_MIN = -20f / 512f
    const val GROW_MAX = 41f / 512f

    /**
     * ⭐⭐ The image id of the GENERATED picture the mask was last painted on,
     * written with every stroke (`HarnessViewModel.editCanvas`). ⚠ An inpaint
     * whose incoming picture no longer matches stops by name rather than
     * repainting the same coordinates on a different picture ([NeedsInput]).
     * Blank for a photo: a new photo already clears the painting.
     */
    const val PAINTED_ON = "painted_on"

    /** ⚠ The longest edge rasterised when nothing downstream demands a size. */
    const val NO_DEMAND_MAX_EDGE = 2048

    fun opsOf(type: String, params: Map<String, String>): String? {
        val raw = params[OPS]
        if (type !in INPAINT_TYPES) return raw
        val auto = (params[SdSampler.PICK_SELECT] ?: MaskDefaults.of(SdSampler.PICK_SELECT))
            .equals("true", ignoreCase = true)
        val picks = if (auto) pickTargets(params).map { MaskOp.Pick(it) } else emptyList()
        if (raw == null && picks.isEmpty()) return null
        // ⚠ Memoised like [MaskState.decode]: the re-ENCODE cost as much as the
        // parse, and this runs per knob per recomposition (2026-10-05).
        val key = (raw ?: "") + "\u0000" + picks.joinToString(",") { it.target }
        synchronized(opsMemo) { opsMemo[key] }?.let { return it }
        val stored = MaskState.decode(raw)
        return stored.copy(ops = picks + stored.ops.filterNot { it is MaskOp.Pick }).encode()
            .also { synchronized(opsMemo) { opsMemo[key] = it } }
    }

    private val opsMemo = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 16
    }

    /** The node's auto mask chips; Clothes until someone picks otherwise. */
    fun pickTargets(params: Map<String, String>): List<String> =
        params[SdSampler.PICK_TARGETS]?.split(',')?.filter { it.isNotBlank() }
            ?: listOf("clothes")

    /** ⭐ Will auto mask pick anything on a new photo: the switch is on AND a chip is. */
    fun masksItself(node: Node): Boolean = MaskTaps.hasPicks(stateOf(node))

    fun stateOf(node: Node): MaskState = MaskState.decode(opsOf(node.type, node.params)).copy(
        growFrac = node.params["grow"]?.toFloatOrNull() ?: GROW_DEFAULT,
        featherFrac = node.params["feather"]?.toFloatOrNull() ?: 0f,
    )


}

/** Shared pixel crop operation used by fused inpaint and detailer paths. */
object MaskCropNode {
    const val ONLY_MASKED = "only_masked"

    class Cut(
        val image: android.graphics.Bitmap,
        val mask: android.graphics.Bitmap,
        /** x, y, w, h in [src] pixels. */
        val rect: IntArray,
    )

    /**
     * ⭐⭐ "Only masked", as pixels — and the ONLY implementation of it.
     *
     * ⚠⚠ The fused sampler cuts its render window with THIS
     * (docs/ARCHITECTURE.md §5.7). The half that must never be re-typed is the
     * mask mapping: the mask is addressed in the image's NORMALISED terms, so a
     * mask rasterised at a different size cuts the same part. An image cropped
     * one way and a mask cropped another is a repaint in the wrong place, and
     * it still renders.
     */
    fun cut(
        src: android.graphics.Bitmap,
        maskBmp: android.graphics.Bitmap,
        outW: Int,
        outH: Int,
        only: Boolean,
    ): Cut {
        val rect = if (only) {
            val bounds = InpaintPixels.bounds01(maskBmp)
            InpaintCrop.compute(bounds, src.width, src.height, outW, outH)
                ?: InpaintCrop.wholeAround(bounds, src.width, src.height, outW, outH)
        } else InpaintCrop.whole(src.width, src.height, outW, outH)

        val mx = maskBmp.width.toFloat() / src.width
        val my = maskBmp.height.toFloat() / src.height
        val maskRect = intArrayOf(
            (rect[0] * mx).toInt().coerceIn(0, maskBmp.width - 1),
            (rect[1] * my).toInt().coerceIn(0, maskBmp.height - 1),
            0, 0,
        ).also {
            it[2] = (rect[2] * mx).toInt().coerceIn(1, maskBmp.width - it[0])
            it[3] = (rect[3] * my).toInt().coerceIn(1, maskBmp.height - it[1])
        }
        return Cut(
            InpaintPixels.cut(src, rect, outW, outH),
            InpaintPixels.cut(maskBmp, maskRect, outW, outH),
            rect,
        )
    }
}

/** Shared parameter name for stitching a fused inpaint result to its source photo. */
object PasteNode {
    const val STITCH = "stitch"
}

/**
 * ⭐⭐ **4x on the NPU — and the first node whose model is not the graph's.**
 *
 * ⚠⚠ It calls the backend but has NO context key, which no node did before it.
 * `/upscale` loads the weight file per request from a path and frees it after,
 * so this runs inside whichever process is already up: an upscaler in the same
 * graph as a sampler costs no relaunch (`Upscalers.kt` has the table). That is
 * exactly why [appSide] had to become its own flag — `contextKey == null` used
 * to mean "safe to run for a preview", and for this node it does not.
 *
 * ⚠⚠ The output is 4x the input in EACH axis, so a 1024² frame becomes 4096²
 * — 64 MB as ARGB, into a store that holds a dozen images. Put it last.
 *
 * ⚠ The scale factor is read from the RESPONSE rather than assumed: it is a
 * property of the weight file, and a 2x upscaler would otherwise be reported as
 * 4x by a node that never looked.
 */
object UpscaleNode : NodeType {
    /** ⚠⚠ It RENDERS, so its result belongs to `core.output` too — the rule is
     * everywhere or it is two rules ([NodeType.showsResult]). */
    override val showsResult = false

    /**
     * ⭐⭐⭐ **DELETED, 2026-09-22** — the user's call, twice: hiding it from
     * the palette was not enough while the Inpaint recipe still built one and
     * the upscale button still inserted one.
     *
     * ⚠⚠ It is out of `NODE_TYPES` entirely. A saved flow naming one is
     * REWRITTEN on load — `WorkflowIo.migrateUpscaleNodes` drops the node and
     * turns [MediaOutputNode.UPSCALE] on at the output it fed — so nothing
     * breaks and nothing is left behind.
     *
     * ⚠ The object survives because [upscaleTo] is still the ONE
     * implementation of the call, which `core.output` makes, and the migration
     * reads this node's param names off it.
     */
    override val hidden = true
    override val name = "image.upscale"
    override val version = "1"
    override val inputs = listOf(Port("image", "IMAGE"))
    override val outputs = listOf(Port("image", "IMAGE"))
    /**
     * ⚠ `edit`, beside crop — it was `generate` for having its own model, like a
     * sampler. The user's call, 2026-09-17: it is one picture in and one out
     * whatever made the picture, so it belongs with the light, family-agnostic
     * nodes in the palette's Common tab ([com.abrah.nightmare.canvas.paletteTabs]).
     */
    override val category = "edit"
    /** ⚠ Reaches the backend, so never run for a preview. [NodeType.appSide]. */
    override val appSide = false

    const val UPSCALER = "upscaler"

    /**
     * ⭐⭐ How much larger — `2x`, `3x` or `4x`, local-dream's own choice
     * (the user's ask, 2026-09-26). ⚠ The upscalers are all 4x
     * ([NATIVE_SCALE]); a smaller choice is the 4x result scaled down, as
     * upstream does it (`performUpscale`) — it caps the SIZE, not the time.
     */
    const val SCALE = "scale"

    /** How long an upscale waits for LivePortrait at work; a test waits less. */
    internal var portraitWaitMs = 15_000L
    const val NATIVE_SCALE = 4
    val SCALES = listOf("2x", "3x", "4x")

    /**
     * ⭐⭐⭐ **The longest edge an upscale may PRODUCE** — the user's call,
     * 2026-09-26, after the output node's button and auto upscale had no cap
     * at all (a 2048 px render became 8192 px). 4096 is the GPU texture limit
     * and [LoadImageNode.MAX_EDGE]; at 4x it admits a 1024 px source, which is
     * local-dream's own upscale limit.
     */
    const val MAX_OUT_EDGE = 4096

    /** The scale a `2x`/`3x`/`4x` param asks for; 4 when unreadable. */
    fun scaleOf(raw: String?): Int =
        raw?.trim()?.removeSuffix("x")?.toIntOrNull()?.coerceIn(2, NATIVE_SCALE) ?: NATIVE_SCALE

    /**
     * ⭐⭐ The largest scale up to [wanted] that keeps a [width]×[height]
     * picture within [MAX_OUT_EDGE] — or null when not even 2x fits.
     */
    fun fittingScale(width: Int, height: Int, wanted: Int): Int? =
        (wanted.coerceIn(2, NATIVE_SCALE) downTo 2).firstOrNull { maxOf(width, height) * it <= MAX_OUT_EDGE }

    override val widgets get() = listOf(
        // ⚠⚠ The OPTIONS are the INSTALLED set, so the dropdown cannot offer a
        // file that is not on the device -- and the DEFAULT is the first of
        // them.
        //
        // ⚠⚠ This comment used to say exactly that while the code read
        // `ALL.first()` and `ALL.map`, which are not the same thing: on a phone
        // with only the realistic upscaler fetched, a freshly dropped node was
        // pre-set to `upscaler_anime` and failed the instant it ran. The list is
        // a cached disk scan ([UpscalerCatalog.installedIds]) because a widgets
        // getter has no Context.
        //
        // ⚠ Falls back to [UpscalerCatalog.ALL] when nothing is installed --
        // that is a fresh install, and a control with no options at all says
        // less than one whose [run] names what to download.
        Widget(
            UPSCALER, "string",
            // ⭐ #189: the two buttons, each the model Settings chose ([UpscalerChoice]).
            UpscalerChoice.nodeDefault(),
            options = UpscalerChoice.nodeOptions,
            hintRes = R.string.hint_upscaler,
        ),
    )

    /**
     * ⚠⚠ **Null, and that is the whole point of this node.** An upscaler binds
     * nothing at launch, so it does not pin the graph to a process. A key here
     * would make every graph containing an upscaler refuse to run alongside its
     * own sampler ("needs 2 backend contexts") for no reason at all.
     */
    override fun contextKey(node: Node): ContextKey? = null

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val image = inputs["image"] as? Value.Image
            ?: throw IllegalArgumentException(
                "node \"${node.id}\": \"image\" is not connected"
            )
        val wanted = scaleOf(node.params[SCALE])
        val scale = fittingScale(image.w, image.h, wanted)
            ?: throw NeedsInput(
                "too big to upscale: ${image.w}x${image.h}. Pictures up to " +
                    "${MAX_OUT_EDGE / 2} px on the long edge only ($MAX_OUT_EDGE px after 2x)"
            )
        return upscaleTo(ctx, node.id, image, node.params[UPSCALER].orEmpty(), scale)
    }

    /**
     * ⭐⭐⭐ **Enlarge one picture — the ONE implementation.**
     *
     * ⚠⚠ Called by this node's [run] and by `core.output`'s auto-upscale
     * ([MediaOutputNode.UPSCALE]). Two copies of "find the weights, pack RGB,
     * post it, decode the reply" would be two copies that drift, and the
     * failure modes here — a missing upscaler, bytes that will not decode —
     * are exactly the ones a user needs named the same way wherever they start.
     */
    suspend fun upscaleTo(
        ctx: NodeCtx,
        nodeId: String,
        image: Value.Image,
        upscalerId: String,
        /** ⭐ 2, 3 or 4 — the upscaler's 4x result is scaled down to it. Already capped ([fittingScale]). */
        scale: Int = NATIVE_SCALE,
        /** ⭐ Inside a render: never the diffusion upscaler ([UpscalerChoice.resolve]). */
        quick: Boolean = false,
        /** ⭐ GitHub #235: 0 to 8, read by the diffusion upscaler alone ([UpscalerChoice.takesCreativity]). */
        creativity: Int = UpscalerChoice.CREATIVITY,
    ): Value.Image {
        val src = ctx.images.get(image.id)
            ?: throw IllegalStateException(
                "node \"$nodeId\": image ${image.id} is no longer in the store"
            )
        val android = ctx.android
            ?: throw IllegalStateException(
                "node \"$nodeId\": upscaling needs a platform context to find the weights"
            )
        // ⚠⚠ As every picture render does: LivePortrait runs in the app's own process and holds the NPU's memory (TG-092, an 8s Gen 3
        // whose upscalers all failed after one). ⚠ At work it cannot be closed: a face edit is over in a moment, and the upscale at a
        // long render's end waits for it; a clip is not, so then it says so. One inside a render ([quick]) goes on, as the render did.
        if (!quick) kotlinx.coroutines.withTimeoutOrNull(portraitWaitMs) {
            while (com.abrah.nightmare.portrait.LivePortrait.atWork) kotlinx.coroutines.delay(100)
        } ?: run {
            throw IllegalStateException(ctx.text(R.string.run_upscale_liveportrait_busy, "LivePortrait is still at work. Upscale again when it has finished"))
        }
        PictureModels.releaseAll()
        // ⭐⭐ THE resolve (#189): a button id runs the model Settings chose for it, falling back to its built-in.
        val spec = UpscalerChoice.resolve(android, upscalerId, quick)
        val id = spec?.id ?: upscalerId
        val path = UpscalerCatalog.pathFor(android, id)
            ?: throw IllegalArgumentException(
                "node \"$nodeId\": upscaler \"" +
                    (spec?.label ?: id) +
                    "\" is not installed. Open Models and download it"
            )
        ToolUse.mark(android, id)
        // ⭐ An ESRGAN with no engine at all fetches it here ([UpscalerCatalog.ensureEngine]); the failure is a sentence.
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                UpscalerCatalog.ensureEngine(android, spec) { job?.isActive == false }
            }
        } catch (e: java.io.IOException) {
            currentCoroutineContext().ensureActive()
            throw IllegalStateException("node \"$nodeId\": ${e.message}")
        }
        // ⚠ RAW RGB, not a PNG: /upscale takes 3*w*h uncompressed bytes.
        val rgb = rgbBytes(src)
        // ⚠ Not inside a render ([quick]): that one has said what it does.
        if (!quick) ctx.stage(ctx.text(R.string.upscale_with, "Upscaling with %1\$s…", spec?.label ?: id).removeSuffix("…"))
        ctx.log(RunFacts.add(RunFacts.Part(
            model = spec?.label ?: id,
            params = listOf("${src.width}x${src.height} to ${src.width * scale}x${src.height * scale}"),
            engine = if (path.endsWith(".bin")) QnnPack.SDK else DitEngine.pin, backend = true,
        )))
        val r = if (spec?.diffusion == true) {
            if (ctx.ownUpscaler?.invoke() != true) {
                throw IllegalStateException(
                    "node \"$nodeId\": ${spec.label} needs an engine of its own, and it could not be started here. Upscale the finished picture in Results"
                )
            }
            // ⭐ 2x is a quarter of the work; 3x is the 4x picture made smaller, as with the others.
            ctx.host.restore(rgb, src.width, src.height, path, if (scale == 2) 2 else NATIVE_SCALE, creativity, ctx.onProgress)
        } else ctx.host.upscale(rgb, src.width, src.height, path)
        return when (r) {
            is Ops.Result.Ok -> {
                val four = android_graphics_decode(r.value.jpeg)
                    ?: throw IllegalStateException(
                        "node \"$nodeId\": the upscaler returned bytes that will not decode"
                    )
                val bmp = if (four.width == src.width * scale && four.height == src.height * scale) four
                else scaledTo(four, src.width * scale, src.height * scale)
                Value.Image(ctx.images.put(bmp), bmp.width, bmp.height)
            }
            is Ops.Result.Err -> throw OpFailure("upscale", r.code, r.body)
        }
    }

    /** ⚠ A function of its own: inside [upscaleTo] a local `android` shadows the package. */
    private fun scaledTo(b: android.graphics.Bitmap, w: Int, h: Int): android.graphics.Bitmap =
        android.graphics.Bitmap.createScaledBitmap(b, w, h, true)

    /**
     * A bitmap as tightly packed RGB, the layout `/upscale` reads.
     *
     * ⚠⚠ Three bytes per pixel, NOT four. `copyPixelsToBuffer` would give
     * RGBA/ARGB and the server reads `3 * w * h` — a mismatch it catches with a
     * 400, but only after 4 MB has crossed the socket.
     */
    private fun rgbBytes(src: android.graphics.Bitmap): ByteArray {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArray(3 * w * h)
        var o = 0
        for (p in px) {
            out[o++] = ((p shr 16) and 0xFF).toByte()
            out[o++] = ((p shr 8) and 0xFF).toByte()
            out[o++] = (p and 0xFF).toByte()
        }
        return out
    }

    private fun android_graphics_decode(bytes: ByteArray): android.graphics.Bitmap? =
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}
