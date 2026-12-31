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

    /** ⭐ Audit A06-4: a chip known not to be a Snapdragon has no NPU for a QNN file: none is offered as fitting. */
    @Test
    fun aPhoneWithNoSnapdragonIsOfferedNoQnnFile() {
        val tree = """[{"type":"file","path":"hyperspire_v50_qnn2.28_min.zip","size":1244200929}]"""
        val sd15 = MrjCatalog.qnnEntry("Mr-J-369/HyperSpire-V5-SD1.5-qnn2.28", tree, 68)!!
        val up = MrjCatalog.qnnEntry("Mr-J-369/4x-UltraSharp", """[{"type":"file","path":"upscaler_realistic_qnn2.28_min.zip","size":19144622}]""", 68)!!
        assertEquals(MrjCatalog.Fit.OK, sd15.fit)
        val mediatek = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "MT6989", qualcomm = false)
        assertEquals(MrjCatalog.Fit.NO, MrjCatalog.fitFor(sd15, mediatek))
        assertEquals(MrjCatalog.Fit.NO, MrjCatalog.fitFor(up, mediatek))
        // A Snapdragon of the same tier keeps the offer.
        val snapdragon = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = true, soc = "SM8350")
        assertEquals(MrjCatalog.Fit.OK, MrjCatalog.fitFor(sd15, snapdragon))
    }

    /** ⭐ Abraham, 2027-01-01: a DiT whose family has no build for this phone probably won't run; an unknown chip or family is only unsure. */
    @Test
    fun aDitWithNoBuildForThisPhoneIsUnlikely() {
        fun dit(name: String) = MrjCatalog.ditEntries("""[{"type":"file","path":"$name-Q4_0.gguf","size":1}]""").single()
        val files = listOf("moss-a", "flux2-klein-4b-a", "krea2-a", "zimage-a").map(::dit)
        val gb = 1L shl 30
        val phones = linkedMapOf(
            "8 Elite 12 GB" to DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11 * gb),
            "8 Elite 8 GB" to DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 15 * gb / 2),
            "8 Gen 3 8 GB" to DeviceProbe.Caps(75, 8, true, "SM8650", ramBytes = 15 * gb / 2),
            "8 Gen 2 12 GB" to DeviceProbe.Caps(73, 8, true, "SM8550", ramBytes = 11 * gb),
            "8s Gen 3 12 GB" to DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 11 * gb),
            "8s Gen 3 8 GB" to DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 15 * gb / 2),
            "8 Gen 1 12 GB" to DeviceProbe.Caps(69, 8, true, "SM8450", ramBytes = 11 * gb),
            "888 8 GB" to DeviceProbe.Caps(68, 2, true, "SM8350", ramBytes = 15 * gb / 2),
            "MediaTek 12 GB" to DeviceProbe.Caps(68, 2, false, "MT6989", ramBytes = 11 * gb, qualcomm = false),
        )
        val got = listOf(true, false).flatMap { cl ->
            DitGpu.openClForTest = cl
            phones.map { (n, c) -> "$n opencl=$cl: " + files.joinToString(" ") { MrjCatalog.fitFor(it, c).name } }
        }
        DitGpu.openClForTest = null
        java.io.File("build/mrj-table.txt").writeText(got.joinToString("\n"))
        fun fit(name: String, phone: String) = MrjCatalog.fitFor(dit(name), phones.getValue(phone))
        assertEquals("the control", MrjCatalog.Fit.OK, fit("krea2-a", "8 Elite 12 GB"))
        assertEquals("by RAM", MrjCatalog.Fit.UNLIKELY, fit("krea2-a", "8 Elite 8 GB"))
        assertEquals("by chip", MrjCatalog.Fit.UNLIKELY, fit("krea2-a", "8s Gen 3 12 GB"))
        assertEquals("no family in its name", MrjCatalog.Fit.UNSURE, fit("somemodel", "8s Gen 3 12 GB"))
        val unknown = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 2, false, "SM9999", ramBytes = 15 * gb / 2)
        assertFalse(unknown.known)
        assertEquals("a chip not known yet", MrjCatalog.Fit.UNSURE, MrjCatalog.fitFor(dit("krea2-a"), unknown))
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
        val newest = com.abrah.nightmare.ui.MrjSort.NEWEST
        fun sections(r: List<HarnessViewModel.MrjRow>, query: String = "", kind: String? = null, sort: com.abrah.nightmare.ui.MrjSort = newest) =
            com.abrah.nightmare.ui.mrjSections(r, query, kind, sort)
        // ⭐ The middle of a run-together file name.
        val real = rows + HarnessViewModel.MrjRow(e("cyberrealistic-Q4_0.gguf", MrjCatalog.Kind.DIT, 3, 5), installed = false, progress = null)
        assertEquals(listOf("cyberrealistic-Q4_0.gguf"), names(sections(real, "realistic Q4").available))
        // ⭐ Three parts, as every chip's: what cannot run is at the bottom, not hidden.
        val s = sections(rows)
        assertEquals(listOf("krea2-a-Q4_0.gguf"), names(s.installed))
        assertEquals(listOf("moss-b-Q4_0.gguf"), names(s.available))
        assertEquals(listOf("big_sdxl.zip"), names(s.unsupported))
        // ⚠ "May not run" is the person's call, and bytes that are here or coming are never down there.
        val may = HarnessViewModel.MrjRow(e("may.zip", MrjCatalog.Kind.SDXL, 1, 40, MrjCatalog.Fit.UNSURE), installed = false, progress = null)
        val half = HarnessViewModel.MrjRow(e("half.zip", MrjCatalog.Kind.SDXL, 9, 1, MrjCatalog.Fit.NO), installed = false, progress = null, partial = true)
        // ⭐ A family with no build for this phone is down there with them (Abraham, 2027-01-01), a stopped download of one is not.
        val unlikely = HarnessViewModel.MrjRow(e("krea2-u-Q4_0.gguf", MrjCatalog.Kind.DIT, 8, 2, MrjCatalog.Fit.UNLIKELY), installed = false, progress = null)
        assertEquals(listOf("big_sdxl.zip", "krea2-u-Q4_0.gguf"), names(sections(rows + unlikely).unsupported))
        assertTrue("krea2-u-Q4_0.gguf" in names(sections(rows + unlikely.copy(resumes = true)).available))
        assertTrue("krea2-u-Q4_0.gguf" in names(sections(rows + unlikely.copy(installed = true)).installed))
        val more = rows + may + half
        assertEquals(listOf("may.zip", "moss-b-Q4_0.gguf", "half.zip"), names(sections(more).available))
        assertEquals(listOf("may.zip", "moss-b-Q4_0.gguf", "half.zip"), names(sections(more, sort = com.abrah.nightmare.ui.MrjSort.SIZE).available))
        assertEquals("by name", names(sections(more).available).toSet(), names(sections(more, sort = com.abrah.nightmare.ui.MrjSort.NAME).available).toSet())
        // ⭐ Search and family together.
        assertEquals(listOf("moss-b-Q4_0.gguf"), names(sections(rows, "MOSS").available))
        assertEquals(listOf("krea2-a-Q4_0.gguf"), names(sections(rows, "", "Krea 2").let { it.installed + it.available + it.unsupported }))
        assertEquals(emptyList<String>(), names(sections(rows, "moss", "Krea 2").let { it.installed + it.available + it.unsupported }))
        // …his families, upscalers last.
        val up = HarnessViewModel.MrjRow(e("up.bin", MrjCatalog.Kind.UPSCALER, 1, 1), installed = false, progress = null)
        val list = com.abrah.nightmare.ui.mrjFamilies(listOf(up) + rows)
        assertEquals(listOf(4, 1, 1, 1, 1), list.map { it.count })
        assertEquals(listOf(null, "Krea 2", "MOSS-Image", "SDXL"), list.dropLast(1).map { it.key })
    }

    /**
     * ⭐⭐ `Mr-J-369/SDXL-Qualcomm` (2026-12-14): six SDXL models, one `_qnn2.51_8sgen3` zip each, built v73 / 4 MB VTCM
     * (read off the binaries). Such a context runs on every v73+ HTP with 4 MB or more (the S25, v79, rendered one on
     * 1.6.386), but the tab knew no `8sgen3` tier and showed the repo as one model, not for this phone, on every phone.
     */
    @Test
    fun mrJsEightSGenThreeSdxlRunsOnEveryV73PhoneWithFourMb() {
        val f = "animagine-xl-3.1_qnn2.51_8sgen3.zip"
        assertEquals(f, MrjCatalog.tierFile(listOf(f), 79))                   // S25 Ultra
        assertEquals(f, MrjCatalog.tierFile(listOf(f), 73, 4))                // 8s Gen 3
        assertEquals(f, MrjCatalog.tierFile(listOf(f), 73, 8))                // 8 Gen 2, 8s Gen 4
        assertNull(MrjCatalog.tierFile(listOf(f), 73, 2))                     // a 2 MB v73
        assertNull(MrjCatalog.tierFile(listOf(f), 69, 8))                     // 8 Gen 1
        assertEquals(MrjCatalog.Fit.OK, MrjCatalog.qnnEntry("Mr-J-369/SDXL-Qualcomm", sdxlQualcomm, 79)!!.fit)
    }

    /** The tree `SDXL-Qualcomm` had on 2026-12-14. */
    private val sdxlQualcomm = """[
        {"type":"file","path":".gitattributes","size":1519},
        {"type":"file","path":"ApexBDSMxlV3XnEwGeNx_qnn2.51_8sgen3.zip","size":3361776883},
        {"type":"file","path":"README.md","size":894},
        {"type":"file","path":"animagine-xl-3.1_qnn2.51_8sgen3.zip","size":3544520295},
        {"type":"file","path":"iNiverseMixXL_Real_V20_qnn2.51_8sgen3.zip","size":3776060269},
        {"type":"file","path":"intorealismUltra_v12_qnn2.51_8sgen3.zip","size":3775260767},
        {"type":"file","path":"lustify_v9_finalsdxl__qnn2.51_8sgen3.zip","size":3741721784},
        {"type":"file","path":"unnamedixlRealisticModel_v7_qnn2.51_8sgen3.zip","size":3740821942}
    ]"""

    /** ⭐ Each of the six is its own model, its own id and label, mature names behind the mature switch. */
    @Test
    fun aRepoOfSeveralModelsListsEachOne() {
        for ((arch, vtcm) in listOf(79 to 8, 73 to 4, 73 to 8, 75 to 8)) {
            val e = MrjCatalog.qnnEntries("Mr-J-369/SDXL-Qualcomm", sdxlQualcomm, arch, vtcm)
            assertEquals("$arch/$vtcm", 6, e.size)
            assertTrue(e.all { it.fit == MrjCatalog.Fit.OK && it.kind == MrjCatalog.Kind.SDXL && it.file.endsWith("_8sgen3.zip") })
            assertEquals(6, e.map { it.id }.distinct().size)
            assertTrue(e.all { CustomModels.isValidName(it.id) })
        }
        val by = MrjCatalog.qnnEntries("Mr-J-369/SDXL-Qualcomm", sdxlQualcomm, 79).associateBy { it.file }
        val ani = by.getValue("animagine-xl-3.1_qnn2.51_8sgen3.zip")
        assertEquals("animagine xl 3.1", ani.label)
        assertEquals("mrj_animagine-xl-3.1", ani.id)
        assertEquals(3544520295L, ani.bytes)
        assertFalse(ani.mature)
        assertTrue(by.getValue("lustify_v9_finalsdxl__qnn2.51_8sgen3.zip").mature)
        assertTrue(by.getValue("ApexBDSMxlV3XnEwGeNx_qnn2.51_8sgen3.zip").mature)
        // ⭐ The zip the old code showed for the whole repo keeps the repo's id: an install of it still reads as installed.
        assertEquals("mrj_SDXL-Qualcomm", by.getValue("unnamedixlRealisticModel_v7_qnn2.51_8sgen3.zip").id)
        // ⭐ Older chips: listed, sure not to run.
        assertTrue(MrjCatalog.qnnEntries("Mr-J-369/SDXL-Qualcomm", sdxlQualcomm, 69, 8).all { it.fit == MrjCatalog.Fit.NO })
        assertTrue(MrjCatalog.qnnEntries("Mr-J-369/SDXL-Qualcomm", sdxlQualcomm, 68, 2).all { it.fit == MrjCatalog.Fit.NO })
    }

    /** ⭐ Two versions in one repo (`intorealismUltra_v11-SDXL-qnn2.28`): v10 was shown under v11's name. */
    @Test
    fun twoVersionsInOneRepoAreTwoModels() {
        val tree = """[
            {"type":"file","path":"IntoRealism_Ultra_V11_qnn2.28_8gen3.zip","size":3789403504},
            {"type":"file","path":"intorealismUltra_v10-SDXL-qnn2.28_8gen3.zip","size":3647698284}
        ]"""
        val e = MrjCatalog.qnnEntries("Mr-J-369/intorealismUltra_v11-SDXL-qnn2.28", tree, 79).associateBy { it.file }
        assertEquals(2, e.size)
        assertEquals("IntoRealism Ultra V11", e.getValue("IntoRealism_Ultra_V11_qnn2.28_8gen3.zip").label)
        assertEquals("intorealismUltra v10", e.getValue("intorealismUltra_v10-SDXL-qnn2.28_8gen3.zip").label)
        // v75 SDXL at 8 MB: not on a v73 phone, nor on a 4 MB one.
        assertTrue(MrjCatalog.qnnEntries("Mr-J-369/intorealismUltra_v11-SDXL-qnn2.28", tree, 73, 4).all { it.fit == MrjCatalog.Fit.NO })
    }

    /** ⚠ An 8s Gen 3 (v73, 4 MB) was handed `8gen2` SD 1.5, an 8 MB context its HTP refuses: `min` is its tier. */
    @Test
    fun vtcmPicksTheTierAsMuchAsArch() {
        val tree = """[
            {"type":"file","path":"hyperspire_v50_qnn2.28_8gen1.zip","size":1238260421},
            {"type":"file","path":"hyperspire_v50_qnn2.28_8gen2.zip","size":1237168159},
            {"type":"file","path":"hyperspire_v50_qnn2.28_min.zip","size":1244200929}
        ]"""
        val e = MrjCatalog.qnnEntries("Mr-J-369/HyperSpire-V5-SD1.5-qnn2.28", tree, 73, 4).single()
        assertEquals("hyperspire_v50_qnn2.28_min.zip", e.file)
        assertEquals("HyperSpire V5", e.label)
        assertEquals("mrj_HyperSpire-V5-SD1.5-qnn2", e.id)  // the id it always had
        // ⭐ Both 8sgen3 and 8gen3 present: a full-VTCM v75+ phone takes 8gen3, an 8s Gen 3 the 4 MB one.
        val both = listOf("m_qnn2.51_8gen3.zip", "m_qnn2.51_8sgen3.zip")
        assertEquals("m_qnn2.51_8gen3.zip", MrjCatalog.tierFile(both, 79, 8))
        assertEquals("m_qnn2.51_8sgen3.zip", MrjCatalog.tierFile(both, 73, 4))
        assertEquals("animagine-xl-3.1", MrjCatalog.modelStem("animagine-xl-3.1_qnn2.51_8sgen3.zip"))
    }

    /** ⭐ The 8s Gen 3 is tabled at 4 MB, so it gets the `8sgen3` tier before a measurement; a measurement still wins. */
    @Test
    fun theEightSGenThreeIsTabledAtFourMb() {
        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MODEL", "SM8635")
            DeviceProbe.measuredForTest(null)
            assertEquals(4, DeviceProbe.caps().vtcmMb)
            assertEquals(73, DeviceProbe.caps().arch)
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MODEL", "")
        }
    }

    /** ⭐ Review round 2, network-clients-4: the list follows the download mirror, and falls back to huggingface.co. */
    @Test
    fun theListIsReadThroughTheMirrorThenHuggingFace() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(listOf("https://huggingface.co/api"), MrjCatalog.apiOrigins())
        try {
            Prefs.setDownloadBase(ctx, Prefs.HF_MIRROR)
            assertEquals(listOf("https://hf-mirror.com/api", "https://huggingface.co/api"), MrjCatalog.apiOrigins())
        } finally {
            Prefs.setDownloadBase(ctx, Prefs.HF_ORIGIN)
        }
        val asked = mutableListOf<String>()
        val got = MrjCatalog.firstThatAnswers(listOf("https://files.lan/api", "https://huggingface.co/api")) { o ->
            asked += o
            if ("files.lan" in o) throw java.io.IOException("404 from $o") else "list"
        }
        assertEquals("list", got)
        assertEquals(listOf("https://files.lan/api", "https://huggingface.co/api"), asked)
        val e = runCatching { MrjCatalog.firstThatAnswers<String>(listOf("a", "b")) { o -> throw java.io.IOException("down $o") } }.exceptionOrNull()
        assertEquals("down a", e?.message)
    }
}
