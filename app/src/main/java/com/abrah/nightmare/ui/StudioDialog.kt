package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * ⭐⭐ **THE dialog** (#234, the user 2026-12-29): Material's `AlertDialog`, with the same parameters and the same look upright.
 * Sideways ([shortWindow]) Material stacks title, text and buttons in a window 360dp high, and the buttons left nothing for the
 * text: here the dialog is wide, the buttons stand BESIDE the text and take none of its height.
 *
 * ⚠ One tree for both, only [Layout] differs: two branches would drop what the person typed when the phone is turned.
 * ⚠ The text scrolls here. A text that scrolls by itself (a list, its own `verticalScroll`) says [ownScroll], or Compose stops
 * the app for a scroll inside a scroll; `StudioDialogTest` reads every call for it.
 */
@Composable
fun StudioDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    ownScroll: Boolean = false,
) {
    val sideways = shortWindow()
    Dialog(
        onDismissRequest,
        DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = !sideways,
        ),
    ) {
        Surface(
            if (sideways) Modifier.padding(horizontal = Space.l, vertical = Space.s).sizeIn(minWidth = 280.dp, maxWidth = 720.dp)
            else Modifier.sizeIn(minWidth = 280.dp, maxWidth = 560.dp),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Layout(
                content = {
                    title?.let { Part("title", AlertDialogDefaults.titleContentColor, if (sideways) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, Modifier, it) }
                    text?.let {
                        Part("text", AlertDialogDefaults.textContentColor, MaterialTheme.typography.bodyMedium, if (ownScroll) Modifier else Modifier.verticalScroll(rememberScrollState()), it)
                    }
                    dismissButton?.let { Part("dismiss", MaterialTheme.colorScheme.primary, MaterialTheme.typography.labelLarge, Modifier, it) }
                    // ⚠ Sideways a tall stack at a large font scrolls. Not upright: a scroll would cut the reach of a low button.
                    Part("confirm", MaterialTheme.colorScheme.primary, MaterialTheme.typography.labelLarge, if (sideways) Modifier.verticalScroll(rememberScrollState()) else Modifier, confirmButton)
                },
                modifier = Modifier.padding(if (sideways) 16.dp else 24.dp),
            ) { parts, c ->
                fun part(id: String) = parts.firstOrNull { it.layoutId == id }
                val loose = c.copy(minWidth = 0, minHeight = 0)
                val gap = 8.dp.roundToPx()
                if (sideways) {
                    val side = minOf(SIDE_BUTTONS.roundToPx(), c.maxWidth / 2)
                    val between = 16.dp.roundToPx()
                    val one = Constraints(minWidth = side, maxWidth = side, maxHeight = c.maxHeight)
                    val no = part("dismiss")?.measure(one)
                    val yes = part("confirm")!!.measure(one.copy(maxHeight = (c.maxHeight - (no?.let { it.height + gap } ?: 0)).coerceAtLeast(0)))
                    val buttons = stackHeight(yes, no, gap)
                    val wide = loose.copy(maxWidth = (c.maxWidth - side - between).coerceAtLeast(0))
                    val head = part("title")?.measure(wide)
                    val under = head?.let { it.height + gap } ?: 0
                    val body = part("text")?.measure(wide.copy(maxHeight = (c.maxHeight - under).coerceAtLeast(0)))
                    val left = maxOf(head?.width ?: 0, body?.width ?: 0, c.minWidth - side - between)
                    val h = maxOf(under + (body?.height ?: 0), buttons)
                    layout(left + between + side, h) {
                        head?.place(0, 0)
                        body?.place(0, under)
                        yes.place(left + between, h - buttons)
                        no?.place(left + between, h - no.height)
                    }
                } else {
                    val no = part("dismiss")?.measure(loose)
                    val yes = part("confirm")!!.measure(loose)
                    // ⚠ A confirm slot that draws nothing ("Copying…", with Cancel alone) keeps no gap.
                    val between = if (yes.width == 0) 0 else gap
                    val oneRow = no == null || no.width + between + yes.width <= c.maxWidth
                    val rowGap = 12.dp.roundToPx()
                    val buttons = if (oneRow) maxOf(yes.height, no?.height ?: 0) else stackHeight(yes, no, rowGap)
                    val head = part("title")?.measure(loose)
                    val under = head?.let { it.height + 16.dp.roundToPx() } ?: 0
                    val foot = 24.dp.roundToPx()
                    val body = part("text")?.measure(loose.copy(maxHeight = (c.maxHeight - under - foot - buttons).coerceAtLeast(0)))
                    val middle = body?.let { it.height + foot } ?: 0
                    val row = if (oneRow) yes.width + (no?.let { it.width + between } ?: 0) else maxOf(yes.width, no?.width ?: 0)
                    val w = maxOf(head?.width ?: 0, body?.width ?: 0, row).coerceIn(c.minWidth, c.maxWidth)
                    val top = under + middle
                    layout(w, top + buttons) {
                        head?.place(0, 0)
                        body?.place(0, under)
                        // ⭐ As Material: side by side the confirm is last, one over the other it is on top.
                        yes.place(w - yes.width, top)
                        if (no != null) no.place(if (oneRow) w - yes.width - between - no.width else w - no.width, if (oneRow) top else top + yes.height + rowGap)
                    }
                }
            }
        }
    }
}

/** The buttons' column beside the text, sideways. */
private val SIDE_BUTTONS = 200.dp

private fun stackHeight(yes: Placeable, no: Placeable?, gap: Int) = yes.height + (no?.let { it.height + if (yes.height == 0) 0 else gap } ?: 0)

@Composable
private fun Part(id: String, color: Color, style: TextStyle, modifier: Modifier, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, LocalTextStyle provides LocalTextStyle.current.merge(style)) {
        Box(Modifier.layoutId(id).then(modifier), propagateMinConstraints = true) { content() }
    }
