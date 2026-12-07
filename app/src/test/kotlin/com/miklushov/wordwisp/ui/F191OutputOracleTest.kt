package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.*
import com.miklushov.wordwisp.readEngine
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class F191OutputOracleTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "tools/data/grid").isDirectory }
    private val assets get() = RuntimeEnvironment.getApplication().assets

    @Test fun chaosOffMatchesF173InEachBuild() {
        val expected = mapOf(
            "en" to "81dcb22e0db1ca46fd27bfb6f8f8d77f8164eb3e0082f38c43667cca8073ab98",
            "ru" to "4b436255b6895174d06f6471b3fd95ff1c0e598f93752fa3b6f02dfb9088b0e9",
        )
        val fixtures = JSONArray(File(root, "design/generator/final-proto/golden/custom.json").readText())
        val shapes = (0 until fixtures.length()).map(fixtures::getJSONObject)
            .filter { it.getString("shape") in setOf("plus 5x5", "ring 5x4", "comb 7") }
            .map { fixture ->
                val cells = fixture.getJSONArray("cells")
                (0 until cells.length()).map(cells::getJSONArray).map { Cell(it.getInt(0), it.getInt(1)) }.toSet()
            }
        for ((language, sha) in expected) {
            val engine = assets.readEngine(language)
            val digest = MessageDigest.getInstance("SHA-256")
            val changed = MessageDigest.getInstance("SHA-256")
            var first = true
            fun add(value: Any) {
                val original = "$value\n".toByteArray(Charsets.UTF_8)
                digest.update(original)
                changed.update(if (first) original + byteArrayOf(0) else original)
                first = false
            }
            // F173ChaosTest.switchOffKeepsBaseBytes order and fixtures, with the flavor's packaged assets.
            for (tier in Tier.entries) {
                for (index in listOf(0, 9, 63, 151)) {
                    add(engine.endless(tier, index, 777, false))
                    add(engine.daily(tier, index))
                }
                for (seed in listOf(0L, 19L, -19L)) {
                    var stage = engine.bloomStart(seed, tier, false)
                    repeat(20) { index ->
                        add(stage)
                        if (index < 19) stage = engine.bloomNext(seed, stage, tier, false)
                    }
                }
            }
            for (shape in shapes) for (seed in listOf(0, 37, 7919)) {
                add(engine.custom(shape, seed, false))
                add(ShareCode.encode(shape, seed, language, false))
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            fun verify(value: String) = assertEquals("$language F173 switch-off digest", sha, value)
            println("F191 ${f191Flavor() ?: "base"} $language SHA-256=$actual")
            verify(actual)
            val error = assertThrows(AssertionError::class.java) {
                verify(changed.digest().joinToString("") { "%02x".format(it) })
            }
            println("F191 digest guard mutation rejected: ${error.message}")
        }
    }

    @Test fun crudeBonusesRemainAcceptedInEachBuild() {
        for ((language, word) in mapOf("en" to "slut", "ru" to "шлюха")) {
            val engine = assets.readEngine(language)
            val board = Level(Tier.MEDIUM, word, "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
            fun verify(trace: Trace) = assertTrue("$language $word should be a bonus, got $trace", trace is Trace.Bonus)
            assertTrue("$language crude bonus remains in the lexicon", engine.accepts(word))
            verify(engine.classify(board, word, emptySet()))
            val changed = engine.classify(board.copy(wheel = ""), word, emptySet())
            val error = assertThrows(AssertionError::class.java) { verify(changed) }
            println("F191 bonus guard mutation rejected: ${error.message}")
        }
    }
}
