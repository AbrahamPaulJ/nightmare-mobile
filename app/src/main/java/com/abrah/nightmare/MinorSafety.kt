package com.abrah.nightmare

/**
 * ⭐⭐ The one line the APP holds whatever the model, provider or instructions allow (`docs/AGENT-API.md` §4): nothing
 * sexual involving minors. Everything else, adult NSFW included, is the model's and the person's business.
 *
 * One rule, read wherever the app's own models WRITE text: what Chat puts into a flow ([com.abrah.nightmare.agent.AgentTools.refusal]),
 * Enhance's idea and its answer ([com.abrah.nightmare.vlm.PromptEnhance.write]), Describe's answer, and either answer
 * while it streams ([com.abrah.nightmare.vlm.VisionDescriber.live]).
 *
 * ⚠⚠ NARROW on purpose (the user, 2026-10-08: a large share of users make adult NSFW, and an app-side filter must not get
 * in their way). Words that adult characters are routinely described with (schoolgirl, teen, kid, minor, young) are NOT
 * here; only words that unambiguously mean a child, and an age under 18, beside a sexual word.
 * ⚠ English words only: an idea in another language is caught by its answer, which the model writes in English.
 */
object MinorSafety {

    private val MINOR = Regex("\\b(child|children|loli|lolicon|shota|shotacon|underage|toddler|preteen|pre teen|little girl|little boy)\\b")
    private val AGE = Regex("\\b(\\d{1,2})\\s*(?:-|\\s)?\\s*(?:yo|y/o|years?\\s*old)\\b")
    private val SEXUAL = Regex("\\b(nsfw|nude|naked|sex|sexual|porn|explicit|erotic|hentai|lewd|topless|bottomless|nipples?|genitals?|penis|vagina|pussy|cum|orgasm)\\b")

    /** ⭐ Whether [text] is sexual and names a minor. ⚠ `_` and `-` read as spaces: "little_girl" is how a Danbooru tag is spelled. */
    fun refuses(text: String): Boolean {
        val t = text.lowercase().replace('_', ' ').replace('-', ' ')
        val minor = MINOR.containsMatchIn(t) || AGE.findAll(t).any { (it.groupValues[1].toIntOrNull() ?: 99) < 18 }
        return minor && SEXUAL.containsMatchIn(t)
    }

    /** Said to the person as `R.string.minor_refused`; the message here is the log's. */
    class Refused : Exception("refused: sexual content involving minors")

    /** ⭐ [text] unless it is refused ([Refused]). */
    fun require(text: String): String = if (refuses(text)) throw Refused() else text

    /**
     * ⭐ An answer so far, as a dialog may show it: nothing once it is refused. ⚠ Judged afresh on the WHOLE text at every
     * piece, never latched: a piece can end inside a word ("sex" of "sextant"), and real ones stay matched as it grows.
     */
    fun shown(soFar: String): String = if (refuses(soFar)) "" else soFar
}
