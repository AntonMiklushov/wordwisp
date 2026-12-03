package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil

// Trace the half-alpha boundary of the actual fill, with ink on the positive normal side.
internal fun measureRenderedTrailTurns(
    raw: Path, label: String, span: Float, visit: (turn: Double, excess: Double, point: Offset) -> Unit,
): Int {
    val bounds = RectF()
    raw.computeBounds(bounds, true)
    check(!bounds.isEmpty && listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all(Float::isFinite)) {
        "$label unmeasured: invalid drawn bounds"
    }
    val scale = 32f / span
    val width = ceil(bounds.width() * scale).toInt() + 4
    val height = ceil(bounds.height() * scale).toInt() + 4
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
    val stride = bitmap.rowBytes
    val pixels = ByteArray(stride * height)
    try {
        Canvas(bitmap).apply {
            translate(2f, 2f)
            scale(scale, scale)
            translate(-bounds.left, -bounds.top)
            drawPath(raw, Paint(Paint.ANTI_ALIAS_FLAG))
        }
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(pixels))
    } finally {
        bitmap.recycle()
    }
    fun alpha(i: Int) = pixels[i].toInt() and 255
    fun ink(i: Int) = alpha(i) >= 128
    val next = mutableMapOf<Int, Int>()
    for (y in 0 until height - 1) for (x in 0 until width - 1) {
        val i = y * stride + x
        val topLeft = ink(i)
        val topRight = ink(i + 1)
        val bottomRight = ink(i + stride + 1)
        val bottomLeft = ink(i + stride)
        if (topLeft == topRight && topLeft == bottomRight && topLeft == bottomLeft) continue
        val corners = booleanArrayOf(topLeft, topRight, bottomRight, bottomLeft)
        val edges = intArrayOf(2 * i, 2 * (i + 1) + 1, 2 * (i + stride), 2 * i + 1)
        for (e in corners.indices) {
            if (!corners[e] || corners[(e + 1) % 4]) continue
            // In diagonal cells, keep the two ink corners separate.
            val end = (1..3).map { (e + 4 - it) % 4 }.first {
                !corners[it] && corners[(it + 1) % 4]
            }
            next[edges[e]] = edges[end]
        }
    }
    fun point(edge: Int): Offset {
        val i = edge / 2
        val vertical = edge % 2 == 1
        val a = alpha(i)
        val b = alpha(i + if (vertical) stride else 1)
        val fraction = (127.5f - a) / (b - a)
        return Offset(
            bounds.left + (i % stride - 1.5f + if (vertical) 0f else fraction) / scale,
            bounds.top + (i / stride - 1.5f + if (vertical) fraction else 0f) / scale,
        )
    }
    val outline = Path()
    while (next.isNotEmpty()) {
        val start = next.keys.first()
        val first = point(start)
        outline.moveTo(first.x, first.y)
        var edge = start
        do {
            edge = checkNotNull(next.remove(edge)) { "$label unmeasured: open raster contour" }
            val p = point(edge)
            outline.lineTo(p.x, p.y)
        } while (edge != start)
        outline.close()
    }

    // Chords average pixel stair-steps. Compare adjoining turns to distinguish corners from round holes.
    fun angle(a: Offset, b: Offset) = Math.toDegrees(atan2(a.x * b.y - a.y * b.x, a.x * b.x + a.y * b.y).toDouble())
    val measure = PathMeasure(outline, true)
    val xy = FloatArray(2)
    var checked = 0
    do {
        val length = measure.length
        if (length <= 0f) continue
        val step = minOf(span, length / 8)
        fun at(distance: Float): Offset {
            check(measure.getPosTan((distance + length) % length, xy, null)) { "$label unmeasured: no raster position" }
            return Offset(xy[0], xy[1])
        }
        var distance = 0f
        while (distance < length) {
            val p = at(distance)
            val a = at(distance - step)
            val b = at(distance + step)
            val incoming = p - a
            val outgoing = b - p
            val turn = angle(incoming, outgoing)
            val excess = abs(turn) - maxOf(abs(angle(a - at(distance - 2 * step), incoming)),
                abs(angle(outgoing, at(distance + 2 * step) - b)))
            visit(turn, excess, p)
            checked++
            distance += step / 4
        }
    } while (measure.nextContour())
    check(checked > 0) { "$label unmeasured: no rendered outline" }
    return checked
}
