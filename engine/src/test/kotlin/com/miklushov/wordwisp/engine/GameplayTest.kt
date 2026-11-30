package com.miklushov.wordwisp.engine

import java.io.DataInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameplayTest {
    @Test
    fun slursAndClippingsAreRejected() {
        val level = Level(Tier.MEDIUM, "boards", "boards", listOf(Placed("boards", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        val accepted = listOf("abo", "abos", "bro", "bros")
            .associateWith { engine.classify(level, it, emptySet()) }.filterValues { it != Trace.None }
        assertTrue("Expected rejected traces, got $accepted", accepted.isEmpty())
    }

    @Test
    fun allObviousLongWordsArePlaced() {
        assertNoFailures(coverage.mapNotNull { sample ->
            val missing = sample.missing.filter { it.length >= 5 }
            "$sample missing obvious 5+ words $missing".takeIf { missing.isNotEmpty() }
        })
    }

    @Test
    fun atLeastTwoThirdsOfObviousWordsArePlaced() {
        assertNoFailures(coverage.mapNotNull { sample ->
            val placed = sample.total - sample.missing.size
            "$sample placed $placed/${sample.total} obvious words".takeIf { 3 * placed < 2 * sample.total }
        })
    }

    @Test
    fun certifiedCyclesMeetMeasuredPoolSizes() {
        // Proposal R1 + measured Easy R2, rounded down to complete ramp cycles.
        val minimum = listOf(880, 495, 465, 795)
        val counts = Tier.entries.associateWith { tier -> regularCycle(tier).map(Level::root).toSet().size }
        assertTrue("Distinct roots $counts, expected at least $minimum in tier order",
            counts.values.zip(minimum).all { (actual, target) -> actual >= target })
    }

    @Test
    fun everyTierDeliversLevelsBelowItsOldLoopMinimum() {
        val failures = Tier.entries.mapNotNull { tier ->
            val oldMinimum = if (tier == Tier.EASY || tier == Tier.MEDIUM) 1 else 2
            val fewest = regularCycle(tier).minOf { level -> OracleGrid(level.words, level.root).loops }
            "$tier minimum $fewest, expected a level with fewer than $oldMinimum loops"
                .takeIf { fewest >= oldMinimum }
        }
        assertNoFailures(failures)
    }

    @Test
    fun mediumKeepsFullWheelGridWords() {
        val missing = (endless.getValue(Tier.MEDIUM) + regularCycle(Tier.MEDIUM)).filter { level ->
            level.words.none { letterKey(it.word) == letterKey(level.wheel) }
        }
        assertNoFailures(missing.map { "Medium wheel ${it.wheel} has no full-wheel grid word" })
    }

    @Test
    fun phaseThreeUsuallyTakesMoreEffortThanPhaseOne() {
        val rates = Tier.entries.associateWith { tier ->
            val levels = endless.getValue(tier)
            val early = (11 until 200 step 5).map { effort(levels[it]) }
            val late = (13 until 200 step 5).map { effort(levels[it]) }
            late.sumOf { peak -> early.count { peak > it } }.toDouble() / (early.size * late.size)
        }
        // Director ruling: the proposal measured .80 for Medium (target .85 missed); .80 is the bar for every tier.
        assertTrue("P(E phase 3 > E phase 1) $rates, expected >= 0.80 in each tier", rates.values.all { it >= 0.80 })
    }

    @Test
    fun secondDailyInEachWeekdayPairIsAtLeastAsHard() {
        val failures = (0 until 199).filter { it % 7 in listOf(0, 2, 4) }.mapNotNull { day ->
            val first = effort(engine.daily(day))
            val second = effort(engine.daily(day + 1))
            "days $day/${day + 1} have E $first/$second".takeIf { second < first }
        }
        assertNoFailures(failures)
    }

    @Test
    fun onboardingEffortStaysLowInEachTier() {
        // Director ruling: E <= 8 (proposal §2.6) is the Easy target; other tiers cannot reach it (Expert needs
        // 10+ slots), so their first ten levels stay at or below the tier's lower-quartile E over 200 levels.
        val failures = Tier.entries.mapNotNull { tier ->
            val levels = endless.getValue(tier)
            val efforts = levels.take(10).map(::effort)
            val bound = if (tier == Tier.EASY) 8 else levels.take(200).map(::effort).sorted()[50]
            "$tier levels 0..9 have E $efforts, expected all <= $bound".takeIf { efforts.any { it > bound } }
        }
        assertNoFailures(failures)
    }

    @Test
    fun bloomEightLetterMedianDepthIsAtMostTwenty() {
        val depths = bloom.depths.sorted()
        assertTrue("No eight-letter Bloom stages sampled", depths.isNotEmpty())
        val median = (depths[(depths.size - 1) / 2] + depths[depths.size / 2]) / 2.0
        assertTrue("Eight-letter Bloom median depth $median over ${depths.size} stages, expected <= 20", median <= 20)
    }

    @Test
    fun bloomNeverResetsInThirtyStages() = assertNoFailures(bloom.resets)

    private data class Coverage(val tier: Tier, val index: Int, val root: String, val total: Int, val missing: List<String>) {
        override fun toString() = "$tier[$index] ($root)"
    }

    private data class BloomSample(val depths: List<Int>, val resets: List<String>)

    private companion object {
        val engine by lazy { shippedEngine() }
        val endless by lazy { Tier.entries.associateWith { tier -> List(200) { engine.endless(tier, it) } } }
        val dictionary by lazy { shippedLexicon.values.groupBy { letterKey(it.word) } }
        val frequencyOrder = compareBy<String> { engine.wordRank(it).takeIf { rank -> rank > 0 } ?: Int.MAX_VALUE }
            .thenBy { it }

        val coverage by lazy {
            endless.flatMap { (tier, levels) ->
                levels.mapIndexed { index, level ->
                    val grid = level.words.map { it.word }.toSet()
                    val obvious = spell(level.wheel).filter { entry ->
                        val length = entry.word.length
                        val scowlCap = if (length == 3 || tier == Tier.EASY || tier == Tier.MEDIUM) 35 else 50
                        val rankCap = if (length >= 5) 12_000 else 5_000
                        'A' in entry.flags && entry.scowl <= scowlCap && engine.wordRank(entry.word) in 1..rankCap &&
                            (length >= 4 || tier != Tier.EXPERT)
                    }
                    Coverage(tier, index, level.root, obvious.size, obvious.map { it.word }.filterNot(grid::contains))
                }
            }
        }

        // The shipped table supplies only the cycle length. Count roots from delivered levels.
        val cycles by lazy {
            DataInputStream(asset("certified.bin").inputStream()).use { input ->
                input.expectHeader("WWCR")
                Tier.entries.associateWith {
                    input.readUnsignedShort().also { input.skipNBytes(3L * it) }
                }
            }
        }
        val regularCycles = mutableMapOf<Tier, List<Level>>()

        fun regularCycle(tier: Tier): List<Level> = regularCycles.getOrPut(tier) {
            val size = cycles.getValue(tier)
            List(size) { engine.endless(tier, size + it) }
        }

        fun spell(wheel: String): List<OracleEntry> {
            val keys = mutableSetOf("")
            for (letter in letterKey(wheel)) keys.addAll(keys.map { it + letter })
            return keys.flatMap { dictionary[it].orEmpty() }
        }

        // Proposal §2.1: work on one slot length at a time and stop after its last required word.
        fun effort(level: Level): Int {
            val automatic = level.autoFound.map { level.words[it].word }.toSet()
            val required = level.words.map { it.word }.filterNot(automatic::contains).toSet()
            val attempts = (spell(level.wheel).filter { 'B' in it.flags }.map { it.word } + required)
                .toSet().filterNot(automatic::contains).sortedWith(frequencyOrder).groupBy { it.length }
            return required.groupBy { it.length }.values.sumOf { slots ->
                attempts.getValue(slots.first().length).indexOfLast { it in slots } + 1
            }
        }

        val bloom by lazy {
            val depths = mutableListOf<Int>()
            val resets = mutableListOf<String>()
            for (seed in 0L until 50) {
                var previous = engine.bloomStart(seed)
                val found = previous.added.toMutableSet()
                repeat(29) {
                    val stage = engine.bloomNext(seed, previous)
                    if (stage.kind == BloomKind.RESET) resets += "seed $seed stage ${stage.stage} reset"
                    if (stage.wheel.length == 8) {
                        val letter = stage.wheel.firstOrNull { ch ->
                            stage.wheel.count { it == ch } > previous.wheel.count { it == ch }
                        }
                        val valid = (spell(stage.wheel).filter { 'B' in it.flags }.map { it.word } + stage.added)
                            .toSet().filterNot(found::contains).sortedWith(frequencyOrder)
                        val withLetter = valid.filter { letter == null || letter in it }
                        // Proposal §4.1 measures traces before the hardest added word.
                        depths += stage.added.maxOf { word ->
                            if (letter == null || letter in word) withLetter.indexOf(word) else valid.indexOf(word)
                        }
                    }
                    found += stage.added
                    previous = stage
                }
            }
            BloomSample(depths, resets)
        }

        fun assertNoFailures(failures: List<String>) {
            assertEquals(failures.take(4).joinToString("; "), 0, failures.size)
        }
    }
}
