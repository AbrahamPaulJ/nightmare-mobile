package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * ⭐⭐⭐ **Find LoRAs on CivitAI and Hugging Face (SD 1.5, SDXL, Anima, the DiT families), and turn one into
 * a URL and a size the app's one downloader can fetch** (`docs/LORA-BROWSER.md`).
 *
 * ⚠⚠ Everything here was MEASURED before it was written (2026-10-06/07, §1 of
 * that doc), and the shape follows the measurements, not the APIs' docs:
 * - CivitAI answers `451 REGION_BLOCKED` to search from Australia but not to a
 *   download or a model looked up by id — so every call maps 451 to
 *   [Failure.RegionBlocked] and the UI offers the paste-a-link route.
 * - 32 of 40 popular LoRAs refuse a download without the user's key (401); with
 *   it 28 open and 4 are paid early access (403 + a deadline).
 * - The download is a 307 to a pre-signed storage URL. [resolve] follows it BY
 *   HAND so the key never travels to the storage host, and asks that host for
 *   the exact length — [ModelInstaller.fetch] checks the file against it.
 *
 * ⚠ Blocking network calls: call from `Dispatchers.IO`.
 */
object LoraSources {

    enum class Source { CIVITAI, HUGGINGFACE }

    /**
     * ⭐ What the browser serves. SD 1.5 and SDXL (the user's call, 2026-10-07): the Swap models
     * are the only SD ones that can APPLY a LoRA; a plain QNN graph has its weights baked.
     * ⭐ Anima since 1.6.146 (verified: both file formats bind, `docs/ANIMA-GGML.md` §6), and the
     * four DiT families as [experimental] (the user's call, 2026-10-13: "only some work, some take
     * a long time … sometimes with corrupt outputs"): the browser and the picker say so.
     *
     * ⚠ Names MEASURED on CivitAI's API 2026-10-13 (each filter returned 20 LoRAs of that base):
     * `Qwen` is the older Qwen-Image, not 2.1; Klein's 4B and 9B LoRAs do not cross over.
     * ⚠ `Pony V7` is not here on purpose: it is AuraFlow, not SDXL.
     */
    enum class Target(
        val label: String,
        val civitai: List<String>,
        val hfBases: List<String>,
        val experimental: Boolean = false,
        /** ⚠ How CivitAI's names of this family's bases begin, the ones not in [civitai] too: their LoRAs are not another family's. */
        val kin: List<String> = civitai,
    ) {
        SD15(
            "SD 1.5",
            listOf("SD 1.5", "SD 1.5 LCM", "SD 1.5 Hyper"),
            listOf("stable-diffusion-v1-5/stable-diffusion-v1-5", "runwayml/stable-diffusion-v1-5"),
            kin = listOf("SD 1."),
        ),
        SDXL(
            "SDXL",
            listOf("SDXL 1.0", "Illustrious", "Pony", "NoobAI", "SDXL Lightning", "SDXL Hyper"),
            listOf(
                "stabilityai/stable-diffusion-xl-base-1.0",
                "OnomaAIResearch/Illustrious-xl-early-release-v0",
                "OnomaAIResearch/Illustrious-XL-v1.0",
            ),
            kin = listOf("SDXL", "Illustrious", "NoobAI"),
        ),
        ANIMA("Anima", listOf("Anima"), listOf("circlestone-labs/Anima")),
        FLUX2(
            "FLUX.2 Klein",
            listOf("Flux.2 Klein 4B", "Flux.2 Klein 4B-base", "Flux.2 Klein 9B", "Flux.2 Klein 9B-base"),
            listOf(
                "black-forest-labs/FLUX.2-klein-4B", "black-forest-labs/FLUX.2-klein-base-4B",
                "black-forest-labs/FLUX.2-klein-9B", "black-forest-labs/FLUX.2-klein-base-9B",
            ),
            experimental = true,
        ),
        ZIMAGE(
            "Z-Image",
            listOf("ZImageTurbo", "ZImageBase"),
            listOf("Tongyi-MAI/Z-Image-Turbo", "Tongyi-MAI/Z-Image"),
            experimental = true,
        ),
        QWEN("Qwen 2.1", listOf("Qwen 2.1"), listOf("Qwen/Qwen-Image-2.1"), experimental = true),
        KREA("Krea 2", listOf("Krea 2"), listOf("krea/Krea-2-Turbo"), experimental = true),

        /** ⭐ Measured 2026-12-24: CivitAI lists 20+ LoRAs as `MOSS Image` and has a `MOSS Image Turbo` base (none yet); Hugging Face 121 on SFT, 132 on Base. */
        MOSS(
            "MOSS",
            listOf("MOSS Image", "MOSS Image Turbo"),
            listOf("OpenMOSS-Team/MOSS-Image-SFT", "OpenMOSS-Team/MOSS-Image-Base"),
            experimental = true,
        );

        companion object {
            /** The target a model's LoRAs come from, or null when it cannot take one. */
            fun of(family: Family): Target? = when (family) {
                Family.SD15_SWAP -> SD15
                Family.SDXL_SWAP -> SDXL
                Family.ANIMA_DIT -> ANIMA
                Family.FLUX2 -> FLUX2
                Family.ZIMAGE -> ZIMAGE
                Family.QWEN21 -> QWEN
                Family.KREA2, Family.KREA2_EDIT -> KREA
                Family.MOSS -> MOSS
                else -> null
            }

            /** ⭐ Families whose LoRAs are hit and miss: the picker and the browser say so. */
            fun experimental(family: Family?): Boolean = family?.let { of(it)?.experimental } == true
        }
    }

    /**
     * ⭐ TG-049 (a tester: "search CivitAI and civitai.red models from inside the app"): what the browser finds. A
     * checkpoint is imported after its download ([CheckpointInstall], `CustomModels.importDit`), so only the families that
     * import a CivitAI file with no conversion are offered ([CHECKPOINT_TARGETS], `docs/IMPORTS.md`); SD 1.5 and SDXL
     * checkpoints need the PC converter and are not.
     */
    enum class Kind(val civitai: String) { LORA("LORA"), CHECKPOINT("Checkpoint") }

    /** ⭐ The families a downloaded CivitAI checkpoint imports into as it is (`docs/IMPORTS.md`). */
    val CHECKPOINT_TARGETS: List<Target> = listOf(Target.ANIMA, Target.FLUX2, Target.ZIMAGE, Target.KREA)

    enum class Sort(val civitai: String, val hf: String) {
        DOWNLOADS("Most Downloaded", "downloads"),
        RATED("Highest Rated", "likes"),
        NEWEST("Newest", "createdAt"),
    }

    /** One downloadable file. [url] is CivitAI's download endpoint or a Hugging Face `resolve` URL. */
    data class LoraFile(val name: String, val bytes: Long, val sha256: String?, val url: String)

    data class Version(
        val id: String,
        val name: String,
        val baseModel: String,
        val trigger: List<String>,
        /** Null when the version has no `.safetensors` (a pickle is never offered). */
        val file: LoraFile?,
        val earlyAccess: Boolean = false,
    ) {
        /**
         * ⭐ What a download of this file is known by while it runs and when it fails. ⚠ Not [id]: a Hugging Face
         * file's id is its path in the repo, and most repos name theirs `pytorch_lora_weights.safetensors` (audit
         * A05-1), so another repo's card showed this download's progress and Cancel, or its error.
         */
        val fetchKey: String get() = file?.url ?: id
    }

    data class Hit(
        val source: Source,
        /** CivitAI model id, or a Hugging Face repo id. */
        val id: String,
        val name: String,
        val creator: String?,
        val thumb: String?,
        val downloads: Long,
        val nsfw: Boolean,
        /** Empty for a Hugging Face search hit until [details] lists the repo's files. */
        val versions: List<Version>,
        val pageUrl: String,
    )

    data class Page(val hits: List<Hit>, val next: String?)

    /** The failures a person can act on — each has its own message in the UI. */
    sealed class Failure(message: String) : IOException(message) {
        class RegionBlocked : Failure("not available in this region")
        class NeedsKey : Failure("needs a CivitAI API key")
        class BadKey : Failure("the CivitAI API key was refused")
        class EarlyAccess(val until: String?) : Failure("early access${until?.let { " until $it" } ?: ""}")
        class Http(val code: Int) : Failure("HTTP $code")
        /** ⭐ A gated Hugging Face repo: its files need a token the app does not ask for. */
        class Gated : Failure("this Hugging Face repo is gated")
        /** ⭐ A pasted link's LoRA is made for [family], not for the family the browser is on, where it read "No LoRAs found". */
        class OtherFamily(val family: String, what: String = "LoRA") : Failure("this $what is made for $family")
    }

    /**
     * ⚠ A LoRA bigger than this is not a LoRA (a checkpoint, or a mis-tagged
     * repo — the top "Z-Image LoRA" on Hugging Face was 1–11 GB files). The
     * largest SDXL LoRAs in common use are ~1.7 GB full-rank extractions.
     */
    const val MAX_LORA_BYTES = 2L shl 30

    fun civitaiHost(mature: Boolean) = if (mature) "https://civitai.red" else "https://civitai.com"

    /**
     * ⭐ Whether [url] is CivitAI's own: `https`, and a host that is `civitai.com`, `.red` or `.green` or a name under
     * one of them. ⚠⚠ The person's key goes to no other address ([open], [resolve]). The rule was "civitai." anywhere
     * in the address, and a file's address holds names a stranger chose: a Hugging Face repo or file named that way,
     * in a folder `api/download/models`, was asked for with the key in the request (security review, 2026-12-24).
     * ⚠ The whole start of the address is matched, so nothing odd before the host's end (a `@`, a `\`) passes.
     */
    internal fun isCivitai(url: String): Boolean = CIVITAI_ADDRESS.matches(url.trim())

    private val CIVITAI_ADDRESS =
        Regex("""^https://(?:[a-z0-9-]+\.)*civitai\.(?:com|red|green)(?::\d+)?(?:[/?#].*)?$""", RegexOption.IGNORE_CASE)

    // ---- search ------------------------------------------------------------

    fun search(
        source: Source,
        target: Target,
        query: String,
        sort: Sort,
        cursor: String? = null,
        mature: Boolean = false,
        key: String? = null,
        kind: Kind = Kind.LORA,
    ): Page = when (source) {
        Source.CIVITAI -> civitaiSearch(target, query, sort, cursor, mature, key, kind)
        // ⚠ Checkpoints are CivitAI's only: the browser offers no Hugging Face source for them.
        Source.HUGGINGFACE -> if (kind == Kind.CHECKPOINT) Page(emptyList(), null) else hfSearch(target, query, sort)
    }

    private fun civitaiSearch(
        target: Target, query: String, sort: Sort, cursor: String?, mature: Boolean, key: String?, kind: Kind = Kind.LORA,
    ): Page {
        val q = buildList {
            add("types=" + kind.civitai)
            add("limit=20")
            add("sort=" + enc(sort.civitai))
            if (query.isNotBlank()) add("query=" + enc(query.trim()))
            target.civitai.forEach { add("baseModels=" + enc(it)) }
            if (mature) add("nsfw=true")
            cursor?.let { add("cursor=" + enc(it)) }
        }.joinToString("&")
        val j = JSONObject(get("${civitaiHost(mature)}/api/v1/models?$q", key))
        return Page(
            parseCivitaiItems(j.optJSONArray("items") ?: JSONArray(), target, mature, kind),
            j.optJSONObject("metadata")?.optString("nextCursor")?.takeIf { it.isNotBlank() },
        )
    }

    /** ⚠ `internal` for the JVM tests — a recorded page goes straight in. */
    internal fun parseCivitaiItems(items: JSONArray, target: Target, mature: Boolean, kind: Kind = Kind.LORA): List<Hit> =
        (0 until items.length()).mapNotNull { i -> parseCivitaiModel(items.getJSONObject(i), target, mature, kind) }

    internal fun parseCivitaiModel(m: JSONObject, target: Target, mature: Boolean, kind: Kind = Kind.LORA): Hit? {
        val versions = m.optJSONArray("modelVersions") ?: return null
        // ⚠ A model can carry versions for several bases; only this target's.
        val mine = (0 until versions.length()).map { versions.getJSONObject(it) }
            .filter { it.optString("baseModel") in target.civitai }
        if (mine.isEmpty()) return null
        val host = civitaiHost(mature)
        return Hit(
            source = Source.CIVITAI,
            id = m.optLong("id").toString(),
            name = m.optString("name"),
            creator = m.optJSONObject("creator")?.optString("username")?.takeIf { it.isNotBlank() },
            thumb = mine.firstNotNullOfOrNull { civitaiThumb(it) },
            downloads = m.optJSONObject("stats")?.optLong("downloadCount") ?: 0L,
            nsfw = m.optBoolean("nsfw"),
            versions = if (kind == Kind.CHECKPOINT) mine.flatMap { v -> checkpointVersions(v, host) } else mine.map { v ->
                Version(
                    id = v.optLong("id").toString(),
                    name = v.optString("name"),
                    baseModel = v.optString("baseModel"),
                    trigger = v.optJSONArray("trainedWords").strings().filter { it.isNotBlank() },
                    file = civitaiFile(v, host, kind),
                    earlyAccess = v.optString("availability") == "EarlyAccess",
                )
            },
            pageUrl = "$host/models/${m.optLong("id")}",
        )
    }

    /** The version's `.safetensors` model file — the primary one when there are several. */
    private fun civitaiFile(v: JSONObject, host: String, kind: Kind = Kind.LORA): LoraFile? {
        val files = v.optJSONArray("files") ?: return null
        // ⭐ A checkpoint may be a GGUF too (`docs/IMPORTS.md`: FLUX.2, Z-Image, Anima import both); a pickle never.
        val exts = if (kind == Kind.CHECKPOINT) listOf(".safetensors", ".gguf") else listOf(".safetensors")
        val all = (0 until files.length()).map { files.getJSONObject(it) }
            .filter { f -> f.optString("type") == "Model" && exts.any { f.optString("name").endsWith(it, ignoreCase = true) } }
        val f = all.firstOrNull { it.optBoolean("primary") } ?: all.firstOrNull() ?: return null
        return LoraFile(
            name = f.optString("name"),
            // ⚠ An ESTIMATE from `sizeKB` (a float): [resolve] asks the storage
            // host for the exact length before anything is written.
            bytes = (f.optDouble("sizeKB", 0.0) * 1024).toLong(),
            sha256 = f.optJSONObject("hashes")?.optString("SHA256")?.takeIf { it.isNotBlank() }?.lowercase(),
            url = "$host/api/download/models/${v.optLong("id")}",
        )
    }

    /**
     * ⭐⭐ TG-049: a checkpoint version's files, each one it can import as its own download, best first. Recorded on
     * CivitAI 2026-12-17 (`src/test/resources/lora/civitai_checkpoints.json`): one version lists fp8, int8 ConvRot, BF16,
     * NVFP4 and Q4_0 / Q6_K / Q8_0 GGUFs side by side, typed "Model" or "Diffusion Model", each with its own `downloadUrl`;
     * the primary is often a format this app refuses, so it is never picked alone.
     * Kept, by `docs/IMPORTS.md`: a legacy GGUF (Q8_0, Q4_0 and kin), fp8, int8 (converted to Q8_0 on import), INT4
     * ConvRot (converted to Q4_0 on import since 1.6.481, [Int8Gguf]), then 16-bit (converted or copied, twice the size).
     * Left out: other packed 4-bit (NVFP4, other INT4, refused at import), K-quants (unmeasured on the NPU), a VAE or
     * text encoder file, a pickle.
     */
    internal fun checkpointVersions(v: JSONObject, host: String): List<Version> {
        val files = v.optJSONArray("files") ?: return emptyList()
        val name = v.optString("name")
        return (0 until files.length()).map { files.getJSONObject(it) }
            .filter { it.optString("type") in CHECKPOINT_FILE_TYPES }
            .mapNotNull { f -> checkpointRank(f)?.let { it to f } }
            .sortedBy { it.first }
            .map { (_, f) ->
                Version(
                    id = "${v.optLong("id")}_${f.optLong("id")}",
                    name = "$name · ${checkpointFormat(f)}",
                    baseModel = v.optString("baseModel"),
                    trigger = v.optJSONArray("trainedWords").strings().filter { it.isNotBlank() },
                    file = LoraFile(
                        name = f.optString("name"),
                        bytes = (f.optDouble("sizeKB", 0.0) * 1024).toLong(),
                        sha256 = f.optJSONObject("hashes")?.optString("SHA256")?.takeIf { it.isNotBlank() }?.lowercase(),
                        // ⚠ The file's own URL (its format in the query), on the host the search used.
                        url = f.optString("downloadUrl").takeIf { it.isNotBlank() }
                            ?.replace(Regex("^https://civitai\\.(com|red)"), host)
                            ?: "$host/api/download/models/${v.optLong("id")}",
                    ),
                    earlyAccess = v.optString("availability") == "EarlyAccess",
                )
            }
    }

    private val CHECKPOINT_FILE_TYPES = setOf("Model", "Diffusion Model")

    /** ⭐ The GGUF quant of a CivitAI file: its URL's `quantType`, else its name's. */
    private fun ggufQuant(f: JSONObject): String =
        (Regex("quantType=([A-Za-z0-9_]+)").find(f.optString("downloadUrl"))?.groupValues?.get(1)
            ?: Regex("(?i)(q\\d(_[0-9a-z]+)*|iq\\d\\w*|bf16|f16|f32)(?=\\.gguf$)").find(f.optString("name"))?.value
            ?: "").uppercase()

    /** ⭐ Lower is offered first; null is not offered (see [checkpointVersions]). */
    internal fun checkpointRank(f: JSONObject): Int? {
        val name = f.optString("name").lowercase()
        val fp = f.optJSONObject("metadata")?.optString("fp")?.lowercase().orEmpty()
        val fourBit = listOf("nvfp4", "mxfp4", "nf4", "fp4", "int4", "w4a4", "w4a8").filter { it in name || it == fp }
        // ⭐ INT4 ConvRot (`convrot_w4a4`) imports as Q4_0; the import still reads the header and refuses any other 4-bit file.
        val int4Convrot = fourBit.isNotEmpty() && fourBit.all { it == "int4" || it == "w4a4" } &&
            "convrot" in name && name.endsWith(".safetensors")
        if (fourBit.isNotEmpty() && !int4Convrot) return null
        return when {
            name.endsWith(".gguf") -> when (ggufQuant(f)) {
                "Q8_0" -> 0
                "Q4_0" -> 1
                "Q5_0", "Q5_1", "Q4_1" -> 2
                "BF16", "F16" -> 7
                else -> null
            }
            !name.endsWith(".safetensors") -> null
            int4Convrot -> 5
            fp == "fp8" || "fp8" in name -> 3
            fp == "int8" || "int8" in name -> 4
            else -> 6
        }
    }

    /** ⭐ What a person picks between: "GGUF Q8_0", "fp8", "int8", "bf16". */
    private fun checkpointFormat(f: JSONObject): String =
        if (f.optString("name").endsWith(".gguf", ignoreCase = true)) "GGUF ${ggufQuant(f)}".trim()
        else f.optJSONObject("metadata")?.optString("fp")?.takeIf { it.isNotBlank() } ?: "safetensors"

    /** A small preview: the first still image, asked for at 256 px wide. */
    private fun civitaiThumb(v: JSONObject): String? {
        val images = v.optJSONArray("images") ?: return null
        for (i in 0 until images.length()) {
            val img = images.getJSONObject(i)
            if (img.optString("type", "image") != "image") continue
            val url = img.optString("url").takeIf { it.isNotBlank() } ?: continue
            return url.replace(Regex("/(original=true|width=\\d+)/"), "/width=256/")
        }
        return null
    }

    private fun hfSearch(target: Target, query: String, sort: Sort): Page {
        // ⚠ Hugging Face ANDs repeated `filter`s, so one request per base, merged.
        val seen = LinkedHashMap<String, Hit>()
        for (base in target.hfBases) {
            val q = buildList {
                add("filter=" + enc("base_model:adapter:$base"))
                if (query.isNotBlank()) add("search=" + enc(query.trim()))
                add("sort=${sort.hf}")
                add("limit=30")
                listOf("cardData", "downloads", "author", "gated").forEach { add("expand%5B%5D=$it") }
            }.joinToString("&")
            val arr = JSONArray(get(Prefs.apply("${Prefs.HF_ORIGIN}api/models?$q"), null))
            parseHfItems(arr).forEach { seen.putIfAbsent(it.id, it) }
        }
        val hits = seen.values.toList()
        return Page(if (sort == Sort.DOWNLOADS) hits.sortedByDescending { it.downloads } else hits, null)
    }

    internal fun parseHfItems(arr: JSONArray): List<Hit> = (0 until arr.length()).mapNotNull { i ->
        val m = arr.getJSONObject(i)
        // ⚠ A gated repo needs a token we do not ask for.
        if (m.opt("gated").let { it != null && it != false && it != "false" }) return@mapNotNull null
        val id = m.optString("id").takeIf { it.contains('/') } ?: return@mapNotNull null
        val card = m.optJSONObject("cardData")
        Hit(
            source = Source.HUGGINGFACE,
            id = id,
            name = id.substringAfter('/'),
            creator = m.optString("author").takeIf { it.isNotBlank() } ?: id.substringBefore('/'),
            thumb = hfThumb(id, card),
            downloads = m.optLong("downloads"),
            nsfw = false,
            versions = emptyList(),
            pageUrl = "${Prefs.HF_ORIGIN}$id",
        )
    }

    /**
     * ⭐ A repo's own sample picture, only from Hugging Face's own hosts ([isHuggingFace], the owner's call, 2026-12-24). ⚠ The card is
     * written by the repo's author: an address anywhere else told that site of every person whose search listed the repo.
     */
    private fun hfThumb(repo: String, card: JSONObject?): String? {
        val w = card?.optJSONArray("widget") ?: return null
        for (i in 0 until w.length()) {
            val url = w.optJSONObject(i)?.optJSONObject("output")?.optString("url")?.takeIf { it.isNotBlank() } ?: continue
            val at = if (url.startsWith("http")) url else "${Prefs.HF_ORIGIN}$repo/resolve/main/${url.trimStart('/')}"
            if (isHuggingFace(at)) return at
        }
        return null
    }

    /**
     * ⭐ Hugging Face's own hosts. A file's `resolve` address redirects to its storage: `us.aws.cdn.hf.co` for all 45 previews
     * asked on 2026-12-24, other names under these two for other regions and older files. ⚠ Not `hf.space`: anyone's pages.
     */
    private val HUGGING_FACE_SITES = listOf("huggingface.co", "hf.co")

    /**
     * ⚠ The host read from the text, not from [URL]: only a plain host right after `https://` counts. Android's connection reads an
     * address again in its own way (a backslash ends the host there, not in [URL]), so one with a user name, a port or any
     * other character before the first slash is refused, not interpreted.
     */
    private val PLAIN_HTTPS = Regex("^https://([a-z0-9.-]+)/", RegexOption.IGNORE_CASE)

    /** ⭐ Whether [url] is a secure address ON Hugging Face: its host, not its text, as [isCivitai]. */
    internal fun isHuggingFace(url: String): Boolean {
        val host = PLAIN_HTTPS.find(url)?.groupValues?.get(1)?.lowercase() ?: return false
        return HUGGING_FACE_SITES.any { host == it || host.endsWith(".$it") }
    }

    private const val THUMB_HOPS = 5

    /**
     * ⭐ The connection a result's small picture is read from, its answer waiting; null when a Hugging Face one leads off their hosts:
     * its redirects are followed here, each address checked. CivitAI's pictures are CivitAI's own answer and open as before.
     */
    internal fun openThumb(url: String, connect: (String) -> HttpURLConnection = { thumbConnection(it) }): HttpURLConnection? {
        if (!isHuggingFace(url)) return connect(url).apply { instanceFollowRedirects = true }
        var at = url
        repeat(THUMB_HOPS) {
            val conn = connect(at).apply { instanceFollowRedirects = false }
            if (conn.responseCode !in 300..399) return conn
            val next = conn.getHeaderField("Location")
            conn.disconnect()
            at = next?.let { runCatching { URL(URL(at), it).toString() }.getOrNull() }?.takeIf { isHuggingFace(it) } ?: return null
        }
        return null
    }

    private fun thumbConnection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", "NightmareMobile")
    }

    // ---- one model ---------------------------------------------------------

    /**
     * ⭐ The full entry for a hit — CivitAI already has it; a Hugging Face repo
     * is listed for its `.safetensors` files, one [Version] each.
     */
    fun details(hit: Hit, target: Target): Hit = when (hit.source) {
        Source.CIVITAI -> hit
        Source.HUGGINGFACE -> {
            val j = JSONObject(get(Prefs.apply("${Prefs.HF_ORIGIN}api/models/${hit.id}?blobs=true"), null))
            hit.copy(versions = parseHfFiles(hit.id, j, target))
        }
    }

    internal fun parseHfFiles(repo: String, j: JSONObject, target: Target): List<Version> {
        val trigger = j.optJSONObject("cardData")?.optString("instance_prompt")
            ?.takeIf { it.isNotBlank() && it != "null" }?.let { listOf(it) }.orEmpty()
        val sib = j.optJSONArray("siblings") ?: return emptyList()
        return (0 until sib.length()).map { sib.getJSONObject(it) }
            .filter { it.optString("rfilename").endsWith(".safetensors", ignoreCase = true) }
            .map { s ->
                val path = s.optString("rfilename")
                Version(
                    id = path,
                    name = path.substringAfterLast('/'),
                    baseModel = target.label,
                    trigger = trigger,
                    file = LoraFile(
                        name = path.substringAfterLast('/'),
                        bytes = s.optLong("size"),
                        sha256 = s.optJSONObject("lfs")?.optString("sha256")?.takeIf { it.isNotBlank() }?.lowercase(),
                        url = "${Prefs.HF_ORIGIN}$repo/resolve/main/" + path.split('/').joinToString("/") { enc(it).replace("+", "%20") },
                    ),
                )
            }
    }

    /** ⭐ A CivitAI model by id — the route a pasted link takes, and the one AU is not blocked on. */
    fun civitaiModel(id: String, target: Target, mature: Boolean, key: String?, kind: Kind = Kind.LORA): Hit? =
        parseCivitaiLink(JSONObject(get("${civitaiHost(mature)}/api/v1/models/$id", key)), target, mature, kind)

    /** ⭐ [parseCivitaiModel] for the one model a link names: a LoRA (or a checkpoint) with no version for [target] is a [Failure.OtherFamily]. */
    internal fun parseCivitaiLink(m: JSONObject, target: Target, mature: Boolean, kind: Kind = Kind.LORA): Hit? {
        parseCivitaiModel(m, target, mature, kind)?.let { return it }
        // ⚠ Only what the page is for: an embedding's link, or a checkpoint's under LoRAs, stays "nothing found".
        if (m.optString("type") !in (if (kind == Kind.LORA) LORA_TYPES else setOf(kind.civitai))) return null
        val versions = m.optJSONArray("modelVersions") ?: return null
        val families = (0 until versions.length()).map { versions.getJSONObject(it).optString("baseModel") }
            .filter { it.isNotBlank() && it != "Other" }
        // ⚠ A base of this very family that the browser does not list ("SDXL Turbo" on SDXL) is not another family's.
        if (families.any { base -> target.kin.any { base.startsWith(it) } }) return null
        val names = families
            // ⭐ The browser's own name for it, else CivitAI's ("Flux.1 D").
            .map { base -> Target.entries.firstOrNull { base in it.civitai }?.label ?: base }
            .distinct()
        if (names.isEmpty()) return null
        throw Failure.OtherFamily(names.joinToString(", "), if (kind == Kind.LORA) "LoRA" else "checkpoint")
    }

    /** CivitAI's three words for a file a model takes as a LoRA. */
    private val LORA_TYPES = setOf("LORA", "LoCon", "DoRA")

    /** A Hugging Face repo as a hit, for a pasted link. */
    fun hfRepo(repo: String, target: Target): Hit =
        parseHfRepo(repo, JSONObject(get(Prefs.apply("${Prefs.HF_ORIGIN}api/models/$repo?blobs=true"), null)), target)

    /**
     * ⭐ A Hugging Face repo's listing ([j]) as a hit. ⚠ Review round 2, network-clients-8: a gated repo is refused here, as
     * search leaves it out ([parseHfItems]): its files listed with Download on, each download failed with HTTP 401.
     */
    internal fun parseHfRepo(repo: String, j: JSONObject, target: Target): Hit {
        if (j.opt("gated").let { it != null && it != false && it != "false" }) throw Failure.Gated()
        // ⚠ Whatever family its tags name, the files are listed: an author's tag can be wrong or missing.
        return Hit(
            source = Source.HUGGINGFACE,
            id = repo,
            name = repo.substringAfter('/'),
            creator = repo.substringBefore('/'),
            thumb = hfThumb(repo, j.optJSONObject("cardData")),
            downloads = j.optLong("downloads"),
            nsfw = false,
            versions = parseHfFiles(repo, j, target),
            pageUrl = "${Prefs.HF_ORIGIN}$repo",
        )
    }

    // ---- links -------------------------------------------------------------

    sealed class Link {
        data class Civitai(val modelId: String, val versionId: String?) : Link()
        data class HuggingFace(val repo: String) : Link()
    }

    /** ⭐ A pasted CivitAI (`.com` or `.red`) model link or a Hugging Face repo link, else null. */
    fun parseLink(text: String): Link? {
        val t = text.trim()
        Regex("""^https?://(?:www\.)?civitai\.(?:com|red|green)/models/(\d+)(?:[^?#]*)?(?:\?[^#]*?modelVersionId=(\d+))?""")
            .find(t)?.let { return Link.Civitai(it.groupValues[1], it.groupValues[2].ifBlank { null }) }
        Regex("""^https?://(?:huggingface\.co|hf-mirror\.com)/([\w.-]+/[\w.-]+)""")
            .find(t)?.let { m ->
                val repo = m.groupValues[1]
                // ⚠ Not a repo: the site's own pages under the same pattern.
                if (repo.substringBefore('/') in setOf("datasets", "spaces", "docs", "models", "api")) return null
                return Link.HuggingFace(repo)
            }
        return null
    }

    // ---- download ----------------------------------------------------------

    data class Resolved(val url: String, val bytes: Long)

    /**
     * ⭐⭐ The URL [ModelInstaller.fetch] downloads, and its EXACT length.
     *
     * ⚠⚠ CivitAI: GET the download endpoint WITH the key and WITHOUT following
     * the 307, then probe the pre-signed URL WITHOUT the key. A pre-signed URL
     * carries its own signature; sending an `Authorization` header to that host
     * as well is the "two auth mechanisms" request S3-style storage refuses.
     * Resolved again on every attempt: the signature expires (24 h).
     */
    fun resolve(file: LoraFile, key: String?): Resolved {
        // ⚠ CivitAI's own endpoint only ([isCivitai]): a Hugging Face file in a folder of that name is a plain file.
        if (!isCivitaiDownload(file.url)) {
            return Resolved(Prefs.apply(file.url), file.bytes)
        }
        val conn = open(file.url, key).apply { instanceFollowRedirects = false }
        val signed = try {
            when (val code = conn.responseCode) {
                in 300..399 -> conn.getHeaderField("Location") ?: throw Failure.Http(code)
                in 200..299 -> file.url
                else -> throw failureOf(code, conn.errorStream?.use { it.readBytes().decodeToString() }.orEmpty(), key)
            }
        } finally {
            conn.disconnect()
        }
        return Resolved(signed, lengthOf(signed))
    }

    /** The exact length, from a one-byte range request — a HEAD would not match the GET signature. */
    private fun lengthOf(url: String): Long {
        val conn = open(url, null).apply { setRequestProperty("Range", "bytes=0-0") }
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let { return it }
            }
            if (code in 200..299 && conn.contentLengthLong > 0) return conn.contentLengthLong
            throw Failure.Http(code)
        } finally {
            conn.disconnect()
        }
    }

    // ---- http --------------------------------------------------------------

    /** ⭐ Bytes [from] until [until] of a [resolve]d URL. Throws when the server does not answer with exactly those. */
    internal fun range(url: String, from: Long, until: Long): ByteArray {
        val conn = open(url, null).apply { setRequestProperty("Range", "bytes=$from-${until - 1}"); setRequestProperty("Accept-Encoding", "identity") }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) throw Failure.Http(conn.responseCode)
            val b = ByteArray((until - from).toInt())
            conn.inputStream.use { java.io.DataInputStream(it).readFully(b) }
            return b
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, key: String?): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "NightmareMobile")
            setRequestProperty("Accept", "application/json")
            if (!key.isNullOrBlank() && isCivitai(url)) setRequestProperty("Authorization", bearer(key))
        }

    /** ⭐ CivitAI's own download endpoint, the one address [resolve] asks with the key and without following the 307. */
    internal fun isCivitaiDownload(url: String): Boolean = isCivitai(url) && url.contains("/api/download/models/")

    /**
     * ⭐ The header the CivitAI [key] goes in. ⚠⚠ One with a character a header cannot carry is a [Failure.BadKey] here: the
     * connection's own error quotes the key, and that error went into the error report and, from the chat's tools, to the
     * chat's provider.
     */
    internal fun bearer(key: String): String {
        val k = key.trim()
        if (!com.abrah.nightmare.agent.LlmClient.keyReads(k)) throw Failure.BadKey()
        return "Bearer $k"
    }

    private fun get(url: String, key: String?): String {
        val conn = open(url, key)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw failureOf(code, conn.errorStream?.use { it.readBytes().decodeToString() }.orEmpty(), key)
            }
            return conn.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            conn.disconnect()
        }
    }

    internal fun failureOf(code: Int, body: String, key: String?): Failure = when {
        code == 451 || body.contains("REGION_BLOCKED") -> Failure.RegionBlocked()
        code == 403 && body.contains("Early Access") ->
            Failure.EarlyAccess(runCatching { JSONObject(body).optString("deadline").takeIf { it.isNotBlank() } }.getOrNull())
        code == 401 -> if (key.isNullOrBlank()) Failure.NeedsKey() else Failure.BadKey()
        else -> Failure.Http(code)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { optString(it) }
}
