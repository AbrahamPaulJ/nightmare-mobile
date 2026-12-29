package com.abrah.nightmare.canvas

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
            Column(Modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll)) { results.forEach { page(it, false) } }
        }
    }
}
