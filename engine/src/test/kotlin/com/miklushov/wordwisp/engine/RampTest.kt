package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class RampTest {
    @Test
    fun endlessRampsWithinEachTier() {
        val engine = shippedEngine()
        val failures = mutableListOf<String>()
        for (tier in Tier.entries) {
            // FINAL §4.1
            val range = when (tier) {
                Tier.EASY -> 4..7
                Tier.MEDIUM -> 6..9
                Tier.HARD -> 8..11
                Tier.EXPERT -> 10..14
            }
            val totals = IntArray(5)
            for (index in 0..249) {
                val level = engine.endless(tier, index)
                val effective = level.words.indices.count { it !in level.autoFound }
                if (effective !in range) failures += "$tier[$index] has $effective effective words, expected $range"
                totals[index % 5] += effective
            }
            val means = totals.map { it / 50.0 }
            val earlyMean = means.take(4).average()
            println("$tier position means $means (positions 1–4 average $earlyMean)")
            if (means[4] <= earlyMean) failures += "$tier fifth position does not peak ($means)"
            for (i in 0..2) {
                // A tenth of a word is sampling noise over 50 levels.
                if (means[i] > means[i + 1] + 0.1) {
                    failures += "$tier falls from position ${i + 1} to ${i + 2} ($means)"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
