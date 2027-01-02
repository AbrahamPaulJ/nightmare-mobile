package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ TG-109: an imported MOSS fine-tune on the 8 Gen 1's NPU: which files take the route, what its copy is made of, and when that copy is idle. */
@RunWith(RobolectricTestRunner::class)
class MossImportGen1Test {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val root = ModelCatalog.root(ctx)
    private val sft = ModelCatalog.byId(HexAnima.MOSS_ID)!!
    private val gen1 = DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450")
    private val elite = gen1.copy(arch = 79, soc = "SM8750")

    @Before
    @After
    fun clean() {
        root.deleteRecursively()
        HexAnima.dir(ctx).deleteRecursively()
        Prefs.hexAnimaForce = false
        Prefs.v69Npu = true
        DitRoute.setForTest(emptyMap())
    }

    private fun t(type: String, vararg shape: Long) = type to shape.toList()

    /** A MOSS transformer's tensors as an import has them: q, k and v joined. */
    private fun moss(type: String = "Q8_0", joined: Boolean = true, prefix: String = "", blocks: Int = 42): MutableMap<String, Pair<String, List<Long>>> =
        linkedMapOf("${prefix}text_embedder.weight" to t("BF16", 3072, 2560), "${prefix}shared_block_modulation.bias" to t("F32", 18432)).apply {
            for (i in 0 until blocks) {
                val p = "${prefix}layers.$i.proj"
                if (joined) put("$p.qkv.weight", t(type, 9216, 3072)) else for (x in listOf("q", "k", "v")) put("$p.$x.weight", t(type, 3072, 3072))
                put("$p.o.weight", t(type, 3072, 3072))
                put("$p.ffn_up_gate.weight", t(type, 16384, 3072))
                put("$p.ffn_down.weight", t(type, 3072, 8192))
            }
        }

    private fun json(m: Map<String, Pair<String, List<Long>>>) = JSONObject().apply {
        put("__metadata__", JSONObject())
        for ((n, v) in m) put(n, JSONObject().put("dtype", v.first).put("shape", JSONArray(v.second)))
    }

    private fun gguf(m: Map<String, Pair<String, List<Long>>>): ByteArray {
        val ids = mapOf("F32" to 0, "F16" to 1, "Q4_0" to 2, "Q8_0" to 8, "BF16" to 30)
        val out = ByteArrayOutputStream()
        fun le(n: Int, put: ByteBuffer.() -> Unit) = out.write(ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(put).array())
        out.write("GGUF".toByteArray()); le(4) { putInt(3) }; le(8) { putLong(m.size.toLong()) }; le(8) { putLong(0) }
        for ((n, v) in m) {
            le(8) { putLong(n.length.toLong()) }; out.write(n.toByteArray()); le(4) { putInt(v.second.size) }
            for (d in v.second.reversed()) le(8) { putLong(d) }
            le(4) { putInt(ids.getValue(v.first)) }; le(8) { putLong(0) }
        }
        return out.toByteArray()
    }

    private fun import(name: String, bytes: ByteArray = gguf(moss()), donor: String = sft.id): File = File(root, name).apply {
        mkdirs()
        File(this, "dit.gguf").writeBytes(bytes)
        File(this, CustomModels.MOSS_MARK).writeText("")
        File(this, CustomModels.PARTS_FROM_FILE).writeText(donor)
    }

    private fun lender(id: String = sft.id) = File(root, id).apply {
        mkdirs()
        for (f in ModelCatalog.byId(id)!!.files) sparseFile(File(this, f.name), f.bytes)
    }

    private fun specOf(dir: File): ModelSpec = CustomModels.scan(ctx).first { it.id == dir.name }

    @Test
    fun theFilesTheConverterReads() {
        for (type in listOf("Q8_0", "Q4_0")) for (joined in listOf(true, false)) for (prefix in listOf("", "model.diffusion_model."))
            assertTrue("$type $joined $prefix", DitWeights.mossConverts(json(moss(type, joined, prefix))))
        for (type in listOf("BF16", "F8_E4M3", "Q4_K", "Q4_1")) assertFalse(type, DitWeights.mossConverts(json(moss(type))))
        assertFalse("no gates to tell its scale by", DitWeights.mossConverts(json(moss().apply { remove("shared_block_modulation.bias") })))
        assertFalse("a block short", DitWeights.mossConverts(json(moss(blocks = 41))))
        assertFalse("a block more", DitWeights.mossConverts(json(moss(blocks = 43))))
        assertFalse("another width", DitWeights.mossConverts(json(moss().apply { put("layers.7.proj.o.weight", t("Q8_0", 3072, 4096)) })))
        assertFalse("a type it has no reader for", DitWeights.mossConverts(json(moss().apply { put("final_layer.weight", t("Q6_K", 64, 3072)) })))
        assertFalse(DitWeights.mossConverts(JSONObject()))
        assertFalse(DitWeights.mossConverts(File("no-such-file")))
    }

    /** ⭐ GitHub #267: Dirty MOSS v3 as it is published, 378 BF16 tensors under a prefix, q, k and v joined, no metadata: what the import writes takes the route. */
    @Test
    fun aPublishedBf16FineTuneIsConvertedToWhatTheRouteReads() {
        val p = "model.diffusion_model."
        val m = linkedMapOf<String, List<Long>>()
        for (i in 0 until 42) {
            val b = "${p}layers.$i."
            m["${b}proj.qkv.weight"] = listOf(9216, 3072); m["${b}proj.o.weight"] = listOf(3072, 3072)
            m["${b}proj.ffn_up_gate.weight"] = listOf(16384, 3072); m["${b}proj.ffn_down.weight"] = listOf(3072, 8192)
            for (n in listOf("q_norm", "k_norm")) m["$b$n.weight"] = listOf(128)
            for (n in listOf("norm1", "norm2")) m["$b$n.weight"] = listOf(3072)
        }
        for (i in 0 until 2) {
            val b = "${p}text_embedder.blocks.$i."
            for ((n, out, into) in listOf(Triple("qkv", 9216L, 3072L), Triple("proj", 3072L, 3072L), Triple("ffn_up", 8192L, 3072L), Triple("ffn_gate", 8192L, 3072L), Triple("ffn_down", 3072L, 8192L))) {
                m["$b$n.weight"] = listOf(out, into); m["$b$n.bias"] = listOf(out)
            }
            for (n in listOf("q_norm", "k_norm")) m["$b$n.weight"] = listOf(128)
            for (n in listOf("norm1", "norm2")) m["$b$n.weight"] = listOf(3072)
        }
        for ((n, out, into) in listOf(
            Triple("text_embedder.proj", 3072L, 4096L), Triple("video_embedder", 3072L, 128L), Triple("time_embedding.0", 3072L, 256L), Triple("time_embedding.2", 3072L, 3072L),
            Triple("shared_block_modulation", 18432L, 3072L), Triple("video_head_modulation", 6144L, 3072L),
        )) { m["$p$n.weight"] = listOf(out, into); m["$p$n.bias"] = listOf(out) }
        m["${p}final_linear_video.weight"] = listOf(128, 3072); m["${p}final_norm_video.weight"] = listOf(3072)
        assertEquals(378, m.size)
        var at = 0L
        val head = JSONObject().apply {
            for ((n, s) in m) { val e = at + 2 * s.fold(1L) { a, b -> a * b }; put(n, JSONObject().put("dtype", "BF16").put("shape", JSONArray(s)).put("data_offsets", JSONArray(listOf(at, e)))); at = e }
        }.toString().toByteArray()
        assertTrue("as long as the published file but for its header: $at", 10_164_663_992L - at in 0L..100_000L)
        assertTrue("a 16-bit file is converted as it is imported", MossGguf.converts(String(head)))
        val src = File(ctx.cacheDir, "dirty.safetensors").apply { parentFile!!.mkdirs(); writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(head.size.toLong()).array() + head) }
        val (plan, _) = SafetensorsGguf.plan(src, MossGguf.rule)
        val type = mapOf(SafetensorsGguf.F32 to "F32", SafetensorsGguf.Q8_0 to "Q8_0")
        val written = plan.associate { it.name to (type.getValue(it.type) to it.outShape.toList()) }
        assertEquals(378, written.size)
        assertTrue(DitWeights.mossConverts(json(written)))
    }

    /** ⭐ GitHub #267: the runner takes one LoRA beside the speed-up; the rest and the speed-up's own file are named, never dropped in silence. */
    @Test
    fun theRunnersOneLora() {
        val own = ModelCatalog.MOSS_SFT_LORA
        fun of(vararg l: Pair<String, Double>) = HexMossKnobs.loras(l.toList(), own)
        assertEquals(HexMossKnobs.Loras(emptyList(), emptyList(), emptyList()), of())
        assertEquals(HexMossKnobs.Loras(listOf("/l/style.safetensors" to 0.8), emptyList(), emptyList()), of("/l/style.safetensors" to 0.8))
        assertEquals(HexMossKnobs.Loras(listOf("/l/a.safetensors" to 1.0), listOf(own), listOf("b.safetensors")), of("/l/$own" to 0.5, "/l/a.safetensors" to 1.0, "/l/b.safetensors" to 1.0))
        assertEquals("one at 0 does not take the place", HexMossKnobs.Loras(listOf("/l/b.safetensors" to 1.0), emptyList(), emptyList()), of("/l/a.safetensors" to 0.0, "/l/b.safetensors" to 1.0))
    }

    /** What a picture's records say is what the runner added. */
    @Test
    fun theRecordsNameTheLoraThatWasUsed() {
        val own = ModelCatalog.MOSS_SFT_LORA
        fun told(l: String, runner: Boolean = true) = HexMossKnobs.told(mapOf(SdSampler.LORAS to l, "steps" to "8"), runner)[SdSampler.LORAS]
        assertEquals("a.safetensors@0.8", told("a.safetensors@0.8"))
        assertEquals("a.safetensors@0.8", told("$own, a.safetensors@0.8, b.safetensors"))
        assertEquals("our engine adds them all", "a.safetensors, b.safetensors", told("a.safetensors, b.safetensors", runner = false))
        assertEquals("no LoRA, no line", mapOf("steps" to "8"), HexMossKnobs.told(mapOf("steps" to "8"), true))
    }

    /** One import that failed while drawing leaves the NPU alone: its own Run on changes, the switch and the built-in model do not. */
    @Test
    fun anImportThatFailedLeavesTheRouteByItself() {
        lender()
        val spec = specOf(import("dirty_moss_v3"))
        val dir = File(root, "dirty_moss_v3")
        val pack = File(dir, HexAnima.MOSS_PACK).apply { mkdirs() }
        File(pack, "mossconv.ok").writeText("")
        File(pack, ".made-from").writeText(HexAnima.mossMark(dir)!!)
        assertEquals(emptyList<File>(), HexAnima.unusedCopies(dir, on = true))
        DitRoute.offHexAnima(ctx, spec)
        assertFalse(DitRoute.hexAnima(spec, gen1))
        assertEquals("its copy can go", listOf(pack), HexAnima.unusedCopies(dir, on = true))
        assertTrue(DitRoute.hexAnima(sft, gen1))
        assertTrue(Prefs.v69Npu)
        DitRoute.set(ctx, spec.id, RunOn.AUTO)
    }

    /** ⚠ The route is bound at launch: switched since, the engine starts again. */
    @Test
    fun anotherRouteThanTheLaunchedOneIsAReasonToStartAgain() {
        assertTrue(BackendProcess.hexRouteStale(true, false))
        assertTrue(BackendProcess.hexRouteStale(false, true))
        for (v in listOf(true, false)) assertFalse(BackendProcess.hexRouteStale(v, v))
        assertFalse("nothing launched", BackendProcess.hexRouteStale(null, true))
        assertFalse("a model that is gone", BackendProcess.hexRouteStale(true, null))
    }

    @Test
    fun aScaleIsOneNumberOrOneARow() {
        fun with(vararg shape: Long, type: String = "F32", of: String = "layers.3.proj.ffn_down") =
            DitWeights.mossConverts(json(moss().apply { put("$of.weight_scale", t(type, *shape)) }))
        assertTrue(with())
        assertTrue(with(1))
        assertTrue(with(3072, 1))
        assertFalse("one a column", with(8192))
        assertFalse(with(7))
        assertFalse("nothing to scale", with(1, of = "layers.3.proj.nothing"))
    }

    @Test
    fun anImportBesideSftTakesTheRoute() {
        lender()
        val spec = specOf(import("dirty_moss_v3"))
        assertTrue(spec.mossOnGen1)
        assertTrue(HexAnima.wants(spec, gen1))
        assertTrue(HexAnima.runsOnGen1(spec))
        assertFalse("its own engine runs it there", HexAnima.wants(spec, elite))
        DitRoute.setForTest(mapOf(spec.id to RunOn.CPU))
        assertFalse("a CPU pick goes before", DitRoute.hexAnima(spec, gen1))
    }

    /** ⚠ The runner draws with SFT's 8-step LoRA and in no other way: a model sped up already must not get it on top. */
    @Test
    fun theRestStayOnTheGpuOrCpu() {
        lender()
        assertFalse("few-step by its name", specOf(import("moody_moss_6step")).mossOnGen1)
        assertFalse("few-step by its mark", specOf(import("sped_up").also { File(it, CustomModels.MOSS_FEW_STEP_MARK).writeText("") }).mossOnGen1)
        assertFalse("its speed-up off", specOf(import("plain").also { CustomModels.setMossSpeed(it, false) }).mossOnGen1)
        assertFalse("a 16-bit file", specOf(import("sixteen", gguf(moss("BF16")))).mossOnGen1)
        lender(MossModes.FOUR)
        assertFalse("beside the 4-step model alone", specOf(import("beside_four", donor = MossModes.FOUR)).mossOnGen1)
    }

    @Test
    fun theConverterGetsSftsFilesAndTheImportsWeights() {
        val from = lender()
        val dir = import("dirty_moss_v3")
        for (f in HexAnima.MOSS_EXTRA) sparseFile(File(dir, f.file), f.bytes)
        specOf(dir)
        val made = mutableMapOf<String, File>()
        HexAnima.mossSource(dir, File(ctx.cacheDir, "links")) { to, at -> made[at.name] = to }
        assertEquals((sft.files.map { it.name } + HexAnima.MOSS_EXTRA.map { it.file }).toSet(), made.keys)
        assertEquals(File(dir, "dit.gguf"), made["dit.gguf"])
        for (n in listOf("llm.gguf", "vae.safetensors", ModelCatalog.MOSS_SFT_LORA)) assertEquals(File(from, n), made[n])
    }

    /** ⚠ Every Q8_0 fine-tune has the same length, so the copy goes by what the file holds. */
    @Test
    fun anotherFileUnderTheSameNameMakesANewCopy() {
        lender()
        val dir = import("dirty_moss_v3")
        val pack = File(dir, HexAnima.MOSS_PACK).apply { mkdirs() }
        File(pack, "mossconv.ok").writeText("")
        assertNull("a copy that does not say what it was made from", HexAnima.mossPack(dir))
        File(pack, ".made-from").writeText(HexAnima.mossMark(dir)!!)
        assertEquals(pack, HexAnima.mossPack(dir))
        val dit = File(dir, "dit.gguf")
        assertTrue(dit.setLastModified(1_700_000_000_000))
        assertEquals("moved, not changed", pack, HexAnima.mossPack(dir))
        val bytes = dit.readBytes().also { it[it.size - 1] = 1 }
        dit.writeBytes(bytes)
        dit.setLastModified(1_700_000_100_000)
        assertNull(HexAnima.mossPack(dir))
        assertEquals("the old one goes", listOf(pack), HexAnima.unusedCopies(dir, on = true))
        // The built-in's copies, made before the mark was there, stay good.
        val own = File(root, sft.id)
        File(own, "${HexAnima.MOSS_PACK}/mossconv.ok").apply { parentFile!!.mkdirs(); writeText("") }
        assertNotNull(HexAnima.mossPack(own))
    }

    @Test
    fun withTheSpeedUpOffItsCopyIsOffered() {
        lender()
        val dir = import("dirty_moss_v3")
        val pack = File(dir, HexAnima.MOSS_PACK).apply { mkdirs() }
        File(pack, "mossconv.ok").writeText("")
        File(pack, ".made-from").writeText(HexAnima.mossMark(dir)!!)
        assertEquals(emptyList<File>(), HexAnima.unusedCopies(dir, on = true))
        CustomModels.setMossSpeed(dir, false)
        assertEquals(listOf(pack), HexAnima.unusedCopies(dir, on = true))
    }

    /** ⚠ One file the converter refuses must not take the NPU from Anima and MOSS-Image SFT. */
    @Test
    fun aRefusedImportLeavesTheRouteOn() {
        lender()
        val spec = specOf(import("dirty_moss_v3"))
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val why = BackendProcess.routeFailure(ctx, IOException("layers.1.proj.ffn_down.weight_scale has 7 values for 3072 rows"), spec).why
        assertTrue(Prefs.v69Npu)
        assertTrue(why, spec.label in why && "7 values" in why && "now off" !in why && ctx.getString(R.string.mode_tab_run_on) in why)
    }

    /** ⭐ A phone with the release before goes on with its own models offline; an import asks for the newest. */
    @Test
    fun onlyAnImportAsksForTheNewestRunners() {
        for (r in HexAnima.RUNNERS) HexAnima.bin(ctx, r).apply { parentFile!!.mkdirs(); writeText("x") }
        sparseFile(HexAnima.taeFile(ctx), HexAnima.TAEW21.bytes)
        val stamp = File(HexAnima.dir(ctx), ".hexanima").apply { writeText(HexAnima.URL_BEFORE_IMPORTS) }
        assertTrue(HexAnima.isInstalled(ctx))
        assertTrue(HexAnima.isInstalled(ctx, wan = true))
        assertFalse(HexAnima.isInstalled(ctx, imports = true))
        stamp.writeText(HexAnima.URL)
        assertTrue(HexAnima.isInstalled(ctx, imports = true))
    }

    /** ⚠ The speed-up is inside the copy: on the route it goes along at any CFG, and its switch must say so. */
    @Test
    fun onTheRouteTheSpeedUpIsNeverSaidToBeLeftOut() {
        lender()
        val spec = specOf(import("dirty_moss_v3"))
        assertEquals(MossSpeed.LeftOut.CFG, MossSpeed.leftOut(spec, 2.5, emptyList()))
        assertNull(MossSpeed.leftOut(spec, 2.5, emptyList(), folded = true))
    }
}
