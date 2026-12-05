package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class F4ContractsTest {
    @Test
    fun bloomDoesNotRepeatWordsInTheFirstThousandStages() {
        val engine = shippedEngine()
        // At 685a6a7, seed 0 first repeated a word at stage 6,329.
        for (seed in 0L..2L) {
            val seen = HashSet<String>()
            val stages = generateSequence(engine.bloomStart(seed)) { engine.bloomNext(seed, it) }
            for (stage in stages.take(1_000)) for (word in stage.added) {
                assertTrue("seed $seed stage ${stage.stage} repeated $word", seen.add(word))
            }
        }
    }

    @Test
    fun oversizedCustomShapeStillReportsItsLocalErrors() {
        val longRun = (0 until 9).map { Cell(0, it) }
        val isolated = listOf(Cell(1, 10))
        val shape = (longRun + isolated).toSet()
        val errors = listOf(
            ShapeError("run of 9", longRun),
            ShapeError("cell in no run", isolated),
            ShapeError("not connected", isolated),
            ShapeError("larger than the 9x7 box", emptyList()),
        )
        val engine = shippedEngine()
        assertEquals(errors, engine.shapeErrors(shape))
        assertEquals(CustomResult.Invalid(errors), engine.custom(shape, 0))
    }

    @Test
    fun shareDecoderRejectsAValidChecksumForAnOversizedCustomShape() {
        // Python custom.encode, seed 1, connected 10 × 3 shape with legal run lengths.
        assertThrows(IllegalArgumentException::class.java) { ShareCode.decode("26AZ0101Z00003E0") }
    }

    @Test
    fun classifyAcceptsWheelDisplayCaseAndPrioritizesTheGrid() {
        val engine = shippedEngine()
        val level = engine.daily(Tier.MEDIUM, 0)
        val displayed = level.root.uppercase()
        assertEquals(Trace.Grid(0), engine.classify(level, displayed, setOf(level.root)))
    }
}
