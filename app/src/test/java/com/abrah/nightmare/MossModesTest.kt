package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.ui.ModelRow
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ MOSS-Image SFT as ONE model with modes ([MossModes]): what is downloaded, what is shared, one card, and every id from before. */
@RunWith(RobolectricTestRunner::class)
class MossModesTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val elite = DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11L shl 30)
    private val gen3 = DeviceProbe.Caps(75, 8, true, "SM8650", ramBytes = 11L shl 30)
    private fun spec(id: String) = ModelCatalog.byId(id)!!
    private val four get() = spec(MossModes.FOUR)
    private val six get() = spec(MossModes.SIX)
    private val fast get() = spec(MossModes.FAST)
    private val turbo get() = spec(MossModes.TURBO)
    private val base get() = spec("moss_image_base")

    @Before fun clean() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(elite)
    }
    @After fun back() {
        ModelCatalog.root(ctx).deleteRecursively()
        CustomModels.scan(ctx)
        for (id in listOf(MossModes.FOUR, MossModes.SIX, MossModes.FULL, MossModes.FAST)) DitRoute.set(ctx, id, RunOn.AUTO)
        DeviceProbe.measuredForTest(null)
    }

    private fun sparse(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        val f = File(dir, name).apply { delete() }
        java.nio.file.Files.newByteChannel(
            f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }
    /** As Download leaves it: every file no installed model lends. Returns what was downloaded. */
    private fun install(s: ModelSpec): List<String> {
        val get = s.toFetch(ctx)
        for (f in get) sparse(s.ownDir(ctx), f.name, f.bytes)
        assertTrue("${s.id} is installed", s.installed(ctx))
        return get.map { it.name }
    }
    private fun rows(caps: DeviceProbe.Caps = elite) = ModelCatalog.builtIn.filter { it.family == Family.MOSS }.map { s ->
        val here = s.installed(ctx)
        ModelRow(s, s.buildFor(caps), installed = here, selected = false, onDisk = if (here) s.bytesOnDisk(ctx) else 0L, fetchBytes = s.buildFor(caps)?.let { s.fetchBytes(ctx, it) } ?: 0L)
    }.filterNot { it.spec.hiddenHere(caps, it.installed) }

    // ---- what is downloaded ----

    @Test fun fourStepsIsWhatEverybodyGets() {
        for (c in listOf(elite, gen3)) {
            DeviceProbe.measuredForTest(c)
            val card = MossModes.oneCard(rows(c), c).first { it.name != null }
            assertEquals(c.soc, MossModes.FOUR, card.spec.id)
            assertEquals("MOSS-Image SFT", card.name)
        }
        assertSame("the first MOSS is a new flow's", four, ModelCatalog.builtIn.first { it.family == Family.MOSS })
    }

    /** ⭐ 6 to 8 steps beside 4 is its LoRA alone, whichever came first, and the launch goes where the weights are. */
    @Test fun aModeMoreIsItsLoraAlone() {
        install(four)
        assertEquals(listOf(ModelCatalog.MOSS_SFT_LORA), install(six))
        assertEquals(four.ownDir(ctx), six.launchDir(six.ownDir(ctx)))
        assertEquals(ModelCatalog.MOSS_SFT_LORA, six.ownLoraFile(six.ownDir(ctx))?.name)
        assertEquals(six.ownDir(ctx), six.ownLoraFile(six.ownDir(ctx))?.parentFile)
        ModelCatalog.root(ctx).deleteRecursively()
        install(six)
        assertEquals(listOf(ModelCatalog.MOSS_LORA), install(four))
        assertEquals(six.ownDir(ctx), four.launchDir(four.ownDir(ctx)))
    }

    /** ⚠ Only between the modes: Base has files of the same names and sizes that are not these. */
    @Test fun theWeightsAreLentInsideTheModelOnly() {
        install(base)
        assertTrue("dit.gguf" in six.toFetch(ctx).map { it.name })
        assertFalse("the text encoder is", "llm.gguf" in six.toFetch(ctx).map { it.name })
        install(four)
        assertFalse(base.borrows(base.ownDir(ctx), base.active.first { it.name == "dit.gguf" }))
    }

    // ---- the older weights, the newer ones, and Full ----

    private val full get() = spec(MossModes.FULL)
    private val old get() = ModelCatalog.MOSS_SFT_OLD_DIT.bytes
    private val new get() = ModelCatalog.MOSS_SFT_DIT.bytes
    private fun dit(s: ModelSpec, bytes: Long) = sparse(s.ownDir(ctx), "dit.gguf", bytes)
    private fun oldPhone() { install(four); dit(four, old) }
    private fun fetches(c: DeviceProbe.Caps = elite) = MossModes.states(MossModes.FOUR, rows(c)).associate { it.kind to it.fetch }

    @Test fun fullIsFiftyStepsWithANegativePrompt() {
        assertEquals(50 to 3.0, full.steps to full.cfg)
        assertEquals("worst quality, bad anatomy, watermark, jpeg artifact", full.starterNegative)
        assertNull("no speed-up", full.ownLora)
        assertEquals("the newer file and no other", listOf(ModelCatalog.MOSS_SFT_DIT), full.files.filter { it.name == "dit.gguf" })
    }

    /** ⭐ What Abraham was promised: the older file goes on at 4 and 6 to 8 steps, nothing comes by itself, and Full asks for its download. */
    @Test fun theOlderFileGoesOnWorking() {
        oldPhone()
        assertTrue(four.installed(ctx))
        assertEquals("nothing by itself", emptyList<String>() to 0L, four.missing(ctx) to four.fetchBytes(ctx, four.best))
        assertEquals("the newer file alone", new, four.updateBytes(ctx))
        assertEquals("6 to 8 is its LoRA and no second file", listOf(ModelCatalog.MOSS_SFT_LORA), install(six))
        assertEquals(four.ownDir(ctx), six.launchDir(six.ownDir(ctx)))
        assertFalse(full.installed(ctx))
        assertEquals(mapOf(MossModes.Kind.FOUR to 0L, MossModes.Kind.SIX to 0L, MossModes.Kind.FULL to new, MossModes.Kind.FAST to old), fetches())
        val card = MossModes.oneCard(rows()).first { it.name != null }
        assertEquals(MossModes.FOUR, card.spec.id)
        assertEquals("a lost encoder is repaired alone", listOf("llm.gguf"), File(four.ownDir(ctx), "llm.gguf").delete().let { four.missing(ctx) })
    }

    /** ⚠ Full never runs on the older file, not even with it in its own folder. */
    @Test fun fullRefusesTheOlderFile() {
        oldPhone(); dit(full, old)
        assertFalse(full.installed(ctx))
        assertEquals(listOf("dit.gguf"), full.missing(ctx))
        assertEquals("all of it, not the difference", new, full.fetchBytes(ctx, full.best))
    }

    /** ⭐ The newer file once: every mode has its weights, from one copy, and there is nothing to update. */
    @Test fun theNewerFileServesEveryMode() {
        install(four); install(six)
        assertEquals("all three from one copy", emptyList<String>(), install(full))
        assertEquals(four.ownDir(ctx), full.launchDir(full.ownDir(ctx).apply { mkdirs() }))
        assertEquals(listOf(0L, 0L), listOf(four, six).map { it.updateBytes(ctx) })
        assertEquals(1, MossModes.all(four).count { File(it.ownDir(ctx), "dit.gguf").isFile })
        assertEquals("the app never picks it", MossModes.FOUR, MossModes.head(MossModes.groupOf(MossModes.FOUR)!!, elite))
    }

    /** ⭐ Asked for from Full's own row, the newer file lands in Full's folder: the others read it there and their older copies are named to go. */
    @Test fun fullsDownloadIsTheUpdateOfAll() {
        oldPhone(); install(six); dit(six, old); install(fast)
        assertEquals("not before the newer is here", emptyList<File>(), MossModes.oldWeights(ctx))
        assertEquals(listOf("dit.gguf"), install(full))
        assertEquals("never Fast's, which has the same size", setOf(four, six).map { File(it.ownDir(ctx), "dit.gguf") }.toSet(), MossModes.oldWeights(ctx).toSet())
        assertTrue(four.installed(ctx) && six.installed(ctx))
        assertEquals("even before they go", full.ownDir(ctx), four.launchDir(four.ownDir(ctx)))
        ModelCatalog.reclaimObsolete(ctx)
        assertEquals(setOf(MossModes.FULL, MossModes.FAST), MossModes.all(four).filter { File(it.ownDir(ctx), "dit.gguf").isFile }.map { it.id }.toSet())
        assertTrue(listOf(four, six, full, fast).all { it.installed(ctx) })
    }

    @Test fun theCardOffersTheUpdateWhicheverModeItStandsFor() {
        val h = listOf(four, fast).map { ModelRow(it, it.best, installed = true, selected = it.id == MossModes.FAST, updateBytes = if (it.id == MossModes.FOUR) new else 0L) }
        val card = MossModes.oneCard(h).single()
        assertEquals(Triple(MossModes.FAST, new, MossModes.FOUR), Triple(card.spec.id, card.updateBytes, card.updateSpec?.id))
        val f = listOf(full, fast).map { ModelRow(it, it.best, installed = true, selected = false) }
        assertEquals("Use opens no 8 minutes by itself", MossModes.FAST, MossModes.oneCard(f).single().spec.id)
    }

    /** ⚠ The 8 Gen 1's pack is made from the older file: it is neither offered the newer nor asked for it. */
    @Test fun gen1KeepsItsFile() {
        val c = DeviceProbe.Caps(69, 8, true, "SM8450", ramBytes = 11L shl 30)
        DeviceProbe.measuredForTest(c)
        assertNotNull("the route is on", six.buildFor(c))
        assertEquals(ModelCatalog.MOSS_SFT_OLD_DIT, six.active.first { it.name == "dit.gguf" })
        install(six)
        assertEquals(0L, six.updateBytes(ctx))
        assertNull(full.buildFor(c))
    }

    /** ⭐ Full brings its negative prompt over the app's own text; a person's stays. */
    @Test fun fullBringsItsNegativePrompt() {
        for ((had, then, back) in listOf(Triple(four.starterNegative, full.starterNegative, four.starterNegative), Triple("no dogs", "no dogs", "no dogs"))) {
            val vm = HarnessViewModel(ctx).also { vm ->
                vm.editCanvas { CanvasState(Workflow(Graph(listOf(
                    Node("p", PromptNode.name, params = mapOf("prompt" to "a cat", "negative" to had)),
                    Node("s", SdSampler.MOSS.name, params = mapOf("width" to "512", "height" to "512", "model" to MossModes.FOUR, "steps" to "4", "cfg" to "1.0"), inputs = mapOf("prompt" to Source("p", "prompt"))),
                )), emptyMap())) }
            }
            fun neg() = vm.canvas.workflow.graph.byId.getValue("p").params["negative"]
            vm.setRunMode(MossModes.FULL)
            assertEquals("50" to "3.0", vm.p("steps") to vm.p("cfg"))
            assertEquals(then, neg())
            vm.setRunMode(MossModes.FOUR)
            assertEquals(back, neg())
            assertEquals("a cat", vm.canvas.workflow.graph.byId.getValue("p").params["prompt"])
        }
    }

    // ---- the window ----

    @Test fun theWindowsRows() {
        install(four)
        fun kinds(c: DeviceProbe.Caps) = MossModes.states(MossModes.FOUR, rows(c)).map { it.kind to (it.fetch > 0) }
        assertEquals(listOf(MossModes.Kind.FOUR to false, MossModes.Kind.SIX to true, MossModes.Kind.FULL to false, MossModes.Kind.FAST to true), kinds(elite))
        assertEquals("the lora alone", six.active.first { it.name == six.ownLora }.bytes, MossModes.states(MossModes.FOUR, rows()).first { it.kind == MossModes.Kind.SIX }.fetch)
        DeviceProbe.measuredForTest(gen3)
        assertEquals("Fast is for the 8 Elite", listOf(MossModes.Kind.FOUR to false, MossModes.Kind.SIX to true, MossModes.Kind.FULL to false), kinds(gen3))
        assertTrue(MossModes.states("moss_image_base", rows(gen3)).isEmpty())
        assertTrue(MossModes.states("z_image_turbo", rows(gen3)).isEmpty())
    }

    // ---- Ideogram 4.6: 3 steps or 12 (TG-104) ----

    private val three get() = spec(MossModes.IDEOGRAM_THREE)
    private val twelve get() = spec(MossModes.IDEOGRAM_TWELVE)
    private fun ideogramRows(caps: DeviceProbe.Caps = elite) = listOf(three, twelve).map { s ->
        val here = s.installed(ctx)
        ModelRow(s, s.buildFor(caps), installed = here, selected = false, onDisk = if (here) s.bytesOnDisk(ctx) else 0L, fetchBytes = s.buildFor(caps)?.let { s.fetchBytes(ctx, it) } ?: 0L)
    }

    /** ⭐ 12 steps is the same model with no speed-up: every file of it is the 3-step one's, and a phone with that one has nothing to download. */
    @Test fun ideogramsTwelveStepsNeedNoFileOfTheirOwn() {
        assertEquals(Triple(12, 1.0, null), Triple(twelve.steps, twelve.cfg, twelve.ownLora))
        assertEquals(three.files.filter { it.name != three.ownLora }, twelve.files)
        install(spec("ideogram_4_turbo"))
        assertEquals(listOf("dit.gguf", ModelCatalog.IDEOGRAM46_LORA), install(three))
        assertEquals(emptyList<String>(), install(twelve))
        assertEquals(three.ownDir(ctx), twelve.launchDir(twelve.ownDir(ctx)))
        assertNull("no LoRA goes along", twelve.ownLoraFile(twelve.ownDir(ctx)))
        assertEquals(listOf(MossModes.Kind.THREE to 0L, MossModes.Kind.TWELVE to 0L), MossModes.states(three.id, ideogramRows()).map { it.kind to it.fetch })
        val card = MossModes.oneCard(ideogramRows()).single()
        assertEquals("Ideogram 4.6" to three.id, card.name to card.spec.id)
    }

    /** ⭐ Downloaded first, 12 steps lends its weights to 3, which adds its LoRA alone. ⚠ Ideogram 4's weights are another model's. */
    @Test fun ideogramsThreeStepsAddTheirLoraAlone() {
        install(twelve)
        assertEquals(listOf(ModelCatalog.IDEOGRAM46_LORA), install(three))
        assertEquals(twelve.ownDir(ctx), three.launchDir(three.ownDir(ctx)))
        ModelCatalog.root(ctx).deleteRecursively()
        install(spec("ideogram_4_turbo"))
        assertEquals(listOf("dit.gguf"), twelve.toFetch(ctx).map { it.name })
    }

    /** ⚠ Wherever 3 steps runs, 12 does, by the same route: the 8-bit mode, the chips below the 8 Gen 3, the largest edit that was measured. */
    @Test fun bothIdeogramModesRunAlike() {
        val chips = listOf(elite, gen3, DeviceProbe.Caps(73, 8, true, "SM8550", ramBytes = 11L shl 30), DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 11L shl 30), DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 7L shl 30))
        for (c in chips) {
            DeviceProbe.measuredForTest(c)
            fun of(s: ModelSpec) = listOf(s.buildFor(c) != null, DitRoute.rows(s), DitRoute.int8(s, c), BackendProcess.hmxEnv(s, c), ModelCatalog.gen2LargestMeasured(s.id, c), s.hiddenHere(c, here = false))
            assertEquals(c.soc, of(three), of(twelve))
        }
        DeviceProbe.measuredForTest(elite)
        assertEquals(three.id, MossModes.head(MossModes.groupOf(twelve.id)!!, elite))
    }

    /** ⭐ The window's tap: the node goes to 12 steps and back, its picture to edit stays wired. */
    @Test fun ideogramChangesItsSteps() {
        val vm = HarnessViewModel(ctx).also { vm ->
            vm.editCanvas { CanvasState(Workflow(Graph(listOf(
                Node("p", PromptNode.name, params = mapOf("prompt" to "a sign that reads OPEN", "negative" to "")),
                Node("s", SdSampler.IDEOGRAM46.name, params = mapOf("width" to "768", "height" to "768", "model" to three.id, "steps" to "3", "cfg" to "1.0"), inputs = mapOf("prompt" to Source("p", "prompt"))),
            )), emptyMap())) }
        }
        vm.setRunMode(twelve.id)
        assertEquals(twelve.id to "12", vm.p("model") to vm.p("steps"))
        vm.setRunMode(three.id)
        assertEquals(three.id to "3", vm.p("model") to vm.p("steps"))
    }

    // ---- one test per old id ----

    /** The 4-step model of before: nothing moves, nothing is downloaded. */
    @Test fun old4Step() {
        install(four)
        assertNull(ModelCatalog.hereInstead(ctx, "moss_image_4step"))
        assertEquals("moss_image_4step", MossModes.oneCard(rows()).first { it.name != null }.spec.id)
        assertEquals(4, four.steps)
    }

    /** ⭐ Only Fast on the phone: its flows and the 4-step ones run on it, its card says it is here. */
    @Test fun oldFast() {
        install(fast)
        assertNull(ModelCatalog.hereInstead(ctx, "moss_image_4step_fast"))
        assertEquals("moss_image_4step_fast", ModelCatalog.hereInstead(ctx, "moss_image_4step"))
        val card = MossModes.oneCard(rows()).first { it.name != null }
        assertTrue(card.installed)
        assertEquals("moss_image_4step_fast", card.spec.id)
        assertEquals("a new flow's MOSS is the one that is here", fast, ModelCatalog.installed(ctx).first { it.family == Family.MOSS })
        assertEquals(listOf("dit.gguf", ModelCatalog.MOSS_LORA), four.toFetch(ctx).map { it.name }.sorted())
    }

    /** SFT of before is 6 to 8 steps, under the same id, with its 6. */
    @Test fun oldSft() {
        install(six)
        assertNull(ModelCatalog.hereInstead(ctx, "moss_image"))
        assertEquals("moss_image", MossModes.oneCard(rows()).first { it.name != null }.spec.id)
        assertEquals(6, six.steps)
        assertNull("never 4 steps in its place", ModelCatalog.hereInstead(ctx, "moss_image_4step"))
    }

    /** ⭐ Turbo is offered to nobody new; whoever has it keeps its card, and its flows name it. */
    @Test fun oldTurbo() {
        assertTrue(turbo.hiddenHere(elite, here = false))
        assertSame(four, ModelCatalog.toDownload(turbo))
        install(turbo)
        assertFalse(turbo.hiddenHere(elite, here = true))
        assertNull(ModelCatalog.hereInstead(ctx, "moss_image_turbo"))
        assertEquals("a card of its own", listOf("MOSS-Image SFT", null, null), MossModes.oneCard(rows()).map { it.name })
        assertTrue(turbo.installed(ctx))
    }

    @Test fun oldQ8() {
        val q8 = spec(HexAnima.MOSS_Q8_ID)
        assertNull("the 8 Gen 1's own entry", MossModes.groupOf(q8.id))
        assertSame(q8, ModelCatalog.toDownload(q8))
        assertEquals(6, q8.steps)
    }

    @Test fun oldBase() {
        assertNull(MossModes.groupOf(base.id))
        assertFalse(base.hiddenHere(elite, here = false))
        assertSame(base, ModelCatalog.toDownload(base))
        assertEquals(8, base.steps)
    }

    /** ⚠ The 8 Gen 1's route runs 6 to 8 steps alone: its card is that one, and there is nothing to choose. */
    @Test fun gen1HasOneWay() {
        val c = DeviceProbe.Caps(69, 8, true, "SM8450", ramBytes = 11L shl 30)
        DeviceProbe.measuredForTest(c)
        if (six.buildFor(c) == null) return // the route is not in this build
        assertEquals(MossModes.SIX, MossModes.head(MossModes.groupOf(MossModes.SIX)!!, c))
        assertTrue(MossModes.states(MossModes.SIX, rows(c)).isEmpty())
    }

    /** ⚠ Two LoRAs of one name: an import takes the steps of the one its donor holds. */
    @Test fun anImportTakesTheStepsOfTheSpeedUpItBorrows() {
        fun import(donor: String) = File(ModelCatalog.root(ctx), "moody_$donor").apply {
            mkdirs(); File(this, CustomModels.MOSS_MARK).writeText(""); File(this, CustomModels.PARTS_FROM_FILE).writeText(donor)
        }
        install(four); install(base); install(six)
        assertEquals(listOf(4, 8, 8), listOf(MossModes.FOUR, "moss_image_base", MossModes.SIX).map { CustomModels.mossSpeedSteps(import(it)) })
    }

    // ---- the app's own speed-up beside others (GitHub #239) ----

    private val eightStepRank1 = "moss_image_sft_8step_dmd_rank1_bf16.safetensors"

    /** An imported SFT beside [donor], as the scan finds it. */
    private fun import(donor: ModelSpec, name: String = "snofsMossV1_2_SFT"): ModelSpec {
        install(donor)
        val dir = File(ModelCatalog.root(ctx), name).apply { mkdirs() }
        File(dir, CustomModels.DIT_GGUF).writeBytes(ByteArray(16))
        File(dir, CustomModels.MOSS_MARK).writeText("")
        File(dir, CustomModels.PARTS_FROM_FILE).writeText(donor.id)
        CustomModels.scan(ctx)
        return spec(name)
    }

    /** ⭐ Imported again under its name, the switch stays as it was left: the new folder had no mark, so it was on again. */
    @Test fun importedAgainTheSpeedUpStaysAsItWasLeft() {
        val name = "snofsMossV1_2_SFT"
        val dir = import(four, name).dir(ctx)
        fun again(finish: (CustomModels.Replace) -> Unit): String? {
            val swap = CustomModels.beginReplace(ctx, name)
            assertNotNull("the old one was set aside", swap.aside)
            import(four, name)
            finish(swap)
            CustomModels.scan(ctx)
            assertFalse("the old one is gone", swap.aside!!.exists())
            return spec(name).ownLora
        }
        assertEquals("on stays on", ModelCatalog.MOSS_LORA, again { it.done() })
        CustomModels.setMossSpeed(dir, false)
        assertEquals("off stays off", null, again { it.done() })
        assertEquals("and the time after", null, again { it.done() })
        CustomModels.setMossSpeed(dir, true)
        assertEquals("switched on again", ModelCatalog.MOSS_LORA, again { it.done() })
        // The app killed after the last file: the next scan finishes the import.
        CustomModels.setMossSpeed(dir, false)
        val aside = File(ModelCatalog.root(ctx), ".replaced-$name")
        assertTrue(dir.renameTo(aside))
        import(four, name)
        assertFalse(aside.exists())
        assertEquals("finished by the scan", null, spec(name).ownLora)
        // Another kind of model under the name has no such switch.
        val other = CustomModels.beginReplace(ctx, name)
        dir.mkdirs(); File(dir, "ZIMAGE").writeText("")
        other.done()
        assertFalse(File(dir, CustomModels.MOSS_NO_SPEED_MARK).exists())
    }

    /** ⚠ An old folder that cannot be dropped stays for the next scan: its mark must not undo what was chosen since. */
    @Test fun anOldFolderThatStaysDoesNotSwitchTheSpeedUpOffAgain() {
        val name = "snofsMossV1_2_SFT"
        val dir = import(four, name).dir(ctx)
        File(dir, "vae.safetensors").writeText("read by another")
        CustomModels.setMossSpeed(dir, false)
        val swap = CustomModels.beginReplace(ctx, name)
        import(four, name)
        // Another model reads a file in the old folder, and something stands where that file would go.
        val reader = File(ModelCatalog.root(ctx), "reader").apply { mkdirs() }
        SharedFiles.writeRef(reader, "vae.safetensors", File(swap.aside!!, "vae.safetensors"))
        File(reader, "vae.safetensors/inside").apply { parentFile!!.mkdirs() }.writeText("x")
        swap.done()
        CustomModels.scan(ctx)
        assertTrue("the old one is still there", swap.aside!!.isDirectory)
        assertEquals("off was carried over", null, spec(name).ownLora)
        CustomModels.setMossSpeed(dir, true)
        repeat(2) { CustomModels.scan(ctx) }
        assertTrue("and still there", swap.aside!!.isDirectory)
        assertEquals("on stays on", ModelCatalog.MOSS_LORA, spec(name).ownLora)
    }

    private fun names(s: ModelSpec, cfg: Double, vararg picked: Pair<String, Double>, folded: Boolean = false) =
        MossSpeed.sent(s, s.dir(ctx), cfg, picked.toList(), folded).map { File(it.first).name }

    /** ⭐ A speed-up picked by hand takes the place of the app's own, on an import and on a mode; a style LoRA goes beside it. */
    @Test fun aPickedSpeedUpTakesThePlaceOfTheOwnOne() {
        val mine = import(four)
        for (s in listOf(mine, four)) {
            assertEquals(s.id, listOf(eightStepRank1), names(s, 1.0, eightStepRank1 to 0.85))
            assertEquals(s.id, listOf(ModelCatalog.MOSS_LORA, "hyperrealism.safetensors"), names(s, 1.0, "hyperrealism.safetensors" to 1.0))
            assertEquals("nothing picked", listOf(ModelCatalog.MOSS_LORA), names(s, 1.0))
            assertEquals("one at 0 does nothing", ModelCatalog.MOSS_LORA, names(s, 1.0, eightStepRank1 to 0.0).first())
        }
        CustomModels.setMossSpeed(mine.dir(ctx), false)
        CustomModels.scan(ctx)
        assertEquals("switched off", emptyList<String>(), names(spec(mine.id), 1.0))
        // ⚠ The 8 Gen 1's pack has the own one inside: it went along whatever is picked.
        install(six)
        assertEquals(listOf(ModelCatalog.MOSS_SFT_LORA, eightStepRank1), names(six, 1.0, eightStepRank1 to 1.0, folded = true))
    }

    /** ⭐ Above CFG 1 an import runs without it; a mode keeps its own rule. */
    @Test fun aboveCfgOneAnImportRunsWithoutIt() {
        val mine = import(four)
        assertEquals(emptyList<String>(), names(mine, 3.0))
        assertEquals(listOf("style.safetensors"), names(mine, 1.5, "style.safetensors" to 1.0))
        assertEquals("the control", listOf(ModelCatalog.MOSS_LORA), names(mine, 1.0))
        // …and the note about its steps goes with it.
        val eight = import(six, "otherMoss")
        fun note(cfg: String) = SdSampler.MOSS.fewMossSteps(mapOf("model" to eight.id, "steps" to "4", "cfg" to cfg))
        assertEquals("the control", 8, note("1.0"))
        assertNull(note("3.0"))
        assertEquals(listOf(ModelCatalog.MOSS_LORA), names(four, 3.0))
    }

    @Test fun whatIsASpeedUpByItsName() {
        for (n in listOf(
            eightStepRank1, "moss_image_sft_4step_v2.0.safetensors", "moss_sft_4step_chk00015000_rank1.safetensors", "lora_3step.safetensors",
            "moss-sft-turbo-v1.safetensors", "MossTurboV2.safetensors", "MOSS-SFT-Distill-4step-LoRA.safetensors", "lora_dmd2.safetensors", "dmd8.safetensors",
            "lora_latest.safetensors",
            "MOSS-4StepLoRA.safetensors", "moss_8stepsV2.safetensors", "moss-distil.safetensors", "MossDistilled.safetensors",
            "moss-lightning.safetensors", "lcm-moss.safetensors", "Moss 8 Steps.safetensors",
        )) assertTrue(n, MossSpeed.isSpeedUp(n))
        for (n in listOf(
            "style_v2_step_1200.safetensors", "style_v2-step-600.safetensors", "mystyle_epoch_4-step_1200.safetensors",
            "lora_latest_style.safetensors", "my_lora_latest.safetensors",
            "hyperrealism.safetensors", "fast_food.safetensors", "turbocharged_cars.safetensors", "style_v4_steps1200.safetensors",
            "style-000010-steps.safetensors", "style_1200steps.safetensors", "8stepped_hair.safetensors", "detail.safetensors",
        )) assertFalse(n, MossSpeed.isSpeedUp(n))
    }

    /** ⭐ The log names the own one with ITS steps, and only where it went along. */
    @Test fun theLogNamesTheOwnOneWhenItWentAlong() {
        val mine = import(four)
        fun told(s: ModelSpec, cfg: Double, vararg p: Pair<String, Double>) = MossSpeed.told(s, s.dir(ctx), cfg, p.toList(), false)
        assertEquals("the app's speed-up LoRA, 4 steps", told(mine, 1.0))
        assertEquals("the app's speed-up LoRA, 4 steps", told(mine, 1.0, "style.safetensors" to 1.0))
        assertNull(told(mine, 1.0, eightStepRank1 to 0.85))
        assertNull(told(mine, 3.0))
        install(six); install(fast)
        assertEquals("the app's speed-up LoRA, 8 steps", told(six, 1.0))
        assertNull("merged into its file, no LoRA", told(fast, 1.0))
    }

    /** ⭐ …and the request itself, as the engine gets it. */
    @Test fun theRequestCarriesOneSpeedUp() {
        org.junit.Assume.assumeTrue("the app talks to its own launch over a socket here", BackendProcess.socketName == null)
        val server = runCatching { java.net.ServerSocket(Backend.PORT, 8, java.net.InetAddress.getLoopbackAddress()) }.getOrNull()
        org.junit.Assume.assumeTrue("something already listens on the backend's port", server != null)
        val bodies = java.util.concurrent.LinkedBlockingQueue<String>()
        val t = Thread {
            while (!server!!.isClosed) runCatching {
                server.accept().use { c ->
                    val read = c.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(read.read().also { if (it < 0) throw java.io.EOFException() }.toChar())
                    val length = Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    val body = ByteArray(length)
                    java.io.DataInputStream(read).readFully(body)
                    if ("/generate" in head.lines().first()) bodies += String(body)
                    c.getOutputStream().apply {
                        write("HTTP/1.1 400 Bad Request\r\nContent-Length: 2\r\nConnection: close\r\n\r\nno".toByteArray())
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val mine = import(four)
        val launched = BackendProcess::class.java.getDeclaredField("launchedKey").apply { isAccessible = true }
        val before = launched.get(BackendProcess)
        fun asked(cfg: Double, vararg picked: Pair<String, Double>): List<String> {
            bodies.clear()
            kotlinx.coroutines.runBlocking { Ops.generate("a fox", "", 8, cfg, 1, 512, 512, loras = picked.toList()) }
            val sent = org.json.JSONObject(bodies.poll(10, java.util.concurrent.TimeUnit.SECONDS)!!).optJSONArray("loras")
            return (0 until (sent?.length() ?: 0)).map { File(sent!!.getJSONObject(it).getString("path")).name }
        }
        try {
            BackendProcess.launchedForTest(ctx, mine.id, null)
            launched.set(BackendProcess, SdSampler.MOSS.contextKey(Node("s", SdSampler.MOSS.name, params = mapOf("model" to mine.id, "width" to "512", "height" to "512"))))
            assertEquals("the control", listOf(ModelCatalog.MOSS_LORA), asked(1.0))
            assertEquals(listOf(eightStepRank1), asked(1.0, "/x/$eightStepRank1" to 0.85))
            assertEquals(emptyList<String>(), asked(3.0))
        } finally {
            launched.set(BackendProcess, before)
            BackendProcess.launchedForTest(null, null, null)
            server!!.close()
            t.join(5_000)
        }
    }

    // ---- delete ----

    @Test fun deleteTakesEveryModeAndLeavesBaseWhole() {
        install(four); install(six); install(fast); install(base)
        for (m in MossModes.all(four)) if (m.ownDir(ctx).isDirectory) ModelInstaller.delete(ctx, m)
        for (m in listOf(four, six, fast)) assertFalse(m.id, m.ownDir(ctx).exists())
        assertTrue("the encoder went to it", base.installed(ctx))
    }

    // ---- the change ----

    private fun vm(params: Map<String, String>) = HarnessViewModel(ctx).also { vm ->
        vm.editCanvas { CanvasState(Workflow(Graph(listOf(Node("s", SdSampler.MOSS.name, params = mapOf("width" to "512", "height" to "512") + params))), emptyMap())) }
    }
    private fun HarnessViewModel.p(k: String) = canvas.workflow.graph.byId.getValue("s").params[k]

    @Test fun theNumbersComeWithTheMode() {
        val vm = vm(mapOf("model" to MossModes.FOUR, "steps" to "4", "cfg" to "1.0"))
        vm.setRunMode(MossModes.SIX)
        assertEquals(MossModes.SIX to "6", vm.p("model") to vm.p("steps"))
    }

    /** ⭐ Always the new model's numbers, also over the person's own and an armed sweep; nothing is asked. */
    @Test fun numbersSetByHandGiveWay() {
        val sweep = BatchParams.keyFor("steps")
        val vm = vm(mapOf("model" to MossModes.SIX, "steps" to "8", "cfg" to "1.5", sweep to "6,7,8"))
        vm.setRunMode(MossModes.FOUR)
        assertEquals(listOf(MossModes.FOUR, "4", "1.0", null), listOf(vm.p("model"), vm.p("steps"), vm.p("cfg"), vm.p(sweep)))
        vm.setRunMode(MossModes.FULL)
        assertEquals(listOf(MossModes.FULL, "50", "3.0"), listOf(vm.p("model"), vm.p("steps"), vm.p("cfg")))
    }

    /** 4 steps and Fast start at the same numbers: a person's own stay, unasked. */
    @Test fun toFastNothingIsTouched() {
        val vm = vm(mapOf("model" to MossModes.FOUR, "steps" to "5"))
        vm.setRunMode(MossModes.FAST)
        assertEquals(MossModes.FAST to "5", vm.p("model") to vm.p("steps"))
    }

    @Test fun runOnGoesWithTheModel() {
        val vm = vm(mapOf("model" to MossModes.FOUR))
        vm.setRunOn(four, RunOn.NPU)
        assertEquals(RunOn.NPU, DitRoute.choice(MossModes.SIX))
        DitRoute.set(ctx, MossModes.SIX, RunOn.AUTO)
        vm.setRunMode(MossModes.SIX)
        assertEquals("a pick from before the modes", RunOn.NPU, DitRoute.choice(MossModes.SIX))
    }

    /** ⭐ Delete takes every mode, so what brings them back is all of them, not the one the card stands for. */
    @Test
    fun theDeleteWindowNamesEveryModesDownload() {
        val spec = ModelCatalog.byId(MossModes.FOUR)!!
        val row = com.abrah.nightmare.ui.ModelRow(spec = spec, build = spec.best, installed = true, selected = false, onDisk = spec.best!!.bytes + 3_217_359_072L)
        assertEquals(row.onDisk, com.abrah.nightmare.ui.backBytes(row, spec))
        assertEquals("one mode alone", spec.best!!.bytes, com.abrah.nightmare.ui.backBytes(row.copy(onDisk = spec.best!!.bytes - 5), spec))
        val other = ModelCatalog.byId("qwen_image_2_1_turbo")!!
        assertEquals("any other model as before", other.best!!.bytes, com.abrah.nightmare.ui.backBytes(row.copy(spec = other, build = other.best, onDisk = 99L shl 30), other))
    }
}
