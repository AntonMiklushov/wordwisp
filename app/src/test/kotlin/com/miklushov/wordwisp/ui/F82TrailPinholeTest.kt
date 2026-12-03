package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F82TrailPinholeTest {
    @Test fun settledHolesHoldAFourUnitDisc() {
        val failures = mutableListOf<String>()
        for (letters in listOf("струя", "строки", "строчки", "листопад")) {
            val slots = letters.indices.toList()
            val half = slots.size / 2
            val interleaved = List(slots.size) { i -> i / 2 + if (i % 2 == 1) half else 0 }
                .take(2 * half) + slots.drop(2 * half)
            F80TrailContinuityTest().play(letters) { trace ->
                for (order in listOf(slots, interleaved)) for (count in 3..slots.size) {
                    val route = order.take(count)
                    trace.select(route)
                    val angle = 2 * PI * route.last() / slots.size
                    trace.at(Offset(sin(angle).toFloat(), -cos(angle).toFloat()) * 96f)
                    // The hit targets have rounded layout coordinates. Use the drawn letter centre.
                    val tip = F56WheelPath.latest().last { it.kind == "disc" }
                    val frame = trace.at(trace.units(Offset(tip.x, tip.y)))
                    val holes = checkHoles(frame.path, trace.unit)
                    val label = "F82 ${slots.size} letters $route: ${holes.total} holes, ${holes.small} under 4u"
                    println(label)
                    if (holes.small > 0) failures += label
                    trace.up()
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun injectedOneUnitHoleFailsAndFiveUnitHolePasses() {
        for (radius in listOf(1f, 5f)) {
            val path = Path().apply {
                addCircle(0f, 0f, 20f, Path.Direction.CW)
                addCircle(.035f, .07f, radius, Path.Direction.CCW)
            }
            val measured = checkHoles(path, 1f)
            println("F82 injected radius ${radius}u: ${measured.total} holes, ${measured.small} under 4u")
            assertEquals("Injected radius ${radius}u", Holes(1, if (radius < 4f) 1 else 0), measured)
        }
    }

    private data class Holes(val total: Int, val small: Int)

    private fun checkHoles(path: Path, unit: Float): Holes {
        val samples = 8
        val scale = samples / unit
        val bounds = RectF()
        path.computeBounds(bounds, true)
        check(!bounds.isEmpty && listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all(Float::isFinite))
        val width = ceil(bounds.width() * scale).toInt() + 4
        val height = ceil(bounds.height() * scale).toInt() + 4
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        try {
            Canvas(bitmap).apply {
                translate(2f, 2f)
                scale(scale, scale)
                translate(-bounds.left, -bounds.top)
                drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG))
            }
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            bitmap.recycle()
        }

        val background = BooleanArray(pixels.size) { pixels[it].ushr(24) < 128 }
        check(background.any { !it }) { "Pinhole frame unmeasured: no trail ink" }
        val remaining = background.copyOf()
        val queue = IntArray(pixels.size)
        fun flood(start: Int): Int {
            var end = 0
            fun add(i: Int) {
                if (remaining[i]) {
                    remaining[i] = false
                    queue[end++] = i
                }
            }
            add(start)
            var next = 0
            while (next < end) {
                val i = queue[next++]
                if (i % width > 0) add(i - 1)
                if (i % width < width - 1) add(i + 1)
                if (i >= width) add(i - width)
                if (i < remaining.size - width) add(i + width)
            }
            return end
        }

        flood(0)
        val radius = 4 * samples
        // Test a Euclidean disc against the occupied pixel squares, row by row.
        val reach = IntArray(radius + 1) { dy ->
            (0..radius).last { dx ->
                val x = (dx - .5f).coerceAtLeast(0f)
                val y = (dy - .5f).coerceAtLeast(0f)
                x * x + y * y < radius * radius
            }
        }
        fun fits(i: Int): Boolean {
            val x = i % width
            val y = i / width
            if (x < radius || x + radius >= width || y < radius || y + radius >= height) return false
            if (!background[i - radius] || !background[i + radius] ||
                !background[i - radius * width] || !background[i + radius * width]) return false
            for (dy in -radius..radius) {
                val row = i + dy * width
                val dx = reach[kotlin.math.abs(dy)]
                if ((row - dx..row + dx).any { !background[it] }) return false
            }
            return true
        }
        var total = 0
        var small = 0
        for (i in remaining.indices) {
            if (!remaining[i]) continue
            val size = flood(i)
            total++
            if ((0 until size).none { fits(queue[it]) }) small++
        }
        return Holes(total, small)
    }
}
