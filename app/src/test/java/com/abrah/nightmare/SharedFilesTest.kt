package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ⭐⭐ TG-023 ([SharedFiles], `docs/ALPHA.md` §2): two MOSS imports each held the same 5 GB encoder, tokenizer and VAE.
 * One copy stays; the other models read it by reference; Delete keeps what another model reads.
 */
class SharedFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun root() = tmp.root
    private fun dir(name: String) = File(root(), name).apply { mkdirs() }

    /** 2 MB of [fill] with [last] as the final byte: the same ends but one byte, when asked. */
    private fun part(d: File, name: String, fill: Byte = 7, last: Byte = 7, size: Int = 2_000_000): File =
        File(d, name).apply { writeBytes(ByteArray(size) { if (it == size - 1) last else fill }) }

    /** ⭐ A stopped move: the import is in Download, the model whose encoder it reads still in the app's folder. */
    @Test
    fun aPartInTheAppsOtherModelsFolderIsStillRead() {
        val was = SharedFiles.ownModels
        try {
            val lender = part(dir("app/models/moss_image"), "llm.gguf")
            val import = dir("Download/Nightmare/models/moss_a")
            SharedFiles.writeRef(import, "llm.gguf", lender)
            SharedFiles.ownModels = listOf(dir("app/models"), dir("Download/Nightmare/models")).map { it.canonicalFile }
            assertEquals(lender.absolutePath, SharedFiles.resolve(import, "llm.gguf")?.absolutePath)
            // ⚠ Beside the models folder is still nobody's.
            SharedFiles.writeRef(import, "vae.safetensors", part(dir("app/other"), "vae.safetensors"))
            assertNull(SharedFiles.resolve(import, "vae.safetensors"))
        } finally { SharedFiles.ownModels = was }
    }

    /** ⭐ What the GPU was tuned to stays from launch to launch, is never the shared folder's, and goes with another model. On any host. */
    @Test
    fun theGpuTuningStaysInTheLaunchFolder() {
        val dir = dir("Download/Nightmare/models/sdxl_mnn")
        val unet = part(dir, "unet.mnn")
        File(dir, "unet.mnnc").writeText("another app's")
        File(dir, "clip").mkdirs()
        val root = File(tmp.root, "files/launch/models")
        fun launch() = SharedFiles.launchDir(root, dir, always = true) { target, at ->
            if (at.exists()) throw java.nio.file.FileAlreadyExistsException(at.path)
            if (target.isFile) target.copyTo(at)
        }
        val tuned = File(launch(), "unet.mnnc")
        assertFalse("the shared folder's is not read", tuned.exists())
        tuned.writeText("ours")
        // ⚠ A folder of the backend's own under a name the model has too: the launch must not fail on it.
        File(tuned.parentFile, "clip").mkdirs()
        assertEquals("ours", File(launch(), "unet.mnnc").readText())
        assertTrue(File(tuned.parentFile, "unet.mnn").isFile)
        assertEquals("another app's", File(dir, "unet.mnnc").readText())
        unet.appendBytes(ByteArray(9))
        launch()
        assertFalse("another model's tuning", tuned.exists())
    }

    /** ⚠ Asked of the host by itself: [SharedFiles.launchDir] failing is a failure, not a host without links. */
    private fun assumeLinks() = assumeTrue("no symlinks on this host", runCatching {
        java.nio.file.Files.createSymbolicLink(File(root(), "probe-link").toPath(), root().toPath())
    }.isSuccess)

    private val isDit: (String) -> Boolean = { true }
    private val catalogue: (String) -> Boolean = { it == "moss_image" }

    /** ⭐ The same bytes in two imports and the built-in: the built-in's copy stays, the imports' go. */
    @Test
    fun copiesAreFoundByContentAndTheCatalogueCopyStays() {
        val builtIn = part(dir("moss_image"), "llm.gguf")
        val a = part(dir("moss_a"), "llm.gguf")
        val b = part(dir("moss_b"), "llm.gguf")
        part(dir("moss_c"), "llm.gguf", last = 9)      // the same size and start, another file
        part(dir("moss_a"), "dit.gguf")                // the weights are never shared
        val dups = SharedFiles.scan(SharedFiles.modelDirs(root(), isDit), catalogue)
        assertEquals(setOf(a, b), dups.map { it.copy }.toSet())
        assertTrue(dups.all { it.keep == builtIn })
    }

    /** ⭐ Free space writes references, then deletes; every model resolves its part, from one copy. */
    @Test
    fun applyLeavesOneCopyAndEveryModelReadsIt() {
        val builtIn = part(dir("moss_image"), "llm.gguf")
        part(dir("moss_a"), "llm.gguf")
        part(dir("moss_b"), "llm.gguf")
        val dups = SharedFiles.scan(SharedFiles.modelDirs(root(), isDit), catalogue)
        val freed = SharedFiles.apply(root(), dups)
        assertEquals(4_000_000L, freed)
        for (m in listOf("moss_a", "moss_b")) {
            assertFalse(File(dir(m), "llm.gguf").exists())
            assertEquals(builtIn.absolutePath, SharedFiles.resolve(dir(m), "llm.gguf")?.absolutePath)
        }
        assertTrue("a second scan finds nothing", SharedFiles.scan(SharedFiles.modelDirs(root(), isDit), catalogue).isEmpty())
    }

    /** ⭐ Delete keeps a file another model reads: it moves to that model, and the third one follows it. */
    @Test
    fun deletingTheHolderHandsTheFileOn() {
        val held = part(dir("moss_a"), "llm.gguf")
        SharedFiles.writeRef(dir("moss_b"), "llm.gguf", held)
        SharedFiles.writeRef(dir("moss_c"), "llm.gguf", held)
        val would = SharedFiles.wouldKeep(root(), dir("moss_a"))
        assertEquals(listOf("llm.gguf"), would.map { it.name })
        assertEquals(setOf("moss_b", "moss_c"), would.single().by.toSet())
        val kept = SharedFiles.handOver(root(), dir("moss_a"))
        assertEquals(2_000_000L, kept.single().bytes)
        dir("moss_a").deleteRecursively()
        val moved = File(root(), "moss_b/llm.gguf")
        assertTrue("moved, not copied", moved.isFile)
        assertNull("moss_b holds it now", SharedFiles.refs(dir("moss_b"))["llm.gguf"])
        assertEquals(moved.absolutePath, SharedFiles.resolve(dir("moss_c"), "llm.gguf")?.absolutePath)
        assertTrue("nothing to keep when nobody reads it", SharedFiles.wouldKeep(root(), dir("moss_c")).isEmpty())
    }

    /** ⚠ `_dit_shared` may be the kept copy, never a removed one: the backend reads it directly. */
    @Test
    fun theSharedFolderIsKeptNeverRemoved() {
        val shared = part(dir(CustomModels.DIT_SHARED), "llm.gguf")
        val own = part(dir("klein_import"), "llm.gguf")
        val dups = SharedFiles.scan(SharedFiles.modelDirs(root(), isDit), { false })
        assertEquals(listOf(own), dups.map { it.copy })
        assertEquals(shared, dups.single().keep)
    }

    /** ⭐ The launch folder: every own file and every referenced part, as links, plus `_dit_shared` beside it. */
    @Test
    fun theLaunchFolderLinksEveryPart() {
        val held = part(dir("moss_a"), "llm.gguf")
        val b = dir("moss_b")
        part(b, "dit.gguf")
        SharedFiles.writeRef(b, "llm.gguf", held)
        dir(CustomModels.DIT_SHARED)
        assertEquals("no reference: the folder itself", dir("moss_a"), SharedFiles.launchDir(File(tmp.root, "views"), dir("moss_a")))
        val views = tmp.newFolder("views")
        val view = runCatching { SharedFiles.launchDir(views, b) }.getOrNull()
        // ⚠ A Windows account without the symlink privilege cannot make links; the phone can (app-private storage).
        assumeTrue("no symlinks on this host", view != null)
        assertEquals(2_000_000L, File(view, "llm.gguf").length())
        assertTrue(File(view, "dit.gguf").isFile)
        assertFalse("the reference itself is not linked", File(view, "llm.gguf" + SharedFiles.REF).exists())
        assertTrue(File(views, CustomModels.DIT_SHARED).isDirectory)
        // Again: the links are redone, nothing breaks.
        assertEquals(view, SharedFiles.launchDir(views, b))
    }

    /** ⭐ Audit A07-8: after the models folder moved, the launch folder's `_dit_shared` names the new place, and the old one is whole. */
    @Test
    fun theSharedLinkFollowsAMovedModelsFolder() {
        val views = tmp.newFolder("views")
        fun place(name: String): Pair<File, File> {
            val at = File(tmp.root, name)
            val shared = File(at, CustomModels.DIT_SHARED).apply { mkdirs() }
            File(shared, "vae.safetensors").writeText(name)
            val model = File(at, "moss_b").apply { mkdirs() }
            part(model, "dit.gguf")
            SharedFiles.writeRef(model, "llm.gguf", part(File(at, "moss_a").apply { mkdirs() }, "llm.gguf"))
            return model to shared
        }
        val (old, oldShared) = place("old")
        val (new, _) = place("new")
        assumeTrue("no symlinks on this host", runCatching { SharedFiles.launchDir(views, old) }.isSuccess)
        SharedFiles.launchDir(views, new)
        assertEquals("new", File(views, CustomModels.DIT_SHARED + "/vae.safetensors").readText())
        assertTrue("the old folder is not emptied", File(oldShared, "vae.safetensors").isFile)
    }

    /** ⭐ Size, ends, then the whole file: the last byte decides. */
    @Test
    fun identicalReadsTheWholeFile() {
        val a = part(dir("x"), "a", size = 20_000_000)
        val b = part(dir("y"), "a", size = 20_000_000)
        assertTrue(SharedFiles.identical(a, b))
        val c = File(dir("z"), "a").apply { writeBytes(ByteArray(20_000_000) { if (it == 10_000_000) 1 else 7 }) }
        assertFalse("the ends match, the middle does not", SharedFiles.identical(a, c))
    }

    /** ⭐ Security review: a `.ref` in the Download folder is any app's to write. One that names a file outside is not followed. */
    @Test
    fun aReferenceOutsideTheModelsFoldersIsNotFollowed() {
        val models = File(tmp.root, "models")
        val a = File(models, "moss_a").apply { mkdirs() }
        val b = File(models, "moss_b").apply { mkdirs() }
        val secret = part(File(tmp.root, "private").apply { mkdirs() }, "llm.gguf")
        val up = part(tmp.root, "loose.gguf")
        for (bad in listOf(secret.absolutePath, File(models, "../private/llm.gguf").path, File(models, "../loose.gguf").path, "/x/../loose.gguf")) {
            SharedFiles.refFile(b, "llm.gguf").writeText(bad)
            assertNull(bad, SharedFiles.target(b, "llm.gguf"))
            assertNull(bad, SharedFiles.resolve(b, "llm.gguf"))
            assertFalse("$bad: a part that is missing", SharedFiles.refs(b).values.any { it.isFile })
        }
        assertTrue(up.isFile)
        // ⚠ The controls: a model beside it, one whose folder has moved, one that is gone (still listed), and Local Dream's.
        val kept = part(a, "llm.gguf")
        SharedFiles.writeRef(b, "llm.gguf", kept)
        assertEquals(kept, SharedFiles.target(b, "llm.gguf"))
        SharedFiles.refFile(b, "llm.gguf").writeText("/old/place/models/moss_a/llm.gguf")
        assertEquals(kept, SharedFiles.target(b, "llm.gguf"))
        SharedFiles.refFile(b, "llm.gguf").writeText(File(models, "gone/llm.gguf").absolutePath)
        assertNull(SharedFiles.target(b, "llm.gguf"))
        assertEquals(File(models, "gone/llm.gguf").absoluteFile, SharedFiles.refs(b).getValue("llm.gguf").absoluteFile)
        val theirs = File(tmp.root, "LocalDream/models")
        try {
            LocalDreamModels.rootOverride = theirs
            val far = part(File(theirs, "klein").apply { mkdirs() }, "llm.gguf")
            SharedFiles.writeRef(b, "llm.gguf", far)
            assertEquals(far, SharedFiles.target(b, "llm.gguf"))
        } finally {
            LocalDreamModels.rootOverride = null
        }
    }

    /** ⭐ Security review: a model in Download/ launches from links in private storage, so its caches are not in the shared folder. */
    @Test
    fun aSharedFoldersModelLaunchesFromAPrivateFolderOfLinks() {
        val dir = File(tmp.root, "Download/Nightmare/models/sd15").apply { mkdirs() }
        part(dir, "unet.bin")
        File(dir, "cache").mkdirs()
        File(dir, "cache/prompt_x.bin").writeText("another app's")
        val words = File(tmp.root, "Download/Nightmare/embeddings").apply { mkdirs() }
        File(words, "easy.safetensors").writeText("e")
        val root = File(tmp.root, "files/launch/models")
        assumeLinks()
        File(dir, "unet.mnnc").writeText("another app's")
        val view = SharedFiles.launchDir(root, dir, always = true)
        assertEquals(File(root, "sd15"), view)
        assertFalse("nor its GPU tuning", File(view, "unet.mnnc").exists())
        assertTrue(File(view, "unet.bin").isFile)
        assertFalse("the shared folder's cache is not read", File(view, "cache/prompt_x.bin").exists())
        // `main.cpp` looks two folders above --model_dir.
        assertTrue(File(view.parentFile!!.parentFile, "embeddings/easy.safetensors").isFile)
        // The backend's cache stays there from launch to launch, and goes when the model under this name is another one.
        File(view, "cache").mkdirs()
        File(view, "cache/prompt_y.bin").writeText("ours")
        File(view, "unet.mnnc").writeText("ours")
        SharedFiles.launchDir(root, dir, always = true)
        assertTrue(File(view, "cache/prompt_y.bin").isFile)
        assertEquals("the GPU is not tuned again", "ours", File(view, "unet.mnnc").readText())
        assertFalse(File(dir, "cache/prompt_y.bin").exists())
        part(dir, "unet.bin", size = 1_500_000)
        SharedFiles.launchDir(root, dir, always = true)
        assertFalse("another model's cache", File(view, "cache/prompt_y.bin").exists() || File(view, "unet.mnnc").exists())
        assertTrue("the model is untouched", File(dir, "cache/prompt_x.bin").isFile && File(words, "easy.safetensors").isFile)
    }
}
