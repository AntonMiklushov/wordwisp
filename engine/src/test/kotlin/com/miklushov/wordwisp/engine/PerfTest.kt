package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class PerfTest {
    @Test fun easyLevels() = checkTime(Tier.EASY, meanLimit = 100.0)
    @Test fun mediumLevels() = checkTime(Tier.MEDIUM, meanLimit = 100.0)
    @Test fun hardLevels() = checkTime(Tier.HARD, meanLimit = 100.0)
    @Test fun expertLevels() = checkTime(Tier.EXPERT, meanLimit = 200.0, maxLimit = 1500.0)

    private fun checkTime(tier: Tier, meanLimit: Double, maxLimit: Double? = null) {
        val engine = shippedEngine()
        val durations = (50..249).map { index ->
            val start = System.nanoTime()
            engine.endless(tier, index)
            System.nanoTime() - start
        }
        val meanMs = durations.average() / 1_000_000
        assertTrue("$tier mean $meanMs ms, limit $meanLimit ms", meanMs < meanLimit)
        if (maxLimit != null) {
            val slowest = durations.indices.maxBy { durations[it] }
            val maxMs = durations[slowest] / 1_000_000.0
            assertTrue("$tier[${slowest + 50}] took $maxMs ms, limit $maxLimit ms", maxMs < maxLimit)
        }
    }
}
