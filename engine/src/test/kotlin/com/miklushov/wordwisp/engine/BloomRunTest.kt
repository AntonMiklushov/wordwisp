package com.miklushov.wordwisp.engine

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BloomRunTest {
    private val engine by lazy { shippedEngine() }
    private val start = 1_780_000_000_000L
    private val tolerance = 1e-12
    private val scoringRun by lazy { findBloomStart(engine, start, ::isScoringBoard) }

    @Test
    fun drainIncreasesLogarithmicallyWithStage() {
        assertEquals(1.0 / 300, BloomRules.drainPerSecond(1), tolerance)
        assertEquals((1 + 2.5 * ln(2.0)) / 300, BloomRules.drainPerSecond(2), tolerance)
        assertEquals((1 + 2.5 * ln(4.0)) / 300, BloomRules.drainPerSecond(4), tolerance)
    }

    @Test
    fun restorationIsPerLetterAndHalvedForBonus() {
        assertEquals(0.75, BloomRules.restore(3, bonus = false, stage = 1), tolerance)
        assertEquals(1.0, BloomRules.restore(8, bonus = false, stage = 1), tolerance)
        assertEquals(0.375, BloomRules.restore(3, bonus = true, stage = 1), tolerance)
        assertEquals(0.5, BloomRules.restore(8, bonus = true, stage = 1), tolerance)
    }

    @Test
    fun gridBasePointsUseTheLengthTable() {
        assertEquals(listOf(10, 25, 40, 55, 75, 95),
            (3..8).map { BloomRules.points(it, 0, 0.0, 1, bonus = false) })
    }

    @Test
    fun rarityUsesLogRankWithBothBounds() {
        for ((rank, points) in listOf(0 to 95, 100 to 95, 1_000 to 95, 10_000 to 125,
            100_000 to 150, 1_000_000 to 150)) {
            assertEquals("rank $rank", points, BloomRules.points(8, rank, 0.0, 1, bonus = false))
        }
    }

    @Test
    fun conceptScoringExamples() {
        assertEquals(25, BloomRules.points(4, 1_000, 0.0, 1, bonus = false))
        assertEquals(90, BloomRules.points(5, 5_000, 0.4, 4, bonus = false)) // 88.0655…
        assertEquals(460, BloomRules.points(8, 100_000, 0.6, 10, bonus = false)) // 462.08
    }

    @Test
    fun bonusPointsHalveBeforeRoundingAndIgnoreRarity() {
        assertEquals(15, BloomRules.points(4, 1_000, 0.0, 1, bonus = true)) // 12.5 rounds up
        assertEquals(145, BloomRules.points(8, 100_000, 0.6, 10, bonus = true)) // 144.4
    }

    @Test
    fun stageClearUsesStageAndHpWithHalfTiesUp() {
        assertEquals(0, BloomRules.stageClear(3, 0.0))
        assertEquals(20, BloomRules.stageClear(1, 1.0))
        assertEquals(35, BloomRules.stageClear(3, 0.62)) // 37.2
        assertEquals(40, BloomRules.stageClear(3, 0.625)) // 37.5
    }

    @Test
    fun startUsesEngineStageAndSuppliedTime() {
        assertEquals(freshRun(8), BloomRun.start(engine, 8, start))
    }

    @Test
    fun advanceDrainsAtTheCurrentStageAndDecaysFlowExponentially() {
        val initial = freshRun()
        val run = initial.copy(stage = engine.bloomNext(initial.seed, initial.stage), flow = 0.8)
        val rate = BloomRules.drainPerSecond(run.stage.stage)
        val afterTen = run.advance(start + 10_000)
        assertEquals(start + 10_000, afterTen.at)
        assertEquals(run.hp - 10 * rate, afterTen.hp, tolerance)
        assertEquals(0.8 * exp(-1.0), afterTen.flow, tolerance)
        assertNull(afterTen.ended)
        val afterTwenty = afterTen.advance(start + 20_000)
        assertEquals(run.hp - 20 * rate, afterTwenty.hp, tolerance)
        assertEquals(0.8 * exp(-2.0), afterTwenty.flow, tolerance)
    }

    @Test
    fun advanceStopsAtZeroEvenAfterAnHourAway() {
        val run = freshRun().copy(flow = 0.8, bestFlow = 0.8)
        val rate = BloomRules.drainPerSecond(run.stage.stage)
        val lifetime = run.hp / rate * 1_000
        val death = start + ceil(lifetime).toLong()
        val before = run.advance(death - 1)
        assertNull(before.ended)
        assertEquals(run.hp - rate * ((death - 1 - start) / 1_000.0), before.hp, tolerance)
        val ended = run.advance(start + 3_600_000)
        assertEquals(death, ended.ended)
        assertEquals(death, ended.at)
        assertEquals(0.0, ended.hp, 0.0)
        assertEquals(0.8 * exp(-lifetime / 10_000), ended.flow, tolerance)
        assertEquals(ended, run.advance(death))
    }

    @Test
    fun aSubmissionAtOrAfterDeathCannotChangeTheEndedRun() {
        val run = freshRun()
        val death = start + ceil(run.hp / BloomRules.drainPerSecond(run.stage.stage) * 1_000).toLong()
        val expired = run.copy(hp = 0.0, at = death, ended = death)
        for ((before, time) in listOf(run to death, expired to (death + 1_000))) {
            val (after, event) = before.submit(engine, "live", time)
            assertEquals(expired, after)
            assertEquals(0, event.points)
            assertFalse(event.cleared)
        }
    }

    @Test
    fun gridWordScoresWithDecayedFlowBeforeAddingItsOwnFlow() {
        val run = scoringRun.copy(hp = 0.1, flow = 0.6, bestFlow = 0.6)
        val word = run.stage.words[0].word
        val (after, event) = run.submit(engine, word.uppercase(), start + 10_000)
        // A common four-letter grid word rounds to 30 before the increment and 35 after it.
        assertEquals(BloomEvent(Trace.Grid(0), 30, false), event)
        assertEquals(30, after.score)
        assertEquals(setOf(word), after.found)
        assertEquals(setOf(0), after.solved)
        assertEquals(run.hp - 10 * BloomRules.drainPerSecond(1) + BloomRules.restore(4, bonus = false, stage = 1), after.hp, tolerance)
        assertEquals(0.6 * exp(-1.0) + 0.105, after.flow, tolerance)
    }

    @Test
    fun hpAndFlowCapAtOneAndGridWordsCannotScoreTwice() {
        val run = scoringRun.copy(hp = 0.97, flow = 0.97, bestFlow = 0.97)
        val word = run.stage.words[0].word
        val (after, first) = run.submit(engine, word, start)
        assertTrue(first.points > 0)
        assertEquals(1.0, after.hp, 0.0)
        assertEquals(1.0, after.flow, 0.0)
        val (repeated, event) = after.submit(engine, word.uppercase(), start + 1_000)
        assertEquals(after.advance(start + 1_000), repeated)
        assertEquals(0, event.points)
        assertFalse(event.cleared)
    }

    @Test
    fun crudeWordUsesBonusScoringAndThirtyPercentRestoration() {
        val words = listOf(Placed("stone", 0, 0, 0), Placed("rose", -1, 2, 1))
        val answers = words.map { it.word }
        // Appending an A makes the crude word spellable on this stage-four wheel.
        val stage = BloomStage(4, BloomKind.GROW, "ehnorst" + "a", words,
            answers, emptyList(), listOf("ehnorsta"), answers, ops = 0, tried = 0)
        val run = freshRun().copy(stage = stage, hp = 0.5, flow = 0.4)
        val (after, event) = run.submit(engine, "arse", start)
        assertEquals(25, after.score)
        assertEquals(25, event.points)
        assertFalse(event.cleared)
        assertEquals(setOf("arse"), after.found)
        assertEquals(run.solved, after.solved)
        assertEquals(0.5 + BloomRules.restore(4, factor = 0.3, stage = 4), after.hp, tolerance)
        assertEquals(0.4525, after.flow, tolerance)
        assertEquals(Trace.Bonus, event.trace)
    }

    @Test
    fun missOnlyAdvancesTime() {
        val run = freshRun().copy(flow = 0.5)
        val (after, event) = run.submit(engine, "zzz", start + 2_000)
        assertEquals(BloomEvent(Trace.None, 0, false), event)
        assertEquals(run.advance(start + 2_000), after)
    }

    @Test
    fun lastGridWordAddsClearPointsAndLoadsTheEngineNextStage() {
        val run = scoringRun
        val (four, three) = run.stage.words.map(Placed::word)
        val (first, firstEvent) = run.submit(engine, four, start)
        assertEquals(BloomEvent(Trace.Grid(0), 25, false), firstEvent)
        assertEquals(run.stage, first.stage)
        val (next, lastEvent) = first.submit(engine, three, start + 60_000)
        // The final word scores 10 and restores HP from 0.8 to 1.0, giving 20 clear points.
        assertEquals(BloomEvent(Trace.Grid(1), 30, true), lastEvent)
        assertEquals(55, next.score)
        assertEquals(1.0, next.hp, tolerance)
        assertEquals(engine.bloomNext(run.seed, run.stage), next.stage)
        assertEquals(setOf(four, three), next.found)
    }

    @Test
    fun bonusWordScoresOnlyOnceAcrossStages() {
        val lexicon = Lexicon(asset("lexicon.bin"))
        val mainBonuses = lexicon.words.indices.filter { id ->
            lexicon.words[id].length == 4 && lexicon.has(id, MAIN) && lexicon.has(id, BONUS)
        }.map { lexicon.words[it] }.groupBy(::letterKey)
        fun bonusOnBothBoards(run: BloomRun): String? {
            if (!isScoringBoard(run)) return null
            val next = engine.bloomNext(run.seed, run.stage)
            return mainBonuses[letterKey(run.stage.wheel)].orEmpty().firstOrNull { word ->
                run.stage.words.none { it.word == word } && canSpell(word, next.wheel) &&
                    next.words.none { it.word == word }
            }
        }
        val run = findBloomStart(engine, start) { bonusOnBothBoards(it) != null }
        val bonus = checkNotNull(bonusOnBothBoards(run))
        val (four, three) = run.stage.words.map(Placed::word)
        val (withBonus, first) = run.copy(hp = 0.3).submit(engine, bonus, start)
        assertEquals(BloomEvent(Trace.Bonus, 15, false), first)
        assertEquals(0.3 + BloomRules.restore(4, bonus = true, stage = 1), withBonus.hp, tolerance)
        assertEquals(0.0525, withBonus.flow, tolerance)
        val (firstGrid, _) = withBonus.submit(engine, four, start + 1_000)
        val (nextStage, clear) = firstGrid.submit(engine, three, start + 2_000)
        assertTrue(clear.cleared)
        assertEquals(2, nextStage.stage.stage)
        assertTrue(canSpell(bonus, nextStage.stage.wheel))
        assertTrue(nextStage.stage.words.none { it.word == bonus })
        val (repeated, event) = nextStage.submit(engine, bonus.replaceFirstChar { it.uppercaseChar() }, start + 3_000)
        assertEquals(BloomEvent(Trace.Found, 0, false), event)
        assertEquals(nextStage.advance(start + 3_000), repeated)
    }

    @Test
    fun identicalSeedsTimesAndSubmissionsProduceIdenticalRuns() {
        fun play(engine: Engine): List<Pair<BloomRun, BloomEvent>> {
            val run = BloomRun.start(engine, 0, start)
            val first = run.submit(engine, "evil", start + 1_000)
            val second = first.first.submit(engine, "live", start + 4_000)
            val third = second.first.submit(engine, "lie", start + 6_000)
            return listOf(first, second, third)
        }
        assertEquals(play(engine), play(shippedEngine()))
    }

    private fun isScoringBoard(run: BloomRun): Boolean =
        run.stage.words.map { it.word.length } == listOf(4, 3) &&
            run.stage.words.all { engine.wordRank(it.word) in 0..1_000 }

    private fun freshRun(seed: Long = 0) = BloomRun(
        seed = seed, stage = engine.bloomStart(seed), startedAt = start, hp = 0.5, flow = 0.0,
        at = start, score = 0, found = emptySet(), solved = emptySet(), words = 0, longest = "",
        bestFlow = 0.0, ended = null,
    )
}

internal fun findBloomStart(engine: Engine, at: Long, matches: (BloomRun) -> Boolean): BloomRun =
    (0L until 1_000).asSequence().map { BloomRun.start(engine, it, at) }.firstOrNull(matches)
        ?: error("No matching Bloom opening in the first 1,000 ${engine.language} seeds")

internal fun BloomRun.isNonClearingSlot(index: Int): Boolean {
    val cells = stage.words[index].cells().toSet()
    return index !in solved && stage.words.indices.any { other ->
        other !in solved && stage.words[other].cells().any { it !in cells }
    }
}
