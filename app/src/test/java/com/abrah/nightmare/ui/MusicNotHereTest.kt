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
 * status ([musicNote]). The rule is [MusicNode.saysNotHere]; a row's [ToolRow.npuWrong] carries it to the card.
 */
class MusicNotHereTest {

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    /** The 8 Elite: every music model runs on its NPU. */
    private val elite = caps(79, "SM8750")

    /** The 8s Gen 3: its NPU gets songs wrong ([DeviceProbe.Caps.musicNpuWrong]), so XL and Flash do not run there. YuE2 does, in INT8, until that fails. */
    private val gen8s3 = caps(73, "SM8635")

    private fun withoutInt8(block: () -> Unit) {
        try {
            DeviceProbe.musicBadForTest(fp16 = false, int8 = true)
            block()
        } finally {
            DeviceProbe.musicBadForTest(fp16 = false, int8 = false)
        }
    }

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
            withoutInt8 { assertTrue(MusicNode.saysNotHere(yue, gen8s3, installed = true)) }
            for (c in listOf(elite, gen8s3)) assertFalse("where YuE2 runs", MusicNode.saysNotHere(yue, c, installed = true))
            assertFalse("an imported ACE-Step runs there, on the processor", MusicNode.saysNotHere(ace, gen8s3, installed = true))
        } finally {
            MusicImports.kinds = before
        }
    }

    /** ⚠ YuE2's card says it where neither its 16-bit nor its INT8 route is there, installed or not; its covers' wherever the 16-bit one is wrong. */
    @Test
    fun yue2SaysItWhereItHasNoRouteAndItsCoversWhereTheyDid() {
        fun check() = phones.forEach { phone ->
            for (installed in eitherWay) assertEquals(
                "${phone.soc}, installed $installed",
                !MusicModel.yueRuns(phone.arch, phone.musicNpuWrong, phone.musicInt8),
                MusicNode.saysNotHere(MusicNode.YUE, phone, installed),
            )
            assertEquals("covers on ${phone.soc}", !MusicModel.npuWrong(phone.arch, phone.musicNpuWrong), MusicNode.coversOn(phone))
        }
        check()
        for (installed in eitherWay) assertFalse(MusicNode.saysNotHere(MusicNode.YUE, gen8s3, installed))
        assertFalse(MusicNode.coversOn(gen8s3))
        withoutInt8 {
            check()
            for (installed in eitherWay) assertTrue(MusicNode.saysNotHere(MusicNode.YUE, gen8s3, installed))
        }
    }

    /** Where covers do not run the page has no Cover, but one that a flow brought stays to be cleared. */
    @Test
    fun theCoverIsShownWhereItRunsOrIsSet() {
        fun shows(c: DeviceProbe.Caps, vararg p: Pair<String, String>) = MusicNode.showsCover(mapOf(*p), c)
        val yue = MusicNode.MODEL to MusicNode.YUE
        assertTrue(shows(elite, yue))
        assertFalse(shows(gen8s3, yue))
        assertTrue(shows(gen8s3, yue, MusicNode.COVER to "content://song"))
        assertFalse("ACE-Step has none", shows(elite, MusicNode.MODEL to MusicNode.TURBO, MusicNode.COVER to "content://song"))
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
            // Flash is also refused on a v73 that is no 8 Gen 2, below v73 and on a chip nobody knows: its card keeps "this device cannot run it".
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
     * from [musicNote] as YuE2's does, and every row its flag from [MusicNode.saysNotHere], is read from the source, as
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
        // ⭐ One card for all four: it reads the line off its row, and it is on the card, not behind the (i).
        val one = ui.substringAfter("private fun MusicModelCard(").substringBefore("\n}\n")
        assertTrue("val note = musicNote(row.onCpu, row.npuWrong, row.cpuOnly)" in one)
        assertTrue("note = note," in one)
        for (model in listOf("YUE", "XL", "FLASH")) assertTrue("$model's card is that one", "MusicModelCard(" in cardOf(model))
        assertTrue("ACE-Step's own", "note = musicNote(music.onCpu, music.npuWrong, music.cpuOnly)" in cards)
        assertTrue("an import's", "note = musicNote(row.onCpu, row.npuWrong, row.cpuOnly)" in cards)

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
        // ⭐ On cores without the int8 matrix instructions the processor is why, so the NPU is not blamed ([MusicNode.saysNotHere] does the same for the others).
        assertTrue("the covers' row", "npuWrong = CpuFeatures.hasI8mm && !$node.coversOn(DeviceProbe.caps())" in body("refreshMusicCover"))
        assertTrue("an import's row", "${says}mi.idOf(name), DeviceProbe.caps(), installed = true)" in body("refreshMusicImports"))
    }
}
