package com.abrah.nightmare.three

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ A small GLB as the engine writes one: a box of four points and two triangles, with one texture. */
internal object SmallGlb {
    val points = floatArrayOf(-1f, 0f, 0f, 3f, 0f, 0f, 3f, 2f, 0f, -1f, 2f, 1f)
    val picture = ByteArray(5) { (it + 1).toByte() }

    fun bytes(indices: IntArray = intArrayOf(0, 1, 2, 0, 2, 3), numbers: FloatArray = points, json: (String) -> String = { it }): ByteArray {
        val n = numbers.size / 3
        val bin = ByteBuffer.allocate(n * 32 + indices.size * 4 + 8).order(ByteOrder.LITTLE_ENDIAN)
        numbers.forEach { bin.putFloat(it) }
        repeat(n) { bin.putFloat(0f).putFloat(0f).putFloat(1f) }
        repeat(n * 2) { bin.putFloat(0.5f) }
        indices.forEach { bin.putInt(it) }
        bin.put(picture)
        val text = json(
            """{"asset":{"version":"2.0"},"extensionsRequired":["EXT_texture_webp"],"nodes":[{"mesh":0}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"TEXCOORD_0":2},"indices":3,"material":0,"mode":4}]}],
            "materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0},"roughnessFactor":0.5}}],
            "textures":[{"extensions":{"EXT_texture_webp":{"source":0}}}],"images":[{"bufferView":4,"mimeType":"image/webp"}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":$n,"type":"VEC3"},{"bufferView":1,"componentType":5126,"count":$n,"type":"VEC3"},
            {"bufferView":2,"componentType":5126,"count":$n,"type":"VEC2"},{"bufferView":3,"componentType":5125,"count":${indices.size},"type":"SCALAR"}],
            "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${n * 12}},{"buffer":0,"byteOffset":${n * 12},"byteLength":${n * 12}},
            {"buffer":0,"byteOffset":${n * 24},"byteLength":${n * 8}},{"buffer":0,"byteOffset":${n * 32},"byteLength":${indices.size * 4}},
            {"buffer":0,"byteOffset":${n * 32 + indices.size * 4},"byteLength":5}]}""",
        ).toByteArray().let { it + ByteArray((4 - it.size % 4) % 4) { 32 } }
        return ByteBuffer.allocate(28 + text.size + bin.capacity()).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46546C67).putInt(2).putInt(28 + text.size + bin.capacity()).putInt(text.size).putInt(0x4E4F534A).put(text)
            .putInt(bin.capacity()).putInt(0x004E4942).put(bin.array()).array()
    }
}

@RunWith(RobolectricTestRunner::class)
class GlbTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(bytes: ByteArray): File = folder.newFile().apply { writeBytes(bytes) }

    @Test
    fun anObjectIsReadWithItsNumbers() {
        val f = file(SmallGlb.bytes())
        assertEquals(GlbFacts(2, f.length()), glbFacts(f))
        val o = Glb.read(f)
        val p = o.parts.single()
        assertEquals(6, p.count)
        assertTrue(p.wideIndices)
        assertEquals(48, p.positions.remaining())
        assertEquals(3f, p.positions.getFloat(12), 0f)
        assertEquals(1f, p.normals.getFloat(8), 0f)
        assertEquals(0.5f, p.uvs!!.getFloat(28), 0f)
        assertArrayEquals(floatArrayOf(1f, 1f, 0.5f), o.middle, 0f)
        assertEquals(1f, o.halfHeight, 0f)
        assertEquals("from the middle to a corner, seen from above", kotlin.math.hypot(2f, 0.5f), o.reach, 1e-6f)
        val m = p.material
        assertArrayEquals(SmallGlb.picture, ByteArray(m.color!!.remaining()).also { m.color.duplicate().get(it) })
        assertNull(m.metalRough)
        assertEquals("glTF's own value where the file says nothing", 1f, m.metal, 0f)
        assertEquals(0.5f, m.rough, 0f)
    }

    /** ⭐ The other way the engine writes it, which every program opens: PNG textures, named without an extension. */
    @Test
    fun aFileWithPlainTexturesIsReadToo() {
        val o = Glb.read(file(SmallGlb.bytes { it.replace("\"extensionsRequired\":[\"EXT_texture_webp\"],", "").replace("{\"extensions\":{\"EXT_texture_webp\":{\"source\":0}}}", "{\"source\":0}").replace("webp", "png") }))
        assertEquals(5, o.parts.single().material.color!!.remaining())
    }

    @Test
    fun aFileCutShortAnywhereIsRefusedNotDrawn() {
        val whole = SmallGlb.bytes()
        for (n in listOf(0, 10, 27, 40, 400, whole.size - 60, whole.size - 1)) {
            val f = file(whole.copyOf(n))
            assertNull("facts of $n bytes", glbFacts(f))
            assertThrows("$n bytes", Exception::class.java) { Glb.read(f) }
        }
        assertNull(glbFacts(File(folder.root, "none.glb")))
        assertNull(glbFacts(file(ByteArray(500) { 7 })))
    }

    @Test
    fun whatCannotBeDrawnRightIsRefusedByItsName() {
        fun why(bytes: ByteArray) = assertThrows(IllegalArgumentException::class.java) { Glb.read(file(bytes)) }.message
        assertEquals("its triangles are broken", why(SmallGlb.bytes(indices = intArrayOf(0, 1, 4))))
        assertEquals("its triangles are broken", why(SmallGlb.bytes(indices = intArrayOf(0, 1, -1))))
        assertEquals("a point has no place", why(SmallGlb.bytes(numbers = SmallGlb.points.copyOf().also { it[4] = Float.NaN })))
        assertEquals("it needs KHR_draco_mesh_compression", why(SmallGlb.bytes { it.replace("[\"EXT_texture_webp\"]", "[\"KHR_draco_mesh_compression\"]") }))
        assertEquals("its parts are placed one by one", why(SmallGlb.bytes { it.replace("{\"mesh\":0}", "{\"mesh\":0,\"scale\":[2,2,2]}") }))
        assertEquals("the file is cut short", why(SmallGlb.bytes { it.replace("\"byteOffset\":0,", "\"byteOffset\":999999999,") }))
        assertEquals("the file is cut short", why(SmallGlb.bytes { it.replace("\"byteOffset\":0,", "\"byteOffset\":-8,") }))
    }
}
