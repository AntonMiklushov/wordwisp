package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Tier
import java.util.Locale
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

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w411dp-h891dp-port-notnight-xxhdpi")
class F166SliderContourOracleTest {
    @Test fun heldFillEdgesHaveNoSevereBreak() = withHeldSlider { easy, _, frameAt ->
        // Exclude +12 to +14 dp because the pre-existing Easy cap protrusion was ruled immaterial.
        // The 2 dp sweep includes +34 dp exactly.
        // Director ruling 2026-12-06: a severe-shape guard only. At the original 8 degrees in 4 px (3x)
        // this test fails at both ac80469 (+34 dp: 9.98/8.40) and a430d90 (22-60 dp: 9.21/10.04); that XML
        // is kept in .omnigent/070/evidence/m-fill/. A green run at 15 degrees does not show that the +34 dp
        // join F166 reported was fixed; it only rejects sharper breaks.
        val failures = (16..60 step 2).mapNotNull { distance ->
            val target = easy + distance * sliderTestScale
            val frame = frameAt(target)
            val (upper, lower) = try {
                frame.fillEdgeTurns(easy, target)
            } finally {
                frame.recycle()
            }
            if (maxOf(upper, lower) > 15.0) {
                "%d dp (upper %.2f°, lower %.2f°)".format(Locale.ROOT, distance, upper, lower)
            } else null
        }
        assertTrue("Fill edge turns over 15° in 4 px at ${failures.joinToString()}", failures.isEmpty())
    }

    @Test fun fillStartsWithinOnePixelOfTheTrackCap() = runAndroidComposeUiTest<ComponentActivity> {
        val position = Animatable(Tier.EXPERT.ordinal.toFloat())
        val reference = mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "light", sound = false, haptics = false)) {
                val palette = rememberPalette()
                val trackPalette = if (reference.value) palette.copy(accent = androidx.compose.ui.graphics.Color.Transparent) else palette
                Box(Modifier.fillMaxWidth().background(palette.bg)) {
                    DifficultySlider(Tier.EXPERT, position, trackPalette, false, Modifier) {}
                }
            }
        }
        assertEquals(sliderTestScale.toFloat(), with(density) { 1.dp.toPx() }, 0f)
        val slider = onNodeWithTag("difficulty")
        val canvasHeight = 56 * sliderTestScale
        val easy = 24f * sliderTestScale
        val expert = slider.fetchSemanticsNode().size.width - easy
        fun capture(): Bitmap {
            val node = slider.captureToImage().asAndroidBitmap()
            return Bitmap.createBitmap(node, 0, node.height - canvasHeight, node.width, canvasHeight).also { node.recycle() }
        }

        val track = capture()
        val failures = mutableListOf<String>()
        fun checkCap(label: String, target: Float) {
            val frame = capture()
            try {
                failures += frame.capFailures(track, label, target)
            } finally {
                frame.recycle()
            }
        }
        try {
            runOnIdle { reference.value = false }
            checkCap("Expert at rest", expert)
            slider.performTouchInput { down(Offset(expert, height - canvasHeight / 2f)) }
            try {
                for (distance in listOf(60, 105)) {
                    val target = easy + distance * sliderTestScale
                    slider.performTouchInput { moveTo(Offset(target, height - canvasHeight / 2f)) }
                    runOnIdle {
                        val thumb = easy + (expert - easy) * position.value / Tier.EXPERT.ordinal
                        assertEquals("Held thumb at +$distance dp", target, thumb, .1f)
                    }
                    checkCap("Held +$distance dp", target)
                }
            } finally {
                slider.performTouchInput { up() }
            }
        } finally {
            track.recycle()
        }
        assertTrue("Fill cap differs from track cap by over 1 px: ${failures.joinToString()}", failures.isEmpty())
    }

    private fun Bitmap.fillEdgeTurns(easy: Float, target: Float): Pair<Double, Double> {
        val center = height / 2
        val accent = accentAt(target)
        // Follow the fill into the knob, clear of the rounded tip and the center mark.
        val first = maxOf(easy.roundToInt() - 10 * sliderTestScale, target.roundToInt() - 29 * sliderTestScale)
        val last = target.roundToInt() - 14 * sliderTestScale
        val span = 2
        fun maxTurn(rows: IntRange): Double {
            val edges = DoubleArray(last - first + 1 + 2 * span) { i ->
                val x = first - span + i
                rows.sumOf { y -> coverage(getPixel(x, y), accent, getPixel(width - 33 * sliderTestScale, y)) }
            }
            return (span until edges.size - span).maxOf { i ->
                val before = atan((edges[i] - edges[i - span]) / span)
                val after = atan((edges[i + span] - edges[i]) / span)
                Math.toDegrees(abs(after - before))
            }
        }
        return maxTurn(0 until center - 7 * sliderTestScale) to maxTurn(center + 7 * sliderTestScale until height)
    }

    private fun Bitmap.capFailures(track: Bitmap, label: String, target: Float): List<String> {
        val center = height / 2
        val accent = accentAt(target)
        val surface = track.getPixel(width / 2, center)
        val background = track.getPixel(0, 0)
        return listOf(-10, 0, 10).mapNotNull { offset ->
            val y = center + offset * sliderTestScale
            val trackLeft = (0 until width).first { x -> coverage(track.getPixel(x, y), surface, background) >= .5 }
            val fillLeft = (0 until width).firstOrNull { x -> coverage(getPixel(x, y), accent, track.getPixel(x, y)) >= .5 }
            if (fillLeft == null || abs(fillLeft - trackLeft) > 1) {
                "$label at y=$offset dp (track x=$trackLeft, fill x=${fillLeft ?: "missing"})"
            } else null
        }
    }

    private fun Bitmap.accentAt(target: Float): Int = getPixel(target.roundToInt(), height / 2 - 18 * sliderTestScale)

    private fun coverage(pixel: Int, color: Int, ground: Int): Double {
        val red = Color.red(color) - Color.red(ground)
        val green = Color.green(color) - Color.green(ground)
        val blue = Color.blue(color) - Color.blue(ground)
        val contrast = red * red + green * green + blue * blue
        if (contrast == 0) return 0.0
        val projection = (Color.red(pixel) - Color.red(ground)) * red +
            (Color.green(pixel) - Color.green(ground)) * green +
            (Color.blue(pixel) - Color.blue(ground)) * blue
        return (projection.toDouble() / contrast).coerceIn(0.0, 1.0)
    }
}
