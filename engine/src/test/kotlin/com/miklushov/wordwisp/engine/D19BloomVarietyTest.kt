package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class D19BloomVarietyTest {
    @Test fun englishBloomKeepsGridExclusionsAndWheelVarietyAcrossSeedBlocks() {
        val forbidden = forms() + crude("en") + never("en") + gridWords("insult-en.txt")
        val blocks = bloomWheelBlocks(shippedEngine(), listOf(0L, 50L, 100L, 150L), forbidden)
        val leaks = blocks.flatMap { it.leaks.entries }
        val averages = blocks.associate { it.firstSeed to it.repeats / 50.0 }
        println("English Bloom 60-stage repeat averages by first seed: $averages")
        val ordered = averages.values.sorted()
        val median = (ordered[1] + ordered[2]) / 2
        // The largest mean over eight disjoint 0.6.5 blocks was 1.42, rounded up to 1.5.
        val repeatLimit = 1.5
        assertTrue("English Bloom excluded words at their first placement: $leaks; " +
            "60-stage repeat averages by first seed: $averages, median $median (limit $repeatLimit per run)",
            leaks.isEmpty() && median <= repeatLimit)
    }
}

internal data class BloomWheelBlock(val firstSeed: Long, val repeats: Int, val leaks: Map<String, String>)

internal fun bloomWheelBlocks(engine: Engine, starts: List<Long>, forbidden: Set<String>): List<BloomWheelBlock> =
    starts.map { first ->
        val leaks = linkedMapOf<String, String>()
        var repeats = 0
        for (seed in first until first + 50) {
            val wheels = mutableSetOf<String>()
            var stage = engine.bloomStart(seed)
            repeat(60) { index ->
                if (!wheels.add(letterKey(stage.wheel))) repeats++
                for ((word) in stage.words) {
                    if (word in forbidden) leaks.putIfAbsent(word, "seed $seed stage ${stage.stage} ${stage.kind}")
                }
                if (index < 59) stage = engine.bloomNext(seed, stage)
            }
        }
        BloomWheelBlock(first, repeats, leaks)
    }
