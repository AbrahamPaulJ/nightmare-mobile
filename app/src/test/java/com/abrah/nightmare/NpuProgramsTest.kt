package com.abrah.nightmare

import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.three.SolidEngine
import com.abrah.nightmare.vlm.VisionDescriber
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * ⭐⭐ Every program of ours that computes on the NPU's matrix unit, in one table: none may start on the fp16 unit of a chip where that returns zeros.
 * Image to 3D's did in 1.6.501: every picture "had no object in it" on an 8s Gen 3.
 */
class NpuProgramsTest {
    private fun caps(soc: String, arch: Int = 73, vtcm: Int = 4) = DeviceProbe.Caps(arch = arch, vtcmMb = vtcm, measured = true, soc = soc, ramBytes = 12L shl 30)

    @After
    fun reset() { DeviceProbe.hmxBadForTest(false); DeviceProbe.hmxI8BadForTest(false); DeviceProbe.musicBadForTest(false, false) }

    /** What each program starts with on [c]; music's CPU route and the chat's own switch in the same words. */
    private fun table(c: DeviceProbe.Caps): Map<String, String> {
        fun unit(e: Map<String, String>) = when {
            e[BackendProcess.NO_HMX_KEY] == "0" -> "none"
            e[BackendProcess.I8ONLY_KEY] == "1" -> "int8"
            else -> "fp16"
        }
        return mapOf(
            "pictures" to unit(BackendProcess.hmxEnv(ModelCatalog.all.first { it.family == Family.ZIMAGE && it.isDit }, c)),
            "upscaler" to unit(BackendProcess.programHmxEnv(c)),
            "3D" to unit(SolidEngine.firstUnit(c, i8Bad = false)),
            "music" to when (MusicNode.aceRoute(c)) {
                MusicNode.Route.CPU -> "none"
                MusicNode.Route.INT8 -> unit(MusicNode.routeEnv(int8 = true))
                else -> unit(MusicNode.routeEnv(int8 = false))
            },
            "chat" to if (VisionDescriber.matrixUnitOff(c, "HTP0")) "none" else "fp16",
        )
    }

    @Test
    fun noProgramStartsOnAUnitThatReturnsZeros() {
        val int8 = mapOf("pictures" to "int8", "upscaler" to "int8", "3D" to "int8", "music" to "int8", "chat" to "none")
        for (soc in DeviceProbe.DIT_FP16_WRONG_SOCS.keys) assertEquals(soc, int8, table(caps(soc)))
        val right = int8.mapValues { "fp16" }
        assertEquals(right, table(caps("SM8750", 79, 8)))
        assertEquals(right, table(caps("SM8650", 75, 8)))
        // A chip on no list, once a self-test has spoken.
        DeviceProbe.hmxBadForTest(true)
        assertEquals(int8, table(caps("SM8650", 75, 8)))
        DeviceProbe.hmxI8BadForTest(true)
        assertEquals(int8.mapValues { "none" }, table(caps("SM8635")))
    }

    /**
     * ⚠ The next engine: a file that hands a program the NPU's library folder, or opens one in this process, asks for its matrix unit too. A new file here
     * belongs in [table] as well.
     */
    @Test
    fun everyFileThatOpensTheNpuAsksWhichUnit() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val opens = Regex("""\["(GGML_HEXAGON_LIBHTP_DIR|ADSP_LIBRARY_PATH)"]|put\("(GGML_HEXAGON_LIBHTP_DIR|ADSP_LIBRARY_PATH)"|Native\.nativeInit\(""")
        val asks = mapOf(
            "BackendProcess.kt" to "putAll(hmxEnv(",
            "MusicNode.kt" to "putAll(routeEnv(",
            "SolidEngine.kt" to "putAll(unit)",
            "VlmService.kt" to "BackendProcess.NO_HMX_KEY",
        )
        val found = root.walk().filter { it.extension == "kt" }.map { it.name to it.readText() }.filter { opens.containsMatchIn(it.second) }.toMap()
        assertEquals("a file that opens the NPU and is in no table", asks.keys.sorted(), found.keys.sorted())
        for ((f, ask) in asks) assertEquals("$f: $ask", true, ask in found.getValue(f))
    }
}
