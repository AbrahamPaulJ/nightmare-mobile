package com.abrah.nightmare

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.LibraryTab
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The model picker, drawn on the JVM.
 *
 * ⚠⚠ This is not only a drift check. The picker is driven headlessly by the
 * `models` / `model_install` ops, so every part of it EXCEPT the composable had
 * been exercised on device — a screen that crashed the moment it opened would
 * have shipped looking fully verified. Rendering it here is the cheapest way to
 * find that out without foregrounding the app on someone's phone.
 *
 * ⚠ The three states are the three a user actually meets: nothing installed
 * (a fresh install), a download running, and a model in use beside one that is
 * merely present.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
open class ModelsScreenshotTest {

    /**
     * ⚠⚠ Wrapped in [LibraryScreen], because that is the only way these screens
     * are ever drawn now: they are TABS, and neither carries its own header or
     * window insets any more. A golden of the bare body would pin a composition
     * no user can reach — and would not have caught the header at all.
     */
    /**
     * ⚠ The library leaves its background to the sheet it lies on ([com.abrah.nightmare.ui.PullDownSheet]); in light, dark headings
     * vanished on the test window's own dark one. The dark pictures stay as they were.
     */
    @Composable
    private fun OnItsSheet(content: @Composable () -> Unit) {
        val scheme = androidx.compose.material3.MaterialTheme.colorScheme
        if (scheme.surface.luminance() < 0.5f) content()
        else androidx.compose.foundation.layout.Box(Modifier.background(scheme.surfaceContainerLow)) { content() }
    }

    private fun shoot(
        name: String,
        tab: LibraryTab = LibraryTab.MODELS,
        dark: Boolean = true,
        body: @Composable () -> Unit,
    ) {
        drawGolden(filePath = com.abrah.nightmare.goldenPath(this, name)) {
            NightmareTheme(darkTheme = dark) {
                OnItsSheet { LibraryScreen(
                    tab = tab,
                    onTab = {},
                    models = { if (tab == LibraryTab.MODELS) body() },
                    flows = { if (tab == LibraryTab.FLOWS) body() },
                ) }
            }
        }
    }

    private fun rows(
        installed: Set<String> = emptySet(),
        selected: String? = null,
        downloading: String? = null,
        fraction: Float = 0f,
    ) = ModelCatalog.all.filterNot { it.hexOnly }.map { spec ->
        // ⚠ The fixture pins an 8 Elite (v79, 8 MB), which is the device the
        // goldens were recorded on. A row's size and its tier chip both depend
        // on the DEVICE now, so the golden has to name one -- otherwise it
        // would pin whatever the JVM's `Build.SOC_MODEL` happens to be.
        val build = spec.buildFor(
            DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        )
        ModelRow(
            spec = spec,
            build = build,
            installed = spec.id in installed,
            selected = spec.id == selected,
            progress = if (spec.id == downloading && build != null) {
                ModelInstaller.Progress(
                    "downloading", (build.bytes * fraction).toLong(), build.bytes,
                )
            } else {
                null
            },
            onDisk = if (spec.id in installed) 1_298_000_000L else 0L,
        )
    }

    /**
     * ⭐ A fresh install: the whole catalogue, none of it here yet.
     *
     * ⚠ It is now two families and fifteen rows, so this golden is also the
     * check that an SDXL row draws the same as an SD 1.5 one — a longer label
     * ("Pony Diffusion v6 XL") and a size with an extra digit are exactly what
     * makes a row wrap or a button slide off a 411dp phone.
     */
    /**
     * ⭐ The Music section with ACE-Music V1 Flash's card beside its siblings: ACE-Step installed, XL refused on this
     * chip, YuE2 and Flash offered. ⚠ Check: Flash's card names its licence and Acceptable Use Policy and offers a
     * download; XL's says the phone cannot run it.
     */
    @Test @AlsoNarrow
    // ⚠ A tall screen: Flash's card is the fourth, below the fold on a phone's height.
    @Config(qualifiers = "+h1500dp")
    fun musicCards() = shoot("models-music") {
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            music = com.abrah.nightmare.ui.ToolRow("ACE-Step 1.5", 4_380_940_544L, installed = true, onDisk = 4_380_940_544L),
            musicXl = com.abrah.nightmare.ui.ToolRow("ACE-Step 1.5 XL", 5_305_828_736L, installed = false, supported = false),
            musicYue = com.abrah.nightmare.ui.ToolRow("YuE2 3B", 4_340_729_408L, installed = false),
            musicFlash = com.abrah.nightmare.ui.ToolRow("ACE-Music V1 Flash", 4_889_678_528L, installed = false),
            initialKind = com.abrah.nightmare.ui.ModelKind.MUSIC,
        )
    }

    /** ⭐ SnapRef's card in Tools: its author, its licence and its size before anyone taps Download. */
    @Test
    fun snapRefCard() = shoot("models-snapref") {
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            snapRef = com.abrah.nightmare.ui.ToolRow(SnapRef.LABEL, SnapRef.BYTES, installed = false),
            initialKind = com.abrah.nightmare.ui.ModelKind.TOOLS,
        )
    }

    /** ⭐ The quick background remover's card. */
    @Test
    fun cutoutCard() = shoot("models-cutout") {
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            cutout = com.abrah.nightmare.ui.ToolRow(com.abrah.nightmare.segment.Cutout.LABEL, com.abrah.nightmare.segment.Cutout.BYTES, installed = false),
            initialKind = com.abrah.nightmare.ui.ModelKind.TOOLS,
        )
    }

    /** ⭐ …and MOSS-Image's: what it is once converted, beside the download's size. */
    @Test
    fun mossSnapRefCard() = shoot("models-snapref-moss") {
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            mossSnapRef = com.abrah.nightmare.ui.ToolRow(MossSnapRef.LABEL, MossSnapRef.BYTES, installed = false),
            initialKind = com.abrah.nightmare.ui.ModelKind.TOOLS,
        )
    }

    /** ⭐ A search is one list, best match first: the music cards named ACE, each its own hit, no SDXL model. */
    @Test @AlsoNarrow
    fun aSearchIsOneList() {
        shoot("models-search-ace") { Searching() }
    }

    @androidx.compose.runtime.Composable
    private fun Searching() = ModelsScreen(
        rows = rows(), busy = false, error = null,
        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        music = com.abrah.nightmare.ui.ToolRow("ACE-Step 1.5", 4_380_940_544L, installed = true, onDisk = 4_380_940_544L),
        musicXl = com.abrah.nightmare.ui.ToolRow("ACE-Step 1.5 XL", 5_305_828_736L, installed = false),
        musicYue = com.abrah.nightmare.ui.ToolRow("YuE2 3B", 4_340_729_408L, installed = false),
        musicFlash = com.abrah.nightmare.ui.ToolRow("ACE-Music V1 Flash", 4_889_678_528L, installed = false),
        initialQuery = "ace",
    )

    @Test
    fun nothingInstalled() = shoot("models-empty") {
        ModelsScreen(
            rows = rows(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        )
    }

    @Test
    fun oneInUseAndOneSpare() = shoot("models-installed") {
        ModelsScreen(
            rows = rows(installed = setOf(V1_MODEL, "qteamix"), selected = V1_MODEL),
            busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        )
    }

    /**
     * ⭐ A built-in with a file deleted says which one and offers Repair at the
     * archive's size — not a plain Download as if it had never been fetched.
     */
    @Test
    fun aDamagedBuiltInOffersRepair() = shoot("models-repair") {
        ModelsScreen(
            rows = rows(installed = setOf(V1_MODEL), selected = V1_MODEL).map {
                if (it.spec.id == "qteamix") {
                    it.copy(partial = true, missing = listOf("unet.bin"), fetchBytes = it.build?.bytes ?: 0L)
                } else it
            },
            busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        )
    }

    /** ⚠ Busy: every other action is disabled while a gigabyte is in flight. */
    @Test
    fun downloading() = shoot("models-downloading") {
        ModelsScreen(
            rows = rows(installed = setOf(V1_MODEL), selected = V1_MODEL, downloading = "qteamix", fraction = 0.42f),
            busy = true, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        )
    }

    /**
     * ⭐⭐ The VIDEO tab — the third kind of model.
     *
     * ⚠ `rows = emptyList()` is not laziness: with no checkpoint families and
     * no upscalers, the video tab IS page 0, so this renders it without
     * teaching `SwipeTabs` to start on a chosen page. It also happens to be a
     * real state — a phone that downloaded the video models and no checkpoint.
     */
    @Test
    fun videoModelsNotInstalled() = shoot("models-video") {
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            video = com.abrah.nightmare.ui.VideoRow(
                installedBytes = 0,
                totalBytes = 8_596_825_402L,
                missing = listOf("clipg", "mmdit_s0fs"),
                weightsMissing = emptyList(),
                supported = true,
            ),
        )
    }

    /**
     * ⚠ Part-way through, with the host-side weights already down.
     *
     * ⚠⚠ They are fetched FIRST although they are 0.7% of the bytes: the app
     * cannot render a frame without them, so a cancel at 99% must not leave
     * 8.5 GB on disk that still cannot make a video.
     */
    @Test
    fun videoModelsPartlyDownloaded() = shoot("models-video-weights") {
        ModelsScreen(
            rows = emptyList(), busy = true, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            video = com.abrah.nightmare.ui.VideoRow(
                installedBytes = 1_460_000_000L,
                totalBytes = 8_596_825_402L,
                missing = listOf("clipg", "mmdit_s0fs", "mmdit_s1fs"),
                weightsMissing = emptyList(),
                supported = true,
                progress = ModelInstaller.Progress("downloading clipg", 1_460_000_000L, 8_596_825_402L),
            ),
        )
    }

    /**
     * ⭐⭐⭐ **Every INSTALLED row, so the action pair is pinned.**
     *
     * ⚠⚠⚠ This golden exists because nothing covered an installed
     * upscaler or a finished video download, and both shipped on 2026-09-20
     * with **Use on the left and no spacing** — the opposite of the checkpoint
     * rows, found by a person opening the tab. The suite could not have caught
     * it: `models-installed` draws checkpoints, `models-video` draws a row that
     * is not installed, and `models-video-weights` draws one mid-download.
     * Three goldens over the same screen and none of them over this state.
     *
     * ⚠⚠ — Delete OUTLINED on the left, Use FILLED on the right, 8.dp
     * between them, identically on all three ([InstalledActions]).
     */
    @Test @AlsoNarrow
    fun everythingInstalledShowsTheSameActions() = shoot("models-installed-actions") {
        val up = com.abrah.nightmare.UpscalerSpec(
            id = "upscaler_realistic",
            label = "4x UltraSharp V2 Lite",
            about = "photos",
            remoteDir = "",
            builds = listOf(com.abrah.nightmare.UpscalerBuild("8gen2", 22_000_000L, 69, 4)),
        )
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            upscalers = listOf(
                com.abrah.nightmare.ui.UpscalerRow(
                    spec = up,
                    build = up.builds.first(),
                    installed = true,
                    onDisk = 22_000_000L,
                ),
            ),
        )
    }

    /** ⚠ …and the video row once it is complete, the other card that had it wrong. */
    @Test
    fun videoModelsInstalled() = shoot("models-video-installed") {
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            video = com.abrah.nightmare.ui.VideoRow(
                installedBytes = 8_596_825_402L,
                totalBytes = 8_596_825_402L,
                missing = emptyList(),
                weightsMissing = emptyList(),
                supported = true,
            ),
        )
    }

    /** ⭐ GitHub #217: the 8 Gen 1's two MOSS-Image SFT, the Q8_0 one saying what differs and what it costs before Download. */
    @Test @AlsoNarrow
    fun mossQ8Card() = shoot("models-moss-q8") {
        ModelsScreen(
            rows = listOf(HexAnima.MOSS_ID, HexAnima.MOSS_Q8_ID).map { id ->
                ModelCatalog.byId(id)!!.let { ModelRow(spec = it, build = it.builds.first(), installed = id == HexAnima.MOSS_ID, selected = false, onDisk = 22_300_000_000L) }
            },
            busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        )
    }

    /**
     * ⭐ Wan 2.2 on the Video tab, below Neodragon's card: a catalogue model drawn with the video
     * row's card, never among the checkpoints. Not installed, so Download and its 6.3 GB.
     */
    @Test @AlsoNarrow
    fun videoTabWithWan() = shoot("models-video-wan") {
        val wan = ModelCatalog.WAN22
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            video = com.abrah.nightmare.ui.VideoRow(
                installedBytes = 8_596_825_402L,
                totalBytes = 8_596_825_402L,
                missing = emptyList(),
                weightsMissing = emptyList(),
                supported = true,
            ),
            // ⭐ Both Wan models since 2026-10-15: Turbo and Fun Control (Motion transfer).
            wans = listOf(wan, ModelCatalog.WAN22_FUN).map { spec ->
                com.abrah.nightmare.ui.ModelRow(
                    spec = spec, build = spec.best, installed = false, selected = false,
                    fetchBytes = spec.best!!.bytes,
                )
            },
        )
    }

    /**
     * ⭐ All lists the video models too, inside Installed and Available after the checkpoints (the user, 2026-10-24:
     * "video models should show in All"): Wan Turbo installed, Fun Control and Neodragon (canary passed) available.
     */
    @Test
    fun allTabWithVideo() = shoot("models-all-video") {
        ModelsScreen(
            // ⚠ Two checkpoints, so the golden reaches the video cards in BOTH sections.
            rows = rows(installed = setOf(V1_MODEL), selected = V1_MODEL).take(2),
            busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            video = com.abrah.nightmare.ui.VideoRow(
                installedBytes = 0L,
                totalBytes = 8_596_825_402L,
                missing = listOf("neodragon"),
                weightsMissing = emptyList(),
                supported = true,
            ),
            wans = listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN).map { spec ->
                com.abrah.nightmare.ui.ModelRow(
                    spec = spec, build = spec.best, installed = spec == ModelCatalog.WAN22, selected = false,
                    fetchBytes = spec.best!!.bytes, onDisk = if (spec == ModelCatalog.WAN22) spec.best!!.bytes else 0L,
                )
            },
        )
    }

    /** ⭐ MiniMax H3 with its older file ([ModelSpec.updateBytes]): works, and offers the newer one. */
    @Test
    fun videoModelWithAnUpdate() = shoot("models-video-update") {
        val h3 = ModelCatalog.MINIMAX_H3
        ModelsScreen(
            rows = emptyList(), busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            wans = listOf(
                com.abrah.nightmare.ui.ModelRow(
                    spec = h3, build = h3.best, installed = true, selected = false,
                    onDisk = h3.builds[1].bytes, updateBytes = ModelCatalog.H3_TURBO_DIT_BYTES,
                ),
            ),
        )
    }

    /** A failed install has to say why — "size mismatch" is the common one. */
    @Test
    fun withAnError() = shoot("models-error") {
        ModelsScreen(
            rows = rows(installed = setOf(V1_MODEL), selected = V1_MODEL),
            busy = false,
            error = "the download stopped short. 871 of 1007 MB arrived " +
                "(QteaMix_qnn2.28_8gen2.zip). Download again to resume.",
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        )
    }

    /**
     * ⭐⭐ Imported checkpoints beside the catalogue, plus the Import card.
     *
     * ⚠⚠ This golden exists because every OTHER models golden passes
     * [ModelsScreen]'s `onImport` as null and therefore draws none of this. The
     * import path would otherwise have shipped with no rendered coverage at
     * all, which is precisely the shape of the bug `docs/UI.md` §5 collects:
     * fully exercised headlessly, never once drawn.
     *
     * ⚠ Both custom states are here on purpose. A COMPLETE import must show
     * Delete/Use like any installed model, and an INCOMPLETE one must show
     * "missing …" with a Remove — before [ModelSpec.isCustom] existed the
     * second fell through to the `build == null` arm and read "Unsupported",
     * blaming the phone for a truncated zip.
     */
    @Test @AlsoNarrow
    fun importedModelsAndTheImportCard() = imported("models-imported", dark = true)

    @Test
    fun theImportCardInLight() = imported("models-imported-light", dark = false)

    private fun imported(name: String, dark: Boolean) = shoot(name, dark = dark) {
        val custom = listOf(
            ModelRow(
                spec = customSpec("my-sd15-mix", Family.SD15),
                build = null, installed = true, selected = false, onDisk = 1_298_000_000L,
            ),
            ModelRow(
                spec = customSpec("half-copied", Family.SD15),
                build = null, installed = false, selected = false,
                missing = listOf("vae_decoder.bin", "vae_encoder.bin"),
            ),
        )
        ModelsScreen(
            rows = rows(installed = setOf(V1_MODEL), selected = V1_MODEL) + custom,
            busy = false, error = null,
            onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            // ⭐ The Models "+" popup, open (2026-10-14: it replaced the per-page import cards).
            importOpen = true, onImportFile = {},
        )
    }

    /**
     * ⚠ Built the way [CustomModels] builds one — empty builds, no arch claim —
     * rather than a hand-made [ModelSpec] that could drift from it. The fields
     * the card reads are `isCustom`, `family`, `native` and `label`.
     */
    private fun customSpec(id: String, family: Family) = ModelSpec(
        id = id,
        label = id,
        builds = emptyList(),
        prompt = "",
        negative = "",
        family = family,
        backendType = if (family == Family.SDXL) ModelCatalog.SDXL_NPU else ModelCatalog.SD15_NPU,
        resolutions = listOf(
            if (family == Family.SDXL) ModelCatalog.SDXL_NPU_RES else ModelCatalog.SD15_NPU_RES,
        ),
        requiredFiles = if (family == Family.SDXL) {
            ModelCatalog.SDXL_REQUIRED
        } else {
            ModelCatalog.SD15_REQUIRED
        },
        minHtpArch = 0,
        isCustom = true,
    )

    /** ⭐ The Workflows tab: recommended graphs, and the user's own. */
    @Test @AlsoNarrow
    fun workflowsWithSavedOnes() = shoot("workflows", LibraryTab.FLOWS) {
        com.abrah.nightmare.ui.WorkflowsScreen(
            recipes = com.abrah.nightmare.canvas.RECIPES,
            saved = listOf(
                com.abrah.nightmare.canvas.SavedWorkflow("portrait tweak", 0),
                com.abrah.nightmare.canvas.SavedWorkflow("cat on grass", 0),
            ),
            error = null,
            onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
        )
    }

    /** ⭐ The video flows, Reference to video among them (1.6.281): the default golden stops above this section. */
    @Test @AlsoNarrow
    fun workflowsVideoSection() = shoot("workflows-video", LibraryTab.FLOWS) {
        com.abrah.nightmare.ui.WorkflowsScreen(
            recipes = com.abrah.nightmare.canvas.RECIPES.filter { it.section == com.abrah.nightmare.canvas.RECIPES.first { r -> r.id == com.abrah.nightmare.canvas.H3REF }.section },
            saved = emptyList(),
            error = null,
            onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
        )
    }

    /** ⭐ The Edit flows, Character from one picture last ([com.abrah.nightmare.SnapRef]). ⚠ Tall: it is the third card. */
    @Test
    @Config(qualifiers = "+h1500dp")
    fun workflowsEditSection() = shoot("workflows-edit", LibraryTab.FLOWS) {
        com.abrah.nightmare.ui.WorkflowsScreen(
            recipes = com.abrah.nightmare.canvas.RECIPES.filter { it.section == com.abrah.nightmare.canvas.EDIT },
            saved = emptyList(),
            error = null,
            onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
        )
    }

    /** ⚠ And empty, which is what a new user sees — it must say HOW to fill it. */
    @Test
    fun workflowsWithNothingSaved() = shoot("workflows-empty", LibraryTab.FLOWS) {
        com.abrah.nightmare.ui.WorkflowsScreen(
            recipes = com.abrah.nightmare.canvas.RECIPES,
            saved = emptyList(),
            error = null,
            onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
        )
    }

    /**
     * ⭐⭐⭐ **The flows an older phone cannot run** — dimmed, not
     * clickable, each naming this chip and the arch it would need.
     *
     * ⚠⚠ An 8 Gen 3 (v75, MEASURED) on purpose: the gate must fire only
     * when the chip is KNOWN. The two goldens above pass no caps at all, so
     * they run on Robolectric's unrecognised SoC — which reads as the v68
     * floor — and every flow is still offered there. That pair is the control:
     * if a future change starts gating on the floor, `workflows-empty` goes
     * grey and says so.
     */
    @Test
    fun workflowsOnAnOlderChip() = shoot("workflows-gated", LibraryTab.FLOWS) {
        com.abrah.nightmare.ui.WorkflowsScreen(
            recipes = com.abrah.nightmare.canvas.RECIPES,
            saved = emptyList(),
            error = null,
            onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
            caps = com.abrah.nightmare.DeviceProbe.Caps(
                arch = 75, vtcmMb = 8, measured = true, soc = "SM8650",
            ),
        )
    }

    /** ⚠ The selection row at 360dp: count, All and six icons must fit ONE row. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun historySelectingNarrow() = history(name = "history-selecting-360", selected = setOf("r1", "r2", "r3"))

    /**
     * ⚠ The BROWSING row at 360dp: seven icons and Open must fit ONE row — it
     * gained Send to on 2026-09-17, and nothing checked the narrow phone.
     */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun historyNarrow() = history(name = "history-360", selected = emptySet())

    /** ⭐ Sideways, two panes (GitHub #95: the picture was a strip, the title under the buttons). */
    @Test
    @Config(qualifiers = "w780dp-h360dp-xxhdpi")
    fun historySideways() = history(name = "history-landscape", selected = emptySet())

    /** ⭐ …and choosing some: the count, All and the way out on the first line, the six icons on the second. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-xxhdpi")
    fun historySidewaysSelecting() = history(name = "history-landscape-selecting", selected = setOf("r1", "r2", "r3"))

    /** ⭐ History — the big preview over the grid (DreamUI's layout, 2026-09-17). */
    @Test
    fun history() = history(name = "history", selected = emptySet())

    private fun history(name: String, selected: Set<String>) {
        val colours = listOf(0xFF3A6EA5.toInt(), 0xFFA53A6E.toInt(), 0xFF6EA53A.toInt(), 0xFFA5873A.toInt())
        fun pic(c: Int): androidx.compose.ui.graphics.ImageBitmap {
            val b = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            b.eraseColor(c)
            return b.asImageBitmap()
        }
        val items = (0 until 9).map { i ->
            com.abrah.nightmare.canvas.Result(
                id = "r$i", savedAt = i.toLong(), seed = "12$i", model = "qteamix",
                prompt = "a cat on grass, number $i", width = 512, height = 512,
                favourite = i % 3 == 0,
            )
        }
        val thumbs = items.associate { it.id to pic(colours[items.indexOf(it) % colours.size]) }
        drawGolden(filePath = com.abrah.nightmare.goldenPath(this, name)) {
            NightmareTheme(darkTheme = true) {
                OnItsSheet { LibraryScreen(
                    tab = LibraryTab.RESULTS, onTab = {},
                    models = {}, flows = {},
                    results = {
                        com.abrah.nightmare.ui.ResultsScreen(
                            groups = items.map { com.abrah.nightmare.canvas.ResultGroup(null, listOf(it)) },
                            results = items,
                            thumbnailFor = { thumbs[it] },
                            onOpenFlow = {}, onView = { _, _ -> }, onDelete = {},
                            onDiskBytes = 42L shl 20,
                            selected = selected,
                        )
                    },
                ) }
            }
        }
    }
}
