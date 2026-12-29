package com.abrah.nightmare

/**
 * ⭐⭐ "Inpaint fix" on Anima's Inpaint (the user, 2026-12-30): kohya-ss's inpainting model, which reads what lies around the hole so the painted
 * part fits it. On by default. ⚠ Never a reason to refuse a run: without its file a run is what it was, and the page offers the download.
 *
 * ⚠ The engine takes one control picture at launch: with [AnimaControl] (Depth) the fix rests, whatever the switch says.
 */
object InpaintFix {
    const val ID = "anima_inpaint_fix"
    const val PARAM = "inpaint_fix"
    /** How strongly, as the study had it; not a setting. */
    const val STRENGTH = 1.0

    /** ⭐ Whether [node] has the switch: where Pose is offered, by the same engine. ⚠ Not with Run on CPU: it is on by default and would move the run to the NPU. */
    fun offered(node: Node, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        AnimaPose.offered(node, caps) && !DitRoute.cpu(ModelCatalog.byId(node.params["model"].orEmpty()), caps)

    /** ⭐ Depth is picked: the switch is off and locked, and what it was is kept. */
    fun rests(node: Node): Boolean = AnimaControl.on((NODE_TYPES[node.type] as? SdSampler)?.family, node)

    /** The switch itself. ⚠ On for a flow that never named it. */
    fun wanted(params: Map<String, String>): Boolean = !params[PARAM].equals("false", ignoreCase = true)

    /** ⭐ Whether [node] asks for it, its file here or not. */
    fun asked(node: Node): Boolean = wanted(node.params) && offered(node) && !rests(node)

    /** ⭐ Whether a render of [node] uses it. */
    fun on(node: Node): Boolean = AnimaNets.here and AnimaNets.SCENE != 0 && asked(node)

    /** ⭐ The mark a run leaves beside where sampler [id] ran ([com.abrah.nightmare.canvas.Result.ranOn]) when it was used. */
    fun mark(id: String): String = "$id#inpaintfix"
}
