// Worker signature in com.miklushov.wordwisp.ui:
// internal fun tailEnd(tip: Offset, blob: Offset, reach: Float, used: List<Pair<Offset, Float>>, tailUnit: Float): Pair<Offset, Float>
// Pass the animated blob, the scale already multiplied by reach, and the selected discs other than the tip.
// Return the center and radius of the circle that will be drawn at the tail end.
package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F34TailTest {
    // С, Т, К, О around a four-letter wheel, with О as the tip.
    private val tip = Offset(0f, 100f)
    private val used = listOf(Offset.Zero to 25.5f, Offset(100f, 0f) to 25.5f, Offset(100f, 100f) to 25.5f)

    @Test fun tailClearsSelectedDiscsWhenTheFingerReturnsToAnEarlierLetter() {
        for ((center, _) in used.take(2)) assertClearance(center, reach = 1f)
        assertClearance(Offset.Zero, reach = .8f)
    }

    @Test fun tailClearsSelectedDiscsWhenTheFingerIsJustOutside() {
        assertClearance(Offset(0f, 32f), reach = 1f)
    }

    @Test fun tailKeepsItsUnclampedEndAwayFromSelectedDiscs() {
        val blob = Offset(0f, 268f)
        for (reach in listOf(.5f, 1f)) {
            val (end, radius) = tailEnd(tip, blob, reach, used, tailUnit = reach)
            assertEquals(tip + (blob - tip) * reach, end)
            assertTrue("The unobstructed tail must have a visible radius, got $radius", radius.isFinite() && radius > 0f)
        }
    }

    private fun assertClearance(blob: Offset, reach: Float) {
        val (end, radius) = tailEnd(tip, blob, reach, used, tailUnit = reach)
        assertTrue("The tail must have a visible radius, got $radius", radius.isFinite() && radius > 0f)
        for ((center, discRadius) in used) {
            val distance = (end - center).getDistance()
            val required = discRadius + radius
            // Allow subpixel float rounding at tangency.
            assertTrue("blob=$blob reach=$reach end=$end disc=$center: clearance $distance < $required",
                distance + .001f >= required)
        }
    }
}
