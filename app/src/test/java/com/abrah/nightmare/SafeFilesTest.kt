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

    @Test
    fun aWholeCopyReplacesTheOldFile() {
        val dir = tmp.newFolder()
        val target = dir.resolve("x.safetensors").apply { writeBytes(ByteArray(64) { 7 }) }
        copyWhole(target) { ByteArrayInputStream(ByteArray(8) { 2 }) }
        assertArrayEquals(ByteArray(8) { 2 }, target.readBytes())
        assertEquals(listOf("x.safetensors"), dir.list()!!.toList())
    }
}
