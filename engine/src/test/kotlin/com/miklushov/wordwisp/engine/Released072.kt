package com.miklushov.wordwisp.engine

import java.math.BigInteger
import java.math.BigInteger.ZERO

// Decoder and version check from v0.7.2 ShareCode.kt.
internal object Released072 {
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
        decoded.genVersion == GENERATOR_VERSION && decoded.dictVersion == dictionaryVersion(decoded.language)

    private fun dictionaryVersion(language: String) =
        if (language == "ru") RUSSIAN_DICTIONARY_VERSION else DICTIONARY_VERSION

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
