package com.abrah.nightmare

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** ⭐ Audit V2-3: an import that breaks part way leaves the file it would have replaced, and no part. */
    @Test
    fun aCopyThatBreaksLeavesTheOldFileWholeAndNoPart() {
        val dir = tmp.newFolder()
        val target = dir.resolve("x.safetensors").apply { writeBytes(ByteArray(64) { 7 }) }
        val broken = object : InputStream() {
            private var n = 0
            override fun read(): Int = if (n++ < 10) 1 else throw IOException("the connection dropped")
        }
        assertTrue(runCatching { copyWhole(target) { broken } }.isFailure)
        assertArrayEquals(ByteArray(64) { 7 }, target.readBytes())
        assertEquals(listOf("x.safetensors"), dir.list()!!.toList())
        assertTrue("a document that will not open is a failure too", runCatching { copyWhole(target) { null } }.isFailure)
        assertArrayEquals(ByteArray(64) { 7 }, target.readBytes())
    }

    /** ⭐ Audit V1-2: the second import of a flow with a long name ends, under a name that is free and fits. */
    @Test(timeout = 5_000)
    fun anImportedFlowsNameIsAlwaysFreeAndFits() {
        for (len in listOf(5, 38, 39, 40, 60)) {
            val file = "a".repeat(len) + ".json"
            val taken = mutableSetOf<String>()
            repeat(12) {
                val name = importName(file, taken)
                assertTrue("$len: $name fits", name.length <= 40)
                assertTrue("$len: $name is free", taken.add(name))
            }
        }
        assertEquals("imported", importName(null, emptySet()))
        assertEquals("imported", importName("current.json", emptySet()) { it != "current" })
        assertEquals("my flow 2", importName("my flow.png", setOf("my flow")))
    }

    @Test
    fun aWholeCopyReplacesTheOldFile() {
        val dir = tmp.newFolder()
        val target = dir.resolve("x.safetensors").apply { writeBytes(ByteArray(64) { 7 }) }
        copyWhole(target) { ByteArrayInputStream(ByteArray(8) { 2 }) }
        assertArrayEquals(ByteArray(8) { 2 }, target.readBytes())
        assertEquals(listOf("x.safetensors"), dir.list()!!.toList())
    }

    /** ⭐ Keep both, add _2: an import's copy never lands over a file that appeared under its free name meanwhile. */
    @Test
    fun aCopyThatMustNotReplaceKeepsTheFileThereAndLeavesNoPart() {
        val dir = tmp.newFolder()
        val target = dir.resolve("x_2.safetensors").apply { writeBytes(ByteArray(64) { 7 }) }
        assertTrue(runCatching { copyWhole(target, replace = false) { ByteArrayInputStream(ByteArray(8) { 2 }) } }.isFailure)
        assertArrayEquals(ByteArray(64) { 7 }, target.readBytes())
        assertEquals(listOf("x_2.safetensors"), dir.list()!!.toList())
        // A free name lands as before.
        val free = dir.resolve("x_3.safetensors")
        copyWhole(free, replace = false) { ByteArrayInputStream(ByteArray(8) { 2 }) }
        assertArrayEquals(ByteArray(8) { 2 }, free.readBytes())
        assertEquals(setOf("x_2.safetensors", "x_3.safetensors"), dir.list()!!.toSet())
    }
}
