package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐ A place to draw with OpenGL ES 3 on the calling thread: a view's [surface], or [size] pixels in memory. ⚠ Made, used and [close]d on ONE thread.
 * Smooth edges where the phone has them. Throws where the phone refuses.
 */
internal class ObjectScreen(surface: SurfaceTexture?, size: Int = 0) : AutoCloseable {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var screen: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        try {
            val v = IntArray(2)
            check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, v, 0, v, 1)) { "no EGL display" }
            val kind = if (surface != null) EGL14.EGL_WINDOW_BIT else EGL14.EGL_PBUFFER_BIT
            val config = config(kind, 4) ?: config(kind, 0) ?: error("no OpenGL ES 3 here")
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "no OpenGL ES 3 context: ${EGL14.eglGetError()}" }
            screen = if (surface != null) EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
                else EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, size, EGL14.EGL_HEIGHT, size, EGL14.EGL_NONE), 0)
            check(screen != EGL14.EGL_NO_SURFACE) { "no OpenGL surface: ${EGL14.eglGetError()}" }
            check(EGL14.eglMakeCurrent(display, screen, screen, context)) { "OpenGL does not start: ${EGL14.eglGetError()}" }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun config(kind: Int, samples: Int): EGLConfig? {
        val want = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, kind,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 24,
            EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples, EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        return if (EGL14.eglChooseConfig(display, want, 0, found, 0, 1, n, 0) && n[0] > 0) found[0] else null
    }

    /** False when the surface is gone or the phone took OpenGL away. */
    fun show(): Boolean = EGL14.eglSwapBuffers(display, screen)

    /** ⚠ Never eglTerminate: the display is one for the whole app, and Compose draws on it too. */
    override fun close() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (screen != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, screen)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        screen = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        EGL14.eglReleaseThread()
    }
}

/** ⭐ An object on the GPU. ⚠ On the thread of its [ObjectScreen], whose end frees everything here. */
internal class ObjectDrawing(private val thing: GlbObject) {
    private class Part(val points: Int, val count: Int, val type: Int, val color: Int, val metalRough: Int, val material: GlbMaterial)

    private val program = GLES30.glCreateProgram()
    private val uClip: Int
    private val uEye: Int
    private val uColorFactor: Int
    private val uMetalRoughFactor: Int
    private val parts: List<Part>

    init {
        for ((kind, text) in listOf(GLES30.GL_VERTEX_SHADER to ObjectShader.VERTEX, GLES30.GL_FRAGMENT_SHADER to ObjectShader.FRAGMENT)) {
            val s = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(s, text)
            GLES30.glCompileShader(s)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, it, 0) }
            check(ok[0] != 0) { "shader: ${GLES30.glGetShaderInfoLog(s)}" }
            GLES30.glAttachShader(program, s)
            GLES30.glDeleteShader(s)
        }
        GLES30.glLinkProgram(program)
        val ok = IntArray(1).also { GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, it, 0) }
        check(ok[0] != 0) { "shader: ${GLES30.glGetProgramInfoLog(program)}" }
        fun at(name: String) = GLES30.glGetUniformLocation(program, name)
        uClip = at("uClip")
        uEye = at("uEye")
        uColorFactor = at("uColorFactor")
        uMetalRoughFactor = at("uMetalRoughFactor")
        GLES30.glUseProgram(program)
        GLES30.glUniform1i(at("uColor"), 0)
        GLES30.glUniform1i(at("uMetalRough"), 1)
        parts = thing.parts.map { part(it) }
        check(GLES30.glGetError() == GLES30.GL_NO_ERROR) { "the GPU has no room for it" }
    }

    private fun part(p: GlbPart): Part {
        val array = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]
        GLES30.glBindVertexArray(array)
        fun buffer(target: Int, data: ByteBuffer) {
            GLES30.glBindBuffer(target, IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0])
            GLES30.glBufferData(target, data.remaining(), data, GLES30.GL_STATIC_DRAW)
        }
        listOf(p.positions to 3, p.normals to 3, p.uvs to 2).forEachIndexed { i, (data, n) ->
            if (data == null) return@forEachIndexed
            buffer(GLES30.GL_ARRAY_BUFFER, data)
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, n, GLES30.GL_FLOAT, false, 0, 0)
        }
        buffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, p.indices)
        GLES30.glBindVertexArray(0)
        return Part(
            array, p.count, if (p.wideIndices) GLES30.GL_UNSIGNED_INT else GLES30.GL_UNSIGNED_SHORT,
            texture(p.material.color, GLES30.GL_SRGB8_ALPHA8), texture(p.material.metalRough, GLES30.GL_RGBA8), p.material,
        )
    }

    /** ⚠ Decoded without premultiplying: the colours under see-through places are the object's own. A picture wider than [MAX_TEXTURE] is halved. */
    private fun texture(data: ByteBuffer?, format: Int): Int {
        var width = 1
        var height = 1
        val pixels: ByteBuffer
        if (data == null) {
            pixels = ByteBuffer.allocateDirect(4).put(ByteArray(4) { -1 })
        } else {
            val bytes = ByteArray(data.remaining()).also { data.duplicate().get(it) }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var by = 1
            while (maxOf(o.outWidth, o.outHeight) / by > MAX_TEXTURE) by *= 2
            val how = BitmapFactory.Options().apply { inSampleSize = by; inPremultiplied = false; inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val b = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, how)) { "a texture cannot be read" }
            width = b.width
            height = b.height
            pixels = ByteBuffer.allocateDirect(b.byteCount).order(ByteOrder.nativeOrder())
            b.copyPixelsToBuffer(pixels)
            b.recycle()
        }
        pixels.rewind()
        val t = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, format, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        return t
    }

    /** The object seen by [look] on nothing: every pixel beside it stays see-through. */
    fun draw(width: Int, height: Int, look: ObjectLook) {
        val camera = ObjectCamera(thing.middle, thing.halfHeight, thing.reach, look, width.toFloat() / height)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uClip, 1, false, camera.clip, 0)
        GLES30.glUniform3fv(uEye, 1, camera.eye, 0)
        for (p in parts) {
            GLES30.glUniform3fv(uColorFactor, 1, p.material.colorFactor, 0)
            GLES30.glUniform2f(uMetalRoughFactor, p.material.metal, p.material.rough)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, p.color)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, p.metalRough)
            GLES30.glBindVertexArray(p.points)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, p.count, p.type, 0)
        }
        GLES30.glBindVertexArray(0)
    }

    private companion object {
        const val MAX_TEXTURE = 2048
    }
}
