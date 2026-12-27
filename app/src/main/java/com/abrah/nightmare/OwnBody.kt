package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.pose.BodyMeasure
import com.abrah.nightmare.pose.BodyReader
import com.abrah.nightmare.pose.BodyShape
import com.abrah.nightmare.pose.ReadyPose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ "Keep the person's body" (`docs/POSE-BODY.md`): a ready pose on Anima gives everybody the figure's own slim build. With [PARAM] on, the
 * person is drawn once without the pose, measured ([BodyReader]), and the pose is drawn with that body ([BodyShape]).
 *
 * ⚠ The first drawing runs in the engine as it was launched for the real one: with no control picture in the request the branch is not in the
 * graph (`dit/294`), so nothing is loaded again and the memory plan is the real drawing's.
 * ⚠ It is never a result: not stored, not shown while it forms, and Finish now is not offered in it ([FinishNow.aside]).
 */
object OwnBody {

    /** ⭐ The setting, in a flow and in the Local API. */
    const val PARAM = "keep_body"

    /** How the measuring drawing is made: the node's own schedule whole, or ended early as Finish now does ([stopAfter]). */
    internal enum class Way { WHOLE, STOPPED }

    /** ⭐ Measured on 15 drawings: 10 steps ended after 4 read within 1 to 2.5 % of all 10. ⚠ A schedule of 4 steps read worse: never shorten that. */
    internal val WAY = Way.STOPPED
    /** Other counts than 10 are reckoned from it, not measured. */
    internal fun stopAfter(steps: Int): Int = if (WAY == Way.WHOLE) 0 else maxOf(4, (steps * 4 + 9) / 10)

    /** Drawings tried before the plain figure is taken, each with the seed [NEXT_SEED] further on. */
    internal const val TRIES = 3
    internal const val NEXT_SEED = 100_000

    /** ⭐ A ready pose on a person's own body. */
    class Posed(val pose: ReadyPose, val body: BodyShape)

    fun on(family: Family?, inpaint: Boolean, node: Node): Boolean =
        !inpaint && node.params[PARAM].equals("true", ignoreCase = true) && AnimaControl.kind(family, node) == SwapInputs.OPENPOSE && node.inputs["image"] == null

    /**
     * ⭐ …and [graph] wires one of the app's own ready poses into [node], known by its file's name (`readyPosePicture`): what a download is asked for
     * before a Run. ⚠ Not for a photo left behind the switch, which needs none of the tools. The run itself looks at the picture ([ReadyPose.of]).
     */
    fun asks(family: Family?, inpaint: Boolean, graph: Graph, node: Node): Boolean {
        if (!on(family, inpaint, node)) return false
        val from = node.inputs[SdSampler.CONTROL]?.node ?: return false
        val name = graph.nodes.firstOrNull { it.id == from }?.params?.get("uri").orEmpty().substringAfterLast('/').substringAfterLast('\\')
        return ReadyPose.entries.any { name.startsWith("pose_${it.name.lowercase()}_") }
    }

    /** ⭐ The first download it still needs ([NeedsDownload.tool]), or null. */
    fun missing(context: Context): String? = when {
        !com.abrah.nightmare.pose.WholeBodyPose.readsPictures(context) -> NeedsDownload.WHOLE_BODY_PICTURE
        !com.abrah.nightmare.segment.Parser.isInstalled(context) -> NeedsDownload.PARSER
        !com.abrah.nightmare.segment.Segmenter.isInstalled(context) -> NeedsDownload.SEGMENTER
        else -> null
    }

    /** What the three downloads it needs would still cost. */
    fun missingBytes(context: Context): Long =
        com.abrah.nightmare.pose.WholeBodyPose.missingBytes(context) +
            (if (com.abrah.nightmare.segment.Parser.isInstalled(context)) 0L else com.abrah.nightmare.segment.Parser.BYTES) +
            (if (com.abrah.nightmare.segment.Segmenter.isInstalled(context)) 0L else com.abrah.nightmare.segment.Segmenter.BYTES)

    private const val TAGS = "standing, arms at sides, "
    private const val WHOLE_BODY = " The whole body is visible from the head to the shoes, facing the viewer."

    /** ⚠ Pure: the prompt for the measuring drawing. The words are the measured ones: longer ones made a round woman slimmer. */
    internal fun prompt(text: String): String {
        val full = "full body, "
        val at = text.indexOf(full)
        val t = text.trimEnd()
        return if (at >= 0) (text.substring(0, at + full.length) + TAGS + text.substring(at + full.length)).trimEnd() + WHOLE_BODY
        else (if (t.isEmpty()) "" else "$t${if (t.last() in ".,") "" else ","} ") + full + TAGS.removeSuffix(", ") + "." + WHOLE_BODY
    }

    /** ⭐ The bodies measured since the app started, by everything that decides the person: null = none of the [TRIES] could be measured. */
    private val known = object : LinkedHashMap<String, BodyShape?>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BodyShape?>) = size > 32
    }

    internal fun forget() = synchronized(known) { known.clear() }

    /** ⚠ Every setting that changes the person; never the pose or how strongly it steers. */
    internal fun key(p: Map<String, String>, prompt: Value.Prompt, w: Int, h: Int, references: List<ByteArray>): String {
        val sha = java.security.MessageDigest.getInstance("SHA-256")
        fun add(s: String) { val b = s.toByteArray(); sha.update(java.nio.ByteBuffer.allocate(4).putInt(b.size).array()); sha.update(b) }
        add(prompt.positive); add(prompt.negative); add("$w $h")
        for (k in listOf("model", "seed", "steps", "cfg", "scheduler", SdSampler.SHIFT, SdSampler.LORAS, SnapRef.TAKES, SnapRef.STRENGTH)) add(p[k].orEmpty())
        for (r in references) { add("${r.size}"); sha.update(r) }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * ⭐ [picture]'s ready pose on this run's person, or null for the plain figure, said in the run log. [draw] makes one picture without the pose:
     * prompt, seed, steps and where its progress goes. ⚠ A failed drawing is the run's failure, as the real one's would be.
     */
    internal suspend fun posed(
        ctx: NodeCtx, picture: Bitmap?, p: Map<String, String>, key: String, prompt: String,
        need: (Context) -> String? = ::missing,
        read: (Context, Bitmap, (Int) -> Unit) -> BodyMeasure.Reading? = { c, b, s -> BodyReader.read(c, b, s) },
        draw: suspend (prompt: String, seed: Int, steps: Int, onProgress: (Ops.Progress) -> Unit) -> Bitmap,
    ): Posed? {
        val app = ctx.android ?: return null
        val pose = picture?.let { withContext(Dispatchers.Default) { ReadyPose.of(it) } }
        if (pose == null) {
            ctx.say(ctx.text(R.string.run_body_not_ready_pose, "keeping the person's body works with a ready pose only: the plain figure is used"))
            return null
        }
        need(app)?.let { throw NeedsDownload(it, "keeping the person's body needs its tools first (Models, Tools)") }
        synchronized(known) { if (key in known) known[key] to true else null }?.let { (body, _) ->
            ctx.say(if (body != null) ctx.text(R.string.run_body_known, "the person's body is known from an earlier run") else plainFigure(ctx))
            return body?.let { Posed(pose, it) }
        }
        val steps = p["steps"]?.toIntOrNull() ?: 10
        for (t in 0 until TRIES) {
            ctx.say(ctx.text(R.string.run_body_drawing, "drawing the person once without the pose, to measure the body"))
            val made = FinishNow.aside(stopAfter(steps)) {
                draw(prompt(prompt), seedOf(p["seed"]) + t * NEXT_SEED, steps) { ctx.onProgress(it.copy(preview = null, previewFormat = null, phase = DRAWING)) }
            }
            currentCoroutineContext().ensureActive()
            ctx.say(ctx.text(R.string.run_body_measuring, "measuring the body"))
            val scope = currentCoroutineContext()
            val reading = withContext(Dispatchers.Default) {
                read(app, made) { step -> scope.ensureActive(); ctx.onProgress(Ops.Progress(step, 3, 0L, phase = MEASURING)) }
            }
            made.recycle()
            // ⚠ A tool that would not open is not the drawing's fault: another seed changes nothing, and the next Run may try again.
            if (reading == null) { ctx.say(plainFigure(ctx)); return null }
            val body = reading.share?.takeIf { reading.ok }?.let { withContext(Dispatchers.Default) { BodyShape.of(it, reading.cloth) } }
            if (body == null) android.util.Log.i("OwnBody", "try ${t + 1}: ${reading.why}")
            if (body != null) {
                if (body.notes.isNotEmpty()) android.util.Log.i("OwnBody", body.notes.joinToString())
                synchronized(known) { known[key] = body }
                return Posed(pose, body)
            }
        }
        synchronized(known) { known[key] = null }
        ctx.say(plainFigure(ctx))
        return null
    }

    private fun plainFigure(ctx: NodeCtx) = ctx.text(R.string.run_body_not_measured, "the body could not be measured: the pose uses the plain figure")

    /** ⚠ English, as every phase ([phaseText]). */
    const val DRAWING = "drawing the person"
    const val MEASURING = "measuring"
}
