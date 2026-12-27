package com.abrah.nightmare

import com.abrah.nightmare.pose.DepthFigure
import com.abrah.nightmare.pose.ReadyPose

/**
 * ⭐ Words added to a prompt so that a ready pose is seen from the front: a depth picture hardly says where the front is, and people were drawn
 * from behind; these words turn them, a deeper face on the figure did not (`docs/POSE-BODY.md`). ⚠ They change what a person wrote, so they are
 * in the run log and in Info ([mark]) and the prompt on its node stays as typed. Both on (the user, 2026-12-28); each case has its own switch here.
 */
object PoseWords {
    /** With the plain figure. */
    internal const val PLAIN = true
    /** With [OwnBody] on. */
    internal const val OWN_BODY = true

    internal const val WORDS = "facing the viewer, looking at viewer"

    /**
     * ⭐ Words that name a direction, in the languages people type prompts in: from behind, from the side, in profile, looking somewhere. ⚠ Too many
     * is the safe side: a prompt that is left alone is what the person wrote.
     */
    private val DIRECTIONS = listOf(
        "\\b(from (behind|the side|side|above|below)|back view|rear view|side view|profile|three[- ]quarter|facing|faces|looking|looks|turned|turning|away|" +
            "over (his|her|their|the) shoulder|back to|towards?|sideways)\\b",
        // Russian: stems, so that every ending counts.
        "(?<!\\p{L})(сзади|со спины|спиной|сбоку|боком|профил|сверху|снизу|отверн|отворач|смотр|взгляд|гляд|лицом к|пов[её]рн|обора?чива|оберн|через плечо|вполоборота|в сторону|три четверти)",
        // Chinese, both scripts.
        "背影|背面|背[后後]|背[对對]|[从從][后後]|[后後][视視]|[侧側][面身脸臉颜顏视視影]|[回转轉][头頭眸身]|看[向着著]|望[向着著]|凝[视視]|注[视視]|[视視][线線]|面[向对對朝]|俯[视視拍]|仰[视視拍]|四分之三",
        // Japanese.
        "[後后]ろ|背後|背中|背面|横[から顔向を]|側面|プロフィール|目を(そら|逸ら)|視線|見て|見つめ|見上げ|見下ろ|見返|向[いきけ]|振り[返向]|俯瞰|あおり|斜め",
        // Korean.
        "뒤에서|뒷모습|뒤돌|뒤를|등을|옆에서|옆모습|옆얼굴|옆을|측면|프로필|바라보|쳐다보|보고 있|보는|응시|시선|향해|향한|향하|마주|돌아보|돌아서|돌린|돌리|위에서 본|아래에서 본|어깨 너머",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    private val QUALITY = Regex(
        "^(\\s*(safe|masterpiece|best quality|good quality|high quality|amazing quality|very aesthetic|newest|highres|absurdres|score_\\d+(_up)?)\\s*,\\s*)+",
        RegexOption.IGNORE_CASE,
    )

    /** ⚠ Pure: [text] with [WORDS] behind its quality tags, for a [pose] that looks at the viewer, or as it is when it names a direction itself. */
    fun facing(text: String, pose: ReadyPose): String {
        val p = pose.forDepth(1f)
        if (!DepthFigure.looksAtViewer { p.x[it] } || DIRECTIONS.any { it.containsMatchIn(text) }) return text
        val at = QUALITY.find(text)?.value?.length ?: 0
        return text.substring(0, at) + WORDS + ", " + text.substring(at)
    }

    /** ⭐ What a run leaves beside where sampler [id] ran ([com.abrah.nightmare.canvas.Result.ranOn]): the words that were added. */
    fun mark(id: String): String = "$id#words"
}
