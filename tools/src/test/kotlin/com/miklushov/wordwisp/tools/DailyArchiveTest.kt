package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyArchiveTest {
    @Test fun placedDailyWordsAreRecognizedAsGridAnswers() {
        val assets = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { it.resolve("app/src/main/assets") }.first(File::isDirectory)
        val engine = Engine(assets.resolve("lexicon.bin").readBytes(), assets.resolve("certified.bin").readBytes())
        for (tier in Tier.entries) {
            val daily = engine.daily(tier, 0)
            for ((index, word) in daily.words.withIndex()) {
                assertEquals(Trace.Grid(index), engine.classify(daily, word.word, emptySet()))
            }
        }
    }
}
