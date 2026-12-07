package com.miklushov.wordwisp.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class F187ChaosGuardTest {
    @Test fun dictionaryVersionsFitBelowTheShareCodeChaosBit() {
        fun assertVersionFits(name: String, version: Int) =
            assertTrue("$name=$version would collide with the chaos bit at 8", version in 0..7)
        for (name in listOf("DICTIONARY_VERSION", "RUSSIAN_DICTIONARY_VERSION")) {
            val version = ShareCode::class.java.getDeclaredField(name).apply { isAccessible = true }.getInt(null)
            assertVersionFits(name, version)
        }
        val failure = assertThrows(AssertionError::class.java) { assertVersionFits("DICTIONARY_VERSION", 8) }
        println("F187 share-code guard mutation: ${failure.message}")
        val shape = setOf(Cell(0, 0), Cell(0, 1), Cell(0, 2))
        for (language in listOf("en", "ru")) {
            val normal = ShareCode.decode(ShareCode.encode(shape, 1, language))
            val chaotic = ShareCode.decode(ShareCode.encode(shape, 1, language, chaotic = true))
            assertTrue("current $language share-code version", ShareCode.isCurrent(normal))
            assertFalse(normal.chaotic)
            assertEquals(normal.copy(chaotic = true), chaotic)
        }
    }

    @Test fun removedRussianChaosWordRemainsAnAcceptedBonus() {
        val word = "мент"
        val engine = Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"))
        val board = engine.endless(Tier.MEDIUM, 19, 0L, chaotic = true)
            .copy(wheel = word, words = emptyList(), reveal = emptyList(), autoFound = emptyList())
        assertTrue("$word remains accepted", engine.accepts(word))
        assertEquals("$word still traces as a bonus", Trace.Bonus, engine.classify(board, word, emptySet()))
        val dictionary = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "tools/data/grid/chaos-ru.txt") }.first(File::isFile)
        assertFalse("$word is still in chaos-ru.txt", dictionary.readLines().any { it.trim() == word })
    }
}
