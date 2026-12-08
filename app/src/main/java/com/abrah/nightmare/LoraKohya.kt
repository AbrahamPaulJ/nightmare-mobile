package com.abrah.nightmare

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ A kohya-named DiT LoRA (`lora_unet_layers_0_proj_q.lora_down.weight`) renamed to the engine's names
 * (`diffusion_model.layers.0.proj.q.lora_down.weight`), once, in place, before the DiT engine sees the file.
 *
 * ⚠⚠ Why (Saved #8838-8841, 2026-12-07, MOSS-Image): two CivitAI MOSS LoRAs did nothing. Their keys were kohya's
 * underscore form; the engine binds the dotted `diffusion_model.*` form and skips names it cannot place. A tester's
 * own converter (the same rename) made them work. kohya's form flattens every `.` to `_`, so it cannot be undone
 * by rule (`proj_q` may be `proj.q` or `proj_q`): the model's OWN tensor names ([modulesOf], from its `dit.gguf` or
 * `dit.safetensors` header) decide each one. A key with no match, or two, is left as it was.
 *
 * ⚠ Text-encoder keys (`lora_te*`) are left alone: the DiT engine has no use for them either way.
 * ⚠ Header only: the data is copied byte for byte (the offsets are relative to the data, so they do not move).
 * ⚠ Written to a `.part` and renamed, as [LoraClean] does, so a kill mid-rewrite leaves the original.
 */
object LoraKohya {

    private const val PREFIX = "lora_unet_"
    private const val TARGET = "diffusion_model."

    /** ⚠ A DiT GGUF's table is ~15-50 KB; a llama-style one carries its vocabulary too ([GgufHeader]). */
    private const val GGUF_HEAD = 16L shl 20

    /**
     * ⭐ Renames [lora]'s kohya keys against [dit]'s module names. The number of keys renamed (0: nothing to do,
     * also when [dit] cannot be read). ⚠ Blocking: off the main thread.
     */
    fun ensure(lora: File, dit: File?): Int {
        if (dit == null || !lora.isFile || !lora.name.endsWith(".safetensors", ignoreCase = true)) return 0
        val (headerLen, header) = LoraClean.readHeader(lora) ?: return 0
        val keys = header.keys().asSequence().filter { it != "__metadata__" }.toList()
        if (keys.none { it.startsWith(PREFIX) }) return 0
        val modules = modulesOf(dit)
        if (modules.isEmpty()) return 0
        val renames = renames(keys, modules)
        if (renames.isEmpty()) return 0

        val out = JSONObject()
        header.optJSONObject("__metadata__")?.let { out.put("__metadata__", it) }
        for (k in keys) out.put(renames[k] ?: k, header.getJSONObject(k))
        var json = out.toString().toByteArray()
        val pad = (8 - json.size % 8) % 8
        if (pad > 0) json += ByteArray(pad) { ' '.code.toByte() }

        val part = File(lora.parentFile, lora.name + ".part")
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
        if (!part.renameTo(lora)) {
            part.copyTo(lora, overwrite = true)
            part.delete()
        }
        return renames.size
    }

    /**
     * ⭐ Pure: each kohya key of [keys] that names exactly one of [modules] (underscores for dots), to its new name.
     * `lora_unet_<module>.<rest>` becomes `diffusion_model.<module>.<rest>`; `<rest>` is kept (`lora_down.weight`,
     * `lora_up.weight`, `alpha`, `dora_scale`).
     */
    internal fun renames(keys: List<String>, modules: Set<String>): Map<String, String> {
        // ⚠ Two modules flattening to one name are ambiguous: neither is used.
        val flat = modules.groupBy { it.replace('.', '_') }.filterValues { it.size == 1 }.mapValues { it.value[0] }
        val taken = keys.toHashSet()
        val out = LinkedHashMap<String, String>()
        for (k in keys) {
            if (!k.startsWith(PREFIX)) continue
            val dot = k.indexOf('.', PREFIX.length)
            if (dot < 0) continue
            val module = flat[k.substring(PREFIX.length, dot)] ?: continue
            val renamed = TARGET + module + k.substring(dot)
            if (renamed in taken) continue
            taken += renamed
            out[k] = renamed
        }
        return out
    }

    /**
     * ⭐ Pure: a DiT's module paths from its tensor names: the last part (`weight`, `bias`, `scale`) dropped, and
     * the `model.diffusion_model.` / `diffusion_model.` prefix too. ⚠ A fused `qkv` also stands for its `q`, `k`
     * and `v`: LoRAs target them apart and the engine joins them onto the fused weight (`dit/093`, `docs/MOSS.md`).
     */
    internal fun modulesFromTensors(names: Iterable<String>): Set<String> {
        val out = HashSet<String>()
        for (raw in names) {
            val name = raw.removePrefix("model.").removePrefix("diffusion_model.")
            val cut = name.lastIndexOf('.')
            if (cut <= 0) continue
            val module = name.substring(0, cut)
            out += module
            val leaf = module.substringAfterLast('.')
            if ("qkv" in leaf) for (one in listOf("q", "k", "v")) {
                out += module.substring(0, module.length - leaf.length) + leaf.replace("qkv", one)
            }
        }
        return out
    }

    /** The module paths of [dit] (a `.gguf` or `.safetensors`), or empty when its header cannot be read. */
    fun modulesOf(dit: File): Set<String> = runCatching {
        val names: Iterable<String> = if (dit.name.endsWith(".gguf", ignoreCase = true)) {
            val head = dit.inputStream().use { s ->
                val buf = ByteArray(minOf(dit.length(), GGUF_HEAD).toInt())
                var n = 0
                while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                buf.copyOf(n)
            }
            JSONObject(GgufHeader.parse(head).json).keys().asSequence().filter { it != "__metadata__" }.toList()
        } else {
            LoraClean.readHeader(dit)?.second?.keys()?.asSequence()?.filter { it != "__metadata__" }?.toList().orEmpty()
        }
        modulesFromTensors(names)
    }.getOrDefault(emptySet())

    /**
     * ⭐ The DiT file the backend reads for [spec] ([ModelSpec.launchDir]): `dit.gguf` first, as the backend
     * prefers it (`CustomModels`), else `dit.safetensors`; null when neither is there.
     */
    fun ditFileOf(context: android.content.Context, spec: ModelSpec?): File? {
        val dir = spec?.let { it.launchDir(it.dir(context)) } ?: return null
        return listOf("dit.gguf", "dit.safetensors").map { File(dir, it) }.firstOrNull { it.isFile }
    }
}
