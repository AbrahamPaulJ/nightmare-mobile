package com.abrah.nightmare.npu

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendHost
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Graph
import com.abrah.nightmare.GraphRun
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraNotes
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.Node
import com.abrah.nightmare.OpHost
import com.abrah.nightmare.Ops
import com.abrah.nightmare.Source
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.copyWhole
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit A12-5, the second reader's 2, 3, 4 and 8: whole Runs ([HarnessOps.runWorkflow], the node, its frame files) with
 * only the engine stood in for. Every encode fails here, as on a full disk: a folder sits where the MP4 goes.
 */
@RunWith(RobolectricTestRunner::class)
class ClipRunTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val video = File(ctx.cacheDir, "video")
    private val warned = mutableListOf<String>()
    private val seeds = mutableListOf<Long>()
    private val sizes = mutableListOf<Pair<Int, Int>>()
    private val shifts = mutableListOf<Double?>()
    private var onSay: (String) -> Unit = {}
    private var reachable = true
    private var relaunches = 0
    private var onVideo: (raw: File) -> Unit = {}
    private var onSteps: ((Ops.Progress) -> Unit) -> Unit = {}
    /** What the engine answers instead of the [seeds]' newest clip, or null for the clip. */
    private var instead: () -> Ops.Result<Ops.Clip>? = { null }
    /** Frames the engine says it made beyond the ones in its file. */
    private var tooMany = 0
    /** Whether the engine leaves the latents it is asked for: one of interface 113 does, an older one does not. */
    private var leaves: () -> Boolean = { false }
    /** What each request of a clip in parts asked for: from a picture, the latents to leave and to go on from, by the end of their names. */
    private val asked = mutableListOf<String>()

    private val ops = HarnessOps(ctx, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) { onSay(text) } }).apply {
        relaunch = { relaunches++; true }
        host = object : OpHost by BackendHost {
            override suspend fun residentHandles(): Set<String>? = if (reachable) emptySet() else null
            override suspend fun video(
                prompt: String, negative: String, width: Int, height: Int, frames: Int, fps: Int,
                seed: Long, steps: Int, sampleMethod: String, sigmas: List<Double>, tilingArgs: String,
                out: String, startPng: ByteArray?, loras: List<Pair<String, Double>>,
                onProgress: (Ops.Progress) -> Unit, vaeTileSize: Int, controlVideo: String?, refPng: ByteArray?, flowShift: Double?,
                keepLatents: String?, continueLatents: String?,
            ): Ops.Result<Ops.Clip> {
                seeds += seed
                fun end(path: String?) = path?.substringAfterLast('_') ?: "-"
                asked += (if (startPng != null) "picture" else "-") + " " + end(keepLatents) + " " + end(continueLatents)
                continueLatents?.let { assertTrue("$it is there and whole", ClipFrames.latentsWhole(File(it))) }
                shifts += flowShift
                sizes += width to height
                RandomAccessFile(out, "rw").use { it.setLength(20L + frames * width * height * 3L) }
                File(out).let { raw -> File(raw.parentFile, "clip_" + raw.name.replace(".nmv", ".mp4")).mkdirs() }
                val pcm = File("$out.pcm").takeIf { sampleMethod == "euler" }?.apply {
                    writeBytes(ByteBuffer.allocate(20 + 4 * 480).order(ByteOrder.LITTLE_ENDIAN).put("NMA1".toByteArray()).putInt(48000).putInt(1).putLong(480).array())
                }
                instead()?.let { return it }
                onSteps(onProgress)
                onVideo(File(out))
                val left = keepLatents?.takeIf { leaves() }?.also { File(it).writeBytes(latents()) }
                return Ops.Result.Ok(Ops.Clip(out, frames + tooMany, width, height, fps, 1L, audioPath = pcm?.path, latentsPath = left))
            }
        }
    }

    /** A small file of latents, whole by its own header ([ClipFrames.latentsWhole]). */
    private fun latents(): ByteArray = ByteBuffer.allocate(36 + 4 * (2 * 2 * 7 * 24 + 37 * 64)).order(ByteOrder.LITTLE_ENDIAN)
        .put("NMH3".toByteArray()).putInt(1).putInt(2).putInt(2).putInt(7).putInt(24).putInt(37).putInt(22).putInt(24).array()

    @Before @After
    fun clean() {
        video.deleteRecursively()
        BackendProcess.lorasDir(ctx).deleteRecursively()
        RunResume.clear(ctx)
        DeviceProbe.measuredForTest(null)
        process(null)
        BackendProcess.exitForTest(null, null)
    }

    private fun process(p: Process?) = BackendProcess::class.java.getDeclaredField("process").run { isAccessible = true; set(BackendProcess, p) }

    private fun flow(type: String = WanVideoNode.name, params: Map<String, String> = emptyMap()) = Workflow(
        Graph(listOf(
            Node("p", "core.prompt", mapOf("prompt" to "a red fox")),
            Node("v", type, mapOf("seed" to "0", "seconds" to "1", "width" to "480", "height" to "480") + params, mapOf("prompt" to Source("p", "prompt"))),
        )),
        emptyMap(),
    )

    private fun run(w: Workflow = flow(), fresh: Boolean = false): GraphRun = runBlocking {
        warned.clear()
        ops.runWorkflow(w, onWarn = { _, t -> warned += t }, freshNextTime = fresh)
    }

    private fun promised() = warned.any { "frames are kept for a day" in it }

    /**
     * ⭐ The hold on the CPU was one hour for a whole Run, and a clip in parts takes longer: with the screen off the phone slept in the
     * middle of it. ⚠ An engine that hangs says its last step over and over: that is no progress, and the phone may sleep.
     */
    @Test
    fun aLongClipKeepsTheCpuAwakeWhileItMovesAndAHungOneDoesNot() {
        com.abrah.nightmare.RunWakeLock.resetForTest()
        fun minutes(n: Long) = org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(n))
        val held = mutableListOf<Boolean>()
        onSteps = { tell ->
            for (s in 1..3) { minutes(50); tell(Ops.Progress(s, 4, 0L)) }
            minutes(50)
            held += com.abrah.nightmare.RunWakeLock.heldForTest()
            repeat(3) { tell(Ops.Progress(3, 4, 0L)); minutes(5) }
            held += com.abrah.nightmare.RunWakeLock.heldForTest()
        }
        run()
        assertEquals("200 minutes in and moving, then over an hour at one step", listOf(true, false), held)
        assertFalse("given back at the end", com.abrah.nightmare.RunWakeLock.heldForTest())
    }

    @Test
    fun aRunThatStopsBeforeTheClipLeavesItsFramesToTheNext() {
        val first = run()
        assertTrue(first.error, first.failed == 1 || first.error != null)
        assertTrue("$warned", promised())
        assertEquals(1, seeds.size)
        // ⚠ The finishing Run stops before it reaches the clip.
        reachable = false
        assertNotEquals(null, run().error)
        reachable = true
        run()
        assertEquals("the frames were found: nothing was rendered again", 1, seeds.size)
        assertTrue(promised())
    }

    @Test
    fun aClipWithOnlyItsEncodeLeftRestartsNoBackend() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650", ramBytes = 12L shl 30))
        process(ProcessBuilder("java", "-version").start().also { it.waitFor() })
        run()
        val before = relaunches
        run()
        assertEquals("one for the graph's key at most, none for the clip", 1, seeds.size)
        assertTrue("$before then $relaunches", relaunches - before <= 1)
        assertTrue(promised())
    }

    /** ⭐ Clean temp files, or Android, empties the cache while the backend stays up: every later clip failed on an 8 Gen 1. */
    @Test
    fun aClipOnTheGen1FindsItsWorkFolderAfterTheCacheWasCleaned() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450", ramBytes = 12L shl 30))
        val work = File(ctx.cacheDir, "hexanima-wan")
        val there = mutableListOf<Boolean>()
        // Gone again after every request: each part needs it too.
        onVideo = { there += work.isDirectory; work.deleteRecursively() }
        work.deleteRecursively()
        run()
        run(flow(params = mapOf(WanParts.PARTS to "2", "seed" to "5")))
        assertEquals(listOf(true, true, true), there)
    }

    @Test
    fun aSizeTooLargeForTheGen1NamesOneAPersonKnows() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450", ramBytes = 12L shl 30))
        val r = run(flow(params = mapOf("width" to "1280", "height" to "704")))
        assertTrue(r.error, "limit of 832x480 worth of pixels" in r.error.orEmpty())
    }

    /**
     * ⭐ MiniMax H3's two files under one name: the turbo one gets its shift in every request of a clip, whole or in parts, and a clip of
     * its own; FastH3 gets nothing, as before. ⚠ By the file: a request with the other's shift makes a wrong picture and no error.
     */
    @Test
    fun h3sShiftFollowsTheFileThatIsInstalled() {
        val dit = File(ModelCatalog.MINIMAX_H3.dir(ctx).apply { mkdirs() }, "dit.gguf")
        fun put(bytes: Long) {
            dit.delete()
            java.nio.file.Files.newByteChannel(
                dit.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.SPARSE,
            ).use { it.position(bytes - 1).write(ByteBuffer.wrap(byteArrayOf(0))) }
        }
        fun clip(parts: Int) = run(flow(H3Node.name, mapOf(WanParts.PARTS to "$parts", "width" to "384", "height" to "384", "seconds" to "0.9")), fresh = true)
        try {
            put(11_583_540_608L)
            clip(1); clip(2)
            assertEquals(listOf(null, null, null), shifts.toList())
            put(ModelCatalog.H3_TURBO_DIT_BYTES)
            clip(1); clip(2)
            assertEquals("the older file's clip did not answer for the new one", listOf(null, null, null, 6.0, 6.0, 6.0), shifts.toList())
        } finally {
            dit.parentFile!!.deleteRecursively()
        }
    }

    /** A clip in three parts with a random seed, whose engine gives [answer] in part 3; then Run again. The seeds each Run asked for. */
    private fun stoppedInPartThree(answer: () -> Ops.Result<Ops.Clip>): Pair<List<Long>, List<Long>> {
        val w = flow(params = mapOf(WanParts.PARTS to "3"))
        instead = { if (seeds.size == 3) answer() else null }
        run(w)
        val first = seeds.toList()
        firstSaid = warned.toList()
        instead = { null }
        run(w)
        return first to seeds.drop(first.size)
    }

    private var firstSaid = emptyList<String>()

    private fun exited(byApp: Boolean) {
        val p = ProcessBuilder("java", "-version").start().also { it.waitFor() }
        BackendProcess.exitForTest(p, BackendProcess.Exit(if (byApp) 143 else 137, 0L, byApp, System.identityHashCode(p)))
    }

    /** ⭐ Android kills the engine before it kills the app, and only the app's death kept the seed: an hour of parts was made again. */
    @Test
    fun anEngineKilledInPartThreeGoesOnFromPartThree() {
        val (first, second) = stoppedInPartThree { exited(byApp = false); Ops.Result.Err(-1, "EOFException: no message") }
        assertEquals(3, first.size)
        assertEquals("part 3 alone, with its own seed", listOf(first[0] + 2), second)
        assertTrue("$firstSaid", firstSaid.any { "2 of 3 parts are made" in it })
        // ⚠ The clip is whole and waits for its encode; once it is out the next Run rolls again ([ClipFramesTest]).
        assertTrue(promised())
    }

    /** ⭐ The app closed during part 3: the next Run goes on there with the same seed, and a Cancel there still leaves nothing. */
    @Test
    fun anAppClosedInPartThreeGoesOnFromPartThree() {
        fun ended(stop: (kotlinx.coroutines.Job) -> Unit): Pair<List<Long>, List<Long>> {
            com.abrah.nightmare.BackendIdle.resetForTest()
            seeds.clear()
            val w = flow(params = mapOf(WanParts.PARTS to "3"))
            runBlocking {
                val job = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { runCatching { ops.runWorkflow(w) } }
                com.abrah.nightmare.BackendIdle.ownRun(job)
                instead = {
                    if (seeds.size < 3) null else {
                        stop(job)
                        val end = System.nanoTime() + 5_000_000_000L
                        while (job.isActive && System.nanoTime() < end) Thread.sleep(5)
                        Ops.Result.Err(-1, "EOFException: no message")
                    }
                }
                job.join()
            }
            instead = { null }
            val first = seeds.toList()
            run(w)
            return first to seeds.drop(first.size)
        }
        val (first, second) = ended { com.abrah.nightmare.BackendIdle.exited("removed from recents") }
        assertEquals(3, first.size)
        assertEquals("part 3 alone, with its own seed", listOf(first[0] + 2), second)
        clean()
        val (third, fourth) = ended { it.cancel() }
        assertEquals(3, fourth.size)
        assertNotEquals(third[0], fourth[0])
    }

    /** ⚠ An engine this app stopped, and a refusal (the person must change something), begin again with a new seed, as before. */
    @Test
    fun aRefusalOrAStoppedEngineBeginsAgain() {
        val (first, second) = stoppedInPartThree { Ops.Result.Err(200, "generate_video failed") }
        assertEquals(3, second.size)
        assertNotEquals(first[0], second[0])
        clean(); seeds.clear()
        val (third, fourth) = stoppedInPartThree { exited(byApp = true); Ops.Result.Err(-1, "EOFException: no message") }
        assertEquals(3, fourth.size)
        assertNotEquals(third[0], fourth[0])
    }

    /** ⚠ The Run that goes on is cancelled: its kept seed goes with it, as a Cancel's always does. */
    @Test
    fun aCancelAfterTheEngineDiedBeginsAgain() {
        val w = flow(params = mapOf(WanParts.PARTS to "3"))
        instead = { if (seeds.size == 2) { exited(byApp = false); Ops.Result.Err(-1, "EOFException: no message") } else null }
        run(w)
        instead = { throw kotlinx.coroutines.CancellationException("Cancel") }
        runCatching { run(w) }
        assertEquals("the second Run went on at part 2", seeds[0] + 1, seeds[2])
        instead = { null }
        run(w)
        assertEquals(6, seeds.size)
        assertNotEquals(seeds[0], seeds[3])
    }

    /** ⭐ A saved flow may hold a size from before Turbo had a lowest one: Run raises it, in its shape. */
    @Test
    fun aClipSavedAtASmallerSizeIsRaisedAtRun() {
        run(flow(params = mapOf("width" to "320", "height" to "320")))
        run(flow(params = mapOf("width" to "640", "height" to "352")))
        run(flow(params = mapOf("width" to "832", "height" to "480")))
        assertEquals(listOf(480 to 480, 672 to 384, 832 to 480), sizes)
    }

    /** A run whose clip has all its frames when [stop] ends it, before its file is written. */
    private fun stoppedAtTheEncode(stop: (kotlinx.coroutines.Job) -> Unit) = runBlocking {
        val job = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { runCatching { ops.runWorkflow(flow()) } }
        com.abrah.nightmare.BackendIdle.ownRun(job)
        // ⚠ Not in [onVideo]: a run ended while the render still answers never comes to the encode.
        var ended = false
        onSay = { if (!ended && it.endsWith("Encoding")) {
            stop(job)
            val end = System.nanoTime() + 5_000_000_000L
            while (job.isActive && System.nanoTime() < end) Thread.sleep(5)
            ended = !job.isActive
        } }
        job.join()
        onSay = {}
        assertTrue("ended at the encode", ended)
    }

    /** ⭐ Closing the app is an interruption: minutes of frames wait for the next Run. A person's own Cancel lets them go. */
    @Test
    fun theAppClosedAtTheEncodeKeepsTheFrames() {
        com.abrah.nightmare.BackendIdle.resetForTest()
        stoppedAtTheEncode { com.abrah.nightmare.BackendIdle.exited("removed from recents") }
        assertEquals("the frames and what vouches for them", 2, video.list().orEmpty().count { it.endsWith(".nmv") || it.endsWith(".parts") })
        assertFalse("over with that run", com.abrah.nightmare.BackendIdle.closedRun)
        run()
        assertEquals("straight to the encode, with the seed it rolled", 1, seeds.size)
    }

    @Test
    fun aCancelAtTheEncodeKeepsNothing() {
        com.abrah.nightmare.BackendIdle.resetForTest()
        stoppedAtTheEncode { it.cancel() }
        assertEquals(emptyList<String>(), video.list().orEmpty().filter { it.endsWith(".nmv") || it.endsWith(".parts") })
        run()
        assertEquals(2, seeds.size)
    }

    @Test
    fun aBatchOverSeedsPromisesNothingAndKeepsNoFrames() {
        run(flow(params = mapOf("seed" to "77")), fresh = true)
        assertFalse("$warned", promised())
        assertEquals(emptyList<String>(), video.list().orEmpty().filter { it.endsWith(".nmv") || it.endsWith(".parts") })
        // A typed seed on a plain Run comes back by itself: promised.
        run(flow(params = mapOf("seed" to "77")))
        assertTrue(promised())
        run(flow(params = mapOf("seed" to "77")))
        assertEquals(listOf(77L, 77L), seeds)
    }

    /** ⚠ An empty or unreadable marker (a full disk) is no resume point: no promise. */
    @Test
    fun aMarkerThatCouldNotBeWrittenPromisesNothing() {
        onVideo = { raw -> File(raw.path.replace(".nmv", ".parts")).mkdirs() }
        run()
        assertFalse("$warned", promised())
    }

    /** ⚠ The parts' sound is joined after the last part and before the encode: a full disk there lost the seeds. */
    @Test
    fun aFailureJoiningThePartsSoundKeepsTheClip() {
        leaves = { true }
        onVideo = { raw -> File(raw.parentFile, raw.name.replace(Regex("_p\\d+\\.nmv"), ".nmv.pcm")).mkdirs() }
        val w = flow(H3Node.name, mapOf(WanParts.PARTS to "2", "width" to "384", "height" to "384", "seconds" to "0.9"))
        val r = run(w)
        assertEquals(r.error, 2, seeds.size)
        assertTrue("${r.error} $warned", promised())
        run(w)
        assertEquals(2, seeds.size)
    }

    /** MiniMax H3 in three parts of 22 frames; every frame of the engine is one value, 10 for part 1's first one, 11 for its second, 60 for part 2's. */
    private fun h3InThree(vararg params: Pair<String, String>): Workflow {
        onVideo = { raw ->
            val part = Regex("_p(\\d+)\\.nmv").find(raw.name)!!.groupValues[1].toInt()
            val bytes = 384 * 384 * 3
            RandomAccessFile(raw, "rw").use { f ->
                for (k in 0 until 22) { f.seek(20 + k.toLong() * bytes); f.write(ByteArray(bytes) { (10 + 50 * part + k).toByte() }) }
            }
        }
        return flow(H3Node.name, mapOf(WanParts.PARTS to "3", "width" to "384", "height" to "384", "seconds" to "0.9") + params)
    }

    private fun files(ending: String) = video.listFiles().orEmpty().filter { it.name.endsWith(ending) }

    /** The value of each frame in the kept film. */
    private fun film(): List<Int> {
        val raw = files(".nmv").single()
        val bytes = 384 * 384 * 3L
        return RandomAccessFile(raw, "r").use { f -> List(((f.length() - 20) / bytes).toInt()) { k -> f.seek(20 + k * bytes); f.read() } }
    }

    /** ⭐⭐ An engine that leaves latents: the next part goes on from them, shows its frames from the sixth on and takes no picture. */
    @Test
    fun h3sPartsGoOnFromLatents() {
        leaves = { true }
        val r = run(h3InThree())
        assertEquals("${r.error}", listOf("- p1.lat -", "- p2.lat p1.lat", "- - p2.lat"), asked)
        assertEquals((10..31) + (65..81) + (115..131), film())
        assertEquals("3 56 3", files(".parts").single().readText())
        assertEquals("the latents went with the last part", emptyList<File>(), files(".lat"))
        assertTrue("Info does not name Keep colours", com.abrah.nightmare.RunFacts.snapshot().parts.last().partsWentOn)
        assertTrue("$warned", promised())
    }

    /** ⭐ An engine that leaves none: the film as it always was, a picture for each later part and one frame less, and its own name. */
    @Test
    fun h3sPartsOnAnOlderEngineAreJoinedAsBefore() {
        run(h3InThree(WanParts.KEEP_COLOURS to "false"))
        assertEquals(listOf("- p1.lat -", "picture - -", "picture - -"), asked)
        assertEquals((10..31) + (61..81) + (111..131), film())
        assertEquals("3 64", files(".parts").single().readText())
        assertFalse(com.abrah.nightmare.RunFacts.snapshot().parts.last().partsWentOn)
    }

    /** The engine is killed in part 3 of three; [between] happens; Run again. What the second Run asked for. */
    private fun h3KilledInPartThree(between: () -> Unit): List<String> {
        val w = h3InThree()
        instead = { if (seeds.size == 3) { exited(byApp = false); Ops.Result.Err(-1, "EOFException: no message") } else null }
        run(w)
        assertTrue("$warned", warned.any { "2 of 3 parts are made" in it })
        instead = { null }
        between()
        run(w)
        assertEquals("with the seeds it had", List(3) { seeds[0] + it }.takeLast(seeds.size - 3), seeds.drop(3))
        return asked.drop(3)
    }

    @Test
    fun aStoppedFilmGoesOnFromTheLatentsOfItsLastPart() {
        leaves = { true }
        val again = h3KilledInPartThree {
            assertEquals("2 39 2", files(".parts").single().readText())
            assertEquals(listOf("p2.lat"), files(".lat").map { it.name.substringAfterLast('_') })
        }
        assertEquals(listOf("- - p2.lat"), again)
        assertEquals((10..31) + (65..81) + (115..131), film())
    }

    /** ⚠⚠ Never joined the old way in the middle: without whole latents the film is made from the start. */
    @Test
    fun aStoppedFilmWithoutItsLatentsStartsOver() {
        leaves = { true }
        val again = h3KilledInPartThree { files(".lat").single().let { it.writeBytes(it.readBytes().copyOf(1000)) } }
        assertEquals(listOf("- p1.lat -", "- p2.lat p1.lat", "- - p2.lat"), again)
        assertEquals((10..31) + (65..81) + (115..131), film())
    }

    /** ⭐ A film begun with an older engine is finished its own way after the update. */
    @Test
    fun aFilmBegunTheOldWayIsFinishedThatWay() {
        val again = h3KilledInPartThree { leaves = { true } }
        assertEquals(listOf("picture - -"), again)
        assertEquals("3 64", files(".parts").single().readText())
    }

    /** ⚠ A full disk after part 2: the part is not counted, and Run again makes it once more. */
    @Test
    fun aPartWhoseLatentsWereNotKeptIsMadeAgain() {
        leaves = { seeds.size != 2 }
        val w = h3InThree()
        val r = run(w)
        assertEquals("${r.error}", 2, seeds.size)
        assertTrue("$warned", warned.any { "1 of 3 parts are made" in it })
        assertEquals("1 22 1", files(".parts").single().readText())
        run(w)
        assertEquals(listOf("- p2.lat p1.lat", "- - p2.lat"), asked.drop(2))
        assertEquals((10..31) + (65..81) + (115..131), film())
    }

    /** ⭐ Audit A05-4: the first render rewrites an F32 LoRA in place; the same file downloaded again is still the same one. */
    @Test
    fun aLoraRewrittenByARenderKeepsItsNoteWhenItComesBack() {
        val dir = BackendProcess.lorasDir(ctx).apply { mkdirs() }
        val f = File(dir, "style.safetensors")
        fun file(fill: Byte): ByteArray {
            val json = """{"a.lora_down.weight":{"dtype":"F32","shape":[2,2],"data_offsets":[0,16]}}""".toByteArray()
            return ByteBuffer.allocate(8 + json.size + 16).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).put(json).put(ByteArray(16) { fill }).array()
        }
        fun land(b: ByteArray) { val was = LoraLibrary.held(ctx, f); copyWhole(f) { b.inputStream() }; LoraLibrary.landed(ctx, f, was) }
        land(file(1))
        LoraNotes.write(dir, f.name, "my trigger")
        run(flow(params = mapOf(com.abrah.nightmare.SdSampler.LORAS to "style.safetensors@0.8")))
        assertFalse("the render rewrote it", f.readBytes().contentEquals(file(1)))
        // The same file over it, without a Delete.
        land(file(1))
        assertEquals("my trigger", LoraNotes.read(dir)[f.name])
        run(flow(params = mapOf(com.abrah.nightmare.SdSampler.LORAS to "style.safetensors@0.8", "seconds" to "2")))
        LoraLibrary.leaving(ctx, f); f.delete()
        land(file(1))
        assertEquals("after a Delete too", "my trigger", LoraNotes.read(dir)[f.name])
        // ⚠ After a render rewrote it once more: what the rewrite carries over is what tells the two apart.
        run(flow(params = mapOf(com.abrah.nightmare.SdSampler.LORAS to "style.safetensors@0.8", "seconds" to "3")))
        land(file(2))
        assertEquals("another file starts clean", null, LoraNotes.read(dir)[f.name])
    }

    /** A flow of one part, from a photo or from words, whose engine writes a clip that gets darker frame by frame. */
    private fun darkening(picture: Boolean, vararg params: Pair<String, String>): Workflow {
        onVideo = { raw ->
            val bytes = 480 * 480 * 3
            RandomAccessFile(raw, "rw").use { f ->
                for (k in 0 until ((f.length() - 20) / bytes).toInt()) {
                    f.seek(20 + k.toLong() * bytes)
                    f.write(ByteArray(bytes) { i -> (150 - k + (i / 3) % 17).toByte() })
                }
            }
        }
        val w = flow(params = mapOf("seed" to "5") + params)
        if (!picture) return w
        val photo = File(ctx.filesDir, "start.png")
        photo.outputStream().use { android.graphics.Bitmap.createBitmap(480, 480, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return w.copy(graph = Graph(w.graph.nodes.map { if (it.id == "v") it.copy(inputs = it.inputs + ("image" to Source("i", "image"))) else it } +
            Node("i", com.abrah.nightmare.LoadImageNode.name, mapOf("uri" to photo.path))))
    }

    /** The mean of the kept frame file's first and last frame. */
    private fun ends(): Pair<Float, Float> {
        val raw = video.listFiles().orEmpty().single { it.name.endsWith(".nmv") }
        val buf = ByteArray(480 * 480 * 3)
        return RandomAccessFile(raw, "r").use { f ->
            fun mean(at: Long): Float { f.seek(at); f.readFully(buf); return WanParts.stats(buf, 1).mean[1] }
            mean(20) to mean(raw.length() - buf.size)
        }
    }

    /** ⭐ One part from a picture ends in its first frame's colours, and a second Run that finds the frames does not hold them again. */
    @Test
    fun aPartFromAPictureIsHeldOnce() {
        val w = darkening(picture = true)
        run(w)
        assertEquals("$warned", 1, seeds.size)
        val (first, last) = ends()
        assertEquals(first, last, 3f)
        assertEquals(true, com.abrah.nightmare.RunFacts.snapshot().parts.last().coloursHeld)
        val made = video.listFiles().orEmpty().single { it.name.endsWith(".nmv") }.readBytes()
        run(w)
        assertEquals("the frames were found", 1, seeds.size)
        assertTrue(made.contentEquals(video.listFiles().orEmpty().single { it.name.endsWith(".nmv") }.readBytes()))
    }

    @Test
    fun aPartFromAPictureWithTheSwitchOffIsTheModelsOwn() {
        run(darkening(picture = true, WanParts.KEEP_COLOURS to "false"))
        val (first, last) = ends()
        assertTrue("$first to $last", first - last > 20)
        assertEquals(false, com.abrah.nightmare.RunFacts.snapshot().parts.last().coloursHeld)
    }

    @Test
    fun aPartFromWordsIsTheModelsOwn() {
        run(darkening(picture = false))
        val (first, last) = ends()
        assertTrue("$first to $last", first - last > 20)
        assertEquals(null, com.abrah.nightmare.RunFacts.snapshot().parts.last().coloursHeld)
    }

    /** ⚠⚠ A hold that stopped half way leaves neither frames nor the marker that vouches for them: the next Run renders again. */
    @Test
    fun aHoldThatFailsLeavesNothingBehind() {
        val w = darkening(picture = true)
        tooMany = 1
        val r = run(w)
        assertTrue(r.error, r.failed == 1 || r.error != null)
        assertFalse("$warned", promised())
        assertEquals(emptyList<String>(), video.list().orEmpty().filter { it.endsWith(".nmv") || it.endsWith(".parts") })
        tooMany = 0
        run(w)
        assertEquals("rendered again", 2, seeds.size)
        val (first, last) = ends()
        assertEquals("and held", first, last, 3f)
    }

    /** ⚠ Held and not held are two clips: the switch turned off must not find the held frames. */
    @Test
    fun theSwitchMakesAnotherClip() {
        run(darkening(picture = true))
        run(darkening(picture = true, WanParts.KEEP_COLOURS to "false"))
        assertEquals(2, seeds.size)
        assertEquals(2, video.list().orEmpty().count { it.endsWith(".nmv") })
    }

    /** ⚠ Both in-place rewriters, wherever they are called: one outside [LoraLibrary.rewriting] loses notes again. */
    @Test
    fun everyInPlaceRewriteKeepsTheMark() {
        val calls = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { it.readLines() }
            .filter { Regex("Lora(Clean|Kohya)\\.ensure\\(").containsMatchIn(it) }.toList()
        assertEquals(4, calls.size)
        assertTrue("$calls", calls.all { "rewriting" in it })
    }

    /** A clip in three parts, cancelled in part 3. What is left of its frames, their marker, sound and latents. */
    private fun cancelledInPartThree(w: Workflow): List<String> {
        instead = { if (seeds.size == 3) throw kotlinx.coroutines.CancellationException("Cancel") else null }
        runCatching { run(w) }
        instead = { null }
        assertEquals("cancelled in part 3", 3, seeds.size)
        return video.list().orEmpty().filter { it.startsWith("wan_") }
    }

    /** ⭐ Gigabytes of finished parts stayed after a Cancel, under a seed no Run asks for again. */
    @Test
    fun aCancelBetweenPartsOfARolledSeedLeavesNothing() {
        assertEquals(emptyList<String>(), cancelledInPartThree(flow(params = mapOf(WanParts.PARTS to "3"))))
        seeds.clear()
        leaves = { true }
        assertEquals("MiniMax H3 has sound and latents too", emptyList<String>(), cancelledInPartThree(h3InThree()))
    }

    /** ⚠ With a typed seed the next Run goes on after the finished parts, as it did. */
    @Test
    fun aCancelBetweenPartsOfATypedSeedKeepsThem() {
        val w = flow(params = mapOf(WanParts.PARTS to "3", "seed" to "77"))
        assertTrue(cancelledInPartThree(w).any { it.endsWith(".parts") })
        run(w)
        assertEquals("part 3 alone", listOf(77L, 78L, 79L, 79L), seeds)
    }

    /** ⚠ A seed another caller gave is not this run's to call lost. */
    @Test
    fun aGivenSeedIsNotARolledOne() {
        RunResume.begun(ctx, "k", mapOf("v" to 5, "w" to 6), emptyMap(), carriesOn = true, resumable = false, given = setOf("v"))
        assertFalse(RunResume.isRolled("v"))
        assertTrue(RunResume.isRolled("w"))
        RunResume.ended(ctx, "k", mapOf("v" to 5, "w" to 6))
        assertFalse(RunResume.isRolled("w"))
    }
}
