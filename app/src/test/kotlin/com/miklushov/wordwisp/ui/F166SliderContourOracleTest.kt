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
import kotlin.math.abs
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
