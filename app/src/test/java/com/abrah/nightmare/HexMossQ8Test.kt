package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** ⭐ GitHub #217: MOSS-Image SFT from Q8_0 is a second choice on the 8 Gen 1's route, and no other phone sees it. */
class HexMossQ8Test {

    @get:Rule
    val tmp = TemporaryFolder()

    private val q8 get() = ModelCatalog.byId(HexAnima.MOSS_Q8_ID)!!
    private val q4 get() = ModelCatalog.byId(HexAnima.MOSS_ID)!!
    private fun caps(soc: String, arch: Int) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
    private val gen1 = caps("SM8450", 69)

    @After
    fun reset() {
        Prefs.hexAnimaForce = false
        Prefs.v69Npu = true
        DitRoute.setForTest(emptyMap())
    }

    @Test
    fun onlyTheRouteOffersIt() {
        for (c in listOf(gen1, caps("SM8475", 69))) {
            assertNotNull(q8.buildFor(c))
            assertTrue(HexAnima.wants(q8, c))
            assertFalse(q8.hiddenHere(c, here = false))
        }
        for (c in listOf(caps("SM8750", 79), caps("SM8650", 75), caps("SM8550", 73), caps("SM7475", 69), caps("SM8350", 68))) {
            assertNull(c.soc, q8.buildFor(c))
            assertTrue("not even listed as one it cannot run: ${c.soc}", q8.hiddenHere(c, here = false))
        }
        Prefs.v69Npu = false
        assertNull("the switch off: no route", q8.buildFor(gen1))
        assertTrue(q8.hiddenHere(gen1, here = false))
        assertFalse("one on the phone stays listed, to delete it", q8.hiddenHere(gen1, here = true))
        assertFalse("the others are listed everywhere", q4.hiddenHere(caps("SM8350", 68), here = false))
    }

    /** ⚠ A CPU pick took its build away, and with it the Download button and the menu that undoes the pick. */
    @Test
    fun aCpuPickDoesNotTakeItAway() {
        DitRoute.setForTest(mapOf(q8.id to RunOn.CPU))
        assertNotNull(DitRoute.whyNot(q8, RunOn.CPU, gen1))
        assertTrue(DitRoute.hexAnima(q8, gen1))
        assertNotNull(q8.buildFor(gen1))
        assertNull("the others keep it", DitRoute.whyNot(q4, RunOn.CPU, gen1))
    }

    /** ⚠ Saved #7339: a Q8 import no bigger than the largest built-in loads whole, and restarted a 12 GB phone. */
    @Test
    fun itsSizeSaysNothingAboutImports() {
        assertTrue(DitMemoryPlan.builtInDitBytes(Family.MOSS) < 4_000_000_000L)
    }

    @Test
    fun theQ4StaysTheDefaultAndOnlyThePictureModelDiffers() {
        val moss = ModelCatalog.all.filter { it.family == Family.MOSS && !it.isCustom }.map { it.id }
        assertEquals("a new flow takes the first", HexAnima.MOSS_ID, moss.first())
        assertEquals(q4.files.drop(1), q8.files.drop(1))
        assertEquals(listOf("dit.gguf"), (q8.files - q4.files.toSet()).map { it.name })
        assertEquals(q4.steps, q8.steps)
        assertTrue(q8.label, "Q8_0" in q8.label && "cleaner detail" in q8.label)
        assertTrue(Regex("[0-9a-f]{64}").matches(q8.files.first().sha256!!))
    }

    /** ⚠ `mossconv` opens every file from one folder: with SFT's encoder borrowed it found no `llm.gguf` there. */
    @Test
    fun theConverterGetsTheBorrowedFilesInOneFolder() {
        val sft = tmp.newFolder(q4.id)
        val own = tmp.newFolder(q8.id)
        fun put(dir: File, f: RemoteFile) = java.io.RandomAccessFile(File(dir, f.name), "rw").use { it.setLength(1); it.write(1) }
        for (f in q8.files) put(own, f)
        val made = mutableMapOf<String, File>()
        val links = File(tmp.root, "links")
        assertEquals("nothing borrowed: its own folder", own, HexAnima.mossSource(own, links) { _, _ -> error("no link wanted") })
        File(own, "vae.safetensors").delete()
        put(sft, q8.files[2])
        // The lender's file counts at its exact size only.
        java.io.RandomAccessFile(File(sft, "vae.safetensors"), "rw").use { it.setLength(q8.files[2].bytes) }
        assertEquals(links, HexAnima.mossSource(own, links) { to, at -> made[at.name] = to })
        assertEquals(File(sft, "vae.safetensors"), made["vae.safetensors"])
        assertEquals(File(own, "dit.gguf"), made["dit.gguf"])
        assertEquals((q8.files.map { it.name } + HexAnima.MOSS_EXTRA.map { it.file }).toSet(), made.keys)
        File(sft, "vae.safetensors").delete()
        assertThrows(IOException::class.java) { HexAnima.mossSource(own, links) { _, _ -> } }
    }

    @Test
    fun aDownloadIsInstalledOnlyOnceChecked() {
        val out = File(tmp.root, "dit.gguf")
        val f = RemoteFile("u", out.name, 3, sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        assertThrows(IOException::class.java) { ModelInstaller.checked(f, out) { it.writeText("abd") } }
        assertTrue("a damaged one is gone", tmp.root.listFiles()!!.isEmpty())
        // Stopped during the check: the bytes stay for the next try, under a name nothing counts as installed.
        assertThrows(ModelInstaller.Cancelled::class.java) { ModelInstaller.checked(f, out, { true }) { it.writeText("abc") } }
        assertFalse(out.exists())
        ModelInstaller.checked(f, out) { assertEquals("abc", it.readText()) }
        assertEquals("abc", out.readText())
        assertEquals(listOf(out.name), tmp.root.list()!!.toList())
        // No sha256: straight into place, as every other file.
        val other = File(tmp.root, "llm.gguf")
        ModelInstaller.checked(RemoteFile("u", other.name, 3), other) { assertEquals(other, it) }
    }
}
