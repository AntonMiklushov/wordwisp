package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class DailyGateTest {
    @Category(Slow::class) @Test fun dailyGridsExcludeInsultsNeverAndCrudeWordsAndEnglishForms() {
        val failures = mutableListOf<String>()
        for (language in dailyLanguages) {
            val forbidden = never(language) + insults(language) + crude(language) +
                (if (language == "en") forms() else emptySet())
            val placements = mutableListOf<String>()
            var count = 0
            for (tier in Tier.entries) for ((day, level) in dailySurvey(language, tier).withIndex()) {
                for (word in (level.words.map(Placed::word) + level.root).toSet().intersect(forbidden)) {
                    count++
                    if (placements.size < 12 || word == "негритос") placements += "$tier day $day $word"
                }
            }
            if (count != 0) failures += "$language: $count forbidden placements, including $placements"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
