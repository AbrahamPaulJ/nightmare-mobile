package com.abrah.nightmare

/**
 * ⭐ What this phone's CPU cores can execute, read off `/proc/cpuinfo` (GitHub #147).
 *
 * ⚠ The DiT engine is built `-march=armv8.7a+i8mm`: its quantised matmuls use the int8 matrix instructions, which a
 * Pixel 6's Tensor G1 (Cortex-X1, A76, A55: ARMv8.2 + dotprod) does not have, so the first CPU matmul died of SIGILL
 * (`exited 132`, signal 4). Such a phone gets the armv8.2 build of the engine instead ([DitEngine]).
 */
object CpuFeatures {

    /**
     * ⚠ EVERY core must have it: a thread moves between big and little cores, and one core without the instruction is a
     * SIGILL whenever a matmul lands there. True when the file cannot be read: the shipped engine is the default.
     */
    val hasI8mm: Boolean get() = i8mmForTest ?: readI8mm

    /** Tests only: a phone with or without them. */
    @androidx.annotation.VisibleForTesting internal var i8mmForTest: Boolean? = null

    private val cpuinfo: String? by lazy { runCatching { java.io.File("/proc/cpuinfo").readText() }.getOrNull() }

    private val readI8mm: Boolean by lazy { cpuinfo?.let { allCoresHave(it, "i8mm") } ?: true }

    /** ⭐ Every core runs the armv8.2 builds (dotprod and fp16): cores older than the Cortex-A55 and A76 do not. Unreadable reads as yes, as [hasI8mm]. */
    val runsV82: Boolean get() = v82ForTest ?: readV82

    /** Tests only, as [i8mmForTest]. */
    @androidx.annotation.VisibleForTesting internal var v82ForTest: Boolean? = null

    private val readV82: Boolean by lazy { cpuinfo?.let(::hasV82) ?: true }

    /** ⚠ Pure, for the test: what `-march=armv8.2-a+dotprod+fp16` lets the compiler use. */
    fun hasV82(cpuinfo: String): Boolean = listOf("asimddp", "asimdhp", "fphp", "atomics").all { allCoresHave(cpuinfo, it) }

    /** ⚠ Pure, for the test: every `Features` line lists [feature]; no Features line at all reads as yes. */
    fun allCoresHave(cpuinfo: String, feature: String): Boolean {
        val lines = cpuinfo.lines().filter { it.trimStart().startsWith("Features") }
        return lines.all { l -> l.substringAfter(':').split(' ', '\t').any { it == feature } }
    }
}
