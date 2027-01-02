package com.abrah.nightmare.vlm

import com.abrah.nightmare.CustomModels
import com.abrah.nightmare.HexAnima
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.RemoteFile
import com.abrah.nightmare.SharedFiles
import java.io.File

/**
 * ⭐⭐ TG-009: which language model Enhance and Describe run on. The owner's answer (2026-12-24, "installed encoder as
 * fallback"): the shipped model ([VisionDescriber.FILES]) whenever it is downloaded; only when it is not, the text
 * encoder an installed image model already has, so no 2.8 GB download is needed. The dialog names the model in use and
 * keeps the download one tap away. No Settings choice; for Enhance, its window picks among those on the phone ([choices]).
 *
 * The encoders are stock llama.cpp chat GGUFs that keep their output head (`docs/FLORENCE.md` §8):
 * - Qwen3-VL-4B Instruct Q4_0 (bartowski): Krea 2, FLUX.3 Klein, Fibo 2.0, MiniMax H3 Image, H3 and H3 Ref; Fibo's
 *   three entries and H3 Ref also install its f16 vision projector, so Describe can run there too;
 * - Qwen3-VL-8B Instruct Q4_0: Qwen Image 2.1 (bartowski, with its f16 projector) and Ideogram 4 and 4.6 (unsloth, none);
 * - Qwen3-8B Q4_0 (bartowski): FLUX.2 Klein 9B; Qwen3.5-9B Q4_0 (unsloth): the four MOSS models. Text only.
 * ⚠ Not FLUX.2 Klein 4B's nor Z-Image's (TG-079): that `llm.gguf` is Qwen3-4B's weights alone. It has no metadata at all (no
 *   architecture, tokenizer or chat template) and PyTorch's tensor names, so llama.cpp cannot load it.
 *
 * Each file is matched by the catalogue's exact url, name and size, and found in the folder of any catalogue model that
 * lists it (a file is ONE file wherever it is listed, `docs/ALPHA.md` §2), its [SharedFiles] reference followed. ⭐ In an
 * import's folder (TG-079: an imported Klein 9B downloads that same encoder) its size and its two ends must be the
 * published file's ([ENDS]), so a person's own file of the same name is never used. A projector pairs only with the model of its own repository, wherever each lives:
 * Fibo 2.0 Dev and H3 Ref usually hold the projector while the 4B sits in Krea 2's or FastH3's folder.
 *
 * Pure apart from [copyIn], so the order and every guard are tested without a phone (`PromptSourcesTest`).
 */
internal object PromptSources {

    /** What a source is. [big]: the 8B and 9B files, 4.8 to 5.4 GB, kept off the routes they cannot run on ([usable]). */
    enum class Kind(val label: String, val big: Boolean, val layers: Int, internal val kvBytes: Long = KV_BYTES) {
        SHIPPED("Qwen3-VL 4B", false, 36),
        VL4B("Qwen3-VL 4B", false, 36),
        VL8B("Qwen3-VL 8B", true, 36),
        QWEN3_8B("Qwen3 8B", true, 36),
        QWEN35_9B("Qwen3.5 9B", true, 32),
        /** ⭐ The Chat's own download ([PhoneChat]), never one of [ENCODERS]: Enhance and Describe do not see it. */
        QWEN35_4B("Qwen3.5 4B", false, 32, QWEN35_4B_KV),
    }

    /**
     * One model the prompt LLM can run on: [model], and the vision projector Describe needs ([mmproj], or null for a
     * text-only one). [from]: the image model whose folder lends it, null for the shipped download.
     */
    data class Source(
        val kind: Kind,
        val model: File,
        val modelBytes: Long,
        val mmproj: File? = null,
        val mmprojBytes: Long = 0L,
        val from: String? = null,
    ) {
        val shipped: Boolean get() = kind == Kind.SHIPPED

        /** ⭐ Its learned NPU sessions' name ([prefKey]): every DiT encoder is called `llm.gguf`, so the size goes with it. */
        val key: String get() = "${model.name}:$modelBytes"

        /** ⭐ Its files are still there, whole ([VisionDescriber.nextRoute]'s `fileOk`). */
        fun whole(): Boolean = model.length() == modelBytes && (mmproj == null || mmproj.length() == mmprojBytes)
    }

    /** One installed copy of a catalogue file, and the catalogue model whose folder holds it. */
    data class Copy(val file: File, val from: String)

    /** One stock encoder the catalogue installs, and the projector from the same repository, if there is one. */
    class Encoder(val kind: Kind, val llm: RemoteFile, val vision: RemoteFile? = null)

    private const val HF = "https://huggingface.co/"

    val VL4B = RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L)
    val VL4B_VISION = RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/mmproj-Qwen_Qwen3-VL-4B-Instruct-f16.gguf", "llm_vision.gguf", 836_180_256L)
    val VL8B = RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-8B-Instruct-GGUF/resolve/6398fcccbd940691854d2cffd85b435ed8eee4ca/Qwen_Qwen3-VL-8B-Instruct-Q4_0.gguf", "llm.gguf", 4_787_333_600L)
    val VL8B_VISION = RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-8B-Instruct-GGUF/resolve/6398fcccbd940691854d2cffd85b435ed8eee4ca/mmproj-Qwen_Qwen3-VL-8B-Instruct-f16.gguf", "llm_vision.gguf", 1_159_029_920L)
    val VL8B_UNSLOTH = RemoteFile(HF + "unsloth/Qwen3-VL-8B-Instruct-GGUF/resolve/b93a7ee713758252c555be4210c00540df954dc2/Qwen3-VL-8B-Instruct-Q4_0.gguf", "llm.gguf", 4_787_333_984L)
    val QWEN3_8B = RemoteFile(HF + "bartowski/Qwen_Qwen3-8B-GGUF/resolve/0b69f75b7472688e6808490aa2b85efdb81b5ce7/Qwen_Qwen3-8B-Q4_0.gguf", "llm.gguf", 4_787_332_640L)
    val QWEN35_9B = RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L)

    /**
     * ⭐ [SharedFiles.endsDigest] of each published file: the first 4 MiB hold the GGUF header (architecture, tokenizer, chat
     * template), the last 4 its last weights. A fine-tune, another quant or a slimmed file ends differently.
     */
    val ENDS: Map<RemoteFile, String> = mapOf(
        VL4B to "b9a095d448453f7573bdb188f8fbc09c",
        VL4B_VISION to "37c3c17c4e149cd8f1c63d98e7ddbdfc",
        VL8B to "b4eee99dbf56de57d95798008bc84007",
        VL8B_VISION to "59cdb06038131389bbf28b5e8ff13571",
        VL8B_UNSLOTH to "0f4432d442a1c6fd58ce2197679115dd",
        QWEN3_8B to "584398001fb22a97e98eff3c265306b1",
        QWEN35_9B to "27f721634e005bbbbe0aac79f165c852",
    )

    /** ⭐ The owner's order after the shipped model: the 4B first (the shipped model's size), then the 8Bs, then MOSS's 9B. */
    val ENCODERS: List<Encoder> = listOf(
        Encoder(Kind.VL4B, VL4B, VL4B_VISION),
        Encoder(Kind.VL8B, VL8B, VL8B_VISION),
        Encoder(Kind.VL8B, VL8B_UNSLOTH),
        Encoder(Kind.QWEN3_8B, QWEN3_8B),
        Encoder(Kind.QWEN35_9B, QWEN35_9B),
    )

    /**
     * ⭐ Every source on this phone, in order: [shipped] (the download, when whole) first, then each [ENCODERS] entry [find]
     * locates, with its own projector when [find] locates that too.
     */
    fun installed(shipped: Source?, find: (RemoteFile) -> Copy?): List<Source> = listOfNotNull(shipped) +
        ENCODERS.mapNotNull { e ->
            val llm = find(e.llm) ?: return@mapNotNull null
            val vision = e.vision?.let(find)
            Source(e.kind, llm.file, e.llm.bytes, vision?.file, vision?.let { e.vision?.bytes } ?: 0L, llm.from)
        }

    /** What the phone allows: two NPU sessions (v75 and newer) or one (v73), its RAM (0 = unknown), and the big models that failed. */
    data class Env(
        val twoSessions: Boolean, val ramBytes: Long, val oneSession: Boolean = false, val failedHere: (Source) -> Boolean = { false },
    )

    /**
     * ⭐⭐ The skeptic's guards (TG-009):
     * - a picture needs a projector: Describe runs only on the shipped pair, the 4B with its projector (Fibo, H3 Ref) and,
     *   on the 16 GB class only, Qwen Image's 8B with its own; never on MOSS (its 918 MB projector is not installed);
     * - the 8B and 9B only where two NPU sessions open (v75 and newer): on the CPU alone (v69, a phone with no Snapdragon)
     *   a 900-token H3 answer from 5 GB takes minutes and risks the low-memory killer. ⭐ With one session (v73) only for
     *   Enhance and only when the person picked it ([byChoice]; Abraham, 2026-12-28), part of it on the CPU ([npuLayers]);
     * - a big model that did not load here is passed over ([Env.failedHere]) rather than walked down to the CPU.
     */
    fun usable(s: Source, picture: Boolean, env: Env, byChoice: Boolean = false): Boolean = when {
        picture && s.mmproj == null -> false
        picture && s.kind.big && env.ramBytes < Prefs.LOWRAM_BELOW_BYTES -> false
        s.kind.big && !env.twoSessions && !(byChoice && env.oneSession && !picture) -> false
        s.kind.big && env.failedHere(s) -> false
        else -> true
    }

    /**
     * ⭐ The source a call runs on: the first [usable] one, the shipped download first. [pin] (the harness's A/B) takes
     * that kind if it is installed and usable, in place of the order. [chosen] (Enhance's window) goes first while it is
     * there; deleted, or not loading here, the order stands again.
     */
    fun pick(sources: List<Source>, picture: Boolean, env: Env, pin: Kind? = null, chosen: Kind? = null): Source? {
        fun named(kind: Kind) = sources.firstOrNull { it.kind == kind && usable(it, picture, env, byChoice = true) }
        return if (pin != null) named(pin) else chosen?.let(::named) ?: sources.firstOrNull { usable(it, picture, env) }
    }

    /** ⭐ What Enhance's window offers: each model once (Qwen Image's and Ideogram's 8B are the same one), in the order's order. */
    fun choices(sources: List<Source>, env: Env): List<Source> = 
        sources.filter { usable(it, picture = false, env, byChoice = true) }.distinctBy { it.kind }

    /**
     * ⭐ Where [f] is installed under [root] (the models folder), or null: the folder of each catalogue model that lists it
     * by url, name and size ([ModelCatalog.listers]), the file itself at its exact size or the one its `.ref` points at.
     * ⚠ A slimmed MOSS folder is skipped ([HexAnima.mossSlimmed]): its `llm.gguf` is a header and a hole of the same length,
     * which passes every size check and holds no weights.
     * ⭐ Last, the folders of [imports], where the size is not enough: [endsOf] must say it is the published file.
     */
    fun copyIn(
        root: File, f: RemoteFile, imports: List<ModelSpec> = CustomModels.registered, endsOf: (File) -> String? = ::endsOf,
    ): Copy? {
        for (spec in ModelCatalog.listers(f)) {
            if (spec.isCustom) continue
            return Copy(wholeIn(File(root, spec.id), f) ?: continue, spec.label)
        }
        val known = ENDS[f] ?: return null
        for (spec in imports) {
            val file = wholeIn(File(root, spec.id), f) ?: continue
            if (endsOf(file) == known) return Copy(file, spec.label)
        }
        return null
    }

    /** [f] as [dir]'s model reads it, at its exact size and not slimmed. */
    private fun wholeIn(dir: File, f: RemoteFile): File? {
        val file = File(dir, f.name).takeIf { it.length() == f.bytes }
            ?: SharedFiles.target(dir, f.name)?.takeIf { it.length() == f.bytes }
            ?: return null
        return file.takeUnless { HexAnima.mossSlimmed(dir) || HexAnima.mossSlimmed(file.parentFile ?: dir) }
    }

    private val ends = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** ⚠ Reads 8 MiB, once per file as it is now: the dialogs ask which model they run on each time they open. */
    private fun endsOf(file: File): String? {
        val key = "${file.path}|${file.length()}|${file.lastModified()}"
        return ends[key] ?: runCatching { SharedFiles.endsDigest(file) }.getOrNull()?.also { ends[key] = it }
    }

    /**
     * ⭐ Memory a call needs free before it loads, or the checkpoint goes out first ([VisionDescriber.unloadFor]): the files
     * it loads plus 1 GiB (context, compute, the projector's work), never below the 5 GiB the shipped model was measured with.
     */
    fun needFree(s: Source, withProjector: Boolean, ctxTokens: Int = CTX, split: Boolean = false, keep: Boolean = false): Long =
        maxOf(MIN_FREE, s.modelBytes + (if (withProjector) s.mmprojBytes else 0L) + (1L shl 30)) +
            (ctxTokens - CTX) * s.kind.kvBytes + (if (split) SPLIT_BYTES else 0L) + (if (keep) KEPT_BYTES else 0L)

    /** ⭐ What engine 5 keeps of the Chat's beginning, so it is not read again: at most four states of about 50 MB (`engines/vlm/kept_prefix.h`). */
    private const val KEPT_BYTES = 200L shl 20

    /** ⭐ A second working buffer, the CPU's, when a model is split: the NPU's measured 446 MiB (`docs/FLORENCE.md` §6), rounded up. */
    private const val SPLIT_BYTES = 512L shl 20

    /**
     * ⭐ How many layers go to the NPU: all, but for a big model on ONE session, whose ~3.5 GB window is smaller than the file.
     * There [WINDOW_WEIGHTS] of it, counted with the file's average layer, which its two token tables make larger than a real
     * one: 24 of an 8B's 36 (~2.4 GiB) and 19 of the 9B's 32 (~2.2 GiB), the context and working memory beside them. The rest
     * runs on the CPU.
     */
    fun npuLayers(s: Source, devices: String, less: Boolean = false): Int = when {
        devices == "none" -> 0
        less && splits(s, devices) -> (LESS_WEIGHTS * s.kind.layers / s.modelBytes).toInt()
        less && devices == "HTP0" -> s.kind.layers + 1 - LESS_LAYERS
        splits(s, devices) -> (WINDOW_WEIGHTS * s.kind.layers / s.modelBytes).toInt()
        else -> 99
    }

    fun splits(s: Source, devices: String): Boolean = s.kind.big && devices == "HTP0"

    private const val WINDOW_WEIGHTS = 3L shl 30

    /** Whether [s] fits the sessions of [devices] with its weights in their ~3.5 GB windows ([VisionDescriber.Route.lowMap]). */
    fun fitsWindows(s: Source, devices: String): Boolean = splits(s, devices) || s.modelBytes <= WINDOW_WEIGHTS * devices.split(',').size

    /** ⭐ After a crash there ([VisionDescriber.Route.less]): 16 of an 8B's 36 layers, 12 of the 9B's 32. ⚠ Counted from a log (GitHub #248), not run on such a phone. */
    private const val LESS_WEIGHTS = 2L shl 30

    /**
     * ⭐ The layers a 4B leaves to the CPU after a crash there (GitHub #257; the engine counts its output as one more layer). Every buffer a session has
     * touched stays mapped. Counted from that log and the file: 3,458 MB of the Chat's model went in, the next 576 MB (its layers 23 to 31) did not.
     * With the token table out of it ([VlmService.K_HOSTBUF_OFF]) all layers need 3,485 MB, and without these four about 3,180 MB. The context
     * stays whole, so the Chat forgets nothing. ⚠ Counted, not run on such a phone.
     */
    private const val LESS_LAYERS = 4

    /** The context every call loads with, in tokens. */
    const val CTX = 4096

    /** A token's keys and values in a Qwen3 4B or 8B: 36 layers x 8 heads x 128 x 2, 16 bit. */
    private const val KV_BYTES = 36L * 8 * 128 * 2 * 2

    /** Qwen3.5-4B's: one layer in four keeps them (its file's header): 8 layers x 4 heads x 256 x 2, 16 bit. */
    private const val QWEN35_4B_KV = 8L * 4 * 256 * 2 * 2

    /**
     * ⭐ The context [ask] needs: twice the usual one for long instructions of the person's own. Counted from the bytes, 3 to a
     * token: English has about 4, Russian and Chinese 3 to 5, so it errs toward more room. [picture]: the tokens a picture takes of it. [less]: half the usual one where the question and its answer fit.
     */
    fun ctxFor(ask: VisionPrompts.Ask, picture: Int = 0, less: Boolean = false): Int {
        if (ask.ctx > 0) return ask.ctx
        val tokens = (ask.system.toByteArray().size + ask.user.toByteArray().size) / 3 + ask.maxTokens + picture
        return if (tokens > CTX) 2 * CTX else if (less && tokens <= CTX / 2) CTX / 2 else CTX
    }

    /** The shipped model's measured floor (`docs/FLORENCE.md` §6), unchanged for it. */
    const val MIN_FREE = 5L shl 30

    /**
     * ⭐ A learned-route pref's name for [s]: the shipped model keeps the names it always had (a phone that learned one NPU
     * session for it, GitHub #151, keeps that); every other model has its own, so a 9B that fails on two sessions never
     * moves the 4B's Describe off the NPU.
     */
    fun prefKey(base: String, s: Source): String = if (s.shipped) base else "$base:${s.key}"

    /** ⭐ The name the dialogs show: the model, and the image model it comes from. */
    fun shown(s: Source, shippedLabel: String): Pair<String, String?> =
        if (s.shipped) shippedLabel to null else s.kind.label to s.from

    /** ⭐ A harness pin by name (`shipped`, `vl4b`, `vl8b`, `qwen3_8b`, `qwen35_9b`), or null. */
    fun kindNamed(name: String?): Kind? = Kind.entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }

    /**
     * ⭐ The answer without a think block: the engine starts a thinking model in its non-thinking form, and this is the
     * guard if one still writes one. A block cut off by the token limit leaves nothing; a lone closing tag drops what
     * came before it.
     */
    fun stripThink(raw: String): String {
        if (!raw.contains("think>")) return raw
        var s = raw.replace(Regex("(?s)<think>.*?</think>"), "")
        val open = s.indexOf("<think>")
        if (open >= 0) s = s.substring(0, open)
        val close = s.lastIndexOf("</think>")
        if (close >= 0) s = s.substring(close + "</think>".length)
        return s.trim()
    }
}
