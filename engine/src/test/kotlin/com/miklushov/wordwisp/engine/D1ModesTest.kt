package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class D1ModesTest {
    @Test fun customHasNoDemotedRareOrGroupInsultAnswersOrInitialLetters() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val excluded = excludedWords(language)
            val fills = (0 until 120).flatMap { seed ->
                val line = (0 until 3 + seed % 6).map { Cell(0, it) }.toSet()
                val cross = line + (1..3).map { Cell(it, line.size / 2) }
                listOfNotNull(engine.custom(line, seed) as? CustomResult.Filled,
                    engine.custom(cross, seed) as? CustomResult.Filled)
            }
            assertTrue("$language only ${fills.size} Custom boards produced", fills.size >= 100)
            for ((level) in fills) {
                val illegal = (level.words.map(Placed::word) + level.root).filter(excluded)
                if (illegal.isNotEmpty() || level.reveal.isNotEmpty()) failures += "$language Custom ${level.root}: $illegal, reveal=${level.reveal}"
            }
        }
        assertTrue("Custom failures (${failures.size}): ${failures}", failures.isEmpty())
    }

    @Test fun bloomStartGrowthAndSwapDoNotPlaceExcludedWords() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val excluded = excludedWords(language)
            val paths = mutableSetOf<BloomKind>()
            for (seed in 0L until 16) {
                var stage = engine.bloomStart(seed)
                repeat(20) {
                    paths += stage.kind
                    val illegal = stage.words.map(Placed::word).filter(excluded)
                    if (illegal.isNotEmpty()) failures += "$language seed $seed stage ${stage.stage} ${stage.kind}: $illegal"
                    if (it < 19) stage = engine.bloomNext(seed, stage)
                }
            }
            assertTrue("$language Bloom paths $paths", setOf(BloomKind.START, BloomKind.GROW, BloomKind.SWAP8).all { it in paths })
        }
        assertTrue("Bloom exclusions (${failures.size}): ${failures}", failures.isEmpty())
    }

    private fun excludedWords(language: String): (String) -> Boolean {
        val forbidden = crude(language) + never(language) + gridWords("insult-$language.txt") +
            if (language == "en") forms() else emptySet()
        val rare = gridWords("rare-$language.txt")
        val lex = Lexicon(d1Asset(language, "lexicon.bin"))
        return { word ->
            val id = lex.id(word)
            val listedRare = word in rare
            val flaggedRare = lex.has(id, RARE)
            val releaseAnswer = listedRare && flaggedRare && lex.has(id, MAIN) && lex.answerRank(id) > 0
            word in forbidden || ((listedRare || flaggedRare) && !releaseAnswer)
        }
    }

    @Test fun lastResortBloomBoardCannotUseDemotedOrGroupInsultWords() {
        val failures = mutableListOf<String>()
        for ((language, excluded, safe) in listOf(Triple("en", "cripple", "work"), Triple("ru", "калека", "мама"))) {
            val engine = d1Engine(language)
            val lex = Lexicon(d1Asset(language, "lexicon.bin"))
            assertTrue("$excluded is in the reviewed $language group-insult list", excluded in never(language))
            val start = engine.bloomStart(104)
            // The depleted run has one safe word left. Its wheel has no possible transition.
            val exhausted = start.copy(
                wheel = if (language == "en") "zzzzzzzz" else "щщщщщщщщ",
                used = lex.words.filter { it != safe && it != excluded },
            )
            val next = engine.bloomNext(104, exhausted)
            assertEquals("$language exhausted Bloom path", BloomKind.RESET, next.kind)
            val words = next.words.map(Placed::word)
            if (words != listOf(safe)) failures += "$language last-resort board used $words, expected [$safe]"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test fun bloomBonusHpTracksTheReleaseAnswerSetAcrossDemotionAndPromotion() {
        val expected = mapOf(
            "en" to mapOf("walked" to 0.5, "vomit" to 0.5, "guv" to 0.3),
            "ru" to mapOf("понос" to 0.5, "рвота" to 0.3, "выя" to 0.3),
        )
        for ((language, words) in expected) {
            val engine = d1Engine(language)
            val initial = BloomRun.start(engine, 104, 0)
            for ((word, share) in words) {
                val before = initial.copy(hp = 0.1, stage = initial.stage.copy(wheel = word, words = emptyList()))
                val (after, event) = before.submit(engine, word, before.at)
                assertEquals("$word is listed when traced", Trace.Bonus, event.trace)
                val gridGain = minOf(1.0, 0.75 + 0.1 * (word.length - 3))
                assertEquals("$word bonus HP", share * gridGain, after.hp - before.hp, 1e-9)
            }
        }
    }
}
