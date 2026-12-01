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
    private val unchanged = listOf("certified.bin", "dailies.bin", "lexicon.bin", "ru/certified.bin", "ru/dailies.bin")

    @Test fun o5OnlyRussianGrowableFlagsMayChange() {
        for (name in unchanged) {
            assertArrayEquals(name, committed(BASE, name), project.resolve("$assets/$name").readBytes())
        }

        val base = decodeRussian(committed(BASE, russianLexicon))
        val current = decodeRussian(project.resolve("$assets/$russianLexicon").readBytes())
        assertArrayEquals("Russian lexicon header", base.header, current.header)
        assertEquals("Russian lexicon row count", base.rows.size, current.rows.size)
        fun withoutGrowable(entry: Row) = entry.copy(flags = entry.flags and GROWABLE.inv())
        for ((index, row) in base.rows.withIndex()) {
            assertEquals("Russian lexicon row $index (${row.word}), ignoring GROWABLE",
                withoutGrowable(row), withoutGrowable(current.rows[index]))
        }
        assertArrayEquals("Russian bonus forms", base.bonusForms, current.bonusForms)
        println("O5: five assets byte-identical to d2e109c, ${base.rows.size} Russian rows match outside GROWABLE")
    }

    @Test fun oldRussianGrowableWheelsKeepTheirFlag() {
        fun keys(lexicon: Lexicon) = lexicon.rows.asSequence()
            .filter { it.flags and (ANSWER or GROWABLE) == (ANSWER or GROWABLE) }
            .map { it.word.toCharArray().sorted().joinToString("") }
            .toSortedSet()

        val base = keys(decodeRussian(committed(BASE, russianLexicon)))
        val current = keys(decodeRussian(project.resolve("$assets/$russianLexicon").readBytes()))
        val missing = base - current
        assertTrue("Removed ${missing.size}/${base.size} previously growable Russian wheel keys: $missing",
            missing.isEmpty())
    }

    @Test fun o5ToolsRegenerateCommittedAssets() {
        val scratch = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "f40-assets-").toFile()
        val start = System.nanoTime()
        try {
            for (input in listOf("tools/data", "design/russian/data")) {
                assertTrue("Missing $input", project.resolve(input).isDirectory)
                assertTrue("Could not copy $input", project.resolve(input).copyRecursively(scratch.resolve(input)))
            }
            val expected = (unchanged + russianLexicon).associateWith { committed("HEAD", it) }
            for (name in listOf("dailies.bin", "ru/dailies.bin")) {
                scratch.resolve("$assets/$name").apply {
                    parentFile.mkdirs()
                    writeBytes(expected.getValue(name))
                }
            }

            // The default :tools:run entry point writes into its project directory.
            val cli = "com.miklushov.wordwisp.tools.MainKt"
            val classpath = listOf(Class.forName(cli), AssetBuilder::class.java, JsonParser::class.java, Unit::class.java)
                .joinToString(File.pathSeparator) { File(it.protectionDomain.codeSource.location.toURI()).path }
            val generator = ProcessBuilder("${System.getProperty("java.home")}/bin/java", "-Xmx1g", "-cp", classpath, cli)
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
        private const val GROWABLE = 8
    }
}
