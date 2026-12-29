package com.abrah.nightmare

import org.json.JSONObject
import org.junit.Assert.assertEquals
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

/** ⭐ [AnimaPosePack] against `pack.py` itself: a small made-up pair of nets, packed by both. */
@RunWith(RobolectricTestRunner::class)
class AnimaPosePackTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun res(name: String) = javaClass.getResourceAsStream("/anima-pose/$name")!!.readBytes()
    private fun file(name: String) = tmp.newFile(name).apply { writeBytes(res(name)) }

    private class Read(bytes: ByteArray) {
        private val n = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        val head = String(bytes, 8, n)
        val names = JSONObject(head).let { h -> h.keys().asSequence().filter { it != "__metadata__" }.associateWith { h.getJSONObject(it).getJSONArray("data_offsets") } }
        private val body = ByteBuffer.wrap(bytes, 8 + n, bytes.size - 8 - n).slice()
        fun bytes(name: String) = ByteArray(names[name]!!.getInt(1) - names[name]!!.getInt(0)).also { b -> body.duplicate().run { position(names[name]!!.getInt(0)); get(b) } }
    }

    /** ⚠ Sums of floats may end one step beside numpy's; everything else is the same to the byte, the header first of all. */
    private fun compare(made: ByteArray, theirs: ByteArray) {
        val a = Read(made); val b = Read(theirs)
        assertEquals(b.head, a.head)
        assertEquals(theirs.size, made.size)
        var sums = 0
        for (name in b.names.keys) {
            val x = a.bytes(name); val y = b.bytes(name)
            if (x.contentEquals(y)) continue
            assertTrue(name, ".cross." in name || Regex("film_[agb]\\.bias").containsMatchIn(name))
            sums++
            val half = ".cross.weight" in name
            val p = ByteBuffer.wrap(x).order(ByteOrder.LITTLE_ENDIAN); val q = ByteBuffer.wrap(y).order(ByteOrder.LITTLE_ENDIAN)
            if (half) while (p.hasRemaining()) { val u = p.short.toInt(); val v = q.short.toInt(); assertTrue("$name: $u, $v", Math.abs(u - v) <= 1) }
            // ⚠ A sum that nearly cancels has few right digits in float32, in numpy's as here: judged against the tensor's size.
            else {
                val u = FloatArray(x.size / 4).also { p.asFloatBuffer().get(it) }; val v = FloatArray(y.size / 4).also { q.asFloatBuffer().get(it) }
                val most = v.maxOf { Math.abs(it) }
                for (i in u.indices) assertTrue("$name: ${u[i]}, ${v[i]}", Math.abs(u[i] - v[i]) <= 1e-6f * most)
            }
        }
        println("AnimaPosePackTest: ${b.names.size} tensors, $sums of them sums that end beside numpy's")
    }

    @Test
    fun theSameFileAsPackPy() {
        val out = tmp.newFile("out")
        val wrote = AnimaPosePack.pack(file("scene.safetensors"), file("pose.safetensors"), out)
        assertEquals(out.length(), wrote)
        compare(out.readBytes(), res("both.safetensors"))
    }

    @Test
    fun andOfThePoseNetAlone() {
        val out = tmp.newFile("out")
        AnimaPosePack.pack(null, file("pose.safetensors"), out)
        compare(out.readBytes(), res("pose-alone.safetensors"))
    }

    /** ⭐ …and of the scene net alone, whose file the engine reads by the same names, slot 0. */
    @Test
    fun andOfTheSceneNetAlone() {
        val out = tmp.newFile("out")
        AnimaPosePack.pack(file("scene.safetensors"), null, out)
        compare(out.readBytes(), res("scene-alone.safetensors"))
    }

    @Test
    fun halvesRoundAsNumpys() {
        val x = ByteBuffer.wrap(res("half-in.dat")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val y = ByteBuffer.wrap(res("half-out.dat")).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        while (x.hasRemaining()) { val v = x.get(); assertEquals("$v", y.get().toInt() and 0xFFFF, AnimaPosePack.half(v)) }
    }

    @Test
    fun aStoppedOneAndAWrongFileSaySo() {
        val a = file("scene.safetensors"); val b = file("pose.safetensors")
        assertThrows(ModelInstaller.Cancelled::class.java) { AnimaPosePack.pack(a, b, File(tmp.root, "x"), isCancelled = { true }) }
        assertThrows(java.io.IOException::class.java) { AnimaPosePack.pack(tmp.newFile("junk").apply { writeText("<html>not found</html>") }, b, File(tmp.root, "x")) }
    }

}
