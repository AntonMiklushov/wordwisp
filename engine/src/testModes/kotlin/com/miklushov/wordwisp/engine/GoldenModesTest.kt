package com.miklushov.wordwisp.engine

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Compile this source directory with src/test/kotlin once FINAL §10's mode APIs land.
class GoldenModesTest {
    @Test
    fun customFillsAndNoFillRegion() {
        val engine = shippedEngine()
        val cases = golden("custom").asJsonArray
        assertEquals(20, cases.size())
        for (fixture in cases) {
            val v = fixture.asJsonObject
            val shape = v["cells"].cellList().toSet()
            val seed = v["seed"].asInt
            val context = "${v["shape"].asString} seed $seed"
            val expected = v["result"].asJsonObject
            assertTrue("$context shape errors", engine.shapeErrors(shape).isEmpty())

            val actual = engine.custom(shape, seed)
            assertEquals("$context share code", expected["code"].asString, ShareCode.encode(shape, seed))
            if (expected["ok"].asBoolean) {
                assertTrue("$context expected Filled, got $actual", actual is CustomResult.Filled)
                val level: Level = (actual as CustomResult.Filled).level
                val slots = expected["slots"].asJsonArray
                val words = expected["words"].asJsonArray
                assertEquals("$context slot count", slots.size(), words.size())
                val placements = slots.mapIndexed { index, slot ->
                    val row = slot.asJsonArray
                    val start = row[1].cellList().first()
                    Placed(words[index].asString, start.r, start.c, row[0].asInt)
                }
                assertEquals("$context slot words", placements.toSet(), level.words.toSet())
                assertEquals("$context root", expected["root"].asString, level.root)
                assertEquals("$context wheel length", expected["wheel_len"].asInt, level.wheel.length)
                assertEquals("$context wheel letters", letterKey(level.root), letterKey(level.wheel))
                val grid = OracleGrid(level.words, context)
                grid.checkRunsAndConnectivity()
                assertEquals("$context filled cells", shape, grid.letters.keys)
                assertTrue("$context unspellable slot", level.words.all { canSpell(it.word, level.wheel) })
                val shifted = shape.map { Cell(it.r + 6, it.c + 4) }.toSet()
                val decoded = ShareCode.decode(ShareCode.encode(shifted, seed))
                val shared = engine.custom(decoded.cells.toSet(), decoded.seed)
                assertTrue("$context expected shifted fill, got $shared", shared is CustomResult.Filled)
                assertEquals("$context shifted share fill", level, (shared as CustomResult.Filled).level)
            } else {
                assertTrue("$context expected NoFill, got $actual", actual is CustomResult.NoFill)
                assertEquals("$context most constrained region", expected["region"].cellList().toSet(),
                    (actual as CustomResult.NoFill).region.toSet())
            }
        }

        val invalid = setOf(Cell(0, 0), Cell(0, 1))
        assertTrue("two-cell run must be reported", engine.shapeErrors(invalid).isNotEmpty())
        assertTrue("two-cell run must be rejected", engine.custom(invalid, 1) is CustomResult.Invalid)
    }

    @Test
    fun shareCodesEncodeDecodeAndRejectCorruptions() {
        checkShareCodeVectors(golden("sharecode").asJsonObject, "en")
        checkShareCodeVectors(russianGolden("sharecode").asJsonObject, "ru")
    }

    private fun checkShareCodeVectors(cases: JsonObject, language: String) {
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        for (fixture in cases["pairs"].asJsonArray) {
            val v = fixture.asJsonObject
            val code = v["code"].asString
            val cells = v["cells"].cellList().toSet()
            val expected = v["decoded"].asJsonObject
            val explicit = Decoded(cells, v["seed"].asInt, expected["gen_version"].asInt,
                expected["dict_version"].asInt, language)
            assertEquals("encode pinned version $code", code, ShareCode.encode(explicit))

            val decoded = ShareCode.decode(code)
            assertEquals("$code language", language, decoded.language)
            assertEquals("$code cells", expected["cells"].cellList().toSet(), decoded.cells.toSet())
            assertEquals("$code seed", expected["seed"].asInt, decoded.seed)
            assertEquals("$code generator version", expected["gen_version"].asInt, decoded.genVersion)
            assertEquals("$code dictionary version", expected["dict_version"].asInt, decoded.dictVersion)

            for (index in code.indices) {
                for (ch in alphabet) {
                    if (code[index] == ch) continue
                    val corrupt = code.replaceRange(index, index + 1, ch.toString())
                    val result = try {
                        ShareCode.decode(corrupt)
                    } catch (_: IllegalArgumentException) {
                        continue
                    }
                    assertEquals("$code substitution $corrupt changed the decoded puzzle", decoded, result)
                }
            }
        }
        for (fixture in cases["rejected"].asJsonArray) {
            val v = fixture.asJsonObject
            val code = v["code"].asString
            val failure = assertThrows(code, IllegalArgumentException::class.java) { ShareCode.decode(code) }
            assertEquals(code, v["error"].asString, failure.message)
        }
    }

    @Test
    fun bloomGoldenRunsNeverReusePlacedWords() {
        val engine = shippedEngine()
        val runs = golden("bloom").asJsonArray
        assertEquals(3, runs.size())
        for (fixture in runs) {
            val v = fixture.asJsonObject
            val seed = v["seed"].asLong
            val stages = v["stages"].asJsonArray
            assertEquals("Bloom seed $seed length", 20, stages.size())
            var previous: BloomStage? = null
            for ((index, expected) in stages.withIndex()) {
                val context = "Bloom seed $seed stage ${index + 1}"
                val oldWords = previous?.words.orEmpty().associateBy { it.word }
                val used = previous?.used.orEmpty().toList()
                val stage = previous?.let { engine.bloomNext(seed, it) } ?: engine.bloomStart(seed)
                assertBloomStage(expected.asJsonObject, stage, context)
                val newWords = stage.words.associateBy { it.word }
                assertEquals("$context added words", newWords.keys - oldWords.keys, stage.added.toSet())
                assertEquals("$context dissolved words", oldWords.keys - newWords.keys, stage.dissolved.toSet())
                for ((word, placement) in oldWords) {
                    if (word !in stage.dissolved) assertEquals("$context frozen $word", placement, newWords[word])
                }
                assertTrue("$context repeated a previously placed word", stage.added.none { it in used })
                assertEquals("$context append-only used history", used + stage.added, stage.used)
                assertEquals("$context duplicate in used history", stage.used.size, stage.used.toSet().size)
                assertTrue("$context wheel cannot spell a new word", stage.added.all { canSpell(it, stage.wheel) })
                val grid = OracleGrid(stage.words, context)
                grid.checkRunsAndConnectivity()
                grid.checkNoHangs()
                assertTrue("$context fixed 10×8 box", grid.width <= 10 && grid.height <= 8)
                previous = stage
            }
        }
    }

    @Test
    fun bloomJsonSaveContinuesInAFreshEngine() {
        val gson = Gson()
        for (fixture in golden("bloom").asJsonArray) {
            val v = fixture.asJsonObject
            val seed = v["seed"].asLong
            val engine = shippedEngine()
            var uninterrupted = engine.bloomStart(seed)
            repeat(5) { uninterrupted = engine.bloomNext(seed, uninterrupted) }
            val save = BloomSave(seed, uninterrupted)
            val loaded = gson.fromJson(gson.toJson(save), BloomSave::class.java)
            assertEquals("Bloom seed $seed serialized stage six", save, loaded)
            val resumedEngine = shippedEngine()
            var resumed = loaded.stage
            for (stage in 7..20) {
                uninterrupted = engine.bloomNext(seed, uninterrupted)
                resumed = resumedEngine.bloomNext(loaded.seed, resumed)
                assertEquals("Bloom seed $seed resumed stage $stage", uninterrupted, resumed)
            }
        }
    }

    private fun assertBloomStage(expected: JsonObject, stage: BloomStage, context: String) {
        assertEquals("$context stage", expected["stage"].asInt, stage.stage)
        assertEquals("$context kind", expected["kind"].asString, stage.kind.toString().lowercase(Locale.ROOT))
        assertEquals("$context wheel", expected["wheel"].asString, stage.wheel)
        assertEquals("$context placements", expected["words"].asJsonArray.map { it.placed() }, stage.words)
        assertEquals("$context added", expected["added"].asJsonArray.map { it.asString }, stage.added)
        assertEquals("$context dissolved", expected["dissolved"].asJsonArray.map { it.asString }, stage.dissolved)
        assertEquals("$context tabu", expected["tabu"].asJsonArray.map { it.asString }, stage.tabu)
        assertEquals("$context used", expected["used"].asJsonArray.map { it.asString }, stage.used)
    }

    private data class BloomSave(val seed: Long, val stage: BloomStage)
}
