package com.abrah.nightmare

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ⭐⭐⭐ **What a person sends us when something failed** — the text behind the
 * share icon on an [com.abrah.nightmare.ui.ErrorNotice].
 *
 * ⚠⚠⚠ Reported 2026-10-01: four failures from users' phones (FLUX.2 9B and Z-Image
 * imports, a Krea `dit.gguf` swap, an SDXL checkpoint) arrived as screenshots of
 * one red line, `generate failed http -1 — EOFException: no message`. The
 * backend had written why in its own log, which never leaves the phone. ⇒ One
 * report, shown in full BEFORE it is shared: the message, the last recorded
 * exception's stack, the backend's log and how it exited, and the phone.
 *
 * ⚠⚠ **No prompt text** — the user's call, 2026-10-01. Reports go to strangers
 * and group chats, and a prompt can be explicit. The backend prints the prompt
 * on every request (`Req Rcvd: P:… NP:…`), so [redact] removes that AND every
 * line of every prompt on the canvas wherever else it turns up.
 *
 * ⚠ Everything but [build] is pure, so `ErrorReportTest` reaches it on the JVM.
 */
object ErrorReport {

    /** The newest exception anything [record]ed, with when. */
    data class Failure(val atMs: Long, val trace: String)

    @Volatile
    var last: Failure? = null
        private set

    /**
     * ⭐ Call where a failure is CAUGHT and turned into a message — the message
     * survives to the screen, the stack does not, unless it is kept here.
     */
    fun record(t: Throwable) {
        last = Failure(System.currentTimeMillis(), t.stackTraceToString().take(TRACE_MAX))
    }

    private const val TRACE_MAX = 16_000
    private const val PROMPT = "[prompt removed]"

    /** Everything the text is made of — gathered by [build], rendered by [render]. */
    data class Facts(
        /** ⭐ What failed, or null for the log of a run that did not: no "error:" line, and the header says full log. */
        val message: String?,
        val nowMs: Long,
        val version: String,
        val device: String,
        val android: String,
        val chip: String,
        val ramTotal: Long,
        val ramAvailable: Long,
        val storageFree: Long,
        val model: String?,
        val modelFiles: List<Pair<String, Long>>,
        val backendRunning: Boolean,
        val backendExit: BackendProcess.Exit?,
        val backendTail: List<String>,
        val appLog: List<String>,
        val failure: Failure?,
        /**
         * ⭐ The QNN runtime folder (`filesDir/qnnruntime`), name and size, when the backend failed in QNN: a v85
         * phone runs QAIRT 2.51's core libraries over 2.50's, and two SM8975 reports (`Failed to load skel, 1002`)
         * said nothing about which files the DSP was handed (`docs/DEVICES.md` §4b).
         */
        val qnnRuntime: List<Pair<String, Long>> = emptyList(),
        /** ⭐ Which build ([storeName]), beside the version. */
        val store: String = "",
        /** ⭐ What the last run used, model by model ([RunFacts]). */
        val run: RunFacts.Snapshot = RunFacts.Snapshot(),
    ) {
        /** ⚠ The last run used only engines that are not the backend (a song): the backend's log is another run's. */
        val backendUnused: Boolean get() = run.parts.isNotEmpty() && run.parts.none { it.backend }
    }

    /** ⭐ The build's name in every log's header. ⚠ `PLAY` is the other build flavour's own field; every other build is GitHub's. */
    fun storeName(play: Boolean = BuildConfig.PLAY): String = if (play) "build B" else "GitHub build"

    /**
     * ⭐⭐ Strip the prompt out of one log line.
     *
     * ⚠ Two passes, because neither alone is enough: the backend's request line
     * is recognisable but a prompt with a newline in it spills onto lines that
     * are not, and the canvas's prompts are known but the backend may have
     * received an older one. Fragments under 4 characters are left alone —
     * redacting "a" would shred every line.
     */
    fun redact(line: String, prompts: Collection<String>): String {
        var out = line
        val req = out.indexOf("Req Rcvd: P:")
        if (req >= 0) {
            val head = out.substring(0, req) + "Req Rcvd: P:$PROMPT NP:$PROMPT"
            // ⚠ The LAST one: a prompt may say " S:5" itself.
            val rest = Regex(""" S:-?\d""").findAll(out, req).lastOrNull()
            out = if (rest != null) head + out.substring(rest.range.first) else head
        }
        // ⚠ A clip's own request line (`VideoEndpoint.hpp`): an earlier clip's prompt is on no canvas any more.
        val clip = out.indexOf("Video Rcvd: P:")
        if (clip >= 0) {
            val rest = Regex(""" Size:\d+x\d+x\d+ Seed:""").findAll(out, clip).lastOrNull()
            out = out.substring(0, clip) + "Video Rcvd: P:$PROMPT" + (rest?.let { out.substring(it.range.first) } ?: "")
        }
        out = redactTokens(out)
        val pieces = prompts.flatMap { p -> listOf(p.trim()) + p.lines().map { it.trim() } }
            .filter { it.length >= 4 }
            .distinct()
            .sortedByDescending { it.length }
        for (piece in pieces) {
            out = if (piece.length < CLIP_SEED) out.replace(piece, PROMPT) else redactClipped(out, piece)
        }
        return out
    }

    /**
     * ⭐⭐ The backend's log, oldest first, without a prompt. ⚠ [redact] sees one line, and a prompt with line breaks spills
     * onto lines with no marker: only the canvas's own prompts were found there, so an older one stayed in the report.
     * Between a request's first line and the line its settings are on, only what the engine, the launch or the exit wrote
     * is kept; the settings join the first line. ⚠ A log cut in the middle of a prompt starts with its later lines.
     * ⚠⚠ The tokenizer writes the prompt out again, line breaks and all ([TOKENIZER_LINE]): the same rule, up to its token list.
     */
    internal fun redactLog(lines: List<String>, prompts: Collection<String>): List<String> {
        val out = mutableListOf<String>()
        var open = -1
        var seen = false
        var echo = Echo.NONE
        for ((at, line) in lines.withIndex()) {
            val end = REQUEST_END.findAll(line).lastOrNull()?.range?.first
            when {
                REQUEST_START.containsMatchIn(line) -> {
                    out += redact(line, prompts)
                    open = if (end == null) out.lastIndex else -1
                    seen = true
                    echo = Echo.NONE
                }
                TOKENIZER_LINE.containsMatchIn(line) -> {
                    out += redact(line, prompts)
                    echo = echoAfter(line)
                }
                OWN_LINE.containsMatchIn(line) -> {
                    out += redact(line, prompts)
                    echo = Echo.NONE
                    if (!ENGINE_LINE.containsMatchIn(line)) { open = -1; seen = true }
                }
                open >= 0 -> if (end != null) { out[open] += line.substring(end); open = -1 }
                echo == Echo.PROMPT -> TOKEN_SPILL.find(line)?.let { m ->
                    out += PROMPT + redactTokens(line.substring(m.range.first))
                    echo = echoAfter(line)
                }
                echo == Echo.LIST -> {}
                !seen && TOKEN_SPILL.containsMatchIn(line) -> {
                    out.retainAll { OWN_LINE.containsMatchIn(it) }
                    out += PROMPT + redactTokens(line.substring(TOKEN_SPILL.find(line)!!.range.first))
                    seen = true
                    echo = echoAfter(line)
                }
                // ⚠ …or inside its token list, which holds the prompt again: `', 1], ]`, or the T5 form's `"]` before the engine's next line.
                !seen && (PARSE_END.containsMatchIn(line) ||
                    (SPLIT_END.containsMatchIn(line) && lines.getOrNull(at + 1)?.let { ENGINE_LINE.containsMatchIn(it) } == true)) -> {
                    out.retainAll { OWN_LINE.containsMatchIn(it) }
                    out += PROMPT
                    seen = true
                }
                !seen && end != null -> {
                    out.retainAll { OWN_LINE.containsMatchIn(it) }
                    out += PROMPT + line.substring(end)
                    seen = true
                }
                else -> out += redact(line, prompts)
            }
        }
        return out
    }

    /** What a tokenizer's echo still owes after a line: the rest of the prompt, or of the token list, which holds it again. */
    private enum class Echo { NONE, PROMPT, LIST }

    /** ⚠ A list cut by a line break ends only at the next line of the engine's own: a prompt's line can end in `]` too. */
    private fun echoAfter(line: String): Echo = when {
        !TOKEN_SPILL.containsMatchIn(line) -> Echo.PROMPT
        LIST_END.containsMatchIn(line) -> Echo.NONE
        else -> Echo.LIST
    }

    private val LIST_END = Regex("""(,\s*|"|\[)\]\s*$""")

    private val PARSE_END = Regex("""', -?\d+(\.\d+)?\], \]\s*$""")

    private val SPLIT_END = Regex(""""\]\s*$""")

    private val REQUEST_START = Regex("(Req|Video) Rcvd: P:")

    /** ⚠ What follows the prompt in `main.cpp`'s and `VideoEndpoint.hpp`'s request lines. */
    private val REQUEST_END = Regex(""" S:-?\d+ CFG:| Size:\d+x\d+x\d+ Seed:""")

    private val ENGINE_LINE = Regex("""^\s*\d+(\.\d+)?ms\s*\[""")

    private val OWN_LINE = Regex("""^\s*\d+(\.\d+)?ms\s*\[|^exec: |^\[exited """)

    /**
     * ⭐⭐ The engine's tokenizer lines (GitHub #88): `split prompt "…" to 89 tokens ["1", "Ġgirl", …]`, the T5 form with
     * no count, and `parse '…' to [['…', 1], ]`. Replacing the prompt left the token list, and byte-level BPE tokens ARE
     * the text, so a report people are asked to post publicly carried the prompt verbatim. ⇒ Everything after the
     * marker goes, known prompt or not; the count stays. ⚠ The spill-over forms are for a prompt with a newline in it,
     * whose tail lands on a line of its own.
     */
    private fun redactTokens(line: String): String {
        TOKENIZER_LINE.find(line)?.let { m ->
            val count = TOKEN_COUNT.findAll(m.value).lastOrNull()?.groupValues?.get(1)
            return line.substring(0, m.range.first) + m.groupValues[1] + " " + PROMPT + (count?.let { " to $it tokens $TOKENS" } ?: " $TOKENS")
        }
        return TOKEN_SPILL.replace(line) { it.groupValues[1] + it.groupValues[2] + TOKENS }
    }

    private const val TOKENS = "[***]"
    private val TOKENIZER_LINE = Regex("""(split prompt|[ch]pp:\d+\s+- parse) ["'].*""")
    private val TOKEN_COUNT = Regex(""" to (\d+) tokens """)
    private val TOKEN_SPILL = Regex("""( to (?:\d+ )?tokens )\[.*|( to )\[\[.*""")

    /** A prompt's first this-many characters identify it in a clipped preview. */
    private const val CLIP_SEED = 12

    /**
     * ⚠⚠ The run log shows a prompt CLIPPED (`一张充满生活电影感的…`), which an
     * exact match never finds. ⇒ Anchor on the first [CLIP_SEED] characters,
     * then take as much of the prompt as matches, and the ellipsis after it.
     */
    private fun redactClipped(line: String, piece: String): String {
        val seed = piece.take(CLIP_SEED)
        val sb = StringBuilder()
        var from = 0
        while (true) {
            val at = line.indexOf(seed, from)
            if (at < 0) break
            var end = at
            while (end < line.length && end - at < piece.length && line[end] == piece[end - at]) end++
            if (end < line.length && line[end] == '…') end++
            sb.append(line, from, at).append(PROMPT)
            from = end
        }
        return sb.append(line, from, line.length).toString()
    }

    /**
     * ⚠ The QNN runtime narrates every context it opens — `QnnDsp <I>` lines,
     * power-config chatter and blank lines — ~85% of a 400-line log, the same
     * on every launch (a user's report, 2026-10-01). Its `<W>`/`<E>` lines and
     * everything the engine says stay.
     */
    internal fun routine(line: String): Boolean {
        val t = line.trim()
        // ⚠ Except an `<I>` line naming a VERSION, a skel or stub, or a library: what loaded is the evidence a
        // QNN failure needs, and it was all being left out (the SM8975 report, 2026-10-23).
        if ("QnnDsp <I>" in t && KEEP_INFO.any { it in t }) return false
        return t.isEmpty() || "QnnDsp <I>" in t || "htpPerfInfrastructure" in t ||
            "m_CFBCallbackInfoObj" in t || "setInferenceBufferForHtpExtensionSkel" in t
    }

    private val KEEP_INFO = listOf("ersion", "kel", "tub", ".so", "rch", "SoC", "soc")

    private fun gb(bytes: Long) = if (bytes <= 0) "?" else String.format(Locale.US, "%.2f GB", bytes / 1e9)

    private fun mb(bytes: Long) = String.format(Locale.US, "%.1f MB", bytes / 1e6)

    private const val ERROR_HEADER = "Nightmare error report"
    private const val FULL_LOG_HEADER = "Nightmare full log"

    /**
     * ⭐ A log kept with a result before 1.6.425 opened as an error report ("error: A report of this run (it did not fail)",
     * in the app's language). Only a finished run's log is ever kept ([com.abrah.nightmare.canvas.ResultsStore.keepLog]),
     * so it is shown as the full log it is.
     */
    fun asFullLog(kept: String): String {
        if (!kept.startsWith(ERROR_HEADER)) return kept
        return kept.replaceFirst(ERROR_HEADER, FULL_LOG_HEADER).replaceFirst(KEPT_ERROR_LINE, "")
    }

    private val KEPT_ERROR_LINE = Regex("(?m)^error: .*\\R\\R?")

    /** ⭐ The version name in a kept report's `app:` line ("app: 1.6.369 (676) · GitHub build"), as [render] writes it; null without one. */
    fun versionIn(report: String): String? = APP_LINE.find(report)?.groupValues?.get(1)

    /** ⚠ A version and its code, so a later log line that happens to start with "app:" is not read as one. */
    private val APP_LINE = Regex("(?m)^app: (\\d+(?:\\.\\w+)+) \\(\\d+\\)")

    /** ⭐ What a shared report is (the user, 2026-12-28: "Not everything is an error"). ⚠ Said by who opens it, never read out of the text. */
    enum class Kind(internal val word: String, internal val share: Int) {
        LOG("log", R.string.share_log),
        ERROR("error", R.string.share_error_report),
    }

    /** ⭐ `nightmare-log-anima-turbo-1-1-1.6.490-20261228-1450.txt`: the model, version and time are the report's own, so a kept log names its run. */
    internal fun fileName(kind: Kind, report: String, now: Date = Date()): String {
        val at = TIME_LINE.find(report)?.destructured?.let { (y, mo, d, h, mi) -> "$y$mo$d-$h$mi" }
            ?: SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(now)
        return listOfNotNull("nightmare", kind.word, modelWord(report), versionIn(report) ?: BuildConfig.VERSION_NAME, at).joinToString("-") + ".txt"
    }

    /**
     * ⚠⚠ Only a name the APP gave goes into a file name: a catalogue id, or one of [OWN_LABELS]. An import, or a model that is
     * no longer here, is `own-model`: its name is the user's file's. Null when the report has none.
     */
    private fun modelWord(report: String): String? {
        val from = APP_LINE.find(report)?.range?.last ?: return null
        val said = MODEL_LINE.find(report, from)?.groupValues?.get(1)?.trim() ?: return null
        if (said == "none") return null
        val id = MODEL_ID.find(said)?.groupValues?.get(1) ?: said
        val name = ModelCatalog.byId(id)?.takeIf { !it.isCustom }?.id ?: said.takeIf { it in OWN_LABELS } ?: return "own-model"
        return name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).trimEnd('-')
    }

    /** ⭐ What [RunFacts.Part.model] says for a model that is not in the catalogue and is the app's own. */
    private val OWN_LABELS = setOf(
        com.abrah.nightmare.music.MusicModel.LABEL, com.abrah.nightmare.music.MusicModel.XL_LABEL,
        com.abrah.nightmare.music.MusicModel.FLASH_LABEL, com.abrah.nightmare.music.MusicModel.YUE_LABEL,
        com.abrah.nightmare.music.MusicModel.COVER_LABEL, "Neodragon", "LivePortrait",
    )

    private val TIME_LINE = Regex("(?m)^time: (\\d{4})-(\\d\\d)-(\\d\\d) (\\d\\d):(\\d\\d)")
    private val MODEL_LINE = Regex("(?m)^model: (.*)$")
    private val MODEL_ID = Regex("\\[([^\\[\\]]+)\\] · [^·]* · [^·]*$")

    /** ⭐ The report's text — what the dialog shows and what Share sends, byte for byte. */
    fun render(f: Facts, prompts: Collection<String>): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine(if (f.message != null) ERROR_HEADER else FULL_LOG_HEADER)
            appendLine("time: ${time.format(Date(f.nowMs))}")
            f.run.overReferences?.let { appendLine(it) }
            appendLine()
            if (f.message != null) {
                appendLine("error: ${redact(f.message, prompts)}")
                appendLine()
            }
            appendLine("app: ${f.version}" + if (f.store.isBlank()) "" else " · ${f.store}")
            appendLine("phone: ${f.device} · Android ${f.android}")
            appendLine("chip: ${f.chip}")
            appendLine("RAM: ${gb(f.ramTotal)} total, ${gb(f.ramAvailable)} available now")
            appendLine("storage free: ${gb(f.storageFree)}")
            if (f.run.parts.isNotEmpty()) {
                appendLine()
                appendLine("last run:")
                f.run.parts.forEach { p -> p.full.forEach { appendLine("  " + redact(it, prompts)) } }
                // ⭐ GitHub #219: a video of one flat colour is said here, in place of "nothing to redo" (the engine's check cannot see it).
                if (f.run.parts.any { it.dit }) appendLine(
                    "  decode check: " + listOfNotNull(f.run.decodeCheck, f.run.flatClip).joinToString("; ").ifEmpty { "nothing to redo" },
                )
                // ⭐ With the chip in the same line: people paste single lines of a report.
                f.run.decodeTwice.forEach { appendLine("  decode twice (${f.chip.split(" · ").take(2).joinToString(", ")}): $it") }
                f.run.tileChecks.forEach { appendLine("  $it") }
                f.run.pictureTimes.forEach { appendLine("  picture times: $it") }
                f.run.lowestFreeMb?.let { appendLine("  " + RunFacts.lowestWords(it)) }
                appendLine()
            }
            appendLine("model: ${f.model ?: "none"}")
            f.modelFiles.forEach { (name, bytes) -> appendLine("  $name  ${mb(bytes)}") }
            if (f.qnnRuntime.isNotEmpty()) {
                appendLine("qnn runtime:")
                f.qnnRuntime.forEach { (name, bytes) -> appendLine("  $name  ${mb(bytes)}") }
            }
            appendLine()
            append("backend: ").appendLine(
                when {
                    f.backendUnused -> "not used by this run"
                    f.backendRunning -> "running"
                    f.backendExit == null -> "not started"
                    else -> {
                        val e = f.backendExit
                        val ago = (f.nowMs - e.atMs) / 1000
                        "exited ${e.code} ${ago}s ago" +
                            (if (e.byApp) " (stopped by the app)" else "") +
                            (BackendProcess.exitMeaning(e)?.let { ". $it" } ?: "")
                    }
                },
            )
            f.failure?.let {
                appendLine()
                appendLine("last recorded exception (${time.format(Date(it.atMs))}):")
                appendLine(redact(it.trace, prompts).trimEnd())
            }
            if (f.run.engineLog.isNotEmpty()) {
                appendLine()
                val kept = redactLog(f.run.engineLog, prompts)
                appendLine("engine log (oldest first, ${kept.size} lines):")
                kept.forEach { appendLine(it) }
            }
            if (f.backendTail.isNotEmpty() && !f.backendUnused) {
                val said = f.backendTail.filterNot(::routine)
                val kept = redactLog(said, prompts)
                appendLine()
                appendLine(
                    "backend log (oldest first, ${kept.size} lines" +
                        (f.backendTail.size - said.size).let { if (it > 0) "; $it routine QNN lines left out" else "" } +
                        "):",
                )
                kept.forEach { appendLine(it) }
            }
            if (f.appLog.isNotEmpty()) {
                appendLine()
                appendLine("app log (oldest first):")
                f.appLog.forEach { appendLine(redact(it, prompts)) }
            }
        }
    }

    /**
     * ⭐⭐ The report of a prompt model that failed: the Chat, Enhance, Describe, the character swap ([com.abrah.nightmare.vlm.PromptModelLog],
     * Abraham, 2026-12-31). [facts]: what it ran on; without them [e]'s own trace. [words]: the person's texts; [hidden]: a key, a server's name.
     * ⚠⚠ None of these, nor an address or a folder, is ever in it: a provider's refusal may quote any of them.
     */
    fun ofPromptModel(context: Context, what: String, message: String, facts: String?, e: Throwable?, words: Collection<String> = emptyList(), hidden: Collection<String> = emptyList()): String {
        val text = buildString {
            appendLine(ERROR_HEADER)
            appendLine("time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine()
            appendLine("error: $message")
            appendLine()
            appendLine("app: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${storeName()}")
            appendLine("phone: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("chip: ${runCatching { chipName(DeviceProbe.caps()) }.getOrDefault("unknown")}")
            appendLine("RAM: ${gb(DeviceProbe.totalRamBytes())} total, ${gb(availableRamBytes())} available now")
            appendLine("storage free: ${gb(runCatching { context.filesDir.usableSpace }.getOrDefault(0L))}")
            appendLine()
            appendLine("asked by: $what")
            facts?.let { appendLine(it) }
            if (facts == null && e != null) {
                appendLine()
                appendLine(e.stackTraceToString().take(TRACE_MAX / 2))
            }
        }
        return text.trimEnd().lines().joinToString("\n") { redact(withoutPrivate(it, hidden), words) }
    }

    private const val HIDDEN = "[removed]"
    private val PRIVATE = listOf(
        Regex("""\b\w+://\S+"""), Regex("""\b\d{1,3}(\.\d{1,3}){3}(:\d+)?\b"""), Regex("""\S+@\S+\.\w+"""),
        // A key, whole or shortened as a provider quotes it ("sk-ab***yz").
        Regex("""\b(sk|org|user|proj|key|gsk|xai)[-_][\w*.…-]{4,}"""), Regex("""[\w-]*\*{3,}[\w-]*"""),
    )
    /** ⚠ The file's name stays: which file it was is the evidence. */
    private val FOLDERS = Regex("""/(storage|data|sdcard|mnt)/(\S*/)?""")

    internal fun withoutPrivate(line: String, hidden: Collection<String>): String {
        var out = line
        hidden.filter { it.length >= 3 }.sortedByDescending { it.length }.forEach { out = out.replace(it, HIDDEN) }
        PRIVATE.forEach { out = it.replace(out, HIDDEN) }
        return FOLDERS.replace(out, "")
    }

    /** ⭐ The chip and its NPU, as the report and the Chat's log name them. */
    internal fun chipName(caps: DeviceProbe.Caps): String =
        if (!caps.qualcomm) "${caps.soc.ifBlank { Build.HARDWARE }} · not a Snapdragon, no Hexagon NPU" else "${caps.soc.ifBlank { Build.HARDWARE }} · HTP v${caps.arch}" +
            when {
                caps.measured -> " (measured)"
                // ⭐ [DeviceProbe.learnPackFallback]: the guessed v85 runtime would not load here.
                DeviceProbe.packFallback != null -> " (the v85 runtime would not load; running as v${caps.arch})"
                caps.known -> " (from the chip table)"
                else -> " (unknown chip, the floor)"
            } + " · VTCM ${caps.vtcmMb} MB"

    @androidx.annotation.VisibleForTesting
    internal var availableForTest: Long? = null

    /** `MemAvailable` from `/proc/meminfo`; 0 when unreadable. */
    internal fun availableRamBytes(): Long = availableForTest ?: runCatching {
        File("/proc/meminfo").useLines { lines ->
            lines.first { it.startsWith("MemAvailable:") }.filter { it.isDigit() }.toLong() * 1024L
        }
    }.getOrDefault(0L)

    /**
     * ⭐ Gather and render. [appLog] is the run bar's own log, oldest first;
     * [prompts] every prompt on the canvas, which is what [redact] removes.
     */
    fun build(
        context: Context,
        /** Null: the log of a run that did not fail ([Facts.message]). */
        message: String?,
        appLog: List<String>,
        prompts: Collection<String>,
    ): String {
        val caps = DeviceProbe.caps()
        // ⚠⚠ The model the backend last ran, not the app-wide selection: each node runs its own, and
        // two reports of a Klein and a Qwen failure both named Krea 2, the selection (GitHub #35).
        val run = RunFacts.snapshot()
        // ⭐ …and a song's report names the music model, not the picture model the backend ran before it.
        val other = run.parts.lastOrNull()?.takeIf { run.parts.none { p -> p.backend } }
        val modelId = if (other != null) null else BackendProcess.lastModelId ?: runCatching { SelectedModel.id }.getOrNull()
        val spec = modelId?.let { ModelCatalog.byId(it) }
        val files = spec?.let { s ->
            runCatching {
                s.dir(context).listFiles().orEmpty()
                    .filter { it.isFile }
                    .sortedByDescending { it.length() }
                    .take(16)
                    .map { it.name to it.length() }
            }.getOrNull()
        }.orEmpty()
        val facts = Facts(
            message = message,
            nowMs = System.currentTimeMillis(),
            version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            // ⚠ Not "HTP v68 (from the chip table)" on a chip with no Hexagon at all (GitHub #92).
            chip = if (!caps.qualcomm) chipName(caps) else chipName(caps) +
                // ⭐ The engine's own reading of the NPU, when a DiT launch has printed it ([BackendProcess.engineNpu]).
                BackendProcess.engineNpu.let { e ->
                    if (e.isEmpty()) "" else " · engine says ${listOfNotNull(e["arch"], e["hwinfo"], e["hmx"], e["hmx8"]).joinToString(", ")}"
                } +
                // ⭐ The budget this phone's NPU taught us (GitHub #97), so a report shows why its DiT streams.
                (DeviceProbe.ditMapCapFor(spec?.id ?: modelId)?.let { " · NPU budget learned: $it GiB" } ?: ""),
            ramTotal = DeviceProbe.totalRamBytes(),
            ramAvailable = availableRamBytes(),
            storageFree = runCatching { ModelStorage.root(context).usableSpace }.getOrDefault(0L),
            model = spec?.let { "${it.label} [${it.id}] · ${it.family} · ${it.backendType}" } ?: other?.model ?: modelId,
            modelFiles = files,
            backendRunning = BackendProcess.isRunning,
            backendExit = BackendProcess.lastExit,
            // ⭐ GitHub #104: on the HexAnima route the runners' own logs (private cache) come with it, for the testers.
            backendTail = BackendProcess.tail() + (if (BackendProcess.launchedHexAnima) HexAnima.runnerLogs(context) else emptyList()) + (if (GpuSteps.ready) GpuSteps.logs(context) else emptyList()),
            appLog = appLog,
            failure = last,
            qnnRuntime = if (BackendProcess.tail().none { "QnnDsp <E>" in it }) emptyList() else runCatching {
                BackendProcess.runtimeDir(context).listFiles().orEmpty().filter { it.isFile }
                    .sortedBy { it.name }.map { it.name to it.length() }
            }.getOrDefault(emptyList()),
            store = storeName(),
            run = run,
        )
        return render(facts, prompts)
    }
}
