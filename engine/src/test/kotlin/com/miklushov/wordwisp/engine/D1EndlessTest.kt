package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class D1EnglishEasyMediumTest {
    @Test fun wholeCertifiedPools() = checkPools("en", Tier.EASY, Tier.MEDIUM)
}

class D1EnglishHardTest {
    @Test fun wholeCertifiedPool() = checkPools("en", Tier.HARD)
}

class D1EnglishExpertTest {
    @Test fun wholeCertifiedPool() = checkPools("en", Tier.EXPERT)
}

class D1RussianEndlessTest {
    @Test fun wholeCertifiedPools() = checkPools("ru", *Tier.entries.toTypedArray())
}

private fun checkPools(language: String, vararg tiers: Tier) {
    val engine = d1Engine(language)
    val lex = Lexicon(d1Asset(language, "lexicon.bin"))
    val pools = readCertified(d1Asset(language, "certified.bin"), lex)
    val gems = gems(language)
    val rareWheelCounts = gems.groupingBy(::letterKey).eachCount()
    val forbidden = crude(language) + never(language) + if (language == "en") forms() else emptySet()
    val failures = mutableListOf<String>()
    for (tier in tiers) {
        val pool = pools[tier.ordinal].roots.map { lex.words[it] }
        val minimumPool = when (tier) {
            Tier.HARD -> 300
            Tier.EXPERT -> if (language == "en") 400 else 150
            else -> 60
        }
        val minimumGems = when (tier) {
            Tier.HARD -> 1
            Tier.EXPERT -> 2
            else -> 0
        }
        if (pool.toSet().size < minimumPool) failures += "$tier has ${pool.toSet().size} distinct roots, needs $minimumPool"
        val illegalRoots = pool.filter { it in forbidden || (tier < Tier.HARD && it in gems) }
        if (illegalRoots.isNotEmpty()) failures += "$tier has ${illegalRoots.size} forbidden certified roots: ${illegalRoots.take(8)}"
        // One full cycle includes the opening and every later ramp phase. A nonzero salt uses the app path.
        val delivered = mutableSetOf<String>()
        val counts = IntArray(pool.size)
        var illegal = 0
        var initiallyOpen = 0
        for (index in pool.indices) {
            val level = engine.endless(tier, index, 104L)
            delivered += level.root
            val placed = level.words.map(Placed::word)
            if (placed.any { it in forbidden || (tier < Tier.HARD && it in gems) }) illegal++
            if (level.reveal.isNotEmpty()) initiallyOpen++
            counts[index] = placed.count { it in gems }
        }
        assertEquals("$language $tier delivered root coverage", pool.toSet(), delivered)
        val histogram = counts.asIterable().groupingBy { it }.eachCount().toSortedMap()
        val spellable = pool.map { root -> gemCount(root, rareWheelCounts) }
        println("$language $tier roots=${pool.size}, placements=$histogram, mean=${counts.average()}, " +
            "wheels spelling >=1/≥2=${spellable.count { it >= 1 }}/${spellable.count { it >= 2 }}")
        if (minimumGems > 0 && counts.any { it < minimumGems })
            failures += "$tier rare count requires $minimumGems on every board, got $histogram"
        if (tier == Tier.EXPERT && counts.average() < 3.0)
            System.err.println("$language Expert rare count mean ${counts.average()} below the 3.0 target")
        if (illegal > 0) failures += "$tier delivered $illegal boards with forbidden answers"
        if (initiallyOpen > 0) failures += "$tier delivered $initiallyOpen boards with initial letters"
    }
    assertTrue("$language Endless: ${failures.joinToString("; ")}", failures.isEmpty())
}

private fun gemCount(root: String, rareWheelCounts: Map<String, Int>): Int {
    val keys = mutableSetOf("")
    for (letter in letterKey(root)) keys.addAll(keys.map { it + letter })
    return keys.sumOf { rareWheelCounts.getOrDefault(it, 0) }
}
