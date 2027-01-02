package com.abrah.nightmare

/**
 * ⭐⭐ What the last run really used, model by model: the ONE source of both logs (walkthrough 1.6.424, items 7 and 10).
 *
 * - The LIVE log (the lines on the frame while a run goes) opens each model with [Part.line], one format for every family:
 *   `Krea 2 · NPU INT8 · 1024x1024 · 8 steps · cfg 1 · seed 42`. ⚠ It never shows an engine's own lines.
 * - The FULL log ([ErrorReport]) prints [Part.full] (engine, memory) and every engine line kept by [engineLine].
 *
 * ⚠ Why an object of its own: the report used to name [BackendProcess.lastModelId], so a song's report said it ran the last
 * PICTURE model and carried that model's backend log, with nothing of the music engine's.
 *
 * ⚠ One run at a time ([RunLock]); [begin] starts it. The engines' reader threads write here too, hence the locks.
 */
object RunFacts {

    /** One model of a run. [modelId] is a catalogue id, null for what is not in the catalogue (music, an upscaler). */
    data class Part(
        val model: String,
        /** "NPU", "NPU INT8", "GPU", "CPU": the Run on names. Null when unknown (a test's host, no launch yet). */
        val where: String? = null,
        /** Size or length, steps, seed and the rest, in the order they are read. */
        val params: List<String> = emptyList(),
        val modelId: String? = null,
        /** The engine build, as the app pins it. */
        val engine: String? = null,
        /** How the weights are held: whole or streamed, kept loaded, tiles. */
        val memory: List<String> = emptyList(),
        /** True when the backend server ran it: its log then belongs to this run. */
        val backend: Boolean = false,
        /** A DiT: the engine checks its decode for static ([decodeCheck]). */
        val dit: Boolean = false,
        /** ⭐ HexAnima's MOSS runner made it, which reads fewer knobs ([HexMossKnobs.told]). */
        val hexMoss: Boolean = false,
        /** ⭐ A one-part clip's Keep colours: held or switched off; null where the switch does nothing ([com.abrah.nightmare.npu.WanParts.holds]). */
        val coloursHeld: Boolean? = null,
        /** ⭐ Its parts went on from each other's latents ([com.abrah.nightmare.npu.WanParts.HELD]), where Keep colours does nothing. */
        val partsWentOn: Boolean = false,
        /** ⭐ [FinishNow]: "5/8", the step its picture ended after, of how many. */
        val finished: String? = null,
        /** ⭐ Words the app put into the prompt itself ([PoseWords]). */
        val words: String? = null,
        /** ⭐ [OwnBody]: the person its pose was to be drawn on, by [OwnBody.key]; null with the switch off. */
        val person: String? = null,
        /** …and the plain figure was taken all the same. */
        val plainBody: Boolean = false,
        /** ⭐ [InpaintFix] was used. */
        val inpaintFix: Boolean = false,
        /** ⭐ A 3D object's views painted, of how many: "5/5" ([com.abrah.nightmare.three.ObjectNode]). */
        val painted: String? = null,
        /** ⭐ The other sides a 3D object was made from, by their ports: "left,back". */
        val sides: String? = null,
    ) {
        /** ⭐ The live log's line. */
        val line: String get() = (listOfNotNull(model, where) + params).filter { it.isNotBlank() }.joinToString(" · ")

        /** ⭐ The full log's lines. */
        val full: List<String>
            get() = listOfNotNull(
                (listOf(modelId?.let { "$model [$it]" } ?: model) + listOfNotNull(where) + params + listOfNotNull(finished?.let { "finished early at step $it" }))
                    .filter { it.isNotBlank() }.joinToString(" · "),
                engine?.let { "  engine: $it" },
                memory.takeIf { it.isNotEmpty() }?.let { "  memory: " + it.joinToString("; ") },
            )
    }

    /** What a report reads, copied under the lock. */
    data class Snapshot(
        val parts: List<Part> = emptyList(),
        val decodeCheck: String? = null,
        val engineLog: List<String> = emptyList(),
        /**
         * ⭐ GitHub #219: a video whose frames came out as one colour, in words: the engine's own FLAT line (`dit/250`) when it printed
         * one that [decodeCheck] does not already hold, else what the app saw ([flatClip]); null otherwise. ⚠ Never both: said once.
         */
        val flatClip: String? = null,
        /** ⭐ What each picture cost between the engine's last output and the canvas ([PictureTimes.words]). */
        val pictureTimes: List<String> = emptyList(),
        /** ⭐ The lowest free memory of the run, MB ([CrashReport.lowestFreeMb]); null = not sampled. */
        val lowestFreeMb: Long? = null,
        /** ⭐ GitHub #259: an edit with more pictures than this phone is expected to hold, in one fixed line at the report's top. */
        val overReferences: String? = null,
        /** ⭐ GitHub #260, #202: what the engine said of each picture it decoded twice ([com.abrah.nightmare.Prefs.decodeTwice]), and where they differed. */
        val decodeTwice: List<String> = emptyList(),
        /** ⭐ GitHub #246: what MiniMax H3's tile check found, a line for each decoded part of the clip ([tileCheckWords]). */
        val tileChecks: List<String> = emptyList(),
    )

    private val parts = mutableListOf<Part>()
    private val private = LinkedHashSet<String>()
    private val engineLog = ArrayDeque<String>()
    private var lowestMb: Long? = null
    private var decode: String? = null
    private val twice = ArrayDeque<String>()
    private var twiceDiffered = false

    /** ⚠ False until the engine begins a picture of its own ([NEW_PICTURE]) after [begin], and after [takeDecodesDiffered]. */
    private var runBegun = false
    private var pictureBegun = false
    private val tiles = mutableListOf<String>()
    private var over: Triple<String, String, String>? = null
    private var flat: String? = null
    private var engineFlat: String? = null
    private val times = ArrayDeque<PictureTimes>()

    /** A run starts: [graph] is the flow AS IT RAN, whose texts the report must never carry ([privateTexts]). */
    @Synchronized
    fun begin(graph: Graph) {
        parts.clear()
        engineLog.clear()
        lowestMb = null
        decode = null
        twice.clear()
        twiceDiffered = false
        runBegun = false
        pictureBegun = false
        tiles.clear()
        over = null
        // ⚠ Android may throw one prepared error object twice.
        lost = null
        flat = null
        engineFlat = null
        times.clear()
        private.clear()
        score = null
        fixesLeft = emptySet()
        private += privateTexts(graph)
    }

    /** ⭐ A model starts in this run; returns its live line. */
    @Synchronized
    fun add(part: Part): String {
        parts += part
        return part.line
    }

    /** ⭐ GitHub #259: [node] reads more pictures than expected to work here: [line] for the report, [words] for the person if it fails. */
    @Synchronized
    fun overReferences(node: String, line: String, words: String) {
        over = Triple(node, line, words)
        engineLine(line)
    }

    /** ⭐ [message] of the failed [node], with the words of [overReferences] when that node was the one. */
    @Synchronized
    fun withReferences(node: String, message: String): String =
        over?.takeIf { it.first == node && it.third !in message }?.let { "${message.trimEnd()}\n${it.third}" } ?: message

    /** …when the app's own memory was not enough for it: that error passes the executor by, and its words are made from [e] alone. */
    @Synchronized
    fun outOfMemory(node: String, e: OutOfMemoryError) {
        over?.takeIf { it.first == node }?.let { lost = e to it.third }
    }
    private var lost: Pair<OutOfMemoryError, String>? = null

    /** ⭐ [message] of [e], with the words of [overReferences] when it was that run's. */
    @Synchronized
    fun withReferences(e: Throwable, message: String): String = lost?.takeIf { it.first === e }?.let { "$message\n${it.second}" } ?: message

    /** ⭐ The run ends: its lowest free memory is kept for the report, and said for one the backend drew. */
    @Synchronized
    fun ended(lowest: Long?): String? {
        lowestMb = lowest ?: return null
        return lowestWords(lowest).takeIf { parts.any { it.backend } }
    }

    /** ⚠ Pure. */
    fun lowestWords(mb: Long): String = "lowest free memory: ${gb(mb shl 20)} GB"

    /** ⭐ [FinishNow]: the model that is drawing ended its picture after step [at] of [of]. */
    @Synchronized
    fun finishedEarly(at: Int, of: Int) {
        if (parts.isNotEmpty()) parts[parts.lastIndex] = parts.last().copy(finished = "$at/$of")
    }

    /** ⭐ The clip that is made joins its parts by their latents ([com.abrah.nightmare.npu.WanParts.HELD]). */
    @Synchronized
    fun partsWentOn() {
        if (parts.isNotEmpty()) parts[parts.lastIndex] = parts.last().copy(partsWentOn = true)
    }

    /** ⭐ [PoseWords]: the model that is drawing was told [words] as well. */
    @Synchronized
    fun wordsAdded(words: String) {
        if (parts.isNotEmpty()) parts[parts.lastIndex] = parts.last().copy(words = words)
    }

    /** ⭐ [OwnBody]: the model that is drawing was to use the body of the person [key]; [plain] = it got the plain figure. */
    @Synchronized
    fun person(key: String, plain: Boolean) {
        if (parts.isNotEmpty()) parts[parts.lastIndex] = parts.last().copy(person = key, plainBody = plain)
    }

    /** ⭐ The model that is drawing went on with another start ([GpuSteps]): where, and its line once more. Null where it is not the one named last. */
    @Synchronized
    fun movedTo(now: BackendProcess.Launched?): String? {
        val last = parts.lastOrNull()?.takeIf { now != null && it.modelId == now.modelId } ?: return null
        parts[parts.lastIndex] = last.copy(where = now!!.where, engine = now.engine, memory = now.memory)
        return parts.last().line
    }

    /** ⭐ The model that is drawing uses [InpaintFix]. */
    @Synchronized
    fun inpaintFix() {
        if (parts.isNotEmpty()) parts[parts.lastIndex] = parts.last().copy(inpaintFix = true)
    }

    /** ⭐ A text the report must not carry: a score sung from the lyrics, a compiled layout. */
    @Synchronized
    fun keepPrivate(text: String?) {
        if (!text.isNullOrBlank()) private += text
    }

    /** ⭐ The fixes (Fix faces, Fix hands) switched on that redrew nothing: none found, all at full size already, or skipped. */
    @Volatile private var fixesLeft: Set<String> = emptySet()

    /** ⭐ Fix [param] is switched on and has not redrawn anything yet, or [did]. */
    @Synchronized
    fun fix(param: String, did: Boolean) { fixesLeft = if (did) fixesLeft - param else fixesLeft + param }

    /** ⭐ What [fix] said of the sampler that just ended; the next one starts with nothing. */
    @Synchronized
    fun takeFixesLeft(): Set<String> = fixesLeft.also { fixesLeft = emptySet() }

    /** ⭐ The score a song of this run was sung from, for its Info. ⚠ Private as the lyrics are. */
    @Volatile var score: String? = null
        private set

    fun keepScore(text: String) {
        keepPrivate(text)
        score = text.trim().ifEmpty { null }
    }

    @Synchronized
    fun privateTexts(): List<String> = private.toList()

    /** ⚠ Pure: every text a person wrote in [graph]: prompts, lyrics, a score, a layout's boxes. */
    fun privateTexts(graph: Graph): List<String> = graph.nodes.flatMap { n ->
        n.params.filterKeys { k -> PRIVATE_KEYS.any { k.contains(it, ignoreCase = true) } }.values
    }.filter { it.isNotBlank() }

    private val PRIVATE_KEYS = listOf("prompt", "negative", "lyrics", "score", "caption", "layout")

    /**
     * ⭐ One line of an engine that is not the backend server (music, the in-process video): kept for the full log only.
     * ⚠ Progress counters are left out ([counter]): a 30 s song prints 30 of them and would push its own launch out.
     */
    @Synchronized
    fun engineLine(line: String) {
        val t = line.trimEnd()
        if (t.isBlank() || counter(t)) return
        val kept = PERSONAL.find(t.trimStart())?.let { it.value + " [removed]" } ?: t
        engineLog.addLast(kept)
        LastLines.add(kept)
        while (engineLog.size > ENGINE_LINES) engineLog.removeFirst()
    }

    private const val ENGINE_LINES = 300

    /** ⚠ Pure: a step or token counter, the 3D program's own and its sign of life, or ACE-Step's list of every model file it knows. */
    internal fun counter(line: String): Boolean = line.trimStart().let { t ->
        t.startsWith("[ace_music.progress]") || t.startsWith("[Registry]") || t.startsWith("@3d alive") || t.startsWith("@3d step") || COUNTER.containsMatchIn(t)
    }

    private val COUNTER = Regex("""^\[(DiT|NAR|LM-Phase\d)] Step \d+|^\[AR] \w+ \d+/\d+|^\[SheetSage] Decoding \d+/""")

    /** An engine line that repeats the description or the lyrics (ACE-Step's `[Request] caption: …`, its plan's `caption: …`). */
    private val PERSONAL = Regex("""^(\[Request] )?(caption|lyrics|text|prompt)\s*[:=]""", RegexOption.IGNORE_CASE)

    /** ⭐ The engine's `decode check: …` line (`dit/159`), read as the backend prints it. */
    @Synchronized
    fun backendLine(line: String) {
        // ⚠ Read whenever it comes: the backend's output is a pipe, and the line may land after the picture did.
        ENGINE_MS.find(line)?.let { m ->
            val ms = m.groupValues[2].toLongOrNull()
            times.lastOrNull()?.let { if (m.groupValues[1] == "Enc") it.packMs = ms else it.sendMs = ms }
        }
        // ⚠ A picture cancelled in its decode is decoded to the end while the next Run waits for the engine: what came before the new picture's first line is
        // the old one's. Only the first picture of each: a second face must not wipe what the first one said.
        if (NEW_PICTURE.containsMatchIn(line)) {
            if (!runBegun) twice.clear()
            if (!pictureBegun) twiceDiffered = false
            runBegun = true
            pictureBegun = true
        }
        line.indexOf(DECODE_TWICE).takeIf { it >= 0 }?.let {
            val words = line.substring(it + DECODE_TWICE.length).trim()
            twice.addLast(words)
            while (twice.size > TWICE_LINES) twice.removeFirst()
            if (DIFFER_MARK in words) twiceDiffered = true
        }
        tileCheckWords(line)?.let { if (tiles.size < TILE_LINES) tiles += it }
        val at = line.indexOf(DECODE_CHECK)
        if (at < 0) return
        val words = line.substring(at + DECODE_CHECK.length).trim()
        decode = words
        // ⭐ GitHub #219, the engine's flat check (`dit/250`): kept even when a later decode check line takes [decode]'s place.
        if (FLAT_MARK in words) engineFlat = words
    }

    private val ENGINE_MS = Regex("""^(Enc|Image send) time: (\d+)ms""")

    /** ⭐ A picture is asked of the engine: what the backend prints about its delivery from here on is this one's. */
    @Synchronized
    fun pictureAsked() {
        times.addLast(PictureTimes())
        while (times.size > PICTURES) times.removeFirst()
    }

    /** ⭐ The newest picture's times, filled in under the lock; nothing when none was asked for ([begin] came in between). */
    @Synchronized
    fun pictureTime(set: PictureTimes.() -> Unit) {
        times.lastOrNull()?.set()
    }

    /** ⭐ The newest picture reached the canvas: its line, once, or null when there is none to tell. */
    @Synchronized
    fun pictureShown(nowNanos: Long = System.nanoTime()): String? {
        val t = times.lastOrNull()?.takeIf { it.arrivedNanos != 0L && it.shownMs == null } ?: return null
        t.shownMs = (nowNanos - t.arrivedNanos) / 1_000_000
        return t.words()
    }

    private const val PICTURES = 8

    private const val DECODE_CHECK = "decode check: "

    /** ⭐ The engine's `dit/341`: one line a picture, `<model> <W>x<H>: …`, and before it one a place where two decodes differ. */
    private const val DECODE_TWICE = "decode twice: "

    /** The engine's first line of a picture, once it has the engine to itself: `image.cpp:1110 - generate_image 1024x1024`. ⚠ Not its last, `generate_image completed`. */
    private val NEW_PICTURE = Regex("""generate_image \d+x\d+""")
    private const val DIFFER_MARK = "the decodes DIFFER"
    private const val TWICE_LINES = 60

    /** ⭐ Two decodes of the picture just made differed. Said once: the next picture of this run starts with false. */
    @Synchronized
    fun takeDecodesDiffered(): Boolean = twiceDiffered.also { twiceDiffered = false; pictureBegun = false }

    /** ⭐ [draw], then [say] when two decodes of what IT drew differed. ⚠ What an earlier render left unsaid (one that failed, an enlargement) is not its own. */
    inline fun <T> sayingDecodes(say: () -> Unit, draw: () -> T): T {
        takeDecodesDiffered()
        val drawn = draw()
        if (takeDecodesDiffered()) say()
        return drawn
    }

    /** A clip has up to 10 parts. */
    private const val TILE_LINES = 12

    private val TILE_CHECK = Regex("""tile check: \d+ pieces, tiles differ by (\S+) of 255 at most, limit ([\d.]+); (\d+) decoded again, (\d+) replaced""")

    /**
     * ⚠ Pure: engine `dit/342`'s line in the report's words, or null for any other line. ⚠ "no better" is all it tells of a piece that was not taken: the
     * second decode had the same bytes, or other ones that fit no better. A piece that was taken did have other bytes.
     */
    internal fun tileCheckWords(line: String): String? {
        val (worst, limit, again, taken) = TILE_CHECK.find(line)?.destructured ?: return null
        val n = again.toInt()
        val end = when {
            n == 0 -> ""
            taken.toInt() == n -> ", taken"
            taken == "0" -> ", no better"
            else -> ", $taken taken, the others no better"
        }
        return "tile check: worst ${worst.toDoubleOrNull()?.let { Math.round(it).toString() } ?: worst} of 255 (limit ${limit.substringBefore('.')})" +
            (if (n == 0) "" else ", $n ${if (n == 1) "piece" else "pieces"} decoded again") + end
    }

    /** ⭐ The engine's flat-frame verdict in a decode check line (`decode check: <model> <W>x<H>: FLAT, <n> frame(s) of one colour, …`). */
    internal const val FLAT_MARK = ": FLAT,"

    /**
     * ⭐ This run's decode was static and done once more. ⚠ Not when both passes agreed: then the picture is meant to be so.
     * ⚠ GitHub #219: nor a FLAT line (`dit/250`): one colour is not static, and nothing was decoded again for it.
     */
    @Synchronized
    fun decodedTwice(): Boolean = decode?.let { "both passes agree" !in it && FLAT_MARK !in it } == true

    /**
     * ⭐ GitHub #219: this run's video came out as one colour ([com.abrah.nightmare.npu.FlatClip]), in the report's words. ⚠ Left out
     * of [snapshot] when the engine printed its own FLAT line ([FLAT_MARK]): the report says it once.
     */
    @Synchronized
    fun flatClip(words: String) {
        flat = words
    }

    @Synchronized
    fun snapshot(): Snapshot {
        val engine = engineFlat
        return Snapshot(
            parts.toList(), decode, engineLog.toList(), if (engine != null) engine.takeIf { it != decode } else flat,
            times.mapNotNull { it.words() }, CrashReport.lowestFreeMb() ?: lowestMb, over?.second, twice.toList(), tiles.toList(),
        )
    }

    /** ⚠ Pure: the mode's name as Run on says it, from [BackendProcess.routeWhere]'s longer words. */
    fun modeName(where: String): String = where.replace("NPU, INT8 HMX", "NPU INT8")

    /** ⭐ MOSS ([DitMemoryPlan.keepsDit]): the engine lets its DiT go for the encoder of a new prompt, so "between pictures" was true only for the same one. */
    const val KEPT_FOR_PROMPT = "stays loaded for the same prompt, a new prompt reads it again"

    /**
     * ⚠ Pure: a DiT launch's memory, from its plan. ⭐ [availBytes]: what was free when the plan was made, beside what it counted
     * for loading the model whole (GitHub #206: a report had only the RAM free after the run, so a wrong count could not be seen).
     */
    fun ditMemory(
        plan: DitMemoryPlan.Plan, spectrum: Boolean = false, keepsRunners: Boolean = false, availBytes: Long = 0L,
    ): List<String> = listOfNotNull(
        plan.budget?.let { "streamed, $it GiB at a time" } ?: "loaded whole",
        availBytes.takeIf { it > 0 }?.let { free ->
            "${gb(free)} GB free at launch" + (plan.wholeNeeds?.let { ", ${gb(it)} needed to load it whole" } ?: "")
        },
        "weights read from storage for each stage".takeIf { plan.allDisk },
        "model let go before the decode".takeIf { plan.releaseDit },
        "stays loaded between pictures".takeIf { keepsRunners },
        KEPT_FOR_PROMPT.takeIf { plan.keepDit && !keepsRunners },
        "decoded in tiles".takeIf { plan.vaeTile != null },
        plan.refCapPixels?.let { "references at ${"%.1f".format(java.util.Locale.ROOT, it / 1e6)} MP at most" },
        "Spectrum on".takeIf { spectrum },
    )

    /**
     * ⚠ Pure: which decoder a picture DiT's launch really got, read off its environment [env], and the person's choice ([full], [DitDecoder]). A real 8s Gen 4
     * spent 275 of 408 s in the full one on its CPU, and its log did not say why (TG-085, 2026-12-28).
     * ⚠ Null for what decodes another way: video, HexAnima's route ([ownRoute]).
     */
    fun decoder(family: Family?, env: Map<String, String>, full: Boolean, ownRoute: Boolean = false): String? {
        if (family == null || family == Family.WAN || ownRoute) return null
        val on = env["NM_DIT_BACKEND"]?.let { Regex("vae=([A-Za-z]+)").find(it)?.groupValues?.get(1) } ?: "HTP"
        val where = when { on == "CPU" -> "CPU"; on.startsWith("GPU") -> "GPU"; else -> "NPU" }
        return "decoder: ${if (env["NM_DIT_TAESD"].isNullOrEmpty()) "full" else "small"}, on the $where (${if (full) "Full" else "Auto"})"
    }

    private fun gb(bytes: Long): String = "%.1f".format(java.util.Locale.ROOT, bytes / 1e9)

    /** ⚠ Pure: a QNN launch's memory. */
    fun qnnMemory(lowRam: Boolean): List<String> =
        listOf(if (lowRam) "low RAM mode, one part loaded at a time" else "loaded whole")

    /**
     * ⚠ Pure: a picture model's params. ⚠ [denoise] only where a picture is wired in: on text to image it does nothing.
     * [loras] as the request carries them, the prompt's tags included.
     */
    fun picture(
        width: Int, height: Int, steps: String?, cfg: String?, scheduler: String?, seed: String?,
        denoise: String? = null, loras: String? = null,
    ): List<String> = listOfNotNull(
        "${width}x$height",
        steps.said()?.let { "${number(it)} steps" },
        cfg.said()?.let { "cfg ${number(it)}" },
        scheduler.said(),
        denoise.said()?.toDoubleOrNull()?.takeIf { it > 0.0 && it < 1.0 }?.let { "denoise ${number(it.toString())}" },
        seed.said()?.let { "seed $it" },
        loras(loras),
    )

    /** ⚠ Pure: "LoRA detail 0.8, style 1", or null without any. */
    fun loras(spec: String?): String? =
        LoraSpec.parse(spec).takeIf { it.isNotEmpty() }?.let { "LoRA " + LoraSpec.summary(it) }

    /** ⚠ Pure: the same from the paths a request carries. */
    fun loras(files: List<Pair<String, Double>>): String? =
        files.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "LoRA ") { (f, s) ->
            f.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.') + " " + number(s.toString())
        }

    private fun String?.said(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun number(s: String): String = s.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: s

    /**
     * ⚠ Pure: a line of the first video pipeline (`npu/Video.kt`, `FirstFrame.kt`, `VideoWriter.kt`) for the live log, or null
     * when it is the engine talking to us: token ids, timings, RAM, the encoder's name. "[4/6] MMDiT 18 calls" reads "4/6 MMDiT 18 calls".
     */
    fun videoLine(line: String): String? {
        val t = line.trim()
        if (t.isEmpty() || VIDEO_RAW.any { it in t } || t.startsWith("encoder ")) return null
        return STAGE.replace(t, "$1 ")
    }

    private val STAGE = Regex("""^\[(\d+/\d+)]\s*""")
    private val VIDEO_RAW = listOf("[t] ", "ids[0..7]", " rms ", "rss ", " floats", "encoder_hidden_states", "released first-frame graphs")

    /** ⭐ A pipeline's log sink: every line to logcat and the full log, the readable ones to [say]. */
    fun videoSink(tag: String, say: (String) -> Unit): (String) -> Unit = { line ->
        android.util.Log.i(tag, line)
        engineLine(line.trim())
        videoLine(line)?.let(say)
    }
}
