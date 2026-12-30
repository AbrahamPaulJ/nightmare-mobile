package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Build
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.UpscalerBuild
import com.abrah.nightmare.UpscalerSpec
import com.abrah.nightmare.ModelSpec
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

/**
 * What the model list needs to draw one row.
 *
 * ⚠ A plain data class rather than a `ModelSpec` plus a `Context`: this screen
 * is previewable and testable only if it can be handed a finished state, and
 * "is it installed" is a disk read that a preview cannot do.
 */
/**
 * ⭐ One upscaler, as its card shows it.
 *
 * ⚠ Deliberately NOT a [ModelRow] with a flag. An upscaler has no `selected`
 * (nothing global points at one — a NODE names it), no `missing` list (it is
 * one file), and no family. Three fields that would always be dead is what a
 * separate type costs less than.
 */
/**
 * ⭐ One download on the Tools tab — today only the segmenter
 * (`docs/SEGMENTER.md`). ⚠ Its own tab, the user's call 2026-09-16: it is not a
 * checkpoint and has no Use button, and a row among checkpoints without one
 * would read as a broken checkpoint (the upscalers' reasoning).
 */
data class ToolRow(
    val label: String,
    val bytes: Long,
    val installed: Boolean,
    val onDisk: Long = 0,
    val progress: ModelInstaller.Progress? = null,
    /** ⭐ False on a chip it cannot run on (Music XL below v79, GitHub #185): the card says so and offers no download. */
    val supported: Boolean = true,
    /** ⭐ A music model that runs on the processor here because this NPU gets its sound wrong: the card says so. */
    val onCpu: Boolean = false,
    /**
     * ⭐ ...and one that does not run there at all (YuE2, its covers), also said when it is installed; XL says it once it
     * is installed ([com.abrah.nightmare.music.MusicNode.saysNotHere] is the rule).
     */
    val npuWrong: Boolean = false,
    /** ⭐ On the processor here with no NPU to blame: the engine has no file for it ([com.abrah.nightmare.music.MusicNode.saysCpuOnly]). */
    val cpuOnly: Boolean = false,
    /**
     * ⭐ downloads-5: a stopped download's bytes are here ([com.abrah.nightmare.ModelFiles.partial]): the card says
     * "Incomplete", its button Repair, and ⋮ has Delete, as a half-present catalogue model ([ModelRow.partial]).
     * [onDisk] is then what those bytes take.
     */
    val partial: Boolean = false,
    /** ⭐ ACE-Step's Run on pick, null where there is no choice ([com.abrah.nightmare.music.MusicNode.runOnPick]). */
    val runOn: com.abrah.nightmare.RunOn? = null,
    /** ⭐ The folder it shares with other rows, each saying the folder's whole size in [onDisk] (the IP-Adapters): [toolBytes] counts it once. */
    val sharedDisk: String? = null,
) {
    /** ⭐ The size on its card, and what an installed tool is sorted by ([InstalledSort]). */
    val shownBytes: Long get() = if (installed) onDisk else bytes
}

/**
 * ⚠ Pure: the line a music card adds to its text, or null: it runs on the processor here ([ToolRow.onCpu], [ToolRow.cpuOnly]), or not at
 * all because this chip's NPU gets its sound wrong ([ToolRow.npuWrong]).
 */
internal fun musicNoteRes(onCpu: Boolean, npuWrong: Boolean, cpuOnly: Boolean = false): Int? = when {
    onCpu -> R.string.music_on_cpu
    npuWrong -> R.string.music_not_here
    cpuOnly -> R.string.music_cpu_only
    else -> null
}

/** That line, for the card: ⚠ a state, so it stays in sight and never goes behind the (i) with the description. */
@Composable
internal fun musicNote(onCpu: Boolean, npuWrong: Boolean, cpuOnly: Boolean): String? =
    musicNoteRes(onCpu, npuWrong, cpuOnly)?.let { stringResource(it) }

/**
 * ⭐ The one line of a description that stays on the card until the model is installed: what a tap on Download accepts.
 * ACE-Music V1 Flash has no other notice; MiniMax H3's countries are also in the licence dialog Download opens.
 * ⚠ One line each: take a branch out to leave its sentence to the (i) alone.
 */
internal val FLASH_TERMS: Int? = R.string.music_flash_terms
internal fun downloadTerms(spec: ModelSpec): Int? = when (spec) {
    com.abrah.nightmare.ModelCatalog.MINIMAX_H3, com.abrah.nightmare.ModelCatalog.MINIMAX_H3_REF -> R.string.h3_terms
    // ⚠ An import is the person's own file: nothing is downloaded, and its licence is not ours to name.
    else -> R.string.terms_non_commercial.takeIf {
        !spec.isCustom && spec.family in setOf(com.abrah.nightmare.Family.IDEOGRAM, com.abrah.nightmare.Family.IDEOGRAM46, com.abrah.nightmare.Family.FLUX1, com.abrah.nightmare.Family.FIBO2)
    }
}

/**
 * ⭐ What a music model's card offers besides Delete: the Download (or Repair) button, Use, or the line that says this
 * device cannot run it. At most one of the three.
 */
internal data class MusicCardOffer(val download: Boolean, val use: Boolean, val cannotRun: Boolean)

/**
 * ⚠ Pure: [MusicCardOffer] for a model this chip [runs] or not ([ToolRow.supported], which the view model reads from
 * [com.abrah.nightmare.music.MusicNode.runsOn]) and that is [installed] or not. ONE rule for every music card
 * ([MusicModelCard], and an import's): a model the chip does not run offers no download and no Use, and says so while it
 * is not installed, or while its text gives no reason of its own ([saysWhy]: an installed Flash below v79). ⚠ Each card wrote its own, and XL's, Flash's and an imported YuE2's kept Use on such a chip (a model
 * downloaded before the chip's NPU was found to get songs wrong, or before this phone's own self-test failed): the Music
 * node's Model list no longer had the model and the run refused it. A control that does nothing is not shown.
 */
internal fun musicCardOffer(runs: Boolean, installed: Boolean, saysWhy: Boolean = true): MusicCardOffer =
    MusicCardOffer(download = runs && !installed, use = runs && installed, cannotRun = !runs && (!installed || !saysWhy))

/**
 * ⭐ The card of a music model that not every chip runs (XL, YuE2, Flash, YuE2's covers): [AddonCard] with what
 * [musicCardOffer] says it offers here.
 */
@Composable
private fun MusicModelCard(
    row: ToolRow,
    detail: String,
    busy: Boolean,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onDelete: () -> Unit,
    onUse: () -> Unit,
    terms: Int? = null,
) {
    val note = musicNote(row.onCpu, row.npuWrong, row.cpuOnly)
    val offer = musicCardOffer(row.supported, row.installed, saysWhy = row.npuWrong)
    AddonCard(
        title = row.label,
        detail = detail,
        installed = row.installed,
        sizeBytes = row.shownBytes,
        busy = busy,
        progress = row.progress,
        partial = row.partial,
        onCancel = onCancel,
        onInstall = onInstall.takeIf { offer.download },
        onDelete = onDelete,
        onUse = onUse.takeIf { offer.use },
        // ⭐ With a reason of its own, the reason alone: "this device cannot run it" beside it says the same twice.
        unsupportedNote = if (offer.cannotRun) note ?: stringResource(R.string.cannot_run_it) else null,
        note = note,
        terms = terms?.let { stringResource(it) },
    )
}

/**
 * ⭐ GitHub #189: what a surface needs to draw the two upscale buttons as split buttons ([UpscaleSplitButton]): the
 * rows ([com.abrah.nightmare.HarnessViewModel.upscaleButtonRows]) and the write Settings' chooser does too
 * ([com.abrah.nightmare.HarnessViewModel.chooseUpscaler]). One value so it passes through the canvas in one parameter.
 */
class UpscaleButtons(
    val rows: List<UpscalerRow>,
    val onChoose: (com.abrah.nightmare.UpscaleSlot, String) -> Unit,
)

/**
 * ⭐ One textual-inversion embedding, listed, imported and deleted in Settings.
 *
 * ⚠ Upstream `local-dream` has an Embedding Manager (import/list/delete a
 * `.safetensors` by name); DreamUI dropped it along with `config.json` and
 * the rest of its Kotlin-layer simplifications. The BACKEND never lost the
 * feature — `text_encoder->loadTextualInversions()` already loads whatever is
 * in `embeddings/` (two directories above `--model_dir`) at launch and
 * matches a prompt TOKEN against a file's name — so this is purely the app
 * half growing back. `docs/ARCHITECTURE.md`.
 */
data class EmbeddingRow(val name: String, val bytes: Long)

data class UpscalerRow(
    val spec: UpscalerSpec,
    /** ⚠ Null when no published tier loads on this HTP — the card must say so. */
    val build: UpscalerBuild?,
    val installed: Boolean,
    val progress: ModelInstaller.Progress? = null,
    val onDisk: Long = 0,
    /** ⭐ Set on an upscale picker's row: the button it is ([com.abrah.nightmare.UpscaleSlot]), [spec] the model behind it. */
    val slot: com.abrah.nightmare.UpscaleSlot? = null,
    /**
     * ⭐ GitHub #189: on a picker's button row, every upscaler its dropdown offers: the same list Settings' chooser
     * draws ([upscalerChoiceOptions]). Empty hides the dropdown.
     */
    val choices: List<UpscalerRow> = emptyList(),
)

/**
 * ⭐⭐ The video models, as one row — because they are one decision.
 *
 * ⚠⚠ **A THIRD kind of model**, next to a checkpoint and an upscaler, and
 * it gets its own tab for the same reason they do. It is not a family: there
 * is no launch contract, nothing to "Use", no `--type`, and the catalogue
 * cannot describe it at all ([com.abrah.nightmare.npu.NpuFiles]).
 *
 * ⚠ **One row for 13 files**, not thirteen. They are useless individually —
 * the pipeline maps all of them — so thirteen cards would be thirteen
 * decisions a user cannot make separately.
 *
 * @param supported null while the canary has not run; false means this chip
 *   refused a real context binary and the download would be wasted.
 */
data class VideoRow(
    val installedBytes: Long,
    val totalBytes: Long,
    /** ⚠ Graphs, not host weights — [weightsMissing] is the other half. */
    val missing: List<String>,
    /**
     * ⚠ The host-side weights, which download with the graphs since
     * 2026-09-13 — they are 0.7% of the bytes and the app cannot render a
     * frame without them, so [VideoInstaller] fetches them FIRST.
     */
    val weightsMissing: List<String>,
    val supported: Boolean? = null,
    val progress: ModelInstaller.Progress? = null,
    /** ⭐ Audit A12-6: the app hides Neodragon here, and its files are on the phone: the card is their Delete, nothing else. */
    val deleteOnly: Boolean = false,
) {
    val complete: Boolean get() = missing.isEmpty() && weightsMissing.isEmpty()

    /** ⭐ What Models shows of it: all of it, nothing when [hidden], or its Delete alone while it still takes space. */
    fun shown(hidden: Boolean): VideoRow? = when {
        !hidden -> this
        installedBytes > 0 -> copy(supported = false, deleteOnly = true)
        else -> null
    }
}

data class ModelRow(
    val spec: ModelSpec,
    /**
     * ⭐ The published build this device can load, or **null** when there is
     * none. ⚠ Null is a real state and the row must SAY so: SDXL publishes one
     * tier, so on an older HTP the honest answer is "not for this phone", not a
     * Download button that spends 3.5 GB before failing at load.
     */
    val build: Build? = null,
    val installed: Boolean,
    val selected: Boolean,
    /** Non-null while this model is being fetched. */
    val progress: ModelInstaller.Progress? = null,
    val onDisk: Long = 0,
    /**
     * ⭐ Required files that are absent, for an imported model that arrived
     * incomplete.
     *
     * ⚠ Passed in for the same reason [installed] is: this is a disk read, and
     * the screen has to stay renderable from a finished state so a preview and
     * a golden can draw it. ⚠ Only meaningful when
     * [ModelSpec.isCustom] — a built-in that is missing files has a Download
     * button, so the list would be noise.
     */
    val missing: List<String> = emptyList(),
    /** ⭐ [ModelSpec.partial] — a built-in that says Repair, not Download. */
    val partial: Boolean = false,
    /** ⭐ An incomplete import whose lost parts Repair can bring back ([com.abrah.nightmare.CustomModels.repairBytes]). */
    val repairable: Boolean = false,
    /** ⭐ [ModelSpec.fetchBytes] — what the button will download. */
    val fetchBytes: Long = 0,
    /** ⭐ [ModelSpec.updateBytes]: a newer file of this installed model, and what it downloads. 0 for none. */
    val updateBytes: Long = 0,
    /** ⭐ The mode whose Update that is, on a card that stands for several ([com.abrah.nightmare.MossModes.oneCard]); null = [spec]. */
    val updateSpec: ModelSpec? = null,
    /** ⭐ [ModelSpec.ramNeeded] — non-zero: the chip could, the RAM cannot. */
    val needsRam: Long = 0,
    /** ⭐ [com.abrah.nightmare.ModelSpec.noHmxOn]: this chip runs it with HMX off; the row says so, ⋮ tests the NPU. */
    val noHmx: Boolean = false,
    /** ⭐ [com.abrah.nightmare.ModelSpec.npuTestOn]: ⋮ offers Diagnose. */
    val npuTest: Boolean = false,
    /** ⭐ [com.abrah.nightmare.CustomModels.ramTight] — an import that Android will likely close. */
    val ramTight: Boolean = false,
    /** ⭐ Its files are Local Dream's ([com.abrah.nightmare.LocalDreamModels]): a badge, no Delete. */
    val fromLocalDream: Boolean = false,
    /** ⭐ Waiting behind the download in flight (`HarnessViewModel.downloadQueue`); a tap takes it out. */
    val queued: Boolean = false,
    /** ⭐ Another model is downloading: Download stays live and queues this one. */
    val queueable: Boolean = false,
    /** ⭐ The model's name where the card stands for every mode of it ([com.abrah.nightmare.MossModes.oneCard]); null = [ModelSpec.label]. */
    val name: String? = null,
) {
    /** ⭐ An import of the person's own, whole and in the app's folder: its config.json is theirs to change (Rename, its defaults). */
    val canRename: Boolean get() = spec.isCustom && installed && progress == null && !fromLocalDream
}

/**
 * The model picker: what exists, what is installed, and which one the app uses.
 *
 * ⭐ This screen is the difference between a demo and something a person can
 * use. Before it, a model reached the phone only by an `adb push` from a
 * developer's machine.
 */
@Composable
fun ModelsScreen(
    rows: List<ModelRow>,
    busy: Boolean,
    error: String?,
    onDismissError: () -> Unit = {},
    onInstall: (ModelSpec) -> Unit,
    onCancel: () -> Unit,
    onDelete: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    /** ⭐ An imported model's new shown name ([com.abrah.nightmare.HarnessViewModel.renameModel]). */
    onRename: (ModelSpec, String) -> Unit = { _, _ -> },
    /** ⭐ Run on for one DiT model ([RunOnDialog], [com.abrah.nightmare.DitRoute]). */
    onRunOn: (ModelSpec, com.abrah.nightmare.RunOn) -> Unit = { _, _ -> },
    /** ⭐ …and its Decoder there, Full or Auto ([com.abrah.nightmare.DitDecoder]). */
    onDecoder: (ModelSpec, Boolean) -> Unit = { _, _ -> },
    /** ⭐ The same for a music model, by its Model value. */
    onRunOnMusic: (String, com.abrah.nightmare.RunOn) -> Unit = { _, _ -> },
    /** ⭐ ⋮ "Test the NPU" ([com.abrah.nightmare.HarnessViewModel.diagnoseBlank]), on a [ModelRow.noHmx] row. */
    onTestNpu: (ModelSpec) -> Unit = {},
    /** ⭐ ⋮ "8-step speed-up" on a MOSS import ([com.abrah.nightmare.HarnessViewModel.toggleMossSpeed]). */
    onToggleSpeed: (ModelSpec) -> Unit = {},
    /**
     * ⭐⭐ A Use waiting on a flow choice — see
     * [com.abrah.nightmare.HarnessViewModel.PendingUse]. Null when nothing is
     * pending, which is almost always.
     */
    pendingUse: com.abrah.nightmare.HarnessViewModel.PendingUse? = null,
    recipes: List<com.abrah.nightmare.canvas.Recipe> = emptyList(),
    onConfirmUse: (ModelSpec?, com.abrah.nightmare.canvas.Recipe?) -> Unit = { _, _ -> },
    onCancelUse: () -> Unit = {},
    /** ⭐ Use on an upscaler row — opens the Upscale flow. */
    onUseUpscaler: (UpscalerSpec) -> Unit = {},
    /** ⭐ Use on the video row — offers the two video flows. */
    onUseVideo: () -> Unit = {},
    modifier: Modifier = Modifier,
    /**
     * ⭐⭐ The Models title's "+" popup ([ImportDialog]) is open. ⚠ The one import since
     * 2026-10-14: the per-page cards went, and the file says what it is.
     */
    importOpen: Boolean = false,
    onCloseImport: () -> Unit = {},
    /** ⭐ "Choose a file" with the name typed (empty = the file's own). Null draws no popup. */
    onImportFile: ((name: String) -> Unit)? = null,
    /** ⭐ TG-049: the import's "Find a model on CivitAI" ([ImportDialog]). */
    onFindCheckpoint: (() -> Unit)? = null,
    /** ⭐ A checkpoint whose weights named no family is waiting for one ([FamilyAskDialog]). */
    familyAsk: Boolean = false,
    onAnswerFamily: (Family?) -> Unit = {},
    /**
     * ⭐ The name of an import in flight, or null. Drawn as a banner ABOVE the
     * family tabs — an imported model has no row to hang progress on until the
     * scan finds it, which is exactly why nothing was visible before.
     */
    importing: String? = null,
    importProgress: ModelInstaller.Progress? = null,
    /** ⭐ The download the chip's measuring needs ([com.abrah.nightmare.HarnessViewModel.chipCheck]), or null. */
    chipCheck: ModelInstaller.Progress? = null,
    /**
     * ⭐⭐ The second KIND of model — see `Upscalers.kt`. Empty renders no tab
     * at all, which is what a preview and a golden with no catalogue want.
     */
    upscalers: List<UpscalerRow> = emptyList(),
    onInstallUpscaler: (UpscalerSpec) -> Unit = {},
    onDeleteUpscaler: (UpscalerSpec) -> Unit = {},
    /**
     * ⭐⭐ The video models. Null renders no tab at all — which is what a
     * preview, a golden, and a phone whose chip cannot run them all want.
     */
    video: VideoRow? = null,
    onInstallVideo: () -> Unit = {},
    onDeleteVideo: () -> Unit = {},
    /**
     * ⚠⚠ Asked for by the TAB, not at app start: it runs the canary, which
     * brings the whole QNN backend up and costs seconds on a cold app. A user
     * who never opens this tab never pays for it.
     */
    onProbeVideo: () -> Unit = {},
    /**
     * ⭐ The Wan models ([com.abrah.nightmare.ModelCatalog.video]: Wan 2.2 Turbo and Fun Control), drawn on
     * the Video tab and on their own Wan page in the family menu (the user, 2026-10-15: "show WAN in the
     * family filter"), and in their own Video section at the end of All (2026-10-24). Install and Delete are the
     * checkpoints' own.
     */
    wans: List<ModelRow> = emptyList(),
    onUseWan: (ModelSpec) -> Unit = {},
    /** ⭐ The Tools tab. Null renders no tab, as for [video]. */
    segmenter: ToolRow? = null,
    onInstallSegmenter: () -> Unit = {},
    onDeleteSegmenter: () -> Unit = {},
    /** ⭐⭐ The second Tools row — Pick by name (`docs/SEGMENTER.md` §8). */
    parser: ToolRow? = null,
    onInstallParser: () -> Unit = {},
    onDeleteParser: () -> Unit = {},
    /** ⭐ The third Tools row — SD 1.5 Swap's openpose detector. */
    pose: ToolRow? = null,
    onInstallPose: () -> Unit = {},
    onDeletePose: () -> Unit = {},
    /** ⭐ Smooth motion's IFRNet ([com.abrah.nightmare.npu.FrameInterp]); null on a chip with no build. */
    interp: ToolRow? = null,
    onInstallInterp: () -> Unit = {},
    onDeleteInterp: () -> Unit = {},
    /** ⭐ Motion transfer's whole-body pose ([com.abrah.nightmare.pose.WholeBodyPose]). */
    wholeBody: ToolRow? = null,
    onInstallWholeBody: () -> Unit = {},
    onDeleteWholeBody: () -> Unit = {},
    /** ⭐ The quick background remover ([com.abrah.nightmare.segment.Cutout]). */
    cutout: ToolRow? = null,
    onInstallCutout: () -> Unit = {},
    onDeleteCutout: () -> Unit = {},
    /** ⭐ Anima's character reference ([com.abrah.nightmare.SnapRef]). */
    snapRef: ToolRow? = null,
    onInstallSnapRef: () -> Unit = {},
    onDeleteSnapRef: () -> Unit = {},
    /** ⭐ …and MOSS-Image's ([com.abrah.nightmare.MossSnapRef]). */
    mossSnapRef: ToolRow? = null,
    onInstallMossSnapRef: () -> Unit = {},
    onDeleteMossSnapRef: () -> Unit = {},
    /** ⭐ Music's ACE-Step 1.5 ([com.abrah.nightmare.music.MusicModel]); null where the build has no music engine. */
    music: ToolRow? = null,
    onInstallMusic: () -> Unit = {},
    onDeleteMusic: () -> Unit = {},
    /** ⭐ ACE-Step 1.5 XL, an add-on DiT for Music ([com.abrah.nightmare.music.MusicModel.XL_DIT]). */
    musicXl: ToolRow? = null,
    onInstallMusicXl: () -> Unit = {},
    onDeleteMusicXl: () -> Unit = {},
    /** ⭐ YuE2 3B for Music ([com.abrah.nightmare.music.MusicModel.YUE_FILES]). */
    musicYue: ToolRow? = null,
    onInstallMusicYue: () -> Unit = {},
    onDeleteMusicYue: () -> Unit = {},
    musicFlash: ToolRow? = null,
    /** ⭐ The kind pill it opens on, null for its own choice (All, or Video on a video-only phone). For goldens of a tab. */
    initialKind: ModelKind? = null,
    /** ⚠ For a golden only: a search already typed. */
    initialQuery: String = "",
    onInstallMusicFlash: () -> Unit = {},
    onDeleteMusicFlash: () -> Unit = {},
    /** ⭐ YuE2 covers' transcriber and audio encoder ([com.abrah.nightmare.music.MusicModel.COVER_FILES], P4). */
    musicCover: ToolRow? = null,
    onInstallMusicCover: () -> Unit = {},
    onDeleteMusicCover: () -> Unit = {},
    /** ⭐ Music models the user imported through "+" ([com.abrah.nightmare.music.MusicImports], P3). */
    musicImports: List<com.abrah.nightmare.HarnessViewModel.MusicImportRow> = emptyList(),
    onDeleteMusicImport: (String) -> Unit = {},
    /** ⭐ Use on a music card: the Music flow, its node set to that card's model ([com.abrah.nightmare.music.MusicNode.MODEL]). */
    onUseMusic: (String) -> Unit = {},
    /** ⭐ Mr.J's models ([com.abrah.nightmare.MrjCatalog]): their own tab, read live from his Hugging Face. */
    mrjRows: List<com.abrah.nightmare.HarnessViewModel.MrjRow>? = null,
    mrjStatus: String? = null,
    /** ⭐ [com.abrah.nightmare.HarnessViewModel.mrjStale]. */
    mrjStale: Boolean = false,
    onLoadMrj: (Boolean) -> Unit = {},
    /** ⭐ His tab left the screen ([com.abrah.nightmare.HarnessViewModel.leftMrjTab]): the "could not refresh" sentence goes with it. */
    onLeaveMrj: () -> Unit = {},
    onInstallMrj: (com.abrah.nightmare.MrjCatalog.Entry) -> Unit = {},
    onDeleteMrj: (com.abrah.nightmare.MrjCatalog.Entry) -> Unit = {},
    onUseMrj: (com.abrah.nightmare.MrjCatalog.Entry) -> Unit = {},
    /** ⭐ Fix faces / Fix hands' detector ([com.abrah.nightmare.detail.PartDetector]). */
    detailer: ToolRow? = null,
    onInstallDetailer: () -> Unit = {},
    onDeleteDetailer: () -> Unit = {},
    /** ⭐ The content filter's model ([com.abrah.nightmare.ContentFilter]); its switch is in Settings, Results. */
    filter: ToolRow? = null,
    onInstallFilter: () -> Unit = {},
    onDeleteFilter: () -> Unit = {},
    /** ⭐ Face edit's LivePortrait set ([com.abrah.nightmare.portrait.LivePortrait]). */
    livePortrait: ToolRow? = null,
    onInstallLivePortrait: () -> Unit = {},
    /** ⭐ Use on LivePortrait: Edit a face or Animate a portrait ([com.abrah.nightmare.HarnessViewModel.askUseLivePortrait]). */
    onUseLivePortrait: () -> Unit = {},
    onDeleteLivePortrait: () -> Unit = {},
    /** ⭐ The fourth Tools row — SD 1.5 Swap's depth estimator. */
    depth: ToolRow? = null,
    onInstallDepth: () -> Unit = {},
    onDeleteDepth: () -> Unit = {},
    describe: Map<com.abrah.nightmare.DescribeModel, ToolRow> = emptyMap(),
    onInstallDescribe: (com.abrah.nightmare.DescribeModel) -> Unit = {},
    onDeleteDescribe: (com.abrah.nightmare.DescribeModel) -> Unit = {},
    /** ⭐ SD 1.5 Swap's ControlNets — one row per type built for this chip. */
    controlnets: Map<String, ToolRow> = emptyMap(),
    onInstallControlNet: (String) -> Unit = {},
    onDeleteControlNet: (String) -> Unit = {},
    /** ⭐ The dice's prompt lists; null draws no card. */
    promptLists: PromptListsSlot? = null,
    /** ⭐ The Recommended section of All ([com.abrah.nightmare.Recommended.picks]); empty draws none. */
    recommended: List<com.abrah.nightmare.Recommended.Pick> = emptyList(),
    /** ⭐ The phone the Recommended texts speak of; a golden names its own. */
    caps: com.abrah.nightmare.DeviceProbe.Caps = com.abrah.nightmare.DeviceProbe.caps(),
) {
    // ⭐ Tap → first drawn frame, for the lag report of 2026-09-27 (`NmPerf`).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        com.abrah.nightmare.Perf.modelsDrawn()
    }
    // ⚠⚠ The confirm is intercepted HERE rather than inside the card, so the
    // card stays a dumb row and there is exactly one place that can delete a
    // model. A dialog per card would be one per row on screen.
    // ⭐⭐⭐ **Use asks what to open with it**, rather than silently retargeting
    // whatever happens to be on the canvas.
    //
    // ⚠⚠ Before this, someone who came here to START something with a
    // checkpoint pressed Use, went to Flows, and picked a recipe — and if the
    // canvas held unsaved work, Use had already rewritten it on the way past
    // with nothing said. Asked for 2026-09-15.
    pendingUse?.let { p ->
        // ⭐⭐⭐ **Use asks what to open with it**, rather than silently
        // retargeting whatever happens to be on the canvas.
        //
        // ⚠⚠ The flows live in the TEXT slot as rows, not in `confirmButton`.
        // A Column of buttons in that slot is laid out by AlertDialog in a Row
        // beside the dismiss button, which is why the first version came out a
        // mess — reported 2026-09-15. A dialog's action slots hold ONE action
        // each; a list of choices is content.
        StudioDialog(
            onDismissRequest = onCancelUse,
            title = { Text(p.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // ⚠ No unsaved warning here since 2026-10-10: choosing a flow goes through
                    // the one open guard, which asks Save / Open anyway / Cancel when it matters.
                    // ⚠⚠ The offer is computed by the CALLER
                    // ([HarnessViewModel.PendingUse.offer]) and not filtered here.
                    // It used to be `recipes.filter { it.usesCheckpoint }`, which
                    // asks "does this flow need a checkpoint" and never "can it
                    // use THIS one" — so Use on Z-Image offered Inpaint, which
                    // Z-Image has no type for. Reported 2026-09-20.
                    for (r in p.offer) {
                        ChoiceWithInfo(r.labelRes?.let { stringResource(it) } ?: r.label, r.aboutOn()?.let { stringResource(it) } ?: r.about) { onConfirmUse(p.spec, r) }
                    }
                    // ⚠⚠ No "Keep the flow on the canvas" row: removed for good by the user,
                    // 2026-10-11 (it went 2026-10-10, came back on one user's report, and went
                    // again) — `docs/LEGACY.md` §9. Use always opens a flow.
                }
            },
            // ⚠ ONE action button. Choosing a flow IS the confirmation, so
            // there is nothing for a confirm button to do.
            confirmButton = { StudioButton(onClick = onCancelUse) { Text(stringResource(R.string.cancel)) } },
        )
    }


    var deleting by remember { mutableStateOf<ModelSpec?>(null) }
    // ⭐ The model whose Run on dialog is open ([RunOnDialog]).
    var runOnFor by remember { mutableStateOf<ModelSpec?>(null) }
    // A music model's: its Model value, the name shown, the pick in force.
    var musicRunOnFor by remember { mutableStateOf<Triple<String, String, com.abrah.nightmare.RunOn>?>(null) }
    var renaming by remember { mutableStateOf<ModelSpec?>(null) }
    // ⚠ The same pattern for the other catalogue: ONE owner of the confirm, so
    // there is exactly one place that can delete an upscaler. It shipped
    // without a confirm at all while the checkpoint beside it had one — the
    // inconsistency the phone reported.
    var deletingUpscaler by remember { mutableStateOf<UpscalerSpec?>(null) }
    // ⚠ Audit A13-1: the one Delete on Models that did not ask.
    var deletingMrj by remember { mutableStateOf<com.abrah.nightmare.MrjCatalog.Entry?>(null) }
    // ⚠⚠⚠ …and the same for the video models, which is the BIGGEST delete in
    // the app and shipped without one. A checkpoint asks before costing a ~1 GB
    // re-download and an upscaler asks before costing 24 MB; this threw away
    // 8.6 GB on a single tap. Reported from the phone, 2026-09-13.
    var deletingVideo by remember { mutableStateOf(false) }
    var deletingSegmenter by remember { mutableStateOf(false) }
    var deletingParser by remember { mutableStateOf(false) }
    var deletingPose by remember { mutableStateOf(false) }
    var deletingInterp by remember { mutableStateOf(false) }
    var deletingWholeBody by remember { mutableStateOf(false) }
    var deletingCutout by remember { mutableStateOf(false) }
    var deletingSnapRef by remember { mutableStateOf(false) }
    var deletingMossSnapRef by remember { mutableStateOf(false) }
    var deletingMusic by remember { mutableStateOf(false) }
    var deletingMusicXl by remember { mutableStateOf(false) }
    var deletingMusicYue by remember { mutableStateOf(false) }
    var deletingMusicFlash by remember { mutableStateOf(false) }
    var deletingMusicCover by remember { mutableStateOf(false) }
    var deletingMusicImport by remember { mutableStateOf<com.abrah.nightmare.HarnessViewModel.MusicImportRow?>(null) }
    var deletingDetailer by remember { mutableStateOf(false) }
    var deletingFilter by remember { mutableStateOf(false) }
    var deletingLivePortrait by remember { mutableStateOf(false) }
    var deletingDepth by remember { mutableStateOf(false) }
    var deletingDescribe by remember { mutableStateOf<com.abrah.nightmare.DescribeModel?>(null) }
    var deletingList by remember { mutableStateOf<String?>(null) }
    var deletingControlNet by remember { mutableStateOf<String?>(null) }

    // ⚠ No header and no `statusBarsPadding` any more: [LibraryScreen] owns
    // both, because this screen is now a TAB rather than a whole screen. A
    // second inset here would double it.
    Column(modifier.fillMaxSize()) {
        if (error != null) {
            ErrorNotice(error, Modifier.padding(top = 8.dp), reportable = true, onClose = onDismissError)
        }
        // ⭐ "Something is happening", for the one case with no row to say so.
        if (importing != null) {
            WorkBanner(stringResource(R.string.importing_model, importing), importProgress, onCancel, Modifier.padding(top = 8.dp))
        }
        // ⭐ An unknown chip is measured when this page opens, and that may have to download the NPU runtime first.
        if (chipCheck != null) WorkBanner(stringResource(R.string.chip_checking), chipCheck, onCancel, Modifier.padding(top = 8.dp), sizes = true)
        // ⭐⭐⭐ **The Models BROWSER** — the user's concept art, 2026-10-05
        // ([ModelBrowser.kt]). Capability chips replaced the swipeable family
        // tabs, which competed with the sheet's own swipes; a search box and a
        // Family menu under them; Installed, then Available, then the models
        // this phone cannot run in a collapsed section of their own (the user:
        // *"so user only sees whats supported"*). A family opens its own page.
        // ⭐ PAGES, not families: Anima's two runtimes share one ([page]).
        val h3Videos = wans.filter { isH3Video(it.spec) }
        val wanOnly = wans.filterNot { isH3Video(it.spec) }
        fun pageCount(f: Family): Int = when (f) {
            Family.WAN -> wanOnly.size
            Family.H3IMAGE -> rows.count { it.spec.family.page() == f } + h3Videos.size
            else -> rows.count { it.spec.family.page() == f }
        }
        val families = Family.entries.filter { f -> pageCount(f) > 0 }
        // ⚠ With no checkpoints but the video models, opens on Video — what the
        // family tabs did when the video tab was page 0 (a real state: a phone
        // that downloaded only the video models).
        var kind by androidx.compose.runtime.saveable.rememberSaveable {
            mutableStateOf(initialKind ?: if (rows.isEmpty() && (video != null || wans.isNotEmpty())) ModelKind.VIDEO else ModelKind.ALL)
        }
        var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialQuery) }
        var familyPage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Family?>(null) }
        // ⭐ Music's own page, from the Family menu (the user, 2026-12-22), as Wan has one beside its Video tab.
        var musicPage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val musicCount = listOfNotNull(music, musicXl, musicYue, musicFlash, musicCover).size + musicImports.size
        var sub by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SubKind.ALL) }
        // ⭐ The Mr.J tab's search, chips and sort ([mrjFilter]).
    var mrjQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var mrjKind by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var mrjInstalled by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Boolean?>(null) }
    var mrjFits by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    var mrjSort by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(MrjSort.NEWEST) }
    var showUnsupported by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        var showTools by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        var installedSort by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(InstalledSort.IN_USE) }
        var toolKind by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ToolKind.ALL) }
        val kinds = buildList {
            add(ModelKind.ALL)
            // ⭐ Mr.J right after All (the user, 2026-12-09).
            if (mrjRows != null) add(ModelKind.MRJ)
            add(ModelKind.GENERATE)
            if (rows.any { it.spec.family.edit }) add(ModelKind.EDIT)
            if (rows.any { it.spec.isInpaintModel() }) add(ModelKind.INPAINT)
            if (video != null || wans.isNotEmpty()) add(ModelKind.VIDEO)
            if (upscalers.isNotEmpty()) add(ModelKind.UPSCALE)
            if (livePortrait != null) add(ModelKind.FACES)
            if (music != null) add(ModelKind.MUSIC)
            if (segmenter != null || parser != null || describe.isNotEmpty()) add(ModelKind.TOOLS)
        }
        // ⚠ Back leaves the family page before it leaves the screen.
        if (familyPage != null) androidx.activity.compose.BackHandler { familyPage = null }
        if (musicPage) androidx.activity.compose.BackHandler { musicPage = false }
        val fp = familyPage
        val head = LocalSheetHead.current
        val pills = fp == null && !musicPage
        if (pills || head != null) HeadLine(head) { m ->
            androidx.compose.foundation.layout.Box(if (head == null) Modifier.padding(top = 8.dp) else m) { if (pills) PillRow(kinds, kind, { kindLabel(it) }) { kind = it } }
        }
        if (fp == null && kind == ModelKind.VIDEO && (video != null || wans.isNotEmpty())) {
            VideoModelsTab(
                video, busy, onInstallVideo, onCancel,
                onConfirmDelete = { deletingVideo = true },
                onProbe = onProbeVideo,
                onUse = onUseVideo,
                wans = wans,
                onInstallWan = onInstall,
                onDeleteWan = { deleting = it },
                onUseWan = onUseWan,
                onRunOnWan = { runOnFor = it },
            )
        } else {
        // ⭐ The Tools, Upscale and Video cards as item blocks, so their tabs and the search (#6288)
        // show the SAME cards. [match] takes a card's searchable words.
        val listLabels = promptLists?.rows.orEmpty().associate { it.family to stringResource(R.string.prompt_list_of, it.name) }
        val toolCards: () -> List<ModelHit> = { buildList {
                    fun tool(kind: ToolKind, row: ToolRow?, words: String, onInstall: () -> Unit, detail: @Composable () -> String, terms: Int? = null, onDelete: () -> Unit) {
                        if (row != null) add(ModelHit(row.label, "tool $words", row.installed, tool = kind to row) {
                            item { ToolCard(row, busy, onInstall, onCancel, detail = detail(), terms = terms, onDelete = onDelete) }
                        })
                    }
                    tool(ToolKind.MASK, segmenter, "select segment mask", onInstallSegmenter, { stringResource(R.string.segmenter_about) }) { deletingSegmenter = true }
                    tool(ToolKind.MASK, parser, "select mask", onInstallParser, { stringResource(R.string.parser_about) }) { deletingParser = true }
                    tool(ToolKind.POSE_DEPTH, pose, "pose", onInstallPose, { stringResource(R.string.pose_about) }) { deletingPose = true }
                    tool(ToolKind.POST, interp, "ifrnet smooth motion frames fps interpolation video", onInstallInterp, { stringResource(R.string.interp_about) }) { deletingInterp = true }
                    tool(
                        ToolKind.POSE_DEPTH, wholeBody, "dwpose openpose controlnet whole body pose hands face skeleton motion transfer dance",
                        onInstallWholeBody, { stringResource(R.string.whole_body_about) },
                    ) { deletingWholeBody = true }
                    tool(ToolKind.MASK, cutout, "remove background cutout cut out transparent birefnet matte subject", onInstallCutout, { stringResource(R.string.cutout_about) }) { deletingCutout = true }
                    tool(ToolKind.REFERENCE, snapRef, "snapref anima character reference identity face", onInstallSnapRef, { stringResource(R.string.snapref_about) }, R.string.terms_non_commercial) { deletingSnapRef = true }
                    tool(
                        ToolKind.REFERENCE, mossSnapRef, "snapref moss character reference identity face", onInstallMossSnapRef,
                        { stringResource(R.string.snapref_moss_about, mb(com.abrah.nightmare.MossSnapRef.FILE_BYTES)) },
                    ) { deletingMossSnapRef = true }
                    tool(ToolKind.POST, detailer, "adetailer face hand fix", onInstallDetailer, { stringResource(R.string.detailer_about) }) { deletingDetailer = true }
                    tool(ToolKind.POST, filter, "nsfw content filter safety opennsfw", onInstallFilter, { stringResource(R.string.filter_about) }) { deletingFilter = true }
                    for ((type, row) in controlnets) {
                        val ip = type.startsWith(com.abrah.nightmare.IpAdapter.ROW_PREFIX)
                        tool(
                            if (ip) ToolKind.REFERENCE else ToolKind.CONTROLNET, row, "controlnet", { onInstallControlNet(type) },
                            // ⭐ SDXL's need a conversion that kept the feature (GitHub, 2026-10-10:
                            // "downloaded them, the tiles are empty" on a LoRA-only Illustrious).
                            {
                                stringResource(
                                    if (ip) { if ("sdxl_" in type) R.string.ip_about_sdxl else R.string.ip_about }
                                    else com.abrah.nightmare.canvas.controlNetAbout(type),
                                )
                            },
                            com.abrah.nightmare.canvas.controlNetTerms(type),
                        ) { deletingControlNet = type }
                    }
                    tool(ToolKind.POSE_DEPTH, depth, "depth", onInstallDepth, { stringResource(R.string.depth_about) }) { deletingDepth = true }
                    for ((m, row) in describe) tool(
                        ToolKind.PROMPT, row, if (m == com.abrah.nightmare.vlm.PhoneChat) "chat agent qwen" else "describe prompt tags", { onInstallDescribe(m) },
                        {
                            stringResource(
                                when (m) {
                                    com.abrah.nightmare.ImageTagger -> R.string.tagger_about
                                    com.abrah.nightmare.vlm.VisionDescriber -> R.string.describe_vlm_about
                                    com.abrah.nightmare.vlm.PhoneChat -> R.string.chat_model_about
                                    else -> R.string.describe_about
                                },
                            )
                        },
                    ) { deletingDescribe = m }
                    // ⭐ The dice's lists, a card each. ⚠ [busy] is theirs: some hundred kB do not wait for a model's download, only for each other.
                    val listComing = promptLists?.rows.orEmpty().any { it.progress != null }
                    for (list in promptLists?.rows.orEmpty()) {
                        val row = ToolRow(listLabels.getValue(list.family), list.bytes ?: 0L, list.installed, onDisk = list.bytes ?: 0L, progress = list.progress)
                        add(ModelHit(row.label, "tool dice list ${list.family}", row.installed, tool = ToolKind.PROMPT to row) {
                            item {
                                ToolCard(
                                    row, listComing, { promptLists?.onInstall?.invoke(list.family) }, { promptLists?.onCancel?.invoke() },
                                    detail = listOfNotNull(stringResource(R.string.prompt_list_about, list.name), list.count?.let { stringResource(R.string.prompt_list_count, it) }).joinToString(" "),
                                    update = if (list.update) stringResource(R.string.prompt_list_update) else null,
                                ) { deletingList = list.family }
                            }
                        })
                    }
        } }
        // ⭐ LivePortrait is a MODEL with its own tab and a Use, as the upscalers have (the user, 2026-10-21), not a Tools row.
        val faceCards: () -> List<ModelHit> = { buildList {
                    if (livePortrait != null) add(ModelHit(livePortrait.label, "liveportrait face edit smile expression head portrait animate", livePortrait.installed, onDisk = livePortrait.onDisk) {
                        item {
                            AddonCard(
                                title = livePortrait.label,
                                detail = stringResource(R.string.liveportrait_about),
                                installed = livePortrait.installed,
                                sizeBytes = if (livePortrait.installed) livePortrait.onDisk else livePortrait.bytes,
                                busy = busy,
                                progress = livePortrait.progress,
                                onCancel = onCancel,
                                onInstall = onInstallLivePortrait,
                                onDelete = { deletingLivePortrait = true },
                                onUse = onUseLivePortrait,
                            )
                        }
                    })
        } }
        // ⭐ Music is a MODEL with its own tab and a Use, as LivePortrait is (the user, 2026-12-02: "a Music tab for
        // models with the standard card with Use btn, not in tools").
        val musicCards: () -> List<ModelHit> = { buildList {
                    if (music != null) add(ModelHit(music.label, MUSIC_WORDS, music.installed) {
                        item {
                            AddonCard(
                                title = music.label,
                                detail = stringResource(R.string.music_about),
                                note = musicNote(music.onCpu, music.npuWrong, music.cpuOnly),
                                installed = music.installed,
                                sizeBytes = if (music.installed) music.onDisk else music.bytes,
                                busy = busy,
                                progress = music.progress,
                                partial = music.partial,
                                onCancel = onCancel,
                                onInstall = onInstallMusic,
                                onDelete = { deletingMusic = true },
                                onUse = { onUseMusic(com.abrah.nightmare.music.MusicNode.TURBO) },
                                musicRunOn = music.runOn,
                                onMusicRunOn = { musicRunOnFor = music.runOn?.let { Triple(com.abrah.nightmare.music.MusicNode.TURBO, music.label, it) } },
                            )
                        }
                    })
                    if (musicXl != null) add(ModelHit(musicXl.label, MUSIC_WORDS, musicXl.installed) {
                        item {
                            MusicModelCard(
                                musicXl, stringResource(R.string.music_xl_about), busy, onCancel,
                                onInstall = onInstallMusicXl,
                                onDelete = { deletingMusicXl = true },
                                onUse = { onUseMusic(com.abrah.nightmare.music.MusicNode.XL) },
                            )
                        }
                    })
                    if (musicYue != null) add(ModelHit(musicYue.label, MUSIC_WORDS, musicYue.installed) {
                        item {
                            MusicModelCard(
                                musicYue, stringResource(R.string.music_yue_about), busy, onCancel,
                                onInstall = onInstallMusicYue,
                                onDelete = { deletingMusicYue = true },
                                onUse = { onUseMusic(com.abrah.nightmare.music.MusicNode.YUE) },
                                terms = R.string.terms_non_commercial,
                            )
                        }
                    })
                    // ⭐ ACE-Music V1 Flash: its own card, offered only where its NPU route runs (as XL's card).
                    if (musicFlash != null) add(ModelHit(musicFlash.label, MUSIC_WORDS, musicFlash.installed) {
                        item {
                            MusicModelCard(
                                musicFlash, stringResource(R.string.music_flash_about), busy, onCancel,
                                onInstall = onInstallMusicFlash,
                                onDelete = { deletingMusicFlash = true },
                                onUse = { onUseMusic(com.abrah.nightmare.music.MusicNode.FLASH) },
                                terms = FLASH_TERMS,
                            )
                        }
                    })
                    if (musicCover != null) add(ModelHit(musicCover.label, MUSIC_WORDS, musicCover.installed) {
                        item {
                            MusicModelCard(
                                musicCover, stringResource(R.string.music_cover_about), busy, onCancel,
                                onInstall = onInstallMusicCover,
                                onDelete = { deletingMusicCover = true },
                                onUse = { onUseMusic(com.abrah.nightmare.music.MusicNode.YUE) },
                                terms = R.string.terms_non_commercial,
                            )
                        }
                    })
                    // ⭐ Imported music GGUFs (P3): each its own card, as an imported checkpoint is; Use opens the Music flow.
                    for (row in musicImports) add(ModelHit(row.name.removeSuffix(".gguf"), MUSIC_WORDS + " imported " + row.kindLabel, true) {
                        item(key = "music_import_" + row.name) {
                            AddonCard(
                                title = row.name.removeSuffix(".gguf"),
                                detail = stringResource(R.string.music_import_about, row.kindLabel),
                                note = musicNote(row.onCpu, row.npuWrong, row.cpuOnly),
                                installed = true,
                                sizeBytes = row.bytes,
                                busy = busy,
                                progress = null,
                                onCancel = onCancel,
                                onInstall = null,
                                onDelete = { deletingMusicImport = row },
                                // ⚠ An imported YuE2 where YuE2 does not run: no Use, as the shipped one's card ([musicCardOffer]).
                                onUse = { onUseMusic(com.abrah.nightmare.music.MusicImports.idOf(row.name)) }.takeIf { musicCardOffer(row.runs, installed = true).use },
                                musicRunOn = row.runOn,
                                onMusicRunOn = { musicRunOnFor = row.runOn?.let { Triple(com.abrah.nightmare.music.MusicImports.idOf(row.name), row.name.removeSuffix(".gguf"), it) } },
                            )
                        }
                    })
        } }
        val upscalerItems: androidx.compose.foundation.lazy.LazyListScope.(List<UpscalerRow>) -> Unit = { shown ->
                    items(shown, key = { "up_" + it.spec.id }) { row ->
                        UpscalerCard(
                            row, busy, onInstallUpscaler, onCancel,
                            onDelete = { deletingUpscaler = it },
                            onUse = onUseUpscaler,
                        )
                    }
        }
        val mrjItem: androidx.compose.foundation.lazy.LazyListScope.(com.abrah.nightmare.HarnessViewModel.MrjRow) -> Unit = { row ->
            item(key = "mrj_" + row.entry.repo + "/" + row.entry.file) {
                val e = row.entry
                AddonCard(
                    title = e.label,
                    detail = stringResource(R.string.mrj_detail, mrjKindLabel(mrjKindKey(e))),
                    installed = row.installed,
                    partial = row.partial,
                    sizeBytes = e.bytes,
                    busy = busy,
                    progress = row.progress,
                    onCancel = onCancel,
                    onInstall = { onInstallMrj(e) },
                    onDelete = { deletingMrj = e },
                    onUse = if (e.kind == com.abrah.nightmare.MrjCatalog.Kind.UPSCALER) null else ({ onUseMrj(e) }),
                    // ⭐ Gated only when sure; otherwise a warning and the user's call (the user, 2026-12-09).
                    unsupportedNote = when (e.fit) {
                        com.abrah.nightmare.MrjCatalog.Fit.OK -> null
                        com.abrah.nightmare.MrjCatalog.Fit.UNSURE -> stringResource(R.string.mrj_unsure)
                        com.abrah.nightmare.MrjCatalog.Fit.NO -> stringResource(R.string.mrj_no_fit)
                    }.takeUnless { row.installed },
                )
            }
        }
        // ⚠⚠ One list state PER PAGE (`docs/UI.md` §4b): one LazyColumn serves every kind pill and the family
        // page, so a shared state opened Tools scrolled to row 25 of All, with its note off screen.
        // ⭐ Mr.J's list is read when his tab opens; a search needs it too.
        if (mrjRows != null && kind == ModelKind.ALL && query.isNotBlank()) androidx.compose.runtime.LaunchedEffect(Unit) { if (mrjRows.isEmpty()) onLoadMrj(false) }
        // ⭐ His tab leaving the screen (another tab, a family or the Music page, Flows or Results, Models closed) is told
        // once, here. ⚠ Not from the list's header item: that leaves composition each time it scrolls away, which is how
        // the "could not refresh" sentence was lost (review round 3, second reading). ⚠ Not a rotation: the tab comes back.
        if (fp == null && !musicPage && kind == ModelKind.MRJ && mrjRows != null) {
            val leave by androidx.compose.runtime.rememberUpdatedState(onLeaveMrj)
            val activity = activityOf(androidx.compose.ui.platform.LocalContext.current)
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { if (activity?.isChangingConfigurations != true) leave() }
            }
        }
        val upscalerNames = upscalers.associate { u -> u.spec.id to (u.spec.labelRes?.let { stringResource(it) } ?: u.spec.label) }
        // ⭐ Is there a newer list? Asked as the Tools tab opens. ⚠ Not in a card's own item: that is new each time it scrolls back in.
        if (promptLists != null && fp == null && !musicPage && kind == ModelKind.TOOLS) androidx.compose.runtime.LaunchedEffect(Unit) { promptLists.onLook() }
        val listState = remember(kind, fp, musicPage) { androidx.compose.foundation.lazy.LazyListState() }
        LazyColumn(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalSheetTail.current),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                musicPage -> {
                    item {
                        PageHeader(
                            kindLabel(ModelKind.MUSIC), stringResource(R.string.mb_models_count, musicCount),
                            MaterialTheme.colorScheme.tertiary, null,
                        ) { musicPage = false }
                    }
                    musicCards().forEach { it.show(this) }
                    item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 16.dp)) }
                }
                fp == null && kind == ModelKind.TOOLS -> {
                    val tools = toolCards()
                    val counts = toolCounts(tools)
                    // ⚠ Its last tool may just have been deleted, and the category with it.
                    val picked = toolKind.takeIf { k -> counts.any { it.first == k } } ?: ToolKind.ALL
                    // ⚠ Only when there is a choice to make, as the family page's sub-chips.
                    if (counts.size > 2) item { ToolKindMenu(counts, picked) { toolKind = it } }
                    toolsOf(tools, picked).forEach { it.show(this) }
                }
                fp == null && kind == ModelKind.UPSCALE -> {
                    upscalerItems(upscalers)
                }
                fp == null && kind == ModelKind.FACES -> {
                    faceCards().forEach { it.show(this) }
                }
                fp == null && kind == ModelKind.MRJ && mrjRows != null -> {
                    item {
                        androidx.compose.runtime.LaunchedEffect(Unit) { onLoadMrj(false) }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.mrj_note),
                                style = NoteTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (mrjStatus != null) {
                                Text(
                                    if (mrjStatus == "loading") stringResource(R.string.mrj_loading)
                                    else stringResource(R.string.mrj_failed, mrjStatus),
                                    style = NoteTextStyle,
                                )
                            }
                            // ⭐ After a Refresh that failed, never before: the list looked refreshed (the user, 2026-12-24).
                            else if (mrjStale) Text(stringResource(R.string.mrj_stale), style = NoteTextStyle)
                            StudioTextButton(onClick = { onLoadMrj(true) }) { Text(stringResource(R.string.mrj_refresh)) }
                        }
                    }
                    // ⭐ Finding a model in his list (the user, 2026-12-09): search, kind chips, installed / not, fits this
                    // phone, and four sorts (Newest first by default). The LoRA library's controls: SearchBox, PillMenu, Pill.
                    val kinds = mrjRows.map { mrjKindKey(it.entry) }.distinct().sortedBy { mrjKindOrder(it) }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SearchBox(mrjQuery, { mrjQuery = it }, hint = stringResource(R.string.mrj_search_hint))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                PillMenu(MrjSort.entries, mrjSort, { stringResource(it.label) }) { mrjSort = it }
                                Row(
                                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Pill(stringResource(R.string.lora_base_all), mrjKind == null) { mrjKind = null }
                                    for (k in kinds) Pill(mrjKindLabel(k), mrjKind == k) { mrjKind = if (mrjKind == k) null else k }
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Pill(stringResource(R.string.mrj_installed), mrjInstalled == true) {
                                    mrjInstalled = if (mrjInstalled == true) null else true
                                }
                                Pill(stringResource(R.string.mrj_not_installed), mrjInstalled == false) {
                                    mrjInstalled = if (mrjInstalled == false) null else false
                                }
                                Pill(stringResource(R.string.mrj_fits), mrjFits) { mrjFits = !mrjFits }
                            }
                        }
                    }
                    val shown = mrjFilter(mrjRows, mrjQuery, mrjKind, mrjInstalled, mrjFits, mrjSort)
                    if (shown.isEmpty()) item {
                        Text(
                            stringResource(R.string.mb_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    var lastKind: String? = null
                    for (row in shown) {
                        val k = mrjKindKey(row.entry)
                        if (mrjSort == MrjSort.KIND && k != lastKind) {
                            lastKind = k
                            item(key = "mrjh_$k") { SectionHeader(mrjKindLabel(k)) }
                        }
                        mrjItem(row)
                    }
                }
                fp == null && kind == ModelKind.MUSIC -> {
                    musicCards().forEach { it.show(this) }
                }
                else -> {
                    val subs = SubKind.entries.filter { s ->
                        s == SubKind.ALL || rows.any { it.spec.family.page() == fp && matchesSub(it.spec, s) }
                    }
                    // ⚠ The last model of the chosen kind may just have been deleted, and its chip with it (audit A13-9).
                    val subNow = subShown(sub, subs)
                    if (fp == null) {
                        val menu: @Composable () -> Unit = {
                            FamilyMenu(families.map { f -> f to pageCount(f) }, musicCount, { musicPage = true }) {
                                familyPage = it
                                sub = SubKind.ALL
                            }
                        }
                        // ⭐ On one line where the window is short.
                        if (head != null) item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                SearchBox(query, { query = it }, Modifier.weight(1.4f))
                                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { menu() }
                            }
                        } else {
                            item { SearchBox(query, { query = it }) }
                            item { menu() }
                        }
                    } else {
                        item {
                            FamilyHeader(fp, pageCount(fp), familyNote(fp), familyFreeGb(fp)?.let { stringResource(R.string.mb_family_free, it) }) { familyPage = null }
                        }
                        // ⚠ Sub-chips only when there is a choice to make.
                        if (subs.size > 2) item { PillRow(subs, subNow, { subLabel(it) }) { sub = it } }
                    }
                    // ⭐ The Wan page: the video tab's cards for the Wan models, each with its own Use.
                    if (fp == Family.WAN) {
                        videoModelItems(
                            null, busy, {}, onCancel, {}, {},
                            wanOnly, onInstall, { deleting = it }, onUseWan, showNote = false, onRunOnWan = { runOnFor = it },
                        )
                        return@LazyColumn
                    }
                    // ⭐ The MiniMax H3 page: its video models, then H3 Image below.
                    if (fp == Family.H3IMAGE && h3Videos.isNotEmpty()) {
                        videoModelItems(
                            null, busy, {}, onCancel, {}, {},
                            h3Videos, onInstall, { deleting = it }, onUseWan, showNote = false, onRunOnWan = { runOnFor = it },
                        )
                    }
                    // ⭐ The Anima page in two parts, DiT first (the user, 2026-10-14).
                    val groups: List<Pair<Int?, List<ModelRow>>> = if (fp == Family.ANIMA_DIT) {
                        listOf(
                            R.string.models_section_anima_dit to rows.filter { it.spec.family == Family.ANIMA_DIT },
                            R.string.models_section_anima_qnn to rows.filter { it.spec.family == Family.ANIMA },
                        ).filter { it.second.isNotEmpty() }
                    } else listOf(null to rows)
                    // ⭐⭐ A search is ONE list, best match first, whatever kind of card each is ([searchHits]; the user,
                    // 2026-12-22). In All it reaches every tab (#6288); under another chip, that chip's checkpoints.
                    if (fp == null && query.isNotBlank()) {
                        val card: @Composable (ModelRow) -> Unit = { row ->
                            ModelCardV2(row, busy, onInstall, onCancel, { deleting = it }, onSelect, onRename = { renaming = it }, onTestNpu = onTestNpu, onToggleSpeed = onToggleSpeed, onRunOn = { runOnFor = it }, why = null)
                        }
                        fun checkpoint(row: ModelRow) = ModelHit(row.name ?: row.spec.label, typeWords(row.spec), row.installed || row.spec.isCustom) {
                            item(key = "s_" + row.spec.id) { card(row) }
                        }
                        fun wan(row: ModelRow) = ModelHit(row.spec.label, typeWords(row.spec) + " video motion", row.installed) {
                            videoModelItems(null, busy, {}, onCancel, {}, {}, listOf(row), onInstall, { deleting = it }, onUseWan, showNote = false, onRunOnWan = { runOnFor = it })
                        }
                        val all = kind == ModelKind.ALL
                        val mine = rows.filter { matchesKind(it.spec, kind) }
                        val films = if (all) wans else emptyList()
                        val hits = searchHits(buildList {
                            mine.filterNot { it.unsupported() }.mapTo(this) { checkpoint(it) }
                            if (!all) return@buildList
                            films.filterNot { it.unsupported() }.mapTo(this) { wan(it) }
                            if (video != null) add(ModelHit("Neodragon", "video text image", video.complete) {
                                videoModelItems(
                                    video, busy, onInstallVideo, onCancel, onConfirmDelete = { deletingVideo = true }, onUse = onUseVideo,
                                    wans = emptyList(), onInstallWan = onInstall, onDeleteWan = { deleting = it }, onUseWan = onUseWan, showNote = false, onRunOnWan = { runOnFor = it },
                                )
                            })
                            addAll(musicCards())
                            upscalers.mapTo(this) { u ->
                                ModelHit(upscalerNames[u.spec.id] ?: u.spec.label, u.spec.label + " upscale upscaler", u.installed) { upscalerItems(listOf(u)) }
                            }
                            addAll(faceCards())
                            addAll(toolCards())
                            // ⚠ One already here is an import or an upscaler above: listed once. As on his tab, none this chip cannot run.
                            val have = rows.map { it.spec.id }.toSet() + upscalers.map { it.spec.id }
                            mrjRows.orEmpty().filter { it.entry.id !in have && (it.installed || it.partial || it.entry.fit != com.abrah.nightmare.MrjCatalog.Fit.NO) }.mapTo(this) { r ->
                                val e = r.entry
                                val up = e.kind == com.abrah.nightmare.MrjCatalog.Kind.UPSCALER
                                ModelHit(e.label, "mr.j mrj " + e.file + (if (up) " upscale upscaler" else " " + mrjKindKey(e)), r.installed) { mrjItem(r) }
                            }
                        }, query)
                        for (h in hits) h.show(this)
                        val not = searchHits((mine + films).filter { it.unsupported() }.map { if (it in films) wan(it) else checkpoint(it) }, query)
                        if (not.isNotEmpty()) {
                            item {
                                SectionHeader(
                                    stringResource(R.string.mb_section_unsupported, not.size),
                                    collapsed = !showUnsupported,
                                ) { showUnsupported = !showUnsupported }
                            }
                            if (showUnsupported) for (h in not) h.show(this)
                        }
                        if (hits.isEmpty() && not.isEmpty()) item {
                            Text(
                                stringResource(R.string.mb_no_match),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 16.dp)) }
                        return@LazyColumn
                    }
                    for ((gi, group) in groups.withIndex()) {
                    val (heading, groupRows) = group
                    val sec = sectionsOf(
                        groupRows,
                        if (fp == null) kind else ModelKind.ALL,
                        "",
                        fp,
                        if (fp == null) SubKind.ALL else subNow,
                    )
                    if (heading != null) {
                        item(key = "g_$gi") {
                            Text(
                                stringResource(heading),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = if (gi == 0) 0.dp else 12.dp),
                            )
                        }
                    }
                    val card: @Composable (ModelRow, String?) -> Unit = { row, why ->
                        ModelCardV2(row, busy, onInstall, onCancel, { deleting = it }, onSelect, onRename = { renaming = it }, onTestNpu = onTestNpu, onToggleSpeed = onToggleSpeed, onRunOn = { runOnFor = it }, why = why)
                    }
                    // ⭐ All lists the video models too, inside the same three sections as the checkpoints (the user,
                    // 2026-10-24: "video models should show in All"): an installed Wan sits with the installed models,
                    // not 46 cards down. Drawn with the Video tab's own cards ([videoModelItems]), after the
                    // checkpoints of each section. ⚠ Neodragon only once installed or passed by the canary: the canary
                    // brings the QNN backend up, so it stays on the Video tab, the place 8 GB is about to be spent.
                    val allVideo = fp == null && kind == ModelKind.ALL && gi == 0
                    val neo = video?.takeIf { allVideo && (it.complete || it.supported == true) }
                    val neoIn = neo?.takeIf { it.complete }
                    val neoOut = neo?.takeIf { !it.complete }
                    val wansIn = if (allVideo) wans.filter { it.installed } else emptyList()
                    val wansOut = if (allVideo) wans.filter { !it.installed && it.build != null } else emptyList()
                    val wansNo = if (allVideo) wans.filter { !it.installed && it.build == null } else emptyList()
                    fun androidx.compose.foundation.lazy.LazyListScope.videoPart(n: VideoRow?, w: List<ModelRow>, why: (@Composable (ModelRow) -> String)? = null) {
                        if (n != null || w.isNotEmpty()) videoModelItems(
                            n, busy, onInstallVideo, onCancel,
                            onConfirmDelete = { deletingVideo = true }, onUse = onUseVideo,
                            wans = w, onInstallWan = onInstall, onDeleteWan = { deleting = it }, onUseWan = onUseWan, onRunOnWan = { runOnFor = it },
                            showNote = false, why = why,
                        )
                    }
                    // ⭐ Recommended (the user, 2026-12-22): only All with no search, and out of Available, so nothing is
                    // listed twice.
                    val rec = if (allVideo) recommendedRows(recommended, rows + wans) else emptyList()
                    val recRows = rec.map { it.second }.toSet()
                    // ⭐ A model being downloaded sits in its own section above Installed (the user, 2026-12-09), out of
                    // Available, so the bar is the first thing on the list; it moves to Installed when it lands.
                    val dlRows = sec.available.filter { it.progress != null }
                    val dlWans = wansOut.filter { it.progress != null }
                    val availRows = sec.available - dlRows.toSet() - recRows
                    val availWans = wansOut - dlWans.toSet() - recRows
                    val nIn = sec.installed.size + wansIn.size + (if (neoIn != null) 1 else 0)
                    val nOut = availRows.size + availWans.size + (if (neoOut != null) 1 else 0)
                    val nNo = sec.unsupported.size + wansNo.size
                    if (dlRows.isNotEmpty() || dlWans.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.mb_section_downloading)) }
                        items(dlRows, key = { "d_" + it.spec.id }) { card(it, null) }
                        videoPart(null, dlWans)
                    }
                    val toolsIn = if (!allVideo) emptyList() else installedTools(toolCards()) + faceCards().filter { it.installed } +
                        upscalers.filter { it.installed }.map { u ->
                            ModelHit(upscalerNames[u.spec.id] ?: u.spec.label, "", true, onDisk = u.onDisk) { upscalerItems(listOf(u)) }
                        }
                    // ⭐ One sort for both (the user, 2026-12-28), on the first of their headers and only where there is something to sort.
                    val sorter: (@Composable () -> Unit)? = if (nIn < 2 && toolsIn.size < 2) null else ({
                        PillMenu(InstalledSort.entries, installedSort, { stringResource(it.label) }) { installedSort = it }
                    })
                    if (nIn > 0) {
                        item { SectionHeader(stringResource(R.string.mb_section_installed, nIn), trailing = sorter) }
                        // ⚠ The checkpoints and the video models are one list by size, each still drawn as its own card.
                        val cards = buildList<Pair<Long, androidx.compose.foundation.lazy.LazyListScope.() -> Unit>> {
                            for (row in sec.installed) add((row.shownBytes() ?: 0L) to { item(key = "i_" + row.spec.id) { card(row, null) } })
                            if (neoIn != null) add(neoIn.installedBytes to { videoPart(neoIn, emptyList()) })
                            for (wan in wansIn) add(wan.onDisk to { videoPart(null, listOf(wan)) })
                        }
                        for ((_, show) in installedSort.of(cards) { it.first }) show(this)
                    }
                    // ⭐ The tools on this phone, closed under Installed (the user, 2026-12-28: "people will delete models and the
                    // tools stay behind"). ⚠ Outside the block above: with every model gone they are all that is left.
                    // ⭐ …and the upscalers and LivePortrait: they keep their own tabs, and left on the phone nobody saw them here.
                    if (toolsIn.isNotEmpty()) {
                        item {
                            SectionHeader(
                                stringResource(R.string.mb_section_tools, toolsIn.size, addonSize(toolBytes(toolsIn))),
                                collapsed = !showTools,
                                onToggle = { showTools = !showTools },
                                trailing = sorter.takeIf { nIn == 0 },
                            )
                        }
                        if (showTools) installedSort.of(toolsIn) { it.shownBytes() }.forEach { it.show(this) }
                    }
                    if (rec.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.mb_section_recommended)) }
                        for ((pick, row) in rec) {
                            if (row.spec.family == Family.WAN) videoPart(null, listOf(row)) { whyText(pick, it, caps) }
                            else item(key = "r_" + row.spec.id) { card(row, whyText(pick, row, caps)) }
                        }
                    }
                    if (nOut > 0) {
                        item { SectionHeader(stringResource(R.string.mb_section_available, nOut)) }
                        items(availRows, key = { "a_" + it.spec.id }) { card(it, null) }
                        videoPart(neoOut, availWans)
                    }
                    // ⭐ Music in All (the user, 2026-12-22): its cards as its own tab draws them, installed or not.
                    if (allVideo && musicCount > 0) {
                        item { SectionHeader(kindLabel(ModelKind.MUSIC)) }
                        musicCards().forEach { it.show(this) }
                    }
                    if (nNo > 0) {
                        item {
                            SectionHeader(
                                stringResource(R.string.mb_section_unsupported, nNo),
                                collapsed = !showUnsupported,
                            ) { showUnsupported = !showUnsupported }
                        }
                        if (showUnsupported) {
                            items(sec.unsupported, key = { "u_" + it.spec.id }) { card(it, null) }
                            videoPart(null, wansNo)
                        }
                    }
                    if (sec.isEmpty && groups.size == 1) {
                        item {
                            Text(
                                stringResource(R.string.mb_no_match),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    }
                    }
                    item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 16.dp)) }
                }
            }
        }
        }
    }

    if (importOpen && onImportFile != null) ImportDialog(onDismiss = onCloseImport, onChoose = onImportFile, onFindOnline = onFindCheckpoint)
    if (familyAsk) FamilyAskDialog(onAnswerFamily)

    // ⚠ All three kinds of model ask through [ConfirmDelete] — one dialog, one
    // verb, one pair of buttons (`docs/UI.md` §8.2). They shipped as three
    // copies with two dismiss labels and two confirm styles.
    // ⚠ Audit A13-1: a Mr.J model went on the tap, with nothing said when it was the model in use.
    deletingMrj?.let { e ->
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, e.label),
            body = stringResource(R.string.models_delete_downloaded_body, mb(e.bytes), mb(e.bytes)),
            onConfirm = { onDeleteMrj(e) },
            onDismiss = { deletingMrj = null },
        )
    }

    deletingUpscaler?.let { spec ->
        val row = upscalers.firstOrNull { it.spec.id == spec.id }
        val label = spec.labelRes?.let { stringResource(it) } ?: spec.label
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, label),
            body = stringResource(
                R.string.models_delete_upscaler_body,
                mb(row?.onDisk ?: 0L), mb(row?.build?.bytes ?: 0L),
            ),
            onConfirm = { onDeleteUpscaler(spec) },
            onDismiss = { deletingUpscaler = null },
        )
    }

    if (deletingParser && parser != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, parser.label),
            body = stringResource(R.string.models_delete_parser_body, mb(parser.onDisk), mb(parser.bytes)),
            onConfirm = onDeleteParser,
            onDismiss = { deletingParser = false },
        )
    }

    deletingControlNet?.let { type ->
        controlnets[type]?.let { row ->
            ConfirmDelete(
                title = stringResource(R.string.models_delete_title, row.label),
                body = if (type.startsWith(com.abrah.nightmare.IpAdapter.ROW_PREFIX)) {
                    stringResource(R.string.models_delete_ip_adapter_body)
                } else if (com.abrah.nightmare.ControlNetCatalog.entry(type)?.family == com.abrah.nightmare.Family.ANIMA_DIT) {
                    stringResource(R.string.models_delete_anima_net_body, mb(row.onDisk), mb(row.bytes))
                } else {
                    stringResource(R.string.models_delete_controlnet_body, mb(row.onDisk), mb(row.bytes), type)
                },
                onConfirm = { onDeleteControlNet(type) },
                onDismiss = { deletingControlNet = null },
            )
        }
    }

    deletingDescribe?.let { m ->
        describe[m]?.let { row ->
            ConfirmDelete(
                title = stringResource(R.string.models_delete_title, row.label),
                body = stringResource(R.string.models_delete_describe_body, mb(row.onDisk), mb(row.bytes)),
                onConfirm = { onDeleteDescribe(m) },
                onDismiss = { deletingDescribe = null },
            )
        }
    }

    promptLists?.rows?.firstOrNull { it.family == deletingList && it.installed }?.let { list ->
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, stringResource(R.string.prompt_list_of, list.name)),
            body = stringResource(R.string.prompt_list_delete_body, addonSize(list.bytes ?: 0L)),
            onConfirm = { promptLists?.onDelete?.invoke(list.family) },
            onDismiss = { deletingList = null },
        )
    }

    if (deletingDepth && depth != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, depth.label),
            body = stringResource(R.string.models_delete_depth_body, mb(depth.onDisk), mb(depth.bytes)),
            onConfirm = onDeleteDepth,
            onDismiss = { deletingDepth = false },
        )
    }

    if (deletingLivePortrait && livePortrait != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, livePortrait.label),
            body = stringResource(R.string.models_delete_liveportrait_body, mb(livePortrait.onDisk), mb(livePortrait.bytes)),
            onConfirm = onDeleteLivePortrait,
            onDismiss = { deletingLivePortrait = false },
        )
    }

    if (deletingFilter && filter != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, filter.label),
            body = stringResource(R.string.models_delete_filter_body, mb(filter.onDisk), mb(filter.bytes)),
            onConfirm = onDeleteFilter,
            onDismiss = { deletingFilter = false },
        )
    }

    if (deletingDetailer && detailer != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, detailer.label),
            body = stringResource(R.string.models_delete_detailer_body, mb(detailer.onDisk), mb(detailer.bytes)),
            onConfirm = onDeleteDetailer,
            onDismiss = { deletingDetailer = false },
        )
    }

    if (deletingPose && pose != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, pose.label),
            body = stringResource(R.string.models_delete_pose_body, mb(pose.onDisk), mb(pose.bytes)),
            onConfirm = onDeletePose,
            onDismiss = { deletingPose = false },
        )
    }

    if (deletingInterp && interp != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, interp.label),
            body = stringResource(R.string.models_delete_interp_body, mb(interp.onDisk), mb(interp.bytes)),
            onConfirm = onDeleteInterp,
            onDismiss = { deletingInterp = false },
        )
    }

    if (deletingMusic && music != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, music.label),
            body = stringResource(R.string.models_delete_music_body, mb(music.onDisk), mb(music.bytes)),
            onConfirm = onDeleteMusic,
            onDismiss = { deletingMusic = false },
        )
    }

    deletingMusicImport?.let { row ->
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, row.name.removeSuffix(".gguf")),
            body = stringResource(R.string.music_import_delete_body, mb(row.bytes)),
            onConfirm = { onDeleteMusicImport(row.name) },
            onDismiss = { deletingMusicImport = null },
        )
    }

    if (deletingMusicCover && musicCover != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, musicCover.label),
            body = stringResource(R.string.models_delete_music_body, mb(musicCover.onDisk), mb(musicCover.bytes)),
            onConfirm = onDeleteMusicCover,
            onDismiss = { deletingMusicCover = false },
        )
    }

    if (deletingMusicFlash && musicFlash != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, musicFlash.label),
            body = stringResource(R.string.models_delete_music_body, mb(musicFlash.onDisk), mb(musicFlash.bytes)),
            onConfirm = onDeleteMusicFlash,
            onDismiss = { deletingMusicFlash = false },
        )
    }

    if (deletingMusicYue && musicYue != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, musicYue.label),
            body = stringResource(R.string.models_delete_music_body, mb(musicYue.onDisk), mb(musicYue.bytes)),
            onConfirm = onDeleteMusicYue,
            onDismiss = { deletingMusicYue = false },
        )
    }

    if (deletingMusicXl && musicXl != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, musicXl.label),
            body = stringResource(R.string.models_delete_music_body, mb(musicXl.onDisk), mb(musicXl.bytes)),
            onConfirm = onDeleteMusicXl,
            onDismiss = { deletingMusicXl = false },
        )
    }

    if (deletingWholeBody && wholeBody != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, wholeBody.label),
            body = stringResource(R.string.models_delete_whole_body_body, mb(wholeBody.onDisk), mb(wholeBody.bytes)),
            onConfirm = onDeleteWholeBody,
            onDismiss = { deletingWholeBody = false },
        )
    }

    if (deletingCutout && cutout != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, cutout.label),
            body = stringResource(R.string.models_delete_cutout_body, mb(cutout.onDisk), mb(cutout.bytes)),
            onConfirm = onDeleteCutout,
            onDismiss = { deletingCutout = false },
        )
    }

    if (deletingSnapRef && snapRef != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, snapRef.label),
            body = stringResource(R.string.models_delete_snapref_body, mb(snapRef.onDisk), mb(snapRef.bytes)),
            onConfirm = onDeleteSnapRef,
            onDismiss = { deletingSnapRef = false },
        )
    }

    if (deletingMossSnapRef && mossSnapRef != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, mossSnapRef.label),
            body = stringResource(R.string.models_delete_snapref_moss_body, mb(mossSnapRef.onDisk), mb(mossSnapRef.bytes)),
            onConfirm = onDeleteMossSnapRef,
            onDismiss = { deletingMossSnapRef = false },
        )
    }

    if (deletingSegmenter && segmenter != null) {
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, segmenter.label),
            body = stringResource(R.string.models_delete_segmenter_body, mb(segmenter.onDisk), mb(segmenter.bytes)),
            onConfirm = onDeleteSegmenter,
            onDismiss = { deletingSegmenter = false },
        )
    }

    if (deletingVideo && video != null) {
        ConfirmDelete(
            title = stringResource(R.string.video_delete_title),
            // ⚠⚠ The number is the whole point of the dialog. "Frees 8198 MB"
            // and "getting it back is an 8198 MB download" are the same figure
            // said twice on purpose — the second is the one that stops the tap.
            body = stringResource(
                R.string.video_delete_body,
                mb(video.installedBytes), mb(video.totalBytes),
            ),
            onConfirm = onDeleteVideo,
            onDismiss = { deletingVideo = false },
        )
    }

    // ⭐⭐ A confirm before a delete that costs a ~1 GB re-download on a mobile
    // plan. ⚠ The button sat next to "use", enabled, one tap from gone -- and
    // deleting the SELECTED model also moves the selection, so a mis-tap changed
    // what every node in every graph would render with.
    renaming?.let { spec ->
        // ⭐ The flows' own name dialog: one "type a name" in the app.
        NameDialog(
            title = stringResource(R.string.models_rename_title),
            initial = spec.label,
            confirm = stringResource(R.string.flows_rename),
            onDismiss = { renaming = null },
            onConfirm = { name -> onRename(spec, name); renaming = null },
        )
    }
    runOnFor?.let { spec -> RunOnDialog(spec, onPick = { onRunOn(spec, it) }, onDecoder = { onDecoder(spec, it) }, onDismiss = { runOnFor = null }) }
    musicRunOnFor?.let { (model, label, pick) -> MusicRunOnDialog(label, pick, onPick = { onRunOnMusic(model, it) }, onDismiss = { musicRunOnFor = null }) }
    deleting?.let { spec ->
        val row = rows.firstOrNull { it.spec.id == spec.id } ?: wans.firstOrNull { it.spec.id == spec.id }
        // ⭐ TG-023: files another model reads by reference stay (they move to it); said before the Delete.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val kept by androidx.compose.runtime.produceState(emptyList<com.abrah.nightmare.SharedFiles.Kept>(), spec.id) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { com.abrah.nightmare.MossModes.all(spec).flatMap { com.abrah.nightmare.SharedFiles.wouldKeep(com.abrah.nightmare.ModelCatalog.root(ctx), it.dir(ctx)) } }.getOrDefault(emptyList())
            }
        }
        val keptLine = if (kept.isEmpty()) "" else "\n\n" + stringResource(
            R.string.models_delete_kept,
            String.format(java.util.Locale.ROOT, "%.1f GB", kept.sumOf { it.bytes } / 1e9),
            kept.flatMap { it.by }.distinct().joinToString { id -> com.abrah.nightmare.ModelCatalog.byId(id)?.label ?: id },
        )
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, row?.name ?: spec.label),
            body = run {
                val bytes = backBytes(row, spec)
                val custom = spec.isCustom || bytes == null
                stringResource(
                    when {
                        custom && row?.selected == true -> R.string.models_delete_custom_selected_body
                        custom -> R.string.models_delete_custom_body
                        row?.selected == true -> R.string.models_delete_downloaded_selected_body
                        else -> R.string.models_delete_downloaded_body
                    },
                    mb(row?.onDisk ?: 0L), mb(bytes ?: 0L),
                ) + keptLine
            },
            onConfirm = { onDelete(spec) },
            onDismiss = { deleting = null },
        )
    }
}

/** ⚠ Pure: the download that brings [spec] back. MOSS's card stands for every mode, and Delete takes them all: what they hold together. */
internal fun backBytes(row: ModelRow?, spec: com.abrah.nightmare.ModelSpec): Long? {
    val one = row?.build?.bytes ?: spec.best?.bytes ?: return null
    return if (com.abrah.nightmare.MossModes.groupOf(spec.id) == null) one else maxOf(one, row?.onDisk ?: 0L)
}

/**
 * ⚠ Pure: the GB free an install of [family] takes, where that is more than its cards' download size (it unpacks or converts
 * beside the download). The numbers are [familyNote]'s, which went behind the (i): this one stays on the page.
 */
internal fun familyFreeGb(family: Family): String? = when (family) {
    Family.ANIMA -> "9"
    Family.ANIMA_DIT, Family.SDXL -> "7.5"
    else -> null
}

/**
 * ⭐ What a family page's (i) says — sizes, chips, speed — the line
 * each family TAB used to open with, said BEFORE gigabytes are downloaded.
 */
@Composable
private fun familyNote(family: Family): String = stringResource(familyNoteRes(family))

internal fun familyNoteRes(family: Family): Int = when (family) {
        Family.SD15 -> R.string.models_family_sd15
        // ⭐ Two defaults, or any conversion of your own.
        Family.SD15_SWAP -> R.string.models_family_sd15_swap
        // ⭐ Two defaults since 2026-10-05, or any conversion of your own.
        Family.SDXL_SWAP -> R.string.models_family_sdxl_swap
        // ⚠ Measured 2026-09-16 on an 11.4 GB phone: 6.4 s a
        // step, and killed by Android while other apps were
        // in use. Said here, before 4 GB is downloaded.
        Family.ANIMA -> R.string.models_family_anima
        // ⚠ Plain files straight into place, so no unpack
        // headroom. 8 Gen 3 takes the GGUF builds ([ModelCatalog.DIT_GGML_MIN_ARCH]).
        // ⚠ Klein 9B is 10.7 GB and streams its text
        // encoder from disk, so it is the slower of the two.
        Family.FLUX2 -> R.string.models_family_flux2
        // ⚠⚠ Said before 8.8 GB is downloaded: upstream's own
        // build crashes on the dev phone (8 Elite), and works
        // on some 8 Elite Gen 5 phones (the user, 2026-09-19).
        Family.ZIMAGE -> R.string.models_family_zimage
        // ⚠ 10.8 GB on disk against a 12 GB phone: it loads one
        // part at a time, so it is slower than FLUX.2.
        Family.QWEN21 -> R.string.models_family_qwen
        // ⚠ Loads one part at a time like Qwen (all=disk).
        // Not an edit model: the fork's own edits fail.
        Family.KREA2 -> R.string.models_family_krea
        // ⚠ The 4.2 GB download and the converted 2.3 GB are on disk at once.
        Family.ANIMA_DIT -> R.string.models_family_animadit
        // ⚠ Its 9B text encoder makes it a 10 GB download, and it is slow: measured times, said up front.
        Family.MOSS -> R.string.models_family_moss
        // ⚠ The same shape as MOSS: a 10.5 GB download (an 8B encoder) and minutes a picture, said up front.
        Family.IDEOGRAM -> R.string.models_family_ideogram
        Family.IDEOGRAM46 -> R.string.models_family_ideogram46
        // ⚠ Krea 2's encoder beside a 3.5 GB DiT: a 6.2 GB download, measured times said up front.
        Family.FLUX3 -> R.string.models_family_flux3
        Family.FLUX1 -> R.string.models_family_flux1
        Family.H3IMAGE -> R.string.models_family_h3image
        // ⚠ An editor: it needs a picture wired in, said up front.
        Family.FIBO2 -> R.string.models_family_fibo2
        // ⚠ The free-space figure is the one that surprises:
        // the archive and its unpacked copy are both on disk
        // at once, so a 3.5 GB download needs ~7.5 GB free.
        Family.SDXL -> R.string.models_family_other
        // ⚠ Plain files straight into place, so nothing about unpacking.
        Family.WAN -> R.string.models_family_wan
        else -> R.string.models_family_other
}

/**
 * ⭐⭐⭐ ONE row for every downloadable thing — checkpoint, upscaler, video.
 *
 * ⚠⚠ There were three hand-built cards and they had drifted exactly the way
 * `docs/ARCHITECTURE.md` §5.6 says two lookups will: a checkpoint's progress
 * read "downloading <its own name>" with no bytes, an upscaler's read nothing
 * at all, and only the video card counted bytes in flight. The design review,
 * 2026-09-15 — `docs/UI.md` §8.1 is the shape, and this is the only thing that
 * draws it.
 *
 * ⚠ Only [status], [detail] and [action] vary by kind. Progress is drawn HERE,
 * from the one [ModelInstaller.Progress], so the three cannot disagree again.
 */
@Composable
internal fun DownloadCard(
    title: String,
    /** ⚠ In use — the one fact that also changes the card's colour and weight. */
    emphasised: Boolean,
    status: String,
    detail: String,
    progress: ModelInstaller.Progress?,
    action: @Composable () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (emphasised) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(12.dp)) {
        // ⚠⚠⚠ **Buttons UNDER the text on a narrow card.** At 320dp the
        // Delete + Use pair (~180dp) left the name and details a column a few
        // words wide — "installed · / 8198 MB / Text and / image to…" — the
        // whole card read as a stack of fragments (`NarrowSweep`, 2026-09-23).
        // ⚠ Measured on the CARD's width, so a 384dp phone keeps them beside.
        val stacked = maxWidth < 320.dp
        val details: @Composable () -> Unit = {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (emphasised) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(
                        // ⚠⚠⚠ While fetching, the LIVE byte count (`docs/UI.md`
                        // §7.6) — never a figure of completed files, which froze
                        // at 295 MB for twenty minutes on the video row.
                        if (progress != null && progress.total > 0) {
                            sizeOfTotal(progress.done, progress.total)
                        } else {
                            status
                        },
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(detail, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column {
            if (stacked) {
                details()
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) { action() }
            } else Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // ⚠⚠ `padding(end = 12.dp)` — with `SpaceBetween` and a weighted
                // column there is NOTHING between the longest line of text and
                // the button beside it, so a title or a detail line that runs
                // the full width ends up touching it. Reported 2026-09-22:
                // *"give more room to the left of the btn, the text is
                // basically touching the border"*. The gap belongs to the text
                // column rather than to a Spacer, or a short line would push
                // the button inwards.
                Column(Modifier.weight(1f).padding(end = 12.dp)) { details() }
                action()
            }
            if (progress != null) {
                // ⚠ Indeterminate while the total is unknown — an unzip. A bar
                // parked at 100% through a minute of unpacking reads as a hang.
                if (progress.total > 0) {
                    StudioLinearProgress(
                        { progress.fraction },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                } else {
                    StudioLinearProgress(null, Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                // ⭐ The phase under the bar: which file, or "extracting".
                Text(com.abrah.nightmare.phaseText(androidx.compose.ui.platform.LocalContext.current, progress.phase), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        }
    }
}

/** ⚠ Fields on a status or detail line are joined by ONE separator (§8.1). */
private fun fields(vararg parts: String?): String = parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")

/**
 * ⭐⭐ The video models, as one row on their own tab.
 *
 * ⚠⚠ **Bytes, not files.** "12 of 13" reads as nearly done when the absent
 * one is 1.5 GB of 8.5, and the bytes are what the user is actually waiting
 * for.
 */
@Composable
private fun VideoModelsTab(
    /** ⚠ Null when the canary hid Neodragon ([com.abrah.nightmare.npu.VideoGate]); Wan may still show. */
    row: VideoRow?,
    busy: Boolean,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    /** ⚠ ASKS first — see [deletingVideo]. Never deletes on the tap. */
    onConfirmDelete: () -> Unit,
    onProbe: () -> Unit,
    /**
     * ⭐⭐ **Use — open a flow that uses these weights.** Added 2026-09-20 at
     * the user's ask, for the reason [UpscalerCard] gives: the video models bind
     * no context key and nothing selects them globally, but they have TWO flows
     * (text to video, image to video) and picking between them is exactly what
     * this dialog is for.
     */
    onUse: () -> Unit = {},
    wans: List<ModelRow> = emptyList(),
    onInstallWan: (ModelSpec) -> Unit = {},
    onDeleteWan: (ModelSpec) -> Unit = {},
    onUseWan: (ModelSpec) -> Unit = {},
    onRunOnWan: (ModelSpec) -> Unit = {},
) {
    // ⚠ Once, when the tab is first composed. [HarnessViewModel.probeVideoSupport]
    // is itself idempotent, so a pager pre-composing this page costs one call.
    androidx.compose.runtime.LaunchedEffect(Unit) { onProbe() }
    LazyColumn(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalSheetTail.current),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        videoModelItems(row, busy, onInstall, onCancel, onConfirmDelete, onUse, wans, onInstallWan, onDeleteWan, onUseWan, onRunOnWan = onRunOnWan)
    }
}

/** ⭐ The video tab's cards, also what the search shows for a video match (#6288). */
private fun androidx.compose.foundation.lazy.LazyListScope.videoModelItems(
    row: VideoRow?,
    busy: Boolean,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onConfirmDelete: () -> Unit,
    onUse: () -> Unit,
    wans: List<ModelRow>,
    onInstallWan: (ModelSpec) -> Unit,
    onDeleteWan: (ModelSpec) -> Unit,
    onUseWan: (ModelSpec) -> Unit,
    showNote: Boolean = true,
    /** ⭐ Why a video model is recommended ([AddonCard]'s `why`). */
    why: (@Composable (ModelRow) -> String)? = null,
    /** ⭐ Run on for a video model that has the choice ([com.abrah.nightmare.DitRoute.videoInt8]). */
    onRunOnWan: (ModelSpec) -> Unit = {},
) {
        if (row != null && showNote && !row.deleteOnly) item {
            Text(
                stringResource(R.string.video_models_note, gb(row.totalBytes)),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (row != null) item {
            // ⚠⚠ The canary's verdict, in the one place a user is about to spend 8 GB. It runs a
            // real context binary rather than consulting a chip list — `docs/DEVICES.md` §2.
            AddonCard(
                title = stringResource(R.string.video_models),
                detail = stringResource(R.string.video_about),
                installed = row.complete,
                sizeBytes = if (row.complete) row.installedBytes else row.totalBytes,
                busy = busy,
                progress = row.progress,
                onCancel = onCancel,
                onInstall = onInstall.takeIf { row.supported != false },
                onDelete = onConfirmDelete,
                onUse = onUse.takeIf { !row.deleteOnly },
                partial = !row.complete && row.installedBytes > 0,
                unsupportedNote = if (row.supported == false) videoCannotRun(stringResource(R.string.video_models)) else null,
            )
        }
        // ⭐ Wan 2.2: the checkpoint card's facts ([ModelRow]) on the video tab's [AddonCard].
        for (wan in wans) item(key = "wan_" + wan.spec.id) {
            AddonCard(
                title = wan.spec.label,
                detail = stringResource(
                    when (wan.spec) {
                        com.abrah.nightmare.ModelCatalog.WAN22_FUN -> R.string.wan_fun_about
                        com.abrah.nightmare.ModelCatalog.WAN22_A14B_I2V -> R.string.wan14_i2v_about
                        com.abrah.nightmare.ModelCatalog.WAN21_NSFW13 -> R.string.wan13_nsfw_about
                        com.abrah.nightmare.ModelCatalog.MINIMAX_H3 -> R.string.h3_about
                        com.abrah.nightmare.ModelCatalog.MINIMAX_H3_REF -> R.string.h3_ref_about
                        else -> if (com.abrah.nightmare.HexAnima.wants(wan.spec)) R.string.wan_about_gen1 else R.string.wan_about
                    },
                ),
                // ⭐ The checkpoint rows' "Community" badge ([ModelSpec.community]): who made it, on a video card too.
                // ⭐ MiniMax H3's licence asks for "Powered by MiniMax H3" on the product (`docs/MINIMAX-H3.md` §6).
                badges = listOfNotNull(
                    stringResource(R.string.mb_sub_community).takeIf { wan.spec.community },
                    stringResource(R.string.mb_powered_h3).takeIf { wan.spec == com.abrah.nightmare.ModelCatalog.MINIMAX_H3 || wan.spec == com.abrah.nightmare.ModelCatalog.MINIMAX_H3_REF },
                ),
                installed = wan.installed,
                sizeBytes = if (wan.installed) wan.onDisk else wan.fetchBytes.takeIf { it > 0 } ?: wan.build?.bytes,
                busy = busy,
                progress = wan.progress,
                onCancel = onCancel,
                onInstall = { onInstallWan(wan.spec) }.takeIf { wan.build != null },
                onDelete = { onDeleteWan(wan.spec) },
                onUse = { onUseWan(wan.spec) }.takeIf { wan.installed },
                partial = wan.partial,
                // ⚠ Not where the 8-bit mode is what blocks it: [int8VideoNote] says so, and what would open it.
                unsupportedNote = if (!wan.installed && wan.build == null && !wan.spec.int8VideoBlocked(com.abrah.nightmare.DeviceProbe.caps()) &&
                    !wan.spec.videoFp16Blocked(com.abrah.nightmare.DeviceProbe.caps())) {
                    videoCannotRun(wan.spec.label)
                } else null,
                note = int8VideoNote(wan.spec),
                terms = downloadTerms(wan.spec)?.let { stringResource(it) },
                update = wan.updateBytes.takeIf { it > 0 }?.let { stringResource(if (wan.spec.id == com.abrah.nightmare.ModelCatalog.MINIMAX_H3_REF.id) R.string.h3_ref_update_note else R.string.h3_update_note, addonSize(it)) },
                onUpdate = { onInstallWan(wan.spec) },
                queued = wan.queued,
                queueable = wan.queueable,
                why = why?.invoke(wan),
                runOn = wan.spec.takeIf { com.abrah.nightmare.DitRoute.offered(it) },
                onRunOn = onRunOnWan,
            )
        }
}

/** ⭐ Why a video card has no Download: no Snapdragon NPU, in the words of the picture models' cards, else the short line. */
@Composable
private fun videoCannotRun(label: String): String = com.abrah.nightmare.DeviceProbe.caps().let { caps ->
    if (caps.qualcomm) stringResource(R.string.cannot_run_it)
    else stringResource(R.string.models_no_snapdragon, label, caps.soc.ifEmpty { stringResource(R.string.flow_this_chip) })
}

/**
 * One upscaler's card.
 *
 * ⭐⭐ **It has a Use button since 2026-09-20**, at the user's ask. The note
 * here used to say it could not: *"nothing selects an upscaler globally, a
 * flow's Upscale node names one"*. That is still true and it turned out not to
 * be the point — Use never meant "select", it means **open a flow that uses
 * this**, which an upscaler has exactly one of. Asking what to open is the
 * whole shape of the dialog ([HarnessViewModel.PendingUse]), and it works the
 * same whether or not a global selection comes with it.
 *
 * ⚠ Only once installed: Use on a model that is not here would offer a flow
 * that cannot run.
 */
@Composable
private fun UpscalerCard(
    row: UpscalerRow,
    busy: Boolean,
    onInstall: (UpscalerSpec) -> Unit,
    onCancel: () -> Unit,
    onDelete: (UpscalerSpec) -> Unit,
    onUse: (UpscalerSpec) -> Unit = {},
) {
    val label = row.spec.labelRes?.let { stringResource(it) } ?: row.spec.label
    val about = row.spec.aboutRes?.let { stringResource(it) } ?: row.spec.about
    AddonCard(
        title = label,
        detail = about,
        badges = listOfNotNull(row.build?.tier),
        installed = row.installed,
        sizeBytes = if (row.installed) row.onDisk else row.build?.bytes,
        busy = busy,
        progress = row.progress,
        onCancel = onCancel,
        onInstall = row.build?.let { { onInstall(row.spec) } },
        onDelete = { onDelete(row.spec) },
        onUse = { onUse(row.spec) },
        unsupportedNote = if (!row.installed && row.build == null) stringResource(R.string.cannot_run_it) else null,
        note = com.abrah.nightmare.DeviceProbe.caps().let { c ->
            if (row.build?.gen2RunsOn(c) == true) stringResource(R.string.moss_experimental, com.abrah.nightmare.DeviceProbe.chipName(c.soc)) else null
        },
    )
}

/** ⚠ [UpscalerCard]'s shape without Use — the shared [AddonCard], wherever a tool is offered (Tools tab, panels, Settings). */
@Composable
internal fun ToolCard(
    row: ToolRow,
    busy: Boolean,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    /** ⚠ What the model is for — the segmenter's line unless the caller says. */
    detail: String = stringResource(R.string.segmenter_about),
    /** ⭐ The licence line that stays on the card until it is installed ([AddonCard]). */
    terms: Int? = null,
    /** ⭐ A newer file of an installed one ([AddonCard]): its line, and Update, which is [onInstall] again. */
    update: String? = null,
    onDelete: () -> Unit,
) {
    AddonCard(
        title = row.label,
        detail = detail,
        installed = row.installed,
        // ⚠ 0: not known yet (a prompt list before its index was read).
        sizeBytes = row.shownBytes.takeIf { it > 0 },
        busy = busy,
        progress = row.progress,
        onCancel = onCancel,
        onInstall = onInstall,
        onDelete = onDelete,
        partial = row.partial,
        terms = terms?.let { stringResource(it) },
        update = update,
        onUpdate = onInstall,
    )
}

private fun mb(bytes: Long): Long = bytes shr 20

/**
 * ⚠ The activity a composable is drawn in, or null. Through a sheet too: Models is in its own window, whose context wraps
 * the activity's. For telling a rotation (`isChangingConfigurations`, the screen comes back) from the screen being left.
 */
private fun activityOf(context: android.content.Context): android.app.Activity? {
    var c: android.content.Context? = context
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

/** ⚠ The SAME unit as [mb], one step up: `8198 MB` is `8.0 GB`, never `8.6`. */
private fun gb(bytes: Long): String = String.format(java.util.Locale.ROOT, "%.1f", bytes / (1024.0 * 1024 * 1024))


/** ⭐ What every music card is, for the search. */
private const val MUSIC_WORDS = "music song audio lyrics sing"

/** ⭐ The Mr.J tab's sorts; [NEWEST] is the default (the user's first pick, 2026-12-09). */
internal enum class MrjSort(val label: Int) {
    NEWEST(R.string.lora_sort_newest), NAME(R.string.lora_sort_name), KIND(R.string.mrj_sort_kind), SIZE(R.string.mrj_sort_smallest)
}

/** ⚠ Pure: an entry's kind chip, a DiT family's label or the QNN kind. */
internal fun mrjKindKey(e: com.abrah.nightmare.MrjCatalog.Entry): String = when (e.kind) {
    com.abrah.nightmare.MrjCatalog.Kind.DIT -> e.family?.label ?: "DiT"
    com.abrah.nightmare.MrjCatalog.Kind.SD15 -> "SD 1.5"
    com.abrah.nightmare.MrjCatalog.Kind.SDXL -> "SDXL"
    com.abrah.nightmare.MrjCatalog.Kind.UPSCALER -> MRJ_UPSCALER
}

private const val MRJ_UPSCALER = "\u0000upscaler"

/** DiT families first (as the Models families run), then SD 1.5, SDXL, upscalers. */
internal fun mrjKindOrder(k: String): Int = when (k) {
    "SD 1.5" -> 1000
    "SDXL" -> 1001
    MRJ_UPSCALER -> 1002
    else -> com.abrah.nightmare.Family.entries.firstOrNull { it.label == k }?.ordinal ?: 999
}

@Composable
internal fun mrjKindLabel(k: String): String = if (k == MRJ_UPSCALER) stringResource(R.string.mrj_kind_upscaler) else k

/** ⚠ Pure: the rows the Mr.J tab shows, filtered and sorted. */
internal fun mrjFilter(
    rows: List<com.abrah.nightmare.HarnessViewModel.MrjRow>,
    query: String,
    kind: String?,
    installed: Boolean?,
    fits: Boolean,
    sort: MrjSort,
): List<com.abrah.nightmare.HarnessViewModel.MrjRow> {
    val kept = rows.filter { r ->
        val e = r.entry
        // ⭐ Anywhere in the name here, as before 1.6.467: his file names are run together ("cyberrealistic").
        val hay = (e.label + " " + e.file + " " + e.repo).lowercase()
        query.lowercase().split(' ').all { it in hay } &&
            (kind == null || mrjKindKey(e) == kind) &&
            (installed == null || r.installed == installed) &&
            (!fits || r.installed || r.partial || e.fit != com.abrah.nightmare.MrjCatalog.Fit.NO)
    }
    val byName = compareBy<com.abrah.nightmare.HarnessViewModel.MrjRow> { it.entry.label.lowercase() }
    return when (sort) {
        MrjSort.NEWEST -> kept.sortedWith(compareByDescending<com.abrah.nightmare.HarnessViewModel.MrjRow> { it.entry.date }.then(byName))
        MrjSort.NAME -> kept.sortedWith(byName)
        MrjSort.KIND -> kept.sortedWith(compareBy<com.abrah.nightmare.HarnessViewModel.MrjRow> { mrjKindOrder(mrjKindKey(it.entry)) }.then(byName))
        MrjSort.SIZE -> kept.sortedWith(compareBy<com.abrah.nightmare.HarnessViewModel.MrjRow> { it.entry.bytes }.then(byName))
    }
}

/**
 * ⭐ Work with no row of its own to show it: an import, and the download the chip's measuring needs. [sizes]: how much of how much, for
 * work that knows it.
 */
@Composable
internal fun WorkBanner(title: String, progress: ModelInstaller.Progress?, onCancel: () -> Unit, modifier: Modifier = Modifier, sizes: Boolean = false) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            // ⭐ A download row's own Cancel: an import has no row until it ends, and the wrong 6 GB file ran to its end.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
                StudioOutlinedButton(onClick = onCancel, contentPadding = CardButton) { Text(stringResource(R.string.cancel)) }
            }
            // ⚠ The PHASE, not a percentage: a zip's uncompressed size is unknown until it is read, so there is no honest
            // percentage to show during the unpack.
            val phase = progress?.let { com.abrah.nightmare.phaseText(androidx.compose.ui.platform.LocalContext.current, it.phase) } ?: stringResource(R.string.importing_working)
            val sized = progress != null && progress.total > 0
            Text(
                if (sizes && sized) sizeOfTotal(progress!!.done, progress.total) + " · " + phase else phase,
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // ⚠ Indeterminate whenever the total is unknown, which is most of an import. A bar parked at 100% through a minute of
            // unpacking reads as a hang.
            StudioLinearProgress(if (sized) ({ progress!!.fraction }) else null, Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
}
