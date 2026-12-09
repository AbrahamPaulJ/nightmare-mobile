package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Mr.J's tab (the user, 2026-12-09): his Hugging Face listings into entries, by the shapes his repos had that day. */
@RunWith(RobolectricTestRunner::class)
class MrjCatalogTest {

    @Test
    fun ditFilesBecomeEntriesWithTheirFamily() {
        val tree = """[
            {"type":"file","path":"Klein-9B-jibMixKlein_v10Temptation-Q4_0.gguf","size":5250000000},
            {"type":"file","path":"krea2-kromafineTurbo-Q4_0.gguf","size":7670000000},
            {"type":"file","path":"zit-lexivisionII_lexivisionZV104step-Q4_0.gguf","size":4510000000},
            {"type":"file","path":"moss-image-finalcut-6step-Q4_0.gguf","size":3330000000},
            {"type":"file","path":"waiANIMA_v10Base10-Q4_0.gguf","size":1250000000},
            {"type":"file","path":"flux1-gonzalomoChroma_v12FP8UNET-Q4_0.gguf","size":6780000000},
            {"type":"file","path":"flux3Klein_klein_3299303-Q4_0.gguf","size":3510000000},
            {"type":"file","path":"README.md","size":100},
            {"type":"directory","path":"pics"}
        ]"""
        val e = MrjCatalog.ditEntries(tree)
        assertEquals(7, e.size)
        val by = e.associateBy { it.file }
        assertEquals(Family.FLUX2, by.getValue("Klein-9B-jibMixKlein_v10Temptation-Q4_0.gguf").family)
        assertEquals(Family.KREA2, by.getValue("krea2-kromafineTurbo-Q4_0.gguf").family)
        assertEquals(Family.ZIMAGE, by.getValue("zit-lexivisionII_lexivisionZV104step-Q4_0.gguf").family)
        assertEquals(Family.MOSS, by.getValue("moss-image-finalcut-6step-Q4_0.gguf").family)
        assertEquals(Family.ANIMA_DIT, by.getValue("waiANIMA_v10Base10-Q4_0.gguf").family)
        assertEquals(Family.FLUX1, by.getValue("flux1-gonzalomoChroma_v12FP8UNET-Q4_0.gguf").family)
        assertEquals(Family.FLUX3, by.getValue("flux3Klein_klein_3299303-Q4_0.gguf").family)
        // ⭐ The adult-named one is marked, the plain one is not.
        assertTrue(by.getValue("Klein-9B-jibMixKlein_v10Temptation-Q4_0.gguf").mature)
        assertFalse(by.getValue("moss-image-finalcut-6step-Q4_0.gguf").mature)
        // ⭐ An id a folder can be named, with no quant suffix.
        assertEquals("mrj_krea2-kromafineTurbo", by.getValue("krea2-kromafineTurbo-Q4_0.gguf").id)
        assertTrue(e.all { CustomModels.isValidName(it.id) })
    }

    @Test
    fun aQnnRepoGivesThisChipItsTier() {
        val tree = """[
            {"type":"file","path":"hyperspire_v50_qnn2.28_8gen1.zip","size":1238260421},
            {"type":"file","path":"hyperspire_v50_qnn2.28_8gen2.zip","size":1237168159},
            {"type":"file","path":"hyperspire_v50_qnn2.28_min.zip","size":1244200929}
        ]"""
        val v79 = MrjCatalog.qnnEntry("Mr-J-369/HyperSpire-V5-SD1.5-qnn2.28", tree, 79)!!
        assertEquals("hyperspire_v50_qnn2.28_8gen2.zip", v79.file)
        assertEquals(MrjCatalog.Kind.SD15, v79.kind)
        assertEquals("hyperspire_v50_qnn2.28_8gen1.zip", MrjCatalog.qnnEntry("Mr-J-369/HyperSpire-V5-SD1.5-qnn2.28", tree, 69)!!.file)
        assertEquals("hyperspire_v50_qnn2.28_min.zip", MrjCatalog.qnnEntry("Mr-J-369/HyperSpire-V5-SD1.5-qnn2.28", tree, 66)!!.file)
    }

    @Test
    fun sdxlNeedsAnEightGenThreeAndUpscalersAreKnown() {
        val sdxl = """[{"type":"file","path":"IntoRealism_Ultra_V11_qnn2.28_8gen3.zip","size":3789403504}]"""
        assertEquals(MrjCatalog.Kind.SDXL, MrjCatalog.qnnEntry("Mr-J-369/intorealismUltra_v11-SDXL-qnn2.28", sdxl, 79)!!.kind)
        // ⭐ No zip for a v73 chip: still listed, marked as not for this phone, so "Fits this phone" can hide it.
        val v73 = MrjCatalog.qnnEntry("Mr-J-369/intorealismUltra_v11-SDXL-qnn2.28", sdxl, 73)!!
        assertEquals(MrjCatalog.Fit.NO, v73.fit)
        assertEquals(MrjCatalog.Fit.OK, MrjCatalog.qnnEntry("Mr-J-369/intorealismUltra_v11-SDXL-qnn2.28", sdxl, 79)!!.fit)
        assertNull(MrjCatalog.qnnEntry("Mr-J-369/empty", "[]", 79))
        val up = """[{"type":"file","path":"upscaler_realistic_qnn2.28_8gen2.zip","size":19144622}]"""
        assertEquals(MrjCatalog.Kind.UPSCALER, MrjCatalog.qnnEntry("Mr-J-369/4x-UltraSharp", up, 79)!!.kind)
    }

    @Test
    fun newestFirstUsesTheUploadOrWhenARefreshFirstSawIt() {
        val tree = """[{"type":"file","path":"moss-a-Q4_0.gguf","size":1,"lastCommit":{"date":"2026-12-07T20:38:46.000Z"}}]"""
        val e = MrjCatalog.ditEntries(tree).single()
        assertEquals(java.time.Instant.parse("2026-12-07T20:38:46Z").toEpochMilli(), e.date)
        assertEquals(0L, MrjCatalog.epochOf("not a date"))
        // ⭐ The first fetch marks nothing new; a later Refresh dates only what it had not seen.
        assertEquals(mapOf("a" to 0L, "b" to 0L), MrjCatalog.seenAfter(null, listOf("a", "b"), 99L))
        assertEquals(mapOf("a" to 5L, "b" to 99L), MrjCatalog.seenAfter(mapOf("a" to 5L), listOf("a", "b"), 99L))
        assertEquals(e.date, MrjCatalog.dated(e, mapOf(e.key to 1L)).date)
        val later = e.date + 1000
        assertEquals(later, MrjCatalog.dated(e, mapOf(e.key to later)).date)
    }

    @Test
    fun theTabFiltersAndSorts() {
        fun e(file: String, kind: MrjCatalog.Kind, bytes: Long, date: Long, fit: MrjCatalog.Fit = MrjCatalog.Fit.OK) =
            MrjCatalog.Entry("r/$file", file, bytes, kind, MrjCatalog.familyOfName(file), MrjCatalog.idOf(file),
                MrjCatalog.labelOf(file), false, date, fit)
        val rows = listOf(
            HarnessViewModel.MrjRow(e("moss-b-Q4_0.gguf", MrjCatalog.Kind.DIT, 3, 10), installed = false, progress = null),
            HarnessViewModel.MrjRow(e("krea2-a-Q4_0.gguf", MrjCatalog.Kind.DIT, 7, 30), installed = true, progress = null),
            HarnessViewModel.MrjRow(e("big_sdxl.zip", MrjCatalog.Kind.SDXL, 4, 20, MrjCatalog.Fit.NO), installed = false, progress = null),
        )
        fun names(r: List<HarnessViewModel.MrjRow>) = r.map { it.entry.file }
        val all = com.abrah.nightmare.ui.MrjSort.NEWEST
        // ⭐ Fits this phone hides only what is sure not to run.
        assertEquals(listOf("krea2-a-Q4_0.gguf", "moss-b-Q4_0.gguf"), names(com.abrah.nightmare.ui.mrjFilter(rows, "", null, null, true, all)))
        assertEquals(listOf("krea2-a-Q4_0.gguf", "big_sdxl.zip", "moss-b-Q4_0.gguf"), names(com.abrah.nightmare.ui.mrjFilter(rows, "", null, null, false, all)))
        assertEquals(listOf("moss-b-Q4_0.gguf", "big_sdxl.zip", "krea2-a-Q4_0.gguf"),
            names(com.abrah.nightmare.ui.mrjFilter(rows, "", null, null, false, com.abrah.nightmare.ui.MrjSort.SIZE)))
        assertEquals(listOf("moss-b-Q4_0.gguf"), names(com.abrah.nightmare.ui.mrjFilter(rows, "MOSS", null, null, true, all)))
        assertEquals(listOf("moss-b-Q4_0.gguf"), names(com.abrah.nightmare.ui.mrjFilter(rows, "", null, false, true, all)))
        assertEquals(listOf("krea2-a-Q4_0.gguf"), names(com.abrah.nightmare.ui.mrjFilter(rows, "", "Krea 2", null, true, all)))
    }
}
