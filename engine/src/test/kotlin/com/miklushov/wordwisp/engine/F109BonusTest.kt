package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class F109BonusTest {
    @Test fun crudeAndOrdinaryWordsAreBonusesInBothLanguages() {
        val failures = listOf(
            "en" to listOf("arse", "shit", "fuck", "crap", "east"),
            "ru" to listOf("говна", "хер", "бля", "сука", "кота"),
        ).flatMap { (language, words) ->
            val engine = d1Engine(language)
            words.mapNotNull { word ->
                val verdict = trace(engine, word)
                "$language $word=$verdict".takeIf { verdict != Trace.Bonus }
            }
        }
        assertTrue("Expected listed bonuses: $failures", failures.isEmpty())
    }

    @Test fun bothInsultListsAreAbsentFromTheLexiconAndRejected() {
        val failures = listOf("en", "ru").mapNotNull { language ->
            val engine = d1Engine(language)
            val lexicon = Lexicon(d1Asset(language, "lexicon.bin"))
            val rejected = insults(language)
            val accepted = rejected.mapNotNull { word ->
                val verdict = trace(engine, word)
                "$word=$verdict".takeIf { verdict != Trace.None }
            }
            val indexed = rejected.filter { lexicon.id(it) >= 0 }
            ("$language accepted ${accepted.size}/${rejected.size} ${accepted.take(6)}, " +
                "indexed ${indexed.size} ${indexed.take(6)}").takeIf { accepted.isNotEmpty() || indexed.isNotEmpty() }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test fun neverOnlyWordsKeepReleaseAcceptanceAndStayOutOfGrids() {
        val failures = listOf(
            Triple("en", listOf("niggard", "gypsy"), listOf("dyke")),
            Triple("ru", listOf("калека", "чурка"), emptyList()),
        ).mapNotNull { (language, kept, rejected) ->
            val engine = d1Engine(language)
            val builder = d1Builder(language)
            val lexicon = Lexicon(d1Asset(language, "lexicon.bin"))
            val gridOnly = never(language) - insults(language)
            val release = releaseTraces(language)
            assertTrue("$language retained examples from 0.6.5", kept.all { it in gridOnly && it in release })
            assertTrue("$language rejected examples from 0.6.5", rejected.all { it in gridOnly && it !in release })
            val pins = (kept + rejected).mapNotNull { word ->
                val verdict = trace(engine, word)
                val expected = if (word in kept) Trace.Bonus else Trace.None
                "$word=$verdict expected $expected".takeIf { verdict != expected }
            }
            val wrong = (gridOnly - kept.toSet() - rejected.toSet()).mapNotNull { word ->
                val verdict = trace(engine, word)
                val expected = if (word in release) Trace.Bonus else Trace.None
                "$word=$verdict expected $expected".takeIf { verdict != expected }
            }
            val forbidden = never(language)
            val grid = forbidden.filter { word ->
                lexicon.has(lexicon.id(word), ANSWER) ||
                    Tier.entries.any { builder.allows(it, word, root = true) || builder.allows(it, word, root = false) }
            }
            val placements = newBoardPlacements(engine, forbidden)
            ("$language named examples $pins, other traces ${wrong.size} ${wrong.take(6)}, " +
                "grid eligible ${grid.size} ${grid.take(6)}, generated placements ${placements.size} ${placements.take(8)}")
                .takeIf { pins.isNotEmpty() || wrong.isNotEmpty() || grid.isNotEmpty() || placements.isNotEmpty() }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private fun newBoardPlacements(engine: Engine, forbidden: Set<String>): List<String> = buildList {
        fun checkLevel(where: String, level: Level) {
            (level.words.map(Placed::word) + level.root).distinct().filter { it in forbidden }
                .forEach { add("$where: $it") }
        }
        for (tier in Tier.entries) for (index in 0 until 12) {
            checkLevel("Endless $tier #${index + 1}", engine.endless(tier, index))
        }
        var filled = 0
        for (seed in 0 until 30) {
            val line = (0 until 3 + seed % 6).map { Cell(0, it) }.toSet()
            val cross = line + (1..3).map { Cell(it, line.size / 2) }
            for (shape in listOf(line, cross)) {
                val result = engine.custom(shape, seed) as? CustomResult.Filled ?: continue
                filled++
                checkLevel("Custom seed $seed", result.level)
            }
        }
        assertTrue("${engine.language} produced only $filled Custom fills", filled >= 20)
        for (seed in 0L until 8) {
            val stages = generateSequence(engine.bloomStart(seed)) { engine.bloomNext(seed, it) }
            for (stage in stages.take(16)) {
                stage.words.map(Placed::word).filter { it in forbidden }
                    .forEach { add("Bloom seed $seed stage ${stage.stage}: $it") }
            }
        }
    }

    @Test fun allOtherReleaseTracesAreStillListedBonuses() {
        val failures = listOf("en", "ru").mapNotNull { language ->
            val engine = d1Engine(language)
            val previous = releaseTraces(language) - insults(language)
            val violations = previous.mapNotNull { word ->
                val verdict = trace(engine, word)
                (word to verdict).takeIf { verdict != Trace.Bonus }
            }
            val (lost, unlisted) = violations.partition { it.second == Trace.None }
            ("$language: checked ${previous.size}, lost ${lost.size} ${lost.take(8)}, " +
                "unlisted ${unlisted.size} ${unlisted.take(8)}").takeIf { violations.isNotEmpty() }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test fun sixNewRussianDemotionsStayBonusOnly() {
        val engine = d1Engine("ru")
        val builder = d1Builder("ru")
        val words = listOf("виагра", "поллюция", "мазохизм", "мазохист", "папик", "стоячок")
        val crude = crude("ru")
        val failures = words.flatMap { word ->
            val verdict = trace(engine, word)
            buildList {
                if (verdict != Trace.Bonus) add("$word=$verdict")
                if (word !in crude) add("$word missing from crude-ru")
                for (tier in Tier.entries) for (root in listOf(true, false)) {
                    if (builder.allows(tier, word, root)) add("$word eligible at $tier (root=$root)")
                }
            }
        }
        assertTrue("Russian demotions: $failures", failures.isEmpty())
    }

    private fun trace(engine: Engine, word: String): Trace =
        engine.classify(Level(Tier.MEDIUM, word, "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0),
            word, emptySet())

}

internal fun insults(language: String): Set<String> {
    val words = gridWords("insult-$language.txt")
    assertTrue("$language insult list must be a subset of never", never(language).containsAll(words))
    return words
}
