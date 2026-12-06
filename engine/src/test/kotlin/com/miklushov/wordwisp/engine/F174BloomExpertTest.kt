package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class F174BloomExpertTest {
    private fun pool(rootRank: Int) = Lexicon(AssetBuilder.lexicon(listOf(
        AssetBuilder.Row("aim", 100, 0, ANSWER or MAIN),
        AssetBuilder.Row("mail", rootRank, 0, ANSWER or MAIN or GROWABLE),
        AssetBuilder.Row("qat", 9_000, 0, ANSWER or RARE),
    )))

    @Test fun expertCanStartWhenNoRareWordFits() {
        val lex = pool(rootRank = 1_000)
        val expected = listOf("aim", "mail")
        assertEquals("The common opening fits", expected, Bloom(lex).start(104).added.sorted())
        val opening = runCatching { Bloom(lex, Tier.EXPERT).start(104) }
        assertEquals("Expert must start on a valid crossword when no rare word fits: ${opening.exceptionOrNull()}",
            expected, opening.getOrNull()?.added?.sorted())
    }

    @Test fun expertCanResetToACrosswordWhenNoRareWordFits() {
        val lex = pool(rootRank = 2_500)
        // No growable one-swap neighbor. Mail is inside the stage-1 cap, above the sampling cap.
        val stalled = BloomStage(16, BloomKind.SWAP8, "actzzzzz", listOf(Placed("cat", 0, 0, 0)),
            listOf("cat"), emptyList(), emptyList(), listOf("cat"), 0, 0)
        val expected = BloomKind.RESET to listOf("aim", "mail")
        val medium = Bloom(lex).next(104, stalled)
        assertEquals("The common exhaustive reset fits", expected, medium.kind to medium.added.sorted())
        val expert = Bloom(lex, Tier.EXPERT).next(104, stalled)
        assertEquals("Expert must use the valid exhaustive reset when no rare word fits",
            expected, expert.kind to expert.added.sorted())
    }

    @Test fun expertGrowsWhenTheShippedDictionaryCanExtendItsBoard() {
        val cases = listOf(Triple("lexicon.bin", 5002L, 29), Triple("ru/lexicon.bin", 5000L, 26))
        val failures = cases.mapNotNull { (name, seed, number) ->
            val lex = Lexicon(asset(name))
            val expert = Bloom(lex, Tier.EXPERT)
            var stage = expert.start(seed)
            repeat(number - 2) { stage = expert.next(seed, stage) }
            val next = expert.next(seed, stage)
            if (next.kind != BloomKind.RESET) return@mapNotNull null
            val alternative = Bloom(lex, Tier.HARD).next(seed, stage)
            if (alternative.kind == BloomKind.RESET || alternative.words.any { lex.has(lex.id(it.word), RARE) })
                return@mapNotNull null
            "$name seed $seed stage $number: Expert reset; a common ${alternative.kind} adds ${alternative.added}"
        }
        assertEquals("Expert can grow with common words when a crossword extension fits", emptyList<String>(), failures)
    }
}
