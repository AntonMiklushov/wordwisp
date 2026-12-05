package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class F132ShareCodeFindTest {
    private val shape = (0..3).flatMap { listOf(Cell(0, it), Cell(it, 0)) }.toSet()

    @Test fun findsEnglishCodeTouchingCyrillic() = assertFound("en", "")
    @Test fun findsRussianCodeTouchingCyrillic() = assertFound("ru", "")
    @Test fun findsEnglishCodeJoinedToCyrillicByHyphens() = assertFound("en", "-")
    @Test fun findsRussianCodeJoinedToCyrillicByHyphens() = assertFound("ru", "-")

    private fun assertFound(language: String, separator: String) {
        val code = ShareCode.encode(shape, 0, language)
        val message = "код${separator}${code}${separator}сетки"
        assertEquals(message, ShareCode.decode(code), ShareCode.find(message))
    }

    @Test fun prefersCurrentCodeToProseThatDecodesAsObsolete() {
        val prose = "exoneration"
        val collision = ShareCode.decode(prose)
        assertFalse(collision.cells.isEmpty())
        assertFalse(ShareCode.isCurrent(collision))

        val code = ShareCode.encode(shape, 0)
        val message = "Wordwisp: $code. $prose."
        assertEquals(message, ShareCode.decode(code), ShareCode.find(message))
    }

    @Test fun rejectsTwoDifferentCurrentCodes() {
        val first = ShareCode.encode(shape, 0)
        val second = ShareCode.encode(shape, 1)
        assertNull(ShareCode.find("Grid codes: $first, $second."))
    }

    @Test fun returnsAnObsoleteCodeWhenItIsAlone() {
        val current = ShareCode.decode(ShareCode.encode(shape, 0))
        val obsolete = current.copy(dictVersion = current.dictVersion xor 1)
        assertEquals(obsolete, ShareCode.find(ShareCode.encode(obsolete)))
    }
}
