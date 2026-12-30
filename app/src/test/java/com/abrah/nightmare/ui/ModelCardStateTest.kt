package com.abrah.nightmare.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ A model that is arriving is not "Incomplete". Its first files are there while the rest is fetched and converted, so the card
 * showed the red dot and the word over a bar that was moving. The add-on cards ([StatusLine]'s sibling) did not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ModelCardStateTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val spec = ModelCatalog.builtIn.first { it.id == "anima_29b_preview" }

    private fun card(progress: ModelInstaller.Progress?) = rule.setContent {
        val row = ModelRow(
            spec = spec, build = spec.builds.first(), installed = false, selected = false,
            partial = true, missing = listOf("dit.gguf"), fetchBytes = 4_208_328_787L, progress = progress,
        )
        NightmareTheme { ModelCardV2(row, busy = progress != null, onInstall = {}, onCancel = {}, onDelete = {}, onUse = {}) }
    }

    private fun count(id: Int) = rule.onAllNodesWithText(app.getString(id), substring = true).fetchSemanticsNodes().size

    @Test
    fun aModelBeingConvertedIsNotIncomplete() {
        card(ModelInstaller.Progress("converting", 3_366_000_000L, 6_892_401_103L))
        assertEquals(0, count(R.string.mb_status_incomplete))
        assertEquals(1, count(R.string.mb_status_not_installed))
    }

    /** ⭐ GitHub #239: beside the 4-step model an import's speed-up is the 4-step one, and its card said "8 steps". */
    @Test
    fun anImportsBadgeSaysTheStepsOfItsSpeedUp() {
        val root = ModelCatalog.root(app)
        val donor = ModelCatalog.byId(com.abrah.nightmare.MossModes.FOUR)!!
        val lora = donor.files.first { it.name == ModelCatalog.MOSS_LORA }
        val dir = java.io.File(root, "mossimport").apply { mkdirs() }
        try {
            java.io.File(dir, com.abrah.nightmare.CustomModels.DIT_GGUF).writeBytes(ByteArray(16))
            java.io.File(dir, com.abrah.nightmare.CustomModels.MOSS_MARK).writeText("")
            java.io.File(dir, com.abrah.nightmare.CustomModels.PARTS_FROM_FILE).writeText(donor.id)
            com.abrah.nightmare.sparseFile(java.io.File(root, "${donor.id}/${lora.name}"), lora.bytes)
            val mine = com.abrah.nightmare.CustomModels.scan(app).single { it.id == "mossimport" }
            rule.setContent {
                NightmareTheme { ModelCardV2(ModelRow(mine, null, installed = true, selected = false), busy = false, onInstall = {}, onCancel = {}, onDelete = {}, onUse = {}) }
            }
            assertEquals(1, count(R.string.mode_4_short))
            assertEquals(0, count(R.string.mb_badge_8steps))
        } finally {
            root.deleteRecursively()
            com.abrah.nightmare.CustomModels.scan(app)
        }
    }

    @Test
    fun aModelWithAFileMissingStillIs() {
        // ⚠ The control: the same card with nothing on its way.
        card(null)
        assertEquals(1, count(R.string.mb_status_incomplete))
    }

    /** ⭐ What the bar is doing is said in the phone's language on both kinds of card, not as the installer wrote it. */
    @Test @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun theModelsBarSpeaksThePhonesLanguage() {
        card(ModelInstaller.Progress("converting", 3_366_000_000L, 6_892_401_103L))
        says("変換中", "converting")
    }

    @Test @Config(qualifiers = "ja-w411dp-h891dp-xxhdpi")
    fun theAddOnsBarSpeaksThePhonesLanguage() {
        rule.setContent {
            NightmareTheme {
                AddonCard("Tags", null, installed = false, sizeBytes = 10L, busy = true, progress = ModelInstaller.Progress("extracting", 0, 0),
                    onCancel = {}, onInstall = {}, onDelete = {})
            }
        }
        says("展開中", "extracting")
    }

    private fun says(there: String, never: String) {
        assertEquals(1, rule.onAllNodesWithText(there, substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(never, substring = true).fetchSemanticsNodes().size)
    }
}
