package com.miklushov.wordwisp.engine

import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F31RestoreTest {
    private val engine by lazy { shippedEngine() }
    private val tolerance = 1e-9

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
        val run = BloomRun.start(engine, 0, 0).advance(90_000)
        assertEquals(1, run.stage.stage)
        assertEquals(0.2, run.hp, tolerance)

        val (after, event) = run.submit(engine, "lie", 90_000)
        assertTrue("LIE must solve a grid slot", event.trace is Trace.Grid)
        assertTrue("Expected HP in 0.94..1.0 after LIE, got ${after.hp}", after.hp in 0.94..1.0)
    }

    @Test fun threeLetterGridWordCapsStageOneHpAtOne() {
        val run = BloomRun.start(engine, 0, 0)
        assertEquals(0.5, run.hp, tolerance)

        val (after, event) = run.submit(engine, "lie", 0)
        assertTrue("LIE must solve a grid slot", event.trace is Trace.Grid)
        assertEquals("Expected capped HP after LIE", 1.0, after.hp, 0.0)
    }
}
