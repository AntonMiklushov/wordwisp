package com.miklushov.wordwisp.engine

import java.io.BufferedReader
import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class D1WordsTest {
    @Test fun demotedWordsAreListedAndIneligibleInEveryTier() {
        val failures = listOf("en", "ru").flatMap { language ->
            val engine = d1Engine(language)
            val builder = d1Builder(language)
            val old = baseline(language)
            val crude = crude(language)
            assertTrue("$language future Chaotic words are excluded in D1", crude.containsAll(gridWords("chaos-$language.txt")))
            demoted(language).flatMap { word ->
                buildList {
                    val trace = trace(engine, word)
                    val expected = if (word in crude && old[word] != true) Trace.Hidden else Trace.Bonus
                    if (trace != expected) add("$word trace=$trace, expected $expected")
                    if (Tier.entries.any { builder.allows(it, word, root = false) || builder.allows(it, word, root = true) })
                        add("$word still eligible on a grid")
                }
            }
        }
        assertTrue("Demotions: ${failures.size} failures, e.g. ${failures.take(20)}", failures.isEmpty())
    }

    @Test fun rareWordsBypassFrequencyAndSpellingListCapsOnlyOnHardAndExpert() {
        for (language in listOf("en", "ru")) {
            val builder = d1Builder(language)
            val words = reviewedGems(language)
            assertEquals("$language rare list size", if (language == "en") 1530 else 1393, words.size)
            val eligible = gems(language)
            val failures = words.flatMap { word ->
                Tier.entries.flatMap { tier ->
                    val wheelLengths = rulesFor(tier, if (language == "en") Alphabet.ENGLISH else Alphabet.RUSSIAN).wheel
                    listOf(false, true).filter { !it || word.length in wheelLengths }.mapNotNull { root ->
                        val allowed = builder.allows(tier, word, root)
                        "$word $tier root=$root allowed=$allowed".takeIf { allowed != (tier >= Tier.HARD && word in eligible) }
                    }
                }
            }
            assertTrue("$language rarity policy: ${failures.size} failures, e.g. ${failures.take(12)}", failures.isEmpty())
        }
    }

    @Test fun reviewedKeepWordsRemainEligible() {
        for (language in listOf("en", "ru")) {
            val builder = d1Builder(language)
            val keep = keepWords(language) +
                if (language == "en") setOf("building", "wedding", "tired", "ceiling", "news") else emptySet()
            val eligible = (keep intersect releaseAnswers(language)) - demoted(language) - never(language)
            val missing = eligible.filter { word -> Tier.entries.none { builder.allows(it, word, root = false) } }
            assertTrue("$language keep words without grid eligibility: $missing", missing.isEmpty())
        }
    }

    @Test fun previousAcceptedAndListedTracesRemainPlayable() {
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val old = baseline(language)
            val failures = old.entries.filter { (word, listed) ->
                val actual = trace(engine, word)
                actual == Trace.None || (listed && actual != Trace.Bonus)
            }
            assertTrue("$language lost acceptance/listing for ${failures.size}, e.g. ${failures.take(15)}", failures.isEmpty())
        }
    }

    @Test fun groupInsultsKeepTheirTraceStatusAndCannotBeGridCandidates() {
        val failures = listOf("en", "ru").flatMap { language ->
            val engine = d1Engine(language)
            val builder = d1Builder(language)
            val old = baseline(language)
            never(language).flatMap { word ->
                val previous = when (old[word]) {
                    true -> Trace.Bonus
                    false -> Trace.Hidden
                    null -> Trace.None
                }
                val current = trace(engine, word)
                buildList {
                    if (current != previous) add("$word: $previous -> $current")
                    if (Tier.entries.any { builder.allows(it, word, root = true) || builder.allows(it, word, root = false) })
                        add("$word still grid eligible")
                }
            }
        }
        assertTrue("Group-insult policy: ${failures.take(30)} (${failures.size})", failures.isEmpty())
    }

    @Test fun mainMarksExactlyThe065AnswerSets() {
        val failures = mutableListOf<String>()
        for ((language, count) in listOf("en" to 33383, "ru" to 10591)) {
            val old = releaseAnswers(language)
            assertEquals("$language release answer fixture", count, old.size)
            val lex = Lexicon(d1Asset(language, "lexicon.bin"))
            val current = lex.words.withIndex().filter { (id, word) ->
                val flags = lex.flags[id].toInt() and 255
                checkD1Flags(word, flags)
                flags and 32 != 0
            }.map { it.value }.toSet()
            val missing = old - current
            val added = current - old
            if (missing.isNotEmpty() || added.isNotEmpty()) {
                failures += "$language MAIN=${current.size}; missing=${missing.size} ${missing.take(6)}; extra=${added.size} ${added.take(6)}"
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private fun trace(engine: Engine, word: String) =
        engine.classify(Level(Tier.MEDIUM, word, "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0),
            word, emptySet())

    private fun releaseAnswers(language: String): Set<String> =
        GZIPInputStream(checkNotNull(javaClass.getResourceAsStream("/d1/0.6.5-$language-answers.txt.gz")))
            .bufferedReader().useLines { it.toSet() }

    private fun baseline(language: String): Map<String, Boolean> =
        GZIPInputStream(checkNotNull(javaClass.getResourceAsStream("/d1/0.6.5-$language-traces.tsv.gz")))
            .bufferedReader().useLines { lines -> lines.associate { it.drop(1) to (it.first() == '+') } }
}

private val d1Repo = generateSequence(File(".").canonicalFile) { it.parentFile }
    .first { it.resolve("tools/data").isDirectory }

internal fun d1Asset(language: String, name: String) = asset(if (language == "en") name else "ru/$name")
internal fun d1Engine(language: String) =
    Engine(d1Asset(language, "lexicon.bin"), d1Asset(language, "certified.bin"), d1Asset(language, "dailies.bin"))
internal fun d1Builder(language: String) = AssetBuilder(d1Asset(language, "lexicon.bin"))
internal fun gems(language: String) = reviewedGems(language) - demoted(language) - never(language)
private fun reviewedGems(language: String) = gridWords("rare-$language.txt")
internal fun crude(language: String) = gridWords("crude-$language.txt")
internal fun forms() = d1Repo.resolve("tools/data/inflections.tsv").useLines { lines ->
    lines.map { it.substringBefore('\t') }.filter { it.isNotBlank() }.toSet()
}
internal fun never(language: String) = gridWords("never-$language.txt")
private fun demoted(language: String) =
    (crude(language) + if (language == "en") forms() else emptySet()) - never(language)

private fun gridWords(name: String): Set<String> =
    d1Repo.resolve("tools/data/grid/$name").bufferedReader().use { readWords(it, name) }

private fun keepWords(language: String): Set<String> {
    val name = "keep-$language.txt"
    val stream = checkNotNull(D1WordsTest::class.java.getResourceAsStream("/d1/$name")) { "Missing $name" }
    return stream.bufferedReader().use { readWords(it, name) }
}

private fun readWords(reader: BufferedReader, name: String): Set<String> {
    val words = reader.lineSequence()
        .map { it.trim().lowercase().replace('ё', 'е') }
        .filter { it.isNotEmpty() }.toSet()
    assertTrue("$name is empty", words.isNotEmpty())
    return words
}
