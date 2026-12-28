package com.abrah.nightmare

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ A picture read by the small encoder is never written by the full decoder: Z-Image lost 6 to 9 dB that way and went grey (PC, 2026-12-28),
 * where small with small is within 1.1 dB of the full encoder. The engine builds ONE coder for both ways, so the pair cannot happen; this
 * refuses the three ways it could come back: a coder made for one way, the full one beside a small one, and a kept encoding outliving its coder.
 * ⚠ A scan of what we add to the engine: its pictures need a phone.
 */
class SmallCoderPairTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "backend-patches").isDirectory }
    private val bad = Regex("""tae_preview_only\s*=\s*true|preview_vae->(en|de)code|create_tae\(true\)""")

    private fun added(patch: File) = patch.readLines().filter { it.startsWith("+") && !it.startsWith("+++") }.map { it.drop(1).substringBefore("//") }

    @Test
    fun oneCoderReadsAndWrites() {
        val patches = File(root, "backend-patches/dit").walk().filter { it.extension == "patch" }.toList()
        assertTrue("the scan finds the patches", patches.size > 100)
        val ours = File(root, "backend/src").walk().filter { it.extension in setOf("cpp", "hpp", "h") }.toList()
        assertTrue(ours.size > 5)
        assertEquals("", patches.filter { p -> added(p).any(bad::containsMatchIn) }.joinToString { it.name })
        assertEquals("", ours.filter { bad.containsMatchIn(it.readText()) }.joinToString { it.name })
        assertTrue(bad.containsMatchIn("    options.tae_preview_only = true;"))
    }

    /** ⭐ Another decoder is another engine process, so nothing the old coder read is there for the new one. */
    @Test
    fun anotherDecoderIsAnotherLaunch() {
        assertTrue(BackendProcess.decoderStale("taef1.safetensors", null))
        assertTrue(BackendProcess.decoderStale(null, "taef1.safetensors"))
        val keep = File(root, "backend-patches/dit").listFiles()!!.single { it.name.startsWith("298-") }
        assertTrue("a rebuilt coder starts with no kept pictures", added(keep).any { "nm_encoded.reset()" in it })
    }
}
