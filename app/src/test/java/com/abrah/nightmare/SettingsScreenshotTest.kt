package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.SettingsScreen
import com.abrah.nightmare.ui.ToolRow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Settings' pill tabs (2026-09-26). The Translation page is the one with
 * downloads on it: one language installed, one not.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
open class SettingsScreenshotTest {
    private val rows = mapOf(
        PromptTranslate.Source.RU to ToolRow("Russian → English", PromptTranslate.Source.RU.bytes, installed = true,
            onDisk = PromptTranslate.Source.RU.bytes),
        PromptTranslate.Source.ZH to ToolRow("Chinese → English", PromptTranslate.Source.ZH.bytes, installed = false),
    )

    private fun shoot(
        name: String, page: Int, downloadFolder: Boolean = false, black: Boolean = false,
        accent: Prefs.Accent = Prefs.Accent.VIOLET, dark: Boolean = true, lowRam: Prefs.LowRam? = null,
        loras: List<com.abrah.nightmare.ui.EmbeddingRow> = emptyList(),
        lanBlocked: Boolean = false,
        upscalers: Map<UpscaleSlot, String>? = null,
        focus: com.abrah.nightmare.ui.SettingsFocus? = null,
        material3: Boolean = false,
        filter: Boolean = false,
    ) =
        drawGolden(filePath = goldenPath(this, name)) {
            NightmareTheme(darkTheme = dark, black = black, accent = accent) {
                // ⚠ The sheet supplies the content colour in the app; without a
                // Surface every heading here draws black on black.
                androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {
                SettingsScreen(
                    theme = if (black) Prefs.Theme.BLACK else Prefs.Theme.SYSTEM,
                    onTheme = {},
                    accent = accent,
                    material3 = material3,
                    loras = loras,
                    onImportLora = {},
                    onDeleteLora = if (loras.isEmpty()) null else { _ -> },
                    embeddings = emptyList(),
                    onImportEmbedding = {},
                    translateRows = rows,
                    // ⭐ Tag autocomplete with the Danbooru list installed, no translations yet.
                    tags = TagDictionary.State(true, "danbooru.csv", 140_782, null, 0),
                    initialPage = page,
                    focus = focus,
                    lowRam = lowRam,
                    contentFilter = filter,
                    contentFilterRow = if (filter) ToolRow("Content filter", 5L shl 20, installed = true, onDisk = 5L shl 20) else null,
                    // ⭐ The models folder in Download/, access revoked, and
                    // models left behind in app storage — every line it can draw.
                    modelsPlace = if (downloadFolder) ModelStorage.Place.DOWNLOAD else ModelStorage.Place.APP,
                    storageAccess = !downloadFolder,
                    strandedModels = if (downloadFolder) 3 to (12L shl 30) else 0 to 0L,
                    // ⭐ The CivitAI section (LoRA browser key + mature switch), no key yet.
                    civitaiKey = "",
                    upscalerChoices = upscalers,
                    upscalerRows = UpscalerCatalog.ALL.map { s ->
                        com.abrah.nightmare.ui.UpscalerRow(s, s.builds.first(), installed = s.id != "upscaler_ultrasharp")
                    },
                    // ⭐ The local API, on: its address and token (`docs/AGENT-API.md` §3).
                    api = com.abrah.nightmare.ui.ApiState(true, "3f9c2a7e1d4b8c6a0e5f7d9b2c4a6e8f1b3d5c7a9e0f2d4b", listOf("192.168.0.4", "100.101.102.103"), lanBlocked = lanBlocked),
                )
                }
            }
        }

    // ⭐ The five groups (2026-10-10). ⚠ No Performance tab here: no memory switches are passed and
    // the battery is unrestricted, so it is hidden — Advanced is page 3.
    @Test fun appearance() = shoot("settings-appearance", 0)
    /** ⭐ The Black theme (2026-10-24): true-black page, near-black cards, the violet unchanged. */
    @Test fun appearanceBlack() = shoot("settings-appearance-black", 0, black = true)
    /** ⭐ The accents (2026-10-24): blue on dark, pink on light; every surface and control follows, nothing else. */
    @Test fun appearanceBlue() = shoot("settings-appearance-blue", 0, accent = Prefs.Accent.BLUE)
    @Test fun appearancePinkLight() = shoot("settings-appearance-pink-light", 0, accent = Prefs.Accent.PINK, dark = false)
    /** ⭐ Material 3 style takes the wallpaper's colours: the accents above it are dimmed, their name says whose colours these are. */
    @Test fun appearanceMaterial3() = shoot("settings-appearance-material3", 0, accent = Prefs.Accent.TEAL, material3 = true)
    /** ⭐ "Open on" in Russian on a narrow phone: the two names under each other, whole. ⚠ Tall: the third card. */
    @Config(qualifiers = "ru-w360dp-h1400dp-xxhdpi")
    @Test fun appearanceRussianNarrow() = shoot("settings-appearance-ru-w360", 0)
    @Test fun prompts() = shoot("settings-prompts", 1)
    @Test fun models() = shoot("settings-models", 2, downloadFolder = true)
    @Test fun advanced() = shoot("settings-advanced", 3)
    /** ⭐ Android 17 keeps the Wi-Fi's devices from the API until allowed: the notice and its button ([LocalNetwork]). */
    @Test fun advancedLanBlocked() = shoot("settings-advanced-lan-blocked", 3, lanBlocked = true)
    /** ⭐ The checkpoint browser's key link (1.6.407): Settings opens on Models, scrolled to the CivitAI key. */
    @Config(qualifiers = "w411dp-h640dp-xxhdpi")
    @Test fun civitaiKeyLink() = shoot(
        "settings-civitai-key-link", 0, focus = com.abrah.nightmare.ui.SettingsFocus.CIVITAI_KEY,
        // ⚠ A short screen and the upscale section below, so the page can scroll the section to its top.
        upscalers = mapOf(UpscaleSlot.REALISTIC to "upscaler_realistic", UpscaleSlot.ANIME to "upscaler_anime"),
    )
    /** ⭐ GitHub #137: Settings' LoRA list in the picker's folders: one closed folder of two, then the loose one. */
    @Config(qualifiers = "w411dp-h1200dp-xxhdpi")
    @Test fun lorasInFolders() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        LoraLibrary.setFolder(ctx, "ink_style.safetensors", "Style")
        LoraLibrary.setFolder(ctx, "watercolour.safetensors", "Style")
        shoot(
            "settings-loras-folders", 2,
            loras = listOf(
                com.abrah.nightmare.ui.EmbeddingRow("detail_tweaker.safetensors", 151L shl 20),
                com.abrah.nightmare.ui.EmbeddingRow("ink_style.safetensors", 38L shl 20),
                com.abrah.nightmare.ui.EmbeddingRow("watercolour.safetensors", 72L shl 20),
            ),
        )
    }
    /**
     * ⭐ GitHub #189: Realistic upscaler set to Remacri, Anime left on its built-in. ⚠ Tall: the section sits under
     * the download source and CivitAI.
     */
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun upscaleButtons() = shoot(
        "settings-upscale-buttons", 2,
        upscalers = mapOf(UpscaleSlot.REALISTIC to "upscaler_remacri", UpscaleSlot.ANIME to "upscaler_anime"),
    )
    /** ⭐ Performance, with "Sound when a run ends" on (GitHub #79): its two sound rows, Default each; and the heat pause on, with its
     * 40/45/50 °C slider (the user, 2026-11-21). ⚠ Tall: it is the third card. */
    @Config(qualifiers = "w411dp-h1600dp-xxhdpi")
    @Test fun performance() = shoot(
        "settings-performance", 4,
        lowRam = Prefs.LowRam(sdxl = true, anima = true, animaSeqDit = false, runSound = true, heatPause = true),
    )
    /** ⭐ The content filter on: "Show the picture forming" is off and locked, with its reason. */
    @Test fun resultsFiltered() = shoot(
        "settings-results-filtered", 3, filter = true,
        lowRam = Prefs.LowRam(sdxl = true, anima = true, animaSeqDit = false),
    )
    /** ⭐ Results (the user, 2026-11-14): the picture info, the credit strip with its name field, the Info as text. */
    @Test fun results() = shoot(
        "settings-results", 3,
        lowRam = Prefs.LowRam(sdxl = true, anima = true, animaSeqDit = false, shareCredit = true, shareText = true),
    )
}
