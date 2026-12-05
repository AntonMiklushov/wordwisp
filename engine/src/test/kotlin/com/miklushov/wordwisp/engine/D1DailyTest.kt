package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class D1DailyTest {
    @Test fun selectedTierAndNoOpenLetters() {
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

    @Test fun wheelsWaitSixtyDaysPerTierAndLanguageWithinOneGeneratorVersion() {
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

    @Test fun reportCrossTierWheelRepeats() {
        for (language in dailyLanguages) {
            var sameDay = 0
            var nearby = 0
            val prior = mutableMapOf<Pair<Tier, String>, ArrayDeque<Int>>()
            for (day in 0 until DAILY_SAMPLE) for (tier in Tier.entries) {
                val wheel = letterKey(dailySurvey(language, tier)[day].wheel)
                for (other in Tier.entries - tier) {
                    val matches = prior[other to wheel] ?: continue
                    while (matches.firstOrNull()?.let { day - it >= 60 } == true) matches.removeFirst()
                    sameDay += matches.count { day < 365 && it == day }
                    nearby += matches.size
                }
                prior.getOrPut(tier to wheel) { ArrayDeque() }.addLast(day)
            }
            println("$language cross-tier wheel pairs: same day (first 365)=$sameDay, gap 0–59 (first $DAILY_SAMPLE)=$nearby")
        }
    }

    @Test fun rareWordsFollowTheTier() {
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
            val means = dailySurvey(language, tier).take(250).withIndex().groupBy { it.index % 5 }
                .toSortedMap().values.map { phase -> phase.map { it.value.words.size - it.value.autoFound.size }.average() }
            assertTrue("$language $tier effective-word means by phase $means", means.last() > means.dropLast(1).average())
        }
    }
}

internal const val DAILY_SAMPLE = 3650
internal val dailyLanguages = listOf("en", "ru")
private val surveys = dailyLanguages.associateWith { language ->
    val engine by lazy { dailyEngine(language) }
    Tier.entries.associateWith { tier -> lazy { List(DAILY_SAMPLE) { dailyAt(engine, tier, it) } } }
}

internal fun dailySurvey(language: String, tier: Tier) = surveys.getValue(language).getValue(tier).value
