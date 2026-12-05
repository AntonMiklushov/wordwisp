package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class D19BloomVarietyTest {
    @Test fun englishBloomKeepsGridExclusionsAndWheelVarietyAcrossSeedBlocks() {
        val forbidden = forms() + crude("en") + never("en") + gridWords("insult-en.txt")
        val blocks = bloomWheelBlocks(shippedEngine(), listOf(0L, 50L, 100L, 150L), forbidden)
        val leaks = blocks.flatMap { it.leaks.entries }
        val averages = blocks.associate { it.firstSeed to it.repeats / 50.0 }
        val ordered = averages.values.sorted()
        val median = (ordered[1] + ordered[2]) / 2
        val wholeWheelCounts = blocks.associate { it.firstSeed to it.wholeWheelStages }
        val wholeWheelShare = wholeWheelCounts.values.average() / 3000
        println("English Bloom repeat averages by first seed: $averages, median $median")
        println("English Bloom whole-wheel stages by first seed (out of 3000): $wholeWheelCounts, share $wholeWheelShare")
        val repeatLimit = 2.5
        // 0.6.5's lowest block (seeds 150–199) had 281 whole-wheel stages.
        val wholeWheelFloor = 281 / 3000.0
        val failures = listOfNotNull(
            "excluded words at their first placement: $leaks".takeIf { leaks.isNotEmpty() },
            "median $median repeats per run exceeds $repeatLimit (blocks $averages)".takeIf { median > repeatLimit },
            "whole-wheel share $wholeWheelShare below $wholeWheelFloor (block counts $wholeWheelCounts)"
                .takeIf { wholeWheelShare < wholeWheelFloor },
        )
        assertTrue("English Bloom: ${failures.joinToString("; ")}", failures.isEmpty())
    }
}

internal data class BloomWheelBlock(val firstSeed: Long, val repeats: Int, val wholeWheelStages: Int, val leaks: Map<String, String>)

internal fun bloomWheelBlocks(engine: Engine, starts: List<Long>, forbidden: Set<String>): List<BloomWheelBlock> =
    starts.map { first ->
        val leaks = linkedMapOf<String, String>()
        var repeats = 0
        var wholeWheelStages = 0
        for (seed in first until first + 50) {
            val wheels = mutableSetOf<String>()
            var stage = engine.bloomStart(seed)
            repeat(60) { index ->
                val wheel = letterKey(stage.wheel)
                if (!wheels.add(wheel)) repeats++
                if (stage.words.any { it.word.length == wheel.length && letterKey(it.word) == wheel }) wholeWheelStages++
                for ((word) in stage.words) {
                    if (word in forbidden) leaks.putIfAbsent(word, "seed $seed stage ${stage.stage} ${stage.kind}")
                }
                if (index < 59) stage = engine.bloomNext(seed, stage)
            }
        }
        BloomWheelBlock(first, repeats, wholeWheelStages, leaks)
    }
