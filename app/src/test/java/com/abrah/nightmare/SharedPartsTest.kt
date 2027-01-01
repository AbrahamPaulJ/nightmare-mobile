package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ⭐ Dedup (`docs/ALPHA.md` §2): a catalogue file is one file wherever it is listed (url, name, size), so a model
 * borrows it from ANY installed model holding it, not only its declared donor, and deleting the holder hands it on.
 * Measured on the S25 (2026-11-29): Fibo 2.0 Edit's encoder was MiniMax H3's, 2.38 GB fetched twice.
 */
class SharedPartsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val fibo = ModelCatalog.byId("fibo2_edit_turbo")!!
    private val h3 = ModelCatalog.byId("minimax_h3_fast")!!

    /** [Moss4StepCatalogTest.place]'s sparse file: the right length, no disk. */
    private fun place(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        java.nio.file.Files.newByteChannel(
            File(dir, name).toPath(),
            java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }

    private fun llm(spec: ModelSpec) = spec.active.first { it.name == "llm.gguf" }

    @Test
    fun theTwoModelsListTheSameEncoder() {
        assertEquals(llm(fibo).url, llm(h3).url)
        assertEquals(llm(fibo).bytes, llm(h3).bytes)
    }

    /**
     * ⭐ Krea 2 Turbo and its two edits run on one `dit.gguf`, whichever of them holds it: the launch goes to its folder, and what is this model's own
     * goes along as links. ⚠ The vision file never goes into another's folder: the backend takes a Krea 2 folder with one for an editor.
     */
    @Test
    fun theKreaEditsShareTheWeightsEitherWay() {
        val ids = listOf("krea2_turbo", "krea2_edit", "krea2_identity_edit")
        for (holder in ids) for (borrower in ids - holder) {
            val root = tmp.newFolder("$holder-$borrower")
            val lends = ModelCatalog.byId(holder)!!
            val m = ModelCatalog.byId(borrower)!!
            for (f in lends.active) place(File(root, holder), f.name, f.bytes)
            val mine = File(root, borrower).apply { mkdirs() }
            for (f in m.active) if (!m.borrows(mine, f)) place(mine, f.name, f.bytes)
            assertEquals("$borrower beside $holder: its own files", m.active.map { it.name }.filter { n -> n == m.ownLora || n == "llm_vision.gguf" && holder == "krea2_turbo" }, m.active.map { it.name }.filter { File(mine, it).exists() })
            assertEquals("$borrower launches from $holder", File(root, holder), m.launchDir(mine))
            assertTrue("deleting $holder lets a loaded $borrower go", m.readsFrom(mine, File(root, holder)))
            assertFalse(m.readsFrom(mine, File(root, "ideogram_4_turbo")))
            if (holder == "krea2_turbo") assertEquals(File(mine, "llm_vision.gguf"), m.partsLinks(mine)!!["llm_vision.gguf"])
            assertTrue("the weights are handed on", lends.handOverLentFiles(File(root, holder)).any { it == "dit.gguf to $borrower" })
            assertEquals(mine, m.launchDir(mine))
        }
        // ⚠ Two groups never lend each other weights.
        assertFalse(ModelCatalog.weightsGroup("krea2_edit") == ModelCatalog.weightsGroup(MossModes.FOUR))
        assertNull(ModelCatalog.weightsGroup("ideogram_4_turbo"))
    }

    /** ⭐ H3, not Fibo's declared donor (Krea 2), holds it: Fibo borrows it, and an install does not fetch it. */
    @Test
    fun aModelBorrowsFromAnyHolderOfTheSameFile() {
        val mine = File(tmp.root, fibo.id).apply { mkdirs() }
        val theirs = File(tmp.root, h3.id)
        place(theirs, "llm.gguf", llm(h3).bytes)
        assertTrue(fibo.borrows(mine, llm(fibo)))
        assertEquals(File(theirs, "llm.gguf"), fibo.lenderOf(mine, llm(fibo)))
    }

    /** ⚠ The same name and size under another url is another file: never lent ([ModelSpec.borrows]' MOSS note). */
    @Test
    fun aDifferentUrlIsNeverLent() {
        val mine = File(tmp.root, fibo.id).apply { mkdirs() }
        val rmbg = ModelCatalog.byId(ModelCatalog.RMBG3)!!
        val dit = fibo.active.first { it.name == "dit.gguf" }
        val theirDit = rmbg.active.first { it.name == "dit.gguf" }
        assertEquals("the trap: the same name and size", dit.bytes, theirDit.bytes)
        place(File(tmp.root, rmbg.id), "dit.gguf", theirDit.bytes)
        assertNull(fibo.lentBy(mine, dit))
        assertFalse(fibo.borrows(mine, dit))
    }

    /**
     * ⚠⚠ Klein 4B lists Fibo's VAE (the same url) but its backend type never reads `--wan_parts`
     * ([ModelSpec.readsFromParts]): borrowing it would install fine and fail to launch.
     */
    @Test
    fun kleinNeverBorrowsWhatItsBackendCannotRead() {
        val klein = ModelCatalog.byId("flux2_klein_4b")!!
        val vae = klein.active.firstOrNull { it.name == "vae.safetensors" } ?: return
        val mine = File(tmp.root, klein.id).apply { mkdirs() }
        place(File(tmp.root, fibo.id), "vae.safetensors", vae.bytes)
        assertFalse(klein.borrows(mine, vae))
    }

    /** ⚠ Content, not name: two files whose last byte differs are never taken for copies ([SharedFiles.identical]). */
    @Test
    fun differentEndsAreNotCopies() {
        val a = File(tmp.root, "a").apply { writeBytes(ByteArray(3_000_000) { 1 }) }
        val b = File(tmp.root, "b").apply { writeBytes(ByteArray(3_000_000) { 1 }) }
        assertTrue(SharedFiles.identical(a, b))
        b.writeBytes(ByteArray(3_000_000) { if (it == 2_999_999) 2 else 1 })
        assertFalse(SharedFiles.identical(a, b))
    }

    /** ⭐ Deleting the holder moves the file to the model that borrowed it, which then holds it itself. */
    @Test
    fun deletingTheHolderHandsTheFileOn() {
        val mine = File(tmp.root, fibo.id)
        val theirs = File(tmp.root, h3.id).apply { mkdirs() }
        place(mine, "llm.gguf", llm(fibo).bytes)
        assertTrue(h3.borrows(theirs, llm(h3)))
        val moved = fibo.handOverLentFiles(mine)
        assertEquals(listOf("llm.gguf to ${h3.id}"), moved.filter { it.startsWith("llm.gguf") })
        assertEquals(llm(h3).bytes, File(theirs, "llm.gguf").length())
        assertFalse(File(mine, "llm.gguf").exists())
    }

    /** ⚠ A file someone else still lends is left where it is (it goes with the folder). */
    @Test
    fun aFileAnotherModelStillLendsStays() {
        val mine = File(tmp.root, fibo.id)
        val theirs = File(tmp.root, h3.id).apply { mkdirs() }
        val krea = ModelCatalog.byId("krea2_turbo")!!
        place(mine, "llm.gguf", llm(fibo).bytes)
        if (krea.active.none { it.url == llm(h3).url }) return
        place(File(tmp.root, krea.id), "llm.gguf", llm(h3).bytes)
        assertTrue(fibo.handOverLentFiles(mine).none { it.startsWith("llm.gguf") })
        assertFalse(File(theirs, "llm.gguf").exists())
    }
}
