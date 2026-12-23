package com.abrah.nightmare.ui

import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The Models browser's pure half: which rows a chip, a query and a family
 * show, and in which section — Installed, Available, or "Not for this phone".
 */
class ModelBrowserTest {

    private val specs = ModelCatalog.builtIn
    private fun spec(id: String) = specs.first { it.id == id }

    private val absInpaint = specs.first { it.backendType == ModelCatalog.SD15_NPU_INPAINT }
    private val flux = specs.first { it.family == Family.FLUX2 }
    private val sd15 = spec(com.abrah.nightmare.V1_MODEL)
    private val sdxl = specs.first { it.family == Family.SDXL }

    private fun row(s: com.abrah.nightmare.ModelSpec, installed: Boolean = false, selected: Boolean = false, supported: Boolean = true) =
        ModelRow(spec = s, build = if (supported) s.builds.first() else null, installed = installed, selected = selected)

    @Test
    fun kindsSplitByCapability() {
        assertTrue(absInpaint.isInpaintModel())
        assertFalse(sd15.isInpaintModel())
        assertTrue(matchesKind(flux, ModelKind.EDIT))
        assertFalse(matchesKind(sd15, ModelKind.EDIT))
        assertTrue(matchesKind(absInpaint, ModelKind.INPAINT))
        assertTrue(matchesKind(sd15, ModelKind.GENERATE))
        assertFalse(matchesKind(sd15, ModelKind.VIDEO))
    }

    @Test
    fun queryMatchesNameFamilyAndCapabilityNeverThePrompt() {
        assertTrue(matchesQuery(flux, "flux"))
        assertTrue(matchesQuery(absInpaint, "inpaint"))
        assertTrue(matchesQuery(sd15, "  "))
        assertFalse(matchesQuery(sd15, "flux"))
        // ⭐ "anime" finds an anime checkpoint by what it is for.
        val anime = specs.first { it.id == "anythingv5" }
        assertTrue(matchesQuery(anime, "anime"))
        assertTrue(matchesQuery(sd15, "realistic"))
        // ⚠ "masterpiece" and "grass" are words of starter prompts.
        assertEquals(emptyList<String>(), specs.filter { matchesQuery(it, "masterpiece") || matchesQuery(it, "grass") }.map { it.id })
    }

    /** ⭐ #6288: the search's word rule also finds the video, upscaler and tool cards. */
    @Test
    fun theWordRuleIsSharedWithTheOtherCards() {
        assertTrue(matchesWords("Wan 2.2 Turbo video", "wan"))
        assertTrue(matchesWords("neodragon video text image", "Video"))
        assertFalse(matchesWords("4x UltraSharp upscale", "wan"))
        assertTrue(matchesWords("anything", "  "))
    }

    /** ⚠ 1.6.467 to 1.6.476 dropped the one and two letter ends of a name: "xl" missed AnimagineXL and the whole SDXL family. */
    @Test
    fun theShortEndOfANameIsAWord() {
        assertEquals(1, searchRank("AnimagineXL", "", "xl"))
        assertEquals(1, searchRank("AnythingV5", "", "v5"))
        assertEquals("every SDXL model", specs.filter { it.family == Family.SDXL }.map { it.id }, specs.filter { it.family == Family.SDXL && matchesQuery(it, "xl") }.map { it.id })
        assertFalse(matchesQuery(sd15, "xl"))
        // ⚠ The rule itself holds: a word starts there, "ace" is not in a face.
        assertEquals(null, searchRank("Fix faces", "surface", "ace"))
    }

    // ---- the search's one list, every kind of card (the user, 2026-12-22) --------------------------------------------

    private fun card(name: String, type: String, installed: Boolean = false) = ModelHit(name, type, installed) {}

    /** ⭐ The real names: the catalogue, and the cards beside it as [ModelsScreen] names them. */
    private val cards = specs.map { card(it.label, typeWords(it)) } +
        ModelCatalog.video.map { card(it.label, typeWords(it) + " video motion") } +
        listOf("ACE-Step 1.5", "ACE-Step 1.5 XL", "YuE2 3B", "ACE-Music V1 Flash", "YuE2 cover").map { card(it, "music song audio lyrics sing") } +
        listOf("UltraSharp 4x", "Remacri 4x", "Anime 4x", "Realistic 4x").map { card(it, "$it upscale upscaler") } +
        listOf(card("Fix faces", "tool adetailer face hand fix"), card("Smooth motion", "tool ifrnet smooth motion frames fps interpolation video"))

    private fun find(q: String, from: List<ModelHit> = cards) = searchHits(from, q).map { it.name }

    @Test
    fun realWordsFindWhatTheyName() {
        // ⚠ "ace" is in "face" and in the prompts of the SDXL models: none of those.
        assertEquals(listOf("ACE-Step 1.5", "ACE-Step 1.5 XL", "ACE-Music V1 Flash"), find("ace"))
        assertEquals(listOf("YuE2 3B", "YuE2 cover"), find("yue"))
        assertEquals(find("yue"), find("yue2"))
        assertEquals(listOf("Remacri 4x"), find("remacri"))
        assertEquals("a typo", emptyList<String>(), find("remcari"))
        for (q in listOf("moss", "klein", "flux 2", "anima", "anime", "wan", "sdxl", "inpaint", "upscale")) assertTrue(q, find(q).isNotEmpty())
        assertEquals(find("flux 2"), find("flux2"))
        assertTrue(find("flux2").toString(), find("flux2").all { "FLUX.2" in it || "flux" in it.lowercase() })
        assertTrue(find("moss").first().startsWith("MOSS"))
        assertTrue(find("klein").all { "klein" in it.lowercase() })
        assertTrue(find("anima").first().startsWith("Anima"))
        assertEquals("its name says it", "Anime 4x", find("anime").first())
        assertTrue("…and the checkpoints that are for it", find("anime").containsAll(listOf("AnythingV5", "Anime 4x")))
        assertTrue(find("wan").first().startsWith("Wan"))
        assertTrue(find("inpaint").contains("AbsoluteReality Inpaint"))
        assertEquals(4, find("upscale").size)
        assertTrue(find("video").containsAll(ModelCatalog.video.map { it.label }))
    }

    @Test
    fun theNameFirstThenItsTypeAndInstalledFirstWithinEach() {
        val from = listOf(
            card("Turbo thing", "flux"), card("My flux mix", ""), card("My flux copy", "", installed = true),
            card("FLUX.2 9B", ""), card("FLUX.2 4B", "", installed = true), card("Deflux", ""),
        )
        assertEquals(listOf("FLUX.2 4B", "FLUX.2 9B", "My flux copy", "My flux mix", "Turbo thing"), find("flux", from))
        assertEquals("every word", listOf("FLUX.2 9B"), find("9 flux", from))
        assertEquals("a run-together name", listOf("AbsoluteReality"), find("reality", listOf(card("AbsoluteReality", ""), card("Unreality", ""))))
        assertEquals(emptyList<String>(), find("%%", from))
    }

    @Test
    fun unsupportedGoToTheirOwnSectionAndInUseLeads() {
        val rows = listOf(
            row(sdxl, supported = false),
            row(sd15, installed = true),
            row(absInpaint, installed = true, selected = true),
            row(flux),
        )
        val s = sectionsOf(rows, ModelKind.ALL, "")
        assertEquals(listOf(absInpaint.id, sd15.id), s.installed.map { it.spec.id })
        assertEquals(listOf(flux.id), s.available.map { it.spec.id })
        assertEquals(listOf(sdxl.id), s.unsupported.map { it.spec.id })
        // ⚠ An INSTALLED model is never "unsupported", whatever its build.
        assertFalse(row(sdxl, installed = true, supported = false).unsupported())
    }

    @Test
    fun aFamilyPageShowsOnlyItsFamilyAndSubKind() {
        val rows = listOf(row(sd15), row(absInpaint), row(flux))
        val page = sectionsOf(rows, ModelKind.ALL, "", Family.SD15, SubKind.INPAINT)
        assertEquals(listOf(absInpaint.id), (page.installed + page.available).map { it.spec.id })
        val base = sectionsOf(rows, ModelKind.ALL, "", Family.SD15, SubKind.BASE)
        assertEquals(listOf(sd15.id), base.available.map { it.spec.id })
    }

    @Test
    fun communityConversionsHaveTheirOwnChipAndAreNotBase() {
        // ⭐ The user, 2026-10-18: a Community subsection, so whose they are is said.
        val ours = spec("illustrious_xl_swap")
        val theirs = spec("community_rinflanime_v50_swap")
        val rows = listOf(row(ours), row(theirs))
        val community = sectionsOf(rows, ModelKind.ALL, "", Family.SDXL_SWAP, SubKind.COMMUNITY)
        assertEquals(listOf(theirs.id), community.available.map { it.spec.id })
        val base = sectionsOf(rows, ModelKind.ALL, "", Family.SDXL_SWAP, SubKind.BASE)
        assertEquals(listOf(ours.id), base.available.map { it.spec.id })
        assertTrue(matchesQuery(theirs, "community"))
    }

    @Test
    fun archLabels() {
        assertEquals("8 Elite+", archLabel(79))
        assertEquals("8 Gen 3+", archLabel(75))
        assertEquals("8 Gen 2+", archLabel(73))
    }

    /** ⭐ Audit A13-9: the last import deleted under its own chip left "nothing matches" and no chip to change it. */
    @Test
    fun aKindWithNothingLeftFallsBackToAll() {
        assertEquals(SubKind.IMPORTED, subShown(SubKind.IMPORTED, listOf(SubKind.ALL, SubKind.BASE, SubKind.IMPORTED)))
        assertEquals(SubKind.ALL, subShown(SubKind.IMPORTED, listOf(SubKind.ALL, SubKind.BASE)))
    }
}
