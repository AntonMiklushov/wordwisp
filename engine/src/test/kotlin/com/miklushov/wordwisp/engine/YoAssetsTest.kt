package com.miklushov.wordwisp.engine

import org.junit.Assert.*
import org.junit.Test
import org.junit.experimental.categories.Category

class YoAssetsTest {
    @Category(Slow::class)
    @Test fun bloomWheelsVaryAndStayWithinRussianBudgets() {
        F40BloomTest("ru").checkYo(yoEngine())
    }

    @Category(Slow::class)
    @Test fun reportRussianBloomWheelRepeats() {
        val blocks = bloomWheelBlocks(yoEngine(), listOf(0L, 50L, 100L, 150L), emptySet())
        val averages = blocks.map { it.repeats / 50.0 }
        val sorted = averages.sorted()
        println("Russian ё Bloom repeats: $averages, median ${(sorted[1] + sorted[2]) / 2}")
    }

    private val base = asset("ru/lexicon.bin")
    private val overlay = asset("ru/yo.bin")
    private val data = d1Repo.resolve("design/russian/data")

    private fun spellings() = data.resolve("yo-spellings.tsv").useLines { lines ->
        lines.associate { line -> line.split('\t').let { it.first() to it.drop(1) } }
    }

    private fun forms(): List<String> {
        val excluded = gridWords("insult-ru.txt")
        return data.resolve("lexicon-hybrid.tsv").useLines { lines ->
            lines.map { it.substringBefore('\t') }.filterNot { it in excluded }.toList()
        }
    }

    @Category(Slow::class)
    @Test fun everyEOrYoCombinationAgreesWithTheSpellingTable() {
        val engine = yoEngine()
        val changed = spellings()
        var checked = 0
        var accepted = 0
        val words = forms()
        assertEquals(446104, words.size)
        for (word in words) {
            val expected = changed[word] ?: listOf(word)
            assertEquals(word, expected.first(), engine.spelling(word))
            val positions = word.indices.filter { word[it] == 'е' }
            for (mask in 0 until (1 shl positions.size)) {
                val letters = word.toCharArray()
                positions.forEachIndexed { bit, i -> if (mask and (1 shl bit) != 0) letters[i] = 'ё' }
                val spelling = letters.concatToString()
                val actual = engine.accepts(spelling)
                assertEquals(spelling, spelling in expected, actual)
                checked++
                if (actual) accepted++
            }
        }
        assertEquals(762746, checked)
        assertEquals(447538, accepted)
    }

    @Test fun gridRowsKeepTheirFoldedIdentityRanksAndFlags() {
        val old = Lexicon(base)
        val lex = Lexicon(base, overlay)
        val changed = spellings()
        assertEquals(11377, lex.words.size)
        assertEquals(old.words.size, lex.words.size)
        var losses = 0
        old.words.forEachIndexed { i, word ->
            val grid = changed[word]?.first() ?: word
            assertEquals(word, grid.replace('ё', 'е'))
            val j = lex.id(grid)
            assertTrue(grid, j >= 0)
            assertEquals(grid, old.rank[i], lex.rank[j])
            assertEquals(grid, old.scowl[i], lex.scowl[j])
            if (old.flags[i] != lex.flags[j]) {
                assertTrue(grid, old.has(i, GROWABLE))
                assertEquals(grid, old.flags[i].toInt() - GROWABLE, lex.flags[j].toInt())
                losses++
            }
        }
        assertEquals(59, losses)
        val answers = lex.words.indices.filter { lex.has(it, ANSWER) }
        assertEquals(11217, answers.size)
        assertEquals(397, answers.count { 'ё' in lex.words[it] })
    }

    @Test fun certifiedRootsFitTheirTiersAndMeetPoolFloors() {
        val lex = Lexicon(base, overlay)
        val pools = readCertified(asset("ru/yo-certified.bin"), lex)
        val floors = listOf(585, 430, 385, 110)
        for (tier in Tier.entries) {
            val pool = pools[tier.ordinal]
            assertTrue("$tier: ${pool.roots.size}", pool.roots.distinct().size >= floors[tier.ordinal])
            for ((ids, flag) in listOf(pool.roots to ANSWER, pool.chaos to CHAOS)) {
                for (id in ids) assertTrue("$tier: $id", lex.has(id, flag) && lex.words[id].length in lex.rules(tier).wheel)
            }
        }
    }

    @Category(Slow::class)
    @Test fun writerRecreatesShippedOverlayByteForByte() {
        val old = Lexicon(base)
        val lex = Lexicon(base, overlay)
        val changed = spellings()
        val fewer = old.words.indices.filter { i ->
            val word = old.words[i]
            old.has(i, GROWABLE) && !lex.has(lex.id(changed[word]?.first() ?: word), GROWABLE)
        }
        assertArrayEquals(overlay, AssetBuilder.yo(forms(), changed, fewer))
    }
}
