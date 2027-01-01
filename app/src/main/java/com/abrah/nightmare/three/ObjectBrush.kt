package com.abrah.nightmare.three

import android.graphics.Bitmap
import com.abrah.nightmare.ContentBlocked
import com.abrah.nightmare.ContentFilter
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Family
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.OpFailure
import com.abrah.nightmare.Ops
import com.abrah.nightmare.PictureModels
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.Value

/**
 * ⭐ FLUX.2 Klein 4B as the painter of a 3D object's views (`docs/TRELLIS2.md` §8): a picture of the object as it is goes in, the same view
 * with clean colours and details comes out.
 *
 * ⚠ It calls the engine itself and not the sampler node: a fixed prompt, a LoRA, an upscale or a size the person set for their pictures has no
 * business here, and this way none can slip in.
 */
internal object ObjectBrush {
    const val MODEL = "flux2_klein_4b"
    val spec: ModelSpec get() = checkNotNull(ModelCatalog.byId(MODEL))

    /**
     * ⚠⚠ The repainting's own switch: true in builds to try, FALSE in a release until people from a photo come out well (their slants and
     * back came back as drawings with black outlines, 2027-01-01). The object's own colouring does not read it: that goes by the
     * 3D pack ([ObjectNode.coloured]).
     */
    const val REPAINTS = false

    /** ⚠ …and the 3D pack holds the painter program ([SolidEngine.paints]): a switch that could only fail is not shown. */
    internal val asBuilt: Boolean get() = REPAINTS && SolidEngine.paints(SolidEngine.PACK)

    /** [asBuilt]. Set by tests alone. */
    @Volatile
    internal var inBuild = asBuilt

    /** ⭐ Where the object itself is offered and Klein 4B EDITS, as in Image edit: an 8 Gen 3 or newer. ⚠ Below it Klein has a build, for pictures from a prompt alone. */
    fun offeredOn(caps: DeviceProbe.Caps): Boolean = inBuild && Trellis.offeredOn(caps) && spec.buildFor(caps) != null &&
        (!caps.known || caps.supportsArch(ModelCatalog.DIT_GGML_MIN_ARCH))

    /** ⭐ Settled on the PC with all five views (2027-01-01); one of them took 36 s on the S25. */
    const val SIDE = 768
    /** ⚠ Steps and sentences are the trials' own: another one is another result. */
    const val STEPS = 4
    /** ⭐ A view that was refused is painted again with the next one, then it keeps its old paint. */
    val SEEDS = listOf(42, 43, 44)

    /** What Klein is told. Only [COPY] is given the photo. ⚠ With the photo beside it a turned view comes back turned to the front. */
    enum class Words(val text: String) {
        COPY(
            "Image 1 is a blurry, smeared copy of the subject in image 2. Restore it to the full quality of image 2, with the same textures, colours and " +
                "fine details. Copy the eyes, face, hair, clothes, trims, belts, buttons and patterns from image 2. Keep the outline, pose, size and camera " +
                "of image 1 exactly. Plain light grey background, even light, no shadow."
        ),
        CLEAN(REPAIR),
        BEHIND("The subject is seen from behind: the back of the head is hair only, there is no face, no eye, no nose and no mouth in this view. $REPAIR"),
    }

    /** One picture of the object. [turn] and [tilt] in degrees, + = the viewer stands to the object's left hand. [head]: only its upper part is in the frame. */
    data class View(val name: String, val turn: Int, val tilt: Int, val words: Words, val head: Boolean = false)

    /** ⭐ In the order they are painted: the views of one group see what the groups before them laid on. ⚠ Data, not code. */
    val GROUPS: List<List<View>> = listOf(
        listOf(View("front", 0, 6, Words.COPY)),
        listOf(View("head", 0, 4, Words.COPY, head = true)),
        listOf(View("slant-left", -40, 6, Words.CLEAN), View("slant-right", 40, 6, Words.CLEAN)),
        listOf(View("back", 180, 6, Words.BEHIND)),
    )

    /**
     * ⭐ The engine all views are painted in: an edit's key, with an edit's memory budget ([com.abrah.nightmare.DitMemoryPlan.kleinEditBudget]).
     * ⚠ ONE for the whole round, whatever a view reads: another key between two views would start Klein again.
     */
    fun key(): ContextKey {
        val type = SdSampler.typeFor(Family.FLUX2, inpaint = false)
        val asked = Node(
            "paint", type, params = mapOf("model" to MODEL, "width" to "$SIDE", "height" to "$SIDE"),
            inputs = mapOf("image" to Source("view"), "reference" to Source("photo")),
        )
        return checkNotNull(NODE_TYPES.getValue(type).contextKey(asked))
    }

    /** ⭐ Klein in the 3D engine's place. ⚠ Call it once, after that program has ended. */
    suspend fun load(ctx: NodeCtx) {
        check(ctx.switchKey?.invoke(key()) == true) { "FLUX.2 Klein 4B did not start" }
    }

    /** [early]: the person ended it before its last step, so it is not what the trials judged. */
    class Painted(val picture: Bitmap, val early: Boolean)

    /** ⭐ [view] painted from [render]; [photo] is read by [Words.COPY] alone. Throws [OpFailure] when the engine gave no picture, [ContentBlocked] when the filter hides it. */
    suspend fun paint(ctx: NodeCtx, view: View, render: Bitmap, photo: Bitmap, seed: Int): Painted {
        PictureModels.releaseAll()
        val r = ctx.host.generate(
            prompt = view.words.text, negative = "", steps = STEPS, cfg = 1.0, seed = seed, width = SIDE, height = SIDE,
            // ⚠ Both as references and no start picture: that is how the trials gave them.
            imagePng = null, denoise = 1.0,
            referencePngs = listOfNotNull(render, photo.takeIf { view.words == Words.COPY }).map(ImageStore::encodePng),
            // ⚠ No live pictures: a half drawn grey view would stand over the object that is being shown.
            onProgress = { ctx.onProgress(it.copy(preview = null)) },
        )
        val made = when (r) {
            is Ops.Result.Ok -> r.value
            is Ops.Result.Err -> throw OpFailure("generate", r.code, r.body)
        }
        val picture = made.picture() ?: throw IllegalStateException("the engine's picture of the object would not decode")
        hidden(ctx, picture)?.let { throw ContentBlocked(it) }
        return Painted(picture, early = made.finished != null)
    }

    /** ⭐ The same look every picture gets ([ContentFilter.screen]). ⚠ In a store of its own: the run's holds twelve, and one more pushes out a picture of the person's. */
    private fun hidden(ctx: NodeCtx, picture: Bitmap): String? {
        val android = ctx.android ?: return null
        val own = ImageStore(1)
        return ContentFilter.screen(android, own, Value.Image(own.put(picture), picture.width, picture.height))
    }
}

private const val REPAIR =
    "Parts of this picture are sharp and finished, other parts are smeared, frayed or unfinished. Restore the bad parts to the quality of the " +
    "good parts beside them, in the same style as the rest of the picture: sharp clean edges between hair, skin, clothes and trims, even " +
    "surfaces. Keep everything else exactly as it is: the viewing angle, the turned head, the pose, the outline, the size, the eyes and all " +
    "colours. Add no new parts. Plain light grey background, even light, no shadow."
