package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// ⭐⭐ Typing on the Default view's page (the user, 2026-12-31: "i want to directly type regardless of however zoomed out"): the page keeps its
// size, its columns and every height, and only scrolls until the line typed in stands above the keyboard. ⚠ Until 1.6.494 it went to 80 % and
// set its columns under each other, and that also closed the window whose keyboard it was ([pageKeyboard]).

/** ⭐ Whether another window (a dialog, a menu) has the page's place. ⚠ Not before the page has had it once: a screen just made has no focus yet. */
@Composable
internal fun pageCovered(): Boolean {
    val here = LocalWindowInfo.current.isWindowFocused
    val seen = remember { booleanArrayOf(false) }
    if (here) seen[0] = true
    return seen[0] && !here
}

/** ⚠ How long a window's keyboard has to be gone after it, or to be the page's own again. */
private const val KEYBOARD_LEAVES_MS = 600L

/**
 * ⭐ The keyboard as the page knows it: its own only. ⚠ Android tells the page of the keyboard of a window over it too, and the page moved
 * behind the full-screen prompt. While it is covered the page keeps the height it had, and after that until the keyboard has settled.
 */
@Composable
internal fun pageKeyboard(): WindowInsets {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val covered = pageCovered()
    var held by remember { mutableStateOf<Int?>(null) }
    if (covered && held == null) held = Snapshot.withoutReadObservation { ime.getBottom(density) }
    LaunchedEffect(covered) {
        val was = held
        if (!covered && was != null) {
            withTimeoutOrNull(KEYBOARD_LEAVES_MS) { snapshotFlow { ime.getBottom(density) }.first { it == was } }
            held = null
        }
    }
    return remember(ime) {
        object : WindowInsets {
            override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getTop(density: Density) = 0
            override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getBottom(density: Density) = held ?: ime.getBottom(density)
        }
    }
}

/** ⭐ A row of the page stays built while a window opened from it is over it, wherever the page is turned to: built anew, it would close the window. */
@Composable
internal fun KeptWhileCovered() {
    val row = LocalPinnableContainer.current ?: return
    if (pageCovered()) DisposableEffect(row) {
        val pin = row.pin()
        onDispose { pin.release() }
    }
}

/** ⭐ The height from before the keyboard, while [typing]: what is inside does not shrink, the keyboard stands in front of its end. */
@Composable
internal fun Modifier.heldHeight(typing: () -> Boolean): Modifier {
    val last = remember { intArrayOf(0) }
    return layout { m, c ->
        if (!typing() || last[0] == 0) last[0] = c.maxHeight
        val high = maxOf(last[0], c.maxHeight)
        val p = m.measure(c.copy(minHeight = minOf(c.minHeight, high), maxHeight = high))
        layout(p.width, minOf(p.height, c.maxHeight)) { p.place(0, 0) }
    }
}

/**
 * ⭐ What a text box offers while it is typed in (tags, weights, Back), as a line of the page's own above the keyboard, in the phone's size. ⚠ In
 * two columns only: under its box it made that box higher, and the negative's moved the prompt over it. Null everywhere else: it stands under the box.
 */
internal class TypingBar {
    var tools by mutableStateOf<(@Composable () -> Unit)?>(null)
}

internal val LocalTypingBar = compositionLocalOf<TypingBar?> { null }

/** ⭐ Hands [tools] to the page as long as [show]. ⚠ Two boxes change over in one step: the one left takes away only its own. */
@Composable
internal fun TypingTools(show: Boolean, tools: @Composable () -> Unit) {
    val bar = LocalTypingBar.current
    if (bar == null || !show) return
    val mine = remember { arrayOfNulls<Any>(1) }
    SideEffect { mine[0] = tools; bar.tools = tools }
    DisposableEffect(bar) { onDispose { if (bar.tools === mine[0]) bar.tools = null } }
}

@Composable
internal fun TypingBarLine(bar: TypingBar, side: Dp) {
    bar.tools?.let { tools -> Column(Modifier.fillMaxWidth().padding(horizontal = side, vertical = 2.dp)) { tools() } }
}

/**
 * ⭐ The prompt box open in the whole screen ([PromptFullScreen]), kept by the page and not by its box: a box built anew (the phone turned in two
 * columns, another step) took the window and what was typed in it with it. [at]: node and knob, a line each.
 */
internal class PromptEditor(at: MutableState<String?>) {
    var at by at

    /** The box's own way to write, while there is one. */
    var write: ((String) -> Unit)? = null
}

/** ⚠ Null in a node's page on its own: there the button keeps its window itself. */
internal val LocalPromptEditor = compositionLocalOf<PromptEditor?> { null }

@Composable
internal fun rememberPromptEditor(): PromptEditor {
    // ⚠ This flow's: starter flows share their node ids, and Done would write the old words into the one that opened under the window.
    val at = rememberSaveable(PromptFlow.opened) { mutableStateOf<String?>(null) }
    return remember(at) { PromptEditor(at) }
}

@Composable
internal fun PromptEditorWindow(editor: PromptEditor, workflow: Workflow, types: Map<String, com.abrah.nightmare.NodeType>, onSetParam: (String, String, String) -> Unit) {
    val at = editor.at ?: return
    val (id, name) = at.split("\n", limit = 2)
    // ⚠ Its node went while it was open: there is nothing left to write to, and a later node of that name must not open it.
    val node = workflow.graph.byId[id]
    if (node == null) { LaunchedEffect(at) { editor.at = null }; return }
    androidx.compose.runtime.key(at) {
        PromptFullScreen(
            name.localizedKnobLabel(), node.params[name] ?: types[node.type]?.widgets?.firstOrNull { it.name == name }?.default.orEmpty(),
            onDone = { text -> editor.at = null; editor.write?.invoke(text) ?: onSetParam(id, name, text) },
            onCancel = { editor.at = null },
        )
    }
}
