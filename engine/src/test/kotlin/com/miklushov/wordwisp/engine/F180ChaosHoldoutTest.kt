package com.miklushov.wordwisp.engine

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F180ChaosHoldoutTest {
    @Test fun chaoticCustomRootMustPassTheNormalRootRankCap() {
        val engine = Engine(d1Asset("en", "lexicon.bin"), d1Asset("en", "certified.bin"))
        val shape = (0..2).map { Cell(0, it) }.toSet()
        val normal = engine.custom(shape, 17) as CustomResult.Filled
        val chaotic = engine.custom(shape, 17, true) as CustomResult.Filled
        val root = chaotic.level.root
        val cap = Tier.HARD.rules.rootRank
        assertTrue("Custom picked chaotic root '$root' at rank ${engine.wordRank(root)} above $cap " +
            "(normal root '${normal.level.root}')", engine.wordRank(root) in 1..cap)
    }

    @Test fun measureDirectorHoldoutsAndCheckCustomFills() {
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
