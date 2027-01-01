package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ⭐ The repainting of a finished 3D object (`docs/TRELLIS2.md` §8): pictures of it are painted clean by an edit model and laid back on it.
 *
 * ⚠ The object it is given is a finished result and is never written to: whatever fails in here, that one is still there.
 * ⚠ Nothing in it knows the phone: the small program ([Tool]), the edit model ([Brush]) and the face finder ([Faces]) are handed in.
 */
internal class ObjectPainter(private val tool: Tool, private val brush: Brush, private val faces: Faces, private val log: (String) -> Unit) {

    /** The painter program, one command at a time: its `@3d` lines, or an exception with the reason. */
    fun interface Tool { suspend fun run(vararg args: String): List<String> }

    interface Brush {
        /** ⭐ Once, before the first picture. ⚠ It may take the place of another engine in memory. */
        suspend fun load()
        /** Null: the person finished the picture early. ⚠ It is half painted, so the round ends there with what it has. */
        suspend fun paint(view: ObjectBrush.View, render: Bitmap, photo: Bitmap, seed: Int): Bitmap?
        /** ⭐ Out of memory again. Called when [load] was, however the round ended. */
        suspend fun free()
    }

    /** The surest face in a picture, or null: its lower edge as a part of the picture's height. */
    fun interface Faces { fun lowerEdge(picture: Bitmap): Float? }

    /** [file] null: the object stays as it was. [failed]: what stopped the round before its end, if anything did. */
    class Painted(val file: File?, val views: List<String>, val of: Int, val failed: Throwable?)

    private class FinishedEarly : Exception()

    /**
     * ⭐ [solid], which has the photo's colours already ([colour]), painted by [photo] (cut out, see-through round the object). [work] is this round's own folder. [onView]: the n-th of m is begun.
     * ⚠ Throws on a cancel alone.
     */
    suspend fun paint(solid: File, photo: Bitmap, work: File, onView: (Int, Int) -> Unit = { _, _ -> }): Painted {
        fun at(name: String) = File(work, name)
        val all = ObjectBrush.GROUPS.flatten()
        val taken = mutableListOf<String>()
        var layers = emptyList<String>()
        var laid: File? = null
        var loaded = false
        var failed: Throwable? = null
        var of = all.size
        var fade = FADE
        // ⚠ Painted, refused or not needed. A round that STOPS before this keeps nothing: another Run gives the face its own picture. A head refused
        // with every seed is as good as this object gets: the face then has the front's paint, and the other views are still worth laying on.
        var headDone = false
        try {
            val cutOut = at("cut.png").also { write(photo, it) }
            tool.run("cut", cutOut.path, at("photo.png").path).let { said ->
                var now = solid
                val plain = read(at("photo.png"))
                val photoHead = headShare(faces.lowerEdge(plain), figure(said))
                var frontHead: Float? = null
                var begun = 0
                for (group in ObjectBrush.GROUPS) {
                    // ⭐ A head of its own only for what has a face. One of the two without: both at the same share, or the crops would not fit each other.
                    val views = group.filter { !it.head || photoHead != null || frontHead != null }
                    of -= group.size - views.size
                    val both = photoHead != null && frontHead != null
                    val renders = views.associateWith { v ->
                        val frame = if (v.head) arrayOf("--head", share(if (both) frontHead!! else HEAD)) else emptyArray()
                        tool.run("render", now.path, v.name, at(v.name).path, *frame)
                    }
                    for (v in views) {
                        onView(++begun, of)
                        if (!loaded) { loaded = true; brush.load() }
                        val beside = if (v.head) {
                            tool.run("cut", cutOut.path, at("photo-head.png").path, "--head", share(if (both) photoHead!! else HEAD))
                            read(at("photo-head.png"))
                        } else plain
                        val made = taken(v, at(v.name), beside) ?: continue
                        taken += v.name
                        if (v.name == FRONT) frontHead = headShare(faces.lowerEdge(made), figure(renders.getValue(v)))
                        if (v.head) fade = faces.lowerEdge(made)?.plus(FADE_BELOW)?.coerceAtMost(1f) ?: FADE
                    }
                    // ⚠ Every later view is painted from what the front laid on.
                    check(FRONT in taken) { "the front could not be painted" }
                    val next = all.map { it.name }.filter { it in taken }.sortedBy { if (it == "head") 0 else 1 }
                    if (next == layers) { headDone = headDone || group.any { it.head }; continue }
                    val out = at("now-${next.size}.glb")
                    // ⚠ Always on the ground all views were made for, never on the one before: a view laid on twice would be painted twice.
                    tool.run("lay", solid.path, out.path, *next.map { at(it).path + if (it == "head") ":" + share(fade) else "" }.toTypedArray())
                    layers = next; now = out; laid = out
                    headDone = headDone || group.any { it.head }
                }
            }
        } catch (e: FinishedEarly) {
            log("finished early")
        } catch (e: Throwable) {
            if (cancelled(e)) throw e
            log("the repainting stopped: ${e.message ?: e.javaClass.simpleName}")
            failed = e
        } finally {
            if (loaded) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { brush.free() } }
        }
        val good = laid?.takeIf { headDone } ?: return Painted(null, emptyList(), of, failed)
        val done = at("painted.glb")
        // ⭐ Klein turns some hues; the last step brings the photo's back. Without it the painting is still good.
        val end = try { tool.run("colour", good.path, at("cut.png").path, done.path, "--only"); done.also { check(it.length() > 0) { "the painter wrote nothing" } } } catch (e: Throwable) {
            if (cancelled(e)) throw e
            log("its colours were not matched at the end: ${e.message}"); good
        }
        return Painted(end, layers, of, failed)
    }

    /** ⭐ The picture that passed, or null: painted again with each of [ObjectBrush.SEEDS], then the view keeps its old paint. */
    private suspend fun taken(v: ObjectBrush.View, stem: File, photo: Bitmap): Bitmap? {
        val render = read(File(stem.path + ".png"))
        for (seed in ObjectBrush.SEEDS) {
            val made = brush.paint(v, render, photo, seed) ?: throw FinishedEarly()
            write(made, File(stem.path + "-new.png"))
            val said = tool.run("check", stem.path, *(if (v.words == ObjectBrush.Words.COPY) arrayOf("--front") else emptyArray())).firstOrNull { it.startsWith("@3d check ") } ?: error("the painter did not say whether ${v.name} is right")
            // ⚠ An eye drawn into the hair behind a head passes every other rule. Not asked where the photo is copied: there a face that
            // was too dull to be found before its painting and is found after it is what the painting is for.
            val ghost = v.words != ObjectBrush.Words.COPY && faces.lowerEdge(made) != null && faces.lowerEdge(render) == null
            log("${v.name}, seed $seed: ${said.removePrefix("@3d check ")}${if (ghost) ", a face where none was" else ""}")
            if (number(said, "ok") == 1f && !ghost) return made
        }
        log("${v.name} keeps its old paint")
        return null
    }

    companion object {
        private const val FRONT = "front"
        /** ⭐ The head's part of the figure's height when a face was found in one of the two pictures only. */
        internal const val HEAD = .55f
        private const val FADE = .77f
        private const val BELOW = .04f
        private const val FADE_BELOW = .02f

        /** ⚠ Pure: from the top of the figure to a little below the face, as a part of its height; null without a face. [figure]: its top and bottom in the picture. */
        internal fun headShare(lowerEdge: Float?, figure: Pair<Float, Float>): Float? {
            val (top, bottom) = figure
            if (lowerEdge == null || bottom <= top) return null
            return ((lowerEdge - top) / (bottom - top) + BELOW).takeIf { it > BELOW }?.coerceAtMost(1f)
        }

        /** ⚠ Only a real cancel ends the node, as in the executor: a stray one (a timeout in a step) is that step failing, and the object is kept. */
        internal suspend fun cancelled(e: Throwable): Boolean = e is CancellationException && currentCoroutineContext()[Job]?.isActive == false

        internal fun number(line: String, key: String): Float? = line.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.toFloatOrNull()

        /** ⚠ The colouring is stopped after this and the object shown as it was made: an extra never holds a finished object back. */
        private const val COLOUR_MS = 240_000L

        /**
         * ⭐ [solid] with the photo's own colours and, where the two agree, its own pixels in front (the Output's [ObjectNode.DETAILS]).
         * [cutOut]: the PNG the 3D program read. Null: it did not work, [failed] has the reason, and [solid] is as good as it was. ⚠ Throws on a cancel alone.
         */
        suspend fun colour(tool: Tool?, solid: File, cutOut: File, out: File, limitMs: Long = COLOUR_MS, failed: (String) -> Unit = {}, log: (String) -> Unit): File? = try {
            checkNotNull(tool) { "there is no painter in this build" }
            checkNotNull(withTimeoutOrNull(limitMs) { tool.run("colour", solid.path, cutOut.path, out.path) }) { "the painter was not done after ${limitMs / 60_000} minutes" }
            out.also { check(it.length() > 0) { "the painter wrote nothing" } }
        } catch (e: Exception) {
            if (cancelled(e)) throw e
            val why = e.message ?: e.javaClass.simpleName
            log("the object keeps the colours it was made with: $why")
            failed(why)
            null
        }

        /** `@3d figure top=51 bottom=974 height=1024`, in pixels: where the object stands in the picture just made, as parts of its height. */
        internal fun figure(said: List<String>): Pair<Float, Float> {
            val l = said.firstOrNull { it.startsWith("@3d figure ") }.orEmpty()
            val high = number(l, "height")?.takeIf { it > 0 } ?: return 0f to 1f
            return (number(l, "top") ?: 0f) / high to (number(l, "bottom") ?: high) / high
        }

        /** ⚠ All its digits: rounded to three the frame moves visibly. */
        private fun share(v: Float) = v.toString()

        private fun write(b: Bitmap, to: File) = to.outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG, 100, it)) { "${to.name} could not be written" } }
        private fun read(f: File): Bitmap = checkNotNull(BitmapFactory.decodeFile(f.path)) { "${f.name} could not be read" }
    }
}
