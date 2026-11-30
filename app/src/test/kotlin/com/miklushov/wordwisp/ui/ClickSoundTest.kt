package com.miklushov.wordwisp.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Owner, 2026-11-30: clicks are too long and muffled ("like stepping in snow"); make them closer to
// GrapheneOS: short, crisp ticks with their energy in the low kHz, not a low thump.
class ClickSoundTest {
    private val rate = 48_000
    private val synthesize = Class.forName("com.miklushov.wordwisp.ui.FeedbackKt")
        .getDeclaredMethod("synthesize", Beat::class.java, Int::class.javaPrimitiveType)
        .apply { isAccessible = true }

    private fun pcm(beat: Beat, index: Int = 0) = (synthesize.invoke(null, beat, index) as ShortArray)
        .map { it / 32768.0 }

    /** Milliseconds from the first sample to the last sample within 40 dB of the peak. */
    private fun audibleMs(x: List<Double>): Double {
        val peak = x.maxOf(::abs)
        val first = x.indexOfFirst { abs(it) >= peak * .01 }
        val last = x.indexOfLast { abs(it) >= peak * .01 }
        return (last - first + 1) * 1000.0 / rate
    }

    /** Energy-weighted mean frequency and the share of energy below 400 Hz (DFT at 50 Hz steps). */
    private fun spectrum(x: List<Double>): Pair<Double, Double> {
        val window = x.take(rate / 20)
        val bins = (50..12_000 step 50).map { f ->
            var re = 0.0; var im = 0.0
            window.forEachIndexed { i, v -> val a = 2 * PI * f * i / rate; re += v * cos(a); im -= v * sin(a) }
            f to (re * re + im * im)
        }
        val total = bins.sumOf { it.second }
        return bins.sumOf { it.first * it.second } / total to bins.filter { it.first < 400 }.sumOf { it.second } / total
    }

    @Test fun taps() {
        val failures = mutableListOf<String>()
        for (beat in listOf(Beat.Select, Beat.Back, Beat.Found, Beat.Hidden, Beat.Shuffle, Beat.Hint)) {
            for (index in listOf(0, 4)) {
                val x = pcm(beat, index)
                val ms = audibleMs(x)
                val (centroid, low) = spectrum(x)
                if (ms > 20) failures += "$beat[$index] lasts ${"%.1f".format(ms)} ms (max 20)"
                if (centroid !in 1_200.0..4_500.0) failures += "$beat[$index] centroid ${centroid.toInt()} Hz (1200-4500)"
                if (low > .15) failures += "$beat[$index] has ${(low * 100).toInt()}% energy below 400 Hz (max 15%)"
                if (x.maxOf(::abs) < .05) failures += "$beat[$index] is nearly silent"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun sequences() {
        val limits = mapOf(Beat.Grid to 220, Beat.Bonus to 160, Beat.Miss to 60, Beat.Win to 700)
        val failures = limits.mapNotNull { (beat, max) ->
            val ms = audibleMs(pcm(beat))
            "$beat lasts ${"%.1f".format(ms)} ms (max $max)".takeIf { ms > max }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun pitchStepsStayDistinct() {
        val (low, _) = spectrum(pcm(Beat.Select, 0))
        val (high, _) = spectrum(pcm(Beat.Select, 7))
        assertTrue("Select centroid should rise with the letter index: $low -> $high", high > low * 1.08)
    }
}
