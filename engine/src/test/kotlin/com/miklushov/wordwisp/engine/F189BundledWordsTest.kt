package com.miklushov.wordwisp.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class F189BundledWordsTest {
    @Test fun mentIsBonusOnlyInTheBundledRussianAssets() {
        val bytes = asset("ru/lexicon.bin")
        val certified = asset("ru/certified.bin")
        val engine = Engine(bytes, certified)
        val lex = Lexicon(bytes)
        val word = "мент"
        val id = lex.id(word)
        assertFalse("мент is a chaotic grid answer", lex.answer(id, true))
        for ((tier, pool) in Tier.entries.zip(readCertified(certified, lex))) {
            assertFalse("мент is a certified chaos root in $tier", id in pool.chaos)
        }
        val board = engine.endless(Tier.MEDIUM, 0).copy(wheel = word, words = emptyList())
        assertTrue("мент is no longer accepted", engine.accepts(word))
        assertEquals(Trace.Bonus, engine.classify(board, word, emptySet()))
        println("F189 мент: chaotic answer=false, chaos root=false in all tiers, accepted bonus=true")
    }

    @Test fun excludedWordsNeverBecomeGridAnswers() {
        val data = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "tools/data") }.first(File::isDirectory)
        val en = Lexicon(asset("lexicon.bin"))
        val ru = Lexicon(asset("ru/lexicon.bin"))
        fun admitted(lex: Lexicon, words: Iterable<String>) =
            words.filter { lex.answer(lex.id(it), true) }.distinct().sorted()
        for ((lang, lex) in listOf("en" to en, "ru" to ru)) {
            val never = File(data, "grid/never-$lang.txt").readLines().map(String::trim)
            assertEquals("$lang group insults admitted", emptyList<String>(), admitted(lex, never))
        }
        val forms = File(data, "inflections.tsv").readLines().map { it.substringBefore('\t') }
        assertEquals("English inflections admitted", emptyList<String>(), admitted(en, forms))
    }

    @Category(Slow::class) @Test fun everyDailyInTwoYearsIsFreeOfChaosWords() {
        for (path in listOf("", "ru/")) {
            val bytes = asset("${path}lexicon.bin")
            val lex = Lexicon(bytes)
            val engine = Engine(bytes, asset("${path}certified.bin"))
            for (tier in Tier.entries) for (day in 0 until 730) {
                val daily = engine.daily(tier, day)
                val chaos = (daily.words.map(Placed::word) + daily.root).filter { lex.has(lex.id(it), CHAOS) }
                assertEquals("${engine.language} $tier daily $day", emptyList<String>(), chaos)
            }
        }
    }
}
