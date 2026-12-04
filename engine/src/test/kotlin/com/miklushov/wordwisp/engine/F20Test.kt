package com.miklushov.wordwisp.engine

import java.io.DataInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun consecutiveDailiesUseDifferentLetterMultisets() {
        val days = DataInputStream(asset("dailies.bin").inputStream()).use {
            it.skipNBytes(6)
            it.readUnsignedShort()
        }
        for (day in 1 until days) {
            val previous = engine.daily(day - 1)
            val current = engine.daily(day)
            assertNotEquals("Dailies #$day and #${day + 1} (${previous.root}/${current.root})",
                letterKey(previous.wheel), letterKey(current.wheel))
        }
    }

    @Test
    fun dailyKeepsArchaicWordsOutOfTheGrid() {
        val level = engine.daily(6)
        // Collins labels TWAIN archaic. WAIT is a current word from the same wheel.
        val twain = engine.classify(level, "twain", emptySet())
        assertFalse("Daily #7 ${level.root}; TWAIN is $twain, WAIT is ${engine.classify(level, "wait", emptySet())}",
            twain is Trace.Grid)
    }

    @Test
    fun sexistInsultIsBonusOnly() {
        // Cambridge labels BINT offensive.
        val level = Level(Tier.EXPERT, "bint", "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
        assertTrue("BINT must be listed as a bonus", engine.classify(level, "bint", emptySet()) == Trace.Bonus)
        assertTrue("BINT must stay out of Expert grids", !d1Builder("en").allows(Tier.EXPERT, "bint", root = false))
    }

}
