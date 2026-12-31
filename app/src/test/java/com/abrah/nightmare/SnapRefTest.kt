package com.abrah.nightmare

import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.SNAPREF
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** ⭐ SnapRef on Anima ([SnapRef]): the author's fp8 file into the engine's, and where the reference is offered. */
@RunWith(RobolectricTestRunner::class)
class SnapRefTest {

    private val app: android.content.Context = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private val before = SelectedModel.id
    private val here = ModelCatalog.installedIds

    /** ⚠ The flow opens with the selected or the installed model, and both outlive a test class: with a MOSS left over by another it was MOSS's flow. */
    @org.junit.Before fun animaIsSelected() {
        ModelCatalog.installedIds = emptyList()
        SelectedModel.set(app, ModelCatalog.builtIn.first { it.family == Family.ANIMA_DIT }.id)
    }

    @org.junit.After fun asItWas() {
        SelectedModel.set(app, before)
        ModelCatalog.installedIds = here
    }

    private fun floats(vararg x: Float) =
        ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> x.forEach(b::putFloat) }.array()

    private fun safetensors(vararg tensors: Triple<String, Pair<String, List<Int>>, ByteArray>): File {
        var at = 0
        val head = tensors.joinToString(",", "{", "}") { (n, t, d) ->
            "\"$n\":{\"dtype\":\"${t.first}\",\"shape\":${t.second},\"data_offsets\":[$at,${d.size.also { at += it } + at - d.size}]}"
        }.toByteArray()
        return File.createTempFile("snapref", ".safetensors").apply {
            deleteOnExit()
            outputStream().use { o ->
                o.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(head.size.toLong()).array())
                o.write(head)
                tensors.forEach { o.write(it.third) }
            }
        }
    }

    private fun converted(src: File): Pair<JSONObject, ByteArray> {
        val dst = File.createTempFile("snapref", ".out").apply { deleteOnExit() }
        val n = SnapRef.convert(src, dst, { _, _ -> }, { false })
        val b = dst.readBytes()
        assertEquals(n, b.size.toLong())
        val len = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        assertEquals("the header is padded to 8 bytes", 0, len % 8)
        return JSONObject(String(b, 8, len)) to b.copyOfRange(8 + len, b.size)
    }

    private val down = "anima_ref_kv.ref.blocks.0.mlp.layer1.down"
    private val duo = "anima_ref_kv.branch.duo_ref.blocks.0.mlp.layer1.down"
    private val mode = Triple("anima_ref_kv.mode_embed", "F32" to listOf(1, 2), floats(1f, 2f))

    @Test
    fun `an fp8 matrix times its row factors is BF16, and the two-character and style branches stay`() {
        val (h, data) = converted(
            safetensors(
                Triple("anima_ref_kv.branch.style.x.down", "F8_E4M3" to listOf(1, 2), byteArrayOf(0x40, 0x38)),
                Triple("anima_ref_kv.branch.style.x.down_scale", "F32" to listOf(1, 1), floats(1f)),
                Triple(duo, "F8_E4M3" to listOf(1, 1), byteArrayOf(0x38)),
                Triple(duo + "_scale", "F32" to listOf(1, 1), floats(1f)),
                // 0x38 is 1.0 in E4M3, 0xB8 is -1.0, 0x40 is 2.0, 0x00 is 0.
                Triple(down, "F8_E4M3" to listOf(2, 2), byteArrayOf(0x38, 0xB8.toByte(), 0x40, 0)),
                Triple(down + "_scale", "F32" to listOf(2, 1), floats(0.5f, 3f)),
                mode,
            ),
        )
        assertEquals(setOf("__metadata__", duo, "anima_ref_kv.branch.style.x.down", down, mode.first), h.keys().asSequence().toSet())
        assertEquals("BF16", h.getJSONObject(down).getString("dtype"))
        // Names sorted: the two-character branch (1.0), the style one (2.0, 1.0), mode_embed (8 bytes), then the matrix: 0.5, -0.5, 6.0, 0.
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x3F, 0x00, 0x40, 0x80.toByte(), 0x3F), data.copyOf(6))
        assertArrayEquals(mode.third, data.copyOfRange(6, 14))
        assertArrayEquals(byteArrayOf(0x00, 0x3F, 0x00, 0xBF.toByte(), 0xC0.toByte(), 0x40, 0, 0), data.copyOfRange(14, 22))
    }

    @Test
    fun `BF16 rounds half to even`() {
        assertEquals(0x3F80, Fp8Adapter.bf16(Float.fromBits(0x3F808000)))
        assertEquals(0x3F82, Fp8Adapter.bf16(Float.fromBits(0x3F818000)))
        assertEquals(0x3F81, Fp8Adapter.bf16(Float.fromBits(0x3F808001)))
    }

    @Test(expected = IOException::class)
    fun `a file that is not SnapRef is refused`() {
        converted(safetensors(Triple("x", "F32" to listOf(1), floats(1f))))
    }

    @Test(expected = IOException::class)
    fun `a matrix without its factors is refused`() {
        converted(safetensors(Triple(down, "F8_E4M3" to listOf(1, 1), byteArrayOf(0x38)), mode))
    }

    /** ⭐ The author's real file, where it is on this PC: the data bytes of the reference made with torch (the node's own read). */
    @Test
    fun `the author's file converts bit for bit as their node reads it`() {
        val src = File(System.getenv("SNAPREF_FP8") ?: "")
        assumeTrue(src.isFile)
        val dst = File.createTempFile("snapref", ".out")
        try {
            assertEquals(SnapRef.BYTES, src.length())
            assertEquals(SnapRef.FILE_BYTES, SnapRef.convert(src, dst, { _, _ -> }, { false }))
            val sha = MessageDigest.getInstance("SHA-256")
            dst.inputStream().buffered(1 shl 20).use { s ->
                val len = ByteBuffer.wrap(ByteArray(8).also { s.read(it) }).order(ByteOrder.LITTLE_ENDIAN).long
                var left = len
                while (left > 0) left -= s.skip(left)
                val buf = ByteArray(1 shl 20)
                while (true) { val n = s.read(buf); if (n < 0) break; sha.update(buf, 0, n) }
            }
            assertEquals("0755641198543a2337bd5290adc27c3f2933dcd4865eb8c0205accb759a8c759", sha.digest().joinToString("") { "%02x".format(it) })
        } finally {
            dst.delete()
        }
    }

    @Test
    fun `only Anima on the DiT engine takes a character, and a second beside it`() {
        fun ports(t: SdSampler) = t.inputs.map { it.name }.filter { it.startsWith("reference") }
        assertEquals(listOf("reference", "reference_2"), ports(SdSampler.ANIMA_DIT))
        // The second port shows once a first picture is wired: a plain Anima node looks as it always did.
        val plain = Node("a", SdSampler.ANIMA_DIT.name)
        fun shown(n: Node) = SdSampler.ANIMA_DIT.inputsFor(n).map { it.name }.filter { it.startsWith("reference") }
        assertEquals(listOf("reference"), shown(plain))
        assertEquals(listOf("reference", "reference_2"), shown(plain.copy(inputs = sources("reference" to "pic"))))
        assertTrue(ports(SdSampler.ANIMA).isEmpty())
        assertTrue(ports(SdSampler.ZIMAGE).isEmpty())
        assertFalse("never in the other build flavour", SnapRef.takes(Family.ANIMA_DIT, inpaint = false, inBuild = false))
        assertFalse(SnapRef.takes(Family.ANIMA_DIT, inpaint = true))
    }

    @Test
    fun `an 8 Gen 2 or newer, and never HexAnima's route`() {
        fun caps(arch: Int, soc: String = "SM8750") = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
        assertTrue(SnapRef.runsOn(caps(79)) && SnapRef.runsOn(caps(81)))
        assertTrue("an 8 Gen 3 and an 8 Gen 2", SnapRef.runsOn(caps(75, "SM8650")) && SnapRef.runsOn(caps(73, "SM8550")))
        assertFalse("an 8 Gen 1", SnapRef.runsOn(caps(69, "SM8450")))
        assertFalse("not a Snapdragon", SnapRef.runsOn(caps(79).copy(qualcomm = false)))
        assertFalse(SnapRef.runsOn(caps(79), hexAnima = true))
    }

    @Test
    fun `only a wired reference changes the launch`() {
        val t = SdSampler.ANIMA_DIT
        val plain = Node("a", t.name, params = mapOf("model" to "anima_turbo_1_1", "width" to "832", "height" to "1216"))
        val with = plain.copy(inputs = sources("reference" to "pic"))
        assertEquals(0, t.contextKey(plain)!!.snapRef)
        assertEquals(t.contextKey(plain)!!.copy(snapRef = 1, npu = true), t.contextKey(with)!!)
        // A second character is another launch: the engine takes its mode there.
        val two = plain.copy(inputs = sources("reference" to "pic", "reference_2" to "pic_2"))
        assertEquals(t.contextKey(plain)!!.copy(snapRef = 2, npu = true), t.contextKey(two)!!)
    }

    @Test
    fun `the engine is told of two characters, and of one exactly as before`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        assertEquals(setOf("NM_SNAPREF", "NM_DIT_NATIVE_EDIT"), SnapRef.env(app, 1).keys)
        assertEquals("duo", SnapRef.env(app, 2)["NM_SNAPREF_MODE"])
    }

    private val anima = SdSampler.ANIMA_DIT
    private fun wired(vararg params: Pair<String, String>, second: Boolean = false) = Node(
        "a", anima.name, params = mapOf("model" to "anima_turbo_1_1", "width" to "832", "height" to "1216", *params),
        inputs = if (second) sources("reference" to "pic", "reference_2" to "pic_2") else sources("reference" to "pic"),
    )

    @Test
    fun `a strength is another launch, and the trained one is the launch it always was`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val as1 = anima.contextKey(wired())!!
        for (same in listOf("1.0", "1", "", "x", "0", "-1", "3")) assertEquals(same, as1, anima.contextKey(wired("ref_strength" to same)))
        assertEquals(as1.copy(snapRefStrength = "0.5"), anima.contextKey(wired("ref_strength" to "0.5")))
        assertEquals("0.5", SnapRef.env(app, 1, "0.5")["NM_SNAPREF_STRENGTH"])
        assertEquals("both characters together", "2", SnapRef.env(app, 2, "2")["NM_SNAPREF_STRENGTH"])
        // ⚠ The v85 library is older than engine dit/271: without the mask it would leave the strength out.
        assertEquals("v85 by the mask", "1", SnapRef.env(app, 1, "0.5", arch = 85)["NM_SNAPREF_MASK"])
        assertEquals("v85 at the trained strength: nothing more", SnapRef.env(app, 1).keys, SnapRef.env(app, 1, arch = 85).keys)
        for (a in listOf(73, 75, 79, 81)) assertEquals("v$a without it", null, SnapRef.env(app, 1, "0.5", arch = a)["NM_SNAPREF_MASK"])
        // ⚠ With no picture there is nothing to weigh: plain Anima never relaunches for it.
        val plain = wired("ref_strength" to "0.5", "ref_takes" to "style").copy(inputs = emptyMap())
        assertEquals(anima.contextKey(plain.copy(params = plain.params - "ref_strength" - "ref_takes")), anima.contextKey(plain))
    }

    @Test
    fun `a style reads one picture, whatever is still wired`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val one = wired("ref_takes" to "style")
        val key = anima.contextKey(one)!!
        assertEquals(anima.contextKey(wired())!!.copy(snapRefStyle = true), key)
        assertEquals("style", SnapRef.env(app, 1, style = true)["NM_SNAPREF_MODE"])
        val two = wired("ref_takes" to "style", second = true)
        assertEquals(1, SnapRef.characters(Family.ANIMA_DIT, false, two))
        assertEquals(key, anima.contextKey(two))
        // The second port goes; a wire already in it stays visible.
        fun shows(n: Node) = anima.inputsFor(n).any { it.name == "reference_2" }
        assertFalse(shows(one))
        assertTrue(shows(two) && shows(wired()))
    }

    @Test
    fun `without a picture the two settings are nowhere, and a style takes no second one`() {
        val plain = wired().copy(inputs = emptyMap())
        assertTrue(SnapRef.unread(plain, "ref_strength") && SnapRef.unread(plain, "ref_takes"))
        assertFalse(SnapRef.unread(wired(), "ref_strength") || SnapRef.unread(plain, "ref_x"))
        // Two photos picked at once on a style's image: the second is a node of its own, never a wire that is not read.
        val s = com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.snapRefWorkflow())
        fun second(c: com.abrah.nightmare.canvas.CanvasState) =
            c.placePictures("image", listOf("/a.png", "/b.png"), NODE_TYPES).workflow.graph.byId.getValue("character").inputs["reference_2"]
        assertNotNull(second(s))
        assertNull(second(s.setParam("character", "ref_takes", "style")))
        // …and choosing it with two wired takes the second out, as the control does.
        val chosen = s.addReference("character", "/b.png", NODE_TYPES).setParam("character", "ref_takes", "style").removeReference("character", "reference_2", NODE_TYPES)
        assertEquals(setOf("prompt", "reference"), chosen.workflow.graph.byId.getValue("character").inputs.keys)
    }

    @Test
    fun `a style and a strength ask for the memory they add`() {
        val spec = ModelCatalog.byId("anima_turbo_1_1")!!
        fun whole(style: Boolean = false, weighed: Boolean = false, n: Int = 1) = DitMemoryPlan.launch(
            null, DitMemoryPlan.Request(spec, width = 1024, height = 1024, snapRef = n, snapRefStyle = style, snapRefWeighed = weighed),
            DitMemoryPlan.Device(79, true, 12L shl 30, 20L shl 30),
        ).wholeNeeds!!
        assertEquals(162_000_000L, whole(style = true) - whole())
        assertEquals(4L * 4096 * (4096 + 1536), whole(weighed = true) - whole())
        assertEquals(4L * 4096 * (4096 + 2 * 1536), whole(weighed = true, n = 2) - whole(n = 2))
    }

    @Test
    fun `a style asks for the whole file, which the released one-character file is not`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = SnapRef.dir(app).apply { mkdirs() }
        fun here(n: Node) = SnapRef.isInstalledFor(app, Family.ANIMA_DIT, false, n)
        try {
            sparseFile(File(dir, "snapref_v3_char.safetensors"), 381_840_280L)
            File(dir, ".rev").writeText("1")
            assertTrue(here(wired()))
            assertFalse(here(wired("ref_takes" to "style")))
            assertFalse(here(wired(second = true)))
            sparseFile(File(dir, SnapRef.FILE), SnapRef.FILE_BYTES)
            File(dir, ".rev").writeText(SnapRef.REVISION.toString())
            assertTrue(here(wired("ref_takes" to "style")) && here(wired(second = true)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the released one-character file keeps one character, and two ask for the download`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = SnapRef.dir(app).apply { mkdirs() }
        try {
            assertFalse(SnapRef.isInstalled(app))
            val old = File(dir, "snapref_v3_char.safetensors")
            sparseFile(old, 381_840_280L)
            File(dir, ".rev").writeText("1")
            assertTrue(SnapRef.isInstalled(app))
            assertFalse(SnapRef.isInstalled(app, 2))
            assertEquals(old.absolutePath, SnapRef.env(app, 1)["NM_SNAPREF"])
            sparseFile(File(dir, SnapRef.FILE), SnapRef.FILE_BYTES)
            File(dir, ".rev").writeText(SnapRef.REVISION.toString())
            assertTrue(SnapRef.isInstalled(app, 2))
            assertEquals(File(dir, SnapRef.FILE).absolutePath, SnapRef.env(app, 1)["NM_SNAPREF"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `Two adds a second picture on the node, One takes it out again`() {
        val s = com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.snapRefWorkflow())
        val two = s.addReference("character", "", NODE_TYPES)
        val node = two.workflow.graph.byId.getValue("character")
        assertEquals("image_2", node.inputs["reference_2"]?.node)
        assertEquals("core.image", two.workflow.graph.byId["image_2"]?.type)
        assertEquals(2, SnapRef.characters(Family.ANIMA_DIT, false, node))
        assertEquals(s.workflow.graph, two.removeReference("character", "reference_2", NODE_TYPES).workflow.graph)
    }

    @Test
    fun `Run asks for a missing adapter, only with a reference and only where it runs`() {
        val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        val n = com.abrah.nightmare.canvas.snapRefWorkflow().graph.byId.getValue("character")
        fun asks(node: Node = n, caps: DeviceProbe.Caps = elite, installed: Boolean = false) =
            SnapRef.asks(Family.ANIMA_DIT, false, node, caps, installed)
        assertTrue(asks())
        assertFalse(asks(installed = true))
        assertFalse(asks(node = n.copy(inputs = n.inputs - "reference")))
        assertTrue("an 8 Gen 2 is asked too", asks(caps = elite.copy(arch = 73, soc = "SM8550")))
        assertFalse("an 8 Gen 1 is told why instead", asks(caps = elite.copy(arch = 69, soc = "SM8450")))
        // The popup's own row: its name, its size and the download it starts.
        val tool = HarnessViewModel.MissingModel.Tool(NeedsDownload.SNAPREF, SnapRef.LABEL)
        assertEquals("snapref-tool", tool.installId)
        assertEquals(SnapRef.BYTES, HarnessViewModel(androidx.test.core.app.ApplicationProvider.getApplicationContext()).missingBytes(tool))
    }

    @Test
    fun `its flow comes after the edits, refuses an 8 Gen 1 and wires the picture as the reference`() {
        val ids = RECIPES.map { it.id }
        assertTrue(ids.indexOf(SNAPREF) > maxOf(ids.indexOf("flux_edit"), ids.indexOf("remove_bg")))
        val r = RECIPES.single { it.id == SNAPREF }
        val gen2 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550")
        assertFalse("an 8 Gen 1 sees it dimmed", r.runsOnDevice(gen2.copy(arch = 69, soc = "SM8450")))
        assertTrue(r.runsOnDevice(gen2) && r.runsOnDevice(gen2.copy(arch = 75, soc = "SM8650")) && r.runsOnDevice(gen2.copy(arch = 79, soc = "SM8750")))
        val s = r.build().graph.nodes.single { NODE_TYPES[it.type] is SdSampler }
        assertEquals(SdSampler.ANIMA_DIT.name, s.type)
        assertNotNull(s.inputs["reference"])
        assertNull(s.inputs["image"])
    }
}
