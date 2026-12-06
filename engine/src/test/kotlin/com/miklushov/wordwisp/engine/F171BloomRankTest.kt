package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class F171BloomRankTest {
    @Test fun easyEnglishStartingRootUsesSixtyPercentOfTheMediumRootCap() {
        val data = asset("lexicon.bin")
        val engine = Engine(data, asset("certified.bin"))
        val lex = Lexicon(data)
        val easyRootCap = 1200
        val violations = (5000L until 5100L).mapNotNull { seed ->
            val root = engine.bloomStart(seed, Tier.EASY).words.first().word
            val rank = lex.answerRank(lex.id(root))
            if (rank > easyRootCap) "seed $seed, root $root, rank $rank" else null
        }
        assertTrue("Easy English starting root cap is $easyRootCap. " +
            "${violations.size} seeds exceeded it. First: ${violations.firstOrNull()}", violations.isEmpty())
    }
}
