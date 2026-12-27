package com.abrah.nightmare.pose

import com.abrah.nightmare.R

/**
 * ⭐ Ready figures to pick a pose from, on every node with openpose. A figure is OpenPose's 18 joints ([OpenPoseRender]), so one list
 * serves a model that reads the skeleton and one that reads depth.
 *
 * ⚠ In units of the figure's own height, x from its middle, y down: 0 is the top of the head, 1 the soles. Its right is the viewer's left.
 */
enum class ReadyPose(val label: Int, private val joints: String) {
    //              nose      neck       r shoulder,elbow,wrist           l shoulder,elbow,wrist          r hip,knee,ankle                l hip,knee,ankle              eyes, ears
    STANDING(R.string.pose_standing, "0,.09 0,.18 -.11,.19 -.155,.335 -.17,.475 .11,.19 .155,.335 .17,.475 -.07,.50 -.08,.73 -.08,.95 .07,.50 .08,.73 .08,.95 -.02,.07 .02,.07 -.05,.08 .05,.08"),
    HANDS_ON_HIPS(R.string.pose_hands_on_hips, "0,.09 0,.18 -.11,.19 -.23,.32 -.10,.44 .11,.19 .23,.32 .10,.44 -.07,.50 -.11,.73 -.13,.95 .07,.50 .10,.73 .12,.95 -.02,.07 .02,.07 -.05,.08 .05,.08"),
    WAVING(R.string.pose_waving, "0,.09 0,.18 -.11,.19 -.24,.22 -.27,.04 .11,.19 .155,.335 .17,.475 -.07,.50 -.08,.73 -.08,.95 .07,.50 .09,.73 .10,.95 -.02,.07 .02,.07 -.05,.08 .05,.08"),
    ARMS_UP(R.string.pose_arms_up, "0,.12 0,.21 -.11,.21 -.20,.10 -.17,-.05 .11,.21 .20,.10 .17,-.05 -.07,.52 -.10,.74 -.11,.95 .07,.52 .10,.74 .11,.95 -.02,.10 .02,.10 -.05,.11 .05,.11"),
    WALKING(R.string.pose_walking, "0,.09 0,.18 -.10,.19 -.16,.33 -.10,.46 .10,.19 .16,.33 .20,.45 -.06,.50 -.15,.71 -.23,.92 .06,.50 .12,.72 .15,.95 -.02,.07 .02,.07 -.05,.08 .05,.08"),
    RUNNING(R.string.pose_running, "-.10,.10 -.07,.19 -.15,.21 -.26,.31 -.32,.19 .02,.20 .14,.29 .20,.42 -.03,.50 -.21,.61 -.16,.82 .07,.50 .14,.73 .34,.78 -.12,.08 -.08,.08 0,.09 0,.09"),
    SITTING(R.string.pose_sitting, "0,.12 0,.24 -.13,.25 -.17,.44 -.12,.60 .13,.25 .17,.44 .12,.60 -.09,.62 -.16,.68 -.15,.95 .09,.62 .16,.68 .15,.95 -.03,.10 .03,.10 -.07,.11 .07,.11"),
    KNEELING(R.string.pose_kneeling, "0,.11 0,.23 -.14,.24 -.18,.43 -.10,.57 .14,.24 .18,.43 .10,.57 -.09,.62 -.17,.93 -.13,.88 .09,.62 .20,.70 .20,.95 -.03,.09 .03,.09 -.06,.10 .06,.10"),
    ;

    /** This figure in a picture of [aspect] (width / height): [share] of its height, or less if it would not fit the width. */
    fun pose(aspect: Float, share: Float = 0.84f): OpenPoseRender.Pose {
        val at = joints.split(' ').map { j -> j.split(',').let { it[0].toFloat() to it[1].toFloat() } }
        val left = at.minOf { it.first }; val right = at.maxOf { it.first }
        val top = minOf(0f, at.minOf { it.second } - .02f)
        val h = minOf(share / (1f - top), 0.9f * aspect / (right - left + .08f))
        val y0 = (1f - h * (1f - top)) / 2 - top * h
        return OpenPoseRender.Pose().also { p -> at.forEachIndexed { i, (x, y) -> p.set(i, 0.5f + (x - (left + right) / 2) * h / aspect, y0 + y * h) } }
    }
}
