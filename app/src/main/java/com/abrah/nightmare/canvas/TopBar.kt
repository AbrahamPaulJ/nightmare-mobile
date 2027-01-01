package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.IconHintBubble
import com.abrah.nightmare.ui.iconHint
import com.abrah.nightmare.ui.rememberIconHint
import com.abrah.nightmare.ui.studio
import kotlinx.coroutines.launch

/** ⭐ The top row's height, and that of the view button and the model's container in it: a tap above or below them counts. */
private val ROW = 52.dp
private val BOX = 40.dp

/** The model's arrows with their 4dp to the container's end. */
private val SWAP_CELL = 22.dp

/**
 * ⭐ How wide the row's fixed parts are: from 384dp on as drawn, down to 320dp a little less each, so that the model's name, which has the rest, stays
 * readable. ⭐⭐ Measured from what is SEEN, not from the touch cells (the user, 2026-12-31: "dont u care abt vertical horizontal spcaings"): one [gap]
 * between ☰, the view button and the model, and one [margin] at both ends. The touch cells meet in the middle of the gaps, the outer ones reach the row's ends.
 * ⭐ Save and Results are larger and stand further apart (the user's pick of drawings, 2027-01-02: Results was "too cramped"); the view button gives the room, at
 * every width as much as they take, so the model's name has no less than before.
 */
private class RowWidths(row: Dp) {
    private val t = ((row - 320.dp) / 64.dp).coerceIn(0f, 1f)
    private fun of(narrow: Number, wide: Number) = androidx.compose.ui.unit.lerp(narrow.toFloat().dp, wide.toFloat().dp, t)
    val margin = of(8, 12)
    val gap = of(6, 8)

    /** From the model to Save, and from Save to Results. */
    val saveGap = of(6, 11)
    val iconGap = of(7.5, 13)

    /** The drawn part of Save and Results. */
    val icon = of(21, 23.5)
    val viewNameMost = of(62, 84.5)
    val viewPad = of(4, 5.5)
    val arrows = of(21, 22.5)
    val arrowsIcon = of(16, 17)
    val logo = of(22, 24)

    /** From the logo to the model's name. */
    val nameGap = of(5, 7)

    /** How far ☰ stands from the middle of its cell, towards the row's middle; Save and Results from theirs, to the right. */
    val outerShift = (margin - gap / 2) / 2
    val saveShift = (saveGap - iconGap) / 4
    val resultsShift = (iconGap / 2 - margin) / 2
}

/**
 * ⭐⭐⭐ The shell's ONE top row, upright and sideways (the user, 2026-12-30: "we should compact them vertically as much as possible";
 * "no name, one row"): ☰ over the build · the view button · the model with the logo · Save · Results. The word Nightmare is in
 * the sidebar (`ui/ShellDrawer.kt`). ⭐ His pick of drawings, twice that day: arrows at the view button's side, the model in a container that takes the rest; the logo in it, beside the name (his picture, 2026-12-31).
 */
@Composable
internal fun TopBar(
    onMenu: () -> Unit,
    onSave: () -> Unit,
    /** ⭐ Results, right of Save (the user, 2026-10-11): the sidebar's row, one tap closer. */
    onResults: () -> Unit,
    /** ⭐ The model the flow renders with; a tap opens Models (the user, 2026-10-13). */
    modelLabel: String,
    mainView: com.abrah.nightmare.MainView,
    onView: (com.abrah.nightmare.MainView) -> Unit,
    modifier: Modifier = Modifier,
    onModels: () -> Unit = {},
    hideChat: Boolean = false,
    /** ⭐ The app's build and the phone's NPU, for a screenshot; null (a test's page) draws none. */
    build: com.abrah.nightmare.ui.AppBuild? = null,
) {
    // ⭐⭐ The toggle lights on the TAP's frame; the view is switched on the next one — drawing a
    // whole view in the same frame held the highlight back (the user, 2026-10-08).
    // ⚠ The tap's own pick wins until the view has changed; otherwise the view itself. Never a
    // copy updated by an effect: that lagged a frame, the slow frame (2026-10-09).
    var tapped by remember { mutableStateOf<com.abrah.nightmare.MainView?>(null) }
    LaunchedEffect(mainView) { tapped = null }
    val picked = tapped ?: mainView
    val tileScope = rememberCoroutineScope()
    val go: (com.abrah.nightmare.MainView) -> Unit = { v ->
        tapped = v
        tileScope.launch {
            androidx.compose.runtime.withFrameNanos { }
            onView(v)
        }
    }
    LaunchedEffect(build) { com.abrah.nightmare.ui.ShellAnchors.build = build }
    val menu: @Composable (RowWidths) -> Unit = { w ->
        LaunchedEffect(w) { com.abrah.nightmare.ui.ShellAnchors.menuShift = w.outerShift }
        HintIconButton(
            onClick = onMenu,
            hint = stringResource(R.string.shell_menu),
            shape = com.abrah.nightmare.ui.MENU_SHAPE,
            // ⭐ Reported for the sheets' live copy ([com.abrah.nightmare.ui.ShellAnchors]).
            modifier = Modifier.size(w.margin + com.abrah.nightmare.ui.MENU_WIDTH + w.gap / 2, ROW).onGloballyPositioned { c ->
                val p = c.positionOnScreen()
                com.abrah.nightmare.ui.ShellAnchors.menu = androidx.compose.ui.geometry.Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
            },
        ) { com.abrah.nightmare.ui.MenuGlyph(build, w.outerShift) }
    }
    val views = viewsOffered(hideChat)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val w = remember(maxWidth) { RowWidths(maxWidth) }
        val view = rememberViewNameFit(views, w)
        Row(Modifier.fillMaxWidth().height(ROW), verticalAlignment = Alignment.CenterVertically) {
            menu(w)
            ViewSwitch(picked, go, views, view, w)
            CurrentModel(modelLabel, onModels, w, Modifier.weight(1f))
            // ⚠ The sidebar's own icons and words, so the two ways in look like one thing.
            TopIcon(com.abrah.nightmare.ui.SaveIcon, w, stringResource(R.string.canvas_cd_save_flow), onSave)
            TopIcon(com.abrah.nightmare.ui.ResultsIcon, w, stringResource(R.string.nav_results), onResults, last = true)
        }
    }
}

/** ⚠ Both icons are drawn in 18 of their 24 units: the picture is that much larger than [RowWidths.icon]. */
@Composable
private fun TopIcon(icon: ImageVector, w: RowWidths, hint: String, onClick: () -> Unit, last: Boolean = false) =
    HintIconButton(onClick = onClick, hint = hint, modifier = Modifier.size(w.icon + w.iconGap / 2 + if (last) w.margin else w.saveGap / 2, ROW)) {
        Icon(
            icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.offset(x = if (last) w.resultsShift else w.saveShift).requiredSize(w.icon * 24 / 18),
        )
    }

/** Letter heights of the model's name: [first] its first word, on a line of its own, [rest] what follows under it. [broken]: one size, and a word may break anywhere. */
internal data class NameFit(val first: Float, val rest: Float, val broken: Boolean = false)

private const val FIRST_LARGEST = 14f
private const val REST_LARGEST = 12f

/** Below these a name breaks inside a word rather than getting smaller: a file's name without spaces, and one whose words are too long for the row. */
private const val ALONE_LEAST = 9f
private const val FIRST_LEAST = 4.5f
private const val REST_LEAST = 4f
private const val NAME_STEP = 0.25f

/** ⚠ Above this size a plain word is not cut ([cutsAWord]). */
private const val CUT_MOST = 6f

/** ⚠ Above this size no line of one or two letters is left at the end of a broken name. */
private const val SHORT_END_LEAST = 5f

/** The name's room in its container's 40. */
private val NAME_HEIGHT = 38.dp

/**
 * ⭐⭐ The largest letters in which the WHOLE name stands in the row (the user, 2026-12-30: "the model name needs to show in full, no compromise. The first
 * word of model name can stay relatively bigger but squeeze in the rest … doesnt matter how small"). ⚠ There is no smallest size and no "…".
 * [fits] says whether the name stands in the room so; asked with `rest` 0 it is about the first word alone. [alone]: a name of one word.
 */
internal fun fitName(alone: Boolean, scale: Float = 1f, fits: (NameFit) -> Boolean): NameFit {
    fun down(from: Float, to: Float) = generateSequence(from) { it - NAME_STEP }.takeWhile { it >= to }
    val first = down(FIRST_LARGEST * scale, if (alone) ALONE_LEAST else FIRST_LEAST).firstOrNull { fits(NameFit(it, 0f)) }
    if (alone && first != null) return NameFit(first, 0f)
    if (first != null) for (a in down(first, FIRST_LEAST)) {
        down(minOf(a - 1, REST_LARGEST * scale), REST_LEAST).map { NameFit(a, it) }.firstOrNull(fits)?.let { return it }
    }
    var size = REST_LARGEST * scale
    while (size > 1f && !fits(NameFit(size, 0f, broken = true))) size -= NAME_STEP
    return NameFit(size, 0f, broken = true)
}

/** ⭐ The large first line of a name: its first word, with the version that belongs to it ("Krea 2" over "Identity Edit") while something is left for the second. */
internal fun nameHead(label: String): String = VERSIONED.find(label)?.groupValues?.get(1) ?: label.substringBefore(' ')

private val VERSIONED = Regex("^(\\p{L}\\S* \\d[\\d.]*) +\\S")

private val WORD_IN_WORD = Regex("(?<=[a-z])(?=[A-Z])")

/** ⚠ Whether [lines] cut a word of a plain name, no file's: only where it could not be read any smaller. */
internal fun cutsAWord(label: String, lines: List<String>): Boolean =
    label.none { it in " _.-" } && lines.zipWithNext().any { (a, b) -> !(a.last().isLowerCase() && b.first().isUpperCase()) }

/** ⭐ The lines of a name too long for whole words: it breaks after a space, "_", "-" and ".", and inside a piece only where the piece alone is wider than the row. */
internal fun nameLines(label: String, fits: (String) -> Boolean): List<String> {
    // ⭐ One word of two ("AbsoluteReality"): where the second begins, before anywhere else.
    val parts = if (label.any { it in " _.-" }) emptyList() else label.split(WORD_IN_WORD)
    if (parts.size > 1 && !fits(label) && parts.all(fits)) return parts.fold(emptyList<String>()) { l, p -> if (l.isNotEmpty() && fits(l.last() + p)) l.dropLast(1) + (l.last() + p) else l + p }
    val lines = mutableListOf("")
    for (piece in label.split(Regex("(?<=[ _.-])"))) {
        if (fits((lines.last() + piece).trimEnd())) { lines[lines.lastIndex] += piece; continue }
        var left = piece
        if (lines.last().isNotEmpty()) lines += ""
        while (!fits(left.trimEnd()) && left.length > 1) {
            val n = (left.length - 1 downTo 1).first { it == 1 || fits(left.take(it)) }
            lines[lines.lastIndex] = left.take(n)
            lines += ""
            left = left.drop(n)
        }
        lines[lines.lastIndex] = left
    }
    return lines.map { it.trimEnd() }.filter { it.isNotEmpty() }
}

/**
 * ⭐ The model the flow renders with, whole at every width ([fitName]), in a container up to Save: the logo, the name beside it from its left edge on, the
 * arrows (the user's picture, 2026-12-31); a hold says it too. ⚠ ONE button, which opens Models: the logo and the arrows are no targets of their own.
 */
@Composable
private fun CurrentModel(name: String, onModels: () -> Unit, w: RowWidths, modifier: Modifier) {
    val title = stringResource(R.string.current_model)
    val hint = rememberIconHint(if (name.isBlank()) title else "$title: $name")
    val pressed = remember { MutableInteractionSource() }
    Box(
        modifier.fillMaxHeight()
            .iconHint(hint)
            // ⚠ The name in one piece: it is drawn as two texts.
            .semantics { text = AnnotatedString(name) }
            .clickable(pressed, indication = null, onClickLabel = stringResource(R.string.nav_models), onClick = onModels),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = w.gap / 2, end = w.saveGap / 2).height(BOX).testTag("model-box").clip(boxShape())
                .background(MaterialTheme.colorScheme.surfaceContainerHighest).indication(pressed, ripple()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.abrah.nightmare.ui.BrandLogo(w.logo, Modifier.padding(start = w.gap).testTag("top-logo"))
            ModelName(name, Modifier.weight(1f).fillMaxHeight().padding(start = w.nameGap))
            Box(Modifier.width(SWAP_CELL).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                Icon(com.abrah.nightmare.ui.SwapIcon, contentDescription = null, tint = MaterialTheme.studio.accentText, modifier = Modifier.size(18.dp).testTag("model-swap"))
            }
        }
        IconHintBubble(hint)
    }
}

/** ⭐ The two containers' corners; a pill like every other filled button with the Material 3 style on. */
@Composable
private fun boxShape() = RoundedCornerShape(if (com.abrah.nightmare.ui.LocalMaterial3.current) BOX / 2 else com.abrah.nightmare.ui.Radius.button)

@Composable
private fun ModelName(name: String, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val label = name.trim()
        val word = nameHead(label)
        val rest = label.drop(word.length).trim()
        val width = constraints.maxWidth
        // ⚠ The font setting moves it only a little: twice as large, the row holds no name at all.
        val scale = density.fontScale.coerceIn(0.85f, 1.25f)
        // ⚠ Measured once and scaled: a long name is tried in some twenty sizes. The 1 % is for the rounding.
        val lineWidths = remember(density) { mutableMapOf<String, Float>() }
        fun broken(size: Float) = nameLines(label) { line ->
            lineWidths.getOrPut(line) { measurer.measure(line, firstStyle(FIRST_LARGEST, density), maxLines = 1, softWrap = false).size.width.toFloat() } * size / FIRST_LARGEST * 1.01f <= width
        }
        val fit = remember(label, width, density) {
            if (label.isEmpty() || width <= 0) return@remember NameFit(FIRST_LARGEST, 0f)
            val room = with(density) { NAME_HEIGHT.roundToPx() }
            fun wide(t: String, style: TextStyle) = measurer.measure(t, style, maxLines = 1, softWrap = false).size.width
            fun high(t: String, style: TextStyle) = measurer.measure(t, style, constraints = Constraints(maxWidth = width)).size.height
            val longest = rest.split(' ').maxBy { it.length }
            fitName(alone = rest.isEmpty(), scale) { f ->
                when {
                    f.broken -> broken(f.first).let { lines ->
                        // ⚠ Each line once more in its own size: letters are not exactly as wide as scaled ones, and a name lost its last "s".
                        lines.size * high("X", firstStyle(f.first, density)) <= room && (f.first <= SHORT_END_LEAST || lines.last().length > 2) && (f.first <= CUT_MOST || !cutsAWord(label, lines)) &&
                            lines.all { wide(it, firstStyle(f.first, density)) <= width }
                    }
                    f.rest == 0f -> wide(word, firstStyle(f.first, density)) <= width
                    else -> wide(longest, restStyle(f.rest, density)) <= width &&
                        high(word, firstStyle(f.first, density)) + high(rest, restStyle(f.rest, density)) <= room
                }
            }
        }
        val strong = MaterialTheme.colorScheme.onSurface
        // ⚠ Each line a text of its own: a break put into the name would be read out and copied with it.
        val lines = remember(fit, label, width, density) { if (fit.broken) broken(fit.first) else emptyList() }
        if (fit.broken) Column {
            for (line in lines) BasicText(line, style = firstStyle(fit.first, density).copy(color = strong), maxLines = 1, softWrap = false)
        } else if (fit.rest == 0f) BasicText(label, style = firstStyle(fit.first, density).copy(color = strong)) else Column {
            BasicText(word, style = firstStyle(fit.first, density).copy(color = strong))
            BasicText(rest, style = restStyle(fit.rest, density).copy(color = lerp(strong, MaterialTheme.colorScheme.onSurfaceVariant, 0.5f)))
        }
    }
}

// ⚠ No line height of their own, so that small letters stand as close as they are small.
private fun firstStyle(size: Float, density: Density) = letters(size, density, FontWeight.SemiBold)
private fun restStyle(size: Float, density: Density) = letters(size, density, FontWeight.Normal)

private fun letters(size: Float, density: Density, weight: FontWeight) =
    TextStyle(fontFamily = com.abrah.nightmare.ui.Inter, fontWeight = weight, fontSize = with(density) { size.dp.toSp() })

/** The flow views the button goes round: Chat only where it is not hidden in Settings. */
private fun viewsOffered(hideChat: Boolean) =
    com.abrah.nightmare.MainView.entries.filter { it.isCanvas && !(hideChat && it == com.abrah.nightmare.MainView.AGENT) }

private fun viewGlyph(v: com.abrah.nightmare.MainView) = when (v) {
    com.abrah.nightmare.MainView.AGENT -> com.abrah.nightmare.ui.AgentIcon to R.string.agent_title
    com.abrah.nightmare.MainView.NODES -> com.abrah.nightmare.ui.NodesIcon to R.string.view_nodes
    else -> com.abrah.nightmare.ui.GraphIcon to R.string.view_graph
}

/** The view's name on its button, its letters and its room: one width for every view (the user, 2026-10-14: "remain the same size"). */
private data class ViewNameFit(val size: Float, val width: Dp)

private const val VIEW_LETTERS = 10.75f
private const val VIEW_LETTERS_MOST = 12f

/** ⭐ A longer name makes the button wider first ([RowWidths.viewNameMost]), and only then its letters smaller. */
@Composable
private fun rememberViewNameFit(views: List<com.abrah.nightmare.MainView>, w: RowWidths): ViewNameFit {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val names = views.map { stringResource(viewGlyph(it).second) }
    return remember(names, density, w) {
        fun width(size: Float) = with(density) { names.maxOf { measurer.measure(it, firstStyle(size, density), maxLines = 1, softWrap = false).size.width }.toDp() } + w.viewPad * 2
        val size = generateSequence((VIEW_LETTERS * density.fontScale).coerceIn(VIEW_LETTERS * 0.85f, VIEW_LETTERS_MOST)) { it - 0.25f }.first { it <= 6f || width(it) <= w.viewNameMost }
        ViewNameFit(size, width(size).coerceAtMost(w.viewNameMost))
    }
}

/** ⭐ The arrows' half: a step away from what stands on it, so white arrows on violet get a darker ground and a wallpaper's dark ones a lighter. */
internal fun arrowsGround(primary: Color, onPrimary: Color): Color = lerp(primary, if (onPrimary.luminance() > 0.5f) Color.Black else Color.White, 0.2f)

/**
 * ⭐⭐ The view button (the user's mock, 2026-10-11): ⚠ two targets in one button, the user's call: the arrows step to the next view (Chat, Default,
 * Advanced, round again); the name opens a menu of all three. ⭐ Side by side, in two shades (the user, 2026-12-30: "move the arrows back to the side …
 * so its easier to click"). ⚠ Both reach the row's edges, so a tap just above or below the button counts.
 * ⭐ A hold on the name says what the current view is, as a hold on the arrows says what they do (the user, 2026-12-28).
 */
@Composable
private fun ViewSwitch(
    selected: com.abrah.nightmare.MainView,
    onPick: (com.abrah.nightmare.MainView) -> Unit,
    views: List<com.abrah.nightmare.MainView>,
    fit: ViewNameFit,
    w: RowWidths,
) {
    var menu by remember { mutableStateOf(false) }
    val side = w.gap / 2
    val ground = MaterialTheme.colorScheme.primary
    val on = MaterialTheme.colorScheme.onPrimary
    val onName = remember { MutableInteractionSource() }
    val onArrows = remember { MutableInteractionSource() }
    val choose = stringResource(R.string.views_choose_cd)
    val name = stringResource(viewGlyph(selected).second)
    val about = rememberIconHint(stringResource(
        when (selected) {
            com.abrah.nightmare.MainView.AGENT ->
                if (com.abrah.nightmare.vlm.PhoneChat.offered) R.string.views_info_chat_phone else R.string.views_info_chat
            com.abrah.nightmare.MainView.NODES -> R.string.views_info_default
            else -> R.string.views_info_advanced
        },
    ))
    val next = rememberIconHint(stringResource(R.string.views_next_cd))
    Box(Modifier.size(fit.width + w.arrows + side * 2, ROW), contentAlignment = Alignment.Center) {
        // The two shades, and in each what a press lights: the targets over them are higher.
        Row(Modifier.padding(horizontal = side).fillMaxWidth().height(BOX).clip(boxShape())) {
            Box(Modifier.width(fit.width).fillMaxHeight().background(ground).indication(onName, ripple(color = on)))
            Box(Modifier.width(w.arrows).fillMaxHeight().background(arrowsGround(ground, on)).indication(onArrows, ripple(color = on)))
        }
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier.width(side + fit.width).fillMaxHeight()
                    // ⚠ The hint is the button's description too: without its name first a screen reader would not say which view this is.
                    .semantics { contentDescription = "$name. ${about.text}" }
                    .iconHint(about)
                    .clickable(onName, indication = null, onClickLabel = choose) { menu = true }.padding(start = side),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(name, style = firstStyle(fit.size, LocalDensity.current).copy(color = on), maxLines = 1, softWrap = false)
                IconHintBubble(about)
            }
            Box(
                Modifier.width(w.arrows + side).fillMaxHeight()
                    .iconHint(next)
                    .clickable(onArrows, indication = null) { onPick(views[(views.indexOf(selected) + 1) % views.size]) }.padding(end = side),
                contentAlignment = Alignment.Center,
            ) {
                Icon(com.abrah.nightmare.ui.SwapIcon, contentDescription = null, tint = on, modifier = Modifier.size(w.arrowsIcon))
                IconHintBubble(next)
            }
        }
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, offset = androidx.compose.ui.unit.DpOffset(side, 0.dp)) {
            for (v in views) {
                val (picture, label) = viewGlyph(v)
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    leadingIcon = { Icon(picture, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onPick(v) },
                )
            }
        }
    }
}
