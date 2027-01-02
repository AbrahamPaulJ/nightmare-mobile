package com.abrah.nightmare.vlm

import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.SharedFiles
import com.abrah.nightmare.sparseFile
import com.abrah.nightmare.vlm.PromptSources.Copy
import com.abrah.nightmare.vlm.PromptSources.Env
import com.abrah.nightmare.vlm.PromptSources.Kind
import com.abrah.nightmare.vlm.PromptSources.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ⭐ TG-009: which model Enhance and Describe run on, in each installed combination, and every guard the skeptic asked
 * for (the shipped model first, Describe only with a matching projector, the 8B and 9B off routes they cannot run on,
 * a slimmed MOSS folder and a mismatched projector never used).
 */
class PromptSourcesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val gib = 1L shl 30
    private val v79 = Env(twoSessions = true, ramBytes = 11L * gib)     // a 12 GB S25
    private val v79big = Env(twoSessions = true, ramBytes = 15L * gib)  // a 16 GB phone
    private val v73 = Env(twoSessions = false, ramBytes = 15L * gib, oneSession = true)    // one session
    private val cpu = Env(twoSessions = false, ramBytes = 11L * gib)    // v69 or no Snapdragon

    private val shipped = Source(Kind.SHIPPED, File("/m/qwen3vl4b/model.gguf"), 2_369_548_000L, File("/m/qwen3vl4b/mmproj.gguf"), 453_974_368L)

    /** The sources for a phone holding [files] (catalogue file to the image model it is found under). */
    private fun phone(shippedToo: Boolean, vararg files: Pair<com.abrah.nightmare.RemoteFile, String>): List<Source> {
        val held = files.toMap()
        return PromptSources.installed(shipped.takeIf { shippedToo }) { f ->
            held[f]?.let { Copy(File("/m/$it/${f.name}"), it) }
        }
    }

    @Test
    fun everyEncoderIsTheCataloguesOwnFile() {
        fun ids(f: com.abrah.nightmare.RemoteFile) = ModelCatalog.listers(f).map { it.id }.toSet()
        assertTrue(ids(PromptSources.VL4B).containsAll(setOf("krea2_turbo", "flux3_klein", "fibo2_edit_turbo", "minimax_h3_fast")))
        assertTrue(ids(PromptSources.VL4B_VISION).containsAll(setOf("fibo2_edit_turbo", "fibo2_dev", "rmbg3", "minimax_h3_ref")))
        assertTrue("qwen_image_2_1" in ids(PromptSources.VL8B))
        assertTrue("qwen_image_2_1" in ids(PromptSources.VL8B_VISION))
        assertTrue("ideogram_4_turbo" in ids(PromptSources.VL8B_UNSLOTH))
        assertTrue("ideogram_46_dev" in ids(PromptSources.VL8B_UNSLOTH))
        assertTrue("flux2_klein_9b" in ids(PromptSources.QWEN3_8B))
        assertTrue(ids(PromptSources.QWEN35_9B).containsAll(setOf("moss_image", "moss_image_4step", "moss_image_4step_fast", "moss_image_base", "moss_image_turbo")))
    }

    @Test
    fun theShippedModelWinsWhenItIsDownloaded() {
        val all = phone(
            true,
            PromptSources.VL4B to "krea2_turbo", PromptSources.VL4B_VISION to "fibo2_dev",
            PromptSources.VL8B to "qwen_image_2_1", PromptSources.QWEN35_9B to "moss_image",
        )
        assertEquals(Kind.SHIPPED, PromptSources.pick(all, picture = false, env = v79)?.kind)
        assertEquals(Kind.SHIPPED, PromptSources.pick(all, picture = true, env = v79)?.kind)
        // ⭐ …everywhere it was offered before: a v73 or CPU-only phone keeps it too.
        assertEquals(Kind.SHIPPED, PromptSources.pick(all, picture = true, env = cpu)?.kind)
    }

    @Test
    fun withoutItThe4BComesFirstThenThe8BThenMoss() {
        val all = phone(false, PromptSources.VL4B to "krea2_turbo", PromptSources.VL8B to "qwen_image_2_1", PromptSources.QWEN35_9B to "moss_image")
        assertEquals(listOf(Kind.VL4B, Kind.VL8B, Kind.QWEN35_9B), all.map { it.kind })
        val s = PromptSources.pick(all, picture = false, env = v79)!!
        assertEquals(Kind.VL4B, s.kind)
        assertEquals("krea2_turbo", s.from)
        assertEquals(Kind.VL8B, PromptSources.pick(phone(false, PromptSources.VL8B_UNSLOTH to "ideogram_4_turbo", PromptSources.QWEN35_9B to "moss_image"), false, v79)?.kind)
        assertEquals(Kind.QWEN3_8B, PromptSources.pick(phone(false, PromptSources.QWEN3_8B to "flux2_klein_9b", PromptSources.QWEN35_9B to "moss_image"), false, v79)?.kind)
        assertEquals(Kind.QWEN35_9B, PromptSources.pick(phone(false, PromptSources.QWEN35_9B to "moss_image"), false, v79)?.kind)
        assertNull(PromptSources.pick(phone(false), false, v79))
    }

    @Test
    fun describeNeedsA4BAndItsProjector() {
        // Krea 2 alone: Enhance yes, Describe no (the popup offers the shipped download).
        val krea = phone(false, PromptSources.VL4B to "krea2_turbo")
        assertEquals(Kind.VL4B, PromptSources.pick(krea, false, v79)?.kind)
        assertNull(PromptSources.pick(krea, true, v79))
        // Fibo 2.0 Dev's projector beside Krea 2's encoder: one pair, from two folders.
        val pair = phone(false, PromptSources.VL4B to "krea2_turbo", PromptSources.VL4B_VISION to "fibo2_dev")
        val s = PromptSources.pick(pair, true, v79)!!
        assertEquals(Kind.VL4B, s.kind)
        assertEquals(File("/m/fibo2_dev/llm_vision.gguf"), s.mmproj)
        assertEquals(PromptSources.VL4B_VISION.bytes, s.mmprojBytes)
        // ⚠ A projector alone is nothing.
        assertNull(PromptSources.pick(phone(false, PromptSources.VL4B_VISION to "fibo2_dev"), false, v79))
    }

    @Test
    fun mossGivesEnhanceOnlyAndOnlyOnTwoSessions() {
        val moss = phone(false, PromptSources.QWEN35_9B to "moss_image")
        assertNull(PromptSources.pick(moss, true, v79big))
        assertEquals(Kind.QWEN35_9B, PromptSources.pick(moss, false, v79)?.kind)
        // ⚠ Off the CPU-only routes (v69, no Snapdragon); on one-session v73 never by itself.
        assertNull(PromptSources.pick(moss, false, cpu))
        assertNull(PromptSources.pick(moss, false, v73))
        // ⚠ …and passed over once it did not load here.
        assertNull(PromptSources.pick(moss, false, v79.copy(failedHere = { it.kind == Kind.QWEN35_9B })))
    }

    @Test
    fun the8BPairDescribesOnlyOnThe16GbClass() {
        val qwen = phone(false, PromptSources.VL8B to "qwen_image_2_1", PromptSources.VL8B_VISION to "qwen_image_2_1")
        assertNull(PromptSources.pick(qwen, true, v79))
        assertNull(PromptSources.pick(qwen, true, v79.copy(ramBytes = 0L))) // unknown RAM is not 16 GB
        assertEquals(Kind.VL8B, PromptSources.pick(qwen, true, v79big)?.kind)
        assertNull(PromptSources.pick(qwen, true, v73))
        // Enhance from it on a 12 GB phone, text only.
        assertEquals(Kind.VL8B, PromptSources.pick(qwen, false, v79)?.kind)
        // ⭐ A 4B that cannot describe does not hide the 8B pair on a 16 GB phone.
        val both = phone(false, PromptSources.VL4B to "krea2_turbo", PromptSources.VL8B to "qwen_image_2_1", PromptSources.VL8B_VISION to "qwen_image_2_1")
        assertEquals(Kind.VL4B, PromptSources.pick(both, false, v79big)?.kind)
        assertEquals(Kind.VL8B, PromptSources.pick(both, true, v79big)?.kind)
    }

    @Test
    fun aFailingBigModelLeavesThe4BAlone() {
        val all = phone(false, PromptSources.VL4B to "krea2_turbo", PromptSources.QWEN35_9B to "moss_image")
        val failed = v79.copy(failedHere = { true })
        assertEquals(Kind.VL4B, PromptSources.pick(all, false, failed)?.kind)
    }

    @Test
    fun aBigModelKilledOrWithoutAContextIsRememberedToo() {
        fun remembers(error: String, big: Boolean = true, first: Boolean = true, fileOk: Boolean = true, pinned: Boolean = false) =
            VisionDescriber.remembersBigFailure(error, big, first, fileOk, pinned)
        val ctx = "could not create a context of 4096 tokens"
        assertTrue(remembers("could not load the model /m/moss_image/llm.gguf"))
        // ⭐ The low-memory killer taking the 9B's process, and no memory for its context: passed over next time.
        assertTrue(remembers(VisionDescriber.PROCESS_ENDED))
        assertTrue(remembers(ctx))
        // ⭐ It loads and cannot run: every tap loaded it again.
        for (e in listOf("reading the prompt failed at token 0", "decode failed after 0 tokens")) {
            assertTrue(e, remembers(e))
            assertFalse(e, remembers(e, first = false))
            assertFalse(e, remembers(e, big = false))
        }
        assertFalse("it does run here", remembers("decode failed after 120 tokens"))
        // ⚠ Only on the first route, for a whole file, on sessions the harness did not pin, and only for a big model.
        assertFalse(remembers(VisionDescriber.PROCESS_ENDED, first = false))
        assertFalse(remembers(ctx, fileOk = false))
        assertFalse(remembers(VisionDescriber.PROCESS_ENDED, pinned = true))
        assertFalse(remembers(VisionDescriber.PROCESS_ENDED, big = false))
        assertFalse(remembers("could not load the model /m/qwen3vl4b/model.gguf", big = false))
        // Other errors are not a load failure.
        assertFalse(remembers("reading the picture failed (1)"))
        assertFalse(remembers("the vision model did not answer in 10 minutes"))
    }

    @Test
    fun theHarnessPinTakesAnInstalledKind() {
        val all = phone(true, PromptSources.VL4B to "krea2_turbo", PromptSources.QWEN35_9B to "moss_image")
        assertEquals(Kind.VL4B, PromptSources.pick(all, false, v79, pin = Kind.VL4B)?.kind)
        assertEquals(Kind.QWEN35_9B, PromptSources.pick(all, false, v79, pin = Kind.QWEN35_9B)?.kind)
        assertNull(PromptSources.pick(all, false, v79, pin = Kind.VL8B))
        // The pin does not lift a guard.
        assertNull(PromptSources.pick(all, false, cpu, pin = Kind.QWEN35_9B))
        assertEquals(Kind.QWEN35_9B, PromptSources.kindNamed(" qwen35_9b "))
        assertNull(PromptSources.kindNamed(null))
    }

    // ---- on disk ([PromptSources.copyIn]) ----

    private fun root() = File(tmp.root, "models").apply { mkdirs() }

    @Test
    fun aFileIsFoundAtItsExactSizeInAnyCatalogueFolder() {
        val root = root()
        assertNull(PromptSources.copyIn(root, PromptSources.VL4B))
        sparseFile(File(root, "flux3_klein/llm.gguf"), PromptSources.VL4B.bytes)
        val c = PromptSources.copyIn(root, PromptSources.VL4B)!!
        assertEquals(File(root, "flux3_klein/llm.gguf"), c.file)
        assertEquals(ModelCatalog.byId("flux3_klein")!!.label, c.from)
    }

    @Test
    fun aWrongSizeOrAnImportsFolderIsNeverUsed() {
        val root = root()
        sparseFile(File(root, "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes - 1)
        assertNull(PromptSources.copyIn(root, PromptSources.VL4B))
        // ⚠ A person's own model folder (an import) holds an exact copy: not a catalogue folder, not used.
        sparseFile(File(root, "my_krea_import/llm.gguf"), PromptSources.VL4B.bytes)
        assertNull(PromptSources.copyIn(root, PromptSources.VL4B))
        // ⚠ The same name and size in a folder whose model lists ANOTHER file there (Klein 4B's Qwen3-4B): no.
        sparseFile(File(root, "flux2_klein_4b/llm.gguf"), PromptSources.VL4B.bytes)
        assertNull(PromptSources.copyIn(root, PromptSources.VL4B))
    }

    /** ⭐ TG-079: an imported Klein 9B holds the catalogue's encoder, and only that very file counts. */
    @Test
    fun anImportsEncoderIsUsedWhenItIsThePublishedFile() {
        val root = root()
        val import = ModelCatalog.byId("flux2_klein_9b")!!.copy(id = "my_klein", label = "My Klein", isCustom = true)
        val llm = File(root, "my_klein/llm.gguf")
        sparseFile(llm, PromptSources.QWEN3_8B.bytes)
        val published = PromptSources.ENDS.getValue(PromptSources.QWEN3_8B)
        fun copy(ends: String?) = PromptSources.copyIn(root, PromptSources.QWEN3_8B, listOf(import)) { ends }
        val c = copy(published)!!
        assertEquals(llm, c.file)
        assertEquals("named by the import", "My Klein", c.from)
        // ⚠ The person's own file of that name and size: read for real, its ends are not the published ones.
        assertNull(PromptSources.copyIn(root, PromptSources.QWEN3_8B, listOf(import)))
        assertNull("unreadable", copy(null))
        assertNull("another file's ends", copy(PromptSources.ENDS.getValue(PromptSources.VL8B)))
        // The built-in's own copy names it first.
        sparseFile(File(root, "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        assertEquals(ModelCatalog.byId("flux2_klein_9b")!!.label, copy(published)!!.from)
        // A reference in the import's folder is followed, as in any other.
        File(root, "my_klein2").mkdirs()
        SharedFiles.writeRef(File(root, "my_klein2"), "llm.gguf", llm)
        File(root, "flux2_klein_9b").deleteRecursively()
        assertEquals(llm, PromptSources.copyIn(root, PromptSources.QWEN3_8B, listOf(import.copy(id = "my_klein2"))) { published }!!.file)
        assertNull("one byte short", run { sparseFile(llm, PromptSources.QWEN3_8B.bytes - 1); copy(published) })
    }

    @Test
    fun everyEncoderHasItsPublishedEnds() {
        val files = PromptSources.ENCODERS.flatMap { listOfNotNull(it.llm, it.vision) }
        assertEquals(files.toSet(), PromptSources.ENDS.keys)
        assertEquals("no two the same", files.size, PromptSources.ENDS.values.toSet().size)
        assertTrue(PromptSources.ENDS.values.all { it.matches(Regex("[0-9a-f]{32}")) })
    }

    @Test
    fun aReferenceIsFollowed() {
        val root = root()
        val kept = File(root, "my_import/llm.gguf")
        sparseFile(kept, PromptSources.VL4B.bytes)
        File(root, "flux3_klein").mkdirs()
        SharedFiles.writeRef(File(root, "flux3_klein"), "llm.gguf", kept)
        assertEquals(kept, PromptSources.copyIn(root, PromptSources.VL4B)?.file)
    }

    @Test
    fun aSlimmedMossFolderIsSkipped() {
        val root = root()
        val moss = File(root, "moss_image")
        sparseFile(File(moss, "llm.gguf"), PromptSources.QWEN35_9B.bytes)
        assertEquals(File(moss, "llm.gguf"), PromptSources.copyIn(root, PromptSources.QWEN35_9B)?.file)
        // ⚠ The header and a hole of the same length (HexAnima.slimMoss): every size check passes, no weights.
        File(moss, "${com.abrah.nightmare.HexAnima.MOSS_PACK}/.originals-removed").apply { parentFile!!.mkdirs(); writeText("dit.gguf llm.gguf\n") }
        assertNull(PromptSources.copyIn(root, PromptSources.QWEN35_9B))
    }

    @Test
    fun aProjectorPairsOnlyWithTheModelOfItsOwnRepository() {
        val root = root()
        sparseFile(File(root, "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        // Qwen Image's 8B projector, with no 8B model: the 4B must not borrow it.
        sparseFile(File(root, "qwen_image_2_1/llm_vision.gguf"), PromptSources.VL8B_VISION.bytes)
        val all = PromptSources.installed(null) { PromptSources.copyIn(root, it) }
        assertEquals(listOf(Kind.VL4B), all.map { it.kind })
        assertNull(all.single().mmproj)
        assertNull(PromptSources.pick(all, true, v79big))
        // H3 Reference's 4B projector, in its own folder, pairs with Krea 2's 4B.
        sparseFile(File(root, "minimax_h3_ref/llm_vision.gguf"), PromptSources.VL4B_VISION.bytes)
        val paired = PromptSources.installed(null) { PromptSources.copyIn(root, it) }.single()
        assertEquals(File(root, "minimax_h3_ref/llm_vision.gguf"), paired.mmproj)
        assertTrue(paired.whole())
    }

    // ---- per model state ----

    @Test
    fun learnedSessionsAreKeptPerModel() {
        assertEquals("devices", PromptSources.prefKey("devices", shipped))
        val vl4b = phone(false, PromptSources.VL4B to "krea2_turbo").single()
        val moss = phone(false, PromptSources.QWEN35_9B to "moss_image").single()
        assertEquals("devices:llm.gguf:2375774112", PromptSources.prefKey("devices", vl4b))
        assertNotEquals(PromptSources.prefKey("devices", vl4b), PromptSources.prefKey("devices", moss))
        assertNotEquals(PromptSources.prefKey("vision_cpu", vl4b), PromptSources.prefKey("devices", vl4b))
    }

    @Test
    fun freeMemoryFollowsTheChosenFile() {
        assertEquals(PromptSources.MIN_FREE, PromptSources.needFree(shipped, withProjector = true))
        val vl4b = phone(false, PromptSources.VL4B to "krea2_turbo", PromptSources.VL4B_VISION to "fibo2_dev").single()
        assertEquals(PromptSources.MIN_FREE, PromptSources.needFree(vl4b, withProjector = true))
        val moss = phone(false, PromptSources.QWEN35_9B to "moss_image").single()
        val need = PromptSources.needFree(moss, withProjector = false)
        assertEquals(PromptSources.QWEN35_9B.bytes + gib, need)
        // 5.5 GiB free is enough for the shipped 4B and not for MOSS's 9B: the checkpoint goes out first.
        val free = 11L * gib / 2
        assertEquals(VisionDescriber.Unload.NO, VisionDescriber.unloadFor(free, loaded = true, rendering = false, needBytes = PromptSources.MIN_FREE))
        assertEquals(VisionDescriber.Unload.STOP, VisionDescriber.unloadFor(free, loaded = true, rendering = false, needBytes = need))
        assertEquals(VisionDescriber.Unload.REFUSE, VisionDescriber.unloadFor(free, loaded = true, rendering = true, needBytes = need))
    }

    @Test
    fun aBigModelIsNotWalkedDownToTheCpu() {
        val two = VisionDescriber.Route(VisionDescriber.TWO_SESSIONS, visionNpu = true)
        assertEquals("HTP0", VisionDescriber.nextRoute(two, "could not load the model /x.gguf", false, true, false)?.devices)
        assertNull(VisionDescriber.nextRoute(two, "could not load the model /x.gguf", false, true, false, big = true))
        // The picture's CPU retry is unchanged for a big model with a projector.
        assertEquals(
            VisionDescriber.Route(VisionDescriber.TWO_SESSIONS, visionNpu = false),
            VisionDescriber.nextRoute(two, "reading the picture failed (1)", true, true, false, big = true),
        )
    }

    // ---- think blocks ----

    @Test
    fun aThinkBlockNeverReachesThePrompt() {
        val plain = "  A cat on a red sofa, soft light.\n"
        assertEquals(plain, PromptSources.stripThink(plain)) // the shipped model's answers are untouched
        assertEquals("A cat.", PromptSources.stripThink("<think>\nThe user wants a cat.\n</think>\n\nA cat."))
        assertEquals("A cat.", PromptSources.stripThink("<think>\n\n</think>\n\nA cat."))
        // Cut off by the token limit while thinking: nothing usable.
        assertEquals("", PromptSources.stripThink("<think>\nFirst, the subject"))
        // The opening tag was in the prompt: everything before the closing one was thinking.
        assertEquals("A cat.", PromptSources.stripThink("The user wants a cat.</think>\nA cat."))
        assertFalse(PromptSources.stripThink("<think>a</think>A dog <think>b").contains("think"))
    }

    /** ⭐ Enhance's window (the user, 2026-12-27): the pick goes first while it is there, and each model is offered once. */
    @Test
    fun thePickedModelWritesWhileItIsThere() {
        val s = phone(true, PromptSources.VL4B to "Krea 2", PromptSources.VL8B to "Qwen", PromptSources.VL8B_UNSLOTH to "Ideogram", PromptSources.QWEN35_9B to "MOSS")
        assertEquals(listOf(Kind.SHIPPED, Kind.VL4B, Kind.VL8B, Kind.QWEN35_9B), PromptSources.choices(s, v79).map { it.kind })
        assertEquals("not on the CPU alone", listOf(Kind.SHIPPED, Kind.VL4B), PromptSources.choices(s, cpu).map { it.kind })
        assertEquals(Kind.QWEN35_9B, PromptSources.pick(s, false, v79, chosen = Kind.QWEN35_9B)?.kind)
        assertEquals("gone: the order again", Kind.SHIPPED, PromptSources.pick(s, false, v79, chosen = Kind.QWEN3_8B)?.kind)
        assertEquals("it cannot run here", Kind.SHIPPED, PromptSources.pick(s, false, cpu, chosen = Kind.QWEN35_9B)?.kind)
    }

    /** ⭐ Abraham, 2026-12-28: on one NPU session (the 8 Gen 2) a big encoder is offered, runs when picked, and only for Enhance. */
    @Test
    fun oneSessionRunsABigModelOnlyWhenPicked() {
        val s = phone(false, PromptSources.QWEN3_8B to "Klein 9B", PromptSources.VL8B to "Qwen", PromptSources.VL8B_VISION to "Qwen")
        assertNull("never by itself", PromptSources.pick(s, false, v73))
        assertEquals(listOf(Kind.VL8B, Kind.QWEN3_8B), PromptSources.choices(s, v73).map { it.kind })
        assertEquals(Kind.QWEN3_8B, PromptSources.pick(s, false, v73, chosen = Kind.QWEN3_8B)?.kind)
        assertNull("Describe stays as it was", PromptSources.pick(s, true, v73, chosen = Kind.VL8B))
        assertNull("the CPU alone never", PromptSources.pick(s, false, cpu, chosen = Kind.QWEN3_8B))
        assertEquals("the harness's pin counts as a pick", Kind.QWEN3_8B, PromptSources.pick(s, false, v73, pin = Kind.QWEN3_8B)?.kind)
        // It did not load: not run, not offered.
        val failed = v73.copy(failedHere = { it.kind == Kind.QWEN3_8B })
        assertNull(PromptSources.pick(s, false, failed, chosen = Kind.QWEN3_8B))
        assertEquals(listOf(Kind.VL8B), PromptSources.choices(s, failed).map { it.kind })
    }

    /** ⭐ One session's window holds part of a big file; the rest is the CPU's, with a working buffer of its own to pay for. */
    @Test
    fun aBigModelOnOneSessionIsSplit() {
        val klein = phone(false, PromptSources.QWEN3_8B to "Klein 9B").single()
        val moss = phone(false, PromptSources.QWEN35_9B to "MOSS").single()
        val krea = phone(false, PromptSources.VL4B to "Krea 2").single()
        assertEquals(24, PromptSources.npuLayers(klein, "HTP0"))
        assertEquals(19, PromptSources.npuLayers(moss, "HTP0"))
        for (s in listOf(klein, moss)) {
            assertTrue(PromptSources.npuLayers(s, "HTP0") * (s.modelBytes / s.kind.layers) <= 3 * gib)
            assertEquals("two sessions hold it whole", 99, PromptSources.npuLayers(s, VisionDescriber.TWO_SESSIONS))
            assertEquals(PromptSources.needFree(s, false) + gib / 2, PromptSources.needFree(s, false, split = true))
        }
        for (s in listOf(krea, shipped)) {
            assertEquals("a 4B fits one window, as before", 99, PromptSources.npuLayers(s, "HTP0"))
            assertFalse(PromptSources.splits(s, "HTP0"))
        }
        assertEquals(0, PromptSources.npuLayers(shipped, "none"))
        assertEquals(PromptSources.QWEN3_8B.bytes + 3 * gib / 2, PromptSources.needFree(klein, false, split = true))
    }

    /** ⚠ Unchanged at the usual context; a larger one asks for its own room. */
    @Test
    fun aLargerContextAsksForMoreMemory() {
        assertEquals(PromptSources.needFree(shipped, true), PromptSources.needFree(shipped, true, PromptSources.CTX))
        // ⭐ …and what the engine keeps of the Chat's beginning.
        assertEquals(200L shl 20, PromptSources.needFree(shipped, true, keep = true) - PromptSources.needFree(shipped, true))
        // 4096 tokens of 147,456 bytes each.
        assertEquals(603_979_776L, PromptSources.needFree(shipped, true, 2 * PromptSources.CTX) - PromptSources.needFree(shipped, true))
    }
}
