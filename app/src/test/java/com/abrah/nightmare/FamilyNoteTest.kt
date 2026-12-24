package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * ⭐ The note on a Models family page names the lowest chip the catalogue offers that family on. FLUX.2's and MOSS-Image's
 * notes said "8 Gen 3 or newer" long after Klein 4B, Klein 9B and every MOSS entry were offered from v73 (8 Gen 2), and
 * Klein 4B on every Snapdragon through the GPU, while Recommended picked Klein 4B on those very phones.
 */
class FamilyNoteTest {
    private val english: Map<String, String> by lazy {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/values/strings.xml"))
        val kids = doc.documentElement.childNodes
        (0 until kids.length).mapNotNull { kids.item(it) as? org.w3c.dom.Element }
            .filter { it.tagName == "string" }.associate { it.getAttribute("name") to it.textContent }
    }

    private val chip = mapOf(69 to "8 Gen 1", 73 to "8 Gen 2", 75 to "8 Gen 3", 79 to "8 Elite")

    @Test
    fun familyNotesNameTheCataloguesLowestChip() {
        val notes = mapOf(Family.FLUX2 to "models_family_flux2", Family.MOSS to "models_family_moss")
        val problems = mutableListOf<String>()
        for ((family, key) in notes) {
            val specs = ModelCatalog.builtIn.filter { it.family == family }
            val lowest = specs.flatMap { s -> s.builds.map { it.minArch } }.minOrNull()
            if (lowest == null) { problems += "$family: no entries"; continue }
            val note = english.getValue(key)
            val floor = "${chip.getValue(lowest)} or newer"
            if (floor !in note) problems += "$key does not say \"$floor\": $note"
            if (specs.any { it.gpu } && "every Snapdragon" !in note) problems += "$key leaves out the GPU route: $note"
        }
        assertEquals("", problems.joinToString("\n"))
    }
}
