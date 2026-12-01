package com.miklushov.wordwisp.tools

import com.google.gson.JsonParser
import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.DailyAssetBuilder
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F40BloomAssetsTest {
    private val project = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { it.resolve("tools/data").isDirectory }
    private val assets = "app/src/main/assets"
    private val russianLexicon = "ru/lexicon.bin"
    private val english = listOf("certified.bin", "dailies.bin", "lexicon.bin")
    // Owner ruling 2026-12-01: these words stay bonus-only in every mode.
    private val demoted = setOf("очко", "оргия", "кал", "рвота", "труп", "наркотик", "оспа", "попка")
    private val indexedBonus = "негр"

    @Test fun o5OnlyApprovedRussianChanges() {
        // English lexicon and Dailies stay byte-identical. certified.bin may differ in both languages:
        // owner decision 2026-12-01 widened Endless openings to 40 roots (covered by EndlessSaltOracleTest).
        for (name in english - "certified.bin") {
            assertArrayEquals(name, committed(BASE, name), project.resolve("$assets/$name").readBytes())
        }

        val base = decodeRussian(committed(BASE, russianLexicon))
        val current = decodeRussian(project.resolve("$assets/$russianLexicon").readBytes())
        assertArrayEquals("Russian lexicon header", base.header, current.header)
        val baseByWord = base.rows.associateBy(Row::word)
        val currentByWord = current.rows.associateBy(Row::word)
        assertEquals("Russian rows added", setOf(indexedBonus), currentByWord.keys - baseByWord.keys)
        assertEquals("Russian rows removed", emptySet<String>(), baseByWord.keys - currentByWord.keys)
        val indexed = currentByWord.getValue(indexedBonus)
        assertEquals("Indexed Russian bonus flags for $indexedBonus", BONUS, indexed.flags)
        assertEquals("Indexed Russian bonus primary rank delta for $indexedBonus", 0, indexed.primaryRankDelta)
        assertTrue("Russian base rows missing reviewed words", baseByWord.keys.containsAll(demoted))
        var growableChanges = 0
        for (row in base.rows) {
            val actual = currentByWord.getValue(row.word)
            val flags = row.flags and GROWABLE.inv()
            val expected = if (row.word in demoted) {
                assertEquals("${row.word} base ANSWER and BONUS flags", ANSWER or BONUS, flags and (ANSWER or BONUS))
                // Demotion stores the old primary rank with no strict-answer rank delta.
                row.copy(rank = row.rank + row.primaryRankDelta, primaryRankDelta = 0, flags = flags and ANSWER.inv())
            } else row.copy(flags = flags)
            assertEquals("Russian row ${row.word}, ignoring GROWABLE",
                expected, actual.copy(flags = actual.flags and GROWABLE.inv()))
            if ((row.flags xor actual.flags) and GROWABLE != 0) growableChanges++
        }
        assertArrayEquals("Russian bonus forms", base.bonusForms, current.bonusForms)
        println("O5: 3 English assets byte-identical to d2e109c, ${base.rows.size} Russian rows checked, " +
            "${demoted.size} ANSWER demotions, 1 indexed bonus, $growableChanges GROWABLE changes")
    }

    @Test fun o5ToolsRegenerateCommittedAssets() {
        val scratch = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "f40-assets-").toFile()
        val start = System.nanoTime()
        try {
            for (input in listOf("tools/data", "design/russian/data")) {
                assertTrue("Missing $input", project.resolve(input).isDirectory)
                assertTrue("Could not copy $input", project.resolve(input).copyRecursively(scratch.resolve(input)))
            }
            val expected = (english + listOf(russianLexicon, "ru/certified.bin", "ru/dailies.bin"))
                .associateWith { committed("HEAD", it) }
            // Owner ruling 2026-12-01: rebuild the 3,650 Russian preview Dailies and preserve English Dailies.
            val russianDaily = expected.getValue("ru/dailies.bin")
            assertEquals("Russian preview Daily count", 3_650, DailyAssetBuilder(russianDaily, russian = true).count)
            scratch.resolve("$assets/dailies.bin").apply {
                parentFile.mkdirs()
                writeBytes(expected.getValue("dailies.bin"))
            }

            val cli = "com.miklushov.wordwisp.tools.MainKt"
            val classpath = listOf(Class.forName(cli), AssetBuilder::class.java, JsonParser::class.java, Unit::class.java)
                .joinToString(File.pathSeparator) { File(it.protectionDomain.codeSource.location.toURI()).path }
            val generator = ProcessBuilder("${System.getProperty("java.home")}/bin/java", "-Xmx1g", "-cp", classpath,
                cli, "--regenerate-ru-dailies")
                .directory(scratch).redirectErrorStream(true).start()
            val output = generator.inputStream.bufferedReader().use { it.readText() }
            println(output)
            assertEquals("Asset generator exit status", 0, generator.waitFor())

            for ((name, bytes) in expected) {
                assertArrayEquals("Generated $name differs from HEAD", bytes, scratch.resolve("$assets/$name").readBytes())
            }
            println("O5: all six generated assets match HEAD in ${(System.nanoTime() - start) / 1_000_000} ms")
        } finally {
            scratch.deleteRecursively()
        }
    }

    private fun committed(revision: String, name: String): ByteArray {
        val git = ProcessBuilder("git", "show", "$revision:$assets/$name").directory(project).start()
        val bytes = git.inputStream.use { it.readBytes() }
        assertEquals("git show $revision:$assets/$name: ${git.errorStream.bufferedReader().use { it.readText() }}",
            0, git.waitFor())
        return bytes
    }

    private data class Lexicon(val header: ByteArray, val rows: List<Row>, val bonusForms: ByteArray)
    private data class Row(val word: String, val rank: Int, val primaryRankDelta: Int, val flags: Int)

    private fun decodeRussian(bytes: ByteArray): Lexicon = DataInputStream(bytes.inputStream()).use { input ->
        val header = ByteArray(6).also(input::readFully)
        assertEquals("Russian lexicon magic", "WWLR", header.copyOf(4).toString(Charsets.US_ASCII))
        val count = input.u24()
        assertTrue("Russian lexicon row count $count", count in 1..input.available() / 8)
        var previous = ""
        val rows = List(count) {
            val prefix = input.readUnsignedByte()
            val suffix = input.readUnsignedByte()
            assertTrue("Invalid Russian word prefix or suffix after $previous",
                prefix <= previous.length && suffix > 0 && prefix + suffix in 3..8)
            val word = previous.take(prefix) + CharArray(suffix) {
                'а' + input.readUnsignedByte()
            }.concatToString()
            assertTrue("Invalid Russian word $word after $previous", word > previous && word.all { it in 'а'..'я' })
            previous = word
            Row(word, input.u24(), input.readUnsignedByte(), input.readUnsignedByte())
        }
        Lexicon(header, rows, input.readBytes())
    }

    private fun DataInputStream.u24(): Int = (readUnsignedByte() shl 16) or readUnsignedShort()

    companion object {
        private const val BASE = "d2e109c2acbb62e297c1f7ed69c56ed8ed5e0c08"
        private const val ANSWER = 1
        private const val BONUS = 2
        private const val GROWABLE = 8
    }
}
