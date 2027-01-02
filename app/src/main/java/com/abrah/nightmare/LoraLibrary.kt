package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * ⭐⭐ **The LoRA picker's library view** — what a user asked for as "sorting like ComfyUI's LoRA
 * Manager" (2026-10-09): each installed LoRA with when it arrived, how often it is used, whether
 * it is a favourite, and the BASE MODEL it was trained for — read out of the file itself, so a
 * picker can sort by any of them and filter by base.
 *
 * ⚠ The base is read from the safetensors HEADER only (8 bytes + the JSON table, never the
 * weights): kohya's `ss_base_model_version` when it is there, else the tensor names. It is a
 * label to sort and filter by, never a gate — a wrong guess hides nothing ([Base.OTHER] shows in
 * "All"). Cached per name + size + date, so a picker opening re-reads nothing.
 */
object LoraLibrary {

    enum class Base(val label: String) {
        SD15("SD 1.5"), SDXL("SDXL"), FLUX("FLUX"), ZIMAGE("Z-Image"), QWEN("Qwen"), ANIMA("Anima"),
        ANIMA29("Anima 2.9B"), KREA2("Krea 2"), WAN("Wan"), MOSS("MOSS"), H3("MiniMax H3"),
        ACE("ACE-Step"), YUE2("YuE2"), OTHER("Other");

        companion object {
            /** ⭐ The base a node's family takes LoRAs for — the filter a picker can offer first. */
            fun of(family: Family?): Base? = when (family) {
                Family.SD15, Family.SD15_SWAP -> SD15
                Family.SDXL, Family.SDXL_SWAP -> SDXL
                // ⭐ FLUX.1 and FLUX.3 LoRAs carry FLUX's `single_blocks` names too (Telegram #8322: a chip for every model a
                // LoRA works on).
                Family.FLUX2, Family.FLUX1, Family.FLUX3 -> FLUX
                Family.ZIMAGE -> ZIMAGE
                Family.QWEN21 -> QWEN
                Family.ANIMA_DIT -> ANIMA
                Family.KREA2, Family.KREA2_EDIT -> KREA2
                Family.WAN -> WAN
                Family.MOSS -> MOSS
                Family.H3IMAGE -> H3
                else -> null
            }

            /** ⭐ [of], but an Anima 2.9B model ([ModelSpec.anima29]) takes the 2.9B's LoRAs. */
            fun of(spec: ModelSpec?): Base? = if (spec?.anima29 == true) ANIMA29 else of(spec?.family)

            /** ⭐ Every base whose LoRAs work on a node that takes [base]'s, its own first: a 2.9B takes the 2B's too ([LoraAnima29]). */
            fun takenBy(base: Base?): List<Base> = if (base == ANIMA29) listOf(ANIMA29, ANIMA) else listOfNotNull(base)
        }
    }

    /** ⭐ [base] is what the library files it under: the user's choice ([setBase]) or [detected]. */
    data class Item(val name: String, val bytes: Long, val added: Long, val base: Base, val detected: Base = base)

    enum class Sort { NAME, NEWEST, MOST_USED, SIZE }

    private val cache = ConcurrentHashMap<String, Pair<String, Base>>()

    /**
     * ⭐ Every `.safetensors` in [dir], with its base: the one the user set ([overrides],
     * [baseOverrides]) or else the one its header says. ⚠ Reads headers: call off the main thread.
     */
    fun list(dir: File, overrides: Map<String, Base> = emptyMap()): List<Item> =
        dir.listFiles { f -> f.isFile && f.extension.equals("safetensors", ignoreCase = true) }.orEmpty()
            .map { f -> baseOf(f).let { d -> Item(f.name, f.length(), f.lastModified(), overrides[f.name] ?: d, d) } }

    fun baseOf(f: File): Base {
        val key = "${f.length()}:${f.lastModified()}"
        cache[f.name]?.takeIf { it.first == key }?.let { return it.second }
        val b = runCatching { classify(header(f)) }.getOrDefault(Base.OTHER)
        cache[f.name] = key to b
        return b
    }

    /** The JSON table at the head of a safetensors file. ⚠ Capped: a header is kilobytes, not gigabytes. */
    private fun header(f: File): String = RandomAccessFile(f, "r").use { r ->
        val len = ByteArray(8).also { r.readFully(it) }
            .foldIndexed(0L) { k, acc, b -> acc or ((b.toLong() and 0xFF) shl (8 * k)) }
        require(len in 2..(16L shl 20))
        val bytes = ByteArray(len.toInt()).also { r.readFully(it) }
        String(bytes, Charsets.UTF_8)
    }

    /** ⭐ Pure: the base from a header's text. Metadata first, then tensor names. */
    internal fun classify(h: String): Base {
        val meta = Regex("\"ss_base_model_version\"\\s*:\\s*\"([^\"]*)\"").find(h)?.groupValues?.get(1)?.lowercase().orEmpty()
        when {
            "sdxl" in meta -> return Base.SDXL
            meta.startsWith("sd_v1") || meta.startsWith("sd_1") -> return Base.SD15
            "flux" in meta -> return Base.FLUX
        }
        return when {
            // ⭐ Music (P2, 2026-12-13): YuE2's adapters name its NAR half (`nar_self_attn`, `nar_mlp`, unfused) or carry
            // `source_format`/`base_model` "yue2..." (ComfyUI-fused, whose `self_attn.qkv_proj` would read as H3 below);
            // ACE-Step's DiT LoRAs are `layers.N.cross_attn` (PEFT `base_model.model.layers...`), where Anima's are
            // `blocks.N.cross_attn`. Read off jamespetts' YuE2 eurodisco and ACE-Music's own LoRA, 2026-12-13.
            "nar_self_attn" in h || "nar_mlp" in h || YUE2_META.containsMatchIn(h) -> Base.YUE2
            ACE_LAYERS.containsMatchIn(h) -> Base.ACE
            // ⭐ MOSS-Image (a tester's ask, Saved #7155): its fused `proj.ffn_up_gate` / `proj.ffn_down`, which no
            // other family has (lodestones' DMD LoRA, read 2026-10-25); kohya writes them with underscores.
            "ffn_up_gate" in h -> Base.MOSS
            // ⭐ MiniMax H3, video and Image (Telegram #8322): its fused `attn.qkv_proj` and `adaln_proj` (read off our two
            // GGUFs, 2026-11-21); no other family the app runs names either.
            "qkv_proj" in h && ("adaln_proj" in h || "attn.qkv_proj" in h || "attn_qkv_proj" in h) -> Base.H3
            "single_blocks" in h || "single_transformer_blocks" in h -> Base.FLUX
            "noise_refiner" in h || "context_refiner" in h -> Base.ZIMAGE
            "img_mlp" in h || "txt_mlp" in h -> Base.QWEN
            // ⚠ Anima (Cosmos blocks): the official LoRAs name `adaln_modulation_*`, kohya's
            // `lora_unet_blocks_N_cross_attn_k_proj` — checked on three real headers, 2026-10-13.
            "adaln_modulation" in h || "cross_attn_k_proj" in h || "cross_attn.k_proj" in h ->
                if (animaBlocks(h) > ANIMA_2B_BLOCKS) Base.ANIMA29 else Base.ANIMA
            // ⭐ Z-Image (Lumina-style `layers.N.attention` + `feed_forward`), Krea 2 (`attn.wq`,
            // `txtfusion`), Wan (`self_attn.q` + `ffn.0`, after Anima's `_proj` names). A miss is
            // fixable by hand ([setBase]: a user asked, Telegram #6322, 2026-10-15).
            ZIMAGE_LAYERS.containsMatchIn(h) || "feed_forward.w" in h || "feed_forward_w" in h -> Base.ZIMAGE
            "attn.wq" in h || "attn_wq" in h || "txtfusion" in h -> Base.KREA2
            ("self_attn.q." in h || "self_attn_q." in h) && ("ffn.0" in h || "ffn_0" in h) -> Base.WAN
            "lora_te2_" in h || "text_encoder_2" in h || "lora_unet_input_blocks" in h || "lora_unet_output_blocks" in h -> Base.SDXL
            // ⭐ Diffusers names the blocks of both alike; only SDXL has a second transformer in one. ⚠ Inside one tensor's name.
            SDXL_BLOCKS.containsMatchIn(h) -> Base.SDXL
            "lora_te_" in h || "lora_unet_down_blocks" in h || "lora_unet_up_blocks" in h || "unet.down_blocks" in h -> Base.SD15
            else -> Base.OTHER
        }
    }

    private val YUE2_META = Regex("\"(source_format|base_model)\"\\s*:\\s*\"yue2", RegexOption.IGNORE_CASE)
    private val SDXL_BLOCKS = Regex("(?:down_blocks|up_blocks|mid_block)[\\w.]*transformer_blocks[._][1-9]")
    private val ACE_LAYERS = Regex("layers[._]\\d+[._]cross_attn")

    private fun prefs(context: Context) = context.getSharedPreferences("lora_library", Context.MODE_PRIVATE)

    fun favourites(context: Context): Set<String> = prefs(context).getStringSet("favourites", emptySet()).orEmpty().toSet()

    fun setFavourite(context: Context, name: String, on: Boolean) {
        val now = favourites(context).let { if (on) it + name else it - name }
        prefs(context).edit().putStringSet("favourites", now).apply()
    }

    fun uses(context: Context): Map<String, Int> =
        prefs(context).all.filterKeys { it.startsWith(USE) }.mapNotNull { (k, v) -> (v as? Int)?.let { k.removePrefix(USE) to it } }.toMap()

    /** ⭐ Counted when a LoRA is ticked on a node — "most used" means most often chosen. */
    fun markUsed(context: Context, name: String) {
        val p = prefs(context)
        p.edit().putInt(USE + name, p.getInt(USE + name, 0) + 1).apply()
    }

    /**
     * ⭐ GitHub #210: the weight a LoRA had when it was last on, given back when it is ticked again (it came back at 1). By file
     * name, so a closed picker and another flow remember it too. Null = never set, or full strength.
     */
    fun lastWeight(context: Context, name: String): Double? = prefs(context).getString(WEIGHT + name, null)?.toDoubleOrNull()

    fun rememberWeight(context: Context, name: String, weight: Double) {
        val e = prefs(context).edit()
        (if (weight == LoraSpec.FULL) e.remove(WEIGHT + name) else e.putString(WEIGHT + name, LoraSpec.number(weight))).apply()
    }

    /**
     * ⭐⭐ Audit A05-4: everything here and in [LoraNotes] is keyed by FILE NAME, so a deleted LoRA's note, trigger words,
     * star, weight, family and folder passed to the next file of that name. ⚠ Kept on Delete all the same: the same LoRA
     * downloaded again gets its note back. [leaving] remembers which file it was, and [landed] forgets the settings only
     * when the file that lands under the name is a different one.
     * ⚠⚠ The mark is the file's as it LANDED: a first render may rewrite it in place ([LoraClean], [LoraKohya]), and the
     * same download no longer looked the same, so a note was lost instead of kept. [rewriting] carries it over.
     */
    fun leaving(context: Context, f: File) {
        val mark = landedMark(context, f)
        prefs(context).edit().apply { if (mark == null) remove(GONE + f.name) else putString(GONE + f.name, mark) }.remove(LANDED + f.name).apply()
    }

    /**
     * ⭐ The mark [f] had when it landed, or null when nobody knows: it was here before the app kept one, or something
     * outside the app changed it. ⚠ Null forgets nothing: a note that stays too long is better than one that is lost.
     */
    private fun landedMark(context: Context, f: File): String? {
        val (first, now) = prefs(context).getString(LANDED + f.name, null)?.split('|')?.takeIf { it.size == 2 } ?: return null
        return first.takeIf { markOf(f) == now }
    }

    /** ⭐ Runs [block], which may rewrite the LoRA [f] in place, and keeps the mark it landed with. ⚠ Every in-place rewrite goes through here. */
    fun <T> rewriting(context: Context?, f: File, block: () -> T): T {
        val first = context?.let { landedMark(it, f) }
        return try { block() } finally {
            if (context != null && first != null) markOf(f)?.let { prefs(context).edit().putString(LANDED + f.name, "$first|$it").apply() }
        }
    }

    /** ⭐ Asked BEFORE a file lands on [dest]: which file the settings under that name belong to. Null = nobody knows. */
    fun held(context: Context, dest: File): String? =
        if (dest.isFile) landedMark(context, dest) else prefs(context).getString(GONE + dest.name, null)

    /** ⭐ A file has landed on [dest]; [was] is what [held] said before it. ⚠ Before a new note is saved for it. */
    fun landed(context: Context, dest: File, was: String?) {
        val now = markOf(dest)
        if (was != null && was != now) forget(context, dest)
        prefs(context).edit().remove(GONE + dest.name).apply { if (now == null) remove(LANDED + dest.name) else putString(LANDED + dest.name, "$now|$now") }.apply()
    }

    private fun forget(context: Context, f: File) {
        if (LoraNotes.read(f.parentFile ?: return).containsKey(f.name)) LoraNotes.write(f.parentFile!!, f.name, "")
        setFavourite(context, f.name, false)
        prefs(context).edit().apply { listOf(WEIGHT, USE, BASE, FOLDER).forEach { remove(it + f.name) } }.apply()
    }

    /**
     * ⭐ Which file [f] is: its length and its two ends, not all of it (a LoRA is hundreds of MB, and trained weights
     * differ everywhere; the start holds the safetensors header). Null when it is not a file or cannot be read.
     * ⚠ Also the import's same-content check ([LoraImport.contentOf]), so one rule says "the same file" everywhere.
     */
    internal fun markOf(f: File): String? = runCatching {
        if (!f.isFile) return null
        RandomAccessFile(f, "r").use { markOf(it.channel) }
    }.getOrNull()

    /**
     * ⭐ [markOf] read through an open [ch]: a picked document's descriptor ([android.os.ParcelFileDescriptor]) as
     * well as a file. ⚠ Throws when [ch] ends early or a read at a position fails: the caller's runCatching turns
     * that into "unknown". ⚠ A pipe can report size 0 and so read nothing: its mark then names length 0, which
     * [LoraImport.contentOf] takes as unknown. The format is the stored one (`<length>:<sha-256 hex>`), unchanged.
     */
    internal fun markOf(ch: java.nio.channels.FileChannel): String {
        val length = ch.size()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val end = minOf(length, MARK_BYTES)
        val buf = ByteArray(end.toInt())
        readFullyAt(ch, 0L, buf); md.update(buf)
        readFullyAt(ch, length - end, buf); md.update(buf)
        return "$length:" + md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readFullyAt(ch: java.nio.channels.FileChannel, at: Long, buf: ByteArray) {
        val bb = java.nio.ByteBuffer.wrap(buf)
        var pos = at
        while (bb.hasRemaining()) {
            val n = ch.read(bb, pos)
            if (n < 0) throw java.io.EOFException("the file ended at $pos")
            pos += n
        }
    }

    private const val MARK_BYTES = 1L shl 20
    private const val GONE = "gone:"
    private const val LANDED = "landed:"
    private const val WEIGHT = "weight:"
    private const val USE = "used:"
    private const val BASE = "base:"
    private val ZIMAGE_LAYERS = Regex("layers[._][0-9]+[._]attention[._]")

    /**
     * ⭐ An Anima LoRA's DiT depth: its highest `blocks.N` + 1, kohya's `blocks_N_` too, never the LLM adapter's own
     * blocks. Over 2B's 28 is a 2.9B LoRA (40 blocks, [CustomModels.ANIMA_BLOCKS]); 28 or fewer is filed as 2B.
     */
    internal fun animaBlocks(h: String): Int = ANIMA_BLOCK.findAll(h)
        .filterNot { m -> h.lastIndexOf('"', m.range.first).let { q -> "llm_adapter" in h.substring(q + 1, m.range.first) } }
        .maxOfOrNull { it.groupValues[1].toInt() + 1 } ?: 0

    private const val ANIMA_2B_BLOCKS = 28
    private val ANIMA_BLOCK = Regex("(?<![a-z])blocks[._]([0-9]+)[._]")

    /** ⭐ The bases the user set by hand, by file name (the LoRA's ⋮). */
    fun baseOverrides(context: Context): Map<String, Base> =
        prefs(context).all.filterKeys { it.startsWith(BASE) }.mapNotNull { (k, v) ->
            (v as? String)?.let { s -> Base.entries.firstOrNull { it.name == s }?.let { k.removePrefix(BASE) to it } }
        }.toMap()

    /** ⭐ File [name] under [base]; null goes back to what its header says. */
    fun setBase(context: Context, name: String, base: Base?) {
        prefs(context).edit().apply { if (base == null) remove(BASE + name) else putString(BASE + name, base.name) }.apply()
    }

    private const val FOLDER = "folder:"

    /**
     * ⭐⭐ The folders LoRAs were put in, by file name (GitHub #36, the user's call 2026-10-15: user
     * folders inside a family's list, the files staying where they are). A folder exists while a
     * LoRA is in it, so there is no empty folder to keep or to delete.
     */
    fun folders(context: Context): Map<String, String> =
        prefs(context).all.filterKeys { it.startsWith(FOLDER) }
            .mapNotNull { (k, v) -> (v as? String)?.takeIf { it.isNotBlank() }?.let { k.removePrefix(FOLDER) to it } }.toMap()

    /** ⭐ Put [name] in [folder]; null or blank takes it out of every folder. */
    fun setFolder(context: Context, name: String, folder: String?) {
        prefs(context).edit().apply {
            if (folder.isNullOrBlank()) remove(FOLDER + name) else putString(FOLDER + name, folder.trim())
        }.apply()
    }

    /**
     * ⭐ Pure: [names] (already in the picker's order) as folders, alphabetical, each keeping that
     * order inside, then the ones in no folder. [folders] maps a LoRA to its folder.
     */
    fun grouped(names: List<String>, folders: Map<String, String>): Pair<List<Pair<String, List<String>>>, List<String>> {
        val inFolder = names.filter { folders[it] != null }
        val groups = inFolder.groupBy { folders.getValue(it) }.toList().sortedBy { it.first.lowercase() }
        return groups to names.filter { folders[it] == null }
    }

    /** ⭐ Pure: the folders already used by LoRAs of [base] (null = any), for the ⋮ dialog to offer. */
    fun foldersFor(items: List<Item>, folders: Map<String, String>, base: Base?): List<String> =
        items.filter { base == null || it.base == base }.mapNotNull { folders[it.name] }.distinct().sortedBy { it.lowercase() }

    /**
     * ⭐ Pure: [items] filtered to [base] (null = all) and [query], favourites first, then by [sort].
     * ⚠ The picker puts the CHOSEN ones above this, in their own order — the order the engine
     * applies them in is not the user's sort.
     */
    fun arrange(
        items: List<Item>, sort: Sort, base: Base?, query: String,
        favourites: Set<String>, uses: Map<String, Int>,
    ): List<Item> {
        val q = query.trim().lowercase()
        val order: Comparator<Item> = when (sort) {
            Sort.NAME -> compareBy { it.name.lowercase() }
            Sort.NEWEST -> compareByDescending<Item> { it.added }.thenBy { it.name.lowercase() }
            Sort.MOST_USED -> compareByDescending<Item> { uses[it.name] ?: 0 }.thenBy { it.name.lowercase() }
            Sort.SIZE -> compareByDescending<Item> { it.bytes }.thenBy { it.name.lowercase() }
        }
        return items
            .filter { base == null || it.base == base }
            .filter { q.isEmpty() || q in it.name.lowercase() }
            .sortedWith(compareByDescending<Item> { it.name in favourites }.then(order))
    }
}
