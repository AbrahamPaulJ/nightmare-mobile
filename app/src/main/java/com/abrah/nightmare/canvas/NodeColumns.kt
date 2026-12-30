package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.isLastOutput
import com.abrah.nightmare.ui.fadingEdges
import com.abrah.nightmare.ui.studio

/** ⭐ A flow's nodes by their job, each list in the run's order ([nodeColumns]). */
data class NodeColumns(val inputs: List<Node>, val makers: List<Node>, val results: List<Node>, val loose: List<Node>) {
    /** ⭐ Everything but the results: the left side of a phone held sideways. */
    val left: List<Node> get() = inputs + makers + loose
}

/**
 * ⭐⭐ Which side of the Default view a node stands on when the phone is held sideways: the results at the right, always in view, the rest
 * at the left. ⚠ The first rule that fits wins: a node outside the flow is loose; the last output of its branch is a result; one that
 * brings something in ("source", or a type nobody knows with nothing wired into it) is an input; anything else makes something, an output
 * in the middle of a flow included.
 */
fun nodeColumns(workflow: Workflow, types: Map<String, NodeType>): NodeColumns {
    val loose = looseNodes(workflow.graph)
    val by = nodeStripOrder(workflow).groupBy { n ->
        val type = types[n.type]
        when {
            n.id in loose -> 3
            isLastOutput(workflow.graph, n.id) -> 2
            if (type != null) type.category == "source" else n.inputs.isEmpty() -> 0
            else -> 1
        }
    }
    return NodeColumns(by[0].orEmpty(), by[1].orEmpty(), by[2].orEmpty(), by[3].orEmpty())
}

/** ⭐ The Default view upright at its last zoom step: two columns, and under them what has the whole width. */
data class UprightColumns(val first: List<Node>, val second: List<Node>, val under: List<Node>) {
    /** ⭐ The list's row a node stands in: the two columns are one row, each node under them has its own. */
    fun rowOf(id: String): Int = under.indexOfFirst { it.id == id } + 1
}

/**
 * ⭐⭐ The steps before the output side by side, what goes in at the left and what makes at the right ([nodeColumns]); every output under
 * them in the whole width, never in a column (the user, 2026-12-30), and a loose node last. ⚠ Steps of one kind only are cut in the
 * middle, in the run's order. Null where there is no pair to set side by side, or no output.
 */
fun uprightColumns(workflow: Workflow, types: Map<String, NodeType>): UprightColumns? {
    val c = nodeColumns(workflow, types)
    if (c.results.isEmpty()) return null
    val (shown, makers) = c.makers.partition { it.type == "core.output" }
    val steps = c.inputs + makers
    if (steps.size < 2) return null
    val left = if (c.inputs.isEmpty() || makers.isEmpty()) (steps.size + 1) / 2 else c.inputs.size
    return UprightColumns(steps.take(left), steps.drop(left), shown + c.results + c.loose)
}

/**
 * ⭐ The two columns, a thin line between them. ⚠ [stacked] sets the second under the first, both in the whole width, while a person types:
 * a text box in half a phone shows three words a line. ⚠ One Layout for both: a Row turned into a Column would build the box anew and lose
 * the keyboard.
 */
@Composable
internal fun TwoColumns(stacked: Boolean, /** ⚠ Not between cards, which have edges. */ divided: Boolean, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    val line = androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant
    androidx.compose.ui.layout.Layout(
        content = {
            Column { first() }
            Column { second() }
        },
        modifier = Modifier.drawBehind {
            if (divided && !stacked) drawLine(line, Offset(size.width / 2, 4.dp.toPx()), Offset(size.width / 2, size.height - 4.dp.toPx()), 1.dp.toPx())
        },
    ) { parts, limits ->
        val wide = if (stacked) limits.maxWidth else limits.maxWidth / 2
        val (a, b) = parts.map { it.measure(androidx.compose.ui.unit.Constraints.fixedWidth(wide)) }
        layout(limits.maxWidth, if (stacked) a.height + b.height else maxOf(a.height, b.height)) {
            a.place(0, 0)
            if (stacked) b.place(0, a.height) else b.placeRelative(limits.maxWidth - wide, 0)
        }
    }
}

/** ⭐ A node too small to be worked on ([com.abrah.nightmare.ui.DefaultZoom.cards]): drawn as it is on a card of its own, whose edge says it is one thing to press; a tap anywhere on it opens it. A scroll passes through. */
@Composable
internal fun NodeCard(name: String, onOpen: () -> Unit, node: @Composable () -> Unit) {
    val open = androidx.compose.ui.res.stringResource(com.abrah.nightmare.R.string.node_card_open)
    val shape = RoundedCornerShape(com.abrah.nightmare.ui.Radius.button)
    Box(
        Modifier.fillMaxWidth().padding(3.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.studio.controlBorder, shape).padding(top = 4.dp).clearAndSetSemantics {
            contentDescription = name
            role = Role.Button
            onClick(open) { onOpen(); true }
        },
    ) {
        // ⚠ …and a hardware keyboard's Tab goes past what cannot be worked on.
        Box(Modifier.focusProperties { canFocus = false }) { node() }
        // ⚠ Over the node and not round it: what lies under it gets no touch at all, so no slider moves.
        Box(Modifier.matchParentSize().clickable(onClick = onOpen))
    }
}

/**
 * ⭐ Which crop request ([CanvasState.cropRequest]) is still to be answered. A request stays in the state after its window opened, and a
 * page drawn anew (another zoom step, a node opened from its card, back from the Chat) would open the window again.
 * ⚠ Kept by the screen and not by the page, which goes with a look at the Chat.
 */
class CropAnswered {
    private var zoom: com.abrah.nightmare.ui.DefaultZoom? = null
    private var seen = 0
    private var upTo = 0

    /** Every request the page has shown so far. ⚠ Not the state's newest: one that comes with the change itself is still to be answered. */
    fun all() { upTo = seen }

    fun open(request: Pair<String, Int>?, at: com.abrah.nightmare.ui.DefaultZoom): Pair<String, Int>? {
        if (at != zoom) { all(); zoom = at }
        seen = maxOf(seen, request?.second ?: 0)
        return request?.takeIf { it.second > upTo }
    }
}

/** ⭐ The tallest a picture may be where the window's own share ([pictureCap]) does not say it: the result column's height. */
internal val LocalPictureCap = compositionLocalOf<Dp?> { null }

/** What stands over a result's picture: its icons and the gap under them. */
private val OVER_PICTURE = 60.dp

/** ⭐ The right side: the result with its picture whole. Two branches put both here, one under the other. */
@Composable
internal fun ResultColumn(results: List<Node>, page: @Composable (Node, Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().padding(top = 8.dp)) {
    CompositionLocalProvider(LocalPictureCap provides (maxHeight - OVER_PICTURE).coerceAtLeast(96.dp)) {
        if (results.size == 1) page(results.single(), true)
        else {
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll)) { results.forEach { androidx.compose.runtime.key(it.id) { page(it, false) } } }
        }
    }
}
