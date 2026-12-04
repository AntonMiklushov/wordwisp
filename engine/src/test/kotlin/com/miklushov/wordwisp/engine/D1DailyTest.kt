package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class D1DailyTest {
    @Test fun allDaysAreMediumUnrevealedAndFreeOfExcludedWords() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val forbidden = crude(language) + never(language) + gems(language) +
                if (language == "en") forms() else emptySet()
            val days = (0 until 3650).map(engine::daily)
            assertThrows(IllegalArgumentException::class.java) { engine.daily(-1) }
            assertThrows(IllegalArgumentException::class.java) { engine.daily(3650) }
            val tiers = days.groupingBy(Level::tier).eachCount()
            if (tiers != mapOf(Tier.MEDIUM to 3650)) failures += "$language tier counts $tiers"
            val reveals = days.count { it.reveal.isNotEmpty() }
            if (reveals > 0) failures += "$language $reveals Dailies with initial letters"
            val illegal = days.flatMap { it.words.map(Placed::word) + it.root }.filter { it in forbidden }.toSet()
            if (illegal.isNotEmpty()) failures += "$language ${illegal.size} excluded Daily answers, e.g. ${illegal.take(12)}"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test fun wheelsWaitAsLongAsTheCertifiedMediumPoolAllowsAndDoNotRepeatGrids() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val lex = Lexicon(d1Asset(language, "lexicon.bin"))
            val medium = readCertified(d1Asset(language, "certified.bin"), lex)[Tier.MEDIUM.ordinal]
            val pool = medium.roots.map { letterKey(lex.words[it]) }.toSet()
            val last = pool.associateWith { -1 }.toMutableMap()
            val grids = mutableMapOf<String, MutableSet<Set<Placed>>>()
            val gaps = mutableListOf<Int>()
            val problems = mutableListOf<String>()
            for (day in 0 until 3650) {
                val level = engine.daily(day)
                val wheel = letterKey(level.wheel)
                val oldest = pool.minOf { last.getValue(it) }
                if (wheel !in pool) problems += "day $day wheel $wheel is outside the Medium pool"
                val previous = last.put(wheel, day) ?: -1
                if (previous != oldest) problems += "day $day wheel last used $previous, oldest eligible $oldest"
                if (previous >= 0) gaps += day - previous
                if (!grids.getOrPut(wheel) { mutableSetOf() }.add(level.words.toSet()))
                    problems += "day $day repeats an earlier grid for $wheel"
            }
            val min = gaps.minOrNull()
            println("$language Medium pool=${pool.size}; Daily wheels=${grids.size}; min gap=$min; mean gap=${gaps.average()}")
            if (min != null && min < 60) problems += "minimum gap $min, needs 60"
            if (problems.isNotEmpty()) failures += "$language ${problems.size} problems: ${problems.take(6)}"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }
}
