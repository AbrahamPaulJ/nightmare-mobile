package com.abrah.nightmare

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.npu.AppAssets
import com.abrah.nightmare.npu.ClipTokenizer
import com.abrah.nightmare.npu.NpuFiles
import com.abrah.nightmare.npu.T5Tokenizer
import java.io.File

/**
 * ⭐⭐ How many tokens a prompt spends — the `23/77` beside a prompt box, as
 * `local-dream` draws it (`PromptCountLabel`).
 *
 * ⚠⚠ **Counted on the phone, not by `/tokenize`.** Upstream asks the backend,
 * and our fork has that endpoint too — but it answers only for the checkpoint a
 * RUNNING backend was launched with, and on this canvas a prompt is usually
 * being written while no backend is up, or while one is up for a different
 * family. A count that appears only after the first Run is not a count.
 *
 * ⚠ So this has to agree with `TextEncoder::tokenizeInfo` by construction:
 * - the SAME parse: [PromptSyntax] is `PromptSyntax.hpp` line for line, so
 *   `(word:1.2)` spends the tokens of `word`, not of the brackets;
 * - the SAME vocabulary — every CLIP `tokenizer.json` a checkpoint ships and the
 *   video assets' vocab/merges were checked equal entry for entry, 2026-09-16;
 * - the SAME arithmetic — each segment encoded ALONE (BPE never merges across a
 *   comma), plus BOS and EOS.
 *
 * ⚠ What it does not count, stated rather than hidden: textual-inversion
 * embeddings (one costs as many places as it has vectors), and the video path's hidden
 * `prompt_modifier` suffix.
 */
object PromptTokens {

    /**
     * What a prompt is measured against — decided by what it is WIRED INTO.
     *
     * ⚠⚠ SD 1.5 and SDXL are the SAME budget: both CLIP encoders are 77 long and
     * share one vocabulary, and upstream counts SDXL with its first tokenizer.
     * What differs is Anima, which counts T5 against 512 and is [ANIMA] below.
     */
    enum class Budget(val max: Int, val weighted: Boolean) {
        /** SD 1.5 / SDXL: `PromptProcessor` weighting, BOS + EOS. */
        CLIP(77, weighted = true),
        /** Video: the raw text goes to CLIP, no weighting syntax. */
        CLIP_RAW(77, weighted = false),
        /**
         * ⚠ npuforge SDXL: up to THREE 77-token chunks, each with its own BOS
         * and EOS — `processChunkedPrompt` in the backend. Counted the same way:
         * content tokens plus two per chunk used.
         */
        CLIP_LONG(231, weighted = true),
        /** npuforge's SDXL Swap v2 template: SIX chunks (`462_masked_v1`), counted as [CLIP_LONG]. */
        CLIP_LONG_6(462, weighted = true),
        /**
         * ⚠ Anima: T5 against `anima_text_seq_len` (512), plus ONE trailing
         * EOS and no BOS — `TextEncoder::tokenizeInfo`'s Anima branch. ⚠⚠ Never
         * a CLIP number: the budget is T5's, so it needs the T5 vocabulary.
         */
        ANIMA(512, weighted = true),
    }

    data class Count(val used: Int, val max: Int) {
        val over get() = used > max
        val label get() = "$used/$max"
    }

    /**
     * ⚠ Compose state, so the canvas's draw pass and the inspector both redraw
     * the moment the vocabulary finishes loading — it is read on an IO thread
     * after the first frame has already been drawn.
     */
    private var clip by mutableStateOf<ClipTokenizer?>(null)

    /** ⚠ Anima's counter — a separate vocabulary, loaded alongside ([ensureLoaded]). */
    private var t5 by mutableStateOf<T5Tokenizer?>(null)

    @Volatile private var loading = false

    private val cache = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Int>?) = size > 256
    }

    /**
     * ⚠ Idempotent and cheap when done; call from anywhere a count may be shown.
     * The first call parses a ~3.6 MB JSON, so it must be off the main thread.
     */
    fun ensureLoaded(context: Context) {
        if ((clip != null && t5 != null) || loading) return
        loading = true
        try {
            if (clip == null) clip = runCatching { findSource(context) }.getOrNull()
            if (t5 == null) t5 = runCatching { findT5(context) }.getOrNull()
            if (t5 == null && ModelCatalog.all.any { it.family == Family.ANIMA_DIT && it.installed(context) }) {
                t5 = runCatching { fetchT5(context) }.getOrNull()
            }
            // ⭐ TG-021: a phone with only SDXL MNN imports (Fancy AI / Local Dream zips) had no CLIP vocabulary this
            // parser reads, so an SDXL MNN prompt showed no count and no over-limit warning at 346 tokens.
            if (clip == null && ModelCatalog.all.any { it.family in CLIP_FAMILIES && it.installed(context) }) {
                clip = runCatching { fetchClip(context) }.getOrNull()
            }
        } finally {
            loading = false
        }
    }

    /**
     * ⚠ An installed Anima checkpoint's `tokenizer_t5.json`, or the video path's
     * `t5_unigram.tsv` — the same 32100 pieces (checked 2026-09-16).
     */
    private fun findT5(context: Context): T5Tokenizer? {
        t5File(context).takeIf { it.isFile && it.length() == T5_BYTES }
            ?.let { T5Tokenizer.fromTokenizerJson(it) }?.let { return it }
        ModelCatalog.root(context).listFiles()
            ?.map { File(it, "tokenizer_t5.json") }
            ?.filter { it.isFile }
            ?.forEach { f -> T5Tokenizer.fromTokenizerJson(f)?.let { return it } }
        if (NpuFiles.hasAsset(context, "t5_unigram.tsv")) return T5Tokenizer(context)
        return null
    }

    /**
     * ⭐ Anima DiT's counter vocabulary. Its package carries Qwen's tokenizer only (the
     * engine has T5's built in), so a phone with no NPU Anima and no video models has no
     * T5 pieces at all. Fetched ONCE, 1.4 MB, by the shared downloader (mirror, size
     * check). ⚠ Not a catalogue file: adding one would turn every installed Anima DiT
     * into "Repair".
     */
    private const val T5_URL = "https://huggingface.co/google-t5/t5-base/resolve/a9723ea7f1b39c1eae772870f3b547bf6ef7e6c1/tokenizer.json"
    private const val T5_BYTES = 1_389_353L

    private fun t5File(context: Context) = File(context.filesDir, "tokenizer_t5.json")

    /**
     * ⭐ SD 1.5 / SDXL's counter vocabulary when no installed model carries one this parser reads ([findSource]; TG-021).
     * OpenAI's CLIP ViT-L/14 `tokenizer.json`: the vocabulary both SDXL encoders share. Fetched ONCE, 2.2 MB, as [fetchT5].
     */
    private const val CLIP_URL = "https://huggingface.co/openai/clip-vit-large-patch14/resolve/32bd64288804d66eefd0ccbe215aa642df71cc41/tokenizer.json"
    private const val CLIP_BYTES = 2_224_003L
    private val CLIP_FAMILIES = setOf(Family.SD15, Family.SD15_SWAP, Family.SDXL, Family.SDXL_SWAP)

    private fun clipFile(context: Context) = File(context.filesDir, "tokenizer_clip.json")

    private fun fetchClip(context: Context): ClipTokenizer? {
        val f = clipFile(context)
        ModelInstaller.fetch(CLIP_URL, f, CLIP_BYTES, "downloading", {})
        return ClipTokenizer.fromTokenizerJson(f)
    }

    private fun fetchT5(context: Context): T5Tokenizer? {
        val f = t5File(context)
        ModelInstaller.fetch(T5_URL, f, T5_BYTES, "downloading", {})
        return T5Tokenizer.fromTokenizerJson(f)
    }

    private fun findSource(context: Context): ClipTokenizer? {
        clipFile(context).takeIf { it.isFile && it.length() == CLIP_BYTES }
            ?.let { f -> runCatching { ClipTokenizer.fromTokenizerJson(f) }.getOrNull() }?.let { return it }
        // ⚠ Any installed checkpoint's file will do — the vocabularies are one.
        ModelCatalog.root(context).listFiles()
            ?.filter { File(it, "tokenizer.json").isFile }
            // ⚠⚠ An Anima directory's `tokenizer.json` is Qwen's, not CLIP's.
            ?.filterNot { File(it, "tokenizer_t5.json").isFile }
            ?.forEach { dir ->
                // ⚠ One file that does not parse (a partial copy, another app's format) skips that folder, never the search.
                runCatching { ClipTokenizer.fromTokenizerJson(File(dir, "tokenizer.json")) }.getOrNull()?.let { return it }
            }
        if (NpuFiles.hasAsset(context, "clip_vocab.json") &&
            NpuFiles.hasAsset(context, "clip_merges.txt")) {
            AppAssets.load(context)
            return ClipTokenizer(context)
        }
        return null
    }

    /** ⚠ Diagnostic (the `prompt_tokens` harness op): which vocabularies are loaded, and the budget a model's sampler gets. */
    internal fun loadedVocabularies(): String = "clip=${clip != null} t5=${t5 != null}"
    internal fun budgetForModel(spec: ModelSpec): Budget? = specBudget(spec)

    /** Null when the text is blank, there is no budget, or that budget's vocabulary is not loaded. */
    fun count(raw: String, budget: Budget?): Count? {
        // ⭐ `<lora:…>` tags never reach the encoder ([PromptLoras]), so they cost no tokens.
        val text = PromptLoras.extract(raw).text
        if (budget == null || text.isBlank()) return null
        val key = "${budget.name}:$text"
        val used = synchronized(cache) {
            cache[key] ?: run {
                val segments = if (budget.weighted) PromptSyntax.segments(text) else listOf(text)
                // ⚠ Parenthesised: a bare `if {} else {}.also` caches only the else.
                (if (budget == Budget.ANIMA) {
                    val tok = t5 ?: return null
                    segments.sumOf { tok.encodeRaw(it).size } + 1
                } else if (budget == Budget.CLIP_LONG || budget == Budget.CLIP_LONG_6) {
                    val tok = clip ?: return null
                    val content = segments.sumOf { tok.encodeRaw(it).size }
                    content + 2 * ((content + 74) / 75).coerceIn(1, budget.max / 77)
                } else {
                    val tok = clip ?: return null
                    segments.sumOf { tok.encodeRaw(it).size } + 2
                }).also { cache[key] = it }
            }
        }
        return Count(used, budget.max)
    }

    /** ⭐ The count of a "prompt" box: with the model's fixed prompt in front ([PromptPrefix]), as the engine gets it. Another box's is its own. */
    fun countBox(name: String, raw: String, budget: Budget?, prefix: String): Count? =
        count(if (name == "prompt") PromptPrefix.join(prefix, raw) else raw, budget)

    /** ⚠ The ports text travels on: a picture or a clip wired into a sampler says nothing about its maker's words. */
    private val TEXT_PORTS = setOf("prompt", "cond")

    /**
     * ⭐ The budget for the prose of node [nodeId]: the TIGHTEST of every sampler its text
     * feeds, or the selected model's family for a Prompt node that feeds nothing yet.
     *
     * ⚠ Tightest, because a prompt shared between an SD 1.5 sampler and an Anima
     * one is cut at 77 on the first — the number that matters is the one where
     * the text stops being read.
     */
    fun budgetFor(graph: Graph, nodeId: String): Budget? {
        val consumers = graph.nodes.filter { n -> n.inputs.any { (port, from) -> port in TEXT_PORTS && from.node == nodeId } }
        // ⚠ Wan reads umT5, whose tokenizer this counter does not have: no number beats a wrong one.
        if (consumers.any { it.type in com.abrah.nightmare.WAN_TYPES }) return null
        val budgets = consumers.mapNotNull { budgetOf(it) }
        if (budgets.isNotEmpty()) return budgets.minBy { it.max }
        // ⚠⚠ The selected model answers for ONE case, a Prompt node wired to nothing. GitHub #25: a prompt into
        // FLUX.2 Klein 9B showed `67/77`, the top bar's SDXL model. The Music node's Lyrics showed `976/512`,
        // Anima's: a node with words of its own (Music, a video node's part prompts, a plugin's) is no image prompt.
        if (consumers.isNotEmpty() || graph.byId[nodeId]?.type != PromptNode.name) return null
        return specBudget(SelectedModel.spec)
    }

    private fun budgetOf(consumer: Node): Budget? = when {
        consumer.type == "nd.sample" -> Budget.CLIP_RAW
        consumer.type in IMAGE_SAMPLER_TYPES ->
            ModelCatalog.byId(consumer.params["model"].orEmpty())?.let { specBudget(it, consumer) }
                ?: when {
                    consumer.type.startsWith("anima.") || consumer.type.startsWith("animadit.") -> Budget.ANIMA
                    consumer.type.startsWith("sdxl.") || consumer.type.startsWith("sd15.") -> Budget.CLIP
                    else -> null
                }
        else -> null
    }

    private fun specBudget(spec: ModelSpec, sampler: Node? = null): Budget? =
        when {
            // ⭐ The 231-token SD 1.5 graph is the 512² one only ([ModelSpec.longPromptPatch]).
            spec.longPromptPatch != null && sampler != null && !atBase(sampler) -> familyBudget(spec.family)
            spec.promptTokens >= Budget.CLIP_LONG_6.max -> Budget.CLIP_LONG_6
            spec.promptTokens > 77 -> Budget.CLIP_LONG
            else -> familyBudget(spec.family)
        }

    private fun atBase(n: Node): Boolean {
        val w = n.params["width"]?.toIntOrNull() ?: return true
        val h = n.params["height"]?.toIntOrNull() ?: return true
        return Res(w, h) == ModelCatalog.SD15_NPU_RES
    }

    /**
     * ⚠ Null for the DiT families: they read the prompt WHOLE through a Qwen3
     * text encoder (upstream counts it unchunked), and this counter has no Qwen
     * vocabulary. No counter beats a CLIP number that means nothing there.
     */
    private fun familyBudget(f: Family): Budget? = when (f) {
        Family.SD15, Family.SD15_SWAP, Family.SDXL, Family.SDXL_SWAP -> Budget.CLIP
        // ⚠ Anima DiT: the engine reads past 512 (sd.cpp pads, never cuts), but 512 is
        // what Anima was trained on, so the counter warns there (the user's call, 2026-10-13).
        Family.ANIMA, Family.ANIMA_DIT -> Budget.ANIMA
        // ⚠ Wan: umT5, whose tokenizer this counter does not have.
        Family.FLUX2, Family.ZIMAGE, Family.QWEN21, Family.KREA2, Family.WAN, Family.MOSS, Family.IDEOGRAM, Family.IDEOGRAM46, Family.KREA2_EDIT, Family.FLUX3, Family.FLUX1, Family.FIBO2, Family.H3IMAGE -> null
    }
}

/**
 * ⚠⚠ `PromptSyntax.hpp`'s parse (`PromptProcessor.hpp`'s until 2026-12-24), ported LINE FOR LINE:
 * the text segments the backend hands its tokenizer one at a time.
 *
 * ⚠ Only the segment TEXT is kept: a weight changes an embedding's scale, never
 * how many tokens it spends. Pure, so it is JVM-tested against the C++ by hand.
 */
object PromptSyntax {

    private class Group(val children: MutableList<Any> = mutableListOf())

    fun segments(prompt: String): List<String> {
        val root = Group()
        val stack = ArrayDeque<Group>().apply { addLast(root) }
        val cur = StringBuilder()

        fun emit(text: String) {
            val t = text.trim(' ', '\t', '\r', '\n')
            if (t.isNotEmpty()) stack.last().children.add(t)
        }
        fun flush() {
            if (cur.isNotEmpty()) emit(cur.toString())
            cur.setLength(0)
        }
        fun isWs(c: Char) = c == ' ' || c == '\t' || c == '\r' || c == '\n'

        var i = 0
        val n = prompt.length
        while (i < n) {
            val c = prompt[i]
            if (c == '\\' && i + 1 < n && prompt[i + 1] in "()[]\\,:") {
                cur.append(prompt[i + 1]); i += 2; continue
            }
            if (isWs(c)) {
                // ⚠ A space survives only before an ordinary character — the
                // C++ drops it before a bracket, a comma, a space or a tab.
                if (cur.isNotEmpty() && i + 1 < n && prompt[i + 1] !in "()[], \t") cur.append(' ')
                i++; continue
            }
            when (c) {
                '(', '[' -> {
                    flush()
                    val g = Group()
                    stack.last().children.add(g)
                    stack.addLast(g)
                }
                ')' -> {
                    if (cur.isNotEmpty()) {
                        val colon = cur.lastIndexOf(":")
                        val weighted = colon >= 0 && stack.size > 1 &&
                            isWeight(cur.substring(colon + 1).trim(' ', '\t', '\r', '\n'))
                        if (weighted) {
                            emit(cur.substring(0, colon)); cur.setLength(0)
                        } else flush()
                    }
                    if (stack.size > 1) stack.removeLast()
                }
                ']' -> {
                    flush()
                    if (stack.size > 1) stack.removeLast()
                }
                ',' -> {
                    flush()
                    stack.last().children.add(",")
                }
                else -> cur.append(c)
            }
            i++
        }
        flush()

        val out = ArrayList<String>()
        fun walk(g: Group) {
            for (ch in g.children) if (ch is Group) walk(ch) else out.add(ch as String)
        }
        walk(root)
        return out
    }

    /**
     * `readWeight` in `PromptSyntax.hpp`: a sign, digits and dots, all of it one finite number (`1.3`,
     * `.5`, `-1`), the forms A1111 reads. ⚠ `50mm lens`, `nancy` and `1e2` are text: until 2026-12-24
     * the C++ took any LEADING number for a weight (`std::stof`), with "nan" and "inf" for numbers.
     * ⚠ `[0-9]`, not `\d`: on Android `\d` is every Unicode digit, and `toFloat` reads ASCII ones only.
     */
    private fun isWeight(s: String) = WEIGHT.matches(s) && s.toFloatOrNull()?.isFinite() == true

    private val WEIGHT = Regex("""[+-]?([0-9]+\.?[0-9]*|\.[0-9]+)""")
}
