package com.abrah.nightmare.three

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot

/** ⭐ What is said of an object without drawing it. */
data class GlbFacts(val triangles: Int, val bytes: Long)

/** ⭐ [file]'s facts, from its header alone (a few KB); null for a file that is no GLB or is cut short. */
fun glbFacts(file: File): GlbFacts? = runCatching { GlbFacts(Glb.head(file).triangles, file.length()) }.getOrNull()

/** The parts of a mesh, as the file holds them: a slice of its own bytes each. */
internal class GlbPart(
    val positions: ByteBuffer, val normals: ByteBuffer, val uvs: ByteBuffer?, val indices: ByteBuffer,
    val count: Int, val wideIndices: Boolean, val material: GlbMaterial,
)

/** [color] and [metalRough] are whole picture files (WebP, PNG or JPEG), null where the factors stand alone. */
internal class GlbMaterial(
    val color: ByteBuffer?, val metalRough: ByteBuffer?, val colorFactor: FloatArray, val metal: Float, val rough: Float,
)

/** ⭐ A read object: its parts, the [middle] of the box around it, half its height, and how far it reaches from the upright line through the middle. */
internal class GlbObject(val parts: List<GlbPart>, val middle: FloatArray, val halfHeight: Float, val reach: Float)

/**
 * ⭐ Reads the GLB files this app makes: one block of numbers with positions, normals and texture places as floats, triangles, textures inside the file.
 * ⚠ Not a glTF library: a node's own placement, morphing, bones, sparse or packed numbers are refused with their name, never drawn wrong.
 * ⚠ Every place in the file is checked against its length first: a file can be cut short, and one may come from another app later.
 */
internal object Glb {
    private const val MAGIC = 0x46546C67
    private const val JSON = 0x4E4F534A
    private const val BIN = 0x004E4942
    private const val MAX_JSON = 4 shl 20
    private const val MAX_BIN = 256L shl 20
    private const val FLOAT = 5126
    private const val USHORT = 5123
    private const val UINT = 5125
    /** What the app draws as it is; [EXT_texture_webp] only says that a texture is a WebP. */
    private val KNOWN = setOf("EXT_texture_webp", "KHR_materials_unlit")

    class Head(val json: JSONObject, val binAt: Long, val binBytes: Long, val triangles: Int)

    fun head(file: File): Head = RandomAccessFile(file, "r").use { head(it) }

    private fun head(f: RandomAccessFile): Head {
        val length = f.length()
        require(length >= 28) { "the file is too short" }
        val h = ByteArray(20).also { f.readFully(it) }.le()
        require(h.getInt(0) == MAGIC) { "not a GLB file" }
        require(h.getInt(4) == 2) { "GLB version ${h.getInt(4)}" }
        val whole = h.getInt(8).toLong() and 0xFFFFFFFFL
        require(whole <= length) { "the file is cut short" }
        val n = h.getInt(12)
        require(h.getInt(16) == JSON && n in 2..MAX_JSON && 28L + n <= whole) { "its description is broken" }
        val json = JSONObject(String(ByteArray(n).also { f.readFully(it) }, Charsets.UTF_8))
        val c = ByteArray(8).also { f.readFully(it) }.le()
        val bin = c.getInt(0).toLong() and 0xFFFFFFFFL
        require(c.getInt(4) == BIN && 28L + n + bin <= whole) { "its numbers are missing" }
        val accessors = json.getJSONArray("accessors")
        val triangles = primitives(json).sumOf { accessors.getJSONObject(it.getInt("indices")).getLong("count") / 3 }
        require(triangles in 1..Int.MAX_VALUE / 12L) { "no triangles" }
        return Head(json, 28L + n, bin, triangles.toInt())
    }

    private fun primitives(json: JSONObject): List<JSONObject> = json.getJSONArray("meshes").objects().flatMap { it.getJSONArray("primitives").objects() }

    /** ⚠ Read whole into memory outside the heap (5 to 14 MB), not mapped: a file cut or written over under a mapping ends the app. */
    fun read(file: File): GlbObject = RandomAccessFile(file, "r").use { f ->
        val head = head(f)
        require(head.binBytes <= MAX_BIN) { "it is too large" }
        val bin = ByteBuffer.allocateDirect(head.binBytes.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        f.channel.position(head.binAt)
        while (bin.hasRemaining()) require(f.channel.read(bin) >= 0) { "the file is cut short" }
        bin.flip()
        val json = head.json
        json.optJSONArray("extensionsRequired")?.let { r ->
            val strange = (0 until r.length()).map { r.getString(it) } - KNOWN
            require(strange.isEmpty()) { "it needs ${strange.joinToString()}" }
        }
        json.optJSONArray("nodes")?.objects()?.forEach { n ->
            require(listOf("matrix", "translation", "rotation", "scale", "skin").none { n.has(it) }) { "its parts are placed one by one" }
        }
        val low = FloatArray(3) { Float.POSITIVE_INFINITY }
        val high = FloatArray(3) { Float.NEGATIVE_INFINITY }
        val parts = primitives(json).map { p ->
            require(p.optInt("mode", 4) == 4) { "it is not made of triangles" }
            val at = p.getJSONObject("attributes")
            val points = numbers(json, bin, at.getInt("POSITION"), "VEC3", FLOAT)
            val normals = numbers(json, bin, at.getInt("NORMAL"), "VEC3", FLOAT)
            val uvs = at.optInt("TEXCOORD_0", -1).takeIf { it >= 0 }?.let { numbers(json, bin, it, "VEC2", FLOAT) }
            val count = points.remaining() / 12
            require(normals.remaining() / 12 == count && (uvs == null || uvs.remaining() / 8 == count)) { "its numbers do not fit together" }
            val ia = json.getJSONArray("accessors").getJSONObject(p.getInt("indices"))
            val wide = ia.getInt("componentType") == UINT
            val indices = numbers(json, bin, p.getInt("indices"), "SCALAR", if (wide) UINT else USHORT)
            // ⚠ A place past the last point reads foreign memory on some drivers, or ends the app.
            val n = indices.remaining() / if (wide) 4 else 2
            require(n % 3 == 0) { "its triangles are broken" }
            for (i in 0 until n) {
                val k = if (wide) indices.getInt(i * 4) else indices.getShort(i * 2).toInt() and 0xFFFF
                require(k in 0 until count) { "its triangles are broken" }
            }
            for (i in 0 until count) for (a in 0..2) {
                val v = points.getFloat(i * 12 + a * 4)
                require(v.isFinite()) { "a point has no place" }
                if (v < low[a]) low[a] = v
                if (v > high[a]) high[a] = v
            }
            GlbPart(points, normals, uvs, indices, n, wide, material(json, bin, p.optInt("material", -1)))
        }
        val middle = FloatArray(3) { (low[it] + high[it]) / 2 }
        var reach = 0f
        for (p in parts) for (i in 0 until p.positions.remaining() / 12) {
            reach = maxOf(reach, hypot(p.positions.getFloat(i * 12) - middle[0], p.positions.getFloat(i * 12 + 8) - middle[2]))
        }
        GlbObject(parts, middle, (high[1] - low[1]) / 2, reach)
    }

    private fun material(json: JSONObject, bin: ByteBuffer, index: Int): GlbMaterial {
        val pbr = (if (index < 0) null else json.getJSONArray("materials").getJSONObject(index).optJSONObject("pbrMetallicRoughness")) ?: JSONObject()
        val base = pbr.optJSONArray("baseColorFactor")
        return GlbMaterial(
            picture(json, bin, pbr.optJSONObject("baseColorTexture")), picture(json, bin, pbr.optJSONObject("metallicRoughnessTexture")),
            FloatArray(3) { base?.getDouble(it)?.toFloat() ?: 1f }, pbr.optDouble("metallicFactor", 1.0).toFloat(), pbr.optDouble("roughnessFactor", 1.0).toFloat(),
        )
    }

    private fun picture(json: JSONObject, bin: ByteBuffer, slot: JSONObject?): ByteBuffer? {
        val texture = json.getJSONArray("textures").getJSONObject((slot ?: return null).getInt("index"))
        val source = texture.optJSONObject("extensions")?.optJSONObject("EXT_texture_webp")?.optInt("source", -1)?.takeIf { it >= 0 } ?: texture.getInt("source")
        return view(json, bin, json.getJSONArray("images").getJSONObject(source).getInt("bufferView"))
    }

    private fun numbers(json: JSONObject, bin: ByteBuffer, index: Int, type: String, component: Int): ByteBuffer {
        val a = json.getJSONArray("accessors").getJSONObject(index)
        require(a.getString("type") == type && a.getInt("componentType") == component && !a.has("sparse")) { "its numbers are packed in a way the app does not read" }
        val one = when (type) { "VEC3" -> 3; "VEC2" -> 2; else -> 1 } * if (component == USHORT) 2 else 4
        val v = json.getJSONArray("bufferViews").getJSONObject(a.getInt("bufferView"))
        require(v.optInt("byteStride", one) == one) { "its numbers are packed in a way the app does not read" }
        return view(json, bin, a.getInt("bufferView")).part(a.optLong("byteOffset", 0L), a.getLong("count") * one)
    }

    private fun view(json: JSONObject, bin: ByteBuffer, index: Int): ByteBuffer {
        val v = json.getJSONArray("bufferViews").getJSONObject(index)
        require(v.optInt("buffer", 0) == 0) { "its numbers lie in another file" }
        return bin.part(v.optLong("byteOffset", 0L), v.getLong("byteLength"))
    }

    private fun ByteBuffer.part(from: Long, bytes: Long): ByteBuffer {
        require(from >= 0 && bytes > 0 && from <= capacity() && bytes <= capacity() - from) { "the file is cut short" }
        val d = duplicate()
        d.position(from.toInt()).limit((from + bytes).toInt())
        return d.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun ByteArray.le() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
}
