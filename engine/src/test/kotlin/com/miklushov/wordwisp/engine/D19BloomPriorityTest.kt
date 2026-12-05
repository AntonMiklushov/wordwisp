package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class D19BloomPriorityTest {
    @Test fun bloomPrefersAnswersWithinThePlacementRankCap() {
        val bytes = asset("lexicon.bin")
        val lexicon = Lexicon(bytes)
        val control = Lexicon(bytes)
        // FINAL.md §8.2 specifies the placement rank caps by wheel length.
        val caps = listOf(8_000, 10_000, 15_000, 25_000, 40_000)
        fun cap(word: String) = caps[word.length - 4]
        fun keys(ids: Iterable<Int>) = ids.map { letterKey(lexicon.words[it]) }.toSet()

        val growable = lexicon.words.indices.filter { lexicon.has(it, GROWABLE) }
        val answers = growable.filter { lexicon.has(it, ANSWER) && lexicon.classic(it) }
        val allowed = keys(answers.filter { id ->
            lexicon.rank[id] in 1..cap(lexicon.words[id]) && lexicon.scowl[id] <= 50
        })
        val overCap = answers.filter { lexicon.rank[it] > cap(lexicon.words[it]) }.toSet()
        val overCapOnly = keys(overCap) - allowed

        // Remove only the priority signal from over-cap answers, keeping the answer dictionary and wheels.
        for (id in overCap) control.flags[id] = (control.flags[id].toInt() and GROWABLE.inv()).toByte()
        assertEquals("The control must keep every growable wheel",
            keys(growable), keys(growable.filter { control.has(it, GROWABLE) }))

        val bloom = Bloom(lexicon)
        val ranked = Bloom(control)
        for (seed in 0L until 200) {
            var previous = bloom.start(seed)
            val visited = mutableSetOf<String>()
            repeat(59) {
                visited += previous.wheel
                val chosen = bloom.next(seed, previous)
                if (chosen.wheel in overCapOnly) {
                    val alternative = ranked.next(seed, previous)
                    if (alternative.kind == chosen.kind && alternative.wheel in allowed && alternative.wheel !in visited) {
                        val excluded = lexicon.byKey.getValue(chosen.wheel).filter { it in overCap }.map {
                            "${lexicon.words[it]} (rank ${lexicon.rank[it]})"
                        }
                        fail("Seed $seed stage ${chosen.stage}, ${chosen.kind} from ${previous.wheel}, chose " +
                            "${chosen.wheel} through $excluded above cap ${cap(chosen.wheel)}. " +
                            "Unvisited allowed-answer wheel ${alternative.wheel} fits the same kind, " +
                            "adding ${alternative.added}.")
                    }
                }
                previous = chosen
            }
        }
    }

    @Test fun aPlaceableGrowthWheelBeatsAFormOnlyGrowthWheel() {
        val lexicon = Lexicon(asset("lexicon.bin"))
        val words = listOf(
            Placed("year", 0, 0, 0), Placed("ray", -1, 2, 1), Placed("aye", -1, 0, 1),
            Placed("dare", 1, -3, 0), Placed("read", -1, -2, 1), Placed("layer", -1, -6, 0),
            Placed("early", -2, -5, 1), Placed("rye", 2, -6, 0),
        )
        val previous = BloomStage(3, BloomKind.GROW, "adelry", words, listOf("layer", "early", "rye"),
            emptyList(), listOf("aery", "adery", "adelry"), words.map(Placed::word), 0, 0)
        val chosen = Bloom(lexicon).next(1, previous)
        assertEquals(BloomKind.GROW, chosen.kind)
        val placeableAnswer = lexicon.byKey[chosen.wheel]?.any { id ->
            lexicon.classic(id) && lexicon.rank[id] in 1..25_000 &&
                lexicon.scowl[id] <= 50 && lexicon.words[id] !in previous.used
        } == true
        assertTrue("Stage 4 GROW chose ${chosen.wheel} with ${chosen.added}. ADEILRY is growable, " +
            "spells READILY and can add DIE, IDEA and REAL on this board", placeableAnswer)
    }
}
