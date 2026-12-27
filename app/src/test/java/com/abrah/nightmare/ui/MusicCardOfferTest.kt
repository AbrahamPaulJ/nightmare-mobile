package com.abrah.nightmare.ui

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.music.MusicImports
import com.abrah.nightmare.music.MusicNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review round four: what a music model's card offers ([musicCardOffer]) on a phone that runs the model and on one
 * that does not, installed or not. Each card wrote this rule itself, and XL's, Flash's and an imported YuE2's kept Use
 * on a chip that cannot run them: the Music node's Model list no longer had the model ([MusicNode.modelsOffered]) and
 * the run refused it. A control that does nothing is not shown.
 * ⚠ Put together as the app does: a row's [ToolRow.supported] is [MusicNode.runsOn], its card's buttons are
 * [musicCardOffer]'s.
 */
class MusicCardOfferTest {

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    /** The 8 Elite (the S25): every music model runs on its NPU. */
    private val elite = caps(79, "SM8750")

    /** The 8s Gen 3: its NPU gets songs wrong ([DeviceProbe.Caps.musicNpuWrong]), so only ACE-Step 1.5 and YuE2 run there, in INT8. */
    private val gen8s3 = caps(73, "SM8635")

    private val models = listOf(MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)

    private fun offer(model: String, on: DeviceProbe.Caps, installed: Boolean): MusicCardOffer =
        musicCardOffer(MusicNode.runsOn(model, on), installed, saysWhy = MusicNode.saysNotHere(model, on, installed))

    private val download = MusicCardOffer(download = true, use = false, cannotRun = false)
    private val use = MusicCardOffer(download = false, use = true, cannotRun = false)
    private val saysItCannotRun = MusicCardOffer(download = false, use = false, cannotRun = true)
    private val onlyDelete = MusicCardOffer(download = false, use = false, cannotRun = false)

    @Test
    fun aPhoneThatRunsTheModelIsOfferedItsDownloadThenUse() {
        for (m in models) {
            assertEquals("$m, not installed", download, offer(m, elite, installed = false))
            assertEquals("$m, installed", use, offer(m, elite, installed = true))
        }
    }

    @Test
    fun anEightSChipIsOfferedYue2() {
        assertEquals(download, offer(MusicNode.YUE, gen8s3, installed = false))
        assertEquals(use, offer(MusicNode.YUE, gen8s3, installed = true))
    }

    @Test
    fun aPhoneThatCannotRunTheModelIsOfferedNeither() {
        for (m in models - MusicNode.YUE) {
            assertEquals("$m, not installed: no download of gigabytes, and the card says this device cannot run it", saysItCannotRun, offer(m, gen8s3, installed = false))
            // ⭐ The fault: XL's and Flash's cards showed Use here.
            assertEquals("$m, installed: nothing but Delete in its menu", onlyDelete, offer(m, gen8s3, installed = true))
        }
        try {
            DeviceProbe.musicBadForTest(fp16 = false, int8 = true)
            assertEquals("YuE2 once its INT8 unit is wrong too", saysItCannotRun, offer(MusicNode.YUE, gen8s3, installed = false))
            assertEquals(onlyDelete, offer(MusicNode.YUE, gen8s3, installed = true))
            assertEquals("ACE-Step 1.5 runs there, on the processor", use, offer(MusicNode.TURBO, gen8s3, installed = true))
        } finally {
            DeviceProbe.musicBadForTest(fp16 = false, int8 = false)
        }
    }

    /** Each model by its own gate: an 8 Gen 3 runs XL and YuE2 and has no NPU route for Flash, an unknown chip the same. */
    @Test
    fun eachCardGoesByItsOwnModelsGate() {
        val gen3 = caps(75, "SM8650")
        val unknown = DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 2, measured = false, soc = "")
        for (phone in listOf(gen3, unknown)) {
            for (m in listOf(MusicNode.XL, MusicNode.YUE)) {
                assertEquals("$m on ${phone.soc}", download, offer(m, phone, installed = false))
                assertEquals("$m on ${phone.soc}", use, offer(m, phone, installed = true))
            }
            assertEquals("Flash on ${phone.soc}", saysItCannotRun, offer(MusicNode.FLASH, phone, installed = false))
            // ⭐ Installed, it had no Use and not a word why.
            assertEquals("Flash on ${phone.soc}, installed", saysItCannotRun, offer(MusicNode.FLASH, phone, installed = true))
        }
    }

    /** ⭐ How an installed model meets a chip that cannot run it: the phone's own self-test failed after the download. */
    @Test
    fun aSelfTestThatFailedLaterTakesUseOffTheInstalledModels() {
        for (m in models) assertEquals(m, use, offer(m, elite, installed = true))
        try {
            DeviceProbe.hmxBadForTest(true)
            for (m in models - MusicNode.YUE) assertEquals("$m after the failed self-test", onlyDelete, offer(m, elite, installed = true))
            for (m in listOf(MusicNode.TURBO, MusicNode.YUE)) assertEquals("$m moved to INT8 and keeps Use", use, offer(m, elite, installed = true))
        } finally {
            DeviceProbe.hmxBadForTest(false)
        }
    }

    /** ⭐ An imported YuE2 is YuE2 to the run ([MusicNode.isYue]), so its card follows YuE2's; an imported ACE-Step runs everywhere. */
    @Test
    fun anImportedModelsCardFollowsItsKind() {
        val before = MusicImports.kinds
        try {
            MusicImports.kinds = mapOf("fine.gguf" to MusicImports.Kind.YUE, "mine.gguf" to MusicImports.Kind.ACE_DIT)
            val yue = MusicImports.idOf("fine.gguf")
            val ace = MusicImports.idOf("mine.gguf")
            assertTrue(musicCardOffer(MusicNode.runsOn(yue, elite), installed = true).use)
            assertTrue(musicCardOffer(MusicNode.runsOn(yue, gen8s3), installed = true).use)
            DeviceProbe.musicBadForTest(fp16 = false, int8 = true)
            assertFalse("no Use where YuE2 does not run", musicCardOffer(MusicNode.runsOn(yue, gen8s3), installed = true).use)
            assertTrue(musicCardOffer(MusicNode.runsOn(ace, gen8s3), installed = true).use)
        } finally {
            DeviceProbe.musicBadForTest(fp16 = false, int8 = false)
            MusicImports.kinds = before
        }
    }

    /**
     * ⚠ The cards are Compose: that each one with a chip gate takes its buttons from [musicCardOffer] is read from the
     * source, as `CancelledRunKeepsTest` reads a `finally`. XL's and Flash's handed Use to the card themselves.
     */
    @Test
    fun everyMusicCardWithAChipGateIsDrawnByTheOneRule() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/ui/ModelsScreen.kt").readText().replace("\r\n", "\n")
        val cards = src.substringAfter("val musicCards:").substringBefore("val upscalerItems")
        for (model in listOf("XL", "YUE", "FLASH")) {
            val uses = Regex("""onUseMusic\(com\.abrah\.nightmare\.music\.MusicNode\.$model\)""").findAll(cards).toList()
            assertTrue("$model has a card", uses.isNotEmpty())
            for (u in uses) {
                val card = cards.substring(cards.lastIndexOf("item {", u.range.first), u.range.first)
                assertTrue("$model's Use goes through MusicModelCard, not straight to the card: $card", "MusicModelCard(" in card)
            }
        }
        assertTrue(
            "an import's Use goes by the same rule",
            "MusicImports.idOf(row.name)) }.takeIf { musicCardOffer(row.runs, installed = true).use }" in cards,
        )
    }

    /** The node's Model list and the cards read one gate: what a card offers Use for is what the list shows. */
    @Test
    fun theCardsAndTheNodesModelListAgree() {
        val all = listOf(MusicNode.TURBO) + models
        for (phone in listOf(elite, gen8s3, caps(75, "SM8650"), caps(73, "SM8550"), caps(69, "SM8450"), caps(81, "SM8850"))) {
            assertEquals(
                phone.soc,
                MusicNode.modelsOffered(all, current = null, caps = phone),
                all.filter { offer(it, phone, installed = true).use },
            )
        }
    }
}
