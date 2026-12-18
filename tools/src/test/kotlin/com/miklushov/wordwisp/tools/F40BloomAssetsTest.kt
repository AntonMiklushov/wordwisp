package com.miklushov.wordwisp.tools

import com.google.gson.JsonParser
import com.miklushov.wordwisp.engine.AssetBuilder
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
    private val english = listOf("certified.bin", "lexicon.bin")
    // Owner ruling 2026-12-01: these words stay bonus-only in every mode.
    private val demoted = setOf("очко", "оргия", "кал", "рвота", "труп", "наркотик", "оспа", "попка")
    private val indexedBonus = "негр"

    @Test fun yoAssetsShipTogether() {
        assertTrue(project.resolve("$assets/ru/yo-definitions.bin").isFile)
        val pins = mapOf(
            "yo.bin" to "484997adc7a3daf7fcd6ef7bc444127e6f62de6aeda7ae5d304fa673063b12dd",
            "yo-certified.bin" to "ebd639c426a4f2606c504120fe82e856ed95d527abebf88c85d57ae76ba874e0",
        )
        for ((name, expected) in pins) {
            val bytes = project.resolve("$assets/ru/$name").readBytes()
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            assertEquals(name, expected, java.util.HexFormat.of().formatHex(digest))
        }
    }

    @Test fun yoDictionaryAndDefinitionsAreCredited() {
        val notices = project.resolve("$assets/NOTICES.txt").readLines()
        assertTrue("Russian dictionary", notices.any { "Russian" in it && "ё" in it && "CC BY-SA 4.0" in it })
        assertTrue("Russian definitions", notices.any { "ru/yo-definitions.bin" in it && "CC BY-SA 4.0" in it })
    }

    @Test fun yoSpellingExceptionsRetainTheCorrectGridReading() {
        val data = project.resolve("design/russian/data")
        val changed = data.resolve("yo-spellings.tsv").readLines()
        assertEquals(19872, changed.size)
        val readings = changed.associate { line -> line.split('\t').let { it.first() to it.drop(1) } }
        assertEquals(changed.size, readings.size)
        val rows = data.resolve("lexicon-hybrid.tsv").useLines { lines ->
            lines.filter { it.substringBefore('\t') in readings }.associate { line ->
                line.substringBefore('\t') to line.split('\t').takeLast(2)
            }
        }
        for (word in "мёд лёд счёт ребёнок самолёт приём ёлка лён небо".split(' ')) {
            val key = word.replace('ё', 'е')
            assertEquals(word, "AB", rows.getValue(key).last())
            val other = when (word) {
                "лён" -> listOf("лен")
                "небо" -> listOf("нёбо")
                else -> emptyList()
            }
            assertEquals(key, listOf(word) + other, readings[key])
        }
        assertEquals(listOf("23", "B"), rows["все"])
        assertEquals(listOf("все", "всё"), readings["все"])
        assertEquals(listOf("орёт"), readings["орет"])
    }

    @Test fun o5OnlyApprovedRussianChangesInThe065Release() {
        // The English lexicon stays byte-identical. certified.bin may differ in both languages:
        // owner decision 2026-12-01 widened Endless openings to 40 roots (covered by EndlessSaltOracleTest).
        for (name in english - "certified.bin") {
            assertArrayEquals(name, committed(BASE, name), committed("040f378", name))
        }

        val base = decodeRussian(committed(BASE, russianLexicon))
        val current = decodeRussian(committed("040f378", russianLexicon))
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
        println("O5: English lexicon byte-identical to d2e109c, ${base.rows.size} Russian rows checked, " +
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
            val expected = (english + listOf(russianLexicon, "ru/certified.bin", "ru/yo.bin", "ru/yo-certified.bin"))
                .associateWith { committed("HEAD", it) }

            val cli = "com.miklushov.wordwisp.tools.MainKt"
            val classpath = listOf(Class.forName(cli), AssetBuilder::class.java, JsonParser::class.java, Unit::class.java)
                .joinToString(File.pathSeparator) { File(it.protectionDomain.codeSource.location.toURI()).path }
            val command = ProcessBuilder("${System.getProperty("java.home")}/bin/java", "-Xmx1g", "-cp", classpath,
                cli)
                .directory(scratch).redirectErrorStream(true)
            val generator = command.start()
            val output = generator.inputStream.bufferedReader().use { it.readText() }
            println(output)
            assertEquals("Asset generator exit status", 0, generator.waitFor())

            for ((name, bytes) in expected) {
                assertArrayEquals("Generated $name differs from HEAD", bytes, scratch.resolve("$assets/$name").readBytes())
            }
            // A different row order leaves the same dictionary but invalidates the pinned input.
            val spellings = scratch.resolve("design/russian/data/yo-spellings.tsv")
            val lines = spellings.readLines()
            spellings.writeText((lines.drop(1) + lines.first()).joinToString("\n", postfix = "\n"))
            scratch.resolve(assets).deleteRecursively()
            scratch.resolve("tools/build").deleteRecursively()
            val invalid = command.start()
            val log = invalid.inputStream.bufferedReader().use { it.readText() }
            val status = invalid.waitFor()
            val written = listOf(assets, "tools/build").flatMap { scratch.resolve(it).walk().filter(File::isFile).toList() }
            assertTrue("Unpinned spellings: exit $status, wrote $written\n$log", status != 0 && written.isEmpty())
            println("O5: all generated assets match HEAD in ${(System.nanoTime() - start) / 1_000_000} ms")
        } finally {
            scratch.deleteRecursively()
        }
    }

    @Test fun changedSpellingsStopDefinitionBuildBeforeAnyOutput() {
        val scratch = Files.createTempDirectory("yo-cards-").toFile()
        try {
            val data = project.resolve("design/russian/data")
            val bad = scratch.resolve("yo-spellings.tsv")
            bad.writeText(data.resolve(bad.name).readText().substringAfter('\n'))
            // Empty dumps suffice: even the English output must wait for the spelling check.
            val empty = scratch.resolve("empty.jsonl").apply { writeText("") }
            val zip = scratch.resolve("empty.zip")
            java.util.zip.ZipOutputStream(zip.outputStream()).close()
            val out = scratch.resolve("assets")
            out.resolve("ru").mkdirs()
            val build = ProcessBuilder("python3", "-I", "-B", project.resolve("design/definitions/build.py").path,
                "--yo", bad.path, "--out", out.path, "--en-simple", empty.path, "--en-wikt", empty.path,
                "--oewn", zip.path, "--ru", empty.path, "--lexicon", data.resolve("lexicon-hybrid.tsv").path,
                "--ldnoobw-ru", data.resolve("ldnoobw-ru").path).redirectErrorStream(true).start()
            val log = build.inputStream.bufferedReader().use { it.readText() }
            val status = build.waitFor()
            val written = out.walk().filter(File::isFile).toList()
            assertTrue("Unpinned spellings: exit $status, wrote $written\n$log", status != 0 && written.isEmpty())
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
