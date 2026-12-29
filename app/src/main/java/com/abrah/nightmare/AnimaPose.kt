package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.pose.OpenPoseRender
import com.abrah.nightmare.pose.PoseBody
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ Pose in the ControlNet of Anima's Inpaint: another character in place of whoever stands in the mask, in the same pose. Two small
 * nets in one file ([AnimaPosePack]): the pose net reads a picture of a body in that pose ([PoseBody]), the scene net what lies around the hole.
 *
 * ⭐ No setting of its own: it is [SwapInputs.OPENPOSE] read from the node's own photo ([SdSampler.controlIsPhoto]), with the tile's strength.
 * ⚠ The NPU engine of interface 114 alone ([ready]): the GPU ones stay at 112 without the nets, and there a pose is the depth figure as before.
 * ⚠ Never at one launch with [AnimaControl]: the engine takes one of the two, so Depth runs without the scene net.
 */
object AnimaPose {
    const val ID = "anima_pose"
    /** ⚠ A picture of a body sent to an engine launched without it fails; with it and no picture a render is what it was. */
    const val ENV = "NM_ANIMA_LLLITE"

    /** What picking Pose writes as the tile's strength: the study's. Depth has its own ([AnimaControl.STRENGTH]). */
    const val START_STRENGTH = "1.0"
    /** The scene net's share, as the study's swaps had it; not a setting. */
    const val SCENE = 1.0
    private const val INTERFACE = 114

    /** ⭐⭐ Switches the whole thing off, row and all. ⚠ No swap was drawn on an NPU yet. */
    private const val SWAP = true

    val inBuild: Boolean get() = SWAP && AnimaControl.inBuild

    fun takes(family: Family?, inpaint: Boolean): Boolean = inBuild && inpaint && family == Family.ANIMA_DIT

    /** ⭐ Whether a render of [node] keeps a pose. Whose: [com.abrah.nightmare.pose.PosePeople], whoever stands in the mask. ⚠ A pose picture of its own is the depth figure's. */
    fun on(family: Family?, inpaint: Boolean, node: Node): Boolean =
        asked(family, inpaint, node) && readyFor(node, DeviceProbe.caps())

    /** [on], whatever this phone can do. */
    private fun asked(family: Family?, inpaint: Boolean, node: Node): Boolean =
        takes(family, inpaint) && AnimaControl.kind(family, node) == SwapInputs.OPENPOSE && SdSampler.controlIsPhoto(node)

    fun on(node: Node): Boolean = (NODE_TYPES[node.type] as? SdSampler)?.let { on(it.family, it.inpaint, node) } == true

    private fun readyFor(node: Node, caps: DeviceProbe.Caps) = ready(caps, DitRoute.hexAnima(ModelCatalog.byId(node.params["model"].orEmpty())))

    /** ⭐ Whether this phone can run it as it is set now: the chip, and that the engine in use is the one with the nets. */
    fun ready(caps: DeviceProbe.Caps, hexAnima: Boolean = false, engine: Int = DitEngine.INTERFACE): Boolean =
        AnimaControl.runsOn(caps, hexAnima) && engine >= INTERFACE

    /** ⭐ Whether [node]'s ControlNet offers Pose. */
    fun offered(node: Node, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean {
        val type = NODE_TYPES[node.type] as? SdSampler ?: return false
        return takes(type.family, type.inpaint) && readyFor(node, caps)
    }

    /** Whether Run stops to offer the download. */
    fun asks(family: Family, inpaint: Boolean, node: Node, caps: DeviceProbe.Caps, installed: Boolean): Boolean =
        on(family, inpaint, node) && ready(caps) && !installed

    /** ⭐ What picking it writes: the study's settings, where they can be seen and changed. ⚠ "Only masked" is not among them: a run with a pose never cuts. */
    private val STARTS = mapOf(SdSampler.CONTROL_STRENGTH to START_STRENGTH, "denoise" to "1.0")

    /** What the node had of [STARTS] before Pose was picked, for [left]. ⚠ No widget declares it: nobody sees it, and Reset drops it. */
    const val BEFORE = "before_pose"

    /** ⭐ [now], where Pose was just picked on [was]: the study's settings, theirs to change from then on. ⚠ Not over one set in the same edit (the Chat). */
    fun entered(was: Node?, now: Node): Node {
        if (!on(now) || BEFORE in now.params || (was != null && on(was))) return now
        val had = was?.params ?: now.params
        return now.copy(params = now.params + STARTS.filterKeys { now.params[it] == had[it] } +
            (BEFORE to STARTS.keys.joinToString(";") { "$it=${had[it].orEmpty()}" }))
    }

    /** ⭐ [now] with Pose gone, whichever way: what they had is back, but for what this same edit set. ⚠ Not for a phone that only cannot run it. */
    fun left(was: Node?, now: Node): Node {
        val kept = now.params[BEFORE] ?: return now
        if ((NODE_TYPES[now.type] as? SdSampler)?.let { asked(it.family, it.inpaint, now) } == true) return now
        var p = now.params - BEFORE
        for (part in kept.split(";")) {
            val k = part.substringBefore("="); val v = part.substringAfter("=", "")
            if (k !in STARTS || (was != null && was.params[k] != now.params[k])) continue
            p = if (v.isBlank()) p - k else p + (k to v)
        }
        return now.copy(params = p)
    }

    fun env(context: Context): Map<String, String> = mapOf(ENV to SwapInputs.controlnetFile(context, ID).absolutePath)

    /** ⚠ Pure: [points] (133 of x, y, score) moved by [to]. */
    fun moved(points: FloatArray, to: (Float, Float) -> Pair<Float, Float>): FloatArray = points.copyOf().also { p ->
        for (i in 0 until p.size / 3) to(p[i * 3], p[i * 3 + 1]).let { (x, y) -> p[i * 3] = x; p[i * 3 + 1] = y }
    }

    /**
     * ⭐ The pose net's picture of [people] on a canvas of [w] by [h], black around them; null when none was read whole enough. ⚠ More
     * than one is the later over the earlier, and not measured: the study swapped one person at a time. Blocking.
     */
    fun picture(context: Context, people: List<FloatArray>, w: Int, h: Int, mask: BooleanArray?): Bitmap? =
        together(people.mapNotNull { PoseBody.picture(context, it, w, h, mask) }, w, h)

    private fun together(drawn: List<Bitmap>, w: Int, h: Int): Bitmap? {
        if (drawn.size < 2) return drawn.firstOrNull()
        val px = IntArray(w * h) { BLACK }
        for (b in drawn) over(px, b)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** ⭐ The skeletons of [people] (in the pixels of a [w] by [h] picture), clear around them: what a person sees of the pose. The body picture is the engine's alone. */
    fun skeletons(people: List<FloatArray>, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        over(px, OpenPoseRender.renderWholeBody(people, w, h))
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private const val BLACK = 0xFF000000.toInt()

    /** What is not black of [b] onto [px], of the same size. */
    private fun over(px: IntArray, b: Bitmap) {
        val q = IntArray(px.size).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        for (i in px.indices) if (q[i] and 0xFFFFFF != 0) px[i] = q[i]
    }

    // ---- the download ----------------------------------------------------------------------------------------------

    private class Part(val url: String, val bytes: Long, val sha256: String)

    /** ⚠ Two authors' files, each at one revision, checked by its SHA-256. */
    private val SCENE_NET = Part(
        "https://huggingface.co/kohya-ss/Anima-LLLite/resolve/36ba7f2f498a1ca63cc77fc7a1298652f72d4524/anima-lllite-inpainting-v2.safetensors",
        65_772_872L, "5242e677d2be34ee70ca7c97c3b14ff5ee49838c03fc1e60ac4852a180db6ef5",
    )
    private val POSE_NET = Part(
        "https://huggingface.co/toyxyz/Anima_ControlNet-LLLite/resolve/37f3a4b6574f1dce3dfe3b5440285a39b11b3d8d/anima_3dpose_outline_7000.safetensors",
        51_133_584L, "8e2c90505c4363f74ea2deef427dd3b3f8e91ec41c40ab1955f18040fc15b708",
    )
    val DOWNLOAD: Long = SCENE_NET.bytes + POSE_NET.bytes

    /**
     * ⭐ Both nets fetched, then made into [target]; the downloads are deleted. ⚠ Checked by its size alone: a few sums in it are floats and may end
     * one step apart on another chip ([AnimaPosePack]). Blocking.
     */
    fun install(
        target: File,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
        fetch: (String, File, Long, (ModelInstaller.Progress) -> Unit, () -> Boolean) -> Unit = UpscalerCatalog::download,
    ) {
        val dir = target.absoluteFile.parentFile!!.apply { mkdirs() }
        val made = File(dir, "${target.name}.part")
        val got = ArrayList<File>()
        try {
            var before = 0L
            for ((i, p) in listOf(SCENE_NET, POSE_NET).withIndex()) {
                val f = File(dir, "${target.name}.$i.part")
                fetch(p.url, f, p.bytes, { onProgress(ModelInstaller.Progress(it.phase, before + it.done, DOWNLOAD)) }, isCancelled)
                got += f
                if (f.length() != p.bytes || !LoraInstall.matches(f, p.sha256)) {
                    f.delete()
                    throw IOException("Anima Pose: the download is damaged. Download again.")
                }
                before += p.bytes
            }
            AnimaPosePack.pack(got[0], got[1], made, { done, all -> onProgress(ModelInstaller.Progress("preparing", done, all)) }, isCancelled)
            if (made.length() != AnimaPosePack.BYTES) throw IOException("Anima Pose: made ${made.length()} bytes, expected ${AnimaPosePack.BYTES}")
            target.delete()
            if (!made.renameTo(target)) throw IOException("Anima Pose: could not be put in place")
            got.forEach { it.delete() }
        } finally { made.delete() }
    }
}
