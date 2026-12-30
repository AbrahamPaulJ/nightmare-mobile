package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.IconHintBubble
import com.abrah.nightmare.ui.iconHint
import com.abrah.nightmare.ui.rememberIconHint
import com.abrah.nightmare.ui.studio
import kotlinx.coroutines.launch

/** ⭐ The top row's height: a 48dp target and nothing round it. */
private val ROW = 48.dp

/** ⚠ An icon of the top row, narrower than it is high: at 48 each, four of them left the model's name no room at 384dp. */
private val ICON_WIDTH = 40.dp

/** ⭐ …and what they give up before the logo has to go (seen in a drawing of the row at 384dp). */
private val ICON_WIDTH_TIGHT = 37.dp

/** ⭐ The least room the model's name is given before something else leaves the row: about 12 letters on each of its two lines. */
private val MODEL_ROOM = 72.dp

/** What the model's name may shrink to, 12sp to 11; a longer word ends in "…". */
private val NAME_SIZES = listOf(1f, 11.5f / 12, 11f / 12)

private val NAME_PAD_START = 8.dp
private val NAME_PAD_END = 4.dp

private val LOGO = 24.dp

/** The logo and the gap after it. */
private val LOGO_ROOM = 32.dp

/** The view button's icon and the gap after it. */
private val VIEW_ICON = 22.dp

/** ⚠ Everything of the view button but its icon and its name: the edge 3 + 3, the name's sides 8 + 0, the arrows 6 + 18 + 6. */
private val VIEW_AROUND = 44.dp

/** ⭐ What the top row shows beside the menu, the view button, the model, Save and Results, which always stay. */
internal data class TopRowFit(val viewIcon: Boolean, val viewName: Boolean, val logo: Boolean, val iconWidth: Dp = ICON_WIDTH)

/**
 * ⭐ What stays when the row is narrow, in the order things leave it: the view button's icon (its name stays), the space between the icons, the logo, then the
 * view button's name (its icon is back; a screen reader still says the name). [spare] is what the model would get with all of them, [whole] what its name takes on two lines:
 * all but the view button's name goes before a letter of it does.
 * ⚠ Never the model: it is nowhere else on the page. ⚠ Never Save: a person looks for a button where it was.
 */
internal fun topRowFit(spare: Dp, icons: Int = 2, /** What the name's longest word takes: "MOSS-Image" was "MOSS-I…" beside a logo. */ word: Dp = 0.dp, whole: Dp = 0.dp): TopRowFit {
    val need = maxOf(MODEL_ROOM, word)
    val want = maxOf(need, whole)
    if (spare >= want) return TopRowFit(viewIcon = true, viewName = true, logo = true)
    val bare = spare + VIEW_ICON
    if (bare >= want) return TopRowFit(viewIcon = false, viewName = true, logo = true)
    val tight = bare + (ICON_WIDTH - ICON_WIDTH_TIGHT) * icons
    val named = tight + LOGO_ROOM >= need
    return TopRowFit(viewIcon = !named, viewName = named, logo = tight >= want, iconWidth = ICON_WIDTH_TIGHT)
}

/**
 * ⭐⭐⭐ The shell's ONE top row, upright and sideways (the user, 2026-12-30: "we should compact them vertically as much as possible";
 * "no name, one row"): ☰ · the logo · the view button · the model · Fit more (Default view) · Save · Results. The word Nightmare and the build are in the
 * sidebar (`ui/ShellDrawer.kt`). ⚠ It replaced two rows of 112dp (`docs/LEGACY.md` §9).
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
    /** ⭐ Opens the Default view's zoom mode ([ZoomMode]); null where the page has none. */
    onZoom: (() -> Unit)? = null,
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
    val menu: @Composable () -> Unit = {
        HintIconButton(
            onClick = onMenu,
            hint = stringResource(R.string.shell_menu),
            // ⭐ Reported for the sheets' live copy ([com.abrah.nightmare.ui.ShellAnchors]).
            modifier = Modifier.size(ROW).onGloballyPositioned { c ->
                val p = c.positionOnScreen()
                com.abrah.nightmare.ui.ShellAnchors.menu = androidx.compose.ui.geometry.Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
            },
        ) { Icon(Icons.Filled.Menu, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) }
    }
    val views = viewsOffered(hideChat)
    // ⚠ Measured, not guessed from the width: the names are longer in Russian, and a large font moves it as much as the screen does.
    val measurer = rememberTextMeasurer()
    val name = MaterialTheme.typography.labelLarge
    val names = views.map { stringResource(viewGlyph(it).second) }
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        val button = with(LocalDensity.current) { names.maxOf { measurer.measure(it, name, maxLines = 1).size.width }.toDp() } + VIEW_AROUND
        val icons = if (onZoom != null) 3 else 2
        val small = MaterialTheme.typography.labelSmall.let { it.copy(fontSize = it.fontSize * NAME_SIZES.last()) }
        val word = with(LocalDensity.current) { measurer.measure(modelLabel.split(' ').maxBy { it.length }, small, maxLines = 1).size.width.toDp() } + NAME_PAD_START + NAME_PAD_END + 1.dp
        val label = MaterialTheme.typography.labelSmall
        val density = LocalDensity.current
        val whole = remember(modelLabel, label, density) { with(density) { twoLines(modelLabel) { measurer.measure(it, label, maxLines = 1).size.width }.toDp() } + NAME_PAD_START + NAME_PAD_END + 1.dp }
        val fit = topRowFit(spare = maxWidth - ROW - LOGO_ROOM - VIEW_ICON - button - ICON_WIDTH * icons, icons, word, whole)
        Row(Modifier.fillMaxWidth().height(ROW), verticalAlignment = Alignment.CenterVertically) {
            menu()
            if (fit.logo) com.abrah.nightmare.ui.BrandLogo(LOGO, Modifier.padding(end = LOGO_ROOM - LOGO))
            ViewSwitch(picked, go, views, icon = fit.viewIcon, named = fit.viewName)
            CurrentModel(modelLabel, onModels, Modifier.weight(1f))
            onZoom?.let { TopIcon(com.abrah.nightmare.ui.FitMoreIcon, stringResource(R.string.zoom_fit), it, fit.iconWidth, MaterialTheme.studio.accentText) }
            // ⚠ The sidebar's own icons and words, so the two ways in look like one thing.
            TopIcon(com.abrah.nightmare.ui.SaveIcon, stringResource(R.string.canvas_cd_save_flow), onSave, fit.iconWidth)
            TopIcon(com.abrah.nightmare.ui.ResultsIcon, stringResource(R.string.nav_results), onResults, fit.iconWidth)
        }
    }
}

/** ⭐ The least width in which [text] stands on two lines. */
internal fun twoLines(text: String, width: (String) -> Int): Int =
    text.trim().split(' ').let { w -> (1..w.size).minOf { n -> maxOf(width(w.take(n).joinToString(" ")), width(w.drop(n).joinToString(" "))) } }

@Composable
private fun TopIcon(icon: ImageVector, hint: String, onClick: () -> Unit, width: Dp, tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    HintIconButton(onClick = onClick, hint = hint, modifier = Modifier.size(width, ROW)) {
        Icon(icon, contentDescription = null, tint = tint)
    }

/** ⭐ The model the flow renders with, on up to two small lines; a hold says the whole name, a tap opens Models. */
@Composable
private fun CurrentModel(name: String, onModels: () -> Unit, modifier: Modifier) {
    val title = stringResource(R.string.current_model)
    val hint = rememberIconHint(if (name.isBlank()) title else "$title: $name")
    Box(
        modifier.fillMaxHeight().clip(RoundedCornerShape(com.abrah.nightmare.ui.Radius.badge))
            .iconHint(hint)
            .clickable(onClickLabel = stringResource(R.string.nav_models), onClick = onModels)
            .padding(start = NAME_PAD_START, end = NAME_PAD_END),
        contentAlignment = Alignment.CenterStart,
    ) {
        // ⚠ A name of one long word ("AbsoluteReality") was broken in the middle at 360dp: it gets smaller until its longest word fits.
        BoxWithConstraints(contentAlignment = Alignment.CenterStart) {
            val measurer = rememberTextMeasurer()
            val style = MaterialTheme.typography.labelSmall
            val word = name.split(' ').maxBy { it.length }
            val fit = NAME_SIZES.firstOrNull { measurer.measure(word, style.copy(fontSize = style.fontSize * it), maxLines = 1).size.width <= constraints.maxWidth }
            Text(name, style = style.copy(fontSize = style.fontSize * (fit ?: NAME_SIZES.last())), color = MaterialTheme.colorScheme.onSurface, maxLines = if (fit == null) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
        IconHintBubble(hint)
    }
}

/** The flow views the button goes round: Chat only where it is not hidden in Settings. */
private fun viewsOffered(hideChat: Boolean) =
    com.abrah.nightmare.MainView.entries.filter { it.isCanvas && !(hideChat && it == com.abrah.nightmare.MainView.AGENT) }

private fun viewGlyph(v: com.abrah.nightmare.MainView) = when (v) {
    com.abrah.nightmare.MainView.AGENT -> com.abrah.nightmare.ui.AgentIcon to R.string.agent_title
    com.abrah.nightmare.MainView.NODES -> com.abrah.nightmare.ui.NodesIcon to R.string.view_nodes
    else -> com.abrah.nightmare.ui.GraphIcon to R.string.view_graph
}

/**
 * ⭐⭐ The view button (the user's mock, 2026-10-11): the CURRENT view, filled violet, so the model
 * name gets the room the three-part toggle took. ⚠ Two targets in one pill, the user's call: the
 * ⇄ steps to the next view (Chat, Default, Advanced, round again); the icon and name open a menu
 * of all three. It replaced the segmented toggle (`docs/LEGACY.md` §9).
 * ⭐ A hold on the name says what the current view is, as a hold on the ⇄ says what that does (the user, 2026-12-28). It was an
 * ⓘ after the model's name, which read as the model's.
 */
@Composable
private fun ViewSwitch(
    selected: com.abrah.nightmare.MainView,
    onPick: (com.abrah.nightmare.MainView) -> Unit,
    views: List<com.abrah.nightmare.MainView>,
    /** ⚠ False on a narrow phone: the name says which view it is, and the model needs the room more ([TopBar]). */
    icon: Boolean = true,
    named: Boolean = true,
) {
    var menu by remember { mutableStateOf(false) }
    // ⭐ A pill like every other filled button with the Material 3 style on.
    val pill = com.abrah.nightmare.ui.LocalMaterial3.current
    val outer = if (pill) RoundedCornerShape(50) else RoundedCornerShape(12.dp)
    val on = MaterialTheme.colorScheme.onPrimary
    Box {
        Row(
            Modifier.height(40.dp).clip(outer)
                .border(1.dp, MaterialTheme.colorScheme.outline, outer)
                .padding(3.dp)
                .clip(if (pill) outer else RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.primary),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            // ⭐ ONE width for every view (the user, 2026-10-14: "remain the same size"): every
            // view's icon and name are laid out in the same Box, the others invisible, so the
            // widest name in this locale sets it and the current one is centred in it.
            Box(
                Modifier.fillMaxHeight()
                    // ⚠ The hint is the button's description too: without its name first a screen reader would not say which view this is.
                    .semantics { contentDescription = "$name. ${about.text}" }
                    .iconHint(about)
                    .clickable(onClickLabel = choose) { menu = true }
                    .padding(start = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                for (v in views) {
                    val (picture, label) = viewGlyph(v)
                    Row(
                        Modifier.alpha(if (v == selected) 1f else 0f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (icon) {
                            Icon(picture, contentDescription = null, tint = on, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(if (named) 6.dp else 2.dp))
                        }
                        if (named) Text(
                            stringResource(label), style = MaterialTheme.typography.labelLarge, color = on, maxLines = 1,
                            modifier = if (v == selected) Modifier else Modifier.clearAndSetSemantics { },
                        )
                    }
                }
                IconHintBubble(about)
            }
            val next = rememberIconHint(stringResource(R.string.views_next_cd))
            Box(
                Modifier.fillMaxHeight()
                    .iconHint(next)
                    .clickable { onPick(views[(views.indexOf(selected) + 1) % views.size]) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    com.abrah.nightmare.ui.SwapIcon,
                    contentDescription = null,
                    tint = on, modifier = Modifier.size(18.dp),
                )
                IconHintBubble(next)
            }
        }
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
