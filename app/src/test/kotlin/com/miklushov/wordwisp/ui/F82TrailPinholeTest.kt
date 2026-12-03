package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F82TrailPinholeTest {
    @Test fun settledHolesHoldADiscOfEightUnits() = checkSettledHoles(heldOut = false)

    @Test fun heldOutSettledHolesHoldADiscOfEightUnits() = checkSettledHoles(heldOut = true)

    private fun checkSettledHoles(heldOut: Boolean) {
        val suite = if (heldOut) "held-out" else "reference"
        val pngDir = if (heldOut) null else System.getenv("F82_HOLE_PNG_DIR")?.let(::File)
        val bands = IntArray(4)
        var checked = 0
        var failed = 0
        var seed = 0x82C011
        fun draw(bound: Int): Int {
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            return (seed ushr 1) % bound
        }
        for (letters in listOf("струя", "строки", "строчки", "листопад")) {
            val slots = letters.indices.toList()
            val half = slots.size / 2
            val interleaved = List(2 * half) { i -> i / 2 + if (i % 2 == 1) half else 0 } + slots.drop(2 * half)
            val lengths = 3..slots.size
            val reference = listOf(slots, interleaved).flatMap { order -> lengths.map(order::take) }
            val routes = if (!heldOut) reference else buildList {
                val seen = reference.toMutableSet()
                repeat(60) { index ->
                    val length = lengths.first + index % lengths.count()
                    while (true) {
                        val available = slots.toMutableList()
                        val route = List(length) { available.removeAt(draw(available.size)) }
                        if (seen.add(route)) {
                            add(route)
                            break
                        }
                    }
                }
            }
            try {
                F80TrailContinuityTest().play(letters) { trace ->
                    val touch = if (heldOut) HeldOutTouch(trace, slots) else null
                    for (route in routes) {
                        val path = if (touch != null) touch.settle(route) else {
                            trace.select(route)
                            val angle = 2 * PI * route.last() / slots.size
                            trace.at(Offset(sin(angle).toFloat(), -cos(angle).toFloat()) * 96f)
                            val tip = F56WheelPath.latest().last { it.kind == "disc" }
                            trace.at(trace.units(Offset(tip.x, tip.y))).path
                        }
                        val label = if (heldOut) suite else "${slots.size}-${route.joinToString("")}"
                        val holes = checkHoles(path, trace.unit, label, pngDir) { radius ->
                            bands[when {
                                radius <= 2f -> 0
                                radius < LIMIT - PRECISION -> 1
                                radius <= 12f -> 2
                                else -> 3
                            }]++
                        }
                        if (holes.small > 0) failed++
                        checked++
                        if (touch != null) touch.up() else trace.up()
                    }
                }
            } catch (error: AssertionError) {
                if (!heldOut) throw error
                throw heldOutFailure(slots.size, checked, error)
            } catch (error: Exception) {
                if (!heldOut) throw error
                throw heldOutFailure(slots.size, checked, error)
            }
        }
        assertEquals(if (heldOut) 240 else 36, checked)
        val summary = "F82 $suite: $failed/$checked selections fail, hole bands <=2, (2,8), [8,12], >12: ${bands.toList()}"
        println(summary)
        assertTrue(summary, failed == 0)
    }

    // Fixture failures can contain touch coordinates, so keep only the error type and stack location.
    private fun heldOutFailure(wheelSize: Int, checked: Int, error: Throwable) = AssertionError(
        "F82 held-out measurement failed on the $wheelSize-letter wheel after $checked selections " +
            "(${error.javaClass.simpleName} at ${error.stackTrace.firstOrNull { it.className.startsWith(javaClass.name) }})",
    )

    private class HeldOutTouch(trace: F80TrailContinuityTest.Trace, slots: List<Int>) {
        private val ui = trace.javaClass.getDeclaredField("ui").apply { isAccessible = true }.get(trace) as ComposeUiTest
        private val wheel = ui.motionTag("wheel")
        private val bounds = wheel.fetchSemanticsNode().boundsInRoot
        private val glyphs = slots.map { ui.motionTag("letter:$it") }
        private val points = glyphs.map { it.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }

        fun settle(route: List<Int>): Path {
            wheel.performTouchInput { down(points[route.first()]) }
            for (slot in route.drop(1)) {
                // A radial move avoids accidentally selecting an intervening letter on a direct chord.
                wheel.performTouchInput {
                    moveTo(center)
                    moveTo(points[slot])
                }
            }
            ui.mainClock.advanceTimeBy(400)
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            val tip = ui.runOnUiThread { F56WheelPath.latest().last { it.kind == "disc" } }
            wheel.performTouchInput { moveTo(Offset(tip.x, tip.y)) }
            ui.mainClock.advanceTimeBy(400)
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            val discs = ui.runOnUiThread { F56WheelPath.latest().filter { it.kind == "disc" } }
            assertEquals(route.sorted(), glyphs.indices.filter {
                glyphs[it].fetchSemanticsNode().config[SemanticsProperties.Selected]
            })
            assertEquals(route, discs.map { disc ->
                points.indices.minBy { (points[it] - Offset(disc.x, disc.y)).getDistanceSquared() }
            })
            return ui.runOnUiThread { checkNotNull(F56WheelPath.latestPath()) }
        }

        fun up() {
            wheel.performTouchInput { up() }
            ui.mainClock.advanceTimeBy(600)
        }
    }

    @Test fun injectedHolesBelowEightUnitsFailAndEightPasses() {
        for (radius in listOf(1f, 5f, 7.5f, 8f, 10f)) {
            val path = Path().apply {
                addCircle(0f, 0f, 20f, Path.Direction.CW)
                addCircle(.035f, .07f, radius, Path.Direction.CCW)
            }
            val measured = checkHoles(path, 1f, "control-$radius") { inradius ->
                assertTrue("Injected radius ${radius}u measured as ${inradius}u", kotlin.math.abs(inradius - radius) < PRECISION)
            }
            assertEquals("Injected radius ${radius}u", Holes(1, if (radius < LIMIT) 1 else 0), measured)
        }
    }

    private companion object {
        // The owner accepts a hole of radius 8. The pixel grid measures it up to PRECISION smaller.
        const val LIMIT = 8f
        const val PRECISION = .15f
    }

    private data class Holes(val total: Int, val small: Int)

    private fun checkHoles(
        path: Path, unit: Float, frame: String, pngDir: File? = null, recordRadius: (Float) -> Unit,
    ): Holes {
        val samples = 8
        val scale = samples / unit
        val bounds = RectF()
        path.computeBounds(bounds, true)
        check(!bounds.isEmpty && listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all(Float::isFinite))
        val width = ceil(bounds.width() * scale).toInt() + 4
        val height = ceil(bounds.height() * scale).toInt() + 4
        fun draw(w: Int, h: Int, transform: Canvas.() -> Unit): Bitmap =
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply {
                    transform()
                    drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG))
                }
            }

        val bitmap = draw(width, height) {
            translate(2f, 2f)
            scale(scale, scale)
            translate(-bounds.left, -bounds.top)
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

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
        // Horizontal distance to the closest occupied square, in half pixels.
        val horizontal = lazy {
            IntArray(pixels.size).also { distances ->
                for (y in 0 until height) {
                    val row = y * width
                    var ink = -width
                    for (x in 0 until width) {
                        if (!background[row + x]) ink = x
                        distances[row + x] = (2 * (x - ink) - 1).coerceAtLeast(0)
                    }
                    ink = 2 * width
                    for (x in width - 1 downTo 0) {
                        if (!background[row + x]) ink = x
                        distances[row + x] = minOf(distances[row + x], (2 * (ink - x) - 1).coerceAtLeast(0))
                    }
                }
            }
        }
        fun inradius(size: Int): Float {
            val distances = horizontal.value
            var largest = 0
            for (k in 0 until size) {
                val i = queue[k]
                var nearest = distances[i] * distances[i]
                var dy = 1
                while (nearest > largest) {
                    val vertical = (2 * dy - 1) * (2 * dy - 1)
                    if (vertical >= nearest) break
                    val above = i - dy * width
                    val below = i + dy * width
                    if (above >= 0) nearest = minOf(nearest, vertical + distances[above] * distances[above])
                    if (below < distances.size) nearest = minOf(nearest, vertical + distances[below] * distances[below])
                    dy++
                }
                largest = maxOf(largest, nearest)
            }
            return sqrt(largest.toFloat()) / (2 * samples)
        }

        val phoneScale = 2.6f / unit
        // Use the wheel's pixel grid and crop by whole pixels to preserve the sampling phase.
        val phoneX = floor(bounds.left * phoneScale).toInt() - 2
        val phoneY = floor(bounds.top * phoneScale).toInt() - 2
        val phoneWidth = ceil(bounds.right * phoneScale).toInt() + 2 - phoneX
        val phoneHeight = ceil(bounds.bottom * phoneScale).toInt() + 2 - phoneY
        val phone = lazy {
            draw(phoneWidth, phoneHeight) {
                translate(-phoneX.toFloat(), -phoneY.toFloat())
                scale(phoneScale, phoneScale)
            }
        }
        val phonePixels = lazy {
            IntArray(phoneWidth * phoneHeight).also {
                phone.value.getPixels(it, 0, phoneWidth, 0, 0, phoneWidth, phoneHeight)
            }
        }
        fun phoneLeft(x: Int) = bounds.left * phoneScale + (x - 2) * (2.6f / samples) - phoneX
        fun phoneTop(y: Int) = bounds.top * phoneScale + (y - 2) * (2.6f / samples) - phoneY

        var total = 0
        var small = 0
        try {
            for (i in remaining.indices) {
                if (!remaining[i]) continue
                val size = flood(i)
                total++
                val radiusUnits = inradius(size)
                val undersized = radiusUnits < LIMIT - PRECISION
                if (undersized) small++
                recordRadius(radiusUnits)

                var alpha = 255
                var left = width
                var top = height
                var right = 0
                var bottom = 0
                val phoneInk = phonePixels.value
                for (k in 0 until size) {
                    val x = queue[k] % width
                    val y = queue[k] / width
                    left = minOf(left, x)
                    top = minOf(top, y)
                    right = maxOf(right, x + 1)
                    bottom = maxOf(bottom, y + 1)
                    // A phone pixel samples this hole if its footprint overlaps a fine hole pixel.
                    for (py in floor(phoneTop(y)).toInt() until ceil(phoneTop(y + 1)).toInt()) {
                        for (px in floor(phoneLeft(x)).toInt() until ceil(phoneLeft(x + 1)).toInt()) {
                            alpha = minOf(alpha, phoneInk[py * phoneWidth + px].ushr(24))
                        }
                    }
                }
                val name = "$frame-h$total"
                val area = size.toDouble() / (samples * samples)
                println(String.format(Locale.ROOT, "F82 %s area=%.4f u² radius=%.4f u phoneAlpha=%d/255 %s",
                    name, area, radiusUnits, alpha, if (undersized) "under 8u" else "pass"))
                if (pngDir != null) {
                    check(pngDir.mkdirs() || pngDir.isDirectory)
                    saveCrop(bitmap, File(pngDir, "$name-8.png"), left, top, right, bottom, 3 * samples)
                    saveCrop(phone.value, File(pngDir, "$name-2.6.png"),
                        floor(phoneLeft(left)).toInt(), floor(phoneTop(top)).toInt(),
                        ceil(phoneLeft(right)).toInt(), ceil(phoneTop(bottom)).toInt(), 8)
                }
            }
        } finally {
            bitmap.recycle()
            if (phone.isInitialized()) phone.value.recycle()
        }
        return Holes(total, small)
    }

    private fun saveCrop(bitmap: Bitmap, file: File, left: Int, top: Int, right: Int, bottom: Int, pad: Int) {
        val x = (left - pad).coerceAtLeast(0)
        val y = (top - pad).coerceAtLeast(0)
        val crop = Bitmap.createBitmap(bitmap, x, y,
            (right + pad).coerceAtMost(bitmap.width) - x, (bottom + pad).coerceAtMost(bitmap.height) - y)
        try {
            file.outputStream().use { check(crop.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }
}
