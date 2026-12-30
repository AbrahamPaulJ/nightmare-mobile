package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ⭐ The models-folder move ([ModelStorage.moveRoots]) on temp dirs: it carries
 * every model subtree, MERGES into what is already there (a folder that
 * survived an uninstall is adopted, never overwritten), and a re-run after an
 * interruption finishes the job.
 */
class ModelStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(root: File, rel: String, text: String) =
        File(root, rel).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun noop(p: ModelInstaller.Progress) {}

    @Test
    fun movesEveryModelTreeAndEmptiesTheSource() {
        val src = tmp.newFolder("app")
        val dst = tmp.newFolder("download")
        file(src, "models/qteamix/unet.bin", "unet")
        file(src, "models/_loras/a.safetensors", "lora")
        file(src, "embeddings/easyneg.safetensors", "emb")
        file(src, "npu/ctx/t2v_v79.bin", "ctx")
        file(src, "downloads/half.zip.part", "scratch")

        val kept = ModelStorage.moveRoots(src, dst, ::noop, { false })

        assertTrue(kept.isEmpty())
        assertEquals("unet", File(dst, "models/qteamix/unet.bin").readText())
        assertEquals("lora", File(dst, "models/_loras/a.safetensors").readText())
        assertEquals("emb", File(dst, "embeddings/easyneg.safetensors").readText())
        assertEquals("ctx", File(dst, "npu/ctx/t2v_v79.bin").readText())
        assertTrue(ModelStorage.contentsOf(src).isEmpty())
        // ⚠ Part-downloads are scratch, not models: they stay for TempCleaner.
        assertTrue(File(src, "downloads/half.zip.part").isFile)
        assertFalse(File(dst, "downloads").exists())
    }

    @Test
    fun whatIsAlreadyThereWinsAndTheSourceCopyIsReported() {
        val src = tmp.newFolder("app")
        val dst = tmp.newFolder("download")
        file(src, "models/qteamix/unet.bin", "new")
        file(src, "models/qteamix/clip.mnn", "clip")
        file(dst, "models/qteamix/unet.bin", "survived an uninstall")

        val kept = ModelStorage.moveRoots(src, dst, ::noop, { false })

        assertEquals(listOf(File(src, "models/qteamix/unet.bin")), kept)
        assertEquals("survived an uninstall", File(dst, "models/qteamix/unet.bin").readText())
        assertEquals("clip", File(dst, "models/qteamix/clip.mnn").readText())
        // ⚠ The kept file keeps its directory, so it is still listed as stranded.
        assertEquals(1, ModelStorage.contentsOf(src).size)
    }

    /** ⭐ The same model in both places: the one left behind goes. ⚠ By what is in it: the same name and size is not the same file. */
    @Test
    fun theSameFileAtTheOtherEndIsNotLeftBehind() {
        val src = tmp.newFolder("app")
        val dst = tmp.newFolder("download")
        file(src, "models/qteamix/unet.bin", "the same bytes")
        file(dst, "models/qteamix/unet.bin", "the same bytes")
        file(src, "models/other/unet.bin", "one two")
        file(dst, "models/other/unet.bin", "one 2wo")
        var moved = 0L

        val kept = ModelStorage.moveRoots(src, dst, { moved = it.done }, { false })

        assertFalse("the copy left behind is gone", File(src, "models/qteamix").exists())
        assertEquals("the same bytes", File(dst, "models/qteamix/unet.bin").readText())
        assertEquals(listOf(File(src, "models/other/unet.bin")), kept)
        assertEquals("one two", File(src, "models/other/unet.bin").readText())
        assertEquals("one 2wo", File(dst, "models/other/unet.bin").readText())
        assertEquals("its bytes count as done", 14L, moved)
    }

    /** ⚠ Another version of a model stays whole: without the files that are the same it would be no model. A LoRA folder goes file by file. */
    @Test
    fun anotherVersionOfAModelStaysWhole() {
        val src = tmp.newFolder("app")
        val dst = tmp.newFolder("download")
        for (m in listOf("models/mine", "models/_loras")) {
            file(src, "$m/clip.bin", "the same bytes"); file(dst, "$m/clip.bin", "the same bytes")
            file(src, "$m/unet.bin", "older"); file(dst, "$m/unet.bin", "newer")
        }
        val kept = ModelStorage.moveRoots(src, dst, ::noop, { false })
        assertEquals("the same bytes", File(src, "models/mine/clip.bin").readText())
        assertEquals("older", File(src, "models/mine/unet.bin").readText())
        assertFalse(File(src, "models/_loras/clip.bin").exists())
        assertEquals("older", File(src, "models/_loras/unet.bin").readText())
        assertEquals(listOf("_loras/unet.bin", "mine/clip.bin", "mine/unet.bin"), kept.map { it.relativeTo(File(src, "models")).invariantSeparatorsPath }.sorted())
        assertEquals("newer", File(dst, "models/mine/unet.bin").readText())
    }

    /** ⚠ Both ends one and the same folder by another path: nothing is deleted. */
    @Test
    fun oneFolderByTwoPathsLosesNothing() {
        val src = tmp.newFolder("app")
        file(src, "models/qteamix/unet.bin", "the only copy")
        ModelStorage.moveRoots(src, File(src, "../app"), ::noop, { false })
        assertEquals("the only copy", File(src, "models/qteamix/unet.bin").readText())
    }

    @Test
    fun aLeftoverHalfCopyDoesNotBlockTheRerun() {
        val src = tmp.newFolder("app")
        val dst = tmp.newFolder("download")
        file(src, "models/qteamix/unet.bin", "unet")
        file(dst, "models/qteamix/unet.bin.moving", "half")

        ModelStorage.moveRoots(src, dst, ::noop, { false })

        assertEquals("unet", File(dst, "models/qteamix/unet.bin").readText())
    }

    @Test
    fun onlyMovesTheNamedItems() {
        val src = tmp.newFolder("app")
        val dst = tmp.newFolder("download")
        file(src, "models/qteamix/unet.bin", "a")
        file(src, "models/anythingv5/unet.bin", "b")

        ModelStorage.moveRoots(src, dst, ::noop, { false }, only = setOf("models/qteamix"))

        assertTrue(File(dst, "models/qteamix/unet.bin").isFile)
        assertTrue(File(src, "models/anythingv5/unet.bin").isFile)
        assertFalse(File(dst, "models/anythingv5").exists())
    }
}
