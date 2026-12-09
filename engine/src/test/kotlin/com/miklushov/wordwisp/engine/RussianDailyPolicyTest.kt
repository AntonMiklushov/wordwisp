package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class RussianDailyPolicyTest {
    @Category(Slow::class) @Test fun generatedDailiesExcludeOwnerReviewedAnswers() {
        // Owner ruling 2026-12-01: these eight words stay bonus-only.
        val bonusOnly = setOf("очко", "оргия", "кал", "рвота", "труп", "наркотик", "оспа", "попка")
        for (tier in Tier.entries) for ((day, level) in dailySurvey("ru", tier).withIndex()) {
            val excluded = level.words.map { it.word }.filter { it in bonusOnly }
            assertTrue("Russian Daily $tier day $day contains bonus-only answers: $excluded", excluded.isEmpty())
        }
    }
}
