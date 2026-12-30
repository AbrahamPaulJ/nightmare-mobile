package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.StudioTextField

/**
 * ⭐ A long prompt in the whole screen (Saved #8030-8033, the user 2026-11-14), like a chat app's expand button on its
 * input: the button sits in the prompt box's top border with Translate and Describe; the editor opens on the text with
 * the caret at its end, Done writes it back, Cancel leaves the box as it was.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PromptExpandButton(label: String, text: String, /** Its node and knob, a line each. */ at: String, onDone: (String) -> Unit) {
    val page = LocalPromptEditor.current
    // ⚠ Written by its own box as long as that is there: the box keeps its way back to the words from before a roll.
    if (page != null && page.at == at) androidx.compose.runtime.DisposableEffect(page, at) { onDispose { page.write = null } }
    if (page != null && page.at == at) androidx.compose.runtime.SideEffect { page.write = onDone }
    // ⭐ Both saved: turning the phone restarts the screen, and the text typed here is nowhere else until Done.
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        // ⚠ The same place as [TranslateToggle]: on the field's border, out of the text's way.
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        HintIconButton(onClick = { if (page != null) page.at = at else open = true }, hint = stringResource(R.string.prompt_expand), modifier = Modifier.size(com.abrah.nightmare.ui.notUnder(32.dp, 32.dp))) {
            Icon(
                com.abrah.nightmare.ui.OpenInFullIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    if (open) PromptFullScreen(label, text, onDone = { open = false; onDone(it) }, onCancel = { open = false })
}

@Composable
internal fun PromptFullScreen(label: String, text: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var value by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val focus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxSize().padding(com.abrah.nightmare.ui.fullScreenDialogPadding())
                    .padding(horizontal = com.abrah.nightmare.ui.SCREEN_GUTTER, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // ⭐ Sideways the buttons stand beside the title: with the keyboard up a line of their own left the text two lines.
                val sideways = com.abrah.nightmare.ui.shortWindow()
                val buttons: @Composable () -> Unit = {
                    com.abrah.nightmare.ui.StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                    com.abrah.nightmare.ui.StudioButton(onClick = { onDone(value.text) }) { Text(stringResource(R.string.prompt_expand_done)) }
                }
                if (sideways) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    buttons()
                } else Text(label, style = MaterialTheme.typography.titleLarge)
                StudioTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.weight(1f).fillMaxWidth().focusRequester(focus),
                )
                if (!sideways) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Spacer(Modifier.weight(1f))
                    buttons()
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
