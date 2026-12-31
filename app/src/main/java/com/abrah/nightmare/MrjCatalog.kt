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
     * unknown chip, or a file whose name tells no family; shown, with a warning. [UNLIKELY] (Abraham, 2027-01-01): a chip and a
     * family we know, and none of that family's catalogue models has a build for this phone, by chip or by RAM.
     */
    enum class Fit { OK, UNSURE, UNLIKELY, NO }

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

    // ⚠ `bdsm`: `SDXL-Qualcomm`'s ApexBDSMxl (2026-12-14).
    private val MATURE = Regex("nsfw|xxx|lust|porn|hentai|nude|naked|f\\*\\*k|fuck|desire|temptation|velvet|badmilk|sex|bdsm", RegexOption.IGNORE_CASE)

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
     * ⚠ Pure: the zip a QNN repo offers THIS chip, by what each tier's context binary needs (`docs/DEVICES.md` §3): `8gen3`
     * (SDXL, v75, 8 MB VTCM), `8gen2` (v73, 8 MB), `8sgen3` (v73, **4 MB**: Mr.J's s-series builds, `htp_config_8sgen3`,
     * read off his `SDXL-Qualcomm` zips 2026-12-14), `8gen1` (v69, 8 MB), `min` (v68, 2 MB: anything). A context runs on
     * its arch and every newer one, and on any VTCM at least its own (an S25, v79 / 8 MB, rendered an `8sgen3` SDXL on
     * 1.6.386), so the best tier this chip meets wins. Null when nothing fits.
     * ⚠ VTCM decides as much as arch: an 8s Gen 3 (v73, 4 MB) was handed `8gen2` SD 1.5, which its HTP refuses
     * (`Request feature vtcm size with value 8388608 unsupported`).
     */
    fun tierFile(zips: List<String>, arch: Int, vtcmMb: Int = 8): String? {
        fun pick(tag: String) = zips.filter { it.contains("_$tag", ignoreCase = true) }.maxOrNull()
        return when {
            arch >= 75 && vtcmMb >= 8 && pick("8gen3") != null -> pick("8gen3")
            arch >= 73 && vtcmMb >= 8 && pick("8gen2") != null -> pick("8gen2")
            arch >= 73 && vtcmMb >= 4 && pick("8sgen3") != null -> pick("8sgen3")
            arch >= 69 && vtcmMb >= 8 && pick("8gen1") != null -> pick("8gen1")
            pick("min") != null -> pick("min")
            else -> null
        }
    }

    /** The pick before 1.6.387 (arch only, no `8sgen3`): which model of a repo keeps the repo's id ([qnnEntries]). */
    private fun legacyPick(zips: List<String>, arch: Int): String? {
        fun pick(tag: String) = zips.filter { it.contains("_$tag", ignoreCase = true) }.maxOrNull()
        return when {
            arch >= 75 && pick("8gen3") != null -> pick("8gen3")
            arch >= 73 && pick("8gen2") != null -> pick("8gen2")
            arch >= 69 && pick("8gen1") != null -> pick("8gen1")
            else -> pick("min")
        } ?: zips.maxOrNull()
    }

    /** ⚠ Pure: a QNN zip's model name, without the SDK and the chip tier (`animagine-xl-3.1_qnn2.51_8sgen3.zip` → `animagine-xl-3.1`). */
    fun modelStem(file: String): String =
        file.substringAfterLast('/').substringBeforeLast('.')
            .replace(Regex("[-_]qnn2\\.\\d+.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[-_](8s?gen\\d|min)$", RegexOption.IGNORE_CASE), "")

    /**
     * ⚠ Pure: one QNN repo's tree into an entry per MODEL in it, for this chip. A repo is usually one model in several
     * chip tiers, but `Mr-J-369/SDXL-Qualcomm` holds six models (one `8sgen3` zip each) and `intorealismUltra_v11-SDXL`
     * two versions, so the zips are grouped by [modelStem]: until 1.6.387 such a repo showed as ONE model, its
     * alphabetically last zip. With one model the entry is named after the repo, as before. With several, each is named
     * after its files, except the one the old code picked, which keeps the repo's id so an install of it still reads as
     * installed. A model with no zip for this chip is still listed, [Fit.NO], offering its newest zip ("Fits this phone"
     * hides it).
     * ⚠⚠ [owner] is the model that keeps the repo's id ([ownersAfter]); null picks it from this listing, right only for
     * a listing never seen before.
     */
    fun qnnEntries(
        repo: String, tree: String, arch: Int, vtcmMb: Int = 8, created: Long = 0L, owner: String? = null,
    ): List<Entry> {
        val files = zipsIn(tree)
        if (files.isEmpty()) return emptyList()
        val paths = files.map { it.getString("path") }
        val name = repo.substringAfter('/')
        val groups = paths.groupBy { modelStem(it).lowercase() }
        val keeps = owner ?: ownerOf(tree, arch)
        return groups.map { (model, zips) ->
            val tier = tierFile(zips, arch, vtcmMb)
            val file = tier ?: zips.max()
            val size = files.first { it.getString("path") == file }.optLong("size")
            val stem = modelStem(file)
            val kind = when {
                Regex("upscale|ultrasharp|esrgan|siax|faces", RegexOption.IGNORE_CASE).containsMatchIn(name) -> Kind.UPSCALER
                Regex("sdxl|[-_]il\\b|[-_]il[-_]|illustrious|pony|8s?gen3", RegexOption.IGNORE_CASE).containsMatchIn(name + " " + file) -> Kind.SDXL
                else -> Kind.SD15
            }
            val own = groups.size > 1
            val label = (if (own) stem else name.replace(Regex("[-_]?qnn2\\.\\d+.*$"), ""))
                .replace(Regex("[-_](Upscale|SD1\\.5|SDXL|IL)$"), "")
                .replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ").trim()
            // ⚠ [idOf] drops a file extension, so a stem goes in as a file name (`animagine-xl-3.1` keeps its `.1`). The
            // repo name goes in bare, as it always has: the ids already installed (`mrj_HyperSpire-V5-SD1.5-qnn2`) stay.
            val id = if (own && model != keeps) idOf("$stem.zip") else idOf(name)
            Entry(repo, file, size, kind, null, id, label, isMature("$name $file"), created, if (tier == null) Fit.NO else Fit.OK)
        }.sortedBy { it.label.lowercase() }
    }

    /** The zips a QNN repo's tree listing names. */
    private fun zipsIn(tree: String): List<org.json.JSONObject> {
        val a = JSONArray(tree)
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("type") == "file" && it.optString("path").endsWith(".zip", ignoreCase = true) }
    }

    /** ⚠ Pure: the model (its lowercase [modelStem]) that takes the repo's id in a listing nobody saw before. */
    private fun ownerOf(tree: String, arch: Int): String? =
        legacyPick(zipsIn(tree).map { it.getString("path") }, arch)?.let { modelStem(it).lowercase() }

    /**
     * ⚠ Pure, review round 3: which model of each repo in [new] (repo to tree listing) keeps the repo's id after a
     * Refresh: the one that had it ([stored]), else the one the [old] listing gave it to, else this listing's pick.
     * ⚠⚠ It was picked from the newest listing each time, his alphabetically last zip: a model he added after it took
     * the id over, so the new one read installed, Use on it opened the other model, and the model really on the phone
     * read not installed. A model whose zip he removed keeps its claim: no other may read as it. ⚠ A repo's only
     * model has the repo's id whatever came before ([qnnEntries]), so it is the one that keeps it from then on.
     */
    internal fun ownersAfter(
        stored: Map<String, String>, old: Map<String, String>, new: Map<String, String>, arch: Int,
    ): Map<String, String> = new.mapNotNull { (repo, tree) ->
        val only = zipsIn(tree).map { modelStem(it.getString("path")).lowercase() }.distinct().singleOrNull()
        (only ?: stored[repo] ?: old[repo]?.let { ownerOf(it, arch) } ?: ownerOf(tree, arch))?.let { repo to it }
    }.toMap()

    /** ⚠ Pure: the first of [qnnEntries] (a one-model repo's only entry), or null when the repo holds no zip. */
    fun qnnEntry(repo: String, tree: String, arch: Int, created: Long = 0L, vtcmMb: Int = 8): Entry? =
        qnnEntries(repo, tree, arch, vtcmMb, created).firstOrNull()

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

    /** [Fit] for a DiT family on a KNOWN phone: UNLIKELY when no catalogue model of it has a build here, UNSURE when we cannot tell. */
    private fun ditFit(family: Family?, caps: DeviceProbe.Caps): Fit {
        if (family == null) return Fit.UNSURE
        val specs = ModelCatalog.all.filter { it.family == family && !it.isCustom }
        return if (specs.isEmpty()) Fit.UNSURE else if (specs.any { it.buildFor(caps) != null }) Fit.OK else Fit.UNLIKELY
    }

    // ---- live, cached -----------------------------------------------------------------------------------------

    private fun base(): String = Prefs.downloadBase.trimEnd('/')

    internal fun get(url: String): String {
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

    /** ⭐ Where [e] is fetched from, through the chosen mirror ([Prefs.downloadBase]). */
    fun url(e: Entry): String = "${base()}/${e.path}"

    /** ⭐ A download stream for [e], through the chosen mirror ([Prefs.downloadBase]). */
    fun open(e: Entry): InputStream {
        val c = URL(url(e)).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "nightmare-mobile")
        if (c.responseCode !in 200..299) throw IOException("${c.responseCode} for ${e.file}")
        return c.inputStream
    }

    // ---- downloads-6: saved first, so a drop resumes, when the phone has room for both copies --------------------

    /**
     * ⭐ What a saved download keeps free beyond the file and the import's copy: the 256 MB a model move keeps per file
     * ([ModelStorage.move]), so the import does not end on a full phone.
     */
    internal const val SAVE_SPARE = 256L shl 20

    /**
     * ⚠ Pure, downloads-6 (the user's choice, 2026-12-24: "resume when there is room"): whether a download of [bytes] is
     * saved to a resumable file first and imported after, which needs, for that while, what is still to fetch ([bytes]
     * less the [have] already saved), the import's own copy (the zip unpacked, or the DiT copied in: about [bytes] again)
     * and [SAVE_SPARE], all inside [free]. False: it streams straight into the import as before, which needs no second
     * copy but starts again from 0 after a drop. ⚠ A size the listing did not give (0) streams: the size is the saved
     * file's only check ([ModelInstaller.fetch]).
     * ⚠⚠ [fetched]: what the import itself downloads after the file is saved (a DiT's engine and parts,
     * [CustomModels.ditFetchBytes]; Qwen's parts are 6.6 GB). A stream fetched those before the weights' copy began, so
     * a 5 GB Qwen DiT with 12 GB free streamed fine, and saved first it left the parts and the copy no room.
     */
    fun savesFirst(bytes: Long, have: Long, free: Long, fetched: Long = 0L): Boolean =
        bytes > 0L && free >= bytes - have.coerceIn(0L, bytes) + bytes + fetched.coerceAtLeast(0L) + SAVE_SPARE

    /**
     * ⚠ Pure, downloads-6: whether a saved file is kept after its import failed with [x], so the next Download imports it
     * again with no download. Deleted only when the import [refused] the file itself (a DiT's header checks, or a finished
     * import that is not a model this app recognises; any failure of a zip or upscaler import): the same bytes would be
     * refused again. Kept when the failure is the phone's or the network's: a DiT's engine or parts, or the storage
     * running out, at any kind. ⚠ [CustomModels.Replace.said] words a full storage again, with no cause, so its words count.
     */
    internal fun keepsSaved(x: Throwable, refused: Boolean): Boolean =
        !refused || CustomModels.outOfStorage(x) || generateSequence(x) { it.cause }.take(6).any { t ->
            t is ModelInstaller.NoSpace || "not enough storage" in t.message.orEmpty()
        }

    /**
     * ⭐ Where [e] is saved first: in the downloads folder, so Settings, Clean temp files counts it as every other
     * download's part file, named by its id so the next Download resumes the same file ([CheckpointInstall]'s way).
     * ⚠⚠ Review round 3: and by its size. A repo's id outlives the zip in it, so what an older version's download left
     * was taken for the start of the new one: the right length, the wrong bytes, and no hash to say so.
     */
    fun savedFile(context: Context, e: Entry): File =
        File(ModelCatalog.downloads(context), "${e.id}.${e.bytes}.${extOf(e)}.part")

    /** ⭐ Whether a stopped download of [e] is saved. [names]: the downloads folder's, read once for the whole list; only a file that is there is asked for its bytes. */
    fun resumes(context: Context, e: Entry, names: Set<String>): Boolean {
        val f = savedFile(context, e)
        return (f.name in names || f.name + ".part" in names || f.name + ".mt" in names) && ModelInstaller.partialBytes(f) > 0
    }

    private fun extOf(e: Entry): String = e.file.substringAfterLast('.', "bin").lowercase()

    /** What downloads of other versions of [e] left ([savedFile]), and the names without a size from before that rule. */
    private fun dropOtherVersions(context: Context, e: Entry) {
        val keep = savedFile(context, e).name
        // ⚠ Five digits or more is a size: `mrj_x-3` must not take `mrj_x-3.1`'s file for its own.
        val mine = Regex(Regex.escape(e.id) + "\\.(\\d{5,}\\.)?" + Regex.escape(extOf(e)) + "\\.part")
        ModelCatalog.downloads(context).listFiles().orEmpty()
            .mapNotNull { f -> mine.matchAt(f.name, 0)?.value }.distinct().filter { it != keep }
            .forEach { ModelInstaller.discard(File(ModelCatalog.downloads(context), it)) }
    }

    /**
     * ⭐⭐ downloads-6: [e] fetched whole into [savedFile] with the app's one resumable downloader ([ModelInstaller.fetch]),
     * when [savesFirst]; a stopped one from before resumes where it stopped. Null when there is no room for both copies
     * and what the import downloads after them:
     * the caller streams ([open]) as before, and a part file from an earlier try is dropped, as a stream cannot use it and
     * the import needs its room. ⚠ Blocking, network.
     */
    internal fun saveFirst(
        context: Context,
        e: Entry,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
        from: String = url(e),
    ): File? {
        val scratch = ModelCatalog.downloads(context).apply { mkdirs() }
        val saved = savedFile(context, e)
        dropOtherVersions(context, e)
        // ⚠ A DiT whose import downloads cannot be known (no plan for any variant) streams.
        val fetched = if (e.kind == Kind.DIT) CustomModels.ditFetchBytes(context, e.family, File(ModelCatalog.root(context), e.id)) else 0L
        if (fetched == null || !savesFirst(e.bytes, ModelInstaller.partialBytes(saved), ModelInstaller.freeBytes(scratch), fetched)) {
            ModelInstaller.discard(saved)
            return null
        }
        ModelInstaller.fetch(from, saved, e.bytes, "downloading", onProgress, isCancelled)
        return saved
    }

    /**
     * ⭐ Every entry for this phone. ⚠ Blocking, network: the cache answers unless [force] (Refresh), and also when the
     * network fails, so the tab opens on what it showed last.
     */
    /**
     * ⭐ Whether this phone runs [e], from what the catalogue said ([Entry.fit]) and the chip. ⚠⚠ Audit A06-4: a chip
     * KNOWN not to be a Snapdragon (MediaTek, Exynos, Tensor) has no Hexagon NPU, so no QNN context binary runs on
     * it, upscalers included. It read as a known v68 chip with 2 MB and every `_min` zip was offered: 1 to 4 GB
     * downloaded that fails every launch. A DiT file is a GGUF: its own rule ([ditFit]).
     */
    internal fun fitFor(e: Entry, caps: DeviceProbe.Caps?): Fit {
        val known = caps?.known == true
        return when {
            caps?.qualcomm == false && e.kind != Kind.DIT -> Fit.NO
            e.fit == Fit.NO && known -> Fit.NO
            !known -> Fit.UNSURE
            e.kind == Kind.DIT -> ditFit(e.family, caps!!)
            else -> e.fit
        }
    }

    /** @param onStale the network failed and what is returned is the list kept from before: his tab says so (the user, 2026-12-24). */
    fun load(context: Context, force: Boolean = false, onStale: () -> Unit = {}): List<Entry> {
        val cache = File(context.filesDir, CACHE)
        val caps = runCatching { DeviceProbe.caps() }.getOrNull()
        val known = caps?.known == true
        val arch = if (known) caps!!.arch else 79
        val vtcm = if (known) caps!!.vtcmMb else 8
        fun seenOf(root: org.json.JSONObject): Map<String, Long>? = root.optJSONObject("seen")?.let { o ->
            o.keys().asSequence().associateWith { o.getLong(it) }
        }
        // ⭐ "qnn" (repo to its tree) or "owners" (repo to the model that keeps its id, [ownersAfter]).
        fun textsOf(root: org.json.JSONObject?, name: String): Map<String, String> = root?.optJSONObject(name)?.let { o ->
            o.keys().asSequence().associateWith { o.getString(it) }
        }.orEmpty()
        fun raw(root: org.json.JSONObject): List<Entry> {
            val out = ditEntries(root.getString("dit")).toMutableList()
            val q = root.getJSONObject("qnn")
            val created = root.optJSONObject("created")
            val owners = textsOf(root, "owners")
            for (repo in q.keys()) out += qnnEntries(repo, q.getString(repo), arch, vtcm, epochOf(created?.optString(repo)), owners[repo])
            return out
        }
        fun parse(text: String): List<Entry> {
            val root = org.json.JSONObject(text)
            val seen = seenOf(root).orEmpty()
            return raw(root).map { e -> dated(e, seen).copy(fit = fitFor(e, caps)) }
        }
        val oldRoot = runCatching { org.json.JSONObject(cache.readText()) }.getOrNull()
        val oldSeen = runCatching { oldRoot?.let(::seenOf) }.getOrNull()
        // ⭐ The list is fetched once and kept until Refresh (the user, 2026-12-09: "cache the list after first refresh"):
        // the first read is one call per repo of his, many seconds; it expired after 6 h before.
        if (!force && cache.isFile) {
            runCatching { return parse(cache.readText()) }
        }
        return try {
            val root = firstThatAnswers(apiOrigins()) { api ->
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
                org.json.JSONObject().put("dit", dit).put("qnn", qnn).put("created", created)
            }
            val owners = ownersAfter(textsOf(oldRoot, "owners"), textsOf(oldRoot, "qnn"), textsOf(root, "qnn"), arch)
            root.put("owners", org.json.JSONObject(owners))
            val seen = seenAfter(oldSeen, raw(root).map { it.key }, System.currentTimeMillis())
            val text = root.put("seen", org.json.JSONObject(seen)).toString()
            cache.writeText(text)
            parse(text)
        } catch (e: Exception) {
            if (cache.isFile) parse(cache.readText()).also { onStale() } else throw e
        }
    }

    /** ⚠ Tests only: huggingface.co is always the last origin, so an offline phone cannot be played without this. */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var originsForTest: List<String>? = null

    /**
     * ⭐ Review round 2, network-clients-4: where the list is read from, in order. The chosen mirror first, as every
     * download is ([Prefs.apply], as [LoraSources] reads its Hugging Face lists), then huggingface.co itself: a mirror may
     * be a plain file server with no `/api`, so it is never the only way.
     */
    internal fun apiOrigins(): List<String> = originsForTest ?: listOf(Prefs.apply("${Prefs.HF_ORIGIN}api"), "${Prefs.HF_ORIGIN}api").distinct()

    /** ⚠ Pure: [fetch] from each origin in turn until one answers; all failing throws the first failure. */
    internal fun <T> firstThatAnswers(origins: List<String>, fetch: (String) -> T): T {
        var first: Exception? = null
        for (o in origins) {
            try {
                return fetch(o)
            } catch (e: Exception) {
                if (first == null) first = e else first.addSuppressed(e)
            }
        }
        throw first ?: IOException("no address to read the list from")
    }

    /**
     * Whether [e] is on the phone: a model folder or an upscaler with its id. ⚠ Review round 3: a folder that lost a file
     * said installed here and Use ran it into an error, while the model's own card said Incomplete ([isPartial]).
     */
    fun isInstalled(context: Context, e: Entry): Boolean = when (e.kind) {
        Kind.UPSCALER -> UpscalerCatalog.byId(e.id) != null
        else -> folderModel(context, e)?.installed(context) == true
    }

    /** ⭐ [e]'s folder is here with files missing: its row says Incomplete and offers Repair and Delete. */
    fun isPartial(context: Context, e: Entry): Boolean = folderModel(context, e)?.partial(context) == true

    private fun folderModel(context: Context, e: Entry): ModelSpec? =
        if (e.kind != Kind.UPSCALER && File(ModelCatalog.root(context), e.id).isDirectory) ModelCatalog.byId(e.id) else null
}
