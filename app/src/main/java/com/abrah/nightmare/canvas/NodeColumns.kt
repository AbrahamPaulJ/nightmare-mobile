package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.isLastOutput
import com.abrah.nightmare.ui.fadingEdges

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

/** The line a node's name stands on, for [TwoColumns]; of a column's names the first. */
private val NameLine = androidx.compose.ui.layout.HorizontalAlignmentLine { a, b -> minOf(a, b) }

internal fun Modifier.nameLine(): Modifier = layout { m, c ->
    val p = m.measure(c)
    layout(p.width, p.height, mapOf(NameLine to p[androidx.compose.ui.layout.FirstBaseline])) { p.place(0, 0) }
}

/** ⚠ Two heads differ by an icon button's height at most: more is a name being typed anew, and another node's name found in its place. */
private val HEADS_DIFFER = 24.dp

/**
 * ⭐ The two columns, a thin line between them, also while a person types (the user, 2026-12-31).
 */
@Composable
internal fun TwoColumns(
    /** Its own height, told while it is measured. */
    onHeight: Density.(Int) -> Unit = {},
    first: @Composable () -> Unit, second: @Composable () -> Unit,
) {
    val line = androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant
    // ⭐ How far the first column stands under the second (or over it, below 0), so that their first names are on one line: one of them has an
    // icon button beside it and is higher. ⚠ Known after both are measured, and the first is told its height before: one pass more, then it rests.
    val lower = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.ui.layout.Layout(
        content = {
            // ⭐ At least as high as the second: what is over goes to its Prompt ([PagePart.PROMPT]).
            NodePage(Modifier, 0.dp) { first() }
            Column { second() }
        },
        modifier = Modifier.drawBehind {
            drawLine(line, Offset(size.width / 2, 4.dp.toPx()), Offset(size.width / 2, size.height - 4.dp.toPx()), 1.dp.toPx())
        },
    ) { parts, limits ->
        val wide = limits.maxWidth / 2
        val width = androidx.compose.ui.unit.Constraints.fixedWidth(wide)
        val b = parts[1].measure(width)
        val a = parts[0].measure(width.copy(minHeight = (b.height - lower.intValue).coerceAtLeast(0)))
        val (nameA, nameB) = a[NameLine] to b[NameLine]
        val none = androidx.compose.ui.layout.AlignmentLine.Unspecified
        // ⚠ While a name is typed anew ([HEADS_DIFFER]) the columns stay where they were.
        val by = (nameB - nameA).takeIf { nameA != none && nameB != none && kotlin.math.abs(it) <= HEADS_DIFFER.roundToPx() } ?: lower.intValue
        lower.intValue = by
        val (topA, topB) = by.coerceAtLeast(0) to (-by).coerceAtLeast(0)
        val height = maxOf(topA + a.height, topB + b.height)
        onHeight(height)
        layout(limits.maxWidth, height) {
            a.place(0, topA)
            b.placeRelative(limits.maxWidth - wide, topB)
        }
    }
}

/**
 * ⭐ The count of the last crop request ([CanvasState.cropRequest]) whose window has opened. The request stays in the state, and a page built
 * anew (one column made two, back from the Chat) would open the window again. ⚠ Kept by the screen and not by the page, which goes with a
 * look at the Chat.
 */
internal val LocalCropHonoured = compositionLocalOf<androidx.compose.runtime.MutableIntState?> { null }

/** ⭐ The tallest a picture may be where the window's own share ([pictureCap]) does not say it: the result column's height. */
internal val LocalPictureCap = compositionLocalOf<Dp?> { null }

/** What stands over a result's picture: its icons, and the gaps under them and under its title ([RESULT_TITLE]). */
private val OVER_PICTURE = 72.dp

/** ⭐ The title of the result beside the rest: a size smaller than upright, or it takes the picture's room. */
internal val RESULT_TITLE = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp)

/** ⭐ The right side: the result with its picture whole. Two branches put both here, one under the other. */
@Composable
internal fun ResultColumn(results: List<Node>, page: @Composable (Node, Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().padding(top = 8.dp)) {
    // ⚠ Its line by the person's font size: 1.5 of the letters, as the phone draws it.
    val title = with(androidx.compose.ui.platform.LocalDensity.current) { RESULT_TITLE.toDp() * 1.5f }
    CompositionLocalProvider(LocalPictureCap provides (maxHeight - OVER_PICTURE - title).coerceAtLeast(96.dp)) {
        if (results.size == 1) page(results.single(), true)
        else {
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll)) { results.forEach { androidx.compose.runtime.key(it.id) { page(it, false) } } }
        }
    }
}
