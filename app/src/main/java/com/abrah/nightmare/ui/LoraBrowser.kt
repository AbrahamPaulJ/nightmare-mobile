package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Family
import com.abrah.nightmare.LoraSources
import com.abrah.nightmare.LoraSources.Hit
import com.abrah.nightmare.LoraSources.Page
import com.abrah.nightmare.LoraSources.Sort
import com.abrah.nightmare.LoraSources.Source
import com.abrah.nightmare.LoraSources.Target
import com.abrah.nightmare.LoraSources.Version
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ⭐⭐⭐ **Get LoRAs — search CivitAI or Hugging Face and download into `_loras`**
 * (`docs/LORA-BROWSER.md`). Opened from a node's LoRA list, on that node's family.
 *
 * ⭐ **Search as you type**, 350 ms after the last key — measured: a search on a
 * kept-alive connection answers in 0.27–0.53 s, so results land ~0.6–0.9 s after
 * the typing stops. A newer query CANCELS the one in flight ([LaunchedEffect]
 * restarts); Enter searches at once. The sheet opens on "most downloaded for
 * this family", which also opens the connection before the first keystroke.
 *
 * ⚠⚠ Built from the shared pieces (`docs/UI.md` §8): [ScreenHeader], [SearchBox],
 * [Pill], [PillMenu], [BackRow], [ErrorNotice] (§8.5),
 * [Badge] and [familyColor] from the Models browser, and each downloadable
 * version is a [DownloadCard] (§8.1) — the size, the live byte count, the bar
 * and Cancel come with it.
 *
 * ⚠ The content is split from [com.abrah.nightmare.ui.PullDownSheet] so a golden
 * (`LoraBrowserScreenshotTest`) can draw it, and [search] / [details] are parameters so it draws without a
 * network.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoraBrowserContent(
    initialTarget: Target,
    /** File names in `_loras` — what "Added" is decided by. */
    installed: Set<String>,
    /** The browser's download in flight: its file's key ([Version.fetchKey]) → progress. */
    fetch: Pair<String, ModelInstaller.Progress>?,
    /** Why the last download failed, by its file's key ([Version.fetchKey]). */
    fetchError: Pair<String, Throwable>?,
    /** A render or another download is running (one at a time, §8.1). */
    busy: Boolean,
    civitaiKey: String,
    mature: Boolean,
    onSaveKey: (String) -> Unit,
    onDownload: (label: String, version: Version) -> Unit,
    onCancel: () -> Unit,
    /**
     * ⭐ TG-049: LoRAs (a node's list) or checkpoints (the Models import). Checkpoints: CivitAI only, the families that
     * import a CivitAI file as it is ([LoraSources.CHECKPOINT_TARGETS]), no LoRA size cap; [onDownloadCheckpoint] imports.
     */
    kind: LoraSources.Kind = LoraSources.Kind.LORA,
    onDownloadCheckpoint: (label: String, version: Version, target: Target) -> Unit = { _, _, _ -> },
    /** ⭐ Checkpoints downloaded whose import failed after it ([com.abrah.nightmare.CheckpointInstall.keptKeys]): Repair imports them. */
    kept: Set<String> = emptySet(),
    /** ⭐ Delete in the ⋮ of a [kept] version's card, after its confirm: the download goes. */
    onDeleteKept: (label: String, version: Version) -> Unit = { _, _ -> },
    /** ⭐ …and it is a download: Download stays on, and its tap says what to wait for ([com.abrah.nightmare.HarnessViewModel.downloadLora]). */
    downloading: Boolean = false,
    /** ⭐ Checkpoints: the key link opens Settings on its CivitAI key ([SettingsFocus.CIVITAI_KEY]). */
    onOpenKeySettings: () -> Unit = {},
    search: suspend (Source, Target, String, Sort, String?) -> Page = { src, t, q, s, c ->
        withContext(Dispatchers.IO) { LoraSources.search(src, t, q, s, c, mature, civitaiKey.ifBlank { null }, kind) }
    },
    details: suspend (Hit, Target) -> Hit = { h, t -> withContext(Dispatchers.IO) { LoraSources.details(h, t) } },
    /** ⚠ A pasted link → the one model it names. */
    resolveLink: suspend (LoraSources.Link, Target) -> Hit? = { link, t ->
        withContext(Dispatchers.IO) {
            when (link) {
                is LoraSources.Link.Civitai -> LoraSources.civitaiModel(link.modelId, t, mature, civitaiKey.ifBlank { null }, kind)
                is LoraSources.Link.HuggingFace -> LoraSources.hfRepo(link.repo, t)
            }
        }
    },
    modifier: Modifier = Modifier,
) {
    var target by remember { mutableStateOf(initialTarget) }
    var source by remember { mutableStateOf(Source.CIVITAI) }
    val checkpoints = kind == LoraSources.Kind.CHECKPOINT
    val targets = if (checkpoints) LoraSources.CHECKPOINT_TARGETS else Target.entries
    // ⭐ What "Added" is decided by, the size cap and the download: a checkpoint is imported, not kept as a file here.
    val shownInstalled = if (checkpoints) emptySet() else installed
    val sizeCap = if (checkpoints) Long.MAX_VALUE else LoraSources.MAX_LORA_BYTES
    val download: (String, Version) -> Unit =
        if (checkpoints) { label, v -> onDownloadCheckpoint(label, v, target) } else onDownload
    var sort by remember { mutableStateOf(Sort.DOWNLOADS) }
    var query by remember { mutableStateOf("") }
    // ⚠ Bumped by Enter and by a pill: the next search skips the debounce.
    var now by remember { mutableIntStateOf(0) }
    var immediate by remember { mutableStateOf(true) }
    var hits by remember { mutableStateOf<List<Hit>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    /** ⚠ A "Load more" that failed, apart from [error]: the hits already shown stay good. */
    var moreError by remember { mutableStateOf<Throwable?>(null) }
    var selected by remember { mutableStateOf<Hit?>(null) }
    // ⭐ Checkpoints: the description is folded until asked for.
    var aboutOpen by remember { mutableStateOf(false) }
    // ⚠ Out here, not in the list: opening a LoRA takes the list out of composition, and a state
    // remembered inside it came back at the top every time (a tester, 2026-10-17).
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val cache = remember { HashMap<String, Page>() }
    val scope = rememberCoroutineScope()
    // ⚠ The running "Load more", cancelled by a NEW search: its late page was appended to the next search's
    // list, with the old search's cursor, and its `loading = false` cut across the new one.
    val more = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }

    // ⚠⚠ The key and the mature switch are keys too: pasting a CivitAI key into the banner left the "needs a
    // key" error and the old results up until the query changed.
    LaunchedEffect(source, target, sort, query.trim(), now, civitaiKey, mature) {
        more[0]?.cancel()
        more[0] = null
        val q = query.trim()
        if (!immediate && q.isNotEmpty()) delay(DEBOUNCE_MS)
        immediate = false
        // ⭐ A new search starts at the top; coming back from a LoRA does not run this.
        listState.scrollToItem(0)
        loading = true
        error = null
        moreError = null
        val key = "$kind|$source|$target|$sort|$q|$mature|${civitaiKey.isNotBlank()}"
        val result = runCatching {
            cache[key] ?: run {
                val link = LoraSources.parseLink(q)
                if (link != null) Page(listOfNotNull(resolveLink(link, target)), null)
                else search(source, target, q, sort, null)
            }.also { cache[key] = it }
        }
        // ⚠⚠ A newer keystroke CANCELS this search, and the cancellation arrives
        // as an exception that runCatching catches — rethrown, or every cancelled
        // search would paint itself as an error.
        result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        result.onSuccess { hits = it.hits; next = it.next }
            .onFailure {
                hits = emptyList(); next = null; error = it
                // ⚠ So the notice's share icon has the stack (§8.5).
                if (it !is LoraSources.Failure) com.abrah.nightmare.ErrorReport.record(it)
            }
        loading = false
    }

    // ⚠⚠ Laid out like [LibraryScreen] and Settings — the other two bodies of a
    // [PullDownSheet]: `navigationBarsPadding().padding(16.dp)`, then
    // [ScreenHeader]. Before 1.6.098 it had no padding of its own and ran into
    // both edges of the sheet (phone, 2026-10-07).
    Column(modifier.fillMaxSize().navigationBarsPadding().padding(16.dp)) {
    val shown = selected
    if (shown != null) {
        // ⚠ Back leaves the LoRA before it leaves the sheet, as a Models family page does.
        BackHandler { selected = null }
        LoraDetail(
            shown, target, shownInstalled, fetch, fetchError, busy, civitaiKey, onSaveKey, download, onCancel,
            details = details, onBack = { selected = null }, checkpoints = checkpoints, downloading = downloading, sizeCap = sizeCap, kept = if (checkpoints) kept else emptySet(),
            onDeleteKept = onDeleteKept,
        )
        return@Column
    }

    // ⭐ The family pills, then search, then source and sort.
    // ⭐ Checkpoints: the title, the fold, the pills, the search and the key line are the FIRST ITEM of the list, so they
    // scroll away and the results get the whole height (1.6.408). The LoRA browser keeps them pinned, as before.
    val header: @Composable ColumnScope.() -> Unit = {
        ScreenHeader(stringResource(if (checkpoints) R.string.lb_title_checkpoints else R.string.lb_title), onClose = null)
        if (checkpoints) {
            // ⭐ The description folds to one line (1.6.408, the user's walkthrough: five lines of prose left the list no
            // room). The SAME fold header the node inspector's More options uses; its first sentence is the disclaimer.
            // ⚠ The colour SET: the fold's title takes the inherited content colour, which is black outside a Surface.
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            ) {
                com.abrah.nightmare.canvas.MoreOptionsHeader(
                    open = aboutOpen, on = emptyList(), onToggle = { aboutOpen = !aboutOpen },
                    title = R.string.lb_checkpoint_about, minHeight = 48.dp,
                )
            }
            if (aboutOpen) Text(
                stringResource(R.string.lb_checkpoint_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            )
        }
        // ⚠ Its own scrolling row under the title since 1.6.146: seven families do not fit beside it,
        // and a scrolling row in the header's slot took the whole width and hid the title.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (t in targets) Pill(t.label, t == target) { immediate = true; target = t }
        }
        if (target.experimental && !checkpoints) {
            com.abrah.nightmare.canvas.ExperimentalLoraNote(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        SearchBox(
            query, { query = it },
            modifier = Modifier.padding(top = 8.dp),
            hint = stringResource(if (checkpoints) R.string.lb_search_hint_checkpoints else R.string.lb_search_hint),
            onSubmit = { immediate = true; now++ },
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (s in Source.entries) {
                if (checkpoints && s != Source.CIVITAI) continue
                Pill(sourceLabel(s), s == source) { immediate = true; source = s }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                PillMenu(Sort.entries, sort, { sortLabel(it) }) { immediate = true; sort = it }
            }
        }
        if (checkpoints && civitaiKey.isBlank()) {
            // ⭐ Checkpoints: one line to Settings' key, not the key card (1.6.407, the user's walkthrough: the card left
            // the list barely visible). Most checkpoints download without a key; a version that needs one asks on its card.
            Text(
                stringResource(R.string.lb_key_link_checkpoints),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.studio.accentText,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpenKeySettings)
                    .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
            )
        } else if (source == Source.CIVITAI && civitaiKey.isBlank()) {
            // ⭐ The [FamilyHeader] note's card: grey prose on `surfaceContainer`.
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.lb_key_banner),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CivitaiKeyField(civitaiKey, onSaveKey)
                }
            }
        }

    }
    if (!checkpoints) header()

    LazyColumn(
        Modifier.weight(1f).fillMaxWidth().padding(top = if (checkpoints) 0.dp else 12.dp),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (checkpoints) item(key = "header") { Column(Modifier.fillMaxWidth()) { header() } }
        if (loading && hits.isEmpty()) {
            item { Status(stringResource(R.string.lb_searching), spinner = true) }
        }
        // ⭐ The app's one failure look (`docs/UI.md` §8.5); reportable only when
        // it is a fault, not a site saying no (region, key, early access).
        // ⚠ Review round 2, network-clients-7: a key refused (or needed) gets its field here, where the notice says
        // "below", unless the header's key card already shows one.
        val keyCardShown = !checkpoints && source == Source.CIVITAI && civitaiKey.isBlank()
        error?.let { e ->
            item { ListFailure(e, civitaiKey.takeUnless { keyCardShown }, onSaveKey, checkpoints) }
        }
        if (!loading && error == null && hits.isEmpty()) {
            item { Status(stringResource(if (checkpoints) R.string.lb_no_results_checkpoints else R.string.lb_no_results)) }
        }
        items(hits, key = { "${it.source}|${it.id}" }) { hit ->
            LoraHitCard(hit, target, shownInstalled) { selected = hit }
        }
        val cursor = next
        if (cursor != null && hits.isNotEmpty()) {
            // ⭐ Audit A13-5: said here, where the person is. As the list's first item it was off screen, and stayed there
            // over the results of the next try that worked.
            moreError?.let { e ->
                item { ListFailure(e, civitaiKey.takeUnless { keyCardShown }, onSaveKey, checkpoints) }
            }
            item {
                StudioTextButton(
                    enabled = !loading,
                    onClick = {
                        loading = true
                        moreError = null
                        more[0] = scope.launch {
                            runCatching { search(source, target, query.trim(), sort, cursor) }
                                .also { r -> r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it } }
                                .onSuccess { p -> hits = (hits + p.hits).distinctBy { it.id }; next = p.next }
                                .onFailure {
                                    moreError = it
                                    if (it !is LoraSources.Failure) com.abrah.nightmare.ErrorReport.record(it)
                                }
                            loading = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.lb_load_more)) }
            }
        }
    }
    }
}

private const val DEBOUNCE_MS = 350L

@Composable
private fun sourceLabel(s: Source): String = when (s) {
    Source.CIVITAI -> "CivitAI"
    Source.HUGGINGFACE -> "Hugging Face"
}

@Composable
private fun sortLabel(s: Sort): String = stringResource(
    when (s) {
        Sort.DOWNLOADS -> R.string.lb_sort_downloads
        Sort.RATED -> R.string.lb_sort_rated
        Sort.NEWEST -> R.string.lb_sort_newest
    },
)

/** ⭐ A failed search or Load more; a CivitAI key refused or needed gets the key field under it, when [key] is not null. */
@Composable
private fun ListFailure(e: Throwable, key: String?, onSaveKey: (String) -> Unit, checkpoints: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ErrorNotice(failureText(e, checkpoints), Modifier.fillMaxWidth(), reportable = e !is LoraSources.Failure)
        if (key != null && (e is LoraSources.Failure.NeedsKey || e is LoraSources.Failure.BadKey)) CivitaiKeyField(key, onSaveKey)
    }
}

/** ⭐ The sentence a person can act on, for every failure [LoraSources] names. */
@Composable
private fun failureText(e: Throwable, checkpoints: Boolean): String = when (e) {
    is LoraSources.Failure.RegionBlocked -> stringResource(if (checkpoints) R.string.lb_err_region_checkpoints else R.string.lb_err_region)
    is LoraSources.Failure.NeedsKey -> stringResource(if (checkpoints) R.string.lb_err_key_checkpoint else R.string.lb_err_key)
    is LoraSources.Failure.BadKey -> stringResource(R.string.lb_err_bad_key)
    is LoraSources.Failure.Gated -> stringResource(R.string.lb_err_gated)
    is LoraSources.Failure.OtherFamily -> if (!checkpoints) stringResource(R.string.lb_err_other_family, e.family)
    else stringResource(R.string.lb_err_other_family_checkpoint, e.family) +
        // ⭐ These two have a way in, by a PC. ⚠ Not a family the app does not run at all.
        if (e.family.split(", ").any { it.startsWith("SD 1") || it.startsWith("SDXL") }) " " + stringResource(R.string.lb_checkpoint_convert) else ""
    is LoraSources.Failure.EarlyAccess ->
        e.until?.let { stringResource(R.string.lb_early_access_until, it.substringBefore('T')) }
            ?: stringResource(R.string.lb_early_access)
    // ⚠ Before [neverAnswered], which asks the causes: a download that dropped at 800 MB read "Could not reach the site".
    is ModelInstaller.GaveUp -> {
        val context = LocalContext.current
        remember(e, context) { ModelInstaller.whyFailed(context, e) }
    }
    // ⚠ Review round 2, network-clients-1: only a connection that never answered is "Could not reach the site". A full
    // phone, a damaged download, a refused import or an HTTP code came from a site that WAS reached: their own sentence.
    else -> if (neverAnswered(e)) stringResource(R.string.lb_err_network, e.message ?: e.javaClass.simpleName)
    else e.message ?: e.javaClass.simpleName
}

/**
 * ⭐ Pure: whether [e] (or what it wraps) is a connection that never got an answer or dropped: no address, refused, no
 * route, reset or aborted when Wi-Fi drops (all [java.net.SocketException]), timed out, TLS.
 */
internal fun neverAnswered(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(6).any {
    it is java.net.UnknownHostException || it is java.net.SocketException || it is java.net.SocketTimeoutException ||
        it is javax.net.ssl.SSLException
}

/** Searching, or nothing found — grey prose (`docs/UI.md` §8.5). A failure is an [ErrorNotice]. */
@Composable
private fun Status(text: String, spinner: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spinner) {
            StudioCircularProgress(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun Target.family(): Family = when (this) {
    Target.SD15 -> Family.SD15_SWAP
    Target.SDXL -> Family.SDXL_SWAP
    Target.ANIMA -> Family.ANIMA_DIT
    Target.FLUX2 -> Family.FLUX2
    Target.ZIMAGE -> Family.ZIMAGE
    Target.QWEN -> Family.QWEN21
    Target.KREA -> Family.KREA2
    Target.MOSS -> Family.MOSS
}

/** "12.3k", "1.2M" — a download count at a glance. */
internal fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.ROOT, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(java.util.Locale.ROOT, "%.1fk", n / 1_000.0)
    else -> n.toString()
}

/** ⭐ A result: the [ModelCardV2] look — badges, then a quiet status line — with a preview. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoraHitCard(hit: Hit, target: Target, installed: Set<String>, onOpen: () -> Unit) {
    val added = hit.versions.any { v -> com.abrah.nightmare.LoraInstall.isHere(v.file, installed) }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            RemoteThumb(hit.thumb, Modifier.size(76.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    hit.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val bases = hit.versions.map { it.baseModel }.distinct().ifEmpty { listOf(target.label) }
                    for (b in bases.take(3)) Badge(b, familyColor(target.family()))
                    if (added) Badge(stringResource(R.string.lb_added), MaterialTheme.colorScheme.primary)
                    if (hit.nsfw) Badge("NSFW", MaterialTheme.colorScheme.error)
                }
                Text(
                    listOfNotNull(
                        hit.creator?.let { stringResource(R.string.lb_by, it) },
                        stringResource(R.string.lb_downloads, compactCount(hit.downloads)),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** ⭐ One LoRA: its preview, its page, and a [DownloadCard] per version (or per file, on Hugging Face). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.LoraDetail(
    hit: Hit,
    target: Target,
    installed: Set<String>,
    fetch: Pair<String, ModelInstaller.Progress>?,
    fetchError: Pair<String, Throwable>?,
    busy: Boolean,
    civitaiKey: String,
    onSaveKey: (String) -> Unit,
    onDownload: (String, Version) -> Unit,
    onCancel: () -> Unit,
    details: suspend (Hit, Target) -> Hit,
    onBack: () -> Unit,
    sizeCap: Long = LoraSources.MAX_LORA_BYTES,
    kept: Set<String> = emptySet(),
    onDeleteKept: (String, Version) -> Unit = { _, _ -> },
    checkpoints: Boolean = false,
    downloading: Boolean = false,
) {
    val uri = LocalUriHandler.current
    val full by produceState<Result<Hit>?>(initialValue = if (hit.versions.isNotEmpty()) Result.success(hit) else null, hit) {
        if (hit.versions.isEmpty()) value = runCatching { details(hit, target) }
    }
    // ⭐ The Models family page's header ([BackRow]): the whole row is Back.
    BackRow(
        hit.name,
        listOfNotNull(
            hit.creator?.let { stringResource(R.string.lb_by, it) },
            stringResource(R.string.lb_downloads, compactCount(hit.downloads)),
        ).joinToString(" · "),
        onBack,
    )
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RemoteThumb(hit.thumb, Modifier.size(140.dp))
                Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Badge(sourceLabel(hit.source))
                        if (hit.nsfw) Badge("NSFW", MaterialTheme.colorScheme.error)
                    }
                    StudioOutlinedButton(onClick = { runCatching { uri.openUri(hit.pageUrl) } }) {
                        Text(stringResource(R.string.lb_open_page))
                    }
                }
            }
        }
        val result = full
        when {
            result == null -> item { Status(stringResource(R.string.lb_searching), spinner = true) }
            result.isFailure -> result.exceptionOrNull()!!.let { e ->
                item { ErrorNotice(failureText(e, checkpoints), Modifier.fillMaxWidth(), reportable = e !is LoraSources.Failure) }
            }
            // ⭐ Audit A13-7: none of its files is one the app reads; the page was empty and said nothing.
            result.getOrThrow().versions.isEmpty() -> item { Status(stringResource(R.string.lb_none_importable)) }
            else -> items(result.getOrThrow().versions, key = { it.id }) { v ->
                VersionCard(hit, v, installed, fetch, fetchError, busy, civitaiKey, onSaveKey, onDownload, onCancel, sizeCap, kept, onDeleteKept, checkpoints, downloading)
            }
        }
    }
}

/** ⭐ One version on the [DownloadCard] every downloadable row uses (`docs/UI.md` §8.1). */
@Composable
private fun VersionCard(
    hit: Hit,
    v: Version,
    installed: Set<String>,
    fetch: Pair<String, ModelInstaller.Progress>?,
    fetchError: Pair<String, Throwable>?,
    busy: Boolean,
    civitaiKey: String,
    onSaveKey: (String) -> Unit,
    onDownload: (String, Version) -> Unit,
    onCancel: () -> Unit,
    sizeCap: Long = LoraSources.MAX_LORA_BYTES,
    kept: Set<String> = emptySet(),
    onDeleteKept: (String, Version) -> Unit = { _, _ -> },
    checkpoints: Boolean = false,
    downloading: Boolean = false,
) {
    val file = v.file
    val here = com.abrah.nightmare.LoraInstall.isHere(file, installed)
    // ⚠ By the file's own key ([Version.fetchKey]): a Hugging Face version id is the same in every repo.
    val progress = fetch?.takeIf { it.first == v.fetchKey }?.second
    val tooLarge = file != null && file.bytes > sizeCap
    val size = file?.let { "${it.bytes shr 20} MB" }
    val waiting = com.abrah.nightmare.CheckpointInstall.keyOf(v) in kept
    val status = when {
        // ⚠ Not while it is at work: a repair under way is not "Incomplete" ([AddonCard]).
        waiting && progress == null -> listOfNotNull(stringResource(R.string.mb_status_incomplete), size)
        here -> listOfNotNull(stringResource(R.string.mb_status_installed), size)
        file == null -> listOf(stringResource(R.string.lb_no_file))
        v.earlyAccess -> listOf(stringResource(R.string.lb_early_access))
        tooLarge -> listOfNotNull(stringResource(R.string.lb_too_large), size)
        else -> listOfNotNull(stringResource(R.string.mb_status_not_installed), size)
    }.joinToString(" · ")
    val detail = listOfNotNull(
        v.baseModel.takeIf { it.isNotBlank() },
        v.trigger.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.lb_trigger, it.joinToString(", ")) },
    ).joinToString(" · ")
    // ⭐ Delete on a kept download ASKS first, as every Delete on Models (`docs/UI.md` §8.2).
    var deleting by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DownloadCard(
            title = v.name,
            emphasised = here,
            status = status,
            detail = detail,
            progress = progress,
        ) {
            when {
                progress != null -> StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                here -> StudioOutlinedButton(onClick = {}, enabled = false) { Text(stringResource(R.string.lb_added)) }
                // ⚠ ONE Row: the card lays its action out as a single child.
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    // ⭐ A kept download: the ⋮ with Delete of a stopped download's row ([AddonCard], [DeleteMenu]), then
                    // Repair where Download is on its siblings. It went only with Settings, Clean temp files.
                    if (waiting) DeleteMenu(busy = busy, onDelete = { deleting = true })
                    StudioButton(
                        onClick = { onDownload(hit.name, v) },
                        enabled = (!busy || downloading) && file != null && !tooLarge && !v.earlyAccess,
                    ) { Text(stringResource(if (waiting) R.string.repair else R.string.download)) }
                }
            }
        }
        val err = fetchError?.takeIf { it.first == v.fetchKey }?.second
        if (err != null) {
            // ⚠ The view model already `ErrorReport.record`s a non-site failure.
            ErrorNotice(failureText(err, checkpoints), Modifier.fillMaxWidth(), reportable = err !is LoraSources.Failure)
            if (err is LoraSources.Failure.NeedsKey || err is LoraSources.Failure.BadKey) {
                CivitaiKeyField(civitaiKey, onSaveKey)
            }
        }
    }
    if (deleting) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        // ⚠ The site's figure, as the card's status line has it; the file's own when the site lists none for the version now.
        val mb = remember(v.id) { (file?.bytes ?: com.abrah.nightmare.CheckpointInstall.keptBytes(ctx, v)) shr 20 }
        // ⭐ The title and the body of Mr.J's Delete (a download the phone holds whole): what it frees, what getting it back costs.
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, hit.name + " " + v.name),
            body = stringResource(R.string.models_delete_downloaded_body, mb, mb),
            onConfirm = { onDeleteKept(hit.name, v) },
            onDismiss = { deleting = false },
        )
    }
}

/**
 * ⭐ The CivitAI API key — ONE field, used by the browser's banner and by
 * Settings → Downloads, so the two cannot disagree. Hidden like a password;
 * committed on Save or the keyboard's Done, never per keystroke.
 */
@Composable
internal fun CivitaiKeyField(key: String, onSave: (String) -> Unit) {
    var text by remember(key) { mutableStateOf(key) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StudioTextField(
            value = text,
            onValueChange = { text = it.trim() },
            singleLine = true,
            label = { Text(stringResource(R.string.lb_key_label)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave(text) }),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        // ⚠ The field keeps 8dp above its edge for the label: level with the edge, not with that.
        StudioButton(onClick = { onSave(text) }, modifier = Modifier.padding(top = 8.dp), enabled = text != key) { Text(stringResource(R.string.save)) }
    }
}

// ---- previews --------------------------------------------------------------

/**
 * ⭐ A preview fetched off the main thread, decoded at most 256 px
 * ([com.abrah.nightmare.ImageStore]'s decode — `inSampleSize`, so the full image is
 * never allocated), and kept in a small cache so scrolling back costs nothing.
 * ⚠ Any failure is a blank square: a missing preview must never fail the list.
 */
@Composable
internal fun RemoteThumb(url: String?, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(initialValue = url?.let { ThumbCache.get(it) }, url) {
        if (url == null || value != null) return@produceState
        value = withContext(Dispatchers.IO) { ThumbCache.load(url) }
    }
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        bmp?.let {
            androidx.compose.foundation.Image(
                it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * ⭐ Audit A13-10: what a result's small picture may fetch. A Hugging Face repo has no thumbnail, only its own sample file,
 * which can be a clip or a picture of tens of MB: anything but a picture up to [THUMB_MAX] is left out, unread.
 * ⚠ A server may give no length, so the read is bounded as well.
 */
internal fun thumbBytes(type: String?, length: Long, input: java.io.InputStream): ByteArray? {
    if (type?.startsWith("image/", ignoreCase = true) == false && !type.startsWith("application/octet-stream", ignoreCase = true)) return null
    if (length > THUMB_MAX) return null
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 shl 10)
    while (true) {
        val n = input.read(buf)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > THUMB_MAX) return null
        out.write(buf, 0, n)
    }
}

internal const val THUMB_MAX = 3 shl 20

private object ThumbCache {
    private val cache = android.util.LruCache<String, ImageBitmap>(60)

    // ⚠ Only for its [com.abrah.nightmare.ImageStore.decode] (sampled, EXIF-upright); it stores nothing here.
    private val decoder = com.abrah.nightmare.ImageStore(limit = 1)

    fun get(url: String): ImageBitmap? = cache.get(url)

    fun load(url: String): ImageBitmap? = runCatching {
        val conn = LoraSources.openThumb(url) ?: return@runCatching null
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val bytes = conn.inputStream.use { thumbBytes(conn.contentType, conn.contentLengthLong, it) } ?: return@runCatching null
            decoder.decode(bytes, 256)?.asImageBitmap()
        } finally {
            conn.disconnect()
        }
    }.getOrNull()?.also { cache.put(url, it) }
}
