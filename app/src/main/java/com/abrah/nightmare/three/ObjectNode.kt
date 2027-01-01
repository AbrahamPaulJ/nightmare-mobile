package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitEngine
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Ops
import com.abrah.nightmare.Port
import com.abrah.nightmare.R
import com.abrah.nightmare.RunFacts
import com.abrah.nightmare.Value
import com.abrah.nightmare.Widget
import com.abrah.nightmare.canvas.Doing
import com.abrah.nightmare.clipSeedOf
import com.abrah.nightmare.detail.PartDetector
import com.abrah.nightmare.text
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
    /** ⭐ A switch of the OUTPUT this node feeds ([com.abrah.nightmare.MediaOutputNode]), under Post-processing (Abraham, 2027-01-01), off at the start. */
    const val REPAINT = "repaint"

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
        // ⚠ No range, as no seed has one: with it the page drew a slider.
        Widget(SEED, "int", "0", hintRes = R.string.hint_seed),
    )

    /** ⭐ A Model value by its name. */
    fun modelLabel(id: String?): String = if (id.isNullOrBlank() || id == Trellis.ID) Trellis.LABEL else id

    private const val PICTURE = "picture_"

    /** ⚠ This start of the app: another run of it may wait for its turn with its picture written. */
    private val OURS = PICTURE + System.currentTimeMillis() + "_"

    /** ⭐ The cut out photos of an app that was killed in the middle: a person's own picture does not stay behind. */
    internal fun dropOldPictures(folder: File, ours: String = OURS) =
        folder.listFiles { f -> f.name.startsWith(PICTURE) && !f.name.startsWith(ours) }.orEmpty().forEach { it.deleteRecursively() }

    /** ⭐ How many views were painted ("5/5"), in the run's record under this name of the Output's ([com.abrah.nightmare.RunFacts.Part.painted]), for Info. */
    fun paintedMark(id: String) = "$id#painted"

    /** ⭐ The Output [node] asks for it and this phone can ([ObjectBrush.offeredOn]): a flow from another phone runs here without. */
    fun repaints(node: Node, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        node.type == MediaOutputNode.name && node.params[REPAINT].equals("true", ignoreCase = true) && ObjectBrush.offeredOn(caps)

    /** ⭐ …and it is fed by an object: what a Run asks before it starts. */
    fun repaints(graph: com.abrah.nightmare.Graph, node: Node, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        repaints(node, caps) && graph.byId[node.inputs["media"]?.node]?.type == name

    /** ⭐ The cut out picture an object was made from, kept beside it for its repainting: the switch turned on later paints the same object. */
    internal fun cutOf(glb: File) = File(glb.parentFile, glb.nameWithoutExtension + ".png")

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
        com.abrah.nightmare.LastUse.mark(android, Trellis.ID)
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
            val made = coloured(ctx, android, SolidEngine.make(android, picture, seed, ctx.onProgress), picture)
            // ⚠ A phone whose OpenGL refuses still keeps its object: the picture it was made from stands for it.
            val still = objectStill(made.file, POSTER) ?: photo
            picture.renameTo(cutOf(made.file))
            return Value.Object(made.file.absolutePath, made.triangles, still.width, still.height, ctx.images.put(still, id = objectPosterId(made.file)))
        } finally {
            picture.delete()
        }
    }

    /**
     * ⭐ [plain] as the Output [node] hands it on: repainted where it asks for that, else as it is. The object is a node's finished value by then: it is on
     * the page already, it stays when the person cancels, and a second Run with its seed paints without making it again.
     */
    suspend fun finished(ctx: NodeCtx, node: Node, plain: Value.Object): Value.Object {
        val android = ctx.android
        if (android == null || !repaints(node)) return plain
        val file = repainted(ctx, android, File(plain.path)) ?: return plain
        val seen = objectStill(file, POSTER) ?: ctx.images.get(plain.posterId) ?: return plain.copy(path = file.absolutePath)
        return plain.copy(path = file.absolutePath, w = seen.width, h = seen.height, posterId = ctx.images.put(seen, id = objectPosterId(file)))
    }

    /**
     * ⭐ [made] in the photo's colours ([ObjectPainter.colour]), whatever the Output's switch says; as it is when that fails, and the log says why.
     * ⚠ No step at all where the 3D [pack] holds no painter program ([SolidEngine.paints]).
     */
    internal suspend fun coloured(
        ctx: NodeCtx, android: android.content.Context, made: Solid, picture: File, pack: com.abrah.nightmare.music.MusicEngine.Pack? = SolidEngine.PACK,
    ): Solid {
        if (pack != null && !SolidEngine.paints(pack)) return made
        ctx.onProgress(Ops.Progress(0, 0, 0L, phase = "finishing the 3D object"))
        val to = File(made.file.parentFile, made.file.nameWithoutExtension + "_coloured.glb")
        val work = File(made.file.parentFile, "$OURS${System.nanoTime()}_colour").apply { mkdirs() }
        try {
            val out = SolidEngine.holding(android) {
                ObjectPainter.colour(SolidEngine.painter(android, work, pack), made.file, picture, File(work, "coloured.glb"), log = ctx.log)
            } ?: return made
            if (!out.renameTo(to)) return made
            made.file.delete()
            return made.copy(file = to, bytes = to.length())
        } finally { work.deleteRecursively() }
    }

    /** ⭐ [made] painted ([ObjectPainter]), as a file beside it, or null: it stays as it is, and the person is told why. ⚠ Throws on a cancel alone. */
    private suspend fun repainted(ctx: NodeCtx, android: android.content.Context, made: File): File? {
        // ⚠ Named as this start's pictures are, so what a killed app leaves goes with them ([dropOldPictures]).
        val work = File(made.parentFile, "$OURS${System.nanoTime()}_paint").apply { mkdirs() }
        try {
            // ⚠ A Run on the canvas has asked already; another way in has not.
            check(ObjectBrush.spec.installed(android)) { "it needs ${ObjectBrush.spec.label}: download it in Models" }
            check(DitEngine.isInstalled(android)) { "it needs the DiT engine: download it in Models" }
            check(PartDetector.isInstalled(android)) { "it needs ${PartDetector.LABEL}: download it in Models, Tools" }
            val cutOut = checkNotNull(BitmapFactory.decodeFile(cutOf(made).path)) { "the picture it was made from is no longer held" }
            val tool = SolidEngine.painter(android, work) ?: error("this build has no painter")
            val brush = object : ObjectPainter.Brush {
                override suspend fun load() = ObjectBrush.load(ctx)
                override suspend fun paint(view: ObjectBrush.View, render: Bitmap, photo: Bitmap, seed: Int) =
                    ObjectBrush.paint(ctx, view, render, photo, seed).let { if (it.early) { ctx.dontCache(); null } else it.picture }
                override suspend fun free() { ctx.freeEngine?.invoke() }
            }
            val faces = ObjectPainter.Faces { b -> PartDetector.detect(android, b, PartDetector.Part.FACE)?.maxByOrNull { it.score }?.let { it.y2 / b.height } }
            val r = SolidEngine.holding(android) {
                withContext(Dispatchers.Default) {
                    ObjectPainter(tool, brush, faces, ctx.log).paint(made, cutOut, work) { n, of -> ctx.part(Doing.Counted.What.VIEW, n, of) }
                }
            }
            if (r.file != null) RunFacts.add(RunFacts.Part(model = ObjectBrush.spec.label, modelId = ObjectBrush.MODEL, params = listOf("repainted ${r.views.size} of ${r.of} views"), painted = "${r.views.size}/${r.of}"))
            r.failed?.let {
                ctx.dontCache()
                val why = it.message ?: it.javaClass.simpleName
                if (r.file == null) ctx.note(ctx.text(R.string.run_object_not_repainted, "The 3D object was not repainted: %1\$s", why))
                else ctx.note(ctx.text(R.string.run_object_repainted_part, "The repainting of the 3D object stopped: %1\$s. What was painted is kept", why))
            }
            val kept = File(made.parentFile, made.nameWithoutExtension + "_painted.glb")
            return r.file?.let { f -> if (!f.renameTo(kept)) f.copyTo(kept, overwrite = true); kept }
        } catch (e: Exception) {
            if (ObjectPainter.cancelled(e)) throw e
            ctx.dontCache()
            ctx.note(ctx.text(R.string.run_object_not_repainted, "The 3D object was not repainted: %1\$s", e.message ?: e.javaClass.simpleName))
            return null
        } finally {
            work.deleteRecursively()
        }
    }
}
