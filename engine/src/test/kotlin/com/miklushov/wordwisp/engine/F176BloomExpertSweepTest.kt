package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class F176BloomExpertSweepTest {
    @Test fun expertOnlyResetsWhenTheReferenceAlsoResets() {
        val mismatches = listOf("English" to "lexicon.bin", "Russian" to "ru/lexicon.bin").map { (language, name) ->
            val lex = Lexicon(asset(name))
            val expert = Bloom(lex, Tier.EXPERT)
            // The base rules use rare for both admission and the gate, so use the Hard reference.
            val reference = Bloom(lex, Tier.HARD)
            var resets = 0
            var referenceGrows = 0
            var firstMismatch: String? = null
            for (seed in 6000L until 6100L) {
                var stage = expert.start(seed)
                for (number in 2..30) {
                    val next = expert.next(seed, stage)
                    if (next.kind == BloomKind.RESET) {
                        resets++
                        val alternative = reference.next(seed, stage)
                        if (alternative.kind != BloomKind.RESET) {
                            referenceGrows++
                            if (firstMismatch == null) {
                                firstMismatch = "seed $seed stage $number: Expert RESET, Hard ${alternative.kind} adds ${alternative.added}"
                            }
                        }
                    }
                    stage = next
                }
            }
            val summary = "$language: $resets Expert resets, $referenceGrows where Hard grows"
            println(summary)
            firstMismatch?.let { "$summary (first: $it)" }
        }.filterNotNull()
        assertTrue("Expert must grow when the reference can extend the same stage:\n${mismatches.joinToString("\n")}",
            mismatches.isEmpty())
    }
}
