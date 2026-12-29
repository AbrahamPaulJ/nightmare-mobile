package com.abrah.nightmare.vlm

import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐ The prompt of a character swap in Inpaint: the person in the mask goes, the typed sentence says who comes in. Three short questions to the
 * model, then fixed rules: the study's `chain4.py`, the same strings. ⚠ The model may misread somebody who stays, so the prompt stays editable.
 */
object SwapPrompt {
    /** Somebody the model saw; [box] is left, top, right, bottom in thousandths of the picture. */
    internal class Person(val box: DoubleArray, val sex: String, val hair: String, val eyes: String, val clothes: String)

    /**
     * [prompt], who was taken ("" when a second picture alone says who) and who [goes] (null when the model saw one person at most), for the
     * window's lines. [fromPicture]: the look is the second picture's; null when none was attached.
     */
    data class Result(val prompt: String, val character: String, val series: String, val goes: String?, val how: String, val fromPicture: Boolean? = null)

    /** ⚠ The list of people came back broken: taking it for "one person" wrote "solo" over a picture of two. */
    class Unreadable : java.io.IOException("the list of people could not be read")

    /** No name was typed, and the second picture shows nobody clearly enough. */
    class NoLook : java.io.IOException("no look")

    const val PEOPLE = "Find every person in this picture. Answer with JSON only, a list with one entry for each person: [{\"bbox_2d\": [x1, y1, x2, y2], \"sex\": \"man or woman\", \"hair\": \"colour and length\", \"eyes\": \"colour\", \"clothes\": \"the three or four most visible pieces with their colours\"}]. The box goes around the whole person as far as visible, in 0 to 1000 coordinates of the picture, left, top, right, bottom."
    const val NAME = "A user wants to put a character into a picture and types: \"{who}\". Which character comes in? Answer in two lines, each starting with its word:\nin: the full name of the character the user means\nfrom: the anime or game that character is from"
    const val SCENE = "List Danbooru tags for this picture, separated by commas: first the pose, what the hands do, the expression and how much of the body is in the frame, then the place, the objects, the time of day, the light, the camera angle and the art style. Leave out hair, eyes and clothes. Lower case, spaces instead of underscores, at most 20 tags, each thing once, nothing but the tags, on one line in this form: first tag, second tag, third tag"
    const val SCENE_PLAIN = "List Danbooru tags for this picture, separated by commas: first the pose, what the hands do, the expression and how much of the body is in the frame, then the objects the person holds or uses, the camera angle and the art style. The background is plain and empty: name no place and no time of day. Leave out hair, eyes and clothes. Lower case, spaces instead of underscores, at most 20 tags, each thing once, nothing but the tags, on one line in this form: first tag, second tag, third tag"

    /** The answers of the three questions into the prompt; null when no character was found. [mask]: the mask's box, in thousandths. */
    internal fun join(names: SwapNames, say: String, name: String, people: String, scene: String, plain: String?, mask: DoubleArray, look: SwapLook.Look? = null): Result? =
        taken(names, say, name, look)?.let { join(it, people, scene, plain, mask) }

    /** Who comes in: [row] null when the second picture alone says it. */
    private class Taken(val row: SwapNames.Row?, val how: String, val look: SwapLook.Look?) {
        // ⚠ A typed name's sex is the table's: the model took Kazuha for a girl.
        val sex = row?.sex ?: look!!.sex
        val looks = look?.looks ?: row!!.looks
    }

    /** ⭐ [look] takes the place of the table's looks whole, never mixed; a typed name keeps its tag and series. */
    private fun taken(names: SwapNames, say: String, name: String, look: SwapLook.Look?): Taken? {
        if (look == null) return names.resolve(say, lines(name))?.let { Taken(it.row, it.how, null) }
        val s = SwapLook.cut(say)
        val guess = lines(name)
        // ⚠ The look is the picture's, so a name adds only its tag: not one the model did not read in the sentence too.
        val found = if (names.clearly(s)) names.resolve(s, guess)?.takeIf { SwapNames.like(guess["in"].orEmpty(), s) >= .6 } else null
        return Taken(found?.row, found?.how ?: "the second picture", look)
    }

    private fun join(c: Taken, people: String, scene: String, plain: String?, mask: DoubleArray): Result {
        val tag = c.row?.tag?.plainWords().orEmpty()
        val series = c.row?.series?.plainWords().orEmpty()
        val place = tidy(scene(scene, plain))
        val all = people(people)
        val who = tag.ifEmpty { if (all.size < 2) "" else if (c.sex == GIRL) "a girl" else "a boy" }
        val new = listOf(who, series).filter { it.isNotEmpty() } + c.looks.map { it.plainWords() }
        fun result(parts: List<String>, goes: String? = null) = Result(parts.joinToString(", "), tag, series, goes, c.how)
        if (all.size < 2) return result(listOf(c.sex, "solo") + new + place)
        val goes = all.maxBy { Math.rint(iou(it.box, mask) * 100) }
        val stay = all.filter { it !== goes }
        val each = (stay.map { p ->
            mid(p.box) to described(p)
        } + (mid(mask) to new)).sortedBy { it.first }
        val sexes = stay.map { it.sex } + c.sex
        val count = listOf(GIRL, BOY).mapNotNull { s -> sexes.count { it == s }.takeIf { it > 0 }?.let { "$it${s.drop(1)}${if (it > 1) "s" else ""}" } }
        return result(count + place + each.flatMapIndexed { i, (_, words) ->
            val side = if (i == 0) "on the left" else if (i == each.lastIndex) "on the right" else "in the middle"
            listOf("$side ${words[0]}") + words.drop(1)
        }, goes = described(goes).joinToString(", "))
    }

    private fun described(p: Person) =
        listOf(if (p.sex == GIRL) "a girl" else "a boy") + listOf(look(p.hair, "hair"), look(p.eyes, "eyes"), p.clothes).filter { it.isNotEmpty() }

    /**
     * ⭐⭐ The whole step. ⚠⚠ [com.abrah.nightmare.MinorSafety] sees what the chain sees, BEFORE the chain tidies it: the sentence, every answer as the
     * model wrote it and the character's whole row, as ONE text, since the two halves may come from different answers; then the prompt. (The tidying
     * turned "little girl" into "a girl", and the check on the prompt alone passed.) Null: no character found, known before the picture is read.
     * [photo] what the sampler paints on; [mask] whose box goes, in thousandths. [names] reads the table; it is held for no question.
     * [second]: a picture of who comes in, for the one question about the look ([SwapLook]) and nothing else. Read badly, the table's look
     * stands in when a name was typed, else [NoLook].
     */
    fun write(
        names: () -> SwapNames, say: String, photo: android.graphics.Bitmap, mask: DoubleArray, second: android.graphics.Bitmap? = null,
        run: (VisionPrompts.Ask, android.graphics.Bitmap?) -> String,
    ): Result? {
        val seen = StringBuilder()
        fun screen(text: String) { seen.append(text).append('\n'); com.abrah.nightmare.MinorSafety.require(seen.toString()) }
        screen(say)
        // ⚠ [form]: without the form's own word "sex", which would refuse every child in a picture, dressed or not. What stands behind it is read.
        fun ask(q: String, most: Int, of: android.graphics.Bitmap?, form: Boolean = false) =
            run(VisionPrompts.Ask(VisionPrompts.SYSTEM, q, most), of).also { screen(if (form) it.replace(SEX_KEY, "") else it) }
        // ⚠ Only with a second picture: the words about it are no part of the name.
        val who = if (second == null) say.trim() else SwapLook.cut(say)
        val clear = second == null || names().clearly(who)
        val shown = second?.let { ask(SwapLook.QUESTION, SwapLook.MOST, it, form = true) }
        var look = shown?.let { SwapLook.look(it) }
        // ⚠ A name in other letters is only the model's to read: tried when the picture says nothing, or "write the name" came to one who had.
        val named = clear || look == null && SwapNames.otherLetters(who)
        if (look == null && !named) throw NoLook()
        val name = if (named) ask(NAME.replace("{who}", who), 60, null) else ""
        val taken = if (!named) Taken(null, "the second picture", look) else names().let { n ->
            taken(n, if (look == null) who else say, name, look)?.also { t -> t.row?.let { screen(n.whole(it)) } }
        } ?: return null
        // ⚠ The check's own child words, asked of the check itself. Not finding one says nothing about the age ([SwapLook]'s BARE holds for all).
        if (look != null && com.abrah.nightmare.MinorSafety.refuses("$seen nude")) look = SwapLook.look(shown!!, dressed = true) ?: throw NoLook()
        val people = ask(PEOPLE, 420, photo, form = true)
        if (broken(people)) throw Unreadable()
        val plain = plainOf(photo, people(people).map { it.box })
        val scene = ask(if (plain == null) SCENE else SCENE_PLAIN, 200, photo)
        return join(Taken(taken.row, taken.how, look), people, scene, plain, mask).copy(fromPicture = second?.let { look != null }).also { screen(it.prompt) }
    }

    private fun plainOf(photo: android.graphics.Bitmap, people: List<DoubleArray>): String? {
        var b = photo
        // Halved step by step, so that no line is skipped on the way down.
        while (maxOf(b.width, b.height) > 512) {
            val by = maxOf(.5, 512.0 / maxOf(b.width, b.height))
            b = android.graphics.Bitmap.createScaledBitmap(b, maxOf(1, Math.round(b.width * by).toInt()), maxOf(1, Math.round(b.height * by).toInt()), true)
        }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return plain(px, b.width, b.height, people)
    }

    /** The painted part of a mask picture (white paints), in thousandths; null when nothing is. */
    fun boxOf(mask: android.graphics.Bitmap): DoubleArray? {
        val w = mask.width; val h = mask.height
        val px = IntArray(w * h).also { mask.getPixels(it, 0, w, 0, 0, w, h) }
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (px[y * w + x] and 255 > 127) { x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
        return if (x1 < 0) null else doubleArrayOf(x0 * 1000.0 / w, y0 * 1000.0 / h, (x1 + 1) * 1000.0 / w, (y1 + 1) * 1000.0 / h)
    }

    /** "in: ..." and "from: ..." of the name answer. */
    internal fun lines(answer: String): Map<String, String> {
        val r = HashMap<String, String>()
        answer.replace("**", "").lines().forEach { l ->
            LINE.find(l)?.let { m -> val k = m.groupValues[1].lowercase(); if (r[k].isNullOrEmpty()) r[k] = m.groupValues[2].trim() }
        }
        return r
    }

    private fun entry(text: String): Pair<JSONObject, DoubleArray>? {
        val d = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val b = d.optJSONArray("bbox_2d")?.takeIf { it.length() == 4 }?.let { a -> DoubleArray(4) { a.optDouble(it) } } ?: return null
        return (d to b).takeIf { b[2] > b[0] && b[3] > b[1] }
    }

    /** How many people there are is not known: fewer than two can be read, and somebody was listed who cannot, or there is no list at all. */
    internal fun broken(answer: String): Boolean = when (people(answer).size) {
        0 -> !NOBODY.containsMatchIn(answer)
        1 -> BOX.findAll(answer).count() > ENTRY.findAll(answer).count { entry(it.value) != null }
        else -> false
    }

    /** Everybody the model listed, each once; an entry cut off at the end of the answer is left out. */
    internal fun people(answer: String): List<Person> {
        val out = ArrayList<Person>()
        for (m in ENTRY.findAll(answer)) {
            val (d, b) = entry(m.value) ?: continue
            fun v(k: String) = when (val x = d.opt(k)) {
                null, JSONObject.NULL -> ""
                is JSONArray -> (0 until x.length()).joinToString(", ") { x.get(it).toString() }
                else -> x.toString()
            }.lowercase().trim(' ', '.')
            val p = Person(b, if (WOMAN.containsMatchIn(v("sex"))) GIRL else BOY, v("hair"), v("eyes"), v("clothes"))
            if (out.none { iou(b, it.box) > .85 }) out += p
        }
        return out
    }

    /** The scene's tags without a word about hair, eyes, clothes or people; [plain] the colour of an empty background. */
    internal fun scene(answer: String, plain: String?): List<String> {
        var r: List<String> = answer.split(',', '\n').map { it.trim(' ', '.', '\r').replace('_', ' ').lowercase() }
            .filter { it.isNotEmpty() && !it.startsWith("no ") && !PERSONAL.containsMatchIn(it) && it.length <= 60 }.distinct()
        if (plain != null) r = r.filter { !PLACED.containsMatchIn(it) }.take(18) + listOf("simple background", "$plain background")
        return r.take(20)
    }

    /** Only deletions: people counts, empty phrases, and indoor or outdoor when another word already names the place. */
    internal fun tidy(tags: List<String>): List<String> {
        val l = tags.filter { !EMPTY.matches(it) }
        return if (l.any { PLACE.containsMatchIn(it) }) l.filter { !DOORS.matches(it) } else l
    }

    /**
     * ⭐ The colour of a background that shows no place, else null: one colour holds 70 % of the picture's upper edge and 75 % of all outside the
     * [people]. [px] ARGB, the longer side at most 512.
     */
    fun plain(px: IntArray, w: Int, h: Int, people: List<DoubleArray>): String? {
        val k = maxOf(4, (.04 * minOf(h, w)).toInt())
        val edge = ArrayList<Int>()
        for (y in 0 until minOf(k, h)) for (x in 0 until w) edge += px[y * w + x]
        for (y in k until h / 2) { for (x in 0 until minOf(k, w)) edge += px[y * w + x]; for (x in maxOf(0, w - k) until w) edge += px[y * w + x] }
        if (edge.isEmpty()) return null
        fun bin(p: Int) = (p shr 20 and 15 shl 8) or (p shr 12 and 15 shl 4) or (p shr 4 and 15)
        val bins = IntArray(4096); edge.forEach { bins[bin(it)]++ }
        val most = bins.indices.maxBy { bins[it] }
        val same = edge.filter { bin(it) == most }
        val m = DoubleArray(3) { c -> same.map { it shr (16 - 8 * c) and 255 }.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2.0 } }
        fun off(p: Int) = maxOf(kotlin.math.abs((p shr 16 and 255) - m[0]), kotlin.math.abs((p shr 8 and 255) - m[1]), kotlin.math.abs((p and 255) - m[2]))
        val s = edge.count { off(it) <= 20 }.toDouble() / edge.size
        val open = BooleanArray(w * h) { true }
        for (b in people) {
            val x1 = (b[2] * w / 1000).toInt().coerceIn(0, w); val y1 = (b[3] * h / 1000).toInt().coerceIn(0, h)
            for (y in (b[1] * h / 1000).toInt().coerceIn(0, h) until y1) for (x in (b[0] * w / 1000).toInt().coerceIn(0, w) until x1) open[y * w + x] = false
        }
        val n = open.count { it }
        val v = if (n > .04 * h * w) open.indices.count { open[it] && off(px[it]) <= 24 }.toDouble() / n else s
        return if (s >= .7 && v >= .75) colour(m[0] / 255, m[1] / 255, m[2] / 255) else null
    }

    private fun colour(r: Double, g: Double, b: Double): String {
        val v = maxOf(r, g, b); val d = v - minOf(r, g, b)
        val s = if (v == 0.0) 0.0 else d / v
        val h = if (d == 0.0) 0.0 else ((when (v) { r -> (g - b) / d; g -> 2 + (b - r) / d; else -> 4 + (r - g) / d }) / 6).mod(1.0)
        return when {
            v < .16 -> "black"
            s < .1 && v > .9 -> "white"
            s < .12 -> "grey"
            h < .12 && v < .6 -> "brown"
            h < .17 && s < .35 -> "beige"
            else -> HUES.first { h <= it.first }.second
        }
    }

    private const val GIRL = "1girl"
    private const val BOY = "1boy"
    private val HUES = listOf(.04 to "red", .11 to "orange", .19 to "yellow", .45 to "green", .53 to "aqua", .71 to "blue", .8 to "purple", .96 to "pink", 1.01 to "red")

    private fun String.plainWords() = replace('_', ' ')
    private fun mid(b: DoubleArray) = (b[0] + b[2]) / 2

    private fun iou(a: DoubleArray, b: DoubleArray): Double {
        val x = maxOf(0.0, minOf(a[2], b[2]) - maxOf(a[0], b[0])) * maxOf(0.0, minOf(a[3], b[3]) - maxOf(a[1], b[1]))
        fun area(r: DoubleArray) = (r[2] - r[0]) * (r[3] - r[1])
        return x / maxOf(1.0, area(a) + area(b) - x)
    }

    /** "brown, short" as "short brown hair"; nothing for what the model could not see. */
    private fun look(v: String, kind: String): String {
        val t = LENGTH_LAST.find(v)?.let { it.groupValues[2] + " " + it.groupValues[1] } ?: v
        return if (t.isEmpty() || UNSEEN.containsMatchIn(t)) "" else if (kind in t) t else "$t $kind"
    }

    private val LINE = Regex("^\\s*[-*]?\\s*(out|in|from)\\s*:\\s*(.*)", RegexOption.IGNORE_CASE)
    private val SEX_KEY = Regex("[\"'`\u201C\u201D\u2018\u2019]?\\bsex\\b[\"'`\u201C\u201D\u2018\u2019]?\\s*:", RegexOption.IGNORE_CASE)
    private val NOBODY = Regex("\\[\\s*\\]")
    private val BOX = Regex("bbox")
    private val ENTRY = Regex("\\{[^{}]*\\}")
    private val WOMAN = Regex("woman|girl|female")
    private val LENGTH_LAST = Regex("^([a-z ]+), *(long|short|medium|very long|shoulder-length)$")
    private val UNSEEN = Regex("\\b(none|not|hidden|n/a|closed|unknown|visible)\\b")
    private val DOORS = Regex("(in|out)doors?( setting| scene)?")
    private val EMPTY = Regex("(two|three|several|multiple) (people|persons|characters)|people|couple|duo|(holding )?(an? )?objects?|up|down")
    private val PLACED = Regex("background|studio|\\b(in|out)doors?\\b|\\b(day|night)(time|light)?\\b|\\bno\\b|\\b(room|street|sky|wall)\\b")
    private val PLACE = Regex("\\b(wall|street|alley\\w*|road|path|room|bedroom|bathroom|kitchen|office|cafe|bar|restaurant|shop|store|library|school|classroom|hall\\w*|station|town|city\\w*|village|building|bridge|roof\\w*|castle|church|temple|shrine|ruins|stage|park|garden|forest|woods|grass|field|meadow|beach|ocean|sea|seaside|lake|river|water|mountain\\w*|desert|cave|train|car|bus)\\b")
    private val PERSONAL = Regex("\\b(hair\\w*|eyes?|eyed|bangs|braid\\w*|ponytail|suit|shirt|tie|necktie|jacket|coat|vest|pants|trousers|skirt|shorts|dress|sweater|cape|cloak|uniform|outfit|costume|attire|clothing|clothes|boots|shoes|gloves|belt|hat|headband|hairband|goggles|glasses|sunglasses|earrings|jewelry|scarf|muscular|physique|face|hoodie|blouse|stockings|tights|leggings|heels|armor|man|woman|men|women|boys?|girls?|male|female|\\dboys?|\\dgirls?|person|lady|guy|figures?|character)\\b")
}
