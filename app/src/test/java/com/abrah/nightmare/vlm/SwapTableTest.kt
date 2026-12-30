package com.abrah.nightmare.vlm

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** ⭐ The characters' table is packed for the APK (`tools/pack_swap_table.py`): the same characters, words and looks as its text, not one more or less. */
class SwapTableTest {
    private fun unzipped(b: ByteArray) = GZIPInputStream(ByteArrayInputStream(b)).readBytes()
    private val packed = unzipped(File("src/main/assets/${SwapNames.ASSET}").readBytes())
    private val text = unzipped(javaClass.getResourceAsStream("/charswap/table.tsvz")!!.readBytes())

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** ⚠ The number is the text 1.6.493 was built with. Another table is another choice, made by a person: it changes here too. */
    @Test
    fun theAppReadsTheTextWordForWord() {
        assertEquals("the text", SHA, sha(text))
        assertEquals("the packed table", SHA, sha(SwapNames.read(packed).lines().joinToString("\n").toByteArray()))
    }

    /** ⭐ The control: one bit of one word's list, and one letter of a word, are seen. */
    @Test
    fun aSmallChangeInThePackedTableIsSeen() {
        val word = String(packed, Charsets.ISO_8859_1).lastIndexOf("\nkimono\n")
        org.junit.Assert.assertTrue("a control: the word is there", word > 0)
        for (at in listOf(packed.size - 1, word + 1)) {
            val other = packed.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }
            val read = runCatching { sha(SwapNames.read(other).lines().joinToString("\n").toByteArray()) }.getOrDefault("refused")
            org.junit.Assert.assertNotEquals("byte $at", SHA, read)
        }
    }

    /** ⚠ A table cut short, or with something behind it, is refused. */
    @Test
    fun halfATableIsRefused() {
        assertThrows(Exception::class.java) { SwapNames.read(packed.copyOf(packed.size - 1)) }
        assertThrows(Exception::class.java) { SwapNames.read(packed + 0.toByte()) }
        assertThrows(Exception::class.java) { SwapNames.read(text) }
    }

    /** ⚠ The text stays out of the APK: it is twice the size. */
    @Test
    fun onlyThePackedTableIsInTheApp() {
        assertEquals(listOf(SwapNames.ASSET.substringAfter('/')), File("src/main/assets/charswap").list()!!.toList())
    }

    private companion object {
        const val SHA = "eab09d6cedecd608098863b79b153364e3d9a925b26aaf1920b048d15c752ef2"
    }
}
