package com.abrah.nightmare.vlm

import kotlin.math.abs
import kotlin.math.log10

/**
 * ⭐ Which character a typed sentence means ("make her power from chainsaw man"): the study's `match.py` and `chain.resolve`, the same answers.
 * No model here; the model's own guess is one of the inputs ([resolve]). The table is read once ([read]).
 */
class SwapNames private constructor(private val rows: List<Row>, /** Each word said about a character, and whose. */ private val byWord: Map<String, IntArray>) {

    /** One character: [looks] are Danbooru's words for their usual outfit, already covered above and below. */
    class Row(val tag: String, val more: List<String>, val count: Int, val sex: String, val series: String, val looks: List<String>) {
        val name: List<String> = norm(NAME.find(tag)?.groupValues?.get(1) ?: tag).words()
        val fame: Double = log10(count.toDouble())
    }

    /** [how] says which rule decided, for the log. */
    data class Found(val row: Row, val how: String)

    /** The series in brackets behind a name, and how many characters carry it. */
    private val series: Map<String, Int> by lazy {
        rows.mapNotNull { r -> IN_BRACKETS.find(r.tag)?.let { norm(it.groupValues[1]) } }.groupingBy { it }.eachCount()
    }

    /** ⭐ A typed series narrows the search first; else a bare name never becomes a character five times rarer than the best known one of that name. */
    fun resolve(say: String, model: Map<String, String>): Found? {
        val guess = model["in"].orEmpty()
        val (n, s) = split(say, guess)
        if (s.isNotEmpty()) {
            val own = within(n, s, 5)
            val m = if (guess.isNotEmpty()) within(guess, s, 5) else emptyList()
            if (m.isNotEmpty() && (own.isEmpty() || own.take(3).any { it.first === m[0].first } || m[0].second >= own[0].second + .2)) {
                return Found(m[0].first, "model, in the typed series")
            }
            if (own.isNotEmpty()) return Found(own[0].first, "typed words, in the typed series")
        }
        val s2 = SHORT[s.lowercase()] ?: s
        val best = if (guess.isNotEmpty()) find(guess, model["from"].orEmpty()).firstOrNull() else null
        // ⭐ A name typed in Japanese, Korean, Chinese or Cyrillic: the table has Latin ones only, and the model writes those.
        // ⚠ Not when a Latin name stands there too: the person typed that one.
        if (best != null && otherLetters(say) && !SwapLook.named(n to "")) return Found(best, "model, the name is in other letters")
        // ⚠ The best row of the table is still nobody the person meant when they typed someone it does not have.
        val own = find(n, s).firstOrNull()?.takeIf { meant(n, it, model) }
        val m = best?.takeIf { meant(n, it, model) }
        if (m != null && own != null && m !== own && m.count * 5 < own.count && like(n, own.tag) >= like(n, m.tag) - .01) {
            return Found(own, "typed words, the well-known one")
        }
        if (m != null && (like(n, guess) >= .6 || (s.isNotEmpty() && like(s2, model["from"].orEmpty()) >= .75))) return Found(m, "model")
        return own?.let { Found(it, "typed words") }
    }

    /**
     * ⭐ Whether the typed [n] can mean [row], with no series to narrow the search: "john wick" was john_rottweil, one word being enough. Every
     * word fits it, or its whole name was typed ("levi ackermann", whom the table calls levi). ⚠ A single word must BE a name of theirs, near
     * enough for a slip of the finger: "older" was last_order. One that is only said about them ("smile", "loid") counts when the [model]
     * names the same one with more than that word.
     */
    private fun meant(n: String, row: Row, model: Map<String, String>): Boolean {
        fun words(x: String) = norm(x).words().let { w -> w.filter { it !in STOP }.ifEmpty { w } }
        // "jinwoo" is jin-woo.
        val names = row.name + row.name.zipWithNext { a, b -> a + b }
        fun all(q: List<String>) = q.all { w -> (names + row.more).any { ratio(w, it) >= 75 } }
        val q = words(n)
        if (row.name.isNotEmpty() && row.name.all { it in q }) return true
        if (q.size != 1) return all(q)
        fun near(z: String) = ratio(q[0], z) >= 85 && abs(q[0].length - z.length) < 2
        if (names.any(::near)) return true
        val guess = words(model["in"].orEmpty())
        return row.more.any(::near) && (guess.size > 1 && all(guess) || like(model["from"].orEmpty(), row.series) >= .75)
    }

    /** The series whose own names hold a word that [AFTER] looks for ("to love ru"), in letters alone. */
    private val awkward: Set<String> by lazy { rows.map { it.series }.distinct().filter { MARK.containsMatchIn(it.replace('_', ' ') + " ") }.map(::letters).toSet() }

    /** Every word [row] stands in the table with, those the prompt leaves out too. */
    internal fun whole(row: Row): String {
        val at = rows.indexOf(row)
        return (listOf(row.tag, row.sex, row.series) + row.more + row.looks + byWord.filterValues { at in it }.keys.sorted()).joinToString(" ")
    }

    /** ⭐ The table's own lines again ([parse]), from what the app holds in memory: what a check of the content reads. */
    internal fun lines(): List<String> {
        val about = List(rows.size) { ArrayList<String>() }
        for (w in byWord.keys.sorted()) byWord.getValue(w).forEach { about[it] += w }
        return rows.mapIndexed { i, r ->
            listOf(r.tag, r.more.joinToString(" "), about[i].joinToString(" "), r.count, r.sex, r.series, r.looks.joinToString(",")).joinToString("\t")
        }
    }

    /**
     * ⭐ Whether [say], typed beside a second picture, clearly names somebody: what a request asks for ("make her rem"), or a bare full name,
     * that the table has. ⚠ Else the box holds an ordinary prompt, and "a girl in a park" must not bring in a Park.
     */
    internal fun clearly(say: String): Boolean {
        val (n, s) = split(say)
        if (!SwapLook.named(n to s) || AN.containsMatchIn(n)) return false
        if (otherLetters(say)) return false
        val asks = ASKS.containsMatchIn(say.trim().lowercase())
        if (s.isNotEmpty() && within(n, s, 1).isNotEmpty() && (asks || SwapLook.named(n to ""))) return true
        val q = norm(n).words().filter { it !in STOP }
        if (q.isEmpty()) return false
        if (!asks) return s.isEmpty() && rows.any { it.count >= 1000 && it.name.toSet() == q.toSet() }
        return SwapLook.named(n to "") && q.any { w -> rows.any { r -> r.name.any { it == w || (w.length > 3 && ratio(w, it) >= 88) } } }
    }

    /** What stands where a name would: behind the last with, into, to; or behind him, her. With the model's [guess], the place that looks like it. */
    private fun phrase(x: String, guess: String): String {
        fun cut(t: String) = TAIL.replace(t, "").trim()
        val last = cut((AFTER.find(x) ?: AFTER_PERSON.find(x))?.groupValues?.get(1) ?: x)
        if (guess.isEmpty() || like(last, guess) >= .6) return last
        // ⚠ "replace her with rem for a beach scene": the last such word is not always the one.
        val at = MARK.findAll(x).toList()
        val places = at.mapIndexed { i, m -> x.substring(m.range.last + 1, at.getOrNull(i + 1)?.range?.first ?: x.length) }.reversed() +
            listOfNotNull(at.firstOrNull()?.let { AFTER_PERSON.find(x.substring(0, it.range.first).trim()) }?.groupValues?.get(1))
        return places.map(::cut).firstOrNull { like(it, guess) >= .6 } ?: last
    }

    /** Who comes in, straight from the sentence, and the series when one was typed. [guess]: the model's name for them. */
    internal fun split(sentence: String, guess: String = ""): Pair<String, String> {
        val x = sentence.lowercase().substringBefore(',').trim()
        val said = TAIL.replace(x, "").trim().words()
        for (k in 1 until said.size) {
            val end = said.drop(k)
            if (!MARK.containsMatchIn(end.joinToString(" ") + " ") || letters(end.joinToString(" ")) !in awkward) continue
            val head = said.take(k).dropLastWhile { it in setOf("from", "of", "in") }.joinToString(" ")
            if (head.isNotEmpty()) return phrase(head, guess) to end.joinToString(" ")
        }
        // ⭐ "iruma from welcome to demon school", a series the table spells otherwise: such a word BEHIND "from" is the title's, if a name stands before it.
        val from = x.indexOf(" from ")
        if (from > 0 && MARK.containsMatchIn(x.substring(from + 6))) {
            val head = x.substring(0, from).trim()
            val placed = AFTER.containsMatchIn(head) || AFTER_PERSON.containsMatchIn(head) || !ASKS.containsMatchIn(head)
            val name = phrase(head, guess)
            if (placed && SwapLook.named(name to "") && (guess.isEmpty() || like(name, guess) >= .6)) return name to TAIL.replace(x.substring(from + 6), "").trim()
        }
        val y = phrase(x, guess)
        FROM.find(y)?.let { return it.groupValues[1] to it.groupValues[2] }
        val w = y.words()
        if (w.size > 1 && w.last() in SHORT) return w.dropLast(1).joinToString(" ") to w.last()
        for (k in 1 until w.size) {
            val end = w.drop(k).joinToString(" ")
            val z = norm(end)
            val known = norm(SHORT[end].orEmpty()).isNotEmpty() || (z.length > 4 && series.any { (q, c) ->
                c >= 2 && ((most(z, q) >= 88 && ratio(z, q) >= 88) || (z.length > 5 && q.words().firstOrNull() == z))
            })
            if (known) return w.take(k).joinToString(" ") to end
        }
        return y to ""
    }

    /** Best three over the whole table; [from] a series, which only adds to the score here. */
    internal fun find(name: String, from: String = "", most: Int = 3): List<Row> {
        val q = norm(name).words().let { w -> w.filter { it !in STOP }.ifEmpty { w } }
        if (q.isEmpty()) return emptyList()
        var long = norm(from)
        // ⚠ Each long form is added to what the next short form is looked for in, as in the study.
        for ((k, v) in SHORT) if (Regex("\\b${Regex.escape(k)}\\b").containsMatchIn(long)) long += " " + norm(v)
        val s = long.words().toSet() - STOP
        val near = s.map { w ->
            java.util.BitSet().also { on -> byWord.forEach { (z, at) -> if (abs(z.length - w.length) < 3 && sim(w, z) > .8) at.forEach(on::set) } }
        }
        val seen = q.map { HashMap<String, Double>() }
        fun of(i: Int, x: String) = seen[i].getOrPut(x) { sim(q[i], x) }
        val out = ArrayList<Pair<Row, Double>>()
        for ((n, r) in rows.withIndex()) {
            val g = q.indices.map { i -> maxOf(r.name.maxOfOrNull { of(i, it) } ?: 0.0, r.more.maxOfOrNull { .9 * of(i, it) } ?: 0.0) }
            if (g.max() < .7) continue
            var c = g.sum() / g.size
            if (r.name.isNotEmpty()) c += .15 * r.name.sumOf { x -> q.indices.maxOf { of(it, x) } } / r.name.size
            if (s.isNotEmpty()) c += .5 * near.count { it[n] } / s.size
            out += r to c + .12 * r.fame
        }
        return out.best(most).map { it.first }
    }

    /** The characters of the typed series only, so a looser name is enough; each with how well the name fits. */
    internal fun within(name: String, from: String, most: Int): List<Pair<Row, Double>> {
        val raw = NOT_WORD.replace(name.lowercase(), " ")
        val typed = mutableListOf(norm(raw).words().filter { it !in STOP })
        if (DIGITS.containsMatchIn(raw)) {
            typed += norm(DIGITS.replace(raw) { m -> m.value.map { NUMBERS[it - '0'] }.joinToString(" ") }).words().filter { it !in STOP }
        }
        val own = norm(from).words().toSet() + norm(SHORT[from.lowercase()].orEmpty()).words()
        val asked = typed.map { q -> q.filter { it !in own }.ifEmpty { q } }.filter { it.isNotEmpty() }
        val out = ArrayList<Pair<Row, Double>>()
        val fit = HashMap<Row, Double>()
        for (r in members(from)) {
            val b = asked.maxOfOrNull { q ->
                val g = q.sumOf { w -> maxOf(r.name.maxOfOrNull { ratio(w, it) / 100 } ?: 0.0, r.more.maxOfOrNull { .95 * ratio(w, it) / 100 } ?: 0.0) } / q.size
                if (r.name.isEmpty()) g else g + .1 * r.name.sumOf { x -> q.maxOf { ratio(x, it) / 100 } } / r.name.size
            } ?: 0.0
            if (b >= .6) { out += r to b + .06 * r.fame; fit[r] = b }
        }
        return out.best(most).map { it.first to fit.getValue(it.first) }
    }

    /** At least 60 % of the series' own words stand in the character's tag, tags or description. */
    private fun members(from: String): List<Row> {
        val n = norm(from)
        val keep = java.util.TreeSet<Int>()
        for (a in listOf(n) + SHORT.filter { Regex("\\b${Regex.escape(it.key)}\\b").containsMatchIn(n) }.map { norm(it.value) }) {
            val q = a.words().filter { it !in STOP }
            val hits = HashMap<Int, Int>()
            for (w in q) {
                val at = HashSet<Int>()
                byWord.forEach { (z, on) -> if (w == z || (w.length > 4 && z.length > 4 && most(w, z) >= 84 && ratio(w, z) >= 84)) on.forEach(at::add) }
                at.forEach { hits.merge(it, 1, Int::plus) }
            }
            hits.forEach { (i, c) -> if (c.toDouble() / q.size >= .6) keep += i }
        }
        return keep.map { rows[it] }
    }

    /** ⚠ [load] refused the file: the swap ends with one sentence, whatever was wrong in it. */
    class Unreadable(why: Exception) : java.io.IOException("the list of characters could not be read", why)

    companion object {
        private val NAME = Regex("^(.+?)(?:_\\((.+)\\))?$")
        private val IN_BRACKETS = Regex("_\\((.+)\\)$")
        // ⚠ Made once: [norm] runs over every character when the table is read.
        private val ZEROS = Regex("\\b0+(\\d)")
        private val LONG_O = Regex("ou|oo")
        private val SERIES_END = Regex("_\\(series\\)$")
        private val NOT_WORD = Regex("[^a-z0-9 ]")
        private val DIGITS = Regex("\\b\\d+\\b")
        private val AFTER = Regex(".*\\b(?:with|into|for|to be|to|want)\\s+(.+)$")
        private val AFTER_PERSON = Regex("\\b(?:him|her|them|(?:the|this|that) \\w+)\\s+(?:be |look like )?(.+)$")
        private val MARK = Regex("\\b(?:with|into|for|to be|to|want)\\s+")
        private val AN = Regex("^an? ")
        private val ASKS = Regex("^(?:(?:please|pls|can|could|you|i|now|just|let's|lets)\\s+)*(?:replace|swap|switch|change|exchange|turn|transform|make|put|add|want|use)\\b")
        private val OTHER_LETTERS = Regex("[\\p{L}&&[^\\u0000-\\u024F]]")
        private val TAIL = Regex("\\b(pls|please|here|instead.*|now)\\b.*$")
        private val FROM = Regex("^(.+?)\\s+(?:from|of|in)\\s+(.+)$")
        private val NUMBERS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        private val STOP = setOf("the", "a", "an", "of", "in", "and", "to", "no", "from", "anime", "game", "character", "girl", "guy", "man", "woman", "boy", "elf", "is", "with", "as", "her", "his", "their", "known", "widely", "female", "male")
        private val SHORT = linkedMapOf(
            "opm" to "one punch man",
            "hxh" to "hunter x hunter",
            "sao" to "sword art online",
            "snk" to "shingeki no kyojin",
            "bnha" to "boku no hero academia",
            "dbz" to "dragon ball",
            "lol" to "league of legends",
            "dmc" to "devil may cry",
            "nge" to "neon genesis evangelion",
            "gi" to "genshin impact",
            "fmab" to "fullmetal alchemist",
            "franxx" to "darling in the franxx",
            "one punch man" to "one punch man",
            "jojo" to "jojo no kimyou na bouken",
            "jjba" to "jojo no kimyou na bouken",
            "re zero" to "re zero",
            "rezero" to "re zero",
            "konosuba" to "kono subarashii sekai ni shukufuku wo",
            "frieren" to "sousou no frieren",
            "black butler" to "kuroshitsuji",
            "fairy tale" to "fairy tail",
            "zzz" to "zenless zone zero",
            "wuwa" to "wuthering waves",
            "tokyo ghoul" to "tokyo ghoul",
            "ff14" to "final fantasy xiv",
            "ff10" to "final fantasy x",
            "final fantasy 7" to "final fantasy vii",
            "re" to "resident evil",
            "aot" to "attack on titan shingeki no kyojin",
            "jjk" to "jujutsu kaisen",
            "ff7" to "final fantasy vii",
            "hsr" to "honkai star rail",
            "mha" to "my hero academia boku no hero academia",
            "csm" to "chainsaw man",
            "fma" to "fullmetal alchemist",
            "kny" to "kimetsu no yaiba",
            "demon slayer" to "kimetsu no yaiba",
            "attack on titan" to "shingeki no kyojin",
            "my hero academia" to "boku no hero academia",
            "evangelion" to "neon genesis evangelion",
        )

        /**
         * ⭐ The packed table (`tools/pack_swap_table.py`, which says how it is laid out): the words about the characters lie there as [byWord]
         * holds them, each with whose it is. ⚠ Everything in it is read and nothing is left over, or it throws: half a table finds the wrong ones.
         */
        fun read(file: ByteArray): SwapNames {
            val at = java.nio.ByteBuffer.wrap(file)
            require(at.int == 0x4E4D5357) { "not the characters' table" }
            val n = at.int
            fun lines() = String(file, at.position() + 4, at.int, Charsets.US_ASCII).also { at.position(at.position() + it.length) }.split('\n')
            fun number(): Int {
                var v = 0
                var s = 0
                while (true) {
                    val b = at.get().toInt()
                    v = v or ((b and 127) shl s)
                    if (b >= 0) return v
                    s += 7
                }
            }
            val short = lines()
            require(short.size == 5 * n) { "${short.size} fields for $n characters" }
            val looks = lines()
            val many = IntArray(n) { at.get().toInt() and 255 }
            val all = many.sum()
            var look = at.position()
            at.position(look + 2 * all)
            val rows = List(n) { i ->
                val own = List(many[i]) { looks[(file[look].toInt() and 255) or ((file[look++ + all].toInt() and 255) shl 8)] }
                Row(short[i], short[n + i].words(), short[2 * n + i].toInt(), short[3 * n + i], short[4 * n + i], own)
            }
            val words = lines()
            val counts = IntArray(words.size) { number() }
            val byWord = HashMap<String, IntArray>(words.size * 2)
            val size = (n + 7) / 8
            for ((k, w) in words.withIndex()) if (counts[k] * 8L > n) {
                val on = java.util.BitSet.valueOf(java.nio.ByteBuffer.wrap(file, at.position(), size)).stream().toArray()
                require(on.size == counts[k]) { "$w: ${on.size} characters, not ${counts[k]}" }
                byWord[w] = on
                at.position(at.position() + size)
            }
            for ((k, w) in words.withIndex()) if (counts[k] * 8L <= n) {
                var i = -1
                byWord[w] = IntArray(counts[k]) { i += number() + 1; i }
            }
            require(!at.hasRemaining()) { "${at.remaining()} bytes behind the characters' table" }
            return SwapNames(rows, byWord)
        }

        /** The table as text, for tests. One line per character, tab-separated: tag, more name words, words about them, picture count, sex, series, looks. */
        fun parse(lines: Sequence<String>): SwapNames {
            val rows = ArrayList<Row>()
            val said = HashMap<String, MutableList<Int>>()
            for (l in lines) {
                if (l.isEmpty()) continue
                val f = l.split('\t')
                require(f.size == 7) { "a character needs 7 fields, not ${f.size}: ${l.take(60)}" }
                f[2].words().toSet().forEach { said.getOrPut(it) { ArrayList() }.add(rows.size) }
                rows += Row(f[0], f[1].words(), f[3].toInt(), f[4], f[5], f[6].split(',').filter { it.isNotEmpty() })
            }
            return SwapNames(rows, said.mapValues { it.value.toIntArray() })
        }

        /** ⭐ Made by the study from Danbooru's tags (the user's choice, 2026-12-30). ⚠ Words only, no picture; nothing is fetched by the phone. */
        // ⚠ Gzipped, and not named so: the build unpacks an asset that ends in ".gz" and drops the ending.
        // ⚠ Packed: its text is `src/test/resources/charswap/table.tsvz`, and SwapTableTest holds the two to the same words.
        const val ASSET = "charswap/table.nmsw"

        /** ⚠ Without the table in the build the step is not offered. */
        fun here(ctx: android.content.Context): Boolean = runCatching { ctx.assets.open(ASSET).close() }.isSuccess

        /** ⚠ Read for one use and let go, again for the next: the models need the memory ([SwapPrompt.write]). */
        fun load(ctx: android.content.Context): SwapNames = try {
            java.util.zip.GZIPInputStream(stub?.inputStream() ?: ctx.assets.open(ASSET), 1 shl 16).use { read(it.readBytes()) }
        } catch (e: Exception) {
            throw Unreadable(e)
        }

        /** Tests only: the file in place of the build's own. */
        internal var stub: ByteArray? = null

        private fun String.words() = split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }

        private fun List<Pair<Row, Double>>.best(n: Int) = sortedWith(compareByDescending<Pair<Row, Double>> { it.second }.thenByDescending { it.first.tag }).take(n)

        /** Lower case, no marks, "007" as "7", and Japanese long vowels written one way (Satou, Satoo, Sato). */
        internal fun norm(s: String): String = NOT_WORD.replace(s.lowercase().replace('_', ' '), " ")
            .replace(ZEROS, "$1").words()
            .joinToString(" ") { it.replace("uu", "u").replace(LONG_O, "o") }

        /** Whether [s] has letters the table is not written in. */
        internal fun otherLetters(s: String) = OTHER_LETTERS.containsMatchIn(s)

        private fun letters(s: String) = norm(s.replace(SERIES_END, "")).replace(" ", "")

        /** rapidfuzz's `fuzz.ratio`: twice the longest common subsequence over both lengths, in percent. */
        internal fun ratio(a: String, b: String): Double {
            if (a == b) return 100.0
            if (a.isEmpty() || b.isEmpty()) return 0.0
            val row = IntArray(b.length + 1)
            for (c in a) {
                var diag = 0
                for (j in 1..b.length) {
                    val up = row[j]
                    row[j] = if (c == b[j - 1]) diag + 1 else maxOf(up, row[j - 1])
                    diag = up
                }
            }
            return 200.0 * row[b.length] / (a.length + b.length)
        }

        /** The most [ratio] can be for two words of these lengths. ⭐ Asked first where the whole table is compared: most of its words are too long or too short. */
        private fun most(a: String, b: String): Double = 200.0 * minOf(a.length, b.length) / (a.length + b.length)

        private fun sim(q: String, w: String): Double {
            if (q == w) return 1.0
            if (minOf(q.length, w.length) < 4 || most(q, w) < 75) return 0.0
            return (ratio(q, w) / 100).let { if (it >= .75) it * .88 else 0.0 }
        }

        internal fun like(a: String, b: String): Double {
            val y = norm(b).words().filter { it !in STOP }
            return norm(a).words().filter { it !in STOP }.maxOfOrNull { x -> y.maxOfOrNull { ratio(x, it) / 100 } ?: 0.0 } ?: 0.0
        }
    }
}
