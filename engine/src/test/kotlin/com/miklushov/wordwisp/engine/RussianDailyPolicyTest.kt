package com.miklushov.wordwisp.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class RussianDailyPolicyTest {
    @Test fun archiveExcludesOwnerReviewedAnswers() {
        // Owner ruling 2026-12-01: rebuild the Russian preview archive without these grid answers.
        val bonusOnly = setOf("очко", "оргия", "кал", "рвота", "труп", "наркотик", "оспа", "попка")
        val archive = asset("ru/dailies.bin")
        val count = DailyAssetBuilder(archive, russian = true).count
        val dailies = DailyArchive(archive, Alphabet.RUSSIAN)
        for (day in 0 until count) {
            val excluded = dailies[day].words.map { it.word }.filter { it in bonusOnly }
            assertTrue("Russian Daily index $day contains bonus-only answers: $excluded", excluded.isEmpty())
        }
        println("Russian Daily policy: $count boards, 0 placements of the eight bonus-only words")
    }
}
