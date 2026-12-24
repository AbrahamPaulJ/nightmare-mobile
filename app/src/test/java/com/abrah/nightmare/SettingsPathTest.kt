package com.abrah.nightmare

import com.abrah.nightmare.ui.Page
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * ⭐ "Settings → X" and "Settings, X" name a tab of Settings ([Page]): the guide said "Settings → Language" and
 * "Settings, Views", and app messages said "Settings → Downloads" and "Settings → API", none of them a tab.
 */
class SettingsPathTest {
    private val english: Map<String, String> by lazy {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/values/strings.xml"))
        val kids = doc.documentElement.childNodes
        (0 until kids.length).mapNotNull { kids.item(it) as? org.w3c.dom.Element }
            .filter { it.tagName == "string" }.associate { it.getAttribute("name") to it.textContent }
    }

    /** The tabs' English names, read off [Page] so a new tab needs no change here. */
    private val tabs: Set<String> by lazy {
        val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        Page.values().map { english.getValue(names.getValue(it.label)) }.toSet()
    }

    private val path = Regex("Settings\\**\\s*(?:→|>|,)\\s*\\**([A-Z][A-Za-z-]+)")

    private fun wrong(where: String, text: String): List<String> =
        path.findAll(text).map { it.groupValues[1] }.filter { it !in tabs }.map { "$where: Settings → $it" }.toList()

    @Test
    fun theGuideNamesRealSettingsTabs() {
        assertEquals(setOf("Appearance", "Prompts", "Models", "Results", "Performance", "Advanced"), tabs)
        val docs = File("../guide/pages").walkTopDown().filter { it.extension == "md" } + File("../README.md")
        val problems = docs.flatMap { f -> wrong(f.name, f.readText()) }.toList()
        assertEquals("", problems.joinToString("\n"))
    }
}
