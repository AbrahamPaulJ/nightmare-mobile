package com.abrah.nightmare.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.abrah.nightmare.R

/**
 * ⭐⭐ The small (i) beside a setting's name, and the bubble it opens (the user, 2026-12-22: "move the descriptions to an
 * info btn"; a bubble that stays until a tap anywhere else, his choice over a toast).
 *
 * ⚠ The popup is FOCUSABLE: the tap that closes it presses nothing under it, so there is never a second bubble open, and
 * TalkBack moves into it and reads it under [name].
 */
@Composable
fun InfoBubble(name: String, text: String, modifier: Modifier = Modifier) {
    var open by remember(name) { mutableStateOf(false) }
    // ⚠ Laid out 24dp tall so a row keeps its text's height; the button itself stays a 48dp target.
    Box(modifier.size(width = 40.dp, height = 24.dp), contentAlignment = Alignment.Center) {
        HintIconButton(onClick = { open = true }, hint = stringResource(R.string.cd_info_about, name), modifier = Modifier.requiredSize(48.dp)) {
            Icon(
                Icons.Outlined.Info, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp),
            )
        }
        if (open) InfoPopup(name, text) { open = false }
    }
}

/** ⭐ [InfoBubble]'s button with an edge, for the one beside a list button ([HintOutlinedIconButton]). */
@Composable
internal fun InfoButton(name: String, text: String, modifier: Modifier = Modifier) {
    var open by remember(name) { mutableStateOf(false) }
    Box(modifier) {
        HintOutlinedIconButton(onClick = { open = true }, hint = stringResource(R.string.cd_info_about, name), modifier = Modifier.fillMaxSize()) {
            Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        if (open) InfoPopup(name, text) { open = false }
    }
}

@Composable
private fun InfoPopup(name: String, text: String, onClose: () -> Unit) {
    val margin = with(LocalDensity.current) { Space.m.roundToPx() }
    val clear = with(LocalDensity.current) { NAV_BAR.roundToPx() }
    Popup(
        popupPositionProvider = remember(margin) { BesideAnchor(margin, clear) },
        onDismissRequest = onClose,
        properties = PopupProperties(focusable = true),
    ) {
        val screen = LocalConfiguration.current
        BubbleSurface(
            Modifier
                .widthIn(max = minOf(300.dp, screen.screenWidthDp.dp - Space.m * 2))
                .heightIn(max = screen.screenHeightDp.dp * 0.5f)
                .semantics { paneTitle = name },
        ) {
            Text(
                text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(Space.m),
            )
        }
    }
}

/** ⭐ The bubble's look, for an (i)'s text and an icon's hint ([IconHintBubble]). */
@Composable
internal fun BubbleSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Surface(
    modifier = modifier,
    shape = RoundedCornerShape(Radius.control),
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    shadowElevation = 6.dp,
    content = content,
)

/** ⚠ The 3-button bar, whose insets a dialog does not tell: a bubble opens over its (i) sooner than behind it. */
internal val NAV_BAR = 48.dp

/** ⭐ Under the (i), or over it when there is no room under; always whole on the screen. */
internal class BesideAnchor(private val margin: Int, private val clear: Int = 0, private val overFirst: Boolean = false) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2)
            .coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
        val under = anchorBounds.bottom + margin / 2
        val over = anchorBounds.top - margin / 2 - popupContentSize.height
        val y = if (overFirst && over >= margin) over else if (under + popupContentSize.height + margin + clear <= windowSize.height || over < margin) under else over
        return IntOffset(x, y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

/**
 * ⭐ A setting's name with its (i) right after it. The name wraps before it pushes the (i) away.
 * [column]: a row of a LIST, whose (i)s stand under each other at the right edge and the name has the rest (Abraham, 2026-12-28: "just align
 * them all right"). ⚠ Not for a name that stands alone: there the (i) belongs beside the word.
 */
@Composable
fun NameWithInfo(
    name: String, info: String?, modifier: Modifier = Modifier, enabled: Boolean = true, small: Boolean = false,
    style: androidx.compose.ui.text.TextStyle? = null, column: Boolean = false,
) {
    Row(if (column) modifier.fillMaxWidth() else modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            name, style = style ?: if (small) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = column),
        )
        if (!info.isNullOrBlank()) {
            if (column) CompositionLocalProvider(LocalViewConfiguration provides narrowTouch()) { InfoBubble(name, info) } else InfoBubble(name, info)
        }
    }
}

/**
 * ⭐ The (i) at the end of a list's row reaches 32 dp of a finger across, not 48: on a small page ([DefaultZoom]) in a narrow column its reach went
 * past the middle of the row, and a tap there got the explanation instead of the settings. Up and down it stays, and drawn larger than that it is as it was.
 */
@Composable
private fun narrowTouch(): ViewConfiguration {
    val touch = LocalViewConfiguration.current
    return remember(touch) {
        object : ViewConfiguration by touch {
            override val minimumTouchTargetSize: DpSize get() = touch.minimumTouchTargetSize.let { DpSize(it.width * (2f / 3f), it.height) }
        }
    }
}

/** ⭐ One choice of a window's list (the Use window, the change of flow): a tap anywhere on it chooses, its (i) at the right edge only explains. */
@Composable
internal fun ChoiceWithInfo(name: String, info: String?, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.surfaceVariant, onClick: () -> Unit) {
    androidx.compose.material3.Surface(
        onClick = onClick, shape = androidx.compose.foundation.shape.RoundedCornerShape(Radius.control), color = color, modifier = Modifier.fillMaxWidth(),
    ) {
        // ⚠ 4 dp at the end: the (i) brings 11 of its own.
        Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = Space.xs, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            NameWithInfo(name, info, column = true)
        }
    }
}

/** ⭐ What stands after the (i) in [OptionRow]: the gap and the switch. A row that ends in an arrow is given as much, so its (i) is in the same line. */
internal val ROW_END = Space.m + 52.dp

/**
 * ⭐⭐ THE row of More options and of Post-processing (the user, 2026-12-22): name, (i), switch, in one line. ⚠ The (i) at the right, as in every
 * list ([NameWithInfo]): beside the name it lay in the middle of a narrow row, and a finger there got the explanation instead of the settings.
 *
 * [value] is what it is set to, small in the accent under the name; with [onOpen] it opens the settings behind the row,
 * and so does the name. ⚠ Without [onOpen] a tap anywhere on the row flips the switch, as [SwitchRow]'s does.
 */
@Composable
fun OptionRow(
    name: String,
    info: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    value: String? = null,
    onOpen: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onOpen == null) Modifier.clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp)
                .then(if (onOpen != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onOpen) else Modifier),
            verticalArrangement = Arrangement.Center,
        ) {
            NameWithInfo(name, info, enabled = enabled, column = true)
            if (value != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    value, style = NoteTextStyle, modifier = Modifier.weight(1f, fill = false),
                    color = if (onOpen != null) MaterialTheme.studio.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onOpen != null) Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    tint = MaterialTheme.studio.accentText, modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.width(Space.m))
        StudioSwitch(checked, onChange, enabled)
    }
}

/** ⭐ The switch in the app's colours, for [SwitchRow] and [OptionRow]. */
@Composable
internal fun StudioSwitch(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) = Switch(
    checked = checked, onCheckedChange = onChange, enabled = enabled,
    colors = SwitchDefaults.colors(
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        uncheckedBorderColor = MaterialTheme.colorScheme.outline,
    ),
)
