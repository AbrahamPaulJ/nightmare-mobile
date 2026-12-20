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
    private val mode = Triple("anima_ref_kv.mode_embed", "F32" to listOf(1, 2), floats(1f, 2f))

    @Test
    fun `an fp8 matrix times its row factors is BF16, and the branches go`() {
        val (h, data) = converted(
            safetensors(
                Triple("anima_ref_kv.branch.style.x.down", "F8_E4M3" to listOf(1, 2), byteArrayOf(1, 2)),
                // 0x38 is 1.0 in E4M3, 0xB8 is -1.0, 0x40 is 2.0, 0x00 is 0.
                Triple(down, "F8_E4M3" to listOf(2, 2), byteArrayOf(0x38, 0xB8.toByte(), 0x40, 0)),
                Triple(down + "_scale", "F32" to listOf(2, 1), floats(0.5f, 3f)),
                mode,
            ),
        )
        assertEquals(setOf("__metadata__", down, mode.first), h.keys().asSequence().toSet())
        assertEquals("BF16", h.getJSONObject(down).getString("dtype"))
        // Names sorted: mode_embed (8 bytes), then the matrix: 0.5, -0.5, 6.0, 0.
        assertArrayEquals(mode.third, data.copyOf(8))
        assertArrayEquals(byteArrayOf(0x00, 0x3F, 0x00, 0xBF.toByte(), 0xC0.toByte(), 0x40, 0, 0), data.copyOfRange(8, 16))
    }

    @Test
    fun `BF16 rounds half to even`() {
        assertEquals(0x3F80, SnapRef.bf16(Float.fromBits(0x3F808000)))
        assertEquals(0x3F82, SnapRef.bf16(Float.fromBits(0x3F818000)))
        assertEquals(0x3F81, SnapRef.bf16(Float.fromBits(0x3F808001)))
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
            assertEquals("1f660f28de7497c0827262e0563ccbf63e141f63a37e7a119bc2b6d2728c64cb", sha.digest().joinToString("") { "%02x".format(it) })
        } finally {
            dst.delete()
        }
    }

    @Test
    fun `only Anima on the DiT engine takes a character, with one port`() {
        fun ports(t: SdSampler) = t.inputs.map { it.name }.filter { it.startsWith("reference") }
        assertEquals(listOf("reference"), ports(SdSampler.ANIMA_DIT))
        assertTrue(ports(SdSampler.ANIMA).isEmpty())
        assertTrue(ports(SdSampler.ZIMAGE).isEmpty())
        assertFalse("never in the Play build", SnapRef.takes(Family.ANIMA_DIT, inpaint = false, inBuild = false))
        assertFalse(SnapRef.takes(Family.ANIMA_DIT, inpaint = true))
    }

    @Test
    fun `an 8 Elite or newer, and never HexAnima's route`() {
        fun caps(arch: Int, soc: String = "SM8750") = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
        assertTrue(SnapRef.runsOn(caps(79)) && SnapRef.runsOn(caps(81)))
        assertFalse(SnapRef.runsOn(caps(75)))
        assertFalse("not a Snapdragon", SnapRef.runsOn(caps(79).copy(qualcomm = false)))
        assertFalse(SnapRef.runsOn(caps(79), hexAnima = true))
    }

    @Test
    fun `only a wired reference changes the launch`() {
        val t = SdSampler.ANIMA_DIT
        val plain = Node("a", t.name, params = mapOf("model" to "anima_turbo_1_1", "width" to "832", "height" to "1216"))
        val with = plain.copy(inputs = sources("reference" to "pic"))
        assertFalse(t.contextKey(plain)!!.snapRef)
        assertEquals(t.contextKey(plain)!!.copy(snapRef = true, npu = true), t.contextKey(with)!!)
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
        assertFalse("an 8 Gen 3 is told why instead", asks(caps = elite.copy(arch = 75, soc = "SM8650")))
        // The popup's own row: its name, its size and the download it starts.
        val tool = HarnessViewModel.MissingModel.Tool(NeedsDownload.SNAPREF, SnapRef.LABEL)
        assertEquals("snapref-tool", tool.installId)
        assertEquals(SnapRef.BYTES, HarnessViewModel(androidx.test.core.app.ApplicationProvider.getApplicationContext()).missingBytes(tool))
    }

    @Test
    fun `its flow comes after the 8 Gen 3 edits, refuses an older chip and wires the picture as the reference`() {
        val ids = RECIPES.map { it.id }
        assertTrue(ids.indexOf(SNAPREF) > maxOf(ids.indexOf("flux_edit"), ids.indexOf("remove_bg")))
        val r = RECIPES.single { it.id == SNAPREF }
        val gen3 = DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650")
        assertFalse("an 8 Gen 3 sees it dimmed", r.runsOnDevice(gen3))
        assertTrue(r.runsOnDevice(gen3.copy(arch = 79, soc = "SM8750")))
        val s = r.build().graph.nodes.single { NODE_TYPES[it.type] is SdSampler }
        assertEquals(SdSampler.ANIMA_DIT.name, s.type)
        assertNotNull(s.inputs["reference"])
        assertNull(s.inputs["image"])
    }
}
