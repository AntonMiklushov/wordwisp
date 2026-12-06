package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w411dp-h891dp-port-notnight-xxhdpi")
class F164StopMarkOracleTest {
    @Test fun heldSliderKeepsStopMarksOffTheKnobRing() = withHeldSlider { easy, step, frameAt ->
        val failures = listOf("Medium", "Hard").mapIndexedNotNull { index, name ->
            val stop = easy + (index + 1) * step
            val counts = (-30..30 step 2).mapNotNull { offset ->
                val target = stop + offset * sliderTestScale
                val frame = frameAt(target)
                val pixels = try {
                    frame.stopPixelsOnKnob(stop, target)
                } finally {
                    frame.recycle()
                }
                if (pixels > 0) "${if (offset > 0) "+" else ""}${offset}dp=$pixels" else null
            }
            if (counts.isEmpty()) null else "$name ${counts.joinToString()}"
        }
        assertTrue(
            "Visible stop-mark pixels on the accent ring by held offset and pixel count:\n${failures.joinToString("\n")}",
            failures.isEmpty()
        )
    }

    private fun Bitmap.stopPixelsOnKnob(stop: Float, target: Float): Int {
        val center = height / 2
        val accent = getPixel(target.roundToInt(), center - 18 * sliderTestScale)
        val mark = 4 * sliderTestScale
        val outer = 27 * sliderTestScale - 1
        val inner = 12 * sliderTestScale + 1
        var visible = 0
        for (x in stop.roundToInt() - mark..stop.roundToInt() + mark) {
            for (y in center - mark..center + mark) {
                val dx = x + .5f - target
                val dy = y + .5f - center
                val radiusSquared = dx * dx + dy * dy
                val markDx = x + .5f - stop
                // Allow antialiasing on the dot and exclude the one-pixel bands at the two knob edges.
                // Within this ring the only overpaint near a stop is the dot, in either colour.
                if (radiusSquared < outer * outer && radiusSquared > inner * inner &&
                    markDx * markDx + dy * dy <= (mark + 1) * (mark + 1) && getPixel(x, y) != accent
                ) visible++
            }
        }
        return visible
    }
}
