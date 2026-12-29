package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Refusal
import com.abrah.nightmare.canvas.opensWith
import com.abrah.nightmare.ui.GEN2_LABEL
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.cardLine
import com.abrah.nightmare.ui.flowChipLabel
import com.abrah.nightmare.ui.modelChipLabel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Krea 2 Turbo and Fibo 2.0 Edit Turbo on the 8 Gen 2 ([Build.gen2Too]): that chip alone, experimental, Fibo's edit up to 1024x1024. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class Gen2KreaFiboTest {
    private val krea = ModelCatalog.byId("krea2_turbo")!!
    private val fibo = ModelCatalog.byId("fibo2_edit_turbo")!!
    private val klein = ModelCatalog.byId("flux2_klein_4b")!!
    private val edit = RECIPES.first { it.id == "flux_edit" }

    private fun caps(soc: String, arch: Int = 73, vtcm: Int = 8, gb: Long = 11) =
        DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = gb shl 30)
    private val gen2 = caps("SM8550")
    private val otherV73 = listOf(caps("SM7675"), caps("SM8635", vtcm = 4), caps("SM8735"), caps("SM7750", vtcm = 4), caps("SM7635"), caps("SM9999"))

    @get:org.junit.Rule
    val tmp = org.junit.rules.TemporaryFolder()

    @After
    fun reset() {
        DeviceProbe.measuredForTest(null)
        DeviceProbe::class.java.getDeclaredField("hmxBad").apply { isAccessible = true }.setBoolean(DeviceProbe, false)
    }

    @Test
    fun theTwoOpenOnThe8Gen2AndOnNoOtherChipOfItsGeneration() {
        for (m in listOf(krea, fibo)) {
            for (soc in listOf("SM8550", "SM8550P", "QCS8550", "QCM8550")) {
                val c = caps(soc)
                assertNotNull("${m.id} on $soc", m.buildFor(c))
                assertTrue(m.v73ExperimentalOn(c))
                assertEquals(Refusal(R.string.moss_experimental, listOf("8 Gen 2")), cardLine(ModelRow(m, m.buildFor(c), false, false), c))
                assertEquals(GEN2_LABEL, modelChipLabel(m, c))
                assertFalse("16-bit there", DitRoute.int8(m, c, RunOn.AUTO))
            }
            for (c in otherV73) {
                assertNull("${m.id} on ${c.soc}", m.buildFor(c))
                assertFalse(m.v73ExperimentalOn(c))
            }
            assertEquals(Refusal(R.string.not_on_chip, listOf("7+ Gen 3")), cardLine(ModelRow(m, null, false, false), otherV73[0]))
            assertNull("8 GB", m.buildFor(caps("SM8550", gb = 7)))
            assertTrue("8 GB is told the RAM", m.ramNeeded(caps("SM8550", gb = 7)) > 0)
            val gen3 = caps("SM8650", 75)
            assertNotNull(m.buildFor(gen3))
            assertFalse(m.v73ExperimentalOn(gen3))
        }
        for (id in listOf("fibo2_dev", ModelCatalog.RMBG3, "qwen_image_2_1", "flux3_klein")) assertNull(id, ModelCatalog.byId(id)!!.buildFor(gen2))
        DeviceProbe::class.java.getDeclaredField("hmxBad").apply { isAccessible = true }.setBoolean(DeviceProbe, true)
        assertNull("its fp16 unit failed", krea.buildFor(gen2))
    }

    /** ⭐ A bin in the chip's name is still that chip; a longer number is not. */
    @Test
    fun anSm8550WithItsBinInTheNameIsAnSm8550() {
        for (s in listOf("SM8550-AC", "SM8550AC", "SM8550_AC", "SM8550 AC")) assertEquals(s, "SM8550", DeviceProbe.tabledSoc(s))
        for (s in listOf("SM8550", "SM8550P", "QCS8550", "SM85501", "SM8650", "SM8650-AC", "")) assertEquals(s, DeviceProbe.tabledSoc(s))
    }

    /** ⭐ One limit alone: the built-in Fibo's edit. An import, a picture from a prompt and Krea keep every size, as Qwen Turbo and MOSS there. */
    @Test
    fun onlyFibosEditStopsAt1024x1024() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        assertEquals(1024 * 1024, ModelCatalog.gen2EditMaxPixels(fibo.id, gen2))
        for (id in listOf(krea.id, "my_fibo_import", "qwen_image_2_1_turbo")) assertNull(id, ModelCatalog.gen2EditMaxPixels(id, gen2))
        for (c in otherV73 + caps("SM8650", 75) + caps("SM8750", 79)) assertNull(c.soc, ModelCatalog.gen2EditMaxPixels(fibo.id, c))
        DeviceProbe.measuredForTest(gen2)
        for (m in listOf(krea, fibo)) {
            assertTrue(m.serves(ctx, Res(2048, 2048)))
            assertEquals(Res(1024, 1024), m.bornAt)
            assertEquals(Res(1536, 1536), ModelCatalog.keptSize(m, 1536, 1536))
        }
    }

    /** ⚠ At Run: a photo at 960x1280 is refused before anything starts; the same size from a prompt alone is not. */
    @Test
    fun aBiggerEditIsRefusedAtRunAndABiggerPictureIsNot() {
        DeviceProbe.measuredForTest(gen2)
        val said = "8 Gen 2"
        assertTrue(ran(SdSampler.FIBO2.name, fibo.id, "image", 960, 1280)!!.contains(said))
        assertTrue("a reference alone is an edit", ran(SdSampler.FIBO2.name, fibo.id, "reference", 960, 1280)!!.contains(said))
        assertTrue("inpaint too", ran(SdSampler.FIBO2_INPAINT.name, fibo.id, "image", 960, 1280)!!.contains(said))
        assertNull("in any shape", ran(SdSampler.FIBO2.name, fibo.id, "image", 768, 1344))
        assertNull("no picture", ran(SdSampler.FIBO2.name, fibo.id, null, 960, 1280))
        assertNull("an import keeps what it could do", ran(SdSampler.FIBO2.name, "my_fibo_import", "image", 960, 1280))
        assertNull("Krea", ran(SdSampler.KREA2.name, krea.id, "image", 960, 1280))
        DeviceProbe.measuredForTest(caps("SM8650", 75))
        assertNull("the 8 Gen 3", ran(SdSampler.FIBO2.name, fibo.id, "image", 960, 1280))
    }

    /** What Run says of [type] with a photo in [port], or null when the picture was made. */
    private fun ran(type: String, model: String, port: String?, w: Int, h: Int): String? = kotlinx.coroutines.runBlocking {
        val photo = tmp.newFile().apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }
        val host = WholeRenderHost()
        val r = Executor(host, android = ApplicationProvider.getApplicationContext(), types = NODE_TYPES + SdSampler.HELD.associateBy { it.name }).run(Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "make it winter", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to photo.absolutePath)),
            Node(
                "s", type, mapOf("model" to model, "width" to "$w", "height" to "$h", "steps" to "4", "seed" to "1", MaskNode.OPS to "s0.3:0.5,0.5~0,0.02"),
                mapOf("prompt" to Source("prompt")) + (port?.let { mapOf(it to Source("photo")) } ?: emptyMap()),
            ),
        )))
        assertEquals("made or refused, never both", if (r.error == null) 1 else 0, host.renders)
        r.error?.toString()
    }

    /** ⭐ The same launch the phone test had: 2.0 GiB, weights from disk. */
    @Test
    fun theyLaunchAtTheBudgetTheyWereMeasuredAt() {
        val dev = DitMemoryPlan.Device(73, true, 11L shl 30, 5L shl 30)
        for (m in listOf(krea, fibo)) {
            val req = DitMemoryPlan.Request(m, m.family, 1024, 1024)
            assertEquals(m.id, "2.0", DitMemoryPlan.plan(req, dev, null).budget)
            assertEquals(m.id, 1.75, DitMemoryPlan.plan(req, dev, "1.75").budget!!.toDouble(), 0.0)
        }
    }

    /** ⭐ Image edit there is Fibo's: its own Use offers it, Klein's does not, and the flow opens on Fibo whatever is selected. */
    @Test
    fun imageEditOpensThereForFiboAlone() {
        DeviceProbe.measuredForTest(gen2)
        assertTrue(edit.runsOnDevice(gen2))
        assertEquals(GEN2_LABEL, flowChipLabel(edit, gen2))
        assertTrue(edit.opensWith(fibo, gen2))
        assertFalse(edit.opensWith(klein, gen2))
        assertFalse("Krea does not edit", edit.opensWith(krea, gen2))
        assertTrue("control: Klein on an 8 Gen 3", edit.opensWith(klein, caps("SM8650", 75)))
        val node = edit.build().graph.nodes.single { it.id == "edit" }
        assertEquals(SdSampler.FIBO2.name, node.type)
        assertEquals(fibo.id, node.params["model"])
        assertEquals("1024", node.params["width"])
        assertEquals("Klein is not said to edit there", R.string.rec_what_quick, Recommended.whatOf(Recommended.Pick(Recommended.Role.EDIT, klein), gen2))
        for (c in otherV73 + caps("SM8550", gb = 7)) assertFalse(c.soc, edit.runsOnDevice(c))
        for (id in listOf("txt2img", "img2img")) assertTrue(id, RECIPES.first { it.id == id }.opensWith(krea, gen2))
    }
}
