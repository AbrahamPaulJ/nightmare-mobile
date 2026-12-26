package com.abrah.nightmare

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.SNAPREF
import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.canvas.snapRefWorkflow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ A character from one picture on MOSS-Image ([MossSnapRef]): the author's file into the engine's, the launch, the cut-out, the way in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MossSnapRefTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val moss = SdSampler.MOSS
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
    private val before = SelectedModel.id

    private fun node(vararg params: Pair<String, String>, wired: Boolean = true) = Node(
        "a", moss.name, params = mapOf("model" to "moss_image_4step", "width" to "512", "height" to "768", *params),
        inputs = if (wired) sources("reference" to "pic") else emptyMap(),
    )

    @Before
    fun clean() {
        MossSnapRef.dir(app).deleteRecursively()
        MossSnapRef.maskFile(app).delete()
    }

    @After
    fun back() {
        clean()
        SelectedModel.set(app, before)
        DeviceProbe.measuredForTest(null)
    }

    // ---- the author's file ------------------------------------------------

    private class T(val name: String, val dtype: String, val shape: List<Int>, val data: ByteArray)

    private fun floats(n: Int, of: (Int) -> Float) =
        ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> repeat(n) { b.putFloat(of(it)) } }.array()

    private fun write(vararg ts: T): File {
        var at = 0
        val head = ts.joinToString(",", "{", "}") { t ->
            val from = at
            at += t.data.size
            "\"${t.name}\":{\"dtype\":\"${t.dtype}\",\"shape\":${t.shape},\"data_offsets\":[$from,$at]}"
        }.toByteArray()
        return File.createTempFile("moss", ".safetensors").apply {
            deleteOnExit()
            outputStream().use { o ->
                o.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(head.size.toLong()).array())
                o.write(head)
                ts.forEach { o.write(it.data) }
            }
        }
    }

    /** Two inputs, three outputs, 128 ranks: A holds 1.0 in its first 64 rows and 2.0 above, B 1.0 in its first 64 columns and 2.0 beside. */
    private fun adapter(): Array<T> {
        val a = ByteArray(128 * 2) { if (it / 2 < 64) 0x38 else 0x40 }
        val b = ByteArray(3 * 128) { if (it % 128 < 64) 0x38 else 0x40 }
        fun pair(p: String) = arrayOf(
            T("$p.A", "F8_E4M3", listOf(128, 2), a), T("$p.A_scale", "F32", listOf(128, 1), floats(128) { if (it == 1) 3f else 1f }),
            T("$p.B", "F8_E4M3", listOf(3, 128), b), T("$p.B_scale", "F32", listOf(3, 1), floats(3) { it + 1f }),
        )
        return arrayOf(
            *pair("read.layers.0.qkv"), *pair("draw.layers.0.q"), *pair("multi.read.layers.0.qkv"),
            T("character.lam", "F32", listOf(1, 2), floats(2) { 0.25f * (it + 1) }), T("lam", "F32", listOf(1, 2), floats(2) { 9f }),
            T("role", "F32", listOf(1, 3), floats(3) { it.toFloat() }), T("multi.lam", "F32", listOf(1, 2), floats(2) { 9f }),
        )
    }

    private fun tensors(f: File): Map<String, Pair<JSONObject, ByteArray>> = RandomAccessFile(f, "r").use { r ->
        val len = ByteBuffer.wrap(ByteArray(8).also(r::readFully)).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        val head = JSONObject(String(ByteArray(len).also(r::readFully)))
        head.keys().asSequence().filter { it != "__metadata__" }.associateWith { n ->
            val t = head.getJSONObject(n)
            val at = t.getJSONArray("data_offsets")
            r.seek(8L + len + at.getLong(0))
            t to ByteArray((at.getLong(1) - at.getLong(0)).toInt()).also(r::readFully)
        }
    }

    /** The same of a file too large for the heap: shape, type and a hash, one tensor at a time. */
    private fun hashes(f: File): Map<String, String> = RandomAccessFile(f, "r").use { r ->
        val len = ByteBuffer.wrap(ByteArray(8).also(r::readFully)).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        val head = JSONObject(String(ByteArray(len).also(r::readFully)))
        val buf = ByteArray(1 shl 20)
        head.keys().asSequence().filter { it != "__metadata__" }.associateWith { n ->
            val t = head.getJSONObject(n)
            val at = t.getJSONArray("data_offsets")
            val sha = java.security.MessageDigest.getInstance("SHA-256")
            r.seek(8L + len + at.getLong(0))
            var left = at.getLong(1) - at.getLong(0)
            while (left > 0) {
                val k = minOf(left, buf.size.toLong()).toInt()
                r.readFully(buf, 0, k)
                sha.update(buf, 0, k)
                left -= k
            }
            "${t.getJSONArray("shape")} ${t.getString("dtype")} ${sha.digest().joinToString("") { "%02x".format(it) }}"
        }
    }

    @Test
    fun `one character's half at 64 ranks, under the engine's names, and nothing else`() {
        val out = File.createTempFile("moss", ".out").apply { deleteOnExit() }
        assertEquals(MossSnapRef.convert(write(*adapter()), out, { _, _ -> }, { false }), out.length())
        val t = tensors(out)
        assertEquals(
            setOf(
                "moss_snapref.read.layers.0.qkv.lora_down", "moss_snapref.read.layers.0.qkv.lora_up", "moss_snapref.draw.layers.0.q.lora_down",
                "moss_snapref.draw.layers.0.q.lora_up", "moss_snapref.lam", "moss_snapref.role",
            ),
            t.keys,
        )
        val (down, a) = t.getValue("moss_snapref.read.layers.0.qkv.lora_down")
        assertEquals("[64,2] BF16", "${down.getJSONArray("shape")} ${down.getString("dtype")}")
        fun at(b: ByteArray, i: Int) = (b[2 * i].toInt() and 0xFF) or ((b[2 * i + 1].toInt() and 0xFF) shl 8)
        // Row 1 has the factor 3; no 2.0 of the ranks above 64 is in it.
        assertEquals(List(128) { if (it / 2 == 1) 0x4040 else 0x3F80 }, List(128) { at(a, it) })
        val (up, b) = t.getValue("moss_snapref.read.layers.0.qkv.lora_up")
        assertEquals("[3,64]", up.getJSONArray("shape").toString())
        assertEquals(List(192) { listOf(0x3F80, 0x4000, 0x4040)[it / 64] }, List(192) { at(b, it) })
        assertArrayEquals("the character's gain, never the style's", floats(2) { 0.25f * (it + 1) }, t.getValue("moss_snapref.lam").second)
        assertEquals("[3]", t.getValue("moss_snapref.role").first.getJSONArray("shape").toString())
    }

    @Test
    fun `another adapter is refused, and a stop is a stop`() {
        val out = File.createTempFile("moss", ".out").apply { deleteOnExit() }
        assertThrows(IOException::class.java) { MossSnapRef.convert(write(T("anima_ref_kv.mode_embed", "F32", listOf(1), floats(1) { 1f })), out, { _, _ -> }, { false }) }
        assertThrows(ModelInstaller.Cancelled::class.java) { MossSnapRef.convert(write(*adapter()), out, { _, _ -> }, { true }) }
    }

    /** ⭐ The author's real file, where it is on this PC, against the one the phone tests ran with (made in Python): every tensor bit for bit. */
    @Test
    fun `the author's file converts to the tensors the phone ran`() {
        val src = File(System.getenv("MOSS_SNAPREF_FP8") ?: "")
        val ran = File(System.getenv("MOSS_SNAPREF_RAN") ?: "")
        assumeTrue(src.isFile && ran.isFile)
        val out = File.createTempFile("moss", ".out")
        try {
            assertEquals(MossSnapRef.BYTES, src.length())
            assertEquals(MossSnapRef.FILE_BYTES, MossSnapRef.convert(src, out, { _, _ -> }, { false }))
            val mine = hashes(out)
            assertEquals(674, mine.size)
            assertEquals(hashes(ran), mine)
        } finally {
            out.delete()
        }
    }

    // ---- the download -----------------------------------------------------

    private val target get() = MossSnapRef.file(app)
    private val half get() = File(target.parentFile, "${target.name}.part")
    private val source get() = File(target.parentFile, "source.part")

    private fun install(free: Int = 1 shl 20, convert: (File, File, (Long, Long) -> Unit, () -> Boolean) -> Long) {
        target.parentFile!!.mkdirs()
        ShadowStatFs.registerStats(target.parentFile!!.absolutePath, 1 shl 20, free, free)
        // The download is whole already, so nothing is asked for.
        source.writeBytes(ByteArray(10))
        Fp8Adapter.install("x", "http://127.0.0.1:1/x", 10, target, 4, {}, { false }, convert)
    }

    @Test
    fun `a conversion that fails leaves no half file and keeps the download`() {
        assertThrows(IOException::class.java) { install { _, made, _, _ -> made.writeBytes(ByteArray(3)); throw IOException("full") } }
        assertEquals(listOf("source.part"), target.parentFile!!.list()!!.toList())
        assertThrows("too short", IOException::class.java) { install { _, made, _, _ -> made.writeBytes(ByteArray(3)); 3 } }
        assertFalse(target.exists() || half.exists())
        install { _, made, _, _ -> made.writeBytes(ByteArray(4)); 4 }
        assertEquals(listOf(target.name), target.parentFile!!.list()!!.toList())
    }

    @Test
    fun `an app that ended while it converted leaves nothing at the next start, and no half file counts as installed`() {
        target.parentFile!!.mkdirs()
        half.writeBytes(ByteArray(5))
        source.writeBytes(ByteArray(6))
        MossSnapRef.refresh(app)
        assertFalse(half.exists() || MossSnapRef.installed)
        assertTrue("the download goes on from here", source.exists())
        sparseFile(target, MossSnapRef.FILE_BYTES)
        assertFalse("without its revision", MossSnapRef.isInstalled(app))
        File(target.parentFile, ".rev").writeText("1")
        assertTrue(MossSnapRef.isInstalled(app))
    }

    @Test
    fun `room for both files is asked for before the download`() {
        var ran = false
        assertThrows(ModelInstaller.NoSpace::class.java) { install(free = 0) { _, _, _, _ -> ran = true; 4 } }
        assertFalse(ran)
    }

    // ---- the node and its launch ------------------------------------------

    @Test
    fun `MOSS takes one picture and a strength that starts at 1,3`() {
        assumeTrue("shut in this version", MossSnapRef.OPEN)
        assertEquals(listOf("reference"), moss.inputs.map { it.name }.filter { it.startsWith("reference") })
        assertEquals("1.3", moss.widgets.single { it.name == SnapRef.STRENGTH }.default)
        assertTrue("no art style and no second character", moss.widgets.none { it.name == SnapRef.TAKES })
        assertFalse(SnapRef.takes(Family.MOSS, inpaint = true))
        assertEquals("1.0", SdSampler.ANIMA_DIT.widgets.single { it.name == SnapRef.STRENGTH }.default)
        // ⚠ What an Anima node left behind is not read here.
        val was = node("ref_takes" to "style").copy(inputs = sources("reference" to "pic", "reference_2" to "pic_2"))
        assertEquals(1, SnapRef.characters(Family.MOSS, false, was))
        assertFalse(SnapRef.style(Family.MOSS, false, was))
    }

    @Test
    fun `a blank strength is 1,3 at the engine, and 1 is said`() {
        assumeTrue("shut in this version", MossSnapRef.OPEN)
        val plain = moss.contextKey(node(wired = false))!!
        for (blank in listOf(null, "", "x", "0", "3")) {
            val key = moss.contextKey(if (blank == null) node() else node("ref_strength" to blank))!!
            assertEquals("$blank", plain.copy(snapRef = 1, npu = true, snapRefStrength = "1.3"), key)
        }
        assertEquals("1", moss.contextKey(node("ref_strength" to "1.0"))!!.snapRefStrength)
        assertEquals("a strength without a picture changes nothing", plain, moss.contextKey(node("ref_strength" to "0.5", wired = false)))
        val env = SnapRef.env(app, 1, "1", family = Family.MOSS)
        assertEquals(
            mapOf(
                "NM_SNAPREF" to MossSnapRef.file(app).absolutePath, "NM_SNAPREF_KEEP" to MossSnapRef.maskFile(app).absolutePath,
                "NM_DIT_NATIVE_EDIT" to "1", "NM_SNAPREF_STRENGTH" to "1",
            ),
            env,
        )
        assertFalse("its strength is in what was read: no mask on a v85 chip", "NM_SNAPREF_MASK" in SnapRef.env(app, 1, "1", arch = 85, family = Family.MOSS))
        assertFalse("Anima's launch is what it was", "NM_SNAPREF_KEEP" in SnapRef.env(app, 1))
    }

    @Test
    fun `keeping the model between pictures needs room for what was read too`() {
        fun needs(n: Int) = DitMemoryPlan.launch(
            null, DitMemoryPlan.Request(ModelCatalog.byId("moss_image_4step")!!, width = 512, height = 768, snapRef = n),
            DitMemoryPlan.Device(79, true, 12L shl 30, 20L shl 30),
        ).keepNeeds!!
        assertEquals(860_000_000L, needs(1) - needs(0))
    }

    // ---- the cut-out ------------------------------------------------------

    private fun picture(w: Int, h: Int, at: (Int, Int) -> Int) =
        Bitmap.createBitmap(IntArray(w * h) { at(it % w, it / w) }, w, h, Bitmap.Config.ARGB_8888)

    @Test
    fun `a transparent picture is its own cut-out, on white, and goes through the same crop`() {
        // The left half is a red character, the right half clear.
        val p = picture(40, 20) { x, _ -> if (x < 20) Color.RED else Color.TRANSPARENT }
        val whole = MossSnapRef.sent(p, null) { it.copy(Bitmap.Config.ARGB_8888, false) }
        assertEquals(Color.RED, whole.picture.getPixel(5, 10))
        assertEquals(Color.WHITE, whole.picture.getPixel(35, 10))
        assertEquals(List(40) { if (it < 20) 255 else 0 }, List(40) { whole.keep!![it].toInt() and 0xFF })
        // The crop box of the node, the middle half: both are cut alike.
        val cut = MossSnapRef.sent(p, null) { SdSampler.referenceRegion(it, mapOf("ref_x" to "0.25", "ref_w" to "0.5"), "reference") }
        assertEquals(cut.picture.width * cut.picture.height, cut.keep!!.size)
        val row = cut.keep!!.copyOfRange(0, cut.picture.width).map { it.toInt() and 0xFF }
        assertTrue("$row", row.first() == 255 && row.last() == 0)
        assertEquals(Color.WHITE, cut.picture.getPixel(cut.picture.width - 1, 0))
    }

    @Test
    fun `a photo is read whole unless this phone cut it before`() {
        val photo = picture(20, 20) { _, _ -> Color.BLUE }
        assertNull(MossSnapRef.sent(photo, null) { it }.keep)
        // Two clear pixels in a corner are no cut-out, and neither is a picture with nothing in it.
        assertNull(MossSnapRef.cutOf(picture(20, 20) { x, y -> if (y == 0 && x < 2) 0 else Color.BLUE }))
        assertNull(MossSnapRef.cutOf(picture(20, 20) { _, _ -> 0 }))
        val matte = com.abrah.nightmare.segment.SegmentModel.alphaBitmap(ByteArray(400) { if (it < 200) -1 else 0 }, 20, 20)
        val sent = MossSnapRef.sent(photo, matte) { it }
        assertEquals(200, sent.keep!!.count { it.toInt() == -1 })
        assertEquals("the photo itself goes as it is", Color.BLUE, sent.picture.getPixel(10, 19))
    }

    @Test
    fun `an automatic cut is made once, for a photo only, and one that found nothing leaves the picture whole`() {
        val store = com.abrah.nightmare.segment.SubjectMatte
        val photo = picture(20, 20) { x, _ -> Color.rgb(1, 2, x) }
        assertFalse("a transparent picture is cut already", MossSnapRef.wantsCut(app, picture(20, 20) { x, _ -> if (x < 10) Color.RED else 0 }))
        assertTrue(MossSnapRef.wantsCut(app, photo))
        assertNull("no remover here: nothing is made", com.abrah.nightmare.segment.Cutout.matteFor(app, photo))
        val nothing = store.put(app, photo, picture(20, 20) { _, _ -> Color.BLACK })
        assertFalse(MossSnapRef.wantsCut(app, photo))
        assertNull(MossSnapRef.sent(photo, nothing) { it }.keep)
    }

    @Test
    fun `the engine finds this picture's cut-out, never the last one's`() {
        val f = MossSnapRef.maskFile(app)
        MossSnapRef.writeMask(f, byteArrayOf(0, -1, 7, 8, 9, 10), 3, 2)
        assertArrayEquals("P5\n3 2\n255\n".toByteArray() + byteArrayOf(0, -1, 7, 8, 9, 10), f.readBytes())
        assertFalse(File(f.parentFile, "${f.name}.part").exists())
        MossSnapRef.writeMask(f, null, 3, 2)
        assertFalse(f.exists())
    }

    // ---- the way in -------------------------------------------------------

    @Test
    fun `an 8 Elite or newer, and Run offers MOSS's own download`() {
        assumeTrue("shut in this version", MossSnapRef.OPEN)
        fun on(arch: Int, soc: String) = SnapRef.runsOn(elite.copy(arch = arch, soc = soc), family = Family.MOSS)
        assertTrue(on(79, "SM8750") && on(81, "SM8850"))
        assertFalse("its smaller map has not run it", on(75, "SM8650") || on(73, "SM8550"))
        fun asks(n: Node = node(), caps: DeviceProbe.Caps = elite, installed: Boolean = false) = SnapRef.asks(Family.MOSS, false, n, caps, installed)
        assertTrue(asks())
        assertFalse(asks(installed = true) || asks(node(wired = false)) || asks(caps = elite.copy(arch = 75, soc = "SM8650")))
        assertFalse(SnapRef.isInstalledFor(app, Family.MOSS, false, node()))
        val tool = HarnessViewModel.MissingModel.Tool(SnapRef.tool(Family.MOSS), SnapRef.label(Family.MOSS))
        assertEquals("snapref-moss-tool", tool.installId)
        assertEquals(MossSnapRef.BYTES, HarnessViewModel(app).missingBytes(tool))
        assertEquals("Anima's stays its own", NeedsDownload.SNAPREF, SnapRef.tool(Family.ANIMA_DIT))
    }

    @Test
    fun `the character flow opens with the selected MOSS model, where the chip runs it`() {
        assumeTrue("shut in this version", MossSnapRef.OPEN)
        val r = RECIPES.single { it.id == SNAPREF }
        val spec = ModelCatalog.byId("moss_image_4step")!!
        SelectedModel.set(app, spec.id)
        DeviceProbe.measuredForTest(elite)
        assertTrue("Use offers it", r.runsOn(spec))
        val g = snapRefWorkflow().graph
        val n = g.byId.getValue("character")
        assertEquals(moss.name, n.type)
        assertEquals(spec.id, n.params["model"])
        assertNotNull(n.inputs["reference"])
        assertFalse("sentences, not Anima's tags", "masterpiece" in g.byId.getValue("prompt").params.getValue("prompt"))
        // An 8 Gen 3: the flow is Anima's, and MOSS's Use does not offer it.
        DeviceProbe.measuredForTest(elite.copy(arch = 75, soc = "SM8650"))
        assertFalse(r.runsOn(spec))
        assertEquals(SdSampler.ANIMA_DIT.name, snapRefWorkflow().graph.byId.getValue("character").type)
    }
}
