package com.miklushov.wordwisp.engine

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BloomRunTest {
    private val engine by lazy { shippedEngine() }
    private val start = 1_780_000_000_000L
    private val tolerance = 1e-12

    @Test
    fun drainIncreasesByEightPercentPerStage() {
        assertEquals(1.0 / 45, BloomRules.drainPerSecond(1), tolerance)
        assertEquals(0.024, BloomRules.drainPerSecond(2), tolerance)
        assertEquals(0.0279936, BloomRules.drainPerSecond(4), tolerance)
    }

    @Test
    fun restorationIsPerLetterAndHalvedForBonus() {
        assertEquals(0.09, BloomRules.restore(3, bonus = false), tolerance)
        assertEquals(0.24, BloomRules.restore(8, bonus = false), tolerance)
        assertEquals(0.045, BloomRules.restore(3, bonus = true), tolerance)
        assertEquals(0.12, BloomRules.restore(8, bonus = true), tolerance)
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
        val afterTen = run.advance(start + 10_000)
        assertEquals(start + 10_000, afterTen.at)
        assertEquals(0.76, afterTen.hp, tolerance)
        assertEquals(0.8 * exp(-1.0), afterTen.flow, tolerance)
        assertNull(afterTen.ended)
        val afterTwenty = afterTen.advance(start + 20_000)
        assertEquals(0.52, afterTwenty.hp, tolerance)
        assertEquals(0.8 * exp(-2.0), afterTwenty.flow, tolerance)
    }

    @Test
    fun advanceStopsAtZeroEvenAfterAnHourAway() {
        val run = freshRun().copy(flow = 0.8, bestFlow = 0.8)
        val death = start + 45_000
        val before = run.advance(death - 1)
        assertNull(before.ended)
        assertEquals(1.0 / 45_000, before.hp, tolerance)
        val ended = run.advance(start + 3_600_000)
        assertEquals(death, ended.ended)
        assertEquals(death, ended.at)
        assertEquals(0.0, ended.hp, 0.0)
        assertEquals(0.8 * exp(-4.5), ended.flow, tolerance)
        assertEquals(ended, run.advance(death))
    }

    @Test
    fun aSubmissionAtOrAfterDeathCannotChangeTheEndedRun() {
        val run = freshRun()
        val death = start + 45_000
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
        val run = freshRun().copy(hp = 0.9, flow = 0.6, bestFlow = 0.6)
        val (after, event) = run.submit(engine, "LIVE", start + 10_000)
        // Seed 0's common four-letter grid word rounds to 30 before the increment and 35 after it.
        assertEquals(BloomEvent(Trace.Grid(0), 30, false), event)
        assertEquals(30, after.score)
        assertEquals(setOf("live"), after.found)
        assertEquals(setOf(0), after.solved)
        assertEquals(0.9 - 10.0 / 45 + 0.12, after.hp, tolerance)
        assertEquals(0.6 * exp(-1.0) + 0.105, after.flow, tolerance)
    }

    @Test
    fun hpAndFlowCapAtOneAndGridWordsCannotScoreTwice() {
        val run = freshRun().copy(hp = 0.97, flow = 0.97, bestFlow = 0.97)
        val (after, first) = run.submit(engine, "live", start)
        assertTrue(first.points > 0)
        assertEquals(1.0, after.hp, 0.0)
        assertEquals(1.0, after.flow, 0.0)
        val (repeated, event) = after.submit(engine, "LIVE", start + 1_000)
        assertEquals(after.advance(start + 1_000), repeated)
        assertEquals(0, event.points)
        assertFalse(event.cleared)
    }

    @Test
    fun hiddenWordUsesBonusScoringAndRestoration() {
        val initial = freshRun(8)
        val fourth = (1..3).fold(initial.stage) { stage, _ -> engine.bloomNext(initial.seed, stage) }
        // The wheel gains an "a" so the hidden word is spellable regardless of the generated board.
        val run = initial.copy(stage = fourth.copy(wheel = fourth.wheel + "a"), hp = 0.8, flow = 0.4)
        val (after, event) = run.submit(engine, "arse", start)
        assertEquals(BloomEvent(Trace.Hidden, 25, false), event)
        assertEquals(25, after.score)
        assertEquals(setOf("arse"), after.found)
        assertEquals(run.solved, after.solved)
        assertEquals(0.86, after.hp, tolerance)
        assertEquals(0.4525, after.flow, tolerance)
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
        val run = freshRun()
        val (first, firstEvent) = run.submit(engine, "live", start)
        assertEquals(BloomEvent(Trace.Grid(0), 25, false), firstEvent)
        assertEquals(run.stage, first.stage)
        val (next, lastEvent) = first.submit(engine, "lie", start + 30_000)
        // The final word scores 10. HP rises from 1/3 to 1/3 + 0.09, giving 10 clear points.
        assertEquals(BloomEvent(Trace.Grid(1), 20, true), lastEvent)
        assertEquals(45, next.score)
        assertEquals(1.0 / 3 + 0.09, next.hp, tolerance)
        assertEquals(engine.bloomNext(run.seed, run.stage), next.stage)
        assertEquals(setOf("live", "lie"), next.found)
    }

    @Test
    fun bonusWordScoresOnlyOnceAcrossStages() {
        val (withBonus, first) = freshRun().copy(hp = 0.8).submit(engine, "evil", start)
        assertEquals(BloomEvent(Trace.Bonus, 15, false), first)
        assertEquals(0.86, withBonus.hp, tolerance)
        assertEquals(0.0525, withBonus.flow, tolerance)
        val (firstGrid, _) = withBonus.submit(engine, "live", start + 1_000)
        val (nextStage, clear) = firstGrid.submit(engine, "lie", start + 2_000)
        assertTrue(clear.cleared)
        assertEquals(2, nextStage.stage.stage)
        assertTrue(canSpell("evil", nextStage.stage.wheel))
        assertTrue(nextStage.stage.words.none { it.word == "evil" })
        val (repeated, event) = nextStage.submit(engine, "EvIl", start + 3_000)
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

    private fun freshRun(seed: Long = 0) = BloomRun(
        seed = seed, stage = engine.bloomStart(seed), startedAt = start, hp = 1.0, flow = 0.0,
        at = start, score = 0, found = emptySet(), solved = emptySet(), words = 0, longest = "",
        bestFlow = 0.0, ended = null,
    )
}
