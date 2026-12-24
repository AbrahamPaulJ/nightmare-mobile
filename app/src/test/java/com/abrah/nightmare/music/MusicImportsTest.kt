package com.abrah.nightmare.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MusicImportsTest {

    /** A GGUF header with a u32 key first, then `general.architecture` (as llama-style files order them). */
    private fun gguf(arch: String?): ByteArray {
        val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        b.put("GGUF".toByteArray()).putInt(3).putLong(1).putLong(if (arch == null) 1 else 2)
        fun str(s: String) { val x = s.toByteArray(); b.putLong(x.size.toLong()).put(x) }
        str("general.alignment"); b.putInt(4).putInt(32)
        if (arch != null) { str("general.architecture"); b.putInt(8); str(arch) }
        return b.array().copyOf(b.position())
    }

    @Test fun `the header names the kind, anything else is refused`() {
        assertEquals("acestep-dit", MusicImports.architecture(gguf("acestep-dit")))
        assertEquals(MusicImports.Kind.ACE_DIT, MusicImports.kindOf(MusicImports.architecture(gguf("acestep-dit"))))
        assertEquals(MusicImports.Kind.YUE, MusicImports.kindOf(MusicImports.architecture(gguf("yue2"))))
        assertNull(MusicImports.kindOf(MusicImports.architecture(gguf("llama"))))
        assertNull(MusicImports.architecture(gguf(null)))
        assertNull(MusicImports.architecture("not a gguf".toByteArray()))
    }

    @Test fun `an import's id round-trips to its file name`() {
        assertEquals("my-dit.gguf", MusicImports.nameOf(MusicImports.idOf("my-dit.gguf")))
        assertNull(MusicImports.nameOf("turbo"))
        assertNull(MusicImports.nameOf("import:"))
        assertEquals("my-dit", MusicNode.modelLabel(MusicImports.idOf("my-dit.gguf")))
    }

    // ---- never over an earlier import (keep both, add _2; 2026-12-24) ----------------------------------------------

    @get:Rule val tmp = TemporaryFolder()

    /** A DiT GGUF whose bytes after the header are [fill]: same header, another model. */
    private fun dit(fill: Byte, extra: Int = 64): ByteArray = gguf("acestep-dit") + ByteArray(extra) { fill }

    private fun into(dir: java.io.File, name: String, bytes: ByteArray, mark: String? = null, size: Long = bytes.size.toLong()) =
        MusicImports.importInto(dir, name, open = { bytes.inputStream() }, pickBytes = size, pickMark = { mark })

    /** The pick's mark the way the Models "+" reads it, here from a file holding [bytes]. */
    private fun markOf(bytes: ByteArray): String {
        val f = tmp.newFile().apply { writeBytes(bytes) }
        return requireNotNull(com.abrah.nightmare.LoraLibrary.markOf(f))
    }

    @Test fun `a second model under a taken name is kept beside the first, never over it`() {
        val dir = tmp.newFolder("music-imports")
        val first = dit(1)
        val second = dit(2)
        assertEquals(first.size, second.size)
        assertEquals(MusicImports.Imported(MusicImports.Kind.ACE_DIT, "my-dit.gguf", true), into(dir, "my-dit.gguf", first))
        val got = into(dir, "my-dit.gguf", second, markOf(second))
        assertEquals("my-dit_2.gguf", got.name)
        assertTrue(got.copied)
        assertArrayEquals(first, java.io.File(dir, "my-dit.gguf").readBytes())
        assertArrayEquals(second, java.io.File(dir, "my-dit_2.gguf").readBytes())
        // A third goes on to _3, and a name without .gguf gets it first.
        assertEquals("my-dit_3.gguf", into(dir, "my-dit", dit(3)).name)
        assertEquals(listOf("my-dit.gguf", "my-dit_2.gguf", "my-dit_3.gguf"), dir.list()!!.sorted())
    }

    @Test fun `the same model again is not copied a second time`() {
        val dir = tmp.newFolder("music-imports")
        val bytes = dit(1)
        into(dir, "my-dit.gguf", bytes)
        val again = into(dir, "my-dit.gguf", bytes, markOf(bytes))
        assertEquals(MusicImports.Imported(MusicImports.Kind.ACE_DIT, "my-dit.gguf", false), again)
        assertEquals(listOf("my-dit.gguf"), dir.list()!!.toList())
        // A pick whose content could not be read is not taken for it: kept beside it, nothing is lost.
        assertEquals("my-dit_2.gguf", into(dir, "my-dit.gguf", bytes, mark = null).name)
        assertArrayEquals(bytes, java.io.File(dir, "my-dit.gguf").readBytes())
    }

    @Test fun `a model imported before as name_2 is found there, not copied again as name_3`() {
        val dir = tmp.newFolder("music-imports")
        val first = dit(1)
        val second = dit(2)
        into(dir, "my-dit.gguf", first)
        into(dir, "my-dit.gguf", second, markOf(second))
        assertEquals(MusicImports.Imported(MusicImports.Kind.ACE_DIT, "my-dit_2.gguf", false), into(dir, "my-dit.gguf", second, markOf(second)))
        assertEquals(listOf("my-dit.gguf", "my-dit_2.gguf"), dir.list()!!.sorted())
    }

    @Test fun `a pick whose size is unknown or another is never read, it is copied beside the import`() {
        val dir = tmp.newFolder("music-imports")
        val bytes = dit(1)
        into(dir, "my-dit.gguf", bytes)
        // A cloud provider can fetch a whole file to open its descriptor: no size it reports, no read of the pick.
        for (size in listOf(-1L, 0L, bytes.size + 1L)) {
            val got = MusicImports.importInto(
                dir, "my-dit.gguf", open = { bytes.inputStream() }, pickBytes = size, pickMark = { error("not read") },
            )
            assertTrue(got.copied)
        }
        assertEquals(listOf("my-dit.gguf", "my-dit_2.gguf", "my-dit_3.gguf", "my-dit_4.gguf"), dir.list()!!.sorted())
        assertArrayEquals(bytes, java.io.File(dir, "my-dit.gguf").readBytes())
    }

    @Test fun `a shipped name is never taken, nor is its free name over an import`() {
        val dir = tmp.newFolder("music-imports")
        assertEquals("imported-${MusicModel.DIT}", into(dir, MusicModel.DIT, dit(1)).name)
        assertEquals("imported-${MusicModel.DIT.removeSuffix(".gguf")}_2.gguf", into(dir, MusicModel.DIT, dit(2)).name)
    }

    @Test fun `a cancelled or unreadable copy leaves the earlier import whole and no part`() {
        val dir = tmp.newFolder("music-imports")
        val first = dit(1)
        into(dir, "my-dit.gguf", first)
        val cancelled = runCatching {
            MusicImports.importInto(dir, "my-dit.gguf", open = { dit(2).inputStream() }, isCancelled = { true })
        }
        assertTrue(cancelled.exceptionOrNull() is com.abrah.nightmare.ModelInstaller.Cancelled)
        // The header read first is a music model, the copy is not (a provider that changed under the import).
        var opens = 0
        val broken = runCatching {
            MusicImports.importInto(dir, "my-dit.gguf", open = { (if (opens++ == 0) dit(2) else ByteArray(64)).inputStream() })
        }
        assertTrue(broken.isFailure)
        assertEquals(listOf("my-dit.gguf"), dir.list()!!.toList())
        assertArrayEquals(first, java.io.File(dir, "my-dit.gguf").readBytes())
    }

    @Test fun `the copy reports its bytes as it goes`() {
        val dir = tmp.newFolder("music-imports")
        val bytes = dit(1, extra = 3 shl 20)
        var last = 0L
        MusicImports.importInto(dir, "big.gguf", open = { bytes.inputStream() }, onBytes = { last = it })
        assertEquals(bytes.size.toLong(), last)
        assertFalse(java.io.File(dir, "big.gguf.part").exists())
    }
}
