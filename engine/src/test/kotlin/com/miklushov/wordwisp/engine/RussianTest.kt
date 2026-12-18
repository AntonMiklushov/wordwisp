package com.miklushov.wordwisp.engine

import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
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
                assertEquals("$where golden reveal", emptyList<Cell>(), v["reveal"].cellList())
                assertTrue("$where starts closed", level.reveal.isEmpty())
                assertEquals("$where autoFound", v["autoFound"].asJsonArray.map { it.asInt }, level.autoFound)
                assertEquals("$where difficulty bits", v["difficulty"].asDouble.toRawBits(), level.difficulty.toRawBits())
                assertEquals("$where fallback step", v["step"].asInt, level.step)
                assertEquals("$where operations", v["ops"].asInt, level.ops)
                val grid = OracleGrid(level.words, where)
                grid.checkRunsAndConnectivity()
                grid.checkNoHangs()
                assertTrue("$where wheel cannot spell a word", level.words.all { canSpell(it.word, level.wheel) })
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
        val lexiconBytes = asset("ru/lexicon.bin")
        val certifiedBytes = asset("ru/certified.bin")
        DataInputStream(lexiconBytes.inputStream()).use { it.expectHeader("WWLR") }
        DataInputStream(certifiedBytes.inputStream()).use { it.expectHeader("WWCR") }
        val lexicon = Lexicon(lexiconBytes)
        for ((id, word) in lexicon.words.withIndex()) checkD1Flags(word, lexicon.flags[id].toInt() and 255)
        val roots = readCertified(certifiedBytes, lexicon)
        assertEquals("Russian certified opening counts", List(Tier.entries.size) { 40 }, roots.map { it.openingCount })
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
                val grid = OracleGrid(actual.words, where)
                grid.checkRunsAndConnectivity()
                grid.checkNoHangs()
                assertTrue("$where box", grid.width <= 10 && grid.height <= 8)
                assertTrue("$where unspellable new word", actual.added.all { canSpell(it, actual.wheel) })
                assertTrue("$where repeated word", actual.added.none { it in previous?.used.orEmpty() })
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
            val code = expected["code"].asString
            assertEquals("$where share code", code, ShareCode.encode(shape, seed, ShareCode.decode(code).language))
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
                val grid = OracleGrid(level.words, where)
                grid.checkRunsAndConnectivity()
                assertEquals("$where filled cells", shape, grid.letters.keys)
                assertTrue("$where unspellable slot", level.words.all { canSpell(it.word, level.wheel) })
                assertTrue("$where starts closed", level.reveal.isEmpty())
            } else {
                assertTrue("$where expected NoFill, got $actual", actual is CustomResult.NoFill)
                assertEquals("$where constrained region", expected["region"].cellList().toSet(),
                    (actual as CustomResult.NoFill).region.toSet())
            }
        }
    }

    @Test fun r2GridAnswersAreCommonFoldedNounLemmas() {
        val rare = gems("ru")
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
                    assertTrue("$where '$word' is not a Russian noun lemma ranked within $rankCap", if (word in rare && tier >= Tier.HARD) true else (nounRanks[word] ?: 0) in 1..rankCap)
                }
            }
        }
    }

    @Test fun r3InflectionsVerbsYoAndMatAreAcceptedAsBonuses() {
        val level = Level(Tier.HARD, "котанес", "", listOf(Placed("кот", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        val engine = russianEngine
        assertEquals("кот is the grid noun", Trace.Grid(0), engine.classify(level, "кот", emptySet()))
        assertEquals("кота is an inflection of кот", Trace.Bonus, engine.classify(level, "кота", emptySet()))
        assertEquals("нес is a form of нести", Trace.Bonus, engine.classify(level, "нес", emptySet()))
        assertEquals("НЁС folds to нес before matching the wheel", Trace.Bonus, engine.classify(level, "НЁС", emptySet()))
        val mat = engine.classify(level.copy(wheel = "блянка", words = emptyList()), "бля", emptySet())
        assertEquals("Spellable mat", Trace.Bonus, mat)
    }

    @Test fun ogreCountsOnceAsABonusOnTheRegionWheel() {
        val level = Level(Tier.EASY, "гинеро", "регион", listOf(Placed("регион", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        assertEquals(Trace.Bonus, russianEngine.classify(level, "ОГР", emptySet()))
        assertEquals(Trace.Found, russianEngine.classify(level, "ОГР", setOf("огр")))
    }

    @Test fun r4EndlessDeliversDistinctWheelsPerTierWithinTheRanges() {
        for ((tier, levels) in endlessSample) {
            val keys = mutableSetOf<String>()
            val count = if (tier == Tier.EXPERT) minOf(200, russianExpertPoolSize) else 200
            if (tier == Tier.EXPERT) assertTrue("Russian Expert pool", count >= 110)
            for ((index, level) in levels.withIndex()) {
                val where = "$tier[$index]"
                assertEquals("$where tier", tier, level.tier)
                checkTierRanges(where, level)
                if (index < count) assertTrue("$where repeated wheel '${level.wheel}'", keys.add(letterKey(level.wheel)))
            }
            assertEquals("$tier delivered distinct wheels", count, keys.size)
        }
    }

    @Test fun r4DailyDeliversDays0Through59WithDifferentWheels() {
        for (tier in Tier.entries) {
            val seen = mutableMapOf<String, Int>()
            for ((day, level) in dailyPrefix("ru", tier, 60).withIndex()) {
                val where = "Russian Daily $tier[$day]"
                assertEquals("$where tier", tier, level.tier)
                checkTierRanges(where, level)
                assertTrue("$where non-folded or non-Cyrillic wheel '${level.wheel}'", russianWord.matches(level.wheel))
                val earlier = seen.put(letterKey(level.wheel), day)
                assertEquals("$where repeated the wheel from day $earlier", null, earlier)
            }
        }
    }

    @Test fun r5RussianAssetsFitTheDeflatedApkBudget() {
        val assets = repo.resolve("app/src/main/assets")
        val files = assets.resolve("ru").walkTopDown().filter(File::isFile).toList()
        assertTrue("No shipped assets under app/src/main/assets/ru", files.isNotEmpty())
        assertTrue("ru/yo-definitions.bin", assets.resolve("ru/yo-definitions.bin") in files)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.setLevel(Deflater.BEST_COMPRESSION)
            for (file in files) {
                zip.putNextEntry(ZipEntry("assets/${file.relativeTo(assets).invariantSeparatorsPath}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        // Links for eligible Russian bonus forms add about 1.05 MB to the previous 1.34 MB.
        assertTrue("Deflated Russian assets occupy ${bytes.size()} bytes, over 2,400,000", bytes.size() <= 2_400_000)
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

    companion object {
        private val repo = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { it.resolve("design/russian/README.md").isFile }
        private val russianWord = Regex("[а-я]+")
        private val russianEngine by lazy { Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin")) }
        private val endlessSample by lazy { Tier.entries.associateWith { tier -> List(200) { russianEngine.endless(tier, it) } } }
        private val russianExpertPoolSize by lazy {
            val lexicon = Lexicon(asset("ru/lexicon.bin"))
            readCertified(asset("ru/certified.bin"), lexicon)[Tier.EXPERT.ordinal].roots.size
        }
        private val nounRanks by lazy {
            val file = repo.resolve("design/russian/answers.tsv")
            assertTrue("Build the pinned Russian noun list per design/russian/README.md: missing ${file.name}", file.isFile)
            file.useLines { lines -> lines.associate { row -> row.substringBefore('\t') to row.substringAfter('\t').toInt() } }
        }
    }
}

// Layout outputs are Kotlin regression pins; vectors and sharecode remain Python references.
internal fun russianGolden(name: String) = generateSequence(File(".").canonicalFile) { it.parentFile }
    .map { it.resolve("design/russian/proto/golden/$name.json") }.first(File::isFile)
    .reader(Charsets.UTF_8).use { JsonParser.parseReader(it) }
