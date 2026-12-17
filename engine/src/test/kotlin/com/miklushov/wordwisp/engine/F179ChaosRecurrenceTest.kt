package com.miklushov.wordwisp.engine

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class F179ChaosRecurrenceTest {
    @Category(Slow::class) @Test fun chaosRootsWaitAtLeastOneCertifiedCycleBeforeRecurring() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "tools/data/grid").isDirectory }
        val violations = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val chaos = File(root, "tools/data/grid/chaos-$language.txt").readLines().toSet()
            val lexicon = d1Asset(language, "lexicon.bin")
            val certified = d1Asset(language, "certified.bin")
            val pools = readCertified(certified, Lexicon(lexicon))
            val engine = Engine(lexicon, certified)
            for (tier in Tier.entries) for (salt in listOf(0L, 777L)) {
                val pool = pools[tier.ordinal]
                val cycle = pool.roots.size
                val context = "$language $tier salt=$salt N=$cycle"
                val lastSeen = mutableMapOf<String, Int>()
                var minChaosGap: Int? = null
                var shortChaosGap: String? = null
                for (index in 0 until 3 * cycle) {
                    val word = engine.endless(tier, index, salt, chaotic = true).root
                    if (word !in chaos) continue
                    if (index < minOf(10, pool.openingCount)) {
                        violations.add("$context onboarding root '$word' at $index")
                    }
                    val previous = lastSeen.put(word, index) ?: continue
                    val gap = index - previous
                    minChaosGap = minOf(gap, minChaosGap ?: gap)
                    if (gap < cycle && shortChaosGap == null) {
                        shortChaosGap = "$context '$word' at $previous and $index (gap $gap)"
                    }
                }
                println("$context min chaos recurrence gap=${minChaosGap ?: "none"}")
                shortChaosGap?.let(violations::add)
            }
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
    }
}
