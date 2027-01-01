package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ⚠⚠ A file in somebody else's repository is fetched at one commit, never at `main`: the app refuses a file of another size, so one replaced
 * there under the same name could be installed by nobody (Ideogram 4.6's 3-step LoRA in 1.6.500, 2026-12-31). Ours may stay on `main`.
 */
class PinnedAddressTest {
    /** ⚠ Listed live, sizes included: a person's own search, and Mr.J's repositories. */
    private val live = setOf("LoraSources.kt", "MrjCatalog.kt")
    private val address = Regex("""([\w.\-]+/[\w.\-]+|\$\{?\w+\}?)/resolve/([^/"\s`]*)""")
    private val commit = Regex("[0-9a-f]{40}")

    /** What of [source] is fetched from a page that is not ours, and at no commit. */
    private fun loose(source: String): List<String> = address.findAll(source).filter { m ->
        val repo = m.groupValues[1].let { r ->
            if (!r.startsWith("$")) r else Regex("""const val ${r.trim('$', '{', '}')} = "([^"]+)"""").find(source)?.groupValues?.get(1) ?: r
        }
        !repo.startsWith("AbrahamPJ/") && !commit.matches(m.groupValues[2])
    }.map { it.value }.toList()

    @Test
    fun everyForeignAddressInTheSourceNamesItsCommit() {
        val files = File("src/main/java").walk().filter { it.extension == "kt" && it.name !in live }.toList()
        assertTrue("the source is read", files.sumOf { address.findAll(it.readText()).count() } > 100)
        // ⚠ [ModelCatalog]'s community repositories: their commits stand in a `when`, read below as they come out.
        val found = files.flatMap { f -> loose(f.readText()).map { "${f.name}: $it" } } - "ModelCatalog.kt: \$repo/resolve/"
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun everyFileOfEveryModelComesFromAPageThatCannotChange() {
        val all = ModelCatalog.all + ModelCatalog.video
        val urls = all.flatMap { m ->
            m.builds.filter { it.archive.isNotEmpty() }.map(m::url) + (m.files + m.builds.flatMap { it.files }).flatMap { listOfNotNull(it.url, it.fallbackUrl) }
        }.distinct()
        assertTrue("${urls.size}", urls.size > 150)
        for (u in urls) assertTrue(u, loose(u).isEmpty() && "/blob/" !in u && !Regex("raw.githubusercontent.com/[^/]+/[^/]+/(main|master)/").containsMatchIn(u))
    }

    @Test
    fun aLooseAddressIsFound() {
        assertEquals(listOf("a/b/resolve/main"), loose("HF + \"a/b/resolve/main/x.gguf\""))
        assertEquals(emptyList<String>(), loose("\"AbrahamPJ/b/resolve/main/x\", \"a/b/resolve/${"0".repeat(40)}/x\""))
        assertEquals(1, loose("const val R = \"a/b\"\n\"\$R/resolve/main\"").size)
    }
}
