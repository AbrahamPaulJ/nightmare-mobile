package com.abrah.nightmare.pose

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.nio.FloatBuffer
import kotlin.math.exp

/**
 * ⭐⭐ Every PERSON in a picture, for DWPose to read one by one ([WholeBodyPose.people]): YOLOX (Megvii, Apache-2.0), the
 * detector DWPose's own code uses. GitHub #214: MoveNet's boxes missed the same people its skeletons did, so DWPose behind
 * them found the limbs and not the missing people.
 *
 * ⚠ The arithmetic is DWPose's `onnxdet.py` step for step: letterboxed from the TOP LEFT on grey 114, 0..255 with no
 * normalisation, boxes under 0.1 dropped, overlaps over 0.45 dropped, then only 0.3 and up kept.
 * ⚠⚠ In BGR, unlike DWPose itself: YOLOX was trained on `cv2.imread` pictures. Measured on 167 marked people (2026-12-24): this
 * file boxes 95 % in BGR and 89 % in RGB; DWPose's usual 207 MB one, fed RGB as its own code does, 92 %.
 */
internal object PersonFinder {

    /** ⚠ The export's fixed input edge. */
    const val DIM = 640

    private val STRIDES = intArrayOf(8, 16, 32)

    /** Floats per candidate: cx, cy, w, h, objectness, then 80 classes; class 0 is a person. */
    private const val WIDTH = 85
    private const val CANDIDATE = 0.1f
    private const val OVERLAP = 0.45f
    private const val KEEP = 0.3f

    /** One person's box in the picture's pixels, (x0, y0, x1, y1), and its score. */
    class Person(val box: FloatArray, val score: Float)

    /** ⚠ Blocking. */
    fun find(s: OrtSession, image: Bitmap): List<Person> {
        val scale = minOf(DIM.toFloat() / image.height, DIM.toFloat() / image.width)
        return OnnxTensor.createTensor(
            OrtEnvironment.getEnvironment(), tensorOf(image, scale), longArrayOf(1, 3, DIM.toLong(), DIM.toLong()),
        ).use { input ->
            s.run(mapOf(s.inputNames.first() to input)).use { r -> decode((r.get(0) as OnnxTensor).floatBuffer, scale) }
        }
    }

    internal fun tensorOf(image: Bitmap, scale: Float): FloatBuffer {
        val dst = Bitmap.createBitmap(DIM, DIM, Bitmap.Config.ARGB_8888)
        Canvas(dst).apply {
            drawColor(Color.rgb(114, 114, 114))
            val w = (image.width * scale).toInt().coerceAtLeast(1)
            val h = (image.height * scale).toInt().coerceAtLeast(1)
            drawBitmap(image, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val n = DIM * DIM
        val px = IntArray(n).also { dst.getPixels(it, 0, DIM, 0, 0, DIM, DIM) }
        dst.recycle()
        val buf = FloatBuffer.allocate(3 * n)
        for (ch in 0 until 3) {
            val shift = 8 * ch
            for (p in px) buf.put(((p shr shift) and 0xFF).toFloat())
        }
        buf.rewind()
        return buf
    }

    /** ⚠ Pure: the raw grid into boxes, best first. [scale] is the letterbox's, so the boxes are in the picture's pixels. */
    internal fun decode(out: FloatBuffer, scale: Float): List<Person> {
        val found = ArrayList<Person>()
        var row = 0
        for (stride in STRIDES) {
            val cells = DIM / stride
            for (y in 0 until cells) for (x in 0 until cells) {
                val o = row++ * WIDTH
                // ⚠ `multiclass_nms` drops overlaps per class, so only the person class is looked at here.
                val score = out.get(o + 4) * out.get(o + 5)
                if (score <= CANDIDATE) continue
                val cx = (out.get(o) + x) * stride
                val cy = (out.get(o + 1) + y) * stride
                val w = exp(out.get(o + 2)) * stride
                val h = exp(out.get(o + 3)) * stride
                found += Person(
                    floatArrayOf((cx - w / 2) / scale, (cy - h / 2) / scale, (cx + w / 2) / scale, (cy + h / 2) / scale), score,
                )
            }
        }
        return keepBest(found).filter { it.score > KEEP }
    }

    /** ⚠ Pure: greedy non-maximum suppression, best first. */
    internal fun keepBest(all: List<Person>): List<Person> {
        val kept = ArrayList<Person>()
        for (p in all.sortedByDescending { it.score }) if (kept.none { overlap(it.box, p.box) > OVERLAP }) kept += p
        return kept
    }

    private fun overlap(a: FloatArray, b: FloatArray): Float {
        val w = minOf(a[2], b[2]) - maxOf(a[0], b[0])
        val h = minOf(a[3], b[3]) - maxOf(a[1], b[1])
        if (w <= 0f || h <= 0f) return 0f
        val both = w * h
        return both / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - both)
    }
}
