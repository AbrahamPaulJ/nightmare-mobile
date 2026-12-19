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

    private val cache = ConcurrentHashMap<String, Boolean>()

    /** [int8Helps] for a model's DiT file; true when it cannot be read. ⚠ Cached per file, length and date: every scan asks. */
    fun int8Helps(file: File): Boolean {
        if (!file.isFile) return true
        return cache.getOrPut("${file.absolutePath}:${file.length()}:${file.lastModified()}") {
            runCatching { int8Helps(JSONObject(CustomModels.ditHeader { file.inputStream() }.json)) }.getOrDefault(true)
        }
    }
}
