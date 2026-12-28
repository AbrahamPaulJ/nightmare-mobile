package com.abrah.nightmare

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Our own SDXL files for the 8 Gen 2 and the 8s chips (2026-12-29): plain ones, and the SDXL Swap models with LoRA. */
class SdxlOldChipBuildsTest {

    private fun chip(soc: String, arch: Int, vtcm: Int = 8) = DeviceProbe.Caps(arch = arch, vtcmMb = vtcm, measured = true, soc = soc)

    private fun plain(c: DeviceProbe.Caps) = ModelCatalog.plainSdxlModels.map { it.buildFor(c)?.tier }

    private fun swap(c: DeviceProbe.Caps) = ModelCatalog.sdxlSwapModels.map { it.buildFor(c)?.tier }

    private fun both(tier: String?) = listOf(tier, tier)

    @Test
    fun the8Gen2AndThe8Gen3GetThe8MbFile() {
        val gen2 = chip("SM8550", 73)
        val gen3 = chip("SM8650", 75)
        assertEquals(both(ModelCatalog.TIER_SWAP_V73), plain(gen2))
        assertEquals(both(ModelCatalog.TIER_SDXL_V75), plain(gen3))
        for (c in listOf(gen2, gen3)) assertEquals(c.soc, both(ModelCatalog.TIER_SWAP_V73), swap(c))
    }

    /** ⚠ The 8s Gen 4 has 8 MB like the 8 Gen 2, and refuses a file that asks for fp16 (GitHub #168). */
    @Test
    fun the8sChipsGetThe4MbFile() {
        for (c in listOf(chip("SM8635", 73, vtcm = 4), chip("SM8735", 73))) {
            assertEquals(c.soc, both(ModelCatalog.TIER_SDXL_4MB), plain(c))
            assertEquals(c.soc, both(ModelCatalog.TIER_SDXL_4MB), swap(c))
        }
    }

    @Test
    fun aV73ChipWith4MbOfMemoryGetsThe4MbFile() {
        assertEquals(both(ModelCatalog.TIER_SDXL_4MB), plain(chip("SM8550", 73, vtcm = 4)))
    }

    @Test
    fun a2MbChipAndTheOlderOnesGetNone() {
        for (c in listOf(chip("SM7675", 73, vtcm = 2), chip("SM7635", 73, vtcm = 2), chip("SM8450", 69), chip("SM8350", 68))) {
            assertEquals(c.soc, both(null), plain(c))
            assertEquals(c.soc, both(null), swap(c))
        }
    }

    /** ⚠ The Swap models keep their v79 files there; a changed pick would ask everyone to download again. */
    @Test
    fun the8EliteKeepsItsSwapFiles() {
        for (c in listOf(chip("SM8750", 79), chip("SM8850", 81))) {
            assertEquals(c.soc, both(ModelCatalog.TIER_DIT), swap(c))
            assertEquals(c.soc, both(ModelCatalog.TIER_SDXL_V75), plain(c))
        }
    }

    @Test
    fun noFileThatAsksForFp16IsOfferedToAChipWithoutIt() {
        for (soc in DeviceProbe.NO_FP16_SOCS.keys) for (m in ModelCatalog.plainSdxlModels + ModelCatalog.sdxlSwapModels) {
            assertFalse("${m.id} on $soc", m.builds.filter { it.needsFp16 }.any { it.runsOn(chip(soc, 73)) })
        }
    }

    /** ⭐ Illustrious' v73 files take a LoRA alone: ControlNet and IP-Adapter say so before the download too. */
    @Test
    fun whatAFileTakesFollowsThePhonesOwnFile() {
        val m = ModelCatalog.byId("illustrious_xl_swap")!!
        assertEquals(setOf("lora", "cn", "ip"), m.offeredFeatures(chip("SM8750", 79)))
        for (c in listOf(chip("SM8550", 73), chip("SM8650", 75), chip("SM8635", 73, vtcm = 4), chip("SM8735", 73))) {
            assertEquals(c.soc, setOf("lora"), m.offeredFeatures(c))
        }
    }

    /** ⚠ The Swap models' own repo has the v79 files alone. */
    @Test
    fun everyV73FileIsFetchedFromItsOwnRepo() {
        for (m in ModelCatalog.plainSdxlModels + ModelCatalog.sdxlSwapModels) for (b in m.builds) {
            val base = if (b.minArch < 79) ModelCatalog.SDXL_OWN_BASE_URL else ModelCatalog.SDXL_SWAP_BASE_URL
            assertEquals(base + b.archive, m.url(b))
        }
    }

    /** ⭐ Phone details' SDXL line. The 7+ Gen 3 and 7s Gen 3 have 2 MB, the 8 Gen 1 and 888 an older NPU. */
    @Test
    fun phoneDetailsSayWhatTheCatalogueOffers() {
        for (c in listOf(chip("SM8550", 73), chip("SM8635", 73, vtcm = 4), chip("SM8735", 73), chip("SM8650", 75), chip("SM8750", 79))) {
            assertTrue(c.soc, ModelCatalog.sdxlRunsOn(c))
        }
        for (c in listOf(chip("SM7675", 73, vtcm = 2), chip("SM7635", 73, vtcm = 2), chip("SM8450", 69), chip("SM8350", 68))) {
            assertFalse(c.soc, ModelCatalog.sdxlRunsOn(c))
        }
    }

    /** ⚠ "needs v73+ with 4 MB" in five languages is the smallest file's own requirement. */
    @Test
    fun theRequirementInTheTextIsTheSmallestFiles() {
        val all = (ModelCatalog.sdxlModels + ModelCatalog.plainSdxlModels + ModelCatalog.sdxlSwapModels).flatMap { it.builds }
        assertEquals(73 to 4, all.minOf { it.minArch } to all.minOf { it.minVtcmMb })
        val res = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }
        for (l in listOf("", "-ru", "-zh", "-ja", "-ko")) {
            val line = res.resolve("values$l/strings.xml").readLines().single { "\"device_sdxl_requirement\"" in it }
            assertTrue(l, "v73" in line && Regex("4 (MB|МБ)").containsMatchIn(line))
        }
    }

    /** ⚠ The size is the installer's only check, and a 231-token file without its marker is read as 77 tokens. */
    @Test
    fun everyFileHasItsSizeAndMarker() {
        val all = ModelCatalog.plainSdxlModels + ModelCatalog.sdxlSwapModels
        for (m in all) {
            assertTrue(m.id, m.wanted(CustomModels.LONG_CONTEXT_FILE))
            for (b in m.builds) assertTrue(b.archive, b.bytes > 3_000_000_000L && b.archive.endsWith("${b.tier}.zip"))
            assertTrue(m.id, m in ModelCatalog.builtIn)
        }
        assertEquals(all.size, all.map { it.label }.toSet().size)
    }
}
