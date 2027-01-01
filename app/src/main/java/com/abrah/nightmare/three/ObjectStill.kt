package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.opengl.GLES30
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val OBJECT_TAG = "Object3d"

private val oneStill = Mutex()

/**
 * ⭐ A still picture of the object in [file], [size] pixels square, seen as the view first shows it, with nothing behind it. For Results, cards and the
 * notification. Null where the phone has no OpenGL ES 3 or the file cannot be read; the log says why. One at a time, from any thread.
 */
suspend fun objectStill(file: File, size: Int): Bitmap? = oneStill.withLock {
    withContext(Dispatchers.IO) {
        // ⚠ No suspension in here: OpenGL belongs to the thread it was started on.
        runCatching { still(Glb.read(file), size) }.onFailure { Log.w(OBJECT_TAG, "no still picture of ${file.name}", it) }.getOrNull()
    }
}

private fun still(thing: GlbObject, size: Int): Bitmap = ObjectScreen(null, size).use {
    ObjectDrawing(thing).draw(size, size, ObjectLook())
    val line = size * 4
    val got = ByteBuffer.allocateDirect(line * size).order(ByteOrder.nativeOrder())
    GLES30.glReadPixels(0, 0, size, size, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, got)
    check(GLES30.glGetError() == GLES30.GL_NO_ERROR) { "OpenGL gave no picture" }
    // ⚠ OpenGL's first line is the lowest.
    val rows = ByteArray(line * size)
    for (y in 0 until size) {
        got.position((size - 1 - y) * line)
        got.get(rows, y * line, line)
    }
    Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(ByteBuffer.wrap(rows)) }
}
