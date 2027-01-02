package com.abrah.nightmare.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DescribeMode
import com.abrah.nightmare.ImageCaption
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.ConfirmDelete
import com.abrah.nightmare.ui.DialogButtonStack
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.InfoBubble
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.Space
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioCircularProgress
import com.abrah.nightmare.ui.StudioDialog
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import com.abrah.nightmare.ui.StudioTextField
import com.abrah.nightmare.ui.SwitchRow
import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.vlm.EnhanceSettings
import com.abrah.nightmare.vlm.PromptEnhance
import com.abrah.nightmare.vlm.PromptScene
import com.abrah.nightmare.vlm.PromptSlot
import com.abrah.nightmare.vlm.PromptSources
import com.abrah.nightmare.vlm.PromptStore
import com.abrah.nightmare.vlm.SavedPrompt
import com.abrah.nightmare.vlm.SwapPrompt
import com.abrah.nightmare.vlm.VisionDescriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * ⭐⭐ Describe and Enhance, one kind of window (the user's yes to the sheet, 2026-12-29, `docs/FLORENCE.md` §7): a tap opens it, what
 * the model is told stands in it to read and change, and the answer is shown before anything is written.
 */

/** ⭐ Whose failure it is ([com.abrah.nightmare.ui.Failure.of]); the character swap is Enhance's. */
internal const val DESCRIBE = "describe"
internal const val ENHANCE = "enhance"

/**
 * ⭐⭐ The prompt's describe button (`docs/FLORENCE.md`): pick a picture, Describe, then use the answer or not.
 *
 * ⚠ The decisions are the user's: a button and NO wire (the prompt node stays a source, and a port here would read like the sampler's
 * `reference`, which copies a look, not words); a picture is SELECTED by a tap and described by the button (2026-12-29).
 *
 * ⚠⚠ The photo picker is registered HERE, unconditionally, not inside the dialog's `if`, which flips while the picker is up
 * ([rememberImagePick]).
 */
@Composable
internal fun DescribeToggle(
    prompt: String,
    pictures: List<DescribePicture>,
    defaultMode: DescribeMode,
    /** ⭐ The vision model's first style for this prompt, or null where that model is not offered. */
    visionMode: DescribeMode?,
    onDescribe: (picture: String, mode: DescribeMode, seed: Int?, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    /** ⚠ Read at the TAP: whether "Describing…" is true, or a download popup is coming. */
    isReady: (DescribeMode) -> Boolean,
    /** ⭐ The negative box's button: one way of writing ([DescribeMode.VLM_FLAWS]), nothing to choose. */
    negative: Boolean = false,
    /** ⭐ TG-009: the shipped prompt model's download. */
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)? = null,
) {
    val box = LocalPromptBox.current
    val tap = rememberOnPage(box?.first, "tap describe ${box?.second}") { WindowTap() }
    OnPage(box?.first, "describe ${box?.second}") { DescribeWindow(prompt, pictures, defaultMode, visionMode, onDescribe, onWrite, isReady, negative, onGetPromptModel, tap) }
    BorderIcon(com.abrah.nightmare.ui.DescribeIcon, stringResource(R.string.describe_action)) { tap.open() }
}

/** [DescribeToggle]'s window with all it remembers, the picker's answer and one still being written too ([OnPage]). */
@Composable
private fun DescribeWindow(
    prompt: String,
    pictures: List<DescribePicture>,
    defaultMode: DescribeMode,
    visionMode: DescribeMode?,
    onDescribe: (picture: String, mode: DescribeMode, seed: Int?, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    isReady: (DescribeMode) -> Boolean,
    negative: Boolean,
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)?,
    tap: WindowTap,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    // ⭐ Opens on the checkpoint's kind (tags for an anime model), the user's call, 2026-10-08.
    var mode by rememberSaveable(defaultMode) { mutableStateOf(defaultMode) }
    // ⚠ A layout is a MOSS-Image prompt only (GitHub #158: an Anima prompt got the layout's JSON, "label" and "bbox"
    // and all). Kept from an earlier MOSS prompt, it falls back to the style this checkpoint reads.
    if (mode == DescribeMode.VLM_LAYOUT && visionMode != DescribeMode.VLM_LAYOUT) mode = visionMode ?: defaultMode
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    val offered = pictures.map { it.imageId } + listOfNotNull(photo)
    val picture = chosen?.takeIf { it in offered } ?: offered.singleOrNull()
    var working by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<String?>(null) }
    // ⚠ What the offer was read from: the canvas may have another picture by then, and Try again means this one.
    var described by remember { mutableStateOf<String?>(null) }
    // ⚠ The prompt and the negative each have this window: a failure is only the one's that asked.
    var owed by remember { mutableStateOf(false) }
    // ⚠ The text as it is when the answer is used, not when the tap happened.
    val latest = rememberUpdatedState(prompt)
    // ⚠ A dialog closed while describing must not come back when the answer lands.
    var ticket by remember { mutableStateOf(0) }
    val start: (String, Int?) -> Unit = { from, seed ->
        // ⚠⚠ A missing model is NOT "Describing…" (the phone, 2026-10-08: the spinner sat over the download popup). Step aside for the
        // popup; the answer, when the download lands, opens the dialog again.
        val ready = isReady(mode)
        offer = null
        working = ready
        open = ready
        described = from
        owed = true
        val mine = ++ticket
        onDescribe(from, mode, seed) { text ->
            if (mine != ticket) return@onDescribe
            working = false
            if (text.isNullOrBlank()) open = false else { offer = text; open = true; owed = false }
        }
    }
    val pick = rememberImagePick { uri -> photo = uri; chosen = uri }
    val close: () -> Unit = {
        // ⚠ Audit A14-4: the model stops too, or the next describe waited for this answer to its end.
        if (working) VisionDescriber.cancel()
        open = false; working = false; offer = null; owed = false; ticket += 1
    }

    // ⭐ It failed: the window again, with what happened and its log.
    val failure = com.abrah.nightmare.ui.LocalFailure.current?.now
    LaunchedEffect(failure, working) { if (failure?.of == DESCRIBE && owed && !working) { owed = false; open = true } }
    SideEffect { tap.open = { open = true } }
    if (!open) return
    val text = offer
    when {
        text != null -> PromptAnswer(
            text = text,
            onUse = { onWrite(text); close() },
            onAdd = { onWrite(ImageCaption.appended(latest.value, text)); close() }.takeIf { prompt.isNotBlank() },
            // ⚠ Florence-2 and the tagger write the same words for the same picture every time.
            onAgain = described?.takeIf { mode.vision != null }?.let { p -> { start(p, newSeed()) } },
            onCancel = close,
        )
        working -> PromptWorking(R.string.describe_action, R.string.describe_working, live = mode.vision != null, onCancel = close)
        else -> PromptWindow(
            title = stringResource(R.string.describe_action),
            info = stringResource(R.string.describe_flaws_hint).takeIf { negative },
            slot = mode.vision?.let { PromptSlot(it.kind) },
            go = R.string.describe_go,
            onGo = picture?.let { p -> { start(p, null) } },
            onClose = close,
        ) {
            com.abrah.nightmare.ui.FailureNotice(Modifier.fillMaxWidth(), of = DESCRIBE)
            PictureStrip(
                pictures, photo, picture, onSelect = { chosen = it }, onPick = pick,
                // ⭐ The selected one hands its place to the tile before it.
                onRemove = { if (picture == photo) chosen = pictures.lastOrNull()?.imageId; photo = null },
            )
            if (negative) PromptModelLine(picture = true, onGetPromptModel = onGetPromptModel, beforeOffer = close)
            else DescribeModel(mode, visionMode, onGetPromptModel, beforeOffer = close) { mode = it }
        }
    }
}

private fun newSeed() = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)

/**
 * ⭐⭐ The prompt enhancer's button (`docs/FLORENCE.md` §7): its window, then the prompt rewritten into what the wired checkpoint
 * reads, the answer streaming, and SHOWN before it is used. Once used, the slot is Undo while the box still holds the result.
 */
@Composable
internal fun EnhanceToggle(
    prompt: String,
    onEnhance: (seed: Int, picture: String?, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    /** ⭐ TG-009: the shipped prompt model's download. */
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)? = null,
    /** ⭐ Whose prompts the window shows: the family this prompt feeds. */
    family: PromptEnhance.Instructions = PromptEnhance.Instructions.PROSE,
    /** ⭐ The flow's picture, or null: Text to image, or none chosen yet. */
    picture: EnhancePicture? = null,
    /** ⭐ The character swap ([com.abrah.nightmare.vlm.SwapPrompt]), or null: no Anima Inpaint. */
    onSwap: ((second: String?, done: (SwapPrompt.Result?) -> Unit) -> Unit)? = null,
) {
    val box = LocalPromptBox.current
    val tap = rememberOnPage(box?.first, "tap enhance ${box?.second}") { WindowTap() }
    OnPage(box?.first, "enhance ${box?.second}") { EnhanceWindow(prompt, onEnhance, onWrite, onGetPromptModel, family, picture, onSwap, tap) }
    BorderIcon(
        if (tap.undo) com.abrah.nightmare.ui.UndoIcon else com.abrah.nightmare.ui.SparkleIcon,
        stringResource(if (tap.undo) R.string.enhance_undo else R.string.enhance_action),
        accent = tap.undo,
    ) { tap.open() }
}

/** [EnhanceToggle]'s window with all it remembers, the way back to the old words too ([OnPage]). */
@Composable
private fun EnhanceWindow(
    prompt: String,
    onEnhance: (seed: Int, picture: String?, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)?,
    family: PromptEnhance.Instructions,
    flow: EnhancePicture?,
    onSwap: ((second: String?, done: (SwapPrompt.Result?) -> Unit) -> Unit)?,
    tap: WindowTap,
) {
    val picture = flow?.takeIf { it.imageId != null }
    // ⚠ Saveable, as all that stands in it: dark mode or another text size draws the screen anew.
    var window by rememberSaveable { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<String?>(null) }
    // ⭐ Whom a swap took, and who goes: said over the prompt it wrote.
    var swapped by remember { mutableStateOf<SwapPrompt.Result?>(null) }
    // ⭐ "Use" in Other prompts: a swap for this one Enhance; and "Set as default": every one where a swap can be, so in Inpaint only.
    var swapOnce by rememberSaveable { mutableStateOf(false) }
    // ⭐ A picture of who comes in, or none: their usual look from the list. ⚠ The picker is registered here, not in the window ([DescribeToggle]).
    var second by rememberSaveable { mutableStateOf<String?>(null) }
    val pickSecond = rememberImagePick { second = it }
    // (the text before, the text written): Undo while the box holds the second.
    var undo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var ticket by remember { mutableStateOf(0) }
    // ⭐ A tap still owed its answer: the model popup closed the dialog, and what is chosen or downloaded there writes on.
    var owed by remember { mutableStateOf(false) }
    val rewriting by VisionDescriber.rewriting.collectAsState()
    val latest = rememberUpdatedState(prompt)
    val appCtx = LocalContext.current.applicationContext
    var swapStays by remember { mutableStateOf(PromptStore.swaps(appCtx)) }
    val swap = onSwap != null && (swapOnce || swapStays)
    // ⭐ Write was tapped for a swap that has no photo or no mask yet: said then, and not before. Counted: each tap shows the line again.
    var tried by remember { mutableStateOf(0) }
    val lacks = flow?.swapLacks?.takeIf { swap }
    // ⚠ Off until the person turns it on: no test has shown that the picture makes the answer better, and for "replace her with ..." it was
    // worse, the old person was described again every time (29 sentences on the 4B, 2026-12-29, `LocalDream/charswap-1229`).
    var look by rememberSaveable(picture?.scene, family) { mutableStateOf(false) }
    // ⚠ Read again whenever the window is drawn: the model is picked in it.
    var sees by remember { mutableStateOf(true) }
    val seen = picture?.takeIf { look && sees }
    val start: () -> Unit = {
        window = false
        offer = null
        owed = true
        // ⚠⚠ GitHub #151: with the model missing, the download popup opened UNDER this dialog's spinner and showed only
        // after Cancel ("waits for several minutes"). [DescribeToggle]'s rule: step aside for the popup.
        // ⭐ TG-009: an image model's encoder counts ([VisionDescriber.canEnhance]).
        open = VisionDescriber.canEnhance(appCtx)
        val mine = ++ticket
        swapped = null
        if (swap && onSwap != null) onSwap(second) { r ->
            if (mine != ticket) return@onSwap
            if (r == null) open = false else { swapped = r; offer = r.prompt; open = true; owed = false }
        } else onEnhance(newSeed(), seen?.imageId) { text ->
            if (mine != ticket) return@onEnhance
            if (text.isNullOrBlank()) open = false else { offer = text; open = true; owed = false }
        }
    }
    // ⚠ Before [start]: with something missing not even the model's download is asked for.
    val write: () -> Unit = { if (lacks != null) tried++ else start() }
    val close: () -> Unit = {
        if (offer == null) VisionDescriber.cancel()
        open = false; offer = null; owed = false; ticket += 1
    }
    val use: (String) -> Unit = { text -> undo = latest.value to text; onWrite(text); close() }
    val undoing = undo?.takeIf { it.second == prompt }
    // ⭐ As in [DescribeWindow].
    val failure = com.abrah.nightmare.ui.LocalFailure.current?.now
    LaunchedEffect(failure, open) { if (failure?.of == ENHANCE && owed && !open) { owed = false; window = true } }
    SideEffect {
        tap.undo = undoing != null
        tap.open = {
            if (undoing != null) { onWrite(undoing.first); undo = null }
            else { sees = VisionDescriber.enhanceSees(appCtx); swapOnce = false; swapStays = PromptStore.swaps(appCtx); tried = 0; window = true }
        }
    }
    val text = offer
    when {
        window -> PromptWindow(
            title = stringResource(R.string.enhance_action),
            info = null,
            slot = PromptSlot(family.kind, seen?.scene),
            go = R.string.enhance_write,
            // ⚠ With an empty box only a swap from a second picture has something to go by.
            onGo = write.takeIf { (!swap || sees) && (prompt.isNotBlank() || swap && second != null) },
            special = if (onSwap == null) null else SpecialPrompt(
                stringResource(R.string.swap_character), once = swapOnce, isDefault = swapStays,
                onUse = { on -> swapOnce = on; tried = 0 },
                onDefault = { on -> swapOnce = false; swapStays = on; tried = 0; PromptStore.setSwaps(appCtx, on) },
            ) {
                Text(stringResource(R.string.swap_character_hint), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // ⭐ The way out too, and only where the list above has one: the swap needs a model that reads pictures.
                if (!sees) Text(
                    stringResource(if (remember { VisionDescriber.enhanceChoiceSees(appCtx) }) R.string.swap_no_eyes else R.string.enhance_no_eyes),
                    style = NoteTextStyle, color = MaterialTheme.colorScheme.error,
                )
                if (tried > 0 && lacks != null) SwapLacksLine(lacks, tried)
                SecondPicture(second, onPick = { pickSecond() }, onClear = { second = null })
            },
            onClose = { window = false },
        ) {
            com.abrah.nightmare.ui.FailureNotice(Modifier.fillMaxWidth(), of = ENHANCE)
            if (picture != null) FlowPicture(picture, on = seen != null || swap, sees = sees, onLook = if (swap) null else { on -> look = on })
            EnhanceModel(onGetPromptModel, onPicked = { sees = VisionDescriber.enhanceSees(appCtx) }, beforeOffer = { window = false })
        }
        text != null && open -> PromptAnswer(
            text = text,
            onUse = { use(text) },
            // ⚠ The box holds "make her ...", which is no part of a prompt; and a swap asked again answers the same.
            onAdd = { use(ImageCaption.appended(latest.value, text)) }.takeIf { prompt.isNotBlank() && swapped == null },
            onAgain = start.takeIf { swapped == null },
            swapped = swapped,
            onCancel = close,
        )
        // ⚠ A swap's answers are lists for the app to read, with boxes in numbers: no text for a person.
        open || owed && rewriting -> PromptWorking(R.string.enhance_action, R.string.enhance_working, live = !swap, onCancel = close)
    }
}

/**
 * ⭐ The dice (Abraham, 2026-12-30: "Replace"): each tap writes another of [dice]'s prompts over the box, and [StepArrows] stand under it.
 * The first tap on this phone says so, once, unless the box is empty. Without the model's list the tap asks for it ([LocalPromptRolls]), in a
 * window that says it too, and rolls when it lands. ⚠ The LAST icon of the row, in the corner: every other comes and goes with the text, and
 * a second tap must meet the dice again.
 */
@Composable
internal fun RollToggle(
    dice: com.abrah.nightmare.PromptPacks.Dice, nodeId: String, current: String,
    /** What the prompt's text field holds ([rememberFromTheTop]). */
    box: androidx.compose.runtime.MutableState<TextFieldValue>? = null, onWrite: (String) -> Unit,
) {
    val fromTheTop = rememberFromTheTop(box)
    val tap = rememberOnPage(nodeId, "tap roll") { WindowTap() }
    OnPage(nodeId, "roll") { RollWindow(dice, nodeId, current, { onWrite(it); fromTheTop(it) }, tap) }
    BorderIcon(com.abrah.nightmare.ui.DiceIcon, stringResource(R.string.roll_action)) { tap.open() }
}

/**
 * ⭐ Puts a text in [box] with its first line in view, whether or not the box is typed in: the cursor stands at the start (Abraham, 2027-01-01).
 * ⚠ In two steps. A text field follows its cursor only when that has moved: scrolled by a finger with the cursor at the start already, it stayed where
 * it was. So the cursor is drawn once behind the first letter, on the same line, and then goes before it.
 */
@Composable
private fun rememberFromTheTop(box: androidx.compose.runtime.MutableState<TextFieldValue>?): (String) -> Unit {
    var step by remember(box) { mutableStateOf<TextFieldValue?>(null) }
    LaunchedEffect(step) {
        val drawn = step ?: return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        // ⚠ Not over what was typed or touched meanwhile.
        if (box?.value == drawn) box.value = TextFieldValue(drawn.text)
        step = null
    }
    return { text -> if (box != null) box.value = TextFieldValue(text, TextRange(minOf(1, text.length))).also { step = it } }
}

/** [RollToggle]'s question, and a list still on its way ([OnPage]). */
@Composable
private fun RollWindow(dice: com.abrah.nightmare.PromptPacks.Dice, nodeId: String, current: String, onWrite: (String) -> Unit, tap: WindowTap) {
    val ctx = LocalContext.current.applicationContext
    val rolls = LocalPromptRolls.current
    // ⚠ The list lands later: what is called then is the box as it is by that time.
    val write by androidx.compose.runtime.rememberUpdatedState(onWrite)
    var telling by androidx.compose.runtime.saveable.rememberSaveable(nodeId) { mutableStateOf(false) }
    fun roll(pack: com.abrah.nightmare.PromptPacks.Pack) {
        val text = com.abrah.nightmare.PromptPacks.roll(ctx, pack)
        com.abrah.nightmare.PromptPacks.note(ctx, nodeId, current, text)
        write(text)
        if (com.abrah.nightmare.PromptPacks.roundOver(ctx, pack)) rolls?.roundOver?.invoke()
    }
    SideEffect {
        tap.open = {
            val pack = dice.pack
            when {
                pack == null -> rolls?.ask?.invoke(nodeId, dice.family) { write(it) }
                com.abrah.nightmare.PromptPacks.tells(ctx, current) -> telling = true
                else -> roll(pack)
            }
        }
    }
    if (telling) RollReplaces(
        onReplace = {
            telling = false
            com.abrah.nightmare.PromptPacks.told(ctx)
            dice.pack?.let(::roll)
        },
        onCancel = { telling = false },
    )
}

/** ⭐ The first roll over a prompt, asked once per phone. */
@Composable
internal fun RollReplaces(onReplace: () -> Unit, onCancel: () -> Unit) = com.abrah.nightmare.ui.StudioDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.roll_action)) },
    text = { Text(stringResource(R.string.roll_replaces)) },
    confirmButton = { com.abrah.nightmare.ui.StudioButton(onClick = onReplace) { Text(stringResource(R.string.tag_replace)) } },
    dismissButton = { com.abrah.nightmare.ui.StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
)

/** ⭐ What the dice needs of the app: [ask] for a model's list, whose first prompt goes to `done`, and [roundOver], every prompt was shown. */
internal class PromptRolls(
    val ask: (node: String, family: String, done: (String) -> Unit) -> Unit,
    /** ⭐ The same question with no box to write into: the timed run's own rolls. */
    val need: (family: String) -> Unit = {},
    val roundOver: () -> Unit,
)

/** ⚠ Null in a preview: the dice of a model without a list does nothing there. */
internal val LocalPromptRolls = androidx.compose.runtime.staticCompositionLocalOf<PromptRolls?> { null }

/** ⭐ A button ON the prompt box's top border, in the sheet's colour, as [TranslateToggle] is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BorderIcon(icon: ImageVector, hint: String, accent: Boolean = false, onClick: () -> Unit) {
    Surface(
        color = BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        HintIconButton(onClick = onClick, hint = hint, modifier = Modifier.size(com.abrah.nightmare.ui.notUnder(32.dp, 32.dp))) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * ⭐⭐ THE window of both: [top] (the picture, the model), then the default prompt of [slot], whole and editable right there, and the
 * way to the others. [slot] null: a model that takes no instructions. [onGo] null: nothing to run on yet.
 */
@Composable
private fun PromptWindow(
    title: String,
    info: String?,
    slot: PromptSlot?,
    go: Int,
    onGo: (() -> Unit)?,
    onClose: () -> Unit,
    special: SpecialPrompt? = null,
    top: @Composable ColumnScope.() -> Unit,
) {
    var others by rememberSaveable { mutableStateOf(false) }
    // ⚠ With the field emptied there is nothing to be told: no Write, rather than the app's text under the person's name.
    var blank by remember { mutableStateOf(false) }
    if (others && slot != null) return PromptLibrary(slot, special, onClose = { others = false })
    val runs = special?.takeIf { it.once || it.isDefault }
    // ⚠ [StudioDialog] scrolls the text and keeps the buttons in sight, however long the prompt is.
    StudioDialog(
        onDismissRequest = onClose,
        title = { WindowTitle(title, info) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                top()
                if (slot != null && runs != null) RunningSpecial(slot, runs, onOthers = { runs.onUse(false); others = true })
                else if (slot != null) androidx.compose.runtime.key(slot.kind, slot.scene) { DefaultPrompt(slot, onBlank = { blank = it }, onOthers = { others = true }) }
            }
        },
        confirmButton = { StudioButton(onClick = { onGo?.invoke() }, enabled = onGo != null && !(slot != null && runs == null && blank)) { Text(stringResource(go)) } },
        dismissButton = { StudioOutlinedButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun WindowTitle(title: String, info: String?) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, modifier = Modifier.weight(1f, fill = false))
    if (info != null) InfoBubble(title, info)
}

/**
 * ⭐ One of the app's own beside [PromptSlot.builtIn] that is no text to edit: the character swap, a chain of fixed questions. [once]: it runs
 * for this one Enhance; [isDefault]: for every one. [parts]: what the person sets, where the instructions of another prompt stand.
 */
private class SpecialPrompt(
    val name: String, val once: Boolean, val isDefault: Boolean, val onUse: (Boolean) -> Unit, val onDefault: (Boolean) -> Unit,
    val parts: @Composable ColumnScope.() -> Unit,
)

@Composable
private fun ColumnScope.RunningSpecial(slot: PromptSlot, special: SpecialPrompt, onOthers: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val count = remember(slot.kind) { PromptStore.items(ctx, slot.kind).size }
    // ⚠ For one time it changed no default, so it offers no way to change one; the list is the way back ([PromptWindow] ends it there).
    PromptHead(
        if (special.isDefault) stringResource(R.string.prompts_default) else special.name, count, canReset = true,
        onReset = { special.onDefault(false); PromptStore.setDefault(ctx, slot, null) }.takeIf { special.isDefault }, onOthers = onOthers,
    )
    if (special.isDefault) Text(special.name, style = MaterialTheme.typography.titleMedium)
    special.parts(this)
}

/** ⭐ What stands over the prompt: which it is, Reset (the user, 2026-12-30: back to the app's own; grey while that runs) and the way to the others. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PromptHead(label: String, count: Int, canReset: Boolean, onReset: (() -> Unit)?, onOthers: () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        // ⚠ A line of its own: beside two buttons it broke in two at 360 dp, and in Russian a button fell under it.
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            if (onReset != null) StudioTextButton(onClick = onReset, enabled = canReset) { Text(stringResource(R.string.inspector_reset)) }
            StudioTextButton(onClick = onOthers) {
                Text(if (count == 0) stringResource(R.string.prompts_others) else stringResource(R.string.prompts_others_count, count))
            }
        }
    }

/** ⭐ The default prompt, labelled with its name. What is typed is kept as it is typed ([PromptStore.type]). */
@Composable
private fun DefaultPrompt(slot: PromptSlot, onBlank: (Boolean) -> Unit, onOthers: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    var now by remember { mutableStateOf(PromptStore.default(ctx, slot)) }
    val before = rememberSaveable { now?.id.orEmpty() }.ifEmpty { null }
    var text by rememberSaveable { mutableStateOf(now?.text ?: slot.builtIn) }
    LaunchedEffect(text.isBlank()) { onBlank(text.isBlank()) }
    val count = remember(now?.id) { PromptStore.items(ctx, slot.kind).size }
    DisposableEffect(Unit) { onDispose { PromptStore.settle(ctx, slot, before, text) } }
    PromptHead(
        stringResource(R.string.prompts_default), count, canReset = now != null || text != slot.builtIn,
        // ⚠ Nothing of the person's own goes: what they typed stays in the list. Settled first, as below.
        onReset = { PromptStore.settle(ctx, slot, before, text); PromptStore.setDefault(ctx, slot, null); now = null; text = slot.builtIn },
        // ⚠ Settled first: the list is drawn before this window is gone.
        onOthers = { PromptStore.settle(ctx, slot, before, text); onOthers() },
    )
    StudioTextField(
        value = text,
        onValueChange = { if (it != text) { text = it; now = PromptStore.type(ctx, slot, it) } },
        label = { Text(now?.name ?: slot.label(LocalContext.current)) },
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** ⭐ Every prompt of [slot]'s way of writing: the app's own first, which always stays, then the person's. */
@Composable
private fun PromptLibrary(slot: PromptSlot, special: SpecialPrompt?, onClose: () -> Unit) {
    val kind = slot.kind
    val ctx = LocalContext.current.applicationContext
    var version by remember { mutableStateOf(0) }
    val items = remember(version) { PromptStore.items(ctx, kind) }
    val default = remember(version) { PromptStore.default(ctx, slot) }
    var editing by rememberSaveable(stateSaver = PromptDraft.Saver) { mutableStateOf<PromptDraft?>(null) }
    var deleting by remember { mutableStateOf<SavedPrompt?>(null) }
    editing?.let { d ->
        // ⚠ With the special one as the default the switch stands off, and a Save must not take the stored default from the prompt that is it.
        return PromptEditor(slot, d, staysDefault = special?.isDefault == true && d.id != null && d.id == default?.id, onDefault = { special?.onDefault?.invoke(false) }, onDelete = d.id?.let { id -> { PromptStore.delete(ctx, kind, id); version++; editing = null } }) { version++; editing = null }
    }
    val own = slot.label(LocalContext.current)
    val specialIs = special?.isDefault == true
    StudioDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(kind.title)) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                PromptCard(
                    own, stringResource(R.string.prompts_apps_own), isDefault = default == null && !specialIs,
                    onDefault = { special?.onDefault?.invoke(false); PromptStore.setDefault(ctx, slot, null); version++ },
                    // ⭐ The app's own is never changed: Save makes one of the person's own from it.
                    onEdit = { editing = PromptDraft(null, PromptStore.freeName(ctx, kind), slot.builtIn, default == null && !specialIs) },
                    onDelete = null,
                )
                // ⭐ Only where it can run: another window has no [special]. ⚠ No pencil: it has no text of its own to change.
                if (special != null) PromptCard(
                    special.name, stringResource(R.string.prompts_apps_own), isDefault = specialIs,
                    onDefault = { special.onDefault(true) }, onEdit = null, onDelete = null, onUse = { special.onUse(true); onClose() },
                )
                for (p in items) PromptCard(
                    p.name, p.text.replace(Regex("\\s+"), " ").trim(), isDefault = p.id == default?.id && !specialIs,
                    onDefault = { special?.onDefault?.invoke(false); PromptStore.setDefault(ctx, slot, p.id); version++ },
                    onEdit = { editing = PromptDraft(p.id, p.name, p.text, p.id == default?.id && !specialIs) },
                    onDelete = { deleting = p },
                )
                StudioOutlinedButton(onClick = { editing = PromptDraft(null, "", "", false) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.xs))
                    Text(stringResource(R.string.prompts_new))
                }
            }
        },
        confirmButton = { StudioOutlinedButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
    )
    deleting?.let { p -> DeletePrompt(p.name, onDismiss = { deleting = null }) { PromptStore.delete(ctx, kind, p.id); version++ } }
}

@Composable
private fun DeletePrompt(name: String, onDismiss: () -> Unit, onDelete: () -> Unit) = ConfirmDelete(
    title = stringResource(R.string.prompts_delete_title, name),
    body = stringResource(R.string.prompts_delete_body),
    onDismiss = onDismiss,
    onConfirm = onDelete,
)

/** One prompt in the list: its name, a line of it, and what can be done with it. [onUse]: it can also run just once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PromptCard(
    name: String, line: String, isDefault: Boolean, onDefault: () -> Unit, onEdit: (() -> Unit)?, onDelete: (() -> Unit)?, onUse: (() -> Unit)? = null,
) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.control),
        color = if (isDefault) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (isDefault) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
    ) {
        // ⚠ The icons' height is the room round the buttons; a card without one has it as padding.
        val room = if (onEdit == null) Space.s else 0.dp
        Column(Modifier.padding(start = Space.m, end = Space.xs, top = Space.m, bottom = room)) {
            Column(Modifier.padding(end = Space.s)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(line, style = NoteTextStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = room), verticalAlignment = Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    if (isDefault) Text(stringResource(R.string.prompts_is_default), style = MaterialTheme.typography.labelLarge)
                    else {
                        if (onUse != null) StudioTextButton(onClick = onUse) { Text(stringResource(R.string.enhance_use)) }
                        StudioTextButton(onClick = onDefault) { Text(stringResource(R.string.prompts_set_default)) }
                    }
                }
                if (onEdit != null) HintIconButton(onClick = onEdit, hint = stringResource(R.string.prompts_edit_named, name)) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                if (onDelete != null) HintIconButton(onClick = onDelete, hint = stringResource(R.string.prompts_delete_named, name)) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** What the editor opens on. [id] null: a new one. */
private data class PromptDraft(val id: String?, val name: String, val text: String, val isDefault: Boolean) {
    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<PromptDraft?, Any?>(
            save = { d -> if (d == null) emptyList() else listOf(d.id, d.name, d.text, d.isDefault) },
            restore = { l -> if (l.isEmpty()) null else PromptDraft(l[0] as String?, l[1] as String, l[2] as String, l[3] as Boolean) },
        )
    }
}

@Composable
private fun PromptEditor(slot: PromptSlot, draft: PromptDraft, staysDefault: Boolean, onDefault: () -> Unit, onDelete: (() -> Unit)?, onDone: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    var name by rememberSaveable { mutableStateOf(draft.name) }
    var text by rememberSaveable { mutableStateOf(draft.text) }
    var default by rememberSaveable { mutableStateOf(draft.isDefault) }
    var deleting by remember { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    // ⚠ Back, a tap outside and Cancel: what was typed goes only after a yes.
    val leave = { if (name != draft.name || text != draft.text) leaving = true else onDone() }
    val title = stringResource(if (draft.id == null) R.string.prompts_new else R.string.prompts_edit)
    StudioDialog(
        onDismissRequest = leave,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f))
                if (onDelete != null) HintIconButton(onClick = { deleting = true }, hint = stringResource(R.string.prompts_delete_named, draft.name)) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                StudioTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name)) }, singleLine = true)
                StudioTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.prompts_instructions)) },
                    textStyle = MaterialTheme.typography.bodySmall, minLines = 6,
                )
                SwitchRow(stringResource(R.string.prompts_set_default), null, default, { default = it })
            }
        },
        confirmButton = {
            StudioButton(onClick = { PromptStore.save(ctx, slot, draft.id, name, text, default || staysDefault); if (default) onDefault(); onDone() }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { StudioOutlinedButton(onClick = leave) { Text(stringResource(R.string.cancel)) } },
    )
    if (leaving) ConfirmDelete(
        title = stringResource(R.string.prompts_leave_title),
        body = stringResource(R.string.prompts_leave_body),
        onDismiss = { leaving = false },
        onConfirm = onDone,
        confirmLabel = stringResource(R.string.prompts_leave),
    )
    if (deleting && onDelete != null) DeletePrompt(draft.name, onDismiss = { deleting = false }, onDelete = onDelete)
}

/**
 * ⭐ The flow's picture for Enhance, and what it is there ([PromptEnhance.sceneFor]). ⚠ [imageId] null: no photo yet, in a flow that lists the
 * character swap all the same.
 */
internal data class EnhancePicture(
    val scene: PromptScene, val imageId: String?, val bitmap: ImageBitmap?,
    /** ⭐ Whether a character swap can be written now ([PromptEnhance.swapNode]). */
    val swaps: Boolean = false,
    /** ⭐ …and what it waits for in a flow that lists it ([PromptEnhance.swapFlow]); null with [swaps] and where there is none. */
    val swapLacks: PromptEnhance.SwapLacks? = null,
) {
    val listsSwap: Boolean get() = swaps || swapLacks != null
}

/** ⭐ [EnhancePicture] for the Prompt node [nodeId]; [shown]: the picture a node shows now. */
internal fun enhancePictureFor(
    graph: com.abrah.nightmare.Graph, nodeId: String, shown: (node: String) -> String?, imageFor: (String) -> ImageBitmap?,
): EnhancePicture? {
    val seen = PromptEnhance.sceneFor(graph, nodeId)
    val id = seen?.let { shown(it.node) }
    val lists = PromptEnhance.swapFlow(graph, nodeId) != null
    if (seen == null || id == null) return if (lists) EnhancePicture(PromptScene.INPAINT, null, null, swapLacks = PromptEnhance.SwapLacks.PHOTO) else null
    val swaps = PromptEnhance.swapNode(graph, nodeId) != null
    return EnhancePicture(seen.scene, id, imageFor(id), swaps, PromptEnhance.SwapLacks.MASK.takeIf { lists && !swaps })
}

/** ⭐ The one line after a Write that could not be. ⚠ Brought into sight: sideways it stands below the window's edge. */
@Composable
private fun SwapLacksLine(lacks: PromptEnhance.SwapLacks, tried: Int) {
    val spot = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(lacks, tried) { spot.bringIntoView() }
    Text(
        stringResource(if (lacks == PromptEnhance.SwapLacks.PHOTO) R.string.swap_needs_photo else R.string.swap_needs_mask),
        style = NoteTextStyle, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.bringIntoViewRequester(spot),
    )
}

/**
 * ⚠ Describe and Enhance keep what was picked in them for ONE box of ONE flow: the page stays when another flow opens on it, and the
 * old character's picture went with the new flow's swap. [opened]: starter flows share their node ids, so the flow counts too.
 */
@androidx.compose.runtime.Composable
internal fun PerPromptBox(nodeId: String, name: String, content: @androidx.compose.runtime.Composable () -> Unit) =
    androidx.compose.runtime.key(nodeId, name, PromptFlow.opened) { androidx.compose.runtime.CompositionLocalProvider(LocalPromptBox provides (nodeId to name), content) }

/** Counts the flows opened ([com.abrah.nightmare.HarnessViewModel.openWorkflow]), for [PerPromptBox] and a prompt box's Back. */
internal object PromptFlow { var opened by mutableStateOf(0) }

/** ⭐ Writes a character swap's prompt for a Prompt node's box; null in a build without the characters ([com.abrah.nightmare.vlm.SwapNames.here]). */
internal val LocalSwapPrompt = androidx.compose.runtime.staticCompositionLocalOf<((node: String, param: String, second: String?, done: (SwapPrompt.Result?) -> Unit) -> Unit)?> { null }

/** ⭐ The flow's picture as Describe shows its pictures, and the switch that leaves it out. [sees]: whether the model picked can read one. */
@Composable
private fun FlowPicture(picture: EnhancePicture, on: Boolean, sees: Boolean, /** Null: the picture is always read. */ onLook: ((Boolean) -> Unit)?) = Column(
    verticalArrangement = Arrangement.spacedBy(Space.xs),
) {
    Box(Modifier.size(CELL).clip(RoundedCornerShape(Radius.control)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        picture.bitmap?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, alpha = if (on) 1f else 0.4f, modifier = Modifier.fillMaxSize())
        }
    }
    if (onLook != null) SwitchRow(
        stringResource(R.string.enhance_look), stringResource(R.string.enhance_look_hint), on, onLook, enabled = sees,
        note = stringResource(R.string.enhance_no_eyes).takeIf { !sees },
    )
}

/**
 * ⭐ The one answer window: nothing is written unread. [swapped]: which character a swap took and who goes, so a wrong pick is seen
 * before a render.
 * ⭐ Its text can be selected and copied (the user, 2026-12-30).
 * [onAdd] null: the box is empty. [onAgain] null: the model would say the same.
 */
@Composable
private fun PromptAnswer(text: String, onUse: () -> Unit, onAdd: (() -> Unit)?, onAgain: (() -> Unit)?, onCancel: () -> Unit, swapped: SwapPrompt.Result? = null) = StudioDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.prompt_answer_title)) },
    text = {
        Column(Modifier.fillMaxWidth()) {
            if (swapped != null) Column(Modifier.padding(bottom = Space.s)) {
                val who = if (swapped.series.isEmpty()) swapped.character else swapped.character + ", " + swapped.series
                if (who.isNotEmpty()) Text(stringResource(R.string.swap_taken, who), style = MaterialTheme.typography.labelLarge)
                swapped.fromPicture?.let {
                    Text(stringResource(if (it) R.string.swap_look_picture else R.string.swap_look_usual), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                swapped.goes?.let { Text(stringResource(R.string.swap_goes, it), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            androidx.compose.foundation.text.selection.SelectionContainer { Text(text, style = MaterialTheme.typography.bodyMedium) }
            com.abrah.nightmare.ui.CopyAction(text, Modifier.align(Alignment.End))
        }
    },
    confirmButton = {
        // ⚠ The stack gives its first two a row each: without Add, Try again has one of its own and Cancel the next.
        DialogButtonStack {
            val wide = Modifier.fillMaxWidth()
            StudioButton(onClick = onUse, modifier = wide) { Text(stringResource(R.string.enhance_use)) }
            if (onAdd != null) StudioOutlinedButton(onClick = onAdd, modifier = wide) { Text(stringResource(R.string.describe_add)) }
            if (onAgain != null) StudioOutlinedButton(onClick = onAgain, modifier = wide) { Text(stringResource(R.string.enhance_again)) }
            StudioOutlinedButton(onClick = onCancel, modifier = wide) { Text(stringResource(R.string.cancel)) }
        }
    },
)

/** ⭐ While the model writes. [live]: its answer as it comes (GitHub #120: tens of seconds of a bare spinner read as a hang). */
@Composable
private fun PromptWorking(title: Int, line: Int, live: Boolean, onCancel: () -> Unit) = StudioDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(title)) },
    text = {
        // ⭐ An update of the engine comes first, once ([com.abrah.nightmare.vlm.VlmEngine.update]).
        val coming by com.abrah.nightmare.vlm.VlmEngine.coming.collectAsState()
        val again by VisionDescriber.again.collectAsState()
        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                StudioCircularProgress(Modifier.size(24.dp))
                Text(stringResource(if (coming != null) R.string.prompt_engine_coming else again ?: line), style = MaterialTheme.typography.bodyMedium)
            }
            coming?.let { p -> com.abrah.nightmare.ui.StudioLinearProgress({ p.fraction }, Modifier.fillMaxWidth()) }
            if (live) {
                val soFar by VisionDescriber.live.collectAsState()
                if (soFar.isNotBlank()) Text(soFar.trim(), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    },
    confirmButton = {},
    dismissButton = { StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
)

/** ⭐ A character swap's own picture of who comes in ([com.abrah.nightmare.vlm.SwapLook]); none by default. */
@Composable
private fun SecondPicture(photo: String?, onPick: () -> Unit, onClear: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
    com.abrah.nightmare.ui.NameWithInfo(stringResource(R.string.swap_second), stringResource(R.string.swap_second_hint), small = true)
    PictureStrip(emptyList(), photo, photo, onSelect = {}, onPick = onPick, onRemove = onClear)
}

/**
 * ⭐ The pictures of the canvas, one from the phone, and the way to pick that one. A tap only selects (the user, 2026-12-29).
 * ⭐ The phone's own has an x ([onRemove], the user, 2026-12-30); the canvas's pictures are the flow's and have none.
 */
@Composable
private fun PictureStrip(
    pictures: List<DescribePicture>,
    photo: String?,
    selected: String?,
    onSelect: (String) -> Unit,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val thumb by produceState<ImageBitmap?>(null, photo) {
        value = photo?.let { uri ->
            withContext(Dispatchers.IO) {
                runCatching {
                    com.abrah.nightmare.AddObjects.load(ctx, uri)?.let { b ->
                        val k = THUMB_PX / minOf(b.width, b.height).toFloat()
                        if (k >= 1f) b else android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
                    }?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    Row(
        // ⚠ Room above for the x's touch target, which the window's scroll would cut off.
        Modifier.fillMaxWidth().padding(top = if (photo != null) REMOVE_OUT else 0.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        for (p in pictures) PictureCell(p.label, p.bitmap, p.imageId == selected) { onSelect(p.imageId) }
        if (photo != null) Box {
            PictureCell(stringResource(R.string.describe_your_photo), thumb, photo == selected) { onSelect(photo) }
            // ⚠ Half out of the corner: 48dp inside a 76dp picture would cover its middle, and a tap to select would remove it.
            HintIconButton(
                onClick = onRemove, hint = stringResource(R.string.agent_detach),
                modifier = Modifier.align(Alignment.TopEnd).offset(x = REMOVE_OUT, y = -REMOVE_OUT),
            ) {
                Box(
                    Modifier.size(24.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp)) }
            }
        }
        val fromPhone = stringResource(R.string.describe_from_phone)
        Column(Modifier.width(CELL).clickable(role = Role.Button, onClick = onPick), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(CELL).border(1.dp, MaterialTheme.studio.controlBorder, RoundedCornerShape(Radius.control)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Add, contentDescription = null, tint = MaterialTheme.studio.accentText) }
            Text(fromPhone, style = NoteTextStyle, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun PictureCell(label: String, bitmap: ImageBitmap?, selected: Boolean, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(Radius.control)
    Column(
        Modifier.width(CELL).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(CELL).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (selected) Modifier.border(BorderStroke(3.dp, MaterialTheme.studio.accentText), shape) else Modifier),
        ) {
            bitmap?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().padding(if (selected) 3.dp else 0.dp))
            }
        }
        Text(label, style = NoteTextStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val CELL = 76.dp

/** ⭐ How far the x's 48dp target stands out of its picture, so the 24dp circle inside it sits in the corner. */
private val REMOVE_OUT = 12.dp
private const val THUMB_PX = 256

/** ⭐ Describe's model and, where it can write more than one way, the way. ⚠ Only what the model picked can write. */
@Composable
private fun DescribeModel(
    mode: DescribeMode,
    visionMode: DescribeMode?,
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)?,
    beforeOffer: () -> Unit,
    onMode: (DescribeMode) -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val source = remember { VisionDescriber.source(ctx, picture = true) }
    val vision = source?.let { modelName(it) } ?: stringResource(R.string.describe_vlm)
    val florence = stringResource(R.string.describe_model_florence)
    val wd = stringResource(R.string.describe_model_wd)
    Chooser(
        stringResource(R.string.enhance_model),
        stringResource(
            when {
                mode.vision != null -> R.string.describe_vlm_hint
                mode == DescribeMode.TAGS -> R.string.describe_tags_hint
                else -> R.string.describe_words_hint
            },
        ),
        listOfNotNull(vision.takeIf { visionMode != null }, florence, wd),
        when {
            mode.vision != null -> vision
            mode == DescribeMode.TAGS -> wd
            else -> florence
        },
        onPick = { n ->
            onMode(
                when (n) {
                    florence -> if (mode == DescribeMode.SHORT) mode else DescribeMode.DETAILED
                    wd -> DescribeMode.TAGS
                    else -> if (mode.vision != null) mode else visionMode ?: mode
                },
            )
        },
        variesInLength = true,
    )
    if (mode.vision != null && source != null && !source.shipped) ShippedModelLink(picture = true, onGetPromptModel, beforeOffer)
    val forms = when {
        mode.vision != null -> listOfNotNull(
            DescribeMode.VLM_TAGS to stringResource(R.string.describe_tags),
            DescribeMode.VLM_PROSE to stringResource(R.string.describe_vlm_prose),
            (DescribeMode.VLM_LAYOUT to stringResource(R.string.layout_tab)).takeIf { visionMode == DescribeMode.VLM_LAYOUT },
        )
        mode == DescribeMode.TAGS -> emptyList()
        else -> listOf(DescribeMode.SHORT to stringResource(R.string.describe_short), DescribeMode.DETAILED to stringResource(R.string.describe_detailed))
    }
    if (forms.isNotEmpty()) {
        Chooser(
            stringResource(R.string.describe_vlm_form), null, forms.map { it.second },
            forms.first { it.first == mode }.second,
            onPick = { w -> onMode(forms.first { it.second == w }.first) },
        )
    }
}

@Composable
internal fun modelName(s: PromptSources.Source): String {
    val (name, from) = PromptSources.shown(s, stringResource(R.string.describe_vlm))
    return if (from == null) name else stringResource(R.string.prompt_model_option, name, from)
}

/** ⭐ The model that writes: a choice when the phone has more than one, else its name. */
@Composable
private fun EnhanceModel(onGetPromptModel: ((forEnhance: Boolean) -> Unit)?, onPicked: () -> Unit, beforeOffer: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val models = remember { VisionDescriber.enhanceChoices(ctx) }
    val names = models.map { modelName(it) }
    var picked by remember { mutableStateOf(VisionDescriber.source(ctx, picture = false)?.kind) }
    val set: (PromptSources.Kind) -> Unit = { picked = it; EnhanceSettings.setModel(ctx, it); onPicked() }
    if (picked == null && models.isNotEmpty()) {
        // ⭐ One NPU session (the 8 Gen 2): a big encoder runs only when picked, so none is shown as in use.
        models.forEachIndexed { i, m -> StudioTextButton(onClick = { set(m.kind) }) { Text(stringResource(R.string.prompt_model_use, names[i])) } }
        ShippedModelLink(picture = false, onGetPromptModel, beforeOffer)
    } else if (models.size > 1) {
        Chooser(
            stringResource(R.string.enhance_model), null, names,
            names[models.indexOfFirst { it.kind == picked }.coerceAtLeast(0)],
            onPick = { n -> set(models[names.indexOf(n)].kind) },
            variesInLength = true,
        )
        ShippedModelLink(picture = false, onGetPromptModel, beforeOffer)
    } else {
        PromptModelLine(picture = false, onGetPromptModel = onGetPromptModel, beforeOffer = beforeOffer)
    }
}

/**
 * ⭐ TG-009 (the owner, 2026-12-24): the one model there is, named; when it is an image model's text encoder, the shipped model's
 * download is one tap away ([beforeOffer] closes the dialog under the popup). Nothing when no model is on the phone: the button itself
 * asks for the download.
 */
@Composable
private fun PromptModelLine(picture: Boolean, onGetPromptModel: ((forEnhance: Boolean) -> Unit)?, beforeOffer: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val source = remember(picture) { VisionDescriber.source(ctx, picture) } ?: return
    val (name, from) = PromptSources.shown(source, stringResource(R.string.describe_vlm))
    Text(
        if (from == null) stringResource(R.string.prompt_model_used, name) else stringResource(R.string.prompt_model_from, name, from),
        style = NoteTextStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!source.shipped) ShippedModelLink(picture, onGetPromptModel, beforeOffer)
}

/** ⭐ The shipped prompt model's download. ⚠ None once it is on the phone: an encoder can then be the person's own pick. */
@Composable
private fun ShippedModelLink(picture: Boolean, onGetPromptModel: ((forEnhance: Boolean) -> Unit)?, beforeOffer: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    if (onGetPromptModel == null || remember { VisionDescriber.isInstalled(ctx) }) return
    StudioTextButton(onClick = { beforeOffer(); onGetPromptModel(!picture) }) {
        // ⚠ With its files here only the engine is fetched: "Download Smart describe" read as if the model were gone.
        Text(stringResource(R.string.prompt_model_download, stringResource(remember { VisionDescriber.missing(ctx) }.labelRes)))
    }
}
