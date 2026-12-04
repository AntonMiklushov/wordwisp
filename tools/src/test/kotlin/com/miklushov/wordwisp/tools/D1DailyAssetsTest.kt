package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.Engine
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class D1DailyAssetsTest {
    @Test fun everyShippedDayPassesTheBuildVerifier() {
        val assets = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { it.resolve("app/src/main/assets") }.first(File::isDirectory)
        for (directory in listOf(assets, assets.resolve("ru"))) {
            fun read(name: String) = directory.resolve("$name.bin").readBytes()
            val lexicon = read("lexicon")
            val engine = Engine(lexicon, read("certified"), read("dailies"))
            val policy = AssetBuilder(lexicon)
            val failures = (0 until 3650).mapNotNull { day ->
                runCatching { verifyDaily(day, engine.daily(day), policy) }.exceptionOrNull()?.message
            }
            assertTrue("${engine.language}: ${failures.size} verification failures, e.g. ${failures.take(10)}",
                failures.isEmpty())
        }
    }
}
