package com.abrah.nightmare

import android.content.Context

/**
 * ⭐ A download's phase ([ModelInstaller.Progress.phase]), or a run's ([Ops.Progress.phase]), in the app's language.
 * ⚠ The phase itself stays English: installers and nodes pass it on and the log shows it, so only the places a person
 * reads call this. A new phase needs its line here (`PhaseTextTest` lists the ones in the sources). What is not known is
 * shown as it came: the video installer's label is translated already.
 */
internal fun phaseText(ctx: Context, phase: String): String {
    WHOLE[phase]?.let { return ctx.getString(it) }
    CONVERTING.matchEntire(phase)?.let { m ->
        val (from, to) = m.destructured
        return if (from.isEmpty()) ctx.getString(R.string.phase_converting_to, to) else ctx.getString(R.string.phase_converting_from_to, from, to)
    }
    if (phase.startsWith("getting a newer music engine")) return ctx.getString(R.string.phase_music_engine)
    SCALES.matchEntire(phase)?.let { return ctx.getString(R.string.phase_reading_scales, it.groupValues[1]) }
    return when {
        phase.startsWith("extracting ") -> ctx.getString(R.string.phase_extracting_file, phase.removePrefix("extracting "))
        phase.startsWith("moving ") -> ctx.getString(R.string.phase_moving_file, phase.removePrefix("moving "))
        else -> phase
    }
}

private val WHOLE = mapOf(
    "connecting" to R.string.phase_connecting,
    "starting" to R.string.phase_starting,
    "importing" to R.string.phase_importing,
    "preparing" to R.string.run_preparing,
    "checking the file" to R.string.phase_checking_file,
    "downloading" to R.string.phase_downloading,
    "downloading the shared parts" to R.string.phase_downloading_shared,
    "preparing the shared parts" to R.string.phase_preparing_shared,
    "verifying" to R.string.phase_verifying,
    "extracting" to R.string.phase_extracting,
    GpuSteps.TESTING to R.string.phase_testing_gpu,
    "converting" to R.string.phase_converting,
    "reconnecting" to R.string.phase_reconnecting,
    "waiting for the render to end" to R.string.phase_waiting_render,
    // ⭐ A run's: with a count or without, the status line says them all ([com.abrah.nightmare.canvas.StatusTeller]).
    "planning the song" to R.string.phase_planning_song,
    "reading the description" to R.string.phase_reading_description,
    "writing the score" to R.string.phase_writing_score,
    "rendering the sound" to R.string.phase_rendering_sound,
    "writing the song" to R.string.phase_writing_song,
    "planning and composing" to R.string.phase_planning_composing,
    "singing your score" to R.string.phase_singing_score,
    "decoding the cover song" to R.string.phase_decoding_cover,
    "reading the cover's melody" to R.string.phase_reading_cover,
    "making the clip" to R.string.phase_making_clip,
    // ⭐ Image to 3D's ([com.abrah.nightmare.three.SolidLine.Stage.words]).
    "reading the picture" to R.string.phase_reading_picture,
    "finding the rough form" to R.string.phase_rough_form,
    "building the shape" to R.string.phase_building_shape,
    "adding the colours" to R.string.phase_adding_colours,
    "finishing the 3D object" to R.string.phase_finishing_solid,
    "composing" to R.string.phase_composing,
    "writing the melody" to R.string.phase_writing_melody,
    "pose" to R.string.phase_pose,
    OwnBody.DRAWING to R.string.phase_drawing_person,
    OwnBody.MEASURING to R.string.phase_measuring,
    "as is" to R.string.phase_as_is,
)

/** "converting to Q8_0", "converting 4-bit ConvRot to Q4_0". */
private val CONVERTING = Regex("converting (?:(.+) )?to (\\S+)")
private val SCALES = Regex("reading (\\S+) scales")
