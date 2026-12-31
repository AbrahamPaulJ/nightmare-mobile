package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Whichever mode's folder holds MOSS-Image SFT's weights and whichever holds its other parts, a launch finds them all (#243). */
@RunWith(RobolectricTestRunner::class)
class MossPartsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val new = ModelCatalog.MOSS_SFT_DIT
    private val old = ModelCatalog.MOSS_SFT_OLD_DIT
    private val modes = listOf(MossModes.FOUR, MossModes.SIX, MossModes.FULL)
    private val parts = listOf("llm.gguf", "vae.safetensors", "tokenizer.json")
    private fun spec(id: String) = ModelCatalog.byId(id)!!
    private fun size(name: String) = spec(MossModes.SIX).files.first { it.name == name }.bytes

    @Before fun clean() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11L shl 30))
    }
    @After fun back() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(null)
    }

    private fun put(id: String, name: String, bytes: Long) {
        val dir = spec(id).ownDir(ctx).apply { mkdirs() }
        java.nio.file.Files.newByteChannel(
            File(dir, name).toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }
    private fun lora(id: String) = spec(id).ownLora?.let { l -> put(id, l, spec(id).files.first { it.name == l }.bytes) }

    /** What the backend does not find for [id] (`main.cpp`, backend 040): the weights in `--model_dir` alone, a part there or in the FIRST folder of `--wan_parts`. */
    private fun lacks(id: String): List<String> {
        val s = spec(id)
        val own = s.ownDir(ctx)
        val dir = s.launchDir(own)
        val links = s.partsLinks(own)
        fun part(name: String): File? = SharedFiles.resolve(dir, name)
            ?: if (links != null) links[name]?.takeIf { it.isFile } else s.donorDirs(own).firstOrNull()?.let { File(it, name) }?.takeIf { it.isFile }
        val dit = s.filesHere(own).first { it.name == "dit.gguf" }
        return parts.filter { part(it)?.length() != size(it) } + listOfNotNull("dit.gguf".takeIf { SharedFiles.resolve(dir, it)?.length() != dit.bytes })
    }

    /** ⚠ The reporter's own folders: 6 to 8 steps came first and holds the parts, Full came later and holds the weights. */
    @Test fun theReportersFolders() {
        for (p in parts) put(MossModes.SIX, p, size(p))
        lora(MossModes.SIX)
        lora(MossModes.FOUR)
        lora("moss_image_base")
        put("moss_image_base", "dit.gguf", spec("moss_image_base").files.first { it.name == "dit.gguf" }.bytes)
        put(MossModes.FULL, "dit.gguf", new.bytes)
        for (id in modes + "moss_image_base") {
            assertTrue("$id is installed", spec(id).installed(ctx))
            assertEquals(id, emptyList<String>(), lacks(id))
        }
    }

    /** ⭐ Every place the weights can be in, times every place of the encoder, times every place of the other two parts. */
    @Test fun everyLayoutStarts() {
        val red = ArrayList<String>()
        var started = 0
        for (weights in listOf("new", "old", "new, an old copy at 4 steps")) for (ditAt in modes) for (llmAt in modes) for (restAt in modes) {
            if (weights.length > 3 && ditAt == MossModes.FOUR) continue
            // Full never downloads the older weights, and no mode looks for them there.
            if (weights == "old" && ditAt == MossModes.FULL) continue
            ModelCatalog.root(ctx).deleteRecursively()
            for (id in modes) { spec(id).ownDir(ctx).mkdirs(); lora(id) }
            put(ditAt, "dit.gguf", if (weights == "old") old.bytes else new.bytes)
            if (weights.length > 3) put(MossModes.FOUR, "dit.gguf", old.bytes)
            put(llmAt, "llm.gguf", size("llm.gguf"))
            for (p in parts - "llm.gguf") put(restAt, p, size(p))
            for (id in modes) if (spec(id).installed(ctx)) {
                started++
                lacks(id).takeIf { it.isNotEmpty() }?.let { red += "$id lacks $it: $weights weights at $ditAt, encoder at $llmAt, the rest at $restAt" }
            }
        }
        println("MOSSPARTS $started launches, ${red.size} without a part\n" + red.joinToString("\n"))
        // ⚠ Full never runs on the older weights: 18 layouts, two modes; the other 45 start all three.
        assertEquals(18 * 2 + 45 * 3, started)
        assertEquals(red.joinToString("\n"), 0, red.size)
    }

    /** ⭐ A part this model reads by reference goes along too. */
    @Test fun aReferencedPartGoesAlong() {
        put(MossModes.FULL, "dit.gguf", new.bytes)
        lora(MossModes.SIX)
        for (p in parts - "llm.gguf") put(MossModes.SIX, p, size(p))
        put("moss_import", size("llm.gguf"))
        SharedFiles.writeRef(spec(MossModes.SIX).ownDir(ctx), "llm.gguf", File(ModelCatalog.root(ctx), "moss_import/llm.gguf"))
        assertEquals(spec(MossModes.FULL).ownDir(ctx), spec(MossModes.SIX).launchDir(spec(MossModes.SIX).ownDir(ctx)))
        assertEquals(emptyList<String>(), lacks(MossModes.SIX))
    }
    private fun put(folder: String, bytes: Long) {
        val dir = File(ModelCatalog.root(ctx), folder).apply { mkdirs() }
        java.io.RandomAccessFile(File(dir, "llm.gguf"), "rw").use { it.setLength(bytes) }
    }

    /** ⚠ A launch in another model's folder finds its own parts through the links alone, so a model whose backend reads none must never share its weights. */
    @Test fun onlyModelsThatReadPartsShareTheirWeights() {
        val all = ModelCatalog.builtIn + ModelCatalog.video
        val shares = all.filter { s ->
            val mine = (s.files + s.builds.flatMap { it.files }).filter { it.name == "dit.gguf" }
            s.partsFrom?.let { ModelCatalog.byId(it) }?.let { d -> (d.files + d.builds.flatMap { it.files }).any { f -> mine.any { it.url == f.url } } } == true || MossModes.groupOf(s.id) != null
        }
        println("MOSSPARTS may launch in another folder: " + shares.map { it.id })
        assertTrue(shares.any { it.id == MossModes.FOUR })
        for (s in shares) assertTrue(s.id, s.readsFromParts.containsAll(parts))
    }
}
