package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Qwen's decode on a v73 NPU, and the way back to the CPU (GitHub #143). */
class QwenDecodeTest {
    private val qwen = ModelCatalog.byId("qwen_image_2_1_turbo")
    private val gen2 = DeviceProbe.Caps(73, 8, measured = true, soc = "SM8550")
    private val gen8s = DeviceProbe.Caps(73, 8, measured = true, soc = "SM8635")
    private val dead = BackendProcess.Exit(134, 0, byApp = false, pid = 1)

    // What the engine writes, from the runs of 2026-12-25
    private val start = listOf("Req Rcvd", "[dit] image.cpp:668  - decoding 1 latents")
    private val retry = "[ ERROR ] [dit] backend_fit.cpp:420  - VAE decode failed (likely out of memory); retrying with two-tile spatial tiling"
    private val end = "[dit] image.cpp:734  - latent 1 decoded, taking 86.10s"

    @After fun reset() = QwenDecode.resetForTest()

    @Test fun onlyAGoodV73ChipDecodesOnTheNpu() {
        QwenDecode.resetForTest()
        assertTrue("the switch is off: today's CPU decode", QwenDecode.onCpu(qwen, gen2, npu = false))
        assertFalse(QwenDecode.onCpu(qwen, gen2, npu = true))
        assertTrue("fp16 is wrong on the 8s Gen 3", QwenDecode.onCpu(qwen, gen8s, npu = true))
        assertFalse("...but the small decoder runs in INT8", QwenDecode.onCpu(qwen, gen8s, npu = true, small = true))
        for (npu in listOf(true, false)) {
            assertFalse("v75 always had the NPU", QwenDecode.onCpu(qwen, DeviceProbe.Caps(75, 8, measured = true, soc = "SM8650"), npu))
            assertFalse("Qwen alone", QwenDecode.onCpu(ModelCatalog.byId("krea2_turbo"), gen2, npu))
        }
    }

    @Test fun aDecodeThatNeverEndedGoesToTheCpu() {
        QwenDecode.resetForTest()
        assertNull("it went on in pieces and ended", QwenDecode.failed(true, false, null, start + retry + end))
        assertNull("the sampling failed, not the decode", QwenDecode.failed(true, false, null, start.take(1)))
        assertNull("an earlier render's lines", QwenDecode.failed(true, false, null, start + "Req Rcvd"))
        assertNull("it was on the CPU", QwenDecode.failed(false, true, dead, start))
        assertNull("Cancel", QwenDecode.failed(true, true, dead.copy(byApp = true), start))
        assertNull("slow, not dead", QwenDecode.failed(true, true, null, start))
        assertFalse(QwenDecode.trial || QwenDecode.staleLaunch(true))
        assertNotNull(QwenDecode.failed(true, true, dead, start + retry))
        assertTrue(QwenDecode.onCpu(qwen, gen2, npu = true))
        assertTrue("the small decoder goes to the CPU too", QwenDecode.onCpu(qwen, gen8s, npu = true, small = true))
        assertTrue("the engine that runs is replaced", QwenDecode.staleLaunch(true))
        assertFalse("the new one stays", QwenDecode.staleLaunch(false))
    }

    @Test fun theRunRepeatsByItself() {
        // ⚠ [OpFailure] keeps 200 characters, and "Run again" among them is what repeats the Run
        for (why in listOf(QwenDecode.failed(true, true, dead, start), QwenDecode.wrong(true, true, false), QwenDecode.wrong(true, false, true)))
            assertTrue(why, "Run again" in why!!.take(200))
    }

    private var saved = 0
    private fun npuFails(doubt: Boolean = false) = assertNotNull(QwenDecode.failed(true, true, dead, start, doubt))
    private fun goodOnCpu() = QwenDecode.rendered(qwen = true, onNpu = false) { saved++ }
    private fun goodOnNpu() = QwenDecode.rendered(qwen = true, onNpu = true) { saved++ }

    @Test fun oneFailureIsForgivenAndTwoAreNot() {
        QwenDecode.resetForTest()
        npuFails()
        QwenDecode.rendered(qwen = false, onNpu = false) { saved++ }
        assertTrue("another model's picture settles nothing", QwenDecode.trial)
        goodOnCpu()
        assertFalse("the NPU gets its second try", QwenDecode.onCpu(qwen, gen2, npu = true))
        npuFails(); goodOnCpu()
        assertTrue("twice: the CPU keeps it", QwenDecode.cpuLearned && QwenDecode.onCpu(qwen, gen2, npu = true))
        assertEquals(2, saved)
    }

    @Test fun aGoodPictureOnTheNpuClearsTheCount() {
        QwenDecode.resetForTest()
        npuFails(); goodOnCpu(); goodOnNpu(); npuFails(); goodOnCpu()
        assertFalse(QwenDecode.cpuLearned)
    }

    @Test fun aFailureRightAfterACancelIsRepeatedButNotCounted() {
        QwenDecode.resetForTest()
        repeat(3) { npuFails(doubt = true); assertTrue(QwenDecode.trial); goodOnCpu() }
        assertFalse(QwenDecode.cpuLearned)
        assertEquals(0, saved)
    }

    /** ⭐ …and the same for a picture that came out wrong: blank or in bands, straight after a Cancel. */
    @Test fun aWrongPictureRightAfterACancelIsNotCounted() {
        QwenDecode.resetForTest()
        repeat(3) { assertNotNull(QwenDecode.wrong(true, flat = true, bands = false, doubt = true)); goodOnCpu() }
        assertFalse(QwenDecode.cpuLearned)
        repeat(2) { assertNotNull(QwenDecode.wrong(true, flat = true, bands = false)); goodOnCpu() }
        assertTrue("in no doubt it counts, as before", QwenDecode.cpuLearned)
    }

    @Test fun outOfMemoryTwiceInARowGoesToTheCpu() {
        QwenDecode.resetForTest()
        val killed = dead.copy(code = 137)
        repeat(3) { assertNull("the same end, explained again", QwenDecode.failed(true, true, killed, start)) }
        goodOnNpu()
        assertNull("not in a row", QwenDecode.failed(true, true, killed.copy(pid = 2), start))
        assertNotNull(QwenDecode.failed(true, true, killed.copy(pid = 3), start))
    }

    @Test fun whatWasLearnedBelongsToOneEngine() {
        assertEquals(2, QwenDecode.decode("engine-a|2", "engine-a"))
        assertEquals("a new engine tries again", 0, QwenDecode.decode("engine-a|2", "engine-b"))
        for (bad in listOf(null, "", "engine-a", "engine-a|x")) assertEquals(0, QwenDecode.decode(bad, "engine-a"))
    }

    @Test fun whereTheDecodeRunsIsReadFromTheLaunch() {
        assertTrue(QwenDecode.vaeOnNpu(null))
        assertTrue(QwenDecode.vaeOnNpu("diffusion=HTP0,te=CPU,vae=HTP0"))
        assertFalse(QwenDecode.vaeOnNpu(BlankDiagnosis.CPU_VAE))
        assertFalse(QwenDecode.vaeOnNpu(BlankDiagnosis.CPU_ALL))
    }

    @Test fun aFaultTheCpuShowsTooIsNotTheDecodes() {
        QwenDecode.resetForTest()
        assertNotNull(QwenDecode.wrong(true, true, false))
        assertNull(QwenDecode.wrong(false, true, false))
        assertFalse("blank on the CPU too: the NPU has it back", QwenDecode.onCpu(qwen, gen2, npu = true))
        assertNotNull(QwenDecode.wrong(true, false, true))
        assertNull(QwenDecode.wrong(false, false, true))
        assertNull("the person asked for four strips", QwenDecode.wrong(true, false, true))
        assertNotNull("a blank one is still wrong", QwenDecode.wrong(true, true, false))
        assertFalse(QwenDecode.cpuLearned)
    }

    @Test fun bandsAreSeenAndPicturesAreNot() {
        val n = 256
        // A slope with a soft texture; as #143 has it: four slices of the height, each squeezed into a quarter
        fun grey(y: Double, x: Int) = (40 + 150 * y / n + 12 * kotlin.math.sin(x / 9.0 + y / 11.0)).toInt().coerceIn(0, 255) * 0x010101
        fun picture(row: (Int) -> Double) = IntArray(n * n) { i -> grey(row(i / n), i % n) }
        val good = picture { it.toDouble() }
        assertFalse(QwenDecode.inBands(good, n, n))
        assertTrue(QwenDecode.inBands(picture { it % (n / 4) * 4.0 }, n, n))
        assertFalse("a horizon at the middle", QwenDecode.inBands(IntArray(n * n) { i -> if (i / n < n / 2) good[i] else 0x101010 }, n, n))
        assertFalse("three strips", QwenDecode.inBands(picture { it % (n / 3) * 3.0 }, n, n))
        assertFalse("one colour", QwenDecode.inBands(IntArray(n * n) { 0x808080 }, n, n))
        assertFalse("too small to say", QwenDecode.inBands(IntArray(32 * 32), 32, 32))
    }
}
