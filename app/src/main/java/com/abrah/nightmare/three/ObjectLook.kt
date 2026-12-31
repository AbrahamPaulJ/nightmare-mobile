package com.abrah.nightmare.three

import android.opengl.Matrix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * ⭐ From where an object is seen: turned by [yaw] and tilted by [pitch] (degrees), [zoom]ed and moved by [moveX], [moveY] (halves of the view).
 * ⚠ Zoom and move act on the finished picture, as they do on a photo: the eye never comes nearer, so it cannot end up inside the object.
 */
internal data class ObjectLook(
    val yaw: Float = 0f, val pitch: Float = START_PITCH, val zoom: Float = 1f, val moveX: Float = 0f, val moveY: Float = 0f,
) {
    fun turned(degrees: Float, up: Float = 0f) = copy(yaw = (yaw + degrees) % 360f, pitch = (pitch + up).coerceIn(-MAX_PITCH, MAX_PITCH))

    /** Two fingers: larger by [by] around ([x], [y]), then moved by ([dx], [dy]); all in halves of the view, up is plus. */
    fun pinched(by: Float, x: Float, y: Float, dx: Float, dy: Float): ObjectLook {
        val z = (zoom * by).coerceIn(1f, MAX_ZOOM)
        val k = z / zoom
        return copy(zoom = z, moveX = (x + (moveX - x) * k + dx).coerceIn(-z, z), moveY = (y + (moveY - y) * k + dy).coerceIn(-z, z))
    }

    companion object {
        const val START_PITCH = 12f
        private const val MAX_PITCH = 88f
        private const val MAX_ZOOM = 8f
    }
}

/** ⭐ The eye and the matrix for [look], so that the whole object fits a view of this [aspect] (width by height) however it is turned and tilted. */
internal class ObjectCamera(middle: FloatArray, halfHeight: Float, reach: Float, look: ObjectLook, aspect: Float) {
    val eye: FloatArray
    val clip: FloatArray

    init {
        val t = tan(HALF_VIEW)
        val across = t * aspect
        val a = Math.toRadians(look.yaw.toDouble()).toFloat()
        val p = Math.toRadians(look.pitch.toDouble()).toFloat()
        // The can it turns in must fit. Across: a line from the eye touches its side. Up and down: the near and the far point of its two rims.
        var away = reach * sqrt(cos(p) * cos(p) + 1 / (across * across)) + halfHeight * abs(sin(p))
        for (y in listOf(-halfHeight, halfHeight)) for (z in listOf(-reach, reach)) {
            away = max(away, abs(y * cos(p) - z * sin(p)) / t + y * sin(p) + z * cos(p))
        }
        away = (away * MARGIN).coerceAtLeast(1e-4f)
        eye = floatArrayOf(middle[0] + away * cos(p) * sin(a), middle[1] + away * sin(p), middle[2] + away * cos(p) * cos(a))
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], middle[0], middle[1], middle[2], 0f, 1f, 0f)
        val round = sqrt(halfHeight * halfHeight + reach * reach) * 1.05f
        val lens = FloatArray(16)
        val near = max(away - round, away * 0.02f)
        Matrix.frustumM(lens, 0, -near * across, near * across, -near * t, near * t, near, away + round)
        val on = FloatArray(16)
        Matrix.setIdentityM(on, 0)
        on[0] = look.zoom
        on[5] = look.zoom
        on[12] = look.moveX
        on[13] = look.moveY
        val seen = FloatArray(16)
        Matrix.multiplyMM(seen, 0, lens, 0, view, 0)
        clip = FloatArray(16).also { Matrix.multiplyMM(it, 0, on, 0, seen, 0) }
    }

    private companion object {
        /** Half of 30 degrees, as the viewer the PC's pictures come from. */
        const val HALF_VIEW = 0.2617994f
        const val MARGIN = 1.04f
    }
}
