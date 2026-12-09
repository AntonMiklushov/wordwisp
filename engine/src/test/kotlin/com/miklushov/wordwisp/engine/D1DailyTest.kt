package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class D1DailyTest {
    @Category(Slow::class) @Test fun selectedTierAndNoOpenLetters() {
        val failures = mutableListOf<String>()
        for (language in dailyLanguages) for (tier in Tier.entries) {
            val levels = dailySurvey(language, tier)
            val wrong = levels.count { it.tier != tier }
            val reveals = levels.count { it.reveal.isNotEmpty() }
            if (wrong + reveals > 0) failures += "$language $tier: wrong tier=$wrong, open letters=$reveals"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun repeatableAcrossFreshEnginesAndIndependentOfEndlessInstallSalt() {
        for (language in dailyLanguages) {
            val first = dailyEngine(language)
            val second = dailyEngine(language)
            val days = listOf(0, 1, 4, 5, 59)
            val saved = Tier.entries.flatMap { tier -> days.map { day ->
                val level = dailyAt(first, tier, day)
                Triple(tier, day, level.copy(words = level.words.toList(), reveal = level.reveal.toList(),
                    autoFound = level.autoFound.toList()))
            } }
            for ((tier, day, expected) in saved.reversed()) {
                second.endless(tier, 10, 219L)
                assertEquals("$language $tier day $day across engines", expected, dailyAt(second, tier, day))
                first.endless(tier, 10, 761L)
                assertEquals("$language $tier day $day after Endless", expected, dailyAt(first, tier, day))
            }
        }
    }

    @Test fun dailyDomainExtendsBeyondTheOldArchive() {
        val engine = dailyEngine("en")
        assertThrows(IllegalArgumentException::class.java) { dailyAt(engine, Tier.MEDIUM, -1) }
        assertEquals(Tier.MEDIUM, dailyAt(engine, Tier.MEDIUM, 3650).tier)
    }

    @Category(Slow::class) @Test fun wheelsWaitSixtyDaysPerTierAndLanguageWithinOneGeneratorVersion() {
        for (language in dailyLanguages) for (tier in Tier.entries) {
            val levels = dailySurvey(language, tier)
            val lexicon = Lexicon(d1Asset(language, "lexicon.bin"))
            val pool = readCertified(d1Asset(language, "certified.bin"), lexicon)[tier.ordinal]
                .roots.mapTo(mutableSetOf()) { letterKey(lexicon.words[it]) }
            val last = mutableMapOf<String, Int>()
            for ((day, level) in levels.withIndex()) {
                val wheel = letterKey(level.wheel)
                val previous = last.put(wheel, day)
                assertTrue("$language $tier day $day repeats wheel $wheel from $previous",
                    previous == null || day - previous >= 60)
                assertTrue("$language $tier day $day wheel $wheel outside its certified pool", wheel in pool)
            }
        }
    }

    @Category(Slow::class) @Test fun rareWordsFollowTheTier() {
        val failures = mutableListOf<String>()
        for (language in dailyLanguages) for (tier in Tier.entries) {
            val rare = gems(language)
            val counts = dailySurvey(language, tier).map { it.words.count { word -> word.word in rare } }
            val violations = counts.indices.filter { day ->
                when (tier) {
                    Tier.EASY, Tier.MEDIUM -> counts[day] != 0
                    Tier.HARD -> counts[day] < 1
                    Tier.EXPERT -> counts[day] < 2
                }
            }
            if (violations.isNotEmpty()) failures +=
                "$language $tier: ${violations.size} rare-word violations, first zero-based days ${violations.take(5)}"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun everyFifthDayPeaksWithinEachTier() {
        for (language in dailyLanguages) for (tier in Tier.entries) {
            val means = dailyPrefix(language, tier, 250).withIndex().groupBy { it.index % 5 }
                .toSortedMap().values.map { phase -> phase.map { it.value.words.size - it.value.autoFound.size }.average() }
            assertTrue("$language $tier effective-word means by phase $means", means.last() > means.dropLast(1).average())
        }
    }
}

internal const val DAILY_SAMPLE = 3650
internal val dailyLanguages = listOf("en", "ru")
private val dailyEngines = dailyLanguages.associateWith { lazy { dailyEngine(it) } }
private val surveys = dailyLanguages.associateWith { language ->
    Tier.entries.associateWith { tier -> lazy { dailyPrefix(language, tier, DAILY_SAMPLE) } }
}

internal fun dailySurvey(language: String, tier: Tier) = surveys.getValue(language).getValue(tier).value

internal fun dailyPrefix(language: String, tier: Tier, days: Int) = List(days) { dailyAt(dailyEngines.getValue(language).value, tier, it) }
