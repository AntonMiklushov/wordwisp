package com.miklushov.wordwisp.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bundled assets, loaded through the engine's own readers. */
class F190ChaosAssetsTest {
    @Test fun mentIsABonusButNeverAChaoticGridWordOrRoot() {
        val bytes = asset("ru/lexicon.bin")
        val certified = asset("ru/certified.bin")
        val lex = Lexicon(bytes)
        val word = "мент"
        assertFalse("$word is a chaotic grid word", lex.answer(lex.id(word), true))
        assertTrue("$word is in the chaotic key index", lex.keyed(true).values.none { lex.id(word) in it })
        val roots = readCertified(certified, lex)
        assertTrue("the chaos root section is present", roots.any { it.chaos.isNotEmpty() })
        for ((tier, pool) in Tier.entries.zip(roots)) {
            assertTrue("$word is a $tier chaos root", lex.id(word) !in pool.chaos)
        }
        val engine = Engine(bytes, certified)
        assertTrue(engine.accepts(word))
        val board = Level(Tier.MEDIUM, word, word, emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
        assertEquals(Trace.Bonus, engine.classify(board, word, emptySet()))
    }

    @Test fun noListedGroupInsultOrInflectionIsAChaoticGridWord() {
        val data = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "tools/data") }.first(File::isDirectory)
        val forms = data.resolve("inflections.tsv").readLines().map { it.substringBefore('\t') }
        for ((language, path) in listOf("en" to "lexicon.bin", "ru" to "ru/lexicon.bin")) {
            val lex = Lexicon(asset(path))
            val never = data.resolve("grid/never-$language.txt").readLines().filter(String::isNotBlank)
            assertTrue(never.isNotEmpty())
            val banned = never + if (language == "en") forms else emptyList()
            assertEquals(language, emptyList<String>(), banned.filter { lex.answer(lex.id(it), true) })
        }
    }
}
