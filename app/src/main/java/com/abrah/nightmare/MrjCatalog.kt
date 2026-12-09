package com.abrah.nightmare

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * ⭐⭐ Mr.J's models (Fancy AI's author, `huggingface.co/Mr-J-369`), offered in their own Models tab (the user,
 * 2026-12-09). Read LIVE from his Hugging Face account and kept until Refresh, so a model he uploads shows up without
 * an app update:
 * - the DiT checkpoints of `Mr-J-369/dit-Q4_0-Qualcomm` (all Q4_0 GGUF), installed as an import ([CustomModels.importDit],
 *   the family read from the file's own tensors),
 * - his QNN SD 1.5 / SDXL zips (Local Dream's format, one per chip tier) through the zip import ([CustomModels.import]),
 * - his QNN upscalers (a zip holding `upscaler.bin`) through [UpscalerCatalog.importCustom].
 *
 * ⚠ Adult-named ones ([isMature]) only with Show mature content on, as NSFW Wan 1.3B ([Prefs.matureContent]).
 */
object MrjCatalog {

    const val AUTHOR = "Mr-J-369"
    const val DIT_REPO = "$AUTHOR/dit-Q4_0-Qualcomm"
    // ⚠ 2: the dates and first-seen times; a version-1 cache has neither, so it is fetched again once.
    private const val CACHE = "mrj_catalog2.json"

    enum class Kind { DIT, SD15, SDXL, UPSCALER }

    /**
     * ⭐ Whether this phone runs it (the user, 2026-12-09: "be generous with the gating, gate only if sure, and just warn").
     * [NO] only when sure: a QNN repo with no zip for this chip's tier (a context binary is built for one NPU). [UNSURE]: an
     * unknown chip, or a DiT family none of whose catalogue models this phone can run; shown, with a warning.
     */
    enum class Fit { OK, UNSURE, NO }

    data class Entry(
        val repo: String,
        /** The file in [repo] this phone gets (a QNN repo's tier for this chip). */
        val file: String,
        val bytes: Long,
        val kind: Kind,
        /** The DiT family the name says; the file itself decides at install. */
        val family: Family?,
        /** The id it installs under (a model folder or an upscaler id). */
        val id: String,
        val label: String,
        val mature: Boolean,
        /**
         * Epoch ms for Newest first: the upload date Hugging Face gives (a QNN repo's creation; the DiT repo was squashed,
         * so its files share one commit date), or when a Refresh first saw it, whichever is later ([load]).
         */
        val date: Long = 0L,
        val fit: Fit = Fit.OK,
    ) {
        /** The key a Refresh remembers it by. */
        val key: String get() = "$repo/$file"

        val path: String get() = "$repo/resolve/main/$file"
    }

    // ---- pure: names and listings into entries ------------------------------------------------------------------

    private val MATURE = Regex("nsfw|xxx|lust|porn|hentai|nude|naked|f\\*\\*k|fuck|desire|temptation|velvet|badmilk|sex", RegexOption.IGNORE_CASE)

    fun isMature(name: String): Boolean = MATURE.containsMatchIn(name)

    /** ⚠ Pure: the family a file's NAME suggests (shown before the download; the tensors decide after). */
    fun familyOfName(name: String): Family? {
        val n = name.lowercase().replace('-', '_').replace(' ', '_')
        return when {
            "flux3" in n || "flux_3" in n -> Family.FLUX3
            "klein" in n || "flux2" in n || "flux_2" in n -> Family.FLUX2
            "krea2" in n || "krea_2" in n -> Family.KREA2
            "moss" in n -> Family.MOSS
            "anima" in n -> Family.ANIMA_DIT
            "zit" in n || "zimage" in n || "z_image" in n -> Family.ZIMAGE
            "flux1" in n || "flux_1" in n || "chroma" in n -> Family.FLUX1
            "qwen" in n -> Family.QWEN21
            else -> null
        }
    }

    /** ⚠ Pure: a model's id, `mrj_` and its file name without the quant and extension, as a folder may be named. */
    fun idOf(file: String): String {
        val base = file.substringAfterLast('/').substringBeforeLast('.')
            .replace(Regex("[-_]?(Q4_0|q4_0)$"), "")
            .replace(Regex("_qnn2\\.\\d+.*$"), "")
        val clean = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
        return "mrj_" + clean.take(60)
    }

    /** ⚠ Pure: a readable label from a file name. */
    fun labelOf(file: String): String =
        file.substringAfterLast('/').substringBeforeLast('.')
            .replace(Regex("[-_]?(Q4_0|q4_0)$"), "")
            .replace(Regex("_qnn2\\.\\d+.*$"), "")
            .replace('_', ' ').replace(Regex("\\s+"), " ").trim()

    /** ⚠ Pure: an ISO time from the Hugging Face API in epoch ms, 0 when absent or unreadable. */
    fun epochOf(iso: String?): Long =
        iso?.takeIf { it.isNotBlank() }?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

    /** ⚠ Pure: the DiT repo's tree listing (`/api/models/<repo>/tree/main?recursive=1&expand=true`) into entries. */
    fun ditEntries(tree: String): List<Entry> {
        val a = JSONArray(tree)
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("type") == "file" && it.optString("path").endsWith(".gguf", ignoreCase = true) }
            .map { o ->
                val f = o.getString("path")
                val date = epochOf(o.optJSONObject("lastCommit")?.optString("date"))
                Entry(DIT_REPO, f, o.optLong("size"), Kind.DIT, familyOfName(f), idOf(f), labelOf(f), isMature(f), date)
            }
            .sortedWith(compareBy({ it.family?.ordinal ?: 99 }, { it.label.lowercase() }))
    }

    /**
     * ⚠ Pure: the zip a QNN repo offers THIS chip, Local Dream's tiers: `8gen3` (SDXL, v75 and newer), `8gen2` (v73 and
     * newer: faster there), `8gen1` (v69), `min` (anything else). Null when nothing fits.
     */
    fun tierFile(zips: List<String>, arch: Int): String? {
        fun pick(tag: String) = zips.filter { it.contains("_$tag", ignoreCase = true) }.maxOrNull()
        return when {
            arch >= 75 && pick("8gen3") != null -> pick("8gen3")
            arch >= 73 && pick("8gen2") != null -> pick("8gen2")
            arch >= 69 && pick("8gen1") != null -> pick("8gen1")
            pick("min") != null -> pick("min")
            else -> null
        }
    }

    /**
     * ⚠ Pure: one QNN repo's tree into its entry for this chip, or null when it holds no zip. With no zip for this chip's
     * tier it is still listed, [Fit.NO], offering its newest zip ("Fits this phone" hides it).
     */
    fun qnnEntry(repo: String, tree: String, arch: Int, created: Long = 0L): Entry? {
        val a = JSONArray(tree)
        val files = (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("type") == "file" && it.optString("path").endsWith(".zip", ignoreCase = true) }
        val tier = tierFile(files.map { it.getString("path") }, arch)
        val file = tier ?: files.map { it.getString("path") }.maxOrNull() ?: return null
        val size = files.first { it.getString("path") == file }.optLong("size")
        val name = repo.substringAfter('/')
        val kind = when {
            Regex("upscale|ultrasharp|esrgan|siax|faces", RegexOption.IGNORE_CASE).containsMatchIn(name) -> Kind.UPSCALER
            Regex("sdxl|[-_]il\\b|[-_]il[-_]|illustrious|pony|8gen3", RegexOption.IGNORE_CASE).containsMatchIn(name + " " + file) -> Kind.SDXL
            else -> Kind.SD15
        }
        val label = name.replace(Regex("[-_]?qnn2\\.\\d+.*$"), "").replace(Regex("[-_](Upscale|SD1\\.5|SDXL|IL)$"), "")
            .replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ").trim()
        return Entry(repo, file, size, kind, null, idOf(name), label, isMature(name), created, if (tier == null) Fit.NO else Fit.OK)
    }

    /**
     * ⚠ Pure: the later of an entry's own date and when a Refresh first saw it ([seen], by [Entry.key]), so a file he
     * adds to the squashed DiT repo still comes out on top of Newest first.
     */
    fun dated(e: Entry, seen: Map<String, Long>): Entry = e.copy(date = maxOf(e.date, seen[e.key] ?: 0L))

    /**
     * ⚠ Pure: the first-seen times after a Refresh. Entries already known keep theirs; new ones get [now], except on the
     * very first fetch ([old] null), when nothing is new to the user and every entry keeps its own date.
     */
    fun seenAfter(old: Map<String, Long>?, keys: Collection<String>, now: Long): Map<String, Long> =
        keys.associateWith { k -> old?.get(k) ?: if (old == null) 0L else now }

    /** [Fit] for a DiT family on this phone: UNSURE when no catalogue model of it has a build here, or it is unknown. */
    private fun ditFit(family: Family?, caps: DeviceProbe.Caps): Fit {
        if (family == null) return Fit.UNSURE
        val specs = ModelCatalog.all.filter { it.family == family && !it.isCustom }
        return if (specs.any { it.buildFor(caps) != null }) Fit.OK else Fit.UNSURE
    }

    // ---- live, cached -----------------------------------------------------------------------------------------

    private fun base(): String = Prefs.downloadBase.trimEnd('/')

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "nightmare-mobile")
        try {
            if (c.responseCode !in 200..299) throw IOException("${c.responseCode} from $url")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** ⭐ A download stream for [e], through the chosen mirror ([Prefs.downloadBase]). */
    fun open(e: Entry): InputStream {
        val c = URL("${base()}/${e.path}").openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "nightmare-mobile")
        if (c.responseCode !in 200..299) throw IOException("${c.responseCode} for ${e.file}")
        return c.inputStream
    }

    /**
     * ⭐ Every entry for this phone. ⚠ Blocking, network: the cache answers unless [force] (Refresh), and also when the
     * network fails, so the tab opens on what it showed last.
     */
    fun load(context: Context, force: Boolean = false): List<Entry> {
        val cache = File(context.filesDir, CACHE)
        val caps = runCatching { DeviceProbe.caps() }.getOrNull()
        val known = caps?.known == true
        val arch = if (known) caps!!.arch else 79
        fun seenOf(root: org.json.JSONObject): Map<String, Long>? = root.optJSONObject("seen")?.let { o ->
            o.keys().asSequence().associateWith { o.getLong(it) }
        }
        fun raw(root: org.json.JSONObject): List<Entry> {
            val out = ditEntries(root.getString("dit")).toMutableList()
            val q = root.getJSONObject("qnn")
            val created = root.optJSONObject("created")
            for (repo in q.keys()) qnnEntry(repo, q.getString(repo), arch, epochOf(created?.optString(repo)))?.let { out += it }
            return out
        }
        fun parse(text: String): List<Entry> {
            val root = org.json.JSONObject(text)
            val seen = seenOf(root).orEmpty()
            return raw(root).map { e ->
                val fit = when {
                    e.fit == Fit.NO && known -> Fit.NO
                    !known -> Fit.UNSURE
                    e.kind == Kind.DIT -> ditFit(e.family, caps!!)
                    else -> e.fit
                }
                dated(e, seen).copy(fit = fit)
            }
        }
        val oldSeen = runCatching { seenOf(org.json.JSONObject(cache.readText())) }.getOrNull()
        // ⭐ The list is fetched once and kept until Refresh (the user, 2026-12-09: "cache the list after first refresh"):
        // the first read is one call per repo of his, many seconds; it expired after 6 h before.
        if (!force && cache.isFile) {
            runCatching { return parse(cache.readText()) }
        }
        return try {
            val api = "https://huggingface.co/api"
            val dit = get("$api/models/$DIT_REPO/tree/main?recursive=1&expand=true")
            val repos = JSONArray(get("$api/models?author=$AUTHOR&limit=200"))
            val qnn = org.json.JSONObject()
            val created = org.json.JSONObject()
            for (i in 0 until repos.length()) {
                val r = repos.getJSONObject(i)
                val id = r.getString("id")
                val tags = r.optJSONArray("tags")
                val isQnn = tags != null && (0 until tags.length()).any { tags.getString(it).equals("qnn", true) }
                if (isQnn && id != DIT_REPO) {
                    qnn.put(id, get("$api/models/$id/tree/main"))
                    created.put(id, r.optString("createdAt"))
                }
            }
            val root = org.json.JSONObject().put("dit", dit).put("qnn", qnn).put("created", created)
            val seen = seenAfter(oldSeen, raw(root).map { it.key }, System.currentTimeMillis())
            val text = root.put("seen", org.json.JSONObject(seen)).toString()
            cache.writeText(text)
            parse(text)
        } catch (e: Exception) {
            if (cache.isFile) parse(cache.readText()) else throw e
        }
    }

    /** Whether [e] is on the phone: a model folder or an upscaler with its id. */
    fun isInstalled(context: Context, e: Entry): Boolean = when (e.kind) {
        Kind.UPSCALER -> UpscalerCatalog.byId(e.id) != null
        else -> File(ModelCatalog.root(context), e.id).isDirectory && ModelCatalog.byId(e.id) != null
    }
}
