package com.abrah.nightmare.ui

import com.abrah.nightmare.canvas.Refusal
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelFeatures
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.R

// ============================================================================
// ⭐⭐⭐ The Models browser — the user's concept art, 2026-10-05.
//
// Capability chips replaced the swipeable family tabs; a search box and a
// Family list sit under them; the list is "Installed" first, then "Available",
// then "Not for this phone" collapsed at the bottom (the user: *"put all
// unsupported models in its own section so user only sees whats supported"*).
// A family filters the page in place. The pure half (what is shown, in which section)
// is here and tested in `ModelBrowserTest`; the composables draw it.
// ============================================================================

/** ⭐ The chips at the top of Models. */
enum class ModelKind { ALL, GENERATE, EDIT, INPAINT, VIDEO, UPSCALE, FACES, MUSIC, OBJECTS, MRJ, TOOLS }

/**
 * ⭐ A DEDICATED inpainting checkpoint — the 9-channel ones and an npuforge
 * Swap conversion with Inpaint ticked. ⚠ Not "can inpaint": nearly every family
 * can (by blend), so a chip on that would list everything.
 */
fun ModelSpec.isInpaintModel(): Boolean = when (family) {
    // ⭐ A Swap conversion says so itself ([ModelFeatures]) — never its name, which the user may change.
    Family.SD15_SWAP, Family.SDXL_SWAP -> ModelFeatures.INPAINT in featureSet
    else -> fill || backendType == ModelCatalog.SD15_NPU_INPAINT ||
        id.contains("inpaint", ignoreCase = true) ||
        label.contains("inpaint", ignoreCase = true)
}

/** ⭐ Whether a CHECKPOINT row belongs under [kind]. Video/Upscale/Faces/Tools hold no checkpoints. */
fun matchesKind(spec: ModelSpec, kind: ModelKind): Boolean = when (kind) {
    ModelKind.ALL, ModelKind.GENERATE -> true
    ModelKind.EDIT -> spec.family.edit
    ModelKind.INPAINT -> spec.isInpaintModel()
    ModelKind.VIDEO, ModelKind.UPSCALE, ModelKind.FACES, ModelKind.MUSIC, ModelKind.OBJECTS, ModelKind.MRJ, ModelKind.TOOLS -> false
}

/** ⭐ What a checkpoint is, for the search: its family, what it does, whose it is. ⚠ Never its starter prompt ("ace" in "face"). */
internal fun typeWords(spec: ModelSpec): String = buildString {
    // ⭐ "SD 1.5" is typed sd15 too.
    append(spec.id).append(' ').append(spec.family.label).append(' ').append(spec.family.label.replace(".", ""))
    // ⭐ ...and SDXL is typed xl: every one of them, whatever its name.
    if (spec.family == com.abrah.nightmare.Family.SDXL) append(" xl")
    if (spec.isInpaintModel()) append(" inpaint inpainting")
    if (spec.family.edit) append(" edit editing")
    if (spec.family.dit) append(" dit")
    if (spec.isCustom) append(" imported")
    if (spec.community) append(" community")
    append(' ').append(ModelCatalog.lookWords(spec))
}

fun matchesQuery(spec: ModelSpec, query: String): Boolean = searchRank(spec.label, typeWords(spec), query) != null

private val PARTS = Regex("""\p{L}+|\d+""")
private val HUMPS = Regex("""\p{Lu}?\p{Ll}+|\p{Lu}+(?!\p{Ll})""")

/** Letters and digits apart: "YuE2" is yue, 2. */
private fun parts(s: String): List<String> = PARTS.findAll(s).map { it.value.lowercase() }.toList()

/**
 * …and the words inside a run-together name: "AbsoluteReality" has a reality, "AnimagineXL" an xl, "AnythingV5" a v5. ⚠ A short
 * one only in capitals, or one capital before a number: two small letters inside a name are not a word.
 */
private fun words(s: String): List<String> =
    parts(s) + HUMPS.findAll(s).filter { m ->
        val w = m.value
        w.length > 2 || (w.length == 2 && w.all(Char::isUpperCase)) || (w[0].isUpperCase() && w.length == 1 && s.getOrNull(m.range.last + 1)?.isDigit() == true)
    }.map { it.value.lowercase() }

/**
 * ⭐⭐ The search's one rule, for every kind of card (the user, 2026-12-22: "If i type ace its not showing ace models at top
 * but some sdxl models"): each word typed must START a word. 0 when [name] starts with what was typed, 1 when every word is
 * in the name, 2 when the family or type words ([type]) are needed, null for no match.
 */
internal fun searchRank(name: String, type: String, query: String): Int? {
    val typed = parts(query)
    // ⚠ Only signs typed: nothing to look for is everything when blank, nothing otherwise.
    if (typed.isEmpty()) return if (query.isBlank()) 0 else null
    val own = parts(name)
    if (own.size >= typed.size && typed.indices.all { own[it].startsWith(typed[it]) }) return 0
    val inName = words(name)
    if (typed.all { t -> inName.any { it.startsWith(t) } }) return 1
    val all = inName + words(type)
    return if (typed.all { t -> all.any { it.startsWith(t) } }) 2 else null
}

fun matchesWords(hay: String, query: String): Boolean = searchRank(hay, "", query) != null

/** ⭐ One card the search can find: what it is called, what it is, and how its own tab draws it. */
internal class ModelHit(
    val name: String,
    val type: String,
    val installed: Boolean,
    /** ⭐ A tool's category and row ([toolsOf], [installedTools]); null on every other card. */
    val tool: Pair<ToolKind, ToolRow>? = null,
    /** What an installed card that is no tool takes, for "Installed tools" ([toolBytes]): an upscaler, LivePortrait. */
    val onDisk: Long = 0L,
    /** ⭐ Its key in the Family list ([FamilyCount.key]); null for a card of no family. */
    val family: String? = null,
    /** ⭐ Its card cannot run here and nothing of it is: it goes under "Not for this phone" ([hitSections]). */
    val unsupported: Boolean = false,
    /** ⭐ Its download is running: in All it is under Downloading, as a checkpoint is. */
    val coming: Boolean = false,
    /** ⭐ Its key in [com.abrah.nightmare.LastUse]: when it last ran ([InstalledSort.RECENT]). */
    val use: String? = null,
    val show: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
)

/**
 * ⭐ The Tools tab's categories (the user, 2026-12-28: "quickly select a category for eg: controlnets, taggers etc, but not
 * too specific"). ⚠ Broad on purpose: a new tool joins one of these before it gets its own.
 */
enum class ToolKind { ALL, CONTROLNET, REFERENCE, POSE_DEPTH, MASK, PROMPT, POST }

/** ⭐ The categories to choose from ([toolRows]), each with how many tools it holds here: All, then only those with one. */
internal fun toolCounts(tools: List<ModelHit>): List<Pair<ToolKind, Int>> =
    ToolKind.entries.map { k -> k to tools.count { k == ToolKind.ALL || it.tool?.first == k } }
        .filter { it.first == ToolKind.ALL || it.second > 0 }

internal fun toolRows(counts: List<Pair<ToolKind, Int>>): List<FilterRow> =
    counts.map { (k, n) -> FilterRow(k.name.takeIf { k != ToolKind.ALL }, n) { toolKindLabel(k) } }

/** ⭐ The tools under [kind]; all of them when its last one has gone (a delete can take its row away, audit A13-9's rule). */
internal fun toolsOf(tools: List<ModelHit>, kind: ToolKind): List<ModelHit> = tools.filter { it.tool?.first == kind }.ifEmpty { tools }

/** ⭐ The tools that take space on this phone, for the row under Installed in All: installed, or what a stopped download left. */
internal fun installedTools(tools: List<ModelHit>): List<ModelHit> =
    tools.filter { h -> h.tool?.second?.let { it.installed || (it.partial && it.progress == null) } == true }

/**
 * ⭐ How the installed models are listed, and the tools under them (the user, 2026-12-28 and 2027-01-01). [RECENT]: the last one that ran is first;
 * what never ran follows in the order it had, the model in use and then the catalogue's.
 */
internal enum class InstalledSort(val label: Int) { RECENT(R.string.mb_sort_recent), LARGEST(R.string.mb_sort_largest) }

/** ⭐ [items] as [sort] lists them, by the size each one's card SAYS or by [used] ([com.abrah.nightmare.LastUse.all]); equal ones keep their order. */
internal fun <T> InstalledSort.of(items: List<T>, used: Map<String, Long>, key: (T) -> String?, shown: (T) -> Long): List<T> =
    if (this == InstalledSort.LARGEST) items.sortedByDescending(shown) else items.sortedByDescending { i -> key(i)?.let { used[it] } ?: 0L }

internal fun InstalledSort.of(cards: List<ModelHit>, used: Map<String, Long>): List<ModelHit> = of(cards, used, { it.use }, { it.shownBytes() })

/** ⭐ The size on its card, what an installed one is sorted by. */
internal fun ModelHit.shownBytes(): Long = tool?.second?.shownBytes ?: onDisk

/** ⭐ The size on the card of a checkpoint: what it takes, or what a download brings. Null where there is neither. */
internal fun ModelRow.shownBytes(): Long? = when {
    installed -> onDisk
    // ⚠ An import Repair cannot help has no size to download.
    partial && spec.isCustom && !repairable -> build?.bytes
    // ⭐ What the button fetches, as "Why is this recommended?" and the download window say: a model converted on the phone brings its
    // source, larger than what is kept. ⚠ Nothing left to download, only to unpack: its whole size, never 0.00 GB.
    else -> fetchBytes.takeIf { it > 0 && (partial || build != null) } ?: build?.bytes
}

/** ⚠ What they take together. The IP-Adapters share one folder and each row holds its whole size ([ToolRow.sharedDisk]): counted once. */
internal fun toolBytes(tools: List<ModelHit>): Long {
    val rows = tools.mapNotNull { it.tool?.second }
    return tools.filter { it.tool == null }.sumOf { it.onDisk } + rows.filter { it.sharedDisk == null }.sumOf { it.onDisk } +
        rows.filter { it.sharedDisk != null }.groupBy { it.sharedDisk }.values.sumOf { same -> same.maxOf { it.onDisk } }
}

/** ⭐ The hits for [query], best first: by [searchRank], then installed, then the order given. */
internal fun searchHits(cards: List<ModelHit>, query: String): List<ModelHit> =
    cards.mapNotNull { c -> searchRank(c.name, c.type, query)?.let { it to c } }
        .sortedWith(compareBy({ it.first }, { !it.second.installed }))
        .map { it.second }

/** ⭐ The three sections of a page of [ModelHit]s: Video, Music and Tools (Abraham, 2026-12-31: one style on every chip). */
internal class HitSections(val installed: List<ModelHit>, val available: List<ModelHit>, val unsupported: List<ModelHit>)

/** ⚠ Pure: [HitSections], each in the order given. An installed one is Installed whatever the chip. */
internal fun hitSections(cards: List<ModelHit>): HitSections {
    val (here, others) = cards.partition { it.installed }
    val (no, available) = others.partition { it.unsupported }
    return HitSections(here, available, no)
}

/** ⚠ Bytes that are here or coming keep their card in view, as on Mr.J's tab ([mrjSections]). */
internal fun ToolRow.unsupported(): Boolean = !supported && !installed && !partial && progress == null

internal fun VideoRow.unsupported(): Boolean = supported == false && !complete && installedBytes == 0L && progress == null

/** ⭐ No published build loads on this chip and none is here. */
internal fun UpscalerRow.unsupported(): Boolean = !installed && build == null

/** ⭐ One of Mr.J's that is not for this phone, by chip or by RAM, with nothing of it here or coming: its section, and Download asks first. */
internal fun com.abrah.nightmare.HarnessViewModel.MrjRow.unsupported(): Boolean =
    (entry.fit == com.abrah.nightmare.MrjCatalog.Fit.NO || entry.fit == com.abrah.nightmare.MrjCatalog.Fit.UNLIKELY) &&
        !installed && !partial && !resumes && progress == null

/** ⭐ What the list shows, in its three sections. */
data class ModelSections(
    val installed: List<ModelRow>,
    val available: List<ModelRow>,
    val unsupported: List<ModelRow>,
) {
    val isEmpty get() = installed.isEmpty() && available.isEmpty() && unsupported.isEmpty()
}

/** ⭐ A row this phone cannot run at all: no build for its chip (or its RAM). */
fun ModelRow.unsupported(): Boolean = !installed && !spec.isCustom && build == null

fun sectionsOf(
    rows: List<ModelRow>,
    kind: ModelKind,
    query: String,
    family: String? = null,
): ModelSections {
    val shown = rows.filter {
        (family == null || it.spec.familyKey() == family) && matchesKind(it.spec, kind) && matchesQuery(it.spec, query)
    }
    return ModelSections(
        // ⚠ The one in use first; otherwise the catalogue's curated order.
        // ⭐ An import that lost a part stays here, where its owner looks for it: down among the downloads it read as gone
        // (Telegram #9489, 2026-12-21).
        installed = shown.filter { it.installed || it.spec.isCustom }.sortedByDescending { it.selected },
        available = shown.filter { !it.installed && !it.spec.isCustom && !it.unsupported() },
        unsupported = shown.filter { it.unsupported() },
    )
}

/** ⭐ The chip generation a build needs, as people name them. */
fun archLabel(arch: Int): String = when {
    arch >= 81 -> "8 Elite Gen 5+"
    arch >= 79 -> "8 Elite+"
    arch >= 75 -> "8 Gen 3+"
    arch >= 73 -> "8 Gen 2+"
    arch >= 69 -> "8 Gen 1+"
    else -> "888+"
}

/**
 * ⭐ What a flow or a model says it needs on an 8s chip that has a floor of its own ([com.abrah.nightmare.Build.noFp16MinArch]).
 * ⚠ Not [archLabel] of that floor: it is v73, the 8 Gen 2's too, which cannot run what the 8s chips do on INT8.
 */
const val S_CHIPS_LABEL = "8s Gen 3+"

/** ⭐ ...and a flow only its 8 Gen 1 route opens ([com.abrah.nightmare.canvas.Recipe.gen1Model]). ⚠ "8 Gen 1+" is for a newer phone to read ([fromGen1]). */
const val GEN1_LABEL = "8 Gen 1"

/** ⭐ ...and a faster file only the 8 Elite is offered ([com.abrah.nightmare.ModelSpec.fasterOf]). ⚠ Not "8 Elite+": no newer chip has run one. */
const val ELITE_LABEL = "8 Elite"

/**
 * ⭐ ...and one the 8 Gen 2 takes and the 8s chips do not (Qwen Image 2.1 Turbo), read on one of those: "8 Gen 2+" counts them in, being the
 * same NPU generation and newer (GitHub #226).
 */
const val V73_FP16_LABEL = "8 Gen 2, 7+ Gen 3, 8 Gen 3+"

/** ⭐ ...and one the 8 Gen 2 takes and no other chip of its generation ([com.abrah.nightmare.Build.gen2Too]). ⚠ Short: every phone reads it, and "8 Gen 2, 8 Gen 3+" squeezed "Not installed" on a 360 dp card. */
const val GEN2_LABEL = "8 Gen 2+"

/** ⭐ ...and Image to 3D on a 7+ Gen 3 or 7 Gen 4, which "8 Gen 2+" would count in ([com.abrah.nightmare.three.Trellis.offeredOn]). */
const val OBJECTS_V73_LABEL = "8 Gen 2, 8s Gen 3+, 8 Gen 3+"

/**
 * ⭐ ...and the built-in SD 1.5 Swap models, read on a v73 chip that gets none of their files: they need 8 MB of the NPU's own memory, which
 * the 8s Gen 4 has and the 8s Gen 3 has not. ⚠ Not the 7+ Gen 3: its memory was never measured (`docs/DEVICES.md`), and without that it gets none.
 */
const val SWAP_V73_LABEL = "8 Gen 2, 8s Gen 4, 8 Gen 3+"

/** ⭐ ...and our SDXL models, whose smallest file needs 4 MB of it, so the 8s Gen 3 has one too. */
const val SDXL_V73_LABEL = "8 Gen 2, 8s Gen 3+, 8 Gen 3+"

/**
 * ⭐ The badge of what every chip from the 8 Gen 1 up runs, read on a newer phone: the 8 Gen 1 by its own route, the rest on the app's
 * engine. MOSS-Image SFT read "8 Gen 2+" on an S25 (Abraham, 2026-12-28). ⚠ Not on another v69 chip (the 7+ Gen 2): it has no such route,
 * and "8 Gen 1+" would count it in.
 */
private fun fromGen1(floor: Int, gen1: Boolean, caps: com.abrah.nightmare.DeviceProbe.Caps): String =
    archLabel(if (gen1 && floor == ModelCatalog.DIT_V73_MIN_ARCH && caps.arch >= floor) 69 else floor)

/** ⭐ A flow's chip badge on this phone. */
internal fun flowChipLabel(r: com.abrah.nightmare.canvas.Recipe, caps: com.abrah.nightmare.DeviceProbe.Caps): String =
    if (caps.arch == 73 && !caps.gen2 && !caps.sChip && r.offeredOn?.invoke(caps) == false) OBJECTS_V73_LABEL else if (r.gen1RunsOn(caps)) GEN1_LABEL else if (r.v73Specs(caps).isNotEmpty()) GEN2_LABEL else if (r.closedOnSChip(caps)) V73_FP16_LABEL else if (r.floorOn(caps) != r.minArch) S_CHIPS_LABEL else fromGen1(r.minArch, r.gen1Model != null, caps)

/**
 * ⭐ A model's: the LOWEST floor of any build ([StatusLine]). ⭐ ...or [GEN1_LABEL] where only its 8 Gen 1 route runs it
 * ([com.abrah.nightmare.HexAnima.wants]), as [flowChipLabel] says: MOSS-Image SFT read "8 Gen 2+" on the 8 Gen 1 that ran it.
 * ⭐ Null where this phone runs it off the NPU: the GPU or CPU pill beside it says how, and the badge would name a chip
 * above the phone's own (the user, 2026-12-24).
 */
internal fun modelChipLabel(spec: ModelSpec, caps: com.abrah.nightmare.DeviceProbe.Caps, oneOfModes: Boolean = false): String? =
    // ⭐ A card that stands for every mode of a model: the chips the model runs on, not Fast's one ([com.abrah.nightmare.MossModes]).
    if (oneOfModes && spec.fasterOf != null) modelChipLabel(ModelCatalog.byId(spec.fasterOf)!!, caps, oneOfModes = true)
    else if (spec.hexOnly) GEN1_LABEL
    else if (spec.fasterOf != null) ELITE_LABEL
    else if (spec.buildFor(caps) != null && !routeOf(spec, caps).startsWith("NPU")) null
    else if (spec.builds.none { caps.supportsArch(it.minArch) } && com.abrah.nightmare.HexAnima.wants(spec, caps)) GEN1_LABEL
    // ⚠ "8s Gen 3+" only when no build opens v73 to every chip: SD 1.5 Swap has one, and its 8s build is not for the 8s Gen 3.
    else if (spec.builds.any { it.noFp16RunsOn(caps) } && spec.builds.none { it.minArch <= ModelCatalog.DIT_V73_MIN_ARCH }) S_CHIPS_LABEL
    else if (spec.closedOnSChip(caps)) V73_FP16_LABEL
    else if (spec.ideogram46ClosedOn(caps)) archLabel(ModelCatalog.DIT_GGML_MIN_ARCH)  // ⚠ "8 Gen 2+" would count this chip in
    // ⚠ Not on another chip of that generation: closed there, and "8 Gen 2+" would count it in (GitHub #226). It reads "8 Gen 3+".
    else if (spec.builds.any { it.gen2Too } && (caps.gen2 || caps.arch != ModelCatalog.DIT_V73_MIN_ARCH)) GEN2_LABEL
    else if (caps.arch == ModelCatalog.DIT_V73_MIN_ARCH && spec.builds.any { it.tier == ModelCatalog.TIER_SWAP_V73 } && spec.builds.none { it.runsOn(caps) })
        (if (spec.builds.any { it.tier == ModelCatalog.TIER_SDXL_4MB }) SDXL_V73_LABEL else SWAP_V73_LABEL)
    // ⭐ A card that stands for every mode: one mode with the route is enough (6 to 8 steps, for MOSS-Image SFT).
    else fromGen1(
        spec.builds.minOfOrNull { it.minArch } ?: spec.minHtpArch,
        (if (oneOfModes) com.abrah.nightmare.MossModes.all(spec) else listOf(spec)).any(com.abrah.nightmare.HexAnima::runsOnGen1), caps,
    )

/**
 * ⭐⭐ The family a family is LISTED as. Anima's two runtimes share one (the user,
 * 2026-10-14), DiT first: testers looking for "Anima" found the QNN page, which takes a zip, while
 * the CivitAI file they had belongs to Anima DiT. Every other family is its own.
 */
fun Family.page(): Family = if (this == Family.ANIMA) Family.ANIMA_DIT else this

/** ⭐ A listed family's name: the merged Anima is just "Anima". */
fun pageLabel(f: Family): String = when (f) {
    Family.ANIMA_DIT -> Family.ANIMA.label
    // ⭐ One MiniMax H3 family in All: the picture model and the video models (the user, 2026-11-20: "show MiniMax H3 video in
    // family filters"). ⚠ Named for both, video first (the user, 2026-12-30: people miss it).
    Family.H3IMAGE -> "MiniMax H3 video, image"
    else -> f.label
}

/**
 * ⭐ Where [spec] renders on THIS phone, for the card's pill (the user, 2026-11-21: a person cannot tell why a model is
 * slow, or that a setting moves it). The same decisions the launch makes: [com.abrah.nightmare.DitGpu.runs] (and
 * [com.abrah.nightmare.DitGpu.failed], which keeps the route on the CPU), [com.abrah.nightmare.BackendProcess.ditOnCpu],
 * a chip with no Snapdragon NPU, the CPU runtimes. Pure on [caps], so a test can ask for any phone.
 */
internal fun routeOf(
    spec: com.abrah.nightmare.ModelSpec,
    caps: com.abrah.nightmare.DeviceProbe.Caps,
    /** ⭐ The Run on pick to judge by ([com.abrah.nightmare.DitRoute]); the stored one unless asked what Auto would do. */
    pick: com.abrah.nightmare.RunOn = com.abrah.nightmare.DitRoute.choice(spec.id),
): String = when {
    // ⭐ An MNN model, SD 1.5's or SDXL's: the GPU or the CPU ([com.abrah.nightmare.MnnRoute]).
    com.abrah.nightmare.MnnRoute.takes(spec) -> if (com.abrah.nightmare.DitRoute.gpu(spec, caps, pick)) "GPU" else "CPU"
    com.abrah.nightmare.GpuSteps.wants(spec, caps) -> "GPU"
    // ⭐ An older Snapdragon with the files for both ways ([com.abrah.nightmare.GpuSteps.draws]).
    pick == com.abrah.nightmare.RunOn.AUTO && com.abrah.nightmare.GpuSteps.draws(spec, caps) -> "GPU"
    spec.runtime == com.abrah.nightmare.Runtime.CPU -> "CPU"
    !spec.isDit -> if (caps.qualcomm) "NPU" else "CPU"
    // ⭐ A CPU pick ([com.abrah.nightmare.DitRoute.cpu]), then the GPU (Auto's rule or a GPU pick).
    com.abrah.nightmare.DitRoute.cpu(spec, caps, pick) -> "CPU"
    // ⭐ GitHub #104: Anima and MOSS-Image SFT on an 8 Gen 1 through HexAnima's kernels, while the switch is on.
    com.abrah.nightmare.DitRoute.hexAnima(spec, caps, pick) -> "NPU"
    com.abrah.nightmare.DitRoute.gpu(spec, caps, pick) -> if (com.abrah.nightmare.DitGpu.onCpu(caps)) "CPU" else "GPU"
    !caps.qualcomm || com.abrah.nightmare.BackendProcess.ditOnCpu(caps) -> "CPU"
    // ⭐ INT8 said wherever the route is (the card's pill, the Run on popup's Auto, the run bar's card): Auto's since 2026-12-19.
    // ⚠ …and on the 8s chips, whose NPU has no other way ([com.abrah.nightmare.ModelSpec.i8HmxOn]): the live log's name for it.
    com.abrah.nightmare.DitRoute.int8(spec, caps, pick) || spec.i8HmxOn(caps) -> "NPU INT8"
    else -> "NPU"
}

/** ⭐ The H3 video models: listed as MiniMax H3 with H3 Image, not as Wan ([pageLabel]). */
internal fun isH3Video(spec: com.abrah.nightmare.ModelSpec): Boolean = spec.backendType == com.abrah.nightmare.ModelCatalog.H3

/** ⭐ The key a model is listed by in the Family list, a video model's too. */
internal fun ModelSpec.familyKey(): String = (if (isH3Video(this)) Family.H3IMAGE else family.page()).name

/** ⭐ The headings of the Family list. */
internal enum class FamilyGroup(val label: Int) {
    CLASSIC(R.string.mb_group_classic), DIT(R.string.mb_group_dit), VIDEO(R.string.video), MUSIC(R.string.mb_kind_music), OBJECTS(R.string.mb_kind_objects)
}

/** ⭐ One family of a chip and how many models of it the chip holds. [family] is null for Neodragon and the music models: nothing launches those as one. */
internal data class FamilyCount(val key: String, val label: String, val group: FamilyGroup, val count: Int, val family: Family? = null)

internal const val NEODRAGON = "neodragon"

/** ⭐ The Family key of the 3D models ([com.abrah.nightmare.three.Trellis]). */
internal const val TRELLIS = "trellis"

/**
 * ⭐⭐ What the Family list of [kind] holds: the families with a model under THAT chip (the user, 2026-12-31: "u are offering family filter
 * in the wrong cards like inpaint"). All has the video and music families too, its list has their cards. [music]: each music model's family.
 */
internal fun familyCounts(
    kind: ModelKind, rows: List<ModelRow>, wans: List<ModelRow>, neodragon: Boolean, music: List<com.abrah.nightmare.music.MusicFamily>,
    objects: Boolean = false,
): List<FamilyCount> {
    val all = kind == ModelKind.ALL
    val pictures = rows.filter { matchesKind(it.spec, kind) }.groupingBy { it.spec.familyKey() }.eachCount()
    val films = (if (all || kind == ModelKind.VIDEO) wans else emptyList()).groupingBy { it.spec.familyKey() }.eachCount()
    return buildList {
        // ⚠ MiniMax H3 last: the last of the picture families, and after Wan among the video ones.
        for (f in Family.entries - Family.H3IMAGE + Family.H3IMAGE) {
            val p = pictures[f.name] ?: 0
            val v = films[f.name] ?: 0
            if (p + v == 0) continue
            val name = when {
                f == Family.WAN -> "Wan"
                f == Family.H3IMAGE && p == 0 -> "MiniMax H3"
                f == Family.H3IMAGE && v == 0 -> f.label
                else -> pageLabel(f)
            }
            add(FamilyCount(f.name, name, if (p == 0) FamilyGroup.VIDEO else if (f.dit) FamilyGroup.DIT else FamilyGroup.CLASSIC, p + v, f))
        }
        if (neodragon && (all || kind == ModelKind.VIDEO)) add(FamilyCount(NEODRAGON, "Neodragon", FamilyGroup.VIDEO, 1))
        if (all || kind == ModelKind.MUSIC) for (m in com.abrah.nightmare.music.MusicFamily.entries) {
            val n = music.count { it == m }
            if (n > 0) add(FamilyCount(m.name, m.label, FamilyGroup.MUSIC, n))
        }
        if (objects && (all || kind == ModelKind.OBJECTS)) add(FamilyCount(TRELLIS, com.abrah.nightmare.three.Trellis.LABEL, FamilyGroup.OBJECTS, 1))
    }.sortedBy { it.group }
}

/** ⭐ One row of a chip's list ([FilterMenu]); [key] is null on the first, All. */
internal class FilterRow(
    val key: String?, val count: Int, val dot: (@Composable () -> Color)? = null, val heading: Int? = null, val label: @Composable () -> String,
)

/** ⭐ All, then [families]; headings only in the chips of picture models, as the list always had them. */
internal fun familyRows(families: List<FamilyCount>, headings: Boolean): List<FilterRow> =
    listOf(FilterRow(null, families.sumOf { it.count }) { stringResource(R.string.mb_all_families) }) + families.map { f ->
        FilterRow(
            f.key, f.count, heading = f.group.label.takeIf { headings },
            dot = {
                if (f.group == FamilyGroup.MUSIC || f.group == FamilyGroup.OBJECTS) MaterialTheme.colorScheme.tertiary else f.family?.let { familyColor(it) } ?: VideoColor
            },
        ) { f.label }
    }

/** ⚠ With All and one more there is nothing to choose: no list. */
internal fun offersChoice(rows: List<FilterRow>): Boolean = rows.size > 2

/** ⭐ The choice in force: [chosen] while the chip still has it, else All (its last model may just have been deleted, audit A13-9). */
internal fun pickedOf(rows: List<FilterRow>, chosen: String?): String? = chosen?.takeIf { c -> offersChoice(rows) && rows.any { it.key == c } }

internal fun gb2(bytes: Long): String =
    String.format(java.util.Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024 * 1024))

// ---------------------------------------------------------------------------
// Composables
// ---------------------------------------------------------------------------

@Composable
internal fun kindLabel(k: ModelKind): String = stringResource(
    when (k) {
        ModelKind.ALL -> R.string.mb_kind_all
        ModelKind.GENERATE -> R.string.mb_kind_generate
        ModelKind.EDIT -> R.string.mb_kind_edit
        ModelKind.INPAINT -> R.string.mb_kind_inpaint
        ModelKind.VIDEO -> R.string.video
        ModelKind.UPSCALE -> R.string.upscalers
        ModelKind.FACES -> R.string.mb_kind_faces
        ModelKind.MUSIC -> R.string.mb_kind_music
        ModelKind.OBJECTS -> R.string.mb_kind_objects
        ModelKind.MRJ -> R.string.mb_kind_mrj
        ModelKind.TOOLS -> R.string.tools
    },
)

/** ⭐ A pill: filled violet when on, a quiet outline when off — the concept's chips. */
@Composable
internal fun Pill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // ⭐ The selectable Surface, so TalkBack says which pill is on, not only the fill (review accessibility-and-small-screens-3).
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
        )
    }
}

@Composable
internal fun <T> PillRow(items: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    // ⭐ The chosen one is in sight when the row opens and when it is chosen, as in [SwipeTabs]: at once the first time, then with a move.
    val scroll = rememberScrollState()
    var chosenAt by remember { mutableStateOf<IntRange?>(null) }
    var opened by remember { mutableStateOf(false) }
    val peek = with(LocalDensity.current) { (8.dp + 24.dp).roundToPx() }
    androidx.compose.runtime.LaunchedEffect(chosenAt, scroll.viewportSize) {
        val at = chosenAt ?: return@LaunchedEffect
        val to = when {
            at.first < scroll.value -> at.first
            // 24 of the next one stay in sight, so it shows that more follow; the end of the row stops the last one.
            at.last + peek > scroll.value + scroll.viewportSize -> (at.last + peek - scroll.viewportSize).coerceAtMost(scroll.maxValue)
            else -> scroll.value
        }
        if (!opened) scroll.scrollTo(to) else if (to != scroll.value) scroll.animateScrollTo(to)
        opened = true
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (k in items) Pill(
            label(k), k == selected,
            if (k != selected) Modifier else Modifier.onGloballyPositioned { val x = it.positionInParent().x.toInt(); chosenAt = x..x + it.size.width },
        ) { onSelect(k) }
    }
}

@Composable
internal fun SearchBox(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** ⭐ The placeholder. */
    hint: String,
    /** ⭐ Enter — the LoRA browser searches at once instead of waiting out its debounce. */
    onSubmit: (() -> Unit)? = null,
) {
    StudioTextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        // ⭐ ✕ clears the search in one tap, only while there is text (the user, 2026-10-22). ⚠ Here, so the Models
        // browser and the LoRA browser both get it: they share this one box.
        trailingIcon = if (query.isEmpty()) null else {
            { HintIconButton(onClick = { onQuery("") }, hint = stringResource(R.string.search_clear)) { Icon(Icons.Filled.Close, contentDescription = null) } }
        },
        // ⚠ Only with [onSubmit]: the Models browser's keyboard stays as it was.
        keyboardOptions = if (onSubmit == null) androidx.compose.foundation.text.KeyboardOptions.Default
        else androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSubmit?.invoke() }),
        placeholder = {
            Text(
                hint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

/** ⭐ A coloured family badge — [familyColor] at low alpha behind its own colour. */
@Composable
internal fun Badge(text: String, color: Color? = null) {
    val c = color ?: MaterialTheme.colorScheme.onSurfaceVariant
    val scheme = MaterialTheme.colorScheme
    val onTint = if (color != null && (LocalMaterial3.current || scheme.surface.luminance() > 0.5f)) remember(color, scheme) { scheme.readableOnTint(color) } else c
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = onTint,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (color != null) c.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * ⭐⭐ The top of every chip's page, in Models and in Flows: the search, then the list, 8 between them ([androidx.compose.foundation.lazy.LazyColumn]'s
 * own spacing), on one line where the window is short ([oneLine]). The chips stand above it and stay. [beside]: a button right of the
 * list and as high, or beside the search when there is no list.
 */
internal fun androidx.compose.foundation.lazy.LazyListScope.browserTop(
    oneLine: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    hint: Int,
    /** "Family: %1$s" or "Category: %1$s". */
    title: Int = R.string.mb_family,
    rows: List<FilterRow> = emptyList(),
    picked: String? = null,
    onPick: (String?) -> Unit = {},
    beside: (@Composable (Modifier) -> Unit)? = null,
) {
    val search: @Composable (Modifier) -> Unit = { SearchBox(query, onQuery, it, hint = stringResource(hint)) }
    val list: @Composable (Modifier) -> Unit = { m ->
        if (beside == null) FilterMenu(title, rows, picked, m, onPick)
        // ⚠ Measured by hand: an icon button asks for 40dp of its own, and it is to be exactly as high as the list button, whatever the text size.
        // Not by intrinsics: those give the button Material's 40dp, and it is drawn at 36.
        else androidx.compose.ui.layout.Layout({ FilterMenu(title, rows, picked, Modifier, onPick); beside(Modifier) }, m) { (menu, button), space ->
            val gap = 8.dp.roundToPx()
            val wide = 36.dp.roundToPx()
            val l = menu.measure(androidx.compose.ui.unit.Constraints.fixedWidth(space.maxWidth - wide - gap))
            val b = button.measure(androidx.compose.ui.unit.Constraints.fixed(wide, l.height))
            layout(space.maxWidth, l.height) { l.placeRelative(0, 0); b.placeRelative(space.maxWidth - wide, 0) }
        }
    }
    val choice = offersChoice(rows)
    // ⚠ The search is ONE item whether or not there is a list: Mr.J's list arrives while someone may be typing, and a field built anew loses the keyboard.
    item(key = "browser_search") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            search(Modifier.weight(1.4f))
            if (!choice) beside?.invoke(Modifier.size(40.dp)) else if (oneLine) list(Modifier.weight(1f))
        }
    }
    if (choice && !oneLine) item(key = "browser_list") { list(Modifier.fillMaxWidth()) }
}

/**
 * ⭐ "Family: All families ▾": a plain list (the user turned down a filter sheet, 2026-10-05). Picking one filters the page in place.
 * ⚠ As wide as the [SearchBox] above it, and the list as wide as the button: wrapped to its text it read as cramped on the phone (1.6.082).
 */
@Composable
internal fun FilterMenu(title: Int, rows: List<FilterRow>, picked: String?, modifier: Modifier = Modifier, onPick: (String?) -> Unit) {
    BrowserMenu(stringResource(title, rows.firstOrNull { it.key == picked }?.label?.invoke().orEmpty()), modifier) { close ->
        rows.forEachIndexed { i, r ->
            if (r.heading != null && r.heading != rows.getOrNull(i - 1)?.heading) Text(
                stringResource(r.heading),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            DropdownMenuItem(
                modifier = Modifier.semantics { selected = r.key == picked },
                // ⭐ The button's own 16, so the rows, the dots and the headings start under its first letter.
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (r.dot != null) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(r.dot.invoke()))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            r.label(), modifier = Modifier.weight(1f),
                            color = if (r.key == picked) MaterialTheme.studio.accentText else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(r.count.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                },
                onClick = { close(); onPick(r.key) },
            )
        }
    }
}

@Composable
internal fun toolKindLabel(k: ToolKind): String = stringResource(
    when (k) {
        ToolKind.ALL -> R.string.mb_all_tools
        ToolKind.CONTROLNET -> R.string.cn_label
        ToolKind.REFERENCE -> R.string.mb_tools_reference
        ToolKind.POSE_DEPTH -> R.string.mb_tools_pose
        ToolKind.MASK -> R.string.mb_tools_mask
        ToolKind.PROMPT -> R.string.mb_tools_prompt
        ToolKind.POST -> R.string.post_processing
    },
)

/** ⭐ The button and the list behind it, for [FilterMenu]. [rows] is handed what closes the list. */
@Composable
private fun BrowserMenu(label: String, modifier: Modifier = Modifier, rows: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var widthPx by remember { mutableStateOf(0) }
    Box(modifier.fillMaxWidth()) {
        StudioOutlinedButton(
            onClick = { open = true },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().onSizeChanged { widthPx = it.width },
        ) {
            Text(
                label,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            // ⭐ Its button's edge: the list has the colour of the cards it opens over, and its end ran into one.
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.studio.controlBorder),
            // ⚠⚠ A height cap, so the menu's own scroll takes over (GitHub #103, an S25 Ultra on 1.6.290): 22 families
            // and two headings outgrew the screen, and the popup sized itself to the whole edge-to-edge window, so it
            // ran under the status bar and off the bottom with nothing to scroll. 60 % of the screen always fits.
            modifier = Modifier
                .width(with(LocalDensity.current) { widthPx.toDp() })
                .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.6f).dp),
        ) {
            rows { open = false }
        }
    }
}

@Composable
internal fun SectionHeader(
    text: String,
    collapsed: Boolean? = null,
    /** ⭐ What the section has of its own, right of its name (the installed models' sort). */
    trailing: (@Composable () -> Unit)? = null,
    /** ⚠ LAST: callers pass it as the block after the brackets. With [trailing] last, that block was DRAWN: it ran on every frame. */
    onToggle: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier)
            .padding(top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // ⚠ The colour SET: this sits in a LazyColumn with no Surface above it,
        // where the inherited content colour is black on the dark ground.
        // ⭐ The sort stands at the right, and a long name takes a second line beside it ("Installed tools (2) · 366 MB"; Abraham, 2027-01-02).
        // ⚠ Under the name only where a WORD of it has no room: a Russian "Installed" on a 320dp phone with large text broke letter by letter.
        androidx.compose.ui.layout.Layout(
            content = {
                Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                if (trailing != null) Box { trailing() }
            },
            modifier = Modifier.weight(1f),
        ) { parts, c ->
            val loose = c.copy(minWidth = 0, minHeight = 0)
            val sort = parts.getOrNull(1)?.measure(loose)
            val room = c.maxWidth - (sort?.let { it.width + 8.dp.roundToPx() } ?: 0)
            val beside = sort == null || parts[0].minIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) <= room
            val name = parts[0].measure(if (beside) loose.copy(maxWidth = room.coerceAtLeast(0)) else loose)
            val height = if (beside) maxOf(name.height, sort?.height ?: 0) else name.height + sort!!.height
            layout(c.maxWidth, height) {
                name.placeRelative(0, if (beside) (height - name.height) / 2 else 0)
                sort?.placeRelative(if (beside) c.maxWidth - sort.width else 0, if (beside) (height - sort.height) / 2 else name.height)
            }
        }
        if (collapsed != null) {
            Icon(
                if (collapsed) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * ⭐⭐⭐ The concept's model card: name and ⋮ on top, badges, then
 * "8 Elite+ · ● Installed · 3.62 GB", and the one action on the right.
 *
 * ⚠⚠ **The model IN USE keeps a live Use button** (the user, 2026-10-05: *"dont
 * grey out the in use model completely. i cant switch to a different flow of
 * same model"*). Use means "open a flow with this", which is still a choice when
 * it is already selected; "In use" moved to a badge and the status dot.
 * ⚠ Delete lives in ⋮. On the model in use it stops the backend first and selects another
 * ([com.abrah.nightmare.ModelInstaller.delete], GitHub #56).
 */
/** ⭐ Over a card's name where a ⋮ stands beside it: the name's own 8 in the ⋮'s 40 dp line bring the rest, so names start at one height with or without a ⋮. */
private val CARD_TOP_MENU = 4.dp

/**
 * ⭐ Whether a Use button is live, provided by `MainActivity` from [com.abrah.nightmare.HarnessViewModel.canUse].
 * ⚠ Not `busy`: that includes a download, and a run goes ahead beside a download since GitHub #68, so Use must too
 * (the user, 2026-10-27: "I cant click Use btn for a model during download"). Null (a golden) follows `busy`.
 */
val LocalUseEnabled = androidx.compose.runtime.compositionLocalOf<Boolean?> { null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCardV2(
    row: ModelRow,
    busy: Boolean,
    onInstall: (ModelSpec) -> Unit,
    onCancel: () -> Unit,
    onDelete: (ModelSpec) -> Unit,
    onUse: (ModelSpec) -> Unit,
    /** ⭐ Rename an imported model (its shown name only), from ⋮. */
    onRename: (ModelSpec) -> Unit = {},
    onTestNpu: (ModelSpec) -> Unit = {},
    /** ⭐ A MOSS import's 8-step speed-up on or off, from ⋮ ([com.abrah.nightmare.CustomModels.MOSS_NO_SPEED_MARK]). */
    onToggleSpeed: (ModelSpec) -> Unit = {},
    /** ⭐ Run on (Auto / NPU / GPU / CPU), from ⋮ ([RunOnDialog]). */
    onRunOn: (ModelSpec) -> Unit = {},
    /** ⭐ Why it is recommended ([WhyRow]); null everywhere but in the Recommended section. */
    why: String? = null,
) {
    val spec = row.spec
    val dim = row.unsupported()
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (row.selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
        ),
        border = if (row.selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) else null,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = CARD_TOP_MENU, bottom = if (why == null) 12.dp else 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.name ?: spec.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 8.dp).padding(vertical = 8.dp),
                )
                ModelMenu(row, busy, onInstall, onDelete, onRename, onTestNpu, onToggleSpeed, onRunOn)
            }
            FlowRow(
                Modifier.padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Badge(spec.family.label, familyColor(spec.family))
                Badge("${spec.native.width}×${spec.native.height}")
                // ⭐ NPU, GPU or CPU on this phone ([routeOf]).
                // ⚠ Not where it cannot run: "NPU INT8" stood on a card under "Not for this phone" (GitHub #226).
                if (!row.unsupported()) Badge(routeOf(spec, com.abrah.nightmare.DeviceProbe.caps()))
                if (spec.isInpaintModel()) Badge(stringResource(R.string.mb_kind_inpaint), MaterialTheme.colorScheme.primary)
                // ⭐ What a Swap conversion takes per render ([ModelFeatures]) — what its node offers.
                if (spec.family == Family.SD15_SWAP || spec.family == Family.SDXL_SWAP) {
                    if (ModelFeatures.LORA in spec.featureSet) Badge("LoRA")
                    if (ModelFeatures.CONTROLNET in spec.featureSet) Badge(stringResource(R.string.cn_label))
                    if (ModelFeatures.IP_ADAPTER in spec.featureSet) Badge(stringResource(R.string.ip_label))
                }
                if (spec.isCustom && !row.fromLocalDream) Badge(stringResource(R.string.mb_sub_imported))
                // ⭐ An import running a built-in's speed-up LoRA ([com.abrah.nightmare.CustomModels.mossSpeedOn]), and the steps that one is made for.
                if (spec.isCustom && spec.ownLora != null) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val steps = remember(spec) { com.abrah.nightmare.CustomModels.mossSpeedSteps(spec.dir(context)) }
                    Badge(stringResource(if (steps == 4) R.string.mode_4_short else R.string.mb_badge_8steps), MaterialTheme.colorScheme.primary)
                }
                // ⭐ Converted by a community member, hosted on their page ([ModelCatalog.communityModels]).
                if (spec.community) Badge(stringResource(R.string.mb_sub_community), MaterialTheme.colorScheme.tertiary)
                // ⭐ MiniMax-H3-Image's licence asks for its name on the product, as H3's video card shows H3's.
                if (spec.family == com.abrah.nightmare.Family.H3IMAGE) Badge(stringResource(R.string.mb_powered_h3img))
                if (row.fromLocalDream) Badge(stringResource(R.string.mb_local_dream), MaterialTheme.colorScheme.tertiary)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusLine(row, Modifier.weight(1f).padding(end = 8.dp))
                ModelAction(row, busy, onInstall, onCancel, onUse)
            }
            // ⭐ MOSS-Image SFT's newer weights, the only picture model with one ([ModelRow.updateBytes]).
            if (row.updateBytes > 0 && row.installed && row.progress == null) UpdateRow(
                if (com.abrah.nightmare.GpuSteps.beside(spec)) stringResource(R.string.gpu_part_offer, addonSize(row.updateBytes), addonSize(com.abrah.nightmare.GpuSteps.BESIDE_BYTES))
                else stringResource(R.string.moss_update_note, addonSize(row.updateBytes)),
                row.queued, enabled = !busy || row.queueable,
                label = if (com.abrah.nightmare.GpuSteps.beside(spec)) R.string.download else R.string.update,
            ) { onInstall(row.updateSpec ?: spec) }
            row.progress?.let { p ->
                if (p.total > 0) {
                    StudioLinearProgress({ p.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
                } else {
                    StudioLinearProgress(null, Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
                }
                val phase = com.abrah.nightmare.phaseText(androidx.compose.ui.platform.LocalContext.current, p.phase)
                Text(
                    if (p.total > 0) sizeOfTotal(p.done, p.total, gb = true) + " · " + phase else phase,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            why?.let { WhyRow(it) }
        }
    }
}

/** ⭐ "Why is this recommended?" at the foot of a card in the Recommended section: closed until tapped. */
@Composable
private fun WhyRow(text: String) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(end = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.rec_why),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.studio.accentText,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (open) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) Text(
            text, Modifier.padding(bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** ⭐ What [WhyRow] says: what it is best at, then this chip's own build, its time where we measured one, and the download. */
@Composable
internal fun whyText(pick: com.abrah.nightmare.Recommended.Pick, row: ModelRow, caps: com.abrah.nightmare.DeviceProbe.Caps): String {
    val size = gb2(row.fetchBytes.takeIf { it > 0 } ?: row.build?.bytes ?: 0L).replace(' ', '\u00A0') // never "9.36" on one line and "GB" on the next
    val time = com.abrah.nightmare.Recommended.timeOf(pick.spec, caps)
    return stringResource(com.abrah.nightmare.Recommended.whatOf(pick, caps)) + " " + when {
        time == null -> stringResource(R.string.rec_chip, size)
        time.clip -> stringResource(R.string.rec_chip_clip, time.seconds, time.size, size)
        else -> stringResource(R.string.rec_chip_time, time.seconds, time.size, size)
    }
}

/**
 * ⭐ The Recommended section's rows: each pick still to be downloaded. ⚠ An installed one stays in Installed only, one on
 * its way in Downloading, so with everything installed there is no section.
 */
internal fun recommendedRows(
    picks: List<com.abrah.nightmare.Recommended.Pick>,
    rows: List<ModelRow>,
): List<Pair<com.abrah.nightmare.Recommended.Pick, ModelRow>> = picks.mapNotNull { p ->
    rows.firstOrNull { it.spec.id == p.spec.id && !it.installed && it.progress == null && it.build != null }?.let { p to it }
}

/**
 * ⭐ Wan 2.2 on the 8 Gen 1 ([com.abrah.nightmare.HexAnima]): what it makes there and the copy it adds.
 * ⭐ On the v73 chips: why it is blocked ([com.abrah.nightmare.ModelSpec.int8VideoBlocked]); null elsewhere.
 * ⚠ Both cards call it: a video model is drawn by [AddonCard], never by [StatusLine], and 1.6.471 had it in the wrong one.
 */
@Composable
internal fun int8VideoNote(spec: ModelSpec): String? =
    int8VideoLine(spec, com.abrah.nightmare.DeviceProbe.caps())?.let { stringResource(it.res, *it.args.toTypedArray()) }

/** ⚠ Pure: [int8VideoNote] as its string and what fills it, on any phone. */
internal fun int8VideoLine(spec: ModelSpec, caps: com.abrah.nightmare.DeviceProbe.Caps): Refusal? {
    val chip = com.abrah.nightmare.DeviceProbe.chipName(caps.soc)
    if (com.abrah.nightmare.HexAnima.wantsWan(spec) && com.abrah.nightmare.HexAnima.wants(spec, caps)) return Refusal(
        R.string.wan_gen1_note, listOf(chip, com.abrah.nightmare.npu.WanVideoNode.turboHere(caps).maxSeconds.toString()),
    )
    // ⭐ GitHub #219: no 8-bit route for this model, and this phone's fp16 failed its self-test ([com.abrah.nightmare.ModelSpec.videoFp16Blocked]).
    if (spec.videoFp16Blocked(caps)) return Refusal(R.string.video_fp16_blocked, listOf(spec.label))
    if (spec.int8VideoBlocked(caps)) return Refusal(R.string.wan_int8_blocked, listOf(chip))
    return null
}

/**
 * ⚠ Pure: what a card says of [row] on this phone, or null. ⭐ GitHub #226 (2026-12-26): an 8s Gen 3 read "Runs on the NPU's matrix unit in its
 * 8-bit mode on the 8s Gen 3" under "Not for this phone". A model without a build here gets the reason it has none, and no line of how it runs.
 */
internal fun cardLine(row: ModelRow, caps: com.abrah.nightmare.DeviceProbe.Caps): Refusal? {
    val spec = row.spec
    val here = !row.unsupported()
    val chip = com.abrah.nightmare.DeviceProbe.chipName(caps.soc)
    return when {
        here && spec.int8VideoOn(caps) -> int8VideoLine(spec, caps)
        // ⭐ Qwen Image 2.1 Turbo (GitHub #226) and Ideogram 4.6 on the 8s chips, installed or not where its 8-bit unit is off or failed.
        (spec.qwenOnSChip(caps) || spec.ideogram46OnSChip(caps)) && spec.int8Blocked(caps) -> Refusal(R.string.int8_blocked, listOf(spec.label))
        here && (spec.qwenOnSChip(caps) || spec.ideogram46OnSChip(caps)) -> null
        // ⭐ Anima on the GPU of any phone without a Snapdragon, downloaded or not. ⚠ A phone that names no chip says its hardware's name, as Info does.
        here && com.abrah.nightmare.GpuSteps.wants(spec, caps) -> Refusal(R.string.experimental_on, listOf(chip.ifEmpty { caps.name }))
        // ⭐ On an older Snapdragon beside the processor's files, so before the download: what both take.
        here && com.abrah.nightmare.GpuSteps.draws(spec, caps) ->
            if (row.installed) Refusal(R.string.experimental_on, listOf(chip)) else Refusal(R.string.gpu_part_card, listOf(chip, addonSize(row.build?.bytes ?: 0L)))
        // ⭐ SD 1.5 with no NPU.
        here && caps.noNpu && (spec.backendType == com.abrah.nightmare.ModelCatalog.SD15_CPU || spec.anyPhone && com.abrah.nightmare.DitGpu.offSnapdragon(caps)) && chip.isNotEmpty() -> Refusal(R.string.experimental_on, listOf(chip))
        // ⭐ Krea 2 and Fibo 2.0 alone say it on the 8 Gen 2; MOSS, Qwen Image 2.1 Turbo, Ideogram 4.6 and Wan say nothing of the kind (the owner, 2027-01-01).
        here && spec.v73ExperimentalOn(caps) ->
            Refusal(R.string.experimental_on, listOf(chip)).takeIf { spec.family == Family.KREA2 || spec.family == Family.KREA2_EDIT || spec.family == Family.FIBO2 }
        // ⚠ Not before the NPU has been measured: a 7 Gen 4 reads as the v68 floor until then, and the line for phones below v73 is not true of it.
        here && row.noHmx && caps.known -> Refusal(
            // ⭐ The 8 Gen 1: HVX only by design (`dit/034`), with no ⋮ Test the NPU to offer.
            if (caps.arch < ModelCatalog.DIT_V73_MIN_ARCH) R.string.dit_hvx_only
            // ⭐ 1.6.394 (`dit/115`): the 8-bit matrix unit, until this phone's int8 self-test fails.
            else if (spec.i8HmxOn(caps)) R.string.dit_i8_hmx
            else R.string.dit_no_hmx,
            listOf(chip),
        )
        // ⭐ A DiT model on v85: its engine is not built for that NPU yet ([com.abrah.nightmare.ModelSpec.noEngineFor]).
        spec.noEngineFor(caps) -> Refusal(R.string.dit_no_engine_arch, listOf(caps.arch))
        // ⭐ Its processor's cores, not its NPU ([com.abrah.nightmare.DitEngine.startsHere]): no test there gave noise, none can run.
        spec.coresTooOld -> Refusal(R.string.cannot_run_it)
        // ⭐ Installed or not ([com.abrah.nightmare.ModelSpec.chipBlocked]).
        spec.chipBlocked(caps) -> Refusal(R.string.dit_chip_blocked, listOf(chip))
        row.ramTight -> Refusal(R.string.ram_tight)
        spec.isCustom && row.missing.isNotEmpty() -> Refusal(R.string.incomplete_missing, listOf(row.missing.joinToString()))
        here -> null
        row.needsRam > 0 -> Refusal(R.string.needs_ram_gb, listOf(com.abrah.nightmare.Prefs.ramClassGb(row.needsRam)))
        com.abrah.nightmare.GpuSteps.refused(spec, caps) -> Refusal(com.abrah.nightmare.GpuSteps.whyNot())
        // ⭐ The chip itself is the reason, whatever the badge above says. ⚠ Unnamed, it keeps the short line.
        !caps.qualcomm && chip.isNotEmpty() -> Refusal(R.string.models_no_snapdragon, listOf(spec.label, chip))
        // ⭐ By name where the app has one: "8 Gen 3+" above it leaves the owner of an 8s Gen 3 guessing.
        chip != caps.soc -> Refusal(R.string.not_on_chip, listOf(chip))
        else -> Refusal(R.string.cannot_run_it)
    }
}

@Composable
private fun StatusLine(row: ModelRow, modifier: Modifier) {
    val spec = row.spec
    // ⭐ Which phones can run it — the LOWEST floor of any build, never this phone's build: an S25
    // takes Klein 4B's FP8 (v79) and the card read "8 Elite+" for a model the 8 Gen 3 runs too
    // (the user, 2026-10-10); SD 1.5 read "8 Gen 2+" for models whose `_min` build runs from the 888.
    // ⭐ ...except on an 8s chip that has a floor of its own ([com.abrah.nightmare.Build.noFp16MinArch]).
    val chip = modelChipLabel(spec, com.abrah.nightmare.DeviceProbe.caps(), oneOfModes = row.name != null)
    val (dot, word) = when {
        row.selected && row.installed -> MaterialTheme.colorScheme.primary to stringResource(R.string.mb_status_in_use)
        row.installed -> Color(0xFF34C38F) to stringResource(R.string.mb_status_installed)
        // ⚠ Not while it is arriving, as on the add-on cards: a download under way is not "Incomplete".
        (spec.isCustom || row.partial) && row.progress == null -> MaterialTheme.colorScheme.error to stringResource(R.string.mb_status_incomplete)
        else -> MaterialTheme.colorScheme.onSurfaceVariant to stringResource(R.string.mb_status_not_installed)
    }
    val size = row.shownBytes()?.let(::gb2)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!spec.isCustom && chip != null) {
                Text(chip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
            }
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(5.dp))
            Text(
                listOfNotNull(word, size).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // ⚠ The facts the old card said in words, kept where they matter.
        val line = cardLine(row, com.abrah.nightmare.DeviceProbe.caps())
        val full = line?.let { stringResource(it.res, *it.args.toTypedArray()).trim().removePrefix("·").trim() }
        val short = when (line?.res) {
            R.string.dit_i8_hmx -> R.string.dit_i8_hmx_short
            R.string.dit_no_hmx -> R.string.dit_no_hmx_short
            else -> null
        }?.let { stringResource(it, *line!!.args.toTypedArray()) }
        val note = if (spec.id == com.abrah.nightmare.HexAnima.MOSS_Q8_ID) stringResource(R.string.moss_q8_note) else short ?: full
        note?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (it == short && full != null) InfoBubble(spec.label, full)
            }
        }
        // ⭐ What Download accepts, before it, as on the add-on cards ([downloadTerms]).
        downloadTerms(spec)?.takeIf { !row.installed && row.build != null }?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** [AddonCard]'s. */
private val AddonCardShape = RoundedCornerShape(20.dp)

/** ⭐ The sides of every button on a card: 4dp less than elsewhere, so "8 Gen 2+ · Not installed · 9.40 GB" stays one line beside Download at 384dp. */
internal val CardButton = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)

@Composable
private fun ModelAction(
    row: ModelRow,
    busy: Boolean,
    onInstall: (ModelSpec) -> Unit,
    onCancel: () -> Unit,
    onUse: (ModelSpec) -> Unit,
) {
    when {
        row.progress != null -> StudioOutlinedButton(onClick = onCancel, contentPadding = CardButton) { Text(stringResource(R.string.cancel)) }
        row.installed -> StudioButton(onClick = { onUse(row.spec) }, enabled = LocalUseEnabled.current ?: !busy, contentPadding = CardButton) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.use))
        }
        row.spec.isCustom && row.repairable -> StudioOutlinedButton(onClick = { onInstall(row.spec) }, enabled = !busy, contentPadding = CardButton) {
            Text(stringResource(R.string.repair))
        }
        row.spec.isCustom -> {}
        row.build == null -> {}
        row.queued -> QueuedButton { onInstall(row.spec) }
        else -> StudioOutlinedButton(onClick = { onInstall(row.spec) }, enabled = !busy || row.queueable, contentPadding = CardButton) {
            Text(stringResource(if (row.partial) R.string.repair else R.string.download))
        }
    }
}

/** ⭐ A model waiting behind the download in flight: says so, and a tap takes it out of the queue. */
@Composable
private fun QueuedButton(onClick: () -> Unit) {
    StudioOutlinedButton(onClick = onClick, contentPadding = CardButton) {
        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.download_queued))
    }
}

/** ⭐ ⋮ — Delete (on the model in use too: it is released first) and Repair. */
@Composable
private fun ModelMenu(
    row: ModelRow,
    busy: Boolean,
    onInstall: (ModelSpec) -> Unit,
    onDelete: (ModelSpec) -> Unit,
    onRename: (ModelSpec) -> Unit,
    onTestNpu: (ModelSpec) -> Unit,
    onToggleSpeed: (ModelSpec) -> Unit,
    onRunOn: (ModelSpec) -> Unit,
) {
    // ⚠ Never Local Dream's files — it keeps them, and deletes them itself. Shown greyed with why, as on the model
    // in use: with no ⋮ at all, one of them read as an import that cannot be deleted (GitHub #56).
    val canDelete = (row.installed || row.spec.isCustom || row.partial) && row.progress == null
    val canRepair = row.partial && (row.build != null || row.repairable) && row.progress == null
    // ⭐ Our own imports only: a name lives in the model's `config.json`, and Local Dream's are its files.
    // ⚠ Not `spec.home != null`: only Local Dream's models carry one, so that test hid Rename on every import (Saved #7783).
    val canRename = row.canRename
    // ⭐ Diagnose on demand on these chips: no grey error or static ever offers it.
    val canTestNpu = row.npuTest && row.installed && row.progress == null
    // ⭐ A MOSS import whose donor holds the LoRA; its state is whether the spec carries it.
    // ⚠ Its own folder ([ModelSpec.dir]): `spec.home` is Local Dream's only, and hid this on every MOSS import.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val speedHome = row.spec.takeIf { it.isCustom && it.family == Family.MOSS && row.installed }?.dir(ctx)
    val canSpeed = remember(speedHome) { speedHome != null && com.abrah.nightmare.CustomModels.mossSpeedAvailable(speedHome) }
    // ⭐ Run on: every DiT picture model this phone has or could download ([com.abrah.nightmare.DitRoute.offered]).
    val canRunOn = com.abrah.nightmare.DitRoute.offered(row.spec) && (row.installed || row.build != null || row.spec.isCustom) &&
        row.progress == null
    if (!canDelete && !canRepair && !canRename && !canTestNpu && !canSpeed && !canRunOn) {
        Spacer(Modifier.size(40.dp))
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        HintIconButton(onClick = { open = true }, hint = stringResource(R.string.mb_more), modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (canRename) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.flows_rename)) },
                    enabled = !busy,
                    onClick = { open = false; onRename(row.spec) },
                )
            }
            if (canSpeed) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mb_moss_speed)) },
                    trailingIcon = { androidx.compose.material3.Switch(checked = row.spec.ownLora != null, onCheckedChange = null) },
                    enabled = !busy,
                    onClick = { open = false; onToggleSpeed(row.spec) },
                )
            }
            if (canRunOn) RunOnMenuItem(row.spec, enabled = !busy) { open = false; onRunOn(row.spec) }
            if (canTestNpu) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.test_npu)) },
                    enabled = !busy,
                    onClick = { open = false; onTestNpu(row.spec) },
                )
            }
            if (canRepair) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.repair)) },
                    enabled = !busy,
                    onClick = { open = false; onInstall(row.spec) },
                )
            }
            if (canDelete) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (row.fromLocalDream) stringResource(R.string.delete) + ": " + stringResource(R.string.mb_kept_by_local_dream)
                            else stringResource(R.string.delete),
                        )
                    },
                    // ⭐ The model in use too (GitHub #56): the delete lets the backend go first and selects another.
                    enabled = !busy && !row.fromLocalDream,
                    onClick = { open = false; onDelete(row.spec) },
                )
            }
        }
    }
}

/**
 * ⭐ The ⋮ of a card whose files can go: the card's own rows ([rows], handed what closes the menu), then Delete.
 * ONE function for [AddonCard] (a tool, a stopped download) and the browser's kept checkpoint (`LoraBrowser.kt`), so the
 * two cannot drift. ⚠ [onDelete] only ASKS: each caller owns its [ConfirmDelete].
 */
@Composable
internal fun DeleteMenu(busy: Boolean, onDelete: () -> Unit, rows: @Composable (close: () -> Unit) -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    Box {
        HintIconButton(onClick = { open = true }, hint = stringResource(R.string.mb_more), modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            rows({ open = false })
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete)) },
                enabled = !busy,
                onClick = { open = false; onDelete() },
            )
        }
    }
}

/**
 * ⭐⭐⭐ **An add-on's card** — a video model, an upscaler, a tool (segmenter, parser, pose, depth,
 * describe, ControlNet, IP-Adapter): [ModelCardV2]'s shape, so the Video, Upscalers and Tools tabs
 * match the checkpoint tabs (the user, 2026-10-09: "still legacy"). Name, (i) with what it is for and ⋮ on
 * top; the status dot with its size and the one action below; progress under that.
 * ⚠ Delete lives in ⋮ as on a checkpoint; [onDelete] only ASKS (each caller's confirm).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddonCard(
    title: String,
    detail: String?,
    installed: Boolean,
    /** On disk when installed, else what a download fetches; null = not known. */
    sizeBytes: Long?,
    busy: Boolean,
    progress: com.abrah.nightmare.ModelInstaller.Progress?,
    onCancel: () -> Unit,
    /** Null when there is nothing to fetch for this phone ([unsupportedNote] says why). */
    onInstall: (() -> Unit)?,
    onDelete: () -> Unit,
    onUse: (() -> Unit)? = null,
    badges: List<String> = emptyList(),
    /** Some files present, some not: an "Incomplete" dot and Repair. */
    partial: Boolean = false,
    unsupportedNote: String? = null,
    /** ⭐ What a person agrees to by tapping Download ([downloadTerms]): on the card while it is not installed, never only behind the (i). */
    terms: String? = null,
    /** ⭐ A plain line over the status, on a card that works ([int8VideoNote]). */
    note: String? = null,
    /** ⭐ What a newer file of this installed model does better ([ModelRow.updateBytes]): a line and its Update button, null for none. */
    update: String? = null,
    onUpdate: () -> Unit = {},
    /** ⭐ [ModelRow.queued] / [ModelRow.queueable], for a model row drawn on this card (Wan). */
    queued: Boolean = false,
    queueable: Boolean = false,
    /** ⭐ [ModelCardV2]'s, for a video model in the Recommended section. */
    why: String? = null,
    /** ⭐ A video model with a Run on choice ([com.abrah.nightmare.DitRoute.offered]): its row in ⋮. */
    runOn: ModelSpec? = null,
    onRunOn: (ModelSpec) -> Unit = {},
    /** ⭐ A music model's Run on pick, null without a choice ([com.abrah.nightmare.music.MusicNode.runOnPick]). */
    musicRunOn: com.abrah.nightmare.RunOn? = null,
    onMusicRunOn: () -> Unit = {},
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = AddonCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        // ⭐ No empty slot where a card has no ⋮: its (i) ends where its Download button ends.
        val menu = (installed || partial) && progress == null
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = if (menu) CARD_TOP_MENU else 12.dp, bottom = if (why == null) 12.dp else 4.dp)) {
            // ⭐ Name, (i) and ⋮ on one line, whatever the name's height (measured on the S25: the ⋮ hung 8 dp under the (i)).
            Row(verticalAlignment = Alignment.CenterVertically) {
                // ⭐ What it is, behind the (i) (the user, 2026-12-28: "huge text like this is annoying").
                NameWithInfo(
                    title, detail, if (menu) Modifier.weight(1f).padding(end = 8.dp).padding(vertical = 8.dp) else Modifier.weight(1f), enabled = unsupportedNote == null,
                    style = MaterialTheme.typography.titleMedium, column = true,
                )
                if (menu) {
                    DeleteMenu(busy = busy, onDelete = onDelete) { close ->
                        if (runOn != null) RunOnMenuItem(runOn, enabled = !busy) { close(); onRunOn(runOn) }
                        if (musicRunOn != null && installed) RunOnMenuItem(musicRunOn, MUSIC_AUTO, enabled = !busy) { close(); onMusicRunOn() }
                    }
                }
            }
            if (badges.isNotEmpty()) FlowRow(
                Modifier.padding(top = if (menu) 0.dp else 6.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { badges.forEach { Badge(it) } }
            // ⭐ Over the status and its button, across the whole card: beside the button a line became seven on a 320dp phone.
            listOfNotNull(unsupportedNote ?: note, terms?.takeIf { !installed && onInstall != null }).forEach {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, end = 8.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val (dot, word) = when {
                        installed -> Color(0xFF34C38F) to stringResource(R.string.mb_status_installed)
                        // ⚠ Not while it is fetching: a download under way is not "Incomplete".
                        partial && progress == null -> MaterialTheme.colorScheme.error to stringResource(R.string.mb_status_incomplete)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant to stringResource(R.string.mb_status_not_installed)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            listOfNotNull(word, sizeBytes?.let(::addonSize)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                when {
                    progress != null -> StudioOutlinedButton(onClick = onCancel, contentPadding = CardButton) { Text(stringResource(R.string.cancel)) }
                    installed && onUse != null -> StudioButton(onClick = onUse, enabled = LocalUseEnabled.current ?: !busy, contentPadding = CardButton) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.use))
                    }
                    installed || onInstall == null -> {}
                    queued -> QueuedButton(onInstall)
                    else -> StudioOutlinedButton(onClick = onInstall, enabled = !busy || queueable, contentPadding = CardButton) {
                        Text(stringResource(if (partial) R.string.repair else R.string.download))
                    }
                }
            }
            if (update != null && installed && progress == null) UpdateRow(update, queued, enabled = !busy || queueable, onUpdate = onUpdate)
            progress?.let { p ->
                if (p.total > 0) {
                    StudioLinearProgress({ p.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
                } else {
                    StudioLinearProgress(null, Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
                }
                val phase = com.abrah.nightmare.phaseText(androidx.compose.ui.platform.LocalContext.current, p.phase)
                Text(
                    if (p.total > 0) sizeOfTotal(p.done, p.total) + " · " + phase else phase,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            why?.let { WhyRow(it) }
        }
    }
}

/** ⭐ A newer file of an installed model: what it does better, and its button. */
@Composable
private fun UpdateRow(text: String, queued: Boolean, enabled: Boolean, label: Int = R.string.update, onUpdate: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        if (queued) QueuedButton(onUpdate)
        else StudioOutlinedButton(onClick = onUpdate, enabled = enabled, contentPadding = CardButton) { Text(stringResource(label)) }
    }
}

/** ⚠ An add-on can be 30 MB or 8 GB: MB under a gigabyte, GB over it. */
internal fun addonSize(bytes: Long): String =
    if (bytes >= 1L shl 30) gb2(bytes) else if (bytes >= 1L shl 20) "${bytes shr 20} MB" else "${(bytes + 512) shr 10} kB"

/**
 * ⭐ How far a download is, counted as its card counts the whole ([gb2], [addonSize]): the popup said 0.9 GB, the card 0.98 GB
 * and the progress 1007 MB of one file. [gb]: a checkpoint, whose card is in GB at any size.
 */
internal fun progressSizes(done: Long, total: Long, gb: Boolean = false): Pair<String, String> =
    if (gb || total >= 1L shl 30) gb2(done).removeSuffix(" GB") to gb2(total)
    else if (total in 1 until (1L shl 20)) "${done shr 10}" to addonSize(total)
    else "${done shr 20}" to "${total shr 20} MB"

@Composable
internal fun sizeOfTotal(done: Long, total: Long, gb: Boolean = false): String =
    progressSizes(done, total, gb).let { (a, b) -> stringResource(R.string.size_of_total, a, b) }

/**
 * ⭐ The top of a page one level into a browser, one LoRA:
 * arrow, title, a quiet line under it. Shared so the two cannot drift.
 * ⭐ The WHOLE row is Back, not just the 48dp arrow: the user missed it on the
 * first tap (2026-10-06) and asked for a bigger target.
 */
@Composable
internal fun BackRow(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = stringResource(R.string.mb_back), onClick = onBack),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.mb_back))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * ⭐ A pill that opens a list — the [Pill] look, outlined, with ▾. For a choice
 * that sits in a row of pills but has too many words to be pills itself
 * (the LoRA browser's sort order).
 */
@Composable
internal fun <T> PillMenu(
    items: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Row(
                Modifier.padding(start = 16.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label(selected),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (k in items) {
                DropdownMenuItem(
                    text = {
                        Text(
                            label(k),
                            color = if (k == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = { open = false; onSelect(k) },
                )
            }
        }
    }
}
