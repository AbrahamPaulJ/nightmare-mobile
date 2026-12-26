package com.abrah.nightmare

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.api.RunRequest
import com.abrah.nightmare.api.applyOverrides
import com.abrah.nightmare.canvas.layout
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.SNAPREF
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.canvas.snapRefWorkflow
import com.abrah.nightmare.canvas.toJson
import com.abrah.nightmare.canvas.toSharedJson
import com.abrah.nightmare.canvas.workflowFromJson
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ Nobody reaches MOSS-Image's character ([MossSnapRef]) while the bundled engine cannot draw it (`dit/280`): not in Models, on the
 * node, in Flows, over the Local API, by a flow file, or in a sentence. ⚠ Goes with [MossSnapRef.OPEN], in the commit that brings that engine.
 */
@RunWith(RobolectricTestRunner::class)
class MossCharacterShutTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
    private val before = SelectedModel.id
    private val models = ModelCatalog.builtIn.filter { it.family == Family.MOSS }

    @Before
    fun anEliteWithMossSelected() {
        DeviceProbe.measuredForTest(elite)
        SelectedModel.set(app, "moss_image_4step")
    }

    @After
    fun back() {
        MossSnapRef.dir(app).deleteRecursively()
        SelectedModel.set(app, before)
        DeviceProbe.measuredForTest(null)
    }

    /** What a later version may save: a MOSS node with a character's picture, its strength and its crop. */
    private fun later() = Workflow(
        Graph(
            listOf(
                Node("prompt", "core.prompt", params = mapOf("prompt" to "a park", "negative" to "")),
                Node("image", "core.image", params = mapOf("uri" to "")),
                Node(
                    "character", SdSampler.MOSS.name,
                    params = mapOf("model" to "moss_image_4step", "width" to "512", "height" to "768", "ref_strength" to "1.3", "ref_x" to "0.1", "ref_w" to "0.5"),
                    inputs = sources("prompt" to "prompt", "reference" to "image"),
                ),
                Node("output", "core.output", inputs = sources("media" to "character")),
            ),
        ),
        emptyMap(),
    )

    @Test
    fun theNodeHasNoPortAndNoSettingForIt() {
        assertFalse(SnapRef.takes(Family.MOSS, inpaint = false))
        for (s in listOf(SdSampler.MOSS, SdSampler.MOSS_INPAINT)) {
            assertTrue(s.name, s.inputs.none { it.name.startsWith("reference") })
            assertTrue(s.name, s.widgets.none { it.name == SnapRef.STRENGTH || it.name == SnapRef.TAKES })
        }
        assertTrue("Anima keeps its own", SdSampler.ANIMA_DIT.inputs.any { it.name == "reference" })
    }

    /** ⚠ Also with the file on the phone, as a test build may have left it. */
    @Test
    fun modelsHasNoCardAndNothingDownloadsIt() {
        val vm = HarnessViewModel(app)
        vm.refreshSnapRef()
        assertNull(vm.mossSnapRefRow)
        assertTrue("Anima's card is there", vm.snapRefRow != null)
        MossSnapRef.dir(app).mkdirs()
        sparseFile(MossSnapRef.file(app), MossSnapRef.FILE_BYTES)
        File(MossSnapRef.dir(app), ".rev").writeText("${MossSnapRef.REVISION}")
        vm.refreshSnapRef()
        assertTrue(MossSnapRef.installed)
        assertNull(vm.mossSnapRefRow)
        assertThrows(IllegalStateException::class.java) { MossSnapRef.install(app, {}) }
    }

    @Test
    fun noFlowOpensOnIt() {
        val r = RECIPES.single { it.id == SNAPREF }
        assertTrue(models.isNotEmpty())
        for (caps in listOf(elite, elite.copy(arch = 81, soc = "SM8850"), DeviceProbe.Caps(arch = 68, vtcmMb = 0, measured = false, soc = "SM9999"))) {
            DeviceProbe.measuredForTest(caps)
            for (m in models) assertFalse("${m.id} on ${caps.soc}", r.runsOn(m))
            for (f in RECIPES) for (n in f.build().graph.nodes) if (n.type == SdSampler.MOSS.name) assertNull("${f.id} on ${caps.soc}", n.inputs["reference"])
        }
        DeviceProbe.measuredForTest(elite)
        assertEquals(SdSampler.ANIMA_DIT.name, snapRefWorkflow().graph.byId.getValue("character").type)
    }

    @Test
    fun theLocalApiNeitherNamesNorTakesIt() {
        val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) = Unit }), "test")
        val flows = core.flows().getJSONArray("recipes")
        val flow = (0 until flows.length()).map { flows.getJSONObject(it) }.single { it.getString("id") == SNAPREF }
        assertEquals("[\"ANIMA_DIT\"]", flow.getJSONArray("families").toString())
        assertFalse("MOSS" in flow.getString("about"))
        // The character flow pointed at MOSS is a plain render: the picture's wire goes.
        val req = RunRequest.parse("""{"flow":"$SNAPREF"}""")
        for (m in models) {
            val n = applyOverrides(snapRefWorkflow().graph, NODE_TYPES, req, m) { _, _ -> "/x" }.byId.getValue("character")
            assertEquals(SdSampler.MOSS.name, n.type)
            assertNull(m.id, n.inputs["reference"])
        }
    }

    /** ⭐ A flow a later version saved or shared opens, keeps what it holds, and starts no adapter. */
    @Test
    fun aFlowThatNamesItOpensAndRunsNoAdapter() {
        for (text in listOf(later().toJson(NODE_TYPES), later().toSharedJson(NODE_TYPES))) {
            val back = workflowFromJson(text).workflow
            val n = back.graph.byId.getValue("character")
            assertEquals("1.3", n.params["ref_strength"])
            assertEquals(4, layout(back, NODE_TYPES).size)
            val key = SdSampler.MOSS.contextKey(n)!!
            assertEquals(0, key.snapRef)
            assertNull(key.snapRefStrength)
            assertFalse(SnapRef.wired(Family.MOSS, false, n) || SnapRef.asks(Family.MOSS, false, n, elite, installed = false))
        }
    }

    /** ⭐ What a stranger reads. The character's own card and its texts stay in the app unseen ([modelsHasNoCardAndNothingDownloadsIt]). */
    @Test
    fun noSentencePromisesIt() {
        val about = Regex("""name="(flow_snapref_about|cutout_about)">([^<]*)<""")
        val files = File("src/main/res").listFiles().orEmpty().map { File(it, "strings.xml") }.filter { it.isFile && about.containsMatchIn(it.readText()) }
        assertEquals("five languages", 5, files.size)
        for (f in files) for (m in about.findAll(f.readText())) assertFalse("${f.path}: ${m.value}", "MOSS" in m.value)
        val promise = Regex("""(?i)snapref[- ](v4|moss)|(snapref|character (from|reference))[^.|;]{0,60}\bmoss|\bmoss[^.|;]{0,60}(snapref|character (from|reference))""")
        val pages = File("../guide/pages").walk().filter { it.extension == "md" }.toList() + File("../README.md") + File("../NOTICE")
        assertTrue("the guide was found", pages.size > 10)
        for (p in pages) promise.find(p.readText())?.let { throw AssertionError("${p.path}: ${it.value}") }
    }
}
