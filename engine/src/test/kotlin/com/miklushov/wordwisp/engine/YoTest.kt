package com.miklushov.wordwisp.engine

import org.junit.Assert.*
import org.junit.Test

internal fun yoEngine() = Engine(asset("ru/lexicon.bin"), asset("ru/yo-certified.bin"), asset("ru/yo.bin"))

class YoTest {
    @Test fun yoIsDistinctAndLastInAssetOrder() {
        val alphabet = Alphabet.RUSSIAN_YO
        val letters = ('а'..'я').toList() + 'ё'
        assertEquals(letters, alphabet.letters.toList())
        letters.forEachIndexed { i, c -> assertEquals(i, alphabet.index(c)) }
        assertEquals("нёс", yoEngine().normalize("НЁС"))
    }

    @Test fun overlayRejectsTruncationTrailingBytesAndWrongMagic() {
        val base = asset("ru/lexicon.bin")
        val bytes = asset("ru/yo.bin")
        Lexicon(base, bytes)
        for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes + 0.toByte(), bytes.clone().also { it[0] = 0 })) {
            assertThrows(Exception::class.java) { Lexicon(base, bad) }
        }
    }

    @Test fun wrongDictionaryCannotSubmitOrHintEvenAtStageClear() {
        val off = Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"))
        val on = yoEngine()
        for ((right, wrong) in listOf(off to on, on to off)) {
            val run = BloomRun.start(right, 11, 1)
            assertEquals(right.yo, run.yo)
            val word = run.stage.words.first()
            val cell = word.cells().first()
            assertThrows(IllegalArgumentException::class.java) { run.submit(wrong, word.word, 1) }
            assertThrows(IllegalArgumentException::class.java) { run.hint(wrong, cell, 1) }
            val last = run.copy(hinted = run.stage.words.flatMap { it.cells() }.toSet() - cell)
            assertEquals(2, last.hint(right, cell, 1).first.stage.stage)
            assertThrows(IllegalArgumentException::class.java) { last.hint(wrong, cell, 1) }
        }
    }

    @Test fun v6RoundTripsAndIsForeignTo072() {
        for (chaos in listOf(false, true)) {
            val code = ShareCode.encode(yoShape, 42, "ru", chaos, yo = true)
            val decoded = ShareCode.decode(code)
            assertEquals(Decoded(yoShape, 42, GEN_VERSION, 6, "ru", chaos), decoded)
            assertTrue(decoded.yo)
            assertTrue(ShareCode.isCurrent(decoded))
            assertFalse(Released072.isCurrent(Released072.decode(code)))
        }
    }

    @Test fun freshEnginesReproducePlainAndChaoticBoards() {
        for (chaos in listOf(false, true)) {
            fun boards(engine: Engine): List<Any> {
                assertTrue(engine.yo)
                val start = engine.bloomStart(7, chaotic = chaos)
                return listOf(engine.endless(Tier.MEDIUM, 7, 42L, chaos),
                    (engine.custom(yoShape, 7, chaos) as CustomResult.Filled).level,
                    start, engine.bloomNext(7, start, chaotic = chaos))
            }
            assertEquals(boards(yoEngine()), boards(yoEngine()))
        }
    }

    @Test fun corruptMarkCannotSilentlyDeleteAWord() {
        val bytes = asset("ru/yo.bin")
        assertTrue(yoEngine().accepts("аистёнка"))
        bytes[20836] = 0 // First mark, no spelling left
        val bad = runCatching { Engine(asset("ru/lexicon.bin"), asset("ru/yo-certified.bin"), bytes) }.getOrNull()
        if (bad != null) fail("Loaded zero mark, accepts аистёнка = " + bad.accepts("аистёнка"))
    }

    @Test fun repeatedRootsCannotShrinkNormalOpeningOrChaosPools() {
        val accepted = mutableListOf<String>()
        for (language in listOf("en", "ru", "ru-yo")) {
            val dir = if (language == "en") "" else "ru/"
            val yo = language == "ru-yo"
            val lex = Lexicon(asset(dir + "lexicon.bin"), if (yo) asset("ru/yo.bin") else null)
            val pools = readCertified(asset(if (yo) "ru/yo-certified.bin" else dir + "certified.bin"), lex)
            val roots = pools.map { it.roots }
            val openings = pools.map { it.openingCount }
            val chaos = pools.map { it.chaos }
            fun checkDuplicate(section: String, bad: ByteArray) {
                try {
                    readCertified(bad, lex)
                    accepted.add("$language $section")
                } catch (_: IllegalArgumentException) { }
            }
            for (i in pools.indices) {
                val pool = pools[i]
                fun duplicate(ids: IntArray, at: Int) = ids.copyOf().also { it[at] = it[at - 1] }
                for (at in listOf(1, pool.openingCount + 1)) {
                    val changed = roots.toMutableList()
                    changed[i] = duplicate(pool.roots, at)
                    checkDuplicate("tier $i root $at", AssetBuilder.certified(changed, openings, chaos))
                }
                if (pool.chaos.isNotEmpty()) {
                    val changed = chaos.toMutableList()
                    changed[i] = pool.chaos + pool.chaos.first()
                    checkDuplicate("tier $i chaos", AssetBuilder.certified(roots, openings, changed))
                }
            }
        }
        assertEquals("Accepted duplicate roots", emptyList<String>(), accepted)
    }

    @Test fun truncatedYoCertificateCannotDropChaos() {
        val bytes = asset("ru/yo-certified.bin")
        val input = readAsset(bytes, "WWCR")
        repeat(4) { input.skipBytes(3 * input.readUnsignedShort()) }
        val prefix = bytes.copyOf(bytes.size - input.available() + 4)
        assertTrue(prefix.size < bytes.size)
        assertThrows("Loaded ${prefix.size} of ${bytes.size} bytes", Exception::class.java) {
            Engine(asset("ru/lexicon.bin"), prefix, asset("ru/yo.bin"))
        }
    }
}
