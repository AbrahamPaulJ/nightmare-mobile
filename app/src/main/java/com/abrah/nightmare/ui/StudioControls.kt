package com.abrah.nightmare.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.awaitCancellation
import kotlin.math.roundToInt

/**
 * ⭐⭐⭐ **THE buttons** (the review, 2026-10-22; `docs/UI.md` §8.9a). Every screen calls these,
 * never Material's `Button` / `OutlinedButton` / `TextButton` / `FilledTonalButton` directly.
 *
 * ⚠⚠ Why wrappers and not the theme: in material3 1.3.1 a button's shape is the FULL-corner
 * token, which `MaterialTheme.shapes` cannot reach, so ~145 buttons were pills beside 15
 * hand-set 12dp rectangles on the same screens. And Material colours a text or outlined
 * button's LABEL with `primary`, a FILL colour that is 3.41:1 on a dialog.
 *
 * ⇒ Same parameters as Material's, so a call site changes only its name; different
 * DEFAULTS: [Radius.button] corners, the three heights below (a
 * caller's own `height` still wins, it is applied first), and
 * [StudioColors.accentText] for violet labels. ⚠ Destructive is RED, never violet:
 * [StudioDangerButton], or an outlined one with `colors = dangerOutlinedColors()`.
 */
private val ControlShape = RoundedCornerShape(Radius.button)

/** ⭐ Material 3 style ([LocalMaterial3]): Expressive's pill, whose corners tighten while it is pressed. */
@Composable
private fun controlShapes(shape: Shape?) = if (shape == null) ButtonDefaults.shapes() else ButtonDefaults.shapes(shape = shape)

/**
 * ⭐⭐ **The three heights** (the user, 2026-12-29: 48dp "looked really bulky"), by role, the same role the same everywhere:
 * a page's one main action (Run, Keep), an ordinary button, and a compact one in a row of controls, level with the chips.
 * ⚠ They are what is DRAWN: Compose gives a tap up to 24dp from the middle to the nearest button ([OwnTarget]), so the reach
 * stays 48dp where there is room and the buttons do not move apart. ⚠ Least heights: a large font grows the button.
 */
private val MainHeight = 40.dp
private val ButtonHeight = 36.dp
private val CompactHeight = 32.dp

private val ButtonPadding = PaddingValues(horizontal = 16.dp)
private val CompactPadding = PaddingValues(horizontal = 12.dp)

/** ⚠ A caller's own padding decides the sides only: 8dp over and under the label would make every button 36dp or more. */
@Composable
private fun PaddingValues.flat(): PaddingValues {
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    return PaddingValues(start = calculateStartPadding(dir), end = calculateEndPadding(dir), top = 4.dp, bottom = 4.dp)
}

/** ⚠ Violet Studio's greyed-out button: material3 1.5 made its label dimmer ("Save", "Running") and its fill fainter. */
@Composable
private fun ButtonColors.violet(filled: Boolean): ButtonColors {
    val on = MaterialTheme.colorScheme.onSurface
    return copy(
        disabledContainerColor = if (filled) on.copy(alpha = 0.12f) else disabledContainerColor,
        disabledContentColor = on.copy(alpha = 0.38f),
    )
}

/** ⚠ A label too long for one line (large font, Russian) stood at the left of its button. */
private fun centred(content: @Composable RowScope.() -> Unit): @Composable RowScope.() -> Unit = {
    val row = this
    ProvideTextStyle(TextStyle(textAlign = TextAlign.Center)) { row.content() }
}

/** ⭐ The primary action: a violet fill, white label. One per surface. */
@Composable
fun StudioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonPadding,
    interactionSource: MutableInteractionSource? = null,
    main: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val m = modifier.heightIn(min = if (main) MainHeight else ButtonHeight)
    OwnTarget {
        if (LocalMaterial3.current) Button(onClick, controlShapes(shape), m, enabled, colors, elevation, border, contentPadding.flat(), interactionSource, centred(content))
        else Button(onClick, m, enabled, shape ?: ControlShape, colors.violet(filled = true), elevation, border, contentPadding.flat(), interactionSource, centred(content))
    }
}

/** ⭐ The secondary action: an edge with 3:1 contrast and a violet label. */
@Composable
fun StudioOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.studio.accentText),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = BorderStroke(
        1.dp,
        MaterialTheme.studio.controlBorder.let { if (enabled) it else it.copy(alpha = 0.38f) },
    ),
    contentPadding: PaddingValues = ButtonPadding,
    interactionSource: MutableInteractionSource? = null,
    main: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val m = modifier.heightIn(min = if (main) MainHeight else ButtonHeight)
    OwnTarget {
        if (LocalMaterial3.current) OutlinedButton(onClick, controlShapes(shape), m, enabled, colors, elevation, border, contentPadding.flat(), interactionSource, centred(content))
        else OutlinedButton(onClick, m, enabled, shape ?: ControlShape, colors.violet(filled = false), elevation, border, contentPadding.flat(), interactionSource, centred(content))
    }
}

/**
 * ⭐ The compact action: a button inside a row of controls (Change, Files, Reveal, Stop). [CompactHeight],
 * the chips' own: these sit in rows, and node sheets already take too much height (the user, 2026-10-17).
 *
 * ⚠⚠ CONTAINED: the same 3:1 edge as [StudioOutlinedButton]. Every button in the app has a container
 * (the user's call, 2026-10-23); a bare violet word beside a filled button read as a missed migration.
 * Changed HERE, not at the call sites, so no new one can be bare.
 */
@Composable
fun StudioTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.studio.accentText),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = BorderStroke(
        1.dp,
        MaterialTheme.studio.controlBorder.let { if (enabled) it else it.copy(alpha = 0.38f) },
    ),
    contentPadding: PaddingValues = CompactPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val m = modifier.heightIn(min = CompactHeight)
    OwnTarget {
        if (LocalMaterial3.current) OutlinedButton(onClick, controlShapes(shape), m, enabled, colors, elevation, border, contentPadding.flat(), interactionSource, centred(content))
        else OutlinedButton(onClick, m, enabled, shape ?: ControlShape, colors.violet(filled = false), elevation, border, contentPadding.flat(), interactionSource, centred(content))
    }
}

/** ⭐ A tonal fill (`secondaryContainer`): a selected or emphasised secondary. */
@Composable
fun StudioTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonPadding,
    interactionSource: MutableInteractionSource? = null,
    main: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val m = modifier.heightIn(min = if (main) MainHeight else ButtonHeight)
    OwnTarget {
        if (LocalMaterial3.current) FilledTonalButton(onClick, controlShapes(shape), m, enabled, colors, elevation, border, contentPadding.flat(), interactionSource, centred(content))
        else FilledTonalButton(onClick, m, enabled, shape ?: ControlShape, colors.violet(filled = true), elevation, border, contentPadding.flat(), interactionSource, centred(content))
    }
}

/** ⭐ A destructive confirm: the error fill with its own `onError` label (6.9:1, not white's 2.5). */
@Composable
fun StudioDangerButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = StudioButton(
    onClick, modifier, enabled,
    colors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
    ),
    content = content,
)

/** ⭐ A red TEXT action (Delete in a row or menu). */
@Composable
fun dangerTextColors(): ButtonColors = dangerOutlinedColors()

/** ⭐ A red OUTLINED action: a dialog's destructive button that is not its confirm ("Open anyway" over unsaved edits). */
@Composable
fun dangerOutlinedColors(): ButtonColors =
    ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)

/**
 * ⭐⭐ A dialog with THREE or more buttons, all of them in the confirm slot: the FIRST is the main action and takes the full
 * width, the others share the rows under it, as many beside each other as their labels fit (the user, 2026-12-29: four full
 * rows in Info were "really bulky"). A long label (Russian, a large font) takes a row of its own instead of being cut.
 *
 * ⚠⚠ Never a plain `Row` of them inside one slot: three contained buttons do not fit a phone dialog in every language, and the
 * last one was crushed into an empty violet sliver (Open flow, reported from the phone 2026-10-23). Here each is asked first.
 */
@Composable
fun DialogButtonStack(content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxWidth()) { parts, c ->
    val gap = Space.s.roundToPx()
    val rows = mutableListOf<MutableList<Pair<Measurable, Int>>>()
    var room = 0
    parts.forEachIndexed { i, part ->
        val want = part.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(c.maxWidth)
        if (i < 2 || want + gap > room) { rows += mutableListOf(part to want); room = c.maxWidth - want }
        else { rows.last() += part to want; room -= want + gap }
    }
    // ⭐ What a row has left is shared out, so each row ends where the main button does.
    val placed = rows.map { row ->
        val spare = c.maxWidth - row.sumOf { it.second } - gap * (row.size - 1)
        row.mapIndexed { i, (part, want) ->
            val w = want + spare / row.size + if (i < spare % row.size) 1 else 0
            part.measure(Constraints(minWidth = w, maxWidth = w))
        }
    }
    layout(c.maxWidth, placed.sumOf { row -> row.maxOf { it.height } } + gap * (placed.size - 1).coerceAtLeast(0)) {
        var y = 0
        for (row in placed) {
            var x = 0
            val h = row.maxOf { it.height }
            for (p in row) { p.placeRelative(x, y + (h - p.height) / 2); x += p.width + gap }
            y += h + gap
        }
    }
}

/**
 * ⭐ THE outlined text field: Material's, with the same parameters. ⚠ Since material3 1.5 a field with a label keeps half of
 * OUR `bodySmall` line (18sp) free above its edge, where 1.3.1 kept half of Material's (16sp): every such field grew by
 * 1dp and pushed the rest of its form down. [labelRoom] takes that back.
 * ⭐ A quick swipe in one of several lines never carries on into the page ([flingStaysInside]).
 */
@Composable
fun StudioTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = studioFieldShape(),
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    /** ⭐ The low field ([FieldHeight]): one of a single line, and one that only grows while it is typed in. */
    compact: Boolean = singleLine,
) {
    val held = if (singleLine) modifier else modifier.flingStaysInside()
    if (!compact) return OutlinedTextField(
        value, onValueChange, if (label == null) held else held.labelRoom(), enabled, readOnly, textStyle, label, placeholder,
        leadingIcon, trailingIcon, prefix, suffix, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
        singleLine, maxLines, minLines, interactionSource, shape, colors,
    )
    val touches = interactionSource ?: remember { MutableInteractionSource() }
    LowField(held, label != null, enabled, isError, textStyle, touches, colors) { m, style, cursor ->
        BasicTextField(
            value, onValueChange, m, enabled, readOnly, style, keyboardOptions, keyboardActions, singleLine, maxLines, minLines,
            visualTransformation, interactionSource = touches, cursorBrush = cursor,
        ) { inner ->
            LowFieldBox(
                value, inner, enabled, singleLine, visualTransformation, touches, isError, label, placeholder, leadingIcon, trailingIcon,
                prefix, suffix, supportingText, colors, shape,
            )
        }
    }
}

/** ⭐ 12dp with either style: Material's own 4dp corners look square beside Expressive's pills and the app's cards. */
@Composable
private fun studioFieldShape(): Shape = if (LocalMaterial3.current) RoundedCornerShape(Radius.control) else OutlinedTextFieldDefaults.shape

/** The same field for a caller that keeps the cursor and the selection. */
@Composable
fun StudioTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = studioFieldShape(),
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    /** ⭐ The low field ([FieldHeight]): one of a single line, and one that only grows while it is typed in. */
    compact: Boolean = singleLine,
) {
    val held = if (singleLine) modifier else modifier.flingStaysInside()
    if (!compact) return OutlinedTextField(
        value, onValueChange, if (label == null) held else held.labelRoom(), enabled, readOnly, textStyle, label, placeholder,
        leadingIcon, trailingIcon, prefix, suffix, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
        singleLine, maxLines, minLines, interactionSource, shape, colors,
    )
    val touches = interactionSource ?: remember { MutableInteractionSource() }
    LowField(held, label != null, enabled, isError, textStyle, touches, colors) { m, style, cursor ->
        BasicTextField(
            value, onValueChange, m, enabled, readOnly, style, keyboardOptions, keyboardActions, singleLine, maxLines, minLines,
            visualTransformation, interactionSource = touches, cursorBrush = cursor,
        ) { inner ->
            LowFieldBox(
                value.text, inner, enabled, singleLine, visualTransformation, touches, isError, label, placeholder, leadingIcon, trailingIcon,
                prefix, suffix, supportingText, colors, shape,
            )
        }
    }
}

/**
 * ⭐ What a dropdown shows while it is closed: a [StudioTextField] to look at, never one to touch (the user, 2026-12-30: holding the Model
 * selected its text, with handles and Copy). ⚠ Material's own example is a read-only text field, and that takes a cursor and a selection.
 * [modifier] carries the `menuAnchor`, which opens the list by a press, a hold, Enter or a screen reader, and names it a dropdown.
 */
@Composable
internal fun DropdownField(
    value: String,
    /** Whether its list is open: the edge is lit as long. */
    open: Boolean,
    modifier: Modifier,
    label: @Composable () -> Unit,
    trailingIcon: @Composable () -> Unit,
    supportingText: @Composable (() -> Unit)? = null,
) {
    val held = remember { MutableInteractionSource() }
    val focused by held.collectIsFocusedAsState()
    // ⚠ It keeps the focus after its list has closed, so a keyboard goes on from here; a finger has no use for the light then.
    val lit = open || focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val look = remember { MutableInteractionSource() }
    LaunchedEffect(lit) {
        if (!lit) return@LaunchedEffect
        val on = FocusInteraction.Focus()
        look.emit(on)
        try { awaitCancellation() } finally { look.tryEmit(FocusInteraction.Unfocus(on)) }
    }
    val colors = OutlinedTextFieldDefaults.colors()
    LowField(modifier, labelled = true, enabled = true, isError = false, LocalTextStyle.current, look, colors) { m, style, _ ->
        // ⚠ The value is the box's own text, as a text field's is: a screen reader says it first, then the label and the note under it.
        Box(m.focusable(interactionSource = held).semantics { text = AnnotatedString(value) }, propagateMinConstraints = true) {
            LowFieldBox(
                value, { BasicText(value, Modifier.clearAndSetSemantics {}, style) }, enabled = true, singleLine = false, VisualTransformation.None, look, isError = false,
                label, placeholder = null, leadingIcon = null, trailingIcon, prefix = null, suffix = null, supportingText, colors, studioFieldShape(),
            )
        }
    }
}

/** ⭐ A one-line field and a dropdown (the user, 2026-12-30: smaller, as the buttons): Material's stands 56dp. */
internal val FieldHeight = 44.dp

/** ⭐ [FieldHeight] where the Default view is zoomed ([DefaultZoom]): never seen under 40dp. */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun fieldHeight() = notUnder(FieldHeight, 40.dp)

/** What Material's own field does around its text, for the low one: colours, the room the label needs over the edge, the least size. */
@Composable
private fun LowField(
    modifier: Modifier, labelled: Boolean, enabled: Boolean, isError: Boolean, textStyle: TextStyle, touches: MutableInteractionSource,
    colors: TextFieldColors, field: @Composable (Modifier, TextStyle, Brush) -> Unit,
) {
    val focused by touches.collectIsFocusedAsState()
    val color = textStyle.color.takeOrElse {
        when {
            !enabled -> colors.disabledTextColor
            isError -> colors.errorTextColor
            focused -> colors.focusedTextColor
            else -> colors.unfocusedTextColor
        }
    }
    val wrong = stringResource(androidx.compose.ui.R.string.default_error_message)
    // ⭐ 8sp for the half of the label that stands over the edge, as [labelRoom] leaves on the tall one.
    val room = if (labelled) with(LocalDensity.current) { 8.sp.toDp() } else 0.dp
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        field(
            (if (labelled) modifier.semantics(mergeDescendants = true) {}.padding(top = room) else modifier)
                .then(if (isError) Modifier.semantics { error(wrong) } else Modifier)
                .defaultMinSize(OutlinedTextFieldDefaults.MinWidth, fieldHeight()),
            textStyle.merge(TextStyle(color = color)),
            SolidColor(if (isError) colors.errorCursorColor else colors.cursorColor),
        )
    }
}

/** The low field's edge, label and icons: Material's, with less above and under the text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LowFieldBox(
    value: String, inner: @Composable () -> Unit, enabled: Boolean, singleLine: Boolean, visualTransformation: VisualTransformation,
    touches: MutableInteractionSource, isError: Boolean, label: @Composable (() -> Unit)?, placeholder: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?, trailingIcon: @Composable (() -> Unit)?, prefix: @Composable (() -> Unit)?,
    suffix: @Composable (() -> Unit)?, supportingText: @Composable (() -> Unit)?, colors: TextFieldColors, shape: Shape,
) {
    // ⚠ Material gives an icon in a field 48dp of its own, which would hold the field at 48. A tap still reaches it from 24dp away.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides fieldHeight()) {
        OutlinedTextFieldDefaults.DecorationBox(
            value = value, innerTextField = inner, enabled = enabled, singleLine = singleLine, visualTransformation = visualTransformation,
            interactionSource = touches, isError = isError, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
            trailingIcon = trailingIcon, prefix = prefix, suffix = suffix, supportingText = supportingText, colors = colors,
            contentPadding = OutlinedTextFieldDefaults.contentPadding(top = 8.dp, bottom = 8.dp),
            container = { OutlinedTextFieldDefaults.Container(enabled, isError, touches, colors = colors, shape = shape) },
        )
    }
}

/**
 * Leaves 8sp above the edge, as 1.3.1 did, for the half line 1.5 leaves. Nothing with the Material 3 style on at the normal size.
 * ⚠ Not `(line - 16sp) / 2`: Android enlarges big text less than small, so at a large font this can also ADD a little.
 */
@Composable
private fun Modifier.labelRoom(): Modifier {
    val line = MaterialTheme.typography.bodySmall.lineHeight
    return layout { measurable, c ->
        val cut = if (line.isSp) (line.toPx() / 2 - 8.sp.toPx()).roundToInt() else 0
        fun Int.plusCut() = if (this == Constraints.Infinity) this else (this + cut).coerceAtLeast(0)
        val p = measurable.measure(c.copy(minHeight = if (c.minHeight == 0) 0 else c.minHeight.plusCut(), maxHeight = c.maxHeight.plusCut()))
        layout(p.width, p.height - cut) { p.place(0, -cut) }
    }
}
