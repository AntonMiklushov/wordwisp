package com.miklushov.wordwisp.engine

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.DataInputStream
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoldenCoreTest {
    @Test
    fun pythonContractVectorsAreUnchanged() {
        val pins = mapOf(
            "design/generator/final-proto/golden/vectors.json" to "113634fec81eef5deadebf9da5b481eebdec3d23f77abb6e853eff6c0859d775",
            "design/generator/final-proto/golden/sharecode.json" to "318c8c686175d2109710169bffa7fce5fbbe5800f787c6b5917c84827e64b52e",
            "design/russian/proto/golden/vectors.json" to "878232fda106b82061724e5b0e8af23446b12252ec744752e6fecead85794078",
            "design/russian/proto/golden/sharecode.json" to "1d5b9f97abdd09b2bb9f6b32179d897d97f726ab5772d2cc963ef89b409c5d04",
        )
        for ((path, sha) in pins) {
            val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(repoRoot.resolve(path).readBytes()))
            assertEquals(path, sha, actual)
        }
        for (key in listOf("rng", "mix", "perm_index", "log_rank", "log_th")) {
            assertEquals("Both Python reference suites pin $key", golden("vectors").asJsonObject[key],
                russianGolden("vectors").asJsonObject[key])
        }
    }

    @Test
    fun splitMix64Streams() {
        val rng = coreClass("Rng")
        val constructor = rng.getDeclaredConstructor(Long::class.javaPrimitiveType)
        val next = rng.getDeclaredMethod("next")
        val below = rng.getDeclaredMethod("below", Long::class.javaPrimitiveType)
        val unit = rng.getDeclaredMethod("unit")
        val bounds = listOf(1L, 2L, 7L, 1000L, 1L shl 40)
        for (vector in golden("vectors").asJsonObject["rng"].asJsonArray) {
            val v = vector.asJsonObject
            val seed = v["seed"].asLongBits()
            val nextStream = constructor.newInstance(seed)
            val belowStream = constructor.newInstance(seed)
            val unitStream = constructor.newInstance(seed)
            assertEquals("next seed $seed", v["next"].asJsonArray.map { it.asLongBits() },
                List(5) { next.invoke(nextStream) })
            assertEquals("below seed $seed", v["below_1_2_7_1000_2pow40"].asJsonArray.map { it.asLongBits() },
                bounds.map { below.invoke(belowStream, it) })
            assertEquals("unit seed $seed", v["unit"].asJsonArray.map { it.asDouble.toRawBits() },
                List(3) { (unit.invoke(unitStream) as Double).toRawBits() })
        }
    }

    @Test
    fun seedMixing() {
        val mix = coreClass("RngKt").getDeclaredMethod("mix", LongArray::class.java)
        for (vector in golden("vectors").asJsonObject["mix"].asJsonArray) {
            val v = vector.asJsonObject
            val parts = v["parts"].asJsonArray.map { it.asLongBits() }.toLongArray()
            assertEquals("mix ${parts.contentToString()}", v["mix"].asLongBits(), mix.invoke(null, parts))
        }
    }

    @Test
    fun permutationVectorsAndBijections() {
        val permIndex = coreClass("RngKt").getDeclaredMethod(
            "permIndex", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Long::class.javaPrimitiveType,
        )
        fun perm(n: Int, index: Int, salt: Long) = permIndex.invoke(null, n, index, salt) as Int
        for (vector in golden("vectors").asJsonObject["perm_index"].asJsonArray) {
            val v = vector.asJsonObject
            val n = v["n"].asInt
            val salt = v["salt"].asLongBits()
            val expected = v["first"].asJsonArray.map { it.asInt }
            assertEquals("permIndex n=$n salt=$salt", expected, expected.indices.map { perm(n, it, salt) })
        }
        for (n in listOf(1, 2, 7, 241, 1621, 5000)) {
            assertEquals("bijection n=$n", (0 until n).toList(),
                (0 until n).map { perm(n, it, 12345L) }.sorted())
        }
    }

    @Test
    fun lexiconSummaryFromShippedBytes() {
        val expected = golden("lexicon").asJsonObject
        val entries = shippedLexicon.values
        val answers = entries.filter { 'A' in it.flags }
        assertEquals(expected["words"].asInt, entries.size)
        assertEquals(expected["answers"].asInt, answers.size)
        assertEquals(expected["flag_combinations"].asJsonObject.entrySet().associate { it.key to it.value.asInt },
            entries.groupingBy { it.flags.replace("_", "") }.eachCount())
        // D3: bit 4 marks exactly the curated chaos words, none of them an answer.
        val chaos = entries.filter { '_' in it.flags }
        assertEquals(chaosWords("en"), chaos.map { it.word }.toSet())
        assertTrue("a chaos word is an answer", chaos.none { 'A' in it.flags })
        val digestInput = answers.map { "${it.word}\t${it.rank}\t${it.scowl}\t${it.flags}" }.sorted().joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(digestInput.toByteArray(Charsets.UTF_8))
        assertEquals(expected["answers_sha256"].asString, digest.joinToString("") { "%02x".format(it) })
        assertEquals(expected["growable_keys_by_length"].asJsonObject.entrySet().associate { it.key.toInt() to it.value.asInt },
            entries.filter { 'G' in it.flags }.map { letterKey(it.word) }.toSet().groupingBy { it.length }.eachCount())
        assertTrue("slur from FINAL §12 absent from shipped lexicon", "retard" !in shippedLexicon)
    }

    @Test
    fun integerRankThresholds() {
        val logRank = coreClass("LexiconKt").getDeclaredMethod("logRank", Int::class.javaPrimitiveType)
        val vectors = golden("vectors").asJsonObject
        val thresholds = vectors["log_th"].asJsonArray.map { it.asInt }
        assertEquals(golden("lexicon").asJsonObject["log_th"], vectors["log_th"])
        for (rank in (thresholds + thresholds.map { it - 1 }).distinct()) {
            assertEquals("threshold at rank $rank", thresholds.count { it <= rank }, logRank.invoke(null, rank))
        }
        for ((rank, expected) in vectors["log_rank"].asJsonObject.entrySet()) {
            assertEquals("sample rank $rank", expected.asInt, logRank.invoke(null, rank.toInt()))
        }
    }

    @Test
    fun certifiedListsUseTheGoldenRootOrder() {
        val expected = golden("certified").asJsonObject
        val certified = asset("certified.bin")
        val words = shippedLexicon.keys.toList()
        DataInputStream(certified.inputStream()).use { input ->
            input.expectHeader("WWCR")
            for (tier in Tier.entries) {
                val count = input.readUnsignedShort()
                val roots = List(count) {
                    val id = input.readU24()
                    assertTrue("$tier certified word id $id", id in words.indices)
                    words[id]
                }
                assertEquals(tier.name, expected[tier.name.lowercase(Locale.ROOT)].asJsonArray.map { it.asString }, roots)
            }
            assertEquals("certified opening counts", List(Tier.entries.size) { 40 },
                Tier.entries.map { input.readUnsignedByte() })
            // D3: the legacy section ends here; an appended section lists each tier's chaos roots.
            val builder = AssetBuilder(asset("lexicon.bin"))
            for (tier in Tier.entries) {
                val chaosRoots = List(input.readUnsignedShort()) { input.readU24() }
                val expectedRoots = builder.roots(tier, true).filter(builder::isChaos).mapNotNull { builder.probe(tier, it, true) }
                    .sortedWith(compareBy(AssetBuilder.RootFit::effort, AssetBuilder.RootFit::id)).map { it.id }
                assertEquals("$tier chaos roots", expectedRoots, chaosRoots)
                assertTrue("$tier chaos root outside the chaos list", chaosRoots.all { words[it] in chaosWords("en") })
            }
            assertEquals("certified EOF", -1, input.read())
        }
    }

    @Test
    fun firstFiftyEndlessLevelsPerTier() {
        val engine = shippedEngine()
        val fixtures = golden("endless").asJsonArray.map { it.asJsonObject }
        for (tier in Tier.entries) {
            val levels = fixtures.filter { it["tier"].asString == tier.name.lowercase(Locale.ROOT) }
            assertEquals(tier.name, (0 until 50).toList(), levels.map { it["index"].asInt })
            for (v in levels) {
                val index = v["index"].asInt
                val context = "$tier[$index]"
                val actual = engine.endless(tier, index)
                assertEquals("$context tier", tier, actual.tier)
                assertEquals("$context wheel", v["wheel"].asString, actual.wheel)
                assertEquals("$context root", v["root"].asString, actual.root)
                assertEquals("$context words", v["words"].asJsonArray.map { it.placed() }, actual.words)
                assertEquals("$context golden reveal", emptyList<Cell>(), v["reveal"].cellList())
                assertTrue("$context starts closed", actual.reveal.isEmpty())
                assertEquals("$context autoFound", v["autoFound"].asJsonArray.map { it.asInt }, actual.autoFound)
                assertEquals("$context difficulty bits", v["difficulty"].asDouble.toRawBits(), actual.difficulty.toRawBits())
                assertEquals("$context step", v["step"].asInt, actual.step)
                assertEquals("$context ops", v["ops"].asInt, actual.ops)
                val grid = OracleGrid(actual.words, context)
                assertEquals("$context grid", v["grid"].asJsonArray.map { it.asString },
                    List(grid.height) { r ->
                        CharArray(grid.width) { c -> grid.letters[Cell(r, c)] ?: '.' }.concatToString()
                    })
                checkTraces(engine, actual, context)
            }
        }
    }

    @Test
    fun traceClassesAndGridBeforeFound() {
        val engine = shippedEngine()
        val level = Level(Tier.HARD, "shitake", "shitake", emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
        assertEquals(Trace.Bonus, engine.classify(level, "this", emptySet()))
        assertEquals(Trace.Bonus, engine.classify(level.copy(wheel = "thee"), "thee", emptySet()))
        assertEquals(Trace.Bonus, engine.classify(level, "shit", emptySet()))
        assertEquals(Trace.None, engine.classify(level.copy(wheel = "retardx"), "retard", emptySet()))
        assertEquals(Trace.None, engine.classify(level.copy(wheel = "hit"), "hits", emptySet()))
        // All letters are present, but a second e is unavailable.
        assertEquals(Trace.None, engine.classify(level.copy(wheel = "the"), "thee", emptySet()))
        assertEquals(Trace.Found, engine.classify(level, "this", setOf("this")))
        assertEquals(Trace.Found, engine.classify(level, "shit", setOf("shit")))
        val grid = level.copy(words = listOf(Placed("take", 0, 0, 0), Placed("this", 0, 0, 1)))
        assertEquals(Trace.Grid(1), engine.classify(grid, "this", emptySet()))
        assertEquals(Trace.Grid(1), engine.classify(grid, "this", setOf("this")))
    }
}

// Test ABI for FINAL's internal vectors, so these tests compile on the API stub.
// Rng.kt: Rng(Long), next(): Long, below(Long): Long, unit(): Double,
// mix(vararg Long): Long, permIndex(Int, Int, Long): Int. Lexicon.kt: logRank(Int): Int.
private fun coreClass(name: String): Class<*> = Class.forName("${Engine::class.java.packageName}.$name")
private fun JsonElement.asLongBits(): Long = asString.toLongOrNull() ?: asString.toULong().toLong()

private val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
    .first { it.resolve("design/generator/final-proto/golden").isDirectory }

internal fun golden(name: String): JsonElement =
    repoRoot.resolve("design/generator/final-proto/golden/$name.json").reader(Charsets.UTF_8)
        .use { JsonParser.parseReader(it) }

internal fun JsonElement.placed(): Placed = asJsonArray.let { Placed(it[0].asString, it[1].asInt, it[2].asInt, it[3].asInt) }
internal fun JsonElement.cellList(): List<Cell> = asJsonArray.map { p -> p.asJsonArray.let { Cell(it[0].asInt, it[1].asInt) } }

internal fun asset(name: String): ByteArray {
    val file = repoRoot.resolve("app/src/main/assets/$name")
    assertTrue("missing shipped asset ${file.relativeTo(repoRoot)}", file.isFile)
    return file.readBytes()
}

internal fun shippedEngine() = Engine(asset("lexicon.bin"), asset("certified.bin"))

// :tools writes big-endian assets. Each begins with four ASCII magic bytes, then u8 generator
// version and u8 dictionary version. WWLX: u24 count, then lexicographic rows
// [u8 common prefix length, u8 suffix length, ASCII suffix, u24 rank, u8 SCOWL, u8 flags
// (ANSWER=1, BONUS=2, GROWABLE=8, RARE=16, MAIN=32)]. WWCR: for each Tier in enum order, u16 count
// then u24 zero-based WWLX row IDs. Daily has its own format version.
internal fun DataInputStream.expectHeader(magic: String) {
    val bytes = ByteArray(4)
    readFully(bytes)
    assertEquals("asset magic", magic, bytes.toString(Charsets.US_ASCII))
    assertEquals("$magic generator version", 2, readUnsignedByte())
    assertEquals("$magic dictionary version", 2, readUnsignedByte())
}

internal fun checkD1Flags(word: String, flags: Int) {
    assertTrue("invalid flag bits on $word: $flags", flags in 1..63)
    assertTrue("RARE word $word must also be an ANSWER", flags and 16 == 0 || flags and 1 != 0)
}

private fun DataInputStream.readU24(): Int = (readUnsignedByte() shl 16) or readUnsignedShort()

internal data class OracleEntry(val word: String, val rank: Int, val scowl: Int, val flags: String) {
    val letterMask = mask(word)
}

internal val shippedLexicon: Map<String, OracleEntry> by lazy {
    DataInputStream(asset("lexicon.bin").inputStream()).use { input ->
        input.expectHeader("WWLX")
        var previous = ""
        val entries = List(input.readU24()) { id ->
            val prefix = input.readUnsignedByte()
            assertTrue("lexicon row $id prefix length", prefix <= previous.length)
            val suffix = ByteArray(input.readUnsignedByte())
            input.readFully(suffix)
            val word = previous.take(prefix) + suffix.toString(Charsets.US_ASCII)
            assertTrue("lexicon row $id word $word", word.length in 3..8 && word.all { it in 'a'..'z' })
            assertTrue("lexicon order at row $id", word > previous)
            previous = word
            val rank = input.readU24()
            val scowl = input.readUnsignedByte()
            val flags = input.readUnsignedByte()
            checkD1Flags(word, flags)
            OracleEntry(word, rank, scowl, "AB_GRM".filterIndexed { bit, _ -> flags and (1 shl bit) != 0 })
        }
        assertEquals("lexicon EOF", -1, input.read())
        entries.associateBy { it.word }
    }
}

internal fun letterKey(word: String): String = word.toCharArray().sorted().joinToString("")
internal fun canSpell(word: String, wheel: String): Boolean =
    word.toSet().all { ch -> word.count { it == ch } <= wheel.count { it == ch } }

private fun mask(word: String): Int = word.fold(0) { bits, letter -> bits or (1 shl (letter - 'a')) }

internal fun checkTraces(engine: Engine, level: Level, context: String) {
    val grid = level.words.withIndex().associate { it.value.word to it.index }
    val wheelMask = mask(level.wheel)
    for (entry in shippedLexicon.values) {
        if (entry.letterMask and wheelMask != entry.letterMask || !canSpell(entry.word, level.wheel)) continue
        val word = entry.word
        val index = grid[word]
        val expected = when {
            index != null -> Trace.Grid(index)
            'B' in entry.flags -> Trace.Bonus
            else -> Trace.None
        }
        assertEquals("$context §12.9 trace $word", expected, engine.classify(level, word, emptySet()))
    }
}

private fun chaosWords(language: String): Set<String> =
    generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "tools/data/grid").isDirectory }
        .resolve("tools/data/grid/chaos-$language.txt").readLines().filter(String::isNotBlank).toSet()
