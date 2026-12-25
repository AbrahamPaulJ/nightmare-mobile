package com.abrah.nightmare.ui

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.R
import com.abrah.nightmare.music.MusicImports
import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review round four: an installed ACE-Step 1.5 XL and an imported YuE2 on a chip whose NPU gets songs wrong had a card
 * with no Use and not a word why. YuE2's own card says it there (`music_not_here`: "It does not run on this phone: this
 * chip's NPU gets the sound wrong. ACE-Step 1.5 runs here."). Theirs say the same sentence in the same place, the card's
 * text ([musicDetail]). The rule is [MusicNode.saysNotHere]; a row's [ToolRow.npuWrong] carries it to the card.
 */
class MusicNotHereTest {

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    /** The 8 Elite: every music model runs on its NPU. */
    private val elite = caps(79, "SM8750")

    /** The 8s Gen 3: its NPU gets songs wrong ([DeviceProbe.Caps.musicNpuWrong]), so XL, YuE2 and Flash do not run there. */
    private val gen8s3 = caps(73, "SM8635")

    private val phones = listOf(
        elite, gen8s3, caps(73, "SM8735"), caps(75, "SM8650"), caps(73, "SM8550"), caps(69, "SM8450"), caps(81, "SM8850"),
        DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 2, measured = false, soc = ""),
    )

    private val eitherWay = listOf(true, false)

    @Test
    fun anInstalledXlSaysWhyItDoesNotRun() {
        // ⭐ The fault: its card had no Use there and said nothing.
        assertTrue(MusicNode.saysNotHere(MusicNode.XL, gen8s3, installed = true))
        // Not installed, it keeps "this device cannot run it" alone, as before.
        assertFalse(MusicNode.saysNotHere(MusicNode.XL, gen8s3, installed = false))
        assertTrue(musicCardOffer(MusicNode.runsOn(MusicNode.XL, gen8s3), installed = false).cannotRun)
        for (installed in eitherWay) assertFalse("where it runs", MusicNode.saysNotHere(MusicNode.XL, elite, installed))
    }

    /** ⭐ How an installed XL usually meets such a chip: the phone's own self-test failed after the download. */
    @Test
    fun aSelfTestThatFailedLaterMakesTheInstalledXlSayIt() {
        assertFalse(MusicNode.saysNotHere(MusicNode.XL, elite, installed = true))
        try {
            DeviceProbe.hmxBadForTest(true)
            assertTrue(MusicNode.saysNotHere(MusicNode.XL, elite, installed = true))
        } finally {
            DeviceProbe.hmxBadForTest(false)
        }
    }

    @Test
    fun anImportedYue2SaysItAndAnImportedAceStepDoesNot() {
        val before = MusicImports.kinds
        try {
            MusicImports.kinds = mapOf("fine.gguf" to MusicImports.Kind.YUE, "mine.gguf" to MusicImports.Kind.ACE_DIT)
            val yue = MusicImports.idOf("fine.gguf")
            val ace = MusicImports.idOf("mine.gguf")
            // ⭐ The fault: no Use and not a word why.
            assertTrue(MusicNode.saysNotHere(yue, gen8s3, installed = true))
            assertFalse("where YuE2 runs", MusicNode.saysNotHere(yue, elite, installed = true))
            assertFalse("an imported ACE-Step runs there, on the processor", MusicNode.saysNotHere(ace, gen8s3, installed = true))
        } finally {
            MusicImports.kinds = before
        }
    }

    /** ⚠ The control: YuE2's and its covers' cards say it exactly where they did, installed or not. */
    @Test
    fun yue2SaysItWhereItDidBefore() {
        for (phone in phones) for (installed in eitherWay) {
            assertEquals(
                "${phone.soc}, installed $installed",
                !MusicModel.yueRuns(phone.arch, phone.musicNpuWrong),
                MusicNode.saysNotHere(MusicNode.YUE, phone, installed),
            )
        }
        for (installed in eitherWay) assertTrue(MusicNode.saysNotHere(MusicNode.YUE, gen8s3, installed))
    }

    /** ⚠ The sentence gives one reason, so it is said only where that is the reason: never of a model that runs. */
    @Test
    fun itIsSaidOnlyWhereItIsTrue() {
        for (phone in phones) for (installed in eitherWay) {
            for (m in listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)) {
                if (!MusicNode.saysNotHere(m, phone, installed)) continue
                assertFalse("$m on ${phone.soc}: said of a model that runs", MusicNode.runsOn(m, phone))
                assertTrue("$m on ${phone.soc}: said where the NPU is not the reason", MusicModel.npuWrong(phone.arch, phone.musicNpuWrong))
            }
            // Flash is also refused below v79 and on a chip nobody knows: its card keeps "this device cannot run it".
            assertEquals(
                "Flash on ${phone.soc}, installed $installed", installed && MusicModel.npuWrong(phone.arch, phone.musicNpuWrong),
                MusicNode.saysNotHere(MusicNode.FLASH, phone, installed),
            )
            assertFalse("ACE-Step 1.5 on ${phone.soc}", MusicNode.saysNotHere(MusicNode.TURBO, phone, installed))
        }
    }

    /** The card's line comes from one place ([musicNoteRes]): YuE2's sentence, and "on the processor" first, as before. */
    @Test
    fun theLineIsTheOneYue2sCardShows() {
        assertEquals(R.string.music_not_here, musicNoteRes(onCpu = false, npuWrong = true))
        assertEquals(R.string.music_on_cpu, musicNoteRes(onCpu = true, npuWrong = false))
        assertEquals(R.string.music_on_cpu, musicNoteRes(onCpu = true, npuWrong = true))
        assertNull(musicNoteRes(onCpu = false, npuWrong = false))
        assertEquals(R.string.music_cpu_only, musicNoteRes(onCpu = false, npuWrong = false, cpuOnly = true))
    }

    /**
     * ⚠ The cards are Compose and the rows are built in the view model: that XL's and an import's card take their text
     * from [musicDetail] as YuE2's does, and every row its flag from [MusicNode.saysNotHere], is read from the source, as
     * `CancelledRunKeepsTest` reads a `finally`.
     */
    @Test
    fun xlsAndAnImportsCardSayItWhereYue2sDoes() {
        val ui = File("src/main/java/com/abrah/nightmare/ui/ModelsScreen.kt").readText().replace("\r\n", "\n")
        val cards = ui.substringAfter("val musicCards:").substringBefore("val upscalerItems")
        fun cardOf(model: String): String {
            val use = cards.indexOf("onUseMusic(com.abrah.nightmare.music.MusicNode.$model)")
            assertTrue("$model has a card", use > 0)
            return cards.substring(cards.lastIndexOf("item {", use), use)
        }
        // ⚠ The control: the card they copy.
        assertTrue("musicDetail(R.string.music_yue_about, musicYue)" in cardOf("YUE"))
        assertTrue("XL's card text goes through musicDetail: ${cardOf("XL")}", "musicDetail(R.string.music_xl_about, musicXl)" in cardOf("XL"))
        assertTrue("Flash's too", "musicDetail(R.string.music_flash_about, musicFlash)" in cardOf("FLASH"))
        assertTrue(
            "an import's card text too",
            "musicDetail(stringResource(R.string.music_import_about, row.kindLabel), row.onCpu, row.npuWrong, row.cpuOnly)" in cards,
        )

        val vm = File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().replace("\r\n", "\n")
        fun body(name: String): String {
            val head = "    fun $name() {\n"
            assertTrue("$name is in the view model", head in vm)
            return vm.substringAfter(head).substringBefore("\n    }\n")
        }
        val says = "npuWrong = com.abrah.nightmare.music.MusicNode.saysNotHere("
        val node = "com.abrah.nightmare.music.MusicNode"
        assertTrue("XL's row", "$says$node.XL, DeviceProbe.caps(), ok)" in body("refreshMusicXl"))
        assertTrue("Flash's row", "$says$node.FLASH, DeviceProbe.caps(), ok)" in body("refreshMusicFlash"))
        assertTrue("YuE2's row", "$says$node.YUE, DeviceProbe.caps(), ok)" in body("refreshMusicYue"))
        assertTrue("the covers' row", "$says$node.YUE, DeviceProbe.caps(), ok)" in body("refreshMusicCover"))
        assertTrue("an import's row", "${says}mi.idOf(name), DeviceProbe.caps(), installed = true)" in body("refreshMusicImports"))
    }
}
