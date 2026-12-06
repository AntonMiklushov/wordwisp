package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Tier
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F161SliderShapeOracleTest {
    @Test fun heldDragNearEasyAt360Dp() = checkSweep(360)
    @Test fun heldDragNearEasyAt411Dp() = checkSweep(411)

    @Test fun heldDragMidTrackControls() {
        for (width in listOf(360, 411)) {
            val distances = listOf(100, 125, 150)
            val failures = checkFrames(width, distances)
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
            println("${width}dp window: controls green at $distances dp from Easy")
        }
    }

    private fun checkSweep(width: Int) {
        val failures = checkFrames(width, (0..48).toList())
        assertTrue(
            failures.joinToString("\n", prefix = "${failures.size}/49 frames failed. First failure:\n"),
            failures.isEmpty()
        )
    }

    private fun checkFrames(windowWidth: Int, distances: List<Int>): List<String> {
        val failures = mutableListOf<String>()
        f101Window(F101Window(windowWidth, 844, 1f, "en")) { prefs ->
            check(prefs.edit().putString("theme", "light").commit())
            f101App(prefs)
            val slider = motionTag("difficulty")
            // The tagged slider includes the labels. The full-width canvas is its bottom 56 dp.
            val canvasHeight = with(density) { 56.dp.roundToPx() }
            val pxPerDp = with(density) { 1.dp.toPx() }
            assertEquals("The f101Window fixture uses mdpi", 1f, pxPerDp, 0f)
            fun canvas(): Bitmap {
                val node = slider.captureToImage().asAndroidBitmap()
                return Bitmap.createBitmap(node, 0, node.height - canvasHeight, node.width, canvasHeight)
            }
            f101SelectTier(Tier.EASY)
            val easy = canvas().thumbCentre()
            f101SelectTier(Tier.MEDIUM)
            val medium = canvas().thumbCentre()
            val stops = Tier.entries.indices.map { easy + it * (medium - easy) }
            slider.performTouchInput {
                val y = height - canvasHeight / 2f
                down(Offset(medium, y))
                moveTo(Offset(easy, y)) // Clear touch slop before sampling at Easy.
            }
            for (distance in distances) {
                val target = easy + distance
                slider.performTouchInput { moveTo(Offset(target, height - canvasHeight / 2f)) }
                val frame = canvas()
                val thumb = frame.thumbCentre()
                val label = "${windowWidth}dp window, ${distance}dp from Easy"
                assertEquals("$label: thumb follows held pointer", target, thumb, 1f)
                if (windowWidth == 411 && distance in listOf(0, 5, 10, 15, 20, 30, 44)) {
                    System.getenv("F161_EVIDENCE_DIR")?.let { path ->
                        File(path, "base-411dp-${distance}dp.png").outputStream().use {
                            check(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                }
                frame.firstOutlineFailure(thumb, stops)?.let { failures += "$label: $it" }
            }
        }
        return failures
    }

    private fun Bitmap.thumbCentre(): Float {
        // The light theme's dark thumb mark is the only near-black span of the centre row.
        val mark = (0 until width).filter { Color.green(getPixel(it, height / 2)) < 80 }
        assertTrue("Visible dark thumb mark", mark.isNotEmpty())
        return (mark.first() + mark.last() + 1) / 2f
    }

    private fun Bitmap.firstOutlineFailure(thumb: Float, stops: List<Float>): String? {
        val mid = height / 2
        // Sample solid fill above the thumb mark and bare track near the right.
        // Accept RGB distances up to half the accent-to-track distance for antialiasing.
        val accent = getPixel(thumb.roundToInt(), mid - 18)
        val track = getPixel(width - 36, mid + 8)
        val tolerance = rgbDistance(accent, track) / 4
        check(tolerance > 0) { "Distinct accent and track samples" }
        val passedStops = stops.filter { it <= thumb }
        var left = -1
        var previous = IntRange.EMPTY
        for (x in 0 until ceil(thumb - .5f).toInt()) {
            val ys = (0 until height).filter { y ->
                val px = x + .5f
                val dy = y + .5f - mid
                // Mask the overpainted marks with one pixel for antialiasing (mdpi).
                // No mask reaches the notch area, which starts 15 dp from the centre line.
                inMark(px - thumb, dy, 13) ||
                    passedStops.any { inMark(px - it, dy, 5) } ||
                    rgbDistance(getPixel(x, y), accent) <= tolerance
            }
            if (left < 0 && ys.isEmpty()) continue
            if (left < 0) left = x
            if (ys.isEmpty()) return "column $x has no accent between the left end and the thumb"
            val run = ys.first()..ys.last()
            if (ys.size != run.count()) {
                return "column $x has ${run.count() - ys.size} background pixels between contour rows $run"
            }
            if (!previous.isEmpty()) {
                if (run.count() < previous.count()) {
                    return "run height decreases from ${previous.count()} to ${run.count()} px at columns ${x - 1}–$x"
                }
                val top = abs(run.first - previous.first)
                val bottom = abs(run.last - previous.last)
                if (x - left > 3 && maxOf(top, bottom) > 2) {
                    return "edges move by $top/$bottom px at columns ${x - 1}–$x (limit 2 dp)"
                }
            }
            previous = run
        }
        return if (left < 0) "no accent pixels to the left of the thumb" else null
    }

    private fun inMark(dx: Float, dy: Float, radius: Int) = dx * dx + dy * dy <= radius * radius

    private fun rgbDistance(a: Int, b: Int): Int {
        val r = Color.red(a) - Color.red(b)
        val g = Color.green(a) - Color.green(b)
        val blue = Color.blue(a) - Color.blue(b)
        return r * r + g * g + blue * blue
    }
}
