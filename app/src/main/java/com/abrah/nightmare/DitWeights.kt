package com.abrah.nightmare

import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * ⭐ Whether "NPU, faster (INT8)" can make an imported DiT faster: only where most of its weights are a type the engine's INT8
 * products take (`htp_mm_w8a8_weight_type`, `dit/115`, `dit/139`). A 16-bit file keeps the fp16 products and a K-quant is not run
 * on the NPU at all, so for both the pick would change nothing but a hope. Read from the file's own header, GGUF or safetensors.
 */
object DitWeights {

    /** ⚠ The engine's list, by the names our two header readers give ([GgufHeader], safetensors). */
    val INT8_TYPES = setOf("F8_E4M3", "Q8_0", "Q4_0", "MXFP4")

    /** ⚠ Pure: more than half of the weights, counted over 2-D tensors, are [INT8_TYPES]. True when none is found: the engine decides. */
    fun int8Helps(header: JSONObject): Boolean {
        var fast = 0.0
        var all = 0.0
        for (name in header.keys()) {
            val t = header.optJSONObject(name) ?: continue
            val shape = t.optJSONArray("shape") ?: continue
            if (shape.length() != 2) continue
            val n = shape.optDouble(0, 0.0) * shape.optDouble(1, 0.0)
            all += n
            if (t.optString("dtype") in INT8_TYPES) fast += n
        }
        return all == 0.0 || fast * 2 > all
    }

    /** ⚠ What `mossconv` reads in a MOSS block, of what an import is converted to. */
    private val MOSS_BLOCK_TYPES = setOf("Q8_0", "Q4_0")
    private val MOSS_TYPES = MOSS_BLOCK_TYPES + setOf("F32", "F16", "BF16")
    private val SCALES = listOf(".weight_scale", ".scale_weight")
    private const val MOSS_BLOCKS = 42

    /**
     * ⭐ TG-109: whether the 8 Gen 1's converter reads this MOSS `dit.gguf` ([HexAnima.prepareMoss]): 42 blocks of Q8_0 or Q4_0, q, k and v
     * joined or apart, and every scale one number or one a row. ⚠ Pure, and asked before the route is offered: any other file goes on with the
     * GPU or CPU, and the converter refuses what slips through.
     */
    fun mossConverts(header: JSONObject): Boolean {
        val t = header.keys().asSequence().filter { it != "__metadata__" }.associate { it.removePrefix("model.diffusion_model.") to header.getJSONObject(it) }
        fun JSONObject.type() = optString("dtype")
        fun JSONObject.dims() = getJSONArray("shape").let { a -> List(a.length()) { a.getLong(it) } }
        fun block(name: String, vararg shape: Long) = t[name]?.let { it.type() in MOSS_BLOCK_TYPES && it.dims() == shape.toList() } == true
        if (t.keys.any { it.startsWith("layers.$MOSS_BLOCKS.") } || t.values.any { it.type() !in MOSS_TYPES }) return false
        // What tells the converter at which scale the file is stored (an fp16-fix build: GitHub #267).
        if ("shared_block_modulation.bias" !in t) return false
        for (i in 0 until MOSS_BLOCKS) {
            val p = "layers.$i.proj"
            val joined = block("$p.qkv.weight", 9216, 3072)
            if (!joined && listOf("q", "k", "v").any { !block("$p.$it.weight", 3072, 3072) }) return false
            if (!block("$p.o.weight", 3072, 3072) || !block("$p.ffn_up_gate.weight", 16384, 3072) || !block("$p.ffn_down.weight", 3072, 8192)) return false
        }
        return t.all { (name, s) ->
            val end = SCALES.firstOrNull { name.endsWith(it) } ?: return@all true
            val rows = t[name.removeSuffix(end) + ".weight"]?.dims()?.firstOrNull() ?: return@all false
            s.type() !in MOSS_BLOCK_TYPES && s.dims().fold(1L) { a, b -> a * b }.let { it == 1L || it == rows }
        }
    }

    /** [mossConverts] for a file; false when it cannot be read. */
    fun mossConverts(file: File): Boolean = file.isFile && ofFile("moss", file) { mossConverts(it) } == true

    private fun ofFile(what: String, file: File, ask: (JSONObject) -> Boolean): Boolean? =
        cache.getOrPut("$what:${file.absolutePath}:${file.length()}:${file.lastModified()}") {
            java.util.Optional.ofNullable(runCatching { ask(JSONObject(CustomModels.ditHeader { file.inputStream() }.json)) }.getOrNull())
        }.orElse(null)

    private val cache = ConcurrentHashMap<String, java.util.Optional<Boolean>>()

    /** [int8Helps] for a model's DiT file; true when it cannot be read. ⚠ Cached per file, length and date: every scan asks. */
    fun int8Helps(file: File): Boolean {
        if (!file.isFile) return true
        return ofFile("int8", file) { int8Helps(it) } ?: true
    }
}
