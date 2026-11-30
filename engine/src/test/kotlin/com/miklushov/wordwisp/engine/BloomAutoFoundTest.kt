package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BloomAutoFoundTest {
    @Test
    fun lastCrossingFindsTheWordWithoutRewardsAndAllowsTheStageToClear() {
        val engine = shippedEngine()
        val start = BloomRun.start(engine, 0, 0)
        // Explicit board: LED (down) is fully crossed by LORD, EVIL and DIVE; LORD and OLIVE are new this stage.
        val stage = BloomStage(5, BloomKind.GROW, "deilorv", listOf(
            Placed("evil", 1, 0, 0), Placed("dive", 2, 0, 0), Placed("led", 0, 0, 1),
            Placed("lord", 0, 0, 0), Placed("olive", 4, 0, 0),
        ), added = listOf("lord", "olive"), dissolved = emptyList(), tabu = emptyList(),
            used = listOf("evil", "dive", "led", "lord", "olive"), ops = 0, tried = 0)
        val led = stage.words.indexOfFirst { it.word == "led" }
        val lord = stage.words.indexOfFirst { it.word == "lord" }
        val solved = stage.words.indices.filterTo(mutableSetOf()) {
            it != led && stage.words[it].word !in stage.added
        }
        val filled = solved.flatMap { stage.words[it].cells() }.toSet()
        assertFalse(filled.containsAll(stage.words[led].cells()))
        assertTrue((filled + stage.words[lord].cells()).containsAll(stage.words[led].cells()))

        val run = start.copy(stage = stage, hp = 0.5, flow = 0.1, solved = solved,
            found = solved.map { stage.words[it].word }.toSet())
        val (afterCrossing, event) = run.submit(engine, "lord", 0)
        val lordPoints = BloomRules.points(4, engine.wordRank("lord"), run.flow, stage.stage, bonus = false)
        assertEquals(BloomEvent(Trace.Grid(lord), lordPoints, false), event)
        assertEquals(solved + lord + led, afterCrossing.solved)
        assertEquals(run.found + setOf("lord", "led"), afterCrossing.found)
        assertEquals(lordPoints, afterCrossing.score)
        assertEquals(0.9324241282479195, afterCrossing.hp, 1e-12)
        assertEquals(0.205, afterCrossing.flow, 1e-12)
        assertEquals(afterCrossing to BloomEvent(Trace.Found, 0, false), afterCrossing.submit(engine, "led", 0))

        val (next, last) = afterCrossing.submit(engine, "olive", 0)
        assertTrue(last.cleared)
        assertEquals(stage.stage + 1, next.stage.stage)
    }
}
