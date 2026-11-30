package com.miklushov.wordwisp.engine

import org.junit.Assert.assertNotEquals
import org.junit.Test

class EndlessCycleTest {
    @Test
    fun layoutChangesWhenTheTierPoolCycles() {
        val engine = shippedEngine()
        val certified = golden("certified").asJsonObject
        for (tier in Tier.entries) {
            val pool = certified.getAsJsonArray(tier.name.lowercase()).size()
            for (index in 0..19) {
                val first = engine.endless(tier, index)
                val next = engine.endless(tier, index + pool)
                assertNotEquals("$tier root at $index", first.root, next.root)
                assertNotEquals("$tier layout at $index", first.words.toSet(), next.words.toSet())
            }
        }
    }
}
