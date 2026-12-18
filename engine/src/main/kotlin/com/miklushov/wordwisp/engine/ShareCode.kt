package com.miklushov.wordwisp.engine

import java.math.BigInteger
import java.math.BigInteger.ZERO

internal const val RUSSIAN_YO_DICTIONARY_VERSION = 6

object ShareCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val RUSSIAN_PREFIX = "U" // Outside the legacy alphabet.
    private const val SEED_BITS = 24
    // The top bit of the 4-bit dictionary version marks a code made in chaotic mode.
    private const val CHAOTIC_BIT = 8
    private const val GENERATOR_VERSION = GEN_VERSION and 15
    private const val DICTIONARY_VERSION = DICT_VERSION and 15
    // The Russian vocabulary review changed fills independently of the asset format.
    private const val RUSSIAN_DICTIONARY_VERSION = 5

    fun isCurrent(decoded: Decoded): Boolean =
        decoded.genVersion == GENERATOR_VERSION && (decoded.yo || decoded.dictVersion == dictionaryVersion(decoded.language))

    private fun dictionaryVersion(language: String) =
        if (language == "ru") RUSSIAN_DICTIONARY_VERSION else DICTIONARY_VERSION

    internal fun seedBits(seed: Int): Int = seed and ((1 shl SEED_BITS) - 1)

    fun encode(shape: Set<Cell>, seed: Int, language: String = "en", chaotic: Boolean = false, yo: Boolean = false): String =
        encode(Decoded(shape, seed, GENERATOR_VERSION, if (yo) RUSSIAN_YO_DICTIONARY_VERSION else dictionaryVersion(language), language, chaotic))

    fun encode(decoded: Decoded): String {
        val (shape, seed, genVersion, dictVersion, language, chaotic) = decoded
        require(language == "en" || language == "ru")
        require(genVersion in 0..15 && dictVersion in 0..7)
        val russian = language == "ru"
        require(shape.isNotEmpty()) { "empty shape" }
        val top = shape.minOf { it.r }
        val left = shape.minOf { it.c }
        val rows = shape.maxOf { it.r }.toLong() - top + 1
        val cols = shape.maxOf { it.c }.toLong() - left + 1
        val box = Tier.HARD.rules
        require(rows <= box.height && cols <= box.width) { "shape exceeds the encoded size" }
        var value = ZERO
        var length = 0
        fun append(bits: Int, width: Int) {
            value = value.shiftLeft(width).or(BigInteger.valueOf(bits.toLong()))
            length += width
        }

        append(genVersion, 4)
        append(dictVersion or (if (chaotic) CHAOTIC_BIT else 0), 4)
        append(cols.toInt() - 1, 4)
        append(rows.toInt() - 1, 3)
        for (r in 0 until rows.toInt()) for (c in 0 until cols.toInt()) {
            append(if (Cell(top + r, left + c) in shape) 1 else 0, 1)
        }
        append(seedBits(seed), SEED_BITS)
        append(checksum(value, russian), 8)
        append(0, Math.floorMod(-length, 5))
        return buildString {
            if (russian) append(RUSSIAN_PREFIX)
            for (offset in length - 5 downTo 0 step 5) append(ALPHABET[value.shiftRight(offset).toInt() and 31])
        }
    }

    fun decode(code: String): Decoded {
        val normalized = code.uppercase().replace('I', '1').replace('L', '1').replace('O', '0').replace("-", "")
        val russian = normalized.startsWith(RUSSIAN_PREFIX)
        val text = normalized.removePrefix(RUSSIAN_PREFIX)
        require(text.length in 3..35) { "length does not match the encoded size" }
        var value = ZERO
        for (ch in text) {
            val digit = ALPHABET.indexOf(ch)
            require(digit >= 0) { "substring not found" }
            value = value.shiftLeft(5).or(BigInteger.valueOf(digit.toLong()))
        }
        val length = text.length * 5
        fun bits(offset: Int, width: Int): Int = value.shiftRight(length - offset - width).toInt() and ((1 shl width) - 1)
        val cols = bits(8, 4) + 1
        val rows = bits(12, 3) + 1
        val used = 15 + cols * rows + SEED_BITS
        require(text.length == (used + 8 + 4) / 5) { "length does not match the encoded size" }
        require(checksum(value.shiftRight(length - used), russian) == bits(used, 8)) { "bad checksum" }
        val box = Tier.HARD.rules
        require(rows <= box.height && cols <= box.width) { "shape exceeds the encoded size" }
        val cells = buildSet { for (i in 0 until rows * cols) if (bits(15 + i, 1) == 1) add(Cell(i / cols, i % cols)) }
        return Decoded(cells, bits(15 + cols * rows, SEED_BITS), bits(0, 4), bits(4, 4) and CHAOTIC_BIT.inv(),
            if (russian) "ru" else "en", bits(4, 4) and CHAOTIC_BIT != 0)
    }

    /** The grid code in a pasted message: the only current one, else the only one at all. */
    fun find(text: String): Decoded? {
        // Latin only, so a code touching Cyrillic words still stands alone.
        val found = Regex("[A-Za-z0-9-]+").findAll(text)
            .mapNotNull { runCatching { decode(it.value.trim('-')) }.getOrNull() }
            .filter { it.cells.isNotEmpty() }.distinct().toList()
        return found.singleOrNull(::isCurrent) ?: found.singleOrNull()
    }

    // Losing or adding the language marker must invalidate the code.
    private fun checksum(value: BigInteger, russian: Boolean) = crc8(value) xor (if (russian) 1 else 0)

    private fun crc8(value: BigInteger): Int {
        var crc = 0
        for (byte in value.toByteArray()) {
            crc = crc xor (byte.toInt() and 255)
            repeat(8) { crc = ((crc shl 1) xor (if (crc and 128 != 0) 7 else 0)) and 255 }
        }
        return crc
    }
}
