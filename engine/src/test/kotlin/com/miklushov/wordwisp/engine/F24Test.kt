package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class F24Test {
    private val engine by lazy {
        Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"), asset("ru/dailies.bin"))
    }

    @Test fun requiredAnswersUseEverydayNounReadings() {
        val curated = listOf(
            Triple("Easy 0", engine.endless(Tier.EASY, 0), setOf("аба", "баз")),
            Triple("Easy 9", engine.endless(Tier.EASY, 9), setOf("лета", "лет", "бел")),
            Triple("Hard 13", engine.endless(Tier.HARD, 13), setOf("урка")),
            Triple("Expert 6", engine.endless(Tier.EXPERT, 6), setOf("максвелл")),
            Triple("Daily 4", engine.daily(4), setOf("силен", "сило")),
            Triple("Daily 5", engine.daily(5), setOf("шкало", "ладо")),
            Triple("Daily 13", engine.daily(13), setOf("уток")),
        )
        val rareRequired = curated.mapNotNull { (name, level, rare) ->
            val required = level.words.filterIndexed { index, _ -> index !in level.autoFound }.map { it.word }
            required.filter { it in rare }.takeIf { it.isNotEmpty() }?.let { "$name: $it" }
        }
        assertTrue("Obscure, proper-name, or slang readings are required: $rareRequired", rareRequired.isEmpty())
    }

    @Test fun shippedDailyProfanityStaysOutOfTheBonusList() {
        val cases = listOf(614 to "сраный", 2127 to "срань")
        val visible = cases.mapNotNull { (day, word) ->
            val level = engine.daily(day)
            val trace = engine.classify(level, word, emptySet())
            if (trace == Trace.None || trace == Trace.Hidden) null else "Daily $day (${level.wheel}): $word=$trace"
        }
        assertTrue("Obscene words are player-visible: $visible", visible.isEmpty())
    }
}
