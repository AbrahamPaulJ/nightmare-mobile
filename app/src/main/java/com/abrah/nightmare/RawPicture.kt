package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * ⭐ A finished picture as the backend's plain pixels (`output_format: raw`) in place of a PNG. Packing the PNG took the backend
 * 466 to 510 ms at 1024x1024 (S25, MOSS, 2026-12-18), and the app threw it away after decoding: what is saved or shared is
 * always a PNG made here from the bitmap ([ImageStore.png], [ImageSaver]), so nothing that reads a file is changed by this.
 *
 * ⚠ The bitmap must hold the pixels the PNG gave, bit for bit: a picture's id is their hash ([ImageStore]).
 */
object RawPicture {
    /**
     * ⚠ Above this the PNG is asked for as before: the pixels come as base64 text through one JSON line, held several
     * times over while it is read, so a 2048x2048 picture would need far more of the app's heap than its PNG does.
     */
    const val MAX_PIXELS = 1536 * 1536

    /** ⚠ Diagnostic: "png" in this file (`BackendProcess.readDiagnosticFile`'s folder) asks for the PNG again. */
    const val SWITCH_FILE = "nightmare-picture-route.txt"

    /** ⚠ Pure: the `output_format` to ask for. [wanted] is the caller's, [switch] the diagnostic file's text. */
    fun format(wanted: Boolean, width: Int, height: Int, switch: String?): String =
        if (wanted && width.toLong() * height <= MAX_PIXELS && !switch?.trim().equals("png", ignoreCase = true)) "raw" else "png"

    /** The picture in [px], [channels] bytes a pixel, or null when the size does not fit the bytes. */
    fun bitmap(px: ByteArray, width: Int, height: Int, channels: Int): Bitmap? {
        if (width <= 0 || height <= 0 || channels !in 3..4) return null
        if (px.size.toLong() != width.toLong() * height * channels) return null
        // ⚠ See-through pixels go through a PNG of our own, barely packed: the decoder multiplies colour by alpha with its
        // own rounding, and a bitmap filled by hand differs from it by one level here and there.
        if (channels == 4) return png(px, width, height).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val argb = IntArray(width * height)
        var at = 0
        for (i in argb.indices) {
            argb[i] = (0xFF shl 24) or ((px[at].toInt() and 0xFF) shl 16) or
                ((px[at + 1].toInt() and 0xFF) shl 8) or (px[at + 2].toInt() and 0xFF)
            at += 3
        }
        // ⚠ Opaque, as a PNG without alpha decodes: what is saved from it then has no alpha channel either.
        return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
    }

    /** ⚠ Pure: 3 or 4 channels as a valid PNG, unfiltered and at the fastest level. */
    internal fun png(px: ByteArray, width: Int, height: Int): ByteArray {
        val channels = px.size / (width * height)
        val out = ByteArrayOutputStream(px.size / 2 + 1024)
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk(out, "IHDR", int(width) + int(height) + byteArrayOf(8, if (channels == 4) 6 else 2, 0, 0, 0))
        val data = ByteArrayOutputStream(px.size / 2 + 1024)
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            DeflaterOutputStream(data, deflater, 64 * 1024).use { z ->
                val row = width * channels
                for (y in 0 until height) { z.write(0); z.write(px, y * row, row) }
            }
        } finally { deflater.end() }
        chunk(out, "IDAT", data.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun chunk(out: ByteArrayOutputStream, type: String, body: ByteArray) {
        val name = type.toByteArray(Charsets.US_ASCII)
        out.write(int(body.size)); out.write(name); out.write(body)
        out.write(int(CRC32().apply { update(name); update(body) }.value.toInt()))
    }
}
