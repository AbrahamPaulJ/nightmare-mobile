package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R

/**
 * ⭐⭐ How a failure becomes a report: given the message on screen, the full
 * text behind it ([com.abrah.nightmare.ErrorReport]). Provided once, by
 * `MainActivity`, from the view model — which is the one place that knows the
 * run log and the canvas's prompts. Null (a golden, a preview) hides the icon. ⭐ A null MESSAGE is a run that did not
 * fail: its full log, with no "error:" line.
 */
val LocalErrorReport = staticCompositionLocalOf<((String?) -> String)?> { null }

/** ⭐ Starts Diagnose ([com.abrah.nightmare.BlankDiagnosis]); null (a golden, a preview) hides its button. */
val LocalBlankDiagnose = staticCompositionLocalOf<(() -> Unit)?> { null }

/** ⭐ What `Ops.blankPicture` says: the one failure Diagnose is offered for. */
const val BLANK_PICTURE_MARK = "the engine returned a blank picture"

/**
 * ⭐⭐ THE way this app says "that did not happen" — a Run that failed, a wire
 * refused at the drop, a download or an import that broke, a flow that would not
 * open.
 *
 * ⚠⚠ There were five treatments for it (`docs/UI.md` §8.5): a red banner, red
 * text in a dark chip, a bare red line above a tab row, red under a node, and a
 * disabled knob's hint in error red. One style now, by the user's call in the
 * design review, 2026-09-15. ⚠ The one exception is a node that failed ON THE
 * CANVAS: that message is drawn under the node it belongs to, because where it is
 * says which node — a chip elsewhere could not.
 *
 * ⭐⭐ [reportable] adds a share icon that opens [ErrorDetails] — the stack, the
 * backend's log, the phone (the user's ask, 2026-10-01: *"the full stack trace
 * … a popup showing the trace before i share it"*). Set it on a FAILURE — a Run,
 * an import, a flow — never on a refusal: "that would make a loop" has no trace
 * and a share button would make it look like a bug.
 *
 * ⚠ A LOCKED knob is not a failure and does not use this.
 */
@Composable
fun ErrorNotice(
    text: String,
    modifier: Modifier = Modifier,
    reportable: Boolean = false,
    /** ⭐ A ✕ after the share icon (the user, 2026-10-09) — only where the error can be cleared. */
    onClose: (() -> Unit)? = null,
    /** ⭐ The failure's own report, in place of the app's general one: the same icon. */
    log: (() -> String)? = null,
    /** ⭐ As wide as its column whatever it says, its icons at the end: two of them one after the other have one width. */
    wide: Boolean = false,
) {
    val general = LocalErrorReport.current.takeIf { reportable }
    val report: ((String) -> String)? = log?.let { l -> { _ -> l() } } ?: general
    var shown by remember { mutableStateOf<String?>(null) }
    Row(
        modifier
            .then(if (wide) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(start = 10.dp, end = if (report != null || onClose != null) 0.dp else 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f, fill = wide),
        )
        if (report != null) {
            // ⚠ Built on the TAP, not per recomposition: it walks the model's
            // directory and copies 400 log lines.
            HintIconButton(onClick = { shown = report(text) }, hint = stringResource(R.string.err_details), modifier = Modifier.size(36.dp)) {
                Icon(
                    ShareIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (onClose != null) {
            HintIconButton(onClick = onClose, hint = stringResource(R.string.cd_close), modifier = Modifier.size(36.dp)) {
                Icon(
                    androidx.compose.material.icons.Icons.Filled.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    val diagnose = LocalBlankDiagnose.current
    shown?.let {
        ErrorDetails(
            it, com.abrah.nightmare.ErrorReport.Kind.ERROR, onDismiss = { shown = null },
            onDiagnose = diagnose?.takeIf { BLANK_PICTURE_MARK in text }?.let { d -> { shown = null; d() } },
        )
    }
}

/** ⭐ The newest failure that no screen shows by itself ([com.abrah.nightmare.HarnessViewModel.failed]). [of]: the action; [log]: its own report, else the general one. */
class Failure(val of: String, val text: String, val log: String? = null) {
    companion object {
        /** [of] a download or an import, which Models says in its own box too. */
        const val MODELS = "models"

        /** [of] the list of kept pictures, when it could not be read and there is none to go on showing. */
        const val RESULTS = "results"
    }
}

/** The [Failure] [now], and its ✕. */
class FailureNow(
    val now: Failure?,
    /** ⭐ For what a screen does by itself: the action, its words, the reason ([com.abrah.nightmare.HarnessViewModel.failed]). */
    val failed: (of: String, text: String, why: Throwable) -> Unit = { _, _, _ -> },
    /** ⭐ That action worked: what it said before goes. */
    val worked: (of: String) -> Unit = {},
    val dismiss: () -> Unit,
)

val LocalFailure = androidx.compose.runtime.compositionLocalOf<FailureNow?> { null }

/** ⭐ That failure where the person is, with the share icon (Abraham, 2026-12-31: "Why error but no log share?"): a toast cannot hold one. [of]: only that action's. */
@Composable
fun FailureNotice(modifier: Modifier = Modifier, of: String? = null) {
    val here = LocalFailure.current ?: return
    val f = here.now?.takeIf { of == null || it.of == of } ?: return
    ErrorNotice(f.text, modifier, reportable = true, onClose = here.dismiss, log = f.log?.let { l -> { l } })
}

/** ⭐ Hands a report on: this window's Share and the Run bar's own ([com.abrah.nightmare.canvas.RunBar]). */
internal fun shareReport(ctx: android.content.Context, text: String, kind: com.abrah.nightmare.ErrorReport.Kind) {
    runCatching { com.abrah.nightmare.Share.report(ctx, text, kind) }
}

/** ⭐ A report with [more] under it, as its window shows it and as it is shared. */
internal fun withMore(text: String, more: String?): String = if (more == null) text else text.trimEnd() + "\n\n" + more

/**
 * ⭐⭐ The report, in full, BEFORE it leaves the phone — the user's call: it is
 * shown, then Copy or Share. Same shape as [CrashNotice]'s trace: monospaced,
 * scrollable both ways and bounded, because it is evidence to hand on, not
 * prose to read.
 */
@Composable
fun ErrorDetails(
    report: String,
    /** ⭐ Names the shared file, and the window unless [title] does. No default: a good run's log was shared as an error (1.6.489). */
    kind: com.abrah.nightmare.ErrorReport.Kind,
    onDismiss: () -> Unit,
    /** ⭐ A blank picture's report offers Diagnose first ([com.abrah.nightmare.BlankDiagnosis]). */
    onDiagnose: (() -> Unit)? = null,
    /** ⭐ "Full log" for a run that did not fail (the user, 2026-12-19: "Error details" on a good run misleads). */
    title: Int = if (kind == com.abrah.nightmare.ErrorReport.Kind.LOG) R.string.full_log else R.string.err_details,
    /** ⭐ Lines a tick, on by default, puts under [report] ([moreLabel]): what is seen is what Share and Copy hand on. */
    more: String? = null,
    moreLabel: Int = 0,
) {
    var added by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    val text = withMore(report, more?.takeIf { added })
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.err_details_note),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (onDiagnose != null) {
                    Text(
                        stringResource(R.string.diagnose_note, com.abrah.nightmare.BlankDiagnosis.LEGS.size),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    com.abrah.nightmare.ui.StudioButton(onClick = onDiagnose, modifier = Modifier.padding(bottom = 12.dp)) {
                        Text(stringResource(R.string.diagnose))
                    }
                }
                if (more != null) TickRow(stringResource(moreLabel), added) { added = it }
                Text(
                    text,
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                )
            }
        },
        // ⚠ Three buttons: stacked ([DialogButtonStack]), never a Row in one slot.
        confirmButton = {
            DialogButtonStack {
                val wide = Modifier.fillMaxWidth()
                StudioButton(onClick = {
                    shareReport(ctx, text, kind)
                    onDismiss()
                }, modifier = wide) { Text(stringResource(R.string.err_share)) }
                StudioOutlinedButton(onClick = { clipboard.setText(AnnotatedString(text)) }, modifier = wide) {
                    Text(stringResource(R.string.err_copy))
                }
                StudioOutlinedButton(onClick = onDismiss, modifier = wide) { Text(stringResource(R.string.close)) }
            }
        },
    )
}
