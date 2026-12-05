package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F124BloomPriorityTest {
    @Test fun growableWheelMayBeSpelledByAnUnmarkedPlaceableAnswer() {
        val lexicon = Lexicon(asset("lexicon.bin"))
        val words = listOf(
            Placed("tube", 0, 0, 0), Placed("but", -1, 1, 1), Placed("bet", -1, 3, 1),
            Placed("best", -1, 3, 0), Placed("bust", -3, 5, 1),
        )
        val previous = BloomStage(2, BloomKind.GROW, "bestu", words, listOf("best", "bust"),
            emptyList(), listOf("betu", "bestu"), words.map(Placed::word), 445, 3)

        // Anagrams keep this wheel growable after the placeable answers lose their flags.
        for (word in listOf("bustle", "subtle")) {
            val id = lexicon.id(word)
            assertTrue("$word must be an unused answer under the six-letter cap",
                lexicon.has(id, ANSWER) && lexicon.classic(id) && lexicon.rank[id] in 1..15_000 &&
                    lexicon.scowl[id] <= 50 && word !in previous.used)
            lexicon.flags[id] = (lexicon.flags[id].toInt() and GROWABLE.inv()).toByte()
        }
        assertTrue("An anagram still makes BELSTU growable",
            listOf("bluest", "sublet").any { lexicon.has(lexicon.id(it), GROWABLE) })

        val chosen = Bloom(lexicon).next(6, previous)
        assertEquals(BloomKind.GROW, chosen.kind)
        assertTrue("Stage 3 GROW chose ${chosen.wheel} with ${chosen.added}. BELSTU is growable " +
            "and can add SUBTLE and LET on this board", hasPlaceableAnswer(lexicon, chosen.wheel, previous, 15_000))
    }

    private fun hasPlaceableAnswer(lexicon: Lexicon, key: String, previous: BloomStage, cap: Int): Boolean =
        lexicon.byKey[key]?.any { id ->
            lexicon.classic(id) && lexicon.rank[id] in 1..cap &&
                lexicon.scowl[id] <= 50 && lexicon.words[id] !in previous.used
        } == true
}
