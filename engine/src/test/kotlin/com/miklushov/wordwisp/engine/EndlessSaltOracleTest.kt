package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class EndlessSaltOracleTest {
    @Test fun o1DefaultAndExplicitZeroMatch() = forEachTier { ladder, tier, roots ->
        val indices = (0 until 50).toList() + listOf(roots.lastIndex, roots.size, roots.size + 1)
        for (index in indices) {
            assertEquals("${ladder.language} $tier #${index + 1} with explicit salt 0",
                ladder.engine.endless(tier, index), ladder.engine.endless(tier, index, 0L))
        }
    }

    @Category(Slow::class) @Test fun twoHundredInstallsDrawFromTheWiderOpeningPool() = forEachTier { ladder, tier, roots ->
        val pool = ladder.pools[tier.ordinal]
        val opening = roots.take(pool.openingCount).toSet()
        assertEquals("Duplicate opening roots", pool.openingCount, opening.size)
        val efforts = ladder.openingEfforts(tier)
        val effortRange = tier.rules.effective.first.toDouble()..efforts.max().toDouble()
        val obvious = ladder.obviousAnswers(tier) -
            if (tier <= Tier.MEDIUM) gems(ladder.language) else emptySet()
        val requiredByRoot = mutableMapOf<String, List<String>>()
        val rng = Rng(20261201L)
        val where = "${ladder.language} $tier"
        val counts = List(200) {
            val salt = rng.next()
            val seen = mutableSetOf<String>()
            List(10) { index ->
                val level = ladder.engine.endless(tier, index, salt)
                val at = "$where salt=$salt #${index + 1}"
                assertTrue("$at root ${level.root} outside opening pool", level.root in opening)
                assertTrue("$at repeated ${level.root}", seen.add(level.root))
                assertTrue("$at effort ${level.difficulty} outside $effortRange", level.difficulty in effortRange)
                val required = requiredByRoot.getOrPut(level.root) { obvious.filter { canSpell(it, level.wheel) } }
                val missing = required - level.words.map { it.word }.toSet()
                assertTrue("$at missing obvious answers $missing", missing.isEmpty())
                level.root
            }.first()
        }.groupingBy { it }.eachCount()
        val common = counts.values.max()
        val minimum = minOf(pool.openingCount, 30)
        println("$where K=${pool.openingCount}, effort=$effortRange, distinct=${counts.size}, most common=$common/200")
        assertTrue("$where level 1: ${counts.size} distinct roots, need $minimum", counts.size >= minimum)
        assertTrue("$where level 1: most common root appeared $common/200 times, limit 12", common <= 12)
    }

    @Category(Slow::class) @Test fun o2InstallLaddersVary() = forEachTier { ladder, tier, roots ->
        // 1 and Long.MIN_VALUE + 1 differ only in the high bit.
        val salts = (1L..18L).toList() + listOf(Long.MIN_VALUE + 1, Long.MAX_VALUE)
        val sequences = salts.associateWith { salt ->
            List(30) { index -> ladder.engine.endless(tier, index, salt).root }
        }
        val minimum = minOf(10, roots.take(ladder.pools[tier.ordinal].openingCount).distinct().size)
        val distinct = sequences.values.map { it.first() }.toSet()
        val where = "${ladder.language} $tier"
        assertTrue("$where level 1: ${distinct.size} distinct roots, need $minimum: $distinct", distinct.size >= minimum)
        for ((salt, sequence) in sequences) {
            for ((other, second) in sequences) {
                if (salt >= other) continue
                val matches = sequence.indices.count { sequence[it] == second[it] }
                assertTrue("$where salts $salt and $other match at $matches/30 positions, limit 6", matches <= 6)
            }
        }
    }

    @Category(Slow::class) @Test fun o3SaltedLaddersKeepTheCycleOnboardingAndRamp() = forEachTier { ladder, tier, roots ->
        val lowerPhases = roots.take(roots.size / 5 * 3).toSet()
        val obvious = ladder.obviousAnswers(tier)
        val range = when (tier) {
            Tier.EASY -> 4..7
            Tier.MEDIUM -> 6..9
            Tier.HARD -> 8..11
            Tier.EXPERT -> 10..14
        }
        for (salt in listOf(1L, Long.MIN_VALUE)) {
            val where = "${ladder.language} $tier salt $salt"
            val seen = mutableSetOf<String>()
            val totals = IntArray(5)
            for (index in roots.indices) {
                val level = ladder.engine.endless(tier, index, salt)
                val at = "$where #${index + 1}"
                assertTrue("$at repeated root ${level.root} during the first cycle", seen.add(level.root))
                val effective = level.words.size - level.autoFound.size
                assertTrue("$at has $effective effective words, expected $range", effective in range)
                if (index < 250) totals[index % 5] += effective
                if (index < 10) {
                    assertTrue("$at opening root ${level.root} lies outside the lower three phases",
                        level.root in lowerPhases)
                    val required = obvious.filter { canSpell(it, level.wheel) }
                    val missing = required - level.words.map { it.word }.toSet()
                    assertTrue("$at missing obvious answers $missing", missing.isEmpty())
                }
            }
            assertEquals("$where certified roots delivered in the first cycle", roots.toSet(), seen)
            val means = totals.map { it / 50.0 }
            assertTrue("$where fifth position must peak: $means", means[4] > means.take(4).average())
            for (position in 0..2) {
                assertTrue("$where ramp falls from position ${position + 1} to ${position + 2}: $means",
                    means[position] <= means[position + 1] + 0.1)
            }
        }
    }

    @Test fun o4SaltedLevelsAreIndependentOfGenerationOrder() = forEachTier { ladder, tier, roots ->
        val fresh = ladder.newEngine()
        val indices = listOf(0, 9, 10, 29, roots.lastIndex, roots.size, roots.size + 1)
        for (salt in listOf(1L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            val levels = indices.associateWith { ladder.engine.endless(tier, it, salt) }
            for (index in indices.asReversed()) {
                assertEquals("${ladder.language} $tier #${index + 1} salt $salt",
                    levels.getValue(index), fresh.endless(tier, index, salt))
            }
        }
    }

    @Test fun o5SaltedGenerationMedianStaysWithinOneAndAHalfTimesZero() = forEachTier { ladder, tier, _ ->
        val engine = ladder.engine
        val salt = Long.MAX_VALUE
        for (index in 40 until 50) {
            engine.endless(tier, index, 0L)
            engine.endless(tier, index, salt)
        }
        fun time(index: Int, seed: Long): Long {
            val start = System.nanoTime()
            engine.endless(tier, index, seed)
            return System.nanoTime() - start
        }
        val zero = mutableListOf<Long>()
        val salted = mutableListOf<Long>()
        for (index in 50 until 100) {
            if (index % 2 == 0) {
                zero += time(index, 0L)
                salted += time(index, salt)
            } else {
                salted += time(index, salt)
                zero += time(index, 0L)
            }
        }
        val zeroMs = medianMs(zero)
        val saltedMs = medianMs(salted)
        println("${ladder.language} $tier median zero=$zeroMs ms, salted=$saltedMs ms")
        assertTrue("${ladder.language} $tier salted median $saltedMs ms exceeds 1.5 × $zeroMs ms",
            saltedMs <= 1.5 * zeroMs)
    }

    @Test fun olderCertifiedAssetsDefaultToTenOpeningCandidates() {
        val lex = Lexicon(asset("lexicon.bin"))
        val current = readCertified(asset("certified.bin"), lex)
        val legacy = readCertified(AssetBuilder.certified(current.map { it.roots }), lex)
        for (tier in Tier.entries) {
            val i = tier.ordinal
            assertTrue(current[i].roots.contentEquals(legacy[i].roots))
            assertEquals(10, legacy[i].openingCount)
        }
    }

    private fun medianMs(times: List<Long>): Double {
        val sorted = times.sorted()
        return (sorted[24] + sorted[25]) / 2_000_000.0
    }

    private fun forEachTier(check: (Ladder, Tier, List<String>) -> Unit) {
        for (language in listOf("en", "ru")) {
            val ladder = Ladder(language)
            for (tier in Tier.entries) check(ladder, tier, ladder.roots[tier.ordinal])
        }
    }

    private class Ladder(val language: String) {
        private val prefix = if (language == "en") "" else "ru/"
        private val lexicon = asset("${prefix}lexicon.bin")
        private val certified = asset("${prefix}certified.bin")
        private val lex = Lexicon(lexicon)
        val engine = newEngine()
        val pools = readCertified(certified, lex)
        val roots = pools.map { pool -> pool.roots.map { lex.words[it] } }

        fun openingEfforts(tier: Tier): List<Int> {
            val pool = pools[tier.ordinal]
            return pool.roots.take(pool.openingCount).map { id ->
                val fit = checkNotNull(probe(lex, tier, id))
                assertEquals("$language $tier ${lex.words[id]} probe coverage", 1.0, fit.coverage, 0.0)
                fit.effort
            }.also { assertEquals("$language $tier opening effort order", it.sorted(), it) }
        }

        fun newEngine() = Engine(lexicon, certified)

        // CONCEPT.md, Level generator §3. Russian Expert uses the primary noun ranks.
        fun obviousAnswers(tier: Tier): List<String> {
            val expert = tier == Tier.EXPERT
            val english = language == "en"
            return lex.words.indices.mapNotNull { id ->
                val word = lex.words[id]
                val rank = lex.answerRank(id, primary = !english && expert)
                val spellingCap = if (word.length == 3 || tier <= Tier.MEDIUM) 35 else 50
                val rankCap = if (word.length >= 5) 12_000 else 5_000
                word.takeIf {
                    lex.has(id, ANSWER) && word.length >= (if (expert) 4 else 3) && rank in 1..rankCap &&
                        (!english || lex.scowl[id] <= spellingCap)
                }
            }
        }
    }
}
