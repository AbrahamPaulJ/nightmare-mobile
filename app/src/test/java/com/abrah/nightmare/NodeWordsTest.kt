package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** ⭐ A node says what it does by class ([NodeCtx]): `say` and `warn` are gone, and a new node cannot bring them back. */
class NodeWordsTest {
    @Test
    fun `no node says a line without its class`() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val old = Regex("""\bctx\.(say|warn)\b""")
        val found = src.walk().filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().withIndex().filter { old.containsMatchIn(it.value) }.map { "${f.name}:${it.index + 1}" } }.toList()
        assertEquals(emptyList<String>(), found)
    }
}
