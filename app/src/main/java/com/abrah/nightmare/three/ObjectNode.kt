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
import kotlinx.coroutines.ensureActive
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
    /** ⭐ GitHub #250: passes of each of the three drawing stages, and how many triangles the object keeps at most. At their start the run is the one it was. */
    const val STEPS = "steps"
    const val TRIANGLES = "triangles"

    /** ⭐ Its one closed fold on the page (Abraham's page stays as short as it was). */
    val FOLD = setOf(STEPS, TRIANGLES, SEED)
    /** ⭐ A switch of the OUTPUT this node feeds ([com.abrah.nightmare.MediaOutputNode]), under Post-processing (Abraham, 2027-01-01), off at the start. */
    const val REPAINT = "repaint"

    /**
     * ⭐ "Add details from image" (Abraham, 2027-01-01), the other switch there, ON at the start: the photo's colours, and its details on the front
     * ([ObjectPainter.colour]). ⚠ Absent is on: every flow made before it had the step.
     */
    const val DETAILS = "photo_details"

    /** ⭐ The Output's switches of a 3D object, in the order they work. */
    val SWITCHES = listOf(DETAILS, REPAINT)

    /** ⭐ What is done to an object after it was made, each or both. */
    data class Steps(val details: Boolean, val repaint: Boolean) {
        internal fun params() = mapOf(DETAILS to "$details", REPAINT to "$repaint")
    }

    private const val COLOURED = "_coloured"
    private const val PAINTED = "_painted"

    /** ⭐ [DETAILS] on this Output. ⚠ No such step where the 3D pack holds no painter program ([SolidEngine.paints]). */
    fun details(node: Node): Boolean = node.type == MediaOutputNode.name && !node.params[DETAILS].equals("false", ignoreCase = true) && detailsOffered

    val detailsOffered: Boolean get() = SolidEngine.PACK.let { it == null || SolidEngine.paints(it) }

    /** ⭐ What [node] asks for. */
    internal fun steps(node: Node): Steps = Steps(details(node), repaints(node))

    /** ⭐ …and what [file], made of the object in [plain], has had: by its name, so a step that failed is not claimed. */
    internal fun stepsOf(plain: String, file: String): Steps =
        File(file).nameWithoutExtension.removePrefix(File(plain).nameWithoutExtension).let { Steps(COLOURED in it, PAINTED in it) }

    /** ⭐ A switch differs between the two. */
    internal fun switched(was: Node, now: Node): Boolean = SWITCHES.any { was.params[it] != now.params[it] }

    /** ⭐ The still's side, on the node, in Results and in the Chat. */
    const val POSTER = 768

    /** ⚠ The program reads a 32 bit number: a longer seed is folded, or two that differ would make one object. */
    const val SEED_MAX = Int.MAX_VALUE

    /** ⭐ What the run line learns this node's time under: other steps are other times, and so are more pictures. */
    fun timeKey(node: Node): String = name + (if (pictures(node) == 1) "" else "+${pictures(node)}") + if (stepsFor(node) == SolidEngine.STEPS) "" else "@${stepsFor(node)}"

    /**
     * ⭐ GitHub #262: pictures of the same thing from its other sides, each optional, by how far round it was taken ("--view"). ⚠ The thing's OWN left, 90 in
     * the engine: a figure that looks at you has it on the right of its picture.
     */
    enum class Side(val port: String, val degrees: Int, @androidx.annotation.StringRes val title: Int) {
        LEFT("left", 90, R.string.object_side_left), RIGHT("right", 270, R.string.object_side_right), BACK("back", 180, R.string.object_side_back),
    }

    fun side(port: String): Side? = Side.entries.firstOrNull { it.port == port }

    /** ⭐ How many pictures [node] is made from. ⚠ Of the flow as it runs: an emptied side is still wired on the page ([com.abrah.nightmare.skipEmptyPictures]). */
    fun pictures(node: Node): Int = 1 + Side.entries.count { it.port in node.inputs }

    override val inputs = listOf(Port("image", "IMAGE")) + Side.entries.map { Port(it.port, "IMAGE") }
    override val outputs = listOf(Port("object", "OBJECT"))
    override val category = "generate"
    override val paletteName = "Image to 3D"
    override val defaultId = "object"
    override val about = "a 3D object made from pictures of it (TRELLIS.2)"
    override fun titleFor(node: Node) = paletteName

    /** ⭐ The object belongs to the Output, as a clip does. */
    override val showsResult = false
    override val widgets = listOf(
        Widget(MODEL, "string", Trellis.ID, options = listOf(Trellis.ID)),
        // ⚠ No range, as no seed has one: with it the page drew a slider.
        Widget(SEED, "int", "0", hintRes = R.string.hint_seed),
        // ⚠ Not under 12: with 8 both objects tried came out broken (one without a face, one with a loose rod, S25 Ultra).
        Widget(STEPS, "int", "${SolidEngine.STEPS}", SolidEngine.STEPS.toDouble(), SolidEngine.STEPS_MAX.toDouble(), hintRes = R.string.hint_object_steps, cutsPastMax = true),
        Widget(TRIANGLES, "int", "${SolidEngine.TRIANGLES}", 10_000.0, 300_000.0, hintRes = R.string.hint_object_triangles, step = 10_000, cutsPastMax = true),
    )

    /** ⭐ What [node] asks for: [STEPS] and [TRIANGLES], each in its range, the engine's own where it says nothing. */
    fun stepsFor(node: Node): Int = number(node, STEPS)
    internal fun trianglesFor(node: Node): Int = number(node, TRIANGLES)
    private fun number(node: Node, knob: String): Int = widgets.first { it.name == knob }.let { w ->
        (node.params[knob]?.toDoubleOrNull() ?: w.default!!.toDouble()).coerceIn(w.min!!, w.max!!).toInt()
    }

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

    /** ⭐ …and the other sides an object was made from ("left,back", [com.abrah.nightmare.RunFacts.Part.sides]), under this name of its own node's. */
    fun sidesMark(id: String) = "$id#sides"

    /** ⭐ One picture on its way to the program: [file] gets it cut out. [side] is null for the front, which is never in "--view". */
    internal class Shot<T>(val side: Side?, val picture: T, val file: File) {
        val named: String get() = "the ${side?.port ?: "front"} picture"
    }

    /** ⚠ Pure: the front first, then each side there is, its picture with its own file. */
    internal fun <T> shots(folder: File, stamp: String, front: T, sides: List<Pair<Side, T>>): List<Shot<T>> =
        listOf(Shot(null, front, File(folder, "$stamp.png"))) + sides.map { (s, p) -> Shot(s, p, File(folder, "${stamp}_${s.port}.png")) }

    /** ⚠ Pure: what "--view" gets, each file with the angle of its side. */
    internal fun views(shots: List<Shot<*>>): List<Pair<File, Int>> = shots.mapNotNull { s -> s.side?.let { s.file to it.degrees } }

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
        val sides = Side.entries.mapNotNull { s -> (inputs[s.port] as? Value.Image)?.let { v ->
            s to (ctx.images.get(v.id) ?: throw IllegalStateException("node \"${node.id}\": the picture \"${s.port}\" is no longer held. Run again"))
        } }
        // ⚠ Asked before the cut, which takes seconds and up to 1.7 GB.
        SolidEngine.ready(android)
        com.abrah.nightmare.LastUse.mark(android, Trellis.ID)
        val seed = seedFor(node.params[SEED])
        ctx.log("seed $seed")
        val folder = File(android.cacheDir, "solid").apply { mkdirs() }
        dropOldPictures(folder)
        val shots = shots(folder, "$OURS${System.nanoTime()}", photo, sides)
        val picture = shots.first().file
        try {
            withContext(Dispatchers.Default) {
                for (shot in shots) {
                    // ⚠ A cut takes seconds and cannot be stopped: a Cancel waits for one, not for all four.
                    ensureActive()
                    val cut = ObjectCut.of(android, shot.picture, if (shots.size == 1) "the picture" else shot.named) { ctx.freeEngine?.let { free -> runBlocking { free() } } }
                    shot.file.outputStream().use { check(cut.compress(Bitmap.CompressFormat.PNG, 100, it)) { "the cut out picture could not be written" } }
                }
            }
            val made = SolidEngine.make(android, picture, seed, stepsFor(node), trianglesFor(node), views(shots), ctx.stretch, ctx.onProgress)
            // ⚠ A phone whose OpenGL refuses still keeps its object: the picture it was made from stands for it.
            val still = objectStill(made.file, POSTER) ?: photo
            picture.renameTo(cutOf(made.file))
            return Value.Object(made.file.absolutePath, made.triangles, still.width, still.height, ctx.images.put(still, id = objectPosterId(made.file)))
        } finally {
            shots.forEach { it.file.delete() }
        }
    }

    /**
     * ⭐ [plain] as the Output [node] hands it on: with the photo's details and repainted, where it asks for that ([steps]), else as it is. The object is
     * a node's finished value by then: it is on the page already, it stays when the person cancels, and a second Run with its seed does these steps
     * without making it again.
     */
    suspend fun finished(ctx: NodeCtx, node: Node, plain: Value.Object): Value.Object {
        val android = ctx.android
        if (android == null) return plain
        val want = steps(node)
        val made = File(plain.path)
        var file = made
        if (want.details) coloured(ctx, android, made, cutOf(made))?.let { file = it }
        if (want.repaint) repainted(ctx, android, file, cutOf(made))?.let { file = it }
        if (file == made) return plain
        val seen = objectStill(file, POSTER) ?: ctx.images.get(plain.posterId) ?: return plain.copy(path = file.absolutePath)
        return plain.copy(path = file.absolutePath, w = seen.width, h = seen.height, posterId = ctx.images.put(seen, id = objectPosterId(file)))
    }

    /**
     * ⭐ [made] in the photo's colours ([ObjectPainter.colour]) as a file beside it, which stays: the switch goes between the two. Null when that
     * fails, and the person is told why, as of a repainting. ⚠ No step at all where the 3D [pack] holds no painter program ([SolidEngine.paints]).
     */
    internal suspend fun coloured(
        ctx: NodeCtx, android: android.content.Context, made: File, picture: File, pack: com.abrah.nightmare.music.MusicEngine.Pack? = SolidEngine.PACK,
    ): File? {
        if (pack != null && !SolidEngine.paints(pack)) return null
        val to = File(made.parentFile, made.nameWithoutExtension + COLOURED + ".glb")
        if (to.length() > 0) return to
        ctx.onProgress(Ops.Progress(0, 0, 0L, phase = "finishing the 3D object"))
        val work = File(made.parentFile, "$OURS${System.nanoTime()}_colour").apply { mkdirs() }
        var why = "its file could not be moved: is the storage full?"
        try {
            val out = SolidEngine.holding(android) {
                ObjectPainter.colour(SolidEngine.painter(android, work, pack), made, picture, File(work, "coloured.glb"), failed = { why = it }, log = ctx.log)
            }
            if (out?.renameTo(to) == true) return to
            // ⚠ The next Run tries again.
            ctx.dontCache()
            ctx.failed(ctx.text(R.string.run_object_no_details, "The details of the image were not added to the 3D object: %1\$s", why))
            return null
        } finally { work.deleteRecursively() }
    }

    /** ⭐ [made] painted ([ObjectPainter]), as a file beside it, or null: it stays as it is, and the person is told why. ⚠ Throws on a cancel alone. */
    private suspend fun repainted(ctx: NodeCtx, android: android.content.Context, made: File, cut: File): File? {
        // ⚠ Named as this start's pictures are, so what a killed app leaves goes with them ([dropOldPictures]).
        val work = File(made.parentFile, "$OURS${System.nanoTime()}_paint").apply { mkdirs() }
        try {
            // ⚠ A Run on the canvas has asked already; another way in has not.
            check(ObjectBrush.spec.installed(android)) { "it needs ${ObjectBrush.spec.label}: download it in Models" }
            check(DitEngine.isInstalled(android)) { "it needs the DiT engine: download it in Models" }
            check(PartDetector.isInstalled(android)) { "it needs ${PartDetector.LABEL}: download it in Models, Tools" }
            val cutOut = checkNotNull(BitmapFactory.decodeFile(cut.path)) { "the picture it was made from is no longer held" }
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
                if (r.file == null) ctx.failed(ctx.text(R.string.run_object_not_repainted, "The 3D object was not repainted: %1\$s", why))
                else ctx.failed(ctx.text(R.string.run_object_repainted_part, "The repainting of the 3D object stopped: %1\$s. What was painted is kept", why))
            }
            val kept = File(made.parentFile, made.nameWithoutExtension + PAINTED + ".glb")
            return r.file?.let { f -> if (!f.renameTo(kept)) f.copyTo(kept, overwrite = true); kept }
        } catch (e: Exception) {
            if (ObjectPainter.cancelled(e)) throw e
            ctx.dontCache()
            ctx.failed(ctx.text(R.string.run_object_not_repainted, "The 3D object was not repainted: %1\$s", e.message ?: e.javaClass.simpleName))
            return null
        } finally {
            work.deleteRecursively()
        }
    }
}
