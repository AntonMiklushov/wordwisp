package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Tier
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w411dp-h891dp-port-notnight-xxhdpi")
class F163SliderJoinOracleTest {
    @Test fun heldSliderContourTurnsAtMost35DegreesWithin4Dp() = withHeldSlider { easy, _, frameAt ->
        val failures = (12..60 step 2).toList().plus(105).mapNotNull { distance ->
            val target = easy + distance * sliderTestScale
            val frame = frameAt(target)
            val (top, bottom) = try {
                frame.maxContourTurns(target)
            } finally {
                frame.recycle()
            }
            if (maxOf(top, bottom) > 35) {
                "${distance}dp from Easy (top ${top.roundToInt()}°, bottom ${bottom.roundToInt()}°)"
            } else null
        }
        assertTrue("Turns over 35° within 4dp at ${failures.joinToString()}", failures.isEmpty())
    }

    private fun Bitmap.maxContourTurns(target: Float): Pair<Double, Double> {
        val accent = getPixel(target.roundToInt(), 10 * sliderTestScale)
        val background = getPixel(width - 1, 10 * sliderTestScale)
        val tolerance = rgbDistance(accent, background) / 4
        check(tolerance > 0)
        fun edge(x: Int, rows: IntProgression) =
            rows.firstOrNull { rgbDistance(getPixel(x, it), accent) <= tolerance } ?: -1
        fun turns(rows: IntProgression): Double {
            val edges = IntArray(width) { edge(it, rows) }
            val span = 2 * sliderTestScale
            // Keep both 2 dp secants clear of the first and last 3 dp of the rounded ends.
            val margin = span + 3 * sliderTestScale
            val start = edges.indexOfFirst { it >= 0 } + margin
            val end = edges.indexOfLast { it >= 0 } - margin
            check(start <= end) { "No contour to measure at x=$target" }
            return (start..end).maxOf { x ->
                val left = edges[x - span]
                val mid = edges[x]
                val right = edges[x + span]
                check(minOf(left, mid, right) >= 0) { "Missing contour at x=$x" }
                val before = atan((mid - left).toDouble() / span)
                val after = atan((right - mid).toDouble() / span)
                Math.toDegrees(abs(after - before))
            }
        }
        return turns(0 until height / 2) to turns(height - 1 downTo height / 2)
    }

    private fun rgbDistance(a: Int, b: Int): Int {
        val r = Color.red(a) - Color.red(b)
        val g = Color.green(a) - Color.green(b)
        val blue = Color.blue(a) - Color.blue(b)
        return r * r + g * g + blue * blue
    }
}

internal const val sliderTestScale = 3

@OptIn(ExperimentalTestApi::class)
internal fun withHeldSlider(checkFrames: (easy: Float, step: Float, frameAt: (Float) -> Bitmap) -> Unit) =
    runAndroidComposeUiTest<ComponentActivity> {
        val position = Animatable(0f)
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "light", sound = false, haptics = false)) {
                val palette = rememberPalette()
                Box(Modifier.fillMaxWidth().background(palette.bg)) {
                    DifficultySlider(Tier.EASY, position, palette, false, Modifier) {}
                }
            }
        }
        assertEquals(sliderTestScale.toFloat(), with(density) { 1.dp.toPx() }, 0f)
        val slider = onNodeWithTag("difficulty")
        val canvasHeight = 56 * sliderTestScale
        val easy = 24f * sliderTestScale
        val step = (slider.fetchSemanticsNode().size.width - 2 * easy) / Tier.entries.lastIndex
        slider.performTouchInput {
            val y = height - canvasHeight / 2f
            down(Offset(easy + step, y))
            moveTo(Offset(easy, y))
        }
        try {
            checkFrames(easy, step) { target ->
                slider.performTouchInput { moveTo(Offset(target, height - canvasHeight / 2f)) }
                val node = slider.captureToImage().asAndroidBitmap()
                runOnIdle { assertEquals("Held thumb x", target, easy + position.value * step, .1f) }
                Bitmap.createBitmap(node, 0, node.height - canvasHeight, node.width, canvasHeight).also {
                    node.recycle()
                }
            }
        } finally {
            slider.performTouchInput { up() }
        }
    }
