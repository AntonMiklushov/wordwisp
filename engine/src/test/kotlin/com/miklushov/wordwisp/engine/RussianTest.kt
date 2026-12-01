package com.miklushov.wordwisp.engine

import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RussianTest {
    @Test fun r1EndlessGoldens() {
        val levels = russianGolden("endless").asJsonArray.map { it.asJsonObject }
        for (tier in Tier.entries) {
            val fixtures = levels.filter { it["tier"].asString == tier.name.lowercase() }
            assertEquals("$tier golden indices", (0 until 50).toList(), fixtures.map { it["index"].asInt })
            for (v in fixtures) {
                val index = v["index"].asInt
                val where = "$tier[$index]"
                val wheel = v["wheel"].asString
                requireRussianGolden("endless", wheel)
                val level = russianEngine.endless(tier, index)
                assertEquals("$where tier", tier, level.tier)
                assertEquals("$where wheel", wheel, level.wheel)
                assertEquals("$where root", v["root"].asString, level.root)
                assertEquals("$where words", v["words"].asJsonArray.map { it.placed() }, level.words)
                assertEquals("$where reveal", v["reveal"].cellList(), level.reveal)
                assertEquals("$where autoFound", v["autoFound"].asJsonArray.map { it.asInt }, level.autoFound)
                assertEquals("$where difficulty bits", v["difficulty"].asDouble.toRawBits(), level.difficulty.toRawBits())
                assertEquals("$where fallback step", v["step"].asInt, level.step)
                assertEquals("$where operations", v["ops"].asInt, level.ops)
                val grid = OracleGrid(level.words, where)
                assertEquals("$where grid", v["grid"].asJsonArray.map { it.asString },
                    List(grid.height) { r -> CharArray(grid.width) { c -> grid.letters[Cell(r, c)] ?: '.' }.concatToString() })
            }
        }
    }

    @Test fun r1CertifiedRootsGolden() {
        val fixture = russianGolden("certified").asJsonObject
        val expected = Tier.entries.map { tier ->
            fixture.getAsJsonArray(tier.name.lowercase()).map { it.asString }.also { roots ->
                assertTrue("$tier golden certified list is empty", roots.isNotEmpty())
                roots.forEach { requireRussianGolden("certified", it) }
            }
        }
        val lexicon = Lexicon(asset("ru/lexicon.bin"))
        val roots = readCertified(asset("ru/certified.bin"), lexicon)
        for (tier in Tier.entries) {
            assertEquals("$tier certified root order", expected[tier.ordinal], roots[tier.ordinal].roots.map { lexicon.words[it] })
        }
    }

    @Test fun r1BloomGoldens() {
        val runs = russianGolden("bloom").asJsonArray
        assertEquals(3, runs.size())
        for (fixture in runs) {
            val v = fixture.asJsonObject
            val seed = v["seed"].asString.toULong().toLong()
            val stages = v["stages"].asJsonArray
            assertEquals("Bloom seed $seed stage count", 20, stages.size())
            var previous: BloomStage? = null
            for (item in stages) {
                val stage = item.asJsonObject
                val wheel = stage["wheel"].asString
                requireRussianGolden("bloom", wheel)
                val where = "Bloom seed $seed stage ${stage["stage"].asInt}"
                val expected = BloomStage(stage["stage"].asInt, BloomKind.valueOf(stage["kind"].asString.uppercase()),
                    wheel, stage["words"].asJsonArray.map { it.placed() }, stage["added"].asJsonArray.map { it.asString },
                    stage["dissolved"].asJsonArray.map { it.asString }, stage["tabu"].asJsonArray.map { it.asString },
                    stage["used"].asJsonArray.map { it.asString }, stage["ops"].asInt, stage["tried"].asInt)
                val actual = previous?.let { russianEngine.bloomNext(seed, it) } ?: russianEngine.bloomStart(seed)
                assertEquals("$where kind", expected.kind, actual.kind)
                assertEquals("$where wheel", expected.wheel, actual.wheel)
                assertEquals("$where words", expected.words, actual.words)
                assertEquals("$where added", expected.added, actual.added)
                assertEquals("$where dissolved", expected.dissolved, actual.dissolved)
                assertEquals("$where tabu", expected.tabu, actual.tabu)
                assertEquals("$where used", expected.used, actual.used)
                assertEquals("$where operations", expected.ops, actual.ops)
                assertEquals("$where tried", expected.tried, actual.tried)
                assertEquals("$where stage number", expected.stage, actual.stage)
                previous = actual
            }
        }
    }

    @Test fun r1CustomGoldens() {
        val cases = russianGolden("custom").asJsonArray
        assertEquals(20, cases.size())
        for (fixture in cases) {
            val v = fixture.asJsonObject
            val shape = v["cells"].cellList().toSet()
            val seed = v["seed"].asInt
            val where = "${v["shape"].asString} seed $seed"
            val expected = v["result"].asJsonObject
            val filled = expected["ok"].asBoolean
            if (filled) requireRussianGolden("custom", expected["root"].asString)
            val actual = russianEngine.custom(shape, seed)
            assertEquals("$where share code", expected["code"].asString, ShareCode.encode(shape, seed))
            if (filled) {
                assertTrue("$where expected Filled, got $actual", actual is CustomResult.Filled)
                val level = (actual as CustomResult.Filled).level
                assertEquals("$where root", expected["root"].asString, level.root)
                assertEquals("$where wheel length", expected["wheel_len"].asInt, level.wheel.length)
                assertEquals("$where wheel letters", letterKey(level.root), letterKey(level.wheel))
                assertEquals("$where strict fill", expected["strict"].asBoolean, level.step == 0)
                assertEquals("$where operations", expected["ops"].asInt, level.ops)
                assertEquals("$where slot words", expected["words"].asJsonArray.map { it.asString }, level.words.map { it.word })
                val slots = expected["slots"].asJsonArray.map { it.asJsonArray.let { slot -> slot[0].asInt to slot[1].cellList() } }
                assertEquals("$where slots", slots, level.words.map { it.dir to it.cells() })
                assertEquals("$where filled cells", shape, OracleGrid(level.words, where).letters.keys)
            } else {
                assertTrue("$where expected NoFill, got $actual", actual is CustomResult.NoFill)
                assertEquals("$where constrained region", expected["region"].cellList().toSet(),
                    (actual as CustomResult.NoFill).region.toSet())
            }
        }
    }

    @Test fun r2GridAnswersAreCommonFoldedNounLemmas() {
        for ((tier, levels) in endlessSample) {
            // Director ruling: grid caps follow the measured hybrid table in design/russian/hybrid.md.
            val rankCap = when (tier) {
                Tier.EASY -> 17_000
                Tier.MEDIUM -> 40_000
                Tier.HARD -> 40_000
                Tier.EXPERT -> 85_000
            }
            for ((index, level) in levels.withIndex()) {
                val where = "$tier[$index]"
                assertTrue("$where non-folded or non-Cyrillic wheel '${level.wheel}'", russianWord.matches(level.wheel))
                assertTrue("$where empty grid", level.words.isNotEmpty())
                for ((word) in level.words) {
                    assertTrue("$where non-folded or non-Cyrillic grid answer '$word'", russianWord.matches(word))
                    assertTrue("$where '$word' is not a Russian noun lemma ranked within $rankCap", (nounRanks[word] ?: 0) in 1..rankCap)
                }
            }
        }
    }

    @Test fun r3InflectionsVerbsAndYoAreAcceptedAndMatIsNeverListed() {
        val level = Level(Tier.HARD, "котанес", "", listOf(Placed("кот", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        val engine = russianEngine
        assertEquals("кот is the grid noun", Trace.Grid(0), engine.classify(level, "кот", emptySet()))
        assertEquals("кота is an inflection of кот", Trace.Bonus, engine.classify(level, "кота", emptySet()))
        assertEquals("нес is a form of нести", Trace.Bonus, engine.classify(level, "нес", emptySet()))
        assertEquals("НЁС folds to нес before matching the wheel", Trace.Bonus, engine.classify(level, "НЁС", emptySet()))
        val mat = engine.classify(level.copy(wheel = "блянка", words = emptyList()), "бля", emptySet())
        assertTrue("Spellable mat was classified as $mat", mat == Trace.Hidden || mat == Trace.None)
    }

    @Test fun r4EndlessDelivers200DistinctWheelsPerTierWithinTheRanges() {
        for ((tier, levels) in endlessSample) {
            val keys = mutableSetOf<String>()
            for ((index, level) in levels.withIndex()) {
                val where = "$tier[$index]"
                assertEquals("$where tier", tier, level.tier)
                checkTierRanges(where, level)
                assertTrue("$where repeated wheel '${level.wheel}'", keys.add(letterKey(level.wheel)))
            }
            assertEquals("$tier delivered levels", 200, keys.size)
        }
    }

    @Test fun r4DailyDeliversDays0Through59WithDifferentWheels() {
        val seen = mutableMapOf<String, Int>()
        for (day in 0 until 60) {
            val level = russianEngine.daily(day)
            checkTierRanges("Daily $day", level)
            assertTrue("Daily $day non-folded or non-Cyrillic wheel '${level.wheel}'", russianWord.matches(level.wheel))
            val earlier = seen.put(letterKey(level.wheel), day)
            assertEquals("Daily $day repeated the wheel from day $earlier", null, earlier)
        }
    }

    @Test fun r5RussianAssetsFitTheDeflatedApkBudget() {
        val assets = repo.resolve("app/src/main/assets")
        val files = assets.resolve("ru").walkTopDown().filter(File::isFile).toList()
        assertTrue("No shipped assets under app/src/main/assets/ru", files.isNotEmpty())
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.setLevel(Deflater.BEST_COMPRESSION)
            for (file in files) {
                zip.putNextEntry(ZipEntry("assets/${file.relativeTo(assets).invariantSeparatorsPath}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        assertTrue("Deflated Russian assets occupy ${bytes.size()} bytes, over 1,500,000", bytes.size() <= 1_500_000)
    }

    private fun checkTierRanges(where: String, level: Level) {
        val (wheel, effective) = when (level.tier) {
            Tier.EASY -> (5..6) to (4..7)
            Tier.MEDIUM -> (6..6) to (6..9)
            Tier.HARD -> (7..8) to (8..11)
            Tier.EXPERT -> (8..8) to (10..14)
        }
        assertTrue("$where wheel length ${level.wheel.length} outside $wheel", level.wheel.length in wheel)
        val count = level.words.size - OracleGrid(level.words, where).fullyCrossed.size
        assertTrue("$where effective word count $count outside $effective", count in effective)
    }

    private fun requireRussianGolden(name: String, word: String) = assertTrue(
        "design/russian/proto/golden/$name.json contains non-Russian fixture '$word'", russianWord.matches(word),
    )

    // Owner ruling 2026-12-01: Bloom, certified, Custom and Endless snapshot the shipped preview engine.
    // They no longer have golden.py parity: its certified lists differ and its Endless probe can fail.
    private fun russianGolden(name: String) = repo.resolve("design/russian/proto/golden/$name.json")
        .reader(Charsets.UTF_8).use { JsonParser.parseReader(it) }

    companion object {
        private val repo = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { it.resolve("design/russian/README.md").isFile }
        private val russianWord = Regex("[а-я]+")
        private val russianEngine by lazy { Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"), asset("ru/dailies.bin")) }
        private val endlessSample by lazy { Tier.entries.associateWith { tier -> List(200) { russianEngine.endless(tier, it) } } }
        private val nounRanks by lazy {
            val file = repo.resolve("design/russian/answers.tsv")
            assertTrue("Build the pinned Russian noun list per design/russian/README.md: missing ${file.name}", file.isFile)
            file.useLines { lines -> lines.associate { row -> row.substringBefore('\t') to row.substringAfter('\t').toInt() } }
        }
    }
}
