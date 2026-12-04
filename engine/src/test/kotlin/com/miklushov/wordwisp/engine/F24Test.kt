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

    @Test fun shippedDailyProfanityIsListedAsBonus() {
        val days = DailyAssetBuilder(asset("ru/dailies.bin"), russian = true).count
        val archive = (0 until days).map(engine::daily)
        val wrong = listOf("сраный", "срань").mapNotNull { word ->
            val matching = archive.firstOrNull { level ->
                canSpell(word, level.wheel) && level.words.none { it.word == word }
            } ?: Level(Tier.HARD, word, "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
            val trace = engine.classify(matching, word, emptySet())
            "$word on ${matching.wheel}: $trace".takeIf { trace != Trace.Bonus }
        }
        assertTrue("Expected crude bonuses: $wrong", wrong.isEmpty())
    }
}
