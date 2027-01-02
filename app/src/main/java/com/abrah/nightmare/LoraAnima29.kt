package com.abrah.nightmare

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ A LoRA made for Anima 2B, as Anima 2.9B needs it (GitHub #261): a copy with the block numbers moved.
 *
 * ⚠⚠ Why: 2.9B is the 2B's 28 blocks with twelve more put in between, all of one width. So a 2B LoRA finds a place for every tensor, from
 * block 2 on in the wrong block, and the engine has nothing to warn about ([LoraPartial]).
 * ⭐ [PLACES] is the makers' table, checked on both weight files (2027-01-02): a 4 KB sample of five weights of each of the 28 blocks stands
 * unchanged in the block named here. The twelve new blocks get nothing, as in 2.9B's own turbo LoRA.
 *
 * ⚠ A COPY, in the cache: the same file goes on working on the 2B. ⚠ Only names in the header move; the data is copied byte for byte.
 */
object LoraAnima29 {

    /** Where block 0..27 of the 2B stands in the 2.9B. */
    internal val PLACES = intArrayOf(0, 1, 3, 4, 6, 7, 9, 10, 12, 13, 15, 16, 18, 19, 20, 22, 23, 25, 26, 28, 29, 31, 32, 34, 35, 37, 38, 39)

    internal const val DIR = "lora-anima29"

    /** ⭐ What the copies may hold together; one more goes in and the oldest go out. */
    private const val KEEP_BYTES = 1L shl 30

    /**
     * ⚠ Not `single_blocks`, and not the text adapter's own `llm_adapter.blocks.N`, which is the same in both models. `transformer_blocks` are
     * the same blocks under diffusers' name. ⚠ The underscore itself may stand before it: `lora_unet_blocks_12_`.
     */
    private val BLOCK = Regex("(?<![A-Za-z])(?<!single_)blocks([._])(\\d+)(?=[._])")

    /** ⭐ Pure: [key]'s name in the 2.9B, in each of the forms LoRAs come in (`blocks.12.`, `lora_unet_blocks_12_`, `lycoris_blocks_12_`). */
    internal fun moved(key: String): String {
        val m = BLOCK.find(key) ?: return key
        if ("llm_adapter" in key.substring(0, m.range.first)) return key
        val to = PLACES.getOrNull(m.groupValues[2].toIntOrNull() ?: return key) ?: return key
        return key.replaceRange(m.range, "blocks${m.groupValues[1]}$to")
    }

    /**
     * ⭐ [lora] as a 2.9B model needs it: its copy under [cache], made once, or [lora] itself where nothing moves. ⚠ The copy has the same
     * file name: the engine names a LoRA by it ([LoraPartial]). ⚠ Blocking. Throws when the copy cannot be written: as it is, the LoRA would
     * land on the wrong blocks and nobody would be told. [inUse]: this render's other copies, never thrown out.
     */
    fun of(lora: File, cache: File, inUse: Set<File> = emptySet()): File {
        if (!lora.name.endsWith(".safetensors", ignoreCase = true)) return lora
        val root = File(cache, DIR)
        // ⚠ By size and time: a LoRA replaced under its name, or rewritten in place ([LoraKohya]), gets a new copy.
        val out = File(File(root, "${lora.length()}-${lora.lastModified()}"), lora.name)
        if (out.isFile) { out.parentFile?.setLastModified(System.currentTimeMillis()); return out }
        val (headerLen, header) = LoraClean.readHeader(lora) ?: return lora.also {
            android.util.Log.w("LoraAnima29", "${lora.name}: its header cannot be read, so it goes to Anima 2.9B with the 2B's block numbers")
        }
        val keys = header.keys().asSequence().filter { it != "__metadata__" }.toList()
        if (keys.none { moved(it) != it }) return lora

        makeRoom(root, KEEP_BYTES - lora.length(), inUse)
        val table = JSONObject()
        header.optJSONObject("__metadata__")?.let { table.put("__metadata__", it) }
        for (k in keys) table.put(moved(k), header.getJSONObject(k))
        var json = table.toString().toByteArray()
        val pad = (8 - json.size % 8) % 8
        if (pad > 0) json += ByteArray(pad) { ' '.code.toByte() }

        val dir = out.parentFile!!
        dir.mkdirs()
        val part = File(dir, "${lora.name}.part")
        try {
            RandomAccessFile(lora, "r").use { src ->
                part.outputStream().buffered(1 shl 20).use { dst ->
                    dst.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
                    dst.write(json)
                    src.seek(8L + headerLen)
                    val buf = ByteArray(1 shl 20)
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        dst.write(buf, 0, n)
                    }
                }
            }
            if (!part.renameTo(out)) throw java.io.IOException("${lora.name}: the copy for Anima 2.9B could not be put in place")
        } catch (e: java.io.IOException) {
            dir.deleteRecursively()
            throw e
        }
        return out
    }

    /** The oldest copies go until the rest hold no more than [room]. */
    private fun makeRoom(root: File, room: Long, inUse: Set<File>) {
        val all = root.listFiles()?.filter { it.isDirectory }.orEmpty().sortedBy { it.lastModified() }
        fun bytes(d: File) = d.listFiles().orEmpty().sumOf { it.length() }
        var held = all.sumOf(::bytes)
        for (d in all) {
            if (held <= room) return
            if (inUse.any { it.parentFile == d }) continue
            held -= bytes(d)
            d.deleteRecursively()
        }
    }

    /**
     * ⭐ [loras] as the running model needs them. [anima29]: it is a 2.9B on OUR engine; the 8 Gen 1 route's runner moves the blocks itself
     * ([HexAnima.writeLoras]), and twice would be wrong. ⚠ The base a person set by hand wins over what the header says.
     */
    fun fit(loras: List<Pair<String, Double>>, anima29: Boolean, cache: File?, setByHand: Map<String, LoraLibrary.Base>): List<Pair<String, Double>> {
        if (!anima29 || cache == null) return loras
        val done = HashSet<File>()
        return loras.map { (path, weight) ->
            val f = File(path)
            if ((setByHand[f.name] ?: LoraLibrary.baseOf(f)) != LoraLibrary.Base.ANIMA) path to weight
            else of(f, cache, done).also { done += it }.absolutePath to weight
        }
    }
}
