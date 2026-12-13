package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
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
}
