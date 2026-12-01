package com.miklushov.wordwisp.engine

import kotlin.math.ceil
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BloomV2Test {
    private val engine by lazy { shippedEngine() }
    private val tolerance = 1e-12

    @Test fun drainIsLogarithmic() {
        for (stage in 1..150) {
            assertEquals("Stage $stage drain per second", (1 + 2.5 * ln(stage.toDouble())) / 300,
                BloomRules.drainPerSecond(stage), tolerance)
        }
    }

    @Test fun gridRestorationIsPerLetterAfterTheFirst() {
        for (length in 3..8) {
            assertEquals("Grid length $length", minOf(1.0, 0.75 + 0.1 * (length - 3)), BloomRules.restore(length, false, 1), tolerance)
        }
    }

    @Test fun bonusRestorationIsHalfTheGridRate() {
        for (length in 3..8) {
            assertEquals("Bonus length $length", minOf(0.5, 0.375 + 0.05 * (length - 3)), BloomRules.restore(length, true, 1), tolerance)
        }
    }

    @Test fun runStartsWithHalfAHealthBar() {
        assertEquals("New run HP", 0.5, BloomRun.start(engine, 0, 0).hp, tolerance)
    }

    @Test fun runDrainsAtTheCurrentStagesRate() {
        val start = BloomRun.start(engine, 0, 0)
        val run = start.copy(stage = start.stage.copy(stage = 16), hp = 0.75)
        assertEquals("HP after five seconds at stage 16", 0.75 - 5 * (1 + 2.5 * ln(16.0)) / 300,
            run.advance(5_000).hp, tolerance)
    }

    @Test fun aWordPreviouslyFoundAsBonusRestoresGridHpWithoutScoringAgain() {
        val start = BloomRun.start(engine, 0, 0)
        val bonusStage = start.stage.copy(wheel = "eilv", words = listOf(Placed("live", 0, 0, 0)),
            added = listOf("live"))
        val (afterBonus, bonusEvent) = start.copy(stage = bonusStage, hp = 0.2).submit(engine, "evil", 0)
        assertEquals(Trace.Bonus, bonusEvent.trace)
        assertTrue("The bonus earns points", bonusEvent.points > 0)
        assertEquals("A repeated bonus earns no further HP or points",
            afterBonus to BloomEvent(Trace.Found, 0, false), afterBonus.submit(engine, "evil", 0))

        val gridStage = bonusStage.copy(stage = 2, wheel = "deilv",
            words = listOf(Placed("evil", 0, 1, 0), Placed("dive", -1, 3, 1)), added = listOf("evil", "dive"))
        val (afterGrid, gridEvent) = afterBonus.copy(stage = gridStage).submit(engine, "evil", 0)
        assertEquals(Trace.Grid(0), gridEvent.trace)
        assertFalse("The other slot is still open, so clear points cannot mask word points", gridEvent.cleared)
        assertEquals(setOf(0), afterGrid.solved)
        assertEquals(0, gridEvent.points)
        assertEquals(afterBonus.score, afterGrid.score)
        assertEquals("Previously bonused four-letter grid word HP gain", 0.375, afterGrid.hp - afterBonus.hp, tolerance)
        assertEquals("Four-letter bonus HP gain", 0.425, afterBonus.hp - 0.2, tolerance)
    }

    @Test fun bloomV2KeepsThePrereleaseGeneratorVersion() {
        assertEquals(1, GEN_VERSION)
    }

    @Test fun englishStagesMeetTheBloomV2Targets() = checkStages(shippedEngine())

    @Test fun russianStagesMeetTheBloomV2Targets() =
        checkStages(Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"), asset("ru/dailies.bin")))

    private fun checkStages(engine: Engine) {
        val added = Array(20) { mutableListOf<Int>() }
        val ops = mutableListOf<Int>()
        val violations = linkedMapOf<String, String>()
        var resets = 0
        var firstReset: String? = null
        for (seed in 0L until 50) {
            var previous: BloomStage? = null
            val seen = mutableSetOf<String>()
            for (number in 1..20) {
                val prior = previous
                val stage = if (prior == null) engine.bloomStart(seed) else engine.bloomNext(seed, prior)
                val where = "seed $seed stage $number"
                if (stage.kind == BloomKind.RESET) {
                    resets++
                    if (firstReset == null) firstReset = where
                }
                val words = stage.words.map { it.word }
                val retained = prior?.words.orEmpty().map { it.word }.toSet() - stage.dissolved.toSet()
                val introduced = words.filterNot { it in retained }
                if (introduced.toSet() != stage.added.toSet() || stage.added.size != introduced.size ||
                    words.size != words.toSet().size) {
                    violations.putIfAbsent("inconsistent grid additions", "$where grid adds $introduced, reports ${stage.added}")
                }
                for (word in introduced) {
                    if (!seen.add(word)) violations.putIfAbsent("reused word", "$where repeats $word")
                }
                if (stage.stage != number) {
                    violations.putIfAbsent("stage number", "$where got stage ${stage.stage}")
                }
                if (prior != null) {
                    val incoming = stage.wheel.toSet().filter { letter ->
                        stage.wheel.count { it == letter } > prior.wheel.count { it == letter }
                    }
                    if (introduced.none { word -> incoming.any { it in word } }) {
                        violations.putIfAbsent("new letter unused",
                            "$where ${prior.wheel} → ${stage.wheel}, added $introduced")
                    }
                }
                val max = if (number <= 5) 3 else 4
                // Swaps can fall back to one new word after the higher minimum is exhausted.
                if (introduced.size !in 1..max) {
                    violations.putIfAbsent("word count outside 1..$max", "$where adds $introduced")
                }
                added[number - 1] += introduced.size
                ops += stage.ops
                previous = stage
            }
        }

        // BLOOM.md §1.2 reports about 2.4, 2.9 and 3.4. Allow ±0.25 for the smaller bilingual sample.
        for ((stages, target) in listOf(1..5 to 2.4, 6..15 to 2.9, 16..20 to 3.4)) {
            val mean = stages.flatMap { added[it - 1] }.average()
            if (mean !in (target - 0.25)..(target + 0.25)) {
                violations["stages $stages mean"] = "$mean (expected $target ± 0.25)"
            }
        }
        // CONCEPT.md says "If no next stage fits, the run continues on a fresh board of unused words."
        if (resets * 200 > ops.size) {
            violations["fresh-board resets"] = "$resets of ${ops.size} (at most 0.5%, first at $firstReset)"
        }
        println("BloomV2 ${engine.language}: $resets/${ops.size} fresh-board resets")
        val p95 = ops.sorted()[ceil(ops.size * 0.95).toInt() - 1]
        // Round the highest measured band p95 (32.1k in BLOOM.md §1.2) up to the next thousand.
        if (p95 >= 33_000) violations["p95 operations"] = "$p95 (expected < 33000)"
        assertTrue("${engine.language}, 50 runs × 20 stages, p95 $p95 ops\n" +
            violations.entries.joinToString("\n") { "${it.key}: ${it.value}" }, violations.isEmpty())
    }
}
