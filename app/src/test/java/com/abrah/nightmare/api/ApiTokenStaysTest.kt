package com.abrah.nightmare.api

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * ⭐ Security review 0c-4: Android's phone-to-phone transfer copies an app's private files whatever `allowBackup` says, the Local
 * API's token with them. The transfer stays; the file that holds the token ([ApiSettings.FILE]) does not travel.
 */
class ApiTokenStaysTest {
    private fun xml(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/$path")).documentElement

    @Test
    fun theTokensFileIsLeftOutOfATransferAndNothingElseIs() {
        val app = xml("AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        assertEquals("false", app.getAttribute("android:allowBackup"))
        val rules = xml("res/xml/data_extraction_rules.xml")
        for (way in listOf("device-transfer", "cloud-backup")) {
            val part = rules.getElementsByTagName(way).item(0) as Element
            // ⚠ One <include> would leave everything not named behind.
            assertEquals("$way: all else goes along", 0, part.getElementsByTagName("include").length)
            val out = part.getElementsByTagName("exclude")
            assertEquals(way, 1, out.length)
            val e = out.item(0) as Element
            assertEquals("sharedpref" to ApiSettings.FILE + ".xml", e.getAttribute("domain") to e.getAttribute("path"))
        }
    }

    /** ⚠ The rule names one file: the token must not be kept anywhere else. */
    @Test
    fun theTokenIsKeptInThatFileOnly() {
        val src = File("src/main/java/com/abrah/nightmare/api/ApiSettings.kt").readText()
        assertEquals(1, Regex("getSharedPreferences\\(").findAll(src).count())
        assertTrue("getSharedPreferences(FILE," in src)
    }
}
