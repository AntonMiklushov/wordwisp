package com.miklushov.wordwisp.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal enum class ProtectedNoticeBlock(val label: String, private val start: String, private val end: String) {
    GPL_HEADER("GPL header", "Copyright (C) 2007 Free Software Foundation", "Preamble"),
    GPL_SOURCE_SAMPLE("GPL source sample", "<one line to give the program's name", "Also add information"),
    GPL_TERMINAL_SAMPLE("GPL terminal sample", "<program>  Copyright", "The hypothetical commands"),
    APACHE_BOILERPLATE("Apache boilerplate", "Copyright [yyyy]", "Word definitions (design/definitions)"),
    WORDNET_TRANSCRIPTION("Numbered WordNet transcription", "1 This software and database", "Princeton WordNet licence");

    fun rangeIn(lines: List<String>): IntRange {
        val first = lines.indexOfFirst { it.trimStart().startsWith(start) }
        if (first < 0) return IntRange.EMPTY
        val after = (first + 1 until lines.size).firstOrNull {
            lines[it].trimStart().removePrefix("# ").startsWith(end)
        } ?: return IntRange.EMPTY
        return first until after
    }
}

class F165NoticesStructureOracleTest {
    private val asset = File("src/main/assets/NOTICES.txt").readLines().map(String::trim)
    private val original = checkNotNull(javaClass.getResource("/F162-NOTICES-0904164.txt"))
        .readText().lines().map(String::trim)

    @Test fun gplHeaderKeepsItsThreeLines() {
        assertBlocksPreserved(ProtectedNoticeBlock.GPL_HEADER)
    }

    @Test fun gplSamplesAndApacheBoilerplateKeepTheirOriginalLines() {
        assertBlocksPreserved(
            ProtectedNoticeBlock.GPL_SOURCE_SAMPLE,
            ProtectedNoticeBlock.GPL_TERMINAL_SAMPLE,
            ProtectedNoticeBlock.APACHE_BOILERPLATE
        )
    }

    @Test fun wordNetTranscriptionKeepsOneNumberPerLine() {
        assertBlocksPreserved(ProtectedNoticeBlock.WORDNET_TRANSCRIPTION)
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

    private fun assertBlocksPreserved(vararg blocks: ProtectedNoticeBlock) {
        val differences = blocks.mapNotNull { block ->
            val name = block.label
            val expected = block.rangeIn(original).map(original::get).dropLastWhile(String::isEmpty)
            check(expected.isNotEmpty()) { "Missing $name in the committed fixture" }
            val actual = block.rangeIn(asset).map(asset::get).dropLastWhile(String::isEmpty)
            val difference = (0 until maxOf(expected.size, actual.size)).firstOrNull {
                expected.getOrNull(it) != actual.getOrNull(it)
            }
            difference?.let { "$name line ${it + 1}: expected '${expected.getOrNull(it)}', found '${actual.getOrNull(it)}'" }
        }
        assertTrue(differences.joinToString("\n"), differences.isEmpty())
    }
}
