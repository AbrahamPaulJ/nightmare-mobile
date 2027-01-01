package com.abrah.nightmare.three

import android.graphics.Bitmap
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Port
import com.abrah.nightmare.Value
import com.abrah.nightmare.Widget
import com.abrah.nightmare.clipSeedOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

/**
 * ⭐⭐ Image to 3D: a picture in, a 3D object out ([SolidEngine], TRELLIS.2). The background goes first, by the app's own remover ([ObjectCut]).
 * ⚠ A program of its own, no backend and no context key, as Music ([com.abrah.nightmare.music.MusicNode]).
 */
object ObjectNode : NodeType {
    override val name = "object.sample"
    override val version = "1"
    const val MODEL = "model"
    const val SEED = "seed"

    /** ⭐ The still's side, on the node, in Results and in the Chat. */
    const val POSTER = 768

    /** ⚠ The program reads a 32 bit number: a longer seed is folded, or two that differ would make one object. */
    const val SEED_MAX = Int.MAX_VALUE

    override val inputs = listOf(Port("image", "IMAGE"))
    override val outputs = listOf(Port("object", "OBJECT"))
    override val category = "generate"
    override val paletteName = "Image to 3D"
    override val defaultId = "object"
    override val about = "a 3D object made from one picture (TRELLIS.2)"
    override fun titleFor(node: Node) = paletteName

    /** ⭐ The object belongs to the Output, as a clip does. */
    override val showsResult = false
    override val widgets = listOf(
        Widget(MODEL, "string", Trellis.ID, options = listOf(Trellis.ID)),
        Widget(SEED, "int", "0", min = 0.0, max = SEED_MAX.toDouble(), hint = "0 = a new one every Run. Type the seed shown on the node to get that one back."),
    )

    /** ⭐ A Model value by its name. */
    fun modelLabel(id: String?): String = if (id.isNullOrBlank() || id == Trellis.ID) Trellis.LABEL else id

    private const val PICTURE = "picture_"

    /** ⚠ This start of the app: another run of it may wait for its turn with its picture written. */
    private val OURS = PICTURE + System.currentTimeMillis() + "_"

    /** ⭐ The cut out photos of an app that was killed in the middle: a person's own picture does not stay behind. */
    internal fun dropOldPictures(folder: File, ours: String = OURS) =
        folder.listFiles { f -> f.name.startsWith(PICTURE) && !f.name.startsWith(ours) }.orEmpty().forEach { it.delete() }

    override fun contextKey(node: Node): ContextKey? = null

    /** ⚠ Pure: [text] as the program reads it. */
    internal fun seedFor(text: String?): Long = clipSeedOf(text).let { if (it <= SEED_MAX) it else (it and SEED_MAX.toLong()).coerceAtLeast(1) }

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val src = inputs["image"] as? Value.Image
            ?: throw IllegalArgumentException("node \"${node.id}\": \"image\" is not connected. Wire the picture to make an object of")
        val android = ctx.android ?: throw IllegalStateException("Image to 3D needs the app")
        val photo = ctx.images.get(src.id)
            ?: throw IllegalStateException("node \"${node.id}\": the picture is no longer held. Run again")
        // ⚠ Asked before the cut, which takes seconds and up to 1.7 GB.
        SolidEngine.ready(android)
        val seed = seedFor(node.params[SEED])
        ctx.log("seed $seed")
        val folder = File(android.cacheDir, "solid").apply { mkdirs() }
        dropOldPictures(folder)
        val picture = File(folder, "$OURS${System.nanoTime()}.png")
        try {
            withContext(Dispatchers.Default) {
                val cut = ObjectCut.of(android, photo) { ctx.freeEngine?.let { free -> runBlocking { free() } } }
                picture.outputStream().use { check(cut.compress(Bitmap.CompressFormat.PNG, 100, it)) { "the cut out picture could not be written" } }
            }
            val made = SolidEngine.make(android, picture, seed, ctx.onProgress)
            // ⚠ A phone whose OpenGL refuses still keeps its object: the picture it was made from stands for it.
            val still = objectStill(made.file, POSTER) ?: photo
            return Value.Object(made.file.absolutePath, made.triangles, still.width, still.height, ctx.images.put(still, id = objectPosterId(made.file)))
        } finally {
            picture.delete()
        }
    }
}
