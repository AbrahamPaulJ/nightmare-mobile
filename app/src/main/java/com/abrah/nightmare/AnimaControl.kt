package com.abrah.nightmare

import android.content.Context

/**
 * ⭐⭐ Anima's ControlNet: one file that reads DEPTH, for a depth map and, drawn as a figure's depth ([com.abrah.nightmare.pose.DepthFigure]),
 * for a pose. The node has the Swap models' own knobs, panel and pictures; what differs stays in here.
 *
 * TaihoC's weights, non-commercial, so in the GitHub build alone, and fetched from the author's page at one revision, checked by
 * its SHA-256 ([ControlNetCatalog]). The engine takes them at launch ([ContextKey.control]) and a picture per render (interface 112).
 *
 * ⚠ Not with a character picture ([SnapRef]) in one render: never measured together, so refused by name.
 */
object AnimaControl {

    const val ID = "anima_control"

    /** ⚠ A picture sent to an engine launched without it fails; with it and no picture a render is what it was. */
    const val ENV = "NM_ANIMA_CONTROL"

    /** The author's own settings: how strongly, and for which share of the steps, from the first. */
    const val STRENGTH = "0.8"
    const val END = 0.5

    val inBuild: Boolean get() = !BuildConfig.PLAY

    /** ⭐ Whether an [family] node has it at all. ⚠ The NPU DiT only: the QNN Anima is a fixed graph. */
    fun takes(family: Family?, inpaint: Boolean, inBuild: Boolean = this.inBuild): Boolean = inBuild && family == Family.ANIMA_DIT && !inpaint

    /** ⭐ What [node] is steered by, [SwapInputs.NONE] for nothing. ⚠ canny too: a kind this model does not read, left by another. */
    fun kind(family: Family?, inpaint: Boolean, node: Node): String =
        node.params[SdSampler.CONTROLNET]?.takeIf { takes(family, inpaint) && it in SwapInputs.typesFor(family) } ?: SwapInputs.NONE

    fun on(family: Family?, inpaint: Boolean, node: Node): Boolean = kind(family, inpaint, node) != SwapInputs.NONE

    /** ⭐ The chips SnapRef runs on, by the same rule: our own engine on an NPU it was measured on. */
    fun runsOn(caps: DeviceProbe.Caps, hexAnima: Boolean = false): Boolean = SnapRef.runsOn(caps, hexAnima)

    /** ⭐ Whether Run stops to offer the download. */
    fun asks(family: Family, inpaint: Boolean, node: Node, caps: DeviceProbe.Caps, installed: Boolean): Boolean =
        on(family, inpaint, node) && runsOn(caps) && !installed

    fun env(context: Context): Map<String, String> = mapOf(ENV to SwapInputs.controlnetFile(context, ID).absolutePath)
}

/** ⭐ A depth picture for one Anima render: exactly the render's size, near is bright. */
class DepthControl(val png: ByteArray, val strength: Double, val end: Double = AnimaControl.END)
