package com.abrah.nightmare.canvas

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.SnapRef

/**
 * ⭐ Anima's or MOSS-Image's reference picture ([SnapRef]) on the node (MOSS: how strongly, the rest is Anima's alone): what is taken from it, one character or two, and how strongly. Nothing
 * without a picture wired. ⚠ A function of its own, never inlined in `NodeInspectorBody` (the inspector's body is at ART's size limit).
 *
 * How many is never stored: the wire IS the choice ([SnapRef.characters]), so it calls what the References row calls. Two wires a
 * second image node in, One takes it out again, and so does Art style, which reads one picture.
 */
@Composable
internal fun SnapRefControls(
    node: Node, type: NodeType?, onSetParam: (String, String) -> Unit,
    onAddReference: ((String, String?) -> Unit)?, onRemoveReference: ((String) -> Unit)?,
) {
    val sampler = type as? SdSampler ?: return
    val characters = SnapRef.characters(sampler.family, sampler.inpaint, node)
    if (characters == 0) return
    val style = SnapRef.style(sampler.family, sampler.inpaint, node)
    val character = stringResource(R.string.snapref_takes_character)
    val artStyle = stringResource(R.string.snapref_takes_style)
    val more = SnapRef.takesMore(sampler.family, sampler.inpaint)
    // ⚠ Not with the second port alone wired (its first cut in Advanced): the style is the first picture's.
    if (more && node.inputs[SnapRef.PORTS[0]] != null) Chooser(
        label = stringResource(R.string.snapref_takes),
        hint = stringResource(if (style) R.string.snapref_style_hint else R.string.snapref_character_hint),
        options = listOf(character, artStyle),
        current = if (style) artStyle else character,
        onPick = {
            if (it == artStyle && !style) {
                onSetParam(SnapRef.TAKES, SnapRef.STYLE)
                if (node.inputs[SnapRef.SECOND] != null) onRemoveReference?.invoke(SnapRef.SECOND)
            } else if (it == character && style) onSetParam(SnapRef.TAKES, SnapRef.CHARACTER)
        },
    )
    if (more && !style && onAddReference != null && onRemoveReference != null) {
        val one = stringResource(R.string.snapref_one)
        val two = stringResource(R.string.snapref_two)
        Chooser(
            label = stringResource(R.string.snapref_characters),
            hint = stringResource(if (characters > 1) R.string.snapref_two_hint else R.string.snapref_one_hint),
            options = listOf(one, two),
            current = if (characters > 1) two else one,
            onPick = {
                if (it == two && characters == 1) onAddReference("", null)
                else if (it == one && characters > 1) onRemoveReference(SnapRef.SECOND)
            },
        )
    }
    sampler.widgets.firstOrNull { it.name == SnapRef.STRENGTH }?.let { w ->
        SliderRow(w, node.params[w.name] ?: w.default.orEmpty(), { onSetParam(w.name, it) })
    }
}
