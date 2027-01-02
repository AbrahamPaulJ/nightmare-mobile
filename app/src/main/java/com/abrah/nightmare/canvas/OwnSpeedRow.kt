package com.abrah.nightmare.canvas

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.CustomModels
import com.abrah.nightmare.Family
import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.MossSpeed
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.PromptLoras
import com.abrah.nightmare.PromptPrefix
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler

/** ⭐ The Speed-up switch of the model's ⋮ ([com.abrah.nightmare.HarnessViewModel.toggleMossSpeed]), for a node's page. ⚠ [rows]: an import's spec changes with its switch, and only these are Compose state. */
internal data class SpeedSwitch(val rows: List<com.abrah.nightmare.ui.ModelRow>, val busy: Boolean, val onToggle: (ModelSpec) -> Unit) {
    fun specOf(id: String): ModelSpec? = rows.firstOrNull { it.spec.id == id && it.installed }?.spec
}

internal val LocalSpeedSwitch = androidx.compose.runtime.compositionLocalOf<SpeedSwitch?> { null }

/** The node [LoraRow] stands on, where it is a MOSS sampler: its settings as a run reads them, and the [prompts] of the node wired into it: one, or a batch's list. */
internal data class SpeedNode(val params: Map<String, String>, val cfgs: List<Double>, val prompts: List<String>, /** The 8 Gen 1's runner draws it, with the speed-up inside its pack ([MossSpeed.ownGoes]). */ val folded: Boolean = false)

internal val LocalSpeedNode = androidx.compose.runtime.compositionLocalOf<SpeedNode?> { null }

/** ⚠ Pure. Null on every node but a MOSS sampler. */
internal fun speedNodeOf(graph: Graph, node: Node, type: NodeType?): SpeedNode? {
    val sampler = (type as? SdSampler)?.takeIf { it.family == Family.MOSS } ?: return null
    // ⚠ A node with a widget missing cannot run, but its page opens.
    val p = runCatching { sampler.effectiveParams(node) }.getOrDefault(node.params)
    val sweep = p[BatchParams.keyFor("cfg")]?.takeIf { it.isNotBlank() }?.let { BatchParams.valuesOf("cfg", it, node) }.orEmpty()
    val from = node.inputs["prompt"]?.node?.let { graph.byId[it] }
    val listed = from?.let { n -> BatchParams.armed(n, BatchParams.PROMPT)?.let { BatchParams.valuesOf(BatchParams.PROMPT, it, n) } }.orEmpty()
    return SpeedNode(
        p, sweep.ifEmpty { listOf(p["cfg"].orEmpty()) }.map { it.toDoubleOrNull() ?: 1.0 },
        listed.ifEmpty { listOf(from?.params?.get("prompt").orEmpty()) },
        folded = com.abrah.nightmare.HexMossKnobs.on(node),
    )
}

/**
 * ⭐ Under a MOSS import's LoRAs (Abraham, 2026-12-31): the app's own speed-up LoRA, its switch, and whether it goes along with the next picture.
 * ⚠ By [MossSpeed.leftOut], as the request and the run log: a speed-up named in the prompt or its prefix counts as a picked one. Where a CFG sweep or
 * a list of prompts has pictures of both kinds it says nothing. ⚠ Never on a built-in mode: that one is chosen by its mode.
 */
@Composable
internal fun OwnSpeedRow(loras: String) {
    val switch = LocalSpeedSwitch.current ?: return
    val node = LocalSpeedNode.current ?: return
    val spec = switch.specOf(node.params["model"].orEmpty())?.takeIf { it.isCustom && it.family == Family.MOSS } ?: return
    val ctx = LocalContext.current
    val steps = remember(spec) { spec.dir(ctx).let { d -> if (CustomModels.mossSpeedAvailable(d)) CustomModels.mossSpeedSteps(d) else null } } ?: return
    val prefix = remember(spec.id, PromptPrefix.changes.intValue) { PromptPrefix.get(ctx, spec.id) }
    val picked = remember(loras, node.prompts, prefix) {
        val all = node.prompts.map { PromptLoras.extract(PromptPrefix.join(prefix, it)).tags }
        val files = if (all.all { it.isEmpty() }) emptyList() else PromptLoras.files(BackendProcess.lorasDir(ctx))
        all.map { tags -> LoraSpec.parse(PromptLoras.merge(loras, tags.mapNotNull { PromptLoras.entry(it, files, negative = true) })).map { it.name to it.strength } }
    }
    val on = spec.ownLora != null
    val why = node.cfgs.flatMap { cfg -> picked.map { MossSpeed.leftOut(spec, cfg, it, node.folded) } }.distinct()
    BoolKnobRow(
        stringResource(R.string.mb_moss_speed), hint = null, checked = on, onChange = { switch.onToggle(spec) }, enabled = !switch.busy,
        note = if (!on || why.size > 1) null else when (why.single()) {
            null -> stringResource(R.string.moss_speed_on, steps)
            MossSpeed.LeftOut.PICKED -> stringResource(R.string.moss_speed_picked)
            MossSpeed.LeftOut.CFG -> stringResource(R.string.moss_speed_cfg)
        },
    )
}
