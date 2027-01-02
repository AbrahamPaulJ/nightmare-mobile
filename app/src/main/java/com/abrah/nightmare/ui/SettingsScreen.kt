package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioOutlinedButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import com.abrah.nightmare.TempCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.AppLanguage
import com.abrah.nightmare.Prefs
import kotlin.math.roundToInt

/**
 * ⭐⭐ **Settings — a single page, on purpose.**
 *
 * ⚠⚠ **Rule changed 2026-09-19, at the user's ask.** This used to be three
 * tabs: Theme, Community (a node-authoring reference page with a pack
 * importer) and Diagnostics (the op harness). Both of the other two were
 * removed, not just hidden:
 *
 * - **Community** was written for a contributor who wants to author a node
 *   pack — real, but a small enough audience that a whole settings tab of
 *   host-op tables and widget syntax was mostly noise for everyone who opens
 *   Settings for the theme or the battery card. A pack pushed to
 *   `<externalFiles>/plugins/` still loads with no UI at all
 *   (`docs/ARCHITECTURE.md`), so nothing about loading a pack actually needed
 *   a button here.
 * - **Diagnostics** is the op harness — *"i think its only for LLMs to
 *   test"*, and that is exactly right: it is a developer surface for
 *   headlessly driving the backend, not something a person using the app
 *   would ever open on purpose. It stays fully reachable the way it always
 *   was for that use — `OpService` over adb, `notes/HANDOFF.md` §5 — none of
 *   which goes through this screen at all.
 *
 * ⇒ With both gone, a `TabRow` over one page was a tab bar with nothing to
 * switch to, so it went too.
 *
 * ⚠⚠ **Rule changed 2026-09-26, at the user's ask: pill sub-tabs again** —
 * General · Add-ons · Translation · Downloads, the [SwipeTabs] Models uses.
 * What no longer held: the page had grown to theme, battery, LoRAs,
 * embeddings, download source and clean temp, and prompt translation brought
 * two download cards more. The reason the old tabs went — tabs with nothing
 * to switch to — does not apply to four pages that each have content.
 */
@Composable
fun SettingsScreen(
    theme: Prefs.Theme,
    onTheme: (Prefs.Theme) -> Unit,
    /** ⭐ The accent colour, apart from the theme (`ui/Accents.kt`). */
    accent: Prefs.Accent = Prefs.Accent.VIOLET,
    onAccent: (Prefs.Accent) -> Unit = {},
    /** ⭐ Material 3 style ([Prefs.material3]). */
    material3: Boolean = false,
    onMaterial3: (Boolean) -> Unit = {},
    /**
     * ⭐ Whether this app is currently exempt from Doze/App Standby battery
     * optimisation. Read fresh from `PowerManager` by the caller — this
     * screen does not own OS state, only shows it.
     */
    batteryUnrestricted: Boolean = true,
    /** ⭐ Opens the system's "allow background activity" prompt for this app. */
    onRequestBatteryUnrestricted: () -> Unit = {},
    /**
     * ⭐ Textual-inversion embeddings — import/list/delete. Also reachable
     * from Models → Tools (`ModelsScreen`'s own copy, the same view-model
     * state and callbacks). ⚠ Null hides the section — a preview and a
     * golden with no picker want nothing drawn.
     */
    /**
     * ⭐⭐ The LoRA adapters, importable HERE and listed on the Models tab's
     * Tools page — the same split the embeddings have, from the same call
     * (2026-09-20): importing is a one-off setup act, which is what this screen
     * is for, and two file pickers for one file is the duplicate-surface
     * mistake `docs/ARCHITECTURE.md` §5.6 keeps naming.
     */
    loras: List<EmbeddingRow>? = null,
    onImportLora: (() -> Unit)? = null,
    onDeleteLora: ((String) -> Unit)? = null,
    embeddings: List<EmbeddingRow>? = null,
    onImportEmbedding: (() -> Unit)? = null,
    onDeleteEmbedding: ((String) -> Unit)? = null,
    /**
     * ⭐ Commits a new download origin. ⚠ The caller writes it through
     * [Prefs.setDownloadBase] so it survives a restart; this screen only
     * reads [Prefs.downloadBase] back.
     */
    /**
     * ⚠⚠ A PARAMETER, never `Prefs.downloadBase` read here. That field is a
     * plain `var`, so a screen reading it directly never recomposes when it
     * changes — which is how the radios shipped 2026-09-20 looking dead
     * while the preference underneath them was working
     * ([HarnessViewModel.downloadBase]).
     */
    downloadBase: String = Prefs.HF_ORIGIN,
    /**
     * ⭐ Upstream's three low-RAM switches ([Prefs.lowRam]). ⚠ A parameter, for
     * the reason [downloadBase] is one. Null hides the section (previews, goldens).
     */
    lowRam: Prefs.LowRam? = null,
    onLowRam: (String, Boolean) -> Unit = { _, _ -> },
    /** ⭐ The local API (`docs/AGENT-API.md`). ⚠ A parameter, for the reason [downloadBase] is one. Null hides it. */
    api: ApiState? = null,
    onApi: (Boolean) -> Unit = {},
    onRegenerateApiToken: () -> Unit = {},
    onApiCors: (Boolean) -> Unit = {},
    /** ⭐ Reads the API's state again while its page is shown: its notification's Stop and a new Wi-Fi address change it behind this. */
    onApiLook: (() -> Unit)? = null,
    /** ⭐ Allow access on the API's "Android is blocking the local network" notice. */
    onAllowLan: () -> Unit = {},
    /** ⭐ The view the app opens on, and the Nodes view's direction (the user's three views). */
    defaultView: com.abrah.nightmare.MainView = com.abrah.nightmare.MainView.NODES,
    onDefaultView: (com.abrah.nightmare.MainView) -> Unit = {},
    nodesVertical: Boolean = false,
    onNodesVertical: (Boolean) -> Unit = {},
    hideChat: Boolean = false,
    onHideChat: (Boolean) -> Unit = {},
    /** ⭐ The Default view's size, and its zoom mode; [onAdjustZoom] is told how far down the page's window the row stands, and [zoomRowAt] puts it back there. */
    zoom: DefaultZoom = DefaultZoom.NORMAL,
    onAdjustZoom: (rowAt: Int) -> Unit = {},
    zoomRowAt: Int = 0,
    /** ⭐ The same for the Advanced view's text size. */
    onAdjustTextSize: (rowAt: Int) -> Unit = {},
    /** ⭐ The header's ☰ — the sidebar, from inside the sheet, as on Models / Flows / Results. */
    onMenu: (() -> Unit)? = null,
    onDownloadBase: (String) -> Unit = {},
    /**
     * ⭐ The LoRA browser's two settings (`docs/LORA-BROWSER.md`). ⚠ Parameters,
     * for the reason [downloadBase] is one. Null [civitaiKey] hides the section.
     */
    civitaiKey: String? = null,
    onCivitaiKey: (String) -> Unit = {},
    /** ⭐ The name in a shared picture's credit strip ([com.abrah.nightmare.ShareCredit]); blank = the app alone. */
    shareName: String = "",
    onShareName: (String) -> Unit = {},
    matureContent: Boolean = false,
    onMatureContent: (Boolean) -> Unit = {},
    /**
     * ⭐ The NSFW output filter ([com.abrah.nightmare.ContentFilter], `docs/ALPHA.md` §3): the switch and, while it
     * is on, its model's [ToolCard]. Null [contentFilterRow] hides the card.
     */
    contentFilter: Boolean = false,
    onContentFilter: (Boolean) -> Unit = {},
    contentFilterRow: ToolRow? = null,
    onInstallContentFilter: () -> Unit = {},
    onDeleteContentFilter: () -> Unit = {},
    /**
     * ⭐ Deletes what [TempCleaner] listed. ⚠ The SCAN happens here (it
     * needs no state), the delete goes to the caller so one owner reports
     * what was freed.
     */
    onCleanTemp: () -> Unit = {},
    /** ⭐ Replaces the second copies [FreeSpaceSection] found with references (`docs/ALPHA.md` §2). */
    onCleanDuplicates: (List<com.abrah.nightmare.SharedFiles.Dup>) -> Unit = {},
    /** ⚠⚠ True while a model install is running — [TempCleaner] then
     * leaves the download scratch alone rather than pulling a live transfer
     * out from under itself. */
    installing: Boolean = false,
    /**
     * ⭐ The prompt-translation models, one row per language
     * ([com.abrah.nightmare.HarnessViewModel.translateRows]). ⚠ Null hides
     * the Translation tab.
     */
    translateRows: Map<com.abrah.nightmare.PromptTranslate.Source, ToolRow>? = null,
    onInstallTranslation: (com.abrah.nightmare.PromptTranslate.Source) -> Unit = {},
    onDeleteTranslation: (com.abrah.nightmare.PromptTranslate.Source) -> Unit = {},
    onCancelInstall: () -> Unit = {},
    /** ⭐ Where models live ([com.abrah.nightmare.ModelStorage]) and the move between places. */
    modelsPlace: com.abrah.nightmare.ModelStorage.Place = com.abrah.nightmare.ModelStorage.Place.APP,
    storageAccess: Boolean = false,
    strandedModels: Pair<Int, Long> = 0 to 0L,
    moveProgress: com.abrah.nightmare.ModelInstaller.Progress? = null,
    movePlan: com.abrah.nightmare.HarnessViewModel.MovePlan? = null,
    onModelsPlace: (com.abrah.nightmare.ModelStorage.Place) -> Unit = {},
    onConfirmMove: () -> Unit = {},
    onDismissMove: () -> Unit = {},
    /**
     * ⭐ Tag autocomplete's dictionaries ([com.abrah.nightmare.TagDictionary]). ⚠ A parameter, for
     * the reason [downloadBase] is one. Null hides the card.
     */
    tags: com.abrah.nightmare.TagDictionary.State? = null,
    tagProgress: com.abrah.nightmare.ModelInstaller.Progress? = null,
    onTagsEnabled: (Boolean) -> Unit = {},
    onDownloadTags: () -> Unit = {},
    onCancelTags: () -> Unit = {},
    /** True = the translation dictionary. */
    onImportTags: (Boolean) -> Unit = {},
    onClearTags: (Boolean) -> Unit = {},
    /**
     * ⭐ GitHub #189: the model behind each upscale button, and every upscaler (installed or downloadable) to choose
     * from. ⚠ Parameters, for the reason [downloadBase] is one. Null [upscalerChoices] hides the section.
     */
    upscalerChoices: Map<com.abrah.nightmare.UpscaleSlot, String>? = null,
    upscalerRows: List<UpscalerRow> = emptyList(),
    onChooseUpscaler: (com.abrah.nightmare.UpscaleSlot, String) -> Unit = { _, _ -> },
    /** ⚠ For a golden, which cannot swipe. */
    initialPage: Int = 0,
    /**
     * ⭐ A section to open on, scrolled to its top ([SettingsFocus], a deep link from another screen); [onFocusShown]
     * clears it once shown, so the next open starts at the top again.
     */
    focus: SettingsFocus? = null,
    onFocusShown: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var deletingEmbedding by remember { mutableStateOf<String?>(null) }
    var deletingLora by remember { mutableStateOf<String?>(null) }
    var deletingTranslation by remember { mutableStateOf<com.abrah.nightmare.PromptTranslate.Source?>(null) }
    var deletingFilter by remember { mutableStateOf(false) }
    /** Which dictionary is being deleted: false the tags, true the translations. */
    var deletingTags by remember { mutableStateOf<Boolean?>(null) }
    // ⚠⚠ Hoisted to the function, not the Column that draws the button:
    // the confirm dialog below is a sibling of the whole layout, and a state
    // declared in the Column is invisible to it.
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanned by remember { mutableStateOf<Long?>(null) }
    // ⭐ Audit A04-12: the scan found the 8 Gen 1 route's copies too, so the confirm names them.
    var routeCopies by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    // ⚠⚠⚠ Laid out like [LibraryScreen] minus its `TabRow` — see the class
    // note. `statusBarsPadding().padding(16.dp)`, then `ScreenHeader`; if
    // Library's own inset changes, this must change with it.
    // ⭐ Which pages exist — Translation only when there are rows to draw
    // (null hides a section, the same convention as every slot here).
    val pages = listOfNotNull(
        Page.APPEARANCE, Page.PROMPTS, Page.MODELS,
        // ⭐ What a saved or shared picture carries (the user, 2026-11-14: "the share stuff belongs there, not in
        // Performance"). ⚠ Hidden with no switches to draw, as Performance is.
        Page.RESULTS.takeIf { lowRam != null },
        // ⚠ Hidden when it would be empty (a golden with no memory switches, an unrestricted battery).
        Page.PERFORMANCE.takeIf { lowRam != null || !batteryUnrestricted },
        Page.ADVANCED,
    )
    Column(
        // ⚠⚠ Its OWN insets: Settings is not a [LibraryScreen] tab, so the
        // bottom one that screen applies does not reach here. Reported from
        // the phone 2026-09-20 along with the three tabs — the Clean temp
        // button was the last thing on the page and sat under the gesture bar.
        // ⚠ `fillMaxSize` is also the FIXED height a tabbed sheet needs
        // (`docs/UI.md` §8.11): each page scrolls, the sheet does not resize.
        // ⚠ No room of its own at the foot: each page pads its end by [LocalSheetTail], as the Models and Results lists do.
        modifier.fillMaxSize().navigationBarsPadding().padding(start = 16.dp, top = if (shortWindow()) 4.dp else 16.dp, end = 16.dp),
    ) {
        // ⚠ No ✕: Settings is a pull-down sheet since 2026-09-26 ([PullDownSheet]).
        // ⭐ No ☰ of its own — the main bar's, in the sheet's gap, is the one (2026-10-10).
        // ⭐ Sideways the title is on the tabs' line: two lines of heads took half the window (2026-12-29).
        val sideways = shortWindow()
        if (!sideways) ScreenHeader(stringResource(R.string.settings), onClose = null, onMenu = null)
        SwipeTabs(
            labels = pages.map { stringResource(it.label) },
            modifier = Modifier.weight(1f).padding(top = if (sideways) 0.dp else 8.dp),
            fillHeight = true,
            head = if (!sideways) null else SheetHead(lead = {
                Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            }),
            initialPage = focus?.let { f -> pages.indexOf(f.page).takeIf { it >= 0 } } ?: initialPage,
        ) { index ->
        // ⭐ Named so a deep link ([SettingsFocus]) can scroll its section to the top.
        val pageScroll = rememberScrollState()
        val window = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
        Column(
            Modifier.fillMaxSize().onPlaced { window[0] = it }.verticalScroll(pageScroll).padding(top = 6.dp, bottom = maxOf(16.dp, LocalSheetTail.current)),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
        when (pages[index]) {
        // ⭐⭐ Five groups (the user's call, 2026-10-10): what it looks like, what goes into a
        // prompt, where models come from, what it costs the phone, and the rest.
        Page.APPEARANCE -> Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StudioCard {
                    SectionHeading(stringResource(R.string.theme_title))
                    // ⚠⚠ Choices, not a dark-mode switch: "follow the system" is not on/off. Black (2026-10-24) is dark
                    // with true-black backgrounds.
                    for (t in Prefs.Theme.entries) {
                        Row(
                            Modifier.fillMaxWidth().clickable { onTheme(t) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = theme == t, onClick = { onTheme(t) })
                            Column {
                                Text(
                                    stringResource(
                                        when (t) {
                                            Prefs.Theme.SYSTEM -> R.string.theme_system
                                            Prefs.Theme.DARK -> R.string.theme_dark
                                            Prefs.Theme.BLACK -> R.string.theme_black
                                            Prefs.Theme.LIGHT -> R.string.theme_light
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                if (t == Prefs.Theme.BLACK) {
                                    Text(stringResource(R.string.theme_black_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                // ⭐ The app's language apart from the phone's (a tester on a Russian phone wanted English, Saved #7158).
                AppLanguageCard()
                StudioCard {
                    SectionHeading(stringResource(R.string.accent_title), stringResource(R.string.accent_note))
                    AccentSwatches(accent, onAccent, byWallpaper = material3 && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
                    SwitchRow(
                        label = stringResource(R.string.material3_label),
                        hint = stringResource(R.string.material3_hint),
                        checked = material3,
                        onChange = onMaterial3,
                    )
                }
                // ⭐ The views (2026-10-08): which one opens, and Nodes side to side or top to bottom.
                // ⚠ Agent is not offered as the default — it needs a key first.
                StudioCard {
                    SectionHeading(stringResource(R.string.views_title), stringResource(R.string.views_note))
                    // ⚠ Half the line each, and under each other where a name needs more: the Russian ones broke inside a word at 360dp.
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val half = with(androidx.compose.ui.platform.LocalDensity.current) { (constraints.maxWidth / 2).toDp() }
                    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth()) {
                        for (v in listOf(com.abrah.nightmare.MainView.NODES, com.abrah.nightmare.MainView.GRAPH)) {
                            Row(
                                Modifier.widthIn(min = half).clickable { onDefaultView(v) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = defaultView == v, onClick = { onDefaultView(v) })
                                Text(
                                    stringResource(if (v == com.abrah.nightmare.MainView.NODES) R.string.views_open_nodes else R.string.views_open_graph),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                    }
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.views_nodes_vertical), stringResource(R.string.views_nodes_vertical_hint),
                        nodesVertical, onNodesVertical,
                    )
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    @Composable
                    fun AdjustRow(name: Int, at: String, mine: SettingsFocus, onAdjust: (Int) -> Unit) {
                        // ⭐ Its place in the page and its height, once laid out. ⚠ By the row, not the scroll: the phone may have been turned meanwhile.
                        var row by remember { mutableStateOf<Pair<Int, Int>?>(null) }
                        if (focus == mine) androidx.compose.runtime.LaunchedEffect(row) {
                            val (y, height) = row ?: return@LaunchedEffect
                            val room = window[0]?.size?.height ?: return@LaunchedEffect
                            pageScroll.scrollTo(y - if (zoomRowAt < room) zoomRowAt else room - height)
                            onFocusShown()
                        }
                        ChooseRow(
                            stringResource(name), at, stringResource(R.string.flows_open),
                            Modifier.onGloballyPositioned { c ->
                                val top = window[0]?.takeIf { it.isAttached }?.localPositionOf(c, androidx.compose.ui.geometry.Offset.Zero) ?: return@onGloballyPositioned
                                row = top.y.roundToInt() + pageScroll.value to c.size.height
                            },
                            main = true,
                        ) { onAdjust((row?.first ?: 0) - pageScroll.value) }
                    }
                    AdjustRow(R.string.zoom_adjust, com.abrah.nightmare.canvas.zoomName(zoom.among(zoomSteps(withColumns = nodesVertical && columnsFit()))), SettingsFocus.ZOOM, onAdjustZoom)
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    AdjustRow(R.string.text_size_adjust, com.abrah.nightmare.canvas.textSizeName(com.abrah.nightmare.canvas.CanvasText.size), SettingsFocus.TEXT_SIZE, onAdjustTextSize)
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.views_hide_chat), stringResource(R.string.views_hide_chat_hint),
                        hideChat, onHideChat,
                    )
                    // ⭐ Saved #8050 (the user, 2026-11-14): the per-model flow drafts can be turned off ([Prefs.keepFlowEdits]).
                    if (lowRam != null) {
                        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.views_keep_edits), stringResource(R.string.views_keep_edits_hint),
                            lowRam.keepFlowEdits, { onLowRam(Prefs.KEY_KEEP_FLOW_EDITS, it) },
                        )
                    }
                }
        }
        Page.PROMPTS -> Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tags != null) {
                TagDictionaryCard(tags, tagProgress, onTagsEnabled, onDownloadTags, onCancelTags, onImportTags) { deletingTags = it }
            }
            if (translateRows != null) {
                // ⭐⭐ The two language models behind a prompt box's translate
                // button (`docs/TRANSLATE.md`) — the SAME [ToolCard] the Models
                // tab's Tools page draws, so a download here has its size, bar and
                // Cancel (`docs/UI.md` §8.2).
                SettingsCard {
                    // ⚠ The two cards say nothing of their own: what they are is here, once.
                    SectionHeading(stringResource(R.string.translation_title), stringResource(R.string.translation_note) + " " + stringResource(R.string.translate_about))
                    for ((source, row) in translateRows.orEmpty()) {
                        ToolCard(
                            row, installing, { onInstallTranslation(source) }, onCancelInstall,
                            detail = "",
                        ) { deletingTranslation = source }
                    }
                }
            }
            // ⭐⭐ Embeddings — import / list / delete. ⚠ Null hides the
            // section, same convention as every optional slot on this page.
            if (onImportEmbedding != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImportCallout(
                        title = stringResource(R.string.embeddings_title),
                        body = stringResource(R.string.embeddings_body),
                        onImport = onImportEmbedding,
                    )
                    for (row in embeddings.orEmpty()) {
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(row.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        installedText(row.bytes),
                                        style = NoteTextStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (onDeleteEmbedding != null) {
                                    StudioOutlinedButton(onClick = { deletingEmbedding = row.name }) {
                                        Text(stringResource(R.string.delete))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Page.MODELS -> Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ⭐⭐⭐ **Where models live** ([com.abrah.nightmare.ModelStorage]) —
            // the user's ask, 2026-09-26: a folder a file picker can reach.
            // ⚠ Radios, the SAME [SourceRow] the download source below uses:
            // two places, one of them chosen.
            // ⚠⚠ All files access is asked only when `Download/` is PICKED,
            // never on opening this page — *"some users would be wary"*.
            SettingsCard {
                SectionHeading(stringResource(R.string.models_folder), stringResource(R.string.models_folder_note))
                val inDownload = modelsPlace == com.abrah.nightmare.ModelStorage.Place.DOWNLOAD
                SourceRow(
                    label = stringResource(R.string.models_folder_app),
                    detail = "Android/data/com.abrah.nightmare/files",
                    selected = !inDownload,
                    onSelect = { onModelsPlace(com.abrah.nightmare.ModelStorage.Place.APP) },
                )
                SourceRow(
                    label = stringResource(R.string.models_folder_download),
                    detail = "Download/" + com.abrah.nightmare.ModelStorage.FOLDER,
                    selected = inDownload,
                    onSelect = { onModelsPlace(com.abrah.nightmare.ModelStorage.Place.DOWNLOAD) },
                )
                // ⭐ Local Dream's folder, used in place (`LocalDreamModels`) — needs the same access.
                NameWithInfo(stringResource(R.string.ld_folder_title), stringResource(R.string.ld_folder_note), style = NoteTextStyle)
                if (inDownload && !storageAccess) {
                    Text(
                        stringResource(R.string.models_folder_no_access),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.error,
                    )
                    StudioOutlinedButton(onClick = { onModelsPlace(com.abrah.nightmare.ModelStorage.Place.DOWNLOAD) }) {
                        Text(stringResource(R.string.models_folder_allow))
                    }
                }
                // ⭐ The move, on the SAME card a download uses — size, bar,
                // Cancel (`docs/UI.md` §8.2).
                val moving = moveProgress
                if (moving != null) {
                    DownloadCard(
                        title = stringResource(R.string.models_moving),
                        emphasised = false,
                        status = stringResource(R.string.results_mb_progress, moving.done shr 20, moving.total shr 20),
                        detail = com.abrah.nightmare.phaseText(LocalContext.current, moving.phase),
                        progress = moving,
                    ) {
                        StudioOutlinedButton(onClick = onCancelInstall) { Text(stringResource(R.string.cancel)) }
                    }
                } else if (strandedModels.first > 0) {
                    // ⭐ What the OTHER place still holds — an interrupted move,
                    // or a folder that outlived an uninstall.
                    Text(
                        stringResource(
                            R.string.models_stranded,
                            strandedModels.first, sizeLabel(strandedModels.second),
                            stringResource(
                                if (inDownload) R.string.models_folder_app else R.string.models_folder_download,
                            ),
                        ),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StudioOutlinedButton(onClick = { onModelsPlace(modelsPlace) }, enabled = !installing) {
                        Text(stringResource(R.string.models_move_here))
                    }
                }
            }
            // ⭐⭐⭐ **Where models are downloaded from.** Asked for
            // 2026-09-20: huggingface.co is unreachable from mainland China,
            // and upstream `local-dream` has offered this for far longer than
            // this fork has existed. Three choices, the same three upstream
            // offers, because a user who has been told "use hf-mirror" should
            // find the words they were told.
            //
            // ⚠⚠ It rewrites the ORIGIN of a Hugging Face URL, it does not
            // rebase the catalogue ([Prefs.apply] says why). ⚠ So it covers every
            // checkpoint, the upscalers, the segmenter and the video weights at
            // once, and deliberately does NOT cover the DiT engine, which comes
            // from a GitHub release.
            SettingsCard {
                SectionHeading(stringResource(R.string.download_source), stringResource(R.string.download_source_note))
                // ⚠ Radios, not chips: the custom row owns a text field, which
                // no chip can hold. Same three-way shape as the theme above.
                val base = downloadBase
                val isOrigin = base == Prefs.HF_ORIGIN
                val isMirror = base == Prefs.HF_MIRROR
                var custom by remember(base) {
                    mutableStateOf(caretAtEnd(if (isOrigin || isMirror) "" else base))
                }
                // ⭐⭐ Custom is SELECTED on the tap, before any URL exists — Local Dream's way (the
                // user, 2026-10-10: the radio "cant be selected"). It used to select only once a
                // URL had been saved, so tapping it did nothing visible. The field is pre-filled
                // with `https://` and focused; the URL is saved on Done or when the field loses
                // focus (LD's `onFocusChanged`), and only once something follows the scheme.
                var customPicked by remember { mutableStateOf(false) }
                val customOn = customPicked || (!isOrigin && !isMirror)
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                val askLan = rememberLanAsk()
                val commit = {
                    val url = Prefs.withScheme(custom.text)
                    if (url != base && com.abrah.nightmare.LocalNetwork.isLan(url)) askLan()
                    if (url.removePrefix("https://").removePrefix("http://").isNotBlank() && url != base) onDownloadBase(url)
                }
                SourceRow(
                    label = stringResource(R.string.source_huggingface),
                    detail = Prefs.HF_ORIGIN,
                    selected = isOrigin && !customPicked,
                    onSelect = { customPicked = false; onDownloadBase(Prefs.HF_ORIGIN) },
                )
                SourceRow(
                    label = stringResource(R.string.source_mirror),
                    detail = Prefs.HF_MIRROR,
                    selected = isMirror && !customPicked,
                    onSelect = { customPicked = false; onDownloadBase(Prefs.HF_MIRROR) },
                )
                SourceRow(
                    label = stringResource(R.string.source_custom),
                    detail = null,
                    selected = customOn,
                    onSelect = {
                        customPicked = true
                        if (custom.text.isBlank()) custom = caretAtEnd("https://")
                    },
                ) {
                    androidx.compose.runtime.LaunchedEffect(customPicked) {
                        if (customPicked) runCatching { focus.requestFocus() }
                    }
                    StudioTextField(
                        value = custom,
                        onValueChange = { custom = it; customPicked = true },
                        singleLine = true,
                        label = { Text(stringResource(R.string.source_custom_hint)) },
                        // ⚠⚠ Committed on DONE or focus loss, never per keystroke: every
                        // character would otherwise be a saved preference, and
                        // half a URL is a working setting that fetches nothing.
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Done,
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                        ),
                        keyboardActions = KeyboardActions(onDone = { commit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onFocusChanged { if (!it.isFocused && customOn) commit() },
                    )
                }
            }
            // ⭐⭐ **CivitAI** — the key most downloads need and the mature switch
            // (civitai.red instead of civitai.com, off by default — the user's
            // call, 2026-10-07). The key field is the browser's own
            // [CivitaiKeyField], so the two places cannot disagree.
            if (civitaiKey != null) {
                // ⭐ The checkpoint browser's key link lands here ([SettingsFocus.CIVITAI_KEY]), the section at the top.
                // ⚠ Its y in the page, then a scroll there: bring-into-view only scrolled it on screen, mid-page.
                var civitaiY by remember { mutableStateOf<Int?>(null) }
                if (focus == SettingsFocus.CIVITAI_KEY) androidx.compose.runtime.LaunchedEffect(civitaiY) {
                    val y = civitaiY ?: return@LaunchedEffect
                    pageScroll.scrollTo(y)
                    onFocusShown()
                }
                SettingsCard(
                    // The Models column starts at the scroll content's top, so its y is the scroll offset.
                    Modifier.onGloballyPositioned { civitaiY = it.positionInParent().y.toInt() },
                ) {
                    SectionHeading(stringResource(R.string.lb_civitai_title), stringResource(R.string.lb_civitai_note))
                    CivitaiKeyField(civitaiKey, onCivitaiKey)
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.lb_mature), stringResource(R.string.lb_mature_hint),
                        matureContent, onMatureContent,
                    )
                }
            }
            // ⭐⭐ GitHub #189: which model each upscale button runs.
            if (upscalerChoices != null) UpscalerChoiceSection(upscalerChoices, upscalerRows, onChooseUpscaler)
            // ⭐⭐ LoRAs — import / list / delete, above the embeddings and
            // built from the same two pieces ([ImportCallout] + a row card).
            //
            // ⚠ Above rather than below because a LoRA is the one a person
            // comes here for: it is picked on a node, so the picker sends them
            // here by name. An embedding is named in a prompt and needs no trip.
            if (onImportLora != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImportCallout(
                        title = stringResource(R.string.loras_title),
                        body = stringResource(R.string.loras_body),
                        onImport = onImportLora,
                    )
                    // ⭐ GitHub #137: in the folders the node's picker files them in, with the same ⋮.
                    com.abrah.nightmare.canvas.LoraLibraryList(
                        rows = loras.orEmpty().map { it.name to it.bytes },
                        onDelete = onDeleteLora?.let { { name: String -> deletingLora = name } },
                    )
                }
            }
        }
        Page.RESULTS -> Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ⭐ The content filter (the user's call, 2026-11-29: opt-in here, always on in the other build flavour).
            if (contentFilterRow != null) {
                StudioCard {
                    SectionHeading(stringResource(R.string.filter_title))
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.filter_switch), stringResource(R.string.filter_switch_hint),
                        contentFilter, onContentFilter,
                    )
                    if (contentFilter || contentFilterRow.installed) {
                        ToolCard(
                            contentFilterRow, installing, onInstallContentFilter, onCancelInstall,
                            detail = stringResource(R.string.filter_about),
                        ) { deletingFilter = true }
                    }
                }
            }
            if (lowRam != null) {
                // ⭐ GitHub #106: what made a picture, written into it when it is saved or shared ([Prefs.pngInfo]).
                StudioCard {
                    SectionHeading(stringResource(R.string.png_info_title))
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.png_info), stringResource(R.string.png_info_hint),
                        lowRam.pngInfo, { onLowRam(Prefs.KEY_PNG_INFO, it) },
                    )
                }
                // ⭐ TG-046: the picture forming on the Output while a DiT model renders ([Prefs.ditLivePreview]).
                LivePreviewCard(contentFilter)
                // ⭐ What goes out with a shared picture (the user, 2026-11-14): the credit strip (on by default, a name
                // optional) and its Info as the message text (off by default).
                StudioCard {
                    SectionHeading(stringResource(R.string.share_title))
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.share_credit), stringResource(R.string.share_credit_hint),
                        lowRam.shareCredit, { onLowRam(Prefs.KEY_SHARE_CREDIT, it) },
                    )
                    if (lowRam.shareCredit) ShareNameField(shareName, onShareName)
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    com.abrah.nightmare.canvas.BoolKnobRow(
                        stringResource(R.string.share_text), stringResource(R.string.share_text_hint),
                        lowRam.shareText, { onLowRam(Prefs.KEY_SHARE_TEXT, it) },
                        note = stringResource(R.string.share_text_hint_short),
                    )
                }
            }
        }
        Page.PERFORMANCE -> Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // ⭐ Upstream's low-RAM switches (`docs/UI.md` §8.9a's one bool control).
                if (lowRam != null) {
                    StudioCard {
                        SectionHeading(stringResource(R.string.memory_title), stringResource(R.string.memory_note))
                        // ⭐ Under 16 GB it is on and cannot be turned off ([Prefs.forcesSdxlLowRam], LIST-N4 item 39).
                        val sdxlForced = Prefs.forcesSdxlLowRam(com.abrah.nightmare.DeviceProbe.caps().ramBytes)
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.sdxl_lowram), stringResource(R.string.sdxl_lowram_hint).takeUnless { sdxlForced },
                            lowRam.sdxl || sdxlForced, { onLowRam(Prefs.KEY_SDXL_LOWRAM, it) },
                            enabled = !sdxlForced,
                            // ⚠ Locked on: the text is the reason, so it is not behind the (i).
                            note = stringResource(R.string.sdxl_lowram_hint).takeIf { sdxlForced },
                        )
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.anima_lowram), stringResource(R.string.anima_lowram_hint),
                            lowRam.anima, { onLowRam(Prefs.KEY_ANIMA_LOWRAM, it) },
                        )
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.anima_seq_dit), stringResource(R.string.anima_seq_dit_hint).takeIf { lowRam.anima },
                            lowRam.animaSeqDit, { onLowRam(Prefs.KEY_ANIMA_SEQ_DIT, it) },
                            enabled = lowRam.anima,
                            note = stringResource(R.string.anima_seq_dit_hint).takeUnless { lowRam.anima },
                        )
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.wan_stream), stringResource(R.string.wan_stream_hint),
                            lowRam.wanStream, { onLowRam(Prefs.KEY_WAN_STREAM, it) },
                        )
                    }
                    // ⭐ Spectrum (GitHub #98, [Prefs.ditSpectrum]): time for a little detail, opt-in.
                    StudioCard {
                        SectionHeading(stringResource(R.string.speed_title))
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.dit_spectrum), stringResource(R.string.dit_spectrum_hint),
                            lowRam.ditSpectrum, { onLowRam(Prefs.KEY_DIT_SPECTRUM, it) },
                        )
                    }
                    // ⭐ GitHub #260, #202 ([Prefs.decodeTwice]): seconds for a check, opt-in.
                    StudioCard {
                        SectionHeading(stringResource(R.string.decode_twice_title))
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.decode_twice), stringResource(R.string.decode_twice_hint),
                            lowRam.decodeTwice, { onLowRam(Prefs.KEY_DECODE_TWICE, it) },
                        )
                    }
                    // ⭐ Heat on a video render ([com.abrah.nightmare.BatteryHeat]): the battery's sake, opt-in.
                    StudioCard {
                        SectionHeading(stringResource(R.string.heat_title))
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.heat_pause), stringResource(R.string.heat_pause_hint),
                            lowRam.heatPause, { onLowRam(Prefs.KEY_HEAT_PAUSE, it) },
                        )
                        // ⭐ Where it pauses: 40, 45 or 50 °C (the user, 2026-11-21), the inspector's own slider.
                        // ⚠ With the switch off too: a timed run of pictures always waits there ([com.abrah.nightmare.TimedRun]).
                        run {
                            val ctx = androidx.compose.ui.platform.LocalContext.current
                            var at by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(Prefs.heatPauseAt) }
                            com.abrah.nightmare.canvas.SliderRow(
                                widget = com.abrah.nightmare.Widget(
                                    name = Prefs.KEY_HEAT_PAUSE_AT, type = "int", default = Prefs.HEAT_PAUSE_DEFAULT.toString(),
                                    min = Prefs.HEAT_PAUSE_STOPS.first().toDouble(), max = Prefs.HEAT_PAUSE_STOPS.last().toDouble(),
                                    step = 5, hintRes = R.string.heat_pause_at_hint,
                                ),
                                current = at.toString(),
                                onSet = { v -> at = v.toIntOrNull() ?: at },
                                onCommit = { Prefs.setHeatPauseAt(ctx, at) },
                                label = stringResource(R.string.heat_pause_at),
                                unit = " °C",
                            )
                        }
                        // ⭐ GitHub #78: the chip's temperatures in the RAM line, where the phone lets the app read them.
                        if (com.abrah.nightmare.ChipTemps.available) com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.chip_temps), stringResource(R.string.chip_temps_hint),
                            lowRam.chipTemps, { onLowRam(Prefs.KEY_CHIP_TEMPS, it) },
                        )
                    }
                    // ⭐ GitHub #79: a sound, and a notification out of sight, when a long run ends ([com.abrah.nightmare.RunAlert]).
                    StudioCard {
                        SectionHeading(stringResource(R.string.run_end_title), stringResource(R.string.run_end_note))
                        val askNotify = rememberNotifyAsk()
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.run_sound), stringResource(R.string.run_sound_hint),
                            lowRam.runSound, { on -> if (on) askNotify(); onLowRam(Prefs.KEY_RUN_SOUND, on) },
                        )
                        if (lowRam.runSound) {
                            RunSoundRow(stringResource(R.string.run_sound_done), Prefs.KEY_RUN_SOUND_DONE)
                            RunSoundRow(stringResource(R.string.run_sound_failed), Prefs.KEY_RUN_SOUND_FAILED)
                        }
                    }
                    // ⭐ The 8 Gen 1's NPU route ([Prefs.v69Npu]): only on a chip that has it ([com.abrah.nightmare.HexAnima.switchShown]).
                    if (com.abrah.nightmare.HexAnima.switchShown(com.abrah.nightmare.DeviceProbe.caps())) StudioCard {
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.dit_v69_npu), stringResource(R.string.dit_v69_npu_hint),
                            lowRam.v69Npu, { onLowRam(Prefs.KEY_V69_NPU, it) },
                            note = stringResource(R.string.dit_v69_npu_hint_short),
                        )
                    }
                    // ⭐ The DiT models on the GPU ([com.abrah.nightmare.DitGpu], the user 2026-10-31): only where an
                    // OpenCL driver exists, the one place the route can go.
                    if (com.abrah.nightmare.DitGpu.switchShown()) StudioCard {
                        SectionHeading(stringResource(R.string.gpu_title))
                        com.abrah.nightmare.canvas.BoolKnobRow(
                            stringResource(R.string.dit_gpu), stringResource(R.string.dit_gpu_hint),
                            lowRam.ditGpu, { onLowRam(Prefs.KEY_DIT_GPU, it) },
                        )
                    }
                }
                // ⭐ Shown only while the battery manager may stop the app — see BackendKeepAliveService.
                if (!batteryUnrestricted) {
                    StudioCard {
                        SectionHeading(stringResource(R.string.battery_title), note = stringResource(R.string.battery_body))
                        StudioOutlinedButton(onClick = onRequestBatteryUnrestricted) {
                            Text(stringResource(R.string.battery_allow))
                        }
                    }
                }
        }
        Page.ADVANCED -> Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ⚠ Pulling down the notifications is no pause for the app, so nothing else tells this page.
            if (api != null && onApiLook != null) {
                val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
                androidx.compose.runtime.LaunchedEffect(owner) {
                    while (true) {
                        kotlinx.coroutines.delay(API_LOOK_MS)
                        // ⚠ Not behind another app: the return to this one reads it anyway.
                        if (owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) onApiLook()
                    }
                }
            }
            if (api != null) ApiSection(api, onApi, onRegenerateApiToken, onApiCors, onAllowLan)
            // ⭐⭐ **Clean temp files** — ported from upstream at the user's ask,
            // 2026-09-20. ⚠⚠ It SCANS first and shows the total, because the
            // honest question is "delete 3.4 GB?" and not "delete some files?".
            // ⚠ What it will and will not touch is [TempCleaner]'s whole
            // doc comment; the short version is in the confirm.
            SettingsCard {
                SectionHeading(stringResource(R.string.clean_temp_title))
                Text(
                    stringResource(R.string.clean_temp_body),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StudioOutlinedButton(
                    enabled = !scanning,
                    onClick = {
                        scanning = true
                        scope.launch {
                            // ⚠ Off the main thread: it walks the models tree.
                            val bytes = withContext(Dispatchers.IO) {
                                routeCopies = TempCleaner.takesRouteCopies(ctx, busy = installing)
                                TempCleaner.scan(ctx, busy = installing)
                            }
                            scanning = false
                            scanned = bytes
                        }
                    },
                ) { Text(stringResource(R.string.clean_temp_action)) }
                if (scanned == 0L) {
                    Text(
                        stringResource(R.string.clean_temp_none),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // ⭐⭐ **Free space** (`docs/ALPHA.md` §2, TG-023): the one place it is ([FreeSpaceSection]).
            FreeSpaceSection(busy = installing, onFree = onCleanDuplicates)
        }
        }
        }
        }
    }
    // ⚠⚠ Only a REAL delete gets [ConfirmDelete]. "Nothing to clean" is
    // an answer, not a destructive action, and dressing it as one would put
    // a Delete button on a dialog that deletes nothing — the dialog's own
    // contract says its verb is always Delete (`docs/UI.md` §8.2). It is
    // reported inline under the button instead.
    scanned?.takeIf { it > 0L }?.let { bytes ->
        ConfirmDelete(
            title = stringResource(R.string.clean_temp_confirm, bytes shr 20),
            body = stringResource(R.string.clean_temp_confirm_body) +
                if (routeCopies) " " + stringResource(R.string.clean_temp_route_copies) else "",
            onConfirm = {
                scanned = null
                onCleanTemp()
            },
            onDismiss = { scanned = null },
        )
    }
    deletingLora?.let { name ->
        com.abrah.nightmare.canvas.ConfirmDeleteLora(
            name,
            onConfirm = { onDeleteLora?.invoke(name) },
            onDismiss = { deletingLora = null },
        )
    }

    movePlan?.let { plan ->
        StudioDialog(
            onDismissRequest = onDismissMove,
            title = { Text(stringResource(R.string.models_move_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.models_move_body,
                        plan.count, sizeLabel(plan.bytes),
                        stringResource(
                            if (plan.to == com.abrah.nightmare.ModelStorage.Place.DOWNLOAD) R.string.models_folder_download
                            else R.string.models_folder_app,
                        ),
                    )
                )
            },
            confirmButton = {
                com.abrah.nightmare.ui.StudioButton(onClick = onConfirmMove) {
                    Text(stringResource(R.string.models_move_action))
                }
            },
            dismissButton = {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = onDismissMove) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (deletingFilter && contentFilterRow != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, contentFilterRow.label),
            body = stringResource(R.string.models_delete_filter_body, contentFilterRow.onDisk shr 20, contentFilterRow.bytes shr 20),
            onConfirm = onDeleteContentFilter,
            onDismiss = { deletingFilter = false },
        )
    }

    deletingTranslation?.let { source ->
        val row = translateRows?.get(source)
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, row?.label ?: source.name),
            body = stringResource(
                R.string.settings_delete_translation_body,
                (row?.onDisk ?: 0L) shr 20, source.bytes shr 20,
            ),
            onConfirm = { onDeleteTranslation(source) },
            onDismiss = { deletingTranslation = null },
        )
    }

    deletingTags?.let { translation ->
        ConfirmDelete(
            title = stringResource(if (translation) R.string.tag_translation else R.string.tag_dictionary),
            body = stringResource(R.string.tag_delete_body),
            onConfirm = { onClearTags(translation) },
            onDismiss = { deletingTags = null },
        )
    }

    deletingEmbedding?.let { name ->
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, name),
            body = stringResource(R.string.settings_delete_embedding_body),
            onConfirm = { onDeleteEmbedding?.invoke(name) },
            onDismiss = { deletingEmbedding = null },
        )
    }
}

/**
 * ⭐ One download-source choice: a radio, its name, what it resolves to, and
 * optional content underneath (the custom row's text field).
 *
 * ⚠ A row, not a [Chooser] chip: one of the three owns an editable field, and
 * the theme picker three inches above is already radios, so this matches the
 * page it lives on rather than the node inspector.
 */
@Composable
private fun SourceRow(
    label: String,
    detail: String?,
    selected: Boolean,
    onSelect: () -> Unit,
    content: @Composable (() -> Unit)? = null,
) {
    // ⭐ The whole row is the target, not only the 20dp circle.
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = androidx.compose.ui.semantics.Role.RadioButton)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(label)
            detail?.let {
                Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    // ⚠ Under the row, full width: a URL field beside a radio is unreadable
    // at phone width, which is the only width there is.
    if (selected) content?.invoke()
}

/**
 * ⭐ A group of settings on a [StudioCard], its words in the page's own colour. ⚠ The card's Surface makes everything in it
 * [androidx.compose.material3.ColorScheme.onSurfaceVariant], so the names turned as grey as the notes under them.
 */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    StudioCard(modifier) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides ink) { content() }
    }
}

/** ⭐ A Settings section another screen links to: Settings opens on its [page], scrolled to it. */
enum class SettingsFocus(internal val page: Page) {
    /** The CivitAI key, from the checkpoint browser (1.6.407). */
    CIVITAI_KEY(Page.MODELS),
    /** The Default view's zoom, back from its mode. */
    ZOOM(Page.APPEARANCE),
    /** The Advanced view's text size, the same. */
    TEXT_SIZE(Page.APPEARANCE),
}

/** ⭐ Settings' pages, in pill order — the five groups (2026-10-10). */
internal enum class Page(val label: Int) {
    APPEARANCE(R.string.settings_appearance),
    PROMPTS(R.string.settings_prompts),
    MODELS(R.string.settings_models),
    RESULTS(R.string.settings_results),
    PERFORMANCE(R.string.settings_performance),
    ADVANCED(R.string.settings_advanced),
}

/**
 * ⭐ One outcome's sound (GitHub #79): its name, and Choose, which opens the system's own sound picker (notification
 * and alarm sounds, with the default on top). Kept in [Prefs] under [key]; the pick plays once so it is heard.
 */
@Composable
private fun RunSoundRow(label: String, key: String) {
    val ctx = LocalContext.current
    var chosen by remember(key) { mutableStateOf(Prefs.runSoundUri(ctx, key)) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { r ->
        if (r.resultCode != android.app.Activity.RESULT_OK) return@rememberLauncherForActivityResult
        @Suppress("DEPRECATION")
        val uri = r.data?.getParcelableExtra<android.net.Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        // ⚠ The picker's "Default" comes back as the default's own URI: kept as none, so it follows the phone's.
        val s = uri?.toString()?.takeIf { uri != android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION) }
        Prefs.setRunSoundUri(ctx, key, s)
        chosen = s
    }
    ChooseRow(label, com.abrah.nightmare.RunAlert.nameOf(ctx, chosen), stringResource(R.string.run_sound_choose)) {
        pick.launch(
            android.content.Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(
                    android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,
                    android.media.RingtoneManager.TYPE_NOTIFICATION or android.media.RingtoneManager.TYPE_ALARM,
                )
                .putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                .putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                .putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, label)
                .putExtra(
                    android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                    com.abrah.nightmare.RunAlert.soundFor(chosen),
                ),
        )
    }
}

/** ⭐ A setting that is chosen somewhere else: its name over what is chosen now, and the button that goes there. [main]: a row of its own among switches, its name as theirs ([SwitchRow]). */
@Composable
private fun ChooseRow(
    label: String, now: String, button: String, modifier: Modifier = Modifier,
    main: Boolean = false, onClick: () -> Unit,
) = Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 8.dp)) {
        if (main) NameWithInfo(label, null) else Text(label, style = MaterialTheme.typography.labelLarge)
        Text(now, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    StudioTextButton(onClick = onClick) { Text(button) }
}

/** ⚠ MB below a gigabyte, one decimal of GB above — the unit the Models tab uses. */
private fun sizeLabel(bytes: Long): String =
    if (bytes >= 1L shl 30) String.format(java.util.Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    else "${bytes shr 20} MB"

/** ⭐ What Settings shows of the API: on/off, its token, the addresses it listens on. */
data class ApiState(
    val on: Boolean, val token: String, val addresses: List<String>, val cors: Boolean = false,
    /** ⭐ Android 17 keeps the Wi-Fi's devices out until the person allows it ([com.abrah.nightmare.LocalNetwork]). */
    val lanBlocked: Boolean = false,
)

/**
 * ⭐ Settings → API: the switch, then — while on — where to reach it and the token every call
 * but `/info` carries (`docs/AGENT-API.md` §3). The token's Copy uses the clipboard; New token
 * cuts off every client holding the old one.
 */
@Composable
private fun ApiSection(
    api: ApiState, onApi: (Boolean) -> Unit, onRegenerate: () -> Unit, onCors: (Boolean) -> Unit, onAllowLan: () -> Unit,
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var revealed by remember { mutableStateOf(false) }
    var rotating by remember { mutableStateOf(false) }
    StudioCard {
        SectionHeading(stringResource(R.string.api_title), stringResource(R.string.api_note))
        com.abrah.nightmare.canvas.BoolKnobRow(
            stringResource(R.string.api_switch), null,
            api.on, onApi, note = stringResource(R.string.api_switch_hint, com.abrah.nightmare.api.ApiSettings.PORT),
        )
        if (!api.on) return@StudioCard
        if (api.lanBlocked) {
            ErrorNotice(stringResource(R.string.lan_blocked))
            StudioOutlinedButton(onClick = onAllowLan) { Text(stringResource(R.string.models_folder_allow)) }
        }
        if (api.addresses.isEmpty()) {
            Text(stringResource(R.string.api_no_network), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // ⭐ Each address on its own row with Copy (Violet Studio).
        for (a in api.addresses) {
            val url = "http://$a:${com.abrah.nightmare.api.ApiSettings.PORT}"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(url, style = metaValueStyle(), modifier = Modifier.weight(1f))
                CopyAction(url)
            }
        }
        Text(stringResource(R.string.api_token_label), style = MaterialTheme.typography.labelLarge)
        // ⭐⭐ The token is a credential: hidden until Reveal (the pack — and a screenshot of Settings
        // must not leak it).
        MetaPill {
            Text(
                if (revealed) api.token else "•••• •••• •••• ••••",
                style = metaValueStyle(),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            com.abrah.nightmare.ui.StudioTextButton(onClick = { revealed = !revealed }) {
                Text(stringResource(if (revealed) R.string.api_hide else R.string.api_reveal))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // ⚠ Destructive first, primary last (`docs/UI.md` §8.1). Rotating asks: clients holding
            // the old token stop working.
            StudioOutlinedButton(onClick = { rotating = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.api_regenerate))
            }
            com.abrah.nightmare.ui.StudioButton(
                onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(api.token)) },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.api_copy)) }
        }
        // ⭐ GitHub #54: off by default; the token stays the gate ([com.abrah.nightmare.api.ApiSettings.cors]).
        com.abrah.nightmare.canvas.BoolKnobRow(
            stringResource(R.string.api_cors), stringResource(R.string.api_cors_hint),
            api.cors, onCors,
        )
    }
    if (rotating) {
        StudioDialog(
            onDismissRequest = { rotating = false },
            title = { Text(stringResource(R.string.api_rotate_title)) },
            text = { Text(stringResource(R.string.api_rotate_body)) },
            confirmButton = {
                com.abrah.nightmare.ui.StudioButton(onClick = { rotating = false; onRegenerate() }) { Text(stringResource(R.string.api_regenerate)) }
            },
            dismissButton = {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { rotating = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/**
 * ⭐⭐ Settings → Prompts → Tag autocomplete (Local Dream's, 2026-10-10): the switch, then the tag
 * dictionary — Download (a1111-tagcomplete's Danbooru list, hosted with the models) or Import a
 * CSV — and the optional translation dictionary, import only. Each row says what is installed.
 */
@Composable
private fun TagDictionaryCard(
    s: com.abrah.nightmare.TagDictionary.State,
    progress: com.abrah.nightmare.ModelInstaller.Progress?,
    onEnabled: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: (Boolean) -> Unit,
    onDelete: (Boolean) -> Unit,
) {
    StudioCard(Modifier.padding(top = 8.dp)) {
        com.abrah.nightmare.canvas.BoolKnobRow(
            stringResource(R.string.tag_autocomplete), stringResource(R.string.tag_autocomplete_hint),
            s.enabled, onEnabled,
        )
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Text(stringResource(R.string.tag_dictionary), style = MaterialTheme.typography.labelLarge)
        Text(
            s.mainName?.let { stringResource(R.string.tag_dictionary_status, it, s.mainCount) }
                ?: stringResource(R.string.tag_dictionary_none),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (progress != null) {
            if (progress.total > 0) {
                StudioLinearProgress({ progress.fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                StudioLinearProgress(null, Modifier.fillMaxWidth())
            }
            StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.mainName == null) {
                    com.abrah.nightmare.ui.StudioButton(onClick = onDownload) { Text(stringResource(R.string.download)) }
                }
                StudioOutlinedButton(onClick = { onImport(false) }) {
                    Text(stringResource(if (s.mainName == null) R.string.tag_import else R.string.tag_replace))
                }
                if (s.mainName != null) {
                    StudioOutlinedButton(onClick = { onDelete(false) }) { Text(stringResource(R.string.delete)) }
                }
            }
        }
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Text(stringResource(R.string.tag_translation), style = MaterialTheme.typography.labelLarge)
        Text(
            s.translationName?.let { stringResource(R.string.tag_translation_status, it, s.translationCount) }
                ?: stringResource(R.string.tag_translation_none),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioOutlinedButton(onClick = { onImport(true) }) {
                Text(stringResource(if (s.translationName == null) R.string.tag_import else R.string.tag_replace))
            }
            if (s.translationName != null) {
                StudioOutlinedButton(onClick = { onDelete(true) }) { Text(stringResource(R.string.delete)) }
            }
        }
    }
}

/**
 * ⭐ The accent colours as swatches, one tap each (a tester's wish, 2026-10-24). A swatch is the colour itself, so
 * this is a row of circles rather than [SettingsScreen]'s radio rows; the selected one carries a ring and a tick, and
 * its NAME is written under the row, so colour is never the only signal. Wallpaper only on Android 12+.
 */
/**
 * ⭐ What [slot]'s chooser offers, in Settings and in the upscale picker's dropdown (GitHub #189): every upscaler that
 * fits it. ⚠ Rows this phone has no build of are left out: choosing one would fall back on every run.
 */
internal fun upscalerChoiceOptions(slot: com.abrah.nightmare.UpscaleSlot, rows: List<UpscalerRow>): List<UpscalerRow> =
    rows.filter { slot in it.spec.slots && (it.installed || it.build != null) }

/** ⭐ One option's name: the model, "(built in)" on the default, its download size when it is not on the phone yet. */
@Composable
internal fun upscalerChoiceName(slot: com.abrah.nightmare.UpscaleSlot, r: UpscalerRow): String {
    val name = r.spec.modelName(androidx.compose.ui.platform.LocalContext.current)
    return when {
        r.spec.id == slot.id -> stringResource(R.string.upscaler_choice_builtin, name)
        r.installed -> name
        else -> stringResource(R.string.upscaler_choice_download, name, (r.build?.bytes ?: 0L) shr 20)
    }
}

/**
 * ⭐⭐ **Realistic upscaler / Anime upscaler** (GitHub #189): the model behind each of the two upscale buttons, from
 * every upscaler that fits it ([com.abrah.nightmare.UpscalerChoice.options]: built-in, the hosted ESRGANs, imports).
 * ⚠ The SAME [com.abrah.nightmare.canvas.Chooser] the node's knobs draw, always a dropdown (the list grows with
 * imports). A model not on the phone says its size; the picker downloads it on first use.
 */
@Composable
internal fun UpscalerChoiceSection(
    choices: Map<com.abrah.nightmare.UpscaleSlot, String>,
    rows: List<UpscalerRow>,
    onChoose: (com.abrah.nightmare.UpscaleSlot, String) -> Unit,
) {
    SettingsCard {
        SectionHeading(stringResource(R.string.upscaler_choice_title), stringResource(R.string.upscaler_choice_note))
        // ⭐ Realistic first, as the user names them ("Realistic and Anime").
        for (slot in listOf(com.abrah.nightmare.UpscaleSlot.REALISTIC, com.abrah.nightmare.UpscaleSlot.ANIME)) {
            val options = upscalerChoiceOptions(slot, rows)
            val names = options.map { upscalerChoiceName(slot, it) }
            val current = choices[slot] ?: slot.id
            com.abrah.nightmare.canvas.Chooser(
                label = stringResource(if (slot == com.abrah.nightmare.UpscaleSlot.REALISTIC) R.string.upscaler_choice_realistic else R.string.upscaler_choice_anime),
                hint = null,
                options = names,
                current = names.getOrNull(options.indexOfFirst { it.spec.id == current }) ?: current,
                onPick = { picked -> options.getOrNull(names.indexOf(picked))?.let { onChoose(slot, it.spec.id) } },
                variesInLength = true,
            )
        }
    }
}

/**
 * ⭐ The app's own language: the phone's, or one of the five the app is written in, each named in itself.
 * `res/xml/locales_config.xml` lists the same five for the phone's App languages page.
 *
 * ⚠ Kept and applied by the app ([AppLanguage]), not by Android alone: a phone was found that keeps the per-app
 * language and hands a restarted screen its own language all the same. A pick is stored, written to the phone's
 * page, and the screen restarts once in it.
 * ⚠ Still hidden below Android 13, where the phone has no App languages page. The app's own store would work there
 * too; showing the card there is a decision of its own, not made here.
 */
@Composable
private fun AppLanguageCard() {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    // ⚠ Asked once per screen ([AppLanguage.current] calls the system); a pick moves the dot at once, before the restart.
    var current by remember { mutableStateOf(AppLanguage.current(context)) }
    StudioCard {
        SectionHeading(stringResource(R.string.language_title))
        for ((tag, name) in APP_LANGUAGES) {
            val pick = {
                current = tag
                AppLanguage.choose(context, tag)
            }
            Row(Modifier.fillMaxWidth().clickable(onClick = pick), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = current == tag, onClick = pick)
                Text(name ?: stringResource(R.string.language_system), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** ⭐ "installed · 24 KB": most embeddings are under 1 MB and read "0 MB" ([com.abrah.nightmare.ModelInstaller.sizeText]'s rule). */
@Composable
internal fun installedText(bytes: Long): String =
    if (bytes < 1L shl 20) stringResource(R.string.installed_kb, bytes shr 10) else stringResource(R.string.installed_mb, bytes shr 20)

private const val API_LOOK_MS = 2_000L

/** ⚠ With a plain text the caret stands at 0 once the app sets the focus: the address was typed in FRONT of "https://" (the prompt's and Save's fields had it too). */
private fun caretAtEnd(text: String) =
    androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))

/** ⚠ Each language named in itself, never translated; null = the phone's ([R.string.language_system]). */
private val APP_LANGUAGES =
    listOf("" to null, "en" to "English", "ru" to "Русский", "zh" to "中文", "ja" to "日本語", "ko" to "한국어")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AccentSwatches(
    accent: Prefs.Accent, onAccent: (Prefs.Accent) -> Unit,
    /** ⭐ Material 3 style takes the wallpaper's colours whatever is picked here: dimmed, no tap. The pick is kept for when it is off. */
    byWallpaper: Boolean = false,
) {
    val shown = if (byWallpaper) Prefs.Accent.WALLPAPER else accent
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val choices = Prefs.Accent.entries.filter {
        it != Prefs.Accent.WALLPAPER || android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    }
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().alpha(if (byWallpaper) 0.38f else 1f)) {
        for (a in choices) {
            // ⭐ The wallpaper swatch is its three colours swept round the circle, so it reads as "from the
            // wallpaper" rather than as one more colour.
            val fill = if (a == Prefs.Accent.WALLPAPER && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                (if (dark) androidx.compose.material3.dynamicDarkColorScheme(context) else androidx.compose.material3.dynamicLightColorScheme(context))
                    .let { androidx.compose.ui.graphics.Brush.sweepGradient(listOf(it.primary, it.secondary, it.tertiary, it.primary)) }
            } else androidx.compose.ui.graphics.SolidColor(paletteOf(a).let { if (dark) it.fill else it.lightFill })
            val name = stringResource(accentName(a))
            androidx.compose.foundation.layout.Box(
                Modifier.size(48.dp)
                    .selectable(selected = shown == a, enabled = !byWallpaper, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { onAccent(a) })
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(36.dp)
                        .then(
                            if (shown == a) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.CircleShape)
                            else Modifier,
                        )
                        .padding(if (shown == a) 4.dp else 0.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(fill, androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (shown == a) {
                        androidx.compose.material3.Icon(
                            androidx.compose.material.icons.Icons.Filled.Check, contentDescription = null,
                            tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
    Text(stringResource(accentName(shown)), style = MaterialTheme.typography.bodyLarge)
}

private fun accentName(a: Prefs.Accent): Int = when (a) {
    Prefs.Accent.VIOLET -> R.string.accent_violet
    Prefs.Accent.WALLPAPER -> R.string.accent_wallpaper
    Prefs.Accent.BLUE -> R.string.accent_blue
    Prefs.Accent.TEAL -> R.string.accent_teal
    Prefs.Accent.ORANGE -> R.string.accent_orange
    Prefs.Accent.PINK -> R.string.accent_pink
}

/**
 * ⭐ The optional name in the share credit, [Prefs.SHARE_NAME_MAX] characters at most. ⚠ Saved on Done or focus loss,
 * as the mirror address is, not per keystroke.
 */
@Composable
private fun ShareNameField(name: String, onSave: (String) -> Unit) {
    var text by remember(name) { mutableStateOf(name) }
    StudioTextField(
        value = text,
        onValueChange = { text = it.take(Prefs.SHARE_NAME_MAX) },
        singleLine = true,
        label = { Text(stringResource(R.string.share_credit_name)) },
        supportingText = { Text("${text.length}/${Prefs.SHARE_NAME_MAX}") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSave(text) }),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { if (!it.isFocused && text != name) onSave(text) },
    )
}

/** ⭐ TG-046: show the picture forming while a DiT model renders ([Prefs.ditLivePreview]), on by default. */
@Composable
private fun LivePreviewCard(contentFilter: Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var on by remember { mutableStateOf(Prefs.ditLivePreview) }
    StudioCard {
        SectionHeading(stringResource(R.string.live_preview_title))
        SwitchRow(
            label = stringResource(R.string.live_preview_label),
            hint = stringResource(R.string.live_preview_note),
            // ⚠ Unfinished frames are not checked, so the filter shows none: said here, and the pick is kept.
            checked = on && !contentFilter,
            onChange = { v -> on = v; Prefs.setDitLivePreview(ctx, v) },
            enabled = !contentFilter,
            note = stringResource(R.string.live_preview_filtered).takeIf { contentFilter },
        )
    }
}
