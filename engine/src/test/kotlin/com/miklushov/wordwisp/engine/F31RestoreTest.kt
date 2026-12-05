package com.miklushov.wordwisp.engine

import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F31RestoreTest {
    private val engine by lazy { shippedEngine() }
    private val tolerance = 1e-9
    private val opening by lazy { findBloomStart(engine, 0) { slot(it) >= 0 } }

    private fun slot(run: BloomRun) =
        run.stage.words.indices.firstOrNull { run.stage.words[it].word.length == 3 && run.isNonClearingSlot(it) } ?: -1

    @Test fun restoreMatchesTheStageAndLengthSchedule() {
        val stages = listOf(1, 2, 5, 10, 20, 50)
        val stageOne = listOf(0.75, 0.85, 0.95, 1.0, 1.0, 1.0)
        for (bonus in listOf(false, true)) {
            for (stage in 1..50) {
                for (length in 3..8) {
                    val actual = BloomRules.restore(length, bonus, stage)
                    val case = "Stage $stage, length $length, bonus=$bonus"
                    if (stage in stages) {
                        val fraction = stageOne[length - 3] / (1 + 0.6 * ln(stage.toDouble()))
                        assertEquals(case, if (bonus) fraction / 2 else fraction, actual, tolerance)
                    }
                    if (length > 3) {
                        val shorter = BloomRules.restore(length - 1, bonus, stage)
                        assertTrue("$case: $actual must be at least $shorter for a shorter word",
                            actual >= shorter)
                    }
                    if (stage > 1) {
                        val earlier = BloomRules.restore(length, bonus, stage - 1)
                        assertTrue("$case: $actual must be at most $earlier from the previous stage",
                            actual <= earlier)
                    }
                }
            }
        }
    }

    @Test fun threeLetterGridWordNearlyFillsTheDrainedStageOneBar() {
        val run = opening.advance(90_000)
        assertEquals(1, run.stage.stage)
        assertEquals(0.2, run.hp, tolerance)

        val word = run.stage.words[slot(run)].word
        val (after, event) = run.submit(engine, word, 90_000)
        assertTrue("$word must solve a grid slot", event.trace is Trace.Grid)
        assertTrue("Expected HP in 0.94..1.0 after $word, got ${after.hp}", after.hp in 0.94..1.0)
    }

    @Test fun threeLetterGridWordCapsStageOneHpAtOne() {
        val run = opening
        assertEquals(0.5, run.hp, tolerance)

        val word = run.stage.words[slot(run)].word
        val (after, event) = run.submit(engine, word, 0)
        assertTrue("$word must solve a grid slot", event.trace is Trace.Grid)
        assertEquals("Expected capped HP after $word", 1.0, after.hp, 0.0)
    }
}
