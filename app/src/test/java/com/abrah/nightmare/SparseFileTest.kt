package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * ⭐ No test makes a file of a model's size with `setLength`: on Windows that takes every byte on the disk ([sparseFile]).
 * Found 2026-12-25: one case of SnapRefTest took 1.1 GB of a nearly full C: in every suite.
 */
class SparseFileTest {

    @Test
    fun aModelSizedFileIsMadeSparse() {
        val big = Regex("""setLength\([^)]*(BYTES|\.bytes|getValue|\d_\d{3}_\d{3})""")
        val found = File("src").listFiles()!!.filter { it.name.startsWith("test") }.flatMap { it.walkTopDown() }
            .filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> "${f.name}:${i + 1}".takeIf { big.containsMatchIn(l) } } }
        assertEquals("use sparseFile(file, bytes)", emptyList<String>(), found)
    }
}
