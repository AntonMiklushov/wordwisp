package com.miklushov.wordwisp.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F165NoticesStructureOracleTest {
    private val asset = File("src/main/assets/NOTICES.txt").readLines().map(String::trim)
    private val original = checkNotNull(javaClass.getResource("/F162-NOTICES-0904164.txt"))
        .readText().lines().map(String::trim)

    @Test fun gplHeaderKeepsItsThreeLines() {
        assertBlocksPreserved(
            "GPL header" to ("Copyright (C) 2007 Free Software Foundation" to "Preamble")
        )
    }

    @Test fun gplSamplesAndApacheBoilerplateKeepTheirOriginalLines() {
        assertBlocksPreserved(
            "GPL source sample" to ("<one line to give the program's name" to "Also add information"),
            "GPL terminal sample" to ("<program>  Copyright" to "The hypothetical commands"),
            "Apache boilerplate" to ("Copyright [yyyy]" to "Word definitions (design/definitions)")
        )
    }

    @Test fun wordNetTranscriptionKeepsOneNumberPerLine() {
        assertBlocksPreserved(
            "Numbered WordNet transcription" to ("1 This software and database" to "Princeton WordNet licence")
        )
    }

    @Test fun hyphenatedMerchantabilityKeepsTheOriginalBreaks() {
        val continuation = Regex("""(?:\d+ )?ABILITY\b.*""")
        fun retainedBreaks(lines: List<String>) = lines.zipWithNext().count { (before, after) ->
            before.endsWith("MERCHANT-") && continuation.matches(after)
        }

        val inline = Regex("""\bMERCHANT-[ \t]+ABILITY\b""")
        val fractures = asset.mapIndexedNotNull { index, line ->
            inline.find(line)?.let { "NOTICES.txt:${index + 1} '${it.value}'" }
        }
        assertEquals("MERCHANT- / ABILITY line boundaries; inline fractures: $fractures",
            retainedBreaks(original), retainedBreaks(asset))
        assertTrue("Inline word fractures: $fractures", fractures.isEmpty())
    }

    @Test fun gplSectionSevenReferenceIsOnOneLine() {
        val before = "conditions added under section"
        val index = asset.indexOfFirst { before in it }
        val lines = asset.drop(index.coerceAtLeast(0)).take(2)
        assertTrue("Expected 'conditions added under section 7.' on one line; found ${lines.joinToString(" | ")}",
            index >= 0 && "$before 7." in asset[index])
    }

    private fun assertBlocksPreserved(vararg blocks: Pair<String, Pair<String, String>>) {
        val differences = blocks.mapNotNull { (name, bounds) ->
            val (start, end) = bounds
            val expected = block(original, start, end)
            check(expected.isNotEmpty()) { "Missing $name in the committed fixture" }
            val actual = block(asset, start, end)
            val difference = (0 until maxOf(expected.size, actual.size)).firstOrNull {
                expected.getOrNull(it) != actual.getOrNull(it)
            }
            difference?.let { "$name line ${it + 1}: expected '${expected.getOrNull(it)}', found '${actual.getOrNull(it)}'" }
        }
        assertTrue(differences.joinToString("\n"), differences.isEmpty())
    }

    private fun block(lines: List<String>, start: String, end: String): List<String> =
        lines.dropWhile { !it.startsWith(start) }
            .takeWhile { !it.removePrefix("# ").startsWith(end) }
            .dropLastWhile(String::isEmpty)
}
