package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class D1DailyAssetsTest {
    @Test fun noDailyArchiveIsBundled() {
        val assets = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { it.resolve("app/src/main/assets") }.first(File::isDirectory)
        for (path in listOf("dailies.bin", "ru/dailies.bin")) {
            assertFalse("Obsolete Daily archive is still bundled: $path", assets.resolve(path).exists())
        }
    }

    @Test fun generatedDaysPassTheGridVerifier() {
        val assets = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { it.resolve("app/src/main/assets") }.first(File::isDirectory)
        for (directory in listOf(assets, assets.resolve("ru"))) {
            fun read(name: String) = directory.resolve("$name.bin").readBytes()
            val lexicon = read("lexicon")
            val engine = Engine(lexicon, read("certified"))
            val policy = AssetBuilder(lexicon)
            for (tier in Tier.entries) {
                val failures = (0 until 60).mapNotNull { day ->
                    runCatching { verifyGeneratedDaily(day, engine.daily(tier, day), policy) }.exceptionOrNull()?.message
                }
                assertTrue("${engine.language} $tier: ${failures.size} failures, e.g. ${failures.take(10)}", failures.isEmpty())
            }
        }
    }
}
