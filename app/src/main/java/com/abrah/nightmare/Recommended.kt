package com.abrah.nightmare

import androidx.annotation.StringRes
import com.abrah.nightmare.canvas.opensWith

/**
 * ⭐⭐ The Recommended section of Models, All (the user, 2026-12-22: "a showcase of the best among each of the families"),
 * and the two models a fresh install may start with. ONE table by chip, read through [ModelSpec.buildFor] and the card's
 * own route, so it never offers what this chip or its RAM cannot run: then the next of that role, or no card.
 */
object Recommended {

    /** ⭐ What a card is there for, in the order the section shows them. [what] is its sentence under "Why". */
    enum class Role(@StringRes val what: Int) {
        QUALITY(R.string.rec_what_quality),
        EDIT(R.string.rec_what_edit),
        ANIME(R.string.rec_what_anime),
        FASTEST(R.string.rec_what_fastest),
        SDXL(R.string.rec_what_sdxl),
        VIDEO(R.string.rec_what_video),
    }

    data class Pick(val role: Role, val spec: ModelSpec)

    /**
     * ⭐ [pick]'s sentence on this chip. ⚠ Klein's names editing only where the Image edit flow opens: that flow has a higher
     * floor than the model, and 1.6.469 promised it on five chip classes that showed it dimmed (the audit, A06-2).
     */
    @StringRes
    fun whatOf(pick: Pick, caps: DeviceProbe.Caps = DeviceProbe.caps()): Int =
        if (pick.role == Role.EDIT && !com.abrah.nightmare.canvas.RECIPES.first { it.id == "flux_edit" }.opensWith(pick.spec, caps)) {
            R.string.rec_what_quick
        } else pick.role.what

    internal enum class Chip { GEN3_UP, GEN_8S, GEN2, GEN1, OLDER }

    /**
     * ⚠ By name, not [DeviceProbe.Caps.noNpuFp16]: MOSS is the pick where the 8-bit unit is known to work on real phones. The 7-series
     * chips without fp16 keep the picks they had until a real one has run it.
     */
    private val S_CHIPS = setOf("SM8735", "SM8635")

    /** ⚠ An unknown chip reads as the v68 floor and so as [Chip.OLDER]: one card, until the NPU has been measured. */
    internal fun chipOf(caps: DeviceProbe.Caps): Chip = when {
        caps.arch >= ModelCatalog.DIT_GGML_MIN_ARCH -> Chip.GEN3_UP
        caps.soc.uppercase() in S_CHIPS -> Chip.GEN_8S
        // ⭐ The 8 Gen 2, and the 7+ Gen 3 and 7 Gen 4. ⚠ Offered MOSS and Wan 2.2, but Z-Image stays the pick until a real one has run it ([ModelSpec.v73ExperimentalOn]).
        caps.arch >= ModelCatalog.DIT_V73_MIN_ARCH -> Chip.GEN2
        // ⚠ Not the 7+ Gen 2 (v69 too): HexAnima's kernels are not for it ([HexAnima.SOCS]).
        HexAnima.chip(caps) -> Chip.GEN1
        else -> Chip.OLDER
    }

    private const val ZIMAGE = "z_image_turbo"
    private const val MOSS4 = "moss_image_4step"
    private val EDIT = Role.EDIT to listOf("flux2_klein_4b")
    private val ANIME = Role.ANIME to listOf("anima_turbo_1_2b", "anima_turbo_1_1")
    private val FASTEST = Role.FASTEST to listOf(V1_MODEL)

    /** ⭐ Per role, best first. */
    private val TABLE: Map<Chip, List<Pair<Role, List<String>>>> = mapOf(
        Chip.GEN3_UP to listOf(
            Role.QUALITY to listOf(MOSS4, ZIMAGE), EDIT, ANIME, FASTEST,
            Role.SDXL to listOf("sdxl_dreamshaper"),
            Role.VIDEO to listOf("wan22_ti2v_turbo"),
        ),
        Chip.GEN_8S to listOf(Role.QUALITY to listOf(MOSS4, ZIMAGE), EDIT, ANIME, FASTEST),
        Chip.GEN2 to listOf(Role.QUALITY to listOf(ZIMAGE), EDIT, ANIME, FASTEST),
        Chip.GEN1 to listOf(Role.QUALITY to listOf(HexAnima.MOSS_ID), EDIT, ANIME, FASTEST),
        Chip.OLDER to listOf(FASTEST),
    )

    private fun catalogue(caps: DeviceProbe.Caps): Map<String, ModelSpec> =
        (ModelCatalog.builtInFor(caps) + ModelCatalog.video).associateBy { it.id }

    /** ⚠ A DiT that would fall to the CPU here takes many minutes a picture: installable, never recommended. SD 1.5 is made for it ([MnnRoute]). */
    private fun fits(spec: ModelSpec, caps: DeviceProbe.Caps): Boolean =
        spec.buildFor(caps) != null && (MnnRoute.takes(spec) || com.abrah.nightmare.ui.routeOf(spec, caps, RunOn.AUTO) != "CPU")

    fun picks(caps: DeviceProbe.Caps = DeviceProbe.caps()): List<Pick> {
        val here = catalogue(caps)
        return TABLE.getValue(if (caps.noNpu) Chip.OLDER else chipOf(caps)).mapNotNull { (role, ids) ->
            ids.mapNotNull { here[it] }.firstOrNull { fits(it, caps) }?.let { Pick(role, it) }
        }
    }

    /**
     * ⭐ The two models a fresh install chooses between, or null where there is no second one (the 888). ⭐ Without a usable NPU it is one model,
     * [quality] null: a new person there has to be shown that a model runs on their phone at all (2026-12-31).
     */
    data class Start(val fastest: ModelSpec, val quality: ModelSpec?)

    fun start(caps: DeviceProbe.Caps = DeviceProbe.caps()): Start? {
        val p = picks(caps)
        val fast = p.firstOrNull { it.role == Role.FASTEST }?.spec ?: return null
        val best = p.firstOrNull { it.role == Role.QUALITY }?.spec
        if (best == null && !caps.noNpu) return null
        return Start(fast, best)
    }

    /** ⭐ A measured time: [seconds] for the FIRST picture of [size] after the engine starts, or [clip] for Wan's clip. */
    data class Time(val seconds: Int, val size: String, val clip: Boolean = false)

    /**
     * ⚠⚠ Only times measured on a REAL phone with that very chip; everything else says none. An S25 forced to behave as
     * another chip is not that chip. ⭐ The first picture's time (weights loaded in it, the engine's 1 to 3 s start not),
     * which is what a new person sees; the second is beside it. All in Auto. ⚠ Measure again when Auto's route changes:
     * MOSS said 60 s here from before INT8.
     *
     * | chip, model | first | second | steps | app, date |
     * |---|---|---|---|---|
     * | 8 Elite, MOSS-Image SFT (4 steps), INT8 | 28.8 s | 20.4 s | 4 | 1.6.458, 2026-12-22 |
     * | 8 Elite, MOSS-Image SFT Fast (4 steps), INT8 | 25.3 s | 21.0 s | 4 | 797 build, 2026-12-25, mean of 2 at 43 to 44 C, the 4 steps between them 28.4 s and 22.8 s |
     * | 8 Elite, FLUX.2 Klein 4B, INT8 | 18.6 s | not measured | 4 | 1.6.456 dev, 2026-12-22 |
     * | 8 Elite, Anima Turbo 1.2b, INT8 | 28.6 s | 27.3 s | 10 | 1.6.458, 2026-12-22 |
     * | 8 Elite, AbsoluteReality | 3.3 s | 3.2 s | 20 | 1.6.458, 2026-12-22 |
     * | 8 Elite, DreamShaper XL | 37.6 s | 28.5 s | 20 | 1.6.458, 2026-12-22 |
     * | 8 Gen 2, Z-Image Turbo | 51.5 s | | | `docs/DEVICES.md` §3b |
     */
    private val TIMES: Map<Pair<String, String>, Time> = mapOf(
        ("SM8750" to MOSS4) to Time(29, "1024x1024"),
        ("SM8750" to "flux2_klein_4b") to Time(19, "1024x1024"),
        ("SM8750" to "anima_turbo_1_2b") to Time(29, "1024x1024"),
        ("SM8750" to V1_MODEL) to Time(3, "512x512"),
        ("SM8750" to "sdxl_dreamshaper") to Time(38, "1024x1024"),
        ("SM8550" to ZIMAGE) to Time(52, "512x512"),
    )

    fun timeOf(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps()): Time? =
        TIMES[caps.soc.uppercase().removeSuffix("P") to spec.id]
}
