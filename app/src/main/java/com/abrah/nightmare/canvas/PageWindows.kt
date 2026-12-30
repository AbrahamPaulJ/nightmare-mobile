package com.abrah.nightmare.canvas

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.abrah.nightmare.Node

/**
 * ⭐⭐ The windows opened from a node's page (the whole-screen prompt, Describe, Enhance, the dice's question, a batch, LoRAs, MOSS Layout, the
 * picture editors and Edit face), kept
 * by the page and not by the knob they open from. ⚠ A knob built anew (the phone turned in two columns, another step, a row scrolled away) took
 * its window and what was typed in it with it. The knob hands its window over with [OnPage]; [PageWindowsHost] draws it, in one place, turned or not.
 */
internal class PageWindows {
    internal class Held(val node: String, val what: String) {
        /** ⚠ The last one its knob gave stays when the knob goes; the next knob's goes on with the same state. */
        var content by mutableStateOf<(@Composable (Node?) -> Unit)?>(null)
        var pictured: (() -> Boolean)? = null
    }

    val all = mutableStateListOf<Held>()
    private val states = mutableMapOf<Pair<String, String>, Any>()

    /**
     * ⭐ The node whose picture is being edited in a window. Turned, the page goes to it ([NodeInspector]): only its own row knows the picture
     * and what is painted on it, and a page built anew stands on another step.
     */
    val picture: String? get() = all.firstOrNull { it.pictured?.invoke() == true }?.node

    fun put(node: String, what: String, pictured: (() -> Boolean)?, content: @Composable (Node?) -> Unit) {
        val held = all.firstOrNull { it.node == node && it.what == what } ?: Held(node, what).also { all += it }
        held.pictured = pictured
        held.content = content
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> state(node: String, what: String, make: () -> T): T = states.getOrPut(node to what, make) as T

    fun take(node: String, what: String) { all.removeAll { it.node == node && it.what == what } }

    fun forget(node: String) {
        all.removeAll { it.node == node }
        states.keys.removeAll { it.first == node }
    }
}

/** ⚠ Null where a knob is drawn without its page: its window is then its own. */
internal val LocalPageWindows = compositionLocalOf<PageWindows?> { null }

/** ⭐ The LoRA files' count of changes as the page has it: a file added from the open list shows in it, its row there or not. */
internal val LocalLoraEpoch = compositionLocalOf<Int?> { null }

/** Whose prompt box this is, node and knob ([PerPromptBox]). */
internal val LocalPromptBox = compositionLocalOf<Pair<String, String>?> { null }

/** ⚠ This flow's: starter flows share their node ids, and a window of the old one would write into the one that opened under it. */
@Composable
internal fun rememberPageWindows(): PageWindows = remember(PromptFlow.opened) { PageWindows() }

/** What a knob and its window share, for as long as the page has the window. */
@Composable
internal fun <T : Any> rememberOnPage(node: String?, what: String, make: () -> T): T {
    val page = LocalPageWindows.current
    return remember(page, node, what) { if (page == null || node == null) make() else page.state(node, what, make) }
}

/** ⭐ Hands [content], a window with all it remembers, to the page. It is given its node as it is NOW: the knob may be gone, and what it knew is old. */
@Composable
internal fun OnPage(
    node: String?, what: String,
    /** For a window on the node's picture: whether it is open ([PageWindows.picture]). */
    pictured: (() -> Boolean)? = null,
    content: @Composable (Node?) -> Unit,
) {
    val page = LocalPageWindows.current
    if (page == null || node == null) content(null) else SideEffect { page.put(node, what, pictured, content) }
}

/** ⚠ The knob is there and its window has nothing to show (the picture went): said here, or the page keeps the last one, and stays on its node. */
@Composable
internal fun OffPage(node: String, what: String) {
    val page = LocalPageWindows.current
    if (page != null) SideEffect { page.take(node, what) }
}

@Composable
internal fun PageWindowsHost(page: PageWindows, workflow: Workflow) {
    val nodes = workflow.graph.byId
    // ⚠ Its node went while a window was open: there is nothing left to write to, and a later node of that name must not open it.
    val gone = page.all.map { it.node }.filter { it !in nodes }.distinct()
    if (gone.isNotEmpty()) SideEffect { gone.forEach(page::forget) }
    for (w in page.all) {
        val node = nodes[w.node] ?: continue
        key(w.node, w.what) { w.content?.invoke(node) }
    }
}

/** ⭐ What an icon in a prompt box's border asks of its window: to open, and whether there is something to undo. */
internal class WindowTap {
    var open: () -> Unit = {}
    var undo by mutableStateOf(false)
}
