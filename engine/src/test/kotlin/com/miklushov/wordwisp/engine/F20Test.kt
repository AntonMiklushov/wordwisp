package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class F20Test {
    private val engine by lazy { shippedEngine() }

    @Test
    fun easyOnboardingPlacesTopFiveThousandAnswers() {
        val common = shippedLexicon.values.filter { 'A' in it.flags && it.scowl <= 35 && it.rank in 1..5_000 }
        val misses = (0 until 10).flatMap { index ->
            val level = engine.endless(Tier.EASY, index)
            common.filter { engine.classify(level, it.word, emptySet()) == Trace.Bonus }
                .map { "#${index + 1} ${level.root}: ${it.word} (rank ${it.rank})" }
        }
        assertEquals("Proposal §2.6 targets zero missed top-5k words", emptyList<String>(), misses)
    }

    @Category(Slow::class) @Test
    fun consecutiveDailiesUseDifferentLetterMultisets() {
        for (tier in Tier.entries) {
            for ((previous, current) in dailySurvey("en", tier).zipWithNext()) {
                assertNotEquals("$tier Dailies ${previous.root}/${current.root}",
                    letterKey(previous.wheel), letterKey(current.wheel))
            }
        }
    }

    @Category(Slow::class) @Test
    fun dailyKeepsArchaicWordsOutOfTheGrid() {
        // Collins labels TWAIN archaic.
        for (tier in Tier.entries) for ((day, level) in dailySurvey("en", tier).withIndex()) {
            assertFalse("$tier Daily #${day + 1} ${level.root} places TWAIN",
                engine.classify(level, "twain", emptySet()) is Trace.Grid)
        }
    }

    @Test
    fun sexistInsultIsBonusOnly() {
        // Cambridge labels BINT offensive.
        val level = Level(Tier.EXPERT, "bint", "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
        assertTrue("BINT must be listed as a bonus", engine.classify(level, "bint", emptySet()) == Trace.Bonus)
        assertTrue("BINT must stay out of Expert grids", !d1Builder("en").allows(Tier.EXPERT, "bint", root = false))
    }

}
