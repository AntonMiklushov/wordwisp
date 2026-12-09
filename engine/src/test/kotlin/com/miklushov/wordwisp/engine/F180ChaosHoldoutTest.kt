package com.miklushov.wordwisp.engine

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class F180ChaosHoldoutTest {
    @Test fun chaoticCustomUsesTheNormalRootRepresentativeRule() {
        for (language in listOf("en", "ru")) {
            val lex = Lexicon(d1Asset(language, "lexicon.bin"))
            val normal = lex.keyed(false) as MutableMap<String, IntArray>
            val chaotic = lex.keyed(true) as MutableMap<String, IntArray>
            val normalKeys = normal.toMap()
            val chaoticKeys = chaotic.toMap()
            val wordsByWheel = lex.words.indices.filter { lex.has(it, ANSWER) || lex.has(it, CHAOS) }
                .groupBy { letterKey(lex.words[it]) }.filterKeys { it.length in 4..8 }
            val filler = lex.words.indices.first { !lex.has(it, ANSWER) && !lex.has(it, CHAOS) }
            lex.flags[filler] = ANSWER.toByte()
            lex.rank[filler] = 1
            lex.scowl[filler] = 0
            lex.logs[filler] = logRank(1)

            // Isolate one wheel and supply a guaranteed slot word. This exposes the
            // named representative without depending on root rotation or layout success.
            fun representative(
                index: MutableMap<String, IntArray>, key: String, ids: IntArray?, mode: Boolean,
            ): String? {
                val slotWord = key.dropLast(1)
                lex.words[filler] = slotWord
                lex.keys[filler] = slotWord
                index.clear()
                if (ids != null) index[key] = ids
                index[slotWord] = intArrayOf(filler)
                val shape = slotWord.indices.map { Cell(0, it) }.toSet()
                return (customFill(lex, shape, 0, mode) as? CustomResult.Filled)?.level?.root
            }

            val admitted = wordsByWheel.entries.count { (key, ids) ->
                val normalPool = if (ids.any { lex.has(it, CHAOS) }) ids.toIntArray() else normalKeys[key]
                val expected = representative(normal, key, normalPool, false)
                val actual = representative(chaotic, key, chaoticKeys[key], true)
                assertEquals("$language Custom representative for wheel $key", expected, actual)
                actual != null
            }
            assertTrue("$language must name at least one representative", admitted > 0)
            println("F180 $language compared ${wordsByWheel.size} wheel keys, naming $admitted representatives")
        }
    }

    @Category(Slow::class) @Test fun measureDirectorHoldoutsAndCheckCustomFills() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "tools/data/grid").isDirectory }
        val shapes = File(root, "design/generator/final-proto/golden/custom.json").reader().use {
            JsonParser.parseReader(it).asJsonArray.map { entry -> entry.asJsonObject }.filter {
                it["shape"].asString in setOf("plus 5x5", "ring 5x4", "comb 7")
            }.map { entry ->
                entry["cells"].asJsonArray.map { cell ->
                    Cell(cell.asJsonArray[0].asInt, cell.asJsonArray[1].asInt)
                }.toSet()
            }
        }
        for (language in listOf("en", "ru")) {
            val curated = File(root, "tools/data/grid/chaos-$language.txt").readLines().toSet()
            val engine = Engine(d1Asset(language, "lexicon.bin"), d1Asset(language, "certified.bin"))
            fun measure(label: String, words: List<String>) {
                println("F180 $language $label chaos=${words.count(curated::contains)}/${words.size}")
            }
            for (tier in Tier.entries) {
                measure("$tier Endless", (5000..5199).flatMap { index ->
                    engine.endless(tier, index, 777, true).words.map(Placed::word)
                })
                measure("$tier Bloom, first 20 stages", (8_000_000L until 8_000_100L).flatMap { seed ->
                    var stage = engine.bloomStart(seed, tier, true)
                    buildList {
                        repeat(20) { index ->
                            addAll(stage.added)
                            if (index < 19) stage = engine.bloomNext(seed, stage, tier, true)
                        }
                    }
                })
                for (day in 5000..5199) {
                    val puzzle = engine.daily(tier, day)
                    assertTrue("$language $tier Daily $day has a chaos root or placement",
                        puzzle.root !in curated && puzzle.words.none { it.word in curated })
                }
            }
            val custom = shapes.flatMap { shape ->
                val top = shape.minOf(Cell::r)
                val left = shape.minOf(Cell::c)
                val normalized = shape.map { Cell(it.r - top, it.c - left) }.toSet()
                val expectedSlots = runs(normalized).toSet()
                for (seed in 4_000_000 until 4_000_100) {
                    val code = ShareCode.encode(shape, seed, language, true)
                    assertEquals(code, ShareCode.encode(ShareCode.decode(code)))
                    assertTrue("Normal and chaotic codes collide", ShareCode.encode(shape, seed, language) != code)
                }
                (4_000_000 until 4_000_100).flatMap seedResults@ { seed ->
                    val fill = engine.custom(shape, seed, true) as? CustomResult.Filled ?: return@seedResults emptyList()
                    val level = fill.level
                    val words = level.words.map(Placed::word)
                    val actualSlots = level.words.map { Slot(it.dir, it.cells()) }.toSet()
                    assertEquals("$language Custom seed $seed slots", expectedSlots, actualSlots)
                    assertEquals("$language Custom seed $seed distinct words", words.size, words.toSet().size)
                    assertTrue("$language Custom seed $seed wheel", words.all { canSpell(it, level.wheel) })
                    val letters = level.words.flatMap { it.cells().zip(it.word.toList()) }.groupBy({ it.first }, { it.second })
                    assertEquals("$language Custom seed $seed fills the shape", normalized, letters.keys)
                    assertTrue("$language Custom seed $seed crossing letters", letters.values.all { it.toSet().size == 1 })
                    words
                }
            }
            measure("Custom", custom)
        }
    }
}
