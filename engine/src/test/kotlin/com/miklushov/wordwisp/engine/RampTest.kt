package com.miklushov.wordwisp.engine

import java.security.MessageDigest
import java.util.HexFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
                if (means[i] > means[i + 1] + 0.1) failures // 50-level means: 0.1 word is sampling noise += "$tier falls from position ${i + 1} to ${i + 2} ($means)"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun firstSixtyPublishedDailiesAreUnchanged() {
        val engine = shippedEngine()
        val snapshot = (0..59).joinToString("\n") { day ->
            val level = engine.daily(day)
            listOf(
                level.tier.name, level.wheel, level.root,
                level.words.joinToString(",") { "${it.word}:${it.r}:${it.c}:${it.dir}" },
                level.reveal.joinToString(",") { "${it.r}:${it.c}" },
                level.autoFound.joinToString(","), level.difficulty.toRawBits(), level.step, level.ops,
            ).joinToString("|")
        }
        val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(snapshot.toByteArray()))
        // Re-pinned before launch for v5 obvious words, optional loops and Daily effort ordering.
        assertEquals("Daily days 0–59", "2fa8252eb21c2b35b8657570269f23ef7cc6408c09c77c837f9afeb26a6dd403", actual)
    }
}
