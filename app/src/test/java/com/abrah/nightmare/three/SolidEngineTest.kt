package com.abrah.nightmare.three

import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.Ops
import com.abrah.nightmare.R
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Image to 3D's program and what becomes of a run when it is cancelled, killed, silent or without room ([SolidEngine.drive]). */
class SolidEngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** A program that says what [body] says and gives the exit code it returns; [destroy] ends it in the middle, as a signal does. */
    internal class Program(private val body: Program.() -> Int) : Process() {
        private val said = PipedOutputStream()
        private val stdout = PipedInputStream(said, 1 shl 16)
        private val told = PipedOutputStream()
        private val stdin: BufferedReader = PipedInputStream(told).bufferedReader()
        private val over = CountDownLatch(1)
        @Volatile private var code = 0
        @Volatile var killed = false
        private val t = thread(isDaemon = true) {
            code = try { body() } catch (_: Exception) { 143 }
            runCatching { said.close() }
            over.countDown()
        }

        fun say(line: String) { said.write((line + "\n").toByteArray()); said.flush() }
        fun answer(): String? = stdin.readLine()
        fun go(): Boolean = answer() == "go"
        override fun destroy() { killed = true; t.interrupt() }
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = "".byteInputStream()
        override fun getOutputStream(): OutputStream = told
        override fun exitValue(): Int = if (over.count == 0L) code else throw IllegalThreadStateException()
        override fun waitFor(): Int { over.await(); return code }
    }

    private val out by lazy { File(tmp.root, "model.glb") }
    private val seen = mutableListOf<Triple<String?, Int, Int>>()
    private val stretches = mutableListOf<Pair<Long, Long>>()
    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val free = AtomicLong(8_000_000_000L)

    private fun run(room: Long = 200, silent: Long = 60_000, stuck: Long = 60_000, unit: Map<String, String> = emptyMap(), program: Program): SolidEngine.Made = runBlocking {
        withTimeout(20_000) { withContext(Dispatchers.IO) { drive(program, room, silent, stuck, unit) } }
    }

    private suspend fun drive(program: Program, room: Long = 200, silent: Long = 60_000, stuck: Long = 60_000, unit: Map<String, String> = emptyMap()) = SolidEngine.drive(
        { program }, out, { free.get() }, { log += it }, { p: Ops.Progress -> seen += Triple(p.phase, p.step, p.total) },
        onStretch = { lasts, rest -> stretches += lasts to rest }, roomWaitMs = room, silentMs = silent, stuckMs = stuck, end = { it.destroy(); it.waitFor(5, TimeUnit.SECONDS) }, unit = unit, text = { id, args -> if (id == R.string.solid_needs_memory) "needs ${args.toList()}" else "text $id" },
    )

    private fun failure(room: Long = 200, silent: Long = 60_000, stuck: Long = 60_000, unit: Map<String, String> = emptyMap(), program: Program): String =
        runCatching { run(room, silent, stuck, unit, program) }.exceptionOrNull().let { assertTrue("$it", it is IllegalStateException); it!!.message!! }

    private fun Program.whole(): Int {
        say("a line of the log")
        say("@3d start version=1 stages=8")
        say("@3d stage 2/8 form need=1700 steps=2")
        if (!go()) return 3
        say("@3d step 1/2 seconds=4"); say("@3d alive"); say("@3d step 2/2 seconds=8"); say("@3d end 2/8 seconds=8")
        say("@3d stage 3/8 form_decode need=1700 steps=0")
        if (!go()) return 3
        out.writeBytes("glTF0123".toByteArray())
        say("@3d done triangles=138870 bytes=8 seconds=9 file=/a folder/model.glb")
        return 0
    }

    @Test
    fun aWholeRunShowsItsStagesAndGivesTheObject() {
        val made = run(program = Program { whole() })
        assertEquals(138870, made.triangles)
        assertEquals(listOf(Triple("finding the rough form", 0, 2), Triple("finding the rough form", 1, 2), Triple("finding the rough form", 2, 2), Triple("finding the rough form", 0, 0)), seen)
        assertTrue("the log has every line", "a line of the log" in log && log.any { it.startsWith("@3d done") } && log.last().startsWith("[trellis-cli exited 0"))
    }

    /** ⭐ Above 512 the shape comes in three parts: neither its count nor its share of the bar starts again. */
    @Test
    fun aStageInPartsGoesOnWhereItStands() {
        run(program = Program {
            say("@3d stage 4/8 shape need=1700 steps=8"); go(); for (i in 1..4) say("@3d step $i/8 seconds=$i")
            say("@3d stage 4/8 shape need=1900 steps=8"); go(); say("@3d step 4/8 seconds=0")
            say("@3d stage 4/8 shape need=2100 steps=8"); go(); for (i in 4..8) say("@3d step $i/8 seconds=$i")
            say("@3d stage 5/8 shape_decode need=2200 steps=0"); go()
            out.writeBytes("glTF0123".toByteArray())
            say("@3d done triangles=138870 bytes=8 seconds=9 file=x"); 0
        })
        val counts = seen.filter { it.third == 8 }.map { it.second }
        assertEquals("never backwards", counts.sorted(), counts)
        assertEquals(0 to 8, counts.first() to counts.last())
        assertEquals("one share for the shape, one for its decoder", listOf(SolidLine.shareOf("shape"), SolidLine.shareOf("shape_decode")), stretches)
    }

    /** ⚠ The first song engine with this fault lost every finished song (TG-017). */
    @Test
    fun anObjectThatIsFinishedIsKeptWhateverTheProgramDoesWhileClosing() {
        assertEquals(138870, run(program = Program { whole(); 139 }).triangles)
    }

    @Test
    fun aCancelEndsTheProgram() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val p = Program { say("@3d stage 2/8 form need=1700 steps=12"); go(); started.complete(Unit); Thread.sleep(60_000); 0 }
        val run = async(Dispatchers.IO) { drive(p) }
        withTimeout(5_000) { started.await() }
        run.cancel()
        assertTrue(withTimeout(5_000) { runCatching { run.await() }.exceptionOrNull() } is CancellationException)
        assertTrue(p.killed); assertFalse(p.isAlive)
    }

    /** ⚠ Nothing may be loaded before the answer: the program was never told to go. */
    @Test
    fun aStageWithoutRoomIsNotLoaded() {
        free.set(2_000_000_000L)
        var went = false
        val p = Program { say("@3d stage 5/8 shape_decode need=2200 steps=0"); went = go(); 0 }
        val said = failure(program = p)
        assertEquals("needs ${listOf(Trellis.LABEL, "3.3", "2.0")}", said)
        assertTrue(p.killed); assertFalse(went)
    }

    /** ⭐ The engine paints a nearly black object once more. ⚠ The first painting is there by then: no room for the second never loses the object. */
    @Test
    fun aSecondColouringWithoutRoomKeepsTheFirst() {
        fun painted(freeThen: Long): Pair<List<String?>, Int> {
            free.set(8_000_000_000L)
            val answers = mutableListOf<String?>()
            val made = run(program = Program {
                say("@3d stage 7/8 colour_decode need=2400 steps=0"); answers += answer(); say("@3d end 7/8 seconds=9")
                free.set(freeThen)
                say("@3d stage 6/8 colour need=1900 steps=12 again=1"); answers += answer()
                if (answers.last() == "go") say("@3d step 1/12 seconds=3")
                free.set(8_000_000_000L)
                say("@3d stage 8/8 mesh need=1000 steps=0"); answers += answer()
                out.writeBytes("glTF0123".toByteArray())
                say("@3d done triangles=138870 bytes=8 seconds=9 file=x"); 0
            })
            return answers to made.triangles
        }
        assertEquals(listOf("go", "no", "go") to 138870, painted(freeThen = 2_000_000_000L))
        assertTrue("the log says why", log.any { it.startsWith("[no second colouring: TRELLIS.2 needs 3.0 GB") })
        seen.clear()
        assertEquals(listOf("go", "go", "go") to 138870, painted(freeThen = 8_000_000_000L))
        assertTrue("its steps are counted from the start again", Triple("adding the colours", 0, 12) in seen && Triple("adding the colours", 1, 12) in seen)
    }

    /** The stage before it, or a picture model, gives its memory back over a few seconds. */
    @Test
    fun aStageWaitsForMemoryThatIsStillComingBack() {
        free.set(2_000_000_000L)
        thread(isDaemon = true) { Thread.sleep(300); free.set(6_000_000_000L) }
        assertEquals(138870, run(room = 10_000, program = Program { whole() }).triangles)
    }

    @Test
    fun aKilledProgramIsToldByItsMemory() {
        val dies = { Program { say("@3d stage 7/8 colour_decode need=2400 steps=0"); go(); free.set(400_000_000L); Thread.sleep(900); 137 } }
        assertEquals("text ${R.string.solid_ended_memory}", failure(program = dies()))
        free.set(8_000_000_000L)
        val crash = failure(program = Program { say("@3d stage 1/8 look need=1500 steps=0"); go(); say("GGML_ASSERT here"); 134 })
        assertEquals("text ${R.string.solid_stopped}", crash)
        assertTrue("$log", "GGML_ASSERT here" in log && log.any { "exited 134" in it })
    }

    @Test
    fun itsOwnReasonIsSaid() {
        assertEquals("text ${R.string.solid_no_memory}", failure(program = Program { say("@3d error memory need 1600 MB, 900 MB free"); 1 }))
        assertTrue("$log", log.any { "need 1600 MB" in it })
        assertEquals("text ${R.string.solid_update_app}", failure(program = Program { say("@3d start version=2 stages=8"); 0 }))
    }

    @Test
    fun oneThatSaysNothingOrGetsNowhereIsEnded() {
        val mute = Program { Thread.sleep(60_000); 0 }
        assertEquals("text ${R.string.solid_no_answer}", failure(silent = 600, program = mute))
        assertTrue(mute.killed)
        val lost = Program { while (!killed) { say("@3d alive"); Thread.sleep(50) }; 143 }
        assertEquals("text ${R.string.solid_no_answer}", failure(stuck = 600, program = lost))
        assertTrue(lost.killed)
    }

    @Test
    fun aFileThatIsNotWholeIsNoObject() {
        val said = failure(program = Program { out.writeBytes("glTF".toByteArray()); say("@3d done triangles=5 bytes=8 seconds=9 file=x"); 0 })
        assertEquals("text ${R.string.solid_storage_full}", said)
        assertTrue("$log", log.any { "4 of 8 bytes" in it })
        val none = failure(program = Program { out.writeBytes("glTF0123".toByteArray()); say("@3d done triangles=0 bytes=8 seconds=9 file=x"); 0 })
        assertEquals("text ${R.string.solid_empty}", none)
    }

    private fun Program.empty(vararg tests: String): Int {
        tests.forEach { say("ggml-hex: HTP0 $it") }
        say("@3d error empty no object came out of the picture"); return 1
    }

    /** ⭐ A phone whose NPU computed wrongly is not told to take another picture. */
    @Test
    fun anEmptyFormIsThePicturesFaultOnlyWhereTheNpuIsRight() {
        assertEquals("text ${R.string.solid_empty}", failure(program = Program { empty("HMX self-test: ok, rel-err 0.0021") }))
        assertEquals("text ${R.string.solid_npu_wrong}", failure(program = Program { empty("HMX self-test: FAILED (no answer)") }, unit = none))
    }

    private val int8 = BackendProcess.matrixUnit(int8 = true)
    private val none = BackendProcess.matrixUnit(int8 = false)

    /** What the program is started on when its self-tests say [tests] in turn, and what of it is remembered. */
    private fun launches(vararg tests: String, int8Left: Boolean = true): Pair<List<Map<String, String>>, List<Boolean>> = runBlocking {
        val launched = mutableListOf<Map<String, String>>()
        val kept = mutableListOf<Boolean>()
        val made = withTimeout(20_000) {
            withContext(Dispatchers.IO) {
                SolidEngine.onUnits(emptyMap(), { int8Left }, { kept += it.remember }) { unit ->
                    launched += unit
                    val n = launched.size
                    drive(
                        Program {
                            tests.getOrNull(n - 1)?.let { say("ggml-hex: HTP0 $it"); Thread.sleep(60_000) }
                            out.writeBytes("glTF0123".toByteArray()); say("@3d done triangles=5 bytes=8 seconds=9 file=x"); 0
                        },
                        unit = unit,
                    )
                }
            }
        }
        assertEquals(5, made.triangles)
        launched to kept
    }

    /** ⭐ The engine's word against the unit it was launched on ends the run, and the launch after it is on the next one. */
    @Test
    fun aFailedSelfTestStartsItAgainOnTheNextUnit() {
        val wrong = "HMX self-test: WRONG (zeros), rel-err 1.0000"
        assertEquals(listOf(emptyMap(), int8) to listOf(true), launches(wrong))
        assertEquals(listOf(emptyMap(), none) to listOf(true), launches(wrong, int8Left = false))
        assertEquals(listOf(emptyMap(), int8, none) to listOf(true, true), launches(wrong, "HMX int8 self-test: WRONG, rel-err 0.5000"))
        // May be this moment's memory: another unit for this run, and nothing is remembered.
        assertEquals(listOf(emptyMap(), int8, none) to listOf(false, false), launches("HMX self-test: FAILED, rel-err 0.0000", "HMX int8 self-test: no buffer"))
        assertEquals(listOf(emptyMap(), int8, none) to listOf(false, false), launches("HMX lock failed: 1", "HMX lock failed: 1"))
    }

    /** ⭐ A phone whose 8-bit unit failed in 3D starts without it, and its pictures keep theirs. */
    @Test
    fun aFailedInt8UnitIsLeftBy3dAlone() {
        val s3 = com.abrah.nightmare.DeviceProbe.Caps(arch = 73, vtcmMb = 4, measured = true, soc = "SM8635")
        assertEquals(int8, SolidEngine.firstUnit(s3, i8Bad = false))
        assertEquals(none, SolidEngine.firstUnit(s3, i8Bad = true))
        assertEquals(int8, BackendProcess.programHmxEnv(s3))
        assertEquals(emptyMap<String, String>(), SolidEngine.firstUnit(s3.copy(arch = 79, vtcmMb = 8, soc = "SM8750"), i8Bad = true))
    }

    @Test
    fun aLineThatIsCutOffOrUnknownIsNoLine() {
        for (l in listOf("", "@3d", "@3d stage", "@3d stage 2/8 form", "@3d stage 2/8 form need=17", "@3d done triangles=5", "@3d step 3", "@3d song 1/2", "x @3d alive", "[flow] 3/12")) {
            assertNull(l, SolidLine.of(l))
        }
        assertEquals(SolidLine.Step(3, 12), SolidLine.of("@3d step 3/12 seconds=14 more=1"))
        assertEquals(SolidLine.Stage(6, 8, "colour", 1900, 12, again = true), SolidLine.of("@3d stage 6/8 colour need=1900 steps=12 again=1"))
    }

    /** ⭐ Every stage has words in every language: [com.abrah.nightmare.phaseText] gives an unknown one back in English. */
    @Test
    fun everyStageIsNamedInThePhaseList() {
        val src = File("src/main/java/com/abrah/nightmare/PhaseText.kt").readText()
        for (n in listOf("look", "form", "form_decode", "shape", "shape_decode", "colour", "colour_decode", "mesh")) {
            val w = SolidLine.Stage(1, 8, n, 1, 0).words
            assertTrue("$n: $w", "\"$w\" to R.string." in src)
        }
    }
}
