package com.abrah.nightmare.ui

import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.music.MusicFamily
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

    // ---- the list under the search (the user, 2026-12-31) ----------------------------------------------------------

    private val wan = ModelCatalog.video.first { !isH3Video(it) }
    private val h3 = ModelCatalog.MINIMAX_H3
    private val h3Image = specs.first { it.family == Family.H3IMAGE }
    private val songs = listOf(MusicFamily.ACE_STEP, MusicFamily.YUE, MusicFamily.ACE_STEP, MusicFamily.ACE_MUSIC)

    private fun counts(kind: ModelKind, rows: List<ModelRow>, wans: List<ModelRow> = emptyList(), neo: Boolean = false, music: List<MusicFamily> = emptyList()) =
        familyCounts(kind, rows, wans, neo, music).map { it.label to it.count }

    /** ⭐ "u are offering family filter in the wrong cards like inpaint": each chip's list holds what is under that chip. */
    @Test
    fun aChipsListHoldsOnlyItsOwnFamilies() {
        val rows = listOf(row(sd15), row(absInpaint), row(sdxl), row(flux), row(h3Image))
        assertEquals("SDXL and FLUX.2 have no inpaint model here", listOf("SD 1.5" to 1), counts(ModelKind.INPAINT, rows, listOf(row(wan)), true, songs))
        assertEquals(listOf("FLUX.2" to 1, "MiniMax H3 Image" to 1), counts(ModelKind.EDIT, rows, listOf(row(h3))))
        assertEquals(listOf("SD 1.5" to 2, "SDXL" to 1, "FLUX.2" to 1, "MiniMax H3 Image" to 1), counts(ModelKind.GENERATE, rows, listOf(row(h3)), true, songs))
        // …and with the real catalogue, whatever is in it.
        val all = specs.map { row(it) }
        for (c in familyCounts(ModelKind.INPAINT, all, emptyList(), false, emptyList())) {
            assertTrue(c.label, all.any { it.spec.familyKey() == c.key && it.spec.isInpaintModel() })
        }
    }

    @Test
    fun videoMusicAndAllHaveTheirs() {
        val films = listOf(row(h3), row(wan))
        assertEquals(listOf("Wan" to 1, "MiniMax H3" to 1, "Neodragon" to 1), counts(ModelKind.VIDEO, listOf(row(flux)), films, true, songs))
        assertEquals(listOf("ACE-Step" to 2, "ACE-Music" to 1, "YuE" to 1), counts(ModelKind.MUSIC, listOf(row(flux)), films, true, songs))
        val all = familyCounts(ModelKind.ALL, listOf(row(flux), row(sd15), row(h3Image)), films, true, songs)
        assertEquals(
            listOf("SD 1.5" to FamilyGroup.CLASSIC, "FLUX.2" to FamilyGroup.DIT, "MiniMax H3 video, image" to FamilyGroup.DIT, "Wan" to FamilyGroup.VIDEO, "Neodragon" to FamilyGroup.VIDEO),
            all.filter { it.group != FamilyGroup.MUSIC }.map { it.label to it.group },
        )
        assertEquals("one MiniMax H3, its picture and its video model", 2, all.single { it.key == Family.H3IMAGE.name }.count)
        assertEquals(3, all.count { it.group == FamilyGroup.MUSIC })
    }

    /** ⭐ The 3D model is in its own chip's list and in All's, last, and under no other chip. */
    @Test
    fun theObjectModelHasItsOwnFamily() {
        fun of(kind: ModelKind) = familyCounts(kind, listOf(row(flux)), emptyList(), false, songs, objects = true).map { it.key }
        assertEquals(listOf(TRELLIS), of(ModelKind.OBJECTS))
        assertEquals(TRELLIS, of(ModelKind.ALL).last())
        for (k in ModelKind.entries - ModelKind.OBJECTS - ModelKind.ALL) assertFalse(k.name, TRELLIS in of(k))
        assertFalse("no such model here", TRELLIS in familyCounts(ModelKind.ALL, listOf(row(flux)), emptyList(), false, songs).map { it.key })
    }

    /** ⚠ Every music model of the app has a family, an import that of the engine that runs it. */
    @Test
    fun anImportedSongModelIsWithItsEngine() {
        assertEquals(MusicFamily.YUE, com.abrah.nightmare.music.MusicImports.Kind.YUE.family)
        assertEquals(MusicFamily.ACE_STEP, com.abrah.nightmare.music.MusicImports.Kind.ACE_DIT.family)
    }

    /** ⭐ Under two families there is nothing to choose, and a choice whose last model went is All again (audit A13-9). */
    @Test
    fun theListAppearsWithTwoAndAGoneChoiceIsAll() {
        fun rows(vararg m: ModelRow) = familyRows(familyCounts(ModelKind.ALL, m.toList(), emptyList(), false, emptyList()), headings = true)
        val two = rows(row(sd15), row(flux))
        assertTrue(offersChoice(two))
        assertEquals("All first, with the whole number", listOf(null to 2, "SD15" to 1, "FLUX2" to 1), two.map { it.key to it.count })
        assertEquals("FLUX2", pickedOf(two, "FLUX2"))
        assertEquals("not in this chip", null, pickedOf(two, "KREA2"))
        val one = rows(row(sd15), row(absInpaint))
        assertFalse(offersChoice(one))
        assertEquals(null, pickedOf(one, "FLUX2"))
        assertEquals(null, pickedOf(one, "SD15"))
    }

    @Test
    fun aFamilyAndTheChipAndTheSearchAllHold() {
        val rows = listOf(row(sd15), row(absInpaint), row(sdxl), row(flux))
        fun ids(kind: ModelKind, query: String, family: String?) = sectionsOf(rows, kind, query, family).available.map { it.spec.id }
        assertEquals(listOf(sd15.id, absInpaint.id), ids(ModelKind.ALL, "", "SD15"))
        assertEquals(listOf(absInpaint.id), ids(ModelKind.INPAINT, "", "SD15"))
        assertEquals(listOf(absInpaint.id), ids(ModelKind.ALL, "inpaint", "SD15"))
        assertEquals(emptyList<String>(), ids(ModelKind.ALL, "flux", "SD15"))
        // ⭐ Anima's two runtimes are one family.
        val anima = specs.first { it.family == Family.ANIMA_DIT }
        assertEquals("ANIMA_DIT", anima.familyKey())
        specs.firstOrNull { it.family == Family.ANIMA }?.let { assertEquals("ANIMA_DIT", it.familyKey()) }
    }

    @Test
    fun aCommunityModelIsFoundByTheWord() {
        assertTrue(matchesQuery(spec("community_rinflanime_v50_swap"), "community"))
    }

    // ---- the three sections of Video, Music and Tools ----------------------------------------------------------------

    @Test
    fun cardsAreInstalledAvailableOrNotForThisPhone() {
        fun hit(name: String, row: ToolRow) = ModelHit(name, "", row.installed, unsupported = row.unsupported()) {}
        fun row(installed: Boolean = false, supported: Boolean = true, partial: Boolean = false, coming: Boolean = false) = ToolRow(
            "", 1L, installed, supported = supported, partial = partial, progress = if (coming) com.abrah.nightmare.ModelInstaller.Progress("", 1, 2) else null,
        )
        val s = hitSections(
            listOf(
                hit("offered", row()), hit("refused", row(supported = false)), hit("here", row(installed = true)),
                hit("here, no longer runs", row(installed = true, supported = false)),
                hit("half here", row(supported = false, partial = true)), hit("coming", row(supported = false, coming = true)),
            ),
        )
        assertEquals(listOf("here", "here, no longer runs"), s.installed.map { it.name })
        assertEquals(listOf("offered", "half here", "coming"), s.available.map { it.name })
        assertEquals(listOf("refused"), s.unsupported.map { it.name })
    }

    // ---- Flows ------------------------------------------------------------------------------------------------------

    @Test
    fun flowsByCategoryAndName() {
        val recipes = com.abrah.nightmare.canvas.RECIPES
        val names = recipes.associateWith { it.label }
        val groups = recipes.mapNotNull { it.section }.distinct().associateWith { it }
        val list = flowRows(recipes, groups)
        assertEquals(recipes.size, list.first().count)
        assertEquals(recipes.count { it.section != null }, list.drop(1).sumOf { it.count })
        val video = com.abrah.nightmare.canvas.VIDEO
        assertEquals(recipes.filter { it.section == video }, flowsShown(recipes, video, "", names, groups))
        assertEquals("every flow, in its order", recipes, flowsShown(recipes, null, " ", names, groups))
        val inpaint = flowsShown(recipes, null, "inpaint", names, groups)
        assertTrue(inpaint.any { it.id == "inpaint" })
        assertEquals("both must hold", emptyList<Any>(), flowsShown(recipes, video, "inpaint", names, groups).filter { it.id == "inpaint" })
        // ⭐ In another language: the name on the card and the English one.
        val ru = names + (recipes.first { it.id == "inpaint" } to "Закрашивание")
        assertEquals(listOf("inpaint"), flowsShown(recipes, null, "закраш", ru, groups).map { it.id })
        assertTrue(flowsShown(recipes, null, "inpaint", ru, groups).any { it.id == "inpaint" })
    }

    @Test
    fun archLabels() {
        assertEquals("8 Elite+", archLabel(79))
        assertEquals("8 Gen 3+", archLabel(75))
        assertEquals("8 Gen 2+", archLabel(73))
    }
}
