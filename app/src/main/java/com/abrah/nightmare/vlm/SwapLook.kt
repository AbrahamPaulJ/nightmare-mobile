package com.abrah.nightmare.vlm

/**
 * ⭐ The look of a character read from a second picture, in place of the table's: one question, then fixed rules, the study's `look2.py`, the
 * same strings. Only when the person attaches one. ⚠ The model misses now and then, so the prompt stays editable.
 */
object SwapLook {
    /** [sex] and [looks] as a row of the table has them ([SwapNames.Row]). */
    data class Look(val sex: String, val looks: List<String>)

    const val QUESTION = "Describe the look of one character in this picture, the one who takes up the most room. Answer with JSON only, in this form: {\"sex\": \"girl or boy\", \"hair_length\": \"short, medium, long or very long\", \"hair_colour\": \"the main colour\", \"hair_style\": [\"at most two, such as ponytail, twintails, braid, bangs, spiked hair\"], \"eyes\": \"colour, or hidden when they are closed, covered or too small to see\", \"clothes\": [\"colour and garment, such as white shirt, black skirt, green cape, brown boots; every visible garment from head to feet, at most eight\"], \"marks\": [\"only what is really there of these: horns, pointy ears, animal ears, glasses, blindfold, earrings, headphones, scar; most people have none\"]}. Use Danbooru words in lower case. Name only what is visible, leave a field empty when it is not. Leave out the pose, the expression, what the hands hold and the background, and do not name the character."
    const val MOST = 200

    /**
     * The model's answer as a look, clothes as read, but for [EXPLICIT] words, underwear, swimwear and bare skin ([BARE]). Null when fewer than
     * two words are left. ⚠ [dressed]: for a character the text says is a child ([SwapPrompt.write]) a crop top is a plain shirt too.
     */
    internal fun look(answer: String, dressed: Boolean = false): Look? {
        val s = answer.indexOf('{').let { if (it < 0) answer else answer.substring(it) }
        // ⚠ An answer cut off in the middle still gives its finished fields, so it is not parsed as JSON.
        fun field(k: String): List<String> {
            val m = Regex("\"$k\"\\s*:\\s*(\\[[^\\]]*\\]?|\"[^\"]*\")").find(s) ?: return emptyList()
            return QUOTED.findAll(m.groupValues[1]).map { it.groupValues[1].replace('_', ' ').replace(SPACES, " ").trim(' ', '.').lowercase() }.toList()
        }
        fun one(k: String) = field(k).firstOrNull().orEmpty()
        val length = LENGTH.matchAt(one("hair_length"), 0)?.value
        val colour = one("hair_colour").removeSuffix(" hair")
        val eyes = one("eyes").removeSuffix(" eyes")
        val words = buildList {
            add(one("sex"))
            length?.let { add("$it hair") }
            if (colour.isNotEmpty()) add("$colour hair")
            for (v in field("hair_style")) addAll(v.split(COMMA))
            if (eyes.isNotEmpty()) add("$eyes eyes")
            for (k in listOf("clothes", "marks")) for (v in field(k)) for (x in v.split(PIECES)) add(x.replace(TRIMMINGS, ""))
        }
        var sex: String? = null
        val seen = HashSet<String>()
        var out = ArrayList<String>()
        for (w in words) {
            val who = SEX.matchEntire(w)
            if (who != null) {
                if (sex == null) sex = if (who.groupValues[1] in FEMALE) "1girl" else "1boy"
                continue
            }
            // The model says very long too often.
            var x = (if (dressed) w.replace(CROPPED, "shirt") else w).let { if (it == "very long hair") "long hair" else it }
            if (x.isEmpty() || x in NO_COLOUR || x.trim().split(SPACES).size > 5 || NOT.containsMatchIn(x) || EXPLICIT.containsMatchIn(x)) continue
            if (BARE.containsMatchIn(x) || !KEEP.containsMatchIn(x) && !SPORTS_BRA.containsMatchIn(x)) continue
            x = x.replace(GRAY, "grey").replace(BLONDE, "blonde hair")
            val key = COLOURED.matchEntire(x)?.groupValues?.get(2) ?: if (HAIR_LENGTH.matches(x)) "length" else x
            if (seen.add(key)) out += x
        }
        out = ArrayList(out.filter { x -> out.none { it != x && it.endsWith(" $x") } }.take(16))
        if (out.size < 2) return null
        if (out.none { WHOLE.containsMatchIn(it) }) {
            val upper = out.none { UPPER.containsMatchIn(it) || SPORTS_BRA.containsMatchIn(it) }
            val lower = out.none { LOWER.containsMatchIn(it) }
            if (upper) out += "shirt"
            if (lower) out += if (sex == "1boy") "pants" else "skirt"
        }
        return Look(sex ?: "1girl", out)
    }

    /** The sentence without its mention of the attached picture, which is no part of a name ("zero two in the attached image"). */
    internal fun cut(say: String): String = MENTION.replace(say, "").trim()

    /** Whether [split] ([SwapNames.split]) names somebody; only pointing words ("the girl in this picture"): the picture alone says who. */
    internal fun named(split: Pair<String, String>): Boolean = WORD.findAll((split.first + " " + split.second).lowercase()).any { it.value !in POINTING }

    private val QUOTED = Regex("\"([^\"]*)\"")
    private val SPACES = Regex("\\s+")
    private val COMMA = Regex(", *")
    private val PIECES = Regex(", *| and (?=\\w+ (?:shirt|pants|skirt|jacket|boots|gloves|tie|coat)\\b)")
    private val TRIMMINGS = Regex(" (?:with|and|over|under|on) .*$")
    private val LENGTH = Regex("very long|long|medium|short|shoulder.length")
    private val SEX = Regex("(?:1 ?|a |one )?(girl|boy|woman|man|female|male)")
    private val FEMALE = setOf("girl", "woman", "female")
    private val NO_COLOUR = setOf("black eyes", "white eyes", "colour eyes")
    private val CROPPED = Regex("\\b(?:crop top|cropped (?:shirt|top)|sports bra|tube top)$")
    private val GRAY = Regex("\\bgray\\b")
    private val BLONDE = Regex("^(?:light |dark )?(?:blond|blonde|yellow|golden|gold) hair$")
    private val COLOURED = Regex("(black|blonde|blond|brown|red|pink|white|grey|gray|silver|blue|light blue|dark blue|green|purple|yellow|orange|aqua|teal|golden|gold) (hair|eyes)")
    private val HAIR_LENGTH = Regex("(very long|long|medium|short|shoulder-length) hair")
    private val KEEP = Regex("\\b(hair|eyes?|heterochromia|bangs|braids?|ponytail|twintails|pigtails|sidelocks|undercut|ahoge|buns?|bob cut|drill hair|horns?|ears|elf|tail|wings|halo|fangs|freckles|mole|scars?|tattoos?|facial mark\\w*|markings|skin|dark-skinned \\w+|beard|mustache|facial hair|stubble|goatee|muscular|goggles|glasses|sunglasses|eyewear|monocle|eyepatch|blindfold|mask|earrings?|necklace|pendant|brooch|bracelets?|choker|jewelry|hairband|headband|headdress|hairclips?|hairpins?|ribbons?|bow|bowtie|tie|necktie|neckerchief|scarf|ascot|collar|hat|cap|beret|crown|tiara|helmet|hood|veil|shirt|t-shirt|blouse|top|tunic|sweater|hoodie|cardigan|turtleneck|jacket|blazer|coat|vest|waistcoat|suit|tuxedo|pants|trousers|jeans|leggings|skirt|miniskirt|shorts|dress|gown|robes?|kimono|haori|hakama|yukata|sash|obi|capelet|cape|cloak|poncho|uniform|serafuku|pantyhose|tights|stockings|thighhighs|socks|kneehighs|boots|shoes|heels|sandals|sneakers|loafers|footwear|gloves|gauntlets|belts?|armou?r|breastplate|pauldrons?|bodysuit|plugsuit|jumpsuit|overalls|leotard|corset|apron|suspenders|harness|straps?|sleeves|cuffs|frills|trim|makeup|eyeliner|eyeshadow|lipstick|flower|bandages|maneuver gear|costume|outfit|headphones|shoulder pads?|clothes|clothing)\\b")
    private val NOT = Regex("\\b(holding|looking|closed|open mouth|smil\\w+|expression|background|standing|sitting|wind|floating|touching|adjusting|between|behind|shadow|visible|unknown|none|no|not|hidden|covered by|art|style|lighting|focus)\\b")
    // ⭐ The words the characters' table is made without (`SEXUAL` and `XTEXT` of the study's `table/export.py`), and nothing more.
    internal val EXPLICIT = Regex("\\b(cum|precum|masturbation|erection|lactation|anal|anally|anus|pussy|vagina\\w*|pubic|penis|testicles|nipples?|areolae?|breastless|crotchless|vibrator|condom|chastity|sex|sexual|genital\\w*|clitoris|peeing|shibari|bondage|bdsm|fetish\\w*|futanari|lewd|explicit|nsfw|porno|hentai|ecchi|oppai|upskirt|upshorts|downpants|no pants|wedgie|nude|nudity|nudist|naked|unclothed|topless|bottomless|(clothes|shirt|skirt|dress|sweater|kimono|bodysuit|leotard|pants|shorts|pantyhose|thighhighs|strap) (lift|pull|slip|aside|tug|down|removed)|(lifting|pulling|opening|removing) \\w+|convenient hair)\\b")
    private val SPORTS_BRA = Regex("\\bsports bra$")
    // ⚠⚠ Never written by the app itself, whoever it is: whether a character is a child is not known for most of them (the characters' table says
    // it for 362 of 15,823, and not for Nezuko or Killua). The person can write such a word into the prompt.
    private val BARE = Regex("\\b(swimsuit|bikini|lingerie|underwear|undressing|panties|(?<!sports )bra|briefs|boxers|thong|shirtless|cleavage|navel|midriff|bare \\w+|sideboob|underboob|cameltoe|see-through|sarashi|chest|breasts?|ass|butt|buttocks|thighs|pectorals|abs|crotch\\w*)\\b")
    private val WHOLE = Regex("\\b(dress|gown|suit|tuxedo|uniform|serafuku|bodysuit|plugsuit|jumpsuit|overalls|kimono|yukata|robes?|costume|outfit|armou?r)$")
    private val UPPER = Regex("\\b(shirt|t-shirt|blouse|top|tunic|sweater|hoodie|cardigan|turtleneck|jacket|blazer|coat|vest|waistcoat|haori)$")
    private val LOWER = Regex("\\b(pants|trousers|jeans|leggings|skirt|miniskirt|shorts|hakama)$")
    private val MENTION = Regex(",?\\s+(?:from|in|of|on|like|as|shown|using|with)(?:\\s+(?:in|on|from|the|this|that|my|a|second|2nd|other|attached|reference|ref))*\\s+(?:pictures?|images?|photos?|pics?|reference|ref)\\b.*$", RegexOption.IGNORE_CASE)
    private val WORD = Regex("[a-z0-9']+")
    private val POINTING = ("2nd a an and anime another as attached be boy change character characters figure for from girl guy her here him image images in into it lady like look looking looks make man my new of on one ones other our people person photo photos pic pics picture pictures please pls put ref reference replace same second shown somebody someone style swap that the them these this those to turn use version want who with woman").split(' ').toSet()
}
