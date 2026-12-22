package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.NoteTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.waitForUpOrCancellation

// The canvas screen's dialogs: save, views, delete nodes, model swap, stop run. Split out of
// CanvasScreen.kt along top-level declarations (1.6.350).

/** ⭐ The ⓘ beside the views: what Chat, Default and Advanced each are. */
@Composable
internal fun ViewsInfoDialog(onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { com.abrah.nightmare.ui.StudioButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        title = { Text(stringResource(R.string.views_info_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for ((icon, name, body) in listOf(
                    Triple(com.abrah.nightmare.ui.NodesIcon, R.string.view_nodes, R.string.views_info_default),
                    Triple(com.abrah.nightmare.ui.GraphIcon, R.string.view_graph, R.string.views_info_advanced),
                    // ⚠ Chat last: it is optional (Settings), the other two are the app (the user's call, 2026-10-16).
                    Triple(com.abrah.nightmare.ui.AgentIcon, R.string.agent_title, R.string.views_info_chat),
                )) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(name), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(stringResource(R.string.views_info_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}


/**
 * Name it, with the name it already has.
 *
 * ⚠ Pre-populated from the workflow the canvas was opened from, and the field
 * starts SELECTED so overwriting is one keystroke and keeping it is none.
 */
@Composable
internal fun SaveWorkflowDialog(
    initial: String,
    /** ⚠ Used only when [initial] is blank — a re-save keeps its own name. */
    suggested: String = "",
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    /**
     * ⭐⭐ Why this name will not do, or null. ⚠ Checked HERE so the dialog can
     * refuse and stay open.
     */
    validate: (String) -> String? = { null },
) {
    // ⚠ The suggestion only when there is nothing to keep: re-saving an
    // existing flow must offer ITS name, or Save quietly becomes Save As.
    //
    // ⭐⭐ A [TextFieldValue] with the caret at the END, and the keyboard up on
    // open. The user's call, 2026-09-15: the box arrives pre-filled with
    // `t2i_01`, and the next thing anyone does is type — so a dialog that
    // needs a tap to focus and another to reach the end of the word is two taps
    // of nothing.
    //
    // ⚠ The caret at the END rather than a full selection, unlike the node
    // rename: a suggested name is usually kept and EXTENDED ("t2i_01" →
    // "t2i_01 harbour"), where a node's existing id is usually replaced.
    val focus = remember { FocusRequester() }
    var field by remember {
        val text = initial.ifBlank { suggested }
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    val name = field.text
    LaunchedEffect(Unit) { focus.requestFocus() }
    // ⚠⚠ **The reason this exists.** Save used to close the dialog and call the
    // view model, which set `workflowError` — a field rendered ONLY on the
    // Workflows screen. So an invalid name closed the dialog, saved nothing,
    // and said nothing anywhere the user was looking. Reported from the phone
    // as "flows with invalid names don't save at all, nothing happens",
    // 2026-09-10.
    val why = validate(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initial.isBlank()) stringResource(R.string.save_workflow)
                else stringResource(R.string.save_workflow_named, initial)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    modifier = Modifier.focusRequester(focus),
                )
                // ⚠ The rule is stated BEFORE it is broken, not only after:
                // "letters, digits, spaces, - and _ only" is not guessable, and
                // a user who has just been refused wants to know what to type,
                // not what they typed.
                if (why != null && name.isNotBlank()) {
                    Text(
                        why,
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (initial.isNotBlank() && name.trim() == initial) {
                    Text(
                        stringResource(R.string.save_replaces),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            // ⚠ Disabled while the name is refused, so "save" never does
            // nothing. A button that is enabled and silently no-ops is worse
            // than one that is visibly unavailable with the reason above it.
            StudioButton(
                onClick = { onSave(name) },
                enabled = name.isNotBlank() && why == null,
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}


/**
 * ⭐⭐ THE confirm for deleting nodes — from the run bar's selection and from the
 * inspector alike.
 *
 * ⚠⚠ They were two dialogs, titled `Delete this node?` and `Delete "id"?`, while
 * the inspector's comment claimed they matched. The design review, 2026-09-15.
 * ⚠ It NAMES them: the dialog covers the canvas, so "Delete 3 nodes?" is a
 * question the user cannot check.
 */
@Composable
internal fun ConfirmDeleteNodes(ids: List<String>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    com.abrah.nightmare.ui.ConfirmDelete(
        title = if (ids.size == 1) stringResource(R.string.canvas_delete_node_title, ids[0])
        else pluralStringResource(R.plurals.canvas_delete_nodes_title, ids.size, ids.size),
        body = if (ids.size == 1) stringResource(R.string.canvas_delete_node_body)
        else stringResource(R.string.canvas_delete_nodes_body, ids.joinToString(", ")),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * ⭐⭐⭐ **Point one sampler at another checkpoint, and say what else moves.**
 *
 * ⚠⚠ **Two radio groups, not two checkboxes**, and the difference is the
 * DEFAULT. A checkbox's unticked state is "no", so the safe default was "take
 * nothing" — which made the recommended answer the one that needed two extra
 * taps, and left the dialog saying nothing about which answer is usually right.
 * A radio pair states both answers and can recommend one. The user's call,
 * 2026-09-15: *"the options can be radio: Use model prompts (recommended)
 * (default) and use same prompt. and one more radio set for other params"*.
 *
 * ⚠⚠⚠ **Recommended means DEFAULT here, or the word is decoration.** Both
 * groups therefore default to the checkpoint's own values, which is also what
 * the top-bar picker already does (`modelRecipeRetarget`, `modelPromptRetarget`)
 * — asking for a checkpoint is asking for its published recipe. ⚠ This reverses
 * the "off by default" note of earlier the same day, and it is safe to reverse
 * precisely because the dialog now SHOWS the text it would write: the argument
 * for defaulting to "keep mine" was that a silent overwrite of a typed sentence
 * is the worst trade in the app, and nothing here is silent.
 *
 * ⚠ A family change is stated as a fact rather than a warning — every wire
 * survives it, because the two sampler types declare the same ports
 * (`docs/ARCHITECTURE.md` §5.7). What DOES change is the render size, and that
 * is the half worth saying.
 */
@Composable
internal fun ModelSwapDialog(
    swap: com.abrah.nightmare.HarnessViewModel.ModelSwap,
    onConfirm: (com.abrah.nightmare.HarnessViewModel.ModelSwap, Boolean, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    // ⭐ Seeded with the user's LAST answers ([HarnessViewModel.confirmSwap]).
    var takePrompt by remember(swap) { mutableStateOf(swap.takePromptDefault) }
    var takeRecipe by remember(swap) { mutableStateOf(swap.takeRecipeDefault) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.canvas_switch_title, swap.spec.label)) },
        text = {
            // ⚠ It scrolls (GitHub #215): an imported model's long name wraps in four places, and the last answer, "keep my steps",
            // was cut off under the buttons with no way to reach it.
            Column(
                Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                swap.fromFamily?.let { from ->
                    Text(
                        stringResource(
                            R.string.canvas_switch_family,
                            swap.spec.label,
                            swap.spec.family.label,
                            from.label,
                            swap.spec.native,
                        ),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                swap.promptNode?.let { id ->
                    SwapChoice(
                        heading = stringResource(R.string.canvas_switch_prompt_on, id),
                        takeTheirs = takePrompt,
                        onChange = { takePrompt = it },
                        theirs = stringResource(R.string.canvas_switch_use_prompts, swap.spec.label),
                        // ⚠ Both fields, because the negative is half of a
                        // checkpoint's style and is the one nobody re-reads.
                        detail = stringResource(
                            R.string.canvas_switch_prompt_detail,
                            swap.prompt,
                            swap.negative.ifBlank { stringResource(R.string.canvas_switch_no_negative) },
                        ),
                        mine = stringResource(R.string.canvas_switch_keep_prompt),
                    )
                }
                swap.recipe?.let { r ->
                    SwapChoice(
                        heading = stringResource(R.string.canvas_switch_sampling_settings),
                        takeTheirs = takeRecipe,
                        onChange = { takeRecipe = it },
                        theirs = stringResource(R.string.canvas_switch_use_settings, swap.spec.label),
                        detail = r,
                        mine = stringResource(R.string.canvas_switch_keep_settings),
                    )
                }
            }
        },
        confirmButton = {
            StudioButton(onClick = { onConfirm(swap, takeRecipe, takePrompt) }) { Text(stringResource(R.string.canvas_switch)) }
        },
        dismissButton = { StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * ⭐ "Stop this run?" (#7218), for a run past a minute ([com.abrah.nightmare.HarnessViewModel.requestCancelRun]).
 * ⚠ Not [com.abrah.nightmare.ui.ConfirmDelete]: its confirm verb is Delete by rule, and this one is Stop.
 * The same drawing otherwise: red confirm on the right, Keep running on the left.
 */
@Composable
internal fun StopRunDialog(elapsedMs: Long, onStop: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.stop_run_title)) },
        text = { Text(stringResource(R.string.stop_run_body, formatMs(elapsedMs)), style = NoteTextStyle) },
        confirmButton = {
            com.abrah.nightmare.ui.StudioDangerButton(onClick = onStop) { Text(stringResource(R.string.stop_run_confirm)) }
        },
        dismissButton = { StudioOutlinedButton(onClick = onKeep) { Text(stringResource(R.string.stop_run_keep)) } },
    )
}

/**
 * One either/or: take the checkpoint's value, or keep the one on the graph.
 *
 * ⚠ The whole row is the target, not just the button — a 20dp radio is below
 * the 48dp minimum and the label beside it is what a finger aims at.
 */
@Composable
private fun SwapChoice(
    heading: String,
    takeTheirs: Boolean,
    onChange: (Boolean) -> Unit,
    theirs: String,
    detail: String,
    mine: String,
) {
    Column {
        Text(
            heading,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SwapRadio(selected = takeTheirs, onClick = { onChange(true) }, label = theirs, detail = detail)
        SwapRadio(selected = !takeTheirs, onClick = { onChange(false) }, label = mine, detail = null)
    }
}

@Composable
private fun SwapRadio(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    detail: String?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.padding(top = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            detail?.let {
                Text(
                    it,
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
