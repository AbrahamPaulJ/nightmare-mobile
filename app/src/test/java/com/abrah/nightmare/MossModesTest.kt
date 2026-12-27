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
        for (id in listOf(MossModes.FOUR, MossModes.SIX, MossModes.FAST)) DitRoute.set(ctx, id, RunOn.AUTO)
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

    @Test fun fullIsOffInOnePlace() {
        assertFalse(MossModes.OFFERS_FULL)
        assertNull(ModelCatalog.byId(MossModes.FULL))
        assertTrue(MossModes.states(MossModes.FOUR, rows()).none { it.kind == MossModes.Kind.FULL })
    }

    // ---- the window ----

    @Test fun theWindowsRows() {
        install(four)
        fun kinds(c: DeviceProbe.Caps) = MossModes.states(MossModes.FOUR, rows(c)).map { it.kind to (it.fetch > 0) }
        assertEquals(listOf(MossModes.Kind.FOUR to false, MossModes.Kind.SIX to true, MossModes.Kind.FAST to true), kinds(elite))
        assertEquals("the lora alone", six.active.first { it.name == six.ownLora }.bytes, MossModes.states(MossModes.FOUR, rows()).first { it.kind == MossModes.Kind.SIX }.fetch)
        DeviceProbe.measuredForTest(gen3)
        assertEquals("Fast is for the 8 Elite", listOf(MossModes.Kind.FOUR to false, MossModes.Kind.SIX to true), kinds(gen3))
        assertTrue(MossModes.states("moss_image_base", rows(gen3)).isEmpty())
        assertTrue(MossModes.states("z_image_turbo", rows(gen3)).isEmpty())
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
        vm.setRunMode(MossModes.SIX, "6 to 8 steps")
        assertNull("nothing set by hand, nothing asked", vm.modeAsk)
        assertEquals(MossModes.SIX to "6", vm.p("model") to vm.p("steps"))
        assertEquals(6, vm.runSteps)
        assertEquals(MossModes.SIX to com.abrah.nightmare.ui.ModeChange(4 to 6, 1.0 to 1.0), vm.modeChange)
    }

    @Test fun numbersSetByHandAreAskedAbout() {
        val vm = vm(mapOf("model" to MossModes.SIX, "steps" to "8"))
        vm.setRunMode(MossModes.FOUR, "4 steps")
        assertNotNull(vm.modeAsk)
        assertEquals("not before the answer", MossModes.SIX, vm.p("model"))
        vm.answerMode(null)
        assertEquals(MossModes.SIX to "8", vm.p("model") to vm.p("steps"))
        vm.setRunMode(MossModes.FOUR, "4 steps"); vm.answerMode(false)
        assertEquals(MossModes.FOUR to "8", vm.p("model") to vm.p("steps"))
        assertNull(vm.modeChange)
        vm.setRunMode(MossModes.SIX, "6 to 8 steps"); vm.answerMode(true)
        assertEquals(MossModes.SIX to "6", vm.p("model") to vm.p("steps"))
    }

    /** 4 steps and Fast start at the same numbers: a person's own stay, unasked. */
    @Test fun toFastNothingIsTouched() {
        val vm = vm(mapOf("model" to MossModes.FOUR, "steps" to "5"))
        vm.setRunMode(MossModes.FAST, "4 steps, Fast")
        assertNull(vm.modeAsk)
        assertEquals(MossModes.FAST to "5", vm.p("model") to vm.p("steps"))
    }

    @Test fun runOnGoesWithTheModel() {
        val vm = vm(mapOf("model" to MossModes.FOUR))
        vm.setRunOn(four, RunOn.NPU)
        assertEquals(RunOn.NPU, DitRoute.choice(MossModes.SIX))
        DitRoute.set(ctx, MossModes.SIX, RunOn.AUTO)
        vm.setRunMode(MossModes.SIX, "6 to 8 steps")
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
